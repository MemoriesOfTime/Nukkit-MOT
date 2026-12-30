package cn.nukkit.level;

import cn.nukkit.Server;
import cn.nukkit.block.BlockID;
import cn.nukkit.entity.mob.enderdragon.EnderDragonFight;
import cn.nukkit.event.level.ChunkPopulateEvent;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.generic.EmptyChunkSection;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.Generator;
import cn.nukkit.level.generator.PopChunkManager;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.level.generator.task.LightPopulationTask;
import cn.nukkit.level.generator.task.PopulationTask;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.plugin.Plugin;
import cn.nukkit.scheduler.AsyncTask;
import cn.nukkit.scheduler.ServerScheduler;
import cn.nukkit.utils.MainLogger;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.*;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** An active population owner must finish before loaded terrain is admitted. */
class PopulatedChunkAdmissionTest {
    private static Level level(BaseFullChunk loaded, boolean full, boolean pending) throws Exception {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        Long2ObjectOpenHashMap<Boolean> queue = new Long2ObjectOpenHashMap<>();
        if (full) queue.put(Level.chunkHash(99, 99), Boolean.TRUE);
        if (pending) queue.put(Level.chunkHash(3, 5), Boolean.TRUE);
        field(level, "chunkPopulationQueue", queue);
        field(level, "chunkPopulationQueueSize", 1);
        doReturn(loaded).when(level).getChunkIfLoaded(3, 5);
        doReturn(loaded).when(level).getChunk(3, 5, true);
        return level;
    }

    private static void field(Level level, String name, Object value) throws Exception {
        var field = Level.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(level, value);
        if (name.equals("chunkPopulationQueue")) {
            field(level, "chunkLightRetries", new Long2ObjectOpenHashMap<>());
        }
    }

    private static BaseFullChunk populated() {
        BaseFullChunk chunk = mock(BaseFullChunk.class);
        when(chunk.isPopulated()).thenReturn(true);
        return chunk;
    }

    @Test
    void populatedChunkBypassesFullQueueWithoutLoading() throws Exception {
        Level level = level(populated(), true, false);
        assertTrue(level.populateChunk(3, 5, false));
        verify(level, never()).getChunk(anyInt(), anyInt(), anyBoolean());
    }

    @Test
    void activePopulationEntryStillBlocksAfterPopulatedFlag() throws Exception {
        Level level = level(populated(), false, true);
        assertFalse(level.populateChunk(3, 5, false));
        assertFalse(level.populateChunk(3, 5, true));
        verify(level, never()).getChunk(anyInt(), anyInt(), anyBoolean());
    }

    @Test
    void unpopulatedChunkStillWaitsAtFullQueue() throws Exception {
        Level level = level(mock(BaseFullChunk.class), true, false);
        assertFalse(level.populateChunk(3, 5, false));
        verify(level, never()).getChunk(anyInt(), anyInt(), anyBoolean());
    }

    @Test
    void unloadedChunkStillWaitsWithoutColdReadAtFullQueue() throws Exception {
        Level level = level(null, true, false);
        assertFalse(level.populateChunk(3, 5, false));
        verify(level, never()).getChunk(anyInt(), anyInt(), anyBoolean());
    }

    @Test
    void ordinaryPopulatedChunkKeepsReadyResult() throws Exception {
        Level level = level(populated(), false, false);
        assertTrue(level.populateChunk(3, 5, false));
    }

    @Test
    void abandoningAStalePopulationReleasesItsEntryAndNeighbourLocks() throws Exception {
        Level level = level(populated(), false, false);
        Long2ObjectOpenHashMap<Boolean> queue = new Long2ObjectOpenHashMap<>();
        Long2LongOpenHashMap locks = new Long2LongOpenHashMap();
        queue.put(Level.chunkHash(3, 5), Boolean.TRUE);
        for (int x = 2; x <= 4; x++) {
            for (int z = 4; z <= 6; z++) {
                locks.put(Level.chunkHash(x, z), Level.chunkHash(3, 5));
            }
        }
        field(level, "chunkPopulationQueue", queue);
        field(level, "chunkPopulationLock", locks);

        level.abandonChunkPopulation(3, 5);

        assertTrue(queue.isEmpty());
        assertTrue(locks.isEmpty());
    }

    @Test
    void staleEntryNoLongerHidesThePopulatedColumn() throws Exception {
        Level level = level(populated(), false, true);
        field(level, "chunkPopulationLock", new Long2LongOpenHashMap());

        assertFalse(level.populateChunk(3, 5, false), "a stale pending entry blocks admission");
        level.abandonChunkPopulation(3, 5);
        assertTrue(level.populateChunk(3, 5, false));
    }

    @Test
    void populationPublishesOnlyNeighboursChangedOrReplacedDuringThisPass() {
        Level level = mock(Level.class);
        doCallRealMethod().when(level).runGenerationCallbacks(any());
        Generator generator = mock(Generator.class);
        var manager = new PopChunkManager(1L, DimensionEnum.OVERWORLD::getDimensionData);
        when(level.getGenerator()).thenReturn(generator);
        when(generator.getChunkManager()).thenReturn(manager);
        LevelProvider provider = ChunkLifecycleFixture.provider();
        when(level.getChunk(anyInt(), anyInt(), eq(true))).thenAnswer(call -> {
            var chunk = LevelDBChunk.getEmptyChunk(call.getArgument(0), call.getArgument(1), provider);
            chunk.setPopulated();
            return chunk;
        });
        BaseFullChunk center = mock(BaseFullChunk.class);
        when(center.getX()).thenReturn(3);
        when(center.getZ()).thenReturn(5);
        when(center.isGenerated()).thenReturn(true);
        var replacement = LevelDBChunk.getEmptyChunk(2, 5, provider);
        replacement.setPopulated();
        doAnswer(call -> {
            var changed = manager.getChunk(4, 5);
            changed.setBlock(0, 60, 0, BlockID.STONE);
            changed.setChanged(false); // 模拟保存已完成，修改仍需通知观察者。
            manager.setChunk(2, 5, replacement);
            return null;
        }).when(generator).populateChunk(3, 5);

        PopulationTask task = new PopulationTask(level, center);
        BaseFullChunk untouched = levelChunkAt(task, 3, 4);
        BaseFullChunk edited = levelChunkAt(task, 4, 5);
        BaseFullChunk fresh = levelChunkAt(task, 3, 6);
        fresh.setGenerated(false);
        fresh.setChanged(false);
        assertTrue(untouched.hasChanged());
        task.onRun();
        task.onCompletion(mock(Server.class));

        verify(level).generateChunkCallback(3, 5, center, false);
        verify(level).generateChunkCallback(4, 5, edited);
        verify(level).generateChunkCallback(2, 5, replacement);
        verify(level).generateChunkCallback(3, 6, fresh);
        verify(level, times(3)).generateChunkCallback(anyInt(), anyInt(), any());
        assertTrue(untouched.hasChanged(), "skipping a resend must not discard pending saves");
    }

