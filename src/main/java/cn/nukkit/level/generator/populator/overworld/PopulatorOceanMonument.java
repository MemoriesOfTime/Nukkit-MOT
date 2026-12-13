package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.Server;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.BiomeSelector;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.Generator;
import cn.nukkit.level.generator.PopChunkManager;
import cn.nukkit.level.generator.math.BoundingBox;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.level.generator.structure.OceanMonumentPieces;
import cn.nukkit.level.generator.structure.StructureStart;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.AsyncTask;
import com.google.common.collect.Lists;

import java.util.List;

/**
 * 海底神殿：每 32×32 区块区域取一个候选区块，经半径 29 的海洋/河流群系采样后，按 5×5 区块范围逐块 postProcess。
 * <p>
 * Ocean monument: one candidate per 32x32 chunk region, biome-gated within radius 29, post-processed over 5x5 chunks.
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>)
 * OceanMonumentPopulator / OceanMonumentPlacement.
 */
public class PopulatorOceanMonument extends Populator {
    protected static final int SPACING = 32;
    protected static final int SEPARATION = 5;
    protected static final int SALT = 10387313;
    protected static final int OCEAN_RADIUS = 29;

    private static final long REGION_X_MULTIPLIER = 0x4f9939f508L;
    private static final long REGION_Z_MULTIPLIER = 0x1ef1565bd5L;
    private static final boolean[] OCEAN_OR_RIVER = new boolean[256];

    static {
        OCEAN_OR_RIVER[EnumBiome.OCEAN.id] = true;
        OCEAN_OR_RIVER[EnumBiome.RIVER.id] = true;
        OCEAN_OR_RIVER[EnumBiome.FROZEN_RIVER.id] = true;
        OCEAN_OR_RIVER[EnumBiome.DEEP_OCEAN.id] = true;
        OCEAN_OR_RIVER[EnumBiome.WARM_OCEAN.id] = true;
        OCEAN_OR_RIVER[EnumBiome.DEEP_WARM_OCEAN.id] = true;
        OCEAN_OR_RIVER[EnumBiome.LUKEWARM_OCEAN.id] = true;
        OCEAN_OR_RIVER[EnumBiome.DEEP_LUKEWARM_OCEAN.id] = true;
        OCEAN_OR_RIVER[EnumBiome.COLD_OCEAN.id] = true;
        OCEAN_OR_RIVER[EnumBiome.DEEP_COLD_OCEAN.id] = true;
        OCEAN_OR_RIVER[EnumBiome.FROZEN_OCEAN.id] = true;
        OCEAN_OR_RIVER[EnumBiome.DEEP_FROZEN_OCEAN.id] = true;
    }

    private final BiomeSelector selector;

    public PopulatorOceanMonument(BiomeSelector selector) {
        this.selector = selector;
    }

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        final long seed = level.getSeed();
        if (!isCandidateChunk(seed, chunkX, chunkZ) || !hasValidBiomes(chunkX, chunkZ)) {
            return;
        }

        final OceanMonumentStart start = new OceanMonumentStart(level, chunkX, chunkZ);
        start.generatePieces(level, chunkX, chunkZ);
        if (!start.isValid()) {
            return;
        }

        random.setSeed(seed);
        final int r1 = random.nextInt();
        final int r2 = random.nextInt();

        final List<int[]> pendingChunks = Lists.newArrayList();
        final BoundingBox boundingBox = start.getBoundingBox();
        for (int cx = boundingBox.x0 >> 4; cx <= boundingBox.x1 >> 4; cx++) {
            for (int cz = boundingBox.z0 >> 4; cz <= boundingBox.z1 >> 4; cz++) {
                final BaseFullChunk ck = level.getChunk(cx, cz);
                if (ck != null && ck.isGenerated()) {
                    final int x = cx << 4;
                    final int z = cz << 4;
                    start.postProcess(level, randomWithSeed((long) cx * r1 ^ (long) cz * r2 ^ seed), new BoundingBox(x, z, x + 15, z + 15), cx, cz);
                } else {
                    pendingChunks.add(new int[]{cx, cz});
                }
            }
        }

