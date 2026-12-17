package cn.nukkit.level.generator.structure;

import cn.nukkit.Server;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntitySpawner;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.mob.EntityHoglin;
import cn.nukkit.entity.mob.EntityMagmaCube;
import cn.nukkit.entity.mob.EntityPiglin;
import cn.nukkit.entity.mob.EntityPiglinBrute;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.loot.BastionChest;
import cn.nukkit.level.generator.loot.RandomizableContainer;
import cn.nukkit.level.generator.structure.data.JigsawTemplate;
import cn.nukkit.level.generator.structure.jigsaw.*;
import cn.nukkit.level.generator.task.ActorSpawnTask;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.plugin.InternalPlugin;

import java.util.List;

/**
 * 堡垒遗迹的拼图结构：四个起始底座、167 个模板与箱子/刷怪笼/怪物后处理。
 * <p>
 * Bastion remnant jigsaw structure: four start bases, 167 templates and chest/spawner/mob
 * post-processing.
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>).
 * 模板池转录自原版 {@code worldgen/template_pool/bastion} 数据；连接点的朝向、名字、目标池与
 * final_state 来自 jigsaw 连接点侧车。
 * <p>
 * Pools are transcribed from the vanilla {@code worldgen/template_pool/bastion} data; connector
 * orientations, names, target pools and final states come from the jigsaw connector sidecar.
 */
public final class BastionStructure {

    public static final String NAME = "bastion";
    private static final String CHEST = "minecraft:chest";
    private static final String MOB_SPAWNER = "minecraft:mob_spawner";
    private static final int MAX_DEPTH = 6;
    private static final int MAX_DISTANCE = 80;

    private static final JigsawStructure STRUCTURE = JigsawStructure.builder(NAME, pools(), "bastion/starts")
            .maxDepth(MAX_DEPTH)
            .maxDistance(MAX_DISTANCE, MAX_DISTANCE)
            .build();

    private BastionStructure() {
    }

    /**
     * 在 {@code (x, y, z)} 拼装布局但不写方块；供 populator 在区块生成闸门前预计算。
     * <p>
     * Assembles the layout at {@code (x, y, z)} without writing blocks, so the populator can prepare
     * it before the chunk-generation gate.
     */
    public static JigsawLayout layout(ChunkManager level, int x, int y, int z, NukkitRandom random) {
        return STRUCTURE.layout(level, x, y, z, random);
    }

    /**
     * 在 {@code (x, y, z)} 拼装并写入一座堡垒遗迹，返回布局。
     * <p>
     * Assembles and writes a bastion remnant at {@code (x, y, z)}, returning the layout.
     */
    public static JigsawLayout generate(ChunkManager level, int x, int y, int z, NukkitRandom random) {
        return place(level, layout(level, x, y, z, random));
    }

    /**
     * 写入已拼装的布局；布局只能写入一次。
     * <p>
     * Writes an assembled layout; a layout can only be placed once.
     */
    public static JigsawLayout place(ChunkManager level, JigsawLayout layout) {
        if (!layout.isEmpty()) {
            layout.place(level);
        }
        return layout;
    }

    /**
     * 为已写入的结构补箱子战利品、岩浆怪刷怪笼与怪物标记。
     * <p>
     * Fills chests, magma cube spawners and mob markers for an already written structure.
     * <p>
     * 战利品与实体都通过 {@link Level} 的任务队列落地，因此区块必须来自带 Level 的 provider。
     * <p>
     * Loot and entities land through {@link Level} tasks, so the chunks must come from a provider
     * backed by a Level.
     */
    public static void postProcess(ChunkManager level, JigsawLayout layout) {
        JigsawPiece start = layout.startPiece();
        if (start == null) {
            return;
        }
        FullChunk chunk = level.getChunk(start.x() >> 4, start.z() >> 4);
        Level world = chunk == null || chunk.getProvider() == null ? null : chunk.getProvider().getLevel();
        if (world == null) {
            return;
        }
        for (JigsawPiece piece : layout.pieces()) {
            placeChests(piece, level, world);
            placeSpawners(piece, level, world);
            spawnMarker(piece, world);
        }
    }

