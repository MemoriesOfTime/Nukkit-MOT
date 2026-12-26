package cn.nukkit.level.generator.structure;

import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.Level;
import cn.nukkit.level.generator.loot.AncientCityChest;
import cn.nukkit.level.generator.math.BoundingBox;
import cn.nukkit.level.generator.structure.data.JigsawTemplate;
import cn.nukkit.level.generator.structure.jigsaw.*;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;

import java.util.List;

/**
 * 原版远古城市：模板池、起始锚点、地形胡须（beard）与后处理（箱子战利品）。
 * <p>
 * Vanilla ancient city: template pools, start anchor, terrain beard and post-processing (chest loot).
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>)
 * AncientCityStructure. Pool weights follow the vanilla template-pool JSON; connector facings, names,
 * targets, pools and final states come from the jigsaw connector sidecar.
 * <p>
 * 城市远大于一个 3×3 的 population 窗口，写入依赖结构 populator 的无界区块访问器；按需创建的空区块
 * 尚未 terrain/population，因此 populator 先等全部覆盖区块 populate，再写入结构（见
 * {@code PopulatorJigsawStructure#whenChunksPopulated}）。
 * <p>
 * A city is far larger than the 3x3 population window, so writing relies on the structure populator's
 * unbounded chunk accessor. Chunks created on demand have no terrain or decoration yet, so the populator
 * waits until every covered chunk is populated before writing the structure (see
 * {@code PopulatorJigsawStructure#whenChunksPopulated}).
 */
public final class AncientCityStructure {

    /**
     * 起始池；起始件是 {@code city_center_1..3}。
     * <p>
     * Start pool; the start piece is one of {@code city_center_1..3}.
     */
    public static final String START_POOL = "ancient_city/city_center";

    /**
     * 起始锚点方块的世界 Y（原版 {@code start_height: -27}）。锚点在模板内高 24 格，因此结构件原点为 -51。
     * <p>
     * World Y of the start anchor block (vanilla {@code start_height: -27}). The anchor sits 24 blocks
     * above the template floor, so piece origins land on -51.
     */
    public static final int START_Y = -27;

    public static final int MAX_DEPTH = 7;

    /**
     * 与原版 {@code max_distance_from_center: 116} 一致的水平/竖直半径。
     * <p>
     * Horizontal and vertical radius, matching vanilla {@code max_distance_from_center: 116}.
     */
    public static final int MAX_DISTANCE = 116;

