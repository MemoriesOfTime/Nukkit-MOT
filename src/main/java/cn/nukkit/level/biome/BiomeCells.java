package cn.nukkit.level.biome;

import cn.nukkit.level.Level;
import cn.nukkit.level.generator.ChunkRandom;

/**
 * 气候每 4×4 格采样一次，方块归入抖动后最近的格点，群系边界因此像原版一样参差，而不是光滑的曲线。
 * <p>
 * Climate is sampled once per 4×4 cell and a block takes the cell whose jittered centre is closest, which gives biome
 * borders the uneven vanilla outline instead of a smooth curve.
 */
public final class BiomeCells {
    // 格点中心的最大偏移（格）。Largest offset of a cell centre, in cells.
    private static final double EDGE_JITTER = 0.45;
    // 每个方块自身的偏移，使边界两侧零星混杂。Offset of each single block, which speckles both sides of a border.
    private static final double SPECKLE = 0.3;

    private final long seed;

    public BiomeCells(long seed) {
        this.seed = seed;
    }

    /** 方块所属的格，坐标以 {@link Level#chunkHash} 编码。<p>The cell of a block, its position encoded by {@link Level#chunkHash}. */
    public long cellAt(int x, int z) {
        int cellX = (x - 2) >> 2, cellZ = (z - 2) >> 2;
        long speck = ChunkRandom.mix(Level.chunkHash(x, z) ^ ~seed);
        double dx = ((x - 2) & 3) * 0.25 + jitter((int) speck, SPECKLE);
        double dz = ((z - 2) & 3) * 0.25 + jitter((int) (speck >>> 32), SPECKLE);
        long nearest = 0;
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i < 4; i++) {
            long cell = Level.chunkHash(cellX + (i >> 1), cellZ + (i & 1));
            long hash = ChunkRandom.mix(cell ^ seed);
            double distanceX = (i >> 1) - dx + jitter((int) hash, EDGE_JITTER);
            double distanceZ = (i & 1) - dz + jitter((int) (hash >>> 32), EDGE_JITTER);
            double distance = distanceX * distanceX + distanceZ * distanceZ;
            if (distance < best) {
                best = distance;
                nearest = cell;
            }
        }
        return nearest;
    }

    private static double jitter(int hash, double range) {
        return hash * (range * 0x1p-31);
    }
}
