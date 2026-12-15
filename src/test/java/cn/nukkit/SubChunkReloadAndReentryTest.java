package cn.nukkit;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.*;
import cn.nukkit.level.format.generic.serializer.NetworkChunkSerializer;
import cn.nukkit.level.format.leveldb.LevelDBProvider;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.network.process.processor.common.ClientCacheBlobStatusProcessor;
import cn.nukkit.network.process.processor.common.SubChunkRequestProcessor;
import cn.nukkit.network.protocol.*;
import cn.nukkit.network.protocol.regression.PacketBridgeUtil;
import cn.nukkit.network.protocol.types.SubChunkRequestResult;
import cn.nukkit.utils.Config;
import cn.nukkit.utils.XXHash64;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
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
    @CsvSource({"V1_19_10,false", "V1_20_0,true", "V1_26_60,false", "V1_26_60,true", "V1_21_130_NETEASE,false"})
    void overlappingWorldSwitchReplacesTerrainWithoutAClientRequest(GameVersion version, boolean cache) throws Exception {
        Fixture f = new Fixture(directory, cache);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.player.setClientCacheSupported(cache);
        assertTrue(f.player.isSubChunkPullMode());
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

    @ParameterizedTest
    @CsvSource({"V1_19_10,false", "V1_20_0,true", "V1_20_50_NETEASE,false", "V1_21_2_NETEASE,true",
            "V1_21_50_NETEASE,false", "V1_21_93_NETEASE,true", "V1_21_124_NETEASE,false", "V1_21_130,false",
            "V1_21_130_NETEASE,false", "V1_21_130_NETEASE,true", "V1_26_60,true"})
    void switchingAfterAPullShellNeverReplacesItWithAFullColumn(GameVersion version, boolean cache) throws Exception {
        Fixture f = new Fixture(directory, cache);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.player.setClientCacheSupported(cache);
        f.switchToDestination(false);
        f.deliverColumn();
        assertTrue(assertInstanceOf(LevelChunkPacket.class, f.sent.get(0)).requestSubChunks);

        f.switchToDestination(true);
        f.deliverColumn();

        LevelChunkPacket replacement = assertInstanceOf(LevelChunkPacket.class, f.sent.get(0));
        assertTrue(replacement.requestSubChunks, "NetworkChunkInserter rejects pull-to-full replacements");
        assertEquals(cache, replacement.cacheEnabled);
        assertFalse(f.player.checkTeleportPosition());
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void refreshFillsSkippedSectionsAndClearsOldTerrainAboveTheNewColumn(boolean cache) throws Exception {
        Fixture f = netEase898(cache);
        f.reload(true, cache, 64);
        f.switchToDestination(false);
        f.deliverColumn();
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 6);
        f.switchToDestination(true);
        f.deliverColumn();

        f.networkTick(0);
        assertEquals(1, f.sent.size(), "sections must not race the new shell in the same batch");
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, 3);
        f.networkTick(40);

        var packet = assertInstanceOf(SubChunkPacket.class, f.sent.get(1));
        assertEquals(cache, packet.cacheEnabled);
        var results = new HashMap<Integer, SubChunkRequestResult>();
        for (var section : packet.subChunks) results.put(packet.centerPosition.y + section.offset.y, section.result);
        assertFalse(results.containsKey(3), "do not replay a section already delivered in this world");
        assertEquals(SubChunkRequestResult.SUCCESS, results.get(4));
        assertEquals(SubChunkRequestResult.SUCCESS_ALL_AIR, results.get(6));
        assertEquals(SubChunkRequestResult.SUCCESS_ALL_AIR, results.get(-4));
        assertTrue(f.player.checkTeleportPosition());
        f.networkTick(41);
        assertEquals(2, f.sent.size());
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

    @Test
    void netEase898ClearsOnlySentColumnsOutsideTheNewView() throws Exception {
        Fixture f = netEase898(false);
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
        assertEmptyNetEaseColumn((LevelChunkPacket) columns.get(0));
        assertFalse(f.player.usedChunks.containsKey(outside));
        assertFalse(f.player.loadQueue.contains(outside));
        assertFalse(f.player.needsFullChunkReplacement(outside));
        assertTrue(f.player.loadQueue.contains(HASH));
        assertTrue(f.player.needsFullChunkReplacement(HASH));

        f.networkTick(40);
        var clear = f.sent.stream().filter(SubChunkPacket.class::isInstance).map(SubChunkPacket.class::cast)
                .findFirst().orElseThrow();
        assertEquals(new BlockVector3(-12, 0, 3), clear.centerPosition);
        assertEquals(1, clear.subChunks.size());
        assertEquals(6, clear.subChunks.get(0).offset.y);
        assertEquals(SubChunkRequestResult.SUCCESS_ALL_AIR, clear.subChunks.get(0).result);
        assertFalse(f.player.usedChunks.containsKey(outside));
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
        f.deliverColumn();

        // 旧层高于目标列，客户端可能不再请求它。The old section is above the new terrain and may never be requested.
        int oldY = 18;
        if (order.equals("beforeSourceShell")) f.player.onChunkChanged(f.terrain);
        f.player.subChunkRequestState.completeOutstandingOffsets(HASH, 1, oldY);
        if (order.equals("resendSource")) f.player.onChunkChanged(f.terrain);
        if (order.equals("beforeSourceShell") || order.equals("resendSource")) f.deliverColumn();

        f.switchToDestination(true);
        f.deliverColumn();
        var workers = captureSerialization(f);
        f.networkTick(40);
        assertEquals(1, workers.size());
        if (order.equals("interruptRefresh")) {
            f.player.onChunkChanged(f.terrain);
            f.deliverColumn();
        }
        workers.remove(0).run();
        f.networkTick(41);
        if (order.equals("interruptRefresh")) {
            assertTrue(failedEntries(f) > 0);
            f.networkTick(80);
            workers.forEach(Runnable::run);
            f.networkTick(81);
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
            "V1_21_130, false", "V1_26_60, false"})
    void clearOverlappingPullColumnBeforeSlowDestinationLoads(GameVersion version, boolean early) throws Exception {
        Fixture f = new Fixture(directory, false);
        f.player.gameVersion = version;
        f.player.protocol = version.getProtocol();
        f.reload(true, false, 64);
        f.switchToDestination(false);
        f.deliverColumn();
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
    @CsvSource({"V1_21_124_NETEASE, true", "V1_21_130_NETEASE, true", "V1_21_130, false"})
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
        field(f.player, "hasSpawnChunks", true);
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
        f.server.chunksPerTick = 1;
        doReturn(false).when(f.level).isAsyncChunkLoadEnabled();
        doReturn(true).when(f.level).populateChunk(anyInt(), anyInt());
        doNothing().when(f.level).registerChunkLoader(any(), anyInt(), anyInt(), anyBoolean());
        doReturn(mock(cn.nukkit.plugin.PluginManager.class)).when(f.server).getPluginManager();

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

    @Test
    void onlyTheTemporaryShellGetsAirAndTheRealColumnCancelsItsDelayedClear() throws Exception {
        Fixture f = netEase898(false);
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

        f.sent.clear();
        f.deliverColumn();
        assertFalse(f.player.subChunkRequestState.isColumnDataReady(HASH, 1, 40));
        f.networkTick(10);
        assertEquals(1, f.sent.size(), "a delayed clear must not erase the arriving terrain");
        f.networkTick(40);
        assertEquals(1, successfulEntries(f));
    }

    @Test
    void clearsCollidablePlaceholdersEvenWhenTheClientSkippedAnAdvertisedSection() throws Exception {
        Fixture f = netEase898(false);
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
        assertEquals(10, clear.subChunks.size());
        assertTrue(clear.subChunks.stream().allMatch(section -> section.result == SubChunkRequestResult.SUCCESS_ALL_AIR));
        assertEquals(-4, clear.subChunks.get(0).offset.y);
        assertEquals(5, clear.subChunks.get(9).offset.y);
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

    @Test
    void netEase898RetriesCancelledClearAfterTerrainDrains() throws Exception {
        Fixture f = netEase898(false);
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

    private static void assertEmptyNetEaseColumn(LevelChunkPacket packet) {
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
    void unloadedColumnHistoryIsBoundedAndDoesNotReviveSubscriptions() throws Exception {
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
        f.player.preSwitchLevel();
        assertFalse(f.player.needsPullChunkReplacement(Level.chunkHash(0, 0)));
        assertFalse(f.player.needsPullChunkReplacement(Level.chunkHash(1, 0)));
        assertTrue(f.player.needsPullChunkReplacement(Level.chunkHash(2, 0)));
        assertTrue(f.player.needsPullChunkReplacement(Level.chunkHash(3, 0)));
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

        void switchToDestination(boolean sentBeforeSwitch) throws Exception {
            field(level, "pendingChunkRequests", pending);
            field(level, "chunkSendTasks", inFlight);
            for (String name : List.of("chunkSendQueues", "chunkSendTaskStartTick", "chunkRequestEpochs")) {
                field(level, name, new Object2ObjectOpenHashMap<>());
            }
            doReturn(java.util.Map.of()).when(level).getChunkEntities(anyInt(), anyInt());
            doReturn(1).when(player).getLoaderId();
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

        byte[] deliverColumn() {
            player.loadQueue.remove(HASH);
            player.usedChunks.put(HASH, false);
            level.requestChunk(0, 0, player);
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
            NetworkChunkSerializer.serialize(new ObjectOpenHashSet<>(List.of(VERSION)), terrain.cloneForChunkSending(),
                    result -> { biomes.set(result.getBiomes()); count.set(result.getSubchunks()); },
                    false, level.getDimensionData(), true);
            assertNotNull(biomes.get());
            Method build = Level.class.getDeclaredMethod("buildPullLevelChunkPacket", GameVersion.class,
                    int.class, int.class, int.class, boolean.class, long.class, byte[].class);
            build.setAccessible(true);
            LevelChunkPacket shell = (LevelChunkPacket) build.invoke(level, VERSION, 0, 0, count.get(), false, 0L, biomes.get());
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
