package cn.nukkit.block;

import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockFace.Axis;
import cn.nukkit.math.Vector3;
import cn.nukkit.utils.BlockColor;
import cn.nukkit.utils.Faceable;

/**
 * Created on 2016/1/5 by xtypr.
 * Package cn.nukkit.block in project nukkit .
 * The name NetherPortalBlock comes from minecraft wiki.
 */
public class BlockNetherPortal extends BlockFlowable implements Faceable {

    public BlockNetherPortal() {
        this(0);
    }

    public BlockNetherPortal(int meta) {
        super(meta);
    }

    @Override
    public String getName() {
        return "Nether Portal Block";
    }

    @Override
    public int getId() {
        return NETHER_PORTAL;
    }

    @Override
    public boolean isBreakable(Item item) {
        return false;
    }

    @Override
    public double getHardness() {
        return -1;
    }

    @Override
    public int getLightLevel() {
        return 11;
    }

    @Override
    public Item toItem() {
        return new ItemBlock(Block.get(BlockID.AIR));
    }

    @Override
    public boolean canBeFlowedInto() {
        return false;
    }

    @Override
    public boolean onBreak(Item item) {
        boolean result = super.onBreak(item);
        for (BlockFace face : BlockFace.values()) {
            Block b = this.getSide(face);
            if (b != null) {
                if (b instanceof BlockNetherPortal) {
                    result &= b.onBreak(item);
                }
            }
        }
        return result;
    }

    @Override
    public boolean hasDynamicCollision() {
        return true;
    }

    @Override
    public boolean hasEntityCollision() {
        return true;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.AIR_BLOCK_COLOR;
    }

    @Override
    public boolean canBePushed() {
        return false;
    }

    @Override
    public boolean canHarvestWithHand() {
        return false;
    }

    @Override
    protected AxisAlignedBB recalculateBoundingBox() {
        return this;
    }

    public static boolean trySpawnPortal(Level level, Vector3 pos) {
        return trySpawnPortal(level, pos, false);
    }

    public static boolean trySpawnPortal(Level level, Vector3 pos, boolean force) {
        PortalBuilder builder = new PortalBuilder(level, pos, Axis.X, force);

        if (builder.isValid() && builder.portalBlockCount == 0) {
            builder.placePortalBlocks();
            return true;
        } else {
            builder = new PortalBuilder(level, pos, Axis.Z, force);

            if (builder.isValid() && builder.portalBlockCount == 0) {
                builder.placePortalBlocks();
                return true;
            } else {
                return false;
            }
        }
    }

    public static class PortalBuilder {

        private final Level level;
        private final Axis axis;
        private final BlockFace rightDir;
        private final BlockFace leftDir;
        private int portalBlockCount;
        private Vector3 bottomLeft;
        private int height;
        private int width;

        private boolean force;

        public PortalBuilder(Level level, Vector3 pos, Axis axis, boolean force) {
            this.level = level;
            this.axis = axis;
            this.force = force;

            if (axis == Axis.X) {
                this.leftDir = BlockFace.EAST;
                this.rightDir = BlockFace.WEST;
            } else {
                this.leftDir = BlockFace.NORTH;
                this.rightDir = BlockFace.SOUTH;
            }


            for (Vector3 blockpos = pos; pos.getY() > blockpos.getY() - 21 && pos.getY() > 0 && this.isEmptyBlock(getBlockId(pos.down())); pos = pos.down()) {
            }

            int i = this.getDistanceUntilEdge(pos, this.leftDir) - 1;

            if (i >= 0) {
                this.bottomLeft = pos.getSide(this.leftDir, i);
                this.width = this.getDistanceUntilEdge(this.bottomLeft, this.rightDir);

                if (this.width < 2 || this.width > 21) {
                    this.bottomLeft = null;
                    this.width = 0;
                }
            }

            if (this.bottomLeft != null) {
                this.height = this.calculatePortalHeight();
            }
        }

        protected int getDistanceUntilEdge(Vector3 pos, BlockFace dir) {
            int i;

            for (i = 0; i < 22; ++i) {
                Vector3 v = pos.getSide(dir, i);

                if (!this.isEmptyBlock(getBlockId(v)) || getBlockId(v.down()) != OBSIDIAN) {
                    break;
                }
            }

            return getBlockId(pos.getSide(dir, i)) == OBSIDIAN ? i : 0;
        }

        public int getHeight() {
            return this.height;
        }

