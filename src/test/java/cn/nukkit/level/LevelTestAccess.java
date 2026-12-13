package cn.nukkit.level;

import cn.nukkit.Server;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.entity.Entity;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.utils.collection.nb.Long2ObjectNonBlockingMap;

import java.util.concurrent.ExecutorService;

/**
 * Package-private test bridge into {@link Level} for tests living in subpackages.
 */
public final class LevelTestAccess {

    private LevelTestAccess() {
    }

    public static Level newTestLevel(Server server) {
        return new Level(server, 8, 2);
    }

    public static Level newTestLevel(Server server, int generationQueueSize, int populationQueueSize) {
        return new Level(server, generationQueueSize, populationQueueSize);
    }

    public static void setProvider(Level level, LevelProvider provider) {
        level.setProviderForTest(provider);
    }

    public static void setAsyncChunkLoadExecutor(Level level, ExecutorService executor, int slots) {
        level.setAsyncChunkLoadExecutorForTest(executor, slots);
    }

    public static void setAsyncChunkExecutor(Level level, ExecutorService executor) {
        level.setAsyncChunkExecutorForTest(executor);
    }

    public static void setChunkLoadsClosing(Level level, boolean closing) {
        level.setChunkLoadsClosingForTest(closing);
    }

    public static boolean updateEntity(Level level, Entity entity, int currentTick) {
        return level.updateEntity(entity, currentTick);
    }

    public static void mountNextCompletedChunk(Level level) {
        Level.PendingChunkLoad pending = level.completedChunkLoads.remove();
        level.mountChunk(pending);
    }

    public static Long2ObjectNonBlockingMap<Entity> entities(Level level) {
        return level.entitiesForTest();
    }

    public static Long2ObjectNonBlockingMap<BlockEntity> blockEntities(Level level) {
        return level.blockEntitiesForTest();
    }
}
