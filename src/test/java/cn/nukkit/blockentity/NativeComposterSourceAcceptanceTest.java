package cn.nukkit.blockentity;

import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockComposter;
import cn.nukkit.block.BlockID;
import cn.nukkit.event.Event;
import cn.nukkit.event.block.ComposterEmptyEvent;
import cn.nukkit.event.block.ComposterFillEvent;
import cn.nukkit.event.inventory.InventoryMoveItemEvent;
import cn.nukkit.inventory.HopperInventory;
import cn.nukkit.inventory.NativeComposterTransaction;
import cn.nukkit.item.Item;
import cn.nukkit.level.Level;
import cn.nukkit.level.Sound;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.plugin.PluginManager;
import cn.nukkit.utils.DyeColor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Isolated
class NativeComposterSourceAcceptanceTest {

    private PluginManager previousPluginManager;
    private PluginManager pluginManager;
    private Consumer<Event> eventHandler;

    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    @BeforeEach
    void setUp() {
        MockServer.init();
        previousPluginManager = MockServer.get().getPluginManager();
        pluginManager = mock(PluginManager.class);
        eventHandler = event -> { };
        doAnswer(invocation -> {
            Event event = invocation.getArgument(0);
            eventHandler.accept(event);
            return null;
        }).when(pluginManager).callEvent(any(Event.class));
        when(MockServer.get().getPluginManager()).thenReturn(pluginManager);
    }

    @AfterEach
    void tearDown() {
        when(MockServer.get().getPluginManager()).thenReturn(previousPluginManager);
    }

    @Test
    void fullCycleFillsAndPullsSingleBoneMeal() {
        Fixture f = new Fixture();
        eventHandler = event -> {
            if (event instanceof ComposterFillEvent fill) {
                fill.setSuccess(true);
            }
        };
        f.source.getInventory().setItem(0, Item.get(Item.WHEAT, 0, 8), false);

        for (int expectedLevel = 1; expectedLevel <= 8; expectedLevel++) {
            assertTrue(f.source.pushItems(), "fill step " + expectedLevel + " should succeed");
            assertEquals(expectedLevel, f.composterLevel);
            assertEquals(8 - expectedLevel, f.source.getInventory().getItem(0).getCount());
        }
        assertTrue(f.source.getInventory().getItem(0).isNull());
        assertFalse(f.source.pushItems(), "full composter must not accept more ingredients");

        assertTrue(f.destination.pullItems(), "pulling from full composter should succeed");
        assertEquals(0, f.composterLevel);
        Item pulled = f.destination.getInventory().getItem(0);
        assertEquals(Item.DYE, pulled.getId());
        assertEquals(DyeColor.WHITE.getDyeData(), pulled.getDamage());
        assertEquals(1, pulled.getCount());
        assertTrue(f.sounds.contains(Sound.BLOCK_COMPOSTER_READY));
        assertTrue(f.sounds.contains(Sound.BLOCK_COMPOSTER_EMPTY));
    }

    @Test
    void pullingIntoFullHopperLeavesComposterFull() {
        Fixture f = new Fixture();
        f.composterLevel = 8;
        for (int slot = 0; slot < f.destination.getInventory().getSize(); slot++) {
            f.destination.getInventory().setItem(slot, Item.get(Item.STONE, 0, 64), false);
        }

        assertFalse(f.destination.pullItems());
        assertEquals(8, f.composterLevel, "composter must stay full when destination hopper has no space");
        assertTrue(f.sounds.isEmpty());
    }

    @Test
    void cancelledMoveEventLeavesComposterFull() {
        Fixture f = new Fixture();
        f.composterLevel = 8;
        eventHandler = event -> {
            if (event instanceof InventoryMoveItemEvent move) {
                move.setCancelled(true);
            }
        };

        assertFalse(f.destination.pullItems());
        assertEquals(8, f.composterLevel, "cancelling InventoryMoveItemEvent must not empty the composter");
        assertTrue(f.destination.getInventory().getItem(0).isNull());
        assertTrue(f.sounds.isEmpty());
    }

