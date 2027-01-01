package cn.nukkit.level.generator.populator.nether;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.populator.helper.PopulatorHelpers;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.NukkitRandom;

/**
 * 灵魂沙峡谷中从洞顶垂到地面的玄武岩柱。
 * <p>
 * Pillars of basalt that reach from ceiling to floor in soul sand valleys.
 * <p>
 * Modelled after BasaltPillarFeature of <a href="https://www.minecraft.net/">Minecraft</a> Java Edition.
 */
public class PopulatorBasaltPillar extends Populator {

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        for (int i = 0; i < 10; i++) {
            int x = random.nextBoundedInt(16), y = 1 + random.nextBoundedInt(122), z = random.nextBoundedInt(16);
            if (chunk.getBlockId(x, y, z) != AIR || chunk.getBlockId(x, y + 1, z) == AIR) continue;
            if (chunk.getBiomeId(x, 64, z) != EnumBiome.SOUL_SAND_VALLEY.id) continue;
            grow(level, random, chunkX << 4 | x, y, chunkZ << 4 | z);
        }
    }

    private static void grow(ChunkManager level, NukkitRandom random, int x, int y, int z) {
        if (!PopulatorHelpers.canDecorateAt(level, x, z)) return;
        // 四侧各自向下延伸，直到随机中断。Each side runs along the pillar until it breaks off at random.
        boolean[] sides = {true, true, true, true};
        for (; y > 0 && level.getBlockIdAt(x, y, z) == AIR; y--) {
            level.setBlockAt(x, y, z, BASALT);
            for (BlockFace face : BlockFace.Plane.HORIZONTAL) {
                int side = face.getHorizontalIndex();
                sides[side] = sides[side] && random.nextBoundedInt(10) != 0;
                if (sides[side]) put(level, x + face.getXOffset(), y, z + face.getZOffset());
            }
        }
        // 底座。The foot.
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                if (random.nextBoundedInt(10) >= 10 - Math.abs(dx) * Math.abs(dz)) continue;
                int foot = y + 1;
                for (int i = 0; i < 3 && level.getBlockIdAt(x + dx, foot - 1, z + dz) == AIR; i++) foot--;
                if (level.getBlockIdAt(x + dx, foot - 1, z + dz) != AIR) put(level, x + dx, foot, z + dz);
            }
        }
    }

    private static void put(ChunkManager level, int x, int y, int z) {
        if (!PopulatorHelpers.canDecorateAt(level, x, z)) return;
        if (level.getBlockIdAt(x, y, z) == AIR) level.setBlockAt(x, y, z, BASALT);
    }
}
