package cn.nukkit.inventory.request;

import cn.nukkit.Player;
import cn.nukkit.inventory.BaseInventory;
import cn.nukkit.inventory.DoubleChestInventory;
import cn.nukkit.inventory.Inventory;
import cn.nukkit.inventory.PlayerUIComponent;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBundle;
import cn.nukkit.network.protocol.types.inventory.ContainerSlotType;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.ItemStackRequestSlotData;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ConsumeAction;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.DestroyAction;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.DropAction;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ItemStackRequestAction;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.SwapAction;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.TransferItemStackRequestAction;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tracks per-request ownership of dynamic bundle carriers and their nested descendants so
 * reentrant requests cannot observe or mutate provisional state before the outer request settles.
 */
final class NativeItemStackRequestOwnership implements AutoCloseable {

    private static final String CONTEXT_KEY = NativeItemStackRequestOwnership.class.getName();
    private static final ThreadLocal<Set<Inventory>> ACTIVE_CLAIMS = new ThreadLocal<>();

    private static final NativeItemStackRequestOwnership UNOWNED_READY =
            new NativeItemStackRequestOwnership(false, List.of(), null, null);

    private final boolean required;
    private final List<Inventory> roots;
    private final Set<Inventory> owned;
    private final Map<Inventory, MetadataSnapshot> metadata;

    private NativeItemStackRequestOwnership(
            boolean required,
            List<Inventory> roots,
            Set<Inventory> owned,
            Map<Inventory, MetadataSnapshot> metadata
    ) {
        this.required = required;
        this.roots = roots;
        this.owned = owned;
        this.metadata = metadata;
    }

    static NativeItemStackRequestOwnership acquire(
            Player actor,
            ItemStackRequestAction[] actions,
            ItemStackRequestContext context
    ) {
        boolean required = false;
        for (ItemStackRequestAction action : actions) {
            if (action instanceof TransferItemStackRequestAction transfer) {
                required |= isDynamic(transfer.getSource()) || isDynamic(transfer.getDestination());
            } else if (action instanceof SwapAction swap) {
                required |= isDynamic(swap.getSource()) || isDynamic(swap.getDestination());
            } else if (action instanceof DropAction drop) {
                required |= isDynamic(drop.getSource());
            } else if (action instanceof DestroyAction destroy) {
                required |= isDynamic(destroy.getSource());
            } else if (action instanceof ConsumeAction consume) {
                required |= isDynamic(consume.getSource());
            }
        }

        Set<Inventory> active = ACTIVE_CLAIMS.get();
        if (!required && (active == null || active.isEmpty())) {
            return UNOWNED_READY;
        }
        List<Inventory> roots = collectRoots(actor);

        if (!required) {
            // Do not allow an ordinary reentrant request to acknowledge provisional dynamic carrier state.
            boolean blocked = active != null && hasAnyClaimed(roots, active);
            return new NativeItemStackRequestOwnership(blocked, List.of(), null, null);
        }

        Set<Inventory> candidates = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Inventory root : roots) {
            collectHierarchy(root, candidates);
        }

        if (active != null) {
            for (Inventory candidate : candidates) {
                if (active.contains(candidate)) {
                    return new NativeItemStackRequestOwnership(true, List.of(), null, null);
                }
            }
        } else {
            active = Collections.newSetFromMap(new IdentityHashMap<>());
            ACTIVE_CLAIMS.set(active);
        }

        active.addAll(candidates);
        Map<Inventory, MetadataSnapshot> metadata = new IdentityHashMap<>();
        for (Inventory inventory : candidates) {
            metadata.put(inventory, MetadataSnapshot.capture(inventory));
        }

