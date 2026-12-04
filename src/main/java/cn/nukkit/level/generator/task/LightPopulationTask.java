package cn.nukkit.level.generator.task;

import cn.nukkit.Server;
import cn.nukkit.level.ChunkLoader;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.AsyncTask;

/**
 * Rebuild lighting on a snapshot and merge into the unchanged live chunk for ordinary relighting,
 * or complete population light-recovery retries when carrying a population receipt.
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
    private long sourceVersion;
    private final int attempt;
    // null for ordinary relighting
    private final Object populationReceipt;
    private boolean state = true;

    private final BaseFullChunk original;
    private final long revision;
    private boolean ownsPendingSlot;
    private boolean computed;

    public LightPopulationTask(Level level, BaseFullChunk chunk) {
        this(level, chunk, 1, null);
    }

    public LightPopulationTask(Level level, BaseFullChunk chunk, Object populationReceipt) {
        this(level, chunk, 1, populationReceipt);
    }

    private LightPopulationTask(Level level, BaseFullChunk chunk, int attempt, Object populationReceipt) {
        this.levelId = level.getId();
        this.sourceChunk = chunk;
        this.attempt = attempt;
        this.populationReceipt = populationReceipt;
        if (populationReceipt != null) {
            this.chunk = chunk;
            this.original = null;
            this.revision = 0L;
            return;
        }
        if (!level.getServer().isPrimaryThread()) {
            throw new IllegalStateException("Light snapshots must be captured on the main thread");
        }
        this.original = chunk;
        this.revision = chunk.getMutationRevision();
        this.ownsPendingSlot = !level.isChunkGenerationPending(chunk.getX(), chunk.getZ())
                && chunk.beginLightPopulation();
        if (ownsPendingSlot) {
            try {
                // Capture before dispatch; cloning a live chunk on a worker races block writes.
                this.chunk = chunk.clone();
            } catch (RuntimeException | Error failure) {
                chunk.endLightPopulation();
                ownsPendingSlot = false;
                throw failure;
            }
            if (this.chunk == null) {
                chunk.endLightPopulation();
                ownsPendingSlot = false;
            }
        }
    }

    public static void schedule(Level level, BaseFullChunk chunk) {
        if (!level.getServer().isPrimaryThread()) {
            level.getServer().getScheduler().scheduleTask(InternalPlugin.INSTANCE, () -> {
                if (level.getProvider() != null
                        && level.getChunkIfLoaded(chunk.getX(), chunk.getZ()) == chunk) {
                    schedule(level, chunk);
                }
            });
            return;
        }
        if (chunk.isLightPopulated()) {
            return;
        }
        if (level.isChunkGenerationPending(chunk.getX(), chunk.getZ())) {
            retryLater(level, chunk);
            return;
        }
        LightPopulationTask task = new LightPopulationTask(level, chunk);
        if (!task.ownsPendingSlot) {
            return;
        }
        try {
            level.getServer().getScheduler().scheduleAsyncTask(InternalPlugin.INSTANCE, task);
        } catch (RuntimeException | Error failure) {
            chunk.endLightPopulation();
            task.ownsPendingSlot = false;
            throw failure;
        }
    }

    private static void retryLater(Level level, BaseFullChunk chunk) {
        if (!chunk.beginLightPopulation()) {
            return;
        }
        try {
            level.getServer().getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE, () -> {
                chunk.endLightPopulation();
                Level current = level.getServer().getLevel(level.getId());
                if (current == level && current.getProvider() != null
                        && current.getChunkIfLoaded(chunk.getX(), chunk.getZ()) == chunk) {
                    schedule(current, chunk);
                }
            }, 1);
        } catch (RuntimeException | Error failure) {
            chunk.endLightPopulation();
            throw failure;
        }
    }

    @Override
    public void onRun() {
        if (this.populationReceipt == null) {
            if (!ownsPendingSlot) {
                return;
            }
            try {
                chunk.recalculateHeightMap();
                chunk.populateSkyLight();
                chunk.populateBlockLight();
                computed = true;
            } catch (RuntimeException failure) {
                this.state = false;
                // Completion releases the pending slot; failed work must never replace world data.
                Server server = Server.getInstance();
                if (server != null) {
                    server.getLogger().error("Could not populate chunk lighting", failure);
                }
            } catch (Error failure) {
                // AsyncTask.run does not enqueue completion after an Error. Release here;
                // The atomic pending flag publishes worker-to-main visibility of the slot.
                ownsPendingSlot = false;
                original.endLightPopulation();
                throw failure;
            }
            return;
        }

        BaseFullChunk source = this.sourceChunk;
        if (source == null) {
            this.state = false;
            return;
        }
        try {
            BaseFullChunk chunk;
            synchronized (source) {
                this.sourceVersion = source.getModificationVersion();
                chunk = source.clone();
            }
            if (chunk == null) {
                this.state = false;
                return;
            }

            chunk.recalculateHeightMap();
            chunk.populateSkyLight();
            chunk.populateBlockLight();
            chunk.setLightPopulated();

            this.chunk = chunk.clone();
        } catch (Throwable failure) {
            this.state = false;
            Server server = Server.getInstance();
            if (server != null) {
                server.getLogger().error("Light population failed for chunk " + source.getX() + ", " + source.getZ(), failure);
            }
        }
    }

    @Override
    public void onCompletion(Server server) {
        if (this.populationReceipt == null) {
            if (!ownsPendingSlot) {
                return;
            }
            original.endLightPopulation();
            ownsPendingSlot = false;
            Level level = server.getLevel(levelId);
            if (level == null) {
                return;
            }
            if (!computed) {
                this.retry(level, server, original);
                return;
            }
            if (level.getProvider() == null
                    || level.getChunkIfLoaded(original.getX(), original.getZ()) != original) {
                return;
            }
            if (level.isChunkGenerationPending(original.getX(), original.getZ())
                    || original.getMutationRevision() != revision) {
                // Main-thread generation queues remain held until the worker completion callback.
                // A new population cannot start between this check and the main-thread merge.
                retryLater(level, original);
                return;
            }
            original.applyLightingFrom(chunk);
            level.resumeBlockLightAtChunkBoundary(original);
            for (ChunkLoader loader : level.getChunkLoaders(original.getX(), original.getZ())) {
                loader.onChunkChanged(original);
            }
            return;
        }

        Level level = server.getLevel(this.levelId);
        if (level == null) {
            return;
        }

        BaseFullChunk source = this.sourceChunk;
        if (source != null && !level.isChunkLightRetryCurrent(source.getX(), source.getZ(), this.populationReceipt)) {
            return;
        }
        if (!this.state) {
            this.retry(level, server, source);
            return;
        }
        if (source != null && (level.getChunkIfLoaded(source.getX(), source.getZ()) != source
                || source.getModificationVersion() != this.sourceVersion)) {
            // Discard a stale copy
            this.retry(level, server, source);
            return;
        }

        BaseFullChunk chunk = this.chunk == null ? null : this.chunk.clone();
        if (chunk == null) {
            if (source != null) {
                level.pauseChunkLightRetry(source.getX(), source.getZ(), this.populationReceipt);
            }
            return;
        }

        if (!level.completeChunkLightRetry(chunk.getX(), chunk.getZ(), chunk, this.populationReceipt)) {
            this.retry(level, server, source);
        } else {
            BaseFullChunk live = level.getChunkIfLoaded(chunk.getX(), chunk.getZ());
            if (live != null) {
                level.resumeBlockLightAtChunkBoundary(live);
            }
        }
    }

    private void retry(Level level, Server server, BaseFullChunk source) {
        if (source == null) {
            return;
        }
        int x = source.getX();
        int z = source.getZ();
        if (this.attempt >= MAX_ATTEMPTS) {
            if (this.populationReceipt == null) {
                server.getLogger().error("Light population gave up for chunk " + x + ", " + z);
                return;
            }
            level.releaseChunkPopulationLocks(x, z);
            server.getLogger().error("Light population is still failing for chunk " + x + ", " + z + "; retrying later");
            this.scheduleRetry(level, server, x, z, LONG_RETRY_DELAY_TICKS, true);
            return;
        }
        this.scheduleRetry(level, server, x, z, RETRY_DELAY_TICKS, false);
    }

    private void scheduleRetry(Level level, Server server, int x, int z, int delay, boolean restart) {
        try {
            server.getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE, () -> {
                try {
                    this.retryLoadedChunk(level, server, x, z, delay, restart);
                } catch (RuntimeException | Error failure) {
                    this.pauseRejectedRetry(level, server, x, z, failure);
                }
            }, delay);
        } catch (RuntimeException | Error failure) {
            this.pauseRejectedRetry(level, server, x, z, failure);
        }
    }

    private void retryLoadedChunk(Level level, Server server, int x, int z, int delay, boolean restart) {
        if (this.populationReceipt != null && !level.isChunkLightRetryCurrent(x, z, this.populationReceipt)) {
            return;
        }
        BaseFullChunk live = level.getChunkIfLoaded(x, z);
        if (live == null) {
            if (this.populationReceipt != null) {
                level.pauseChunkLightRetry(x, z, this.populationReceipt);
            }
            return;
        }
        if (live.isLightPopulated() || !live.isPopulated()) {
            if (live.isLightPopulated()) {
                boolean completed = level.completeChunkLightRetry(x, z, live, this.populationReceipt);
                if (!completed && this.populationReceipt != null) {
                    this.scheduleRetry(level, server, x, z, delay, restart);
                }
            } else if (this.populationReceipt != null) {
                level.pauseChunkLightRetry(x, z, this.populationReceipt);
            }
            return;
        }
        if (restart) {
            level.pauseChunkLightRetry(x, z, this.populationReceipt);
            level.scheduleChunkLightRetry(x, z, live);
        } else if (this.populationReceipt == null) {
            LightPopulationTask next = new LightPopulationTask(level, live, this.attempt + 1, null);
            if (!next.ownsPendingSlot) {
                return;
            }
            try {
                server.getScheduler().scheduleAsyncTask(InternalPlugin.INSTANCE, next);
            } catch (RuntimeException | Error failure) {
                live.endLightPopulation();
                next.ownsPendingSlot = false;
                throw failure;
            }
        } else {
            server.getScheduler().scheduleAsyncTask(InternalPlugin.INSTANCE,
                    new LightPopulationTask(level, live, this.attempt + 1, this.populationReceipt));
        }
    }

    private void pauseRejectedRetry(Level level, Server server, int x, int z, Throwable failure) {
        if (this.populationReceipt != null) {
            level.pauseChunkLightRetry(x, z, this.populationReceipt);
        }
        server.getLogger().error("Failed to schedule light retry for chunk " + x + ", " + z, failure);
    }
}