    private static final String ANCHOR = "city_anchor";
    private static final String CHEST_BLOCK = "minecraft:chest";
    private static final int BEARD_RADIUS = 12;
    private static final int BEARD_SIZE = BEARD_RADIUS * 2;
    private static final double BEARD_SCALE = 0.8;
    private static final double CARVE_THRESHOLD = -0.03;
    private static final double FILL_THRESHOLD = 0.03;
    private static final double[] BEARD_KERNEL = createKernel();
    private static final StructurePools POOLS = StructurePools.of(
            StructurePool.builder("ancient_city/city_center")
                    .element(element("ancient_city/city_center/city_center_1", 1))
                    .element(element("ancient_city/city_center/city_center_2", 1))
                    .element(element("ancient_city/city_center/city_center_3", 1))
                    .build(),
            StructurePool.builder("ancient_city/city/entrance")
                    .element(element("ancient_city/city/entrance/entrance_connector", 1))
                    .element(element("ancient_city/city/entrance/entrance_path_1", 1))
                    .element(element("ancient_city/city/entrance/entrance_path_2", 1))
                    .element(element("ancient_city/city/entrance/entrance_path_3", 1))
                    .element(element("ancient_city/city/entrance/entrance_path_4", 1))
                    .element(element("ancient_city/city/entrance/entrance_path_5", 1))
                    .build(),
            StructurePool.builder("ancient_city/city_center/walls")
                    .element(element("ancient_city/city_center/walls/bottom_1", 1))
                    .element(element("ancient_city/city_center/walls/bottom_2", 1))
                    .element(element("ancient_city/city_center/walls/bottom_left_corner", 1))
                    .element(element("ancient_city/city_center/walls/bottom_right_corner_1", 1))
                    .element(element("ancient_city/city_center/walls/bottom_right_corner_2", 1))
                    .element(element("ancient_city/city_center/walls/left", 1))
                    .element(element("ancient_city/city_center/walls/right", 1))
                    .element(element("ancient_city/city_center/walls/top", 1))
                    .element(element("ancient_city/city_center/walls/top_left_corner", 1))
                    .element(element("ancient_city/city_center/walls/top_right_corner", 1))
                    .build(),
            StructurePool.builder("ancient_city/walls")
                    .element(element("ancient_city/walls/intact_corner_wall_1", 1))
                    .element(element("ancient_city/walls/intact_intersection_wall_1", 1))
                    .element(element("ancient_city/walls/intact_lshape_wall_1", 1))
                    .element(element("ancient_city/walls/intact_horizontal_wall_1", 1))
                    .element(element("ancient_city/walls/intact_horizontal_wall_2", 1))
                    .element(element("ancient_city/walls/intact_horizontal_wall_stairs_1", 1))
                    .element(element("ancient_city/walls/intact_horizontal_wall_stairs_2", 1))
                    .element(element("ancient_city/walls/intact_horizontal_wall_stairs_3", 1))
                    .element(element("ancient_city/walls/intact_horizontal_wall_stairs_4", 4))
                    .element(element("ancient_city/walls/intact_horizontal_wall_passage_1", 3))
                    .element(element("ancient_city/walls/ruined_corner_wall_1", 1))
                    .element(element("ancient_city/walls/ruined_corner_wall_2", 1))
                    .element(element("ancient_city/walls/ruined_horizontal_wall_stairs_1", 2))
                    .element(element("ancient_city/walls/ruined_horizontal_wall_stairs_2", 2))
                    .element(element("ancient_city/walls/ruined_horizontal_wall_stairs_3", 3))
                    .element(element("ancient_city/walls/ruined_horizontal_wall_stairs_4", 3))
                    .build(),
            StructurePool.builder("ancient_city/walls/no_corners")
                    .element(element("ancient_city/walls/intact_horizontal_wall_1", 1))
                    .element(element("ancient_city/walls/intact_horizontal_wall_2", 1))
                    .element(element("ancient_city/walls/intact_horizontal_wall_stairs_1", 1))
                    .element(element("ancient_city/walls/intact_horizontal_wall_stairs_2", 1))
                    .element(element("ancient_city/walls/intact_horizontal_wall_stairs_3", 1))
                    .element(element("ancient_city/walls/intact_horizontal_wall_stairs_4", 1))
                    .element(element("ancient_city/walls/intact_horizontal_wall_bridge", 1))
                    .build(),
            StructurePool.builder("ancient_city/structures")
                    .element(element("empty", 7))
                    .element(element("ancient_city/structures/barracks", 4))
                    .element(element("ancient_city/structures/chamber_1", 4))
                    .element(element("ancient_city/structures/chamber_2", 4))
                    .element(element("ancient_city/structures/chamber_3", 4))
                    .element(element("ancient_city/structures/sauna_1", 4))
                    .element(element("ancient_city/structures/small_statue", 4))
                    .element(element("ancient_city/structures/large_ruin_1", 1))
                    .element(element("ancient_city/structures/tall_ruin_1", 1))
                    .element(element("ancient_city/structures/tall_ruin_2", 1))
                    .element(element("ancient_city/structures/tall_ruin_3", 2))
                    .element(element("ancient_city/structures/tall_ruin_4", 2))
                    .element(element("ancient_city/structures/camp_1", 1))
                    .element(element("ancient_city/structures/camp_2", 1))
                    .element(element("ancient_city/structures/camp_3", 1))
                    .element(element("ancient_city/structures/medium_ruin_1", 1))
                    .element(element("ancient_city/structures/medium_ruin_2", 1))
                    .element(element("ancient_city/structures/small_ruin_1", 1))
                    .element(element("ancient_city/structures/small_ruin_2", 1))
                    .element(element("ancient_city/structures/large_pillar_1", 1))
                    .element(element("ancient_city/structures/medium_pillar_1", 1))
                    .element(element("ancient_city/structures/ice_box_1", 1))
                    .build(),
            // 原版该池只有 sculk 地物条目，MOT 没有对应的地物拼图元素，因此整池只用终止条目。
            // The vanilla pool only holds sculk feature elements; MOT has no feature pool element, so
            // the pool is terminal-only.
            StructurePool.builder("ancient_city/sculk")
                    .element(element("empty", 7))
                    .build());

    private static final JigsawStructure STRUCTURE = JigsawStructure.builder("ancient_city", POOLS, START_POOL)
            .maxDepth(MAX_DEPTH)
            .maxDistance(MAX_DISTANCE, MAX_DISTANCE)
            .startConnector(connector -> ANCHOR.equals(connector.name()))
            .build();

    private AncientCityStructure() {
    }

    /**
     * 只计算布局，不写方块；起点坐标是锚点方块，不是结构最小角。
     * <p>
     * Assembles the layout without writing blocks; the origin is the anchor block, not the minimum corner.
     */
    public static JigsawLayout layout(ChunkManager level, int x, int y, int z, NukkitRandom random) {
        return STRUCTURE.layout(level, x, y, z, random);
    }

