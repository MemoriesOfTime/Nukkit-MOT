package cn.nukkit.blockentity;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.event.entity.EntityPotionEffectEvent;
import cn.nukkit.inventory.BeaconInventory;
import cn.nukkit.level.Position;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.potion.Effect;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;

import java.util.Map;

/**
 * @author Rover656
 */
public class BlockEntityBeacon extends BlockEntitySpawnable {

    public BlockEntityBeacon(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    @Override
    protected void initBlockEntity() {
        if (!namedTag.contains("Lock")) {
            namedTag.putString("Lock", "");
        }

        if (!namedTag.contains("Levels")) {
            namedTag.putInt("Levels", 0);
        }

        if (!namedTag.contains("Primary")) {
            namedTag.putInt("Primary", 0);
        }

        if (!namedTag.contains("Secondary")) {
            namedTag.putInt("Secondary", 0);
        }

        this.scheduleUpdate();

        super.initBlockEntity();
    }

    @Override
    public boolean isBlockEntityValid() {
        int blockID = getBlock().getId();
        return blockID == Block.BEACON;
    }

    @Override
    public CompoundTag getSpawnCompound() {
        return new CompoundTag()
                .putString("id", BlockEntity.BEACON)
                .putInt("x", (int) this.x)
                .putInt("y", (int) this.y)
                .putInt("z", (int) this.z)
                .putString("Lock", this.namedTag.getString("Lock"))
                .putInt("Levels", this.namedTag.getInt("Levels"))
                .putInt("Primary", this.namedTag.getInt("Primary"))
                .putInt("Secondary", this.namedTag.getInt("Secondary"));
    }

    private long currentTick = 0;

    // Cache for expensive calculations (recalculated every 2 update cycles = 160 ticks = 8 seconds)
    private static final int CACHE_RECALC_INTERVAL = 2;
    private int cacheCounter = 0;
    private int cachedPowerLevel = -1; // -1 = uninitialized
    private boolean cachedSkyAccess = false;

    @Override
    public boolean onUpdate() {
        //Only apply effects every 4 secs
        if (currentTick++ % 80 != 0) {
            return true;
        }

        int oldPowerLevel = this.getPowerLevel();

        // Recalculate expensive checks periodically, use cached values otherwise
        if (cachedPowerLevel < 0 || cacheCounter >= CACHE_RECALC_INTERVAL) {
            int powerLevel = calculatePowerLevel();
            if (powerLevel >= 0) {
                cacheCounter = 0;
                cachedPowerLevel = powerLevel;
                cachedSkyAccess = hasSkyAccess();
            } else if (cachedPowerLevel < 0) {
                // The pyramid reaches a chunk that is not in memory and nothing is known yet:
                // skip this pulse instead of loading the chunk from disk, try again next pulse.
                return true;
            }
            // Otherwise keep the last known pyramid; the counter stays due, so the next pulse retries.
        }
        cacheCounter++;

        //Get the power level based on the pyramid
        setPowerLevel(cachedPowerLevel);

        //Skip beacons that do not have a pyramid or sky access
        if (this.getPowerLevel() < 1 || !cachedSkyAccess) {
            if (oldPowerLevel > 0) {
                this.getLevel().addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_BEACON_DEACTIVATE);
            }
            return true;
        } else if (oldPowerLevel < 1) {
            this.getLevel().addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_BEACON_ACTIVATE);
        } else {
            this.getLevel().addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_BEACON_AMBIENT);
        }

        int duration = 9 + (getPowerLevel() << 1);
        int range = 10 + getPowerLevel() * 10;
        double rangeSquared = (double) range * range;

        for (Map.Entry<Long, Player> entry : this.level.getPlayers().entrySet()) {
            Player p = entry.getValue();

            //If the player is in range
            if (p.distanceSquared(this) < rangeSquared) {
                Effect e;

                if (getPrimaryPower() != 0) {
                    //Apply the primary power
                    e = Effect.getEffect(getPrimaryPower());

                    //Set duration
                    e.setDuration(duration * 20);

                    //If secondary is selected as the primary too, apply 2 amplification
                    if (getSecondaryPower() == getPrimaryPower()) {
                        e.setAmplifier(1);
                    } else {
                        e.setAmplifier(0);
                    }

                    //Hide particles
                    e.setVisible(false);

                    //Add the effect
                    p.addEffect(e, EntityPotionEffectEvent.Cause.BEACON);
                }

                //If we have a secondary power as regen, apply it
                if (getSecondaryPower() == Effect.REGENERATION) {
                    //Get the regen effect
                    e = Effect.getEffect(Effect.REGENERATION);

                    //Set duration
                    e.setDuration(duration * 20);

                    //Regen I
                    e.setAmplifier(0);

                    //Hide particles
                    e.setVisible(false);

                    //Add effect
                    p.addEffect(e, EntityPotionEffectEvent.Cause.BEACON);
                }
            }
        }

        return true;
    }

    private static final int POWER_LEVEL_MAX = 4;

    private boolean hasSkyAccess() {
        int bx = getFloorX();
        int by = getFloorY();
        int bz = getFloorZ();
        int maxY = this.level.getMaxBlockY();
        if (this.chunk instanceof cn.nukkit.level.format.leveldb.structure.LevelDBChunk ldbChunk
                && ldbChunk.getClass() == cn.nukkit.level.format.leveldb.structure.LevelDBChunk.class
                && ldbChunk.getX() == (bx >> 4) && ldbChunk.getZ() == (bz >> 4)
                && cn.nukkit.utils.nativeaccel.NukkitNative.isChunkEnabled()) {
            cn.nukkit.utils.nativeaccel.NukkitNativeBackend nativeBackend =
                    cn.nukkit.utils.nativeaccel.NukkitNative.backend();
            if (nativeBackend != null) {
                int localX = bx & 15;
                int localZ = bz & 15;
                boolean fastDone = true;
                for (int y = by + 1; y <= maxY; y++) {
                    int sectionY = y >> 4;
                    cn.nukkit.level.format.ChunkSection section = ldbChunk.getSection(sectionY);
                    if (section == null || section.getClass() == cn.nukkit.level.format.generic.EmptyChunkSection.class) {
                        if (!Block.isBlockTransparentById(Block.AIR)) {
                            return false;
                        }
                        y = Math.min(maxY, (sectionY << 4) | 15);
                        continue;
                    }
                    if (section.getClass() == cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection.class) {
                        int yEnd = Math.min(maxY, (sectionY << 4) | 15);
                        int nativeRes = ((cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection) section)
                                .checkSkyTransparentColumnNative(nativeBackend, localX, localZ, y & 15, yEnd & 15);
                        if (nativeRes == 0) {
                            return false;
                        }
                        if (nativeRes == 1) {
                            y = yEnd;
                            continue;
                        }
                    }
                    fastDone = false;
                    break;
                }
                if (fastDone) {
                    return true;
                }
            }
        }
        //Check every block from our y coord to the top of the world
        for (int y = by + 1; y <= maxY; y++) {
            int testBlockId = level.getBlockIdAt(chunk, bx, y, bz);
            if (!Block.isBlockTransparentById(testBlockId)) {
                //There is no sky access
                return false;
            }
        }

        return true;
    }

    private int calculatePowerLevel() {
        int bx = getFloorX();
        int by = getFloorY();
        int bz = getFloorZ();
        cn.nukkit.utils.nativeaccel.NukkitNativeBackend nativeBackend =
                (this.level != null && cn.nukkit.utils.nativeaccel.NukkitNative.isChunkEnabled())
                        ? cn.nukkit.utils.nativeaccel.NukkitNative.backend()
                        : null;

        //The power level that we're testing for
        for (int powerLevel = 1; powerLevel <= POWER_LEVEL_MAX; powerLevel++) {
            int queryY = by - powerLevel; //Layer below the beacon block
            if (nativeBackend != null && this.level.isYInRange(queryY)) {
                int fastLayer = this.tryCheckPyramidLayerNative(nativeBackend, bx, bz, powerLevel, queryY >> 4, queryY & 15);
                if (fastLayer == 0) {
                    return powerLevel - 1;
                }
                if (fastLayer == 1) {
                    continue;
                }
            }

            for (int queryX = bx - powerLevel; queryX <= bx + powerLevel; queryX++) {
                for (int queryZ = bz - powerLevel; queryZ <= bz + powerLevel; queryZ++) {

                    int testBlockId = this.getBlockIdIfLoaded(queryX, queryY, queryZ);
                    if (testBlockId == -1) {
                        // Couldn't calculate due to unloaded chunks
                        return -1;
                    }
                    if (
                            testBlockId != Block.IRON_BLOCK &&
                                    testBlockId != Block.GOLD_BLOCK &&
                                    testBlockId != Block.EMERALD_BLOCK &&
                                    testBlockId != Block.DIAMOND_BLOCK &&
                                    testBlockId != Block.NETHERITE_BLOCK
                            ) {
                        return powerLevel - 1;
                    }
                }
            }
        }

        return POWER_LEVEL_MAX;
    }

    private int tryCheckPyramidLayerNative(cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend,
                                           int bx, int bz, int powerLevel, int secY, int ly) {
        int minX = bx - powerLevel;
        int maxX = bx + powerLevel;
        int minZ = bz - powerLevel;
        int maxZ = bz + powerLevel;
        int minCx = minX >> 4;
        int maxCx = maxX >> 4;
        int minCz = minZ >> 4;
        int maxCz = maxZ >> 4;

        cn.nukkit.level.format.leveldb.structure.LevelDBChunk c00 = null;
        cn.nukkit.level.format.leveldb.structure.LevelDBChunk c01 = null;
        cn.nukkit.level.format.leveldb.structure.LevelDBChunk c10 = null;
        cn.nukkit.level.format.leveldb.structure.LevelDBChunk c11 = null;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                cn.nukkit.level.format.FullChunk c =
                        (this.chunk != null && this.chunk.getX() == cx && this.chunk.getZ() == cz)
                                ? this.chunk
                                : this.level.getChunkIfLoaded(cx, cz);
                if (c == null || c.getClass() != cn.nukkit.level.format.leveldb.structure.LevelDBChunk.class) {
                    return -1;
                }
                cn.nukkit.level.format.leveldb.structure.LevelDBChunk ldb =
                        (cn.nukkit.level.format.leveldb.structure.LevelDBChunk) c;
                if (cx == minCx) {
                    if (cz == minCz) c00 = ldb; else c01 = ldb;
                } else {
                    if (cz == minCz) c10 = ldb; else c11 = ldb;
                }
            }
        }

        for (int cx = minCx; cx <= maxCx; cx++) {
            int x0 = Math.max(minX, cx << 4) & 15;
            int x1 = Math.min(maxX, (cx << 4) | 15) & 15;
            for (int cz = minCz; cz <= maxCz; cz++) {
                cn.nukkit.level.format.leveldb.structure.LevelDBChunk ldb =
                        cx == minCx ? (cz == minCz ? c00 : c01) : (cz == minCz ? c10 : c11);
                if (ldb == null) {
                    return -1;
                }
                cn.nukkit.level.format.ChunkSection sec = ldb.getSection(secY);
                if (sec == null || sec.getClass() == cn.nukkit.level.format.generic.EmptyChunkSection.class) {
                    return 0;
                }
                if (sec.getClass() != cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection.class) {
                    return -1;
                }
                int z0 = Math.max(minZ, cz << 4) & 15;
                int z1 = Math.min(maxZ, (cz << 4) | 15) & 15;
                int res = ((cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection) sec)
                        .checkBeaconMineralLayerNative(backend, x0, ly, z0, x1, z1);
                if (res < 0) {
                    return -1;
                }
                if (res == 0) {
                    return 0;
                }
            }
        }
        return 1;
    }

    public int getPowerLevel() {
        return namedTag.getInt("Level");
    }

    public void setPowerLevel(int level) {
        int currentLevel = getPowerLevel();
        if (level != currentLevel) {
            namedTag.putInt("Level", level);
            setDirty();
            this.spawnToAll();
        }
    }

    public int getPrimaryPower() {
        return namedTag.getInt("Primary");
    }

    public void setPrimaryPower(int power) {
        int currentPower = getPrimaryPower();
        if (power != currentPower) {
            namedTag.putInt("Primary", power);
            setDirty();
            this.spawnToAll();
        }
    }

    public int getSecondaryPower() {
        return namedTag.getInt("Secondary");
    }

    public void setSecondaryPower(int power) {
        int currentPower = getSecondaryPower();
        if (power != currentPower) {
            namedTag.putInt("Secondary", power);
            setDirty();
            this.spawnToAll();
        }
    }

    private static final IntSet ALLOWED_EFFECTS = new IntOpenHashSet(new int[]{Effect.SPEED, Effect.HASTE, Effect.DAMAGE_RESISTANCE, Effect.JUMP, Effect.STRENGTH, Effect.REGENERATION});

    public static boolean isAllowedEffect(int effectId) {
        return effectId == 0 || ALLOWED_EFFECTS.contains(effectId);
    }

    public static boolean isPaymentItem(int itemId) {
        return BeaconInventory.PAYMENT_ITEMS.contains(itemId);
    }

    @Override
    public boolean updateCompoundTag(CompoundTag nbt, Player player) {
        if (!BlockEntity.BEACON.equals(nbt.getString("id"))
                || !(player.getTopWindow().orElse(null) instanceof BeaconInventory beaconInventory)) {
            return false;
        }
        Position holder = beaconInventory.getHolder();
        if (holder.getLevel() != this.getLevel() || holder.getFloorX() != this.getFloorX()
                || holder.getFloorY() != this.getFloorY() || holder.getFloorZ() != this.getFloorZ()) {
            return false;
        }

        // Invalidate cache on player interaction
        this.cacheCounter = CACHE_RECALC_INTERVAL;

        if (getPowerLevel() < 1) {
            Server.getInstance().getLogger().debug(player.getName() + " beacon has no power");
            return false;
        }

        int primary = nbt.getInt("primary");
        int secondary = nbt.getInt("secondary");
        if (!isAllowedEffect(primary) || !isAllowedEffect(secondary) || !beaconInventory.consumePayment()) {
            return false;
        }

        this.setPrimaryPower(primary);
        this.setSecondaryPower(secondary);
        this.getLevel().addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_BEACON_POWER);
        return true;
    }
}
