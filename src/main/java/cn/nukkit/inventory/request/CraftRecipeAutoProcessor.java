package cn.nukkit.inventory.request;

import cn.nukkit.Player;
import cn.nukkit.inventory.*;
import cn.nukkit.inventory.special.DecoratedPotRecipe;
import cn.nukkit.inventory.special.RepairItemRecipe;
import cn.nukkit.inventory.transaction.ItemStackRequestCraftingTransaction;
import cn.nukkit.item.Item;
import cn.nukkit.network.protocol.types.inventory.descriptor.ItemDescriptorWithCount;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.AutoCraftRecipeAction;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ConsumeAction;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ItemStackRequestAction;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ItemStackRequestActionType;
import lombok.extern.log4j.Log4j2;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Auto-craft variant of CraftRecipeAction (triggered by shift-click on recipe
 * book). Unlike CRAFT_RECIPE, the client ships the concrete ingredient
 * descriptors it intends to consume, so the server validates against the
 * resolved recipe and the follow-up CONSUME chain.
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>)
 */
@Log4j2
public class CraftRecipeAutoProcessor implements ItemStackRequestActionProcessor<AutoCraftRecipeAction> {

    public static final String TIMES_CRAFTED_KEY = CraftRecipeActionProcessor.TIMES_CRAFTED_KEY;

    @Override
    public ItemStackRequestActionType getType() {
        return ItemStackRequestActionType.CRAFT_RECIPE_AUTO;
    }

    @Override
    public ActionResponse handle(AutoCraftRecipeAction action, Player player, ItemStackRequestContext context) {
        if (!CraftRecipeActionProcessor.reserveRecipe(context, action)) {
            return context.error();
        }
        Recipe recipe = player.getServer().getCraftingManager().getRecipeByNetworkId(action.getRecipeNetworkId());
        if (recipe == null) {
            return context.error();
        }
        if (DecoratedPotRecipe.isBaseRecipe(recipe) && CraftRecipeActionProcessor.getActiveCraftingGrid(player).getSize() != 9) {
            return context.error();
        }

        List<ItemDescriptorWithCount> ingredients = action.getIngredients();
        if (ingredients == null) {
            ingredients = List.of();
        }
        int requestedTimes = action.getTimesCrafted() > 0
                ? action.getTimesCrafted()
                : action.getNumberOfRequestedCrafts();
        int times = Math.max(1, requestedTimes);
        context.put(CreateActionProcessor.RECIPE_DATA_KEY, recipe);
        context.put(TIMES_CRAFTED_KEY, times);
        if (recipe instanceof StonecutterRecipe stonecutter) {
            return CraftRecipeActionProcessor.handleStonecutter(player, stonecutter, context);
        }

        List<ConsumeAction> consumeActions = findAllConsumeActions(
                context.getItemStackRequest().getActions(), context.getCurrentActionIndex() + 1);
        List<Item> consumedItems = collectConsumedItems(player, consumeActions, context);
        Item recipeResult = recipe instanceof MultiRecipe ? null : recipe.getResult();
        if (recipe instanceof UserDataShapelessRecipe) {
            if (consumedItems == null) {
                return context.error();
            }
            UserDataShapelessRecipe.applyInputNbt(recipeResult, consumedItems);
        }
        if (recipeResult != null) {
            List<Item> eventItems = ingredients.stream()
                    .map(CraftRecipeAutoProcessor::toEventItem)
                    .filter(item -> item != null && !item.isNull())
                    .toList();
            recipeResult = CraftRecipeActionProcessor.fireCraftItemEvent(
                    new ItemStackRequestCraftingTransaction(player, eventItems, recipeResult, recipe), eventItems, times);
            if (recipeResult == null) {
                return context.error();
            }
        }

        long requiredActions = ingredients.stream().filter(item -> item != null && item.getCount() > 0).count();
        boolean pot = recipe instanceof DecoratedPotRecipe;
        if (!pot && consumeActions.size() < requiredActions) {
            log.warn("{}: auto-craft consume action count mismatch. expected={} actual={}",
                    player.getName(), requiredActions, consumeActions.size());
            return context.error();
        }
        if (consumedItems == null) {
            return context.error();
        }
        if (!validateConsumePlan(ingredients, consumedItems, 1)
                && (!(recipe instanceof CraftingRecipe || pot) || times <= 1
                || !validateConsumePlan(ingredients, consumedItems, times))) {
            return context.error();
        }

        if (recipe instanceof MultiRecipe multiRecipe) {
            if (multiRecipe instanceof RepairItemRecipe && times != 1) {
                return context.error();
            }
            return CraftRecipeActionProcessor.prepareMultiRecipe(player, context, consumedItems);
        }

        if (recipeResult == null || recipeResult.isNull()) {
            return null;
        }
        if (!validateAutoCraftingRecipe(player, consumedItems, context)) {
            return context.error();
        }
        return CraftRecipeActionProcessor.stageCraftResult(player, recipeResult, context);
    }

