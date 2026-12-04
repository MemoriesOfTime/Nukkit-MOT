package cn.nukkit.entity.mob;

import cn.nukkit.block.Block;
import cn.nukkit.level.Level;
import cn.nukkit.level.Location;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.Vector3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EntityEndermanTeleportSafetyTest {

    @BeforeAll
    static void initBlocks() {
        if (Block.list == null) {
            Block.init();
        }
    }

    @Test
    void unloadedChunkReturnsNullWithoutLoadingFromDisk() {
        Level level = mock(Level.class);
        when(level.getChunkIfLoaded(-1, -2)).thenReturn(null);

        Location result = EntityEnderman.findSafeTpLocation(level, new Vector3(-1, 64, -17));

        assertNull(result);
        verify(level).getChunkIfLoaded(-1, -2);
        verify(level, never()).getChunk(anyInt(), anyInt(), anyBoolean());
    }

    @Test
    void deepslateCaveSupportsNegativeYAndRequiresThreeBlocksHeadroom() {
        Level level = mock(Level.class);
        BaseFullChunk chunk = mock(BaseFullChunk.class);
        when(level.getMinBlockY()).thenReturn(-64);
        when(level.getMaxBlockY()).thenReturn(319);
        when(level.getChunkIfLoaded(-1, -2)).thenReturn(chunk);
        when(chunk.isGenerated()).thenReturn(true);
        when(chunk.getBlockId(anyInt(), anyInt(), anyInt())).thenReturn(Block.AIR);

        // 2-block-tall cave at y=-40 (floor=-40, air=-39/-38, ceiling=-37) must be rejected for 2.9f Enderman.
        when(chunk.getBlockId(15, -40, 15)).thenReturn(Block.STONE);
        when(chunk.getBlockId(15, -37, 15)).thenReturn(Block.STONE);
        assertNull(EntityEnderman.findSafeTpLocation(level, new Vector3(-1, -37, -17)));

        // 3-block-tall cave at y=-40 (floor=-40, air=-39/-38/-37, ceiling=-36) succeeds.
        when(chunk.getBlockId(15, -37, 15)).thenReturn(Block.AIR);
        when(chunk.getBlockId(15, -36, 15)).thenReturn(Block.STONE);
        Location result = EntityEnderman.findSafeTpLocation(level, new Vector3(-1, -36, -17));
        assertNotNull(result);
        assertEquals(-0.5, result.x, 1e-6);
        assertEquals(-38.9, result.y, 1e-5);
        assertEquals(-16.5, result.z, 1e-6);
        verify(level, never()).getChunk(anyInt(), anyInt(), anyBoolean());
    }
}
