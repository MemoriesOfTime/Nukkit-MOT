package cn.nukkit.inventory.request;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.blockentity.BlockEntityChest;
import cn.nukkit.entity.passive.EntityHorse;
import cn.nukkit.event.Event;
import cn.nukkit.event.inventory.ItemStackRequestActionEvent;
import cn.nukkit.inventory.ChestInventory;
import cn.nukkit.inventory.DoubleChestInventory;
import cn.nukkit.inventory.HorseInventory;
import cn.nukkit.inventory.Inventory;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.inventory.PlayerOffhandInventory;
import cn.nukkit.inventory.PlayerUIInventory;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBundle;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.ItemStackResponsePacket;
import cn.nukkit.network.protocol.types.inventory.ContainerSlotType;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.ItemStackRequest;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.ItemStackRequestSlotData;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ItemStackRequestAction;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.TakeAction;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.TakeFromItemContainerAction;
import cn.nukkit.network.protocol.types.inventory.itemstack.response.ItemStackResponseStatus;
import cn.nukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Isolated
class NestedBundleRequestOwnershipTest {

    private PluginManager previousPluginManager;
    private PluginManager pluginManager;
    private Consumer<Event> eventHandler;

    @BeforeAll
    static void initServer() {
        MockServer.init();
        Item.initCreativeItems();
    }

    @BeforeEach
    void setUp() {
        MockServer.init();
        previousPluginManager = MockServer.get().getPluginManager();
        pluginManager = mock(PluginManager.class);
        eventHandler = event -> { };
        doAnswer(inv -> {
            eventHandler.accept(inv.getArgument(0));
            return null;
        }).when(pluginManager).callEvent(any(Event.class));
        when(MockServer.get().getPluginManager()).thenReturn(pluginManager);
    }

    @AfterEach
    void tearDown() {
        when(MockServer.get().getPluginManager()).thenReturn(previousPluginManager);
    }

    @Test
    void nestedBundleInRightHalfOfDoubleChestResolvesCanonicalCarrierAndLogicalSlot() throws Exception {
        Fixture f = fixture();
        BlockEntityChest left = chest();
        BlockEntityChest right = chest();
        DoubleChestInventory window = new DoubleChestInventory(left, right);
        when(f.player.getTopWindow()).thenReturn(Optional.of(window));
        when(f.player.getWindowId(window)).thenReturn(2);

        Item payload = opaqueItem(Item.DIAMOND, 2);
        ItemBundle leaf = bundle("leaf-in-double");
        assertTrue(leaf.getInventory().setItem(0, payload, false));
        leaf.saveNBT();
        ItemBundle root = bundle("root-in-double");
        assertTrue(root.getInventory().setItem(0, leaf, false));
        root.saveNBT();
        assertTrue(window.setItem(30, root, false));

        ItemBundle canonicalRoot = (ItemBundle) window.getUnclonedItem(30);
        ItemBundle canonicalLeaf = (ItemBundle) canonicalRoot.getInventory().getUnclonedItem(0);

        NetworkMapping.BundleHolderRef ref = NetworkMapping.findBundleHolder(f.player, canonicalLeaf.getBundleId());
        assertNotNull(ref);
        assertSame(window, ref.outer());
        assertEquals(30, ref.outerSlot());
        assertSame(canonicalRoot, ref.chain().get(0));
        assertSame(canonicalLeaf, ref.chain().get(1));
        assertSame(canonicalLeaf.getInventory(), NetworkMapping.getInventory(
                f.player, ContainerSlotType.DYNAMIC_CONTAINER, canonicalLeaf.getBundleId()));

        takeFromBundle(f, canonicalLeaf, 1, ContainerSlotType.HOTBAR, 1);

        assertEquals(ItemStackResponseStatus.OK, lastResponse(f));
        assertEquals(1, f.main.getItem(1).getCount());
        assertOpaque(f.main.getItem(1), payload, 1);
        assertEquals(1, serializedCount(window, Item.DIAMOND));
        assertEquals(2, serializedCount(window, Item.DIAMOND) + serializedCount(f.main, Item.DIAMOND));
    }

