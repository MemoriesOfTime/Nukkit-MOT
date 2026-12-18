package cn.nukkit.inventory.request;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.event.inventory.CraftItemEvent;
import cn.nukkit.inventory.*;
import cn.nukkit.inventory.special.*;
import cn.nukkit.item.*;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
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
import cn.nukkit.utils.BannerPattern;
import cn.nukkit.utils.DyeColor;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

class SaiCraftDupeAndMultiRecipeSecurityTest {

    private static CraftingManager manager;
    private Player player;
    private PlayerUIInventory ui;
    private PlayerInventory inventory;
    private PluginManager pluginManager;
    private Level level;
    private int breadNetworkId;

    @BeforeAll
    static void init() {
        MockServer.init();
        Item.initCreativeItems();
        manager = new CraftingManager();
    }

    @BeforeEach
    void setUp() {
        MockServer.reset();
        player = mock(Player.class);
        player.protocol = GameVersion.V1_26_20.getProtocol();
        player.craftingType = Player.CRAFTING_BIG;
        ui = new PlayerUIInventory(player);
        inventory = new PlayerInventory(player);
        pluginManager = mock(PluginManager.class);
        level = mock(Level.class);

        when(player.getServer()).thenReturn(MockServer.get());
        when(player.getName()).thenReturn("sai-security-test");
        when(player.getGameVersion()).thenReturn(GameVersion.V1_26_20);
        when(player.isCreative()).thenReturn(false);
        when(player.getUIInventory()).thenReturn(ui);
        when(player.getInventory()).thenReturn(inventory);
        when(player.getCursorInventory()).thenReturn(ui.getCursorInventory());
        when(player.getCraftingGrid()).thenReturn(ui.getBigCraftingGrid());
        when(player.getOffhandInventory()).thenReturn(new PlayerOffhandInventory(player));
        when(player.getTopWindow()).thenReturn(Optional.empty());
        when(player.getLevel()).thenReturn(level);
        when(player.getWindowId(inventory)).thenReturn(0);
        when(player.getWindowId(ui)).thenReturn(0);
        when(MockServer.get().getPluginManager()).thenReturn(pluginManager);
        when(MockServer.get().getCraftingManager()).thenReturn(manager);

        breadNetworkId = manager.getRecipes().stream()
                .filter(ShapedRecipe.class::isInstance)
                .map(ShapedRecipe.class::cast)
                .filter(r -> r.getResult().getId() == Item.BREAD)
                .mapToInt(ShapedRecipe::getNetworkId)
                .findFirst()
                .orElseThrow();
    }

    @Test
    void duplicateCraftRecipeActionsInSingleRequestAreRejected() {
        ui.getBigCraftingGrid().setItem(0, Item.get(Item.WHEAT, 0, 1).autoAssignStackNetworkId(), false);
        ui.getBigCraftingGrid().setItem(1, Item.get(Item.WHEAT, 0, 1).autoAssignStackNetworkId(), false);
        ui.getBigCraftingGrid().setItem(2, Item.get(Item.WHEAT, 0, 1).autoAssignStackNetworkId(), false);

        ItemStackRequest request = new ItemStackRequest(101, new ItemStackRequestAction[]{
                new CraftRecipeAction(breadNetworkId, 1),
                placeCreatedToHotbar(0, 1),
                new CraftRecipeAction(breadNetworkId, 1),
                new ConsumeAction(1, gridSlot(0)),
                new ConsumeAction(1, gridSlot(1)),
                new ConsumeAction(1, gridSlot(2)),
                placeCreatedToHotbar(1, 1)
        }, new String[0]);

        ItemStackResponseStatus status = run(request);
        assertEquals(ItemStackResponseStatus.ERROR, status);
        assertTrue(inventory.getItem(0).isNull());
        assertTrue(inventory.getItem(1).isNull());
        assertEquals(1, ui.getBigCraftingGrid().getItem(0).getCount());
    }

