package cn.nukkit.inventory.request;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.entity.passive.EntityVillager;
import cn.nukkit.event.inventory.CraftItemEvent;
import cn.nukkit.event.inventory.EnchantItemEvent;
import cn.nukkit.event.inventory.SmithingTableEvent;
import cn.nukkit.event.inventory.StonecutterItemEvent;
import cn.nukkit.inventory.*;
import cn.nukkit.inventory.special.DecoratedPotRecipe;
import cn.nukkit.inventory.special.FireworkRecipe;
import cn.nukkit.inventory.special.RepairItemRecipe;
import cn.nukkit.inventory.transaction.CraftingTransaction;
import cn.nukkit.inventory.transaction.ItemStackRequestCraftingTransaction;
import cn.nukkit.item.Item;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.CraftingDataPacket;
import cn.nukkit.network.protocol.PlayerEnchantOptionsPacket;
import cn.nukkit.network.protocol.types.inventory.ContainerSlotType;
import cn.nukkit.network.protocol.types.inventory.FullContainerName;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.*;
import cn.nukkit.network.protocol.types.inventory.itemstack.response.ItemStackResponseContainer;
import cn.nukkit.network.protocol.types.inventory.itemstack.response.ItemStackResponseSlot;
import cn.nukkit.utils.TradeRecipeBuildUtils;
import lombok.extern.log4j.Log4j2;

import java.util.*;

/**
 * Resolves the recipe referenced by a CraftRecipeAction and dispatches to one of
 * three branches depending on the network id range:
 * <ul>
 *     <li>{@code >= ENCH_RECIPEID}: enchantment option from
 *     {@link PlayerEnchantOptionsPacket#RECIPE_MAP}</li>
 *     <li>{@code >= TRADE_RECIPEID}: villager trade from
 *     {@link TradeRecipeBuildUtils#RECIPE_MAP}</li>
 *     <li>otherwise: regular crafting recipe in
 *     {@link cn.nukkit.inventory.CraftingManager}</li>
 * </ul>
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>)
 */
@Log4j2
public class CraftRecipeActionProcessor implements ItemStackRequestActionProcessor<CraftRecipeAction> {

    public static final String RECIPE_NET_ID_KEY = "recipeNetId";
    public static final String ENCH_RECIPE_KEY = "enchRecipe";
    public static final String TIMES_CRAFTED_KEY = "timesCrafted";
    public static final String EVENT_AUTHORED_MULTI_OUTPUT_KEY = "eventAuthoredMultiOutput";
    private static final String WORKSTATION_RECIPE_KEY = "paidWorkstationRecipe";

    // 配方与工作站共用后续的整组扣料，同一请求只能结算一次。
    // All recipe and workstation actions share the remaining debits in this request.
    static boolean reserveRecipe(ItemStackRequestContext context, ItemStackRequestAction action) {
        if (context.has(RECIPE_NET_ID_KEY) || context.has(WORKSTATION_RECIPE_KEY)) {
            return false;
        }
        if (action instanceof RecipeItemStackRequestAction recipe) {
            context.put(RECIPE_NET_ID_KEY, recipe.getRecipeNetworkId());
        } else {
            context.put(WORKSTATION_RECIPE_KEY, Boolean.TRUE);
        }
        return true;
    }

    @Override
    public ItemStackRequestActionType getType() {
        return ItemStackRequestActionType.CRAFT_RECIPE;
    }

