package cn.nukkit.block;

import cn.nukkit.blockentity.BlockEntityPistonArm;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.level.Level;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.utils.Faceable;

import java.util.List;

/**
 * @author CreeperFace
 */
public class BlockPistonHead extends BlockTransparentMeta implements Faceable {

    public BlockPistonHead() {
        this(0);
    }

    public BlockPistonHead(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return PISTON_HEAD;
    }

    @Override
    public String getName() {
        return "Piston Head";
    }

    @Override
    public double getResistance() {
        return 1.5;
    }

    @Override
    public double getHardness() {
        return 1.5;
    }

    @Override
    public Item[] getDrops(Item item) {
        return Item.EMPTY_ARRAY;
    }

    @Override
    public boolean onBreak(Item item) {
        this.level.setBlock(this, Block.get(BlockID.AIR), true, true);
        Block block = this.getSide(this.getBlockFace().getOpposite());

        if (block instanceof BlockPistonBase piston && piston.getBlockFace() == this.getBlockFace()) {
            piston.onBreak(item);

            BlockEntityPistonArm entity = piston.getBlockEntity();
            if (entity != null) {
                entity.close();
            }
        }
        return true;
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_NORMAL) {
            if (!(getSide(getBlockFace().getOpposite()) instanceof BlockPistonBase)) {
                level.setBlock(this, new BlockAir(), true, false);
            }
            return type;
        }
        return 0;
    }

    @Override
    public BlockFace getBlockFace() {
        if (this.getDamage() == 6 || this.getDamage() == 7) return BlockFace.DOWN;
        BlockFace face = BlockFace.fromIndex(this.getDamage());
        return face.getHorizontalIndex() >= 0 ? face.getOpposite() : face;
    }

    private AxisAlignedBB[] collisionParts() {
        double extension = 1;
        if (level != null) {
            // 客户端只为已加载的底座生成碰撞，孤立的活塞头不挡路。
            // The client needs a loaded owner to collide with a piston head.
            if (!(level.getBlockEntityIfLoaded(subtract(getBlockFace().getUnitVector())) instanceof BlockEntityPistonArm arm)
                    || arm.state == 0) return new AxisAlignedBB[0];
            if (arm.state == 1 || arm.state == 3) extension = Math.min(arm.progress, 1);
        }
        if (extension <= 0) return new AxisAlignedBB[0];
        AxisAlignedBB plate = part(extension, 0.25, 0.5);
        if (extension <= 0.25) return new AxisAlignedBB[]{plate};
        AxisAlignedBB shaft = part(extension - 0.25, 0.5, 0.125);
        if (extension <= 0.75) return new AxisAlignedBB[]{plate, shaft};
        AxisAlignedBB collar = part(extension - 0.75, 0.25, 0.1875);
        return new AxisAlignedBB[]{plate, shaft, collar};
    }

    private AxisAlignedBB part(double front, double length, double halfWidth) {
        // The base already covers everything behind the rear face of the head's cell.
        double halfLength = Math.min(front, length) * 0.5;
        double offset = front - halfLength - 0.5;
        BlockFace face = getBlockFace();
        double cx = x + 0.5 + face.getXOffset() * offset;
        double cy = y + 0.5 + face.getYOffset() * offset;
        double cz = z + 0.5 + face.getZOffset() * offset;
        double dx = face.getAxis() == BlockFace.Axis.X ? halfLength : halfWidth;
        double dy = face.getAxis() == BlockFace.Axis.Y ? halfLength : halfWidth;
        double dz = face.getAxis() == BlockFace.Axis.Z ? halfLength : halfWidth;
        return new SimpleAxisAlignedBB(cx - dx, cy - dy, cz - dz, cx + dx, cy + dy, cz + dz);
    }

    @Override
    public boolean collidesWithBB(AxisAlignedBB bb) {
        return CrossCollisionShape.collides(collisionParts(), bb);
    }

    @Override
    public boolean collidesWithBB(AxisAlignedBB bb, boolean collisionBB) {
        return collisionBB ? collidesWithBB(bb) : super.collidesWithBB(bb, false);
    }

    @Override
    public void addCollisionBoxesToList(AxisAlignedBB bb, List<AxisAlignedBB> collidingBoxes) {
        CrossCollisionShape.addColliding(collisionParts(), bb, collidingBoxes);
    }

    @Override
    public void setBlockFace(BlockFace face) {
        this.setDamage(face.getIndex());
    }

    @Override
    public boolean canBePushed() {
        return false;
    }

    @Override
    public boolean canBePulled() {
        return false;
    }

    @Override
    public boolean isSolid() {
        return false;
    }

    @Override
    public Item toItem() {
        return new ItemBlock(Block.get(BlockID.AIR));
    }
}
