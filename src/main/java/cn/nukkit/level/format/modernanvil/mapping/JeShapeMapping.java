package cn.nukkit.level.format.modernanvil.mapping;

import cn.nukkit.block.Block;
import cn.nukkit.math.BlockFace;
import it.unimi.dsi.fastutil.ints.Int2ByteOpenHashMap;

/**
 * 为显式提供邻居的区段导出计算形状。常规区块保存保留方块自身的连接和转角状态。
 * <p>
 * Computes shapes for section exports with an explicit neighbourhood. Normal chunk saves keep stored shapes.
 */
public final class JeShapeMapping {

    private JeShapeMapping() {
    }

    /** Horizontal Java Edition directions and the block face of a neighbour that touches us. */
    private enum Dir {
        NORTH("north", 0, -1, BlockFace.SOUTH),
        EAST("east", 1, 0, BlockFace.WEST),
        SOUTH("south", 0, 1, BlockFace.NORTH),
        WEST("west", -1, 0, BlockFace.EAST);

        final String property;
        final int dx;
        final int dz;
        /** Face of the neighbour in this direction that points back at us. */
        final BlockFace facingBack;

        Dir(String property, int dx, int dz, BlockFace facingBack) {
            this.property = property;
            this.dx = dx;
            this.dz = dz;
            this.facingBack = facingBack;
        }

        static Dir byName(String name) {
            for (Dir dir : values()) {
                if (dir.property.equals(name)) {
                    return dir;
                }
            }
            return null;
        }

        Dir opposite() {
            return switch (this) {
                case NORTH -> SOUTH;
                case SOUTH -> NORTH;
                case EAST -> WEST;
                case WEST -> EAST;
            };
        }

        /** Vanilla {@code Direction#getCounterClockWise} for horizontal directions. */
        Dir counterClockwise() {
            return switch (this) {
                case NORTH -> WEST;
                case WEST -> SOUTH;
                case SOUTH -> EAST;
                case EAST -> NORTH;
            };
        }

        boolean isPerpendicularTo(Dir other) {
            return (this == NORTH || this == SOUTH) != (other == NORTH || other == SOUTH);
        }
    }

    /**
     * Whether a state needs neighbour lookups at all, so that a section full of stone pays nothing.
     * <p>
     * 判断状态是否需要看邻居，避免整段石头也去查邻居。
     */
    public static boolean needsNeighbors(JeBlockState state) {
        String name = state.getName();
        return isStairs(name) || isFence(name) || isFenceGate(name) || isPane(name);
    }

    /**
     * 邻居不可读时保留对应的形状属性。
     * <p>
     * Keeps the stored shape where a required neighbour is unavailable.
     */
    public static JeBlockState apply(JeBlockState state, int x, int y, int z,
                              JeBlockMapper mapper, BlockNeighborhood neighborhood) {
        if (neighborhood == BlockNeighborhood.NONE) {
            return state;
        }
        String name = state.getName();
        if (isStairs(name)) {
            return withStairsShape(state, x, y, z, mapper, neighborhood);
        }
        if (isFence(name)) {
            return withFenceConnections(state, x, y, z, mapper, neighborhood);
        }
        if (isPane(name)) {
            return withPaneConnections(state, x, y, z, mapper, neighborhood);
        }
        if (isFenceGate(name)) {
            return withFenceGateInWall(state, x, y, z, mapper, neighborhood);
        }
        return state;
    }

    // ------------------------------------------------------------------
    // family checks
    // ------------------------------------------------------------------

    private static boolean isStairs(String name) {
        return name.endsWith("_stairs");
    }

    private static boolean isStairs(JeBlockState state) {
        return state != null && isStairs(state.getName());
    }

    private static boolean isFence(String name) {
        return name.endsWith("_fence");
    }

    private static boolean isFenceGate(String name) {
        return name.endsWith("_fence_gate");
    }

    private static boolean isPane(String name) {
        return name.endsWith("_pane") || name.endsWith("_bars");
    }

    static boolean isWall(String name) {
        return name.endsWith("_wall") && !name.endsWith("_wall_sign")
                && !name.endsWith("_wall_banner") && !name.endsWith("_wall_hanging_sign")
                && !name.endsWith("_wall_fan") && !name.endsWith("_wall_torch")
                && !name.endsWith("_wall_skull") && !name.endsWith("_wall_head");
    }

    // ------------------------------------------------------------------
    // stairs
    // ------------------------------------------------------------------

