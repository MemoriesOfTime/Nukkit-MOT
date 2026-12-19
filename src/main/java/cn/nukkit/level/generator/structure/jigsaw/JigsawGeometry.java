package cn.nukkit.level.generator.structure.jigsaw;

import cn.nukkit.level.generator.math.BoundingBox;
import cn.nukkit.level.generator.structure.StructureRotation;
import cn.nukkit.level.generator.structure.data.JigsawTemplate;
import cn.nukkit.math.BlockFace;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 某个池条目在某个旋转下的不可变几何：尺寸、调色板拼图标记、已旋转的连接点。
 * <p>
 * Immutable geometry of one pool element at one rotation: sizes, jigsaw palette flags and rotated
 * connectors. Assemblies cache one instance per element/rotation pair.
 */
final class JigsawGeometry {

    private static final String JIGSAW_BLOCK = "minecraft:jigsaw";

    private final PoolElement element;
    private final JigsawTemplate template;
    private final int rotation;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final int rotatedSizeX;
    private final int rotatedSizeZ;
    private final List<LocalConnector> connectors;
    private final boolean[] jigsawPalette;

    private JigsawGeometry(PoolElement element, JigsawTemplate template, int rotation, List<LocalConnector> connectors) {
        this.element = element;
        this.template = template;
        this.rotation = rotation;
        this.sizeX = template.getSizeX();
        this.sizeY = template.getSizeY();
        this.sizeZ = template.getSizeZ();
        this.rotatedSizeX = template.getRotatedSizeX(rotation);
        this.rotatedSizeZ = template.getRotatedSizeZ(rotation);
        this.connectors = List.copyOf(connectors);
        this.jigsawPalette = jigsawPalette(template);
    }

    static JigsawGeometry of(PoolElement element, int rotation) {
        JigsawTemplate template = element.requireTemplate();
        int rot = rotation & 3;
        List<LocalConnector> connectors = new ArrayList<>();
        List<JigsawTemplate.Jigsaw> jigsaws = template.getJigsaws();
        for (int i = 0; i < jigsaws.size(); i++) {
            connectors.add(localConnector(element, template, jigsaws.get(i), i, rot));
        }
        return new JigsawGeometry(element, template, rot, connectors);
    }

    private static LocalConnector localConnector(PoolElement element, JigsawTemplate template,
                                                 JigsawTemplate.Jigsaw jigsaw, int index, int rotation) {
        ConnectorRule rule = element.connectorRule(index);
        JigsawTemplate.JigsawOrientation orientation = jigsaw.orientation();
        List<BlockFace> localFaces;
        if (rule != null && rule.facing() != null) {
            localFaces = List.of(rule.facing());
        } else if (orientation != null) {
            localFaces = List.of(orientation.facing());
        } else {
            localFaces = ConnectorFaces.infer(template, jigsaw.x(), jigsaw.y(), jigsaw.z());
        }
        List<BlockFace> rotatedFaces = new ArrayList<>(new LinkedHashSet<>(
                localFaces.stream().map(face -> StructureRotation.rotateFace(face, rotation)).toList()));
        BlockFace localTop = rule != null && rule.top() != null ? rule.top()
                : orientation == null ? null : orientation.top();
        BlockFace top = localTop != null ? StructureRotation.rotateFace(localTop, rotation) : null;
        JigsawJoint joint = rule != null && rule.joint() != null ? rule.joint()
                : orientation == null ? null
                : orientation.rollable() ? JigsawJoint.ROLLABLE : JigsawJoint.ALIGNED;
        // 侧车恢复的原版 name/target/pool 作为默认值，显式规则仍可覆盖
        // The sidecar's vanilla name/target/pool are the defaults; an explicit rule still overrides
        return new LocalConnector(
                index,
                jigsaw.x(), jigsaw.y(), jigsaw.z(),
                StructureRotation.rotateX(jigsaw.x(), jigsaw.z(), template.getSizeX(), template.getSizeZ(), rotation),
                StructureRotation.rotateZ(jigsaw.x(), jigsaw.z(), template.getSizeX(), template.getSizeZ(), rotation),
                List.copyOf(rotatedFaces),
                top,
                joint,
                rule != null ? rule.name() : jigsaw.name(),
                rule != null ? rule.target() : jigsaw.target(),
                rule != null ? rule.pool() : jigsaw.pool());
    }

    private static boolean[] jigsawPalette(JigsawTemplate template) {
        boolean[] flags = new boolean[template.getPalette().size()];
        for (int i = 0; i < flags.length; i++) {
            flags[i] = JIGSAW_BLOCK.equals(template.getPalette().get(i).getString("name"));
        }
        return flags;
    }

    /**
     * 以 {@code (x, y, z)} 为旋转后最小角构造世界包围盒。
     * <p>
     * World bounding box with {@code (x, y, z)} as the rotated minimum corner.
     */
    BoundingBox box(int x, int y, int z) {
        return new BoundingBox(x, y, z,
                x + this.rotatedSizeX - 1, y + this.sizeY - 1, z + this.rotatedSizeZ - 1);
    }

    JigsawPiece piece(long id, int x, int y, int z, int depth, String poolName, String nextPool,
                      JigsawPiece parent, JigsawPiece freeScope) {
        return new JigsawPiece(new JigsawPiece.PieceSpec(id, this, x, y, z, depth, poolName, nextPool,
                parent, freeScope));
    }

    PoolElement element() {
        return this.element;
    }

    JigsawTemplate template() {
        return this.template;
    }

    int rotation() {
        return this.rotation;
    }

    int sizeX() {
        return this.sizeX;
    }

    int sizeY() {
        return this.sizeY;
    }

    int sizeZ() {
        return this.sizeZ;
    }

    int rotatedSizeX() {
        return this.rotatedSizeX;
    }

    int rotatedSizeZ() {
        return this.rotatedSizeZ;
    }

    List<LocalConnector> connectors() {
        return this.connectors;
    }

    boolean[] jigsawPalette() {
        return this.jigsawPalette;
    }
}
