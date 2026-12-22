package cn.nukkit.inventory.transaction;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.block.BlockID;
import cn.nukkit.event.inventory.InventoryClickEvent;
import cn.nukkit.event.inventory.InventoryTransactionEvent;
import cn.nukkit.inventory.Inventory;
import cn.nukkit.inventory.BaseInventory;
import cn.nukkit.inventory.DoubleChestInventory;
import cn.nukkit.inventory.BundleInventory;
import cn.nukkit.inventory.InventoryMutationGuard;
import cn.nukkit.inventory.PlayerUIComponent;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.inventory.ShulkerBoxInventory;
import cn.nukkit.inventory.transaction.action.*;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemDye;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.protocol.types.NetworkInventoryAction;

import java.util.*;
import java.util.regex.Pattern;

/**
 * @author CreeperFace
 */
public class InventoryTransaction {

    protected boolean invalid;
    protected boolean hasExecuted;

    protected Player source;

    protected Set<Inventory> inventories = new HashSet<>();

    protected List<InventoryAction> actions = new ArrayList<>();

    public InventoryTransaction(Player source, List<InventoryAction> actions) {
        this(source, actions, true);
    }

    public InventoryTransaction(Player source, List<InventoryAction> actions, boolean init) {
        if (init) {
            init(source, actions);
        }
    }

    protected void init(Player source, List<InventoryAction> actions) {
        //creationTime = System.currentTimeMillis();
        this.source = source;

        for (InventoryAction action : actions) {
            this.addAction(action);
        }
    }

    public Player getSource() {
        return source;
    }

    public long getCreationTime() {
        return 0; // unused
    }

    public Set<Inventory> getInventories() {
        return inventories;
    }

    public List<InventoryAction> getActionList() {
        return actions;
    }

    public Set<InventoryAction> getActions() {
        return new HashSet<>(actions);
    }

    public void addAction(InventoryAction action) {
        if (invalid) {
            Server.getInstance().getLogger().debug("Failed to add InventoryAction for " + source.getName() + ": previous run was marked as invalid");
            return;
        }

        if (action instanceof SlotChangeAction slotChangeAction) {
            Item targetItem = slotChangeAction.getTargetItem();
            Item sourceItem = slotChangeAction.getSourceItem();
            if (targetItem.getCount() > targetItem.getMaxStackSize() || sourceItem.getCount() > sourceItem.getMaxStackSize()) {
                invalid = true;
                Server.getInstance().getLogger().debug("Failed to add SlotChangeAction for " + source.getName() + ": illegal item stack size");
                return;
            }

            if (!slotChangeAction.getInventory().allowedToAdd(targetItem)) {
                invalid = true;
                Server.getInstance().getLogger().debug("Failed to add SlotChangeAction for " + source.getName() + ": " + slotChangeAction.getInventory().getName() + " inventory doesn't allow item " + targetItem.getId());
                return;
            }

            if (!source.isCreative()) {
                int slot = slotChangeAction.getSlot();
                if (slot == 36 || slot == 37 || slot == 38 || slot == 39) {
                    if (sourceItem.hasEnchantment(Enchantment.ID_BINDING_CURSE)) {
                        invalid = true;
                        Server.getInstance().getLogger().debug("Failed to add SlotChangeAction for " + source.getName() + ": armor has binding curse");
                        return;
                    }
                }
            }

            ListIterator<InventoryAction> iterator = this.actions.listIterator();

            while (iterator.hasNext()) {
                InventoryAction existingAction = iterator.next();
                if (existingAction instanceof SlotChangeAction existingSlotChangeAction) {
                    if (slotChangeAction.getInventory() instanceof ShulkerBoxInventory && (targetItem.getId() == BlockID.SHULKER_BOX || targetItem.getId() == BlockID.UNDYED_SHULKER_BOX)) {
                        invalid = true;
                        return;
                    }
                    if (!existingSlotChangeAction.getInventory().equals(slotChangeAction.getInventory())
                            || existingSlotChangeAction.getSlot() != slotChangeAction.getSlot()) {
                        continue;
                    }
                    Item existingSource = existingSlotChangeAction.getSourceItem();
                    Item existingTarget = existingSlotChangeAction.getTargetItem();
                    if (existingSlotChangeAction.getSlot() == slotChangeAction.getSlot() && slotChangeAction.getSourceItem().equals(existingTarget, existingTarget.hasMeta(), existingTarget.hasCompoundTag())) {
                        iterator.set(new SlotChangeAction(existingSlotChangeAction.getInventory(), existingSlotChangeAction.getSlot(), existingSlotChangeAction.getSourceItem(), slotChangeAction.getTargetItem()));
                        action.onAddToTransaction(this);
                        return;
                    } else if (existingSlotChangeAction.getSlot() == slotChangeAction.getSlot()
                            && slotChangeAction.getSourceItem().equals(existingSource, existingSource.hasMeta(), existingSource.hasCompoundTag())
                            && slotChangeAction.getTargetItem().equals(existingTarget, existingTarget.hasMeta(), existingTarget.hasCompoundTag())) {
                        existingSource.setCount(existingSource.getCount() + slotChangeAction.getSourceItem().getCount());
                        existingTarget.setCount(existingTarget.getCount() + slotChangeAction.getTargetItem().getCount());
                        iterator.set(new SlotChangeAction(existingSlotChangeAction.getInventory(), existingSlotChangeAction.getSlot(), existingSource, existingTarget));
                        return;
                    }
                }
            }
        }

        this.actions.add(action);
        action.onAddToTransaction(this);
    }