    /**
     * Vanilla {@code StairBlock#getStairsShape}: a stair looks at the stair it faces and the stair
     * behind it to decide between straight / inner and outer left / right.
     * <p>
     * 楼梯与它面对的、以及它背对的两格楼梯的关系，决定 straight / inner_left|right / outer_left|right。
     */
    private static JeBlockState withStairsShape(JeBlockState state, int x, int y, int z,
                                                JeBlockMapper mapper, BlockNeighborhood neighborhood) {
        Dir facing = Dir.byName(state.getProperty("facing"));
        if (facing == null) {
            return state;
        }
        String half = state.getProperty("half");
        String stored = state.getProperty("shape");

        int frontId = neighborhood.fullIdAt(x + facing.dx, y, z + facing.dz);
        int backId = neighborhood.fullIdAt(x - facing.dx, y, z - facing.dz);
        if ((frontId < 0 || backId < 0) && stored != null) {
            // A neighbour in another, unloaded chunk: keep what Bedrock stored.
            return state;
        }

        JeBlockState front = stateAt(neighborhood, mapper, x + facing.dx, y, z + facing.dz);
        if (isStairs(front) && sameHalf(half, front)) {
            Dir frontFacing = Dir.byName(front.getProperty("facing"));
            if (frontFacing != null && frontFacing.isPerpendicularTo(facing)
                    && canTakeShape(neighborhood, mapper, x, y, z, frontFacing.opposite())) {
                String shape = frontFacing == facing.counterClockwise() ? "outer_left" : "outer_right";
                return state.with("shape", shape);
            }
        }

        JeBlockState back = stateAt(neighborhood, mapper, x - facing.dx, y, z - facing.dz);
        if (isStairs(back) && sameHalf(half, back)) {
            Dir backFacing = Dir.byName(back.getProperty("facing"));
            if (backFacing != null && backFacing.isPerpendicularTo(facing)
                    && canTakeShape(neighborhood, mapper, x, y, z, backFacing)) {
                String shape = backFacing == facing.counterClockwise() ? "inner_left" : "inner_right";
                return state.with("shape", shape);
            }
        }
        return state.with("shape", "straight");
    }

    private static boolean sameHalf(String half, JeBlockState other) {
        return half != null && half.equals(other.getProperty("half"));
    }

    /**
     * Vanilla {@code StairBlock#canTakeShape}: the neighbour in that direction must not be a stair
     * facing the same way, otherwise both halves already form an inner corner elsewhere.
     */
    private static boolean canTakeShape(BlockNeighborhood neighborhood, JeBlockMapper mapper,
                                        int x, int y, int z, Dir dir) {
        JeBlockState neighbor = stateAt(neighborhood, mapper, x + dir.dx, y, z + dir.dz);
        return !isStairs(neighbor) || !dir.property.equals(neighbor.getProperty("facing"));
    }

    // ------------------------------------------------------------------
    // fences / panes
    // ------------------------------------------------------------------

    /**
     * Vanilla {@code FenceBlock#connectsTo}: fences join other fences, fence gates that run along the
     * same axis, and blocks with a full side face.
     * <p>
     * 栅栏连接其它栅栏、同轴向的栅栏门，以及侧面完整的方块。
     */
    private static JeBlockState withFenceConnections(JeBlockState state, int x, int y, int z,
                                                     JeBlockMapper mapper, BlockNeighborhood neighborhood) {
        for (Dir dir : Dir.values()) {
            int neighborId = neighborhood.fullIdAt(x + dir.dx, y, z + dir.dz);
            if (neighborId < 0 && state.getProperty(dir.property) != null) {
                continue; // unreadable neighbour: keep the stored connection
            }
            JeBlockState neighbor = stateAt(neighborhood, mapper, x + dir.dx, y, z + dir.dz);
            boolean connect;
            if (neighbor == null) {
                connect = false;
            } else if (isFence(neighbor.getName())) {
                connect = true;
            } else if (isFenceGate(neighbor.getName())) {
                // Vanilla connects a gate to fences running along its closed plane, i.e. the fence
                // direction is perpendicular to the gate's facing.
                Dir gateFacing = Dir.byName(neighbor.getProperty("facing"));
                connect = gateFacing != null && gateFacing.isPerpendicularTo(dir);
            } else {
                connect = hasFullFace(neighborhood, x + dir.dx, y, z + dir.dz, dir.facingBack);
            }
            state = state.with(dir.property, connect ? "true" : "false");
        }
        return state;
    }

