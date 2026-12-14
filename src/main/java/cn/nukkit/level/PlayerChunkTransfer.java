package cn.nukkit.level;

import cn.nukkit.Player;
import cn.nukkit.level.format.generic.BaseChunk;
import cn.nukkit.level.format.generic.serializer.NetworkChunkSerializer;
import cn.nukkit.level.util.BitArrayVersion;
import cn.nukkit.level.util.PalettedBlockStorage;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.network.protocol.LevelChunkPacket;
import cn.nukkit.network.protocol.SubChunkPacket;
import cn.nukkit.network.protocol.SubChunkRequestPacket;
import cn.nukkit.network.protocol.types.SubChunkRequestResult;
import cn.nukkit.utils.BinaryStream;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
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

    private record Previous(boolean pull, long sections) { }
    private record Refresh(int tick, long sections, Object receipt) { }

    private final Player player;
    private final PlayerSubChunkRequestState state;
    private final LongSet loadQueue;
    private final Long2ObjectLinkedOpenHashMap<Previous> previous = new Long2ObjectLinkedOpenHashMap<>();
    private final Long2ObjectLinkedOpenHashMap<Refresh> refresh = new Long2ObjectLinkedOpenHashMap<>();
    private final LongLinkedOpenHashSet cleared = new LongLinkedOpenHashSet();
    private int historyLimit;

    public PlayerChunkTransfer(Player player, PlayerSubChunkRequestState state, LongSet loadQueue) {
        this.player = player;
        this.state = state;
        this.loadQueue = loadQueue;
    }

    public void rememberColumns() {
        // 连续传送不能遗忘仍等候刷新的地形 / Carry unfinished replacements through rapid switches.
        var pending = refresh.long2ObjectEntrySet().iterator();
        while (pending.hasNext()) {
            var entry = pending.next();
            if (entry.getValue().receipt == null) continue;
            previous.put(entry.getLongKey(), new Previous(true, entry.getValue().sections));
            pending.remove();
        }
        player.usedChunks.forEach((index, sent) -> {
            if (!sent) return;
            Previous old = previous.get(index.longValue());
            long sections = old == null ? 0 : old.sections;
            boolean pull = state != null && state.hasPullChunk(index);
            if (pull) sections |= state.sectionsToReplace(index);
            previous.put(index.longValue(), new Previous(pull, sections));
        });
        // 回程的列头可能在下一批清理之后才到达，保留两次视距内的坐标。
        // Returning shells can arrive after the next batch of clears. Bound history to two views.
        historyLimit = Math.max(historyLimit, 2 * player.usedChunks.size());
    }

    public boolean needsFullColumn(long index) {
        Previous old = previous.get(index);
        return old != null && !old.pull;
    }

    public boolean needsPullColumn(long index) {
        Previous old = previous.get(index);
        return old != null ? old.pull : refresh.containsKey(index) || cleared.contains(index);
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

    public void clearOutsideView() {
        if (previous.isEmpty()) return;
        byte[] empty = null;
        for (long index : previous.keySet().toLongArray()) {
            if (loadQueue.contains(index)) continue;
            Previous old = previous.get(index);
            if (old == null) continue;
            if (old.pull && old.sections == 0) {
                rememberCleared(index);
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
        Previous old = previous.remove(index);
        Refresh pending = refresh.remove(index);
        boolean reentering = cleared.remove(index);
        if (shell == null || (old == null && pending == null && !reentering)) return;

        long sections = old == null ? 0 : old.sections;
        if (pending != null) sections |= pending.sections;
        DimensionData dimension = player.getLevel().getDimensionData();
        int count = dimension.getHeight() >> 4;
        if (shell.subChunkLimit >= 0) count = Math.min(count, shell.subChunkLimit);
        int minY = DimensionData.networkMinSectionY(dimension);
        for (int i = 0; i < count; i++) sections |= sectionBit(minY + i);
        if (sections != 0) schedule(index, sections, state.columnReceipt(index));
    }

    private void schedule(long index, long sections, Object receipt) {
        refresh.putAndMoveToLast(index, new Refresh(player.getServer().getTick(), sections, receipt));
    }

    public void tick() {
        while (!refresh.isEmpty()) {
            long index = refresh.firstLongKey();
            Refresh work = refresh.get(index);
            if (player.getServer().getTick() - work.tick < REFRESH_DELAY_TICKS) return;
            if (work.receipt != null && state.columnReceipt(index) == work.receipt) {
                if (!refreshSections(index, work.sections)) return;
            } else if (!clearSections(index, work.sections)) {
                if (refresh.get(index) == work) refresh.getAndMoveToLast(index);
                return;
            }
            refresh.remove(index, work);
        }
    }

    private boolean clearSections(long index, long sections) {
        if (loadQueue.contains(index) || player.usedChunks.containsKey(index)) {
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
        rememberCleared(index);
        return true;
    }

    private void rememberCleared(long index) {
        // 客户端可能不再请求刚清空的列 / Clients may skip requests for a recently cleared column.
        cleared.addAndMoveToLast(index);
        if (cleared.size() > historyLimit) cleared.removeFirstLong();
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
