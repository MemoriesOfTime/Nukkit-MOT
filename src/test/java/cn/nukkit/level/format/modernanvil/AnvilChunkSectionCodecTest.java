package cn.nukkit.level.format.modernanvil;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.format.modernanvil.mapping.BlockNeighborhood;
import cn.nukkit.level.format.modernanvil.mapping.JeBlockMapper;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/**
 * End-to-end codec check for one sub-chunk: Bedrock states → Java palette NBT → Bedrock states.
 * <p>
 * 子区块编解码闭环：Bedrock 状态 → Java 调色板 NBT → Bedrock 状态。
 */
class AnvilChunkSectionCodecTest {

    @Test
    void blockStatesSurviveAPaletteRoundTrip() {
        ChunkSection section = new ChunkSection(0, true);
        section.setBlock(0, 0, 0, BlockID.STONE, 0);
        section.setBlock(1, 2, 3, BlockID.DIRT, 0);
        section.setBlock(15, 15, 15, BlockID.STONE, 0);

        int[] biomes = new int[ChunkSection.BIOME_CELLS];
        Arrays.fill(biomes, 1);
        CompoundTag nbt = section.toNbt(JeBlockMapper.get(), biomes);

        CompoundTag blockStates = nbt.getCompound("block_states");
        assertTrue(blockStates.getList("palette", CompoundTag.class).size() >= 2);
        assertTrue(blockStates.getLongArray("data").length > 0);

        int[] readBiomes = new int[ChunkSection.BIOME_CELLS];
        ChunkSection decoded = ChunkSection.fromNbt(nbt, JeBlockMapper.get(), true, readBiomes);

        assertEquals(0, decoded.getY());
        assertEquals(BlockID.STONE, decoded.getBlockId(0, 0, 0));
        assertEquals(BlockID.DIRT, decoded.getBlockId(1, 2, 3));
        assertEquals(BlockID.STONE, decoded.getBlockId(15, 15, 15));
    }

    @Test
    void waterInTheSecondLayerBecomesWaterlogged() {
        ChunkSection section = new ChunkSection(0, true);
        section.setBlock(3, 4, 5, BlockID.WOODEN_STAIRS, 0);
        // Bedrock keeps the water of a waterlogged block in the section's second layer.
        section.setBlockAtLayer(3, 4, 5, 1, BlockID.WATER, 0);
        assertTrue(section.hasLayer(1));

        CompoundTag nbt = section.toNbt(JeBlockMapper.get(), biomes());
        ListTag<CompoundTag> palette = nbt.getCompound("block_states").getList("palette", CompoundTag.class);

        CompoundTag stairs = findByName(palette, "minecraft:oak_stairs");
        assertEquals("true", stairs.getCompound("properties").getString("waterlogged"));
        // Java Edition has no separate water block in a waterlogged cell.
        assertNull(findByName(palette, "minecraft:water"));
    }

    @Test
    void javaWaterloggedStateFillsTheSecondLayer() {
        CompoundTag stairs = new CompoundTag()
                .putString("id", "minecraft:oak_stairs")
                .putCompound("properties", new CompoundTag()
                        .putString("facing", "east")
                        .putString("half", "bottom")
                        .putString("waterlogged", "true"));
        CompoundTag blockStates = new CompoundTag()
                .putList(new ListTag<CompoundTag>("palette").add(stairs));
        CompoundTag tag = new CompoundTag()
                .putByte("Y", 0)
                .putCompound("block_states", blockStates);

        ChunkSection decoded = ChunkSection.fromNbt(tag, JeBlockMapper.get(), true, biomes());

        assertEquals(BlockID.WOODEN_STAIRS, decoded.getBlockId(0, 0, 0));
        assertEquals(BlockID.STILL_WATER, decoded.getBlockId(0, 0, 0, 1));
        assertTrue(decoded.hasLayer(1));
    }

    @Test
    void waterUnderANonWaterloggableBlockIsDropped() {
        ChunkSection section = new ChunkSection(0, true);
        section.setBlock(0, 0, 0, BlockID.STONE, 0);
        section.setBlockAtLayer(0, 0, 0, 1, BlockID.WATER, 0);

        CompoundTag nbt = section.toNbt(JeBlockMapper.get(), biomes());
        ListTag<CompoundTag> palette = nbt.getCompound("block_states").getList("palette", CompoundTag.class);

        CompoundTag stone = findByName(palette, "minecraft:stone");
        assertNull(findByName(palette, "minecraft:water"));
        // A stone cell must not gain a bogus property just because Bedrock allowed the water there.
        assertFalse(stone.getCompound("properties").getTags().containsKey("waterlogged"));
    }