    @Override
    public ActionResponse handle(CraftRecipeAction action, Player player, ItemStackRequestContext context) {
        if (!reserveRecipe(context, action)) {
            return context.error();
        }
        int recipeNetId = action.getRecipeNetworkId();

        // TRADE_RECIPEID (0x20000000) > ENCH_RECIPEID (0x10000000); dispatch in
        // descending order so a trade id does not get mistaken for an enchant id.
        if (recipeNetId >= TradeRecipeBuildUtils.TRADE_RECIPEID) {
            return handleTrade(action, player, context);
        }
        if (recipeNetId >= PlayerEnchantOptionsPacket.ENCH_RECIPEID) {
            return handleEnchant(action, player, context);
        }
        if (recipeNetId == CraftingDataPacket.SMITHING_ARMOR_TRIM_NETWORK_ID) {
            return handleSmithingTrim(player, context);
        }

        Recipe recipe = player.getServer().getCraftingManager().getRecipeByNetworkId(recipeNetId);
        if (recipe == null) {
            return context.error();
        }

        context.put(CreateActionProcessor.RECIPE_DATA_KEY, recipe);
        int times = Math.max(1, action.getNumberOfRequestedCrafts());
        context.put(TIMES_CRAFTED_KEY, times);
        if (recipe instanceof StonecutterRecipe stonecutterRecipe) {
            return handleStonecutter(player, stonecutterRecipe, context);
        }
        if (recipe instanceof MultiRecipe multiRecipe) {
            if (multiRecipe instanceof RepairItemRecipe && action.getNumberOfRequestedCrafts() != 1) {
                return context.error();
            }
            return prepareMultiRecipe(player, context, null);
        }

        Item recipeResult = recipe.getResult();
        if (DecoratedPotRecipe.isBaseRecipe(recipe)) {
            List<Item> consumed = collectGridConsumes(player, context);
            if (consumed == null || !DecoratedPotRecipe.matchesGrid(getActiveCraftingGrid(player), recipeResult)
                    || consumed.stream().anyMatch(item -> item.getCount() != times)) {
                return context.error();
            }
        } else if (recipe instanceof UserDataShapelessRecipe) {
            List<Item> consumed = collectGridConsumes(player, context);
            if (consumed == null) {
                return context.error();
            }
            UserDataShapelessRecipe.applyInputNbt(recipeResult, consumed);
        }
        if (recipeResult != null) {
            List<Item> inputs = collectCraftingInputList(player);
            recipeResult = fireCraftItemEvent(
                    new ItemStackRequestCraftingTransaction(player, inputs, recipeResult, recipe), inputs, times);
            if (recipeResult == null) {
                return context.error();
            }
        }

        // Smithing dispatch: trim recipes delegate to the inventory's trim logic;
        // transform recipes preserve the equipment's NBT onto the result.
        if (recipe instanceof SmithingTrimRecipe) {
            return handleSmithingTrim(player, context);
        }
        if (recipe instanceof SmithingTransformRecipe smithingTransform) {
            return handleSmithingUpgrade(smithingTransform, player, context);
        }

        if (recipeResult == null || recipeResult.isNull()) {
            return null;
        }
        if (recipe instanceof CraftingRecipe crafting && (!validateCraftingRecipe(player, crafting, times)
                || !validateExpectedConsumePlan(player, scaleItems(crafting.getIngredientsAggregate(), times), context))) {
            return context.error();
        }

        return stageCraftResult(player, recipeResult, context);
    }

    static ActionResponse stageCraftResult(Player player, Item primary, ItemStackRequestContext context) {
        int times = context.get(TIMES_CRAFTED_KEY);
        Recipe recipe = context.get(CreateActionProcessor.RECIPE_DATA_KEY);
        if (recipe instanceof CraftingRecipe crafting && !crafting.getExtraResults().isEmpty()) {
            if (times != 1) {
                return context.error();
            }
            List<Item> outputs = scaleItems(crafting.getAllResults(), 1);
            outputs.set(0, primary.clone());
            context.put(CreateActionProcessor.RECIPE_OUTPUTS_KEY, outputs);
            return context.success();
        }

        Item output = primary.clone();
        if (output.getCount() > output.getMaxStackSize() / times) {
            return context.error();
        }
        output.setCount(output.getCount() * times);
        return stageOutput(player, output, context);
    }

    static ActionResponse stageOutput(Player player, Item output, ItemStackRequestContext context) {
        output.autoAssignStackNetworkId();
        if (!player.getUIInventory().setItem(PlayerUIComponent.CREATED_ITEM_OUTPUT_UI_SLOT, output, false)) {
            return context.error();
        }
        return buildCreatedOutputResponse(context, output);
    }

