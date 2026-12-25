package cn.nukkit.entity.projectile;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityLiving;
import cn.nukkit.entity.item.EntityBoat;
import cn.nukkit.entity.item.EntityEndCrystal;
import cn.nukkit.entity.item.EntityMinecartAbstract;
import cn.nukkit.entity.mob.EntityBlaze;
import cn.nukkit.entity.mob.EntityEnderDragon;
import cn.nukkit.event.entity.*;
import cn.nukkit.event.entity.EntityDamageEvent.DamageCause;
import cn.nukkit.level.MovingObjectPosition;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.vibration.VibrationEvent;
import cn.nukkit.level.vibration.VibrationType;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.NukkitMath;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import lombok.Getter;
import org.apache.commons.math3.util.FastMath;

import java.util.concurrent.ThreadLocalRandom;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
@Getter
public abstract class EntityProjectile extends Entity {

    private static final Entity[] NO_COLLISION_CANDIDATES = new Entity[0];

    public static final int DATA_SHOOTER_ID = 17;

    public static final int PICKUP_NONE = 0;
    public static final int PICKUP_ANY = 1;
    public static final int PICKUP_CREATIVE = 2;

    public Entity shootingEntity;
    public boolean hadCollision = false;
    private boolean shootVibrationSent = false;
    @Getter(lombok.AccessLevel.NONE)
    private MovingObjectPosition entityCollision;

    protected Vector3 getEntityImpactPosition(Entity entity) {
        return this.entityCollision != null && this.entityCollision.entityHit == entity
                ? this.entityCollision.hitVector : null;
    }

    final void dispatchEntityCollision(MovingObjectPosition collision) {
        MovingObjectPosition previous = this.entityCollision;
        this.entityCollision = collision;
        try {
            this.onCollideWithEntity(collision.entityHit);
        } finally {
            this.entityCollision = previous;
        }
    }

    public int piercing;

    @Getter
    protected int collidedTick;

    public EntityProjectile(FullChunk chunk, CompoundTag nbt) {
        this(chunk, nbt, null);
    }

    public EntityProjectile(FullChunk chunk, CompoundTag nbt, Entity shootingEntity) {
        super(chunk, nbt);
        this.shootingEntity = shootingEntity;
        /*if (shootingEntity != null) {
            this.setDataProperty(new LongEntityData(DATA_SHOOTER_ID, shootingEntity.getId()));
        }*/
    }

    protected double getDamage() {
        return namedTag.contains("damage") ? namedTag.getDouble("damage") : getBaseDamage();
    }

    protected double getBaseDamage() {
        return 0;
    }

    public int getResultDamage() {
        return NukkitMath.ceilDouble(Math.sqrt(this.motionX * this.motionX + this.motionY * this.motionY + this.motionZ * this.motionZ) * getDamage());
    }

    @Override
    public boolean attack(EntityDamageEvent source) {
        return source.getCause() == DamageCause.VOID && super.attack(source);
    }

    final EntityDamageByEntityEvent createProjectileDamageEvent(Entity entity, float damage) {
        EntityDamageByEntityEvent event = this.shootingEntity == null
                ? new EntityDamageByEntityEvent(this, entity, DamageCause.PROJECTILE, damage)
                : new EntityDamageByChildEntityEvent(this.shootingEntity, this, entity, DamageCause.PROJECTILE, damage);
        event.setHitPosition(this.getEntityImpactPosition(entity));
        return event;
    }

    public void onCollideWithEntity(Entity entity) {
        ProjectileHitEvent hitEvent = new ProjectileHitEvent(this, MovingObjectPosition.fromEntity(entity));
        this.server.getPluginManager().callEvent(hitEvent);
        if (hitEvent.isCancelled()) {
            return;
        }

        float damage = this instanceof EntitySnowball && entity instanceof EntityBlaze ? 3 : this.getResultDamage();

        if (entity.attack(this.createProjectileDamageEvent(entity, damage))) {
            this.hadCollision = true;

            this.onHit();

            if (this.fireTicks > 0) {
                EntityCombustByEntityEvent event = new EntityCombustByEntityEvent(this, entity, 5);
                this.server.getPluginManager().callEvent(event);
                if (!event.isCancelled()) {
                    entity.setOnFire(event.getDuration());
                }
            }
        } else if (this instanceof EntityArrow && entity instanceof EntityEnderDragon dragon && dragon.getPhase().isSitting()) {
            this.setMotion(this.getMotion().multiply(-0.1));
            return;
        }

        this.close();
    }

