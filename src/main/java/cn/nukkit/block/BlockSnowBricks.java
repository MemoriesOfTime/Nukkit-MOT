package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 雪砖，无额外状态；官方未声明 friction，沿用 MOT 默认 0.6。
 * <p>
 * Snow bricks with no extra state; vanilla declares no friction, so MOT's default 0.6 applies.
 */
public class BlockSnowBricks extends BlockSolid {

    public BlockSnowBricks() {
    }

    @Override
    public int getId() {
        return SNOW_BRICKS;
    }

    @Override
    public String getName() {
        return "Snow Bricks";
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
        return ItemTool.TYPE_SHOVEL;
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
        return BlockColor.SNOW_BLOCK_COLOR;
    }
}
