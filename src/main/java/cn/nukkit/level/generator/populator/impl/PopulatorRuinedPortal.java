package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.block.BlockLayer;
import cn.nukkit.block.BlockSlab;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.Normal;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.level.generator.loot.RuinedPortalChest;
import cn.nukkit.level.generator.populator.type.PopulatorJigsawStructure;
import cn.nukkit.level.generator.structure.RandomSpreadPlacement;
import cn.nukkit.level.generator.structure.StructureBoundingBox;
import cn.nukkit.level.generator.structure.data.JigsawTemplate;
import cn.nukkit.level.generator.structure.data.JigsawTemplates;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.ChunkVector2;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.plugin.InternalPlugin;

import java.util.ArrayList;
import java.util.List;

/**
 * 废弃传送门：按 40×40 区块区域散布候选区块（下界 25×25），按群系决定高度模式并放置 13 个模板之一。
 * 群系 setup 的 mossiness/vines 等属性尚未建模。
 * <p>
 * Ruined portal: one candidate per 40x40 chunk region (25x25 in the Nether), picks a height mode from the
 * biome and places one of the 13 templates. Post-processing mirrors PowerNukkitX: template air below sea
 * level turns into water, jigsaw placeholders become netherrack, obsidian may crack into crying obsidian,
 * and Nether biomes swap the stone-brick palette for polished blackstone. Biome setup attributes such as
 * mossiness and vines are not modeled yet.
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>)
 * PopulatorRuinedPortal.
 */
public class PopulatorRuinedPortal extends PopulatorJigsawStructure {
    public static final String NAME = "ruined_portal";

    static final RegionRule OVERWORLD_RULE = new RegionRule(40, 15);
    static final RegionRule NETHER_RULE = new RegionRule(25, 10);

    private static final long SALT = 40552231L;
    private static final long REGION_X_MULTIPLIER = 0x4f9939f508L;
    private static final long REGION_Z_MULTIPLIER = 0x1ef1565bd5L;

    /**
     * 结构原点距区块原点的偏移，与参考实现一致；模板最宽 16 格，因此最多跨 2×2 区块。
     * <p>
     * Origin offset inside the chunk, matching the reference; templates are at most 16 wide, so the
     * footprint spans at most 2x2 chunks.
     */
    private static final int ORIGIN_OFFSET = 7;

    private static final int MIN_HEIGHT_ABOVE_FLOOR = 15;
    private static final int STONE_BRICK_SLAB_TYPE = 5;
    private static final int STONE_BRICK_WALL_TYPE_MASK = 0x07;
    private static final int STONE_BRICK_WALL_TYPE = 7;

    private static final String[] PORTALS = {
            "ruined_portal/portal_1",
            "ruined_portal/portal_2",
            "ruined_portal/portal_3",
            "ruined_portal/portal_4",
            "ruined_portal/portal_5",
            "ruined_portal/portal_6",
            "ruined_portal/portal_7",
            "ruined_portal/portal_8",
            "ruined_portal/portal_9",
            "ruined_portal/portal_10"
    };
    private static final String[] GIANT_PORTALS = {
            "ruined_portal/giant_portal_1",
            "ruined_portal/giant_portal_2",
            "ruined_portal/giant_portal_3"
    };

