package cn.nukkit.entity.mob.enderdragon;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.blockentity.BlockEntityEndGateway;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.item.EntityEndCrystal;
import cn.nukkit.entity.mob.EntityEnderDragon;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.level.ChunkLoader;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.level.Sound;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseLevelProvider;
import cn.nukkit.level.format.leveldb.LevelDBProvider;
import cn.nukkit.level.generator.object.end.ObjectEndGateway;
import cn.nukkit.level.generator.object.end.ObjectEndPodium;
import cn.nukkit.level.particle.GenericParticle;
import cn.nukkit.level.particle.Particle;
import cn.nukkit.math.*;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;

import java.io.IOException;
import java.nio.ByteOrder;
import java.util.*;

/**
 * 管理末影龙战斗状态、观众血条与竞技场区块。
 * <p>
 * Manages Ender Dragon fight state, audience boss bars, and arena chunks.
 */
public final class EnderDragonFight implements ChunkLoader {

    private static final byte[] WORLD_KEY = "ender_dragon_fight".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    private static final int ARENA_CHUNK_RADIUS = 8;
    private static final int CHUNK_LOADS_PER_TICK = 9;
    private static final int AUDIENCE_RADIUS = 192;
    private static final int BOSS_BAR_RANGE = 125;
    private static final int AUDIENCE_UPDATE_INTERVAL = 20;
    private static final int DRAGON_RETRY_INTERVAL = 1200;
    private static final int GATEWAY_COUNT = 20;
    private static final int PILLAR_INTERVAL = 40;

    private final Level level;
    private final Server server;
    private final DragonPillars pillars;
    private final int loaderId;
    private final List<Long> registeredChunks = new ArrayList<>();
    private final DragonBossBars bossBars = new DragonBossBars();
    private boolean dragonKilled;
    private boolean previouslyKilled;
    private boolean dragonSeen;
    private boolean needsStateScanning = true;
    private boolean pendingFirstEgg;
    private boolean saveDeferred;
    private boolean loaderRegistered;
    private boolean exitPortalLocationSet;
    private int ticksSinceDragonSeen;
    private int scanCursor;
    private int remainingChunkLoads;
    private long audienceUpdateTick;
    private int portalX;
    private int portalY;
    private int portalZ;
    private UUID dragonUuid;
    private UUID killedDragonUuid;
    private EntityEnderDragon activeDragon;
    private boolean arenaReady;
    private int crystalCount;
    private int crystalTicks;
    private final List<Integer> gateways = new ArrayList<>();
    private final List<UUID> respawnCrystals = new ArrayList<>();
    private final Set<UUID> consumedCrystals = new HashSet<>();
    private DragonRespawnStage respawnStage;
    private int respawnTime;
    private int pillarsToCheck;

    public boolean isArenaReady() {
        return this.arenaReady;
    }

    public static boolean isInFlightArea(Vector3 position) {
        // 外圈区块留给龙的碰撞箱和方块更新。 / Reserve the outer ring for hitboxes and block updates.
        int limit = (ARENA_CHUNK_RADIUS - 1) * 16;
        return Math.abs(position.x) <= limit && Math.abs(position.z) <= limit;
    }

    public int aliveCrystals() {
        return this.crystalCount;
    }

    // 无人观战时也可能生成柱子，此时战斗尚未注册为区块加载器。
    // Pillars can generate without spectators, before the fight registers as a chunk loader.
    public void beforeChunkPopulateEvent(FullChunk chunk) {
        if (chunk.isGenerated() && chunk.isPopulated()) {
            this.pillars.populate(chunk);
        }
    }

    private void updateCrystalCount() {
        this.crystalCount = this.pillars.countCrystals();
        this.crystalTicks = 100;
    }

    public void onCrystalDestroyed(EntityEndCrystal crystal, EntityDamageEvent source) {
        if (this.respawnStage != null && this.respawnCrystals.contains(crystal.getUniqueId())) {
            this.abortRespawn();
            return;
        }
        this.updateCrystalCount();
        if (this.activeDragon != null) {
            this.activeDragon.onCrystalDestroyed(crystal, source);
        }
    }

