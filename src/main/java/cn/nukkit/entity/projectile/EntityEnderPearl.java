package cn.nukkit.entity.projectile;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.mob.EntityEndermite;
import cn.nukkit.event.entity.CreatureSpawnEvent;
import cn.nukkit.event.entity.EntityDamageByEntityEvent;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.event.player.PlayerTeleportEvent.TeleportCause;
import cn.nukkit.level.Position;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.NukkitMath;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.LevelEventPacket;
import cn.nukkit.utils.CollisionHelper;
import cn.nukkit.utils.Utils;
import org.jetbrains.annotations.Nullable;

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
        // 首次碰撞可能早于第一次 updateMovement()。
        this.lastX = this.x;
        this.lastY = this.y;
        this.lastZ = this.z;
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

            if (!portal && teleport()) {
                trySpawnEndermite();
            }
            return false;
        }

        if (this.age > 1200 || this.isCollided) {
            this.close();
        }

        return super.onUpdate(currentTick);
    }

    private void trySpawnEndermite() {
        if (!this.server.mobsFromBlocks || Utils.rand(1, 20) != 5) {
            return;
        }
        Position spawnPos = add(0.5, 1, 0.5);
        CreatureSpawnEvent ev = new CreatureSpawnEvent(EntityEndermite.NETWORK_ID, spawnPos,
                CreatureSpawnEvent.SpawnReason.ENDER_PEARL, this.shootingEntity);
        level.getServer().getPluginManager().callEvent(ev);
        if (ev.isCancelled()) {
            return;
        }
        Entity entity = Entity.createEntity("Endermite", spawnPos);
        if (entity != null) {
            entity.spawnToAll();
        }
    }

    @Override
    public void onCollideWithEntity(Entity entity) {
        if (this.shootingEntity instanceof Player) {
            teleport();
        }

        super.onCollideWithEntity(entity);
    }

    private boolean teleport() {
        if (!this.level.equals(this.shootingEntity.getLevel())) {
            return false;
        }

        Vector3 destination = resolveTeleportDestination();
        if (destination == null) {
            return false;
        }
        Vector3 origin = this.shootingEntity.add(0.5, 0.5, 0.5);
        if (!this.shootingEntity.teleport(destination, TeleportCause.ENDER_PEARL)) {
            return false;
        }

        this.level.addLevelEvent(origin, LevelEventPacket.EVENT_SOUND_ENDERMAN_TELEPORT);
        int gamemode = ((Player) this.shootingEntity).getGamemode();
        if (gamemode == Player.SURVIVAL || gamemode == Player.ADVENTURE) {
            this.shootingEntity.attack(new EntityDamageByEntityEvent(this, shootingEntity, EntityDamageEvent.DamageCause.FALL, 5f, 0f));
        }

        this.level.addLevelEvent(this, LevelEventPacket.EVENT_PARTICLE_ENDERMAN_TELEPORT);
        this.level.addLevelEvent(this.shootingEntity.add(0.5, 0.5, 0.5), LevelEventPacket.EVENT_SOUND_ENDERMAN_TELEPORT);
        return true;
    }

    @Nullable
    Vector3 resolveTeleportDestination() {
        float scale = this.shootingEntity.getScale();
        double radius = this.shootingEntity.getWidth() * scale / 2d;
        // Player.teleport 在到达后会清除游泳和爬行姿态。
        boolean standsUp = this.shootingEntity.isSwimming() || this.shootingEntity.isCrawling();
        double height = (standsUp ? 1.8f : this.shootingEntity.getHeight()) * scale;
        Vector3 impact = new Vector3(getFloorX() + 0.5, this.y, getFloorZ() + 0.5);
        if (adjustForCeiling(impact, radius, height)) {
            return impact;
        }

        Vector3 previous = new Vector3(this.lastX, this.lastY, this.lastZ);
        if (adjustForCeiling(previous, radius, height)) {
            return previous;
        }

        double dx = this.shootingEntity.x - impact.x;
        double dz = this.shootingEntity.z - impact.z;
        double distance = Math.hypot(dx, dz);
        if (distance < 1e-4) {
            return null;
        }
        double divisor = Math.max(1, distance);
        Vector3 step = impact.add(dx / divisor, 0, dz / divisor);
        return adjustForCeiling(step, radius, height) ? step : null;
    }

    /**
     * 一次检查整个下移范围。净空不足时保留地面高度，供水平回退使用。
     * <p>
     * Scan the full downward range once. In a tight gap, keep floor height for the horizontal fallback.
     */
    boolean adjustForCeiling(Vector3 position, double radius, double height) {
        // 栅栏等碰撞箱可以高出所在方块半格。
        AxisAlignedBB probe = new SimpleAxisAlignedBB(
                position.x - radius, position.y - height - 0.5, position.z - radius,
                position.x + radius, position.y + height, position.z + radius);
        // CollisionHelper 会把未加载的区块当作空气。
        if (!hasGeneratedChunks(probe)) {
            return false;
        }
        double floor = Double.NEGATIVE_INFINITY;
        double ceiling = Double.POSITIVE_INFINITY;
        for (AxisAlignedBB box : CollisionHelper.getCollisionCubes(this.level, this.shootingEntity, probe)) {
            if (box.getMaxY() <= position.y + 1e-4) {
                floor = Math.max(floor, box.getMaxY());
            } else if (box.getMinY() > position.y) {
                ceiling = Math.min(ceiling, box.getMinY());
            } else {
                return false;
            }
        }
        position.y = Math.max(floor, Math.min(position.y, ceiling - height));
        return position.y + height <= ceiling + 1e-4;
    }

    private boolean hasGeneratedChunks(AxisAlignedBB probe) {
        int minX = NukkitMath.floorDouble(probe.getMinX()) >> 4;
        int maxX = NukkitMath.floorDouble(probe.getMaxX()) >> 4;
        int minZ = NukkitMath.floorDouble(probe.getMinZ()) >> 4;
        int maxZ = NukkitMath.floorDouble(probe.getMaxZ()) >> 4;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                FullChunk chunk = this.level.getChunkIfLoaded(x, z);
                if (chunk == null || !chunk.isGenerated()) {
                    return false;
                }
            }
        }
        return true;
    }
}
