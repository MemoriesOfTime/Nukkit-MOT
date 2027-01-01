package cn.nukkit.level.biome;

import cn.nukkit.MockServer;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.biome.type.CoveredBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.Normal;
import cn.nukkit.level.generator.OldNormal;
import cn.nukkit.level.generator.PopChunkManager;
import cn.nukkit.level.generator.noise.nukkit.f.SimplexF;
import cn.nukkit.math.NukkitRandom;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 新主世界按气候选群系，0–255 旧世界和插件的单参数构造器保留版本 0。
 * <p>
 * Normal uses climate sampling. OldNormal and the one-argument plugin constructor keep version 0.
 */
class BiomeSelectionTest {

    private static final long SEED = 0L;
    // 气候带横跨数千格，采样范围需同时覆盖冷暖两端。
    // Include both temperature extremes across climate bands thousands of blocks wide.
    private static final int CLIMATE_RADIUS = 8192;
    private static final List<EnumBiome> SURFACE_BIOMES = List.of(
            EnumBiome.JAGGED_PEAKS, EnumBiome.FROZEN_PEAKS, EnumBiome.SNOWY_SLOPES,
            EnumBiome.GROVE, EnumBiome.MEADOW, EnumBiome.NEW_FROZEN_OCEAN, EnumBiome.DEEP_FROZEN_OCEAN, EnumBiome.STONE_BEACH,
            EnumBiome.STONY_PEAKS, EnumBiome.MANGROVE_SWAMP, EnumBiome.CHERRY_GROVE,
            EnumBiome.PALE_GARDEN, EnumBiome.DAPPLED_FOREST, EnumBiome.BEACH, EnumBiome.COLD_BEACH,
            EnumBiome.JUNGLE_EDGE, EnumBiome.FROZEN_RIVER, EnumBiome.RIVER
    );
    private static final List<EnumBiome> CAVE_BIOMES = List.of(
            EnumBiome.LUSH_CAVES, EnumBiome.DRIPSTONE_CAVES, EnumBiome.DEEP_DARK,
            EnumBiome.SULFUR_CAVES, EnumBiome.ICE_CAVES
    );

    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    @Test
    void biomeSelectorReachesEverySurfaceNewBiomeAndNeverReturnsCaveBiomes() {
        BiomeSelector selector = new BiomeSelector(new NukkitRandom(SEED), SEED);
        assertSurfaceSelection(selector::pickBiome, "BiomeSelector");
    }

    @Test
    void adjacentChunksFormContinuousRegionsWithoutErasingSmallBiomes() {
        BiomeSelector selector = new BiomeSelector(NukkitRandom.seeded(SEED), SEED);
        int samples = 0, changes = 0, reversals = 0;
        for (int z = -2040; z < 2048; z += 64) {
            Biome first = selector.pickBiome(-2040, z);
            Biome second = selector.pickBiome(-2024, z);
            for (int x = -2008; x < 2048; x += 16) {
                Biome third = selector.pickBiome(x, z);
                samples++;
                if (first != second) changes++;
                if (first != second && first == third) reversals++;
                first = second;
                second = third;
            }
        }
        // 原版同范围约 14% 换群系、1% 隔一个区块折返，留出种子与噪声差异。
        // Vanilla gives about 14% changes and 1% reversals here. Allow for different noise and seeds.
        assertTrue(changes > samples * 0.09 && changes < samples * 0.19, "changes: " + changes);
        assertTrue(reversals < samples * 0.02, "reversals: " + reversals);
    }