    /**
     * Vanilla {@code IronBarsBlock#attachsTo}: panes and iron bars join other panes and bars, and
     * blocks with a full side face — but not fence gates.
     */
    private static JeBlockState withPaneConnections(JeBlockState state, int x, int y, int z,
                                                    JeBlockMapper mapper, BlockNeighborhood neighborhood) {
        for (Dir dir : Dir.values()) {
            int neighborId = neighborhood.fullIdAt(x + dir.dx, y, z + dir.dz);
            if (neighborId < 0 && state.getProperty(dir.property) != null) {
                continue;
            }
            JeBlockState neighbor = stateAt(neighborhood, mapper, x + dir.dx, y, z + dir.dz);
            // Iron bars/pane attachsTo: same family, a wall, or a solid face. Fence gates are not
            // part of it, unlike fences.
            boolean connect = neighbor != null && (isPane(neighbor.getName()) || isWall(neighbor.getName()))
                    || hasFullFace(neighborhood, x + dir.dx, y, z + dir.dz, dir.facingBack);
            state = state.with(dir.property, connect ? "true" : "false");
        }
        return state;
    }

    /**
     * Vanilla {@code FenceGateBlock#updateShape}: the gate sits a little lower when a wall touches
     * either side of it.
     * <p>
     * 栅栏门两侧有墙时 {@code in_wall=true}。
     */
    private static JeBlockState withFenceGateInWall(JeBlockState state, int x, int y, int z,
                                                    JeBlockMapper mapper, BlockNeighborhood neighborhood) {
        Dir facing = Dir.byName(state.getProperty("facing"));
        if (facing == null) {
            return state;
        }
        boolean inWall = false;
        boolean unknown = false;
        for (Dir side : new Dir[]{facing.counterClockwise(), facing.counterClockwise().opposite()}) {
            int neighborId = neighborhood.fullIdAt(x + side.dx, y, z + side.dz);
            if (neighborId < 0) {
                unknown = true;
                continue;
            }
            JeBlockState neighbor = stateAt(neighborhood, mapper, x + side.dx, y, z + side.dz);
            if (neighbor != null && isWall(neighbor.getName())) {
                inWall = true;
                break;
            }
        }
        if (unknown && !inWall && state.getProperty("in_wall") != null) {
            return state;
        }
        return state.with("in_wall", inWall ? "true" : "false");
    }

    // ------------------------------------------------------------------
    // neighbours
    // ------------------------------------------------------------------

    private static JeBlockState stateAt(BlockNeighborhood neighborhood, JeBlockMapper mapper,
                                        int x, int y, int z) {
        int fullId = neighborhood.fullIdAt(x, y, z);
        if (fullId <= 0) {
            // 0 is air, -1 is "unknown"; neither can carry a connection.
            return null;
        }
        return mapper.toJava(fullId);
    }

    /** Whether the neighbour at that cell has a full side face pointing back at us. */
    private static boolean hasFullFace(BlockNeighborhood neighborhood,
                                       int x, int y, int z, BlockFace face) {
        int fullId = neighborhood.fullIdAt(x, y, z);
        return fullId > 0 && fullFaceMask(fullId).isFullFace(face);
    }

    /** Cached per block id/meta: which of the six faces are full, so each block is inspected once. */
    private static final Int2ByteOpenHashMap FULL_FACES = new Int2ByteOpenHashMap();

    static {
        FULL_FACES.defaultReturnValue((byte) -1);
    }

    private record FaceMask(int mask) {
        boolean isFullFace(BlockFace face) {
            return (this.mask & (1 << face.ordinal())) != 0;
        }
    }

    private static FaceMask fullFaceMask(int fullId) {
        synchronized (FULL_FACES) {
            byte cached = FULL_FACES.get(fullId);
            if (cached >= 0) {
                return new FaceMask(cached);
            }
        }
        int mask = computeFullFaces(fullId);
        synchronized (FULL_FACES) {
            FULL_FACES.put(fullId, (byte) mask);
        }
        return new FaceMask(mask);
    }

    private static final BlockFace[] FACES = {
            BlockFace.DOWN, BlockFace.UP, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.WEST, BlockFace.EAST
    };

    private static int computeFullFaces(int fullId) {
        Block block;
        try {
            block = Block.get(fullId >> Block.DATA_BITS, fullId & Block.DATA_MASK);
        } catch (Throwable e) {
            return 0;
        }
        if (block == null || block.getId() == 0) {
            return 0;
        }
        // Position-independent: a block at the origin still reports the same face coverage.
        int mask = 0;
        for (BlockFace face : FACES) {
            try {
                if (block.isSideFull(face)) {
                    mask |= 1 << face.ordinal();
                }
            } catch (Throwable ignored) {
                // Custom or malformed block: no connection.
            }
        }
        return mask;
    }
}
