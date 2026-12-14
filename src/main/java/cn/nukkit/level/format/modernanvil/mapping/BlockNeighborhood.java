package cn.nukkit.level.format.modernanvil.mapping;

/**
 * Read-only peek at the blocks around a section while it is being serialized.
 * <p>
 * Java Edition stores several shapes that Bedrock derives on the client (stair {@code shape}, fence
 * and pane connections, fence gate {@code in_wall}), so the writer has to look at the neighbours.
 * The chunk supplies this view: cells inside it are always readable, cells in other chunks only when
 * they are already loaded.
 * <p>
 * 序列化 section 时对周围方块的只读视图。Java 版把楼梯 {@code shape}、栅栏/铁栏杆连接、
 * 栅栏门 {@code in_wall} 这类形状落在存档里，而 Bedrock 由客户端推导，因此写出时必须看邻居。
 */
@FunctionalInterface
public interface BlockNeighborhood {

    /**
     * @param x chunk-local x, may be outside {@code 0..15}
     * @param y absolute block y
     * @param z chunk-local z, may be outside {@code 0..15}
     * @return the Bedrock full id there, {@code 0} for air, or {@code -1} when unknown (unloaded
     * chunk, outside the world, or serializing off the main thread)
     */
    int fullIdAt(int x, int y, int z);

    /** Used when no neighbour data is available: everything is treated as unknown. */
    BlockNeighborhood NONE = (x, y, z) -> -1;
}
