package cn.nukkit.entity.mob;

import cn.nukkit.entity.Entity;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.tag.CompoundTag;

/**
 * 远古守卫者施加挖掘疲劳时生成的不可见效果实体。
 * <p>
 * The invisible effect entity spawned while an elder guardian applies mining fatigue.
 */
public class EntityElderGuardianGhost extends Entity {

    public static final int NETWORK_ID = 120;

    public EntityElderGuardianGhost(FullChunk chunk, CompoundTag nbt) {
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
    protected void initEntity() {
        super.initEntity();
        this.setDataFlag(DATA_FLAGS, DATA_FLAG_INVISIBLE, true);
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
        return "Elder Guardian Ghost";
    }
}