    @Test
    void duplicateAutoCraftActionsInSingleRequestAreRejected() {
        Item wheat = Item.get(Item.WHEAT, 0, 3).autoAssignStackNetworkId();
        assertTrue(inventory.setItem(0, wheat, false));
        wheat = inventory.getItem(0);
        List<ItemDescriptorWithCount> descriptors = List.of(
                new ItemDescriptorWithCount(new DefaultDescriptor(Item.WHEAT, 0), 3)
        );

        ItemStackRequest request = new ItemStackRequest(1011, new ItemStackRequestAction[]{
                new AutoCraftRecipeAction(breadNetworkId, 1, 1, descriptors),
                placeCreatedToHotbar(1, 1),
                new AutoCraftRecipeAction(breadNetworkId, 1, 1, descriptors),
                new ConsumeAction(3, new ItemStackRequestSlotData(ContainerSlotType.HOTBAR, 0, wheat.getStackNetId(), null)),
                placeCreatedToHotbar(2, 1)
        }, new String[0]);

        assertEquals(ItemStackResponseStatus.ERROR, run(request));
        assertTrue(inventory.getItem(1).isNull());
        assertTrue(inventory.getItem(2).isNull());
        assertEquals(3, inventory.getItem(0).getCount());
    }

    @Test
    void duplicateGrindstoneActionsInSingleRequestCannotDupeItemOrXp() {
        GrindstoneInventory grindstone = new GrindstoneInventory(ui, new Position(0, 64, 0, level));
        when(player.getTopWindow()).thenReturn(Optional.of(grindstone));
        when(player.getWindowById(Player.GRINDSTONE_WINDOW_ID)).thenReturn(grindstone);
        when(player.getWindowId(grindstone)).thenReturn(Player.GRINDSTONE_WINDOW_ID);

        Item sword = Item.get(Item.DIAMOND_SWORD, 10, 1);
        sword.addEnchantment(Enchantment.getEnchantment(Enchantment.ID_DAMAGE_ALL).setLevel(3));
        sword.autoAssignStackNetworkId();
        assertTrue(grindstone.setItem(0, sword, false));
        sword = grindstone.getEquipment();

        ItemStackRequest request = new ItemStackRequest(102, new ItemStackRequestAction[]{
                new CraftGrindstoneAction(0, 1, 0),
                placeCreatedToHotbar(0, 1),
                new CraftGrindstoneAction(0, 1, 0),
                new ConsumeAction(1, new ItemStackRequestSlotData(ContainerSlotType.GRINDSTONE_INPUT, 16, sword.getStackNetId(), null)),
                placeCreatedToHotbar(1, 1)
        }, new String[0]);

        assertEquals(ItemStackResponseStatus.ERROR, run(request));
        assertTrue(inventory.getItem(0).isNull());
        assertTrue(inventory.getItem(1).isNull());
        verify(level, never()).dropExpOrb(any(), anyInt());
    }

    @Test
    void duplicateLoomActionsInSingleRequestAreRejected() {
        LoomInventory loom = new LoomInventory(ui, new Position(0, 64, 0, level));
        when(player.getTopWindow()).thenReturn(Optional.of(loom));
        when(player.getWindowById(Player.LOOM_WINDOW_ID)).thenReturn(loom);
        when(player.getWindowId(loom)).thenReturn(Player.LOOM_WINDOW_ID);

        Item banner = Item.get(Item.BANNER, 0, 1).autoAssignStackNetworkId();
        Item dye = Item.get(Item.DYE, 1, 1).autoAssignStackNetworkId();
        assertTrue(loom.setItem(0, banner, false));
        assertTrue(loom.setItem(1, dye, false));
        banner = loom.getBanner();
        dye = loom.getDye();

        ItemStackRequest request = new ItemStackRequest(103, new ItemStackRequestAction[]{
                new CraftLoomAction("bs", 1),
                placeCreatedToHotbar(0, 1),
                new CraftLoomAction("bs", 1),
                new ConsumeAction(1, new ItemStackRequestSlotData(ContainerSlotType.LOOM_INPUT, 9, banner.getStackNetId(), null)),
                new ConsumeAction(1, new ItemStackRequestSlotData(ContainerSlotType.LOOM_DYE, 10, dye.getStackNetId(), null)),
                placeCreatedToHotbar(1, 1)
        }, new String[0]);

        assertEquals(ItemStackResponseStatus.ERROR, run(request));
        assertTrue(inventory.getItem(0).isNull());
        assertTrue(inventory.getItem(1).isNull());
    }

