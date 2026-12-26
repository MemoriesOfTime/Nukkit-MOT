package cn.nukkit.level.generator.structure.jigsaw;

/**
 * 连接点的池名缺失或为别名时，由当前布局解析。
 * <p>
 * Resolves missing or aliased connector pools for the current layout.
 */
@FunctionalInterface
public interface JigsawRouter {

    /**
     * 返回下一个池名；返回 {@code null} 或空串表示该连接点不展开。
     * <p>
     * Next pool name, or {@code null}/empty to leave the connector unexpanded.
     */
    String nextPool(JigsawPiece parent, JigsawConnector connector);
}
