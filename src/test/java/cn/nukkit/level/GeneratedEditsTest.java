package cn.nukkit.level;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.PlayerHandle;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntitySpawnable;
import cn.nukkit.event.server.DataPacketSendEvent;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.Generator;
import cn.nukkit.level.generator.PopChunkManager;
import cn.nukkit.level.generator.task.CallbackableChunkGenerationTask;
import cn.nukkit.level.generator.task.PopulationTask;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.network.process.processor.common.SubChunkRequestProcessor;
import cn.nukkit.network.protocol.*;
import cn.nukkit.network.protocol.types.BlockChangeEntry;
import cn.nukkit.network.protocol.types.SubChunkRequestResult;
import cn.nukkit.network.session.NetworkPlayerSession;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.XXHash64;
import cn.nukkit.utils.serverconfig.ServerConfig;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;

import static cn.nukkit.level.ChunkLifecycleFixture.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/**
 * 结构可在玩家收到列之后才写入，这些改动必须下发，否则客户端看不到结构。
 * <p>
 * Structures can be written after players received a column. Those changes have to be announced, or the structure
 * stays invisible to the client.
 */
class GeneratedEditsTest {

    @BeforeAll
    static void initializeServer() {
        MockServer.init();
    }

    private static GeneratedEdits generate(Runnable action) {
        GeneratedEdits edits = new GeneratedEdits();
        BaseFullChunk.runGeneration(edits, action);
        return edits;
    }

    @Test
    void onlyRealChangesInPopulatedColumnsAreRecorded() {
        LevelDBChunk populated = emptyChunk(CHUNK_X, CHUNK_Z);
        populated.setBlock(1, 60, 2, BlockID.STONE);
        populated.setPopulated();
        LevelDBChunk growing = emptyChunk(9, 9);

        GeneratedEdits edits = generate(() -> {
            growing.setBlock(1, 60, 1, BlockID.STONE);
            populated.setBlock(1, 60, 2, BlockID.STONE);
            assertFalse(populated.isStructureProtected());
        });
        assertTrue(edits.isEmpty());

        edits = generate(() -> {
            populated.setBlock(1, 60, 2, BlockID.PLANKS);
            populated.setBlockId(3, 60, 3, BlockID.STONE);
            populated.setBlockData(1, 60, 2, 2);
            BaseFullChunk.runNaturalUpdate(() -> populated.setFullBlockId(4, 60, 4, BlockID.STONE << 6));
        });
        assertEquals(1, edits.columns().size());
        assertEquals(3, edits.columns().iterator().next().size());
        assertFalse(populated.isStructureProtected(), "generation is not a player edit");
    }

    @Test
    void writesOutsideGenerationAreNotRecorded() {
        LevelDBChunk chunk = chunk();
        GeneratedEdits edits = generate(() -> { });

        BaseFullChunk.runNaturalUpdate(() -> chunk.setBlock(1, 60, 1, BlockID.STONE));
        assertFalse(chunk.isStructureProtected());
        chunk.setBlock(2, 60, 2, BlockID.STONE);

        assertTrue(chunk.isStructureProtected());
        assertTrue(edits.isEmpty());
    }

    @Test
    void failedGenerationKeepsTheEditsItMade() {
        LevelDBChunk chunk = chunk();
        GeneratedEdits edits = new GeneratedEdits();

        assertThrows(IllegalStateException.class, () -> BaseFullChunk.runGeneration(edits, () -> {
            chunk.setBlock(1, 60, 1, BlockID.STONE);
            throw new IllegalStateException("boom");
        }));

        assertFalse(edits.isEmpty());
        chunk.setBlock(2, 60, 2, BlockID.STONE);
        assertTrue(chunk.isStructureProtected(), "the generation scope must end with the failure");
    }

    @Test
    void heightsFollowTheChangedBlocks() {
        LevelDBChunk chunk = chunk();
        for (int i = 1; i <= 3; i++) {
            chunk.setBlock(i, 60, i, BlockID.STONE);
            chunk.setHeightMap(i, i, 61);
        }
        chunk.setBlock(2, 64, 2, BlockID.STONE);
        chunk.setHeightMap(2, 2, 65);

        generate(() -> {
            chunk.setBlock(1, 70, 1, BlockID.STONE);
            chunk.setBlock(2, 64, 2, BlockID.AIR);
            chunk.setBlock(3, 10, 3, BlockID.STONE);
        }).refreshHeights();

        assertEquals(71, chunk.getHeightMap(1, 1));
        assertEquals(61, chunk.getHeightMap(2, 2));
        assertEquals(61, chunk.getHeightMap(3, 3));
    }

