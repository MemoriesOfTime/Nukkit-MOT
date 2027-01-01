package cn.nukkit.network.protocol;

import cn.nukkit.math.BlockVector3;
import cn.nukkit.network.protocol.types.BlockChangeEntry;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.ToString;

import java.util.List;

@ToString
public class UpdateSubChunkBlocksPacket extends DataPacket {

    public static final byte NETWORK_ID = ProtocolInfo.UPDATE_SUB_CHUNK_BLOCKS_PACKET;

    public BlockVector3 position;

    public List<BlockChangeEntry> standardBlocks = new ObjectArrayList<>();
    public List<BlockChangeEntry> extraBlocks = new ObjectArrayList<>();

    @Override
    public UpdateSubChunkBlocksPacket clone() {
        UpdateSubChunkBlocksPacket copy = (UpdateSubChunkBlocksPacket) super.clone();
        copy.position = this.position == null ? null : this.position.clone();
        copy.standardBlocks = copyEntries(this.standardBlocks);
        copy.extraBlocks = copyEntries(this.extraBlocks);
        return copy;
    }

    // 发包事件可以改动坐标，即使包住它的记录不可变。
    // Send listeners can mutate positions even inside immutable records.
    private static List<BlockChangeEntry> copyEntries(List<BlockChangeEntry> entries) {
        List<BlockChangeEntry> copy = new ObjectArrayList<>(entries.size());
        for (BlockChangeEntry entry : entries) {
            copy.add(new BlockChangeEntry(entry.blockPos().clone(), entry.runtimeID(), entry.updateFlags(),
                    entry.messageEntityID(), entry.messageType()));
        }
        return copy;
    }

    @Override
    public byte pid() {
        return NETWORK_ID;
    }

    @Override
    public void decode() {
        this.decodeUnsupported();
    }

    @Override
    public void encode() {
        this.reset();
        putBlockVector3(this.position);
        this.putArray(this.standardBlocks, ((stream, entry) -> {
            putBlockVector3(entry.blockPos());
            putUnsignedVarInt(entry.runtimeID());
            putUnsignedVarInt(entry.updateFlags());
            putUnsignedVarLong(entry.messageEntityID());
            putUnsignedVarInt(entry.messageType().ordinal());
        }));
        this.putArray(this.extraBlocks, ((stream, entry) -> {
            putBlockVector3(entry.blockPos());
            putUnsignedVarInt(entry.runtimeID());
            putUnsignedVarInt(entry.updateFlags());
            putUnsignedVarLong(entry.messageEntityID());
            putUnsignedVarInt(entry.messageType().ordinal());
        }));
    }

    public BlockVector3 getPosition() {
        return this.position;
    }

    public List<BlockChangeEntry> getStandardBlocks() {
        return this.standardBlocks;
    }

    public List<BlockChangeEntry> getExtraBlocks() {
        return this.extraBlocks;
    }
}
