package cn.nukkit.level.biome;

import cn.nukkit.MockServer;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.generator.Normal;
import cn.nukkit.level.generator.PopChunkManager;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 新世界出生点按原版 spawn target 搜索：避开海洋、海岸与河谷，并尽量靠近原点。
 * <p>
 * New worlds spawn by the vanilla spawn-target search: away from oceans, coasts and river valleys, near the origin.
 */
class SpawnTargetTest {
    private static final long SEED = 0L;
    private static final long[] SEEDS = {0L, 1L, -1L, 123456789L, Long.MIN_VALUE};
    private static final Set<EnumBiome> SHORES = Set.of(EnumBiome.BEACH, EnumBiome.COLD_BEACH, EnumBiome.STONE_BEACH);
    private static final Set<EnumBiome> RIVERS = Set.of(EnumBiome.RIVER, EnumBiome.FROZEN_RIVER);
    // 搜索得分：气候偏差 × 2048² + 到原点距离的平方。
    // Search score: climate deviation × 2048² plus the squared distance to the origin.
    private static final long DISTANCE_WEIGHT = 2048L * 2048L;

    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    @Test
    void spawnCostFollowsVanillaParameterDistance() {
        assertEquals(0, OverworldClimate.spawnCost(0.5, -10_000, 10_000));
        // Vanilla charges one extra quantum at or above the max.
        assertEquals(1, OverworldClimate.spawnCost(1.0, -10_000, 10_000));
        assertEquals(5001L * 5001L, OverworldClimate.spawnCost(1.5, -10_000, 10_000));
        assertEquals(5000L * 5000L, OverworldClimate.spawnCost(-1.5, -10_000, 10_000));
        assertEquals(350L * 350L, OverworldClimate.spawnCost(0.125, 1_600, 10_000));
    }

    @Test
    void oceansShoresAndRiversMissTheSpawnTarget() {
        OverworldClimate climate = new OverworldClimate(SEED);
        int oceans = 0, shores = 0, rivers = 0;
        for (int x = -4096; x < 4096; x += 32) {
            for (int z = -4096; z < 4096; z += 32) {
                EnumBiome surface = climate.sample(x, z).surface;
                long fitness = climate.spawnFitness(x, z);
                if (EnumBiome.isOcean(surface.id)) {
                    assertTrue(fitness >= 640_000, surface + " at " + x + "," + z + " costs " + fitness);
                    oceans++;
                } else if (SHORES.contains(surface) || RIVERS.contains(surface)) {
                    assertTrue(fitness > 0, surface + " at " + x + "," + z + " costs " + fitness);
                    if (SHORES.contains(surface)) shores++;
                    else rivers++;
                }
            }
        }
        assertTrue(oceans > 1000 && shores > 1000 && rivers > 1000, oceans + " " + shores + " " + rivers);
    }

    @Test
    void searchSettlesOnAnInlandColumnNearTheOrigin() {
        for (long seed : SEEDS) {
            OverworldClimate climate = new OverworldClimate(seed);
            Vector3 spawn = SpawnTargetSearch.find(climate::spawnFitness);
            int x = (int) spawn.x, z = (int) spawn.z;
            long score = score(climate, x, z);
            assertAll(
                    () -> assertEquals(0, climate.spawnFitness(x, z), "seed " + seed),
                    () -> assertFalse(EnumBiome.isOcean(climate.sample(x, z).surface.id), "seed " + seed),
                    () -> assertTrue(score <= score(climate, 0, 0), "seed " + seed),
                    () -> assertTrue(score <= score(climate, 0, 512), "seed " + seed),
                    () -> assertTrue(score <= score(climate, 0, 2048), "seed " + seed)
            );
        }
    }

    @Test
    void fitnessIsSampledOnTheQuartGrid() {
        OverworldClimate climate = new OverworldClimate(SEED);
        boolean changes = false;
        for (int x = 0; x < 64; x += 4) {
            long cell = climate.spawnFitness(x, 0);
            assertEquals(cell, climate.spawnFitness(x + 1, 1));
            assertEquals(cell, climate.spawnFitness(x + 3, 3));
            changes |= cell != climate.spawnFitness(x + 4, 0);
        }
        assertTrue(changes);
    }

    @Test
    void weirdnessClearsTheRiverBandOnBothSides() {
        // Variant biomes only appear for weirdness > -0.05 and MEGA_SPRUCE_TAIGA only below it, so zero-cost
        // columns of both kinds prove both river-band targets are live.
        Set<EnumBiome> variants = Set.of(EnumBiome.SUNFLOWER_PLAINS, EnumBiome.BIRCH_FOREST_M,
                EnumBiome.MEGA_TAIGA, EnumBiome.DAPPLED_FOREST);
        OverworldClimate climate = new OverworldClimate(SEED);
        boolean positiveSide = false, negativeSide = false;
        for (int x = -4096; x < 4096 && !(positiveSide && negativeSide); x += 16) {
            for (int z = -4096; z < 4096 && !(positiveSide && negativeSide); z += 16) {
                if (climate.spawnFitness(x, z) != 0) continue;
                EnumBiome surface = climate.sample(x, z).surface;
                positiveSide |= variants.contains(surface);
                negativeSide |= surface == EnumBiome.MEGA_SPRUCE_TAIGA;
            }
        }
        assertTrue(positiveSide && negativeSide, positiveSide + " " + negativeSide);
    }

    @Test
    void originIsKeptWhenItAlreadyMatchesTheTarget() {
        OverworldClimate climate = new OverworldClimate(1L);
        assertEquals(0, climate.spawnFitness(0, 0));
        assertEquals(new Vector3(0, 0, 0), SpawnTargetSearch.find(climate::spawnFitness));
    }

    @Test
    void legacySelectorHasNoClimateSpawn() {
        assertNull(new BiomeSelector(NukkitRandom.seeded(SEED)).findSpawn());
    }

    @Test
    void normalReportsTheClimateSpawnAtTheTopOfTheWorld() {
        Normal normal = new Normal();
        assertEquals(new Vector3(0.5, 256, 0.5), normal.getSpawn());
        normal.init(new PopChunkManager(SEED, DimensionEnum.OVERWORLD::getDimensionData), new NukkitRandom(SEED));
        Vector3 expected = new BiomeSelector(new NukkitRandom(SEED), SEED).findSpawn();
        assertEquals(new Vector3(expected.x + 0.5, 319, expected.z + 0.5), normal.getSpawn());
    }

    @Test
    void customNormalKeepsTheLegacySpawnContract() {
        Normal custom = new Normal() {
        };
        custom.init(new PopChunkManager(SEED, DimensionEnum.OVERWORLD::getDimensionData), new NukkitRandom(SEED));
        assertEquals(new Vector3(0.5, 256, 0.5), custom.getSpawn());
    }

    private static long score(OverworldClimate climate, int x, int z) {
        return climate.spawnFitness(x, z) * DISTANCE_WEIGHT + (long) x * x + (long) z * z;
    }
}
