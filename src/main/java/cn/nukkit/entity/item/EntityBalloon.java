package cn.nukkit.entity.item;

import cn.nukkit.entity.Entity;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.tag.CompoundTag;

/**
 * Education Edition 的气球，会缓慢上浮。
 * <p>
 * The Education Edition balloon, which slowly floats upward.
 */
public class EntityBalloon extends Entity {

    public static final int NETWORK_ID = 107;

    public EntityBalloon(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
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
        return 0.8f;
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
    public boolean onUpdate(int currentTick) {
        if (this.closed) {
            return false;
        }

        if (!this.isAlive()) {
            if (++this.deadTicks >= 23) {
                this.close();
                return false;
            }
            return true;
        }

        int tickDiff = currentTick - this.lastUpdate;
        this.lastUpdate = currentTick;
        this.entityBaseTick(tickDiff);

        this.motionY = Math.min(this.motionY + 0.005, 0.05);
        this.move(0, this.motionY, 0);
        this.updateMovement();

        if (this.age > 2400) {
            this.close();
        }
        return true;
    }

    @Override
    public String getName() {
        return this.hasCustomName() ? this.getNameTag() : "Balloon";
    }
}