    @Test
    void changesAreGroupedBySubChunkAndLayer() {
        LevelDBChunk chunk = chunk();
        GeneratedEdits edits = generate(() -> {
            chunk.setBlock(1, -17, 2, BlockID.STONE);
            chunk.setBlock(15, 65, 0, BlockID.PLANKS);
            chunk.setBlockAtLayer(15, 65, 0, 1, BlockID.STILL_WATER);
        });

        var packets = List.copyOf(edits.columns().iterator().next().encode(chunk, GameVersion.V1_21_130));

        assertEquals(2, packets.size());
        assertEquals(new BlockVector3(CHUNK_X << 4, -32, CHUNK_Z << 4), packets.get(0).position);
        BlockChangeEntry stone = packets.get(0).standardBlocks.get(0);
        assertEquals(new BlockVector3((CHUNK_X << 4) + 1, -17, (CHUNK_Z << 4) + 2), stone.blockPos());
        assertEquals(Integer.toUnsignedLong(chunk.getBlockRuntimeId(GameVersion.V1_21_130, 1, -17, 2, 0)), stone.runtimeID());
        assertTrue(packets.get(0).extraBlocks.isEmpty());
        assertEquals(1, packets.get(1).standardBlocks.size());
        assertEquals(Integer.toUnsignedLong(chunk.getBlockRuntimeId(GameVersion.V1_21_130, 15, 65, 0, 1)),
                packets.get(1).extraBlocks.get(0).runtimeID());
    }

    private static Level announcingLevel(LevelDBChunk chunk, Player... viewers) throws Exception {
        Level level = sendingLevel();
        Map<Integer, Player> players = new HashMap<>();
        for (int i = 0; i < viewers.length; i++) {
            players.put(i, viewers[i]);
            viewers[i].level = level;
        }
        doReturn(players).when(level).getChunkPlayers(CHUNK_X, CHUNK_Z);
        doReturn(chunk).when(level).getChunkIfLoaded(CHUNK_X, CHUNK_Z);
        doReturn(null).when(level).getChunkIfLoaded(intThat(x -> x != CHUNK_X), anyInt());
        doReturn(null).when(level).getChunkIfLoaded(anyInt(), intThat(z -> z != CHUNK_Z));
        return level;
    }

    private static Player viewer(int protocol, boolean hasColumn) throws Exception {
        Player viewer = mock(Player.class);
        viewer.protocol = protocol;
        setUsedChunks(viewer, new HashMap<>(Map.of(INDEX, hasColumn)));
        when(viewer.getGameVersion()).thenReturn(GameVersion.byProtocol(protocol, false));
        doCallRealMethod().when(viewer).hasClientChunk(INDEX);
        return viewer;
    }

    private static BlockEntitySpawnable addChest(LevelDBChunk chunk, int y) {
        var chest = mock(BlockEntitySpawnable.class);
        when(chest.getId()).thenReturn(chunk.getBlockEntities().size() + 1L);
        when(chest.isBlockEntityValid()).thenReturn(true);
        when(chest.getFloorX()).thenReturn((CHUNK_X << 4) + 1);
        when(chest.getFloorY()).thenReturn(y);
        when(chest.getFloorZ()).thenReturn((CHUNK_Z << 4) + 1);
        chunk.addBlockEntity(chest);
        return chest;
    }

    @Test
    void playersThatHaveTheColumnReceiveOnlyItsChangedBlocks() throws Exception {
        LevelDBChunk chunk = chunk();
        Player holder = viewer(ProtocolInfo.v1_21_130, true);
        Player queued = viewer(ProtocolInfo.v1_21_130, false);
        Level level = announcingLevel(chunk, holder, queued);
        var chest = addChest(chunk, 20);

        level.announceGeneratedEdits(generate(() -> chunk.setBlock(1, 20, 1, BlockID.CHEST)));
        level.flushGeneratedEdits();
        level.flushGeneratedEdits();

        ArgumentCaptor<UpdateSubChunkBlocksPacket> packet = ArgumentCaptor.forClass(UpdateSubChunkBlocksPacket.class);
        var order = inOrder(holder, chest);
        order.verify(holder).dataPacket(packet.capture());
        order.verify(chest).spawnTo(holder);
        assertEquals(1, packet.getValue().standardBlocks.size());
        verify(holder, never()).onChunkChanged(any());
        verify(queued, never()).dataPacket(any());
        verify(queued, never()).onChunkChanged(any());
        assertTrue(chunk.isNeedsLegacyConnectionFix(), "structure blocks still need their connections");
    }

