package cn.nukkit.entity.route;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.block.BlockTypes;
import cn.nukkit.entity.EntityFlying;
import cn.nukkit.entity.route.GridSearch.Step;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.Vector3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class FlightPath {
    private static final int SEARCH_LIMIT = 512;
    private static final int MAX_SEGMENT = 4;
    private static final int STALL_LIMIT = 10;
    private static final BlockFace[] DIRECTIONS = BlockFace.values();

    private final Vector3 target;
    private final List<Vector3> path;
    private Vector3 waypoint;
    private int index;
    private double bestDistance = Double.POSITIVE_INFINITY;
    private int stalledTicks;

    private FlightPath(Step node, Map<BlockVector3, Vector3> targets, double offset) {
        path = new ArrayList<>();
        BlockVector3 end = node.cell();
        for (Step step = node; step != null; step = step.parent()) {
            end = step.cell();
            path.add(end.add(0.5, offset, 0.5));
        }
        target = targets.get(end);
    }

    FlightPath(FlightPath cached) {
        target = cached.target.clone();
        path = cached.path;
    }

    public Vector3 target() {
        return target;
    }

    public boolean arrived(EntityFlying flyer) {
        return index == path.size() - 1 && flyer.distanceSquared(path.get(index)) <= 0.16;
    }

    /**
     * 从所有候选停靠格反向搜索到飞行实体，封闭的近处目标不会阻止尝试其他目标。
     * <p>
     * Search backwards from all landing cells so a sealed nearby target cannot mask another route.
     */
    public static FlightPath plan(EntityFlying flyer, Map<BlockVector3, Vector3> targets) {
        if (targets.isEmpty() || !fitsCell(flyer)) {
            return null;
        }
        BlockVector3 start = flyer.asBlockVector3();
        GridSearch search = new GridSearch(start::distanceManhattan);
        for (BlockVector3 cell : targets.keySet()) {
            search.offer(cell, null, 0);
        }
        for (int i = 0; i < SEARCH_LIMIT; i++) {
            Step step = search.poll();
            if (step == null) {
                break;
            }
            if (!isFree(flyer.level, step.cell())) {
                continue;
            }
            if (step.cell().equals(start)) {
                return new FlightPath(step, targets, offset(flyer));
            }
            for (BlockFace direction : DIRECTIONS) {
                search.offer(step.cell().getSide(direction), step, step.cost() + 1);
            }
        }
        return null;
    }

    public Vector3 waypoint(EntityFlying flyer) {
        FullChunk chunk = flyer.level.getChunkIfLoaded(target.getChunkX(), target.getChunkZ());
        if (chunk == null || !chunk.isGenerated()) {
            return null;
        }
        Vector3 next = path.get(index);
        if (index < path.size() - 1 && flyer.distanceSquared(next) <= 0.01) {
            bestDistance = Double.POSITIVE_INFINITY;
            waypoint = null;
            next = path.get(++index);
            // 仅在整个包围盒都能通过时抄近路，防止斜穿墙角。
            // Only shortcut when the whole swept box fits, including at corners.
            while (index + 1 < path.size()) {
                Vector3 candidate = path.get(index + 1);
                if (flyer.distanceSquared(candidate) > MAX_SEGMENT * MAX_SEGMENT || !clear(flyer, candidate)) {
                    break;
                }
                next = candidate;
                index++;
            }
        }
        double distance = flyer.distanceSquared(next);
        if (distance < bestDistance || distance <= 0.01) {
            bestDistance = distance;
            stalledTicks = 0;
        } else if (++stalledTicks >= STALL_LIMIT) {
            return null;
        }
        if (distance > MAX_SEGMENT * MAX_SEGMENT || !clear(flyer, next)) {
            return null;
        }
        // 路径共享，但不能把可变的坐标暴露给其他实体。
        // Keep mutable waypoint coordinates private to each follower of a shared path.
        if (waypoint == null) {
            waypoint = next.clone();
        }
        return waypoint;
    }

    static double offset(EntityFlying flyer) {
        AxisAlignedBB box = flyer.getBoundingBox();
        return Math.min(0.25, (1 - (box.getMaxY() - box.getMinY())) * 0.5);
    }

    public static boolean fitsCell(EntityFlying flyer) {
        AxisAlignedBB box = flyer.getBoundingBox();
        return box.getMaxX() - box.getMinX() <= 1 && box.getMaxZ() - box.getMinZ() <= 1
                && box.getMaxY() - box.getMinY() <= 1;
    }

    static boolean clear(EntityFlying flyer, Vector3 end) {
        AxisAlignedBB box = flyer.getBoundingBox();
        if (end != flyer) {
            box = box.addCoord(end.x - flyer.x, end.y - flyer.y, end.z - flyer.z);
        }
        BlockVector3 cell = new BlockVector3();
        for (cell.x = (int) Math.floor(box.getMinX()); cell.x < box.getMaxX(); cell.x++) {
            for (cell.z = (int) Math.floor(box.getMinZ()); cell.z < box.getMaxZ(); cell.z++) {
                if (!clearColumn(flyer.level, cell, box)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean clearColumn(Level level, BlockVector3 cell, AxisAlignedBB box) {
        for (cell.y = (int) Math.floor(box.getMinY()); cell.y < box.getMaxY(); cell.y++) {
            if (!isFree(level, cell)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isFree(Level level, BlockVector3 cell) {
        if (cell.y < level.getMinBlockY() || cell.y > level.getMaxBlockY()) {
            return false;
        }
        BaseFullChunk chunk = level.getChunkIfLoaded(cell.getChunkX(), cell.getChunkZ());
        if (chunk == null || !chunk.isGenerated()) {
            return false;
        }
        // 边界格的火焰检测会跨区块，单个区块的版本无法保证结果有效。
        // Border cells depend on fire in adjacent chunks with independent revisions.
        int x = cell.x & 15, z = cell.z & 15;
        if (x == 0 || x == 15 || z == 0 || z == 15) {
            return checkCell(level, chunk, cell);
        }
        FlightNavigation.Terrain terrain = level.getFlightNavigation().terrain(chunk);
        int key = cell.y << 8 | z << 4 | x;
        byte cached = terrain.clearance.get(key);
        if (cached != 0) {
            return cached > 0;
        }
        boolean free = checkCell(level, chunk, cell);
        terrain.clearance.put(key, (byte) (free ? 1 : -1));
        return free;
    }

    private static boolean checkCell(Level level, FullChunk chunk, BlockVector3 cell) {
        int x = cell.x & 15, y = cell.y, z = cell.z & 15;
        int id = chunk.getBlockId(x, y, z);
        if (Block.isWater(id) || Block.isLava(id) || id == BlockID.FIRE || id == BlockID.SOUL_FIRE
                || id == BlockID.WITHER_ROSE || id == BlockID.POWDER_SNOW || id == BlockID.COBWEB
                || id == BlockID.BUBBLE_COLUMN || chunk.getBlockId(x, y, z, 1) != BlockID.AIR) {
            return false;
        }
        int below = y == level.getMinBlockY() ? BlockID.AIR : chunk.getBlockId(x, y - 1, z);
        if (Block.isFence(below) || Block.isFenceGate(below) || BlockTypes.isWall(below)) {
            return false;
        }
        int passable = Block.passableState(id);
        if (passable == 0 || passable < 0 && !level.getBlock(chunk, cell.x, y, cell.z, 0, false).canPassThrough()) {
            return false;
        }
        return !nearFire(level, chunk, cell);
    }

    // CollisionHelper 对火焰的动态碰撞检测会将飞行实体的包围盒向外扩半格。
    // CollisionHelper expands the flyer's box by half a block for dynamic fire collisions.
    private static boolean nearFire(Level level, FullChunk chunk, BlockVector3 cell) {
        BlockVector3 column = new BlockVector3();
        column.y = Math.max(cell.y - 1, level.getMinBlockY());
        int high = Math.min(cell.y + 1, level.getMaxBlockY());
        for (column.x = cell.x - 1; column.x <= cell.x + 1; column.x++) {
            for (column.z = cell.z - 1; column.z <= cell.z + 1; column.z++) {
                boolean local = column.getChunkX() == cell.getChunkX() && column.getChunkZ() == cell.getChunkZ();
                FullChunk area = local ? chunk : level.getChunkIfLoaded(column.getChunkX(), column.getChunkZ());
                if ((local || area != null && area.isGenerated()) && burning(area, column, high)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean burning(FullChunk chunk, BlockVector3 column, int high) {
        for (int y = column.y; y <= high; y++) {
            int id = chunk.getBlockId(column.x & 15, y, column.z & 15);
            if (id == BlockID.FIRE || id == BlockID.SOUL_FIRE) {
                return true;
            }
        }
        return false;
    }
}
