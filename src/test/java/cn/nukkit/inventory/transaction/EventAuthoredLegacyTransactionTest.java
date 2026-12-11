package cn.nukkit.inventory.transaction;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.event.inventory.*;
import cn.nukkit.inventory.*;
import cn.nukkit.inventory.transaction.action.*;
import cn.nukkit.item.Item;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.network.protocol.types.NetworkInventoryAction;
import cn.nukkit.plugin.PluginManager;
import cn.nukkit.scheduler.ServerScheduler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EventAuthoredLegacyTransactionTest {

    private Player player;
    private PlayerUIInventory ui;
    private PlayerInventory inventory;
    private PluginManager pluginManager;
    private Level level;

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @BeforeEach
    void setUp() {
        MockServer.reset();
        player = Mockito.mock(Player.class);
        player.craftingType = Player.CRAFTING_BIG;
        ui = new PlayerUIInventory(player);
        inventory = new PlayerInventory(player);
        pluginManager = Mockito.mock(PluginManager.class);
        level = Mockito.mock(Level.class);
        player.level = level;

        Mockito.when(player.getServer()).thenReturn(MockServer.get());
        Mockito.when(player.getName()).thenReturn("test");
        Mockito.when(player.isCreative()).thenReturn(true);
        Mockito.when(player.getUIInventory()).thenReturn(ui);
        Mockito.when(player.getInventory()).thenReturn(inventory);
        Mockito.when(player.getCraftingGrid()).thenReturn(ui.getBigCraftingGrid());
        Mockito.when(player.getCursorInventory()).thenReturn(ui.getCursorInventory());
        Mockito.when(MockServer.get().getPluginManager()).thenReturn(pluginManager);
        Mockito.when(MockServer.get().getScheduler()).thenReturn(Mockito.mock(ServerScheduler.class));
        Mockito.when(level.getBlock(Mockito.anyInt(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(Block.get(Block.AIR));

        Mockito.doAnswer(invocation -> {
            Object event = invocation.getArgument(0);
            Item output = null;
            if (event instanceof CraftItemEvent e) {
                output = e.getTransaction().getPrimaryOutput().clone();
                output.setNamedTag(output.getOrCreateNamedTag().putString("km_origin", "kit:legacy"));
                e.getTransaction().setPrimaryOutput(output);
                return null;
            } else if (event instanceof RepairItemEvent e) {
                output = e.getNewItem();
            } else if (event instanceof GrindItemEvent e) {
                output = e.getNewItem();
            } else if (event instanceof EnchantItemEvent e) {
                output = e.getNewItem();
            } else if (event instanceof SmithingTableEvent e) {
                output = e.getResultItem();
            } else if (event instanceof StonecutterItemEvent e) {
                output = e.getOutputItem();
            }
            if (output != null && !output.isNull()) {
                output.setNamedTag(output.getOrCreateNamedTag().putString("km_origin", "kit:legacy"));
            }
            return null;
        }).when(pluginManager).callEvent(Mockito.any());
    }

    @Test
    void craftingEventOutputRewritesAndExecutesRealSlotAction() {
        Item output = Item.get(Item.BREAD, 0, 1);
        List<InventoryAction> actions = new ArrayList<>();
        actions.add(new CraftingTakeResultAction(output.clone(), Item.get(Item.AIR)));
        actions.add(delivery(0, output));
        CraftingTransaction transaction = new CraftingTransaction(player, actions) {
            @Override public boolean canExecute() { return true; }
        };

        assertTrue(transaction.execute());
        assertDelivered(0);
    }

    @Test
    void craftingSplitDeliveryRewritesAllDestinationSlotsWithoutCanExecuteOverride() {
        CraftingManager craftingManager = new CraftingManager();
        Mockito.when(MockServer.get().getCraftingManager()).thenReturn(craftingManager);

        Item planks = Item.get(Item.PLANKS, 0, 2);
        Item sticks = Item.get(Item.STICK, 0, 4);
        assertTrue(ui.getBigCraftingGrid().setItem(0, Item.get(Item.PLANKS, 0, 1), false));
        assertTrue(ui.getBigCraftingGrid().setItem(3, Item.get(Item.PLANKS, 0, 1), false));

        List<InventoryAction> actions = new ArrayList<>();
        actions.add(new SlotChangeAction(ui.getBigCraftingGrid(), 0, Item.get(Item.PLANKS, 0, 1), Item.get(Item.AIR)));
        actions.add(new SlotChangeAction(ui.getBigCraftingGrid(), 3, Item.get(Item.PLANKS, 0, 1), Item.get(Item.AIR)));
        actions.add(new CraftingTransferMaterialAction(Item.get(Item.AIR), planks.clone(), 0));
        actions.add(new CraftingTakeResultAction(sticks.clone(), Item.get(Item.AIR)));
        actions.add(new SlotChangeAction(inventory, 0, Item.get(Item.AIR), Item.get(Item.STICK, 0, 2)));
        actions.add(new SlotChangeAction(inventory, 1, Item.get(Item.AIR), Item.get(Item.STICK, 0, 2)));

        CraftingTransaction transaction = new CraftingTransaction(player, actions);
        assertTrue(transaction.execute());
        assertEquals(Item.STICK, inventory.getItem(0).getId());
        assertEquals(2, inventory.getItem(0).getCount());
        assertDelivered(0);
        assertEquals(Item.STICK, inventory.getItem(1).getId());
        assertEquals(2, inventory.getItem(1).getCount());
        assertDelivered(1);
    }

    @Test
    void craftingMergeIntoIncompatibleExistingStackIsRejectedAndLeavesStackUntouched() {
        CraftingManager craftingManager = new CraftingManager();
        Mockito.when(MockServer.get().getCraftingManager()).thenReturn(craftingManager);

        Item existingBread = Item.get(Item.BREAD, 0, 10);
        assertTrue(inventory.setItem(0, existingBread.clone(), false));
        assertTrue(ui.getBigCraftingGrid().setItem(0, Item.get(Item.WHEAT, 0, 1), false));
        assertTrue(ui.getBigCraftingGrid().setItem(1, Item.get(Item.WHEAT, 0, 1), false));
        assertTrue(ui.getBigCraftingGrid().setItem(2, Item.get(Item.WHEAT, 0, 1), false));

        List<InventoryAction> actions = new ArrayList<>();
        actions.add(new SlotChangeAction(ui.getBigCraftingGrid(), 0, Item.get(Item.WHEAT, 0, 1), Item.get(Item.AIR)));
        actions.add(new SlotChangeAction(ui.getBigCraftingGrid(), 1, Item.get(Item.WHEAT, 0, 1), Item.get(Item.AIR)));
        actions.add(new SlotChangeAction(ui.getBigCraftingGrid(), 2, Item.get(Item.WHEAT, 0, 1), Item.get(Item.AIR)));
        actions.add(new CraftingTransferMaterialAction(Item.get(Item.AIR), Item.get(Item.WHEAT, 0, 3), 0));
        actions.add(new CraftingTakeResultAction(Item.get(Item.BREAD, 0, 1), Item.get(Item.AIR)));
        actions.add(new SlotChangeAction(inventory, 0, existingBread.clone(), Item.get(Item.BREAD, 0, 11)));

        CraftingTransaction transaction = new CraftingTransaction(player, actions);
        assertTrue(transaction.execute(), "rejected event execution returns handled-true after resync");
        assertFalse(transaction.hasExecuted(), "incompatible merge must not execute");
        assertEquals(10, inventory.getItem(0).getCount(), "existing plain stack must stay untouched");
        assertFalse(inventory.getItem(0).hasCompoundTag(), "existing plain stack must not acquire event NBT");
        assertEquals(1, ui.getBigCraftingGrid().getItem(0).getCount(), "ingredients must remain unconsumed");
    }

    @Test
    void craftingMergeIntoExistingStackSucceedsWhenEventLeavesOutputUnchanged() {
        CraftingManager craftingManager = new CraftingManager();
        Mockito.when(MockServer.get().getCraftingManager()).thenReturn(craftingManager);
        Mockito.reset(pluginManager);

        Item existingBread = Item.get(Item.BREAD, 0, 10);
        assertTrue(inventory.setItem(0, existingBread.clone(), false));
        assertTrue(ui.getBigCraftingGrid().setItem(0, Item.get(Item.WHEAT, 0, 1), false));
        assertTrue(ui.getBigCraftingGrid().setItem(1, Item.get(Item.WHEAT, 0, 1), false));
        assertTrue(ui.getBigCraftingGrid().setItem(2, Item.get(Item.WHEAT, 0, 1), false));

        List<InventoryAction> actions = new ArrayList<>();
        actions.add(new SlotChangeAction(ui.getBigCraftingGrid(), 0, Item.get(Item.WHEAT, 0, 1), Item.get(Item.AIR)));
        actions.add(new SlotChangeAction(ui.getBigCraftingGrid(), 1, Item.get(Item.WHEAT, 0, 1), Item.get(Item.AIR)));
        actions.add(new SlotChangeAction(ui.getBigCraftingGrid(), 2, Item.get(Item.WHEAT, 0, 1), Item.get(Item.AIR)));
        actions.add(new CraftingTransferMaterialAction(Item.get(Item.AIR), Item.get(Item.WHEAT, 0, 3), 0));
        actions.add(new CraftingTakeResultAction(Item.get(Item.BREAD, 0, 1), Item.get(Item.AIR)));
        actions.add(new SlotChangeAction(inventory, 0, existingBread.clone(), Item.get(Item.BREAD, 0, 11)));

        CraftingTransaction transaction = new CraftingTransaction(player, actions);
        assertTrue(transaction.execute());
        assertTrue(transaction.hasExecuted());
        assertEquals(11, inventory.getItem(0).getCount());
    }

    @Test
    void anvilEventOutputRewritesAndExecutesRealSlotAction() {
        AnvilInventory anvil = new AnvilInventory(ui, position());
        bindWindow(Player.ANVIL_WINDOW_ID, anvil);
        Item output = Item.get(Item.DIAMOND_SWORD, 10, 1);
        RepairItemTransaction transaction = new RepairItemTransaction(player, List.of(
                new RepairItemAction(output.clone(), Item.get(Item.AIR), NetworkInventoryAction.SOURCE_TYPE_ANVIL_RESULT),
                delivery(1, output))) {
            @Override public boolean canExecute() { return true; }
        };

        assertTrue(transaction.execute());
        assertDelivered(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void anvilMergeRequiresTheExistingCurseInTheResult(boolean preservesCurse) {
        AnvilInventory anvil = new AnvilInventory(ui, position());
        bindWindow(Player.ANVIL_WINDOW_ID, anvil);
        Mockito.when(player.isCreative()).thenReturn(false);
        Enchantment curse = Enchantment.getEnchantment(Enchantment.ID_BINDING_CURSE);
        Enchantment protection = Enchantment.getEnchantment(Enchantment.ID_PROTECTION_ALL);
        Item armor = Item.get(Item.DIAMOND_CHESTPLATE);
        armor.addEnchantment(curse);
        Item book = Item.get(Item.ENCHANTED_BOOK);
        book.addEnchantment(protection);
        Item output = Item.get(Item.DIAMOND_CHESTPLATE).setRepairCost(1);
        output.addEnchantment(protection);
        if (preservesCurse) {
            output.addEnchantment(curse);
        }
        assertTrue(anvil.setItem(AnvilInventory.TARGET, armor, false));
        assertTrue(anvil.setItem(AnvilInventory.SACRIFICE, book, false));

        Item air = Item.AIR_ITEM;
        RepairItemTransaction transaction = new RepairItemTransaction(player, List.of(
                new RepairItemAction(air, armor, NetworkInventoryAction.SOURCE_TYPE_ANVIL_INPUT),
                new RepairItemAction(air, book, NetworkInventoryAction.SOURCE_TYPE_ANVIL_MATERIAL),
                new RepairItemAction(output, air, NetworkInventoryAction.SOURCE_TYPE_ANVIL_RESULT),
                new SlotChangeAction(anvil, AnvilInventory.TARGET, armor, air),
                new SlotChangeAction(anvil, AnvilInventory.SACRIFICE, book, air),
                delivery(1, output)));

        assertEquals(preservesCurse, transaction.canExecute());
    }

    @Test
    void grindstoneEventOutputRewritesAndExecutesRealSlotAction() {
        GrindstoneInventory grindstone = new GrindstoneInventory(ui, position());
        bindWindow(Player.GRINDSTONE_WINDOW_ID, grindstone);
        Item output = Item.get(Item.DIAMOND_SWORD, 10, 1);
        GrindstoneTransaction transaction = new GrindstoneTransaction(player, List.of(
                new GrindstoneItemAction(output.clone(), Item.get(Item.AIR), NetworkInventoryAction.SOURCE_TYPE_ANVIL_RESULT),
                delivery(2, output))) {
            @Override public boolean canExecute() { return true; }
        };

        assertTrue(transaction.execute());
        assertDelivered(2);
    }

    @Test
    void enchantEventOutputRewritesAndExecutesRealSlotAction() {
        EnchantInventory enchant = new EnchantInventory(ui, position());
        bindWindow(Player.ENCHANT_WINDOW_ID, enchant);
        Item output = Item.get(Item.DIAMOND_SWORD, 0, 1);
        EnchantTransaction transaction = new EnchantTransaction(player, List.of(
                new EnchantingAction(output.clone(), Item.get(Item.AIR), NetworkInventoryAction.SOURCE_TYPE_ENCHANT_OUTPUT),
                delivery(3, output))) {
            @Override public boolean canExecute() { return true; }
        };

        assertTrue(transaction.execute());
        assertDelivered(3);
    }

    @Test
    void smithingEventOutputRewritesAndExecutesRealSlotAction() {
        SmithingInventory smithing = new SmithingInventory(ui, position());
        bindWindow(Player.SMITHING_WINDOW_ID, smithing);
        Item output = Item.get(Item.NETHERITE_SWORD, 0, 1);
        SmithingTransaction transaction = new SmithingTransaction(player, List.of(
                new SmithingItemAction(output.clone(), Item.get(Item.AIR), 2),
                delivery(4, output))) {
            @Override public boolean canExecute() { return true; }
        };

        assertTrue(transaction.execute());
        assertDelivered(4);
    }

    @Test
    void stonecutterEventOutputIsUsedByItsRealManualDeliveryPath() {
        StonecutterInventory stonecutter = new StonecutterInventory(ui, position());
        bindWindow(Player.STONECUTTER_WINDOW_ID, stonecutter);
        Item input = Item.get(Item.STONE, 0, 1);
        Item output = Item.get(Item.STONE_BRICKS, 0, 1);
        assertTrue(stonecutter.setItem(0, input, false));
        CraftingManager manager = new CraftingManager();
        manager.registerStonecutterRecipe(new StonecutterRecipe("test:stone", 0, output, input));
        Mockito.when(MockServer.get().getCraftingManager()).thenReturn(manager);
        StonecutterTransaction transaction = new StonecutterTransaction(player, List.of(
                new StonecutterItemAction(Item.get(Item.AIR), input,
                        NetworkInventoryAction.SOURCE_TYPE_CRAFTING_USE_INGREDIENT),
                new StonecutterItemAction(output, Item.get(Item.AIR),
                        NetworkInventoryAction.SOURCE_TYPE_CRAFTING_RESULT)));

        assertTrue(transaction.execute());
        assertDelivered(0);
    }

    private Position position() {
        return new Position(0, 0, 0, level);
    }

    private void bindWindow(int id, Inventory window) {
        Mockito.when(player.getWindowById(id)).thenReturn(window);
    }

    private SlotChangeAction delivery(int slot, Item output) {
        return new SlotChangeAction(inventory, slot, Item.get(Item.AIR), output.clone());
    }

    private void assertDelivered(int slot) {
        assertEquals("kit:legacy", inventory.getItem(slot).getNamedTag().getString("km_origin"));
    }
}
