package cn.nukkit.level.format.modernanvil;

import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.modernanvil.mapping.JeBlockMapper;
import cn.nukkit.level.format.modernanvil.util.BitStorage;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Section biome decoding: the 26.4 16³ palette, the older 4³ palette and the {@code noise_biomes}
 * fallback used by chunks that have not regenerated yet.
 * <p>
 * 子区块群系解码：26.4 的 16³ 调色板、旧的 4³ 调色板，以及尚未重新生成区块使用的
 * {@code noise_biomes} 回退。
 */
class AnvilChunkSectionBiomesTest {

    // Values from EnumBiome; the registry itself is initialised lazily inside readBiomes(), after
    // MockServerExtension has installed Server.instance.
    // 取值对应 EnumBiome；注册表在 readBiomes() 中延迟初始化，此时 MockServerExtension 已安装 Server.instance。
    private static final int PLAINS = 1;
    private static final int DESERT = 2;

    @Test
    void chunkSaveRetainsDenseAndNoiseBiomesBelowTheSurface() throws Exception {
        BitStorage dense = new BitStorage(1, 4096);
        dense.set(0, 1);
        String[] names = {"minecraft:desert", "minecraft:plains"};
        CompoundTag bottom = section(biomeContainer("biomes", names, dense.getData()))
                .putCompound(biomeContainer("noise_biomes", names, new long[]{4L}));
        CompoundTag top = section(biomeContainer("biomes", new String[]{"minecraft:plains"}, null)).putByte("Y", 1);
        short[] heights = new short[256];
        Arrays.fill(heights, (short) 18);
        CompoundTag root = new CompoundTag().putInt("DataVersion", Chunk.DATA_VERSION)
                .putList(new ListTag<CompoundTag>("sections").add(bottom).add(top))
                .putCompound("Heightmaps", new CompoundTag().putLongArray("MOTION_BLOCKING", Chunk.writeHeightmap(heights)));
        Chunk chunk = new Chunk((LevelProvider) null, root);
        assertEquals(PLAINS, chunk.getBiomeId(2, 2));
        assertEquals(DESERT, chunk.getBiomeId(2, 2, 2));
        assertEquals(PLAINS, chunk.getBiomeId(0, 0, 0));
        assertEquals(DESERT, chunk.getBiomeId(0, 1, 0));
        CompoundTag saved = NBTIO.read(new ByteArrayInputStream(chunk.toFastBinary()));
        CompoundTag first = saved.getList("sections", CompoundTag.class).get(0);
        assertEquals(bottom.getCompound("biomes"), first.getCompound("biomes"));
        assertEquals(bottom.getCompound("noise_biomes"), first.getCompound("noise_biomes"));
    }

    @Test
    void upgradingOldNukkitColumnsRestoresOffCenterBiomesWithoutFlatteningImportedCaves() {
        byte[] columns = new byte[256];
        Arrays.fill(columns, (byte) PLAINS);
        columns[(2 << 4) | 10] = (byte) EnumBiome.CHERRY_GROVE.id;
        columns[(10 << 4) | 2] = (byte) EnumBiome.ICE_CAVES.id;
        columns[(3 << 4) | 11] = (byte) EnumBiome.DESERT_HILLS.id;
        columns[(11 << 4) | 3] = (byte) 222;
        int[] plains = filled(PLAINS);
        CompoundTag surface = new ChunkSection(4, true).toNbt(JeBlockMapper.get(), plains);
        CompoundTag cave = new ChunkSection(0, true).toNbt(JeBlockMapper.get(), filled(EnumBiome.LUSH_CAVES.id));
        short[] heights = new short[256];
        Arrays.fill(heights, (short) 66);
        CompoundTag root = new CompoundTag().putInt("DataVersion", Chunk.DATA_VERSION)
                .putList(new ListTag<CompoundTag>("sections").add(cave).add(surface))
                .putCompound("Heightmaps", new CompoundTag().putLongArray("MOTION_BLOCKING", Chunk.writeHeightmap(heights)))
                .putCompound(Chunk.SIDECAR, new CompoundTag().putByteArray("Biomes", columns));
        Chunk chunk = new Chunk((LevelProvider) null, root);
        assertArrayEquals(columns, chunk.getBiomeIdArray());
        assertEquals(222, chunk.getBiomeId(11, 65, 3));
        assertEquals(EnumBiome.DESERT_HILLS.id, chunk.getBiomeStorage(4).getBlock(3, 1, 11));
        assertEquals(EnumBiome.LUSH_CAVES.id, chunk.getBiomeId(3, 2, 11));
        Chunk saved = Chunk.fromFastBinary(chunk.toFastBinary(), null);
        assertArrayEquals(columns, saved.getBiomeIdArray());
        assertEquals(EnumBiome.LUSH_CAVES.id, saved.getBiomeId(11, 2, 3));
    }

