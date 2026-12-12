package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 方解石楼梯；meta 位布局由 {@link BlockStairs} 固定（朝向、倒置、corner）。
 * <p>
 * Calcite stairs; {@link BlockStairs} fixes the meta layout (direction, upside down, corner).
 */
public class BlockStairsCalcite extends BlockStairs {

    public BlockStairsCalcite() {
        this(0);
    }

    public BlockStairsCalcite(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return CALCITE_STAIRS;
    }

    @Override
    public String getName() {
        return "Calcite Stairs";
    }

    @Override
    public double getHardness() {
        return 0.75;
    }

    @Override
    public double getResistance() {
        return 3.75;
    }

    @Override
    public int getToolType() {
        return ItemTool.TYPE_PICKAXE;
    }

    @Override
    public int getToolTier() {
        return ItemTool.TIER_WOODEN;
    }

    @Override
    public boolean canHarvestWithHand() {
        return false;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.WHITE_TERRACOTA_BLOCK_COLOR;
    }
}
