package cn.nukkit.level.format.modernanvil.mapping;

/**
 * 区段导出时用于重算形状的只读邻居视图。
 * <p>
 * Read-only neighbour view for recomputing shapes during section export.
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
