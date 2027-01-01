package cn.nukkit.level.generator.populator.helper;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.format.FullChunk;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;

/**
 * @author DaPorkchop_
 */
public final class PopulatorHelpers implements BlockID {

    private static final IntSet nonSolidBlocks = new IntOpenHashSet();
    private static final IntSet nonOceanSolidBlocks = new IntOpenHashSet();

    static {
        nonSolidBlocks.add(AIR);
        nonSolidBlocks.add(LEAVES);
        nonSolidBlocks.add(LEAVES2);
        nonSolidBlocks.add(SNOW_LAYER);
        nonSolidBlocks.add(TALL_GRASS);

        nonOceanSolidBlocks.add(AIR);
        nonOceanSolidBlocks.add(WATER);
        nonOceanSolidBlocks.add(STILL_WATER);
        nonOceanSolidBlocks.add(ICE);
        nonOceanSolidBlocks.add(PACKED_ICE);
        nonOceanSolidBlocks.add(BLUE_ICE);
    }

    private PopulatorHelpers() {
    }

    /**
     * 同一群系的树木填充器由不同区块共用，查找地面时不能缓存当前世界。
     * <p>
     * Tree populators are shared across chunks, so ground lookup must not retain the current world.
     */
    public static int findTreeY(ChunkManager level, int x, int z) {
        for (int y = level.getMaxBlockY(); y > 0; y--) {
            int block = level.getBlockIdAt(x, y, z);
            if (block == DIRT || block == GRASS || block == SNOW_BLOCK) return y + 1;
            if (block != AIR && block != SNOW_LAYER) return -1;
        }
        return -1;
    }

    public static boolean canDecorateAt(ChunkManager level, int blockX, int blockZ) {
        var chunk = level.getChunk(blockX >> 4, blockZ >> 4);
        return chunk != null && !chunk.isStructureProtected();
    }

    public static boolean canGrassStay(int x, int y, int z, FullChunk chunk) {
        return EnsureCover.ensureCover(x, y, z, chunk) && EnsureGrassBelow.ensureGrassBelow(x, y, z, chunk);
    }

    public static boolean isNonSolid(int id)   {
        return nonSolidBlocks.contains(id);
    }
    
    public static boolean isNonOceanSolid(int id) {
        return nonOceanSolidBlocks.contains(id);
    }
}
