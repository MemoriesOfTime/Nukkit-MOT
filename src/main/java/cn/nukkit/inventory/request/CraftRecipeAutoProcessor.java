package cn.nukkit.inventory.request;

import cn.nukkit.Player;
import cn.nukkit.event.inventory.CraftItemEvent;
import cn.nukkit.inventory.*;
import cn.nukkit.inventory.special.RepairItemRecipe;
import cn.nukkit.inventory.transaction.CraftingTransaction;
import cn.nukkit.inventory.transaction.ItemStackRequestCraftingTransaction;
import cn.nukkit.item.Item;
import cn.nukkit.network.protocol.types.inventory.ContainerSlotType;
import cn.nukkit.network.protocol.types.inventory.FullContainerName;
import cn.nukkit.network.protocol.types.inventory.descriptor.ItemDescriptorWithCount;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.*;
import cn.nukkit.network.protocol.types.inventory.itemstack.response.ItemStackResponseContainer;
import cn.nukkit.network.protocol.types.inventory.itemstack.response.ItemStackResponseSlot;
import lombok.extern.log4j.Log4j2;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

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

    public static final String TIMES_CRAFTED_KEY = "timesCrafted";
    static final String AUTO_CRAFT_INPUTS_KEY = "autoCraftInputs";

    @Override
    public ItemStackRequestActionType getType() {
        return ItemStackRequestActionType.CRAFT_RECIPE_AUTO;
    }

    @Override
    public ActionResponse handle(AutoCraftRecipeAction action, Player player, ItemStackRequestContext context) {
        Recipe recipe = player.getServer().getCraftingManager().getRecipeByNetworkId(action.getRecipeNetworkId());
        if (recipe == null) {
            return context.error();
        }

        List<ItemDescriptorWithCount> ingredients = action.getIngredients();
        if (ingredients == null) {
            ingredients = List.of();
        }
        List<Item> eventItems = ingredients.stream()
                .map(CraftRecipeAutoProcessor::toEventItem)
                .filter(item -> item != null && !item.isNull())
                .toList();

        int requestedTimes = action.getTimesCrafted() > 0
                ? action.getTimesCrafted()
                : action.getNumberOfRequestedCrafts();
        int times = Math.max(1, requestedTimes);

        // MultiRecipe output is dynamic and is handled after the client result is
        // server-validated below. Never expose a null primary output to listeners.
        Item recipeResult = recipe instanceof MultiRecipe ? null : recipe.getResult();
        if (recipeResult != null) {
            if (recipe instanceof UserDataShapelessRecipe) {
                CraftRecipeActionProcessor.applyInputNbt(
                        recipeResult,
                        peekConsumedItems(player, context));
            }
            recipeResult = fireCraftItemEvent(player, eventItems, recipe, recipeResult, times);
            if (recipeResult == null) {
                return context.error();
            }
        }

        context.put(CraftRecipeActionProcessor.RECIPE_NET_ID_KEY, action.getRecipeNetworkId());
        context.put(CreateActionProcessor.RECIPE_DATA_KEY, recipe);
        context.put(TIMES_CRAFTED_KEY, times);

        int consumeActionCountNeeded = 0;
        for (ItemDescriptorWithCount ingredient : ingredients) {
            if (ingredient != null && ingredient.getCount() > 0) {
                consumeActionCountNeeded++;
            }
        }
        List<ConsumeAction> consumeActions = findAllConsumeActions(
                context.getItemStackRequest().getActions(),
                context.getCurrentActionIndex() + 1);
        if (consumeActions.size() < consumeActionCountNeeded) {
            log.warn("{}: auto-craft consume action count mismatch. expected={} actual={}",
                    player.getName(), consumeActionCountNeeded, consumeActions.size());
            return context.error();
        }

        List<Item> consumedItems = collectConsumedItems(player, consumeActions);
        if (consumedItems == null) {
            return context.error();
        }
        if (!validateConsumePlan(ingredients, consumedItems, 1)) {
            if (!(recipe instanceof CraftingRecipe) || times <= 1
                    || !validateConsumePlan(ingredients, consumedItems, times)) {
                return context.error();
            }

        }

        if (recipe instanceof MultiRecipe multiRecipe) {
            if (multiRecipe instanceof RepairItemRecipe && times != 1) {
                return context.error();
            }
            context.put(CraftRecipeActionProcessor.TIMES_CRAFTED_KEY, times);
            CraftResultsDeprecatedAction resultsAction = findCraftResultsAction(
                    context.getItemStackRequest().getActions(), context.getCurrentActionIndex() + 1);
            if (resultsAction == null || resultsAction.getResultItems() == null || resultsAction.getResultItems().length == 0) {
                return context.error();
            }
            Item output = resultsAction.getResultItems()[0];
            if (output == null || output.isNull()
                    || !validateAutoCraftingRecipe(player, multiRecipe, output, 1, consumedItems)) {
                return context.error();
            }
            Item authoritativeOutput = fireCraftItemEvent(player, consumedItems, recipe, output, times);
            if (authoritativeOutput == null) {
                return context.error();
            }
            context.put(CraftRecipeActionProcessor.EVENT_AUTHORED_MULTI_OUTPUT_KEY, authoritativeOutput);
            context.put(AUTO_CRAFT_INPUTS_KEY, cloneItems(consumedItems));
            context.put(CraftResultDeprecatedActionProcessor.MULTI_RESULTS_KEY, List.of(authoritativeOutput.clone()));
            return context.success();
        }

        // recipeResult 已在上方事件快照处计算
        if (recipeResult == null || recipeResult.isNull()) {
            return null;
        }
        if (!validateAutoCraftingRecipe(player, recipe, recipeResult, times, consumedItems)) {
            return context.error();
        }

        if (recipe instanceof CraftingRecipe multiOutput && !multiOutput.getExtraResults().isEmpty()) {
            if (times != 1) {
                log.debug("{}: rejected multi-output auto-craft with timesCrafted={}",
                        player.getName(), times);
                return context.error();
            }
            List<Item> outputs = CraftRecipeActionProcessor.scaleItems(multiOutput.getAllResults(), times);
            Item authoritativePrimary = recipeResult.clone();
            authoritativePrimary.setCount(authoritativePrimary.getCount() * times);
            outputs.set(0, authoritativePrimary);
            context.put(CreateActionProcessor.RECIPE_OUTPUTS_KEY, outputs);
            context.put(CreateActionProcessor.CREATED_SLOTS_KEY, new HashSet<>());
            return context.success();
        }

        Item output = recipeResult.clone();
        output.setCount(output.getCount() * times);
        output.autoAssignStackNetworkId();
        player.getUIInventory().setItem(PlayerUIComponent.CREATED_ITEM_OUTPUT_UI_SLOT, output, false);

        ItemStackResponseSlot responseSlot = new ItemStackResponseSlot(
                PlayerUIComponent.CREATED_ITEM_OUTPUT_UI_SLOT,
                PlayerUIComponent.CREATED_ITEM_OUTPUT_UI_SLOT,
                output.getCount(), output.getStackNetId(),
                output.hasCustomName() ? output.getCustomName() : "",
                ItemStackRequestActionProcessor.durabilityCorrection(output), ""
        );
        return context.success(List.of(new ItemStackResponseContainer(
                ContainerSlotType.CREATED_OUTPUT,
                List.of(responseSlot),
                new FullContainerName(ContainerSlotType.CREATED_OUTPUT, null)
        )));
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

    private static CraftResultsDeprecatedAction findCraftResultsAction(ItemStackRequestAction[] actions, int startIndex) {
        for (int i = startIndex; i < actions.length; i++) {
            if (actions[i] instanceof CraftResultsDeprecatedAction craftResults) {
                return craftResults;
            }
        }
        return null;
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

    private static List<Item> collectConsumedItems(Player player, List<ConsumeAction> consumeActions) {
        List<Item> actual = new ArrayList<>();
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
            Item consumed = item.clone();
            consumed.setCount(consume.getCount());
            actual.add(consumed);
        }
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

    private static Item fireCraftItemEvent(
            Player player, List<Item> inputs, Recipe recipe, Item output, int repetitions) {
        if (output == null || output.isNull()) {
            return null;
        }
        CraftingTransaction snapshot = new ItemStackRequestCraftingTransaction(
                player, inputs, output, recipe);
        CraftItemEvent craftEvent = new CraftItemEvent(snapshot, repetitions);
        player.getServer().getPluginManager().callEvent(craftEvent);
        if (craftEvent.isCancelled()) {
            return null;
        }
        Item eventOutput = snapshot.getPrimaryOutput();
        if (recipe instanceof RepairItemRecipe
                && !RepairItemRecipe.preservesInputMetadata(eventOutput, inputs)) {
            return null;
        }
        return eventOutput == null || eventOutput.isNull() ? null : eventOutput.clone();
    }

    private static List<Item> peekConsumedItems(Player player, ItemStackRequestContext context) {
        List<ConsumeAction> consumeActions = findAllConsumeActions(
                context.getItemStackRequest().getActions(),
                context.getCurrentActionIndex() + 1);
        List<Item> items = new ArrayList<>(consumeActions.size());
        for (ConsumeAction consume : consumeActions) {
            if (consume.getCount() <= 0 || consume.getSource() == null) {
                continue;
            }
            var source = consume.getSource();
            var inventory = NetworkMapping.getInventory(player, source.getContainer(), source.getDynamicId());
            if (inventory == null) {
                continue;
            }
            int slot = NetworkMapping.toInternalSlot(source.getContainer(), source.getSlot());
            Item item = inventory.getItem(slot);
            if (item != null && !item.isNull()) {
                items.add(item.clone());
            }
        }
        return items;
    }

    static boolean validateAutoCraftingRecipe(Player player, Recipe recipe, Item output, int multiplier, List<Item> consumedItems) {
        List<Item> inputs = cloneItems(consumedItems);
        if (recipe instanceof MultiRecipe multiRecipe) {
            return multiRecipe.canExecute(player, output.clone(), inputs);
        }
        if (!(recipe instanceof CraftingRecipe craftingRecipe)) {
            return true;
        }

        Item primaryOutput = output.clone();
        primaryOutput.setCount(primaryOutput.getCount() * Math.max(1, multiplier));
        List<Item> extraOutputs = CraftRecipeActionProcessor.scaleItems(craftingRecipe.getExtraResults(), Math.max(1, multiplier));
        // These inputs are actual debit quantities, not whole inventory stacks.
        // Matching them unchanged rejects surplus items before any consume action runs.
        // CraftingManager also tries an unscaled recipe match, so enforce this request's
        // exact multiplier independently before allowing it to select the recipe.
        if (!craftingRecipe.matchItems(inputs, extraOutputs, Math.max(1, multiplier))) {
            return false;
        }
        Recipe matched = player.getServer().getCraftingManager().matchRecipe(inputs, primaryOutput, extraOutputs);
        return matched == recipe;
    }

    private static List<Item> cloneItems(List<Item> items) {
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
