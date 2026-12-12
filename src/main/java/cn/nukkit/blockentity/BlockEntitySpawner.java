package cn.nukkit.blockentity;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.entity.BaseEntity;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.mob.EntityMob;
import cn.nukkit.event.entity.CreatureSpawnEvent;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ShortTag;
import cn.nukkit.utils.Utils;

import java.util.Map;

public class BlockEntitySpawner extends BlockEntitySpawnable {

    /**
     * Chunk rectangles up to this size are probed coordinate by coordinate. Larger custom ranges
     * compare against the loaded chunk set and filter it instead, so empty coordinates are skipped.
     */
    private static final int MAX_PROBED_CHUNKS = 64;

    private int entityId;
    private int spawnRange;
    private int maxNearbyEntities;
    private int requiredPlayerRange;
    private int requiredPlayerRange2;
    private double requiredPlayerRadius;

    private int delay = 0;

    private int minSpawnDelay;
    private int maxSpawnDelay;

    private int minSpawnCount;
    private int maxSpawnCount;

    public static final String TAG_ID = "id";
    public static final String TAG_X = "x";
    public static final String TAG_Y = "y";
    public static final String TAG_Z = "z";
    public static final String TAG_ENTITY_ID = "EntityId";
    public static final String TAG_SPAWN_RANGE = "SpawnRange";
    public static final String TAG_MIN_SPAWN_DELAY = "MinSpawnDelay";
    public static final String TAG_MAX_SPAWN_DELAY = "MaxSpawnDelay";
    public static final String TAG_MAX_NEARBY_ENTITIES = "MaxNearbyEntities";
    public static final String TAG_REQUIRED_PLAYER_RANGE = "RequiredPlayerRange";
    public static final String TAG_MINIMUM_SPAWN_COUNT = "MinimumSpawnerCount";
    public static final String TAG_MAXIMUM_SPAWN_COUNT = "MaximumSpawnerCount";

    public static final short SPAWN_RANGE = 4;
    public static final short MIN_SPAWN_DELAY = 200;
    public static final short MAX_SPAWN_DELAY = 5000;
    public static final short MAX_NEARBY_ENTITIES = 16;
    public static final short REQUIRED_PLAYER_RANGE = 16;
    public static final short MINIMUM_SPAWN_COUNT = 1;
    public static final short MAXIMUM_SPAWN_COUNT = 4;

    public BlockEntitySpawner(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
        this.entityId = this.namedTag.getInt(TAG_ENTITY_ID);
    }

    @Override
    protected void initBlockEntity() {
        if (!(this.namedTag.get(TAG_SPAWN_RANGE) instanceof ShortTag)) {
            this.namedTag.putShort(TAG_SPAWN_RANGE, SPAWN_RANGE);
        }

        if (!(this.namedTag.get(TAG_MIN_SPAWN_DELAY) instanceof ShortTag)) {
            this.namedTag.putShort(TAG_MIN_SPAWN_DELAY, MIN_SPAWN_DELAY);
        }

        if (!(this.namedTag.get(TAG_MAX_SPAWN_DELAY) instanceof ShortTag)) {
            this.namedTag.putShort(TAG_MAX_SPAWN_DELAY, MAX_SPAWN_DELAY);
        }

        if (!(this.namedTag.get(TAG_MAX_NEARBY_ENTITIES) instanceof ShortTag)) {
            this.namedTag.putShort(TAG_MAX_NEARBY_ENTITIES, MAX_NEARBY_ENTITIES);
        }

        if (!(this.namedTag.get(TAG_REQUIRED_PLAYER_RANGE) instanceof ShortTag)) {
            this.namedTag.putShort(TAG_REQUIRED_PLAYER_RANGE, REQUIRED_PLAYER_RANGE);
        }

        if (!(this.namedTag.get(TAG_MINIMUM_SPAWN_COUNT) instanceof ShortTag)) {
            this.namedTag.putShort(TAG_MINIMUM_SPAWN_COUNT, MINIMUM_SPAWN_COUNT);
        }

        if (!(this.namedTag.get(TAG_MAXIMUM_SPAWN_COUNT) instanceof ShortTag)) {
            this.namedTag.putShort(TAG_MAXIMUM_SPAWN_COUNT, MAXIMUM_SPAWN_COUNT);
        }

        this.spawnRange = this.namedTag.getShort(TAG_SPAWN_RANGE);
        this.minSpawnDelay = this.namedTag.getShort(TAG_MIN_SPAWN_DELAY);
        this.maxSpawnDelay = this.namedTag.getShort(TAG_MAX_SPAWN_DELAY);
        this.maxNearbyEntities = this.namedTag.getShort(TAG_MAX_NEARBY_ENTITIES);
        this.requiredPlayerRange = this.namedTag.getShort(TAG_REQUIRED_PLAYER_RANGE);
        this.requiredPlayerRange2 = (int) Math.pow(this.requiredPlayerRange, 2);
        this.requiredPlayerRadius = Math.sqrt(this.requiredPlayerRange2);
        this.minSpawnCount = this.namedTag.getShort(TAG_MINIMUM_SPAWN_COUNT);
        this.maxSpawnCount = this.namedTag.getShort(TAG_MAXIMUM_SPAWN_COUNT);

        this.scheduleUpdate();
        super.initBlockEntity();
    }