    /**
     * This method should not be used by plugins, it's used to add tracked inventories for InventoryActions
     * involving inventories.
     *
     * @param inventory to add
     */
    public void addInventory(Inventory inventory) {
        this.inventories.add(inventory);
    }

    /**
     * Replaces every executable occurrence of a pre-event workstation output.
     * Events are fired after the network action list is built, so changing only
     * the event item would otherwise leave the old clone to be delivered.
     * <p>
     * Handles exact delivery, split delivery across multiple destination slots,
     * and safe merges into stack-compatible slots. When an event-modified output
     * cannot merge safely into an existing stack or cannot be accounted for
     * unambiguously across delivery actions, leaves all actions untouched and
     * returns {@code null} so the caller rejects and resynchronizes the client.
     *
     * @return a detached authoritative output, or {@code null} when the event
     *         output is invalid or cannot be applied safely
     */
    protected final Item applyEventOutputToActions(Item originalOutput, Item eventOutput) {
        if (originalOutput == null || originalOutput.isNull()
                || eventOutput == null || eventOutput.isNull()) {
            return null;
        }
        Item authoritativeOutput = eventOutput.clone();
        int eventCount = authoritativeOutput.getCount();
        // 同一格的动作可能已合并。跨堆批次即使未经插件修改，也要逐格检查。
        // Actions for one slot can coalesce. Check every destination for batches larger than one stack.
        if (eventCount <= authoritativeOutput.getMaxStackSize() && authoritativeOutput.equalsExact(originalOutput)) {
            return authoritativeOutput;
        }

        int originalCount = originalOutput.getCount();
        boolean countChanged = eventCount != originalCount;

        List<InventoryAction> outputSources = new ArrayList<>();
        List<InventoryAction> deliveryActions = new ArrayList<>();
        List<Item> deliveryTargets = new ArrayList<>();
        int deliveredUnits = 0;

        for (InventoryAction action : this.actions) {
            if (isOutputSourceAction(action, originalOutput)) {
                outputSources.add(action);
                continue;
            }
            if (!(action instanceof SlotChangeAction || action instanceof DropItemAction)) {
                continue;
            }
            Item target = action.getTargetItem();
            if (target == null || target.isNull() || !target.equals(originalOutput, true, true)) {
                continue;
            }
            Item source = action.getSourceItem();
            boolean sourceMatchesOriginal = source != null && !source.isNull()
                    && source.equals(originalOutput, true, true);
            int existing = sourceMatchesOriginal ? source.getCount() : 0;
            int delta = target.getCount() - existing;
            if (delta <= 0) {
                continue;
            }
            if (sourceMatchesOriginal && !source.equals(authoritativeOutput, true, true)) {
                return null;
            }
            int added = countChanged ? eventCount : delta;
            if (added > authoritativeOutput.getMaxStackSize() - existing) {
                return null;
            }
            Item rewrittenTarget = authoritativeOutput.clone();
            rewrittenTarget.setCount(existing + added);
            deliveryActions.add(action);
            deliveryTargets.add(rewrittenTarget);
            deliveredUnits += delta;
        }

        if (countChanged && deliveryActions.size() != 1) {
            return null;
        }
        if (deliveredUnits != originalCount) {
            return null;
        }

        for (InventoryAction sourceAction : outputSources) {
            sourceAction.setSourceItem(authoritativeOutput.clone());
        }
        for (int i = 0; i < deliveryActions.size(); i++) {
            deliveryActions.get(i).setTargetItem(deliveryTargets.get(i));
        }
        return authoritativeOutput;
    }

