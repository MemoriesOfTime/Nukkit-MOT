package cn.nukkit.block;

import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 磨制方解石双台阶；调色板 data 0/1 表示合并前的上下半，物品一律归一为无半砖标志的单台阶。
 * <p>
 * Polished calcite double slab; palette data 0/1 records the merged half, so the item always
 * normalises to a single slab without a half bit.
 */
public class BlockDoubleSlabPolishedCalcite extends BlockSolidMeta {

    // 单/双台阶 ID 暂由 BlockSlabPolishedCalcite 持有，登记员同步到 BlockID 后改回常量引用。
    // The slab ids live in BlockSlabPolishedCalcite until the registrar mirrors them into BlockID.
    public BlockDoubleSlabPolishedCalcite() {
        this(0);
    }

    public BlockDoubleSlabPolishedCalcite(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return POLISHED_CALCITE_DOUBLE_SLAB;
    }

    @Override
    public String getName() {
        return "Double Polished Calcite Slab";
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
    public Item toItem() {
        return new ItemBlock(Block.get(POLISHED_CALCITE_SLAB), 0);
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
    public boolean canHarvestWithHand() {
        return false;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.WHITE_TERRACOTA_BLOCK_COLOR;
    }
}
