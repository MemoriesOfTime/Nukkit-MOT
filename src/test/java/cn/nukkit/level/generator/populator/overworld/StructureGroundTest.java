package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.block.BlockTypes;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StructureGroundTest {
    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    @Test
    void outpostSupportsCrossRootsAirAndWaterButStopAtMud() {
        var chunk = LevelDBChunk.getEmptyChunk(650, -628);
        chunk.setBlock(4, 68, 7, BlockID.PLANKS, 1);
        chunk.setBlockId(4, 67, 7, BlockID.MANGROVE_ROOTS);
        chunk.setBlockId(4, 65, 7, BlockID.STILL_WATER);
        chunk.setBlockId(4, 64, 7, BlockID.MUD);

        PopulatorPillagerOutpost.fillBase(chunk, 68, 4, 7, 1, 1);

        for (int y = 65; y <= 68; y++) {
            assertEquals(BlockID.PLANKS, chunk.getBlockId(4, y, 7));
            assertEquals(1, chunk.getBlockData(4, y, 7));
        }
        assertEquals(BlockID.MUD, chunk.getBlockId(4, 64, 7));
        assertEquals(BlockID.AIR, chunk.getBlockId(4, 63, 7));
    }

    @Test
    void structuresRecognizeModernTreeBlocksAndKeepIndependentFilters() {
        assertEquals(Block.MAX_BLOCK_ID, BlockTypes.isPlant.length);
        assertEquals(Block.MAX_BLOCK_ID, BlockTypes.isPlantOrFluid.length);
        assertEquals(Block.MAX_BLOCK_ID, PopulatorShipwreck.FILTER.length);
        assertNotSame(BlockTypes.isPlantOrFluid, PopulatorShipwreck.FILTER);
        for (int id : new int[]{BlockID.LEAVES, BlockID.MANGROVE_ROOTS, BlockID.CHERRY_LEAVES,
                BlockID.PALE_OAK_LOG, BlockID.ORANGE_POPLAR_LEAVES}) {
            assertTrue(BlockTypes.isPlant[id]);
            assertTrue(BlockTypes.isPlantOrFluid[id]);
            assertTrue(PopulatorShipwreck.FILTER[id]);
        }
        assertFalse(BlockTypes.isPlant[BlockID.STILL_WATER]);
        assertTrue(BlockTypes.isPlantOrFluid[BlockID.STILL_WATER]);
        assertFalse(BlockTypes.isPlantOrFluid[BlockID.MUDDY_MANGROVE_ROOTS]);
    }
}
