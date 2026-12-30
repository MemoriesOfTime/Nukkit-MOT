package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.ChunkRandom;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.level.generator.populator.type.PopulatorJigsawStructure;
import cn.nukkit.level.generator.structure.StructureBoundingBox;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;

import java.util.HashMap;
import java.util.Map;

/**
 * 紫水晶洞：每个区块 1/24 概率，半径 4–8，洞心 Y 限定在 -58..30；按到球壳的距离依次放置平滑玄武岩、
 * 方解石、紫水晶块（其中 8.3% 为紫水晶芽床），95% 的洞带一条水平裂纹，空腔内壁以 18% 概率朝相邻的
 * 紫水晶壳生成紫水晶簇。整个洞最多跨 2×2 区块，因此落在 population 的 3×3 窗口内。
 * <p>
 * Amethyst geode: 1-in-24 chunks, radius 4-8, centre Y limited to -58..30; layers smooth basalt,
 * calcite and amethyst (8.3% budding) by distance from the shell, 95% of geodes carry a horizontal
 * crack, and 18% of the cavity walls grow an amethyst cluster facing the adjacent shell. A geode
 * spans at most 2x2 chunks, so it stays inside the 3x3 population window.
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>)
 * AmethystGeodeFeature.
 */
public class PopulatorAmethystGeode extends PopulatorJigsawStructure {