    private static boolean isOutputSourceAction(InventoryAction action, Item originalOutput) {
        Item source = action.getSourceItem();
        if (source == null || source.isNull() || !source.equalsExact(originalOutput)) {
            return false;
        }
        if (action instanceof CraftingTakeResultAction) {
            return true;
        }
        if (action instanceof RepairItemAction repairAction) {
            return repairAction.getType() == NetworkInventoryAction.SOURCE_TYPE_ANVIL_RESULT;
        }
        if (action instanceof GrindstoneItemAction grindstoneAction) {
            return grindstoneAction.getType() == NetworkInventoryAction.SOURCE_TYPE_ANVIL_RESULT;
        }
        if (action instanceof EnchantingAction enchantingAction) {
            return enchantingAction.getType() == NetworkInventoryAction.SOURCE_TYPE_ENCHANT_OUTPUT;
        }
        if (action instanceof SmithingItemAction smithingAction) {
            return smithingAction.getType() == 2;
        }
        return action instanceof CreativeInventoryAction creativeAction
                && creativeAction.getActionType() == CreativeInventoryAction.TYPE_CREATE_ITEM
                && (action.getTargetItem() == null || action.getTargetItem().isNull());
    }

    private static final Pattern SHARED_TRIM_PATTERN = Pattern.compile("^minecraft:[a-z_]+_smithing_template$");
    // Preserve the protected instance field for already compiled plugin subclasses.
    protected final Pattern TRIM_PATTERN = SHARED_TRIM_PATTERN;

    protected boolean matchItems(boolean clientAuthTrim, boolean clientAuthLapis) {
        List<Item> haveItems = new ArrayList<>();
        List<Item> needItems = new ArrayList<>();

        for (InventoryAction action : this.actions) {
            if (action.getTargetItem().getId() != Item.AIR) {
                needItems.add(action.getTargetItem());
            }

            if (clientAuthTrim && action instanceof SlotChangeAction slotChangeAction) {
                slotChangeAction.setSmithingClientAuth(true);
            }

            if (!action.isValid(this.source)) {
                invalid = true;
                Server.getInstance().getLogger().debug("matchItems: action.isValid() failed for " + action);
                return false;
            }

            if (action.getSourceItem().getId() != Item.AIR) {
                haveItems.add(action.getSourceItem());
            }
        }

        for (Item needItem : new ArrayList<>(needItems)) {
            for (Item haveItem : new ArrayList<>(haveItems)) {
                if (needItem.equals(haveItem)) {
                    int amount = Math.min(haveItem.getCount(), needItem.getCount());
                    needItem.setCount(needItem.getCount() - amount);
                    haveItem.setCount(haveItem.getCount() - amount);
                    if (haveItem.getCount() == 0) {
                        haveItems.remove(haveItem);
                    }
                    if (needItem.getCount() == 0) {
                        needItems.remove(needItem);
                        break;
                    }
                }
            }
        }

        if (clientAuthLapis) {
            haveItems.removeIf(item -> item.getId() == Item.DYE && item.getDamage() == ItemDye.LAPIS_LAZULI);
        }

        if (clientAuthTrim) {
            needItems.removeIf(item -> TRIM_PATTERN.matcher(item.getNamespaceId()).matches() && item.getDamage() == 0 && item.getCount() <= 1);
        }

        if (!haveItems.isEmpty() || !needItems.isEmpty()) {
            Server.getInstance().getLogger().debug("matchItems failed: unmatched haveItems=" + haveItems + ", needItems=" + needItems);
        }

        return haveItems.isEmpty() && needItems.isEmpty();
    }

