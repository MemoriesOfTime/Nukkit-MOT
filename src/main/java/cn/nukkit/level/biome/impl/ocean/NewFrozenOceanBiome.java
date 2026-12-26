package cn.nukkit.level.biome.impl.ocean;

import cn.nukkit.level.generator.populator.impl.WaterIcePopulator;

public class NewFrozenOceanBiome extends OceanBiome {

    public NewFrozenOceanBiome() {
        this.addPopulator(new WaterIcePopulator());
    }

    @Override
    public String getName() {
        return "Frozen Ocean";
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
