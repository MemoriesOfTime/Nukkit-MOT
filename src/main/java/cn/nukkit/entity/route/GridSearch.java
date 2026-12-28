package cn.nukkit.entity.route;

import cn.nukkit.math.BlockVector3;
import cn.nukkit.utils.Hash;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.function.ToIntFunction;

final class GridSearch {
    record Step(BlockVector3 cell, Step parent, int cost) {}

    private final Long2ObjectOpenHashMap<Step> best = new Long2ObjectOpenHashMap<>();
    private final PriorityQueue<Step> open;

    GridSearch(ToIntFunction<BlockVector3> estimate) {
        open = new PriorityQueue<>(Comparator
                .comparingInt((Step step) -> step.cost + estimate.applyAsInt(step.cell))
                .thenComparingInt(step -> -step.cost));
    }

    void offer(BlockVector3 cell, Step parent, int cost) {
        long key = Hash.hashBlock(cell.x, cell.y, cell.z);
        Step old = best.get(key);
        if (old == null || cost < old.cost) {
            Step step = new Step(cell, parent, cost);
            best.put(key, step);
            open.add(step);
        }
    }

    Step poll() {
        // PriorityQueue 不会为原地改价的节点重新排序，取出时跳过旧条目。
        // Skip superseded entries instead of changing a queued priority in place.
        while (!open.isEmpty()) {
            Step step = open.remove();
            BlockVector3 cell = step.cell;
            if (best.get(Hash.hashBlock(cell.x, cell.y, cell.z)) == step) {
                return step;
            }
        }
        return null;
    }
}
