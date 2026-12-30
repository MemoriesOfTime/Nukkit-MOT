package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 洞穴、地下湖与峡谷。每个用例都从 Y 70 以下的实心岩石开始。
 * <p>
 * Caves, underground lakes and ravines. Each case starts from solid rock below Y 70.
 */
class UndergroundFeaturesTest {
    private static final long SEED = 951897;
    private static final int GROUND = 70;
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
        when(provider.getMinBlockY()).thenReturn(-64);
        when(provider.getMaxBlockY()).thenReturn(319);
    }

    private static final class World extends SimpleChunkManager {
        private final Map<Long, BaseFullChunk> chunks = new HashMap<>();
        private final int size;

        World(int size, EnumBiome biome) {
            super(SEED);
            this.size = size;
            byte[] biomes = new byte[256];
            Arrays.fill(biomes, (byte) biome.id);
            for (int i = 0; i < size * size; i++) {
                LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(i / size, i % size, provider);
                for (int section = -4; section < 0; section++) chunk.fillSection(section, BlockID.DEEPSLATE);
                for (int section = 0; section < 4; section++) chunk.fillSection(section, BlockID.STONE);
                for (int column = 0; column < 256; column++) {
                    for (int y = 64; y <= GROUND; y++) chunk.setBlockId(column >> 4, y, column & 15, BlockID.STONE);
                }
                chunk.initializeBiomeColumns(biomes);
                chunk.setGenerated();
                setChunk(i / size, i % size, chunk);
            }
        }

        World each(Consumer<BaseFullChunk> action) {
            chunks.values().forEach(action);
            return this;
        }

        int count(int blockId, int fromY, int toY) {
            int[] count = {0};
            each(chunk -> {
                for (int i = 0; i < 256; i++) for (int y = fromY; y <= toY; y++) if (chunk.getBlockId(i >> 4, y, i & 15) == blockId) count[0]++;
            });
            return count[0];
        }

        /** 相邻两列中一空一实的比例：跨区块边界的与区块内部的。<p>Share of blocks open in one column and solid in the next, across chunk borders and within chunks. */
        double[] changes(int fromY, int toY) {
            int[] changed = new int[2], total = new int[2];
            for (int x = 1; x < size * 16; x++) {
                for (int z = 0; z < size * 16; z++) {
                    for (int y = fromY; y <= toY; y++) {
                        int inside = (x & 15) == 0 ? 0 : 1;
                        total[inside]++;
                        if (isOpen(x, y, z) != isOpen(x - 1, y, z)) changed[inside]++;
                    }
                }
            }
            return new double[]{(double) changed[0] / total[0], (double) changed[1] / total[1]};
        }

        boolean isOpen(int x, int y, int z) {
            int block = getBlockIdAt(x, y, z);
            return block == BlockID.AIR || block == BlockID.STILL_WATER || block == BlockID.STILL_LAVA;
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
            return -64;
        }

        @Override
        public int getMaxBlockY() {
            return 319;
        }
    }

    @Test
    void cavesCrossChunkBordersWithoutBeingCutOff() {
        World world = new World(8, EnumBiome.PLAINS);
        PopulatorNoiseCaves caves = new PopulatorNoiseCaves();
        world.each(chunk -> caves.populate(world, chunk.getX(), chunk.getZ(), null, chunk));
        double[] changes = world.changes(-60, 50);
        assertTrue(changes[1] > 0.002, "there are caves");
        assertTrue(changes[0] < changes[1] * 1.3, "at chunk borders " + changes[0] + ", inside " + changes[1]);
        assertEquals(0, world.count(BlockID.AIR, -64, -55), "the lowest caves are filled with lava");
        assertTrue(world.count(BlockID.STILL_LAVA, -60, -55) > 0);
    }

    @Test
    void undergroundLakesAreEnclosedByRock() {
        World world = new World(10, EnumBiome.PLAINS);
        PopulatorNoiseCaves caves = new PopulatorNoiseCaves();
        world.each(chunk -> caves.populate(world, chunk.getX(), chunk.getZ(), null, chunk));
        int water = 0, leaks = 0;
        for (int x = 1; x < 159; x++) {
            for (int z = 1; z < 159; z++) {
                for (int y = -54; y < 60; y++) {
                    if (world.getBlockIdAt(x, y, z) != BlockID.STILL_WATER) continue;
                    water++;
                    if (world.getBlockIdAt(x, y - 1, z) == BlockID.AIR || world.getBlockIdAt(x + 1, y, z) == BlockID.AIR
                            || world.getBlockIdAt(x - 1, y, z) == BlockID.AIR || world.getBlockIdAt(x, y, z + 1) == BlockID.AIR
                            || world.getBlockIdAt(x, y, z - 1) == BlockID.AIR) leaks++;
                }
            }
        }
        assertTrue(water > 1000, "only " + water + " blocks of water");
        assertTrue(leaks < water * 0.005, leaks + " of " + water + " blocks of water leak");
    }

    @Test
    void cavesDoNotOpenUnderWater() {
        World world = new World(6, EnumBiome.OCEAN);
        world.each(chunk -> {
            for (int i = 0; i < 256; i++) for (int y = 40; y <= 64; y++) chunk.setBlockId(i >> 4, y, i & 15, BlockID.STILL_WATER);
            for (int i = 0; i < 256; i++) for (int y = 65; y <= GROUND; y++) chunk.setBlockId(i >> 4, y, i & 15, BlockID.AIR);
        });
        PopulatorNoiseCaves caves = new PopulatorNoiseCaves();
        PopulatorRavines ravines = new PopulatorRavines();
        world.each(chunk -> {
            caves.populate(world, chunk.getX(), chunk.getZ(), null, chunk);
            ravines.carve(world, chunk, column -> 1, (x, z) -> -24);
        });
        assertEquals(0, world.count(BlockID.AIR, 32, 64));
    }

    @Test
    void ravinesAreCutWholeOrNotAtAll() {
        World world = new World(20, EnumBiome.PLAINS);
        PopulatorRavines ravines = new PopulatorRavines();
        world.each(chunk -> ravines.populate(world, chunk.getX(), chunk.getZ(), null, chunk));
        double[] changes = world.changes(-20, GROUND);
        assertTrue(changes[1] > 0, "there are ravines");
        assertTrue(changes[0] < changes[1] * 1.5, "at chunk borders " + changes[0] + ", inside " + changes[1]);
    }
}
