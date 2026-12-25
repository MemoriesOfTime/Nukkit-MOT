package cn.nukkit.utils;

import cn.nukkit.Server;
import cn.nukkit.block.*;
import cn.nukkit.block.custom.CustomBlockManager;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.mob.EntityEnderDragon;
import cn.nukkit.entity.projectile.EntityProjectile;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.ChunkSection;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.generic.EmptyChunkSection;
import cn.nukkit.level.format.leveldb.LevelDBProvider;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.NukkitMath;
import cn.nukkit.math.SimpleAxisAlignedBB;
import org.jetbrains.annotations.NotNull;

import javax.annotation.Nullable;
import java.util.*;
import java.util.function.Predicate;

/**
 * Collision helper for entities and other targets.
 * @author labarjni
 */
public record CollisionHelper(Entity entity, CollisionHelper.ScanCache scanCache) {

    /** A helper that keeps the entity's last collision scan; see {@link ScanCache}. */
    public CollisionHelper(Entity entity) {
        this(entity, new ScanCache());
    }

    /** Cap on block positions visited per collision query; guards against runaway loops from malformed AABBs (cf. EaseCation). */
    private static final int MAX_BOUNDING_BOX_ITERATIONS = 1_000_000;

    /** Per-axis cap on motion-based AABB expansion; vanilla speeds stay well below it (elytra ≈ 3/tick), preventing a single bogus motion from exploding the sweep. {@link #MAX_BOUNDING_BOX_ITERATIONS} still backstops oversized base boxes. */
    private static final double MAX_MOTION_EXPANSION = 64.0;

    /** Minimum interval (ms) between duplicate runaway-AABB log entries for the same entity. */
    private static final long LOG_THROTTLE_MS = 30_000L;

    /** Per-entity last-log timestamp for throttling runaway-AABB warnings. Weak keys auto-clear when the entity is GC'd. */
    private static final Map<Entity, Long> RUNAWAY_LOG_TIMES = Collections.synchronizedMap(new WeakHashMap<>());

    /** Test-only hook to reset the throttle map between tests. Not part of the public API. */
    static void resetThrottleStateForTests() {
        RUNAWAY_LOG_TIMES.clear();
    }

    /** Default filter of the {@code getCollisionBlocks} overloads: everything except air. Kept as a
     * constant so the loop can recognise it and take the allocation-free air fast path below. */
    private static final Predicate<Block> NOT_AIR = block -> block.getId() != Block.AIR;

    /**
     * Resolves the chunk owning a block column, reusing {@code hint} when it already covers it.
     * Returns {@code null} for an unloaded chunk, which every caller here treats as air - exactly what
     * {@link Level#getBlock} produces for a missing chunk.
     */
    private static FullChunk chunkAt(Level level, FullChunk hint, int x, int z) {
        int cx = x >> 4;
        int cz = z >> 4;
        if (hint != null && hint.getX() == cx && hint.getZ() == cz) {
            return hint;
        }
        return level.getChunkIfLoaded(cx, cz);
    }

    /**
     * Allocation-free air probe: reads the raw block id out of the section instead of materialising a
     * Block. Empty cells dominate every entity bounding box, and each one used to allocate a BlockAir
     * (plus its Position/Vector3 clone) that the very next line threw away. Air has no bounding box and
     * no collision box, so skipping it is behaviour-preserving for all callers below.
     */
    private static boolean isAirAt(FullChunk chunk, int x, int y, int z) {
        return chunk == null || chunk.getBlockId(x & 0xF, y, z & 0xF, 0) == Block.AIR;
    }

    /** Rejects non-finite AABBs: NaN/Infinity make floor/ceil overflow and throw NegativeArraySizeException. */
    private static boolean isFinite(AxisAlignedBB boundingBox) {
        return boundingBox != null
                && Double.isFinite(boundingBox.getMinX())
                && Double.isFinite(boundingBox.getMinY())
                && Double.isFinite(boundingBox.getMinZ())
                && Double.isFinite(boundingBox.getMaxX())
                && Double.isFinite(boundingBox.getMaxY())
                && Double.isFinite(boundingBox.getMaxZ());
    }

    /** True if the AABB's block range exceeds {@link #MAX_BOUNDING_BOX_ITERATIONS}; uses long arithmetic, and non-positive sizes count as exceeding. */
    private static boolean exceedsMaxIterations(int minX, int minY, int minZ,
                                                int maxX, int maxY, int maxZ) {
        long sx = (long) maxX - minX + 1;
        long sy = (long) maxY - minY + 1;
        long sz = (long) maxZ - minZ + 1;
        if (sx <= 0 || sy <= 0 || sz <= 0) {
            return true;
        }
        return sx * sy * sz > MAX_BOUNDING_BOX_ITERATIONS;
    }

    /**
     * Logs a runaway-AABB warning once per {@link #LOG_THROTTLE_MS} window per entity, to aid tracing without log flooding.
     * Throttling uses a single atomic {@link Map#compute} to prevent duplicate concurrent warnings.
     */
    private static void logRunawayAABB(@Nullable Entity entity, AxisAlignedBB bb, String where) {
        if (entity == null) return;
        Server server = Server.getInstance();
        if (server == null) return;
        MainLogger logger = server.getLogger();
        if (logger == null) return;

        long now = System.currentTimeMillis();
        boolean[] shouldLog = {false};
        RUNAWAY_LOG_TIMES.compute(entity, (k, last) -> {
            if (last != null && now - last < LOG_THROTTLE_MS) {
                return last; // within window
            }
            shouldLog[0] = true;
            return now;
        });
        if (!shouldLog[0]) return;

        logger.warning("Runaway collision AABB in " + where
                + " (truncated to " + MAX_BOUNDING_BOX_ITERATIONS + " blocks)"
                + " entity=" + entity.getClass().getSimpleName()
                + " id=" + entity.getId()
                + " pos=(" + entity.x + ", " + entity.y + ", " + entity.z + ")"
                + " motion=(" + entity.motionX + ", " + entity.motionY + ", " + entity.motionZ + ")"
                + " bb=[(" + bb.getMinX() + ", " + bb.getMinY() + ", " + bb.getMinZ() + ")"
                + " -> (" + bb.getMaxX() + ", " + bb.getMaxY() + ", " + bb.getMaxZ() + ")]");
    }

    /** Logs a runaway-AABB condition for the static (level-only) collision APIs, where no entity is available. */
    private static void logRunawayAABBStatic(AxisAlignedBB bb, String where) {
        Server server = Server.getInstance();
        if (server == null) return;
        MainLogger logger = server.getLogger();
        if (logger == null) return;
        logger.warning("Runaway collision AABB in " + where
                + " (truncated to " + MAX_BOUNDING_BOX_ITERATIONS + " blocks)"
                + " bb=[(" + bb.getMinX() + ", " + bb.getMinY() + ", " + bb.getMinZ() + ")"
                + " -> (" + bb.getMaxX() + ", " + bb.getMaxY() + ", " + bb.getMaxZ() + ")]");
    }

    /**
     * Gets blocks that collide with current entity's AABB.
     *
     * @return Array of colliding blocks
     */
    public Block[] getCollisionBlocks() {
        if (entity.isClosed()) return Block.EMPTY_ARRAY;

        Level level = entity.getLevel();
        if (level == null) return Block.EMPTY_ARRAY;

        AxisAlignedBB boundingBox = entity.getBoundingBox();

        double motionAbsX = Math.abs(entity.motionX);
        double motionAbsY = Math.abs(entity.motionY);
        double motionAbsZ = Math.abs(entity.motionZ);
        // Cap per-axis expansion; see MAX_MOTION_EXPANSION.
        double expandX = Math.min(MAX_MOTION_EXPANSION, Math.max(0.5, motionAbsX + 0.3));
        double expandY = Math.min(MAX_MOTION_EXPANSION, Math.max(0.5, motionAbsY + 0.3));
        double expandZ = Math.min(MAX_MOTION_EXPANSION, Math.max(0.5, motionAbsZ + 0.3));

        ScanCache cache = this.scanCache;
        if (cache != null && cache.valid && cache.simpleBoxes
                && boundingBox != null && boundingBox.getClass() == SimpleAxisAlignedBB.class) {
            // Capture the default grow's geometry before any virtual query-context getter can change it.
            double scanMinX = boundingBox.getMinX() - expandX;
            double scanMinY = boundingBox.getMinY() - expandY;
            double scanMinZ = boundingBox.getMinZ() - expandZ;
            double scanMaxX = boundingBox.getMaxX() + expandX;
            double scanMaxY = boundingBox.getMaxY() + expandY;
            double scanMaxZ = boundingBox.getMaxZ() + expandZ;
            // holdsExpanded checks the complete geometry after the live context getters. Repeating
            // that check here adds work to every warm hit; a moved native box uses the same miss path.
            Block[] blocks = this.getExpandedCollisionCandidates(boundingBox,
                    scanMinX, scanMinY, scanMinZ, scanMaxX, scanMaxY, scanMaxZ);
            return filterCollisionBlocks(blocks, boundingBox, expandX, expandY, expandZ, true);
        }
        Block[] blocks = this.getCollisionCandidates(boundingBox.grow(expandX, expandY, expandZ), boundingBox);
        return filterCollisionBlocks(blocks, boundingBox, expandX, expandY, expandZ, true);
    }

    /**
     * The per-block half of {@link #getCollisionBlocks()}: which scanned blocks the entity touches.
     * Split out unchanged so the scan can be checked against {@link #getBlocksInBoundingBox} by tests.
     */
    static Block[] filterCollisionBlocks(Block[] blocks, AxisAlignedBB boundingBox,
                                         double expandX, double expandY, double expandZ) {
        return filterCollisionBlocks(blocks, boundingBox, expandX, expandY, expandZ, false);
    }

