package cn.nukkit.level.generator;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.Biome;
import cn.nukkit.level.biome.BiomeSelector;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.populator.impl.PopulatorCaves;
import cn.nukkit.math.NukkitRandom;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UndergroundBiomeGenerationTest {

    private static final long SEED = 0L;
    private static final int X = -4080;
    private static final int Z = 2688;

    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    private static LevelProvider provider() {
        Level level = mock(Level.class);
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        when(level.getMinBlockY()).thenReturn(-64);
        when(level.getMaxBlockY()).thenReturn(319);
        LevelProvider provider = mock(LevelProvider.class);
        when(provider.getLevel()).thenReturn(level);
        when(provider.getMinBlockY()).thenReturn(-64);
        when(provider.getMaxBlockY()).thenReturn(319);
        return provider;
    }

    @Test
    void normalKeepsTheSurfaceAboveAnUnbrokenCaveBiomeAtZero() {
        BiomeSelector selector = new BiomeSelector(NukkitRandom.seeded(SEED), SEED);
        int surface = selector.pickBiome(X, Z).getId();
        assertEquals(EnumBiome.LUSH_CAVES.biome, selector.pickUndergroundBiome(X, 32, Z));
        var generator = new Normal();
        PopChunkManager manager = new PopChunkManager(SEED, DimensionEnum.OVERWORLD::getDimensionData);
        generator.init(manager, NukkitRandom.seeded(SEED));
        LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(X >> 4, Z >> 4, provider());
        manager.setChunk(X >> 4, Z >> 4, chunk);
        generator.generateChunk(X >> 4, Z >> 4);

        assertTrue(chunk.has3dBiomes());
        assertEquals(surface, chunk.getBiomeId(0, 0));
        assertEquals(surface, chunk.getBiomeIdArray()[0] & 255);
        assertEquals(surface, chunk.getBiomeId(0, 70, 0));
        assertEquals(surface, chunk.getBiomeId(0, chunk.getHighestBlockAt(0, 0), 0));
        for (int y = -1; y <= 32; y++) {
            assertEquals(EnumBiome.LUSH_CAVES.id, chunk.getBiomeId(0, y, 0), "at y=" + y);
        }
        for (int y = -64; y < 60; y++) {
            assertEquals(selector.pickBiomeAt(X, y, Z).getId(), chunk.getBiomeId(0, y, 0), "at y=" + y);
        }
    }

    @Test
    void oldNormalKeepsLegacyBiomesAtEveryHeightEvenWith3dStorage() {
        var manager = new PopChunkManager(SEED, () -> DimensionData.LEGACY_DIMENSION);
        var generator = new OldNormal();
        generator.init(manager, NukkitRandom.seeded(SEED));
        var legacy = new BiomeSelector(NukkitRandom.seeded(SEED));
        var chunk = LevelDBChunk.getEmptyChunk(X >> 4, Z >> 4);
        manager.setChunk(X >> 4, Z >> 4, chunk);
        generator.generateChunk(X >> 4, Z >> 4);
        for (int i = 0; i < 256; i++) {
            int x = i >> 4, z = i & 15;
            int expected = legacy.pickBiome(X + x, Z + z, 0).getId();
            assertEquals(expected, chunk.getBiomeId(x, z));
            for (int y = 0; y <= 255; y++) {
                assertEquals(expected, chunk.getBiomeId(x, y, z));
            }
        }
        assertNull(legacy.pickUndergroundBiome(X, 0, Z));
        assertEquals(new BiomeSelector.Terrain(legacy.pickBiome(X, Z)), legacy.sampleTerrain(X, Z));
        var anvil = cn.nukkit.level.format.anvil.Chunk.getEmptyChunk(X >> 4, Z >> 4);
        legacy.fillBiomes(anvil, 0);
        assertArrayEquals(chunk.getBiomeIdArray(), anvil.getBiomeIdArray());
    }

    @Test
    void naturalCavesCarveBelowZeroAndUseTheLocalBiomeForTheirFloors() {
        PopChunkManager manager = new PopChunkManager(SEED, DimensionEnum.OVERWORLD::getDimensionData);
        Normal normal = new Normal();
        normal.init(manager, NukkitRandom.seeded(SEED));
        LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(200, 508, provider());
        manager.setChunk(200, 508, chunk);
        normal.generateChunk(200, 508);
        assertEquals(BlockID.DEEPSLATE, chunk.getBlockId(1, -27, 15));
        assertEquals(BlockID.DEEPSLATE, chunk.getBlockId(12, -2, 2));
        new PopulatorCaves(Normal.BEDROCK_LAYER).populate(manager, 200, 508, NukkitRandom.seeded(SEED), chunk);
        assertEquals(EnumBiome.SULFUR_CAVES.id, chunk.getBiomeId(1, -27, 15));
        assertEquals(BlockID.SULFUR, chunk.getBlockId(1, -27, 15));
        assertEquals(BlockID.AIR, chunk.getBlockId(1, -26, 15));
        assertEquals(EnumBiome.LUSH_CAVES.id, chunk.getBiomeId(12, -2, 2));
        assertEquals(BlockID.MOSS_BLOCK, chunk.getBlockId(12, -2, 2));
        assertEquals(BlockID.AIR, chunk.getBlockId(12, -1, 2));
    }

    @Test
    void caveCarverRespectsPluginBiomesWithoutGroundCover() {
        PopChunkManager manager = new PopChunkManager(SEED, DimensionEnum.OVERWORLD::getDimensionData);
        LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(-256, -256, provider());
        manager.setChunk(-256, -256, chunk);
        Biome plugin = new Biome() {
            @Override
            public String getName() {
                return "Protected terrain";
            }
        };
        plugin.setId(222);
        Biome previous = Biome.biomes[plugin.getId()];
        try {
            Biome.biomes[plugin.getId()] = plugin;
            chunk.setBiome(5, 1, plugin);
            chunk.setBiome(0, 11, EnumBiome.LUSH_CAVES.biome);
            chunk.setBlock(5, -26, 1, BlockID.DEEPSLATE);
            chunk.setBlock(0, -1, 11, BlockID.DEEPSLATE);
            new PopulatorCaves(Normal.BEDROCK_LAYER).populate(manager, -256, -256, NukkitRandom.seeded(SEED), chunk);
            assertEquals(BlockID.AIR, chunk.getBlockId(0, -1, 11));
            assertEquals(BlockID.DEEPSLATE, chunk.getBlockId(5, -26, 1));
        } finally {
            Biome.biomes[plugin.getId()] = previous;
        }
    }

    @Test
    void actualSeabedClipsCaveClimateAndLegacyStorageKeepsOnlyTheSurface() {
        BiomeSelector selector = new BiomeSelector(NukkitRandom.seeded(SEED), SEED);
        int surface = selector.pickBiome(X, Z).getId();
        LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(X >> 4, Z >> 4, provider());
        chunk.setBlock(0, 24, 0, BlockID.STONE);
        for (int y = 25; y < 64; y++) chunk.setBlock(0, y, 0, BlockID.STILL_WATER);
        chunk.setBlock(0, 64, 0, BlockID.WATER);
        selector.fillBiomes(chunk, -64);
        assertEquals(EnumBiome.LUSH_CAVES.id, chunk.getBiomeId(0, 20, 0));
        for (int y = 21; y <= 64; y++) assertEquals(surface, chunk.getBiomeId(0, y, 0));

        var legacy = cn.nukkit.level.format.anvil.Chunk.getEmptyChunk(X >> 4, Z >> 4);
        selector.fillBiomes(legacy, 0);
        assertFalse(legacy.has3dBiomes());
        assertEquals(surface, legacy.getBiomeId(0, 0, 0));
        assertEquals(surface, legacy.getBiomeId(0, 32, 0));
    }
}
