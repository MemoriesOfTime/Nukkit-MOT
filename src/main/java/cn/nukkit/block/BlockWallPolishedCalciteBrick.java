package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.utils.BlockColor;

/**
 * 磨制方解石砖墙，使用独立方块 ID 的 9 位紧凑连接位布局（每方向 2 位 + post 1 位）。
 * <p>
 * Polished calcite brick wall with the compact 9-bit independent-ID layout (2 bits per side + post bit).
 */
public class BlockWallPolishedCalciteBrick extends BlockWallIndependentID {

    public BlockWallPolishedCalciteBrick() {
        this(0);
    }

    public BlockWallPolishedCalciteBrick(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return POLISHED_CALCITE_BRICK_WALL;
    }

    @Override
    public String getIdentifier() {
        return "minecraft:polished_calcite_brick_wall";
    }

    @Override
    public String getName() {
        return "Polished Calcite Brick Wall";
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