    private static Block[] filterCollisionBlocks(Block[] blocks, AxisAlignedBB boundingBox,
                                                 double expandX, double expandY, double expandZ,
                                                 boolean ownsInput) {
        if (blocks.length == 0) return Block.EMPTY_ARRAY;

        // Native scans materialise a fresh array. Compact only that exclusively owned input;
        // writes never reach a later unread slot, and callbacks keep their original order.
        Block[] result = ownsInput ? blocks : Block.EMPTY_ARRAY;
        int count = 0;

        for (Block block : blocks) {
            if (block.canPassThrough()) {
                if (block.hasDynamicCollision()) {
                    // Dynamic traversable-block collision; reuse the per-axis cap to bound the trajectory BB.
                    AxisAlignedBB trajectoryBB = boundingBox.grow(expandX, expandY, expandZ);
                    if (block.collidesWithBB(trajectoryBB, true)) {
                        if (count == result.length) {
                            result = count == 0 ? new Block[Math.min(blocks.length, 4)]
                                    : Arrays.copyOf(result, result.length << 1);
                        }
                        result[count++] = block;
                    }
                } else {
                    // Simple traversable blocks with shrunk hitboxes to avoid diagonal collisions
                    double shrinkX = (boundingBox.getMaxX() - boundingBox.getMinX()) * 0.25;
                    double shrinkZ = (boundingBox.getMaxZ() - boundingBox.getMinZ()) * 0.25;
                    AxisAlignedBB shrinkBB = boundingBox.shrink(shrinkX, 0, shrinkZ);
                    if (block.collidesWithBB(shrinkBB, true)) {
                        if (count == result.length) {
                            result = count == 0 ? new Block[Math.min(blocks.length, 4)]
                                    : Arrays.copyOf(result, result.length << 1);
                        }
                        result[count++] = block;
                    }
                }
            } else if (block.collidesWithBB(boundingBox, true)) {
                if (count == result.length) {
                    result = count == 0 ? new Block[Math.min(blocks.length, 4)]
                            : Arrays.copyOf(result, result.length << 1);
                }
                result[count++] = block;
            }
        }

        if (count == 0) return Block.EMPTY_ARRAY;
        return count == result.length ? result : Arrays.copyOf(result, count);
    }

    /* ---------------------------------------------------------------------------------------------
     * Collision candidates.
     *
     * getCollisionBlocks scans the bounding box grown by at least half a block on every side, but the
     * margin only exists for fire and nether portals (hasDynamicCollision), which are tested against
     * that grown "trajectory" box. Every other block is tested against the entity's own box (solid) or
     * a box inside it (pass-through), and its shape lies inside its own cell - except fences, fence
     * gates and walls, which reach half a block above it, and bells, padded by 1e-6 on every side.
     * So outside the cells the entity's box overlaps only fire, portals, the one layer of fences,
     * gates and walls below the feet, bells, custom blocks and unregistered ids can ever pass the
     * filter. Everything else there - above all the floor every mob stands on - used to be
     * materialised, tested and dropped every tick, one section lock per cell.
     *
     * The candidate scan keeps the very same cells, in the very same x, z, y order, and materialises
     * blocks exactly as getBlocksInBoundingBox does; it only leaves out blocks that cannot pass the
     * unchanged filter. Standard LevelDB sections are read one cuboid per section under a single lock.
     * ------------------------------------------------------------------------------------------- */

    /** Shape flags per legacy block id; see {@link #shapeFlags()}. */
    static final byte SHAPE_UNKNOWN = 1;
    static final byte SHAPE_DYNAMIC = 2;
    static final byte SHAPE_OVERHANG = 4;

    /** Collision shapes of fences, gates and walls end this far above their cell. */
    private static final double COLLISION_OVERHANG = 0.5;

    private static volatile byte[] shapeFlags;

    private static final byte CELL_AIR = 0;
    private static final byte CELL_PAIR = 1;
    private static final byte CELL_FALLBACK = 2;

    /** Scratch buffers kept per thread; larger scans allocate instead of pinning memory. */
    private static final int SCRATCH_RETAIN_LIMIT = 1 << 14;
    private static final ThreadLocal<long[]> SCRATCH_PAIRS = ThreadLocal.withInitial(() -> new long[256]);
    private static final ThreadLocal<byte[]> SCRATCH_CELLS = ThreadLocal.withInitial(() -> new byte[256]);

    /**
     * Per legacy id: SHAPE_DYNAMIC when the block collides through the trajectory box, SHAPE_OVERHANG
     * when its collision shape rises above its cell, SHAPE_UNKNOWN when nothing is known about the id
     * (not registered or no prototype). Ids outside the table (custom blocks) are treated as unknown.
     * Returns null before {@link Block#init()}, which keeps the original scan.
     */
    static byte[] shapeFlags() {
        byte[] flags = shapeFlags;
        if (flags == null) {
            @SuppressWarnings("rawtypes")
            Class[] list = Block.list;
            if (list == null) {
                return null;
            }
            flags = new byte[list.length];
            for (int id = 0; id < list.length; id++) {
                if (list[id] == null) {
                    flags[id] = SHAPE_UNKNOWN;
                    continue;
                }
                byte flag;
                try {
                    // The same prototypes the scan materialises from, so the table cannot disagree with them.
                    Block prototype = Block.get(id);
                    if (prototype == null || prototype instanceof BlockUnknown || prototype instanceof BlockBell) {
                        // A bell pads its collision box by 1e-6 on every side so a dropped item rings it.
                        flag = SHAPE_UNKNOWN;
                    } else {
                        flag = 0;
                        if (prototype.hasDynamicCollision()) {
                            flag |= SHAPE_DYNAMIC;
                        }
                        if (prototype instanceof BlockFence || prototype instanceof BlockFenceGate
                                || prototype instanceof BlockWall) {
                            flag |= SHAPE_OVERHANG;
                        }
                    }
                } catch (Throwable ignored) {
                    flag = SHAPE_UNKNOWN;
                }
                flags[id] = flag;
            }
            shapeFlags = flags;
        }
        return flags;
    }

    /** Whether a block with this raw id, outside the cells the entity overlaps, can still pass the filter. */
    private static boolean mayCollideFromOutside(byte[] flags, int id, boolean overhangLayer) {
        if (id < 0 || id >= flags.length) {
            return true;
        }
        int flag = flags[id];
        return (flag & (SHAPE_UNKNOWN | SHAPE_DYNAMIC)) != 0 || (overhangLayer && (flag & SHAPE_OVERHANG) != 0);
    }

    /**
     * Blocks of {@code scanBox} that {@link #filterCollisionBlocks} can accept for an entity whose own
     * box is {@code entityBox}: the result of {@code getBlocksInBoundingBox(scanBox)} without the blocks
     * the filter always rejects, in the same order and materialised the same way.
     */
    Block[] getCollisionCandidates(AxisAlignedBB scanBox, AxisAlignedBB entityBox) {
        Level level = entity.getLevel();
        byte[] flags = shapeFlags();
        if (level == null || entity.isClosed() || flags == null || !isFinite(scanBox) || !isFinite(entityBox)
                || level.getClass() != Level.class || level.getProvider() == null
                || level.getProvider().getClass() != LevelDBProvider.class) {
            return this.getBlocksInBoundingBox(scanBox);
        }

        int minX = NukkitMath.floorDouble(scanBox.getMinX());
        int minY = NukkitMath.floorDouble(scanBox.getMinY());
        int minZ = NukkitMath.floorDouble(scanBox.getMinZ());
        // The same inclusive cell range as getBlocksInBoundingBox, which the scan has to reproduce.
        int maxX = NukkitMath.floorDouble(scanBox.getMaxX());
        int maxY = NukkitMath.floorDouble(scanBox.getMaxY());
        int maxZ = NukkitMath.floorDouble(scanBox.getMaxZ());

        if (minX > maxX || minY > maxY || minZ > maxZ) return Block.EMPTY_ARRAY;

        int worldMinY = level.getMinBlockY();
        int clampedMinY = Math.max(minY, worldMinY);
        int worldMaxY = level.getMaxBlockY();
        int clampedMaxY = Math.min(maxY, worldMaxY);
        if (clampedMinY > clampedMaxY) return Block.EMPTY_ARRAY;

        long estimatedCount = (long) (maxX - minX + 1) * (maxZ - minZ + 1) * (clampedMaxY - clampedMinY + 1);
        if (estimatedCount <= 0 || estimatedCount > MAX_BOUNDING_BOX_ITERATIONS) {
            logRunawayAABB(entity, scanBox, "getBlocksInBoundingBox");
            return Block.EMPTY_ARRAY;
        }

        return this.scanCollisionCandidates(level, flags, scanBox, entityBox, minX, minZ, maxX, maxZ,
                clampedMinY, clampedMaxY, worldMinY, worldMaxY, estimatedCount, false);
    }

