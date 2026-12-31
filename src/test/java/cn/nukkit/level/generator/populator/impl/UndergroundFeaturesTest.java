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
import cn.nukkit.level.generator.ChunkRandom;
import cn.nukkit.level.generator.Normal;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 洞穴、地下湖、峡谷与矿脉。每个用例都从 Y 70 以下的实心岩石开始。
 * <p>
 * Caves, underground lakes, ravines and ores. Each case starts from solid rock below Y 70.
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
    void icebergsAndTheSeaAroundThemStayWhole() {
        int seaBed = 40;
        World world = new World(10, EnumBiome.DEEP_FROZEN_OCEAN);
        PopulatorIcebergs icebergs = new PopulatorIcebergs();
        Map<BaseFullChunk, List<Integer>> sea = new HashMap<>();
        world.each(chunk -> {
            for (int i = 0; i < 256; i++) {
                for (int y = seaBed + 1; y <= GROUND; y++) {
                    chunk.setBlockId(i >> 4, y, i & 15, y <= Normal.seaHeight ? BlockID.STILL_WATER : BlockID.AIR);
                }
            }
            icebergs.populate(world, chunk.getX(), chunk.getZ(), null, chunk);
            sea.put(chunk, blocksAbove(chunk, seaBed));
        });
        assertTrue(world.count(BlockID.PACKED_ICE, Normal.seaHeight + 1, 130) > 1000, "there are icebergs");
        PopulatorNoiseCaves caves = new PopulatorNoiseCaves();
        PopulatorRavines ravines = new PopulatorRavines();
        world.each(chunk -> {
            caves.populate(world, chunk.getX(), chunk.getZ(), null, chunk);
            ravines.populate(world, chunk.getX(), chunk.getZ(), null, chunk);
            assertTrue(sea.get(chunk).equals(blocksAbove(chunk, seaBed)), () -> "chunk " + chunk.getX() + " " + chunk.getZ() + " was dug up");
        });
        assertTrue(world.count(BlockID.AIR, -50, seaBed) > 1000, "there are caves below the sea bed");
    }

    private static List<Integer> blocksAbove(BaseFullChunk chunk, int floor) {
        List<Integer> blocks = new ArrayList<>();
        for (int i = 0; i < 256; i++) for (int y = floor + 1; y <= 130; y++) blocks.add(chunk.getBlockId(i >> 4, y, i & 15));
        return blocks;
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

    private static World ores(int size, EnumBiome biome, PopulatorOreVeins veins, Consumer<BaseFullChunk> first) {
        World world = new World(size, biome).each(first);
        return world.each(chunk -> veins.populate(world, chunk.getX(), chunk.getZ(),
                new ChunkRandom(SEED, chunk.getX(), chunk.getZ()), chunk));
    }

    @Test
    void oresPeakAtTheirBestHeight() {
        World world = ores(8, EnumBiome.PLAINS, PopulatorOreVeins.overworld(), chunk -> {
        });
        int diamond = BlockID.DEEPSLATE_DIAMOND_ORE, lapis = BlockID.DEEPSLATE_LAPIS_ORE;
        assertTrue(world.count(diamond, -64, -49) > 1.2 * world.count(diamond, -20, -5), "diamonds are most common at the bottom");
        assertTrue(world.count(diamond, -64, -49) > 5 * world.count(BlockID.DIAMOND_ORE, 0, 15));
        assertEquals(0, world.count(BlockID.DIAMOND_ORE, 20, GROUND));
        assertTrue(world.count(lapis, -16, -1) > world.count(lapis, -56, -41), "lapis peaks around Y 0");
        assertTrue(world.count(BlockID.IRON_ORE, 8, 23) > 2 * world.count(BlockID.IRON_ORE, 48, 63), "iron peaks at Y 16");
        assertTrue(world.count(BlockID.COPPER_ORE, 40, 55) > 2 * world.count(BlockID.COPPER_ORE, 0, 15), "copper peaks at Y 48");
        assertEquals(0, world.count(BlockID.GOLD_ORE, 34, GROUND), "no gold near the surface outside of badlands");
        assertEquals(0, world.count(BlockID.COAL_ORE, -64, -9) + world.count(BlockID.IRON_ORE, -64, -9), "deepslate has its own ores");
    }

    @Test
    void emeraldsOnlyLieUnderMountains() {
        PopulatorOreVeins emeralds = (PopulatorOreVeins) EnumBiome.MEADOW.biome.getPopulators().stream()
                .filter(PopulatorOreVeins.class::isInstance).findFirst().orElseThrow();
        // 半个区块是山地草甸，半个是平原。Half of each chunk is meadow and half is plains.
        World world = ores(8, EnumBiome.MEADOW, emeralds, chunk -> {
            for (int i = 0; i < 256; i++) if (i >> 4 >= 8) chunk.setBiomeId(i >> 4, i & 15, EnumBiome.PLAINS.id);
        });
        int[] found = new int[2];
        world.each(chunk -> {
            for (int i = 0; i < 256; i++) {
                for (int y = -16; y <= GROUND; y++) {
                    int block = chunk.getBlockId(i >> 4, y, i & 15);
                    // 矿脉可越过边界一两格。A vein may cross the border by a block or two.
                    if ((block == BlockID.EMERALD_ORE || block == BlockID.DEEPSLATE_EMERALD_ORE) && (i >> 4 < 8 || i >> 4 >= 10 && i >> 4 < 14)) found[i >> 4 < 8 ? 0 : 1]++;
                }
            }
        });
        assertTrue(found[0] > 0);
        assertEquals(0, found[1]);
    }

    @Test
    void badlandsHaveGoldNearTheSurface() {
        World world = ores(4, EnumBiome.MESA, PopulatorOreVeins.badlands(), chunk -> {
        });
        assertTrue(world.count(BlockID.GOLD_ORE, 40, GROUND) > 0);
    }

    @Test
    void hiddenOresNeverShowInCaves() {
        // 每隔 8 格掏空一层。Hollow out one layer in eight.
        World world = ores(8, EnumBiome.PLAINS, PopulatorOreVeins.nether(), chunk -> {
            for (int i = 0; i < 256; i++) {
                for (int y = 0; y <= GROUND; y++) chunk.setBlockId(i >> 4, y, i & 15, y % 8 == 0 ? BlockID.AIR : BlockID.NETHERRACK);
            }
        });
        int hidden = 0;
        for (int x = 0; x < 128; x++) {
            for (int z = 0; z < 128; z++) {
                for (int y = 1; y < GROUND; y++) {
                    if (world.getBlockIdAt(x, y, z) != BlockID.ANCIENT_DEBRIS) continue;
                    hidden++;
                    assertNotEquals(BlockID.AIR, world.getBlockIdAt(x, y - 1, z));
                    assertNotEquals(BlockID.AIR, world.getBlockIdAt(x, y + 1, z));
                }
            }
        }
        assertTrue(hidden > 0);
    }

    @Test
    void veinsLeaveNeighboursAloneOncePlayersHaveBuiltThere() {
        World world = new World(3, EnumBiome.PLAINS);
        BaseFullChunk built = world.getChunk(2, 1);
        built.setPopulated();
        built.setBlock(8, GROUND + 1, 8, BlockID.PLANKS);
        assertTrue(built.isStructureProtected());
        long version = built.getModificationVersion();
        PopulatorOreVeins veins = PopulatorOreVeins.overworld();
        for (int i = 0; i < 30; i++) veins.populate(world, 1, 1, new ChunkRandom(i, 1, 1), world.getChunk(1, 1));
        assertEquals(version, built.getModificationVersion());
        assertTrue(world.getChunk(0, 1).getModificationVersion() > 0, "other neighbours do receive parts of a vein");
    }
}
