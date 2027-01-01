package cn.nukkit.level;

import cn.nukkit.math.BlockVector3;
import cn.nukkit.network.protocol.SubChunkPacket;
import cn.nukkit.network.protocol.SubChunkRequestPacket;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.*;
import org.jetbrains.annotations.ApiStatus;

import java.util.*;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.function.BooleanSupplier;
import java.util.function.ToIntBiFunction;
import java.util.function.ToLongFunction;

/**
 * 每玩家子区块请求的延期队列与流量记账：包数/offset 总数双上限的排队、按 offset 扣减的
 * in-flight 提交、当前 tick 的响应字节账本与条目账本（发送侧；立即提交与排空共用同一上限
 * ——高频单 offset 请求包无法绕过）。序列化在异步线程执行（见
 * {@link cn.nukkit.network.process.processor.common.SubChunkRequestProcessor}），完成应答经
 * {@link #offerCompletion} 回所属线程发送。除完成队列外所属线程专用。
 * <p>
 * Per-player deferred sub-chunk request queue and flow accounting: queueing under
 * packet/offset caps, in-flight-credited submission, and the current tick's
 * response-byte and entry ledgers (send-side; immediate submissions and drains share
 * one ceiling — bursts of single-offset request packets cannot bypass them).
 * Serialization runs on the async thread (see
 * {@link cn.nukkit.network.process.processor.common.SubChunkRequestProcessor}); completed
 * answers return to the owner via {@link #offerCompletion} for sending. Owner-thread
 * only except the completion queue.
 */
public class PlayerSubChunkRequestState {

    // 队列上限：包数与 offset 总数，超限的新请求转入拒绝队列
    // Queue caps: packets and total offsets; new requests over the caps move to the rejected queue
    private static final int MAX_DEFERRED_REQUESTS = 256;
    private static final int MAX_DEFERRED_OFFSETS = 65536;
    // 每 tick 每玩家响应序列化字节上限，超出部分留待下 tick / per-player per-tick response
    // byte cap; the excess waits for the next tick
    private static final int MAX_RESPONSE_TICK_BYTES = 4 * 1024 * 1024;
    // miss 补发积压上限（哈希数），超限丢弃并释放（客户端经重新请求重试）
    // / Miss-response backlog cap (hashes); over the cap entries drop and release
    // (the client retries via re-requests)
    private static final int MAX_DEFERRED_MISS_HASHES = 65536;
    // 已提交异步序列化未发送的 offset 上限：承载原每 tick 条目预算的防 burst 语义
    //（串行化离所属线程后，改为在途量门控；高频单 offset 请求包同样不能绕过）
    // / Cap on offsets submitted for async serialization but not yet sent: carries the
    // anti-burst role of the old per-tick entry budget once serialization left the main
    // thread (bursts of single-offset packets cannot bypass it either)
    public static final int MAX_IN_FLIGHT_OFFSETS = 256;

    private final ArrayDeque<SubChunkRequestPacket> deferredRequests = new ArrayDeque<>();
    // 队列保留的 offset 总数（空列表请求按 1 计）/ offsets retained in the queue (an empty list counts as 1)
    private int deferredOffsets;
    // Over-cap requests awaiting a failure answer; same caps as the deferred queue
    private final ArrayDeque<SubChunkRequestPacket> rejectedRequests = new ArrayDeque<>();
    private int rejectedOffsets;
    // miss 补发积压（BlobStatus 回报超出本 tick 字节预算的部分），按批排队、队头排空
    // / Miss-response backlog (the part of a BlobStatus report over this tick's byte
    // budget), queued per batch and drained from the head
    private final ArrayDeque<long[]> deferredMissBatches = new ArrayDeque<>();
    private int deferredMissHashes;
    private int blobEpoch;
    // 当前 tick 累计的响应序列化字节（立即应答与排空共用）/ response bytes accumulated
    // in the current tick (immediate answers and drains share it)
    private int responseBytesTick = -1;
    private int responseBytesThisTick;
    // 当前 tick 累计的昂贵条目数（发送侧记账，立即提交与排空共用）：高频单 offset 请求包
    // 不能绕过每 tick 条目预算 / expensive entries accumulated in the current tick
    // (send-side; immediate submissions and drains share it): bursts of single-offset
    // request packets must not bypass the per-tick entry budget
    private int spentEntriesTick = -1;
    private int spentEntriesThisTick;

    // ---- 异步序列化回传（唯一跨线程结构）---- / async serialization return (the only cross-thread structure) ----
    // worker 线程 offer、所属线程 poll；双端队列支持字节/条目预算耗尽时推回队头
    // / offered by the worker, polled on main; a deque so a budget-blocked head can be
    // pushed back to the front
    private final ConcurrentLinkedDeque<CompletedSubChunkAnswer> completions = new ConcurrentLinkedDeque<>();
    // 已提交未发送的 offset 数（所属线程专用）/ offsets submitted but not yet sent (owner-thread only)
    private int inFlightOffsets;
    // 换图必须废弃旧世界的异步应答。Discard in-flight terrain answers after a world change.
    private int epoch;