    /** A standard warm box can validate the same context and stamps without allocating its grow. */
    private Block[] getExpandedCollisionCandidates(AxisAlignedBB entityBox,
                                                   double scanMinX, double scanMinY, double scanMinZ,
                                                   double scanMaxX, double scanMaxY, double scanMaxZ) {
        Level level = entity.getLevel();
        byte[] flags = shapeFlags();
        if (level == null || entity.isClosed() || flags == null
                || !Double.isFinite(scanMinX) || !Double.isFinite(scanMinY) || !Double.isFinite(scanMinZ)
                || !Double.isFinite(scanMaxX) || !Double.isFinite(scanMaxY) || !Double.isFinite(scanMaxZ)
                || !isFinite(entityBox) || level.getClass() != Level.class || level.getProvider() == null
                || level.getProvider().getClass() != LevelDBProvider.class) {
            return this.getBlocksInBoundingBox(new SimpleAxisAlignedBB(
                    scanMinX, scanMinY, scanMinZ, scanMaxX, scanMaxY, scanMaxZ));
        }

        int minX = NukkitMath.floorDouble(scanMinX);
        int minY = NukkitMath.floorDouble(scanMinY);
        int minZ = NukkitMath.floorDouble(scanMinZ);
        int maxX = NukkitMath.floorDouble(scanMaxX);
        int maxY = NukkitMath.floorDouble(scanMaxY);
        int maxZ = NukkitMath.floorDouble(scanMaxZ);
        if (minX > maxX || minY > maxY || minZ > maxZ) return Block.EMPTY_ARRAY;

        int worldMinY = level.getMinBlockY();
        int clampedMinY = Math.max(minY, worldMinY);
        int worldMaxY = level.getMaxBlockY();
        int clampedMaxY = Math.min(maxY, worldMaxY);
        if (clampedMinY > clampedMaxY) return Block.EMPTY_ARRAY;

        long estimatedCount = (long) (maxX - minX + 1) * (maxZ - minZ + 1) * (clampedMaxY - clampedMinY + 1);
        if (estimatedCount <= 0 || estimatedCount > MAX_BOUNDING_BOX_ITERATIONS) {
            logRunawayAABB(entity, new SimpleAxisAlignedBB(
                    scanMinX, scanMinY, scanMinZ, scanMaxX, scanMaxY, scanMaxZ), "getBlocksInBoundingBox");
            return Block.EMPTY_ARRAY;
        }

        ScanCache cache = this.scanCache;
        if (cache.holdsExpanded(level, entity.chunk, entityBox, worldMinY, worldMaxY,
                scanMinX, scanMinY, scanMinZ, scanMaxX, scanMaxY, scanMaxZ)) {
            return cache.materialise(level);
        }
        return this.scanCollisionCandidates(level, flags, new SimpleAxisAlignedBB(
                        scanMinX, scanMinY, scanMinZ, scanMaxX, scanMaxY, scanMaxZ), entityBox,
                minX, minZ, maxX, maxZ, clampedMinY, clampedMaxY, worldMinY, worldMaxY, estimatedCount, true);
    }

    private Block[] scanCollisionCandidates(Level level, byte[] flags, AxisAlignedBB scanBox, AxisAlignedBB entityBox,
                                           int minX, int minZ, int maxX, int maxZ, int clampedMinY, int clampedMaxY,
                                           int worldMinY, int worldMaxY, long estimatedCount, boolean cacheChecked) {
        // A resting entity whose blocks did not change gets the candidates of its last scan.
        ScanCache cache = this.scanCache;
        if (cache != null) {
            if (!cacheChecked && cache.holds(level, entity.chunk, scanBox, entityBox, worldMinY, worldMaxY)) {
                return cache.materialise(level);
            }
            cache.begin(level, worldMinY, worldMaxY);
        }

        // Cells whose own shape can reach the entity's box: x with x < maxX && x + 1 > minX, that is
        // floor(minX) .. ceil(maxX) - 1, the same for z and y, plus the layers from which a shape rising
        // COLLISION_OVERHANG above its cell can.
        int innerMinX = NukkitMath.floorDouble(entityBox.getMinX());
        int innerMaxX = (int) Math.ceil(entityBox.getMaxX()) - 1;
        int innerMinZ = NukkitMath.floorDouble(entityBox.getMinZ());
        int innerMaxZ = (int) Math.ceil(entityBox.getMaxZ()) - 1;
        int innerMinY = NukkitMath.floorDouble(entityBox.getMinY());
        int innerMaxY = (int) Math.ceil(entityBox.getMaxY()) - 1;
        int overhangMinY = NukkitMath.floorDouble(entityBox.getMinY() - COLLISION_OVERHANG);

        int sizeY = clampedMaxY - clampedMinY + 1;
        int sizeZ = maxZ - minZ + 1;
        int strideX = sizeZ * sizeY;
        int cells = (int) estimatedCount;
        long[] pairs = scratchPairs(cells);
        byte[] kinds = scratchCells(cells);
        Arrays.fill(kinds, 0, cells, CELL_AIR);

        // Pass 1: every chunk once, every standard section as one locked cuboid read.
        FullChunk hint = entity.chunk;
        for (int chunkX = minX >> 4; chunkX <= maxX >> 4; chunkX++) {
            int x0 = Math.max(minX, chunkX << 4);
            int x1 = Math.min(maxX, (chunkX << 4) + 15);
            for (int chunkZ = minZ >> 4; chunkZ <= maxZ >> 4; chunkZ++) {
                int z0 = Math.max(minZ, chunkZ << 4);
                int z1 = Math.min(maxZ, (chunkZ << 4) + 15);
                FullChunk chunk = chunkAt(level, hint, x0, z0);
                if (chunk == null) {
                    if (cache != null) {
                        cache.stamp(chunkX, chunkZ, 0, null, null, ScanCache.NO_VERSION);
                    }
                    continue;
                }
                hint = chunk;
                boolean standardChunk = chunk.getClass() == LevelDBChunk.class
                        && chunk.getProvider() == level.getProvider()
                        && chunk.getX() == chunkX && chunk.getZ() == chunkZ;
                for (int sectionY = clampedMinY >> 4; sectionY <= clampedMaxY >> 4; sectionY++) {
                    int y0 = Math.max(clampedMinY, sectionY << 4);
                    int y1 = Math.min(clampedMaxY, (sectionY << 4) + 15);
                    int base = (x0 - minX) * strideX + (z0 - minZ) * sizeY + (y0 - clampedMinY);
                    byte kind;
                    if (standardChunk) {
                        ChunkSection section = ((LevelDBChunk) chunk).getSection(sectionY);
                        if (section.getClass() == EmptyChunkSection.class) {
                            if (cache != null) {
                                cache.stamp(chunkX, chunkZ, sectionY, chunk, section, ScanCache.NO_VERSION);
                            }
                            continue;
                        }
                        if (section.getClass() == LevelDBChunkSection.class) {
                            int version = ((LevelDBChunkSection) section).getBlockStatePairs(0, x0 & 0xF, y0 & 0xF, z0 & 0xF,
                                    x1 & 0xF, y1 & 0xF, z1 & 0xF, pairs, base, strideX, sizeY);
                            if (cache != null) {
                                cache.stamp(chunkX, chunkZ, sectionY, chunk, section, version);
                            }
                            kind = CELL_PAIR;
                        } else {
                            kind = CELL_FALLBACK;
                        }
                    } else {
                        kind = CELL_FALLBACK;
                    }
                    if (kind == CELL_FALLBACK && cache != null) {
                        cache.uncachable();
                    }
                    for (int x = x0; x <= x1; x++) {
                        for (int z = z0; z <= z1; z++) {
                            int index = base + (x - x0) * strideX + (z - z0) * sizeY;
                            Arrays.fill(kinds, index, index + (y1 - y0 + 1), kind);
                        }
                    }
                }
            }
        }

        // Pass 2: the original x, z, y order; materialise what the filter can use.
        Block[] result = Block.EMPTY_ARRAY;
        int count = 0;
        hint = entity.chunk;
        for (int x = minX; x <= maxX; x++) {
            boolean insideX = x >= innerMinX && x <= innerMaxX;
            for (int z = minZ; z <= maxZ; z++) {
                boolean inside = insideX && z >= innerMinZ && z <= innerMaxZ;
                int index = (x - minX) * strideX + (z - minZ) * sizeY;
                FullChunk chunk = null;
                for (int y = clampedMinY; y <= clampedMaxY; y++, index++) {
                    byte kind = kinds[index];
                    if (kind == CELL_AIR) {
                        continue;
                    }
                    Block block;
                    boolean detached = false;
                    if (kind == CELL_PAIR) {
                        long pair = pairs[index];
                        int id = (int) (pair >>> 32);
                        if (id == Block.AIR) {
                            continue;
                        }
                        if (!(inside && y >= innerMinY && y <= innerMaxY)
                                && !mayCollideFromOutside(flags, id, inside && y >= overhangMinY && y < innerMinY)) {
                            continue;
                        }
                        block = Block.get(id, (int) pair, level, x, y, z, 0);
                        // The earlier air probe or a custom factory's returned id cannot prove ownership.
                        detached = id >= 0 && id < CustomBlockManager.LOWEST_CUSTOM_BLOCK_ID;
                        if (cache != null && block != null && !block.isAir()) {
                            cache.candidate(x, y, z, pair);
                        }
                    } else {
                        // Non-standard chunk or section: exactly the per-cell path of getBlocksInBoundingBox.
                        if (chunk == null) {
                            chunk = chunkAt(level, hint, x, z);
                            if (chunk != null) {
                                hint = chunk;
                            }
                        }
                        if (isAirAt(chunk, x, y, z)) continue;
                        if (level.isYInRange(y) && chunk != null
                                && chunk.getX() == (x >> 4) && chunk.getZ() == (z >> 4)) {
                            int[] state = chunk.getBlockState(x & 0xF, y, z & 0xF, 0);
                            block = Block.get(state[0], state[1], level, x, y, z, 0);
                            detached = state[0] >= 0 && state[0] < CustomBlockManager.LOWEST_CUSTOM_BLOCK_ID;
                        } else {
                            block = level.getBlock(chunk, x, y, z, 0, false);
                        }
                    }
                    if (block == null || block.isAir()) continue;

                    if (count == result.length) {
                        result = count == 0 ? new Block[(int) Math.min(estimatedCount, 16)]
                                : Arrays.copyOf(result, (int) Math.min((long) result.length * 2, estimatedCount));
                    }
                    result[count++] = detached ? block : block.clone();
                }
            }
        }

        if (cache != null) {
            cache.commit(scanBox, entityBox);
        }
        return count == 0 ? Block.EMPTY_ARRAY
                : count == result.length ? result : Arrays.copyOf(result, count);
    }

