package cn.nukkit.blockentity;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockDecoratedPot;
import cn.nukkit.block.BlockDropper;
import cn.nukkit.blockentity.BlockEntityDecoratedPot.DecoratedFace;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.item.EntityMinecartHopper;
import cn.nukkit.event.inventory.InventoryMoveItemEvent;
import cn.nukkit.inventory.special.DecoratedPotRecipe;
import cn.nukkit.item.Item;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.vibration.VibrationManager;
import cn.nukkit.level.vibration.VibrationType;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.network.protocol.BlockEntityDataPacket;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.protocol.types.inventory.ContainerType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DecoratedPotTest {
    private static final List<String> SIDES = List.of("minecraft:heart_pottery_sherd", "minecraft:angler_pottery_sherd",
            "minecraft:skull_pottery_sherd", "minecraft:flow_pottery_sherd");
    private Level level;
    private BaseFullChunk chunk;
    private BlockDecoratedPot pot;
    private BlockEntityDecoratedPot tile;
    private Player player;
    private VibrationManager vibrations;

    @BeforeAll
    static void init() {
        MockServer.init();
        BlockEntity.registerBlockEntity(BlockEntity.DECORATED_POT, BlockEntityDecoratedPot.class);
    }

    @BeforeEach
    void setup() {
        MockServer.reset();
        level = mock(Level.class);
        vibrations = mock(VibrationManager.class);
        when(level.getServer()).thenReturn(MockServer.get());
        when(level.getGameRules()).thenReturn(GameRules.getDefault());
        when(level.getVibrationManager()).thenReturn(vibrations);
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        LevelProvider provider = mock(LevelProvider.class);
        when(provider.getMinBlockY()).thenReturn(-64);
        when(provider.getMaxBlockY()).thenReturn(319);
        when(provider.getLevel()).thenReturn(level);
        chunk = LevelDBChunk.getEmptyChunk(0, 0, provider);
        chunk.setGenerated();
        when(level.getChunk(0, 0)).thenReturn(chunk);
        when(level.getChunk(0, 0, true)).thenReturn(chunk);
        when(level.getChunkIfLoaded(0, 0)).thenReturn(chunk);
        when(level.getBlockEntity(any(Vector3.class))).thenAnswer(call -> {
            Vector3 pos = call.getArgument(0);
            return chunk.getTile(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ());
        });
        pot = (BlockDecoratedPot) Block.get(Block.DECORATED_POT, 0, level, 4, 64, 6);
        chunk.setBlock(4, 64, 6, pot.getId());
        when(level.getBlock(any(Vector3.class))).thenReturn(pot);
        when(level.getBlock(4, 64, 6, 0)).thenReturn(pot);
        tile = pot.createBlockEntity();
        player = mock(Player.class);
        player.protocol = ProtocolInfo.CURRENT_PROTOCOL;
        when(player.isSurvival()).thenReturn(true);
    }

    private void decorate() {
        tile.setDecoration(DecoratedFace.BACK, SIDES.get(0));
        tile.setDecoration(DecoratedFace.LEFT, SIDES.get(1));
        tile.setDecoration(DecoratedFace.RIGHT, SIDES.get(2));
        tile.setDecoration(DecoratedFace.FRONT, SIDES.get(3));
    }

    @Test
    void plainPotPickedUpByHandStacksWithUnplacedPots() {
        Item[] drops = pot.getDrops(Item.AIR_ITEM);
        assertEquals(1, drops.length);
        assertTrue(Block.get(Block.DECORATED_POT).toItem().equalsExact(drops[0]));
        assertFalse(drops[0].hasCompoundTag());
    }

    @ParameterizedTest
    @ValueSource(strings = {"air", "stick", "bow", "brush", "shears", "fishing_rod"})
    void nonBreakingItemsPreserveOnlyTheFourDecorations(String name) {
        decorate();
        tile.setItem(Item.get(Item.DIAMOND));
        Item[] drops = pot.getDrops(Item.fromString("minecraft:" + name));
        assertEquals(1, drops.length);
        assertEquals(Block.DECORATED_POT, drops[0].getBlockId());
        CompoundTag data = drops[0].getNamedTag();
        assertEquals(1, data.getTags().size());
        assertEquals(SIDES, data.getList("sherds", StringTag.class).parseValue());
    }

    @ParameterizedTest
    @ValueSource(strings = {"wooden_pickaxe", "stone_axe", "iron_shovel", "diamond_hoe", "golden_sword", "trident", "mace"})
    void shatteringReturnsOneIngredientPerFace(String name) {
        decorate();
        Item tool = Item.fromString("minecraft:" + name);
        assertFalse(tool.isNull());
        assertEquals(SIDES, Arrays.stream(pot.getDrops(tool)).map(Item::getNamespaceId).toList());
    }

    @Test
    void silkTouchReturnsIntactPotAndContentsDropExactlyOnce() {
        decorate();
        Item tool = Item.get(Item.DIAMOND_PICKAXE);
        tool.addEnchantment(Enchantment.getEnchantment(Enchantment.ID_SILK_TOUCH));
        Item contents = Item.get(Item.DIAMOND, 0, 12).setCustomName("stored");
        tile.setItem(contents);
        Item[] drops = pot.getDrops(tool);
        assertEquals(1, drops.length);
        assertEquals(Block.DECORATED_POT, drops[0].getBlockId());
        assertTrue(pot.toItem().equalsExact(pot.getDrops(player, tool)[0]));
        assertFalse(drops[0].getNamedTag().contains("item"));
        tile.onBreak();
        tile.onBreak();
        verify(level).dropItem(any(), argThat(contents::equalsExact));
        assertTrue(tile.getItem().isNull());
    }

    @Test
    void olderPotsKeepTheirNamesAndCannotDropArbitraryItemsFromInvalidSides() {
        CompoundTag saved = tile.namedTag.copy();
        saved.putCompound("display", new CompoundTag().putString("Name", "legacy"));
        saved.putInt("animation", 2);
        ListTag<StringTag> sides = new ListTag<>("sherds");
        sides.add(new StringTag("", SIDES.get(0)));
        sides.add(new StringTag("", "minecraft:diamond"));
        saved.putList(sides);
        tile.close();
        tile = new BlockEntityDecoratedPot(chunk, saved);
        assertEquals("legacy", pot.toItem().getCustomName());
        assertFalse(tile.namedTag.contains("display"));
        assertEquals(0, tile.getAnimation());
        assertEquals(List.of(SIDES.get(0), "minecraft:brick", "minecraft:brick", "minecraft:brick"),
                Arrays.stream(pot.getDrops(Item.get(Item.IRON_AXE))).map(Item::getNamespaceId).toList());
    }

    @Test
    void unsupportedClientsAndSpectatorsCannotInsertItems() {
        Item item = Item.get(Item.DIAMOND);
        player.protocol = ProtocolInfo.v1_20_40;
        assertFalse(pot.onActivate(item, player));
        player.protocol = ProtocolInfo.CURRENT_PROTOCOL;
        when(player.isSpectator()).thenReturn(true);
        assertFalse(pot.onActivate(item, player));
        assertTrue(tile.getItem().isNull());
        assertEquals(1, item.getCount());
        verifyNoInteractions(vibrations);
    }

    @ParameterizedTest
    @EnumSource(value = Item.ItemLockMode.class, names = {"LOCK_IN_SLOT", "LOCK_IN_INVENTORY"})
    void lockedItemsStayInHand(Item.ItemLockMode mode) {
        Item item = Item.get(Item.DIAMOND);
        item.setItemLockMode(mode);
        assertTrue(pot.onActivate(item, player));
        assertTrue(tile.getItem().isNull());
        assertEquals(1, item.getCount());
        verify(level).addLevelSoundEvent(pot, LevelSoundEventPacket.SOUND_DECORATED_POT_INSERT_FAILED);
    }

    @Test
    void insertionPersistsInTheBedrockItemTagAndNotifiesComparators() {
        Item hand = Item.get(Item.DIAMOND, 0, 3).setCustomName("stored");
        chunk.setChanged(false);
        assertTrue(pot.onActivate(hand, player));
        assertEquals(2, hand.getCount());
        assertTrue(chunk.hasChanged());
        assertTrue(pot.hasComparatorInputOverride());
        assertEquals(1, pot.getComparatorInputOverride());
        verify(level).updateComparatorOutputLevel(tile);
        verify(vibrations).callVibrationEvent(argThat(event -> event.initiator() == player
                && event.type() == VibrationType.BLOCK_CHANGE && event.type().frequency == 11
                && event.source().equals(pot.add(0.5))));
        tile.saveNBT();
        CompoundTag saved = tile.namedTag.copy();
        assertFalse(saved.contains("Items"));
        assertTrue(hand.decrement(1).equalsExact(NBTIO.getItemHelper(saved.getCompound("item"))));
        tile.close();
        BlockEntityDecoratedPot loaded = new BlockEntityDecoratedPot(chunk, saved);
        assertTrue(hand.decrement(1).equalsExact(loaded.getItem()));
        assertEquals(0, loaded.getAnimation());
    }

    @Test
    void successAndFailureSendDifferentWobblesWithoutReplayingOnChunkLoad() throws IOException {
        player.spawned = true;
        when(level.getChunkPlayers(0, 0)).thenReturn(Map.of(1, player));
        assertTrue(pot.onActivate(Item.get(Item.DIAMOND), player));
        assertTrue(pot.onActivate(Item.get(Item.EMERALD), player));
        var packets = ArgumentCaptor.forClass(BlockEntityDataPacket.class);
        verify(player, times(2)).dataPacket(packets.capture());
        var success = NBTIO.read(packets.getAllValues().get(0).namedTag, ByteOrder.LITTLE_ENDIAN, true);
        var failure = NBTIO.read(packets.getAllValues().get(1).namedTag, ByteOrder.LITTLE_ENDIAN, true);
        assertEquals(2, success.getByte("animation"));
        assertEquals(1, failure.getByte("animation"));
        assertEquals(success.getCompound("item"), failure.getCompound("item"));
        assertEquals(0, tile.getSpawnCompound().getByte("animation"));
        tile.saveNBT();
        assertFalse(tile.namedTag.contains("animation"));
    }

    @Test
    void failureWobblesAndVibratesWithoutChangingContentsOrInventory() {
        Item stored = Item.get(Item.DIAMOND).setCustomName("reserved");
        tile.setItem(stored);
        chunk.setChanged(false);
        Item different = Item.get(Item.DIAMOND);
        assertTrue(pot.onActivate(different, player));
        assertEquals(1, different.getCount());
        assertTrue(pot.onActivate(Item.AIR_ITEM, player));
        assertTrue(stored.equalsExact(tile.getItem()));
        assertFalse(chunk.hasChanged());
        verify(level, times(2)).addLevelSoundEvent(pot, LevelSoundEventPacket.SOUND_DECORATED_POT_INSERT_FAILED);
        verify(vibrations, times(2)).callVibrationEvent(argThat(event -> event.type().frequency == 11));
        verify(level, never()).addParticle(any());
    }

    @Test
    void oneNonStackableFillsThePotWithoutConsumingCreativeItems() {
        when(player.isCreative()).thenReturn(true);
        Item tool = Item.get(Item.DIAMOND_PICKAXE, 17);
        assertTrue(pot.onActivate(tool, player));
        assertEquals(1, tool.getCount());
        assertTrue(tile.getItem().equalsExact(tool));
        assertEquals(15, pot.getComparatorInputOverride());
        verify(level).addLevelSoundEvent(pot, LevelSoundEventPacket.SOUND_DECORATED_POT_INSERT, 1200);
        assertTrue(pot.onActivate(tool, player));
        verify(level).addLevelSoundEvent(pot, LevelSoundEventPacket.SOUND_DECORATED_POT_INSERT_FAILED);
        assertEquals(1, tile.getItem().getCount());
    }

    @ParameterizedTest
    @EnumSource(value = BlockFace.class, names = {"NORTH", "EAST", "SOUTH", "WEST"})
    void craftedPotKeepsRelativeSidesAcrossPlacementAndRecovery(BlockFace facing) {
        ListTag<StringTag> sides = new ListTag<>("sherds");
        SIDES.forEach(name -> sides.add(new StringTag("", name)));
        Item crafted = pot.toItem().setNamedTag(new CompoundTag().putList(sides));
        assertTrue(new DecoratedPotRecipe().canExecute(player, crafted, SIDES.stream().map(Item::fromString).toList()));
        when(level.setBlock(any(Vector3.class), any(Block.class), eq(true), eq(true))).thenReturn(true);
        for (BlockFace direction : List.of(facing, facing.getOpposite())) {
            when(player.getDirection()).thenReturn(direction);
            tile.close();
            assertTrue(pot.place(crafted, pot, pot, BlockFace.UP, 0, 0, 0, player));
            tile = pot.getBlockEntity();
            assertNotNull(tile);
            assertEquals(direction.getOpposite(), pot.getBlockFace());
            assertEquals(6, tile.getFloorZ());
            assertEquals(SIDES, tile.getSpawnCompound().getList("sherds").parseValue());
            Item recovered = pot.getDrops(Item.AIR_ITEM)[0];
            assertTrue(crafted.equalsExact(recovered));
            crafted = recovered;
        }
    }

    @Test
    void placingAnItemCannotPopulateTheSlotOrReplayAnAnimation() {
        tile.close();
        Item potItem = pot.toItem().setCustomName("museum");
        potItem.setNamedTag(potItem.getNamedTag().putByte("animation", 2)
                .putCompound("item", NBTIO.putItemHelper(Item.get(Item.DIAMOND))));
        when(level.setBlock(any(Vector3.class), any(Block.class), eq(true), eq(true))).thenReturn(true);
        assertTrue(pot.place(potItem, pot, pot, BlockFace.UP, 0, 0, 0, null));
        assertTrue(pot.getBlockEntity().getItem().isNull());
        assertEquals(0, pot.getBlockEntity().getAnimation());
        assertEquals("museum", pot.toItem().getCustomName());
        assertEquals(0, pot.getComparatorInputOverride());
    }

    @Test
    void removingThePlacedNameSurvivesRecoveryAndReloadWithoutLosingLore() {
        Item named = pot.toItem().setCustomName("museum").setLore("catalog 17");
        tile.close();
        when(level.setBlock(any(Vector3.class), any(Block.class), eq(true), eq(true))).thenReturn(true);
        assertTrue(pot.place(named, pot, pot, BlockFace.UP, 0, 0, 0, null));
        tile = pot.getBlockEntity();
        assertEquals("museum", tile.namedTag.getString("CustomName"));
        tile.namedTag.remove("CustomName");
        assertFalse(pot.toItem().hasCustomName());
        assertEquals("museum", named.getCustomName());
        tile.saveNBT();
        CompoundTag saved = tile.namedTag.copy();
        tile.close();
        tile = new BlockEntityDecoratedPot(chunk, saved);
        assertFalse(tile.namedTag.contains("CustomName"));
        assertFalse(pot.toItem().hasCustomName());
        assertArrayEquals(named.getLore(), pot.toItem().getLore());
    }

    @Test
    void intactPotCarriesPluginTagsAcrossRecoveryAndPlacement() {
        decorate();
        tile.setItem(Item.get(Item.DIAMOND));
        tile.namedTag.putString("museum:catalog", "artifact-17")
                .putCompound("pluginData", new CompoundTag().putInt("age", 45));
        tile.saveNBT();
        Item recovered = pot.getDrops(Item.AIR_ITEM)[0];
        CompoundTag tag = recovered.getNamedTag();
        assertEquals("artifact-17", tag.getString("museum:catalog"));
        assertEquals(45, tag.getCompound("pluginData").getInt("age"));
        for (String key : List.of("id", "x", "y", "z", "item", "animation", "isMovable")) {
            assertFalse(tag.contains(key), key);
        }
        tile.namedTag.getCompound("pluginData").putInt("age", 46);
        tile.close();
        when(level.setBlock(any(Vector3.class), any(Block.class), eq(true), eq(true))).thenReturn(true);
        assertTrue(pot.place(recovered, pot, pot, BlockFace.UP, 0, 0, 0, null));
        var placed = pot.getBlockEntity();
        tag.getCompound("pluginData").putInt("age", 47);
        assertEquals("artifact-17", placed.namedTag.getString("museum:catalog"));
        assertEquals(45, placed.namedTag.getCompound("pluginData").getInt("age"));
        assertTrue(placed.getItem().isNull());
    }

    @Test
    void legacyPotItemIsLiveButIndexedInventoryReadsRemainCopies() {
        tile.setItem(Item.get(Item.DIAMOND, 0, 3));
        tile.getItem().setCount(2);
        assertEquals(2, tile.getInventory().getItem(0).getCount());
        tile.getItem(0).setCount(1);
        assertEquals(2, tile.getItem().getCount());
        tile.saveNBT();
        assertEquals(2, NBTIO.getItemHelper(tile.namedTag.getCompound("item")).getCount());
    }

    @Test
    void onlyTheLegacySetterKeepsTheSuppliedStackByReference() {
        Item supplied = Item.get(Item.DIAMOND, 0, 3);
        tile.setItem(supplied);
        assertSame(supplied, tile.getItem());
        supplied.setCount(2);
        assertEquals(2, tile.getItem(0).getCount());
        verify(level).updateComparatorOutputLevel(tile);

        tile.setItem(0, supplied);
        supplied.setCount(1);
        assertEquals(2, tile.getItem().getCount());
        assertNotSame(supplied, tile.getItem());
    }

    @Test
    void zeroingTheLegacyStackEmptiesThePotForComparatorsAndHoppers() {
        tile.setItem(Item.get(Item.DIAMOND, 0, 3));
        tile.getItem().setCount(0);
        Item emerald = Item.get(Item.EMERALD);
        BlockEntityHopper top = hopperAt(65);
        top.getInventory().setItem(0, emerald);
        assertTrue(tile.getInventory().isEmpty());
        assertEquals(0, tile.getInventory().firstEmpty(emerald));
        assertEquals(Item.AIR, tile.getItem(0).getId());
        assertEquals(0, pot.getComparatorInputOverride());
        assertEquals(emerald.getMaxStackSize(), tile.getInventory().getFreeSpace(emerald));
        assertTrue(top.pushItems());
        assertTrue(top.getInventory().isEmpty());
        assertTrue(emerald.equalsExact(tile.getItem()));
        assertEquals(1, pot.getComparatorInputOverride());
    }

    @Test
    void editingTheLiveStackDoesNotRewriteExistingPotSnapshots() {
        tile.setItem(Item.get(Item.DIAMOND).setCustomName("original"));
        tile.saveNBT();
        CompoundTag spawn = tile.getSpawnCompound();
        tile.getItem().setCustomName("updated");
        assertEquals("original", NBTIO.getItemHelper(tile.namedTag.getCompound("item")).getCustomName());
        assertEquals("original", NBTIO.getItemHelper(spawn.getCompound("item")).getCustomName());
        assertEquals("updated", tile.getItem(0).getCustomName());
    }

    @ParameterizedTest
    @CsvSource({"diamond,1,1", "diamond,32,8", "diamond,63,14", "diamond,64,15", "snowball,8,8", "snowball,16,15"})
    void comparatorScalesToTheActualStackSize(String name, int count, int strength) {
        Item item = Item.fromString("minecraft:" + name);
        item.setCount(count);
        tile.getInventory().setItem(0, item);
        assertEquals(strength, pot.getComparatorInputOverride());
        assertEquals(strength == 15, tile.getInventory().isFull());
        tile.getInventory().clear(0);
        assertEquals(0, pot.getComparatorInputOverride());
        verify(level, times(2)).updateComparatorOutputLevel(tile);
        verifyNoInteractions(vibrations);
    }

    @Test
    void potHasASingleSlotWithoutAnOpenableWindow() {
        assertEquals(1, tile.getSize());
        assertEquals(ContainerType.DECORATED_POT.getId(), tile.getInventory().getType().getNetworkType());
        assertFalse(tile.getInventory().open(player));
        Item stack = Item.get(Item.SNOWBALL, 0, 20);
        Item[] overflow = tile.getInventory().addItem(stack);
        assertEquals(1, overflow.length);
        assertEquals(4, overflow[0].getCount());
        assertEquals(16, tile.getItem(0).getCount());
        assertFalse(tile.getInventory().canAddItem(Item.get(Item.SNOWBALL)));
        assertFalse(tile.getInventory().setItem(1, Item.get(Item.DIAMOND)));
        tile.setItem(0, Item.AIR_ITEM);
        assertTrue(tile.getItem().isNull());
        verifyNoInteractions(vibrations);
    }

    private BlockEntityHopper hopperAt(int y) {
        return new BlockEntityHopper(chunk, BlockEntity.getDefaultCompound(new Vector3(4, y, 6), BlockEntity.HOPPER));
    }

    @Test
    void hoppersMoveOneAtATimeAndWakeUpWhenThePotChanges() {
        BlockEntityHopper top = hopperAt(65);
        BlockEntityHopper bottom = hopperAt(63);
        when(level.getBlockIdAt(chunk, 4, 63, 6)).thenReturn(Block.HOPPER_BLOCK);
        when(level.getBlockEntityIfLoaded(chunk, new Vector3(4, 63, 6))).thenReturn(bottom);
        Item stack = Item.get(Item.DIAMOND, 0, 3).setCustomName("blue");
        top.getInventory().setItem(0, stack);
        clearInvocations(level);
        assertTrue(top.pushItems());
        verify(level).scheduleBlockEntityUpdate(bottom);
        assertTrue(stack.decrement(2).equalsExact(tile.getItem()));
        assertTrue(stack.decrement(1).equalsExact(top.getInventory().getItem(0)));
        assertTrue(bottom.pullItems());
        assertTrue(tile.getItem().isNull());
        assertTrue(stack.decrement(2).equalsExact(bottom.getInventory().getItem(0)));
        verifyNoInteractions(vibrations);
    }

    @Test
    void hopperMinecartsCanInsertAndExtract() {
        level.isBeingConverted = true;
        EntityMinecartHopper top = new EntityMinecartHopper(chunk, Entity.getDefaultNBT(new Vector3(4.5, 65.5, 6.5)));
        EntityMinecartHopper bottom = new EntityMinecartHopper(chunk, Entity.getDefaultNBT(new Vector3(4.5, 63.5, 6.5)));
        top.getInventory().setItem(0, Item.get(Item.DIAMOND, 0, 2));
        assertTrue(top.pushItems());
        assertEquals(1, top.getInventory().getItem(0).getCount());
        assertTrue(Item.get(Item.DIAMOND).equalsExact(tile.getItem()));
        assertTrue(bottom.pullItems());
        assertTrue(tile.getItem().isNull());
        assertTrue(Item.get(Item.DIAMOND).equalsExact(bottom.getInventory().getItem(0)));
    }

    @Test
    void cancelledHopperTransfersDoNotChangeEitherInventory() {
        BlockEntityHopper top = hopperAt(65);
        BlockEntityHopper bottom = hopperAt(63);
        top.getInventory().setItem(0, Item.get(Item.DIAMOND));
        tile.setItem(Item.get(Item.DIAMOND));
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            call.<InventoryMoveItemEvent>getArgument(0).setCancelled();
            return null;
        }).when(plugins).callEvent(any(InventoryMoveItemEvent.class));
        assertFalse(top.pushItems());
        assertFalse(bottom.pullItems());
        assertEquals(1, top.getInventory().getItem(0).getCount());
        assertEquals(1, tile.getItem().getCount());
        assertTrue(bottom.getInventory().isEmpty());
    }

    @Test
    void dropperOnlyDebitsWhenThePotReceivesAnItem() {
        BlockDropper dropper = (BlockDropper) Block.get(Block.DROPPER, BlockFace.EAST.getIndex(), level, 3, 64, 6);
        BlockEntityDropper source = new BlockEntityDropper(chunk, BlockEntity.getDefaultCompound(dropper, BlockEntity.DROPPER));
        when(level.getBlockEntityIfLoaded(pot)).thenReturn(tile);
        source.getInventory().setItem(0, Item.get(Item.DIAMOND, 0, 2));
        dropper.dispense();
        assertTrue(Item.get(Item.DIAMOND).equalsExact(tile.getItem()));
        assertEquals(1, source.getInventory().getItem(0).getCount());
        tile.setItem(Item.get(Item.DIAMOND, 0, 64));
        dropper.dispense();
        assertEquals(64, tile.getItem().getCount());
        assertEquals(1, source.getInventory().getItem(0).getCount());
        tile.setItem(Item.get(Item.DIAMOND).setCustomName("different"));
        dropper.dispense();
        assertEquals(1, source.getInventory().getItem(0).getCount());
        assertEquals("different", tile.getItem().getCustomName());
        tile.setItem(Item.AIR_ITEM);
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            call.<InventoryMoveItemEvent>getArgument(0).setCancelled();
            return null;
        }).when(plugins).callEvent(any(InventoryMoveItemEvent.class));
        dropper.dispense();
        assertTrue(tile.getItem().isNull());
        assertEquals(1, source.getInventory().getItem(0).getCount());
        verify(level, never()).dropItem(any(), any(), any(Vector3.class));
    }

    @Test
    void noTileDropsAlsoSuppressesStoredItems() {
        tile.setItem(Item.get(Item.DIAMOND));
        level.getGameRules().setGameRule(GameRule.DO_TILE_DROPS, false);
        tile.onBreak();
        verify(level, never()).dropItem(any(), any());
        assertTrue(tile.getItem().isNull());
    }
}
