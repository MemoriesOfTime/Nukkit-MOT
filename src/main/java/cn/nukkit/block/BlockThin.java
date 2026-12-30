package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.item.Item;
import cn.nukkit.level.Level;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.utils.LevelException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Created on 2015/12/6 by xtypr.
 * Package cn.nukkit.block in project Nukkit .
 */
public abstract class BlockThin extends BlockTransparentMeta {

    /**
     * v2193 起玻璃板/铁栏的连接由 connection_* 方块状态驱动（客户端不再自动计算），
     * 连接位编码进 meta 高 4 位，低 4 位保留给染色等 legacy 数据。
     * <p>
     * Since v2193 pane/bars connections are driven by connection_* block states (the client no longer
     * derives them locally); they are encoded into the upper 4 meta bits, leaving the lower 4 for legacy data.
     */
    public static final int FLAG_CONNECTION_NORTH = 0x10;
    public static final int FLAG_CONNECTION_EAST = 0x20;
    public static final int FLAG_CONNECTION_SOUTH = 0x40;
    public static final int FLAG_CONNECTION_WEST = 0x80;
    public static final int CONNECTION_FLAGS = FLAG_CONNECTION_NORTH | FLAG_CONNECTION_EAST
            | FLAG_CONNECTION_SOUTH | FLAG_CONNECTION_WEST;

    protected BlockThin() {
    }

    protected BlockThin(int meta) {
        super(meta);
    }

    @Override
    public boolean isSolid() {
        return false;
    }

    public boolean isConnectedTo(BlockFace face) {
        return switch (face) {
            case NORTH -> (this.getDamage() & FLAG_CONNECTION_NORTH) != 0;
            case EAST -> (this.getDamage() & FLAG_CONNECTION_EAST) != 0;
            case SOUTH -> (this.getDamage() & FLAG_CONNECTION_SOUTH) != 0;
            case WEST -> (this.getDamage() & FLAG_CONNECTION_WEST) != 0;
            default -> false;
        };
    }