    private static BaseFullChunk levelChunkAt(PopulationTask task, int x, int z) {
        return Arrays.stream(task.chunks).filter(chunk -> chunk.getX() == x && chunk.getZ() == z)
                .findFirst().orElseThrow();
    }

    @Test
    void abortedPopulationTaskReleasesItsSlot() throws Exception {
        Level level = mock(Level.class);
        BaseFullChunk chunk = mock(BaseFullChunk.class);
        when(chunk.getX()).thenReturn(3);
        when(chunk.getZ()).thenReturn(5);
        when(level.getSeed()).thenReturn(1L);
        when(level.getChunk(anyInt(), anyInt(), eq(true))).thenReturn(chunk);
        Generator generator = mock(Generator.class);
        SimpleChunkManager manager = mock(SimpleChunkManager.class);
        doThrow(new IllegalStateException("boom")).when(manager).cleanChunks(anyLong());
        when(level.getGenerator()).thenReturn(generator);
        when(generator.getChunkManager()).thenReturn(manager);
        // mock 的 runGenerationCallbacks 是空操作；失败收敛须内联执行才能被观察
        // The mock's runGenerationCallbacks is a no-op; run the failure settlement inline
        doAnswer(call -> {
            ((Runnable) call.getArgument(0)).run();
            return null;
        }).when(level).runGenerationCallbacks(any());
        PopulationTask task = new PopulationTask(level, chunk);

        assertDoesNotThrow(task::onRun, "a throwing population task must not escape its runner");
        task.onCompletion(mock(Server.class));

        verify(level).abandonChunkPopulation(3, 5);
    }

    @Test
    void rejectedPopulationTaskDoesNotLeaveAPendingEntry() throws Exception {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        Server server = mock(Server.class);
        ServerScheduler scheduler = mock(ServerScheduler.class);
        doThrow(new RejectedExecutionException("full")).when(scheduler)
                .scheduleAsyncTask(any(Plugin.class), any(AsyncTask.class));
        when(server.getScheduler()).thenReturn(scheduler);
        when(server.getLogger()).thenReturn(mock(MainLogger.class));
        field(level, "server", server);
        Long2ObjectOpenHashMap<Boolean> queue = new Long2ObjectOpenHashMap<>();
        Long2LongOpenHashMap locks = new Long2LongOpenHashMap();
        field(level, "chunkPopulationQueue", queue);
        field(level, "chunkPopulationLock", locks);
        field(level, "chunkPopulationQueueSize", 8);
        doReturn(null).when(level).getChunkIfLoaded(3, 5);
        BaseFullChunk chunk = mock(BaseFullChunk.class);
        when(chunk.isPopulated()).thenReturn(false);
        when(chunk.getX()).thenReturn(3);
        when(chunk.getZ()).thenReturn(5);
        doReturn(chunk).when(level).getChunk(anyInt(), anyInt(), anyBoolean());
        doReturn(1L).when(level).getSeed();

        assertFalse(level.populateChunk(3, 5, false));

        assertTrue(queue.isEmpty(), "a rejected population task must not leave a pending entry");
        assertTrue(locks.isEmpty());
    }

    @Test
    void failedLightPopulationRetriesLightOnlyAndStaysBlocked() throws Exception {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        Server server = mock(Server.class);
        ServerScheduler scheduler = mock(ServerScheduler.class);
        when(server.getScheduler()).thenReturn(scheduler);
        when(server.getLogger()).thenReturn(mock(MainLogger.class));
        field(level, "server", server);
        Long2ObjectOpenHashMap<Boolean> queue = new Long2ObjectOpenHashMap<>();
        Long2LongOpenHashMap locks = new Long2LongOpenHashMap();
        queue.put(Level.chunkHash(3, 5), Boolean.TRUE);
        for (int x = 2; x <= 4; x++) {
            for (int z = 4; z <= 6; z++) {
                locks.put(Level.chunkHash(x, z), Level.chunkHash(3, 5));
            }
        }
        field(level, "chunkPopulationQueue", queue);
        field(level, "chunkPopulationLock", locks);
        field(level, "chunkPopulationQueueSize", 8);
        doReturn(1L).when(level).getSeed();

        AtomicBoolean populated = new AtomicBoolean();
        BaseFullChunk chunk = mock(BaseFullChunk.class);
        when(chunk.isPopulated()).thenAnswer(call -> populated.get());
        doAnswer(call -> {
            populated.set(true);
            return null;
        }).when(chunk).setPopulated();
        doAnswer(call -> {
            populated.set((Boolean) call.getArgument(0));
            return null;
        }).when(chunk).setPopulated(anyBoolean());
        doThrow(new IllegalStateException("light boom")).when(chunk).populateSkyLight();
        when(chunk.getX()).thenReturn(3);
        when(chunk.getZ()).thenReturn(5);
        when(chunk.isGenerated()).thenReturn(true);
        doReturn(chunk).when(level).getChunk(anyInt(), anyInt(), eq(true));
        doReturn(chunk).when(level).getChunkIfLoaded(3, 5);

        Generator generator = mock(Generator.class);
        SimpleChunkManager manager = mock(SimpleChunkManager.class);
        when(generator.getChunkManager()).thenReturn(manager);
        doReturn(chunk).when(manager).getChunk(anyInt(), anyInt());
        doReturn(generator).when(level).getGenerator();

        PopulationTask task = new PopulationTask(level, chunk);
        assertDoesNotThrow(task::onRun, "a throwing population task must not escape its runner");
        task.onCompletion(server);

        assertTrue(populated.get(),
                "terrain decoration already succeeded, so the populated flag must stay published");
        assertTrue(queue.isEmpty(), "light-only recovery must return the terrain population slot");
        assertTrue(locks.containsKey(Level.chunkHash(2, 4)),
                "the 3x3 population locks must stay held while light retries run");
        assertFalse(level.populateChunk(3, 5, false),
                "the column must stay blocked even though it is published as populated");

        ArgumentCaptor<AsyncTask> retry = ArgumentCaptor.forClass(AsyncTask.class);
        verify(scheduler).scheduleAsyncTask(eq(InternalPlugin.INSTANCE), retry.capture());
        assertInstanceOf(LightPopulationTask.class, retry.getValue());
        verify(generator, times(1)).populateChunk(3, 5);
    }

