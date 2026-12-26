package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 磨制方解石砖楼梯，meta 布局沿用 {@link BlockStairs}：方向 bit0-1、倒置 bit2、corner bit3-5。
 * <p>
 * Polished calcite brick stairs; meta layout follows {@link BlockStairs}: direction bits 0-1,
 * upside-down bit 2, corner bits 3-5.
 */
public class BlockStairsPolishedCalciteBrick extends BlockStairs {

    public BlockStairsPolishedCalciteBrick() {
        this(0);
    }

    public BlockStairsPolishedCalciteBrick(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return POLISHED_CALCITE_BRICK_STAIRS;
    }

    @Override
    public String getName() {
        return "Polished Calcite Brick Stairs";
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
