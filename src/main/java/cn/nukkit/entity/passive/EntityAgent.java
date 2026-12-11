package cn.nukkit.entity.passive;

import cn.nukkit.entity.Entity;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.tag.CompoundTag;

/**
 * Education Edition 的编程 Agent，本体无内置 AI，由脚本驱动。
 * <p>
 * The Education Edition coding Agent; it has no built-in AI and is driven by scripts.
 */
public class EntityAgent extends Entity {

    public static final int NETWORK_ID = 56;

    public EntityAgent(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    @Override
    public int getNetworkId() {
        return NETWORK_ID;
    }

    @Override
    public float getWidth() {
        return 0.6f;
    }

    @Override
    public float getHeight() {
        return 1.8f;
    }

    @Override
    protected void initEntity() {
        super.initEntity();
        this.setDataFlag(DATA_FLAGS, DATA_FLAG_CAN_SHOW_NAMETAG, true);
    }

    @Override
    public String getName() {
        return this.hasCustomName() ? this.getNameTag() : "Agent";
    }
}
