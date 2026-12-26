package cn.nukkit.block;

import cn.nukkit.item.Item;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;

import java.util.List;

public class BlockBorder extends BlockWallIndependentID {

    public BlockBorder() {
        this(0);
    }

    public BlockBorder(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return BORDER_BLOCK;
    }

    @Override
    public String getIdentifier() {
        return "minecraft:border_block";
    }

    @Override
    public String getName() {
        return "Border";
    }

    @Override
    public double getHardness() {
        return -1;
    }

    @Override
    public double getResistance() {
        return 18000000;
    }

    @Override
    public boolean isBreakable(Item item) {
        return false;
    }

    @Override
    public boolean canBePushed() {
        return false;
    }

    @Override
    public boolean canHarvestWithHand() {
        return false;
    }

    @Override
    public boolean canConnect(Block block, BlockFace neighborFace) {
        return block instanceof BlockBorder;
    }

    @Override
    protected AxisAlignedBB recalculateBoundingBox() {
        return new SimpleAxisAlignedBB(this.x, this.y, this.z, this.x + 1, this.y + 1.5, this.z + 1);
    }

    @Override
    public boolean collidesWithBB(AxisAlignedBB bb) {
        AxisAlignedBB boundingBox = this.getBoundingBox();
        return boundingBox != null && bb.intersectsWith(boundingBox);
    }

    @Override
    public boolean collidesWithBB(AxisAlignedBB bb, boolean collisionBB) {
        AxisAlignedBB boundingBox = collisionBB ? this.getCollisionBoundingBox() : this.getBoundingBox();
        return boundingBox != null && bb.intersectsWith(boundingBox);
    }

    @Override
    public void addCollisionBoxesToList(AxisAlignedBB bb, List<AxisAlignedBB> collidingBoxes) {
        if (this.collidesWithBB(bb)) {
            AxisAlignedBB boundingBox = this.getBoundingBox();
            if (boundingBox != null) {
                collidingBoxes.add(boundingBox);
            }
        }
    }
}
