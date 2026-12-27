package cn.nukkit.level.format.modernanvil;

import cn.nukkit.block.BlockFence;
import cn.nukkit.block.BlockID;
import cn.nukkit.block.BlockStairs;
import cn.nukkit.block.BlockThin;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Whole-chunk container round trip: build the root-level 1.18+ NBT, serialize it, parse it back.
 * <p>
 * 整个区块容器的往返：构造 1.18+ 根级 NBT、序列化、再解析回来。
 */
class AnvilChunkFormatTest {

    @Test
    void chunkWritesRootLevelLayoutAndReadsItBack() throws Exception {
        Chunk chunk = new Chunk(ModernAnvil.class);
        chunk.setPosition(3, -2);
        chunk.setGenerated(true);
        chunk.setPopulated(true);
        chunk.setBlock(0, 0, 0, BlockID.STONE);
        chunk.setBlock(5, 63, 9, BlockID.DIRT);
        chunk.setBlock(15, 15, 15, BlockID.GLASS);
        chunk.setBiomeId(0, 0, (byte) 1);
        chunk.setBiomeId(6, 6, (byte) 2);

        byte[] binary = chunk.toFastBinary();
        CompoundTag root = cn.nukkit.nbt.NBTIO.read(
                new java.io.ByteArrayInputStream(binary), java.nio.ByteOrder.BIG_ENDIAN);

        assertEquals(Chunk.DATA_VERSION, root.getInt("DataVersion"));
        assertEquals(5136, root.getInt("DataVersion"), "26.4 world version");
        assertEquals(3, root.getInt("xPos"));
        assertEquals(-2, root.getInt("zPos"));
        assertEquals("minecraft:full", root.getString("status"));
        assertFalse(root.contains("Status"), "26.4 renamed Status to status");
        assertTrue(root.contains("sections"));
        assertTrue(root.contains("Heightmaps"));
        assertTrue(root.contains(Chunk.SIDECAR));

        ListTag<CompoundTag> sections = root.getList("sections", CompoundTag.class);
        CompoundTag section0 = null;
        for (CompoundTag section : sections.getAll()) {
            if (section.getByte("Y") == 0) {
                section0 = section;
                break;
            }
        }
        assertNotNull(section0);
        assertTrue(section0.getCompound("block_states").getList("palette", CompoundTag.class)
                .get(0).containsString("id"));
        // 角落的平原不在任何噪声格中心，只有逐方块调色板包含全部三种群系。
        // The corner plains misses every noise-cell center. Only the dense palette has all three biomes.
        assertEquals(3, section0.getCompound("biomes").getList("palette").size());
        assertEquals(128, section0.getCompound("biomes").getLongArray("data").length);
        assertEquals(2, section0.getCompound("noise_biomes").getList("palette").size());
        assertEquals(1, section0.getCompound("noise_biomes").getLongArray("data").length);

        Chunk decoded = Chunk.fromFastBinary(binary, null);
        assertNotNull(decoded);
        assertEquals(3, decoded.getX());
        assertEquals(-2, decoded.getZ());
        assertEquals(BlockID.STONE, decoded.getBlockId(0, 0, 0));
        assertEquals(BlockID.DIRT, decoded.getBlockId(5, 63, 9));
        assertEquals(BlockID.GLASS, decoded.getBlockId(15, 15, 15));
        assertEquals(2, decoded.getBiomeId(6, 6));
        assertEquals(1, decoded.getBiomeId(0, 15, 0));
        assertEquals(0, decoded.getBiomeId(1, 15, 0));
        assertEquals(2, decoded.getBiomeId(6, 15, 6));
        assertTrue(decoded.isGenerated());
        assertTrue(decoded.isPopulated());
    }

    @Test
    void savingUsesStoredConnectionsAndCornersEvenWhenNeighboursSuggestOtherShapes() throws Exception {
        Chunk chunk = new Chunk(ModernAnvil.class);
        chunk.setBlock(1, 5, 1, BlockID.FENCE, BlockFence.FLAG_CONNECTION_EAST);
        chunk.setBlock(3, 5, 1, BlockID.FENCE, 0);
        chunk.setBlock(4, 5, 1, BlockID.STONE);
        chunk.setBlock(6, 5, 1, BlockID.GLASS_PANE, BlockThin.FLAG_CONNECTION_WEST);
        chunk.setBlock(8, 5, 1, BlockID.WOODEN_STAIRS, BlockStairs.CORNER_INNER_LEFT << BlockStairs.CORNER_SHIFT);
        chunk.setBlock(10, 5, 1, BlockID.WOODEN_STAIRS, 0);
        chunk.setBlock(11, 5, 1, BlockID.WOODEN_STAIRS, 3);

        CompoundTag root = NBTIO.read(new ByteArrayInputStream(chunk.toFastBinary()));
        root.remove(Chunk.SIDECAR);
        Chunk decoded = new Chunk(ModernAnvil.class, root);
        for (int x : new int[]{1, 3, 6, 8, 10, 11}) {
            assertEquals(chunk.getFullBlock(x, 5, 1), decoded.getFullBlock(x, 5, 1), "x=" + x);
        }
        decoded.setBlock(1, 5, 1, BlockID.FENCE, BlockFence.FLAG_CONNECTION_SOUTH);
        Chunk edited = Chunk.fromFastBinary(decoded.toFastBinary(), null);
        assertNotNull(edited);
        assertEquals(decoded.getFullBlock(1, 5, 1), edited.getFullBlock(1, 5, 1));
    }