    @Test
    void surfaceProjectionCannotMutateTheBackingColumns() {
        Chunk chunk = new Chunk((LevelProvider) null);
        chunk.setBiomeId(3, 11, DESERT);
        byte[] projection = chunk.getBiomeIdArray();
        projection[(3 << 4) | 11] = PLAINS;
        assertEquals(DESERT, chunk.getBiomeId(3, 11));
        assertEquals(DESERT, chunk.getBiomeId(3, 1, 11));
        chunk.setBiomeIdArray(projection);
        assertEquals(PLAINS, chunk.getBiomeId(3, 1, 11));
    }

    @Test
    void onlyUnmappedRunsAreSavedInTheSectionSidecar() throws Exception {
        Chunk chunk = new Chunk((LevelProvider) null);
        chunk.setBiomeId(3, 11, 222);
        chunk.setBiomeId(3, 70, 11, PLAINS);
        int start = (3 << 8) | (11 << 4);
        CompoundTag saved = NBTIO.read(new ByteArrayInputStream(chunk.toFastBinary()));
        var layers = saved.getCompound(Chunk.SIDECAR).getList("ExtraLayers", CompoundTag.class);
        assertEquals(1, layers.size());
        assertArrayEquals(new int[]{start, start + 6, 222, start + 7, start + 16, 222},
                layers.get(0).getIntArray("BiomeRanges"));
        Chunk restored = new Chunk((LevelProvider) null, saved);
        for (int y = 64; y < 80; y++) {
            assertEquals(y == 70 ? PLAINS : 222, restored.getBiomeId(3, y, 11));
        }
    }

    @Test
    void bedrockVariantsAndPluginIdsSurviveJavaNameCollisions() {
        Chunk chunk = new Chunk((LevelProvider) null);
        chunk.setBiomeId(3, 11, EnumBiome.DESERT_HILLS.id);
        chunk.setBiomeId(11, 3, (byte) 222);
        chunk.setHeightMap(3, 11, 66);
        chunk.setHeightMap(11, 3, 66);
        chunk.setBiomeId(3, 64, 11, EnumBiome.DESERT.id);
        chunk.setBiomeId(11, 64, 3, PLAINS);
        chunk.setBiomeId(3, 63, 11, 223);
        chunk.setBiomeId(3, 62, 11, 452);
        chunk.setBiomeId(3, 61, 11, -1);
        for (int save = 0; save < 2; save++) {
            chunk = Chunk.fromFastBinary(chunk.toFastBinary(), null);
            assertEquals(EnumBiome.DESERT_HILLS.id, chunk.getBiomeId(3, 11));
            assertEquals(222, chunk.getBiomeId(11, 3));
            assertEquals(DESERT, chunk.getBiomeId(3, 64, 11));
            assertEquals(PLAINS, chunk.getBiomeId(11, 64, 3));
            assertEquals(223, chunk.getBiomeId(3, 63, 11));
            assertEquals(452, chunk.getBiomeId(3, 62, 11));
            assertEquals(-1, chunk.getBiomeId(3, 61, 11));
            assertEquals(222, chunk.getBiomeStorage(4).getBlock(11, 1, 3));
        }
    }

