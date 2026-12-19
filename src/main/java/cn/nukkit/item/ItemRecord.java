package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.network.protocol.ProtocolInfo;

/**
 * @author CreeperFace
 */
public abstract class ItemRecord extends Item {

    public ItemRecord(int id, Integer meta, int count) {
        super(id, meta, count, "Music Disc");
    }

    @Override
    public boolean isSupportedOn(GameVersion protocolId) {
        return protocolId.getProtocol() >= ProtocolInfo.v1_2_0;
    }

    @Override
    public int getMaxStackSize() {
        return 1;
    }

    public abstract String getSoundId();

    public String getDiscName() {
        return "Unknown";
    }
}