    private static void placeChests(JigsawPiece piece, ChunkManager level, Level world) {
        RandomizableContainer loot = BastionChest.forTemplate(piece.templateName());
        if (loot == null) {
            return;
        }
        JigsawTemplate template = piece.template();
        for (int x = 0; x < template.getSizeX(); x++) {
            for (int y = 0; y < template.getSizeY(); y++) {
                for (int z = 0; z < template.getSizeZ(); z++) {
                    int paletteIndex = template.getBlockIndex(0, template.index(x, y, z));
                    if (paletteIndex < 0 || !CHEST.equals(template.getPalette().get(paletteIndex).getString("name"))) {
                        continue;
                    }
                    BlockVector3 pos = piece.worldPosition(x, y, z);
                    // 后写入的结构件可能覆盖该格，只有仍是箱子时才补战利品
                    // Later pieces may overwrite the cell; only fill it while it is still a chest
                    if (level.getBlockIdAt(pos.getX(), pos.getY(), pos.getZ()) != BlockID.CHEST) {
                        continue;
                    }
                    ListTag<CompoundTag> items = new ListTag<>();
                    loot.create(items, positionRandom(world.getSeed(), pos));
                    CompoundTag nbt = BlockEntity.getDefaultCompound(pos.asVector3(), BlockEntity.CHEST);
                    nbt.putList("Items", items);
                    BlockActorSpawnTask.place(world, nbt, 0);
                }
            }
        }
    }

    private static void placeSpawners(JigsawPiece piece, ChunkManager level, Level world) {
        JigsawTemplate template = piece.template();
        for (int x = 0; x < template.getSizeX(); x++) {
            for (int y = 0; y < template.getSizeY(); y++) {
                for (int z = 0; z < template.getSizeZ(); z++) {
                    int paletteIndex = template.getBlockIndex(0, template.index(x, y, z));
                    if (paletteIndex < 0 || !MOB_SPAWNER.equals(template.getPalette().get(paletteIndex).getString("name"))) {
                        continue;
                    }
                    BlockVector3 pos = piece.worldPosition(x, y, z);
                    if (level.getBlockIdAt(pos.getX(), pos.getY(), pos.getZ()) != BlockID.MONSTER_SPAWNER) {
                        continue;
                    }
                    CompoundTag nbt = BlockEntity.getDefaultCompound(pos.asVector3(), BlockEntity.MOB_SPAWNER)
                            .putInt(BlockEntitySpawner.TAG_ENTITY_ID, EntityMagmaCube.NETWORK_ID);
                    BlockActorSpawnTask.place(world, nbt, 0);
                }
            }
        }
    }

