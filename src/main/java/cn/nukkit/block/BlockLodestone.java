package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityLodestone;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemLodestoneCompass;
import cn.nukkit.item.ItemTool;
import cn.nukkit.level.Sound;
import cn.nukkit.math.BlockFace;
import cn.nukkit.utils.BlockColor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class BlockLodestone extends BlockSolid implements BlockEntityHolder<BlockEntityLodestone> {

    @Override
    public String getName() {
        return "Lodestone";
    }

    @Override
    public int getId() {
        return LODESTONE;
    }

    @Override
    public double getHardness() {
        return 3.5;
    }

    @Override
    public double getResistance() {
        return 3.5;
    }

    @Override
    public boolean canHarvestWithHand() {
        return false;
    }

    @Override
    public int getToolType() {
        return ItemTool.TYPE_PICKAXE;
    }

    @NotNull
    @Override
    public Class<? extends BlockEntityLodestone> getBlockEntityClass() {
        return BlockEntityLodestone.class;
    }

    @NotNull
    @Override
    public String getBlockEntityType() {
        return BlockEntity.LODESTONE;
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face,
                         double fx, double fy, double fz, @Nullable Player player) {
        return BlockEntityHolder.setBlockAndCreateEntity(this, true, true) != null;
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public boolean onActivate(@NotNull Item item, @Nullable Player player) {
        if (player == null || this.level == null) {
            return false;
        }
        boolean normalCompass = item.getId() == Item.COMPASS;
        boolean lodestoneCompass = item.getId() == Item.LODESTONE_COMPASS && item instanceof ItemLodestoneCompass;
        if (!normalCompass && !lodestoneCompass) {
            return false;
        }
        int handle = this.getOrCreateBlockEntity().requestTrackingHandle();
        if (handle <= 0) {
            return false;
        }

        boolean creative = player.isCreative();
        if (lodestoneCompass) {
            ItemLodestoneCompass compass = (ItemLodestoneCompass) item.clone();
            compass.setTrackingHandle(handle);
            if (!player.getInventory().setItemInHand(compass)) {
                return false;
            }
        } else if (item.getCount() == 1 && !creative) {
            if (!player.getInventory().setItemInHand(createCompass(item, handle))) {
                return false;
            }
        } else {
            if (!creative) {
                item.count--;
            }
            for (Item leftover : player.getInventory().addItem(createCompass(item, handle))) {
                if (leftover != null && !leftover.isNull() && leftover.getCount() > 0) {
                    this.level.dropItem(player, leftover);
                }
            }
        }

        this.level.addSound(this.add(0.5, 0.5, 0.5), Sound.LODESTONE_COMPASS_LINK_COMPASS_TO_LODESTONE);
        return true;
    }

    private static ItemLodestoneCompass createCompass(Item source, int handle) {
        ItemLodestoneCompass compass = new ItemLodestoneCompass(source.getDamage(), 1);
        compass.setCompoundTag(source.getCompoundTag().clone());
        compass.setTrackingHandle(handle);
        return compass;
    }

    @Override
    public Item[] getDrops(Item item) {
        if (item.isPickaxe() && item.getTier() >= ItemTool.TIER_WOODEN) {
            return new Item[]{
                    toItem(),
            };
        }
        return Item.EMPTY_ARRAY;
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
    public BlockColor getColor() {
        return BlockColor.SNOW_BLOCK_COLOR;
    }
}
