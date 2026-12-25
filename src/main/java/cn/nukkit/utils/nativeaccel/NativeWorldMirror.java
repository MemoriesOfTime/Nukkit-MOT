package cn.nukkit.utils.nativeaccel;

import cn.nukkit.block.*;
import cn.nukkit.block.custom.CustomBlockManager;
import cn.nukkit.entity.Entity;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.ChunkSection;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.generic.EmptyChunkSection;
import cn.nukkit.level.format.leveldb.LevelDBProvider;
import cn.nukkit.level.format.leveldb.structure.BlockStateSnapshot;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection;
import cn.nukkit.level.format.leveldb.structure.StateBlockStorage;
import cn.nukkit.math.AxisAlignedBB;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;

import java.lang.ref.Cleaner;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Per-{@link Level} off-heap block-classification mirror backed by Rust {@code WorldMirror}.
 * <p>
 * Thread-safety model:
 * <ul>
 *   <li>All mirror mutations (chunk sync, unload pruning, close) acquire {@link #rwLock}'s write lock
 *       on the server primary thread.</li>
 *   <li>Steady-state primary-thread reads ({@code simStepWalkersBatch}, {@code simClipAabb},
 *       {@code simClearRay}) and background {@code WalkerRouteFinder} reads ({@code simAstarWalker})
 *       hold {@link #rwLock}'s shared read lock (non-blocking {@code tryLock()} on background threads).</li>
 *   <li>Native handle is freed deterministically in {@link #close()} and guarded by {@link NukkitNative#CLEANER}.</li>
 * </ul>
 */
public final class NativeWorldMirror implements AutoCloseable {

    private static final int VER_UNSYNCED = Integer.MIN_VALUE;
    private static final int VER_EMPTY_SECTION = -2;
    private static final int VER_SPECIAL_SECTION = -3;

    @FunctionalInterface
    public interface BlockCellClassifier {
        byte classify(BlockStateSnapshot snapshot);
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public static final class BatchSyncScratch {
        private static final int MAX_RETAINED_WORDS = 16 * 1024;
        private static final int MAX_RETAINED_PAL = 2048;
        private static final int MAX_RETAINED_SNAPS = 256;

        public final int[] secDesc = new int[32 * 7];
        public int[] allWords = new int[4096];
        public byte[] allPal = new byte[256];
        private BlockStateSnapshot[] snapScratch = new BlockStateSnapshot[64];
        public int secCount;
        public int wordsPos;
        public int palPos;

        void reset() {
            this.secCount = 0;
            this.wordsPos = 0;
            this.palPos = 0;
        }

        public void ensureWordsCapacity(int needed) {
            if (needed > this.allWords.length) {
                this.allWords = Arrays.copyOf(this.allWords, Math.max(needed, this.allWords.length << 1));
            }
        }

        public void ensurePalCapacity(int needed) {
            if (needed > this.allPal.length) {
                this.allPal = Arrays.copyOf(this.allPal, Math.max(needed, this.allPal.length << 1));
            }
        }

        public BlockStateSnapshot[] ensureSnapScratch(int needed) {
            if (needed > this.snapScratch.length) {
                this.snapScratch = new BlockStateSnapshot[Math.max(needed, this.snapScratch.length << 1)];
            }
            return this.snapScratch;
        }

        public void appendSingleton(int sy, byte cellClass) {
            int base = this.secCount * 7;
            this.secDesc[base] = sy;
            this.secDesc[base + 1] = 0;
            this.secDesc[base + 2] = 0;
            this.secDesc[base + 3] = 0;
            this.secDesc[base + 4] = cellClass & 0xFF;
            this.secDesc[base + 5] = 0;
            this.secDesc[base + 6] = 0;
            this.secCount++;
        }

        public void commitPacked(int sy, int mode, int wOff, int wLen, int bits, int pOff, int pLen) {
            int base = this.secCount * 7;
            this.secDesc[base] = sy;
            this.secDesc[base + 1] = mode;
            this.secDesc[base + 2] = wOff;
            this.secDesc[base + 3] = wLen;
            this.secDesc[base + 4] = bits;
            this.secDesc[base + 5] = pOff;
            this.secDesc[base + 6] = pLen;
            this.wordsPos = wOff + wLen;
            this.palPos = pOff + pLen;
            this.secCount++;
        }

        void trimAfterUse() {
            Arrays.fill(this.snapScratch, null);
            if (this.allWords.length > MAX_RETAINED_WORDS) {
                this.allWords = new int[4096];
            }
            if (this.allPal.length > MAX_RETAINED_PAL) {
                this.allPal = new byte[256];
            }
            if (this.snapScratch.length > MAX_RETAINED_SNAPS) {
                this.snapScratch = new BlockStateSnapshot[64];
            }
        }
    }

    private static final class NativeHandleState implements Runnable {
        final NukkitNativeBackend backend;
        final AtomicLong handle;

        NativeHandleState(NukkitNativeBackend backend, long rawHandle) {
            this.backend = backend;
            this.handle = new AtomicLong(rawHandle);
        }

        @Override
        public void run() {
            long h = this.handle.getAndSet(0L);
            if (h != 0L) {
                this.backend.simWorldDestroy(h);
            }
        }
    }

    private static final class SyncedChunk {
        final NativeWorldMirror owner;
        final long key;
        final int cx;
        final int cz;
        final int minSy;
        final int maxSy;
        LevelDBChunk chunkRef;
        long lastMutationRevision;
        final int[] sectionVersions;
        final StateBlockStorage[] sectionStorages;
        // 3x3 neighborhood links (index (dx + 1) * 3 + (dz + 1)), valid while neighGen == owner.pruneGen.
        SyncedChunk[] neighbors;
        int neighGen = -1;
        boolean neighHasNull;
        long nullCheckMapVersion;
        long validatedEpoch = Long.MIN_VALUE;

        SyncedChunk(NativeWorldMirror owner, long key, int cx, int cz, int minSy, int maxSy, LevelDBChunk chunkRef) {
            this.owner = owner;
            this.key = key;
            this.cx = cx;
            this.cz = cz;
            this.minSy = minSy;
            this.maxSy = maxSy;
            this.chunkRef = chunkRef;
            this.lastMutationRevision = Long.MIN_VALUE;
            int secLen = Math.max(1, maxSy - minSy + 1);
            this.sectionVersions = new int[secLen];
            this.sectionStorages = new StateBlockStorage[secLen];
            Arrays.fill(this.sectionVersions, VER_UNSYNCED);
        }
    }

    private static final class BlockClassTable {
        final Class<?>[] expectedClasses;
        final byte[] cellById;
        final boolean[] metaSafe;

        BlockClassTable(Class<?>[] expectedClasses, byte[] cellById, boolean[] metaSafe) {
            this.expectedClasses = expectedClasses;
            this.cellById = cellById;
            this.metaSafe = metaSafe;
        }
    }

    private static volatile BlockClassTable blockClassTable;

    private static boolean isExcludedBlockId(int id) {
        return id == BlockID.WATER
                || id == BlockID.STILL_WATER
                || id == BlockID.LAVA
                || id == BlockID.STILL_LAVA
                || id == BlockID.FIRE
                || id == BlockID.SOUL_FIRE
                || id == BlockID.CACTUS
                || id == BlockID.MAGMA
                || id == BlockID.POWDER_SNOW
                || id == BlockID.SWEET_BERRY_BUSH
                || id == BlockID.WITHER_ROSE
                || id == BlockID.CAMPFIRE_BLOCK
                || id == BlockID.SOUL_CAMPFIRE_BLOCK
                || id == BlockID.NETHER_PORTAL
                || id == BlockID.END_PORTAL
                || id == BlockID.COBWEB
                || id == BlockID.BUBBLE_COLUMN
                || id == BlockID.POINTED_DRIPSTONE
                || id == BlockID.SOUL_SAND
                || id == BlockID.SLIME_BLOCK
                || id == BlockID.HONEY_BLOCK
                || id == BlockID.LIGHT_BLOCK
                || id == BlockID.LADDER
                || id == BlockID.VINES
                || id == BlockID.TWISTING_VINES
                || id == BlockID.WEEPING_VINES
                || id == BlockID.CAVE_VINES
                || id == BlockID.CAVE_VINES_BODY_WITH_BERRIES
                || id == BlockID.CAVE_VINES_HEAD_WITH_BERRIES
                || id == BlockID.SCAFFOLDING
                || id == BlockID.SIGN_POST
                || id == BlockID.WALL_SIGN
                || id == BlockID.SNOW_LAYER
                || id == BlockID.FARMLAND
                || id == BlockID.BARRIER
                || id == BlockID.INVISIBLE_BEDROCK;
    }

    private static boolean isExcludedPrototype(Block proto) {
        return proto == null
                || proto instanceof BlockUnknown
                || proto instanceof BlockLiquid
                || proto instanceof BlockFire
                || proto instanceof BlockCactus
                || proto instanceof BlockMagma
                || proto instanceof BlockPowderSnow
                || proto instanceof BlockSweetBerryBush
                || proto instanceof BlockCobweb
                || proto instanceof BlockSignPost
                || proto instanceof BlockFence
                || proto instanceof BlockFenceGate
                || proto instanceof BlockWall
                || proto instanceof BlockDoor
                || proto instanceof BlockTrapdoor
                || proto instanceof BlockStairs
                || proto instanceof BlockSlab
                || proto instanceof BlockThin
                || proto instanceof BlockLadder
                || proto instanceof BlockVine
                || proto instanceof BlockScaffolding
                || proto instanceof BlockPressurePlateBase
                || proto instanceof BlockTripWire
                || proto instanceof BlockBell
                || proto instanceof BlockSculkShrieker
                || proto instanceof BlockDripleafBig
                || proto instanceof BlockSnowLayer
                || proto instanceof BlockBubbleColumn
                || proto instanceof BlockNetherPortal
                || proto instanceof BlockEndPortal
                || proto instanceof BlockCampfire
                || proto instanceof BlockSlime
                || proto instanceof BlockHoneyBlock
                || proto instanceof BlockSoulSand
                || proto instanceof BlockLightBlock
                || proto instanceof BlockBarrier
                || proto.hasEntityCollision()
                || proto.hasDynamicCollision()
                || !proto.getClass().getName().startsWith("cn.nukkit.block.");
    }

    private static BlockClassTable getBlockClassTable() {
        BlockClassTable cached = blockClassTable;
        if (cached != null) {
            return cached;
        }
        @SuppressWarnings("rawtypes")
        Class[] list = Block.list;
        if (list == null) {
            return null;
        }
        int len = Math.min(list.length, CustomBlockManager.LOWEST_CUSTOM_BLOCK_ID);
        Class<?>[] expected = new Class<?>[len];
        byte[] cells = new byte[len];
        boolean[] metaSafe = new boolean[len];
        Arrays.fill(cells, NukkitNativeBackend.CELL_SPECIAL_FALLBACK);

        for (int id = 0; id < len; id++) {
            Class<?> cls = list[id];
            expected[id] = cls;
            if (cls == null) {
                continue;
            }
            if (id == BlockID.AIR) {
                if (cls == BlockAir.class) {
                    cells[id] = NukkitNativeBackend.CELL_AIR;
                    metaSafe[id] = true;
                }
                continue;
            }
            if (isExcludedBlockId(id)) {
                continue;
            }
            try {
                Block proto = Block.get(id, 0);
                if (proto == null || isExcludedPrototype(proto) || proto.hasEntityCollision()) {
                    continue;
                }
                if (isUnitSolidCube(proto)) {
                    double friction = proto.getFrictionFactor();
                    byte clsByte;
                    if (friction == 0.6) {
                        clsByte = NukkitNativeBackend.CELL_SOLID_STD;
                    } else if (friction == 0.98) {
                        clsByte = NukkitNativeBackend.CELL_SOLID_ICE;
                    } else if (friction == 0.989) {
                        clsByte = NukkitNativeBackend.CELL_SOLID_BLUE_ICE;
                    } else {
                        continue;
                    }
                    if (allMetasMatchFullCube(id, friction)) {
                        cells[id] = clsByte;
                        metaSafe[id] = true;
                    }
                } else if (isDryPassable(proto) && allMetasMatchPassableDry(id)) {
                    cells[id] = NukkitNativeBackend.CELL_PASSABLE_DRY;
                    metaSafe[id] = true;
                }
            } catch (Throwable ignored) {
                cells[id] = NukkitNativeBackend.CELL_SPECIAL_FALLBACK;
                metaSafe[id] = false;
            }
        }
        BlockClassTable built = new BlockClassTable(expected, cells, metaSafe);
        blockClassTable = built;
        return built;
    }

    private static boolean declaresOnBlock(Class<?> cls, String name, Class<?>... params) {
        try {
            return cls.getMethod(name, params).getDeclaringClass() == Block.class;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    private static boolean declaresProtectedOnBlock(Class<?> cls, String name) {
        Class<?> cur = cls;
        while (cur != null && cur != Object.class) {
            try {
                cur.getDeclaredMethod(name);
                return cur == Block.class;
            } catch (NoSuchMethodException ignored) {
                cur = cur.getSuperclass();
            }
        }
        return false;
    }

    private static boolean hasStandardUnitCubeMethods(Class<?> cls) {
        return declaresOnBlock(cls, "addCollisionBoxesToList", AxisAlignedBB.class, List.class)
                && declaresOnBlock(cls, "collidesWithBB", AxisAlignedBB.class)
                && declaresOnBlock(cls, "collidesWithBB", AxisAlignedBB.class, boolean.class)
                && declaresOnBlock(cls, "onEntityCollide", Entity.class)
                && declaresOnBlock(cls, "getBoundingBox")
                && declaresOnBlock(cls, "getCollisionBoundingBox")
                && declaresOnBlock(cls, "getMinX")
                && declaresOnBlock(cls, "getMinY")
                && declaresOnBlock(cls, "getMinZ")
                && declaresOnBlock(cls, "getMaxX")
                && declaresOnBlock(cls, "getMaxY")
                && declaresOnBlock(cls, "getMaxZ")
                && declaresProtectedOnBlock(cls, "recalculateBoundingBox")
                && declaresProtectedOnBlock(cls, "recalculateCollisionBoundingBox");
    }

    private static boolean hasStandardPassableMethods(Class<?> cls) {
        return declaresOnBlock(cls, "addCollisionBoxesToList", AxisAlignedBB.class, List.class)
                && declaresOnBlock(cls, "collidesWithBB", AxisAlignedBB.class)
                && declaresOnBlock(cls, "collidesWithBB", AxisAlignedBB.class, boolean.class)
                && declaresOnBlock(cls, "onEntityCollide", Entity.class);
    }

    private static boolean isUnitSolidCube(Block block) {
        if (block == null || !hasStandardUnitCubeMethods(block.getClass())
                || block.canPassThrough() || !block.isSolid() || block.canBeFlowedInto()
                || block.hasEntityCollision() || block.getId() == BlockID.BARRIER) {
            return false;
        }
        block.x = 0;
        block.y = 0;
        block.z = 0;
        block.level = null;
        AxisAlignedBB bb = block.getBoundingBox();
        if (bb == null || bb.getMinX() != 0.0 || bb.getMinY() != 0.0 || bb.getMinZ() != 0.0
                || bb.getMaxX() != 1.0 || bb.getMaxY() != 1.0 || bb.getMaxZ() != 1.0) {
            return false;
        }
        AxisAlignedBB col = block.getCollisionBoundingBox();
        return col != null && col.getMinX() == 0.0 && col.getMinY() == 0.0 && col.getMinZ() == 0.0
                && col.getMaxX() == 1.0 && col.getMaxY() == 1.0 && col.getMaxZ() == 1.0;
    }

    private static boolean isDryPassable(Block block) {
        if (block == null || !hasStandardPassableMethods(block.getClass())
                || !block.canPassThrough() || block.isSolid() || block.hasEntityCollision()
                || block instanceof BlockLiquid) {
            return false;
        }
        block.x = 0;
        block.y = 0;
        block.z = 0;
        block.level = null;
        return block.getCollisionBoundingBox() == null && block.getBoundingBox() == null;
    }

    private static boolean allMetasMatchFullCube(int id, double expectedFriction) {
        for (int meta = 1; meta < 16; meta++) {
            Block b = Block.get(id, meta);
            if (!isUnitSolidCube(b) || b.getFrictionFactor() != expectedFriction) {
                return false;
            }
        }
        return true;
    }

    private static boolean allMetasMatchPassableDry(int id) {
        for (int meta = 1; meta < 16; meta++) {
            if (!isDryPassable(Block.get(id, meta))) {
                return false;
            }
        }
        return true;
    }

    public static byte classifySnapshot(BlockStateSnapshot snapshot) {
        if (snapshot == null || snapshot.isCustom()) {
            return NukkitNativeBackend.CELL_SPECIAL_FALLBACK;
        }
        int id = snapshot.getLegacyId();
        int meta = snapshot.getLegacyData();
        if (meta < 0 || meta > 15) {
            return NukkitNativeBackend.CELL_SPECIAL_FALLBACK;
        }
        BlockClassTable tbl = getBlockClassTable();
        if (tbl == null || id < 0 || id >= tbl.cellById.length || !tbl.metaSafe[id]) {
            return NukkitNativeBackend.CELL_SPECIAL_FALLBACK;
        }
        @SuppressWarnings("rawtypes")
        Class[] list = Block.list;
        if (list == null || id >= list.length || list[id] != tbl.expectedClasses[id]) {
            return NukkitNativeBackend.CELL_SPECIAL_FALLBACK;
        }
        return tbl.cellById[id];
    }

    private final NukkitNativeBackend backend;
    private final NativeHandleState handleState;
    private final Cleaner.Cleanable cleanable;
    private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();
    private final Long2ObjectOpenHashMap<SyncedChunk> syncedChunks = new Long2ObjectOpenHashMap<>(64);
    private final LongArrayList pruneScratch = new LongArrayList(16);
    private final BatchSyncScratch batchSyncScratch = new BatchSyncScratch();
    private byte[] paletteScratch = new byte[64];
    private int lastProviderEpoch = Integer.MIN_VALUE;
    /** False when the provider cannot vouch for loaded-chunk identity (epoch 0): every check revalidates. */
    private boolean epochTrusted;
    /** Bumped whenever a mirrored chunk entry is pruned, removed or replaced: invalidates neighborhood links. */
    private int pruneGen;
    /**
     * Advanced by the walker batch engine at tick start and whenever Java entity code may have run
     * (fallback updates, commits with events). Within one epoch no block can change, so each center
     * chunk's neighborhood is validated once per epoch instead of once per mob.
     */
    private long batchEpoch;
    private BaseFullChunk lastSyncedChunk;
    private long lastSyncedBatchEpoch = Long.MIN_VALUE;
    private static final ThreadLocal<double[]> CLIP_BB_SCRATCH = ThreadLocal.withInitial(() -> new double[6]);
    private static final ThreadLocal<double[]> CLIP_DELTA_SCRATCH = ThreadLocal.withInitial(() -> new double[3]);

    private NativeWorldMirror(NukkitNativeBackend backend, long rawHandle) {
        this.backend = backend;
        this.handleState = new NativeHandleState(backend, rawHandle);
        this.cleanable = NukkitNative.CLEANER.register(this, this.handleState);
    }

    public static NativeWorldMirror createIfAvailable() {
        NukkitNativeBackend b = NukkitNative.backend();
        if (b == null) {
            return null;
        }
        long raw = b.simWorldCreate();
        if (raw == 0L) {
            return null;
        }
        return new NativeWorldMirror(b, raw);
    }

    public long rawHandle() {
        return this.handleState.handle.get();
    }

    public ReentrantReadWriteLock.ReadLock readLock() {
        return this.rwLock.readLock();
    }

    /**
     * Checks provider chunk load/unload epoch once per tick and evicts any unloaded or replaced chunks.
     * Must be called from the primary server thread.
     */
    public void beginPrimaryTick(Level level, LevelDBProvider provider, long currentTick) {
        pruneIfEpochChanged(level, provider);
    }

    /**
     * Evicts unloaded or replaced chunks whenever the provider's loaded-chunk epoch moves.
     * An unchanged non-zero epoch guarantees every mirrored {@code chunkRef} is still the loaded chunk,
     * so steady-state checks need only one volatile revision read per chunk (no map or level lookups).
     */
    private void invalidateLocalNeighborhood(int cx, int cz) {
        this.lastSyncedChunk = null;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                SyncedChunk nb = this.syncedChunks.get(Level.chunkHash(cx + dx, cz + dz));
                if (nb != null) {
                    nb.neighGen = -1;
                    nb.validatedEpoch = Long.MIN_VALUE;
                }
            }
        }
    }

    private void pruneIfEpochChanged(Level level, LevelDBProvider provider) {
        int curEpoch = provider.getMirroredChunkMutationEpoch();
        if (curEpoch != 0 && curEpoch == this.lastProviderEpoch) {
            return;
        }
        this.lastProviderEpoch = curEpoch;
        this.epochTrusted = curEpoch != 0;
        this.lastSyncedChunk = null;
        if (this.syncedChunks.isEmpty()) {
            return;
        }
        this.pruneScratch.clear();
        for (SyncedChunk sc : this.syncedChunks.values()) {
            BaseFullChunk loaded = level.getChunkIfLoaded(sc.cx, sc.cz);
            if (loaded != sc.chunkRef) {
                this.pruneScratch.add(sc.key);
            }
        }
        if (this.pruneScratch.isEmpty()) {
            return;
        }
        int pruneCount = this.pruneScratch.size();
        this.rwLock.writeLock().lock();
        try {
            long h = this.handleState.handle.get();
            for (int i = 0; i < pruneCount; i++) {
                SyncedChunk removed = this.syncedChunks.remove(this.pruneScratch.getLong(i));
                if (removed != null) {
                    if (removed.chunkRef.nativeMirrorNode == removed) {
                        removed.chunkRef.nativeMirrorNode = null;
                    }
                    if (h != 0L) {
                        this.backend.simWorldRemoveChunk(h, removed.cx, removed.cz, removed.minSy, removed.maxSy);
                    }
                    if (pruneCount <= 8) {
                        invalidateLocalNeighborhood(removed.cx, removed.cz);
                    }
                }
            }
            if (pruneCount > 8) {
                this.pruneGen++;
            }
        } finally {
            this.rwLock.writeLock().unlock();
            this.pruneScratch.clear();
        }
    }

    /**
     * Ensures the 3x3 chunk neighborhood around {@code center} is up-to-date in off-heap Rust memory.
     * Tiny inlineable fast path avoids redundant volatile reads across mobs in the same batchEpoch.
     */
    public void ensureNeighborhoodSynced(Level level, LevelDBProvider provider, BaseFullChunk center,
                                         int cx, int cz, long currentTick) {
        int curEpoch = provider.getMirroredChunkMutationEpoch();
        if (curEpoch != 0 && curEpoch == this.lastProviderEpoch && this.epochTrusted) {
            long epoch = this.batchEpoch;
            if (center == this.lastSyncedChunk && this.lastSyncedBatchEpoch == epoch
                    && (!(center.nativeMirrorNode instanceof SyncedChunk lc) || !lc.neighHasNull
                        || (lc.nullCheckMapVersion != 0L && lc.nullCheckMapVersion == provider.getLoadedChunkMapVersion()))) {
                return;
            }
            long mapVer;
            if (center.nativeMirrorNode instanceof SyncedChunk c
                    && c.validatedEpoch == epoch && c.owner == this && c.chunkRef == center
                    && c.neighGen == this.pruneGen
                    && (!c.neighHasNull || ((mapVer = provider.getLoadedChunkMapVersion()) != 0L
                        && c.nullCheckMapVersion == mapVer))) {
                this.lastSyncedChunk = center;
                this.lastSyncedBatchEpoch = epoch;
                return;
            }
        }
        ensureNeighborhoodSyncedSlow(level, provider, center, cx, cz, currentTick);
    }

    private void ensureNeighborhoodSyncedSlow(Level level, LevelDBProvider provider, BaseFullChunk center,
                                              int cx, int cz, long currentTick) {
        pruneIfEpochChanged(level, provider);
        long curMapVer = provider.getLoadedChunkMapVersion();
        if (this.epochTrusted && center.nativeMirrorNode instanceof SyncedChunk c
                && c.owner == this && c.chunkRef == center && c.neighGen == this.pruneGen
                && (!c.neighHasNull || (curMapVer != 0L && c.nullCheckMapVersion == curMapVer))) {
            if (c.validatedEpoch == this.batchEpoch) {
                this.lastSyncedChunk = center;
                this.lastSyncedBatchEpoch = this.batchEpoch;
                return;
            }
            SyncedChunk[] nb = c.neighbors;
            for (int i = 0; i < 9; i++) {
                SyncedChunk n = nb[i];
                if (n == null) {
                    continue;
                }
                long rev = n.chunkRef.getChanges();
                if (rev != n.lastMutationRevision) {
                    syncChunkWriteLocked(level, n.chunkRef, n.key, n, rev);
                }
            }
            if (c.neighGen == this.pruneGen) {
                c.validatedEpoch = this.batchEpoch;
                this.lastSyncedChunk = center;
                this.lastSyncedBatchEpoch = this.batchEpoch;
                return;
            }
        }
        long mapVerBefore = provider.getLoadedChunkMapVersion();
        boolean hasDeferredNull = false;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                hasDeferredNull |= ensureChunkSynced(level, provider, cx + dx, cz + dz, currentTick);
            }
        }
        SyncedChunk c = this.syncedChunks.get(Level.chunkHash(cx, cz));
        if (c == null || c.chunkRef != center) {
            return;
        }
        SyncedChunk[] nb = c.neighbors != null ? c.neighbors : new SyncedChunk[9];
        boolean hasNull = false;
        int i = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                SyncedChunk n = this.syncedChunks.get(Level.chunkHash(cx + dx, cz + dz));
                nb[i++] = n;
                hasNull |= n == null;
            }
        }
        long mapVerAfter = provider.getLoadedChunkMapVersion();
        c.neighbors = nb;
        c.neighHasNull = hasNull;
        c.nullCheckMapVersion = (!hasDeferredNull && hasNull && mapVerBefore != 0L && mapVerBefore == mapVerAfter)
                ? mapVerBefore : 0L;
        c.neighGen = this.pruneGen;
        c.validatedEpoch = this.batchEpoch;
        center.nativeMirrorNode = c;
        this.lastSyncedChunk = center;
        this.lastSyncedBatchEpoch = this.batchEpoch;
    }

    /** Starts a new validation epoch: called whenever Java entity code may have mutated blocks. */
    public void advanceBatchEpoch() {
        this.batchEpoch++;
        this.lastSyncedChunk = null;
    }

    /**
     * Ensures {@code (cx, cz)} is mirrored; returns {@code true} if the chunk is loaded with
     * transient {@code hasDeferredBlockUpdates()} (so its absence from {@code syncedChunks} must not
     * be cached across ticks under {@code nullCheckMapVersion}).
     */
    public boolean ensureChunkSynced(Level level, LevelDBProvider provider, int cx, int cz, long currentTick) {
        pruneIfEpochChanged(level, provider);
        long key = Level.chunkHash(cx, cz);
        SyncedChunk existing = this.syncedChunks.get(key);
        if (existing != null && this.epochTrusted) {
            long rev = existing.chunkRef.getChanges();
            if (rev == existing.lastMutationRevision) {
                return false;
            }
            syncChunkWriteLocked(level, existing.chunkRef, key, existing, rev);
            return false;
        }
        BaseFullChunk raw = level.getChunkIfLoaded(cx, cz);
        if (raw == null || raw.getClass() != LevelDBChunk.class
                || raw.getProvider() != provider) {
            if (existing != null) {
                removeSyncedChunkLocked(cx, cz, key, existing);
            }
            return false;
        }
        LevelDBChunk chunk = (LevelDBChunk) raw;
        long rev = chunk.getChanges();
        if (existing != null && existing.chunkRef == chunk && existing.lastMutationRevision == rev) {
            return false;
        }
        syncChunkWriteLocked(level, chunk, key, existing, rev);
        return false;
    }

    public void onChunkUnloaded(int cx, int cz) {
        long key = Level.chunkHash(cx, cz);
        SyncedChunk existing = this.syncedChunks.get(key);
        if (existing != null) {
            removeSyncedChunkLocked(cx, cz, key, existing);
        }
    }

    private void removeSyncedChunkLocked(int cx, int cz, long key, SyncedChunk existing) {
        this.rwLock.writeLock().lock();
        try {
            if (existing.chunkRef.nativeMirrorNode == existing) {
                existing.chunkRef.nativeMirrorNode = null;
            }
            long h = this.handleState.handle.get();
            if (h != 0L) {
                this.backend.simWorldRemoveChunk(h, cx, cz, existing.minSy, existing.maxSy);
            }
            this.syncedChunks.remove(key);
            invalidateLocalNeighborhood(cx, cz);
        } finally {
            this.rwLock.writeLock().unlock();
        }
    }

    /**
     * Lock-free primary-thread pre-check before acquiring {@code rwLock.writeLock()}: entity chunk crossings
     * ({@code addEntity}/{@code removeEntity}) and tile/entity metadata writes bump {@code chunk.getMutationRevision()}
     * without changing any block {@code ChunkSection} version. Skipping {@code writeLock()} when all section
     * versions still match avoids main-thread contention against background {@code WalkerRouteFinder} A* readers.
     */
    private static boolean hasAnySectionVersionChange(LevelDBChunk chunk, SyncedChunk sc, int minSy, int maxSy) {
        int[] vers = sc.sectionVersions;
        StateBlockStorage[] stors = sc.sectionStorages;
        for (int sy = minSy; sy <= maxSy; sy++) {
            int idx = sy - minSy;
            int expected = vers[idx];
            ChunkSection section = chunk.getSection(sy);
            if (section == null || section.getClass() == EmptyChunkSection.class) {
                if (expected != VER_EMPTY_SECTION || stors[idx] != null) {
                    return true;
                }
                continue;
            }
            if (section.getClass() != LevelDBChunkSection.class) {
                if (expected != VER_SPECIAL_SECTION || stors[idx] != null) {
                    return true;
                }
                continue;
            }
            LevelDBChunkSection ldbSec = (LevelDBChunkSection) section;
            if (ldbSec.hasNonEmptyLayer1()) {
                if (expected != VER_SPECIAL_SECTION || stors[idx] != null) {
                    return true;
                }
                continue;
            }
            StateBlockStorage storage = ldbSec.layer0StorageOrNull();
            if (storage == null) {
                if (expected != VER_EMPTY_SECTION || stors[idx] != null) {
                    return true;
                }
                continue;
            }
            if (stors[idx] != storage || storage.getVersion() != expected) {
                return true;
            }
        }
        return false;
    }

    private void syncChunkWriteLocked(Level level, LevelDBChunk chunk, long key, SyncedChunk existing, long rev) {
        int minSy = level.getMinBlockY() >> 4;
        int maxSy = level.getMaxBlockY() >> 4;
        if (existing != null && existing.chunkRef == chunk && existing.minSy == minSy && existing.maxSy == maxSy
                && !hasAnySectionVersionChange(chunk, existing, minSy, maxSy)) {
            existing.lastMutationRevision = rev;
            return;
        }
        this.rwLock.writeLock().lock();
        try {
            long h = this.handleState.handle.get();
            if (h == 0L) {
                return;
            }
            SyncedChunk sc = existing;
            boolean changed = false;
            if (sc == null || sc.chunkRef != chunk || sc.minSy != minSy || sc.maxSy != maxSy) {
                if (sc != null) {
                    if (sc.chunkRef.nativeMirrorNode == sc) {
                        sc.chunkRef.nativeMirrorNode = null;
                    }
                    this.backend.simWorldRemoveChunk(h, sc.cx, sc.cz, sc.minSy, sc.maxSy);
                    invalidateLocalNeighborhood(sc.cx, sc.cz);
                }
                sc = new SyncedChunk(this, key, chunk.getX(), chunk.getZ(), minSy, maxSy, chunk);
                chunk.nativeMirrorNode = sc;
                this.syncedChunks.put(key, sc);
                changed = true;
            } else if (chunk.nativeMirrorNode != sc) {
                chunk.nativeMirrorNode = sc;
            }
            int cx = sc.cx;
            int cz = sc.cz;
            int secSpan = maxSy - minSy + 1;
            if (secSpan > 0 && secSpan <= 32) {
                BatchSyncScratch bsc = this.batchSyncScratch;
                bsc.reset();
                try {
                    for (int sy = minSy; sy <= maxSy; sy++) {
                        int idx = sy - minSy;
                        ChunkSection section = chunk.getSection(sy);
                        if (section == null || section.getClass() == EmptyChunkSection.class) {
                            if (sc.sectionVersions[idx] != VER_EMPTY_SECTION || sc.sectionStorages[idx] != null) {
                                bsc.appendSingleton(sy, NukkitNativeBackend.CELL_AIR);
                                sc.sectionVersions[idx] = VER_EMPTY_SECTION;
                                sc.sectionStorages[idx] = null;
                                changed = true;
                            }
                            continue;
                        }
                        if (section.getClass() != LevelDBChunkSection.class) {
                            if (sc.sectionVersions[idx] != VER_SPECIAL_SECTION || sc.sectionStorages[idx] != null) {
                                bsc.appendSingleton(sy, NukkitNativeBackend.CELL_SPECIAL_FALLBACK);
                                sc.sectionVersions[idx] = VER_SPECIAL_SECTION;
                                sc.sectionStorages[idx] = null;
                                changed = true;
                            }
                            continue;
                        }
                        LevelDBChunkSection ldbSec = (LevelDBChunkSection) section;
                        if (ldbSec.hasNonEmptyLayer1()) {
                            if (sc.sectionVersions[idx] != VER_SPECIAL_SECTION || sc.sectionStorages[idx] != null) {
                                bsc.appendSingleton(sy, NukkitNativeBackend.CELL_SPECIAL_FALLBACK);
                                sc.sectionVersions[idx] = VER_SPECIAL_SECTION;
                                sc.sectionStorages[idx] = null;
                                changed = true;
                            }
                            continue;
                        }
                        StateBlockStorage storage = ldbSec.layer0StorageOrNull();
                        if (storage == null) {
                            if (sc.sectionVersions[idx] != VER_EMPTY_SECTION || sc.sectionStorages[idx] != null) {
                                bsc.appendSingleton(sy, NukkitNativeBackend.CELL_AIR);
                                sc.sectionVersions[idx] = VER_EMPTY_SECTION;
                                sc.sectionStorages[idx] = null;
                                changed = true;
                            }
                            continue;
                        }
                        int curVer = storage.getVersion();
                        if (sc.sectionStorages[idx] == storage && curVer == sc.sectionVersions[idx]) {
                            continue;
                        }
                        changed = true;
                        int stagedVer = storage.stageForNativeChunkBatch(bsc, sy, NativeWorldMirror::classifySnapshot);
                        if (stagedVer == Integer.MIN_VALUE) {
                            bsc.appendSingleton(sy, NukkitNativeBackend.CELL_SPECIAL_FALLBACK);
                            sc.sectionVersions[idx] = VER_SPECIAL_SECTION;
                            sc.sectionStorages[idx] = null;
                        } else {
                            sc.sectionVersions[idx] = stagedVer;
                            sc.sectionStorages[idx] = storage;
                        }
                    }
                    if (bsc.secCount > 0 || changed) {
                        int rc = this.backend.simWorldSyncChunkBatch(
                                h, cx, cz, bsc.secCount, bsc.secDesc,
                                bsc.allWords, bsc.wordsPos,
                                bsc.allPal, bsc.palPos,
                                changed);
                        if (rc == 0) {
                            sc.lastMutationRevision = rev;
                            return;
                        }
                        Arrays.fill(sc.sectionVersions, VER_UNSYNCED);
                        Arrays.fill(sc.sectionStorages, null);
                    } else {
                        sc.lastMutationRevision = rev;
                        return;
                    }
                } finally {
                    bsc.trimAfterUse();
                }
            }
            for (int sy = minSy; sy <= maxSy; sy++) {
                int idx = sy - minSy;
                ChunkSection section = chunk.getSection(sy);
                if (section == null || section.getClass() == EmptyChunkSection.class) {
                    if (sc.sectionVersions[idx] != VER_EMPTY_SECTION || sc.sectionStorages[idx] != null) {
                        this.backend.simWorldSyncSingleton(h, cx, cz, sy, VER_EMPTY_SECTION, NukkitNativeBackend.CELL_AIR);
                        sc.sectionVersions[idx] = VER_EMPTY_SECTION;
                        sc.sectionStorages[idx] = null;
                        changed = true;
                    }
                    continue;
                }
                if (section.getClass() != LevelDBChunkSection.class) {
                    if (sc.sectionVersions[idx] != VER_SPECIAL_SECTION || sc.sectionStorages[idx] != null) {
                        this.backend.simWorldSyncSingleton(h, cx, cz, sy, VER_SPECIAL_SECTION, NukkitNativeBackend.CELL_SPECIAL_FALLBACK);
                        sc.sectionVersions[idx] = VER_SPECIAL_SECTION;
                        sc.sectionStorages[idx] = null;
                        changed = true;
                    }
                    continue;
                }
                LevelDBChunkSection ldbSec = (LevelDBChunkSection) section;
                if (ldbSec.hasNonEmptyLayer1()) {
                    if (sc.sectionVersions[idx] != VER_SPECIAL_SECTION || sc.sectionStorages[idx] != null) {
                        this.backend.simWorldSyncSingleton(h, cx, cz, sy, VER_SPECIAL_SECTION, NukkitNativeBackend.CELL_SPECIAL_FALLBACK);
                        sc.sectionVersions[idx] = VER_SPECIAL_SECTION;
                        sc.sectionStorages[idx] = null;
                        changed = true;
                    }
                    continue;
                }
                StateBlockStorage storage = ldbSec.layer0StorageOrNull();
                if (storage == null) {
                    if (sc.sectionVersions[idx] != VER_EMPTY_SECTION || sc.sectionStorages[idx] != null) {
                        this.backend.simWorldSyncSingleton(h, cx, cz, sy, VER_EMPTY_SECTION, NukkitNativeBackend.CELL_AIR);
                        sc.sectionVersions[idx] = VER_EMPTY_SECTION;
                        sc.sectionStorages[idx] = null;
                        changed = true;
                    }
                    continue;
                }
                int curVer = storage.getVersion();
                if (sc.sectionStorages[idx] == storage && curVer == sc.sectionVersions[idx]) {
                    continue;
                }
                changed = true;
                int syncedVer = storage.syncToNativeWorld(
                        this.backend, h, cx, cz, sy, this.paletteScratch, NativeWorldMirror::classifySnapshot);
                if (syncedVer == Integer.MIN_VALUE) {
                    this.backend.simWorldSyncSingleton(h, cx, cz, sy, VER_SPECIAL_SECTION, NukkitNativeBackend.CELL_SPECIAL_FALLBACK);
                    sc.sectionVersions[idx] = VER_SPECIAL_SECTION;
                    sc.sectionStorages[idx] = null;
                } else {
                    sc.sectionVersions[idx] = syncedVer;
                    sc.sectionStorages[idx] = storage;
                }
            }
            if (changed) {
                // Sky-shade / surface column caches are rebuilt only when block data actually changed
                // (entity metadata writes also bump the chunk revision).
                this.backend.simWorldFinalizeChunk(h, cx, cz);
            }
            sc.lastMutationRevision = rev;
        } finally {
            this.rwLock.writeLock().unlock();
        }
    }

    /**
     * Exact single-entity AABB clip against the off-heap mirror.
     * Returns {@code true} if clipped cleanly (writes clipped box and deltas), {@code false} to fall back to Java.
     */
    public boolean tryClipAabb(Level level, LevelDBProvider provider, long currentTick,
                               double minX, double minY, double minZ,
                               double maxX, double maxY, double maxZ,
                               double dx, double dy, double dz,
                               boolean yFirst, double[] outBoxAndDeltas) {
        double qMinX = minX + (dx < 0 ? dx : 0);
        double qMaxX = maxX + (dx > 0 ? dx : 0);
        double qMinZ = minZ + (dz < 0 ? dz : 0);
        double qMaxZ = maxZ + (dz > 0 ? dz : 0);
        int cx0 = ((int) Math.floor(qMinX)) >> 4;
        int cx1 = ((int) Math.floor(qMaxX)) >> 4;
        int cz0 = ((int) Math.floor(qMinZ)) >> 4;
        int cz1 = ((int) Math.floor(qMaxZ)) >> 4;
        if (cx1 - cx0 > 2 || cz1 - cz0 > 2) {
            return false;
        }
        beginPrimaryTick(level, provider, currentTick);
        for (int cx = cx0; cx <= cx1; cx++) {
            for (int cz = cz0; cz <= cz1; cz++) {
                ensureChunkSynced(level, provider, cx, cz, currentTick);
            }
        }
        double[] bb = CLIP_BB_SCRATCH.get();
        double[] deltas = CLIP_DELTA_SCRATCH.get();
        bb[0] = minX;
        bb[1] = minY;
        bb[2] = minZ;
        bb[3] = maxX;
        bb[4] = maxY;
        bb[5] = maxZ;
        this.rwLock.readLock().lock();
        try {
            long h = this.handleState.handle.get();
            if (h == 0L) {
                return false;
            }
            int rc = this.backend.simClipAabb(h, bb, dx, dy, dz, yFirst, level.getMinBlockY(), level.getMaxBlockY(), deltas);
            if (rc != 0) {
                return false;
            }
        } finally {
            this.rwLock.readLock().unlock();
        }
        System.arraycopy(bb, 0, outBoxAndDeltas, 0, 6);
        outBoxAndDeltas[6] = deltas[0];
        outBoxAndDeltas[7] = deltas[1];
        outBoxAndDeltas[8] = deltas[2];
        return true;
    }

    /**
     * Exact 3D DDA line-of-sight query on the primary thread.
     * Returns {@code 1} (clear), {@code 0} (blocked), or {@code -1} (special/unloaded -> Java fallback).
     */

    /**
     * Exact 10-substep swept AABB block-collision pre-sweep for {@code EntitySlenderProjectile.move}
     * on the primary server thread. Returns the earliest substep {@code 0..9} that may collide with a
     * block (or touches an unsynced/{@code CELL_SPECIAL_FALLBACK} cell), or {@code 10} when all 10
     * substeps are guaranteed free of any colliding block.
     */
    public int trySweepSlenderProjectile(Level level, LevelDBProvider provider, long currentTick,
                                         double origMinX, double origMinY, double origMinZ,
                                         double origMaxX, double origMaxY, double origMaxZ,
                                         double stepX, double stepY, double stepZ) {
        double endDx = stepX * 10.0;
        double endDz = stepZ * 10.0;
        double qMinX = origMinX + (endDx < 0.0 ? endDx : 0.0);
        double qMaxX = origMaxX + (endDx > 0.0 ? endDx : 0.0);
        double qMinZ = origMinZ + (endDz < 0.0 ? endDz : 0.0);
        double qMaxZ = origMaxZ + (endDz > 0.0 ? endDz : 0.0);
        if (!Double.isFinite(qMinX + qMaxX + qMinZ + qMaxZ)) {
            return 0;
        }
        int cx0 = ((int) Math.floor(qMinX)) >> 4;
        int cx1 = ((int) Math.floor(qMaxX)) >> 4;
        int cz0 = ((int) Math.floor(qMinZ)) >> 4;
        int cz1 = ((int) Math.floor(qMaxZ)) >> 4;
        if (cx1 - cx0 > 3 || cz1 - cz0 > 3) {
            return 0;
        }
        beginPrimaryTick(level, provider, currentTick);
        for (int cx = cx0; cx <= cx1; cx++) {
            for (int cz = cz0; cz <= cz1; cz++) {
                ensureChunkSynced(level, provider, cx, cz, currentTick);
            }
        }
        this.rwLock.readLock().lock();
        try {
            long h = this.handleState.handle.get();
            if (h == 0L) {
                return 0;
            }
            int rc = this.backend.simSweepSlenderProjectile(
                    h, origMinX, origMinY, origMinZ, origMaxX, origMaxY, origMaxZ,
                    stepX, stepY, stepZ, level.getMinBlockY(), level.getMaxBlockY());
            return rc >= 0 ? rc : 0;
        } finally {
            this.rwLock.readLock().unlock();
        }
    }

    /**
     * Off-heap A* search with strict chunk-revision and loaded-identity freshness validation.
     * When called on the primary server thread, automatically synchronizes the touched chunk neighborhood first.
     * When called on background {@code RouteFinderThreadPool} threads, validates under {@code readLock().tryLock()}
     * that every mirrored chunk in the search window is still loaded and unmodified since its last sync,
     * returning {@code -1} immediately on any mismatch so Java A* runs on live world state.
     */
    public int tryAstarWalker(Level level, int sx, int sy, int sz, int gx, int gy, int gz,
                              int maxSearchNodes, int[] outXyz, int maxWaypoints) {
        if (level == null || !(level.getProvider() instanceof LevelDBProvider provider)) {
            return -1;
        }
        int pad = 16;
        int cx0 = (Math.min(sx, gx) - pad) >> 4;
        int cx1 = (Math.max(sx, gx) + pad) >> 4;
        int cz0 = (Math.min(sz, gz) - pad) >> 4;
        int cz1 = (Math.max(sz, gz) + pad) >> 4;
        if (cx1 - cx0 > 6 || cz1 - cz0 > 6) {
            return -1;
        }
        cn.nukkit.Server srv = level.getServer();
        boolean onPrimary = srv != null && srv.isPrimaryThread();
        if (onPrimary && !this.rwLock.isWriteLocked()) {
            long tick = srv != null ? srv.getTick() : 0L;
            beginPrimaryTick(level, provider, tick);
            for (int cx = cx0; cx <= cx1; cx++) {
                for (int cz = cz0; cz <= cz1; cz++) {
                    if (level.getChunkIfLoaded(cx, cz) instanceof LevelDBChunk) {
                        ensureChunkSynced(level, provider, cx, cz, tick);
                    }
                }
            }
        }
        if (!this.rwLock.readLock().tryLock()) {
            return -1;
        }
        try {
            long h = this.handleState.handle.get();
            if (h == 0L) {
                return -1;
            }
            if (this.epochTrusted && provider.getMirroredChunkMutationEpoch() != this.lastProviderEpoch) {
                return -1;
            }
            for (int cx = cx0; cx <= cx1; cx++) {
                for (int cz = cz0; cz <= cz1; cz++) {
                    BaseFullChunk loaded = level.getChunkIfLoaded(cx, cz);
                    SyncedChunk sc = this.syncedChunks.get(Level.chunkHash(cx, cz));
                    if (loaded == null) {
                        if (sc != null) {
                            return -1;
                        }
                        continue;
                    }
                    if (sc == null || sc.chunkRef != loaded) {
                        return -1;
                    }
                    if (sc.chunkRef.getChanges() != sc.lastMutationRevision
                            && hasAnySectionVersionChange(sc.chunkRef, sc, sc.minSy, sc.maxSy)) {
                        return -1;
                    }
                }
            }
            return this.backend.simAstarWalker(h, sx, sy, sz, gx, gy, gz, maxSearchNodes, outXyz, maxWaypoints);
        } finally {
            this.rwLock.readLock().unlock();
        }
    }

    /**
     * Primary-thread Amanatides-Woo 3D voxel DDA wall line-of-sight trace over synchronized mirrored sections.
     * Returns {@code 0} when clear, {@code 1} when blocked (writing hit block coords into {@code outHit3}),
     * or {@code -1} on unloaded/special fallback.
     */
    public int tryAmanatidesWooWallPrimary(Level level, LevelDBProvider provider, long currentTick,
                                           double startX, double startY, double startZ,
                                           double endX, double endY, double endZ,
                                           int[] outWall3) {
        if (level == null || provider == null || !Double.isFinite(startX + startY + startZ + endX + endY + endZ)) {
            return -1;
        }
        int cx0 = ((int) Math.floor(Math.min(startX, endX))) >> 4;
        int cx1 = ((int) Math.floor(Math.max(startX, endX))) >> 4;
        int cz0 = ((int) Math.floor(Math.min(startZ, endZ))) >> 4;
        int cz1 = ((int) Math.floor(Math.max(startZ, endZ))) >> 4;
        if (cx1 - cx0 > 4 || cz1 - cz0 > 4) {
            return -1;
        }
        beginPrimaryTick(level, provider, currentTick);
        for (int cx = cx0; cx <= cx1; cx++) {
            for (int cz = cz0; cz <= cz1; cz++) {
                ensureChunkSynced(level, provider, cx, cz, currentTick);
            }
        }
        this.rwLock.readLock().lock();
        try {
            long h = this.handleState.handle.get();
            if (h == 0L) {
                return -1;
            }
            return this.backend.simAmanatidesWooWall(
                    h, startX, startY, startZ, endX, endY, endZ,
                    level.getMinBlockY(), level.getMaxBlockY(), outWall3);
        } finally {
            this.rwLock.readLock().unlock();
        }
    }

    @Override
    public void close() {
        this.rwLock.writeLock().lock();
        try {
            for (SyncedChunk sc : this.syncedChunks.values()) {
                if (sc.chunkRef.nativeMirrorNode == sc) {
                    sc.chunkRef.nativeMirrorNode = null;
                }
            }
            this.syncedChunks.clear();
            this.pruneGen++;
            this.lastSyncedChunk = null;
            this.cleanable.clean();
        } finally {
            this.rwLock.writeLock().unlock();
        }
    }
}
