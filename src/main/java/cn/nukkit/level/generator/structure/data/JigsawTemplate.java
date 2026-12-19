package cn.nukkit.level.generator.structure.data;

import cn.nukkit.level.structure.Structure;
import cn.nukkit.math.BlockFace;
import cn.nukkit.nbt.tag.CompoundTag;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 一个已解析的原版结构模板：尺寸、旧版方块 ID 调色板、方块索引和 jigsaw 连接点。
 * <p>
 * A parsed vanilla structure template: size, legacy-id palette, block indices and jigsaw connectors.
 * <p>
 * 方块坐标使用 MOT 的结构索引顺序 {@code x * sizeY * sizeZ + y * sizeZ + z}，与容器文件里的
 * {@code x + sizeX * (y + sizeY * z)} 顺序不同，加载时已转置。
 * <p>
 * Block coordinates use MOT's structure order {@code x * sizeY * sizeZ + y * sizeZ + z}, which is
 * transposed from the container's {@code x + sizeX * (y + sizeY * z)} order at load time.
 */
public final class JigsawTemplate {

    /**
     * 空位：容器中 {@code blocks[k] = 0} 表示的结构空位，放置时跳过并保留原地形。
     * <p>
     * Empty cell: {@code blocks[k] = 0} in the container is structure void; placement skips it
     * and keeps the existing terrain.
     */
    public static final int VOID = Structure.VOID;

    /**
     * 连接点最终状态为结构空位：放置时保留原方块，不写入任何东西。
     * <p>
     * Connector final state is structure void: placement keeps the existing block and writes nothing.
     */
    public static final int FINAL_STATE_SKIP = -1;

    private final String name;
    private final Structure structure;
    private final List<Jigsaw> jigsaws;
    private final int[] legacyOrder;

    JigsawTemplate(String name, Structure structure, List<Jigsaw> jigsaws, int[] legacyOrder) {
        this.name = name;
        this.structure = structure;
        this.jigsaws = List.copyOf(jigsaws);
        this.legacyOrder = legacyOrder.clone();
    }

    /**
     * 容器内的完整路径名，例如 {@code woodland_mansion/entrance}、{@code trail_ruins/roads/road_section_1}。
     * <p>
     * Full container path name, e.g. {@code woodland_mansion/entrance}.
     */
    public String getName() {
        return this.name;
    }

    public int getSizeX() {
        return this.structure.getSizeX();
    }

    public int getSizeY() {
        return this.structure.getSizeY();
    }

    public int getSizeZ() {
        return this.structure.getSizeZ();
    }

    /**
     * 由模板本地坐标得到 MOT 结构索引，供 {@link #getBlockIndex(int, int)} 使用。
     * <p>
     * Template-local coordinates to MOT structure index, for {@link #getBlockIndex(int, int)}.
     */
    public int index(int x, int y, int z) {
        return this.structure.index(x, y, z);
    }

    /**
     * 该旋转下的占地宽度（0/2 为 sizeX，1/3 为 sizeZ）；用于计算结构件包围盒。
     * <p>
     * Footprint width under the given rotation (sizeX for 0/2, sizeZ for 1/3), for piece bounding boxes.
     */
    public int getRotatedSizeX(int rotation) {
        int rot = rotation & 3;
        return rot == 1 || rot == 3 ? this.structure.getSizeZ() : this.structure.getSizeX();
    }

    /**
     * 该旋转下的占地深度（0/2 为 sizeZ，1/3 为 sizeX）。
     * <p>
     * Footprint depth under the given rotation (sizeZ for 0/2, sizeX for 1/3).
     */
    public int getRotatedSizeZ(int rotation) {
        int rot = rotation & 3;
        return rot == 1 || rot == 3 ? this.structure.getSizeX() : this.structure.getSizeZ();
    }

    /**
     * 第 {@code layer} 层的方块索引；{@link #VOID} 表示空位。
     * <p>
     * Palette index for the cell, or {@link #VOID} for an empty cell.
     */
    public int getBlockIndex(int layer, int index) {
        return this.structure.getBlockIndex(layer, index);
    }

    /**
     * 调色板条目对应的旧版方块完整 ID（{@code id << Block.DATA_BITS | meta}）；未知状态为 {@code minecraft:info_update}，
     * 放置时跳过该格并保留原地形。
     * <p>
     * Legacy full block id ({@code id << Block.DATA_BITS | meta}) of a palette entry; unknown states map
     * to {@code minecraft:info_update}, which placement skips while keeping the existing terrain.
     */
    public int getLegacyId(int paletteIndex) {
        return this.structure.getLegacyId(paletteIndex);
    }

