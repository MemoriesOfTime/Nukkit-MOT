package cn.nukkit.entity.projectile;

import cn.nukkit.entity.Entity;
import cn.nukkit.item.ItemIceBall;
import cn.nukkit.level.Sound;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.particle.ItemBreakParticle;
import cn.nukkit.nbt.tag.CompoundTag;

import java.util.concurrent.ThreadLocalRandom;

/**
 * 冰球，霜冻生物与玩家投掷的球形投射物，命中后碎裂并造成速度相关伤害。
 * <p>
 * The ice ball thrown by frostbites and players; it shatters on impact for speed-scaled damage.
 * <p>
 * Adapted from Minecraft JE (net.minecraft.world.entity.projectile.throwableitemprojectile.IceBall).
 */
public class EntityIceBall extends EntityProjectile {

    public static final int NETWORK_ID = 156;

    public EntityIceBall(FullChunk chunk, CompoundTag nbt) {
        this(chunk, nbt, null);
    }

    public EntityIceBall(FullChunk chunk, CompoundTag nbt, Entity shootingEntity) {
        super(chunk, nbt, shootingEntity);
    }

    @Override
    public int getNetworkId() {
        return NETWORK_ID;
    }

    @Override
    public float getWidth() {
        return 0.25f;
    }

    @Override
    public float getLength() {
        return 0.25f;
    }

    @Override
    public float getHeight() {
        return 0.25f;
    }

    @Override
    protected float getGravity() {
        return 0.03f;
    }

    @Override
    protected float getDrag() {
        return 0.01f;
    }

    /**
     * 原版伤害 ceil(|v| * 1.3F)，速度取命中当 tick。
     * <p>
     * Vanilla damage is ceil(|v| * 1.3F) on the impact tick.
     */
    @Override
    protected double getBaseDamage() {
        return 1.3;
    }

    @Override
    protected void onHit() {
        this.level.addParticle(new ItemBreakParticle(this, new ItemIceBall()), null, 8);
        this.level.addSound(this, Sound.ENTITY_ICE_BALL_BREAK, 0.5f,
                0.4f / (ThreadLocalRandom.current().nextFloat() * 0.4f + 0.8f));
        this.close();
    }
}
