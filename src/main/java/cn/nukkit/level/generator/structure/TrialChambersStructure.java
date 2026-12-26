package cn.nukkit.level.generator.structure;

import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityVault;
import cn.nukkit.item.Item;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.loot.TrialChambersChest;
import cn.nukkit.level.generator.structure.data.JigsawTemplate;
import cn.nukkit.level.generator.structure.jigsaw.*;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 试炼密室：从 {@code trial_chambers/chamber/end} 起始、深度 20、半径 116 的拼图结构，生成后按模板挂战利品与刷怪内容。
 * <p>
 * Trial chambers: a jigsaw structure starting at {@code trial_chambers/chamber/end} with depth 20 and
 * radius 116; containers and trial spawners are furnished after placement.
 * <p>
 * 模板池与每个连接点的 name/target/pool/final_state 转录自原版 {@code trial_chambers} 的
 * template_pool JSON 与结构 NBT。
 * <p>
 * Pools and each connector's name/target/pool/final_state are transcribed from vanilla
 * {@code trial_chambers} template-pool JSON and structure NBT.
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>)
 * {@code TrialChambersStructure} and {@code TrialChambersPopulator}.
 */
public final class TrialChambersStructure {

    public static final long SALT = 94251327L;
    public static final int SPACING = 34;
    public static final int SEPARATION = 12;
    public static final int MIN_START_Y = -40;
    public static final int MAX_START_Y = -20;

    private static final String PREFIX = "trial_chambers/";
    private static final String SPAWNER = PREFIX + "spawner/";
    private static final String START_POOL = PREFIX + "chamber/end";
    private static final int MAX_DEPTH = 20;
    private static final int MAX_DISTANCE = 116;
    /**
     * 结构件上限：防止异常池图在深度与距离内无限膨胀。
     * <p>
     * Piece cap, protecting the pool graph from runaway expansion within the depth/distance limits.
     */
    private static final int MAX_PIECES = 256;

    private static final long REGION_X_MULTIPLIER = 0x9939F508L;
    private static final long REGION_Z_MULTIPLIER = 0xF1565BD5L;

    /**
     * 容器方块 → 方块实体类型；{@code null} 表示该模板不挂容器。
     * <p>
     * Container block to block-entity type; a missing entry means no furnishing.
     */
    private static final Set<String> CONTAINERS = Set.of(
            "minecraft:chest", "minecraft:barrel", "minecraft:dispenser",
            "minecraft:decorated_pot", "minecraft:trial_spawner", "minecraft:vault");

    /**
     * 刷怪笼内容片段的末段名 → 实体标识；{@code baby_zombie} 的体型 NBT 没有数据来源，按普通僵尸生成。
     * <p>
     * Last template path segment to entity identifier; {@code baby_zombie} has no size NBT in the
     * template, so it spawns a regular zombie.
     */
    private static final Map<String, String> SPAWNER_ENTITIES = Map.ofEntries(
            Map.entry("zombie", "minecraft:zombie"),
            Map.entry("baby_zombie", "minecraft:zombie"),
            Map.entry("husk", "minecraft:husk"),
            Map.entry("spider", "minecraft:spider"),
            Map.entry("slime", "minecraft:slime"),
            Map.entry("cave_spider", "minecraft:cave_spider"),
            Map.entry("silverfish", "minecraft:silverfish"),
            Map.entry("skeleton", "minecraft:skeleton"),
            Map.entry("stray", "minecraft:stray"),
            Map.entry("poison_skeleton", "minecraft:bogged"),
            Map.entry("breeze", "minecraft:breeze"));

    private static final StructurePools POOLS = buildPools();

    private TrialChambersStructure() {
    }

    /**
     * 原始拼装器。直接使用会跳过每座密室的刷怪笼选型和战利品填充。
     * <p>
     * The raw builder skips per-chamber spawner selection and loot furnishing.
     */
    public static JigsawStructure.Builder builder() {
        return JigsawStructure.builder("trial_chambers", POOLS, START_POOL)
                .maxDepth(MAX_DEPTH)
                .maxPieces(MAX_PIECES)
                .maxDistance(MAX_DISTANCE, MAX_DISTANCE);
    }

    /**
     * 池定义（测试与调试用）；每个元素必须是真实存在的模板。
     * <p>
     * The pool definitions (for tests and debugging); every element must name an existing template.
     */
    public static StructurePools pools() {
        return POOLS;
    }