    @Test
    void cancelledEmptyEventLeavesComposterFull() {
        Fixture f = new Fixture();
        f.composterLevel = 8;
        eventHandler = event -> {
            if (event instanceof ComposterEmptyEvent empty) {
                empty.setCancelled(true);
            }
        };

        assertFalse(f.destination.pullItems());
        assertEquals(8, f.composterLevel);
        assertTrue(f.destination.getInventory().getItem(0).isNull());
    }

    @Test
    void authoredCustomDropFromEmptyEventIsValidatedAndDelivered() {
        Fixture f = new Fixture();
        f.composterLevel = 8;
        Item authored = Item.get(Item.DIAMOND, 0, 1);
        authored.setNamedTag(new CompoundTag().putString("origin", "composter"));
        eventHandler = event -> {
            if (event instanceof ComposterEmptyEvent empty) {
                empty.setDrop(authored.clone());
                empty.setNewLevel(2);
            }
        };

        assertTrue(f.destination.pullItems());
        assertEquals(2, f.composterLevel);
        Item received = f.destination.getInventory().getItem(0);
        assertEquals(Item.DIAMOND, received.getId());
        assertEquals("composter", received.getNamedTag().getString("origin"));
    }

    @Test
    void cancelledFillEventPreservesIngredientAndComposterLevel() {
        Fixture f = new Fixture();
        f.source.getInventory().setItem(0, Item.get(Item.WHEAT, 0, 3), false);
        eventHandler = event -> {
            if (event instanceof ComposterFillEvent fill) {
                fill.setCancelled(true);
            }
        };

        assertFalse(f.source.pushItems());
        assertEquals(0, f.composterLevel);
        assertEquals(3, f.source.getInventory().getItem(0).getCount());
    }

    @Test
    void unsuccessfulFillRollConsumesOneWithoutRaisingLevel() {
        Fixture f = new Fixture();
        f.source.getInventory().setItem(0, Item.get(Item.WHEAT, 0, 2), false);
        eventHandler = event -> {
            if (event instanceof ComposterFillEvent fill) {
                fill.setSuccess(false);
            }
        };

        assertTrue(f.source.pushItems());
        assertEquals(0, f.composterLevel);
        assertEquals(1, f.source.getInventory().getItem(0).getCount());
        assertEquals(List.of(Sound.BLOCK_COMPOSTER_FILL), f.sounds);
    }

    @Test
    void rejectedSourceSlotWriteDoesNotFillComposter() {
        Fixture f = new Fixture();
        eventHandler = event -> {
            if (event instanceof ComposterFillEvent fill) {
                fill.setSuccess(true);
            }
        };
        HopperInventory rejecting = new HopperInventory(f.source) {
            @Override
            public boolean setItem(int index, Item item, boolean send) {
                return false;
            }
        };
        rejecting.slots.put(0, Item.get(Item.WHEAT, 0, 2));

        assertFalse(NativeComposterTransaction.fill(f.source, rejecting, 0, f.composterBlock(), () -> true));
        assertEquals(0, f.composterLevel, "rejected inventory debit must not advance composter level");
        assertEquals(2, rejecting.getItem(0).getCount());
    }

    @Test
    void rejectedDestinationSlotWriteDoesNotEmptyComposter() {
        Fixture f = new Fixture();
        f.composterLevel = 8;
        HopperInventory rejecting = new HopperInventory(f.destination) {
            @Override
            public boolean setItem(int index, Item item, boolean send) {
                return false;
            }
        };

        assertFalse(NativeComposterTransaction.pull(f.destination, rejecting, f.composterBlock(), () -> true));
        assertEquals(8, f.composterLevel, "rejected inventory credit must not empty the composter");
        assertTrue(rejecting.getItem(0).isNull());
    }

    @Test
    void refusedWorldBlockWriteRestoresSourceAndDestinationSlots() {
        Fixture f = new Fixture();
        f.acceptWorldWrites = false;
        eventHandler = event -> {
            if (event instanceof ComposterFillEvent fill) {
                fill.setSuccess(true);
            }
        };
        f.source.getInventory().setItem(0, Item.get(Item.WHEAT, 0, 4), false);

        assertFalse(f.source.pushItems());
        assertEquals(0, f.composterLevel);
        assertEquals(4, f.source.getInventory().getItem(0).getCount());

        f.composterLevel = 8;
        assertFalse(f.destination.pullItems());
        assertEquals(8, f.composterLevel);
        assertTrue(f.destination.getInventory().getItem(0).isNull());
    }

