package cn.nukkit.level.generator.populator.impl.tree;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.PopChunkManager;
import cn.nukkit.level.generator.populator.impl.PopulatorBambooForest;
import cn.nukkit.math.NukkitRandom;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JungleTransitionTest {
    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    @Test
    void bambooPodzolChecksTheActualGroundAtEachEdgeOfThePatch() {
        var world = new PopChunkManager(0, () -> DimensionData.LEGACY_DIMENSION);
        var chunk = LevelDBChunk.getEmptyChunk(0, 0);
        world.setChunk(0, 0, chunk);
        chunk.setBlockId(8, 64, 8, BlockID.GRASS);
        chunk.setBlockId(8, 64, 7, BlockID.STONE);
        chunk.setBlockId(9, 64, 8, BlockID.GRASS);
        var random = mock(NukkitRandom.class);
        when(random.nextBoundedInt(16)).thenReturn(8);
        when(random.nextBoundedInt(4)).thenReturn(3);
        var bamboo = new PopulatorBambooForest();
        bamboo.setBaseAmount(1);
        bamboo.setPodzolProbability(1);
        bamboo.populate(world, 0, 0, random, chunk);
        assertEquals(BlockID.BAMBOO, chunk.getBlockId(8, 65, 8));
        assertEquals(BlockID.PODZOL, chunk.getBlockId(8, 64, 8));
        assertEquals(BlockID.AIR, chunk.getBlockId(7, 64, 8));
        assertEquals(BlockID.STONE, chunk.getBlockId(8, 64, 7));
        assertEquals(BlockID.PODZOL, chunk.getBlockId(9, 64, 8));
    }

    @Test
    void sparseJungleHasFewerTrunksWithoutGiantTreesOrBamboo() {
        var sparse = EnumBiome.JUNGLE_EDGE.biome.getPopulators();
        assertTrue(sparse.stream().anyMatch(JungleTreePopulator.class::isInstance));
        assertFalse(sparse.stream().anyMatch(JungleBigTreePopulator.class::isInstance));
        assertFalse(sparse.stream().anyMatch(PopulatorBambooForest.class::isInstance));
        assertTrue(EnumBiome.JUNGLE.biome.getPopulators().stream().anyMatch(JungleBigTreePopulator.class::isInstance));
        assertTrue(EnumBiome.BAMBOO_JUNGLE.biome.getPopulators().stream().anyMatch(PopulatorBambooForest.class::isInstance));
        int sparseTrunks = 0, denseTrunks = 0;
        for (int i = 0; i < 12; i++) {
            sparseTrunks += populateAndCount(EnumBiome.JUNGLE_EDGE, i);
            denseTrunks += populateAndCount(EnumBiome.JUNGLE, i);
        }
        assertTrue(sparseTrunks >= 12 && sparseTrunks <= 36, "sparse trunks: " + sparseTrunks);
        assertTrue(denseTrunks > sparseTrunks * 2, "dense trunks: " + denseTrunks);
    }

    private static int populateAndCount(EnumBiome biome, int seed) {
        var world = new PopChunkManager(0, () -> DimensionData.LEGACY_DIMENSION);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                world.setChunk(dx, dz, LevelDBChunk.getEmptyChunk(dx, dz));
            }
        }
        FullChunk chunk = world.getChunk(0, 0);
        for (int i = 0; i < 256; i++) {
            chunk.setBiomeId(i >> 4, i & 15, biome.id);
            chunk.setBlockId(i >> 4, 64, i & 15, BlockID.GRASS);
        }
        biome.biome.populateChunk(world, 0, 0, NukkitRandom.seeded(seed));
        int count = 0;
        for (int i = 0; i < 256; i++) {
            int block = chunk.getBlockId(i >> 4, 65, i & 15);
            if (block == BlockID.LOG) count++;
            if (biome == EnumBiome.JUNGLE_EDGE) assertNotEquals(BlockID.BAMBOO, block);
        }
        return count;
    }
}
