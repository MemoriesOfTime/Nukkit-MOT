package cn.nukkit.inventory.transaction;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.event.inventory.CraftItemEvent;
import cn.nukkit.inventory.*;
import cn.nukkit.inventory.special.BookCloningRecipe;
import cn.nukkit.inventory.special.DecoratedPotRecipe;
import cn.nukkit.inventory.special.RepairItemRecipe;
import cn.nukkit.inventory.transaction.action.CraftingTakeResultAction;
import cn.nukkit.inventory.transaction.action.CraftingTransferMaterialAction;
import cn.nukkit.inventory.transaction.action.InventoryAction;
import cn.nukkit.inventory.transaction.action.SlotChangeAction;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBookWritten;
import cn.nukkit.network.protocol.ContainerClosePacket;
import cn.nukkit.network.protocol.types.ContainerIds;
import cn.nukkit.network.protocol.types.inventory.ContainerType;
import cn.nukkit.plugin.InternalPlugin;

import java.util.ArrayList;
import java.util.List;

/**
 * @author CreeperFace
 */
public class CraftingTransaction extends InventoryTransaction {

    protected int gridSize;

    protected List<Item> inputs;

    protected List<Item> secondaryOutputs;

    protected Item primaryOutput;

    protected CraftingRecipe recipe;

    private Recipe transactionRecipe;

    protected int craftingType;

    private boolean repairItemRecipe;
    private int repetitions = 1;

    public CraftingTransaction(Player source, List<InventoryAction> actions) {
        super(source, actions, false);

        this.craftingType = source.craftingType;
        this.gridSize = (source.getCraftingGrid() instanceof BigCraftingGrid) ? 3 : 2;
        this.inputs = new ArrayList<>();
        this.secondaryOutputs = new ArrayList<>();

        init(source, actions);
    }

    public void setInput(Item item) {
        if (inputs.size() < gridSize * gridSize) {
            for (Item existingInput : this.inputs) {
                if (existingInput.equals(item, item.hasMeta(), item.hasCompoundTag())) {
                    existingInput.setCount(existingInput.getCount() + item.getCount());
                    return;
                }
            }
            inputs.add(item.clone());
        } else {
            throw new RuntimeException("Input list is full can't add " + item);
        }
    }

    public List<Item> getInputList() {
        return inputs;
    }

    public void setExtraOutput(Item item) {
        if (secondaryOutputs.size() < gridSize * gridSize) {
            secondaryOutputs.add(item.clone());
        } else {
            throw new RuntimeException("Output list is full can't add " + item);
        }
    }

    public Item getPrimaryOutput() {
        return primaryOutput;
    }

    public void setPrimaryOutput(Item item) {
        if (item == null || item.isNull()) {
            throw new IllegalArgumentException("Primary result item must not be null or air");
        }
        if (primaryOutput == null) {
            primaryOutput = item.clone();
        } else if (!primaryOutput.equals(item, true, false) || primaryOutput.getCount() != item.getCount()) {
            throw new RuntimeException("Primary result item has already been set and does not match the current item (expected " + primaryOutput + ", got " + item + ')');
        } else {
            // Same item identity may still carry event-authored NBT.
            primaryOutput = item.clone();
        }
    }

    public CraftingRecipe getRecipe() {
        return recipe;
    }

    public Recipe getTransactionRecipe() {
        return this.transactionRecipe;
    }

    protected void setTransactionRecipe(Recipe recipe) {
        this.transactionRecipe = recipe;
        this.recipe = recipe instanceof CraftingRecipe ? (CraftingRecipe) recipe : null;
    }