    /**
     * 怪物标记模板本身是空气，实体生成在它的连接点上；结构件的名称决定实体种类。
     * <p>
     * Mob marker templates are air; the entity spawns on their connector and the template name picks
     * the entity type.
     */
    private static void spawnMarker(JigsawPiece piece, Level world) {
        String entityId = markerEntity(piece.templateName());
        if (entityId == null) {
            return;
        }
        List<JigsawConnector> connectors = piece.connectors();
        if (connectors.isEmpty()) {
            return;
        }
        JigsawConnector anchor = connectors.get(0);
        CompoundTag nbt = Entity.getDefaultNBT(
                        new Vector3(anchor.worldX() + 0.5, anchor.worldY() + 1, anchor.worldZ() + 0.5))
                .putString("id", entityId);
        Server.getInstance().getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE,
                new ActorSpawnTask(world, nbt), 2);
    }

    /**
     * 只有 {@code bastion/mobs/*} 标记模板带实体；按模板全名精确匹配，避免 entrance_base /
     * entrance_face 这类同前缀的装饰件被当成标记件。
     * <p>
     * Only {@code bastion/mobs/*} marker templates carry entities; exact names keep decorative pieces
     * such as entrance_base / entrance_face out of the marker path.
     */
    private static String markerEntity(String templateName) {
        return switch (templateName) {
            case "bastion/mobs/hoglin" -> String.valueOf(EntityHoglin.NETWORK_ID);
            case "bastion/mobs/melee_piglin",
                 "bastion/mobs/melee_piglin_always" -> String.valueOf(EntityPiglinBrute.NETWORK_ID);
            case "bastion/mobs/sword_piglin",
                 "bastion/mobs/crossbow_piglin" -> String.valueOf(EntityPiglin.NETWORK_ID);
            default -> null;
        };
    }

    private static NukkitRandom positionRandom(long seed, BlockVector3 pos) {
        long mixed = seed
                ^ 0x9E3779B97F4A7C15L * pos.getX()
                ^ 0xC2B2AE3D27D4EB4FL * pos.getY()
                ^ 0x165667B19E3779F9L * pos.getZ();
        // NukkitRandom(long) 把 -1 当成“取当前时间” / NukkitRandom(long) treats -1 as "use current time"
        return NukkitRandom.seeded(mixed);
    }

    private static PoolElement element(String template, int weight) {
        return PoolElement.builder(template, weight).build();
    }

    // 模板池转录自原版 worldgen/template_pool/bastion，权重与条目顺序保持一致
    // Pools are transcribed from vanilla worldgen/template_pool/bastion, keeping weights and order
    private static StructurePools pools() {
        return StructurePools.of(
                StructurePool.builder("bastion/blocks/gold")
                        .element(element("bastion/blocks/air", 3))
                        .element(element("bastion/blocks/gold", 1))
                        .build(),
                StructurePool.builder("bastion/bridge/bridge_pieces")
                        .element(element("bastion/bridge/bridge_pieces/bridge", 1))
                        .build(),
                StructurePool.builder("bastion/bridge/connectors")
                        .element(element("bastion/bridge/connectors/back_bridge_top", 1))
                        .element(element("bastion/bridge/connectors/back_bridge_bottom", 1))
                        .build(),
                StructurePool.builder("bastion/bridge/legs")
                        .element(element("bastion/bridge/legs/leg_0", 1))
                        .element(element("bastion/bridge/legs/leg_1", 1))
                        .build(),
                StructurePool.builder("bastion/bridge/rampart_plates")
                        .element(element("bastion/bridge/rampart_plates/plate_0", 1))
                        .build(),
                StructurePool.builder("bastion/bridge/ramparts")
                        .element(element("bastion/bridge/ramparts/rampart_0", 1))
                        .element(element("bastion/bridge/ramparts/rampart_1", 1))
                        .build(),
                StructurePool.builder("bastion/bridge/starting_pieces")
                        .element(element("bastion/bridge/starting_pieces/entrance", 1))
                        .element(element("bastion/bridge/starting_pieces/entrance_face", 1))
                        .build(),
                StructurePool.builder("bastion/bridge/walls")
                        .element(element("bastion/bridge/walls/wall_base_0", 1))
                        .element(element("bastion/bridge/walls/wall_base_1", 1))
                        .build(),
                StructurePool.builder("bastion/hoglin_stable/connectors")
                        .element(element("bastion/hoglin_stable/connectors/end_post_connector", 1))
                        .build(),
                StructurePool.builder("bastion/hoglin_stable/large_stables/inner")
                        .element(element("bastion/hoglin_stable/large_stables/inner_0", 1))
                        .element(element("bastion/hoglin_stable/large_stables/inner_1", 1))
                        .element(element("bastion/hoglin_stable/large_stables/inner_2", 1))
                        .element(element("bastion/hoglin_stable/large_stables/inner_3", 1))
                        .element(element("bastion/hoglin_stable/large_stables/inner_4", 1))
                        .build(),
                StructurePool.builder("bastion/hoglin_stable/large_stables/outer")
                        .element(element("bastion/hoglin_stable/large_stables/outer_0", 1))
                        .element(element("bastion/hoglin_stable/large_stables/outer_1", 1))
                        .element(element("bastion/hoglin_stable/large_stables/outer_2", 1))
                        .element(element("bastion/hoglin_stable/large_stables/outer_3", 1))
                        .element(element("bastion/hoglin_stable/large_stables/outer_4", 1))
                        .build(),
                StructurePool.builder("bastion/hoglin_stable/mirrored_starting_pieces")
                        .element(element("bastion/hoglin_stable/starting_pieces/stairs_0_mirrored", 1))
                        .element(element("bastion/hoglin_stable/starting_pieces/stairs_1_mirrored", 1))
                        .element(element("bastion/hoglin_stable/starting_pieces/stairs_2_mirrored", 1))
                        .element(element("bastion/hoglin_stable/starting_pieces/stairs_3_mirrored", 1))
                        .element(element("bastion/hoglin_stable/starting_pieces/stairs_4_mirrored", 1))
                        .build(),
                StructurePool.builder("bastion/hoglin_stable/posts")
                        .element(element("bastion/hoglin_stable/posts/stair_post", 1))
                        .element(element("bastion/hoglin_stable/posts/end_post", 1))
                        .build(),
                StructurePool.builder("bastion/hoglin_stable/rampart_plates")
                        .element(element("bastion/hoglin_stable/rampart_plates/rampart_plate_1", 1))
                        .build(),
                StructurePool.builder("bastion/hoglin_stable/ramparts")
                        .element(element("bastion/hoglin_stable/ramparts/ramparts_1", 1))
                        .element(element("bastion/hoglin_stable/ramparts/ramparts_2", 1))
                        .element(element("bastion/hoglin_stable/ramparts/ramparts_3", 1))
                        .build(),
                StructurePool.builder("bastion/hoglin_stable/small_stables/inner")
                        .element(element("bastion/hoglin_stable/small_stables/inner_0", 1))
                        .element(element("bastion/hoglin_stable/small_stables/inner_1", 1))
                        .element(element("bastion/hoglin_stable/small_stables/inner_2", 1))
                        .element(element("bastion/hoglin_stable/small_stables/inner_3", 1))
                        .build(),
                StructurePool.builder("bastion/hoglin_stable/small_stables/outer")
                        .element(element("bastion/hoglin_stable/small_stables/outer_0", 1))
                        .element(element("bastion/hoglin_stable/small_stables/outer_1", 1))
                        .element(element("bastion/hoglin_stable/small_stables/outer_2", 1))
                        .element(element("bastion/hoglin_stable/small_stables/outer_3", 1))
                        .build(),
                StructurePool.builder("bastion/hoglin_stable/stairs")
                        .element(element("bastion/hoglin_stable/stairs/stairs_1_0", 1))
                        .element(element("bastion/hoglin_stable/stairs/stairs_1_1", 1))
                        .element(element("bastion/hoglin_stable/stairs/stairs_1_2", 1))
                        .element(element("bastion/hoglin_stable/stairs/stairs_1_3", 1))
                        .element(element("bastion/hoglin_stable/stairs/stairs_1_4", 1))
                        .element(element("bastion/hoglin_stable/stairs/stairs_2_0", 1))
                        .element(element("bastion/hoglin_stable/stairs/stairs_2_1", 1))
                        .element(element("bastion/hoglin_stable/stairs/stairs_2_2", 1))
                        .element(element("bastion/hoglin_stable/stairs/stairs_2_3", 1))
                        .element(element("bastion/hoglin_stable/stairs/stairs_2_4", 1))
                        .element(element("bastion/hoglin_stable/stairs/stairs_3_0", 1))
                        .element(element("bastion/hoglin_stable/stairs/stairs_3_1", 1))
                        .element(element("bastion/hoglin_stable/stairs/stairs_3_2", 1))
                        .element(element("bastion/hoglin_stable/stairs/stairs_3_3", 1))
                        .element(element("bastion/hoglin_stable/stairs/stairs_3_4", 1))
                        .build(),
                StructurePool.builder("bastion/hoglin_stable/starting_pieces")
                        .element(element("bastion/hoglin_stable/starting_pieces/starting_stairs_0", 1))
                        .element(element("bastion/hoglin_stable/starting_pieces/starting_stairs_1", 1))
                        .element(element("bastion/hoglin_stable/starting_pieces/starting_stairs_2", 1))
                        .element(element("bastion/hoglin_stable/starting_pieces/starting_stairs_3", 1))
                        .element(element("bastion/hoglin_stable/starting_pieces/starting_stairs_4", 1))
                        .build(),
                StructurePool.builder("bastion/hoglin_stable/wall_bases")
                        .element(element("bastion/hoglin_stable/walls/wall_base", 1))
                        .build(),
                StructurePool.builder("bastion/hoglin_stable/walls")
                        .element(element("bastion/hoglin_stable/walls/side_wall_0", 1))
                        .element(element("bastion/hoglin_stable/walls/side_wall_1", 1))
                        .build(),
                StructurePool.builder("bastion/mobs/hoglin")
                        .element(element("bastion/mobs/hoglin", 2))
                        .element(element("bastion/mobs/empty", 1))
                        .build(),
                StructurePool.builder("bastion/mobs/piglin")
                        .element(element("bastion/mobs/melee_piglin", 1))
                        .element(element("bastion/mobs/sword_piglin", 4))
                        .element(element("bastion/mobs/crossbow_piglin", 4))
                        .element(element("bastion/mobs/empty", 1))
                        .build(),
                StructurePool.builder("bastion/mobs/piglin_melee")
                        .element(element("bastion/mobs/melee_piglin_always", 1))
                        .element(element("bastion/mobs/melee_piglin", 5))
                        .element(element("bastion/mobs/sword_piglin", 1))
                        .build(),
                StructurePool.builder("bastion/starts")
                        .element(element("bastion/units/air_base", 1))
                        .element(element("bastion/hoglin_stable/air_base", 1))
                        .element(element("bastion/treasure/big_air_full", 1))
                        .element(element("bastion/bridge/starting_pieces/entrance_base", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/bases")
                        .element(element("bastion/treasure/bases/lava_basin", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/bases/centers")
                        .element(element("bastion/treasure/bases/centers/center_0", 1))
                        .element(element("bastion/treasure/bases/centers/center_1", 1))
                        .element(element("bastion/treasure/bases/centers/center_2", 1))
                        .element(element("bastion/treasure/bases/centers/center_3", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/brains")
                        .element(element("bastion/treasure/brains/center_brain", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/connectors")
                        .element(element("bastion/treasure/connectors/center_to_wall_middle", 1))
                        .element(element("bastion/treasure/connectors/center_to_wall_top", 1))
                        .element(element("bastion/treasure/connectors/center_to_wall_top_entrance", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/corners/bottom")
                        .element(element("bastion/treasure/corners/bottom/corner_0", 1))
                        .element(element("bastion/treasure/corners/bottom/corner_1", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/corners/edges")
                        .element(element("bastion/treasure/corners/edges/bottom", 1))
                        .element(element("bastion/treasure/corners/edges/middle", 1))
                        .element(element("bastion/treasure/corners/edges/top", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/corners/middle")
                        .element(element("bastion/treasure/corners/middle/corner_0", 1))
                        .element(element("bastion/treasure/corners/middle/corner_1", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/corners/top")
                        .element(element("bastion/treasure/corners/top/corner_0", 1))
                        .element(element("bastion/treasure/corners/top/corner_1", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/entrances")
                        .element(element("bastion/treasure/entrances/entrance_0", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/extensions/houses")
                        .element(element("bastion/treasure/extensions/house_0", 1))
                        .element(element("bastion/treasure/extensions/house_1", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/extensions/large_pool")
                        .element(element("bastion/treasure/extensions/empty", 1))
                        .element(element("bastion/treasure/extensions/empty", 1))
                        .element(element("bastion/treasure/extensions/fire_room", 1))
                        .element(element("bastion/treasure/extensions/large_bridge_0", 1))
                        .element(element("bastion/treasure/extensions/large_bridge_1", 1))
                        .element(element("bastion/treasure/extensions/large_bridge_2", 1))
                        .element(element("bastion/treasure/extensions/large_bridge_3", 1))
                        .element(element("bastion/treasure/extensions/roofed_bridge", 1))
                        .element(element("bastion/treasure/extensions/empty", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/extensions/small_pool")
                        .element(element("bastion/treasure/extensions/empty", 1))
                        .element(element("bastion/treasure/extensions/fire_room", 1))
                        .element(element("bastion/treasure/extensions/empty", 1))
                        .element(element("bastion/treasure/extensions/small_bridge_0", 1))
                        .element(element("bastion/treasure/extensions/small_bridge_1", 1))
                        .element(element("bastion/treasure/extensions/small_bridge_2", 1))
                        .element(element("bastion/treasure/extensions/small_bridge_3", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/ramparts")
                        .element(element("bastion/treasure/ramparts/mid_wall_main", 1))
                        .element(element("bastion/treasure/ramparts/mid_wall_side", 1))
                        .element(element("bastion/treasure/ramparts/bottom_wall_0", 1))
                        .element(element("bastion/treasure/ramparts/top_wall", 1))
                        .element(element("bastion/treasure/ramparts/lava_basin_side", 1))
                        .element(element("bastion/treasure/ramparts/lava_basin_main", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/roofs")
                        .element(element("bastion/treasure/roofs/wall_roof", 1))
                        .element(element("bastion/treasure/roofs/corner_roof", 1))
                        .element(element("bastion/treasure/roofs/center_roof", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/stairs")
                        .element(element("bastion/treasure/stairs/lower_stairs", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/walls")
                        .element(element("bastion/treasure/walls/lava_wall", 1))
                        .element(element("bastion/treasure/walls/entrance_wall", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/walls/bottom")
                        .element(element("bastion/treasure/walls/bottom/wall_0", 1))
                        .element(element("bastion/treasure/walls/bottom/wall_1", 1))
                        .element(element("bastion/treasure/walls/bottom/wall_2", 1))
                        .element(element("bastion/treasure/walls/bottom/wall_3", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/walls/mid")
                        .element(element("bastion/treasure/walls/mid/wall_0", 1))
                        .element(element("bastion/treasure/walls/mid/wall_1", 1))
                        .element(element("bastion/treasure/walls/mid/wall_2", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/walls/outer")
                        .element(element("bastion/treasure/walls/outer/top_corner", 1))
                        .element(element("bastion/treasure/walls/outer/mid_corner", 1))
                        .element(element("bastion/treasure/walls/outer/bottom_corner", 1))
                        .element(element("bastion/treasure/walls/outer/outer_wall", 1))
                        .element(element("bastion/treasure/walls/outer/medium_outer_wall", 1))
                        .element(element("bastion/treasure/walls/outer/tall_outer_wall", 1))
                        .build(),
                StructurePool.builder("bastion/treasure/walls/top")
                        .element(element("bastion/treasure/walls/top/main_entrance", 1))
                        .element(element("bastion/treasure/walls/top/wall_0", 1))
                        .element(element("bastion/treasure/walls/top/wall_1", 1))
                        .build(),
                StructurePool.builder("bastion/units/center_pieces")
                        .element(element("bastion/units/center_pieces/center_0", 1))
                        .element(element("bastion/units/center_pieces/center_1", 1))
                        .element(element("bastion/units/center_pieces/center_2", 1))
                        .build(),
                StructurePool.builder("bastion/units/edge_wall_units")
                        .element(element("bastion/units/wall_units/edge_0_large", 1))
                        .build(),
                StructurePool.builder("bastion/units/edges")
                        .element(element("bastion/units/edges/edge_0", 1))
                        .build(),
                StructurePool.builder("bastion/units/fillers/stage_0")
                        .element(element("bastion/units/fillers/stage_0", 1))
                        .build(),
                StructurePool.builder("bastion/units/large_ramparts")
                        .element(element("bastion/units/ramparts/ramparts_0", 1))
                        .build(),
                StructurePool.builder("bastion/units/pathways")
                        .element(element("bastion/units/pathways/pathway_0", 1))
                        .element(element("bastion/units/pathways/pathway_wall_0", 1))
                        .build(),
                StructurePool.builder("bastion/units/rampart_plates")
                        .element(element("bastion/units/rampart_plates/plate_0", 1))
                        .build(),
                StructurePool.builder("bastion/units/ramparts")
                        .element(element("bastion/units/ramparts/ramparts_0", 1))
                        .element(element("bastion/units/ramparts/ramparts_1", 1))
                        .element(element("bastion/units/ramparts/ramparts_2", 1))
                        .build(),
                StructurePool.builder("bastion/units/stages/rot/stage_1")
                        .element(element("bastion/units/stages/rot/stage_1_0", 1))
                        .build(),
                StructurePool.builder("bastion/units/stages/stage_0")
                        .element(element("bastion/units/stages/stage_0_0", 1))
                        .element(element("bastion/units/stages/stage_0_1", 1))
                        .element(element("bastion/units/stages/stage_0_2", 1))
                        .element(element("bastion/units/stages/stage_0_3", 1))
                        .build(),
                StructurePool.builder("bastion/units/stages/stage_1")
                        .element(element("bastion/units/stages/stage_1_0", 1))
                        .element(element("bastion/units/stages/stage_1_1", 1))
                        .element(element("bastion/units/stages/stage_1_2", 1))
                        .element(element("bastion/units/stages/stage_1_3", 1))
                        .build(),
                StructurePool.builder("bastion/units/stages/stage_2")
                        .element(element("bastion/units/stages/stage_2_0", 1))
                        .element(element("bastion/units/stages/stage_2_1", 1))
                        .build(),
                StructurePool.builder("bastion/units/stages/stage_3")
                        .element(element("bastion/units/stages/stage_3_0", 1))
                        .element(element("bastion/units/stages/stage_3_1", 1))
                        .element(element("bastion/units/stages/stage_3_2", 1))
                        .element(element("bastion/units/stages/stage_3_3", 1))
                        .build(),
                StructurePool.builder("bastion/units/wall_units")
                        .element(element("bastion/units/wall_units/unit_0", 1))
                        .build(),
                StructurePool.builder("bastion/units/walls/wall_bases")
                        .element(element("bastion/units/walls/wall_base", 1))
                        .element(element("bastion/units/walls/connected_wall", 1))
                        .build(),
                StructurePool.builder("bastion/empty").element("empty", 1).build());
    }
}
