package cn.nukkit;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.block.PlayerBlockView;
import cn.nukkit.level.*;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.generic.serializer.NetworkChunkSerializer;
import cn.nukkit.level.format.leveldb.LevelDBProvider;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.Vector2;
import cn.nukkit.math.Vector3f;
import cn.nukkit.network.process.DataPacketManager;
import cn.nukkit.network.process.processor.common.ClientCacheBlobStatusProcessor;
import cn.nukkit.network.process.processor.common.SubChunkRequestProcessor;
import cn.nukkit.network.protocol.*;
import cn.nukkit.network.protocol.regression.PacketBridgeUtil;
import cn.nukkit.network.protocol.types.AuthInputAction;
import cn.nukkit.network.protocol.types.SubChunkRequestResult;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.Config;
import cn.nukkit.utils.XXHash64;
import cn.nukkit.utils.collection.nb.Long2ObjectNonBlockingMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.cloudburstmc.protocol.bedrock.codec.v898.Bedrock_v898;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Actual YAML reload hook, shell acceptance and incoming processors; transport/terrain boundary mocked. */
class SubChunkReloadAndReentryTest {
    private static final GameVersion VERSION = GameVersion.V1_20_0;
    private static final long HASH = Level.chunkHash(0, 0);
    @TempDir Path directory;
    @BeforeAll static void initialize() { MockServer.init(); }

    @ParameterizedTest
    @CsvSource({"V1_19_10,false,true", "V1_20_0,true,true", "V1_26_60,false,true", "V1_26_60,true,true",
            "V1_21_124_NETEASE,false,false", "V1_21_130_NETEASE,false,false",
            "V1_21_124_NETEASE,true,true", "V1_21_130_NETEASE,true,true"})
    void overlappingWorldSwitchReplacesTerrainWithoutAClientRequest(GameVersion version, boolean cache, boolean pull) throws Exception {
        Fixture f = new Fixture(directory, cache);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.player.setClientCacheSupported(cache);
        f.reload(pull, cache);
        assertEquals(pull, f.player.isSubChunkPullMode());
        assertEquals(cache, f.player.isClientBlobCacheActive());
        f.switchToDestination(true);

        byte[] terrain = f.deliverColumn();

        LevelChunkPacket replacement = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertFalse(replacement.requestSubChunks, "the old column can stay visible until a client request");
        assertFalse(replacement.cacheEnabled);
        assertArrayEquals(terrain, replacement.data);
        assertTrue(replacement.subChunkCount > 0);
        assertTrue(f.player.checkTeleportPosition(), "the full column is ready without a timeout");
    }

    private Fixture netEase898(boolean cache) throws Exception {
        Fixture f = new Fixture(directory, cache);
        f.player.gameVersion = GameVersion.V1_21_130_NETEASE;
        f.player.protocol = f.player.gameVersion.getProtocol();
        f.player.setClientCacheSupported(cache);
        return f;
    }

    private Fixture cachedColumns(GameVersion version) throws Exception {
        Fixture f = new Fixture(directory, true);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.player.setClientCacheSupported(true);
        f.prepareChunkRequests();
        return f;
    }