    @Test
    void bordersAreUnevenInsteadOfSmoothCurvesOrSquares() {
        // 雪原与森林的交界，原先是一条近乎笔直的斜线。
        // Where snowy plains meet a forest. This used to be an almost straight diagonal.
        var selector = new BiomeSelector(NukkitRandom.seeded(951897), 951897);
        int size = 384, minX = 536, minZ = 648;
        Biome[][] area = new Biome[size][size];
        for (int i = 0; i < size * size; i++) {
            area[i / size][i % size] = selector.pickBiome(minX + i / size, minZ + i % size);
        }
        int longest = 0, borders = 0;
        int[] aligned = new int[4];
        for (int side = 0; side < 2; side++) {
            for (int i = 1; i < size; i++) {
                int run = 0;
                for (int j = 0; j < size; j++) {
                    boolean border = side == 0 ? area[i][j] != area[i - 1][j] : area[j][i] != area[j][i - 1];
                    run = border ? run + 1 : 0;
                    longest = Math.max(longest, run);
                    if (border) {
                        borders++;
                        aligned[(side == 0 ? minX : minZ) + i & 3]++;
                    }
                }
            }
        }
        assertTrue(borders > 2000, "borders: " + borders);
        assertTrue(longest <= 14, "longest straight border: " + longest);
        for (int count : aligned) {
            assertTrue(count > borders * 0.15, "borders follow the 4x4 cells: " + Arrays.toString(aligned));
        }
    }

    @Test
    void generatedChunksUseTheSameBiomeForEveryColumnAsThePrediction() {
        var selector = new BiomeSelector(NukkitRandom.seeded(951897), 951897);
        Set<Integer> seen = new HashSet<>();
        for (int chunkX = 40; chunkX < 48; chunkX++) {
            for (int chunkZ = 48; chunkZ < 56; chunkZ++) {
                FullChunk chunk = LevelDBChunk.getEmptyChunk(chunkX, chunkZ);
                selector.fillBiomes(chunk, 0);
                for (int i = 0; i < 256; i++) {
                    int expected = selector.pickBiome(chunkX << 4 | i >> 4, chunkZ << 4 | i & 15).getId();
                    assertEquals(expected, chunk.getBiomeId(i >> 4, i & 15));
                    seen.add(expected);
                }
            }
        }
        assertTrue(seen.size() > 1, "no border in the sample");
    }

    @Test
    void shoresSlopesAndSparseJungleOccurWithoutSurroundingEveryRegion() {
        double coasts = borderShare(b -> EnumBiome.isOcean(b.getId()),
                Set.of(EnumBiome.BEACH.biome, EnumBiome.COLD_BEACH.biome, EnumBiome.STONE_BEACH.biome));
        var peaks = Set.of(EnumBiome.JAGGED_PEAKS.biome, EnumBiome.FROZEN_PEAKS.biome, EnumBiome.STONY_PEAKS.biome);
        double slopes = borderShare(peaks::contains, Set.of(EnumBiome.GROVE.biome, EnumBiome.SNOWY_SLOPES.biome,
                EnumBiome.MEADOW.biome, EnumBiome.CHERRY_GROVE.biome));
        double sparse = borderShare(b -> b == EnumBiome.JUNGLE.biome || b == EnumBiome.BAMBOO_JUNGLE.biome,
                Set.of(EnumBiome.JUNGLE_EDGE.biome));
        assertTrue(coasts > 0.35 && coasts < 0.75, "coasts: " + coasts);
        assertTrue(slopes > 0.35 && slopes < 0.95, "slopes: " + slopes);
        assertTrue(sparse > 0.03 && sparse < 0.35, "sparse jungle: " + sparse);
    }

    private static double borderShare(Predicate<Biome> region, Set<Biome> transition) {
        var selector = new BiomeSelector(NukkitRandom.seeded(SEED), SEED);
        int borders = 0, matches = 0;
        for (int z = -4088; z < 4096; z += 64) {
            Biome previous = selector.pickBiome(-4088, z);
            for (int x = -4072; x < 4096; x += 16) {
                Biome current = selector.pickBiome(x, z);
                boolean inside = region.test(previous);
                if (inside != region.test(current)) {
                    borders++;
                    matches += transition.contains(inside ? current : previous) ? 1 : 0;
                }
                previous = current;
            }
        }
        assertTrue(borders > 50, "insufficient biome edges: " + borders);
        return (double) matches / borders;
    }

