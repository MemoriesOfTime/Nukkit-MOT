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
    static AxisAlignedBB apply(Block block, AxisAlignedBB box, double radius) {
        long column = block.getFloorX() * 3129871L ^ block.getFloorZ() * 116129781L;
        int seed = (int) ((column * 42317861L + 11) * column >> 16);
        RandomGenerator random = RANDOM.create(seed);
        double dx = ((random.nextLong() >>> 60) / 7.5 - 1) * radius;
        random.nextLong();
        double dz = ((random.nextLong() >>> 60) / 7.5 - 1) * radius;
        return box.getOffsetBoundingBox(dx, 0, dz);
    }
}
