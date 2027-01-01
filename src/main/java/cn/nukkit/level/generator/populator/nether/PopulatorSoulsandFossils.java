package cn.nukkit.level.generator.populator.nether;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.populator.helper.PopulatorHelpers;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.NukkitRandom;

/**
 * 灵魂沙峡谷中的巨兽骨架：一条脊椎，两侧是拱形的肋骨。
 * <p>
 * Skeletons of giant beasts in soul sand valleys: a spine with arched ribs on both sides.
 */
public class PopulatorSoulsandFossils extends Populator {
    // 骨块的朝向。Axes of a bone block.
    private static final int UPRIGHT = 0, ALONG_X = 4, ALONG_Z = 8;

    @Override
    public void populate(final ChunkManager level, final int chunkX, final int chunkZ, final NukkitRandom random, final FullChunk chunk) {
        if (random.nextBoundedInt(4) != 0) return;
        int x = random.nextBoundedInt(16), z = random.nextBoundedInt(16);
        if (chunk.getBiomeId(x, 64, z) != EnumBiome.SOUL_SAND_VALLEY.id) return;
        // 从随机高度向下找地面，各层都可能出现。Search down from a random height, so any level can have one.
        for (int y = 40 + random.nextBoundedInt(70); y > 32; y--) {
            int block = chunk.getBlockId(x, y, z);
            if ((block == SOUL_SAND || block == SOUL_SOIL) && chunk.getBlockId(x, y + 1, z) == AIR) {
                build(level, random, chunkX << 4 | x, y + 1, chunkZ << 4 | z);
                return;
            }
        }
    }

    private static void build(ChunkManager level, NukkitRandom random, int x, int y, int z) {
        boolean alongX = random.nextBoolean();
        int length = 6 + random.nextBoundedInt(8), ribs = 2 + random.nextBoundedInt(3), sunk = random.nextBoundedInt(3);
        int spine = y + ribs - sunk;
        for (int i = 0; i < length; i++) {
            // 残缺的骨架。Some of it has crumbled.
            if (random.nextBoundedInt(9) != 0) bone(level, x, spine, z, alongX, i, 0, alongX ? ALONG_X : ALONG_Z);
            if (i % 2 == 0 || i == length - 1) continue;
            // 中段的肋骨最宽。Ribs are widest in the middle.
            int width = i < 2 || i > length - 3 ? 1 : 2;
            for (int side = -1; side <= 1; side += 2) {
                if (random.nextBoundedInt(7) == 0) continue;
                for (int out = 1; out <= width; out++) bone(level, x, spine, z, alongX, i, side * out, alongX ? ALONG_Z : ALONG_X);
                for (int down = 1; down <= ribs - random.nextBoundedInt(2); down++) {
                    bone(level, x, spine - down, z, alongX, i, side * (width + 1), UPRIGHT);
                }
            }
        }
    }

    private static void bone(ChunkManager level, int x, int y, int z, boolean alongX, int along, int across, int axis) {
        int blockX = x + (alongX ? along : across), blockZ = z + (alongX ? across : along);
        if (!PopulatorHelpers.canDecorateAt(level, blockX, blockZ)) return;
        int block = level.getBlockIdAt(blockX, y, blockZ);
        if (block == AIR || block == SOUL_SAND || block == SOUL_SOIL) level.setBlockAt(blockX, y, blockZ, BONE_BLOCK, axis);
    }
}
