package cn.nukkit.level.biome;

import cn.nukkit.math.Vector3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 出生点搜索复现原版 NoiseSpawnFinder：气候偏差优先，相同时取离原点最近的候选。
 * <p>
 * The spawn search mirrors vanilla NoiseSpawnFinder: climate deviation first, nearest to the origin on ties.
 */
class SpawnTargetSearchTest {

    @Test
    void originWinsWhenItAlreadyMatchesTheTarget() {
        Vector3 spawn = SpawnTargetSearch.find((x, z) -> near(x, z, 0, 0, 100) ? 0 : 2);
        assertEquals(new Vector3(0, 0, 0), spawn);
    }

    @Test
    void climateDeviationOutweighsDistance() {
        // Only (0, 2048) matches, and it still beats the origin's 2 × 2048².
        Vector3 spawn = SpawnTargetSearch.find((x, z) -> x == 0 && z == 2048 ? 0 : 2);
        assertEquals(new Vector3(0, 0, 2048), spawn);
    }

    @Test
    void equalFitnessPrefersTheNearestMatch() {
        Vector3 spawn = SpawnTargetSearch.find((x, z) -> near(x, z, 0, 512, 100) || near(x, z, 0, 2048, 100) ? 0 : 2);
        long x = (long) spawn.x, z = (long) spawn.z;
        assertTrue(near(x, z, 0, 512, 100), "spawn " + spawn);
        assertTrue(x * x + z * z < 512L * 512L, "spawn " + spawn);
    }

    @Test
    void keepsTheOriginWhenNothingMatches() {
        assertEquals(new Vector3(0, 0, 0), SpawnTargetSearch.find((x, z) -> 1));
    }

    @Test
    void sweepKeepsItsCentre() {
        // (0, 512) is found first, yet the sweep keeps the origin as centre and still reaches the nearer (430, 276).
        Vector3 spawn = SpawnTargetSearch.find((x, z) -> x == 0 && z == 512 || x == 430 && z == 276 ? 0 : 2);
        assertEquals(new Vector3(430, 0, 276), spawn);
    }

    @Test
    void fineSweepCentresOnTheCoarseBestHit() {
        // (29, 499) only lies on a fine-sweep ring around (0, 512).
        Vector3 spawn = SpawnTargetSearch.find((x, z) -> x == 0 && z == 512 || x == 29 && z == 499 ? 0 : 2);
        assertEquals(new Vector3(29, 0, 499), spawn);
    }

    private static boolean near(long x, long z, long centerX, long centerZ, long radius) {
        long dx = x - centerX, dz = z - centerZ;
        return dx * dx + dz * dz <= radius * radius;
    }
}
