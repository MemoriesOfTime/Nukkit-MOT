package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.network.protocol.ProtocolInfo;

/**
 * 冰球物品，可投掷且最多堆叠 16 个；仅 1.26.70 起的客户端认识该物品。
 * <p>
 * The ice ball item; throwable, stacks to 16 and only known by 1.26.70+ clients.
 */
public class ItemIceBall extends StringItemProjectileBase {

    public ItemIceBall() {
        super("minecraft:ice_ball", "Ice Ball");
    }

    @Override
    public int getMaxStackSize() {
        return 16;
    }

    @Override
    public boolean isSupportedOn(GameVersion protocolId) {
        return protocolId.getProtocol() >= ProtocolInfo.v1_26_70;
    }

    @Override
    public String getProjectileEntityType() {
        return "IceBall";
    }

    @Override
    public float getThrowForce() {
        return 1.5f;
    }

    @Override
    protected int getThrowSoundEvent() {
        return LevelSoundEventPacket.SOUND_ICE_BALL_THROW;
    }
}
