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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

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
        CompoundTag saved = NBTIO.read(new ByteArrayInputStream(chunk.toFastBinary()));
        CompoundTag first = saved.getList("sections", CompoundTag.class).get(0);
        assertEquals(bottom.getCompound("biomes"), first.getCompound("biomes"));
        assertEquals(bottom.getCompound("noise_biomes"), first.getCompound("noise_biomes"));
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
