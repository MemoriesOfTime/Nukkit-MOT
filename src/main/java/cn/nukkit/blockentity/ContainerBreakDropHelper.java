package cn.nukkit.blockentity;

import cn.nukkit.inventory.Inventory;
import cn.nukkit.item.Item;
import cn.nukkit.level.Level;
import cn.nukkit.math.Vector3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Conserves container contents when a block entity breaks by removing accepted source
 * slots before publishing world item drops and guarding against reentrant break calls.
 */
final class ContainerBreakDropHelper {

    private static final ThreadLocal<Set<Inventory>> ACTIVE_BREAKS = new ThreadLocal<>();

    private ContainerBreakDropHelper() {
    }

    static void dropAcceptedContents(Level level, Vector3 dropPosition, Inventory inventory) {
        if (level == null || inventory == null) {
            return;
        }
        Set<Inventory> active = ACTIVE_BREAKS.get();
        if (active != null && active.contains(inventory)) {
            return;
        }
        boolean created = active == null;
        if (created) {
            active = Collections.newSetFromMap(new IdentityHashMap<>());
            ACTIVE_BREAKS.set(active);
        }
        active.add(inventory);
        try {
            List<Integer> slots = new ArrayList<>(inventory.getContents().keySet());
            if (slots.isEmpty()) {
                return;
            }
            List<Item> acceptedDrops = new ArrayList<>(slots.size());
            for (int slot : slots) {
                Item current = inventory.getItem(slot);
                if (current == null || current.isNull() || current.getCount() <= 0) {
                    continue;
                }
                Item copy = current.clone();
                if (inventory.clear(slot) && inventory.getItem(slot).isNull()) {
                    acceptedDrops.add(copy);
                }
            }
            for (Item drop : acceptedDrops) {
                level.dropItem(dropPosition, drop);
            }
        } finally {
            active.remove(inventory);
            if (created) {
                ACTIVE_BREAKS.remove();
            }
        }
    }
}
