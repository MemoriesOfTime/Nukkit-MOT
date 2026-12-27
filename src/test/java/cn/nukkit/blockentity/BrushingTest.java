package cn.nukkit.blockentity;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.event.block.BlockFallEvent;
import cn.nukkit.event.player.PlayerInteractEvent;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBrush;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.Sound;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.anvil.Anvil;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.Flat;
import cn.nukkit.level.generator.loot.TrailRuinsChest;
import cn.nukkit.level.particle.ItemBreakParticle;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.CompletedUsingItemPacket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BrushingTest {
    private Level level;
    private BaseFullChunk chunk;
    private Block block;
    private BlockEntityBrushableBlock tile;
    private Player player;
    private ItemBrush brush;
    private long tick;

    @BeforeAll
    static void boot() {
        MockServer.init();
        BlockEntity.registerBlockEntity(BlockEntity.BRUSHABLE_BLOCK, BlockEntityBrushableBlock.class);
    }

    @BeforeEach
    void setup(@TempDir Path directory) throws IOException {
        MockServer.reset();
        when(MockServer.get().getLanguage()).thenReturn(new BaseLang("eng"));
        String path = directory + "/";
        Anvil.generate(path, "brushing", 0, Flat.class);
        level = mock(Level.class, withSettings().useConstructor(MockServer.get(), "brushing", path, Anvil.class));
        when(level.getProvider()).thenCallRealMethod();
        when(level.getServer()).thenCallRealMethod();
        when(level.getGameRules()).thenReturn(GameRules.getDefault());
        when(level.getCurrentTick()).thenAnswer(call -> tick);
        when(level.isYInRange(anyInt())).thenReturn(true);
        chunk = mock(BaseFullChunk.class);
        var provider = mock(LevelProvider.class);
        when(chunk.getProvider()).thenReturn(provider);
        when(provider.getLevel()).thenReturn(level);
        when(level.getChunk(0, 0)).thenReturn(chunk);
        when(level.getBlock(any(Vector3.class))).thenAnswer(call -> block.clone());
        when(level.getBlock(anyInt(), anyInt(), anyInt(), anyInt())).thenReturn(Block.get(Block.AIR));
        when(level.getBlockEntity(any(Vector3.class))).thenAnswer(call -> tile);
        doAnswer(call -> tile = call.getArgument(0)).when(level).addBlockEntity(any());
        when(level.setBlock(any(Vector3.class), any(Block.class), eq(true), anyBoolean())).thenAnswer(call -> {
            block = call.getArgument(1);
            block.level = level;
            return true;
        });
        doCallRealMethod().when(level).useItemOn(any(Vector3.class), any(Item.class), any(BlockFace.class),
                anyFloat(), anyFloat(), anyFloat(), any(Player.class), anyBoolean());
        player = mock(Player.class);
        player.level = level;
        player.protocol = GameVersion.V1_26_70.getProtocol();
        when(player.getGameVersion()).thenReturn(GameVersion.V1_26_70);
        when(player.isOp()).thenReturn(true);
        when(player.isSurvival()).thenReturn(true);
        when(player.getInventory()).thenReturn(new PlayerInventory(player));
        brush = new ItemBrush();
        block = Block.get(Block.SUSPICIOUS_GRAVEL);
        block.level = level;
    }

    @AfterEach
    void closeWorld() {
        level.getProvider().close();
    }

    private void load(CompoundTag data) {
        new BlockEntityBrushableBlock(chunk, data);
    }

    private Item use(long time, BlockFace face) {
        tick = time;
        return level.useItemOn(new Vector3(), brush, face, 0.5f, 0.5f, 0.5f, player, true);
    }

    @ParameterizedTest
    @ValueSource(ints = {Block.SUSPICIOUS_SAND, Block.SUSPICIOUS_GRAVEL})
    void tenStrokesExposeLootThenConvertAndPayOnce(int original) {
        int result = original == Block.SUSPICIOUS_SAND ? Block.SAND : Block.GRAVEL;
        block = Block.get(original, 8);
        block.level = level;
        Item loot = Item.fromString("minecraft:heart_pottery_sherd");
        load(new CompoundTag().putCompound("item", NBTIO.putItemHelper(loot)));
        assertFalse(tile.getSpawnCompound().contains("item"));
        int[] stages = {1, 1, 2, 2, 2, 3, 3, 3, 3};
        for (int i = 0; i < stages.length; i++) {
            assertSame(brush, use(i * 10, BlockFace.NORTH));
            assertEquals(8 | stages[i], block.getDamage());
            assertEquals(0, brush.getDamage());
            CompoundTag spawn = tile.getSpawnCompound();
            assertEquals(i + 1, spawn.getInt("brush_count"));
            assertEquals(BlockFace.NORTH.getIndex(), spawn.getByte("brush_direction"));
            assertTrue(loot.equalsExact(NBTIO.getItemHelper(spawn.getCompound("item"))));
        }
        verify(level, never()).dropItem(any(), any(), any(Vector3.class));
        assertSame(brush, use(90, BlockFace.SOUTH));
        assertEquals(result, block.getId());
        assertEquals(0, block.getDamage());
        assertEquals(1, brush.getDamage());
        assertTrue(tile.closed);
        assertFalse(tile.brush(BlockFace.UP));
        assertFalse(tile.onUpdate());
        verify(level, times(1)).dropItem(any(), any(), any(Vector3.class));
        verify(level).dropItem(eq(new Vector3(0.5, 0.5, -0.5)), argThat(loot::equalsExact), eq(new Vector3()));
        verify(player).dataPacket(argThat(packet -> packet instanceof CompletedUsingItemPacket used
                && used.action == CompletedUsingItemPacket.ACTION_BRUSHING_COMPLETED
                && used.itemId == brush.getNetworkId(GameVersion.V1_26_70)));
    }

    @Test
    void cooldownIsSharedAndDecayStopsAtZero() {
        load(new CompoundTag());
        assertEquals(BlockFace.DOWN, tile.getBrushDirection());
        assertEquals(6, tile.getSpawnCompound().getByte("brush_direction"));
        use(0, BlockFace.DOWN);
        assertEquals(0, tile.getSpawnCompound().getByte("brush_direction"));
        tick = 9;
        Player other = mock(Player.class);
        when(other.getInventory()).thenReturn(new PlayerInventory(other));
        other.protocol = player.protocol;
        when(other.isOp()).thenReturn(true);
        ItemBrush second = new ItemBrush();
        assertSame(second, level.useItemOn(new Vector3(), second, BlockFace.UP, 0.5f, 1, 0.5f, other, true));
        assertEquals(1, tile.getBrushCount());
        assertEquals(BlockFace.DOWN, tile.getBrushDirection());
        use(10, BlockFace.UP);
        use(20, BlockFace.UP);
        tick = 59;
        assertTrue(tile.onUpdate());
        assertEquals(3, tile.getBrushCount());
        tick = 60;
        assertTrue(tile.onUpdate());
        assertEquals(1, tile.getBrushCount());
        assertEquals(1, block.getDamage());
        tick = 63;
        assertTrue(tile.onUpdate());
        tick = 64;
        assertFalse(tile.onUpdate());
        assertEquals(0, block.getDamage());
        assertEquals(BlockFace.DOWN, tile.getBrushDirection());
        assertEquals(6, tile.namedTag.getByte("brush_direction"));
        assertEquals(6, tile.getSpawnCompound().getByte("brush_direction"));
        use(65, BlockFace.EAST);
        assertEquals(BlockFace.EAST, tile.getBrushDirection());
        verify(level, atLeastOnce()).scheduleBlockEntityUpdate(tile);
    }

    @Test
    void seededItemAndFaceSurviveReloadAndReset() {
        load(new CompoundTag().putString("LootTable", BlockEntityBrushableBlock.RARE_LOOT_TABLE)
                .putInt("LootTableSeed", 45));
        use(0, BlockFace.WEST);
        Item expected = TrailRuinsChest.rare(NukkitRandom.seeded(45));
        tile.saveNBT();
        CompoundTag saved = tile.namedTag.copy();
        tile.close();
        load(saved);
        assertEquals(1, tile.getBrushCount());
        assertEquals(BlockFace.WEST, tile.getBrushDirection());
        assertEquals(45, tile.getSpawnCompound().getInt("LootTableSeed"));
        assertTrue(expected.equalsExact(NBTIO.getItemHelper(tile.getSpawnCompound().getCompound("item"))));
        tick = 40;
        assertFalse(tile.onUpdate());
        assertFalse(tile.getSpawnCompound().contains("item"));
        use(41, BlockFace.UP);
        assertTrue(expected.equalsExact(NBTIO.getItemHelper(tile.getSpawnCompound().getCompound("item"))));
    }

    @Test
    void bedrockEmptyTableConvertsWithoutInventingLoot() {
        load(new CompoundTag().putString("LootTable", "loot_tables/entities/empty_brushable_block.json")
                .putInt("brush_count", 9));
        use(0, BlockFace.UP);
        assertEquals(Block.GRAVEL, block.getId());
        verify(level, never()).dropItem(any(), any(), any(Vector3.class));
    }

    @ParameterizedTest
    @CsvSource({"desert_pyramid,129,diamond", "desert_well,5,suspicious_stew",
            "warm_ocean_ruins,10,sniffer_egg", "cold_ocean_ruins,11,explorer_pottery_sherd"})
    void tableOnlySaveRevealsAndDropsTheSameItem(String site, int seed, String expected) {
        boolean cold = site.equals("cold_ocean_ruins");
        block = Block.get(cold ? Block.SUSPICIOUS_GRAVEL : Block.SUSPICIOUS_SAND);
        block.level = level;
        String path = "loot_tables/entities/" + site + "_brushable_block.json";
        load(new CompoundTag().putString("LootTable", path).putInt("LootTableSeed", seed));
        use(0, BlockFace.NORTH);
        Item preview = NBTIO.getItemHelper(tile.getSpawnCompound().getCompound("item"));
        assertEquals("minecraft:" + expected, preview.getNamespaceId());
        tile.saveNBT();
        CompoundTag saved = tile.namedTag.copy();
        tile.close();
        load(saved);
        assertEquals(path, tile.getLootTablePath());
        for (int i = 1; i < 10; i++) {
            use(i * 10, BlockFace.UP);
        }
        assertTrue(tile.closed);
        assertEquals(cold ? Block.GRAVEL : Block.SAND, block.getId());
        verify(level).dropItem(eq(new Vector3(0.5, 0.5, -0.5)), argThat(preview::equalsExact), eq(new Vector3()));
    }

    @Test
    void externalTableIsPreservedUnlessItHasAnExplicitItem() {
        String path = "loot_tables/custom/archaeology.json";
        load(new CompoundTag().putString("LootTable", path));
        use(0, BlockFace.UP);
        assertEquals(0, tile.getBrushCount());
        assertEquals(path, tile.getLootTablePath());
        assertEquals(Block.SUSPICIOUS_GRAVEL, block.getId());
        tile.close();
        Item loot = Item.get(Item.EMERALD);
        load(new CompoundTag().putString("LootTable", path).putInt("brush_count", 9)
                .putCompound("item", NBTIO.putItemHelper(loot)));
        use(10, BlockFace.UP);
        verify(level).dropItem(any(), argThat(loot::equalsExact), any(Vector3.class));
        assertEquals(Block.GRAVEL, block.getId());
    }

    @Test
    void firstBedrockBrushVersionConvertsWithoutSendingTheLaterCompletionAction() {
        player.protocol = GameVersion.V1_20_0.getProtocol();
        when(player.getGameVersion()).thenReturn(GameVersion.V1_20_0);
        load(new CompoundTag().putInt("brush_count", 9));
        use(0, BlockFace.UP);
        assertEquals(Block.GRAVEL, block.getId());
        assertEquals(1, brush.getDamage());
        verify(player, never()).dataPacket(any(CompletedUsingItemPacket.class));
    }

    @Test
    void cancelledFallKeepsTheOriginalTileAndMiningHasNoDrops() {
        load(new CompoundTag().putCompound("item", NBTIO.putItemHelper(Item.get(Item.DIAMOND))));
        use(0, BlockFace.UP);
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            call.<BlockFallEvent>getArgument(0).setCancelled();
            return null;
        }).when(plugins).callEvent(any(BlockFallEvent.class));
        block.onUpdate(Level.BLOCK_UPDATE_NORMAL);
        verify(plugins).callEvent(any(BlockFallEvent.class));
        assertFalse(tile.closed);
        assertEquals(1, tile.getBrushCount());
        assertEquals(0, block.getDrops(Item.get(Item.DIAMOND_SHOVEL)).length);
        verify(level, never()).dropItem(any(), any(), any(Vector3.class));
    }

    @Test
    void untaggedBlockCreatesAnEmptyTileAndLastUseBreaksTheBrush() {
        brush.setDamage(brush.getMaxDurability() - 1);
        for (int i = 0; i < 9; i++) {
            assertSame(brush, use(i * 10, BlockFace.UP));
        }
        assertTrue(use(90, BlockFace.UP).isNull());
        assertTrue(tile.closed);
        assertEquals(Block.GRAVEL, block.getId());
        verify(level, never()).dropItem(any(), any(), any(Vector3.class));
        verify(level).addParticle(any(ItemBreakParticle.class));
        verify(player).setUsingItem(false);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void changingTheHeldStackDuringInteractionAbortsTheLastStroke(boolean switchSlot) {
        load(new CompoundTag().putInt("brush_count", 9).putCompound("item", NBTIO.putItemHelper(Item.get(Item.EMERALD))));
        var inventory = player.getInventory();
        inventory.setItem(0, brush, false);
        Item diamonds = Item.get(Item.DIAMOND, 0, 32);
        inventory.setItem(1, diamonds, false);
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            if (switchSlot) {
                inventory.setHeldItemIndex(1, false);
            } else {
                inventory.setItem(0, diamonds, false);
            }
            return null;
        }).when(plugins).callEvent(any(PlayerInteractEvent.class));

        assertNull(use(0, BlockFace.UP));
        assertTrue(diamonds.equalsExact(inventory.getItemInHand()));
        assertEquals(0, brush.getDamage());
        assertEquals(9, tile.getBrushCount());
        assertEquals(Block.SUSPICIOUS_GRAVEL, block.getId());
        verify(level, never()).dropItem(any(), any(), any(Vector3.class));
    }

    @Test
    void cancelledInteractionDoesNotStartBrushing() {
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            call.<PlayerInteractEvent>getArgument(0).setCancelled();
            return null;
        }).when(plugins).callEvent(any(PlayerInteractEvent.class));
        assertNull(use(0, BlockFace.UP));
        assertNull(tile);
        verify(player, never()).setUsingItem(true);
        verify(level, never()).setBlock(any(Vector3.class), any(Block.class), anyBoolean(), anyBoolean());
    }

    @Test
    void ordinaryBlocksAndMiningDoNotConsumeDurability() {
        block = Block.get(Block.STONE);
        block.level = level;
        when(player.isItemCoolDownEnd("brush")).thenReturn(true);
        assertSame(brush, use(0, BlockFace.UP));
        verify(level).addSoundToViewers(any(), eq(Sound.BRUSH_GENERIC));
        brush.useOn(block);
        brush.useOn(player);
        assertEquals(0, brush.getDamage());
        assertNull(tile);
    }

    @ParameterizedTest
    @CsvSource({"true,false", "false,true"})
    void creativeAndUnbreakableBrushesDoNotWear(boolean creative, boolean unbreakable) {
        when(player.isCreative()).thenReturn(creative);
        brush.setUnbreakable(unbreakable);
        level.getGameRules().setGameRule(GameRule.DO_TILE_DROPS, false);
        load(new CompoundTag().putInt("brush_count", 9).putCompound("item", NBTIO.putItemHelper(Item.get(Item.DIAMOND))));
        use(0, BlockFace.UP);
        assertEquals(Block.GRAVEL, block.getId());
        assertEquals(0, brush.getDamage());
        verify(level, never()).dropItem(any(), any(), any(Vector3.class));
    }
}