    /**
     * 按邻居重算四个连接位并写回 meta / Recomputes the four connection bits from neighbours into meta.
     *
     * @return meta 是否发生变化 / whether the meta changed
     */
    public boolean updateConnections() {
        int meta = this.getDamage() & ~CONNECTION_FLAGS;
        if (this.canConnect(this.north())) {
            meta |= FLAG_CONNECTION_NORTH;
        }
        if (this.canConnect(this.east())) {
            meta |= FLAG_CONNECTION_EAST;
        }
        if (this.canConnect(this.south())) {
            meta |= FLAG_CONNECTION_SOUTH;
        }
        if (this.canConnect(this.west())) {
            meta |= FLAG_CONNECTION_WEST;
        }
        if (meta == this.getDamage()) {
            return false;
        }
        this.setDamage(meta);
        return true;
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face, double fx, double fy, double fz, @Nullable Player player) {
        this.updateConnections();
        return super.place(item, block, target, face, fx, fy, fz, player);
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_NORMAL) {
            if (this.updateConnections()) {
                this.getLevel().setBlock(this, this, true);
            }
            return type;
        }
        return 0;
    }

    @Override
    public Item toItem() {
        Item item = super.toItem();
        item.setDamage(this.getDamage() & ~CONNECTION_FLAGS);
        return item;
    }

    private AxisAlignedBB[] collisionParts() {
        AxisAlignedBB bounds = this.getBoundingBox();
        if (bounds == null) {
            return new AxisAlignedBB[0];
        }
        // 连接后各臂止于中心，不再额外伸出半根立柱。
        // Connected panes end at the centre without an extra half-post on their free side.
        double minX = bounds.getMinX() == x ? x : x + 0.5;
        double maxX = bounds.getMaxX() == x + 1 ? x + 1 : x + 0.5;
        double minZ = bounds.getMinZ() == z ? z : z + 0.5;
        double maxZ = bounds.getMaxZ() == z + 1 ? z + 1 : z + 0.5;
        if (minX == maxX && minZ == maxZ) return new AxisAlignedBB[]{bounds};
        AxisAlignedBB[] arms = new AxisAlignedBB[minX < maxX && minZ < maxZ ? 2 : 1];
        if (minX < maxX) {
            arms[0] = new SimpleAxisAlignedBB(minX, y, z + 0.4375, maxX, y + 1, z + 0.5625);
        }
        if (minZ < maxZ) {
            arms[arms.length - 1] = new SimpleAxisAlignedBB(x + 0.4375, y, minZ, x + 0.5625, y + 1, maxZ);
        }
        return arms;
    }

    @Override
    public boolean collidesWithBB(AxisAlignedBB bb) {
        return CrossCollisionShape.collides(this.collisionParts(), bb);
    }

    @Override
    public boolean collidesWithBB(AxisAlignedBB bb, boolean collisionBB) {
        return collisionBB ? CrossCollisionShape.collides(this.collisionParts(), bb) : super.collidesWithBB(bb, false);
    }

    @Override
    public void addCollisionBoxesToList(AxisAlignedBB bb, List<AxisAlignedBB> collidingBoxes) {
        CrossCollisionShape.addColliding(this.collisionParts(), bb, collidingBoxes);
    }

    private boolean connectsForCollision(BlockFace face) {
        if (collisionView != null && collisionView.usesConnectionStates()) return isConnectedTo(face);
        return canConnect(collisionSide(face));
    }

    @Override
    protected AxisAlignedBB recalculateBoundingBox() {
        double f = 0.4375;
        double f1 = 0.5625;
        double f2 = 0.4375;
        double f3 = 0.5625;
        try {
            boolean flag = connectsForCollision(BlockFace.NORTH);
            boolean flag1 = connectsForCollision(BlockFace.SOUTH);
            boolean flag2 = connectsForCollision(BlockFace.WEST);
            boolean flag3 = connectsForCollision(BlockFace.EAST);
            if (flag2 && flag3) {
                f = 0;
                f1 = 1;
            } else if (flag2) {
                f = 0;
            } else if (flag3) {
                f1 = 1;
            }
            if (flag && flag1) {
                f2 = 0;
                f3 = 1;
            } else if (flag) {
                f2 = 0;
            } else if (flag1) {
                f3 = 1;
            }
        } catch (LevelException ignore) {}
        return new SimpleAxisAlignedBB(
                this.x + f,
                this.y,
                this.z + f2,
                this.x + f1,
                this.y + 1,
                this.z + f3
        );
    }

    /**
     * 邻居朝向本方块的一面是否与玻璃板/铁栏相连。
     * <p>
     * Whether the neighbour's face towards this pane/bar connects.
     *
     * @param block        相邻方块 / the neighbouring block
     * @param neighborFace 邻居朝向本方块的那一面 / the neighbour's face touching this block
     */
    public boolean canConnect(Block block, BlockFace neighborFace) {
        return block instanceof BlockThin
                || block instanceof BlockWall
                || ConnectionSupport.providesFullSupport(block, neighborFace);
    }

    /**
     * 旧布尔入口：内部重算仍经此虚调用，保留既有插件覆写；默认按坐标推断邻居朝向本方块的面。
     * <p>
     * Legacy boolean entry: internal recomputation dispatches through it so existing plugin
     * overrides keep working; by default it infers the neighbour's face towards this block.
     */
    public boolean canConnect(Block block) {
        BlockFace neighborFace = ConnectionSupport.faceFromNeighbor(this, block);
        if (neighborFace != null) {
            return this.canConnect(block, neighborFace);
        }
        for (BlockFace side : BlockFace.Plane.HORIZONTAL) {
            if (this.canConnect(block, side)) {
                return true;
            }
        }
        return false;
    }
}