    /**
     * 该区块是否为所在 34×34 区域按线性分布取出的唯一候选区块。
     * <p>
     * Whether the chunk is the single linear-spread candidate of its 34x34 region.
     */
    public static boolean isCandidateChunk(long seed, int chunkX, int chunkZ) {
        int regionX = Math.floorDiv(chunkX, SPACING);
        int regionZ = Math.floorDiv(chunkZ, SPACING);
        int range = SPACING - SEPARATION;
        NukkitRandom random = randomWithSeed(regionSeed(seed, regionX, regionZ));
        return chunkX == regionX * SPACING + random.nextBoundedInt(range)
                && chunkZ == regionZ * SPACING + random.nextBoundedInt(range);
    }

    /**
     * 结构自身的随机源：先由世界种子派生两个乘子，再按区块坐标混合，同一区块始终一致。
     * <p>
     * Per-structure random: two multipliers derived from the world seed, mixed with the chunk
     * coordinates, so a chunk always yields the same structure.
     */
    public static NukkitRandom structureRandom(long seed, int chunkX, int chunkZ) {
        NukkitRandom random = randomWithSeed(seed);
        long xMultiplier = random.nextInt() | 1L;
        long zMultiplier = random.nextInt() | 1L;
        random.setSeed((long) chunkX * xMultiplier + (long) chunkZ * zMultiplier ^ seed);
        return random;
    }

    /**
     * 起始 Y：原版在地下深处的 {@code [-40, -20)} 区间均匀取值。
     * <p>
     * Start Y, uniform in the vanilla {@code [-40, -20)} range.
     */
    public static int startY(NukkitRandom random) {
        return MIN_START_Y + random.nextBoundedInt(MAX_START_Y - MIN_START_Y);
    }

    /**
     * 只拼装布局，不写方块；供 populator 在区块生成闸门前预计算。
     * <p>
     * Assembles the layout without writing blocks, so the populator can prepare it before the
     * chunk-generation gate.
     */
    public static JigsawLayout layout(ChunkManager level, int x, int y, int z, NukkitRandom random) {
        Map<String, String> aliases = spawnerPools(NukkitRandom.fromState(random.getSeed()));
        return builder().router((parent, connector) -> aliases.get(connector.pool()))
                .build().layout(level, x, y, z, random);
    }

    // 每座密室只选一次，快慢两种远程刷怪笼共用同一种生物。
    // Resolve once per chamber. Both ranged spawner speeds share one mob family.
    private static Map<String, String> spawnerPools(NukkitRandom random) {
        String ranged = List.of("skeleton", "stray", "poison_skeleton").get(random.nextBoundedInt(3));
        String melee = List.of("zombie", "husk", "spider").get(random.nextBoundedInt(3));
        String small = List.of("slime", "cave_spider", "silverfish", "baby_zombie").get(random.nextBoundedInt(4));
        return Map.of(
                SPAWNER + "contents/ranged", SPAWNER + "ranged/" + ranged,
                SPAWNER + "contents/slow_ranged", SPAWNER + "slow_ranged/" + ranged,
                SPAWNER + "contents/melee", SPAWNER + "melee/" + melee,
                SPAWNER + "contents/small_melee", SPAWNER + "small_melee/" + small);
    }

    /**
     * 写入已拼装的布局并挂战利品；布局只能写入一次。
     * <p>
     * Writes an assembled layout and furnishes its containers; a layout can only be placed once.
     */
    public static JigsawLayout place(ChunkManager level, JigsawLayout layout) {
        if (!layout.isEmpty()) {
            layout.place(level);
            furnish(layout, level);
        }
        return layout;
    }

    /**
     * 拼装、写入方块并挂战利品。
     * <p>
     * Assembles, writes the blocks and furnishes the containers.
     */
    public static JigsawLayout generate(ChunkManager level, int x, int y, int z, NukkitRandom random) {
        return place(level, layout(level, x, y, z, random));
    }

    private static int regionSeed(long seed, int regionX, int regionZ) {
        return (int) (regionX * REGION_X_MULTIPLIER + regionZ * REGION_Z_MULTIPLIER + seed + SALT);
    }

