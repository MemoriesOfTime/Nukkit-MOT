package cn.nukkit.level.biome.impl.nether;

import cn.nukkit.level.generator.populator.impl.PopulatorNetherFire;
import cn.nukkit.level.generator.populator.nether.PopulatorBasaltPillar;
import cn.nukkit.level.generator.populator.nether.PopulatorSoulsandFossils;

public class SoulSandValleyBiome extends NetherBiome {
    public SoulSandValleyBiome() {
        addPopulator(new PopulatorBasaltPillar());
        addPopulator(new PopulatorSoulsandFossils());
        addPopulator(new PopulatorNetherFire(SOUL_FIRE, SOUL_SOIL));
    }

    @Override
    public String getName() {
        return "Soulsand Valley";
    }
}
