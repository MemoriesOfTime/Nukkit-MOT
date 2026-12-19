package cn.nukkit.level.generator.structure.jigsaw;

import cn.nukkit.level.generator.structure.data.JigsawTemplate;
import cn.nukkit.math.BlockFace;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 从模板几何推导连接点可能的朝外方向。
 * <p>
 * Infers possible outward faces of a connector from template geometry.
 * <p>
 * 容器里的拼图方块全部保存为 {@code facing_direction=0}、{@code rotation=0}，朝向信息已经丢失，
 * 因此这里按邻居推断：优先取水平方向上位于模板边界外的面，其次取水平方向上的空面，再取竖直方向；
 * 都推不出时退化为四个水平方向。需要精确朝向时用 {@link ConnectorRule#facing} 覆盖。
 * <p>
 * Every jigsaw block in the container is stored with {@code facing_direction=0} and {@code rotation=0},
 * so orientation is lost. Faces are inferred from neighbours: horizontal faces open to the template
 * boundary first, then horizontal open cells, then vertical ones, finally all four horizontal faces.
 * Use {@link ConnectorRule#facing} when the exact orientation is known.
 */
final class ConnectorFaces {

    private static final Set<String> OPEN = openBlocks();

    /**
     * 调色板里的光源方块按亮度 0..15 命名，单独的 {@code light_block} 只覆盖旧版状态。
     * <p>
     * Palette light blocks carry a 0..15 level suffix; the bare {@code light_block} only covers
     * older states.
     */
    private static Set<String> openBlocks() {
        Set<String> names = new LinkedHashSet<>(List.of(
                "minecraft:air",
                "minecraft:cave_air",
                "minecraft:void_air",
                "minecraft:structure_void",
                "minecraft:water",
                "minecraft:flowing_water",
                "minecraft:light_block"));
        for (int level = 0; level <= 15; level++) {
            names.add("minecraft:light_block_" + level);
        }
        return Set.copyOf(names);
    }

    private static final BlockFace[] HORIZONTAL = {
            BlockFace.NORTH, BlockFace.SOUTH, BlockFace.WEST, BlockFace.EAST};

    private static final BlockFace[] ALL = {
            BlockFace.NORTH, BlockFace.SOUTH, BlockFace.WEST, BlockFace.EAST,
            BlockFace.DOWN, BlockFace.UP};

    private ConnectorFaces() {
    }

    /**
     * 返回该连接点的候选朝外方向（未旋转，模板本地坐标）。
     * <p>
     * Candidate outward faces in template-local coordinates, before piece rotation.
     */
    static List<BlockFace> infer(JigsawTemplate template, int x, int y, int z) {
        List<BlockFace> horizontalOutside = new ArrayList<>(4);
        List<BlockFace> horizontalOpen = new ArrayList<>(4);
        List<BlockFace> verticalOutside = new ArrayList<>(2);
        List<BlockFace> verticalOpen = new ArrayList<>(2);
        for (BlockFace face : ALL) {
            BlockFace.Axis axis = face.getAxis();
            boolean outside = isOutside(template, x, y, z, face);
            boolean open = !outside && isOpen(template, x, y, z, face);
            if (!outside && !open) {
                continue;
            }
            if (axis != BlockFace.Axis.Y) {
                (outside ? horizontalOutside : horizontalOpen).add(face);
            } else {
                (outside ? verticalOutside : verticalOpen).add(face);
            }
        }
        List<BlockFace> result = firstNonEmpty(horizontalOutside, horizontalOpen, verticalOutside, verticalOpen);
        if (result.isEmpty()) {
            return List.of(HORIZONTAL);
        }
        return List.copyOf(new LinkedHashSet<>(result));
    }

    @SafeVarargs
    private static List<BlockFace> firstNonEmpty(List<BlockFace>... groups) {
        for (List<BlockFace> group : groups) {
            if (!group.isEmpty()) {
                return group;
            }
        }
        return List.of();
    }

    private static boolean isOutside(JigsawTemplate template, int x, int y, int z, BlockFace face) {
        int nx = x + face.getUnitVector().getFloorX();
        int ny = y + face.getUnitVector().getFloorY();
        int nz = z + face.getUnitVector().getFloorZ();
        return nx < 0 || ny < 0 || nz < 0
                || nx >= template.getSizeX() || ny >= template.getSizeY() || nz >= template.getSizeZ();
    }

    private static boolean isOpen(JigsawTemplate template, int x, int y, int z, BlockFace face) {
        int nx = x + face.getUnitVector().getFloorX();
        int ny = y + face.getUnitVector().getFloorY();
        int nz = z + face.getUnitVector().getFloorZ();
        int paletteIndex = template.getBlockIndex(0, template.index(nx, ny, nz));
        if (paletteIndex < 0) {
            return true;
        }
        return OPEN.contains(template.getPalette().get(paletteIndex).getString("name"));
    }
}
