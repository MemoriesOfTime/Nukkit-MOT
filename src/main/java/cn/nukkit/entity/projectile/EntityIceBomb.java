package cn.nukkit.entity.projectile;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.block.BlockLayer;
import cn.nukkit.entity.Entity;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.tag.CompoundTag;

/**
 * Education Edition 的冰弹，落点周围的水会结成冰。
 * <p>
 * The Education Edition ice bomb; water around the impact point freezes into ice.
 * <p>
 * 改编自 Nukkit-EC（<a href="https://github.com/EaseCation/Nukkit">EaseCation/Nukkit</a>）。
 * <p>
 * Adapted from Nukkit-EC (<a href="https://github.com/EaseCation/Nukkit">EaseCation/Nukkit</a>).
 */
public class EntityIceBomb extends EntityProjectile {

    public static final int NETWORK_ID = 106;

    public EntityIceBomb(FullChunk chunk, CompoundTag nbt) {
        this(chunk, nbt, null);
    }

    public EntityIceBomb(FullChunk chunk, CompoundTag nbt, Entity shootingEntity) {
        super(chunk, nbt, shootingEntity);
    }

    @Override
    public int getNetworkId() {
        return NETWORK_ID;
    }

    @Override
    public float getWidth() {
        return 0.25f;
    }

    @Override
    public float getHeight() {
        return 0.25f;
    }

    @Override
    protected float getGravity() {
        return 0.025f;
    }

    @Override
    protected float getDrag() {
        return 0.01f;
    }

    @Override
    protected void onHit() {
        this.freeze();
    }

    @Override
    public boolean onUpdate(int currentTick) {
        boolean update = super.onUpdate(currentTick);

        if (this.closed) {
            return update;
        }

        Block block = this.level.getBlock(this.getFloorX(), this.getFloorY(), this.getFloorZ());
        if (block.getId() == BlockID.WATER || block.getId() == BlockID.STILL_WATER) {
            this.freeze();
            return true;
        }

        if (this.age > 1200) {
            this.close();
            return true;
        }

        return update;
    }

    private void freeze() {
        if (this.closed) {
            return;
        }

        int centerX = this.getFloorX();
        int centerY = this.getFloorY();
        int centerZ = this.getFloorZ();

        for (int y = -1; y <= 1; y++) {
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    int blockId = this.level.getBlockIdAt(centerX + x, centerY + y, centerZ + z);
                    if (blockId == BlockID.WATER || blockId == BlockID.STILL_WATER) {
                        this.level.setBlock(centerX + x, centerY + y, centerZ + z, BlockLayer.NORMAL, Block.get(BlockID.ICE), true, true);
                    }
                }
            }
        }

        this.close();
    }
}
