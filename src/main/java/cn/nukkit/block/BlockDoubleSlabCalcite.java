package cn.nukkit.block;

import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 方解石双台阶；调色板 data 0/1 表示 vertical_half，MOT 合并只写 0，破坏时掉落两个单台阶。
 * <p>
 * Calcite double slab; palette data 0/1 records vertical_half, slab merging always writes 0,
 * and breaking it drops two single slabs.
 */
public class BlockDoubleSlabCalcite extends BlockSolidMeta {

    public BlockDoubleSlabCalcite() {
        this(0);
    }

    public BlockDoubleSlabCalcite(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return CALCITE_DOUBLE_SLAB;
    }

    @Override
    public String getName() {
        return "Double Calcite Slab";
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

    @Override
    public Item toItem() {
        return new ItemBlock(Block.get(CALCITE_SLAB), 0);
    }

    @Override
    public Item[] getDrops(Item item) {
        if (item.isPickaxe() && item.getTier() >= ItemTool.TIER_WOODEN) {
            Item slab = toItem();
            slab.setCount(2);
            return new Item[]{slab};
        }
        return Item.EMPTY_ARRAY;
    }
}
