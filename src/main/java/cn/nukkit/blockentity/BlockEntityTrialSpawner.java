package cn.nukkit.blockentity;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockTrialSpawner;
import cn.nukkit.blockentity.trialspawner.*;
import cn.nukkit.entity.BaseEntity;
import cn.nukkit.entity.Entity;
import cn.nukkit.event.entity.CreatureSpawnEvent;
import cn.nukkit.item.Item;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.Position;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.network.protocol.LevelEventPacket;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.potion.Effect;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 试炼刷怪笼方块实体：玩家检测、怪物波次、奖励弹出与冷却状态机。
 * <p>
 * Trial spawner block entity: player detection, mob waves, reward ejection and the cooldown state machine.
 * The stage machine follows JE 26.4 {@code TrialSpawnerState#tickAndGetNext}; the NBT layout is the Bedrock schema.
 */
public class BlockEntityTrialSpawner extends BlockEntitySpawnable {

    public static final String TYPE = "TrialSpawner";

    private static final String TAG_SPAWN_DATA = "spawn_data";
    private static final String TAG_NORMAL_CONFIG = "normal_config";
    private static final String TAG_OMINOUS_CONFIG = "ominous_config";
    private static final String TAG_COOLDOWN_END_AT = "cooldown_end_at";
    private static final String TAG_NEXT_MOB_SPAWNS_AT = "next_mob_spawns_at";
    private static final String TAG_REQUIRED_PLAYER_RANGE = "required_player_range";
    private static final String TAG_CURRENT_MOBS = "current_mobs";
    private static final String TAG_REGISTERED_PLAYERS = "registered_players";
    private static final String TAG_RUNTIME_ID = "runtime_id";
    private static final String TAG_UNIQUE_ID_MOST = "unique_id_most";
    private static final String TAG_UNIQUE_ID_LEAST = "unique_id_least";
    private static final String TAG_SELECTED_LOOT_TABLE = "selected_loot_table";
    private static final String TAG_TOTAL_MOBS_SPAWNED = "total_mobs_spawned";
    private static final String TAG_UUID = "uuid";
    private static final String TAG_WEIGHT = "Weight";
    private static final String TAG_TYPE_ID = "TypeId";
    private static final String TAG_EQUIPMENT_LOOT_TABLE = "equipment_loot_table";
    private static final String TAG_DATA = "data";
    private static final String TAG_ENTITY = "entity";
    private static final String TAG_ID = "id";

    private static final String TAG_SPAWN_RANGE = "spawn_range";
    private static final String TAG_TOTAL_MOBS = "total_mobs";
    private static final String TAG_SIMULTANEOUS_MOBS = "simultaneous_mobs";
    private static final String TAG_TOTAL_MOBS_ADDED_PER_PLAYER = "total_mobs_added_per_player";
    private static final String TAG_SIMULTANEOUS_MOBS_ADDED_PER_PLAYER = "simultaneous_mobs_added_per_player";
    private static final String TAG_TICKS_BETWEEN_SPAWN = "ticks_between_spawn";
    private static final String TAG_TARGET_COOLDOWN_LENGTH = "target_cooldown_length";
    private static final String TAG_SPAWN_POTENTIALS = "spawn_potentials";
    private static final String TAG_LOOT_TABLES_TO_EJECT = "loot_tables_to_eject";
    private static final String TAG_ITEMS_TO_DROP_WHEN_OMINOUS = "items_to_drop_when_ominous";

    private static final int DETECT_PLAYER_SPAWN_BUFFER = 40;
    private static final int PLAYER_SCAN_PHASE = 20;
    private static final int MAX_MOB_TRACKING_DISTANCE = 47;
    private static final int DEFAULT_REQUIRED_PLAYER_RANGE = 14;
    private static final int EJECT_INTERVAL = 30;
    private static final int OPEN_SHUTTER_DELAY = 40;
    private static final float AMBIENT_SOUND_CHANCE = 0.02f;

    private static final RewardDropHelper EJECT_HELPER = new RewardDropHelper(
            LevelSoundEventPacket.SOUND_TRIAL_SPAWNER_EJECT_ITEM,
            LevelEventPacket.EVENT_PARTICLE_TRAIL_SPAWNER_EJECTING);

    // 不能带内联初始值：BlockEntity 的构造器会先回调 initBlockEntity()，随后才执行本类的字段初始化，
    // 内联初始值会把从 NBT 读出的状态整体覆盖回默认值。
    // No inline initialisers: BlockEntity's constructor invokes initBlockEntity() first and the field
    // initialisers run afterwards, which would overwrite everything loaded from NBT with defaults.
    private Map<Long, UUID> currentMobs;
    private RewardLedger registeredPlayers;
    private SpawnConfig normalConfig;
    private SpawnConfig ominousConfig;
    @Nullable
    private SpawnPotential spawnData;
    @Nullable
    private String selectedLootTable;
    private long cooldownEndAt;
    private long nextMobSpawnsAt;
    private int totalMobsSpawned;
    private int requiredPlayerRange;

    public BlockEntityTrialSpawner(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    @Override
    protected void initBlockEntity() {
        this.currentMobs = new LinkedHashMap<>();
        this.registeredPlayers = new RewardLedger();
        this.normalConfig = SpawnConfig.load(this.namedTag.getCompound(TAG_NORMAL_CONFIG), false);
        this.ominousConfig = SpawnConfig.load(this.namedTag.getCompound(TAG_OMINOUS_CONFIG), true);
        this.spawnData = SpawnPotential.load(this.namedTag.getCompound(TAG_SPAWN_DATA));
        this.selectedLootTable = readString(this.namedTag, TAG_SELECTED_LOOT_TABLE, null);
        this.cooldownEndAt = this.namedTag.getLong(TAG_COOLDOWN_END_AT);
        this.nextMobSpawnsAt = this.namedTag.getLong(TAG_NEXT_MOB_SPAWNS_AT);
        this.totalMobsSpawned = readInt(this.namedTag, TAG_TOTAL_MOBS_SPAWNED, 0);
        this.requiredPlayerRange = readInt(this.namedTag, TAG_REQUIRED_PLAYER_RANGE, DEFAULT_REQUIRED_PLAYER_RANGE);

        // 存档时间戳可能来自另一个时钟（旧进程的服务端刻、BDS 游戏刻），超过本时钟上限说明已失效，钳回当前刻。
        // Stored stamps may come from another clock; a value above this clock's upper bound is stale and clamped to now.
        long now = this.level.getCurrentTick();
        long maxSpawnDelay = Math.max(this.normalConfig.ticksBetweenSpawn, this.ominousConfig.ticksBetweenSpawn);
        long maxCooldown = Math.max(this.normalConfig.targetCooldownLength, this.ominousConfig.targetCooldownLength);
        if (this.nextMobSpawnsAt > now + maxSpawnDelay) {
            this.nextMobSpawnsAt = now;
        }
        if (this.cooldownEndAt > now + maxCooldown) {
            this.cooldownEndAt = now + maxCooldown;
        }

        for (CompoundTag entry : this.namedTag.getList(TAG_CURRENT_MOBS, CompoundTag.class).getAll()) {
            if (entry.contains(TAG_RUNTIME_ID) && entry.contains(TAG_UNIQUE_ID_MOST)) {
                this.currentMobs.put(entry.getLong(TAG_RUNTIME_ID),
                        new UUID(entry.getLong(TAG_UNIQUE_ID_MOST), entry.getLong(TAG_UNIQUE_ID_LEAST)));
            } else if (entry.contains(TAG_UUID)) {
                // 旧格式只存运行时 id，重启后 id 会被复用，无法校验 UUID。
                // The old format stored only the runtime id, which is reused after a restart.
                this.currentMobs.put(entry.getLong(TAG_UUID), null);
            }
        }
        for (CompoundTag entry : this.namedTag.getList(TAG_REGISTERED_PLAYERS, CompoundTag.class).getAll()) {
            this.registeredPlayers.add(entry.getLong(TAG_UUID));
        }

        this.scheduleUpdate();
        super.initBlockEntity();
    }

    @Override
    public boolean isBlockEntityValid() {
        if (this.getLevelBlock().getId() == Block.TRIAL_SPAWNER) {
            return true;
        }
        // 方块被替换时自关闭，避免僵尸方块实体留在区块映射里永不再 tick。
        // Close when the block is replaced, so a stale block entity does not linger in the chunk map.
        this.close();
        return false;
    }

    @Override
    public boolean onUpdate() {
        if (this.closed || this.level == null) {
            return false;
        }
        BlockTrialSpawner block = this.blockState();
        if (block == null) {
            return false;
        }

        // 时间戳会写进 NBT，必须用持久化的世界时钟：Server.getTick() 每次启动从 0 计数，重启后旧时间戳永远追不上。
        // The stamps are persisted to NBT, so they use the persistent world clock; Server.getTick() restarts from 0.
        long now = this.level.getCurrentTick();
        if (this.pruneCurrentMobs()) {
            // 追踪生物死亡或走远只是重置生成节奏，不是立刻补怪。
            // Losing a tracked mob only resets the spawn rhythm, it does not spawn a replacement immediately.
            this.nextMobSpawnsAt = now + this.activeConfig().ticksBetweenSpawn;
            this.setDirty();
        }

        TrialSpawnerState state = TrialSpawnerState.byOrdinal(block.getTrialSpawnerState());
        TrialSpawnerState next = this.tickState(state, now);
        if (next != state) {
            this.setState(block, next);
        }
        this.playAmbientSound(next);
        return true;
    }

    private TrialSpawnerState tickState(TrialSpawnerState state, long now) {
        SpawnConfig config = this.activeConfig();
        return switch (state) {
            case INACTIVE -> this.hasMobToSpawn() ? TrialSpawnerState.WAITING_FOR_PLAYERS : TrialSpawnerState.INACTIVE;
            case WAITING_FOR_PLAYERS -> this.tickWaitingForPlayers();
            case ACTIVE -> this.tickActive(config, now);
            case WAITING_FOR_REWARD_EJECTION -> this.tickWaitingForRewardEjection(config, now);
            case EJECTING_REWARD -> this.tickEjectingReward(config, now);
            case COOLDOWN -> this.tickCooldown(now);
        };
    }

    private TrialSpawnerState tickWaitingForPlayers() {
        if (!this.canSpawnInLevel()) {
            this.resetStatistics();
            return TrialSpawnerState.WAITING_FOR_PLAYERS;
        }
        if (!this.hasMobToSpawn()) {
            return TrialSpawnerState.INACTIVE;
        }
        this.tryDetectPlayers();
        return this.registeredPlayers.isEmpty() ? TrialSpawnerState.WAITING_FOR_PLAYERS : TrialSpawnerState.ACTIVE;
    }

    private TrialSpawnerState tickActive(SpawnConfig config, long now) {
        if (!this.canSpawnInLevel()) {
            this.resetStatistics();
            return TrialSpawnerState.WAITING_FOR_PLAYERS;
        }
        if (!this.hasMobToSpawn()) {
            return TrialSpawnerState.INACTIVE;
        }
        int additionalPlayers = Math.max(0, this.registeredPlayers.size() - 1);
        this.tryDetectPlayers();

        if (this.totalMobsSpawned >= config.calculateTargetTotalMobs(additionalPlayers)) {
            if (this.currentMobs.isEmpty()) {
                this.cooldownEndAt = now + config.targetCooldownLength;
                this.totalMobsSpawned = 0;
                this.nextMobSpawnsAt = 0L;
                this.setDirty();
                return TrialSpawnerState.WAITING_FOR_REWARD_EJECTION;
            }
        } else if (now >= this.nextMobSpawnsAt
                && this.currentMobs.size() < config.calculateTargetSimultaneousMobs(additionalPlayers)) {
            this.spawnMob(config, now);
        }
        return TrialSpawnerState.ACTIVE;
    }

    private TrialSpawnerState tickWaitingForRewardEjection(SpawnConfig config, long now) {
        if (now >= this.cooldownStartedAt(config) + OPEN_SHUTTER_DELAY) {
            this.level.addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_TRIAL_SPAWNER_OPEN_SHUTTER, 0);
            return TrialSpawnerState.EJECTING_REWARD;
        }
        return TrialSpawnerState.WAITING_FOR_REWARD_EJECTION;
    }

    private TrialSpawnerState tickEjectingReward(SpawnConfig config, long now) {
        if ((now - this.cooldownStartedAt(config)) % EJECT_INTERVAL != 0) {
            return TrialSpawnerState.EJECTING_REWARD;
        }
        if (this.registeredPlayers.isEmpty()) {
            this.level.addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_TRIAL_SPAWNER_CLOSE_SHUTTER, 0);
            this.selectedLootTable = null;
            this.setDirty();
            return TrialSpawnerState.COOLDOWN;
        }
        if (this.selectedLootTable == null) {
            this.selectedLootTable = config.pickLootTable(ThreadLocalRandom.current());
        }
        if (this.selectedLootTable != null) {
            for (Item item : TrialChamberLoot.roll(this.selectedLootTable, ThreadLocalRandom.current())) {
                EJECT_HELPER.drop(this.level, this, item);
            }
        }
        // 每弹一次消耗一名参战玩家，弹出件数等于参战人数。
        // Each ejection consumes one registered player, so drops equal participants.
        this.registeredPlayers.removeOldest();
        this.setDirty();
        return TrialSpawnerState.EJECTING_REWARD;
    }

    private TrialSpawnerState tickCooldown(long now) {
        this.tryDetectPlayers();
        if (!this.registeredPlayers.isEmpty()) {
            this.totalMobsSpawned = 0;
            this.nextMobSpawnsAt = 0L;
            this.setDirty();
            return TrialSpawnerState.ACTIVE;
        }
        if (now >= this.cooldownEndAt) {
            this.removeOminous();
            this.reset();
            return TrialSpawnerState.WAITING_FOR_PLAYERS;
        }
        return TrialSpawnerState.COOLDOWN;
    }

    private void tryDetectPlayers() {
        long now = this.level.getCurrentTick();
        if ((this.positionHash() + now) % PLAYER_SCAN_PHASE != 0) {
            return;
        }
        TrialSpawnerState state = this.state();
        if (state == TrialSpawnerState.COOLDOWN && this.isOminous()) {
            return;
        }

        List<Player> inSight = RewardPlayerDetector.detect(this.level, this, this.requiredPlayerRange, true, false);
        boolean becameOminous = this.tryBecomeOminous(inSight);
        if (state == TrialSpawnerState.COOLDOWN && !becameOminous) {
            return;
        }

        // 第一次只认有视线的玩家，之后补人不再要求视线。
        // The first scan requires line of sight; later additions do not.
        List<Player> found = this.registeredPlayers.isEmpty()
                ? inSight
                : RewardPlayerDetector.detect(this.level, this, this.requiredPlayerRange, false, false);
        if (!this.addPlayers(found)) {
            return;
        }
        this.nextMobSpawnsAt = Math.max(now + DETECT_PLAYER_SPAWN_BUFFER, this.nextMobSpawnsAt);
        if (!becameOminous) {
            this.levelEvent(this.isOminous()
                            ? LevelEventPacket.EVENT_PARTICLE_TRIAL_SPAWNER_DETECTION_CHARGED
                            : LevelEventPacket.EVENT_PARTICLE_TRAIL_SPAWNER_DETECTION,
                    this.registeredPlayers.size());
        }
        this.setDirty();
    }

    private boolean tryBecomeOminous(List<Player> inSight) {
        if (this.isOminous() || inSight.isEmpty()) {
            return false;
        }
        Player player = this.findPlayerWithOminousEffect(inSight);
        if (player == null) {
            return false;
        }
        if (player.hasEffect(Effect.BAD_OMEN)) {
            this.transformBadOmenIntoTrialOmen(player);
        }
        this.applyOminous();
        return true;
    }

    @Nullable
    private Player findPlayerWithOminousEffect(List<Player> players) {
        Player badOmenPlayer = null;
        for (Player player : players) {
            if (player.hasEffect(Effect.TRIAL_OMEN)) {
                return player;
            }
            if (player.hasEffect(Effect.BAD_OMEN)) {
                badOmenPlayer = player;
            }
        }
        return badOmenPlayer;
    }

    private void transformBadOmenIntoTrialOmen(Player player) {
        Effect badOmen = player.getEffect(Effect.BAD_OMEN);
        if (badOmen == null) {
            return;
        }
        int duration = 18000 * (badOmen.getAmplifier() + 1);
        player.removeEffect(Effect.BAD_OMEN);
        player.addEffect(Effect.getEffect(Effect.TRIAL_OMEN).clone().setDuration(duration).setAmplifier(0));
    }

    private boolean addPlayers(List<Player> players) {
        boolean changed = false;
        for (Player player : players) {
            changed |= this.registeredPlayers.add(playerId(player));
        }
        return changed;
    }

    private void applyOminous() {
        BlockTrialSpawner block = this.blockState();
        if (block == null || block.isOminous()) {
            return;
        }
        block.setOminous(true);
        this.level.setBlock(block, block, false, true);
        this.levelEvent(LevelEventPacket.EVENT_PARTICLE_TRIAL_SPAWNER_BECOME_CHARGED, 0);
        this.level.addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_TRAIL_SPAWNER_CHARGE_ACTIVATE, 0);
        this.resetAfterBecomingOminous();
        this.spawnToAll();
        this.setDirty();
    }

    private void removeOminous() {
        BlockTrialSpawner block = this.blockState();
        if (block == null || !block.isOminous()) {
            return;
        }
        block.setOminous(false);
        this.level.setBlock(block, block, false, true);
        this.spawnToAll();
        this.setDirty();
    }

    /**
     * 转为预兆时清空当前生物并重置统计；预兆喷发物（OminousItemSpawner）本轮不实现，cooldown_end_at 不复用为计时器。
     * <p>
     * Becoming ominous discards tracked mobs and resets counters. Ominous item eruption (OminousItemSpawner)
     * is out of scope, so cooldown_end_at is not reused as its timer.
     */
    private void resetAfterBecomingOminous() {
        for (Map.Entry<Long, UUID> entry : new ArrayList<>(this.currentMobs.entrySet())) {
            Entity entity = this.level.getEntity(entry.getKey());
            if (entity == null) {
                continue;
            }
            if (entry.getValue() != null && !entry.getValue().equals(entity.getUniqueId())) {
                continue;
            }
            this.levelEvent(entity, LevelEventPacket.EVENT_PARTICLE_TRAIL_SPAWNER_SPAWNING, 0);
            entity.close();
        }
        this.currentMobs.clear();
        if (!this.ominousConfig.spawnPotentials.isEmpty()) {
            this.spawnData = null;
        }
        this.totalMobsSpawned = 0;
        this.nextMobSpawnsAt = this.level.getCurrentTick() + this.ominousConfig.ticksBetweenSpawn;
        this.setDirty();
    }

    private void reset() {
        this.currentMobs.clear();
        this.spawnData = null;
        this.selectedLootTable = null;
        this.resetStatistics();
        this.setDirty();
    }

    /**
     * 只有确实改了持久化字段才标脏，否则关闭 doMobSpawning 的服务器会每 tick 重写区块。
     * <p>
     * Only mark the chunk dirty when a persisted field really changed, otherwise it rewrites every tick.
     */
    private void resetStatistics() {
        boolean changed = !this.registeredPlayers.isEmpty()
                || this.totalMobsSpawned != 0
                || this.nextMobSpawnsAt != 0L
                || this.cooldownEndAt != 0L;
        this.registeredPlayers.clear();
        this.totalMobsSpawned = 0;
        this.nextMobSpawnsAt = 0L;
        this.cooldownEndAt = 0L;
        if (changed) {
            this.setDirty();
        }
    }

    private void spawnMob(SpawnConfig config, long now) {
        Entity entity = this.trySpawnMob(config);
        if (entity == null) {
            return;
        }
        this.currentMobs.put(entity.getId(), entity.getUniqueId());
        this.totalMobsSpawned++;
        this.nextMobSpawnsAt = now + config.ticksBetweenSpawn;
        SpawnPotential next = SpawnPotential.pick(config.spawnPotentials, ThreadLocalRandom.current());
        if (next != null) {
            this.spawnData = next;
        }
        this.setDirty();
    }

    @Nullable
    private Entity trySpawnMob(SpawnConfig config) {
        SpawnPotential potential = this.getOrCreateNextSpawn();
        if (potential == null || potential.typeId == null) {
            return null;
        }
        Random random = ThreadLocalRandom.current();
        double x = this.x + (random.nextDouble() - random.nextDouble()) * config.spawnRange + 0.5;
        double y = this.y + random.nextInt(3) - 1;
        double z = this.z + (random.nextDouble() - random.nextDouble()) * config.spawnRange + 0.5;
        if (this.isBlocked(x, y, z)) {
            return null;
        }
        Vector3 spawnPos = new Vector3(x, y, z);
        Vector3 center = new Vector3(this.x + 0.5, this.y + 0.5, this.z + 0.5);
        if (!RewardPlayerDetector.hasLineOfSight(this.level, center, spawnPos)) {
            return null;
        }

        Position position = new Position(x, y, z, this.level);
        Entity entity = Entity.createEntity(potential.typeId, position);
        if (entity == null) {
            return null;
        }
        CreatureSpawnEvent event = new CreatureSpawnEvent(entity.getNetworkId(), position,
                CreatureSpawnEvent.SpawnReason.SPAWNER, null);
        this.level.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            entity.close();
            return null;
        }
        // 本波生物必须留到本轮结束，否则玩家走远后按普通 despawn 消失，波次会被当成已完成。
        // Trial-spawner mobs must survive the whole wave, or a normal despawn would count it as cleared.
        if (entity instanceof BaseEntity base) {
            base.setPersistent(true);
        }
        entity.spawnToAll();

        int flame = this.isOminous() ? 1 : 0;
        this.levelEvent(LevelEventPacket.EVENT_PARTICLE_TRAIL_SPAWNER_SPAWNING, flame);
        this.levelEvent(spawnPos, LevelEventPacket.EVENT_PARTICLE_TRAIL_SPAWNER_SPAWNING, flame);
        this.level.addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_TRIAL_SPAWNER_SPAWN_MOB, 0, potential.typeId, false, false);
        return entity;
    }

    /**
     * MOT 没有实体包围盒预检，退化为“脚部与头部所在方块不可站人”。
     * <p>
     * MOT has no pre-spawn AABB collision probe, so this degrades to "feet and head blocks are not solid".
     */
    private boolean isBlocked(double x, double y, double z) {
        int blockX = (int) Math.floor(x);
        int blockY = (int) Math.floor(y);
        int blockZ = (int) Math.floor(z);
        return this.level.getBlock(blockX, blockY, blockZ).isSolid()
                || this.level.getBlock(blockX, blockY + 1, blockZ).isSolid();
    }

    private boolean pruneCurrentMobs() {
        boolean removed = false;
        Iterator<Map.Entry<Long, UUID>> iterator = this.currentMobs.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Long, UUID> entry = iterator.next();
            if (this.shouldUntrack(entry.getKey(), entry.getValue())) {
                iterator.remove();
                removed = true;
            }
        }
        return removed;
    }

    private boolean shouldUntrack(long mobId, @Nullable UUID uniqueId) {
        Entity entity = this.level.getEntity(mobId);
        if (entity == null
                || entity.isClosed()
                || !entity.isAlive()
                || entity.getLevel() != this.level
                || entity.distanceSquared(this) > MAX_MOB_TRACKING_DISTANCE * MAX_MOB_TRACKING_DISTANCE) {
            return true;
        }
        // 运行时 id 会被复用：UUID 不一致说明原怪已不在，新实体不能算进这一波。
        // Runtime ids are reused: a mismatched UUID means the original mob is gone.
        return uniqueId != null && !uniqueId.equals(entity.getUniqueId());
    }

    private void playAmbientSound(TrialSpawnerState state) {
        if (!state.isCapableOfSpawning() || ThreadLocalRandom.current().nextFloat() >= AMBIENT_SOUND_CHANCE) {
            return;
        }
        this.level.addLevelSoundEvent(this, this.isOminous()
                ? LevelSoundEventPacket.SOUND_TRAIL_SPAWNER_AMBIENT_OMINOUS
                : LevelSoundEventPacket.SOUND_TRIAL_SPAWNER_AMBIENT, 0);
    }

    private void setState(BlockTrialSpawner block, TrialSpawnerState state) {
        if (block.getTrialSpawnerState() == state.ordinal()) {
            return;
        }
        block.setTrialSpawnerState(state.ordinal());
        this.level.setBlock(block, block, false, true);
        this.spawnToAll();
        this.setDirty();
    }

    private void levelEvent(Vector3 pos, int eventId, int data) {
        LevelEventPacket packet = new LevelEventPacket();
        packet.evid = eventId;
        packet.x = (float) (pos.getX() + 0.5);
        packet.y = (float) (pos.getY() + 0.5);
        packet.z = (float) (pos.getZ() + 0.5);
        packet.data = data;
        this.level.addChunkPacket(pos.getFloorX() >> 4, pos.getFloorZ() >> 4, packet);
    }

    private void levelEvent(int eventId, int data) {
        this.levelEvent(this, eventId, data);
    }

    private long cooldownStartedAt(SpawnConfig config) {
        return this.cooldownEndAt - config.targetCooldownLength;
    }

    @Nullable
    private TrialSpawnerState state() {
        BlockTrialSpawner block = this.blockState();
        return block == null ? null : TrialSpawnerState.byOrdinal(block.getTrialSpawnerState());
    }

    @Nullable
    private BlockTrialSpawner blockState() {
        Block block = this.getLevelBlock();
        return block instanceof BlockTrialSpawner ? (BlockTrialSpawner) block : null;
    }

    public boolean isOminous() {
        BlockTrialSpawner block = this.blockState();
        return block != null && block.isOminous();
    }

    private SpawnConfig activeConfig() {
        return this.isOminous() ? this.ominousConfig : this.normalConfig;
    }

    private boolean hasMobToSpawn() {
        SpawnPotential potential = this.getOrCreateNextSpawn();
        return potential != null && potential.typeId != null;
    }

    @Nullable
    private SpawnPotential getOrCreateNextSpawn() {
        if (this.spawnData == null) {
            this.spawnData = SpawnPotential.pick(this.activeConfig().spawnPotentials, ThreadLocalRandom.current());
            if (this.spawnData != null) {
                this.setDirty();
            }
        }
        return this.spawnData;
    }

    private boolean canSpawnInLevel() {
        return this.level.getGameRules().getBoolean(GameRule.DO_MOB_SPAWNING)
                && this.level.getServer().getDifficulty() != 0; // 0 == PEACEFUL
    }

    private long positionHash() {
        return ((long) this.getFloorX() * 3129871L) ^ ((long) this.getFloorZ() * 116129781L) ^ this.getFloorY();
    }

    private static long playerId(Player player) {
        UUID uuid = player.getUniqueId();
        return uuid.getMostSignificantBits() ^ uuid.getLeastSignificantBits();
    }

    @Override
    public void saveNBT() {
        super.saveNBT();

        if (this.spawnData != null) {
            this.namedTag.putCompound(TAG_SPAWN_DATA, this.spawnData.save());
        } else {
            this.namedTag.remove(TAG_SPAWN_DATA);
        }
        this.namedTag.putCompound(TAG_NORMAL_CONFIG, this.normalConfig.save());
        this.namedTag.putCompound(TAG_OMINOUS_CONFIG, this.ominousConfig.save());
        this.namedTag.putLong(TAG_COOLDOWN_END_AT, this.cooldownEndAt);
        this.namedTag.putLong(TAG_NEXT_MOB_SPAWNS_AT, this.nextMobSpawnsAt);
        this.namedTag.putInt(TAG_REQUIRED_PLAYER_RANGE, this.requiredPlayerRange);
        this.namedTag.putInt(TAG_TOTAL_MOBS_SPAWNED, this.totalMobsSpawned);
        if (this.selectedLootTable != null) {
            this.namedTag.putString(TAG_SELECTED_LOOT_TABLE, this.selectedLootTable);
        } else {
            this.namedTag.remove(TAG_SELECTED_LOOT_TABLE);
        }

        ListTag<CompoundTag> mobs = new ListTag<>();
        for (Map.Entry<Long, UUID> entry : this.currentMobs.entrySet()) {
            CompoundTag mob = new CompoundTag().putLong(TAG_RUNTIME_ID, entry.getKey());
            UUID uniqueId = entry.getValue();
            if (uniqueId != null) {
                mob.putLong(TAG_UNIQUE_ID_MOST, uniqueId.getMostSignificantBits());
                mob.putLong(TAG_UNIQUE_ID_LEAST, uniqueId.getLeastSignificantBits());
            }
            mobs.add(mob);
        }
        this.namedTag.putList(TAG_CURRENT_MOBS, mobs);

        ListTag<CompoundTag> players = new ListTag<>();
        for (long playerId : this.registeredPlayers.ids()) {
            players.add(new CompoundTag().putLong(TAG_UUID, playerId));
        }
        this.namedTag.putList(TAG_REGISTERED_PLAYERS, players);
    }

    @Override
    public CompoundTag getSpawnCompound() {
        CompoundTag tag = new CompoundTag()
                .putString(TAG_ID, TYPE)
                .putInt("x", (int) this.x)
                .putInt("y", (int) this.y)
                .putInt("z", (int) this.z);
        if (this.spawnData != null) {
            tag.putCompound(TAG_SPAWN_DATA, this.spawnData.save());
        }
        if (this.state() == TrialSpawnerState.ACTIVE) {
            tag.putLong(TAG_NEXT_MOB_SPAWNS_AT, this.nextMobSpawnsAt);
        }
        return tag;
    }

    private static int readInt(CompoundTag tag, String name, int fallback) {
        return tag.containsInt(name) ? tag.getInt(name) : fallback;
    }

    private static float readFloat(CompoundTag tag, String name, float fallback) {
        return tag.containsFloat(name) ? tag.getFloat(name) : fallback;
    }

    @Nullable
    private static String readString(CompoundTag tag, String name, @Nullable String fallback) {
        return tag.containsString(name) ? tag.getString(name) : fallback;
    }

    /**
     * 一组刷怪配置（normal_config / ominous_config），缺省字段按 Bedrock 默认值补齐。
     * <p>
     * One spawn configuration (normal_config / ominous_config); missing fields use the Bedrock defaults.
     */
    public static final class SpawnConfig {

        private int spawnRange = 4;
        private float totalMobs = 6;
        private float simultaneousMobs = 2;
        private float totalMobsAddedPerPlayer = 2;
        private float simultaneousMobsAddedPerPlayer = 1;
        // 原版结构写 20；JE 代码默认 40，这里取 Bedrock 口径。
        // Vanilla structures write 20; JE code defaults to 40, the Bedrock value is used here.
        private int ticksBetweenSpawn = 20;
        private int targetCooldownLength = 36000;
        private String itemsToDropWhenOminous = "loot_tables/spawners/trial_chamber/items_to_drop_when_ominous.json";
        private final List<SpawnPotential> spawnPotentials = new ArrayList<>();
        private final List<WeightedTable> lootTablesToEject = new ArrayList<>();

        private SpawnConfig(boolean ominous) {
            this.addDefaultLootTables(ominous);
        }

        static SpawnConfig load(CompoundTag tag, boolean ominous) {
            SpawnConfig config = new SpawnConfig(ominous);
            config.spawnRange = Math.max(1, readInt(tag, TAG_SPAWN_RANGE, config.spawnRange));
            config.totalMobs = Math.max(0, readFloat(tag, TAG_TOTAL_MOBS, config.totalMobs));
            config.simultaneousMobs = Math.max(0, readFloat(tag, TAG_SIMULTANEOUS_MOBS, config.simultaneousMobs));
            config.totalMobsAddedPerPlayer = Math.max(0, readFloat(tag, TAG_TOTAL_MOBS_ADDED_PER_PLAYER, config.totalMobsAddedPerPlayer));
            config.simultaneousMobsAddedPerPlayer = Math.max(0, readFloat(tag, TAG_SIMULTANEOUS_MOBS_ADDED_PER_PLAYER, config.simultaneousMobsAddedPerPlayer));
            config.ticksBetweenSpawn = Math.max(1, readInt(tag, TAG_TICKS_BETWEEN_SPAWN, config.ticksBetweenSpawn));
            config.targetCooldownLength = Math.max(0, readInt(tag, TAG_TARGET_COOLDOWN_LENGTH, config.targetCooldownLength));
            config.itemsToDropWhenOminous = readString(tag, TAG_ITEMS_TO_DROP_WHEN_OMINOUS, config.itemsToDropWhenOminous);

            for (CompoundTag entry : tag.getList(TAG_SPAWN_POTENTIALS, CompoundTag.class).getAll()) {
                SpawnPotential potential = SpawnPotential.load(entry);
                if (potential != null) {
                    config.spawnPotentials.add(potential);
                }
            }
            ListTag<CompoundTag> lootTables = tag.getList(TAG_LOOT_TABLES_TO_EJECT, CompoundTag.class);
            // 显式空列表表示“无奖励”，不能回退到默认表；只有字段缺失才保留构造器写入的默认值。
            // An explicitly empty list means "no rewards" and must not fall back to the defaults;
            // only a missing field keeps the constructor's defaults.
            if (tag.contains(TAG_LOOT_TABLES_TO_EJECT)) {
                config.lootTablesToEject.clear();
                for (CompoundTag entry : lootTables.getAll()) {
                    String tableId = readString(entry, TAG_DATA, null);
                    if (tableId != null) {
                        config.lootTablesToEject.add(new WeightedTable(readInt(entry, "weight", 1), tableId));
                    }
                }
            }
            return config;
        }

        private void addDefaultLootTables(boolean ominous) {
            if (ominous) {
                this.lootTablesToEject.add(new WeightedTable(1, TrialChamberLoot.OMINOUS_TRIAL_CHAMBER_CONSUMABLES));
                this.lootTablesToEject.add(new WeightedTable(1, TrialChamberLoot.OMINOUS_TRIAL_CHAMBER_KEY));
            } else {
                this.lootTablesToEject.add(new WeightedTable(1, TrialChamberLoot.TRIAL_CHAMBER_CONSUMABLES));
                this.lootTablesToEject.add(new WeightedTable(1, TrialChamberLoot.TRIAL_CHAMBER_KEY));
            }
        }

        public int calculateTargetTotalMobs(int additionalPlayers) {
            return (int) Math.floor(this.totalMobs + this.totalMobsAddedPerPlayer * additionalPlayers);
        }

        public int calculateTargetSimultaneousMobs(int additionalPlayers) {
            return (int) Math.floor(this.simultaneousMobs + this.simultaneousMobsAddedPerPlayer * additionalPlayers);
        }

        @Nullable
        public String pickLootTable(Random random) {
            if (this.lootTablesToEject.isEmpty()) {
                return null;
            }
            int total = 0;
            for (WeightedTable table : this.lootTablesToEject) {
                total += Math.max(1, table.weight());
            }
            int roll = random.nextInt(total);
            for (WeightedTable table : this.lootTablesToEject) {
                roll -= Math.max(1, table.weight());
                if (roll < 0) {
                    return table.tableId();
                }
            }
            return null;
        }

        CompoundTag save() {
            CompoundTag tag = new CompoundTag()
                    .putInt(TAG_SPAWN_RANGE, this.spawnRange)
                    .putFloat(TAG_TOTAL_MOBS, this.totalMobs)
                    .putFloat(TAG_SIMULTANEOUS_MOBS, this.simultaneousMobs)
                    .putFloat(TAG_TOTAL_MOBS_ADDED_PER_PLAYER, this.totalMobsAddedPerPlayer)
                    .putFloat(TAG_SIMULTANEOUS_MOBS_ADDED_PER_PLAYER, this.simultaneousMobsAddedPerPlayer)
                    .putInt(TAG_TICKS_BETWEEN_SPAWN, this.ticksBetweenSpawn)
                    .putInt(TAG_TARGET_COOLDOWN_LENGTH, this.targetCooldownLength)
                    .putString(TAG_ITEMS_TO_DROP_WHEN_OMINOUS, this.itemsToDropWhenOminous);
            ListTag<CompoundTag> potentials = new ListTag<>();
            for (SpawnPotential potential : this.spawnPotentials) {
                potentials.add(potential.save());
            }
            tag.putList(TAG_SPAWN_POTENTIALS, potentials);
            ListTag<CompoundTag> lootTables = new ListTag<>();
            for (WeightedTable table : this.lootTablesToEject) {
                lootTables.add(new CompoundTag().putInt("weight", table.weight()).putString(TAG_DATA, table.tableId()));
            }
            tag.putList(TAG_LOOT_TABLES_TO_EJECT, lootTables);
            return tag;
        }
    }

    private record WeightedTable(int weight, String tableId) {
    }

    /**
     * 一次生成候选：Bedrock 存 Weight/TypeId，JE 导出的结构写成 data.entity.id，读取时两种都接受。
     * <p>
     * One spawn candidate: Bedrock stores Weight/TypeId while JE-exported structures nest data.entity.id;
     * both shapes are accepted on load.
     */
    public static final class SpawnPotential {

        @Nullable
        private String typeId;
        private int weight = 1;
        @Nullable
        private String equipmentLootTable;

        @Nullable
        static SpawnPotential load(CompoundTag tag) {
            String typeId = readString(tag, TAG_TYPE_ID, null);
            if (typeId == null && tag.containsCompound(TAG_DATA)) {
                CompoundTag data = tag.getCompound(TAG_DATA);
                if (data.containsCompound(TAG_ENTITY)) {
                    typeId = readString(data.getCompound(TAG_ENTITY), TAG_ID, null);
                }
            }
            if (typeId == null) {
                return null;
            }
            SpawnPotential potential = new SpawnPotential();
            potential.typeId = typeId;
            potential.weight = Math.max(1, readInt(tag, TAG_WEIGHT, 1));
            potential.equipmentLootTable = readString(tag, TAG_EQUIPMENT_LOOT_TABLE, null);
            return potential;
        }

        @Nullable
        static SpawnPotential pick(List<SpawnPotential> potentials, Random random) {
            if (potentials.isEmpty()) {
                return null;
            }
            int total = 0;
            for (SpawnPotential potential : potentials) {
                total += potential.weight;
            }
            int roll = random.nextInt(total);
            for (SpawnPotential potential : potentials) {
                roll -= potential.weight;
                if (roll < 0) {
                    return potential;
                }
            }
            return potentials.get(potentials.size() - 1);
        }

        CompoundTag save() {
            CompoundTag tag = new CompoundTag()
                    .putInt(TAG_WEIGHT, this.weight)
                    .putString(TAG_TYPE_ID, this.typeId);
            if (this.equipmentLootTable != null) {
                tag.putString(TAG_EQUIPMENT_LOOT_TABLE, this.equipmentLootTable);
            }
            return tag;
        }
    }
}
