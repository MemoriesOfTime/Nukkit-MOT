package cn.nukkit.level.generator.structure.jigsaw;

/**
 * {@link Projection#TERRAIN_MATCHING} 使用的地表高度查询：给定列返回首个可放置高度。
 * <p>
 * Surface-height probe used by {@link Projection#TERRAIN_MATCHING}: the first free height of a column.
 * The structure implementer supplies it from its own generator/heightmap access.
 */
@FunctionalInterface
public interface TerrainHeight {

    /**
     * 列 {@code (x, z)} 的首个自由高度（世界 Y）。
     * <p>
     * First free world Y of column {@code (x, z)}.
     */
    int getFirstFreeHeight(int x, int z);
}
