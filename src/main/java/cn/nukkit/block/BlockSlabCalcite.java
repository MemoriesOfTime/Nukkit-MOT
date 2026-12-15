package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 方解石台阶；与双台阶通过 {@code CALCITE_DOUBLE_SLAB} 合并。
 * <p>
 * Calcite slab; merges into {@code CALCITE_DOUBLE_SLAB} when stacked.
 */
public class BlockSlabCalcite extends BlockSlab {

    public BlockSlabCalcite() {
        this(0);
    }

    public BlockSlabCalcite(int meta) {
        super(meta, CALCITE_DOUBLE_SLAB);
    }

    @Override
    public int getId() {
        return CALCITE_SLAB;
    }

    @Override
    public String getSlabName() {
        return "Calcite";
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