    protected void sendInventories() {
        if (this.getSource().protocol >= ProtocolInfo.v1_16_0) {
            for (InventoryAction action : this.actions) {
                if (action instanceof SlotChangeAction) {
                    SlotChangeAction sca = (SlotChangeAction) action;
                    sca.getInventory().sendSlot(sca.getSlot(), this.source);
                }
            }
        } else {
            for (Inventory inventory : this.inventories) {
                inventory.sendContents(this.source);
                if (inventory instanceof PlayerInventory) {
                    ((PlayerInventory) inventory).sendArmorContents(this.source);
                }
            }
        }
    }

    public boolean canExecute() {
        return matchItems(false, false) && !this.invalid && !this.actions.isEmpty();
    }

    protected boolean callExecuteEvent() {
        return callExecuteEvents(this);
    }

    public static boolean callExecuteEvents(InventoryTransaction transaction) {
        InventoryTransactionEvent ev = new InventoryTransactionEvent(transaction);
        transaction.source.getServer().getPluginManager().callEvent(ev);

        SlotChangeAction from = null;
        SlotChangeAction to = null;
        Player who = null;

        for (InventoryAction action : transaction.actions) {
            if (!(action instanceof SlotChangeAction)) {
                continue;
            }
            SlotChangeAction slotChange = (SlotChangeAction) action;

            if (slotChange.getInventory().getHolder() instanceof Player) {
                who = (Player) slotChange.getInventory().getHolder();
            }

            if (from == null) {
                from = slotChange;
            } else {
                to = slotChange;
            }
        }

        if (who != null && to != null) {
            if (from.getTargetItem().getCount() > from.getSourceItem().getCount()) {
                from = to;
            }

            InventoryClickEvent ev2 = new InventoryClickEvent(who, from.getInventory(), from.getSlot(), from.getSourceItem(), from.getTargetItem());
            transaction.source.getServer().getPluginManager().callEvent(ev2);

            if (ev2.isCancelled()) {
                return false;
            }
        }

        return !ev.isCancelled();
    }

    public boolean execute() {
        // Bound this atomic path to ordinary slot transfers; workstation/world actions have separate effects.
        if (this.getClass() == InventoryTransaction.class && !this.actions.isEmpty()
                && this.actions.stream().allMatch(action -> action.getClass() == SlotChangeAction.class
                && ((SlotChangeAction) action).getInventory() instanceof BaseInventory)) {
            return executeSlotTransfer();
        }
        if (this.hasExecuted() || !this.canExecute()) {
            this.sendInventories();
            return false;
        }


        if (!callExecuteEvent()) {
            this.sendInventories();
            return true;
        }

        for (InventoryAction action : this.actions) {
            if (!action.onPreExecute(this.source)) {
                this.sendInventories();
                return true;
            }
            if (action instanceof SlotChangeAction) {
                if (!source.isCreative()) {
                    int slot = ((SlotChangeAction) action).getSlot();
                    if (slot == 36 || slot == 37 || slot == 38 || slot == 39) {
                        if (action.getSourceItem().hasEnchantment(Enchantment.ID_BINDING_CURSE)) {
                            this.sendInventories();
                            return false;
                        }
                    }
                }
            }
        }

        for (InventoryAction action : this.actions) {
            if (action.execute(this.source)) {
                action.onExecuteSuccess(this.source);
            } else {
                action.onExecuteFail(this.source);
            }
        }

        this.hasExecuted = true;
        return true;
    }

