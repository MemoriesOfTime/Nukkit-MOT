package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 磨制方解石楼梯；40 个状态由 BlockStairs 的 weirdo_direction/upside_down/corner 位布局承载。
 * <p>
 * Polished calcite stairs; BlockStairs already carries all 40 states through the
 * weirdo_direction/upside_down/corner bit layout.
 */
public class BlockStairsPolishedCalcite extends BlockStairs {

    public BlockStairsPolishedCalcite() {
        this(0);
    }

    public BlockStairsPolishedCalcite(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return POLISHED_CALCITE_STAIRS;
    }

    @Override
    public String getName() {
        return "Polished Calcite Stairs";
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