        public int getWidth() {
            return this.width;
        }

        protected int calculatePortalHeight() {

            loop:
            for (this.height = 0; this.height < 21; ++this.height) {
                for (int i = 0; i < this.width; ++i) {
                    Vector3 blockpos = this.bottomLeft.getSide(this.rightDir, i).up(this.height);
                    int block = getBlockId(blockpos);

                    if (!this.isEmptyBlock(block)) {
                        break loop;
                    }

                    if (block == NETHER_PORTAL) {
                        ++this.portalBlockCount;
                    }

                    if (i == 0) {
                        block = getBlockId(blockpos.getSide(this.leftDir));

                        if (block != OBSIDIAN) {
                            break loop;
                        }
                    } else if (i == this.width - 1) {
                        block = getBlockId(blockpos.getSide(this.rightDir));

                        if (block != OBSIDIAN) {
                            break loop;
                        }
                    }
                }
            }

            for (int i = 0; i < this.width; ++i) {
                if (getBlockId(this.bottomLeft.getSide(this.rightDir, i).up(this.height)) != OBSIDIAN) {
                    this.height = 0;
                    break;
                }
            }

            if (this.height <= 21 && this.height >= 3) {
                return this.height;
            } else {
                this.bottomLeft = null;
                this.width = 0;
                this.height = 0;
                return 0;
            }
        }

        private int getBlockId(Vector3 pos) {
            return this.level.getBlockIdAt(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ());
        }

        protected boolean isEmptyBlock(int id) {
            return force || id == AIR || id == FIRE || id == NETHER_PORTAL;
        }

        public boolean isValid() {
            return this.bottomLeft != null && this.width >= 2 && this.width <= 21 && this.height >= 3 && this.height <= 21;
        }

        public void placePortalBlocks() {
            for (int i = 0; i < this.width; ++i) {
                Vector3 blockpos = this.bottomLeft.getSide(this.rightDir, i);

                for (int j = 0; j < this.height; ++j) {
                    this.level.setBlock(blockpos.up(j), Block.get(NETHER_PORTAL, this.axis == Axis.X ? 1 : this.axis == Axis.Z ? 2 : 0));
                }
            }
        }
    }

    public static Position getSafePortal(Position portal) {
        Level level = portal.getLevel();
        if (level.getServer() == null || !level.getServer().isPrimaryThread()) {
            throw new IllegalStateException("Portal exits require the server thread");
        }
        Vector3 down = portal.down();
        while (isYInRange(level, down.getFloorY())
                && level.getBlockIdAt(down.getFloorX(), down.getFloorY(), down.getFloorZ()) == NETHER_PORTAL) {
            down = down.down();
        }

        Position safe = Position.fromObject(down.up(), level);
        clearPortalExit(safe);
        return safe;
    }

    /**
     * How far, in blocks along X and Z, an existing portal is searched on the other side.
     */
    private static final int PORTAL_SEARCH_RADIUS = 128;

    /**
     * Maximum Chebyshev chunk ring around the origin where the main thread may load
     * inactive chunks from disk.
     *
     * <p>Coordinate scaling loses at most seven blocks, so a portal on the return side
     * always lies in the origin chunk or an immediate neighbour (3x3 = at most 9 chunks).
     */
    private static final int PORTAL_DISK_LOAD_CHUNK_RADIUS = 1;

    /**
     * Searches chunks in expanding Chebyshev rings around {@code pos} (within the
     * {@value #PORTAL_SEARCH_RADIUS}-block horizontal window) and returns the closest
     * portal block found in the first matching chunk.
     *
     * <p>Off the server thread, only already-loaded generated chunks are inspected via
     * {@link Level#getChunkIfLoaded(int, int)}; no chunks are loaded from disk and no
     * world state is mutated. On the server thread, cold disk loads are strictly bounded
     * to {@value #PORTAL_DISK_LOAD_CHUNK_RADIUS} chunk rings around the origin and
     * ungenerated chunks are never generated on the spot.
     */
    public static Position findNearestPortal(Position pos) {
        Level level = pos.getLevel();
        int originX = pos.getFloorX();
        int originY = pos.getFloorY();
        int originZ = pos.getFloorZ();
        int originChunkX = originX >> 4;
        int originChunkZ = originZ >> 4;
        int chunkRadius = (PORTAL_SEARCH_RADIUS >> 4) + 1;

        Position found = null;
        for (int ring = 0; ring <= chunkRadius && found == null; ring++) {
            for (int chunkX = originChunkX - ring; chunkX <= originChunkX + ring && found == null; chunkX++) {
                for (int chunkZ = originChunkZ - ring; chunkZ <= originChunkZ + ring && found == null; chunkZ++) {
                    if (Math.max(Math.abs(chunkX - originChunkX), Math.abs(chunkZ - originChunkZ)) != ring) {
                        continue;
                    }
                    found = findPortalInChunk(
                            level, chunkX, chunkZ, originX, originY, originZ,
                            ring <= PORTAL_DISK_LOAD_CHUNK_RADIUS);
                }
            }
        }

        if (found == null) {
            return null;
        }
        // Only the server thread may mutate live block state. Async player lookups
        // defer exit clearing to getSafePortal on the main thread after revalidation.
        if (level.getServer().isPrimaryThread()) {
            getSafePortal(found);
        }
        return found;
    }

