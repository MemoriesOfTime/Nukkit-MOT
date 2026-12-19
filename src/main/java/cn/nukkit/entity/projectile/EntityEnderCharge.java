package cn.nukkit.entity.projectile;

import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityLiving;
import cn.nukkit.entity.item.EntityAreaEffectCloud;
import cn.nukkit.event.entity.ProjectileHitEvent;
import cn.nukkit.level.MovingObjectPosition;
import cn.nukkit.level.Position;
import cn.nukkit.level.Sound;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.particle.GenericParticle;
import cn.nukkit.level.particle.Particle;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;

public class EntityEnderCharge extends EntityProjectile {

    public static final int NETWORK_ID = 79;

    public EntityEnderCharge(FullChunk chunk, CompoundTag nbt) {
        this(chunk, nbt, null);
    }

    public EntityEnderCharge(FullChunk chunk, CompoundTag nbt, Entity shootingEntity) {
        super(chunk, nbt, shootingEntity);
    }

    @Override
    public int getNetworkId() {
        return NETWORK_ID;
    }

    @Override
    public float getWidth() {
        return 0.31f;
    }

    @Override
    public float getLength() {
        return 0.31f;
    }

    @Override
    public float getHeight() {
        return 0.31f;
    }

    @Override
    public float getGravity() {
        return 0;
    }

    @Override
    public float getDrag() {
        return 0;
    }

    @Override
    protected double getBaseDamage() {
        return 0;
    }

    @Override
    public boolean canCollideWith(Entity entity) {
        return entity != this.shootingEntity && super.canCollideWith(entity);
    }

    @Override
    public void onCollideWithEntity(Entity entity) {
        if (this.closed || entity == this.shootingEntity) {
            return;
        }
        ProjectileHitEvent event = new ProjectileHitEvent(this, MovingObjectPosition.fromEntity(entity));
        this.server.getPluginManager().callEvent(event);
        if (!event.isCancelled()) {
            Vector3 hit = this.getEntityImpactPosition(entity);
            this.splash(hit == null ? this : hit);
        }
    }

    @Override
    protected void onHitGround(Vector3 position) {
        this.splash(this);
    }

    private void splash(Vector3 impact) {
        if (this.closed) {
            return;
        }
        Vector3 center = impact;
        double nearest = 16;
        for (Entity entity : this.level.getNearbyEntities(this.boundingBox.grow(5, 5, 5), this)) {
            if (entity instanceof EntityLiving && entity != this.shootingEntity && entity.isAlive()) {
                double distance = impact.distanceSquared(entity);
                if (distance < nearest) {
                    nearest = distance;
                    center = entity;
                }
            }
        }
        if (EntityAreaEffectCloud.spawnDragonBreath(Position.fromObject(center, this.level), this.shootingEntity, true) != null) {
            this.level.addSound(impact, Sound.RANDOM_EXPLODE);
            this.level.addParticle(new GenericParticle(impact, Particle.TYPE_DRAGONS_BREATH));
        }
        this.close();
    }

    @Override
    public boolean onUpdate(int currentTick) {
        if (this.closed) {
            return false;
        }

        if (this.age > 1200 || this.isCollided || this.hadCollision) {
            this.close();
            return false;
        }

        super.onUpdate(currentTick);
        return !this.closed;
    }
}
