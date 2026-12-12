package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 磨制方解石砖，方解石砖系列的实心基块，无额外方块状态。
 * <p>
 * Polished calcite bricks, the solid base block of the calcite brick family with no extra state.
 */
public class BlockPolishedCalciteBricks extends BlockSolid {

    public BlockPolishedCalciteBricks() {
    }

    @Override
    public int getId() {
        return POLISHED_CALCITE_BRICKS;
    }

    @Override
    public String getName() {
        return "Polished Calcite Bricks";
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
