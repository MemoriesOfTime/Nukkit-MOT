package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 方解石墙；宽连接的 9 位 meta 由 {@link BlockWallIndependentID} 的方块属性决定。
 * <p>
 * Calcite wall; {@link BlockWallIndependentID} owns the 9-bit connection meta.
 */
public class BlockWallCalcite extends BlockWallIndependentID {

    public BlockWallCalcite() {
        this(0);
    }

    public BlockWallCalcite(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return CALCITE_WALL;
    }

    @Override
    public String getName() {
        return "Calcite Wall";
    }

    @Override
    public String getIdentifier() {
        return "minecraft:calcite_wall";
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
}