    @Test
    void pendingLightRetryBlocksAdmissionAndArmsOnce() throws Exception {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        Server server = mock(Server.class);
        ServerScheduler scheduler = mock(ServerScheduler.class);
        when(server.getScheduler()).thenReturn(scheduler);
        field(level, "server", server);
        Long2ObjectOpenHashMap<Boolean> queue = new Long2ObjectOpenHashMap<>();
        Long2LongOpenHashMap locks = new Long2LongOpenHashMap();
        queue.put(Level.chunkHash(3, 5), Boolean.TRUE);
        for (int x = 2; x <= 4; x++) {
            for (int z = 4; z <= 6; z++) {
                locks.put(Level.chunkHash(x, z), Level.chunkHash(3, 5));
            }
        }
        field(level, "chunkPopulationQueue", queue);
        field(level, "chunkPopulationLock", locks);
        field(level, "chunkPopulationQueueSize", 8);

        BaseFullChunk chunk = mock(BaseFullChunk.class);
        when(chunk.isPopulated()).thenReturn(true);
        doReturn(chunk).when(level).getChunkIfLoaded(3, 5);
        level.scheduleChunkLightRetry(3, 5, chunk);

        assertFalse(level.populateChunk(3, 5, false),
                "a decorated but unlit column must not be admitted");
        ArgumentCaptor<AsyncTask> armed = ArgumentCaptor.forClass(AsyncTask.class);
        verify(scheduler).scheduleAsyncTask(eq(InternalPlugin.INSTANCE), armed.capture());
        assertInstanceOf(LightPopulationTask.class, armed.getValue());

        assertFalse(level.populateChunk(3, 5, false),
                "the column stays blocked while the light retry is in flight");
        verify(scheduler, times(1)).scheduleAsyncTask(any(Plugin.class), any(AsyncTask.class));
    }

