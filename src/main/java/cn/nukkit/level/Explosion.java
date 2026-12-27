package cn.nukkit.level;

import cn.nukkit.block.*;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityShulkerBox;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityExplosive;
import cn.nukkit.entity.item.EntityItem;
import cn.nukkit.entity.item.EntityXPOrb;
import cn.nukkit.event.block.BlockExplodeEvent;
import cn.nukkit.event.block.BlockUpdateEvent;
import cn.nukkit.event.entity.EntityDamageByBlockEvent;
import cn.nukkit.event.entity.EntityDamageByEntityEvent;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.event.entity.EntityDamageEvent.DamageCause;
import cn.nukkit.event.entity.EntityExplodeEvent;
import cn.nukkit.inventory.InventoryHolder;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.level.format.ChunkSection;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.generic.EmptyChunkSection;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection;
import cn.nukkit.level.format.leveldb.structure.StateBlockStorage;
import cn.nukkit.level.particle.HugeExplodeSeedParticle;
import cn.nukkit.level.util.ExplosionSource;
import cn.nukkit.level.vibration.VibrationEvent;
import cn.nukkit.level.vibration.VibrationType;
import cn.nukkit.math.*;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.Hash;
import cn.nukkit.utils.nativeaccel.NukkitNative;
import cn.nukkit.utils.nativeaccel.NukkitNativeBackend;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

public class Explosion {

    private static final int RAYS = 16;
    private static final double AIR_RESISTANCE_SENTINEL = Double.NEGATIVE_INFINITY;
    private static final double DENSE_SCRATCH_MAX_SIZE = 7.5d;
    private static final int DENSE_GRID_BITS = 5;
    private static final int DENSE_GRID_SIDE = 1 << DENSE_GRID_BITS; // 32
    private static final int DENSE_GRID_MASK = DENSE_GRID_SIDE - 1;
    private static final int DENSE_GRID_HALF = 15;
    private static final int DENSE_GRID_VOLUME = DENSE_GRID_SIDE * DENSE_GRID_SIDE * DENSE_GRID_SIDE; // 32768
    private static final ThreadLocal<ExplosionScratch> EXPLOSION_SCRATCH = ThreadLocal.withInitial(ExplosionScratch::new);

    @SuppressWarnings("unchecked")
    private static final class ExplosionScratch {
        private static final int SEC_CACHE_SLOTS = 16;
        final double[] resistance = new double[DENSE_GRID_VOLUME];
        final int[] hitStamp = new int[DENSE_GRID_VOLUME];
        final double[] rayForces = new double[1352];
        final int[] hitOut = new int[DENSE_GRID_VOLUME];
        final double[] palResScratch = new double[512];
        final double[] layer1SecScratch = new double[4096];
        final WeakReference<StateBlockStorage>[] secCacheKeys = new WeakReference[SEC_CACHE_SLOTS];
        final int[] secCacheVersions = new int[SEC_CACHE_SLOTS];
        final double[][] secCacheRes = new double[SEC_CACHE_SLOTS][4096];
        int secCacheClock;
        int generation;
        boolean inUse;

        ExplosionScratch() {
            Arrays.fill(this.secCacheVersions, Integer.MIN_VALUE);
        }

        double[] resolveSectionResistances(StateBlockStorage storage) {
            int ver = storage.getVersion();
            for (int i = 0; i < SEC_CACHE_SLOTS; i++) {
                WeakReference<StateBlockStorage> ref = this.secCacheKeys[i];
                if (ref != null && this.secCacheVersions[i] == ver && ref.get() == storage) {
                    return this.secCacheRes[i];
                }
            }
            int slot = (this.secCacheClock++) & (SEC_CACHE_SLOTS - 1);
            double[] target = this.secCacheRes[slot];
            if (!storage.tryUnpackCanonicalBlastResistances(target, this.palResScratch, AIR_RESISTANCE_SENTINEL)) {
                this.secCacheKeys[slot] = null;
                this.secCacheVersions[slot] = Integer.MIN_VALUE;
                return null;
            }
            this.secCacheKeys[slot] = new WeakReference<>(storage);
            this.secCacheVersions[slot] = ver;
            return target;
        }

