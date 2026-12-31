package cn.nukkit.block;

import cn.nukkit.math.AxisAlignedBB;

import java.util.random.RandomGenerator;
import java.util.random.RandomGeneratorFactory;

final class BlockShapeOffset {
    private static final RandomGeneratorFactory<RandomGenerator> RANDOM =
            RandomGeneratorFactory.of("Xoroshiro128PlusPlus");

    private BlockShapeOffset() {}

    /**
     * 基岩版按整列取 16 档偏移。Y 不参与种子，但仍消耗第二次随机数。
     * <p>
     * Bedrock uses 16 offsets per axis and column. Y is absent from the seed but consumes the second draw.
     */
    static AxisAlignedBB apply(BlockMeta block, AxisAlignedBB box, double radius) {
        long x = block.getFloorX() * 3129871L;
        // 旧版只截断 X 乘积，Z 乘积始终为 64 位。差异从 |X| = 687 开始。
        // Older versions wrap only the X product to a signed int at |X| >= 687. Z stays 64-bit.
        if (block.collisionView != null && block.collisionView.wrapsColumnXSeed()) x = (int) x;
        long column = x ^ block.getFloorZ() * 116129781L;
        int seed = (int) ((column * 42317861L + 11) * column >> 16);
        RandomGenerator random = RANDOM.create(seed);
        double dx = ((random.nextLong() >>> 60) / 7.5 - 1) * radius;
        random.nextLong();
        double dz = ((random.nextLong() >>> 60) / 7.5 - 1) * radius;
        return box.getOffsetBoundingBox(dx, 0, dz);
    }
}
