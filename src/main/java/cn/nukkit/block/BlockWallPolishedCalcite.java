package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 磨制方解石墙；独立方块 ID，连接位布局由 BlockWallIndependentID 的 9bit 属性承载。
 * <p>
 * Polished calcite wall; it has its own block id and BlockWallIndependentID carries the 9-bit
 * connection layout.
 */
public class BlockWallPolishedCalcite extends BlockWallIndependentID {

    public BlockWallPolishedCalcite() {
        this(0);
    }

    public BlockWallPolishedCalcite(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return POLISHED_CALCITE_WALL;
    }

    @Override
    public String getIdentifier() {
        return "minecraft:polished_calcite_wall";
    }

    @Override
    public String getName() {
        return "Polished Calcite Wall";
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