    public EnderDragonFight(Level level) {
        this.level = level;
        this.server = level.getServer();
        this.pillars = new DragonPillars(level);
        this.loaderId = Level.generateChunkLoaderId(this);
        for (int i = 0; i < GATEWAY_COUNT; i++) {
            this.gateways.add(i);
        }
        Collections.shuffle(this.gateways, new Random(level.getSeed()));
        this.readState();
    }

    public void tick() {
        if (this.saveDeferred) {
            this.save();
        }
        if (this.level.getProvider() == null || this.level.getPlayers().values().stream().noneMatch(this::isFightPlayer)) {
            this.arenaReady = false;
            this.audienceUpdateTick = 0;
            this.bossBars.hideAll(this.getDragonId());
            this.unregisterArenaLoader();
            return;
        }
        this.registerArenaLoader();
        if (!this.arenaReady) {
            if (!this.prepareArena()) {
                return;
            }
            this.arenaReady = true;
            // 仪式中断时部分柱子可能已卸载。 / Some pillars may have been unloaded when the ritual was aborted.
            if (this.previouslyKilled && this.respawnStage == null) {
                this.pillars.clearRespawnProtection();
            }
        }
        if (this.needsStateScanning) {
            this.scanState();
            this.needsStateScanning = false;
            if (this.pendingFirstEgg) {
                this.save();
            }
            // 旧存档的出口位置在扫描后才确定，玩家可能已经摆好了水晶。
            // Crystals may already be in place before a legacy portal is located.
            this.tryRespawn();
        }
        if (this.respawnStage != null) {
            this.tickRespawn();
            return;
        }
        if (!this.dragonKilled) {
            this.tickDragon();
        }
    }

    private void tickDragon() {
        if (--this.crystalTicks <= 0) {
            this.updateCrystalCount();
        }
        if (this.activeDragon != null && (this.activeDragon.isClosed() || !this.activeDragon.isAlive())) {
            this.onDragonClosed(this.activeDragon);
        }
        if (this.activeDragon == null && (!this.dragonSeen || ++this.ticksSinceDragonSeen >= DRAGON_RETRY_INTERVAL)) {
            this.findOrCreateDragon();
        }
        if (this.activeDragon != null && (this.audienceUpdateTick == 0 || this.level.getCurrentTick() - this.audienceUpdateTick >= AUDIENCE_UPDATE_INTERVAL)) {
            this.updateBossBarViewers();
            this.audienceUpdateTick = this.level.getCurrentTick();
        }
    }

    public void updateDragon(EntityEnderDragon dragon) {
        if (dragon != this.activeDragon || this.dragonKilled) {
            return;
        }
        this.bossBars.updateHealth(dragon);
    }

    public void close() {
        this.bossBars.hideAll(this.getDragonId());
        this.unregisterArenaLoader();
    }

    public void onDragonKilled(EntityEnderDragon dragon) {
        if (this.dragonKilled || dragon != this.activeDragon || !dragon.getUniqueId().equals(this.dragonUuid)) {
            return;
        }
        boolean firstKill = !this.previouslyKilled;
        this.dragonKilled = true;
        this.previouslyKilled = true;
        this.dragonSeen = true;
        this.killedDragonUuid = this.dragonUuid;
        this.dragonUuid = null;
        this.activeDragon = null;
        this.ticksSinceDragonSeen = 0;
        this.spawnExitPortal(true);
        if (firstKill) {
            this.level.setBlockAt(this.portalX, this.portalY + 4, this.portalZ, Block.DRAGON_EGG);
            this.pendingFirstEgg = this.level.getProvider() instanceof LevelDBProvider;
        }
        this.bossBars.hideAll(dragon.getId());
        this.spawnNewGateway();
        this.save();
    }

