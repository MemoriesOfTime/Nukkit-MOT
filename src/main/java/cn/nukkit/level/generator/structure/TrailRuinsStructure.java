package cn.nukkit.level.generator.structure;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.item.Item;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.generator.loot.TrailRuinsChest;
import cn.nukkit.level.generator.structure.data.JigsawTemplate;
import cn.nukkit.level.generator.structure.jigsaw.*;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;

import java.util.ArrayList;
import java.util.List;

/**
 * 古迹废墟：以 {@code trail_ruins/tower} 为起始池拼装塔、道路、建筑与装饰，并把模板里的沙砾改写成考古沙砾。
 * <p>
 * Trail ruins: assembles towers, roads, buildings and decorations from the {@code trail_ruins/tower}
 * start pool, then turns template gravel into suspicious gravel carrying brush loot.
 * <p>
 * 连接点的朝向、名字、目标和下一个池来自 jigsaw 连接点侧车；沙砾改写规则与
 * PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>)
 * TrailRuinsStructure 一致。
 * <p>
 * Connector orientations, names, targets and next pools come from the jigsaw connector sidecar;
 * gravel handling follows PowerNukkitX TrailRuinsStructure.
 */
public final class TrailRuinsStructure {

    public static final String NAME = "trail_ruins";

    private static final String POOL_TOWER = "trail_ruins/tower";
    private static final String POOL_TOWER_TOP = "trail_ruins/tower/tower_top";
    private static final String POOL_ADDITIONS = "trail_ruins/tower/additions";
    private static final String POOL_ROADS = "trail_ruins/roads";
    private static final String POOL_BUILDINGS = "trail_ruins/buildings";
    private static final String POOL_GROUPED = "trail_ruins/buildings/grouped";
    private static final String POOL_DECOR = "trail_ruins/decor";


    private static final int MAX_DEPTH = 7;
    private static final int MAX_DISTANCE = 80;

    private static final int GRAVEL_TO_DIRT_PERCENT = 20;
    private static final int GRAVEL_TO_COARSE_DIRT_PERCENT = 10;
    private static final int COMMON_BRUSHABLES = 6;
    private static final int RARE_BRUSHABLES = 3;
    private static final int ROAD_BRUSHABLES = 2;

    private static final JigsawStructure STRUCTURE = JigsawStructure
            .builder(NAME, createPools(), POOL_TOWER)
            .maxDepth(MAX_DEPTH)
            .maxDistance(MAX_DISTANCE, MAX_DISTANCE)
            .build();

    private TrailRuinsStructure() {
    }

    /**
     * 拼装器实例，供集成方与测试查看连接点与池定义。
     * <p>
     * The assembler instance, exposed so integrators and tests can inspect connectors and pools.
     */
    public static JigsawStructure jigsaw() {
        return STRUCTURE;
    }

    /**
     * 只拼装布局，不写方块；供 populator 在区块生成闸门前预计算。
     * <p>
     * Assembles the layout without writing blocks, so the populator can prepare it before the
     * chunk-generation gate.
     */
    public static JigsawLayout layout(ChunkManager level, int x, int y, int z, NukkitRandom random) {
        return STRUCTURE.layout(level, x, y, z, random);
    }

    /**
     * 写入已拼装的布局并改写沙砾；布局只能写入一次。
     * <p>
     * Writes an assembled layout and rewrites its gravel; a layout can only be placed once.
     */
    public static Placement place(ChunkManager level, JigsawLayout layout) {
        if (layout.isEmpty()) {
            return new Placement(layout, List.of());
        }
        layout.place(level);
        return new Placement(layout, brushables(level, layout));
    }

    /**
     * 在 {@code (x, y, z)} 拼装并写入古迹废墟，返回布局与需要生成方块实体的考古沙砾。
     * <p>
     * Assembles and writes trail ruins at {@code (x, y, z)}, returning the layout and the suspicious
     * gravel cells that need block entities.
     */
    public static Placement generate(ChunkManager level, int x, int y, int z, NukkitRandom random) {
        return place(level, layout(level, x, y, z, random));
    }

