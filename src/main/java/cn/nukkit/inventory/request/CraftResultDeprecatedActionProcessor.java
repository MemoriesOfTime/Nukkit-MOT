package cn.nukkit.inventory.request;

import cn.nukkit.Player;
import cn.nukkit.inventory.MultiRecipe;
import cn.nukkit.inventory.PlayerUIComponent;
import cn.nukkit.inventory.Recipe;
import cn.nukkit.item.Item;
import cn.nukkit.network.protocol.types.inventory.ContainerSlotType;
import cn.nukkit.network.protocol.types.inventory.FullContainerName;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CraftResultsDeprecatedAction;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ItemStackRequestActionType;
import cn.nukkit.network.protocol.types.inventory.itemstack.response.ItemStackResponseContainer;
import cn.nukkit.network.protocol.types.inventory.itemstack.response.ItemStackResponseSlot;

import java.util.List;

/**
 * Legacy craft results pathway. Modern clients still emit this for multi-output
 * recipes so the output is known before DESTROY actions run. We also use it to
 * suppress the default creative-destroy response for the subsequent DESTROY.
 */
public class CraftResultDeprecatedActionProcessor implements ItemStackRequestActionProcessor<CraftResultsDeprecatedAction> {

    public static final String MULTI_RESULTS_KEY = "multiResults";
    public static final String DEPRECATED_STAGED_NET_ID_KEY = "deprecatedStagedNetId";
    public static final String DEPRECATED_STAGED_COUNT_KEY = "deprecatedStagedCount";

    @Override
    public ItemStackRequestActionType getType() {
        return ItemStackRequestActionType.CRAFT_RESULTS_DEPRECATED;
    }

    @Override
    public ActionResponse handle(CraftResultsDeprecatedAction action, Player player, ItemStackRequestContext context) {
        Recipe recipe = context.get(CreateActionProcessor.RECIPE_DATA_KEY);
        if (recipe instanceof MultiRecipe multiRecipe) {
            if (context.has(MULTI_RESULTS_KEY)) {
                return context.error();
            }
            Item[] results = action.getResultItems();
            if (results == null || results.length == 0 || results[0] == null || results[0].isNull()) {
                return context.error();
            }
            Item singleOutput = results[0].clone();
            Integer times = context.get(CraftRecipeActionProcessor.TIMES_CRAFTED_KEY);
            int effectiveTimes = times == null ? 1 : times;
            if (effectiveTimes <= 0) {
                return context.error();
            }
            Integer validatedTimes = context.get(CraftRecipeActionProcessor.VALIDATED_MULTI_TIMES_KEY);
            if (effectiveTimes != 1 && (validatedTimes == null || validatedTimes != effectiveTimes)) {
                return context.error();
            }
            List<Item> validatedInputs = context.get(CraftRecipeActionProcessor.VALIDATED_MULTI_INPUTS_KEY);
            if (validatedInputs != null) {
                if (!multiRecipe.canExecute(player, singleOutput.clone(), validatedInputs)) {
                    return context.error();
                }
            } else {
                if (effectiveTimes != 1 || !CraftRecipeActionProcessor.validateCraftingRecipe(player, recipe, singleOutput, 1)) {
                    return context.error();
                }
            }
            Item eventOutput = context.get(CraftRecipeActionProcessor.EVENT_AUTHORED_MULTI_OUTPUT_KEY);
            if (eventOutput == null || eventOutput.isNull() || eventOutput.getCount() <= 0) {
                return context.error();
            }
            long totalCount = (long) eventOutput.getCount() * effectiveTimes;
            if (totalCount <= 0 || totalCount > eventOutput.getMaxStackSize()) {
                return context.error();
            }
            Item output = eventOutput.clone();
            output.setCount((int) totalCount);
            context.put(MULTI_RESULTS_KEY, List.of(output.clone()));
            output.autoAssignStackNetworkId();
            player.getUIInventory().setItem(PlayerUIComponent.CREATED_ITEM_OUTPUT_UI_SLOT, output, false);
            context.put(DEPRECATED_STAGED_NET_ID_KEY, output.getStackNetId());
            context.put(DEPRECATED_STAGED_COUNT_KEY, output.getCount());
            ItemStackResponseSlot slot = new ItemStackResponseSlot(
                    PlayerUIComponent.CREATED_ITEM_OUTPUT_UI_SLOT,
                    PlayerUIComponent.CREATED_ITEM_OUTPUT_UI_SLOT,
                    output.getCount(), output.getStackNetId(),
                    output.hasCustomName() ? output.getCustomName() : "",
                    ItemStackRequestActionProcessor.durabilityCorrection(output), ""
            );
            return context.success(List.of(new ItemStackResponseContainer(
                    ContainerSlotType.CREATED_OUTPUT,
                    List.of(slot),
                    new FullContainerName(ContainerSlotType.CREATED_OUTPUT, null)
            )));
        }
        context.put(DestroyActionProcessor.NO_RESPONSE_DESTROY_KEY, true);
        return null;
    }
}
