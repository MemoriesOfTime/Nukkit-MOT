package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 磨制方解石砖台阶，meta 高位沿用 {@link BlockSlab#SLAB_TOP_BIT} 区分上下半砖。
 * <p>
 * Polished calcite brick slab; the high meta bit follows {@link BlockSlab#SLAB_TOP_BIT} for the half.
 */
public class BlockSlabPolishedCalciteBrick extends BlockSlab {

    public BlockSlabPolishedCalciteBrick() {
        this(0);
    }

    public BlockSlabPolishedCalciteBrick(int meta) {
        super(meta, POLISHED_CALCITE_BRICK_DOUBLE_SLAB);
    }

    @Override
    public int getId() {
        return POLISHED_CALCITE_BRICK_SLAB;
    }

    @Override
    public String getSlabName() {
        return "Polished Calcite Brick";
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