    /**
     * 参与 population 闸门的包围盒：胡须会写到拼图件四周 12 格，因此 X/Z 各扩 {@code BEARD_RADIUS}，Y 不变。
     * <p>
     * Bounds used for population gating: the beard reaches 12 blocks beyond each piece, so the box
     * expands by {@code BEARD_RADIUS} in X/Z; Y is unchanged.
     */
    public static StructureBoundingBox gateBounds(JigsawLayout layout) {
        StructureBoundingBox bounds = layout.bounds();
        if (bounds == null) {
            return null;
        }
        BlockVector3 min = bounds.getMin();
        BlockVector3 max = bounds.getMax();
        return new StructureBoundingBox(
                new BlockVector3(min.x - BEARD_RADIUS, min.y, min.z - BEARD_RADIUS),
                new BlockVector3(max.x + BEARD_RADIUS, max.y, max.z + BEARD_RADIUS));
    }

    /**
     * 地形胡须：结构件地板下方 12 格内的空隙填深板岩，屋顶/侧面 12 格内的地形挖成空气，
     * 效果与 {@code terrain_adaptation: beard_box} 的 {@code carveAndFill(-0.03, 0.03)} 对齐。
     * <p>
     * Terrain beard: fills air within 12 blocks below each piece floor with deepslate and carves
     * terrain within 12 blocks above/beside the piece, mirroring {@code beard_box} with
     * {@code carveAndFill(-0.03, 0.03)}. Must run before the pieces are written.
     *
     * @return 写入的方块数 / number of written blocks
     */
    public static int applyTerrainAdaptation(ChunkManager level, JigsawLayout layout) {
        int written = 0;
        for (JigsawPiece piece : layout.pieces()) {
            written += applyBeard(level, piece);
        }
        return written;
    }

    /**
     * 后处理：模板箱子按普通/冰窖表填战利品。连接点由放置阶段的 final_state 处理，不再统一写尖啸体。
     * <p>
     * Post-processing fills template chests from the regular or ice-box loot table. Connectors are
     * replaced by their final_state during placement instead of being rewritten as shriekers.
     *
     * @return 处理的方块数 / number of processed blocks
     */
    public static int postProcess(Level world, ChunkManager level, JigsawLayout layout, NukkitRandom random) {
        int processed = 0;
        for (JigsawPiece piece : layout.pieces()) {
            processed += fillChests(world, level, piece, random);
        }
        return processed;
    }

    /**
     * 模板池条目；连接点按容器推导顺序（x、y、z 递增）逐个套用原版规则。
     * <p>
     * Pool element whose connectors receive the vanilla rules in container order (x, then y, then z).
     */
    private static PoolElement element(String templateName, int weight) {
        return PoolElement.builder(templateName, weight).build();
    }

    private static int applyBeard(ChunkManager level, JigsawPiece piece) {
        BoundingBox box = piece.bounds();
        int written = 0;
        for (int x = box.x0 - BEARD_RADIUS; x <= box.x1 + BEARD_RADIUS; x++) {
            int dx = distanceToRange(x, box.x0, box.x1);
            if (dx >= BEARD_RADIUS) {
                continue;
            }
            for (int z = box.z0 - BEARD_RADIUS; z <= box.z1 + BEARD_RADIUS; z++) {
                int dz = distanceToRange(z, box.z0, box.z1);
                if (dz >= BEARD_RADIUS) {
                    continue;
                }
                written += applyBeardColumn(level, piece, new BeardColumn(x, z, dx, dz));
            }
        }
        return written;
    }

    private static int applyBeardColumn(ChunkManager level, JigsawPiece piece, BeardColumn column) {
        BoundingBox box = piece.bounds();
        int groundY = piece.y();
        int minY = Math.max(level.getMinBlockY() + 1, groundY - BEARD_RADIUS);
        int maxY = Math.min(level.getMaxBlockY(), box.y1 + BEARD_RADIUS);
        int written = 0;
        for (int y = minY; y <= maxY; y++) {
            // 胡须在写入结构件之前运行，模板随后会用自身方块（含空气）覆盖件内格子。
            // The beard runs before the pieces are written, so the template overwrites its own cells
            // (air included) afterwards.
            int dy = distanceToRange(y, groundY, box.y1);
            if (dy >= BEARD_RADIUS) {
                continue;
            }
            double contribution = contribution(column.dx(), dy, column.dz(), y - groundY) * BEARD_SCALE;
            if (contribution < CARVE_THRESHOLD) {
                written += (carve(level, column.x(), y, column.z()) ? 1 : 0);
            } else if (contribution > FILL_THRESHOLD) {
                written += (fill(level, column.x(), y, column.z()) ? 1 : 0);
            }
        }
        return written;
    }

