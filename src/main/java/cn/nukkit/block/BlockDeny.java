package cn.nukkit.block;

/**
 * 拒绝方块：只有管理员能放置或破坏；非管理员无法改动其上方区域的方块。
 * <p>
 * Deny block: only operators may place or destroy it, and non-operators cannot change
 * blocks in the area above it.
 */
public class BlockDeny extends BlockSolid {

    public BlockDeny() {
    }

    @Override
    public int getId() {
        return DENY;
    }

    public String getIdentifier() {
        return "minecraft:deny";
    }

    @Override
    public String getName() {
        return "Deny";
    }

    @Override
    public double getHardness() {
        return 0.2;
    }

    @Override
    public double getResistance() {
        return 3600;
    }

    // BE 的方块定义没有 movable 组件，活塞不得推拉。
    // BE's block definition has no movable component.
    @Override
    public boolean canBePushed() {
        return false;
    }

    @Override
    public boolean canBePulled() {
        return false;
    }
}
