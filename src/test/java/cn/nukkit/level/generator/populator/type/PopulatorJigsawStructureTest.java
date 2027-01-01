package cn.nukkit.level.generator.populator.type;

import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.block.BlockID;
import cn.nukkit.block.BlockWater;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.Generator;
import cn.nukkit.level.generator.Normal;
import cn.nukkit.level.generator.PopChunkManager;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.level.generator.populator.impl.PopulatorAmethystGeode;
import cn.nukkit.level.generator.populator.overworld.PopulatorAncientCity;
import cn.nukkit.level.generator.populator.overworld.PopulatorScatteredStructure;
import cn.nukkit.level.generator.populator.overworld.PopulatorTrialChambers;
import cn.nukkit.level.generator.populator.type.PopulatorJigsawStructure.Start;
import cn.nukkit.level.generator.structure.ScatteredStructurePiece;
import cn.nukkit.level.generator.structure.StructureBoundingBox;
import cn.nukkit.level.generator.task.CallbackableChunkGenerationTask;
import cn.nukkit.level.generator.task.CallbackableScatteredGenerationTask;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.BlockUpdateScheduler;
import cn.nukkit.scheduler.ServerScheduler;
import cn.nukkit.utils.BlockUpdateEntry;
import cn.nukkit.utils.MainLogger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 结构闸门：未通过 population 准入时延迟到主线程写入、写入后按覆盖区块补光重试，以及写入访问器的安全回退。
 * <p>
 * Structure gate: main-thread writes only after population admission, per-covered-chunk relight
 * retries after the write, and the safe accessor fallbacks.
 */
class PopulatorJigsawStructureTest {

    private static final long SEED = 424242L;

    private Level world;
    private LevelProvider provider;
    private ServerScheduler scheduler;
    private MainLogger logger;
    private final List<Runnable> retries = new ArrayList<>();
    private final List<Runnable> relights = new ArrayList<>();
    private final Map<Long, BaseFullChunk> chunks = new HashMap<>();
    /** populateChunk 的准入结果；false 时模拟该列仍在 population/光照任务中。 / populateChunk admission; false keeps the column busy. */
    private boolean admitChunks;

    @BeforeAll
    static void initializeServer() {
        MockServer.init();
    }

    @AfterEach
    void releasePendingStructures() {
        PopulatorJigsawStructure.onLevelClosed(this.world);
    }