    /**
     * 逐结构件收沙砾并按参考实现的概率改写：先少量泥土/粗土，再放普通与稀有考古沙砾。
     * <p>
     * Per piece, gathers gravel and rewrites it like the reference: a few dirt/coarse-dirt cells first,
     * then common and rare suspicious gravel. Reads the live block so a later piece's overwrite wins.
     */
    private static List<Brushable> brushables(ChunkManager level, JigsawLayout layout) {
        List<Brushable> result = new ArrayList<>();
        long seed = level.getSeed();
        for (JigsawPiece piece : layout.pieces()) {
            List<BlockVector3> gravel = gravelCells(level, piece);
            if (gravel.isEmpty()) {
                continue;
            }
            String template = piece.templateName();
            boolean towerTop = template.contains("/tower/tower_top_");
            boolean road = template.contains("/roads/");
            GravelProcessor processor = new GravelProcessor(level, seed, gravel, randomAt(seed, gravel.get(0)));
            if (!towerTop) {
                processor.replaceWith(percent(gravel.size(), GRAVEL_TO_DIRT_PERCENT), BlockID.DIRT, 0);
                processor.replaceWith(percent(gravel.size(), GRAVEL_TO_COARSE_DIRT_PERCENT), BlockID.DIRT, 1);
            }
            int common = towerTop || road ? ROAD_BRUSHABLES : COMMON_BRUSHABLES;
            int rare = towerTop || road ? 0 : RARE_BRUSHABLES;
            processor.brush(common, false);
            processor.brush(rare, true);
            result.addAll(processor.brushables());
        }
        return result;
    }

    private static int percent(int total, int percent) {
        return (int) Math.floor(total * percent / 100.0);
    }

    /**
     * 该结构件仍留在世界里的沙砾格；模板空位、越界、未加载区块与已被后续结构件覆盖的格子都排除。
     * <p>
     * Gravel cells of the piece still present in the world: template void, out-of-range and unloaded
     * cells and cells overwritten by later pieces are excluded.
     */
    private static List<BlockVector3> gravelCells(ChunkManager level, JigsawPiece piece) {
        JigsawTemplate template = piece.template();
        List<BlockVector3> result = new ArrayList<>();
        for (int x = 0; x < template.getSizeX(); x++) {
            for (int y = 0; y < template.getSizeY(); y++) {
                for (int z = 0; z < template.getSizeZ(); z++) {
                    int paletteIndex = template.getBlockIndex(0, template.index(x, y, z));
                    if (paletteIndex < 0
                            || template.getLegacyId(paletteIndex) >> Block.DATA_BITS != BlockID.GRAVEL) {
                        continue;
                    }
                    BlockVector3 pos = piece.worldPosition(x, y, z);
                    if (!isWritable(level, pos) || level.getBlockIdAt(pos.getX(), pos.getY(), pos.getZ()) != BlockID.GRAVEL) {
                        continue;
                    }
                    result.add(pos);
                }
            }
        }
        return result;
    }

    private static boolean isWritable(ChunkManager level, BlockVector3 pos) {
        return pos.getY() >= level.getMinBlockY() && pos.getY() <= level.getMaxBlockY()
                && level.getChunk(pos.getX() >> 4, pos.getZ() >> 4) != null;
    }

    /**
     * 以方块坐标为种子，保证同一世界同一位置的选择与战利品稳定；{@code NukkitRandom(-1)} 会取时间，所以统一 setSeed。
     * <p>
     * Seeds from the block position so choices and loot stay stable; {@code NukkitRandom(-1)} uses the
     * clock, hence the explicit {@code setSeed}.
     */
    private static NukkitRandom randomAt(long seed, BlockVector3 pos) {
        long mixed = seed;
        mixed ^= 0x9E3779B97F4A7C15L * pos.getX();
        mixed ^= 0xC2B2AE3D27D4EB4FL * pos.getY();
        mixed ^= 0x165667B19E3779F9L * pos.getZ();
        return NukkitRandom.seeded(mixed);
    }

    /**
     * 一个结构件的沙砾改写状态：剩余沙砾列表、改写用的随机源和产出的考古沙砾。
     * <p>
     * Gravel rewriting state of one piece: the remaining gravel list, its random source and the produced
     * suspicious cells.
     */
    private static final class GravelProcessor {

