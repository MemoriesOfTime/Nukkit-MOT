package cn.nukkit.inventory;

import cn.nukkit.blockentity.BlockEntityChest;
import cn.nukkit.item.Item;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DoubleChestInventoryTest {
    private final DoubleChestInventory chest = new DoubleChestInventory(side(), side());

    private static BlockEntityChest side() {
        BlockEntityChest holder = mock(BlockEntityChest.class);
        when(holder.getRealInventory()).thenReturn(new ChestInventory(holder));
        return holder;
    }

    @Test
    void fastReadsAndComparatorFollowChangesOnBothSides() {
        assertEquals(0, ContainerInventory.calculateRedstone(chest));
        chest.getRightSide().setItem(0, Item.get(Item.DIAMOND), false);
        assertEquals(1, ContainerInventory.calculateRedstone(chest));
        chest.getLeftSide().setItem(26, Item.get(Item.STONE), false);
        assertSame(chest.getLeftSide().getItemFast(26), chest.getItemFast(26));
        assertSame(chest.getRightSide().getItemFast(0), chest.getItemFast(27));

        for (int slot = 0; slot < chest.getSize(); slot++) {
            chest.setItem(slot, Item.get(Item.STONE, 0, 64), false);
        }
        assertEquals(15, ContainerInventory.calculateRedstone(chest));
        assertTrue(chest.isFull());
        assertFalse(chest.isEmpty());
        assertFalse(chest.canAddItem(Item.get(Item.DIAMOND)));
        assertEquals(0, chest.getFreeSpace(Item.get(Item.DIAMOND)));
    }

    @Test
    void customChestSideCanReturnCopiesWithoutReplayingWrites() {
        BlockEntityChest holder = mock(BlockEntityChest.class);
        var right = new ChestInventory(holder) {
            int writes;

            @Override
            public Item getItemFast(int index) {
                return getItem(index);
            }

            @Override
            public boolean setItem(int index, Item item, boolean send) {
                assertEquals(1, ++writes);
                return super.setItem(index, item, send);
            }
        };
        when(holder.getRealInventory()).thenReturn(right);
        DoubleChestInventory pair = new DoubleChestInventory(side(), holder);
        right.setItemForce(0, Item.get(Item.STONE, 0, 10));
        assertEquals(0, pair.addItem(Item.get(Item.STONE)).length);
        assertEquals(11, right.getItem(0).getCount());
        assertEquals(1, right.writes);
    }

    @Test
    void decrementRechecksTheRightChestSlotWhenItsStackChanges() {
        BlockEntityChest holder = mock(BlockEntityChest.class);
        var right = new ChestInventory(holder) {
            boolean replace;

            @Override
            public boolean setItem(int index, Item item, boolean send) {
                if (replace) {
                    replace = false;
                    setItemForce(index, Item.get(Item.STONE, 0, 5));
                }
                return super.setItem(index, item, send);
            }
        };
        when(holder.getRealInventory()).thenReturn(right);
        DoubleChestInventory pair = new DoubleChestInventory(side(), holder);
        right.setItemForce(0, Item.get(Item.STONE, 0, 10));
        right.replace = true;
        pair.decreaseCount(27);
        assertEquals(4, right.getItem(0).getCount());
    }

    @Test
    void contentsOnlyIncludeOccupiedSlotsAndKeepItemsDetached() {
        assertTrue(chest.getContents().isEmpty());
        chest.setItem(0, Item.get(Item.STONE), false);
        chest.setItem(53, Item.get(Item.DIAMOND, 0, 3), false);

        Map<Integer, Item> contents = chest.getContents();
        assertEquals(Set.of(0, 53), contents.keySet());
        contents.get(53).setCount(1);
        assertEquals(3, chest.getRightSide().getItem(26).getCount());
        chest.clearAll();
        assertTrue(chest.getContents().isEmpty());
    }

    @Test
    void capacityUsesBothSidesAndRespectsItemAndInventoryStackLimits() {
        Item stone = Item.get(Item.STONE);
        chest.setMaxStackSize(16);
        assertTrue(chest.isEmpty());
        assertEquals(54 * 16, chest.getFreeSpace(stone));

        chest.setItem(53, Item.get(Item.DIAMOND_SWORD), false);
        assertFalse(chest.isEmpty());
        for (int slot = 0; slot < 53; slot++) {
            chest.setItem(slot, Item.get(Item.STONE, 0, 16), false);
        }
        assertTrue(chest.isFull());
        assertEquals(0, chest.getFreeSpace(stone));

        chest.getRightSide().setItem(0, Item.get(Item.STONE, 0, 11), false);
        assertFalse(chest.isFull());
        assertEquals(5, chest.getFreeSpace(stone));
        assertEquals(0, chest.getFreeSpace(Item.get(Item.DIAMOND)));
        chest.clear(26, false);
        assertEquals(21, chest.getFreeSpace(stone));
        assertEquals(1, chest.getFreeSpace(Item.get(Item.DIAMOND_SWORD)));
    }
}
