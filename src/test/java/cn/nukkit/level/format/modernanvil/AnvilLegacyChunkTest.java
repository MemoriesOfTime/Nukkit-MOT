package cn.nukkit.level.format.modernanvil;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.format.modernanvil.mapping.JeBlockMapper;
import cn.nukkit.level.format.modernanvil.mapping.JeBlockState;
import cn.nukkit.level.format.modernanvil.util.BitStorage;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.ByteOrder;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Reading 1.13–1.17 (pre-root-level) chunks and upgrading them to the 1.18 layout on save.
 * <p>
 * 读取 1.13–1.17（根级布局之前）的区块，并在保存时升级到 1.18 布局。
 */
class AnvilLegacyChunkTest {

    private static final int CELLS = 4096;

    @Test
    void spanningPaletteFrom113IsDetectedByLength() {
        JeBlockState[] palette = {JeBlockState.AIR, new JeBlockState("minecraft:stone", java.util.Map.of()),
                new JeBlockState("minecraft:dirt", java.util.Map.of())};
        int[] entries = new int[CELLS];
        for (int i = 0; i < CELLS; i++) {
            entries[i] = i % 3;
        }
        long[] spanned = encodeSpanned(entries, 4);
        assertEquals(256, spanned.length, "1.13 layout packs across longs");

        ChunkSection section = ChunkSection.fromLegacyNbt(sectionNbt(0, palette, spanned),
                JeBlockMapper.get(), true, new int[ChunkSection.BIOME_CELLS]);

        assertEquals(BlockID.AIR, section.getBlockId(0, 0, 0));
        assertEquals(BlockID.STONE, section.getBlockId(1, 0, 0));
        assertEquals(BlockID.DIRT, section.getBlockId(2, 0, 0));
        assertEquals(BlockID.STONE, section.getBlockId(1, 5, 7));
    }

    @Test
    void nonSpanningPaletteFrom116IsDetectedToo() {
        // 17 palette entries force 5 bits, where spanning (320) and non-spanning (342) lengths differ.
        JeBlockState[] palette = new JeBlockState[17];
        palette[0] = JeBlockState.AIR;
        for (int i = 1; i < palette.length; i++) {
            palette[i] = new JeBlockState("minecraft:stone", java.util.Map.of());
        }
        int[] entries = new int[CELLS];
        for (int i = 0; i < CELLS; i++) {
            entries[i] = i % 17;
        }
        long[] packed = encodeNonSpanning(entries, 5);
        assertEquals(342, packed.length, "1.16+ layout keeps values inside one long");

        ChunkSection section = ChunkSection.fromLegacyNbt(sectionNbt(0, palette, packed),
                JeBlockMapper.get(), true, new int[ChunkSection.BIOME_CELLS]);

        assertEquals(BlockID.STONE, section.getBlockId(1, 0, 0));
        assertEquals(BlockID.AIR, section.getBlockId(0, 0, 0));
    }

    @Test
    void wholeLegacyChunkIsUpgradedToRootLevelOnSave() throws Exception {
        CompoundTag level = new CompoundTag("Level")
                .putInt("xPos", 4)
                .putInt("zPos", -7)
                .putString("Status", "minecraft:full")
                .putLong("InhabitedTime", 1234)
                .putIntArray("HeightMap", heightMap(70))
                .putIntArray("Biomes", biomes());

        JeBlockState[] palette = {JeBlockState.AIR, new JeBlockState("minecraft:stone", java.util.Map.of())};
        int[] entries = new int[CELLS];
        Arrays.fill(entries, 1);
        ListTag<CompoundTag> sections = new ListTag<>("Sections");
        sections.add(sectionNbt(0, palette, encodeSpanned(entries, 4)));
        level.putList(sections);

        CompoundTag root = new CompoundTag().putInt("DataVersion", 1631).putCompound("Level", level);
        byte[] binary = NBTIO.write(root, ByteOrder.BIG_ENDIAN);

        CompoundTag parsed = NBTIO.read(new ByteArrayInputStream(binary), ByteOrder.BIG_ENDIAN);
        Chunk chunk = new Chunk((cn.nukkit.level.format.LevelProvider) null, parsed);
        assertNotNull(chunk);
        assertEquals(4, chunk.getX());
        assertEquals(-7, chunk.getZ());
        assertEquals(BlockID.STONE, chunk.getBlockId(3, 9, 11));
        assertEquals(70, chunk.getHeightMap(2, 5));
        assertEquals(1, chunk.getBiomeId(2, 5));
        assertTrue(chunk.isGenerated());
        assertTrue(chunk.isPopulated());

        // Saving must emit the modern layout, not the legacy Level wrapper.
        CompoundTag upgraded = NBTIO.read(new ByteArrayInputStream(chunk.toFastBinary()), ByteOrder.BIG_ENDIAN);
        assertEquals(Chunk.DATA_VERSION, upgraded.getInt("DataVersion"));
        assertFalse(upgraded.contains("Level"));
        assertTrue(upgraded.getList("sections", CompoundTag.class).size() > 0);
    }

