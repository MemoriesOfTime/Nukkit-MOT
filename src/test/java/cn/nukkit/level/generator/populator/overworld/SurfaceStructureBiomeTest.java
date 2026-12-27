package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.PopChunkManager;
import cn.nukkit.level.generator.populator.impl.PopulatorCactus;
import cn.nukkit.level.generator.populator.impl.PopulatorWell;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.scheduler.ServerScheduler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SurfaceStructureBiomeTest {
    private static LevelProvider provider;

    @BeforeAll
    static void init() {
        MockServer.init();
        when(MockServer.get().getScheduler()).thenReturn(mock(ServerScheduler.class));
        Level level = mock(Level.class);
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        when(level.getMinBlockY()).thenReturn(-64);
        when(level.getMaxBlockY()).thenReturn(319);
        provider = mock(LevelProvider.class);
        when(provider.getLevel()).thenReturn(level);
        when(provider.getMinBlockY()).thenReturn(-64);
        when(provider.getMaxBlockY()).thenReturn(319);
    }

    @AfterAll
    static void restoreScheduler() {
        when(MockServer.get().getScheduler()).thenReturn((ServerScheduler) null);
    }

    @Test
    void igloosUseSnowySlopesAndSkipIceSpikes() {
        for (var biome : List.of(EnumBiome.SNOWY_SLOPES, EnumBiome.ICE_PLAINS_SPIKES)) {
            var world = new PopChunkManager(0, DimensionEnum.OVERWORLD::getDimensionData);
            var chunk = LevelDBChunk.getEmptyChunk(0, 0, provider);
            world.setChunk(0, 0, chunk);
            chunk.setBiome(7, 7, biome.biome);
            for (int i = 0; i < 256; i++) chunk.setBlockId(i >> 4, 145, i & 15, BlockID.STONE);
            new PopulatorIgloo().populate(world, 0, 0, mock(NukkitRandom.class), chunk);
            int snow = 0;
            for (int i = 0; i < 256; i++) {
                if (chunk.getBlockId(i >> 4, 146, i & 15) == BlockID.SNOW_BLOCK) snow++;
            }
            assertTrue(biome == EnumBiome.SNOWY_SLOPES ? snow > 0 : snow == 0, biome.name());
        }
    }

    @Test
    void beachesDoNotAcquireDesertOrInlandFeatures() {
        var pyramid = new PopulatorDesertPyramid();
        var random = mock(NukkitRandom.class);
        var chunk = LevelDBChunk.getEmptyChunk(0, 0, provider);
        chunk.setBiome(7, 7, EnumBiome.DESERT.biome);
        assertTrue(pyramid.canGenerate(0, 0, random, chunk));
        for (var shore : List.of(EnumBiome.BEACH, EnumBiome.COLD_BEACH, EnumBiome.STONE_BEACH)) {
            chunk.setBiome(7, 7, shore.biome);
            assertFalse(pyramid.canGenerate(0, 0, random, chunk));
            assertFalse(PopulatorPillagerOutpost.isValidBiome(shore.id));
            assertFalse(shore.biome.getPopulators().stream().anyMatch(
                    feature -> feature instanceof PopulatorCactus || feature instanceof PopulatorWell));
        }
    }

    @Test
    void oceanStructuresDoNotStartInBambooJungles() {
        for (var biome : List.of(EnumBiome.BAMBOO_JUNGLE, EnumBiome.BAMBOO_JUNGLE_HILLS, EnumBiome.RIVER)) {
            assertTrue(generate(new PopulatorShipwreck(), biome).isEmpty(), biome.name());
            assertTrue(generate(new PopulatorOceanRuin(), biome).isEmpty(), biome.name());
        }
    }

    @Test
    void oceanTemperatureDeterminesRuinMaterials() {
        for (var biome : List.of(EnumBiome.OCEAN, EnumBiome.DEEP_OCEAN, EnumBiome.NEW_FROZEN_OCEAN,
                EnumBiome.COLD_OCEAN, EnumBiome.DEEP_FROZEN_OCEAN, EnumBiome.DEEP_COLD_OCEAN)) {
            assertTrue(generate(new PopulatorOceanRuin(), biome).contains(BlockID.STONE_BRICKS), biome.name());
        }
        for (var biome : List.of(EnumBiome.WARM_OCEAN, EnumBiome.LUKEWARM_OCEAN, EnumBiome.DEEP_LUKEWARM_OCEAN)) {
            assertTrue(generate(new PopulatorOceanRuin(), biome).contains(BlockID.SANDSTONE), biome.name());
        }
    }

    @Test
    void shipwrecksGenerateInOceansAndOnBothBeaches() {
        for (var biome : List.of(EnumBiome.OCEAN, EnumBiome.WARM_OCEAN, EnumBiome.DEEP_OCEAN,
                EnumBiome.COLD_OCEAN, EnumBiome.NEW_FROZEN_OCEAN, EnumBiome.BEACH, EnumBiome.COLD_BEACH)) {
            assertFalse(generate(new PopulatorShipwreck(), biome).isEmpty(), biome.name());
        }
        assertTrue(generate(new PopulatorOceanRuin(), EnumBiome.BEACH).isEmpty());
        assertTrue(generate(new PopulatorShipwreck(), EnumBiome.STONE_BEACH).isEmpty());
    }

    private static Set<Integer> generate(Populator structure, EnumBiome biome) {
        var world = new PopChunkManager(0, DimensionEnum.OVERWORLD::getDimensionData);
        for (int i = 0; i < 4; i++) {
            var c = LevelDBChunk.getEmptyChunk(i >> 1, i & 1, provider);
            c.setGenerated();
            world.setChunk(i >> 1, i & 1, c);
        }
        var chunk = world.getChunk(0, 0);
        for (int i = 0; i < 256; i++) {
            chunk.setBlockId(i >> 4, 56, i & 15, BlockID.STONE);
            chunk.setBiomeId(i >> 4, i & 15, biome.id);
        }
        // 固定候选位置与小型模板，比较相同随机输入下的实际方块。
        // Hold the candidate and small template roll fixed to compare the resulting blocks.
        var random = mock(NukkitRandom.class);
        when(random.nextBoundedInt(100)).thenReturn(99);
        structure.populate(world, 0, 0, random, chunk);

        Set<Integer> blocks = new HashSet<>();
        for (int i = 0; i < 256; i++) {
            for (int y = 56; y < 70; y++) {
                int block = chunk.getBlockId(i >> 4, y, i & 15);
                if (block != BlockID.STONE && block != BlockID.AIR) blocks.add(block);
            }
        }
        return blocks;
    }
}
