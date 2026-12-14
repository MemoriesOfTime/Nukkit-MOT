package cn.nukkit.level.format.modernanvil;

import cn.nukkit.block.BlockID;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import org.junit.jupiter.api.Test;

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
        assertEquals(64, section0.getCompound("biomes").getLongArray("data").length); // 4096 one-bit values
        assertEquals(1, section0.getCompound("noise_biomes").getLongArray("data").length); // 64 one-bit values

        Chunk decoded = Chunk.fromFastBinary(binary, null);
        assertNotNull(decoded);
        assertEquals(3, decoded.getX());
        assertEquals(-2, decoded.getZ());
        assertEquals(BlockID.STONE, decoded.getBlockId(0, 0, 0));
        assertEquals(BlockID.DIRT, decoded.getBlockId(5, 63, 9));
        assertEquals(BlockID.GLASS, decoded.getBlockId(15, 15, 15));
        assertEquals(2, decoded.getBiomeId(6, 6));
        assertTrue(decoded.isGenerated());
        assertTrue(decoded.isPopulated());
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
