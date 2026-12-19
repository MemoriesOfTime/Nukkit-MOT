package cn.nukkit.level.generator.populator.nether;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.populator.type.PopulatorJigsawStructure;
import cn.nukkit.level.generator.structure.BastionStructure;
import cn.nukkit.level.generator.structure.jigsaw.JigsawLayout;
import cn.nukkit.math.NukkitRandom;

/**
 * 下界堡垒遗迹：与下界要塞共享 30×30 区块的复杂结构区域，起始件固定放在 Y=33。
 * <p>
 * Nether bastion remnants: share the 30x30-chunk nether complex region with fortresses and start at
 * Y=33.
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>).
 * 区域选择沿用 {@code NetherComplexPlacement}，要塞 populator 通过同一组静态方法共用区域与类型选择。
 * <p>
 * Region selection follows {@code NetherComplexPlacement}; the fortress populator shares the region
 * and type selection through the same static methods.
 */
public final class PopulatorBastion extends PopulatorJigsawStructure {

    private static final int ORIGIN_Y = 33;

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        if (chunk.getBiomeId(7, ORIGIN_Y, 7) == EnumBiome.BASALT_DELTAS.id) {
            return;
        }
        long seed = level.getSeed();
        if (!NetherComplexPlacement.isStart(seed, chunkX, chunkZ)) {
            return;
        }
        NukkitRandom layoutRandom = NetherComplexPlacement.postSpreadRandom(seed, chunkX, chunkZ);
        if (!NetherComplexPlacement.isBastion(layoutRandom)) {
            return;
        }

        JigsawLayout layout = BastionStructure.layout(level, chunkX << 4, ORIGIN_Y, chunkZ << 4, layoutRandom);
        if (layout.isEmpty()) {
            return;
        }
        this.whenChunksPopulated(new Start(chunk, 0), layout.bounds(), world -> {
            BastionStructure.place(level, layout);
            BastionStructure.postProcess(level, layout);
        });
    }
}
