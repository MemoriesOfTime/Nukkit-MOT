package cn.nukkit.level.generator.task;

import cn.nukkit.Server;
import cn.nukkit.level.ChunkLoader;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.AsyncTask;

/**
 * Rebuild lighting on a main-thread snapshot, then merge only into the unchanged live chunk.
 *
 * @author MagicDroidX
 * Nukkit Project
 */
public class LightPopulationTask extends AsyncTask {

    private static final int MAX_ATTEMPTS = 3;
    private static final int RETRY_DELAY_TICKS = 20;
    private static final int LONG_RETRY_DELAY_TICKS = 200;

    public final int levelId;
    public BaseFullChunk chunk;

    private final BaseFullChunk sourceChunk;
    private final long sourceVersion;
    private final int attempt;
    // Null for ordinary relighting.
    private final Object populationReceipt;
    private boolean ownsPendingSlot;
    private boolean captureFailed;
    private boolean computed;

    public LightPopulationTask(Level level, BaseFullChunk chunk) {
        this(level, chunk, 1, null);
    }

    public LightPopulationTask(Level level, BaseFullChunk chunk, Object populationReceipt) {
        this(level, chunk, 1, populationReceipt);
    }

    private LightPopulationTask(Level level, BaseFullChunk chunk, int attempt, Object populationReceipt) {
        if (!level.getServer().isPrimaryThread()) {
            throw new IllegalStateException("Light snapshots must be captured on the main thread");
        }
        this.levelId = level.getId();
        this.sourceChunk = chunk;
        this.attempt = attempt;
        this.populationReceipt = populationReceipt;
        this.sourceVersion = chunk.getMutationRevision();

        boolean generationPending = populationReceipt == null
                ? level.isChunkGenerationPending(chunk.getX(), chunk.getZ())
                : level.isChunkGenerationPendingForLightRetry(chunk.getX(), chunk.getZ());
        this.ownsPendingSlot = !generationPending && chunk.beginLightPopulation();
        if (this.ownsPendingSlot) {
            try {
                // Clone before dispatch; worker-side cloning races live block writes.
                this.chunk = chunk.clone();
            } catch (RuntimeException | Error failure) {
                chunk.endLightPopulation();
                this.ownsPendingSlot = false;
                throw failure;
            }
            if (this.chunk == null) {
                chunk.endLightPopulation();
                this.ownsPendingSlot = false;
                this.captureFailed = true;
            }
        }
    }

    public static void schedule(Level level, BaseFullChunk chunk) {
        schedule(level, chunk, 1, null);
    }

    public static void schedule(Level level, BaseFullChunk chunk, Object populationReceipt) {
        schedule(level, chunk, 1, populationReceipt);
    }

    public static void schedule(Level level, BaseFullChunk chunk, int attempt, Object populationReceipt) {
        if (!level.getServer().isPrimaryThread()) {
            level.getServer().getScheduler().scheduleTask(InternalPlugin.INSTANCE,
                    () -> resumeIfMounted(level, chunk, attempt, populationReceipt));
            return;
        }
        if (!isCurrentRetry(level, chunk, populationReceipt)) {
            return;
        }
        if (chunk.isLightPopulated()) {
            if (populationReceipt != null
                    && !level.completeChunkLightRetry(chunk.getX(), chunk.getZ(), chunk, populationReceipt)) {
                retryLater(level, chunk, attempt, populationReceipt);
            }
            return;
        }

        boolean generationPending = populationReceipt == null
                ? level.isChunkGenerationPending(chunk.getX(), chunk.getZ())
                : level.isChunkGenerationPendingForLightRetry(chunk.getX(), chunk.getZ());
        if (generationPending) {
            retryLater(level, chunk, attempt, populationReceipt);
            return;
        }

        LightPopulationTask task = new LightPopulationTask(level, chunk, attempt, populationReceipt);
        if (task.captureFailed) {
            if (populationReceipt != null) {
                level.pauseChunkLightRetry(chunk.getX(), chunk.getZ(), populationReceipt);
            }
            return;
        }
        if (!task.ownsPendingSlot) {
            if (populationReceipt != null) {
                level.pauseChunkLightRetry(chunk.getX(), chunk.getZ(), populationReceipt);
            }
            return;
        }
        try {
            level.getServer().getScheduler().scheduleAsyncTask(InternalPlugin.INSTANCE, task);
        } catch (RuntimeException | Error failure) {
            chunk.endLightPopulation();
            task.ownsPendingSlot = false;
            if (populationReceipt != null) {
                level.pauseChunkLightRetry(chunk.getX(), chunk.getZ(), populationReceipt);
            }
            throw failure;
        }
    }

