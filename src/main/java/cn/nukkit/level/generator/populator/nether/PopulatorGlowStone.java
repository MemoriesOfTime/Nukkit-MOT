package cn.nukkit.level.generator.populator.nether;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.populator.helper.PopulatorHelpers;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.NukkitRandom;

/**
 * 悬在洞顶的荧石团。
 * <p>
 * Clusters of glowstone hanging from ceilings.
 * <p>
 * Modelled after GlowstoneFeature of <a href="https://www.minecraft.net/">Minecraft</a> Java Edition.
 */
public class PopulatorGlowStone extends Populator {
    private static final int ATTEMPTS = 24;
    private static final int GROWTH = 1500;

    @Override
    public void populate(final ChunkManager level, final int chunkX, final int chunkZ, final NukkitRandom random, final FullChunk chunk) {
        for (int i = 0; i < ATTEMPTS; i++) {
            int x = random.nextBoundedInt(16), y = 4 + random.nextBoundedInt(119), z = random.nextBoundedInt(16);
            if (chunk.getBlockId(x, y, z) != AIR) continue;
            int above = chunk.getBlockId(x, y + 1, z);
            if (above == NETHERRACK || above == BASALT || above == BLACKSTONE) {
                grow(level, random, chunkX << 4 | x, y, chunkZ << 4 | z);
            }
        }
    }

    private static void grow(ChunkManager level, NukkitRandom random, int x, int y, int z) {
        if (!PopulatorHelpers.canDecorateAt(level, x, z)) return;
        level.setBlockAt(x, y, z, GLOWSTONE);
        for (int i = 0; i < GROWTH; i++) {
            int blockX = x + random.nextBoundedInt(8) - random.nextBoundedInt(8);
            int blockY = y - random.nextBoundedInt(12);
            int blockZ = z + random.nextBoundedInt(8) - random.nextBoundedInt(8);
            if (blockY > 0 && level.getBlockIdAt(blockX, blockY, blockZ) == AIR
                    && touchesOnce(level, blockX, blockY, blockZ) && PopulatorHelpers.canDecorateAt(level, blockX, blockZ)) {
                level.setBlockAt(blockX, blockY, blockZ, GLOWSTONE);
            }
        }
    }

    // 只贴着一块荧石生长，因此枝杈细长。Growing next to a single block only keeps the branches thin.
    private static boolean touchesOnce(ChunkManager level, int x, int y, int z) {
        int count = 0;
        for (BlockFace face : BlockFace.values()) {
            if (level.getBlockIdAt(x + face.getXOffset(), y + face.getYOffset(), z + face.getZOffset()) == BlockID.GLOWSTONE
                    && ++count > 1) return false;
        }
        return count == 1;
    }
}
