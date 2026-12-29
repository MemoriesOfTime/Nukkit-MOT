package cn.nukkit.level;

import cn.nukkit.Server;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.task.LightPopulationTask;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.AsyncTask;
import cn.nukkit.scheduler.ServerScheduler;
import cn.nukkit.utils.MainLogger;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 光照失败收敛并重试,成功后挂载副本。
 * <p>
 * Light failures are contained and retried; success mounts the copy.
 */
class LightPopulationTaskTest {

    private final Server server = mock(Server.class);
    private final ServerScheduler scheduler = mock(ServerScheduler.class);
    private final Level level = mock(Level.class);
    private final Object populationReceipt = new Object();

    private BaseFullChunk source;
    private BaseFullChunk live;

    private void setUp() {
        when(server.getScheduler()).thenReturn(scheduler);
        when(server.getLogger()).thenReturn(mock(MainLogger.class));
        when(level.getId()).thenReturn(7);
        when(server.getLevel(7)).thenReturn(level);
        when(level.tryGenerateChunkCallback(eq(3), eq(5), any())).thenReturn(true);
        when(level.isChunkLightRetryCurrent(3, 5, populationReceipt)).thenReturn(true);

        source = mock(BaseFullChunk.class);
        when(source.getX()).thenReturn(3);
        when(source.getZ()).thenReturn(5);
        live = source;
        when(live.isPopulated()).thenReturn(true);
        when(level.getChunkIfLoaded(3, 5)).thenReturn(live);
        when(level.completeChunkLightRetry(eq(3), eq(5), any(), same(populationReceipt))).thenReturn(true);
        // runGenerationCallbacks 是并行 tick 的派发器；mock 下须内联执行，否则完成回调永不到达
        // runGenerationCallbacks is the parallel-tick dispatcher; the mock must run it inline
        doAnswer(call -> {
            ((Runnable) call.getArgument(0)).run();
            return null;
        }).when(level).runGenerationCallbacks(any());
    }

