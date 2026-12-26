package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 雪砖墙，使用独立 ID 墙的 9 位连接布局（四向 none/short/tall + post），对应官方 162 个状态。
 * <p>
 * Snow brick wall; uses the independent-ID wall layout (four none/short/tall connections plus
 * post, 9 meta bits) which covers the 162 vanilla states.
 */
public class BlockWallSnowBrick extends BlockWallIndependentID {

    public BlockWallSnowBrick() {
        this(0);
    }

    public BlockWallSnowBrick(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return SNOW_BRICK_WALL;
    }

    @Override
    public String getName() {
        return "Snow Brick Wall";
    }

    @Override
    public String getIdentifier() {
        return "minecraft:snow_brick_wall";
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