    @Test
    void exhaustedLightBurstKeepsTheColumnBlocked() throws Exception {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        Server server = mock(Server.class);
        ServerScheduler scheduler = mock(ServerScheduler.class);
        when(server.getScheduler()).thenReturn(scheduler);
        when(server.getLogger()).thenReturn(mock(MainLogger.class));
        when(level.getId()).thenReturn(7);
        when(server.getLevel(7)).thenReturn(level);
        field(level, "server", server);
        Long2ObjectOpenHashMap<Boolean> queue = new Long2ObjectOpenHashMap<>();
        Long2LongOpenHashMap locks = new Long2LongOpenHashMap();
        queue.put(Level.chunkHash(3, 5), Boolean.FALSE);
        for (int x = 2; x <= 4; x++) {
            for (int z = 4; z <= 6; z++) {
                locks.put(Level.chunkHash(x, z), Level.chunkHash(3, 5));
            }
        }
        field(level, "chunkPopulationQueue", queue);
        field(level, "chunkPopulationLock", locks);
        field(level, "chunkPopulationQueueSize", 8);

        BaseFullChunk chunk = mock(BaseFullChunk.class);
        BaseFullChunk copy = mock(BaseFullChunk.class);
        when(chunk.getX()).thenReturn(3);
        when(chunk.getZ()).thenReturn(5);
        when(chunk.isPopulated()).thenReturn(true);
        when(chunk.clone()).thenReturn(copy);
        doThrow(new IllegalStateException("light boom")).when(copy).populateSkyLight();
        doReturn(chunk).when(level).getChunkIfLoaded(3, 5);

        level.scheduleChunkLightRetry(3, 5, chunk);
        ArgumentCaptor<AsyncTask> initial = ArgumentCaptor.forClass(AsyncTask.class);
        verify(scheduler).scheduleAsyncTask(eq(InternalPlugin.INSTANCE), initial.capture());
        LightPopulationTask task = (LightPopulationTask) initial.getValue();
        for (int attempt = 1; attempt <= 2; attempt++) {
            task.onRun();
            task.onCompletion(server);

            ArgumentCaptor<Runnable> delay = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler, times(attempt)).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), delay.capture(), eq(20));
            delay.getValue().run();
            ArgumentCaptor<AsyncTask> next = ArgumentCaptor.forClass(AsyncTask.class);
            verify(scheduler, times(attempt + 1)).scheduleAsyncTask(eq(InternalPlugin.INSTANCE), next.capture());
            task = (LightPopulationTask) next.getValue();
        }
        task.onRun();
        task.onCompletion(server);

        assertTrue(queue.isEmpty(), "an exhausted light burst must not consume terrain population capacity");
        assertTrue(locks.isEmpty(), "neighbour locks are released once only light remains");
        assertFalse(level.populateChunk(3, 5, false),
                "an exhausted but unlit column must stay blocked");

        ArgumentCaptor<Runnable> backoff = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), backoff.capture(), eq(200));
        backoff.getValue().run();
        ArgumentCaptor<AsyncTask> rearmed = ArgumentCaptor.forClass(AsyncTask.class);
        verify(scheduler, times(4)).scheduleAsyncTask(eq(InternalPlugin.INSTANCE), rearmed.capture());
        assertInstanceOf(LightPopulationTask.class, rearmed.getValue());
    }

    @Test
    void endFightSeesTheMountedChunkBeforePopulateListeners() throws Exception {
        PopulationFixture fixture = new PopulationFixture();
        EnderDragonFight fight = mock(EnderDragonFight.class);
        field(fixture.level, "enderDragonFight", fight);
        LightPopulationTask task = fixture.startLightRecovery(3, 5);
        task.onRun();
        task.onCompletion(fixture.server);

        var plugins = fixture.server.getPluginManager();
        var order = inOrder(fight, plugins);
        order.verify(fight).beforeChunkPopulateEvent(fixture.chunk(3, 5));
        order.verify(plugins).callEvent(isA(ChunkPopulateEvent.class));
    }

    @Test
    void pendingEntryIsReleasedAfterLightCompletes() throws Exception {
        PopulationFixture fixture = new PopulationFixture();
        ChunkLoader loader = mock(ChunkLoader.class);
        doReturn(new ChunkLoader[]{loader}).when(fixture.level).getChunkLoaders(3, 5);
        LightPopulationTask task = fixture.startLightRecovery(3, 5);
        assertFalse(fixture.level.populateChunk(3, 5));
        task.onRun();
        task.onCompletion(fixture.server);
        assertTrue(fixture.level.populateChunk(3, 5), "the now-lit column is admitted");
        task.onCompletion(fixture.server);
        verify(fixture.server.getPluginManager()).callEvent(isA(ChunkPopulateEvent.class));
        verify(loader).onChunkPopulated(fixture.chunk(3, 5));
    }

    @Test
    void completedLightRetryPreservesNeighbourPopulationLocks() throws Exception {
        PopulationFixture fixture = new PopulationFixture();
        LightPopulationTask retry = fixture.startLightRecovery(3, 5);
        fixture.level.releaseChunkPopulationLocks(3, 5);
        fixture.level.populateChunk(4, 5);
        int submitted = fixture.tasks.size();

        retry.onRun();
        retry.onCompletion(fixture.server);
        fixture.level.populateChunk(3, 4);

        assertEquals(submitted, fixture.tasks.size(),
                "finishing A's light must not remove B's locks and admit overlapping C");
    }

    @Test
    void repeatedPauseAtOriginPreservesNeighbourPopulationLocks() throws Exception {
        PopulationFixture fixture = new PopulationFixture();
        fixture.startLightRecovery(0, 0);
        fixture.level.pauseChunkLightRetry(0, 0);
        fixture.level.populateChunk(1, 0);
        int submitted = fixture.tasks.size();

        fixture.level.pauseChunkLightRetry(0, 0);
        fixture.level.populateChunk(0, 1);

        assertEquals(submitted, fixture.tasks.size(), "owner hash zero must not clear the neighbour's locks");
    }

    @Test
    void neighbourPublicationCannotCompleteAnotherColumnsLightRecovery() throws Exception {
        PopulationFixture fixture = new PopulationFixture();
        LightPopulationTask retry = fixture.startLightRecovery(3, 5);
        fixture.level.releaseChunkPopulationLocks(3, 5);
        fixture.level.populateChunk(4, 5);

        fixture.level.generateChunkCallback(3, 5, fixture.chunk(3, 5));

        assertFalse(fixture.level.populateChunk(3, 5),
                "publishing A as B's changed neighbour must not complete A's light recovery");
        fixture.level.generateChunkCallback(4, 5, fixture.chunk(4, 5), false);
        retry.onRun();
        retry.onCompletion(fixture.server);
        assertTrue(fixture.level.populateChunk(3, 5),
                "only A's successful light retry may admit the column");
    }

    @Test
    void unloadedLightRecoveryDoesNotConsumePopulationCapacity() throws Exception {
        PopulationFixture fixture = new PopulationFixture();
        field(fixture.level, "chunkPopulationQueueSize", 1);
        fixture.startLightRecovery(3, 5);
        fixture.chunks.remove(Level.chunkHash(3, 5));
        fixture.level.pauseChunkLightRetry(3, 5);
        int submitted = fixture.tasks.size();

        fixture.level.populateChunk(30, 50);

        assertEquals(submitted + 1, fixture.tasks.size(),
                "an unloaded paused recovery must leave capacity for unrelated terrain population");
        assertInstanceOf(PopulationTask.class, fixture.tasks.get(submitted));
    }

    @Test
    void unloadedLightRecoveryReloadsWithoutRepeatingDecoration() throws Exception {
        PopulationFixture fixture = new PopulationFixture();
        fixture.startLightRecovery(3, 5);
        BaseFullChunk source = fixture.chunks.remove(Level.chunkHash(3, 5));
        fixture.level.pauseChunkLightRetry(3, 5);
        doAnswer(call -> {
            fixture.chunks.put(Level.chunkHash(3, 5), source);
            return source;
        }).when(fixture.level).getChunk(3, 5, true);
        int submitted = fixture.tasks.size();

        assertFalse(fixture.level.populateChunk(3, 5));

        assertEquals(submitted + 1, fixture.tasks.size());
        assertInstanceOf(LightPopulationTask.class, fixture.tasks.get(submitted), "reload resumes light only");
        assertFalse(fixture.level.populateChunk(3, 5));
        assertEquals(submitted + 1, fixture.tasks.size(), "repeated requests must not duplicate the light task");
    }

    @Test
    void lightRecoveryDoesNotOverwriteNewerNeighbourEdits() throws Exception {
        PopulationFixture fixture = new PopulationFixture();
        LightPopulationTask retry = fixture.startLightRecovery(3, 5);
        BaseFullChunk source = fixture.chunk(3, 5);
        retry.onRun();
        when(source.getModificationVersion()).thenReturn(1L);

        retry.onCompletion(fixture.server);

        assertSame(source, fixture.chunk(3, 5), "an old light snapshot must not replace more recent terrain edits");
        assertFalse(fixture.level.populateChunk(3, 5), "the column stays blocked while fresh light is pending");
    }

    @Test
    void savingDoesNotHideChangesFromLightSnapshotValidation() {
        var chunk = LevelDBChunk.getEmptyChunk(3, 5);
        Arrays.fill(chunk.getSections(), EmptyChunkSection.bySectionY(0));
        long version = chunk.getModificationVersion();
        chunk.setChanged();
        chunk.setChanged(false);

        assertEquals(0, chunk.getChanges(), "saving clears dirty work");
        assertTrue(chunk.getModificationVersion() > version, "saving must not erase the async snapshot revision");
        BaseFullChunk copy = chunk.clone();
        long sourceVersion = chunk.getModificationVersion();
        copy.setChanged();
        assertEquals(sourceVersion, chunk.getModificationVersion(), "a light copy has its own revision counter");
    }

    @Test
    void rejectedDelayedSubmissionLeavesLightRecoveryRearmable() throws Exception {
        PopulationFixture fixture = new PopulationFixture();
        LightPopulationTask retry = fixture.startLightRecovery(3, 5);
        BaseFullChunk copy = fixture.chunk(3, 5).clone();
        doThrow(new IllegalStateException("light failure")).when(copy).populateSkyLight();
        retry.onRun();
        retry.onCompletion(fixture.server);
        ArgumentCaptor<Runnable> delayed = ArgumentCaptor.forClass(Runnable.class);
        verify(fixture.scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), delayed.capture(), eq(20));
        doThrow(new RejectedExecutionException("stopped")).when(fixture.scheduler)
                .scheduleAsyncTask(any(Plugin.class), any(AsyncTask.class));

        assertDoesNotThrow(() -> delayed.getValue().run());

        doAnswer(call -> {
            fixture.tasks.add(call.getArgument(1));
            return null;
        }).when(fixture.scheduler).scheduleAsyncTask(any(Plugin.class), any(AsyncTask.class));
        int submitted = fixture.tasks.size();
        assertFalse(fixture.level.populateChunk(3, 5));
        assertEquals(submitted + 1, fixture.tasks.size(), "the next request must re-arm the rejected light task");
    }

    @Test
    void structureRelightRejectsChunksThatAreNotPopulated() throws Exception {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        field(level, "server", mock(Server.class));
        field(level, "chunkPopulationQueue", new Long2ObjectOpenHashMap<Boolean>());
        field(level, "chunkPopulationLock", new Long2LongOpenHashMap());
        BaseFullChunk chunk = mock(BaseFullChunk.class);

        assertFalse(level.tryScheduleStructureRelight(3, 5, chunk));
        assertFalse(level.tryScheduleStructureRelight(3, 5, null));
    }

    @Test
    void structureRelightReturnsFalseWhileTheColumnIsBusy() throws Exception {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        Server server = mock(Server.class);
        ServerScheduler scheduler = mock(ServerScheduler.class);
        when(server.getScheduler()).thenReturn(scheduler);
        field(level, "server", server);
        Long2ObjectOpenHashMap<Boolean> queue = new Long2ObjectOpenHashMap<>();
        Long2ObjectOpenHashMap<Object> retries = new Long2ObjectOpenHashMap<>();
        queue.put(Level.chunkHash(3, 5), Boolean.TRUE);
        retries.put(Level.chunkHash(9, 9), new Object());
        field(level, "chunkPopulationQueue", queue);
        field(level, "chunkLightRetries", retries);
        field(level, "chunkPopulationLock", new Long2LongOpenHashMap());
        BaseFullChunk chunk = populated();

        assertFalse(level.tryScheduleStructureRelight(3, 5, chunk), "a queued column must defer the relight");
        assertFalse(level.tryScheduleStructureRelight(9, 9, chunk), "a light-retried column must defer the relight");
        verify(scheduler, never()).scheduleAsyncTask(any(), any(AsyncTask.class));
    }

    /**
     * 邻列的 population 任务通过 3×3 锁占用本列时，结构补光必须等待，不能与 population 写入并发。
     * <p>
     * While a neighbour's population task holds the 3x3 lock covering this column, the structure
     * relight must wait instead of racing the population writes.
     */
    @Test
    void structureRelightDefersWhileANeighbourPopulationOwnsTheColumn() throws Exception {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        Server server = mock(Server.class);
        ServerScheduler scheduler = mock(ServerScheduler.class);
        when(server.getScheduler()).thenReturn(scheduler);
        field(level, "server", server);
        field(level, "chunkPopulationQueue", new Long2ObjectOpenHashMap<Boolean>());
        field(level, "chunkLightRetries", new Long2ObjectOpenHashMap<Object>());
        Long2LongOpenHashMap locks = new Long2LongOpenHashMap();
        locks.put(Level.chunkHash(3, 5), Level.chunkHash(2, 4));
        field(level, "chunkPopulationLock", locks);

        assertFalse(level.tryScheduleStructureRelight(3, 5, populated()),
                "a 3x3 population lock owned by a neighbour must defer the relight");
        verify(scheduler, never()).scheduleAsyncTask(any(), any(AsyncTask.class));
    }

    @Test
    void relightCannotReplaceAColumnBorrowedAfterItsSnapshot() throws Exception {
        BaseFullChunk source = populated();
        when(source.getX()).thenReturn(3);
        when(source.getZ()).thenReturn(5);
        BaseFullChunk copy = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        when(copy.clone()).thenReturn(copy);
        Level level = level(source, false, false);
        Server server = mock(Server.class);
        ServerScheduler scheduler = mock(ServerScheduler.class);
        when(server.getScheduler()).thenReturn(scheduler);
        when(server.getLevel(anyInt())).thenReturn(level);
        field(level, "server", server);
        field(level, "chunkLightRetries", new Long2ObjectOpenHashMap<>());
        Long2LongOpenHashMap locks = new Long2LongOpenHashMap();
        field(level, "chunkPopulationLock", locks);
        doReturn(true).when(level).tryGenerateChunkCallback(anyInt(), anyInt(), same(copy));

        LightPopulationTask task = new LightPopulationTask(level, source, null, true);
        task.onRun();
        locks.put(Level.chunkHash(3, 5), Level.chunkHash(2, 4));
        task.onCompletion(server);

        verify(level, never()).tryGenerateChunkCallback(anyInt(), anyInt(), any());
        verify(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), any(Runnable.class), eq(20));
    }

    /**
     * 结构补光不得创建回执：回执会走 completeChunkLightRetry 的旧光短路。这里断言它确实以
     * null 回执、强制重发的任务调度，并且不改 population 队列与锁。
     * <p>
     * A structure relight must not create a receipt, which would hit the stale-light short-circuit in
     * completeChunkLightRetry; it schedules a null-receipt, resend-forcing task and leaves the queue
     * and locks untouched.
     */
    @Test
    void structureRelightSchedulesAForcedNullReceiptTask() throws Exception {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        Server server = mock(Server.class);
        ServerScheduler scheduler = mock(ServerScheduler.class);
        when(server.getScheduler()).thenReturn(scheduler);
        field(level, "server", server);
        Long2ObjectOpenHashMap<Boolean> queue = new Long2ObjectOpenHashMap<>();
        Long2ObjectOpenHashMap<Object> retries = new Long2ObjectOpenHashMap<>();
        Long2LongOpenHashMap locks = new Long2LongOpenHashMap();
        locks.put(Level.chunkHash(2, 4), Level.chunkHash(2, 4));
        field(level, "chunkPopulationQueue", queue);
        field(level, "chunkLightRetries", retries);
        field(level, "chunkPopulationLock", locks);
        BaseFullChunk chunk = populated();
        when(chunk.getX()).thenReturn(3);
        when(chunk.getZ()).thenReturn(5);
        BaseFullChunk lit = mock(BaseFullChunk.class);
        when(lit.getX()).thenReturn(3);
        when(lit.getZ()).thenReturn(5);
        when(lit.isLightPopulated()).thenReturn(true);
        when(chunk.clone()).thenReturn(lit);
        when(lit.clone()).thenReturn(lit);
        doReturn(chunk).when(level).getChunkIfLoaded(3, 5);
        doReturn(level).when(server).getLevel(anyInt());
        doReturn(true).when(level).tryGenerateChunkCallback(eq(3), eq(5), same(lit));
        doNothing().when(level).resendChunk(3, 5);
        AtomicBoolean finished = new AtomicBoolean();
        java.util.function.Consumer<Boolean> onFinished = finished::set;

        assertTrue(level.tryScheduleStructureRelight(3, 5, chunk, onFinished));

        ArgumentCaptor<AsyncTask> task = ArgumentCaptor.forClass(AsyncTask.class);
        verify(scheduler).scheduleAsyncTask(eq(InternalPlugin.INSTANCE), task.capture());
        LightPopulationTask relight = assertInstanceOf(LightPopulationTask.class, task.getValue());
        relight.onRun();
        relight.onCompletion(server);

        // 可观察行为：null 回执走 generateChunkCallback 分支，强制重发，并回报成功
        // Observable behavior: a null receipt takes the generateChunkCallback branch, forces a resend,
        // and reports success
        verify(level).tryGenerateChunkCallback(3, 5, lit);
        verify(level).resendChunk(3, 5);
        verify(level, never()).completeChunkLightRetry(anyInt(), anyInt(), any(), any());
        assertTrue(finished.get(), "the gate's completion listener must be wired through");
        assertTrue(queue.isEmpty(), "the relight must not touch the population queue");
        assertTrue(retries.isEmpty(), "the relight must not arm a light-retry entry");
        assertTrue(locks.containsKey(Level.chunkHash(2, 4)), "the relight must not release other columns' locks");
    }

    @Test
    void overlappingStructuresWaitForTheSameColumnToFinishRelighting() throws Exception {
        PopulationFixture fixture = new PopulationFixture();
        BaseFullChunk source = fixture.chunk(3, 5);
        when(source.isPopulated()).thenReturn(true);
        BaseFullChunk lit = populated();
        when(lit.getX()).thenReturn(3);
        when(lit.getZ()).thenReturn(5);
        when(source.clone()).thenReturn(lit);
        when(lit.clone()).thenReturn(lit);
        doReturn(true).when(fixture.level).tryGenerateChunkCallback(3, 5, lit);

        assertTrue(fixture.level.tryScheduleStructureRelight(3, 5, source));
        assertFalse(fixture.level.tryScheduleStructureRelight(3, 5, source));
        assertEquals(1, fixture.tasks.size());

        AsyncTask relight = fixture.tasks.get(0);
        relight.onRun();
        relight.onCompletion(fixture.server);
        verify(fixture.level).tryGenerateChunkCallback(3, 5, lit);
        assertTrue(fixture.level.tryScheduleStructureRelight(3, 5, lit));
    }

    @Test
    void adjacentRelightsWaitForTheSourceTheyWouldInvalidate() throws Exception {
        PopulationFixture fixture = new PopulationFixture();
        BaseFullChunk center = fixture.chunk(3, 5);
        BaseFullChunk diagonal = fixture.chunk(4, 6);
        BaseFullChunk distant = fixture.chunk(1, 5);
        for (BaseFullChunk chunk : List.of(center, diagonal, distant)) {
            when(chunk.isPopulated()).thenReturn(true);
        }
        BaseFullChunk lit = populated();
        when(lit.getX()).thenReturn(3);
        when(lit.getZ()).thenReturn(5);
        when(center.clone()).thenReturn(lit);
        when(lit.clone()).thenReturn(lit);
        doReturn(true).when(fixture.level).tryGenerateChunkCallback(3, 5, lit);

        assertTrue(fixture.level.tryScheduleStructureRelight(3, 5, center));
        assertFalse(fixture.level.tryScheduleStructureRelight(4, 6, diagonal));
        assertTrue(fixture.level.tryScheduleStructureRelight(1, 5, distant));
        AsyncTask task = fixture.tasks.get(0);
        task.onRun();
        task.onCompletion(fixture.server);
        assertTrue(fixture.level.tryScheduleStructureRelight(4, 6, diagonal));
    }

    @Test
    void structureRelightWaitsForWritesToADiagonalLightSource() throws Exception {
        PopulationFixture fixture = new PopulationFixture();
        BaseFullChunk center = fixture.restoreStructureLight();
        assertFalse(fixture.level.populateChunk(5, 7));
        assertFalse(fixture.level.isChunkPopulationBusy(3, 5));
        assertTrue(fixture.level.isChunkPopulationBusy(4, 6));

        assertFalse(fixture.level.tryScheduleStructureRelight(3, 5, center));
        fixture.level.resumeStructureLights();
        assertEquals(1, fixture.tasks.size(), "only the population task should run");

        fixture.level.abandonChunkPopulation(5, 7);
        fixture.level.resumeStructureLights();
        assertEquals(2, fixture.tasks.size());
        assertInstanceOf(LightPopulationTask.class, fixture.tasks.get(1));
    }

    @Test
    void onlyActiveNeighbourLightRecoveryBlocksAStructureSnapshot() throws Exception {
        PopulationFixture fixture = new PopulationFixture();
        BaseFullChunk center = fixture.restoreStructureLight();
        fixture.startLightRecovery(4, 6);
        fixture.level.releaseChunkPopulationLocks(4, 6);
        assertFalse(fixture.level.tryScheduleStructureRelight(3, 5, center));
        fixture.level.pauseChunkLightRetry(4, 6);
        assertTrue(fixture.level.tryScheduleStructureRelight(3, 5, center));
    }

    @Test
    void relightRechecksNeighbourOwnershipBeforeMounting() throws Exception {
        PopulationFixture fixture = new PopulationFixture();
        BaseFullChunk source = fixture.restoreStructureLight();
        fixture.level.resumeStructureLights();
        AsyncTask task = fixture.tasks.get(0);
        task.onRun();

        assertFalse(fixture.level.populateChunk(5, 7));
        task.onCompletion(fixture.server);
        assertSame(source, fixture.chunk(3, 5));
        verify(fixture.level, never()).resendChunk(3, 5);
        ArgumentCaptor<Runnable> retry = ArgumentCaptor.forClass(Runnable.class);
        verify(fixture.scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), retry.capture(), eq(20));

        fixture.level.abandonChunkPopulation(5, 7);
        retry.getValue().run();
        AsyncTask resumed = fixture.tasks.get(2);
        resumed.onRun();
        resumed.onCompletion(fixture.server);
        assertFalse(fixture.chunk(3, 5).isStructureLightPending());
        verify(fixture.level).resendChunk(3, 5);
    }

    @Test
    void busyNeighbourAtRetryHandsThePendingRelightBackToItsOwner() throws Exception {
        PopulationFixture fixture = new PopulationFixture();
        BaseFullChunk source = fixture.restoreStructureLight();
        fixture.level.resumeStructureLights();
        AsyncTask first = fixture.tasks.get(0);
        first.onRun();
        source.setBlock(1, 64, 8, BlockID.STONE);
        first.onCompletion(fixture.server);
        ArgumentCaptor<Runnable> retry = ArgumentCaptor.forClass(Runnable.class);
        verify(fixture.scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), retry.capture(), eq(20));

        assertFalse(fixture.level.populateChunk(5, 5));
        retry.getValue().run();
        assertEquals(2, fixture.tasks.size(), "avoid cloning a neighbour while it is being written");
        assertTrue(source.isStructureLightPending());
        fixture.level.abandonChunkPopulation(5, 5);
        doReturn(200L).when(fixture.level).getCurrentTick();
        fixture.level.resumeStructureLights();
        assertEquals(3, fixture.tasks.size());
        AsyncTask resumed = fixture.tasks.get(2);
        resumed.onRun();
        resumed.onCompletion(fixture.server);
        assertFalse(fixture.chunk(3, 5).isStructureLightPending());
        verify(fixture.level).resendChunk(3, 5);
    }

    @Test
    void restoredRelightRetriesAfterRepeatedEditsWithoutAnotherReload() throws Exception {
        PopulationFixture fixture = new PopulationFixture();
        BaseFullChunk source = fixture.restoreStructureLight();
        List<Runnable> delayed = new ArrayList<>();
        doAnswer(call -> {
            delayed.add(call.getArgument(1));
            return null;
        }).when(fixture.scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), any(Runnable.class), eq(20));
        fixture.level.resumeStructureLights();
        for (int attempt = 0; attempt < 3; attempt++) {
            AsyncTask task = fixture.tasks.get(attempt);
            task.onRun();
            source.setBlock(attempt, 64, 8, BlockID.STONE);
            task.onCompletion(fixture.server);
            if (attempt < 2) delayed.get(attempt).run();
        }

        assertTrue(source.isStructureLightPending());
        assertFalse(source.takeStructureResumeRequest());
        verify(fixture.server.getLogger(), never()).error(contains("Light population gave up"));
        verify(fixture.level, never()).tryGenerateChunkCallback(anyInt(), anyInt(), any());
        fixture.level.resumeStructureLights();
        assertEquals(3, fixture.tasks.size(), "terminal failures must back off");
        doReturn(200L).when(fixture.level).getCurrentTick();
        fixture.level.resumeStructureLights();
        fixture.level.resumeStructureLights();
        assertEquals(4, fixture.tasks.size(), "a still-loaded column needs exactly one new attempt");

        AsyncTask retry = fixture.tasks.get(3);
        retry.onRun();
        retry.onCompletion(fixture.server);
        assertFalse(fixture.chunk(3, 5).isStructureLightPending());
        verify(fixture.level).resendChunk(3, 5);
        doReturn(600L).when(fixture.level).getCurrentTick();
        fixture.level.resumeStructureLights();
        assertEquals(4, fixture.tasks.size());
    }

    @Test
    void failedRestoredRelightDoesNotLoadAnUnloadedColumnOnRetry() throws Exception {
        PopulationFixture fixture = new PopulationFixture();
        BaseFullChunk source = fixture.restoreStructureLight();
        doReturn(false).when(fixture.level).tryGenerateChunkCallback(eq(3), eq(5), any());
        fixture.level.resumeStructureLights();
        AsyncTask task = fixture.tasks.get(0);
        task.onRun();
        task.onCompletion(fixture.server);
        assertTrue(source.isStructureLightPending());

        fixture.chunks.clear();
        clearInvocations(fixture.level);
        doReturn(200L).when(fixture.level).getCurrentTick();
        fixture.level.resumeStructureLights();
        assertEquals(1, fixture.tasks.size());
        verify(fixture.level, never()).getChunk(anyInt(), anyInt(), anyBoolean());
        verify(fixture.level, never()).resendChunk(anyInt(), anyInt());
    }

    @Test
    void rejectedStructureRelightLeavesTheColumnAvailable() throws Exception {
        PopulationFixture fixture = new PopulationFixture();
        BaseFullChunk chunk = fixture.chunk(3, 5);
        when(chunk.isPopulated()).thenReturn(true);
        doThrow(new IllegalStateException("rejected")).doReturn(null)
                .when(fixture.scheduler).scheduleAsyncTask(any(Plugin.class), any(AsyncTask.class));

        assertFalse(fixture.level.tryScheduleStructureRelight(3, 5, chunk));
        assertTrue(fixture.level.tryScheduleStructureRelight(3, 5, chunk));
    }

    @Test
    void structureRelightWithoutAServerFailsClosed() throws Exception {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        field(level, "chunkPopulationQueue", new Long2ObjectOpenHashMap<Boolean>());
        field(level, "chunkLightRetries", new Long2ObjectOpenHashMap<Object>());
        field(level, "chunkPopulationLock", new Long2LongOpenHashMap());

        assertFalse(level.tryScheduleStructureRelight(3, 5, populated()));
    }

    private static final class PopulationFixture {
        final Level level = mock(Level.class, CALLS_REAL_METHODS);
        final Server server = mock(Server.class);
        final ServerScheduler scheduler = mock(ServerScheduler.class);
        final LevelProvider provider = mock(LevelProvider.class);
        final Map<Long, BaseFullChunk> chunks = new HashMap<>();
        final List<AsyncTask> tasks = new ArrayList<>();

        PopulationFixture() throws Exception {
            when(server.getScheduler()).thenReturn(scheduler);
            when(server.getLogger()).thenReturn(mock(MainLogger.class));
            when(server.getLevel(level.getId())).thenReturn(level);
            when(server.getPluginManager()).thenReturn(mock(cn.nukkit.plugin.PluginManager.class));
            field(level, "server", server);
            field(level, "provider", provider);
            field(level, "providerLock", new ReentrantReadWriteLock());
            field(level, "chunkPopulationQueue", new Long2ObjectOpenHashMap<Boolean>());
            field(level, "chunkPopulationLock", new Long2LongOpenHashMap());
            field(level, "chunkGenerationQueue", new Long2ObjectOpenHashMap<Boolean>());
            field(level, "chunkPopulationQueueSize", 8);
            doReturn(1L).when(level).getSeed();
            doReturn(new ChunkLoader[0]).when(level).getChunkLoaders(anyInt(), anyInt());
            doAnswer(call -> chunk(call.getArgument(0), call.getArgument(1)))
                    .when(level).getChunk(anyInt(), anyInt(), anyBoolean());
            doAnswer(call -> chunks.get(Level.chunkHash(call.getArgument(0), call.getArgument(1))))
                    .when(level).getChunkIfLoaded(anyInt(), anyInt());
            doAnswer(call -> {
                chunks.put(Level.chunkHash(call.getArgument(0), call.getArgument(1)), call.getArgument(2));
                return null;
            }).when(level).mountChunk(anyInt(), anyInt(), any(BaseFullChunk.class), anyBoolean(), anyBoolean());
            when(scheduler.scheduleAsyncTask(any(Plugin.class), any(AsyncTask.class))).thenAnswer(call -> {
                tasks.add(call.getArgument(1));
                return null;
            });
        }

        BaseFullChunk restoreStructureLight() {
            var saved = ChunkLifecycleFixture.chunk();
            saved.setLightPopulated();
            saved.setStructureLightPending(true);
            var loaded = ChunkLifecycleFixture.chunk();
            loaded.setLightPopulated();
            loaded.loadStructureState(saved.saveStructureState());
            chunks.put(loaded.getIndex(), loaded);
            when(server.isPrimaryThread()).thenReturn(true);
            when(provider.getLoadedChunk(loaded.getIndex())).thenReturn(loaded);
            doCallRealMethod().when(level).getChunk(3, 5, false);
            doNothing().when(level).resendChunk(3, 5);
            assertSame(loaded, level.getChunk(3, 5, false));
            return loaded;
        }

        BaseFullChunk chunk(int x, int z) {
            return chunks.computeIfAbsent(Level.chunkHash(x, z), hash -> {
                BaseFullChunk chunk = mock(BaseFullChunk.class);
                when(chunk.getX()).thenReturn(x);
                when(chunk.getZ()).thenReturn(z);
                return chunk;
            });
        }

        LightPopulationTask startLightRecovery(int x, int z) {
            level.populateChunk(x, z);
            BaseFullChunk source = chunk(x, z);
            when(source.isPopulated()).thenReturn(true);
            BaseFullChunk lit = mock(BaseFullChunk.class);
            when(lit.getX()).thenReturn(x);
            when(lit.getZ()).thenReturn(z);
            when(lit.isPopulated()).thenReturn(true);
            when(lit.isLightPopulated()).thenReturn(true);
            when(lit.getProvider()).thenReturn(provider);
            when(source.clone()).thenReturn(lit);
            when(lit.clone()).thenReturn(lit);
            level.scheduleChunkLightRetry(x, z, source);
            return (LightPopulationTask) tasks.get(tasks.size() - 1);
        }
    }
}
