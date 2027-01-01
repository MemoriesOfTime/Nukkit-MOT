package cn.nukkit.level.biome.impl.nether;

import cn.nukkit.level.generator.populator.nether.PopulatorNetherVines;
import cn.nukkit.level.generator.populator.nether.WarpedFungiTreePopulator;
import cn.nukkit.level.generator.populator.nether.WarpedGrassesPopulator;

public class WarpedForestBiome extends NetherBiome {
    public WarpedForestBiome() {
        addPopulator(new WarpedFungiTreePopulator());
        addPopulator(new WarpedGrassesPopulator());
        addPopulator(new PopulatorNetherVines(false));
    }

    @Override
    public String getName() {
        return "Warped Forest";
    }
}