        int nextGeneration() {
            int next = this.generation + 1;
            if (next <= 0) {
                Arrays.fill(this.hitStamp, 0);
                next = 1;
            }
            this.generation = next;
            return next;
        }
    }

    private final double STEP_LEN = 0.3d;

    private final Level level;
    private final Position source;
    private final double size;
    private final boolean finiteInputSize;
    private boolean numericalRefusal;
    private double fireSpawnChance;

    private Set<Block> affectedBlocks;
    private Set<Block> fireIgnitions;

    private final ExplosionSource sourceObject;
    private boolean doesDamage = true;

    public Explosion(Position center, double size, Entity sourceObject) {
        this(center, size, new ExplosionSource.EntitySource(sourceObject));
    }

    public Explosion(Position center, double size, Block sourceObject) {
        this(center, size, new ExplosionSource.BlockSource(sourceObject));
    }

    protected Explosion(Position center, double size, ExplosionSource sourceObject) {
        this.level = center.getLevel();
        this.source = center;
        this.finiteInputSize = Double.isFinite(size);
        this.size = Math.max(size, 0);
        this.sourceObject = sourceObject;
    }

    /** Numerical refusal also applies when an entity calls B after ignoring A's result. */
    protected final boolean hasSafeExplosionNumbers(double multiplier, double divisor, double decay) {
        double product = this.size * multiplier;
        double maximumForce = product / divisor;
        double radius = this.size * 2d;
        if (numericalRefusal || !finiteInputSize || !Double.isFinite(product)
                || !Double.isFinite(maximumForce) || !(maximumForce - decay < maximumForce)
                || !Double.isFinite(radius) || !safeBoundingAxis(this.source.x, radius)
                || !safeBoundingAxis(this.source.y, radius) || !safeBoundingAxis(this.source.z, radius)) {
            numericalRefusal = true;
            return false;
        }
        return true;
    }

    private static boolean safeBoundingAxis(double center, double radius) {
        return Double.isFinite(center) && center - radius - 1 > Integer.MIN_VALUE
                && center + radius + 1 < Integer.MAX_VALUE;
    }

    /** Number of ordinary ray steps before this inward ray can first sample provider height. */
    final long emptyHeightRaySteps(double y, double stepY) {
        if (y < this.level.getMinBlockY() && stepY > 0) {
            return Math.max(1L, (long) Math.ceil((this.level.getMinBlockY() - y) / stepY));
        }
        if (y >= (double) this.level.getMaxBlockY() + 1 && stepY < 0) {
            // The upper boundary is exclusive: floor(y) must be at most maxBlockY.
            return Math.max(1L, (long) Math.floor((y - ((double) this.level.getMaxBlockY() + 1))
                    / -stepY) + 1L);
        }
        return 1L;
    }

    /** A custom resistance must not make a ray nonfinite or increase its original force. */
    protected final boolean hasSafeRayForce(double previous, double current, double decay) {
        if (!Double.isFinite(current) || current > previous
                || current > 0 && !(current - decay < current)) {
            numericalRefusal = true;
            return false;
        }
        return true;
    }

    public double getFireSpawnChance() {
        return fireSpawnChance;
    }

    public void setFireSpawnChance(double fireSpawnChance) {
        this.fireSpawnChance = fireSpawnChance;
    }

    public boolean isIncendiary() {
        return fireSpawnChance > 0;
    }

    public void setIncendiary(boolean incendiary) {
        if (!incendiary) {
            fireSpawnChance = 0;
        } else if (fireSpawnChance <= 0) {
            fireSpawnChance = 1.0 / 3.0;
        }
    }

    /**
     * @return bool
     */
    public boolean explode() {
        return explodeA() && explodeB();
    }

