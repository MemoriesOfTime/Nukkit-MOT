package cn.nukkit.block;

import cn.nukkit.MockServer;
import cn.nukkit.level.Level;
import cn.nukkit.math.Vector3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 苍白橡树树叶与树苗的随机刻、衰减、掉落和状态位布局。
 * <p>
 * Random ticking, decay, drops and state bit layout for pale oak leaves and saplings.
 */
class PaleOakIntegrationTest {

    @BeforeAll
    static void initialize() {
        MockServer.init();
        Block.init();
    }

    @Test
    void randomTickWritesThePaletteAgeAndAcceptsLegacySaplings() {
        Level level = mock(Level.class);
        when(level.getFullLight(any(Vector3.class))).thenReturn(15);
        BlockSaplingPaleOak sapling = new BlockSaplingPaleOak();
        sapling.setLevel(level);
        assertFalse(sapling.isAged());
        sapling.onUpdate(Level.BLOCK_UPDATE_RANDOM);
        verify(level).setBlock(sapling, sapling, true);
        assertEquals(1, sapling.getDamage());
        assertTrue(new BlockSaplingPaleOak(1).isAged());

        BlockSaplingPaleOak legacy = new BlockSaplingPaleOak(BlockSapling.AGED_BIT);
        assertTrue(legacy.isAged());
        legacy.setAged(false);
        assertEquals(0, legacy.getDamage());
    }

    @Test
    void leafStateBitsFollowThePaletteLayout() {
        for (int meta = 0; meta < 4; meta++) {
            BlockLeavesPaleOak leaves = new BlockLeavesPaleOak(meta);
            assertEquals((meta & 2) != 0, leaves.isPersistent(), "persistent meta " + meta);
            assertEquals((meta & 1) != 0, leaves.isCheckDecay(), "update meta " + meta);
        }
    }

    @Test
    void persistentAndDecaySettersUsePaleOakBits() {
        BlockLeaves leaves = new BlockLeavesPaleOak(0);
        leaves.setPersistent(true);
        assertEquals(BlockLeavesPaleOak.PERSISTENT_BIT | BlockLeavesPaleOak.UPDATE_BIT, leaves.getDamage());
        assertTrue(leaves.isPersistent());
        assertTrue(leaves.isCheckDecay());

        leaves.setCheckDecay(false);
        assertFalse(leaves.isCheckDecay());
        assertEquals(BlockLeavesPaleOak.PERSISTENT_BIT, leaves.getDamage());
    }

    @Test
    void paleOakStateBitsDoNotSelectJungleDropRates() {
        assertTrue(new BlockLeaves(BlockLeaves.JUNGLE).isJungle());
        for (int meta = 0; meta < 4; meta++) {
            assertFalse(new BlockLeavesPaleOak(meta).isJungle(), "pale oak meta " + meta);
        }
    }

    @Test
    void randomTickAndDecayLookupIncludePaleOak() {
        assertTrue(Level.isRandomTickBlock(BlockID.PALE_OAK_LEAVES));
        assertTrue(Level.isRandomTickBlock(BlockID.PALE_OAK_SAPLING));

        BlockLeaves leaves = new BlockLeavesPaleOak();
        assertTrue(leaves.isLeaves(BlockID.PALE_OAK_LEAVES));
        assertTrue(leaves.isLog(BlockID.PALE_OAK_LOG, 0));
        assertTrue(leaves.isLog(BlockID.PALE_OAK_WOOD, 0));
        assertTrue(leaves.isLog(BlockID.STRIPPED_PALE_OAK_LOG, 0));
        assertTrue(leaves.isLog(BlockID.STRIPPED_PALE_OAK_WOOD, 0));
        assertFalse(leaves.isLog(BlockID.PALE_OAK_PLANKS, 0));
    }
}
