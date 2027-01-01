package cn.nukkit.level.generator.populator.nether;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.NukkitRandom;

/**
 * 玄武岩三角洲的柱群：中间高、四周矮，也从熔岩海中升起。
 * <p>
 * Groups of columns in basalt deltas, tall in the middle and lower around it. They also rise out of the lava sea.
 * <p>
 * Modelled after BasaltColumnsFeature of <a href="https://www.minecraft.net/">Minecraft</a> Java Edition.
 */
public class BasaltDeltaPillarPopulator extends Populator {
    private static final int LAVA_LEVEL = 32;

    @Override
    public void populate(final ChunkManager level, final int chunkX, final int chunkZ, final NukkitRandom random, final FullChunk chunk) {
        for (int i = 0; i < 6; i++) {
            boolean large = i < 2;
            int x = random.nextBoundedInt(16), z = random.nextBoundedInt(16);
            if (chunk.getBiomeId(x, 64, z) != EnumBiome.BASALT_DELTAS.id) continue;
            for (int y = 122; y >= LAVA_LEVEL; y--) {
                if (isOpen(chunk.getBlockId(x, y, z), y) && !isOpen(chunk.getBlockId(x, y - 1, z), y - 1)) {
                    int height = large ? 5 + random.nextBoundedInt(6) : 1 + random.nextBoundedInt(4);
                    raise(level, random, chunkX << 4 | x, y, chunkZ << 4 | z, height, large);
                }
            }
        }
    }

    private static void raise(ChunkManager level, NukkitRandom random, int x, int y, int z, int height, boolean large) {
        boolean dense = random.nextBoundedInt(10) != 0;
        int spread = Math.min(height, dense ? 5 : 8);
        for (int i = dense ? 50 : 15; i > 0; i--) {
            int dx = random.nextRange(-spread, spread), dz = random.nextRange(-spread, spread);
            int left = height - Math.abs(dx) - Math.abs(dz);
            if (left >= 0) column(level, x + dx, y, z + dz, left, large ? 2 + random.nextBoundedInt(2) : 1);
        }
    }

    private static void column(ChunkManager level, int x, int y, int z, int height, int reach) {
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                int distance = Math.abs(dx) + Math.abs(dz), foot = footAt(level, x + dx, y, z + dz, distance);
                if (foot < 0) continue;
                for (int i = height - distance / 2; i >= 0; i--, foot++) {
                    int block = level.getBlockIdAt(x + dx, foot, z + dz);
                    if (foot > 122 || block != BASALT && !isOpen(block, foot)) break;
                    level.setBlockAt(x + dx, foot, z + dz, BASALT);
                }
            }
        }
    }

    /** 附近最近的落脚处，没有时返回 -1。<p>The closest place to stand on nearby, or -1. */
    private static int footAt(ChunkManager level, int x, int y, int z, int distance) {
        var chunk = level.getChunk(x >> 4, z >> 4);
        if (chunk == null || chunk.isStructureProtected()) return -1;
        boolean down = isOpen(chunk.getBlockId(x & 15, y, z & 15), y);
        for (int i = 0; i <= distance + 1; i++) {
            int foot = down ? y - i : y + i;
            if (foot < 1 || foot > 122) return -1;
            if (isOpen(level.getBlockIdAt(x, foot, z), foot) && carries(level.getBlockIdAt(x, foot - 1, z), foot - 1)) return foot;
        }
        return -1;
    }

    private static boolean carries(int block, int y) {
        return !isOpen(block, y) && block != MAGMA && block != BEDROCK && block != SOUL_SAND && block != LAVA && block != STILL_LAVA;
    }

    private static boolean isOpen(int block, int y) {
        return block == AIR || y <= LAVA_LEVEL && (block == LAVA || block == STILL_LAVA);
    }
}
