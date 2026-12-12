package cn.nukkit.block;

/**
 * 允许方块：结构生成用的标记方块，任何工具都能破坏并掉落自身。
 * <p>
 * Allow block, a structure-generation marker; any tool breaks it and it drops itself.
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
