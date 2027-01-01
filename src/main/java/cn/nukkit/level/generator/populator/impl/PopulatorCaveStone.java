package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.noise.nukkit.f.SimplexF;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.NukkitRandom;

/**
 * 把冰窟与硫磺洞的岩体换成各自的材质，按噪声留出小块石头。须在矿石之前运行，矿脉因此只落在这些石头里。
 * <p>
 * Turns the rock of ice and sulfur caves into their own materials and leaves small pockets of stone. Runs before the
 * ores, which therefore only form inside those pockets.
 */
public class PopulatorCaveStone extends Populator {
    private static final long NOISE_SALT = 0x1CE5C0DEL;

    private SimplexF noise;
    private long noiseSeed;

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        CaveBiomes.Range range = CaveBiomes.find(level, chunk, PopulatorCaveStone::hasOwnStone);
        if (range == null) return;
        if (noise == null || noiseSeed != level.getSeed()) {
            noiseSeed = level.getSeed();
            noise = new SimplexF(NukkitRandom.seeded(noiseSeed ^ NOISE_SALT), 2, 0.5f, 1 / 14f);
        }
        for (int i = 0; i < 256; i++) {
            int x = i >> 4, z = i & 15;
            for (int y = range.minY(); y <= range.maxY(); y++) {
                int biome = chunk.getBiomeId(x, y, z);
                if (!hasOwnStone(biome)) continue;
                int block = chunk.getBlockId(x, y, z);
                if (block != STONE && block != DEEPSLATE) continue;
                // 纵向压扁噪声，形成平缓的岩带。Squash the noise vertically into gently sloping bands.
                float value = noise.noise3D(chunkX << 4 | x, y * 1.6f, chunkZ << 4 | z, true);
                if (value > -0.6f) chunk.setBlockId(x, y, z, material(biome, value));
            }
        }
    }

    private static boolean hasOwnStone(int biome) {
        return biome == EnumBiome.ICE_CAVES.id || biome == EnumBiome.SULFUR_CAVES.id;
    }

    private static int material(int biome, float value) {
        if (biome == EnumBiome.ICE_CAVES.id) return value > 0.28f ? CALCITE : PACKED_ICE;
        return value > 0.12f ? CINNABAR : SULFUR;
    }
}
