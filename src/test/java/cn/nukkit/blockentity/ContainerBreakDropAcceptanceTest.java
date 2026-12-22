package cn.nukkit.blockentity;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.inventory.ChestInventory;
import cn.nukkit.item.Item;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@Isolated
class ContainerBreakDropAcceptanceTest {

    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    @Test
    void chestBreakClearsInventoryBeforePublishingWorldDrops() {
        WorldFixture world = new WorldFixture();
        BlockEntityChest chest = world.createChest(0, 64, 0);
        chest.getRealInventory().setItem(0, Item.get(Item.DIAMOND, 0, 5), false);
        chest.getRealInventory().setItem(1, Item.get(Item.EMERALD, 0, 3), false);

        List<Boolean> inventoryEmptyAtDropTime = new ArrayList<>();
        world.onDrop = (pos, item) -> inventoryEmptyAtDropTime.add(chest.getRealInventory().getContents().isEmpty());

        chest.onBreak();

        assertEquals(2, world.dropped.size());
        assertEquals(List.of(true, true), inventoryEmptyAtDropTime,
                "source inventory must already be cleared before any world drop is published");
        assertTrue(chest.getRealInventory().getContents().isEmpty());
    }

    @Test
    void recursiveBreakDuringDropCallbackDoesNotDuplicateItems() {
        WorldFixture world = new WorldFixture();
        BlockEntityChest chest = world.createChest(0, 64, 0);
        chest.getRealInventory().setItem(0, Item.get(Item.DIAMOND, 0, 4), false);

        boolean[] reentered = {false};
        world.onDrop = (pos, item) -> {
            if (!reentered[0]) {
                reentered[0] = true;
                chest.onBreak();
            }
        };

        chest.onBreak();

        assertTrue(reentered[0]);
        assertEquals(1, world.dropped.size(), "recursive onBreak must never publish a second drop");
        assertEquals(4, world.dropped.get(0).getCount());
        assertTrue(chest.getRealInventory().getContents().isEmpty());
    }

    @Test
    void exceptionDuringSecondDropNeverLeavesDroppedItemsInContainer() {
        WorldFixture world = new WorldFixture();
        BlockEntityChest chest = world.createChest(0, 64, 0);
        chest.getRealInventory().setItem(0, Item.get(Item.DIAMOND, 0, 2), false);
        chest.getRealInventory().setItem(1, Item.get(Item.GOLD_INGOT, 0, 7), false);

        int[] dropCount = {0};
        world.onDrop = (pos, item) -> {
            if (++dropCount[0] == 2) {
                throw new IllegalStateException("simulated drop failure");
            }
        };

        assertThrows(IllegalStateException.class, chest::onBreak);
        assertTrue(chest.getRealInventory().getContents().isEmpty(),
                "already-cleared container must stay empty when a drop callback throws");
    }

    @Test
    void refusedSlotClearDoesNotPublishWorldDropForRetainedItem() {
        WorldFixture world = new WorldFixture();
        BlockEntityChest chest = world.createChest(0, 64, 0);
        ChestInventory guarded = new ChestInventory(chest) {
            @Override
            public boolean clear(int index, boolean send) {
                if (index == 0) {
                    return false;
                }
                return super.clear(index, send);
            }
        };
        guarded.slots.put(0, Item.get(Item.DIAMOND, 0, 6));
        guarded.slots.put(1, Item.get(Item.IRON_INGOT, 0, 3));
        chest.inventory = guarded;

        chest.onBreak();

        assertEquals(1, world.dropped.size(), "only accepted cleared slots may be dropped");
        assertEquals(Item.IRON_INGOT, world.dropped.get(0).getId());
        assertEquals(3, world.dropped.get(0).getCount());
        assertEquals(6, guarded.getItem(0).getCount(), "refused slot remains in container without a world copy");
        assertTrue(guarded.getItem(1).isNull());
    }

    @Test
    void pairedChestBreakClosesDoubleInventoryViewersAndDropsOnlyBrokenHalf() {
        WorldFixture world = new WorldFixture();
        BlockEntityChest left = world.createChest(0, 64, 0);
        BlockEntityChest right = world.createChest(1, 64, 0);
        assertTrue(left.pairWith(right));

        left.getRealInventory().setItem(0, Item.get(Item.DIAMOND, 0, 2), false);
        right.getRealInventory().setItem(0, Item.get(Item.EMERALD, 0, 5), false);

        Player viewer = mock(Player.class);
        left.getInventory().getViewers().add(viewer);
        var doubleInv = left.doubleInventory;

        left.onBreak();

        verify(viewer).removeWindow(doubleInv);
        assertFalse(left.isPaired());
        assertFalse(right.isPaired());
        assertEquals(1, world.dropped.size());
        assertEquals(Item.DIAMOND, world.dropped.get(0).getId());
        assertEquals(2, world.dropped.get(0).getCount());
        assertTrue(left.getRealInventory().getContents().isEmpty());
        assertEquals(5, right.getRealInventory().getItem(0).getCount(),
                "surviving chest half must retain its items");
    }

