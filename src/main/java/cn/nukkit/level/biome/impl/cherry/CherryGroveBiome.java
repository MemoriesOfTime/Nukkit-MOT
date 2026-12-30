package cn.nukkit.level.biome.impl.cherry;

import cn.nukkit.level.biome.type.GrassyBiome;
import cn.nukkit.level.generator.object.tree.ObjectCherryTree;
import cn.nukkit.level.generator.populator.impl.PopulatorOreVeins;
import cn.nukkit.level.generator.populator.impl.tree.PopulatorTreeFeature;

/**
 * 樱花树林：山地风格草甸地表，沿用草方块/泥土覆盖、草类植被与樱花树。
 * <p>
 * Cherry grove: a mountain-style grassy biome using grass/dirt cover, grass vegetation and cherry trees.
 */
public class CherryGroveBiome extends GrassyBiome {

    public CherryGroveBiome() {
        super();
        this.addPopulator(PopulatorOreVeins.mountains());

        PopulatorTreeFeature trees = new PopulatorTreeFeature(random -> new ObjectCherryTree());
        trees.setBaseAmount(3);
        trees.setRandomAmount(2);
        this.addPopulator(trees);
        this.setBaseHeight(1.0F);
        this.setHeightVariation(0.3F);
    }

    @Override
    public String getName() {
        return "Cherry Grove";
    }
}