    // ---- 列级数据投递账本 / Column data-delivery ledger ----
    // 记录空壳列的方块数据是否已派发，随 unloadChunk/clear 回收
    // Tracks whether a shelled column's block data was dispatched; recycled on unloadChunk/clear
    private final Long2IntOpenHashMap columnWaitingSince = new Long2IntOpenHashMap();
    private final Long2IntOpenHashMap columnOutstanding = new Long2IntOpenHashMap();
    private final LongOpenHashSet columnDelivered = new LongOpenHashSet();
    // A new accepted shell owns a fresh receipt, even when clear() did not change the player epoch.
    private final Long2ObjectOpenHashMap<ColumnReceipt> columnReceipts = new Long2ObjectOpenHashMap<>();

    private static final class ColumnReceipt {
        long previousSections;
        long previousWorldSections;
        long deliveredSections;
        long sentSections;
        long replacementSections;
        long pendingFill;
        PlayerChunkTransfer.ColumnRefresh postponedFill;
        Int2ObjectOpenHashMap<BlockVector3> fillCenters;
        Int2ObjectOpenHashMap<IntOpenHashSet> earlyUpdates;
        boolean clientRequested;

        ColumnReceipt(ColumnReceipt old) {
            if (old == null) return;
            // 重发列头会作废在途请求，但客户端仍可能保留旧方块。
            // A new shell invalidates in-flight requests, not blocks already installed by the client.
            previousSections = old.previousSections | old.deliveredSections;
            previousWorldSections = old.previousWorldSections & ~old.deliveredSections;
            replacementSections = old.replacementSections & ~old.deliveredSections;
        }
    }

    // Failure releases active work but preserves the exact absolute-Y obligation until a retry succeeds.
    // Allocated only after a valid section fails; unload/full replacement/clear reclaim it.
    private Long2ObjectOpenHashMap<IntOpenHashSet> columnUndeliveredSections;

    /**
     * 一次异步序列化的完成应答：worker 构建的条目列表与缓存模式下的 blob 组装材料
     * （blobId/data 的最终组装在所属线程发送时完成——tryTrackClientCacheBlob 是玩家状态记账）。
     * <p>
     * A completed async serialization: the worker-built entry list plus, in cache mode,
     * the blob assembly parts (blobId/data are finalized on the owner thread at send —
     * tryTrackClientCacheBlob is player-state accounting).
     */
    public static final class CompletedSubChunkAnswer {
        public final int epoch;
        public final SubChunkRequestPacket request;
        public final boolean cacheMode;
        public final List<SubChunkPacket.SubChunkData> entries;
        /** 每条目的 section 字节哈希（0 = 该条目不参与 blob 跟踪），仅 cacheMode / per-entry section hash (0 = not trackable), cacheMode only */
        public final long[] blobHashes;
        /** 每条目的 section 字节（跟踪成功时 pin 的载荷），仅 cacheMode / per-entry section bytes (the payload pinned on a successful track), cacheMode only */
        public final byte[][] blobSections;
        /** 每条目的方块实体字节（跟踪成功时替换 data），仅 cacheMode / per-entry block-entity bytes (replaces data on a successful track), cacheMode only */
        public final byte[][] blobEntities;
        /**
         * 提交时占用的 in-flight offset 数，发送时归还；epoch 失配丢弃时不归还——clear() 已把
         * 计数清零，再减会扣到新 epoch 提交的额度
         * / in-flight offsets held at submit, released on send; NOT released on an
         * epoch-mismatch drop — clear() already zeroed the counter, releasing again would
         * take credit owned by new-epoch submissions
         */
        public final int offsets;
        public final Level sourceLevel;
        public final Map<Long, Object> columnReceipts;
        public final List<BlockVector3> submittedOffsets;

        public CompletedSubChunkAnswer(int epoch, SubChunkRequestPacket request, boolean cacheMode,
                                       List<SubChunkPacket.SubChunkData> entries,
                                       long[] blobHashes, byte[][] blobSections, byte[][] blobEntities,
                                       int offsets) {
            this(epoch, request, cacheMode, entries, blobHashes, blobSections, blobEntities, offsets, null, null, null);
        }

        public CompletedSubChunkAnswer(int epoch, SubChunkRequestPacket request, boolean cacheMode,
                                       List<SubChunkPacket.SubChunkData> entries,
                                       long[] blobHashes, byte[][] blobSections, byte[][] blobEntities, int offsets,
                                       Level sourceLevel, Map<Long, Object> columnReceipts, List<BlockVector3> submittedOffsets) {
            this.epoch = epoch;
            this.sourceLevel = sourceLevel;
            this.columnReceipts = columnReceipts;
            this.submittedOffsets = submittedOffsets;
            this.request = request;
            this.cacheMode = cacheMode;
            this.entries = entries;
            this.blobHashes = blobHashes;
            this.blobSections = blobSections;
            this.blobEntities = blobEntities;
            this.offsets = offsets;
        }

        // 分包时，缓存数据和投递坐标必须与条目同步切片。
        // Keep cache data and delivery coordinates aligned when splitting an answer.
        public CompletedSubChunkAnswer slice(int from, int to) {
            SubChunkRequestPacket part = request instanceof PlayerChunkTransfer.ColumnRefresh fill
                    ? new PlayerChunkTransfer.ColumnRefresh(fill.receipt) : new SubChunkRequestPacket();
            return slice(from, to, part);
        }

