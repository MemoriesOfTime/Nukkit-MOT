package cn.nukkit.blockentity;

import cn.nukkit.MockServer;
import cn.nukkit.inventory.FurnaceInventory;
import cn.nukkit.inventory.SmeltingRecipe;
import cn.nukkit.item.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BlockEntityFurnaceTest {
    private final BlockEntityFurnace furnace = mock(BlockEntityFurnace.class);
    private final FurnaceInventory inventory = mock(FurnaceInventory.class);
    private final SmeltingRecipe recipe = mock(SmeltingRecipe.class);

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @BeforeEach
    void prepareFurnace() {
        furnace.inventory = inventory;
        Item input = Item.get(Item.COBBLESTONE);
        when(inventory.getSmelting()).thenReturn(input);
        when(furnace.matchRecipe(input)).thenReturn(recipe);
        when(recipe.getResult()).thenReturn(Item.get(Item.STONE));
        doCallRealMethod().when(furnace).onUpdate();
    }

    @Test
    void burningFurnaceReadsFuelOnlyWhenItNeedsToReignite() {
        furnace.crackledTime = 5;
        furnace.burnTime = furnace.maxTime = 1;
        Item fuel = Item.get(Item.COAL);
        when(inventory.getResult()).thenReturn(Item.AIR_ITEM);
        when(inventory.getFuel()).thenReturn(fuel);
        when(furnace.getSpeedMultiplier()).thenReturn(1);

        assertTrue(furnace.onUpdate());
        assertEquals(1, furnace.cookTime);
        assertEquals(0, furnace.burnTime);
        verify(inventory, never()).getFuel();
        verify(recipe, never()).getResult();

        assertFalse(furnace.onUpdate());
        verify(inventory).getFuel();
        verify(furnace).checkFuel(fuel);
    }

    @Test
    void fullOutputPreventsFuelUse() {
        when(inventory.getResult()).thenReturn(Item.get(Item.STONE, 0, 64));
        assertFalse(furnace.onUpdate());
        verify(inventory, never()).getFuel();
        verify(furnace, never()).checkFuel(any());
    }

    @Test
    void unusableInputDoesNotReadOutputOrFuel() {
        when(inventory.getSmelting()).thenReturn(Item.AIR_ITEM);
        assertFalse(furnace.onUpdate());
        verify(inventory, never()).getResult();
        verify(inventory, never()).getFuel();
    }
}