    @Test
    void failedLightPhaseIsContainedAndRetriedAfterADelay() {
        setUp();
        BaseFullChunk copy = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        doThrow(new IllegalStateException("light boom")).when(copy).populateSkyLight();

        LightPopulationTask task = new LightPopulationTask(level, source);
        assertDoesNotThrow(task::onRun, "a failing light task must not escape its runner");
        task.onCompletion(server);

        verify(level, never()).tryGenerateChunkCallback(anyInt(), anyInt(), any());
        ArgumentCaptor<Runnable> retry = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), retry.capture(), eq(20));

        retry.getValue().run();
        ArgumentCaptor<AsyncTask> retried = ArgumentCaptor.forClass(AsyncTask.class);
        verify(scheduler).scheduleAsyncTask(eq(InternalPlugin.INSTANCE), retried.capture());
        assertInstanceOf(LightPopulationTask.class, retried.getValue());
    }

    @Test
    void successfulLightPhaseMountsTheLitCopy() {
        setUp();
        BaseFullChunk copy = mock(BaseFullChunk.class);
        BaseFullChunk lit = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        when(copy.clone()).thenReturn(lit);
        when(lit.clone()).thenReturn(lit);
        when(lit.getX()).thenReturn(3);
        when(lit.getZ()).thenReturn(5);

        LightPopulationTask task = new LightPopulationTask(level, source);
        task.onRun();
        task.onCompletion(server);

        verify(level).tryGenerateChunkCallback(eq(3), eq(5), same(lit));
        verify(scheduler, never()).scheduleDelayedTask(any(), any(), anyInt());
    }

    @Test
    void populationRetryAnnouncesTheColumnOnSuccess() {
        setUp();
        BaseFullChunk copy = mock(BaseFullChunk.class);
        BaseFullChunk lit = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        when(copy.clone()).thenReturn(lit);
        when(lit.clone()).thenReturn(lit);
        when(lit.getX()).thenReturn(3);
        when(lit.getZ()).thenReturn(5);

        LightPopulationTask task = new LightPopulationTask(level, source, populationReceipt);
        task.onRun();
        task.onCompletion(server);

        verify(level).completeChunkLightRetry(3, 5, lit, populationReceipt);
    }

    @Test
    void lightRetriesStopAfterTheAttemptCap() {
        setUp();
        BaseFullChunk copy = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        when(live.clone()).thenReturn(copy);
        doThrow(new IllegalStateException("light boom")).when(copy).populateSkyLight();

        LightPopulationTask first = new LightPopulationTask(level, source);
        first.onRun();
        first.onCompletion(server);

        ArgumentCaptor<Runnable> retry = ArgumentCaptor.forClass(Runnable.class);
        ArgumentCaptor<AsyncTask> retried = ArgumentCaptor.forClass(AsyncTask.class);
        verify(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), retry.capture(), eq(20));
        retry.getValue().run();
        verify(scheduler).scheduleAsyncTask(eq(InternalPlugin.INSTANCE), retried.capture());
        LightPopulationTask second = (LightPopulationTask) retried.getValue();
        second.onRun();
        second.onCompletion(server);

        verify(scheduler, times(2)).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), retry.capture(), eq(20));
        retry.getValue().run();
        verify(scheduler, times(2)).scheduleAsyncTask(eq(InternalPlugin.INSTANCE), retried.capture());
        LightPopulationTask third = (LightPopulationTask) retried.getValue();
        third.onRun();
        third.onCompletion(server);

        verify(scheduler, times(2)).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), any(Runnable.class), eq(20));
        verify(level, never()).tryGenerateChunkCallback(anyInt(), anyInt(), any());
        verify(level, never()).abandonChunkPopulation(anyInt(), anyInt());
        verify(level, never()).releaseChunkPopulationLocks(anyInt(), anyInt());
        verify(server.getLogger()).error("Light population gave up for chunk 3, 5");
    }

    @Test
    void exhaustedPopulationRetryKeepsTheEntryAndBacksOff() {
        setUp();
        BaseFullChunk copy = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        when(live.clone()).thenReturn(copy);
        doThrow(new IllegalStateException("light boom")).when(copy).populateSkyLight();

        LightPopulationTask first = new LightPopulationTask(level, source, populationReceipt);
        first.onRun();
        first.onCompletion(server);

        ArgumentCaptor<Runnable> delay = ArgumentCaptor.forClass(Runnable.class);
        ArgumentCaptor<AsyncTask> retried = ArgumentCaptor.forClass(AsyncTask.class);
        verify(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), delay.capture(), eq(20));
        delay.getValue().run();
        verify(scheduler).scheduleAsyncTask(eq(InternalPlugin.INSTANCE), retried.capture());
        LightPopulationTask second = (LightPopulationTask) retried.getValue();
        second.onRun();
        second.onCompletion(server);

        verify(scheduler, times(2)).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), delay.capture(), eq(20));
        delay.getValue().run();
        verify(scheduler, times(2)).scheduleAsyncTask(eq(InternalPlugin.INSTANCE), retried.capture());
        LightPopulationTask third = (LightPopulationTask) retried.getValue();
        third.onRun();
        third.onCompletion(server);

        verify(level, never()).abandonChunkPopulation(anyInt(), anyInt());
        verify(level).releaseChunkPopulationLocks(3, 5);
        verify(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), delay.capture(), eq(200));

        delay.getValue().run();
        verify(level).scheduleChunkLightRetry(3, 5, live, false);
    }

    /**
     * 结构写入后的重照没有回执：旧的 lightPopulated 闩锁不得让它变成空操作。
     * <p>
     * A structure write's relight has no receipt: the stale {@code lightPopulated} latch must not turn
     * it into a no-op.
     */
    @Test
    void nullReceiptRelightIsNotShortCircuitedByTheStaleLitFlag() {
        setUp();
        BaseFullChunk copy = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        doThrow(new IllegalStateException("light boom")).when(copy).populateSkyLight();
        when(live.isLightPopulated()).thenReturn(true);

        LightPopulationTask task = new LightPopulationTask(level, source, null, true);
        task.onRun();
        task.onCompletion(server);

        ArgumentCaptor<Runnable> retry = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), retry.capture(), eq(20));
        retry.getValue().run();

        ArgumentCaptor<AsyncTask> retried = ArgumentCaptor.forClass(AsyncTask.class);
        verify(scheduler).scheduleAsyncTask(eq(InternalPlugin.INSTANCE), retried.capture());
        assertInstanceOf(LightPopulationTask.class, retried.getValue());
        verify(level, never()).completeChunkLightRetry(anyInt(), anyInt(), any(), any());
    }

    /**
     * 回执任务看到旧闩锁时可以放行：completeChunkLightRetry 负责挂载与释放锁。
     * <p>
     * A receipt task may be admitted on the latch: {@code completeChunkLightRetry} mounts and releases.
     */
    @Test
    void receiptRelightCompletesWithoutResubmittingWhenAlreadyLit() {
        setUp();
        BaseFullChunk copy = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        doThrow(new IllegalStateException("light boom")).when(copy).populateSkyLight();
        when(live.isLightPopulated()).thenReturn(true);

        LightPopulationTask task = new LightPopulationTask(level, source, populationReceipt);
        task.onRun();
        task.onCompletion(server);

        ArgumentCaptor<Runnable> retry = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), retry.capture(), eq(20));
        retry.getValue().run();

        verify(level).completeChunkLightRetry(3, 5, live, populationReceipt);
        verify(scheduler, never()).scheduleAsyncTask(any(), any(AsyncTask.class));
    }

    @Test
    void structureRelightRemovesOldLightAndRebuildsFromRemainingSources() {
        setUp();
        BaseFullChunk chunk = ChunkLifecycleFixture.chunk();
        chunk.setBlock(8, 64, 8, BlockID.GLOWSTONE);
        chunk.populateBlockLight();
        chunk.setLightPopulated();
        chunk.setBlockAtLayer(8, 64, 8, 0, BlockID.AIR, 0);
        chunk.setBlock(8, 96, 8, BlockID.GLOWSTONE);
        chunk.setStructureLightPending(true);

        LightPopulationTask task = new LightPopulationTask(level, chunk, null, true);
        task.onRun();

        assertEquals(15, chunk.getBlockLight(8, 64, 8), "the live chunk must stay untouched");
        assertTrue(chunk.isStructureLightPending());
        assertFalse(task.chunk.isStructureLightPending());
        assertEquals(0, task.chunk.getBlockLight(8, 64, 8));
        assertEquals(0, task.chunk.getBlockLight(9, 64, 8));
        assertEquals(0, task.chunk.getBlockLight(15, 64, 8));
        assertEquals(14, task.chunk.getBlockLight(9, 96, 8));
    }

    @Test
    void concurrentStructureRelightsFollowNewAndRemovedNeighbourEmitters() {
        setUp();
        BaseFullChunk east = ChunkLifecycleFixture.chunk();
        BaseFullChunk west = ChunkLifecycleFixture.chunk();
        west.setPosition(2, 5);
        when(east.getProvider().getLoadedChunk(2, 5)).thenReturn(west);
        when(west.getProvider().getLoadedChunk(3, 5)).thenReturn(east);
        west.setBlock(15, 64, 8, BlockID.GLOWSTONE);

        LightPopulationTask left = new LightPopulationTask(level, west, null, true);
        LightPopulationTask right = new LightPopulationTask(level, east, null, true);
        right.onRun();
        left.onRun();
        assertEquals(15, left.chunk.getBlockLight(15, 64, 8));
        assertEquals(14, right.chunk.getBlockLight(0, 64, 8));

        west.populateBlockLight();
        east.setBlockLight(0, 64, 8, 14);
        east.populateBlockLight();
        west.setBlockAtLayer(15, 64, 8, 0, BlockID.AIR, 0);
        LightPopulationTask removed = new LightPopulationTask(level, east, null, true);
        removed.onRun();
        assertEquals(0, removed.chunk.getBlockLight(0, 64, 8));
        assertEquals(0, removed.chunk.getBlockLight(0, 65, 8));
    }

    @Test
    void relightRetriesWhenANeighbourEmitterDisappearsBeforeTheWorkerStarts() {
        setUp();
        BaseFullChunk east = ChunkLifecycleFixture.chunk();
        BaseFullChunk west = ChunkLifecycleFixture.chunk();
        west.setPosition(2, 5);
        west.setBlock(15, 64, 8, BlockID.GLOWSTONE);
        east.setStructureLightPending(true);
        when(level.getChunkIfLoaded(3, 5)).thenReturn(east);
        when(east.getProvider().getLoadedChunk(2, 5)).thenReturn(west);
        List<Boolean> results = new ArrayList<>();
        LightPopulationTask initial = new LightPopulationTask(level, east, null, true, results::add);
        west.setBlockAtLayer(15, 64, 8, 0, BlockID.AIR, 0);
        west.setChanged(false);
        initial.onRun();
        initial.onCompletion(server);

        verify(level, never()).tryGenerateChunkCallback(anyInt(), anyInt(), any());
        verify(level, never()).resendChunk(anyInt(), anyInt());
        assertTrue(results.isEmpty());
        ArgumentCaptor<Runnable> retry = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), retry.capture(), eq(20));
        retry.getValue().run();
        ArgumentCaptor<AsyncTask> submitted = ArgumentCaptor.forClass(AsyncTask.class);
        verify(scheduler).scheduleAsyncTask(eq(InternalPlugin.INSTANCE), submitted.capture());
        AsyncTask fresh = submitted.getValue();
        fresh.onRun();
        fresh.onCompletion(server);

        ArgumentCaptor<BaseFullChunk> mounted = ArgumentCaptor.forClass(BaseFullChunk.class);
        verify(level).tryGenerateChunkCallback(eq(3), eq(5), mounted.capture());
        assertEquals(0, mounted.getValue().getBlockLight(0, 64, 8));
        assertFalse(mounted.getValue().isStructureLightPending());
        verify(level).resendChunk(3, 5);
        assertEquals(List.of(true), results);
    }

    @Test
    void relightRechecksMissingAndReplacedNeighboursAfterTheWorkerFinishes() {
        setUp();
        BaseFullChunk center = ChunkLifecycleFixture.chunk();
        when(level.getChunkIfLoaded(3, 5)).thenReturn(center);
        var provider = center.getProvider();
        BaseFullChunk first = ChunkLifecycleFixture.chunk();
        BaseFullChunk second = ChunkLifecycleFixture.chunk();
        first.setPosition(4, 6);
        second.setPosition(4, 6);
        first.setBlock(0, -37, 0, BlockID.GLOWSTONE);
        second.setBlock(0, -37, 0, BlockID.STONE);
        assertEquals(first.getModificationVersion(), second.getModificationVersion());

        for (BaseFullChunk neighbour : new BaseFullChunk[]{first, second, null}) {
            LightPopulationTask task = new LightPopulationTask(level, center, null, true);
            task.onRun();
            when(provider.getLoadedChunk(4, 6)).thenReturn(neighbour);
            task.onCompletion(server);
        }

        verify(level, never()).tryGenerateChunkCallback(anyInt(), anyInt(), any());
        verify(scheduler, times(3)).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), any(Runnable.class), eq(20));
    }

    @Test
    void relightIgnoresPartialTerrainUntilItsNeighbourIsGenerated() {
        setUp();
        BaseFullChunk center = ChunkLifecycleFixture.chunk();
        BaseFullChunk west = ChunkLifecycleFixture.chunk();
        west.setPosition(2, 5);
        west.setGenerated(false);
        west.setBlock(15, 64, 8, BlockID.GLOWSTONE);
        assertFalse(west.isGenerated());
        when(level.getChunkIfLoaded(3, 5)).thenReturn(center);
        when(center.getProvider().getLoadedChunk(2, 5)).thenReturn(west);

        LightPopulationTask task = new LightPopulationTask(level, center, null, true);
        task.onRun();
        assertEquals(0, task.chunk.getBlockLight(0, 64, 8));
        west.setGenerated();
        task.onCompletion(server);

        verify(level, never()).tryGenerateChunkCallback(anyInt(), anyInt(), any());
        verify(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), any(Runnable.class), eq(20));
    }

    @Test
    void structureRelightReadsBulbStateAcrossTheChunkBoundary() {
        setUp();
        BaseFullChunk east = ChunkLifecycleFixture.chunk();
        BaseFullChunk west = ChunkLifecycleFixture.chunk();
        west.setPosition(2, 5);
        when(east.getProvider().getLoadedChunk(2, 5)).thenReturn(west);
        west.setBlock(15, -37, 8, BlockID.WAXED_COPPER_BULB, 1);
        LightPopulationTask task = new LightPopulationTask(level, east, null, true);
        task.onRun();
        assertEquals(14, task.chunk.getBlockLight(0, -37, 8));

        west.setBlock(15, -37, 8, BlockID.WAXED_COPPER_BULB, 2);
        LightPopulationTask dark = new LightPopulationTask(level, east, null, true);
        dark.onRun();
        assertEquals(0, dark.chunk.getBlockLight(0, -37, 8));
    }

    @Test
    void unloadedStructureSourceIsRetriedBeforeReadingItsHeightRange() {
        setUp();
        var provider = ChunkLifecycleFixture.provider();
        when(source.getProvider()).thenReturn(provider);
        BaseFullChunk detached = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(detached);
        LightPopulationTask task = new LightPopulationTask(level, source, null, true);
        task.onRun();
        task.onCompletion(server);
        verify(detached, never()).recalculateHeightMap();
        verify(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), any(Runnable.class), eq(20));
        verify(level, never()).tryGenerateChunkCallback(anyInt(), anyInt(), any());
    }

    @Test
    void structureRelightUsesDiagonalSourcesAtNegativeY() {
        setUp();
        BaseFullChunk center = ChunkLifecycleFixture.chunk();
        BaseFullChunk diagonal = ChunkLifecycleFixture.chunk();
        diagonal.setBlock(15, -63, 15, BlockID.GLOWSTONE);
        BaseFullChunk west = ChunkLifecycleFixture.chunk();
        when(center.getProvider().getLoadedChunk(2, 4)).thenReturn(diagonal);
        when(center.getProvider().getLoadedChunk(2, 5)).thenReturn(west);
        LightPopulationTask task = new LightPopulationTask(level, center, null, true);
        task.onRun();
        assertEquals(13, task.chunk.getBlockLight(0, -63, 0));
        assertEquals(12, task.chunk.getBlockLight(0, -64, 0));
    }

    @Test
    void structureRelightKeepsIncomingLightButStopsItAtAnOpaqueBlock() {
        setUp();
        BaseFullChunk chunk = ChunkLifecycleFixture.chunk();
        BaseFullChunk west = ChunkLifecycleFixture.chunk();
        west.setBlock(15, -16, 8, BlockID.GLOWSTONE);
        west.populateBlockLight();
        when(chunk.getProvider().getLoadedChunk(2, 5)).thenReturn(west);
        chunk.setBlockLight(0, -16, 8, 15);
        chunk.setBlock(0, -15, 8, BlockID.STONE);

        LightPopulationTask task = new LightPopulationTask(level, chunk, null, true);
        task.onRun();

        assertEquals(14, task.chunk.getBlockLight(0, -16, 8));
        assertEquals(13, task.chunk.getBlockLight(1, -16, 8));
        assertEquals(0, task.chunk.getBlockLight(0, -15, 8));
    }

    @Test
    void structureRelightWithNullReceiptResendsTheChunk() {
        setUp();
        BaseFullChunk copy = mock(BaseFullChunk.class);
        BaseFullChunk lit = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        when(copy.clone()).thenReturn(lit);
        when(lit.clone()).thenReturn(lit);
        when(lit.getX()).thenReturn(3);
        when(lit.getZ()).thenReturn(5);
        when(lit.isLightPopulated()).thenReturn(true);

        LightPopulationTask task = new LightPopulationTask(level, source, null, true);
        task.onRun();
        task.onCompletion(server);

        verify(level).tryGenerateChunkCallback(3, 5, lit);
        verify(level).resendChunk(3, 5);
    }

    @Test
    void receiptRelightWithResendResendsAfterCompletion() {
        setUp();
        BaseFullChunk copy = mock(BaseFullChunk.class);
        BaseFullChunk lit = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        when(copy.clone()).thenReturn(lit);
        when(lit.clone()).thenReturn(lit);
        when(lit.getX()).thenReturn(3);
        when(lit.getZ()).thenReturn(5);

        LightPopulationTask task = new LightPopulationTask(level, source, populationReceipt, true);
        task.onRun();
        task.onCompletion(server);

        verify(level).completeChunkLightRetry(3, 5, lit, populationReceipt);
        verify(level).resendChunk(3, 5);
    }

    @Test
    void chunkMissingOnRetryPausesTheRetry() {
        setUp();
        BaseFullChunk copy = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        doThrow(new IllegalStateException("light boom")).when(copy).populateSkyLight();
        when(level.getChunkIfLoaded(3, 5)).thenReturn(null);

        LightPopulationTask task = new LightPopulationTask(level, source, populationReceipt);
        task.onRun();
        task.onCompletion(server);

        ArgumentCaptor<Runnable> retry = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), retry.capture(), eq(20));
        retry.getValue().run();

        verify(scheduler, never()).scheduleAsyncTask(any(), any(AsyncTask.class));
        verify(level).pauseChunkLightRetry(3, 5, populationReceipt);
        verify(level, never()).abandonChunkPopulation(anyInt(), anyInt());
    }

    @Test
    void unmountableLitCopyPausesTheRetry() {
        setUp();
        BaseFullChunk copy = mock(BaseFullChunk.class);
        BaseFullChunk lit = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        when(copy.clone()).thenReturn(lit);
        when(lit.clone()).thenReturn(null);
        when(lit.getX()).thenReturn(3);
        when(lit.getZ()).thenReturn(5);

        LightPopulationTask task = new LightPopulationTask(level, source, populationReceipt);
        task.onRun();
        task.onCompletion(server);

        verify(level, never()).tryGenerateChunkCallback(anyInt(), anyInt(), any());
        verify(level).pauseChunkLightRetry(3, 5, populationReceipt);
        verify(level, never()).abandonChunkPopulation(anyInt(), anyInt());
    }

    @Test
    void retryScheduleFailurePausesTheRetry() {
        setUp();
        BaseFullChunk copy = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        doThrow(new IllegalStateException("light boom")).when(copy).populateSkyLight();
        doThrow(new RuntimeException("rejected")).when(scheduler)
                .scheduleDelayedTask(any(), any(Runnable.class), anyInt());

        LightPopulationTask task = new LightPopulationTask(level, source, populationReceipt);
        task.onRun();
        task.onCompletion(server);

        verify(level).pauseChunkLightRetry(3, 5, populationReceipt);
        verify(level, never()).abandonChunkPopulation(anyInt(), anyInt());
    }

    @Test
    void alreadyLitRecoveryWaitsForNeighbourToReleaseItsLock() {
        setUp();
        BaseFullChunk copy = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        doThrow(new IllegalStateException("light boom")).when(copy).populateSkyLight();
        when(live.isLightPopulated()).thenReturn(true);
        when(level.completeChunkLightRetry(3, 5, live, populationReceipt)).thenReturn(false, true);
        LightPopulationTask task = new LightPopulationTask(level, source, populationReceipt);
        task.onRun();
        task.onCompletion(server);

        ArgumentCaptor<Runnable> delay = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), delay.capture(), eq(20));
        delay.getValue().run();
        verify(scheduler, times(2)).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), delay.capture(), eq(20));
        delay.getValue().run();

        verify(level, times(2)).completeChunkLightRetry(3, 5, live, populationReceipt);
        verify(scheduler, times(2)).scheduleDelayedTask(any(), any(Runnable.class), anyInt());
        verify(scheduler, never()).scheduleAsyncTask(any(), any(AsyncTask.class));
    }

    @Test
    void expiredRecoveryCannotSubmitOrCompleteAnotherTask() {
        setUp();
        BaseFullChunk copy = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        doThrow(new IllegalStateException("light boom")).when(copy).populateSkyLight();
        LightPopulationTask task = new LightPopulationTask(level, source, populationReceipt);
        task.onRun();
        task.onCompletion(server);
        ArgumentCaptor<Runnable> delay = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), delay.capture(), eq(20));
        when(level.isChunkLightRetryCurrent(3, 5, populationReceipt)).thenReturn(false);

        delay.getValue().run();
        task.onCompletion(server);

        verify(scheduler, never()).scheduleAsyncTask(any(), any(AsyncTask.class));
        verify(level, never()).completeChunkLightRetry(anyInt(), anyInt(), any(), any());
        verify(level, never()).pauseChunkLightRetry(anyInt(), anyInt(), any());
        verify(scheduler).scheduleDelayedTask(any(), any(Runnable.class), anyInt());
    }

    /**
     * 结构闸门依赖完成信号：无回执重照在 3 次尝试都失败后必须回报一次失败，不能静默结束。
     * <p>
     * The structure gate relies on the completion signal: a null-receipt relight that exhausts its
     * three attempts must report failure once instead of ending silently.
     */
    @Test
    void failedStructureRelightReportsFailureOnce() {
        setUp();
        BaseFullChunk copy = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        when(live.clone()).thenReturn(copy);
        doThrow(new IllegalStateException("light boom")).when(copy).populateSkyLight();
        List<Boolean> results = new ArrayList<>();

        LightPopulationTask first = new LightPopulationTask(level, source, null, true, results::add);
        first.onRun();
        first.onCompletion(server);

        ArgumentCaptor<Runnable> delay = ArgumentCaptor.forClass(Runnable.class);
        ArgumentCaptor<AsyncTask> retried = ArgumentCaptor.forClass(AsyncTask.class);
        verify(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), delay.capture(), eq(20));
        delay.getValue().run();
        verify(scheduler).scheduleAsyncTask(eq(InternalPlugin.INSTANCE), retried.capture());
        LightPopulationTask second = (LightPopulationTask) retried.getValue();
        second.onRun();
        second.onCompletion(server);

        verify(scheduler, times(2)).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), delay.capture(), eq(20));
        delay.getValue().run();
        verify(scheduler, times(2)).scheduleAsyncTask(eq(InternalPlugin.INSTANCE), retried.capture());
        LightPopulationTask third = (LightPopulationTask) retried.getValue();
        third.onRun();
        third.onCompletion(server);

        assertEquals(List.of(false), results, "the exhausted chain must report failure exactly once");
        verify(server.getLogger()).error("Light population gave up for chunk 3, 5");
    }

    @Test
    void successfulStructureRelightReportsSuccessOnce() {
        setUp();
        BaseFullChunk copy = mock(BaseFullChunk.class);
        BaseFullChunk lit = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        when(copy.clone()).thenReturn(lit);
        when(lit.clone()).thenReturn(lit);
        when(lit.getX()).thenReturn(3);
        when(lit.getZ()).thenReturn(5);
        when(lit.isLightPopulated()).thenReturn(true);
        List<Boolean> results = new ArrayList<>();

        LightPopulationTask task = new LightPopulationTask(level, source, null, true, results::add);
        task.onRun();
        task.onCompletion(server);
        task.onCompletion(server);

        assertEquals(List.of(true), results, "repeated completion must not report success twice");
    }

    /**
     * 挂载副作用抛错也必须回报结果，否则结构闸门会一直等待补光任务。
     * <p>
     * A throwing mount side effect must still report a result, or the structure gate waits forever.
     */
    @Test
    void throwingMountSideEffectStillReportsFailure() {
        setUp();
        BaseFullChunk copy = mock(BaseFullChunk.class);
        BaseFullChunk lit = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        when(copy.clone()).thenReturn(lit);
        when(lit.clone()).thenReturn(lit);
        when(lit.getX()).thenReturn(3);
        when(lit.getZ()).thenReturn(5);
        doThrow(new IllegalStateException("mount boom")).when(level).tryGenerateChunkCallback(3, 5, lit);
        List<Boolean> results = new ArrayList<>();

        LightPopulationTask task = new LightPopulationTask(level, source, null, true, results::add);
        task.onRun();
        assertThrows(IllegalStateException.class, () -> task.onCompletion(server));

        assertEquals(List.of(false), results, "a failed mount must release the gate with a failure");
    }

    /**
     * 回执任务已完成挂载时，即使重发抛错也要回报成功，避免闸门反复重试已释放的回执。
     * <p>
     * Once a receipt task mounted the chunk, a throwing resend still reports success so the gate does
     * not retry an already-released receipt.
     */
    @Test
    void throwingResendAfterReceiptCompletionStillReportsSuccess() {
        setUp();
        BaseFullChunk copy = mock(BaseFullChunk.class);
        BaseFullChunk lit = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        when(copy.clone()).thenReturn(lit);
        when(lit.clone()).thenReturn(lit);
        when(lit.getX()).thenReturn(3);
        when(lit.getZ()).thenReturn(5);
        doThrow(new IllegalStateException("resend boom")).when(level).resendChunk(3, 5);
        List<Boolean> results = new ArrayList<>();

        LightPopulationTask task = new LightPopulationTask(level, source, populationReceipt, true, results::add);
        task.onRun();
        assertThrows(IllegalStateException.class, () -> task.onCompletion(server));

        assertEquals(List.of(true), results, "a completed mount must release the gate even if the resend fails");
    }

    @Test
    void unloadedStructureRelightReportsFailure() {
        setUp();
        BaseFullChunk copy = mock(BaseFullChunk.class);
        when(source.clone()).thenReturn(copy);
        doThrow(new IllegalStateException("light boom")).when(copy).populateSkyLight();
        when(level.getChunkIfLoaded(3, 5)).thenReturn(null);
        List<Boolean> results = new ArrayList<>();

        LightPopulationTask task = new LightPopulationTask(level, source, null, true, results::add);
        task.onRun();
        task.onCompletion(server);

        ArgumentCaptor<Runnable> delay = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), delay.capture(), eq(20));
        delay.getValue().run();

        assertEquals(List.of(false), results, "an unloaded chunk must let the gate retry the relight");
    }
}
