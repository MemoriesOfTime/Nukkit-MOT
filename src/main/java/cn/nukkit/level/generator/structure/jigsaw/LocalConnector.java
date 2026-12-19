package cn.nukkit.level.generator.structure.jigsaw;

import cn.nukkit.math.BlockFace;

import java.util.List;

/**
 * 结构件本地坐标中的一个连接点（旋转后偏移量预先算好）。
 * <p>
 * A connector in piece-local coordinates, with rotated offsets precomputed.
 */
record LocalConnector(int index, int x, int y, int z, int rotatedX, int rotatedZ,
                      List<BlockFace> facings, BlockFace top, JigsawJoint joint,
                      String name, String target, String pool) {
}
