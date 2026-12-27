package cn.nukkit.inventory.request;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.event.inventory.CraftItemEvent;
import cn.nukkit.inventory.*;
import cn.nukkit.inventory.special.RepairItemRecipe;
import cn.nukkit.inventory.transaction.ItemStackRequestCraftingTransaction;
import cn.nukkit.item.*;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.ItemStackResponsePacket;
import cn.nukkit.network.protocol.types.inventory.ContainerSlotType;
import cn.nukkit.network.protocol.types.inventory.descriptor.DefaultDescriptor;
import cn.nukkit.network.protocol.types.inventory.descriptor.ItemDescriptorWithCount;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.ItemStackRequest;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.ItemStackRequestSlotData;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.*;
import cn.nukkit.network.protocol.types.inventory.itemstack.response.ItemStackResponseStatus;
import cn.nukkit.plugin.PluginManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.atLeastOnce;

/**
 * 蛋糕（多输出配方：蛋糕 + 3 空桶）ItemStackRequest 合成回归测试（#839）。
 * 客户端流程为 CraftRecipe → Consume×N → Create(slot) → Place，残留物（空桶）也经 Create 交付。
 * <p>
 * Regression tests for cake (multi-output: cake + 3 empty buckets) crafting via
 * ItemStackRequest (#839), covering the documented Consume → Create → Place flow.
 */
class CakeCraftingRequestTest {

    static Player player;
    static PlayerUIInventory ui;
    static PlayerInventory inventory;
    static CraftingManager manager;
    static int cakeNetworkId;
    static int breadNetworkId;
    static PluginManager pluginManager;

    @BeforeAll
    static void init() {
        MockServer.init();
        Item.initCreativeItems();
        // 配方表只读，整个类共享一次构建结果。
        // The recipe tables are read-only, so one instance is built for the whole class.
        manager = new CraftingManager();
    }

    @BeforeEach
    void setUp() {
        MockServer.reset();

        bindPlayer(GameVersion.V1_26_20);

        cakeNetworkId = findNetworkId(Item.CAKE);
        breadNetworkId = findNetworkId(Item.BREAD);
        assertTrue(cakeNetworkId > 0, "cake recipe should be registered");
        assertTrue(breadNetworkId > 0, "bread recipe should be registered");
    }

    static void bindPlayer(GameVersion gameVersion) {
        player = mockPlayer(gameVersion);
        ui = new PlayerUIInventory(player);
        inventory = new PlayerInventory(player);
        cn.nukkit.inventory.PlayerOffhandInventory offhand = new cn.nukkit.inventory.PlayerOffhandInventory(player);
        pluginManager = Mockito.mock(PluginManager.class);
        Mockito.when(player.getUIInventory()).thenReturn(ui);
        Mockito.when(player.getInventory()).thenReturn(inventory);
        Mockito.when(player.getCursorInventory()).thenReturn(ui.getCursorInventory());
        // 打开工作台状态: 3x3 BigCraftingGrid (BlockCraftingTable#onActivate)
        Mockito.when(player.getCraftingGrid()).thenReturn(ui.getBigCraftingGrid());
        Mockito.when(player.getOffhandInventory()).thenReturn(offhand);
        Mockito.when(player.getTopWindow()).thenReturn(Optional.empty());
        Mockito.when(player.getWindowId(inventory)).thenReturn(0);
        Mockito.when(player.getWindowId(ui)).thenReturn(0);
        Mockito.when(player.getWindowId(offhand)).thenReturn(0);
        Mockito.when(player.getServer()).thenReturn(MockServer.get());
        Mockito.when(MockServer.get().getPluginManager()).thenReturn(pluginManager);
        Mockito.when(MockServer.get().getCraftingManager()).thenReturn(manager);
    }