    /**
     * 胡须计算的一列：世界坐标与到结构件方框的有符号水平距离。
     * <p>
     * One beard column: world coordinates and its horizontal signed distance to the piece box.
     */
    private record BeardColumn(int x, int z, int dx, int dz) {
    }

    /**
     * 胡须核在超出半径时贡献为 0；与参考实现相同的公式与高斯核。
     * <p>
     * Beard kernel contribution, zero outside the radius; same formula and Gaussian kernel as the
     * reference implementation.
     */
    private static double contribution(int dx, int dy, int dz, int yToGround) {
        int xi = dx + BEARD_RADIUS;
        int yi = dy + BEARD_RADIUS;
        int zi = dz + BEARD_RADIUS;
        if (xi < 0 || xi >= BEARD_SIZE || yi < 0 || yi >= BEARD_SIZE || zi < 0 || zi >= BEARD_SIZE) {
            return 0.0;
        }
        double dyWithOffset = yToGround + 0.5;
        double distanceSqr = dx * (double) dx + dyWithOffset * dyWithOffset + dz * (double) dz;
        return -dyWithOffset / Math.sqrt(distanceSqr / 2.0) / 2.0
                * BEARD_KERNEL[zi * BEARD_SIZE * BEARD_SIZE + xi * BEARD_SIZE + yi];
    }

    private static double[] createKernel() {
        double[] kernel = new double[BEARD_SIZE * BEARD_SIZE * BEARD_SIZE];
        for (int zi = 0; zi < BEARD_SIZE; zi++) {
            for (int xi = 0; xi < BEARD_SIZE; xi++) {
                for (int yi = 0; yi < BEARD_SIZE; yi++) {
                    int dx = xi - BEARD_RADIUS;
                    double dy = yi - BEARD_RADIUS + 0.5;
                    int dz = zi - BEARD_RADIUS;
                    kernel[zi * BEARD_SIZE * BEARD_SIZE + xi * BEARD_SIZE + yi] = Math.exp(-(dx * dx + dy * dy + dz * dz) / 16.0);
                }
            }
        }
        return kernel;
    }

    private static boolean carve(ChunkManager level, int x, int y, int z) {
        int id = level.getBlockIdAt(x, y, z);
        if (id == BlockID.AIR || id == BlockID.BEDROCK) {
            return false;
        }
        level.setBlockAt(x, y, z, BlockID.AIR, 0);
        return true;
    }

    private static boolean fill(ChunkManager level, int x, int y, int z) {
        int id = level.getBlockIdAt(x, y, z);
        if (id != BlockID.AIR && id != BlockID.WATER && id != BlockID.STILL_WATER
                && id != BlockID.LAVA && id != BlockID.STILL_LAVA) {
            return false;
        }
        level.setBlockAt(x, y, z, BlockID.DEEPSLATE, 0);
        return true;
    }

    private static int fillChests(Level world, ChunkManager level, JigsawPiece piece, NukkitRandom random) {
        JigsawTemplate template = piece.template();
        List<CompoundTag> palette = template.getPalette();
        boolean iceBox = template.getName().contains("ice_box");
        int chests = 0;
        for (int x = 0; x < template.getSizeX(); x++) {
            for (int y = 0; y < template.getSizeY(); y++) {
                for (int z = 0; z < template.getSizeZ(); z++) {
                    int paletteIndex = template.getBlockIndex(0, template.index(x, y, z));
                    if (paletteIndex < 0 || !CHEST_BLOCK.equals(palette.get(paletteIndex).getString("name"))) {
                        continue;
                    }
                    BlockVector3 pos = piece.worldPosition(x, y, z);
                    if (pos.getY() < level.getMinBlockY() || pos.getY() > level.getMaxBlockY()
                            || level.getChunk(pos.getX() >> 4, pos.getZ() >> 4) == null
                            || level.getBlockIdAt(pos.getX(), pos.getY(), pos.getZ()) != BlockID.CHEST) {
                        continue;
                    }
                    ListTag<CompoundTag> items = new ListTag<>("Items");
                    if (iceBox) {
                        AncientCityChest.createIceBox(items, random);
                    } else {
                        AncientCityChest.create(items, random);
                    }
                    CompoundTag nbt = BlockEntity.getDefaultCompound(pos.asVector3(), BlockEntity.CHEST);
                    nbt.putList(items);
                    BlockActorSpawnTask.place(world, nbt, 2);
                    chests++;
                }
            }
        }
        return chests;
    }

    private static int distanceToRange(int value, int min, int max) {
        return Math.max(0, Math.max(min - value, value - max));
    }
}