        private CompletedSubChunkAnswer slice(int from, int to, SubChunkRequestPacket part) {
            part.dimension = request.dimension;
            part.subChunkPosition = request.subChunkPosition;
            return new CompletedSubChunkAnswer(epoch, part, cacheMode, new ArrayList<>(entries.subList(from, to)),
                    blobHashes == null ? null : Arrays.copyOfRange(blobHashes, from, to),
                    blobSections == null ? null : Arrays.copyOfRange(blobSections, from, to),
                    blobEntities == null ? null : Arrays.copyOfRange(blobEntities, from, to),
                    to - from, sourceLevel, columnReceipts,
                    submittedOffsets == null ? null : new ArrayList<>(submittedOffsets.subList(from, to)));
        }
    }

    /**
     * 请求的 offset 数（空列表表示单个中心位置）。
     * <p>
     * Offset count of a request (an empty list means the single center position).
     */
    public static int requestOffsetCount(SubChunkRequestPacket pk) {
        return pk.positionOffsets.isEmpty() ? 1 : pk.positionOffsets.size();
    }

    /**
     * 去重重复 offset：重复条目只放大序列化与排队成本，无语义价值。
     * <p>
     * Dedups repeated offsets: duplicates only amplify serialization and queueing
     * cost, with no semantic value.
     */
    public static void dedupeRequestOffsets(SubChunkRequestPacket pk) {
        List<BlockVector3> offsets = pk.positionOffsets;
        if (offsets.size() <= 1) {
            return;
        }
        LongOpenHashSet seen = new LongOpenHashSet(offsets.size());
        List<BlockVector3> unique = new ArrayList<>(offsets.size());
        for (BlockVector3 offset : offsets) {
            // 各分量为有符号字节，& 0xFF 后无损打包 / components are signed bytes;
            // & 0xFF packs them losslessly
            long key = ((long) (offset.x & 0xFF) << 16) | ((offset.y & 0xFF) << 8) | (offset.z & 0xFF);
            if (seen.add(key)) {
                unique.add(offset);
            }
        }
        if (unique.size() != offsets.size()) {
            pk.positionOffsets = unique;
        }
    }

    /**
     * 入队一个新请求；包数或 offset 总数超上限时拒绝。
     * <p>
     * Enqueues a new request; rejected over the packet or offset cap.
     */
    public boolean tryDefer(SubChunkRequestPacket pk) {
        int count = requestOffsetCount(pk);
        if (this.deferredRequests.size() >= MAX_DEFERRED_REQUESTS
                || this.deferredOffsets + count > MAX_DEFERRED_OFFSETS) {
            return false;
        }
        this.deferredRequests.add(pk);
        this.deferredOffsets += count;
        // 重试也必须允许后到的拉取共用应答，直到对应层真正送达。
        // A pull arriving during a retry can still share the fill until that section is delivered.
        if (pk instanceof PlayerChunkTransfer.ColumnRefresh fill && fill.receipt instanceof ColumnReceipt receipt) {
            for (BlockVector3 offset : fill.positionOffsets) receipt.pendingFill |= sectionBit(offset.y);
        }
        return true;
    }

    /**
     * 重排队尾，无上限检查：剩余必小于刚出队的请求。
     * <p>
     * Requeues at the tail without cap checks: the residual is always smaller than
     * the request just dequeued.
     */
    public void requeue(SubChunkRequestPacket residual) {
        this.deferredRequests.add(residual);
        this.deferredOffsets += requestOffsetCount(residual);
    }

    /**
     * 按预算排空延期请求：answerer 消费 (pk, budget) 并返回消耗量（现行调用为提交异步
     * 序列化的 offset 数，从 in-flight 额度扣减），未答完的剩余 offset 由 answerer 自行
     * 重排队尾。预算（可为 0，表示本 tick 已耗尽，留待下 tick）或字节上限耗尽即停。
     * <p>
     * Drains deferred requests under a budget: the answerer consumes (pk, budget) and
     * returns what it spent (the current caller submits offsets for async serialization,
     * charged against in-flight credit); unanswered offsets are requeued by the answerer
     * itself. Stops once the budget (may be 0 — exhausted this tick, wait for the next)
     * or the byte ceiling is exhausted.
     */
    public int drain(ToIntBiFunction<SubChunkRequestPacket, Integer> answerer,
                     int budget, BooleanSupplier keepGoing) {
        return this.drain(answerer, budget, keepGoing, null);
    }

    /**
     * 带优先级的排空：priority 键更小先处理，null 退回 FIFO。
     * <p>
     * Priority-aware drain: a smaller key is served first; null falls back to FIFO.
     */
    public int drain(ToIntBiFunction<SubChunkRequestPacket, Integer> answerer, int budget,
                     BooleanSupplier keepGoing, ToLongFunction<SubChunkRequestPacket> priority) {
        int remaining = Math.max(0, budget);
        int spent = 0;
        while (!this.deferredRequests.isEmpty() && remaining > 0 && keepGoing.getAsBoolean()) {
            SubChunkRequestPacket pk = priority == null ? this.deferredRequests.poll() : this.pollNearest(priority);
            if (pk == null) {
                break;
            }
            this.deferredOffsets -= requestOffsetCount(pk);
            int consumed = Math.max(0, answerer.applyAsInt(pk, remaining));
            spent += consumed;
            remaining -= Math.min(consumed, remaining);
        }
        return spent;
    }

