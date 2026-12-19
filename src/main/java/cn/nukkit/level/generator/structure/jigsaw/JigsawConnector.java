package cn.nukkit.level.generator.structure.jigsaw;

import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;

import java.util.List;

/**
 * 一个已随结构件旋转、定位到世界的连接点。
 * <p>
 * A connector rotated with its piece and positioned in the world.
 * <p>
 * {@link #facings()} 是候选朝外方向：侧车提供原版朝向时只有一个，缺少数据时才由几何推导出多个；
 * 实际连接时按顺序尝试。名字/目标名/池名均已去掉命名空间。
 * <p>
 * {@link #facings()} holds candidate outward faces: exactly one when the sidecar supplies the vanilla
 * orientation, several only when geometry inference is needed; attachment tries them in order. Names
 * and pools are namespace-stripped.
 */
public final class JigsawConnector {

    private final int index;
    private final int localX;
    private final int localY;
    private final int localZ;
    private final int worldX;
    private final int worldY;
    private final int worldZ;
    private final List<BlockFace> facings;
    private final BlockFace topOverride;
    private final JigsawJoint jointOverride;
    private final String name;
    private final String target;
    private final String pool;

    JigsawConnector(LocalConnector local, BlockVector3 origin) {
        this.index = local.index();
        this.localX = local.x();
        this.localY = local.y();
        this.localZ = local.z();
        this.worldX = origin.getX() + local.rotatedX();
        this.worldY = origin.getY() + local.y();
        this.worldZ = origin.getZ() + local.rotatedZ();
        this.facings = local.facings();
        this.topOverride = local.top();
        this.jointOverride = local.joint();
        this.name = local.name();
        this.target = local.target();
        this.pool = local.pool();
    }

    /**
     * 在模板 jigsaw 列表中的下标。
     * <p>
     * Index in the template's jigsaw list.
     */
    public int index() {
        return this.index;
    }

    public int localX() {
        return this.localX;
    }

    public int localY() {
        return this.localY;
    }

    public int localZ() {
        return this.localZ;
    }

    public int worldX() {
        return this.worldX;
    }

    public int worldY() {
        return this.worldY;
    }

    public int worldZ() {
        return this.worldZ;
    }

    public BlockVector3 worldPosition() {
        return new BlockVector3(this.worldX, this.worldY, this.worldZ);
    }

    public BlockVector3 localPosition() {
        return new BlockVector3(this.localX, this.localY, this.localZ);
    }

    /**
     * 候选朝外方向（已旋转）；侧车提供原版朝向时只有一个，需要几何推导时可能有多个。
     * <p>
     * Candidate outward faces after rotation; exactly one when the sidecar supplies the vanilla
     * orientation, possibly several when geometry inference is needed.
     */
    public List<BlockFace> facings() {
        return this.facings;
    }

    /**
     * 本连接点提供的名字，空串只匹配空串。
     * <p>
     * Name offered by this connector; an empty string matches only an empty string.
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
     * 本连接点优先使用的下一个池，空串表示继承条目/池配置。
     * <p>
     * Preferred next pool of this connector; empty inherits the element/pool setting.
     */
    public String pool() {
        return this.pool;
    }

    /**
     * 指定朝外方向上的接头类型：未覆盖时水平用 ALIGNED、竖直用 ROLLABLE。
     * <p>
     * Joint type for a face: default aligned for horizontal, rollable for vertical.
     */
    public JigsawJoint jointFor(BlockFace face) {
        if (this.jointOverride != null) {
            return this.jointOverride;
        }
        return face.getAxis() == BlockFace.Axis.Y ? JigsawJoint.ROLLABLE : JigsawJoint.ALIGNED;
    }

    /**
     * 指定朝外方向上的顶部朝向：水平面朝上，向下的正面朝北，向上的正面朝南。
     * <p>
     * Top face for a face: up for horizontal faces, north for a downward front, south for an upward front.
     */
    public BlockFace topFor(BlockFace face) {
        if (this.topOverride != null) {
            return this.topOverride;
        }
        return switch (face) {
            case DOWN -> BlockFace.NORTH;
            case UP -> BlockFace.SOUTH;
            default -> BlockFace.UP;
        };
    }

    @Override
    public String toString() {
        return "JigsawConnector{" + this.index + " @ " + this.worldX + "," + this.worldY + "," + this.worldZ
                + " " + this.facings + '}';
    }
}