    // A: 不带 Create 直接 Place（多输出不预写输出，须拒绝）
    @Test
    void sequenceA_multiOutputWithoutCreateIsRejected() {
        fillGrid();
        ItemStackRequest request = new ItemStackRequest(1, join(
                craftAction(),
                consumeAll(),
                placeCreatedToHotbar(0, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        ItemStackResponsePacket response = lastResponse();
        assertEquals(ItemStackResponseStatus.ERROR, response.entries.get(0).getResult(),
                "multi-output recipe must go through Create; direct Place has nothing staged");
        assertTrue(inventory.getItem(0).isNull(), "no cake should reach the hotbar");
    }

    // B: #839 场景——Consume 后 Create(0) 取主产物
    @Test
    void sequenceB_craftConsumeCreate0Place() {
        fillGrid();
        ItemStackRequest request = new ItemStackRequest(1, join(
                craftAction(),
                consumeAll(),
                createAction(0),
                placeCreatedToHotbar(0, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertOk();
        assertEquals(Item.CAKE, inventory.getItem(0).getId(), "cake should reach hotbar 0");
        assertEquals(1, inventory.getItem(0).getCount());
    }

    // B2: Consume 后 Create(1) 取残留物（3 空桶）
    @Test
    void sequenceB2_craftConsumeCreate1PlaceBuckets() {
        fillGrid();
        ItemStackRequest request = new ItemStackRequest(1, join(
                craftAction(),
                consumeAll(),
                createAction(1),
                placeCreatedToHotbar(1, 3)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertOk();
        assertEquals(Item.BUCKET, inventory.getItem(1).getId(), "leftover buckets should reach hotbar 1");
        assertEquals(ItemBucket.EMPTY_BUCKET, inventory.getItem(1).getDamage());
        assertEquals(3, inventory.getItem(1).getCount());
    }

    // C: Create 在 Consume 之前的顺序变体
    @Test
    void sequenceC_craftCreatePlaceConsume() {
        fillGrid();
        ItemStackRequest request = new ItemStackRequest(1, join(
                craftAction(),
                createAction(0),
                placeCreatedToHotbar(0, 1),
                consumeAll()
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertOk();
        assertEquals(Item.CAKE, inventory.getItem(0).getId());
    }

    // D: 完整多输出流程：蛋糕与空桶都要送达
    @Test
    void sequenceD_fullMultiOutputDeliversCakeAndBuckets() {
        fillGrid();
        ItemStackRequest request = new ItemStackRequest(1, join(
                craftAction(),
                consumeAll(),
                createAction(0),
                placeCreatedToHotbar(0, 1),
                createAction(1),
                placeCreatedToHotbar(1, 3)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertOk();
        assertEquals(Item.CAKE, inventory.getItem(0).getId(), "cake should reach hotbar 0");
        assertEquals(Item.BUCKET, inventory.getItem(1).getId(), "buckets should reach hotbar 1");
        assertEquals(3, inventory.getItem(1).getCount(), "3 empty buckets returned");
        assertTrue(ui.getBigCraftingGrid().getItem(0).isNull(), "grid consumed");
    }

    // E: 独立请求中的 Create（无 CraftRecipeAction 上下文）拒绝
    @Test
    void sequenceE_createWithoutCraftActionInSameRequestFails() {
        fillGrid();
        ItemStackRequest r1 = new ItemStackRequest(1, join(
                craftAction(),
                consumeAll(),
                createAction(0),
                placeCreatedToHotbar(0, 1)
        ), new String[0]);
        ItemStackRequest r2 = new ItemStackRequest(2, join(
                createAction(1),
                placeCreatedToHotbar(1, 3)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(r1, r2));

        ItemStackResponsePacket response = lastResponse();
        assertEquals(ItemStackResponseStatus.OK, response.entries.get(0).getResult(), "request 1 (cake) succeeds");
        assertEquals(ItemStackResponseStatus.ERROR, response.entries.get(1).getResult(),
                "request 2 has no CraftRecipeAction context");
    }

    // F: 1.21.130 对照（修复非 1.26 独有）
    @Test
    void sequenceF_v1_21_130_multiOutput() {
        bindPlayer(GameVersion.V1_21_130);
        fillGrid();
        ItemStackRequest request = new ItemStackRequest(1, join(
                craftAction(),
                consumeAll(),
                createAction(1),
                placeCreatedToHotbar(1, 3)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertOk();
        assertEquals(Item.BUCKET, inventory.getItem(1).getId());
        assertEquals(3, inventory.getItem(1).getCount());
    }

    // G: 单输出配方（面包）无 Create 的经典流程
    @Test
    void sequenceG_singleOutputBreadWithoutCreateStillWorks() {
        ui.getBigCraftingGrid().setItem(0, Item.get(Item.WHEAT, 0, 1), false);
        ui.getBigCraftingGrid().setItem(1, Item.get(Item.WHEAT, 0, 1), false);
        ui.getBigCraftingGrid().setItem(2, Item.get(Item.WHEAT, 0, 1), false);

        ItemStackRequest request = new ItemStackRequest(1, join(
                new CraftRecipeAction(breadNetworkId, 1),
                new ConsumeAction(1, gridSlot(0)),
                new ConsumeAction(1, gridSlot(1)),
                new ConsumeAction(1, gridSlot(2)),
                placeCreatedToHotbar(0, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertOk();
        assertEquals(Item.BREAD, inventory.getItem(0).getId(), "bread should reach hotbar 0");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void singleOutputCannotBeIssuedTwiceForOneConsumePlan(boolean repeatCraft) {
        for (int slot = 0; slot < 3; slot++) {
            ui.getBigCraftingGrid().setItem(slot, Item.get(Item.WHEAT), false);
        }
        CraftRecipeAction craft = new CraftRecipeAction(breadNetworkId, 1);
        ItemStackRequest request = new ItemStackRequest(1, join(
                craft, placeCreatedToHotbar(0, 1),
                repeatCraft ? craft : createAction(0),
                new ConsumeAction(1, gridSlot(0)),
                new ConsumeAction(1, gridSlot(1)),
                new ConsumeAction(1, gridSlot(2)),
                placeCreatedToHotbar(1, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertEquals(ItemStackResponseStatus.ERROR, lastResponse().entries.get(0).getResult());
        assertTrue(inventory.getContents().isEmpty());
        for (int slot = 0; slot < 3; slot++) {
            assertTrue(ui.getBigCraftingGrid().getItem(slot).equalsExact(Item.get(Item.WHEAT)));
        }
    }

    @Test
    void manualCraftRejectsMaterialReplacedAfterTakingTheResult() {
        for (int slot = 0; slot < 3; slot++) {
            ui.getBigCraftingGrid().setItem(slot, Item.get(Item.WHEAT), false);
        }
        inventory.setItem(12, Item.get(Item.DIRT), false);
        ItemStackRequest request = new ItemStackRequest(19, join(
                new CraftRecipeAction(breadNetworkId, 1),
                placeCreatedToHotbar(0, 1),
                new SwapAction(gridSlot(2), inventorySlot(12)),
                new ConsumeAction(1, gridSlot(0)), new ConsumeAction(1, gridSlot(1)),
                new ConsumeAction(1, gridSlot(2))
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertEquals(ItemStackResponseStatus.ERROR, lastResponse().entries.get(0).getResult());
        assertTrue(inventory.getItem(0).isNull());
        assertEquals(Item.DIRT, inventory.getItem(12).getId());
        for (int slot = 0; slot < 3; slot++) {
            assertTrue(ui.getBigCraftingGrid().getItem(slot).equalsExact(Item.get(Item.WHEAT)));
        }
    }

    @Test
    void eventAuthoredNbtReachesDeliveredSingleAndMultiOutputCrafts() {
        authorCraftOutput("example:craft");
        ui.getBigCraftingGrid().setItem(0, Item.get(Item.WHEAT, 0, 1), false);
        ui.getBigCraftingGrid().setItem(1, Item.get(Item.WHEAT, 0, 1), false);
        ui.getBigCraftingGrid().setItem(2, Item.get(Item.WHEAT, 0, 1), false);
        ItemStackRequest bread = new ItemStackRequest(1, join(
                new CraftRecipeAction(breadNetworkId, 1),
                new ConsumeAction(1, gridSlot(0)),
                new ConsumeAction(1, gridSlot(1)),
                new ConsumeAction(1, gridSlot(2)),
                placeCreatedToHotbar(0, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(bread));
        assertOk();
        assertEquals("example:craft", inventory.getItem(0).getNamedTag().getString("example:origin"));

        Mockito.clearInvocations(player);
        fillGrid();
        ItemStackRequest cake = new ItemStackRequest(2, join(
                craftAction(), consumeAll(), createAction(0), placeCreatedToHotbar(1, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(cake));
        assertOk();
        assertEquals("example:craft", inventory.getItem(1).getNamedTag().getString("example:origin"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void batchMatchesTaggedPluginRecipeBeforeApplyingListenerNbt(boolean auto) {
        Item template = Item.get(Item.PAPER).setCustomName("registered");
        ShapelessRecipe recipe = new ShapelessRecipe(template, List.of(Item.get(Item.FLINT)));
        manager.registerShapelessRecipe(recipe);
        authorCraftOutput("listener");
        Inventory source = auto ? inventory : ui.getBigCraftingGrid();
        source.setItem(auto ? 10 : 0, Item.get(Item.FLINT, 0, 2), false);
        ItemStackRequestAction craft = auto
                ? new AutoCraftRecipeAction(recipe.getNetworkId(), 2, 2, List.of(
                        new ItemDescriptorWithCount(new DefaultDescriptor(Item.FLINT, 0), 2)))
                : new CraftRecipeAction(recipe.getNetworkId(), 2);
        ItemStackRequest request = new ItemStackRequest(14, join(
                craft, new ConsumeAction(2, auto ? inventorySlot(10) : gridSlot(0)),
                createAction(0), placeCreatedToHotbar(7, 2)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertOk();
        Item delivered = inventory.getItem(7);
        assertEquals(2, delivered.getCount());
        assertEquals("registered", delivered.getCustomName());
        assertEquals("listener", delivered.getNamedTag().getString("example:origin"));
        assertFalse(recipe.getResult().getNamedTag().contains("example:origin"));
    }

    @Test
    void craftItemEventConstructorsDefaultAndClampRepetitions() {
        Recipe breadRecipe = manager.getRecipeByNetworkId(breadNetworkId);
        ItemStackRequestCraftingTransaction tx = new ItemStackRequestCraftingTransaction(
                player, List.of(Item.get(Item.WHEAT, 0, 3)), Item.get(Item.BREAD, 0, 1), breadRecipe);

        assertEquals(1, new CraftItemEvent(tx).getRepetitions());
        assertEquals(4, new CraftItemEvent(tx, 4).getRepetitions());
        assertEquals(1, new CraftItemEvent(tx, 0).getRepetitions());
        assertEquals(1, new CraftItemEvent(tx, -3).getRepetitions());
        assertEquals(1, new CraftItemEvent(player, new Item[]{Item.get(Item.WHEAT, 0, 3)}, breadRecipe).getRepetitions());
    }

    @Test
    void craftEventExposesRecipeRepetitionsRatherThanOutputStackSize() {
        int stickNetworkId = findShapedNetworkId(Item.STICK, 4);
        assertTrue(stickNetworkId > 0, "4-stick shaped recipe should be registered");
        AtomicInteger repetitions = new AtomicInteger();
        Mockito.doAnswer(invocation -> {
            if (invocation.getArgument(0) instanceof CraftItemEvent event) {
                repetitions.set(event.getRepetitions());
            }
            return null;
        }).when(pluginManager).callEvent(Mockito.any());
        // Two vertical oak planks produce 4 sticks per craft; 3 repetitions yield 12 sticks.
        ui.getBigCraftingGrid().setItem(0, Item.get(Item.PLANKS, 0, 3), false);
        ui.getBigCraftingGrid().setItem(3, Item.get(Item.PLANKS, 0, 3), false);
        ItemStackRequest sticks = new ItemStackRequest(4, join(
                new CraftRecipeAction(stickNetworkId, 3),
                new ConsumeAction(3, gridSlot(0)),
                new ConsumeAction(3, gridSlot(3)),
                placeCreatedToHotbar(3, 12)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(sticks));

        assertOk();
        assertEquals(3, repetitions.get(), "event must report recipe executions (3), not output stack size (12)");
        assertEquals(Item.STICK, inventory.getItem(3).getId());
        assertEquals(12, inventory.getItem(3).getCount());
    }

    @Test
    void autoCraftPropagatesTimesCraftedAndEventAuthoredOutput() {
        int stickNetworkId = findShapedNetworkId(Item.STICK, 4);
        assertTrue(stickNetworkId > 0, "4-stick shaped recipe should be registered");
        AtomicInteger repetitions = new AtomicInteger();
        Mockito.doAnswer(invocation -> {
            if (invocation.getArgument(0) instanceof CraftItemEvent event) {
                repetitions.set(event.getRepetitions());
                Item output = event.getTransaction().getPrimaryOutput().clone();
                output.setNamedTag(output.getOrCreateNamedTag().putString("example:origin", "example:auto"));
                event.getTransaction().setPrimaryOutput(output);
            }
            return null;
        }).when(pluginManager).callEvent(Mockito.any());
        Item planksA = Item.get(Item.PLANKS, 0, 6).autoAssignStackNetworkId();
        Item planksB = Item.get(Item.PLANKS, 0, 6).autoAssignStackNetworkId();
        inventory.setItem(0, planksA, false);
        inventory.setItem(1, planksB, false);
        List<ItemDescriptorWithCount> descriptors = List.of(
                new ItemDescriptorWithCount(new DefaultDescriptor(Item.PLANKS, 0), 1),
                new ItemDescriptorWithCount(new DefaultDescriptor(Item.PLANKS, 0), 1)
        );
        ItemStackRequest request = new ItemStackRequest(5, join(
                new AutoCraftRecipeAction(stickNetworkId, 3, 3, descriptors),
                new ConsumeAction(3, new ItemStackRequestSlotData(ContainerSlotType.HOTBAR, 0, planksA.getStackNetId(), null)),
                new ConsumeAction(3, new ItemStackRequestSlotData(ContainerSlotType.HOTBAR, 1, planksB.getStackNetId(), null)),
                placeCreatedToHotbar(4, 12)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertOk();
        assertEquals(3, repetitions.get(), "auto-craft must propagate timesCrafted (3) rather than output count (12)");
        assertEquals(Item.STICK, inventory.getItem(4).getId());
        assertEquals(12, inventory.getItem(4).getCount());
        assertEquals("example:auto", inventory.getItem(4).getNamedTag().getString("example:origin"));
    }

    @Test
    void autoCraftMultiOutputAppliesEventAuthoredPrimaryOutput() {
        authorCraftOutput("example:auto-cake");
        Item[] ingredients = new Item[]{
                Item.get(Item.BUCKET, ItemBucket.MILK_BUCKET, 1),
                Item.get(Item.BUCKET, ItemBucket.MILK_BUCKET, 1),
                Item.get(Item.BUCKET, ItemBucket.MILK_BUCKET, 1),
                Item.get(Item.SUGAR, 0, 1),
                Item.get(Item.EGG, 0, 1),
                Item.get(Item.SUGAR, 0, 1),
                Item.get(Item.WHEAT, 0, 1),
                Item.get(Item.WHEAT, 0, 1),
                Item.get(Item.WHEAT, 0, 1)
        };
        List<ItemDescriptorWithCount> descriptors = new ArrayList<>();
        List<ItemStackRequestAction> actions = new ArrayList<>();
        for (int i = 0; i < ingredients.length; i++) {
            Item item = ingredients[i].autoAssignStackNetworkId();
            inventory.setItem(10 + i, item, false);
            descriptors.add(new ItemDescriptorWithCount(new DefaultDescriptor(item.getId(), item.getDamage()), 1));
            actions.add(new ConsumeAction(1, new ItemStackRequestSlotData(
                    ContainerSlotType.INVENTORY, 10 + i, item.getStackNetId(), null)));
        }
        actions.add(0, new AutoCraftRecipeAction(cakeNetworkId, 1, 1, descriptors));
        actions.add(createAction(0));
        actions.add(placeCreatedToHotbar(5, 1));
        actions.add(createAction(1));
        actions.add(placeCreatedToHotbar(6, 3));

        ItemStackRequestHandler.handleRequests(player, List.of(
                new ItemStackRequest(6, actions.toArray(ItemStackRequestAction[]::new), new String[0])));

        assertOk();
        assertEquals(Item.CAKE, inventory.getItem(5).getId());
        assertEquals("example:auto-cake", inventory.getItem(5).getNamedTag().getString("example:origin"));
        assertEquals(Item.BUCKET, inventory.getItem(6).getId());
        assertEquals(3, inventory.getItem(6).getCount());
    }

    @Test
    void autoCraftDynamicMultiRecipeSucceedsWithEventAuthoredOutputAndRepetitions() {
        AtomicInteger repetitions = new AtomicInteger();
        Mockito.doAnswer(invocation -> {
            Object called = invocation.getArgument(0);
            if (called instanceof CraftItemEvent event) {
                repetitions.set(event.getRepetitions());
                Item output = event.getTransaction().getPrimaryOutput().clone();
                output.setNamedTag(output.getOrCreateNamedTag()
                        .putString("example:origin", "example:original").putString("example:audit", "auto-event"));
                event.getTransaction().setPrimaryOutput(output);
            }
            return null;
        }).when(pluginManager).callEvent(Mockito.any());
        RepairItemRecipe repair = manager.getMultiRecipes().values().stream()
                .filter(RepairItemRecipe.class::isInstance)
                .map(RepairItemRecipe.class::cast)
                .findFirst()
                .orElseThrow();
        Item clean = Item.get(Item.DIAMOND_PICKAXE, 1000, 1).autoAssignStackNetworkId();
        Item tagged = Item.get(Item.DIAMOND_PICKAXE, 1000, 1).autoAssignStackNetworkId();
        tagged.setNamedTag(tagged.getOrCreateNamedTag().putString("example:origin", "example:original"));
        inventory.setItem(10, clean, false);
        inventory.setItem(11, tagged, false);
        Item repaired = Item.get(Item.DIAMOND_PICKAXE,
                repair.calculateDamage(1000, 1000, clean.getMaxDurability()), 1);
        List<ItemDescriptorWithCount> descriptors = List.of(
                new ItemDescriptorWithCount(new DefaultDescriptor(Item.DIAMOND_PICKAXE, 1000), 1),
                new ItemDescriptorWithCount(new DefaultDescriptor(Item.DIAMOND_PICKAXE, 1000), 1)
        );
        ItemStackRequest request = new ItemStackRequest(7, join(
                new AutoCraftRecipeAction(repair.getNetworkId(), 1, 1, descriptors),
                new CraftResultsDeprecatedAction(new Item[]{repaired}, 1),
                new ConsumeAction(1, new ItemStackRequestSlotData(ContainerSlotType.INVENTORY, 10, clean.getStackNetId(), null)),
                new ConsumeAction(1, new ItemStackRequestSlotData(ContainerSlotType.INVENTORY, 11, tagged.getStackNetId(), null)),
                placeCreatedToHotbar(7, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertOk();
        assertEquals(1, repetitions.get());
        assertEquals(Item.DIAMOND_PICKAXE, inventory.getItem(7).getId());
        assertEquals("example:original", inventory.getItem(7).getNamedTag().getString("example:origin"));
        assertEquals("auto-event", inventory.getItem(7).getNamedTag().getString("example:audit"));
    }

    @Test
    void autoCraftBatchDynamicMultiRecipePropagatesRepetitionsAndScalesAuthoritativeOutput() {
        MultiRecipe batchDynamic = new MultiRecipe(UUID.fromString("00000000-0000-0000-0000-000000008792")) {
            @Override
            public boolean canExecute(Player p, Item outputItem, List<Item> inputs) {
                return outputItem != null && outputItem.getId() == Item.PAPER
                        && inputs.stream().mapToInt(Item::getCount).sum() == 2;
            }
        };
        manager.registerMultiRecipe(batchDynamic);
        AtomicInteger repetitions = new AtomicInteger();
        Mockito.doAnswer(invocation -> {
            if (invocation.getArgument(0) instanceof CraftItemEvent event) {
                repetitions.set(event.getRepetitions());
                Item output = event.getTransaction().getPrimaryOutput().clone();
                output.setNamedTag(output.getOrCreateNamedTag().putString("example:batch", "yes"));
                event.getTransaction().setPrimaryOutput(output);
            }
            return null;
        }).when(pluginManager).callEvent(Mockito.any());
        Item cane = Item.get(Item.SUGARCANE, 0, 2).autoAssignStackNetworkId();
        inventory.setItem(12, cane, false);
        List<ItemDescriptorWithCount> descriptors = List.of(
                new ItemDescriptorWithCount(new DefaultDescriptor(Item.SUGARCANE, 0), 2)
        );
        ItemStackRequest request = new ItemStackRequest(8, join(
                new AutoCraftRecipeAction(batchDynamic.getNetworkId(), 2, 2, descriptors),
                new CraftResultsDeprecatedAction(new Item[]{Item.get(Item.PAPER, 0, 1)}, 2),
                new ConsumeAction(2, new ItemStackRequestSlotData(ContainerSlotType.INVENTORY, 12, cane.getStackNetId(), null)),
                placeCreatedToHotbar(8, 2)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertOk();
        assertEquals(2, repetitions.get());
        assertEquals(Item.PAPER, inventory.getItem(8).getId());
        assertEquals(2, inventory.getItem(8).getCount());
        assertEquals("yes", inventory.getItem(8).getNamedTag().getString("example:batch"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void autoRepairCannotDeliverTheSameResultTwice(boolean repeatResults) {
        RepairItemRecipe repair = (RepairItemRecipe) manager.getMultiRecipes()
                .get(UUID.fromString(MultiRecipe.TYPE_REPAIR_ITEM));
        Item tool = Item.get(Item.DIAMOND_PICKAXE, 1000, 1);
        Item result = tool.clone();
        result.setDamage(repair.calculateDamage(1000, 1000, tool.getMaxDurability()));
        ItemDescriptorWithCount ingredient = new ItemDescriptorWithCount(new DefaultDescriptor(tool.getId(), 1000), 1);
        inventory.setItem(10, tool.clone().autoAssignStackNetworkId(), false);
        inventory.setItem(11, tool.clone().autoAssignStackNetworkId(), false);
        CraftResultsDeprecatedAction results = new CraftResultsDeprecatedAction(new Item[]{result}, 1);
        ItemStackRequest request = new ItemStackRequest(9, join(
                new AutoCraftRecipeAction(repair.getNetworkId(), 1, 1, List.of(ingredient, ingredient)),
                results,
                new ConsumeAction(1, inventorySlot(10)),
                new ConsumeAction(1, inventorySlot(11)),
                placeCreatedToHotbar(7, 1),
                repeatResults ? results : createAction(0),
                placeCreatedToHotbar(8, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertEquals(ItemStackResponseStatus.ERROR, lastResponse().entries.get(0).getResult());
        assertTrue(inventory.getItem(10).equalsExact(tool));
        assertTrue(inventory.getItem(11).equalsExact(tool));
        assertTrue(inventory.getItem(7).isNull());
        assertTrue(inventory.getItem(8).isNull());
        assertTrue(ui.getItem(PlayerUIComponent.CREATED_ITEM_OUTPUT_UI_SLOT).isNull());
    }

    private static ItemStackRequestSlotData inventorySlot(int slot) {
        return new ItemStackRequestSlotData(ContainerSlotType.INVENTORY, slot, inventory.getItem(slot).getStackNetId(), null);
    }

    private static AutoCraftRecipeAction autoCraftOnce(int networkId, Item... inputs) {
        List<ItemDescriptorWithCount> ingredients = new ArrayList<>();
        for (Item item : inputs) {
            ingredients.add(new ItemDescriptorWithCount(new DefaultDescriptor(item.getId(), item.getDamage()), item.getCount()));
        }
        return new AutoCraftRecipeAction(networkId, 1, 1, ingredients);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void repairRejectsSwappedMaterialAtDebit(boolean auto) {
        RepairItemRecipe repair = (RepairItemRecipe) manager.getMultiRecipes()
                .get(UUID.fromString(MultiRecipe.TYPE_REPAIR_ITEM));
        Item tool = Item.get(Item.DIAMOND_PICKAXE, 1000, 1);
        Item result = tool.clone();
        result.setDamage(repair.calculateDamage(1000, 1000, tool.getMaxDurability()));
        Inventory source = auto ? inventory : ui.getBigCraftingGrid();
        int slot = auto ? 10 : 0;
        source.setItem(slot, tool.clone(), false);
        source.setItem(slot + 1, tool.clone(), false);
        inventory.setItem(12, Item.get(Item.DIRT), false);
        var second = auto ? new ItemStackRequestSlotData(ContainerSlotType.INVENTORY, 11, 0, null) : gridSlot(1);
        ItemStackRequest request = new ItemStackRequest(14, join(
                auto ? autoCraftOnce(repair.getNetworkId(), tool, tool) : new CraftRecipeAction(repair.getNetworkId(), 1),
                new ConsumeAction(1, auto ? inventorySlot(10) : gridSlot(0)),
                new SwapAction(second, inventorySlot(12)),
                new ConsumeAction(1, second),
                new CraftResultsDeprecatedAction(new Item[]{result}, 1),
                placeCreatedToHotbar(7, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertEquals(ItemStackResponseStatus.ERROR, lastResponse().entries.get(0).getResult());
        assertTrue(source.getItem(slot).equalsExact(tool));
        assertTrue(source.getItem(slot + 1).equalsExact(tool));
        assertEquals(Item.DIRT, inventory.getItem(12).getId());
        assertTrue(inventory.getItem(7).isNull());
        assertTrue(ui.getItem(PlayerUIComponent.CREATED_ITEM_OUTPUT_UI_SLOT).isNull());
    }

    @Test
    void autoDyeRejectsBoxSwappedByCraftListener() {
        UserDataShapelessRecipe recipe = shulkerDyeRecipe();
        Item box = Item.get(Item.UNDYED_SHULKER_BOX);
        box.setNamedTag(new CompoundTag().putList(new ListTag<CompoundTag>("Items").add(
                new CompoundTag().putByte("Slot", 0).putShort("id", Item.DIAMOND).putByte("Count", 1))));
        Item dye = Item.get(Item.DYE, ItemDye.BLACK, 1);
        Item empty = Item.get(Item.UNDYED_SHULKER_BOX);
        inventory.setItem(10, box, false);
        inventory.setItem(11, dye, false);
        inventory.setItem(12, empty, false);
        Mockito.doAnswer(invocation -> {
            if (invocation.getArgument(0) instanceof CraftItemEvent event) {
                assertEquals(box.getNamedTag(), event.getTransaction().getPrimaryOutput().getNamedTag());
                inventory.setItem(10, empty, false);
                inventory.setItem(12, box, false);
            }
            return null;
        }).when(pluginManager).callEvent(Mockito.any());
        ItemStackRequest request = new ItemStackRequest(15, join(
                autoCraftOnce(recipe.getNetworkId(), box, dye),
                new ConsumeAction(1, new ItemStackRequestSlotData(ContainerSlotType.INVENTORY, 10, 0, null)),
                new ConsumeAction(1, inventorySlot(11)), placeCreatedToHotbar(7, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        Mockito.verify(pluginManager).callEvent(Mockito.any(CraftItemEvent.class));
        assertEquals(ItemStackResponseStatus.ERROR, lastResponse().entries.get(0).getResult());
        assertEquals(1, inventory.getContents().values().stream().filter(box::equalsExact).count());
        assertEquals(1, inventory.getContents().values().stream().filter(empty::equalsExact).count());
        assertTrue(inventory.getItem(11).equalsExact(dye));
        assertTrue(inventory.getItem(7).isNull());
        assertTrue(ui.getItem(PlayerUIComponent.CREATED_ITEM_OUTPUT_UI_SLOT).isNull());
    }

    @Test
    void failedDyeRollsBackBothSidesOfListenerSwap() {
        CraftingGrid grid = ui.getBigCraftingGrid();
        Item box = Item.get(Item.UNDYED_SHULKER_BOX).setCustomName("Supplies");
        Item empty = Item.get(Item.UNDYED_SHULKER_BOX);
        Item dye = Item.get(Item.DYE, ItemDye.BLACK, 1);
        grid.setItem(0, box, false);
        grid.setItem(1, dye, false);
        inventory.setItem(12, empty, false);
        Mockito.doAnswer(invocation -> {
            if (invocation.getArgument(0) instanceof CraftItemEvent) {
                grid.setItem(0, empty, false);
                inventory.setItem(12, box, false);
            }
            return null;
        }).when(pluginManager).callEvent(Mockito.any());
        ItemStackRequest request = new ItemStackRequest(21, join(
                new CraftRecipeAction(shulkerDyeRecipe().getNetworkId(), 1),
                new ConsumeAction(1, gridSlot(0)), new ConsumeAction(1, gridSlot(1)),
                placeCreatedToHotbar(7, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        Mockito.verify(pluginManager).callEvent(Mockito.any(CraftItemEvent.class));
        assertEquals(ItemStackResponseStatus.ERROR, lastResponse().entries.get(0).getResult());
        assertTrue(grid.getItem(0).equalsExact(box));
        assertTrue(grid.getItem(1).equalsExact(dye));
        assertTrue(inventory.getItem(12).equalsExact(empty));
        assertTrue(inventory.getItem(7).isNull());
    }

    @Test
    void autoCraftCannotBypassStonecutterInputsWithRequestedCount() {
        StonecutterRecipe recipe = manager.getStonecutterRecipes().stream()
                .filter(r -> r.getResult().getCount() == 1).findFirst().orElseThrow();
        ItemStackRequest request = new ItemStackRequest(22, join(
                new AutoCraftRecipeAction(recipe.getNetworkId(), 12, 0, List.of()),
                placeCreatedToHotbar(7, 12)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertEquals(ItemStackResponseStatus.ERROR, lastResponse().entries.get(0).getResult());
        Mockito.verify(pluginManager, Mockito.never()).callEvent(Mockito.any(CraftItemEvent.class));
        assertTrue(inventory.getItem(7).isNull());
        assertTrue(ui.getItem(PlayerUIComponent.CREATED_ITEM_OUTPUT_UI_SLOT).isNull());
    }

    @Test
    void manualDyeCannotUseAnotherBoxFromInventory() {
        Item box = Item.get(Item.UNDYED_SHULKER_BOX).setCustomName("Supplies");
        Item dye = Item.get(Item.DYE, ItemDye.BLACK, 1);
        ui.getBigCraftingGrid().setItem(0, box, false);
        ui.getBigCraftingGrid().setItem(1, dye, false);
        inventory.setItem(12, Item.get(Item.UNDYED_SHULKER_BOX), false);
        ItemStackRequest request = new ItemStackRequest(16, join(
                new CraftRecipeAction(shulkerDyeRecipe().getNetworkId(), 1),
                new ConsumeAction(1, inventorySlot(12)), new ConsumeAction(1, gridSlot(1)),
                placeCreatedToHotbar(7, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertEquals(ItemStackResponseStatus.ERROR, lastResponse().entries.get(0).getResult());
        assertTrue(ui.getBigCraftingGrid().getItem(0).equalsExact(box));
        assertTrue(ui.getBigCraftingGrid().getItem(1).equalsExact(dye));
        assertEquals(Item.UNDYED_SHULKER_BOX, inventory.getItem(12).getId());
        assertTrue(inventory.getItem(7).isNull());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void dyeingPreservesBoxAndListenerNbtWhenNamedDyeIsConsumedFirst(boolean auto) {
        authorCraftOutput("example:dye");
        UserDataShapelessRecipe recipe = shulkerDyeRecipe();
        Item box = Item.get(Item.UNDYED_SHULKER_BOX).setCustomName("Supplies");
        Item dye = Item.get(Item.DYE, ItemDye.BLACK, 1).setCustomName("Ink");
        Inventory source = auto ? inventory : ui.getBigCraftingGrid();
        int slot = auto ? 10 : 0;
        source.setItem(slot, box, false);
        source.setItem(slot + 1, dye, false);
        ItemStackRequest request = new ItemStackRequest(20, join(
                auto ? autoCraftOnce(recipe.getNetworkId(), box, dye) : new CraftRecipeAction(recipe.getNetworkId(), 1),
                new ConsumeAction(1, auto ? inventorySlot(11) : gridSlot(1)),
                new ConsumeAction(1, auto ? inventorySlot(10) : gridSlot(0)),
                placeCreatedToHotbar(7, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertOk();
        assertTrue(source.getItem(slot).isNull());
        assertTrue(source.getItem(slot + 1).isNull());
        Item delivered = inventory.getItem(7);
        assertEquals("Supplies", delivered.getCustomName());
        assertEquals("example:dye", delivered.getNamedTag().getString("example:origin"));
    }

    private static UserDataShapelessRecipe shulkerDyeRecipe() {
        return manager.getRecipes().stream()
                .filter(UserDataShapelessRecipe.class::isInstance)
                .map(UserDataShapelessRecipe.class::cast)
                .filter(recipe -> recipe.getResult().getId() == Item.SHULKER_BOX && recipe.getIngredientList()
                        .stream().anyMatch(item -> item.getId() == Item.UNDYED_SHULKER_BOX))
                .findFirst().orElseThrow();
    }

    @Test
    void manualRepairCanReportItsResultAfterDebitingBothInputs() {
        RepairItemRecipe repair = (RepairItemRecipe) manager.getMultiRecipes()
                .get(UUID.fromString(MultiRecipe.TYPE_REPAIR_ITEM));
        Item tool = Item.get(Item.DIAMOND_PICKAXE, 1000, 1);
        Item result = tool.clone();
        result.setDamage(repair.calculateDamage(1000, 1000, tool.getMaxDurability()));
        ui.getBigCraftingGrid().setItem(0, tool.clone(), false);
        ui.getBigCraftingGrid().setItem(1, tool.clone(), false);
        ItemStackRequest request = new ItemStackRequest(12, join(
                new CraftRecipeAction(repair.getNetworkId(), 1),
                new ConsumeAction(1, gridSlot(0)), new ConsumeAction(1, gridSlot(1)),
                new CraftResultsDeprecatedAction(new Item[]{result}, 1),
                createAction(0), placeCreatedToHotbar(7, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertOk();
        assertTrue(inventory.getItem(7).equalsExact(result));
        assertTrue(ui.getBigCraftingGrid().getItem(0).isNull());
        assertTrue(ui.getBigCraftingGrid().getItem(1).isNull());
        Mockito.verify(pluginManager).callEvent(Mockito.any(CraftItemEvent.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {MultiRecipe.TYPE_MAP_EXTENDING, MultiRecipe.TYPE_MAP_UPGRADING})
    void unsupportedMapChangesCannotConsumePaper(String id) {
        MultiRecipe recipe = manager.getMultiRecipes().get(UUID.fromString(id));
        Item map = new ItemMap();
        Item paper = Item.get(Item.PAPER, 0, 8);
        inventory.setItem(10, map, false);
        inventory.setItem(11, paper, false);
        ItemStackRequest request = new ItemStackRequest(18, join(
                autoCraftOnce(recipe.getNetworkId(), map, paper),
                new CraftResultsDeprecatedAction(new Item[]{map.clone()}, 1),
                new ConsumeAction(1, inventorySlot(10)), new ConsumeAction(8, inventorySlot(11)),
                placeCreatedToHotbar(7, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertEquals(ItemStackResponseStatus.ERROR, lastResponse().entries.get(0).getResult());
        Mockito.verify(pluginManager, Mockito.never()).callEvent(Mockito.any(CraftItemEvent.class));
        assertTrue(inventory.getItem(10).equalsExact(map));
        assertTrue(inventory.getItem(11).equalsExact(paper));
        assertTrue(inventory.getItem(7).isNull());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void bookCloningKeepsTheOriginalAndConsumesOnlyTheBlank(boolean auto) {
        MultiRecipe recipe = manager.getMultiRecipes().get(UUID.fromString(MultiRecipe.TYPE_BOOK_CLONING));
        ItemBookWritten original = new ItemBookWritten();
        original.writeBook("author", "title", new String[]{"original"});
        ItemBookWritten copy = (ItemBookWritten) original.clone();
        copy.setGeneration(ItemBookWritten.GENERATION_COPY);
        Item blank = Item.get(Item.BOOK_AND_QUILL);
        Inventory source = auto ? inventory : ui.getBigCraftingGrid();
        int slot = auto ? 10 : 0;
        source.setItem(slot, original, false);
        source.setItem(slot + 1, blank, false);
        ItemStackRequest request = new ItemStackRequest(17, join(
                auto ? autoCraftOnce(recipe.getNetworkId(), original, blank) : new CraftRecipeAction(recipe.getNetworkId(), 1),
                new CraftResultsDeprecatedAction(auto ? new Item[]{copy, original} : new Item[]{copy}, 1),
                new ConsumeAction(1, auto ? inventorySlot(10) : gridSlot(0)),
                new ConsumeAction(1, auto ? inventorySlot(11) : gridSlot(1)),
                createAction(0), placeCreatedToHotbar(7, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertOk();
        assertTrue(source.getItem(slot).equalsExact(original));
        assertTrue(source.getItem(slot + 1).isNull());
        assertTrue(inventory.getItem(7).equalsExact(copy));
        assertTrue(ui.getItem(PlayerUIComponent.CREATED_ITEM_OUTPUT_UI_SLOT).isNull());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void invalidBookOutputOrUnpaidBatchIsRejectedBeforeThePluginEvent(int times) {
        MultiRecipe recipe = manager.getMultiRecipes().get(UUID.fromString(MultiRecipe.TYPE_BOOK_CLONING));
        ItemBookWritten original = new ItemBookWritten();
        original.writeBook("author", "title", new String[]{"original"});
        ItemBookWritten copy = (ItemBookWritten) original.clone();
        copy.setGeneration(ItemBookWritten.GENERATION_COPY);
        Item blank = Item.get(Item.BOOK_AND_QUILL);
        inventory.setItem(10, original, false);
        inventory.setItem(11, blank, false);
        Item reported = times == 1 ? Item.get(Item.DIAMOND) : copy;
        List<ItemDescriptorWithCount> ingredients = List.of(
                new ItemDescriptorWithCount(new DefaultDescriptor(Item.WRITTEN_BOOK, 0), 1),
                new ItemDescriptorWithCount(new DefaultDescriptor(Item.BOOK_AND_QUILL, 0), 1));
        ItemStackRequest request = new ItemStackRequest(13, join(
                new AutoCraftRecipeAction(recipe.getNetworkId(), times, times, ingredients),
                new CraftResultsDeprecatedAction(new Item[]{reported}, times),
                new ConsumeAction(1, inventorySlot(10)), new ConsumeAction(1, inventorySlot(11)),
                placeCreatedToHotbar(7, times)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertEquals(ItemStackResponseStatus.ERROR, lastResponse().entries.get(0).getResult());
        Mockito.verify(pluginManager, Mockito.never()).callEvent(Mockito.any(CraftItemEvent.class));
        assertTrue(inventory.getItem(10).equalsExact(original));
        assertTrue(inventory.getItem(11).equalsExact(blank));
        assertTrue(inventory.getItem(7).isNull());
    }

    @ParameterizedTest
    @ValueSource(strings = {"small", "corner", "single", "uneven", "valid"})
    void brickPotBaseRecipeRequiresOneDebitPerSideAndCraft(String layout) {
        boolean small = layout.equals("small");
        CraftingGrid grid = small ? ui.getCraftingGrid() : ui.getBigCraftingGrid();
        Mockito.when(player.getCraftingGrid()).thenReturn(grid);
        Item pot = Item.fromString("minecraft:decorated_pot");
        int recipeId = findNetworkId(pot.getId());
        assertTrue(recipeId > 0);
        int[] slots = switch (layout) {
            case "small" -> new int[]{0, 1, 2, 3};
            case "corner" -> new int[]{0, 3, 5, 7};
            case "single" -> new int[]{1};
            default -> new int[]{1, 3, 5, 7};
        };
        List<ItemStackRequestAction> actions = new ArrayList<>();
        actions.add(new CraftRecipeAction(recipeId, 2));
        for (int slot : slots) {
            int count = layout.equals("uneven") ? (slot == 1 ? 5 : 1) : 8 / slots.length;
            grid.setItem(slot, Item.get(Item.BRICK, 0, count), false);
            var source = small ? new ItemStackRequestSlotData(ContainerSlotType.CRAFTING_INPUT, 28 + slot, 0, null) : gridSlot(slot);
            actions.add(new ConsumeAction(count, source));
        }
        actions.add(createAction(0));
        actions.add(placeCreatedToHotbar(7, 2));
        var request = new ItemStackRequest(11, actions.toArray(ItemStackRequestAction[]::new), new String[0]);
        ItemStackRequestHandler.handleRequests(player, List.of(request));

        if (layout.equals("valid")) {
            assertOk();
            pot.setCount(2);
            assertTrue(pot.equalsExact(inventory.getItem(7)));
            assertTrue(grid.isEmpty());
        } else {
            assertEquals(ItemStackResponseStatus.ERROR, lastResponse().entries.get(0).getResult());
            assertEquals(8, grid.getContents().values().stream().mapToInt(Item::getCount).sum());
            assertTrue(inventory.getItem(7).isNull());
            Mockito.verify(pluginManager, Mockito.never()).callEvent(Mockito.any(CraftItemEvent.class));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void brickPotBaseRecipeBookRequiresAWorkbench(boolean atTable) {
        if (!atTable) {
            Mockito.when(player.getCraftingGrid()).thenReturn(ui.getCraftingGrid());
        }
        Item pot = Item.fromString("minecraft:decorated_pot");
        Item bricks = Item.get(Item.BRICK, 0, 8);
        inventory.setItem(10, bricks, false);
        var ingredient = new ItemDescriptorWithCount(new DefaultDescriptor(Item.BRICK, 0), 8);
        var request = new ItemStackRequest(11, join(
                new AutoCraftRecipeAction(findNetworkId(pot.getId()), 2, 2, List.of(ingredient)),
                new ConsumeAction(8, inventorySlot(10)), createAction(0), placeCreatedToHotbar(7, 2)
        ), new String[0]);
        ItemStackRequestHandler.handleRequests(player, List.of(request));

        if (atTable) {
            assertOk();
            pot.setCount(2);
            assertTrue(pot.equalsExact(inventory.getItem(7)));
            assertTrue(inventory.getItem(10).isNull());
        } else {
            assertEquals(ItemStackResponseStatus.ERROR, lastResponse().entries.get(0).getResult());
            assertTrue(inventory.getItem(10).equalsExact(bricks));
            assertTrue(inventory.getItem(7).isNull());
            Mockito.verify(pluginManager, Mockito.never()).callEvent(Mockito.any(CraftItemEvent.class));
        }
    }

    @ParameterizedTest
    @CsvSource({"1, 3, 1", "1, 3, 2", "0, 3, 1", "1, 5, 1"})
    void decoratedPotUsesGridPositionsRegardlessOfConsumeOrder(int back, int left, int times) {
        MultiRecipe recipe = manager.getMultiRecipes().get(UUID.fromString(MultiRecipe.TYPE_DECORATED_POT_RECIPE));
        CraftingGrid grid = ui.getBigCraftingGrid();
        int[] slots = {back, left, 8 - left, 7};
        String[] names = {"heart_pottery_sherd", "brick", "angler_pottery_sherd", "skull_pottery_sherd"};
        ListTag<StringTag> sides = new ListTag<>("sherds");
        for (int i = 0; i < slots.length; i++) {
            Item item = Item.fromString("minecraft:" + names[i]);
            item.setCount(times);
            grid.setItem(slots[i], item, false);
            sides.add(new StringTag("", item.getNamespaceId()));
        }
        Item pot = Item.fromString("minecraft:decorated_pot").setNamedTag(new CompoundTag().putList(sides));
        ItemStackRequest request = new ItemStackRequest(10, join(
                new CraftRecipeAction(recipe.getNetworkId(), times),
                new CraftResultsDeprecatedAction(new Item[]{pot}, times),
                new ConsumeAction(times, gridSlot(7)), new ConsumeAction(times, gridSlot(left)),
                new ConsumeAction(times, gridSlot(back)), new ConsumeAction(times, gridSlot(8 - left)),
                createAction(0), placeCreatedToHotbar(7, times)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        if (back == 1 && left == 3) {
            assertOk();
            pot.setCount(times);
            assertTrue(pot.equalsExact(inventory.getItem(7)));
            assertTrue(grid.isEmpty());
        } else {
            assertEquals(ItemStackResponseStatus.ERROR, lastResponse().entries.get(0).getResult());
            assertTrue(inventory.getItem(7).isNull());
            for (int slot : slots) {
                assertEquals(times, grid.getItem(slot).getCount());
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"8, true", "7, true", "8, false"})
    void potRecipeBookNeedsAWorkbenchAndFourBricksPerPot(int count, boolean atTable) {
        MultiRecipe recipe = manager.getMultiRecipes().get(UUID.fromString(MultiRecipe.TYPE_DECORATED_POT_RECIPE));
        if (!atTable) {
            Mockito.when(player.getCraftingGrid()).thenReturn(ui.getCraftingGrid());
        }
        Item bricks = Item.get(Item.BRICK, 0, count);
        inventory.setItem(10, bricks, false);
        Item pot = Item.fromString("minecraft:decorated_pot");
        var ingredient = new ItemDescriptorWithCount(new DefaultDescriptor(Item.BRICK, 0), count);
        ItemStackRequest request = new ItemStackRequest(11, join(
                new AutoCraftRecipeAction(recipe.getNetworkId(), 2, 2, List.of(ingredient)),
                new CraftResultsDeprecatedAction(new Item[]{pot}, 2),
                new ConsumeAction(count, inventorySlot(10)), createAction(0), placeCreatedToHotbar(7, 2)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        if (atTable && count == 8) {
            assertOk();
            pot.setCount(2);
            assertTrue(pot.equalsExact(inventory.getItem(7)));
            assertTrue(inventory.getItem(10).isNull());
        } else {
            assertEquals(ItemStackResponseStatus.ERROR, lastResponse().entries.get(0).getResult());
            assertTrue(inventory.getItem(10).equalsExact(bricks));
            assertTrue(inventory.getItem(7).isNull());
            Mockito.verify(pluginManager, Mockito.never()).callEvent(Mockito.any(CraftItemEvent.class));
        }
    }

    @ParameterizedTest
    @CsvSource({"4, 1, 12", "12, 1, 12", "1, 4, 1", "3, 4, 1"})
    void potRecipeBookCanGroupOrSplitDebitsAcrossInventorySlots(int count, int descriptors, int slots) {
        MultiRecipe recipe = manager.getMultiRecipes().get(UUID.fromString(MultiRecipe.TYPE_DECORATED_POT_RECIPE));
        Item pot = Item.fromString("minecraft:decorated_pot");
        var ingredient = new ItemDescriptorWithCount(new DefaultDescriptor(Item.BRICK, 0), count);
        ConsumeAction[] consumes = new ConsumeAction[slots];
        for (int offset = 0; offset < slots; offset++) {
            inventory.setItem(10 + offset, Item.get(Item.BRICK, 0, 12 / slots), false);
            consumes[offset] = new ConsumeAction(12 / slots, inventorySlot(10 + offset));
        }
        ItemStackRequest request = new ItemStackRequest(12, join(
                new AutoCraftRecipeAction(recipe.getNetworkId(), 3, 3, Collections.nCopies(descriptors, ingredient)),
                new CraftResultsDeprecatedAction(new Item[]{pot}, 3),
                consumes, createAction(0), placeCreatedToHotbar(7, 3)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertOk();
        pot.setCount(3);
        assertTrue(pot.equalsExact(inventory.getItem(7)));
        for (int i = 10; i < 10 + slots; i++) {
            assertTrue(inventory.getItem(i).isNull());
        }
    }

    @ParameterizedTest
    @CsvSource({"false, 1", "true, 1", "true, 3"})
    void dynamicFireworkIsRebuiltBeforePluginEdits(boolean auto, int flight) {
        MultiRecipe recipe = manager.getMultiRecipes().get(UUID.fromString(MultiRecipe.TYPE_FIREWORKS));
        ItemFirework reported = new ItemFirework(0, 3);
        reported.setFlight(flight == 3 ? 1 : 3);
        reported.setCustomName("client");
        AtomicInteger events = new AtomicInteger();
        Mockito.doAnswer(invocation -> {
            if (invocation.getArgument(0) instanceof CraftItemEvent event) {
                events.incrementAndGet();
                assertSame(recipe, event.getRecipe());
                assertEquals(2, event.getRepetitions());
                Item output = event.getTransaction().getPrimaryOutput().clone();
                assertEquals(flight, ((ItemFirework) output).getFlight());
                assertEquals(3, output.getCount());
                assertFalse(output.hasCustomName());
                event.getTransaction().setPrimaryOutput(output.setCustomName("plugin"));
            }
            return null;
        }).when(pluginManager).callEvent(Mockito.any());
        Item paper = Item.get(Item.PAPER, 0, 2);
        Item powder = Item.get(Item.GUNPOWDER, 0, 2 * flight);
        Inventory source = auto ? inventory : ui.getBigCraftingGrid();
        int slot = auto ? 10 : 0;
        source.setItem(slot, paper, false);
        source.setItem(slot + 1, powder, false);
        ItemStackRequestAction craft = auto
                ? new AutoCraftRecipeAction(recipe.getNetworkId(), 2, 0, List.of(
                        new ItemDescriptorWithCount(new DefaultDescriptor(Item.PAPER, 0), 2),
                        new ItemDescriptorWithCount(new DefaultDescriptor(Item.GUNPOWDER, 0), 2 * flight)))
                : new CraftRecipeAction(recipe.getNetworkId(), 2);
        ItemStackRequest request = new ItemStackRequest(10, join(
                craft, new CraftResultsDeprecatedAction(new Item[]{reported}, 2),
                new ConsumeAction(2, auto ? inventorySlot(10) : gridSlot(0)),
                new ConsumeAction(2 * flight, auto ? inventorySlot(11) : gridSlot(1)),
                createAction(0), placeCreatedToHotbar(7, 6)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertOk();
        assertEquals(1, events.get());
        ItemFirework delivered = assertInstanceOf(ItemFirework.class, inventory.getItem(7));
        assertEquals(6, delivered.getCount());
        assertEquals(flight, delivered.getFlight());
        assertEquals("plugin", delivered.getCustomName());
        assertTrue(source.getItem(slot).isNull());
        assertTrue(source.getItem(slot + 1).isNull());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void oneSetOfFireworkIngredientsCannotPayForTwoCrafts(boolean auto) {
        MultiRecipe recipe = manager.getMultiRecipes().get(UUID.fromString(MultiRecipe.TYPE_FIREWORKS));
        Inventory source = auto ? inventory : ui.getBigCraftingGrid();
        int slot = auto ? 10 : 0;
        source.setItem(slot, Item.get(Item.PAPER, 0, 2), false);
        source.setItem(slot + 1, Item.get(Item.GUNPOWDER, 0, 2), false);
        ItemStackRequestAction craft = auto
                ? new AutoCraftRecipeAction(recipe.getNetworkId(), 2, 2, List.of(
                        new ItemDescriptorWithCount(new DefaultDescriptor(Item.PAPER, 0), 1),
                        new ItemDescriptorWithCount(new DefaultDescriptor(Item.GUNPOWDER, 0), 1)))
                : new CraftRecipeAction(recipe.getNetworkId(), 2);
        ItemStackRequest request = new ItemStackRequest(11, join(
                craft, new CraftResultsDeprecatedAction(new Item[]{new ItemFirework(0, 3)}, 2),
                new ConsumeAction(1, auto ? inventorySlot(10) : gridSlot(0)),
                new ConsumeAction(1, auto ? inventorySlot(11) : gridSlot(1)),
                placeCreatedToHotbar(7, 6)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertEquals(ItemStackResponseStatus.ERROR, lastResponse().entries.get(0).getResult());
        Mockito.verify(pluginManager, Mockito.never()).callEvent(Mockito.any(CraftItemEvent.class));
        assertTrue(inventory.getItem(7).isNull());
        assertEquals(2, source.getItem(slot).getCount());
        assertEquals(2, source.getItem(slot + 1).getCount());
    }

    @Test
    void eventAuthoredNbtReachesDeliveredDynamicMultiRecipeOutput() {
        Mockito.doAnswer(invocation -> {
            Object called = invocation.getArgument(0);
            if (called instanceof CraftItemEvent event) {
                Item output = event.getTransaction().getPrimaryOutput().clone();
                output.setNamedTag(output.getOrCreateNamedTag()
                        .putString("example:origin", "example:original").putString("example:audit", "event"));
                event.getTransaction().setPrimaryOutput(output);
            }
            return null;
        }).when(pluginManager).callEvent(Mockito.any());
        RepairItemRecipe repair = manager.getMultiRecipes().values().stream()
                .filter(RepairItemRecipe.class::isInstance)
                .map(RepairItemRecipe.class::cast)
                .findFirst()
                .orElseThrow();
        Item clean = Item.get(Item.DIAMOND_PICKAXE, 1000, 1);
        Item tagged = Item.get(Item.DIAMOND_PICKAXE, 1000, 1);
        tagged.setNamedTag(tagged.getOrCreateNamedTag().putString("example:origin", "example:original"));
        ui.getBigCraftingGrid().setItem(0, clean, false);
        ui.getBigCraftingGrid().setItem(1, tagged, false);
        Item repaired = Item.get(Item.DIAMOND_PICKAXE,
                repair.calculateDamage(1000, 1000, clean.getMaxDurability()), 1);
        ItemStackRequest request = new ItemStackRequest(3, join(
                new CraftRecipeAction(repair.getNetworkId(), 1),
                new CraftResultsDeprecatedAction(new Item[]{repaired}, 1),
                new ConsumeAction(1, gridSlot(0)),
                new ConsumeAction(1, gridSlot(1)),
                createAction(0),
                placeCreatedToHotbar(2, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        assertOk();
        assertEquals("example:original", inventory.getItem(2).getNamedTag().getString("example:origin"));
        assertEquals("event", inventory.getItem(2).getNamedTag().getString("example:audit"));
    }

    private static void authorCraftOutput(String origin) {
        Mockito.doAnswer(invocation -> {
            Object called = invocation.getArgument(0);
            if (called instanceof CraftItemEvent event) {
                Item output = event.getTransaction().getPrimaryOutput().clone();
                assertNotNull(output, "CraftItemEvent must never expose a null output");
                output.setNamedTag(output.getOrCreateNamedTag().putString("example:origin", origin));
                event.getTransaction().setPrimaryOutput(output);
            }
            return null;
        }).when(pluginManager).callEvent(Mockito.any());
    }

    // H: 同一输出重复 Create
    @Test
    void sequenceH_duplicateCreateSameSlotRejected() {
        fillGrid();
        ItemStackRequest request = new ItemStackRequest(1, join(
                craftAction(),
                consumeAll(),
                createAction(0),
                placeCreatedToHotbar(0, 1),
                createAction(0),
                placeCreatedToHotbar(2, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        ItemStackResponsePacket response = lastResponse();
        assertEquals(ItemStackResponseStatus.ERROR, response.entries.get(0).getResult(),
                "duplicate Create of the same output slot must be rejected");
        assertTrue(inventory.getItem(2).isNull(), "no duplicated cake in hotbar 2");
    }

    // I: 不带 Consume（材料未消耗不得产出）
    @Test
    void sequenceI_createWithoutConsumeRejected() {
        fillGrid();
        ItemStackRequest request = new ItemStackRequest(1, join(
                craftAction(),
                createAction(0),
                placeCreatedToHotbar(0, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        ItemStackResponsePacket response = lastResponse();
        assertEquals(ItemStackResponseStatus.ERROR, response.entries.get(0).getResult(),
                "consume plan validation must reject crafting without Consume actions");
        assertTrue(inventory.getItem(0).isNull(), "no free cake");
        assertFalse(ui.getBigCraftingGrid().getItem(0).isNull(), "grid rolled back");
    }

    private static void assertOk() {
        ItemStackResponsePacket response = lastResponse();
        assertNotNull(response, "response packet expected");
        assertEquals(ItemStackResponseStatus.OK, response.entries.get(0).getResult());
    }

    static ItemStackResponsePacket lastResponse() {
        try {
            ArgumentCaptor<DataPacket> captor = ArgumentCaptor.forClass(DataPacket.class);
            Mockito.verify(player, atLeastOnce()).dataPacket(captor.capture());
            ItemStackResponsePacket found = null;
            for (DataPacket packet : captor.getAllValues()) {
                if (packet instanceof ItemStackResponsePacket) {
                    found = (ItemStackResponsePacket) packet;
                }
            }
            return found;
        } catch (Exception e) {
            return null;
        }
    }

    static void fillGrid() {
        // 原版蛋糕摆法: 上排牛奶桶、中排糖-蛋-糖、下排小麦
        cn.nukkit.inventory.CraftingGrid grid = ui.getBigCraftingGrid();
        grid.setItem(0, Item.get(Item.BUCKET, ItemBucket.MILK_BUCKET, 1), false);
        grid.setItem(1, Item.get(Item.BUCKET, ItemBucket.MILK_BUCKET, 1), false);
        grid.setItem(2, Item.get(Item.BUCKET, ItemBucket.MILK_BUCKET, 1), false);
        grid.setItem(3, Item.get(Item.SUGAR, 0, 1), false);
        grid.setItem(4, Item.get(Item.EGG, 0, 1), false);
        grid.setItem(5, Item.get(Item.SUGAR, 0, 1), false);
        grid.setItem(6, Item.get(Item.WHEAT, 0, 1), false);
        grid.setItem(7, Item.get(Item.WHEAT, 0, 1), false);
        grid.setItem(8, Item.get(Item.WHEAT, 0, 1), false);
    }

    // J: 多输出配方 times>1
    @Test
    void sequenceJ_multiOutputWithTimesCraftedAboveOneRejected() {
        fillGrid();
        ItemStackRequest request = new ItemStackRequest(1, join(
                new CraftRecipeAction(cakeNetworkId, 2),
                createAction(0),
                placeCreatedToHotbar(0, 1)
        ), new String[0]);

        ItemStackRequestHandler.handleRequests(player, List.of(request));

        ItemStackResponsePacket response = lastResponse();
        assertEquals(ItemStackResponseStatus.ERROR, response.entries.get(0).getResult(),
                "multi-output craft with numberOfRequestedCrafts=2 must be rejected");
        assertTrue(inventory.getItem(0).isNull(), "no oversized cake stack");
    }

    @SafeVarargs
    static ItemStackRequestAction[] join(Object... parts) {
        List<ItemStackRequestAction> actions = new ArrayList<>();
        for (Object part : parts) {
            if (part instanceof ItemStackRequestAction action) {
                actions.add(action);
            } else if (part instanceof ItemStackRequestAction[] arr) {
                actions.addAll(List.of(arr));
            }
        }
        return actions.toArray(new ItemStackRequestAction[0]);
    }

    static CraftRecipeAction craftAction() {
        return new CraftRecipeAction(cakeNetworkId, 1);
    }

    static ConsumeAction[] consumeAll() {
        List<ConsumeAction> actions = new ArrayList<>();
        for (int slot = 0; slot < 9; slot++) {
            actions.add(new ConsumeAction(1, gridSlot(slot)));
        }
        return actions.toArray(new ConsumeAction[0]);
    }

    static CreateAction createAction(int slot) {
        return new CreateAction(slot);
    }

    static PlaceAction placeCreatedToHotbar(int hotbarSlot, int count) {
        return new PlaceAction(count,
                new ItemStackRequestSlotData(ContainerSlotType.CREATED_OUTPUT, 50, 0, null),
                new ItemStackRequestSlotData(ContainerSlotType.HOTBAR, hotbarSlot, 0, null));
    }

    static ItemStackRequestSlotData gridSlot(int internalSlot) {
        return new ItemStackRequestSlotData(ContainerSlotType.CRAFTING_INPUT, 32 + internalSlot, 0, null);
    }

    int findNetworkId(int resultItemId) {
        for (Recipe recipe : manager.getRecipes()) {
            if (recipe instanceof ShapedRecipe shaped && shaped.getResult().getId() == resultItemId) {
                return shaped.getNetworkId();
            }
        }
        return -1;
    }

    int findShapedNetworkId(int resultItemId, int resultCount) {
        Item oakPlanks = Item.get(Item.PLANKS, 0, 1);
        for (Recipe recipe : manager.getRecipes()) {
            if (recipe instanceof ShapedRecipe shaped
                    && shaped.getResult().getId() == resultItemId
                    && shaped.getResult().getCount() == resultCount
                    && shaped.getIngredientsAggregate().stream()
                            .allMatch(i -> i.equals(oakPlanks, i.hasMeta(), false))) {
                return shaped.getNetworkId();
            }
        }
        return -1;
    }

    static Player mockPlayer(GameVersion gameVersion) {
        Player player = Mockito.mock(Player.class);
        player.protocol = gameVersion.getProtocol();
        Mockito.when(player.getServer()).thenReturn(MockServer.get());
        Mockito.when(player.getName()).thenReturn("test");
        Mockito.when(player.isCreative()).thenReturn(false);
        Mockito.when(player.getGameVersion()).thenReturn(gameVersion);
        return player;
    }
}