        if (!pendingChunks.isEmpty()) {
            Server.getInstance().getScheduler().scheduleAsyncTask(InternalPlugin.INSTANCE,
                    new MonumentChunkGenerationTask(chunk.getProvider().getLevel(), level, start, pendingChunks, r1, r2));
        }
    }

    /**
     * 补生成神殿范围内尚未生成的区块并逐块 postProcess。使用本线程自己的 generator 与 PopChunkManager
     * （{@code Level.getGenerator()} 按线程持有），因此不参与 Level 的 population 队列与 3×3 锁。
     * <p>
     * Generates and post-processes missing monument chunks. Uses this thread's own generator and
     * PopChunkManager ({@code Level.getGenerator()} holds one per thread), so it joins neither Level's
     * population queue nor its 3x3 lock.
     * <p>
     * 已知发布风险：与 Level 的 PopulationTask 并发生成同一批区块时，后完成的一方会覆盖对方已写入的方块；
     * 该竞态无自动化测试覆盖，发布说明必须标注。
     * <p>
     * Known release risk: concurrent generation of the same chunks with a Level-scheduled PopulationTask
     * lets the later finisher overwrite blocks; no test covers it, so call it out in the release notes.
     */
    private static final class MonumentChunkGenerationTask extends AsyncTask {
        private final Level level;
        private final ChunkManager structureLevel;
        private final OceanMonumentStart start;
        private final List<int[]> positions;
        private final int r1;
        private final int r2;

        private MonumentChunkGenerationTask(Level level, ChunkManager structureLevel, OceanMonumentStart start,
                                           List<int[]> positions, int r1, int r2) {
            this.level = level;
            this.structureLevel = structureLevel;
            this.start = start;
            this.positions = positions;
            this.r1 = r1;
            this.r2 = r2;
        }

        @Override
        public void onRun() {
            final Generator generator = this.level.getGenerator();
            if (generator == null || !(generator.getChunkManager() instanceof PopChunkManager manager)) {
                return;
            }

            final long seed = this.level.getSeed();
            try {
                for (int[] position : this.positions) {
                    final int chunkX = position[0];
                    final int chunkZ = position[1];
                    manager.cleanChunks(seed);
                    final BaseFullChunk chunk = this.structureLevel.getChunk(chunkX, chunkZ);
                    if (chunk == null) {
                        continue;
                    }
                    if (!chunk.isGenerated()) {
                        manager.setChunk(chunkX, chunkZ, chunk);
                        generator.generateChunk(chunkX, chunkZ);
                        manager.getChunk(chunkX, chunkZ).setGenerated();
                    }
                    final int x = chunkX << 4;
                    final int z = chunkZ << 4;
                    this.start.postProcess(this.structureLevel, randomWithSeed((long) chunkX * this.r1 ^ (long) chunkZ * this.r2 ^ seed), new BoundingBox(x, z, x + 15, z + 15), chunkX, chunkZ);
                }
            } finally {
                manager.cleanChunks(seed);
            }
        }
    }

    /**
     * 该区块是否为所在 32×32 区域唯一的候选：regionSeed 后用三角形分布取偏移（两次抽样取平均）。
     * <p>
     * Whether the chunk is the region's single candidate; offsets use a triangular distribution
     * (two samples averaged) drawn from the region seed.
     */
    static boolean isCandidateChunk(long seed, int chunkX, int chunkZ) {
        final int regionX = regionCoordinate(chunkX);
        final int regionZ = regionCoordinate(chunkZ);
        final NukkitRandom random = randomWithSeed(regionSeed(seed, regionX, regionZ));
        final int range = SPACING - SEPARATION;
        final int offsetX = (random.nextBoundedInt(range) + random.nextBoundedInt(range)) / 2;
        final int offsetZ = (random.nextBoundedInt(range) + random.nextBoundedInt(range)) / 2;
        return chunkX == regionX * SPACING + offsetX && chunkZ == regionZ * SPACING + offsetZ;
    }

    /**
     * NukkitRandom(long) 把 -1 当成“取当前时间”，regionSeed 恰为 -1 时不能用构造器播种。
     * <p>
     * {@code NukkitRandom(long)} treats -1 as "use current time", so seed via {@code setSeed} instead.
     */
    static NukkitRandom randomWithSeed(long seed) {
        final NukkitRandom random = new NukkitRandom(0L);
        random.setSeed(seed);
        return random;
    }

    static int regionSeed(long seed, int regionX, int regionZ) {
        return (int) (regionX * REGION_X_MULTIPLIER + regionZ * REGION_Z_MULTIPLIER + seed + SALT);
    }

    /**
     * 与 PopulatorVillage 一致的负数整除修正（等价于 floor(chunk / SPACING)）。
     * <p>
     * Negative-safe region index (equivalent to floor(chunk / SPACING)), matching PopulatorVillage.
     */
    static int regionCoordinate(int chunk) {
        return (chunk < 0 ? chunk - (SPACING - 1) : chunk) / SPACING;
    }

    /**
     * 以区块中心为圆心、半径 29、4 格步长采样群系（与写入区块群系的同一个 selector），样本必须全是海洋/河流。
     * <p>
     * Samples biomes on a 4-block grid within radius 29 of the chunk centre using the same selector that
     * writes chunk biomes; every sample must be an ocean or river.
     */
    boolean hasValidBiomes(int chunkX, int chunkZ) {
        final int centerX = (chunkX << 4) + 8;
        final int centerZ = (chunkZ << 4) + 8;
        final int minQuartX = (centerX - OCEAN_RADIUS) >> 2;
        final int maxQuartX = (centerX + OCEAN_RADIUS) >> 2;
        final int minQuartZ = (centerZ - OCEAN_RADIUS) >> 2;
        final int maxQuartZ = (centerZ + OCEAN_RADIUS) >> 2;

        for (int quartX = minQuartX; quartX <= maxQuartX; quartX++) {
            for (int quartZ = minQuartZ; quartZ <= maxQuartZ; quartZ++) {
                if (!OCEAN_OR_RIVER[selector.pickBiome(quartX << 2, quartZ << 2).getId()]) {
                    return false;
                }
            }
        }
        return true;
    }

    public static class OceanMonumentStart extends StructureStart {

        public OceanMonumentStart(ChunkManager level, int chunkX, int chunkZ) {
            super(level, chunkX, chunkZ);
        }

        @Override
        public void generatePieces(ChunkManager level, int chunkX, int chunkZ) {
            pieces.add(new OceanMonumentPieces.MonumentBuilding(random, (chunkX << 4) - 21, (chunkZ << 4) - 21, BlockFace.Plane.HORIZONTAL.random(random)));
            calculateBoundingBox();
        }

        @Override
        public String getType() {
            return "OceanMonument";
        }
    }
}