    @Test
    void dynamicBundleCanEquipRiddenHorseWithoutTopWindow() throws Exception {
        Fixture f = fixture();
        EntityHorse horse = mock(EntityHorse.class);
        HorseInventory equipment = new HorseInventory(horse, 0);
        when(horse.getInventory()).thenReturn(equipment);
        when(f.player.getRiding()).thenReturn(horse);
        when(f.player.getWindowId(equipment)).thenReturn(2);

        Item saddle = opaqueItem(Item.SADDLE, 1);
        ItemBundle root = bundle("horse-carrier");
        assertTrue(root.getInventory().setItem(0, saddle, false));
        root.saveNBT();
        assertTrue(f.main.setItem(0, root, false));
        ItemBundle live = (ItemBundle) f.main.getUnclonedItem(0);

        takeFromBundle(f, live, 1, ContainerSlotType.HORSE_EQUIP, HorseInventory.SLOT_SADDLE);

        assertEquals(ItemStackResponseStatus.OK, lastResponse(f));
        assertEquals(0, serializedCount(f.main, Item.SADDLE));
        assertEquals(1, equipment.getItem(HorseInventory.SLOT_SADDLE).getCount());
        assertOpaque(equipment.getItem(HorseInventory.SLOT_SADDLE), saddle, 1);
        assertEquals("horse-carrier", f.main.getItem(0).getNamedTag().getString("opaqueCarrier"));
    }

    @Test
    void failedSecondActionRollsBackNestedBundleAndCanonicalRootNbt() throws Exception {
        Fixture f = fixture();
        ItemBundle leaf = bundle("leaf");
        assertTrue(leaf.getInventory().setItem(0, opaqueItem(Item.DIAMOND, 4), false));
        leaf.saveNBT();
        ItemBundle root = bundle("root");
        assertTrue(root.getInventory().setItem(0, leaf, false));
        root.saveNBT();
        assertTrue(f.main.setItem(0, root, false));

        ItemBundle canonicalRoot = (ItemBundle) f.main.getUnclonedItem(0);
        ItemBundle canonicalLeaf = (ItemBundle) canonicalRoot.getInventory().getUnclonedItem(0);
        byte[] rootNbtBefore = NBTIO.write(f.main.getItem(0).getNamedTag());
        Item diamond = canonicalLeaf.getInventory().getItem(0);

        ItemStackRequestAction first = new TakeFromItemContainerAction(
                1,
                new ItemStackRequestSlotData(ContainerSlotType.DYNAMIC_CONTAINER, 0, diamond.getStackNetId(), canonicalLeaf.getBundleId()),
                new ItemStackRequestSlotData(ContainerSlotType.HOTBAR, 1, 0, null)
        );
        ItemStackRequestAction failingSecond = new TakeAction(
                1,
                new ItemStackRequestSlotData(ContainerSlotType.HOTBAR, 5, 0, null),
                new ItemStackRequestSlotData(ContainerSlotType.HOTBAR, 6, 0, null)
        );
        eventHandler = event -> {
            if (event instanceof ItemStackRequestActionEvent actionEvent && actionEvent.getActionIndex() == 1) {
                actionEvent.setCancelled(true);
            }
        };

        ItemStackRequestHandler.handleRequests(f.player, List.of(
                new ItemStackRequest(61, new ItemStackRequestAction[]{first, failingSecond}, new String[0])
        ));

        assertEquals(ItemStackResponseStatus.ERROR, lastResponse(f));
        assertTrue(f.main.getItem(1).isNull(), "destination slot must be rolled back");
        assertEquals(4, serializedCount(f.main, Item.DIAMOND));
        assertArrayEquals(rootNbtBefore, NBTIO.write(f.main.getItem(0).getNamedTag()));
    }

    @Test
    void nestedBundleResizeDuringActionRollsBackSizeAndCarrierNbt() throws Exception {
        Fixture f = fixture();
        ItemBundle leaf = bundle("leaf-resize");
        assertTrue(leaf.getInventory().setItem(0, opaqueItem(Item.EMERALD, 3), false));
        leaf.saveNBT();
        ItemBundle root = bundle("root-resize");
        assertTrue(root.getInventory().setItem(0, leaf, false));
        root.saveNBT();
        assertTrue(f.main.setItem(0, root, false));

        ItemBundle canonicalRoot = (ItemBundle) f.main.getUnclonedItem(0);
        ItemBundle canonicalLeaf = (ItemBundle) canonicalRoot.getInventory().getUnclonedItem(0);
        int originalSize = canonicalLeaf.getInventory().getSize();
        byte[] rootNbtBefore = NBTIO.write(f.main.getItem(0).getNamedTag());

        eventHandler = event -> {
            if (event instanceof ItemStackRequestActionEvent) {
                canonicalLeaf.getInventory().setSize(originalSize + 4);
            }
        };

        takeFromBundle(f, canonicalLeaf, 1, ContainerSlotType.HOTBAR, 2);

        assertEquals(ItemStackResponseStatus.ERROR, lastResponse(f));
        assertEquals(originalSize, canonicalLeaf.getInventory().getSize());
        assertTrue(f.main.getItem(2).isNull());
        assertArrayEquals(rootNbtBefore, NBTIO.write(f.main.getItem(0).getNamedTag()));
    }

