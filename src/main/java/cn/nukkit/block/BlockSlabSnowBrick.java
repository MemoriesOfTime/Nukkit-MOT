package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 雪砖台阶，meta 沿用 {@link BlockSlab} 的 bit3 顶/底标记；材质继承雪砖（硬度 0.5、抗爆 2.5，铲类）。
 * <p>
 * Snow brick slab; meta keeps {@link BlockSlab}'s bit3 top flag and the material matches
 * snow bricks (hardness 0.5, explosion resistance 2.5, shovel family).
 */
public class BlockSlabSnowBrick extends BlockSlab {

    public BlockSlabSnowBrick() {
        this(0);
    }

    public BlockSlabSnowBrick(int meta) {
        super(meta, SNOW_BRICK_DOUBLE_SLAB);
    }

    @Override
    public int getId() {
        return SNOW_BRICK_SLAB;
    }

    @Override
    public String getName() {
        return "Snow Brick Slab";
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