    @Test
    void pluginChangesToBiomeHeightAndVariationAffectTerrainSampling() {
        var selector = new BiomeSelector(NukkitRandom.seeded(SEED), SEED);
        Biome biome = selector.pickBiome(0, 0);
        float height = biome.getBaseHeight(), variation = biome.getHeightVariation();
        var original = selector.sampleTerrain(0, 0);
        try {
            biome.setBaseHeight(height + 0.5f);
            biome.setHeightVariation(0.43f);
            var edited = selector.sampleTerrain(0, 0);
            assertEquals(original.baseHeight() + 0.5f, edited.baseHeight(), 0.0001f);
            assertEquals(0.43f, edited.variation());
        } finally {
            biome.setBaseHeight(height);
            biome.setHeightVariation(variation);
        }
        assertEquals(original, selector.sampleTerrain(0, 0));
    }

    @Test
    @SuppressWarnings("deprecation")
    void explicitVersionsKeepTheirOriginalForestVariants() {
        BiomeSelector selector = new BiomeSelector(NukkitRandom.seeded(SEED));
        assertEquals(EnumBiome.FOREST.biome, selector.pickBiome(-4096, -3296, 0));
        assertEquals(EnumBiome.FOREST_HILLS.biome, selector.pickBiome(-4096, -3296, 2));
    }

    @Test
    @SuppressWarnings("deprecation")
    void legacySelectorOverrideStillReceivesTheDefaultVersion() {
        BiomeSelector plugin = new BiomeSelector(NukkitRandom.seeded(SEED)) {
            @Override
            public Biome pickBiome(int x, int z, int version) {
                assertEquals(0, version);
                return EnumBiome.MUSHROOM_ISLAND.biome;
            }
        };
        assertEquals(EnumBiome.MUSHROOM_ISLAND.biome, plugin.pickBiome(10, 20));
    }

    @Test
    void normalReachesEverySurfaceNewBiome() {
        Normal normal = new Normal();
        normal.init(new PopChunkManager(SEED, DimensionEnum.OVERWORLD::getDimensionData), new NukkitRandom(SEED));
        assertSurfaceSelection(normal::pickBiome, "Normal");
    }

    @Test
    void oldNormalAndLegacyPluginsKeepTheOriginalSurfaceSelection() {
        var legacy = new BiomeSelector(NukkitRandom.seeded(SEED));
        var oldNormal = new OldNormal();
        oldNormal.init(new PopChunkManager(SEED, () -> DimensionData.LEGACY_DIMENSION), NukkitRandom.seeded(SEED));
        for (int x = -4096; x <= 4096; x += 64) {
            for (int z = -4096; z <= 4096; z += 64) {
                var expected = legacy.pickBiome(x, z, 0);
                assertEquals(expected, oldNormal.pickBiome(x, z));
                assertEquals(expected, legacy.pickBiome(x, z));
                assertEquals(expected, legacy.pickBiomeAt(x, 0, z));
            }
        }
    }

    @Test
    void undergroundSelectionReachesEveryCaveBiome() {
        BiomeSelector selector = new BiomeSelector(new NukkitRandom(SEED));
        Set<Integer> found = new HashSet<>();
        grid:
        for (int x = -4096; x <= 4096; x += 32) {
            for (int z = -4096; z <= 4096; z += 32) {
                Biome biome = selector.pickUndergroundBiome(x, z);
                if (biome == null) continue;
                found.add(biome.getId());
                assertTrue(CAVE_BIOMES.stream().anyMatch(cave -> cave.id == biome.getId()),
                        "unexpected underground biome " + biome.getId());
                if (containsAll(found, CAVE_BIOMES)) break grid;
            }
        }
        for (EnumBiome biome : CAVE_BIOMES) {
            assertTrue(found.contains(biome.id), "underground selector never selected " + biome);
        }
    }

