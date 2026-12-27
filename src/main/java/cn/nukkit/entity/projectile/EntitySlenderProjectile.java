package cn.nukkit.entity.projectile;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.entity.Entity;
import cn.nukkit.event.entity.ProjectileHitEvent;
import cn.nukkit.level.Level;
import cn.nukkit.level.MovingObjectPosition;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.leveldb.LevelDBProvider;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BVector3;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.CollisionHelper;
import cn.nukkit.utils.nativeaccel.NativeWorldMirror;
import cn.nukkit.utils.nativeaccel.NukkitNative;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * @author PowerNukkitX Project Team
 * <a href="https://github.com/PowerNukkitX/PowerNukkitX/blob/master/src/main/java/cn/nukkit/entity/projectile/SlenderProjectile.java">powernukkitx original file</a>
 * <p>
 * 这个抽象类代表较为细长的投射物实体(例如弓箭,三叉戟),它通过重写{@link Entity#move}方法实现这些实体较为准确的碰撞箱计算。
 * <p>
 * This abstract class represents slender projectile entities (e.g.arrow, trident), and it realized a more accurate collision box calculation for these entities by overriding the {@link Entity#move} method.
 */
public abstract class EntitySlenderProjectile extends EntityProjectile {

    private static final int SPLIT_NUMBER = 10;
    private MovingObjectPosition lastHitBlock;

    public EntitySlenderProjectile(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    public EntitySlenderProjectile(FullChunk chunk, CompoundTag nbt, Entity shootingEntity) {
        super(chunk, nbt, shootingEntity);
    }

    @Override
    public float getWidth() {
        return 0.1f;
    }

    @Override
    public float getHeight() {
        return 0.1f;
    }

    /*
     * 经过测试这个算法在大多数情况下效果不错。
     */
    @Override
    public boolean move(double dx, double dy, double dz) {
        if (dx == 0 && dz == 0 && dy == 0) {
            return true;
        }

        this.ySize *= 0.4;

        double movX = dx;
        double movY = dy;
        double movZ = dz;

        final EntitySlenderProjectile projectile = this;
        final Entity shootEntity = shootingEntity;
        final int ticks = ticksLived;

        AxisAlignedBB currentAABB = this.boundingBox.clone();
        var dirVector = new Vector3(dx, dy, dz).multiply(1 / (double) SPLIT_NUMBER);

        int firstBlockSubstep = resolveNativeFirstBlockSubstep(
                currentAABB.getMinX(), currentAABB.getMinY(), currentAABB.getMinZ(),
                currentAABB.getMaxX(), currentAABB.getMaxY(), currentAABB.getMaxZ(),
                dirVector.x, dirVector.y, dirVector.z);

        Entity collisionEntity = null;
        Block collisionBlock = null;
        for (int i = 0; i < SPLIT_NUMBER; ++i) {
            AxisAlignedBB sweptAABB = currentAABB.addCoord(dirVector.x, dirVector.y, dirVector.z);
            AxisAlignedBB movedAABB = currentAABB.offset(dirVector.x, dirVector.y, dirVector.z);

            if (i >= firstBlockSubstep) {
                List<Block> collisionBlocks = CollisionHelper.getCollisionBlocks(this.level, sweptAABB);

                if (!collisionBlocks.isEmpty()) {
                    Optional<Block> closestBlock = collisionBlocks.stream()
                            .filter(block -> !this.canPassThroughBarrier() || block.getId() != BlockID.BARRIER)
                            .filter(block -> crossesBlock(block, movedAABB, sweptAABB, dirVector))
                            .min(Comparator.comparingDouble(projectile::distanceSquared));

                    if (closestBlock.isPresent()) {
                        collisionBlock = closestBlock.get();
                        currentAABB = movedAABB.offset(-dirVector.x, -dirVector.y, -dirVector.z);
                        break;
                    }
                }
            }

            collisionEntity = CollisionHelper.getCollidingEntities(this.level, movedAABB, this)
                    .stream()
                    .filter(entity -> ticks >= 5 || entity != shootEntity)
                    .filter(entity -> !(entity instanceof Player player && player.getGamemode() == Player.SPECTATOR))
                    .min(Comparator.comparingDouble(entity -> entity.distanceSquared(projectile)))
                    .orElse(null);

            if (collisionEntity != null) {
                currentAABB = movedAABB;
                break;
            }

            currentAABB = movedAABB;
        }
        Vector3 centerPoint1 = new Vector3((currentAABB.getMinX() + currentAABB.getMaxX()) / 2,
                (currentAABB.getMinY() + currentAABB.getMaxY()) / 2,
                (currentAABB.getMinZ() + currentAABB.getMaxZ()) / 2);
        //collide with entity
        if (collisionEntity != null) {
            MovingObjectPosition movingObject = new MovingObjectPosition();
            movingObject.typeOfHit = 1;
            movingObject.entityHit = collisionEntity;
            movingObject.hitVector = centerPoint1;
            this.dispatchEntityCollision(movingObject);
            return true;
        }

        Vector3 centerPoint2 = new Vector3((this.boundingBox.getMinX() + this.boundingBox.getMaxX()) / 2,
                (this.boundingBox.getMinY() + this.boundingBox.getMaxY()) / 2,
                (this.boundingBox.getMinZ() + this.boundingBox.getMaxZ()) / 2);
        Vector3 diff = centerPoint1.subtract(centerPoint2);
        if (dy > 0) {
            if (diff.getY() + 0.001 < dy) {
                dy = diff.getY();
            }
        }
        if (dy < 0) {
            if (diff.getY() - 0.001 > dy) {
                dy = diff.getY();
            }
        }
        if (dx > 0) {
            if (diff.getX() + 0.001 < dx) {
                dx = diff.getX();
            }
        }
        if (dx < 0) {
            if (diff.getX() - 0.001 > dx) {
                dx = diff.getX();
            }
        }
        if (dz > 0) {
            if (diff.getZ() + 0.001 < dz) {
                dz = diff.getZ();
            }
        }
        if (dz < 0) {
            if (diff.getZ() - 0.001 > dz) {
                dz = diff.getZ();
            }
        }
        this.boundingBox.offset(0, dy, 0);
        this.boundingBox.offset(dx, 0, 0);
        this.boundingBox.offset(0, 0, dz);
        this.x = (this.boundingBox.getMinX() + this.boundingBox.getMaxX()) / 2;
        this.y = this.boundingBox.getMinY() - this.ySize;
        this.z = (this.boundingBox.getMinZ() + this.boundingBox.getMaxZ()) / 2;

        this.checkChunks();

        this.checkGroundState(movX, movY, movZ, dx, dy, dz);
        this.updateFallState(this.onGround);

        if (movX != dx) {
            this.motionX = 0;
        }
        if (movY != dy) {
            this.motionY = 0;
        }
        if (movZ != dz) {
            this.motionZ = 0;
        }

        //collide with block
        if (this.isCollided && !this.hadCollision) {
            this.hadCollision = true;
            this.motionX = 0;
            this.motionY = 0;
            this.motionZ = 0;
            BVector3 bVector3 = BVector3.fromPos(new Vector3(dx, dy, dz));
            BlockFace blockFace = BlockFace.fromHorizontalAngle(bVector3.getYaw());
            Block block = level.getBlock(this.getFloorX(), this.getFloorY(), this.getFloorZ()).getSide(blockFace);
            if (block.getId() == 0) {
                blockFace = BlockFace.DOWN;
                block = level.getBlock(this.getFloorX(), this.getFloorY(), this.getFloorZ()).down();
            }
            if (block.getId() == 0) {
                blockFace = BlockFace.UP;
                block = level.getBlock(this.getFloorX(), this.getFloorY(), this.getFloorZ()).up();
            }
            // A solid guessed neighbor must not replace the block found by the collision sweep.
            if (collisionBlock != null) {
                block = collisionBlock;
            }
            ProjectileHitEvent hitEvent = new ProjectileHitEvent(this, MovingObjectPosition.fromBlock(block.getFloorX(), block.getFloorY(), block.getFloorZ(), blockFace, this));
            this.server.getPluginManager().callEvent(hitEvent);
            if (!hitEvent.isCancelled()) {
                // 陶罐等方块会在碰撞回调中消失，下一刻不能继续把弹射物固定在空中。
                lastHitBlock = block.hasEntityCollision() ? hitEvent.getMovingObjectPosition() : null;
                this.onHit();
                this.onHitGround(collisionBlock != null ? collisionBlock : getPosition().add(dirVector));
            }
        }

        return true;
    }

    private int resolveNativeFirstBlockSubstep(double origMinX, double origMinY, double origMinZ,
                                               double origMaxX, double origMaxY, double origMaxZ,
                                               double stepX, double stepY, double stepZ) {
        if (SPLIT_NUMBER != 10
                || !NukkitNative.isSimEnabled()
                || this.level == null
                || this.level.getClass() != Level.class
                || this.level.getProvider() == null
                || this.level.getProvider().getClass() != LevelDBProvider.class
                || this.server == null
                || !this.server.isPrimaryThread()
                || this.boundingBox == null
                || this.boundingBox.getClass() != SimpleAxisAlignedBB.class) {
            return 0;
        }
        NativeWorldMirror mirror = this.level.getOrCreateNativeWorldMirror();
        if (mirror == null) {
            return 0;
        }
        return mirror.trySweepSlenderProjectile(
                this.level, (LevelDBProvider) this.level.getProvider(), this.level.getCurrentTick(),
                origMinX, origMinY, origMinZ, origMaxX, origMaxY, origMaxZ,
                stepX, stepY, stepZ);
    }

    /** Sweep the projectile body through each actual collision part, including thin pane arms. */
    private static boolean crossesBlock(Block block, AxisAlignedBB endBox, AxisAlignedBB sweptBox, Vector3 step) {
        // Preserve endpoint contacts, including custom blocks with their own collision predicate.
        if (block.collidesWithBB(endBox)) {
            return true;
        }
        double halfX = (endBox.getMaxX() - endBox.getMinX()) / 2;
        double halfY = (endBox.getMaxY() - endBox.getMinY()) / 2;
        double halfZ = (endBox.getMaxZ() - endBox.getMinZ()) / 2;
        Vector3 end = new Vector3(endBox.getMinX() + halfX, endBox.getMinY() + halfY, endBox.getMinZ() + halfZ);
        Vector3 start = end.subtract(step);
        List<AxisAlignedBB> parts = new ArrayList<>();
        block.addCollisionBoxesToList(sweptBox, parts);
        for (AxisAlignedBB part : parts) {
            AxisAlignedBB expanded = part.grow(halfX, halfY, halfZ);
            if (expanded.isVectorInside(start) || expanded.calculateIntercept(start, end) != null) {
                return true;
            }
        }
        return false;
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

        if (this.isCollided && this.hadCollision) {
            if (lastHitBlock == null || lastHitBlock.typeOfHit != 0
                    || !level.getBlock(chunk, lastHitBlock.blockX, lastHitBlock.blockY, lastHitBlock.blockZ, false).canPassThrough()) {
                return this.entityBaseTick(tickDiff);
            }
            lastHitBlock = null;
            this.hadCollision = false;
            this.isCollided = false;
            this.onGround = false;
        }

        boolean hasUpdate = this.entityBaseTick(tickDiff);

        if (this.isAlive()) {
            if (!this.isCollided) {
                updateMotion();
            }
            if (!this.hadCollision || Math.abs(this.motionX) > 0.00001 || Math.abs(this.motionY) > 0.00001 || Math.abs(this.motionZ) > 0.00001) {
                updateRotation();
                hasUpdate = true;
            }
            this.move(this.motionX, this.motionY, this.motionZ);
            this.updateMovement();
        }
        return hasUpdate;
    }
}