    @Test
    void duplicateCartographyActionsInSingleRequestAreRejected() {
        CartographyTableInventory cartography = new CartographyTableInventory(ui, new Position(0, 64, 0, level));
        when(player.getTopWindow()).thenReturn(Optional.of(cartography));
        when(player.getWindowById(Player.CARTOGRAPHY_WINDOW_ID)).thenReturn(cartography);
        when(player.getWindowId(cartography)).thenReturn(Player.CARTOGRAPHY_WINDOW_ID);

        Item paper = Item.get(Item.PAPER, 0, 1).autoAssignStackNetworkId();
        assertTrue(cartography.setItem(0, paper, false));
        paper = cartography.getInput();

        ItemStackRequest request = new ItemStackRequest(104, new ItemStackRequestAction[]{
                new CraftRecipeOptionalAction(0, 0),
                placeCreatedToHotbar(0, 1),
                new CraftRecipeOptionalAction(0, 0),
                new ConsumeAction(1, new ItemStackRequestSlotData(ContainerSlotType.CARTOGRAPHY_INPUT, 12, paper.getStackNetId(), null)),
                placeCreatedToHotbar(1, 1)
        }, new String[0]);

        assertEquals(ItemStackResponseStatus.ERROR, run(request));
        assertTrue(inventory.getItem(0).isNull());
        assertTrue(inventory.getItem(1).isNull());
    }

    @Test
    void singleOutputCraftingCreateActionDoubleMintDupeIsBlocked() {
        ui.getBigCraftingGrid().setItem(0, Item.get(Item.WHEAT, 0, 1).autoAssignStackNetworkId(), false);
        ui.getBigCraftingGrid().setItem(1, Item.get(Item.WHEAT, 0, 1).autoAssignStackNetworkId(), false);
        ui.getBigCraftingGrid().setItem(2, Item.get(Item.WHEAT, 0, 1).autoAssignStackNetworkId(), false);

        ItemStackRequest request = new ItemStackRequest(105, new ItemStackRequestAction[]{
                new CraftRecipeAction(breadNetworkId, 1),
                new ConsumeAction(1, gridSlot(0)),
                new ConsumeAction(1, gridSlot(1)),
                new ConsumeAction(1, gridSlot(2)),
                placeCreatedToHotbar(0, 1),
                new CreateAction(0),
                placeCreatedToHotbar(1, 1)
        }, new String[0]);

        assertEquals(ItemStackResponseStatus.ERROR, run(request));
        assertTrue(inventory.getItem(0).isNull());
        assertTrue(inventory.getItem(1).isNull());
        assertEquals(1, ui.getBigCraftingGrid().getItem(0).getCount());
    }

    @Test
    void multiRecipeCreateActionAfterTakingCreatedOutputCannotDoubleMint() {
        RepairItemRecipe repair = manager.getMultiRecipes().values().stream()
                .filter(RepairItemRecipe.class::isInstance)
                .map(RepairItemRecipe.class::cast)
                .findFirst()
                .orElseThrow();
        Item pick1 = Item.get(Item.DIAMOND_PICKAXE, 1000, 1).autoAssignStackNetworkId();
        Item pick2 = Item.get(Item.DIAMOND_PICKAXE, 1000, 1).autoAssignStackNetworkId();
        ui.getBigCraftingGrid().setItem(0, pick1, false);
        ui.getBigCraftingGrid().setItem(1, pick2, false);
        Item repaired = Item.get(Item.DIAMOND_PICKAXE,
                repair.calculateDamage(1000, 1000, pick1.getMaxDurability()), 1);

        ItemStackRequest request = new ItemStackRequest(106, new ItemStackRequestAction[]{
                new CraftRecipeAction(repair.getNetworkId(), 1),
                new CraftResultsDeprecatedAction(new Item[]{repaired}, 1),
                placeCreatedToHotbar(0, 1),
                new ConsumeAction(1, gridSlot(0)),
                new ConsumeAction(1, gridSlot(1)),
                new CreateAction(0),
                placeCreatedToHotbar(1, 1)
        }, new String[0]);

        assertEquals(ItemStackResponseStatus.ERROR, run(request));
        assertTrue(inventory.getItem(0).isNull());
        assertTrue(inventory.getItem(1).isNull());
    }