    @Test
    void reentrantDynamicAndOrdinaryRequestsAreRefusedWhileDynamicRequestIsActive() throws Exception {
        Fixture f = fixture();
        ItemBundle leaf = bundle("leaf-reentry");
        assertTrue(leaf.getInventory().setItem(0, opaqueItem(Item.DIAMOND, 2), false));
        leaf.saveNBT();
        ItemBundle root = bundle("root-reentry");
        assertTrue(root.getInventory().setItem(0, leaf, false));
        root.saveNBT();
        assertTrue(f.main.setItem(0, root, false));
        assertTrue(f.main.setItem(3, opaqueItem(Item.GOLD_INGOT, 2), false));

        ItemBundle canonicalRoot = (ItemBundle) f.main.getUnclonedItem(0);
        ItemBundle canonicalLeaf = (ItemBundle) canonicalRoot.getInventory().getUnclonedItem(0);
        Item diamond = canonicalLeaf.getInventory().getItem(0);
        Item gold = f.main.getItem(3);

        List<ItemStackResponseStatus> innerStatuses = new ArrayList<>();
        boolean[] reentered = {false};
        eventHandler = event -> {
            if (event instanceof ItemStackRequestActionEvent && !reentered[0]) {
                reentered[0] = true;
                // Reentrant dynamic request
                ItemStackRequestHandler.handleRequests(f.player, List.of(new ItemStackRequest(
                        91,
                        new ItemStackRequestAction[]{new TakeFromItemContainerAction(
                                1,
                                new ItemStackRequestSlotData(ContainerSlotType.DYNAMIC_CONTAINER, 0, diamond.getStackNetId(), canonicalLeaf.getBundleId()),
                                new ItemStackRequestSlotData(ContainerSlotType.HOTBAR, 4, 0, null)
                        )},
                        new String[0]
                )));
                innerStatuses.add(lastResponse(f));
                // Reentrant ordinary request
                ItemStackRequestHandler.handleRequests(f.player, List.of(new ItemStackRequest(
                        92,
                        new ItemStackRequestAction[]{new TakeAction(
                                1,
                                new ItemStackRequestSlotData(ContainerSlotType.HOTBAR, 3, gold.getStackNetId(), null),
                                new ItemStackRequestSlotData(ContainerSlotType.HOTBAR, 5, 0, null)
                        )},
                        new String[0]
                )));
                innerStatuses.add(lastResponse(f));
            }
        };

        takeFromBundle(f, canonicalLeaf, 1, ContainerSlotType.HOTBAR, 1);

        assertEquals(List.of(ItemStackResponseStatus.ERROR, ItemStackResponseStatus.ERROR), innerStatuses);
        assertEquals(ItemStackResponseStatus.OK, lastResponse(f));
        assertTrue(f.main.getItem(4).isNull());
        assertTrue(f.main.getItem(5).isNull());
        assertEquals(2, f.main.getItem(3).getCount());
        assertEquals(1, f.main.getItem(1).getCount());
        assertEquals(2, serializedCount(f.main, Item.DIAMOND));
    }

    @Test
    void errorDuringActionRollsBackAndPropagatesWithoutBeingSwallowed() throws Exception {
        Fixture f = fixture();
        ItemBundle leaf = bundle("leaf-error");
        assertTrue(leaf.getInventory().setItem(0, opaqueItem(Item.DIAMOND, 3), false));
        leaf.saveNBT();
        ItemBundle root = bundle("root-error");
        assertTrue(root.getInventory().setItem(0, leaf, false));
        root.saveNBT();
        assertTrue(f.main.setItem(0, root, false));

        ItemBundle canonicalRoot = (ItemBundle) f.main.getUnclonedItem(0);
        ItemBundle canonicalLeaf = (ItemBundle) canonicalRoot.getInventory().getUnclonedItem(0);
        byte[] rootNbtBefore = NBTIO.write(f.main.getItem(0).getNamedTag());
        Item diamond = canonicalLeaf.getInventory().getItem(0);

        ItemStackRequestAction first = new TakeFromItemContainerAction(
                1,
                new ItemStackRequestSlotData(ContainerSlotType.DYNAMIC_CONTAINER, 0, diamond.getStackNetId(), canonicalLeaf.getBundleId()),
                new ItemStackRequestSlotData(ContainerSlotType.HOTBAR, 1, 0, null)
        );
        ItemStackRequestAction second = new TakeAction(
                1,
                new ItemStackRequestSlotData(ContainerSlotType.HOTBAR, 1, 0, null),
                new ItemStackRequestSlotData(ContainerSlotType.HOTBAR, 2, 0, null)
        );
        AssertionError boom = new AssertionError("simulated fatal error");
        eventHandler = event -> {
            if (event instanceof ItemStackRequestActionEvent actionEvent && actionEvent.getActionIndex() == 1) {
                throw boom;
            }
        };

        AssertionError thrown = assertThrows(AssertionError.class, () ->
                ItemStackRequestHandler.handleRequests(f.player, List.of(
                        new ItemStackRequest(70, new ItemStackRequestAction[]{first, second}, new String[0])
                ))
        );
        assertSame(boom, thrown);
        assertTrue(f.main.getItem(1).isNull(), "prefix mutation must roll back before Error propagates");
        assertEquals(3, serializedCount(f.main, Item.DIAMOND));
        assertArrayEquals(rootNbtBefore, NBTIO.write(f.main.getItem(0).getNamedTag()));
    }

