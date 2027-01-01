package cn.nukkit.level;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.api.OnlyNetEase;
import cn.nukkit.level.format.generic.BaseChunk;
import cn.nukkit.level.format.generic.serializer.NetworkChunkSerializer;
import cn.nukkit.level.util.BitArrayVersion;
import cn.nukkit.level.util.PalettedBlockStorage;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.network.protocol.LevelChunkPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.protocol.SubChunkPacket;
import cn.nukkit.network.protocol.SubChunkRequestPacket;
import cn.nukkit.network.protocol.types.SubChunkRequestResult;
import cn.nukkit.utils.BinaryStream;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import org.jetbrains.annotations.ApiStatus;

import static cn.nukkit.level.PlayerSubChunkRequestState.sectionBit;

/**
 * 同维度切图时沿用旧列的传输模式，客户端拒绝用完整列替换拉取列。
 * <p>
 * Preserve each column's delivery mode across worlds. Clients reject full replacements of pull shells.
 */
@ApiStatus.Internal
public final class PlayerChunkTransfer {
    // 近区包含换维度时客户端会等待的偏移 (4, 1)。
    // Include offsets up to (4, 1) in the area available for new pull shells.
    public static final int REQUIRED_VIEW_RADIUS_SQUARED = 17;
    @OnlyNetEase
    public static final int DIMENSION_LOADING_RADIUS = 5;

    // 客户端异步安装列头。网易端实测间隔 8 tick 仍会丢弃替换，等待期间优先处理正常请求。
    // Clients install shells asynchronously. NetEase still dropped replacements after 8 ticks in tests.
    // Allow normal requests to complete first, within the 40-tick teleport timeout.
    private static final int REFRESH_DELAY_TICKS = 25;
    // 首次请求可能仍在途，最多留出一个往返，并在传送超时前留 5 tick 处理补发。
    // Allow one round trip for the first pull, leaving five ticks to fill before the teleport timeout.
    private static final int MAX_PULL_GRACE_TICKS = 10;
    // 同批发送时网易端会忽略清空包。NetEase ignores clears batched with the empty shell.
    private static final int CLEAR_DELAY_TICKS = 5;

    private record Previous(boolean pull, long sections) { }
    private record Refresh(int tick, long sections, Object receipt) { }

    // 补发只服务原列头。列失效时只需拒绝后来加入的客户端请求。
    // A fill belongs to one shell. Only client pulls that joined it need a failure on invalidation.
    public static final class ColumnRefresh extends SubChunkRequestPacket {
        public final Object receipt;

        public ColumnRefresh(Object receipt) {
            this.receipt = java.util.Objects.requireNonNull(receipt);
        }
    }

    private final Player player;
    private final PlayerSubChunkRequestState state;
    private final LongSet loadQueue;
    private final Long2ObjectLinkedOpenHashMap<Previous> previous = new Long2ObjectLinkedOpenHashMap<>();
    private final Long2ObjectLinkedOpenHashMap<Previous> recentlyUnloaded = new Long2ObjectLinkedOpenHashMap<>();
    private final Long2ObjectLinkedOpenHashMap<Refresh> refresh = new Long2ObjectLinkedOpenHashMap<>();
    private final Long2ObjectLinkedOpenHashMap<Previous> cleared = new Long2ObjectLinkedOpenHashMap<>();
    private final Long2ObjectLinkedOpenHashMap<Refresh> delayedClears = new Long2ObjectLinkedOpenHashMap<>();
    private int historyLimit;
    @OnlyNetEase
    private Long2ObjectLinkedOpenHashMap<Previous> unconfirmedColumns;
    @OnlyNetEase
    private LongSet initialPaddingClears;

    public PlayerChunkTransfer(Player player, PlayerSubChunkRequestState state, LongSet loadQueue) {
        this.player = player;
        this.state = state;
        this.loadQueue = loadQueue;
    }

