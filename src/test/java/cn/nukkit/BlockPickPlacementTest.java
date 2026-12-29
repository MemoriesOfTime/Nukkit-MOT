package cn.nukkit;

import cn.nukkit.block.*;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityBeacon;
import cn.nukkit.blockentity.BlockEntityChiseledBookshelf;
import cn.nukkit.blockentity.BlockEntityCommandBlock;
import cn.nukkit.blockentity.BlockEntityJukebox;
import cn.nukkit.blockentity.BlockEntityMusic;
import cn.nukkit.blockentity.BlockEntityShelf;
import cn.nukkit.blockentity.BlockEntityStructureBlock;
import cn.nukkit.item.Item;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.potion.Effect;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BlockPickPlacementTest {

    private Level level;
    private Player player;
    private Block block;
    private BlockEntity tile;

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @BeforeEach
    void setup() {
        level = mock(Level.class);
        BaseFullChunk chunk = mock(BaseFullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        when(chunk.getProvider()).thenReturn(provider);
        when(provider.getLevel()).thenReturn(level);
        when(level.getServer()).thenReturn(MockServer.get());
        when(level.getChunk(0, 0)).thenReturn(chunk);
        when(chunk.getBlockData(9, 65, 10)).thenAnswer(call -> block.getDamage());
        when(level.getBlock(any(Vector3.class))).thenAnswer(call -> block);
        when(level.getBlockEntity(any(Vector3.class))).thenAnswer(call -> tile);
        when(level.getBlockEntityIfLoaded(any(Vector3.class))).thenAnswer(call -> tile);
        when(level.setBlock(any(Vector3.class), any(Block.class), eq(true), anyBoolean())).thenAnswer(call -> {
            block = call.getArgument(1);
            return true;
        });
        doAnswer(call -> {
            tile = call.getArgument(0);
            return null;
        }).when(level).addBlockEntity(any());
        player = mock(Player.class);
        when(player.isCreative()).thenReturn(true);
        when(player.isOp()).thenReturn(true);
        when(player.getHorizontalFacing()).thenReturn(BlockFace.SOUTH);
    }

    @ParameterizedTest
    @ValueSource(ints = {Block.COMMAND_BLOCK, Block.REPEATING_COMMAND_BLOCK, Block.CHAIN_COMMAND_BLOCK})
    void commandSettingsSurviveWithNewPositionAndFacing(int id) {
        BlockCommandBlock source = (BlockCommandBlock) Block.get(id);
        source.setBlockFace(BlockFace.EAST);
        source.setConditionalBit(true);
        Item item = pick(source, true, new CompoundTag()
                .putString("Command", "time query")
                .putBoolean("conditionalMode", true)
                .putBoolean("powered", true)
                .putString("CustomName", "Clock")
                .putInt("TickDelay", 3)
                .putString("LastOutput", "commands.time.query.gametime")
                .putList(new ListTag<StringTag>("LastOutputParams").add(new StringTag("", "6000"))));
        assertEquals(0, item.getDamage());

        assertTrue(place(item));

        BlockCommandBlock placed = assertInstanceOf(BlockCommandBlock.class, block);
        assertEquals(id, placed.getId());
        assertEquals(BlockFace.NORTH, placed.getBlockFace());
        assertTrue(placed.isConditionalBit());
        BlockEntityCommandBlock command = assertInstanceOf(BlockEntityCommandBlock.class, tile);
        assertTrue(command.isConditional());
        assertFalse(command.isPowered());
        assertEquals("time query", command.getCommand());
        assertEquals("Clock", command.getName());
        assertEquals(3, command.getTickDelay());
        CompoundTag editor = command.getSpawnCompound();
        assertEquals(9, editor.getInt("x"));
        assertEquals(65, editor.getInt("y"));
        assertEquals(10, editor.getInt("z"));
        assertEquals("commands.time.query.gametime", editor.getString("LastOutput"));
        assertEquals("6000", editor.getList("LastOutputParams", StringTag.class).get(0).data);
        assertTrue(item.getCustomBlockData().getBoolean("powered"));
        assertFalse(item.getCustomBlockData().contains("x"));
    }

    @Test
    void pickingAgainAfterClearingTheNameDoesNotRestoreIt() {
        Item named = pick(new BlockCommandBlock(), true, new CompoundTag().putString("CustomName", "Clock"));
        assertTrue(place(named));
        BlockEntityCommandBlock command = assertInstanceOf(BlockEntityCommandBlock.class, tile);
        command.setName("");

        Item cleared = Player.getBlockPickItem(block, true);
        assertTrue(place(cleared));

        BlockEntityCommandBlock copy = assertInstanceOf(BlockEntityCommandBlock.class, tile);
        assertFalse(copy.getSpawnCompound().contains("CustomName"));
        assertEquals("Clock", named.getCustomBlockData().getString("CustomName"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void editingTheCommandOrDisablingTrackingClearsStaleOutput(boolean changeCommand) {
        Item before = pick(new BlockCommandBlock(), true, new CompoundTag()
                .putString("Command", "say original")
                .putString("LastOutput", "before")
                .putList(new ListTag<StringTag>("LastOutputParams").add(new StringTag("", "one"))));
        BlockEntityCommandBlock source = assertInstanceOf(BlockEntityCommandBlock.class, tile);
        source.setCommand("say original");
        source.setConditional(true);
        assertEquals("before", source.getSpawnCompound().getString("LastOutput"));

        if (changeCommand) {
            source.setCommand("say changed");
        } else {
            source.setTrackOutput(false);
        }

        CompoundTag after = Player.getBlockPickItem(block, true).getCustomBlockData();
        assertEquals("", after.getString("LastOutput"));
        assertTrue(after.getList("LastOutputParams").isEmpty());
        assertEquals("before", before.getCustomBlockData().getString("LastOutput"));
        assertEquals(1, before.getCustomBlockData().getList("LastOutputParams").size());
    }

    @ParameterizedTest
    @ValueSource(ints = {Block.COMMAND_BLOCK, Block.REPEATING_COMMAND_BLOCK, Block.CHAIN_COMMAND_BLOCK})
    void plainPickUsesDefaultsForEachCommandBlockType(int id) {
        Item item = pick(Block.get(id), false, new CompoundTag()
                .putString("Command", "say ignored")
                .putBoolean("conditionalMode", true)
                .putBoolean("TrackOutput", false));
        assertNull(item.getCustomBlockData());

        assertTrue(place(item));

        BlockEntityCommandBlock command = assertInstanceOf(BlockEntityCommandBlock.class, tile);
        assertEquals("", command.getCommand());
        assertFalse(command.isConditional());
        assertTrue(command.isTrackingOutput());
        assertEquals(id == Block.CHAIN_COMMAND_BLOCK, command.isAuto());
        assertEquals(id == Block.REPEATING_COMMAND_BLOCK, command.getSpawnCompound().getBoolean("ExecuteOnFirstTick"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void copiedImpulseRunsWhenAlwaysActiveOrPlacedOnPower(boolean auto) {
        when(MockServer.get().dispatchCommandAndWait(any(), anyString(), anyLong())).thenCallRealMethod();
        when(level.isBlockPowered(any())).thenReturn(!auto);
        when(level.getGameRules()).thenReturn(GameRules.getDefault());
        when(level.getCurrentTick()).thenReturn(100L);
        Item item = pick(new BlockCommandBlock(), true, new CompoundTag()
                .putString("Command", "say copied")
                .putBoolean("auto", auto)
                .putBoolean("TrackOutput", false));

        assertTrue(place(item));

        BlockEntityCommandBlock command = assertInstanceOf(BlockEntityCommandBlock.class, tile);
        assertFalse(command.isTrackingOutput());
        verify(MockServer.get()).dispatchCommand(command, "say copied");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void nonOperatorCannotPlaceCommandBlocks(boolean addUserData) {
        Item item = pick(new BlockCommandBlock(), addUserData, new CompoundTag().putString("Command", "say copied"));
        when(player.isOp()).thenReturn(false);

        assertFalse(place(item));
        assertNull(tile);
    }

    @Test
    void structureEditorAndBlockStateUseTheCopiedMode() {
        Item item = pick(new BlockStructureBlock(BlockStructureBlock.TYPE_LOAD), true, new CompoundTag()
                .putInt("data", BlockStructureBlock.TYPE_LOAD)
                .putString("structureName", "test:room")
                .putInt("xStructureSize", 8)
                .putInt("yStructureOffset", -3)
                .putByte("rotation", 2)
                .putBoolean("showBoundingBox", false)
                .putFloat("integrity", 75f)
                .putLong("seed", 123L));
        assertEquals(0, item.getDamage());

        assertTrue(place(item));

        assertEquals(BlockStructureBlock.TYPE_LOAD, ((BlockStructureBlock) block).getStructureBlockType());
        BlockEntityStructureBlock structure = assertInstanceOf(BlockEntityStructureBlock.class, tile);
        assertEquals(BlockStructureBlock.TYPE_LOAD, structure.getStructureType());
        assertEquals("test:room", structure.getStructureName());
        CompoundTag editor = structure.getSpawnCompound();
        assertEquals(8, editor.getInt("xStructureSize"));
        assertEquals(-3, editor.getInt("yStructureOffset"));
        assertEquals(2, editor.getByte("rotation"));
        assertFalse(editor.getBoolean("showBoundingBox"));
        assertEquals(75f, editor.getFloat("integrity"));
        assertEquals(123L, editor.getLong("seed"));
    }

    @Test
    void plainPickOfLoadBlockStartsWithDefaultSaveSettings() {
        BlockStructureBlock source = new BlockStructureBlock(BlockStructureBlock.TYPE_LOAD);
        Item item = pick(source, false, new CompoundTag().putString("structureName", "test:room"));
        assertNull(item.getCustomBlockData());
        assertEquals(0, item.getDamage());

        assertTrue(place(item));

        assertEquals(BlockStructureBlock.TYPE_SAVE, ((BlockStructureBlock) block).getStructureBlockType());
        BlockEntityStructureBlock structure = assertInstanceOf(BlockEntityStructureBlock.class, tile);
        assertEquals(BlockStructureBlock.TYPE_SAVE, structure.getStructureType());
        assertEquals("", structure.getStructureName());
        assertEquals(BlockEntityStructureBlock.SAVE_TO_MEMORY, structure.getSpawnCompound().getInt("redstoneSaveMode"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void pickingInvertedDetectorKeepsNightModeWithoutChangingDrops(boolean addUserData) {
        BlockDaylightDetectorInverted detector = new BlockDaylightDetectorInverted(12);
        detector.position(new Position(1, 64, 1, level));

        Item item = Player.getBlockPickItem(detector, addUserData);

        assertTrue(place(item));
        assertEquals(Block.DAYLIGHT_DETECTOR_INVERTED, block.getId());
        assertEquals(0, block.getDamage());
        assertEquals(Block.DAYLIGHT_DETECTOR, detector.getDrops(Item.AIR_ITEM)[0].getId());
    }

    @Test
    void repeaterDelayAndComparatorModeResetEvenWithData() {
        Block repeater = Block.get(Block.UNPOWERED_REPEATER, 0b1101, level, 1, 64, 1);
        Block comparator = Block.get(Block.UNPOWERED_COMPARATOR, 0b0101, level, 2, 64, 1);

        assertEquals(0, Player.getBlockPickItem(repeater, true).getBlock().getDamage());
        assertEquals(0, Player.getBlockPickItem(comparator, true).getBlock().getDamage());
    }

    @ParameterizedTest
    @ValueSource(ints = {Block.OAK_SHELF, Block.SPRUCE_SHELF, Block.BIRCH_SHELF, Block.JUNGLE_SHELF,
            Block.ACACIA_SHELF, Block.DARK_OAK_SHELF, Block.MANGROVE_SHELF, Block.CHERRY_SHELF,
            Block.PALE_OAK_SHELF, Block.BAMBOO_SHELF, Block.CRIMSON_SHELF, Block.WARPED_SHELF, Block.POPLAR_SHELF})
    void shelfKeepsItemsInTheirSlotsWithNewFacingAndPower(int id) {
        BlockShelf source = (BlockShelf) Block.get(id);
        source.setBlockFace(BlockFace.EAST);
        source.setPowered(true);
        Item item = pick(source, true, new CompoundTag().putList(new ListTag<CompoundTag>("Items")
                .add(NBTIO.putItemHelper(Item.get(Item.DIAMOND), 0))
                .add(NBTIO.putItemHelper(Item.get(Item.GOLD_INGOT, 0, 3), 2))));

        assertTrue(place(item));

        BlockEntityShelf shelf = assertInstanceOf(BlockEntityShelf.class, tile);
        assertEquals(Item.DIAMOND, shelf.getItem(0).getId());
        assertTrue(shelf.getItem(1).isNull());
        assertEquals(Item.GOLD_INGOT, shelf.getItem(2).getId());
        assertEquals(3, shelf.getItem(2).getCount());
        assertEquals(id, block.getId());
        assertEquals(BlockFace.NORTH, ((BlockShelf) block).getBlockFace());
        assertFalse(((BlockShelf) block).isPowered());
    }

    @Test
    void chiseledBookshelfShowsCopiedSlotsAndKeepsLastInteraction() {
        Item item = pick(new BlockBookshelfChiseled(), true, new CompoundTag()
                .putInt("LastInteractedSlot", 5)
                .putList(new ListTag<CompoundTag>("Items")
                        .add(NBTIO.putItemHelper(Item.get(Item.BOOK), 0))
                        .add(NBTIO.putItemHelper(Item.get(Item.ENCHANTED_BOOK), 5))));

        assertTrue(place(item));

        BlockEntityChiseledBookshelf books = assertInstanceOf(BlockEntityChiseledBookshelf.class, tile);
        assertEquals(Item.BOOK, books.getBook(0).getId());
        assertEquals(Item.ENCHANTED_BOOK, books.getBook(5).getId());
        assertEquals(6, books.getComparatorOutput());
        BlockBookshelfChiseled placed = assertInstanceOf(BlockBookshelfChiseled.class, block);
        assertEquals(BlockFace.NORTH, placed.getBlockFace());
        assertEquals(0b100001, placed.getBooksStoredBit());
    }

    @Test
    void noteBlockKeepsPitchWithoutAnOldRedstoneSignal() {
        Item item = pick(new BlockNoteblock(), true, new CompoundTag().putByte("note", 13).putBoolean("powered", true));

        assertTrue(place(item));

        BlockEntityMusic music = assertInstanceOf(BlockEntityMusic.class, tile);
        assertEquals(13, music.getPitch());
        assertFalse(music.isPowered());
    }

    @Test
    void jukeboxKeepsTheDiscAndItsComparatorSignal() {
        Item item = pick(new BlockJukebox(), true, new CompoundTag()
                .putCompound("RecordItem", NBTIO.putItemHelper(Item.get(Item.RECORD_CAT))));

        assertTrue(place(item));

        BlockEntityJukebox jukebox = assertInstanceOf(BlockEntityJukebox.class, tile);
        assertEquals(Item.RECORD_CAT, jukebox.getRecordItem().getId());
        assertEquals(2, block.getComparatorInputOverride());
        assertEquals(Item.RECORD_CAT, NBTIO.getItemHelper(jukebox.getSpawnCompound().getCompound("RecordItem")).getId());
    }

    @Test
    void beaconKeepsSelectedEffectsButNotPyramidPower() {
        Item item = pick(new BlockBeacon(), true, new CompoundTag()
                .putInt("Primary", Effect.SPEED)
                .putInt("Secondary", Effect.REGENERATION)
                .putInt("Level", 4)
                .putInt("Levels", 4));

        assertTrue(place(item));

        BlockEntityBeacon beacon = assertInstanceOf(BlockEntityBeacon.class, tile);
        assertEquals(Effect.SPEED, beacon.getPrimaryPower());
        assertEquals(Effect.REGENERATION, beacon.getSecondaryPower());
        assertEquals(0, beacon.getPowerLevel());
        CompoundTag editor = beacon.getSpawnCompound();
        assertEquals(Effect.SPEED, editor.getInt("primary"));
        assertEquals(Effect.REGENERATION, editor.getInt("secondary"));
        assertEquals(0, editor.getInt("Levels"));
    }

    private Item pick(Block source, boolean addUserData, CompoundTag data) {
        block = source;
        block.position(new Position(1, 64, 1, level));
        BlockEntityHolder<?> holder = (BlockEntityHolder<?>) block;
        BlockEntity.registerBlockEntity(holder.getBlockEntityType(), holder.getBlockEntityClass());
        holder.createBlockEntity(data);
        return Player.getBlockPickItem(block, addUserData);
    }

    private boolean place(Item item) {
        Block air = Block.get(Block.AIR, 0, level, 9, 65, 10);
        Block hand = item.getBlock();
        hand.position(air);
        tile = null;
        return hand.place(item, air, Block.get(Block.STONE), BlockFace.UP, 0.5, 1, 0.5, player);
    }
}