    @Override
    protected void initEntity() {
        this.setMaxHealth(1);
        super.initEntity();
        this.setHealth(1);
        if (this.namedTag.contains("Age")) {
            this.age = this.namedTag.getShort("Age");
        }

        this.updateRotation();
    }

    @Override
    public boolean canCollideWith(Entity entity) {
        return (entity instanceof EntityLiving || entity instanceof EntityEndCrystal || entity instanceof EntityMinecartAbstract || entity instanceof EntityBoat) && !this.onGround;
    }

    @Override
    public void saveNBT() {
        super.saveNBT();
        this.namedTag.putShort("Age", this.age);
    }

    @Override
    public boolean onUpdate(int currentTick) {
        if (this.closed) {
            return false;
        }

        int tickDiff = currentTick - this.lastUpdate;
        if (tickDiff <= 0 && !this.justCreated) {
            return true;
        }
        this.lastUpdate = currentTick;

        boolean hasUpdate = this.entityBaseTick(tickDiff);

        if (this.isAlive()) {
            MovingObjectPosition movingObjectPosition = null;

            if (!this.isCollided) {
                this.updateMotion();
            }

            Vector3 moveVector = new Vector3(this.x + this.motionX, this.y + this.motionY, this.z + this.motionZ);

            // calculateIntercept cannot hit anything on a zero-length segment. Keep ticking
            // physics and block contacts, but do not visit every entity in nearby chunks.
            Entity[] list = this.motionX == 0 && this.motionY == 0 && this.motionZ == 0
                    ? NO_COLLISION_CANDIDATES
                    : this.getLevel().getCollidingEntities(this.boundingBox.addCoord(this.motionX, this.motionY, this.motionZ).expand(1, 1, 1), this);

            double nearDistance = Integer.MAX_VALUE;
            Entity nearEntity = null;
            Vector3 nearHitVector = null;

            if (list.length >= 8 && cn.nukkit.utils.nativeaccel.NukkitNative.isSimEnabled()) {
                double[] boxes = new double[list.length * 6];
                Entity[] filtered = new Entity[list.length];
                int candCount = 0;
                for (Entity entity : list) {
                    if ((entity == this.shootingEntity && this.age < 5)
                            || (entity instanceof Player player && player.getGamemode() == Player.SPECTATOR)) {
                        continue;
                    }
                    AxisAlignedBB bb = entity.boundingBox;
                    int b = candCount * 6;
                    boxes[b] = bb.getMinX() - 0.3;
                    boxes[b + 1] = bb.getMinY() - 0.3;
                    boxes[b + 2] = bb.getMinZ() - 0.3;
                    boxes[b + 3] = bb.getMaxX() + 0.3;
                    boxes[b + 4] = bb.getMaxY() + 0.3;
                    boxes[b + 5] = bb.getMaxZ() + 0.3;
                    filtered[candCount++] = entity;
                }
                int[] hitIdx = new int[candCount];
                int hitCount = candCount > 0 ? cn.nukkit.utils.CollisionHelper.raycastAabbBatch(
                        this.x, this.y, this.z,
                        this.motionX, this.motionY, this.motionZ,
                        1.0, 1.0e-9, boxes, candCount, false, hitIdx, candCount) : 0;
                if (hitCount >= 0) {
                    for (int h = 0; h < hitCount; h++) {
                        Entity entity = filtered[hitIdx[h]];
                        MovingObjectPosition ob = entity.boundingBox.grow(0.3, 0.3, 0.3).calculateIntercept(this, moveVector);
                        if (ob == null) {
                            continue;
                        }
                        double distance = this.distanceSquared(ob.hitVector);
                        if (distance < nearDistance) {
                            nearDistance = distance;
                            nearEntity = entity;
                            nearHitVector = ob.hitVector;
                        }
                    }
                    list = NO_COLLISION_CANDIDATES;
                }
            }

            for (Entity entity : list) {
                if (/*!entity.canCollideWith(this) || */(entity == this.shootingEntity && this.age < 5) || (entity instanceof Player player && player.getGamemode() == Player.SPECTATOR)) {
                    continue;
                }

                AxisAlignedBB axisalignedbb = entity.boundingBox.grow(0.3, 0.3, 0.3);
                MovingObjectPosition ob = axisalignedbb.calculateIntercept(this, moveVector);

                if (ob == null) {
                    continue;
                }

                double distance = this.distanceSquared(ob.hitVector);

                if (distance < nearDistance) {
                    nearDistance = distance;
                    nearEntity = entity;
                    nearHitVector = ob.hitVector;
                }
            }

            if (nearEntity != null) {
                movingObjectPosition = MovingObjectPosition.fromEntity(nearEntity);
                movingObjectPosition.hitVector = nearHitVector;
            }

            if (movingObjectPosition != null && movingObjectPosition.entityHit != null) {
                this.dispatchEntityCollision(movingObjectPosition);
                hasUpdate = true;
                if (this.closed) {
                    return false;
                }
            }

            this.move(this.motionX, this.motionY, this.motionZ);

            if (this.isCollided && !this.hadCollision) { //collide with block
                ProjectileHitEvent hitEvent = new ProjectileHitEvent(this, MovingObjectPosition.fromBlock(this.getFloorX(), this.getFloorY(), this.getFloorZ(), -1, this));
                this.server.getPluginManager().callEvent(hitEvent);
                if (!hitEvent.isCancelled()) {
                    this.hadCollision = true;

                    this.level.getVibrationManager().callVibrationEvent(new VibrationEvent(this.shootingEntity, new Vector3(this.x, this.y, this.z), VibrationType.PROJECTILE_LAND));
                    this.shootVibrationSent = true;

                    this.motionX = 0;
                    this.motionY = 0;
                    this.motionZ = 0;

                    this.onHit();
                    this.onHitGround(moveVector);

                    return true;
                }
            } else if (!this.isCollided && this.hadCollision) {
                this.hadCollision = false;
            } else if (!this.isCollided && !this.hadCollision && this.shootingEntity != null && !this.shootVibrationSent) {
                this.shootVibrationSent = true;
                Entity shooter = this.shootingEntity;
                Vector3 origin = shooter != null
                        ? new Vector3(shooter.x, shooter.y + shooter.getEyeHeight(), shooter.z)
                        : new Vector3(this.x, this.y, this.z);
                this.level.getVibrationManager().callVibrationEvent(new VibrationEvent(shooter, origin, VibrationType.PROJECTILE_SHOOT));
            }

            if (!this.hadCollision || Math.abs(this.motionX) > 0.00001 || Math.abs(this.motionY) > 0.00001 || Math.abs(this.motionZ) > 0.00001) {
                updateRotation();
                hasUpdate = true;
            }

            this.updateMovement();
        }

        return hasUpdate;
    }