        NativeItemStackRequestOwnership ownership = new NativeItemStackRequestOwnership(true, roots, candidates, metadata);
        context.put(CONTEXT_KEY, ownership);
        return ownership;
    }

    private static boolean isDynamic(ItemStackRequestSlotData slot) {
        return slot != null && slot.getContainer() == ContainerSlotType.DYNAMIC_CONTAINER;
    }

    private static List<Inventory> collectRoots(Player actor) {
        List<Inventory> roots = new ArrayList<>();
        addIfPresent(roots, actor.getInventory());
        addIfPresent(roots, actor.getOffhandInventory());
        addIfPresent(roots, actor.getEnderChestInventory());
        addIfPresent(roots, actor.getUIInventory());
        addIfPresent(roots, actor.getCursorInventory());
        addIfPresent(roots, actor.getCraftingGrid());
        actor.getTopWindow().ifPresent(root -> addIfPresent(roots, root));
        addIfPresent(roots, NetworkMapping.getInventory(actor, ContainerSlotType.HORSE_EQUIP, null));
        return roots;
    }

    private static void addIfPresent(List<Inventory> roots, Inventory inventory) {
        if (inventory != null) {
            roots.add(inventory);
        }
    }

    private static boolean hasAnyClaimed(List<Inventory> roots, Set<Inventory> active) {
        for (Inventory root : roots) {
            if (active.contains(root)) {
                return true;
            }
            if (root instanceof DoubleChestInventory chest
                    && (active.contains(chest.getLeftSide()) || active.contains(chest.getRightSide()))) {
                return true;
            }
            if (root instanceof PlayerUIComponent component && component.getHolder() instanceof Player player
                    && active.contains(player.getUIInventory())) {
                return true;
            }
        }
        return false;
    }

    private static void collectHierarchy(Inventory inventory, Set<Inventory> inventories) {
        if (inventory == null || !inventories.add(inventory)) {
            return;
        }
        if (inventory instanceof DoubleChestInventory chest) {
            collectHierarchy(chest.getLeftSide(), inventories);
            collectHierarchy(chest.getRightSide(), inventories);
            return;
        }
        if (inventory instanceof PlayerUIComponent component && component.getHolder() instanceof Player player) {
            collectHierarchy(player.getUIInventory(), inventories);
        }
        for (Item item : NetworkMapping.bundleLookupContents(inventory).values()) {
            if (item instanceof ItemBundle bundle) {
                collectHierarchy(bundle.getInventory(), inventories);
            }
        }
    }

    private void refreshBundleDescendants() {
        if (owned == null) {
            return;
        }
        Set<Inventory> active = ACTIVE_CLAIMS.get();
        if (active == null) {
            return;
        }
        Set<Inventory> discovered = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Inventory root : roots) {
            collectHierarchy(root, discovered);
        }
        for (Inventory inventory : discovered) {
            if (!owned.contains(inventory) && !active.contains(inventory)) {
                owned.add(inventory);
                active.add(inventory);
                metadata.put(inventory, MetadataSnapshot.capture(inventory));
            }
        }
    }

    boolean ready() {
        return !required || owned != null;
    }

    boolean metadataMatches() {
        if (metadata == null) {
            return true;
        }
        for (Map.Entry<Inventory, MetadataSnapshot> entry : metadata.entrySet()) {
            if (!entry.getValue().matches(entry.getKey())) {
                return false;
            }
        }
        return true;
    }

    void restoreMetadata() {
        if (metadata == null) {
            return;
        }
        for (Map.Entry<Inventory, MetadataSnapshot> entry : metadata.entrySet()) {
            entry.getValue().restore(entry.getKey());
        }
    }

    static boolean write(
            ItemStackRequestContext context,
            Inventory inventory,
            int slot,
            Item target,
            boolean send
    ) {
        NativeItemStackRequestOwnership ownership = context.get(CONTEXT_KEY);
        if (ownership == null) {
            return target.isNull() ? inventory.clear(slot, send) : inventory.setItem(slot, target, send);
        }
        ownership.refreshBundleDescendants();
        if (!ownership.owned.contains(inventory)) {
            return false;
        }
        boolean ok = target.isNull() ? inventory.clear(slot, send) : inventory.setItem(slot, target, send);
        if (!ok) {
            return false;
        }
        return ownership.metadataMatches() && matchesTarget(inventory.getItem(slot), target);
    }

    private static boolean matchesTarget(Item actual, Item target) {
        if (target == null || target.isNull() || target.getCount() <= 0) {
            return actual == null || actual.isNull() || actual.getCount() <= 0;
        }
        return actual != null && actual.equalsExact(target);
    }

    @Override
    public void close() {
        if (owned == null) {
            return;
        }
        Set<Inventory> active = ACTIVE_CLAIMS.get();
        if (active != null) {
            active.removeAll(owned);
            if (active.isEmpty()) {
                ACTIVE_CLAIMS.remove();
            }
        }
    }

    private record MetadataSnapshot(int size, int maxStackSize) {

        static MetadataSnapshot capture(Inventory inventory) {
            return new MetadataSnapshot(inventory.getSize(), inventory.getMaxStackSize());
        }

        boolean matches(Inventory inventory) {
            return inventory.getSize() == size && inventory.getMaxStackSize() == maxStackSize;
        }

        void restore(Inventory inventory) {
            if (inventory instanceof BaseInventory base && base.getSize() != size) {
                base.setSize(size);
            }
            if (inventory.getMaxStackSize() != maxStackSize) {
                inventory.setMaxStackSize(maxStackSize);
            }
        }
    }
}
