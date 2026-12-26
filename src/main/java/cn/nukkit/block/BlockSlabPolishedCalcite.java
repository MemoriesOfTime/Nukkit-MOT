package cn.nukkit.block;

import cn.nukkit.item.Item;
import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 磨制方解石台阶；两个状态对应调色板 data 0（下半）与 8（上半）。
 * <p>
 * Polished calcite slab; its two states map to palette data 0 (bottom) and 8 (top).
 */
public class BlockSlabPolishedCalcite extends BlockSlab {

    public BlockSlabPolishedCalcite() {
        this(0);
    }

    public BlockSlabPolishedCalcite(int meta) {
        super(meta, POLISHED_CALCITE_DOUBLE_SLAB);
    }

    @Override
    public int getId() {
        return POLISHED_CALCITE_SLAB;
    }

    @Override
    public String getSlabName() {
        return "Polished Calcite";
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
    public double getHardness() {
        return 0.75;
    }

    @Override
    public double getResistance() {
        return 3.75;
    }

    @Override
    public Item[] getDrops(Item item) {
        if (item.isPickaxe() && item.getTier() >= ItemTool.TIER_WOODEN) {
            return new Item[]{toItem()};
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
