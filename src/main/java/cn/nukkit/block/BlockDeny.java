package cn.nukkit.block;

/**
 * 拒绝方块：结构生成用的标记方块，任何工具都能破坏并掉落自身。
 * <p>
 * Deny block, a structure-generation marker; any tool breaks it and it drops itself.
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