    @Test
    void duplicateCraftResultsDeprecatedActionsAreRejected() {
        FireworkRecipe firework = manager.getMultiRecipes().values().stream()
                .filter(FireworkRecipe.class::isInstance)
                .map(FireworkRecipe.class::cast)
                .findFirst()
                .orElseThrow();
        ui.getBigCraftingGrid().setItem(0, Item.get(Item.PAPER, 0, 1).autoAssignStackNetworkId(), false);
        ui.getBigCraftingGrid().setItem(1, Item.get(Item.GUNPOWDER, 0, 1).autoAssignStackNetworkId(), false);

        ItemFirework singleOutput = new ItemFirework(0, 3);
        singleOutput.setFlight(1);

        ItemStackRequest request = new ItemStackRequest(1061, new ItemStackRequestAction[]{
                new CraftRecipeAction(firework.getNetworkId(), 1),
                new CraftResultsDeprecatedAction(new Item[]{singleOutput}, 1),
                placeCreatedToHotbar(0, 3),
                new CraftResultsDeprecatedAction(new Item[]{singleOutput}, 1),
                new ConsumeAction(1, gridSlot(0)),
                new ConsumeAction(1, gridSlot(1)),
                placeCreatedToHotbar(1, 3)
        }, new String[0]);

        assertEquals(ItemStackResponseStatus.ERROR, run(request));
        assertTrue(inventory.getItem(0).isNull());
        assertTrue(inventory.getItem(1).isNull());
    }

