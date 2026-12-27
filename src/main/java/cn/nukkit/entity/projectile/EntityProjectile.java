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
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.NukkitMath;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.CollisionHelper;
import lombok.Getter;
import org.apache.commons.math3.util.FastMath;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
@Getter
public abstract class EntityProjectile extends Entity {

    public static final int DATA_SHOOTER_ID = 17;

    public static final int PICKUP_NONE = 0;
    public static final int PICKUP_ANY = 1;
    public static final int PICKUP_CREATIVE = 2;

    public Entity shootingEntity;
    public boolean hadCollision = false;
    private boolean shootVibrationSent = false;
    @Getter(lombok.AccessLevel.NONE)
    private MovingObjectPosition entityCollision;
    @Getter(lombok.AccessLevel.NONE)
    private MovingObjectPosition blockCollision;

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
            if (!this.isCollided) {
                this.updateMotion();
            }

            MovingObjectPosition entityHit = firstEntityContact();
            MovingObjectPosition obstruction = entityHit != null && usesStraightFlight()
                    ? firstBlockContact(motionX, motionY, motionZ) : null;
            if (obstruction != null && distanceSquared(obstruction.hitVector) <= distanceSquared(entityHit.hitVector)) {
                stopAtBlock(obstruction, motionY);
            } else {
                if (entityHit != null) {
                    dispatchEntityCollision(entityHit);
                    hasUpdate = true;
                }
                if (this.closed) {
                    return false;
                }
                this.move(this.motionX, this.motionY, this.motionZ);
            }

