package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.Biome;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.NukkitRandom;

public class WaterIcePopulator extends Populator {

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        for (int i = 0; i < 256; i++) {
            int x = i >> 4, z = i & 15;
            int topBlock = chunk.getHighestBlockAt(x, z, false);
            int block = chunk.getBlockId(x, topBlock, z);
            if (block != STILL_WATER && block != GRASS) continue;
            Biome biome = EnumBiome.getBiome(chunk.getBiomeId(x, topBlock, z));
            if (block == STILL_WATER && biome.isFreezing()) {
                if (PopulatorIcebergs.isOpenWater(biome.getId(), chunkX << 4 | x, chunkZ << 4 | z)) continue;
                chunk.setBlockId(x, topBlock, z, ICE);
            } else if (block == GRASS && biome == EnumBiome.FROZEN_RIVER.biome
                    && level.getMinBlockY() < 0 && topBlock < level.getMaxBlockY()) {
                chunk.setBlockId(x, topBlock + 1, z, SNOW_LAYER);
            }
        }
    }
}
