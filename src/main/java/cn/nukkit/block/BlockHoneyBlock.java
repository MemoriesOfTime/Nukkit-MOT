package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.entity.Entity;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.Vector3;

public class BlockHoneyBlock extends BlockSolid {

    @Override
    public String getName() {
        return "Honey Block";
    }

    @Override
    public int getId() {
        return HONEY_BLOCK;
    }

    @Override
    public double getHardness() {
        return 0;
    }

    @Override
    public double getResistance() {
        return 0;
    }

    @Override
    public boolean hasEntityCollision() {
        return true;
    }

    @Override
    protected AxisAlignedBB recalculateBoundingBox() {
        return this.shrink(0.0625, 0, 0.0625);
    }

    @Override
    protected AxisAlignedBB recalculateCollisionBoundingBox() {
        // 侧面滑落在实体贴着内缩碰撞箱时触发。
        // A body touching the inset solid still contacts the sticky surface.
        return this;
    }

    @Override
    public void onEntityCollide(Entity entity) {
        if (!entity.onGround && entity.motionY <= 0.08 && !(entity instanceof Player)) {
            double ex = Math.abs(x + 0.5D - entity.x);
            double ez = Math.abs(z + 0.5D - entity.z);
            double width = 0.4375D + (double)(entity.getWidth() / 2.0F);
            if (ex + 1.0E-3D > width || ez + 1.0E-3D > width) {
                Vector3 motion = entity.getMotion();
                motion.y = -0.05;
                if (entity.motionY < -0.13) {
                    double m = -0.05 / entity.motionY;
                    motion.x *= m;
                    motion.z *= m;
                }

                if (!entity.getMotion().equals(motion)) {
                    entity.setMotion(motion);
                }
                entity.resetFallDistance();
            }
        }
    }

    @Override
    public double getFrictionFactor() {
        return 0.8;
    }

    @Override
    public boolean diffusesSkyLight() {
        return true;
    }
}