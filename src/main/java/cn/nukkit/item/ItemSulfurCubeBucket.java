package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.passive.EntitySulfurCube;
import cn.nukkit.level.Level;
import cn.nukkit.math.BlockFace;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.ProtocolInfo;

/**
 * 装有硫磺立方的桶，放下时按 NBT 恢复立方的大小与生命值。
 * <p>
 * A bucket holding a sulfur cube; placing it restores the cube's size and health from NBT.
 */
public class ItemSulfurCubeBucket extends StringItemBase {

    public ItemSulfurCubeBucket() {
        super("minecraft:sulfur_cube_bucket", "Bucket of Sulfur Cube");
    }

    @Override
    public int getMaxStackSize() {
        return 1;
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public boolean isSupportedOn(GameVersion protocolId) {
        return protocolId.getProtocol() >= ProtocolInfo.v1_26_20;
    }

    @Override
    public boolean onActivate(Level level, Player player, Block block, Block target, BlockFace face, double fx, double fy, double fz) {
        if (player.isAdventure()) {
            return false;
        }

        CompoundTag nbt = Entity.getDefaultNBT(block.add(0.5, 0, 0.5), null, 0f, 0f);
        CompoundTag itemTag = this.getNamedTag();
        if (itemTag != null) {
            if (itemTag.contains("Size")) {
                nbt.putInt("Size", itemTag.getInt("Size"));
            }
            if (itemTag.contains("Health")) {
                nbt.putFloat("Health", itemTag.getFloat("Health"));
            }
        }
        nbt.putBoolean("FromBucket", true);

        Entity entity = Entity.createEntity(EntitySulfurCube.NETWORK_ID, block.getChunk(), nbt);
        if (entity == null) {
            return false;
        }

        entity.spawnToAll();

        if (!player.isCreative()) {
            player.getInventory().decreaseCount(player.getInventory().getHeldItemIndex());
            for (Item leftover : player.getInventory().addItem(Item.get(Item.BUCKET))) {
                player.dropItem(leftover);
            }
        }
        return true;
    }
}
