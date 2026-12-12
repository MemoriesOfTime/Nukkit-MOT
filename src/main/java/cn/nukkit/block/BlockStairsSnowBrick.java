package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 雪砖楼梯，meta 沿用 {@link BlockStairs} 的朝向/半层/corner 位；材质继承雪砖（硬度 0.5、抗爆 2.5，铲类）。
 * <p>
 * Snow brick stairs; meta keeps {@link BlockStairs}' direction/half/corner bits and the material
 * matches snow bricks (hardness 0.5, explosion resistance 2.5, shovel family).
 */
public class BlockStairsSnowBrick extends BlockStairs {

    public BlockStairsSnowBrick() {
        this(0);
    }

    public BlockStairsSnowBrick(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return SNOW_BRICK_STAIRS;
    }

    @Override
    public String getName() {
        return "Snow Brick Stairs";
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
