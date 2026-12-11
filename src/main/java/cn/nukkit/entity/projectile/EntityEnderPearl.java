package cn.nukkit.entity.projectile;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.event.entity.CreatureSpawnEvent;
import cn.nukkit.event.entity.EntityDamageByEntityEvent;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.event.player.PlayerTeleportEvent.TeleportCause;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.NukkitMath;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.LevelEventPacket;
import cn.nukkit.utils.Utils;

public class EntityEnderPearl extends EntityProjectile {

    public static final int NETWORK_ID = 87;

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

    public EntityEnderPearl(FullChunk chunk, CompoundTag nbt) {
        this(chunk, nbt, null);
    }

    public EntityEnderPearl(FullChunk chunk, CompoundTag nbt, Entity shootingEntity) {
        super(chunk, nbt, shootingEntity);
    }

    @Override
    public boolean onUpdate(int currentTick) {
        if (this.closed) {
            return false;
        }

        if (this.isCollided && this.shootingEntity instanceof Player) {
            Block[] blocks = getCollisionHelper().getCollisionBlocks();

            boolean portal = false;
            for (Block collided : blocks) {
                if (collided.getId() == Block.NETHER_PORTAL) {
                    portal = true;
                }
            }

            this.close();

            if (!portal) {
                teleport();

                if (Server.getInstance().mobsFromBlocks) {
                    if (Utils.rand(1, 20) == 5) {
                        Position spawnPos = add(0.5, 1, 0.5);

                        CreatureSpawnEvent ev = new CreatureSpawnEvent(NETWORK_ID, spawnPos, CreatureSpawnEvent.SpawnReason.ENDER_PEARL, this.shootingEntity);
                        level.getServer().getPluginManager().callEvent(ev);

                        if (ev.isCancelled()) {
                            return false;
                        }

                        Entity entity = Entity.createEntity("Endermite", spawnPos);
                        if (entity != null) {
                            entity.spawnToAll();
                        }
                    }
                }
            }

            return false;
        }

        if (this.age > 1200 || this.isCollided) {
            this.close();
        }

        return super.onUpdate(currentTick);
    }
    
    @Override
    public void onCollideWithEntity(Entity entity) {
        if (this.shootingEntity instanceof Player) {
            teleport();
        }

        super.onCollideWithEntity(entity);
    }

    private void teleport() {
        if (!this.level.equals(this.shootingEntity.getLevel())) {
            return;
        }

        this.level.addLevelEvent(this.shootingEntity.add(0.5, 0.5, 0.5), LevelEventPacket.EVENT_SOUND_ENDERMAN_TELEPORT);

        this.shootingEntity.teleport(resolveTeleportDestination(), TeleportCause.ENDER_PEARL);

        int gamemode = ((Player) this.shootingEntity).getGamemode();
        if (gamemode == 0 || gamemode == 2) {
            this.shootingEntity.attack(new EntityDamageByEntityEvent(this, shootingEntity, EntityDamageEvent.DamageCause.FALL, 5f, 0f));
        }

        this.level.addLevelEvent(this, LevelEventPacket.EVENT_PARTICLE_ENDERMAN_TELEPORT);
        this.level.addLevelEvent(this.shootingEntity.add(0.5, 0.5, 0.5), LevelEventPacket.EVENT_SOUND_ENDERMAN_TELEPORT);
    }

    Vector3 resolveTeleportDestination() {
        double destX = NukkitMath.floorDouble(this.x) + 0.5;
        double destY = this.y;
        double destZ = NukkitMath.floorDouble(this.z) + 0.5;
        if (this.level != null && this.shootingEntity != null) {
            double playerHeight = this.shootingEntity.getHeight();
            double halfWidth = this.shootingEntity.getWidth() * 0.5;
            if (playerHeight > 0 && halfWidth > 0) {
                destY = adjustForCeiling(this.level, destX, destY, destZ, halfWidth, playerHeight);
                if (hasCollision(this.level, destX, destY, destZ, halfWidth, playerHeight)) {
                    double prevY = adjustForCeiling(this.level, this.lastX, this.lastY, this.lastZ, halfWidth, playerHeight);
                    if (!hasCollision(this.level, this.lastX, prevY, this.lastZ, halfWidth, playerHeight)) {
                        return new Vector3(this.lastX, prevY, this.lastZ);
                    }
                    double dx = this.shootingEntity.x - destX;
                    double dz = this.shootingEntity.z - destZ;
                    double horiz = Math.hypot(dx, dz);
                    if (horiz > 1e-4) {
                        double stepX = destX + (dx / horiz) * Math.min(1.0, horiz);
                        double stepZ = destZ + (dz / horiz) * Math.min(1.0, horiz);
                        double stepY = adjustForCeiling(this.level, stepX, destY, stepZ, halfWidth, playerHeight);
                        if (!hasCollision(this.level, stepX, stepY, stepZ, halfWidth, playerHeight)) {
                            return new Vector3(stepX, stepY, stepZ);
                        }
                    }
                }
            }
        }
        return new Vector3(destX, destY, destZ);
    }

    private static boolean hasCollision(Level level, double x, double y, double z,
            double halfWidth, double playerHeight) {
        double eps = 1e-4;
        Block[] collisions = level.getCollisionBlocks(new SimpleAxisAlignedBB(
                x - halfWidth, y + eps, z - halfWidth,
                x + halfWidth, y + playerHeight - eps, z + halfWidth), false);
        return collisions != null && collisions.length > 0;
    }

    static double adjustForCeiling(Level level, double destX, double destY, double destZ,
            double halfWidth, double playerHeight) {
        double eps = 1e-4;
        AxisAlignedBB initialBox = new SimpleAxisAlignedBB(
                destX - halfWidth, destY + eps, destZ - halfWidth,
                destX + halfWidth, destY + playerHeight - eps, destZ + halfWidth);
        Block[] initialCollisions = level.getCollisionBlocks(initialBox, false);
        if (initialCollisions == null || initialCollisions.length == 0) {
            return destY;
        }
        double lowestCeilingY = Double.POSITIVE_INFINITY;
        for (Block block : initialCollisions) {
            if (block == null) {
                continue;
            }
            AxisAlignedBB bb = block.getBoundingBox();
            double blockMinY = bb != null ? bb.getMinY() : block.getFloorY();
            if (blockMinY > destY && blockMinY < lowestCeilingY) {
                lowestCeilingY = blockMinY;
            }
        }
        if (!Double.isFinite(lowestCeilingY)) {
            return destY;
        }
        double loweredY = lowestCeilingY - playerHeight;
        if (loweredY >= destY) {
            return destY;
        }
        AxisAlignedBB loweredBox = new SimpleAxisAlignedBB(
                destX - halfWidth, loweredY + eps, destZ - halfWidth,
                destX + halfWidth, loweredY + playerHeight - eps, destZ + halfWidth);
        Block[] loweredCollisions = level.getCollisionBlocks(loweredBox, false);
        if (loweredCollisions != null && loweredCollisions.length > 0) {
            double highestFloorY = Double.NEGATIVE_INFINITY;
            for (Block block : loweredCollisions) {
                if (block == null) {
                    continue;
                }
                AxisAlignedBB bb = block.getBoundingBox();
                double blockMaxY = bb != null ? bb.getMaxY() : block.getFloorY() + 1.0;
                if (blockMaxY <= destY + eps && blockMaxY < lowestCeilingY && blockMaxY > highestFloorY) {
                    highestFloorY = blockMaxY;
                }
            }
            if (Double.isFinite(highestFloorY) && highestFloorY < destY) {
                return highestFloorY;
            }
            return destY;
        }
        return loweredY;
    }
}
