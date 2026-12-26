package cn.nukkit.level.biome.impl.caves;

import cn.nukkit.level.biome.Biome;
import cn.nukkit.level.generator.populator.impl.WaterIcePopulator;

/**
 * 冰洞群系：低温冻结水体，关闭降雨。
 * <p>
 * Ice caves: freezes water and disables rain.
 */
public class IceCavesBiome extends Biome {

    public IceCavesBiome() {
        this.addPopulator(new WaterIcePopulator());
        this.setBaseHeight(0.1F);
        this.setHeightVariation(0.2F);
    }

    @Override
    public String getName() {
        return "Ice Caves";
    }

    @Override
    public boolean canRain() {
        return false;
    }

    @Override
    public boolean isFreezing() {
        return true;
    }
}
