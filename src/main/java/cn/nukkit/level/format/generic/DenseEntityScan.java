package cn.nukkit.level.format.generic;

import cn.nukkit.entity.Entity;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.utils.collection.nb.Long2ObjectNonBlockingMap;

import java.util.Arrays;
import java.util.Iterator;

/** Ordered broad phase for small, repeated nearby queries on the primary thread. */
final class DenseEntityScan {
    static final int MASK_THRESHOLD = 128;
    private static final int DELAY = 16;
    private static final int MAX_DELAY = 2048;
    private final Entity[] order;
    private final SimpleAxisAlignedBB[] bounds;
    private final long[] cells;
    private SimpleAxisAlignedBB.HorizontalStamp stamp;
    private boolean buildFailed;
    private int delay = DELAY;
    private int backoff = DELAY;
    private int uses;

    private DenseEntityScan(Entity[] order) {
        this.order = order;
        // Below the mask threshold, an ordered array alone saves the cost of
        // traversing empty hash slots. Never register bounds watchers there.
        this.bounds = order.length < MASK_THRESHOLD ? null : new SimpleAxisAlignedBB[order.length];
        this.cells = order.length < MASK_THRESHOLD ? null : new long[((order.length + 63) >>> 6) * 32];
    }

    static DenseEntityScan capture(Long2ObjectNonBlockingMap<Entity> map, int size) {
        Entity[] order = new Entity[size];
        Iterator<Entity> it = map.readOnlyValueIterator();
        for (int i = 0; i < order.length; i++) {
            if (!it.hasNext()) return null;
            order[i] = it.next();
        }
        return it.hasNext() ? null : new DenseEntityScan(order);
    }

    /** Return the next free offset, or -1 to retry with the ordinary iterator. */
    int collect(SimpleAxisAlignedBB box, Entity except, Entity[] target, int offset) {
        if (cells == null) return scanLive(box, except, target, offset);
        if (stamp != null && (!stamp.valid() || !sameBoxes())) {
            stamp = null;
            // Do not keep rebuilding the spatial filter in a moving crowd.
            backoff = uses < DELAY ? Math.min(MAX_DELAY, backoff * 4) : DELAY;
            delay = backoff;
        }
        if (stamp == null) {
            if (delay > 0) {
                delay--;
                // Skip redundant scans until retry. A new map revision gets a fresh capture.
                return buildFailed ? -1 : scanLive(box, except, target, offset);
            }
            if (!build()) return -1;
        }
        int x = (int) Math.floor(box.getMinX()), z = (int) Math.floor(box.getMinZ());
        int dx = (int) Math.floor(box.getMaxX()) - x;
        int dz = (int) Math.floor(box.getMaxZ()) - z;
        // Bound both loops even if the caller changed the query after admission.
        if (dx < 0 || dx > 4 || dz < 0 || dz > 4) return -1;
        int count = offset;
        // A word covers 64 successive iteration slots. Scanning low bits first
        // preserves map order even across the key-zero slot and word boundaries.
        for (int base = 0, first = 0; base < cells.length; base += 32, first += 64) {
            long xs = 0, zs = 0;
            for (int i = 0; i <= dx; i++) xs |= cells[base + ((x + i) & 15)];
            for (int i = 0; i <= dz; i++) zs |= cells[base + 16 + ((z + i) & 15)];
            for (long bits = xs & zs; bits != 0; bits &= bits - 1) {
                int slot = first + Long.numberOfTrailingZeros(bits);
                Entity e = order[slot];
                if (e == except || !bounds[slot].intersectsWith(box)) continue;
                if (count == target.length) {
                    Arrays.fill(target, offset, count, null);
                    return -1;
                }
                target[count++] = e;
            }
        }
        if (!stamp.valid()) {
            Arrays.fill(target, offset, count, null);
            return -1;
        }
        if (uses < DELAY) uses++;
        return count;
    }

    static int collectCold(Long2ObjectNonBlockingMap<Entity> map, SimpleAxisAlignedBB box,
                           Entity except, Entity[] target, int offset) {
        Iterator<Entity> it = map.readOnlyValueIterator();
        int count = offset;
        while (it.hasNext()) {
            count = appendLive(it.next(), box, except, target, offset, count);
            if (count < 0) return -1;
        }
        return count;
    }

    // Membership can be stable even when boxes move after every query.
    private int scanLive(SimpleAxisAlignedBB box, Entity except, Entity[] target, int offset) {
        int count = offset;
        for (Entity e : order) {
            count = appendLive(e, box, except, target, offset, count);
            if (count < 0) return -1;
        }
        return count;
    }

    private static int appendLive(Entity e, SimpleAxisAlignedBB box, Entity except,
                                  Entity[] target, int offset, int count) {
        if (e == except) return count;
        AxisAlignedBB raw = e.boundingBox;
        if (raw != null && raw.getClass() == SimpleAxisAlignedBB.class) {
            if (!raw.intersectsWith(box)) return count;
            if (count < target.length) {
                target[count] = e;
                return count + 1;
            }
        }
        // Retry overflow or a custom callback with the original traversal.
        Arrays.fill(target, offset, count, null);
        return -1;
    }

    private boolean sameBoxes() {
        // Entity.boundingBox is public. Replacing the whole object bypasses setters.
        for (int i = 0; i < order.length; i++) {
            if (order[i].boundingBox != bounds[i]) return false;
        }
        return true;
    }

    private boolean build() {
        Arrays.fill(cells, 0);
        var next = new SimpleAxisAlignedBB.HorizontalStamp();
        for (int i = 0; i < order.length; i++) {
            AxisAlignedBB raw = order[i].boundingBox;
            if (raw == null || raw.getClass() != SimpleAxisAlignedBB.class) {
                // User-defined intersections can mutate the map during iteration.
                buildFailed = true;
                delay = MAX_DELAY;
                return false;
            }
            SimpleAxisAlignedBB b = (SimpleAxisAlignedBB) raw;
            bounds[i] = b;
            b.watchHorizontalBounds(next);
            int base = (i >>> 6) * 32;
            mark(base, 1L << i, b.getMinX(), b.getMaxX());
            mark(base + 16, 1L << i, b.getMinZ(), b.getMaxZ());
        }
        buildFailed = false;
        uses = 0;
        stamp = next;
        return next.valid();
    }

    // Fold one-block cells modulo the chunk width. Including both endpoints
    // and wrapping cross-boundary boxes only admits extra exact tests.
    private void mark(int offset, long bit, double lo, double hi) {
        if (!(lo <= hi && lo >= Integer.MIN_VALUE && hi <= Integer.MAX_VALUE && hi - lo < 15)) {
            for (int i = 0; i < 16; i++) cells[offset + i] |= bit;
            return;
        }
        int first = (int) Math.floor(lo), span = (int) Math.floor(hi) - first;
        for (int i = 0; i <= span; i++) cells[offset + ((first + i) & 15)] |= bit;
    }
}