    @Test
    void surfaceAtSectionBoundaryTracksHeightWithoutChangingEmptySections() throws Exception {
        BitStorage dense = new BitStorage(1, 4096);
        dense.set((15 << 8) | (11 << 4) | 3, 1);
        CompoundTag lower = section(biomeContainer("biomes",
                new String[]{"minecraft:desert", "minecraft:forest"}, dense.getData()));
        CompoundTag upper = section(biomeContainer("biomes", new String[]{"minecraft:plains"}, null)).putByte("Y", 1);
        short[] heights = new short[256];
        heights[(11 << 4) | 3] = 16;
        CompoundTag root = new CompoundTag().putInt("DataVersion", Chunk.DATA_VERSION)
                .putList(new ListTag<CompoundTag>("sections").add(lower).add(upper))
                .putCompound("Heightmaps", new CompoundTag().putLongArray("MOTION_BLOCKING", Chunk.writeHeightmap(heights)));
        Chunk chunk = new Chunk((LevelProvider) null, root);
        assertEquals(EnumBiome.FOREST.id, chunk.getBiomeId(3, 11));
        assertEquals(PLAINS, chunk.getBiomeId(11, 3));
        chunk.setBiomeId(3, 15, 11, EnumBiome.CHERRY_GROVE.id);
        assertEquals(EnumBiome.CHERRY_GROVE.id, chunk.getBiomeIdArray()[(3 << 4) | 11] & 255);
        Chunk snapshot = chunk.cloneForChunkSending();
        chunk.setHeightMap(3, 11, 17);
        assertEquals(PLAINS, chunk.getBiomeId(3, 11));
        assertEquals(EnumBiome.CHERRY_GROVE.id, snapshot.getBiomeId(3, 11));
        Chunk restored = Chunk.fromFastBinary(snapshot.toFastBinary(), null);
        assertEquals(EnumBiome.CHERRY_GROVE.id, restored.getBiomeId(3, 11));
        assertEquals(DESERT, restored.getBiomeId(3, 14, 11));
        assertEquals(EnumBiome.FOREST.id, restored.getBiomeId(3, 32, 11));
    }

    @Test
    void upgradingAndEditingOneColumnKeepsOtherLegacyBiomeCells() throws Exception {
        BitStorage cells = new BitStorage(1, 64);
        cells.set(63, 1);
        CompoundTag source = section(biomeContainer("biomes",
                new String[]{"minecraft:plains", "minecraft:desert"}, cells.getData()));
        Chunk chunk = new Chunk((LevelProvider) null, new CompoundTag().putInt("DataVersion", 3465)
                .putList(new ListTag<CompoundTag>("sections").add(source)));
        chunk.setBiomeId(6, 2, DESERT);
        CompoundTag saved = NBTIO.read(new ByteArrayInputStream(chunk.toFastBinary()));
        CompoundTag upgraded = saved.getList("sections", CompoundTag.class).get(0);
        int[] dense = readBiomes(upgraded);
        assertEquals(DESERT, dense[1]);
        assertEquals(DESERT, dense[49]);
        assertEquals(PLAINS, dense[4]);
        assertEquals(PLAINS, dense[15]);
        assertEquals(DESERT, dense[63]);
        int[] noise = readBiomes(new CompoundTag().putCompound(upgraded.getCompound("noise_biomes")));
        assertArrayEquals(dense, noise);
    }

    @Test
    void singleCellEditPreservesOtherImportedNamesAndTheNetworkSnapshot() throws Exception {
        BitStorage dense = new BitStorage(1, 4096);
        dense.set((7 << 8) | (11 << 4) | 3, 1);
        CompoundTag imported = section(biomeContainer("biomes",
                new String[]{"minecraft:desert", "custom:underground"}, dense.getData()));
        Chunk chunk = new Chunk((LevelProvider) null, new CompoundTag().putInt("DataVersion", Chunk.DATA_VERSION)
                .putList(new ListTag<CompoundTag>("sections").add(imported)));
        chunk.setBiomeId(3, 6, 11, (byte) EnumBiome.LUSH_CAVES.id);
        Chunk snapshot = chunk.cloneForChunkSending();
        chunk.setBiome(3, 6, 11, EnumBiome.ICE_CAVES.biome);
        assertEquals(EnumBiome.LUSH_CAVES.id, snapshot.getBiomeId(3, 6, 11));
        assertEquals(EnumBiome.ICE_CAVES.id, chunk.getBiomeStorage(0).getBlock(3, 6, 11));
        assertEquals(DESERT, chunk.getBiomeId(3, 11));
        assertEquals(DESERT, chunk.getBiomeId(3, 5, 11));
        CompoundTag saved = NBTIO.read(new ByteArrayInputStream(chunk.toFastBinary()));
        CompoundTag palette = saved.getList("sections", CompoundTag.class).get(0).getCompound("biomes");
        BitStorage data = new BitStorage(2, 4096, palette.getLongArray("data"));
        int index = data.get((7 << 8) | (11 << 4) | 3);
        assertEquals("custom:underground", palette.getList("palette", StringTag.class).get(index).data);
        Chunk restored = new Chunk((LevelProvider) null, saved);
        assertEquals(EnumBiome.ICE_CAVES.id, restored.getBiomeId(3, 6, 11));
        assertEquals(DESERT, restored.getBiomeId(3, 5, 11));
        restored.setBiomeId(3, 11, PLAINS);
        assertEquals(PLAINS, restored.getBiomeId(3, 6, 11));
    }

