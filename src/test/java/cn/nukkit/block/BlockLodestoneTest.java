package cn.nukkit.block;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityLodestone;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemCompass;
import cn.nukkit.item.ItemLodestoneCompass;
import cn.nukkit.level.Level;
import cn.nukkit.level.Sound;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.positiontracking.PositionTrackingService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BlockLodestoneTest {

    @BeforeAll
    static void init() {
        MockServer.init();
        BlockEntity.registerBlockEntity(BlockEntity.LODESTONE, BlockEntityLodestone.class);
    }

    private static Level mockLevel(Server server) {
        Level level = mock(Level.class);
        lenient().when(level.getServer()).thenReturn(server);
        lenient().when(level.getFolderName()).thenReturn("world");
        lenient().when(level.getDimension()).thenReturn(0);
        lenient().when(level.getBlock(any(Vector3.class))).thenReturn(Block.get(BlockID.LODESTONE));
        lenient().when(level.getBlockEntity(any(Vector3.class))).thenReturn(null);
        return level;
    }

    private static BaseFullChunk mockChunk(Level level) {
        BaseFullChunk chunk = mock(BaseFullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        lenient().when(provider.getLevel()).thenReturn(level);
        lenient().when(chunk.getProvider()).thenReturn(provider);
        return chunk;
    }

    private static BlockLodestone positionedBlock(Level level) {
        BlockLodestone block = new BlockLodestone();
        block.x = 0;
        block.y = 64;
        block.z = 0;
        block.level = level;
        return block;
    }

    @Test
    void exposesBlockEntityType() {
        BlockLodestone block = new BlockLodestone();

        assertEquals(BlockEntity.LODESTONE, block.getBlockEntityType());
        assertEquals(BlockEntityLodestone.class, block.getBlockEntityClass());
    }

    @Test
    void linkCompassCreatesLodestoneCompassAndStartsTracking(@TempDir Path dir) {
        PositionTrackingService service = new PositionTrackingService(dir.resolve("position-tracking.json").toFile());
        Server server = mock(Server.class);
        lenient().when(server.getPositionTrackingService()).thenReturn(service);
        Level level = mockLevel(server);
        BaseFullChunk chunk = mockChunk(level);
        lenient().when(level.getChunk(anyInt(), anyInt())).thenReturn(chunk);
        BlockLodestone block = positionedBlock(level);

        Player player = mock(Player.class);
        PlayerInventory inventory = mock(PlayerInventory.class);
        lenient().when(player.getInventory()).thenReturn(inventory);
        lenient().when(inventory.setItemInHand(any())).thenReturn(true);

        ItemCompass original = new ItemCompass();
        original.setNamedTag(new CompoundTag().putString("custom", "preserved"));
        boolean linked = block.onActivate(original, player);

        assertTrue(linked);
        ArgumentCaptor<Item> captor = ArgumentCaptor.forClass(Item.class);
        verify(inventory).setItemInHand(captor.capture());
        ItemLodestoneCompass compass = assertInstanceOf(ItemLodestoneCompass.class, captor.getValue());
        assertEquals(1, compass.getTrackingHandle());
        assertEquals("preserved", compass.getNamedTag().getString("custom"));
        assertEquals(new PositionTrackingService.TrackedPosition("world", 0, 64, 0, 0),
                service.getPosition(level, 1));
        verify(level).addSound(any(Vector3.class), eq(Sound.LODESTONE_COMPASS_LINK_COMPASS_TO_LODESTONE));
    }

    @Test
    void rebindsExistingLodestoneCompass(@TempDir Path dir) {
        PositionTrackingService service = new PositionTrackingService(dir.resolve("position-tracking.json").toFile());
        Server server = mock(Server.class);
        lenient().when(server.getPositionTrackingService()).thenReturn(service);
        Level level = mockLevel(server);
        BaseFullChunk chunk = mockChunk(level);
        lenient().when(level.getChunk(anyInt(), anyInt())).thenReturn(chunk);
        BlockLodestone block = positionedBlock(level);

        Player player = mock(Player.class);
        PlayerInventory inventory = mock(PlayerInventory.class);
        lenient().when(player.getInventory()).thenReturn(inventory);
        lenient().when(inventory.setItemInHand(any())).thenReturn(true);
        ItemLodestoneCompass oldCompass = new ItemLodestoneCompass();
        oldCompass.setTrackingHandle(99);

        assertTrue(block.onActivate(oldCompass, player));

        ArgumentCaptor<Item> captor = ArgumentCaptor.forClass(Item.class);
        verify(inventory).setItemInHand(captor.capture());
        ItemLodestoneCompass compass = assertInstanceOf(ItemLodestoneCompass.class, captor.getValue());
        assertEquals(1, compass.getTrackingHandle());
        assertEquals(99, oldCompass.getTrackingHandle());
    }

    @Test
    void cancelledHandChangeDoesNotCreateCompass(@TempDir Path dir) {
        PositionTrackingService service = new PositionTrackingService(dir.resolve("position-tracking.json").toFile());
        Server server = mock(Server.class);
        lenient().when(server.getPositionTrackingService()).thenReturn(service);
        Level level = mockLevel(server);
        BaseFullChunk chunk = mockChunk(level);
        lenient().when(level.getChunk(anyInt(), anyInt())).thenReturn(chunk);
        BlockLodestone block = positionedBlock(level);

        Player player = mock(Player.class);
        PlayerInventory inventory = mock(PlayerInventory.class);
        lenient().when(player.getInventory()).thenReturn(inventory);
        lenient().when(inventory.setItemInHand(any())).thenReturn(false);
        ItemCompass original = new ItemCompass();
        original.setCount(1);

        assertFalse(block.onActivate(original, player));

        assertEquals(1, original.getCount());
        verify(inventory, never()).addItem(any(Item[].class));
        verify(level, never()).addSound(any(Vector3.class), eq(Sound.LODESTONE_COMPASS_LINK_COMPASS_TO_LODESTONE));
    }

    @Test
    void survivalStackDecrementsCountWithoutManualHandWrite(@TempDir Path dir) {
        PositionTrackingService service = new PositionTrackingService(dir.resolve("position-tracking.json").toFile());
        Server server = mock(Server.class);
        lenient().when(server.getPositionTrackingService()).thenReturn(service);
        Level level = mockLevel(server);
        BaseFullChunk chunk = mockChunk(level);
        lenient().when(level.getChunk(anyInt(), anyInt())).thenReturn(chunk);
        BlockLodestone block = positionedBlock(level);

        Player player = mock(Player.class);
        PlayerInventory inventory = mock(PlayerInventory.class);
        lenient().when(player.getInventory()).thenReturn(inventory);
        lenient().when(inventory.addItem(any(Item[].class))).thenReturn(Item.EMPTY_ARRAY);
        ItemCompass original = new ItemCompass(0, 3);

        assertTrue(block.onActivate(original, player));

        assertEquals(2, original.getCount());
        verify(inventory, never()).setItemInHand(any());
        ArgumentCaptor<Item[]> captor = ArgumentCaptor.forClass(Item[].class);
        verify(inventory).addItem(captor.capture());
        Item[] added = captor.getValue();
        assertEquals(1, added.length);
        ItemLodestoneCompass compass = assertInstanceOf(ItemLodestoneCompass.class, added[0]);
        assertEquals(1, compass.getTrackingHandle());
        assertEquals(1, compass.getCount());
    }

    @Test
    void creativeCompassIsNotConsumedAndAddsCompass(@TempDir Path dir) {
        PositionTrackingService service = new PositionTrackingService(dir.resolve("position-tracking.json").toFile());
        Server server = mock(Server.class);
        lenient().when(server.getPositionTrackingService()).thenReturn(service);
        Level level = mockLevel(server);
        BaseFullChunk chunk = mockChunk(level);
        lenient().when(level.getChunk(anyInt(), anyInt())).thenReturn(chunk);
        BlockLodestone block = positionedBlock(level);

        Player player = mock(Player.class);
        PlayerInventory inventory = mock(PlayerInventory.class);
        lenient().when(player.getInventory()).thenReturn(inventory);
        lenient().when(player.isCreative()).thenReturn(true);
        lenient().when(inventory.addItem(any(Item[].class))).thenReturn(Item.EMPTY_ARRAY);
        ItemCompass original = new ItemCompass(0, 5);

        assertTrue(block.onActivate(original, player));

        assertEquals(5, original.getCount());
        verify(inventory, never()).setItemInHand(any());
        ArgumentCaptor<Item[]> captor = ArgumentCaptor.forClass(Item[].class);
        verify(inventory).addItem(captor.capture());
        Item[] added = captor.getValue();
        assertEquals(1, added.length);
        ItemLodestoneCompass compass = assertInstanceOf(ItemLodestoneCompass.class, added[0]);
        assertEquals(1, compass.getTrackingHandle());
        assertEquals(1, compass.getCount());
    }

    @Test
    void creativeSingleCompassKeepsHandItem(@TempDir Path dir) {
        PositionTrackingService service = new PositionTrackingService(dir.resolve("position-tracking.json").toFile());
        Server server = mock(Server.class);
        lenient().when(server.getPositionTrackingService()).thenReturn(service);
        Level level = mockLevel(server);
        BaseFullChunk chunk = mockChunk(level);
        lenient().when(level.getChunk(anyInt(), anyInt())).thenReturn(chunk);
        BlockLodestone block = positionedBlock(level);

        Player player = mock(Player.class);
        PlayerInventory inventory = mock(PlayerInventory.class);
        lenient().when(player.getInventory()).thenReturn(inventory);
        lenient().when(player.isCreative()).thenReturn(true);
        lenient().when(inventory.addItem(any(Item[].class))).thenReturn(Item.EMPTY_ARRAY);
        ItemCompass original = new ItemCompass();

        assertTrue(block.onActivate(original, player));

        assertEquals(1, original.getCount());
        verify(inventory, never()).setItemInHand(any());
        verify(inventory).addItem(any(Item[].class));
    }

    @Test
    void ignoresNonCompassItems() {
        BlockLodestone block = new BlockLodestone();
        Player player = mock(Player.class);

        assertFalse(block.onActivate(Item.get(BlockID.STONE), player));

        verify(player, never()).getInventory();
    }
}
