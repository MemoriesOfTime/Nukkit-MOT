package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.network.protocol.ProtocolInfo;

public class ItemRecordBounce extends ItemRecord implements StringItem {

    public ItemRecordBounce() {
        super(STRING_IDENTIFIED_ITEM, 0, 1);
    }

    @Override
    public String getNamespaceId() {
        return MUSIC_DISC_BOUNCE;
    }

    @Override
    public String getNamespaceId(GameVersion protocolId) {
        return MUSIC_DISC_BOUNCE;
    }

    @Override
    public String getSoundId() {
        return "record.bounce";
    }

    @Override
    public String getDiscName() {
        return "fingerspit - Bounce";
    }

    @Override
    public boolean isSupportedOn(GameVersion protocolId) {
        return protocolId.getProtocol() >= ProtocolInfo.v1_26_30;
    }
}
