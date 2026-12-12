package cn.nukkit.block;

import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 磨制方解石砖双台阶，只承载 vertical_half 两态（data 0/1），掉落两份单台阶。
 * <p>
 * Polished calcite brick double slab; it only carries the two vertical_half states (data 0/1)
 * and drops two single slabs.
 */
public class BlockDoubleSlabPolishedCalciteBrick extends BlockSolidMeta {

    public BlockDoubleSlabPolishedCalciteBrick() {
        this(0);
    }

    public BlockDoubleSlabPolishedCalciteBrick(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return POLISHED_CALCITE_BRICK_DOUBLE_SLAB;
    }

    @Override
    public String getName() {
        return "Double Polished Calcite Brick Slab";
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
    public Item toItem() {
        return new ItemBlock(Block.get(POLISHED_CALCITE_BRICK_SLAB), 0);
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

    @Override
    public BlockColor getColor() {
        return BlockColor.WHITE_TERRACOTA_BLOCK_COLOR;
    }
}
