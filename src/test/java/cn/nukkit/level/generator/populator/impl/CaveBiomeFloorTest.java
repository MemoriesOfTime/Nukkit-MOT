package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.math.BlockVector3;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CaveBiomeFloorTest {

    @Test
    void floorUsesTheCaveCellWithoutReplacingOresOrSurfaceGrass() {
        var materials = Map.of(
                EnumBiome.DRIPSTONE_CAVES, BlockID.DRIPSTONE_BLOCK,
                EnumBiome.LUSH_CAVES, BlockID.MOSS_BLOCK,
                EnumBiome.ICE_CAVES, BlockID.PACKED_ICE,
                EnumBiome.DEEP_DARK, BlockID.SCULK,
                EnumBiome.SULFUR_CAVES, BlockID.SULFUR);
        LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(1, 2);
        chunk.setBiome(4, 6, EnumBiome.PLAINS.biome);
        BlockVector3 floor = new BlockVector3(4, 12, 6);
        for (var entry : materials.entrySet()) {
            chunk.setBiome(4, 12, 6, entry.getKey().biome);
            chunk.setBlock(4, 12, 6, BlockID.DEEPSLATE);
            PopulatorCaves.coverFloor(chunk, floor, false);
            assertEquals(entry.getValue(), chunk.getBlockId(4, 12, 6));
            chunk.setBlock(4, 12, 6, BlockID.DIAMOND_ORE);
            PopulatorCaves.coverFloor(chunk, floor, false);
            assertEquals(BlockID.DIAMOND_ORE, chunk.getBlockId(4, 12, 6));
        }
        chunk.setBlock(4, 65, 6, BlockID.DIRT);
        PopulatorCaves.coverFloor(chunk, new BlockVector3(4, 65, 6), true);
        assertEquals(BlockID.GRASS, chunk.getBlockId(4, 65, 6));
    }
}
