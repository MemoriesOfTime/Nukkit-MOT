package cn.nukkit.level.format.leveldb.structure;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.LevelProvider;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChunkSectionFillTest {
    private static LevelProvider provider;

    @BeforeAll
    static void init() {
        MockServer.init();
        Level level = mock(Level.class);
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        when(level.getMinBlockY()).thenReturn(-64);
        when(level.getMaxBlockY()).thenReturn(319);
        provider = mock(LevelProvider.class);
        when(provider.getLevel()).thenReturn(level);
    }

    @Test
    void fillingCoversExactlyOneSectionAndStaysEditable() {
        LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(0, 0, provider);
        chunk.setBlock(3, -20, 4, BlockID.STONE, 1);
        chunk.fillSection(-2, BlockID.DEEPSLATE);
        for (int i = 0; i < 256; i++) {
            assertEquals(BlockID.AIR, chunk.getBlockId(i >> 4, -33, i & 15));
            for (int y = -32; y < -16; y++) assertEquals(BlockID.DEEPSLATE, chunk.getBlockId(i >> 4, y, i & 15));
            assertEquals(BlockID.AIR, chunk.getBlockId(i >> 4, -16, i & 15));
        }
        assertEquals(0, chunk.getBlockData(3, -20, 4));

        chunk.setBlock(3, -20, 4, BlockID.STONE, 1);
        assertEquals(BlockID.STONE, chunk.getBlockId(3, -20, 4));
        assertEquals(1, chunk.getBlockData(3, -20, 4));
        assertEquals(BlockID.DEEPSLATE, chunk.getBlockId(3, -21, 4));
        assertTrue(chunk.hasChanged());
        assertTrue(chunk.isSubChunksDirty());
    }

    @Test
    void copiesTakenBeforeKeepTheirBlocks() {
        LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(0, 0, provider);
        chunk.setBlockId(5, 40, 5, BlockID.DIAMOND_ORE);
        LevelDBChunk copy = (LevelDBChunk) chunk.clone();
        chunk.fillSection(2, BlockID.STONE);
        assertEquals(BlockID.DIAMOND_ORE, copy.getBlockId(5, 40, 5));
        assertEquals(BlockID.AIR, copy.getBlockId(6, 40, 5));
        assertEquals(BlockID.STONE, chunk.getBlockId(5, 40, 5));
    }

    @Test
    void populatedChunksKeepRecordingEdits() {
        LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(0, 0, provider);
        chunk.setPopulated();
        assertFalse(chunk.isStructureProtected());
        chunk.fillSection(4, BlockID.STONE);
        assertEquals(BlockID.STONE, chunk.getBlockId(15, 79, 15));
        assertTrue(chunk.isStructureProtected());
    }
}
