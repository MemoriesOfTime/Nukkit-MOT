package cn.nukkit.level.generator.populator.impl.tree;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.object.tree.ObjectMangroveTree;
import cn.nukkit.level.generator.object.tree.TreeGenerator;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.NukkitMath;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;

import java.util.function.Function;

/**
 * 按群系播撒自定义树木，复用樱花、红树林、苍白橡树与白杨生成器。
 * <p>
 * Scatters custom biome trees backed by the cherry, mangrove, pale oak and poplar generators.
 */
public class PopulatorTreeFeature extends Populator {
    private final Function<NukkitRandom, TreeGenerator> factory;
    private int randomAmount;
    private int baseAmount;

    public PopulatorTreeFeature(Function<NukkitRandom, TreeGenerator> factory) {
        this.factory = factory;
    }

    public void setRandomAmount(int randomAmount) {
        this.randomAmount = randomAmount;
    }

    public void setBaseAmount(int baseAmount) {
        this.baseAmount = baseAmount;
    }

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        int amount = random.nextBoundedInt(this.randomAmount + 1) + this.baseAmount;
        for (int i = 0; i < amount; i++) {
            int x = NukkitMath.randomRange(random, chunkX << 4, (chunkX << 4) + 15);
            int z = NukkitMath.randomRange(random, chunkZ << 4, (chunkZ << 4) + 15);
            if (chunk != null && !EnumBiome.canPlant(this, chunk.getBiomeId(x & 15, z & 15), level)) continue;
            Vector3 pos = new Vector3(x, 0, z);
            if (findGround(level, pos, chunk)) {
                this.factory.apply(random).generate(level, random, pos);
            }
        }
    }

    private static boolean findGround(ChunkManager level, Vector3 pos, FullChunk chunk) {
        int x = pos.getFloorX(), z = pos.getFloorZ();
        int waterDepth = 0;
        for (int y = level.getMaxBlockY(); y >= level.getMinBlockY(); --y) {
            int id = level.getBlockIdAt(x, y, z);
            if (id == BlockID.AIR || id == BlockID.SNOW_LAYER) continue;
            if (id == BlockID.WATER || id == BlockID.STILL_WATER) {
                if (chunk == null || chunk.getBiomeId(x & 15, z & 15) != EnumBiome.MANGROVE_SWAMP.id) return false;
                if (++waterDepth > ObjectMangroveTree.ROOT_HEIGHT) return false;
                continue;
            }
            if (id != BlockID.GRASS && id != BlockID.DIRT && id != BlockID.MUD) return false;
            pos.y = y + 1;
            return true;
        }
        return false;
    }
}
