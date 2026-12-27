package cn.nukkit.blockentity;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockComposter;
import cn.nukkit.event.Event;
import cn.nukkit.event.block.ComposterEmptyEvent;
import cn.nukkit.event.block.ComposterFillEvent;
import cn.nukkit.event.inventory.InventoryMoveItemEvent;
import cn.nukkit.event.redstone.RedstoneUpdateEvent;
import cn.nukkit.inventory.HopperInventory;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.item.Item;
import cn.nukkit.level.Level;
import cn.nukkit.level.Sound;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.particle.BoneMealParticle;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.InventorySlotPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.plugin.PluginManager;
import cn.nukkit.scheduler.BlockUpdateScheduler;
import cn.nukkit.utils.BlockUpdateEntry;
import cn.nukkit.utils.DyeColor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ComposterHopperTest {
    private final Level level = mock(Level.class);
    private final BaseFullChunk chunk = mock(BaseFullChunk.class);
    private final PluginManager events = mock(PluginManager.class);
    private PluginManager previous;
    private BlockEntityHopper above;
    private BlockEntityHopper below;
    private int fill;

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @BeforeEach
    void setup() {
        previous = MockServer.get().getPluginManager();
        when(MockServer.get().getPluginManager()).thenReturn(events);
        LevelProvider provider = mock(LevelProvider.class);
        when(provider.getLevel()).thenReturn(level);
        when(chunk.getProvider()).thenReturn(provider);
        when(level.getServer()).thenReturn(MockServer.get());
        when(level.getChunkIfLoaded(anyInt(), anyInt())).thenReturn(chunk);
        when(level.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(level.getBlock(any(Vector3.class))).thenAnswer(call -> blockAt(call.getArgument(0)));
        when(level.setBlock(any(Vector3.class), any(Block.class), anyBoolean(), anyBoolean())).thenAnswer(call -> {
            Block changed = call.getArgument(1);
            fill = changed.getDamage();
            return true;
        });
        when(level.getBlock(any(Vector3.class), eq(false))).thenAnswer(call -> blockAt(call.getArgument(0)));
        when(level.getBlock(any(Vector3.class), anyInt())).thenAnswer(call -> blockAt(call.getArgument(0)));
        when(level.getBlock(chunk, 8, 64, 8, false)).thenAnswer(call -> blockAt(new Vector3(8, 64, 8)));
        when(level.getBlockEntityIfLoaded(any(Vector3.class))).thenAnswer(call -> {
            Vector3 pos = call.getArgument(0);
            return chunk.getTile(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ());
        });
        above = hopper(65);
        below = hopper(63);
    }

    @AfterEach
    void restorePlugins() {
        when(MockServer.get().getPluginManager()).thenReturn(previous);
    }

    private BlockEntityHopper hopper(int y) {
        CompoundTag tag = BlockEntity.getDefaultCompound(new Vector3(8, y, 8), BlockEntity.HOPPER);
        BlockEntityHopper hopper = new BlockEntityHopper(chunk, tag);
        when(chunk.getTile(8, y, 8)).thenReturn(hopper);
        hopper.transferCooldown = 0;
        return hopper;
    }

    private Block blockAt(Vector3 pos) {
        if (pos.getFloorX() == 8 && pos.getFloorY() == 64 && pos.getFloorZ() == 8) {
            return Block.get(Block.COMPOSTER, fill, level, 8, 64, 8, 0);
        }
        if (pos.getFloorX() == 9 && pos.getFloorY() == 63 && pos.getFloorZ() == 8) {
            return Block.get(Block.UNPOWERED_COMPARATOR, 0, level, 9, 63, 8, 0);
        }
        return Block.get(Block.AIR);
    }

    @ParameterizedTest
    @ValueSource(ints = {63, 64})
    void noRoomForBoneMealDoesNotEmptyComposter(int stackSize) {
        fill = 8;
        for (int slot = 0; slot < below.getSize(); slot++) {
            below.getInventory().setItem(slot, Item.get(Item.STONE, 0, stackSize));
        }
        assertEquals(stackSize == 64, below.getInventory().isFull());
        assertFalse(below.pullItems());
        assertEquals(8, fill);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void comparatorSeesCommittedOutputEvenWhenAnotherHopperPulls(int diamonds) {
        fill = 8;
        if (diamonds > 0) {
            below.getInventory().setItem(0, Item.get(Item.DIAMOND));
        }
        BlockEntityHopper downstream = hopper(62);
        doCallRealMethod().when(level).updateComparatorOutputLevel(any(Vector3.class));
        doCallRealMethod().when(level).updateComparatorOutputLevelSelective(any(Vector3.class), anyBoolean());
        boolean[] moved = {false};
        doAnswer(call -> {
            call.<RedstoneUpdateEvent>getArgument(0).setCancelled();
            if (!moved[0]) {
                moved[0] = true;
                assertEquals(0, fill);
                assertTrue(downstream.pullItems(below, null));
            }
            return null;
        }).when(events).callEvent(any(RedstoneUpdateEvent.class));

        assertTrue(below.pullItems());
        assertTrue(moved[0]);
        assertEquals(diamonds, count(below, Item.DIAMOND) + count(downstream, Item.DIAMOND));
        assertEquals(1, count(below, Item.DYE) + count(downstream, Item.DYE));
    }

    private static int count(BlockEntityHopper hopper, int id) {
        return hopper.getInventory().getContents().values().stream()
                .filter(item -> item.getId() == id).mapToInt(Item::getCount).sum();
    }

    @Test
    void seventhLayerMaturesAfterTwentyTicksWithoutAnotherIngredient() {
        BlockUpdateScheduler scheduler = new BlockUpdateScheduler(level, 0);
        when(level.isAreaLoaded(any(AxisAlignedBB.class))).thenReturn(true);
        doAnswer(call -> {
            Block block = call.getArgument(0);
            scheduler.add(new BlockUpdateEntry(block.floor(), block, call.<Integer>getArgument(1), 0));
            return null;
        }).when(level).scheduleUpdate(any(Block.class), anyInt());
        above.getInventory().setItem(0, Item.get(Item.PUMPKIN_PIE, 0, 8));

        for (int i = 1; i <= 7; i++) {
            assertTrue(above.pushItems());
            assertEquals(i, fill);
        }
        assertFalse(above.pushItems());
        assertEquals(1, count(above, Item.PUMPKIN_PIE));
        assertFalse(below.onUpdate());
        clearInvocations(level);
        scheduler.tick(19);
        assertEquals(7, fill);
        assertFalse(below.pullItems());
        scheduler.tick(20);
        assertEquals(8, fill);
        verify(level).addSound(any(Vector3.class), eq(Sound.BLOCK_COMPOSTER_READY));
        verify(level).scheduleBlockEntityUpdate(below);

        assertTrue(below.onUpdate());
        assertEquals(0, fill);
        assertEquals(1, count(below, Item.DYE));
        assertEquals(DyeColor.WHITE.getDyeData(), below.getInventory().getItem(0).getDamage());
        verify(level).scheduleBlockEntityUpdate(above);
    }

    @Test
    void closingNonemptyHopperStopsTheTick() {
        fill = 8;
        below.getInventory().setItem(0, Item.get(Item.STONE));
        doAnswer(call -> {
            below.close();
            return null;
        }).when(events).callEvent(any(ComposterEmptyEvent.class));

        assertFalse(below.onUpdate());
        assertTrue(below.closed);
        assertEquals(8, fill);
        assertEquals(0, count(below, Item.DYE));
        verify(events, never()).callEvent(any(InventoryMoveItemEvent.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void worldFailureOnlyRefundsBeforeTheChunkWrite(boolean accepted) {
        above.getInventory().setItem(0, Item.get(Item.PUMPKIN_PIE, 0, 2));
        Player viewer = mock(Player.class);
        viewer.protocol = ProtocolInfo.CURRENT_PROTOCOL;
        above.getInventory().getViewers().add(viewer);
        doCallRealMethod().when(level).setBlock(any(Vector3.class), any(Block.class), eq(true), eq(true));
        doCallRealMethod().when(level).setBlock(any(Vector3.class), eq(0), any(Block.class), eq(true), eq(true));
        doCallRealMethod().when(level).setBlock(eq(8), eq(64), eq(8), eq(0), any(Block.class), eq(true), eq(true));
        when(level.isYInRange(64)).thenReturn(true);
        doReturn(chunk.getProvider()).when(level).requireProvider();
        when(level.getChunk(0, 0, true)).thenReturn(chunk);
        IllegalStateException failure = new IllegalStateException("world failure");
        when(chunk.getAndSetBlock(eq(8), eq(64), eq(8), eq(0), any(Block.class))).thenAnswer(call -> {
            if (!accepted) throw failure;
            fill = call.<Block>getArgument(4).getDamage();
            return new BlockComposter(0);
        });
        when(level.getChunkPlayers(0, 0)).thenThrow(failure);

        assertSame(failure, assertThrows(IllegalStateException.class, above::pushItems));
        assertEquals(accepted ? 1 : 0, fill);
        assertEquals(accepted ? 1 : 2, count(above, Item.PUMPKIN_PIE));
        verify(viewer, times(accepted ? 1 : 0)).dataPacket(any(InventorySlotPacket.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void refusedWorldWriteHasNoInventoryOrRedstoneEffects(boolean pull) {
        fill = pull ? 8 : 1;
        above.getInventory().setItem(0, Item.get(Item.PUMPKIN_PIE));
        doReturn(false).when(level).setBlock(any(Vector3.class), any(Block.class), anyBoolean(), anyBoolean());
        clearInvocations(level);

        assertFalse(pull ? below.pullItems() : above.pushItems());
        assertEquals(pull ? 8 : 1, fill);
        assertEquals(1, count(above, Item.PUMPKIN_PIE));
        assertTrue(below.getInventory().isEmpty());
        verify(level, never()).updateComparatorOutputLevel(any(Vector3.class));
        verify(level, never()).addSound(any(Vector3.class), any(Sound.class));
    }

    @Test
    void changingComposterInsideSlotWriteDoesNotOverwriteTheNewState() {
        above.inventory = new HopperInventory(above) {
            @Override
            public boolean setItem(int index, Item item, boolean send) {
                boolean result = super.setItem(index, item, send);
                fill = 5;
                return result;
            }
        };
        above.getInventory().setItem(0, Item.get(Item.PUMPKIN_PIE));
        fill = 1;

        assertFalse(above.pushItems());
        assertEquals(5, fill);
        assertEquals(1, count(above, Item.PUMPKIN_PIE));
    }

    @Test
    void firstLayerIsGuaranteedAndTheSeventhDoesNotConsumeAnotherItem() {
        Player player = mock(Player.class);
        when(player.isSurvival()).thenReturn(true);
        Item seeds = Item.get(Item.WHEAT_SEEDS, 0, 3);
        Block composter = blockAt(new Vector3(8, 64, 8));

        assertTrue(composter.onActivate(seeds, player));
        assertEquals(1, fill);
        assertEquals(2, seeds.getCount());
        verify(level).addParticle(any(BoneMealParticle.class));
        fill = 7;
        assertTrue(blockAt(composter).onActivate(seeds, player));
        assertEquals(7, fill);
        assertEquals(2, seeds.getCount());
        fill = 8;
        assertTrue(blockAt(composter).onActivate(Item.get(Item.AIR), player));
        assertEquals(0, fill);
        verify(level).dropItem(any(Vector3.class), argThat((Item item) ->
                item.getId() == Item.DYE && item.getDamage() == DyeColor.WHITE.getDyeData() && item.getCount() == 1));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rejectedInventoryWriteKeepsBothSidesAndRetries(boolean pull) {
        BlockEntityHopper hopper = pull ? below : above;
        hopper.inventory = new HopperInventory(hopper) {
            @Override
            public boolean setItem(int index, Item item, boolean send) {
                return false;
            }
        };
        fill = pull ? 8 : 0;
        when(level.getBlock(chunk, 8, 66, 8, false)).thenReturn(new BlockComposter());
        above.getInventory().setItemForce(0, Item.get(Item.PUMPKIN_PIE));

        assertTrue(hopper.onUpdate());
        assertEquals(8, hopper.transferCooldown);
        assertEquals(pull ? 8 : 0, fill);
        assertEquals(1, count(above, Item.PUMPKIN_PIE));
        assertTrue(below.getInventory().isEmpty());
        verify(level, never()).addSound(any(Vector3.class), any(Sound.class));
    }

    @ParameterizedTest
    @ValueSource(classes = {ComposterFillEvent.class, ComposterEmptyEvent.class, InventoryMoveItemEvent.class})
    void oneVetoRetriesAfterEightTicksWithoutInventoryEdits(Class<? extends Event> type) {
        boolean pull = type != ComposterFillEvent.class;
        BlockEntityHopper hopper = pull ? below : above;
        fill = pull ? 8 : 0;
        when(level.getBlock(chunk, 8, 66, 8, false)).thenReturn(new BlockComposter());
        above.getInventory().setItem(0, Item.get(Item.PUMPKIN_PIE));
        doAnswer(call -> {
            call.<Event>getArgument(0).setCancelled();
            return null;
        }).doNothing().when(events).callEvent(any(type));

        for (int tick = 0; tick < 8; tick++) {
            assertTrue(hopper.onUpdate());
            assertEquals(pull ? 8 : 0, fill);
            assertEquals(1, count(above, Item.PUMPKIN_PIE));
            assertTrue(below.getInventory().isEmpty());
        }
        verify(events).callEvent(any(type));
        assertTrue(hopper.onUpdate());
        assertEquals(pull ? 0 : 1, fill);
        assertEquals(pull ? 1 : 0, count(above, Item.PUMPKIN_PIE));
        assertEquals(pull ? 1 : 0, count(below, Item.DYE));
    }

    @Test
    void unsuccessfulRollConsumesExactlyOneAndSkipsNonCompostables() {
        fill = 2;
        above.getInventory().setItem(0, Item.get(Item.STONE));
        above.getInventory().setItem(1, Item.get(Item.WHEAT, 0, 3));
        doAnswer(call -> {
            call.<ComposterFillEvent>getArgument(0).setSuccess(false);
            return null;
        }).when(events).callEvent(any(ComposterFillEvent.class));

        assertTrue(above.pushItems());
        assertEquals(2, fill);
        assertEquals(2, count(above, Item.WHEAT));
        assertEquals(1, count(above, Item.STONE));
        verify(level).addSound(any(Vector3.class), eq(Sound.BLOCK_COMPOSTER_FILL));
        verify(level, never()).addParticle(any(BoneMealParticle.class));
    }

    @Test
    void sideHopperCannotFill() {
        above.getInventory().setItem(0, Item.get(Item.PUMPKIN_PIE));
        when(level.getBlockDataAt(8, 65, 8)).thenReturn(5);
        doReturn(Block.get(Block.COMPOSTER, 0, level, 9, 65, 8)).when(level).getBlock(any(Vector3.class));

        assertFalse(above.pushItems());
        verify(events, never()).callEvent(any(ComposterFillEvent.class));
        assertEquals(1, count(above, Item.PUMPKIN_PIE));
    }

    @Test
    void customDropStacksWithMatchingTagAndHonorsResidualLevel() {
        fill = 8;
        Item drop = Item.get(Item.DIAMOND);
        drop.setNamedTag(new CompoundTag().putString("origin", "composter"));
        below.getInventory().setItem(0, Item.get(Item.DIAMOND));
        below.getInventory().setItem(2, drop.clone());
        doAnswer(call -> {
            ComposterEmptyEvent event = call.getArgument(0);
            event.setDrop(drop);
            event.setNewLevel(2);
            return null;
        }).when(events).callEvent(any(ComposterEmptyEvent.class));

        assertTrue(below.pullItems());
        assertEquals(2, fill);
        assertEquals(1, below.getInventory().getItem(0).getCount());
        assertTrue(drop.increment(1).equalsExact(below.getInventory().getItem(2)));
    }

    @Test
    void reentrantPullConsumesOutputOnlyOnce() {
        fill = 8;
        doAnswer(call -> {
            assertTrue(below.pullItems());
            return null;
        }).doNothing().when(events).callEvent(any(ComposterEmptyEvent.class));

        assertFalse(below.pullItems());
        assertEquals(0, fill);
        assertEquals(1, count(below, Item.DYE));
    }

    @Test
    void changedIngredientInFillEventIsNotOverwritten() {
        above.getInventory().setItem(0, Item.get(Item.PUMPKIN_PIE));
        doAnswer(call -> {
            above.getInventory().setItem(0, Item.get(Item.STONE));
            return null;
        }).when(events).callEvent(any(ComposterFillEvent.class));

        assertFalse(above.pushItems());
        assertEquals(0, fill);
        assertEquals(1, count(above, Item.STONE));
    }

    @Test
    void loweringStackLimitDoesNotSplitAndRefundTheSameItems() {
        above.getInventory().setItem(0, Item.get(Item.PUMPKIN_PIE, 0, 8));
        above.getInventory().setMaxStackSize(4);
        assertFalse(above.pushItems());
        assertEquals(0, fill);
        assertEquals(8, count(above, Item.PUMPKIN_PIE));
    }

    @Test
    void soundFailureAfterExtractionKeepsOutputAndWorldInSync() {
        fill = 8;
        IllegalStateException failure = new IllegalStateException("sound");
        doThrow(failure).when(level).addSound(any(Vector3.class), eq(Sound.BLOCK_COMPOSTER_EMPTY));

        assertSame(failure, assertThrows(IllegalStateException.class, below::pullItems));
        assertEquals(0, fill);
        assertEquals(1, count(below, Item.DYE));
    }

    @Test
    void moveEventCanUseTheLastEmptySlotWithoutLosingTheCompost() {
        fill = 8;
        for (int slot = 0; slot < 4; slot++) {
            below.getInventory().setItem(slot, Item.get(Item.STONE, 0, 64));
        }
        doAnswer(call -> below.getInventory().setItem(4, Item.get(Item.STONE)))
                .when(events).callEvent(any(InventoryMoveItemEvent.class));

        assertFalse(below.pullItems());
        assertEquals(8, fill);
        assertEquals(1, below.getInventory().getItem(4).getCount());
        assertEquals(0, count(below, Item.DYE));
    }

    @Test
    void moveListenerCannotChangeAnAlreadyAcceptedEmptyLevel() {
        fill = 8;
        doAnswer(call -> {
            ComposterEmptyEvent empty = call.getArgument(0);
            doAnswer(move -> {
                empty.setNewLevel(8);
                return null;
            }).when(events).callEvent(any(InventoryMoveItemEvent.class));
            return null;
        }).when(events).callEvent(any(ComposterEmptyEvent.class));

        assertTrue(below.pullItems());
        assertEquals(0, fill);
        assertEquals(1, count(below, Item.DYE));
        assertFalse(below.pullItems());
    }

    @Test
    void rejectedWriteOnUnsuccessfulRollRefundsTheIngredient() {
        fill = 2;
        above.inventory = new HopperInventory(above) {
            @Override
            public boolean setItem(int index, Item item, boolean send) {
                super.setItem(index, item, send);
                return false;
            }
        };
        above.getInventory().setItemForce(0, Item.get(Item.WHEAT, 0, 2));
        doAnswer(call -> {
            call.<ComposterFillEvent>getArgument(0).setSuccess(false);
            return null;
        }).when(events).callEvent(any(ComposterFillEvent.class));

        assertFalse(above.pushItems());
        assertEquals(2, fill);
        assertEquals(2, count(above, Item.WHEAT));
    }

    @Test
    void sleepingHopperStartsMissingMaturationTickForExistingSeventhLayer() {
        fill = 7;
        assertFalse(below.onUpdate());
        verify(level).scheduleUpdate(any(BlockComposter.class), eq(20));
        assertTrue(below.getInventory().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void playerDoesNotOverwriteChangesMadeByAListener(boolean empty) {
        fill = empty ? 8 : 0;
        Block composter = blockAt(new Vector3(8, 64, 8));
        Player player = mock(Player.class);
        when(player.isSurvival()).thenReturn(true);
        Item held = Item.get(Item.PUMPKIN_PIE, 0, 2);
        doAnswer(call -> {
            fill = 4;
            return null;
        }).when(events).callEvent(any(Event.class));

        composter.onActivate(held, player);
        assertEquals(4, fill);
        assertEquals(2, held.getCount());
        verify(level, never()).dropItem(any(Vector3.class), any(Item.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void adventureConsumesAnIngredientAndCreativeKeepsIt(boolean creative) {
        Player player = mock(Player.class);
        when(player.isAdventure()).thenReturn(!creative);
        when(player.isCreative()).thenReturn(creative);
        Item held = Item.get(Item.PUMPKIN_PIE, 0, 2);
        assertTrue(blockAt(new Vector3(8, 64, 8)).onActivate(held, player));
        assertEquals(1, fill);
        assertEquals(creative ? 2 : 1, held.getCount());
    }

    @Test
    void changedIngredientDuringTickIsRetriedWithAContainerAbove() {
        when(level.getBlock(chunk, 8, 66, 8, false)).thenReturn(new BlockComposter());
        above.getInventory().setItem(0, Item.get(Item.WHEAT));
        doAnswer(call -> above.getInventory().setItem(0, Item.get(Item.PUMPKIN_PIE)))
                .doNothing().when(events).callEvent(any(ComposterFillEvent.class));

        assertTrue(above.onUpdate());
        assertEquals(0, fill);
        assertEquals(1, count(above, Item.PUMPKIN_PIE));
        assertEquals(8, above.transferCooldown);
        for (int tick = 0; tick < 8; tick++) {
            assertTrue(above.onUpdate());
        }
        assertEquals(1, fill);
        assertTrue(above.getInventory().isEmpty());
    }

    @Test
    void switchingTheHeldSlotInTheFillEventAbortsPlayerInput() {
        Player player = mock(Player.class);
        PlayerInventory inventory = mock(PlayerInventory.class);
        when(player.isSurvival()).thenReturn(true);
        when(player.getInventory()).thenReturn(inventory);
        Item held = Item.get(Item.WHEAT, 0, 2);
        doAnswer(call -> {
            when(inventory.getHeldItemRevision()).thenReturn(1L);
            return null;
        }).when(events).callEvent(any(ComposterFillEvent.class));

        blockAt(new Vector3(8, 64, 8)).onActivate(held, player);
        assertEquals(0, fill);
        assertEquals(2, held.getCount());
    }
}
