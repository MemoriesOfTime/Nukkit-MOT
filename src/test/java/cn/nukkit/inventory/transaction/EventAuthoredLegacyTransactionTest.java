package cn.nukkit.inventory.transaction;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.event.inventory.*;
import cn.nukkit.inventory.*;
import cn.nukkit.inventory.transaction.action.*;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBookWritten;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.network.protocol.types.NetworkInventoryAction;
import cn.nukkit.plugin.PluginManager;
import cn.nukkit.scheduler.ServerScheduler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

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

    @ParameterizedTest
    @CsvSource({"small,false", "small,true", "corner,false", "swapped,true", "uneven,false", "valid,false", "valid,true", "ui,true"})
    void legacyPotBatchRequiresFourMatchingWorkbenchDebits(String layout, boolean decorated) {
        Mockito.when(MockServer.get().getCraftingManager()).thenReturn(new CraftingManager());
        Mockito.when(player.isCreative()).thenReturn(false);
        Mockito.when(player.isSurvival()).thenReturn(true);
        boolean small = layout.equals("small");
        player.craftingType = small ? Player.CRAFTING_SMALL : Player.CRAFTING_BIG;
        CraftingGrid grid = small ? ui.getCraftingGrid() : ui.getBigCraftingGrid();
        Mockito.when(player.getCraftingGrid()).thenReturn(grid);
        int[] slots = switch (layout) {
            case "small" -> new int[]{0, 1, 2, 3};
            case "corner" -> new int[]{0, 3, 5, 7};
            case "swapped" -> new int[]{3, 1, 5, 7};
            default -> new int[]{1, 3, 5, 7};
        };
        List<InventoryAction> actions = new ArrayList<>();
        var sides = new ListTag<StringTag>("sherds");
        for (int slot : slots) {
            Item input = decorated && sides.size() == 0 ? Item.fromString("minecraft:heart_pottery_sherd") : Item.get(Item.BRICK);
            sides.add(new StringTag("", input.getNamespaceId()));
            int count = layout.equals("uneven") ? (slot == 1 ? 5 : 1) : 2;
            boolean uiSlots = layout.equals("ui");
            input.setCount(uiSlots ? count : count + 1);
            grid.setItem(slot, input, false);
            if (uiSlots) {
                actions.add(new SlotChangeAction(ui, BigCraftingGrid.UI_OFFSET + slot, input, Item.AIR_ITEM));
                actions.add(new CraftingTransferMaterialAction(Item.AIR_ITEM, input, slot));
                continue;
            }
            Item remainder = input.clone();
            remainder.setCount(1);
            actions.add(new SlotChangeAction(grid, slot, input, remainder));
            actions.add(new CraftingTransferMaterialAction(input, remainder, slot));
        }
        Item output = Item.fromString("minecraft:decorated_pot");
        output.setCount(2);
        if (decorated) {
            output.setNamedTag(new CompoundTag().putList(sides));
        }
        actions.add(new CraftingTakeResultAction(output, Item.AIR_ITEM));
        actions.add(new SlotChangeAction(inventory, 0, Item.AIR_ITEM, output));
        var transaction = new CraftingTransaction(player, actions);
        boolean valid = layout.equals("valid") || layout.equals("ui");
        assertEquals(valid, transaction.execute());
        if (valid) {
            var event = ArgumentCaptor.forClass(CraftItemEvent.class);
            Mockito.verify(pluginManager).callEvent(event.capture());
            assertEquals(2, event.getValue().getRepetitions());
            assertEquals(2, inventory.getItem(0).getCount());
            for (int slot : slots) {
                assertEquals(layout.equals("ui") ? 0 : 1, grid.getItem(slot).getCount());
            }
        } else {
            Mockito.verify(pluginManager, Mockito.never()).callEvent(Mockito.any(CraftItemEvent.class));
            assertTrue(inventory.getItem(0).isNull());
            assertEquals(12, grid.getContents().values().stream().mapToInt(Item::getCount).sum());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "modified", "original"})
    void legacyBookCloningRequiresExactOriginalReturn(String remainder) {
        Mockito.when(MockServer.get().getCraftingManager()).thenReturn(new CraftingManager());
        ItemBookWritten original = new ItemBookWritten();
        original.writeBook("author", "title", new String[]{"original"});
        ItemBookWritten copy = (ItemBookWritten) original.clone();
        copy.setGeneration(ItemBookWritten.GENERATION_COPY);
        Item blank = Item.get(Item.BOOK_AND_QUILL);
        CraftingGrid grid = ui.getBigCraftingGrid();
        grid.setItem(0, original, false);
        grid.setItem(1, blank, false);
        List<InventoryAction> actions = new ArrayList<>(List.of(
                new SlotChangeAction(grid, 0, original, Item.AIR_ITEM),
                new SlotChangeAction(grid, 1, blank, Item.AIR_ITEM),
                new CraftingTransferMaterialAction(Item.AIR_ITEM, original, 0),
                new CraftingTransferMaterialAction(Item.AIR_ITEM, blank, 1),
                new CraftingTakeResultAction(copy, Item.AIR_ITEM),
                new SlotChangeAction(inventory, 0, Item.AIR_ITEM, copy)));

        if (!remainder.equals("missing")) {
            Item returned = remainder.equals("original") ? original : original.clone().setCustomName("modified");
            actions.add(new CraftingTransferMaterialAction(returned, Item.AIR_ITEM, 0));
            actions.add(new SlotChangeAction(inventory, 1, Item.AIR_ITEM, returned));
        }
        CraftingTransaction transaction = new CraftingTransaction(player, actions);
        if (remainder.equals("original")) {
            assertTrue(transaction.execute());
            assertTrue(grid.getItem(0).isNull());
            assertTrue(grid.getItem(1).isNull());
            assertEquals(ItemBookWritten.GENERATION_COPY, ((ItemBookWritten) inventory.getItem(0)).getGeneration());
            assertTrue(inventory.getItem(1).equalsExact(original));
            return;
        }
        assertFalse(transaction.execute());
        assertTrue(grid.getItem(0).equalsExact(original));
        assertTrue(grid.getItem(1).equalsExact(blank));
        assertTrue(inventory.getItem(0).isNull());
        assertTrue(inventory.getItem(1).isNull());
    }

    @Test
    void legacyBookCloningCannotReturnAnOriginalThatWasNeverPresent() {
        Mockito.when(MockServer.get().getCraftingManager()).thenReturn(new CraftingManager());
        ItemBookWritten original = new ItemBookWritten();
        original.writeBook("author", "title", new String[]{"unowned"});
        ItemBookWritten copy = (ItemBookWritten) original.clone();
        copy.setGeneration(ItemBookWritten.GENERATION_COPY);
        Item blank = Item.get(Item.BOOK_AND_QUILL);
        CraftingGrid grid = ui.getBigCraftingGrid();
        grid.setItem(1, blank, false);
        CraftingTransaction transaction = new CraftingTransaction(player, List.of(
                new SlotChangeAction(grid, 1, blank, Item.AIR_ITEM),
                new CraftingTransferMaterialAction(Item.AIR_ITEM, original, 0),
                new CraftingTransferMaterialAction(Item.AIR_ITEM, blank, 1),
                new CraftingTransferMaterialAction(original, Item.AIR_ITEM, 0),
                new CraftingTakeResultAction(copy, Item.AIR_ITEM),
                new SlotChangeAction(inventory, 0, Item.AIR_ITEM, copy)));

        assertFalse(transaction.execute());
        assertTrue(grid.getItem(1).equalsExact(blank));
        assertTrue(inventory.getContents().isEmpty());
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

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void craftingBatchCanSpanMultipleFullAndPartialStacks(boolean pluginAddsNbt) {
        if (!pluginAddsNbt) {
            Mockito.reset(pluginManager);
        }
        CraftingTransaction transaction = stickBatch(17, 68, 0, 1);
        assertTrue(transaction.execute());
        assertTrue(transaction.hasExecuted());
        assertEquals(64, inventory.getItem(0).getCount());
        assertEquals(4, inventory.getItem(1).getCount());
        for (int slot = 0; slot < 2; slot++) {
            assertEquals(Item.STICK, inventory.getItem(slot).getId());
            assertEquals(pluginAddsNbt, inventory.getItem(slot).hasCompoundTag());
            if (pluginAddsNbt) {
                assertDelivered(slot);
            }
        }
    }

    @Test
    void splitBatchCannotOverflowOneDestinationAfterSlotActionsAreCombined() {
        Mockito.reset(pluginManager);
        CraftingTransaction transaction = stickBatch(17, 68, 0, 0);
        assertTrue(transaction.execute());
        assertFalse(transaction.hasExecuted());
        assertEquals(17, ui.getBigCraftingGrid().getItem(0).getCount());
        assertEquals(17, ui.getBigCraftingGrid().getItem(3).getCount());
        assertTrue(inventory.getItem(0).isNull());
    }

    @ParameterizedTest
    @ValueSource(ints = {3, 5, 12, 68})
    void legacyBatchMustPayForTheExactNumberOfRecipes(int count) {
        CraftingTransaction transaction = stickBatch(1, count, 0, 1);
        assertFalse(transaction.execute());
        assertFalse(transaction.hasExecuted());
        Mockito.verify(pluginManager, Mockito.never()).callEvent(Mockito.any(CraftItemEvent.class));
        assertEquals(1, ui.getBigCraftingGrid().getItem(0).getCount());
        assertEquals(1, ui.getBigCraftingGrid().getItem(3).getCount());
        assertTrue(inventory.getItem(0).isNull());
        assertTrue(inventory.getItem(1).isNull());
    }

    @Test
    void oneCraftCannotPublishTheSameResultTwice() {
        Mockito.reset(pluginManager);
        CraftingTransaction transaction = stickBatch(1, 4, 0);
        Item sticks = Item.get(Item.STICK, 0, 4);
        transaction.addAction(new CraftingTakeResultAction(sticks, Item.AIR_ITEM));
        transaction.addAction(new SlotChangeAction(inventory, 1, Item.AIR_ITEM, sticks));

        assertFalse(transaction.execute());
        assertFalse(transaction.hasExecuted());
        assertEquals(1, ui.getBigCraftingGrid().getItem(0).getCount());
        assertEquals(1, ui.getBigCraftingGrid().getItem(3).getCount());
        assertTrue(inventory.getContents().isEmpty());
    }

    @Test
    void fireworkCannotSupplyAnUnlistedRemainder() {
        Mockito.when(MockServer.get().getCraftingManager()).thenReturn(new CraftingManager());
        CraftingGrid grid = ui.getBigCraftingGrid();
        Item paper = Item.get(Item.PAPER);
        Item powder = Item.get(Item.GUNPOWDER);
        Item output = Item.get(Item.FIREWORKS, 0, 3);
        Item extra = Item.get(Item.DIAMOND);
        grid.setItem(0, paper, false);
        grid.setItem(1, powder, false);
        CraftingTransaction transaction = new CraftingTransaction(player, List.of(
                new SlotChangeAction(grid, 0, paper, Item.AIR_ITEM),
                new SlotChangeAction(grid, 1, powder, Item.AIR_ITEM),
                new CraftingTransferMaterialAction(Item.AIR_ITEM, paper, 0),
                new CraftingTransferMaterialAction(Item.AIR_ITEM, powder, 1),
                new CraftingTakeResultAction(output, Item.AIR_ITEM),
                new SlotChangeAction(inventory, 0, Item.AIR_ITEM, output),
                new CraftingTransferMaterialAction(extra, Item.AIR_ITEM, 1),
                new SlotChangeAction(inventory, 1, Item.AIR_ITEM, extra)));

        assertFalse(transaction.execute());
        Mockito.verify(pluginManager, Mockito.never()).callEvent(Mockito.any(CraftItemEvent.class));
        assertTrue(grid.getItem(0).equalsExact(paper));
        assertTrue(grid.getItem(1).equalsExact(powder));
        assertTrue(inventory.getContents().isEmpty());
    }

    @Test
    void legacyBatchReportsRecipeExecutionsBeforePluginEdits() {
        CraftingTransaction transaction = stickBatch(3, 12, 0);
        assertTrue(transaction.execute());
        assertTrue(transaction.hasExecuted());
        Mockito.verify(pluginManager).callEvent(Mockito.argThat(event -> event instanceof CraftItemEvent craft
                && craft.getTransaction() == transaction && craft.getRepetitions() == 3));
        assertEquals(12, inventory.getItem(0).getCount());
        assertDelivered(0);
    }

    private CraftingTransaction stickBatch(int plankPairs, int count, int... destinations) {
        Mockito.when(player.isCreative()).thenReturn(false);
        Mockito.when(MockServer.get().getCraftingManager()).thenReturn(new CraftingManager());
        List<InventoryAction> actions = new ArrayList<>();
        for (int slot : new int[]{0, 3}) {
            Item planks = Item.get(Item.PLANKS, 0, plankPairs);
            assertTrue(ui.getBigCraftingGrid().setItem(slot, planks.clone(), false));
            actions.add(new SlotChangeAction(ui.getBigCraftingGrid(), slot, planks, Item.AIR_ITEM));
            actions.add(new CraftingTransferMaterialAction(Item.AIR_ITEM, planks.clone(), slot));
        }
        actions.add(new CraftingTakeResultAction(Item.get(Item.STICK, 0, count), Item.AIR_ITEM));
        for (int i = 0; i < count; i += 64) {
            actions.add(delivery(destinations[i / 64], Item.get(Item.STICK, 0, Math.min(64, count - i))));
        }
        return new CraftingTransaction(player, actions);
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
        Mockito.verify(player, Mockito.never()).awardAchievement("makeBread");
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
        Mockito.verify(player).awardAchievement("makeBread");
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
    void creativeSmithingSourceAndDestinationReflectTheSamePluginOutput() {
        Item output = Item.get(Item.NETHERITE_SWORD);
        CreativeInventoryAction create = new CreativeInventoryAction(
                output.clone(), Item.AIR_ITEM, CreativeInventoryAction.TYPE_CREATE_ITEM);
        SlotChangeAction destination = delivery(4, output);
        InventoryTransaction transaction = new InventoryTransaction(player, List.of(create, destination));
        Item edited = output.clone().setCustomName("plugin");
        assertTrue(edited.equalsExact(transaction.applyEventOutputToActions(output, edited)));
        assertTrue(edited.equalsExact(create.getSourceItem()));
        assertTrue(edited.equalsExact(destination.getTargetItem()));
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
