package cn.nukkit.network.protocol.types;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.inventory.transaction.action.CreativeInventoryAction;
import cn.nukkit.item.Item;
import cn.nukkit.network.protocol.InventoryTransactionPacket;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
    void createActionRetainsTypeFromNetworkAction() {
        CreativeInventoryAction action = createCreativeAction(
                InventoryTransactionPacket.ACTION_MAGIC_SLOT_CREATIVE_CREATE_ITEM,
                Item.get(Item.STONE),
                Item.AIR_ITEM);

        assertEquals(CreativeInventoryAction.TYPE_CREATE_ITEM, action.getActionType());
    }

    @Test
    void deleteActionRetainsTypeFromNetworkAction() {
        CreativeInventoryAction action = createCreativeAction(
                InventoryTransactionPacket.ACTION_MAGIC_SLOT_CREATIVE_DELETE_ITEM,
                Item.AIR_ITEM,
                Item.get(Item.STONE));

        assertEquals(CreativeInventoryAction.TYPE_DELETE_ITEM, action.getActionType());
    }

    @Test
    void createActionRejectsItemMissingFromCreativeRegistry() {
        Player player = creativePlayer();
        Item nonCreative = Item.get(Item.DIAMOND_SWORD);
        nonCreative.setCustomName("not-in-creative-registry");
        assertFalse(Item.isCreativeItem(player.getGameVersion(), nonCreative));

        CreativeInventoryAction action = createCreativeAction(
                player,
                InventoryTransactionPacket.ACTION_MAGIC_SLOT_CREATIVE_CREATE_ITEM,
                nonCreative,
                Item.AIR_ITEM);

        assertFalse(action.isValid(player));
    }

    @Test
    void createActionAcceptsItemPresentInCreativeRegistry() {
        Player player = creativePlayer();
        Item stone = Item.get(Item.STONE);
        assertTrue(Item.isCreativeItem(player.getGameVersion(), stone));

        CreativeInventoryAction action = createCreativeAction(
                player,
                InventoryTransactionPacket.ACTION_MAGIC_SLOT_CREATIVE_CREATE_ITEM,
                stone,
                Item.AIR_ITEM);

        assertTrue(action.isValid(player));
    }

    @Test
    void deleteActionAcceptsItemMissingFromCreativeRegistry() {
        Player player = creativePlayer();
        Item nonCreative = Item.get(Item.DIAMOND_SWORD);
        nonCreative.setCustomName("not-in-creative-registry");

        CreativeInventoryAction action = createCreativeAction(
                player,
                InventoryTransactionPacket.ACTION_MAGIC_SLOT_CREATIVE_DELETE_ITEM,
                Item.AIR_ITEM,
                nonCreative);

        assertTrue(action.isValid(player));
    }

    private static Player creativePlayer() {
        Player player = mock(Player.class);
        when(player.isCreative()).thenReturn(true);
        when(player.getGameVersion()).thenReturn(GameVersion.getLastVersion());
        return player;
    }

    private static CreativeInventoryAction createCreativeAction(int inventorySlot, Item oldItem, Item newItem) {
        return createCreativeAction(creativePlayer(), inventorySlot, oldItem, newItem);
    }

    private static CreativeInventoryAction createCreativeAction(Player player, int inventorySlot, Item oldItem, Item newItem) {
        NetworkInventoryAction networkAction = new NetworkInventoryAction();
        networkAction.sourceType = NetworkInventoryAction.SOURCE_CREATIVE;
        networkAction.inventorySlot = inventorySlot;
        networkAction.oldItem = oldItem;
        networkAction.newItem = newItem;

        return (CreativeInventoryAction) networkAction.createInventoryAction(player);
    }
}
