package cn.nukkit.level.format.generic;

import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityLiving;
import cn.nukkit.entity.EntityRideable;
import cn.nukkit.entity.item.EntityItem;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.EntityPresenceIndex;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.anvil.Anvil;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.Flat;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.utils.collection.nb.Long2ObjectNonBlockingMap;
import com.sun.management.ThreadMXBean;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.*;

class PickupEntityIndexRideableAndViewsTest {

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @AfterAll
    static void cleanup() {
        MockServer.reset();
    }

    @Test
    void legacyPlayerIndexKeepsFullTraversalForOtherEntityQueries() {
        class LegacyMap extends LinkedHashMap<Long, Entity> implements EntityPresenceIndex { }
        LegacyMap entities = new LegacyMap();
        Entity item = mock(EntityItem.class);
        Entity rideable = mock(Entity.class, withSettings().extraInterfaces(EntityRideable.class));
        entities.put(1L, item);
        entities.put(2L, rideable);
        FullChunk chunk = mock(FullChunk.class, CALLS_REAL_METHODS);
        when(chunk.getEntities()).thenReturn(entities);

        assertTrue(chunk.hasPickupEntities(true));
        assertTrue(chunk.hasRideableEntities());
        BaseFullChunk.scheduleEntityUpdates(chunk);
        verify(item).scheduleUpdate();
        verify(rideable).scheduleUpdate();
    }

    @Test
    void rideableLookupUsesTheChunksOverriddenEntityMap() {
        Map<Long, Entity> customEntities = new LinkedHashMap<>();
        LevelDBChunk chunk = new LevelDBChunk(null, 0, 0) {
            @Override public Map<Long, Entity> getEntities() { return customEntities; }
        };
        Entity rideable = mock(Entity.class, withSettings().extraInterfaces(EntityRideable.class));
        assertFalse(chunk.hasRideableEntities());
        customEntities.put(1L, rideable);
        assertTrue(chunk.hasRideableEntities());
        customEntities.clear();
        assertFalse(chunk.hasRideableEntities());
    }

    @Test
    void rideableAndGeneralPresenceShareSingleScanAndTrackMutations() {
        Long2ObjectNonBlockingMap<Entity> backing = spy(new Long2ObjectNonBlockingMap<>());
        PickupEntityIndex index = new PickupEntityIndex(backing);
        Entity mob = mock(Entity.class);
        Entity rideable = mock(Entity.class, withSettings().extraInterfaces(EntityRideable.class));
        EntityItem item = mock(EntityItem.class);

        assertFalse(index.hasAnyEntities());
        assertFalse(index.hasRideableEntities());
        assertFalse(index.hasPickupEntities(false));

        index.put(1L, mob);
        clearInvocations(backing);
        assertTrue(index.hasAnyEntities());
        assertFalse(index.hasRideableEntities());
        assertFalse(index.hasPickupEntities(false));
        verify(backing, times(1)).values();

        index.put(2L, rideable);
        assertTrue(index.hasAnyEntities());
        assertTrue(index.hasRideableEntities());
        assertFalse(index.hasPickupEntities(false));

        index.replace(2L, item);
        assertFalse(index.hasRideableEntities());
        assertTrue(index.hasPickupEntities(true));

        index.clear();
        assertFalse(index.hasAnyEntities());
        assertFalse(index.hasRideableEntities());
        assertFalse(index.hasPickupEntities(false));
    }

    @Test
    void collectionViewsAreReusedAndCloneGetsIndependentViews() {
        Long2ObjectNonBlockingMap<String> map = new Long2ObjectNonBlockingMap<>();
        map.put(10L, "alpha");
        assertSame(map.values(), map.values());
        assertSame(map.keySet(), map.keySet());
        assertSame(map.entrySet(), map.entrySet());
        assertSame(map.fastEntrySet(), map.fastEntrySet());

        Long2ObjectNonBlockingMap<String> cloned = map.clone();
        assertNotSame(map.values(), cloned.values());
        assertNotSame(map.keySet(), cloned.keySet());
        assertNotSame(map.entrySet(), cloned.entrySet());
        cloned.values().clear();
        assertEquals(1, map.size(), "Clearing cloned values view must not mutate original map");
        assertEquals(0, cloned.size());

        PickupEntityIndex index = new PickupEntityIndex(new Long2ObjectNonBlockingMap<>());
        assertSame(index.values(), index.values());
        assertSame(index.keySet(), index.keySet());
        assertSame(index.entrySet(), index.entrySet());
    }