    // 首杀标记先写入，龙蛋所在区块提交后再清除，避免读档时复制已取走的龙蛋。
    // Retire the first-kill marker only after the egg chunk commits, so collected eggs stay collected.
    private void commitFirstEgg(LevelDBProvider provider) throws IOException {
        int cx = this.portalX >> 4;
        int cz = this.portalZ >> 4;
        FullChunk chunk = this.level.getChunk(cx, cz);
        if (chunk == null || !chunk.isGenerated()) {
            return;
        }
        provider.saveChunkSync(cx, cz, chunk);
        this.pendingFirstEgg = false;
        provider.writeWorldKey(WORLD_KEY, NBTIO.write(this.writeState(), ByteOrder.LITTLE_ENDIAN));
    }

    private static Vector3 gatewayPosition(int index) {
        double angle = 2 * Math.PI * index / GATEWAY_COUNT;
        return new Vector3(Math.floor(96 * Math.cos(angle)), 75, Math.floor(96 * Math.sin(angle)));
    }

    private void spawnNewGateway() {
        if (this.gateways.isEmpty()) {
            return;
        }
        int index = this.gateways.get(this.gateways.size() - 1);
        Vector3 position = gatewayPosition(index);
        if (new ObjectEndGateway().generate(this.level, new NukkitRandom(this.level.getSeed()), position)) {
            this.gateways.remove(this.gateways.size() - 1);
            this.level.addSound(position, Sound.BLOCK_END_PORTAL_SPAWN, 1, 1);
        }
    }

    public void tryRespawn() {
        if (!this.dragonKilled || this.respawnStage != null || !this.exitPortalLocationSet) {
            return;
        }
        List<EntityEndCrystal> crystals = this.findRitualCrystals();
        if (crystals.size() != BlockFace.HORIZONTALS.length) {
            return;
        }
        for (EntityEndCrystal crystal : crystals) {
            this.respawnCrystals.add(crystal.getUniqueId());
        }
        this.respawnStage = DragonRespawnStage.START;
        this.respawnTime = 0;
        this.spawnExitPortal(false);
        this.save();
    }

    private List<EntityEndCrystal> findRitualCrystals() {
        List<EntityEndCrystal> crystals = new ArrayList<>(4);
        for (BlockFace face : BlockFace.HORIZONTALS) {
            int x = this.portalX + face.getXOffset() * 3;
            int z = this.portalZ + face.getZOffset() * 3;
            var box = new SimpleAxisAlignedBB(x, this.portalY + 1, z, x + 1, this.portalY + 2, z + 1);
            for (Entity entity : this.level.getNearbyEntities(box)) {
                if (entity instanceof EntityEndCrystal crystal && crystal.isAlive() && !crystal.isClosed()
                        && !crystals.contains(crystal)
                        && !this.consumedCrystals.contains(crystal.getUniqueId())
                        && (this.respawnStage == null || this.respawnCrystals.contains(crystal.getUniqueId()))) {
                    crystals.add(crystal);
                    break;
                }
            }
        }
        return crystals;
    }

    private void tickRespawn() {
        List<EntityEndCrystal> crystals = this.findRitualCrystals();
        if (crystals.size() != 4 || this.respawnCrystals.size() != 4) {
            this.abortRespawn();
            return;
        }
        if (!this.repairSavedPillars()) {
            return;
        }
        BlockVector3 beamTarget = this.respawnStage == DragonRespawnStage.SUMMONING_PILLARS
                ? this.pillars.crystalPosition(this.respawnTime / PILLAR_INTERVAL) : new BlockVector3(0, 128, 0);
        for (EntityEndCrystal crystal : crystals) {
            crystal.setBeamTarget(beamTarget);
        }
        if (this.respawnStage == DragonRespawnStage.SUMMONING_PILLARS && (this.respawnTime + 1) % PILLAR_INTERVAL == 0) {
            if (!this.rebuildPillar(this.respawnTime / PILLAR_INTERVAL, true)) {
                return;
            }
        } else if (this.respawnTime % 20 == 0) {
            for (EntityEndCrystal crystal : crystals) {
                this.level.addParticle(new GenericParticle(crystal.add(0, 1, 0), Particle.TYPE_DRAGONS_BREATH));
            }
        }
        if (++this.respawnTime >= this.respawnStage.duration) {
            this.respawnStage = this.respawnStage.next();
            this.respawnTime = 0;
        }
        if (this.respawnStage == DragonRespawnStage.END) {
            this.consumedCrystals.addAll(this.respawnCrystals);
            this.resetRespawn();
            // 先移除全部仪式水晶，避免第一场爆炸连锁触发其余三颗。
            // Remove all four ritual crystals before the first blast can trigger the others.
            for (EntityEndCrystal crystal : crystals) {
                crystal.close();
            }
            this.dragonKilled = false;
            this.dragonSeen = false;
            this.findOrCreateDragon();
            this.save();
            for (EntityEndCrystal crystal : crystals) {
                new DragonRespawnExplosion(Position.fromObject(crystal, this.level), crystal).explodeB();
            }
        }
    }

