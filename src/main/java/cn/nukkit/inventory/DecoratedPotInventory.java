package cn.nukkit.inventory;

import cn.nukkit.Player;
import cn.nukkit.blockentity.BlockEntityDecoratedPot;
import cn.nukkit.item.Item;
import org.jetbrains.annotations.ApiStatus;

public final class DecoratedPotInventory extends ContainerInventory {

    private Item legacySnapshot;

    public DecoratedPotInventory(BlockEntityDecoratedPot pot, Item stored) {
        super(pot, InventoryType.DECORATED_POT);
        // 区块加载时不能唤醒相邻漏斗或更新红石。
        if (!stored.isNull()) {
            this.slots.put(0, stored);
        }
    }

    @Override
    public boolean open(Player who) {
        return false;
    }

    @ApiStatus.Internal
    public void setLegacyItem(Item item) {
        if (item == null || item.getId() == Item.AIR) {
            clear(0);
            return;
        }
        Item before = getItem(0);
        Item[] parts = splitOverstack(item);
        slots.put(0, parts[0]);
        legacySnapshot = parts[0] == item ? item.clone() : null;
        super.onSlotChange(0, before, true);
        routeOverflow(parts[1]);
    }

    @Override
    public Item getUnclonedItem(int index) {
        Item stored = super.getUnclonedItem(index);
        if (legacySnapshot == null && !stored.isNull()) {
            legacySnapshot = stored.clone();
        }
        return stored;
    }

    @Override
    public void onSlotChange(int index, Item before, boolean send) {
        legacySnapshot = null;
        super.onSlotChange(index, before, send);
    }

    @ApiStatus.Internal
    public boolean pollLegacyItemChange() {
        if (legacySnapshot == null) {
            return false;
        }
        Item stored = slots.get(0);
        if (stored == null || legacySnapshot.equalsExact(stored)) {
            return false;
        }
        legacySnapshot = stored.clone();
        return true;
    }

    // 旧插件可将持有的引用减至零，容器读取时应与清空槽位一致。
    @Override
    public Item getItemFast(int index) {
        Item stored = super.getItemFast(index);
        return stored.isNull() ? air : stored;
    }

    @Override
    public Item getItem(int index) {
        return getItemFast(index).clone();
    }

    @Override
    public int getFreeSpace(Item item) {
        Item stored = getItemFast(0);
        int limit = Math.min(item.getMaxStackSize(), getMaxStackSize());
        if (stored.isNull()) {
            return limit;
        }
        return stored.equals(item) ? Math.max(0, limit - stored.getCount()) : 0;
    }

    @Override
    public boolean canAddItem(Item item) {
        return !item.isNull() && getFreeSpace(item) >= item.getCount();
    }

    @Override
    public boolean isFull() {
        Item stored = getItemFast(0);
        return !stored.isNull() && stored.getCount() >= Math.min(stored.getMaxStackSize(), getMaxStackSize());
    }
}