    @Override
    public boolean canExecute() {
        this.repairItemRecipe = false;
        this.repetitions = 1;
        CraftingManager manager = source.getServer().getCraftingManager();
        Recipe recipe = manager.matchRecipe(this.inputs, this.primaryOutput, this.secondaryOutputs);
        boolean pot = DecoratedPotRecipe.isBaseRecipe(recipe);
        if (recipe instanceof CraftingRecipe matched) {
            // matchRecipe 也会尝试单次配方。旧版上报的是总产量，需要按对应次数核对实际消耗。
            // matchRecipe also tries a single craft. Check the debits against the entire reported batch.
            Item unit = matched.getResult();
            if (unit == null || unit.isNull() || primaryOutput.getCount() % unit.getCount() != 0) {
                return false;
            }
            int times = primaryOutput.getCount() / unit.getCount();
            if (times > 1 && !matched.matchItems(inputs, secondaryOutputs, times)) {
                return false;
            }
            this.repetitions = times;
        } else {
            MultiRecipe multiRecipe = manager.getMultiRecipe(this.source, this.getPrimaryOutput(), this.getInputList());
            if (multiRecipe != null) {
                pot = multiRecipe instanceof DecoratedPotRecipe;
                this.repairItemRecipe = multiRecipe instanceof RepairItemRecipe;
                recipe = multiRecipe.toRecipe(this.getPrimaryOutput(), this.getInputList());
                // Multi-recipe output is rebuilt authoritatively by the server, overriding the client NBT (#798).
                if (recipe == null || !hasValidRemainders(multiRecipe, recipe) || !applyAuthoritativeOutput(recipe.getResult())) {
                    return false;
                }
            }
        }
        if (pot) {
            if (!hasValidPotDebits()) {
                return false;
            }
            this.repetitions = primaryOutput.getCount();
        }
        if (recipe != null && this.primaryOutput != null && !this.hasValidOutputNbt(recipe)) {
            source.getServer().getLogger().debug("Rejecting crafted output with unexpected NBT: " + this.primaryOutput);
            return false;
        }
        this.setTransactionRecipe(recipe);
        return this.getTransactionRecipe() != null && super.canExecute();
    }

    private boolean hasValidPotDebits() {
        CraftingGrid grid = source.getCraftingGrid();
        if (!(grid instanceof BigCraftingGrid) || !DecoratedPotRecipe.matchesGrid(grid, primaryOutput)) {
            return false;
        }
        // 同种材料在 inputs 中已合并，必须核对工作台每一面的实际扣料。
        boolean[] debited = new boolean[grid.getSize()];
        int sides = 0;
        for (InventoryAction action : actions) {
            if (!(action instanceof SlotChangeAction change)) {
                continue;
            }
            int slot = change.getSlot();
            if (change.getInventory() == source.getUIInventory()) {
                slot -= BigCraftingGrid.UI_OFFSET;
                if (slot < 0 || slot >= grid.getSize()) {
                    continue;
                }
            } else if (change.getInventory() != grid) {
                continue;
            }
            if (slot < 0 || slot >= grid.getSize() || slot % 2 == 0 || debited[slot]) {
                return false;
            }
            Item before = change.getSourceItem();
            Item after = change.getTargetItem();
            if (!after.isNull() && !before.equals(after, true, true)
                    || before.getCount() - (after.isNull() ? 0 : after.getCount()) != primaryOutput.getCount()) {
                return false;
            }
            debited[slot] = true;
            sides++;
        }
        return sides == 4;
    }

    private boolean hasValidRemainders(MultiRecipe multiRecipe, Recipe resolved) {
        if (multiRecipe instanceof BookCloningRecipe) {
            // 原书的输入和返还会在物品平衡检查中抵消，须额外确认玩家确实持有原书。
            // The template and its return cancel out in the balance check. Verify possession separately.
            return secondaryOutputs.size() == 1 && secondaryOutputs.get(0) instanceof ItemBookWritten original
                    && inputs.stream().anyMatch(original::equalsExact)
                    && (source.getCraftingGrid().contains(original) || source.getInventory().contains(original));
        }
        if (resolved instanceof CraftingRecipe crafting && !crafting.getExtraResults().isEmpty()) {
            return crafting.matchItems(inputs, secondaryOutputs);
        }
        return secondaryOutputs.isEmpty();
    }

    private boolean hasValidOutputNbt(Recipe recipe) {
        Item expected = recipe.getResult();
        if (recipe instanceof UserDataShapelessRecipe) {
            UserDataShapelessRecipe.applyInputNbt(expected, this.inputs);
            return this.primaryOutput.equals(expected, expected.hasMeta(), true);
        }
        return !this.primaryOutput.hasCompoundTag() || expected.hasCompoundTag();
    }

    /**
     * Replaces the client-authored output with the server-rebuilt one, covering primaryOutput,
     * parsed result actions and inventory targets so that authoritative NBT lands
     * in the player's inventory.
     */
    boolean applyAuthoritativeOutput(Item authoritativeOutput) {
        Item rewritten = applyEventOutputToActions(this.primaryOutput, authoritativeOutput);
        if (rewritten == null) {
            return false;
        }
        this.primaryOutput = rewritten;
        return true;
    }

