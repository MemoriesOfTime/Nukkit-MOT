package cn.nukkit.blockentity;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.*;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.item.EntityItem;
import cn.nukkit.entity.item.EntityMinecartChest;
import cn.nukkit.entity.item.EntityMinecartHopper;
import cn.nukkit.entity.passive.EntityChicken;
import cn.nukkit.entity.projectile.*;
import cn.nukkit.event.block.BlockDispenseEvent;
import cn.nukkit.event.entity.EntityBlockChangeEvent;
import cn.nukkit.event.entity.EntityExplodeEvent;
import cn.nukkit.event.entity.EntityInventoryChangeEvent;
import cn.nukkit.event.entity.ProjectileHitEvent;
import cn.nukkit.event.inventory.InventoryMoveItemEvent;
import cn.nukkit.inventory.DoubleChestInventory;
import cn.nukkit.inventory.Inventory;
import cn.nukkit.item.Item;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.level.*;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.leveldb.LevelDBProvider;
import cn.nukkit.level.generator.Flat;
import cn.nukkit.level.generator.Generator;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.Vector3;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.scheduler.ServerScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DecoratedPotLevelTest {
    @TempDir
    Path directory;
    private Level level;
    private FullChunk chunk;
    private BlockDecoratedPot pot;
    private BlockEntityDecoratedPot tile;

    @BeforeEach
    void setup() throws IOException {
        MockServer.reset();
        var server = MockServer.get();
        when(server.getLevels()).thenReturn(new HashMap<>());
        when(server.getLanguage()).thenReturn(new BaseLang("eng"));
        when(server.getPropertyString("generator-settings", "")).thenReturn("");
        when(server.isPrimaryThread()).thenReturn(true);
        when(server.getScheduler()).thenReturn(mock(ServerScheduler.class));
        Generator.addGenerator(Flat.class, "flat", Generator.TYPE_FLAT);
        BlockEntity.registerBlockEntity(BlockEntity.DECORATED_POT, BlockEntityDecoratedPot.class);
        LevelDBProvider.generate(directory + "/", "pots", 123, Flat.class);
        openWorld();
        chunk.setGenerated();
        chunk.setPopulated();
        pot = (BlockDecoratedPot) Block.get(Block.DECORATED_POT, 0, level, 8, 64, 8);
        assertTrue(level.setBlock(pot, pot, false, false));
        tile = pot.createBlockEntity();
        tile.setDecoration(BlockEntityDecoratedPot.DecoratedFace.FRONT, "minecraft:heart_pottery_sherd");
    }

    private void openWorld() {
        level = new Level(MockServer.get(), "pots", directory + "/", LevelDBProvider.class);
        level.initLevel();
        chunk = level.getChunk(0, 0, true);
    }

    @AfterEach
    void closeWorld() {
        if (level != null) {
            level.close();
        }
        MockServer.reset();
    }

    @Test
    void insertionIntoAnAlreadySavedChunkSurvivesReopeningAndEmptiesOnce() {
        assertTrue(level.save(true));
        chunk.setChanged(false);
        Player player = mock(Player.class);
        player.protocol = ProtocolInfo.CURRENT_PROTOCOL;
        Item hand = Item.get(Item.DIAMOND, 0, 2).setCustomName("from a pot");
        assertTrue(pot.onActivate(hand, player));
        assertEquals(1, hand.getCount());
        assertTrue(chunk.hasChanged());
        assertTrue(level.save(true));
        level.close();
        openWorld();
        BlockDecoratedPot loaded = assertInstanceOf(BlockDecoratedPot.class, level.getBlock(8, 64, 8));
        assertTrue(hand.equalsExact(loaded.getBlockEntity().getItem()));
        assertEquals(1, loaded.getComparatorInputOverride());
        Item intact = loaded.toItem();
        assertEquals("minecraft:heart_pottery_sherd", intact.getNamedTag().getList("sherds").get(3).parseValue());
        assertFalse(intact.getNamedTag().contains("item"));
        level.useBreakOn(loaded);
        List<Item> dropped = drops();
        assertEquals(2, dropped.size());
        assertTrue(dropped.stream().anyMatch(hand::equalsExact));
        assertTrue(dropped.stream().anyMatch(intact::equalsExact));
        assertNull(level.getBlockEntity(loaded));
    }

    @Test
    void editingALoadedPotInPlaceSurvivesSavingACleanChunk() {
        tile.setItem(Item.get(Item.DIAMOND, 0, 5));
        assertTrue(level.save(true));
        level.close();
        openWorld();
        tile = assertInstanceOf(BlockEntityDecoratedPot.class, level.getBlockEntity(pot));
        Item live = tile.getItem();
        assertEquals(5, live.getCount());
        assertFalse(chunk.hasChanged());
        live.setCount(2);
        assertTrue(level.save(true));
        level.close();
        openWorld();
        tile = assertInstanceOf(BlockEntityDecoratedPot.class, level.getBlockEntity(pot));
        assertTrue(Item.get(Item.DIAMOND, 0, 2).equalsExact(tile.getItem()));
    }

    @Test
    void retainedSetterReferenceIsTrackedAcrossSavesUntilTheSlotIsReplaced() {
        Item supplied = Item.get(Item.DIAMOND, 0, 5);
        tile.setItem(supplied);
        var provider = (LevelDBProvider) chunk.getProvider();
        provider.saveChunkSync(0, 0, chunk);
        assertFalse(chunk.hasChanged());
        supplied.setCustomName("museum");
        assertTrue(chunk.hasChanged());
        provider.saveChunkSync(0, 0, chunk);
        assertFalse(chunk.hasChanged());
        supplied.setCount(2);
        assertTrue(chunk.hasChanged());
        tile.setItem(0, Item.get(Item.EMERALD));
        provider.saveChunkSync(0, 0, chunk);
        supplied.setCount(0);
        assertFalse(chunk.hasChanged());
        assertTrue(Item.get(Item.EMERALD).equalsExact(tile.getItem()));
    }

    @Test
    void placingInWaterPreservesBothWaterAndDecorations() {
        Vector3 base = new Vector3(10, 63, 8);
        assertTrue(level.setBlock(base, Block.get(Block.STONE), false, false));
        assertTrue(level.setBlock(base.up(), Block.get(Block.STILL_WATER), false, false));
        Item item = pot.toItem();
        assertNotNull(level.useItemOn(base, item, BlockFace.UP, 0.5f, 1, 0.5f));
        var placed = assertInstanceOf(BlockDecoratedPot.class, level.getBlock(base.up()));
        assertEquals(Block.STILL_WATER, level.getBlock(base.up(), BlockLayer.WATERLOGGED).getId());
        assertTrue(item.equalsExact(placed.toItem()));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void silkTouchRecoversTheIntactPotOnlyInSurvival(boolean creative) {
        Player player = mock(Player.class);
        when(player.isOp()).thenReturn(true);
        when(player.getGamemode()).thenReturn(creative ? Player.CREATIVE : Player.SURVIVAL);
        when(player.isCreative()).thenReturn(creative);
        when(player.isSurvival()).thenReturn(!creative);
        Item pickaxe = Item.get(Item.DIAMOND_PICKAXE);
        pickaxe.addEnchantment(Enchantment.getEnchantment(Enchantment.ID_SILK_TOUCH));
        Item intact = pot.toItem();
        Item stored = Item.get(Item.EMERALD, 0, 2);
        tile.setItem(stored);

        assertNotNull(level.useBreakOn(pot, pickaxe, player));

        assertTrue(level.getBlock(pot).isAir());
        List<Item> items = drops();
        assertEquals(creative ? 1 : 2, items.size());
        assertTrue(items.stream().anyMatch(stored::equalsExact));
        assertEquals(!creative, items.stream().anyMatch(intact::equalsExact));
    }

    @Test
    void hopperTicksTransferThroughAnAlreadySleepingPotOutlet() {
        assertTrue(level.setBlock(pot.down(), Block.get(Block.HOPPER_BLOCK), false, false));
        assertTrue(level.setBlock(pot.up(), Block.get(Block.HOPPER_BLOCK), false, false));
        var lower = new BlockEntityHopper(chunk, BlockEntity.getDefaultCompound(pot.down(), BlockEntity.HOPPER)
                .putInt("TransferCooldown", 0));
        var upper = new BlockEntityHopper(chunk, BlockEntity.getDefaultCompound(pot.up(), BlockEntity.HOPPER)
                .putInt("TransferCooldown", 0));
        assertFalse(lower.onUpdate());
        upper.getInventory().setItem(0, Item.get(Item.SNOWBALL, 0, 2));
        assertTrue(upper.onUpdate());
        assertEquals(1, upper.getInventory().getItem(0).getCount());
        assertTrue(Item.get(Item.SNOWBALL).equalsExact(tile.getItem()));
        assertTrue(lower.onUpdate());
        assertTrue(tile.getItem().isNull());
        assertTrue(Item.get(Item.SNOWBALL).equalsExact(lower.getInventory().getItem(0)));
    }

    @ParameterizedTest
    @CsvSource({"push,63,2", "push,62,2", "pull,0,2", "cart,63,2", "push,0,0", "pull,0,0", "cart,0,0"})
    void hopperTransfersAtMostOneItemAfterListenerChanges(String direction, int initial, int count) {
        boolean pull = direction.equals("pull");
        Vector3 pos = pull ? pot.down() : pot.up();
        BlockHopper.IHopper hopper;
        if (direction.equals("cart")) {
            hopper = new EntityMinecartHopper(chunk, Entity.getDefaultNBT(pos.add(0.5, 0, 0.5)));
        } else {
            assertTrue(level.setBlock(pos, Block.get(Block.HOPPER_BLOCK), false, false));
            hopper = new BlockEntityHopper(chunk, BlockEntity.getDefaultCompound(pos, BlockEntity.HOPPER));
        }
        Inventory source = pull ? tile.getInventory() : hopper.getInventory();
        Inventory target = pull ? hopper.getInventory() : tile.getInventory();
        source.setItem(0, Item.get(Item.DIAMOND, 0, 3));
        if (initial > 0) {
            target.setItem(0, Item.get(Item.DIAMOND, 0, initial));
        }
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            call.<InventoryMoveItemEvent>getArgument(0).getItem().setCount(count);
            return null;
        }).when(plugins).callEvent(any(InventoryMoveItemEvent.class));

        boolean moved = pull ? hopper.pullItems() : hopper.pushItems();

        verify(plugins).callEvent(any(InventoryMoveItemEvent.class));
        assertEquals(count > 0, moved);
        assertEquals(moved ? 2 : 3, source.getItem(0).getCount());
        if (moved) {
            assertTrue(Item.get(Item.DIAMOND, 0, initial + 1).equalsExact(target.getItem(0)));
        } else {
            assertTrue(target.isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"take", "break", "replace", "takeOne"})
    void hopperCannotDebitAStalePotAfterTheMoveEvent(String change) {
        assertTrue(level.setBlock(pot.down(), Block.get(Block.HOPPER_BLOCK), false, false));
        var hopper = new BlockEntityHopper(chunk, BlockEntity.getDefaultCompound(pot.down(), BlockEntity.HOPPER));
        Item stack = Item.get(Item.DIAMOND, 0, 3);
        tile.setItem(stack);
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            if (change.equals("break")) {
                level.useBreakOn(pot);
            } else if (change.equals("takeOne")) {
                level.dropItem(pot, Item.get(Item.DIAMOND));
                tile.setItem(stack.decrement(1));
            } else {
                level.dropItem(pot, tile.getItem());
                tile.getInventory().clear(0);
                if (change.equals("replace")) {
                    tile.setItem(Item.get(Item.EMERALD, 0, 3));
                }
            }
            return null;
        }).when(plugins).callEvent(any(InventoryMoveItemEvent.class));

        assertFalse(hopper.pullItems());
        verify(plugins).callEvent(any(InventoryMoveItemEvent.class));
        assertTrue(hopper.getInventory().isEmpty());
        int dropped = drops().stream().filter(stack::equals).mapToInt(Item::getCount).sum();
        assertEquals(change.equals("takeOne") ? 1 : 3, dropped);
        if (change.equals("replace")) {
            assertTrue(Item.get(Item.EMERALD, 0, 3).equalsExact(tile.getItem()));
        } else if (change.equals("takeOne")) {
            assertTrue(stack.decrement(1).equalsExact(tile.getItem()));
        } else {
            assertTrue(tile.getInventory().isEmpty());
        }
    }

    @Test
    void hopperKeepsItsItemWhenTheDestinationPotIsBrokenDuringTheEvent() {
        assertTrue(level.setBlock(pot.up(), Block.get(Block.HOPPER_BLOCK), false, false));
        var hopper = new BlockEntityHopper(chunk, BlockEntity.getDefaultCompound(pot.up(), BlockEntity.HOPPER));
        Item stack = Item.get(Item.DIAMOND, 0, 3);
        hopper.getInventory().setItem(0, stack);
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            level.useBreakOn(pot);
            return null;
        }).when(plugins).callEvent(any(InventoryMoveItemEvent.class));

        assertFalse(hopper.pushItems());
        assertTrue(tile.closed);
        assertTrue(tile.getInventory().isEmpty());
        assertTrue(stack.equalsExact(hopper.getInventory().getItem(0)));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void replacingThePotDuringTransferInvalidatesEitherEnd(boolean push) {
        Vector3 pos = push ? pot.up() : pot.down();
        assertTrue(level.setBlock(pos, Block.get(Block.HOPPER_BLOCK), false, false));
        var hopper = new BlockEntityHopper(chunk, BlockEntity.getDefaultCompound(pos, BlockEntity.HOPPER));
        var from = push ? hopper.getInventory() : tile.getInventory();
        var to = push ? tile.getInventory() : hopper.getInventory();
        Item stack = Item.get(Item.DIAMOND, 0, 3);
        assertTrue(from.setItem(0, stack));
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            assertTrue(level.setBlock(pot, Block.get(Block.STONE), false, false));
            assertNull(level.getBlockEntity(pot));
            return null;
        }).when(plugins).callEvent(any(InventoryMoveItemEvent.class));

        assertFalse(push ? hopper.pushItems() : hopper.pullItems());
        verify(plugins).callEvent(any(InventoryMoveItemEvent.class));
        assertTrue(stack.equalsExact(from.getItem(0)));
        assertTrue(to.isEmpty());
    }

    @Test
    void hopperChecksBothHalvesOfADoubleChestAfterTheMoveEvent() {
        var pos = pot.north();
        assertTrue(level.setBlock(pos, Block.get(Block.CHEST), false, false));
        assertTrue(level.setBlock(pos.east(), Block.get(Block.CHEST), false, false));
        var first = new BlockEntityChest(chunk, BlockEntity.getDefaultCompound(pos, BlockEntity.CHEST));
        var second = new BlockEntityChest(chunk, BlockEntity.getDefaultCompound(pos.east(), BlockEntity.CHEST));
        assertTrue(first.pairWith(second));
        var chest = assertInstanceOf(DoubleChestInventory.class, first.getInventory());
        var right = chest.getRightSide();
        assertTrue(right.setItem(0, Item.get(Item.DIAMOND)));
        assertTrue(level.setBlock(pos.down(), Block.get(Block.HOPPER_BLOCK), false, false));
        var hopper = new BlockEntityHopper(chunk, BlockEntity.getDefaultCompound(pos.down(), BlockEntity.HOPPER));
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            assertTrue(level.setBlock(right.getHolder(), Block.get(Block.STONE), false, false));
            return null;
        }).when(plugins).callEvent(any(InventoryMoveItemEvent.class));

        assertFalse(hopper.pullItems());
        verify(plugins).callEvent(any(InventoryMoveItemEvent.class));
        assertTrue(hopper.getInventory().isEmpty());
        assertEquals(1, right.getItem(0).getCount());
    }

    @ParameterizedTest
    @CsvSource({"true,2,0", "false,2,0", "true,2,63", "false,2,63",
            "true,0,0", "false,0,0", "true,1,0", "false,1,0"})
    void hopperAndMinecartConserveItemsWhenTheListenerChangesTheCount(boolean push, int count, int initial) {
        var pos = pot.up(2);
        assertTrue(level.setBlock(pos, Block.get(Block.HOPPER_BLOCK), false, false));
        var hopper = new BlockEntityHopper(chunk, BlockEntity.getDefaultCompound(pos, BlockEntity.HOPPER));
        var cart = new EntityMinecartHopper(chunk, Entity.getDefaultNBT(pos.add(0.5, push ? -1 : 1, 0.5)));
        if (push) {
            hopper.setMinecartInvPushTo(cart);
        } else {
            hopper.setMinecartInvPickupFrom(cart);
        }
        Inventory source = push ? hopper.getInventory() : cart.getInventory();
        Inventory target = push ? cart.getInventory() : hopper.getInventory();
        source.setItem(0, Item.get(Item.DIAMOND, 0, 3));
        if (initial > 0) {
            target.setItem(0, Item.get(Item.DIAMOND, 0, initial));
            for (int i = 1; i < target.getSize(); i++) {
                target.setItem(i, Item.get(Item.EMERALD, 0, 64));
            }
        }
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            call.<InventoryMoveItemEvent>getArgument(0).getItem().setCount(count);
            return null;
        }).when(plugins).callEvent(any(InventoryMoveItemEvent.class));

        boolean moved = push ? hopper.pushItemsIntoMinecart() : hopper.pullItemsFromMinecart();

        verify(plugins).callEvent(any(InventoryMoveItemEvent.class));
        assertEquals(count > 0, moved);
        assertEquals(moved ? 2 : 3, source.getItem(0).getCount());
        assertEquals(moved ? initial + 1 : initial, target.getItem(0).getCount());
        assertSame(moved ? null : cart, push ? hopper.getMinecartInvPushTo() : hopper.getMinecartInvPickupFrom());
    }

    @ParameterizedTest
    @CsvSource({"true,0,cancel", "true,63,cancel", "false,1,cancel", "false,3,cancel",
            "true,0,restore", "true,3,restore", "false,1,restore", "false,3,restore",
            "true,3,mutate", "false,3,mutate"})
    void rejectedMinecartSlotChangeLeavesBothInventoriesIntact(boolean push, int cartCount, String rejection) {
        var pos = pot.up(2);
        assertTrue(level.setBlock(pos, Block.get(Block.HOPPER_BLOCK), false, false));
        var hopper = new BlockEntityHopper(chunk, BlockEntity.getDefaultCompound(pos, BlockEntity.HOPPER));
        var cart = new EntityMinecartChest(chunk, Entity.getDefaultNBT(pos.add(0.5, push ? -1 : 1, 0.5)));
        hopper.getInventory().setItem(0, Item.get(Item.DIAMOND, 0, 3));
        cart.getInventory().setItem(0, Item.get(Item.DIAMOND, 0, cartCount));
        var plugins = MockServer.get().getPluginManager();
        clearInvocations(plugins);
        doAnswer(call -> {
            EntityInventoryChangeEvent event = call.getArgument(0);
            switch (rejection) {
                case "cancel" -> event.setCancelled();
                case "restore" -> event.setNewItem(event.getOldItem());
                case "mutate" -> event.getNewItem().setCount(event.getOldItem().getCount());
                default -> fail(rejection);
            }
            return null;
        }).when(plugins).callEvent(any(EntityInventoryChangeEvent.class));

        if (push) {
            hopper.setMinecartInvPushTo(cart);
            assertFalse(hopper.pushItemsIntoMinecart());
        } else {
            hopper.setMinecartInvPickupFrom(cart);
            assertFalse(hopper.pullItemsFromMinecart());
        }
        verify(plugins).callEvent(any(EntityInventoryChangeEvent.class));
        assertEquals(cartCount, cart.getInventory().getItem(0).getCount());
        assertEquals(3, hopper.getInventory().getItem(0).getCount());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void minecartWriteCallbackCannotRestoreItemsAlreadyTakenFromTheHopper(boolean cancel) {
        var pos = pot.up(2);
        assertTrue(level.setBlock(pos, Block.get(Block.HOPPER_BLOCK), false, false));
        var hopper = new BlockEntityHopper(chunk, BlockEntity.getDefaultCompound(pos, BlockEntity.HOPPER));
        var cart = new EntityMinecartChest(chunk, Entity.getDefaultNBT(pos.add(0.5, -1, 0.5)));
        hopper.setMinecartInvPushTo(cart);
        Item stack = Item.get(Item.DIAMOND, 0, 3);
        hopper.getInventory().setItem(0, stack);
        cart.getInventory().setItem(0, stack);
        var plugins = MockServer.get().getPluginManager();
        clearInvocations(plugins);
        doAnswer(call -> {
            level.dropItem(pos, hopper.getInventory().getItem(0));
            hopper.getInventory().clear(0);
            call.<EntityInventoryChangeEvent>getArgument(0).setCancelled(cancel);
            return null;
        }).when(plugins).callEvent(any(EntityInventoryChangeEvent.class));

        assertFalse(hopper.pushItemsIntoMinecart());
        verify(plugins).callEvent(any(EntityInventoryChangeEvent.class));
        assertTrue(hopper.getInventory().isEmpty());
        assertTrue(stack.equalsExact(cart.getInventory().getItem(0)));
        assertEquals(1, drops().size());
        assertTrue(stack.equalsExact(drops().get(0)));
    }

    @ParameterizedTest
    @CsvSource({"dispense,take", "dispense,replace", "move,take", "move,replace", "move,reduce", "move,break"})
    void dropperDoesNotReuseAChangedSourceSlot(String phase, String change) {
        var source = placeDropperFacing(pot);
        Item stack = Item.get(Item.DIAMOND, 0, 3);
        source.getInventory().setItem(0, stack);
        var plugins = MockServer.get().getPluginManager();
        var eventType = phase.equals("dispense") ? BlockDispenseEvent.class : InventoryMoveItemEvent.class;
        doAnswer(call -> {
            if (change.equals("break")) {
                level.useBreakOn(source);
            } else if (change.equals("reduce")) {
                level.dropItem(source, Item.get(Item.DIAMOND));
                source.getInventory().setItem(0, stack.decrement(1));
            } else {
                level.dropItem(source, source.getInventory().getItem(0));
                source.getInventory().clear(0);
                if (change.equals("replace")) {
                    source.getInventory().setItem(0, Item.get(Item.EMERALD, 0, 3));
                }
            }
            return null;
        }).when(plugins).callEvent(any(eventType));

        ((BlockDropper) level.getBlock(source)).dispense();

        verify(plugins).callEvent(any(eventType));
        if (phase.equals("dispense")) {
            verify(plugins, never()).callEvent(any(InventoryMoveItemEvent.class));
        }
        assertTrue(tile.getInventory().isEmpty());
        int dropped = drops().stream().filter(stack::equals).mapToInt(Item::getCount).sum();
        assertEquals(change.equals("reduce") ? 1 : 3, dropped);
        if (change.equals("replace")) {
            assertTrue(Item.get(Item.EMERALD, 0, 3).equalsExact(source.getInventory().getItem(0)));
        } else if (change.equals("reduce")) {
            assertTrue(stack.decrement(1).equalsExact(source.getInventory().getItem(0)));
        } else {
            assertTrue(source.getInventory().isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void dropperDoesNotEjectAStaleItemWhenABarrelTransferIsCancelled(boolean take) {
        var pos = pot.north();
        assertTrue(level.setBlock(pos, Block.get(Block.BARREL), false, false));
        var barrel = new BlockEntityBarrel(chunk, BlockEntity.getDefaultCompound(pos, BlockEntity.BARREL));
        var source = placeDropperFacing(pos);
        Item stack = Item.get(Item.DIAMOND, 0, 3);
        source.getInventory().setItem(0, stack);
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            call.<InventoryMoveItemEvent>getArgument(0).setCancelled();
            if (take) {
                level.dropItem(source, source.getInventory().getItem(0));
                source.getInventory().clear(0);
            }
            return null;
        }).when(plugins).callEvent(any(InventoryMoveItemEvent.class));

        ((BlockDropper) level.getBlock(source)).dispense();

        verify(plugins).callEvent(any(InventoryMoveItemEvent.class));
        assertTrue(barrel.getInventory().isEmpty());
        assertEquals(1, drops().size());
        assertTrue(Item.get(Item.DIAMOND, 0, take ? 3 : 1).equalsExact(drops().get(0)));
        assertEquals(take ? 0 : 2, source.getInventory().getItem(0).getCount());
    }

    @Test
    void dropperKeepsItsItemIfThePotIsBrokenDuringTheMove() {
        var source = placeDropperFacing(pot);
        Item stack = Item.get(Item.DIAMOND, 0, 3);
        source.getInventory().setItem(0, stack);
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            level.useBreakOn(pot);
            return null;
        }).when(plugins).callEvent(any(InventoryMoveItemEvent.class));

        ((BlockDropper) level.getBlock(source)).dispense();

        assertTrue(tile.closed);
        assertTrue(tile.getInventory().isEmpty());
        assertTrue(stack.equalsExact(source.getInventory().getItem(0)));
        assertTrue(drops().stream().noneMatch(stack::equals));
    }

    @Test
    void replacingTheDestinationDuringDispenseDoesNotEjectOrTransferTheItem() {
        var pos = pot.north();
        assertTrue(level.setBlock(pos, Block.get(Block.BARREL), false, false));
        var barrel = new BlockEntityBarrel(chunk, BlockEntity.getDefaultCompound(pos, BlockEntity.BARREL));
        var source = placeDropperFacing(pos);
        Item stack = Item.get(Item.DIAMOND, 0, 3);
        assertTrue(source.getInventory().setItem(0, stack));
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            assertTrue(level.setBlock(pos, Block.get(Block.STONE), false, false));
            return null;
        }).when(plugins).callEvent(any(InventoryMoveItemEvent.class));

        ((BlockDropper) level.getBlock(source)).dispense();

        assertNull(level.getBlockEntity(pos));
        assertTrue(stack.equalsExact(source.getInventory().getItem(0)));
        assertTrue(barrel.getInventory().isEmpty());
        assertTrue(drops().isEmpty());
    }

    private BlockEntityDropper placeDropperFacing(Vector3 target) {
        Vector3 pos = target.west();
        assertTrue(level.setBlock(pos, Block.get(Block.DROPPER, BlockFace.EAST.getIndex()), false, false));
        return new BlockEntityDropper(chunk, BlockEntity.getDefaultCompound(pos, BlockEntity.DROPPER));
    }

    @ParameterizedTest
    @CsvSource({"true,63", "false,63", "true,62", "false,62"})
    void dropperMovesOnlyOneItemEvenWhenAListenerIncreasesTheCount(boolean toPot, int initial) {
        Vector3 target = toPot ? pot : pot.north();
        Inventory destination = tile.getInventory();
        if (!toPot) {
            assertTrue(level.setBlock(target, Block.get(Block.BARREL), false, false));
            destination = new BlockEntityBarrel(chunk, BlockEntity.getDefaultCompound(target, BlockEntity.BARREL)).getInventory();
            for (int i = 1; i < destination.getSize(); i++) {
                destination.setItem(i, Item.get(Item.STONE, 0, 64));
            }
        }
        destination.setItem(0, Item.get(Item.DIAMOND, 0, initial));
        var source = placeDropperFacing(target);
        source.getInventory().setItem(0, Item.get(Item.DIAMOND, 0, 3));
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            call.<InventoryMoveItemEvent>getArgument(0).getItem().setCount(2);
            return null;
        }).when(plugins).callEvent(any(InventoryMoveItemEvent.class));

        ((BlockDropper) level.getBlock(source)).dispense();

        verify(plugins).callEvent(any(InventoryMoveItemEvent.class));
        assertTrue(Item.get(Item.DIAMOND, 0, 2).equalsExact(source.getInventory().getItem(0)));
        assertTrue(Item.get(Item.DIAMOND, 0, initial + 1).equalsExact(destination.getItem(0)));
        assertTrue(drops().isEmpty());
    }

    @Test
    void arrowGrazingTheEmptyRimOfTheBlockMissesTheInsetPot() {
        EntityArrow arrow = new EntityArrow(chunk, Entity.getDefaultNBT(new Vector3(6.5, 64.5, 8)));
        assertTrue(arrow.move(3, 0, 0));
        assertFalse(arrow.isCollided);
        assertSame(tile, level.getBlockEntity(pot));
        assertTrue(drops().isEmpty());
    }

    @Test
    void explosionWithoutTileDropsClearsThePotAndItsContents() {
        level.getGameRules().setGameRule(GameRule.DO_TILE_DROPS, false);
        tile.setItem(Item.get(Item.DIAMOND));
        explodePot(new Explosion(pot, 1, (Entity) null), 100);
        assertTrue(drops().isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"ordinary,100", "strong,100", "weak,100", "ordinary,0"})
    void explosionsYieldThePotSeparatelyFromItsContents(String kind, int yield) {
        Explosion explosion = switch (kind) {
            case "weak" -> new WeakExplosion(pot, 1, null);
            case "strong" -> new StrongExplosion(pot, 1, null);
            default -> new Explosion(pot, 1, (Entity) null);
        };
        Item stored = Item.get(Item.DIAMOND, 0, 2);
        tile.setItem(stored);
        Item intact = pot.toItem();
        explodePot(explosion, yield);
        List<Item> items = drops();
        assertEquals(yield == 0 ? 1 : 2, items.size());
        assertTrue(items.stream().anyMatch(stored::equalsExact));
        assertEquals(yield != 0, items.stream().anyMatch(intact::equalsExact));
    }

    private void explodePot(Explosion explosion, int yield) {
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            EntityExplodeEvent event = call.getArgument(0);
            event.setBlockList(List.of(pot));
            event.setYield(yield);
            return null;
        }).when(plugins).callEvent(any(EntityExplodeEvent.class));
        assertTrue(explosion.explodeB());
        assertTrue(level.getBlock(pot).isAir());
        assertNull(level.getBlockEntity(pot));
        assertTrue(tile.closed);
    }

    @Test
    void pistonBreaksThePotButStickyRetractionLeavesItInPlace() {
        BlockPistonBase piston = (BlockPistonBase) Block.get(Block.STICKY_PISTON, BlockFace.WEST.getIndex(), level, 6, 64, 8);
        var retract = piston.new BlocksCalculator(false);
        assertTrue(retract.canMove());
        assertTrue(retract.getBlocksToMove().isEmpty());
        assertTrue(retract.getBlocksToDestroy().isEmpty());
        piston.x++;
        var extend = piston.new BlocksCalculator(true);
        assertTrue(extend.canMove());
        assertTrue(extend.getBlocksToMove().isEmpty());
        assertEquals(List.of(pot), extend.getBlocksToDestroy());
    }

    @Test
    void snowballShattersThePotEvenWhenItsIntendedEndIsPastThePot() {
        tile.setItem(Item.get(Item.DIAMOND, 0, 3));
        shootSnowball(3);
        assertShattered();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void snowballHitsOnlyTheNearerOfTheChickenAndPot(boolean behind) {
        var chicken = new EntityChicken(chunk, Entity.getDefaultNBT(new Vector3(behind ? 9.25 : 7.5, 64, 8.5)));
        chicken.spawnToAll();
        var ball = new EntitySnowball(chunk, Entity.getDefaultNBT(new Vector3(6.5, 64.5, 8.5)));
        ball.motionX = 3;
        ball.onUpdate(1);

        var event = ArgumentCaptor.forClass(ProjectileHitEvent.class);
        verify(MockServer.get().getPluginManager()).callEvent(event.capture());
        var hit = event.getValue().getMovingObjectPosition();
        if (behind) {
            assertNull(hit.entityHit);
            assertEquals(pot.asBlockVector3(), new BlockVector3(hit.blockX, hit.blockY, hit.blockZ));
            assertTrue(level.getBlock(pot).isAir());
        } else {
            assertSame(chicken, hit.entityHit);
            assertSame(tile, level.getBlockEntity(pot));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void iceProjectilesShatterThePotBeforeClosing(boolean bomb) {
        tile.setItem(Item.get(Item.DIAMOND, 0, 3));
        var nbt = Entity.getDefaultNBT(new Vector3(7.75, 64.5, 8.5));
        var shot = bomb ? new EntityIceBomb(chunk, nbt) : new EntityIceBall(chunk, nbt);
        shot.motionX = 1.2;
        shot.onUpdate(1);

        assertTrue(shot.closed);
        assertShattered();
        verify(MockServer.get().getPluginManager()).callEvent(any(EntityBlockChangeEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void cancelledIceImpactCannotRepeatOrShatterThePotNextTick(boolean bomb, boolean cancelOnce) {
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            call.<ProjectileHitEvent>getArgument(0).setCancelled();
            return null;
        }).when(plugins).callEvent(any(ProjectileHitEvent.class));
        var nbt = Entity.getDefaultNBT(new Vector3(7.75, 64.5, 8.5));
        var shot = bomb ? new EntityIceBomb(chunk, nbt) : new EntityIceBall(chunk, nbt);
        shot.motionX = 1.2;
        shot.onUpdate(1);
        if (cancelOnce) {
            doNothing().when(plugins).callEvent(any(ProjectileHitEvent.class));
        }
        for (int tick = 2; tick <= 8; tick++) {
            shot.onUpdate(tick);
        }
        verify(plugins).callEvent(any(ProjectileHitEvent.class));
        verify(plugins, never()).callEvent(any(EntityBlockChangeEvent.class));
        assertTrue(shot.closed);
        assertSame(tile, level.getBlockEntity(pot));
        assertTrue(drops().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void diagonalSnowballHitsTheFirstPotEvenIfItWouldSlidePastTheEdge(boolean adjacent) {
        Vector3 neighbor = new Vector3(8, 64, 9);
        if (adjacent) {
            assertTrue(level.setBlock(neighbor, Block.get(Block.DECORATED_POT), false, false));
            ((BlockDecoratedPot) level.getBlock(neighbor)).createBlockEntity().setItem(Item.get(Item.EMERALD));
        }
        tile.setItem(Item.get(Item.DIAMOND, 0, 3));
        var ball = new EntitySnowball(chunk, Entity.getDefaultNBT(new Vector3(7.65, 64.5, 8.5)));
        ball.motionX = 1.15;
        ball.motionZ = 0.88;
        ball.onUpdate(1);

        var event = ArgumentCaptor.forClass(ProjectileHitEvent.class);
        verify(MockServer.get().getPluginManager()).callEvent(event.capture());
        var hit = event.getValue().getMovingObjectPosition();
        assertEquals(pot.asBlockVector3(), new BlockVector3(hit.blockX, hit.blockY, hit.blockZ));
        assertShattered();
        if (adjacent) {
            var other = assertInstanceOf(BlockEntityDecoratedPot.class, level.getBlockEntity(neighbor));
            assertEquals(Item.EMERALD, other.getItem().getId());
        }
    }

    @Test
    void diagonalSnowballCannotSkipAPotBetweenTheTwoAxisMoves() {
        tile.setItem(Item.get(Item.DIAMOND, 0, 3));
        var ball = new EntitySnowball(chunk, Entity.getDefaultNBT(new Vector3(7.92, 64.5, 7.92)));
        ball.motionX = 1.2;
        ball.motionZ = 1.2;
        ball.onUpdate(1);
        assertTrue(ball.isCollided);
        assertShattered();
    }

    @Test
    void diagonalSnowballPassingOutsideTheCornerDoesNotHitAir() {
        var ball = new EntitySnowball(chunk, Entity.getDefaultNBT(new Vector3(7.9, 64.5, 8.9)));
        ball.motionX = 0.2;
        ball.motionZ = 1.4;
        ball.onUpdate(1);
        assertFalse(ball.isCollided);
        verify(MockServer.get().getPluginManager(), never()).callEvent(any(ProjectileHitEvent.class));
        assertSame(tile, level.getBlockEntity(pot));
    }

    @Test
    void snowballCannotBreakAPotOnTheFarSideOfAWall() {
        assertTrue(level.setBlock(new Vector3(7, 64, 8), Block.get(Block.STONE), false, false));
        shootSnowball(2);
        assertSame(tile, level.getBlockEntity(pot));
        assertTrue(drops().isEmpty());
    }

    private void shootSnowball(double speed) {
        EntitySnowball ball = new EntitySnowball(chunk, Entity.getDefaultNBT(new Vector3(6.5, 64.5, 8.5)));
        ball.motionX = speed;
        ball.onUpdate(1);
        assertTrue(ball.isCollided);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void projectilesAreNotDeletedWhenThePotShatters(boolean trident) {
        tile.setItem(Item.get(Item.DIAMOND, 0, 3));
        var nbt = Entity.getDefaultNBT(new Vector3(8.5, 65.22, 8.5));
        var shot = trident ? new EntityThrownTrident(chunk, nbt) : new EntityArrow(chunk, nbt);
        assertTrue(shot.move(0, -1, 0));
        assertShattered();
        assertFalse(shot.closed);
        double height = shot.y;
        shot.onUpdate(1);
        assertTrue(shot.y < height, "the shattered pot cannot hold a projectile in midair");
    }

    @Test
    void restoredWaterCannotHoldAnArrowAfterThePotShatters() {
        assertTrue(level.setBlock(pot, BlockLayer.WATERLOGGED, Block.get(Block.STILL_WATER), false, false));
        var arrow = new EntityArrow(chunk, Entity.getDefaultNBT(new Vector3(8.5, 65.22, 8.5)));
        assertTrue(arrow.move(0, -1, 0));
        assertTrue(tile.closed);
        assertTrue(level.getBlock(pot).isWater());
        double impact = arrow.y;
        arrow.onUpdate(1);
        assertFalse(arrow.hadCollision);
        assertFalse(arrow.isCollided);
        assertTrue(arrow.y < impact);
    }

    @Test
    void arrowTipHittingTheBottomOfThePotIsEnough() {
        tile.setItem(Item.get(Item.DIAMOND, 0, 3));
        EntityArrow arrow = new EntityArrow(chunk, Entity.getDefaultNBT(new Vector3(8.5, 63.2, 8.5)));
        assertTrue(arrow.move(0, 0.79, 0));
        assertTrue(arrow.isCollided);
        assertTrue(arrow.y < 64);
        assertShattered();
    }

    private void assertShattered() {
        assertTrue(level.getBlock(pot).isAir());
        assertTrue(tile.closed);
        assertNull(level.getBlockEntity(pot));
        List<Item> dropped = drops();
        assertEquals(5, dropped.size());
        assertEquals(3, dropped.stream().filter(item -> item.getId() == Item.BRICK).count());
        assertTrue(dropped.stream().anyMatch(Item.get(Item.DIAMOND, 0, 3)::equalsExact));
        assertTrue(dropped.stream().anyMatch(Item.fromString("minecraft:heart_pottery_sherd")::equalsExact));
    }

    private List<Item> drops() {
        return Arrays.stream(level.getEntities()).filter(EntityItem.class::isInstance)
                .map(entity -> ((EntityItem) entity).getItem()).toList();
    }

    @Test
    void projectileRuleAndBothCancellationPointsProtectThePot() {
        var plugins = MockServer.get().getPluginManager();
        level.getGameRules().setGameRule(GameRule.PROJECTILES_CAN_BREAK_BLOCKS, false);
        shootSnowball(2);
        assertSame(tile, level.getBlockEntity(pot));
        level.getGameRules().setGameRule(GameRule.PROJECTILES_CAN_BREAK_BLOCKS, true);
        doAnswer(call -> {
            call.<ProjectileHitEvent>getArgument(0).setCancelled();
            return null;
        }).when(plugins).callEvent(any(ProjectileHitEvent.class));
        shootSnowball(2);
        verify(plugins, never()).callEvent(any(EntityBlockChangeEvent.class));
        doNothing().when(plugins).callEvent(any(ProjectileHitEvent.class));
        doAnswer(call -> {
            call.<EntityBlockChangeEvent>getArgument(0).setCancelled();
            return null;
        }).when(plugins).callEvent(any(EntityBlockChangeEvent.class));
        shootSnowball(2);
        verify(plugins).callEvent(any(EntityBlockChangeEvent.class));
        assertSame(tile, level.getBlockEntity(pot));
        assertTrue(drops().isEmpty());
    }
}
