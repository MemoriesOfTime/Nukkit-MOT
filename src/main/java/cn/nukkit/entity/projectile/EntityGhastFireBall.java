package cn.nukkit.entity.projectile;

import cn.nukkit.Player;
import cn.nukkit.entity.BaseEntity;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityExplosive;
import cn.nukkit.event.entity.*;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.MovingObjectPosition;
import cn.nukkit.level.WeakExplosion;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;

public class EntityGhastFireBall extends EntityProjectile implements EntityExplosive {

    public static final int NETWORK_ID = 85;

    private boolean canExplode;
    private boolean resolvingImpact;
    private boolean impactAccepted;

    public Player directionChanged;

    @Override
    public int getNetworkId() {
        return NETWORK_ID;
    }

    @Override
    public float getWidth() {
        return 0.31f;
    }

    @Override
    public float getHeight() {
        return 0.31f;
    }

    @Override
    public float getGravity() {
        return 0.001f;
    }

    @Override
    public float getDrag() {
        return 0.01f;
    }

    @Override
    public double getBaseDamage() {
        return 6;
    }

    public EntityGhastFireBall(FullChunk chunk, CompoundTag nbt) {
        this(chunk, nbt, null);
    }

    public EntityGhastFireBall(FullChunk chunk, CompoundTag nbt, Entity shootingEntity) {
        this(chunk, nbt, shootingEntity, false);
    }

    public EntityGhastFireBall(FullChunk chunk, CompoundTag nbt, Entity shootingEntity, boolean critical) {
        super(chunk, nbt, shootingEntity);
    }

    public void setExplode(boolean bool) {
        this.canExplode = bool;
    }

    @Override
    public boolean onUpdate(int currentTick) {
        if (this.closed || this.resolvingImpact) {
            return false;
        }

        if (this.age > 1200 || this.impactAccepted || this.isCollided || this.hadCollision) {
            if ((this.impactAccepted || this.isCollided) && this.canExplode) {
                this.explode();
            } else {
                this.close();
            }
            return false;
        }

        super.onUpdate(currentTick);
        return !this.closed;
    }

    @Override
    public boolean move(double dx, double dy, double dz) {
        // EntityProjectile still calls move after dispatching an entity hit.
        return !this.impactAccepted && super.move(dx, dy, dz);
    }

    @Override
    public void onCollideWithEntity(Entity entity) {
        if (this.closed || this.impactAccepted || this.isCollided || this.hadCollision || this.resolvingImpact) {
            return;
        }
        this.resolvingImpact = true;
        try {
            ProjectileHitEvent hitEvent = new ProjectileHitEvent(this, MovingObjectPosition.fromEntity(entity));
            this.server.getPluginManager().callEvent(hitEvent);
            if (hitEvent.isCancelled() || this.closed || this.impactAccepted || this.isCollided || this.hadCollision) {
                return;
            }

            // Seal this physical source before damage/combustion listeners can reenter it.
            this.impactAccepted = true;
            this.isCollided = true;
            this.hadCollision = true;
            EntityDamageByEntityEvent ev = this.createProjectileDamageEvent(entity, this.getResultDamage());
            Vector3 impact = ev.getHitPosition();
            if (impact != null) {
                this.setPosition(impact);
            }
            this.motionX = this.motionY = this.motionZ = 0;

            // BaseEntity 在无敌帧内拒绝伤害时也可能返回 true。
            if (!entity.attack(ev) || ev.isCancelled()
                    || entity instanceof BaseEntity && entity.getLastDamageCause() != ev) {
                return;
            }
            EntityCombustByEntityEvent combustEvent = new EntityCombustByEntityEvent(this, entity, 5);
            this.server.getPluginManager().callEvent(combustEvent);
            if (!combustEvent.isCancelled()) {
                entity.setOnFire(combustEvent.getDuration());
            }
        } finally {
            this.resolvingImpact = false;
        }
    }

    @Override
    public boolean attack(EntityDamageEvent source) {
        if (this.closed || this.resolvingImpact || this.impactAccepted) {
            return false;
        }
        if (this.directionChanged == null && source instanceof EntityDamageByEntityEvent) {
            if (((EntityDamageByEntityEvent) source).getDamager() instanceof Player player) {
                this.directionChanged = player;
                this.setMotion(((EntityDamageByEntityEvent) source).getDamager().getLocation().getDirectionVector());
            }
        }

        return true;
    }

    @Override
    public void explode() {
        if (this.closed) {
            return;
        }
        this.close();

        if (this.level.getGameRules().getBoolean(GameRule.TNT_EXPLODES)) {
            EntityExplosionPrimeEvent ev = new EntityExplosionPrimeEvent(this, 1.2);
            this.server.getPluginManager().callEvent(ev);
            if (!ev.isCancelled()) {
                Entity source = this.shootingEntity != null ? this.shootingEntity : this;
                WeakExplosion explosion = new WeakExplosion(this, (float) ev.getForce(), source);
                if (ev.isBlockBreaking() && this.level.getGameRules().getBoolean(GameRule.MOB_GRIEFING)) {
                    explosion.explodeA();
                }
                explosion.explodeB();
            }
        }
    }
}