    @Override
    public boolean onUpdate() {
        if (this.closed) {
            return false;
        }

        if (this.delay++ >= Utils.rand(this.minSpawnDelay, this.maxSpawnDelay)) {
            this.delay = 0;

            int nearbyEntities = 0;
            boolean playerInRange = false;
            for (Player player : this.level.getPlayers().values()) {
                if (!player.isSpectator() && player.distanceSquared(this) <= this.requiredPlayerRange2) {
                    playerInRange = true;
                    break;
                }
            }
            if (playerInRange) {
                // Keep the original squared radius, including negative/custom range settings.
                double radius = this.requiredPlayerRadius;
                int minChunkX = (int) Math.floor(this.x - radius) >> 4;
                int minChunkZ = (int) Math.floor(this.z - radius) >> 4;
                // checkChunks() truncates negative fractions; creation can use floor instead.
                int maxChunkX = (int) (this.x + radius) >> 4;
                int maxChunkZ = (int) (this.z + radius) >> 4;
                long chunkCount = (long) (maxChunkX - minChunkX + 1) * (maxChunkZ - minChunkZ + 1);
                long[] loaded = chunkCount > MAX_PROBED_CHUNKS ? this.loadedChunkHashesIfSmaller(chunkCount) : null;
                if (loaded != null) {
                    // Large custom ranges must not probe millions of empty chunk coordinates.
                    for (long hash : loaded) {
                        int chunkX = Level.getHashX(hash);
                        int chunkZ = Level.getHashZ(hash);
                        if (chunkX >= minChunkX && chunkX <= maxChunkX && chunkZ >= minChunkZ && chunkZ <= maxChunkZ) {
                            nearbyEntities += this.countNearbyEntitiesInChunk(chunkX, chunkZ);
                        }
                    }
                } else {
                    for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
                        for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                            nearbyEntities += this.countNearbyEntitiesInChunk(chunkX, chunkZ);
                        }
                    }
                }
            }

