package cn.nukkit.level.biome.impl.forest;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.biome.type.GrassyBiome;
import cn.nukkit.level.generator.object.tree.ObjectPoplarTree;
import cn.nukkit.level.generator.populator.impl.tree.PopulatorTreeFeature;

/**
 * 斑驳森林：默认草方块/泥土覆盖，继承草类植被并生成多色白杨树；原版 small_patch 噪声大于 1.2 的砂土斑块未建模。
 * <p>
 * Dappled forest: default grass/dirt cover with inherited grass vegetation and multi-colour poplars;
 * the vanilla coarse-dirt patches above small_patch noise 1.2 are not modeled.
 */
public class DappledForestBiome extends GrassyBiome {
    private static final int[] POPLAR_LEAVES = {
            BlockID.ORANGE_POPLAR_LEAVES, BlockID.RED_POPLAR_LEAVES, BlockID.YELLOW_POPLAR_LEAVES
    };

    public DappledForestBiome() {
        super();
        PopulatorTreeFeature trees = new PopulatorTreeFeature(random ->
                new ObjectPoplarTree(POPLAR_LEAVES[random.nextBoundedInt(POPLAR_LEAVES.length)]));
        trees.setBaseAmount(4);
        trees.setRandomAmount(3);
        this.addPopulator(trees);
        this.setBaseHeight(0.1F);
        this.setHeightVariation(0.2F);
    }

    @Override
    public String getName() {
        return "Dappled Forest";
    }
}
