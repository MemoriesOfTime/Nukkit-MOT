package cn.nukkit.level.biome.impl.swamp;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.biome.type.GrassyBiome;
import cn.nukkit.level.generator.object.tree.ObjectMangroveTree;
import cn.nukkit.level.generator.populator.impl.PopulatorLilyPad;
import cn.nukkit.level.generator.populator.impl.tree.PopulatorTreeFeature;

/**
 * 红树林沼泽：泥土地表、红树林与睡莲。
 * <p>
 * Mangrove swamp: mud surface with mangrove trees and lily pads.
 */
public class MangroveSwampBiome extends GrassyBiome {

    public MangroveSwampBiome() {
        super();

        PopulatorTreeFeature trees = new PopulatorTreeFeature(random -> new ObjectMangroveTree());
        trees.setBaseAmount(3);
        trees.setRandomAmount(2);
        this.addPopulator(trees);

        PopulatorLilyPad lilypad = new PopulatorLilyPad();
        lilypad.setBaseAmount(4);
        lilypad.setRandomAmount(2);
        this.addPopulator(lilypad);

        this.setBaseHeight(-0.2F);
        this.setHeightVariation(0.1F);
    }

    @Override
    public String getName() {
        return "Mangrove Swamp";
    }

    @Override
    public int getSurfaceId(int x, int y, int z) {
        return BlockID.MUD << Block.DATA_BITS;
    }

    @Override
    public int getGroundId(int x, int y, int z) {
        return BlockID.MUD << Block.DATA_BITS;
    }
}