    private boolean rebuildPillar(int index, boolean explode) {
        DragonRespawnStage stage = this.respawnStage;
        this.pillars.rebuild(index, explode);
        if (this.respawnStage == stage) {
            return true;
        }
        // 爆炸或生成事件可能中断仪式，此时新水晶尚未参与清理。
        // A blast or spawn listener may have aborted the ritual before the new crystal was available for cleanup.
        this.pillars.clearRespawnProtection();
        this.updateCrystalCount();
        return false;
    }

    // 战斗进度可能先于区块落盘，每刻最多补建一根柱子。
    // Fight progress may commit before chunks. Repair at most one missing pillar per tick.
    private boolean repairSavedPillars() {
        while (this.pillarsToCheck > 0) {
            int index = --this.pillarsToCheck;
            if (!this.pillars.hasRespawnCrystal(index)) {
                return this.rebuildPillar(index, false) && this.pillarsToCheck == 0;
            }
        }
        return true;
    }

    private void abortRespawn() {
        for (Entity entity : this.level.getEntities()) {
            if (entity instanceof EntityEndCrystal crystal && this.respawnCrystals.contains(crystal.getUniqueId())) {
                crystal.setBeamTarget(null);
            }
        }
        this.resetRespawn();
        this.spawnExitPortal(true);
        this.save();
    }

    private void resetRespawn() {
        this.respawnStage = null;
        this.respawnTime = 0;
        this.pillarsToCheck = 0;
        this.respawnCrystals.clear();
        this.pillars.clearRespawnProtection();
        this.updateCrystalCount();
    }

    public void onDragonLoaded(EntityEnderDragon dragon) {
        if (dragon.getUniqueId().equals(this.killedDragonUuid)) {
            dragon.close();
        } else if (!this.dragonKilled && this.activeDragon == null && dragon.getUniqueId().equals(this.dragonUuid)) {
            this.adopt(dragon);
        }
    }

    public void onDragonClosed(EntityEnderDragon dragon) {
        // 死亡事件监听器可能提前关闭实体，保留绑定直到击杀结算。
        // Death listeners may close the entity before the fight processes the kill.
        if (this.activeDragon == dragon && !dragon.isFinishingDeath()) {
            this.activeDragon = null;
            this.ticksSinceDragonSeen = 0;
            this.bossBars.hideAll(dragon.getId());
        }
    }

    public boolean isDragonKilled() {
        return dragonKilled;
    }

    public boolean isPreviouslyKilled() {
        return previouslyKilled;
    }

    public boolean hasExitPortal() {
        return this.exitPortalLocationSet;
    }

    public BlockVector3 getExitPortalLocation() {
        return this.exitPortalLocationSet ? new BlockVector3(this.portalX, this.portalY, this.portalZ) : null;
    }

    public void save() {
        if (!this.level.getAutoSave() || this.server.holdWorldSave) {
            this.saveDeferred = true;
            return;
        }
        this.saveForLevel();
    }

