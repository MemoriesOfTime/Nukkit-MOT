package cn.nukkit.level.generator.structure;

import cn.nukkit.block.BlockID;
import cn.nukkit.entity.mob.EntityEvoker;
import cn.nukkit.entity.mob.EntityVindicator;
import cn.nukkit.entity.passive.EntityAllay;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.level.generator.math.BoundingBox;
import cn.nukkit.level.generator.structure.data.JigsawTemplate;
import cn.nukkit.level.generator.structure.data.JigsawTemplates;
import cn.nukkit.level.generator.structure.data.MansionMarkers;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.tag.CompoundTag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 「林地府邸」的布局：三层 11×11 房间网格 + 外圈走廊，按格子选取原版模板件并逐块摆放。
 * <p>
 * Woodland mansion layout: a three-floor 11x11 room grid plus outer walls; each grid cell picks a
 * vanilla template piece, which is then placed block by block.
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>)
 * WoodlandMansionPieces. 与参考实现一致，府邸整体不做旋转（rotation = 0）；房间件仍按原版布局旋转，
 * 但模板 API 只旋转坐标，镜像件的方块朝向无法镜像，见 {@link MansionPiece}。
 * <p>
 * Like the reference, the mansion as a whole is not rotated (rotation = 0). Room pieces are rotated
 * by the layout, but the template API only rotates coordinates; mirrored pieces keep their canonical
 * block facing, see {@link MansionPiece}.
 */
public final class WoodlandMansionPieces {

    private static final String TEMPLATE_PREFIX = "woodland_mansion/";

    private static final String CHEST = "minecraft:chest";
    private static final String TRAPPED_CHEST = "minecraft:trapped_chest";
    private static final String MOB_SPAWNER = "minecraft:mob_spawner";
    private static final String STRUCTURE_BLOCK = "minecraft:structure_block";

    private static final int MIRROR_NONE = 0;
    private static final int MIRROR_X = 1;
    private static final int MIRROR_Z = 2;

    private WoodlandMansionPieces() {
    }

    /**
     * 生成整套府邸结构件；{@code origin} 是入口所在区块中心（入口模板由此向西 9 格）。
     * <p>
     * Generates every mansion piece; {@code origin} is the candidate chunk centre and the entrance
     * template is offset nine blocks west of it.
     */
    public static List<MansionPiece> generate(BlockVector3 origin, int rotation, NukkitRandom random) {
        List<MansionPiece> pieces = new ArrayList<>();
        MansionGrid grid = new MansionGrid(random);
        new MansionPiecePlacer(random).createMansion(origin, rotation, pieces, grid);
        return pieces;
    }

    /**
     * 单个模板件：已解析模板 + 模板原点 + 旋转/镜像，包围盒按旋转后的占地计算。
     * <p>
     * One placed template: parsed template, template origin, rotation/mirror and the rotated footprint
     * bounding box.
     */
    public static final class MansionPiece extends StructurePiece {

        private final String templateName;
        private final BlockVector3 origin;
        private final int rotation;
        private final int mirror;
        private final List<SpecialCell> specialCells;

        /**
         * {@code position} 是布局使用的模板本地原点（未旋转），构造时换算为旋转/镜像后的最小角。
         * <p>
         * {@code position} is the layout's template-local origin (unrotated); the constructor converts
         * it into the rotated/mirrored minimum corner.
         */
        public MansionPiece(String templateName, BlockVector3 position, int rotation) {
            this(templateName, position, rotation, MIRROR_NONE);
        }

        private MansionPiece(String templateName, BlockVector3 position, int rotation, int mirror) {
            super(0);
            JigsawTemplate template = JigsawTemplates.require(TEMPLATE_PREFIX + templateName);
            this.templateName = templateName;
            this.rotation = rotation & 3;
            this.mirror = mirror & 3;
            this.origin = rotatedOrigin(position, this.rotation, this.mirror,
                    template.getSizeX(), template.getSizeZ());
            this.boundingBox = new BoundingBox(
                    this.origin.x,
                    this.origin.y,
                    this.origin.z,
                    this.origin.x + template.getRotatedSizeX(this.rotation) - 1,
                    this.origin.y + template.getSizeY() - 1,
                    this.origin.z + template.getRotatedSizeZ(this.rotation) - 1);
            this.specialCells = findSpecialCells(template, this.origin, this.rotation, this.mirror);
        }

        /**
         * 只写当前区块内的格子：模板可能横跨多区块，其余区块由各自的 postProcess 负责，
         * 因此这里用裁剪访问器把越界写入丢弃，避免改动正在并发生成的邻块。
         * <p>
         * Writes only the cells inside the current chunk; the other chunks are handled by their own
         * postProcess call, so a clipping accessor drops out-of-chunk writes instead of touching
         * chunks that other tasks may be generating concurrently.
         */
        @Override
        public boolean postProcess(ChunkManager level, NukkitRandom random, BoundingBox boundingBox, int chunkX, int chunkZ) {
            if (!this.boundingBox.intersects(boundingBox)) {
                return true;
            }
            JigsawTemplates.place(TEMPLATE_PREFIX + this.templateName,
                    new ClippedChunkManager(level, boundingBox),
                    this.origin.x, this.origin.y, this.origin.z, this.rotation, this.mirror);
            return true;
        }

        @Override
        public String getType() {
            return this.templateName;
        }

        public String getTemplateName() {
            return this.templateName;
        }

        /**
         * 模板里需要后处理的格子（箱子、刷怪笼、数据标记）；坐标已按旋转/镜像换算到世界坐标。
         * <p>
         * Cells that need post-processing (chests, spawners, data markers), already transformed to
         * world coordinates.
         */
        public List<SpecialCell> getSpecialCells() {
            return this.specialCells;
        }

        /**
         * 按数据标记的类别生成刷怪点：Mage→卫道士、Warrior→掠夺者、Group of Allays→1–3 只悦灵。
         * <p>
         * Builds spawn points from the data marker kind: Mage → evoker, Warrior → vindicator and
         * Group of Allays → 1-3 allays.
         */
        public List<MobSpawn> planMobSpawns(NukkitRandom random) {
            List<MobSpawn> spawns = new ArrayList<>();
            for (SpecialCell cell : this.specialCells) {
                if (cell.kind() != SpecialKind.MARKER) {
                    continue;
                }
                switch (cell.metadata()) {
                    case "Mage" -> spawns.add(new MobSpawn(EntityEvoker.NETWORK_ID, cell.position()));
                    case "Warrior" -> spawns.add(new MobSpawn(EntityVindicator.NETWORK_ID, cell.position()));
                    case "Group of Allays" -> {
                        int count = 1 + random.nextBoundedInt(3);
                        for (int i = 0; i < count; i++) {
                            spawns.add(new MobSpawn(EntityAllay.NETWORK_ID, cell.position()));
                        }
                    }
                    default -> {
                    }
                }
            }
            return spawns;
        }
    }

    /**
     * 后处理格子的种类。
     * <p>
     * Kind of a post-processed cell.
     */
    public enum SpecialKind {
        CHEST,
        SPAWNER,
        MARKER
    }

    /**
     * 一个后处理格：种类、世界坐标、数据标记名（模板自带箱子为 {@code null}）与箱子朝向 meta。
     * <p>
     * One post-process cell: kind, world position, data-marker name ({@code null} for a template's own
     * chest block) and the chest facing metadata.
     */
    public record SpecialCell(SpecialKind kind, BlockVector3 position, String metadata, int meta) {
    }

    public record MobSpawn(int networkId, BlockVector3 position) {
    }

    /**
     * 把模板本地格换算成世界坐标：先镜像后顺时针旋转。
     * <p>
     * Template-local cell to world coordinate: mirror first, then clockwise rotation.
     */
    private static int rotatedX(int x, int z, int sizeX, int sizeZ, int rotation, int mirror) {
        return (int) (StructureRotation.transform(x, z, sizeX, sizeZ, rotation, mirror) >> 32);
    }

    private static int rotatedZ(int x, int z, int sizeX, int sizeZ, int rotation, int mirror) {
        return (int) StructureRotation.transform(x, z, sizeX, sizeZ, rotation, mirror);
    }