        private final ChunkManager level;
        private final long seed;
        private final List<BlockVector3> gravel;
        private final NukkitRandom random;
        private final List<Brushable> brushables = new ArrayList<>();

        private GravelProcessor(ChunkManager level, long seed, List<BlockVector3> gravel, NukkitRandom random) {
            this.level = level;
            this.seed = seed;
            this.gravel = gravel;
            this.random = random;
        }

        private void replaceWith(int count, int id, int meta) {
            for (int i = 0; i < count && !this.gravel.isEmpty(); i++) {
                BlockVector3 pos = this.gravel.remove(this.random.nextBoundedInt(this.gravel.size()));
                this.level.setBlockAt(pos.getX(), pos.getY(), pos.getZ(), id, meta);
            }
        }

        private void brush(int count, boolean rare) {
            for (int i = 0; i < count && !this.gravel.isEmpty(); i++) {
                BlockVector3 pos = this.gravel.remove(this.random.nextBoundedInt(this.gravel.size()));
                this.level.setBlockAt(pos.getX(), pos.getY(), pos.getZ(), BlockID.SUSPICIOUS_GRAVEL, 0);
                NukkitRandom lootRandom = randomAt(this.seed, pos);
                Item item = rare ? TrailRuinsChest.rare(lootRandom) : TrailRuinsChest.common(lootRandom);
                this.brushables.add(new Brushable(pos, item, rare));
            }
        }

        private List<Brushable> brushables() {
            return this.brushables;
        }
    }

    /**
     * 一次生成的结果：布局与待生成方块实体的考古沙砾。
     * <p>
     * Result of one generation: the layout and the suspicious gravel cells whose block entities must
     * still be created.
     */
    public record Placement(JigsawLayout layout, List<Brushable> brushables) {

        public Placement {
            brushables = List.copyOf(brushables);
        }
    }

    /**
     * 一格考古沙砾及其战利品。
     * <p>
     * One suspicious-gravel cell and its loot.
     */
    public record Brushable(BlockVector3 position, Item item, boolean rare) {
    }

