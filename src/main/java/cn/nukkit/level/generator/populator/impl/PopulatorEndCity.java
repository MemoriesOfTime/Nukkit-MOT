package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.populator.type.PopulatorJigsawStructure;
import cn.nukkit.level.generator.structure.EndCityPieces;
import cn.nukkit.level.generator.structure.RandomSpreadPlacement;
import cn.nukkit.level.generator.structure.StructureBoundingBox;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;

import java.util.List;

/**
 * 末地城：出生点到外岛之间每 20 区块区域取一个三角分布候选区块，5×5 高度采样后从最低点起建。
 * <p>
 * End city: one triangular-spread candidate per 20x20 chunk region outside the central island,
 * started from the lowest of a 5x5 height sample.
 * <p>
 * Adapted from PowerNukkitX
 * (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>) EndCityPopulator.
 */
public class PopulatorEndCity extends PopulatorJigsawStructure {

    protected static final int SPACING = 20;
    protected static final int SEPARATION = 11;
    protected static final int SALT = 0x009E7F71;
    protected static final int MIN_START_Y = 60;

    private static final int SAMPLE_RADIUS = 5;
    private static final int SAMPLE_CENTER_OFFSET = 7;
    private static final int SAMPLING_OFFSET = 4;

    public PopulatorEndCity() {
    }

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        if ((long) chunkX * chunkX + (long) chunkZ * chunkZ <= 4096L) {
            return;
        }
        if (!isCandidateChunk(level.getSeed(), chunkX, chunkZ)) {
            return;
        }

        int rotation = randomWithSeed((long) chunkZ * SALT + chunkX).nextBoundedInt(4);
        int y = lowestYIn5By5(chunk, rotation);
        if (y < MIN_START_Y) {
            return;
        }

        int x = (chunkX << 4) + 8;
        int z = (chunkZ << 4) + 8;
        long randomState = random.getSeed();
        List<EndCityPieces.Piece> pieces = EndCityPieces.generate(new BlockVector3(x, y, z), rotation, random);
        StructureBoundingBox bounds = boundsOf(pieces);
        this.whenChunksPopulated(new Start(chunk, randomState), bounds, world -> {
            EndCityPieces.Result result = EndCityPieces.place(level, pieces);
            if (world != null) {
                EndCityPieces.schedulePostProcess(world, result, random);
            }
        });
    }

    /**
     * 所有分段的并集包围盒，用于确定写入前必须生成哪些区块。
     * <p>
     * Union bounding box of all sections, used to decide which chunks must be generated before the
     * write pass.
     */
    private static StructureBoundingBox boundsOf(List<EndCityPieces.Piece> pieces) {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (EndCityPieces.Piece piece : pieces) {
            var box = piece.boundingBox();
            minX = Math.min(minX, box.x0);
            minY = Math.min(minY, box.y0);
            minZ = Math.min(minZ, box.z0);
            maxX = Math.max(maxX, box.x1);
            maxY = Math.max(maxY, box.y1);
            maxZ = Math.max(maxZ, box.z1);
        }
        return new StructureBoundingBox(new BlockVector3(minX, minY, minZ), new BlockVector3(maxX, maxY, maxZ));
    }

    /**
     * 该区块是否为所在 20×20 区域唯一的候选：区域种子后按三角形分布（两次抽样取平均）取偏移。
     * <p>
     * Whether the chunk is the region's single candidate; offsets use a triangular distribution
     * (two samples averaged) drawn from the region seed.
     */
    static boolean isCandidateChunk(long seed, int chunkX, int chunkZ) {
        return RandomSpreadPlacement.isCandidate(seed, chunkX, chunkZ, SPACING, SEPARATION, SALT,
                RandomSpreadPlacement.Spread.TRIANGULAR);
    }

    /**
     * 5×5 采样区块内 7..11 列的最高方块，取最低值并随旋转重排采样顺序（与参考实现一致）；
     * population 阶段高度图尚未重算，直接扫描方块避免过期缓存。
     * <p>
     * Lowest of the 5x5 height samples at columns 7..11, with the sample order remapped by rotation,
     * matching the reference implementation. During population the height map has not been
     * recalculated yet, so the blocks are scanned instead of trusting the cached map.
     */
    static int lowestYIn5By5(FullChunk chunk, int rotation) {
        int minY = Integer.MAX_VALUE;
        for (int dx = 0; dx < SAMPLE_RADIUS; dx++) {
            for (int dz = 0; dz < SAMPLE_RADIUS; dz++) {
                int sampleX = switch (rotation & 3) {
                    case 1 -> SAMPLING_OFFSET - dz;
                    case 2 -> SAMPLING_OFFSET - dx;
                    case 3 -> dz;
                    default -> dx;
                };
                int sampleZ = switch (rotation & 3) {
                    case 1 -> dx;
                    case 2 -> SAMPLING_OFFSET - dz;
                    case 3 -> SAMPLING_OFFSET - dx;
                    default -> dz;
                };
                minY = Math.min(minY, chunk.getHighestBlockAt(sampleX + SAMPLE_CENTER_OFFSET,
                        sampleZ + SAMPLE_CENTER_OFFSET, false));
            }
        }
        return minY;
    }

    /**
     * {@code NukkitRandom(long)} 把 -1 当成“取当前时间”，必须用 {@code setSeed} 播种。
     * <p>
     * {@code NukkitRandom(long)} treats -1 as "use current time", so seed via {@code setSeed}.
     */
    static NukkitRandom randomWithSeed(long seed) {
        return NukkitRandom.seeded(seed);
    }
}