    @Test
    void exceptionBeforeWorldAcceptanceRestoresInventory() {
        Fixture f = new Fixture();
        f.throwBeforeWorldAccept = new IllegalStateException("before accept");
        eventHandler = event -> {
            if (event instanceof ComposterFillEvent fill) {
                fill.setSuccess(true);
            }
        };
        f.source.getInventory().setItem(0, Item.get(Item.WHEAT, 0, 3), false);

        assertThrows(IllegalStateException.class, () -> f.source.pushItems());
        assertEquals(0, f.composterLevel);
        assertEquals(3, f.source.getInventory().getItem(0).getCount());
    }

    @Test
    void exceptionAfterWorldAcceptanceNeverRefundsInventory() {
        Fixture f = new Fixture();
        f.throwAfterWorldAccept = new IllegalStateException("after accept");
        eventHandler = event -> {
            if (event instanceof ComposterFillEvent fill) {
                fill.setSuccess(true);
            }
        };
        f.source.getInventory().setItem(0, Item.get(Item.WHEAT, 0, 3), false);

        assertThrows(IllegalStateException.class, () -> f.source.pushItems());
        assertEquals(1, f.composterLevel, "world transition was accepted");
        assertEquals(2, f.source.getInventory().getItem(0).getCount(), "accepted world transition must never refund the ingredient");
    }

    @Test
    void reentrantPullInsideEmptyEventCannotDoubleExtract() {
        Fixture f = new Fixture();
        f.composterLevel = 8;
        boolean[] reentered = {false};
        boolean[] innerResult = {false};
        eventHandler = event -> {
            if (event instanceof ComposterEmptyEvent && !reentered[0]) {
                reentered[0] = true;
                innerResult[0] = f.destination.pullItems();
            }
        };

        assertFalse(f.destination.pullItems(), "outer pull must abort when inner pull already consumed the composter");
        assertTrue(innerResult[0], "inner pull should complete normally");
        assertEquals(0, f.composterLevel);
        assertEquals(1, f.destination.getInventory().getItem(0).getCount());
    }

    @Test
    void detachedHopperDuringEmptyEventCannotConsumeReadyComposter() {
        Fixture f = new Fixture();
        f.composterLevel = 8;
        eventHandler = event -> {
            if (event instanceof ComposterEmptyEvent) {
                f.destination.close();
            }
        };

        assertFalse(f.destination.pullItems());
        assertEquals(8, f.composterLevel);
        assertTrue(f.destination.getInventory().getItem(0).isNull());
    }

    @Test
    void soundFailureAfterAcceptedPullDoesNotRollbackOutputOrComposter() {
        Fixture f = new Fixture();
        f.composterLevel = 8;
        f.throwOnSound = new RuntimeException("sound failed");

        assertThrows(RuntimeException.class, () -> f.destination.pullItems());
        assertEquals(0, f.composterLevel);
        assertEquals(1, f.destination.getInventory().getItem(0).getCount());
    }

    private final class Fixture {
        final Level level = mock(Level.class);
        final BaseFullChunk chunk = mock(BaseFullChunk.class);
        final LevelProvider provider = mock(LevelProvider.class);
        final Map<Long, BlockEntity> blockEntities = new HashMap<>();
        final List<Sound> sounds = new ArrayList<>();
        final BlockEntityHopper source;
        final BlockEntityHopper destination;

        int composterLevel = 0;
        boolean acceptWorldWrites = true;
        RuntimeException throwBeforeWorldAccept;
        RuntimeException throwAfterWorldAccept;
        RuntimeException throwOnSound;