    @BeforeEach
    void setUp() {
        MockServer.init();
        this.world = mock(Level.class);
        doCallRealMethod().when(this.world).runGenerationCallbacks(any(Runnable.class));
        this.provider = mock(LevelProvider.class);
        this.scheduler = mock(ServerScheduler.class);
        this.logger = mock(MainLogger.class);
        this.retries.clear();
        this.relights.clear();
        this.chunks.clear();
        this.admitChunks = false;

        when(this.world.getProvider()).thenReturn(this.provider);
        when(this.world.getGenerator()).thenReturn(mock(Generator.class));
        when(this.world.getMinBlockY()).thenReturn(-64);
        when(this.world.getMaxBlockY()).thenReturn(319);
        when(this.world.getSeed()).thenReturn(SEED);
        when(this.world.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        when(this.provider.getLevel()).thenReturn(this.world);
        when(this.provider.getMinBlockY()).thenReturn(-64);
        when(this.provider.getMaxBlockY()).thenReturn(319);
        when(this.provider.getSeed()).thenReturn(SEED);
        doAnswer(call -> this.admitChunks).when(this.world).populateChunk(anyInt(), anyInt());
        doAnswer(call -> this.chunks.get(Level.chunkHash(call.getArgument(0), call.getArgument(1))))
                .when(this.world).getChunkIfLoaded(anyInt(), anyInt());
        doAnswer(call -> chunk(call.getArgument(0), call.getArgument(1)))
                .when(this.world).getChunk(anyInt(), anyInt(), eq(true));
        doAnswer(call -> this.chunks.get(Level.chunkHash(call.getArgument(0), call.getArgument(1))))
                .when(this.provider).getLoadedChunk(anyInt(), anyInt());
        doAnswer(call -> chunk(call.getArgument(0), call.getArgument(1)))
                .when(this.provider).getChunk(anyInt(), anyInt(), eq(true));

        Server server = Server.getInstance();
        when(server.getScheduler()).thenReturn(this.scheduler);
        when(server.getLogger()).thenReturn(this.logger);
        doAnswer(call -> {
            this.retries.add(call.getArgument(1));
            return null;
        }).when(this.scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), any(Runnable.class), eq(5));
        doAnswer(call -> {
            this.relights.add(call.getArgument(1));
            return null;
        }).when(this.scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), any(Runnable.class), eq(20));
    }

    /**
     * 原始触发路径：isPopulated 在高度图/光照之前发布，但 PopulationTask 未完成时该列仍在
     * chunkPopulationQueue 中。闸门必须按 populateChunk 的准入结果等待，而不是只看 isPopulated。
     * <p>
     * The original trigger path: isPopulated is published before height/light work, while the column
     * is still in chunkPopulationQueue. The gate must wait for populateChunk admission, not the flag.
     */
    @Test
    void writeWaitsForPopulationAdmissionEvenWhenTheChunkIsPopulated() {
        GatePopulator gate = new GatePopulator();
        BaseFullChunk center = chunk(0, 0);
        List<Level> writes = new ArrayList<>();

        gate.whenChunksPopulated(new Start(center, 0), bounds(0, 0, 15, 15), writes::add);
        assertEquals(1, this.retries.size());
        assertTrue(PopulatorJigsawStructure.isPending(this.world, 0, 0));
        assertFalse(PopulatorJigsawStructure.isPending(this.world, 1, 0));
        assertEquals(Map.of("GatePopulator", 0L), center.getPendingStructures());

        center.setPopulated();
        this.retries.get(0).run();

        assertTrue(writes.isEmpty(), "a populated chunk with a busy population column must not be written");
        assertEquals(2, this.retries.size(), "a busy column must be re-checked on the main thread");

        this.admitChunks = true;
        this.retries.get(1).run();

        assertEquals(1, writes.size(), "the gate writes once the column is admitted");
        assertSame(this.world, writes.get(0));
        assertFalse(PopulatorJigsawStructure.isPending(this.world, 0, 0));
        assertTrue(center.getPendingStructures().isEmpty());
        assertTrue(center.isStructureLightPending());
        assertEquals(1, this.relights.size(), "a deferred write schedules the relight round");
    }

    @Test
    void editsAfterAdmissionCancelTheEntireWrite() {
        BaseFullChunk center = chunk(0, 0);
        BaseFullChunk east = chunk(1, 0);
        center.setPopulated();
        east.setPopulated();
        this.admitChunks = true;
        when(this.world.populateChunk(-1, 0)).thenReturn(false, true);
        new GatePopulator().whenChunksPopulated(new Start(center, 0), bounds(0, 0, 31, 15), world -> {
            center.setBlock(0, 64, 0, BlockID.STONE);
            east.setBlock(0, 64, 0, BlockID.STONE);
        });
        this.retries.get(0).run();
        east.setBlock(0, 64, 0, BlockID.DIAMOND_BLOCK);
        this.retries.get(1).run();
        assertEquals(BlockID.DIAMOND_BLOCK, east.getBlockId(0, 64, 0));
        assertEquals(BlockID.AIR, center.getBlockId(0, 64, 0));
        assertTrue(center.getPendingStructures().isEmpty());
        assertFalse(center.isStructureLightPending());
        assertTrue(this.relights.isEmpty());
    }

    @Test
    void identicalIdAndDataWritesAreNotPlayerEdits() {
        BaseFullChunk center = chunk(0, 0);
        center.setBlock(3, 64, 8, BlockID.WOOL, 5);
        center.setPopulated();
        center.setBlockId(3, 64, 8, BlockID.WOOL);
        center.setBlockData(3, 64, 8, 5);
        assertFalse(center.isStructureProtected());
        center.setBlockData(3, 64, 8, 6);
        assertTrue(center.isStructureProtected());
    }

    @Test
    void resumedGeodeKeepsTheDecorationRandomState() {
        BaseFullChunk center = chunk(0, 0);
        center.setPopulated();
        for (int z = -1; z <= 1; z++) {
            for (int x = -1; x <= 1; x++) chunk(x, z);
        }
        NukkitRandom random = NukkitRandom.seeded(131);
        random.nextInt();
        long state = random.getSeed();
        new PopulatorAmethystGeode().populate(source(), 0, 0, random, center);
        assertEquals(Map.of("PopulatorAmethystGeode", state), center.getPendingStructures());
        var saved = center.saveStructureState();
        PopulatorJigsawStructure.onLevelClosed(this.world);
        center.loadStructureState(saved);
        assertTrue(center.takeStructureResumeRequest());
        new Normal().resumeStructures(center);
        assertEquals(2, this.retries.size());
        this.admitChunks = true;
        this.retries.get(1).run();
        assertTrue(center.getPendingStructures().isEmpty());
        assertEquals(BlockID.SMOOTH_BASALT, center.getBlockId(6, 0, 0));
        assertEquals(BlockID.CALCITE, center.getBlockId(6, -1, 0));
        assertFalse(center.isStructureProtected());
    }

    @Test
    void overlappingWritesFollowGenerationStepsEvenWhenQueuedInReverse() {
        BaseFullChunk center = chunk(0, 0);
        center.setPopulated();
        this.admitChunks = true;
        Start start = new Start(center, 0);
        StructureBoundingBox area = bounds(0, 0, 15, 15);
        List<String> writes = new ArrayList<>();
        new PopulatorAncientCity().whenChunksPopulated(start, area, world -> writes.add("city"));
        new PopulatorTrialChambers().whenChunksPopulated(start, area, world -> writes.add("trial"));
        new PopulatorAmethystGeode().whenChunksPopulated(start, area, world -> writes.add("geode"));

        this.retries.get(0).run();
        this.retries.get(1).run();
        assertTrue(writes.isEmpty());
        this.retries.get(2).run();
        assertEquals(List.of("geode"), writes);
        this.retries.get(3).run();
        this.retries.get(4).run();
        this.retries.get(5).run();
        assertEquals(List.of("geode", "trial", "city"), writes);
        assertTrue(center.getPendingStructures().isEmpty());
    }

    @Test
    void separateHeightsDoNotWaitForEachOther() {
        BaseFullChunk center = chunk(0, 0);
        center.setPopulated();
        this.admitChunks = true;
        Start start = new Start(center, 0);
        StructureBoundingBox below = bounds(0, 0, 15, 15);
        below.offset(new BlockVector3(0, -40, 0));
        List<String> writes = new ArrayList<>();
        new PopulatorTrialChambers().whenChunksPopulated(start, below, world -> writes.add("trial"));
        new PopulatorAmethystGeode().whenChunksPopulated(start, bounds(0, 0, 15, 15), world -> writes.add("geode"));

        this.retries.get(0).run();
        assertEquals(List.of("trial"), writes);
        this.retries.get(1).run();
        assertEquals(List.of("trial", "geode"), writes);
    }

    @Test
    void lateMineshaftCallbackDoesNotCancelPendingStructure() {
        BaseFullChunk center = chunk(0, 0);
        center.setGenerated();
        center.setPopulated();
        this.admitChunks = true;
        when(this.world.getGenerator().getChunkManager()).thenReturn(new PopChunkManager(SEED, this.world::getDimensionData));
        new GatePopulator().whenChunksPopulated(new Start(center, 0), bounds(0, 0, 15, 15),
                world -> center.setBlock(0, -45, 0, BlockID.DEEPSLATE));

        new CallbackableChunkGenerationTask<>(this.world, center, center,
                column -> column.setBlock(0, 42, 0, BlockID.PLANKS)).onRun();
        this.retries.get(0).run();

        assertEquals(BlockID.PLANKS, center.getBlockId(0, 42, 0));
        assertEquals(BlockID.DEEPSLATE, center.getBlockId(0, -45, 0));
        assertFalse(center.isStructureProtected());
        center.setBlock(0, 64, 0, BlockID.DIAMOND_BLOCK);
        assertTrue(center.isStructureProtected());
    }

    @Test
    void scatteredStructureCallbackDoesNotProtectPopulatedTerrain() {
        BaseFullChunk center = chunk(0, 0);
        center.setGenerated();
        center.setPopulated();
        SimpleChunkManager manager = source();
        when(this.world.getGenerator().getChunkManager()).thenReturn(manager);
        PopulatorScatteredStructure structure = mock(PopulatorScatteredStructure.class);
        ScatteredStructurePiece piece = mock(ScatteredStructurePiece.class);
        doAnswer(call -> {
            center.setBlock(0, 64, 0, BlockID.STONE);
            return null;
        }).when(structure).generateChunkCallback(manager, 0, 0, piece, 0, 0);

        new CallbackableScatteredGenerationTask(this.world, center, structure, piece, manager, 0, 0).onRun();

        assertEquals(BlockID.STONE, center.getBlockId(0, 64, 0));
        assertFalse(center.isStructureProtected());
    }

    @Test
    void scheduledFlowDoesNotProtectUntouchedTerrain() {
        BaseFullChunk center = chunk(0, 0);
        center.setPopulated();
        BlockWater water = mock(BlockWater.class);
        when(water.getId()).thenReturn(BlockID.WATER);
        Vector3 source = new Vector3(0, 65, 0);
        when(this.world.isAreaLoaded(any())).thenReturn(true);
        when(this.world.getBlock(source, 0)).thenReturn(water);
        doAnswer(call -> {
            center.setBlock(0, 64, 0, BlockID.WATER);
            return 1;
        }).when(water).onUpdate(Level.BLOCK_UPDATE_SCHEDULED);
        BlockUpdateScheduler updates = new BlockUpdateScheduler(this.world, 0);
        updates.add(new BlockUpdateEntry(source, water, 1, 0));
        updates.tick(1);

        assertEquals(BlockID.WATER, center.getBlockId(0, 64, 0));
        assertFalse(center.isStructureProtected());
        center.setBlock(0, 64, 0, BlockID.DIAMOND_BLOCK);
        assertTrue(center.isStructureProtected());
    }

    @Test
    void previouslyEditedMarginDoesNotBlockTheTemplate() {
        BaseFullChunk center = chunk(0, 0);
        BaseFullChunk east = chunk(1, 0);
        center.setPopulated();
        east.setPopulated();
        east.setBlock(0, 64, 0, BlockID.DIAMOND_BLOCK);
        this.admitChunks = true;
        new GatePopulator().whenChunksPopulated(new Start(center, 0), bounds(0, 0, 15, 15),
                world -> center.setBlock(0, 64, 0, BlockID.STONE));
        this.retries.get(0).run();
        assertEquals(BlockID.STONE, center.getBlockId(0, 64, 0));
        assertEquals(BlockID.DIAMOND_BLOCK, east.getBlockId(0, 64, 0));
    }

    /**
     * 邻居列仍在 population 时，即使覆盖区块本身已 populated 也不得放行：邻居的 3×3 写入会覆盖
     * 结构边缘。等待集合必须包含包围盒外扩一圈。
     * <p>
     * A busy neighbour keeps the covered chunk waiting even when it is already populated: the
     * neighbour's 3x3 population would overwrite the structure edge, so the wait set includes a
     * one-chunk margin.
     */
    @Test
    void busyNeighbourColumnKeepsThePopulatedCoveredChunkWaiting() {
        GatePopulator gate = new GatePopulator();
        BaseFullChunk center = chunk(0, 0);
        center.setPopulated();
        List<Level> writes = new ArrayList<>();
        when(this.world.populateChunk(anyInt(), anyInt())).thenReturn(true);
        when(this.world.populateChunk(-1, 0)).thenReturn(false);

        gate.whenChunksPopulated(new Start(center, 0), bounds(0, 0, 15, 15), writes::add);
        this.retries.get(0).run();

        assertTrue(writes.isEmpty(), "a busy neighbour's 3x3 population must keep the covered chunk waiting");
        assertEquals(2, this.retries.size(), "the gate must re-check after the neighbour finishes");
    }

    /**
     * 写入必须按等待集合的 chunk 监视器串行化：包围盒区块被 population 持锁时写入应阻塞到释放。
     * <p>
     * The write is serialized on the wait set's chunk monitors: a population-like holder of a bounds
     * chunk blocks the write until release.
     */
    @Test
    void writeWaitsForTheBoundsChunkMonitor() throws Exception {
        this.assertWriteWaitsFor(chunk(0, 0));
    }

    /**
     * 外扩一圈的邻居区块同样在写入锁范围内。
     * <p>
     * A margin chunk is covered by the same write lock set.
     */
    @Test
    void writeWaitsForTheMarginChunkMonitor() throws Exception {
        this.assertWriteWaitsFor(chunk(1, 0));
    }

    private void assertWriteWaitsFor(BaseFullChunk heldChunk) throws Exception {
        this.admitChunks = true;
        GatePopulator gate = new GatePopulator();
        BaseFullChunk center = chunk(0, 0);
        center.setPopulated();
        AtomicBoolean wrote = new AtomicBoolean();
        CountDownLatch held = new CountDownLatch(1);
        Thread population = new Thread(() -> {
            synchronized (heldChunk) {
                held.countDown();
                try {
                    Thread.sleep(300);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        population.start();
        assertTrue(held.await(2, TimeUnit.SECONDS), "the fake population must acquire the chunk monitor");

        gate.whenChunksPopulated(new Start(center, 0), bounds(0, 0, 15, 15), level -> wrote.set(true));
        long start = System.nanoTime();
        this.retries.get(0).run();
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertTrue(elapsedMillis >= 200, "the gated write must wait for the population chunk monitor");
        assertTrue(wrote.get());
        population.join(2000);
        assertFalse(population.isAlive());
    }

    /**
     * 所有覆盖区块都已 populated 时闸门也必须回到主线程写入并补光，不能在 population 线程内联写入。
     * <p>
     * Even a fully populated footprint must be written on the main thread with a relight, never inline
     * on the population thread.
     */
    @Test
    void fullyPopulatedCoverageStillDefersToTheMainThreadAndRelights() {
        this.admitChunks = true;
        GatePopulator gate = new GatePopulator();
        BaseFullChunk center = chunk(0, 0);
        center.setPopulated();
        List<Level> writes = new ArrayList<>();
        stubRelightSuccess();

        gate.whenChunksPopulated(new Start(center, 0), bounds(0, 0, 15, 15), writes::add);

        assertTrue(writes.isEmpty(), "the gate must not write inline on the population thread");
        assertEquals(1, this.retries.size(), "a fully populated footprint still goes through the main thread");

        this.retries.get(0).run();

        assertEquals(1, writes.size());
        assertEquals(1, this.relights.size(), "the main-thread write must schedule the relight");
    }

    @Test
    void playersThatAlreadyHaveACoveredColumnAreToldAboutTheWrite() {
        this.admitChunks = true;
        BaseFullChunk center = chunk(0, 0);
        center.setPopulated();
        new GatePopulator().whenChunksPopulated(new Start(center, 0), bounds(0, 0, 15, 15),
                level -> center.setBlock(1, 64, 1, BlockID.STONE));

        this.retries.get(0).run();

        verify(this.world).announceGeneratedEdits(argThat(edits -> !edits.isEmpty()));
        assertEquals(65, center.getHeightMap(1, 1));
    }

    @Test
    void parallelLevelQueuesBothWriteAndRelightOnItsTickThread() {
        this.admitChunks = true;
        when(this.world.isParallelTickEnabled()).thenReturn(true);
        List<Runnable> levelTasks = new ArrayList<>();
        doAnswer(call -> {
            levelTasks.add(call.getArgument(0));
            return null;
        }).when(this.world).scheduleSyncTask(any(Runnable.class));

        BaseFullChunk center = chunk(0, 0);
        center.setPopulated();
        List<Level> writes = new ArrayList<>();
        stubRelightSuccess();
        new GatePopulator().whenChunksPopulated(new Start(center, 0), bounds(0, 0, 15, 15), writes::add);

        this.retries.get(0).run();
        assertTrue(writes.isEmpty());
        levelTasks.remove(0).run();
        assertEquals(List.of(this.world), writes);

        this.relights.get(0).run();
        verify(this.world, never()).tryScheduleStructureRelight(anyInt(), anyInt(), any(), any());
        levelTasks.remove(0).run();
        verify(this.world).tryScheduleStructureRelight(eq(0), eq(0), eq(center), any());
    }

    @Test
    void relightIncludesPopulatedNeighboursOutsideTheTemplate() {
        this.admitChunks = true;
        stubRelightSuccess();
        BaseFullChunk center = chunk(0, 0);
        center.setPopulated();
        BaseFullChunk east = chunk(1, 0);
        east.setPopulated();
        east.setLightPopulated();
        new GatePopulator().whenChunksPopulated(new Start(center, 0), bounds(0, 0, 15, 15),
                level -> center.setBlock(15, 64, 8, BlockID.GLOWSTONE));
        this.retries.get(0).run();
        this.relights.get(0).run();
        verify(this.world).tryScheduleStructureRelight(eq(1), eq(0), eq(east), any());
    }

    @Test
    void relightRetriesUntilTheBusyColumnAcceptsIt() {
        this.admitChunks = true;
        GatePopulator gate = new GatePopulator();
        BaseFullChunk center = chunk(0, 0);
        center.setPopulated();
        AtomicInteger calls = new AtomicInteger();
        doAnswer(call -> {
            if (calls.incrementAndGet() == 1) {
                return false;
            }
            Consumer<Boolean> finished = call.getArgument(3);
            if (finished != null) {
                finished.accept(true);
            }
            return true;
        }).when(this.world).tryScheduleStructureRelight(eq(0), eq(0), any(), any());

        gate.whenChunksPopulated(new Start(center, 0), bounds(0, 0, 15, 15), level -> { });
        this.retries.get(0).run();
        assertEquals(1, this.relights.size());

        this.relights.get(0).run();
        assertEquals(2, this.relights.size(), "a busy column must keep the chunk pending and retry");
        verify(this.world, times(1)).tryScheduleStructureRelight(eq(0), eq(0), any(), any());

        this.relights.get(1).run();
        assertEquals(2, this.relights.size(), "a successful relight must remove the chunk from the pending set");
        verify(this.world, times(2)).tryScheduleStructureRelight(eq(0), eq(0), any(), any());
    }

    /**
     * 异步补光任务失败时闸门必须保留该区块，并在下一轮重新提交，而不是以“已调度”为由放弃。
     * <p>
     * A failed async relight keeps the chunk pending so the next round resubmits it; scheduling
     * success alone is not completion.
     */
    @Test
    void failedRelightIsResubmittedByTheNextRound() {
        this.admitChunks = true;
        GatePopulator gate = new GatePopulator();
        BaseFullChunk center = chunk(0, 0);
        center.setPopulated();
        AtomicInteger calls = new AtomicInteger();
        doAnswer(call -> {
            int attempt = calls.incrementAndGet();
            Consumer<Boolean> finished = call.getArgument(3);
            if (finished != null) {
                finished.accept(attempt > 1);
            }
            return true;
        }).when(this.world).tryScheduleStructureRelight(eq(0), eq(0), any(), any());

        gate.whenChunksPopulated(new Start(center, 0), bounds(0, 0, 15, 15), level -> { });
        this.retries.get(0).run();
        assertEquals(1, this.relights.size());

        this.relights.get(0).run();
        assertEquals(2, this.relights.size(), "a failed relight must keep the chunk pending");

        this.relights.get(1).run();
        assertEquals(2, this.relights.size(), "a successful retry must stop the relight rounds");
        verify(this.world, times(2)).tryScheduleStructureRelight(eq(0), eq(0), any(), any());
    }

    @Test
    void exhaustedRelightRoundsWarnWithoutRescheduling() {
        this.admitChunks = true;
        GatePopulator gate = new GatePopulator();
        BaseFullChunk center = chunk(0, 0);
        center.setPopulated();
        when(this.world.tryScheduleStructureRelight(anyInt(), anyInt(), any(), any())).thenReturn(false);

        gate.whenChunksPopulated(new Start(center, 0), bounds(0, 0, 15, 15), level -> { });
        this.retries.get(0).run();
        assertEquals(1, this.relights.size());

        for (int round = 0; round < 300; round++) {
            Runnable relight = this.relights.get(this.relights.size() - 1);
            relight.run();
        }

        assertEquals(300, this.relights.size(), "299 retries may be scheduled after the first round");
        verify(this.logger, times(1)).warning(contains("Gave up relighting"));
    }

    /**
     * 无进展调度有硬上限；预算耗尽后才到达的失败仍获得一次补救重试，之后不再无限排队。
     * <p>
     * No-progress scheduling has a hard cap; a failure arriving after the budget is exhausted still
     * gets one rescue retry and never causes unbounded scheduling.
     */
    @Test
    void lateRelightFailureAfterTheCapStillGetsOneRetry() {
        this.admitChunks = true;
        GatePopulator gate = new GatePopulator();
        BaseFullChunk center = chunk(0, 0);
        center.setPopulated();
        List<Consumer<Boolean>> completions = new ArrayList<>();
        doAnswer(call -> {
            completions.add(call.getArgument(3));
            return true;
        }).when(this.world).tryScheduleStructureRelight(anyInt(), anyInt(), any(), any());

        gate.whenChunksPopulated(new Start(center, 0), bounds(0, 0, 15, 15), level -> { });
        this.retries.get(0).run();

        for (int round = 0; round < 300; round++) {
            this.relights.get(this.relights.size() - 1).run();
        }

        assertEquals(1, completions.size(), "the still-in-flight chunk must not be resubmitted");
        verify(this.world, times(1)).tryScheduleStructureRelight(anyInt(), anyInt(), any(), any());
        int capped = this.relights.size();

        completions.get(0).accept(false);
        assertEquals(capped + 1, this.relights.size(), "a late failure after the cap must schedule one rescue round");

        this.relights.get(this.relights.size() - 1).run();
        assertEquals(2, completions.size(), "the rescue round must retry the failed chunk");

        int rescued = this.relights.size();
        completions.get(1).accept(false);
        assertEquals(rescued, this.relights.size(), "only one rescue round may be scheduled");
    }

    @Test
    void inlineWriteSkipsTheGateWhenTheWorldHasNoGenerator() {
        GatePopulator gate = new GatePopulator();
        BaseFullChunk center = chunk(0, 0);
        when(this.world.getGenerator()).thenReturn(null);
        List<Level> writes = new ArrayList<>();

        gate.whenChunksPopulated(new Start(center, 0), bounds(0, 0, 15, 15), writes::add);

        assertEquals(1, writes.size(), "a generator-less world writes immediately");
        assertTrue(this.retries.isEmpty(), "no population retry is armed without a generator");
        assertTrue(this.relights.isEmpty(), "no relight is needed without a generator");
    }

    @Test
    void writeManagerFallsBackWhenTheWorldCannotResolveChunks() {
        GatePopulator gate = new GatePopulator();
        SimpleChunkManager fallback = source();

        assertSame(fallback, gate.writeManager(null, fallback));
        when(this.world.getProvider()).thenReturn(null);
        assertSame(fallback, gate.writeManager(this.world, fallback));
        when(this.world.getProvider()).thenReturn(this.provider);
        when(this.world.getGenerator()).thenReturn(null);
        assertSame(fallback, gate.writeManager(this.world, fallback));
    }

    @Test
    void writeManagerPrefersLoadedProviderChunksOverThePopulationWindow() {
        GatePopulator gate = new GatePopulator();
        BaseFullChunk loaded = chunk(0, 0);
        SimpleChunkManager fallback = source();

        ChunkManager manager = gate.writeManager(this.world, fallback);

        assertSame(loaded, manager.getChunk(0, 0), "the provider's mounted chunk must win");
        assertSame(fallback.getChunk(2, 3), manager.getChunk(2, 3), "the population accessor is the fallback");
    }

    private BaseFullChunk chunk(int chunkX, int chunkZ) {
        return this.chunks.computeIfAbsent(Level.chunkHash(chunkX, chunkZ),
                hash -> LevelDBChunk.getEmptyChunk(chunkX, chunkZ, this.provider));
    }

    /**
     * 模拟一次成功的强制补光：任务提交成功并立即回报完成。
     * <p>
     * Simulates a successful forced relight: submission succeeds and completion reports immediately.
     */
    private void stubRelightSuccess() {
        doAnswer(call -> {
            Consumer<Boolean> finished = call.getArgument(3);
            if (finished != null) {
                finished.accept(true);
            }
            return true;
        }).when(this.world).tryScheduleStructureRelight(anyInt(), anyInt(), any(), any());
    }

    /**
     * 闸门初始检查用的 population 访问器；区块与 provider 共享同一份缓存。
     * <p>
     * Population accessor for the gate's first check; it shares the provider's chunk cache.
     */
    private SimpleChunkManager source() {
        return new SimpleChunkManager(SEED) {
            @Override
            public BaseFullChunk getChunk(int chunkX, int chunkZ) {
                return chunk(chunkX, chunkZ);
            }

            @Override
            public void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk) {
                chunks.put(Level.chunkHash(chunkX, chunkZ), chunk);
            }

            @Override
            public int getMinBlockY() {
                return -64;
            }

            @Override
            public int getMaxBlockY() {
                return 319;
            }
        };
    }

    private static StructureBoundingBox bounds(int x0, int z0, int x1, int z1) {
        return new StructureBoundingBox(new BlockVector3(x0, 0, z0), new BlockVector3(x1, 0, z1));
    }

    /**
     * 暴露闸门与写入访问器的空结构。
     * <p>
     * Empty structure exposing the gate and the write accessor.
     */
    private static final class GatePopulator extends PopulatorJigsawStructure {

        @Override
        public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        }
    }
}
