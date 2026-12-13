package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemAxeDiamond;
import cn.nukkit.item.ItemHoneycomb;
import cn.nukkit.level.Level;
import cn.nukkit.network.protocol.LevelEventPacket;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WaxedCopperSlabBehaviorTest {

    @BeforeAll
    static void initBlocks() {
        Block.init();
    }

    @Test
    void waxedSlabsReportWaxedAndAccurateCopperAges() {
        assertWaxed(new BlockSlabCopperCutWaxed(), 0, BlockID.CUT_COPPER_SLAB);
        assertWaxed(new BlockSlabCopperCutExposedWaxed(), 1, BlockID.EXPOSED_CUT_COPPER_SLAB);
        assertWaxed(new BlockSlabCopperCutWeatheredWaxed(), 2, BlockID.WEATHERED_CUT_COPPER_SLAB);
        assertWaxed(new BlockSlabCopperCutOxidizedWaxed(), 3, BlockID.OXIDIZED_CUT_COPPER_SLAB);

        assertWaxed(new BlockDoubleSlabCopperCutWaxed(), 0, BlockID.DOUBLE_CUT_COPPER_SLAB);
        assertWaxed(new BlockDoubleSlabCopperCutExposedWaxed(), 1, BlockID.EXPOSED_DOUBLE_CUT_COPPER_SLAB);
        assertWaxed(new BlockDoubleSlabCopperCutWeatheredWaxed(), 2, BlockID.WEATHERED_DOUBLE_CUT_COPPER_SLAB);
        assertWaxed(new BlockDoubleSlabCopperCutOxidizedWaxed(), 3, BlockID.OXIDIZED_DOUBLE_CUT_COPPER_SLAB);
    }

    @Test
    void axeDewaxesWaxedCutCopperSlabWithoutUnsupportedOperationException() {
        BlockSlabCopperCutWaxed[] singleSlabs = {
            new BlockSlabCopperCutWaxed(8),
        };
        Block[] allWaxed = {
            singleSlabs[0],
            new BlockSlabCopperCutExposedWaxed(8),
            new BlockSlabCopperCutWeatheredWaxed(8),
            new BlockSlabCopperCutOxidizedWaxed(8),
            new BlockDoubleSlabCopperCutWaxed(0),
            new BlockDoubleSlabCopperCutExposedWaxed(0),
            new BlockDoubleSlabCopperCutWeatheredWaxed(0),
            new BlockDoubleSlabCopperCutOxidizedWaxed(0),
        };
        int[] expectedDewaxedIds = {
            BlockID.CUT_COPPER_SLAB,
            BlockID.EXPOSED_CUT_COPPER_SLAB,
            BlockID.WEATHERED_CUT_COPPER_SLAB,
            BlockID.OXIDIZED_CUT_COPPER_SLAB,
            BlockID.DOUBLE_CUT_COPPER_SLAB,
            BlockID.EXPOSED_DOUBLE_CUT_COPPER_SLAB,
            BlockID.WEATHERED_DOUBLE_CUT_COPPER_SLAB,
            BlockID.OXIDIZED_DOUBLE_CUT_COPPER_SLAB,
        };

        for (int i = 0; i < allWaxed.length; i++) {
            Block slab = allWaxed[i];
            Level level = mock(Level.class);
            Player player = mock(Player.class);
            when(player.isCreative()).thenReturn(false);
            slab.level = level;
            slab.setComponents(10, 64, 10);

            Item axe = new ItemAxeDiamond();
            assertTrue(slab.onActivate(axe, player), "Axe must dewax " + slab.getClass().getSimpleName());

            ArgumentCaptor<Block> placed = ArgumentCaptor.forClass(Block.class);
            verify(level).addLevelEvent(eq(slab), eq(LevelEventPacket.EVENT_PARTICLE_WAX_OFF));
            verify(level).setBlock(eq(slab), placed.capture(), eq(true));
            assertEquals(expectedDewaxedIds[i], placed.getValue().getId());
            assertEquals(slab.getDamage(), placed.getValue().getDamage());
        }
    }

    @Test
    void honeycombDoesNotRewaxOrConsumeOnWaxedSlabsAndRandomTickIsNoOp() {
        Block[] allWaxed = {
            new BlockSlabCopperCutWaxed(),
            new BlockSlabCopperCutExposedWaxed(),
            new BlockSlabCopperCutWeatheredWaxed(),
            new BlockSlabCopperCutOxidizedWaxed(),
            new BlockDoubleSlabCopperCutWaxed(),
            new BlockDoubleSlabCopperCutExposedWaxed(),
            new BlockDoubleSlabCopperCutWeatheredWaxed(),
            new BlockDoubleSlabCopperCutOxidizedWaxed(),
        };

        for (Block slab : allWaxed) {
            Level level = mock(Level.class);
            Player player = mock(Player.class);
            when(player.isCreative()).thenReturn(false);
            slab.level = level;
            slab.setComponents(5, 64, 5);

            Item honeycomb = new ItemHoneycomb();
            honeycomb.setCount(4);
            assertFalse(slab.onActivate(honeycomb, player));
            assertEquals(4, honeycomb.getCount());
            verify(level, never()).setBlock(any(), any(), eq(true));

            assertEquals(0, slab.onUpdate(Level.BLOCK_UPDATE_RANDOM));
            verify(level, never()).getBlock(any());
        }
    }

    private static void assertWaxed(CopperBehavior slab, int expectedAge, int expectedDewaxedId) {
        assertTrue(slab.isWaxed(), slab.getClass().getSimpleName() + " must be waxed");
        assertEquals(expectedAge, slab.getCopperAge(), slab.getClass().getSimpleName() + " age");
        assertEquals(expectedDewaxedId, slab.getDewaxedBlockId(), slab.getClass().getSimpleName() + " dewaxed id");
    }
}
