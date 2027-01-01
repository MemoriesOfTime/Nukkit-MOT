package cn.nukkit.level;

import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.tickingarea.TickingArea;
import cn.nukkit.level.tickingarea.manager.SimpleTickingAreaManager;
import cn.nukkit.level.tickingarea.storage.JSONTickingAreaStorage;
import cn.nukkit.level.tickingarea.storage.TickingAreaStorage;
import cn.nukkit.plugin.PluginManager;
import cn.nukkit.utils.MainLogger;
import cn.nukkit.utils.collection.nb.Long2ObjectNonBlockingMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/**
 * Chunk garbage collection needs only the coordinates of the loaded chunks, and takes them from the
 * primitive hashes instead of a boxed copy of the whole chunk map.
 */
class LevelChunkGarbageCollectionTest {

    private Server server;
    private LevelProvider provider;
    private AtomicLong unloadClock;

    @BeforeEach
    void setUp() {
        MockServer.init();
        this.server = Mockito.mock(Server.class);
        Mockito.lenient().when(this.server.getPluginManager()).thenReturn(Mockito.mock(PluginManager.class));
        Mockito.lenient().when(this.server.getLogger()).thenReturn(Mockito.mock(MainLogger.class));
        this.provider = Mockito.mock(LevelProvider.class);
        this.unloadClock = new AtomicLong(1_000_000L);
    }

