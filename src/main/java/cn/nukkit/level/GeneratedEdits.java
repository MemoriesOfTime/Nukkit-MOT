package cn.nukkit.level;

import cn.nukkit.GameVersion;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.protocol.UpdateBlockPacket;
import cn.nukkit.network.protocol.UpdateSubChunkBlocksPacket;
import cn.nukkit.network.protocol.types.BlockChangeEntry;
import it.unimi.dsi.fastutil.ints.Int2ObjectRBTreeMap;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import org.jetbrains.annotations.ApiStatus;

import java.util.Arrays;
import java.util.Collection;

/**
 * 一次生成在已填充列中改动的方块。大型结构可能在玩家收到该列之后才写入，而生成写入不触发方块更新，
 * 须由 {@link Level#announceGeneratedEdits} 下发。由生成线程填写，完成后移交世界线程。
 * <p>
 * Blocks one generation pass changed in columns that were already populated. A large structure can reach a column
 * after players received it, and generation writes trigger no block updates, so
 * {@link Level#announceGeneratedEdits} has to deliver them. Filled by the generating thread and handed to the
 * level thread once the pass is done.
 */
@ApiStatus.Internal
public class GeneratedEdits {

    // 补光副本沿用原列的记录，只有发布结构改动才使在途的地形快照过期。
    // Relit copies share this counter. Only published structure edits invalidate outstanding terrain snapshots.
    public static final class Revision {
        private long value;

        void advance() {
            this.value++;
        }

        public long value() {
            return this.value;
        }
    }

    private final Long2ObjectLinkedOpenHashMap<Column> columns = new Long2ObjectLinkedOpenHashMap<>();
    private Column last;

    public void record(BaseFullChunk chunk, int x, int y, int z, int layer) {
        Column column = this.last;
        if (column == null || column.chunk != chunk) {
            column = this.columns.get(chunk.getIndex());
            if (column == null || column.chunk != chunk) {
                column = new Column(chunk);
                this.columns.put(chunk.getIndex(), column);
            }
            this.last = column;
        }
        (layer == 0 ? column.blocks : column.extraBlocks).add(y << 8 | (z & 15) << 4 | x & 15);
    }

    public boolean isEmpty() {
        return this.columns.isEmpty();
    }

    /** 该列由调用方整体通知时跳过。<p>Skips a column the caller announces as a whole. */
    public void discard(int chunkX, int chunkZ) {
        this.columns.remove(Level.chunkHash(chunkX, chunkZ));
        this.last = null;
    }

    /**
     * 高度图在该列填充时算好，之后的写入会使其过期，而客户端随子区块一起接收它。
     * <p>
     * Heights are computed when a column is populated. Later writes leave them stale, and clients receive them
     * together with the sub-chunks.
     */
    public void refreshHeights() {
        this.columns.values().forEach(Column::refreshHeights);
    }

    Collection<Column> columns() {
        return this.columns.values();
    }

    // 增量更新须与整列下发的高度范围一致。Deltas must stay within the height range of the full column.
    static boolean supportsBlockY(int protocol, int y) {
        return protocol >= ProtocolInfo.v1_18_0 || (y >= 0 && y <= 255);
    }

    static final class Column {

        private final BaseFullChunk chunk;
        // 键为 y << 8 | z << 4 | x。Keys are y << 8 | z << 4 | x.
        private final IntOpenHashSet blocks = new IntOpenHashSet();
        private final IntOpenHashSet extraBlocks = new IntOpenHashSet();

        private Column(BaseFullChunk chunk) {
            this.chunk = chunk;
        }

        int x() {
            return this.chunk.getX();
        }

        int z() {
            return this.chunk.getZ();
        }

        int size() {
            return this.blocks.size() + this.extraBlocks.size();
        }

        boolean contains(int x, int y, int z) {
            return this.blocks.contains(y << 8 | (z & 15) << 4 | x & 15);
        }

        private void refreshHeights() {
            int[] tops = new int[256];
            Arrays.fill(tops, Integer.MIN_VALUE);
            IntIterator changed = this.blocks.iterator();
            while (changed.hasNext()) {
                int block = changed.nextInt();
                tops[block & 255] = Math.max(tops[block & 255], block >> 8);
            }
            int minY = this.chunk.getProvider() == null ? 0 : this.chunk.getProvider().getMinBlockY();
            for (int i = 0; i < tops.length; i++) {
                int x = i & 15;
                int z = i >> 4;
                int height = this.chunk.getHeightMap(x, z);
                if (tops[i] == Integer.MIN_VALUE || tops[i] + 1 < height) continue;
                int top = tops[i];
                while (top >= minY && this.chunk.getBlockId(x, top, z) == BlockID.AIR) top--;
                if (top + 1 != height) this.chunk.setHeightMap(x, z, top + 1);
            }
        }

        /**
         * 按子区块合并改动，客户端每个子区块只需重建一次。
         * <p>
         * Groups the changes by sub-chunk, so the client rebuilds each of them once.
         */
        Collection<UpdateSubChunkBlocksPacket> encode(BaseFullChunk live, GameVersion version) {
            Int2ObjectRBTreeMap<UpdateSubChunkBlocksPacket> sections = new Int2ObjectRBTreeMap<>();
            for (int layer = 0; layer < 2; layer++) {
                IntIterator changed = (layer == 0 ? this.blocks : this.extraBlocks).iterator();
                while (changed.hasNext()) {
                    int block = changed.nextInt();
                    int y = block >> 8;
                    if (!supportsBlockY(version.getProtocol(), y)) continue;
                    int x = block & 15;
                    int z = block >> 4 & 15;
                    UpdateSubChunkBlocksPacket packet = sections.get(y >> 4);
                    if (packet == null) {
                        packet = new UpdateSubChunkBlocksPacket();
                        packet.position = new BlockVector3(this.x() << 4, y & ~15, this.z() << 4);
                        sections.put(y >> 4, packet);
                    }
                    (layer == 0 ? packet.standardBlocks : packet.extraBlocks).add(new BlockChangeEntry(
                            new BlockVector3((this.x() << 4) + x, y, (this.z() << 4) + z),
                            Integer.toUnsignedLong(live.getBlockRuntimeId(version, x, y, z, layer)),
                            UpdateBlockPacket.FLAG_NETWORK, 0, BlockChangeEntry.MessageType.NONE));
                }
            }
            return sections.values();
        }
    }
}
