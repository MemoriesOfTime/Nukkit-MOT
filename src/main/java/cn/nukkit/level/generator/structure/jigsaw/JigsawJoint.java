package cn.nukkit.level.generator.structure.jigsaw;

/**
 * 连接点接头类型：对齐（顶部朝向必须一致）或可滚动（任意顶部朝向）。
 * <p>
 * Connector joint type: aligned (tops must match) or rollable (top orientation is ignored).
 */
public enum JigsawJoint {

    /**
     * 两段连接点的顶部朝向必须一致。
     * <p>
     * The two connector tops must face the same way.
     */
    ALIGNED,

    /**
     * 忽略顶部朝向，只要正面相对即可连接，用于竖直/管道类连接。
     * <p>
     * Ignores top orientation and only requires opposite fronts, as used by vertical or pipe-like links.
     */
    ROLLABLE
}
