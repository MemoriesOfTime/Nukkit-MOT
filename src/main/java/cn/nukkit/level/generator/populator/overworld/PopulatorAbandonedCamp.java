package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.Server;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.block.BlockTypes;
import cn.nukkit.level.generator.loot.AbandonedCampChest;
import cn.nukkit.level.generator.loot.RandomizableContainer;
import cn.nukkit.level.generator.populator.type.PopulatorJigsawStructure;
import cn.nukkit.level.generator.structure.RandomSpreadPlacement;
import cn.nukkit.level.generator.structure.StructureBoundingBox;
import cn.nukkit.level.generator.structure.StructureRotation;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;

import java.util.ArrayList;
import java.util.List;

/**
 * 废弃营地：每 37×37 区块区域取一个候选区块，在适宜群系的地表搭建帐篷、营地、营火、箱子与树。
 * <p>
 * Abandoned camp: one candidate chunk per 37x37 region; on suitable biomes it builds a tent, a campsite,
 * an extinguished campfire, chests/barrels and a tree on the surface. The layout follows the vanilla
 * 26.4 {@code data/minecraft/structure/abandoned_camp} tent + campsite jigsaw assembly, rewritten with
 * MOT legacy blocks because {@code structures/structures.nbt} ships no abandoned-camp templates.
 * <p>
 * 与 {@code random_spread} 对齐的参数：spacing 37、separation 8、salt 91231127。
 * <p>
 * Random-spread constants match vanilla: spacing 37, separation 8, salt 91231127.
 */
public class PopulatorAbandonedCamp extends PopulatorJigsawStructure {
    public static final String NAME = "abandoned_camp";

    static final int SPACING = 37;
    static final int SEPARATION = 8;
    static final int SALT = 91231127;

    private static final int BIOME_SAMPLE = 7;
    private static final int NO_SURFACE = Integer.MIN_VALUE;
    /** 允许的地表高差；更大就跳过，避免在陡坡上悬空。 / Accepted surface height spread; steeper sites are skipped. */
    static final int MAX_HEIGHT_VARIATION = 3;

    /**
     * 归一化占地：帐篷 x=0..7，营地 x=-10..-1，两者在 x=0/-1 相接。
     * <p>
     * Normalized footprint: tent at x=0..7, campsite at x=-10..-1, joined at x=0/-1.
     */
    private static final int SIZE_X = 18;
    private static final int SIZE_Z = 10;
    private static final int LOCAL_MIN_X = -10;
    private static final int LOCAL_MIN_Z = -1;
    /** 清空和搭建的最大高度（相对地表）。 / Maximum build/clear height above the surface. */
    private static final int CAMP_HEIGHT = 7;

    private static final int TENT_CHEST_X = 5;
    private static final int TENT_CHEST_Z = 1;

    private static final int OAK = 0;
    private static final int SPRUCE = 1;
    private static final int BIRCH = 2;
    private static final int JUNGLE = 3;
    private static final int ACACIA = 4;
    private static final int CHERRY = 5;
    private static final int PALE_OAK = 6;
    private static final int POPLAR = 7;

    private static final int[] TRUNK_IDS = {
            BlockID.LOG, BlockID.LOG, BlockID.LOG, BlockID.LOG, BlockID.LOG2,
            BlockID.CHERRY_LOG, BlockID.PALE_OAK_LOG, BlockID.POPLAR_LOG
    };
    private static final int[] TRUNK_METAS = {0, 1, 2, 3, 0, 0, 0, 0};
    private static final int[] LEAF_IDS = {
            BlockID.LEAVES, BlockID.LEAVES, BlockID.LEAVES, BlockID.LEAVES, BlockID.LEAVES2,
            BlockID.CHERRY_LEAVES, BlockID.PALE_OAK_LEAVES, BlockID.ORANGE_POPLAR_LEAVES
    };
    private static final int[] LEAF_METAS = {0x4, 0x5, 0x6, 0x7, 0x4, 0, 0, 0};

    private static final boolean[] CAMP_BIOMES = new boolean[256];

