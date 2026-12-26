package cn.nukkit.blockentity;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.mob.EntityEnderDragon;
import cn.nukkit.entity.projectile.EntityEnderPearl;
import cn.nukkit.event.player.PlayerTeleportEvent.TeleportCause;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.object.end.ObjectEndGateway;
import cn.nukkit.level.generator.object.end.ObjectEndIsland;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.IntTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.network.protocol.BlockEventPacket;

/**
 * @author GoodLucky777
 */
public class BlockEntityEndGateway extends BlockEntitySpawnable {

    // NBT data
    private int age;
    private BlockVector3 exitPortal;

    private static final int OUTER_DISTANCE = 1024;
    private static final int ISLAND_RADIUS = 7;
    private static final int EXIT_RADIUS = 5;
    private Entity pending;
    private boolean pendingPearl;
    private int pendingSince;

    // Others
    public int teleportCooldown;

    public BlockEntityEndGateway(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    @Override
    protected void initBlockEntity() {
        if (this.namedTag.contains("Age")) {
            this.age = this.namedTag.getInt("Age");
        } else {
            this.age = 0;
        }

        ListTag<IntTag> exitPortalList = this.namedTag.getList("ExitPortal", IntTag.class);
        if (exitPortalList.size() == 3) {
            int x = exitPortalList.get(0).data;
            int y = exitPortalList.get(1).data;
            int z = exitPortalList.get(2).data;
            // 旧版用原点表示未配对。 / Legacy saves used the origin for unpaired gateways.
            if (x != 0 || y != 0 || z != 0) {
                this.exitPortal = new BlockVector3(x, y, z);
            }
        }

        this.teleportCooldown = 0;

        super.initBlockEntity();

        scheduleUpdate();
    }

    @Override
    public CompoundTag getSpawnCompound() {
        return this.namedTag;
    }

    @Override
    public boolean isBlockEntityValid() {
        return this.getLevel().getBlockIdAt(getFloorX(), getFloorY(), getFloorZ()) == Block.END_GATEWAY;
    }

    @Override
    public void saveNBT() {
        super.saveNBT();

        this.namedTag.putInt("Age", this.age);
        if (this.exitPortal == null) {
            this.namedTag.remove("ExitPortal");
            return;
        }
        this.namedTag.putList(new ListTag<IntTag>("ExitPortal")
            .add(new IntTag("0", this.exitPortal.x))
            .add(new IntTag("1", this.exitPortal.y))
            .add(new IntTag("2", this.exitPortal.z))
        );
    }

    @Override
    public boolean onUpdate() {
        if (this.closed) {
            return false;
        }

        boolean isGenerated = isGenerating();

        this.age++;
        if (this.pending != null) {
            if (!this.validTarget(this.pending) || this.age - this.pendingSince > 200
                    || !this.pendingPearl && !this.pending.getBoundingBox().intersectsWith(
                            this.x, this.y, this.z, this.x + 1, this.y + 1, this.z + 1)) {
                this.pending = null;
            } else if (this.age % 4 == 0) {
                this.tryTeleport();
            }
        }

        if (teleportCooldown > 0) {
            teleportCooldown--;
            if (teleportCooldown == 0) {
                setDirty();
                this.spawnToAll();
            }
        } else {
            if (this.age % 2400 == 0) {
                this.setTeleportCooldown();
            }
        }

        if (isGenerated != isGenerating()) {
            setDirty();
            this.spawnToAll();
        }

        return true;
    }

    public void teleportEntity(Entity entity) {
        if (this.pending != null || this.isTeleportCooldown()) {
            return;
        }
        if (entity instanceof EntityEnderPearl pearl && pearl.shootingEntity != null) {
            this.pendingPearl = true;
            this.pending = pearl.shootingEntity;
            pearl.close();
        } else {
            this.pendingPearl = false;
            this.pending = entity;
        }
        if (!this.validTarget(this.pending)) {
            this.pending = null;
            return;
        }
        this.pendingSince = this.age;
        this.tryTeleport();
    }

    private boolean validTarget(Entity target) {
        return !target.isClosed() && target.isAlive() && target.level == this.level
                && !(target instanceof EntityEnderDragon dragon && dragon.isInFight())
                && (!(target instanceof Player player) || player.isOnline() && !player.isSpectator());
    }

    private void tryTeleport() {
        if (this.exitPortal == null && !this.resolveOuterGateway()) {
            return;
        }
        if (!this.prepareChunks(this.exitPortal, EXIT_RADIUS)) {
            return;
        }
        BlockVector3 safe = this.getSafeExitPortal();
        if (safe == null) {
            return;
        }
        Entity entity = this.pending;
        this.pending = null;
        this.setTeleportCooldown();
        Vector3 destination = safe.asVector3().add(0.5, 0, 0.5);
        entity.teleport(destination, TeleportCause.END_GATEWAY);
    }

    private boolean prepareChunks(BlockVector3 center, int radius) {
        boolean ready = true;
        for (int cx = (center.x - radius) >> 4; cx <= (center.x + radius) >> 4; cx++) {
            for (int cz = (center.z - radius) >> 4; cz <= (center.z + radius) >> 4; cz++) {
                ready &= this.level.populateChunk(cx, cz);
            }
        }
        return ready;
    }

    private boolean resolveOuterGateway() {
        Vector3 direction = new Vector3(this.x, 0, this.z).normalize();
        if (direction.lengthSquared() == 0) {
            direction.x = 1;
        }
        BlockVector3 center = direction.multiply(OUTER_DISTANCE).floor().asBlockVector3();
        if (!this.prepareChunks(center, ISLAND_RADIUS)) {
            return false;
        }
        NukkitRandom random = new NukkitRandom(this.level.getSeed());
        BlockVector3 ground = this.findGround(center, this.level.getMaxBlockY() - 12, false);
        if (ground == null) {
            ground = center.up(75);
            new ObjectEndIsland().generate(this.level, random, ground.asVector3());
            for (int cx = (center.x - ISLAND_RADIUS) >> 4; cx <= (center.x + ISLAND_RADIUS) >> 4; cx++) {
                for (int cz = (center.z - ISLAND_RADIUS) >> 4; cz <= (center.z + ISLAND_RADIUS) >> 4; cz++) {
                    this.level.getChunk(cx, cz).recalculateHeightMap();
                }
            }
        }
        BlockVector3 gateway = ground.up(10);
        if (!new ObjectEndGateway().generate(this.level, random, gateway.asVector3(), this.asBlockVector3())) {
            return false;
        }
        this.setExitPortal(gateway);
        return true;
    }

    public BlockVector3 getSafeExitPortal() {
        if (this.exitPortal == null) {
            return null;
        }
        int top = Math.min(this.level.getMaxBlockY() - 2, this.exitPortal.y + 2);
        BlockVector3 ground = this.findGround(this.exitPortal, top, true);
        if (ground != null) {
            return ground.up();
        }
        // 主岛边缘的折跃门可能悬在虚空上方。 / A gateway at the island rim can hang over the void.
        BlockVector3 cap = this.exitPortal.up(2);
        if (cap.y + 2 <= this.level.getMaxBlockY()
                && this.level.getBlockIdAt(cap.x, this.exitPortal.y, cap.z) == Block.END_GATEWAY
                && this.level.getBlockIdAt(cap.x, cap.y, cap.z) == Block.BEDROCK
                && this.level.getBlockIdAt(cap.x, cap.y + 1, cap.z) == Block.AIR
                && this.level.getBlockIdAt(cap.x, cap.y + 2, cap.z) == Block.AIR) {
            return cap.up();
        }
        return null;
    }

    private BlockVector3 findGround(BlockVector3 center, int top, boolean excludeGateway) {
        BlockVector3 best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (int dx = -EXIT_RADIUS; dx <= EXIT_RADIUS; dx++) {
            for (int dz = -EXIT_RADIUS; dz <= EXIT_RADIUS; dz++) {
                if (excludeGateway && dx == 0 && dz == 0) {
                    continue;
                }
                int x = center.x + dx;
                int z = center.z + dz;
                int distance = dx * dx + dz * dz;
                int bottom = best == null ? this.level.getMinBlockY() : best.y;
                BlockVector3 ground = this.highestGround(new BlockVector3(x, top, z), bottom);
                if (ground != null && (best == null || ground.y > best.y || distance < bestDistance)) {
                    best = ground;
                    bestDistance = distance;
                }
            }
        }
        return best;
    }

    private BlockVector3 highestGround(BlockVector3 column, int bottom) {
        int x = column.x;
        int z = column.z;
        for (int y = column.y; y >= bottom; y--) {
            int id = this.level.getBlockIdAt(x, y, z);
            if (id == Block.AIR || id == Block.BEDROCK || id == Block.END_GATEWAY || id == Block.END_PORTAL) {
                continue;
            }
            if (this.level.getBlock(x, y, z).isSolid() && this.level.getBlockIdAt(x, y + 1, z) == Block.AIR
                    && this.level.getBlockIdAt(x, y + 2, z) == Block.AIR) {
                return new BlockVector3(x, y, z);
            }
        }
        return null;
    }

    public int getAge() {
        return age;
    }

    public void setAge(int age) {
        this.age = age;
    }

    public BlockVector3 getExitPortal() {
        return exitPortal;
    }

    public void setExitPortal(BlockVector3 exitPortal) {
        this.exitPortal = exitPortal;
        this.saveNBT();
        this.setDirty();
    }

    public boolean isGenerating() {
        return age < 200;
    }

    public boolean isTeleportCooldown() {
        return teleportCooldown > 0;
    }

    public void setTeleportCooldown() {
        this.setTeleportCooldown(40);
    }

    public void setTeleportCooldown(int teleportCooldown) {
        this.teleportCooldown = teleportCooldown;
        setDirty();
        sendBlockEventPacket(0);
        this.spawnToAll();
    }

    private void sendBlockEventPacket(int eventData) {
        if (this.closed) {
            return;
        }

        if (this.getLevel() == null) {
            return;
        }

        BlockEventPacket pk = new BlockEventPacket();
        pk.x = this.getFloorX();
        pk.y = this.getFloorY();
        pk.z = this.getFloorZ();
        pk.case1 = 1;
        pk.case2 = eventData;
        this.getLevel().addChunkPacket(this.getChunkX(), this.getChunkZ(), pk);
    }
}
