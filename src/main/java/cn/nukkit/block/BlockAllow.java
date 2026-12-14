package cn.nukkit.block;

/**
 * 允许方块：只有管理员能放置或破坏；与拒绝方块同列时，位置更高的标记生效。
 * <p>
 * Allow block: only operators may place or destroy it; when it shares a column with deny
 * blocks, the higher marker wins.
 */
public class BlockAllow extends BlockSolid {

    public BlockAllow() {
    }

    @Override
    public int getId() {
        return ALLOW;
    }

    public String getIdentifier() {
        return "minecraft:allow";
    }

    @Override
    public String getName() {
        return "Allow";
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
