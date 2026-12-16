package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 磨制方解石，无额外状态。
 * <p>
 * Polished calcite with no extra state.
 */
public class BlockPolishedCalcite extends BlockSolid {

    public BlockPolishedCalcite() {
    }

    @Override
    public int getId() {
        return POLISHED_CALCITE;
    }

    @Override
    public String getName() {
        return "Polished Calcite";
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
