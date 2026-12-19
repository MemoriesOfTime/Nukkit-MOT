package cn.nukkit.inventory.request;

import cn.nukkit.Player;
import cn.nukkit.inventory.MultiRecipe;
import cn.nukkit.inventory.Recipe;
import cn.nukkit.item.Item;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CraftResultsDeprecatedAction;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ItemStackRequestActionType;

import java.util.List;

/**
 * Legacy craft results pathway. Modern clients still emit this for multi-output
 * recipes so the output is known before DESTROY actions run. We also use it to
 * suppress the default creative-destroy response for the subsequent DESTROY.
 */
public class CraftResultDeprecatedActionProcessor implements ItemStackRequestActionProcessor<CraftResultsDeprecatedAction> {

    public static final String MULTI_RESULTS_KEY = "multiResults";

    @Override
    public ItemStackRequestActionType getType() {
        return ItemStackRequestActionType.CRAFT_RESULTS_DEPRECATED;
    }

    @Override
    public ActionResponse handle(CraftResultsDeprecatedAction action, Player player, ItemStackRequestContext context) {
        Recipe recipe = context.get(CreateActionProcessor.RECIPE_DATA_KEY);
        if (!(recipe instanceof MultiRecipe)) {
            context.put(DestroyActionProcessor.NO_RESPONSE_DESTROY_KEY, true);
            return null;
        }

        // 此时材料可能已扣除，只能领取本次请求在事件后确认的产物。
        // The inputs may be gone by now. Publish the validated post-event output exactly once.
        Item primary = context.get(CraftRecipeActionProcessor.EVENT_AUTHORED_MULTI_OUTPUT_KEY);
        if (primary == null || context.has(MULTI_RESULTS_KEY)) {
            return context.error();
        }
        int times = context.get(CraftRecipeActionProcessor.TIMES_CRAFTED_KEY);
        Item output = primary.clone();
        output.setCount(output.getCount() * times);
        context.put(MULTI_RESULTS_KEY, List.of(output.clone()));
        return CraftRecipeActionProcessor.stageOutput(player, output, context);
    }
}