    @Test
    void legacyNoiseCellsExpandToTheirFourBlockBounds() {
        BitStorage cells = new BitStorage(1, 64);
        cells.set((2 << 4) | (3 << 2) | 1, 1);
        CompoundTag source = section(biomeContainer("noise_biomes",
                new String[]{"minecraft:plains", "minecraft:lush_caves"}, cells.getData()));
        Chunk chunk = new Chunk((LevelProvider) null, new CompoundTag().putInt("DataVersion", 3465)
                .putList(new ListTag<CompoundTag>("sections").add(source)));
        assertEquals(EnumBiome.LUSH_CAVES.id, chunk.getBiomeId(4, 8, 12));
        assertEquals(EnumBiome.LUSH_CAVES.id, chunk.getBiomeId(7, 11, 15));
        assertEquals(PLAINS, chunk.getBiomeId(3, 8, 12));
        assertEquals(PLAINS, chunk.getBiomeId(4, 7, 12));
        assertEquals(PLAINS, chunk.getBiomeId(4, 8, 11));
    }

    @Test
    void numericBiomesSurviveInSectionsWithoutBlocks() throws Exception {
        int[] biomes = new int[1024];
        Arrays.fill(biomes, PLAINS);
        biomes[1023] = DESERT;
        CompoundTag level = new CompoundTag().putIntArray("Biomes", biomes).putString("Status", "full");
        Chunk chunk = new Chunk((LevelProvider) null, new CompoundTag().putInt("DataVersion", 2586)
                .putCompound("Level", level));
        CompoundTag saved = NBTIO.read(new ByteArrayInputStream(chunk.toFastBinary()));
        CompoundTag top = saved.getList("sections", CompoundTag.class).get(15);
        assertEquals(15, top.getByte("Y"));
        int[] cells = readBiomes(top);
        assertEquals(PLAINS, cells[15]);
        assertEquals(DESERT, cells[63]);
    }

    @Test
    void dense16CubedPaletteIsSampledAtCellCentres() {
        BitStorage storage = new BitStorage(1, 4096);
        // One Nukkit biome cell covers 4x4x4 blocks, so the 16³ value is read at (2,2,2).
        // 一个 Nukkit 群系格覆盖 4×4×4 方块，因此读取 16³ 中 (2,2,2) 处的值。
        storage.set((2 << 8) | (2 << 4) | 2, 1);
        CompoundTag sectionTag = section(biomeContainer("biomes",
                new String[]{"minecraft:plains", "minecraft:desert"}, storage.getData()));

        int[] biomes = readBiomes(sectionTag);

        assertEquals(DESERT, biomes[0]);
        assertEquals(PLAINS, biomes[1], "other cells stay on the dense palette's default entry");
        assertEquals(PLAINS, biomes[63]);
    }

    @Test
    void legacy64CellPaletteIsReadDirectly() {
        BitStorage storage = new BitStorage(1, ChunkSection.BIOME_CELLS);
        storage.set(0, 1);
        storage.set(63, 1);
        CompoundTag sectionTag = section(biomeContainer("biomes",
                new String[]{"minecraft:plains", "minecraft:desert"}, storage.getData()));

        int[] biomes = readBiomes(sectionTag);

        assertEquals(DESERT, biomes[0]);
        assertEquals(PLAINS, biomes[1]);
        assertEquals(DESERT, biomes[63]);
    }

    @Test
    void noiseBiomesAreUsedWhenTheBiomesPaletteIsMissing() {
        BitStorage storage = new BitStorage(1, ChunkSection.BIOME_CELLS);
        storage.set(5, 1);
        CompoundTag section = new CompoundTag().putByte("Y", (byte) 0)
                .putCompound("noise_biomes", biomeContainer("noise_biomes",
                        new String[]{"minecraft:plains", "minecraft:desert"}, storage.getData()));

        int[] biomes = readBiomes(section);

        assertEquals(DESERT, biomes[5]);
        assertEquals(PLAINS, biomes[0]);
    }