    /**
     * The last candidate scan of one entity.
     *
     * <p>The candidates depend on nothing but the two boxes and the layer-0 states of the scanned cells,
     * so they stay exact while the boxes are unchanged and every chunk, section and section version the
     * scan read is still the same - checked with a few identity comparisons and one volatile read per
     * section instead of reading every cell again. A resting mob (horses in a pen measured at a
     * fifth of a busy server's main thread) rescans only when a block around it changes. The blocks are
     * materialised afresh on every hit and the per-block filter still runs every tick, so shapes that
     * depend on neighbours or block entities are evaluated as before. Scans that touched a non-standard
     * chunk or section are not kept.
     */
    public static final class ScanCache {
        static final int NO_VERSION = Integer.MIN_VALUE;

        private Level level;
        private boolean valid;
        private boolean cachable;
        private boolean simpleBoxes;
        private int worldMinY;
        private int worldMaxY;
        private final double[] boxes = new double[12];

        private int stamps;
        private int[] stampChunkX = new int[4];
        private int[] stampChunkZ = new int[4];
        private int[] stampSectionY = new int[4];
        private int[] stampSectionIndex = new int[4];
        private int[] stampVersion = new int[4];
        private Object[] stampChunk = new Object[4];
        private Object[] stampSection = new Object[4];

        private int candidates;
        private int[] candidateX = new int[8];
        private int[] candidateY = new int[8];
        private int[] candidateZ = new int[8];
        private long[] candidatePair = new long[8];

        boolean holds(Level level, FullChunk hint, AxisAlignedBB scanBox, AxisAlignedBB entityBox,
                      int worldMinY, int worldMaxY) {
            if (!this.valid || this.level != level
                    || this.worldMinY != worldMinY || this.worldMaxY != worldMaxY
                    || this.boxes[0] != scanBox.getMinX() || this.boxes[1] != scanBox.getMinY()
                    || this.boxes[2] != scanBox.getMinZ() || this.boxes[3] != scanBox.getMaxX()
                    || this.boxes[4] != scanBox.getMaxY() || this.boxes[5] != scanBox.getMaxZ()
                    || this.boxes[6] != entityBox.getMinX() || this.boxes[7] != entityBox.getMinY()
                    || this.boxes[8] != entityBox.getMinZ() || this.boxes[9] != entityBox.getMaxX()
                    || this.boxes[10] != entityBox.getMaxY() || this.boxes[11] != entityBox.getMaxZ()) {
                return false;
            }
            return this.holdsStamps(level, hint);
        }

        boolean matchesExpanded(AxisAlignedBB entityBox,
                                double scanMinX, double scanMinY, double scanMinZ,
                                double scanMaxX, double scanMaxY, double scanMaxZ) {
            return this.valid && this.simpleBoxes && entityBox.getClass() == SimpleAxisAlignedBB.class
                    && this.boxes[0] == scanMinX && this.boxes[1] == scanMinY && this.boxes[2] == scanMinZ
                    && this.boxes[3] == scanMaxX && this.boxes[4] == scanMaxY && this.boxes[5] == scanMaxZ
                    && this.boxes[6] == entityBox.getMinX() && this.boxes[7] == entityBox.getMinY()
                    && this.boxes[8] == entityBox.getMinZ() && this.boxes[9] == entityBox.getMaxX()
                    && this.boxes[10] == entityBox.getMaxY() && this.boxes[11] == entityBox.getMaxZ();
        }

        boolean holdsExpanded(Level level, FullChunk hint, AxisAlignedBB entityBox, int worldMinY, int worldMaxY,
                              double scanMinX, double scanMinY, double scanMinZ,
                              double scanMaxX, double scanMaxY, double scanMaxZ) {
            return this.level == level && this.worldMinY == worldMinY && this.worldMaxY == worldMaxY
                    && this.matchesExpanded(entityBox, scanMinX, scanMinY, scanMinZ, scanMaxX, scanMaxY, scanMaxZ)
                    && this.holdsStamps(level, hint);
        }

        private boolean holdsStamps(Level level, FullChunk hint) {
            for (int i = 0; i < this.stamps; i++) {
                FullChunk chunk = chunkAt(level, hint, this.stampChunkX[i] << 4, this.stampChunkZ[i] << 4);
                if (chunk != this.stampChunk[i]) {
                    return false;
                }
                if (chunk == null) {
                    continue;
                }
                hint = chunk;
                LevelDBChunk leveldb = (LevelDBChunk) chunk;
                int sectionIndex = this.stampSectionIndex[i];
                ChunkSection section;
                if (sectionIndex < 0) {
                    section = leveldb.getSection(this.stampSectionY[i]);
                } else {
                    ChunkSection[] sections = leveldb.getSections();
                    section = sectionIndex < sections.length
                            ? sections[sectionIndex] : leveldb.getSection(this.stampSectionY[i]);
                }
                if (section != this.stampSection[i]) {
                    return false;
                }
                if (this.stampVersion[i] != NO_VERSION
                        && ((LevelDBChunkSection) section).getBlockVersion(0) != this.stampVersion[i]) {
                    return false;
                }
            }
            return true;
        }

        boolean holds(Level level, FullChunk hint, AxisAlignedBB scanBox, AxisAlignedBB entityBox) {
            return this.holds(level, hint, scanBox, entityBox,
                    level == null ? 0 : level.getMinBlockY(), level == null ? 0 : level.getMaxBlockY());
        }

        Block[] materialise(Level level) {
            if (this.candidates == 0) {
                return Block.EMPTY_ARRAY;
            }
            Block[] result = new Block[this.candidates];
            int count = 0;
            for (int i = 0; i < this.candidates; i++) {
                long pair = this.candidatePair[i];
                int id = (int) (pair >>> 32);
                Block block = Block.get(id, (int) pair, level, this.candidateX[i], this.candidateY[i], this.candidateZ[i], 0);
                if (block == null || block.isAir()) {
                    continue;
                }
                result[count++] = id >= 0 && id < CustomBlockManager.LOWEST_CUSTOM_BLOCK_ID ? block : block.clone();
            }
            return count == result.length ? result : Arrays.copyOf(result, count);
        }

        void begin(Level level, int worldMinY, int worldMaxY) {
            this.level = level;
            this.worldMinY = worldMinY;
            this.worldMaxY = worldMaxY;
            this.valid = false;
            this.simpleBoxes = false;
            this.cachable = true;
            // Drop the chunk and section references of the previous scan: a slot past the new stamp
            // count would otherwise keep an unloaded or replaced chunk reachable while the entity lives.
            Arrays.fill(this.stampChunk, 0, this.stamps, null);
            Arrays.fill(this.stampSection, 0, this.stamps, null);
            this.stamps = 0;
            this.candidates = 0;
        }

        void begin(Level level) {
            this.begin(level, level == null ? 0 : level.getMinBlockY(), level == null ? 0 : level.getMaxBlockY());
        }

        void uncachable() {
            this.cachable = false;
        }

        void stamp(int chunkX, int chunkZ, int sectionY, Object chunk, Object section, int version) {
            if (this.stamps == this.stampChunkX.length) {
                int size = this.stamps << 1;
                this.stampChunkX = Arrays.copyOf(this.stampChunkX, size);
                this.stampChunkZ = Arrays.copyOf(this.stampChunkZ, size);
                this.stampSectionY = Arrays.copyOf(this.stampSectionY, size);
                this.stampSectionIndex = Arrays.copyOf(this.stampSectionIndex, size);
                this.stampVersion = Arrays.copyOf(this.stampVersion, size);
                this.stampChunk = Arrays.copyOf(this.stampChunk, size);
                this.stampSection = Arrays.copyOf(this.stampSection, size);
            }
            int i = this.stamps++;
            this.stampChunkX[i] = chunkX;
            this.stampChunkZ[i] = chunkZ;
            this.stampSectionY[i] = sectionY;
            // Only known fixed offsets can reuse an index; custom dimension getters stay live.
            // each hit still reads the current section array, identity and layer-0 version.
            this.stampSectionIndex[i] = chunk != null && chunk.getClass() == LevelDBChunk.class
                    && ((LevelDBChunk) chunk).hasStableSectionOffset()
                    ? (int) (((LevelDBChunk) chunk).getSectionOffset() + (float) sectionY) : -1;
            this.stampVersion[i] = version;
            this.stampChunk[i] = chunk;
            this.stampSection[i] = section;
        }

        void candidate(int x, int y, int z, long pair) {
            if (this.candidates == this.candidateX.length) {
                int size = this.candidates << 1;
                this.candidateX = Arrays.copyOf(this.candidateX, size);
                this.candidateY = Arrays.copyOf(this.candidateY, size);
                this.candidateZ = Arrays.copyOf(this.candidateZ, size);
                this.candidatePair = Arrays.copyOf(this.candidatePair, size);
            }
            int i = this.candidates++;
            this.candidateX[i] = x;
            this.candidateY[i] = y;
            this.candidateZ[i] = z;
            this.candidatePair[i] = pair;
        }

        void commit(AxisAlignedBB scanBox, AxisAlignedBB entityBox) {
            if (!this.cachable) {
                this.valid = false;
                return;
            }
            this.boxes[0] = scanBox.getMinX();
            this.boxes[1] = scanBox.getMinY();
            this.boxes[2] = scanBox.getMinZ();
            this.boxes[3] = scanBox.getMaxX();
            this.boxes[4] = scanBox.getMaxY();
            this.boxes[5] = scanBox.getMaxZ();
            this.boxes[6] = entityBox.getMinX();
            this.boxes[7] = entityBox.getMinY();
            this.boxes[8] = entityBox.getMinZ();
            this.boxes[9] = entityBox.getMaxX();
            this.boxes[10] = entityBox.getMaxY();
            this.boxes[11] = entityBox.getMaxZ();
            this.valid = true;
            this.simpleBoxes = scanBox.getClass() == SimpleAxisAlignedBB.class
                    && entityBox.getClass() == SimpleAxisAlignedBB.class;
        }
    }

