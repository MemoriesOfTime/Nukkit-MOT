package cn.nukkit.level.generator.structure.jigsaw;

import cn.nukkit.level.generator.math.BoundingBox;
import cn.nukkit.level.generator.structure.StructureRotation;
import cn.nukkit.level.generator.structure.data.JigsawTemplate;
import cn.nukkit.math.BlockVector3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 拼装结果中的一个结构件：模板、池、世界原点、旋转、深度、包围盒和连接点。
 * <p>
 * One assembled piece: template, pool, world origin, rotation, depth, bounding box and connectors.
 * The origin is the rotated minimum corner; rotation is clockwise quarter turns.
 */
public final class JigsawPiece {

    private final PieceSpec spec;
    private final JigsawGeometry geometry;
    private final int x;
    private final int y;
    private final int z;
    private final int depth;
    private final JigsawPiece parent;
    private final JigsawPiece freeScope;
    private final Projection projection;
    private final String poolName;
    private final String nextPool;
    private final BoundingBox bounds;
    private final List<JigsawConnector> connectors;
    private final java.util.Map<Integer, Integer> finalStates;

    JigsawPiece(PieceSpec spec) {
        this.spec = spec;
        this.geometry = spec.geometry();
        this.x = spec.x();
        this.y = spec.y();
        this.z = spec.z();
        this.depth = spec.depth();
        this.parent = spec.parent();
        this.freeScope = spec.freeScope();
        this.projection = this.geometry.element().projection();
        this.poolName = spec.poolName();
        this.nextPool = spec.nextPool();
        this.bounds = this.geometry.box(this.x, this.y, this.z);
        List<JigsawConnector> placed = new ArrayList<>(this.geometry.connectors().size());
        BlockVector3 origin = new BlockVector3(this.x, this.y, this.z);
        for (LocalConnector connector : geometry.connectors()) {
            placed.add(new JigsawConnector(connector, origin));
        }
        this.connectors = List.copyOf(placed);
        this.finalStates = this.geometry.template().finalStates();
    }

    /**
     * 本次拼装内唯一的结构件编号，用于标记已使用的连接点。
     * <p>
     * Per-assembly piece id, used to mark consumed connectors.
     */
    public long id() {
        return this.spec.id();
    }

    public String templateName() {
        return this.geometry.template().getName();
    }

    /**
     * 选出该结构件的池名。
     * <p>
     * Pool that selected this piece.
     */
    public String poolName() {
        return this.poolName;
    }

    /**
     * 旋转后的最小角 X（世界坐标）。
     * <p>
     * Rotated minimum-corner X in world coordinates.
     */
    public int x() {
        return this.x;
    }

    public int y() {
        return this.y;
    }

    public int z() {
        return this.z;
    }

    /**
     * 顺时针 90° 次数 0..3。
     * <p>
     * Clockwise quarter turns, 0..3.
     */
    public int rotation() {
        return this.geometry.rotation();
    }

    /**
     * 距离起始件的连接深度，起始件为 0。
     * <p>
     * Connector depth from the start piece; the start piece is 0.
     */
    public int depth() {
        return this.depth;
    }

    /**
     * 通过连接点直接接上的父结构件；起始件为 {@code null}。
     * <p>
     * Direct parent attached through a connector, or {@code null} for the start piece.
     */
    public JigsawPiece parent() {
        return this.parent;
    }

    /**
     * 向外子件可复用的包围盒持有者：向内连接重置为父件，向外连接继承父件的作用域；
     * {@code null} 表示只受距离限制盒约束（起始件的外向链）。
     * <p>
     * Bounding-box owner whose space an outward child may reuse: an inward attachment resets it to the
     * parent, an outward attachment inherits the parent's scope, and {@code null} means only the distance
     * limit applies (the outward chain from the start piece).
     */
    JigsawPiece freeScope() {
        return this.freeScope;
    }

    /**
     * 该结构件的投影方式。
     * <p>
     * Projection of this piece.
     */
    public Projection projection() {
        return this.projection;
    }

    public int sizeY() {
        return this.geometry.sizeY();
    }

    public int rotatedSizeX() {
        return this.geometry.rotatedSizeX();
    }

    public int rotatedSizeZ() {
        return this.geometry.rotatedSizeZ();
    }

    /**
     * 世界包围盒（含端点），等价于 MOT {@code StructurePiece} 使用的 {@code BoundingBox}。
     * <p>
     * Inclusive world bounding box, the same {@code BoundingBox} type MOT's {@code StructurePiece} uses.
     */
    public BoundingBox bounds() {
        return this.bounds;
    }

    /**
     * 该结构件全部连接点（未消费的也保留，便于实现者做战利品/调试）。
     * <p>
     * All connectors of this piece, including unconsumed ones, for loot hooks and debugging.
     */
    public List<JigsawConnector> connectors() {
        return this.connectors;
    }

    public JigsawTemplate template() {
        return this.geometry.template();
    }

    /**
     * 模板本地索引 → 连接点最终方块；{@code -1} 表示结构空位、保留原方块。
     * <p>
     * Template-local index to connector final block; {@code -1} means structure void, keep the
     * existing block.
     */
    public Map<Integer, Integer> finalStates() {
        return this.finalStates;
    }

    /**
     * 条目默认的下一个池；空串表示没有。
     * <p>
     * Element/pool default next pool, empty when absent.
     */
    public String nextPool() {
        return this.nextPool;
    }

    /**
     * 模板本地 (x,z) 旋转后的世界 X。
     * <p>
     * World X of a template-local (x, z) after rotation.
     */
    public int worldX(int localX, int localZ) {
        return this.x + StructureRotation.rotateX(localX, localZ, this.geometry.sizeX(), this.geometry.sizeZ(), rotation());
    }

    /**
     * 模板本地 (x,z) 旋转后的世界 Z。
     * <p>
     * World Z of a template-local (x, z) after rotation.
     */
    public int worldZ(int localX, int localZ) {
        return this.z + StructureRotation.rotateZ(localX, localZ, this.geometry.sizeX(), this.geometry.sizeZ(), rotation());
    }

    /**
     * 模板本地坐标对应的世界坐标。
     * <p>
     * World position of a template-local coordinate.
     */
    public BlockVector3 worldPosition(int localX, int localY, int localZ) {
        return new BlockVector3(worldX(localX, localZ), this.y + localY, worldZ(localX, localZ));
    }

    public boolean contains(int worldX, int worldY, int worldZ) {
        return this.bounds.contains(worldX, worldY, worldZ);
    }

    JigsawGeometry geometry() {
        return this.geometry;
    }

    /**
     * {@link JigsawPiece} 的构造参数包。
     * <p>
     * Constructor parameter object for {@link JigsawPiece}.
     */
    record PieceSpec(long id, JigsawGeometry geometry, int x, int y, int z, int depth,
                     String poolName, String nextPool, JigsawPiece parent, JigsawPiece freeScope) {
    }

    @Override
    public String toString() {
        return "JigsawPiece{" + this.geometry.template().getName() + " at " + this.x + "," + this.y + "," + this.z
                + " rot=" + rotation() + " depth=" + this.depth + '}';
    }
}