    @Test
    void one13ColumnBiomesAreTransposedAndConverted() {
        int[] twoD = new int[256];
        Arrays.fill(twoD, 1);
        twoD[(5 << 4) | 3] = 2; // Java column order is (z << 4) | x: x=3, z=5 is desert.
        CompoundTag level = new CompoundTag("Level")
                .putString("Status", "minecraft:full")
                .putIntArray("Biomes", twoD);
        CompoundTag root = new CompoundTag().putInt("DataVersion", 1631).putCompound("Level", level);

        Chunk chunk = new Chunk((cn.nukkit.level.format.LevelProvider) null, root);

        assertEquals(2, chunk.getBiomeId(3, 5));
        assertEquals(1, chunk.getBiomeId(0, 0));
    }

    @Test
    void one16NumericBiomesUseTheBedrockIds() {
        int[] threeD = new int[1024];
        Arrays.fill(threeD, 1);
        threeD[0] = 44; // Java legacy warm_ocean; Bedrock/Nukkit id is 40.
        CompoundTag level = new CompoundTag("Level")
                .putString("Status", "minecraft:full")
                .putIntArray("Biomes", threeD);
        CompoundTag root = new CompoundTag().putInt("DataVersion", 2586).putCompound("Level", level);

        Chunk chunk = new Chunk((cn.nukkit.level.format.LevelProvider) null, root);

        assertEquals(40, chunk.getBiomeId(0, 0));
    }

    @Test
    void one14HeightmapsAreRead() {
        BitStorage storage = new BitStorage(9, 256);
        storage.set(0, 70);
        CompoundTag level = new CompoundTag("Level")
                .putString("Status", "minecraft:full")
                .putCompound("Heightmaps", new CompoundTag()
                        .putLongArray("MOTION_BLOCKING", storage.getData()));
        CompoundTag root = new CompoundTag().putInt("DataVersion", 1955).putCompound("Level", level);

        Chunk chunk = new Chunk((cn.nukkit.level.format.LevelProvider) null, root);

        assertEquals(70, chunk.getHeightMap(0, 0));
        assertEquals(0, chunk.getHeightMap(1, 0));
    }

    @Test
    void one14SpannedHeightmapsAreRead() {
        int[] values = new int[256];
        values[0] = 70;
        CompoundTag level = new CompoundTag("Level")
                .putString("Status", "minecraft:full")
                .putCompound("Heightmaps", new CompoundTag()
                        .putLongArray("MOTION_BLOCKING", encodeSpanned(values, 9)));
        CompoundTag root = new CompoundTag().putInt("DataVersion", 1955).putCompound("Level", level);

        Chunk chunk = new Chunk((cn.nukkit.level.format.LevelProvider) null, root);

        assertEquals(70, chunk.getHeightMap(0, 0));
    }

    @Test
    void legacyStructuresArePreservedInTheSidecar() throws Exception {
        CompoundTag starts = new CompoundTag().putCompound("minecraft:stronghold",
                new CompoundTag().putString("id", "minecraft:stronghold"));
        CompoundTag level = new CompoundTag("Level")
                .putString("Status", "minecraft:full")
                .putCompound("Structures", new CompoundTag()
                        .putCompound("Starts", starts)
                        .putCompound("References", new CompoundTag()));
        CompoundTag root = new CompoundTag().putInt("DataVersion", 1631).putCompound("Level", level);

        Chunk chunk = new Chunk((cn.nukkit.level.format.LevelProvider) null, root);
        CompoundTag saved = NBTIO.read(new ByteArrayInputStream(chunk.toFastBinary()), ByteOrder.BIG_ENDIAN);

        // The pre-1.18 schema must not be published as root structures under a newer DataVersion.
        assertFalse(saved.contains("structures"));
        assertEquals("minecraft:stronghold", saved.getCompound(Chunk.SIDECAR)
                .getCompound("LegacyStructures").getCompound("Starts")
                .getCompound("minecraft:stronghold").getString("id"));
    }

