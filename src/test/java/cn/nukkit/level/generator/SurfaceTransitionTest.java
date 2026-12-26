package cn.nukkit.level.generator;

import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.biome.type.CoveredBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.populator.impl.PopulatorGroundCover;
import cn.nukkit.math.NukkitRandom;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SurfaceTransitionTest {
    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @Test
    void snowOnGentleSlopesGivesWayToExposedRockOnCliffs() {
        for (var biome : List.of(EnumBiome.JAGGED_PEAKS, EnumBiome.SNOWY_SLOPES)) {
            var world = plateau(biome);
            FullChunk chunk = world.getChunk(0, 0);
            assertEquals(BlockID.SNOW_BLOCK, chunk.getBlockId(4, 100, 4));
            assertEquals(biome == EnumBiome.JAGGED_PEAKS ? BlockID.STONE : BlockID.SNOW_BLOCK,
                    chunk.getBlockId(4, 99, 4));
            assertEquals(BlockID.STONE, chunk.getBlockId(7, 100, 4));
            assertEquals(BlockID.STONE, chunk.getBlockId(8, 106, 4));
            assertEquals(BlockID.AIR, chunk.getBlockId(8, 107, 4));
        }
    }

    @Test
    void iceAndGravelOccurInPatchesWithinTheirBiomes() {
        var peaks = (CoveredBiome) EnumBiome.FROZEN_PEAKS.biome;
        var beach = (CoveredBiome) EnumBiome.STONE_BEACH.biome;
        var ice = new HashSet<Integer>();
        var shore = new HashSet<Integer>();
        for (int i = 0; i < 2048; i++) {
            int x = i - 1024;
            ice.add(peaks.getSurfaceId(x, 150, 0));
            shore.add(beach.getSurfaceId(x, 66, 0));
        }
        assertTrue(ice.contains(BlockID.SNOW_BLOCK << Block.DATA_BITS));
        assertTrue(ice.contains(BlockID.PACKED_ICE << Block.DATA_BITS));
        assertTrue(shore.contains(BlockID.STONE << Block.DATA_BITS));
        assertTrue(shore.contains(BlockID.GRAVEL << Block.DATA_BITS));
    }

    @Test
    void groveRetainsSpruceTreesOnSnow() {
        var world = plateau(EnumBiome.GROVE);
        var chunk = world.getChunk(0, 0);
        assertEquals(BlockID.SNOW_BLOCK, chunk.getBlockId(4, 100, 4));
        assertEquals(BlockID.DIRT, chunk.getBlockId(4, 99, 4));
        EnumBiome.GROVE.biome.populateChunk(world, 0, 0, NukkitRandom.seeded(42));
        int trunks = 0;
        for (int i = 0; i < 256; i++) {
            if (chunk.getBlockId(i >> 4, i < 128 ? 101 : 107, i & 15) == BlockID.LOG) trunks++;
        }
        assertTrue(trunks > 0);
    }

    private static PopChunkManager plateau(EnumBiome biome) {
        var world = new PopChunkManager(0, () -> DimensionData.LEGACY_DIMENSION);
        for (int i = 0; i < 9; i++) {
            int cx = i / 3 - 1, cz = i % 3 - 1;
            world.setChunk(cx, cz, LevelDBChunk.getEmptyChunk(cx, cz));
        }
        var chunk = world.getChunk(0, 0);
        for (int i = 0; i < 256; i++) {
            chunk.setBiomeId(i >> 4, i & 15, biome.id);
            for (int y = 90; y <= (i < 128 ? 100 : 106); y++) {
                chunk.setBlockId(i >> 4, y, i & 15, BlockID.STONE);
            }
        }
        new PopulatorGroundCover().populate(world, 0, 0, NukkitRandom.seeded(0), chunk);
        return world;
    }
}