    @Test
    void rideableScanKeepsPrefetchedNativeEntryAndCustomMapOrder(@TempDir Path world) throws Exception {
        SimpleAxisAlignedBB box = new SimpleAxisAlignedBB(14, 64, 14, 18, 66, 18);
        LevelDBChunk nativeChunk = createInitializedChunk(0, 0);
        Entity first = rideable(0L, box);
        Entity prefetched = rideable(42L, box);
        nativeChunk.addEntity(first);
        nativeChunk.addEntity(prefetched);

        Entity customFirst = rideable(9L, box);
        Entity customSecond = rideable(7L, box);
        Map<Long, Entity> customEntities = new LinkedHashMap<>();
        customEntities.put(9L, customFirst);
        customEntities.put(7L, customSecond);
        when(Server.getInstance().getLanguage()).thenReturn(new cn.nukkit.lang.BaseLang("eng"));
        Anvil.generate(world + "/", "rideable", 0L, Flat.class);
        Level level = new Level(Server.getInstance(), "rideable", world + "/", Anvil.class) {
            @Override
            public Map<Long, Entity> getChunkEntities(int chunkX, int chunkZ, boolean loadChunks) {
                assertFalse(loadChunks);
                if (chunkX == 0 && chunkZ == 0) return nativeChunk.getEntities();
                if (chunkX == 0 && chunkZ == 1) return customEntities;
                return Collections.emptyMap();
            }
        };
        when(first.getLevel()).thenReturn(level);
        level.addEntity(first);
        for (int i = 0; i < 3; i++) {
            assertArrayEquals(new Entity[]{first, prefetched, customFirst, customSecond}, level.getNearbyRideables(box, null));
        }
        prefetched.boundingBox = new SimpleAxisAlignedBB(1, 64, 1, 2, 65, 2);
        assertArrayEquals(new Entity[]{first, customFirst, customSecond}, level.getNearbyRideables(box, null));
        prefetched.boundingBox = box;
        prefetched.closed = true;
        assertArrayEquals(new Entity[]{first, customFirst, customSecond}, level.getNearbyRideables(box, null));
        prefetched.closed = false;
        when(first.isAlive()).thenAnswer(call -> {
            nativeChunk.getEntities().remove(42L);
            return true;
        });

        assertArrayEquals(new Entity[]{first, prefetched, customFirst, customSecond}, level.getNearbyRideables(box, null));
        assertFalse(nativeChunk.getEntities().containsKey(42L));
        assertArrayEquals(new Entity[]{first, customFirst, customSecond}, level.getNearbyRideables(box, null));
    }

    private static Entity rideable(long id, SimpleAxisAlignedBB box) {
        Entity entity = mock(Entity.class, withSettings().extraInterfaces(EntityRideable.class));
        when(entity.getId()).thenReturn(id);
        when(entity.isAlive()).thenReturn(true);
        entity.boundingBox = box;
        return entity;
    }

