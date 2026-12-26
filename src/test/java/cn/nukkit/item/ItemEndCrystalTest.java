package cn.nukkit.item;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockObsidian;
import cn.nukkit.entity.Entity;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.BlockFace;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.*;

class ItemEndCrystalTest {
    @Test
    void occupiedSecondBlockPreventsPlacement() {
        MockServer.init();
        Level level = mock(Level.class);
        when(level.getChunk(0, 0)).thenReturn(mock(BaseFullChunk.class));
        when(level.getCollidingEntities(any())).thenReturn(new Entity[0]);
        Block target = mock(BlockObsidian.class);
        Block air = mock(Block.class);
        when(target.up()).thenReturn(air);
        when(air.getId()).thenReturn(Block.AIR);
        when(air.up()).thenReturn(Block.get(Block.STONE));

        assertFalse(new ItemEndCrystal().onActivate(level, mock(Player.class), air, target, BlockFace.UP, 0, 1, 0));
        verify(level, never()).getCollidingEntities(any());
    }
}