    private static long[] scratchPairs(int size) {
        if (size > SCRATCH_RETAIN_LIMIT) {
            return new long[size];
        }
        long[] buffer = SCRATCH_PAIRS.get();
        if (buffer.length < size) {
            buffer = new long[Math.max(size, buffer.length << 1)];
            SCRATCH_PAIRS.set(buffer);
        }
        return buffer;
    }

    private static byte[] scratchCells(int size) {
        if (size > SCRATCH_RETAIN_LIMIT) {
            return new byte[size];
        }
        byte[] buffer = SCRATCH_CELLS.get();
        if (buffer.length < size) {
            buffer = new byte[Math.max(size, buffer.length << 1)];
            SCRATCH_CELLS.set(buffer);
        }
        return buffer;
    }

    /**
     * Gets blocks around the entity's current position.
     *
     * @return Array of blocks around the entity
     */
    public Block[] getBlocksAround() {
        return getBlocksInBoundingBox(entity.getBoundingBox());
    }

    /**
     * Gets blocks in bounding box.
     *
     * @param boundingBox Bounding box to check
     * @return Array of blocks
     */
    public Block[] getBlocksInBoundingBox(AxisAlignedBB boundingBox) {
        Level level = entity.getLevel();
        if (level == null || entity.isClosed() || !isFinite(boundingBox)) return Block.EMPTY_ARRAY;

        int minX = NukkitMath.floorDouble(boundingBox.getMinX());
        int minY = NukkitMath.floorDouble(boundingBox.getMinY());
        int minZ = NukkitMath.floorDouble(boundingBox.getMinZ());
        // Loops include the upper cell; floor avoids visiting a cell beyond a fractional maximum.
        int maxX = NukkitMath.floorDouble(boundingBox.getMaxX());
        int maxY = NukkitMath.floorDouble(boundingBox.getMaxY());
        int maxZ = NukkitMath.floorDouble(boundingBox.getMaxZ());

        if (minX > maxX || minY > maxY || minZ > maxZ) return Block.EMPTY_ARRAY;

        int clampedMinY = Math.max(minY, level.getMinBlockY());
        int clampedMaxY = Math.min(maxY, level.getMaxBlockY());
        if (clampedMinY > clampedMaxY) return Block.EMPTY_ARRAY;

        // long arithmetic avoids int overflow (NegativeArraySizeException); cap bounds runaway queries.
        long estimatedCount = (long) (maxX - minX + 1) * (maxZ - minZ + 1) * (clampedMaxY - clampedMinY + 1);
        if (estimatedCount <= 0 || estimatedCount > MAX_BOUNDING_BOX_ITERATIONS) {
            logRunawayAABB(entity, boundingBox, "getBlocksInBoundingBox");
            return Block.EMPTY_ARRAY;
        }

        Block[] result = new Block[(int) Math.min(estimatedCount, 64)];
        int count = 0;
        boolean standardLevel = level.getClass() == Level.class;
        boolean standardProvider = standardLevel && level.getProvider() != null
                && level.getProvider().getClass() == LevelDBProvider.class;

        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                FullChunk chunk = chunkAt(level, entity.chunk, x, z);
                boolean standardChunk = standardProvider && chunk != null && chunk.getClass() == LevelDBChunk.class
                        && chunk.getProvider() == level.getProvider() && chunk.getX() == (x >> 4) && chunk.getZ() == (z >> 4);
                for (int y = clampedMinY; y <= clampedMaxY; y++) {
                    boolean haveState = false;
                    long statePair = 0L;
                    if (standardChunk) {
                        ChunkSection section = ((LevelDBChunk) chunk).getSection(y >> 4);
                        if (section.getClass() == EmptyChunkSection.class) continue;
                        if (section.getClass() == LevelDBChunkSection.class) {
                            statePair = ((LevelDBChunkSection) section).getBlockStatePair(x & 0xF, y & 0xF, z & 0xF, 0);
                            if ((int) (statePair >>> 32) == Block.AIR) continue;
                            haveState = true;
                        }
                    }
                    if (!haveState && isAirAt(chunk, x, y, z)) continue;

                    Block block;
                    boolean detached = false;
                    if (standardLevel && level.isYInRange(y) && chunk != null
                            && chunk.getX() == (x >> 4) && chunk.getZ() == (z >> 4)) {
                        // Match Level.getBlock's unpacked path; extended metadata must not be truncated.
                        int id;
                        int meta;
                        if (haveState) {
                            id = (int) (statePair >>> 32);
                            meta = (int) statePair;
                        } else {
                            int[] state = chunk.getBlockState(x & 0xF, y, z & 0xF, 0);
                            id = state[0];
                            meta = state[1];
                        }
                        block = Block.get(id, meta, level, x, y, z, 0);
                        // The earlier air probe or a custom factory's returned id cannot prove ownership.
                        detached = id >= 0 && id < CustomBlockManager.LOWEST_CUSTOM_BLOCK_ID;
                    } else {
                        block = level.getBlock(chunk, x, y, z, 0, false);
                    }
                    if (block == null || block.isAir()) continue;

                    if (count == result.length) {
                        result = Arrays.copyOf(result, (int) Math.min((long) result.length * 2, estimatedCount));
                    }

                    result[count++] = detached ? block : block.clone();
                }
            }
        }

        return count == 0 ? Block.EMPTY_ARRAY : Arrays.copyOf(result, count);
    }

    /**
     * Checks if bounding box intersects specific block type.
     *
     * @param boundingBox The bounding box to test.
     * @param targetBlockId The block ID to check (e.g., Block.FIRE).
     * @return {@code true} if any matching block intersects the box.
     */
    public boolean isInsideBlock(
            AxisAlignedBB boundingBox,
            int targetBlockId
    ) {
        Level level = entity.getLevel();
        if (level == null || entity.isClosed() || !isFinite(boundingBox)) return false;

        int minX = NukkitMath.floorDouble(boundingBox.getMinX());
        int minY = NukkitMath.floorDouble(boundingBox.getMinY());
        int minZ = NukkitMath.floorDouble(boundingBox.getMinZ());
        int maxX = NukkitMath.floorDouble(boundingBox.getMaxX());
        int maxY = NukkitMath.floorDouble(boundingBox.getMaxY());
        int maxZ = NukkitMath.floorDouble(boundingBox.getMaxZ());

        if (minX > maxX || minY > maxY || minZ > maxZ) return false;

        int clampedMinY = Math.max(minY, level.getMinBlockY());
        int clampedMaxY = Math.min(maxY, level.getMaxBlockY());
        if (clampedMinY > clampedMaxY) return false;
        if (exceedsMaxIterations(minX, clampedMinY, minZ, maxX, clampedMaxY, maxZ)) {
            logRunawayAABB(entity, boundingBox, "isInsideBlock");
            return false;
        }

        boolean skipAir = targetBlockId != Block.AIR;
        boolean standardLevel = level.getClass() == Level.class;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                FullChunk chunk = chunkAt(level, entity.chunk, x, z);
                boolean standardChunk = standardLevel && chunk != null && chunk.getClass() == LevelDBChunk.class;
                for (int y = clampedMinY; y <= clampedMaxY; y++) {
                    int id = chunk == null ? Block.AIR : chunk.getBlockId(x & 0xF, y, z & 0xF, 0);
                    if (skipAir && id == Block.AIR) continue;
                    // Custom factories may materialise a different id; only built-in paths filter by raw id.
                    if (standardChunk && id >= 0 && id < CustomBlockManager.LOWEST_CUSTOM_BLOCK_ID
                            && id != targetBlockId) {
                        ChunkSection section = ((LevelDBChunk) chunk).getSection(y >> 4);
                        if (section.getClass() == LevelDBChunkSection.class || section.getClass() == EmptyChunkSection.class) continue;
                    }

                    Block block = level.getBlock(chunk, x, y, z, 0, false);
                    if (block == null || block.getId() != targetBlockId) continue;

                    if (block.collidesWithBB(boundingBox, true)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /*
     * API
        Contains auxiliary collision methods
        Uses lists instead of arrays
     */

    /**
     * Gets colliding entities within a bounding box.
     *
     * @param level The level to check
     * @param boundingBox The axis-aligned bounding box to check
     * @return List of colliding entities
     */
    public static List<Entity> getCollidingEntities(Level level, AxisAlignedBB boundingBox) {
        return getCollidingEntities(level, boundingBox, null);
    }

    /**
     * Gets colliding entities within a bounding box.
     *
     * @param level The level to check
     * @param boundingBox The axis-aligned bounding box to check
     * @param entity Entity to exclude from results (can be null)
     * @return List of colliding entities
     */
    public static List<Entity> getCollidingEntities(Level level, AxisAlignedBB boundingBox, @Nullable Entity entity) {
        List<Entity> nearby = new ArrayList<>();

        if ((entity == null || entity.canCollide()) && isFinite(boundingBox)) {
            // 龙只登记在中心区块，投射物可能先在相邻区块碰到龙头。
            // Dragons are indexed by their centre chunk even when a projectile hits the head in an adjacent chunk.
            double padding = entity instanceof EntityProjectile ? EntityEnderDragon.WIDTH / 2 : 2;
            int minX = NukkitMath.floorDouble((boundingBox.getMinX() - padding) / 16);
            int maxX = NukkitMath.floorDouble((boundingBox.getMaxX() + padding) / 16);
            int minZ = NukkitMath.floorDouble((boundingBox.getMinZ() - padding) / 16);
            int maxZ = NukkitMath.floorDouble((boundingBox.getMaxZ() + padding) / 16);

            // Guard against oversized chunk ranges (e.g. from corrupted positions): a 1M-block sweep is already unreasonable.
            long chunkRange = (long) (maxX - minX + 1) * (maxZ - minZ + 1);
            if (chunkRange <= 0 || chunkRange > MAX_BOUNDING_BOX_ITERATIONS) {
                if (entity != null) {
                    logRunawayAABB(entity, boundingBox, "getCollidingEntities");
                } else {
                    logRunawayAABBStatic(boundingBox, "getCollidingEntities");
                }
                return nearby;
            }

            for (int x = minX; x <= maxX; ++x) {
                for (int z = minZ; z <= maxZ; ++z) {
                    for (Entity e : level.getChunkEntities(x, z, false).values()) {
                        if ((entity == null || (e != entity && entity.canCollideWith(e))) && e.getBoundingBox().intersectsWith(boundingBox)) {
                            nearby.add(e);
                        }
                    }
                }
            }
        }

        return nearby;
    }

    /**
     * Typed pickup snapshot, using PNX's loaded-only item query and MOT's chunk/iteration order.
     * Empty indexed chunks never traverse their entity map. A lazy detached snapshot avoids the
     * intermediate Entity array while preserving the old pre-event spatial snapshot: a plugin
     * moving or spawning an entity during pickup must not change this query's remaining results.
     */
    public static List<Entity> getPickupEntities(Level level, AxisAlignedBB boundingBox, boolean itemsOnly) {
        if (!isFinite(boundingBox)) return Collections.emptyList();
        int minX = NukkitMath.floorDouble((boundingBox.getMinX() - 2) / 16);
        int maxX = NukkitMath.floorDouble((boundingBox.getMaxX() + 2) / 16);
        int minZ = NukkitMath.floorDouble((boundingBox.getMinZ() - 2) / 16);
        int maxZ = NukkitMath.floorDouble((boundingBox.getMaxZ() + 2) / 16);
        long chunkRange = ((long) maxX - minX + 1) * ((long) maxZ - minZ + 1);
        if (chunkRange <= 0 || chunkRange > MAX_BOUNDING_BOX_ITERATIONS) {
            logRunawayAABBStatic(boundingBox, "getPickupEntities");
            return Collections.emptyList();
        }
        List<Entity> nearby = null;
        for (int x = minX; x <= maxX; ++x) {
            for (int z = minZ; z <= maxZ; ++z) {
                FullChunk chunk = level.getChunkIfLoaded(x, z);
                if (chunk == null || !chunk.hasPickupEntities(itemsOnly)) continue;
                for (Entity entity : chunk.getEntities().values()) {
                    if (FullChunk.isPickupEntity(entity, itemsOnly)
                            && (itemsOnly ? entity.getBoundingBox() : entity.boundingBox).intersectsWith(boundingBox)) {
                        if (nearby == null) nearby = new ArrayList<>(3);
                        nearby.add(entity);
                    }
                }
            }
        }
        return nearby == null ? Collections.emptyList() : nearby;
    }

    /**
     * Gets blocks that collide with bounding box in a level.
     *
     * @param level The level to check
     * @param boundingBox The axis-aligned bounding box
     * @return List of colliding blocks
     */
    public static @NotNull List<Block> getCollisionBlocks(
            Level level,
            AxisAlignedBB boundingBox
    ) {
        return getCollisionBlocks(
                level,
                boundingBox,
                null,
                false,
                false
        );
    }

    /**
     * Gets blocks that collide with bounding box in a level.
     *
     * @param level The level to check
     * @param boundingBox The axis-aligned bounding box
     * @param entity Optional entity for chunk reference
     * @param targetFirst If true, returns at first collision
     * @return List of colliding blocks
     */
    public static @NotNull List<Block> getCollisionBlocks(
            Level level,
            AxisAlignedBB boundingBox,
            Entity entity,
            boolean targetFirst
    ) {
        return getCollisionBlocks(
                level,
                boundingBox,
                entity,
                targetFirst,
                false,
                NOT_AIR
        );
    }

    /**
     * Gets blocks that collide with bounding box in a level.
     *
     * @param level The level to check
     * @param boundingBox The axis-aligned bounding box
     * @param entity Optional entity for chunk reference
     * @param targetFirst If true, returns at first collision
     * @param ignoreCollidesCheck If true, ignores block.canPassThrough() check
     * @return List of colliding blocks
     */
    public static @NotNull List<Block> getCollisionBlocks(
            Level level,
            AxisAlignedBB boundingBox,
            Entity entity,
            boolean targetFirst,
            boolean ignoreCollidesCheck
    ) {
        return getCollisionBlocks(
                level,
                boundingBox,
                entity,
                targetFirst,
                ignoreCollidesCheck,
                NOT_AIR
        );
    }

    /**
     * Gets blocks that collide with bounding box in a level.
     *
     * @param level The level to check
     * @param boundingBox The axis-aligned bounding box
     * @param entity Optional entity for chunk reference
     * @param targetFirst If true, returns at first collision
     * @param ignoreCollidesCheck If true, ignores block.canPassThrough() check
     * @param condition Additional condition for block filtering
     * @return List of colliding blocks
     */
    public static List<Block> getCollisionBlocks(
            Level level,
            AxisAlignedBB boundingBox,
            Entity entity,
            boolean targetFirst,
            boolean ignoreCollidesCheck,
            Predicate<Block> condition
    ) {
        if (level == null || !isFinite(boundingBox)) return Collections.emptyList();

        int minX = NukkitMath.floorDouble(boundingBox.getMinX());
        int minY = NukkitMath.floorDouble(boundingBox.getMinY());
        int minZ = NukkitMath.floorDouble(boundingBox.getMinZ());
        int maxX = NukkitMath.floorDouble(boundingBox.getMaxX());
        int maxY = NukkitMath.floorDouble(boundingBox.getMaxY());
        int maxZ = NukkitMath.floorDouble(boundingBox.getMaxZ());

        if (minX > maxX || minY > maxY || minZ > maxZ) return Collections.emptyList();

        int clampedMinY = Math.max(minY, level.getMinBlockY());
        int clampedMaxY = Math.min(maxY, level.getMaxBlockY());
        if (clampedMinY > clampedMaxY) return Collections.emptyList();
        if (exceedsMaxIterations(minX, clampedMinY, minZ, maxX, clampedMaxY, maxZ)) {
            if (entity != null) {
                logRunawayAABB(entity, boundingBox, "getCollisionBlocks(static)");
            } else {
                logRunawayAABBStatic(boundingBox, "getCollisionBlocks(static)");
            }
            return Collections.emptyList();
        }

        // Only the built-in filter is known to reject air; a caller-supplied predicate may well be
        // looking for it, so the fast path stays off for anything else.
        boolean skipAir = condition == NOT_AIR;
        FullChunk hint = entity != null && entity.getLevel() == level ? entity.chunk : null;

        if (targetFirst) {
            for (int z = minZ; z <= maxZ; ++z) {
                for (int x = minX; x <= maxX; ++x) {
                    FullChunk chunk = chunkAt(level, hint, x, z);
                    for (int y = clampedMinY; y <= clampedMaxY; ++y) {
                        if (skipAir && isAirAt(chunk, x, y, z)) continue;

                        Block block = level.getBlock(chunk, x, y, z, 0, false);
                        if (block != null && condition.test(block) &&
                                (ignoreCollidesCheck || block.collidesWithBB(boundingBox))) {
                            return Collections.singletonList(block);
                        }
                    }
                }
            }
        } else {
            List<Block> collides = new ArrayList<>();
            for (int z = minZ; z <= maxZ; ++z) {
                for (int x = minX; x <= maxX; ++x) {
                    FullChunk chunk = chunkAt(level, hint, x, z);
                    for (int y = clampedMinY; y <= clampedMaxY; ++y) {
                        if (skipAir && isAirAt(chunk, x, y, z)) continue;

                        Block block = level.getBlock(chunk, x, y, z, 0, false);
                        if (block != null && condition.test(block) &&
                                (ignoreCollidesCheck || block.collidesWithBB(boundingBox))) {
                            collides.add(block);
                        }
                    }
                }
            }
            return collides;
        }

        return Collections.emptyList();
    }

    /**
     * Checks if there are any collision blocks in the bounding box.
     *
     * @param level Level to check
     * @param entity Optional entity for chunk reference
     * @param boundingBox The axis-aligned bounding box
     * @param checkCanPassThrough If true, checks block.canPassThrough()
     * @return true if there are collision blocks
     */
    public static boolean hasCollisionBlocks(
            Level level,
            @Nullable Entity entity,
            AxisAlignedBB boundingBox,
            boolean checkCanPassThrough
    ) {
        if (level == null || !isFinite(boundingBox)) return false;

        int minX = NukkitMath.floorDouble(boundingBox.getMinX());
        int minY = NukkitMath.floorDouble(boundingBox.getMinY());
        int minZ = NukkitMath.floorDouble(boundingBox.getMinZ());
        int maxX = NukkitMath.floorDouble(boundingBox.getMaxX());
        int maxY = NukkitMath.floorDouble(boundingBox.getMaxY());
        int maxZ = NukkitMath.floorDouble(boundingBox.getMaxZ());

        if (minX > maxX || minY > maxY || minZ > maxZ) return false;

        int clampedMinY = Math.max(minY, level.getMinBlockY());
        int clampedMaxY = Math.min(maxY, level.getMaxBlockY());
        if (clampedMinY > clampedMaxY) return false;
        if (exceedsMaxIterations(minX, clampedMinY, minZ, maxX, clampedMaxY, maxZ)) {
            if (entity != null) {
                logRunawayAABB(entity, boundingBox, "hasCollisionBlocks");
            } else {
                logRunawayAABBStatic(boundingBox, "hasCollisionBlocks");
            }
            return false;
        }

        FullChunk hint = entity != null && entity.getLevel() == level ? entity.chunk : null;
        for (int z = minZ; z <= maxZ; ++z) {
            for (int x = minX; x <= maxX; ++x) {
                FullChunk chunk = chunkAt(level, hint, x, z);
                for (int y = clampedMinY; y <= clampedMaxY; ++y) {
                    // Air passes through and owns no bounding box, so it never reached `return true`.
                    if (isAirAt(chunk, x, y, z)) continue;

                    Block block = level.getBlock(chunk, x, y, z, 0, false);
                    if (block != null &&
                            (!checkCanPassThrough || !block.canPassThrough()) &&
                            block.collidesWithBB(boundingBox)) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    /**
     * Checks if there are any collision blocks in the bounding box.
     *
     * @param level Level to check
     * @param entity Entity for chunk reference
     * @param boundingBox The axis-aligned bounding box
     * @return true if there are collision blocks
     */
    public static boolean hasCollisionBlocks(
            Level level,
            Entity entity,
            AxisAlignedBB boundingBox
    ) {
        return hasCollisionBlocks(
                level,
                entity,
                boundingBox,
                true
        );
    }

    /**
     * Tests exposed upper faces inside a player's bounded foot probe. The probe's maxY includes
     * the caller's small coordinate-rounding tolerance; minY keeps its existing support depth.
     *
     * <p>A top face alone is insufficient: it may be hidden inside a stacked wall. Only the
     * part covered by shapes crossing the foot cap is excluded. Uncovered floor or a lower
     * stair remains support, including tiny side overlaps caused by float wire coordinates.
     */
    public static boolean hasExposedBlockSupport(Level level, Entity entity, AxisAlignedBB boundingBox) {
        if (level == null || !isFinite(boundingBox)) return false;

        int minX = NukkitMath.floorDouble(boundingBox.getMinX());
        int minY = NukkitMath.floorDouble(boundingBox.getMinY());
        int minZ = NukkitMath.floorDouble(boundingBox.getMinZ());
        int maxX = NukkitMath.floorDouble(boundingBox.getMaxX());
        int maxY = NukkitMath.floorDouble(boundingBox.getMaxY());
        int maxZ = NukkitMath.floorDouble(boundingBox.getMaxZ());
        if (minX > maxX || minY > maxY || minZ > maxZ) return false;

        int clampedMinY = Math.max(minY, level.getMinBlockY());
        int clampedMaxY = Math.min(maxY, level.getMaxBlockY());
        if (clampedMinY > clampedMaxY) return false;
        if (exceedsMaxIterations(minX, clampedMinY, minZ, maxX, clampedMaxY, maxZ)) {
            if (entity != null) {
                logRunawayAABB(entity, boundingBox, "hasExposedBlockSupport");
            } else {
                logRunawayAABBStatic(boundingBox, "hasExposedBlockSupport");
            }
            return false;
        }

        FullChunk hint = entity != null && entity.getLevel() == level ? entity.chunk : null;
        List<AxisAlignedBB> shapes = null;
        for (int z = minZ; z <= maxZ; ++z) {
            for (int x = minX; x <= maxX; ++x) {
                FullChunk chunk = chunkAt(level, hint, x, z);
                for (int y = clampedMinY; y <= clampedMaxY; ++y) {
                    if (isAirAt(chunk, x, y, z)) continue;
                    Block block = level.getBlock(chunk, x, y, z, 0, false);
                    if (block == null || block.canPassThrough()) continue;

                    if (shapes == null) shapes = new ArrayList<>(4);
                    block.addCollisionBoxesToList(boundingBox, shapes);
                }
            }
        }
        if (shapes == null) return false;
        for (AxisAlignedBB shape : shapes) {
            double top = shape.getMaxY();
            if (Double.isFinite(top) && top > boundingBox.getMinY() && top <= boundingBox.getMaxY()
                    && hasExposedTop(shape, shapes, boundingBox)) {
                return true;
            }
        }
        return false;
    }

    /** Exact rectangle coverage inside the feet band; no horizontal tolerance or extra world reads. */
    private static boolean hasExposedTop(AxisAlignedBB support, List<AxisAlignedBB> shapes, AxisAlignedBB probe) {
        double minX = Math.max(support.getMinX(), probe.getMinX());
        double minZ = Math.max(support.getMinZ(), probe.getMinZ());
        double maxX = Math.min(support.getMaxX(), probe.getMaxX());
        double maxZ = Math.min(support.getMaxZ(), probe.getMaxZ());
        if (!(minX < maxX && minZ < maxZ)) return false;

        // Within each X strip the covering shapes are constant. Walk the union of their Z
        // intervals; a gap is an exposed part of this upper face. Boundaries use strict area
        // comparisons, so even a very thin real edge survives without an arbitrary inset.
        for (double x = minX; x < maxX;) {
            double nextX = maxX;
            for (AxisAlignedBB shape : shapes) {
                double top = shape.getMaxY();
                if (!Double.isFinite(top) || top <= probe.getMaxY()
                        || shape.getMaxZ() <= minZ || shape.getMinZ() >= maxZ) continue;
                if (shape.getMinX() > x) nextX = Math.min(nextX, shape.getMinX());
                if (shape.getMaxX() > x) nextX = Math.min(nextX, shape.getMaxX());
            }
            for (double z = minZ; z < maxZ;) {
                double coveredUntil = z;
                for (AxisAlignedBB shape : shapes) {
                    double top = shape.getMaxY();
                    if (Double.isFinite(top) && top > probe.getMaxY()
                            && shape.getMinX() < nextX && shape.getMaxX() > x
                            && shape.getMinZ() <= z && shape.getMaxZ() > coveredUntil) {
                        coveredUntil = shape.getMaxZ();
                    }
                }
                if (coveredUntil == z) return true;
                z = coveredUntil;
            }
            x = nextX;
        }
        return false;
    }

    /**
     * Gets collision cubes (bounding boxes) for blocks.
     *
     * @param level Level to check
     * @param entity Optional entity to exclude from entity collisions
     * @param boundingBox The axis-aligned bounding box
     * @param entities If true, includes entity collisions
     * @param solidEntities If true, includes only solid entities
     * @return List of collision cubes
     */
    public static List<AxisAlignedBB> getCollisionCubes(
            Level level,
            Entity entity,
            AxisAlignedBB boundingBox,
            boolean entities,
            boolean solidEntities
    ) {
        if (level == null || !isFinite(boundingBox)) return Block.EMPTY_LIST;

        List<AxisAlignedBB> collides = new ArrayList<>();

        int minX = NukkitMath.floorDouble(boundingBox.getMinX());
        int minY = NukkitMath.floorDouble(boundingBox.getMinY());
        int minZ = NukkitMath.floorDouble(boundingBox.getMinZ());
        int maxX = NukkitMath.floorDouble(boundingBox.getMaxX());
        int maxY = NukkitMath.floorDouble(boundingBox.getMaxY());
        int maxZ = NukkitMath.floorDouble(boundingBox.getMaxZ());

        if (minX > maxX || minY > maxY || minZ > maxZ) {
            return collides;
        }

        int clampedMinY = Math.max(minY, level.getMinBlockY());
        int clampedMaxY = Math.min(maxY, level.getMaxBlockY());
        if (clampedMinY > clampedMaxY) {
            return collides;
        }
        if (exceedsMaxIterations(minX, clampedMinY, minZ, maxX, clampedMaxY, maxZ)) {
            if (entity != null) {
                logRunawayAABB(entity, boundingBox, "getCollisionCubes");
            } else {
                logRunawayAABBStatic(boundingBox, "getCollisionCubes");
            }
            return collides;
        }

        FullChunk hint = entity != null && entity.getLevel() == level ? entity.chunk : null;
        for (int z = minZ; z <= maxZ; ++z) {
            for (int x = minX; x <= maxX; ++x) {
                FullChunk chunk = chunkAt(level, hint, x, z);
                for (int y = clampedMinY; y <= clampedMaxY; ++y) {
                    // Air is neither a barrier nor solid: it contributed no cube here.
                    if (isAirAt(chunk, x, y, z)) continue;

                    Block block = level.getBlock(chunk, x, y, z, 0, false);
                    if (block instanceof BlockBarrier && entity.canPassThroughBarrier()) {
                        continue;
                    }
                    if (!block.canPassThrough()) {
                        block.addCollisionBoxesToList(boundingBox, collides);
                    }
                }
            }
        }

        if (entities || solidEntities) {
            for (Entity e : getCollidingEntities(level, boundingBox.grow(0.25f, 0.25f, 0.25f), entity)) {
                if (solidEntities || !e.canPassThrough()) {
                    collides.add(e.getBoundingBox().clone());
                }
            }
        }

        return collides;
    }

    /**
     * Gets collision cubes (bounding boxes) for blocks only.
     *
     * @param level Level to check
     * @param entity Entity for level reference
     * @param boundingBox The axis-aligned bounding box
     * @return List of collision cubes
     */
    public static List<AxisAlignedBB> getCollisionCubes(
            Level level,
            Entity entity,
            AxisAlignedBB boundingBox
    ) {
        return getCollisionCubes(
                level,
                entity,
                boundingBox,
                false,
                false
        );
    }

    /**
     * Gets collision cubes (bounding boxes) for blocks only.
     *
     * @param level Level to check
     * @param entity Entity for level reference
     * @param boundingBox The axis-aligned bounding box
     * @param entities If true, includes entity collisions
     * @return List of collision cubes
     */
    public static List<AxisAlignedBB> getCollisionCubes(
            Level level,
            Entity entity,
            AxisAlignedBB boundingBox,
            boolean entities
    ) {
        return getCollisionCubes(
                level,
                entity,
                boundingBox,
                entities,
                false
        );
    }

    // ---------- ABI v11: Spatial SAP, Filter, Batch Raycast & Amanatides-Woo Wall LOS ----------

    @org.jetbrains.annotations.ApiStatus.Internal
    public static int findCollidingPairs(double[] bbs, int n, double eps, int[] outPairs, int maxPairs) {
        if (n < 0 || maxPairs < 0 || !Double.isFinite(eps)) {
            return -1;
        }
        if (n <= 1) {
            return 0;
        }
        if (bbs == null || bbs.length < (long) n * 6L
                || (maxPairs > 0 && (outPairs == null || outPairs.length < (long) maxPairs * 2L))) {
            return -1;
        }
        if (cn.nukkit.utils.nativeaccel.NukkitNative.isSimEnabled()) {
            cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend = cn.nukkit.utils.nativeaccel.NukkitNative.backend();
            if (backend != null) {
                int rc = backend.simSpatialCollidePairs(bbs, n, eps, outPairs, maxPairs);
                if (rc != -1) {
                    return rc;
                }
            }
        }
        int found = 0;
        for (int i = 0; i < n; i++) {
            int bi = i * 6;
            double a0 = bbs[bi], a1 = bbs[bi + 1], a2 = bbs[bi + 2], a3 = bbs[bi + 3], a4 = bbs[bi + 4], a5 = bbs[bi + 5];
            if (!Double.isFinite(a0 + a1 + a2 + a3 + a4 + a5)) {
                return -1;
            }
            for (int j = i + 1; j < n; j++) {
                int bj = j * 6;
                double b0 = bbs[bj], b1 = bbs[bj + 1], b2 = bbs[bj + 2], b3 = bbs[bj + 3], b4 = bbs[bj + 4], b5 = bbs[bj + 5];
                boolean hit = eps == 0.0
                        ? (b3 > a0 && b0 < a3 && b4 > a1 && b1 < a4 && b5 > a2 && b2 < a5)
                        : (b3 - a0 > eps && a3 - b0 > eps && b4 - a1 > eps && a4 - b1 > eps && b5 - a2 > eps && a5 - b2 > eps);
                if (hit) {
                    if (found >= maxPairs) {
                        return -2;
                    }
                    outPairs[found * 2] = i;
                    outPairs[found * 2 + 1] = j;
                    found++;
                }
            }
        }
        return found;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public static int filterCollidingBoxes(double qMinX, double qMinY, double qMinZ,
                                           double qMaxX, double qMaxY, double qMaxZ,
                                           double[] candBbs, int n, double eps,
                                           int[] outIndices, int outCap) {
        if (n < 0 || outCap < 0 || !Double.isFinite(eps) || !Double.isFinite(qMinX + qMinY + qMinZ + qMaxX + qMaxY + qMaxZ)) {
            return -1;
        }
        if (n == 0) {
            return 0;
        }
        if (candBbs == null || candBbs.length < (long) n * 6L
                || (outCap > 0 && (outIndices == null || outIndices.length < outCap))) {
            return -1;
        }
        if (cn.nukkit.utils.nativeaccel.NukkitNative.isSimEnabled()) {
            cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend = cn.nukkit.utils.nativeaccel.NukkitNative.backend();
            if (backend != null) {
                int rc = backend.simFilterCollidingBoxes(qMinX, qMinY, qMinZ, qMaxX, qMaxY, qMaxZ,
                        candBbs, n, eps, outIndices, outCap);
                if (rc != -1) {
                    return rc;
                }
            }
        }
        int hits = 0;
        for (int i = 0; i < n; i++) {
            int b = i * 6;
            double b0 = candBbs[b], b1 = candBbs[b + 1], b2 = candBbs[b + 2], b3 = candBbs[b + 3], b4 = candBbs[b + 4], b5 = candBbs[b + 5];
            boolean hit = eps == 0.0
                    ? (b3 > qMinX && b0 < qMaxX && b4 > qMinY && b1 < qMaxY && b5 > qMinZ && b2 < qMaxZ)
                    : (b3 - qMinX > eps && qMaxX - b0 > eps && b4 - qMinY > eps && qMaxY - b1 > eps && b5 - qMinZ > eps && qMaxZ - b2 > eps);
            if (hit) {
                if (hits >= outCap) {
                    return -2;
                }
                outIndices[hits++] = i;
            }
        }
        return hits;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public static int raycastAabbBatch(double startX, double startY, double startZ,
                                       double dirX, double dirY, double dirZ,
                                       double length, double eps,
                                       double[] boxes, int n, boolean stopOnFirst,
                                       int[] outHits, int outCap) {
        if (n < 0 || !Double.isFinite(eps) || eps < 0.0) {
            return -2;
        }
        if (n > 0 && (boxes == null || boxes.length < (long) n * 6L)) {
            return -2;
        }
        if (!stopOnFirst && (outCap < 0 || (outCap > 0 && (outHits == null || outHits.length < outCap)))) {
            return -2;
        }
        if (n == 0 || !(length > 0.0)) {
            return stopOnFirst ? -1 : 0;
        }
        if (cn.nukkit.utils.nativeaccel.NukkitNative.isSimEnabled()) {
            cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend = cn.nukkit.utils.nativeaccel.NukkitNative.backend();
            if (backend != null) {
                int rc = backend.simRaycastAabbBatch(startX, startY, startZ, dirX, dirY, dirZ,
                        length, eps, boxes, n, stopOnFirst, outHits, outCap);
                if (rc != -2) {
                    return rc;
                }
            }
        }
        int hits = 0;
        for (int i = 0; i < n; i++) {
            int b = i * 6;
            if (rayIntersectsAabbSlabsJava(startX, startY, startZ, dirX, dirY, dirZ, length, eps,
                    boxes[b], boxes[b + 1], boxes[b + 2], boxes[b + 3], boxes[b + 4], boxes[b + 5])) {
                if (stopOnFirst) {
                    return i;
                }
                if (hits >= outCap) {
                    return -3;
                }
                outHits[hits++] = i;
            }
        }
        return stopOnFirst ? -1 : hits;
    }

    private static boolean rayIntersectsAabbSlabsJava(double startX, double startY, double startZ,
                                                      double dirX, double dirY, double dirZ,
                                                      double length, double eps,
                                                      double minX, double minY, double minZ,
                                                      double maxX, double maxY, double maxZ) {
        if (!(length > 0.0)) {
            return false;
        }
        double near = 0.0;
        double far = length;
        if (Math.abs(dirX) < eps) {
            if (startX < minX || startX > maxX) return false;
        } else {
            double first = (minX - startX) / dirX;
            double second = (maxX - startX) / dirX;
            double lo = Math.min(first, second);
            double hi = Math.max(first, second);
            near = Math.max(near, lo);
            far = Math.min(far, hi);
            if (near > far) return false;
        }
        if (Math.abs(dirY) < eps) {
            if (startY < minY || startY > maxY) return false;
        } else {
            double first = (minY - startY) / dirY;
            double second = (maxY - startY) / dirY;
            double lo = Math.min(first, second);
            double hi = Math.max(first, second);
            near = Math.max(near, lo);
            far = Math.min(far, hi);
            if (near > far) return false;
        }
        if (Math.abs(dirZ) < eps) {
            return startZ >= minZ && startZ <= maxZ;
        }
        double first = (minZ - startZ) / dirZ;
        double second = (maxZ - startZ) / dirZ;
        double lo = Math.min(first, second);
        double hi = Math.max(first, second);
        near = Math.max(near, lo);
        far = Math.min(far, hi);
        return near <= far;
    }

    /**
     * Fast off-heap Amanatides-Woo 3D voxel line-of-sight query on the primary thread.
     * Returns {@code 0} (clear), {@code 1} (blocked — writes {@code outWall3[0..3]} when non-null),
     * or {@code -1} when callers should fall back to their full Java block/shape inspection.
     */
    @org.jetbrains.annotations.ApiStatus.Internal
    public static int traceAmanatidesWooWallNative(Level level,
                                                   double startX, double startY, double startZ,
                                                   double endX, double endY, double endZ,
                                                   int[] outWall3) {
        if (!cn.nukkit.utils.nativeaccel.NukkitNative.isSimEnabled()
                || level == null || level.getClass() != Level.class
                || level.getProvider() == null || level.getProvider().getClass() != LevelDBProvider.class
                ) {
            return -1;
        }
        cn.nukkit.utils.nativeaccel.NativeWorldMirror mirror = level.getOrCreateNativeWorldMirror();
        if (mirror == null) {
            return -1;
        }
        return mirror.tryAmanatidesWooWallPrimary(
                level, (LevelDBProvider) level.getProvider(), (level.getServer() != null ? level.getServer().getTick() : 0L),
                startX, startY, startZ, endX, endY, endZ, outWall3);
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public static int buildVoxelTerrainProfileNative(
            int sx, int sy, int sz, int groundSliceY,
            byte[] cellStates,
            byte[] outCellKind,
            byte[] outHasArch,
            int[] outArchMinDy,
            int[] outGroundSupportDy,
            int[] outDistBlocks,
            byte[] outHasOpenBorderWater) {
        if (!cn.nukkit.utils.nativeaccel.NukkitNative.isVoxelEnabled()) {
            return -1;
        }
        cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend = cn.nukkit.utils.nativeaccel.NukkitNative.backend();
        if (backend == null) {
            return -1;
        }
        return backend.voxelBuildTerrainProfile(
                sx, sy, sz, groundSliceY, cellStates,
                outCellKind, outHasArch, outArchMinDy, outGroundSupportDy, outDistBlocks, outHasOpenBorderWater);
    }
}
