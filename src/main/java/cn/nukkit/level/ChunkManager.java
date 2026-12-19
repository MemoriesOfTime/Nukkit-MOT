package cn.nukkit.level;

import cn.nukkit.block.BlockLayer;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.ChunkVector2;
import org.jetbrains.annotations.NotNull;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public interface ChunkManager extends BlockLayerWriter {

    int getBlockIdAt(int x, int y, int z, int layer);
    int getBlockIdAt(int x, int y, int z);

    default int getBlockIdAt(int x, int y, int z, BlockLayer layer) {
        return getBlockIdAt(x, y, z, layer.ordinal());
    }

    void setBlockFullIdAt(int x, int y, int z, int layer, int fullId);

    default void setBlockFullIdAt(int x, int y, int z, BlockLayer layer, int fullId) {
        setBlockFullIdAt(x, y, z, layer.ordinal(), fullId);
    }

    void setBlockFullIdAt(int x, int y, int z, int fullId);

    void setBlockIdAt(int x, int y, int z, int layer, int id);

    default void setBlockIdAt(int x, int y, int z, BlockLayer layer, int id) {
        setBlockIdAt(x, y, z, layer.ordinal(), id);
    }

    void setBlockIdAt(int x, int y, int z, int id);

    @Override
    boolean setBlockAtLayer(int x, int y, int z, int layer, int id, int data);

    @Override
    default boolean setBlockAtLayer(int x, int y, int z, int layer, int id) {
        return setBlockAtLayer(x, y, z, layer, id, 0);
    }

    default void setBlockAt(int x, int y, int z, int id) {
        setBlockAt(x, y, z, id, 0);
    }

    void setBlockAt(int x, int y, int z, int id, int data);

    int getBlockDataAt(int x, int y, int z, int layer);

    default int getBlockDataAt(int x, int y, int z, BlockLayer layer) {
        return getBlockDataAt(x, y, z, layer.ordinal());
    }

    int getBlockDataAt(int x, int y, int z);

    void setBlockDataAt(int x, int y, int z, int layer, int data);

    default void setBlockDataAt(int x, int y, int z, BlockLayer layer, int data) {
        setBlockDataAt(x, y, z, layer.ordinal(), data);
    }

    void setBlockDataAt(int x, int y, int z, int data);

    BaseFullChunk getChunk(int chunkX, int chunkZ);

    default BaseFullChunk getChunk(@NotNull ChunkVector2 pos) {
        return getChunk(pos.getX(), pos.getZ());
    }

    void setChunk(int chunkX, int chunkZ);

    void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk);

    long getSeed();

    int getMinBlockY();

    int getMaxBlockY();
}
