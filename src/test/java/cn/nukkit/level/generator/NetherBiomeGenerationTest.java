package cn.nukkit.level.generator;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.GeneratedEdits;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.populator.nether.*;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.NukkitRandom;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.stream.Stream;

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
        int chunkX = -128, chunkZ = -83;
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

    @Test
    void biomeMaterialsOnlyCoverFloorsAndCeilings() {
        PopChunkManager world = new PopChunkManager(-1L, DimensionEnum.NETHER::getDimensionData);
        Nether nether = new Nether();
        nether.init(world, NukkitRandom.seeded(-1L));
        Level level = mock(Level.class);
        when(level.getDimensionData()).thenReturn(DimensionEnum.NETHER.getDimensionData());
        when(level.getMaxBlockY()).thenReturn(127);
        LevelProvider provider = mock(LevelProvider.class);
        when(provider.getLevel()).thenReturn(level);
        when(provider.getMaxBlockY()).thenReturn(127);
        EnumSet<EnumBiome> seen = EnumSet.noneOf(EnumBiome.class);
        for (int i = 0; i < 400 && seen.size() < 5; i++) {
            int chunkX = i / 20 * 6 - 60, chunkZ = i % 20 * 6 - 60;
            EnumBiome biome = nether.pickBiome(chunkX << 4 | 8, chunkZ << 4 | 8);
            if (nether.pickBiome(chunkX << 4, chunkZ << 4) != biome || !seen.add(biome)) continue;
            world.cleanChunks(-1L);
            LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(chunkX, chunkZ, provider);
            world.setChunk(chunkX, chunkZ, chunk);
            nether.generateChunk(chunkX, chunkZ);
            int netherrack = 0, rock = 0, lava = 0;
            for (int column = 0; column < 256; column++) {
                int x = column >> 4, z = column & 15;
                assertEquals(BlockID.BEDROCK, chunk.getBlockId(x, 0, z));
                assertEquals(BlockID.BEDROCK, chunk.getBlockId(x, 127, z));
                for (int y = 5; y < 122; y++) {
                    int block = chunk.getBlockId(x, y, z);
                    if (block == BlockID.NETHERRACK) netherrack++;
                    if (block == BlockID.LAVA) lava++;
                    if (block != BlockID.AIR && block != BlockID.LAVA) rock++;
                    if (y > 32) assertNotEquals(BlockID.LAVA, block, "lava above its level");
                }
                // 顶部与底部合拢。The roof and the floor are closed.
                for (int y = 5; y < 12; y++) assertNotEquals(BlockID.AIR, chunk.getBlockId(x, y, z));
                for (int y = 118; y < 123; y++) assertNotEquals(BlockID.AIR, chunk.getBlockId(x, y, z));
            }
            assertTrue(netherrack > rock * 0.55, biome + " is " + netherrack + " of " + rock + " netherrack");
        }
        assertEquals(5, seen.size());
    }

    @Test
    void basaltDeltasLeavePlayerEditedNeighboursIntact() {
        PopChunkManager world = new PopChunkManager(951897, DimensionEnum.NETHER::getDimensionData);
        byte[] biomes = new byte[256];
        Arrays.fill(biomes, (byte) EnumBiome.BASALT_DELTAS.id);
        for (int x = -1; x <= 1; x++) {
            LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(x, 0);
            chunk.initializeBiomeColumns(biomes);
            chunk.fillSection(3, BlockID.BLACKSTONE);
            chunk.setGenerated();
            world.setChunk(x, 0, chunk);
        }
        var east = world.getChunk(1, 0);
        east.setPopulated();
        east.setBlockId(0, 63, 8, BlockID.BASALT);
        assertTrue(east.isStructureProtected());
        long protectedVersion = east.getModificationVersion();
        long westVersion = world.getChunk(-1, 0).getModificationVersion();

        EnumBiome.BASALT_DELTAS.biome.populateChunk(world, 0, 0, new ChunkRandom(world.getSeed(), 0, 0));

        assertEquals(protectedVersion, east.getModificationVersion());
        assertTrue(world.getChunk(-1, 0).getModificationVersion() > westVersion);
    }

    private static Stream<Arguments> crossBorderDecorations() {
        return Stream.of(
                Arguments.of(new PopulatorSoulsandFossils(), EnumBiome.SOUL_SAND_VALLEY, 2L),
                Arguments.of(new PopulatorBasaltPillar(), EnumBiome.SOUL_SAND_VALLEY, 108L),
                Arguments.of(new PopulatorGlowStone(), EnumBiome.HELL, 4L),
                Arguments.of(new CrimsonFungiTreePopulator(), EnumBiome.CRIMSON_FOREST, 57L),
                Arguments.of(new WarpedFungiTreePopulator(), EnumBiome.WARPED_FOREST, 57L),
                Arguments.of(new PopulatorNetherVines(false), EnumBiome.WARPED_FOREST, 1L),
                Arguments.of(new PopulatorNetherVines(true), EnumBiome.CRIMSON_FOREST, 1L)
        );
    }

    @ParameterizedTest
    @MethodSource("crossBorderDecorations")
    void decorationsOnlyCrossIntoUnprotectedChunks(Populator feature, EnumBiome biome, long seed) {
        for (boolean edited : new boolean[]{false, true}) {
            PopChunkManager world = cavern(biome, seed);
            var east = world.getChunk(1, 0);
            east.setPopulated();
            // 这个种子的化石会在此处放置骨块。The fossil seed places a bone block here.
            Runnable placeSoil = () -> east.setBlockId(0, 65, 7, BlockID.SOUL_SOIL);
            if (edited) placeSoil.run();
            else BaseFullChunk.runNaturalUpdate(placeSoil);
            assertEquals(edited, east.isStructureProtected());
            long before = east.getModificationVersion();

            BaseFullChunk.runGeneration(new GeneratedEdits(), () ->
                    feature.populate(world, 0, 0, new ChunkRandom(seed, 0, 0), world.getChunk(0, 0)));

            if (edited) {
                assertEquals(before, east.getModificationVersion());
                assertEquals(BlockID.SOUL_SOIL, east.getBlockId(0, 65, 7));
            } else {
                assertTrue(east.getModificationVersion() > before);
            }
        }
    }

    private static PopChunkManager cavern(EnumBiome biome, long seed) {
        PopChunkManager world = new PopChunkManager(seed, DimensionEnum.NETHER::getDimensionData);
        byte[] biomes = new byte[256];
        Arrays.fill(biomes, (byte) biome.id);
        int floor = switch (biome) {
            case SOUL_SAND_VALLEY -> BlockID.SOUL_SAND;
            case CRIMSON_FOREST -> BlockID.CRIMSON_NYLIUM;
            default -> BlockID.WARPED_NYLIUM;
        };
        for (int x = 0; x <= 1; x++) {
            LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(x, 0);
            chunk.initializeBiomeColumns(biomes);
            chunk.fillSection(3, floor);
            chunk.fillSection(6, BlockID.NETHERRACK);
            chunk.setGenerated();
            world.setChunk(x, 0, chunk);
        }
        return world;
    }

    @Test
    void cavernsContinueAcrossChunkBorders() {
        Nether nether = new Nether();
        nether.init(new PopChunkManager(-1L, DimensionEnum.NETHER::getDimensionData), NukkitRandom.seeded(-1L));
        NetherTerrain terrain = new NetherTerrain(NukkitRandom.seeded(-1L));
        int[] changed = new int[2];
        for (int chunkX = 0; chunkX < 12; chunkX++) {
            boolean[] west = terrain.generate(chunkX, 5, NetherSeam.NONE), east = terrain.generate(chunkX + 1, 5, NetherSeam.NONE);
            for (int i = 0; i < 16 * NetherTerrain.HEIGHT; i++) {
                if (west[(15 << 4) * NetherTerrain.HEIGHT + i] != east[i]) changed[0]++;
                if (west[(7 << 4) * NetherTerrain.HEIGHT + i] != west[(8 << 4) * NetherTerrain.HEIGHT + i]) changed[1]++;
            }
        }
        assertTrue(changed[1] > 0);
        assertTrue(changed[0] < changed[1] * 1.6, changed[0] + " changes at borders, " + changed[1] + " inside");
    }
}