    private static boolean isCurrentRetry(Level level, BaseFullChunk chunk, Object populationReceipt) {
        return populationReceipt == null
                || level.isChunkLightRetryCurrent(chunk.getX(), chunk.getZ(), populationReceipt);
    }

    private static void resumeIfMounted(Level level, BaseFullChunk chunk, int attempt, Object receipt) {
        if (!isCurrentRetry(level, chunk, receipt)) return;
        try {
            if (level.getServer().getLevel(level.getId()) != level || level.getProvider() == null
                    || level.getChunkIfLoaded(chunk.getX(), chunk.getZ()) != chunk) {
                if (receipt != null) level.pauseChunkLightRetry(chunk.getX(), chunk.getZ(), receipt);
                return;
            }
            schedule(level, chunk, attempt, receipt);
        } catch (RuntimeException | Error failure) {
            if (receipt != null) level.pauseChunkLightRetry(chunk.getX(), chunk.getZ(), receipt);
            throw failure;
        }
    }

    private static void retryLater(Level level, BaseFullChunk chunk, int attempt, Object populationReceipt) {
        if (!isCurrentRetry(level, chunk, populationReceipt)) return;
        if (!chunk.beginLightPopulation()) {
            if (populationReceipt != null) {
                level.pauseChunkLightRetry(chunk.getX(), chunk.getZ(), populationReceipt);
            }
            return;
        }
        try {
            level.getServer().getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE, () -> {
                chunk.endLightPopulation();
                resumeIfMounted(level, chunk, attempt, populationReceipt);
            }, 1);
        } catch (RuntimeException | Error failure) {
            chunk.endLightPopulation();
            if (populationReceipt != null) {
                level.pauseChunkLightRetry(chunk.getX(), chunk.getZ(), populationReceipt);
            }
            throw failure;
        }
    }

    @Override
    public void onRun() {
        if (!ownsPendingSlot) {
            return;
        }
        try {
            chunk.recalculateHeightMap();
            chunk.populateSkyLight();
            chunk.populateBlockLight();
            computed = true;
        } catch (RuntimeException failure) {
            Server server = Server.getInstance();
            if (server != null) {
                server.getLogger().error("Could not populate chunk lighting", failure);
            }
        } catch (Error failure) {
            if (populationReceipt != null) {
                Server server = Server.getInstance();
                if (server != null) {
                    server.getLogger().error("Light population failed for chunk "
                            + sourceChunk.getX() + ", " + sourceChunk.getZ(), failure);
                }
                // Let completion release the slot and run the receipt's bounded recovery.
                return;
            }
            // AsyncTask.run skips completion after Error, so release slot here.
            ownsPendingSlot = false;
            sourceChunk.endLightPopulation();
            throw failure;
        }
    }

    @Override
    public void onCompletion(Server server) {
        if (!ownsPendingSlot) {
            return;
        }
        sourceChunk.endLightPopulation();
        ownsPendingSlot = false;

        Level level = server.getLevel(levelId);
        if (level == null) {
            return;
        }
        try {
            finishLighting(level, server);
        } catch (RuntimeException | Error failure) {
            if (populationReceipt != null) {
                level.pauseChunkLightRetry(sourceChunk.getX(), sourceChunk.getZ(), populationReceipt);
            }
            throw failure;
        }
    }

    private void finishLighting(Level level, Server server) {
        if (level.getProvider() == null) {
            if (populationReceipt != null) {
                level.pauseChunkLightRetry(sourceChunk.getX(), sourceChunk.getZ(), populationReceipt);
            }
            return;
        }
        if (!isCurrentRetry(level, sourceChunk, populationReceipt)) {
            return;
        }
        if (level.getChunkIfLoaded(sourceChunk.getX(), sourceChunk.getZ()) != sourceChunk) {
            if (populationReceipt != null) {
                retry(level, server, sourceChunk);
            }
            return;
        }
        if (!computed) {
            // Keep bounded retries for ordinary relighting as well as population recovery.
            retry(level, server, sourceChunk);
            return;
        }

        boolean generationPending = populationReceipt == null
                ? level.isChunkGenerationPending(sourceChunk.getX(), sourceChunk.getZ())
                : level.isChunkGenerationPendingForLightRetry(sourceChunk.getX(), sourceChunk.getZ());
        if (generationPending) {
            retryLater(level, sourceChunk, attempt, populationReceipt);
            return;
        }
        if (sourceChunk.getMutationRevision() != sourceVersion) {
            if (populationReceipt == null) {
                retryLater(level, sourceChunk, attempt, null);
            } else {
                retryStale(level, server, sourceChunk);
            }
            return;
        }

        sourceChunk.applyLightingFrom(chunk);
        if (populationReceipt != null) {
            if (!level.completeChunkLightRetry(sourceChunk.getX(), sourceChunk.getZ(),
                    sourceChunk, populationReceipt)) {
                retryStale(level, server, sourceChunk);
            } else if (level.getChunkIfLoaded(sourceChunk.getX(), sourceChunk.getZ()) == sourceChunk) {
                level.resumeBlockLightAtChunkBoundary(sourceChunk);
            }
            return;
        }
        level.resumeBlockLightAtChunkBoundary(sourceChunk);
        for (ChunkLoader loader : level.getChunkLoaders(sourceChunk.getX(), sourceChunk.getZ())) {
            loader.onChunkChanged(sourceChunk);
        }
    }

    private void retryStale(Level level, Server server, BaseFullChunk source) {
        if (attempt >= MAX_ATTEMPTS) {
            retry(level, server, source);
        } else {
            scheduleRetry(level, server, source.getX(), source.getZ(), 1, false);
        }
    }

    private void retry(Level level, Server server, BaseFullChunk source) {
        int x = source.getX();
        int z = source.getZ();
        if (attempt >= MAX_ATTEMPTS) {
            if (populationReceipt == null) {
                server.getLogger().error("Light population gave up for chunk " + x + ", " + z);
                return;
            }
            level.releaseChunkPopulationLocks(x, z);
            server.getLogger().error("Light population is still failing for chunk " + x + ", " + z
                    + "; retrying later");
            scheduleRetry(level, server, x, z, LONG_RETRY_DELAY_TICKS, true);
            return;
        }
        scheduleRetry(level, server, x, z, RETRY_DELAY_TICKS, false);
    }

    private void scheduleRetry(Level level, Server server, int x, int z, int delay, boolean restart) {
        try {
            server.getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE, () -> {
                try {
                    retryLoadedChunk(level, server, x, z, delay, restart);
                } catch (RuntimeException | Error failure) {
                    pauseRejectedRetry(level, server, x, z, failure);
                }
            }, delay);
        } catch (RuntimeException | Error failure) {
            pauseRejectedRetry(level, server, x, z, failure);
        }
    }

    private void retryLoadedChunk(Level level, Server server, int x, int z, int delay, boolean restart) {
        if (populationReceipt != null && !level.isChunkLightRetryCurrent(x, z, populationReceipt)) {
            return;
        }
        if (server.getLevel(levelId) != level || level.getProvider() == null) {
            if (populationReceipt != null) level.pauseChunkLightRetry(x, z, populationReceipt);
            return;
        }
        BaseFullChunk live = level.getChunkIfLoaded(x, z);
        if (live == null) {
            level.pauseChunkLightRetry(x, z, populationReceipt);
            return;
        }
        if (live.isLightPopulated() || !live.isPopulated()) {
            if (live.isLightPopulated()) {
                boolean completed = level.completeChunkLightRetry(x, z, live, populationReceipt);
                if (!completed && populationReceipt != null) {
                    scheduleRetry(level, server, x, z, delay, restart);
                }
            } else {
                level.pauseChunkLightRetry(x, z, populationReceipt);
            }
            return;
        }
        if (restart) {
            level.pauseChunkLightRetry(x, z, populationReceipt);
            level.scheduleChunkLightRetry(x, z, live);
        } else {
            schedule(level, live, attempt + 1, populationReceipt);
        }
    }

    private void pauseRejectedRetry(Level level, Server server, int x, int z, Throwable failure) {
        level.pauseChunkLightRetry(x, z, populationReceipt);
        server.getLogger().error("Failed to schedule light retry for chunk " + x + ", " + z, failure);
    }
}
