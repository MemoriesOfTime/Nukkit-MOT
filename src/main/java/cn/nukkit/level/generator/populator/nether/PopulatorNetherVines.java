package cn.nukkit.level.generator.populator.nether;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.populator.helper.PopulatorHelpers;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.NukkitRandom;

/**
 * 绯红森林洞顶的垂泪藤，以及诡异森林地面的缠怨藤。
 * <p>
 * Weeping vines on the ceilings of crimson forests and twisting vines on the floors of warped ones.
 * <p>
 * Modelled after WeepingVinesFeature and TwistingVinesFeature of
 * <a href="https://www.minecraft.net/">Minecraft</a> Java Edition.
 */
public class PopulatorNetherVines extends Populator {
    /** 藤蔓末端停止生长的年龄。<p>The age at which the tip of a vine no longer grows. */
    private static final int MAX_AGE = 25;

    private final boolean weeping;

    public PopulatorNetherVines(boolean weeping) {
        this.weeping = weeping;
    }

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        int biome = (weeping ? EnumBiome.CRIMSON_FOREST : EnumBiome.WARPED_FOREST).id;
        for (int i = 0; i < 10; i++) {
            int x = random.nextBoundedInt(16), y = 33 + random.nextBoundedInt(88), z = random.nextBoundedInt(16);
            if (chunk.getBiomeId(x, 64, z) != biome || chunk.getBlockId(x, y, z) != AIR) continue;
            y = findSurface(level, chunkX << 4 | x, y, chunkZ << 4 | z);
            if (y < 0) continue;
            for (int j = weeping ? 40 : 24; j > 0; j--) {
                int vineX = (chunkX << 4 | x) + random.nextBoundedInt(7) - random.nextBoundedInt(7);
                int vineZ = (chunkZ << 4 | z) + random.nextBoundedInt(7) - random.nextBoundedInt(7);
                int vineY = findSurface(level, vineX, y, vineZ);
                if (vineY < 0) continue;
                int length = 1 + random.nextBoundedInt(8);
                if (random.nextBoundedInt(6) == 0) length *= 2;
                if (random.nextBoundedInt(5) == 0) length = 1;
                grow(level, vineX, vineY, vineZ, length, random.nextBoundedInt(MAX_AGE));
            }
        }
    }

    // 朝生长方向的反面最多移动 12 格，找到附着处。Moves up to 12 blocks against the direction of growth to find a hold.
    private int findSurface(ChunkManager level, int x, int y, int z) {
        for (int i = 0; i < 12 && y > 32 && y < 122; i++) {
            int hold = level.getBlockIdAt(x, weeping ? y + 1 : y - 1, z);
            if (level.getBlockIdAt(x, y, z) != AIR) return -1;
            if (hold == NETHERRACK || hold == BLOCK_NETHER_WART_BLOCK || hold == WARPED_WART_BLOCK || hold == WARPED_NYLIUM) return y;
            y += weeping ? 1 : -1;
        }
        return -1;
    }

    private void grow(ChunkManager level, int x, int y, int z, int length, int age) {
        if (!PopulatorHelpers.canDecorateAt(level, x, z)) return;
        for (int i = 0; i < length; i++) {
            int blockY = weeping ? y - i : y + i;
            if (blockY <= 32 || level.getBlockIdAt(x, blockY, z) != AIR) return;
            level.setBlockAt(x, blockY, z, weeping ? WEEPING_VINES : TWISTING_VINES, Math.min(MAX_AGE, age + i));
        }
    }
}