    @Override
    protected boolean callExecuteEvent() {
        Item originalOutput = this.primaryOutput == null ? null : this.primaryOutput.clone();
        boolean preserveRepairMetadata = this.repairItemRecipe;
        List<Item> originalInputs = preserveRepairMetadata
                ? this.inputs.stream().map(Item::clone).toList() : List.of();

        CraftItemEvent ev = new CraftItemEvent(this, repetitions);
        this.source.getServer().getPluginManager().callEvent(ev);
        if (ev.isCancelled() || preserveRepairMetadata
                && !RepairItemRecipe.preservesInputMetadata(this.primaryOutput, originalInputs)) {
            return false;
        }
        Item rewritten = applyEventOutputToActions(originalOutput, this.primaryOutput);
        if (rewritten == null) {
            return false;
        }
        this.primaryOutput = rewritten;
        return true;
    }

    @Override
    protected void sendInventories() {
        super.sendInventories();

        if (source.craftingType == Player.CRAFTING_SMALL) {
            return; // Already closed
        }

        /*
         * TODO: HACK!
         * we can't resend the contents of the crafting window, so we force the client to close it instead.
         * So people don't whine about messy desync issues when someone cancels CraftItemEvent, or when a crafting
         * transaction goes wrong.
         */
        source.getServer().getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE, () -> {
            if (source.isOnline() && source.isAlive()) {
                ContainerClosePacket pk = new ContainerClosePacket();
                pk.windowId = ContainerIds.NONE;
                pk.wasServerInitiated = true;
                pk.type = ContainerType.NONE;
                source.dataPacket(pk);
            }
        }, 10);

        this.source.resetCraftingGridType();
    }

    @Override
    public boolean execute() {
        boolean handled = super.execute();
        if (handled && hasExecuted()) {
            awardCraftingAchievement(source, this.primaryOutput);
        }
        return handled;
    }

    /**
     * 仅在合成成功结算后调用，供事务与旧版独立结算路径共享成就规则。
     * Shares achievement rules between transaction and legacy paths after successful settlement.
     */
    public static void awardCraftingAchievement(Player source, Item result) {
        switch (result.getId()) {
            case Item.CRAFTING_TABLE -> source.awardAchievement("buildWorkBench");
            case Item.WOODEN_PICKAXE -> source.awardAchievement("buildPickaxe");
            case Item.FURNACE -> source.awardAchievement("buildFurnace");
            case Item.WOODEN_HOE -> source.awardAchievement("buildHoe");
            case Item.BREAD -> source.awardAchievement("makeBread");
            case Item.CAKE -> source.awardAchievement("bakeCake");
            case Item.STONE_PICKAXE, Item.GOLDEN_PICKAXE,
                Item.IRON_PICKAXE, Item.DIAMOND_PICKAXE -> source.awardAchievement("buildBetterPickaxe");
            case Item.WOODEN_SWORD -> source.awardAchievement("buildSword");
            case Item.DIAMOND -> source.awardAchievement("diamond");
        }
    }

    @Override
    public boolean checkForItemPart(List<InventoryAction> actions) {
        for (InventoryAction action : actions) {
            if (action instanceof SlotChangeAction slotChangeAction) {
                if (slotChangeAction.getInventory().getType() == InventoryType.UI) {
                    if (slotChangeAction.getSlot() == 50) {
                        if (!slotChangeAction.getSourceItem().equals(slotChangeAction.getTargetItem())) {
                            return true;
                        } else {
                            Server.getInstance().getLogger().debug("Source equals target");
                            return false;
                        }
                    } else {
                        Server.getInstance().getLogger().debug("Invalid slot: " + slotChangeAction.getSlot());
                        return false;
                    }
                } else {
                    Server.getInstance().getLogger().debug("Invalid action type: " + slotChangeAction.getInventory().getType());
                    return false;
                }
            } else {
                Server.getInstance().getLogger().debug("SlotChangeAction expected, got " + action);
                return false;
            }
        }
        Server.getInstance().getLogger().debug("No actions on the list");
        return false;
    }

    @Override
    public void addAction(InventoryAction action) {
        // 一批合成只有一个总产量，拆堆只会产生多条目标槽位变更。
        // A batch has one total result even when delivery spans multiple slots.
        if (action instanceof CraftingTakeResultAction && primaryOutput != null) {
            this.invalid = true;
            return;
        }
        if (!(action instanceof CraftingTakeResultAction || action instanceof CraftingTransferMaterialAction || action instanceof SlotChangeAction)) {
            this.invalid = true;
            Server.getInstance().getLogger().debug("Failed to add InventoryAction for " + source.getName() + ": unexpected action in crafting transaction: " + action);
            return;
        }
        super.addAction(action);
    }
}
