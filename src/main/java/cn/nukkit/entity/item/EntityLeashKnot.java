package cn.nukkit.entity.item;

import cn.nukkit.entity.Entity;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.tag.CompoundTag;

/**
 * 拴绳结，玩家用拴绳把生物系在栅栏上时生成的不可见实体。
 * <p>
 * A leash knot, the invisible entity created when a player ties a mob to a fence.
 */
public class EntityLeashKnot extends Entity {

    public static final int NETWORK_ID = 88;

    public EntityLeashKnot(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
        this.setImmobile();
    }

    @Override
    public int getNetworkId() {
        return NETWORK_ID;
    }

    @Override
    public float getWidth() {
        return 0.5f;
    }

    @Override
    public float getHeight() {
        return 0.5f;
    }

    @Override
    protected float getGravity() {
        return 0;
    }

    @Override
    public boolean canCollide() {
        return false;
    }

    @Override
    public boolean canBeMovedByCurrents() {
        return false;
    }

    @Override
    public boolean doesTriggerPressurePlate() {
        return false;
    }

    @Override
    public String getName() {
        return "Leash Knot";
    }
}