    private ActionResponse handleEnchant(CraftRecipeAction action, Player player, ItemStackRequestContext context) {
        Inventory inventory = player.getTopWindow().orElse(null);
        if (!(inventory instanceof EnchantInventory enchantInventory)) {
            return context.error();
        }
        if (!enchantInventory.hasPublishedOption(action.getRecipeNetworkId())) {
            log.warn("{}: enchant recipe netId {} is not published for the current window",
                    player.getName(), action.getRecipeNetworkId());
            return context.error();
        }
        PlayerEnchantOptionsPacket.EnchantOptionData option =
                PlayerEnchantOptionsPacket.RECIPE_MAP.get(action.getRecipeNetworkId());
        if (option == null) {
            log.warn("{}: unknown enchant recipe netId {}", player.getName(), action.getRecipeNetworkId());
            return context.error();
        }
        Item first = enchantInventory.getInputSlot();
        if (first.isNull()) {
            return context.error();
        }
        int cost = option.getPrimarySlot() + 1;
        if (!player.isCreative()) {
            if (player.getExperienceLevel() < cost || player.getExperienceLevel() < option.getMinLevel()) {
                return context.error();
            }
            Item reagent = enchantInventory.getReagentSlot();
            if (reagent.isNull() || reagent.getCount() < cost || !reagent.equals(Item.get(Item.DYE, 4), true, false)) {
                return context.error();
            }
            List<Item> expectedConsumes = new ArrayList<>(2);
            addExpectedConsumeItem(expectedConsumes, first, 1);
            addExpectedConsumeItem(expectedConsumes, reagent, cost);
            if (!validateExpectedConsumePlan(player, expectedConsumes, context)) {
                return context.error();
            }
        }

        Item output = buildEnchantOutput(first, option);
        if (output == null) {
            return context.error();
        }

        EnchantItemEvent event = new EnchantItemEvent(enchantInventory, first.clone(), output, cost, player);
        Server.getInstance().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return context.error();
        }

        Item finalOutput = event.getNewItem();
        if (finalOutput == null || finalOutput.isNull()) {
            return context.error();
        }
        int finalCost = event.getXpCost();
        if (finalCost < 0 || !player.isCreative() && finalCost > player.getExperienceLevel()) {
            return context.error();
        }

        // 网易客户端只预测后续扣料和取物，额外返回附魔产物格会触发预测断言。
        // NetEase predicts only the later Consume and Place actions. Echoing CREATED_OUTPUT triggers an assertion.
        if (!player.getUIInventory().setItem(PlayerUIComponent.CREATED_ITEM_OUTPUT_UI_SLOT, finalOutput, false)) {
            return context.error();
        }
        if (!player.isCreative()) {
            context.onCommit(() -> player.setExperience(player.getExperience(), player.getExperienceLevel() - finalCost));
        }
        context.onCommit(() -> enchantInventory.releasePublishedOption(action.getRecipeNetworkId()));
        context.put(ENCH_RECIPE_KEY, true);

