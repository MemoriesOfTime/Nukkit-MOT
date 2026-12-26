package cn.nukkit.level.biome.impl.extremehills;

import cn.nukkit.block.Block;
import cn.nukkit.level.generator.noise.nukkit.f.SimplexF;
import cn.nukkit.level.generator.populator.impl.WaterIcePopulator;
import cn.nukkit.math.NukkitRandom;

/**
 * Snow and ice over a packed ice base.
 *
 * @author Kanelucky
 */
public class FrozenPeaksBiome extends ExtremeHillsBiome {
    private static final SimplexF ICE_NOISE = new SimplexF(NukkitRandom.seeded(1), 2, 0.5f, 1f / 32);

    public FrozenPeaksBiome() {
        super(false);

        this.addPopulator(new WaterIcePopulator());

        this.setBaseHeight(1.6F);
        this.setHeightVariation(0.45F);
    }

    @Override
    public String getName() {
        return "Frozen Peaks";
    }

    @Override
    public int getSurfaceId(int x, int y, int z) {
        float noise = ICE_NOISE.noise2D(x, z, true);
        return (noise >= 0 && noise <= 0.2f ? PACKED_ICE : SNOW_BLOCK) << Block.DATA_BITS;
    }

    @Override
    public int getGroundId(int x, int y, int z) {
        return PACKED_ICE << Block.DATA_BITS;
    }

    @Override
    public int getCoverId(int x, int z) {
        return SNOW_LAYER << Block.DATA_BITS;
    }

    @Override
    public boolean isFreezing() {
        return true;
    }

    @Override
    public boolean canRain() {
        return false;
    }
}
