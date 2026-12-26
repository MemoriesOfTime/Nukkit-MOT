package cn.nukkit.level;

import cn.nukkit.block.BlockLayer;

/**
 * 区块可以同时实现多个写入接口，共用默认方法可避免旧实现继承冲突。
 * <p>
 * Shared defaults avoid conflicting overloads for chunks implementing multiple storage interfaces.
 */
public interface BlockLayerWriter {

    boolean setBlockAtLayer(int x, int y, int z, int layer, int id);

    boolean setBlockAtLayer(int x, int y, int z, int layer, int id, int data);

    default boolean setBlockAtLayer(int x, int y, int z, BlockLayer layer, int id) {
        return setBlockAtLayer(x, y, z, layer.ordinal(), id);
    }

    default boolean setBlockAtLayer(int x, int y, int z, BlockLayer layer, int id, int data) {
        return setBlockAtLayer(x, y, z, layer.ordinal(), id, data);
    }
}
