package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.Biome;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.biome.type.CoveredBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.NukkitRandom;

/**
 * @author DaPorkchop_
 * Nukkit Project
 */
public class PopulatorGroundCover extends Populator {

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        for (int i = 255; i >= 0; i--) {
            int x = i >> 4, z = i & 15;
            Biome biome = EnumBiome.getBiome(chunk.getBiomeId(x, z));
            if (!(biome instanceof CoveredBiome covered)) continue;
            if ((biome == EnumBiome.JAGGED_PEAKS.biome || biome == EnumBiome.SNOWY_SLOPES.biome)
                    && isSteep(chunk, x, z)) continue;
            covered.doCover(x, z, chunk);
        }
    }

    // 仅采样本区块内的地面，忽略先铺好的浮雪，避免受区块生成顺序影响。
    // Sample a two-block span within the chunk, ignoring snow layers placed earlier in this pass.
    private static boolean isSteep(FullChunk chunk, int x, int z) {
        int west = Math.min(13, Math.max(0, x - 1));
        int north = Math.min(13, Math.max(0, z - 1));
        return Math.abs(groundY(chunk, west, z) - groundY(chunk, west + 2, z)) >= 4
                || Math.abs(groundY(chunk, x, north) - groundY(chunk, x, north + 2)) >= 4;
    }

    private static int groundY(FullChunk chunk, int x, int z) {
        int y = chunk.getHighestBlockAt(x, z, false);
        return chunk.getBlockId(x, y, z) == SNOW_LAYER ? y - 1 : y;
    }
}