    public void rememberUnloadedColumn(long index) {
        // 网易端可能保留超过两屏的地形。淘汰记录前安排清空，不延长区块订阅。
        // NetEase can retain more than two views. Queue evictions for clearing without extending subscriptions.
        boolean pull = state.wasPullColumn(index);
        if (!pull && !state.wasFullColumn(index)) return;
        historyLimit = Math.max(historyLimit, 2 * player.usedChunks.size());
        Refresh pending = refresh.remove(index);
        long sections = state.sectionsToReplace(index) | (pending == null ? 0 : pending.sections);
        Previous column = new Previous(pull, sections);
        // 视距边缘的列可能在补发前移出视野，不能等到下次切图才清除旧层。
        // A column can leave the view before its replacement arrives. Clear it on this pass.
        if (state.hasPendingWorldReplacement(index)) {
            previous.put(index, column);
            return;
        }
        recentlyUnloaded.putAndMoveToLast(index, column);
        if (recentlyUnloaded.size() > historyLimit) {
            long oldest = recentlyUnloaded.firstLongKey();
            previous.put(oldest, recentlyUnloaded.removeFirst());
        }
    }

    public void rememberColumns() {
        // 加载界面未结束就离开时，客户端可能忽略这一轮清空。
        // An interrupted dimension change can discard the entire batch of clears.
        if (unconfirmedColumns != null) {
            for (var entry : unconfirmedColumns.long2ObjectEntrySet()) {
                previous.putIfAbsent(entry.getLongKey(), entry.getValue());
            }
        }
        previous.putAll(recentlyUnloaded);
        recentlyUnloaded.clear();
        // 连续传送不能遗忘仍等候刷新的地形 / Carry unfinished replacements through rapid switches.
        for (var entry : cleared.long2ObjectEntrySet()) {
            if (entry.getValue().sections != 0) previous.put(entry.getLongKey(), entry.getValue());
        }
        var pending = refresh.long2ObjectEntrySet().iterator();
        while (pending.hasNext()) {
            var entry = pending.next();
            if (entry.getValue().receipt == null) continue;
            previous.put(entry.getLongKey(), new Previous(true, entry.getValue().sections));
            pending.remove();
        }
        player.usedChunks.forEach((index, sent) -> {
            if (state != null && state.wasPullColumn(index)) {
                Previous old = previous.get(index.longValue());
                long sections = state.sectionsToReplace(index) | (old == null ? 0 : old.sections);
                previous.put(index.longValue(), new Previous(true, sections));
            } else if (sent || state != null && state.wasFullColumn(index)) {
                previous.put(index.longValue(), new Previous(false, 0));
            }
        });
        // 回程的列头可能在下一批清理之后才到达，保留两次视距内的坐标。
        // Returning shells can arrive after the next batch of clears. Bound history to two views.
        historyLimit = Math.max(historyLimit, 2 * player.usedChunks.size());
    }

    private Previous previousColumn(long index) {
        Previous old = previous.get(index);
        if (old == null) old = cleared.get(index);
        if (old == null && player.usedChunks.containsKey(index)) old = recentlyUnloaded.get(index);
        return old;
    }

    public boolean needsFullColumn(long index) {
        Previous old = previousColumn(index);
        return old != null && !old.pull;
    }

    public boolean needsPullColumn(long index) {
        Previous old = previousColumn(index);
        if (old != null) return old.pull;
        return refresh.containsKey(index) || (clearsOverlappingColumns(player.getGameVersion())
                && state != null && state.wasPullColumn(index));
    }

    // 缓存的整列或重载前的快照可能没有独立的生物群系数据。
    // Cached batches and pre-reload snapshots may lack a separate biome payload.
    public LevelChunkPacket rebuildShell(long index) {
        Level level = player.getLevel();
        int x = Level.getHashX(index);
        int z = Level.getHashZ(index);
        if (!(level.getChunkIfLoaded(x, z) instanceof BaseChunk chunk) || !chunk.isGenerated()) return null;
        LevelChunkPacket packet = new LevelChunkPacket();
        packet.chunkX = x;
        packet.chunkZ = z;
        packet.dimension = level.getDimension();
        packet.requestSubChunks = true;
        packet.subChunkLimit = level.getDimensionData().getHeight() >> 4;
        packet.data = NetworkChunkSerializer.serializePullPayload(chunk, player.getGameVersion(), packet.subChunkLimit);
        return packet;
    }

    public static boolean clearsOverlappingColumns(GameVersion version) {
        return version != null && version.getProtocol() >= ProtocolInfo.v1_21_124;
    }

    @OnlyNetEase
    public static boolean needsNetEaseViewSync(GameVersion version) {
        return clearsOverlappingColumns(version) && version.isNetEase();
    }

