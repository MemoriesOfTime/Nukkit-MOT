package cn.nukkit.level.biome.impl.extremehills;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.generator.noise.nukkit.f.SimplexF;
import cn.nukkit.math.NukkitRandom;

/**
 * 裸岩山峰：山体地表以石头为主，噪声阈值范围内出现方解石斑块，地下为石头。
 * <p>
 * Stony peaks: stone mountain surface with calcite patches inside the noise threshold and stone ground.
 */
public class StonyPeaksBiome extends ExtremeHillsBiome {
    private static final SimplexF CALCITE_NOISE = new SimplexF(new NukkitRandom(0), 1f, 0.25f, 0.015625f);

    public StonyPeaksBiome() {
        super(false);
        this.setBaseHeight(1.5F);
        this.setHeightVariation(0.5F);
    }

    @Override
    public String getName() {
        return "Stony Peaks";
    }

    @Override
    public int getSurfaceId(int x, int y, int z) {
        return Math.abs(CALCITE_NOISE.noise2D(x, z, true)) <= 0.0125f
                ? BlockID.CALCITE << Block.DATA_BITS
                : BlockID.STONE << Block.DATA_BITS;
    }

    @Override
    public int getGroundId(int x, int y, int z) {
        return BlockID.STONE << Block.DATA_BITS;
    }
}
