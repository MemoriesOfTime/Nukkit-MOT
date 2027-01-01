package cn.nukkit.level.generator;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.GeneratedEdits;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.Biome;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.biome.impl.extremehills.JaggedPeaksBiome;
import cn.nukkit.level.biome.impl.iceplains.IcePlainsSpikesBiome.PopulatorIceSpikes;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.noise.vanilla.f.NoiseGeneratorOctavesF;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BiomeTransitionTest {
    private static LevelProvider provider;

    @BeforeAll
    static void setUp() {
        MockServer.init();
        var level = mock(Level.class, withSettings().stubOnly());
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        when(level.getMinBlockY()).thenReturn(-64);
        when(level.getMaxBlockY()).thenReturn(319);
        provider = mock(LevelProvider.class, withSettings().stubOnly());
        when(provider.getLevel()).thenReturn(level);
        when(provider.getMinBlockY()).thenReturn(-64);
        when(provider.getMaxBlockY()).thenReturn(319);
    }

    @Test
    void renamedGeneratorInheritsNormalTerrain() {
        Normal renamed = new Normal() {
            @Override
            public String getName() {
                return "plugin-generator";
            }
        };
        assertArrayEquals(peakHeights(new Normal()), peakHeights(renamed));
    }

    @Test
    void generatorOverridesUseTheConfiguredShapeEvenWhenTheClimatePicksTheSameBiome() {
        Normal builtIn = new Normal() {
            @Override
            public Biome pickBiome(int x, int z) {
                return EnumBiome.JAGGED_PEAKS.biome;
            }
        };
        Normal custom = new Normal() {
            private final Biome peaks = new JaggedPeaksBiome();

            @Override
            public Biome pickBiome(int x, int z) {
                return peaks;
            }
        };
        assertArrayEquals(peakHeights(custom), peakHeights(builtIn));
    }

    private static int[] peakHeights(Generator generator) {
        var world = new PopChunkManager(0, DimensionEnum.OVERWORLD::getDimensionData);
        generator.init(world, NukkitRandom.seeded(0));
        var chunk = LevelDBChunk.getEmptyChunk(-55, 102, provider);
        world.setChunk(-55, 102, chunk);
        generator.generateChunk(-55, 102);
        int[] heights = new int[256];
        for (int i = 0; i < heights.length; i++) {
            heights[i] = groundY(chunk, i >> 4, i & 15);
        }
        return heights;
    }

    @Test
    void iceFollowsTheFrozenSideOfAMixedChunk() {
        var world = new PopChunkManager(0, DimensionEnum.OVERWORLD::getDimensionData);
        var chunk = LevelDBChunk.getEmptyChunk(0, 0, provider);
        world.setChunk(0, 0, chunk);
        for (int i = 0; i < 256; i++) {
            chunk.setBiomeId(i >> 4, i & 15, i < 128 ? EnumBiome.PLAINS.id : EnumBiome.FROZEN_RIVER.id);
            chunk.setBlockId(i >> 4, 64, i & 15, BlockID.STILL_WATER);
        }
        EnumBiome.populateOverworld(world, chunk, NukkitRandom.seeded(1));
        for (int i = 0; i < 256; i++) {
            assertEquals(i < 128 ? BlockID.STILL_WATER : BlockID.ICE, chunk.getBlockId(i >> 4, 64, i & 15));
        }
    }

    @Test
    void frozenValleyCutsThroughThePlateauAndFreezes() {
        var world = new PopChunkManager(0, DimensionEnum.OVERWORLD::getDimensionData);
        var generator = new Normal();
        generator.init(world, NukkitRandom.seeded(0));
        int z = 7128;
        int ice = 0;
        for (int cx = 1; cx <= 2; cx++) {
            world.cleanChunks(0);
            for (int i = 0; i < 9; i++) {
                int x = cx - 1 + i / 3, cz = (z >> 4) + i % 3 - 1;
                world.setChunk(x, cz, LevelDBChunk.getEmptyChunk(x, cz, provider));
                generator.generateChunk(x, cz);
            }
            var chunk = world.getChunk(cx, z >> 4);
            EnumBiome.populateOverworld(world, chunk, NukkitRandom.seeded(cx));
            for (int x = 0; x < 16; x++) {
                if (chunk.getBiomeId(x, z & 15) != EnumBiome.FROZEN_RIVER.id) continue;
                if (chunk.getBlockId(x, Normal.seaHeight, z & 15) == BlockID.ICE) ice++;
            }
        }
        assertTrue(ice >= 16, "frozen river surface across two chunks: " + ice);
    }

    @Test
    void exposedFrozenBanksGetSnowAndPlainsKeepTheirOwnGrass() {
        for (boolean frozenCenter : new boolean[]{false, true}) {
            var chunk = frozenCenter ? mixedGround(EnumBiome.FROZEN_RIVER, EnumBiome.PLAINS, BlockID.GRASS)
                    : mixedGround(EnumBiome.PLAINS, EnumBiome.FROZEN_RIVER, BlockID.GRASS);
            int grass = 0;
            for (int i = 0; i < 256; i++) {
                int block = chunk.getBlockId(i >> 4, 65, i & 15);
                assertEquals((i < 128) == frozenCenter, block == BlockID.SNOW_LAYER, "column " + i);
                if (block == BlockID.TALL_GRASS) grass++;
            }
            assertTrue(grass > 0, "plains vegetation missing");
        }
    }

    @Test
    void cactiAndDeadBushesStayOnTheDesertSideOfASandyShore() {
        var chunk = mixedGround(EnumBiome.BEACH, EnumBiome.DESERT, BlockID.SAND);
        int plants = 0;
        for (int i = 0; i < 256; i++) {
            int block = chunk.getBlockId(i >> 4, 65, i & 15);
            if (i < 128) assertEquals(BlockID.AIR, block);
            if (block == BlockID.CACTUS || block == BlockID.DEAD_BUSH) plants++;
        }
        assertTrue(plants > 0, "missing desert vegetation");
    }

    @Test
    void iceSpikesGrowOnTheirOwnSideOfAMixedChunk() {
        var chunk = mixedGround(EnumBiome.PLAINS, EnumBiome.ICE_PLAINS_SPIKES, BlockID.SNOW_BLOCK);
        int spikes = 0;
        for (int i = 0; i < 256; i++) {
            // 冰刺半径最大 4 格，可以越过边界。Spikes are up to 4 blocks wide on each side and may lean over the border.
            boolean ice = chunk.getBlockId(i >> 4, 62, i & 15) == BlockID.PACKED_ICE;
            assertFalse(ice && i >> 4 < 4, "column " + i);
            if (ice) spikes++;
        }
        assertTrue(spikes > 0, "missing ice spikes");
    }

    @Test
    void iceSpikesStayConnectedToTheGround() {
        var world = new PopChunkManager(951897, DimensionEnum.OVERWORLD::getDimensionData);
        var chunk = LevelDBChunk.getEmptyChunk(0, 0, provider);
        world.setChunk(0, 0, chunk);
        for (int i = 0; i < 256; i++) {
            chunk.setBlockId(i >> 4, 64, i & 15, BlockID.SNOW_BLOCK);
        }
        new PopulatorIceSpikes().populate(world, 0, 0, new ChunkRandom(world.getSeed(), 0, 0), chunk);

        var grounded = new ArrayDeque<BlockVector3>();
        var remaining = new HashSet<BlockVector3>();
        for (int i = 0; i < 256; i++) {
            int x = i >> 4, z = i & 15;
            if (chunk.getBlockId(x, 65, z) == BlockID.PACKED_ICE) grounded.add(new BlockVector3(x, 65, z));
            int top = chunk.getHighestBlockAt(x, z, false);
            for (int y = 66; y <= top; y++) {
                if (chunk.getBlockId(x, y, z) == BlockID.PACKED_ICE) remaining.add(new BlockVector3(x, y, z));
            }
        }
        assertFalse(remaining.isEmpty());
        while (!grounded.isEmpty()) {
            BlockVector3 block = grounded.remove();
            for (BlockFace face : BlockFace.values()) {
                BlockVector3 next = block.getSide(face);
                if (remaining.remove(next)) grounded.add(next);
            }
        }
        assertTrue(remaining.isEmpty(), () -> "Detached ice: " + remaining);
    }

    // 首根冰刺分别是宽冰刺和高冰刺，均落在东边界。The first spike is wide or tall, both on the east edge.
    @ParameterizedTest
    @CsvSource({"9, 9", "533, 4"})
    void iceSpikesOnlyCrossIntoUnprotectedChunks(long seed, int z) {
        for (boolean edited : new boolean[]{false, true}) {
            var world = new PopChunkManager(seed, DimensionEnum.OVERWORLD::getDimensionData);
            var center = LevelDBChunk.getEmptyChunk(0, 0, provider);
            var east = LevelDBChunk.getEmptyChunk(1, 0, provider);
            world.setChunk(0, 0, center);
            world.setChunk(1, 0, east);
            center.setBlockId(15, 64, z, BlockID.SNOW_BLOCK);
            east.setPopulated();
            if (edited) east.setBlockId(0, 65, z, BlockID.DIAMOND_BLOCK);
            long before = east.getModificationVersion();

            BaseFullChunk.runGeneration(new GeneratedEdits(), () ->
                    new PopulatorIceSpikes().populate(world, 0, 0, new ChunkRandom(seed, 0, 0), center));

            assertEquals(BlockID.PACKED_ICE, center.getBlockId(15, 65, z));
            assertEquals(edited ? BlockID.DIAMOND_BLOCK : BlockID.PACKED_ICE, east.getBlockId(0, 65, z));
            if (edited) assertEquals(before, east.getModificationVersion());
        }
    }

    private static FullChunk mixedGround(EnumBiome center, EnumBiome side, int ground) {
        var world = new PopChunkManager(0, DimensionEnum.OVERWORLD::getDimensionData);
        var chunk = LevelDBChunk.getEmptyChunk(0, 0, provider);
        world.setChunk(0, 0, chunk);
        for (int i = 0; i < 256; i++) {
            chunk.setBiomeId(i >> 4, i & 15, i < 128 ? center.id : side.id);
            chunk.setBlockId(i >> 4, 64, i & 15, ground);
        }
        EnumBiome.populateOverworld(world, chunk, NukkitRandom.seeded(1));
        return chunk;
    }

    @Test
    void mixedChunksUseBothTreeSpeciesWithoutRepeatingPluginPopulators() {
        var center = EnumBiome.CHERRY_GROVE.biome;
        var side = EnumBiome.DAPPLED_FOREST.biome;
        Populator primary = mock(Populator.class), secondary = mock(Populator.class);
        center.addPopulator(primary);
        side.addPopulator(secondary);
        try {
            checkMixedChunk(new Normal());
            verify(primary, times(16)).populate(any(), anyInt(), anyInt(), any(), any());
            verifyNoInteractions(secondary);
        } finally {
            center.getPopulators().remove(primary);
            side.getPopulators().remove(secondary);
        }
    }

    private static void checkMixedChunk(Generator generator) {
        var world = new PopChunkManager(0, DimensionEnum.OVERWORLD::getDimensionData);
        generator.init(world, NukkitRandom.seeded(0));
        generator.structurePopulators.clear();
        int cherries = 0, poplars = 0;
        for (int cx = -8; cx < 8; cx++) {
            world.cleanChunks(0);
            for (int i = 0; i < 9; i++) {
                int x = cx - 1 + i / 3, z = i % 3 - 1;
                world.setChunk(x, z, LevelDBChunk.getEmptyChunk(x, z, provider));
            }
            var chunk = world.getChunk(cx, 0);
            for (int i = 0; i < 256; i++) {
                chunk.setBiomeId(i >> 4, i & 15, i < 128 ? EnumBiome.CHERRY_GROVE.id : EnumBiome.DAPPLED_FOREST.id);
                chunk.setBlockId(i >> 4, 64, i & 15, BlockID.GRASS);
            }
            generator.populateChunk(cx, 0);
            for (int i = 0; i < 256; i++) {
                int block = chunk.getBlockId(i >> 4, 65, i & 15);
                assertNotEquals(i < 128 ? BlockID.POPLAR_LOG : BlockID.CHERRY_LOG, block);
                if (block == BlockID.CHERRY_LOG) cherries++;
                if (block == BlockID.POPLAR_LOG) poplars++;
            }
        }
        assertTrue(cherries > 0 && poplars > 0, "cherries: " + cherries + ", poplars: " + poplars);
    }

    @Test
    void coastAndMountainBandsUseTheActualTerrainHeight() {
        var world = new PopChunkManager(0, DimensionEnum.OVERWORLD::getDimensionData);
        var generator = new Normal();
        generator.init(world, NukkitRandom.seeded(0));
        int[] samples = {-876, -760, -664, -600, -488, -407};
        var expected = List.of(EnumBiome.COLD_OCEAN, EnumBiome.STONE_BEACH, EnumBiome.SNOWY_SLOPES,
                EnumBiome.FROZEN_PEAKS, EnumBiome.MEADOW, EnumBiome.GROVE);
        int[] heights = new int[samples.length];
        int z = 7128;
        for (int i = 0; i < samples.length; i++) {
            int x = samples[i];
            world.cleanChunks(0);
            var chunk = LevelDBChunk.getEmptyChunk(x >> 4, z >> 4, provider);
            world.setChunk(x >> 4, z >> 4, chunk);
            generator.generateChunk(x >> 4, z >> 4);
            heights[i] = groundY(chunk, x & 15, z & 15);
            assertEquals(expected.get(i).id, chunk.getBiomeId(x & 15, heights[i], z & 15));
        }
        assertTrue(heights[0] < Normal.seaHeight);
        assertTrue(Math.abs(heights[1] - Normal.seaHeight) <= 10);
        assertTrue(heights[3] > 128);
        for (int i : new int[]{2, 4, 5}) {
            assertTrue(heights[1] < heights[i] && heights[i] < heights[3], expected.get(i).name());
        }
    }

    @Test
    void landAndRiverBedsHaveGentleTransitionsAcrossBiomeAndChunkEdges() {
        checkTransect(true);
        checkTransect(false);
    }

    @Test
    void adjacentChunksDoNotFormSheerStepsOnTheSameSlope() {
        Normal normal = new Normal();
        long seed = 1797687531610L;
        normal.init(new PopChunkManager(seed, DimensionEnum.OVERWORLD::getDimensionData), NukkitRandom.seeded(seed));
        int[][] edges = {{598, 278, 1}, {594, 518, 0}, {605, 555, 0}, {636, 255, 0}, {634, 551, 1}, {611, 526, 0}};
        for (int[] edge : edges) {
            int x = edge[0], z = edge[1], dx = edge[2], dz = 1 - dx;
            FullChunk next = generate(normal, x + dx, z + dz);
            FullChunk previous = generate(normal, x, z);
            for (int i = 0; i < 16; i++) {
                int before = groundY(previous, dx * 15 + dz * i, dz * 15 + dx * i);
                int after = groundY(next, dz * i, dx * i);
                // 天然峭壁在接缝两侧同样陡，只有接缝处独有的落差才是缺陷。
                // A natural cliff is just as steep on either side. Only a drop found at the seam alone is a defect.
                int slope = Math.max(Math.abs(before - groundY(previous, dx * 14 + dz * i, dz * 14 + dx * i)),
                        Math.abs(after - groundY(next, dx + dz * i, dz + dx * i)));
                assertTrue(Math.abs(before - after) <= Math.max(6, slope * 3 / 2),
                        "chunk " + x + ", " + z + " at " + i + " jumps from " + before + " to " + after);
            }
        }
    }

    @Test
    void terrainRemainsSolidAtLargePositiveAndNegativeCoordinates() {
        Normal normal = new Normal();
        long seed = 1797687531610L;
        normal.init(new PopChunkManager(seed, DimensionEnum.OVERWORLD::getDimensionData), NukkitRandom.seeded(seed));
        for (int x : new int[]{-1800000, 1800000}) {
            FullChunk chunk = generate(normal, x, -1799999);
            for (int i = 0; i < 256; i++) {
                int y = groundY(chunk, i >> 4, i & 15);
                assertTrue(y > 16 && y < 240, "chunk " + x + " column " + i + " has ground at " + y);
            }
        }
    }

    @Test
    void pluginDepthNoiseStillReceivesTheWholeGridInWorldCoordinates() {
        Normal normal = new Normal();
        normal.init(new PopChunkManager(0, DimensionEnum.OVERWORLD::getDimensionData), NukkitRandom.seeded(0));
        var noise = new NoiseGeneratorOctavesF(NukkitRandom.seeded(0), 1) {
            private int calls;

            @Override
            public float[] generateNoiseOctaves(float[] noiseArray, int xOffset, int zOffset, int xSize, int zSize,
                                                float xScale, float zScale, float unused) {
                assertEquals(5, xSize);
                assertEquals(5, zSize);
                assertEquals(-7200000, xOffset);
                assertEquals(400, zOffset);
                if (calls++ == 0) {
                    return new float[25];
                }
                float[] raised = new float[25];
                Arrays.fill(raised, 8000f);
                return raised;
            }
        };
        normal.depthNoise = noise;
        FullChunk low = generate(normal, -1800000, 100);
        FullChunk high = generate(normal, -1800000, 100);
        assertTrue(groundY(high, 8, 8) > groundY(low, 8, 8));
    }

    private static FullChunk generate(Normal normal, int x, int z) {
        var world = (PopChunkManager) normal.getChunkManager();
        world.cleanChunks(world.getSeed());
        var chunk = LevelDBChunk.getEmptyChunk(x, z, provider);
        world.setChunk(x, z, chunk);
        normal.generateChunk(x, z);
        return chunk;
    }

    private static void checkTransect(boolean east) {
        var generator = new Normal();
        var world = new PopChunkManager(0, DimensionEnum.OVERWORLD::getDimensionData);
        generator.init(world, NukkitRandom.seeded(0));
        int[] lastId = new int[16], lastY = new int[16];
        int changes = 0, totalStep = 0, wetRiver = 0;
        for (int pos = -32; pos < 32; pos++) {
            int cx = east ? pos : 0, cz = east ? 0 : pos;
            world.cleanChunks(0);
            var chunk = LevelDBChunk.getEmptyChunk(cx, cz, provider);
            world.setChunk(cx, cz, chunk);
            generator.generateChunk(cx, cz);
            for (int i = 0; i < 256; i++) {
                int line = i & 15;
                int x = east ? i >> 4 : line, z = east ? line : i >> 4;
                int id = chunk.getBiomeId(x, z);
                int y = groundY(chunk, x, z);
                if ((pos != -32 || i >= 16) && id != lastId[line]) {
                    changes++;
                    totalStep += Math.abs(y - lastY[line]);
                }
                if (id == EnumBiome.RIVER.id && y < Normal.seaHeight) wetRiver++;
                lastId[line] = id;
                lastY[line] = y;
            }
        }
        assertTrue(changes >= 50, "expected a mixed transect, got " + changes + " boundaries");
        assertTrue(wetRiver >= 64, "river bed must remain below water");
        assertTrue(totalStep <= changes, "mean height step at biome edges: " + (double) totalStep / changes);
    }

    private static int groundY(FullChunk chunk, int x, int z) {
        int y = chunk.getHighestBlockAt(x, z, false);
        while (chunk.getBlockId(x, y, z) == BlockID.STILL_WATER || chunk.getBlockId(x, y, z) == BlockID.WATER) {
            y--;
        }
        return y;
    }
}
