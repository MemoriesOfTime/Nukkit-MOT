package cn.nukkit.inventory;

import cn.nukkit.blockentity.BlockEntityHopper;
import cn.nukkit.item.Item;
import org.jetbrains.annotations.ApiStatus;

/**
 * Created by CreeperFace on 8.5.2017.
 */
public class HopperInventory extends ContainerInventory {

    private int deferredSlot = -1;

    public HopperInventory(BlockEntityHopper hopper) {
        super(hopper, InventoryType.HOPPER);
    }

    @Override
    public BlockEntityHopper getHolder() {
        return (BlockEntityHopper) super.getHolder();
    }

    /**
     * 比较器回调可以立即取走物品，待堆肥桶写入成功后由调用方触发槽位通知。
     * <p>
     * Comparator callbacks can remove items immediately. The caller notifies the slot after the composter commits.
     */
    @ApiStatus.Internal
    public boolean stageComposterItem(int slot, Item item) {
        if (deferredSlot != -1) {
            return false;
        }
        deferredSlot = slot;
        try {
            return setItem(slot, item, false);
        } finally {
            deferredSlot = -1;
        }
    }

    @Override
    public void onSlotChange(int index, Item before, boolean send) {
        if (index == deferredSlot) {
            return;
        }
        super.onSlotChange(index, before, send);
        // Wake up the hopper when inventory changes
        BlockEntityHopper hopper = this.getHolder();
        if (hopper != null && !hopper.closed) {
            hopper.scheduleUpdate();
        }
    }
}