    /** Revalidate a portal candidate without loading a chunk or trusting a stale frame. */
    public static boolean isPortalLoaded(Position portal) {
        if (portal == null || portal.level == null || !isYInRange(portal.level, portal.getFloorY())) {
            return false;
        }
        BaseFullChunk chunk = portal.level.getChunkIfLoaded(portal.getFloorX() >> 4, portal.getFloorZ() >> 4);
        return usablePortalChunk(chunk)
                && chunk.getBlockId(portal.getFloorX() & 15, portal.getFloorY(), portal.getFloorZ() & 15) == NETHER_PORTAL;
    }

    /**
     * Checks that the 3x3 chunk footprint around {@code portal} is mounted and generated
     * before inspecting terrain or constructing a new portal frame.
     */
    public static boolean isPortalDestinationReady(Position portal) {
        if (portal == null || portal.level == null) {
            return false;
        }
        int cx = portal.getFloorX() >> 4;
        int cz = portal.getFloorZ() >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (!usablePortalChunk(portal.level.getChunkIfLoaded(cx + dx, cz + dz))) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean usablePortalChunk(BaseFullChunk chunk) {
        return chunk != null && chunk.isGenerated();
    }

    private static boolean isYInRange(Level level, int y) {
        return y >= level.getMinBlockY() && y <= level.getMaxBlockY();
    }

    private static void clearPortalExit(Position portal) {
        Level level = portal.level;
        if (level.getServer() == null || !level.getServer().isPrimaryThread()) {
            throw new IllegalStateException("Portal exits require the server thread");
        }
        Vector3 up = portal.up();
        int x = up.getFloorX(), y = up.getFloorY(), z = up.getFloorZ();
        if (!isYInRange(level, y)) {
            return;
        }
        int id = level.getBlockIdAt(x, y, z);
        if (id != AIR && id != OBSIDIAN && id != NETHER_PORTAL && id != BEDROCK) {
            int baseY = portal.getFloorY();
            for (int xx = -1; xx < 4; xx++) {
                for (int yy = 0; yy < 3; yy++) {
                    int cy = baseY + yy;
                    if (!isYInRange(level, cy)) {
                        continue;
                    }
                    for (int zz = -1; zz < 3; zz++) {
                        int existing = level.getBlockIdAt(x + xx, cy, z + zz);
                        if (existing != AIR && existing != OBSIDIAN && existing != NETHER_PORTAL && existing != BEDROCK) {
                            level.setBlockAt(x + xx, cy, z + zz, AIR);
                        }
                    }
                }
            }
        }
    }

    private static Position findPortalInChunk(
            Level level, int chunkX, int chunkZ,
            int originX, int originY, int originZ, boolean mayLoadFromDisk) {
        // Level#getChunk(..., false) synchronously loads and mounts cold chunks from disk.
        // Worker threads must never load or mount chunks; even on the server thread, disk
        // loads are strictly limited to the immediate origin neighbourhood.
        BaseFullChunk chunk = level.getChunkIfLoaded(chunkX, chunkZ);
        if (chunk == null) {
            if (!mayLoadFromDisk || !level.getServer().isPrimaryThread()
                    || !level.loadChunk(chunkX, chunkZ, false)) {
                return null;
            }
            chunk = level.getChunkIfLoaded(chunkX, chunkZ);
        }
        if (!usablePortalChunk(chunk)) {
            return null;
        }

        int baseX = chunkX << 4;
        int baseZ = chunkZ << 4;
        int minY = level.getMinBlockY();
        int maxY = level.getMaxBlockY();
        Position best = null;
        long bestDistSq = Long.MAX_VALUE;
        for (int x = 0; x < 16; x++) {
            int wx = baseX + x;
            long dx = (long) wx - originX;
            if (Math.abs(dx) > PORTAL_SEARCH_RADIUS) {
                continue;
            }
            for (int z = 0; z < 16; z++) {
                int wz = baseZ + z;
                long dz = (long) wz - originZ;
                if (Math.abs(dz) > PORTAL_SEARCH_RADIUS) {
                    continue;
                }
                for (int y = minY; y < maxY; y++) {
                    if (chunk.getBlockId(x, y, z) == NETHER_PORTAL) {
                        long dy = (long) y - originY;
                        long distSq = dx * dx + dy * dy + dz * dz;
                        if (distSq < bestDistSq) {
                            bestDistSq = distSq;
                            best = new Position(wx, y, wz, level);
                        }
                    }
                }
            }
        }
        return best;
    }

    /**
     * How far up and down a footing for a freshly built portal is searched.
     */
    private static final int PORTAL_GROUND_SEARCH = 96;

    /**
     * Builds a portal frame around the given position.
     *
     * <p>Preserves the original {@code void} signature for plugin binary compatibility;
     * callers that need the actual ground-adjusted frame origin should use
     * {@link #spawnPortalAndGetPosition(Position)}.
     */
    public static void spawnPortal(Position pos) {
        spawnPortalAndGetPosition(pos);
    }

    /**
     * Builds a portal frame around the given position and returns the actual frame origin.
     *
     * <p>The incoming Y is the mirrored entry height and may sit in mid-air or inside lava.
     * The frame is therefore lowered onto the first solid footing below {@code pos}, or
     * raised onto the first footing above it, and stays at the clamped height only when no
     * footing is found within {@value #PORTAL_GROUND_SEARCH} blocks.
     */
    public static Position spawnPortalAndGetPosition(Position pos) {
        Level lvl = pos.level;
        int x = pos.getFloorX(), z = pos.getFloorZ();
        int y = frameHeightFor(lvl, x, pos.getFloorY(), z);
        Position spawned = new Position(x, y, z, lvl);

        for (int xx = -1; xx < 4; xx++) {
            for (int yy = 1; yy < 4; yy++) {
                for (int zz = -1; zz < 3; zz++) {
                    lvl.setBlockAt(x + xx, y + yy, z + zz, AIR);
                }
            }
        }

        lvl.setBlockAt(x + 1, y, z, OBSIDIAN);
        lvl.setBlockAt(x + 2, y, z, OBSIDIAN);

        z += 1;
        lvl.setBlockAt(x, y, z, OBSIDIAN);
        lvl.setBlockAt(x + 1, y, z, OBSIDIAN);
        lvl.setBlockAt(x + 2, y, z, OBSIDIAN);
        lvl.setBlockAt(x + 3, y, z, OBSIDIAN);

        z += 1;
        lvl.setBlockAt(x + 1, y, z, OBSIDIAN);
        lvl.setBlockAt(x + 2, y, z, OBSIDIAN);

        z -= 1;
        y += 1;
        lvl.setBlockAt(x, y, z, OBSIDIAN);
        lvl.setBlockAt(x + 1, y, z, NETHER_PORTAL);
        lvl.setBlockAt(x + 2, y, z, NETHER_PORTAL);
        lvl.setBlockAt(x + 3, y, z, OBSIDIAN);

        y += 1;
        lvl.setBlockAt(x, y, z, OBSIDIAN);
        lvl.setBlockAt(x + 1, y, z, NETHER_PORTAL);
        lvl.setBlockAt(x + 2, y, z, NETHER_PORTAL);
        lvl.setBlockAt(x + 3, y, z, OBSIDIAN);

        y += 1;
        lvl.setBlockAt(x, y, z, OBSIDIAN);
        lvl.setBlockAt(x + 1, y, z, NETHER_PORTAL);
        lvl.setBlockAt(x + 2, y, z, NETHER_PORTAL);
        lvl.setBlockAt(x + 3, y, z, OBSIDIAN);

        y += 1;
        lvl.setBlockAt(x, y, z, OBSIDIAN);
        lvl.setBlockAt(x + 1, y, z, OBSIDIAN);
        lvl.setBlockAt(x + 2, y, z, OBSIDIAN);
        lvl.setBlockAt(x + 3, y, z, OBSIDIAN);

        sealPortalSite(lvl, spawned.getFloorX(), spawned.getFloorY(), spawned.getFloorZ());

        return spawned;
    }

    /**
     * Makes the ground a fresh frame stands on safe to arrive at.
     *
     * <p>Lays a solid obsidian platform beneath the cleared arrival box and replaces
     * surrounding liquids with solid rock while draining liquid inside the arrival box.
     */
    private static void sealPortalSite(Level level, int x, int y, int z) {
        for (int xx = -1; xx < 4; xx++) {
            for (int zz = -1; zz < 3; zz++) {
                if (!isSolidAt(level, x + xx, y, z + zz)) {
                    level.setBlockAt(x + xx, y, z + zz, OBSIDIAN);
                }
            }
        }

        int filler = level.getDimension() == Level.DIMENSION_NETHER ? NETHERRACK : STONE;
        for (int xx = -2; xx < 5; xx++) {
            for (int zz = -2; zz < 4; zz++) {
                for (int yy = 0; yy <= 5; yy++) {
                    int id = level.getBlockIdAt(x + xx, y + yy, z + zz);
                    if (!Block.isLava(id) && !Block.isWater(id)) {
                        continue;
                    }
                    boolean shell = xx == -2 || xx == 4 || zz == -2 || zz == 3 || yy == 0 || yy == 5;
                    level.setBlockAt(x + xx, y + yy, z + zz, shell ? filler : AIR);
                }
            }
        }
    }

    /**
     * Computes the portal floor Y for a frame requested at the given position.
     *
     * <p>The portal frame spans {@code [floorY, floorY + 4]}, so in the Nether the floor
     * is capped at {@code 122} (footing {@code <= 121}) to keep the top obsidian cap at
     * {@code <= 126} strictly beneath the bedrock roof at {@code Y = 127}.
     */
    private static int frameHeightFor(Level level, int x, int y, int z) {
        int minFloorY = level.getMinBlockY() + 1;
        int maxFloorY = level.getMaxBlockY() - 5;
        if (level.getDimension() == Level.DIMENSION_NETHER) {
            maxFloorY = Math.min(maxFloorY, 122);
        }
        if (maxFloorY <= minFloorY) {
            return y;
        }

        int maxFootingY = maxFloorY - 1;
        int minFootingY = level.getMinBlockY();
        int fallbackFloorY = Math.max(minFloorY, Math.min(maxFloorY, y));
        int startFooting = Math.max(minFootingY, Math.min(maxFootingY, y));

        for (int yy = startFooting; yy >= Math.max(minFootingY, startFooting - PORTAL_GROUND_SEARCH); yy--) {
            if (hasFooting(level, x, yy, z)) {
                return yy + 1;
            }
        }
        for (int yy = startFooting + 1; yy <= Math.min(maxFootingY, startFooting + PORTAL_GROUND_SEARCH); yy++) {
            if (hasFooting(level, x, yy, z)) {
                return yy + 1;
            }
        }
        return fallbackFloorY;
    }

    /**
     * Checks whether the portal columns have solid ground at {@code y} and four blocks
     * of non-solid, non-liquid headroom above it.
     */
    private static boolean hasFooting(Level level, int x, int y, int z) {
        if (!isSolidAt(level, x + 1, y, z + 1) && !isSolidAt(level, x + 2, y, z + 1)) {
            return false;
        }
        for (int yy = 1; yy <= 4; yy++) {
            if (isBlockedAt(level, x + 1, y + yy, z + 1) || isBlockedAt(level, x + 2, y + yy, z + 1)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isBlockedAt(Level level, int x, int y, int z) {
        int id = level.getBlockIdAt(x, y, z);
        if (id == AIR || id == NETHER_PORTAL) {
            return false;
        }
        return Block.isBlockSolidById(id) || Block.isLava(id) || Block.isWater(id);
    }

    private static boolean isSolidAt(Level level, int x, int y, int z) {
        int id = level.getBlockIdAt(x, y, z);
        if (id == AIR || id == NETHER_PORTAL) {
            return false;
        }
        return Block.isBlockSolidById(id);
    }

    @Override
    public BlockFace getBlockFace() {
        return BlockFace.fromHorizontalIndex(this.getDamage() & 0x7);
    }
}
