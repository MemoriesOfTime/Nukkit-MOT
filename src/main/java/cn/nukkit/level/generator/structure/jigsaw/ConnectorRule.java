package cn.nukkit.level.generator.structure.jigsaw;

import cn.nukkit.math.BlockFace;

/**
 * 单个连接点的覆盖规则：手工指定朝向、接头、名字/目标名和下一个池。
 * <p>
 * Per-connector override: facing, joint, connector/target names and the next pool. All fields are
 * optional; unset ones fall back to template geometry or the template's vanilla orientation. Facing
 * and top are template-local and are rotated together with the piece.
 * <p>
 * 名字匹配与原版 {@code JigsawBlock.canAttach} 一致：只比较源连接点的 target 与目标连接点的 name，
 * 空串只匹配空串，不做通配。
 * <p>
 * Name matching follows vanilla {@code JigsawBlock.canAttach}: only the source target is compared with
 * the target name, and an empty string matches only an empty string, never a wildcard.
 */
public final class ConnectorRule {

    private final BlockFace facing;
    private final BlockFace top;
    private final JigsawJoint joint;
    private final String name;
    private final String target;
    private final String pool;

    private ConnectorRule(Builder builder) {
        this.facing = builder.facing;
        this.top = builder.top;
        this.joint = builder.joint;
        this.name = builder.name;
        this.target = builder.target;
        this.pool = builder.pool;
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * 手工指定的模板本地朝外方向；{@code null} 表示按模板几何推导。
     * <p>
     * Explicit template-local outward face, or {@code null} to infer it from template geometry.
     */
    public BlockFace facing() {
        return this.facing;
    }

    /**
     * 模板本地顶部朝向；{@code null} 表示按朝向推导。
     * <p>
     * Template-local top face, or {@code null} to derive it from the facing.
     */
    public BlockFace top() {
        return this.top;
    }

    /**
     * 接头类型；{@code null} 表示水平连接用 {@link JigsawJoint#ALIGNED}、竖直连接用
     * {@link JigsawJoint#ROLLABLE}。
     * <p>
     * Joint type, or {@code null} for the default (aligned horizontal, rollable vertical).
     */
    public JigsawJoint joint() {
        return this.joint;
    }

    /**
     * 本连接点提供的名字（供对方 {@code target} 匹配），空串只匹配空串。
     * <p>
     * Name offered by this connector for the peer's {@code target}; an empty string matches only an
     * empty string.
     */
    public String name() {
        return this.name;
    }

    /**
     * 本连接点要求的对方名字，空串只匹配空串。
     * <p>
     * Name required from the peer; an empty string matches only an empty string.
     */
    public String target() {
        return this.target;
    }

    /**
     * 本连接点优先使用的下一个池名，空串表示继承条目/池的配置。
     * <p>
     * Preferred next pool for this connector, empty to inherit the element/pool setting.
     */
    public String pool() {
        return this.pool;
    }

    public static final class Builder {

        private BlockFace facing;
        private BlockFace top;
        private JigsawJoint joint;
        private String name = "";
        private String target = "";
        private String pool = "";

        private Builder() {
        }

        public Builder facing(BlockFace facing) {
            this.facing = facing;
            return this;
        }

        public Builder top(BlockFace top) {
            this.top = top;
            return this;
        }

        public Builder joint(JigsawJoint joint) {
            this.joint = joint;
            return this;
        }

        public Builder name(String name) {
            this.name = Jigsaws.normalizeKey(name);
            return this;
        }

        public Builder target(String target) {
            this.target = Jigsaws.normalizeKey(target);
            return this;
        }

        public Builder pool(String pool) {
            this.pool = Jigsaws.normalizeKey(pool);
            return this;
        }

        public ConnectorRule build() {
            return new ConnectorRule(this);
        }
    }
}
