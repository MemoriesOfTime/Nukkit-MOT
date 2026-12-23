package cn.nukkit.level.format.generic;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityRideable;
import cn.nukkit.level.format.EntityPresenceIndex;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.utils.collection.nb.Long2ObjectNonBlockingMap;

import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Typed presence cache over a chunk's existing entity map. Membership mutations invalidate the
 * cache, including the public Map API and mutable views. Iteration remains the backing map's
 * weakly consistent order. The player target snapshot retains that exact backing-map order
 * and is invalidated even by non-player writes that can rehash the backing map.
 */
final class PickupEntityIndex extends AbstractMap<Long, Entity> implements ConcurrentMap<Long, Entity>, EntityPresenceIndex {
    private static final int MIN_ORDER_SIZE = 16;
    private static final int ORDER_WARMUP = 16;
    private static final int MAX_DENSE_SIZE = 4096;
    private static final int KIND_ITEM = 1;
    private static final int KIND_PICKUP_OTHER = 2;
    private static final int KIND_ANY_PICKUP = KIND_ITEM | KIND_PICKUP_OTHER;
    private static final int KIND_RIDEABLE = 4;
    private static final int KIND_ANY = 8;
    private static final int ALL_KINDS = KIND_ANY_PICKUP | KIND_RIDEABLE | KIND_ANY;

    private final Long2ObjectNonBlockingMap<Entity> backing;
    private final AtomicLong delegatedRevision;
    private final boolean cacheable;
    private final Long2ObjectNonBlockingMap<Entity>.ValueIndex rideables;
    private final AtomicInteger writers = new AtomicInteger();
    private record Presence(long revision, int kinds) { }

    private volatile Presence cached;
    private record Players(long revision, List<Player> values) { }
    private volatile Players cachedPlayers;
    private record Nearby(long revision, WeakReference<DenseEntityScan> scan) { }
    private volatile Nearby cachedNearby;
    private long lastNearbyProbe;
    private int nearbyWarmup;
    private volatile Collection<Entity> valuesView;
    private volatile Set<Long> keySetView;
    private volatile Set<Entry<Long, Entity>> entrySetView;

    PickupEntityIndex(Long2ObjectNonBlockingMap<Entity> backing) {
        this.backing = backing;
        if (backing.getClass() == Long2ObjectNonBlockingMap.class) {
            this.cacheable = backing.trackModifications();
            this.delegatedRevision = null;
        } else {
            // 子类可能委托给其他存储，只能检测经本视图的写入，不能跨查询复用缓存。
            this.cacheable = false;
            this.delegatedRevision = new AtomicLong(1);
        }
        this.rideables = cacheable ? backing.new ValueIndex(EntityRideable.class) : null;
    }

    Long2ObjectNonBlockingMap<Entity> backing() {
        return backing;
    }

    private long stableVersion() {
        if (writers.get() != 0) return 0;
        return delegatedRevision == null ? backing.getModificationVersion() : delegatedRevision.get();
    }

    @Override
    public List<Player> playersInIterationOrder() {
        Players players = cachedPlayers;
        long stamp = stableVersion();
        if (stamp == 0) return null;
        if (players != null && players.revision == stamp) return players.values;
        ArrayList<Player> found = null;
        for (Entity entity : backing.values()) {
            if (entity instanceof Player player) {
                if (found == null) found = new ArrayList<>();
                found.add(player);
            }
        }
        List<Player> values = found == null ? List.of() : List.copyOf(found);
        if (!cacheable) return stableVersion() == stamp ? values : null;
        Players snapshot = new Players(stamp, values);
        cachedPlayers = snapshot;
        if (stableVersion() != stamp) {
            if (cachedPlayers == snapshot) cachedPlayers = null;
            return null;
        }
        return values;
    }

    @Override
    public boolean hasAnyEntities() {
        return hasKind(KIND_ANY);
    }

    @Override
    public boolean hasPickupEntities(boolean itemsOnly) {
        return hasKind(itemsOnly ? KIND_ITEM : KIND_ANY_PICKUP);
    }

    @Override
    public boolean hasRideableEntities() {
        return hasKind(KIND_RIDEABLE);
    }

    void scheduleUpdates() {
        if (!hasAnyEntities()) return;
        if (delegatedRevision == null) {
            backing.values().forEach(Entity::scheduleUpdate);
        } else {
            for (Entity entity : backing.values()) entity.scheduleUpdate();
        }
    }

