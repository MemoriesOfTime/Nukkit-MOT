package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.Biome;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.biome.type.CoveredBiome;
import cn.nukkit.level.biome.type.GrassyBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.noise.nukkit.f.SimplexF;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.NukkitRandom;

/**
 * @author DaPorkchop_
 * Nukkit Project
 */
public class PopulatorGroundCover extends Populator {
    // 只决定峭壁边缘的碎块形状，因此所有世界共用。Only shapes the ragged edge of cliffs, so all worlds share it.
    private static final SimplexF PATCHES = new SimplexF(NukkitRandom.seeded(0x5107EL), 2, 0.5f, 1);

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        int[] ground = new int[256];
        for (int i = 0; i < 256; i++) ground[i] = chunk.getHighestBlockAt(i >> 4, i & 15, false);
        for (int i = 255; i >= 0; i--) {
            int x = i >> 4, z = i & 15;
            Biome biome = EnumBiome.getBiome(chunk.getBiomeId(x, z));
            if (!(biome instanceof CoveredBiome covered)) continue;
            if (biome == EnumBiome.JAGGED_PEAKS.biome || biome == EnumBiome.SNOWY_SLOPES.biome) {
                if (slope(ground, x, z) >= 4) continue;
            } else if (covered instanceof GrassyBiome) {
                // 陡坡上留不住泥土，露出岩石，而不是一整面土墙。
                // Soil does not hold on steep slopes. Bare rock shows there instead of a wall of dirt.
                int slope = slope(ground, x, z);
                if (slope >= 4 && slope + 2 * PATCHES.noise2D((chunkX << 4 | x) / 9f, (chunkZ << 4 | z) / 9f, true) > 5) continue;
            }
            covered.doCover(x, z, chunk);
        }
    }

    // 仅采样本区块内的地面，避免受区块生成顺序影响。
    // Sample a two-block span within the chunk, so the result does not depend on the order of generation.
    private static int slope(int[] ground, int x, int z) {
        int west = Math.min(13, Math.max(0, x - 1)) << 4 | z;
        int north = x << 4 | Math.min(13, Math.max(0, z - 1));
        return Math.max(Math.abs(ground[west] - ground[west + 32]), Math.abs(ground[north] - ground[north + 2]));
    }
}