    @Test
    void multiRecipeValidationBlocksForgingForMapsBooksPotsBannersAndFireworks() {
        // MapExtendingRecipe & MapUpgradingRecipe: && -> || bug previously accepted arbitrary item x1 or Map x64
        List<Item> mapInputs = new ArrayList<>();
        mapInputs.add(Item.get(Item.MAP, 0, 1));
        for (int i = 0; i < 8; i++) {
            mapInputs.add(Item.get(Item.PAPER, 0, 1));
        }
        MapExtendingRecipe mapExtending = new MapExtendingRecipe();
        MapUpgradingRecipe mapUpgrading = new MapUpgradingRecipe();
        assertFalse(mapExtending.canExecute(player, Item.get(Item.NETHERITE_INGOT, 0, 1), mapInputs));
        assertFalse(mapExtending.canExecute(player, Item.get(Item.MAP, 0, 64), mapInputs));
        assertTrue(mapExtending.canExecute(player, Item.get(Item.MAP, 0, 1), mapInputs));
        assertFalse(mapUpgrading.canExecute(player, Item.get(Item.NETHERITE_INGOT, 0, 1), mapInputs));
        assertFalse(mapUpgrading.canExecute(player, Item.get(Item.MAP, 0, 64), mapInputs));
        assertTrue(mapUpgrading.canExecute(player, Item.get(Item.MAP, 0, 1), mapInputs));

        // BookCloningRecipe: strict output ID, count, generation, title/author/pages, no forged NBT
        BookCloningRecipe bookCloning = new BookCloningRecipe();
        ItemBookWritten original = (ItemBookWritten) Item.get(Item.WRITTEN_BOOK, 0, 1);
        original.writeBook("Author", "Title", new String[]{"Page 1"});
        Item blank = Item.get(Item.BOOK_AND_QUILL, 0, 1);

        assertFalse(bookCloning.canExecute(player, Item.get(Item.NETHERITE_INGOT, 0, 64), List.of(original, blank)));
        ItemBookWritten badCount = (ItemBookWritten) original.clone();
        badCount.setGeneration(ItemBookWritten.GENERATION_COPY);
        badCount.setCount(16);
        assertFalse(bookCloning.canExecute(player, badCount, List.of(original, blank)));

        ItemBookWritten forgedTitle = (ItemBookWritten) original.clone();
        forgedTitle.setGeneration(ItemBookWritten.GENERATION_COPY);
        forgedTitle.setTitle("Forged");
        assertFalse(bookCloning.canExecute(player, forgedTitle, List.of(original, blank)));

        ItemBookWritten forgedEnch = (ItemBookWritten) original.clone();
        forgedEnch.setGeneration(ItemBookWritten.GENERATION_COPY);
        forgedEnch.addEnchantment(Enchantment.getEnchantment(Enchantment.ID_DAMAGE_ALL).setLevel(5));
        assertFalse(bookCloning.canExecute(player, forgedEnch, List.of(original, blank)));

        ItemBookWritten validCopy = (ItemBookWritten) original.clone();
        validCopy.setGeneration(ItemBookWritten.GENERATION_COPY);
        assertTrue(bookCloning.canExecute(player, validCopy, List.of(original, blank)));

        ItemBookWritten copyOfCopy = (ItemBookWritten) original.clone();
        copyOfCopy.setGeneration(ItemBookWritten.GENERATION_COPY_OF_COPY);
        ItemBookWritten gen3 = (ItemBookWritten) original.clone();
        gen3.setGeneration(ItemBookWritten.GENERATION_TATTERED);
        assertFalse(bookCloning.canExecute(player, gen3, List.of(copyOfCopy, blank)));

        // DecoratedPotRecipe: reject count > 1 and forged container NBT
        DecoratedPotRecipe potRecipe = new DecoratedPotRecipe();
        List<Item> fourBricks = List.of(Item.get(Item.BRICK), Item.get(Item.BRICK), Item.get(Item.BRICK), Item.get(Item.BRICK));
        Item oversizedPot = Block.get(Block.DECORATED_POT).toItem();
        oversizedPot.setCount(64);
        assertFalse(potRecipe.canExecute(player, oversizedPot, fourBricks));
        Item forgedPot = Block.get(Block.DECORATED_POT).toItem();
        ListTag<StringTag> sherds = new ListTag<>("sherds");
        for (int i = 0; i < 4; i++) sherds.add(new StringTag("", "minecraft:brick"));
        forgedPot.setNamedTag(new CompoundTag().putList(sherds).putCompound("item", new CompoundTag().putString("Name", "minecraft:netherite_block")));
        assertFalse(potRecipe.canExecute(player, forgedPot, fourBricks));
        Item validPot = Block.get(Block.DECORATED_POT).toItem();
        validPot.setNamedTag(new CompoundTag().putList(sherds));
        assertTrue(potRecipe.canExecute(player, validPot, fourBricks));

        // BannerDuplicateRecipe: reject count > 2, reject blank->patterned forgery, accept valid duplicate
        BannerDuplicateRecipe bannerRecipe = new BannerDuplicateRecipe();
        ItemBanner blankBanner = (ItemBanner) Item.get(Item.BANNER, DyeColor.RED.getDyeData(), 1);
        ItemBanner patternedBanner = (ItemBanner) Item.get(Item.BANNER, DyeColor.RED.getDyeData(), 1);
        patternedBanner.addPattern(new BannerPattern(BannerPattern.Type.PATTERN_BORDER, DyeColor.WHITE));
        assertFalse(bannerRecipe.canExecute(player, patternedBanner.clone(), List.of(blankBanner, blankBanner.clone())));
        ItemBanner forgedCountBanner = (ItemBanner) patternedBanner.clone();
        forgedCountBanner.setCount(16);
        assertFalse(bannerRecipe.canExecute(player, forgedCountBanner, List.of(patternedBanner, blankBanner)));
        ItemBanner validDupBanner = (ItemBanner) patternedBanner.clone();
        validDupBanner.setCount(2);
        assertTrue(bannerRecipe.canExecute(player, validDupBanner, List.of(patternedBanner, blankBanner)));

        // FireworkRecipe: reject count != 3 and forged extra NBT
        FireworkRecipe fireworkRecipe = new FireworkRecipe();
        List<Item> fwInputs = List.of(Item.get(Item.PAPER), Item.get(Item.GUNPOWDER));
        ItemFirework forgedCountFw = new ItemFirework(0, 64);
        forgedCountFw.setFlight(1);
        assertFalse(fireworkRecipe.canExecute(player, forgedCountFw, fwInputs));
        ItemFirework forgedEnchFw = new ItemFirework(0, 3);
        forgedEnchFw.setFlight(1);
        forgedEnchFw.addEnchantment(Enchantment.getEnchantment(Enchantment.ID_DAMAGE_ALL).setLevel(5));
        assertFalse(fireworkRecipe.canExecute(player, forgedEnchFw, fwInputs));
    }