    @Test
    void chestWithNullNamedTagDoesNotThrowDuringPairCheckOrBreak() {
        WorldFixture world = new WorldFixture();
        BlockEntityChest chest = world.createChest(0, 64, 0);
        chest.getRealInventory().setItem(0, Item.get(Item.APPLE, 0, 3), false);
        chest.namedTag = null;

        assertFalse(chest.isPaired());
        assertDoesNotThrow(chest::onBreak);
        assertEquals(1, world.dropped.size());
        assertEquals(3, world.dropped.get(0).getCount());
    }

    @Test
    void campfireBreakClearsInventoryBeforeDropping() {
        WorldFixture world = new WorldFixture();
        CompoundTag nbt = new CompoundTag()
                .putString("id", BlockEntity.CAMPFIRE)
                .putInt("x", 0)
                .putInt("y", 64)
                .putInt("z", 0);
        BlockEntityCampfire campfire = new BlockEntityCampfire(world.chunk, nbt);
        campfire.getInventory().setItem(0, Item.get(Item.RAW_BEEF, 0, 1), false);

        boolean[] emptyOnDrop = {false};
        world.onDrop = (pos, item) -> emptyOnDrop[0] = campfire.getInventory().getContents().isEmpty();

        campfire.onBreak();

        assertTrue(emptyOnDrop[0], "campfire inventory must be cleared before publishing drops");
        assertEquals(1, world.dropped.size());
        assertTrue(campfire.getInventory().getContents().isEmpty());
    }

    @FunctionalInterface
    private interface DropCallback {
        void onDrop(Vector3 pos, Item item);
    }

    private static final class WorldFixture {
        final Level level = mock(Level.class);
        final FullChunk chunk = mock(FullChunk.class);
        final LevelProvider provider = mock(LevelProvider.class);
        final Map<Long, BlockEntityChest> chestsByPos = new HashMap<>();
        final List<Item> dropped = new ArrayList<>();
        DropCallback onDrop = (pos, item) -> { };

        WorldFixture() {
            lenient().when(level.getServer()).thenReturn(MockServer.get());
            lenient().when(level.getChunkPlayers(anyInt(), anyInt())).thenReturn(Collections.emptyMap());
            lenient().when(level.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
            lenient().when(chunk.getProvider()).thenReturn(provider);
            lenient().when(provider.getLevel()).thenReturn(level);

            lenient().when(level.getBlock(any(Vector3.class))).thenAnswer(inv -> {
                Vector3 pos = inv.getArgument(0);
                Block chest = Block.get(BlockID.CHEST);
                chest.level = level;
                chest.x = pos.getFloorX();
                chest.y = pos.getFloorY();
                chest.z = pos.getFloorZ();
                return chest;
            });
            lenient().when(level.getBlockEntityIfLoaded(any(Vector3.class))).thenAnswer(inv -> {
                Vector3 pos = inv.getArgument(0);
                return chestsByPos.get(posKey(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ()));
            });
            doAnswer(inv -> {
                Vector3 pos = inv.getArgument(0);
                Item item = inv.getArgument(1);
                onDrop.onDrop(pos, item);
                dropped.add(item.clone());
                return null;
            }).when(level).dropItem(any(Vector3.class), any(Item.class));
        }

        BlockEntityChest createChest(int x, int y, int z) {
            CompoundTag nbt = new CompoundTag()
                    .putString("id", BlockEntity.CHEST)
                    .putInt("x", x)
                    .putInt("y", y)
                    .putInt("z", z)
                    .putList(new ListTag<CompoundTag>("Items"));
            BlockEntityChest chest = new BlockEntityChest(chunk, nbt);
            chestsByPos.put(posKey(x, y, z), chest);
            return chest;
        }

        private static long posKey(int x, int y, int z) {
            return (((long) x & 0x3FFFFFFL) << 38) | (((long) z & 0x3FFFFFFL) << 12) | (y & 0xFFFL);
        }
    }
}