    /**
     * 取键最小的请求；同键保持先入先出，按身份移除。
     * <p>
     * Removes the smallest-key request; equal keys keep arrival order, removal by identity.
     */
    private SubChunkRequestPacket pollNearest(ToLongFunction<SubChunkRequestPacket> priority) {
        SubChunkRequestPacket best = null;
        long bestKey = Long.MAX_VALUE;
        for (SubChunkRequestPacket candidate : this.deferredRequests) {
            long key = priority.applyAsLong(candidate);
            if (best == null || key < bestKey) {
                bestKey = key;
                best = candidate;
            }
        }
        if (best != null) {
            this.deferredRequests.remove(best);
        }
        return best;
    }

    /**
     * 登记一个待以失败条目应答的超限请求。
     * <p>
     * Registers an over-cap request to be answered with failure entries.
     */
    public boolean tryReject(SubChunkRequestPacket pk) {
        int count = requestOffsetCount(pk);
        if (this.rejectedRequests.size() >= MAX_DEFERRED_REQUESTS
                || this.rejectedOffsets + count > MAX_DEFERRED_OFFSETS) {
            return false;
        }
        this.rejectedRequests.add(pk);
        this.rejectedOffsets += count;
        return true;
    }

    public SubChunkRequestPacket pollRejected() {
        SubChunkRequestPacket pk = this.rejectedRequests.poll();
        if (pk != null) {
            this.rejectedOffsets -= requestOffsetCount(pk);
        }
        return pk;
    }

    public void pushRejectedFront(SubChunkRequestPacket residual) {
        this.rejectedRequests.addFirst(residual);
        this.rejectedOffsets += requestOffsetCount(residual);
    }

    public boolean hasRejected() {
        return !this.rejectedRequests.isEmpty();
    }

    public boolean hasDeferred() {
        return !this.deferredRequests.isEmpty();
    }

    public int deferredPacketCount() {
        return this.deferredRequests.size();
    }

    public int deferredOffsetCount() {
        return this.deferredOffsets;
    }

    public SubChunkRequestPacket peekDeferred() {
        return this.deferredRequests.peek();
    }

    /**
     * 当前 tick 的响应字节记账：跨 tick 自动清零，立即应答与排空共用同一上限。
     * <p>
     * Per-tick response byte accounting: auto-zeroed across ticks; the immediate-answer
     * path and the drain share the same ceiling.
     */
    public void accountResponseBytes(int tick, int bytes) {
        if (this.responseBytesTick != tick) {
            this.responseBytesTick = tick;
            this.responseBytesThisTick = 0;
        }
        this.responseBytesThisTick += bytes;
    }

    public boolean responseBytesExceeded(int tick) {
        return this.responseBytesTick == tick
                && this.responseBytesThisTick >= MAX_RESPONSE_TICK_BYTES;
    }

    /** Whether response work has already reserved any bytes in this tick. */
    public boolean hasResponseBytes(int tick) {
        return this.responseBytesTick == tick && this.responseBytesThisTick > 0;
    }

    /**
     * 当前 tick 剩余响应字节预算（子区块应答与 miss 补发共用同一账本，跨 tick 自动重置）。
     * <p>
     * Remaining response byte budget this tick (sub-chunk answers and miss responses
     * share one ledger; auto-reset across ticks).
     */
    public int remainingResponseBytes(int tick) {
        if (this.responseBytesTick != tick) {
            return MAX_RESPONSE_TICK_BYTES;
        }
        return Math.max(0, MAX_RESPONSE_TICK_BYTES - this.responseBytesThisTick);
    }

    /**
     * 本 tick 剩余条目预算（tick 预算 − 累计已消耗；跨 tick 自动重置）。立即应答与
     * 排空都以剩余量为准，二者合计不得超每 tick 预算。
     * <p>
     * Remaining entry budget this tick (tick budget − accumulated spent; auto-reset
     * across ticks). Immediate answers and drains both run on the remainder so their
     * combined spend stays within the per-tick budget.
     */
    public int remainingEntryBudget(int tick, int tickBudget) {
        if (this.spentEntriesTick != tick) {
            return tickBudget;
        }
        return Math.max(0, tickBudget - this.spentEntriesThisTick);
    }

    /**
     * 记账本 tick 消耗的昂贵条目数（立即应答与排空共用同一账本）。
     * <p>
     * Accounts expensive entries spent this tick (immediate answers and drains share
     * the same ledger).
     */
    public void accountSpentEntries(int tick, int spent) {
        if (spent <= 0) {
            return;
        }
        if (this.spentEntriesTick != tick) {
            this.spentEntriesTick = tick;
            this.spentEntriesThisTick = 0;
        }
        this.spentEntriesThisTick += spent;
    }