    @SuppressWarnings("try") // Expected-write scopes enforce setters through the thread-local guard.
    private boolean executeSlotTransfer() {
        try (InventoryMutationGuard.Lease claim = InventoryMutationGuard.tryClaim(this.inventories)) {
            if (claim == null) return false;
            if (this.hasExecuted() || !this.canExecute()) {
                this.sendInventories();
                return false;
            }
            if (!this.callExecuteEvent()) {
                this.sendInventories();
                return true;
            }
            for (InventoryAction action : this.actions) {
                if (action.getClass() != SlotChangeAction.class
                        || !claim.contains(((SlotChangeAction) action).getInventory())
                        || !action.onPreExecute(this.source)) {
                    this.sendInventories();
                    return false;
                }
            }
            for (InventoryAction action : this.actions) {
                int slot = ((SlotChangeAction) action).getSlot();
                if (!this.source.isCreative() && slot >= 36 && slot <= 39
                        && action.getSourceItem().hasEnchantment(Enchantment.ID_BINDING_CURSE)) {
                    this.sendInventories();
                    return false;
                }
            }
            // A transaction callback may have changed either slot or its authored action.
            if (!this.canExecute()) {
                this.sendInventories();
                return false;
            }
            List<SlotChangeAction> writes = this.actions.stream().map(action -> (SlotChangeAction) action).toList();
            // A valid item stack can still exceed a container's smaller configured limit.
            // Reject before any setter can route excess into the world and defeat rollback.
            for (SlotChangeAction action : writes) {
                Item target = action.getTargetItem();
                if (!target.isNull() && (target.getCount() <= 0 || target.getCount()
                        > Math.min(action.getInventory().getMaxStackSize(), target.getMaxStackSize()))) {
                    this.sendInventories();
                    return false;
                }
            }
            Map<BaseInventory, Map<Integer, Item>> before = new IdentityHashMap<>();
            Map<SlotChangeAction, Item> expected = new IdentityHashMap<>();
            writes.forEach(action -> expected.put(action, action.getTargetItem()));
            for (SlotChangeAction action : writes) {
                captureSlotTransfer((BaseInventory) action.getInventory(), before);
            }
            try {
                for (SlotChangeAction action : writes) {
                    try (InventoryMutationGuard.WriteScope write = claim.expectWrite(action.getInventory(), action.getSlot(), expected.get(action))) {
                        if (!action.executeInventoryWrite(this.source)
                                || !acceptedSlotTarget(action, expected.get(action))) {
                            restoreSlotTransfer(before);
                            this.sendInventories();
                            return false;
                        }
                    }
                }
                // A later callback must not rewrite an earlier accepted half of the transfer.
                for (SlotChangeAction action : writes) {
                    if (!acceptedSlotTarget(action, expected.get(action))) {
                        restoreSlotTransfer(before);
                        this.sendInventories();
                        return false;
                    }
                }
            } catch (RuntimeException failure) {
                restoreSlotTransfer(before);
                try {
                    this.sendInventories();
                } catch (RuntimeException updateFailure) {
                    if (updateFailure != failure) failure.addSuppressed(updateFailure);
                }
                throw failure;
            }
            this.hasExecuted = true;
            for (SlotChangeAction action : writes) {
                action.onInventoryWriteCommitted(this.source);
                action.onExecuteSuccess(this.source);
            }
            return true;
        }
    }

    private static boolean acceptedSlotTarget(SlotChangeAction action, Item expected) {
        return InventoryMutationGuard.matchesTarget(action.getInventory().getItem(action.getSlot()), expected);
    }

    private static void captureSlotTransfer(BaseInventory inventory, Map<BaseInventory, Map<Integer, Item>> before) {
        if (inventory instanceof DoubleChestInventory chest) {
            captureSlotTransfer(chest.getLeftSide(), before);
            captureSlotTransfer(chest.getRightSide(), before);
        } else if (inventory instanceof PlayerUIComponent component) {
            captureSlotTransfer(component.getBackingInventory(), before);
        } else {
            before.computeIfAbsent(inventory, key -> {
                Map<Integer, Item> snapshot = new HashMap<>();
                key.slots.forEach((slot, stack) -> snapshot.put(slot, stack.clone()));
                return snapshot;
            });
        }
    }

    private static void restoreSlotTransfer(Map<BaseInventory, Map<Integer, Item>> before) {
        // Restoring a snapshot is not another grant: bypass cancellable setters and overflow routing.
        before.forEach((inventory, snapshot) -> {
            inventory.slots.clear();
            inventory.slots.putAll(snapshot);
        });
        // Bundle slots are mirrored into their holder's serialized item NBT.
        before.keySet().forEach(inventory -> {
            if (inventory instanceof BundleInventory bundle) bundle.getHolder().saveNBT();
        });
    }

    public boolean hasExecuted() {
        return this.hasExecuted;
    }

    public boolean checkForItemPart(List<InventoryAction> actions) {
        return false;
    }
}
