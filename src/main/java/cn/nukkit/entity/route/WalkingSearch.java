package cn.nukkit.entity.route;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockFlowable;
import cn.nukkit.block.BlockSnowLayer;
import cn.nukkit.block.BlockTypes;
import cn.nukkit.entity.EntityWalking;
import cn.nukkit.entity.route.GridSearch.Step;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.utils.Hash;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;

import java.util.ArrayList;
import java.util.Collections;

final class WalkingSearch {
    private static final int LIMIT = 100;
    private static final int BLOCKED = Integer.MIN_VALUE;
    private static final int UNKNOWN = Integer.MAX_VALUE;

    final Level level;
    final Vector3 origin;
    final Vector3 goal;
    private final double radius;
    private final double height;
    private final WalkerRouteFinder route;
    private Long2LongOpenHashMap versions;
    ArrayList<Node> result;

    WalkingSearch(WalkerRouteFinder route, Vector3 start, Vector3 end) {
        this.route = route;
        level = route.getLevel();
        origin = new Vector3(start.x, start.y, start.z);
        goal = new Vector3(end.x, end.y, end.z);
        EntityWalking entity = route.getEntity();
        radius = entity.getWidth() * entity.getScale() * 0.5;
        height = entity.getHeight() * entity.getScale();
    }

    void run() {
        BlockVector3 end = goal.asBlockVector3();
        GridSearch search = new GridSearch(cell -> {
            int dx = Math.abs(end.x - cell.x);
            int dz = Math.abs(end.z - cell.z);
            return 10 * Math.max(dx, dz) + 4 * Math.min(dx, dz);
        });
        versions = new Long2LongOpenHashMap(2);
        Long2IntOpenHashMap floors = new Long2IntOpenHashMap();
        floors.defaultReturnValue(UNKNOWN);
        search.offer(origin.asBlockVector3(), null, 0);
        for (int i = 0; i <= LIMIT && !route.isInterrupted(); i++) {
            Step step = search.poll();
            if (step == null) {
                break;
            }
            if (step.cell().equals(end)) {
                result = path(step);
                return;
            }
            if (level.getProvider() == null) {
                break;
            }
            expand(step, search, floors);
        }
        result = new ArrayList<>();
    }

    private void expand(Step step, GridSearch search, Long2IntOpenHashMap floors) {
        BlockVector3 cell = step.cell();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                boolean diagonal = dx != 0 && dz != 0;
                if (diagonal && (floor(cell.add(dx, 0, 0), floors) != cell.y
                        || floor(cell.add(0, 0, dz), floors) != cell.y)) {
                    continue;
                }
                BlockVector3 next = cell.add(dx, 0, dz);
                int y = floor(next, floors);
                if (y == BLOCKED || diagonal && y != cell.y || y > cell.y && !fits(cell, y)) {
                    continue;
                }
                next.y = y;
                search.offer(next, step, step.cost() + (diagonal ? 14 : 10));
            }
        }
    }

    private int floor(BlockVector3 cell, Long2IntOpenHashMap floors) {
        long key = Hash.hashBlock(cell.x, cell.y, cell.z);
        int y = floors.get(key);
        if (y == UNKNOWN) {
            y = findFloor(cell);
            floors.put(key, y);
        }
        return y;
    }

    boolean terrainChanged() {
        for (var it = versions.long2LongEntrySet().fastIterator(); it.hasNext();) {
            var entry = it.next();
            long key = entry.getLongKey();
            BaseFullChunk chunk = level.getChunkIfLoaded(Level.getHashX(key), Level.getHashZ(key));
            if (chunk == null || !chunk.isGenerated() || chunk.getModificationVersion() != entry.getLongValue()) {
                return true;
            }
        }
        return false;
    }

    private BaseFullChunk loadedChunk(int x, int z) {
        BaseFullChunk chunk = level.getChunkIfLoaded(x, z);
        if (chunk == null || !chunk.isGenerated()) {
            return null;
        }
        versions.putIfAbsent(Level.chunkHash(x, z), chunk.getModificationVersion());
        return chunk;
    }

    private int findFloor(BlockVector3 cell) {
        BaseFullChunk chunk = loadedChunk(cell.getChunkX(), cell.getChunkZ());
        if (chunk == null) {
            return BLOCKED;
        }
        int min = Math.max(level.getMinBlockY(), cell.y - 4);
        for (int y = Math.min(level.getMaxBlockY(), cell.y); y >= min; y--) {
            int id = chunk.getBlockId(cell.x & 15, y, cell.z & 15);
            if (id == Block.AIR) {
                continue;
            }
            if (Block.isLava(id) || id == Block.CACTUS || Block.isFence(id) || BlockTypes.isWall(id)) {
                return BLOCKED;
            }
            int passable = Block.passableState(id);
            if (passable == 1 || passable < 0 && level.getBlock(chunk, cell.x, y, cell.z, false).canPassThrough()) {
                continue;
            }
            if (Math.max(cell.y, y + 1) + height > level.getMaxBlockY() + 1) {
                return BLOCKED;
            }
            if (Block.isFenceGate(id)) {
                return BLOCKED;
            }
            if (chunk.getBlockId(cell.x & 15, y + 1, cell.z & 15) != Block.AIR) {
                Block above = level.getBlock(chunk, cell.x, y + 1, cell.z, false);
                if (!(above instanceof BlockFlowable) && !(above instanceof BlockSnowLayer && above.isTransparent())) {
                    return BLOCKED;
                }
            }
            return fits(cell, y + 1) ? y + 1 : BLOCKED;
        }
        return BLOCKED;
    }

    private boolean fits(BlockVector3 cell, int feet) {
        double x = cell.x + 0.5, z = cell.z + 0.5;
        if (radius > 0.5 && !loadedFootprint(x, z)) {
            return false;
        }
        // 下落时整段都必须有净空。空实体参数避免工作线程读取实体当前区块。
        // Check the whole drop. Omit the entity hint to avoid reading a moving chunk pointer.
        double top = Math.max(cell.y, feet) + height;
        return !level.hasCollision(null, new SimpleAxisAlignedBB(x - radius, feet, z - radius,
                x + radius, top, z + radius), false);
    }

    private boolean loadedFootprint(double x, double z) {
        for (int cx = (int) Math.floor(x - radius) >> 4; cx <= (int) Math.floor(x + radius) >> 4; cx++) {
            for (int cz = (int) Math.floor(z - radius) >> 4; cz <= (int) Math.floor(z + radius) >> 4; cz++) {
                if (loadedChunk(cx, cz) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    private ArrayList<Node> path(Step step) {
        ArrayList<Node> nodes = new ArrayList<>();
        if (!goal.equals(origin)) {
            nodes.add(new Node(goal));
        }
        Step child = step;
        for (Step p = step.parent(); p != null && p.parent() != null; p = p.parent()) {
            BlockVector3 a = p.parent().cell(), b = p.cell(), c = child.cell();
            if (a.y != b.y || b.y != c.y || b.x - a.x != c.x - b.x || b.z - a.z != c.z - b.z) {
                nodes.add(new Node(b.add(0.5, 0, 0.5)));
            }
            child = p;
        }
        nodes.add(new Node(origin));
        Collections.reverse(nodes);
        for (int i = 1; i < nodes.size(); i++) {
            nodes.get(i).setParent(nodes.get(i - 1));
        }
        return nodes;
    }
}
