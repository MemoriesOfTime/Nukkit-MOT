package cn.nukkit.block;

import cn.nukkit.MockServer;
import cn.nukkit.math.SimpleAxisAlignedBB;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Isolated("Temporarily replaces the wire prototype slot and restores every cache reference")
class BlockPrototypeFastCacheTest {
    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @Test
    void warmStandardStateReadFinishesWhileAnotherThreadHoldsItsMonitor() throws Exception {
        var original = new BlockRedstoneWirePrototypeTest.Snapshot();
        try (var scope = new BlockRedstoneWirePrototypeTest.RegistryScope(original)) {
            scope.constructors[Block.REDSTONE_WIRE] = PublishedPrototype.class.getConstructor(int.class);
            Block warm = Block.get(Block.REDSTONE_WIRE, 7);
            assertInstanceOf(PublishedPrototype.class, warm);
            Block returned = readWhileHoldingMonitor(scope, 7);
            assertInstanceOf(PublishedPrototype.class, returned);
            assertNotSame(warm, returned);
            assertEquals(7, returned.getDamage());
        }
    }

    @Test
    void rejectedStandardStateIsConstructedOnceAndCachedWithoutMonitor() throws Exception {
        var original = new BlockRedstoneWirePrototypeTest.Snapshot();
        RejectedPrototype.constructors.set(0);
        try (var scope = new BlockRedstoneWirePrototypeTest.RegistryScope(original)) {
            scope.constructors[Block.REDSTONE_WIRE] = RejectedPrototype.class.getConstructor(int.class);
            Block first = Block.get(Block.REDSTONE_WIRE, 7);
            assertInstanceOf(BlockUnknown.class, first);
            Block second = readWhileHoldingMonitor(scope, 7);
            assertInstanceOf(BlockUnknown.class, second);
            assertNotSame(first, second);
            assertEquals(Block.REDSTONE_WIRE, second.getId());
            assertEquals(7, second.getDamage());
            assertEquals(1, RejectedPrototype.constructors.get());
            assertFalse(scope.cache.containsKey(7), "Unsupported sentinels must not become public prototypes");
        }
    }

    @Test
    void concurrentColdStateHasOneConstructorAndPublishesDetachedCopies() throws Exception {
        var original = new BlockRedstoneWirePrototypeTest.Snapshot();
        PublishedPrototype.constructors.set(0);
        try (var scope = new BlockRedstoneWirePrototypeTest.RegistryScope(original)) {
            scope.constructors[Block.REDSTONE_WIRE] = PublishedPrototype.class.getConstructor(int.class);
            ExecutorService executor = Executors.newFixedThreadPool(4);
            CountDownLatch ready = new CountDownLatch(4);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Block>> futures = new ArrayList<>();
            try {
                for (int i = 0; i < 4; i++) {
                    futures.add(executor.submit(() -> {
                        ready.countDown();
                        assertTrue(start.await(5, TimeUnit.SECONDS));
                        Block previous = null;
                        for (int repeat = 0; repeat < 200; repeat++) {
                            Block result = Block.get(Block.REDSTONE_WIRE, 7);
                            assertNotSame(previous, result);
                            previous = result;
                        }
                        return previous;
                    }));
                }
                assertTrue(ready.await(5, TimeUnit.SECONDS));
                start.countDown();
                for (Future<Block> future : futures) {
                    assertDetached(future.get(10, TimeUnit.SECONDS));
                }
                assertEquals(1, PublishedPrototype.constructors.get());
                assertEquals(1, scope.cache.size());
            } finally {
                start.countDown();
                executor.shutdownNow();
                assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void fastRowCoversOnlyDirectlyIndexableMetadata() throws Exception {
        var original = new BlockRedstoneWirePrototypeTest.Snapshot();
        PublishedPrototype.constructors.set(0);
        try (var scope = new BlockRedstoneWirePrototypeTest.RegistryScope(original)) {
            scope.constructors[Block.REDSTONE_WIRE] = PublishedPrototype.class.getConstructor(int.class);

            for (int meta : new int[]{-1, Block.DATA_SIZE, Integer.MAX_VALUE}) {
                Block fallback = Block.get(Block.REDSTONE_WIRE, meta);
                assertInstanceOf(BlockRedstoneWire.class, fallback);
                assertFalse(fallback instanceof PublishedPrototype);
                assertEquals(meta, fallback.getDamage());
            }
            assertNull(original.fastCaches[Block.REDSTONE_WIRE], "out-of-range metadata must not allocate a fast row");
            assertTrue(scope.cache.isEmpty());

            Block atLimit = Block.get(Block.REDSTONE_WIRE, 511);
            assertInstanceOf(PublishedPrototype.class, atLimit);
            assertEquals(511, atLimit.getDamage());
            assertEquals(1, PublishedPrototype.constructors.get());
            assertEquals(512, original.fastCaches[Block.REDSTONE_WIRE].length);

            Block aboveLimit = Block.get(Block.REDSTONE_WIRE, 512);
            assertInstanceOf(PublishedPrototype.class, aboveLimit);
            assertEquals(512, aboveLimit.getDamage());
            assertEquals(2, PublishedPrototype.constructors.get());
            assertEquals(2, scope.cache.size(), "meta >= fast limit must stay in the sparse map");
        }
    }

    private static void assertDetached(Block result) {
        PublishedPrototype prototype = assertInstanceOf(PublishedPrototype.class, result);
        assertEquals(7, prototype.getDamage());
        assertEquals(0x12345678, prototype.initialized);
        assertArrayEquals(new int[]{7, 11, 13}, prototype.initializedArray);
        assertEquals(0, prototype.x);
        assertEquals(0, prototype.y);
        assertEquals(0, prototype.z);
        assertEquals(0, prototype.layer);
        assertNull(prototype.getLevel());
        assertNull(prototype.boundingBox);
    }

    private static Block readWhileHoldingMonitor(BlockRedstoneWirePrototypeTest.RegistryScope scope, int meta)
            throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            synchronized (scope.original.locks[Block.REDSTONE_WIRE]) {
                Future<Block> future = executor.submit(() -> Block.get(Block.REDSTONE_WIRE, meta));
                return future.get(5, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    public static class PublishedPrototype extends BlockRedstoneWire {
        static final AtomicInteger constructors = new AtomicInteger();
        int initialized;
        int[] initializedArray;

        public PublishedPrototype(int meta) {
            super(meta);
            constructors.incrementAndGet();
            x = 17;
            y = 19;
            z = 23;
            layer = 1;
            boundingBox = new SimpleAxisAlignedBB(0, 0, 0, 1, 1, 1);
            initializedArray = new int[]{7, 11, 13};
            initialized = 0x12345678;
        }
    }

    public static class RejectedPrototype extends BlockRedstoneWire {
        static final AtomicInteger constructors = new AtomicInteger();

        public RejectedPrototype(int meta) {
            super(meta + 1);
            constructors.incrementAndGet();
        }
    }
}