    @Test
    void nestedLivingTickKeepsTheOuterRideableScanBox(@TempDir Path world) throws Exception {
        when(Server.getInstance().getLanguage()).thenReturn(new cn.nukkit.lang.BaseLang("eng"));
        Anvil.generate(world + "/", "nested", 0L, Flat.class);
        Level level = new Level(Server.getInstance(), "nested", world + "/", Anvil.class);
        try {
            level.setDimensionData(DimensionData.LEGACY_DIMENSION);
            level.gameRules = GameRules.getDefault();
            BaseFullChunk chunk = level.getChunk(0, 0, true);
            chunk.setGenerated();
            List<Entity> collisions = new ArrayList<>();
            EntityLiving mob = new EntityLiving(chunk, Entity.getDefaultNBT(new Vector3(4.5, 64, 4.5))) {
                @Override public int getNetworkId() { return -1; }
                @Override public void collidingWith(Entity entity) { collisions.add(entity); }
            };
            SimpleAxisAlignedBB original = new SimpleAxisAlignedBB(4, 64, 4, 5, 65, 5);
            mob.boundingBox = original;
            Entity first = rideable(0L, original);
            Entity second = rideable(-1L, new SimpleAxisAlignedBB(5.1, 64, 4, 6, 65, 5));
            for (Entity rideable : List.of(first, second)) {
                when(rideable.getLevel()).thenReturn(level);
                level.addEntity(rideable);
                chunk.addEntity(rideable);
            }
            when(first.isAlive()).thenAnswer(call -> {
                if (mob.boundingBox == original) {
                    mob.boundingBox = new SimpleAxisAlignedBB(10, 64, 10, 11, 65, 11);
                    mob.entityBaseTick(2);
                    mob.boundingBox = original;
                }
                return true;
            });

            mob.entityBaseTick(1);

            verify(first, times(2)).isAlive();
            assertEquals(List.of(first, second), collisions);
        } finally {
            level.close();
        }
    }

    @Tag("perf")
    @Test
    void emptyChunkIterationAndNonRideableChunkScanAllocateZeroBytes(@TempDir Path directory) throws Exception {
        assumeTrue(ManagementFactory.getThreadMXBean() instanceof ThreadMXBean mx
                && mx.isThreadAllocatedMemorySupported(), "Thread allocation accounting unsupported");

        // 在独立 JVM 测量，避免其他测试的 Mockito 插桩影响分配统计。
        String javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        Path mockitoAgent = Path.of(Mockito.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path log = directory.resolve("rideable-allocation.log");
        Process child = new ProcessBuilder(javaBin, "-ea", "-Xmx512m", "-javaagent:" + mockitoAgent, "-cp", classpath,
                PickupEntityIndexRideableAndViewsTest.class.getName(), directory.toString())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            boolean finished = child.waitFor(30, TimeUnit.SECONDS);
            String output;
            try (var input = Files.newInputStream(log)) {
                output = new String(input.readNBytes(65_536), StandardCharsets.UTF_8);
            }
            assertTrue(finished, "Child allocation probe timed out\n" + output);
            assertEquals(0, child.exitValue(), output);
        } finally {
            if (child.isAlive()) {
                child.destroyForcibly();
                assertTrue(child.waitFor(10, TimeUnit.SECONDS), "Child allocation probe must be reaped");
            }
        }
    }

    public static void main(String[] args) {
        int exitCode = 0;
        MockServer.init();
        try {
            verifyZeroAllocationScan(args[0] + "/");
        } catch (Throwable t) {
            t.printStackTrace();
            exitCode = 1;
        } finally {
            MockServer.reset();
        }
        // Exit immediately once assertions and cleanup complete instead of waiting on
        // cached executor keep-alive threads created during Level initialization.
        System.exit(exitCode);
    }

    private static boolean hasAnyEntities(LevelDBChunk chunk) {
        Map<Long, Entity> entities = chunk.getEntities();
        return entities instanceof EntityPresenceIndex indexed ? indexed.hasAnyEntities() : !entities.isEmpty();
    }

    private static long measureMinAllocatedBytes(ThreadMXBean mx, IntSupplier body) {
        // 取五轮最低值，避免首次读取计数器的固定分配干扰结果。
        long minAllocated = Long.MAX_VALUE;
        for (int round = 0; round < 5; round++) {
            long before = mx.getCurrentThreadAllocatedBytes();
            int sink = body.getAsInt();
            long after = mx.getCurrentThreadAllocatedBytes();
            assertTrue(before >= 0 && after >= before, "Invalid thread allocation counter");
            assertEquals(0, sink);
            minAllocated = Math.min(minAllocated, after - before);
        }
        return minAllocated;
    }

    private static LevelDBChunk createInitializedChunk(int x, int z) {
        return new LevelDBChunk(null, x, z) {
            {
                for (int i = 0; i < this.sections.length; i++) {
                    if (this.sections[i] == null) {
                        this.sections[i] = EmptyChunkSection.bySectionY(i);
                    }
                }
            }
        };
    }