    @Test
    void multiNoiseSelectionVariesWithDepthAndReachesAllCaves() {
        BiomeSelector selector = new BiomeSelector(NukkitRandom.seeded(SEED), SEED);
        Set<Integer> found = new HashSet<>();
        boolean stacked = false;
        for (int x = -CLIMATE_RADIUS; x <= CLIMATE_RADIUS; x += 64) {
            for (int z = -CLIMATE_RADIUS; z <= CLIMATE_RADIUS; z += 64) {
                Biome middle = selector.pickUndergroundBiome(x, 0, z);
                Biome bottom = selector.pickUndergroundBiome(x, -27, z);
                if (middle != null) found.add(middle.getId());
                if (bottom != null) found.add(bottom.getId());
                stacked |= middle != null && bottom == EnumBiome.DEEP_DARK.biome && middle != bottom;
                assertEquals(selector.pickBiome(x, z), selector.pickBiomeAt(x, 319, z));
            }
        }
        assertTrue(stacked, "a shallow cave can transition into deep dark in the same column");
        assertTrue(containsAll(found, CAVE_BIOMES));
        assertEquals(CAVE_BIOMES.size(), found.size());
    }

    @Test
    void climateIsOrderIndependentAndUsesTheHighWorldSeedBits() {
        BiomeSelector first = new BiomeSelector(NukkitRandom.seeded(-1), -1);
        BiomeSelector second = new BiomeSelector(NukkitRandom.seeded(-1), -1);
        long other = -1L ^ (1L << 48);
        BiomeSelector different = new BiomeSelector(NukkitRandom.seeded(other), other);
        boolean changed = false;
        for (int i = -64; i <= 64; i++) {
            int x = i * 577;
            int z = i * 1031;
            first.pickBiomeAt(z, -10, -x);
            assertEquals(first.pickBiomeAt(x, i, z), second.pickBiomeAt(x, i, z));
            changed |= first.pickBiome(x, z) != different.pickBiome(x, z);
        }
        assertTrue(changed);
    }

    @Test
    void selectorConstructionDoesNotConsumeCallerRandom() {
        for (long seed : new long[]{0L, 1L, 42L, 555L, 123456789L}) {
            NukkitRandom baseline = NukkitRandom.seeded(seed);
            new SimplexF(baseline, 2F, 1F / 8F, 1F / 2048f);
            new SimplexF(baseline, 2F, 1F / 8F, 1F / 2048f);
            new SimplexF(baseline, 6f, 2 / 4f, 1 / 1024f);
            new SimplexF(baseline, 6f, 2 / 4f, 1 / 2048f);
            new SimplexF(baseline, 2f, 2 / 4f, 1 / 2048f);

            NukkitRandom caller = NukkitRandom.seeded(seed);
            new BiomeSelector(caller);

            assertEquals(baseline.getSeed(), caller.getSeed(), "seed " + seed);
            assertEquals(baseline.nextSignedInt(), caller.nextSignedInt(), "next draw for seed " + seed);
        }
    }

    private static void assertSurfaceSelection(BiomePicker picker, String source) {
        Set<Integer> found = new HashSet<>();
        for (int x = -CLIMATE_RADIUS; x <= CLIMATE_RADIUS; x += 32) {
            for (int z = -CLIMATE_RADIUS; z <= CLIMATE_RADIUS; z += 32) {
                found.add(picker.pickBiome(x, z).getId());
            }
        }
        for (EnumBiome biome : SURFACE_BIOMES) {
            assertTrue(found.contains(biome.id), source + " never selected " + biome + " (" + biome.id + ")");
            assertTrue(biome.biome instanceof CoveredBiome, biome + " must keep surface cover");
        }
        for (EnumBiome biome : CAVE_BIOMES) {
            assertFalse(found.contains(biome.id), source + " returned cave biome on the surface: " + biome);
        }
        assertFalse(found.contains(EnumBiome.FROZEN_OCEAN.id), source + " generated legacy_frozen_ocean");
    }

    private static boolean containsAll(Set<Integer> found, List<EnumBiome> biomes) {
        for (EnumBiome biome : biomes) {
            if (!found.contains(biome.id)) {
                return false;
            }
        }
        return true;
    }

    private interface BiomePicker {
        Biome pickBiome(int x, int z);
    }
}
