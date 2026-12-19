package cn.nukkit.inventory.request;

import cn.nukkit.Player;
import cn.nukkit.inventory.MultiRecipe;
import cn.nukkit.inventory.PlayerUIComponent;
import cn.nukkit.inventory.Recipe;
import cn.nukkit.item.Item;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CreateAction;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ItemStackRequestActionType;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * CreateAction is sent by the client for multi-output recipes to pick a specific
 * result slot (firework star variants, banner patterns) and to collect recipe
 * leftovers such as the empty buckets returned when milk is used to craft a cake.
 * Resolves the recipe cached by CraftRecipeAction and writes the chosen result
 * into CREATED_OUTPUT.
 * <p>
 * 客户端按 SAI 契约先发 Consume 清空合成格再发 Create，因此这里不得重读合成格做配方
 * 校验（CraftRecipeAction 已对完整格子校验过）；改为限制每个输出下标仅能 Create 一次。
 */
public class CreateActionProcessor implements ItemStackRequestActionProcessor<CreateAction> {

    public static final String RECIPE_DATA_KEY = "recipe";
    /** 多输出配方暂存的完整输出（主产物+副产物） */
    public static final String RECIPE_OUTPUTS_KEY = "recipeOutputs";
    /** 本请求内已被 Create 的输出下标，防止重复 Create+Place 复制产物 */
    public static final String CREATED_SLOTS_KEY = "createdSlots";

    @Override
    public ItemStackRequestActionType getType() {
        return ItemStackRequestActionType.CREATE;
    }

    @Override
    public ActionResponse handle(CreateAction action, Player player, ItemStackRequestContext context) {
        Recipe recipe = context.get(RECIPE_DATA_KEY);
        List<Item> results = context.get(RECIPE_OUTPUTS_KEY);
        int slot = action.getSlot();
        if (recipe == null || slot < 0 || slot >= (results == null ? 1 : results.size())) {
            return context.error();
        }

        Set<Integer> createdSlots = context.get(CREATED_SLOTS_KEY);
        if (createdSlots == null) {
            createdSlots = new HashSet<>();
            context.put(CREATED_SLOTS_KEY, createdSlots);
        }
        if (!createdSlots.add(slot)) {
            return context.error();
        }

        if (results == null) {
            // 单产物已写入输出格。部分客户端还会发送 Create(0)，不能再次填充已领取的产物。
            // Some clients confirm a staged single result with Create(0). Never refill a claimed result.
            Item staged = player.getUIInventory().getItem(PlayerUIComponent.CREATED_ITEM_OUTPUT_UI_SLOT);
            if (recipe instanceof MultiRecipe) {
                List<Item> dynamic = context.get(CraftResultDeprecatedActionProcessor.MULTI_RESULTS_KEY);
                return dynamic != null && dynamic.get(0).equalsExact(staged) ? context.success() : context.error();
            }
            return staged.isNull() ? context.error() : context.success();
        }
        return CraftRecipeActionProcessor.stageOutput(player, results.get(slot).clone(), context);
    }
}