        return null;
    }

    private static Item buildEnchantOutput(Item input, PlayerEnchantOptionsPacket.EnchantOptionData option) {
        List<Enchantment> enchantments = new ArrayList<>();
        for (PlayerEnchantOptionsPacket.EnchantData data : option.getEnchants0()) {
            Enchantment enchantment = Enchantment.getEnchantment(data.getType());
            if (enchantment == null) {
                continue;
            }
            if (enchantment.isTreasure() || enchantment.isCurse()
                    || input.getId() != Item.BOOK && !enchantment.canEnchant(input)) {
                return null;
            }
            enchantments.add(enchantment.setLevel(data.getLevel()));
        }
        Item output = input.getId() == Item.BOOK ? Item.get(Item.ENCHANTED_BOOK) : input.clone();
        output.setCount(1);
        if (!enchantments.isEmpty()) {
            output.addEnchantment(enchantments.toArray(Enchantment.EMPTY_ARRAY));
        }
        return output.autoAssignStackNetworkId();
    }

    static ActionResponse prepareMultiRecipe(Player player, ItemStackRequestContext context, List<Item> autoInputs) {
        MultiRecipe recipe = context.get(CreateActionProcessor.RECIPE_DATA_KEY);
        int times = context.get(TIMES_CRAFTED_KEY);
        CraftResultsDeprecatedAction results = findCraftResultsAction(
                context.getItemStackRequest().getActions(), context.getCurrentActionIndex() + 1);
        if (results == null || results.getResultItems() == null || results.getResultItems().length == 0) {
            return context.error();
        }
        Item reported = results.getResultItems()[0];
        List<Item> consumed = autoInputs == null ? collectGridConsumes(player, context) : autoInputs;
        if (reported == null || reported.isNull() || consumed == null || consumed.isEmpty()) {
            return context.error();
        }
        List<Item> inputs = autoInputs == null ? collectCraftingInputList(player) : autoInputs;
        var snapshot = new ItemStackRequestCraftingTransaction(player, inputs, null, recipe);
        if (recipe instanceof FireworkRecipe) {
            if (autoInputs != null) {
                consumed = fireworkSlots(snapshot.getInputList(), times);
            } else if (consumed.stream().anyMatch(item -> item.getCount() != times)) {
                return context.error();
            }
        }
        if (recipe instanceof DecoratedPotRecipe) {
            CraftingGrid grid = getActiveCraftingGrid(player);
            if (reported.getCount() != 1 || grid.getSize() != 9) {
                return context.error();
            }
            if (autoInputs != null) {
                // 配方书可从任意多个背包格扣料，相同材料合并后再生成配方。
                consumed = snapshot.getInputList();
            } else if (!DecoratedPotRecipe.matchesGrid(grid, reported) || consumed.stream().anyMatch(item -> item.getCount() != times)) {
                return context.error();
            }
        } else if (consumed.isEmpty() || !recipe.canExecute(player, reported.clone(), CraftRecipeAutoProcessor.cloneItems(consumed))) {
            return context.error();
        }
        // 保留动态配方对整批产量的校验，避免插件收到材料不足的批量请求。
        // Validate the full yield against the same debits before notifying listeners.
        if (times > 1 || recipe instanceof DecoratedPotRecipe) {
            Item batch = reported.clone();
            if (batch.getCount() > batch.getMaxStackSize() / times) {
                return context.error();
            }
            batch.setCount(batch.getCount() * times);
            if (!recipe.canExecute(player, batch, CraftRecipeAutoProcessor.cloneItems(consumed))) {
                return context.error();
            }
        }
        // 和旧版事务一样先重建产物，再允许插件修改；事件仍携带注册的原配方。
        // Rebuild before plugins edit the result, keeping the registered recipe on the event.
        Recipe resolved = recipe.toRecipe(reported.clone(), CraftRecipeAutoProcessor.cloneItems(consumed));
        Item output = resolved == null ? null : resolved.getResult();
        if (output == null || output.isNull() || output.getCount() > output.getMaxStackSize() / times) {
            return context.error();
        }
        snapshot.setPrimaryOutput(output);
        Item eventOutput = fireCraftItemEvent(snapshot, inputs, times);
        if (eventOutput == null || eventOutput.getCount() > eventOutput.getMaxStackSize() / times) {
            return context.error();
        }
        context.put(EVENT_AUTHORED_MULTI_OUTPUT_KEY, eventOutput);
        return context.success();
    }

    // 配方书按背包堆扣料，烟花按合成格数计算飞行时间和爆炸效果。
    // Auto-craft debits inventory stacks, but firework flight and explosions depend on grid slots.
    private static List<Item> fireworkSlots(List<Item> totals, int times) {
        List<Item> slots = new ArrayList<>();
        for (Item total : totals) {
            int count = total.getCount() / times;
            if (total.getCount() % times != 0 || count > 9 - slots.size()) {
                return List.of();
            }
            Item ingredient = total.clone();
            ingredient.setCount(times);
            slots.addAll(Collections.nCopies(count, ingredient));
        }
        return slots;
    }

    static Item fireCraftItemEvent(CraftingTransaction snapshot, List<Item> originalInputs, int repetitions) {
        if (snapshot.getPrimaryOutput() == null) {
            return null;
        }
        CraftItemEvent craftEvent = new CraftItemEvent(snapshot, repetitions);
        snapshot.getSource().getServer().getPluginManager().callEvent(craftEvent);
        if (craftEvent.isCancelled()) {
            return null;
        }
        Item eventOutput = snapshot.getPrimaryOutput();
        if (snapshot.getTransactionRecipe() instanceof RepairItemRecipe
                && !RepairItemRecipe.preservesInputMetadata(eventOutput, originalInputs)) {
            return null;
        }
        return eventOutput == null || eventOutput.isNull() ? null : eventOutput.clone();
    }

    private ActionResponse handleTrade(CraftRecipeAction action, Player player, ItemStackRequestContext context) {
        Optional<Inventory> topWindow = player.getTopWindow();
        if (topWindow.isEmpty() || !(topWindow.get() instanceof TradeInventory tradeInventory)) {
            return context.error();
        }
        CompoundTag recipe = tradeInventory.getAssignedRecipe(action.getRecipeNetworkId());
        if (recipe == null) {
            log.warn("{}: trade recipe netId {} is not assigned to the current villager",
                    player.getName(), action.getRecipeNetworkId());
            return context.error();
        }
        int times = Math.max(1, action.getNumberOfRequestedCrafts());
        int maxUses = recipe.contains("maxUses") ? recipe.getInt("maxUses") : Integer.MAX_VALUE;
        int uses = recipe.contains("uses") ? recipe.getInt("uses") : 0;
        if (uses + times > maxUses) {
            return context.error();
        }

        Item buyA = tradeInventory.getUnclonedItem(0);
        Item buyB = tradeInventory.getUnclonedItem(1);
        boolean hasBuyA = recipe.contains("buyA");
        boolean hasBuyB = recipe.contains("buyB");

        if (hasBuyA && checkTrade(recipe.getCompound("buyA"), buyA, times)) {
            return context.error();
        }
        if (hasBuyB && checkTrade(recipe.getCompound("buyB"), buyB, times)) {
            return context.error();
        }

        List<Item> expectedConsumes = new ArrayList<>(2);
        if (hasBuyA) {
            addExpectedTradeConsumeItem(expectedConsumes, recipe.getCompound("buyA"), times);
        }
        if (hasBuyB) {
            addExpectedTradeConsumeItem(expectedConsumes, recipe.getCompound("buyB"), times);
        }
        if (!validateExpectedConsumePlan(player, expectedConsumes, context)) {
            return context.error();
        }

        Item output = NBTIO.getItemHelper(recipe.getCompound("sell"));
        if (output == null || output.isNull()) {
            return context.error();
        }
        output.setCount(output.getCount() * times);
        output.autoAssignStackNetworkId();
        player.getUIInventory().setItem(PlayerUIComponent.CREATED_ITEM_OUTPUT_UI_SLOT, output, false);

        int rewardExp = recipe.contains("rewardExp") ? recipe.getInt("rewardExp") : 0;
        EntityVillager villager = tradeInventory.getHolder();
        int traderExp = recipe.contains("traderExp") ? recipe.getInt("traderExp") : 0;
        context.onCommit(() -> {
            recipe.putInt("uses", uses + times);
            if (rewardExp > 0) {
                player.getLevel().dropExpOrb(player, rewardExp * times);
            }
            if (villager != null) {
                villager.namedTag.putBoolean("traded", true);
                if (traderExp > 0) {
                    villager.addExperience(traderExp * times);
                }
            }
        });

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

    private boolean checkTrade(CompoundTag expected, Item actual, int multiplier) {
        if (actual == null || actual.isNull()) {
            return true;
        }
        int required = Math.max(expected.getByte("Count") * Math.max(1, multiplier), 1);
        if (actual.getCount() < required) {
            return true;
        }
        String expectedName = expected.getString("Name");
        String actualName = actual.getNamespaceId();
        if (expectedName != null && !expectedName.isEmpty() && !expectedName.equals(actualName)) {
            return true;
        }
        if (expected.contains("Damage") && expected.getShort("Damage") != actual.getDamage()) {
            return true;
        }
        if (expected.contains("tag")) {
            CompoundTag expectedTag = expected.getCompound("tag");
            CompoundTag actualTag = actual.getNamedTag();
            if (actualTag == null || !expectedTag.equals(actualTag)) {
                return true;
            }
        }
        return false;
    }

    private static void addExpectedTradeConsumeItem(List<Item> expectedConsumes, CompoundTag tag, int times) {
        Item item = NBTIO.getItemHelper(tag);
        if (item == null || item.isNull()) {
            return;
        }
        addExpectedConsumeItem(expectedConsumes, item, Math.max(1, item.getCount()) * Math.max(1, times));
    }

    static List<Item> collectCraftingInputList(Player player) {
        CraftingGrid grid = getActiveCraftingGrid(player);
        int size = grid.getSize();
        List<Item> items = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            Item item = grid.getUnclonedItem(i);
            if (item != null && !item.isNull()) {
                items.add(item.clone());
            }
        }
        return items;
    }

    static CraftingGrid getActiveCraftingGrid(Player player) {
        Inventory top = player.getTopWindow().orElse(null);
        if (top instanceof CraftingGrid openGrid) {
            return openGrid;
        }
        CraftingGrid grid = player.getCraftingGrid();
        return grid != null ? grid : player.getUIInventory().getCraftingGrid();
    }

    static boolean validateCraftingRecipe(Player player, CraftingRecipe craftingRecipe, int times) {
        // 配方匹配使用注册模板，避免插件对产物 NBT 的修改干扰批量匹配。
        // Match the registered template so listener edits to the delivered NBT cannot change the recipe.
        Item primaryOutput = craftingRecipe.getResult().clone();
        primaryOutput.setCount(primaryOutput.getCount() * times);
        List<Item> extraOutputs = scaleItems(craftingRecipe.getExtraResults(), times);
        List<Item> cappedInputs = capInputsToIngredients(
                collectCraftingInputList(player), craftingRecipe.getIngredientsAggregate(), times);
        Recipe matched = player.getServer().getCraftingManager().matchRecipe(cappedInputs, primaryOutput, extraOutputs);
        if (matched == craftingRecipe) {
            return true;
        }
        // 兜底：插件若绕过去重注册了重复配方，matchRecipe 返回的实例与 client 所选不同；
        // 此时按输出、副产物、材料聚合做内容等价比较，等价即放行。
        // <p>Fallback: accept a content-equivalent recipe when matchRecipe returns a different instance.
        if (matched instanceof CraftingRecipe matchedCR
                && matchedCR.getResult().equals(craftingRecipe.getResult())
                && matchedCR.getIngredientsAggregate().equals(craftingRecipe.getIngredientsAggregate())
                && matchedCR.getExtraResults().equals(craftingRecipe.getExtraResults())) {
            log.debug("{}: accepted content-equivalent recipe (client recipeId={}, server matched recipeId={})",
                    player.getName(), craftingRecipe.getRecipeId(), matchedCR.getRecipeId());
            return true;
        }
        log.debug("{}: crafting recipe validation failed, no match for client-selected recipe (recipeId={})",
                player.getName(), craftingRecipe.getRecipeId());
        return false;
    }


    /**
     * 将合成格物品数量封顶到"配方材料×multiplier",使 matchItemList 的严格相等匹配在玩家放入整堆材料时仍成立。
     * <p>
     * Caps grid item counts at "ingredient×multiplier" so matchItemList's exact-equality match holds even with full stacks.
     */
    static List<Item> capInputsToIngredients(List<Item> inputs, List<Item> ingredientsAggregate, int multiplier) {
        List<Item> need = new ArrayList<>();
        for (Item ingredient : ingredientsAggregate) {
            if (ingredient == null || ingredient.isNull()) {
                continue;
            }
            Item clone = ingredient.clone();
            clone.setCount(clone.getCount() * multiplier);
            need.add(clone);
        }
        List<Item> capped = new ArrayList<>(inputs.size());
        for (Item input : inputs) {
            if (input == null || input.isNull()) {
                continue;
            }
            Item clone = input.clone();
            int allowed = 0;
            for (Item n : need) {
                if (n.getCount() > 0 && n.equals(clone, n.hasMeta(), n.hasCompoundTag())) {
                    int take = Math.min(n.getCount(), clone.getCount());
                    allowed += take;
                    n.setCount(n.getCount() - take);
                }
            }
            if (allowed <= 0) {
                // 配额耗尽或配方不需要此材料:跳过,否则总量超标会让 matchItemList 失败。
                continue;
            }
            clone.setCount(Math.min(clone.getCount(), allowed));
            capped.add(clone);
        }
        return capped;
    }

    static List<Item> scaleItems(List<Item> items, int multiplier) {
        List<Item> scaled = new ArrayList<>(items.size());
        for (Item item : items) {
            if (item == null || item.isNull()) {
                continue;
            }
            Item clone = item.clone();
            clone.setCount(clone.getCount() * multiplier);
            scaled.add(clone);
        }
        return scaled;
    }

    private static List<Item> collectGridConsumes(Player player, ItemStackRequestContext context) {
        CraftingGrid grid = getActiveCraftingGrid(player);
        Set<Integer> occupiedSlots = new HashSet<>();
        for (int slot = 0; slot < grid.getSize(); slot++) {
            Item item = grid.getUnclonedItem(slot);
            if (item != null && !item.isNull()) {
                occupiedSlots.add(slot);
            }
        }
        List<ConsumeAction> consumeActions = CraftRecipeAutoProcessor.findAllConsumeActions(
                context.getItemStackRequest().getActions(),
                context.getCurrentActionIndex() + 1);
        if (occupiedSlots.isEmpty() || consumeActions.size() != occupiedSlots.size()) {
            return null;
        }

        for (ConsumeAction consume : consumeActions) {
            var source = consume.getSource();
            if (source == null || NetworkMapping.getInventory(player, source.getContainer(), source.getDynamicId()) != grid
                    || !occupiedSlots.remove(NetworkMapping.toInternalSlot(source.getContainer(), source.getSlot()))) {
                return null;
            }
        }
        return CraftRecipeAutoProcessor.collectConsumedItems(player, consumeActions, context);
    }

    static void addExpectedConsumeItem(List<Item> expected, Item item, int count) {
        if (item == null || item.isNull() || count <= 0) {
            return;
        }
        Item expectedItem = item.clone();
        expectedItem.setCount(count);
        expected.add(expectedItem);
    }

    static boolean validateExpectedConsumePlan(Player player, List<Item> expected, ItemStackRequestContext context) {
        List<Item> expectedConsumes = CraftRecipeAutoProcessor.cloneItems(expected);
        if (expectedConsumes.isEmpty()) {
            return true;
        }

        List<ConsumeAction> consumeActions = CraftRecipeAutoProcessor.findAllConsumeActions(
                context.getItemStackRequest().getActions(),
                context.getCurrentActionIndex() + 1);

        List<Item> actual = CraftRecipeAutoProcessor.collectConsumedItems(player, consumeActions, context);
        return actual != null && Recipe.matchItemList(CraftRecipeAutoProcessor.cloneItems(actual), expectedConsumes);
    }

    private static CraftResultsDeprecatedAction findCraftResultsAction(ItemStackRequestAction[] actions, int startIndex) {
        for (int i = startIndex; i < actions.length; i++) {
            if (actions[i] instanceof CraftResultsDeprecatedAction craftResults) {
                return craftResults;
            }
        }
        return null;
    }

    /**
     * Handles Smithing "transform" recipes (e.g. Netherite upgrade). The result
     * inherits the original equipment's NBT (enchantments, custom name,
     * durability) while switching to the recipe's result item type.
     */
    private ActionResponse handleSmithingUpgrade(SmithingTransformRecipe recipe, Player player, ItemStackRequestContext context) {
        Inventory inventory = player.getTopWindow().orElse(null);
        if (!(inventory instanceof SmithingInventory smithingInventory)) {
            return context.error();
        }
        Item equipment = smithingInventory.getEquipment();
        Item ingredient = smithingInventory.getIngredient();
        Item template = smithingInventory.getTemplate();
        SmithingRecipe matchedRecipe = player.getServer().getCraftingManager()
                .matchSmithingRecipe(new ArrayList<>(List.of(equipment, ingredient, template)));
        if (matchedRecipe != recipe) {
            return context.error();
        }
        Item result = recipe.getFinalResult(equipment, template);
        if (result == null || result.isNull()) {
            return context.error();
        }
        if (!validateSmithingConsumePlan(player, context, equipment, ingredient, template)) {
            return context.error();
        }
        result = fireSmithingEvent(smithingInventory, result, player);
        if (result == null) {
            return context.error();
        }
        result.autoAssignStackNetworkId();
        player.getUIInventory().setItem(PlayerUIComponent.CREATED_ITEM_OUTPUT_UI_SLOT, result, false);
        return buildCreatedOutputResponse(context, result);
    }

    /**
     * Handles Smithing "trim" recipes: applies a cosmetic trim (pattern +
     * material) to armor. Reuses {@link SmithingInventory#getTrimOutPutItem()}
     * which already implements the vanilla trim NBT composition.
     */
    private ActionResponse handleSmithingTrim(Player player, ItemStackRequestContext context) {
        Inventory inventory = player.getTopWindow().orElse(null);
        if (!(inventory instanceof SmithingInventory smithingInventory)) {
            return context.error();
        }
        Item result = smithingInventory.getTrimOutPutItem();
        if (result == null || result.isNull()) {
            return context.error();
        }
        if (!validateSmithingConsumePlan(player, context,
                smithingInventory.getEquipment(), smithingInventory.getIngredient(), smithingInventory.getTemplate())) {
            return context.error();
        }
        result = fireSmithingEvent(smithingInventory, result, player);
        if (result == null) {
            return context.error();
        }
        result.autoAssignStackNetworkId();
        player.getUIInventory().setItem(PlayerUIComponent.CREATED_ITEM_OUTPUT_UI_SLOT, result, false);
        return buildCreatedOutputResponse(context, result);
    }

    private static boolean validateSmithingConsumePlan(Player player, ItemStackRequestContext context,
                                                       Item equipment, Item ingredient, Item template) {
        List<Item> expectedConsumes = new ArrayList<>(3);
        addExpectedConsumeItem(expectedConsumes, equipment, 1);
        addExpectedConsumeItem(expectedConsumes, ingredient, 1);
        addExpectedConsumeItem(expectedConsumes, template, 1);
        return validateExpectedConsumePlan(player, expectedConsumes, context);
    }

    /**
     * Mirror {@code SmithingTransaction.execute()}: plugins receive the full set
     * of input slots + projected output so they can veto smithing-table usage.
     * Returns the event-authoritative result, or {@code null} when cancelled.
     */
    private static Item fireSmithingEvent(SmithingInventory inventory, Item result, Player player) {
        SmithingTableEvent event = new SmithingTableEvent(
                inventory,
                inventory.getEquipment().clone(),
                result.clone(),
                inventory.getIngredient().clone(),
                inventory.getTemplate().clone(),
                player
        );
        Server.getInstance().getPluginManager().callEvent(event);
        Item eventOutput = event.getResultItem();
        return event.isCancelled() || eventOutput == null || eventOutput.isNull()
                ? null
                : eventOutput.clone();
    }

    /**
     * Resolve the stonecutter recipe against the currently open
     * {@link StonecutterInventory} and fire {@link StonecutterItemEvent}.
     * Mirrors the legacy {@code StonecutterTransaction} flow — in particular it
     * does NOT fire {@link CraftItemEvent}, so plugins listening only to
     * StonecutterItemEvent behave the same as before.
     */
    static ActionResponse handleStonecutter(Player player, StonecutterRecipe recipe, ItemStackRequestContext context) {
        Inventory top = player.getTopWindow().orElse(null);
        if (!(top instanceof StonecutterInventory stonecutterInventory)) {
            return context.error();
        }
        Item input = stonecutterInventory.getInput().clone();
        if (input.isNull()) {
            return context.error();
        }
        int times = context.get(TIMES_CRAFTED_KEY);
        Item ingredient = recipe.getIngredient();
        if (!ingredient.equals(input, ingredient.hasMeta(), false)
                || input.getCount() < ingredient.getCount() * times) {
            return context.error();
        }
        Item output = recipe.getResult();
        output.setCount(output.getCount() * times);

        List<Item> expectedConsumes = new ArrayList<>(1);
        addExpectedConsumeItem(expectedConsumes, ingredient, ingredient.getCount() * times);
        if (!validateExpectedConsumePlan(player, expectedConsumes, context)) {
            return context.error();
        }

        StonecutterItemEvent event = new StonecutterItemEvent(stonecutterInventory, input, output.clone(), player);
        Server.getInstance().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return context.error();
        }
        Item eventOutput = event.getOutputItem();
        if (eventOutput == null || eventOutput.isNull() || eventOutput.getCount() > eventOutput.getMaxStackSize()) {
            return context.error();
        }
        return stageOutput(player, eventOutput.clone(), context);
    }

    private static ActionResponse buildCreatedOutputResponse(ItemStackRequestContext context, Item output) {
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
}