    @Test
    void columnSerializedBeforeTheWriteIsRequestedAgain() throws Exception {
        LevelDBChunk chunk = chunk();
        Player waiting = viewer(ProtocolInfo.v1_21_130, false);
        Level level = announcingLevel(chunk, waiting);
        doReturn(true).when(level).hasChunkRequest(waiting, INDEX);

        level.announceGeneratedEdits(generate(() -> chunk.setBlock(1, 20, 1, BlockID.STONE)));
        level.flushGeneratedEdits();

        verify(waiting).onChunkChanged(chunk);
        verify(waiting, never()).dataPacket(any());
    }

    @ParameterizedTest
    @ValueSource(ints = {ProtocolInfo.v1_17_30, ProtocolInfo.v1_17_40})
    void generatedUpdatesRespectEachViewersHeightRange(int protocol) throws Exception {
        var chunk = chunk();
        Player legacy = viewer(protocol, true);
        Player extended = viewer(ProtocolInfo.v1_18_0, true);
        Level level = announcingLevel(chunk, legacy, extended);
        var below = addChest(chunk, -1);
        var visible = addChest(chunk, 0);
        var above = addChest(chunk, 256);

        level.announceGeneratedEdits(generate(() -> {
            for (int y : new int[]{-1, 0, 255, 256}) {
                chunk.setBlock(1, y, 1, BlockID.CHEST);
                chunk.setBlockAtLayer(1, y, 1, 1, BlockID.STILL_WATER);
            }
        }));
        level.flushGeneratedEdits();

        assertGeneratedHeights(legacy, List.of(0, 255));
        assertGeneratedHeights(extended, List.of(-1, 0, 255, 256));
        verify(below, never()).spawnTo(legacy);
        verify(visible).spawnTo(legacy);
        verify(above, never()).spawnTo(legacy);
        verify(below).spawnTo(extended);
        verify(visible).spawnTo(extended);
        verify(above).spawnTo(extended);
    }

    private static void assertGeneratedHeights(Player viewer, List<Integer> expected) {
        var packets = ArgumentCaptor.forClass(UpdateSubChunkBlocksPacket.class);
        verify(viewer, times(expected.size())).dataPacket(packets.capture());
        verify(viewer, never()).onChunkChanged(any());
        assertEquals(expected, packets.getAllValues().stream().flatMap(p -> p.standardBlocks.stream())
                .map(e -> e.blockPos().y).toList());
        assertEquals(expected, packets.getAllValues().stream().flatMap(p -> p.extraBlocks.stream())
                .map(e -> e.blockPos().y).toList());
    }