    /**
     * 重置连接时同时作废地形请求和缓存补包。仅切换世界时可单独清理坐标请求。
     * <p>
     * Reset both terrain and blob requests on disconnect. World switches can clear coordinate requests separately.
     */
    public void clear() {
        this.clearChunkRequests();
        this.blobEpoch++;
        this.deferredMissBatches.clear();
        this.deferredMissHashes = 0;
        this.responseBytesTick = -1;
        this.responseBytesThisTick = 0;
    }

    /**
     * 换图时保留缓存补发队列和本 tick 已消耗的字节预算。
     * <p>
     * Keep queued blob responses and their per-tick byte charges across a world switch.
     */
    public void clearChunkRequests() {
        this.deferredRequests.clear();
        this.deferredOffsets = 0;
        this.rejectedRequests.clear();
        this.rejectedOffsets = 0;
        this.completions.clear();
        this.inFlightOffsets = 0;
        this.epoch++;
        this.spentEntriesTick = -1;
        this.spentEntriesThisTick = 0;
        this.columnWaitingSince.clear();
        this.columnOutstanding.clear();
        this.columnDelivered.clear();
        this.columnReceipts.clear();
        this.columnUndeliveredSections = null;
    }

    /**
     * 登记一列已发出：空壳进入等待并清除送达标记，全量发送直接记已送达。
     * <p>
     * Registers a sent column: a shell starts waiting and clears the delivery mark;
     * a full send is delivered right away.
     */
    public void onColumnSent(long index, int tick, boolean pullMode) {
        retireQueuedFill(index);
        clearUndeliveredSections(index);
        if (!pullMode) {
            this.columnReceipts.remove(index);
            this.columnWaitingSince.remove(index);
            this.columnOutstanding.remove(index);
            this.columnDelivered.add(index);
            return;
        }
        this.columnReceipts.put(index, new ColumnReceipt(this.columnReceipts.get(index)));
        this.columnWaitingSince.put(index, tick);
        this.columnOutstanding.put(index, 0);
        this.columnDelivered.remove(index);
    }

    public void forgetColumn(long index) {
        invalidateColumn(index);
        this.columnReceipts.remove(index);
        this.columnDelivered.remove(index);
    }

    /**
     * 废弃在途请求，但重载期间客户端仍持有已收到的地形。
     * <p>
     * Retire in-flight requests and report whether the client still holds this column during reload.
     */
    public boolean invalidateColumn(long index) {
        retireQueuedFill(index);
        clearUndeliveredSections(index);
        this.columnWaitingSince.remove(index);
        this.columnOutstanding.remove(index);
        return hasSentColumn(index);
    }

    public boolean hasSentColumn(long index) {
        return wasPullColumn(index) || this.columnDelivered.contains(index);
    }

    boolean wasPullColumn(long index) {
        return this.columnReceipts.containsKey(index);
    }

    boolean wasFullColumn(long index) {
        return this.columnDelivered.contains(index) && !wasPullColumn(index);
    }

    /** An accepted pull shell remains serviceable even after pull mode is disabled. */
    public boolean hasPullChunk(long index) {
        return this.columnWaitingSince.containsKey(index);
    }

    // 首次请求会重新排队尚未确认的补发，但客户端可能已安装首份区段并忽略重复应答。
    // The first pull requeues unconfirmed fills. An already installed section ignores duplicate replies.
    @ApiStatus.Internal
    public boolean expectsSection(long index, int sectionY) {
        return hasPullChunk(index) && (this.columnReceipts.get(index).sentSections & sectionBit(sectionY)) == 0;
    }

    @ApiStatus.Internal
    public void rememberEarlyUpdate(long index, int sectionY, int key) {
        if (!expectsSection(index, sectionY)) return;
        ColumnReceipt receipt = this.columnReceipts.get(index);
        if (receipt.earlyUpdates == null) receipt.earlyUpdates = new Int2ObjectOpenHashMap<>();
        receipt.earlyUpdates.computeIfAbsent(sectionY, ignored -> new IntOpenHashSet()).add(key);
    }

    @ApiStatus.Internal
    public Set<Integer> takeEarlyUpdates(long index, int sectionY) {
        ColumnReceipt receipt = this.columnReceipts.get(index);
        if (receipt == null || receipt.earlyUpdates == null) return Set.of();
        var sent = receipt.earlyUpdates.remove(sectionY);
        if (receipt.earlyUpdates.isEmpty()) receipt.earlyUpdates = null;
        return sent == null ? Set.of() : sent;
    }

    public boolean hasPullChunks() {
        return !this.columnWaitingSince.isEmpty();
    }

    // 等待额度的请求尚未计入 outstanding。每轮补发只扫描一次，其他列仍可继续。
    // Requests waiting for credit are not outstanding yet. Scan once per refresh pass.
    LongSet deferredColumns() {
        if (deferredRequests.isEmpty()) return LongSets.EMPTY_SET;
        LongSet columns = new LongOpenHashSet();
        for (SubChunkRequestPacket request : deferredRequests) {
            BlockVector3 center = request.subChunkPosition;
            if (request.positionOffsets.isEmpty()) columns.add(Level.chunkHash(center.x, center.z));
            for (BlockVector3 offset : request.positionOffsets) {
                columns.add(Level.chunkHash(center.x + offset.x, center.z + offset.z));
            }
        }
        return columns;
    }

