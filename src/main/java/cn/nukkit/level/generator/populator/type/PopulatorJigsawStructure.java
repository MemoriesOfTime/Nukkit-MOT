package cn.nukkit.level.generator.populator.type;

import cn.nukkit.Server;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.GeneratedEdits;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.level.generator.populator.impl.PopulatorAmethystGeode;
import cn.nukkit.level.generator.populator.overworld.PopulatorAncientCity;
import cn.nukkit.level.generator.populator.overworld.PopulatorTrialChambers;
import cn.nukkit.level.generator.structure.StructureBoundingBox;
import cn.nukkit.plugin.InternalPlugin;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * 拼图结构写入前的 population 闸门：结构覆盖的区块全部 populate 后才一次性写方块与方块实体。
 * <p>
 * Population gate for jigsaw structures: blocks and block entities are written in one pass only after
 * every chunk under the structure is populated.
 * <p>
 * 结构区块访问器会按需从 provider 取到尚未生成/填充的空区块，直接写入的方块会被随后的地形生成或
 * population（洞穴、地牢会写空气）覆盖。覆盖区块因此统一在世界所属线程通过 {@link Level#populateChunk}
 * 排队/复查，只有全部放行（已 populated 且没有 population/光照任务占用该列）后才写入。没有生成器的
 * 世界不会再生成区块，直接写入不会丢失。
 * <p>
 * The structure accessor resolves provider-created empty chunks that have no terrain or decoration yet;
 * a direct write would be overwritten by the later generation or population pass (caves and dungeons
 * write air). Every covered chunk is therefore re-checked on the owning thread through
 * {@link Level#populateChunk}, and the write runs once every one is admitted (populated and no
 * population/light task owns the column). A world without a generator never generates chunks again,
 * so writing directly is safe there.
 * <p>
 * 玩家可能在结构起点填充之前就已收到部分覆盖列，因此写入后立即下发这些列中改动的方块。写入也晚于区块
 * 光照计算，成功后延迟重算覆盖区块的光照。
 * <p>
 * Players may have received some covered columns before the structure start was populated, so the blocks changed
 * there are announced right after the write. The write also happens after the chunks were lit, so a successful
 * one schedules a delayed relight of the covered chunks.
 */
public abstract class PopulatorJigsawStructure extends Populator {

    /** 覆盖区块由 Level 的 population 队列节流，5 tick 复查一次即可。 / 5-tick re-check; Level throttles population admission. */
    private static final int RETRY_PERIOD_TICKS = 5;
    /** 3600 轮 × 5 tick ≈ 15 分钟；仍未 populate 视为失败，避免等待表永久占用。 / ~15 minutes before abandoning. */
    private static final int MAX_ATTEMPTS = 3600;
    /** 写入完成后延迟补光照的 tick 数，避开仍在收尾的 population/光照任务。 / Delay before the post-write relight. */
    private static final int RELIGHT_DELAY_TICKS = 20;
    public static final int RELIGHT_BATCH_SIZE = 8;
    /** 无回执重照最多重试 300 轮 × 20 tick ≈ 5 分钟。 / At most 300 relight rounds, about five minutes. */
    private static final int MAX_RELIGHT_ATTEMPTS = 300;

    private static final Map<PendingKey, PendingWrite> WAITING = new ConcurrentHashMap<>();

    protected record Start(FullChunk center, long randomState) {
        public Start {}
    }

    public static boolean isPending(Level world, int x, int z) {
        for (var entry : WAITING.entrySet()) {
            if (entry.getKey().world() == world && entry.getValue().covers(x, z)) {
                return true;
            }
        }
        return false;
    }

    public static void onLevelClosed(Level world) {
        WAITING.keySet().removeIf(key -> key.world() == world);
    }

    /**
     * 等覆盖区块和外圈都填充完毕，避免邻居的 3×3 装饰写入覆盖结构边缘。
     * <p>
     * Wait for the footprint and its margin so neighbouring 3×3 population cannot erase the edges.
     */
    protected final void whenChunksPopulated(Start start, StructureBoundingBox bounds, Consumer<Level> write) {
        FullChunk center = start.center();
        Level world = center.getProvider() == null ? null : center.getProvider().getLevel();
        PendingKey key = new PendingKey(world, center.getIndex(), getClass().getSimpleName());
        if (world == null || world.getGenerator() == null) {
            this.runWrite(key, write);
            return;
        }
        if (WAITING.putIfAbsent(key, new PendingWrite(bounds, write)) != null) {
            return;
        }
        if (center instanceof BaseFullChunk chunk) {
            chunk.addPendingStructure(key.name(), start.randomState());
        }
        this.scheduleRetry(key);
    }

    /**
     * 延迟写入使用的区块访问器：优先 provider 中已挂载的区块，其次退回 population 访问器，最后按需创建。
     * <p>
     * Chunk accessor for the deferred write: loaded provider chunks first, then the population
     * accessor, and provider creation last. Falls back to {@code fallback} when the world cannot
     * resolve chunks, so tests and generator-less worlds keep their write recorder.
     */
    protected final ChunkManager writeManager(Level world, ChunkManager fallback) {
        if (world == null) {
            return fallback;
        }
        LevelProvider provider = world.getProvider();
        if (provider == null || world.getGenerator() == null) {
            return fallback;
        }
        return new StructureWriteManager(provider, provider.getSeed(), fallback);
    }

    private void scheduleRetry(PendingKey key) {
        Server server = Server.getInstance();
        if (server == null || server.getScheduler() == null) {
            WAITING.remove(key);
            return;
        }
        try {
            server.getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE,
                    () -> key.world().runGenerationCallbacks(() -> this.retry(key)), RETRY_PERIOD_TICKS);
        } catch (RuntimeException | Error failure) {
            this.abandon(key, failure);
        }
    }

    private void retry(PendingKey key) {
        PendingWrite pending = WAITING.get(key);
        if (pending == null) return;
        if (key.world().getProvider() == null) {
            this.abandon(key, null);
            return;
        }
        try {
            List<BaseFullChunk> chunks = pending.admittedChunks(key.world());
            if (!chunks.isEmpty() && !pending.hasEarlierWrite(key)) {
                boolean written = this.runWriteLocked(key, pending, chunks.iterator());
                WAITING.remove(key);
                if (written) {
                    this.scheduleRelight(key, pending, RELIGHT_DELAY_TICKS);
                }
                return;
            }
        } catch (RuntimeException | Error failure) {
            this.abandon(key, failure);
            return;
        }
        if (--pending.attempts <= 0) {
            this.abandon(key, null);
            return;
        }
        this.scheduleRetry(key);
    }

    /**
     * 按固定升序锁住等待集合（包围盒及其外扩一圈）中的已加载区块后再写入，与 PopulationTask 的
     * 3×3 监视器获取顺序一致，避免任何仍在收尾的 population 与本写入并发修改同一批区块。
     * <p>
     * Locks the loaded chunks of the wait set (bounds plus the one-chunk margin) in ascending order
     * before writing, matching PopulationTask's 3x3 monitor order, so no still-finishing population
     * can mutate the same chunks concurrently.
     */
    private boolean runWriteLocked(PendingKey key, PendingWrite pending, Iterator<BaseFullChunk> chunks) {
        if (!chunks.hasNext()) {
            boolean written = !pending.protectedTerrain && this.runWrite(key, pending.write);
            if (written || pending.protectedTerrain) {
                BaseFullChunk center = key.world().getChunkIfLoaded(key.chunkX(), key.chunkZ());
                if (center != null) center.removePendingStructure(key.name());
            }
            return written;
        }
        BaseFullChunk chunk = chunks.next();
        synchronized (chunk) {
            if (pending.covers(chunk.getX(), chunk.getZ()) && chunk.isStructureProtected()) {
                pending.protectedTerrain = true;
            }
            // 外圈未点亮的区块仍有首次光照任务，只有已点亮的邻居需要强制重照。
            // Unlit margin columns still have their initial light pass. Force a refresh of lit neighbours.
            if (chunk.isLightPopulated()) pending.relightPending.add(chunk.getIndex());
            boolean written = this.runWriteLocked(key, pending, chunks);
            if (written && pending.relightPending.contains(chunk.getIndex())) {
                chunk.setStructureLightPending(true);
            }
            return written;
        }
    }

    private boolean runWrite(PendingKey key, Consumer<Level> write) {
        GeneratedEdits edits = new GeneratedEdits();
        try {
            BaseFullChunk.runGeneration(edits, () -> write.accept(key.world()));
            return true;
        } catch (RuntimeException | Error failure) {
            Server server = Server.getInstance();
            if (server != null) {
                server.getLogger().error("Failed to write jigsaw structure " + this.getClass().getSimpleName()
                        + " at chunk " + key.chunkX() + ", " + key.chunkZ(), failure);
            }
            return false;
        } finally {
            edits.refreshHeights();
            if (key.world() != null) key.world().announceGeneratedEdits(edits);
        }
    }

    private void scheduleRelight(PendingKey key, PendingWrite pending, int delay) {
        Server server = Server.getInstance();
        if (server == null || server.getScheduler() == null) {
            return;
        }
        try {
            server.getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE,
                    () -> key.world().runGenerationCallbacks(() -> this.relight(key, pending)), delay);
        } catch (RuntimeException | Error failure) {
            server.getLogger().error("Failed to schedule relight for jigsaw structure at chunk "
                    + key.chunkX() + ", " + key.chunkZ(), failure);
        }
    }

    /**
     * 重算覆盖范围内已 populate 区块的光照。列仍被占用时保留该区块，
     * 下一轮继续尝试；已提交的任务也必须等它报告完成，成功后才移出集合，失败则留给下一轮重试，
     * 避免 {@code tryScheduleStructureRelight} 的忙碌检查或异步任务失败静默丢掉补光。轮次预算始终
     * 递减以限制无进展调度；预算耗尽后才到达的失败仍会触发一次补救重试。
     * <p>
     * Relights populated chunks across the covered range.
     * A chunk whose column is still owned stays pending, and a submitted task stays pending until it
     * reports completion: success removes the chunk, failure leaves it for the next round, so neither
     * the busy check in {@code tryScheduleStructureRelight} nor an async failure silently drops it.
     * The round budget always decreases to bound no-progress scheduling; a failure that arrives after
     * the budget is exhausted still gets one rescue retry.
     */
    private void relight(PendingKey key, PendingWrite pending) {
        Level world = key.world();
        if (world.getProvider() == null) {
            return;
        }
        int delay = RELIGHT_DELAY_TICKS;
        for (long index : pending.relightPending) {
            if (pending.relightInFlight.size() >= RELIGHT_BATCH_SIZE) {
                delay = 1;
                break;
            }
            if (!pending.relightInFlight.add(index)) {
                continue;
            }
            if (!this.submitRelight(key, pending, index)) {
                pending.relightInFlight.remove(index);
            }
        }
        if (pending.relightPending.isEmpty()) {
            return;
        }
        if (--pending.relightAttempts <= 0) {
            Server server = Server.getInstance();
            if (server != null) {
                server.getLogger().warning("Gave up relighting " + pending.relightPending.size()
                        + " chunk(s) after jigsaw structure " + this.getClass().getSimpleName()
                        + " at chunk " + key.chunkX() + ", " + key.chunkZ());
            }
            return;
        }
        this.scheduleRelight(key, pending, delay);
    }

    private boolean submitRelight(PendingKey key, PendingWrite pending, long index) {
        int cx = (int) (index >> 32);
        int cz = (int) index;
        Level world = key.world();
        try {
            BaseFullChunk chunk = world.getChunkIfLoaded(cx, cz);
            if (chunk == null) {
                chunk = world.getChunk(cx, cz, true);
            }
            return chunk != null && world.tryScheduleStructureRelight(cx, cz, chunk,
                    success -> this.onRelightFinished(key, pending, index, success));
        } catch (RuntimeException | Error failure) {
            Server.getInstance().getLogger().error("Failed to relight chunk " + cx + ", " + cz
                    + " after jigsaw structure at chunk " + key.chunkX() + ", " + key.chunkZ(), failure);
            return false;
        }
    }

    /**
     * 光照任务链结束：成功才移出待补光集合；失败保留，由周期性的下一轮重新提交。若预算已在任务
     * 在飞期间耗尽，则补一次重试，保证最后一次失败不会因上限而丢失。
     * <p>
     * Light task chain finished: success removes the chunk from the relight set; failure keeps it so
     * the next periodic round resubmits. If the budget ran out while the task was in flight, one
     * rescue round is scheduled so the final failure is not lost to the cap.
     */
    private void onRelightFinished(PendingKey key, PendingWrite pending, long index, boolean success) {
        pending.relightInFlight.remove(index);
        if (success) {
            pending.relightPending.remove(index);
            return;
        }
        if (pending.relightAttempts <= 0 && !pending.relightRescued) {
            pending.relightRescued = true;
            pending.relightAttempts = 1;
            this.scheduleRelight(key, pending, RELIGHT_DELAY_TICKS);
        }
    }

    private void abandon(PendingKey key, Throwable failure) {
        if (WAITING.remove(key) == null) {
            return;
        }
        Server server = Server.getInstance();
        if (server == null) {
            return;
        }
        String structure = this.getClass().getSimpleName();
        if (failure == null) {
            server.getLogger().warning("Abandoned jigsaw structure " + structure + " write at chunk "
                    + key.chunkX() + ", " + key.chunkZ() + ": covered chunks were not populated in time");
        } else {
            server.getLogger().error("Failed to populate chunks for jigsaw structure " + structure
                    + " at chunk " + key.chunkX() + ", " + key.chunkZ(), failure);
        }
    }

    /**
     * 等待项身份：世界按身份相等，同一结构类可在同一世界的不同区块各有一个等待项。
     * <p>
     * Pending identity: worlds compare by identity, so one structure class can wait on different
     * chunks of the same world at once.
     */
    private record PendingKey(Level world, long index, String name) {
        // 原版先做局部地形修改，再放地下结构，最后做地下装饰。异步回调到达顺序不代表生成阶段。
        // Vanilla runs local modifications before underground structures and underground decoration.
        // Async callbacks can arrive in any order.
        boolean precedes(PendingKey other) {
            if (name.equals(PopulatorAmethystGeode.class.getSimpleName())) return !name.equals(other.name);
            return name.equals(PopulatorTrialChambers.class.getSimpleName())
                    && other.name.equals(PopulatorAncientCity.class.getSimpleName());
        }

        int chunkX() {
            return (int) (index >> 32);
        }

        int chunkZ() {
            return (int) index;
        }
    }

    /**
     * 一次等待中的写入：未放行的覆盖区块、待补光的覆盖区块、已提交但未回报结果的补光任务、写入动作与
     * 各自剩余轮数；只在世界所属线程修改这些集合与计数。
     * <p>
     * One pending write: covered chunks not yet admitted, covered chunks waiting for a relight, relight
     * tasks submitted but not yet finished, the write action and their remaining budgets; the sets and
     * counters are mutated on the owning thread only.
     */
    private static final class PendingWrite {
        private boolean protectedTerrain;
        private final Set<Long> relightPending;
        private final Set<Long> relightInFlight;
        private final StructureBoundingBox bounds;
        private final Consumer<Level> write;
        private int attempts = MAX_ATTEMPTS;
        private int relightAttempts = MAX_RELIGHT_ATTEMPTS;
        private boolean relightRescued;

        private PendingWrite(StructureBoundingBox bounds, Consumer<Level> write) {
            this.bounds = bounds;
            this.write = write;
            this.relightPending = ConcurrentHashMap.newKeySet();
            this.relightInFlight = ConcurrentHashMap.newKeySet();
            for (int cx = bounds.getMinChunkX(); cx <= bounds.getMaxChunkX(); cx++) {
                for (int cz = bounds.getMinChunkZ(); cz <= bounds.getMaxChunkZ(); cz++) {
                    this.relightPending.add(Level.chunkHash(cx, cz));
                }
            }
        }

        private boolean covers(int x, int z) {
            return x >= bounds.getMinChunkX() && x <= bounds.getMaxChunkX()
                    && z >= bounds.getMinChunkZ() && z <= bounds.getMaxChunkZ();
        }

        private boolean hasEarlierWrite(PendingKey key) {
            for (var entry : WAITING.entrySet()) {
                PendingKey other = entry.getKey();
                if (other.world() == key.world() && other.precedes(key)
                        && bounds.intersectsWith(entry.getValue().bounds)) {
                    return true;
                }
            }
            return false;
        }

        private List<BaseFullChunk> admittedChunks(Level world) {
            // 早先放行的列在等待期间可能已卸载或重建，每轮重取并复查。
            // A previously admitted column might have unloaded or regenerated between retries.
            List<BaseFullChunk> result = new ArrayList<>();
            boolean ready = true;
            for (int z = bounds.getMinChunkZ() - 1; z <= bounds.getMaxChunkZ() + 1; z++) {
                for (int x = bounds.getMinChunkX() - 1; x <= bounds.getMaxChunkX() + 1; x++) {
                    if (!world.populateChunk(x, z)) {
                        ready = false;
                        continue;
                    }
                    BaseFullChunk chunk = world.getChunkIfLoaded(x, z);
                    if (chunk == null && !covers(x, z)) continue;
                    if (chunk == null) chunk = world.getProvider().getLoadedChunk(x, z);
                    if (chunk == null) ready = false;
                    else result.add(chunk);
                }
            }
            return ready ? result : List.of();
        }
    }

    /**
     * 写入访问器：provider 已挂载区块优先，population 访问器兜底，最后按需从 provider 创建。
     * <p>
     * Write accessor: loaded provider chunks first, the population accessor next, provider creation last.
     */
    private static final class StructureWriteManager extends SimpleChunkManager {

        private final LevelProvider provider;
        private final ChunkManager fallback;

        private StructureWriteManager(LevelProvider provider, long seed, ChunkManager fallback) {
            super(seed);
            this.provider = provider;
            this.fallback = fallback;
        }

        @Override
        public BaseFullChunk getChunk(int chunkX, int chunkZ) {
            BaseFullChunk chunk = this.provider.getLoadedChunk(chunkX, chunkZ);
            if (chunk != null) {
                return chunk;
            }
            chunk = this.fallback == null ? null : this.fallback.getChunk(chunkX, chunkZ);
            return chunk != null ? chunk : this.provider.getChunk(chunkX, chunkZ, true);
        }

        @Override
        public void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk) {
            throw new UnsupportedOperationException("Structure writes resolve chunks by coordinate");
        }

        @Override
        public int getMinBlockY() {
            return this.provider.getMinBlockY();
        }

        @Override
        public int getMaxBlockY() {
            return this.provider.getMaxBlockY();
        }
    }
}
