package cn.nukkit.level;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntitySpawnable;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.Generator;
import cn.nukkit.level.generator.PopChunkManager;
import cn.nukkit.level.generator.task.CallbackableChunkGenerationTask;
import cn.nukkit.level.generator.task.PopulationTask;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.protocol.UpdateSubChunkBlocksPacket;
import cn.nukkit.network.protocol.types.BlockChangeEntry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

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

    private static Player viewer(int protocol, boolean hasColumn) {
        Player viewer = mock(Player.class);
        viewer.protocol = protocol;
        when(viewer.getGameVersion()).thenReturn(GameVersion.V1_21_130);
        when(viewer.hasClientChunk(INDEX)).thenReturn(hasColumn);
        return viewer;
    }

    @Test
    void playersThatHaveTheColumnReceiveOnlyItsChangedBlocks() throws Exception {
        LevelDBChunk chunk = chunk();
        Player holder = viewer(ProtocolInfo.v1_21_130, true);
        Player queued = viewer(ProtocolInfo.v1_21_130, false);
        Level level = announcingLevel(chunk, holder, queued);
        var chest = mock(BlockEntitySpawnable.class);
        when(chest.getId()).thenReturn(99L);
        when(chest.isBlockEntityValid()).thenReturn(true);
        when(chest.getFloorX()).thenReturn((CHUNK_X << 4) + 1);
        when(chest.getFloorY()).thenReturn(20);
        when(chest.getFloorZ()).thenReturn((CHUNK_Z << 4) + 1);
        chunk.addBlockEntity(chest);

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
}