    private static void verifyZeroAllocationScan(String worldPath) throws Exception {
        ThreadMXBean mx = assertInstanceOf(ThreadMXBean.class, ManagementFactory.getThreadMXBean());
        assertTrue(mx.isThreadAllocatedMemorySupported());
        if (!mx.isThreadAllocatedMemoryEnabled()) mx.setThreadAllocatedMemoryEnabled(true);
        assertTrue(mx.isThreadAllocatedMemoryEnabled());

        LevelDBChunk emptyChunk = createInitializedChunk(0, 0);
        Entity dummy = mock(Entity.class);
        when(dummy.getId()).thenReturn(99L);
        emptyChunk.addEntity(dummy);
        emptyChunk.removeEntity(dummy);
        assertFalse(hasAnyEntities(emptyChunk));

        LevelDBChunk mobChunk = createInitializedChunk(1, 0);
        Entity mob = mock(Entity.class);
        when(mob.getId()).thenReturn(101L);
        mobChunk.addEntity(mob);
        assertTrue(hasAnyEntities(mobChunk));
        assertFalse(mobChunk.hasRideableEntities());

        when(Server.getInstance().getLanguage()).thenReturn(new cn.nukkit.lang.BaseLang("eng"));
        Anvil.generate(worldPath, "stub", 0L, Flat.class);
        StubLevel level = new StubLevel(worldPath, emptyChunk, mobChunk);
        Entity distantBoat = mock(Entity.class, withSettings().extraInterfaces(EntityRideable.class));
        when(distantBoat.getId()).thenReturn(500L);
        when(distantBoat.getLevel()).thenReturn(level);
        level.addEntity(distantBoat);
        assertTrue(level.hasRideableEntities());

        SimpleAxisAlignedBB box = new SimpleAxisAlignedBB(14.0, 64.0, 14.0, 18.0, 66.0, 18.0);
        for (int i = 0; i < 2_000; i++) {
            assertEquals(0, runDirectChunkPresencePass(emptyChunk, mobChunk));
            assertEquals(0, level.getNearbyRideables(box, mob).length);
        }

        long directAllocated = measureMinAllocatedBytes(mx, () -> {
            int sink = 0;
            for (int i = 0; i < 5_000; i++) {
                sink += runDirectChunkPresencePass(emptyChunk, mobChunk);
            }
            return sink;
        });
        assertTrue(directAllocated <= 2_048L,
                "Expected near-zero allocation for chunk entity/rideable probes, got " + directAllocated + " B across 5,000 ticks");

        long levelAllocated = measureMinAllocatedBytes(mx, () -> {
            int sink = 0;
            for (int i = 0; i < 5_000; i++) {
                sink += level.getNearbyRideables(box, mob).length;
            }
            return sink;
        });
        long perLevelCall = levelAllocated / 5_000;
        assertTrue(perLevelCall <= 64L,
                "Expected <=64 B/call, got " + perLevelCall + " B/call");
    }

    private static int runDirectChunkPresencePass(LevelDBChunk emptyChunk, LevelDBChunk mobChunk) {
        int sink = 0;
        for (Entity e : emptyChunk.getEntities().values()) {
            sink += e.hashCode();
        }
        if (mobChunk.hasRideableEntities()) {
            sink++;
        }
        return sink;
    }

    static class StubLevel extends Level {
        final LevelDBChunk emptyChunk;
        final LevelDBChunk mobChunk;

        StubLevel(String path, LevelDBChunk emptyChunk, LevelDBChunk mobChunk) {
            super(Server.getInstance(), "stub", path, Anvil.class);
            this.emptyChunk = emptyChunk;
            this.mobChunk = mobChunk;
        }

        @Override
        public Map<Long, Entity> getChunkEntities(int chunkX, int chunkZ, boolean loadChunks) {
            if ((chunkX == 0 || chunkX == 1) && (chunkZ == 0 || chunkZ == 1)) {
                return (chunkX == 0 ? emptyChunk : mobChunk).getEntities();
            }
            return Collections.emptyMap();
        }
    }
}
