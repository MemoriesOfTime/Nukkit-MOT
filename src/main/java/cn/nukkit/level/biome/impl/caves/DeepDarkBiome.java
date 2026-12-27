package cn.nukkit.level.biome.impl.caves;

import cn.nukkit.level.biome.Biome;

/**
 * 深暗之域：地下洞穴群系，保留默认降雨标记，不生成专属地表覆盖。
 * <p>
 * Deep dark: an underground cave biome that keeps the default rain flag and has no dedicated surface cover.
 */
public class DeepDarkBiome extends Biome {

    public DeepDarkBiome() {
        this.setBaseHeight(0.1F);
        this.setHeightVariation(0.2F);
    }

    @Override
    public String getName() {
        return "Deep Dark";
    }
}
