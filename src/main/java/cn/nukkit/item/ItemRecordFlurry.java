package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.network.protocol.ProtocolInfo;

public class ItemRecordFlurry extends ItemRecord implements StringItem {

    public ItemRecordFlurry() {
        super(STRING_IDENTIFIED_ITEM, 0, 1);
    }

    @Override
    public String getNamespaceId() {
        return MUSIC_DISC_FLURRY;
    }

    @Override
    public String getNamespaceId(GameVersion protocolId) {
        return MUSIC_DISC_FLURRY;
    }

    @Override
    public String getSoundId() {
        return "record.flurry";
    }

    @Override
    public String getDiscName() {
        return "Hyper Potions - Flurry";
    }

    @Override
    public boolean isSupportedOn(GameVersion protocolId) {
        return protocolId.getProtocol() >= ProtocolInfo.v1_26_70;
    }
}
