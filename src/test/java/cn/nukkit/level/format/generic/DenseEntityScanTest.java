package cn.nukkit.level.format.generic;

import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.item.EntityItem;
import cn.nukkit.level.Level;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.utils.collection.nb.Long2ObjectNonBlockingMap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.objenesis.ObjenesisStd;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DenseEntityScanTest {
    private static final ObjenesisStd ALLOC = new ObjenesisStd();

    @BeforeAll
    static void initialize() {
        MockServer.init();
    }

    private Entity entity(double x, double z) {
        Entity e = ALLOC.newInstance(EntityItem.class);
        e.boundingBox = new SimpleAxisAlignedBB(x, 64, z, x + .6, 65.8, z + .6);
        return e;
    }

    @Test
    void matchesNativeOrderAcrossWordBoundariesMovesAndBoxReplacement() {
        var map = new Long2ObjectNonBlockingMap<Entity>();
        Entity[] actors = new Entity[259];
        for (int i = 0; i < actors.length; i++) {
            actors[i] = entity(i % 16 - 16, i / 16 - 8);
            map.put(i, actors[i]);
        }
        actors[3].boundingBox.setBounds(-50, 64, -50, 50, 65, 50);
        DenseEntityScan scan = DenseEntityScan.capture(map, actors.length);
        assertNotNull(scan);
        Random random = new Random(12081);
        Entity[] out = new Entity[512];
        for (int i = 0; i < 500; i++) {
            double x = random.nextInt(18) - 17;
            double z = random.nextInt(20) - 10;
            var query = new SimpleAxisAlignedBB(x - .5, 64, z, x + 1, 66, z + 1);
            if (i == 40) actors[0].boundingBox.offset(7, 0, 3);
            if (i == 90) actors[1].boundingBox = new SimpleAxisAlignedBB(-6, 63, 1, -3, 64, 3);
            if (i == 157) actors[2].boundingBox.offset(0, -3, 0);
            if (i > 260) actors[i % actors.length].boundingBox.offset(2, 0, -2);
            Entity except = actors[i % actors.length];
            ArrayList<Entity> expected = new ArrayList<>();
            map.readOnlyValueIterator().forEachRemaining(e -> {
                if (e != except && e.boundingBox.intersectsWith(query)) expected.add(e);
            });
            int count = scan.collect(query, except, out, 0);
            assertEquals(expected.size(), count);
            for (int j = 0; j < count; j++) assertSame(expected.get(j), out[j]);
        }
    }

    @Test
    void movementOfANonExcludedNeighborIsVisibleOnTheVeryNextLookup() {
        var map = new Long2ObjectNonBlockingMap<Entity>();
        Entity observer = entity(1, 1);
        Entity neighbor = entity(8, 8);
        map.put(0, observer);
        map.put(1, neighbor);
        for (int i = 2; i < 150; i++) map.put(i, entity(12, 12));
        DenseEntityScan scan = DenseEntityScan.capture(map, map.size());
        assertNotNull(scan);
        var query = new SimpleAxisAlignedBB(0, 63, 0, 3, 66, 3);
        Entity[] out = new Entity[512];
        for (int i = 0; i < 40; i++) assertEquals(0, scan.collect(query, observer, out, 0));
        var enormous = new SimpleAxisAlignedBB(0, 0, 0, Integer.MAX_VALUE, 100, 1);
        assertEquals(-1, scan.collect(enormous, observer, out, 0));
        neighbor.boundingBox.offset(-7, 0, -7);
        assertEquals(1, scan.collect(query, observer, out, 0));
        assertSame(neighbor, out[0]);
        for (int i = 0; i < 40; i++) assertEquals(1, scan.collect(query, observer, out, 0));
        neighbor.boundingBox.offset(0, 5, 0);
        assertEquals(0, scan.collect(query, observer, out, 0));
        neighbor.boundingBox = new SimpleAxisAlignedBB(1, 64, 1, 2, 65, 2);
        assertEquals(1, scan.collect(query, observer, out, 0));
        assertSame(neighbor, out[0]);
    }

    @Test
    void firstDenseQueryUsesLiveOrderAndRollsBackBeforeCustomCallbacks() {
        var backing = new Long2ObjectNonBlockingMap<Entity>();
        var entities = new PickupEntityIndex(backing);
        for (long i = 0; i < 150; i++) entities.put(i, entity(1, 1));
        var query = new SimpleAxisAlignedBB(0, 63, 0, 4, 66, 4);
        Entity[] out = new Entity[151];
        Entity prefix = out[0] = entity(1, 1);
        var server = mock(Server.class);
        when(server.isPrimaryThread()).thenReturn(true);
        try (var instance = mockStatic(Server.class)) {
            instance.when(Server::getInstance).thenReturn(server);
            assertEquals(151, entities.collectNearby(query, null, out, 1));
            int slot = 1;
            for (Entity e : entities.values()) assertSame(e, out[slot++]);
            Arrays.fill(out, 1, out.length, null);
            backing.put(1, entity(2, 2));
            AxisAlignedBB custom = mock(AxisAlignedBB.class);
            var order = backing.readOnlyValueIterator();
            order.next();
            order.next().boundingBox = custom;
            assertEquals(-1, entities.collectNearby(query, null, out, 1));
            verifyNoInteractions(custom);
            assertSame(prefix, out[0]);
            assertNull(out[1]);
        }
    }

    @Test
    void failedBuildSkipsLiveScansUntilTheMapRevisionChanges() {
        var backing = new Long2ObjectNonBlockingMap<Entity>();
        var entities = new PickupEntityIndex(backing);
        for (long i = 0; i < DenseEntityScan.MASK_THRESHOLD; i++) entities.put(i, entity(12, 12));
        Entity custom = entities.get(0L);
        custom.boundingBox = new SimpleAxisAlignedBB(12, 64, 12, 13, 65, 13) {
            @Override
            public boolean intersectsWith(AxisAlignedBB box) {
                return true; // Only the ordinary iterator can report this out-of-range hit.
            }
        };
        var level = mock(Level.class, CALLS_REAL_METHODS);
        doReturn(entities).when(level).getChunkEntities(0, 0, false);
        var query = new SimpleAxisAlignedBB(3, 63, 3, 7, 66, 7);
        Entity[] out = new Entity[1];
        var server = mock(Server.class);
        when(server.isPrimaryThread()).thenReturn(true);
        try (var instance = mockStatic(Server.class)) {
            instance.when(Server::getInstance).thenReturn(server);
            // Excluding the custom box makes scanLive return zero. Allow the weak cache to warm up.
            int consecutiveFallbacks = 0;
            for (int i = 0; i < 40 && consecutiveFallbacks < 3; i++) {
                int count = entities.collectNearby(query, custom, out, 0);
                consecutiveFallbacks = count == -1 ? consecutiveFallbacks + 1 : 0;
            }
            assertEquals(3, consecutiveFallbacks);
            for (int i = 0; i < 3; i++) {
                Entity[] hits = level.getNearbyEntities(query);
                assertEquals(1, hits.length);
                assertSame(custom, hits[0]);
            }

            Entity replacement = entity(4, 4);
            var previous = new SimpleAxisAlignedBB.HorizontalStamp();
            ((SimpleAxisAlignedBB) replacement.boundingBox).watchHorizontalBounds(previous);
            backing.put(0, replacement); // Change revision without explicitly clearing the cache.
            for (int i = 0; i < 40 && previous.valid(); i++) {
                assertEquals(1, entities.collectNearby(query, null, out, 0));
            }
            assertSame(replacement, out[0]);
            assertFalse(previous.valid(), "The new mask must have registered its own stamp");
        }
    }

    @Test
    void failedBuildRetriesAfterInPlaceBoxReplacementAndResumesLiveScansOnMotion() {
        var map = new Long2ObjectNonBlockingMap<Entity>();
        for (int i = 0; i < DenseEntityScan.MASK_THRESHOLD; i++) map.put(i, entity(12, 12));
        Entity neighbor = map.get(0);
        neighbor.boundingBox = null;
        var scan = DenseEntityScan.capture(map, map.size());
        assertNotNull(scan);
        var query = new SimpleAxisAlignedBB(0, 63, 0, 3, 66, 3);
        Entity[] out = new Entity[1];
        for (int i = 0; i < 16; i++) assertEquals(0, scan.collect(query, neighbor, out, 0));
        assertEquals(-1, scan.collect(query, neighbor, out, 0));
        for (int i = 0; i < 2048; i++) assertEquals(-1, scan.collect(query, neighbor, out, 0));
        assertEquals(-1, scan.collect(query, neighbor, out, 0)); // Retry still fails and restarts the delay.
        neighbor.boundingBox = new SimpleAxisAlignedBB(1, 64, 1, 2, 65, 2);
        for (int i = 0; i < 2048; i++) assertEquals(-1, scan.collect(query, null, out, 0));
        assertEquals(1, scan.collect(query, null, out, 0));
        assertSame(neighbor, out[0]);
        neighbor.boundingBox.offset(8, 0, 0);
        assertEquals(0, scan.collect(query, null, out, 0));
    }

    @Test
    void smallStableMapsReuseOnlyOrderAndReadLiveBoxes() {
        var backing = new Long2ObjectNonBlockingMap<Entity>();
        var entities = new PickupEntityIndex(backing);
        for (long i = 0; i < 20; i++) entities.put(i, entity(1, 1));
        var query = new SimpleAxisAlignedBB(0, 63, 0, 4, 66, 4);
        Entity[] out = new Entity[32];
        var server = mock(Server.class);
        when(server.isPrimaryThread()).thenReturn(true);
        try (var instance = mockStatic(Server.class)) {
            instance.when(Server::getInstance).thenReturn(server);
            for (int i = 0; i < 16; i++) {
                assertEquals(-1, entities.collectNearby(query, null, out, 0));
            }
            assertEquals(20, entities.collectNearby(query, null, out, 0));
            int slot = 0;
            for (Entity e : entities.values()) assertSame(e, out[slot++]);
            Entity neighbor = entities.get(0L);
            neighbor.boundingBox.offset(8, 0, 0);
            assertEquals(19, entities.collectNearby(query, null, out, 0));
            neighbor.boundingBox = new SimpleAxisAlignedBB(1, 64, 1, 2, 65, 2);
            assertEquals(20, entities.collectNearby(query, null, out, 0));
            // An unwrapped write bypasses the index's explicit invalidation.
            backing.put(0, entity(10, 10));
            for (int i = 0; i < 16; i++) {
                assertEquals(-1, entities.collectNearby(query, null, out, 0));
            }
            assertEquals(19, entities.collectNearby(query, null, out, 0));
            for (int i = 0; i < 19; i++) assertNotSame(neighbor, out[i]);
        }
    }

    @Test
    void foreignInCellWriteInvalidatesTheCurrentMask() throws InterruptedException {
        var bounds = new SimpleAxisAlignedBB(.1, 64, 1, .9, 65, 2);
        var stamp = new SimpleAxisAlignedBB.HorizontalStamp();
        bounds.watchHorizontalBounds(stamp);
        // A foreign setter's old coordinate can predate the current mask.
        // Equal endpoint cells are only sufficient on the building thread.
        var writer = new Thread(() -> bounds.setMinX(.2));
        writer.start();
        writer.join();
        assertEquals(.2, bounds.getMinX());
        assertFalse(stamp.valid());
    }

    @Test
    void ownerOnlyInvalidatesOnHorizontalCellCrossings() {
        var bounds = new SimpleAxisAlignedBB(-1.9, 64, 2.1, -1.3, 65, 2.7);
        var stamp = new SimpleAxisAlignedBB.HorizontalStamp();
        bounds.watchHorizontalBounds(stamp);
        bounds.offset(0, 6, 0);
        assertTrue(stamp.valid());
        bounds.offset(.1, 0, .1);
        assertTrue(stamp.valid());
        bounds.setMinX(-2.01);
        assertFalse(stamp.valid());
        var zStamp = new SimpleAxisAlignedBB.HorizontalStamp();
        bounds.watchHorizontalBounds(zStamp);
        bounds.setMaxZ(3);
        assertFalse(zStamp.valid());
    }

    @Test
    void exactIntersectionTracksMotionWithinOneCell() {
        var map = new Long2ObjectNonBlockingMap<Entity>();
        Entity neighbor = entity(1, 1);
        map.put(0, neighbor);
        for (int i = 1; i < 150; i++) map.put(i, entity(12, 12));
        DenseEntityScan scan = DenseEntityScan.capture(map, map.size());
        assertNotNull(scan);
        var query = new SimpleAxisAlignedBB(1.7, 64, 1, 2, 65, 2);
        Entity[] out = new Entity[512];
        for (int i = 0; i < 40; i++) assertEquals(0, scan.collect(query, null, out, 0));
        neighbor.boundingBox.offset(.2, 0, 0);
        assertEquals(1, scan.collect(query, null, out, 0));
        assertSame(neighbor, out[0]);
        neighbor.boundingBox.offset(0, 5, 0);
        assertEquals(0, scan.collect(query, null, out, 0));
    }

    @Test
    void wideHitsRetryWithoutKeepingScratchReferencesOrOverwritingPreviousChunks() {
        var map = new Long2ObjectNonBlockingMap<Entity>();
        for (int i = 0; i < 513; i++) map.put(i, entity(2, 2));
        DenseEntityScan scan = DenseEntityScan.capture(map, map.size());
        assertNotNull(scan);
        var query = new SimpleAxisAlignedBB(1, 63, 1, 4, 67, 4);
        Entity[] out = new Entity[512];
        out[0] = entity(1, 1);
        for (int i = 0; i < 30; i++) {
            assertEquals(-1, scan.collect(query, null, out, 1));
            assertNotNull(out[0]);
            assertEquals(0, Arrays.stream(out, 1, out.length).filter(e -> e != null).count());
        }
    }

    @Test
    void honorsMapWritesAndFallsBackForCustomBounds() {
        var backing = new Long2ObjectNonBlockingMap<Entity>();
        var entities = new PickupEntityIndex(backing);
        for (long i = 0; i < 150; i++) entities.put(i, entity(1, 1));
        var level = mock(Level.class, CALLS_REAL_METHODS);
        doReturn(Map.of()).when(level).getChunkEntities(anyInt(), anyInt(), anyBoolean());
        doReturn(entities).when(level).getChunkEntities(0, 0, false);
        var query = new SimpleAxisAlignedBB(0, 63, 0, 4, 66, 4);
        var server = mock(Server.class);
        when(server.isPrimaryThread()).thenReturn(true);
        try (var instance = mockStatic(Server.class)) {
            instance.when(Server::getInstance).thenReturn(server);
            for (int i = 0; i < 40; i++) {
                Entity[] result = level.getNearbyEntities(query);
                assertEquals(entities.size(), result.length);
                int slot = 0;
                for (Entity e : entities.values()) assertSame(e, result[slot++]);
            }
            Entity[] out = new Entity[512];
            when(server.isPrimaryThread()).thenReturn(false);
            assertEquals(-1, entities.collectNearby(query, null, out, 0));
            when(server.isPrimaryThread()).thenReturn(true);
            assertEquals(150, entities.collectNearby(query, null, out, 0));
            backing.put(0, entity(10, 10));
            assertEquals(149, level.getNearbyEntities(query).length);
            backing.put(0, entity(2, 2));
            assertTrue(entities.keySet().remove(3L));
            entities.put(300L, entity(2, 2));
            for (int i = 0; i < 40; i++) {
                Entity[] result = level.getNearbyEntities(query);
                assertEquals(entities.size(), result.length);
                int slot = 0;
                for (Entity e : entities.values()) assertSame(e, result[slot++]);
            }
            AxisAlignedBB custom = mock(AxisAlignedBB.class);
            entities.get(0L).boundingBox = custom;
            when(custom.intersectsWith(query)).thenReturn(true);
            assertEquals(150, level.getNearbyEntities(query).length);
            verify(custom).intersectsWith(query);
            when(custom.intersectsWith(query)).thenThrow(new IllegalStateException("custom"));
            assertThrows(IllegalStateException.class, () -> level.getNearbyEntities(query));
        }
    }
}
