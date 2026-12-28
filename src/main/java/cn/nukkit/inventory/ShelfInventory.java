package cn.nukkit.inventory;

import cn.nukkit.Player;
import cn.nukkit.blockentity.BlockEntityShelf;
import cn.nukkit.item.Item;

import java.util.HashMap;

public class ShelfInventory extends BaseInventory {

    public ShelfInventory(BlockEntityShelf holder) {
        super(holder, InventoryType.CHEST, new HashMap<>(), 3, "Shelf");
    }

    @Override
    public boolean open(Player who) {
        return false;
    }

    @Override
    public BlockEntityShelf getHolder() {
        return (BlockEntityShelf) super.getHolder();
    }

    @Override
    public boolean setItem(int index, Item item, boolean send) {
        if (index < 0 || index >= this.size) return false;
        SlotChange change = this.beginChange(index, item);
        Item stored = item == null || item.isNull() ? null : item.clone();
        if (stored != null) stored.setCount(1);
        synchronized (this.slots) {
            if (!this.matchesOriginal(index, change)) return false;
            this.storeSlot(index, stored);
        }
        this.onSlotChange(index, change.original == null ? air.clone() : change.original, send);
        return true;
    }

    @Override
    public boolean clear(int index, boolean send) {
        if (index < 0 || index >= this.size) return false;
        Item old = this.slots.remove(index);
        if (old != null) this.onSlotChange(index, old, send);
        return true;
    }

    @Override
    public void onSlotChange(int index, Item before, boolean send) {
        super.onSlotChange(index, before, send);
        this.getHolder().onInventorySlotChanged(index);
    }

    @Override
    public int getMaxStackSize() {
        return 1;
    }
}
