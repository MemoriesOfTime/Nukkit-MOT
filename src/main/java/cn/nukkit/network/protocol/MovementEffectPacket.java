package cn.nukkit.network.protocol;

import cn.nukkit.network.protocol.types.MovementEffectType;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * @since v748
 */
@ToString
@NoArgsConstructor
@AllArgsConstructor
public class MovementEffectPacket extends DataPacket {

    public static final int NETWORK_ID = ProtocolInfo.MOVEMENT_EFFECT_PACKET;

    public long targetRuntimeID;
    public MovementEffectType effectType;
    public int effectDuration;
    public long tick;

    @Override
    public int packetId() {
        return NETWORK_ID;
    }

    @Override
    public byte pid() {
        throw new UnsupportedOperationException("Not supported.");
    }

    @Override
    public void decode() {
        this.decodeUnsupported();
    }

    @Override
    public void encode() {
        this.reset();
        this.putUnsignedVarLong(this.targetRuntimeID);
        if (this.protocol >= ProtocolInfo.v1_21_130) {
            this.putVarInt(this.effectType.getId());
            this.putVarInt(this.effectDuration);
        } else {
            this.putUnsignedVarInt(this.effectType.getId());
            this.putUnsignedVarInt(this.effectDuration);
        }
        this.putUnsignedVarLong(this.tick);
    }

}
