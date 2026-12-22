package cn.nukkit.level.format.leveldb;

import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.anvil.Anvil;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.Flat;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

@Timeout(30)
class LevelDBShutdownHeartbeatNullServerTest {
    @TempDir
    Path directory;

    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    @Test
    void levelDbSavesAndCloseDoNotThrowWhenServerInstanceIsNull() throws Exception {
        Server delegate = Server.getInstance();
        boolean oldNative = delegate.useNativeLevelDB;
        int oldCache = delegate.levelDbCache;
        int oldMaxPending = delegate.maxPendingChunkWrites;
        delegate.useNativeLevelDB = false;
        delegate.levelDbCache = 8;
        delegate.maxPendingChunkWrites = 128;

        Path levelDbDir = directory.resolve("leveldb");
        LevelDBProvider.generate(levelDbDir.toString(), "null-server-heartbeat", 707L, Flat.class);
        Level level = mock(Level.class);
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        when(level.getDimension()).thenReturn(Level.DIMENSION_OVERWORLD);
        when(level.getServer()).thenReturn(delegate);

        LevelDBProvider provider = new LevelDBProvider(level, levelDbDir.toString());
        boolean closed = false;
        try {
            LevelDBChunk chunk = provider.getEmptyChunk(0, 0);
            chunk.setGenerated(true);
            provider.setChunk(0, 0, chunk);
            chunk.setBlock(0, 64, 0, 1);

            try (MockedStatic<Server> srv = mockStatic(Server.class)) {
                srv.when(Server::getInstance).thenReturn(null);
                assertDoesNotThrow(() -> {
                    provider.saveChunk(0, 0, chunk);
                    assertFalse(provider.isChunkSaveBacklogged());
                    chunk.setBlock(0, 65, 0, 1);
                    provider.saveChunks();
                    provider.close();
                });
                closed = true;
            }
        } finally {
            try {
                if (!closed) {
                    provider.close();
                }
                provider.databaseClosed().toCompletableFuture().get(10, TimeUnit.SECONDS);
            } finally {
                delegate.useNativeLevelDB = oldNative;
                delegate.levelDbCache = oldCache;
                delegate.maxPendingChunkWrites = oldMaxPending;
            }
        }
    }

    @Test
    void baseLevelProviderSaveChunksDoesNotThrowWhenServerInstanceIsNull() throws Exception {
        Server delegate = Server.getInstance();
        Path anvilDir = directory.resolve("anvil");
        String anvilPath = anvilDir.toString() + java.io.File.separator;
        Anvil.generate(anvilPath, "null-server-anvil", 708L, Flat.class);
        Level level = mock(Level.class);
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        when(level.getDimension()).thenReturn(Level.DIMENSION_OVERWORLD);
        when(level.getServer()).thenReturn(delegate);

        Anvil provider = new Anvil(level, anvilPath) {
            @Override
            public void saveChunk(int x, int z) {
                // Isolate BaseLevelProvider.saveChunks() shutdown heartbeat guard.
            }
        };
        try {
            BaseFullChunk chunk = provider.getEmptyChunk(0, 0);
            chunk.setGenerated(true);
            provider.setChunk(0, 0, chunk);
            chunk.setBlock(0, 64, 0, 1);

            try (MockedStatic<Server> srv = mockStatic(Server.class)) {
                srv.when(Server::getInstance).thenReturn(null);
                assertDoesNotThrow(provider::saveChunks);
            }
            assertFalse(chunk.hasChanged());
        } finally {
            provider.close();
        }
    }
}
