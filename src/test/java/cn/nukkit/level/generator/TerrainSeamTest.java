package cn.nukkit.level.generator;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.biome.type.WateryBiome;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.math.NukkitRandom;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/**
 * 旧地形探索过的区块旁边，新区块必须平缓衔接，且旧区块保持原样。
 * <p>
 * New chunks have to join chunks explored with an older terrain smoothly and leave those as they are.
 */
class TerrainSeamTest {
    private static final long SEED = 951897;
    // 该处的新地形约为 Y 70 的平原。The new terrain here is a plain at about Y 70.
    private static final int X = 45, Z = 52;

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    /** 区块常驻内存的世界。<p>A world that keeps its chunks in memory. */
    private static final class World extends SimpleChunkManager {
        private final Map<Long, BaseFullChunk> chunks = new HashMap<>();
        private final LevelProvider provider = mock(LevelProvider.class);
        private final Generator generator;
        private final DimensionEnum dimension;

        World(Generator generator, DimensionEnum dimension) {
            super(SEED);
            this.generator = generator;
            this.dimension = dimension;
            Level level = mock(Level.class);
            when(level.getDimensionData()).thenReturn(dimension.getDimensionData());
            when(level.getMinBlockY()).thenReturn(getMinBlockY());
            when(level.getMaxBlockY()).thenReturn(getMaxBlockY());
            when(provider.getLevel()).thenReturn(level);
            when(provider.getMinBlockY()).thenReturn(getMinBlockY());
            when(provider.getMaxBlockY()).thenReturn(getMaxBlockY());
            when(provider.getLoadedChunk(anyInt(), anyInt())).thenAnswer(call ->
                    getChunk(call.getArgument(0), call.getArgument(1)));
            generator.init(this, NukkitRandom.seeded(SEED));
        }

        static World overworld() {
            return new World(new Normal(), DimensionEnum.OVERWORLD);
        }

        BaseFullChunk generate(int x, int z) {
            LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(x, z, provider);
            setChunk(x, z, chunk);
            generator.generateChunk(x, z);
            chunk.setGenerated();
            return chunk;
        }

        /** 旧版本留下的平坦高地。<p>A flat plateau left behind by an older release. */
        BaseFullChunk explored(int x, int z, int height, EnumBiome biome) {
            LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(x, z, provider);
            for (int i = 0; i < 256; i++) {
                for (int y = 0; y <= height; y++) chunk.setBlockId(i >> 4, y, i & 15, y < height ? BlockID.STONE : BlockID.GRASS);
            }
            byte[] biomes = new byte[256];
            Arrays.fill(biomes, (byte) biome.id);
            chunk.initializeBiomeColumns(biomes);
            chunk.setGenerated();
            setChunk(x, z, chunk);
            return chunk;
        }

        int groundAt(int x, int z) {
            BaseFullChunk chunk = getChunk(x >> 4, z >> 4);
            int y = chunk.getHighestBlockAt(x & 15, z & 15, false);
            while (chunk.getBlockId(x & 15, y, z & 15) == BlockID.STILL_WATER || chunk.getBlockId(x & 15, y, z & 15) == BlockID.SNOW_LAYER) y--;
            return y;
        }

        @Override
        public BaseFullChunk getChunk(int x, int z) {
            return chunks.get(Level.chunkHash(x, z));
        }

        @Override
        public void setChunk(int x, int z, BaseFullChunk chunk) {
            chunks.put(Level.chunkHash(x, z), chunk);
        }

        @Override
        public int getMinBlockY() {
            return dimension.getDimensionData().getMinHeight();
        }

        @Override
        public int getMaxBlockY() {
            return dimension.getDimensionData().getMaxHeight();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {40, 72, 130})
    void newChunksStartAtTheGroundOfAnExploredChunkAndLevelOut(int height) {
        World world = World.overworld(), untouched = World.overworld();
        for (int z = -7; z <= 7; z++) world.explored(X, Z + z, height, EnumBiome.DESERT);
        for (int x = 1; x <= 7; x++) world.generate(X + x, Z);
        untouched.generate(X + 7, Z);

        int edge = X + 1 << 4;
        double previous = height;
        for (int x = edge; x < edge + 112; x++) {
            // 取整列平均，个别洞口不算断层。Averages along the border, so the odd cave entrance does not count as a fault.
            double ground = 0;
            for (int z = 0; z < 16; z++) {
                int blockZ = Z << 4 | z;
                ground += world.groundAt(x, blockZ) / 16.0;
                if (x > edge + 96) assertEquals(untouched.groundAt(x, blockZ), world.groundAt(x, blockZ), "far away nothing changes");
            }
            assertTrue(Math.abs(ground - previous) <= (x == edge ? 1 : 3), previous + " to " + ground + " at " + x);
            previous = ground;
        }
    }

