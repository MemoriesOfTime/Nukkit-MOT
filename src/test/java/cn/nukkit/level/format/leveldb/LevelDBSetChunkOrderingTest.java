package cn.nukkit.level.format.leveldb;

import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.Flat;
import org.iq80.leveldb.DB;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * setChunk 替换顺序与挂起写身份测试：前驱先持久化再发布替换块（写槽不得回退一代）、
 * 槽内 batch 只按 chunk 对象身份复用（changes 计数器碰撞不得静默跳存）。读回沿用 LevelDBPendingWriteTest 的模式。
 * <p>
 * Replacement-ordering and pending-write identity: persist the predecessor before publishing the
 * replacement; reuse a staged batch only by chunk identity. Read-backs follow LevelDBPendingWriteTest's pattern.
 */
public class LevelDBSetChunkOrderingTest {

    private static final int BLOCK_A = 1;  // stone
    private static final int BLOCK_B = 3;  // dirt

    @TempDir
    Path tempDir;

    private Level level;
    private LevelDBProvider provider;

    @BeforeAll
    public static void setUpClass() {
        MockServer.init();
        Server.getInstance().levelDbCache = 8;
        Server.getInstance().useNativeLevelDB = false;
    }

    @BeforeEach
    public void setUp() throws Exception {
        Server.getInstance().asyncChunkSending = true;
        Server.getInstance().maxPendingChunkWrites = 128;

        LevelDBProvider.generate(this.tempDir.toString(), "setchunk-ordering-test", 404L, Flat.class);

        this.level = Mockito.mock(Level.class);
        Mockito.lenient().when(this.level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        Mockito.lenient().when(this.level.getDimension()).thenReturn(Level.DIMENSION_OVERWORLD);
        Mockito.lenient().when(this.level.isAutoCompaction()).thenReturn(false);
        Mockito.lenient().when(this.level.getCurrentTick()).thenReturn(0L);

        this.provider = new LevelDBProvider(this.level, this.tempDir.toString());
    }

    @AfterEach
    public void tearDown() {
        Server.getInstance().asyncChunkSending = false;
        if (this.provider != null) {
            this.provider.close();
            this.provider = null;
        }
    }

    @SuppressWarnings("unchecked")
    private ConcurrentHashMap<Long, LevelDBProvider.PendingWrite> pendingWrites() throws Exception {
        Field field = LevelDBProvider.class.getDeclaredField("pendingWrites");
        field.setAccessible(true);
        return (ConcurrentHashMap<Long, LevelDBProvider.PendingWrite>) field.get(this.provider);
    }

    private ExecutorService executor() throws Exception {
        Field field = LevelDBProvider.class.getDeclaredField("executor");
        field.setAccessible(true);
        return (ExecutorService) field.get(this.provider);
    }

    private CountDownLatch pauseExecutor() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch latch = new CountDownLatch(1);
        this.executor().execute(() -> {
            started.countDown();
            try {
                latch.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        Assertions.assertTrue(started.await(5, TimeUnit.SECONDS), "executor pause task should start");
        return latch;
    }

    @Test
    void hotReadsDoNotWaitForTheLoadedChunkSnapshot() throws Exception {
        long hash = Level.chunkHash(-1, 7);
        var chunk = this.provider.getEmptyChunk(-1, 7);
        this.provider.setChunk(-1, 7, chunk);
        assertHotRead(hash, chunk);
    }

    private void assertHotRead(long hash, BaseFullChunk chunk) throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        synchronized (this.provider.chunks) {
            var read = CompletableFuture.supplyAsync(() -> {
                started.countDown();
                return this.provider.getLoadedChunk(hash);
            });
            Assertions.assertTrue(started.await(5, TimeUnit.SECONDS));
            Assertions.assertSame(chunk, read.get(2, TimeUnit.SECONDS));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void distantRegionsAlignedOnOneAxisRemainReadableDuringSnapshots(boolean alongX) throws Exception {
        BaseFullChunk[] columns = new BaseFullChunk[4];
        for (int i = 0; i < columns.length; i++) {
            int offset = i * 64 - 65;
            int x = alongX ? offset : -5;
            int z = alongX ? -5 : offset;
            columns[i] = this.provider.getEmptyChunk(x, z);
            this.provider.setChunk(x, z, columns[i]);
        }
        for (BaseFullChunk column : columns) {
            assertHotRead(column.getIndex(), column);
        }

        int x = columns[1].getX();
        int z = columns[1].getZ();
        var replacement = this.provider.getEmptyChunk(x, z);
        this.provider.setChunk(x, z, replacement);
        assertHotRead(columns[1].getIndex(), replacement);
        Assertions.assertTrue(this.provider.unloadChunk(x, z, false));
        Assertions.assertNull(this.provider.getLoadedChunk(Level.chunkHash(x, z)));
        assertHotRead(columns[0].getIndex(), columns[0]);
        assertHotRead(columns[3].getIndex(), columns[3]);
    }

    @ParameterizedTest
    @ValueSource(ints = {64, 1024})
    void collidingColumnsStayDistinctThroughReplacementAndUnload(int spacing) throws Exception {
        int otherX = spacing - 1;
        long first = Level.chunkHash(-1, 7);
        long second = Level.chunkHash(otherX, 7);
        var a = this.provider.getEmptyChunk(-1, 7);
        var b = this.provider.getEmptyChunk(otherX, 7);
        this.provider.setChunk(-1, 7, a);
        Assertions.assertNull(this.provider.putChunkIfAbsent(otherX, 7, b));
        Assertions.assertSame(a, this.provider.getLoadedChunk(first));
        assertHotRead(second, b);
        Assertions.assertNull(this.provider.getLoadedChunk(Level.chunkHash(otherX, 7 - spacing)));

        var next = this.provider.getEmptyChunk(-1, 7);
        this.provider.setChunk(-1, 7, next);
        Assertions.assertSame(next, this.provider.getLoadedChunk(first));
        Assertions.assertTrue(this.provider.unloadChunk(otherX, 7, false));
        Assertions.assertNull(this.provider.getLoadedChunk(second));
        assertHotRead(first, next);
        Assertions.assertTrue(this.provider.unloadChunk(-1, 7, false));
        Assertions.assertNull(this.provider.getLoadedChunk(first));

        var reloaded = this.provider.getChunk(-1, 7, true);
        Assertions.assertNotNull(reloaded);
        assertHotRead(first, reloaded);
        this.provider.unloadChunks();
        Assertions.assertNull(this.provider.getLoadedChunk(first));
    }

    @Test
    void subclassesCanStillUpdateTheProtectedMap() {
        this.provider.close();
        this.provider = new LevelDBProvider(this.level, this.tempDir.toString()) { };
        var chunk = this.provider.getChunk(-9, 0, true);
        long hash = Level.chunkHash(-9, 0);
        Assertions.assertNotNull(chunk);
        Assertions.assertSame(chunk, this.provider.getLoadedChunk(hash));
        Assertions.assertSame(chunk, this.provider.chunks.remove(hash));
        Assertions.assertNull(this.provider.getLoadedChunk(hash));
    }

    @Test
    @SuppressWarnings("deprecation")
    void exposingTheLiveMapKeepsSubsequentExternalRemovalsVisible() {
        long hash = Level.chunkHash(0, 0);
        var first = this.provider.getEmptyChunk(0, 0);
        this.provider.setChunk(0, 0, first);
        Assertions.assertSame(first, this.provider.getLoadedChunk(hash));
        var live = this.provider.getLoadedChunksUnsafe();
        Assertions.assertSame(first, live.remove(hash));
        Assertions.assertNull(this.provider.getLoadedChunk(hash));

        var next = this.provider.getEmptyChunk(0, 0);
        this.provider.setChunk(0, 0, next);
        Assertions.assertSame(next, this.provider.getLoadedChunk(hash));
        live.clear();
        Assertions.assertNull(this.provider.getLoadedChunk(hash));
    }

    @Test
    public void setChunkPersistsPredecessorBeforePublishingReplacement() throws Exception {
        Server.getInstance().asyncChunkSending = false;
        int x = 61, z = 62;

        LevelDBChunk predecessor = this.provider.getEmptyChunk(x, z);
        predecessor.setGenerated(true);
        this.provider.setChunk(x, z, predecessor);
        predecessor.setBlock(0, 64, 0, BLOCK_A);
        Assertions.assertTrue(predecessor.hasChanged());

        LevelDBChunk replacement = this.provider.getEmptyChunk(x, z);
        replacement.setGenerated(true);
        replacement.setBlock(0, 64, 0, BLOCK_B);

        // 拦截同步落盘，记录落盘瞬间 map 中发布的仍是前驱（先持久化、后发布）
        // Intercept the sync write: the predecessor must still be published while being persisted
        AtomicReference<BaseFullChunk> seenAtSave = new AtomicReference<>();
        LevelDBProvider spied = Mockito.spy(this.provider);
        Mockito.doAnswer(invocation -> {
            seenAtSave.set(this.provider.getChunk(x, z));
            return invocation.callRealMethod();
        }).when(spied).saveChunkSync(Mockito.eq(x), Mockito.eq(z), Mockito.any());

        spied.setChunk(x, z, replacement);

        Assertions.assertSame(predecessor, seenAtSave.get(),
                "the predecessor must still be published in the map while its final state is persisted");
        Assertions.assertSame(replacement, this.provider.getChunk(x, z));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void coordinateSaveCannotPublishTheChunkDetachedDuringLookup(boolean async) throws Exception {
        Server.getInstance().asyncChunkSending = async;
        LevelDBProvider storage = Mockito.spy(this.provider);
        LevelDBChunk old = storage.getEmptyChunk(7, 8);
        old.setGenerated(true);
        old.setBlock(0, 64, 0, BLOCK_A);
        storage.setChunk(7, 8, old);
        LevelDBChunk replacement = storage.getEmptyChunk(7, 8);
        replacement.setGenerated(true);
        replacement.setBlock(0, 64, 0, BLOCK_B);
        Mockito.doAnswer(call -> {
            Object found = call.callRealMethod();
            storage.setChunk(7, 8, replacement);
            storage.saveChunkSync(7, 8, replacement);
            return found;
        }).when(storage).getChunk(7, 8);
        storage.saveChunk(7, 8);
        Mockito.verify(storage, Mockito.never()).saveChunk(7, 8, old);
        Assertions.assertEquals(BLOCK_B, storage.readChunkOffThread(7, 8).getBlockId(0, 64, 0));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void batchSaveSkipsReplacedChunkAndPersistsFollowingChunk(boolean async) throws Exception {
        Server.getInstance().asyncChunkSending = async;
        LevelDBProvider storage = Mockito.spy(this.provider);
        for (int x = 0; x < 3; x++) {
            LevelDBChunk chunk = storage.getEmptyChunk(x, 0);
            chunk.setGenerated(true);
            storage.setChunk(x, 0, chunk);
            chunk.setBlock(0, 64, 0, BLOCK_A);
        }
        long[] order = storage.getLoadedChunkHashes();
        int first = Level.getHashX(order[0]);
        int second = Level.getHashX(order[1]);
        int third = Level.getHashX(order[2]);
        CountDownLatch saving = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        Mockito.doAnswer(call -> {
            saving.countDown();
            Assertions.assertTrue(resume.await(5, TimeUnit.SECONDS));
            return call.callRealMethod();
        }).when(storage).saveChunk(Mockito.eq(first), Mockito.eq(0), Mockito.any());

        CompletableFuture<Void> batch = CompletableFuture.runAsync(storage::saveChunks);
        try {
            Assertions.assertTrue(saving.await(5, TimeUnit.SECONDS));
            LevelDBChunk replacement = storage.getEmptyChunk(second, 0);
            replacement.setGenerated(true);
            replacement.setPopulated(true);
            replacement.setBlock(0, 64, 0, BLOCK_B);
            storage.setChunk(second, 0, replacement);
            storage.saveChunkSync(second, 0, replacement);
        } finally {
            resume.countDown();
        }
        batch.get(10, TimeUnit.SECONDS);
        BaseFullChunk saved = storage.readChunkOffThread(second, 0);
        Assertions.assertEquals(BLOCK_B, saved.getBlockId(0, 64, 0));
        Assertions.assertTrue(saved.isPopulated());
        Assertions.assertEquals(BLOCK_A, storage.readChunkOffThread(third, 0).getBlockId(0, 64, 0));
    }

    @Test
    public void unloadNeverReusesABatchStagedFromADifferentChunkObject() throws Exception {
        int x = 63, z = 64;
        long index = Level.chunkHash(x, z);

        // map 中的块与前代对象 foreign 构造出相等的 changes 计数器（测试前提）
        // The in-map chunk and the foreign object deliberately get equal changes counters
        LevelDBChunk inMap = this.provider.getEmptyChunk(x, z);
        inMap.setGenerated(true);
        this.provider.setChunk(x, z, inMap);
        inMap.setBlock(0, 64, 0, BLOCK_A);
        inMap.setBlock(0, 65, 0, BLOCK_A);

        LevelDBChunk foreign = this.provider.getEmptyChunk(x, z);
        foreign.setGenerated(true);
        foreign.setBlock(0, 64, 0, BLOCK_B);
        foreign.setBlock(0, 65, 0, BLOCK_B);
        Assertions.assertEquals(inMap.getChanges(), foreign.getChanges(),
                "test premise: equal changes counters on different chunk objects");

        CountDownLatch release = this.pauseExecutor();
        try {
            // 手工挂一个"来自 foreign"的未提交 batch 到同坐标槽位；暂停执行器防止后台提交
            // Hand-stage an uncommitted "foreign" batch at the same coordinate; the paused executor keeps it uncommitted
            Field dbField = LevelDBProvider.class.getDeclaredField("db");
            dbField.setAccessible(true);
            DB db = (DB) dbField.get(this.provider);
            LevelDBProvider.PendingWrite pw = new LevelDBProvider.PendingWrite();
            pw.batch = db.createWriteBatch();
            pw.changeSnapshot = foreign.getChanges();
            pw.chunkRef = foreign;
            this.pendingWrites().put(index, pw);

            Assertions.assertTrue(this.provider.unloadChunk(x, z));

            // 值匹配但身份不匹配：inMap 必须重新 stage（旧逻辑仅比对计数器会静默跳存，读回空/旧内容）
            // Value matches but identity does not: inMap must be re-staged, or a counter-only check silently skips
            BaseFullChunk reloaded = this.provider.getChunk(x, z);
            Assertions.assertNotNull(reloaded);
            Assertions.assertEquals(BLOCK_A, reloaded.getBlockId(0, 64, 0),
                    "the unloaded chunk's own block must be durable, not the foreign batch's content");
        } finally {
            release.countDown();
        }
    }
}
