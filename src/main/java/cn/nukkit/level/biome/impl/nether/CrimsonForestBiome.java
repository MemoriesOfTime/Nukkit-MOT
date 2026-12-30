package cn.nukkit.level.biome.impl.nether;

import cn.nukkit.level.generator.populator.nether.CrimsonFungiTreePopulator;
import cn.nukkit.level.generator.populator.nether.CrimsonGrassesPopulator;
import cn.nukkit.level.generator.populator.nether.PopulatorNetherVines;

public class CrimsonForestBiome extends NetherBiome {
    public CrimsonForestBiome() {
        addPopulator(new CrimsonFungiTreePopulator());
        addPopulator(new CrimsonGrassesPopulator());
        addPopulator(new PopulatorNetherVines(true));
    }

    @Override
    public String getName() {
        return "Crimson Forest";
    }
}