    boolean isPullPending(long index, LongSet queued, boolean waitForFirstPull) {
        return this.columnOutstanding.get(index) > 0 || queued.contains(index)
                || (waitForFirstPull && !this.columnReceipts.get(index).clientRequested);
    }

    public void addOutstandingOffsets(long index, int count) {
        if (count <= 0 || !this.columnWaitingSince.containsKey(index)) {
            return;
        }
        this.columnOutstanding.addTo(index, count);
    }

    long postponeFill(PlayerChunkTransfer.ColumnRefresh request) {
        ColumnReceipt receipt = (ColumnReceipt) request.receipt;
        if (receipt.postponedFill == null) {
            receipt.postponedFill = request;
        } else {
            receipt.postponedFill.positionOffsets.addAll(request.positionOffsets);
        }
        long sections = 0;
        for (BlockVector3 offset : request.positionOffsets) sections |= sectionBit(offset.y);
        receipt.pendingFill |= sections;
        return sections;
    }

    boolean resumeFill(PlayerChunkTransfer.ColumnRefresh request) {
        if (!tryDefer(request)) return false;
        ((ColumnReceipt) request.receipt).postponedFill = null;
        return true;
    }

    private void retireQueuedFill(long index) {
        ColumnReceipt receipt = columnReceipts.get(index);
        if (receipt == null || receipt.pendingFill == 0) return;
        if (receipt.postponedFill != null) {
            rejectJoinedPulls(receipt.postponedFill);
            receipt.postponedFill = null;
        }
        if (deferredRequests.isEmpty()) return;
        // 分批提交会复制坐标，但补发始终属于原列头。
        // Residual batches copy their coordinates but keep the original shell's receipt.
        for (var it = deferredRequests.iterator(); it.hasNext();) {
            SubChunkRequestPacket request = it.next();
            if (!(request instanceof PlayerChunkTransfer.ColumnRefresh fill) || fill.receipt != receipt) continue;
            it.remove();
            deferredOffsets -= requestOffsetCount(request);
            rejectJoinedPulls(fill);
        }
    }

    // 只拒绝未提交部分。已提交的层由 matchPullCenter 在派发时应答。
    // Reject only unsent offsets. Submitted sections are matched by matchPullCenter at dispatch.
    @ApiStatus.Internal
    public void rejectJoinedPulls(PlayerChunkTransfer.ColumnRefresh request) {
        if (!(request.receipt instanceof ColumnReceipt receipt) || receipt.fillCenters == null) return;
        Map<BlockVector3, SubChunkRequestPacket> rejected = new LinkedHashMap<>();
        for (BlockVector3 offset : request.positionOffsets) {
            BlockVector3 center = receipt.fillCenters.get(offset.y);
            if (center == null) continue;
            SubChunkRequestPacket pull = rejected.computeIfAbsent(center, key -> {
                SubChunkRequestPacket packet = new SubChunkRequestPacket();
                packet.dimension = request.dimension;
                packet.subChunkPosition = key;
                return packet;
            });
            pull.positionOffsets.add(request.subChunkPosition.add(offset).subtract(center));
        }
        for (SubChunkRequestPacket pull : rejected.values()) {
            if (!tryReject(pull)) return;
        }
    }

    public boolean joinPendingFill(long index, int sectionY, BlockVector3 center) {
        if (sectionY < -32 || sectionY >= 32 || !hasPullChunk(index)) return false;
        ColumnReceipt receipt = this.columnReceipts.get(index);
        if ((receipt.pendingFill & sectionBit(sectionY)) == 0) return false;
        if (receipt.fillCenters == null) receipt.fillCenters = new Int2ObjectOpenHashMap<>();
        BlockVector3 old = receipt.fillCenters.get(sectionY);
        if (old != null) return old.equals(center);
        receipt.fillCenters.put(sectionY, center.clone());
        return true;
    }

    // 客户端会按请求中心和相对偏移匹配应答。共用补发数据时，只合并中心相同的连续层。
    // Clients can match replies by request center and offset. Group only consecutive layers with the same center.
    public CompletedSubChunkAnswer matchPullCenter(CompletedSubChunkAnswer answer) {
        if (!(answer.request instanceof PlayerChunkTransfer.ColumnRefresh fill)
                || !(fill.receipt instanceof ColumnReceipt receipt) || receipt.fillCenters == null
                || answer.entries.isEmpty() || answer.submittedOffsets == null) return answer;
        BlockVector3 origin = answer.request.subChunkPosition;
        BlockVector3 center = receipt.fillCenters.get(answer.submittedOffsets.get(0).y);
        int count = 1;
        while (count < answer.entries.size() && Objects.equals(center,
                receipt.fillCenters.get(answer.submittedOffsets.get(count).y))) count++;
        if (count == answer.entries.size() && center == null) return answer;
        if (count < answer.entries.size()) pushCompletionFront(answer.slice(count, answer.entries.size()));
        if (center == null) return answer.slice(0, count);
        var batch = answer.slice(0, count, new SubChunkRequestPacket());
        batch.request.subChunkPosition = center;
        for (int i = 0; i < count; i++) {
            BlockVector3 offset = origin.add(batch.submittedOffsets.get(i)).subtract(center);
            batch.submittedOffsets.set(i, offset);
            batch.entries.get(i).offset = offset.clone();
        }
        return batch;
    }

