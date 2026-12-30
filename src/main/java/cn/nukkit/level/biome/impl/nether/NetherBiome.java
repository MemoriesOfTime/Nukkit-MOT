package cn.nukkit.level.biome.impl.nether;

import cn.nukkit.level.biome.Biome;

public abstract class NetherBiome extends Biome {
    @Override
    public boolean canRain() {
        return false;
    }
}