    private static Fixture fixture() {
        Player player = mock(Player.class);
        PlayerInventory main = new PlayerInventory(player);
        PlayerOffhandInventory offhand = new PlayerOffhandInventory(player);
        PlayerUIInventory ui = new PlayerUIInventory(player);
        List<DataPacket> packets = new ArrayList<>();

        lenient().when(player.getServer()).thenReturn(MockServer.get());
        lenient().when(player.getName()).thenReturn("BundleTester");
        lenient().when(player.getGameVersion()).thenReturn(GameVersion.getLastVersion());
        lenient().when(player.getInventory()).thenReturn(main);
        lenient().when(player.getOffhandInventory()).thenReturn(offhand);
        lenient().when(player.getUIInventory()).thenReturn(ui);
        lenient().when(player.getCursorInventory()).thenReturn(ui.getCursorInventory());
        lenient().when(player.getCraftingGrid()).thenReturn(ui.getCraftingGrid());
        lenient().when(player.getTopWindow()).thenReturn(Optional.empty());
        lenient().when(player.dataPacket(any(DataPacket.class))).thenAnswer(inv -> {
            packets.add(inv.getArgument(0));
            return true;
        });

        return new Fixture(player, main, packets);
    }

    private static BlockEntityChest chest() {
        BlockEntityChest holder = mock(BlockEntityChest.class);
        FullChunk chunk = mock(FullChunk.class);
        holder.chunk = chunk;
        ChestInventory inventory = new ChestInventory(holder);
        lenient().when(holder.getRealInventory()).thenReturn(inventory);
        lenient().when(holder.getInventory()).thenReturn(inventory);
        return holder;
    }

    private static Item opaqueItem(int id, int count) {
        Item item = Item.get(id, 0, count);
        item.setNamedTag(new CompoundTag()
                .putString("tag", "opaque")
                .putCompound("nested", new CompoundTag().putLong("nonce", 0x102030405060L)));
        item.autoAssignStackNetworkId();
        return item;
    }

    private static ItemBundle bundle(String marker) {
        ItemBundle bundle = (ItemBundle) Item.fromString("minecraft:bundle");
        bundle.setNamedTag(new CompoundTag().putString("opaqueCarrier", marker));
        return bundle;
    }

    private static void takeFromBundle(Fixture f, ItemBundle source, int count, ContainerSlotType destination, int slot) {
        Item item = source.getInventory().getItem(0);
        TakeFromItemContainerAction action = new TakeFromItemContainerAction(
                count,
                new ItemStackRequestSlotData(ContainerSlotType.DYNAMIC_CONTAINER, 0, item.getStackNetId(), source.getBundleId()),
                new ItemStackRequestSlotData(destination, slot, 0, null)
        );
        ItemStackRequestHandler.handleRequests(f.player, List.of(
                new ItemStackRequest(77, new ItemStackRequestAction[]{action}, new String[0])
        ));
    }

    private static ItemStackResponseStatus lastResponse(Fixture f) {
        return f.packets.stream()
                .filter(ItemStackResponsePacket.class::isInstance)
                .map(ItemStackResponsePacket.class::cast)
                .reduce((first, last) -> last)
                .orElseThrow()
                .entries.get(0)
                .getResult();
    }

    private static int serializedCount(Inventory inventory, int id) {
        int total = 0;
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            Item item = inventory.getItem(slot);
            if (item instanceof ItemBundle bundle) {
                total += serializedCount(bundle.getInventory(), id);
            } else if (item.getId() == id) {
                total += item.getCount();
            }
        }
        return total;
    }

    private static void assertOpaque(Item actual, Item expected, int expectedCount) throws Exception {
        assertEquals(expected.getId(), actual.getId());
        assertEquals(expectedCount, actual.getCount());
        assertArrayEquals(NBTIO.write(expected.getNamedTag()), NBTIO.write(actual.getNamedTag()));
    }

    private record Fixture(Player player, PlayerInventory main, List<DataPacket> packets) {
    }
}