    private static void finishFill(ColumnReceipt receipt, int sectionY) {
        receipt.pendingFill &= ~sectionBit(sectionY);
        if (receipt.fillCenters != null) {
            receipt.fillCenters.remove(sectionY);
            if (receipt.fillCenters.isEmpty()) receipt.fillCenters = null;
        }
    }

    public void completeOutstandingOffsets(long index, int count) {
        if (count <= 0 || !this.columnWaitingSince.containsKey(index)) {
            return;
        }
        this.columnOutstanding.put(index, Math.max(0, this.columnOutstanding.get(index) - count));
        this.columnDelivered.add(index);
    }

    public Object columnReceipt(long index) {
        return hasPullChunk(index) ? this.columnReceipts.get(index) : null;
    }

    public void rememberAdvertisedSections(long index, DimensionData dimension, int limit) {
        this.columnReceipts.get(index).previousSections |= advertisedSections(dimension, limit);
    }

    static long advertisedSections(DimensionData dimension, int limit) {
        int count = dimension.getHeight() >> 4;
        if (limit >= 0) count = Math.min(count, limit);
        int minY = DimensionData.networkMinSectionY(dimension);
        long sections = 0;
        for (int i = 0; i < count; i++) sections |= sectionBit(minY + i);
        return sections;
    }

    long sectionsToReplace(long index) {
        ColumnReceipt receipt = this.columnReceipts.get(index);
        return receipt == null ? 0 : receipt.previousSections | receipt.previousWorldSections
                | receipt.deliveredSections | receipt.replacementSections;
    }

    // 首次加载也会补发，但移出视距时只有上一张地图的方块需要立即清除。
    // Initial fills also use the refresh queue. Only remaining blocks from the previous world need clearing on exit.
    void rememberPreviousWorldSections(long index, long sections) {
        this.columnReceipts.get(index).previousWorldSections |= sections;
    }

    boolean hasPendingWorldReplacement(long index) {
        ColumnReceipt receipt = this.columnReceipts.get(index);
        return receipt != null && (receipt.previousWorldSections & ~receipt.deliveredSections) != 0;
    }

    long pendingReplacement(long index) {
        ColumnReceipt receipt = this.columnReceipts.get(index);
        return receipt == null ? 0 : receipt.replacementSections & ~receipt.deliveredSections;
    }

    /**
     * 再次切图会取消在途补发，旧层的覆盖责任必须跟随列保留到下次切图。
     * <p>
     * A second transfer cancels in-flight refreshes, so retain the old sections on this shell's receipt.
     */
    long prepareColumnRefresh(long index, long sections) {
        ColumnReceipt receipt = this.columnReceipts.get(index);
        if (receipt == null) return 0;
        receipt.replacementSections |= sections;
        return sections & ~receipt.deliveredSections;
    }

    // 游戏线程卡顿时，主动补发可早于列头的安装。首个拉取证明客户端已能接收该列。
    // A stalled game thread can discard a fill before installing the shell. Its first pull confirms installation.
    long takeUnconfirmedFill(long index) {
        ColumnReceipt receipt = this.columnReceipts.get(index);
        if (receipt == null || receipt.clientRequested || !hasPullChunk(index)) return 0;
        receipt.clientRequested = true;
        long early = receipt.deliveredSections & receipt.replacementSections;
        receipt.deliveredSections &= ~early;
        return early;
    }

    /** 维度允许的绝对节坐标为 -32..31 / Absolute section Y ranges from -32 to 31. */
    static long sectionBit(int absoluteSectionY) {
        return 1L << (absoluteSectionY + 32);
    }

    public void releaseOutstandingOffsets(long index, int count) {
        if (count <= 0 || !this.columnWaitingSince.containsKey(index)) return;
        this.columnOutstanding.put(index, Math.max(0, this.columnOutstanding.get(index) - count));
    }

    /** Release active credit without claiming that the exact absolute section was delivered. */
    public void releaseOutstandingOffsets(long index, int count, int absoluteSectionY) {
        if (count <= 0 || !this.columnWaitingSince.containsKey(index)) return;
        releaseOutstandingOffsets(index, count);
        finishFill(this.columnReceipts.get(index), absoluteSectionY);
        if (this.columnUndeliveredSections == null) this.columnUndeliveredSections = new Long2ObjectOpenHashMap<>();
        this.columnUndeliveredSections.computeIfAbsent(index, ignored -> new IntOpenHashSet()).add(absoluteSectionY);
    }