    @Test
    void multiRecipeTimesScalingRejectedWhenInputsNotConsumedTimesTimes() {
        FireworkRecipe firework = manager.getMultiRecipes().values().stream()
                .filter(FireworkRecipe.class::isInstance)
                .map(FireworkRecipe.class::cast)
                .findFirst()
                .orElseThrow();
        ui.getBigCraftingGrid().setItem(0, Item.get(Item.PAPER, 0, 10).autoAssignStackNetworkId(), false);
        ui.getBigCraftingGrid().setItem(1, Item.get(Item.GUNPOWDER, 0, 10).autoAssignStackNetworkId(), false);

        ItemFirework singleOutput = new ItemFirework(0, 3);
        singleOutput.setFlight(3); // forged flight; server rebuild must enforce flight=1

        // Claim 10 crafts while consuming only 1 paper and 1 gunpowder -> must fail
        ItemStackRequest forged = new ItemStackRequest(107, new ItemStackRequestAction[]{
                new CraftRecipeAction(firework.getNetworkId(), 10),
                new CraftResultsDeprecatedAction(new Item[]{singleOutput}, 10),
                new ConsumeAction(1, gridSlot(0)),
                new ConsumeAction(1, gridSlot(1)),
                placeCreatedToHotbar(0, 30)
        }, new String[0]);

        assertEquals(ItemStackResponseStatus.ERROR, run(forged));
        assertTrue(inventory.getItem(0).isNull());
        assertEquals(10, ui.getBigCraftingGrid().getItem(0).getCount());

        // Legitimate 2 crafts consuming 2 paper and 2 gunpowder -> delivers 6 server-rebuilt flight-1 fireworks
        Mockito.clearInvocations(player);
        ItemStackRequest legitimate = new ItemStackRequest(108, new ItemStackRequestAction[]{
                new CraftRecipeAction(firework.getNetworkId(), 2),
                new CraftResultsDeprecatedAction(new Item[]{singleOutput}, 2),
                new ConsumeAction(2, gridSlot(0)),
                new ConsumeAction(2, gridSlot(1)),
                placeCreatedToHotbar(0, 6)
        }, new String[0]);

        assertEquals(ItemStackResponseStatus.OK, run(legitimate));
        Item crafted = inventory.getItem(0);
        assertEquals(Item.FIREWORKS, crafted.getId());
        assertEquals(6, crafted.getCount());
        assertInstanceOf(ItemFirework.class, crafted);
        assertEquals(1, ((ItemFirework) crafted).getFlight());
        assertEquals(8, ui.getBigCraftingGrid().getItem(0).getCount());
    }