    public boolean awaitingClear(long index) {
        Refresh work = refresh.get(index);
        if (work == null || work.receipt != null || !clearsOverlappingColumns(player.getGameVersion())) return false;
        // 新列头会取消清理，但延迟脚下的地形会让玩家下坠。插件拦截清空包时也不能一直等待。
        // New shells cancel clears. Never delay the ground under the player or stall on cancelled clears.
        return index != Level.chunkHash(player.getChunkX(), player.getChunkZ())
                && player.getServer().getTick() - work.tick < REFRESH_DELAY_TICKS;
    }

    @OnlyNetEase
    public void beginDimensionView() {
        unconfirmedColumns = previous.clone();
        initialPaddingClears = !previous.isEmpty() && player.getViewDistance() < DIMENSION_LOADING_RADIUS
                ? new LongOpenHashSet() : null;
    }

    @OnlyNetEase
    public void finishDimensionView() {
        unconfirmedColumns = null;
        initialPaddingClears = null;
    }

    /**
     * 网易端换维度时还会等待圆形视距外的列，包括相对位置 (4,1) 和 (1,4)。
     * <p>
     * NetEase waits for columns just outside the circular view, including offsets (4,1) and (1,4).
     */
    @OnlyNetEase
    public void completeDimensionView() {
        int x = player.getChunkX();
        int z = player.getChunkZ();
        Previous empty = new Previous(false, 0);
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                if (dx * dx + dz * dz > REQUIRED_VIEW_RADIUS_SQUARED) continue;
                long index = Level.chunkHash(x + dx, z + dz);
                if (loadQueue.contains(index) || player.usedChunks.containsKey(index)) continue;
                if (initialPaddingClears != null && initialPaddingClears.contains(index)) continue;
                previous.putIfAbsent(index, empty);
            }
        }
        // 已成功清理的列只抵扣首轮补空。加载界面未确认时仍要重试。
        // Credit accepted clears only for the first pass. An unconfirmed loading screen still needs retries.
        initialPaddingClears = null;
        clearOutsideView();
    }

    public void clearOutsideView() {
        if (previous.isEmpty()) return;
        // 同坐标的新地形可能等数秒才到达，期间网易端会继续碰撞旧方块。
        // NetEase keeps colliding with old blocks while overlapping terrain is still loading.
        boolean early = clearsOverlappingColumns(player.getGameVersion());
        long landing = Level.chunkHash(player.getChunkX(), player.getChunkZ());
        byte[] empty = null;
        for (long index : previous.keySet().toLongArray()) {
            Previous old = previous.get(index);
            if (old == null) continue;
            boolean queued = loadQueue.contains(index);
            if (queued && !early) continue;
            // 连发空列头和新列头会丢层。落脚区外只提前清理首轮过后仍未开始加载的列。
            // Back-to-back shells lose sections. Outside the landing, clear only columns still waiting after the first pass.
            if (queued && player.isSubChunkPullMode()) {
                if (!old.pull && index == landing) continue;
                if (old.pull && !player.isLandingColumn(index)
                        && (player.usedChunks.isEmpty() || player.usedChunks.containsKey(index))) continue;
            }
            if (old.pull && old.sections == 0) {
                rememberCleared(index, old);
                previous.remove(index);
                continue;
            }
            if (empty == null) empty = emptyColumnData();
            LevelChunkPacket packet = new LevelChunkPacket();
            packet.chunkX = Level.getHashX(index);
            packet.chunkZ = Level.getHashZ(index);
            packet.dimension = player.getLevel().getDimension();
            packet.requestSubChunks = old.pull;
            packet.data = empty.clone();
            if (!player.sendChunkViewPacket(packet)) {
                if (previous.get(index) == old) previous.getAndMoveToLast(index);
                return;
            }
            if (initialPaddingClears != null && !queued && isDimensionPadding(index, landing)) initialPaddingClears.add(index);
            if (old.pull) schedule(index, old.sections, null);
            else if (queued) rememberCleared(index, old);
            previous.remove(index);
        }
    }

    @OnlyNetEase
    private boolean isDimensionPadding(long index, long landing) {
        long dx = Level.getHashX(index) - Level.getHashX(landing);
        long dz = Level.getHashZ(index) - Level.getHashZ(landing);
        return dx * dx + dz * dz <= REQUIRED_VIEW_RADIUS_SQUARED && !player.usedChunks.containsKey(index);
    }

    private byte[] emptyColumnData() {
        BinaryStream stream = new BinaryStream();
        PalettedBlockStorage biome = PalettedBlockStorage.createWithDefaultState(BitArrayVersion.V0, 0);
        int sections = player.getLevel().getDimensionData().getHeight() >> 4;
        for (int i = 0; i < sections; i++) biome.writeTo(stream);
        stream.putByte((byte) 0); // no border blocks
        return stream.getBuffer();
    }

    public void onColumnSent(long index, LevelChunkPacket shell) {
        Previous old = previous.remove(index);
        Previous unloaded = recentlyUnloaded.remove(index);
        Refresh pending = refresh.remove(index);
        Refresh delayed = delayedClears.remove(index);
        Previous empty = cleared.remove(index);
        if (shell == null) return;

        // 首次加载也可能漏拉，补发时再排除已收到应答的层。
        // Even the first view can miss requests. Subtract answered sections when the refresh runs.
        boolean early = clearsOverlappingColumns(player.getGameVersion());
        long sections = early
                ? state.sectionsToReplace(index) : state.pendingReplacement(index);
        if (old == null && unloaded == null && pending == null && empty == null && delayed == null && sections == 0) return;

        long inherited = old == null ? 0 : old.sections;
        if (empty != null) inherited |= empty.sections;
        if (delayed != null) inherited |= delayed.sections;
        if (pending != null && pending.receipt == null) inherited |= pending.sections;
        if (early && inherited != 0) state.rememberPreviousWorldSections(index, inherited);
        sections |= inherited;
        if (unloaded != null) sections |= unloaded.sections;
        if (pending != null) sections |= pending.sections;
        sections |= PlayerSubChunkRequestState.advertisedSections(player.getLevel().getDimensionData(), shell.subChunkLimit);
        if (sections != 0) schedule(index, sections, state.columnReceipt(index));
    }

    private void schedule(long index, long sections, Object receipt) {
        refresh.putAndMoveToLast(index, new Refresh(player.getServer().getTick(), sections, receipt));
    }

    public void retryEarlyFill(long index) {
        long sections = state.takeUnconfirmedFill(index);
        if (sections == 0) return;
        Refresh work = refresh.get(index);
        Object receipt = state.columnReceipt(index);
        if (work != null && work.receipt == receipt) {
            refresh.put(index, new Refresh(work.tick, work.sections | sections, receipt));
        } else {
            schedule(index, sections, receipt);
        }
    }

    // 队列满时保留同一列的所有缺层。原补发已经等过客户端安装列头的宽限期。
    // Keep all missing sections when the queue is full. The original fill already waited for shell installation.
    public void retryFill(long index, ColumnRefresh fill) {
        Refresh work = refresh.get(index);
        long sections = work != null && work.receipt == fill.receipt ? work.sections : 0;
        sections |= state.postponeFill(fill);
        int due = player.getServer().getTick() - REFRESH_DELAY_TICKS - MAX_PULL_GRACE_TICKS;
        refresh.putAndMoveToFirst(index, new Refresh(due, sections, fill.receipt));
    }

    @OnlyNetEase
    public boolean hasPendingRefreshes() {
        return !refresh.isEmpty() || (state != null && (state.hasDeferred() || state.inFlightOffsetCount() > 0));
    }

    public void tick() {
        retryOutsideClears();
        int remaining = refresh.size();
        boolean postponed = false;
        LongSet queued = null;
        int firstPullDelay = REFRESH_DELAY_TICKS;
        while (remaining-- > 0 && !refresh.isEmpty()) {
            long index = refresh.firstLongKey();
            Refresh work = refresh.get(index);
            boolean early = work.receipt == null && clearsOverlappingColumns(player.getGameVersion());
            int delay = early ? CLEAR_DELAY_TICKS : REFRESH_DELAY_TICKS;
            int age = player.getServer().getTick() - work.tick;
            boolean due = age >= delay;
            if (!due && !postponed) return;
            boolean current = work.receipt != null && state.columnReceipt(index) == work.receipt;
            // 在途请求完成后才能判定缺层。轮转一遍，避免阻塞其他列或打乱下一轮的先后顺序。
            // Wait for in-flight answers before computing missing sections. Rotate once to preserve queue order.
            if (due && current && queued == null) {
                queued = state.deferredColumns();
                var session = player.getNetworkSession();
                if (session != null && clearsOverlappingColumns(player.getGameVersion())) {
                    firstPullDelay += (int) Math.min(MAX_PULL_GRACE_TICKS, session.getPing() / 50);
                }
            }
            if (!due || (current && state.isPullPending(index, queued, age < firstPullDelay))) {
                refresh.getAndMoveToLast(index);
                postponed = true;
                continue;
            }
            if (current) {
                if (!refreshSections(index, work)) return;
            } else if (!clearSections(index, work, early)) {
                if (refresh.get(index) == work) refresh.getAndMoveToLast(index);
                return;
            }
            refresh.remove(index, work);
        }
    }

    // 网易端可能在首次清理后才安装视距外的旧地形。单独排队，避免阻塞落脚区。
    // NetEase can install off-screen terrain after the first clear. Keep retries out of the landing queue.
    private void retryOutsideClears() {
        while (!delayedClears.isEmpty()) {
            long index = delayedClears.firstLongKey();
            Refresh work = delayedClears.get(index);
            if (player.getServer().getTick() - work.tick < REFRESH_DELAY_TICKS) return;
            if (!clearSections(index, work, false)) {
                if (delayedClears.get(index) == work) delayedClears.getAndMoveToLast(index);
                return;
            }
            delayedClears.remove(index, work);
        }
    }

    private boolean clearSections(long index, Refresh work, boolean early) {
        long sections = work.sections;
        boolean loading = loadQueue.contains(index) || player.usedChunks.containsKey(index);
        if (loading && !early) {
            if (state != null && state.wasPullColumn(index)) {
                state.prepareColumnRefresh(index, sections);
                return true;
            }
            // 已重新进入视距但新列仍在加载，旧列高处的方块仍需要覆盖。
            // A returning column may still be loading. Keep the old sections above the new terrain.
            previous.put(index, new Previous(true, sections));
            return true;
        }
        SubChunkPacket packet = new SubChunkPacket();
        packet.dimension = player.getLevel().getDimension();
        packet.centerPosition = new BlockVector3(Level.getHashX(index), 0, Level.getHashZ(index));
        for (int y = -32; y < 32; y++) {
            if ((sections & sectionBit(y)) == 0) continue;
            SubChunkPacket.SubChunkData entry = new SubChunkPacket.SubChunkData();
            entry.offset = new BlockVector3(0, y, 0);
            entry.result = SubChunkRequestResult.SUCCESS_ALL_AIR;
            entry.heightMapType = SubChunkPacket.HeightMapDataType.TOO_LOW;
            entry.renderHeightMapType = entry.heightMapType;
            packet.subChunks.add(entry);
        }
        if (!player.sendChunkViewPacket(packet)) return false;
        if (early && !loading && player.getServer().getTick() - work.tick < REFRESH_DELAY_TICKS) {
            delayedClears.putAndMoveToLast(index, work);
        }
        rememberCleared(index, new Previous(true, loading ? sections : 0));
        return true;
    }

    private void rememberCleared(long index, Previous column) {
        // 客户端可能不再请求刚清空的列 / Clients may skip requests for a recently cleared column.
        cleared.putAndMoveToLast(index, column);
        if (cleared.size() > historyLimit) {
            delayedClears.remove(cleared.firstLongKey());
            cleared.removeFirst();
        }
    }

    private boolean refreshSections(long index, Refresh work) {
        // 同维度的旧世界可能更高，越界层无法完成补发。
        // Worlds with the same dimension ID can differ in height. Out-of-range sections cannot be filled.
        long missing = state.prepareColumnRefresh(index, work.sections)
                & PlayerSubChunkRequestState.advertisedSections(player.getLevel().getDimensionData(), -1);
        if (missing == 0) return true;
        ColumnRefresh request = new ColumnRefresh(work.receipt);
        request.dimension = player.getLevel().getDimension();
        request.subChunkPosition = new BlockVector3(Level.getHashX(index), 0, Level.getHashZ(index));
        for (int y = -32; y < 32; y++) {
            if ((missing & sectionBit(y)) != 0) request.positionOffsets.add(new BlockVector3(0, y, 0));
        }
        return state.resumeFill(request);
    }
}
