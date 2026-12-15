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
    // 客户端异步安装列头。网易端实测间隔 8 tick 仍会丢弃替换，等待期间优先处理正常请求。
    // Clients install shells asynchronously. NetEase still dropped replacements after 8 ticks in tests.
    // Allow normal requests to complete first, within the 40-tick teleport timeout.
    private static final int REFRESH_DELAY_TICKS = 25;
    // 同批发送时网易端会忽略清空包。NetEase ignores clears batched with the empty shell.
    private static final int CLEAR_DELAY_TICKS = 5;

    private record Previous(boolean pull, long sections) { }
    private record Refresh(int tick, long sections, Object receipt) { }

    private final Player player;
    private final PlayerSubChunkRequestState state;
    private final LongSet loadQueue;
    private final Long2ObjectLinkedOpenHashMap<Previous> previous = new Long2ObjectLinkedOpenHashMap<>();
    @OnlyNetEase
    private final Long2ObjectLinkedOpenHashMap<Previous> recentlyUnloaded = new Long2ObjectLinkedOpenHashMap<>();
    private final Long2ObjectLinkedOpenHashMap<Refresh> refresh = new Long2ObjectLinkedOpenHashMap<>();
    private final Long2ObjectLinkedOpenHashMap<Previous> cleared = new Long2ObjectLinkedOpenHashMap<>();
    private int historyLimit;

    public PlayerChunkTransfer(Player player, PlayerSubChunkRequestState state, LongSet loadQueue) {
        this.player = player;
        this.state = state;
        this.loadQueue = loadQueue;
    }

    @OnlyNetEase
    public void rememberUnloadedColumn(long index) {
        // 网易端缩小视距或离开后仍可能保留方块。仅在下次切图时清理，不延长区块订阅。
        // NetEase can keep blocks beyond the current view. Save their bounds until transfer, not the subscription.
        boolean pull = state.wasPullColumn(index);
        if (!pull && !state.wasFullColumn(index)) return;
        historyLimit = Math.max(historyLimit, 2 * player.usedChunks.size());
        recentlyUnloaded.putAndMoveToLast(index, new Previous(pull, state.sectionsToReplace(index)));
        if (recentlyUnloaded.size() > historyLimit) recentlyUnloaded.removeFirst();
    }

    public void rememberColumns() {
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

    public boolean needsFullColumn(long index) {
        Previous old = previous.get(index);
        if (old == null) old = cleared.get(index);
        return old != null && !old.pull;
    }

    public boolean needsPullColumn(long index) {
        Previous old = previous.get(index);
        if (old == null) old = cleared.get(index);
        return old != null ? old.pull : refresh.containsKey(index);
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

    @OnlyNetEase
    public static boolean clearsOverlappingColumns(GameVersion version) {
        return version.isNetEase() && version.getProtocol() >= ProtocolInfo.v1_21_124;
    }

    @OnlyNetEase
    public boolean awaitingClear(long index) {
        Refresh work = refresh.get(index);
        if (work == null || work.receipt != null || !clearsOverlappingColumns(player.getGameVersion())) return false;
        // 新列头会取消清理，但延迟脚下的地形会让玩家下坠。插件拦截清空包时也不能一直等待。
        // New shells cancel clears. Never delay the ground under the player or stall on cancelled clears.
        return index != Level.chunkHash(player.getChunkX(), player.getChunkZ())
                && player.getServer().getTick() - work.tick < REFRESH_DELAY_TICKS;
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
            if (queued && (!early || !old.pull && index == landing && player.isSubChunkPullMode())) continue;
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
            if (old.pull) schedule(index, old.sections, null);
            else if (queued) rememberCleared(index, old);
            previous.remove(index);
        }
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
        recentlyUnloaded.remove(index);
        Previous old = previous.remove(index);
        Refresh pending = refresh.remove(index);
        Previous empty = cleared.remove(index);
        if (shell == null) return;

        long sections = state.pendingReplacement(index);
        if (old == null && pending == null && empty == null && sections == 0) return;
        if (empty != null) sections |= empty.sections;
        if (old != null) sections |= old.sections;
        if (pending != null) sections |= pending.sections;
        sections |= PlayerSubChunkRequestState.advertisedSections(player.getLevel().getDimensionData(), shell.subChunkLimit);
        if (sections != 0) schedule(index, sections, state.columnReceipt(index));
    }

    private void schedule(long index, long sections, Object receipt) {
        refresh.putAndMoveToLast(index, new Refresh(player.getServer().getTick(), sections, receipt));
    }

    public void tick() {
        while (!refresh.isEmpty()) {
            long index = refresh.firstLongKey();
            Refresh work = refresh.get(index);
            boolean early = work.receipt == null && clearsOverlappingColumns(player.getGameVersion());
            int delay = early ? CLEAR_DELAY_TICKS : REFRESH_DELAY_TICKS;
            if (player.getServer().getTick() - work.tick < delay) return;
            if (work.receipt != null && state.columnReceipt(index) == work.receipt) {
                if (!refreshSections(index, work.sections)) return;
            } else if (!clearSections(index, work.sections, early)) {
                if (refresh.get(index) == work) refresh.getAndMoveToLast(index);
                return;
            }
            refresh.remove(index, work);
        }
    }

    private boolean clearSections(long index, long sections, boolean early) {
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
        rememberCleared(index, new Previous(true, loading ? sections : 0));
        return true;
    }

    private void rememberCleared(long index, Previous column) {
        // 客户端可能不再请求刚清空的列 / Clients may skip requests for a recently cleared column.
        cleared.putAndMoveToLast(index, column);
        if (cleared.size() > historyLimit) cleared.removeFirst();
    }

    private boolean refreshSections(long index, long sections) {
        long missing = state.prepareColumnRefresh(index, sections);
        if (missing == 0) return true;
        SubChunkRequestPacket request = new SubChunkRequestPacket();
        request.dimension = player.getLevel().getDimension();
        request.subChunkPosition = new BlockVector3(Level.getHashX(index), 0, Level.getHashZ(index));
        for (int y = -32; y < 32; y++) {
            if ((missing & sectionBit(y)) != 0) request.positionOffsets.add(new BlockVector3(0, y, 0));
        }
        return state.tryDefer(request);
    }
}
