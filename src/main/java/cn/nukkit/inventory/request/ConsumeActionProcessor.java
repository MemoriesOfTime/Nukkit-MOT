package cn.nukkit.inventory.request;

import cn.nukkit.Player;
import cn.nukkit.inventory.Inventory;
import cn.nukkit.inventory.special.BookCloningRecipe;
import cn.nukkit.inventory.transaction.action.InventoryAction;
import cn.nukkit.inventory.transaction.action.SlotChangeAction;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBookWritten;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.ItemStackRequestSlotData;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ConsumeAction;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ItemStackRequestActionType;
import cn.nukkit.network.protocol.types.inventory.itemstack.response.ItemStackResponseContainer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class ConsumeActionProcessor implements ItemStackRequestActionProcessor<ConsumeAction> {

    static final String EXPECTED_INPUTS_KEY = "expectedCraftInputs";

    @Override
    public ItemStackRequestActionType getType() {
        return ItemStackRequestActionType.CONSUME;
    }

    @Override
    public ActionResponse handle(ConsumeAction action, Player player, ItemStackRequestContext context) {
        ItemStackRequestSlotData src = action.getSource();
        Inventory inventory = NetworkMapping.getInventory(player, src.getContainer(), src.getDynamicId());
        if (inventory == null) {
            return context.error();
        }

        int slot = NetworkMapping.toInternalSlot(src.getContainer(), src.getSlot());
        int count = action.getCount();
        if (count <= 0) {
            return context.error();
        }

        Item item = inventory.getItem(slot);
        if (item.isNull() || item.getCount() < count) {
            return context.error();
        }
        if (validateStackNetworkId(item.getStackNetId(), src.getStackNetworkId())) {
            return context.error();
        }

        // 同一请求中的换位可能改变槽位内容，后续动作也可能没有有效的网络 ID。
        // A preceding swap can replace the stack even when the client omits its network ID.
        Map<ConsumeAction, Item> inputs = context.get(EXPECTED_INPUTS_KEY);
        if (inputs != null) {
            Item expected = inputs.get(action);
            if (expected == null || expected.getCount() != count || !expected.equals(item, true, true)) {
                return context.error();
            }
        }

        // 原书只作模板，留在原槽，客户端上报的副产物不能作为返还依据。
        // Keep the template in place instead of issuing a client-supplied book as a remainder.
        boolean keepOriginal = item instanceof ItemBookWritten
                && context.get(CreateActionProcessor.RECIPE_DATA_KEY) instanceof BookCloningRecipe;
        Item targetItem = keepOriginal ? item : item.decrement(count);
        // 向后兼容：旧路径中每次库存交互都会触发 InventoryTransactionEvent
        List<InventoryAction> transactionActions = new ArrayList<>();
        transactionActions.add(new SlotChangeAction(inventory, slot, item, targetItem));
        var transaction = new TransferItemActionProcessor.EventOnlyInventoryTransaction(player, transactionActions, context);
        if (!transaction.execute() || !item.equalsExact(inventory.getUnclonedItem(slot))) {
            return context.error();
        }

        if (!keepOriginal) {
            boolean updated = targetItem.isNull() ? inventory.clear(slot, false) : inventory.setItem(slot, targetItem, false);
            if (!updated) {
                return context.error();
            }
        }

        ItemStackResponseContainer container = TransferItemActionProcessor.buildContainer(inventory, slot, src);
        return context.success(List.of(container));
    }
}
