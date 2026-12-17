package cn.nukkit.inventory.transaction;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.inventory.Inventory;
import cn.nukkit.inventory.SmithingInventory;
import cn.nukkit.inventory.transaction.action.CreativeInventoryAction;
import cn.nukkit.inventory.transaction.action.InventoryAction;
import cn.nukkit.inventory.transaction.action.SlotChangeAction;
import cn.nukkit.inventory.transaction.action.SmithingItemAction;
import cn.nukkit.item.Item;
import cn.nukkit.network.protocol.InventoryTransactionPacket;
import cn.nukkit.network.protocol.types.NetworkInventoryAction;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SmithingTransactionCreativeActionTest {

    @BeforeAll
    static void init() {
        MockServer.init();
        if (Item.getCreativeItems().isEmpty()) {
            Item.initCreativeItems();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void creativeSevenAndEightActionShapeResolvesEquipmentAndOutput(boolean nbtResult) {
        Player player = creativePlayer();
        Item equipment = Item.get(Item.DIAMOND_SWORD);
        Item ingredient = Item.get(Item.NETHERITE_INGOT);
        Item template = Item.fromString(Item.NETHERITE_UPGRADE_SMITHING_TEMPLATE);
        Item output = Item.get(Item.NETHERITE_SWORD);
        if (nbtResult) {
            // 服务端计算的锻造产物可带 NBT，创造目录匹配不到，只能由当前锻造结果放行。
            // A server-computed smithing result may carry NBT and miss the static catalog.
            output.setCustomName("enchanted result");
            assertFalse(Item.isCreativeItem(player.getGameVersion(), output));
        }

        SmithingInventory smithingInventory = mock(SmithingInventory.class);
        when(player.getWindowById(Player.SMITHING_WINDOW_ID)).thenReturn(smithingInventory);
        when(smithingInventory.getEquipment()).thenReturn(equipment);
        when(smithingInventory.getIngredient()).thenReturn(ingredient);
        when(smithingInventory.getTemplate()).thenReturn(template);
        when(smithingInventory.getResult()).thenReturn(output);
        when(smithingInventory.allowedToAdd(Item.AIR_ITEM)).thenReturn(true);
        when(smithingInventory.getItem(0)).thenReturn(equipment);
        when(smithingInventory.getItem(1)).thenReturn(ingredient);
        when(smithingInventory.getItem(2)).thenReturn(template);

        List<InventoryAction> actions = new ArrayList<>();
        // 1..3: 锻造槽清空；4..5: 消耗材料与模板
        actions.add(new SlotChangeAction(smithingInventory, 0, equipment, Item.AIR_ITEM));
        actions.add(new SlotChangeAction(smithingInventory, 1, ingredient, Item.AIR_ITEM));
        actions.add(new SlotChangeAction(smithingInventory, 2, template, Item.AIR_ITEM));
        actions.add(new SmithingItemAction(Item.AIR_ITEM, ingredient, 1));
        actions.add(new SmithingItemAction(Item.AIR_ITEM, template, 3));
        // 6: 产物进入目标槽；7: 创造删除装备；8: 创造创建产物
        Inventory targetInventory = mock(Inventory.class);
        when(targetInventory.allowedToAdd(output)).thenReturn(true);
        when(targetInventory.getItem(0)).thenReturn(Item.AIR_ITEM);
        actions.add(new SlotChangeAction(targetInventory, 0, Item.AIR_ITEM, output));
        actions.add(networkCreativeAction(
                player,
                InventoryTransactionPacket.ACTION_MAGIC_SLOT_CREATIVE_DELETE_ITEM,
                Item.AIR_ITEM,
                equipment));
        CreativeInventoryAction createAction = networkCreativeAction(
                player,
                InventoryTransactionPacket.ACTION_MAGIC_SLOT_CREATIVE_CREATE_ITEM,
                output.clone(),
                Item.AIR_ITEM);
        actions.add(createAction);

        SmithingTransaction transaction = new SmithingTransaction(player, actions);

        assertEquals(equipment, transaction.getEquipmentItem());
        assertEquals(output, transaction.getOutputItem());
        assertTrue(createAction.isValid(player));
        assertTrue(transaction.canExecute());
    }

    @Test
    void mismatchedCreativeActionTypeAtPositionsSevenAndEightDoesNotClobberResolvedItems() {
        Player player = creativePlayer();
        Item equipment = Item.get(Item.DIAMOND_SWORD);
        Item ingredient = Item.get(Item.NETHERITE_INGOT);
        Item output = Item.get(Item.NETHERITE_SWORD);

        List<InventoryAction> actions = new ArrayList<>();
        actions.add(new SmithingItemAction(Item.AIR_ITEM, equipment, 0));
        actions.add(new SmithingItemAction(Item.AIR_ITEM, ingredient, 1));
        actions.add(new SmithingItemAction(output, Item.AIR_ITEM, 2));
        for (int i = 0; i < 3; i++) {
            actions.add(new CreativeInventoryAction(Item.AIR_ITEM, Item.AIR_ITEM, CreativeInventoryAction.TYPE_DELETE_ITEM));
        }
        // 第 7 位是创建、第 8 位是删除：位置不符时不得按位置覆盖已解析的物品。
        // Create at index 7 and delete at index 8 must not overwrite the resolved items.
        actions.add(new CreativeInventoryAction(output, Item.AIR_ITEM, CreativeInventoryAction.TYPE_CREATE_ITEM));
        actions.add(new CreativeInventoryAction(Item.AIR_ITEM, equipment, CreativeInventoryAction.TYPE_DELETE_ITEM));

        SmithingTransaction transaction = new SmithingTransaction(player, actions);

        assertEquals(equipment, transaction.getEquipmentItem());
        assertEquals(output, transaction.getOutputItem());
    }

    private static Player creativePlayer() {
        Player player = mock(Player.class);
        when(player.isCreative()).thenReturn(true);
        when(player.getGameVersion()).thenReturn(GameVersion.getLastVersion());
        return player;
    }

    private static CreativeInventoryAction networkCreativeAction(Player player, int slot, Item oldItem, Item newItem) {
        NetworkInventoryAction networkAction = new NetworkInventoryAction();
        networkAction.sourceType = NetworkInventoryAction.SOURCE_CREATIVE;
        networkAction.inventorySlot = slot;
        networkAction.oldItem = oldItem;
        networkAction.newItem = newItem;
        return (CreativeInventoryAction) networkAction.createInventoryAction(player);
    }
}
