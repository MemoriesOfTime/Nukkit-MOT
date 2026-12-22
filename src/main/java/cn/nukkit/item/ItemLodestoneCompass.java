package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.ProtocolInfo;

public class ItemLodestoneCompass extends Item {

    public ItemLodestoneCompass() {
        this(0, 1);
    }

    public ItemLodestoneCompass(Integer meta) {
        this(meta, 1);
    }

    public ItemLodestoneCompass(Integer meta, int count) {
        super(LODESTONE_COMPASS, meta, count, "Lodestone Compass");
    }

    public int getTrackingHandle() {
        CompoundTag tag = this.getNamedTag();
        return tag == null ? 0 : tag.getInt("trackingHandle");
    }

    public void setTrackingHandle(int handle) {
        CompoundTag tag = this.getOrCreateNamedTag();
        if (handle > 0) {
            tag.putInt("trackingHandle", handle);
        } else {
            tag.remove("trackingHandle");
        }
        this.setNamedTag(tag);
    }

    @Override
    public int getMaxStackSize() {
        return 1;
    }

    @Override
    public boolean isSupportedOn(GameVersion protocolId) {
        return protocolId.getProtocol() >= ProtocolInfo.v1_16_0;
    }
}