    /** 每 24 个区块产出一个紫水晶洞。 / One geode per 24 chunks. */
    private static final int RARITY = 24;
    private static final int MIN_RADIUS = 4;
    /** 半径取值 4..8。 / Radius range 4..8. */
    private static final int RADIUS_RANGE = 5;
    /** 洞心 Y 的允许区间；与球半径一起决定洞的上下界。 / Centre-Y range, bounds the geode together with the radius. */
    private static final int MIN_CENTER_Y = -58;
    private static final int MAX_CENTER_Y = 30;
    /** 最外层厚度（按到球壳的距离计）与向外递增的分层边界。 / Outer layer width and the cumulative band limits. */
    private static final double OUTER_LAYER_WIDTH = 0.5;
    private static final int CALCITE_THICKNESS = 1;
    private static final int AMETHYST_THICKNESS = 1;
    private static final double CALCITE_LIMIT = OUTER_LAYER_WIDTH + CALCITE_THICKNESS;
    private static final double AMETHYST_LIMIT = CALCITE_LIMIT + AMETHYST_THICKNESS;
    private static final int CRACK_PERCENT = 95;
    private static final double CRACK_HALF_WIDTH = 1.5;
    private static final double CRACK_HALF_HEIGHT = 2.0;
    /** 紫水晶层换成芽床的比例：8.3%。 / Share of the amethyst layer replaced by budding amethyst: 8.3%. */
    private static final int BUDDING_PERMILLE = 83;
    private static final int CLUSTER_PERCENT = 18;

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom decoration, FullChunk chunk) {
        // 恢复未完成的洞时从保存的状态重放，只有 NukkitRandom 能由该状态还原，因此改用从装饰流派生的独立流。
        // An unfinished geode is replayed from its saved state, and only a NukkitRandom can be restored from one.
        // Draw from a separate stream derived from the decoration stream instead.
        NukkitRandom random = decoration instanceof ChunkRandom ? NukkitRandom.seeded(decoration.nextSignedInt()) : decoration;
        long randomState = random.getSeed();
        if (random.nextBoundedInt(RARITY) != 0) {
            return;
        }

        int centerX = (chunkX << 4) + random.nextBoundedInt(16);
        int centerZ = (chunkZ << 4) + random.nextBoundedInt(16);
        int radius = MIN_RADIUS + random.nextBoundedInt(RADIUS_RANGE);
        boolean cracked = random.nextBoundedInt(100) < CRACK_PERCENT;
        double crackAngle = Math.toRadians(random.nextBoundedInt(360));

        int minCenterY = Math.max(level.getMinBlockY(), MIN_CENTER_Y) + radius;
        int maxCenterY = Math.min(level.getMaxBlockY() - 1, MAX_CENTER_Y) - radius;
        if (minCenterY > maxCenterY) {
            return;
        }
        int centerY = minCenterY + random.nextBoundedInt(maxCenterY - minCenterY + 1);

        Geode geode = new Geode(centerX, centerY, centerZ, radius, cracked,
                Math.cos(crackAngle), Math.sin(crackAngle));
        // population 线程先完整记录 carve，保持随机消耗顺序；真实写入等覆盖区块 populate 后一次 flush
        // The population thread records the whole carve to keep the random order; the real write is
        // flushed once every covered chunk is populated
        DeferredBlockBuffer buffer = new DeferredBlockBuffer(level);
        carve(buffer, geode, random);
        whenChunksPopulated(new Start(chunk, randomState), bounds(geode),
                world -> buffer.flush(writeManager(world, level)));
    }

    private static StructureBoundingBox bounds(Geode geode) {
        return new StructureBoundingBox(
                new BlockVector3(geode.centerX() - geode.radius(), geode.centerY() - geode.radius(),
                        geode.centerZ() - geode.radius()),
                new BlockVector3(geode.centerX() + geode.radius(), geode.centerY() + geode.radius(),
                        geode.centerZ() + geode.radius()));
    }

    /**
     * 填充三层球壳、掏空空腔与裂纹，并在空腔内壁朝相邻紫水晶壳生成紫水晶簇。
     * <p>
     * Fills the three shell layers, hollows out the cavity and the crack, and grows amethyst clusters
     * on cavity walls facing an already-written amethyst shell. Cluster growth is inline with the
     * carve loop to keep the reference's random draw order and its partial-neighbour view.
     */
    private static void carve(ChunkManager level, Geode geode, NukkitRandom random) {
        int radius = geode.radius();
        for (int x = geode.centerX() - radius; x <= geode.centerX() + radius; x++) {
            for (int z = geode.centerZ() - radius; z <= geode.centerZ() + radius; z++) {
                for (int y = geode.centerY() - radius; y <= geode.centerY() + radius; y++) {
                    double dx = x - geode.centerX() + 0.5;
                    double dy = y - geode.centerY() + 0.5;
                    double dz = z - geode.centerZ() + 0.5;
                    double distFromShell = geode.distanceFromShell(dx, dy, dz);
                    if (distFromShell < 0) {
                        continue;
                    }
                    boolean crackedCell = geode.cracksAt(dx, dy, dz);
                    int blockId = crackedCell ? BlockID.AIR : layerBlockId(distFromShell);
                    // 裂纹格不抽随机数，保持与参考实现相同的随机消耗顺序
                    // Cracked cells draw nothing, keeping the reference's random consumption order
                    if (blockId == BlockID.AMETHYST_BLOCK && random.nextBoundedInt(1000) < BUDDING_PERMILLE) {
                        blockId = BlockID.BUDDING_AMETHYST;
                    }
                    level.setBlockAt(x, y, z, blockId);
                    if (blockId == BlockID.AIR && !crackedCell) {
                        BlockFace face = shellFace(level, x, y, z);
                        if (face != null && random.nextBoundedInt(100) < CLUSTER_PERCENT) {
                            level.setBlockAt(x, y, z, BlockID.AMETHYST_CLUSTER, face.getIndex());
                        }
                    }
                }
            }
        }
    }

    /**
     * 返回紫水晶簇的朝外面（背面贴住紫水晶壳），六个方向都无壳时返回 null。
     * <p>
     * Returns the outward face of the cluster (its back rests on the amethyst shell), or null when no
     * neighbour is a shell block.
     */
    private static BlockFace shellFace(ChunkManager level, int x, int y, int z) {
        BlockFace face = null;
        if (isAmethystShell(level, x + 1, y, z)) face = BlockFace.WEST;
        if (isAmethystShell(level, x - 1, y, z)) face = BlockFace.EAST;
        if (isAmethystShell(level, x, y + 1, z)) face = BlockFace.DOWN;
        if (isAmethystShell(level, x, y - 1, z)) face = BlockFace.UP;
        if (isAmethystShell(level, x, y, z + 1)) face = BlockFace.NORTH;
        if (isAmethystShell(level, x, y, z - 1)) face = BlockFace.SOUTH;
        return face;
    }

    private static boolean isAmethystShell(ChunkManager level, int x, int y, int z) {
        int blockId = level.getBlockIdAt(x, y, z);
        return blockId == BlockID.AMETHYST_BLOCK || blockId == BlockID.BUDDING_AMETHYST;
    }

    /**
     * 按到球壳的距离选出该格的方块，空腔返回空气。
     * <p>
     * Picks the block of a layer by its distance from the shell; the cavity returns air.
     */
    private static int layerBlockId(double distFromShell) {
        if (distFromShell <= OUTER_LAYER_WIDTH) {
            return BlockID.SMOOTH_BASALT;
        }
        if (distFromShell <= CALCITE_LIMIT) {
            return BlockID.CALCITE;
        }
        if (distFromShell <= AMETHYST_LIMIT) {
            return BlockID.AMETHYST_BLOCK;
        }
        return BlockID.AIR;
    }

    /**
     * 记录 layer 0 写入的区块访问器：读取优先返回已记录值，保证 shellFace 能看到本轮刚写的壳。
     * <p>
     * Chunk accessor that records layer-0 writes; reads prefer the recorded value so shellFace sees
     * the shell written earlier in the same carve.
     */
    private static final class DeferredBlockBuffer extends SimpleChunkManager {

        private final ChunkManager level;
        private final Map<BlockKey, int[]> blocks = new HashMap<>();

        private DeferredBlockBuffer(ChunkManager level) {
            super(level.getSeed());
            this.level = level;
        }

        @Override
        public int getBlockIdAt(int x, int y, int z, int layer) {
            if (layer == 0) {
                final int[] block = this.blocks.get(new BlockKey(x, y, z));
                if (block != null) {
                    return block[0];
                }
            }
            return this.level.getBlockIdAt(x, y, z, layer);
        }

        @Override
        public int getBlockDataAt(int x, int y, int z, int layer) {
            if (layer == 0) {
                final int[] block = this.blocks.get(new BlockKey(x, y, z));
                if (block != null) {
                    return block[1];
                }
            }
            return this.level.getBlockDataAt(x, y, z, layer);
        }

        @Override
        public boolean setBlockAtLayer(int x, int y, int z, int layer, int id, int data) {
            if (y < this.getMinBlockY() || y > this.getMaxBlockY()) {
                return false;
            }
            if (layer == 0) {
                this.blocks.put(new BlockKey(x, y, z), new int[]{id, data});
            }
            return true;
        }

        private void flush(ChunkManager target) {
            for (Map.Entry<BlockKey, int[]> entry : this.blocks.entrySet()) {
                final BlockKey pos = entry.getKey();
                // 等待期间可能放入了原版 features_cannot_replace 列出的方块。
                // Check features_cannot_replace at flush time, after neighbouring population.
                if (!canReplace(target.getBlockIdAt(pos.x(), pos.y(), pos.z()))) continue;
                final int[] block = entry.getValue();
                target.setBlockAtLayer(pos.x(), pos.y(), pos.z(), 0, block[0], block[1]);
            }
        }

        private static boolean canReplace(int id) {
            return switch (id) {
                case BlockID.BEDROCK, BlockID.MONSTER_SPAWNER, BlockID.CHEST, BlockID.END_PORTAL_FRAME,
                        BlockID.REINFORCED_DEEPSLATE, BlockID.TRIAL_SPAWNER, BlockID.VAULT -> false;
                default -> true;
            };
        }

        @Override
        public BaseFullChunk getChunk(int chunkX, int chunkZ) {
            return this.level.getChunk(chunkX, chunkZ);
        }

        @Override
        public void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk) {
            throw new UnsupportedOperationException("Geode buffer resolves chunks by coordinate");
        }

        @Override
        public int getMinBlockY() {
            return this.level.getMinBlockY();
        }

        @Override
        public int getMaxBlockY() {
            return this.level.getMaxBlockY();
        }
    }

    /**
     * layer 0 的方块坐标；同一格重复写入时由 map 保留最后一次。
     * <p>
     * Layer-0 block position; repeated writes to one cell keep the last value in the map.
     */
    private record BlockKey(int x, int y, int z) {
    }

    /**
     * 单次紫水晶洞的几何参数。
     * <p>
     * Geometry of one geode.
     */
    private record Geode(int centerX, int centerY, int centerZ, int radius,
                         boolean cracked, double crackDirX, double crackDirZ) {

        /** 格点到球壳的距离：正值在球内，负值在球外。 / Distance to the shell: positive inside, negative outside. */
        double distanceFromShell(double dx, double dy, double dz) {
            return this.radius - Math.sqrt(dx * dx + dy * dy + dz * dz);
        }

        /**
         * 格点是否被水平裂纹掏空；裂纹从洞心出发、略长于半径，因此会切断球壳。
         * <p>
         * Whether the crack hollows out the cell; it starts at the centre and runs slightly past the
         * radius, so it cuts through the shell.
         */
        boolean cracksAt(double dx, double dy, double dz) {
            if (!this.cracked) {
                return false;
            }
            double along = dx * this.crackDirX + dz * this.crackDirZ;
            double side = Math.abs(dx * -this.crackDirZ + dz * this.crackDirX);
            return along > 0.0 && along <= this.radius + 1.0
                    && side <= CRACK_HALF_WIDTH && Math.abs(dy) <= CRACK_HALF_HEIGHT;
        }
    }
}
