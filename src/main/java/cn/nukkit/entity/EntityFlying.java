package cn.nukkit.entity;

import cn.nukkit.block.Block;
import cn.nukkit.entity.route.FlightNavigation;
import cn.nukkit.entity.route.FlightPath;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.Vector2;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.Utils;
import org.apache.commons.math3.util.FastMath;

public abstract class EntityFlying extends BaseEntity {
    private FlightPath detour;
    private int retryFlightAt;

    public EntityFlying(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
        this.noFallDamage = true;
    }

    protected void checkTarget() {
        if (this.isKnockback()) {
            return;
        }

        if (this.followTarget != null && !this.followTarget.closed && this.followTarget.isAlive()) {
            return;
        }

        Vector3 target = this.target;
        if (this.shouldRunTargetCheck() && (!(target instanceof EntityCreature) ||
                (!((EntityCreature) target).closed && !this.targetOption((EntityCreature) target, this.distanceSquared(target))) ||
                !((Entity) target).canBeFollowed())) {

            for (Entity entity : this.getLevel().getNearbyEntities(EntityRanges.createTargetSearchBox(this), this, false, true)) {
                if (!(entity instanceof EntityCreature creature) || entity.closed || !this.canTarget(entity)) {
                    continue;
                }

                if (creature instanceof BaseEntity base && base.isFriendly() == this.isFriendly()) {
                    continue;
                }

                double distance = this.distanceSquared(creature);
                if (!this.targetOption(creature, distance)) {
                    continue;
                }

                this.stayTime = 0;
                this.moveTime = 0;
                this.target = creature;
            }
        }

        if (this.target instanceof EntityCreature creature &&
                !creature.closed && creature.isAlive() &&
                this.targetOption(creature, this.distanceSquared(this.target))) {
            return;
        }

        int x, z;
        if (this.stayTime > 0) {
            // Rest means rest; a new wander target is picked only after it ends.
            return;
        } else if (Utils.rand(1, 100) == 1) {
            x = Utils.rand(10, 30);
            z = Utils.rand(10, 30);
            this.stayTime = Utils.rand(100, 200);
            this.target = this.add(Utils.rand() ? x : -x, 0, Utils.rand() ? z : -z);
        } else if (this.moveTime <= 0 || this.target == null) {
            x = Utils.rand(20, 100);
            z = Utils.rand(20, 100);
            this.stayTime = 0;
            this.moveTime = Utils.rand(100, 200);
            this.target = this.add(Utils.rand() ? x : -x, 0, Utils.rand() ? z : -z);
        }
    }

    private Vector3 steer() {
        Vector3 before = target;
        boolean following = followTarget != null && !followTarget.closed && followTarget.isAlive()
                && followTarget.canBeFollowed();
        if (!following) {
            checkTarget();
        }
        Vector3 goal = following ? followTarget : target;
        if (goal == null || stayTime > 0) {
            detour = null;
            return goal;
        }
        double stop = (getWidth() / 2 + 0.05) * (following ? 1 : nearbyDistanceMultiplier());
        if (distanceSquared(goal) <= stop * stop) {
            detour = null;
            motionX = motionZ = 0;
            motionY = getSpeed() * 0.01 * (goal.y - y);
            return goal;
        }
        boolean navigating = detour != null;
        if (followDetour(goal)) {
            return goal;
        }
        if (following || goal instanceof EntityCreature || before != goal || navigating) {
            double dx = goal.x - x, dy = goal.y - y, dz = goal.z - z;
            double diff = Math.abs(dx) + Math.abs(dz);
            if (diff == 0) {
                motionX = motionZ = 0;
                motionY = getSpeed() * 0.01 * dy;
            } else {
                motionX = getSpeed() * 0.15 * dx / diff;
                motionY = getSpeed() * 0.27 * dy / diff;
                motionZ = getSpeed() * 0.15 * dz / diff;
                turnBodyTowards(FastMath.toDegrees(-FastMath.atan2(dx, dz)));
            }
        }
        return goal;
    }

    private boolean followDetour(Vector3 goal) {
        if (detour != null && (detour.arrived(this) || detour.target().distanceSquared(goal) > 4)) {
            detour = null;
        }
        if (detour == null) {
            if (!isCollidedHorizontally || age < retryFlightAt || !FlightPath.fitsCell(this)) {
                return false;
            }
            FlightNavigation.Result result = level.getFlightNavigation().findRoute(this,
                    new FlightNavigation.Point(goal.asBlockVector3()));
            if (result.deferred()) {
                return false;
            }
            detour = result.flight();
            retryFlightAt = age + (detour == null ? 40 : 10);
            if (detour == null) {
                return false;
            }
        }
        Vector3 next = detour.waypoint(this);
        if (next == null) {
            detour = null;
            return false;
        }
        double dx = next.x - x, dy = next.y - y, dz = next.z - z;
        double speed = Math.min(1, getSpeed() * 0.15 / Math.max(0.001, distance(next)));
        motionX = dx * speed;
        motionY = dy * speed;
        motionZ = dz * speed;
        if (dx != 0 || dz != 0) {
            turnBodyTowards(FastMath.toDegrees(-FastMath.atan2(dx, dz)));
        }
        return true;
    }

    @Override
    public Vector3 updateMove(int tickDiff) {
        if (!this.isInTickingRange()) {
            return null;
        }

        if (this.isMovement() && !isImmobile()) {
            if (this.isKnockback()) {
                this.move(this.motionX, this.motionY, this.motionZ);
                this.updateMovement();
                return null;
            }

            Vector3 goal = this.getServer().getMobAiEnabled() ? steer() : this.target;

            int block;
            if (detour == null && this.stayTime <= 0 && this.motionY == 0 && (Math.abs(motionX) > 0 || Math.abs(motionZ) > 0) &&
                    (Block.isBlockSolidById(block = this.level.getBlockIdAt(this.getFloorX(), this.getFloorY() - 1, this.getFloorZ())) || block == Block.WATER || block == Block.STILL_WATER || block == Block.LAVA || block == Block.STILL_LAVA)) {
                this.motionY = 0.05;
            }

            double dx = this.motionX;
            double dy = this.motionY;
            double dz = this.motionZ;
            if (this.stayTime > 0) {
                this.stayTime -= tickDiff;
                this.move(0, dy, 0);
            } else {
                Vector2 be = new Vector2(this.x + dx, this.z + dz);
                this.move(dx, dy, dz);
                Vector2 af = new Vector2(this.x, this.z);

                if (be.x != af.x || be.y != af.y) {
                    this.moveTime -= 90;
                }
            }

            if (this.isOnGround()) {
                this.motionY = Utils.rand(0.15, 0.20);
            } else {
                this.motionY = Utils.rand(-0.15, 0.15);
            }

            this.updateMovement();
            return goal;
        }
        return null;
    }
}