    // Level.save 已检查自动保存、备份暂停及显式强制保存。
    // Level.save has already checked autosave, backup hold and explicit forced saves.
    public void saveForLevel() {
        this.saveDeferred = false;
        LevelProvider provider = this.level.getProvider();
        if (provider == null) {
            return;
        }
        CompoundTag state = this.writeState();
        try {
            if (provider instanceof LevelDBProvider levelDBProvider) {
                levelDBProvider.writeWorldKey(WORLD_KEY, NBTIO.write(state, ByteOrder.LITTLE_ENDIAN));
                if (this.pendingFirstEgg && !this.needsStateScanning) {
                    this.commitFirstEgg(levelDBProvider);
                }
            } else if (provider instanceof BaseLevelProvider baseProvider) {
                baseProvider.getLevelData().putCompound("EnderDragonFight", state);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to save Ender Dragon fight state", e);
        }
    }

    private CompoundTag writeState() {
        CompoundTag state = new CompoundTag()
                .putBoolean("DragonKilled", this.dragonKilled)
                .putBoolean("PreviouslyKilled", this.previouslyKilled)
                .putBoolean("PendingFirstEgg", this.pendingFirstEgg)
                .putBoolean("DragonSeen", this.dragonSeen)
                .putBoolean("ExitPortalLocationSet", this.exitPortalLocationSet)
                .putInt("PortalX", this.portalX)
                .putInt("PortalY", this.portalY)
                .putInt("PortalZ", this.portalZ)
                .putIntArray("Gateways", this.gateways.stream().mapToInt(Integer::intValue).toArray())
                .putInt("TicksSinceDragonSeen", this.ticksSinceDragonSeen);
        if (this.respawnStage != null) {
            state.putString("RespawnStage", this.respawnStage.name()).putInt("RespawnTime", this.respawnTime);
            state.putList(crystalIds("RespawnCrystals", this.respawnCrystals));
        }
        if (!this.consumedCrystals.isEmpty()) {
            state.putList(crystalIds("ConsumedCrystals", this.consumedCrystals));
        }
        if (this.dragonUuid != null) {
            state.putLong("DragonMost", this.dragonUuid.getMostSignificantBits());
            state.putLong("DragonLeast", this.dragonUuid.getLeastSignificantBits());
        }
        if (this.killedDragonUuid != null) {
            state.putLong("KilledDragonMost", this.killedDragonUuid.getMostSignificantBits());
            state.putLong("KilledDragonLeast", this.killedDragonUuid.getLeastSignificantBits());
        }
        return state;
    }

    private static ListTag<CompoundTag> crystalIds(String name, Iterable<UUID> ids) {
        ListTag<CompoundTag> crystals = new ListTag<>(name);
        for (UUID id : ids) {
            crystals.add(new CompoundTag().putLong("Most", id.getMostSignificantBits()).putLong("Least", id.getLeastSignificantBits()));
        }
        return crystals;
    }

    private void readState() {
        LevelProvider provider = this.level.getProvider();
        CompoundTag levelData;
        if (provider instanceof LevelDBProvider levelDBProvider) {
            byte[] data = levelDBProvider.readWorldKey(WORLD_KEY);
            if (data != null) {
                try {
                    this.restoreState(NBTIO.read(data, ByteOrder.LITTLE_ENDIAN));
                } catch (IOException e) {
                    throw new IllegalStateException("Failed to read Ender Dragon fight state", e);
                }
                return;
            }
            // Anvil 转换只复制 level.dat，首次保存后以独立键为准。
            // Anvil conversion copies level.dat. The dedicated key takes precedence after the first save.
            levelData = levelDBProvider.getLevelData();
        } else if (provider instanceof BaseLevelProvider baseProvider) {
            levelData = baseProvider.getLevelData();
        } else {
            return;
        }
        if (levelData != null && levelData.containsCompound("EnderDragonFight")) {
            this.restoreState(levelData.getCompound("EnderDragonFight"));
        }
    }

    private void restoreState(CompoundTag state) {
        this.dragonKilled = state.getBoolean("DragonKilled");
        this.previouslyKilled = state.getBoolean("PreviouslyKilled");
        this.dragonSeen = state.getBoolean("DragonSeen");
        this.exitPortalLocationSet = state.getBoolean("ExitPortalLocationSet");
        this.pendingFirstEgg = state.getBoolean("PendingFirstEgg");
        this.portalX = state.getInt("PortalX");
        this.portalY = state.getInt("PortalY");
        this.portalZ = state.getInt("PortalZ");
        this.ticksSinceDragonSeen = Math.max(state.getInt("TicksSinceDragonSeen"), 0);
        if (state.contains("Gateways")) {
            this.gateways.clear();
            for (int gateway : state.getIntArray("Gateways")) {
                if (gateway >= 0 && gateway < GATEWAY_COUNT && !this.gateways.contains(gateway)) {
                    this.gateways.add(gateway);
                }
            }
        }
        if (this.dragonKilled && this.exitPortalLocationSet && state.contains("RespawnStage")) {
            this.restoreRespawn(state);
        }
        for (CompoundTag crystal : state.getList("ConsumedCrystals", CompoundTag.class).getAll()) {
            this.consumedCrystals.add(new UUID(crystal.getLong("Most"), crystal.getLong("Least")));
        }
        if (state.contains("DragonMost") && state.contains("DragonLeast")) {
            this.dragonUuid = new UUID(state.getLong("DragonMost"), state.getLong("DragonLeast"));
        }
        if (state.contains("KilledDragonMost") && state.contains("KilledDragonLeast")) {
            this.killedDragonUuid = new UUID(state.getLong("KilledDragonMost"), state.getLong("KilledDragonLeast"));
        }
    }

    private void restoreRespawn(CompoundTag state) {
        this.respawnStage = DragonRespawnStage.START;
        for (DragonRespawnStage stage : DragonRespawnStage.values()) {
            if (stage.name().equals(state.getString("RespawnStage"))) {
                this.respawnStage = stage;
                break;
            }
        }
        this.respawnTime = Math.max(0, Math.min(state.getInt("RespawnTime"), this.respawnStage.duration - 1));
        this.pillarsToCheck = switch (this.respawnStage) {
            case SUMMONING_PILLARS -> this.respawnTime / PILLAR_INTERVAL;
            case SUMMONING_DRAGON, END -> DragonRespawnStage.SUMMONING_PILLARS.duration / PILLAR_INTERVAL;
            default -> 0;
        };
        for (CompoundTag crystal : state.getList("RespawnCrystals", CompoundTag.class).getAll()) {
            this.respawnCrystals.add(new UUID(crystal.getLong("Most"), crystal.getLong("Least")));
        }
    }

    private void scanState() {
        if (this.exitPortalLocationSet) {
            this.reconcileArena();
            return;
        }
        int top = this.level.getHighestBlockAt(0, 0);
        int y = Math.min(top, this.level.getMaxBlockY() - 4);
        while (y > 63 && this.level.getBlockIdAt(0, y, 0) == Block.BEDROCK) {
            y--;
        }
        this.portalX = 0;
        this.portalY = Math.max(this.level.getMinBlockY() + 1, y);
        for (int candidate = top; candidate > this.level.getMinBlockY(); candidate--) {
            if (this.level.getBlockIdAt(1, candidate, 0) == Block.END_PORTAL) {
                this.portalY = candidate;
                break;
            }
        }
        this.portalZ = 0;
        this.exitPortalLocationSet = true;
        if (this.hasActiveExitPortal()) {
            this.dragonKilled = true;
            this.previouslyKilled = true;
        } else {
            new ObjectEndPodium().generate(this.level, new Vector3(this.portalX, this.portalY, this.portalZ), false);
        }
        this.save();
    }

    private void reconcileArena() {
        this.removeStaleEntities();
        boolean portalActive = this.dragonKilled && this.respawnStage == null;
        // 同区块的门面已落盘时，缺失的龙蛋可能已被取走。必须在修补前检查。
        // Check before repair. A committed portal in the egg chunk means the egg may have been collected.
        if (portalActive && this.pendingFirstEgg && this.level.getBlockIdAt(this.portalX + 1, this.portalY, this.portalZ) != Block.END_PORTAL) {
            this.level.setBlockAt(this.portalX, this.portalY + 4, this.portalZ, Block.DRAGON_EGG);
        }
        new ObjectEndPodium().repairPortal(this.level, this.getExitPortalLocation(), portalActive);
        for (int index = 0; index < GATEWAY_COUNT; index++) {
            if (this.gateways.contains(index)) {
                continue;
            }
            Vector3 position = gatewayPosition(index);
            if (this.level.getBlockIdAt(position.getFloorX(), position.getFloorY(), position.getFloorZ()) != Block.END_GATEWAY
                    || !(this.level.getBlockEntity(position) instanceof BlockEntityEndGateway)) {
                new ObjectEndGateway().generate(this.level, new NukkitRandom(this.level.getSeed()), position);
            }
        }
    }

    private void removeStaleEntities() {
        if (this.killedDragonUuid == null && this.consumedCrystals.isEmpty()) {
            return;
        }
        Set<UUID> stale = new HashSet<>();
        for (Entity entity : this.level.getEntities()) {
            UUID id = entity.getUniqueId();
            if (entity instanceof EntityEndCrystal && this.consumedCrystals.contains(id)) {
                stale.add(id);
                entity.close();
            } else if (entity instanceof EntityEnderDragon && id.equals(this.killedDragonUuid)) {
                entity.close();
            }
        }
        // 只有下次读档确认水晶已消失才能丢弃标记。 / Retire IDs only when a later load confirms their removal.
        this.consumedCrystals.retainAll(stale);
    }

    private void findOrCreateDragon() {
        for (Entity entity : this.level.getEntities()) {
            if (entity instanceof EntityEnderDragon dragon
                    && (this.dragonUuid == null ? dragon.distanceSquared(this.getPosition()) <= AUDIENCE_RADIUS * AUDIENCE_RADIUS
                    : this.dragonUuid.equals(dragon.getUniqueId())) && this.adopt(dragon)) {
                return;
            }
        }
        if (this.dragonKilled) {
            return;
        }
        this.ticksSinceDragonSeen = 0;
        Entity entity = Entity.createEntity("EnderDragon", this.level.getChunk(0, 0, true), Entity.getDefaultNBT(new Position(0.5, 128, 0.5, this.level)));
        if (entity instanceof EntityEnderDragon dragonEntity && this.adopt(dragonEntity)) {
            dragonEntity.spawnToAll();
            this.save();
        } else {
            // 插件可能在生成事件中移除龙，沿用丢失战斗龙的重试间隔。
            // A spawn listener may remove the dragon. Retry on the missing-dragon cadence.
            this.dragonSeen = true;
        }
    }

    private boolean adopt(EntityEnderDragon dragon) {
        if (dragon.isClosed() || !dragon.isAlive()) {
            return false;
        }
        this.activeDragon = dragon;
        this.dragonUuid = dragon.getUniqueId();
        this.dragonSeen = true;
        this.ticksSinceDragonSeen = 0;
        this.audienceUpdateTick = 0;
        dragon.setFight(this);
        this.updateDragon(dragon);
        return true;
    }

    private void spawnExitPortal(boolean active) {
        new ObjectEndPodium().generate(this.level, new Vector3(this.portalX, this.portalY, this.portalZ), active);
    }

    private boolean hasActiveExitPortal() {
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                if (x * x + z * z < 6.25 && x * x + z * z > 0
                        && this.level.getBlockIdAt(x, this.portalY, z) == Block.END_PORTAL) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean prepareArena() {
        this.remainingChunkLoads = CHUNK_LOADS_PER_TICK;
        int pending = 0;
        for (int i = 0; i < this.registeredChunks.size(); i++) {
            long hash = this.registeredChunks.get(this.scanCursor);
            this.scanCursor = (this.scanCursor + 1) % this.registeredChunks.size();
            if (!this.prepareChunk(Level.getHashX(hash), Level.getHashZ(hash))) {
                pending++;
            }
            if (this.remainingChunkLoads == 0 || pending >= CHUNK_LOADS_PER_TICK) {
                return false;
            }
        }
        if (pending == 0 && !this.dragonKilled && this.activeDragon == null && this.dragonSeen) {
            for (Entity entity : this.level.getEntities()) {
                if (entity instanceof EntityEnderDragon dragon && dragon.getUniqueId().equals(this.dragonUuid) && this.adopt(dragon)) {
                    break;
                }
            }
        }
        return pending == 0;
    }

    private boolean prepareChunk(int x, int z) {
        FullChunk chunk = this.loadChunk(x, z);
        if (chunk == null) {
            return false;
        }
        // PopulationTask 构造时会同步取齐九个区块。 / PopulationTask synchronously fetches all nine chunks.
        if (!chunk.isPopulated()) {
            boolean ready = true;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    ready &= this.loadChunk(x + dx, z + dz) != null;
                }
            }
            if (!ready) {
                return false;
            }
        }
        return this.level.populateChunk(x, z);
    }