    int collectNearby(SimpleAxisAlignedBB box, Entity except, Entity[] target, int offset) {
        if (!cacheable) return -1;
        long stamp = stableVersion();
        // A map tracked since creation cannot contain more entries than completed writes.
        if (stamp <= MIN_ORDER_SIZE) return -1;
        Server server = Server.getInstance();
        if (server == null || !server.isPrimaryThread()) return -1;
        if (!(box.getMinX() <= box.getMaxX() && box.getMinZ() <= box.getMaxZ()
                && box.getMaxX() - box.getMinX() <= 4 && box.getMaxZ() - box.getMinZ() <= 4)
                || box.getMinX() < Integer.MIN_VALUE || box.getMaxX() > Integer.MAX_VALUE
                || box.getMinZ() < Integer.MIN_VALUE || box.getMaxZ() > Integer.MAX_VALUE) return -1;
        if (lastNearbyProbe != stamp) {
            lastNearbyProbe = stamp;
            nearbyWarmup = 1;
            int size = backing.size();
            if (size < DenseEntityScan.MASK_THRESHOLD || size > MAX_DENSE_SIZE) return -1;
            // Keep the first pass on the native iterator. A changing map may
            // never qualify for a snapshot, even in a very busy chunk.
            int count = DenseEntityScan.collectCold(backing, box, except, target, offset);
            return verifyNearby(stamp, target, offset, count);
        }
        Nearby cached = cachedNearby;
        DenseEntityScan scan = cached != null && cached.revision == stamp ? cached.scan.get() : null;
        if (scan == null) {
            int size = backing.size();
            if (size < MIN_ORDER_SIZE || size > MAX_DENSE_SIZE) return -1;
            // Small chunks only merit a snapshot after repeated reads without a write.
            if (size < DenseEntityScan.MASK_THRESHOLD && nearbyWarmup < ORDER_WARMUP) {
                nearbyWarmup++;
                return -1;
            }
            scan = DenseEntityScan.capture(backing, size);
            if (scan == null || stableVersion() != stamp) return -1;
            // Direct writes to the backing map can bypass endWrite. Never pin departed entities.
            cachedNearby = new Nearby(stamp, new WeakReference<>(scan));
        }
        int count = scan.collect(box, except, target, offset);
        return verifyNearby(stamp, target, offset, count);
    }

    private int verifyNearby(long stamp, Entity[] target, int offset, int count) {
        if (count >= offset && stableVersion() != stamp) {
            Arrays.fill(target, offset, count, null);
            return -1;
        }
        return count;
    }

    Iterator<Entity> readOnlyNativeIterator() {
        if (delegatedRevision != null) return null;
        Presence present = cached;
        long stamp = backing.getModificationVersion();
        if (present != null && present.kinds == 0 && present.revision == stamp) return Collections.emptyIterator();
        Iterator<Entity> entities = backing.readOnlyValueIterator();
        if (!entities.hasNext() && cacheable && stamp != 0 && stableVersion() == stamp) {
            cached = new Presence(stamp, 0);
        }
        return entities;
    }

    Iterator<Entity> rideableCandidates() {
        return rideables == null ? values().iterator() : rideables.candidates();
    }

    private boolean hasKind(int mask) {
        Presence present = cached;
        long stamp = stableVersion();
        if (stamp == 0) return true;
        if (present != null && present.revision == stamp) return (present.kinds & mask) != 0;
        // 并发写入时计数可能滞后，非零可跳过分类，零仍需核对实际内容。
        if (mask == KIND_ANY && !backing.isEmpty()) return true;
        int kinds = 0;
        for (Entity entity : backing.values()) {
            kinds |= KIND_ANY;
            if (FullChunk.isPickupEntity(entity, true)) kinds |= KIND_ITEM;
            else if (FullChunk.isPickupEntity(entity, false)) kinds |= KIND_PICKUP_OTHER;
            if (entity instanceof EntityRideable) kinds |= KIND_RIDEABLE;
            if (kinds == ALL_KINDS) break;
        }
        // A concurrent insertion may have been missed by the weakly consistent iterator.
        // In-flight/changing membership means "possibly present", never a false empty result.
        if (stableVersion() != stamp) return true;
        if (cacheable) cached = new Presence(stamp, kinds);
        return (kinds & mask) != 0;
    }

    private void beginWrite() {
        // 原生映射已经跟踪单次写入，包括直接修改底层映射的情况。
        if (delegatedRevision != null) writers.incrementAndGet();
    }

    private void endWrite() {
        if (delegatedRevision != null) {
            delegatedRevision.incrementAndGet();
            writers.decrementAndGet();
        }
        if (cachedNearby != null) cachedNearby = null;
        // Release snapshots holding departing players even if nobody searches this chunk again.
        Players players = cachedPlayers;
        if (players != null && !players.values.isEmpty()) cachedPlayers = null;
    }

    void addEntity(Entity entity) {
        long id = entity.getId();
        if (delegatedRevision != null) {
            put(id, entity);
            return;
        }
        try { backing.put(id, entity); }
        finally { endWrite(); }
    }

    void removeEntity(long id) {
        if (delegatedRevision != null) {
            remove(id);
            return;
        }
        try { backing.remove(id); }
        finally { endWrite(); }
    }