    @Test
    void autoCraftMultiRecipeValidatesConsumedInputsOnEmptyGridAndScalesByTimes() {
        FireworkRecipe firework = manager.getMultiRecipes().values().stream()
                .filter(FireworkRecipe.class::isInstance)
                .map(FireworkRecipe.class::cast)
                .findFirst()
                .orElseThrow();
        Item paper = Item.get(Item.PAPER, 0, 4).autoAssignStackNetworkId();
        Item gunpowder = Item.get(Item.GUNPOWDER, 0, 4).autoAssignStackNetworkId();
        assertTrue(inventory.setItem(0, paper, false));
        assertTrue(inventory.setItem(1, gunpowder, false));
        paper = inventory.getItem(0);
        gunpowder = inventory.getItem(1);

        AtomicReference<Item> seenEventOutput = new AtomicReference<>();
        doAnswer(call -> {
            if (call.getArgument(0) instanceof CraftItemEvent event) {
                seenEventOutput.set(event.getTransaction().getPrimaryOutput());
            }
            return null;
        }).when(pluginManager).callEvent(any());

        ItemFirework clientOutput = new ItemFirework(0, 3);
        clientOutput.setFlight(3); // forged flight; server rebuild must enforce flight=1
        ItemStackRequest request = new ItemStackRequest(109, new ItemStackRequestAction[]{
                new AutoCraftRecipeAction(firework.getNetworkId(), 2, 2, List.of(
                        new ItemDescriptorWithCount(new DefaultDescriptor(Item.PAPER, 0), 2),
                        new ItemDescriptorWithCount(new DefaultDescriptor(Item.GUNPOWDER, 0), 2)
                )),
                new CraftResultsDeprecatedAction(new Item[]{clientOutput}, 2),
                new ConsumeAction(2, new ItemStackRequestSlotData(ContainerSlotType.HOTBAR, 0, paper.getStackNetId(), null)),
                new ConsumeAction(2, new ItemStackRequestSlotData(ContainerSlotType.HOTBAR, 1, gunpowder.getStackNetId(), null)),
                placeCreatedToHotbar(2, 6)
        }, new String[0]);

        assertEquals(ItemStackResponseStatus.OK, run(request));
        assertNotNull(seenEventOutput.get());
        assertInstanceOf(ItemFirework.class, seenEventOutput.get());
        assertEquals(1, ((ItemFirework) seenEventOutput.get()).getFlight());
        Item crafted = inventory.getItem(2);
        assertEquals(Item.FIREWORKS, crafted.getId());
        assertEquals(6, crafted.getCount());
        assertEquals(1, ((ItemFirework) crafted).getFlight());
        assertEquals(2, inventory.getItem(0).getCount());
        assertEquals(2, inventory.getItem(1).getCount());
    }

    private ItemStackResponseStatus run(ItemStackRequest request) {
        ItemStackRequestHandler.handleRequests(player, List.of(request));
        ArgumentCaptor<DataPacket> captor = ArgumentCaptor.forClass(DataPacket.class);
        verify(player, atLeastOnce()).dataPacket(captor.capture());
        ItemStackResponsePacket packet = captor.getAllValues().stream()
                .filter(ItemStackResponsePacket.class::isInstance)
                .map(ItemStackResponsePacket.class::cast)
                .reduce((first, second) -> second)
                .orElseThrow();
        return packet.entries.get(0).getResult();
    }

    private static PlaceAction placeCreatedToHotbar(int hotbarSlot, int count) {
        return new PlaceAction(count,
                new ItemStackRequestSlotData(ContainerSlotType.CREATED_OUTPUT,
                        PlayerUIComponent.CREATED_ITEM_OUTPUT_UI_SLOT, 0, null),
                new ItemStackRequestSlotData(ContainerSlotType.HOTBAR, hotbarSlot, 0, null));
    }

    private static ItemStackRequestSlotData gridSlot(int internalSlot) {
        return new ItemStackRequestSlotData(ContainerSlotType.CRAFTING_INPUT, 32 + internalSlot, 0, null);
    }
}
