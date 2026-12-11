package cn.nukkit.item;

import cn.nukkit.block.Block;
import cn.nukkit.math.SimpleAxisAlignedBB;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 垫子放置高度必须取点击方块的实际顶面，半砖等非满方块不能按邻块底部计算。
 * <p>
 * The cushion placement height must use the clicked block's real top surface; partial blocks must not use
 * the adjacent block's base.
 */
class ItemCushionPlacementTest {

    @Test
    void partialBlockUsesItsTopSurface() {
        Block target = mock(Block.class);
        when(target.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(0, 64, 0, 1, 64.5, 1));
        Block adjacent = mock(Block.class);
        when(adjacent.getY()).thenReturn(65.0);

        assertEquals(64.5, ItemCushion.getPlacementY(target, adjacent), 1.0e-9);
    }

    @Test
    void fullBlockMatchesTheAdjacentBlockBase() {
        Block target = mock(Block.class);
        when(target.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(0, 64, 0, 1, 65, 1));
        Block adjacent = mock(Block.class);
        when(adjacent.getY()).thenReturn(65.0);

        assertEquals(65.0, ItemCushion.getPlacementY(target, adjacent), 1.0e-9);
    }

    @Test
    void missingBoundsFallBackToTheAdjacentBlockBase() {
        Block target = mock(Block.class);
        Block adjacent = mock(Block.class);
        when(adjacent.getY()).thenReturn(65.0);

        assertEquals(65.0, ItemCushion.getPlacementY(target, adjacent), 1.0e-9);
    }
}