    @Test
    void waterloggedLeavesUseTheJavaProperty() {
        // 26.4 leaves declare waterlogged; the default-state table is the authority for this.
        // 26.4 的树叶声明了 waterlogged，默认状态表是判定依据。
        ChunkSection section = new ChunkSection(0, true);
        section.setBlock(0, 0, 0, BlockID.LEAVES, 0);
        section.setBlockAtLayer(0, 0, 0, 1, BlockID.WATER, 0);

        ListTag<CompoundTag> palette = palette(section);
        CompoundTag leaves = findByName(palette, "minecraft:oak_leaves");
        assertNotNull(leaves);
        assertEquals("true", leaves.getCompound("properties").getString("waterlogged"));
        assertEquals(0, section.collectUnmappedSecondLayer(JeBlockMapper.get()).length);
    }

    @Test
    void seagrassWaterStaysInTheSidecarInsteadOfAnInvalidProperty() {
        // Seagrass is a LiquidBlockContainer in 26.4 and has no waterlogged property, so folding the
        // second layer into it would add a non-vanilla key and lose the water on the next read.
        // 26.4 的海草是 LiquidBlockContainer、没有 waterlogged 属性；折叠第二层只会写出非原版键并在下次读取时丢水。
        ChunkSection section = new ChunkSection(0, true);
        section.setBlock(0, 0, 0, BlockID.SEAGRASS, 0);
        section.setBlockAtLayer(0, 0, 0, 1, BlockID.WATER, 0);

        ListTag<CompoundTag> palette = palette(section);
        CompoundTag seagrass = findByName(palette, "minecraft:seagrass");
        assertNotNull(seagrass);
        assertFalse(seagrass.getCompound("properties").getTags().containsKey("waterlogged"));
        assertEquals(2, section.collectUnmappedSecondLayer(JeBlockMapper.get()).length,
                "the cell is kept as an index/full-id pair for the chunk sidecar");
    }

    private static ListTag<CompoundTag> palette(ChunkSection section) {
        CompoundTag nbt = section.toNbt(JeBlockMapper.get(), biomes());
        return nbt.getCompound("block_states").getList("palette", CompoundTag.class);
    }

    @Test
    void legacyPaletteWaterloggedFillsTheSecondLayer() {
        CompoundTag stairs = new CompoundTag()
                .putString("Name", "minecraft:oak_stairs")
                .putCompound("Properties", new CompoundTag()
                        .putString("facing", "west")
                        .putString("half", "top")
                        .putString("waterlogged", "true"));
        // 1.13–1.17: Palette + BlockStates, a single-entry palette needs no data array.
        CompoundTag tag = new CompoundTag()
                .putByte("Y", 0)
                .putList(new ListTag<CompoundTag>("Palette").add(stairs));

        ChunkSection decoded = ChunkSection.fromLegacyNbt(tag, JeBlockMapper.get(), true, new int[ChunkSection.BIOME_CELLS]);

        assertEquals(BlockID.WOODEN_STAIRS, decoded.getBlockId(8, 8, 8));
        assertEquals(BlockID.STILL_WATER, decoded.getBlockId(8, 8, 8, 1));
    }

    @Test
    void sectionPaletteFieldsFollowTheTargetVersion() {
        ChunkSection section = new ChunkSection(0, true);
        section.setBlock(0, 0, 0, BlockID.STONE);
        int[] biomes = biomes();
        biomes[0] = 2; // force a two-entry biome palette

        CompoundTag legacy = section.toNbt(JeBlockMapper.get(), biomes, BlockNeighborhood.NONE, 3953);
        CompoundTag legacyEntry = legacy.getCompound("block_states")
                .getList("palette", CompoundTag.class).get(0);
        assertEquals("minecraft:stone", legacyEntry.getString("Name"));
        assertFalse(legacy.contains("noise_biomes"));

        CompoundTag modern = section.toNbt(JeBlockMapper.get(), biomes, BlockNeighborhood.NONE, 5136);
        CompoundTag modernEntry = modern.getCompound("block_states")
                .getList("palette", CompoundTag.class).get(0);
        assertEquals("minecraft:stone", modernEntry.getString("id"));
        assertEquals(64, modern.getCompound("biomes").getLongArray("data").length); // 4096 one-bit values
        assertEquals(1, modern.getCompound("noise_biomes").getLongArray("data").length); // 64 one-bit values
    }

    private static int[] biomes() {
        int[] biomes = new int[ChunkSection.BIOME_CELLS];
        Arrays.fill(biomes, 1);
        return biomes;
    }

    private static CompoundTag findByName(ListTag<CompoundTag> palette, String name) {
        for (CompoundTag entry : palette.getAll()) {
            if (name.equals(entry.getString("id"))) {
                return entry;
            }
        }
        return null;
    }

    @Test
    void emptySectionStaysSingleEntryPalette() {
        ChunkSection section = new ChunkSection(-4, false);
        int[] biomes = new int[ChunkSection.BIOME_CELLS];
        Arrays.fill(biomes, 1);

        CompoundTag nbt = section.toNbt(JeBlockMapper.get(), biomes);
        assertEquals(-4, nbt.getByte("Y"));
        assertEquals(1, nbt.getCompound("block_states").getList("palette", CompoundTag.class).size());
        assertEquals(0, nbt.getCompound("block_states").getLongArray("data").length);
    }
}
