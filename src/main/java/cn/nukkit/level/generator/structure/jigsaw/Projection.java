package cn.nukkit.level.generator.structure.jigsaw;

/**
 * 池条目的投影方式：刚性贴合连接点，或贴地匹配地形高度。
 * <p>
 * Pool element projection: rigid attachment to the connector, or terrain-matched placement.
 */
public enum Projection {

    /**
     * 所有连接点按连接器坐标对齐，结构件保持原版高度。
     * <p>
     * Connectors align exactly; pieces keep their template height.
     */
    RIGID,

    /**
     * 连接点落在源连接器处的地表高度上；未提供 {@link TerrainHeight} 时退化为 {@link #RIGID}。
     * <p>
     * The connector sits on the surface height at the source connector; falls back to
     * {@link #RIGID} when no {@link TerrainHeight} is supplied.
     */
    TERRAIN_MATCHING
}
