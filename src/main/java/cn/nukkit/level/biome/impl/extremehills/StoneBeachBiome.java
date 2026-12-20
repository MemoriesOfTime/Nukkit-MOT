package cn.nukkit.level.biome.impl.extremehills;

import cn.nukkit.block.Block;
import cn.nukkit.level.biome.type.CoveredBiome;
import cn.nukkit.level.generator.noise.nukkit.f.SimplexF;
import cn.nukkit.math.NukkitRandom;

/**
 * @author DaPorkchop_
 * <p>
 * Exposed stone with gravel patches along low-erosion coasts.
 */
public class StoneBeachBiome extends CoveredBiome {
    private static final SimplexF GRAVEL_NOISE = new SimplexF(NukkitRandom.seeded(2), 2, 0.5f, 1f / 32);

    public StoneBeachBiome() {
        this.setBaseHeight(0.1f);
        this.setHeightVariation(0.8f);
    }

    @Override
    public int getSurfaceDepth(int x, int y, int z) {
        return 1;
    }

    @Override
    public int getSurfaceId(int x, int y, int z) {
        return (Math.abs(GRAVEL_NOISE.noise2D(x, z, true)) <= 0.05f ? GRAVEL : STONE) << Block.DATA_BITS;
    }

    @Override
    public int getGroundDepth(int x, int y, int z) {
        return 0;
    }

    @Override
    public int getGroundId(int x, int y, int z) {
        return 0;
    }

    @Override
    public String getName() {
        return "Stone Beach";
    }
}