    static {
        // 原版 has_structure/abandoned_camp 标签的 18 个群系齐全。
        // Cover all 18 biomes of the vanilla has_structure/abandoned_camp tag.
        CAMP_BIOMES[EnumBiome.FOREST.id] = true;
        CAMP_BIOMES[EnumBiome.EXTREME_HILLS_PLUS.id] = true;
        CAMP_BIOMES[EnumBiome.FLOWER_FOREST.id] = true;
        CAMP_BIOMES[EnumBiome.TAIGA.id] = true;
        CAMP_BIOMES[EnumBiome.SWAMP.id] = true;
        CAMP_BIOMES[EnumBiome.JUNGLE_EDGE.id] = true;
        CAMP_BIOMES[EnumBiome.BIRCH_FOREST_M.id] = true;
        CAMP_BIOMES[EnumBiome.BIRCH_FOREST.id] = true;
        CAMP_BIOMES[EnumBiome.COLD_TAIGA.id] = true;
        CAMP_BIOMES[EnumBiome.MEGA_SPRUCE_TAIGA.id] = true;
        CAMP_BIOMES[EnumBiome.MEGA_TAIGA.id] = true;
        CAMP_BIOMES[EnumBiome.SAVANNA.id] = true;
        CAMP_BIOMES[EnumBiome.MESA_PLATEAU_F.id] = true;
        CAMP_BIOMES[EnumBiome.BAMBOO_JUNGLE.id] = true;
        CAMP_BIOMES[EnumBiome.MEADOW.id] = true;
        CAMP_BIOMES[EnumBiome.CHERRY_GROVE.id] = true;
        CAMP_BIOMES[EnumBiome.PALE_GARDEN.id] = true;
        CAMP_BIOMES[EnumBiome.DAPPLED_FOREST.id] = true;
    }

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        if (!isCandidateChunk(level.getSeed(), chunkX, chunkZ)) {
            return;
        }
        final int biome = chunk.getBiomeId(BIOME_SAMPLE, BIOME_SAMPLE);
        if (biome < 0 || biome >= CAMP_BIOMES.length || !CAMP_BIOMES[biome]) {
            return;
        }