    /**
     * Calculates which blocks will be destroyed by this explosion. If {@link #explodeB()} is called without calling this,
     * no blocks will be destroyed.
     *
     * @return {@code true} if success
     */
    public boolean explodeA() {
        if (!hasSafeExplosionNumbers(1.3d, 1d, STEP_LEN * 0.75d)) return false;
        if (this.sourceObject instanceof ExplosionSource.EntitySource entitySource) {
            Entity entity = entitySource.entity();
            if (entity instanceof EntityExplosive) {
                int blockLayer0 = level.getBlockIdAt(entity.getFloorX(), entity.getFloorY(), entity.getFloorZ());
                int blockLayer1 = level.getBlockIdAt(entity.getFloorX(), entity.getFloorY(), entity.getFloorZ(), BlockLayer.WATERLOGGED);
                if (Block.isWater(blockLayer0) || Block.isWater(blockLayer1)) {
                    this.doesDamage = false;
                    return true;
                }
            }
        }

        if (this.size < 0.1) {
            return false;
        }

        if (affectedBlocks == null) {
            affectedBlocks = new LinkedHashSet<>();
        }

        boolean incendiary = fireSpawnChance > 0;
        if (incendiary && fireIgnitions == null) {
            fireIgnitions = new LinkedHashSet<>();
        }

        ThreadLocalRandom random = ThreadLocalRandom.current();
        if (!incendiary
                && this.size <= DENSE_SCRATCH_MAX_SIZE
                && this.getClass() == Explosion.class
                && this.level != null
                && this.level.getClass() == Level.class
                && NukkitNative.isExplosionEnabled()) {
            int minBlockY = this.level.getMinBlockY();
            int maxBlockY = this.level.getMaxBlockY();
            if (Math.abs(this.source.x) + this.size * 2d < 30_000_000d
                    && Math.abs(this.source.z) + this.size * 2d < 30_000_000d
                    && minBlockY >= -2048 && maxBlockY <= 2047) {
                ExplosionScratch scratch = EXPLOSION_SCRATCH.get();
                if (!scratch.inUse) {
                    scratch.inUse = true;
                    try {
                        int nativeStatus = this.tryExplodeADenseNative(
                                scratch, random, STEP_LEN * 0.75d, minBlockY, maxBlockY);
                        if (nativeStatus > 0) {
                            return true;
                        }
                        if (nativeStatus < 0) {
                            return false;
                        }
                    } finally {
                        scratch.inUse = false;
                    }
                }
            }
        }
        Vector3 vector = new Vector3(0, 0, 0);
        Vector3 vBlock = new Vector3(0, 0, 0);

        int mRays = RAYS - 1;
        for (int i = 0; i < RAYS; ++i) {
            for (int j = 0; j < RAYS; ++j) {
                for (int k = 0; k < RAYS; ++k) {
                    if (i == 0 || i == mRays || j == 0 || j == mRays || k == 0 || k == mRays) {
                        vector.setComponents((double) i / mRays * 2d - 1, (double) j / mRays * 2d - 1, (double) k / mRays * 2d - 1);
                        double len = vector.length();
                        vector.setComponents((vector.x / len) * STEP_LEN, (vector.y / len) * STEP_LEN, (vector.z / len) * STEP_LEN);
                        double pointerX = this.source.x;
                        double pointerY = this.source.y;
                        double pointerZ = this.source.z;

                        for (double blastForce = this.size * random.nextDouble(0.7, 1.3); blastForce > 0; blastForce -= STEP_LEN * 0.75d) {
                            double previousBlastForce = blastForce;
                            int x = (int) pointerX;
                            int y = (int) pointerY;
                            int z = (int) pointerZ;
                            vBlock.setComponents(
                                    pointerX >= x ? x : x - 1,
                                    pointerY >= y ? y : y - 1,
                                    pointerZ >= z ? z : z - 1
                            );
                            if (!this.level.isYInRange((int) vBlock.y)) {
                                if (vBlock.y < level.getMinBlockY() && vector.y <= 0
                                        || vBlock.y > level.getMaxBlockY() && vector.y >= 0) {
                                    break;
                                }
                                // Preserve the ordinary final step and its loop decay, skipping only
                                // empty samples that cannot read a block or invoke a callback.
                                long skipped = emptyHeightRaySteps(pointerY, vector.y) - 1L;
                                double emptyDecay = skipped * (STEP_LEN * 0.75d);
                                if (emptyDecay >= blastForce) {
                                    break;
                                }
                                blastForce -= emptyDecay;
                                pointerX += vector.x * skipped;
                                pointerY += vector.y * skipped;
                                pointerZ += vector.z * skipped;
                            } else {
                                Block block = this.level.getBlock(vBlock);
                                if (!block.isAir()) {
                                    Block layer1 = block.getLevelBlock(BlockLayer.WATERLOGGED);
                                    double resistance = Math.max(block.getResistance(), layer1.getResistance());
                                    blastForce -= (resistance / 5 + 0.3d) * STEP_LEN;
                                    if (blastForce > 0) {
                                        if (this.affectedBlocks.add(block)) {
                                            if (incendiary && random.nextDouble() <= fireSpawnChance) {
                                                this.fireIgnitions.add(block);
                                            }
                                            if (!layer1.isAir()) {
                                                this.affectedBlocks.add(layer1);
                                            }
                                        }
                                    }
                                }
                            }
                            if (!hasSafeRayForce(previousBlastForce, blastForce, STEP_LEN * 0.75d)) return false;
                            pointerX += vector.x;
                            pointerY += vector.y;
                            pointerZ += vector.z;
                        }
                    }
                }
            }
        }
        return true;
    }

