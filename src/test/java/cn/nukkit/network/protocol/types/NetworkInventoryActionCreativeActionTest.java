package cn.nukkit.network.protocol.types;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.inventory.SmithingInventory;
import cn.nukkit.inventory.transaction.action.CreativeInventoryAction;
import cn.nukkit.item.Item;
import cn.nukkit.network.protocol.InventoryTransactionPacket;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NetworkInventoryActionCreativeActionTest {

    @BeforeAll
    static void init() {
        MockServer.init();
        if (Item.getCreativeItems().isEmpty()) {
            Item.initCreativeItems();
        }
    }

    @Test
    void networkSlotDeterminesCreativeActionType() {
        Player player = creativePlayer();
        CreativeInventoryAction create = creativeAction(player,
                InventoryTransactionPacket.ACTION_MAGIC_SLOT_CREATIVE_CREATE_ITEM,
                Item.get(Item.STONE),
                Item.AIR_ITEM);
        CreativeInventoryAction delete = creativeAction(player,
                InventoryTransactionPacket.ACTION_MAGIC_SLOT_CREATIVE_DELETE_ITEM,
                Item.AIR_ITEM,
                Item.get(Item.STONE));

        assertEquals(CreativeInventoryAction.TYPE_CREATE_ITEM, create.getActionType());
        assertEquals(CreativeInventoryAction.TYPE_DELETE_ITEM, delete.getActionType());
    }

    @Test
    void createActionRequiresItemFromCreativeRegistry() {
        Player player = creativePlayer();
        Item stone = Item.get(Item.STONE);
        Item nonCreative = Item.get(Item.DIAMOND_SWORD);
        nonCreative.setCustomName("not-in-creative-registry");
        assertFalse(Item.isCreativeItem(player.getGameVersion(), nonCreative));

        int createSlot = InventoryTransactionPacket.ACTION_MAGIC_SLOT_CREATIVE_CREATE_ITEM;
        int deleteSlot = InventoryTransactionPacket.ACTION_MAGIC_SLOT_CREATIVE_DELETE_ITEM;
        assertTrue(creativeAction(player, createSlot, stone, Item.AIR_ITEM).isValid(player));
        assertFalse(creativeAction(player, createSlot, nonCreative, Item.AIR_ITEM).isValid(player));
        assertTrue(creativeAction(player, deleteSlot, Item.AIR_ITEM, nonCreative).isValid(player));
    }

    @Test
    void createActionRejectsNbtItemThatIsNotTheOpenSmithingResult() {
        Player player = creativePlayer();
        SmithingInventory smithingInventory = mock(SmithingInventory.class);
        when(player.getWindowById(Player.SMITHING_WINDOW_ID)).thenReturn(smithingInventory);
        when(smithingInventory.getResult()).thenReturn(Item.get(Item.NETHERITE_SWORD));

        Item nonCreative = Item.get(Item.DIAMOND_SWORD);
        nonCreative.setCustomName("not-the-smithing-result");

        CreativeInventoryAction action = creativeAction(player,
                InventoryTransactionPacket.ACTION_MAGIC_SLOT_CREATIVE_CREATE_ITEM,
                nonCreative,
                Item.AIR_ITEM);

        assertFalse(action.isValid(player));
    }

    private static Player creativePlayer() {
        Player player = mock(Player.class);
        when(player.isCreative()).thenReturn(true);
        when(player.getGameVersion()).thenReturn(GameVersion.getLastVersion());
        return player;
    }

    private static CreativeInventoryAction creativeAction(Player player, int slot, Item oldItem, Item newItem) {
        NetworkInventoryAction networkAction = new NetworkInventoryAction();
        networkAction.sourceType = NetworkInventoryAction.SOURCE_CREATIVE;
        networkAction.inventorySlot = slot;
        networkAction.oldItem = oldItem;
        networkAction.newItem = newItem;
        return (CreativeInventoryAction) networkAction.createInventoryAction(player);
    }
}