    /** A successful retry fulfills only its own absolute-section obligation. */
    public void completeOutstandingOffsets(long index, int count, int absoluteSectionY) {
        if (count <= 0) return;
        if (!hasPullChunk(index)) {
            // 重载时应答可能先于新列头到达，不能把新列标记为就绪。
            // An answer can precede a reloaded shell. It must not mark the new shell ready.
            if (!wasFullColumn(index)) {
                this.columnReceipts.computeIfAbsent(index, key -> new ColumnReceipt(null)).previousSections |= sectionBit(absoluteSectionY);
            }
            return;
        }
        completeOutstandingOffsets(index, count);
        ColumnReceipt receipt = this.columnReceipts.get(index);
        finishFill(receipt, absoluteSectionY);
        receipt.deliveredSections |= sectionBit(absoluteSectionY);
        receipt.sentSections |= sectionBit(absoluteSectionY);
        if (this.columnUndeliveredSections != null) {
            IntOpenHashSet missing = this.columnUndeliveredSections.get(index);
            if (missing != null && missing.remove(absoluteSectionY) && missing.isEmpty()) clearUndeliveredSections(index);
        }
    }

    private void clearUndeliveredSections(long index) {
        if (this.columnUndeliveredSections == null) return;
        this.columnUndeliveredSections.remove(index);
        if (this.columnUndeliveredSections.isEmpty()) this.columnUndeliveredSections = null;
    }

    /**
     * 列数据是否就绪：未等待 / 已派发完 / 等待超过 timeoutTicks 均视为就绪。
     * <p>
     * Whether the column's data is ready: not waiting, fully dispatched, or past
     * {@code timeoutTicks} all count as ready.
     */
    public boolean isColumnDataReady(long index, int tick, int timeoutTicks) {
        if (!this.columnWaitingSince.containsKey(index)) {
            return true;
        }
        if (this.columnDelivered.contains(index) && this.columnOutstanding.get(index) <= 0
                && this.columnReceipts.get(index).pendingFill == 0
                && (this.columnUndeliveredSections == null || !this.columnUndeliveredSections.containsKey(index))) {
            return true;
        }
        return tick - this.columnWaitingSince.get(index) > timeoutTicks;
    }

    // ---- in-flight 与完成应答（见类注释的线程边界）---- / in-flight and completions (thread edges in the class javadoc) ----

    public int acquireInFlightOffsets(int desired) {
        if (desired <= 0) {
            return 0;
        }
        int granted = Math.min(desired, MAX_IN_FLIGHT_OFFSETS - this.inFlightOffsets);
        this.inFlightOffsets += granted;
        return granted;
    }

    /**
     * 归还已发送应答占用的 in-flight 额度（epoch 失配的应答不归还，见
     * {@link CompletedSubChunkAnswer#offsets}）。
     * <p>
     * Releases in-flight credit held by sent answers (epoch-mismatched answers do not
     * release; see {@link CompletedSubChunkAnswer#offsets}).
     */
    public void releaseInFlightOffsets(int count) {
        this.inFlightOffsets = Math.max(0, this.inFlightOffsets - count);
    }

    public int remainingInFlightOffsets() {
        return Math.max(0, MAX_IN_FLIGHT_OFFSETS - this.inFlightOffsets);
    }

    public int inFlightOffsetCount() {
        return this.inFlightOffsets;
    }

    public int epoch() {
        return this.epoch;
    }

    public int blobEpoch() {
        return this.blobEpoch;
    }

    /**
     * worker 线程回传一个完成应答（唯一跨线程写入口）。
     * <p>
     * Returns a completed answer from the worker (the only cross-thread write entry point).
     */
    public void offerCompletion(CompletedSubChunkAnswer answer) {
        this.completions.add(answer);
    }

    public CompletedSubChunkAnswer pollCompletion() {
        return this.completions.poll();
    }

    public void pushCompletionFront(CompletedSubChunkAnswer answer) {
        this.completions.addFirst(answer);
    }

    public boolean hasCompletions() {
        return !this.completions.isEmpty();
    }

    /**
     * miss 补发积压入队（BlobStatus 回报超出本 tick 字节预算的部分）；哈希总数超上限时
     * 拒绝，调用方应直接 resolve 释放 pin（客户端经重新请求重试）。
     * <p>
     * Enqueues a miss-response backlog batch (the part of a BlobStatus report over
     * this tick's byte budget); rejected over the total-hash cap — the caller should
     * resolve right away to release the pin (the client retries via re-requests).
     */
    public boolean tryDeferMissBatch(long[] hashes) {
        if (this.deferredMissHashes + hashes.length > MAX_DEFERRED_MISS_HASHES) {
            return false;
        }
        this.deferredMissBatches.add(hashes);
        this.deferredMissHashes += hashes.length;
        return true;
    }

    /**
     * 队头取一批积压的 miss 哈希（无则 null）。
     * <p>
     * Polls the head miss backlog batch (null when empty).
     */
    public long[] pollMissBatch() {
        long[] batch = this.deferredMissBatches.poll();
        if (batch != null) {
            this.deferredMissHashes -= batch.length;
        }
        return batch;
    }

    /**
     * 未补发完的剩余部分推回队头（本 tick 预算耗尽时）。
     * <p>
     * Pushes an unsent residual back to the head (byte budget exhausted this tick).
     */
    public void pushMissBatchFront(long[] batch) {
        this.deferredMissBatches.addFirst(batch);
        this.deferredMissHashes += batch.length;
    }

    public int deferredMissHashCount() {
        return this.deferredMissHashes;
    }
}