    @Test
    void one13StoneSlabIsRenamedToSmoothBeforeMapping() {
        // 1.13's stone_slab is the smooth stone slab; 1.14 changed the name's meaning.
        // 1.13 的 stone_slab 是平滑石台阶；1.14 改变了这个名字的含义。
        JeBlockState slab = new JeBlockState("minecraft:stone_slab",
                java.util.Map.of("type", "bottom", "waterlogged", "false"));
        JeBlockState[] palette = {JeBlockState.AIR, slab};
        int[] entries = new int[CELLS];
        Arrays.fill(entries, 1);

        ChunkSection section = ChunkSection.fromLegacyNbt(sectionNbt(0, palette, encodeSpanned(entries, 4)),
                JeBlockMapper.get(), true, new int[ChunkSection.BIOME_CELLS], 1631);

        int expected = JeBlockMapper.get().toFullId(new JeBlockState("minecraft:smooth_stone_slab",
                java.util.Map.of("type", "bottom", "waterlogged", "false")));
        assertEquals(expected, section.getFullBlock(0, 0, 0));
    }

    @Test
    void modernStoneSlabKeepsItsName() {
        JeBlockState slab = new JeBlockState("minecraft:stone_slab",
                java.util.Map.of("type", "bottom", "waterlogged", "false"));
        JeBlockState[] palette = {JeBlockState.AIR, slab};
        int[] entries = new int[CELLS];
        Arrays.fill(entries, 1);

        ChunkSection section = ChunkSection.fromLegacyNbt(sectionNbt(0, palette, encodeSpanned(entries, 4)),
                JeBlockMapper.get(), true, new int[ChunkSection.BIOME_CELLS], 5136);

        assertEquals(JeBlockMapper.get().toFullId(slab), section.getFullBlock(0, 0, 0));
    }

    @Test
    void one14SnapshotStoneSlabAlreadyUsesTheNewName() {
        // Datafixer schema 1802 is where the rename happens; later snapshot chunks need no change.
        // datafixer schema 1802 才开始改名；之后的快照区块不需要再改。
        JeBlockState slab = new JeBlockState("minecraft:stone_slab",
                java.util.Map.of("type", "bottom", "waterlogged", "false"));
        JeBlockState[] palette = {JeBlockState.AIR, slab};
        int[] entries = new int[CELLS];
        Arrays.fill(entries, 1);

        ChunkSection section = ChunkSection.fromLegacyNbt(sectionNbt(0, palette, encodeSpanned(entries, 4)),
                JeBlockMapper.get(), true, new int[ChunkSection.BIOME_CELLS], 1900);

        assertEquals(JeBlockMapper.get().toFullId(slab), section.getFullBlock(0, 0, 0));
    }

    private static CompoundTag sectionNbt(int y, JeBlockState[] palette, long[] data) {
        CompoundTag section = new CompoundTag().putByte("Y", y);
        ListTag<CompoundTag> paletteTag = new ListTag<>("Palette");
        for (JeBlockState state : palette) {
            paletteTag.add(state.toNbt());
        }
        section.putList(paletteTag);
        section.putLongArray("BlockStates", data);
        return section;
    }

    private static int[] heightMap(int value) {
        int[] heights = new int[256];
        Arrays.fill(heights, value);
        return heights;
    }

    private static int[] biomes() {
        int[] biomes = new int[1024];
        Arrays.fill(biomes, 1);
        return biomes;
    }

    /** 1.13–1.15 packing: a value may straddle two longs. */
    private static long[] encodeSpanned(int[] values, int bits) {
        long[] out = new long[(int) Math.ceil(values.length * (double) bits / 64.0)];
        long mask = (1L << bits) - 1;
        for (int i = 0; i < values.length; i++) {
            int bitIndex = i * bits;
            int start = bitIndex >>> 6;
            int offset = bitIndex & 63;
            int end = (bitIndex + bits - 1) >>> 6;
            out[start] = (out[start] & ~(mask << offset)) | ((values[i] & mask) << offset);
            if (start != end) {
                out[end] |= (values[i] & mask) >>> (64 - offset);
            }
        }
        return out;
    }

    /** 1.16+ packing: each value stays inside one long. */
    private static long[] encodeNonSpanning(int[] values, int bits) {
        BitStorage storage = new BitStorage(bits, values.length);
        for (int i = 0; i < values.length; i++) {
            storage.set(i, values[i]);
        }
        return storage.getData();
    }
}