    private Fixture settledView(GameVersion version, long latency) throws Exception {
        Fixture f = cachedColumns(version);
        var session = mock(cn.nukkit.network.session.NetworkPlayerSession.class);
        when(session.getPing()).thenReturn(latency);
        field(f.player, "networkSession", session);
        f.player.spawned = true;
        f.player.chunkRadius = 3;
        f.networkTick(1);
        for (long index : f.player.loadQueue) f.player.usedChunks.put(index, true);
        f.player.loadQueue.clear();
        f.networkTick(2);
        assertEquals(44, f.player.usedChunks.size());
        return f;
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,0,3", "V1_21_130_NETEASE,50,3", "V1_21_124_NETEASE,240,9",
            "V1_21_130_NETEASE,270,10", "V1_21_130_NETEASE,2300,24", "V1_21_93_NETEASE,240,3", "V1_21_124,240,3"})
    void radiusGrowthGivesSlowTransfersOneRoundTripWithoutLosingTheOuterView(
            GameVersion version, long latency, int expectedTick) throws Exception {
        Fixture f = settledView(version, latency);
        f.player.setViewDistance(8);
        for (int tick = 3; tick < expectedTick; tick++) {
            f.networkTick(tick);
            assertTrue(f.player.loadQueue.isEmpty(), "expanded at tick " + tick);
            assertEquals(44, f.player.usedChunks.size());
        }
        f.networkTick(expectedTick);
        assertEquals(232 - 44, f.player.loadQueue.size());
        assertEquals(8, f.player.getViewDistance());
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,240,27", "V1_21_130_NETEASE,300,28", "V1_21_124_NETEASE,2300,42",
            "V1_21_124_NETEASE,0,2", "V1_21_130_NETEASE,50,2", "V1_21_93_NETEASE,250,2", "V1_21_130,250,2"})
    void radiusGrowthInTheTransferTickPrioritizesLandingOnSlowLinks(
            GameVersion version, long latency, int resumeTick) throws Exception {
        Fixture f = settledView(version, latency);
        f.player.setViewDistance(8);
        f.switchToDestination(true);
        assertEquals(HASH, f.player.loadQueue.firstLong());
        assertEquals(8, f.player.getViewDistance());
        if (resumeTick == 2) {
            assertEquals(232, f.player.loadQueue.size());
            return;
        }

        assertEquals(9, f.player.loadQueue.size());
        f.player.usedChunks.put(HASH, true);
        assertTrue(f.player.checkTeleportPosition());
        f.player.loadQueue.clear();
        for (int tick = 3; tick < resumeTick; tick++) {
            f.networkTick(tick);
            assertTrue(f.player.loadQueue.isEmpty(), "refilled at tick " + tick);
        }
        f.networkTick(resumeTick);
        assertEquals(232 - 9, f.player.loadQueue.size());
        assertTrue(f.player.loadQueue.contains(Level.chunkHash(8, 0)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE"})
    void radiusGrowthBeforeATransferDoesNotDelayNewTerrain(GameVersion version) throws Exception {
        Fixture f = settledView(version, 270);
        f.player.setViewDistance(8);
        f.networkTick(3);
        assertTrue(f.player.loadQueue.isEmpty());
        f.switchToDestination(true);
        assertEquals(232, f.player.loadQueue.size());
        assertEquals(HASH, f.player.loadQueue.firstLong());
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE"})
    void radiusGrowthWhileMovingOrdersTheNewCenterImmediately(GameVersion version) throws Exception {
        Fixture f = settledView(version, 270);
        f.player.setViewDistance(8);
        f.player.z = -0.5;
        f.networkTick(3);
        assertEquals(232 - 44, f.player.loadQueue.size());
        f.player.setViewDistance(1);
        f.networkTick(4);
        assertEquals(12, f.player.usedChunks.size() + f.player.loadQueue.size());
    }

    @ParameterizedTest
    @CsvSource({"V1_19_10,false", "V1_20_0,true", "V1_20_50_NETEASE,false", "V1_21_2_NETEASE,true",
            "V1_21_50_NETEASE,false", "V1_21_93_NETEASE,true", "V1_21_124_NETEASE,false", "V1_21_130,false",
            "V1_21_130_NETEASE,false", "V1_21_130_NETEASE,true", "V1_26_60,true"})
    void switchingAfterAPullShellNeverReplacesItWithAFullColumn(GameVersion version, boolean cache) throws Exception {
        Fixture f = new Fixture(directory, cache);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.player.x = 32;
        f.player.setClientCacheSupported(cache);
        f.switchToDestination(false);
        f.deliverColumn();
        assertTrue(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).requestSubChunks);

        f.player.x = 0;
        f.switchToDestination(true);
        f.deliverColumn();

        LevelChunkPacket replacement = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertTrue(replacement.requestSubChunks, "NetworkChunkInserter rejects pull-to-full replacements");
        boolean loadingInline = version == GameVersion.V1_21_124_NETEASE || version == GameVersion.V1_21_130_NETEASE;
        assertEquals(cache && !loadingInline, replacement.cacheEnabled);
        assertFalse(f.player.checkTeleportPosition());
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE"})
    void loginColumnsStayInlineUntilQueuedAndPendingTerrainDrains(GameVersion version) throws Exception {
        Fixture f = cachedColumns(version);
        f.player.chunkRadius = 3;
        assertTrue(f.player.orderChunks());
        f.sent.clear();
        byte[] payload = f.deliverColumn();
        var column = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertFalse(column.requestSubChunks);
        assertFalse(column.cacheEnabled);
        assertArrayEquals(payload, column.data);

        f.player.spawned = true;
        f.networkTick(1);
        assertFalse(f.player.loadQueue.isEmpty());
        f.sent.clear();
        f.deliverColumn();
        assertFalse(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).cacheEnabled);

        f.player.loadQueue.clear();
        long pending = Level.chunkHash(1, 0);
        f.player.usedChunks.put(pending, false);
        f.networkTick(2);
        f.sent.clear();
        f.deliverColumn();
        assertFalse(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).cacheEnabled);
        assertNull(f.player.blobCacheState);

        f.player.usedChunks.put(pending, true);
        f.networkTick(3);
        f.sent.clear();
        f.deliverColumn();
        assertTrue(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).cacheEnabled);
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE"})
    void expandingViewDoesNotLeaveNewCacheReferencesInFrontOfTheNextLanding(GameVersion version) throws Exception {
        Fixture f = cachedColumns(version);
        f.player.chunkRadius = 3;
        assertTrue(f.player.orderChunks());
        f.deliverColumn();
        f.player.spawned = true;
        f.player.loadQueue.clear();
        f.networkTick(1);
        f.sent.clear();
        f.deliverColumn();
        assertTrue(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).cacheEnabled);
        int pending = f.player.blobCacheState.getPendingSize();

        f.player.setViewDistance(8);
        f.networkTick(2);
        assertFalse(f.player.loadQueue.isEmpty());
        f.sent.clear();
        byte[] terrain = f.deliverColumn();
        var column = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertFalse(column.cacheEnabled);
        assertArrayEquals(terrain, column.data);
        assertEquals(pending, f.player.blobCacheState.getPendingSize());

        f.player.loadQueue.clear();
        f.networkTick(3);
        f.sent.clear();
        f.deliverColumn();
        assertTrue(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).cacheEnabled);
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,false", "V1_21_130_NETEASE,false", "V1_21_93_NETEASE,true",
            "V1_21_124,true", "V1_21_130,true"})
    void walkingAcrossOneBoundaryBeforeAWorldSwitchUsesTheCorrectColumnPayload(GameVersion version, boolean cached) throws Exception {
        Fixture f = cachedColumns(version);
        f.reload(false, true);
        f.player.spawned = true;
        f.player.chunkRadius = 8;
        f.player.usedChunks.clear();
        f.player.z = -129.5;
        f.networkTick(1);
        assertFalse(f.player.loadQueue.contains(HASH));
        for (long index : f.player.loadQueue) f.player.usedChunks.put(index, true);
        f.player.loadQueue.clear();
        f.networkTick(2);

        f.player.z = -127.5;
        f.networkTick(3);
        assertEquals(18, f.player.loadQueue.size());
        assertTrue(f.player.loadQueue.contains(HASH));
        f.sent.clear();
        byte[] payload = f.deliverColumn();
        var column = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertEquals(cached, column.cacheEnabled);
        assertFalse(column.requestSubChunks);
        if (!cached) {
            assertArrayEquals(payload, column.data);
            assertNull(f.player.blobCacheState);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE"})
    void sameWorldTeleportCannotBlockAnImmediateWorldSwitchWithCacheMisses(GameVersion version) throws Exception {
        Fixture f = cachedColumns(version);
        f.player.spawned = true;
        f.player.chunkRadius = 8;
        f.player.usedChunks.clear();
        f.player.z = 176.5;
        f.networkTick(1);
        assertFalse(f.player.loadQueue.contains(HASH));
        f.player.loadQueue.clear();
        f.networkTick(2);

        f.player.z = 0.5;
        f.player.teleportPosition = f.player.getLocation();
        f.networkTick(3);
        assertTrue(f.player.loadQueue.contains(HASH));
        f.sent.clear();
        byte[] terrain = f.deliverColumn();
        var first = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertFalse(first.cacheEnabled);
        assertArrayEquals(terrain, first.data);
        assertNull(f.player.blobCacheState);

        f.player.teleportPosition = null;
        f.player.loadQueue.clear();
        f.networkTick(4);
        f.sent.clear();
        f.deliverColumn();
        assertTrue(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).cacheEnabled);
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,false,false", "V1_21_130_NETEASE,false,false",
            "V1_21_124_NETEASE,true,false", "V1_21_130_NETEASE,true,false",
            "V1_21_124_NETEASE,false,true", "V1_21_130_NETEASE,false,true",
            "V1_21_124_NETEASE,true,true", "V1_21_130_NETEASE,true,true"})
    void netEaseLandingStaysCompleteThroughWorldSwitch(GameVersion version, boolean cache, boolean pull) throws Exception {
        Fixture f = new Fixture(directory, cache);
        f.reload(pull, cache);
        f.player.spawned = true;
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.player.setClientCacheSupported(cache);
        f.prepareChunkRequests();
        assertEquals(pull, f.player.isSubChunkPullMode());
        for (int round = 0; round < 3; round++) {
            if (round > 0) {
                f.switchToDestination(true);
                byte[] landing = f.deliverColumn();
                var first = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
                assertFalse(first.cacheEnabled);
                assertFalse(first.requestSubChunks);
                assertArrayEquals(landing, first.data);
                assertTrue(f.player.checkTeleportPosition());
                f.player.loadQueue.clear();
                f.networkTick(round);
                f.sent.clear();
            }
            byte[] terrain = f.deliverColumn();
            LevelChunkPacket packet = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
            assertFalse(packet.requestSubChunks);
            assertTrue(packet.subChunkCount > 0);
            assertEquals(cache, packet.cacheEnabled);
            if (cache) assertEquals(packet.subChunkCount + 1, packet.blobIds.length);
            else assertArrayEquals(terrain, packet.data);
            assertFalse(f.player.subChunkRequestState.hasPullChunks());
        }
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,false", "V1_21_124_NETEASE,true",
            "V1_21_130_NETEASE,false", "V1_21_130_NETEASE,true"})
    void netEaseFillsOnlyMissingSectionsBeforeAnyWorldSwitch(GameVersion version, boolean cache) throws Exception {
        Fixture f = cachedColumns(version);
        f.reload(true, cache, 64);
        f.player.x = -32;
        f.player.spawned = true;
        f.player.chunkRadius = 8;
        f.deliverColumn();
        var shell = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertTrue(shell.requestSubChunks);
        assertEquals(cache, shell.cacheEnabled);
        assertTrue(f.player.subChunkRequestState.hasPullChunk(HASH));
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 3);

        f.networkTick(24);
        assertTrue(f.sent.stream().noneMatch(SubChunkPacket.class::isInstance));
        f.networkTick(25);
        var entries = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .flatMap(packet -> packet.subChunks.stream()).toList();
        assertEquals(1, successfulEntries(f));
        assertTrue(entries.stream().anyMatch(e -> e.offset.y == 4 && e.result == SubChunkRequestResult.SUCCESS));
        assertTrue(entries.stream().noneMatch(e -> e.offset.y == 3));
        assertTrue(entries.stream().anyMatch(e -> e.offset.y == -4 && e.result == SubChunkRequestResult.SUCCESS_ALL_AIR));
        f.networkTick(60);
        assertEquals(1, successfulEntries(f));
    }

    private Fixture scheduledFill(GameVersion version, boolean tall) throws Exception {
        Fixture f = cachedColumns(version);
        f.reload(true, false, 64);
        f.player.spawned = true;
        f.player.chunkRadius = 8;
        f.terrain.setGenerated();
        if (tall) f.terrain.setBlock(0, 312, 0, BlockID.STONE);
        f.sendShell();
        return f;
    }

    private static void publishStructure(Fixture f) {
        doReturn(null).when(f.level).getChunkIfLoaded(anyInt(), anyInt());
        doReturn(f.terrain).when(f.level).getChunkIfLoaded(0, 0);
        doReturn(Map.of(1, f.player)).when(f.level).getChunkPlayers(0, 0);
        f.terrain.setPopulated();
        var edits = new GeneratedEdits();
        BaseFullChunk.runGeneration(edits,
                () -> f.terrain.setBlock(0, 64, 0, BlockID.PLANKS));
        assertFalse(edits.isEmpty());
        ChunkLifecycleFixture.publishGeneratedEdits(f.level, edits);
        assertTrue(f.sent.stream().anyMatch(UpdateSubChunkBlocksPacket.class::isInstance));
    }

    private static void runPending(List<Runnable> workers) {
        while (!workers.isEmpty()) workers.remove(0).run();
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_26_70", "V1_21_130_NETEASE"})
    void shorterWorldDoesNotWaitForSectionsAboveItsCeiling(GameVersion version) throws Exception {
        Fixture f = scheduledFill(version, true);
        var state = f.player.subChunkRequestState;
        state.completeOutstandingOffsets(HASH, 1, 19);
        f.switchToDestination(true);
        f.level.setDimensionData(new DimensionData(0, -64, 127));
        f.terrain.setBlock(0, 312, 0, BlockID.AIR);
        f.sendShell();

        f.networkTick(26);
        assertEquals(1, successfulEntries(f));
        assertEquals(0, state.inFlightOffsetCount());
        assertTrue(state.isColumnDataReady(HASH, 26, 200), "All sections in the new world have arrived");
    }

    @ParameterizedTest
    @CsvSource({"V1_26_70,false", "V1_26_70,true", "V1_21_130_NETEASE,false", "V1_21_130_NETEASE,true"})
    void clientSharesAFillEvenAfterTerrainChanges(GameVersion version, boolean edited) throws Exception {
        Fixture f = scheduledFill(version, false);
        var workers = captureSerialization(f);
        f.networkTick(25);
        assertEquals(1, workers.size());
        if (edited) {
            runPending(workers);
            publishStructure(f);
            f.networkTick(26);
            assertEquals(0, successfulEntries(f), "An outdated snapshot must not reach the client");
            assertEquals(1, workers.size(), "The retry must already be in flight when the client requests it");
        }

        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        for (int tick = 27; tick <= 31; tick++) {
            runPending(workers);
            f.networkTick(tick);
        }

        assertEquals(0, f.player.subChunkRequestState.inFlightOffsetCount());
        var centers = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .filter(p -> p.subChunks.stream().anyMatch(e -> e.result == SubChunkRequestResult.SUCCESS))
                .map(p -> p.centerPosition.y).toList();
        assertEquals(List.of(4), centers, "The in-flight fill should use the client's request center once");
    }

    private static List<Runnable> queuePullsDuringFillRetry(Fixture f, int queued, boolean joined) throws Exception {
        var workers = captureSerialization(f);
        f.networkTick(25);
        assertEquals(1, workers.size());
        runPending(workers);
        var handle = new PlayerHandle(f.player);
        if (joined) SubChunkRequestProcessor.INSTANCE.handle(handle, f.request());
        publishStructure(f);

        var state = f.player.subChunkRequestState;
        assertTrue(state.hasCompletions());
        for (int i = 0; i < queued; i++) {
            var other = f.request();
            other.subChunkPosition = new BlockVector3(1 + i % 4, i / 16 - 4, i / 4 % 4);
            other.positionOffsets.add(new BlockVector3());
            SubChunkRequestProcessor.INSTANCE.handle(handle, other);
        }
        assertEquals(queued, state.deferredPacketCount());
        f.networkTick(26);
        return workers;
    }

    @ParameterizedTest
    @CsvSource({"V1_26_70,255,false", "V1_26_70,256,false", "V1_26_70,256,true",
            "V1_21_130_NETEASE,255,false", "V1_21_130_NETEASE,256,false", "V1_21_130_NETEASE,256,true"})
    void staleFillSurvivesAFullClientRequestQueue(GameVersion version, int queued, boolean joined) throws Exception {
        Fixture f = scheduledFill(version, false);
        var state = f.player.subChunkRequestState;
        var workers = queuePullsDuringFillRetry(f, queued, joined);
        for (int tick = 27; tick <= 45; tick++) {
            runPending(workers);
            f.networkTick(tick);
        }

        assertFalse(state.hasDeferred());
        assertFalse(state.hasCompletions());
        assertEquals(0, state.inFlightOffsetCount());
        assertAll(() -> assertEquals(1, successfulEntries(f), "The original column still needs a complete section"),
                () -> assertTrue(state.isColumnDataReady(HASH, 45, 200), "The original column never became ready"));
        var target = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .filter(p -> p.centerPosition.x == 0 && p.centerPosition.z == 0)
                .filter(p -> p.subChunks.stream().anyMatch(e -> e.offset.y + p.centerPosition.y == 4)).toList();
        assertEquals(1, target.size());
        assertEquals(joined ? 4 : 0, target.get(0).centerPosition.y);
    }

    @ParameterizedTest
    @ValueSource(ints = {255, 256})
    void replacementRejectsAPullThatJoinedABackpressuredFill(int queued) throws Exception {
        Fixture f = scheduledFill(GameVersion.V1_26_70, false);
        var workers = queuePullsDuringFillRetry(f, queued, true);
        f.player.onChunkChanged(f.terrain);
        f.sendShell();
        for (int tick = 27; tick <= 30; tick++) {
            runPending(workers);
            f.networkTick(tick);
        }

        var results = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .filter(p -> p.centerPosition.equals(new BlockVector3(0, 4, 0)))
                .flatMap(p -> p.subChunks.stream()).map(e -> e.result).toList();
        assertEquals(List.of(SubChunkRequestResult.CHUNK_NOT_FOUND), results);
        assertFalse(f.player.subChunkRequestState.isColumnDataReady(HASH, 30, 200));
        assertEquals(0, f.player.subChunkRequestState.inFlightOffsetCount());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deferredBlobsAreOnlyPinnedForTheSentSnapshot(boolean edited) throws Exception {
        Fixture f = cachedColumns(GameVersion.V1_26_70);
        f.reload(true, true, 64);
        f.terrain.setGenerated();
        f.sendShell();
        f.player.spawned = true;
        f.player.chunkRadius = 8;
        f.sent.clear();
        var store = f.server.getClientCacheBlobStore();
        var cache = new PlayerBlobCacheState(store, 64);
        field(f.player, "blobCacheState", cache);
        var flow = f.player.subChunkRequestState;
        var workers = captureSerialization(f);
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        assertEquals(1, workers.size());
        runPending(workers);
        flow.accountResponseBytes(1, flow.remainingResponseBytes(1) - 1);
        f.networkTick(1);
        assertEquals(0, successfulEntries(f));
        assertTrue(flow.hasCompletions());
        assertEquals(0, cache.getPendingSize(), "A deferred entry cannot be acknowledged");
        assertEquals(0, store.pinnedByteSize());

        if (edited) publishStructure(f);
        for (int tick = 2; tick <= 4; tick++) {
            f.networkTick(tick);
            runPending(workers);
        }

        assertEquals(1, successfulEntries(f));
        var hashes = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .flatMap(p -> p.subChunks.stream()).filter(e -> e.hasBlobId).map(e -> e.blobId).toList();
        assertEquals(1, hashes.size());
        hashes.forEach(cache::resolve);
        int pending = cache.getPendingSize();
        long pinned = store.pinnedByteSize();
        f.networkTick(1203);
        assertEquals(0, cache.getPendingSize(), "Unacknowledged hashes must expire");
        assertEquals(0, store.pinnedByteSize());
        assertAll(() -> assertEquals(0, pending, "The client acknowledged every advertised hash"),
                () -> assertEquals(0, pinned, "The discarded snapshot must not hold a pin"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_26_70", "V1_21_130_NETEASE"})
    void temporaryAirCannotCompleteAReplacementDuringLookup(GameVersion version) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.reload(true, false, 64);
        f.sendShell();
        var state = f.player.subChunkRequestState;
        state.completeOutstandingOffsets(HASH, 1, 4);
        f.switchToDestination(true);
        f.player.usedChunks.put(HASH, false);
        assertFalse(state.hasSentColumn(HASH));
        assertTrue(f.player.needsPullChunkReplacement(HASH));
        assertEquals(BlockID.STONE, f.terrain.getBlockId(0, 64, 0));

        // 模拟自定义提供器读取第二列时，同步发出第一列的真实列头。
        // Simulate a custom provider sending the first real shell during the second lookup.
        doAnswer(call -> {
            f.sendShell();
            return null;
        }).when(f.level).getChunkIfLoaded(1, 0);
        var request = f.request();
        request.positionOffsets.add(new BlockVector3());
        request.positionOffsets.add(new BlockVector3(1, 0, 0));
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), request);

        assertTrue(state.hasPullChunk(HASH));
        var reply = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .flatMap(p -> p.subChunks.stream()).filter(e -> e.offset.x == 0).findFirst().orElseThrow();
        assertAll(() -> assertEquals(SubChunkRequestResult.CHUNK_NOT_FOUND, reply.result),
                () -> assertFalse(state.isColumnDataReady(HASH, 3, 200), "The new shell has not received terrain"));
    }

    @ParameterizedTest
    @CsvSource({"V1_26_70,255", "V1_26_70,256", "V1_21_130_NETEASE,255", "V1_21_130_NETEASE,256"})
    void staleFillSurvivesAFullQueueOfServerFills(GameVersion version, int queued) throws Exception {
        Fixture f = scheduledFill(version, false);
        f.player.chunkRadius = 16;
        var state = f.player.subChunkRequestState;
        var workers = captureSerialization(f);
        // 让其他列在目标列的旧应答出队前一同到期。
        // Other fills become due just before the outdated answer is drained.
        doReturn(1).when(f.server).getTick();
        for (int i = 0; i < queued; i++) {
            int x = i % 16 - 8;
            int z = i / 16 - 8;
            if (x == 0 && z == 0) x = 8;
            long column = Level.chunkHash(x, z);
            var shell = new LevelChunkPacket();
            shell.chunkX = x;
            shell.chunkZ = z;
            shell.requestSubChunks = true;
            shell.subChunkLimit = 1;
            shell.data = new byte[]{0};
            f.player.usedChunks.put(column, false);
            f.player.sendChunk(x, z, shell);
            assertTrue(state.hasPullChunk(column));
        }
        f.networkTick(25);
        assertEquals(1, workers.size());
        runPending(workers);
        publishStructure(f);
        doAnswer(call -> LevelDBChunk.getEmptyChunk(call.getArgument(0), call.getArgument(1), f.terrain.getProvider()))
                .when(f.level).getChunkIfLoaded(anyInt(), anyInt());
        doReturn(f.terrain).when(f.level).getChunkIfLoaded(0, 0);
        for (int tick = 26; tick <= 55; tick++) {
            f.networkTick(tick);
            runPending(workers);
        }

        assertFalse(state.hasDeferred());
        assertFalse(state.hasCompletions());
        assertEquals(0, state.inFlightOffsetCount());
        long others = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .filter(p -> p.centerPosition.x != 0 || p.centerPosition.z != 0).count();
        assertEquals(queued, others);
        assertAll(() -> assertEquals(1, successfulEntries(f), "The client never requested this section"),
                () -> assertTrue(state.isColumnDataReady(HASH, 55, 200), "The original column never became ready"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void onlyAnAcceptedPullReplacesThePlayersSurface(boolean empty) throws Exception {
        Fixture f = scheduledFill(GameVersion.V1_26_70, false);
        f.enableBlockUpdates();
        var view = f.player.getBlockView();
        var cancelFirst = new java.util.concurrent.atomic.AtomicBoolean(true);
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof SubChunkPacket && cancelFirst.getAndSet(false)) event.setCancelled();
        });
        var request = f.request();
        if (empty) request.subChunkPosition.y++;
        var cell = Block.get(Block.AIR, 0, f.level, 1, request.subChunkPosition.y << 4, 0);
        var stone = new UpdateBlockPacket();
        stone.x = 1;
        stone.y = cell.getFloorY();
        stone.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(f.player.gameVersion, Block.STONE, 0);
        assertTrue(f.player.dataPacket(stone));
        assertEquals(Block.STONE, view.forCollision(cell).getId());

        PlayerHandle handle = new PlayerHandle(f.player);
        SubChunkRequestProcessor.INSTANCE.handle(handle, request);
        assertFalse(cancelFirst.get());
        assertEquals(Block.STONE, view.forCollision(cell).getId());
        SubChunkRequestProcessor.tickRequests(handle);
        assertEquals(Block.AIR, view.forCollision(cell).getId());
        var response = (SubChunkPacket) f.sent.get(f.sent.size() - 1);
        assertEquals(empty ? SubChunkRequestResult.SUCCESS_ALL_AIR : SubChunkRequestResult.SUCCESS,
                response.subChunks.get(0).result);
        assertTrue(f.player.dataPacket(stone));
        assertTrue(f.player.dataPacket(response));
        assertEquals(Block.STONE, view.forCollision(cell).getId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void latePullAfterAnEarlyFillDoesNotReplaceTheSameSectionTwice(boolean empty) throws Exception {
        Fixture f = scheduledFill(GameVersion.V1_26_70, false);
        f.enableBlockUpdates();
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof UpdateBlockPacket) event.setCancelled();
        });
        f.networkTick(25);
        int y = empty ? 48 : 64;
        Block stone = Block.get(Block.STONE, 0, f.level, 1, y, 0);
        assertTrue(f.level.setBlock(stone, stone, false, false));
        f.level.sendBlocks(f.player, new Block[]{stone}, UpdateBlockPacket.FLAG_ALL);
        var view = f.player.getBlockView();
        assertEquals(Block.AIR, view.forCollision(stone).getId());

        var request = f.request();
        request.subChunkPosition.y = y >> 4;
        long count = successfulEntries(f);
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), request);
        f.networkTick(26);
        assertEquals(count + 1, successfulEntries(f), "the late request must still receive a reply");
        assertEquals(Block.AIR, view.forCollision(stone).getId());

        f.sendShell();
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), request);
        f.networkTick(27);
        assertEquals(Block.STONE, view.forCollision(stone).getId(), "a new shell permits replacement");
    }

    @ParameterizedTest
    @CsvSource({"V1_21_130_NETEASE,1", "V1_26_70,0"})
    void updatesAcceptedBeforeTheFirstSectionMatchTheClient(GameVersion version, int expected) throws Exception {
        Fixture f = scheduledFill(version, false);
        f.enableBlockUpdates();
        var view = f.player.getBlockView();
        Block direct = Block.get(Block.STONE, 0, f.level, 1, 64, 0);
        Block fake = Block.get(Block.STONE, 0, f.level, 2, 64, 0);
        Block deferred = Block.get(Block.STONE, 0, f.level, 3, 64, 0);
        f.useNativePacketEvents(event -> {
            if (!(event.getPacket() instanceof SubChunkPacket)) return;
            assertTrue(f.level.setBlock(direct, direct, true, false));
            f.level.sendBlocks(f.player, new Block[]{fake}, UpdateBlockPacket.FLAG_ALL);
            assertTrue(f.level.setBlock(deferred, deferred, false, false));
        });
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        assertEquals(1, successfulEntries(f));
        var air = Block.get(Block.AIR, 0, f.level, 2, 64, 0);
        assertAll(() -> assertEquals(expected, view.forCollision(direct).getId()),
                () -> assertEquals(expected, view.forCollision(air).getId()),
                () -> assertEquals(Block.AIR, view.forCollision(deferred).getId()));
    }

    @ParameterizedTest
    @CsvSource({"V1_26_70,false,true", "V1_26_70,false,false", "V1_26_70,true,false", "V1_19_10,false,false"})
    void queuedPullUsesTheBlockAtSerializationTime(GameVersion version, boolean cache, boolean editBeforeWorker) throws Exception {
        Fixture f = scheduledFill(version, false);
        if (cache) f.reload(true, true, 64);
        f.enableBlockUpdates();
        f.useNativePacketEvents(event -> {});
        var workers = captureSerialization(f);
        var handle = new PlayerHandle(f.player);
        SubChunkRequestProcessor.INSTANCE.handle(handle, f.request());
        assertEquals(1, workers.size());
        if (!editBeforeWorker) workers.get(0).run();
        Block stone = Block.get(Block.STONE, 0, f.level, 1, 64, 0);
        assertTrue(f.level.setBlock(stone, stone, true, false));
        if (editBeforeWorker) workers.get(0).run();
        SubChunkRequestProcessor.tickRequests(handle);
        assertEquals(1, successfulEntries(f));
        var response = (SubChunkPacket) f.sent.get(f.sent.size() - 1);
        assertEquals(cache, response.subChunks.get(0).hasBlobId);
        var view = f.player.getBlockView();
        assertEquals(editBeforeWorker ? Block.STONE : Block.AIR, view.forCollision(stone).getId());
        f.level.sendBlocks(f.player, new Block[]{stone}, UpdateBlockPacket.FLAG_ALL);
        assertEquals(Block.STONE, view.forCollision(stone).getId());
        assertFalse(view.hasOverrides());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aPendingSectionKeepsItsSerializedWaterLayer(boolean wasWet) throws Exception {
        Fixture f = scheduledFill(GameVersion.V1_26_70, false);
        f.enableBlockUpdates();
        doReturn(1).when(f.terrain.getProvider()).getMaximumLayer();
        if (wasWet) f.terrain.setBlockAtLayer(3, 68, 7, 1, Block.WATER, 0);
        var block = Block.get(Block.AIR, 0, f.level, 3, 68, 7);
        var extra = Block.get(wasWet ? Block.AIR : Block.WATER, 0, block, 1);
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof SubChunkPacket) {
                assertTrue(f.level.setBlock(extra, 1, extra, true, false));
            }
        });
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        assertEquals(1, successfulEntries(f));
        var view = f.player.getBlockView();
        assertEquals(wasWet ? Block.WATER : Block.AIR, view.fluidAt(block));
        f.level.sendBlocks(new Player[]{f.player}, new Block[]{extra}, UpdateBlockPacket.FLAG_ALL, 1);
        assertEquals(extra.getId(), view.fluidAt(block));
        assertFalse(view.hasOverrides());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void pullTracksTheBytesWhenAnEditRacesTheSectionRead(boolean beforeRead) throws Exception {
        Fixture f = scheduledFill(GameVersion.V1_26_70, false);
        f.enableBlockUpdates();
        f.useNativePacketEvents(event -> {});
        var section = spy(f.terrain.getSection(4));
        f.terrain.setSection(4, section);
        var workers = captureSerialization(f);
        var handle = new PlayerHandle(f.player);
        Block stone = Block.get(Block.STONE, 0, f.level, 1, 64, 0);
        var expected = new AtomicReference<byte[]>();
        doAnswer(call -> {
            if (beforeRead) assertTrue(f.level.setBlock(stone, stone, true, false));
            call.callRealMethod();
            expected.set(call.getArgument(1, BinaryStream.class).getBuffer());
            if (!beforeRead) assertTrue(f.level.setBlock(stone, stone, true, false));
            return null;
        }).when(section).writeTo(eq(f.player.gameVersion), any(), anyBoolean());

        SubChunkRequestProcessor.INSTANCE.handle(handle, f.request());
        workers.get(0).run();
        SubChunkRequestProcessor.tickRequests(handle);

        var response = (SubChunkPacket) f.sent.get(f.sent.size() - 1);
        assertEquals(SubChunkRequestResult.SUCCESS, response.subChunks.get(0).result);
        assertArrayEquals(expected.get(), response.subChunks.get(0).data);
        assertEquals(Block.STONE, f.terrain.getBlockId(1, 64, 0));
        assertEquals(beforeRead ? Block.STONE : Block.AIR, f.player.getBlockView().forCollision(stone).getId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void queuedColumnUsesTheBlockAtSerializationTime(boolean batch) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.prepareChunkRequests();
        f.reload(false, false);
        f.server.cacheChunks = batch;
        f.enableBlockUpdates();
        f.useNativePacketEvents(event -> {});
        f.player.usedChunks.put(HASH, false);
        f.player.subChunkRequestState.onColumnSent(HASH, 0, false);
        f.level.requestChunk(0, 0, f.player);
        f.inFlight.putAll(f.pending);
        f.pending.clear();
        GameVersion version = f.player.getGameVersion();
        var protocols = new ObjectOpenHashSet<>(List.of(version));
        var owner = f.level.captureChunkRequestOwner(protocols, 0, 0);
        long stamp = f.terrain.getChanges();
        owner.captureBlockChanges(f.terrain);
        Block stone = Block.get(Block.STONE, 0, f.level, 1, 64, 0);
        NetworkChunkSerializer.serialize(protocols, f.terrain.cloneForChunkSending(), result -> {
            assertTrue(f.level.setBlock(stone, stone, true, false));
            f.terrain.setChanged(false);
            f.level.chunkRequestCallback(version, stamp, 0, 0, result.getSubchunks(), result.getStream().getBuffer(),
                    result.getSubChunkBlobs(), result.getBiomes(), result.getBlockEntities(), 0L, owner);
        }, false, f.level.getDimensionData(), false);

        assertEquals(Boolean.TRUE, f.player.usedChunks.get(HASH));
        assertEquals(batch ? BatchPacket.class : LevelChunkPacket.class, f.sent.get(f.sent.size() - 1).getClass());
        var view = f.player.getBlockView();
        assertEquals(Block.AIR, view.forCollision(stone).getId());
        f.level.sendBlocks(f.player, new Block[]{stone}, UpdateBlockPacket.FLAG_ALL);
        assertEquals(Block.STONE, view.forCollision(stone).getId());
        assertFalse(view.hasOverrides());
        assertNull(f.terrain.getChunkPacket(version), "saving the chunk must not make an old batch cacheable again");
    }

    @Test
    void aCachedColumnKeepsTheSameSnapshotForBothRecipients() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.reload(false, false);
        f.prepareChunkRequests();
        f.enableBlockUpdates();
        f.terrain.setChunkPacket(VERSION, new BatchPacket());
        doReturn(f.terrain).when(f.level).getChunk(0, 0);
        Block stone = Block.get(Block.STONE, 0, f.level, 1, 64, 0);
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof BatchPacket && f.terrain.getBlockId(1, 64, 0) == Block.AIR) {
                assertTrue(f.level.setBlock(stone, stone, true, false));
            }
        });
        Player peer = f.secondViewer(VERSION);
        f.level.requestChunk(0, 0, f.player);
        f.level.requestChunk(0, 0, peer);
        ChunkLifecycleFixture.invokeProcessChunkRequest(f.level);

        assertEquals(2, f.sent.stream().filter(BatchPacket.class::isInstance).count());
        assertEquals(Block.STONE, f.terrain.getBlockId(1, 64, 0));
        assertEquals(Block.AIR, f.player.getBlockView().forCollision(stone).getId());
        assertEquals(Block.AIR, peer.getBlockView().forCollision(stone).getId());
    }

    @Test
    void synchronousProtocolsReadTheLiveColumnSeparately() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.reload(false, false);
        f.prepareChunkRequests();
        f.enableBlockUpdates();
        Block stone = Block.get(Block.STONE, 0, f.level, 1, 64, 0);
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof LevelChunkPacket && event.getPlayer() == f.player) {
                assertTrue(f.level.setBlock(stone, stone, false, false));
            }
        });
        Player peer = f.secondViewer(GameVersion.V1_26_70);
        f.level.requestChunk(0, 0, f.player);
        f.level.requestChunk(0, 0, peer);
        f.inFlight.putAll(f.pending);
        f.pending.clear();
        var provider = (LevelDBProvider) f.terrain.getProvider();
        field(provider, "level", f.level);
        doReturn(f.server).when(provider).getServer();
        doReturn(f.terrain).when(provider).getChunk(0, 0, false);
        var protocols = new ObjectLinkedOpenHashSet<>(List.of(VERSION, peer.gameVersion));
        doCallRealMethod().when(provider).requestChunkTask(protocols, 0, 0, 0L);
        provider.requestChunkTask(protocols, 0, 0, 0L);

        assertEquals(2, f.sent.size());
        assertEquals(Block.STONE, f.terrain.getBlockId(1, 64, 0));
        assertEquals(Block.AIR, f.player.getBlockView().forCollision(stone).getId());
        assertEquals(Block.STONE, peer.getBlockView().forCollision(stone).getId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"pull", "full", "batch"})
    void sendListenerEditsCannotChangeAnAlreadySerializedSurface(String delivery) throws Exception {
        Fixture f = delivery.equals("pull") ? scheduledFill(GameVersion.V1_26_70, false) : new Fixture(directory, false);
        f.enableBlockUpdates();
        var view = f.player.getBlockView();
        Block stone = Block.get(Block.STONE, 0, f.level, 1, 64, 0);
        Block deferred = Block.get(Block.STONE, 0, f.level, 2, 64, 0);
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof UpdateBlockPacket update) {
                if (update.x == 2) event.setCancelled();
                return;
            }
            assertTrue(f.level.setBlock(stone, stone, true, false));
            assertEquals(Block.STONE, view.forCollision(stone).getId());
            assertTrue(f.level.setBlock(deferred, deferred, false, false));
            assertEquals(Block.AIR, view.forCollision(deferred).getId());
        });
        if (delivery.equals("pull")) {
            SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        } else {
            var column = new LevelChunkPacket();
            column.data = new byte[0];
            f.player.sendChunk(0, 0, delivery.equals("batch") ? new BatchPacket() : column);
        }
        assertEquals(Block.STONE, f.terrain.getBlockId(1, 64, 0));
        assertEquals(Block.AIR, view.forCollision(stone).getId());
        f.level.sendBlocks(f.player, new Block[]{stone, deferred}, UpdateBlockPacket.FLAG_ALL);
        assertEquals(Block.STONE, view.forCollision(stone).getId());
        assertEquals(Block.AIR, view.forCollision(deferred).getId());
    }

    @ParameterizedTest
    @CsvSource({"V1_21_130_NETEASE,250,30", "V1_26_70,500,35", "V1_26_70,2000,35"})
    void slowFirstPullGetsOneBoundedRoundTripBeforeTheFallback(
            GameVersion version, long ping, int deadline) throws Exception {
        Fixture f = scheduledFill(version, false);
        var session = mock(cn.nukkit.network.session.NetworkPlayerSession.class);
        when(session.getPing()).thenReturn(ping);
        field(f.player, "networkSession", session);

        f.networkTick(25);
        f.networkTick(deadline - 1);
        assertEquals(0, successfulEntries(f));
        f.networkTick(deadline);
        assertEquals(1, successfulEntries(f), "a missing pull must still be filled before the teleport timeout");
    }

    @Test
    void slowLinkDoesNotFillASectionTwiceWhenTheFirstPullArrivesDuringTheGracePeriod() throws Exception {
        Fixture f = scheduledFill(GameVersion.V1_26_70, true);
        var session = mock(cn.nukkit.network.session.NetworkPlayerSession.class);
        when(session.getPing()).thenReturn(500L);
        field(f.player, "networkSession", session);

        f.networkTick(25);
        f.networkTick(30);
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        assertEquals(1, successfulEntries(f));
        f.networkTick(31);
        assertEquals(2, successfulEntries(f), "the first pull unblocks other missing sections");
        f.networkTick(45);
        assertEquals(2, successfulEntries(f));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void refreshWaitsForInFlightPullWithoutBlockingOtherColumns(boolean delivered) throws Exception {
        Fixture f = scheduledFill(GameVersion.V1_26_70, true);
        var neighbour = (LevelChunkPacket) f.sent.get(0).clone();
        neighbour.chunkX = 1;
        doReturn(f.terrain).when(f.level).getChunkIfLoaded(1, 0);
        f.player.sendChunk(1, 0, neighbour);
        var state = f.player.subChunkRequestState;
        state.addOutstandingOffsets(HASH, 1);

        f.networkTick(25);

        assertEquals(2, successfulEntries(f));
        assertTrue(f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .allMatch(packet -> packet.centerPosition.x == 1));
        f.sent.clear();
        if (delivered) state.completeOutstandingOffsets(HASH, 1, 4);
        else state.releaseOutstandingOffsets(HASH, 1, 4);
        f.networkTick(26);

        assertEquals(delivered ? 1 : 2, successfulEntries(f));
        assertTrue(f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .flatMap(packet -> packet.subChunks.stream()).anyMatch(entry -> entry.offset.y == 19
                        && entry.result == SubChunkRequestResult.SUCCESS));
    }

    @Test
    void refreshDoesNotRaceTheFirstPullQueuedForProcessing() throws Exception {
        Fixture f = scheduledFill(GameVersion.V1_21_130_NETEASE, true);
        var state = f.player.subChunkRequestState;
        int reserved = state.acquireInFlightOffsets(PlayerSubChunkRequestState.MAX_IN_FLIGHT_OFFSETS);
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        assertEquals(1, state.deferredPacketCount());
        state.releaseInFlightOffsets(reserved);

        f.networkTick(25);
        f.networkTick(26);

        assertEquals(2, successfulEntries(f));
        assertFalse(state.hasDeferred());
        assertEquals(0, state.inFlightOffsetCount());
    }

    @ParameterizedTest
    @ValueSource(strings = {"clientQueued", "fillQueued", "fillInFlight"})
    void lowerSectionSharesTheFillAfterAHigherSectionWasAnswered(String order) throws Exception {
        Fixture f = scheduledFill(GameVersion.V1_21_130_NETEASE, true);
        PlayerHandle handle = new PlayerHandle(f.player);
        var upper = f.request();
        upper.subChunkPosition.y = 19;
        SubChunkRequestProcessor.INSTANCE.handle(handle, upper);
        assertEquals(1, successfulEntries(f));

        var workers = captureSerialization(f);
        var state = f.player.subChunkRequestState;
        int reserved = order.equals("fillInFlight") ? 0
                : state.acquireInFlightOffsets(PlayerSubChunkRequestState.MAX_IN_FLIGHT_OFFSETS);
        if (order.equals("clientQueued")) SubChunkRequestProcessor.INSTANCE.handle(handle, f.request());
        f.networkTick(25);
        if (!order.equals("clientQueued")) SubChunkRequestProcessor.INSTANCE.handle(handle, f.request());
        state.releaseInFlightOffsets(reserved);
        for (int tick = 26; tick <= 29; tick++) {
            workers.forEach(Runnable::run);
            workers.clear();
            f.networkTick(tick);
        }

        assertEquals(2, successfulEntries(f));
        assertEquals(0, state.inFlightOffsetCount());
        assertFalse(state.hasDeferred());
    }

    @ParameterizedTest
    @CsvSource({"false,false", "true,false", "false,true", "true,true"})
    void firstPullSharesAnUnsentFillAndSurvivesCancellation(boolean completed, boolean cancel) throws Exception {
        Fixture f = scheduledFill(GameVersion.V1_21_130_NETEASE, false);
        var cancelOnce = new java.util.concurrent.atomic.AtomicBoolean(cancel);
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof SubChunkPacket packet && packet.centerPosition.y == 4
                    && cancelOnce.getAndSet(false)) event.setCancelled();
        });
        var workers = captureSerialization(f);
        f.networkTick(25);
        assertEquals(1, workers.size());
        if (completed) workers.remove(0).run();

        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        for (int tick = 26; tick <= 28; tick++) {
            workers.forEach(Runnable::run);
            workers.clear();
            f.networkTick(tick);
        }

        assertFalse(cancelOnce.get());
        assertEquals(1, successfulEntries(f));
        assertTrue(f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .anyMatch(packet -> packet.centerPosition.y == 4 && packet.subChunks.stream()
                        .anyMatch(entry -> entry.offset.y == 0 && entry.result == SubChunkRequestResult.SUCCESS)));
        assertEquals(0, f.player.subChunkRequestState.inFlightOffsetCount());
        assertFalse(f.player.subChunkRequestState.hasDeferred());
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        workers.forEach(Runnable::run);
        f.networkTick(29);
        assertEquals(2, successfulEntries(f), "a new pull after delivery still needs an answer");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void replacementShellDoesNotJoinAnOldFillAtTheSameCoordinates(boolean joined) throws Exception {
        Fixture f = scheduledFill(GameVersion.V1_21_130_NETEASE, false);
        var workers = captureSerialization(f);
        f.networkTick(25);
        assertEquals(1, workers.size());
        PlayerHandle handle = new PlayerHandle(f.player);
        if (joined) SubChunkRequestProcessor.INSTANCE.handle(handle, f.request());
        assertEquals(1, workers.size());

        f.player.onChunkChanged(f.terrain);
        f.sendShell();
        SubChunkRequestProcessor.INSTANCE.handle(handle, f.request());
        assertEquals(2, workers.size());
        workers.remove(0).run();
        f.networkTick(26);
        assertEquals(0, successfulEntries(f), "the old snapshot must not satisfy the new request");
        assertEquals(joined ? 1 : 0, failedEntries(f), "only a client pull on the old shell needs a failure");

        workers.remove(0).run();
        f.networkTick(27);
        assertEquals(1, successfulEntries(f));
        assertEquals(joined ? 1 : 0, failedEntries(f));
        assertEquals(0, f.player.subChunkRequestState.inFlightOffsetCount());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 3})
    void replacementShellRetiresQueuedFillBeforeItCanAnswerForNewTerrain(int allowance) throws Exception {
        Fixture f = scheduledFill(GameVersion.V1_26_70, false);
        var state = f.player.subChunkRequestState;
        int reserved = state.acquireInFlightOffsets(PlayerSubChunkRequestState.MAX_IN_FLIGHT_OFFSETS - allowance);
        f.networkTick(25);
        var request = f.request();
        request.subChunkPosition.x = -2;
        request.positionOffsets.add(new BlockVector3(2, 0, 0));
        request.positionOffsets.add(new BlockVector3(2, -1, 0));
        PlayerHandle handle = new PlayerHandle(f.player);
        SubChunkRequestProcessor.INSTANCE.handle(handle, request);
        f.player.onChunkChanged(f.terrain);
        f.sendShell();
        SubChunkRequestProcessor.INSTANCE.handle(handle, f.request());
        state.releaseInFlightOffsets(reserved);

        f.networkTick(26);
        f.networkTick(27);

        assertEquals(1, successfulEntries(f));
        var failures = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .filter(packet -> packet.centerPosition.x == -2).toList();
        assertEquals(1, failures.size());
        assertTrue(failures.get(0).subChunks.stream().allMatch(e -> e.result == SubChunkRequestResult.CHUNK_NOT_FOUND));
        assertEquals(List.of(new BlockVector3(2, -1, 0), new BlockVector3(2, 0, 0)),
                failures.get(0).subChunks.stream().map(e -> e.offset).toList());
        assertFalse(state.hasDeferred());
        assertEquals(0, state.inFlightOffsetCount());
    }

    private Fixture queuedFill(boolean parallel) throws Exception {
        Fixture f = scheduledFill(GameVersion.V1_26_70, false);
        doReturn(parallel).when(f.level).isParallelTickEnabled();
        doReturn(true).when(f.level).isOwnThread();
        doReturn(!parallel).when(f.server).isPrimaryThread();
        doReturn(true).when(f.player).isNetworkReady();
        var state = f.player.subChunkRequestState;
        state.accountSpentEntries(25, 64);
        f.networkTick(25);
        assertEquals(1, state.deferredPacketCount());
        assertTrue(state.deferredOffsetCount() > 3);
        return f;
    }

    @ParameterizedTest
    @CsvSource({"false,0", "false,-2", "true,0", "true,-2"})
    void explicitPullSurvivesInvalidationDuringSynchronousFill(boolean parallel, int clientX) throws Exception {
        Fixture f = queuedFill(parallel);
        f.server.asyncChunkSending = false;
        doReturn(null).when(f.level).getAsyncChuckExecutor();
        var state = f.player.subChunkRequestState;
        var original = state.columnReceipt(HASH);
        assertNotNull(original);
        int queued = state.deferredOffsetCount();
        var pull = f.request();
        pull.subChunkPosition = new BlockVector3(clientX, 0, 0);
        pull.positionOffsets.add(new BlockVector3(-clientX, 4, 0));
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), pull);
        assertEquals(queued, state.deferredOffsetCount(), "the pull joined the existing fill");

        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof SubChunkPacket && state.columnReceipt(HASH) == original) {
                f.player.onChunkChanged(f.terrain);
            }
        });
        // The listener runs before the tail containing section 4 is requeued.
        state.accountSpentEntries(26, 61);
        f.networkTick(26);
        assertNull(state.columnReceipt(HASH));
        f.sendShell();
        var replacement = state.columnReceipt(HASH);
        assertNotNull(replacement);
        f.networkTick(27);
        f.networkTick(28);

        assertSame(replacement, state.columnReceipt(HASH));
        var results = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .filter(packet -> packet.centerPosition.equals(new BlockVector3(clientX, 0, 0)))
                .flatMap(packet -> packet.subChunks.stream())
                .filter(entry -> entry.offset.equals(new BlockVector3(-clientX, 4, 0)))
                .map(entry -> entry.result).toList();
        assertEquals(List.of(SubChunkRequestResult.CHUNK_NOT_FOUND), results);
        assertEquals(1, failedEntries(f), "unrequested sections must stay silent");
        assertEquals(0, successfulEntries(f));
        assertFalse(state.hasDeferred());
        assertFalse(state.hasRejected());
        assertEquals(0, state.inFlightOffsetCount());
    }

    @ParameterizedTest
    @CsvSource({"false,false", "true,false", "false,true", "true,true"})
    void snapshotInvalidationRejectsOnlyJoinedPullsInTheSameWorld(boolean parallel, boolean reset) throws Exception {
        Fixture f = queuedFill(parallel);
        var state = f.player.subChunkRequestState;
        var original = state.columnReceipt(HASH);
        assertNotNull(original);
        var workers = captureSerialization(f);
        var pull = f.request();
        pull.subChunkPosition.x = -2;
        // The first section is in the snapshot, the last one in the unsent tail.
        var offsets = List.of(new BlockVector3(2, -8, 0), new BlockVector3(2, 0, 0));
        pull.positionOffsets.addAll(offsets);
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), pull);
        assertEquals(1, state.deferredPacketCount());
        doAnswer(call -> {
            if (state.columnReceipt(HASH) == original && state.inFlightOffsetCount() > 0) {
                if (reset) state.clearChunkRequests();
                state.onColumnSent(HASH, 26, true);
            }
            return f.terrain;
        }).when(f.level).getChunkIfLoaded(0, 0);

        state.accountSpentEntries(26, 61);
        f.networkTick(26);
        f.networkTick(27);
        f.networkTick(28);

        assertNotSame(original, state.columnReceipt(HASH));
        assertTrue(workers.isEmpty());
        assertFalse(state.hasDeferred());
        assertFalse(state.hasRejected());
        assertEquals(0, state.inFlightOffsetCount());
        assertFalse(state.isColumnDataReady(HASH, 28, 200));
        assertEquals(reset ? 0 : 2, failedEntries(f));
        var packets = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast).toList();
        assertEquals(reset ? 0 : 1, packets.size());
        if (!reset) {
            assertEquals(new BlockVector3(-2, 4, 0), packets.get(0).centerPosition);
            assertEquals(offsets, packets.get(0).subChunks.stream().map(e -> e.offset).toList());
        }
    }

    @Test
    void mixedPullKeepsOffsetsOutsideThePendingFill() throws Exception {
        Fixture f = scheduledFill(GameVersion.V1_26_70, false);
        var workers = captureSerialization(f);
        f.networkTick(25);
        var request = f.request();
        request.subChunkPosition.x = -1;
        request.positionOffsets = List.of(new BlockVector3(1, 0, 0), new BlockVector3(1, 6, 0));

        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), request);
        workers.forEach(Runnable::run);
        f.networkTick(26);

        assertEquals(1, successfulEntries(f));
        assertTrue(f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .anyMatch(packet -> packet.centerPosition.equals(new BlockVector3(-1, 4, 0))
                        && packet.subChunks.stream().anyMatch(entry -> entry.offset.equals(new BlockVector3(1, 0, 0))
                        && entry.result == SubChunkRequestResult.SUCCESS)));
        assertTrue(f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .anyMatch(packet -> packet.subChunks.stream().anyMatch(entry -> packet.centerPosition.y + entry.offset.y == 10
                        && entry.result == SubChunkRequestResult.SUCCESS_ALL_AIR)));
        assertEquals(0, f.player.subChunkRequestState.inFlightOffsetCount());
    }

    @ParameterizedTest
    @CsvSource({"true,false", "true,true", "false,false", "false,true"})
    void pullsKeepTheirCentersWhenSharingOnlyPartOfAFill(boolean async, boolean cache) throws Exception {
        Fixture f = scheduledFill(GameVersion.V1_26_70, true);
        f.reload(true, cache, 64);
        var workers = async ? captureSerialization(f) : new ArrayList<Runnable>();
        var state = f.player.subChunkRequestState;
        int reserved = async ? 0 : state.acquireInFlightOffsets(PlayerSubChunkRequestState.MAX_IN_FLIGHT_OFFSETS);
        f.networkTick(25);
        var lower = f.request();
        lower.subChunkPosition = new BlockVector3(0, 0, -2);
        lower.positionOffsets.add(new BlockVector3(0, 4, 2));
        var upper = f.request();
        upper.subChunkPosition = new BlockVector3(2, 19, 1);
        upper.positionOffsets.add(new BlockVector3(-2, 0, -1));
        PlayerHandle handle = new PlayerHandle(f.player);
        SubChunkRequestProcessor.INSTANCE.handle(handle, lower);
        SubChunkRequestProcessor.INSTANCE.handle(handle, upper);
        lower.subChunkPosition.z = 99;
        upper.positionOffsets.get(0).x = 99;
        state.releaseInFlightOffsets(reserved);

        workers.forEach(Runnable::run);
        f.networkTick(26);
        f.networkTick(27);

        var packets = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast).toList();
        assertEquals(2, successfulEntries(f));
        assertEquals(24, packets.stream().mapToInt(packet -> packet.subChunks.size()).sum());
        for (var packet : packets) {
            assertEquals(cache, packet.cacheEnabled);
            if (packet.centerPosition.equals(new BlockVector3())) {
                assertTrue(packet.subChunks.stream().allMatch(e -> e.result == SubChunkRequestResult.SUCCESS_ALL_AIR));
                continue;
            }
            assertEquals(1, packet.subChunks.size());
            var entry = packet.subChunks.get(0);
            assertEquals(SubChunkRequestResult.SUCCESS, entry.result);
            assertEquals(cache, entry.hasBlobId);
            if (packet.centerPosition.equals(new BlockVector3(0, 0, -2))) {
                assertEquals(new BlockVector3(0, 4, 2), entry.offset);
            } else {
                assertEquals(new BlockVector3(2, 19, 1), packet.centerPosition);
                assertEquals(new BlockVector3(-2, 0, -1), entry.offset);
            }
        }
        assertEquals(0, state.inFlightOffsetCount());
        assertFalse(state.hasCompletions());
        assertFalse(state.hasDeferred());
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE", "V1_21_124", "V1_21_130", "V1_26_70"})
    void firstLatePullRechecksOnlySectionsSentBeforeTheClientInstalledTheColumn(GameVersion version) throws Exception {
        Fixture f = cachedColumns(version);
        f.reload(true, false, 64);
        f.terrain.setBlock(0, 312, 0, BlockID.STONE);
        f.player.x = -32;
        f.player.spawned = true;
        f.player.chunkRadius = 8;
        f.deliverColumn();
        f.networkTick(25);
        assertEquals(2, successfulEntries(f), "both occupied sections were sent without a client request");

        var invalid = f.request();
        invalid.dimension = Level.DIMENSION_NETHER;
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), invalid);
        invalid = f.request();
        invalid.subChunkPosition.y = 20;
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), invalid);
        f.sent.clear();
        f.networkTick(80);
        assertEquals(0, successfulEntries(f), "a silent client or invalid request must not trigger a resend");
        var request = f.request();
        request.subChunkPosition.x = -1;
        request.positionOffsets.add(new BlockVector3(1, 0, 0));
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), request);
        assertEquals(1, successfulEntries(f));
        f.sent.clear();
        f.networkTick(104);
        assertEquals(0, successfulEntries(f));
        f.networkTick(105);
        assertEquals(1, successfulEntries(f), "the requested ground was already answered");
        assertTrue(f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .flatMap(packet -> packet.subChunks.stream()).anyMatch(entry -> entry.offset.y == 19
                        && entry.result == SubChunkRequestResult.SUCCESS));
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        f.sent.clear();
        f.networkTick(150);
        assertEquals(0, successfulEntries(f), "repeated requests must not rearm the same shell");
    }

    @ParameterizedTest
    @CsvSource({"V1_21_120,true", "V1_21_93_NETEASE,true", "V1_21_124,false", "V1_21_130,false",
            "V1_26_70,false", "V1_21_130_NETEASE,false"})
    void overlappingLandingWithPullDisabledUsesCacheOnlyOnOlderClients(GameVersion version, boolean cached) throws Exception {
        Fixture f = cachedColumns(version);
        f.reload(false, true);
        f.switchToDestination(true);
        byte[] terrain = f.deliverColumn();
        var packet = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertFalse(packet.requestSubChunks);
        assertEquals(cached, packet.cacheEnabled);
        if (cached) assertEquals(packet.subChunkCount + 1, packet.blobIds.length);
        else assertArrayEquals(terrain, packet.data);
    }

    @ParameterizedTest
    @CsvSource({"V1_21_120,0,true", "V1_21_120,5,true", "V1_21_124,0,false", "V1_21_130,1,false",
            "V1_21_124,2,true", "V1_21_130,-4,true", "V1_21_130,5,false", "V1_26_70,-12,false",
            "V1_21_124_NETEASE,0,false", "V1_21_130_NETEASE,1,false",
            "V1_21_124_NETEASE,2,true", "V1_21_130_NETEASE,-4,true",
            "V1_21_124_NETEASE,5,false", "V1_21_130_NETEASE,-12,false"})
    void selectsDeliveryForEachNewColumn(GameVersion version, int x, boolean pull) throws Exception {
        Fixture f = cachedColumns(version);
        f.player.x = x * 16;
        assertTrue(f.player.isSubChunkPullMode());
        f.deliverColumn();
        var packet = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertEquals(pull, packet.requestSubChunks);
        assertEquals(pull, f.player.subChunkRequestState.hasPullChunk(HASH));
        assertTrue(packet.cacheEnabled);
        if (!pull) assertTrue(packet.subChunkCount > 0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE", "V1_21_124", "V1_21_130", "V1_26_70"})
    void reenteringFromFartherAwayPreservesTheInstalledShell(GameVersion version) throws Exception {
        Fixture f = cachedColumns(version);
        f.reload(true, true, 64);
        f.player.spawned = true;
        f.player.chunkRadius = 8;
        f.player.x = -32;
        f.deliverColumn();
        assertTrue(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).requestSubChunks);
        f.player.unloadChunk(0, 0);
        assertFalse(f.player.subChunkRequestState.hasPullChunk(HASH));
        assertFalse(f.player.needsPullChunkReplacement(HASH));
        f.sent.clear();
        f.networkTick(30);
        assertTrue(f.sent.stream().noneMatch(SubChunkPacket.class::isInstance));

        f.player.x = -112;
        f.sent.clear();
        f.deliverColumn();
        assertTrue(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).requestSubChunks);
        f.networkTick(55);
        assertEquals(1, successfulEntries(f));
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,50,true", "V1_21_130_NETEASE,50,true",
            "V1_21_124_NETEASE,240,false", "V1_21_130_NETEASE,240,false",
            "V1_21_120,240,true", "V1_21_124,240,false", "V1_21_130_28,51,false", "V1_21_130,240,false",
            "V1_21_130,50,true", "V1_26_70,51,false", "V1_21_93_NETEASE,240,true"})
    void newPullColumnsRespectLinkLatencyOnlyOnAffectedClients(GameVersion version, long ping, boolean pull) throws Exception {
        Fixture f = cachedColumns(version);
        var session = mock(cn.nukkit.network.session.NetworkPlayerSession.class);
        when(session.getPing()).thenReturn(ping);
        field(f.player, "networkSession", session);
        f.player.x = 32;
        f.deliverColumn();
        assertEquals(pull, assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).requestSubChunks);
        assertEquals(pull, f.player.subChunkRequestState.hasPullChunk(HASH));
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE", "V1_21_124", "V1_21_130", "V1_26_70"})
    void disablingPullPreventsNewShellsButStillReplacesAnInstalledShell(GameVersion version) throws Exception {
        Fixture f = cachedColumns(version);
        f.reload(false, false);
        f.player.x = 32;
        f.deliverColumn();
        var full = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertFalse(full.requestSubChunks);
        assertTrue(full.subChunkCount > 0);

        f = cachedColumns(version);
        f.terrain.setGenerated(true);
        f.reload(true, false, 64);
        f.player.x = 32;
        f.deliverColumn();
        assertTrue(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).requestSubChunks);
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 19);
        f.reload(false, false, 64);
        f.player.x = 0;
        f.switchToDestination(true);
        f.deliverColumn();
        assertTrue(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).requestSubChunks);
        f.networkTick(40);
        assertEquals(1, successfulEntries(f));
        assertTrue(f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .flatMap(packet -> packet.subChunks.stream())
                .anyMatch(e -> e.offset.y == 19 && e.result == SubChunkRequestResult.SUCCESS_ALL_AIR));
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE"})
    void overlappingPullColumnsReplaceUnrequestedHeightsWithoutAnEmptyShell(GameVersion version) throws Exception {
        Fixture f = cachedColumns(version);
        f.reload(true, true, 64);
        f.player.spawned = true;
        f.player.chunkRadius = 8;
        f.player.x = -32;
        f.deliverColumn();
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 19);
        f.player.preSwitchLevel();
        f.player.x = -96;
        f.sent.clear();
        f.player.orderChunks();
        assertTrue(f.player.loadQueue.contains(HASH));
        assertTrue(f.player.needsPullChunkReplacement(HASH));
        assertTrue(f.sent.stream().noneMatch(LevelChunkPacket.class::isInstance));

        f.sent.clear();
        f.deliverColumn();
        var replacement = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertTrue(replacement.requestSubChunks);
        assertFalse(replacement.cacheEnabled);
        f.player.loadQueue.clear();
        f.player.finishViewDelivery();
        assertFalse(f.player.isClientBlobCacheActive());
        f.networkTick(25);
        assertEquals(1, successfulEntries(f));
        var fill = assertInstanceOf(SubChunkPacket.class, f.sent.get(1));
        assertFalse(fill.cacheEnabled);
        assertTrue(fill.subChunks.stream().anyMatch(entry -> entry.offset.y == 19
                && entry.result == SubChunkRequestResult.SUCCESS_ALL_AIR));

        f.player.loadQueue.clear();
        f.player.finishViewDelivery();
        assertTrue(f.player.isClientBlobCacheActive());
        f.sent.clear();
        var request = f.request();
        request.positionOffsets.add(new BlockVector3(0, 0, 0));
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), request);
        assertTrue(assertInstanceOf(SubChunkPacket.class, f.sent.get(0)).cacheEnabled);
        assertEquals(1, successfulEntries(f));
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE"})
    void interruptedLandingCarriesTerrainAndResumesCacheAfterTheOuterView(GameVersion version) throws Exception {
        Fixture f = cachedColumns(version);
        f.player.spawned = true;
        f.deliverColumn();
        assertTrue(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).cacheEnabled);
        int pending = f.player.blobCacheState.getPendingSize();
        assertTrue(pending > 0);

        f.switchToDestination(true);
        f.deliverColumn();
        assertTrue(f.player.checkTeleportPosition());
        assertFalse(f.player.loadQueue.isEmpty());
        assertEquals(pending, f.player.blobCacheState.getPendingSize());
        f.switchToDestination(true);
        byte[] terrain = f.deliverColumn();
        var landing = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertFalse(landing.requestSubChunks);
        assertFalse(landing.cacheEnabled);
        assertArrayEquals(terrain, landing.data);
        assertEquals(pending, f.player.blobCacheState.getPendingSize());
        assertTrue(f.player.checkTeleportPosition());

        f.player.loadQueue.clear();
        for (int tick = 1; tick <= 20; tick++) f.networkTick(tick);
        assertEquals(232 - 9, f.player.loadQueue.size());
        f.sent.clear();
        byte[] outer = f.deliverColumn();
        var column = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertFalse(column.cacheEnabled);
        assertArrayEquals(outer, column.data);
        assertEquals(pending, f.player.blobCacheState.getPendingSize());

        f.player.loadQueue.clear();
        f.networkTick(21);
        f.sent.clear();
        f.deliverColumn();
        assertTrue(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).cacheEnabled);
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_93_NETEASE", "V1_21_120", "V1_21_124", "V1_21_130", "V1_26_60"})
    void nearbyColumnsFollowPullConfigurationAndRetireOldRequestsOnTransfer(GameVersion version) throws Exception {
        Fixture f = cachedColumns(version);
        f.player.x = 32;
        assertTrue(f.player.isSubChunkPullMode());
        f.deliverColumn();
        assertTrue(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).requestSubChunks);
        var cache = f.player.blobCacheState;
        assertNotNull(cache);
        assertTrue(f.player.subChunkRequestState.hasPullChunk(HASH));
        f.switchToDestination(true);
        assertFalse(f.player.subChunkRequestState.hasPullChunk(HASH));
        if (version.isNetEase()) assertNull(f.player.blobCacheState);
        else assertSame(cache, f.player.blobCacheState);
        f.reload(false, false);
        assertFalse(f.player.isSubChunkPullMode());
        assertFalse(f.player.isClientBlobCacheActive());
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE", "V1_21_130"})
    void negativeFractionalLandingUsesTheSameChunkForViewAndTeleport(GameVersion version) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.player.x = f.player.z = -0.5;
        f.switchToDestination(false);
        assertTrue(f.player.loadQueue.contains(Level.chunkHash(-10, -1)));
        assertTrue(f.player.loadQueue.contains(Level.chunkHash(-1, -10)));
        assertFalse(f.player.loadQueue.contains(Level.chunkHash(8, 0)));
        assertFalse(f.player.loadQueue.contains(Level.chunkHash(0, 8)));

        f.player.usedChunks.put(HASH, true);
        assertFalse(f.player.checkTeleportPosition(), "the 3x3 around (0,0) misses the negative edge");
        f.player.usedChunks.clear();
        for (int x = -2; x <= 0; x++) {
            for (int z = -2; z <= 0; z++) f.player.usedChunks.put(Level.chunkHash(x, z), true);
        }
        assertTrue(f.player.checkTeleportPosition());

        f.player.x = 0.5;
        f.networkTick(1);
        assertTrue(f.player.loadQueue.contains(Level.chunkHash(8, -1)));
        assertFalse(f.player.loadQueue.contains(Level.chunkHash(-10, -1)));
        f.player.z = 0.5;
        f.networkTick(2);
        assertTrue(f.player.loadQueue.contains(Level.chunkHash(0, 8)));
        assertFalse(f.player.loadQueue.contains(Level.chunkHash(0, -10)));
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,false", "V1_21_130_NETEASE,true"})
    void throttledDestinationDeliversOnlyTheAcceptedLandingColumn(GameVersion version, boolean cache) throws Exception {
        Fixture f = new Fixture(directory, cache);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.player.setClientCacheSupported(cache);
        f.prepareLanding(20, false);
        f.networkTick(1);
        assertTrue(f.sent.isEmpty(), "a cancelled request must not be replaced by an unsolicited column");

        Player peer = mock(Player.class);
        doReturn(2).when(peer).getLoaderId();
        doReturn(version).when(peer).getGameVersion();
        doReturn(true).when(peer).isConnected();
        doReturn(f.level).when(peer).getLevel();
        field(peer, "usedChunks", new HashMap<>(java.util.Map.of(HASH, false)));
        f.level.requestChunk(0, 0, peer);
        f.level.requestChunk(0, 0, f.player);
        f.networkTick(2);
        f.networkTick(3);
        assertEquals(1, f.sent.size());
        var landing = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertFalse(landing.requestSubChunks);
        assertFalse(landing.cacheEnabled);
        assertTrue(f.player.usedChunks.get(HASH));
        assertArrayEquals(f.completeColumnRequest(), landing.data);
        verify(peer).sendChunk(eq(0), eq(0), anyInt(), any(byte[].class), eq(0));
        assertEquals(1, f.sent.size(), "the level tick must not send the same column twice");
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,1,true", "V1_21_124_NETEASE,2,true",
            "V1_21_130_NETEASE,1,true", "V1_21_130_NETEASE,2,true",
            "V1_21_124_NETEASE,2,false", "V1_21_130_NETEASE,2,false",
            "V1_21_124,1,true", "V1_21_130,2,false", "V1_26_70,2,true"})
    void worldPositionFollowsTheLandingColumnInTheSameNetworkPass(
            GameVersion version, int mode, boolean interrupted) throws Exception {
        Fixture f = new Fixture(directory, true);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        if (interrupted) f.player.loadQueue.add(Level.chunkHash(2, 0));
        f.prepareLanding(0, true);
        List<MovePlayerPacket> events = new ArrayList<>();
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof MovePlayerPacket move) {
                events.add(move);
                move.yaw = 37;
            }
        });
        f.player.lastTeleportTick = -1;
        f.player.sendPosition(f.player.teleportPosition, mode);
        assertEquals(1, events.size());
        assertTrue(f.sent.isEmpty());
        assertEquals(-1, f.player.lastTeleportTick);
        f.level.requestChunk(0, 0, f.player);
        f.networkTick(1);
        assertEquals(2, f.sent.size(), "do not hold a player over cleared terrain for another tick");
        f.networkTick(2);
        assertEquals(2, f.sent.size());
        assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        var move = assertInstanceOf(MovePlayerPacket.class, f.sent.get(1));
        assertEquals(mode, move.mode);
        assertEquals(mode == MovePlayerPacket.MODE_TELEPORT ? 1 : -1, f.player.lastTeleportTick);
        assertEquals(37, move.yaw);
        assertEquals(List.of(move), events);
    }

    @ParameterizedTest
    @CsvSource({"V1_21_130_NETEASE,false", "V1_26_70,false", "V1_21_130_NETEASE,true", "V1_26_70,true"})
    void queuedLandingWaitsForReplacementWithABoundedTimeout(GameVersion version, boolean timeout) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.prepareLanding(0, true);
        f.player.loadQueue.add(HASH);
        f.useNativePacketEvents(event -> {});
        f.player.sendPosition(f.player.teleportPosition, MovePlayerPacket.MODE_TELEPORT);
        f.networkTick(1);
        assertTrue(f.sent.isEmpty(), "a queued column still has the old world's collision");

        if (timeout) {
            f.networkTick(39);
            assertTrue(f.sent.isEmpty());
            f.player.sendPosition(f.player.teleportPosition, MovePlayerPacket.MODE_TELEPORT);
            f.networkTick(40);
            assertInstanceOf(MovePlayerPacket.class, f.sent.get(0));
            assertFalse(f.player.usedChunks.get(HASH));
        } else {
            f.player.loadQueue.remove(HASH);
            f.level.requestChunk(0, 0, f.player);
            f.networkTick(4);
            assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
            assertInstanceOf(MovePlayerPacket.class, f.sent.get(1));
        }
        f.networkTick(41);
        assertEquals(timeout ? 1 : 2, f.sent.size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_130_NETEASE", "V1_26_70"})
    void landingWaitsForAnAlreadyRunningColumnRequest(GameVersion version) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.prepareLanding(0, true);
        Player peer = mock(Player.class);
        doReturn(2).when(peer).getLoaderId();
        doReturn(version).when(peer).getGameVersion();
        doReturn(true).when(peer).isConnected();
        doReturn(f.level).when(peer).getLevel();
        field(peer, "usedChunks", new HashMap<>(java.util.Map.of(HASH, false)));
        f.level.requestChunk(0, 0, peer);
        f.inFlight.putAll(f.pending);
        f.pending.clear();
        f.level.requestChunk(0, 0, f.player);
        f.useNativePacketEvents(event -> {});
        f.player.sendPosition(f.player.teleportPosition, MovePlayerPacket.MODE_TELEPORT);

        f.networkTick(1);
        assertTrue(f.sent.isEmpty());
        f.completeColumnRequest();
        f.networkTick(2);
        assertEquals(2, f.sent.size());
        assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertInstanceOf(MovePlayerPacket.class, f.sent.get(1));
        verify(peer).sendChunk(eq(0), eq(0), anyInt(), any(byte[].class), eq(0));
    }

    @Test
    void delayedWorldAcknowledgementDoesNotResetForEveryOldInput() throws Exception {
        Fixture f = landedPlayer(GameVersion.V1_21_130_NETEASE);
        for (int tick : new int[]{159, 161, 182, 257}) {
            doReturn(tick).when(f.server).getTick();
            f.player.handleDataPacket(landingInput(36, 15.5f));
        }
        assertTrue(f.sent.isEmpty());
        doReturn(300).when(f.server).getTick();
        f.player.handleDataPacket(landingInput(36, 15.5f));
        assertEquals(1, f.sent.size());
        assertInstanceOf(MovePlayerPacket.class, f.sent.get(0));
    }

    @ParameterizedTest
    @CsvSource({"V1_21_130_NETEASE,121,false", "V1_21_130_NETEASE,182,false",
            "V1_21_130_NETEASE,182,true", "V1_26_70,121,true", "V1_26_70,121,false"})
    void firstPredictedPositionAfterAWorldAcknowledgement(GameVersion version, int tick, boolean moving) throws Exception {
        Fixture f = landedPlayer(version);
        doReturn(tick).when(f.server).getTick();
        PlayerAuthInputPacket ack = landingInput(4, 15.5f);
        ack.getInputData().add(AuthInputAction.HANDLE_TELEPORT);
        f.player.handleDataPacket(ack);
        assertTrue(f.sent.isEmpty());
        PlayerAuthInputPacket next = landingInput(4, 16.3f);
        if (moving) next.setMotion(new Vector2(0, 1));
        f.player.handleDataPacket(next);
        if (moving || !version.isNetEase()) {
            assertTrue(f.sent.isEmpty());
            assertEquals(16.3, f.player.newPosition.z, 0.0001);
            return;
        }
        assertEquals(1, f.sent.size(), "idle prediction must not move the view to the adjacent column");
        assertEquals(15.5, assertInstanceOf(MovePlayerPacket.class, f.sent.get(0)).z);
        assertTrue(f.player.newPosition == null || f.player.newPosition.z == 15.5);
        f.player.handleDataPacket(landingInput(4, 15.5f));
        f.player.handleDataPacket(next);
        assertEquals(1, f.sent.size(), "only the first predicted frame needs the landing guard");
        assertEquals(16.3, f.player.newPosition.z, 0.0001);
    }

    @Test
    void missingWorldAcknowledgementDoesNotExtendTheWaitForMovement() throws Exception {
        Fixture f = landedPlayer(GameVersion.V1_21_130_NETEASE);
        doReturn(161).when(f.server).getTick();
        PlayerAuthInputPacket moving = landingInput(4, 16.3f);
        moving.setMotion(new Vector2(0, 1));
        f.player.handleDataPacket(moving);
        assertEquals(1, f.sent.size());
        assertEquals(15.5, assertInstanceOf(MovePlayerPacket.class, f.sent.get(0)).z);
        f.player.handleDataPacket(landingInput(4, 15.5f));
        f.player.handleDataPacket(moving);
        assertEquals(16.3, f.player.newPosition.z, 0.0001);
        assertEquals(1, f.sent.size());
    }

    private Fixture landedPlayer(GameVersion version) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.player.x = f.player.z = 15.5;
        f.player.y = 4;
        f.player.loggedIn = f.player.loginVerified = true;
        field(f.player, "dataProperties", new cn.nukkit.entity.data.EntityMetadata());
        field(f.player, "effects", new HashMap<>());
        doReturn(true).when(f.player).isAlive();
        f.prepareLanding(0, true);
        f.player.forceMovement = f.player.teleportPosition.clone();
        f.useNativePacketEvents(event -> {});
        doReturn(100).when(f.server).getTick();
        f.player.sendPosition(f.player.teleportPosition, MovePlayerPacket.MODE_TELEPORT);
        f.level.requestChunk(0, 0, f.player);
        f.networkTick(100);
        assertEquals(100, f.player.lastTeleportTick);
        assertTrue(f.player.checkTeleportPosition());
        f.sent.clear();
        return f;
    }

    private static PlayerAuthInputPacket landingInput(float y, float z) {
        var input = new PlayerAuthInputPacket();
        input.setPosition(new Vector3f(15.5f, y + 1.62f, z));
        input.setMotion(new Vector2());
        return input;
    }

    @Test
    void nestedTeleportReplacesOnlyThePlayersOwnLandingPacket() throws Exception {
        Fixture f = new Fixture(directory, true);
        f.player.gameVersion = GameVersion.V1_21_130_NETEASE;
        f.player.protocol = f.player.gameVersion.getProtocol();
        f.player.loadQueue.add(Level.chunkHash(2, 0));
        f.prepareLanding(0, true);
        Location first = f.player.teleportPosition;
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof MovePlayerPacket move && move.eid == f.player.getId()
                    && move.mode == MovePlayerPacket.MODE_TELEPORT && f.player.teleportPosition == first) {
                f.player.teleportPosition = first.add(1, 0, 0);
                f.player.sendPosition(f.player.teleportPosition, MovePlayerPacket.MODE_TELEPORT);
            }
        });
        MovePlayerPacket other = new MovePlayerPacket();
        other.eid = f.player.getId() + 1;
        other.mode = MovePlayerPacket.MODE_RESET;
        f.player.dataPacket(other);
        f.player.sendPosition(first, MovePlayerPacket.MODE_NORMAL);
        f.player.sendPosition(first, MovePlayerPacket.MODE_TELEPORT);
        assertEquals(2, f.sent.size());
        assertEquals(other.eid, assertInstanceOf(MovePlayerPacket.class, f.sent.get(0)).eid);
        assertEquals(MovePlayerPacket.MODE_NORMAL, assertInstanceOf(MovePlayerPacket.class, f.sent.get(1)).mode);
        f.networkTick(1);
        assertEquals(3, f.sent.size());
        assertEquals((float) first.x + 1, assertInstanceOf(MovePlayerPacket.class, f.sent.get(2)).x);
    }

    @Test
    void landingPositionCannotLeakAcrossTransfersAndDoesNotWaitForMissingTerrain() throws Exception {
        Fixture f = new Fixture(directory, true);
        f.player.gameVersion = GameVersion.V1_21_124_NETEASE;
        f.player.protocol = f.player.gameVersion.getProtocol();
        f.player.loadQueue.add(Level.chunkHash(2, 0));
        f.prepareLanding(0, true);
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof MovePlayerPacket move && move.mode == MovePlayerPacket.MODE_RESET) {
                event.setCancelled();
            }
        });
        f.player.sendPosition(f.player.teleportPosition, MovePlayerPacket.MODE_TELEPORT);
        assertTrue(f.sent.isEmpty());
        f.player.lastTeleportTick = 0;
        f.switchToDestination(true);
        assertEquals(-1, f.player.lastTeleportTick, "the next level cannot consume an earlier acknowledgement");
        f.player.sendPosition(f.player.teleportPosition, MovePlayerPacket.MODE_RESET);
        f.networkTick(1);
        assertEquals(-1, f.player.lastTeleportTick, "cancelled movement has no acknowledgement");
        assertTrue(f.sent.isEmpty());

        f.player.sendPosition(f.player.teleportPosition, MovePlayerPacket.MODE_TELEPORT);
        assertTrue(f.sent.isEmpty());
        f.networkTick(2);
        assertEquals(2, f.player.lastTeleportTick);
        assertEquals(1, f.sent.size());
        assertEquals(MovePlayerPacket.MODE_TELEPORT, assertInstanceOf(MovePlayerPacket.class, f.sent.get(0)).mode);
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE"})
    void clearedLandingColumnIsReplacedInTheSameNetworkTick(GameVersion version) throws Exception {
        Fixture f = new Fixture(directory, true);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.player.setClientCacheSupported(true);
        f.prepareLanding(0, true);
        assertTrue(f.player.needsFullChunkReplacement(HASH));
        f.level.requestChunk(0, 0, f.player);
        f.networkTick(1);

        assertEquals(1, f.sent.size(), "waiting for the normal level callback leaves air under the player");
        var packet = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertFalse(packet.cacheEnabled);
        assertArrayEquals(f.completeColumnRequest(), packet.data);
        assertFalse(f.player.needsFullChunkReplacement(HASH));
        assertTrue(f.player.checkTeleportPosition());
        assertEquals(1, f.sent.size());
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,false", "V1_21_124_NETEASE,true",
            "V1_21_130_NETEASE,false", "V1_21_130_NETEASE,true"})
    void disjointWorldLandingDoesNotWaitForTheNextBatch(GameVersion version, boolean cache) throws Exception {
        Fixture f = new Fixture(directory, cache);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.player.setClientCacheSupported(cache);
        f.player.usedChunks.put(Level.chunkHash(20, -9), true);
        f.prepareLanding(1, false);
        assertFalse(f.player.needsFullChunkReplacement(HASH));
        f.level.requestChunk(0, 0, f.player);
        f.networkTick(1);

        assertEquals(1, f.sent.size(), "the destination can be outside the old view");
        var packet = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertFalse(packet.cacheEnabled);
        assertArrayEquals(f.completeColumnRequest(), packet.data);
        assertTrue(f.player.checkTeleportPosition());
        assertEquals(1, f.sent.size());

        f.player.teleportPosition = f.player.getLocation();
        f.player.usedChunks.put(HASH, false);
        f.level.requestChunk(0, 0, f.player);
        f.networkTick(2);
        assertEquals(1, f.sent.size(), "the next same-world teleport uses normal delivery");
        f.completeColumnRequest();
        assertEquals(2, f.sent.size());
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,250,5", "V1_21_130_NETEASE,301,7", "V1_21_130_NETEASE,2500,20"})
    void unconfirmedSpawnSpacesOuterColumnsByAtMostOneOrderInterval(
            GameVersion version, long ping, int interval) throws Exception {
        Fixture f = cachedColumns(version);
        var session = mock(cn.nukkit.network.session.NetworkPlayerSession.class);
        when(session.getPing()).thenReturn(ping);
        field(f.player, "networkSession", session);
        f.allowChunkRequests(8);
        f.player.spawned = false;
        f.player.chunkRadius = 8;
        doReturn(100).when(f.server).getTick();
        f.player.orderChunks();
        f.player.sendChunk(2, 1, 0, new byte[0], Level.DIMENSION_OVERWORLD);
        doReturn(100 + interval - 1).when(f.server).getTick();
        f.player.sendNextChunk();
        assertTrue(f.pending.isEmpty());
        doReturn(100 + interval).when(f.server).getTick();
        f.player.sendNextChunk();
        assertEquals(1, f.pending.values().iterator().next().size());

        f.player.spawned = true;
        f.player.sendNextChunk();
        assertEquals(9, f.pending.values().iterator().next().size());
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,1", "V1_21_130_NETEASE,1", "V1_21_93_NETEASE,8", "V1_21_124,8"})
    void initialViewKeepsMovingWithoutQueuingABurstBeforeSpawnConfirmation(
            GameVersion version, int waitingBudget) throws Exception {
        Fixture f = cachedColumns(version);
        f.allowChunkRequests(8);
        f.server.spawnThreshold = Integer.MAX_VALUE;
        f.player.spawned = false;
        f.player.chunkRadius = 8;
        field(f.player, "hasSpawnChunks", false);
        f.player.orderChunks();
        f.player.sendNextChunk();
        assertEquals(1, f.pending.size());
        LongSet requested = f.pending.values().iterator().next();
        assertEquals(8, requested.size());
        assertTrue(requested.contains(HASH));

        field(f.player, "hasSpawnChunks", true);
        f.player.sendNextChunk();
        assertEquals(8 + waitingBudget, requested.size());
        f.player.sendNextChunk();
        assertEquals(8 + 2 * waitingBudget, requested.size());
        f.player.spawned = true;
        f.player.sendNextChunk();
        assertEquals(16 + 2 * waitingBudget, requested.size());
        assertEquals(8, f.server.chunksPerTick);
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE"})
    void interruptedTransfersPaceNewRequestsAndRestoreTheConfiguredBudget(GameVersion version) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.allowChunkRequests(18);
        f.switchToDestination(true);
        f.player.usedChunks.clear();
        f.player.sendNextChunk();
        assertEquals(18, f.pending.get(version).size(), "first switch uses the configured budget");
        f.pending.clear();

        f.switchToDestination(true);
        f.player.usedChunks.clear();
        for (int tick = 0; tick < 9; tick++) {
            doReturn(tick).when(f.server).getTick();
            f.player.sendNextChunk();
            assertTrue(f.pending.get(version).contains(HASH));
            assertEquals(tick + 1, f.pending.get(version).size());
            assertEquals(8 - tick, f.player.loadQueue.size());
        }
        assertEquals(18, f.server.chunksPerTick);
        f.player.usedChunks.replaceAll((index, value) -> true);
        assertTrue(f.player.checkTeleportPosition());
        doReturn(20).when(f.server).getTick();
        f.player.orderChunks();
        f.player.sendNextChunk();
        assertEquals(18 + 9, f.pending.get(version).size());
        assertEquals(232 - 9 - 18, f.player.loadQueue.size());
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,14,9", "V1_21_130_NETEASE,20,9",
            "V1_21_124_NETEASE,21,232", "V1_21_130_NETEASE,30,232",
            "V1_21_93_NETEASE,14,232", "V1_21_124,14,232"})
    void recentlySentOuterColumnsCanStillDelayTheNextLanding(GameVersion version, int age, int expected) throws Exception {
        Fixture f = cachedColumns(version);
        f.reload(false, true);
        f.player.spawned = true;
        f.player.chunkRadius = 8;
        f.player.usedChunks.clear();
        f.player.z = -127.5;
        f.networkTick(100);
        assertTrue(f.player.loadQueue.contains(HASH));
        f.deliverColumn();
        for (long index : f.player.loadQueue) f.player.usedChunks.put(index, true);
        f.player.loadQueue.clear();
        f.networkTick(101);
        assertEquals(232, f.player.usedChunks.size());
        assertFalse(f.player.usedChunks.containsValue(Boolean.FALSE));
        assertTrue(f.player.loadQueue.isEmpty());

        doReturn(100 + age).when(f.server).getTick();
        f.player.z = 0.5;
        f.switchToDestination(true);
        assertEquals(expected, f.player.loadQueue.size());
        assertEquals(HASH, f.player.loadQueue.firstLong());
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,-1,20", "V1_21_130_NETEASE,0,20", "V1_21_124_NETEASE,240,25",
            "V1_21_130_NETEASE,300,26", "V1_21_124_NETEASE,2200,40"})
    void interruptedViewsAllowOneBoundedRoundTripBeforeRefilling(
            GameVersion version, long latency, int resumeTick) throws Exception {
        Fixture f = cachedColumns(version);
        var session = mock(cn.nukkit.network.session.NetworkPlayerSession.class);
        when(session.getPing()).thenReturn(latency);
        field(f.player, "networkSession", session);
        f.switchToDestination(true);
        assertEquals(232, f.player.loadQueue.size());
        f.switchToDestination(true);
        assertEquals(9, f.player.loadQueue.size());
        f.player.usedChunks.put(HASH, true);
        assertTrue(f.player.checkTeleportPosition());
        f.player.loadQueue.clear();
        for (int tick = 1; tick < resumeTick; tick++) {
            f.networkTick(tick);
            assertTrue(f.player.loadQueue.isEmpty(), "refilled at tick " + tick);
        }
        f.networkTick(resumeTick);
        assertEquals(232 - 9, f.player.loadQueue.size());
        assertTrue(f.player.loadQueue.contains(Level.chunkHash(8, 0)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE"})
    void interruptedTransferPrioritizesLandingThenRefillsTheEntireView(GameVersion version) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.switchToDestination(true);
        assertEquals(232, f.player.loadQueue.size(), "a settled source must not delay the outer ring");
        f.switchToDestination(true);
        assertEquals(8, f.player.chunkRadius);
        assertEquals(9, f.player.loadQueue.size());
        assertEquals(HASH, f.player.loadQueue.firstLong());
        assertFalse(f.player.loadQueue.contains(Level.chunkHash(8, 0)));
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) assertTrue(f.player.loadQueue.contains(Level.chunkHash(x, z)));
        }

        f.player.usedChunks.put(HASH, true);
        assertTrue(f.player.checkTeleportPosition());
        f.player.loadQueue.clear();
        f.networkTick(1);
        f.player.orderChunks();
        assertFalse(f.player.loadQueue.contains(Level.chunkHash(8, 0)));
        for (int tick = 2; tick < 20; tick++) {
            f.networkTick(tick);
            assertTrue(f.player.loadQueue.isEmpty(), "refilled too early at tick " + tick);
        }
        f.networkTick(20);
        assertTrue(f.player.loadQueue.contains(Level.chunkHash(8, 0)));
        assertEquals(232 - 9, f.player.loadQueue.size());
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,1,4", "V1_21_124_NETEASE,2,15",
            "V1_21_130_NETEASE,1,4", "V1_21_130_NETEASE,2,15"})
    void smallPluginViewStillRefillsWhenTheOrderingRadiusDoesNotChange(
            GameVersion version, int radius, int missing) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.switchToDestination(true);
        f.switchToDestination(true);
        f.player.setViewDistance(radius);
        f.player.usedChunks.put(HASH, true);
        f.player.loadQueue.clear();
        f.networkTick(1);
        f.player.orderChunks();
        assertTrue(f.player.checkTeleportPosition());
        assertTrue(f.player.loadQueue.isEmpty());
        for (int tick = 2; tick <= 20; tick++) f.networkTick(tick);
        assertEquals(missing, f.player.loadQueue.size());
        assertTrue(f.player.loadQueue.contains(Level.chunkHash(-radius - 1, 0)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE"})
    void anotherInterruptedTransferRestartsTheLandingWindow(GameVersion version) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.switchToDestination(true);
        f.switchToDestination(true);
        f.player.usedChunks.put(HASH, true);
        f.player.loadQueue.clear();
        assertTrue(f.player.checkTeleportPosition());
        f.networkTick(17);
        f.switchToDestination(true);
        assertEquals(9, f.player.loadQueue.size());
        f.player.usedChunks.put(HASH, true);
        f.player.loadQueue.clear();
        for (int tick = 18; tick < 37; tick++) {
            f.player.yaw += 90;
            f.networkTick(tick);
            assertTrue(f.player.loadQueue.isEmpty());
        }
        f.networkTick(37);
        assertEquals(232 - 9, f.player.loadQueue.size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_93_NETEASE", "V1_21_124", "V1_21_130", "V1_26_60"})
    void otherClientsKeepNormalRadiusDuringRapidSwitches(GameVersion version) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.switchToDestination(true);
        f.switchToDestination(true);
        assertEquals(232, f.player.loadQueue.size());
        f.allowChunkRequests(18);
        f.player.usedChunks.clear();
        f.player.sendNextChunk();
        assertEquals(1, f.pending.size());
        assertEquals(18, f.pending.values().iterator().next().size());
        assertEquals(232 - 18, f.player.loadQueue.size());
    }

    @Test
    void cancelledLandingPacketRetriesWithoutMarkingTerrainReady() throws Exception {
        Fixture f = netEase898(false);
        f.prepareLanding(20, false);
        doReturn(true).when(f.server).isPrimaryThread();
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof LevelChunkPacket && !cancelled.getAndSet(true)) event.setCancelled();
        });
        f.level.requestChunk(0, 0, f.player);
        f.networkTick(1);
        assertTrue(cancelled.get());
        assertTrue(f.sent.isEmpty());
        assertFalse(f.player.usedChunks.get(HASH));
        assertFalse(f.player.checkTeleportPosition());
        assertTrue(f.player.loadQueue.remove(HASH), "cancelled column must be queued for a new request");

        f.level.requestChunk(0, 0, f.player);
        f.networkTick(2);
        assertTrue(f.player.usedChunks.get(HASH));
        assertTrue(f.player.checkTeleportPosition());
        assertEquals(1, f.sent.size());
    }

    @ParameterizedTest
    @CsvSource({"V1_21_130,20", "V1_21_93_NETEASE,20", "V1_21_124_NETEASE,1", "V1_21_130_NETEASE,0"})
    void otherClientsAndUnclearedLandingsKeepNormalDelivery(GameVersion version, int ticks) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.reload(false, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.prepareLanding(ticks, false);
        f.level.requestChunk(0, 0, f.player);
        f.networkTick(1);

        assertTrue(f.sent.isEmpty());
        assertFalse(f.player.usedChunks.get(HASH));
        byte[] terrain = f.completeColumnRequest();
        assertEquals(1, f.sent.size());
        assertArrayEquals(terrain, assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).data);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void landingDoesNotBypassCustomProvidersOrDuplicateInFlightWork(boolean custom) throws Exception {
        Fixture f = netEase898(false);
        f.prepareLanding(20, false);
        var provider = f.terrain.getProvider();
        f.level.requestChunk(0, 0, f.player);
        if (custom) {
            f.terrain.setProvider(mock(cn.nukkit.level.format.LevelProvider.class));
        } else {
            f.inFlight.put(f.player.getGameVersion(), new LongLinkedOpenHashSet(new long[]{HASH}));
        }
        f.networkTick(1);
        assertTrue(f.sent.isEmpty());
        assertFalse(f.player.usedChunks.get(HASH));

        f.terrain.setProvider(provider);
        f.completeColumnRequest();
        assertEquals(1, f.sent.size());
        assertTrue(f.player.checkTeleportPosition());
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void refreshFillsSkippedSectionsAndClearsOldTerrainAboveTheNewColumn(boolean cache) throws Exception {
        Fixture f = netEase898(cache);
        f.reload(true, cache, 64);
        f.switchToDestination(false);
        f.sendShell();
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 6);
        f.switchToDestination(true);
        f.deliverColumn();

        f.networkTick(0);
        assertEquals(1, f.sent.size(), "sections must not race the new shell in the same batch");
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 3);
        f.networkTick(40);

        var packet = assertInstanceOf(SubChunkPacket.class, f.sent.get(1));
        assertFalse(packet.cacheEnabled, "a missing height cannot depend on a client cache round trip");
        var results = new HashMap<Integer, SubChunkRequestResult>();
        for (var section : packet.subChunks) results.put(packet.centerPosition.y + section.offset.y, section.result);
        assertFalse(results.containsKey(3), "do not replay a section already delivered in this world");
        assertEquals(SubChunkRequestResult.SUCCESS, results.get(4));
        assertEquals(SubChunkRequestResult.SUCCESS_ALL_AIR, results.get(6));
        assertEquals(SubChunkRequestResult.SUCCESS_ALL_AIR, results.get(-4));
        assertTrue(f.player.checkTeleportPosition());
        f.networkTick(41);
        assertEquals(2, f.sent.size());

        f.player.orderChunks();
        f.player.loadQueue.clear();
        f.player.finishViewDelivery();
        assertEquals(cache, f.player.isClientBlobCacheActive());
        f.sent.clear();
        var request = f.request();
        request.positionOffsets.add(new BlockVector3(0, 0, 0));
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), request);
        assertEquals(cache, assertInstanceOf(SubChunkPacket.class, f.sent.get(0)).cacheEnabled);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void cachedAndUnsplitColumnsCannotReplaceAPullShellAfterReload(boolean batch) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.terrain.setGenerated(true);
        f.sendShell();
        byte[] original = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).data;
        f.reload(false, false, 64);
        f.switchToDestination(true);
        assertFalse(f.player.isSubChunkPullMode());
        if (batch) {
            f.player.sendChunk(0, 0, new BatchPacket());
        } else {
            f.deliverColumn();
        }
        LevelChunkPacket shell = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertTrue(shell.requestSubChunks);
        assertArrayEquals(original, shell.data);
        f.networkTick(40);
        assertEquals(1, successfulEntries(f));
    }

    @Test
    void legacyOverworldAcceptsTheNegativeAirSectionsAdvertisedOnTheWire() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.reload(true, false, 64);
        f.sendShell();
        field(f.level, "dimensionData", DimensionData.LEGACY_DIMENSION);
        var request = f.request();
        for (int y : new int[]{-5, -4, -1, 19, 20}) {
            request.positionOffsets.add(new BlockVector3(0, y - request.subChunkPosition.y, 0));
        }
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), request);

        var results = new HashMap<Integer, SubChunkRequestResult>();
        var packet = assertInstanceOf(SubChunkPacket.class, f.sent.get(1));
        for (var section : packet.subChunks) results.put(packet.centerPosition.y + section.offset.y, section.result);
        assertEquals(SubChunkRequestResult.INDEX_OUT_OF_BOUNDS, results.get(-5));
        assertEquals(SubChunkRequestResult.SUCCESS_ALL_AIR, results.get(-4));
        assertEquals(SubChunkRequestResult.SUCCESS_ALL_AIR, results.get(-1));
        assertEquals(SubChunkRequestResult.SUCCESS_ALL_AIR, results.get(19));
        assertEquals(SubChunkRequestResult.INDEX_OUT_OF_BOUNDS, results.get(20));
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_130_NETEASE", "V1_21_130"})
    void protocol898ClearsOnlySentColumnsOutsideTheNewView(GameVersion version) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.player.spawned = true;
        f.player.chunkRadius = 8;
        long outside = Level.chunkHash(-12, 3);
        LevelChunkPacket shell = new LevelChunkPacket();
        shell.requestSubChunks = true;
        shell.data = new byte[]{0};
        doReturn(java.util.Map.of()).when(f.level).getChunkEntities(-12, 3);
        f.player.sendChunk(-12, 3, shell);
        f.player.subChunkRequestState.completeOutstandingOffsets(outside, 1, 6);
        f.sent.clear();
        f.player.usedChunks.put(Level.chunkHash(-11, 3), false);
        f.player.usedChunks.put(HASH, true);
        f.player.preSwitchLevel();
        f.player.orderChunks();
        f.player.orderChunks();

        var columns = f.sent.stream().filter(LevelChunkPacket.class::isInstance).toList();
        assertEquals(1, columns.size());
        assertEmptyColumn((LevelChunkPacket) columns.get(0));
        assertFalse(f.player.usedChunks.containsKey(outside));
        assertFalse(f.player.loadQueue.contains(outside));
        assertFalse(f.player.needsFullChunkReplacement(outside));
        assertTrue(f.player.loadQueue.contains(HASH));
        assertTrue(f.player.needsFullChunkReplacement(HASH));

        f.networkTick(40);
        var clear = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .findFirst().orElseThrow();
        assertEquals(new BlockVector3(-12, 0, 3), clear.centerPosition);
        var expected = version.isNetEase() ? List.of(-4, 6) : List.of(6);
        assertEquals(expected, clear.subChunks.stream().map(entry -> entry.offset.y).toList());
        assertTrue(clear.subChunks.stream().allMatch(entry -> entry.result == SubChunkRequestResult.SUCCESS_ALL_AIR));
        assertFalse(f.player.usedChunks.containsKey(outside));
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE", "V1_21_124", "V1_21_130", "V1_26_70"})
    void outsideViewClearIsRepeatedOnceAfterTheShellSettles(GameVersion version) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.sendShell();
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 18);
        f.player.x = 192;
        f.switchToDestination(true);

        f.networkTick(5);
        assertEquals(1, f.sent.stream().filter(SubChunkPacket.class::isInstance).count());
        f.networkTick(24);
        assertEquals(1, f.sent.stream().filter(SubChunkPacket.class::isInstance).count());
        f.networkTick(25);
        assertEquals(2, f.sent.stream().filter(SubChunkPacket.class::isInstance).count());
        f.networkTick(60);
        var clears = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast).toList();
        assertEquals(2, clears.size());
        assertTrue(clears.stream().allMatch(packet -> packet.centerPosition.equals(new BlockVector3(0, 0, 0))
                && packet.subChunks.stream().anyMatch(section -> section.offset.y == 18)
                && packet.subChunks.stream().allMatch(section -> section.result == SubChunkRequestResult.SUCCESS_ALL_AIR)));
        assertFalse(f.player.usedChunks.containsKey(HASH));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void reentryBeforeTheSecondClearPreservesNewTerrainAndReplacesOldHighSections(boolean sent) throws Exception {
        Fixture f = netEase898(false);
        f.reload(true, false, 64);
        f.sendShell();
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 18);
        f.player.x = 192;
        f.switchToDestination(true);
        f.networkTick(5);
        f.player.x = 0;
        f.player.orderChunks();
        f.sent.clear();
        if (sent) f.deliverColumn();
        f.networkTick(25);
        assertTrue(f.sent.stream().noneMatch(SubChunkPacket.class::isInstance));
        if (!sent) f.deliverColumn();
        f.networkTick(55);
        assertEquals(1, successfulEntries(f));
        assertTrue(f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .flatMap(packet -> packet.subChunks.stream()).anyMatch(section -> section.offset.y == 18
                        && section.result == SubChunkRequestResult.SUCCESS_ALL_AIR));
    }

    @ParameterizedTest @CsvSource({"true,false", "false,true", "false,false"})
    void reenteringAClearedColumnRestoresTerrainEvenWithoutARequest(boolean clearAlreadySent, boolean slowLoad) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.reload(true, false, 64);
        f.sendShell();
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 6);
        f.player.x = 192;
        f.switchToDestination(true);
        if (clearAlreadySent) {
            f.networkTick(40);
            assertEquals(1, f.sent.stream().filter(SubChunkPacket.class::isInstance).count());
        }

        f.player.x = 0;
        f.player.orderChunks();
        if (slowLoad) {
            f.networkTick(40);
            assertTrue(f.sent.stream().noneMatch(SubChunkPacket.class::isInstance));
        }
        f.sent.clear();
        f.deliverColumn();
        assertTrue(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).requestSubChunks);
        f.networkTick(80);
        assertEquals(1, successfulEntries(f), "empty or pending clears must not leave a hole after re-entry");
        assertEquals(2, f.sent.size());
        var packet = assertInstanceOf(SubChunkPacket.class, f.sent.get(1));
        assertEquals(!clearAlreadySent, packet.subChunks.stream().anyMatch(section -> section.offset.y == 6
                && section.result == SubChunkRequestResult.SUCCESS_ALL_AIR));
    }

    @Test
    void prePullProtocolsKeepTheirNormalFullColumns() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = GameVersion.V1_18_30;
        f.player.protocol = f.player.gameVersion.getProtocol();
        assertFalse(f.player.isSubChunkPullMode());
        f.switchToDestination(true);
        assertFalse(f.player.needsFullChunkReplacement(HASH));
        f.deliverColumn();
        assertFalse(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).requestSubChunks);
        f.networkTick(40);
        assertEquals(1, f.sent.size());
    }

    @Test
    void cancelledAirClearCanRetryWithoutMarkingTheOldColumnLoaded() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.sendShell();
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 4);
        f.player.x = 192;
        f.switchToDestination(true);
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof SubChunkPacket && !cancelled.getAndSet(true)) event.setCancelled();
        });

        f.networkTick(40);
        assertTrue(cancelled.get());
        assertTrue(f.sent.stream().noneMatch(SubChunkPacket.class::isInstance));
        f.networkTick(41);
        f.networkTick(42);
        assertEquals(1, f.sent.stream().filter(SubChunkPacket.class::isInstance).count());
        assertFalse(f.player.usedChunks.containsKey(HASH));
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void switchingAgainBeforeDeliveryKeepsTallSectionsFromTheFirstWorld(boolean inFlight) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.reload(true, false, 64);
        f.sendShell();
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 18);
        f.switchToDestination(true);
        f.deliverColumn();
        var workers = captureSerialization(f);
        if (inFlight) {
            f.networkTick(40);
            assertEquals(1, workers.size());
        }
        f.switchToDestination(true);
        f.deliverColumn();
        f.networkTick(80);
        workers.forEach(Runnable::run);
        f.networkTick(81);
        var packet = assertInstanceOf(SubChunkPacket.class, f.sent.get(1));
        assertTrue(packet.subChunks.stream().anyMatch(section -> packet.centerPosition.y + section.offset.y == 18
                && section.result == SubChunkRequestResult.SUCCESS_ALL_AIR));
    }

    @ParameterizedTest
    @CsvSource({
            "V1_21_124_NETEASE, control", "V1_21_130_NETEASE, control",
            "V1_21_124_NETEASE, resendSource", "V1_21_130_NETEASE, resendSource",
            "V1_21_124_NETEASE, beforeSourceShell", "V1_21_130_NETEASE, beforeSourceShell",
            "V1_21_124_NETEASE, interruptRefresh", "V1_21_130_NETEASE, interruptRefresh"
    })
    void transferClearsOldSectionAcrossColumnReloads(GameVersion version, String order) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.reload(true, false, 64);
        f.switchToDestination(false);
        f.sendShell();

        // 旧层高于目标列，客户端可能不再请求它。The old section is above the new terrain and may never be requested.
        int oldY = 18;
        if (order.equals("beforeSourceShell")) f.player.onChunkChanged(f.terrain);
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, oldY);
        if (order.equals("resendSource")) f.player.onChunkChanged(f.terrain);
        if (order.equals("beforeSourceShell") || order.equals("resendSource")) f.sendShell();

        f.switchToDestination(true);
        f.deliverColumn();
        var workers = captureSerialization(f);
        f.networkTick(40);
        assertEquals(1, workers.size());
        if (order.equals("interruptRefresh")) {
            f.player.onChunkChanged(f.terrain);
            f.sendShell();
        }
        int sentBeforeCompletion = f.sent.size();
        workers.remove(0).run();
        f.networkTick(41);
        if (order.equals("interruptRefresh")) {
            assertEquals(sentBeforeCompletion, f.sent.size(), "the old fill must send neither terrain nor a failure");
            assertEquals(0, f.player.subChunkRequestState.inFlightOffsetCount());
            assertFalse(f.player.subChunkRequestState.isColumnDataReady(HASH, 41, 200));
            f.networkTick(80);
            assertEquals(1, workers.size(), "the replacement shell must retry the missing sections");
            workers.forEach(Runnable::run);
            f.networkTick(81);
            assertEquals(0, failedEntries(f));
        }

        assertTrue(f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .anyMatch(packet -> packet.subChunks.stream().anyMatch(entry -> packet.centerPosition.y + entry.offset.y == oldY
                        && entry.result == SubChunkRequestResult.SUCCESS_ALL_AIR)), "Old terrain must be cleared");
    }

    @Test
    void teleportWhileSourceColumnIsReloadingStillClearsItsTerrain() throws Exception {
        Fixture f = netEase898(false);
        f.reload(true, false, 64);
        f.sendShell();
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 18);
        f.player.onChunkChanged(f.terrain);
        assertEquals(Boolean.FALSE, f.player.usedChunks.get(HASH));
        assertFalse(f.player.subChunkRequestState.hasPullChunk(HASH));

        f.switchToDestination(false);
        f.deliverColumn();
        f.networkTick(40);
        var packet = assertInstanceOf(SubChunkPacket.class, f.sent.get(1));
        assertTrue(packet.subChunks.stream().anyMatch(entry -> packet.centerPosition.y + entry.offset.y == 18
                && entry.result == SubChunkRequestResult.SUCCESS_ALL_AIR));
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE, true", "V1_21_130_NETEASE, true", "V1_21_93_NETEASE, false",
            "V1_21_120, false", "V1_21_124, true", "V1_21_130, true", "V1_26_60, true", "V1_26_70, true"})
    void clearOverlappingPullColumnBeforeSlowDestinationLoads(GameVersion version, boolean early) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.reload(true, false, 64);
        f.switchToDestination(false);
        f.sendShell();
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 18);
        f.player.preSwitchLevel();
        f.sent.clear();
        f.player.orderChunks();
        f.player.orderChunks();

        var columns = f.sent.stream().filter(LevelChunkPacket.class::isInstance).map(LevelChunkPacket.class::cast).toList();
        assertEquals(early ? 1 : 0, columns.stream().filter(c -> c.requestSubChunks && c.chunkX == 0 && c.chunkZ == 0).count());
        assertEquals(early ? 8 : 0, columns.stream().filter(c -> !c.requestSubChunks && c.subChunkCount == 0).count());
        assertEquals(early ? 9 : 0, columns.size());
        assertTrue(f.player.needsPullChunkReplacement(HASH));
        assertTrue(f.player.loadQueue.contains(HASH));
        assertFalse(f.player.usedChunks.containsKey(HASH));
        f.networkTick(0);
        assertEquals(0, f.sent.stream().filter(SubChunkPacket.class::isInstance).count());
        f.networkTick(10);
        assertEquals(early ? 1 : 0, f.sent.stream().filter(SubChunkPacket.class::isInstance).count());
        assertFalse(f.player.checkTeleportPosition());

        f.sent.clear();
        f.deliverColumn();
        f.networkTick(50);
        assertEquals(1, successfulEntries(f));
        var packet = assertInstanceOf(SubChunkPacket.class, f.sent.get(1));
        assertTrue(packet.subChunks.stream().anyMatch(entry -> packet.centerPosition.y + entry.offset.y == 18
                && entry.result == SubChunkRequestResult.SUCCESS_ALL_AIR));
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE, true", "V1_21_130_NETEASE, true", "V1_21_120, false",
            "V1_21_124, true", "V1_21_130, true", "V1_26_70, true"})
    void reloadingFullColumnIsClearedOnlyForAffectedClients(GameVersion version, boolean early) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.reload(false, false, 64);
        f.switchToDestination(false);
        f.deliverColumn();
        f.player.onChunkChanged(f.terrain);
        f.player.preSwitchLevel();
        f.sent.clear();
        f.player.orderChunks();
        f.player.orderChunks();

        var columns = f.sent.stream().filter(LevelChunkPacket.class::isInstance).map(LevelChunkPacket.class::cast).toList();
        assertEquals(early ? 9 : 0, columns.size(), "the fixture has eight neighbours plus the reloading centre");
        if (early) {
            assertEquals(1, columns.stream().filter(c -> c.chunkX == 0 && c.chunkZ == 0).count());
            assertTrue(columns.stream().allMatch(c -> !c.requestSubChunks && c.subChunkCount == 0));
        }
        assertFalse(f.player.usedChunks.containsKey(HASH));
        f.sent.clear();
        f.deliverColumn();
        assertTrue(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).subChunkCount > 0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE"})
    void switchingFromFullToPullClearsQueuedColumnsBeforeTheirFullReplacement(GameVersion version) throws Exception {
        Fixture f = netEase898(false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.forceNetEasePullMode();
        f.reload(false, false);
        f.switchToDestination(false);
        f.deliverColumn();
        f.reload(true, false);
        f.player.x = 16.5;
        f.player.preSwitchLevel();
        f.sent.clear();
        f.player.orderChunks();
        f.player.orderChunks();

        assertTrue(f.player.loadQueue.contains(HASH));
        var clears = f.sent.stream().filter(LevelChunkPacket.class::isInstance).map(LevelChunkPacket.class::cast)
                .filter(packet -> packet.chunkX == 0 && packet.chunkZ == 0).toList();
        assertEquals(1, clears.size());
        assertFalse(clears.get(0).requestSubChunks);
        assertEquals(0, clears.get(0).subChunkCount);
        assertTrue(f.player.needsFullChunkReplacement(HASH));
        assertFalse(f.player.needsPullChunkReplacement(HASH));

        f.sent.clear();
        byte[] payload = f.deliverColumn();
        var replacement = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertFalse(replacement.requestSubChunks);
        assertArrayEquals(payload, replacement.data);
        assertFalse(f.player.needsFullChunkReplacement(HASH));
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE"})
    void fastLoadingPrioritizesTheLandingColumnAndWaitsForOtherClears(GameVersion version) throws Exception {
        Fixture f = netEase898(false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.allowChunkRequests(1);
        f.sendShell();
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 18);
        long landing = Level.chunkHash(1, 0);
        var shell = (LevelChunkPacket) f.sent.get(0).clone();
        shell.chunkX = 1;
        f.player.sendChunk(1, 0, shell);
        f.player.x = 16.5;
        f.switchToDestination(true);
        f.player.loadQueue.clear();
        f.player.loadQueue.add(HASH);
        f.player.loadQueue.add(landing);

        f.player.sendNextChunk();
        assertFalse(f.player.usedChunks.containsKey(HASH));
        assertTrue(f.player.loadQueue.contains(HASH));
        assertEquals(LongSet.of(landing), f.pending.get(f.player.getGameVersion()));

        f.networkTick(5);
        var clear = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .filter(packet -> packet.centerPosition.x == 0 && packet.centerPosition.z == 0).findFirst().orElseThrow();
        assertTrue(clear.subChunks.stream().anyMatch(section -> section.offset.y == 18
                && section.result == SubChunkRequestResult.SUCCESS_ALL_AIR));
        doCallRealMethod().when(f.player).sendNextChunk();
        f.player.sendNextChunk();
        assertTrue(f.pending.get(f.player.getGameVersion()).contains(HASH));
        assertFalse(f.player.loadQueue.contains(HASH));
    }

    @Test
    void continuouslyCancelledClearsCannotBlockRealTerrainIndefinitely() throws Exception {
        Fixture f = netEase898(false);
        f.sendShell();
        f.player.x = -0.5;
        f.switchToDestination(true);
        var transfer = (PlayerChunkTransfer) field(f.player, "chunkTransfer");
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof SubChunkPacket) event.setCancelled();
        });

        f.networkTick(5);
        assertTrue(transfer.awaitingClear(HASH));
        assertTrue(f.sent.stream().noneMatch(SubChunkPacket.class::isInstance));
        f.networkTick(25);
        assertFalse(transfer.awaitingClear(HASH));
        f.deliverColumn();
        assertTrue(f.player.subChunkRequestState.hasPullChunk(HASH));
        f.networkTick(26);
        assertTrue(f.sent.stream().noneMatch(SubChunkPacket.class::isInstance));
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_130_NETEASE", "V1_21_124", "V1_21_130", "V1_26_70"})
    void onlyTheTemporaryShellGetsAirAndTheRealColumnCancelsItsDelayedClear(GameVersion version) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.reload(true, false, 64);
        f.sendShell();
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 4);
        f.switchToDestination(true);

        var request = f.request();
        request.positionOffsets.add(new BlockVector3(0, 0, 0));
        request.positionOffsets.add(new BlockVector3(1, 0, 1));
        request.positionOffsets.add(new BlockVector3(0, 32, 0));
        f.player.usedChunks.remove(Level.chunkHash(1, 1));
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), request);
        var response = assertInstanceOf(SubChunkPacket.class, f.sent.get(0));
        var results = new HashMap<BlockVector3, SubChunkRequestResult>();
        for (var section : response.subChunks) results.put(section.offset, section.result);
        assertEquals(SubChunkRequestResult.SUCCESS_ALL_AIR, results.get(new BlockVector3(0, 0, 0)));
        assertEquals(SubChunkRequestResult.CHUNK_NOT_FOUND, results.get(new BlockVector3(1, 0, 1)));
        assertEquals(SubChunkRequestResult.INDEX_OUT_OF_BOUNDS, results.get(new BlockVector3(0, 32, 0)));
        assertFalse(f.player.usedChunks.containsKey(HASH));
        assertFalse(f.player.subChunkRequestState.hasPullChunk(HASH));

        // 注册加载器后，客户端仍只拿到了临时空列头。
        // Registering the loader does not replace the temporary shell on the client.
        f.player.usedChunks.put(HASH, false);
        f.sent.clear();
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        var pending = assertInstanceOf(SubChunkPacket.class, f.sent.get(0));
        assertEquals(SubChunkRequestResult.SUCCESS_ALL_AIR, pending.subChunks.get(0).result);
        assertFalse(f.player.subChunkRequestState.hasSentColumn(HASH));

        f.sent.clear();
        f.deliverColumn();
        assertFalse(f.player.subChunkRequestState.isColumnDataReady(HASH, 1, 40));
        f.networkTick(10);
        assertEquals(1, f.sent.size(), "a delayed clear must not erase the arriving terrain");
        f.networkTick(40);
        assertEquals(1, successfulEntries(f));
    }

    @ParameterizedTest
    @CsvSource({"V1_21_130_NETEASE,11", "V1_21_124,10", "V1_21_130,10", "V1_26_70,10"})
    void clearsOnlyAdvertisedSectionsWhenTheClientSkippedRequests(GameVersion version, int count) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        var shell = new LevelChunkPacket();
        shell.requestSubChunks = true;
        shell.subChunkLimit = 10;
        shell.data = new byte[]{0};
        f.player.sendChunk(0, 0, shell);
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 3);
        f.switchToDestination(true);
        f.networkTick(10);

        var clear = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .findFirst().orElseThrow();
        assertEquals(count, clear.subChunks.size());
        assertTrue(clear.subChunks.stream().allMatch(section -> section.result == SubChunkRequestResult.SUCCESS_ALL_AIR));
        assertEquals(-4, clear.subChunks.get(0).offset.y);
        assertEquals(5, clear.subChunks.get(9).offset.y);
        if (version.isNetEase()) {
            assertEquals(6, clear.subChunks.get(10).offset.y, "NetEase also installs the section at the limit");
        }
    }

    @Test
    void switchingAgainBeforeTheRealColumnRenewsTheEmptyShell() throws Exception {
        Fixture f = netEase898(false);
        f.sendShell();
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 18);
        f.switchToDestination(true);
        f.networkTick(10);
        assertEquals(1, f.sent.stream().filter(SubChunkPacket.class::isInstance).count());

        f.player.preSwitchLevel();
        f.sent.clear();
        f.player.orderChunks();
        f.networkTick(20);
        var clear = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .filter(packet -> packet.centerPosition.equals(new BlockVector3(0, 0, 0))).findFirst().orElseThrow();
        assertTrue(clear.subChunks.stream().anyMatch(section -> section.offset.y == 18
                && section.result == SubChunkRequestResult.SUCCESS_ALL_AIR));
    }

    @Test
    void changingDimensionDiscardsDelayedClears() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.sendShell();
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 4);
        f.player.x = 192;
        f.switchToDestination(true);
        f.player.setDimension(Level.DIMENSION_NETHER);
        f.sent.clear();
        f.networkTick(40);
        assertTrue(f.sent.stream().noneMatch(SubChunkPacket.class::isInstance));
    }

    @ParameterizedTest
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    void returningToASmallDimensionClearsEachPaddingColumnOnce(boolean pull, boolean cancel) throws Exception {
        Fixture f = cachedColumns(GameVersion.V1_21_130_NETEASE);
        f.player.spawned = true;
        f.player.chunkRadius = 3;
        f.player.usedChunks.clear();
        LevelChunkPacket old = new LevelChunkPacket();
        old.chunkX = 4;
        old.chunkZ = 1;
        old.requestSubChunks = pull;
        old.subChunkLimit = 5;
        old.subChunkCount = 5;
        old.data = new byte[]{1};
        f.player.sendChunk(4, 1, old);
        f.changeDimension(DimensionEnum.NETHER);
        f.player.loadQueue.clear();
        f.sent.clear();
        var cancelOnce = new java.util.concurrent.atomic.AtomicBoolean(cancel);
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof LevelChunkPacket c && c.chunkX == 4 && c.chunkZ == 1
                    && cancelOnce.getAndSet(false)) event.setCancelled();
        });

        f.changeDimension(DimensionEnum.OVERWORLD);
        assertFalse(cancelOnce.get());
        assertEquals(cancel ? 0 : 1, f.sent.stream().filter(LevelChunkPacket.class::isInstance).count());
        f.player.loadQueue.remove(HASH);
        f.player.sendChunk(0, 0, 1, new byte[]{1}, Level.DIMENSION_OVERWORLD);

        var padding = f.sent.stream().filter(LevelChunkPacket.class::isInstance).map(LevelChunkPacket.class::cast)
                .filter(c -> c.subChunkCount == 0).toList();
        assertEquals(14, padding.size());
        assertEquals(14, padding.stream().map(c -> Level.chunkHash(c.chunkX, c.chunkZ)).distinct().count());
        assertTrue(padding.stream().anyMatch(c -> c.chunkX == 4 && c.chunkZ == 1 && c.requestSubChunks == pull));
        assertFalse(f.player.usedChunks.containsKey(Level.chunkHash(4, 1)));

        for (long index : f.player.loadQueue) f.player.usedChunks.put(index, true);
        f.player.loadQueue.clear();
        f.player.usedChunks.put(Level.chunkHash(-1, 0), false);
        f.sent.clear();
        f.player.sendChunk(-1, 0, 1, new byte[]{1}, Level.DIMENSION_OVERWORLD);
        assertEquals(1, f.sent.stream().filter(pk -> pk instanceof LevelChunkPacket c
                && c.chunkX == 4 && c.chunkZ == 1 && c.subChunkCount == 0).count());
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,1,45", "V1_21_130_NETEASE,2,33", "V1_21_124_NETEASE,3,14",
            "V1_21_130_NETEASE,4,2", "V1_21_124_NETEASE,5,0", "V1_21_130,3,0"})
    void smallDimensionViewCoversTheLoadingScreenWithoutExtraSubscriptions(
            GameVersion version, int radius, int expectedEmpty) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.prepareChunkRequests();
        f.player.spawned = true;
        f.player.x = -0.5;
        f.player.z = 32.5;
        f.player.chunkRadius = radius;
        f.player.preSwitchLevel();
        f.level.setDimensionData(DimensionEnum.NETHER.getDimensionData());
        f.player.setDimension(Level.DIMENSION_NETHER);
        f.player.teleportPosition = f.player.getLocation();
        f.player.orderChunks();
        f.player.sendChunk(-1, 2, 1, new byte[]{1}, Level.DIMENSION_NETHER);
        f.player.orderChunks();

        var empty = f.sent.stream().filter(LevelChunkPacket.class::isInstance).map(LevelChunkPacket.class::cast)
                .filter(packet -> packet.subChunkCount == 0 && !packet.requestSubChunks).toList();
        assertEquals(expectedEmpty, empty.size());
        LongSet indices = new LongLinkedOpenHashSet();
        for (LevelChunkPacket packet : empty) {
            long index = Level.chunkHash(packet.chunkX, packet.chunkZ);
            assertTrue(indices.add(index));
            assertEquals(Level.DIMENSION_NETHER, packet.dimension);
            assertTrue(packet.data.length > 0);
            assertFalse(f.player.usedChunks.containsKey(index));
            assertFalse(f.player.loadQueue.contains(index));
            int dx = packet.chunkX + 1;
            int dz = packet.chunkZ - 2;
            assertTrue(dx * dx + dz * dz <= 17);
        }
        assertEquals(radius, f.player.getViewDistance());
        assertEquals(1, f.player.usedChunks.size());
        assertFalse(f.player.checkTeleportPosition());
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,1", "V1_21_130_NETEASE,2", "V1_21_124_NETEASE,3",
            "V1_21_130_NETEASE,3", "V1_21_124_NETEASE,4", "V1_21_130_NETEASE,4"})
    void tinyViewRestoresThePublisherOnlyAfterTheMatchingLoadingScreenStops(
            GameVersion version, int radius) throws Exception {
        DataPacketManager.registerDefaultProcessors();
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.prepareChunkRequests();
        f.player.spawned = true;
        f.player.chunkRadius = radius;
        f.player.x = -0.5;
        f.player.preSwitchLevel();
        f.level.setDimensionData(DimensionEnum.NETHER.getDimensionData());
        f.player.setDimension(Level.DIMENSION_NETHER);
        f.player.orderChunks();
        f.player.sendChunk(-1, 0, 1, new byte[]{1}, Level.DIMENSION_NETHER);
        f.player.orderChunks();

        Integer screenId = f.sent.stream().filter(ChangeDimensionPacket.class::isInstance)
                .map(ChangeDimensionPacket.class::cast).findFirst().orElseThrow().loadingScreenId;
        assertNotNull(screenId);
        assertTrue(DataPacketManager.canProcess(version, ServerboundLoadingScreenPacket.class));
        assertFalse(DataPacketManager.canProcess(GameVersion.V1_21_130, ServerboundLoadingScreenPacket.class));
        PlayerHandle handle = new PlayerHandle(f.player);
        ServerboundLoadingScreenPacket event = new ServerboundLoadingScreenPacket();
        event.gameVersion = version;
        event.loadingScreenId = screenId;
        event.loadingScreenType = ServerboundLoadingScreenPacket.TYPE_START_LOADING_SCREEN;
        DataPacketManager.processPacket(handle, event);
        event.loadingScreenType = ServerboundLoadingScreenPacket.TYPE_STOP_LOADING_SCREEN;
        event.loadingScreenId = screenId - 1;
        DataPacketManager.processPacket(handle, event);
        f.player.orderChunks();
        var updates = f.sent.stream().filter(NetworkChunkPublisherUpdatePacket.class::isInstance)
                .map(NetworkChunkPublisherUpdatePacket.class::cast).toList();
        assertFalse(updates.isEmpty());
        assertTrue(updates.stream().allMatch(p -> p.radius == (5 << 4) && p.position.x == -1));
        assertTrue(f.sent.stream().noneMatch(ChunkRadiusUpdatedPacket.class::isInstance));

        f.player.loadQueue.clear();
        f.sent.clear();
        event.loadingScreenId = screenId;
        DataPacketManager.processPacket(handle, event);
        assertEquals(0, f.player.nextChunkOrderRun);
        f.player.orderChunks();
        assertEquals(List.of(radius << 4), f.sent.stream().filter(NetworkChunkPublisherUpdatePacket.class::isInstance)
                .map(NetworkChunkPublisherUpdatePacket.class::cast).map(p -> p.radius).toList());
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,false", "V1_21_130_NETEASE,false",
            "V1_21_124_NETEASE,true", "V1_21_130_NETEASE,true"})
    void interruptedDimensionReturnRetriesOnlyUnconfirmedClears(GameVersion version, boolean confirmed) throws Exception {
        Fixture f = cachedColumns(version);
        f.player.spawned = true;
        f.player.chunkRadius = 2;
        f.player.sendChunk(6, 1, 1, new byte[]{1}, Level.DIMENSION_OVERWORLD);
        f.changeDimension(DimensionEnum.NETHER);
        f.sent.clear();
        f.changeDimension(DimensionEnum.OVERWORLD);
        Integer screen = f.sent.stream().filter(ChangeDimensionPacket.class::isInstance)
                .map(ChangeDimensionPacket.class::cast).findFirst().orElseThrow().loadingScreenId;
        assertNotNull(screen);
        assertTrue(f.sent.stream().anyMatch(pk -> pk instanceof LevelChunkPacket c
                && c.dimension == Level.DIMENSION_OVERWORLD && c.chunkX == 6 && c.chunkZ == 1 && c.subChunkCount == 0));
        f.player.finishDimensionLoading(confirmed ? screen : screen - 1);

        f.changeDimension(DimensionEnum.NETHER);
        f.sent.clear();
        f.changeDimension(DimensionEnum.OVERWORLD);
        assertEquals(confirmed ? 0 : 1, f.sent.stream().filter(pk -> pk instanceof LevelChunkPacket c
                && c.dimension == Level.DIMENSION_OVERWORLD && c.chunkX == 6 && c.chunkZ == 1 && c.subChunkCount == 0).count());
        assertFalse(f.player.usedChunks.containsKey(Level.chunkHash(6, 1)));
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,3,14", "V1_21_130_NETEASE,4,2", "V1_21_124_NETEASE,3,0",
            "V1_21_130_NETEASE,3,0", "V1_21_124_NETEASE,4,48", "V1_21_130_NETEASE,3,48"})
    void teleportDuringDimensionLoadingCompletesOnlyTheNewView(
            GameVersion version, int radius, int expectedEmpty) throws Exception {
        Fixture f = cachedColumns(version);
        f.player.spawned = true;
        f.player.chunkRadius = radius;
        f.player.x = 96.5;
        f.player.z = 96.5;
        f.changeDimension(DimensionEnum.NETHER);
        f.player.sendChunk(6, 6, 1, new byte[]{1}, Level.DIMENSION_NETHER);
        Integer screen = f.sent.stream().filter(ChangeDimensionPacket.class::isInstance)
                .map(ChangeDimensionPacket.class::cast).findFirst().orElseThrow().loadingScreenId;
        assertNotNull(screen);
        if (expectedEmpty == 0) f.player.finishDimensionLoading(screen);
        if (expectedEmpty != 48) f.player.loadQueue.clear();

        f.player.preSwitchLevel();
        f.player.x = -95.5;
        f.player.z = -95.5;
        f.player.orderChunks();
        f.sent.clear();
        f.player.sendChunk(-6, -6, 1, new byte[]{1}, Level.DIMENSION_NETHER);
        LongSet padded = new LongLinkedOpenHashSet();
        for (DataPacket packet : f.sent) {
            assertFalse(packet instanceof PlayerActionPacket, "the dimension acknowledgement was already sent");
            if (!(packet instanceof LevelChunkPacket c) || c.subChunkCount > 0) continue;
            assertEquals(Level.DIMENSION_NETHER, c.dimension);
            assertFalse(c.requestSubChunks);
            long index = Level.chunkHash(c.chunkX, c.chunkZ);
            assertTrue(padded.add(index));
            assertFalse(f.player.loadQueue.contains(index));
            assertFalse(f.player.usedChunks.containsKey(index));
            int dx = c.chunkX + 6;
            int dz = c.chunkZ + 6;
            assertTrue(dx * dx + dz * dz <= 17);
        }
        assertEquals(expectedEmpty, padded.size());
        assertEquals(1, f.player.usedChunks.size());
        assertTrue(f.player.usedChunks.get(Level.chunkHash(-6, -6)));
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,1,45", "V1_21_130_NETEASE,2,33",
            "V1_21_124_NETEASE,3,14", "V1_21_130_NETEASE,3,14", "V1_21_124_NETEASE,4,2",
            "V1_21_130_NETEASE,5,0", "V1_21_124_NETEASE,3,0", "V1_21_130,3,0"})
    void unconfirmedDimensionRetriesOnlyMissingOuterColumnsAfterTheViewDrains(
            GameVersion version, int radius, int count) throws Exception {
        Fixture f = cachedColumns(version);
        f.player.spawned = true;
        f.player.chunkRadius = radius;
        f.changeDimension(DimensionEnum.NETHER);
        f.player.loadQueue.remove(HASH);
        f.player.sendChunk(0, 0, 1, new byte[]{1}, Level.DIMENSION_NETHER);
        if (count == 0 && version.isNetEase() && radius < 5) {
            Integer id = f.sent.stream().filter(ChangeDimensionPacket.class::isInstance)
                    .map(ChangeDimensionPacket.class::cast).findFirst().orElseThrow().loadingScreenId;
            f.player.finishDimensionLoading(id);
        }

        for (long index : f.player.loadQueue) f.player.usedChunks.put(index, true);
        f.player.usedChunks.put(Level.chunkHash(-1, 0), false);
        f.player.usedChunks.put(Level.chunkHash(0, -1), false);
        f.player.loadQueue.clear();
        int subscribed = f.player.usedChunks.size();
        f.sent.clear();
        f.player.sendChunk(-1, 0, 1, new byte[]{1}, Level.DIMENSION_NETHER);
        assertEquals(1, f.sent.size());
        f.player.sendChunk(0, -1, 1, new byte[]{1}, Level.DIMENSION_NETHER);

        LongSet retried = new LongLinkedOpenHashSet();
        for (DataPacket packet : f.sent) {
            assertInstanceOf(LevelChunkPacket.class, packet);
            LevelChunkPacket column = (LevelChunkPacket) packet;
            if (column.subChunkCount != 0) continue;
            long index = Level.chunkHash(column.chunkX, column.chunkZ);
            assertFalse(f.player.usedChunks.containsKey(index));
            assertTrue(column.chunkX * column.chunkX + column.chunkZ * column.chunkZ <= 17);
            assertTrue(retried.add(index));
        }
        assertEquals(count, retried.size());
        assertEquals(subscribed, f.player.usedChunks.size());
        assertTrue(f.player.loadQueue.isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,NETHER", "V1_21_124_NETEASE,END",
            "V1_21_130_NETEASE,NETHER", "V1_21_130_NETEASE,END"})
    void returningThroughAnotherDimensionClearsThePreviousWorldOutsideTheNewView(
            GameVersion version, DimensionEnum intermediate) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.prepareChunkRequests();
        f.player.spawned = true;
        f.player.chunkRadius = 8;
        f.player.sendChunk(-7, 0, 1, new byte[]{1}, Level.DIMENSION_OVERWORLD);
        f.player.sendChunk(-6, 0, 1, new byte[]{1}, Level.DIMENSION_OVERWORLD);
        f.player.unloadChunk(-7, 0);
        f.sent.clear();

        int dimension = intermediate.getDimensionData().getDimensionId();
        f.player.preSwitchLevel();
        f.level.setDimensionData(intermediate.getDimensionData());
        f.player.setDimension(dimension);
        f.player.orderChunks();
        assertTrue(f.sent.stream().noneMatch(LevelChunkPacket.class::isInstance),
                "clears sent before the dimension change are ignored");
        f.player.sendChunk(6, 0, 1, new byte[]{1}, dimension);
        f.player.preSwitchLevel();
        f.sent.clear();
        f.level.setDimensionData(DimensionEnum.OVERWORLD.getDimensionData());
        f.player.x = 32.5;
        f.player.chunkRadius = 3;
        f.player.setDimension(Level.DIMENSION_OVERWORLD);
        f.player.orderChunks();
        f.player.orderChunks();

        var clears = f.sent.stream().filter(LevelChunkPacket.class::isInstance).map(LevelChunkPacket.class::cast)
                .filter(packet -> packet.subChunkCount == 0 && packet.dimension == Level.DIMENSION_OVERWORLD).toList();
        assertEquals(List.of(-7, -6), clears.stream().map(packet -> packet.chunkX).sorted().toList());
        assertTrue(clears.stream().allMatch(packet -> packet.chunkZ == 0 && !packet.requestSubChunks));
        assertFalse(f.player.loadQueue.contains(Level.chunkHash(-6, 0)));
        assertFalse(f.player.loadQueue.contains(Level.chunkHash(-7, 0)));
        assertTrue(f.player.usedChunks.isEmpty());

        f.player.preSwitchLevel();
        f.sent.clear();
        f.level.setDimensionData(intermediate.getDimensionData());
        f.player.setDimension(dimension);
        f.player.orderChunks();
        var other = f.sent.stream().filter(LevelChunkPacket.class::isInstance).map(LevelChunkPacket.class::cast).toList();
        assertEquals(1, other.size());
        assertEquals(dimension, other.get(0).dimension);
        assertEquals(6, other.get(0).chunkX);
        assertEquals(0, other.get(0).subChunkCount);
    }

    @Test
    void netEase898RetriesCancelledClearAfterTerrainDrains() throws Exception {
        Fixture f = netEase898(false);
        f.forceNetEasePullMode();
        f.switchToDestination(true);
        f.player.x = 192;
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof LevelChunkPacket && !cancelled.getAndSet(true)) event.setCancelled();
        });
        f.player.orderChunks();
        assertTrue(f.player.needsFullChunkReplacement(HASH));
        assertTrue(f.sent.stream().noneMatch(LevelChunkPacket.class::isInstance));
        for (long index : f.player.loadQueue) f.player.usedChunks.put(index, true);
        f.player.loadQueue.clear();
        f.player.orderChunks();

        assertFalse(f.player.needsFullChunkReplacement(HASH));
        assertEquals(1, f.sent.stream().filter(LevelChunkPacket.class::isInstance).count());
        assertFalse(f.player.usedChunks.containsKey(HASH));
    }

    @Test
    void netEase898ReenteringViewDuringClearKeepsTheNewColumn() throws Exception {
        Fixture f = netEase898(false);
        f.forceNetEasePullMode();
        f.switchToDestination(true);
        f.player.x = 192;
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof LevelChunkPacket) {
                f.player.x = 0;
                f.player.orderChunks();
            }
        });
        f.player.orderChunks();

        assertEquals(0, f.player.x);
        assertTrue(f.sent.stream().noneMatch(LevelChunkPacket.class::isInstance));
        assertTrue(f.player.loadQueue.contains(HASH));
        assertTrue(f.player.needsFullChunkReplacement(HASH));
    }

    private static void assertEmptyColumn(LevelChunkPacket packet) {
        var codec = Bedrock_v898.CODEC;
        var body = PacketBridgeUtil.nukkitPacketToByteBuf(packet);
        var decoded = new org.cloudburstmc.protocol.bedrock.packet.LevelChunkPacket();
        try {
            codec.getPacketDefinition(org.cloudburstmc.protocol.bedrock.packet.LevelChunkPacket.class)
                    .getSerializer().deserialize(body, codec.createHelper(), decoded);
            assertFalse(body.isReadable());
            assertEquals(-12, decoded.getChunkX());
            assertEquals(3, decoded.getChunkZ());
            assertEquals(Level.DIMENSION_OVERWORLD, decoded.getDimension());
            assertTrue(decoded.isRequestSubChunks());
            assertFalse(decoded.isCachingEnabled());
            assertEquals(0, decoded.getSubChunkLimit());
            for (int section = 0; section < 24; section++) {
                assertEquals(1, decoded.getData().readUnsignedByte(), "singleton biome palette");
                assertEquals(0, decoded.getData().readUnsignedByte());
            }
            assertEquals(0, decoded.getData().readUnsignedByte(), "empty border blocks");
            assertFalse(decoded.getData().isReadable());
        } finally {
            if (decoded.getData() != null) decoded.release();
            body.release();
        }
    }

    @Test
    void unsentOldColumnStillUsesPullMode() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.switchToDestination(false);
        f.deliverColumn();

        assertTrue(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).requestSubChunks);
        assertFalse(f.player.checkTeleportPosition());
    }

    @Test
    void leavingTheOverlapBeforeDeliveryDropsTheReplacement() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.switchToDestination(true);
        f.player.x = (f.player.chunkRadius + 2) << 4;
        f.player.orderChunks();
        assertFalse(f.player.loadQueue.contains(HASH));
        f.player.x = 0;
        f.player.orderChunks();
        f.sent.clear();
        f.deliverColumn();

        assertTrue(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).requestSubChunks);
    }

    @Test
    void dimensionChangeClearsTheOldColumnBeforeDelivery() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.switchToDestination(true);
        f.player.setDimension(Level.DIMENSION_NETHER);
        f.sent.clear();
        f.deliverColumn();

        assertTrue(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).requestSubChunks);
    }

    @ParameterizedTest
    @CsvSource({"V1_26_70,false,true", "V1_21_124,false,true", "V1_21_120,false,false",
            "V1_21_130_NETEASE,false,false", "V1_26_70,true,false"})
    void dimensionLandingDoesNotWaitForTheClientToEchoSuccess(
            GameVersion version, boolean interrupted, boolean correct) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.player.y = 112;
        f.prepareLanding(0, true);
        f.player.setDimension(Level.DIMENSION_NETHER);
        f.sent.clear();
        f.useNativePacketEvents(event -> {
            if (interrupted && event.getPacket() instanceof PlayerActionPacket) f.player.preSwitchLevel();
        });

        f.deliverColumn();
        assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        var action = assertInstanceOf(PlayerActionPacket.class, f.sent.get(1));
        assertEquals(PlayerActionPacket.ACTION_DIMENSION_CHANGE_SUCCESS, action.action);
        assertEquals(correct ? 3 : 2, f.sent.size());
        if (correct) {
            var move = assertInstanceOf(MovePlayerPacket.class, f.sent.get(2));
            assertEquals(MovePlayerPacket.MODE_RESET, move.mode);
            assertEquals(113.62f, move.y, 0.001f);
        }
    }

    @Test
    void aNeighbourFinishingFirstDoesNotReleaseTheDimensionLanding() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = GameVersion.V1_26_70;
        f.player.protocol = f.player.gameVersion.getProtocol();
        f.prepareLanding(0, true);
        f.player.setDimension(Level.DIMENSION_NETHER);
        f.sent.clear();
        f.useNativePacketEvents(event -> {});

        LevelChunkPacket neighbour = new LevelChunkPacket();
        neighbour.chunkX = 1;
        f.player.sendChunk(1, 0, neighbour);
        assertEquals(1, f.sent.size());
        f.deliverColumn();
        assertInstanceOf(LevelChunkPacket.class, f.sent.get(1));
        assertInstanceOf(PlayerActionPacket.class, f.sent.get(2));
        assertInstanceOf(MovePlayerPacket.class, f.sent.get(3));
        assertEquals(4, f.sent.size());
    }

    @Test
    void cancelledReplacementRetriesInFullAndOnlyOnce() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.switchToDestination(true);
        doReturn(true).when(f.server).isPrimaryThread();
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof LevelChunkPacket && !cancelled.getAndSet(true)) event.setCancelled();
        });

        f.deliverColumn();
        assertTrue(f.sent.isEmpty());
        assertFalse(f.player.checkTeleportPosition());
        assertTrue(f.player.loadQueue.contains(HASH));

        f.player.orderChunks();
        f.sent.clear();
        f.deliverColumn();
        assertFalse(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).requestSubChunks);
        assertTrue(f.player.checkTeleportPosition());

        f.player.onChunkChanged(f.terrain);
        f.deliverColumn();
        assertTrue(assertInstanceOf(LevelChunkPacket.class, f.sent.get(1)).requestSubChunks);
    }

    @Test
    void onlyTheSwitchingRecipientNeedsFullTerrainFromASharedCallback() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.switchToDestination(true);
        Player other = mock(Player.class);
        field(other, "usedChunks", new HashMap<>(java.util.Map.of(HASH, false)));
        when(other.getLoaderId()).thenReturn(2);
        when(other.getLevel()).thenReturn(f.level);
        when(other.isConnected()).thenReturn(true);
        when(other.getGameVersion()).thenReturn(VERSION);
        when(other.isSubChunkPullMode()).thenReturn(true);
        f.level.requestChunk(0, 0, other);

        f.deliverColumn();

        assertFalse(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).requestSubChunks);
        verify(other).sendChunk(eq(0), eq(0), argThat(packet ->
                packet instanceof LevelChunkPacket column && column.requestSubChunks));
    }

    @Test
    void switchingAgainBeforeTheFirstSendStillReplacesTheOriginalTerrain() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.spawned = true;
        f.player.level = mock(Level.class);
        f.player.usedChunks.put(HASH, true);
        f.player.preSwitchLevel();
        f.switchToDestination(false);
        f.deliverColumn();

        assertFalse(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).requestSubChunks);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void acceptedPullShellMustRemainServiceableWhenReloadDisablesNewPullChunks(boolean disable) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.sendShell();
        assertEquals(Boolean.TRUE, f.player.usedChunks.get(HASH), "Native accepted pull shell marks initial column ready");
        assertTrue(f.player.isSubChunkPullMode());
        if (disable) {
            f.reload(false, false);
            assertFalse(f.player.isSubChunkPullMode(), "Actual Server YAML reload replaced live mode config");
        }
        f.sent.clear();
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        boolean answered = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .flatMap(packet -> packet.subChunks.stream())
                .anyMatch(entry -> entry.result == SubChunkRequestResult.SUCCESS);
        assertTrue(f.player.orderChunks());
        boolean retry = ((LongLinkedOpenHashSet) field(f.player, "loadQueue")).contains(HASH)
                || !Boolean.TRUE.equals(f.player.usedChunks.get(HASH));
        assertTrue(answered || retry, "Previously accepted pull shell got neither requested terrain nor fresh full retry after reload");
    }

    @ParameterizedTest
    @CsvSource({"V1_21_124_NETEASE,false", "V1_21_130_NETEASE,false",
            "V1_21_124_NETEASE,true", "V1_21_130_NETEASE,true", "V1_18_0,false", "V1_21_120,true",
            "V1_21_124,false", "V1_21_124,true", "V1_21_130,false", "V1_21_130,true",
            "V1_26_30,true", "V1_26_70,false", "V1_26_70,true"})
    void worldSwitchHonorsLateOrQueuedBlobMissesBeforeAnyNewColumn(GameVersion version, boolean queued) throws Exception {
        Fixture f = cachedColumns(version);
        f.deliverColumn();
        var column = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertTrue(column.cacheEnabled);
        long hash = column.blobIds[0];
        var store = f.server.getClientCacheBlobStore();
        byte[] expected = store.get(hash);
        assertNotNull(expected);
        var handle = new PlayerHandle(f.player);
        var status = new ClientCacheBlobStatusPacket();
        status.missHashes = new long[]{hash};
        var flow = f.player.subChunkRequestState;
        int epoch = flow.epoch();
        if (queued) {
            flow.accountResponseBytes(0, flow.remainingResponseBytes(0));
            ClientCacheBlobStatusProcessor.INSTANCE.handle(handle, status);
            assertEquals(1, flow.deferredMissHashCount());
        }

        f.switchToDestination(true);
        assertNotEquals(epoch, flow.epoch());
        assertFalse(f.player.usedChunks.containsKey(HASH));
        if (!queued) ClientCacheBlobStatusProcessor.INSTANCE.handle(handle, status);
        f.networkTick(1);
        assertEquals(1, f.sent.stream().filter(ClientCacheMissResponsePacket.class::isInstance).count());
        var reply = assertInstanceOf(ClientCacheMissResponsePacket.class, f.sent.get(0));
        assertArrayEquals(new long[]{hash}, reply.hashes);
        assertArrayEquals(expected, reply.payloads[0]);
        assertEquals(0, flow.deferredMissHashCount());
    }

    @Test
    void switchingDuringCacheResponseKeepsTheUnsentHashesAndByteBudget() throws Exception {
        Fixture f = netEase898(true);
        f.prepareChunkRequests();
        byte[] first = {1};
        byte[] second = {2};
        long a = XXHash64.hash(first);
        long b = XXHash64.hash(second);
        assertTrue(f.player.tryTrackClientCacheBlob(a, first));
        assertTrue(f.player.tryTrackClientCacheBlob(b, second));
        var flow = f.player.subChunkRequestState;
        flow.accountResponseBytes(0, flow.remainingResponseBytes(0) - ClientCacheBlobStatusProcessor.missEntryBytes(1));
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof ClientCacheMissResponsePacket && f.sent.isEmpty()) f.player.preSwitchLevel();
        });
        var status = new ClientCacheBlobStatusPacket();
        status.missHashes = new long[]{a, b};
        ClientCacheBlobStatusProcessor.INSTANCE.handle(new PlayerHandle(f.player), status);
        assertArrayEquals(new long[]{a}, assertInstanceOf(ClientCacheMissResponsePacket.class, f.sent.get(0)).hashes);
        assertEquals(1, flow.deferredMissHashCount());
        assertEquals(0, flow.remainingResponseBytes(0));
        f.networkTick(1);
        var replies = f.sent.stream().filter(ClientCacheMissResponsePacket.class::isInstance)
                .map(ClientCacheMissResponsePacket.class::cast).toList();
        assertEquals(2, replies.size());
        assertArrayEquals(new long[]{a}, replies.get(0).hashes);
        assertArrayEquals(new long[]{b}, replies.get(1).hashes);
        assertEquals(0, flow.deferredMissHashCount());
        assertEquals(0, f.player.blobCacheState.getPendingSize());
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_130_NETEASE", "V1_18_0", "V1_21_120", "V1_21_130", "V1_26_70"})
    void disconnectReleasesBlobPinsRetainedAcrossWorldSwitches(GameVersion version) throws Exception {
        Fixture f = cachedColumns(version);
        var source = mock(cn.nukkit.network.SourceInterface.class);
        var player = new Player(source, 1L, new java.net.InetSocketAddress("127.0.0.1", 19132));
        field(player, "server", f.server);
        field(f.server, "playerList", new HashMap<>());
        doReturn(MockServer.get().getPluginManager()).when(f.server).getPluginManager();
        doReturn(MockServer.get().getLogger()).when(f.server).getLogger();
        doReturn(mock(cn.nukkit.lang.BaseLang.class)).when(f.server).getLanguage();
        doNothing().when(f.server).removePlayer(player);
        player.gameVersion = f.player.gameVersion;
        player.protocol = player.gameVersion.getProtocol();
        player.setClientCacheSupported(true);
        byte[] payload = {1, 2, 3};
        assertTrue(player.tryTrackClientCacheBlob(XXHash64.hash(payload), payload));
        var store = f.server.getClientCacheBlobStore();
        player.preSwitchLevel();
        player.preSwitchLevel();
        assertTrue(store.pinnedByteSize() > 0);
        player.close("", "", false);
        verify(source).close(player, "");
        assertNull(player.blobCacheState);
        assertEquals(0, store.pinnedByteSize());
    }

    @Test
    void disablingClientCacheStillAnswersPreviouslyIssuedBlobMiss() throws Exception {
        Fixture f = new Fixture(directory, true);
        byte[] bytes = {3, 1, 4, 1, 5};
        long hash = XXHash64.hash(bytes);
        ClientCacheBlobStore store = f.server.getClientCacheBlobStore();
        store.put(hash, bytes);
        PlayerBlobCacheState state = new PlayerBlobCacheState(store, 16);
        field(f.player, "blobCacheState", state);
        field(f.player, "clientCacheSupported", true);
        assertTrue(state.tryOpenTransaction(new long[]{hash}, 0));
        assertTrue(f.player.isClientBlobCacheActive());
        f.reload(true, false);
        assertFalse(f.player.isClientBlobCacheActive());
        ClientCacheBlobStatusPacket status = new ClientCacheBlobStatusPacket();
        status.missHashes = new long[]{hash};
        ClientCacheBlobStatusProcessor.INSTANCE.handle(new PlayerHandle(f.player), status);
        assertTrue(f.sent.stream().anyMatch(ClientCacheMissResponsePacket.class::isInstance));
        assertEquals(0, state.getPendingSize());
    }

    @Test
    void defaultDisabledModeDoesNotAcceptUnissuedRequests() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.reload(false, false);
        f.player.usedChunks.put(HASH, Boolean.TRUE);
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        assertFalse(f.sent.stream().anyMatch(SubChunkPacket.class::isInstance));
    }

    @Test
    void rejectedShellNeverCreatesAnObligation() throws Exception {
        Fixture f = new Fixture(directory, false);
        LevelChunkPacket shell = new LevelChunkPacket();
        shell.requestSubChunks = true;
        doReturn(false).when(f.player).dataPacket(any(DataPacket.class));
        f.player.sendChunk(0, 0, shell);
        f.reload(false, false);
        doAnswer(call -> { f.sent.add(call.getArgument(0)); return true; })
                .when(f.player).dataPacket(any(DataPacket.class));
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        assertFalse(f.sent.stream().anyMatch(SubChunkPacket.class::isInstance));
    }

    @Test
    void fullReplacementRetiresTheOldPullObligation() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.sendShell();
        f.reload(false, false);
        LevelChunkPacket full = new LevelChunkPacket();
        full.data = new byte[0];
        f.player.sendChunk(0, 0, full);
        f.sent.clear();
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        assertFalse(f.sent.stream().anyMatch(SubChunkPacket.class::isInstance));
    }

    @Test
    void worldResetRetiresAllIssuedPullObligations() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.sendShell();
        f.reload(false, false);
        f.player.preSwitchLevel();
        f.sent.clear();
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        assertFalse(f.sent.stream().anyMatch(SubChunkPacket.class::isInstance));
    }

    private Fixture switchToViewEdge(GameVersion version) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.prepareChunkRequests();
        f.player.spawned = true;
        f.player.chunkRadius = 8;
        f.player.x = -32;
        f.sendShell();
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 7);
        f.player.preSwitchLevel();
        f.player.x = -128;
        f.sent.clear();
        f.player.orderChunks();
        assertTrue(f.sent.stream().noneMatch(LevelChunkPacket.class::isInstance));
        return f;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void onlyOverlappingColumnsStillInTheQueueGetAnEarlyClear(boolean loading) throws Exception {
        Fixture f = switchToViewEdge(GameVersion.V1_21_130_NETEASE);
        f.player.usedChunks.put(Level.chunkHash(-8, 0), true);
        if (loading) f.player.usedChunks.put(HASH, false);
        doReturn(21).when(f.server).getTick();
        f.player.orderChunks();
        f.networkTick(26);

        assertTrue(f.player.loadQueue.contains(HASH));
        assertEquals(loading, f.player.usedChunks.containsKey(HASH));
        assertEquals(loading ? 0 : 1, f.sent.stream().filter(LevelChunkPacket.class::isInstance).count());
        assertEquals(!loading, f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .flatMap(packet -> packet.subChunks.stream())
                .anyMatch(entry -> entry.offset.y == 7 && entry.result == SubChunkRequestResult.SUCCESS_ALL_AIR));
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE", "V1_21_124", "V1_21_130"})
    void leavingTheViewBeforeReplacementStillClearsTheOldHighSections(GameVersion version) throws Exception {
        Fixture f = switchToViewEdge(version);
        assertTrue(f.player.loadQueue.remove(HASH));
        f.sendShell();
        f.sent.clear();

        f.player.x = -128.1;
        f.player.orderChunks();
        f.networkTick(25);
        f.networkTick(50);

        assertFalse(f.player.usedChunks.containsKey(HASH));
        assertFalse(f.player.subChunkRequestState.hasPullChunk(HASH));
        assertTrue(f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .filter(packet -> packet.centerPosition.equals(new BlockVector3(0, 0, 0)))
                .flatMap(packet -> packet.subChunks.stream())
                .anyMatch(entry -> entry.offset.y == 7 && entry.result == SubChunkRequestResult.SUCCESS_ALL_AIR));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reloadingAtTheEdgeKeepsOnlyUnfinishedWorldReplacements(boolean delivered) throws Exception {
        Fixture f = switchToViewEdge(GameVersion.V1_21_130_NETEASE);
        assertTrue(f.player.loadQueue.remove(HASH));
        f.sendShell();
        for (int y = -4; y <= (delivered ? 7 : 6); y++) {
            f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, y);
        }
        f.sendShell();
        f.sent.clear();
        f.player.x = -128.1;
        f.player.orderChunks();

        assertFalse(f.player.usedChunks.containsKey(HASH));
        assertEquals(!delivered, f.player.needsPullChunkReplacement(HASH));
        assertEquals(delivered ? 0 : 1, f.sent.stream().filter(LevelChunkPacket.class::isInstance).count());
    }

    @Test
    void leavingDuringAnInitialFillDoesNotClearOrdinaryTerrain() throws Exception {
        Fixture f = netEase898(false);
        f.prepareChunkRequests();
        f.player.spawned = true;
        f.player.chunkRadius = 8;
        f.player.x = -32;
        f.sendShell();
        f.networkTick(25);
        assertTrue(f.player.subChunkRequestState.hasDeferred());
        f.sent.clear();

        f.player.x = -128.1;
        f.player.orderChunks();
        assertFalse(f.player.usedChunks.containsKey(HASH));
        assertFalse(f.player.needsPullChunkReplacement(HASH));
        assertTrue(f.sent.stream().noneMatch(LevelChunkPacket.class::isInstance));
    }

    @Test
    void switchingWorldsAfterLeavingViewStillClearsTheOldTerrain() throws Exception {
        Fixture f = netEase898(false);
        doReturn(java.util.Map.of()).when(f.level).getChunkEntities(anyInt(), anyInt());
        f.player.spawned = true;
        f.player.chunkRadius = 8;
        f.sendShell();
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 18);

        f.player.x = 192;
        f.player.orderChunks();
        assertFalse(f.player.usedChunks.containsKey(HASH));
        assertFalse(f.player.subChunkRequestState.hasPullChunk(HASH));
        assertFalse(f.player.needsPullChunkReplacement(HASH), "ordinary movement must not create a transfer");
        f.player.preSwitchLevel();
        f.player.x = 0;
        f.sent.clear();
        f.player.orderChunks();
        f.networkTick(5);

        assertTrue(f.player.needsPullChunkReplacement(HASH));
        assertTrue(f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .anyMatch(packet -> packet.centerPosition.equals(new BlockVector3(0, 0, 0))
                        && packet.subChunks.stream().anyMatch(section -> section.offset.y == 18
                        && section.result == SubChunkRequestResult.SUCCESS_ALL_AIR)));
        f.sendShell();
        f.networkTick(40);
        assertEquals(1, successfulEntries(f));
    }

    @Test
    void unloadedColumnHistoryClearsEvictionsWithoutRevivingSubscriptions() throws Exception {
        Fixture f = netEase898(false);
        doReturn(java.util.Map.of()).when(f.level).getChunkEntities(anyInt(), anyInt());
        f.player.spawned = true;
        for (int x = 0; x < 4; x++) {
            var shell = new LevelChunkPacket();
            shell.requestSubChunks = true;
            shell.subChunkLimit = 10;
            shell.chunkX = x;
            shell.data = new byte[]{0};
            f.player.sendChunk(x, 0, shell);
            f.player.unloadChunk(x, 0);
        }
        assertTrue(f.player.usedChunks.isEmpty());
        assertFalse(f.player.subChunkRequestState.hasPullChunks());
        f.player.x = 256;
        f.player.chunkRadius = 3;
        f.player.orderChunks();
        f.networkTick(5);
        var evicted = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast);
        assertEquals(List.of(0, 1), evicted.map(packet -> packet.centerPosition.x).sorted().toList());
        f.player.preSwitchLevel();
        f.player.orderChunks();
        f.networkTick(10);
        var clears = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast).toList();
        assertEquals(List.of(0, 1, 2, 3), clears.stream().map(packet -> packet.centerPosition.x).sorted().toList());
        assertTrue(clears.stream().allMatch(packet -> packet.subChunks.size() == 11
                && packet.subChunks.stream().allMatch(entry -> entry.result == SubChunkRequestResult.SUCCESS_ALL_AIR)));
        assertTrue(f.player.usedChunks.isEmpty());
        assertFalse(f.player.subChunkRequestState.hasPullChunks());
        assertFalse(f.player.needsPullChunkReplacement(Level.chunkHash(0, 0)));
        assertFalse(f.player.needsPullChunkReplacement(Level.chunkHash(1, 0)));
        assertTrue(f.player.needsPullChunkReplacement(Level.chunkHash(2, 0)));
        assertTrue(f.player.needsPullChunkReplacement(Level.chunkHash(3, 0)));

        f.sent.clear();
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof SubChunkPacket packet && packet.centerPosition.x == 2) {
                event.setCancelled();
            }
        });
        f.networkTick(30);
        f.networkTick(31);
        var retries = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast);
        assertEquals(List.of(3), retries.map(packet -> packet.centerPosition.x).toList(),
                "an intercepted retry must neither block other clears nor revive evicted ones");
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_21_124_NETEASE", "V1_21_130_NETEASE"})
    void movementClearsEvictedFullColumnsBeforeTheSwitch(GameVersion version) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.prepareChunkRequests();
        f.player.spawned = true;
        f.player.chunkRadius = 3;
        f.player.x = 256;
        for (int x = 0; x < 4; x++) {
            f.player.sendChunk(x, 0, 1, new byte[]{1}, 0);
            f.player.unloadChunk(x, 0);
        }
        f.sent.clear();
        f.player.orderChunks();
        var evicted = f.sent.stream().filter(LevelChunkPacket.class::isInstance).map(LevelChunkPacket.class::cast).toList();
        assertEquals(List.of(0, 1), evicted.stream().map(packet -> packet.chunkX).sorted().toList());
        f.player.preSwitchLevel();
        f.player.orderChunks();
        var all = f.sent.stream().filter(LevelChunkPacket.class::isInstance).map(LevelChunkPacket.class::cast).toList();
        assertEquals(List.of(0, 1, 2, 3), all.stream().map(packet -> packet.chunkX).sorted().toList());
        assertTrue(all.stream().allMatch(packet -> !packet.requestSubChunks && packet.subChunkCount == 0));
        assertTrue(f.player.usedChunks.isEmpty());
    }

    @Test
    void unloadRetiresIssuedPullObligation() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.sendShell();
        f.reload(false, false);
        doReturn(java.util.Map.of()).when(f.level).getChunkEntities(0, 0, false);
        doNothing().when(f.level).unregisterChunkLoader(f.player, 0, 0);
        f.player.unloadChunk(0, 0);
        f.sent.clear();
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        assertFalse(f.sent.stream().anyMatch(SubChunkPacket.class::isInstance));
    }

    @Test
    void changedChunkRetiresReceiptWhenItsSubscriptionIsRemoved() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.sendShell();
        f.reload(false, false);
        f.player.onChunkChanged(f.terrain);
        f.sent.clear();
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        assertFalse(f.sent.stream().anyMatch(SubChunkPacket.class::isInstance),
                "onChunkChanged removed usedChunks, so its receipt must not survive outside the subscription set");
    }

    @Test
    void receiptForOneChunkCannotEnableAnotherLoadedFullChunk() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.sendShell();
        f.reload(false, false);
        LevelDBChunk other = LevelDBChunk.getEmptyChunk(1, 0, f.terrain.getProvider());
        other.setBlock(0, 64, 0, BlockID.STONE);
        doReturn(other).when(f.level).getChunkIfLoaded(1, 0);
        f.player.usedChunks.put(Level.chunkHash(1, 0), Boolean.TRUE);
        SubChunkRequestPacket request = f.request();
        request.subChunkPosition.x = 1;
        f.sent.clear();
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), request);
        assertTrue(f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .flatMap(packet -> packet.subChunks.stream())
                .noneMatch(entry -> entry.result == SubChunkRequestResult.SUCCESS));
    }

    @Test
    void nestedSubChunkCallbackCannotReuseEntryBudgetBeforeOuterFlushReturns() throws Exception {
        Fixture f = new Fixture(directory, false);
        doReturn(10).when(f.server).getTick();
        assertEquals(1, f.server.getServerConfig().chunkSettings().subChunkEntriesPerTick());
        f.sendShell();
        f.sent.clear();
        java.util.concurrent.atomic.AtomicInteger callbacks = new java.util.concurrent.atomic.AtomicInteger();
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof SubChunkPacket && callbacks.getAndIncrement() == 0)
                SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        });
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        PlayerSubChunkRequestState flow = (PlayerSubChunkRequestState) field(f.player, "subChunkRequestState");
        assertEquals(1, callbacks.get(), "outer entry must be reserved before its packet listener runs");
        assertEquals(1, f.sent.stream().filter(SubChunkPacket.class::isInstance).count());
        assertEquals(1, flow.deferredPacketCount());
        doReturn(11).when(f.server).getTick();
        SubChunkRequestProcessor.tickRequests(new PlayerHandle(f.player));
        assertEquals(2, f.sent.stream().filter(SubChunkPacket.class::isInstance).count());
        assertEquals(0, flow.deferredPacketCount());
    }

    @Test
    void worldResetInsideSubChunkFlushMustNotRefillOldLedgersOrQueue() throws Exception {
        Fixture f = new Fixture(directory, false);
        doReturn(10).when(f.server).getTick();
        f.sendShell();
        f.sent.clear();
        java.util.concurrent.atomic.AtomicInteger callbacks = new java.util.concurrent.atomic.AtomicInteger();
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof SubChunkPacket) {
                callbacks.incrementAndGet();
                f.player.preSwitchLevel();
                f.player.level = mock(Level.class);
            }
        });
        SubChunkRequestPacket request = f.request();
        request.positionOffsets.add(new BlockVector3(0, 0, 0));
        request.positionOffsets.add(new BlockVector3(0, 1, 0));
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), request);
        SubChunkRequestProcessor.tickRequests(new PlayerHandle(f.player));
        assertEquals(1, callbacks.get(), "the queued request must reach its native send callback");
        PlayerSubChunkRequestState flow = (PlayerSubChunkRequestState) field(f.player, "subChunkRequestState");
        assertEquals(1, flow.remainingEntryBudget(10, 1), "old callback must not refill new-world spent ledger");
        assertEquals(0, flow.deferredPacketCount(), "old residual offsets must not reappear after world reset");
        assertFalse(flow.responseBytesExceeded(10));
    }

    @Test
    void replacingShellDuringCacheFlushDropsTheUnsentRawFill() throws Exception {
        Fixture f = new Fixture(directory, true);
        f.reload(true, true, 4);
        doReturn(10).when(f.server).getTick();
        field(f.player, "blobCacheState", new PlayerBlobCacheState(f.server.getClientCacheBlobStore(), 1));
        field(f.player, "clientCacheSupported", true);
        f.terrain.setBlock(0, 80, 0, BlockID.DIRT);
        f.sendShell();
        f.sent.clear();
        var flow = f.player.subChunkRequestState;
        Object original = flow.columnReceipt(HASH);
        var fill = new PlayerChunkTransfer.ColumnRefresh(original);
        fill.subChunkPosition = new BlockVector3(0, 0, 0);
        fill.positionOffsets.add(new BlockVector3(0, 4, 0));
        fill.positionOffsets.add(new BlockVector3(0, 5, 0));
        assertTrue(flow.tryDefer(fill));
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof SubChunkPacket && flow.columnReceipt(HASH) == original) {
                flow.onColumnSent(HASH, 10, true);
            }
        });

        SubChunkRequestProcessor.tickRequests(new PlayerHandle(f.player));
        assertNotSame(original, flow.columnReceipt(HASH));
        assertEquals(1, successfulEntries(f), "the raw part belongs to the previous shell");
        assertEquals(0, failedEntries(f));
        assertEquals(0, flow.inFlightOffsetCount());
        assertFalse(flow.hasDeferred());
        assertFalse(flow.isColumnDataReady(HASH, 10, 200));
    }

    @Test
    void midRequestCacheFlushRechecksBudgetSpentByNestedRequest() throws Exception {
        Fixture f = new Fixture(directory, true);
        f.reload(true, true, 4);
        doReturn(10).when(f.server).getTick();
        field(f.player, "blobCacheState", new PlayerBlobCacheState(f.server.getClientCacheBlobStore(), 1));
        field(f.player, "clientCacheSupported", true);
        for (int section = 0; section < 6; section++) {
            f.terrain.setBlock(0, 64 + section * 16, 0, BlockID.STONE);
        }
        f.sendShell();
        f.sent.clear();
        java.util.concurrent.atomic.AtomicInteger callbacks = new java.util.concurrent.atomic.AtomicInteger();
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof SubChunkPacket && callbacks.getAndIncrement() == 0) {
                SubChunkRequestPacket nested = f.request();
                nested.positionOffsets.add(new BlockVector3(0, 4, 0));
                nested.positionOffsets.add(new BlockVector3(0, 5, 0));
                SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), nested);
            }
        });
        SubChunkRequestPacket outer = f.request();
        for (int section = 0; section < 4; section++) outer.positionOffsets.add(new BlockVector3(0, section, 0));
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), outer);
        PlayerSubChunkRequestState flow = (PlayerSubChunkRequestState) field(f.player, "subChunkRequestState");
        assertEquals(4, successfulEntries(f), "nested flush must share the live entry ledger with its caller");
        assertEquals(0, flow.remainingEntryBudget(10, 4));
        assertEquals(2, flow.deferredOffsetCount() + flow.inFlightOffsetCount(),
                "outer residual must survive in the request or completed-answer queue until the next tick");
        doReturn(11).when(f.server).getTick();
        SubChunkRequestProcessor.tickRequests(new PlayerHandle(f.player));
        assertEquals(6, successfulEntries(f));
        assertFalse(flow.hasDeferred());
    }

    @Test
    void nestedDeferredDrainCannotReuseOuterRemainingBudget() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.reload(true, false, 4);
        doReturn(10).when(f.server).getTick();
        f.sendShell();
        f.sent.clear();
        PlayerSubChunkRequestState flow = (PlayerSubChunkRequestState) field(f.player, "subChunkRequestState");
        for (int i = 0; i < 5; i++) assertTrue(flow.tryDefer(f.request()));
        java.util.concurrent.atomic.AtomicInteger callbacks = new java.util.concurrent.atomic.AtomicInteger();
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof SubChunkPacket && callbacks.getAndIncrement() == 0) {
                SubChunkRequestProcessor.tickRequests(new PlayerHandle(f.player));
            }
        });
        SubChunkRequestProcessor.tickRequests(new PlayerHandle(f.player));
        assertEquals(4, successfulEntries(f), "nested drain must exhaust the same per-tick entry ledger");
        assertEquals(1, flow.deferredPacketCount());
        doReturn(11).when(f.server).getTick();
        SubChunkRequestProcessor.tickRequests(new PlayerHandle(f.player));
        assertEquals(5, successfulEntries(f));
        assertFalse(flow.hasDeferred());
    }

    @Test
    void resetInsideAsyncDispatchCannotReleaseNewEpochCreditOrRefillItsLedger() throws Exception {
        Fixture f = new Fixture(directory, false);
        doReturn(10).when(f.server).getTick();
        List<Runnable> workers = captureSerialization(f);
        f.sendShell();
        f.sent.clear();
        java.util.concurrent.atomic.AtomicInteger callbacks = new java.util.concurrent.atomic.AtomicInteger();
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof SubChunkPacket && callbacks.getAndIncrement() == 0) {
                f.player.preSwitchLevel();
                f.player.usedChunks.put(HASH, Boolean.FALSE);
                try { f.sendShell(); } catch (Exception failure) { throw new RuntimeException(failure); }
                SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
            }
        });
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        assertEquals(1, workers.size());
        workers.remove(0).run();
        SubChunkRequestProcessor.tickRequests(new PlayerHandle(f.player));
        PlayerSubChunkRequestState flow = (PlayerSubChunkRequestState) field(f.player, "subChunkRequestState");
        assertEquals(1, callbacks.get(), "the old completion must reach its send listener");
        assertEquals(1, workers.size(), "the listener must submit fresh-epoch work");
        assertEquals(1, flow.inFlightOffsetCount(), "old completion must not release the new epoch's credit");
        assertEquals(1, flow.remainingEntryBudget(10, 1), "old accounting must not refill the cleared ledger");
        f.sent.clear();
        doReturn(11).when(f.server).getTick();
        workers.remove(0).run();
        SubChunkRequestProcessor.tickRequests(new PlayerHandle(f.player));
        assertEquals(1, successfulEntries(f));
        assertEquals(0, flow.inFlightOffsetCount());
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void subChunkAndMissShareTheActualByteLedgerInEitherOrder(boolean missFirst) throws Exception {
        Fixture f = new Fixture(directory, true);
        f.reload(true, true, 16);
        doReturn(10).when(f.server).getTick();
        f.sendShell();
        f.sent.clear();
        PlayerSubChunkRequestState flow = (PlayerSubChunkRequestState) field(f.player, "subChunkRequestState");
        int budget = flow.remainingResponseBytes(10);
        byte[] payload = new byte[(missFirst ? budget - 64 : 128) - 13];
        long hash = XXHash64.hash(payload);
        ClientCacheBlobStore store = f.server.getClientCacheBlobStore();
        store.put(hash, payload);
        PlayerBlobCacheState cache = new PlayerBlobCacheState(store, 16);
        field(f.player, "blobCacheState", cache);
        assertTrue(cache.tryOpenTransaction(new long[]{hash}, 10));
        ClientCacheBlobStatusPacket miss = new ClientCacheBlobStatusPacket();
        miss.missHashes = new long[]{hash};
        PlayerHandle handle = new PlayerHandle(f.player);

        if (missFirst) ClientCacheBlobStatusProcessor.INSTANCE.handle(handle, miss);
        offerRawAnswer(f, missFirst ? 128 : budget - 64);
        SubChunkRequestProcessor.tickRequests(handle);
        if (!missFirst) ClientCacheBlobStatusProcessor.INSTANCE.handle(handle, miss);

        assertEquals(64, flow.remainingResponseBytes(10), "the second producer must leave the first producer's reservation intact");
        assertEquals(missFirst ? 0 : 1, successfulEntries(f));
        assertEquals(missFirst ? 1 : 0, f.sent.stream().filter(ClientCacheMissResponsePacket.class::isInstance).count());
        assertEquals(missFirst ? 0 : 1, flow.deferredMissHashCount());
        assertEquals(missFirst, flow.hasCompletions());
        doReturn(11).when(f.server).getTick();
        ClientCacheBlobStatusProcessor.drainDeferredMissResponses(handle);
        SubChunkRequestProcessor.tickRequests(handle);
        assertEquals(1, successfulEntries(f));
        assertEquals(1, f.sent.stream().filter(ClientCacheMissResponsePacket.class::isInstance).count());
        assertFalse(flow.hasCompletions());
        assertEquals(0, flow.inFlightOffsetCount());
        assertEquals(0, cache.getPendingSize());
    }

    @Test
    void oversizedSubChunkEntryProgressesOnlyOncePerFreshTick() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.reload(true, false, 16);
        doReturn(10).when(f.server).getTick();
        f.sendShell();
        f.sent.clear();
        PlayerSubChunkRequestState flow = (PlayerSubChunkRequestState) field(f.player, "subChunkRequestState");
        int budget = flow.remainingResponseBytes(10);
        offerRawAnswer(f, budget + 128, budget + 128);
        PlayerHandle handle = new PlayerHandle(f.player);
        SubChunkRequestProcessor.tickRequests(handle);
        SubChunkRequestProcessor.tickRequests(handle);
        assertEquals(1, successfulEntries(f));
        assertEquals(1, flow.inFlightOffsetCount());
        assertTrue(flow.responseBytesExceeded(10));
        doReturn(11).when(f.server).getTick();
        SubChunkRequestProcessor.tickRequests(handle);
        assertEquals(2, successfulEntries(f));
        assertEquals(0, flow.inFlightOffsetCount());
    }

    @Test
    void subChunkFlushReservesBytesBeforeANestedMissCallback() throws Exception {
        Fixture f = new Fixture(directory, true);
        f.reload(true, true, 16);
        doReturn(10).when(f.server).getTick();
        f.sendShell();
        f.sent.clear();
        PlayerSubChunkRequestState flow = (PlayerSubChunkRequestState) field(f.player, "subChunkRequestState");
        int budget = flow.remainingResponseBytes(10);
        byte[] payload = new byte[128 - 13];
        long hash = XXHash64.hash(payload);
        ClientCacheBlobStore store = f.server.getClientCacheBlobStore();
        store.put(hash, payload);
        PlayerBlobCacheState cache = new PlayerBlobCacheState(store, 16);
        field(f.player, "blobCacheState", cache);
        assertTrue(cache.tryOpenTransaction(new long[]{hash}, 10));
        PlayerHandle handle = new PlayerHandle(f.player);
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof SubChunkPacket) {
                ClientCacheBlobStatusPacket miss = new ClientCacheBlobStatusPacket();
                miss.missHashes = new long[]{hash};
                ClientCacheBlobStatusProcessor.INSTANCE.handle(handle, miss);
            }
        });
        offerRawAnswer(f, budget - 64);

        SubChunkRequestProcessor.tickRequests(handle);

        assertEquals(1, successfulEntries(f));
        assertEquals(64, flow.remainingResponseBytes(10));
        assertEquals(1, flow.deferredMissHashCount());
        assertEquals(0, f.sent.stream().filter(ClientCacheMissResponsePacket.class::isInstance).count());
        assertEquals(1, cache.getPendingSize());
        doReturn(11).when(f.server).getTick();
        ClientCacheBlobStatusProcessor.drainDeferredMissResponses(handle);
        assertEquals(1, f.sent.stream().filter(ClientCacheMissResponsePacket.class::isInstance).count());
        assertEquals(0, cache.getPendingSize());
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void failedOrCancelledSectionRemainsMissingAfterNeighborSucceeds(boolean cancelled) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.reload(true, false, 8);
        doReturn(10).when(f.server).getTick();
        f.sendShell();
        f.sent.clear();
        PlayerSubChunkRequestState flow = (PlayerSubChunkRequestState) field(f.player, "subChunkRequestState");
        if (cancelled) {
            f.useNativePacketEvents(event -> {
                if (event.getPacket() instanceof SubChunkPacket packet && packet.centerPosition.y == 4) event.setCancelled(true);
            });
        } else {
            doReturn(null).when(f.level).getChunkIfLoaded(0, 0);
        }
        PlayerHandle handle = new PlayerHandle(f.player);
        SubChunkRequestProcessor.INSTANCE.handle(handle, f.request());
        assertEquals(0, flow.inFlightOffsetCount(), "a failed attempt releases active work credit");
        assertFalse(flow.isColumnDataReady(HASH, 10, 200));
        doReturn(f.terrain).when(f.level).getChunkIfLoaded(0, 0);
        List<Runnable> workers = captureSerialization(f);
        SubChunkRequestPacket neighbor = f.request(); neighbor.subChunkPosition.y = 5;
        SubChunkRequestProcessor.INSTANCE.handle(handle, neighbor);
        SubChunkRequestProcessor.tickRequests(handle);
        // A canceled Y4 retry can already be queued: finish the distinct neighbor first.
        workers.get(workers.size() - 1).run();
        SubChunkRequestProcessor.tickRequests(handle);
        assertTrue(f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .anyMatch(packet -> packet.centerPosition.y == 5 && packet.subChunks.stream()
                        .anyMatch(entry -> entry.result == SubChunkRequestResult.SUCCESS_ALL_AIR)),
                "the control neighbor must actually reach accepted transport");
        assertFalse(flow.isColumnDataReady(HASH, 10, 200), "Y=5 cannot fulfill the missing Y=4 obligation");
        if (cancelled) f.useNativePacketEvents(event -> { });
        doReturn(11).when(f.server).getTick();
        if (cancelled) workers.get(0).run();
        else {
            SubChunkRequestProcessor.INSTANCE.handle(handle, f.request());
            workers.get(workers.size() - 1).run();
        }
        SubChunkRequestProcessor.tickRequests(handle);
        assertTrue(flow.isColumnDataReady(HASH, 11, 200), "successful exact retry clears its own missing marker");
        assertEquals(0, flow.inFlightOffsetCount());
    }

    @ParameterizedTest @ValueSource(strings = {"shell", "epoch", "world"})
    void lateCompletionCannotAcknowledgeReplacementContext(String change) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.reload(true, false, 8);
        doReturn(10).when(f.server).getTick();
        f.sendShell(); f.sent.clear();
        List<Runnable> workers = captureSerialization(f);
        PlayerHandle handle = new PlayerHandle(f.player);
        PlayerSubChunkRequestState flow = (PlayerSubChunkRequestState) field(f.player, "subChunkRequestState");
        SubChunkRequestPacket original = f.request();
        SubChunkRequestProcessor.INSTANCE.handle(handle, original);
        original.subChunkPosition.y = 9; // The worker owns its frozen center/offsets.
        switch (change) {
            case "shell" -> flow.onColumnSent(HASH, 10, true);
            case "epoch" -> { flow.clear(); flow.onColumnSent(HASH, 10, true); flow.acquireInFlightOffsets(1); }
            case "world" -> field(f.player, "level", mock(Level.class));
            default -> throw new AssertionError(change);
        }
        workers.get(0).run();
        SubChunkRequestProcessor.tickRequests(handle);
        assertEquals(0, successfulEntries(f), "old context must not acknowledge the replacement ledger");
        assertFalse(flow.isColumnDataReady(HASH, 10, 200));
        assertEquals(change.equals("epoch") ? 1 : 0, flow.inFlightOffsetCount());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void replacingAColumnDuringTheFillSnapshotDoesNotChargeItsSuccessor(boolean changeEpoch) throws Exception {
        Fixture f = cachedColumns(GameVersion.V1_26_70);
        f.reload(true, false, 64);
        f.player.x = -32;
        f.player.spawned = true;
        f.player.chunkRadius = 8;
        f.deliverColumn();
        var flow = f.player.subChunkRequestState;
        Object original = flow.columnReceipt(HASH);
        assertNotNull(original);
        List<Runnable> workers = captureSerialization(f);
        doAnswer(call -> {
            if (flow.columnReceipt(HASH) == original && flow.inFlightOffsetCount() > 0) {
                if (changeEpoch) {
                    flow.clearChunkRequests();
                    flow.acquireInFlightOffsets(1);
                }
                flow.onColumnSent(HASH, 25, true);
            }
            return f.terrain;
        }).when(f.level).getChunkIfLoaded(0, 0);

        f.networkTick(25);
        assertNotSame(original, flow.columnReceipt(HASH));
        assertTrue(workers.isEmpty());
        assertEquals(changeEpoch ? 1 : 0, flow.inFlightOffsetCount());
        assertFalse(flow.isColumnDataReady(HASH, 25, 200));
        flow.completeOutstandingOffsets(HASH, 1, 4);
        assertTrue(flow.isColumnDataReady(HASH, 25, 200));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void invalidatedServerFillDiscardsBothTheWorkerAndTheQueuedTail(boolean replaceImmediately) throws Exception {
        Fixture f = cachedColumns(GameVersion.V1_26_70);
        f.reload(true, false, 64);
        f.player.x = -32;
        f.player.spawned = true;
        f.player.chunkRadius = 8;
        f.deliverColumn();
        var flow = f.player.subChunkRequestState;
        Object old = flow.columnReceipt(HASH);
        assertNotNull(old);
        int held = flow.acquireInFlightOffsets(flow.remainingInFlightOffsets() - 2);
        List<Runnable> workers = captureSerialization(f);
        f.networkTick(25);
        assertEquals(1, workers.size());
        assertTrue(flow.hasDeferred());

        f.player.onChunkChanged(f.terrain);
        assertNull(flow.columnReceipt(HASH));
        if (replaceImmediately) f.deliverColumn();
        f.sent.clear();
        workers.remove(0).run();
        flow.releaseInFlightOffsets(held);
        f.networkTick(26);
        assertTrue(f.sent.stream().noneMatch(SubChunkPacket.class::isInstance),
                "an unsolicited fill cannot send a negative acknowledgement for a retired shell");
        assertTrue(workers.isEmpty(), "a queued tail must not attach to a new shell");
        assertFalse(flow.hasDeferred());
        assertEquals(0, flow.inFlightOffsetCount());
        assertFalse(flow.hasResponseBytes(26));

        if (!replaceImmediately) f.deliverColumn();
        assertNotNull(flow.columnReceipt(HASH));
        assertNotSame(old, flow.columnReceipt(HASH));
        assertFalse(flow.isColumnDataReady(HASH, 26, 200));
        doReturn(null).when(f.level).getAsyncChuckExecutor();
        f.networkTick(51);
        assertEquals(1, successfulEntries(f));
        assertEquals(0, failedEntries(f));
        assertTrue(flow.isColumnDataReady(HASH, 51, 200));
        assertEquals(0, flow.inFlightOffsetCount());
    }

    @Test
    void replacedShellAnswersStaleSubChunksWithFailureInsteadOfDroppingThem() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.reload(true, false, 8);
        doReturn(10).when(f.server).getTick();
        f.sendShell(); f.sent.clear();
        List<Runnable> workers = captureSerialization(f);
        PlayerHandle handle = new PlayerHandle(f.player);
        PlayerSubChunkRequestState flow = (PlayerSubChunkRequestState) field(f.player, "subChunkRequestState");
        SubChunkRequestProcessor.INSTANCE.handle(handle, f.request());
        flow.onColumnSent(HASH, 10, true); // a replacement shell owns a new receipt
        workers.get(0).run();
        SubChunkRequestProcessor.tickRequests(handle);

        List<SubChunkPacket.SubChunkData> entries = f.sent.stream()
                .filter(SubChunkPacket.class::isInstance)
                .map(SubChunkPacket.class::cast)
                .flatMap(packet -> packet.subChunks.stream())
                .toList();
        assertFalse(entries.isEmpty(), "a replaced shell must still answer, or the client stays deduped forever");
        assertTrue(entries.stream().allMatch(entry -> entry.result == SubChunkRequestResult.CHUNK_NOT_FOUND),
                "stale snapshots must not be delivered as success data");
        assertTrue(entries.stream().allMatch(entry -> entry.data == null), "a nack carries no stale section bytes");
        assertFalse(flow.isColumnDataReady(HASH, 10, 200), "the replacement ledger must stay unacknowledged");
        assertEquals(0, flow.inFlightOffsetCount());
    }

    @Test
    void staleFailureAnswersRespectTheSharedTickByteBudget() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.reload(true, false, 256);
        doReturn(10).when(f.server).getTick();
        f.sendShell();
        f.sent.clear();
        PlayerHandle handle = new PlayerHandle(f.player);
        PlayerSubChunkRequestState flow = (PlayerSubChunkRequestState) field(f.player, "subChunkRequestState");
        flow.accountResponseBytes(10, flow.remainingResponseBytes(10) - 16);
        List<Runnable> workers = captureSerialization(f);
        SubChunkRequestPacket request = f.request();
        request.positionOffsets = new ArrayList<>();
        for (int y = 0; y < 256; y++) {
            request.positionOffsets.add(new BlockVector3(0, y, 0));
        }
        SubChunkRequestProcessor.INSTANCE.handle(handle, request);
        flow.onColumnSent(HASH, 10, true); // a replacement shell owns a new receipt
        assertEquals(1, workers.size(), "the whole request is submitted as one batch");
        workers.get(0).run();
        SubChunkRequestProcessor.tickRequests(handle);

        assertEquals(16, flow.remainingResponseBytes(10),
                "stale failure entries must stay within the shared per-tick byte budget");
        assertTrue(flow.hasCompletions(), "budget-blocked stale answers stay queued for the next tick");

        doReturn(11).when(f.server).getTick();
        SubChunkRequestProcessor.tickRequests(handle);

        assertEquals(256, failedEntries(f), "the retained stale answers are delivered next tick");
        assertEquals(0, flow.inFlightOffsetCount());
    }

    @Test
    void shellReplacementInsideAcceptedPacketCannotCompleteItsNewLedger() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.reload(true, false, 8);
        f.sendShell(); f.sent.clear();
        PlayerSubChunkRequestState flow = (PlayerSubChunkRequestState) field(f.player, "subChunkRequestState");
        f.useNativePacketEvents(event -> {
            if (event.getPacket() instanceof SubChunkPacket) {
                flow.onColumnSent(HASH, 10, true);
                flow.addOutstandingOffsets(HASH, 1);
            }
        });
        SubChunkRequestProcessor.INSTANCE.handle(new PlayerHandle(f.player), f.request());
        assertFalse(flow.isColumnDataReady(HASH, 10, 200));
        flow.completeOutstandingOffsets(HASH, 1, 4);
        assertTrue(flow.isColumnDataReady(HASH, 10, 200), "only the replacement's own receipt completes it");
        assertEquals(0, flow.inFlightOffsetCount());
    }

    @Test
    void submittedCoordinatesCannotBeChangedThroughTheIncomingPacket() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.reload(true, false, 8);
        f.sendShell(); f.sent.clear();
        List<Runnable> workers = captureSerialization(f);
        SubChunkRequestPacket request = f.request();
        request.positionOffsets.add(new BlockVector3(0, 0, 0));
        PlayerHandle handle = new PlayerHandle(f.player);
        SubChunkRequestProcessor.INSTANCE.handle(handle, request);
        request.subChunkPosition.y = 9;
        request.positionOffsets.get(0).y = 2;
        workers.get(0).run();
        SubChunkRequestProcessor.tickRequests(handle);
        SubChunkPacket packet = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .findFirst().orElseThrow();
        assertEquals(4, packet.centerPosition.y);
        assertEquals(0, packet.subChunks.get(0).offset.y);
        assertEquals(SubChunkRequestResult.SUCCESS, packet.subChunks.get(0).result);
    }

    @Test
    void emptyFailedCompletionRetainsItsMissingSectionAndSchedulesBoundedRetry() throws Exception {
        Fixture f = new Fixture(directory, false);
        f.reload(true, false, 8);
        f.sendShell(); f.sent.clear();
        List<Runnable> workers = captureSerialization(f);
        PlayerSubChunkRequestState flow = (PlayerSubChunkRequestState) field(f.player, "subChunkRequestState");
        assertEquals(1, flow.acquireInFlightOffsets(1));
        flow.addOutstandingOffsets(HASH, 1);
        flow.offerCompletion(new PlayerSubChunkRequestState.CompletedSubChunkAnswer(flow.epoch(), f.request(), false,
                List.of(), null, null, null, 1, f.level, java.util.Map.of(HASH, flow.columnReceipt(HASH)),
                List.of(new BlockVector3(0, 0, 0))));
        PlayerHandle handle = new PlayerHandle(f.player);
        SubChunkRequestProcessor.tickRequests(handle);
        assertEquals(0, successfulEntries(f));
        assertFalse(flow.isColumnDataReady(HASH, f.server.getTick(), 200));
        assertEquals(1, workers.size(), "abandoned work transfers to the existing bounded request path");
        assertEquals(1, flow.inFlightOffsetCount(), "only the retry owns active credit");
        workers.get(0).run();
        SubChunkRequestProcessor.tickRequests(handle);
        assertTrue(flow.isColumnDataReady(HASH, f.server.getTick(), 200));
        assertEquals(0, flow.inFlightOffsetCount());
    }

    private static void offerRawAnswer(Fixture f, int... entryBytes) throws Exception {
        PlayerSubChunkRequestState flow = (PlayerSubChunkRequestState) field(f.player, "subChunkRequestState");
        List<SubChunkPacket.SubChunkData> entries = new ArrayList<>();
        for (int size : entryBytes) {
            SubChunkPacket.SubChunkData entry = new SubChunkPacket.SubChunkData();
            entry.offset = new BlockVector3(0, 0, 0);
            entry.result = SubChunkRequestResult.SUCCESS;
            entry.data = new byte[size - 32];
            entries.add(entry);
        }
        assertEquals(entryBytes.length, flow.acquireInFlightOffsets(entryBytes.length));
        flow.offerCompletion(new PlayerSubChunkRequestState.CompletedSubChunkAnswer(flow.epoch(), f.request(), false,
                entries, null, null, null, entryBytes.length));
    }

    @Test
    void budgetBlockedCacheEntryCanStillDegradeToRawAfterItsPinExpires() throws Exception {
        Fixture f = new Fixture(directory, true);
        f.reload(true, true, 16);
        doReturn(10).when(f.server).getTick();
        f.sendShell();
        f.sent.clear();
        field(f.player, "clientCacheSupported", true);
        ClientCacheBlobStore store = f.server.getClientCacheBlobStore();
        PlayerBlobCacheState cache = new PlayerBlobCacheState(store, 1);
        field(f.player, "blobCacheState", cache);
        PlayerSubChunkRequestState flow = (PlayerSubChunkRequestState) field(f.player, "subChunkRequestState");
        flow.accountResponseBytes(10, flow.remainingResponseBytes(10) - 100);
        byte[] section = new byte[512];
        section[0] = 42;
        byte[] entities = new byte[128];
        entities[0] = 43;
        byte[] raw = new byte[section.length + entities.length];
        System.arraycopy(section, 0, raw, 0, section.length);
        System.arraycopy(entities, 0, raw, section.length, entities.length);
        SubChunkPacket.SubChunkData entry = new SubChunkPacket.SubChunkData();
        entry.offset = new BlockVector3(0, 0, 0);
        entry.result = SubChunkRequestResult.SUCCESS;
        entry.data = raw;
        long hash = XXHash64.hash(section);
        assertEquals(1, flow.acquireInFlightOffsets(1));
        flow.offerCompletion(new PlayerSubChunkRequestState.CompletedSubChunkAnswer(flow.epoch(), f.request(), true,
                List.of(entry), new long[]{hash}, new byte[][]{section}, new byte[][]{entities}, 1));
        PlayerHandle handle = new PlayerHandle(f.player);
        SubChunkRequestProcessor.tickRequests(handle);
        assertEquals(0, successfulEntries(f), "the cached form also exceeds this tick's remainder");
        assertTrue(flow.hasCompletions());
        cache.clear();
        assertTrue(cache.trackBlob(XXHash64.hash(new byte[]{1}), new byte[]{1}, 11));
        doReturn(11).when(f.server).getTick();

        SubChunkRequestProcessor.tickRequests(handle);

        SubChunkPacket packet = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .findFirst().orElseThrow();
        assertFalse(packet.cacheEnabled, "an expired pin cannot leave a cache-only payload in the retained entry");
        assertFalse(packet.subChunks.get(0).hasBlobId);
        assertArrayEquals(raw, packet.subChunks.get(0).data);
        assertEquals(0, flow.inFlightOffsetCount());
    }

    private static List<Runnable> captureSerialization(Fixture f) {
        f.server.asyncChunkSending = true;
        List<Runnable> workers = new ArrayList<>();
        java.util.concurrent.ExecutorService executor = mock(java.util.concurrent.ExecutorService.class);
        doAnswer(call -> { workers.add(call.getArgument(0)); return null; }).when(executor).execute(any(Runnable.class));
        doReturn(executor).when(f.level).getAsyncChuckExecutor();
        return workers;
    }

    private static long successfulEntries(Fixture f) {
        return f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .flatMap(packet -> packet.subChunks.stream())
                .filter(entry -> entry.result == SubChunkRequestResult.SUCCESS).count();
    }

    private static long failedEntries(Fixture f) {
        return f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .flatMap(packet -> packet.subChunks.stream())
                .filter(entry -> entry.result == SubChunkRequestResult.CHUNK_NOT_FOUND).count();
    }

    private static final class Fixture {
        final Server server = mock(Server.class, CALLS_REAL_METHODS);
        final Level level = mock(Level.class, CALLS_REAL_METHODS);
        final Player player = mock(Player.class, CALLS_REAL_METHODS);
        final List<DataPacket> sent = new ArrayList<>();
        final Path file;
        final LevelDBChunk terrain;
        final Object2ObjectOpenHashMap<GameVersion, LongSet> pending = new Object2ObjectOpenHashMap<>();
        final Object2ObjectOpenHashMap<GameVersion, LongSet> inFlight = new Object2ObjectOpenHashMap<>();

        Fixture(Path directory, boolean cache) throws Exception {
            file = directory.resolve("nukkit-mot.yml");
            field(server, "dataPath", directory.toString());
            field(server, "properties", new Config(Config.PROPERTIES));
            reload(true, cache);
            field(level, "server", server);
            field(level, "dimensionData", DimensionEnum.OVERWORLD.getDimensionData());
            LevelDBProvider provider = mock(LevelDBProvider.class);
            when(provider.getLevel()).thenReturn(level);
            when(provider.getMinBlockY()).thenReturn(-64);
            when(provider.getMaxBlockY()).thenReturn(319);
            terrain = LevelDBChunk.getEmptyChunk(0, 0, provider);
            terrain.setBlock(0, 64, 0, BlockID.STONE);
            doReturn(terrain).when(level).getChunkIfLoaded(0, 0);
            doReturn(false).when(level).isChunkPopulationBusy(anyInt(), anyInt());
            doReturn(java.util.Map.of()).when(level).getChunkEntities(anyInt(), anyInt(), eq(false));
            doReturn(java.util.Map.of()).when(level).getChunkBlockEntities(anyInt(), anyInt());
            doNothing().when(level).unregisterChunkLoader(any(), anyInt(), anyInt());
            field(player, "server", server);
            field(player, "level", level);
            field(player, "connected", true);
            field(player, "usedChunks", new HashMap<>(java.util.Map.of(HASH, Boolean.FALSE)));
            field(player, "loadQueue", new LongLinkedOpenHashSet());
            field(player, "pendingChunkRetries", Player.newPendingRetryQueue());
            field(player, "subChunkRequestState", new PlayerSubChunkRequestState());
            field(player, "gameVersion", VERSION);
            field(player, "protocol", VERSION.getProtocol());
            doAnswer(call -> {
                DataPacket packet = call.getArgument(0);
                packet.gameVersion = player.getGameVersion();
                packet.protocol = player.protocol;
                packet.tryEncode();
                sent.add(packet);
                return true;
            }).when(player).dataPacket(any(DataPacket.class));
        }

        void enableBlockUpdates() throws Exception {
            terrain.setGenerated();
            player.usedChunks.put(HASH, true);
            field(player, "blockView", new PlayerBlockView(player));
            doReturn(terrain.getProvider()).when(level).getProvider();
            doReturn(terrain).when(level).getChunk(0, 0, true);
            doReturn(true).when(level).isOwnThread();
            doReturn(new ChunkLoader[0]).when(level).getChunkLoaders(0, 0);
            var viewers = new Long2ObjectNonBlockingMap<Map<Integer, Player>>();
            viewers.put(HASH, Map.of(1, player));
            field(level, "playerLoaders", viewers);
            field(level, "callbackBlockSetSnapshot", new java.util.function.BiConsumer[0]);
            field(level, "changedBlocks", new Long2ObjectOpenHashMap<>());
        }

        Player secondViewer(GameVersion version) throws Exception {
            Player peer = mock(Player.class, CALLS_REAL_METHODS);
            for (String name : List.of("server", "level", "connected", "networkSession")) {
                field(peer, name, field(player, name));
            }
            peer.gameVersion = version;
            peer.protocol = version.getProtocol();
            field(peer, "usedChunks", new HashMap<>(Map.of(HASH, true)));
            field(peer, "subChunkRequestState", new PlayerSubChunkRequestState());
            field(peer, "blockView", new PlayerBlockView(peer));
            doReturn(2).when(peer).getLoaderId();
            var viewers = new Long2ObjectNonBlockingMap<Map<Integer, Player>>();
            viewers.put(HASH, Map.of(1, player, 2, peer));
            field(level, "playerLoaders", viewers);
            return peer;
        }

        void useNativePacketEvents(java.util.function.Consumer<cn.nukkit.event.server.DataPacketSendEvent> action) throws Exception {
            cn.nukkit.network.session.NetworkPlayerSession network = mock(cn.nukkit.network.session.NetworkPlayerSession.class);
            cn.nukkit.plugin.PluginManager plugins = mock(cn.nukkit.plugin.PluginManager.class);
            field(player, "networkSession", network);
            server.callDataPkSendEv = true;
            doReturn(plugins).when(server).getPluginManager();
            doAnswer(call -> { sent.add(call.getArgument(0)); return null; })
                    .when(network).sendPacket(any(DataPacket.class));
            doAnswer(call -> {
                if (call.getArgument(0) instanceof cn.nukkit.event.server.DataPacketSendEvent event) action.accept(event);
                return null;
            }).when(plugins).callEvent(any(cn.nukkit.event.Event.class));
            doCallRealMethod().when(player).dataPacket(any(DataPacket.class));
        }

        void networkTick(int tick) throws Exception {
            field(level, "providerLock", new java.util.concurrent.locks.ReentrantReadWriteLock());
            field(player, "playerHandle", new PlayerHandle(player));
            doReturn(tick).when(server).getTick();
            doReturn(true).when(player).isOnline();
            doNothing().when(player).sendNextChunk();
            doReturn(java.util.Map.of()).when(level).getChunkPlayers(anyInt(), anyInt());
            player.chunk = terrain;
            player.checkNetwork();
        }

        void reload(boolean pull, boolean cache) throws Exception {
            reload(pull, cache, 1);
        }

        void reload(boolean pull, boolean cache, int entryBudget) throws Exception {
            Files.writeString(file, "chunk-settings:\n  sub-chunk-requests: " + pull
                    + "\n  client-cache: " + cache + "\n  subchunk-entries-per-tick: " + entryBudget + "\n");
            Method reload = Server.class.getDeclaredMethod("loadServerConfig", boolean.class);
            reload.setAccessible(true);
            reload.invoke(server, false);
            assertNotNull(server.getServerConfig(), "Native config hook must load actual file");
            assertEquals(pull, server.getServerConfig().chunkSettings().subChunkRequests());
            assertEquals(cache, server.getServerConfig().chunkSettings().clientCache());
        }

        // 自定义 Player 仍可能强制使用拉取列。A custom Player can still force pull delivery.
        void forceNetEasePullMode() {
            if (player.gameVersion == GameVersion.V1_21_124_NETEASE || player.gameVersion == GameVersion.V1_21_130_NETEASE) {
                doReturn(false).when(player).prefersFullColumn(anyLong());
            }
        }

        void allowChunkRequests(int perTick) throws Exception {
            field(player, "hasSpawnChunks", true);
            server.chunksPerTick = perTick;
            doReturn(false).when(level).isAsyncChunkLoadEnabled();
            doReturn(true).when(level).populateChunk(anyInt(), anyInt());
            // 只有落脚列已加载。Only the landing column is loaded.
            doReturn(null).when(level).getChunkIfLoaded(anyInt(), anyInt());
            doReturn(terrain).when(level).getChunkIfLoaded(0, 0);
            doNothing().when(level).registerChunkLoader(any(), anyInt(), anyInt(), anyBoolean());
            doReturn(mock(cn.nukkit.plugin.PluginManager.class)).when(server).getPluginManager();
        }

        void prepareChunkRequests() throws Exception {
            field(level, "pendingChunkRequests", pending);
            field(level, "chunkSendTasks", inFlight);
            for (String name : List.of("chunkSendQueues", "chunkSendTaskStartTick", "chunkRequestEpochs")) {
                field(level, name, new Object2ObjectOpenHashMap<>());
            }
            doReturn(java.util.Map.of()).when(level).getChunkEntities(anyInt(), anyInt());
            doReturn(1).when(player).getLoaderId();
        }

        void changeDimension(DimensionEnum destination) {
            player.preSwitchLevel();
            level.setDimensionData(destination.getDimensionData());
            player.setDimension(destination.getDimensionData().getDimensionId());
            player.orderChunks();
        }

        void switchToDestination(boolean sentBeforeSwitch) throws Exception {
            prepareChunkRequests();
            player.spawned = true;
            player.chunkRadius = 8;
            player.level = mock(Level.class);
            player.usedChunks.put(HASH, sentBeforeSwitch);
            player.preSwitchLevel();
            player.level = level;
            player.orderChunks();
            player.teleportPosition = player.getLocation();
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    if (x != 0 || z != 0) player.usedChunks.put(Level.chunkHash(x, z), true);
                }
            }
            sent.clear();
        }

        void prepareLanding(int ticks, boolean overlap) throws Exception {
            switchToDestination(overlap);
            terrain.setGenerated(true);
            terrain.setPopulated(true);
            level.tickRateCounter = ticks;
            player.usedChunks.put(HASH, false);
            player.loadQueue.remove(HASH);
        }

        byte[] deliverColumn() {
            player.loadQueue.remove(HASH);
            player.usedChunks.put(HASH, false);
            level.requestChunk(0, 0, player);
            return completeColumnRequest();
        }

        byte[] completeColumnRequest() {
            inFlight.putAll(pending);
            pending.clear();
            AtomicReference<byte[]> payload = new AtomicReference<>();
            GameVersion version = player.getGameVersion();
            NetworkChunkSerializer.serialize(new ObjectOpenHashSet<>(List.of(version)), terrain.cloneForChunkSending(),
                    result -> {
                        payload.set(result.getStream().getBuffer());
                        level.chunkRequestCallback(version, 0, 0, 0, result.getSubchunks(), payload.get(),
                                result.getSubChunkBlobs(), result.getBiomes(), result.getBlockEntities(), 0L);
                    }, false, level.getDimensionData(), level.isClientCacheDeliveryWanted());
            return payload.get();
        }

        void sendShell() throws Exception {
            AtomicReference<byte[]> biomes = new AtomicReference<>();
            java.util.concurrent.atomic.AtomicInteger count = new java.util.concurrent.atomic.AtomicInteger();
            GameVersion version = player.getGameVersion();
            NetworkChunkSerializer.serialize(new ObjectOpenHashSet<>(List.of(version)), terrain.cloneForChunkSending(),
                    result -> { biomes.set(result.getBiomes()); count.set(result.getSubchunks()); },
                    false, level.getDimensionData(), true);
            assertNotNull(biomes.get());
            Method build = Level.class.getDeclaredMethod("buildPullLevelChunkPacket", GameVersion.class,
                    int.class, int.class, int.class, boolean.class, long.class, byte[].class);
            build.setAccessible(true);
            LevelChunkPacket shell = (LevelChunkPacket) build.invoke(level, version, 0, 0, count.get(), false, 0L, biomes.get());
            assertTrue(shell.requestSubChunks);
            int sentBefore = sent.size();
            player.sendChunk(0, 0, shell);
            assertTrue(sent.subList(sentBefore, sent.size()).stream().anyMatch(packet -> packet instanceof LevelChunkPacket chunk
                            && chunk.requestSubChunks && chunk.chunkX == 0 && chunk.chunkZ == 0),
                    "Native shell must reach accepted transport boundary, including native packet clones");
        }

        SubChunkRequestPacket request() {
            SubChunkRequestPacket request = new SubChunkRequestPacket();
            request.dimension = 0;
            request.subChunkPosition = new BlockVector3(0, 4, 0);
            return request;
        }
    }

    private static Object field(Object target, String name) throws Exception {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try { Field field = type.getDeclaredField(name); field.setAccessible(true); return field.get(target); }
            catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(name);
    }

    private static void field(Object target, String name, Object value) throws Exception {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try { Field field = type.getDeclaredField(name); field.setAccessible(true); field.set(target, value); return; }
            catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(name);
    }
}
