package cn.nukkit.level.generator.structure;

import cn.nukkit.math.NukkitRandom;

/**
 * 原版 random_spread 结构放置：按 spacing/separation 把区块分区域，每个区域取一个候选区块。
 * <p>
 * Vanilla random-spread structure placement: splits chunks into regions by spacing/separation and
 * picks one candidate chunk per region.
 * <p>
 * {@link Spread#LINEAR} 在区间内均匀取一个偏移；{@link Spread#TRIANGULAR} 取两次均匀抽样的平均，
 * 与原版 {@code setLargeFeatureWithSalt} 的两种分布一致。
 * <p>
 * {@link Spread#LINEAR} draws one uniform offset; {@link Spread#TRIANGULAR} averages two uniform
 * draws, matching the two distributions of vanilla {@code setLargeFeatureWithSalt}.
 */
public final class RandomSpreadPlacement {

    private static final long REGION_X_MULTIPLIER = 0x4f9939f508L;
    private static final long REGION_Z_MULTIPLIER = 0x1ef1565bd5L;

    public enum Spread {
        LINEAR,
        TRIANGULAR
    }

    private RandomSpreadPlacement() {
    }

    /**
     * 该区块是否为所在区域唯一的候选。
     * <p>
     * Whether the chunk is its region's single candidate.
     */
    public static boolean isCandidate(long seed, int chunkX, int chunkZ, int spacing, int separation,
                                      int salt, Spread spread) {
        int regionX = Math.floorDiv(chunkX, spacing);
        int regionZ = Math.floorDiv(chunkZ, spacing);
        int range = spacing - separation;
        NukkitRandom random = NukkitRandom.seeded(
                regionX * REGION_X_MULTIPLIER + regionZ * REGION_Z_MULTIPLIER + seed + salt);
        int offsetX = offset(random, range, spread);
        int offsetZ = offset(random, range, spread);
        return chunkX == regionX * spacing + offsetX && chunkZ == regionZ * spacing + offsetZ;
    }

    private static int offset(NukkitRandom random, int range, Spread spread) {
        int first = random.nextBoundedInt(range);
        return spread == Spread.LINEAR ? first : (first + random.nextBoundedInt(range)) / 2;
    }
}
