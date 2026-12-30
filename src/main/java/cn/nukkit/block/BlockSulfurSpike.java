package cn.nukkit.block;

import cn.nukkit.item.ItemTool;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.utils.BlockColor;

/**
 * 硫磺尖刺：1.26.30 加入的硫磺系钟乳石方块，可在硫磺方块下方向下生长到三段。
 * <p>
 * Sulfur spike: the sulfur-family speleothem added in 1.26.30; it grows downward from sulfur
 * blocks and stops at three segments.
 */
public class BlockSulfurSpike extends BlockSpeleothem {

    private static final int MAX_GROWTH_LENGTH = 3;

    public BlockSulfurSpike() {
        this(0);
    }

    public BlockSulfurSpike(int meta) {
        super(meta);
    }

    @Override
    public String getName() {
        return "Sulfur Spike";
    }

    @Override
    public int getId() {
        return SULFUR_SPIKE;
    }

    @Override
    public String getIdentifier() {
        return "minecraft:sulfur_spike";
    }

    @Override
    protected AxisAlignedBB recalculateBoundingBox() {
        return BlockShapeOffset.apply(this, this, 0.125);
    }

    @Override
    protected int getGrowthLimit() {
        return MAX_GROWTH_LENGTH;
    }

    @Override
    protected int getGrowOnBlockId() {
        return BlockID.SULFUR;
    }

    @Override
    public double getHardness() {
        return 1.5;
    }

    @Override
    public double getResistance() {
        return 3;
    }

    @Override
    public int getToolType() {
        return ItemTool.TYPE_PICKAXE;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.YELLOW_BLOCK_COLOR;
    }
}