    private Level newLevel() throws Exception {
        Level level = Mockito.mock(Level.class, Mockito.CALLS_REAL_METHODS);
        setField(level, "server", this.server);
        setField(level, "provider", this.provider);
        setField(level, "blockEntities", new Long2ObjectNonBlockingMap<>());
        setField(level, "pendingChunkLoads", new ConcurrentHashMap<>());
        setField(level, "completedChunkLoads", new ConcurrentLinkedQueue<>());
        setField(level, "unloadQueue", new ChunkUnloadQueue(this.unloadClock::get));
        setField(level, "unloadTarget", new ChunkUnloadQueue.Target() {
            @Override
            public boolean isChunkInUse(long hash) {
                return level.isChunkInUse(hash);
            }

            @Override
            public boolean isChunkSaveBacklogged() {
                return level.isChunkSaveBacklogged();
            }

            @Override
            public boolean unloadChunk(long hash) {
                return level.unloadChunk(Level.getHashX(hash), Level.getHashZ(hash), true);
            }
        });
        setField(level, "chunkLoaders", new Long2ObjectNonBlockingMap<>());
        setField(level, "playerLoaders", new Long2ObjectNonBlockingMap<>());
        setField(level, "loaders", new Int2ObjectOpenHashMap<>());
        setField(level, "loaderCounter", new Int2IntOpenHashMap());
        doReturn(false).when(level).isSpawnChunk(anyInt(), anyInt());
        return level;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = Level.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static boolean isQueued(Level level, long hash) {
        return level.isUnloadChunkRequested(hash);
    }

    private static ChunkUnloadQueue unloadQueue(Level level) throws Exception {
        Field field = Level.class.getDeclaredField("unloadQueue");
        field.setAccessible(true);
        return (ChunkUnloadQueue) field.get(level);
    }

    /** 入队并把时钟推过宽限期，避免真实等待 / queues a chunk and moves the clock past its grace period. */
    private void queueDue(Level level, long hash) throws Exception {
        unloadQueue(level).request(hash);
        this.unloadClock.addAndGet(ChunkUnloadQueue.GRACE_MILLIS + 10_000L);
    }

    @Test
    void tickingAreasProtectQueuedChunksUntilTheLastCoveringAreaIsRemoved() throws Exception {
        Level level = newLevel();
        var manager = tickingAreas(level, Map.of());
        var pos = new TickingArea.ChunkPos(-3, 7);
        long hash = Level.chunkHash(-3, 7);
        queueDue(level, hash);

        manager.addTickingArea(new TickingArea("first", "world", pos));
        verify(level).loadChunk(-3, 7);
        assertTrue(level.isChunkInUse(hash));
        assertFalse(isQueued(level, hash));
        assertFalse(level.unloadChunkRequest(-3, 7));
        assertFalse(level.unloadChunk(-3, 7, true));
        manager.addTickingArea(new TickingArea("second", "world", pos));
        manager.removeTickingArea("first");
        assertTrue(level.isChunkInUse(hash));
        assertFalse(isQueued(level, hash));

        manager.removeTickingArea("second");
        assertFalse(level.isChunkInUse(hash));
        assertTrue(isQueued(level, hash));
        unloadClock.addAndGet(ChunkUnloadQueue.GRACE_MILLIS);
        level.unloadChunks();
        assertFalse(isQueued(level, hash));
    }

    @Test
    void removingAreasFromAnUnloadedWorldSurvivesRestart(@TempDir Path worlds) throws Exception {
        Files.createDirectory(worlds.resolve("world"));
        var storage = new JSONTickingAreaStorage(worlds.toString());
        var pos = new TickingArea.ChunkPos(7, 31);
        storage.addTickingArea(new TickingArea("one", "world", pos), new TickingArea("two", "world", pos));

        when(MockServer.get().getLevels()).thenReturn(Map.of());
        var manager = new SimpleTickingAreaManager(new JSONTickingAreaStorage(worlds.toString()));
        assertTrue(manager.containTickingArea("one"));
        manager.removeTickingArea("one");
        var restarted = new SimpleTickingAreaManager(new JSONTickingAreaStorage(worlds.toString()));
        assertFalse(restarted.containTickingArea("one"));
        assertTrue(restarted.containTickingArea("two"));

        restarted.removeAllTickingArea();
        assertTrue(new JSONTickingAreaStorage(worlds.toString()).readTickingArea().isEmpty());
    }

    @Test
    void renamedWorldOwnsItsSavedAreasAndCanDeleteThem(@TempDir Path worlds) throws IOException {
        Path original = Files.createDirectory(worlds.resolve("original"));
        var storage = new JSONTickingAreaStorage(worlds.toString());
        var pos = new TickingArea.ChunkPos(-2, 5);
        storage.addTickingArea(new TickingArea("one", "original", pos), new TickingArea("two", "original", pos));
        Path renamed = Files.move(original, worlds.resolve("renamed"));

        var restored = new JSONTickingAreaStorage(worlds.toString());
        var saved = restored.readTickingArea();
        assertEquals("renamed", saved.get("one").getLevelName());
        assertEquals(Set.of(pos), saved.get("one").getChunks());
        restored.removeTickingArea("one");
        assertEquals(Set.of("two"), new JSONTickingAreaStorage(worlds.toString()).readTickingArea().keySet());

        restored.removeAllTickingArea();
        assertFalse(Files.exists(renamed.resolve("tickingarea.json")));
        assertTrue(new JSONTickingAreaStorage(worlds.toString()).readTickingArea().isEmpty());
    }

    @Test
    void failedAreaRemovalCanBeRetriedAfterStorageRecovers(@TempDir Path worlds) throws Exception {
        Path folder = Files.createDirectory(worlds.resolve("world"));
        var storage = new JSONTickingAreaStorage(worlds.toString());
        var pos = new TickingArea.ChunkPos(7, 31);
        storage.addTickingArea(new TickingArea("one", "world", pos), new TickingArea("two", "world", pos));
        Path offline = Files.move(folder, worlds.resolve("offline"));
        var error = assertThrows(RuntimeException.class, () -> storage.removeTickingArea("one"));
        assertInstanceOf(IOException.class, error.getCause());
        assertTrue(storage.containTickingArea("one"));

        Files.move(offline, folder);
        storage.removeTickingArea("one");
        var restarted = new JSONTickingAreaStorage(worlds.toString());
        assertEquals(Set.of("two"), restarted.readTickingArea().keySet());
    }

    @Test
    void changingAnAreaDoesNotQueueWorkOnAnUnrelatedWorld() throws Exception {
        Level level = newLevel();
        var manager = tickingAreas(level, Map.of());
        Level unrelated = mock(Level.class);
        when(unrelated.getName()).thenReturn("other");
        when(MockServer.get().getLevels()).thenReturn(Map.of(1, level, 2, unrelated));
        doThrow(new RejectedExecutionException()).when(unrelated).refreshTickingAreas(any());

        manager.addTickingArea(new TickingArea("first", "world", new TickingArea.ChunkPos(4, 7)));
        assertTrue(level.isChunkInUse(4, 7));
        manager.removeTickingArea("first");
        assertFalse(level.isChunkInUse(4, 7));
        verify(unrelated, never()).refreshTickingAreas(any());
    }

    @Test
    void growingARegisteredAreaCannotBypassTheChunkLimitOnRefresh() throws Exception {
        Level level = newLevel();
        var manager = tickingAreas(level, Map.of());
        var area = new TickingArea("mutable", "world", new TickingArea.ChunkPos(0, 0));
        manager.addTickingArea(area);
        assertTrue(level.isChunkInUse(0, 0));

        for (int x = 1; x <= 100; x++) area.addChunk(new TickingArea.ChunkPos(x, 0));
        manager.loadAllTickingArea();
        verify(level).loadChunk(anyInt(), anyInt());
        assertFalse(level.isChunkInUse(100, 0));
        assertFalse(level.isChunkInUse(0, 0));
        assertTrue(isQueued(level, Level.chunkHash(0, 0)));
    }

    @Test
    void oldAreasRestoreWithinPerWorldLimitsWithoutRewritingTheFiles(@TempDir Path worlds) throws Exception {
        Path file = Files.createDirectory(worlds.resolve("world")).resolve("tickingarea.json");
        Files.createDirectory(worlds.resolve("other"));
        var storage = new JSONTickingAreaStorage(worlds.toString());
        var oversized = new TickingArea("a-large", "world");
        for (int x = 0; x <= 100; x++) oversized.addChunk(new TickingArea.ChunkPos(x, -1));
        storage.addTickingArea(oversized);
        for (int x = 10; x >= 0; x--) {
            storage.addTickingArea(new TickingArea("area-" + (10 + x), "world", new TickingArea.ChunkPos(x, 0)));
        }
        storage.addTickingArea(new TickingArea("foreign", "other", new TickingArea.ChunkPos(100, 5)));
        String original = Files.readString(file);

        Level level = newLevel();
        when(provider.getName()).thenReturn("world");
        when(provider.getPath()).thenReturn(worlds.resolve("world").toString());
        doReturn(true).when(level).loadChunk(anyInt(), anyInt());
        when(server.isPrimaryThread()).thenReturn(true);
        when(MockServer.get().getLevels()).thenReturn(Map.of(1, level));
        var manager = new SimpleTickingAreaManager(new JSONTickingAreaStorage(worlds.toString()));
        manager.loadAllTickingArea();

        assertFalse(level.isChunkInUse(0, -1));
        for (int x = 0; x < 10; x++) assertTrue(level.isChunkInUse(x, 0));
        assertFalse(level.isChunkInUse(10, 0));
        verify(level, times(10)).loadChunk(anyInt(), anyInt());
        assertTrue(manager.containTickingArea("foreign"));
        assertEquals(original, Files.readString(file));
    }

    @Test
    void restoringEmptyStorageReleasesPreviouslyPinnedChunks() throws Exception {
        Level level = newLevel();
        var saved = new TickingArea("saved", "world", new TickingArea.ChunkPos(5, 6));
        tickingAreas(level, Map.of("saved", saved)).loadAllTickingArea();
        assertTrue(level.isChunkInUse(5, 6));

        tickingAreas(level, Map.of()).loadAllTickingArea();
        assertFalse(level.isChunkInUse(5, 6));
        assertTrue(isQueued(level, Level.chunkHash(5, 6)));
    }

    @Test
    void restoresSavedAreasPerLevelAndReleasesThemOnRemoveAll() throws Exception {
        Level level = newLevel();
        var local = new TickingArea("saved", "world", new TickingArea.ChunkPos(0, 0));
        var foreign = new TickingArea("other", "nether", new TickingArea.ChunkPos(5, 6));
        var manager = tickingAreas(level, Map.of("saved", local, "other", foreign));

        manager.loadAllTickingArea();
        verify(level).loadChunk(0, 0);
        verify(level, never()).loadChunk(5, 6);
        assertTrue(level.isChunkInUse(0, 0));
        assertFalse(level.isChunkInUse(5, 6));
        assertTrue(manager.containTickingArea("other"));

        Level nether = newLevel();
        doReturn("nether").when(nether).getName();
        doReturn(true).when(nether).loadChunk(5, 6);
        when(MockServer.get().getLevels()).thenReturn(Map.of(1, level, 2, nether));
        nether.refreshTickingAreas(manager);
        assertTrue(nether.isChunkInUse(5, 6));
        assertFalse(nether.isChunkInUse(0, 0));

        manager.removeAllTickingArea();
        assertFalse(level.isChunkInUse(0, 0));
        assertFalse(nether.isChunkInUse(5, 6));
        assertTrue(isQueued(level, Level.chunkHash(0, 0)));
    }

    private SimpleTickingAreaManager tickingAreas(Level level, Map<String, TickingArea> saved) {
        var storage = mock(TickingAreaStorage.class);
        when(storage.readTickingArea()).thenReturn(saved);
        when(storage.supportsLevel(any())).thenReturn(true);
        var manager = new SimpleTickingAreaManager(storage);
        when(provider.getName()).thenReturn("world");
        doReturn(true).when(level).loadChunk(anyInt(), anyInt());
        when(server.isPrimaryThread()).thenReturn(true);
        when(MockServer.get().getLevels()).thenReturn(Map.of(1, level));
        return manager;
    }

    @Test
    void unloadIsRequestedFromChunkHashesWithoutCopyingTheChunkMap() throws Exception {
        Level level = this.newLevel();
        doReturn(true).when(level).isSpawnChunk(0, 0);
        Mockito.when(this.provider.getLoadedChunkHashes()).thenReturn(new long[]{
                Level.chunkHash(-3, 7), Level.chunkHash(12, -40), Level.chunkHash(0, 0)});

        level.doChunkGarbageCollection();

        assertTrue(isQueued(level, Level.chunkHash(-3, 7)));
        assertTrue(isQueued(level, Level.chunkHash(12, -40)));
        assertFalse(isQueued(level, Level.chunkHash(0, 0)), "spawn chunks stay loaded");
        verify(this.provider, never()).getLoadedChunks();
        verify(this.provider).doGarbageCollection();
    }

    @Test
    void everyLevelIdGetsAPhaseBetweenOneAndNinetyNine() {
        for (int id = 0; id < 10_000; id++) {
            int phase = Level.chunkGarbageCollectionPhase(id);
            assertTrue(phase >= 1 && phase < Level.CHUNK_GC_PERIOD, "phase " + phase + " for level " + id);
            assertNotEquals(0, phase);
        }
    }

    @Test
    void levelsLoadedTogetherGetDistinctPhases() {
        Set<Integer> phases = new HashSet<>();
        for (int id = 1; id <= 24; id++) {
            phases.add(Level.chunkGarbageCollectionPhase(id));
        }
        assertEquals(24, phases.size());
    }

    /**
     * 区块写积压背压测试:积压时本 tick 暂停卸载并保留队列,force 与非积压路径不受影响
     * <p>
     * Chunk-write backpressure tests: unloading pauses this tick while backlogged with the queue kept;
     * force and non-backlogged paths are unaffected
     *
     * @author LT_Name
     */
    @Test
    void isChunkSaveBackloggedDelegatesToProvider() throws Exception {
        Level level = newLevel();

        Mockito.when(this.provider.isChunkSaveBacklogged()).thenReturn(true);
        Assertions.assertTrue(level.isChunkSaveBacklogged());

        Mockito.when(this.provider.isChunkSaveBacklogged()).thenReturn(false);
        Assertions.assertFalse(level.isChunkSaveBacklogged());

        setField(level, "provider", null);
        Assertions.assertFalse(level.isChunkSaveBacklogged());
    }

    @Test
    void unloadChunksPausesAndKeepsQueueWhileBacklogged() throws Exception {
        Level level = newLevel();
        long hash = Level.chunkHash(3, 5);
        this.queueDue(level, hash);

        Mockito.when(this.provider.isChunkSaveBacklogged()).thenReturn(true);
        level.unloadChunks(50, false);

        Assertions.assertTrue(isQueued(level, hash), "queue entry must be kept for the next tick");
        Mockito.verify(level, Mockito.never()).unloadChunk(Mockito.anyInt(), Mockito.anyInt(), Mockito.anyBoolean());
    }

    @Test
    void unloadChunksProceedsWhenNotBacklogged() throws Exception {
        Level level = newLevel();
        long hash = Level.chunkHash(3, 5);
        this.queueDue(level, hash);

        Mockito.when(this.provider.isChunkSaveBacklogged()).thenReturn(false);
        Mockito.when(this.provider.isChunkLoaded(Mockito.anyInt(), Mockito.anyInt())).thenReturn(false);
        level.unloadChunks(50, false);

        Mockito.verify(level).unloadChunk(3, 5, true);
        Assertions.assertFalse(isQueued(level, hash));
    }

    @Test
    void forceUnloadBypassesBackpressure() throws Exception {
        Level level = newLevel();
        long hash = Level.chunkHash(3, 5);
        this.queueDue(level, hash);

        Mockito.when(this.provider.isChunkSaveBacklogged()).thenReturn(true);
        Mockito.when(this.provider.isChunkLoaded(Mockito.anyInt(), Mockito.anyInt())).thenReturn(false);
        level.unloadChunks(50, true);

        Assertions.assertFalse(isQueued(level, hash), "force must bypass backpressure");
    }

    private AtomicInteger queueUntilBacklogged(Level level, int pending) throws Exception {
        for (int x = 0; x < 3; x++) {
            this.queueDue(level, Level.chunkHash(x * 5, 10));
        }
        AtomicInteger writes = new AtomicInteger(pending);
        Mockito.when(this.provider.isChunkSaveBacklogged()).thenAnswer(ignored -> writes.get() >= 128);
        Mockito.doAnswer(ignored -> {
            writes.incrementAndGet();
            return true;
        }).when(level).unloadChunk(Mockito.anyInt(), Mockito.anyInt(), Mockito.anyBoolean());
        return writes;
    }

    @Test
    void countLimitedUnloadStopsAsSoonAsWriterReachesCapacityAndResumes() throws Exception {
        Level level = newLevel();
        AtomicInteger writes = queueUntilBacklogged(level, 127);
        level.unloadChunks(50, false);
        Assertions.assertEquals(128, writes.get(), "only one more unload fits in the pending-write window");
        Assertions.assertEquals(2, unloadQueue(level).size(), "deferred chunks remain queued");

        writes.set(0);
        level.unloadChunks(50, false);
        Assertions.assertEquals(2, writes.get());
        Assertions.assertTrue(unloadQueue(level).isEmpty(), "deferred unloads resume after the writer drains");
    }

    @Test
    void timeLimitedUnloadStopsAsSoonAsWriterReachesCapacity() throws Exception {
        Level level = newLevel();
        AtomicInteger writes = queueUntilBacklogged(level, 127);
        level.doGarbageCollection(10000);
        Assertions.assertEquals(128, writes.get());
        Assertions.assertEquals(2, unloadQueue(level).size());
        Mockito.verify(this.provider).doGarbageCollection(Mockito.anyLong());
    }

    @Test
    void forcedUnloadDrainsWholeQueueAfterReachingCapacity() throws Exception {
        Level level = newLevel();
        AtomicInteger writes = queueUntilBacklogged(level, 127);
        level.unloadChunks(50, true);
        Assertions.assertEquals(130, writes.get());
        Assertions.assertTrue(unloadQueue(level).isEmpty(), "shutdown must not leave chunks waiting for another tick");
    }

    @Test
    void aForcedCommandUnloadIsNotCappedByTheDefaultFifty() throws Exception {
        Level level = newLevel();
        for (int x = 0; x < 120; x++) {
            this.queueDue(level, Level.chunkHash(x, 20));
        }
        AtomicInteger writes = new AtomicInteger();
        Mockito.doAnswer(ignored -> {
            writes.incrementAndGet();
            return true;
        }).when(level).unloadChunk(Mockito.anyInt(), Mockito.anyInt(), Mockito.anyBoolean());
        Mockito.when(this.provider.isChunkSaveBacklogged()).thenReturn(true);

        level.unloadChunks(true);

        Assertions.assertEquals(120, writes.get(), "/gc 的一次强制卸载必须清空队列 / a forced command pass drains the queue");
        Assertions.assertTrue(unloadQueue(level).isEmpty());
    }

    @Test
    void overloadAfterPrimarySaveDoesNotSplitChangedNeighbours() throws Exception {
        Level level = newLevel();
        setField(level, "autoSave", true);
        AtomicInteger writes = new AtomicInteger(127);
        Mockito.when(this.provider.isChunkSaveBacklogged()).thenAnswer(ignored -> writes.get() >= 128);
        // A border save and all eight dirty neighbours form the existing indivisible unload pass.
        for (int x = 9; x <= 11; x++) {
            for (int z = 9; z <= 11; z++) {
                BaseFullChunk chunk = Mockito.mock(BaseFullChunk.class);
                Mockito.when(chunk.hasChanged()).thenReturn(true);
                Mockito.when(this.provider.isChunkLoaded(x, z)).thenReturn(true);
                Mockito.doReturn(chunk).when(level).getChunk(x, z);
                Mockito.doReturn(chunk).when(level).getChunk(x, z, false);
            }
        }
        Mockito.doAnswer(ignored -> {
            writes.incrementAndGet();
            return null;
        }).when(this.provider).saveChunk(Mockito.anyInt(), Mockito.anyInt());
        this.queueDue(level, Level.chunkHash(10, 10));

        level.unloadChunks(50, false);

        Assertions.assertEquals(136, writes.get(), "backpressure gates the next unload, never half of a border save");
        Assertions.assertTrue(unloadQueue(level).isEmpty());
        Mockito.verify(this.provider, Mockito.times(9)).saveChunk(Mockito.anyInt(), Mockito.anyInt());
        Mockito.verify(this.provider).unloadChunk(10, 10, true);
    }

}