            if (this.isCollided && !this.hadCollision) {
                MovingObjectPosition hit = blockCollision != null ? blockCollision
                        : MovingObjectPosition.fromBlock(getFloorX(), getFloorY(), getFloorZ(), -1, this);
                Vector3 contact = new Vector3(hit.blockX, hit.blockY, hit.blockZ);
                ProjectileHitEvent hitEvent = new ProjectileHitEvent(this, hit);
                this.server.getPluginManager().callEvent(hitEvent);
                if (!hitEvent.isCancelled()) {
                    this.hadCollision = true;

                    this.level.getVibrationManager().callVibrationEvent(new VibrationEvent(this.shootingEntity, new Vector3(this.x, this.y, this.z), VibrationType.PROJECTILE_LAND));
                    this.shootVibrationSent = true;

                    this.motionX = this.motionY = this.motionZ = 0;

                    // 冰球等弹射物会在 onHit 中关闭自身。
                    this.onHitGround(contact);
                    this.onHit();

                    return true;
                }
                if (blockCollision != null && !resumeAfterCancelledHit()) {
                    this.close();
                    return false;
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

    private boolean resumeAfterCancelledHit() {
        // 仍朝接触面飞行会重复命中。插件可能已清除碰撞或将弹射物反弹出去。
        BlockFace face = blockCollision.getFaceHit();
        if (isCollided && (face == null || getMotion().dot(face.getUnitVector()) < 0)) {
            return false;
        }
        blockCollision = null;
        isCollided = isCollidedVertically = isCollidedHorizontally = onGround = false;
        return true;
    }

    private MovingObjectPosition firstEntityContact() {
        if (motionX == 0 && motionY == 0 && motionZ == 0) {
            return null;
        }
        Vector3 end = new Vector3(x + motionX, y + motionY, z + motionZ);
        AxisAlignedBB swept = boundingBox.addCoord(motionX, motionY, motionZ).expand(1, 1, 1);
        double nearest = Double.POSITIVE_INFINITY;
        MovingObjectPosition hit = null;
        for (Entity entity : getLevel().getCollidingEntities(swept, this)) {
            if ((entity == shootingEntity && age < 5) || (entity instanceof Player player && player.getGamemode() == Player.SPECTATOR)) {
                continue;
            }
            MovingObjectPosition intercept = entity.boundingBox.grow(0.3, 0.3, 0.3).calculateIntercept(this, end);
            if (intercept == null) {
                continue;
            }
            double distance = distanceSquared(intercept.hitVector);
            if (distance < nearest) {
                nearest = distance;
                hit = MovingObjectPosition.fromEntity(entity);
                hit.hitVector = intercept.hitVector;
            }
        }
        return hit;
    }

    private boolean usesStraightFlight() {
        // 末影之眼接触障碍后仍需沿未受阻的方向飞向要塞。
        return !(this instanceof EntityEnderEye) && !noClip && !keepMovement;
    }

    @Override
    public boolean move(double dx, double dy, double dz) {
        blockCollision = null;
        if (!usesStraightFlight() || (dx == 0 && dy == 0 && dz == 0)) {
            return super.move(dx, dy, dz);
        }
        // 通用移动按轴截断，斜射时可能滑到相邻方块或穿过拐角。弹射物沿直线停在首次接触处。
        MovingObjectPosition hit = firstBlockContact(dx, dy, dz);
        if (hit != null) {
            return stopAtBlock(hit, dy);
        }
        isCollided = isCollidedVertically = isCollidedHorizontally = onGround = false;
        return setPosition(new Vector3(x + dx, y + dy, z + dz));
    }

    private boolean stopAtBlock(MovingObjectPosition hit, double dy) {
        blockCollision = hit;
        isCollided = true;
        isCollidedVertically = hit.sideHit == 0 || hit.sideHit == 1;
        isCollidedHorizontally = !isCollidedVertically;
        onGround = isCollidedVertically && dy < 0;
        return setPosition(hit.hitVector);
    }

    private MovingObjectPosition firstBlockContact(double dx, double dy, double dz) {
        AxisAlignedBB swept = boundingBox.addCoord(dx, dy, dz);
        List<Block> blocks = CollisionHelper.getCollisionBlocks(level, swept, this, false);
        if (blocks.isEmpty()) {
            return null;
        }
        Vector3 motion = new Vector3(dx, dy, dz);
        MovingObjectPosition nearest = null;
        List<AxisAlignedBB> parts = new ArrayList<>();
        for (Block block : blocks) {
            if (block.canPassThrough() || (block.getId() == Block.BARRIER && canPassThroughBarrier())) {
                continue;
            }
            parts.clear();
            block.addCollisionBoxesToList(swept, parts);
            for (AxisAlignedBB part : parts) {
                MovingObjectPosition hit = blockContact(block, part, motion);
                if (hit != null && (nearest == null || distanceSquared(hit.hitVector) < distanceSquared(nearest.hitVector))) {
                    nearest = hit;
                }
            }
        }
        return nearest;
    }

    // 擦边和抛物线顶点的单轴位移可能很小，通用射线检测会将它当作零。取三轴重叠时间的交集。
    private MovingObjectPosition blockContact(Block block, AxisAlignedBB part, Vector3 motion) {
        double minX = part.getMinX() - boundingBox.getMaxX();
        double maxX = part.getMaxX() - boundingBox.getMinX();
        double minY = part.getMinY() - boundingBox.getMaxY();
        double maxY = part.getMaxY() - boundingBox.getMinY();
        double minZ = part.getMinZ() - boundingBox.getMaxZ();
        double maxZ = part.getMaxZ() - boundingBox.getMinZ();
        double tx = entryTime(minX, maxX, motion.x);
        double ty = entryTime(minY, maxY, motion.y);
        double tz = entryTime(minZ, maxZ, motion.z);
        double enter = Math.max(tx, Math.max(ty, tz));
        if (enter < 0 || enter > 1 || enter > exitTime(minX, maxX, motion.x)
                || enter > exitTime(minY, maxY, motion.y) || enter > exitTime(minZ, maxZ, motion.z)) {
            return null;
        }
        BlockFace face;
        if (enter == tx) {
            face = motion.x > 0 ? BlockFace.WEST : BlockFace.EAST;
        } else if (enter == ty) {
            face = motion.y > 0 ? BlockFace.DOWN : BlockFace.UP;
        } else {
            face = motion.z > 0 ? BlockFace.NORTH : BlockFace.SOUTH;
        }
        Vector3 hit = new Vector3(x + motion.x * enter, y + motion.y * enter, z + motion.z * enter);
        return MovingObjectPosition.fromBlock(block.getFloorX(), block.getFloorY(), block.getFloorZ(), face, hit);
    }

    private static double entryTime(double min, double max, double speed) {
        if (speed == 0) {
            return min < 0 && max > 0 ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        }
        return (speed > 0 ? min : max) / speed;
    }

    private static double exitTime(double min, double max, double speed) {
        return speed == 0 ? Double.POSITIVE_INFINITY : (speed > 0 ? max : min) / speed;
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
