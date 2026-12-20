package cn.nukkit.level.biome.impl.caves;

import cn.nukkit.level.biome.Biome;

/**
 * 繁茂洞穴：地下洞穴群系，降雨关闭，不生成专属地表覆盖。
 * <p>
 * Lush caves: an underground cave biome with rain disabled and no dedicated surface cover.
 */
public class LushCavesBiome extends Biome {

    public LushCavesBiome() {
        this.setBaseHeight(0.1F);
        this.setHeightVariation(0.2F);
    }

    @Override
    public String getName() {
        return "Lush Caves";
    }

    @Override
    public boolean canRain() {
        return false;
    }
}
