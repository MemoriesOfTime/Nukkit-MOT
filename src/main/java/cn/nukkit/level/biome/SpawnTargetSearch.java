package cn.nukkit.level.biome;

import cn.nukkit.math.Vector3;

import java.util.function.LongBinaryOperator;

/**
 * 原版 NoiseSpawnFinder：先以世界原点粗搜，再围绕最佳点精搜。
 * <p>
 * Vanilla NoiseSpawnFinder: a coarse sweep around the world origin, then a fine sweep around the best hit.
 * <p>
 * Adapted from Minecraft Java Edition 26.4 (<a href="https://www.minecraft.net/">Minecraft</a>), NoiseSpawnFinder.
 */
final class SpawnTargetSearch {
    private static final long MAX_RADIUS = 2048L;

    private final LongBinaryOperator fitness;
    private Result result;

    private SpawnTargetSearch(LongBinaryOperator fitness) {
        this.fitness = fitness;
        this.result = evaluate(0, 0);
        this.radialSearch(2048.0F, 512.0F);
        this.radialSearch(512.0F, 32.0F);
    }

    /**
     * 按方块坐标采样 fitness，返回得分最低的方块，y 为 0。
     * <p>
     * Samples fitness at block coordinates and returns the best-scoring block, with y = 0.
     */
    static Vector3 find(LongBinaryOperator fitness) {
        SpawnTargetSearch search = new SpawnTargetSearch(fitness);
        return new Vector3(search.result.x, 0, search.result.z);
    }

    private void radialSearch(float maxRadius, float radiusIncrement) {
        // The sweep is centred on the best hit from the previous step and never recentres.
        int originX = result.x, originZ = result.z;
        float angle = 0.0F;
        float radius = radiusIncrement;
        while (radius <= maxRadius) {
            int x = originX + (int) (Math.sin(angle) * radius);
            int z = originZ + (int) (Math.cos(angle) * radius);
            Result candidate = evaluate(x, z);
            if (candidate.score < result.score) {
                result = candidate;
            }

            angle += radiusIncrement / radius;
            if (angle > Math.PI * 2) {
                angle = 0.0F;
                radius += radiusIncrement;
            }
        }
    }

    private Result evaluate(int x, int z) {
        long score = fitness.applyAsLong(x, z) * MAX_RADIUS * MAX_RADIUS + (long) x * x + (long) z * z;
        return new Result(x, z, score);
    }

    private record Result(int x, int z, long score) {
    }
}
