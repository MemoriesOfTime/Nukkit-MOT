package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 凿制浮冰，无额外状态，物性与浮冰砖一致。
 * <p>
 * Chiseled packed ice with no extra state and packed ice brick stats.
 */
public class BlockChiseledPackedIce extends BlockSolid {

    @Override
    public int getId() {
        return CHISELED_PACKED_ICE;
    }

    @Override
    public String getName() {
        return "Chiseled Packed Ice";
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
