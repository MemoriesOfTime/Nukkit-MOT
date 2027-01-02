package cn.nukkit.level.generator.structure;

import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.entity.Entity;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemPotion;
import cn.nukkit.item.ItemSkull;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.loot.EndCityChest;
import cn.nukkit.level.generator.math.BoundingBox;
import cn.nukkit.level.generator.structure.data.JigsawTemplate;
import cn.nukkit.level.generator.structure.data.JigsawTemplatePlacement;
import cn.nukkit.level.generator.structure.data.JigsawTemplates;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.Task;
import cn.nukkit.utils.DyeColor;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 末地城：按深度递归拼接 base/second/third_floor、tower、fat_tower、bridge 与 ship 段，
 * 再把 {@code structures.nbt} 里的 {@code end_city/*} 模板逐段写入世界。
 * <p>
 * End city: recursively assembles base/second/third floor, tower, fat tower, bridge and ship
 * sections by generation depth, then writes the {@code end_city/*} templates from
 * {@code structures.nbt} piece by piece.
 * <p>
 * Adapted from PowerNukkitX
 * (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>) EndCityPieces.
 */
public final class EndCityPieces {

    public static final String TEMPLATE_PREFIX = "end_city/";

    private static final int MAX_GEN_DEPTH = 8;
    /**
     * 桥接点：{Rotation 增量, x, y, z}，与参考实现的 TOWER_BRIDGES / FAT_TOWER_BRIDGES 一致。
     * <p>
     * Bridge anchors: {rotation delta, x, y, z}, matching the reference TOWER/FAT_TOWER_BRIDGES.
     */
    private static final int[][] TOWER_BRIDGES = {{0, 1, -1, 0}, {1, 6, -1, 1}, {3, 0, -1, 5}, {2, 5, -1, 6}};
    private static final int[][] FAT_TOWER_BRIDGES = {{0, 4, -1, 0}, {1, 12, -1, 4}, {3, 0, -1, 8}, {2, 8, -1, 12}};
    /**
     * 船模板里的鞘翅标记格（原版 "Elytra" data marker）；容器不含 marker 名，只有 structure_block 方块。
     * <p>
     * The elytra marker cell inside the ship template (vanilla "Elytra" data marker); the container keeps
     * no marker names, only {@code structure_block} blocks.
     */
    private static final int SHIP_ELYTRA_X = 6;
    private static final int SHIP_ELYTRA_Y = 5;
    private static final int SHIP_ELYTRA_Z = 7;
    /**
     * 物品展示框朝南时的元数据，按顺时针旋转 0..3 次排列（南/西/北/东）。
     * <p>
     * Item frame metadata for a south-facing frame, ordered by clockwise quarter turns 0..3
     * (south, west, north, east).
     */
    private static final int[] ITEM_FRAME_FACING = {2, 1, 3, 0};

    private EndCityPieces() {
    }

    /**
     * 生成分段列表；同一原点、旋转与随机源总是得到同一组分段。
     * <p>
     * Generates the section list; the same origin, rotation and random source always yield the
     * same pieces.
     */
    public static List<Piece> generate(BlockVector3 origin, int rotation, NukkitRandom random) {
        Context context = new Context();
        List<Piece> pieces = new ArrayList<>();
        Piece lastPiece = add(pieces, new Piece(new Section("base_floor", rotation, true), origin));
        lastPiece = add(pieces, addPiece(lastPiece, new Section("second_floor_1", rotation, false),
                new BlockVector3(-1, 0, -1)));
        lastPiece = add(pieces, addPiece(lastPiece, new Section("third_floor_1", rotation, false),
                new BlockVector3(-1, 4, -1)));
        lastPiece = add(pieces, addPiece(lastPiece, new Section("third_roof", rotation, true),
                new BlockVector3(-1, 8, -1)));
        recursiveChildren(context, TOWER_GENERATOR, 1, lastPiece, null, pieces, random);
        return pieces;
    }

    /**
     * 放置分段：完整覆盖段走 {@link JigsawTemplates#place}，非覆盖段只写非空气方块
     * （对应原版 STRUCTURE_AND_AIR 处理器，否则会把先前段的墙体挖空）。
     * <p>
     * Places the pieces: overwriting pieces use {@link JigsawTemplates#place}, while
     * non-overwriting pieces write only non-air cells (vanilla's STRUCTURE_AND_AIR processor);
     * writing their air would carve holes into earlier sections.
     * <p>
     * 放置时坐标与旧版方块 meta 一起旋转，楼梯/箱子等朝向随结构件转动。
     * <p>
     * Placement rotates coordinates and legacy metadata together, so stairs, chests and other
     * directional states follow the piece rotation.
     */
    public static Result place(ChunkManager level, List<Piece> pieces) {
        ResultBuilder result = new ResultBuilder();
        for (Piece piece : pieces) {
            if (piece.overwrite()) {
                JigsawTemplates.place(TEMPLATE_PREFIX + piece.templateName(), level,
                        piece.x(), piece.y(), piece.z(), piece.rotation(), 0);
            } else {
                // 非覆盖段只写非空气格（原版 STRUCTURE_AND_AIR），不挂模板方块实体
                // Non-overwriting sections write non-air cells only (vanilla STRUCTURE_AND_AIR)
                JigsawTemplatePlacement.write(piece.template(), level,
                        piece.x(), piece.y(), piece.z(), piece.rotation(), 0, 100f,
                        true, false, null, null, null);
            }
            collectMarkers(level, piece, result);
        }
        return result.build();
    }

    /**
     * 末地城跨区块，必须等区块加载后在主线程补齐方块实体与潜影贝。
     * <p>
     * End cities span chunks, so create block entities and shulkers on the main thread once the chunks are loaded.
     */
    public static void schedulePostProcess(Level level, Result result, NukkitRandom random) {
        for (BlockVector3 pos : result.chests()) {
            ListTag<CompoundTag> items = new ListTag<>("Items");
            EndCityChest.get().createTreasure(items, random);
            BlockActorSpawnTask.place(level, positionTag(BlockEntity.CHEST, pos).putList(items), 2);
        }
        for (BlockVector3 pos : result.banners()) {
            BlockActorSpawnTask.place(level, positionTag(BlockEntity.BANNER, pos)
                    .putInt("Base", DyeColor.MAGENTA.getDyeData() & 0x0f)
                    .putByte("color", DyeColor.MAGENTA.getWoolData()), 2);
        }
        for (BlockVector3 pos : result.itemFrames()) {
            BlockActorSpawnTask.place(level, positionTag(BlockEntity.ITEM_FRAME, pos)
                    .putCompound("Item", NBTIO.putItemHelper(Item.get(Item.ELYTRA)))
                    .putByte("ItemRotation", 0)
                    .putFloat("ItemDropChance", 1.0f), 2);
        }
        for (BlockVector3 pos : result.brewingStands()) {
            ListTag<CompoundTag> items = new ListTag<>("Items");
            items.add(NBTIO.putItemHelper(new ItemPotion(ItemPotion.INSTANT_HEALTH_II), 0));
            items.add(NBTIO.putItemHelper(new ItemPotion(ItemPotion.INSTANT_HEALTH_II), 2));
            BlockActorSpawnTask.place(level, positionTag(BlockEntity.BREWING_STAND, pos).putList(items), 2);
        }
        // 船模板缺少 Skull 实体，部分客户端只收到方块时不会渲染龙头。
        // The ship template lacks the Skull entity that some clients require to render the head.
        for (BlockVector3 pos : result.dragonHeads) {
            BlockActorSpawnTask.place(level, positionTag(BlockEntity.SKULL, pos)
                    .putByte("SkullType", ItemSkull.DRAGON_HEAD), 2);
        }
        if (!result.shulkerMarkers().isEmpty()) {
            Server.getInstance().getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE,
                    new ShulkerSpawnTask(level, result.shulkerMarkers()), 2);
        }
    }

    private static CompoundTag positionTag(String id, BlockVector3 pos) {
        return new CompoundTag().putString("id", id).putInt("x", pos.x).putInt("y", pos.y).putInt("z", pos.z);
    }

    /**
     * 收集并处理段内标记：箱子、旗帜、酿造台、龙头立即记录；结构方块按下方是否为箱子、是否为船鞘翅格
     * 分成箱标、鞘翅与潜影贝，并清除标记方块（原版同样不放置 structure block）。
     * <p>
     * Collects and handles in-piece markers: chests, banners, brewing stands and dragon heads are recorded as-is;
     * structure blocks become chest / elytra / shulker markers (by the cell below and the ship's
     * elytra cell) while the marker block itself is never written, as vanilla never places it.
     */
    private static void collectMarkers(ChunkManager level, Piece piece, ResultBuilder result) {
        JigsawTemplate template = piece.template();
        int sizeY = template.getSizeY();
        int sizeZ = template.getSizeZ();
        int plane = sizeY * sizeZ;
        int volume = template.getSizeX() * plane;
        for (int index = 0; index < volume; index++) {
            int paletteIndex = template.getBlockIndex(0, index);
            if (paletteIndex < 0) {
                continue;
            }
            int legacyId = template.getLegacyId(paletteIndex);
            int id = legacyId >> Block.DATA_BITS;
            if (!isMarker(id)) {
                continue;
            }
            int x = index / plane;
            int y = index % plane / sizeZ;
            int z = index % sizeZ;
            BlockVector3 offset = rotate(x, y, z, template.getSizeX(), sizeZ, piece.rotation());
            BlockVector3 world = new BlockVector3(piece.x() + offset.x, piece.y() + offset.y, piece.z() + offset.z);
            if (!isWritable(level, world)) {
                continue;
            }
            switch (id) {
                case BlockID.CHEST -> result.chests.add(world);
                case BlockID.WALL_BANNER, BlockID.STANDING_BANNER -> result.banners.add(world);
                case BlockID.BREWING_STAND_BLOCK -> result.brewingStands.add(world);
                case BlockID.DRAGON_HEAD -> result.dragonHeads.add(world);
                case BlockID.STRUCTURE_BLOCK -> handleStructureBlock(level, piece,
                        new TemplateCell(x, y, z, world), result);
                default -> {
                }
            }
        }
    }

    private static boolean isMarker(int id) {
        return id == BlockID.CHEST || id == BlockID.WALL_BANNER || id == BlockID.STANDING_BANNER
                || id == BlockID.BREWING_STAND_BLOCK || id == BlockID.DRAGON_HEAD || id == BlockID.STRUCTURE_BLOCK;
    }

    private static void handleStructureBlock(ChunkManager level, Piece piece, TemplateCell cell, ResultBuilder result) {
        // 标记格本身不放置：放置路径跳过 structure_block，这里只读取下方的箱子或记录实体位置
        // The marker cell itself is never placed: placement skips structure_block, and this only
        // reads the chest below or records an entity position
        if (isChestMarker(piece.template(), cell.x(), cell.y(), cell.z())) {
            return;
        }
        if (piece.templateName().equals("ship") && cell.x() == SHIP_ELYTRA_X && cell.y() == SHIP_ELYTRA_Y
                && cell.z() == SHIP_ELYTRA_Z) {
            level.setBlockAt(cell.world().x, cell.world().y, cell.world().z,
                    BlockID.ITEM_FRAME_BLOCK, ITEM_FRAME_FACING[piece.rotation()]);
            result.itemFrames.add(cell.world());
            return;
        }
        result.shulkerMarkers.add(cell.world());
    }

    private static boolean isChestMarker(JigsawTemplate template, int x, int y, int z) {
        if (y == 0) {
            return false;
        }
        int below = template.getBlockIndex(0, template.index(x, y - 1, z));
        return below >= 0 && (template.getLegacyId(below) >> Block.DATA_BITS) == BlockID.CHEST;
    }

    /**
     * 目标格必须落在世界高度内且所在区块已加载；population 的 3×3 窗口外不记录标记。
     * <p>
     * The target cell must be inside the world height and its chunk loaded; markers outside the
     * population window are not recorded.
     */
    private static boolean isWritable(ChunkManager level, BlockVector3 pos) {
        return pos.y >= level.getMinBlockY() && pos.y <= level.getMaxBlockY()
                && level.getChunk(pos.x >> 4, pos.z >> 4) != null;
    }

    private static Piece addPiece(Piece parent, Section section, BlockVector3 offset) {
        BlockVector3 parentOffset = rotate(offset.x, offset.y, offset.z,
                parent.sizeX(), parent.sizeZ(), parent.rotation());
        Piece child = new Piece(section, new BlockVector3(parent.x(), parent.y(), parent.z()));
        BlockVector3 childOrigin = rotate(0, 0, 0, child.sizeX(), child.sizeZ(), child.rotation());
        int x = parent.x() + parentOffset.x - childOrigin.x;
        int y = parent.y() + parentOffset.y - childOrigin.y;
        int z = parent.z() + parentOffset.z - childOrigin.z;
        child.move(x - child.x(), y - child.y(), z - child.z());
        return child;
    }

    private static Piece add(List<Piece> pieces, Piece piece) {
        pieces.add(piece);
        return piece;
    }

    private static boolean recursiveChildren(Context context, SectionGenerator generator, int genDepth, Piece parent,
                                             BlockVector3 offset, List<Piece> pieces, NukkitRandom random) {
        if (genDepth > MAX_GEN_DEPTH) {
            return false;
        }
        List<Piece> children = new ArrayList<>();
        if (!generator.generate(context, genDepth, parent, offset, children, random)) {
            return false;
        }
        int childTag = random.nextInt();
        for (Piece child : children) {
            child.setGenDepth(childTag);
            Piece collision = findCollisionPiece(pieces, child.boundingBox());
            if (collision != null && collision.genDepth() != parent.genDepth()) {
                return false;
            }
        }
        pieces.addAll(children);
        return true;
    }

    private static Piece findCollisionPiece(List<Piece> pieces, BoundingBox boundingBox) {
        for (Piece piece : pieces) {
            if (piece.boundingBox().intersects(boundingBox)) {
                return piece;
            }
        }
        return null;
    }

    /**
     * 模板本地坐标 → 世界轴偏移；与 {@code JigsawTemplatePlacement} 的镜像 0 变换一致。
     * <p>
     * Template-local coordinates to world-axis offset; identical to {@code JigsawTemplatePlacement}
     * with mirror 0.
     */
    private static BlockVector3 rotate(int x, int y, int z, int sizeX, int sizeZ, int rotation) {
        long offset = StructureRotation.transform(x, z, sizeX, sizeZ, rotation, 0);
        return new BlockVector3((int) (offset >> 32), y, (int) offset);
    }

    /**
     * 一个模板段：模板名、旋转与是否覆盖已有方块（false 只写非空气格）。
     * <p>
     * One template section: template name, rotation and whether it overwrites existing blocks
     * (false writes non-air cells only).
     */
    public record Section(String templateName, int rotation, boolean overwrite) {
        public Section {
            rotation &= 3;
        }
    }

    /**
     * 模板内的一格：模板本地坐标与其世界坐标。
     * <p>
     * One template cell: template-local coordinates and its world position.
     */
    private record TemplateCell(int x, int y, int z, BlockVector3 world) {
    }

    /**
     * 一次生成共享的可变状态（当前实现只有船是否已生成），避免参考实现里的静态字段跨线程串扰。
     * <p>
     * Mutable state shared by one generation (currently only whether the ship was created), so the
     * reference implementation's static field cannot leak across population threads.
     */
    private static final class Context {
        private boolean shipCreated;
    }

    /**
     * 一个已定位的分段：模板、旋转后的包围盒原点与生成深度。
     * <p>
     * A positioned section: template, rotated-footprint origin and generation depth.
     */
    public static final class Piece {
        private final Section section;
        private final JigsawTemplate template;
        private final BoundingBox boundingBox;
        private int x;
        private int y;
        private int z;
        private int genDepth;

        public Piece(Section section, BlockVector3 origin) {
            this.section = section;
            this.template = JigsawTemplates.require(TEMPLATE_PREFIX + section.templateName());
            this.x = origin.x;
            this.y = origin.y;
            this.z = origin.z;
            this.boundingBox = new BoundingBox(origin.x, origin.y, origin.z,
                    origin.x + this.template.getRotatedSizeX(section.rotation()) - 1,
                    origin.y + this.template.getSizeY() - 1,
                    origin.z + this.template.getRotatedSizeZ(section.rotation()) - 1);
        }

        public String templateName() {
            return section.templateName();
        }

        public JigsawTemplate template() {
            return template;
        }

        public int rotation() {
            return section.rotation();
        }

        public boolean overwrite() {
            return section.overwrite();
        }

        public int sizeX() {
            return template.getSizeX();
        }

        public int sizeZ() {
            return template.getSizeZ();
        }

        public int x() {
            return x;
        }

        public int y() {
            return y;
        }

        public int z() {
            return z;
        }

        public BoundingBox boundingBox() {
            return boundingBox;
        }

        public int genDepth() {
            return genDepth;
        }

        public void setGenDepth(int genDepth) {
            this.genDepth = genDepth;
        }

        public void move(int dx, int dy, int dz) {
            this.x += dx;
            this.y += dy;
            this.z += dz;
            this.boundingBox.move(dx, dy, dz);
        }
    }

    /**
     * 放置结果：需要主线程补数据的方块坐标与待生成实体坐标。
     * <p>
     * Placement result: block positions that need main-thread data and entity positions to spawn.
     */
    public static final class Result {
        private final List<BlockVector3> chests;
        private final List<BlockVector3> banners;
        private final List<BlockVector3> itemFrames;
        private final List<BlockVector3> brewingStands;
        private final List<BlockVector3> dragonHeads;
        private final List<BlockVector3> shulkerMarkers;

        private Result(ResultBuilder builder) {
            this.chests = List.copyOf(builder.chests);
            this.banners = List.copyOf(builder.banners);
            this.itemFrames = List.copyOf(builder.itemFrames);
            this.brewingStands = List.copyOf(builder.brewingStands);
            this.dragonHeads = List.copyOf(builder.dragonHeads);
            this.shulkerMarkers = List.copyOf(builder.shulkerMarkers);
        }

        public List<BlockVector3> chests() {
            return chests;
        }

        public List<BlockVector3> banners() {
            return banners;
        }

        public List<BlockVector3> itemFrames() {
            return itemFrames;
        }

        public List<BlockVector3> brewingStands() {
            return brewingStands;
        }

        public List<BlockVector3> shulkerMarkers() {
            return shulkerMarkers;
        }
    }

    private static final class ResultBuilder {
        private final Set<BlockVector3> chests = new LinkedHashSet<>();
        private final Set<BlockVector3> banners = new LinkedHashSet<>();
        private final Set<BlockVector3> itemFrames = new LinkedHashSet<>();
        private final Set<BlockVector3> brewingStands = new LinkedHashSet<>();
        private final Set<BlockVector3> dragonHeads = new LinkedHashSet<>();
        private final Set<BlockVector3> shulkerMarkers = new LinkedHashSet<>();

        private Result build() {
            return new Result(this);
        }
    }

    private interface SectionGenerator {
        boolean generate(Context context, int genDepth, Piece parent, BlockVector3 offset, List<Piece> pieces,
                         NukkitRandom random);
    }

    /**
     * 在主线程生成潜影贝；标记点所在区块不可用时跳过（区块可能已被卸载）。
     * <p>
     * Spawns the shulkers on the main thread; markers whose chunk is unavailable are skipped.
     */
    private static final class ShulkerSpawnTask extends Task {
        private final Level level;
        private final List<BlockVector3> positions;

        private ShulkerSpawnTask(Level level, List<BlockVector3> positions) {
            this.level = level;
            this.positions = positions;
        }

        @Override
        public void onRun(int currentTick) {
            for (BlockVector3 pos : this.positions) {
                FullChunk chunk = this.level.getChunk(pos.x >> 4, pos.z >> 4);
                if (chunk == null) {
                    continue;
                }
                Entity shulker = Entity.createEntity("Shulker", chunk,
                        Entity.getDefaultNBT(new Vector3(pos.x + 0.5, pos.y, pos.z + 0.5)));
                if (shulker != null) {
                    shulker.spawnToAll();
                }
            }
        }
    }

    private static final SectionGenerator HOUSE_TOWER_GENERATOR = new SectionGenerator() {
        @Override
        public boolean generate(Context context, int genDepth, Piece parent, BlockVector3 offset, List<Piece> pieces,
                                NukkitRandom random) {
            if (genDepth > MAX_GEN_DEPTH) {
                return false;
            }
            int rotation = parent.rotation();
            Piece lastPiece = add(pieces, addPiece(parent, new Section("base_floor", rotation, true), offset));
            int floors = random.nextBoundedInt(3);
            if (floors == 0) {
                add(pieces, addPiece(lastPiece, new Section("base_roof", rotation, true), new BlockVector3(-1, 4, -1)));
            } else if (floors == 1) {
                lastPiece = add(pieces, addPiece(lastPiece, new Section("second_floor_2", rotation, false),
                        new BlockVector3(-1, 0, -1)));
                lastPiece = add(pieces, addPiece(lastPiece, new Section("second_roof", rotation, false),
                        new BlockVector3(-1, 8, -1)));
                recursiveChildren(context, TOWER_GENERATOR, genDepth + 1, lastPiece, null, pieces, random);
            } else {
                lastPiece = add(pieces, addPiece(lastPiece, new Section("second_floor_2", rotation, false),
                        new BlockVector3(-1, 0, -1)));
                lastPiece = add(pieces, addPiece(lastPiece, new Section("third_floor_2", rotation, false),
                        new BlockVector3(-1, 4, -1)));
                lastPiece = add(pieces, addPiece(lastPiece, new Section("third_roof", rotation, true),
                        new BlockVector3(-1, 8, -1)));
                recursiveChildren(context, TOWER_GENERATOR, genDepth + 1, lastPiece, null, pieces, random);
            }
            return true;
        }
    };

    private static final SectionGenerator TOWER_GENERATOR = new SectionGenerator() {
        @Override
        public boolean generate(Context context, int genDepth, Piece parent, BlockVector3 offset, List<Piece> pieces,
                                NukkitRandom random) {
            int rotation = parent.rotation();
            Piece lastPiece = add(pieces, addPiece(parent, new Section("tower_base", rotation, true),
                    new BlockVector3(3 + random.nextBoundedInt(2), -3, 3 + random.nextBoundedInt(2))));
            lastPiece = add(pieces, addPiece(lastPiece, new Section("tower_piece", rotation, true),
                    new BlockVector3(0, 7, 0)));
            Piece bridgePiece = random.nextBoundedInt(3) == 0 ? lastPiece : null;
            int towerHeight = 1 + random.nextBoundedInt(3);
            for (int i = 0; i < towerHeight; i++) {
                lastPiece = add(pieces, addPiece(lastPiece, new Section("tower_piece", rotation, true),
                        new BlockVector3(0, 4, 0)));
                if (i < towerHeight - 1 && random.nextBoolean()) {
                    bridgePiece = lastPiece;
                }
            }
            if (bridgePiece != null) {
                for (int[] bridge : TOWER_BRIDGES) {
                    if (random.nextBoolean()) {
                        Piece bridgeStart = add(pieces, addPiece(bridgePiece,
                                new Section("bridge_end", rotation + bridge[0], true),
                                new BlockVector3(bridge[1], bridge[2], bridge[3])));
                        recursiveChildren(context, TOWER_BRIDGE_GENERATOR, genDepth + 1, bridgeStart, null, pieces, random);
                    }
                }
                add(pieces, addPiece(lastPiece, new Section("tower_top", rotation, true), new BlockVector3(-1, 4, -1)));
            } else if (genDepth != 7) {
                return recursiveChildren(context, FAT_TOWER_GENERATOR, genDepth + 1, lastPiece, null, pieces, random);
            } else {
                add(pieces, addPiece(lastPiece, new Section("tower_top", rotation, true), new BlockVector3(-1, 4, -1)));
            }
            return true;
        }
    };

    private static final SectionGenerator TOWER_BRIDGE_GENERATOR = new SectionGenerator() {
        @Override
        public boolean generate(Context context, int genDepth, Piece parent, BlockVector3 offset, List<Piece> pieces,
                                NukkitRandom random) {
            int rotation = parent.rotation();
            int bridgeLength = random.nextBoundedInt(4) + 1;
            Piece lastPiece = add(pieces, addPiece(parent, new Section("bridge_piece", rotation, true),
                    new BlockVector3(0, 0, -4)));
            lastPiece.setGenDepth(-1);
            int nextY = 0;
            for (int i = 0; i < bridgeLength; i++) {
                if (random.nextBoolean()) {
                    lastPiece = add(pieces, addPiece(lastPiece, new Section("bridge_piece", rotation, true),
                            new BlockVector3(0, nextY, -4)));
                    nextY = 0;
                } else {
                    boolean steep = random.nextBoolean();
                    String stairs = steep ? "bridge_steep_stairs" : "bridge_gentle_stairs";
                    lastPiece = add(pieces, addPiece(lastPiece, new Section(stairs, rotation, true),
                            new BlockVector3(0, nextY, steep ? -4 : -8)));
                    nextY = 4;
                }
            }
            if (!context.shipCreated && random.nextBoundedInt(10 - genDepth) == 0) {
                add(pieces, addPiece(lastPiece, new Section("ship", rotation, true),
                        new BlockVector3(-8 + random.nextBoundedInt(8), nextY, -70 + random.nextBoundedInt(10))));
                context.shipCreated = true;
            } else if (!recursiveChildren(context, HOUSE_TOWER_GENERATOR, genDepth + 1, lastPiece,
                    new BlockVector3(-3, nextY + 1, -11), pieces, random)) {
                return false;
            }
            lastPiece = add(pieces, addPiece(lastPiece, new Section("bridge_end", rotation + 2, true),
                    new BlockVector3(4, nextY, 0)));
            lastPiece.setGenDepth(-1);
            return true;
        }
    };

    private static final SectionGenerator FAT_TOWER_GENERATOR = new SectionGenerator() {
        @Override
        public boolean generate(Context context, int genDepth, Piece parent, BlockVector3 offset, List<Piece> pieces,
                                NukkitRandom random) {
            int rotation = parent.rotation();
            Piece lastPiece = add(pieces, addPiece(parent, new Section("fat_tower_base", rotation, true),
                    new BlockVector3(-3, 4, -3)));
            lastPiece = add(pieces, addPiece(lastPiece, new Section("fat_tower_middle", rotation, true),
                    new BlockVector3(0, 4, 0)));
            for (int i = 0; i < 2 && random.nextBoundedInt(3) != 0; i++) {
                lastPiece = add(pieces, addPiece(lastPiece, new Section("fat_tower_middle", rotation, true),
                        new BlockVector3(0, 8, 0)));
                for (int[] bridge : FAT_TOWER_BRIDGES) {
                    if (random.nextBoolean()) {
                        Piece bridgeStart = add(pieces, addPiece(lastPiece,
                                new Section("bridge_end", rotation + bridge[0], true),
                                new BlockVector3(bridge[1], bridge[2], bridge[3])));
                        recursiveChildren(context, TOWER_BRIDGE_GENERATOR, genDepth + 1, bridgeStart, null, pieces, random);
                    }
                }
            }
            add(pieces, addPiece(lastPiece, new Section("fat_tower_top", rotation, true), new BlockVector3(-2, 8, -2)));
            return true;
        }
    };
}
