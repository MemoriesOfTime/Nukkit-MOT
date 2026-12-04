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

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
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

    @Test
    void creativeSevenAndEightActionShapeResolvesEquipmentAndOutput() {
        Player player = creativePlayer();
        Item equipment = Item.get(Item.DIAMOND_SWORD);
        Item ingredient = Item.get(Item.NETHERITE_INGOT);
        Item template = Item.fromString(Item.NETHERITE_UPGRADE_SMITHING_TEMPLATE);
        Item output = Item.get(Item.NETHERITE_SWORD);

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
        // 1..3: Smithing slots cleared (producing equipment, ingredient, template into transaction)
        actions.add(new SlotChangeAction(smithingInventory, 0, equipment, Item.AIR_ITEM));
        actions.add(new SlotChangeAction(smithingInventory, 1, ingredient, Item.AIR_ITEM));
        actions.add(new SlotChangeAction(smithingInventory, 2, template, Item.AIR_ITEM));
        // 4..5: Ingredient & template consumed via SmithingItemAction
        actions.add(new SmithingItemAction(Item.AIR_ITEM, ingredient, 1));
        actions.add(new SmithingItemAction(Item.AIR_ITEM, template, 3));
        // 6: Output delivered into an arbitrary target slot (balanced by action 8 creative create)
        Inventory targetInventory = mock(Inventory.class);
        when(targetInventory.allowedToAdd(output)).thenReturn(true);
        when(targetInventory.getItem(0)).thenReturn(Item.AIR_ITEM);
        actions.add(new SlotChangeAction(targetInventory, 0, Item.AIR_ITEM, output));
        // 7: Creative delete action consumes equipment
        actions.add(networkCreativeAction(
                player,
                InventoryTransactionPacket.ACTION_MAGIC_SLOT_CREATIVE_DELETE_ITEM,
                Item.AIR_ITEM,
                equipment));
        // 8: Creative create action produces output
        actions.add(networkCreativeAction(
                player,
                InventoryTransactionPacket.ACTION_MAGIC_SLOT_CREATIVE_CREATE_ITEM,
                output,
                Item.AIR_ITEM));

        SmithingTransaction transaction = new SmithingTransaction(player, actions);

        assertNotNull(transaction.getEquipmentItem());
        assertNotNull(transaction.getOutputItem());
        assertTrue(equipment.equals(transaction.getEquipmentItem(), true, true));
        assertTrue(output.equals(transaction.getOutputItem(), true, true));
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
        actions.add(new CreativeInventoryAction(Item.AIR_ITEM, Item.AIR_ITEM, CreativeInventoryAction.TYPE_DELETE_ITEM));
        actions.add(new CreativeInventoryAction(Item.AIR_ITEM, Item.AIR_ITEM, CreativeInventoryAction.TYPE_DELETE_ITEM));
        actions.add(new CreativeInventoryAction(Item.AIR_ITEM, Item.AIR_ITEM, CreativeInventoryAction.TYPE_DELETE_ITEM));
        // 7: TYPE_CREATE_ITEM should not overwrite equipmentItem with its empty targetItem
        actions.add(new CreativeInventoryAction(output, Item.AIR_ITEM, CreativeInventoryAction.TYPE_CREATE_ITEM));
        // 8: TYPE_DELETE_ITEM should not overwrite outputItem with its empty sourceItem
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
