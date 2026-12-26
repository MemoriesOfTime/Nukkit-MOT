package cn.nukkit.level.generator.structure;

import cn.nukkit.level.generator.math.Rotation;
import cn.nukkit.math.BlockFace;

/**
 * 结构模板的旋转数学：本地坐标/朝向/旧版 meta 的镜像与顺时针旋转。
 * <p>
 * Rotation math for structure templates: mirror and clockwise rotation of local coordinates,
 * faces and legacy block metadata. Mirror is applied before rotation, matching vanilla.
 */
public final class StructureRotation {

    private StructureRotation() {
    }

    /**
     * 本地 X 在给定旋转后的占地坐标。
     * <p>
     * Footprint X of a local X coordinate under the given rotation.
     */
    public static int rotateX(int x, int z, int sizeX, int sizeZ, int rotation) {
        return switch (rotation & 3) {
            case 1 -> sizeZ - 1 - z;
            case 2 -> sizeX - 1 - x;
            case 3 -> z;
            default -> x;
        };
    }

    /**
     * 本地 Z 在给定旋转后的占地坐标。
     * <p>
     * Footprint Z of a local Z coordinate under the given rotation.
     */
    public static int rotateZ(int x, int z, int sizeX, int sizeZ, int rotation) {
        return switch (rotation & 3) {
            case 1 -> x;
            case 2 -> sizeZ - 1 - z;
            case 3 -> sizeX - 1 - x;
            default -> z;
        };
    }

    /**
     * 源格坐标 → 目标格坐标：先镜像后顺时针旋转，两个坐标打包进一个 long。
     * <p>
     * Source cell to target cell: mirror first, then clockwise rotation; the two coordinates are
     * packed into one long.
     */
    public static long transform(int x, int z, int sizeX, int sizeZ, int rotation, int mirror) {
        int mirroredX = (mirror & 1) != 0 ? sizeX - 1 - x : x;
        int mirroredZ = (mirror & 2) != 0 ? sizeZ - 1 - z : z;
        int targetX = switch (rotation & 3) {
            case 1 -> sizeZ - 1 - mirroredZ;
            case 2 -> sizeX - 1 - mirroredX;
            case 3 -> mirroredZ;
            default -> mirroredX;
        };
        int targetZ = switch (rotation & 3) {
            case 1 -> mirroredX;
            case 2 -> sizeZ - 1 - mirroredZ;
            case 3 -> sizeX - 1 - mirroredX;
            default -> mirroredZ;
        };
        return ((long) targetX << 32) | (targetZ & 0xffffffffL);
    }

    /**
     * 水平朝向顺时针旋转；竖直朝向不变。
     * <p>
     * Rotates horizontal faces clockwise; vertical faces are unchanged.
     */
    public static BlockFace rotateFace(BlockFace face, int rotation) {
        if (face == null || face.getAxis() == BlockFace.Axis.Y) {
            return face;
        }
        return switch (rotation & 3) {
            case 1 -> face.rotateY();
            case 2 -> face.getOpposite();
            case 3 -> face.rotateYCCW();
            default -> face;
        };
    }

    /**
     * 旧版方块 meta 的镜像；未覆盖的方块保持原 meta。
     * <p>
     * Mirrors legacy block metadata; unknown block ids keep their metadata.
     */
    public static int mirrorMeta(int id, int meta, int mirror) {
        return switch (mirror & 3) {
            case 1 -> Rotation.mirrorX(id, meta);
            case 2 -> Rotation.mirrorZ(id, meta);
            case 3 -> Rotation.clockwise180(id, meta);
            default -> meta;
        };
    }

    /**
     * 逐次 90° 旋转旧版方块 meta；未覆盖的方块保持原 meta。
     * <p>
     * Rotates legacy block metadata one quarter turn at a time; unknown block ids keep their metadata.
     */
    public static int rotateMeta(int id, int meta, int rotation) {
        int result = meta;
        for (int i = 0; i < (rotation & 3); i++) {
            result = Rotation.clockwise90(id, result);
        }
        return result;
    }
}
