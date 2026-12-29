package cn.nukkit.network.protocol;

import cn.nukkit.math.BlockVector3;
import lombok.ToString;

import java.util.ArrayList;
import java.util.List;

@ToString
public class SubChunkRequestPacket extends DataPacket {

    public static final byte NETWORK_ID = ProtocolInfo.SUB_CHUNK_REQUEST_PACKET;
    private static final int MAX_POSITION_OFFSETS = 8192;

    public int dimension;
    public BlockVector3 subChunkPosition;
    /**
     * Position offsets relative to subChunkPosition, each encoded as 3 signed bytes.
     *
     * @since v486 (1.18.10)
     */
    public List<BlockVector3> positionOffsets = new ArrayList<>();

    @Override
    public boolean isLevelSyncPacket() {
        return true;
    }

    @Override
    public byte pid() {
        return NETWORK_ID;
    }

    @Override
    public void decode() {
        this.dimension = this.getVarInt();
        if (this.protocol >= ProtocolInfo.v1_26_30) {
            int count = this.getUnsignedVarIntCount("sub chunk position offset count");
            if (count > MAX_POSITION_OFFSETS) {
                throw new IllegalArgumentException("Too many sub chunk position offsets: " + count);
            }
            for (int i = 0; i < count; i++) {
                this.positionOffsets.add(new BlockVector3((byte) this.getByte(), (byte) this.getByte(), (byte) this.getByte()));
            }
            this.subChunkPosition = new BlockVector3(this.getLInt(), this.getLInt(), this.getLInt());
        } else {
            this.subChunkPosition = this.getSignedBlockPosition();
            if (this.protocol >= ProtocolInfo.v1_18_10) {
                int count = this.getLInt();
                // The legacy count remains fixed-width; each offset needs three signed bytes.
                long availableOffsets = Math.max(0L,
                        Math.min(this.count, this.getBufferUnsafe().length) - (long) this.offset) / 3;
                // 与 v1_26_30+ 路径同上限：否则旧协议仅受包长约束，可携带百万级 offset
                // / Same cap as the v1_26_30+ path: without it the legacy count is bounded
                // only by packet size, admitting millions of offsets
                if (count < 0 || count > MAX_POSITION_OFFSETS || count > availableOffsets) {
                    throw new IllegalArgumentException("Invalid sub chunk position offset count: " + count);
                }
                for (int i = 0; i < count; i++) {
                    this.positionOffsets.add(new BlockVector3((byte) this.getByte(), (byte) this.getByte(), (byte) this.getByte()));
                }
            }
        }
    }

    @Override
    public void encode() {
        this.encodeUnsupported();
    }
}
