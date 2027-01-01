package cn.nukkit;

import cn.nukkit.level.ChunkLifecycleFixture;
import cn.nukkit.level.Level;
import cn.nukkit.level.Location;
import cn.nukkit.level.PlayerSubChunkRequestState;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.network.protocol.LevelChunkPacket;
import cn.nukkit.network.protocol.PlayStatusPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.plugin.PluginManager;
import cn.nukkit.utils.MainLogger;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PlayerChunkReadBackpressureTest {
    private Player player;
    private Level level;
    private Server server;
    private final long hash = Level.chunkHash(3, 5);
    private final Map<Long, BaseFullChunk> chunks = new HashMap<>();

    @BeforeEach
    void setUp() throws Exception {
        player = mock(Player.class);
        level = mock(Level.class);
        server = mock(Server.class);
        server.chunksPerTick = 10;
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
        set(cn.nukkit.entity.Entity.class, player, "server", server);
        player.level = level;
        player.connected = true;
        set(Player.class, player, "hasSpawnChunks", true);
        set(Player.class, player, "usedChunks", new Long2ObjectOpenHashMap<>());
        set(Player.class, player, "loadQueue", new LongLinkedOpenHashSet());
        player.loadQueue.add(hash);
        doCallRealMethod().when(player).sendNextChunk();
        when(level.isAsyncChunkLoadEnabled()).thenReturn(true);
    }

    private static void set(Class<?> type, Object target, String name, Object value) throws Exception {
        var field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private void finishSendAfterReorder() throws Exception {
        server.chunksPerTick = 1;
        player.spawned = true;
        player.chunkRadius = 3;
        when(player.getChunkX()).thenReturn(3);
        when(player.getChunkZ()).thenReturn(5);
        set(Player.class, player, "pendingChunkRetries", Player.newPendingRetryQueue());
        set(Player.class, player, "subChunkRequestState", new PlayerSubChunkRequestState());
        doCallRealMethod().when(player).orderChunks();
        when(level.isAsyncChunkLoadEnabled()).thenReturn(false);
        when(level.populateChunk(anyInt(), anyInt())).thenReturn(true);
        player.usedChunks.put(hash, Boolean.FALSE);
        assertTrue(player.orderChunks());
        assertEquals(hash, player.loadQueue.firstLong());

        var column = new LevelChunkPacket();
        when(player.dataPacket(column)).thenReturn(true);
        doCallRealMethod().when(player).sendChunk(3, 5, column);
        player.sendChunk(3, 5, column);
        assertEquals(Boolean.TRUE, player.usedChunks.get(hash));
    }

    @Test
    void completedAfterReorderDoesNotConsumeAnotherSendSlot() throws Exception {
        finishSendAfterReorder();

        player.sendNextChunk();

        verify(level, never()).requestChunk(3, 5, player);
        verify(level).requestChunk(anyInt(), anyInt(), same(player));
        assertEquals(Boolean.TRUE, player.usedChunks.get(hash));
        assertFalse(player.loadQueue.contains(hash));
    }

    @Test
    void relightAfterReorderedSendStillReplacesTheColumn() throws Exception {
        finishSendAfterReorder();
        doCallRealMethod().when(player).requestChunkResend(3, 5);

        player.requestChunkResend(3, 5);
        player.sendNextChunk();

        verify(level).requestChunk(3, 5, player);
        assertEquals(Boolean.FALSE, player.usedChunks.get(hash));
        assertFalse(player.loadQueue.contains(hash));
    }

    @Test
    void coldLoginOverlapsReadsAndSendsInQueueOrder() {
        server.chunksPerTick = 4;
        List<Integer> columns = IntStream.range(3, 59).boxed().toList();
        columns.forEach(x -> player.loadQueue.add(Level.chunkHash(x, 5)));
        BaseFullChunk chunk = mock(BaseFullChunk.class);
        when(chunk.isPopulated()).thenReturn(true);
        Set<Integer> loaded = new HashSet<>(Set.of(3));
        List<Integer> reads = new ArrayList<>();
        List<Integer> sent = new ArrayList<>();
        when(level.getChunkIfLoaded(anyInt(), eq(5))).thenAnswer(call ->
                loaded.contains(call.<Integer>getArgument(0)) ? chunk : null);
        when(level.requestChunkLoadAsync(anyInt(), eq(5))).thenAnswer(call -> reads.add(call.getArgument(0)));
        when(level.requestChunkLoadAsync(anyLong(), same(player))).thenAnswer(call ->
                reads.add(Level.getHashX(call.getArgument(0))));
        when(level.populateChunk(anyInt(), eq(5))).thenReturn(true);
        doAnswer(call -> sent.add(call.getArgument(0))).when(level).requestChunk(anyInt(), eq(5), same(player));

        for (int tick = 0; tick < 15; tick++) {
            player.sendNextChunk();
            int end = Math.min(1 + tick * 4, columns.size());
            assertEquals(columns.subList(0, end), sent, "sent at tick " + tick);
            assertEquals(columns.subList(end, Math.min(end + 4, columns.size())), reads, "reads at tick " + tick);
            loaded.addAll(reads);
            reads.clear();
        }
        assertTrue(player.loadQueue.isEmpty());
    }

    @Test
    void coldReadDoesNotConsumeAReadyColumnsSendSlot() {
        server.chunksPerTick = 2;
        player.loadQueue.add(Level.chunkHash(7, 5));
        player.loadQueue.add(Level.chunkHash(4, 5));
        player.loadQueue.add(Level.chunkHash(6, 5));
        BaseFullChunk chunk = mock(BaseFullChunk.class);
        when(chunk.isPopulated()).thenReturn(true);
        when(level.getChunkIfLoaded(anyInt(), eq(5))).thenReturn(chunk);
        when(level.getChunkIfLoaded(3, 5)).thenReturn(null);
        when(level.requestChunkLoadAsync(3, 5)).thenReturn(true);
        when(level.populateChunk(anyInt(), eq(5))).thenReturn(true);

        player.sendNextChunk();

        var order = inOrder(level);
        order.verify(level).requestChunkLoadAsync(3, 5);
        order.verify(level).requestChunk(7, 5, player);
        order.verify(level).requestChunk(4, 5, player);
        verify(level, never()).requestChunk(6, 5, player);
        assertEquals(List.of(hash, Level.chunkHash(6, 5)), List.copyOf(player.loadQueue));
    }

    @Test
    void rejectedPrefetchStopsAtTheFirstRejectionAndRetriesInOrder() {
        server.chunksPerTick = 2;
        for (int x = 4; x <= 7; x++) player.loadQueue.add(Level.chunkHash(x, 5));
        BaseFullChunk chunk = mock(BaseFullChunk.class);
        when(chunk.isPopulated()).thenReturn(true);
        when(level.getChunkIfLoaded(3, 5)).thenReturn(chunk);
        when(level.getChunkIfLoaded(4, 5)).thenReturn(chunk);
        when(level.populateChunk(anyInt(), eq(5))).thenReturn(true);
        long rejected = Level.chunkHash(5, 5);
        when(level.requestChunkLoadAsync(rejected, player)).thenReturn(false);
        when(level.requestChunkLoadAsync(5, 5)).thenReturn(true);

        player.sendNextChunk();
        verify(level).requestChunkLoadAsync(rejected, player);
        verify(level, never()).requestChunkLoadAsync(Level.chunkHash(6, 5), player);
        verify(level, never()).requestChunkLoadAsync(5, 5);
        verify(level, never()).requestChunkLoadAsync(6, 5);
        verify(level, never()).registerChunkLoader(player, 5, 5, false);
        assertFalse(player.usedChunks.containsKey(Level.chunkHash(5, 5)));
        assertEquals(Level.chunkHash(5, 5), player.loadQueue.firstLong());

        player.sendNextChunk();
        verify(level).requestChunkLoadAsync(rejected, player);
        verify(level).requestChunkLoadAsync(5, 5);
        verify(level).requestChunkLoadAsync(6, 5);
        verify(level, never()).requestChunkLoadAsync(7, 5);
        verify(level, never()).populateChunk(5, 5);
        verify(level, times(2)).requestChunk(anyInt(), eq(5), same(player));
    }

    @Test
    void prefetchFailureStopsTheBatchButStillConfirmsSpawnAndRetries() throws Exception {
        server.chunksPerTick = 2;
        server.spawnThreshold = 1;
        player.protocol = ProtocolInfo.CURRENT_PROTOCOL;
        set(Player.class, player, "hasSpawnChunks", false);
        set(Player.class, player, "chunksSent", 1);
        MainLogger logger = mock(MainLogger.class);
        when(server.getLogger()).thenReturn(logger);
        for (int x = 4; x <= 6; x++) player.loadQueue.add(Level.chunkHash(x, 5));
        BaseFullChunk ready = mock(BaseFullChunk.class);
        when(ready.isPopulated()).thenReturn(true);
        when(level.getChunkIfLoaded(3, 5)).thenReturn(ready);
        when(level.getChunkIfLoaded(4, 5)).thenReturn(ready);
        when(level.populateChunk(anyInt(), eq(5))).thenReturn(true);
        var failure = new IllegalStateException("cache lookup failed");
        when(level.getChunkIfLoaded(5, 5)).thenThrow(failure).thenReturn(ready);

        player.sendNextChunk();

        verify(logger).logException(failure);
        verify(player).sendPlayStatus(PlayStatusPacket.PLAYER_SPAWN);
        verify(level, never()).getChunkIfLoaded(6, 5);
        assertEquals(List.of(Level.chunkHash(5, 5), Level.chunkHash(6, 5)), List.copyOf(player.loadQueue));

        player.sendNextChunk();
        verify(level).requestChunk(5, 5, player);
        verify(player, times(1)).sendPlayStatus(PlayStatusPacket.PLAYER_SPAWN);
    }

    @Test
    void rejectedColdReadWaitsWithoutSynchronousPopulationAndRetries() {
        when(level.requestChunkLoadAsync(3, 5)).thenReturn(false, true);
        player.sendNextChunk();
        player.sendNextChunk();
        verify(level, times(2)).requestChunkLoadAsync(3, 5);
        verify(level, never()).populateChunk(anyInt(), anyInt());
        verify(level, never()).requestChunk(anyInt(), anyInt(), any());
        assertTrue(player.loadQueue.contains(hash));
    }

    @Test
    void rejectedNeighbourReadNeverFallsThroughToSynchronousPopulation() {
        BaseFullChunk chunk = mock(BaseFullChunk.class);
        when(level.getChunkIfLoaded(3, 5)).thenReturn(chunk);
        when(level.requestChunkLoadAsync(2, 4)).thenReturn(false);
        player.sendNextChunk();
        verify(level, never()).populateChunk(anyInt(), anyInt());
        assertTrue(player.loadQueue.contains(hash));
    }

    @Test
    void readyChunkStillSendsWhileColdReadsAreRejected() {
        long readyHash = Level.chunkHash(4, 5);
        player.loadQueue.add(readyHash);
        BaseFullChunk ready = mock(BaseFullChunk.class);
        when(ready.isPopulated()).thenReturn(true);
        when(level.getChunkIfLoaded(4, 5)).thenReturn(ready);
        when(level.populateChunk(4, 5)).thenReturn(true);
        player.sendNextChunk();
        verify(level).requestChunk(4, 5, player);
        verify(level, never()).populateChunk(3, 5);
        assertTrue(player.loadQueue.contains(hash));
        assertFalse(player.loadQueue.contains(readyHash));
    }

    @Test
    void rejectedReadEventuallySendsWhenAsyncLoadCompletes() {
        player.sendNextChunk();
        BaseFullChunk ready = mock(BaseFullChunk.class);
        when(ready.isPopulated()).thenReturn(true);
        when(level.getChunkIfLoaded(3, 5)).thenReturn(ready);
        when(level.populateChunk(3, 5)).thenReturn(true);
        player.sendNextChunk();
        verify(level, times(1)).populateChunk(3, 5);
        verify(level).requestChunk(3, 5, player);
        assertTrue(player.loadQueue.isEmpty());
    }

    @Test
    void unsupportedAsyncProviderKeepsExistingSynchronousPath() {
        when(level.isAsyncChunkLoadEnabled()).thenReturn(false);
        when(level.populateChunk(3, 5)).thenReturn(true);
        player.sendNextChunk();
        verify(level).populateChunk(3, 5);
        verify(level).requestChunk(3, 5, player);
        assertTrue(player.loadQueue.isEmpty());
    }

    @Test
    void synchronousLoadSwitchingWorldsKeepsTheNewWorldsQueueIntact() {
        Level destination = mock(Level.class);
        when(level.isAsyncChunkLoadEnabled()).thenReturn(false);
        when(level.populateChunk(3, 5)).thenAnswer(call -> {
            player.level = destination;
            player.loadQueue.clear();
            player.loadQueue.add(hash);
            return true;
        });

        player.sendNextChunk();

        assertTrue(player.loadQueue.contains(hash));
        verify(level, never()).requestChunk(anyInt(), anyInt(), any());
        verify(destination, never()).requestChunk(anyInt(), anyInt(), any());
    }

    @Test
    void spawnedPlayerKeepsSendingColumnsBehindAnUnpopulatableOne() {
        when(level.isAsyncChunkLoadEnabled()).thenReturn(false);
        long readyHash = Level.chunkHash(4, 5);
        player.loadQueue.add(readyHash);
        when(level.populateChunk(3, 5)).thenReturn(false);
        when(level.populateChunk(4, 5)).thenReturn(true);
        player.spawned = true;
        player.teleportPosition = null;

        player.sendNextChunk();

        verify(level, never()).requestChunk(eq(3), eq(5), same(player));
        verify(level).requestChunk(eq(4), eq(5), same(player));
        assertTrue(player.loadQueue.contains(hash), "the blocked column stays queued for a retry");
        assertFalse(player.loadQueue.contains(readyHash));
    }

    @Test
    void populatedColumnWaitsForNeighbourWritesBeforeSerialization() {
        when(level.isAsyncChunkLoadEnabled()).thenReturn(false);
        when(level.populateChunk(anyInt(), anyInt())).thenReturn(true);
        when(level.isChunkPopulationBusy(3, 5)).thenReturn(true, false);
        player.spawned = true;
        player.loadQueue.add(Level.chunkHash(4, 5));

        player.sendNextChunk();

        verify(level, never()).requestChunk(3, 5, player);
        verify(level).requestChunk(4, 5, player);
        assertEquals(List.of(hash), List.copyOf(player.loadQueue));
        assertEquals(Boolean.FALSE, player.usedChunks.get(hash));

        player.sendNextChunk();

        verify(level).requestChunk(3, 5, player);
        assertTrue(player.loadQueue.isEmpty());
    }

    @Test
    void unspawnedPlayerKeepsCenterOutOrder() {
        when(level.isAsyncChunkLoadEnabled()).thenReturn(false);
        long readyHash = Level.chunkHash(4, 5);
        player.loadQueue.add(readyHash);
        when(level.populateChunk(3, 5)).thenReturn(false);
        player.spawned = false;

        player.sendNextChunk();

        verify(level, never()).requestChunk(anyInt(), anyInt(), any());
        assertTrue(player.loadQueue.contains(hash));
        assertTrue(player.loadQueue.contains(readyHash));
    }

    @Test
    void teleportingPlayerKeepsCenterOutOrder() {
        when(level.isAsyncChunkLoadEnabled()).thenReturn(false);
        long readyHash = Level.chunkHash(4, 5);
        player.loadQueue.add(readyHash);
        when(level.populateChunk(3, 5)).thenReturn(false);
        player.spawned = true;
        player.teleportPosition = new Location(0, 0, 0);

        player.sendNextChunk();

        verify(level, never()).requestChunk(anyInt(), anyInt(), any());
        assertTrue(player.loadQueue.contains(hash));
        assertTrue(player.loadQueue.contains(readyHash));
    }

    private BaseFullChunk chunk(int x, int z, boolean populated) {
        BaseFullChunk chunk = ChunkLifecycleFixture.emptyChunk(x, z);
        if (populated) chunk.setPopulated();
        chunks.put(Level.chunkHash(x, z), chunk);
        return chunk;
    }

    private void square(int centerX, int centerZ, boolean populated) {
        for (int x = centerX - 1; x <= centerX + 1; x++) {
            for (int z = centerZ - 1; z <= centerZ + 1; z++) chunk(x, z, populated);
        }
    }

    private void queue(int... columns) {
        player.loadQueue.clear();
        for (int i = 0; i < columns.length; i += 2) player.loadQueue.add(Level.chunkHash(columns[i], columns[i + 1]));
    }

    /** 由 {@link #chunks} 提供区块，填充结果取自各区块自身的状态。 / Serves {@link #chunks}; population results follow each chunk's own state. */
    private void useTerrain() {
        player.spawned = true;
        when(level.isAsyncChunkLoadEnabled()).thenReturn(false);
        when(level.getChunkIfLoaded(anyInt(), anyInt())).thenAnswer(call ->
                chunks.get(Level.chunkHash(call.getArgument(0), call.getArgument(1))));
        when(level.populateChunk(anyInt(), anyInt())).thenAnswer(call -> {
            BaseFullChunk chunk = chunks.get(Level.chunkHash(call.getArgument(0), call.getArgument(1)));
            return chunk != null && chunk.isPopulated();
        });
    }

    @Test
    void columnWaitsUntilItsLastNeighbourIsPopulated() {
        useTerrain();
        square(3, 5, true);
        BaseFullChunk corner = chunk(4, 6, false);
        queue(3, 5);

        player.sendNextChunk();

        verify(level, never()).requestChunk(anyInt(), anyInt(), any());
        verify(level).populateChunk(4, 6);
        assertTrue(player.loadQueue.contains(Level.chunkHash(3, 5)));

        corner.setPopulated();
        player.sendNextChunk();

        verify(level).requestChunk(3, 5, player);
        assertTrue(player.loadQueue.isEmpty());
    }

    @Test
    void exploredColumnDoesNotLoadAnotherRing() {
        useTerrain();
        when(level.isAsyncChunkLoadEnabled()).thenReturn(true);
        chunk(3, 5, true);
        queue(3, 5);

        player.sendNextChunk();

        verify(level).requestChunk(3, 5, player);
        verify(level, never()).requestChunkLoadAsync(anyInt(), anyInt());
    }

    @Test
    void borderOfExploredTerrainReadsItsMissingNeighbours() {
        useTerrain();
        when(level.isAsyncChunkLoadEnabled()).thenReturn(true);
        when(level.requestChunkLoadAsync(anyInt(), anyInt())).thenReturn(true);
        chunk(3, 5, true).setNeedsLegacyConnectionFix(true);
        queue(3, 5);

        player.sendNextChunk();

        verify(level, never()).requestChunk(anyInt(), anyInt(), any());
        verify(level, times(8)).requestChunkLoadAsync(anyInt(), anyInt());

        square(3, 5, true);
        player.sendNextChunk();
        verify(level).requestChunk(3, 5, player);
    }

    @Test
    void neighbourThatNeverPopulatesCannotLeaveAHole() {
        useTerrain();
        square(3, 5, true);
        chunk(2, 5, false);
        queue(3, 5);

        for (int tick = 1; tick <= 100; tick++) {
            when(server.getTick()).thenReturn(tick);
            player.sendNextChunk();
            player.sendNextChunk();
        }
        verify(level, never()).requestChunk(anyInt(), anyInt(), any());

        when(server.getTick()).thenReturn(101);
        player.sendNextChunk();
        verify(level).requestChunk(3, 5, player);
    }

    @Test
    void waitingColumnsDoNotHoldBackReadyOnes() {
        useTerrain();
        server.chunksPerTick = 1;
        chunk(3, 5, false);
        chunk(8, 5, false);
        chunk(12, 5, true);
        queue(3, 5, 8, 5, 12, 5);

        player.sendNextChunk();
        assertFalse(player.usedChunks.containsKey(Level.chunkHash(8, 5)), "new subscriptions stay rate limited");
        player.sendNextChunk();
        player.sendNextChunk();

        verify(level).requestChunk(12, 5, player);
        assertEquals(List.of(Level.chunkHash(3, 5), Level.chunkHash(8, 5)), List.copyOf(player.loadQueue));
    }

    @Test
    void spawnPopulatesAheadWhileTheNearestColumnWaits() {
        useTerrain();
        player.spawned = false;
        when(level.canStartPopulation()).thenReturn(true);
        square(3, 5, false);
        square(6, 5, false);
        square(9, 5, true);
        queue(3, 5, 6, 5, 9, 5);

        player.sendNextChunk();

        verify(level).populateChunk(3, 5);
        verify(level).populateChunk(6, 5);
        verify(level, never()).requestChunk(anyInt(), anyInt(), any());
        verify(level).registerChunkLoader(player, 3, 5, false);
        verify(level, never()).registerChunkLoader(player, 6, 5, false);
        assertEquals(3, player.loadQueue.size(), "sends keep the center-out order");
    }

    @Test
    void populatingAheadStopsWhenTheQueueIsFull() {
        useTerrain();
        player.spawned = false;
        square(3, 5, false);
        square(6, 5, false);
        queue(3, 5, 6, 5);

        player.sendNextChunk();

        verify(level, never()).populateChunk(6, 5);
    }

    @Test
    void teleportPopulatesTheLandingBeforeDistantColumns() {
        useTerrain();
        when(level.canStartPopulation()).thenReturn(true);
        when(player.getChunkX()).thenReturn(3);
        when(player.getChunkZ()).thenReturn(5);
        doCallRealMethod().when(player).isLandingColumn(anyLong());
        player.teleportPosition = new Location(0, 0, 0);
        square(3, 5, false);
        square(6, 5, false);
        queue(3, 5, 5, 5, 6, 5);

        player.sendNextChunk();

        verify(level).populateChunk(3, 5);
        verify(level).populateChunk(5, 5);
        verify(level, never()).populateChunk(6, 5);
    }

    @Test
    void stopWhenNeighbourTriggersWorldSwitch() {
        useTerrain();
        var center = chunk(3, 5, true);
        center.setNeedsLegacyConnectionFix(true);
        Level destination = mock(Level.class);
        when(level.populateChunk(2, 4)).thenAnswer(call -> {
            player.level = destination;
            player.loadQueue.clear();
            return false;
        });
        player.sendNextChunk();
        assertSame(destination, player.level);
        verify(destination, never()).populateChunk(anyInt(), anyInt());
    }
}
