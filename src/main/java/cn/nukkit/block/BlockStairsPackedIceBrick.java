package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 浮冰砖楼梯；朝向、倒置与 corner 的 meta 位布局由 {@link BlockStairs} 固定。
 * <p>
 * Packed ice brick stairs; {@link BlockStairs} fixes the meta layout of facing, upside-down and corner.
 */
public class BlockStairsPackedIceBrick extends BlockStairs {

    public BlockStairsPackedIceBrick() {
        this(0);
    }

    public BlockStairsPackedIceBrick(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return PACKED_ICE_BRICK_STAIRS;
    }

    @Override
    public String getName() {
        return "Packed Ice Brick Stairs";
    }

    @Override
    public double getHardness() {
        return 0.5;
    }

    @Override
    public double getResistance() {
        return 2.5;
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
        return BlockColor.ICE_BLOCK_COLOR;
    }
}