    @Test
    void oldClientsAndLargeWritesRefreshTheWholeColumn() throws Exception {
        LevelDBChunk chunk = chunk();
        Player old = viewer(ProtocolInfo.v1_17_30 - 1, true);
        Player current = viewer(ProtocolInfo.v1_21_130, true);
        Level level = announcingLevel(chunk, old, current);

        level.announceGeneratedEdits(generate(() -> chunk.setBlock(1, 20, 1, BlockID.STONE)));
        level.flushGeneratedEdits();
        verify(old).onChunkChanged(chunk);
        verify(current, never()).onChunkChanged(any());
        verify(current).dataPacket(any());

        level.announceGeneratedEdits(generate(() -> {
            for (int y = 0; y < 17; y++) {
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) chunk.setBlock(x, y, z, BlockID.PLANKS);
                }
            }
        }));
        level.flushGeneratedEdits();
        verify(current).onChunkChanged(chunk);
    }

    @Test
    void populationAnnouncesOnlyWhatStructuresWroteBeyondItsWindow() {
        Level level = mock(Level.class);
        Generator generator = mock(Generator.class);
        var manager = new PopChunkManager(1L, DimensionEnum.OVERWORLD::getDimensionData);
        when(level.getGenerator()).thenReturn(generator);
        when(generator.getChunkManager()).thenReturn(manager);
        when(level.getChunk(anyInt(), anyInt(), eq(true))).thenAnswer(call -> {
            LevelDBChunk chunk = emptyChunk(call.getArgument(0), call.getArgument(1));
            chunk.setPopulated();
            return chunk;
        });
        LevelDBChunk center = emptyChunk(CHUNK_X, CHUNK_Z);
        center.setGenerated();
        LevelDBChunk distant = emptyChunk(CHUNK_X + 5, CHUNK_Z);
        distant.setPopulated();
        doAnswer(call -> {
            manager.getChunk(CHUNK_X + 1, CHUNK_Z).setBlock(0, 60, 0, BlockID.LEAVES);
            distant.setBlock(0, 60, 0, BlockID.COBBLESTONE);
            return null;
        }).when(generator).populateChunk(CHUNK_X, CHUNK_Z);

        PopulationTask task = new PopulationTask(level, center);
        task.onRun();

        ArgumentCaptor<GeneratedEdits> edits = ArgumentCaptor.forClass(GeneratedEdits.class);
        verify(level).announceGeneratedEdits(edits.capture());
        assertEquals(1, edits.getValue().columns().size());
        assertEquals(CHUNK_X + 5, edits.getValue().columns().iterator().next().x());
        BaseFullChunk decorated = task.chunks[5];
        assertEquals(CHUNK_X + 1, decorated.getX());
        assertEquals(61, decorated.getHeightMap(0, 0), "clients receive heights that match the decoration");
    }

    @Test
    void lateStructureCallbackAnnouncesItsWrites() {
        Level level = mock(Level.class);
        Generator generator = mock(Generator.class);
        when(level.getGenerator()).thenReturn(generator);
        when(generator.getChunkManager()).thenReturn(new PopChunkManager(1L, DimensionEnum.OVERWORLD::getDimensionData));
        LevelDBChunk chunk = chunk();
        chunk.setGenerated();

        new CallbackableChunkGenerationTask<>(level, chunk, chunk, piece -> piece.setBlock(1, 60, 1, BlockID.RAIL)).onRun();

        ArgumentCaptor<GeneratedEdits> edits = ArgumentCaptor.forClass(GeneratedEdits.class);
        verify(level).announceGeneratedEdits(edits.capture());
        assertEquals(1, edits.getValue().columns().iterator().next().size());
    }

    @Test
    void previouslySerializedReplacementCannotOverwriteGeneratedBlocks() throws Exception {
        var chunk = chunk();
        var holder = viewer(ProtocolInfo.v1_21_130, false);
        var peer = viewer(ProtocolInfo.v1_21_130, true);
        Level level = announcingLevel(chunk, holder, peer);
        when(holder.getLoaderId()).thenReturn(11);
        when(holder.isConnected()).thenReturn(true);
        when(peer.getLoaderId()).thenReturn(12);
        when(peer.isConnected()).thenReturn(true);
        when(peer.getLevel()).thenReturn(level);
        var state = new PlayerSubChunkRequestState();
        state.onColumnSent(INDEX, 1, false);
        state.invalidateColumn(INDEX);
        set(holder, "subChunkRequestState", state);
        assertTrue(holder.hasClientChunk(INDEX));
        doReturn(false).when(level).isChunkPopulationBusy(CHUNK_X, CHUNK_Z);
        doReturn(0).when(level).getDimension();
        var version = protocol(level);
        prepareInFlight(level, version, holder, 42L);
        sendQueues(level).get(version).get(INDEX).put(12, peer);
        assertTrue(level.hasChunkRequest(holder, INDEX));
        var session = attachSession(level, holder);
        doCallRealMethod().when(holder).sendChunk(anyInt(), anyInt(), any());
        doCallRealMethod().when(holder).sendChunk(anyInt(), anyInt(), anyInt(), any(), anyInt());
        doReturn(Map.of()).when(level).getChunkBlockEntities(CHUNK_X, CHUNK_Z);
        var owner = level.captureChunkRequestOwner(new ObjectOpenHashSet<>(List.of(version)), CHUNK_X, CHUNK_Z);
        owner.captureBlockChanges(chunk);
        byte[] oldData = {11, 12};

        level.announceGeneratedEdits(generate(() -> chunk.setBlock(1, 20, 1, BlockID.STONE)));
        level.flushGeneratedEdits();
        assertFalse(isRequestCurrent(level, version, 42L));
        assertFalse(sendTasks(level).get(version).contains(INDEX));
        assertTrue(pending(level).containsKey(version) && pending(level).get(version).contains(INDEX));
        assertTrue(level.hasChunkRequest(holder, INDEX));
        assertTrue(level.hasChunkRequest(peer, INDEX));
        verify(session).sendPacket(isA(UpdateSubChunkBlocksPacket.class));
        set(level, "provider", provider());
        doReturn(chunk).when(level).getChunk(CHUNK_X, CHUNK_Z);
        invokeProcessChunkRequest(level);
        long retry = requestEpochs(level).get(version).get(INDEX);
        assertTrue(retry > 0 && retry != 42L);
        level.chunkRequestCallback(version, 0, CHUNK_X, CHUNK_Z, 2, oldData, null, null, null, 42L, owner);
        verify(session, never()).sendPacket(argThat(packet ->
                packet instanceof LevelChunkPacket column && Arrays.equals(column.data, oldData)));
        assertTrue(isRequestCurrent(level, version, retry));
        byte[] updated = {42, 43};
        level.chunkRequestCallback(version, 0, CHUNK_X, CHUNK_Z, 2, updated, null, null, null, retry);
        verify(session).sendPacket(argThat(packet ->
                packet instanceof LevelChunkPacket column && Arrays.equals(column.data, updated)));
        verify(peer).sendChunk(CHUNK_X, CHUNK_Z, 2, updated, 0);
        assertFalse(level.hasChunkRequest(holder, INDEX));
    }

    @Test
    void worldChangeDuringFirstSectionStopsRemainingGeneratedUpdates() throws Exception {
        var chunk = chunk();
        var holder = viewer(ProtocolInfo.v1_21_130, true);
        Level level = announcingLevel(chunk, holder);
        Level other = mock(Level.class);
        var chest = addChest(chunk, 20);
        var session = attachSession(level, holder);
        var pluginManager = level.getServer().getPluginManager();
        doAnswer(call -> {
            holder.level = other;
            return null;
        }).when(pluginManager).callEvent(isA(DataPacketSendEvent.class));
        level.announceGeneratedEdits(generate(() -> {
            chunk.setBlock(1, 20, 1, BlockID.STONE);
            chunk.setBlock(1, 40, 1, BlockID.STONE);
        }));
        level.flushGeneratedEdits();
        assertSame(other, holder.level);
        verify(session, never()).sendPacket(any(UpdateSubChunkBlocksPacket.class));
        verify(chest, never()).spawnTo(holder);
    }

    @Test
    void unsubscribingDuringTheFirstPacketStopsAllGeneratedUpdates() throws Exception {
        var chunk = chunk();
        var holder = viewer(ProtocolInfo.v1_21_130, true);
        Level level = announcingLevel(chunk, holder);
        var chest = addChest(chunk, 20);
        var session = attachSession(level, holder);
        var pluginManager = level.getServer().getPluginManager();
        doAnswer(call -> {
            holder.usedChunks.remove(INDEX);
            return null;
        }).when(pluginManager).callEvent(isA(DataPacketSendEvent.class));
        level.announceGeneratedEdits(generate(() -> {
            chunk.setBlock(1, 20, 1, BlockID.CHEST);
            chunk.setBlock(1, 40, 1, BlockID.STONE);
        }));
        level.flushGeneratedEdits();
        assertFalse(holder.hasClientChunk(INDEX));
        verify(session, never()).sendPacket(any());
        verify(chest, never()).spawnTo(holder);
    }

    @Test
    void switchingWorldDuringBlockEntitySendDropsItsData() throws Exception {
        var chunk = chunk();
        var holder = viewer(ProtocolInfo.v1_21_130, true);
        Level level = announcingLevel(chunk, holder);
        var session = attachSession(level, holder);
        var chest = addChest(chunk, 20);
        var tile = new BlockEntityDataPacket();
        tile.x = chest.getFloorX();
        tile.y = chest.getFloorY();
        tile.z = chest.getFloorZ();
        when(chest.createSpawnPacket(anyInt())).thenReturn(tile);
        doCallRealMethod().when(chest).spawnTo(holder);
        Level other = mock(Level.class);
        var pluginManager = level.getServer().getPluginManager();
        doAnswer(call -> {
            DataPacketSendEvent event = call.getArgument(0);
            if (event.getPacket() instanceof BlockEntityDataPacket) holder.level = other;
            return null;
        }).when(pluginManager).callEvent(isA(DataPacketSendEvent.class));
        level.announceGeneratedEdits(generate(() -> chunk.setBlock(1, 20, 1, BlockID.CHEST)));
        level.flushGeneratedEdits();
        assertSame(other, holder.level);
        verify(session).sendPacket(isA(UpdateSubChunkBlocksPacket.class));
        verify(session, never()).sendPacket(isA(BlockEntityDataPacket.class));
    }

    private static NetworkPlayerSession attachSession(Level level, Player player) throws Exception {
        var session = mock(NetworkPlayerSession.class);
        set(player, "networkSession", session);
        set(player, "connected", true);
        set(player, "gameVersion", GameVersion.V1_21_130);
        var server = level.getServer();
        set(player, "server", server);
        when(player.getLevel()).thenAnswer(call -> player.level);
        when(player.getServer()).thenReturn(server);
        server.callDataPkSendEv = true;
        doCallRealMethod().when(player).dataPacket(any());
        return session;
    }

    @Test
    void eventEditingOnePacketDoesNotChangeOtherRecipients() throws Exception {
        var chunk = chunk();
        var first = viewer(ProtocolInfo.v1_21_130, true);
        var second = viewer(ProtocolInfo.v1_21_130, true);
        Level level = announcingLevel(chunk, first, second);
        attachSession(level, first);
        var session = attachSession(level, second);
        var pluginManager = level.getServer().getPluginManager();
        doAnswer(call -> {
            DataPacketSendEvent event = call.getArgument(0);
            if (event.getPlayer() == first) {
                var update = (UpdateSubChunkBlocksPacket) event.getPacket();
                update.position.setComponents(0, 0, 0);
                update.standardBlocks.get(0).blockPos().x = 0;
                update.extraBlocks.get(0).blockPos().z = 0;
                update.standardBlocks.clear();
                update.extraBlocks.clear();
            }
            return null;
        }).when(pluginManager).callEvent(isA(DataPacketSendEvent.class));
        level.announceGeneratedEdits(generate(() -> {
            chunk.setBlock(1, 20, 1, BlockID.STONE);
            chunk.setBlockAtLayer(1, 20, 1, 1, BlockID.STILL_WATER);
        }));
        level.flushGeneratedEdits();
        var packet = ArgumentCaptor.forClass(UpdateSubChunkBlocksPacket.class);
        verify(session).sendPacket(packet.capture());
        assertEquals(1, packet.getValue().standardBlocks.size());
        assertEquals(1, packet.getValue().extraBlocks.size());
        assertEquals(new BlockVector3(CHUNK_X << 4, 16, CHUNK_Z << 4), packet.getValue().position);
        var pos = new BlockVector3((CHUNK_X << 4) + 1, 20, (CHUNK_Z << 4) + 1);
        assertEquals(pos, packet.getValue().standardBlocks.get(0).blockPos());
        assertEquals(pos, packet.getValue().extraBlocks.get(0).blockPos());
    }

    private static PlayerHandle preparePull(Level level, Player holder) throws Exception {
        when(holder.isSubChunkPullMode()).thenReturn(true);
        when(level.getServer().getServerConfig()).thenReturn(new ServerConfig());
        doReturn(0).when(level).getDimension();
        doReturn(DimensionEnum.OVERWORLD.getDimensionData()).when(level).getDimensionData();
        var state = new PlayerSubChunkRequestState();
        state.onColumnSent(INDEX, 1, true);
        set(holder, "subChunkRequestState", state);
        var executor = mock(ExecutorService.class);
        doReturn(executor).when(level).getAsyncChuckExecutor();
        doAnswer(call -> {
            call.<Runnable>getArgument(0).run();
            return null;
        }).when(executor).execute(any());
        return new PlayerHandle(holder);
    }

    @ParameterizedTest
    @CsvSource({"false, true", "true, true", "true, false"})
    void pendingPullCannotEraseANewStructure(boolean relit, boolean generated) throws Exception {
        var chunk = chunk();
        chunk.setBlock(0, 64, 0, BlockID.STONE);
        var holder = viewer(ProtocolInfo.v1_21_130, true);
        Level level = announcingLevel(chunk, holder);
        var session = attachSession(level, holder);
        var handle = preparePull(level, holder);
        var state = handle.getSubChunkRequestState();
        var shell = state.columnReceipt(INDEX);
        var request = new SubChunkRequestPacket();
        request.subChunkPosition = new BlockVector3(CHUNK_X, 1, CHUNK_Z);
        request.positionOffsets.add(new BlockVector3());
        SubChunkRequestProcessor.INSTANCE.handle(handle, request);
        assertTrue(state.hasCompletions());

        var live = relit ? (LevelDBChunk) chunk.clone() : chunk;
        if (relit) {
            set(level, "provider", provider());
            doNothing().when(level).invalidatePendingChunkLoad(INDEX);
            doReturn(chunk).when(level).getChunk(CHUNK_X, CHUNK_Z, false);
            doReturn(true).when(level).isChunkInUse(INDEX);
            doReturn(new ChunkLoader[]{holder}).when(level).getChunkLoaders(CHUNK_X, CHUNK_Z);
            level.mountChunk(CHUNK_X, CHUNK_Z, live, false, true);
            verify(holder).onChunkRelit(live);
            verify(holder, never()).onChunkChanged(any());
            doReturn(live).when(level).getChunkIfLoaded(CHUNK_X, CHUNK_Z);
        }
        if (!generated) {
            SubChunkRequestProcessor.tickRequests(handle);
            var unchanged = ArgumentCaptor.forClass(SubChunkPacket.class);
            verify(session).sendPacket(unchanged.capture());
            assertEquals(SubChunkRequestResult.SUCCESS_ALL_AIR, unchanged.getValue().subChunks.get(0).result);
            assertEquals(0, state.inFlightOffsetCount());
            assertFalse(state.hasDeferred());
            return;
        }
        level.announceGeneratedEdits(generate(() -> live.setBlock(1, 20, 1, BlockID.STONE)));
        level.flushGeneratedEdits();
        SubChunkRequestProcessor.tickRequests(handle);
        verify(session, never()).sendPacket(isA(SubChunkPacket.class));
        assertFalse(state.isColumnDataReady(INDEX, 2, 200));
        assertSame(shell, state.columnReceipt(INDEX));
        SubChunkRequestProcessor.tickRequests(handle);

        var packet = ArgumentCaptor.forClass(SubChunkPacket.class);
        verify(session).sendPacket(packet.capture());
        var entry = packet.getValue().subChunks.get(0);
        assertEquals(SubChunkRequestResult.SUCCESS, entry.result);
        assertArrayEquals(sectionBytes(live), entry.data);
        assertTrue(state.isColumnDataReady(INDEX, 3, 200));
        assertEquals(0, state.inFlightOffsetCount());
        assertFalse(state.hasDeferred());
    }

    private static byte[] sectionBytes(LevelDBChunk chunk) {
        var bytes = new BinaryStream();
        chunk.getSections()[1 + chunk.getSectionOffset()].writeTo(GameVersion.V1_21_130, bytes, false);
        return bytes.getBuffer();
    }

    @Test
    void replacingTheFirstShellWhileReadingTheSecondDoesNotChargeTheReplacement() throws Exception {
        var chunk = chunk();
        var other = emptyChunk(CHUNK_X + 1, CHUNK_Z);
        var holder = viewer(ProtocolInfo.v1_21_130, true);
        var level = announcingLevel(chunk, holder);
        var session = attachSession(level, holder);
        var handle = preparePull(level, holder);
        var state = handle.getSubChunkRequestState();
        holder.usedChunks.put(other.getIndex(), true);
        state.onColumnSent(other.getIndex(), 1, true);
        doAnswer(call -> {
            state.onColumnSent(INDEX, 2, true);
            return other;
        }).when(level).getChunkIfLoaded(CHUNK_X + 1, CHUNK_Z);
        var request = new SubChunkRequestPacket();
        request.subChunkPosition = new BlockVector3(CHUNK_X, 1, CHUNK_Z);
        request.positionOffsets.add(new BlockVector3());
        request.positionOffsets.add(new BlockVector3(1, 0, 0));

        SubChunkRequestProcessor.INSTANCE.handle(handle, request);
        SubChunkRequestProcessor.tickRequests(handle);

        var packet = ArgumentCaptor.forClass(SubChunkPacket.class);
        verify(session).sendPacket(packet.capture());
        assertEquals(SubChunkRequestResult.CHUNK_NOT_FOUND, packet.getValue().subChunks.get(0).result);
        assertEquals(SubChunkRequestResult.SUCCESS_ALL_AIR, packet.getValue().subChunks.get(1).result);
        assertFalse(state.isPullPending(INDEX, state.deferredColumns(), false));
        assertTrue(state.isColumnDataReady(other.getIndex(), 3, 200));
        assertEquals(0, state.inFlightOffsetCount());
    }

    @Test
    void onlyTheChangedColumnRetriesAndOnlyFreshBlobsAreTracked() throws Exception {
        var chunk = chunk();
        chunk.setBlock(1, 20, 1, BlockID.STONE);
        var other = emptyChunk(CHUNK_X + 1, CHUNK_Z);
        var holder = viewer(ProtocolInfo.v1_21_130, true);
        Level level = announcingLevel(chunk, holder);
        doReturn(other).when(level).getChunkIfLoaded(CHUNK_X + 1, CHUNK_Z);
        var session = attachSession(level, holder);
        var handle = preparePull(level, holder);
        var state = handle.getSubChunkRequestState();
        holder.usedChunks.put(other.getIndex(), true);
        state.onColumnSent(other.getIndex(), 1, true);
        when(holder.isClientBlobCacheActive()).thenReturn(true);
        when(holder.tryTrackClientCacheBlob(anyLong(), any())).thenReturn(true);
        var request = new SubChunkRequestPacket();
        request.subChunkPosition = new BlockVector3(CHUNK_X, 1, CHUNK_Z);
        request.positionOffsets.add(new BlockVector3());
        request.positionOffsets.add(new BlockVector3(1, 0, 0));
        SubChunkRequestProcessor.INSTANCE.handle(handle, request);

        level.announceGeneratedEdits(generate(() -> chunk.setBlock(1, 20, 1, BlockID.PLANKS)));
        level.flushGeneratedEdits();
        SubChunkRequestProcessor.tickRequests(handle);
        verify(holder, never()).tryTrackClientCacheBlob(anyLong(), any());
        assertTrue(state.isColumnDataReady(other.getIndex(), 2, 200));
        assertEquals(1, state.inFlightOffsetCount());

        SubChunkRequestProcessor.tickRequests(handle);
        var packets = ArgumentCaptor.forClass(SubChunkPacket.class);
        verify(session, times(2)).sendPacket(packets.capture());
        var untouched = packets.getAllValues().get(0).subChunks;
        assertEquals(1, untouched.size());
        assertEquals(new BlockVector3(1, 0, 0), untouched.get(0).offset);
        assertEquals(SubChunkRequestResult.SUCCESS_ALL_AIR, untouched.get(0).result);
        var refreshed = packets.getValue().subChunks;
        assertEquals(1, refreshed.size());
        assertEquals(new BlockVector3(), refreshed.get(0).offset);
        assertEquals(SubChunkRequestResult.SUCCESS, refreshed.get(0).result);
        byte[] bytes = sectionBytes(chunk);
        assertTrue(refreshed.get(0).hasBlobId);
        assertEquals(XXHash64.hash(bytes), refreshed.get(0).blobId);
        verify(holder).tryTrackClientCacheBlob(XXHash64.hash(bytes), bytes);
        assertTrue(state.isColumnDataReady(INDEX, 3, 200));
        assertEquals(0, state.inFlightOffsetCount());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void pendingFillRetriesWithTheCorrectPullCenter(boolean joined) throws Exception {
        var chunk = chunk();
        var holder = viewer(ProtocolInfo.v1_21_130, true);
        Level level = announcingLevel(chunk, holder);
        var session = attachSession(level, holder);
        var handle = preparePull(level, holder);
        var state = handle.getSubChunkRequestState();
        var fill = new PlayerChunkTransfer.ColumnRefresh(state.columnReceipt(INDEX));
        fill.subChunkPosition = new BlockVector3(CHUNK_X, 0, CHUNK_Z);
        fill.positionOffsets.add(new BlockVector3(0, 1, 0));
        assertTrue(state.tryDefer(fill));
        SubChunkRequestProcessor.tickRequests(handle);
        assertTrue(state.hasCompletions());
        var center = new BlockVector3(CHUNK_X + 1, 3, CHUNK_Z);
        if (joined) {
            var pull = new SubChunkRequestPacket();
            pull.subChunkPosition = center;
            pull.positionOffsets.add(new BlockVector3(-1, -2, 0));
            SubChunkRequestProcessor.INSTANCE.handle(handle, pull);
            assertFalse(state.hasDeferred());
        }
        level.announceGeneratedEdits(generate(() -> chunk.setBlock(1, 20, 1, BlockID.STONE)));
        level.flushGeneratedEdits();
        SubChunkRequestProcessor.tickRequests(handle);
        verify(session, never()).sendPacket(isA(SubChunkPacket.class));
        assertEquals(1, state.inFlightOffsetCount());
        SubChunkRequestProcessor.tickRequests(handle);
        var packet = ArgumentCaptor.forClass(SubChunkPacket.class);
        verify(session).sendPacket(packet.capture());
        assertEquals(joined ? center : fill.subChunkPosition, packet.getValue().centerPosition);
        var entry = packet.getValue().subChunks.get(0);
        assertEquals(joined ? new BlockVector3(-1, -2, 0) : new BlockVector3(0, 1, 0), entry.offset);
        assertEquals(SubChunkRequestResult.SUCCESS, entry.result);
        assertArrayEquals(sectionBytes(chunk), entry.data);
        assertEquals(0, state.inFlightOffsetCount());
        assertTrue(state.isColumnDataReady(INDEX, 3, 200));
        assertFalse(state.joinPendingFill(INDEX, 1, center));
    }
}