    @Override
    public int size() {
        return backing.size();
    }

    @Override
    public Entity get(Object key) {
        return backing.get(key);
    }

    @Override
    public boolean containsKey(Object key) {
        return backing.containsKey(key);
    }

    @Override
    public Entity put(Long key, Entity value) {
        beginWrite();
        try { return backing.put(key, value); }
        finally { endWrite(); }
    }

    @Override
    public Entity remove(Object key) {
        beginWrite();
        try { return backing.remove(key); }
        finally { endWrite(); }
    }

    @Override
    public void putAll(Map<? extends Long, ? extends Entity> map) {
        // 遍历来源映射时插件可能重入，此时底层尚未开始单次写入。
        // Source iteration may call back into the index between individual native writes.
        writers.incrementAndGet();
        try { backing.putAll(map); }
        finally {
            if (delegatedRevision == null) writers.decrementAndGet();
            endWrite();
        }
    }

    @Override
    public void clear() {
        beginWrite();
        try { backing.clear(); }
        finally { endWrite(); }
    }

    @Override
    public Entity putIfAbsent(Long key, Entity value) {
        beginWrite();
        try { return backing.putIfAbsent(key, value); }
        finally { endWrite(); }
    }

    @Override
    public boolean remove(Object key, Object value) {
        beginWrite();
        try { return backing.remove(key, value); }
        finally { endWrite(); }
    }

    @Override
    public Entity replace(Long key, Entity value) {
        beginWrite();
        try { return backing.replace(key, value); }
        finally { endWrite(); }
    }

    @Override
    public boolean replace(Long key, Entity oldValue, Entity newValue) {
        beginWrite();
        try { return backing.replace(key, oldValue, newValue); }
        finally { endWrite(); }
    }

    private <T> Iterator<T> trackedIterator(Iterator<T> iterator) {
        return new Iterator<>() {
            @Override public boolean hasNext() { return iterator.hasNext(); }
            @Override public T next() { return iterator.next(); }
            @Override public void remove() {
                beginWrite();
                try { iterator.remove(); }
                finally { endWrite(); }
            }
        };
    }

    @Override
    public Collection<Entity> values() {
        Collection<Entity> view = this.valuesView;
        if (view != null) {
            return view;
        }
        return this.valuesView = new AbstractCollection<>() {
            @Override public int size() { return backing.size(); }
            @Override public boolean contains(Object value) { return backing.containsValue(value); }
            @Override public void clear() { PickupEntityIndex.this.clear(); }
            @Override public Iterator<Entity> iterator() {
                if (!hasAnyEntities()) return Collections.emptyIterator();
                return trackedIterator(backing.values().iterator());
            }
        };
    }

    @Override
    public Set<Long> keySet() {
        Set<Long> view = this.keySetView;
        if (view != null) {
            return view;
        }
        return this.keySetView = new AbstractSet<>() {
            @Override public int size() { return backing.size(); }
            @Override public boolean contains(Object key) { return backing.containsKey(key); }
            @Override public void clear() { PickupEntityIndex.this.clear(); }
            @Override public boolean remove(Object key) { return PickupEntityIndex.this.remove(key) != null; }
            @Override public Iterator<Long> iterator() {
                if (!hasAnyEntities()) return Collections.emptyIterator();
                return trackedIterator(backing.keySet().iterator());
            }
        };
    }

    @Override
    public Set<Entry<Long, Entity>> entrySet() {
        Set<Entry<Long, Entity>> view = this.entrySetView;
        if (view != null) {
            return view;
        }
        return this.entrySetView = new AbstractSet<>() {
            @Override public int size() { return backing.size(); }
            @Override public void clear() { PickupEntityIndex.this.clear(); }
            @Override public boolean contains(Object object) { return backing.entrySet().contains(object); }
            @Override public boolean remove(Object object) {
                return object instanceof Entry<?, ?> entry
                        && PickupEntityIndex.this.remove(entry.getKey(), entry.getValue());
            }
            @Override public Iterator<Entry<Long, Entity>> iterator() {
                if (!hasAnyEntities()) return Collections.emptyIterator();
                Iterator<Entry<Long, Entity>> iterator = trackedIterator(backing.entrySet().iterator());
                return new Iterator<>() {
                    @Override public boolean hasNext() { return iterator.hasNext(); }
                    @Override public void remove() { iterator.remove(); }
                    @Override public Entry<Long, Entity> next() {
                        Entry<Long, Entity> entry = iterator.next();
                        return new SimpleEntry<>(entry) {
                            @Override public Entity setValue(Entity value) {
                                beginWrite();
                                try {
                                    Entity previous = entry.setValue(value);
                                    super.setValue(value);
                                    return previous;
                                } finally { endWrite(); }
                            }
                        };
                    }
                };
            }
        };
    }
}