    private FullChunk loadChunk(int x, int z) {
        FullChunk chunk = this.level.getChunkIfLoaded(x, z);
        if (chunk != null || this.remainingChunkLoads == 0) {
            return chunk;
        }
        this.remainingChunkLoads--;
        if (this.level.isAsyncChunkLoadEnabled()) {
            this.level.requestChunkLoadAsync(x, z);
            return null;
        }
        return this.level.getChunk(x, z, true);
    }

    private void registerArenaLoader() {
        if (this.loaderRegistered) {
            return;
        }
        for (int x = -ARENA_CHUNK_RADIUS; x <= ARENA_CHUNK_RADIUS; x++) {
            for (int z = -ARENA_CHUNK_RADIUS; z <= ARENA_CHUNK_RADIUS; z++) {
                this.level.registerChunkLoader(this, x, z, false);
                this.registeredChunks.add(Level.chunkHash(x, z));
            }
        }
        this.loaderRegistered = true;
    }

    private void unregisterArenaLoader() {
        if (!this.loaderRegistered || this.level.getProvider() == null) {
            return;
        }
        for (long chunkHash : this.registeredChunks) {
            this.level.unregisterChunkLoader(this, Level.getHashX(chunkHash), Level.getHashZ(chunkHash));
        }
        this.registeredChunks.clear();
        this.loaderRegistered = false;
    }

