package cn.nukkit.entity.item;

import cn.nukkit.entity.Entity;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.tag.CompoundTag;

/**
 * Education Edition 的三脚架相机，仅作为可放置的观察点实体存在。
 * <p>
 * The Education Edition tripod camera, a placeable observation-point entity.
 */
public class EntityTripodCamera extends Entity {

    public static final int NETWORK_ID = 62;

    public EntityTripodCamera(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
        this.setImmobile();
    }

    @Override
    public int getNetworkId() {
        return NETWORK_ID;
    }

    @Override
    public float getWidth() {
        return 0.8f;
    }

    @Override
    public float getHeight() {
        return 1.2f;
    }

    @Override
    protected float getGravity() {
        return 0;
    }

    @Override
    public boolean canBeMovedByCurrents() {
        return false;
    }

    @Override
    public String getName() {
        return "Camera";
    }
}