    @Test
    void biomesReachOutOfAnExploredChunkInsteadOfEndingAtItsBorder() {
        World world = World.overworld();
        for (int z = -2; z <= 2; z++) world.explored(X, Z + z, 72, EnumBiome.CHERRY_GROVE);
        int[] reach = new int[16];
        for (int x = 1; x <= 4; x++) {
            BaseFullChunk chunk = world.generate(X + x, Z);
            for (int i = 0; i < 256; i++) if (chunk.getBiomeId(i >> 4, i & 15) == EnumBiome.CHERRY_GROVE.id) reach[i & 15]++;
        }
        for (int blocks : reach) assertTrue(blocks > 4 && blocks < 50, "reaches " + blocks + " blocks");
        assertTrue(Arrays.stream(reach).distinct().count() > 2, "the new border is not straight either");
    }

    @Test
    void oceansStayUnderWaterAndLandStaysDryNextToExploredChunks() {
        World world = World.overworld();
        for (int z = -7; z <= 7; z++) world.explored(X, Z + z, 35, EnumBiome.DEEP_OCEAN);
        for (int x = 1; x <= 6; x++) {
            BaseFullChunk chunk = world.generate(X + x, Z);
            for (int i = 0; i < 256; i++) {
                int ground = world.groundAt(X + x << 4 | i >> 4, Z << 4 | i & 15);
                boolean ocean = EnumBiome.isOcean(chunk.getBiomeId(i >> 4, i & 15));
                if (ocean) assertTrue(ground < Normal.seaHeight, "ocean at Y " + ground);
                if (ground < Normal.seaHeight - 5) assertTrue(ocean || EnumBiome.getBiome(chunk.getBiomeId(i >> 4, i & 15))
                        instanceof WateryBiome, "land " + (Normal.seaHeight - ground) + " blocks under water");
            }
        }
    }

    @Test
    void chunksOfTheCurrentTerrainDoNotCountAsExplored() {
        World world = World.overworld(), alone = World.overworld();
        BaseFullChunk first = world.generate(X, Z);
        assertEquals(Normal.TERRAIN_VERSION, first.getTerrainVersion());
        // 即使玩家改动过地面也不影响相邻的新区块。Not even when players have changed the ground.
        for (int i = 0; i < 256; i++) for (int y = 60; y < 120; y++) first.setBlockId(i >> 4, y, i & 15, BlockID.STONE);
        world.generate(X + 1, Z);
        alone.generate(X + 1, Z);
        for (int i = 0; i < 256; i++) {
            int x = X + 1 << 4 | i >> 4, z = Z << 4 | i & 15;
            assertEquals(alone.groundAt(x, z), world.groundAt(x, z));
        }
    }

    @Test
    void exploredChunksAreLeftAsTheyAre() {
        World world = World.overworld();
        BaseFullChunk old = world.explored(X, Z, 100, EnumBiome.PLAINS);
        long version = old.getModificationVersion();
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) if (x != 0 || z != 0) world.generate(X + x, Z + z);
        assertEquals(version, old.getModificationVersion());
        assertEquals(0, old.getTerrainVersion());
    }

    @Test
    void cavesCloseBeforeAnExploredChunk() {
        World world = World.overworld();
        for (int z = -7; z < 24 + 7; z++) world.explored(X, z, 72, EnumBiome.PLAINS);
        int open = 0;
        for (int z = 0; z < 24; z++) {
            BaseFullChunk chunk = world.generate(X + 1, z);
            for (int i = 0; i < 16; i++) for (int y = -60; y < 40; y++) assertNotEquals(BlockID.AIR, chunk.getBlockId(0, y, i));
            BaseFullChunk further = world.generate(X + 3, z);
            for (int i = 0; i < 256; i++) for (int y = -50; y < 40; y++) if (further.getBlockId(i >> 4, y, i & 15) == BlockID.AIR) open++;
        }
        assertTrue(open > 0, "there are caves further away");
    }

    @Test
    void cavernsOfTheNetherContinuePastAnExploredChunk() {
        World world = new World(new Nether(), DimensionEnum.NETHER);
        for (int z = -3; z <= 3; z++) {
            LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(X, Z + z, world.provider);
            // 旧区块只有 Y 50 到 80 是空的。The old chunk is only open from Y 50 to 80.
            for (int i = 0; i < 256; i++) {
                for (int y = 0; y < 128; y++) if (y < 50 || y > 80) chunk.setBlockId(i >> 4, y, i & 15, BlockID.NETHERRACK);
            }
            chunk.setGenerated();
            world.setChunk(X, Z + z, chunk);
        }
        BaseFullChunk next = world.generate(X + 1, Z);
        for (int z = 0; z < 16; z++) {
            for (int y = 36; y < 120; y++) {
                if (Math.abs(y - 50) < 4 || Math.abs(y - 80) < 4) continue;
                assertEquals(y > 50 && y < 80, next.getBlockId(0, y, z) == BlockID.AIR, "at Y " + y);
            }
        }
        assertEquals(Nether.TERRAIN_VERSION, next.getTerrainVersion());
    }

    @Test
    void worldsOfUnknownGeneratorsContinueWithTheCurrentTerrain() {
        assertSame(Normal.class, Generator.getGenerator("from_a_removed_plugin"));
        assertSame(Normal.class, Generator.getGenerator(-100));
    }
}