    /**
     * {@code NukkitRandom(long)} 把 -1 当成“取当前时间”，统一经 {@code setSeed} 播种。
     * <p>
     * {@code NukkitRandom(long)} treats -1 as "use the current time", so always seed via {@code setSeed}.
     */
    private static NukkitRandom randomWithSeed(long seed) {
        return NukkitRandom.seeded(seed);
    }

    private static StructurePools buildPools() {
        StructurePools.Builder pools = StructurePools.builder();
        pools.add(pool("trial_chambers/atrium")
                .element(element("trial_chambers/corridor/atrium/bogged_relief", 1))
                .element(element("trial_chambers/corridor/atrium/breeze_relief", 1))
                .element(element("trial_chambers/corridor/atrium/spiral_relief", 1))
                .element(element("trial_chambers/corridor/atrium/spider_relief", 1))
                .element(element("trial_chambers/corridor/atrium/grand_staircase_1", 1))
                .element(element("trial_chambers/corridor/atrium/grand_staircase_2", 1))
                .element(element("trial_chambers/corridor/atrium/grand_staircase_3", 1))
                .build());
        pools.add(pool("trial_chambers/chamber/addon")
                .element(element("trial_chambers/chamber/addon/full_stacked_walkway", 1))
                .element(element("trial_chambers/chamber/addon/full_stacked_walkway_2", 1))
                .element(element("trial_chambers/chamber/addon/full_corner_column", 1))
                .element(element("trial_chambers/chamber/addon/grate_bridge", 1))
                .element(element("trial_chambers/chamber/addon/hanging_platform", 1))
                .element(element("trial_chambers/chamber/addon/short_grate_platform", 1))
                .element(element("trial_chambers/chamber/addon/short_platform", 1))
                .element(element("trial_chambers/chamber/addon/lower_staircase_down", 1))
                .element(element("trial_chambers/chamber/addon/walkway_with_bridge_1", 1))
                .element(element("trial_chambers/chamber/addon/c1_breeze", 1))
                .build());
        pools.add(pool("trial_chambers/chamber/assembly")
                .build());
        pools.add(pool("trial_chambers/chamber/end")
                .element(element("trial_chambers/corridor/end_1", 1))
                .element(element("trial_chambers/corridor/end_2", 1))
                .build());
        pools.add(pool("trial_chambers/chamber/entrance_cap")
                .element(element("trial_chambers/chamber/entrance_cap", 1))
                .build());
        pools.add(pool("trial_chambers/chamber/eruption")
                .build());
        pools.add(pool("trial_chambers/chamber/pedestal")
                .build());
        pools.add(pool("trial_chambers/chamber/slanted")
                .build());
        pools.add(pool("trial_chambers/chambers/end")
                .element(element("trial_chambers/chamber/chamber_1", 1))
                .element(element("trial_chambers/chamber/assembly", 1))
                .element(element("trial_chambers/chamber/eruption", 1))
                .element(element("trial_chambers/chamber/slanted", 1))
                .build());
        pools.add(pool("trial_chambers/chests/contents/supply")
                .element(element("trial_chambers/chests/supply", 1))
                .build());
        pools.add(pool("trial_chambers/chests/supply")
                .element(element("trial_chambers/chests/connectors/supply", 1))
                .build());
        pools.add(pool("trial_chambers/corridor")
                .element(element("trial_chambers/corridor/second_plate", 1))
                .element(element("trial_chambers/intersection/intersection_1", 1))
                .element(element("trial_chambers/intersection/intersection_2", 1))
                .element(element("trial_chambers/intersection/intersection_3", 1))
                .element(element("trial_chambers/corridor/first_plate", 1))
                .element(element("trial_chambers/corridor/atrium_1", 1))
                .element(element("trial_chambers/corridor/entrance_1", 1))
                .element(element("trial_chambers/corridor/entrance_2", 1))
                .element(element("trial_chambers/corridor/entrance_3", 1))
                .build());
        pools.add(pool("trial_chambers/corridor/slices")
                .element(element("trial_chambers/corridor/straight_1", 1))
                .element(element("trial_chambers/corridor/straight_2", 2))
                .element(element("trial_chambers/corridor/straight_3", 2))
                .element(element("trial_chambers/corridor/straight_4", 2))
                .element(element("trial_chambers/corridor/straight_5", 2))
                .element(element("trial_chambers/corridor/straight_6", 2))
                .element(element("trial_chambers/corridor/straight_7", 1))
                .element(element("trial_chambers/corridor/straight_8", 2))
                .build());
        pools.add(pool("trial_chambers/corridors/addon/lower")
                .element(element("empty", 8))
                .element(element("trial_chambers/corridor/addon/staircase", 1))
                .element(element("trial_chambers/corridor/addon/wall", 1))
                .element(element("trial_chambers/corridor/addon/ladder_to_middle", 1))
                .element(element("trial_chambers/corridor/addon/arrow_dispenser", 1))
                .element(element("trial_chambers/corridor/addon/bridge_lower", 2))
                .build());
        pools.add(pool("trial_chambers/corridors/addon/middle")
                .element(element("empty", 8))
                .element(element("trial_chambers/corridor/addon/open_walkway", 2))
                .element(element("trial_chambers/corridor/addon/walled_walkway", 1))
                .build());
        pools.add(pool("trial_chambers/corridors/addon/middle_upper")
                .element(element("empty", 6))
                .element(element("trial_chambers/corridor/addon/open_walkway_upper", 2))
                .element(element("trial_chambers/corridor/addon/chandelier_upper", 1))
                .element(element("trial_chambers/corridor/addon/decoration_upper", 1))
                .element(element("trial_chambers/corridor/addon/head_upper", 1))
                .element(element("trial_chambers/corridor/addon/reward_upper", 1))
                .build());
        pools.add(pool("trial_chambers/decor")
                .element(element("empty", 22))
                .element(element("trial_chambers/decor/empty_pot", 2))
                .element(element("trial_chambers/decor/dead_bush_pot", 2))
                .element(element("trial_chambers/decor/undecorated_pot", 10))
                .element(element("trial_chambers/decor/flow_pot", 1))
                .element(element("trial_chambers/decor/guster_pot", 1))
                .element(element("trial_chambers/decor/scrape_pot", 1))
                .element(element("trial_chambers/decor/candle_1", 1))
                .element(element("trial_chambers/decor/candle_2", 1))
                .element(element("trial_chambers/decor/candle_3", 1))
                .element(element("trial_chambers/decor/candle_4", 1))
                .element(element("trial_chambers/decor/barrel", 2))
                .build());
        pools.add(pool("trial_chambers/decor/bed")
                .element(element("trial_chambers/decor/white_bed", 3))
                .element(element("trial_chambers/decor/light_gray_bed", 3))
                .element(element("trial_chambers/decor/gray_bed", 3))
                .element(element("trial_chambers/decor/black_bed", 3))
                .element(element("trial_chambers/decor/brown_bed", 3))
                .element(element("trial_chambers/decor/red_bed", 3))
                .element(element("trial_chambers/decor/orange_bed", 3))
                .element(element("trial_chambers/decor/yellow_bed", 3))
                .element(element("trial_chambers/decor/lime_bed", 3))
                .element(element("trial_chambers/decor/green_bed", 3))
                .element(element("trial_chambers/decor/cyan_bed", 3))
                .element(element("trial_chambers/decor/light_blue_bed", 3))
                .element(element("trial_chambers/decor/blue_bed", 3))
                .element(element("trial_chambers/decor/purple_bed", 3))
                .element(element("trial_chambers/decor/magenta_bed", 3))
                .element(element("trial_chambers/decor/pink_bed", 1))
                .build());
        pools.add(pool("trial_chambers/decor/chamber")
                .element(element("empty", 4))
                .element(element("trial_chambers/decor/undecorated_pot", 1))
                .build());
        pools.add(pool("trial_chambers/decor/disposal")
                .element(element("trial_chambers/decor/disposal", 1))
                .build());
        pools.add(pool("trial_chambers/dispensers/chamber")
                .element(element("empty", 1))
                .element(element("trial_chambers/dispensers/chamber", 1))
                .element(element("trial_chambers/dispensers/wall_dispenser", 1))
                .element(element("trial_chambers/dispensers/floor_dispenser", 1))
                .build());
        pools.add(pool("trial_chambers/entrance")
                .element(element("trial_chambers/corridor/addon/display_1", 1))
                .element(element("trial_chambers/corridor/addon/display_2", 1))
                .element(element("trial_chambers/corridor/addon/display_3", 1))
                .build());
        pools.add(pool("trial_chambers/hallway")
                .element(element("trial_chambers/hallway/corridor_connector_1", 1))
                .element(element("trial_chambers/hallway/upper_hallway_connector", 1))
                .element(element("trial_chambers/hallway/lower_hallway_connector", 1))
                .element(element("trial_chambers/hallway/rubble", 1))
                .element(element("trial_chambers/chamber/chamber_1", 150))
                .element(element("trial_chambers/chamber/chamber_2", 150))
                .element(element("trial_chambers/chamber/chamber_4", 150))
                .element(element("trial_chambers/chamber/chamber_8", 150))
                .element(element("trial_chambers/chamber/assembly", 150))
                .element(element("trial_chambers/chamber/eruption", 150))
                .element(element("trial_chambers/chamber/slanted", 150))
                .element(element("trial_chambers/chamber/pedestal", 150))
                .element(element("trial_chambers/hallway/rubble_chamber", 10))
                .element(element("trial_chambers/hallway/rubble_chamber_thin", 1))
                .element(element("trial_chambers/hallway/cache_1", 1))
                .element(element("trial_chambers/hallway/left_corner", 1))
                .element(element("trial_chambers/hallway/right_corner", 1))
                .element(element("trial_chambers/hallway/corner_staircase", 1))
                .element(element("trial_chambers/hallway/corner_staircase_down", 1))
                .element(element("trial_chambers/hallway/long_straight_staircase", 1))
                .element(element("trial_chambers/hallway/long_straight_staircase_down", 1))
                .element(element("trial_chambers/hallway/straight", 1))
                .element(element("trial_chambers/hallway/straight_staircase", 1))
                .element(element("trial_chambers/hallway/straight_staircase_down", 1))
                .element(element("trial_chambers/hallway/trapped_staircase", 1))
                .element(element("trial_chambers/hallway/encounter_1", 1))
                .element(element("trial_chambers/hallway/encounter_2", 1))
                .element(element("trial_chambers/hallway/encounter_3", 1))
                .element(element("trial_chambers/hallway/encounter_4", 1))
                .element(element("trial_chambers/hallway/encounter_5", 1))
                .build());
        pools.add(pool("trial_chambers/hallway/fallback")
                .element(element("trial_chambers/hallway/rubble", 1))
                .element(element("trial_chambers/hallway/rubble_chamber", 1))
                .element(element("trial_chambers/hallway/rubble_thin", 1))
                .element(element("trial_chambers/hallway/rubble_chamber_thin", 1))
                .build());
        pools.add(pool("trial_chambers/reward/all")
                .element(element("trial_chambers/reward/vault", 1))
                .build());
        pools.add(pool("trial_chambers/reward/contents/default")
                .element(element("trial_chambers/reward/vault", 1))
                .build());
        pools.add(pool("trial_chambers/reward/ominous_vault")
                .element(element("trial_chambers/reward/ominous_vault", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/all")
                .element(element("trial_chambers/spawner/connectors/ranged", 1))
                .element(element("trial_chambers/spawner/connectors/melee", 1))
                .element(element("trial_chambers/spawner/connectors/small_melee", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/breeze")
                .element(element("trial_chambers/spawner/connectors/breeze", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/contents/breeze")
                .element(element("trial_chambers/spawner/breeze/breeze", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/melee")
                .element(element("trial_chambers/spawner/connectors/melee", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/melee/husk")
                .element(element("trial_chambers/spawner/melee/husk", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/melee/spider")
                .element(element("trial_chambers/spawner/melee/spider", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/melee/zombie")
                .element(element("trial_chambers/spawner/melee/zombie", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/ranged")
                .element(element("trial_chambers/spawner/connectors/ranged", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/ranged/poison_skeleton")
                .element(element("trial_chambers/spawner/ranged/poison_skeleton", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/ranged/skeleton")
                .element(element("trial_chambers/spawner/ranged/skeleton", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/ranged/stray")
                .element(element("trial_chambers/spawner/ranged/stray", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/slow_ranged")
                .element(element("trial_chambers/spawner/connectors/slow_ranged", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/slow_ranged/poison_skeleton")
                .element(element("trial_chambers/spawner/slow_ranged/poison_skeleton", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/slow_ranged/skeleton")
                .element(element("trial_chambers/spawner/slow_ranged/skeleton", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/slow_ranged/stray")
                .element(element("trial_chambers/spawner/slow_ranged/stray", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/small_melee")
                .element(element("trial_chambers/spawner/connectors/small_melee", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/small_melee/baby_zombie")
                .element(element("trial_chambers/spawner/small_melee/baby_zombie", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/small_melee/cave_spider")
                .element(element("trial_chambers/spawner/small_melee/cave_spider", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/small_melee/silverfish")
                .element(element("trial_chambers/spawner/small_melee/silverfish", 1))
                .build());
        pools.add(pool("trial_chambers/spawner/small_melee/slime")
                .element(element("trial_chambers/spawner/small_melee/slime", 1))
                .build());
        return pools.build();
    }

    private static StructurePool.Builder pool(String name) {
        return StructurePool.builder(name);
    }

    private static PoolElement element(String template, int weight) {
        return PoolElement.builder(template, weight).build();
    }

    private static void furnish(JigsawLayout layout, ChunkManager level) {
        new Furnisher(level).run(layout);
    }

    /**
     * 原版 {@code reward} 箱子：{@code corridor/entrance_1} 的 (6,3,7)，以及 {@code hallway/rubble*}。
     * <p>
     * Vanilla {@code reward} chests: {@code (6,3,7)} in {@code corridor/entrance_1} and every chest
     * in {@code hallway/rubble*}.
     */
    public static boolean isRewardChest(String templateName, BlockVector3 local) {
        if (templateName.contains("corridor/entrance_1")) {
            return local.getX() == 6 && local.getY() == 3 && local.getZ() == 7;
        }
        return templateName.contains("hallway/rubble");
    }

    /**
     * 容器在最终布局确定后填充，避免为被后续结构件覆盖的方块创建实体。
     * <p>
     * Furnish the final layout so overwritten containers never receive block entities.
     */
    private static final class Furnisher {

        private final ChunkManager level;

        private Furnisher(ChunkManager level) {
            this.level = level;
        }

        private void run(JigsawLayout layout) {
            for (JigsawPiece piece : layout.pieces()) {
                this.scan(piece);
            }
        }

        private void scan(JigsawPiece piece) {
            JigsawTemplate template = piece.template();
            for (int x = 0; x < template.getSizeX(); x++) {
                for (int y = 0; y < template.getSizeY(); y++) {
                    this.scanZ(piece, x, y);
                }
            }
        }

        private void scanZ(JigsawPiece piece, int x, int y) {
            JigsawTemplate template = piece.template();
            for (int z = 0; z < template.getSizeZ(); z++) {
                int paletteIndex = template.getBlockIndex(0, template.index(x, y, z));
                if (paletteIndex < 0) {
                    continue;
                }
                String block = template.getPalette().get(paletteIndex).getString("name");
                if (CONTAINERS.contains(block)) {
                    this.furnish(piece, block, new BlockVector3(x, y, z),
                            template.getLegacyId(paletteIndex) >> Block.DATA_BITS);
                }
            }
        }

        private void furnish(JigsawPiece piece, String block, BlockVector3 local, int expectedId) {
            BlockVector3 pos = piece.worldPosition(local.getX(), local.getY(), local.getZ());
            if (pos.getY() < this.level.getMinBlockY() || pos.getY() > this.level.getMaxBlockY()) {
                return;
            }
            // 后写入的结构件可能覆盖该格，只有仍是模板里的容器方块时才挂内容。
            // Later pieces may overwrite the cell; only furnish it while the expected container remains.
            if (this.level.getBlockIdAt(pos.getX(), pos.getY(), pos.getZ()) != expectedId) {
                return;
            }
            FullChunk chunk = this.level.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null || chunk.getProvider() == null) {
                return;
            }
            CompoundTag nbt = this.containerNbt(block, pos, local, piece.template().getName());
            if (nbt == null) {
                return;
            }
            Level world = chunk.getProvider().getLevel();
            Server server = Server.getInstance();
            if (world == null || server == null || server.getScheduler() == null) {
                return;
            }
            BlockActorSpawnTask.place(world, nbt, 2);
        }

        /**
         * 容器方块实体 NBT；{@code null} 表示该方块没有可挂的内容（例如未知刷怪笼实体）。
         * <p>
         * Block-entity NBT for a container, or {@code null} when nothing applies (e.g. an unknown spawner mob).
         */
        private CompoundTag containerNbt(String block, BlockVector3 pos, BlockVector3 local, String templateName) {
            NukkitRandom random = this.lootRandom(pos);
            return switch (block) {
                case "minecraft:chest" -> BlockEntity.getDefaultCompound(pos.asVector3(), BlockEntity.CHEST)
                        .putList(isRewardChest(templateName, local) ? TrialChambersChest.reward(random)
                                : TrialChambersChest.chest(templateName, 27, random));
                case "minecraft:barrel" -> BlockEntity.getDefaultCompound(pos.asVector3(), BlockEntity.BARREL)
                        .putList(TrialChambersChest.barrel(templateName, 27, random));
                case "minecraft:dispenser" -> BlockEntity.getDefaultCompound(pos.asVector3(), BlockEntity.DISPENSER)
                        .putList(TrialChambersChest.dispenser(templateName, 9, random));
                case "minecraft:decorated_pot" -> this.decoratedPot(pos, random, templateName);
                case "minecraft:trial_spawner" -> this.spawnerNbt(pos, templateName);
                case "minecraft:vault" -> this.vaultNbt(pos, templateName);
                default -> null;
            };
        }

        /**
         * 宝库配置：不祥宝库用 {@code reward_ominous} 表与不祥钥匙，普通宝库用默认表与试炼钥匙。
         * <p>
         * Vault config: an ominous vault gets the {@code reward_ominous} table and ominous key, a
         * normal vault the default table and trial key; table paths keep NBT's {@code loot_tables/*.json} form.
         */
        private CompoundTag vaultNbt(BlockVector3 pos, String templateName) {
            boolean ominous = templateName.contains("ominous_vault");
            CompoundTag config = new CompoundTag()
                    .putString(BlockEntityVault.TAG_LOOT_TABLE, ominous
                            ? "loot_tables/chests/trial_chambers/reward_ominous.json"
                            : BlockEntityVault.DEFAULT_LOOT_TABLE)
                    .putCompound(BlockEntityVault.TAG_KEY_ITEM, NBTIO.putItemHelper(
                            Item.fromString(ominous ? "minecraft:ominous_trial_key" : "minecraft:trial_key")));
            return BlockEntity.getDefaultCompound(pos.asVector3(), BlockEntity.VAULT)
                    .putCompound(BlockEntityVault.TAG_CONFIG, config);
        }

        /**
         * 饰纹陶罐：物品沿用试炼陶罐表，四面陶片按模板主题（flow/guster/scrape/undecorated）生成。
         * <p>
         * Decorated pot: the item keeps the trial pot table, the four sherd faces follow the template
         * theme (flow/guster/scrape/undecorated).
         */
        private CompoundTag decoratedPot(BlockVector3 pos, NukkitRandom random, String templateName) {
            return BlockEntity.getDefaultCompound(pos.asVector3(), BlockEntity.DECORATED_POT)
                    .putCompound("item", NBTIO.putItemHelper(TrialChambersChest.potItem(random)))
                    .putList(TrialChambersChest.potSherds(templateName, random));
        }

        private CompoundTag spawnerNbt(BlockVector3 pos, String templateName) {
            int slash = templateName.lastIndexOf('/');
            String entity = slash < 0 ? null : SPAWNER_ENTITIES.get(templateName.substring(slash + 1));
            if (entity == null) {
                return null;
            }
            // 冷却结束会清空 spawn_data，下一轮从当前模式的候选列表重新选怪。
            // Cooldown clears spawn_data. The next trial picks from the active mode's potentials.
            CompoundTag mob = new CompoundTag().putInt("Weight", 1).putString("TypeId", entity);
            CompoundTag config = new CompoundTag().putList("spawn_potentials", new ListTag<CompoundTag>().add(mob.copy()));
            return BlockEntity.getDefaultCompound(pos.asVector3(), BlockEntity.TRIAL_SPAWNER)
                    .putCompound("spawn_data", mob)
                    .putCompound("normal_config", config)
                    .putCompound("ominous_config", config.copy());
        }

        /**
         * 逐容器播种：同一世界同一坐标的战利品恒定，与世界种子一起混合坐标。
         * <p>
         * Per-container seeding: loot is stable for a world position and follows the world seed.
         */
        private NukkitRandom lootRandom(BlockVector3 pos) {
            return randomWithSeed(this.level.getSeed()
                    ^ 0x9E3779B97F4A7C15L * pos.getX()
                    ^ 0xC2B2AE3D27D4EB4FL * pos.getY()
                    ^ 0x165667B19E3779F9L * pos.getZ());
        }
    }
}
