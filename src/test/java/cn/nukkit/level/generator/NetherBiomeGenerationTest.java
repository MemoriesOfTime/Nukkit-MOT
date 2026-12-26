package cn.nukkit.level.generator;

import cn.nukkit.MockServer;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.math.NukkitRandom;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NetherBiomeGenerationTest {
    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    @Test
    void closestClimatePointIncludesTheWarpedAndBasaltOffsets() {
        assertEquals(EnumBiome.HELL, Nether.selectBiome(0, 0));
        assertEquals(EnumBiome.SOUL_SAND_VALLEY, Nether.selectBiome(0, -0.5));
        assertEquals(EnumBiome.CRIMSON_FOREST, Nether.selectBiome(0.4, 0));
        assertEquals(EnumBiome.WARPED_FOREST, Nether.selectBiome(0, 0.5));
        assertEquals(EnumBiome.BASALT_DELTAS, Nether.selectBiome(-0.5, 0));
        assertEquals(EnumBiome.HELL, Nether.selectBiome(0, 0.38));
        assertEquals(EnumBiome.HELL, Nether.selectBiome(-0.27, 0));
    }

    @Test
    void adjacentNetherChunksFormContinuousRegions() {
        Nether nether = new Nether();
        nether.init(new PopChunkManager(-1L, DimensionEnum.NETHER::getDimensionData), NukkitRandom.seeded(-1L));
        int changes = 0, steps = 0;
        for (int z = -2040; z < 2048; z += 64) {
            EnumBiome previous = nether.pickBiome(-2040, z);
            for (int x = -2024; x < 2048; x += 16) {
                EnumBiome next = nether.pickBiome(x, z);
                if (next != previous) changes++;
                steps++;
                previous = next;
            }
        }
        assertTrue(changes > steps * 0.04 && changes < steps * 0.1, "changes: " + changes);
    }

    @Test
    void bothAxesReachAllFiveBiomesAndGenerationPreservesTheWholeColumn() {
        PopChunkManager world = new PopChunkManager(-1L, DimensionEnum.NETHER::getDimensionData);
        Nether nether = new Nether();
        nether.init(world, NukkitRandom.seeded(-1L));
        EnumSet<EnumBiome> found = EnumSet.noneOf(EnumBiome.class);
        for (int x = -1024; x <= 1024; x += 32) {
            for (int z = -1024; z <= 1024; z += 32) {
                found.add(nether.pickBiome(x, z));
            }
        }
        assertEquals(EnumSet.of(EnumBiome.HELL, EnumBiome.SOUL_SAND_VALLEY, EnumBiome.CRIMSON_FOREST,
                EnumBiome.WARPED_FOREST, EnumBiome.BASALT_DELTAS), found);

        Level level = mock(Level.class);
        when(level.getDimensionData()).thenReturn(DimensionEnum.NETHER.getDimensionData());
        when(level.getMaxBlockY()).thenReturn(127);
        LevelProvider provider = mock(LevelProvider.class);
        when(provider.getLevel()).thenReturn(level);
        when(provider.getMaxBlockY()).thenReturn(127);
        int chunkX = -128, chunkZ = -84;
        LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(chunkX, chunkZ, provider);
        world.setChunk(chunkX, chunkZ, chunk);
        nether.generateChunk(chunkX, chunkZ);
        assertTrue(chunk.has3dBiomes());
        assertNotEquals(chunk.getBiomeId(15, 0), chunk.getBiomeId(0, 15));
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                int expected = nether.pickBiome(chunkX * 16 + x, chunkZ * 16 + z).id;
                assertEquals(expected, chunk.getBiomeId(x, 0, z));
                assertEquals(expected, chunk.getBiomeId(x, 64, z));
                assertEquals(expected, chunk.getBiomeId(x, 127, z));
            }
        }
    }
}