    private int tryExplodeADenseNative(ExplosionScratch scratch, ThreadLocalRandom random,
                                       double rayDecay, int minBlockY, int maxBlockY) {
        NukkitNativeBackend backend = NukkitNative.backend();
        if (backend == null
                || !Double.isFinite(this.source.x)
                || !Double.isFinite(this.source.y)
                || !Double.isFinite(this.source.z)
                || !Double.isFinite(rayDecay)
                || rayDecay <= 0d
                || minBlockY > maxBlockY) {
            return 0;
        }
        int centerBx = NukkitMath.floorDouble(this.source.x);
        int centerBy = NukkitMath.floorDouble(this.source.y);
        int centerBz = NukkitMath.floorDouble(this.source.z);
        int originX = centerBx - DENSE_GRID_HALF;
        int originY = centerBy - DENSE_GRID_HALF;
        int originZ = centerBz - DENSE_GRID_HALF;

        int maxReach = Math.min(DENSE_GRID_HALF,
                (int) Math.ceil((this.size * 1.3d / rayDecay + 1.0d) * STEP_LEN) + 1);
        int bx0 = Math.max(originX, centerBx - maxReach);
        int bx1 = Math.min(originX + DENSE_GRID_MASK, centerBx + maxReach);
        int by0 = Math.max(minBlockY, Math.max(originY, centerBy - maxReach));
        int by1 = Math.min(maxBlockY, Math.min(originY + DENSE_GRID_MASK, centerBy + maxReach));
        int bz0 = Math.max(originZ, centerBz - maxReach);
        int bz1 = Math.min(originZ + DENSE_GRID_MASK, centerBz + maxReach);

        double[] denseRes = scratch.resistance;
        if (by0 <= by1 && bx0 <= bx1 && bz0 <= bz1) {
            int cxMin = bx0 >> 4;
            int cxMax = bx1 >> 4;
            int czMin = bz0 >> 4;
            int czMax = bz1 >> 4;
            int syMin = by0 >> 4;
            int syMax = by1 >> 4;

            for (int cx = cxMin; cx <= cxMax; cx++) {
                int xLo = Math.max(bx0, cx << 4);
                int xHi = Math.min(bx1, (cx << 4) | 15);
                for (int cz = czMin; cz <= czMax; cz++) {
                    int zLo = Math.max(bz0, cz << 4);
                    int zHi = Math.min(bz1, (cz << 4) | 15);
                    FullChunk chunk = this.level.getChunkIfLoaded(cx, cz);
                    if (chunk == null || chunk.getClass() != LevelDBChunk.class) {
                        return 0;
                    }
                    LevelDBChunk ldbChunk = (LevelDBChunk) chunk;
                    for (int sy = syMin; sy <= syMax; sy++) {
                        int yLo = Math.max(by0, sy << 4);
                        int yHi = Math.min(by1, (sy << 4) | 15);
                        ChunkSection sec = ldbChunk.getSection(sy);
                        if (sec == null || sec.getClass() == EmptyChunkSection.class) {
                            for (int bx = xLo; bx <= xHi; bx++) {
                                int dxShift = (bx - originX) << 10;
                                for (int bz = zLo; bz <= zHi; bz++) {
                                    int colOff = dxShift | ((bz - originZ) << 5);
                                    Arrays.fill(denseRes, colOff + (yLo - originY), colOff + (yHi - originY) + 1,
                                            AIR_RESISTANCE_SENTINEL);
                                }
                            }
                            continue;
                        }
                        if (sec.getClass() != LevelDBChunkSection.class) {
                            return 0;
                        }
                        LevelDBChunkSection ldbSec = (LevelDBChunkSection) sec;
                        int lx0 = xLo & 15;
                        int lx1 = xHi & 15;
                        int ly0 = yLo & 15;
                        int ly1 = yHi & 15;
                        int lz0 = zLo & 15;
                        int lz1 = zHi & 15;
                        int lenY = ly1 - ly0 + 1;
                        StateBlockStorage st0 = ldbSec.storageForLayer(0);
                        if (st0 == null) {
                            for (int bx = xLo; bx <= xHi; bx++) {
                                int dxShift = (bx - originX) << 10;
                                for (int bz = zLo; bz <= zHi; bz++) {
                                    int colOff = dxShift | ((bz - originZ) << 5);
                                    Arrays.fill(denseRes, colOff + (yLo - originY), colOff + (yHi - originY) + 1,
                                            AIR_RESISTANCE_SENTINEL);
                                }
                            }
                            continue;
                        }
                        if (st0.getClass() != StateBlockStorage.class) {
                            return 0;
                        }
                        double[] secRes0 = scratch.resolveSectionResistances(st0);
                        if (secRes0 == null) {
                            return 0;
                        }
                        StateBlockStorage st1 = ldbSec.storageForLayer(1);
                        if (st1 == null) {
                            int yOff = yLo - originY;
                            for (int lx = lx0, bx = xLo; lx <= lx1; lx++, bx++) {
                                int dxShift = (bx - originX) << 10;
                                int sxShift = lx << 8;
                                for (int lz = lz0, bz = zLo; lz <= lz1; lz++, bz++) {
                                    System.arraycopy(
                                            secRes0, sxShift | (lz << 4) | ly0,
                                            denseRes, (dxShift | ((bz - originZ) << 5)) + yOff,
                                            lenY);
                                }
                            }
                        } else {
                            if (st1.getClass() != StateBlockStorage.class) {
                                return 0;
                            }
                            double[] secRes1 = scratch.layer1SecScratch;
                            if (!st1.tryUnpackCanonicalBlastResistances(secRes1, scratch.palResScratch, AIR_RESISTANCE_SENTINEL)) {
                                return 0;
                            }
                            int yOff = yLo - originY;
                            for (int lx = lx0, bx = xLo; lx <= lx1; lx++, bx++) {
                                int dxShift = (bx - originX) << 10;
                                int sxShift = lx << 8;
                                for (int lz = lz0, bz = zLo; lz <= lz1; lz++, bz++) {
                                    int srcCol = sxShift | (lz << 4) | ly0;
                                    int dstCol = (dxShift | ((bz - originZ) << 5)) + yOff;
                                    for (int k = 0; k < lenY; k++) {
                                        double r0 = secRes0[srcCol + k];
                                        double r1 = secRes1[srcCol + k];
                                        denseRes[dstCol + k] = r0 == AIR_RESISTANCE_SENTINEL ? AIR_RESISTANCE_SENTINEL
                                                : (r1 == AIR_RESISTANCE_SENTINEL ? r0 : Math.max(r0, r1));
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        int gen = scratch.nextGeneration();
        int[] hitStamp = scratch.hitStamp;
        if (!this.affectedBlocks.isEmpty()) {
            for (Block existing : this.affectedBlocks) {
                int dx = existing.getFloorX() - originX;
                int dy = existing.getFloorY() - originY;
                int dz = existing.getFloorZ() - originZ;
                if (((dx | dy | dz) & ~DENSE_GRID_MASK) == 0) {
                    hitStamp[(dx << 10) | (dz << 5) | dy] = gen;
                }
            }
        }

        double[] rayForces = scratch.rayForces;
        double sz = this.size;
        for (int r = 0; r < 1352; r++) {
            rayForces[r] = sz * random.nextDouble(0.7, 1.3);
        }

        int[] hitOut = scratch.hitOut;
        int hitCount = backend.simExplosionRays(
                this.source.x, this.source.y, this.source.z,
                rayDecay, minBlockY, maxBlockY,
                originX, originY, originZ, gen,
                denseRes, hitStamp, rayForces, hitOut, hitOut.length);
        if (hitCount == -2) {
            this.numericalRefusal = true;
            return -1;
        }
        if (hitCount < 0) {
            return 0;
        }

        for (int i = 0; i < hitCount; i++) {
            int cellIdx = hitOut[i];
            int bx = originX + (cellIdx >>> 10);
            int bz = originZ + ((cellIdx >>> 5) & DENSE_GRID_MASK);
            int by = originY + (cellIdx & DENSE_GRID_MASK);
            Block block = this.level.getBlock(bx, by, bz, BlockLayer.NORMAL);
            if (this.affectedBlocks.add(block)) {
                Block layer1 = block.getLevelBlock(BlockLayer.WATERLOGGED);
                if (!layer1.isAir()) {
                    this.affectedBlocks.add(layer1);
                }
            }
        }
        return 1;
    }

    /**
     * Executes the explosion's effects on the world. This includes destroying blocks (if any),
     * harming and knocking back entities, and creating sounds and particles.
     *
     * @return {@code false} if explosion was canceled, otherwise {@code true}
     */
    public boolean explodeB() {
        if (!hasSafeExplosionNumbers(1.3d, 1d, STEP_LEN * 0.75d)) return false;
        LongOpenHashSet updateBlocks = null;
        Vector3 sourceVec = this.source.floor();
        double yield = (1d / this.size) * 100d;

        if (affectedBlocks == null) {
            affectedBlocks = new LinkedHashSet<>();
        }

        if (this.sourceObject instanceof ExplosionSource.EntitySource entitySource) {
            Entity exploder = entitySource.entity();
            List<Block> affectedBlocksList = new ArrayList<>(this.affectedBlocks);
            EntityExplodeEvent ev = new EntityExplodeEvent(exploder, this.source, affectedBlocksList, yield);
            ev.setIgnitions(fireIgnitions == null ? new LinkedHashSet<>(0) : fireIgnitions);
            this.level.getServer().getPluginManager().callEvent(ev);
            if (ev.isCancelled()) return false;
            yield = ev.getYield();
            affectedBlocks.clear();
            affectedBlocks.addAll(ev.getBlockList());
            fireIgnitions = ev.getIgnitions();
        } else if (this.sourceObject instanceof ExplosionSource.BlockSource blockSource) {
            BlockExplodeEvent ev = new BlockExplodeEvent(blockSource.block(), this.source, this.affectedBlocks,
                    fireIgnitions == null ? new LinkedHashSet<>(0) : fireIgnitions, yield, this.fireSpawnChance);
            this.level.getServer().getPluginManager().callEvent(ev);
            if (ev.isCancelled()) return false;
            yield = ev.getYield();
            affectedBlocks = ev.getAffectedBlocks();
            fireIgnitions = ev.getIgnitions();
        }

        if (!hasSafeExplosionNumbers(1.3d, 1d, STEP_LEN * 0.75d)) return false;

        double explosionSize = this.size * 2d;
        AxisAlignedBB explosionBB = new SimpleAxisAlignedBB(
                NukkitMath.floorDouble(this.source.x - explosionSize - 1),
                NukkitMath.floorDouble(this.source.y - explosionSize - 1),
                NukkitMath.floorDouble(this.source.z - explosionSize - 1),
                NukkitMath.ceilDouble(this.source.x + explosionSize + 1),
                NukkitMath.ceilDouble(this.source.y + explosionSize + 1),
                NukkitMath.ceilDouble(this.source.z + explosionSize + 1)
        );

        Entity[] nearbyEntities = this.level.getNearbyEntities(explosionBB,
                this.sourceObject instanceof ExplosionSource.EntitySource es ? es.entity() : null);

        for (Entity entity : nearbyEntities) {
            double distance = entity.distance(this.source) / explosionSize;
            if (distance > 1) continue;

            Vector3 motion = entity.subtract(this.source).normalize();
            float blockDensity = 1 - level.getBlockDensity(this.source, entity.boundingBox);
            double force = this.size * 2.0;
            double d = entity.distance(sourceVec) / force;
            double impact = (1.0 - d) * blockDensity;
            float damage = this.doesDamage ? (float) ((impact * impact + impact) / 2.0 * 7.0 * force + 1.0) : 0f;

            EntityDamageEvent damageEvent;
            if (this.sourceObject instanceof ExplosionSource.EntitySource es) {
                damageEvent = new EntityDamageByEntityEvent(es.entity(), entity, DamageCause.ENTITY_EXPLOSION, damage);
            } else if (this.sourceObject instanceof ExplosionSource.BlockSource bs) {
                damageEvent = new EntityDamageByBlockEvent(bs.block(), entity, DamageCause.BLOCK_EXPLOSION, damage);
            } else {
                damageEvent = new EntityDamageEvent(entity, DamageCause.BLOCK_EXPLOSION, damage);
            }
            entity.attack(damageEvent);

            if (!(entity instanceof EntityItem || entity instanceof EntityXPOrb)) {
                entity.motionX += motion.x * impact;
                entity.motionY += motion.y * impact;
                entity.motionZ += motion.z * impact;
            }
        }

        ItemBlock air = new ItemBlock(Block.get(BlockID.AIR));
        List<Vector3> smokePositions = new ArrayList<>();
        ThreadLocalRandom random = ThreadLocalRandom.current();

        for (Block originalBlock : new ArrayList<>(this.affectedBlocks)) {
            Block currentBlock = this.level.getBlock(originalBlock.getFloorX(), originalBlock.getFloorY(), originalBlock.getFloorZ(), originalBlock.layer);

            if (currentBlock.getId() != originalBlock.getId()) {
                continue;
            }

            if (currentBlock instanceof BlockTNT tnt) {
                Entity exploder = (this.sourceObject instanceof ExplosionSource.EntitySource es) ? es.entity() : null;
                tnt.prime(random.nextInt(10, 31), exploder);
            } else if (currentBlock instanceof BlockDecoratedPot pot) {
                dropDecoratedPot(pot, yield);
            } else {
                BlockEntity container = currentBlock.getLevel().getBlockEntity(currentBlock);
                if (container instanceof InventoryHolder inventoryHolder) {
                    if (container instanceof BlockEntityShulkerBox) {
                        this.level.dropItem(currentBlock.add(0.5, 0.5, 0.5), currentBlock.toItem());
                        inventoryHolder.getInventory().clearAll();
                    } else {
                        for (Item drop : inventoryHolder.getInventory().getContents().values()) {
                            this.level.dropItem(currentBlock.add(0.5, 0.5, 0.5), drop);
                        }
                        inventoryHolder.getInventory().clearAll();
                    }
                } else if (random.nextDouble() * 100 < yield) {
                    for (Item drop : currentBlock.getDrops(air)) {
                        this.level.dropItem(currentBlock.add(0.5, 0.5, 0.5), drop);
                    }
                }
            }

            if (random.nextInt(8) == 0) {
                smokePositions.add(currentBlock);
            }

            this.level.setBlock(new Vector3(currentBlock.getFloorX(), currentBlock.getFloorY(), currentBlock.getFloorZ()), currentBlock.layer, Block.get(BlockID.AIR));

            if (currentBlock.layer == 0) {
                Vector3 pos = new Vector3(currentBlock.x, currentBlock.y, currentBlock.z);
                for (BlockFace side : BlockFace.values()) {
                    Vector3 sideBlock = pos.getSide(side);
                    long index = Hash.hashBlock(sideBlock.getFloorX(), sideBlock.getFloorY(), sideBlock.getFloorZ());
                    if (!this.affectedBlocks.contains(sideBlock) && (updateBlocks == null || !updateBlocks.contains(index))) {
                        this.processBlockUpdate(sideBlock);
                        Block layer1 = this.level.getBlock(sideBlock, BlockLayer.WATERLOGGED);
                        if (!layer1.isAir()) {
                            this.processBlockUpdate(layer1);
                        }
                        if (updateBlocks == null) {
                            updateBlocks = new LongOpenHashSet();
                        }
                        updateBlocks.add(index);
                    }
                }
            }
        }

        if (fireIgnitions != null) {
            for (Vector3 pos : fireIgnitions) {
                Block toIgnite = level.getBlock(pos);
                if (toIgnite.isAir() && toIgnite.down().isSolid(BlockFace.UP)) {
                    level.setBlock(toIgnite, Block.get(BlockID.FIRE));
                }
            }
        }

        int count = smokePositions.size();
        CompoundTag data = new CompoundTag(new Object2ObjectOpenHashMap<>(count, 0.999999f))
                .putFloat("originX", (float) this.source.x)
                .putFloat("originY", (float) this.source.y)
                .putFloat("originZ", (float) this.source.z)
                .putFloat("radius", (float) this.size)
                .putInt("size", count);
        for (int i = 0; i < count; i++) {
            Vector3 pos = smokePositions.get(i);
            String prefix = "pos" + i;
            data.putFloat(prefix + "x", (float) pos.x);
            data.putFloat(prefix + "y", (float) pos.y);
            data.putFloat(prefix + "z", (float) pos.z);
        }

        this.sendExplosionEffects(this.source, data);

        Object initiator = null;
        if (this.sourceObject instanceof ExplosionSource.EntitySource entitySource) {
            initiator = entitySource.entity();
        } else if (this.sourceObject instanceof ExplosionSource.BlockSource blockSource) {
            initiator = blockSource.block();
        }
        this.level.getVibrationManager().callVibrationEvent(new VibrationEvent(initiator, this.source.clone(), VibrationType.EXPLODE));

        return true;
    }

    final void dropDecoratedPot(BlockDecoratedPot pot, double dropChance) {
        // 爆炸掉落率作用于陶罐本体，存放的物品沿用容器的掉落规则。
        if (level.getGameRules().getBoolean(GameRule.DO_TILE_DROPS)
                && ThreadLocalRandom.current().nextDouble() * 100 < dropChance) {
            level.dropItem(pot.add(0.5), pot.toItem());
        }
        BlockEntity tile = pot.getBlockEntity();
        if (tile != null) {
            tile.onBreak();
            tile.close();
        }
    }

    protected void sendExplosionEffects(Position center, CompoundTag data) {
        this.level.addParticle(new HugeExplodeSeedParticle(center));
        this.level.addSound(center, Sound.RANDOM_EXPLODE);
    }

    private void processBlockUpdate(Vector3 pos) {
        Block block = this.level.getBlock(pos);
        BlockUpdateEvent ev = new BlockUpdateEvent(block);
        this.level.getServer().getPluginManager().callEvent(ev);
        if (!ev.isCancelled()) {
            ev.getBlock().onUpdate(Level.BLOCK_UPDATE_NORMAL);
        }
    }
}
