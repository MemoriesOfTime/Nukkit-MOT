package cn.nukkit.level.biome.impl.caves;

import cn.nukkit.level.biome.Biome;

/**
 * 硫磺洞穴：地下洞穴群系，保留默认降雨标记，不生成专属地表覆盖。
 * <p>
 * Sulfur caves: an underground cave biome that keeps the default rain flag and has no dedicated surface cover.
 */
public class SulfurCavesBiome extends Biome {

    public SulfurCavesBiome() {
        this.setBaseHeight(0.1F);
        this.setHeightVariation(0.2F);
    }

    @Override
    public String getName() {
        return "Sulfur Caves";
    }
}
