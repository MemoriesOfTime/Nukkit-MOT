package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 灵魂页岩的凿制变体：无状态装饰方块，无合成配方，只在远古城市战利品中出现。
 * <p>
 * Chiseled soulshale: a stateless decorative block with no recipe, found only in ancient city loot.
 */
public class BlockChiseledSoulshale extends BlockSolid {

    public BlockChiseledSoulshale() {
    }

    @Override
    public int getId() {
        return CHISELED_SOULSHALE;
    }

    @Override
    public String getName() {
        return "Chiseled Soulshale";
    }

    @Override
    public double getHardness() {
        return 2;
    }

    @Override
    public double getResistance() {
        return 30;
    }

    // 原版允许徒手破坏并掉落自身，镐只用于加速，因此不设 getToolTier。
    // Vanilla allows hand mining with drops; the pickaxe only speeds it up, so no tool tier is set.
    @Override
    public int getToolType() {
        return ItemTool.TYPE_PICKAXE;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.WARPED_STEM_BLOCK_COLOR;
    }
}