        Fixture() {
            lenient().when(level.getServer()).thenReturn(MockServer.get());
            lenient().when(level.getChunkPlayers(anyInt(), anyInt())).thenReturn(Collections.emptyMap());
            lenient().when(level.getChunkIfLoaded(anyInt(), anyInt())).thenReturn(chunk);
            lenient().when(level.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
            lenient().when(chunk.getProvider()).thenReturn(provider);
            lenient().when(provider.getLevel()).thenReturn(level);
            lenient().when(chunk.getBlockEntities()).thenReturn(blockEntities);

            // Source hopper at (0, 66, 0) pointing down (meta = 0) into composter at (0, 65, 0)
            // Destination hopper at (0, 64, 0) pulling from composter above at (0, 65, 0)
            lenient().when(level.getBlockDataAt(0, 66, 0)).thenReturn(0);
            lenient().when(level.getBlockDataAt(0, 64, 0)).thenReturn(0);

            source = createHopper(0, 66, 0);
            destination = createHopper(0, 64, 0);

            lenient().when(level.getBlock(any(Vector3.class))).thenAnswer(inv -> blockAt(inv.getArgument(0)));
            lenient().when(level.getBlock(any(Vector3.class), anyInt())).thenAnswer(inv -> blockAt(inv.getArgument(0)));
            lenient().when(level.getBlockEntity(any(Vector3.class))).thenAnswer(inv -> blockEntityAt(inv.getArgument(0)));
            lenient().when(level.getBlockEntityIfLoaded(any(Vector3.class))).thenAnswer(inv -> blockEntityAt(inv.getArgument(0)));

            lenient().when(level.setBlock(any(Vector3.class), any(Block.class), anyBoolean(), anyBoolean(), any(Runnable.class)))
                    .thenAnswer(inv -> {
                        Vector3 pos = inv.getArgument(0);
                        Block block = inv.getArgument(1);
                        Runnable accepted = inv.getArgument(4);
                        if (throwBeforeWorldAccept != null) {
                            throw throwBeforeWorldAccept;
                        }
                        if (!acceptWorldWrites || pos.getFloorX() != 0 || pos.getFloorY() != 65 || pos.getFloorZ() != 0) {
                            return false;
                        }
                        if (!(block instanceof BlockComposter)) {
                            return false;
                        }
                        composterLevel = block.getDamage();
                        if (accepted != null) {
                            accepted.run();
                        }
                        if (throwAfterWorldAccept != null) {
                            throw throwAfterWorldAccept;
                        }
                        return true;
                    });

            doAnswer(inv -> {
                if (throwOnSound != null) {
                    throw throwOnSound;
                }
                sounds.add(inv.getArgument(1));
                return null;
            }).when(level).addSound(any(Vector3.class), any(Sound.class));
        }

        private BlockEntityHopper createHopper(int x, int y, int z) {
            CompoundTag nbt = new CompoundTag()
                    .putString("id", BlockEntity.HOPPER)
                    .putInt("x", x)
                    .putInt("y", y)
                    .putInt("z", z)
                    .putList(new ListTag<CompoundTag>("Items"));
            BlockEntityHopper hopper = new BlockEntityHopper(chunk, nbt);
            blockEntities.put(hopper.getId(), hopper);
            return hopper;
        }

        BlockComposter composterBlock() {
            BlockComposter composter = new BlockComposter(composterLevel);
            composter.level = level;
            composter.x = 0;
            composter.y = 65;
            composter.z = 0;
            composter.layer = 0;
            return composter;
        }

        private Block blockAt(Vector3 pos) {
            if (pos.getFloorX() == 0 && pos.getFloorY() == 65 && pos.getFloorZ() == 0) {
                return composterBlock();
            }
            Block air = Block.get(BlockID.AIR);
            air.level = level;
            air.x = pos.getFloorX();
            air.y = pos.getFloorY();
            air.z = pos.getFloorZ();
            return air;
        }

        private BlockEntity blockEntityAt(Vector3 pos) {
            int x = pos.getFloorX();
            int y = pos.getFloorY();
            int z = pos.getFloorZ();
            if (x == 0 && y == 66 && z == 0 && !source.closed) {
                return source;
            }
            if (x == 0 && y == 64 && z == 0 && !destination.closed) {
                return destination;
            }
            return null;
        }
    }
}