    static List<ConsumeAction> findAllConsumeActions(ItemStackRequestAction[] actions, int startIndex) {
        List<ConsumeAction> found = new ArrayList<>();
        for (int i = startIndex; i < actions.length; i++) {
            if (actions[i] instanceof ConsumeAction consume) {
                found.add(consume);
            }
        }
        return found;
    }

    private static Item toEventItem(ItemDescriptorWithCount ingredient) {
        if (ingredient == null || ingredient.getDescriptor() == null) {
            return Item.get(Item.AIR);
        }
        Item item = ingredient.getDescriptor().toItem();
        if (item != null && !item.isNull() && ingredient.getCount() > 0) {
            item.setCount(ingredient.getCount());
        }
        return item;
    }

    static List<Item> collectConsumedItems(Player player, List<ConsumeAction> consumeActions, ItemStackRequestContext context) {
        Map<ConsumeAction, Item> captured = context.get(ConsumeActionProcessor.EXPECTED_INPUTS_KEY);
        if (captured != null) {
            return consumeActions.stream().map(captured::get).toList();
        }
        List<Item> actual = new ArrayList<>(consumeActions.size());
        var expected = new IdentityHashMap<ConsumeAction, Item>(consumeActions.size());
        for (ConsumeAction consume : consumeActions) {
            if (consume.getCount() <= 0) {
                return null;
            }
            var source = consume.getSource();
            if (source == null) {
                return null;
            }
            var inventory = NetworkMapping.getInventory(player, source.getContainer(), source.getDynamicId());
            if (inventory == null) {
                return null;
            }
            int slot = NetworkMapping.toInternalSlot(source.getContainer(), source.getSlot());
            Item item = inventory.getItem(slot);
            if (item.isNull() || item.getCount() < consume.getCount()) {
                return null;
            }
            if (hasStackNetworkIdMismatch(item.getStackNetId(), source.getStackNetworkId())) {
                return null;
            }
            item.setCount(consume.getCount());
            actual.add(item);
            expected.put(consume, item);
        }
        context.put(ConsumeActionProcessor.EXPECTED_INPUTS_KEY, expected);
        return actual;
    }

    private static boolean validateConsumePlan(List<ItemDescriptorWithCount> ingredients,
                                               List<Item> consumedItems, int multiplier) {
        List<Item> actual = cloneItems(consumedItems);
        for (ItemDescriptorWithCount ingredient : ingredients) {
            if (ingredient == null || ingredient.getDescriptor() == null || ingredient.getCount() <= 0) {
                continue;
            }
            // Newer clients describe one recipe; CONSUME contains the full craft count.
            // Keep the already-total form compatible, but require exact coverage in both forms.
            long required = (long) ingredient.getCount() * multiplier;
            if (required > Integer.MAX_VALUE) {
                return false;
            }
            int remaining = (int) required;
            for (Item actualItem : new ArrayList<>(actual)) {
                if (!matchesDescriptor(ingredient, actualItem)) {
                    continue;
                }
                int amount = Math.min(actualItem.getCount(), remaining);
                actualItem.setCount(actualItem.getCount() - amount);
                remaining -= amount;
                if (actualItem.getCount() == 0) {
                    actual.remove(actualItem);
                }
                if (remaining == 0) {
                    break;
                }
            }
            if (remaining > 0) {
                return false;
            }
        }
        return actual.isEmpty();
    }

    private static boolean matchesDescriptor(ItemDescriptorWithCount ingredient, Item item) {
        if (item == null || item.isNull()) {
            return false;
        }
        if (ingredient.getDescriptor().match(item)) {
            return true;
        }
        Item expected = ingredient.getDescriptor().toItem();
        return expected != null
                && !expected.isNull()
                && expected.equals(item, expected.hasMeta(), expected.hasCompoundTag());
    }

    private static boolean validateAutoCraftingRecipe(Player player, List<Item> consumedItems, ItemStackRequestContext context) {
        Recipe recipe = context.get(CreateActionProcessor.RECIPE_DATA_KEY);
        if (!(recipe instanceof CraftingRecipe craftingRecipe)) {
            return false;
        }

        int times = context.get(TIMES_CRAFTED_KEY);
        List<Item> inputs = cloneItems(consumedItems);
        Item primaryOutput = craftingRecipe.getResult().clone();
        primaryOutput.setCount(primaryOutput.getCount() * times);
        List<Item> extraOutputs = CraftRecipeActionProcessor.scaleItems(craftingRecipe.getExtraResults(), times);
        // CraftingManager also tries an unscaled match, so check the exact debit quantities first.
        if (!craftingRecipe.matchItems(inputs, extraOutputs, times)) {
            return false;
        }
        return player.getServer().getCraftingManager().matchRecipe(inputs, primaryOutput, extraOutputs) == recipe;
    }

    static List<Item> cloneItems(List<Item> items) {
        List<Item> cloned = new ArrayList<>(items.size());
        for (Item item : items) {
            if (item != null && !item.isNull()) {
                cloned.add(item.clone());
            }
        }
        return cloned;
    }

    private static boolean hasStackNetworkIdMismatch(int serverNetId, int clientNetId) {
        return serverNetId > 0 && clientNetId > 0 && serverNetId != clientNetId;
    }
}
