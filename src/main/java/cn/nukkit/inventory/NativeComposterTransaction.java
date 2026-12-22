package cn.nukkit.inventory;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockComposter;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.entity.Entity;
import cn.nukkit.event.block.ComposterEmptyEvent;
import cn.nukkit.event.block.ComposterFillEvent;
import cn.nukkit.event.inventory.InventoryMoveItemEvent;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemDye;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.level.Sound;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.utils.DyeColor;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;

/**
 * Atomic hopper-composter conversion: plugin events and destination capacity checks
 * run before inventory mutation, and the composter block transition is committed only
 * after the inventory slot write is accepted.
 */
public final class NativeComposterTransaction {

    private static final ThreadLocal<Set<Cell>> COMMITTING_CELLS = new ThreadLocal<>();
    private static final ThreadLocal<Set<BaseInventory>> ACTIVE_INVENTORIES = new ThreadLocal<>();

    private NativeComposterTransaction() {
    }

    public static boolean fill(
            InventoryHolder hopper,
            Inventory inventory,
            int slot,
            BlockComposter composter,
            BooleanSupplier routeIntact
    ) {
        if (slot < 0 || slot >= inventory.getSize() || composter.isFull()) {
            return false;
        }
        Item original = inventory.getItem(slot);
        if (original.isNull() || original.getCount() <= 0) {
            return false;
        }
        Item offered = original.clone();
        offered.setCount(1);
        int chance = BlockComposter.getChance(offered);
        if (chance <= 0 || original.getCount() - 1 > Math.min(original.getMaxStackSize(), inventory.getMaxStackSize())) {
            return false;
        }
        Context context = capture(hopper, inventory, composter, routeIntact);
        if (context == null) {
            return false;
        }
        ComposterFillEvent event = new ComposterFillEvent(
                composter,
                null,
                offered,
                chance,
                ThreadLocalRandom.current().nextInt(100) < chance
        );
        composter.level.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled() || !context.intact()) {
            return false;
        }
        Item debit = original.clone();
        debit.setCount(original.getCount() - 1);
        int nextLevel = context.cell().damage() + (event.isSuccess() ? 1 : 0);
        Sound sound = !event.isSuccess()
                ? Sound.BLOCK_COMPOSTER_FILL
                : nextLevel == 8 ? Sound.BLOCK_COMPOSTER_READY : Sound.BLOCK_COMPOSTER_FILL_SUCCESS;
        return commit(context, slot, debit, nextLevel, sound);
    }

    public static boolean pull(
            InventoryHolder hopper,
            Inventory inventory,
            BlockComposter composter,
            BooleanSupplier routeIntact
    ) {
        if (!composter.isFull()) {
            return false;
        }
        Context context = capture(hopper, inventory, composter, routeIntact);
        if (context == null) {
            return false;
        }
        ComposterEmptyEvent event = new ComposterEmptyEvent(
                composter,
                null,
                null,
                new ItemDye(DyeColor.WHITE),
                0
        );
        composter.level.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled() || !context.intact()) {
            return false;
        }
        Item offered = event.getDrop();
        if (offered == null || offered.isNull()) {
            return false;
        }
        Item unit = offered.clone();
        unit.setCount(1);
        int slot = findInsertionSlot(context.inventory(), unit);
        if (slot < 0) {
            return false;
        }
        InventoryMoveItemEvent move = new InventoryMoveItemEvent(
                null,
                inventory,
                hopper,
                offered,
                InventoryMoveItemEvent.Action.PICKUP
        );
        move.call();
        if (move.isCancelled() || !context.intact()) {
            return false;
        }
        slot = findInsertionSlot(context.inventory(), unit);
        if (slot < 0) {
            return false;
        }
        Item existing = inventory.getItem(slot);
        Item credit = existing.isNull() ? unit.clone() : existing.clone();
        if (!existing.isNull()) {
            credit.setCount(existing.getCount() + 1);
        }
        return commit(context, slot, credit, event.getNewLevel(), Sound.BLOCK_COMPOSTER_EMPTY);
    }

    private static Context capture(
            InventoryHolder hopper,
            Inventory inventory,
            BlockComposter composter,
            BooleanSupplier routeIntact
    ) {
        if (composter.getDamage() < 0 || composter.getDamage() > 8) {
            return null;
        }
        if (!(inventory instanceof BaseInventory nativeInventory)
                || !(hopper instanceof Position actor)
                || inventory.getHolder() != hopper
                || composter.level == null
                || actor.level != composter.level
                || composter.layer != 0
                || composter.level.getBlockEntity(composter) != null) {
            return null;
        }
        Set<BaseInventory> activeInventories = ACTIVE_INVENTORIES.get();
        if (activeInventories != null && activeInventories.contains(nativeInventory)) {
            return null;
        }
        BaseFullChunk chunk = composter.level.getChunkIfLoaded(
                composter.getFloorX() >> 4,
                composter.getFloorZ() >> 4
        );
        if (chunk == null || chunk.getProvider() == null || chunk.getProvider().getLevel() != composter.level) {
            return null;
        }
        Cell cell = new Cell(
                composter.level,
                composter.getFloorX(),
                composter.getFloorY(),
                composter.getFloorZ(),
                composter.layer,
                composter.getDamage(),
                chunk
        );
        Set<Cell> activeCells = COMMITTING_CELLS.get();
        if (activeCells != null && activeCells.contains(cell)) {
            return null;
        }
        FullChunk actorChunk = actor instanceof BlockEntity tile
                ? tile.chunk
                : actor instanceof Entity entity ? entity.chunk : null;
        if (actorChunk == null) {
            return null;
        }
        SlotSnapshot snapshot = SlotSnapshot.capture(nativeInventory);
        Context context = new Context(
                nativeInventory,
                snapshot,
                cell,
                actor,
                actorChunk,
                actor.level,
                actor.x,
                actor.y,
                actor.z,
                routeIntact
        );
        return context.intact() ? context : null;
    }

    private static boolean commit(Context context, int slot, Item item, int nextLevel, Sound sound) {
        if (!context.intact()) {
            return false;
        }
        Set<BaseInventory> previousInventories = ACTIVE_INVENTORIES.get();
        if (previousInventories != null && previousInventories.contains(context.inventory())) {
            return false;
        }
        Set<Cell> previousCells = COMMITTING_CELLS.get();
        if (previousCells != null && previousCells.contains(context.cell())) {
            return false;
        }

        Set<BaseInventory> activeInventories = Collections.newSetFromMap(new IdentityHashMap<>());
        if (previousInventories != null) {
            activeInventories.addAll(previousInventories);
        }
        activeInventories.add(context.inventory());
        ACTIVE_INVENTORIES.set(activeInventories);

        Set<Cell> activeCells = new HashSet<>();
        if (previousCells != null) {
            activeCells.addAll(previousCells);
        }
        activeCells.add(context.cell());
        COMMITTING_CELLS.set(activeCells);

        try {
            Map<Integer, Item> expected = context.snapshot().copySlots();
            if (item.isNull() || item.getCount() <= 0) {
                expected.remove(slot);
            } else {
                expected.put(slot, item.clone());
            }

            boolean[] accepted = {false};
            try {
                if (!context.inventory().setItem(slot, item, false)) {
                    context.snapshot().restore(context.inventory(), context.actor());
                    return false;
                }
                if (!matchesSlots(context.inventory(), expected)
                        || !context.snapshot().matchesLimits(context.inventory())
                        || !context.routeMatches()
                        || !context.cell().matches()
                        || context.cell().level().getBlockEntity(context.cell().block(context.cell().damage())) != null) {
                    context.snapshot().restore(context.inventory(), context.actor());
                    return false;
                }
                if (nextLevel == context.cell().damage()) {
                    accepted[0] = true;
                } else {
                    BlockComposter changed = context.cell().block(nextLevel);
                    context.cell().level().setBlock(changed, changed, true, true, () -> accepted[0] = true);
                }
                if (!accepted[0]) {
                    context.snapshot().restore(context.inventory(), context.actor());
                    return false;
                }
            } catch (RuntimeException | Error failure) {
                if (!accepted[0]) {
                    context.snapshot().restore(context.inventory(), context.actor());
                }
                throw failure;
            }

            Throwable failure = null;
            if (context.actor() instanceof BlockEntity tile && tile.chunk != null) {
                try {
                    tile.setDirty();
                } catch (RuntimeException | Error next) {
                    failure = retainFailure(failure, next);
                }
            }
            try {
                context.cell().level().addSound(context.cell().block(nextLevel).add(0.5, 0.5, 0.5), sound);
            } catch (RuntimeException | Error next) {
                failure = retainFailure(failure, next);
            }
            try {
                context.inventory().sendSlot(slot, context.inventory().getViewers());
            } catch (RuntimeException | Error next) {
                failure = retainFailure(failure, next);
            }
            if (failure instanceof RuntimeException exception) {
                throw exception;
            }
            if (failure instanceof Error error) {
                throw error;
            }
            return true;
        } finally {
            if (previousCells == null) {
                COMMITTING_CELLS.remove();
            } else {
                COMMITTING_CELLS.set(previousCells);
            }
            if (previousInventories == null) {
                ACTIVE_INVENTORIES.remove();
            } else {
                ACTIVE_INVENTORIES.set(previousInventories);
            }
        }
    }

    private static Throwable retainFailure(Throwable existing, Throwable next) {
        if (existing == null) {
            return next;
        }
        if (existing != next) {
            if (next instanceof Error && !(existing instanceof Error)) {
                next.addSuppressed(existing);
                return next;
            }
            existing.addSuppressed(next);
        }
        return existing;
    }

    private static int findInsertionSlot(BaseInventory inventory, Item unit) {
        int limit = Math.min(unit.getMaxStackSize(), inventory.getMaxStackSize());
        if (limit < 1) {
            return -1;
        }
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            Item current = inventory.getItem(slot);
            if (!current.isNull() && current.equals(unit, true, true) && current.getCount() < limit) {
                return slot;
            }
        }
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            if (inventory.getItem(slot).isNull()) {
                return slot;
            }
        }
        return -1;
    }

    private static boolean matchesSlots(BaseInventory inventory, Map<Integer, Item> expected) {
        if (inventory.slots.size() != expected.size()) {
            return false;
        }
        for (Map.Entry<Integer, Item> entry : expected.entrySet()) {
            Item actual = inventory.slots.get(entry.getKey());
            if (actual == null || !actual.equalsExact(entry.getValue())) {
                return false;
            }
        }
        return true;
    }

    private record SlotSnapshot(Map<Integer, Item> slots, int size, int maxStackSize, InventoryHolder holder) {

        static SlotSnapshot capture(BaseInventory inventory) {
            Map<Integer, Item> copy = new HashMap<>(inventory.slots.size());
            for (Map.Entry<Integer, Item> entry : inventory.slots.entrySet()) {
                Item item = entry.getValue();
                if (item != null && !item.isNull()) {
                    copy.put(entry.getKey(), item.clone());
                }
            }
            return new SlotSnapshot(copy, inventory.getSize(), inventory.getMaxStackSize(), inventory.getHolder());
        }

        Map<Integer, Item> copySlots() {
            Map<Integer, Item> copy = new HashMap<>(slots.size());
            for (Map.Entry<Integer, Item> entry : slots.entrySet()) {
                copy.put(entry.getKey(), entry.getValue().clone());
            }
            return copy;
        }

        boolean matches(BaseInventory inventory) {
            return matchesLimits(inventory) && matchesSlots(inventory, slots);
        }

        boolean matchesLimits(BaseInventory inventory) {
            return inventory.getSize() == size
                    && inventory.getMaxStackSize() == maxStackSize
                    && inventory.getHolder() == holder;
        }

        void restore(BaseInventory inventory, Position actor) {
            inventory.slots.clear();
            for (Map.Entry<Integer, Item> entry : slots.entrySet()) {
                inventory.slots.put(entry.getKey(), entry.getValue().clone());
            }
            if (actor instanceof BlockEntity tile && tile.chunk != null) {
                tile.setDirty();
            }
        }
    }

    private record Context(
            BaseInventory inventory,
            SlotSnapshot snapshot,
            Cell cell,
            Position actor,
            FullChunk actorChunk,
            Level actorLevel,
            double x,
            double y,
            double z,
            BooleanSupplier route
    ) {

        boolean routeMatches() {
            return actor.level == actorLevel
                    && actor.x == x
                    && actor.y == y
                    && actor.z == z
                    && worldOwnsActor()
                    && route.getAsBoolean();
        }

        private boolean worldOwnsActor() {
            if (actorLevel.getChunkIfLoaded(actor.getFloorX() >> 4, actor.getFloorZ() >> 4) != actorChunk
                    || actorChunk.getProvider() == null
                    || actorChunk.getProvider().getLevel() != actorLevel) {
                return false;
            }
            if (actor instanceof BlockEntity tile) {
                return !tile.closed
                        && tile.chunk == actorChunk
                        && actorChunk.getBlockEntities().get(tile.getId()) == tile
                        && actorLevel.getBlockEntityIfLoaded(tile) == tile;
            }
            if (actor instanceof Entity entity) {
                return !entity.closed
                        && entity.isAlive()
                        && entity.chunk == actorChunk
                        && actorChunk.getEntities().get(entity.getId()) == entity
                        && actorLevel.getEntity(entity.getId()) == entity;
            }
            return false;
        }

        boolean intact() {
            return snapshot.matches(inventory)
                    && routeMatches()
                    && cell.matches()
                    && cell.level().getBlockEntity(cell.block(cell.damage())) == null;
        }
    }

    private record Cell(Level level, int x, int y, int z, int layer, int damage, BaseFullChunk chunk) {

        BlockComposter block(int nextLevel) {
            BlockComposter block = new BlockComposter(nextLevel);
            block.level = level;
            block.x = x;
            block.y = y;
            block.z = z;
            block.layer = layer;
            return block;
        }

        boolean matches() {
            if (level.getChunkIfLoaded(x >> 4, z >> 4) != chunk
                    || chunk.getProvider() == null
                    || chunk.getProvider().getLevel() != level) {
                return false;
            }
            Block wanted = block(damage);
            Block actual = layer == 0 ? level.getBlock(wanted) : level.getBlock(wanted, layer);
            return actual != null && actual.getId() == Block.COMPOSTER && actual.getDamage() == damage;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Cell cell
                    && cell.level == level
                    && cell.x == x
                    && cell.y == y
                    && cell.z == z
                    && cell.layer == layer;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(level) * 31 + x * 17 + y * 13 + z * 7 + layer;
        }
    }
}
