package cn.nukkit.block;

import cn.nukkit.blockentity.BlockEntityMovingBlock;
import cn.nukkit.item.Item;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;

public class BlockPistonExtension extends BlockTransparent {
    transient PlayerBlockView collisionView;

    @Override
    protected AxisAlignedBB recalculateBoundingBox() {
        return level != null && level.getBlockEntityIfLoaded(this) instanceof BlockEntityMovingBlock moving
                ? moving.getMovingBounds(collisionView) : null;
    }

    @Override
    public boolean isSideFull(BlockFace face) {
        // Adjacent moving fences must not recursively resolve each other's carried shapes.
        return false;
    }

    @Override
    public int getId() {
        return PISTON_EXTENSION;
    }

    @Override
    public String getName() {
        return "Piston Extension";
    }

    @Override
    public double getHardness() {
        return 0.1;
    }

    @Override
    public double getResistance() {
        return 0.1;
    }

    @Override
    public Item[] getDrops(Item item) {
            return Item.EMPTY_ARRAY;
    }

    @Override
    public boolean canHarvestWithHand() {
        return false;
    }

    @Override
    public boolean canBePushed() {
        return false;
    }

    @Override
    public boolean canBePulled() {
        return false;
    }
}
