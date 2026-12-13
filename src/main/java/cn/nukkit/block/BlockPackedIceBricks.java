package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 浮冰砖，无额外状态；官方未声明 friction，沿用 MOT 默认 0.6。
 * <p>
 * Packed ice bricks with no extra state; vanilla declares no friction, so MOT's default 0.6 applies.
 */
public class BlockPackedIceBricks extends BlockSolid {

    @Override
    public int getId() {
        return PACKED_ICE_BRICKS;
    }

    @Override
    public String getName() {
        return "Packed Ice Bricks";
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