    /**
     * 布局里的 {@code position} 是「模板本地 0 号格」而非旋转后的最小角；放置 API 需要最小角，
     * 所以把四个角的镜像/旋转换算结果取最小偏移。
     * <p>
     * The layout's {@code position} is the template's local cell zero, not the rotated minimum
     * corner that the placement API expects; take the minimum offset over the four transformed
     * corners.
     */
    private static BlockVector3 rotatedOrigin(BlockVector3 position, int rotation, int mirror, int sizeX, int sizeZ) {
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        for (int x : new int[]{0, sizeX - 1}) {
            for (int z : new int[]{0, sizeZ - 1}) {
                int mirroredX = (mirror & MIRROR_X) != 0 ? -x : x;
                int mirroredZ = (mirror & MIRROR_Z) != 0 ? -z : z;
                int targetX;
                int targetZ;
                switch (rotation & 3) {
                    case 1 -> {
                        targetX = -mirroredZ;
                        targetZ = mirroredX;
                    }
                    case 2 -> {
                        targetX = -mirroredX;
                        targetZ = -mirroredZ;
                    }
                    case 3 -> {
                        targetX = mirroredZ;
                        targetZ = -mirroredX;
                    }
                    default -> {
                        targetX = mirroredX;
                        targetZ = mirroredZ;
                    }
                }
                minX = Math.min(minX, targetX);
                minZ = Math.min(minZ, targetZ);
            }
        }
        return position.add(minX, 0, minZ);
    }

    private static List<SpecialCell> findSpecialCells(JigsawTemplate template, BlockVector3 origin, int rotation, int mirror) {
        List<SpecialCell> cells = new ArrayList<>();
        int sizeX = template.getSizeX();
        int sizeY = template.getSizeY();
        int sizeZ = template.getSizeZ();
        List<CompoundTag> palette = template.getPalette();
        Map<BlockVector3, String> markers = new HashMap<>();
        for (MansionMarkers.Marker marker : MansionMarkers.get(template.getName())) {
            markers.put(new BlockVector3(marker.x(), marker.y(), marker.z()), marker.metadata());
        }
        for (int x = 0; x < sizeX; x++) {
            for (int y = 0; y < sizeY; y++) {
                for (int z = 0; z < sizeZ; z++) {
                    int paletteIndex = template.getBlockIndex(0, template.index(x, y, z));
                    if (paletteIndex < 0) {
                        continue;
                    }
                    String name = palette.get(paletteIndex).getString("name");
                    BlockVector3 position = new BlockVector3(
                            origin.x + rotatedX(x, z, sizeX, sizeZ, rotation, mirror),
                            origin.y + y,
                            origin.z + rotatedZ(x, z, sizeX, sizeZ, rotation, mirror));
                    switch (name) {
                        case CHEST, TRAPPED_CHEST -> cells.add(
                                new SpecialCell(SpecialKind.CHEST, position, null, 0));
                        case MOB_SPAWNER -> cells.add(
                                new SpecialCell(SpecialKind.SPAWNER, position, null, 0));
                        case STRUCTURE_BLOCK -> {
                            String marker = markers.get(new BlockVector3(x, y, z));
                            if (marker == null) {
                                continue;
                            }
                            if (marker.startsWith("Chest")) {
                                cells.add(new SpecialCell(SpecialKind.CHEST, position, marker,
                                        chestMeta(marker, rotation, mirror)));
                            } else {
                                cells.add(new SpecialCell(SpecialKind.MARKER, position, marker, 0));
                            }
                        }
                        default -> {
                        }
                    }
                }
            }
        }
        return List.copyOf(cells);
    }

    /**
     * 数据标记的箱子朝向：先取标记方向，再按座标同样的镜像→旋转顺序变换旧版 meta。
     * <p>
     * Chest facing from a data marker: take the marker's direction, then apply the same
     * mirror-then-rotate order as the coordinates to the legacy metadata.
     */
    private static int chestMeta(String marker, int rotation, int mirror) {
        int base = switch (marker) {
            case "ChestNorth" -> 2;
            case "ChestSouth" -> 3;
            case "ChestWest" -> 4;
            case "ChestEast" -> 5;
            default -> 3;
        };
        return StructureRotation.rotateMeta(BlockID.CHEST,
                StructureRotation.mirrorMeta(BlockID.CHEST, base, mirror), rotation);
    }

    /**
     * 只允许写入指定包围盒的区块访问器；方块 meta 的旋转由模板放置层统一处理。
     * <p>
     * Chunk accessor that only allows writes inside the given box; legacy metadata rotation is handled
     * by the template placement layer. Must extend {@link SimpleChunkManager} so
     * {@code JigsawTemplates.place} sees the manager's Y range and chunk lookups; chunk lookups
     * outside the box return null so no extra chunk is generated.
     */
    private static final class ClippedChunkManager extends SimpleChunkManager {

        private final ChunkManager delegate;
        private final BoundingBox clip;

        private ClippedChunkManager(ChunkManager delegate, BoundingBox clip) {
            super(delegate.getSeed());
            this.delegate = delegate;
            this.clip = clip;
        }

        @Override
        public boolean setBlockAtLayer(int x, int y, int z, int layer, int id, int data) {
            if (layer != 0 || x < this.clip.x0 || x > this.clip.x1 || y < this.clip.y0 || y > this.clip.y1
                    || z < this.clip.z0 || z > this.clip.z1) {
                return false;
            }
            return this.delegate.setBlockAtLayer(x, y, z, layer, id, data);
        }

        @Override
        public BaseFullChunk getChunk(int chunkX, int chunkZ) {
            if (chunkX < this.clip.x0 >> 4 || chunkX > this.clip.x1 >> 4
                    || chunkZ < this.clip.z0 >> 4 || chunkZ > this.clip.z1 >> 4) {
                return null;
            }
            return this.delegate.getChunk(chunkX, chunkZ);
        }

        @Override
        public void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk) {
            throw new UnsupportedOperationException("Structure placement never replaces chunks");
        }

        @Override
        public int getMinBlockY() {
            return this.delegate.getMinBlockY();
        }

