package cn.nukkit.level.generator.structure.jigsaw;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.generator.math.BoundingBox;
import cn.nukkit.level.generator.structure.StructureBoundingBox;
import cn.nukkit.level.generator.structure.data.JigsawTemplatePlacement;
import cn.nukkit.math.BlockVector3;

import java.util.List;

/**
 * 一次拼装的结果：结构件列表、并被拼装出的世界包围盒；{@link #place(ChunkManager)} 写入方块。
 * <p>
 * Result of one assembly: ordered pieces and their world bounding box; {@link #place(ChunkManager)}
 * writes the blocks. The layout is independent of chunk availability, so it can be inspected or
 * trimmed before writing.
 */
public final class JigsawLayout {

    private final String name;
    private final List<JigsawPiece> pieces;
    private final boolean truncated;
    private final boolean keepJigsaws;
    private final StructureBoundingBox bounds;
    private boolean placed;
    private int blockCount;

    private JigsawLayout(String name, List<JigsawPiece> pieces, boolean truncated, boolean keepJigsaws) {
        this.name = name;
        this.pieces = List.copyOf(pieces);
        this.truncated = truncated;
        this.keepJigsaws = keepJigsaws;
        this.bounds = union(this.pieces);
    }

    private static StructureBoundingBox union(List<JigsawPiece> pieces) {
        if (pieces.isEmpty()) {
            return null;
        }
        BoundingBox first = pieces.get(0).bounds();
        int minX = first.x0;
        int minY = first.y0;
        int minZ = first.z0;
        int maxX = first.x1;
        int maxY = first.y1;
        int maxZ = first.z1;
        for (int i = 1; i < pieces.size(); i++) {
            BoundingBox box = pieces.get(i).bounds();
            minX = Math.min(minX, box.x0);
            minY = Math.min(minY, box.y0);
            minZ = Math.min(minZ, box.z0);
            maxX = Math.max(maxX, box.x1);
            maxY = Math.max(maxY, box.y1);
            maxZ = Math.max(maxZ, box.z1);
        }
        return new StructureBoundingBox(new BlockVector3(minX, minY, minZ), new BlockVector3(maxX, maxY, maxZ));
    }

    static JigsawLayout empty(String name) {
        return new JigsawLayout(name, List.of(), false, false);
    }

    static JigsawLayout of(String name, List<JigsawPiece> pieces, boolean truncated, boolean keepJigsaws) {
        return new JigsawLayout(name, pieces, truncated, keepJigsaws);
    }

    /**
     * 结构名（由构建器给出的标识，不是模板名）。
     * <p>
     * Structure name from the builder, not a template name.
     */
    public String name() {
        return this.name;
    }

    public List<JigsawPiece> pieces() {
        return this.pieces;
    }

    /**
     * 起始件；空布局返回 {@code null}。
     * <p>
     * Start piece, or {@code null} for an empty layout.
     */
    public JigsawPiece startPiece() {
        return this.pieces.isEmpty() ? null : this.pieces.get(0);
    }

    /**
     * 全部结构件的并集包围盒；空布局返回 {@code null}。
     * <p>
     * Union bounding box of all pieces, or {@code null} for an empty layout.
     */
    public StructureBoundingBox bounds() {
        return this.bounds;
    }

    public boolean isEmpty() {
        return this.pieces.isEmpty();
    }

    /**
     * 是否因为达到最大结构件数而提前停止。
     * <p>
     * Whether assembly stopped early because the piece limit was reached.
     */
    public boolean truncated() {
        return this.truncated;
    }

    /**
     * 写入的方块数（含空气与拼图方块清除）；只有 {@link #place(ChunkManager)} 之后才有意义。
     * <p>
     * Number of written blocks (air and jigsaw clearing included); meaningful after
     * {@link #place(ChunkManager)}.
     */
    public int blockCount() {
        return this.blockCount;
    }

    /**
     * 按结构件顺序写入方块，返回写入数；重复调用抛 {@link IllegalStateException}。
     * <p>
     * Writes every piece in order and returns the written count; a second call throws.
     */
    public int place(ChunkManager level) {
        if (this.placed) {
            throw new IllegalStateException("Layout already placed");
        }
        int written = 0;
        for (JigsawPiece piece : this.pieces) {
            JigsawGeometry geometry = piece.geometry();
            written += JigsawTemplatePlacement.write(piece.template(), level,
                    piece.x(), piece.y(), piece.z(), piece.rotation(), 0,
                    geometry.element().integrity(), false, true,
                    this.keepJigsaws ? null : geometry.jigsawPalette(),
                    this.keepJigsaws ? null : piece.finalStates(),
                    geometry.element().blockActorProcessor());
        }
        this.placed = true;
        this.blockCount = written;
        return written;
    }
}
