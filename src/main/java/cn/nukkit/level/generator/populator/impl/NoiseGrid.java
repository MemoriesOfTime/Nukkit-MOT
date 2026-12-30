package cn.nukkit.level.generator.populator.impl;

/**
 * 覆盖一个区块的三维噪声，每 4 格采样一次，其间线性插值。相邻区块在公共边上使用相同的采样点。
 * <p>
 * Three-dimensional noise over one chunk, sampled every four blocks and interpolated in between. Neighbouring chunks
 * share the samples on their common edge.
 */
final class NoiseGrid {
    static final int CELL = 4;
    private static final int WIDTH = 16 / CELL + 1;

    interface Field {
        float sample(int x, int y, int z);
    }

    private final float[] values;
    private final int minY;
    private final int rows;

    NoiseGrid(int chunkX, int chunkZ, int minY, int maxY, Field field) {
        this.minY = minY;
        this.rows = (maxY - minY) / CELL + 2;
        this.values = new float[WIDTH * WIDTH * rows];
        for (int i = 0; i < values.length; i++) {
            int row = i % rows, column = i / rows;
            values[i] = field.sample((chunkX << 4) + column / WIDTH * CELL, minY + row * CELL,
                    (chunkZ << 4) + column % WIDTH * CELL);
        }
    }

    float at(int x, int y, int z) {
        int row = (y - minY) / CELL;
        int i = index(x / CELL, row, z / CELL);
        float tx = (x % CELL) / (float) CELL, ty = (y - minY - row * CELL) / (float) CELL, tz = (z % CELL) / (float) CELL;
        float lower = lerp(tx, lerp(tz, values[i], values[i + rows]),
                lerp(tz, values[i + WIDTH * rows], values[i + (WIDTH + 1) * rows]));
        float upper = lerp(tx, lerp(tz, values[i + 1], values[i + rows + 1]),
                lerp(tz, values[i + WIDTH * rows + 1], values[i + (WIDTH + 1) * rows + 1]));
        return lerp(ty, lower, upper);
    }

    /** 整个区块内的最大值。<p>Largest value in the whole chunk. */
    float max() {
        float max = Float.NEGATIVE_INFINITY;
        for (float value : values) max = Math.max(max, value);
        return max;
    }

    /** 该格内的最大值；插值不会超出八个角。<p>Largest value inside a cell. Interpolation never exceeds its corners. */
    float max(int cellX, int row, int cellZ) {
        float max = Float.NEGATIVE_INFINITY;
        for (int corner = 0; corner < 8; corner++) max = Math.max(max, corner(cellX, row, cellZ, corner));
        return max;
    }

    /** 该格内到零的最小距离。<p>Smallest distance from zero inside a cell. */
    float closestToZero(int cellX, int row, int cellZ) {
        float min = Float.POSITIVE_INFINITY, max = Float.NEGATIVE_INFINITY;
        for (int corner = 0; corner < 8; corner++) {
            float value = corner(cellX, row, cellZ, corner);
            min = Math.min(min, value);
            max = Math.max(max, value);
        }
        return min > 0 ? min : max < 0 ? -max : 0;
    }

    int cells() {
        return rows - 1;
    }

    private float corner(int cellX, int row, int cellZ, int corner) {
        return values[index(cellX + (corner & 1), row + (corner >> 1 & 1), cellZ + (corner >> 2))];
    }

    private int index(int cellX, int row, int cellZ) {
        return (cellX * WIDTH + cellZ) * rows + row;
    }

    private static float lerp(float t, float from, float to) {
        return from + t * (to - from);
    }
}
