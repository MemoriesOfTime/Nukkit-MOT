package cn.nukkit.block;

import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 浮冰砖双台阶；meta 只有 0/1（vertical_half），破坏时掉落两个浮冰砖台阶。
 * <p>
 * Packed ice brick double slab; meta is only 0/1 (vertical_half) and it drops two packed ice
 * brick slabs when broken.
 */
public class BlockDoubleSlabPackedIceBrick extends BlockSolidMeta {

    public BlockDoubleSlabPackedIceBrick() {
        this(0);
    }

    public BlockDoubleSlabPackedIceBrick(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return PACKED_ICE_BRICK_DOUBLE_SLAB;
    }

    @Override
    public String getName() {
        return "Packed Ice Brick Double Slab";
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

    /**
     * 双台阶的两个 vertical_half 变体都还原成同一种台阶物品，故 meta 固定为 0。
     * <p>
     * Both vertical_half variants collapse into the same slab item, so the item meta is always 0.
     */
    @Override
    public Item toItem() {
        return new ItemBlock(Block.get(PACKED_ICE_BRICK_SLAB), 0);
    }

    @Override
    public Item[] getDrops(Item item) {
        if (item.isPickaxe() && item.getTier() >= ItemTool.TIER_WOODEN) {
            Item slab = this.toItem();
            slab.setCount(2);
            return new Item[]{slab};
        }
        return Item.EMPTY_ARRAY;
    }
}
