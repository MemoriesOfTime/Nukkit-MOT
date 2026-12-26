package cn.nukkit.block;

import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 雪砖双台阶，meta 0/1 对应官方 bottom/top；破坏时按原版返还两块雪砖台阶。
 * <p>
 * Snow brick double slab; meta 0/1 maps to the vanilla bottom/top states and breaking it returns
 * the two slabs it was crafted from.
 */
public class BlockDoubleSlabSnowBrick extends BlockSolidMeta {

    public BlockDoubleSlabSnowBrick() {
        this(0);
    }

    public BlockDoubleSlabSnowBrick(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return SNOW_BRICK_DOUBLE_SLAB;
    }

    @Override
    public String getName() {
        return "Snow Brick Double Slab";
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
    public Item toItem() {
        return new ItemBlock(Block.get(SNOW_BRICK_SLAB), 0);
    }

    @Override
    public Item[] getDrops(Item item) {
        if (item.isShovel() && item.getTier() >= ItemTool.TIER_WOODEN) {
            Item slab = this.toItem();
            slab.setCount(2);
            return new Item[]{slab};
        }
        return Item.EMPTY_ARRAY;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.SNOW_BLOCK_COLOR;
    }
}