    protected void updateMotion() {
        if (this.isInsideOfWater()) {
            this.motionY -= this.getGravity() - (this.getGravity() / 2);
        } else {
            this.motionY -= this.getGravity();
        }
        this.motionX *= 1 - this.getDrag();
        this.motionZ *= 1 - this.getDrag();
    }

    public void updateRotation() {
        double f = Math.sqrt((this.motionX * this.motionX) + (this.motionZ * this.motionZ));
        this.yaw = FastMath.atan2(this.motionX, this.motionZ) * 180 / Math.PI;
        this.pitch = FastMath.atan2(this.motionY, f) * 180 / Math.PI;
    }

    public void inaccurate(float modifier) {
        ThreadLocalRandom rand = ThreadLocalRandom.current();

        this.motionX += rand.nextGaussian() * 0.007499999832361937 * modifier;
        this.motionY += rand.nextGaussian() * 0.007499999832361937 * modifier;
        this.motionZ += rand.nextGaussian() * 0.007499999832361937 * modifier;
    }

    protected void onHit() {

    }

    protected void onHitGround(Vector3 vector3) {
        this.collidedTick = this.level.getServer().getTick();
        Block block = this.level.getBlock(this.chunk, vector3.getFloorX(), vector3.getFloorY(), vector3.getFloorZ(), 0, false);
        if (block.hasEntityCollision()) {
            block.onEntityCollide(this);
        }
    }
}
