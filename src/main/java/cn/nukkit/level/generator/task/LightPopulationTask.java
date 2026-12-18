package cn.nukkit.level.generator.task;

import cn.nukkit.Server;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.AsyncTask;

import java.util.function.Consumer;

/**
 * 在区块副本上重算高度图与光照并挂载回 level。
 * <p>
 * Recomputes height map and light on a chunk copy and mounts it back.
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
    private final boolean resendAfterLight;
    private StructureBlockLight structureLight;
    /** 任务链结束（成功或最终失败）时在主线程通知一次；结构闸门据此决定是否重试。 / Main-thread once-only completion signal for the structure gate. */
    private final Consumer<Boolean> onFinished;
    private boolean finished;
    private boolean state = true;

    public LightPopulationTask(Level level, BaseFullChunk chunk) {
        this(level, chunk, 1, null, false, null);
    }

    public LightPopulationTask(Level level, BaseFullChunk chunk, Object populationReceipt) {
        this(level, chunk, 1, populationReceipt, false, null);
    }

    public LightPopulationTask(Level level, BaseFullChunk chunk, Object populationReceipt, boolean resendAfterLight) {
        this(level, chunk, 1, populationReceipt, resendAfterLight, null);
    }

    public LightPopulationTask(Level level, BaseFullChunk chunk, Object populationReceipt, boolean resendAfterLight,
                               Consumer<Boolean> onFinished) {
        this(level, chunk, 1, populationReceipt, resendAfterLight, onFinished);
    }

    private LightPopulationTask(Level level, BaseFullChunk chunk, int attempt, Object populationReceipt,
                                boolean resendAfterLight, Consumer<Boolean> onFinished) {
        this.levelId = level.getId();
        this.chunk = chunk;
        this.sourceChunk = chunk;
        this.attempt = attempt;
        this.populationReceipt = populationReceipt;
        this.resendAfterLight = resendAfterLight;
        this.onFinished = onFinished;
        if (resendAfterLight && chunk != null && chunk.getProvider() != null) {
            this.structureLight = new StructureBlockLight(chunk);
        }
    }

    /**
     * 只通知一次任务链的最终结果；调用方全在主线程（onCompletion 与延迟复查任务）。
     * <p>
     * Reports the task chain's final result once; every caller runs on the main thread
     * ({@code onCompletion} and the delayed re-check tasks).
     */
    private void finish(boolean success) {
        if (this.finished) {
            return;
        }
        this.finished = true;
        // 无回执普通任务结束即释放占用标记；结构重照闸门据此恢复可调度
        // A finished receipt-less ordinary task releases its marker so the structure relight gate
        // can schedule again
        if (this.populationReceipt == null && !this.resendAfterLight && this.onFinished == null) {
            BaseFullChunk source = this.sourceChunk;
            Server server = Server.getInstance();
            Level level = server == null ? null : server.getLevel(this.levelId);
            if (level != null && source != null) {
                level.unmarkPlainLightTask(source.getX(), source.getZ());
            }
        }
        if (this.onFinished != null) {
            this.onFinished.accept(success);
        }
    }

    @Override
    public void onRun() {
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
            if (chunk == null || (this.structureLight != null && chunk.getProvider() == null)) {
                this.state = false;
                return;
            }

            chunk.recalculateHeightMap();
            chunk.populateSkyLight();
            if (this.structureLight == null) {
                chunk.populateBlockLight();
            } else {
                this.structureLight.rebuild(chunk);
                chunk.setStructureLightPending(false);
            }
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
        Level level = server.getLevel(this.levelId);
        if (level == null) {
            this.finish(false);
            return;
        }

        BaseFullChunk source = this.sourceChunk;
        if (this.populationReceipt != null && source != null
                && !level.isChunkLightRetryCurrent(source.getX(), source.getZ(), this.populationReceipt)) {
            this.finish(false);
            return;
        }
        StructureBlockLight neighbours = this.structureLight;
        this.structureLight = null;
        // 快照之后才开始的邻区填充仍持有原列，过早挂载会被它的回调换回旧列。
        // A later neighbour population holds the original column and would mount it over this copy.
        if (!this.state || source == null
                || (this.populationReceipt == null && level.isChunkPopulationBusy(source.getX(), source.getZ()))
                || level.getChunkIfLoaded(source.getX(), source.getZ()) != source
                || source.getModificationVersion() != this.sourceVersion
                || (neighbours != null && !neighbours.isCurrent(source))) {
            this.retry(level, server, source);
            return;
        }
        if (this.populationReceipt == null && !this.resendAfterLight && source.isLightPopulated()) {
            // 别的路径已点亮同一列：不要再挂载整列副本，避免替换现区块并触发客户端重请求
            // Another path already lit this column: do not mount a whole-column copy, which would
            // replace the live chunk and trigger client re-requests
            this.finish(true);
            return;
        }

        BaseFullChunk chunk = this.chunk == null ? null : this.chunk.clone();
        if (chunk == null) {
            level.pauseChunkLightRetry(source.getX(), source.getZ(), this.populationReceipt);
            this.finish(false);
            return;
        }
        chunk.detachRuntimeContainers();

        if (this.populationReceipt == null) {
            boolean mounted = false;
            try {
                // provider 已移除时回调静默返回；不能把未挂载当成成功回报给结构闸门
                // The callback silently returns when the provider is gone; an unmounted chunk must
                // not be reported as success to the structure gate
                mounted = level.tryGenerateChunkCallback(chunk.getX(), chunk.getZ(), chunk);
                if (mounted && this.resendAfterLight && chunk.isLightPopulated()) {
                    level.resendChunk(chunk.getX(), chunk.getZ());
                }
            } finally {
                // 挂载成功后即使重发抛错也要回报完成，否则结构闸门会永远等不到回执
                // Report completion even if the resend throws after a successful mount, or the gate waits forever
                this.finish(mounted);
            }
        } else {
            boolean completed = false;
            try {
                completed = level.completeChunkLightRetry(chunk.getX(), chunk.getZ(), chunk, this.populationReceipt);
                if (completed && this.resendAfterLight) {
                    level.resendChunk(chunk.getX(), chunk.getZ());
                }
            } catch (RuntimeException | Error failure) {
                if (!completed) {
                    this.finish(false);
                }
                throw failure;
            } finally {
                if (completed) {
                    this.finish(true);
                }
            }
            if (!completed) {
                this.retry(level, server, source);
            }
        }
    }

    private void retry(Level level, Server server, BaseFullChunk source) {
        if (source == null) {
            this.finish(false);
            return;
        }
        int x = source.getX();
        int z = source.getZ();
        if (this.attempt >= MAX_ATTEMPTS) {
            if (this.populationReceipt == null) {
                server.getLogger().error("Light population gave up for chunk " + x + ", " + z);
                this.finish(false);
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
            this.finish(false);
            return;
        }
        BaseFullChunk live = level.getChunkIfLoaded(x, z);
        if (live == null) {
            level.pauseChunkLightRetry(x, z, this.populationReceipt);
            this.finish(false);
            return;
        }
        if (!live.isPopulated()) {
            level.pauseChunkLightRetry(x, z, this.populationReceipt);
            this.finish(false);
            return;
        }
        // 200 tick 恢复必须先于 lit 短路；否则回执任务耗尽后该列再也不会重新入队
        // The 200-tick recovery must precede the lit short-circuit, or an exhausted receipt task is never requeued
        if (restart) {
            level.pauseChunkLightRetry(x, z, this.populationReceipt);
            level.scheduleChunkLightRetry(x, z, live, this.resendAfterLight);
            return;
        }
        // 普通放行信任旧闩锁：其他路径已点亮时不再克隆/重算/挂载；强制重照仍须真正重算
        // Ordinary admission trusts the latch: once another path lit the column, skip the
        // clone/recompute/mount; a forced relight must still recompute
        if (!this.resendAfterLight && live.isLightPopulated()) {
            if (this.populationReceipt == null) {
                this.finish(true);
                return;
            }
            if (!level.completeChunkLightRetry(x, z, live, this.populationReceipt)) {
                this.scheduleRetry(level, server, x, z, delay, restart);
            }
            return;
        }
        // isLightPopulated 写入后不会清除，重提交仍受次数上限约束
        // isLightPopulated is a latch that block writes never clear, so the resubmission stays bounded
        if (this.attempt >= MAX_ATTEMPTS) {
            if (this.populationReceipt == null) {
                server.getLogger().error("Light population gave up for chunk " + x + ", " + z);
                this.finish(false);
                return;
            }
            level.releaseChunkPopulationLocks(x, z);
            server.getLogger().error("Light population is still failing for chunk " + x + ", " + z + "; retrying later");
            this.scheduleRetry(level, server, x, z, LONG_RETRY_DELAY_TICKS, true);
            return;
        }
        server.getScheduler().scheduleAsyncTask(InternalPlugin.INSTANCE,
                new LightPopulationTask(level, live, this.attempt + 1, this.populationReceipt,
                        this.resendAfterLight, this.onFinished));
    }

    private void pauseRejectedRetry(Level level, Server server, int x, int z, Throwable failure) {
        level.pauseChunkLightRetry(x, z, this.populationReceipt);
        server.getLogger().error("Failed to schedule light retry for chunk " + x + ", " + z, failure);
        this.finish(false);
    }
}