    /**
     * 调色板原始状态 NBT（{@code name/version/states}），可直接用于 {@code StructureIO.toNbt} 导出。
     * <p>
     * Raw palette state NBT ({@code name/version/states}), directly usable for {@code StructureIO.toNbt}.
     */
    public List<CompoundTag> getPalette() {
        return this.structure.getPalette();
    }

    /**
     * jigsaw 连接点：容器里有显式 {@code jigsaw} 列表时用列表，否则由模板内的 {@code minecraft:jigsaw} 方块推导。
     * <p>
     * Jigsaw connectors: the explicit {@code jigsaw} list when present, otherwise derived from the
     * {@code minecraft:jigsaw} blocks in the template.
     */
    public List<Jigsaw> getJigsaws() {
        return this.jigsaws;
    }

    /**
     * 第 {@code index} 个连接点的原版精确朝向；容器没有该数据时返回 {@code null}，由几何推导兜底。
     * <p>
     * Vanilla-exact orientation of connector {@code index}, or {@code null} when the container has no
     * such data and geometry inference must be used.
     */
    public JigsawOrientation getConnectorOrientation(int index) {
        return this.jigsaws.get(index).orientation();
    }

    /**
     * 模板本地连接点格 → 最终方块（旧版完整 ID，{@link #FINAL_STATE_SKIP} 表示保留原方块）。
     * <p>
     * Template-local connector cells mapped to their final block (legacy full id, or
     * {@link #FINAL_STATE_SKIP} to keep the existing block).
     */
    public Map<Integer, Integer> finalStates() {
        if (this.jigsaws.isEmpty()) {
            return Map.of();
        }
        Map<Integer, Integer> result = new HashMap<>();
        for (Jigsaw jigsaw : this.jigsaws) {
            if (jigsaw.finalState() >= 0 || jigsaw.finalState() == FINAL_STATE_SKIP) {
                result.put(this.index(jigsaw.x(), jigsaw.y(), jigsaw.z()), jigsaw.finalState());
            }
        }
        return result;
    }

    /**
     * MOT 原生结构视图，可与 {@code StructureAPI}/{@code StructureIO} 互相转换（导出 .mcstructure 或放置到 Level）。
     * <p>
     * Native MOT structure view for {@code StructureAPI}/{@code StructureIO} interop.
     */
    public Structure getStructure() {
        return this.structure;
    }

    /**
     * 旧稀疏方块列表的 MOT 索引顺序；空数组表示使用稠密索引顺序。
     * <p>
     * MOT indices in original sparse-block order, or an empty array for dense index order.
     */
    public int[] getLegacyOrder() {
        return this.legacyOrder.clone();
    }

    @Override
    public String toString() {
        return "JigsawTemplate{" + this.name + '}';
    }

    /**
     * 模板内的一个 jigsaw 连接点：容器坐标/朝向加上侧车恢复的原版 name/target/pool/final_state。
     * <p>
     * A jigsaw connector inside a template: container coordinates/facing plus the vanilla
     * name/target/pool/final_state restored from the sidecar. {@code finalState} is a legacy full
     * block id, or {@link #FINAL_STATE_SKIP} for structure void.
     */
    public record Jigsaw(int x, int y, int z, int facingDirection, String name, String target,
                         String pool, int finalState, JigsawOrientation orientation,
                         int placementPriority, int selectionPriority) {

        public Jigsaw(int x, int y, int z, int facingDirection) {
            this(x, y, z, facingDirection, "", "", "", FINAL_STATE_SKIP, null, 0, 0);
        }

        public Jigsaw(int x, int y, int z, int facingDirection, String target) {
            this(x, y, z, facingDirection, "", target, "", FINAL_STATE_SKIP, null, 0, 0);
        }
    }

    /**
     * 一个连接点的原版朝向：正面、顶部与接头类型；{@code rollable} 为真时忽略顶部朝向。
     * <p>
     * Vanilla orientation of a connector: front, top and joint type; {@code rollable} ignores the top.
     */
    public record JigsawOrientation(BlockFace facing, BlockFace top, boolean rollable) {
    }
}
