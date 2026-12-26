package cn.nukkit.block;

import cn.nukkit.item.Item;
import cn.nukkit.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BlockCopperSlabInteractionTest {

    @BeforeAll
    static void initialize() {
        Block.init();
    }

    @Test
    void waxedOxidizedSlabsAreRegisteredUnderTheirOwnIds() {
        assertRegistration(Block.WAXED_OXIDIZED_CUT_COPPER_SLAB, BlockSlabCopperCutOxidizedWaxed.class);
        assertRegistration(Block.WAXED_OXIDIZED_DOUBLE_CUT_COPPER_SLAB, BlockDoubleSlabCopperCutOxidizedWaxed.class);
    }

    @Test
    void waxedOxidizedSlabsExposeWaxedMetadata() {
        Block slab = Block.get(Block.WAXED_OXIDIZED_CUT_COPPER_SLAB);
        Block upperSlab = Block.get(Block.WAXED_OXIDIZED_CUT_COPPER_SLAB, 8);
        Block doubleSlab = Block.get(Block.WAXED_OXIDIZED_DOUBLE_CUT_COPPER_SLAB);

        assertTrue(slab.isWaxed());
        assertTrue(doubleSlab.isWaxed());
        assertEquals("Waxed Oxidized Cut Copper Slab", slab.getName());
        assertEquals("Upper Waxed Oxidized Cut Copper Slab", upperSlab.getName());
        assertEquals("Double Waxed Oxidized Cut Copper Slab", doubleSlab.getName());
        assertFalse(slab.onActivate(honeycomb(), null));
    }

    @Test
    void oxidizedSlabsCanBeWaxedAndDewaxed() {
        assertTransition(Block.OXIDIZED_CUT_COPPER_SLAB, Block.WAXED_OXIDIZED_CUT_COPPER_SLAB, honeycomb());
        assertTransition(Block.OXIDIZED_DOUBLE_CUT_COPPER_SLAB, Block.WAXED_OXIDIZED_DOUBLE_CUT_COPPER_SLAB, honeycomb());
        assertTransition(Block.WAXED_OXIDIZED_CUT_COPPER_SLAB, Block.OXIDIZED_CUT_COPPER_SLAB, axe());
        assertTransition(Block.WAXED_OXIDIZED_DOUBLE_CUT_COPPER_SLAB, Block.OXIDIZED_DOUBLE_CUT_COPPER_SLAB, axe());
    }

    private static void assertRegistration(int id, Class<? extends Block> type) {
        Block block = Block.get(id);
        assertSame(type, Block.list[id]);
        assertSame(type, block.getClass());
        assertEquals(id, block.getId());
    }

    private static void assertTransition(int sourceId, int targetId, Item item) {
        Level level = mock(Level.class);
        Block source = Block.get(sourceId, 0, level, 0, 64, 0);
        assertTrue(source.onActivate(item, null));

        ArgumentCaptor<Block> replacement = ArgumentCaptor.forClass(Block.class);
        verify(level).setBlock(eq(source), replacement.capture(), eq(true));
        assertEquals(targetId, replacement.getValue().getId());
    }

    private static Item honeycomb() {
        Item item = mock(Item.class);
        when(item.getId()).thenReturn(Item.HONEYCOMB);
        return item;
    }

    private static Item axe() {
        Item item = mock(Item.class);
        when(item.isAxe()).thenReturn(true);
        return item;
    }
}
