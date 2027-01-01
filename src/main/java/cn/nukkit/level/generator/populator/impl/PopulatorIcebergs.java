package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.ChunkRandom;
import cn.nukkit.level.generator.Normal;
import cn.nukkit.level.generator.noise.ClimateNoise;
import cn.nukkit.level.generator.noise.nukkit.f.SimplexF;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.NukkitRandom;

import java.util.SplittableRandom;

/**
 * 冰冻海洋的冰山：浮冰、尖峰与平顶冰山，水下部分夹有蓝冰。结果只取决于世界种子与坐标。
 * <p>
 * Icebergs of frozen oceans: floes, spires and flat-topped bergs with blue ice in their submerged part. The result only
 * depends on the world seed and the position.
 * <p>
 * Modelled after SurfaceSystem of <a href="https://www.minecraft.net/">Minecraft</a> Java Edition.
 */
public class PopulatorIcebergs extends Populator {
    /** 海面上方第一格空气。<p>The first block of air above the sea. */
    private static final int SEA = Normal.seaHeight + 1;
    // 与原版一样，所有世界的冰面缺口分布相同。As in vanilla, gaps in the ice lie in the same places in every world.
    private static final SimplexF GAPS = new SimplexF(NukkitRandom.seeded(3456), 3, 0.5f, 1);
    private static final SimplexF DETAIL = new SimplexF(NukkitRandom.seeded(2345), 1, 0.5f, 1);

    private Noises noises;

    private record Noises(long seed, ClimateNoise surface, ClimateNoise pillar, ClimateNoise roof) {
        static Noises of(long seed) {
            SplittableRandom random = new SplittableRandom(seed ^ 0x1CEBE26L);
            return new Noises(seed, new ClimateNoise(random, -6, 1, 1, 1), new ClimateNoise(random, -6, 1, 1, 1, 1),
                    new ClimateNoise(random, -3, 1));
        }
    }

    /**
     * 冰冻海洋中不结冰的水面。深海大多敞开，浅海只留下零散的缺口。
     * <p>
     * Whether the surface of a frozen ocean stays open. Deep water is mostly open and shallow water only has gaps.
     */
    static boolean isOpenWater(int biome, int x, int z) {
        boolean deep = biome == EnumBiome.DEEP_FROZEN_OCEAN.id;
        if (!deep && biome != EnumBiome.NEW_FROZEN_OCEAN.id) return false;
        return GAPS.noise2D(x / 80f, z / 80f, true) * 7 + DETAIL.noise2D(x / 5f, z / 5f, true) < (deep ? 1.6f : -0.6f);
    }

    /**
     * 水或冰面。浮冰与蓝冰只在海面以下才算，那里只有冰山；更高处的属于冰封山峰。
     * <p>
     * Water or its frozen surface. Packed and blue ice count up to sea level, where only icebergs have them. Higher up they
     * belong to frozen peaks.
     */
    static boolean isWater(int block, int y) {
        return block == STILL_WATER || block == WATER || block == ICE
                || y < SEA && (block == PACKED_ICE || block == BLUE_ICE);
    }

    /**
     * 海中的列降到海面，冰山露出海面的部分不是地面。
     * <p>
     * Lowers a height to the surface of the sea where a column lies in it. What rises above it is an iceberg and no ground.
     */
    static int withoutIceberg(FullChunk chunk, int x, int y, int z) {
        return y >= SEA && isWater(chunk.getBlockId(x, SEA - 1, z), SEA - 1) ? SEA - 1 : y;
    }

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        for (int i = 0; i < 256; i++) {
            int x = i >> 4, z = i & 15, biome = chunk.getBiomeId(x, z);
            if (biome != EnumBiome.NEW_FROZEN_OCEAN.id && biome != EnumBiome.DEEP_FROZEN_OCEAN.id) continue;
            if (noises == null || noises.seed != level.getSeed()) noises = Noises.of(level.getSeed());
            int worldX = chunkX << 4 | x, worldZ = chunkZ << 4 | z;
            double height = heightAt(worldX, worldZ);
            if (isOpenWater(biome, worldX, worldZ)) height -= 2;
            if (height > 2) freeze(chunk, x, z, height, new ChunkRandom(level.getSeed(), worldX, worldZ));
        }
    }

    private double heightAt(int x, int z) {
        double size = Math.min(Math.abs(noises.surface.sample(x, z) * 8.25), noises.pillar.sample(x * 1.28, z * 1.28) * 15);
        if (size <= 1.8) return 0;
        double roof = Math.abs(noises.roof.sample(x * 1.17, z * 1.17) * 1.5);
        return Math.min(size * size * 1.2, Math.ceil(roof * 40) + 14);
    }

    private static void freeze(FullChunk chunk, int x, int z, double height, NukkitRandom random) {
        int top = SEA + (int) height, bottom = SEA - (int) height - 7;
        int snowLine = SEA + 18 + random.nextBoundedInt(10), snow = 3 + random.nextBoundedInt(4);
        for (int y = top - 1; y > bottom; y--) {
            int block = chunk.getBlockId(x, y, z);
            if (block != AIR && block != STILL_WATER) break;
            if (block == AIR ? random.nextFloat() < 0.01f : random.nextFloat() < 0.15f) continue;
            if (y > snowLine && snow-- > 0) chunk.setBlockId(x, y, z, SNOW_BLOCK);
            else chunk.setBlockId(x, y, z, isBlue(chunk, x, y, z) ? BLUE_ICE : PACKED_ICE);
        }
    }

    private static boolean isBlue(FullChunk chunk, int x, int y, int z) {
        return y < SEA - 3 && DETAIL.noise3D((chunk.getX() << 4 | x) / 9f, y / 9f, (chunk.getZ() << 4 | z) / 9f, true) > 0.55f;
    }
}