    private static StructurePools createPools() {
        List<StructurePool> basePools = List.of(
                StructurePool.builder(POOL_TOWER)
                        .element(element("trail_ruins/tower/tower_1"))
                        .element(element("trail_ruins/tower/tower_2"))
                        .element(element("trail_ruins/tower/tower_3"))
                        .element(element("trail_ruins/tower/tower_4"))
                        .element(element("trail_ruins/tower/tower_5"))
                        .build(),
                StructurePool.builder(POOL_TOWER_TOP)
                        .element(element("trail_ruins/tower/tower_top_1"))
                        .element(element("trail_ruins/tower/tower_top_2"))
                        .element(element("trail_ruins/tower/tower_top_3"))
                        .element(element("trail_ruins/tower/tower_top_4"))
                        .element(element("trail_ruins/tower/tower_top_5"))
                        .build(),
                StructurePool.builder(POOL_ADDITIONS)
                        .element(element("trail_ruins/tower/hall_1"))
                        .element(element("trail_ruins/tower/hall_2"))
                        .element(element("trail_ruins/tower/hall_3"))
                        .element(element("trail_ruins/tower/hall_4"))
                        .element(element("trail_ruins/tower/hall_5"))
                        .element(element("trail_ruins/tower/large_hall_1"))
                        .element(element("trail_ruins/tower/large_hall_2"))
                        .element(element("trail_ruins/tower/large_hall_3"))
                        .element(element("trail_ruins/tower/large_hall_4"))
                        .element(element("trail_ruins/tower/large_hall_5"))
                        .element(element("trail_ruins/tower/one_room_1"))
                        .element(element("trail_ruins/tower/one_room_2"))
                        .element(element("trail_ruins/tower/one_room_3"))
                        .element(element("trail_ruins/tower/one_room_4"))
                        .element(element("trail_ruins/tower/one_room_5"))
                        .element(element("trail_ruins/tower/platform_1"))
                        .element(element("trail_ruins/tower/platform_2"))
                        .element(element("trail_ruins/tower/platform_3"))
                        .element(element("trail_ruins/tower/platform_4"))
                        .element(element("trail_ruins/tower/platform_5"))
                        .element(element("trail_ruins/tower/stable_1"))
                        .element(element("trail_ruins/tower/stable_2"))
                        .element(element("trail_ruins/tower/stable_3"))
                        .element(element("trail_ruins/tower/stable_4"))
                        .element(element("trail_ruins/tower/stable_5"))
                        .build(),
                StructurePool.builder(POOL_ROADS)
                        .element(element("trail_ruins/roads/long_road_end"))
                        .element(element("trail_ruins/roads/road_end_1"))
                        .element(element("trail_ruins/roads/road_section_1"))
                        .element(element("trail_ruins/roads/road_section_2"))
                        .element(element("trail_ruins/roads/road_section_3"))
                        .element(element("trail_ruins/roads/road_section_4"))
                        .element(element("trail_ruins/roads/road_spacer_1"))
                        .build(),
                StructurePool.builder(POOL_BUILDINGS)
                        .element(element("trail_ruins/buildings/group_hall_1"))
                        .element(element("trail_ruins/buildings/group_hall_2"))
                        .element(element("trail_ruins/buildings/group_hall_3"))
                        .element(element("trail_ruins/buildings/group_hall_4"))
                        .element(element("trail_ruins/buildings/group_hall_5"))
                        .element(element("trail_ruins/buildings/large_room_1"))
                        .element(element("trail_ruins/buildings/large_room_2"))
                        .element(element("trail_ruins/buildings/large_room_3"))
                        .element(element("trail_ruins/buildings/large_room_4"))
                        .element(element("trail_ruins/buildings/large_room_5"))
                        .element(element("trail_ruins/buildings/one_room_1"))
                        .element(element("trail_ruins/buildings/one_room_2"))
                        .element(element("trail_ruins/buildings/one_room_3"))
                        .element(element("trail_ruins/buildings/one_room_4"))
                        .element(element("trail_ruins/buildings/one_room_5"))
                        .build(),
                StructurePool.builder(POOL_GROUPED)
                        .element(element("trail_ruins/buildings/group_full_1"))
                        .element(element("trail_ruins/buildings/group_full_2"))
                        .element(element("trail_ruins/buildings/group_full_3"))
                        .element(element("trail_ruins/buildings/group_full_4"))
                        .element(element("trail_ruins/buildings/group_full_5"))
                        .element(element("trail_ruins/buildings/group_lower_1"))
                        .element(element("trail_ruins/buildings/group_lower_2"))
                        .element(element("trail_ruins/buildings/group_lower_3"))
                        .element(element("trail_ruins/buildings/group_lower_4"))
                        .element(element("trail_ruins/buildings/group_lower_5"))
                        .element(element("trail_ruins/buildings/group_room_1"))
                        .element(element("trail_ruins/buildings/group_room_2"))
                        .element(element("trail_ruins/buildings/group_room_3"))
                        .element(element("trail_ruins/buildings/group_room_4"))
                        .element(element("trail_ruins/buildings/group_room_5"))
                        .element(element("trail_ruins/buildings/group_upper_1"))
                        .element(element("trail_ruins/buildings/group_upper_2"))
                        .element(element("trail_ruins/buildings/group_upper_3"))
                        .element(element("trail_ruins/buildings/group_upper_4"))
                        .element(element("trail_ruins/buildings/group_upper_5"))
                        .build(),
                StructurePool.builder(POOL_DECOR)
                        .element(element("trail_ruins/decor/decor_1"))
                        .element(element("trail_ruins/decor/decor_2"))
                        .element(element("trail_ruins/decor/decor_3"))
                        .element(element("trail_ruins/decor/decor_4"))
                        .element(element("trail_ruins/decor/decor_5"))
                        .element(element("trail_ruins/decor/decor_6"))
                        .element(element("trail_ruins/decor/decor_7"))
                        .build());
        return StructurePools.of(basePools.toArray(StructurePool[]::new));
    }

    private static PoolElement element(String template) {
        return PoolElement.builder(template, 1).build();
    }
}
