package cn.nukkit.level.biome.impl.roofedforest;

import cn.nukkit.level.biome.type.GrassyBiome;
import cn.nukkit.level.generator.object.tree.ObjectPaleOakTree;
import cn.nukkit.level.generator.populator.impl.tree.PopulatorTreeFeature;

/**
 * 苍白花园：默认草方块/泥土覆盖，继承草类植被并生成苍白橡树。
 * <p>
 * Pale garden: default grass/dirt cover with inherited grass vegetation and pale oak trees.
 */
public class PaleGardenBiome extends GrassyBiome {

    public PaleGardenBiome() {
        super();
        PopulatorTreeFeature trees = new PopulatorTreeFeature(random -> new ObjectPaleOakTree());
        trees.setBaseAmount(3);
        trees.setRandomAmount(2);
        this.addPopulator(trees);
        this.setBaseHeight(0.1F);
        this.setHeightVariation(0.2F);
    }

    @Override
    public String getName() {
        return "Pale Garden";
    }
}