    @Test
    void noiseBiomesAreUsedWhenTheBiomesDataLengthIsInvalid() {
        // Neither 64 (4³) nor 4096 (16³) longs: the biome container cannot be applied.
        // 既不是 64 也不是 4096 个 long：该群系容器无法应用，必须回退。
        CompoundTag broken = biomeContainer("biomes",
                new String[]{"minecraft:plains", "minecraft:desert"}, new long[2]);
        CompoundTag section = new CompoundTag().putByte("Y", (byte) 0)
                .putCompound("biomes", broken)
                .putCompound("noise_biomes", biomeContainer("noise_biomes",
                        new String[]{"minecraft:desert"}, null));

        int[] biomes = readBiomes(section);

        assertArrayEquals(filled(DESERT), biomes);
    }

    @Test
    void missingBiomeDataFallsBackToPlains() {
        int[] biomes = readBiomes(new CompoundTag().putByte("Y", (byte) 0));
        assertArrayEquals(filled(PLAINS), biomes);
    }

    @Test
    void writtenBiomePaletteUsesJavaNamesAndReadsBack() {
        int[] biomes = filled(PLAINS);
        biomes[0] = DESERT; // first 4x4x4 cell: x/z/y 0..3
        CompoundTag tag = new ChunkSection(0, true).toNbt(JeBlockMapper.get(), biomes);
        CompoundTag biomesTag = tag.getCompound("biomes");
        ListTag<StringTag> palette = biomesTag.getList("palette", StringTag.class);
        assertEquals(2, palette.size());
        assertEquals("minecraft:desert", palette.get(0).data);
        assertEquals("minecraft:plains", palette.get(1).data);
        // 26.4 writes the 16³ dense container plus the 4³ noise fallback.
        assertEquals(64, biomesTag.getLongArray("data").length); // 4096 one-bit values
        assertEquals(1, tag.getCompound("noise_biomes").getLongArray("data").length); // 64 one-bit values

        int[] decoded = new int[ChunkSection.BIOME_CELLS];
        ChunkSection.fromNbt(tag, JeBlockMapper.get(), true, decoded);
        assertEquals(DESERT, decoded[0]);
        assertEquals(PLAINS, decoded[1]);
    }

    @Test
    void newBiomeIdentifiersRoundTripThroughJavaNames() {
        int[] biomes = filled(PLAINS);
        biomes[0] = EnumBiome.CHERRY_GROVE.id;
        biomes[1] = EnumBiome.ICE_CAVES.id;
        CompoundTag tag = new ChunkSection(0, true).toNbt(JeBlockMapper.get(), biomes);
        ListTag<StringTag> palette = tag.getCompound("biomes").getList("palette", StringTag.class);
        boolean sawCherry = false;
        boolean sawIce = false;
        for (StringTag entry : palette.getAll()) {
            sawCherry |= "minecraft:cherry_grove".equals(entry.data);
            sawIce |= "minecraft:ice_caves".equals(entry.data);
        }
        assertTrue(sawCherry, "cherry_grove must be written with its Java name");
        assertTrue(sawIce, "ice_caves must be written with its Java name");

        int[] decoded = new int[ChunkSection.BIOME_CELLS];
        ChunkSection.fromNbt(tag, JeBlockMapper.get(), true, decoded);
        assertEquals(EnumBiome.CHERRY_GROVE.id, decoded[0]);
        assertEquals(EnumBiome.ICE_CAVES.id, decoded[1]);
        assertEquals(PLAINS, decoded[2]);
    }

    private static CompoundTag section(CompoundTag biomes) {
        return new CompoundTag().putByte("Y", (byte) 0).putCompound(biomes);
    }

    private static CompoundTag biomeContainer(String name, String[] names, long[] data) {
        ListTag<StringTag> palette = new ListTag<>("palette");
        for (String entry : names) {
            palette.add(new StringTag("", entry));
        }
        CompoundTag tag = new CompoundTag(name).putList(palette);
        if (data != null) {
            tag.putLongArray("data", data);
        }
        return tag;
    }

    private static int[] readBiomes(CompoundTag section) {
        // Biome.getBiome(String) scans Biome.biomes, which EnumBiome fills when the enum is first
        // touched; a live server does this before chunks load.
        // Biome.getBiome(String) 扫描 Biome.biomes，该数组由首次访问 EnumBiome 填充；正式服务器在加载区块前已完成。
        EnumBiome.PLAINS.getId();
        int[] biomes = new int[ChunkSection.BIOME_CELLS];
        ChunkSection.fromNbt(section, JeBlockMapper.get(), true, biomes);
        return biomes;
    }

    private static int[] filled(int value) {
        int[] values = new int[ChunkSection.BIOME_CELLS];
        Arrays.fill(values, value);
        return values;
    }
}