    private static final int[][] WATER_NEIGHBOURS = {
            {0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}
    };

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        new PortalJob(level, new ChunkVector2(chunkX, chunkZ)).generate(chunk);
    }

    /**
     * 该区块是否为所在区域的唯一候选：区域种子播种后按线性分布取 X/Z 偏移。
     * <p>
     * Whether the chunk is its region's single candidate; X/Z offsets are drawn linearly from the
     * region seed.
     */
    static boolean isCandidateChunk(long seed, ChunkVector2 chunk, RegionRule rule) {
        return RandomSpreadPlacement.isCandidate(seed, chunk.getX(), chunk.getZ(),
                rule.spacing(), rule.separation(), (int) SALT, RandomSpreadPlacement.Spread.LINEAR);
    }

    /**
     * 把两个坐标都混进种子的低 32 位；{@code Level.chunkHash} 把 x 放在高 32 位，会被
     * {@link NukkitRandom#setSeed(long)} 截断。
     * <p>
     * Mixes both coordinates into the low 32 bits: {@code Level.chunkHash} puts x in the high 32 bits,
     * which {@link NukkitRandom#setSeed(long)} discards.
     */
    private static long coordinateSeed(long seed, int x, int z) {
        return seed + x * REGION_X_MULTIPLIER + z * REGION_Z_MULTIPLIER;
    }

    /**
     * NukkitRandom(long) 把 -1 当成“取当前时间”，因此统一用 setSeed 播种。
     * <p>
     * {@code NukkitRandom(long)} treats -1 as "use current time", so seed via {@code setSeed} instead.
     */
    static NukkitRandom randomWithSeed(long seed) {
        return NukkitRandom.seeded(seed);
    }

    /**
     * 下界群系把石砖系列换成磨制黑石系列；返回打包的旧版 ID，{@code -1} 表示保留原地形。
     * <p>
     * Nether biomes swap the stone-brick palette for polished blackstone; returns the packed legacy id,
     * or {@code -1} to keep the terrain.
     */
    static int netherPalette(int id, int data) {
        if (id == BlockID.STONE && data == 0) {
            return BlockID.POLISHED_BLACKSTONE << Block.DATA_BITS;
        }
        if (id == BlockID.IRON_BARS) {
            return BlockID.CHAIN_BLOCK << Block.DATA_BITS;
        }
        if (id == BlockID.STONE_BRICKS) {
            return switch (data) {
                case 1 -> -1;
                case 2 -> BlockID.CRACKED_POLISHED_BLACKSTONE_BRICKS << Block.DATA_BITS;
                case 3 -> BlockID.CHISELED_POLISHED_BLACKSTONE << Block.DATA_BITS;
                default -> BlockID.POLISHED_BLACKSTONE_BRICKS << Block.DATA_BITS;
            };
        }
        if (id == BlockID.STONE_SLAB && (data & BlockSlab.SLAB_BLOCK_TYPE_BIT) == STONE_BRICK_SLAB_TYPE) {
            return BlockID.POLISHED_BLACKSTONE_BRICK_SLAB << Block.DATA_BITS | (data & BlockSlab.SLAB_TOP_BIT);
        }
        if (id == BlockID.DOUBLE_STONE_SLAB && (data & BlockSlab.SLAB_BLOCK_TYPE_BIT) == STONE_BRICK_SLAB_TYPE) {
            return BlockID.POLISHED_BLACKSTONE_DOUBLE_SLAB << Block.DATA_BITS;
        }
        if (id == BlockID.STONE_BRICK_STAIRS) {
            return BlockID.POLISHED_BLACKSTONE_BRICK_STAIRS << Block.DATA_BITS | (data & 0x07);
        }
        if (id == BlockID.STONE_WALL && (data & STONE_BRICK_WALL_TYPE_MASK) == STONE_BRICK_WALL_TYPE) {
            return BlockID.POLISHED_BLACKSTONE_WALL << Block.DATA_BITS | remapWallMeta(data);
        }
        return id << Block.DATA_BITS | data;
    }

    /**
     * 旧版墙 meta 低 3 位是材质，连接方向从 bit 4 开始；磨制黑石墙没有材质位，连接方向从 bit 0 开始，
     * 因此要把东/北/南/西与柱位重新排布。
     * <p>
     * Legacy wall meta spends its low 3 bits on the material, so the connection fields start at bit 4;
     * polished blackstone wall has no material field and packs them from bit 0, so the east/north/south/
     * west/post fields must be re-packed.
     */
    private static int remapWallMeta(int data) {
        final int east = data >> 4 & 0x03;
        final int north = data >> 6 & 0x03;
        final int south = data >> 8 & 0x03;
        final int west = data >> 10 & 0x03;
        final int post = data >> 12 & 0x01;
        return east | north << 2 | south << 4 | west << 6 | post << 8;
    }

    private static boolean isDesertBiome(int biome) {
        return biome == EnumBiome.DESERT.id || biome == EnumBiome.DESERT_HILLS.id
                || biome == EnumBiome.DESERT_M.id;
    }

    static boolean isMangroveSwamp(int biome) {
        return biome == EnumBiome.MANGROVE_SWAMP.id;
    }

    private static boolean isJungleOrSwampBiome(int biome) {
        return biome == EnumBiome.JUNGLE.id || biome == EnumBiome.JUNGLE_HILLS.id
                || biome == EnumBiome.JUNGLE_EDGE.id || biome == EnumBiome.BAMBOO_JUNGLE.id
                || biome == EnumBiome.BAMBOO_JUNGLE_HILLS.id || biome == EnumBiome.JUNGLE_M.id
                || biome == EnumBiome.JUNGLE_EDGE_M.id || biome == EnumBiome.SWAMP.id
                || biome == EnumBiome.SWAMPLAND_M.id;
    }

    static boolean isMountainBiome(int biome) {
        return biome == EnumBiome.EXTREME_HILLS.id || biome == EnumBiome.EXTREME_HILLS_EDGE.id
                || biome == EnumBiome.EXTREME_HILLS_PLUS.id || biome == EnumBiome.EXTREME_HILLS_M.id
                || biome == EnumBiome.EXTREME_HILLS_PLUS_M.id || biome == EnumBiome.STONE_BEACH.id
                || biome == EnumBiome.JAGGED_PEAKS.id || biome == EnumBiome.FROZEN_PEAKS.id
                || biome == EnumBiome.SNOWY_SLOPES.id || biome == EnumBiome.GROVE.id
                || biome == EnumBiome.MEADOW.id || biome == EnumBiome.STONY_PEAKS.id
                || biome == EnumBiome.CHERRY_GROVE.id;
    }

    /**
     * 确定的高度模式；山地与默认群系随机分支返回 null。
     * 红树林沼泽按原版用洋底高度，旧沼泽/沼泽变种保留既有陆地高度以保持旧存档结构位置不变。
     * <p>
     * Deterministic height modes; mountain and default random branches return null.
     * Mangrove swamp uses ocean floor like vanilla, while legacy swamp/swampland keep land surface
     * to preserve existing portal placement in old worlds.
     */
    static PortalHeight fixedHeightMode(int biome) {
        if (isDesertBiome(biome)) {
            return PortalHeight.PARTLY_BURIED;
        }
        if (isMangroveSwamp(biome)) {
            return PortalHeight.ON_OCEAN_FLOOR;
        }
        if (isJungleOrSwampBiome(biome)) {
            return PortalHeight.ON_LAND_SURFACE;
        }
        if (isOceanBiome(biome)) {
            return PortalHeight.ON_OCEAN_FLOOR;
        }
        if (isNetherBiome(biome)) {
            return PortalHeight.IN_NETHER;
        }
        return null;
    }

    private static boolean isOceanBiome(int biome) {
        return biome == EnumBiome.OCEAN.id || biome == EnumBiome.DEEP_OCEAN.id
                || biome == EnumBiome.FROZEN_OCEAN.id || biome == EnumBiome.NEW_FROZEN_OCEAN.id
                || biome == EnumBiome.DEEP_FROZEN_OCEAN.id || biome == EnumBiome.WARM_OCEAN.id
                || biome == EnumBiome.DEEP_WARM_OCEAN.id || biome == EnumBiome.LUKEWARM_OCEAN.id
                || biome == EnumBiome.DEEP_LUKEWARM_OCEAN.id || biome == EnumBiome.COLD_OCEAN.id
                || biome == EnumBiome.DEEP_COLD_OCEAN.id;
    }

    private static boolean isNetherBiome(int biome) {
        return biome == EnumBiome.HELL.id || biome == EnumBiome.SOUL_SAND_VALLEY.id
                || biome == EnumBiome.CRIMSON_FOREST.id || biome == EnumBiome.WARPED_FOREST.id
                || biome == EnumBiome.BASALT_DELTAS.id;
    }

    /**
     * 散布参数：区域边长与最小间距。
     * <p>
     * Spread settings: region side length and minimum separation.
     */
    record RegionRule(int spacing, int separation) {

        int range() {
            return this.spacing - this.separation;
        }
    }

    enum PortalHeight {
        ON_LAND_SURFACE,
        PARTLY_BURIED,
        ON_OCEAN_FLOOR,
        IN_MOUNTAIN,
        UNDERGROUND,
        IN_NETHER
    }

    /**
     * 模板占地范围（原点 X/Z 与模板本身）；Y 在选定高度后另行传入。
     * <p>
     * Template footprint: origin X/Z plus the template itself; Y is supplied once the height is chosen.
     */
    private record Bounds(int x, int z, JigsawTemplate template) {

        int sizeX() {
            return this.template.getSizeX();
        }

        int sizeY() {
            return this.template.getSizeY();
        }

        int sizeZ() {
            return this.template.getSizeZ();
        }
    }

    /**
     * 只记录 layer 0 写入的区块访问器，读取仍走真实区块；用于「先记录、后后处理」。
     * <p>
     * Chunk accessor that records layer-0 writes while reads go to the real chunks, so placement can be
     * post-processed before anything is flushed.
     */
    private static final class TemplateRecorder extends SimpleChunkManager {

        private final ChunkManager level;
        private final List<int[]> blocks = new ArrayList<>();

        private TemplateRecorder(ChunkManager level) {
            super(level.getSeed());
            this.level = level;
        }

        @Override
        public BaseFullChunk getChunk(int chunkX, int chunkZ) {
            return this.level.getChunk(chunkX, chunkZ);
        }

        @Override
        public void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk) {
            throw new UnsupportedOperationException("Recording chunk manager only records template writes");
        }

        @Override
        public int getMinBlockY() {
            return this.level.getMinBlockY();
        }

        @Override
        public int getMaxBlockY() {
            return this.level.getMaxBlockY();
        }

        @Override
        public boolean setBlockAtLayer(int x, int y, int z, int layer, int id, int data) {
            if (layer == 0) {
                this.blocks.add(new int[]{x, y, z, id, data});
            }
            return true;
        }
    }

    /**
     * 单个候选区块的结构放置过程：population 线程只做候选、随机与模板选择，写入等全部覆盖区块
     * populate 后由闸门在主线程回调。
     * <p>
     * One candidate chunk's placement: the population thread only picks the candidate, random draws and
     * template; the write waits for the gate until every covered chunk is populated.
     */
    private final class PortalJob {

        /** 写入访问器；回调阶段替换为 provider 解析器。 / Write accessor, replaced by the provider resolver in the callback. */
        private ChunkManager level;
        private final ChunkManager sourceLevel;
        private final ChunkVector2 chunkPos;
        private final long seed;
        private NukkitRandom random;
        private boolean nether;
        private PortalHeight height;
        private Bounds bounds;
        private boolean airPocket;
        private Level world;

        private PortalJob(ChunkManager level, ChunkVector2 chunkPos) {
            this.level = level;
            this.sourceLevel = level;
            this.chunkPos = chunkPos;
            this.seed = level.getSeed();
        }

        private void generate(FullChunk chunk) {
            final int biome = chunk.getBiomeId(7, 7);
            this.nether = isNetherBiome(biome);
            if (!isCandidateChunk(this.seed, this.chunkPos, this.nether ? NETHER_RULE : OVERWORLD_RULE)) {
                return;
            }

            this.random = randomWithSeed(coordinateSeed(this.seed, this.chunkPos.getX(), this.chunkPos.getZ()));
            this.height = heightMode(biome);
            this.bounds = new Bounds((this.chunkPos.getX() << 4) + ORIGIN_OFFSET,
                    (this.chunkPos.getZ() << 4) + ORIGIN_OFFSET, pickTemplate());
            this.airPocket = this.height == PortalHeight.IN_NETHER && this.random.nextFloat() < 0.5f;
            final int minX = this.bounds.x();
            final int minZ = this.bounds.z();
            final int maxX = minX + this.bounds.sizeX() - 1;
            final int maxZ = minZ + this.bounds.sizeZ() - 1;
            whenChunksPopulated(new Start(chunk, 0),
                    new StructureBoundingBox(new BlockVector3(minX, 0, minZ), new BlockVector3(maxX, 0, maxZ)),
                    this::placeDeferred);
        }

        private void placeDeferred(Level world) {
            this.world = world;
            this.level = writeManager(world, this.sourceLevel);
            final int y = this.findSuitableY(this.bounds, this.height, this.airPocket);
            if (y == Integer.MIN_VALUE) {
                this.warnMissingSurface();
                return;
            }
            this.place(this.bounds, clampY(y, this.bounds));
        }

        private JigsawTemplate pickTemplate() {
            final boolean big = this.random.nextBoundedInt(20) == 0;
            return JigsawTemplates.require(big
                    ? GIANT_PORTALS[this.random.nextBoundedInt(GIANT_PORTALS.length)]
                    : PORTALS[this.random.nextBoundedInt(PORTALS.length)]);
        }

        private void place(Bounds bounds, int y) {
            final List<Vector3> chests = new ArrayList<>();
            final List<Vector3> magma = new ArrayList<>();
            for (int[] block : postProcessAll(recordPlacement(bounds, y), chests, magma)) {
                placeBlock(block);
            }
            spawnChests(chests);
            updateMagma(magma);
        }

        private void placeBlock(int[] block) {
            int x = block[0], y = block[1], z = block[2];
            int layer = this.level.getBlockIdAt(x, y, z, BlockLayer.WATERLOGGED);
            boolean wet = isWater(layer) || isWater(this.level.getBlockIdAt(x, y, z));
            this.level.setBlockAt(x, y, z, block[3], block[4]);
            if (wet) {
                boolean waterloggable = Block.get(block[3], block[4]).getWaterloggingType()
                        != Block.WaterloggingType.NO_WATERLOGGING;
                if (waterloggable || isWater(layer)) {
                    this.level.setBlockAtLayer(x, y, z, BlockLayer.WATERLOGGED, waterloggable ? BlockID.STILL_WATER : BlockID.AIR, 0);
                }
            }
        }

        /**
         * 把模板夹进世界高度；否则靠近顶端的表面会让模板上缘被区块静默丢弃。
         * <p>
         * Clamps the template into the world height; otherwise a surface near the top silently drops
         * the template's upper edge.
         */
        private int clampY(int y, Bounds bounds) {
            final int minY = this.level.getMinBlockY();
            final int maxY = Math.max(minY, this.level.getMaxBlockY() - bounds.sizeY() + 1);
            return Math.max(minY, Math.min(y, maxY));
        }

        private PortalHeight heightMode(int biome) {
            PortalHeight fixed = fixedHeightMode(biome);
            if (fixed != null) {
                return fixed;
            }
            if (isMountainBiome(biome)) {
                return this.random.nextBoolean() ? PortalHeight.ON_LAND_SURFACE : PortalHeight.IN_MOUNTAIN;
            }
            return this.random.nextBoolean() ? PortalHeight.ON_LAND_SURFACE : PortalHeight.UNDERGROUND;
        }

        /**
         * 先按高度模式取一个候选 Y，再向下找四个角至少三个站在实心地面上的 Y；找不到时返回最低可生成高度。
         * <p>
         * Picks a candidate Y for the height mode, then walks down until at least three of the four
         * footprint corners stand on opaque ground; falls back to the lowest generation height.
         */
        private int findSuitableY(Bounds bounds, PortalHeight height, boolean airPocket) {
            final int minY = this.level.getMinBlockY() + MIN_HEIGHT_ABOVE_FLOOR;
            final int surfaceY = surfaceY(bounds.x() + (bounds.sizeX() >> 1),
                    bounds.z() + (bounds.sizeZ() >> 1), height == PortalHeight.ON_OCEAN_FLOOR);
            if (surfaceY == Integer.MIN_VALUE) {
                return Integer.MIN_VALUE;
            }
            final int candidate = switch (height) {
                case IN_NETHER -> airPocket ? this.random.nextRange(32, 100)
                        : (this.random.nextBoolean() ? this.random.nextRange(27, 29) : this.random.nextRange(29, 100));
                case IN_MOUNTAIN -> randomWithin(70, surfaceY - bounds.sizeY());
                case UNDERGROUND -> randomWithin(minY, surfaceY - bounds.sizeY());
                case PARTLY_BURIED -> surfaceY - bounds.sizeY() + this.random.nextRange(2, 8);
                default -> surfaceY;
            };

            final int maxX = bounds.x() + bounds.sizeX() - 1;
            final int maxZ = bounds.z() + bounds.sizeZ() - 1;
            int y;
            for (y = candidate; y > minY; y--) {
                int opaque = 0;
                if (isOpaqueGround(bounds.x(), y, bounds.z())) {
                    opaque++;
                }
                if (isOpaqueGround(maxX, y, bounds.z())) {
                    opaque++;
                }
                if (isOpaqueGround(bounds.x(), y, maxZ)) {
                    opaque++;
                }
                if (isOpaqueGround(maxX, y, maxZ)) {
                    opaque++;
                }
                if (opaque >= 3) {
                    return y;
                }
            }
            return y;
        }

        /**
         * 地表第一格空气的高度；海底模式下继续下探穿过水体，得到洋底。区块不可用时返回
         * {@link Integer#MIN_VALUE}，调用方必须放弃整座传送门而不是接着写半结构。
         * <p>
         * Y of the first air cell above the surface; in ocean-floor mode it descends through the water
         * column to reach the sea bed. Returns {@link Integer#MIN_VALUE} when the chunk is unavailable, so
         * the caller must skip the whole portal instead of writing a half structure.
         */
        private int surfaceY(int x, int z, boolean oceanFloor) {
            final BaseFullChunk surfaceChunk = this.level.getChunk(x >> 4, z >> 4);
            if (surfaceChunk == null) {
                return Integer.MIN_VALUE;
            }
            int y = surfaceChunk.getHighestBlockAt(x & 0xf, z & 0xf);
            if (oceanFloor) {
                while (y > this.level.getMinBlockY() && isWater(this.level.getBlockIdAt(x, y, z))) {
                    y--;
                }
            }
            return y + 1;
        }

        private boolean isOpaqueGround(int x, int y, int z) {
            final Block block = Block.get(this.level.getBlockIdAt(x, y, z), this.level.getBlockDataAt(x, y, z));
            return block.isSolid() && !block.canBeReplaced() && !block.isTransparent();
        }

        /**
         * 模板空气是否应改成水：海平面以下且原方块本身或六个邻居是水。
         * <p>
         * Whether template air should become water: below sea level with water at the cell or any of its
         * six neighbours.
         */
        private boolean shouldFillAirWithWater(int x, int y, int z) {
            if (y >= Normal.seaHeight) {
                return false;
            }
            if (isWater(this.level.getBlockIdAt(x, y, z))) {
                return true;
            }
            for (int[] offset : WATER_NEIGHBOURS) {
                if (isWater(this.level.getBlockIdAt(x + offset[0], y + offset[1], z + offset[2]))) {
                    return true;
                }
            }
            return false;
        }

        /**
         * 先把模板写进暂存区，后处理阶段再统一读取原始地形；与参考实现的 BlockManager 语义一致。
         * <p>
         * Records the template first and post-processes against the untouched terrain afterwards, matching
         * the reference implementation's BlockManager semantics.
         */
        private List<int[]> recordPlacement(Bounds bounds, int y) {
            final TemplateRecorder recorder = new TemplateRecorder(this.level);
            JigsawTemplates.place(bounds.template().getName(), recorder, bounds.x(), y, bounds.z(), 0, 0);
            return recorder.blocks;
        }

        private List<int[]> postProcessAll(List<int[]> blocks, List<Vector3> chests, List<Vector3> magma) {
            final List<int[]> result = new ArrayList<>(blocks.size());
            for (int[] block : blocks) {
                if (postProcessBlock(block, chests, magma)) {
                    result.add(block);
                }
            }
            return result;
        }

        /**
         * 逐方块后处理，返回 {@code false} 表示放弃这次写入、保留原地形（苔石砖）。
         * <p>
         * Per-block post-processing; {@code false} drops the write and keeps the terrain (mossy stone bricks).
         */
        private boolean postProcessBlock(int[] block, List<Vector3> chests, List<Vector3> magma) {
            if (block[3] == BlockID.AIR) {
                if (shouldFillAirWithWater(block[0], block[1], block[2])) {
                    block[3] = BlockID.STILL_WATER;
                    block[4] = 0;
                }
                return true;
            }
            final int converted = convertBlock(block);
            if (converted < 0) {
                return false;
            }
            block[3] = converted >> Block.DATA_BITS;
            block[4] = converted & Block.DATA_MASK;
            if (block[3] == BlockID.CHEST) {
                chests.add(new Vector3(block[0], block[1], block[2]));
            } else if (block[3] == BlockID.MAGMA) {
                magma.add(new Vector3(block[0], block[1], block[2]));
            }
            return true;
        }

        /**
         * 方块替换规则；返回打包的旧版 ID，{@code -1} 表示保留原地形。
         * <p>
         * Block replacement rules; returns the packed legacy id, or {@code -1} to keep the terrain.
         */
        private int convertBlock(int[] block) {
            final int id = block[3];
            final int data = block[4];
            if (id == BlockID.JIGSAW) {
                return BlockID.NETHERRACK << Block.DATA_BITS;
            }
            if (id == BlockID.LAVA && isWater(this.level.getBlockIdAt(block[0], block[1] + 1, block[2]))) {
                return BlockID.OBSIDIAN << Block.DATA_BITS;
            }
            if (id == BlockID.OBSIDIAN && this.random.nextBoundedInt(5) == 0) {
                return BlockID.CRYING_OBSIDIAN << Block.DATA_BITS;
            }
            return this.nether ? netherPalette(id, data) : id << Block.DATA_BITS | data;
        }

        private void spawnChests(List<Vector3> chests) {
            if (chests.isEmpty()) {
                return;
            }
            final Level target = resolveWorld(chests.get(0));
            if (target == null) {
                warnMissingWorld("chest block entities");
                return;
            }
            for (Vector3 pos : chests) {
                final ListTag<CompoundTag> items = new ListTag<>("Items");
                RuinedPortalChest.get().create(items, randomWithSeed(chestSeed(pos)));
                final CompoundTag tag = BlockEntity.getDefaultCompound(pos, BlockEntity.CHEST).putList(items);
                BlockActorSpawnTask.place(target, tag, 2);
            }
        }

        /**
         * 优先使用闸门回调的 Level；没有时从写入访问器当前解析到的区块取 provider。
         * <p>
         * Prefers the gate callback's level; otherwise resolves the provider of the chunk behind the
         * write accessor, never the population chunk captured by the population thread.
         */
        private Level resolveWorld(Vector3 pos) {
            if (this.world != null) {
                return this.world;
            }
            final BaseFullChunk chunk = this.level.getChunk(pos.getFloorX() >> 4, pos.getFloorZ() >> 4);
            return chunk == null || chunk.getProvider() == null ? null : chunk.getProvider().getLevel();
        }

        private void warnMissingWorld(String part) {
            Server server = Server.getInstance();
            if (server != null) {
                server.getLogger().warning("Skipping ruined portal " + part + " at chunk "
                        + this.chunkPos.getX() + ", " + this.chunkPos.getZ() + ": level is unavailable");
            }
        }

        private void warnMissingSurface() {
            Server server = Server.getInstance();
            if (server != null) {
                server.getLogger().warning("Skipping ruined portal at chunk " + this.chunkPos.getX() + ", "
                        + this.chunkPos.getZ() + ": surface chunk is unavailable");
            }
        }

        /**
         * 战利品按箱子自身位置播种，保证同一世界同一箱子的内容稳定。
         * <p>
         * Loot is seeded from the chest position so the same world always yields the same contents.
         */
        private long chestSeed(Vector3 pos) {
            long mixed = this.seed;
            mixed ^= 0x9E3779B97F4A7C15L * pos.getFloorX();
            mixed ^= 0xC2B2AE3D27D4EB4FL * pos.getFloorY();
            mixed ^= 0x165667B19E3779F9L * pos.getFloorZ();
            return mixed;
        }

        /**
         * 岩浆需要邻居更新才会决定是否流动；放到主线程延后执行，避免在 population 线程里改 Level 状态。
         * <p>
         * Magma needs a neighbour update before it can flow; run it on the main thread instead of touching
         * Level state from the population thread.
         */
        private void updateMagma(List<Vector3> magma) {
            if (magma.isEmpty()) {
                return;
            }
            final Level target = resolveWorld(magma.get(0));
            if (target == null) {
                warnMissingWorld("magma updates");
                return;
            }
            Server.getInstance().getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE, () -> {
                for (Vector3 pos : magma) {
                    target.getBlock(pos).onUpdate(Level.BLOCK_UPDATE_NORMAL);
                }
            }, 2);
        }

        private int randomWithin(int start, int end) {
            return start < end ? this.random.nextRange(start, end) : end;
        }

        private boolean isWater(int id) {
            return id == BlockID.WATER || id == BlockID.STILL_WATER;
        }
    }
}
