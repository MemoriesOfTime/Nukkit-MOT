package cn.nukkit.level.biome.impl.nether;

import cn.nukkit.level.generator.populator.nether.BasaltDeltaLavaPopulator;
import cn.nukkit.level.generator.populator.nether.BasaltDeltaPillarPopulator;

public class BasaltDeltasBiome extends NetherBiome {
    public BasaltDeltasBiome() {
        addPopulator(new BasaltDeltaLavaPopulator());
        addPopulator(new BasaltDeltaPillarPopulator());
    }

    @Override
    public String getName() {
        return "Basalt Deltas";
    }
}