            int amountToSpawn = minSpawnCount + Utils.nukkitRandom.nextBoundedInt(maxSpawnCount);
            for (int i = 0; i < amountToSpawn; i++) {
                if (playerInRange && nearbyEntities <= this.maxNearbyEntities) {
                    Position pos = new Position
                            (
                                    this.x + Utils.rand(-this.spawnRange, this.spawnRange),
                                    this.y,
                                    this.z + Utils.rand(-this.spawnRange, this.spawnRange),
                                    this.level
                            );
                    Block block = level.getBlock(pos);
                    // Mobs shouldn't spawn in walls, and they shouldn't retry to
                    if (
                            block.getId() != 0 && block.getId() != BlockID.SIGN_POST && block.getId() != BlockID.WALL_SIGN &&
                            !Block.isWater(block.getId()) &&
                            !Block.isLava(block.getId())
                    ) {
                        continue;
                    }

                    CreatureSpawnEvent ev = new CreatureSpawnEvent(this.entityId, pos, CreatureSpawnEvent.SpawnReason.SPAWNER, null);
                    level.getServer().getPluginManager().callEvent(ev);

                    if (ev.isCancelled()) {
                        continue;
                    }

                    Entity entity = Entity.createEntity(this.entityId, pos);
                    if (entity != null) {
                        if (entity instanceof EntityMob && pos.getLevel().getBlockLightAt(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ()) > 3) {
                            entity.close();
                            continue;
                        }
                        entity.spawnToAll();
                        nearbyEntities++;
                    }
                }
            }
        }

        return true;
    }

    private long[] loadedChunkHashesIfSmaller(long chunkCount) {
        var provider = this.level.getProvider();
        if (this.level.getClass() == Level.class && provider != null
                && (provider.getClass() == cn.nukkit.level.format.leveldb.LevelDBProvider.class
                || provider.getClass() == cn.nukkit.level.format.anvil.Anvil.class)) {
            return chunkCount > provider.getLoadedChunkCount() ? provider.getLoadedChunkHashes() : null;
        }
        Map<Long, ? extends FullChunk> loaded = this.level.getChunks();
        if (loaded == null || chunkCount <= loaded.size()) return null;
        return loaded.keySet().stream().mapToLong(Long::longValue).toArray();
    }

    private int countNearbyEntitiesInChunk(int chunkX, int chunkZ) {
        int count = 0;
        for (Entity entity : this.level.getChunkEntities(chunkX, chunkZ, false).values()) {
            if (entity instanceof BaseEntity && entity.distanceSquared(this) <= this.requiredPlayerRange2) {
                count++;
            }
        }
        return count;
    }

    @Override
    public void saveNBT() {
        super.saveNBT();

        this.namedTag.putInt(TAG_ENTITY_ID, this.entityId);
        this.namedTag.putString(TAG_ID, "MobSpawner");
        this.namedTag.putShort(TAG_SPAWN_RANGE, this.spawnRange);
        this.namedTag.putShort(TAG_MIN_SPAWN_DELAY, this.minSpawnDelay);
        this.namedTag.putShort(TAG_MAX_SPAWN_DELAY, this.maxSpawnDelay);
        this.namedTag.putShort(TAG_MAX_NEARBY_ENTITIES, this.maxNearbyEntities);
        this.namedTag.putShort(TAG_REQUIRED_PLAYER_RANGE, this.requiredPlayerRange);
        this.namedTag.putShort(TAG_MINIMUM_SPAWN_COUNT, this.minSpawnCount);
        this.namedTag.putShort(TAG_MAXIMUM_SPAWN_COUNT, this.maxSpawnCount);
    }

    @Override
    public CompoundTag getSpawnCompound() {
        return new CompoundTag()
                .putString(TAG_ID, BlockEntity.MOB_SPAWNER)
                .putInt(TAG_ENTITY_ID, this.entityId)
                .putInt(TAG_X, (int) this.x)
                .putInt(TAG_Y, (int) this.y)
                .putInt(TAG_Z, (int) this.z);
    }

    @Override
    public boolean isBlockEntityValid() {
        return level.getBlockIdAt((int) x, (int) y, (int) z) == Block.MONSTER_SPAWNER;
    }

    public void setSpawnEntityType(int entityId) {
        this.entityId = entityId;
        this.spawnToAll();
    }

    public int getSpawnEntityType() {
        return this.entityId;
    }

    public void setMinSpawnDelay(int minDelay) {
        if (minDelay > this.maxSpawnDelay) {
            return;
        }

        this.minSpawnDelay = minDelay;
    }

    public void setMaxSpawnDelay(int maxDelay) {
        if (this.minSpawnDelay > maxDelay) {
            return;
        }

        this.maxSpawnDelay = maxDelay;
    }

    public void setSpawnDelay(int minDelay, int maxDelay) {
        if (minDelay > maxDelay) {
            return;
        }

        this.minSpawnDelay = minDelay;
        this.maxSpawnDelay = maxDelay;
    }

    public void setRequiredPlayerRange(int range) {
        this.requiredPlayerRange = range;
        this.requiredPlayerRange2 = (int) Math.pow(this.requiredPlayerRange, 2);
        this.requiredPlayerRadius = Math.sqrt(this.requiredPlayerRange2);
    }

    public void setMaxNearbyEntities(int count) {
        this.maxNearbyEntities = count;
    }
}