        @Override
        public int getMaxBlockY() {
            return this.delegate.getMaxBlockY();
        }
    }

    private static void shuffle(List<IntPos> values, NukkitRandom random) {
        random.shuffle(values);
    }

    private static BlockVector3 relative(BlockVector3 position, int rotation, BlockFace face, int distance) {
        BlockFace rotated = StructureRotation.rotateFace(face, rotation);
        return position.add(rotated.getXOffset() * distance, 0, rotated.getZOffset() * distance);
    }

    /**
     * 仅用于 1x1 房间：把旋转后的本地偏移转回世界方向。
     * <p>
     * Used by 1x1 rooms only: rotates a local offset back into the world frame.
     */
    private static BlockVector3 rotateOffset(BlockVector3 offset, int rotation) {
        return switch (rotation & 3) {
            case 1 -> new BlockVector3(-offset.z, offset.y, offset.x);
            case 2 -> new BlockVector3(-offset.x, offset.y, -offset.z);
            case 3 -> new BlockVector3(offset.z, offset.y, -offset.x);
            default -> offset;
        };
    }

    /**
     * 原版 {@code JigsawTemplate.getZeroPositionWithTransform}：把模板本地原点平移到旋转/镜像后的最小角。
     * <p>
     * Vanilla {@code getZeroPositionWithTransform}: shifts a template-local origin to the rotated
     * minimum corner.
     */
    private static BlockVector3 zeroPositionWithTransform(BlockVector3 zero, int mirror, int rotation, int sizeX, int sizeZ) {
        int maxX = sizeX - 1;
        int maxZ = sizeZ - 1;
        int mirrorDeltaX = (mirror & MIRROR_X) != 0 ? maxX : 0;
        int mirrorDeltaZ = (mirror & MIRROR_Z) != 0 ? maxZ : 0;
        return switch (rotation & 3) {
            case 3 -> new BlockVector3(zero.x + mirrorDeltaZ, zero.y, zero.z + maxX - mirrorDeltaX);
            case 1 -> new BlockVector3(zero.x + maxZ - mirrorDeltaZ, zero.y, zero.z + mirrorDeltaX);
            case 2 -> new BlockVector3(zero.x + maxX - mirrorDeltaX, zero.y, zero.z + maxZ - mirrorDeltaZ);
            default -> new BlockVector3(zero.x + mirrorDeltaX, zero.y, zero.z + mirrorDeltaZ);
        };
    }

    private static final class FirstFloorRoomCollection extends FloorRoomCollection {
        @Override
        public String get1x1(NukkitRandom random) {
            return "1x1_a" + (random.nextBoundedInt(5) + 1);
        }

        @Override
        public String get1x1Secret(NukkitRandom random) {
            return "1x1_as" + (random.nextBoundedInt(4) + 1);
        }

        @Override
        public String get1x2SideEntrance(NukkitRandom random, boolean isStairsRoom) {
            return "1x2_a" + (random.nextBoundedInt(9) + 1);
        }

        @Override
        public String get1x2FrontEntrance(NukkitRandom random, boolean isStairsRoom) {
            return "1x2_b" + (random.nextBoundedInt(5) + 1);
        }

        @Override
        public String get1x2Secret(NukkitRandom random) {
            return "1x2_s" + (random.nextBoundedInt(2) + 1);
        }

        @Override
        public String get2x2(NukkitRandom random) {
            return "2x2_a" + (random.nextBoundedInt(4) + 1);
        }

        @Override
        public String get2x2Secret(NukkitRandom random) {
            return "2x2_s1";
        }
    }

    private abstract static class FloorRoomCollection {
        public abstract String get1x1(NukkitRandom random);

        public abstract String get1x1Secret(NukkitRandom random);

        public abstract String get1x2SideEntrance(NukkitRandom random, boolean isStairsRoom);

        public abstract String get1x2FrontEntrance(NukkitRandom random, boolean isStairsRoom);

        public abstract String get1x2Secret(NukkitRandom random);

        public abstract String get2x2(NukkitRandom random);

        public abstract String get2x2Secret(NukkitRandom random);
    }

    private static class SecondFloorRoomCollection extends FloorRoomCollection {
        @Override
        public String get1x1(NukkitRandom random) {
            return "1x1_b" + (random.nextBoundedInt(5) + 1);
        }

        @Override
        public String get1x1Secret(NukkitRandom random) {
            return "1x1_as" + (random.nextBoundedInt(4) + 1);
        }

        @Override
        public String get1x2SideEntrance(NukkitRandom random, boolean isStairsRoom) {
            return isStairsRoom ? "1x2_c_stairs" : "1x2_c" + (random.nextBoundedInt(4) + 1);
        }

        @Override
        public String get1x2FrontEntrance(NukkitRandom random, boolean isStairsRoom) {
            return isStairsRoom ? "1x2_d_stairs" : "1x2_d" + (random.nextBoundedInt(5) + 1);
        }

        @Override
        public String get1x2Secret(NukkitRandom random) {
            return "1x2_se1";
        }

        @Override
        public String get2x2(NukkitRandom random) {
            return "2x2_b" + (random.nextBoundedInt(5) + 1);
        }

        @Override
        public String get2x2Secret(NukkitRandom random) {
            return "2x2_s1";
        }
    }

    private static final class ThirdFloorRoomCollection extends SecondFloorRoomCollection {
    }

    /**
     * 11×11 房间网格：走廊递归生长、边缘清理、房间识别与三楼布置。
     * <p>
     * 11x11 room grid: recursive corridors, edge cleanup, room identification and the third floor.
     */
    private static final class MansionGrid {
        private static final int ROOM_1x1 = 65536;
        private static final int ROOM_1x2 = 131072;
        private static final int ROOM_2x2 = 262144;
        private static final int ROOM_ORIGIN_FLAG = 1048576;
        private static final int ROOM_DOOR_FLAG = 2097152;
        private static final int ROOM_STAIRS_FLAG = 4194304;
        private static final int ROOM_CORRIDOR_FLAG = 8388608;
        private static final int ROOM_TYPE_MASK = 983040;
        private static final int ROOM_ID_MASK = 65535;

        private final NukkitRandom random;
        private final SimpleGrid baseGrid;
        private final SimpleGrid thirdFloorGrid;
        private final SimpleGrid[] floorRooms;
        private final int entranceX;
        private final int entranceY;

        private MansionGrid(NukkitRandom random) {
            this.random = random;
            this.entranceX = 7;
            this.entranceY = 4;
            this.baseGrid = new SimpleGrid(11, 11, 5);
            this.baseGrid.set(this.entranceX, this.entranceY, this.entranceX + 1, this.entranceY + 1, 3);
            this.baseGrid.set(this.entranceX - 1, this.entranceY, this.entranceX - 1, this.entranceY + 1, 2);
            this.baseGrid.set(this.entranceX + 2, this.entranceY - 2, this.entranceX + 3, this.entranceY + 3, 5);
            this.baseGrid.set(this.entranceX + 1, this.entranceY - 2, this.entranceX + 1, this.entranceY - 1, 1);
            this.baseGrid.set(this.entranceX + 1, this.entranceY + 2, this.entranceX + 1, this.entranceY + 3, 1);
            this.baseGrid.set(this.entranceX - 1, this.entranceY - 1, 1);
            this.baseGrid.set(this.entranceX - 1, this.entranceY + 2, 1);
            this.baseGrid.set(0, 0, 11, 1, 5);
            this.baseGrid.set(0, 9, 11, 11, 5);
            this.recursiveCorridor(this.baseGrid, this.entranceX, this.entranceY - 2, BlockFace.WEST, 6);
            this.recursiveCorridor(this.baseGrid, this.entranceX, this.entranceY + 3, BlockFace.WEST, 6);
            this.recursiveCorridor(this.baseGrid, this.entranceX - 2, this.entranceY - 1, BlockFace.WEST, 3);
            this.recursiveCorridor(this.baseGrid, this.entranceX - 2, this.entranceY + 2, BlockFace.WEST, 3);

            while (this.cleanEdges(this.baseGrid)) {
                // 清理新产生的边缘空位，直到稳定
                // Repeat until the edge-cleanup pass stops changing cells
            }

            this.floorRooms = new SimpleGrid[3];
            this.floorRooms[0] = new SimpleGrid(11, 11, 5);
            this.floorRooms[1] = new SimpleGrid(11, 11, 5);
            this.floorRooms[2] = new SimpleGrid(11, 11, 5);
            this.identifyRooms(this.baseGrid, this.floorRooms[0]);
            this.identifyRooms(this.baseGrid, this.floorRooms[1]);
            this.floorRooms[0].set(this.entranceX + 1, this.entranceY, this.entranceX + 1, this.entranceY + 1, ROOM_CORRIDOR_FLAG);
            this.floorRooms[1].set(this.entranceX + 1, this.entranceY, this.entranceX + 1, this.entranceY + 1, ROOM_CORRIDOR_FLAG);
            this.thirdFloorGrid = new SimpleGrid(this.baseGrid.width, this.baseGrid.height, 5);
            this.setupThirdFloor();
            this.identifyRooms(this.thirdFloorGrid, this.floorRooms[2]);
        }

        private static boolean isHouse(SimpleGrid grid, int x, int y) {
            int value = grid.get(x, y);
            return value == 1 || value == 2 || value == 3 || value == 4;
        }

        private boolean isRoomId(SimpleGrid grid, int x, int y, int floor, int roomId) {
            return (this.floorRooms[floor].get(x, y) & ROOM_ID_MASK) == roomId;
        }

        private BlockFace get1x2RoomDirection(SimpleGrid grid, int x, int y, int floor, int roomId) {
            for (BlockFace direction : BlockFace.Plane.HORIZONTAL) {
                if (this.isRoomId(grid, x + direction.getXOffset(), y + direction.getZOffset(), floor, roomId)) {
                    return direction;
                }
            }
            return null;
        }

        private void recursiveCorridor(SimpleGrid grid, int x, int y, BlockFace heading, int depth) {
            if (depth <= 0) {
                return;
            }
            grid.set(x, y, 1);
            grid.setIf(x + heading.getXOffset(), y + heading.getZOffset(), 0, 1);

            for (int attempts = 0; attempts < 8; attempts++) {
                BlockFace nextDir = BlockFace.fromHorizontalIndex(this.random.nextBoundedInt(4));
                if (nextDir != heading.getOpposite() && (nextDir != BlockFace.EAST || !this.random.nextBoolean())) {
                    int nextX = x + heading.getXOffset();
                    int nextY = y + heading.getZOffset();
                    if (grid.get(nextX + nextDir.getXOffset(), nextY + nextDir.getZOffset()) == 0
                            && grid.get(nextX + nextDir.getXOffset() * 2, nextY + nextDir.getZOffset() * 2) == 0) {
                        this.recursiveCorridor(grid,
                                x + heading.getXOffset() + nextDir.getXOffset(),
                                y + heading.getZOffset() + nextDir.getZOffset(),
                                nextDir, depth - 1);
                        break;
                    }
                }
            }

            BlockFace clockwise = heading.rotateY();
            BlockFace counterClockwise = heading.rotateYCCW();
            grid.setIf(x + clockwise.getXOffset(), y + clockwise.getZOffset(), 0, 2);
            grid.setIf(x + counterClockwise.getXOffset(), y + counterClockwise.getZOffset(), 0, 2);
            grid.setIf(x + heading.getXOffset() + clockwise.getXOffset(), y + heading.getZOffset() + clockwise.getZOffset(), 0, 2);
            grid.setIf(x + heading.getXOffset() + counterClockwise.getXOffset(), y + heading.getZOffset() + counterClockwise.getZOffset(), 0, 2);
            grid.setIf(x + heading.getXOffset() * 2, y + heading.getZOffset() * 2, 0, 2);
            grid.setIf(x + clockwise.getXOffset() * 2, y + clockwise.getZOffset() * 2, 0, 2);
            grid.setIf(x + counterClockwise.getXOffset() * 2, y + counterClockwise.getZOffset() * 2, 0, 2);
        }

        private boolean cleanEdges(SimpleGrid grid) {
            boolean touched = false;
            for (int y = 0; y < grid.height; y++) {
                for (int x = 0; x < grid.width; x++) {
                    if (grid.get(x, y) != 0) {
                        continue;
                    }
                    int directNeighbors = 0;
                    directNeighbors += isHouse(grid, x + 1, y) ? 1 : 0;
                    directNeighbors += isHouse(grid, x - 1, y) ? 1 : 0;
                    directNeighbors += isHouse(grid, x, y + 1) ? 1 : 0;
                    directNeighbors += isHouse(grid, x, y - 1) ? 1 : 0;
                    if (directNeighbors >= 3) {
                        grid.set(x, y, 2);
                        touched = true;
                    } else if (directNeighbors == 2) {
                        int diagonalNeighbors = 0;
                        diagonalNeighbors += isHouse(grid, x + 1, y + 1) ? 1 : 0;
                        diagonalNeighbors += isHouse(grid, x - 1, y + 1) ? 1 : 0;
                        diagonalNeighbors += isHouse(grid, x + 1, y - 1) ? 1 : 0;
                        diagonalNeighbors += isHouse(grid, x - 1, y - 1) ? 1 : 0;
                        if (diagonalNeighbors <= 1) {
                            grid.set(x, y, 2);
                            touched = true;
                        }
                    }
                }
            }
            return touched;
        }

        private void setupThirdFloor() {
            List<IntPos> potentialRooms = new ArrayList<>();
            SimpleGrid floor = this.floorRooms[1];

            for (int y = 0; y < this.thirdFloorGrid.height; y++) {
                for (int x = 0; x < this.thirdFloorGrid.width; x++) {
                    int roomData = floor.get(x, y);
                    int roomType = roomData & ROOM_TYPE_MASK;
                    if (roomType == ROOM_1x2 && (roomData & ROOM_DOOR_FLAG) == ROOM_DOOR_FLAG) {
                        potentialRooms.add(new IntPos(x, y));
                    }
                }
            }

            if (potentialRooms.isEmpty()) {
                this.thirdFloorGrid.set(0, 0, this.thirdFloorGrid.width, this.thirdFloorGrid.height, 5);
                return;
            }

            IntPos roomPos = potentialRooms.get(this.random.nextBoundedInt(potentialRooms.size()));
            int roomData = floor.get(roomPos.x, roomPos.y);
            floor.set(roomPos.x, roomPos.y, roomData | ROOM_STAIRS_FLAG);
            BlockFace roomDir = this.get1x2RoomDirection(this.baseGrid, roomPos.x, roomPos.y, 1, roomData & ROOM_ID_MASK);
            if (roomDir == null) {
                this.thirdFloorGrid.set(0, 0, this.thirdFloorGrid.width, this.thirdFloorGrid.height, 5);
                return;
            }
            int roomEndX = roomPos.x + roomDir.getXOffset();
            int roomEndY = roomPos.y + roomDir.getZOffset();

            for (int y = 0; y < this.thirdFloorGrid.height; y++) {
                for (int x = 0; x < this.thirdFloorGrid.width; x++) {
                    if (!isHouse(this.baseGrid, x, y)) {
                        this.thirdFloorGrid.set(x, y, 5);
                    } else if (x == roomPos.x && y == roomPos.y) {
                        this.thirdFloorGrid.set(x, y, 3);
                        this.floorRooms[2].set(x, y, ROOM_CORRIDOR_FLAG);
                    } else if (x == roomEndX && y == roomEndY) {
                        this.thirdFloorGrid.set(x, y, 3);
                        this.floorRooms[2].set(x, y, ROOM_CORRIDOR_FLAG);
                    }
                }
            }

            List<BlockFace> potentialCorridors = new ArrayList<>();
            for (BlockFace direction : BlockFace.Plane.HORIZONTAL) {
                if (this.thirdFloorGrid.get(roomEndX + direction.getXOffset(), roomEndY + direction.getZOffset()) == 0) {
                    potentialCorridors.add(direction);
                }
            }

            if (potentialCorridors.isEmpty()) {
                this.thirdFloorGrid.set(0, 0, this.thirdFloorGrid.width, this.thirdFloorGrid.height, 5);
                floor.set(roomPos.x, roomPos.y, roomData);
                return;
            }

            BlockFace corridorDir = potentialCorridors.get(this.random.nextBoundedInt(potentialCorridors.size()));
            this.recursiveCorridor(this.thirdFloorGrid,
                    roomEndX + corridorDir.getXOffset(), roomEndY + corridorDir.getZOffset(), corridorDir, 4);

            while (this.cleanEdges(this.thirdFloorGrid)) {
                // 同上，直到稳定
                // Same as above: repeat until stable
            }
        }

        private void identifyRooms(SimpleGrid fromGrid, SimpleGrid roomGrid) {
            List<IntPos> roomPositions = new ArrayList<>();

            for (int y = 0; y < fromGrid.height; y++) {
                for (int x = 0; x < fromGrid.width; x++) {
                    if (fromGrid.get(x, y) == 2) {
                        roomPositions.add(new IntPos(x, y));
                    }
                }
            }

            shuffle(roomPositions, this.random);
            int roomId = 10;

            for (IntPos pos : roomPositions) {
                int x = pos.x;
                int y = pos.y;
                if (roomGrid.get(x, y) != 0) {
                    continue;
                }
                int x0 = x;
                int x1 = x;
                int y0 = y;
                int y1 = y;
                int type = ROOM_1x1;
                if (roomGrid.get(x + 1, y) == 0
                        && roomGrid.get(x, y + 1) == 0
                        && roomGrid.get(x + 1, y + 1) == 0
                        && fromGrid.get(x + 1, y) == 2
                        && fromGrid.get(x, y + 1) == 2
                        && fromGrid.get(x + 1, y + 1) == 2) {
                    x1 = x + 1;
                    y1 = y + 1;
                    type = ROOM_2x2;
                } else if (roomGrid.get(x - 1, y) == 0
                        && roomGrid.get(x, y + 1) == 0
                        && roomGrid.get(x - 1, y + 1) == 0
                        && fromGrid.get(x - 1, y) == 2
                        && fromGrid.get(x, y + 1) == 2
                        && fromGrid.get(x - 1, y + 1) == 2) {
                    x0 = x - 1;
                    y1 = y + 1;
                    type = ROOM_2x2;
                } else if (roomGrid.get(x - 1, y) == 0
                        && roomGrid.get(x, y - 1) == 0
                        && roomGrid.get(x - 1, y - 1) == 0
                        && fromGrid.get(x - 1, y) == 2
                        && fromGrid.get(x, y - 1) == 2
                        && fromGrid.get(x - 1, y - 1) == 2) {
                    x0 = x - 1;
                    y0 = y - 1;
                    type = ROOM_2x2;
                } else if (roomGrid.get(x + 1, y) == 0 && fromGrid.get(x + 1, y) == 2) {
                    x1 = x + 1;
                    type = ROOM_1x2;
                } else if (roomGrid.get(x, y + 1) == 0 && fromGrid.get(x, y + 1) == 2) {
                    y1 = y + 1;
                    type = ROOM_1x2;
                } else if (roomGrid.get(x - 1, y) == 0 && fromGrid.get(x - 1, y) == 2) {
                    x0 = x - 1;
                    type = ROOM_1x2;
                } else if (roomGrid.get(x, y - 1) == 0 && fromGrid.get(x, y - 1) == 2) {
                    y0 = y - 1;
                    type = ROOM_1x2;
                }

                int doorX = this.random.nextBoolean() ? x0 : x1;
                int doorY = this.random.nextBoolean() ? y0 : y1;
                int doorFlag = ROOM_DOOR_FLAG;
                if (!fromGrid.edgesTo(doorX, doorY, 1)) {
                    doorX = doorX == x0 ? x1 : x0;
                    doorY = doorY == y0 ? y1 : y0;
                    if (!fromGrid.edgesTo(doorX, doorY, 1)) {
                        doorY = doorY == y0 ? y1 : y0;
                        if (!fromGrid.edgesTo(doorX, doorY, 1)) {
                            doorX = doorX == x0 ? x1 : x0;
                            doorY = doorY == y0 ? y1 : y0;
                            if (!fromGrid.edgesTo(doorX, doorY, 1)) {
                                doorFlag = 0;
                                doorX = x0;
                                doorY = y0;
                            }
                        }
                    }
                }

                for (int roomY = y0; roomY <= y1; roomY++) {
                    for (int roomX = x0; roomX <= x1; roomX++) {
                        if (roomX == doorX && roomY == doorY) {
                            roomGrid.set(roomX, roomY, ROOM_ORIGIN_FLAG | doorFlag | type | roomId);
                        } else {
                            roomGrid.set(roomX, roomY, type | roomId);
                        }
                    }
                }
                roomId++;
            }
        }
    }

    /**
     * 按房间网格逐格取模板并生成结构件：外墙、屋顶、地毯、内墙/门与各类房间。
     * <p>
     * Walks the room grid and emits pieces: outer walls, roofs, carpets, indoor walls/doors and rooms.
     */
    private static final class MansionPiecePlacer {

        private final NukkitRandom random;
        private int startX;
        private int startY;

        private MansionPiecePlacer(NukkitRandom random) {
            this.random = random;
        }

        private void createMansion(BlockVector3 origin, int rotation, List<MansionPiece> pieces, MansionGrid mansion) {
            PlacementData data = new PlacementData();
            data.position = origin;
            data.rotation = rotation;
            data.wallType = "wall_flat";
            PlacementData secondData = new PlacementData();
            this.entrance(pieces, data);
            secondData.position = data.position.up(8);
            secondData.rotation = data.rotation;
            secondData.wallType = "wall_window";

            SimpleGrid baseGrid = mansion.baseGrid;
            SimpleGrid thirdGrid = mansion.thirdFloorGrid;
            this.startX = mansion.entranceX + 1;
            this.startY = mansion.entranceY + 1;
            int endX = mansion.entranceX + 1;
            int endY = mansion.entranceY;
            this.traverseOuterWalls(pieces, data, baseGrid, BlockFace.SOUTH, this.startX, this.startY, endX, endY);
            this.traverseOuterWalls(pieces, secondData, baseGrid, BlockFace.SOUTH, this.startX, this.startY, endX, endY);
            PlacementData thirdData = new PlacementData();
            thirdData.position = data.position.up(19);
            thirdData.rotation = data.rotation;
            thirdData.wallType = "wall_window";
            boolean done = false;

            for (int y = 0; y < thirdGrid.height && !done; y++) {
                for (int x = thirdGrid.width - 1; x >= 0 && !done; x--) {
                    if (MansionGrid.isHouse(thirdGrid, x, y)) {
                        thirdData.position = relative(thirdData.position, rotation, BlockFace.SOUTH, 8 + (y - this.startY) * 8);
                        thirdData.position = relative(thirdData.position, rotation, BlockFace.EAST, (x - this.startX) * 8);
                        this.traverseWallPiece(pieces, thirdData);
                        this.traverseOuterWalls(pieces, thirdData, thirdGrid, BlockFace.SOUTH, x, y, x, y);
                        done = true;
                    }
                }
            }

            this.createRoof(pieces, origin.up(16), rotation, baseGrid, thirdGrid);
            this.createRoof(pieces, origin.up(27), rotation, thirdGrid, null);

            FloorRoomCollection[] roomCollections = new FloorRoomCollection[]{
                    new FirstFloorRoomCollection(),
                    new SecondFloorRoomCollection(),
                    new ThirdFloorRoomCollection()
            };

            for (int floor = 0; floor < 3; floor++) {
                BlockVector3 floorOrigin = origin.up(8 * floor + (floor == 2 ? 3 : 0));
                SimpleGrid rooms = mansion.floorRooms[floor];
                SimpleGrid grid = floor == 2 ? thirdGrid : baseGrid;
                String southPiece = floor == 0 ? "carpet_south_1" : "carpet_south_2";
                String westPiece = floor == 0 ? "carpet_west_1" : "carpet_west_2";

                for (int y = 0; y < grid.height; y++) {
                    for (int x = 0; x < grid.width; x++) {
                        boolean corridorCell = grid.get(x, y) == 1;
                        boolean thirdFloorCorridorStart = floor == 2
                                && grid.get(x, y) == 3
                                && (rooms.get(x, y) & MansionGrid.ROOM_CORRIDOR_FLAG) == MansionGrid.ROOM_CORRIDOR_FLAG;
                        if (corridorCell) {
                            BlockVector3 position = relative(floorOrigin, rotation, BlockFace.SOUTH, 8 + (y - this.startY) * 8);
                            position = relative(position, rotation, BlockFace.EAST, (x - this.startX) * 8);
                            pieces.add(new MansionPiece("corridor_floor", position, rotation));
                            if (grid.get(x, y - 1) == 1
                                    || (rooms.get(x, y - 1) & MansionGrid.ROOM_CORRIDOR_FLAG) == MansionGrid.ROOM_CORRIDOR_FLAG
                                    || (floor == 2 && grid.get(x, y - 1) == 3)) {
                                pieces.add(new MansionPiece("carpet_north", relative(position, rotation, BlockFace.EAST, 1).up(), rotation));
                            }

                            if (grid.get(x + 1, y) == 1
                                    || (rooms.get(x + 1, y) & MansionGrid.ROOM_CORRIDOR_FLAG) == MansionGrid.ROOM_CORRIDOR_FLAG
                                    || (floor == 2 && grid.get(x + 1, y) == 3)) {
                                pieces.add(new MansionPiece("carpet_east",
                                        relative(relative(position, rotation, BlockFace.SOUTH, 1), rotation, BlockFace.EAST, 5).up(), rotation));
                            }

                            if (grid.get(x, y + 1) == 1
                                    || (rooms.get(x, y + 1) & MansionGrid.ROOM_CORRIDOR_FLAG) == MansionGrid.ROOM_CORRIDOR_FLAG
                                    || (floor == 2 && grid.get(x, y + 1) == 3)) {
                                pieces.add(new MansionPiece(southPiece,
                                        relative(relative(position, rotation, BlockFace.SOUTH, 5), rotation, BlockFace.WEST, 1), rotation));
                            }

                            if (grid.get(x - 1, y) == 1
                                    || (rooms.get(x - 1, y) & MansionGrid.ROOM_CORRIDOR_FLAG) == MansionGrid.ROOM_CORRIDOR_FLAG
                                    || (floor == 2 && grid.get(x - 1, y) == 3)) {
                                pieces.add(new MansionPiece(westPiece,
                                        relative(relative(position, rotation, BlockFace.WEST, 1), rotation, BlockFace.NORTH, 1), rotation));
                            }
                        } else if (thirdFloorCorridorStart) {
                            BlockVector3 position = relative(floorOrigin, rotation, BlockFace.SOUTH, 8 + (y - this.startY) * 8);
                            position = relative(position, rotation, BlockFace.EAST, (x - this.startX) * 8);

                            if (grid.get(x, y + 1) == 1) {
                                BlockVector3 southPosition = relative(relative(position, rotation, BlockFace.SOUTH, 5), rotation, BlockFace.WEST, 1);
                                southPosition = applyTemplateRotationOffset(southPiece, southPosition, rotation);
                                southPosition = relative(relative(southPosition, rotation, BlockFace.WEST, 2), rotation, BlockFace.SOUTH, 1);
                                pieces.add(new MansionPiece(southPiece, southPosition, (rotation + 2) & 3));
                            }
                            if (grid.get(x - 1, y) == 1) {
                                BlockVector3 westPosition = relative(relative(position, rotation, BlockFace.WEST, 1), rotation, BlockFace.NORTH, 1);
                                westPosition = applyTemplateRotationOffset(westPiece, westPosition, rotation);
                                westPosition = relative(relative(westPosition, rotation, BlockFace.WEST, 2), rotation, BlockFace.SOUTH, 1);
                                pieces.add(new MansionPiece(westPiece, westPosition, (rotation + 2) & 3));
                            }
                        }
                    }
                }

                String wallPiece = floor == 0 ? "indoors_wall_1" : "indoors_wall_2";
                String doorPiece = floor == 0 ? "indoors_door_1" : "indoors_door_2";
                List<BlockFace> doorDirections = new ArrayList<>();

                for (int y = 0; y < grid.height; y++) {
                    for (int x = 0; x < grid.width; x++) {
                        boolean thirdFloorStartRoom = floor == 2 && grid.get(x, y) == 3;
                        if (grid.get(x, y) != 2 && !thirdFloorStartRoom) {
                            continue;
                        }
                        int roomData = rooms.get(x, y);
                        int roomType = roomData & MansionGrid.ROOM_TYPE_MASK;
                        int roomId = roomData & MansionGrid.ROOM_ID_MASK;
                        thirdFloorStartRoom = thirdFloorStartRoom
                                && (roomData & MansionGrid.ROOM_CORRIDOR_FLAG) == MansionGrid.ROOM_CORRIDOR_FLAG;
                        doorDirections.clear();
                        if ((roomData & MansionGrid.ROOM_DOOR_FLAG) == MansionGrid.ROOM_DOOR_FLAG) {
                            for (BlockFace direction : BlockFace.Plane.HORIZONTAL) {
                                if (grid.get(x + direction.getXOffset(), y + direction.getZOffset()) == 1) {
                                    doorDirections.add(direction);
                                }
                            }
                        }

                        BlockFace doorDirection = null;
                        if (!doorDirections.isEmpty()) {
                            doorDirection = doorDirections.get(this.random.nextBoundedInt(doorDirections.size()));
                        } else if ((roomData & MansionGrid.ROOM_ORIGIN_FLAG) == MansionGrid.ROOM_ORIGIN_FLAG) {
                            doorDirection = BlockFace.UP;
                        }

                        BlockVector3 roomPosition = relative(floorOrigin, rotation, BlockFace.SOUTH, 8 + (y - this.startY) * 8);
                        roomPosition = relative(roomPosition, rotation, BlockFace.EAST, -1 + (x - this.startX) * 8);
                        if (MansionGrid.isHouse(grid, x - 1, y) && !mansion.isRoomId(grid, x - 1, y, floor, roomId)) {
                            pieces.add(new MansionPiece(doorDirection == BlockFace.WEST ? doorPiece : wallPiece, roomPosition, rotation));
                        }

                        if (grid.get(x + 1, y) == 1 && !thirdFloorStartRoom) {
                            BlockVector3 position = relative(roomPosition, rotation, BlockFace.EAST, 8);
                            pieces.add(new MansionPiece(doorDirection == BlockFace.EAST ? doorPiece : wallPiece, position, rotation));
                        }

                        if (MansionGrid.isHouse(grid, x, y + 1) && !mansion.isRoomId(grid, x, y + 1, floor, roomId)) {
                            BlockVector3 position = relative(relative(roomPosition, rotation, BlockFace.SOUTH, 7), rotation, BlockFace.EAST, 7);
                            pieces.add(new MansionPiece(doorDirection == BlockFace.SOUTH ? doorPiece : wallPiece, position, (rotation + 1) & 3));
                        }

                        if (grid.get(x, y - 1) == 1 && !thirdFloorStartRoom) {
                            BlockVector3 position = relative(relative(roomPosition, rotation, BlockFace.NORTH, 1), rotation, BlockFace.EAST, 7);
                            pieces.add(new MansionPiece(doorDirection == BlockFace.NORTH ? doorPiece : wallPiece, position, (rotation + 1) & 3));
                        }

                        if (roomType == MansionGrid.ROOM_1x1) {
                            this.addRoom1x1(pieces, roomPosition, rotation, doorDirection, roomCollections[floor]);
                        } else if (roomType == MansionGrid.ROOM_1x2 && doorDirection != null) {
                            BlockFace roomDirection = mansion.get1x2RoomDirection(grid, x, y, floor, roomId);
                            boolean stairsRoom = (roomData & MansionGrid.ROOM_STAIRS_FLAG) == MansionGrid.ROOM_STAIRS_FLAG;
                            this.addRoom1x2(pieces, roomPosition, rotation, roomDirection, doorDirection, roomCollections[floor], stairsRoom);
                        } else if (roomType == MansionGrid.ROOM_2x2 && doorDirection != null && doorDirection != BlockFace.UP) {
                            BlockFace roomDirection = doorDirection.rotateY();
                            if (!mansion.isRoomId(grid, x + roomDirection.getXOffset(), y + roomDirection.getZOffset(), floor, roomId)) {
                                roomDirection = roomDirection.getOpposite();
                            }
                            this.addRoom2x2(pieces, roomPosition, rotation, roomDirection, doorDirection, roomCollections[floor]);
                        } else if (roomType == MansionGrid.ROOM_2x2 && doorDirection == BlockFace.UP) {
                            this.addRoom2x2Secret(pieces, roomPosition, rotation, roomCollections[floor]);
                        }
                    }
                }
            }
        }

        private void traverseOuterWalls(List<MansionPiece> pieces, PlacementData data, SimpleGrid grid, BlockFace gridDirection,
                                        int startX, int startY, int endX, int endY) {
            int gridX = startX;
            int gridY = startY;
            BlockFace startDirection = gridDirection;

            do {
                if (!MansionGrid.isHouse(grid, gridX + gridDirection.getXOffset(), gridY + gridDirection.getZOffset())) {
                    this.traverseTurn(pieces, data);
                    gridDirection = gridDirection.rotateY();
                    if (gridX != endX || gridY != endY || startDirection != gridDirection) {
                        this.traverseWallPiece(pieces, data);
                    }
                } else if (MansionGrid.isHouse(grid, gridX + gridDirection.getXOffset(), gridY + gridDirection.getZOffset())
                        && MansionGrid.isHouse(grid,
                        gridX + gridDirection.getXOffset() + gridDirection.rotateYCCW().getXOffset(),
                        gridY + gridDirection.getZOffset() + gridDirection.rotateYCCW().getZOffset())) {
                    this.traverseInnerTurn(pieces, data);
                    gridX += gridDirection.getXOffset();
                    gridY += gridDirection.getZOffset();
                    gridDirection = gridDirection.rotateYCCW();
                } else {
                    gridX += gridDirection.getXOffset();
                    gridY += gridDirection.getZOffset();
                    if (gridX != endX || gridY != endY || startDirection != gridDirection) {
                        this.traverseWallPiece(pieces, data);
                    }
                }
            } while (gridX != endX || gridY != endY || startDirection != gridDirection);
        }

        private void createRoof(List<MansionPiece> pieces, BlockVector3 roofOrigin, int rotation, SimpleGrid grid, SimpleGrid aboveGrid) {
            for (int y = 0; y < grid.height; y++) {
                for (int x = 0; x < grid.width; x++) {
                    BlockVector3 position = relative(roofOrigin, rotation, BlockFace.SOUTH, 8 + (y - this.startY) * 8);
                    position = relative(position, rotation, BlockFace.EAST, (x - this.startX) * 8);
                    boolean covered = aboveGrid != null && MansionGrid.isHouse(aboveGrid, x, y);
                    if (MansionGrid.isHouse(grid, x, y) && !covered) {
                        pieces.add(new MansionPiece("roof", position.up(3), rotation));
                        if (!MansionGrid.isHouse(grid, x + 1, y)) {
                            pieces.add(new MansionPiece("roof_front", relative(position, rotation, BlockFace.EAST, 6), rotation));
                        }
                        if (!MansionGrid.isHouse(grid, x - 1, y)) {
                            pieces.add(new MansionPiece("roof_front",
                                    relative(relative(position, rotation, BlockFace.EAST, 0), rotation, BlockFace.SOUTH, 7), (rotation + 2) & 3));
                        }
                        if (!MansionGrid.isHouse(grid, x, y - 1)) {
                            pieces.add(new MansionPiece("roof_front",
                                    relative(position, rotation, BlockFace.WEST, 1), (rotation + 3) & 3));
                        }
                        if (!MansionGrid.isHouse(grid, x, y + 1)) {
                            pieces.add(new MansionPiece("roof_front",
                                    relative(relative(position, rotation, BlockFace.EAST, 6), rotation, BlockFace.SOUTH, 6), (rotation + 1) & 3));
                        }
                    }
                }
            }

            if (aboveGrid != null) {
                for (int y = 0; y < grid.height; y++) {
                    for (int x = 0; x < grid.width; x++) {
                        BlockVector3 position = relative(roofOrigin, rotation, BlockFace.SOUTH, 8 + (y - this.startY) * 8);
                        position = relative(position, rotation, BlockFace.EAST, (x - this.startX) * 8);
                        boolean covered = MansionGrid.isHouse(aboveGrid, x, y);
                        if (!MansionGrid.isHouse(grid, x, y) || !covered) {
                            continue;
                        }
                        if (!MansionGrid.isHouse(grid, x + 1, y)) {
                            pieces.add(new MansionPiece("small_wall", relative(position, rotation, BlockFace.EAST, 7), rotation));
                        }
                        if (!MansionGrid.isHouse(grid, x - 1, y)) {
                            pieces.add(new MansionPiece("small_wall",
                                    relative(relative(position, rotation, BlockFace.WEST, 1), rotation, BlockFace.SOUTH, 6), (rotation + 2) & 3));
                        }
                        if (!MansionGrid.isHouse(grid, x, y - 1)) {
                            pieces.add(new MansionPiece("small_wall",
                                    relative(relative(position, rotation, BlockFace.WEST, 0), rotation, BlockFace.NORTH, 1), (rotation + 3) & 3));
                        }
                        if (!MansionGrid.isHouse(grid, x, y + 1)) {
                            pieces.add(new MansionPiece("small_wall",
                                    relative(relative(position, rotation, BlockFace.EAST, 6), rotation, BlockFace.SOUTH, 7), (rotation + 1) & 3));
                        }

                        if (!MansionGrid.isHouse(grid, x + 1, y)) {
                            if (!MansionGrid.isHouse(grid, x, y - 1)) {
                                pieces.add(new MansionPiece("small_wall_corner",
                                        relative(relative(position, rotation, BlockFace.EAST, 7), rotation, BlockFace.NORTH, 2), rotation));
                            }
                            if (!MansionGrid.isHouse(grid, x, y + 1)) {
                                pieces.add(new MansionPiece("small_wall_corner",
                                        relative(relative(position, rotation, BlockFace.EAST, 8), rotation, BlockFace.SOUTH, 7), (rotation + 1) & 3));
                            }
                        }

                        if (!MansionGrid.isHouse(grid, x - 1, y)) {
                            if (!MansionGrid.isHouse(grid, x, y - 1)) {
                                pieces.add(new MansionPiece("small_wall_corner",
                                        relative(relative(position, rotation, BlockFace.WEST, 2), rotation, BlockFace.NORTH, 1), (rotation + 3) & 3));
                            }
                            if (!MansionGrid.isHouse(grid, x, y + 1)) {
                                pieces.add(new MansionPiece("small_wall_corner",
                                        relative(relative(position, rotation, BlockFace.WEST, 1), rotation, BlockFace.SOUTH, 8), (rotation + 2) & 3));
                            }
                        }
                    }
                }
            }

            for (int y = 0; y < grid.height; y++) {
                for (int x = 0; x < grid.width; x++) {
                    BlockVector3 position = relative(roofOrigin, rotation, BlockFace.SOUTH, 8 + (y - this.startY) * 8);
                    position = relative(position, rotation, BlockFace.EAST, (x - this.startX) * 8);
                    boolean covered = aboveGrid != null && MansionGrid.isHouse(aboveGrid, x, y);
                    if (!MansionGrid.isHouse(grid, x, y) || covered) {
                        continue;
                    }
                    if (!MansionGrid.isHouse(grid, x + 1, y)) {
                        BlockVector3 east = relative(position, rotation, BlockFace.EAST, 6);
                        if (!MansionGrid.isHouse(grid, x, y + 1)) {
                            pieces.add(new MansionPiece("roof_corner",
                                    relative(east, rotation, BlockFace.SOUTH, 6), rotation));
                        } else if (MansionGrid.isHouse(grid, x + 1, y + 1)) {
                            pieces.add(new MansionPiece("roof_inner_corner",
                                    relative(east, rotation, BlockFace.SOUTH, 5), rotation));
                        }

                        if (!MansionGrid.isHouse(grid, x, y - 1)) {
                            pieces.add(new MansionPiece("roof_corner", east, (rotation + 3) & 3));
                        } else if (MansionGrid.isHouse(grid, x + 1, y - 1)) {
                            pieces.add(new MansionPiece("roof_inner_corner",
                                    relative(relative(position, rotation, BlockFace.EAST, 9), rotation, BlockFace.NORTH, 2), (rotation + 1) & 3));
                        }
                    }

                    if (!MansionGrid.isHouse(grid, x - 1, y)) {
                        BlockVector3 west = relative(relative(position, rotation, BlockFace.EAST, 0), rotation, BlockFace.SOUTH, 0);
                        if (!MansionGrid.isHouse(grid, x, y + 1)) {
                            pieces.add(new MansionPiece("roof_corner",
                                    relative(west, rotation, BlockFace.SOUTH, 6), (rotation + 1) & 3));
                        } else if (MansionGrid.isHouse(grid, x - 1, y + 1)) {
                            pieces.add(new MansionPiece("roof_inner_corner",
                                    relative(relative(west, rotation, BlockFace.SOUTH, 8), rotation, BlockFace.WEST, 3), (rotation + 3) & 3));
                        }

                        if (!MansionGrid.isHouse(grid, x, y - 1)) {
                            pieces.add(new MansionPiece("roof_corner", west, (rotation + 2) & 3));
                        } else if (MansionGrid.isHouse(grid, x - 1, y - 1)) {
                            pieces.add(new MansionPiece("roof_inner_corner",
                                    relative(west, rotation, BlockFace.SOUTH, 1), (rotation + 2) & 3));
                        }
                    }
                }
            }
        }

        private void entrance(List<MansionPiece> pieces, PlacementData data) {
            BlockFace west = StructureRotation.rotateFace(BlockFace.WEST, data.rotation);
            pieces.add(new MansionPiece("entrance",
                    data.position.add(west.getXOffset() * 9, 0, west.getZOffset() * 9), data.rotation));
            data.position = relative(data.position, data.rotation, BlockFace.SOUTH, 16);
        }

        private void traverseWallPiece(List<MansionPiece> pieces, PlacementData data) {
            pieces.add(new MansionPiece(data.wallType, relative(data.position, data.rotation, BlockFace.EAST, 7), data.rotation));
            data.position = relative(data.position, data.rotation, BlockFace.SOUTH, 8);
        }

        private void traverseTurn(List<MansionPiece> pieces, PlacementData data) {
            data.position = relative(data.position, data.rotation, BlockFace.SOUTH, -1);
            pieces.add(new MansionPiece("wall_corner", data.position, data.rotation));
            data.position = relative(data.position, data.rotation, BlockFace.SOUTH, -7);
            data.position = relative(data.position, data.rotation, BlockFace.WEST, -6);
            data.rotation = (data.rotation + 1) & 3;
        }

        private void traverseInnerTurn(List<MansionPiece> pieces, PlacementData data) {
            data.position = relative(data.position, data.rotation, BlockFace.SOUTH, 6);
            data.position = relative(data.position, data.rotation, BlockFace.EAST, 8);
            data.rotation = (data.rotation + 3) & 3;
        }

        private void addRoom1x1(List<MansionPiece> pieces, BlockVector3 roomPosition, int rotation,
                                BlockFace doorDirection, FloorRoomCollection rooms) {
            int pieceRotation = 0;
            String roomType = rooms.get1x1(this.random);
            if (doorDirection != BlockFace.EAST) {
                if (doorDirection == BlockFace.NORTH) {
                    pieceRotation = 3;
                } else if (doorDirection == BlockFace.WEST) {
                    pieceRotation = 2;
                } else if (doorDirection == BlockFace.SOUTH) {
                    pieceRotation = 1;
                } else {
                    roomType = rooms.get1x1Secret(this.random);
                }
            }

            BlockVector3 orientation = zeroPositionWithTransform(new BlockVector3(1, 0, 0), MIRROR_NONE, pieceRotation, 7, 7);
            pieceRotation = (pieceRotation + rotation) & 3;
            orientation = rotateOffset(orientation, rotation);
            pieces.add(new MansionPiece(roomType, roomPosition.add(orientation.x, 0, orientation.z), pieceRotation));
        }

        private void addRoom1x2(List<MansionPiece> pieces, BlockVector3 roomPosition, int rotation, BlockFace roomDirection,
                                BlockFace doorDirection, FloorRoomCollection rooms, boolean stairsRoom) {
            if (roomDirection == null || doorDirection == null) {
                return;
            }
            if (doorDirection == BlockFace.EAST && roomDirection == BlockFace.SOUTH) {
                pieces.add(new MansionPiece(rooms.get1x2SideEntrance(this.random, stairsRoom),
                        relative(roomPosition, rotation, BlockFace.EAST, 1), rotation));
            } else if (doorDirection == BlockFace.EAST && roomDirection == BlockFace.NORTH) {
                pieces.add(new MansionPiece(rooms.get1x2SideEntrance(this.random, stairsRoom),
                        relative(relative(roomPosition, rotation, BlockFace.EAST, 1), rotation, BlockFace.SOUTH, 6), rotation, MIRROR_Z));
            } else if (doorDirection == BlockFace.WEST && roomDirection == BlockFace.NORTH) {
                pieces.add(new MansionPiece(rooms.get1x2SideEntrance(this.random, stairsRoom),
                        relative(relative(roomPosition, rotation, BlockFace.EAST, 7), rotation, BlockFace.SOUTH, 6), (rotation + 2) & 3));
            } else if (doorDirection == BlockFace.WEST && roomDirection == BlockFace.SOUTH) {
                pieces.add(new MansionPiece(rooms.get1x2SideEntrance(this.random, stairsRoom),
                        relative(roomPosition, rotation, BlockFace.EAST, 7), rotation, MIRROR_X));
            } else if (doorDirection == BlockFace.SOUTH && roomDirection == BlockFace.EAST) {
                pieces.add(new MansionPiece(rooms.get1x2SideEntrance(this.random, stairsRoom),
                        relative(roomPosition, rotation, BlockFace.EAST, 1), (rotation + 1) & 3, MIRROR_Z));
            } else if (doorDirection == BlockFace.SOUTH && roomDirection == BlockFace.WEST) {
                pieces.add(new MansionPiece(rooms.get1x2SideEntrance(this.random, stairsRoom),
                        relative(roomPosition, rotation, BlockFace.EAST, 7), (rotation + 1) & 3));
            } else if (doorDirection == BlockFace.NORTH && roomDirection == BlockFace.WEST) {
                pieces.add(new MansionPiece(rooms.get1x2SideEntrance(this.random, stairsRoom),
                        relative(relative(roomPosition, rotation, BlockFace.EAST, 7), rotation, BlockFace.SOUTH, 6), (rotation + 1) & 3, MIRROR_X));
            } else if (doorDirection == BlockFace.NORTH && roomDirection == BlockFace.EAST) {
                pieces.add(new MansionPiece(rooms.get1x2SideEntrance(this.random, stairsRoom),
                        relative(relative(roomPosition, rotation, BlockFace.EAST, 1), rotation, BlockFace.SOUTH, 6), (rotation + 3) & 3));
            } else if (doorDirection == BlockFace.SOUTH && roomDirection == BlockFace.NORTH) {
                pieces.add(new MansionPiece(rooms.get1x2FrontEntrance(this.random, stairsRoom),
                        relative(relative(roomPosition, rotation, BlockFace.EAST, 1), rotation, BlockFace.NORTH, 8), rotation));
            } else if (doorDirection == BlockFace.NORTH && roomDirection == BlockFace.SOUTH) {
                pieces.add(new MansionPiece(rooms.get1x2FrontEntrance(this.random, stairsRoom),
                        relative(relative(roomPosition, rotation, BlockFace.EAST, 7), rotation, BlockFace.SOUTH, 14), (rotation + 2) & 3));
            } else if (doorDirection == BlockFace.WEST && roomDirection == BlockFace.EAST) {
                pieces.add(new MansionPiece(rooms.get1x2FrontEntrance(this.random, stairsRoom),
                        relative(roomPosition, rotation, BlockFace.EAST, 15), (rotation + 1) & 3));
            } else if (doorDirection == BlockFace.EAST && roomDirection == BlockFace.WEST) {
                pieces.add(new MansionPiece(rooms.get1x2FrontEntrance(this.random, stairsRoom),
                        relative(relative(roomPosition, rotation, BlockFace.WEST, 7), rotation, BlockFace.SOUTH, 6), (rotation + 3) & 3));
            } else if (doorDirection == BlockFace.UP && roomDirection == BlockFace.EAST) {
                pieces.add(new MansionPiece(rooms.get1x2Secret(this.random),
                        relative(roomPosition, rotation, BlockFace.EAST, 15), (rotation + 1) & 3));
            } else if (doorDirection == BlockFace.UP && roomDirection == BlockFace.SOUTH) {
                pieces.add(new MansionPiece(rooms.get1x2Secret(this.random),
                        relative(relative(roomPosition, rotation, BlockFace.EAST, 1), rotation, BlockFace.NORTH, 0), rotation));
            }
        }

        private void addRoom2x2(List<MansionPiece> pieces, BlockVector3 roomPosition, int rotation, BlockFace roomDirection,
                                BlockFace doorDirection, FloorRoomCollection rooms) {
            int east = 0;
            int south = 0;
            int pieceRotation = rotation;
            int pieceMirror = MIRROR_NONE;
            if (doorDirection == BlockFace.EAST && roomDirection == BlockFace.SOUTH) {
                east = -7;
            } else if (doorDirection == BlockFace.EAST && roomDirection == BlockFace.NORTH) {
                east = -7;
                south = 6;
                pieceMirror = MIRROR_Z;
            } else if (doorDirection == BlockFace.NORTH && roomDirection == BlockFace.EAST) {
                east = 1;
                south = 14;
                pieceRotation = (rotation + 3) & 3;
            } else if (doorDirection == BlockFace.NORTH && roomDirection == BlockFace.WEST) {
                east = 7;
                south = 14;
                pieceRotation = (rotation + 3) & 3;
                pieceMirror = MIRROR_Z;
            } else if (doorDirection == BlockFace.SOUTH && roomDirection == BlockFace.WEST) {
                east = 7;
                south = -8;
                pieceRotation = (rotation + 1) & 3;
            } else if (doorDirection == BlockFace.SOUTH && roomDirection == BlockFace.EAST) {
                east = 1;
                south = -8;
                pieceRotation = (rotation + 1) & 3;
                pieceMirror = MIRROR_Z;
            } else if (doorDirection == BlockFace.WEST && roomDirection == BlockFace.NORTH) {
                east = 15;
                south = 6;
                pieceRotation = (rotation + 2) & 3;
            } else if (doorDirection == BlockFace.WEST && roomDirection == BlockFace.SOUTH) {
                east = 15;
                pieceMirror = MIRROR_X;
            }

            BlockVector3 position = relative(roomPosition, rotation, BlockFace.EAST, east);
            position = relative(position, rotation, BlockFace.SOUTH, south);
            pieces.add(new MansionPiece(rooms.get2x2(this.random), position, pieceRotation, pieceMirror));
        }

        private void addRoom2x2Secret(List<MansionPiece> pieces, BlockVector3 roomPosition, int rotation, FloorRoomCollection rooms) {
            pieces.add(new MansionPiece(rooms.get2x2Secret(this.random),
                    relative(roomPosition, rotation, BlockFace.EAST, 1), rotation, MIRROR_NONE));
        }

        /**
         * 三楼走廊口的地毯模板需要先按 180° 计算自身原点，再由调用方平移；参考实现用这一步修正
         * 转角处的地毯朝向。
         * <p>
         * The third-floor corridor-start carpet needs its own 180° origin before the caller shifts it;
         * the reference uses this to fix carpet orientation at the corner.
         */
        private BlockVector3 applyTemplateRotationOffset(String templateName, BlockVector3 position, int mansionRotation) {
            JigsawTemplate template = JigsawTemplates.require(TEMPLATE_PREFIX + templateName);
            BlockVector3 localOffset = zeroPositionWithTransform(new BlockVector3(0, 0, 0), MIRROR_NONE, 2,
                    template.getSizeX(), template.getSizeZ());
            BlockVector3 adjusted = relative(position, mansionRotation, BlockFace.EAST, localOffset.x);
            return relative(adjusted, mansionRotation, BlockFace.SOUTH, localOffset.z);
        }
    }

    private static final class PlacementData {
        private int rotation;
        private BlockVector3 position;
        private String wallType;
    }

    private record IntPos(int x, int y) {
    }

    /**
     * 网格格子：越界读取返回固定值，避免每次调用都判边界。
     * <p>
     * Grid of cells: out-of-bounds reads return a fixed value so callers need no bounds checks.
     */
    private static final class SimpleGrid {
        private final int[][] grid;
        private final int width;
        private final int height;
        private final int valueIfOutside;

        private SimpleGrid(int width, int height, int valueIfOutside) {
            this.width = width;
            this.height = height;
            this.valueIfOutside = valueIfOutside;
            this.grid = new int[width][height];
        }

        private void set(int x, int y, int value) {
            if (x >= 0 && x < this.width && y >= 0 && y < this.height) {
                this.grid[x][y] = value;
            }
        }

        private void set(int x0, int y0, int x1, int y1, int value) {
            for (int y = y0; y <= y1; y++) {
                for (int x = x0; x <= x1; x++) {
                    this.set(x, y, value);
                }
            }
        }

        private int get(int x, int y) {
            return x >= 0 && x < this.width && y >= 0 && y < this.height ? this.grid[x][y] : this.valueIfOutside;
        }

        private void setIf(int x, int y, int ifValue, int value) {
            if (this.get(x, y) == ifValue) {
                this.set(x, y, value);
            }
        }

        private boolean edgesTo(int x, int y, int value) {
            return this.get(x - 1, y) == value || this.get(x + 1, y) == value
                    || this.get(x, y + 1) == value || this.get(x, y - 1) == value;
        }
    }
}