    private boolean isFightPlayer(Player player) {
        return player.isOnline() && player.isAlive() && !player.isSpectator()
                && player.distanceSquared(this.getPosition()) <= AUDIENCE_RADIUS * AUDIENCE_RADIUS;
    }

    private boolean canSeeBossBar(Player player) {
        return player.spawned && this.isFightPlayer(player)
                && player.distanceSquared(this.activeDragon) <= BOSS_BAR_RANGE * BOSS_BAR_RANGE;
    }

    private void updateBossBarViewers() {
        Set<Player> players = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Player player : this.level.getPlayers().values()) {
            if (this.canSeeBossBar(player)) {
                players.add(player);
            }
        }
        this.bossBars.updateViewers(players, this.activeDragon);
    }

    public void onDragonSpawned(EntityEnderDragon dragon, Player player) {
        // 原生血条随客户端移除实体而消失，即使玩家一直留在战斗范围内。
        // Removing the client actor also drops its native bar, even if the player stayed in range.
        if (this.activeDragon == dragon && this.canSeeBossBar(player)) {
            this.bossBars.show(player, dragon);
        }
    }

    private long getDragonId() {
        return this.activeDragon == null ? 0 : this.activeDragon.getId();
    }

    @Override
    public int getLoaderId() {
        return this.loaderId;
    }

    @Override
    public boolean isLoaderActive() {
        return this.loaderRegistered;
    }

    @Override
    public Position getPosition() {
        return new Position(0.5, 128, 0.5, this.level);
    }

    @Override
    public double getX() {
        return 0.5;
    }

    @Override
    public double getZ() {
        return 0.5;
    }

    @Override
    public Level getLevel() {
        return this.level;
    }

    @Override
    public void onChunkChanged(FullChunk chunk) {
    }

    @Override
    public void onChunkLoaded(FullChunk chunk) {
    }

    @Override
    public void onChunkUnloaded(FullChunk chunk) {
        this.arenaReady = false;
    }

    @Override
    public void onChunkPopulated(FullChunk chunk) {
    }

    @Override
    public void onBlockChanged(Vector3 block) {
    }
}
