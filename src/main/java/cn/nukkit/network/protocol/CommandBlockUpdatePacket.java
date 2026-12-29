package cn.nukkit.network.protocol;

import cn.nukkit.math.BlockVector3;
import lombok.ToString;

@ToString
public class CommandBlockUpdatePacket extends DataPacket {

    public static final byte NETWORK_ID = ProtocolInfo.COMMAND_BLOCK_UPDATE_PACKET;

    public boolean isBlock;
    public int x;
    public int y;
    public int z;
    public int commandBlockMode;
    public boolean isRedstoneMode;
    public boolean isConditional;
    public long minecartEid;
    public String command = "";
    public String lastOutput = "";
    public String name = "";
    /**
     * @since v776 1.21.60
     */
    public String filteredName = "";
    public boolean shouldTrackOutput;
    public int tickDelay;
    public boolean executingOnFirstTick;
    /**
     * @since v2259 1.26.70
     */
    public boolean lastOutputIsRawMessage;

    @Override
    public byte pid() {
        return NETWORK_ID;
    }

    @Override
    public void decode() {
        this.isBlock = this.getBoolean();
        if (this.isBlock) {
            BlockVector3 v = this.getBlockVector3();
            this.x = v.x;
            this.y = v.y;
            this.z = v.z;
            this.commandBlockMode = (int) this.getUnsignedVarInt();
            this.isRedstoneMode = this.getBoolean();
            this.isConditional = this.getBoolean();
        } else {
            this.minecartEid = this.getEntityRuntimeId();
        }
        this.command = this.getString();
        this.lastOutput = this.getString();
        this.name = this.getString();
        if (this.protocol >= ProtocolInfo.v1_21_60) {
            this.filteredName = this.getString();
        }
        this.shouldTrackOutput = this.getBoolean();
        if (this.protocol >= ProtocolInfo.v1_12_0) {
            this.tickDelay = this.getLInt();
            this.executingOnFirstTick = this.getBoolean();
            if (this.protocol >= ProtocolInfo.v1_26_70) {
                this.lastOutputIsRawMessage = this.getBoolean();
            }
        }
    }

    @Override
    public void encode() {
        this.reset();
        this.putBoolean(this.isBlock);
        if (this.isBlock) {
            this.putBlockVector3(this.x, this.y, this.z);
            this.putUnsignedVarInt(this.commandBlockMode);
            this.putBoolean(this.isRedstoneMode);
            this.putBoolean(this.isConditional);
        } else {
            this.putEntityRuntimeId(this.minecartEid);
        }
        this.putString(this.command);
        this.putString(this.lastOutput);
        this.putString(this.name);
        if (this.protocol >= ProtocolInfo.v1_21_60) {
            this.putString(this.filteredName);
        }
        this.putBoolean(this.shouldTrackOutput);
        if (this.protocol >= ProtocolInfo.v1_12_0) {
            this.putLInt(this.tickDelay);
            this.putBoolean(this.executingOnFirstTick);
            if (this.protocol >= ProtocolInfo.v1_26_70) {
                this.putBoolean(this.lastOutputIsRawMessage);
            }
        }
    }

    @Override
    public boolean isLevelSyncPacket() {
        return true;
    }
}