        long randomState = random.getSeed();
        final int rotation = random.nextBoundedInt(4);
        final CampSite site = new CampSite(
                (chunkX << 4) + 8 - (rotatedWidth(rotation) >> 1),
                (chunkZ << 4) + 8 - (rotatedDepth(rotation) >> 1),
                rotation);
        whenChunksPopulated(new Start(chunk, randomState), footprintBounds(site),
                world -> buildDeferred(level, world, site, biome, random));
    }

    /**
     * 覆盖区块都 populate 后才取地表并搭建：clearArea 必须发生在邻块装饰之后，否则邻块随后的
     * population 会重新种上草、花和树。
     * <p>
     * Samples the surface and builds only after every covered chunk is populated: clearArea must run
     * after neighbour decoration, or the neighbour's later population replants grass, flowers and trees.
     */
    private void buildDeferred(ChunkManager sourceLevel, Level world, CampSite site, int biome, NukkitRandom random) {
        final ChunkManager writeLevel = writeManager(world, sourceLevel);
        final int baseY = surfaceY(writeLevel, site);
        if (baseY == NO_SURFACE || baseY + CAMP_HEIGHT > writeLevel.getMaxBlockY()) {
            return;
        }

        final CampBuilder builder = new CampBuilder(writeLevel, new CampData(site, baseY, biome), random);
        builder.build();
        spawnBlockEntities(writeLevel, world, builder.blockEntities());
    }

    /**
     * 占地范围（含 90° 旋转）的包围盒；只用于闸门的区块坐标，Y 不参与判定。
     * <p>
     * Bounding box of the rotated footprint; only its chunk coordinates feed the gate.
     */
    private static StructureBoundingBox footprintBounds(CampSite site) {
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (int localX : new int[]{LOCAL_MIN_X, LOCAL_MIN_X + SIZE_X - 1}) {
            for (int localZ : new int[]{LOCAL_MIN_Z, LOCAL_MIN_Z + SIZE_Z - 1}) {
                final int x = site.originX() + rotateX(localX - LOCAL_MIN_X, localZ - LOCAL_MIN_Z, site.rotation());
                final int z = site.originZ() + rotateZ(localX - LOCAL_MIN_X, localZ - LOCAL_MIN_Z, site.rotation());
                minX = Math.min(minX, x);
                minZ = Math.min(minZ, z);
                maxX = Math.max(maxX, x);
                maxZ = Math.max(maxZ, z);
            }
        }
        return new StructureBoundingBox(new BlockVector3(minX, 0, minZ), new BlockVector3(maxX, 0, maxZ));
    }

    /**
     * 该区块是否为所在区域唯一的候选：区域种子后按线性分布取 X/Z 偏移。
     * <p>
     * Whether the chunk is its region's single candidate; X/Z offsets are drawn linearly from the
     * region seed, matching vanilla random spread.
     */
    static boolean isCandidateChunk(long seed, int chunkX, int chunkZ) {
        return RandomSpreadPlacement.isCandidate(seed, chunkX, chunkZ, SPACING, SEPARATION, SALT,
                RandomSpreadPlacement.Spread.LINEAR);
    }

    static int rotatedWidth(int rotation) {
        return (rotation & 1) == 0 ? SIZE_X : SIZE_Z;
    }

    static int rotatedDepth(int rotation) {
        return (rotation & 1) == 0 ? SIZE_Z : SIZE_X;
    }

    private static int rotateX(int x, int z, int rotation) {
        return StructureRotation.rotateX(x, z, SIZE_X, SIZE_Z, rotation);
    }

    private static int rotateZ(int x, int z, int rotation) {
        return StructureRotation.rotateZ(x, z, SIZE_X, SIZE_Z, rotation);
    }

    /**
     * 取占地内地表最高实心方块；任一列被水覆盖、区块未生成或高差过大时返回 {@link #NO_SURFACE}。
     * <p>
     * Highest solid surface block over the footprint; returns {@link #NO_SURFACE} when a column is
     * water-covered, a chunk is missing/ungenerated, or the height spread is too large.
     */
    private static int surfaceY(ChunkManager level, CampSite site) {
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                final int worldX = site.originX() + rotateX(x, z, site.rotation());
                final int worldZ = site.originZ() + rotateZ(x, z, site.rotation());
                final FullChunk chunk = level.getChunk(worldX >> 4, worldZ >> 4);
                if (chunk == null || !chunk.isGenerated()) {
                    return NO_SURFACE;
                }
                final int y = groundY(chunk, worldX & 15, worldZ & 15);
                if (y == NO_SURFACE) {
                    return NO_SURFACE;
                }
                min = Math.min(min, y);
                max = Math.max(max, y);
            }
        }
        return max - min > MAX_HEIGHT_VARIATION ? NO_SURFACE : max;
    }

    /**
     * 从最高方块向下穿过树冠/植被，返回第一层实心地面；水面/液体返回 {@link #NO_SURFACE}。
     * <p>
     * Walks down through canopy and plants to the first solid ground; liquids yield {@link #NO_SURFACE}.
     */
    private static int groundY(FullChunk chunk, int x, int z) {
        if (chunk.getProvider() == null) {
            return NO_SURFACE;
        }
        final int minY = chunk.getProvider().getMinBlockY();
        int y = chunk.getHighestBlockAt(x, z);
        if (isVegetation(chunk.getBlockId(x, y, z))) {
            // 树冠边缘常见树叶下方是空气，需同时穿过植被和空气直到落地。
            // Canopy edges often have leaves over air, so skip both vegetation and air down to solid ground.
            while (y > minY) {
                final int id = chunk.getBlockId(x, y, z);
                if (!isVegetation(id) && id != BlockID.AIR) {
                    break;
                }
                --y;
            }
        }
        final int id = chunk.getBlockId(x, y, z);
        return id == BlockID.AIR || BlockTypes.isLiquid(id) ? NO_SURFACE : y;
    }

    static boolean isVegetation(int id) {
        return id == BlockID.LEAVES || id == BlockID.LEAVES2 || id == BlockID.LOG || id == BlockID.LOG2
                || id == BlockID.TALL_GRASS || id == BlockID.DOUBLE_PLANT || id == BlockID.FLOWER
                || id == BlockID.SAPLING || id == BlockID.VINE || id == BlockID.SNOW_LAYER
                || id == BlockID.COBWEB || id == BlockID.REEDS || id == BlockID.WATER_LILY
                || id == BlockID.SEAGRASS || id == BlockID.BAMBOO || id == BlockID.CACTUS
                || id == BlockID.DEAD_BUSH
                || id == BlockID.MANGROVE_LOG || id == BlockID.MANGROVE_LEAVES || id == BlockID.MANGROVE_PROPAGULE
                || id == BlockID.CHERRY_LOG || id == BlockID.CHERRY_LEAVES || id == BlockID.CHERRY_SAPLING
                || id == BlockID.PALE_OAK_LOG || id == BlockID.PALE_OAK_LEAVES || id == BlockID.PALE_OAK_SAPLING
                || id == BlockID.POPLAR_LOG || id == BlockID.ORANGE_POPLAR_LEAVES
                || id == BlockID.RED_POPLAR_LEAVES || id == BlockID.YELLOW_POPLAR_LEAVES
                || id == BlockID.POPLAR_SAPLING;
    }

    /**
     * 优先使用闸门回调的 Level，缺失时从写入访问器解析。
     * <p>
     * Prefer the level supplied by the gate, falling back to the chunk behind the write accessor.
     */
    private static void spawnBlockEntities(ChunkManager writeLevel, Level world, List<CompoundTag> entities) {
        if (entities.isEmpty()) {
            return;
        }
        final Server server = Server.getInstance();
        if (server == null) {
            return;
        }
        for (final CompoundTag nbt : entities) {
            final Level target = world != null ? world : resolveLevel(writeLevel, nbt);
            if (target == null) {
                server.getLogger().warning("Skipping abandoned camp block entities: level is unavailable");
                return;
            }
            BlockActorSpawnTask.place(target, nbt, 0);
        }
    }

    private static Level resolveLevel(ChunkManager writeLevel, CompoundTag nbt) {
        final BaseFullChunk chunk = writeLevel.getChunk(nbt.getInt("x") >> 4, nbt.getInt("z") >> 4);
        return chunk == null || chunk.getProvider() == null ? null : chunk.getProvider().getLevel();
    }

    private record CampSite(int originX, int originZ, int rotation) {
    }

    private record CampData(CampSite site, int baseY, int biome) {
    }

    /**
     * 一次性营地搭建器：负责旋转坐标、旧版 meta 旋转、地基与方块实体收集。
     * <p>
     * One-shot camp builder: rotated coordinates, legacy metadata rotation, foundation and block
     * entity collection.
     */
    private static final class CampBuilder {

        private final ChunkManager level;
        private final CampSite site;
        private final int baseY;
        private final int biome;
        private final NukkitRandom random;
        private final List<CompoundTag> blockEntities = new ArrayList<>();

        private CampBuilder(ChunkManager level, CampData data, NukkitRandom random) {
            this.level = level;
            this.site = data.site();
            this.baseY = data.baseY();
            this.biome = data.biome();
            this.random = random;
        }

        private void build() {
            buildFoundation();
            clearArea();
            buildTent();
            buildCampsite();
            buildTree();
        }

        private List<CompoundTag> blockEntities() {
            return List.copyOf(this.blockEntities);
        }

        private void buildFoundation() {
            for (int x = LOCAL_MIN_X; x < LOCAL_MIN_X + SIZE_X; x++) {
                for (int z = LOCAL_MIN_Z; z < LOCAL_MIN_Z + SIZE_Z; z++) {
                    for (int y = -MAX_HEIGHT_VARIATION; y < 0; y++) {
                        final int id = this.level.getBlockIdAt(worldX(x, z), this.baseY + y, worldZ(x, z));
                        if (id == BlockID.AIR || BlockTypes.isLiquid(id) || isVegetation(id)) {
                            set(x, y, z, BlockID.DIRT, 0);
                        }
                    }
                }
            }
        }

        private void clearArea() {
            for (int x = LOCAL_MIN_X; x < LOCAL_MIN_X + SIZE_X; x++) {
                for (int z = LOCAL_MIN_Z; z < LOCAL_MIN_Z + SIZE_Z; z++) {
                    for (int y = 1; y <= CAMP_HEIGHT; y++) {
                        set(x, y, z, BlockID.AIR, 0);
                    }
                }
            }
        }

        /**
         * 帐篷：8×8 木质/羊毛帐篷，入口在西侧 z=3..4，屋顶用羊毛楼梯逐层内收。
         * <p>
         * Tent: 8x8 wool shell with a west entrance at z=3..4 and inset wool-stair roof layers.
         */
        private void buildTent() {
            for (int x = 0; x < 8; x++) {
                for (int z = 0; z < 8; z++) {
                    set(x, 0, z, BlockID.DIRT, 0);
                }
                set(x, 0, 3, BlockID.GRASS_PATH, 0);
                set(x, 0, 4, BlockID.GRASS_PATH, 0);
            }
            buildTentWalls();
            buildTentRoof();
            buildTentFurniture();
        }

        private void buildTentWalls() {
            for (int i = 0; i < 8; i++) {
                tentWall(0, i);
                tentWall(7, i);
                tentWall(i, 0);
                tentWall(i, 7);
            }
        }

        private void tentWall(int x, int z) {
            if (x == 0 && (z == 3 || z == 4)) {
                return;
            }
            set(x, 1, z, BlockID.WOOL, 0);
        }

        private void buildTentRoof() {
            stairRing(2, 0, true);
            stairRing(3, 1, false);
            stairRing(4, 2, false);
            for (int x = 3; x <= 4; x++) {
                for (int z = 3; z <= 4; z++) {
                    set(x, 5, z, BlockID.WOOL, 0);
                }
            }
        }

        private void stairRing(int y, int inset, boolean skipEntrance) {
            final int max = 7 - inset;
            for (int x = inset; x <= max; x++) {
                for (int z = inset; z <= max; z++) {
                    if (x != inset && x != max && z != inset && z != max) {
                        continue;
                    }
                    if (skipEntrance && x == 0 && (z == 3 || z == 4)) {
                        continue;
                    }
                    set(x, y, z, BlockID.WHITE_WOOL_STAIRS, stairFace(x, z, inset, max));
                }
            }
        }

        /**
         * 楼梯朝中心抬升：西边朝东(0)、东边朝西(1)、北边朝南(2)、南边朝北(3)。
         * <p>
         * Stairs rise toward the centre: west edge faces east (0), east edge west (1), north edge
         * south (2), south edge north (3).
         */
        private static int stairFace(int x, int z, int min, int max) {
            if (x == min) {
                return 0;
            }
            if (x == max) {
                return 1;
            }
            return z == min ? 2 : 3;
        }

        private void buildTentFurniture() {
            // 草床朝北：床头在 z=1，床尾在 z=2。
            // Straw bed facing north: head at z=1, foot at z=2.
            set(2, 1, 2, BlockID.STRAW_BED, 2);
            set(2, 1, 1, BlockID.STRAW_BED, 2 | 0x8);
            set(TENT_CHEST_X, 1, TENT_CHEST_Z, BlockID.CHEST, 3);
            addChest(TENT_CHEST_X, 1, TENT_CHEST_Z, AbandonedCampChest.common());
            set(6, 1, 5, BlockID.FENCE, 1);
            set(6, 2, 5, BlockID.LANTERN, 0);
            set(1, 2, 6, BlockID.COBWEB, 0);
            set(6, 2, 1, BlockID.COBWEB, 0);
        }

        /**
         * 营地：铺装空地、熄灭的营火、箱子/木桶、原木座与柴堆。
         * <p>
         * Campsite: paved clearing, extinguished campfire, chest/barrel, log seats and a woodpile.
         */
        private void buildCampsite() {
            buildCampsiteGround();
            set(-5, 1, 3, BlockID.CAMPFIRE_BLOCK, 4 | 1);
            addCampfire(-5, 3);
            set(-8, 1, 2, BlockID.CHEST, 5);
            addChest(-8, 1, 2, this.random.nextBoundedInt(4) == 0 ? AbandonedCampChest.secret() : AbandonedCampChest.common());
            set(-2, 1, 6, BlockID.BARREL, 1);
            addBarrel(-2, 1, 6);
            set(-5, 1, 1, BlockID.LOG, 5);
            set(-5, 1, 5, BlockID.LOG, 5);
            buildWoodpile(-3, 7);
        }

        private void buildCampsiteGround() {
            for (int x = LOCAL_MIN_X; x <= -1; x++) {
                for (int z = LOCAL_MIN_Z; z <= 8; z++) {
                    set(x, 0, z, BlockID.GRASS_BLOCK, 0);
                }
            }
            for (int x = -9; x <= -1; x++) {
                for (int z = 0; z <= 5; z++) {
                    final boolean corner = (x == -9 || x == -1) && (z == 0 || z == 5);
                    if (!corner) {
                        set(x, 0, z, BlockID.GRASS_PATH, 0);
                    }
                }
            }
        }

        private void buildWoodpile(int x, int z) {
            set(x, 1, z, BlockID.LOG, 9);
            set(x + 1, 1, z, BlockID.LOG, 9);
            set(x, 2, z, BlockID.LOG, 5);
            set(x + 1, 2, z, BlockID.LOG, 5);
        }

        /**
         * 营地树：按群系选树干/树叶，5×5/3×3 圆冠；原版由 feature jigsaw 生成，这里用固定树冠近似。
         * 斑驳森林原版以红/橙/黄白杨为主（另有云杉与倒木），固定取橙白杨近似。
         * <p>
         * Camp tree: biome-dependent trunk and leaves with 5x5/3x3 canopy layers; vanilla spawns it
         * through feature jigsaws, so this is a fixed-canopy approximation. Dappled forest uses mixed
         * poplars plus spruce and fallen logs in vanilla; this fixed canopy approximates it with orange poplar.
         */
        private void buildTree() {
            final int kind = treeKind(this.biome);
            final int x = -8;
            final int z = 6;
            final int height = 4 + this.random.nextBoundedInt(3);
            for (int y = 1; y <= height; y++) {
                set(x, y, z, TRUNK_IDS[kind], TRUNK_METAS[kind]);
            }
            for (int y = height - 2; y <= height + 1; y++) {
                final int radius = y <= height - 1 ? 2 : 1;
                for (int dx = -radius; dx <= radius; dx++) {
                    for (int dz = -radius; dz <= radius; dz++) {
                        if (dx == 0 && dz == 0) {
                            continue;
                        }
                        if (y == height + 1 && Math.abs(dx) == 1 && Math.abs(dz) == 1) {
                            continue;
                        }
                        set(x + dx, y, z + dz, LEAF_IDS[kind], LEAF_METAS[kind]);
                    }
                }
            }
        }

        private static int treeKind(int biome) {
            if (biome == EnumBiome.BIRCH_FOREST.id || biome == EnumBiome.BIRCH_FOREST_HILLS.id
                    || biome == EnumBiome.BIRCH_FOREST_M.id || biome == EnumBiome.BIRCH_FOREST_HILLS_M.id) {
                return BIRCH;
            }
            if (biome == EnumBiome.TAIGA.id || biome == EnumBiome.TAIGA_HILLS.id || biome == EnumBiome.TAIGA_M.id
                    || biome == EnumBiome.COLD_TAIGA.id || biome == EnumBiome.COLD_TAIGA_HILLS.id
                    || biome == EnumBiome.COLD_TAIGA_M.id || biome == EnumBiome.MEGA_TAIGA.id
                    || biome == EnumBiome.MEGA_TAIGA_HILLS.id || biome == EnumBiome.MEGA_SPRUCE_TAIGA.id
                    || biome == EnumBiome.MEGA_SPRUCE_TAIGA_HILLS.id) {
                return SPRUCE;
            }
            if (biome == EnumBiome.JUNGLE.id || biome == EnumBiome.JUNGLE_HILLS.id
                    || biome == EnumBiome.JUNGLE_EDGE.id || biome == EnumBiome.JUNGLE_EDGE_M.id
                    || biome == EnumBiome.JUNGLE_M.id || biome == EnumBiome.BAMBOO_JUNGLE.id
                    || biome == EnumBiome.BAMBOO_JUNGLE_HILLS.id) {
                return JUNGLE;
            }
            if (biome == EnumBiome.SAVANNA.id || biome == EnumBiome.SAVANNA_M.id
                    || biome == EnumBiome.SAVANNA_PLATEAU.id || biome == EnumBiome.SAVANNA_PLATEAU_M.id) {
                return ACACIA;
            }
            if (biome == EnumBiome.CHERRY_GROVE.id) {
                return CHERRY;
            }
            if (biome == EnumBiome.PALE_GARDEN.id) {
                return PALE_OAK;
            }
            if (biome == EnumBiome.DAPPLED_FOREST.id) {
                return POPLAR;
            }
            return OAK;
        }

        private void addChest(int x, int y, int z, RandomizableContainer loot) {
            final ListTag<CompoundTag> items = new ListTag<>("Items");
            loot.create(items, this.random);
            this.blockEntities.add(BlockEntity.getDefaultCompound(position(x, y, z), BlockEntity.CHEST).putList(items));
        }

        private void addBarrel(int x, int y, int z) {
            final ListTag<CompoundTag> items = new ListTag<>("Items");
            AbandonedCampChest.barrel().create(items, this.random);
            this.blockEntities.add(BlockEntity.getDefaultCompound(position(x, y, z), BlockEntity.BARREL).putList(items));
        }

        private void addCampfire(int x, int z) {
            this.blockEntities.add(BlockEntity.getDefaultCompound(position(x, 1, z), BlockEntity.CAMPFIRE));
        }

        private void set(int x, int y, int z, int id, int meta) {
            this.level.setBlockAt(worldX(x, z), this.baseY + y, worldZ(x, z), id, rotateMeta(id, meta));
        }

        private Vector3 position(int x, int y, int z) {
            return new Vector3(worldX(x, z), this.baseY + y, worldZ(x, z));
        }

        private int worldX(int x, int z) {
            return this.site.originX() + rotateX(x - LOCAL_MIN_X, z - LOCAL_MIN_Z, this.site.rotation());
        }

        private int worldZ(int x, int z) {
            return this.site.originZ() + rotateZ(x - LOCAL_MIN_X, z - LOCAL_MIN_Z, this.site.rotation());
        }

        /**
         * 只旋转水平朝向/轴向；栅栏、灯笼、木桶直立放置，无需旋转。
         * <p>
         * Only horizontal facing/axis is rotated; fences, lanterns and upright barrels need none.
         */
        private int rotateMeta(int id, int meta) {
            final int rotation = this.site.rotation();
            if (rotation == 0) {
                return meta;
            }
            return switch (id) {
                case BlockID.CHEST -> rotateFace(meta, rotation);
                case BlockID.CAMPFIRE_BLOCK, BlockID.STRAW_BED -> (meta & ~0x3) | ((meta + rotation) & 0x3);
                case BlockID.WHITE_WOOL_STAIRS -> rotateStairs(meta, rotation);
                case BlockID.LOG, BlockID.LOG2 -> rotateLog(meta, rotation);
                default -> meta;
            };
        }

        private static int rotateFace(int meta, int rotation) {
            BlockFace face = StructureRotation.rotateFace(BlockFace.fromIndex(meta & 0x7), rotation);
            return face.getIndex();
        }

        private static int rotateStairs(int meta, int rotation) {
            int direction = meta & 0x3;
            for (int i = 0; i < (rotation & 3); i++) {
                direction = switch (direction) {
                    case 0 -> 2;
                    case 2 -> 1;
                    case 1 -> 3;
                    default -> 0;
                };
            }
            return (meta & ~0x3) | direction;
        }

        private static int rotateLog(int meta, int rotation) {
            if ((rotation & 1) == 0) {
                return meta;
            }
            final int axis = meta & 0xC;
            final int rotated = axis == 0x4 ? 0x8 : axis == 0x8 ? 0x4 : axis;
            return (meta & ~0xC) | rotated;
        }
    }
}
