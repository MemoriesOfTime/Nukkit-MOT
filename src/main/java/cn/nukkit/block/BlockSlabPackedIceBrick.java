package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 浮冰砖台阶；上半砖由 {@link BlockSlab} 的 bit3 表示，上下两半堆叠时合并为浮冰砖双台阶。
 * <p>
 * Packed ice brick slab; {@link BlockSlab} keeps the half in bit 3 and stacking both halves
 * merges into the packed ice brick double slab.
 */
public class BlockSlabPackedIceBrick extends BlockSlab {

    public BlockSlabPackedIceBrick() {
        this(0);
    }

    public BlockSlabPackedIceBrick(int meta) {
        super(meta, PACKED_ICE_BRICK_DOUBLE_SLAB);
    }

    @Override
    public int getId() {
        return PACKED_ICE_BRICK_SLAB;
    }

    @Override
    public String getSlabName() {
        return "Packed Ice Brick";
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
