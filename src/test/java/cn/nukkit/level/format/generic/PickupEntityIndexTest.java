package cn.nukkit.level.format.generic;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityRideable;
import cn.nukkit.entity.item.EntityItem;
import cn.nukkit.entity.item.EntityXPOrb;
import cn.nukkit.level.format.EntityPresenceIndex;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.utils.collection.nb.Long2ObjectNonBlockingMap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PickupEntityIndexTest {
    @BeforeAll
    static void initializeServer() { MockServer.init(); }

    @Test
    void absentKindsAreCachedUntilMembershipChangesEvenAtTheSameSize() {
        Long2ObjectNonBlockingMap<Entity> backing = spy(new Long2ObjectNonBlockingMap<>());
        PickupEntityIndex index = new PickupEntityIndex(backing);
        Entity mob = mock(Entity.class);
        EntityItem item = mock(EntityItem.class);
        index.put(1L, mob);
        clearInvocations(backing);
        assertFalse(index.hasPickupEntities(false));
        assertFalse(index.hasPickupEntities(true));
        assertFalse(index.hasPickupEntities(false));
        verify(backing, times(1)).values();

        index.put(1L, item);
        assertTrue(index.hasPickupEntities(true));
        index.replace(1L, mob);
        assertFalse(index.hasPickupEntities(false));
        assertTrue(index.replace(1L, mob, item));
        assertTrue(index.hasPickupEntities(true));
        assertTrue(index.remove(1L, item));
        assertFalse(index.hasPickupEntities(false));
    }

    @Test
    void defaultComputeMergeReplaceAllAndBulkMutationsInvalidatePresence() {
        PickupEntityIndex index = new PickupEntityIndex(new Long2ObjectNonBlockingMap<>());
        Entity mob = mock(Entity.class);
        EntityItem item = mock(EntityItem.class);
        assertFalse(index.hasPickupEntities(false));
        index.computeIfAbsent(1L, key -> item);
        assertTrue(index.hasPickupEntities(true));
        index.computeIfPresent(1L, (key, entity) -> mob);
        assertFalse(index.hasPickupEntities(false));
        index.compute(1L, (key, entity) -> item);
        assertTrue(index.hasPickupEntities(true));
        index.merge(1L, mob, (oldValue, newValue) -> newValue);
        assertFalse(index.hasPickupEntities(false));
        index.replaceAll((key, entity) -> item);
        assertTrue(index.hasPickupEntities(true));
        index.clear();
        assertFalse(index.hasPickupEntities(false));
        index.putAll(Map.of(1L, item));
        assertTrue(index.hasPickupEntities(true));
        index.putIfAbsent(2L, mob);
        index.remove(1L);
        assertFalse(index.hasPickupEntities(false));
    }

    @Test
    void emptyBulkWriteKeepsMapAndViewsEmpty() {
        PickupEntityIndex index = new PickupEntityIndex(new Long2ObjectNonBlockingMap<>());
        index.putAll(new AbstractMap<Long, Entity>() {
            @Override
            public Set<Entry<Long, Entity>> entrySet() {
                assertEquals(0, index.size());
                assertTrue(index.isEmpty());
                assertTrue(index.values().isEmpty());
                assertTrue(index.keySet().isEmpty());
                assertTrue(index.entrySet().isEmpty());
                return Set.of();
            }
        });
    }

    @Test
    void keyAndEntryViewsDoNotScanEntitiesAfterWrites() {
        Long2ObjectNonBlockingMap<Entity> backing = spy(new Long2ObjectNonBlockingMap<>());
        PickupEntityIndex index = new PickupEntityIndex(backing);
        Entity item = mock(EntityItem.class);
        index.put(42L, item);
        assertTrue(index.keySet().contains(42L));
        assertFalse(index.keySet().contains(1L));
        assertTrue(index.keySet().iterator().hasNext());
        index.put(7L, item);
        assertTrue(index.entrySet().contains(Map.entry(7L, item)));
        assertFalse(index.entrySet().contains(Map.entry(1L, item)));
        assertTrue(index.entrySet().iterator().hasNext());
        verify(backing, never()).values();
    }

    @Test
    void mutableViewsAndIteratorRemovalInvalidatePresence() {
        PickupEntityIndex index = new PickupEntityIndex(new Long2ObjectNonBlockingMap<>());
        Entity mob = mock(Entity.class);
        EntityItem item = mock(EntityItem.class);
        index.put(1L, mob);
        assertFalse(index.hasPickupEntities(false));
        index.entrySet().iterator().next().setValue(item);
        assertTrue(index.hasPickupEntities(true));
        index.values().removeIf(entity -> entity == item);
        assertFalse(index.hasPickupEntities(false));
        index.put(1L, item);
        assertTrue(index.hasPickupEntities(true));
        Iterator<Long> keys = index.keySet().iterator();
        keys.next();
        keys.remove();
        assertFalse(index.hasPickupEntities(false));
        index.put(1L, item);
        assertTrue(index.hasPickupEntities(true));
        assertTrue(index.entrySet().remove(Map.entry(1L, item)));
        assertFalse(index.hasPickupEntities(false));
        index.put(1L, item);
        assertTrue(index.hasPickupEntities(true));
        index.values().clear();
        assertFalse(index.hasPickupEntities(false));
    }

    @Test
    void indexAttachedAfterWritesStartedRechecksNegativeResults() {
        Long2ObjectNonBlockingMap<Entity> backing = spy(new Long2ObjectNonBlockingMap<>());
        backing.put(7L, mock(Entity.class));
        PickupEntityIndex index = new PickupEntityIndex(backing);

        // 跟踪开始前的写入可能仍在进行，不能凭相同的版本跳过第二次查询。
        assertFalse(index.hasPickupEntities(true));
        assertFalse(index.hasPickupEntities(true));
        verify(backing, times(2)).values();
    }

    @Test
    void firstIndexQueryDuringOverlappingDirectWritesWaitsForBothToFinish() {
        TestChunk chunk = new TestChunk();
        Entity mob = mock(Entity.class);
        chunk.replaceBacking(Map.of(0L, mob, 7L, mob));

        // 两次条件删除都已开始，首次查询才创建索引。
        Object inner = new Object() {
            @Override public boolean equals(Object value) {
                assertSame(mob, value);
                assertUnstableIndex(chunk);
                return false;
            }
        };
        Object outer = new Object() {
            @Override public boolean equals(Object value) {
                assertSame(mob, value);
                assertFalse(chunk.entities.remove(7L, inner));
                assertUnstableIndex(chunk);
                return false;
            }
        };
        assertFalse(chunk.entities.remove(0L, outer));

        EntityPresenceIndex index = (EntityPresenceIndex) chunk.getEntities();
        assertNotEquals(0, chunk.entities.getModificationVersion());
        assertFalse(index.hasRideableEntities());
        assertFalse(index.hasPickupEntities(true));
        assertEquals(List.of(), index.playersInIterationOrder());
    }

    private static void assertUnstableIndex(TestChunk chunk) {
        EntityPresenceIndex index = (EntityPresenceIndex) chunk.getEntities();
        assertTrue(index.hasRideableEntities());
        assertTrue(index.hasPickupEntities(true));
        assertNull(index.playersInIterationOrder());
        assertEquals(0, chunk.entities.getModificationVersion());
    }

    @Test
    void delegatedBackingMapDoesNotReuseNativePresenceOrPlayerSnapshots() {
        Map<Long, Entity> store = new LinkedHashMap<>();
        Long2ObjectNonBlockingMap<Entity> backing = new Long2ObjectNonBlockingMap<>() {
            @Override public Entity put(Long key, Entity value) { return store.put(key, value); }
            @Override public Entity get(Object key) { return store.get(key); }
            @Override public int size() { return store.size(); }
            @Override public Collection<Entity> values() { return store.values(); }
        };
        PickupEntityIndex index = new PickupEntityIndex(backing);
        assertFalse(index.hasAnyEntities());
        assertEquals(List.of(), index.playersInIterationOrder());

        Entity item = mock(EntityItem.class);
        index.put(7L, item);
        assertSame(item, index.get(7L));
        assertSame(item, index.values().iterator().next());
        assertTrue(index.hasPickupEntities(true));
        Player player = mock(Player.class);
        store.put(7L, player);
        assertFalse(index.hasPickupEntities(false));
        assertEquals(List.of(player), index.playersInIterationOrder());
        store.clear();
        assertFalse(index.hasAnyEntities());
        assertEquals(List.of(), index.playersInIterationOrder());
    }

    @Test
    void chunkWritesRespectBoxedOverridesOfDelegatedMaps() {
        TestChunk chunk = new TestChunk();
        Map<Long, Entity> store = new LinkedHashMap<>();
        chunk.entities = new Long2ObjectNonBlockingMap<>() {
            @Override public Entity put(Long id, Entity entity) { return store.put(id, entity); }
            @Override public Entity remove(Object id) { return store.remove(id); }
            @Override public Collection<Entity> values() { return store.values(); }
            @Override public int size() { return store.size(); }
        };
        Entity rideable = mock(Entity.class, withSettings().extraInterfaces(EntityRideable.class));
        when(rideable.getId()).thenReturn(200L);
        chunk.addEntity(rideable);
        assertSame(rideable, store.get(200L));
        assertSame(rideable, BaseFullChunk.rideableCandidates(chunk.getEntities()).next());
        BaseFullChunk.scheduleEntityUpdates(chunk);
        verify(rideable).scheduleUpdate();
        chunk.removeEntity(rideable);
        assertTrue(store.isEmpty());
        assertFalse(BaseFullChunk.rideableCandidates(chunk.getEntities()).hasNext());
    }

    @Test
    void rideableSlotsFollowDirectWritesMutableViewsAndRehashes() {
        TestChunk chunk = new TestChunk();
        chunk.replaceBacking(Map.of());
        Map<Long, Entity> view = chunk.getEntities();
        Entity mob = mock(Entity.class);
        Entity first = mock(Entity.class, withSettings().extraInterfaces(EntityRideable.class));
        Entity last = mock(Entity.class, withSettings().extraInterfaces(EntityRideable.class));
        view.put(0L, mob);
        assertFalse(BaseFullChunk.rideableCandidates(view).hasNext());
        chunk.entities.replace(0L, first);
        view.put(-1L, last);
        assertRideableOrder(view);
        for (long i = 1; i < 200; i++) view.put(i, i % 17 == 0 ? first : mob);
        assertRideableOrder(view);
        view.entrySet().iterator().next().setValue(mob);
        view.values().removeIf(entity -> entity == last);
        assertRideableOrder(view);
        chunk.entities.clear(true);
        assertFalse(BaseFullChunk.rideableCandidates(view).hasNext());
        chunk.entities.put(42L, last);
        assertRideableOrder(view);
    }

    private static void assertRideableOrder(Map<Long, Entity> view) {
        List<Entity> expected = view.values().stream().filter(EntityRideable.class::isInstance).toList();
        List<Entity> cold = new ArrayList<>();
        BaseFullChunk.rideableCandidates(view).forEachRemaining(entity -> {
            if (entity instanceof EntityRideable) cold.add(entity);
        });
        assertEquals(expected, cold);
        for (int i = 0; i < 2; i++) {
            Iterator<Entity> candidates = BaseFullChunk.rideableCandidates(view);
            for (Entity entity : expected) assertSame(entity, candidates.next());
            assertFalse(candidates.hasNext());
            assertThrows(NoSuchElementException.class, candidates::next);
            assertThrows(UnsupportedOperationException.class, candidates::remove);
        }
    }

    @Test
    void cachedScanResumesAtPrefetchedEntryAfterPluginMutation() {
        PickupEntityIndex index = new PickupEntityIndex(new Long2ObjectNonBlockingMap<>());
        Entity mob = mock(Entity.class);
        Entity first = mock(Entity.class, withSettings().extraInterfaces(EntityRideable.class));
        Entity removed = mock(Entity.class, withSettings().extraInterfaces(EntityRideable.class));
        Entity added = mock(Entity.class, withSettings().extraInterfaces(EntityRideable.class));
        index.put(0L, first);
        index.put(1L, mob);
        index.put(2L, removed);
        index.put(3L, mob);
        assertRideableOrder(index);

        Iterator<Entity> candidates = BaseFullChunk.rideableCandidates(index);
        assertTrue(candidates.hasNext());
        assertTrue(candidates.hasNext());
        assertSame(first, candidates.next());
        index.remove(1L);
        index.remove(2L);
        index.replace(3L, added);
        assertSame(mob, candidates.next());
        assertSame(added, candidates.next());
        assertFalse(candidates.hasNext());
        assertRideableOrder(index);
    }

    @Test
    void delegatedWriteThatFinishesDuringPlayerScanRequiresFullQuery() {
        class SnapshotMap extends Long2ObjectNonBlockingMap<Entity> {
            final Map<Long, Entity> store = new LinkedHashMap<>();
            Runnable afterSnapshot;

            @Override public Entity put(Long key, Entity value) { return store.put(key, value); }
            @Override public Collection<Entity> values() {
                List<Entity> snapshot = List.copyOf(store.values());
                if (afterSnapshot != null) afterSnapshot.run();
                return snapshot;
            }
        }
        SnapshotMap backing = new SnapshotMap();
        PickupEntityIndex index = new PickupEntityIndex(backing);
        Player player = mock(Player.class);
        backing.afterSnapshot = () -> index.put(1L, player);
        assertNull(index.playersInIterationOrder());
        backing.afterSnapshot = null;
        assertEquals(List.of(player), index.playersInIterationOrder());
    }

    @Test
    void directBackingWritesRefreshViewsSchedulingAndTypedQueries() {
        TestChunk chunk = new TestChunk();
        chunk.replaceBacking(Map.of());
        Map<Long, Entity> view = chunk.getEntities();
        EntityPresenceIndex index = (EntityPresenceIndex) view;
        assertFalse(view.values().iterator().hasNext());
        assertEquals(List.of(), index.playersInIterationOrder());

        Player player = mock(Player.class);
        chunk.entities.put(0L, player);
        assertSame(player, view.values().iterator().next());
        assertEquals(List.of(player), index.playersInIterationOrder());
        assertFalse(chunk.hasRideableEntities());
        BaseFullChunk.scheduleEntityUpdates(chunk);
        verify(player).scheduleUpdate();

        Entity rideable = mock(Entity.class, withSettings().extraInterfaces(EntityRideable.class));
        chunk.entities.replace(0L, rideable);
        assertTrue(chunk.hasRideableEntities());
        assertEquals(List.of(), index.playersInIterationOrder());
        assertSame(rideable, BaseFullChunk.nativeEntityScanIterator(view).next());

        chunk.entities.entrySet().iterator().next().setValue(mock(EntityItem.class));
        assertFalse(chunk.hasRideableEntities());
        assertTrue(chunk.hasPickupEntities(true));
        chunk.entities.clear();
        assertTrue(view.isEmpty());
        assertFalse(chunk.hasPickupEntities(true));
    }

    @Test
    void directBackingIteratorRemovalAndInPlaceClearInvalidateCachedViews() {
        TestChunk chunk = new TestChunk();
        chunk.replaceBacking(Map.of(42L, mock(EntityItem.class)));
        Map<Long, Entity> view = chunk.getEntities();
        assertTrue(chunk.hasPickupEntities(true));
        Iterator<Long> keys = chunk.entities.keySet().iterator();
        assertEquals(42L, keys.next());
        keys.remove();
        assertFalse(chunk.hasPickupEntities(true));
        assertTrue(view.keySet().isEmpty());

        Entity item = mock(EntityItem.class);
        chunk.entities.put(7L, item);
        assertTrue(view.entrySet().contains(Map.entry(7L, item)));
        chunk.entities.clear(true);
        assertTrue(view.values().isEmpty());
        assertFalse(chunk.hasPickupEntities(true));
    }

    @Test
    void schedulingKeepsThePublicEntityOrderIncludingTheZeroKey() {
        TestChunk chunk = new TestChunk();
        EntityItem zero = mock(EntityItem.class);
        EntityXPOrb orb = mock(EntityXPOrb.class);
        Entity mob = mock(Entity.class);
        when(zero.getId()).thenReturn(0L);
        when(orb.getId()).thenReturn(42L);
        when(mob.getId()).thenReturn(7L);
        chunk.addEntity(orb);
        chunk.addEntity(mob);
        chunk.addEntity(zero);
        List<Entity> expected = List.copyOf(chunk.getEntities().values());
        assertEquals(3, expected.size());

        BaseFullChunk.scheduleEntityUpdates(chunk);

        var order = inOrder(zero, orb, mob);
        for (Entity entity : expected) {
            order.verify(entity).scheduleUpdate();
            verify(entity, times(1)).scheduleUpdate();
        }
        assertEquals(expected, List.copyOf(chunk.getEntities().values()));
    }

    @Test
    void valuesIteratorRemovalKeepsItsCapturedKeyWhenTheValueWasReplaced() {
        PickupEntityIndex index = new PickupEntityIndex(new Long2ObjectNonBlockingMap<>());
        EntityItem item = mock(EntityItem.class);
        EntityXPOrb orb = mock(EntityXPOrb.class);
        index.put(0L, item);
        index.put(2L, item);
        Iterator<Entity> values = index.values().iterator();
        assertThrows(IllegalStateException.class, values::remove);
        assertSame(item, values.next());
        index.put(0L, orb);
        assertTrue(index.hasPickupEntities(false));

        values.remove();

        assertFalse(index.containsKey(0L));
        assertSame(item, index.get(2L));
        assertTrue(index.hasPickupEntities(true));
        assertThrows(IllegalStateException.class, values::remove);
        assertSame(item, values.next());
        values.remove();
        assertFalse(index.hasPickupEntities(false));
    }

    @Test
    void directConditionalWriteInvalidatesPresenceAndPlayerSnapshotsUntilItFinishes() {
        Long2ObjectNonBlockingMap<Entity> backing = new Long2ObjectNonBlockingMap<>();
        PickupEntityIndex index = new PickupEntityIndex(backing);
        Entity mob = mock(Entity.class);
        backing.put(7L, mob);
        assertFalse(index.hasRideableEntities());
        assertEquals(List.of(), index.playersInIterationOrder());

        // 条件删除比较旧值时，外层写入尚未完成，即使嵌套写入已经返回。
        Object expected = new Object() {
            @Override public boolean equals(Object other) {
                assertSame(mob, other);
                backing.put(42L, mob);
                assertTrue(index.hasRideableEntities());
                assertTrue(index.hasPickupEntities(true));
                assertNull(index.playersInIterationOrder());
                return false;
            }
        };
        assertFalse(backing.remove(7L, expected));
        assertSame(mob, index.get(42L));
        assertFalse(index.hasRideableEntities());
        assertFalse(index.hasPickupEntities(true));
        assertEquals(List.of(), index.playersInIterationOrder());
    }

    @Test
    void concurrentInFlightMutationNeverReportsDefinitelyEmpty() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Long2ObjectNonBlockingMap<Entity> backing = new Long2ObjectNonBlockingMap<>() {
            @Override public Entity put(Long key, Entity value) {
                entered.countDown();
                try { assertTrue(release.await(5, TimeUnit.SECONDS)); }
                catch (InterruptedException e) { throw new AssertionError(e); }
                return super.put(key, value);
            }
        };
        PickupEntityIndex index = new PickupEntityIndex(backing);
        assertFalse(index.hasPickupEntities(true));
        EntityItem item = mock(EntityItem.class);
        CompletableFuture<Entity> writer = CompletableFuture.supplyAsync(() -> index.put(1L, item));
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertTrue(index.hasPickupEntities(true));
        } finally { release.countDown(); }
        writer.get(5, TimeUnit.SECONDS);
        assertTrue(index.hasPickupEntities(true));
    }

    @Test
    void chunkLifecyclePublicMapCloneAndReplacementKeepPresenceCorrect() {
        TestChunk first = new TestChunk();
        TestChunk second = new TestChunk();
        EntityXPOrb orb = mock(EntityXPOrb.class);
        when(orb.getId()).thenReturn(7L);
        EntityItem item = mock(EntityItem.class);
        when(item.getId()).thenReturn(8L);
        assertFalse(first.hasPickupEntities(false));
        first.addEntity(orb);
        first.addEntity(orb);
        assertTrue(first.hasPickupEntities(false));
        assertFalse(first.hasPickupEntities(true));
        first.removeEntity(orb);
        second.addEntity(orb);
        assertFalse(first.hasPickupEntities(false));
        assertTrue(second.hasPickupEntities(false));
        first.addEntity(item);
        BaseFullChunk liveClone = first.clone();
        assertTrue(liveClone.hasPickupEntities(true));
        first.getEntities().replace(8L, orb);
        // clone 与源区块共享实体 map；通过公开 map 变更后，拾取索引须随之更新。
        assertFalse(liveClone.hasPickupEntities(true));
        assertTrue(liveClone.hasPickupEntities(false));
        first.getEntities().keySet().remove(8L);
        assertFalse(first.hasPickupEntities(false));
        first.replaceBacking(Map.of(8L, item));
        assertTrue(first.hasPickupEntities(true), "converter/reload backing replacement is reindexed");
        BaseFullChunk sendingClone = first.forSending();
        assertFalse(sendingClone.hasPickupEntities(false));
    }

    private static class TestChunk extends LevelDBChunk {
        TestChunk() {
            super(null, 0, 0);
            for (int i = 0; i < this.sections.length; i++) {
                if (this.sections[i] == null) this.sections[i] = EmptyChunkSection.bySectionY(i);
            }
        }
        void replaceBacking(Map<Long, Entity> map) {
            this.entities = new Long2ObjectNonBlockingMap<>();
            this.entities.putAll(map);
        }
        BaseFullChunk forSending() { return cloneForChunkSending(); }
    }
}