    @Test
    void bedrockOnlyBlocksKeepTheirFullIdsAcrossSaves() {
        Chunk chunk = new Chunk(ModernAnvil.class);
        chunk.setBlock(1, 2, 3, BlockID.ITEM_FRAME_BLOCK, 2);
        chunk.setBlock(3, 4, 5, BlockID.GLOW_FRAME, 3);
        chunk.setBlock(7, 8, 9, BlockID.BORDER_BLOCK);
        chunk.setBlockAtLayer(1, 2, 3, 1, BlockID.GLASS, 0);
        Chunk saved = Chunk.fromFastBinary(chunk.toFastBinary(), null);
        assertNotNull(saved);
        assertEquals(chunk.getFullBlock(1, 2, 3), saved.getFullBlock(1, 2, 3));
        assertEquals(chunk.getFullBlock(3, 4, 5), saved.getFullBlock(3, 4, 5));
        assertEquals(BlockID.BORDER_BLOCK, saved.getBlockId(7, 8, 9));
        assertEquals(BlockID.GLASS, saved.getBlockId(1, 2, 3, 1));
        saved.setBlock(1, 2, 3, BlockID.STONE);
        Chunk edited = Chunk.fromFastBinary(saved.toFastBinary(), null);
        assertNotNull(edited);
        assertEquals(BlockID.STONE, edited.getBlockId(1, 2, 3));
    }

    @Test
    void unrepresentableSecondLayerSurvivesInTheSidecar() throws Exception {
        Chunk chunk = new Chunk(ModernAnvil.class);
        chunk.setPosition(0, 0);
        chunk.setGenerated(true);
        chunk.setBlock(1, 2, 3, BlockID.STONE);
        // Bedrock lets any block live in the second layer; Java Edition has no such concept, so the
        // cell has to survive in the sidecar instead of being dropped on save.
        chunk.setBlockAtLayer(1, 2, 3, 1, BlockID.GLASS, 0);

        byte[] binary = chunk.toFastBinary();
        CompoundTag root = cn.nukkit.nbt.NBTIO.read(
                new java.io.ByteArrayInputStream(binary), java.nio.ByteOrder.BIG_ENDIAN);
        CompoundTag sidecar = root.getCompound(Chunk.SIDECAR);
        assertEquals(1, sidecar.getList("ExtraLayers", CompoundTag.class).size());

        Chunk decoded = Chunk.fromFastBinary(binary, null);
        assertNotNull(decoded);
        assertEquals(BlockID.STONE, decoded.getBlockId(1, 2, 3));
        assertEquals(BlockID.GLASS, decoded.getBlockId(1, 2, 3, 1));
    }

    @Test
    void waterloggedStairsWriteNoExtraLayers() throws Exception {
        Chunk chunk = new Chunk(ModernAnvil.class);
        chunk.setPosition(0, 0);
        chunk.setGenerated(true);
        chunk.setBlock(2, 4, 2, BlockID.WOODEN_STAIRS);
        chunk.setBlockAtLayer(2, 4, 2, 1, BlockID.WATER, 0);

        byte[] binary = chunk.toFastBinary();
        CompoundTag root = cn.nukkit.nbt.NBTIO.read(
                new java.io.ByteArrayInputStream(binary), java.nio.ByteOrder.BIG_ENDIAN);
        CompoundTag sidecar = root.getCompound(Chunk.SIDECAR);
        // Water under a waterloggable block is fully described by the palette property.
        assertEquals(0, sidecar.getList("ExtraLayers", CompoundTag.class).size());

        Chunk decoded = Chunk.fromFastBinary(binary, null);
        assertNotNull(decoded);
        assertEquals(BlockID.WOODEN_STAIRS, decoded.getBlockId(2, 4, 2));
        // Java waterlogged water maps back to still water, the id Nukkit's own generators use.
        assertEquals(BlockID.STILL_WATER, decoded.getBlockId(2, 4, 2, 1));
    }

    @Test
    void heightmapPackingIsNineBitsPerColumn() {
        short[] map = new short[256];
        for (int i = 0; i < 256; i++) {
            map[i] = (short) (i % 512);
        }
        long[] packed = Chunk.writeHeightmap(map);
        assertEquals(37, packed.length);

        short[] decoded = Chunk.readHeightmap(new CompoundTag()
                .putLongArray("MOTION_BLOCKING", packed));
        for (int i = 0; i < 256; i++) {
            assertEquals(map[i], decoded[i], "column " + i);
        }
    }
}
