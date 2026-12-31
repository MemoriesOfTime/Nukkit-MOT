package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.format.FullChunk;

import java.util.function.IntPredicate;

/**
 * 粗略找出区块内洞穴群系所在的高度，多数区块没有洞穴群系，可以直接跳过。
 * <p>
 * Roughly locates the heights that cave biomes take up in a chunk. Most chunks have none and can be skipped at once.
 */
final class CaveBiomes {
    private static final int STEP = 8;

    private CaveBiomes() {
    }

    record Range(int minY, int maxY) {
    }

    static Range find(ChunkManager level, FullChunk chunk, IntPredicate biomes) {
        if (!chunk.has3dBiomes()) return null;
        int floor = level.getMinBlockY();
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        for (int i = 0; i < 16; i++) {
            int x = (i >> 2) * 4 + 2, z = (i & 3) * 4 + 2;
            for (int y = floor, top = chunk.getHighestBlockAt(x, z, false); y <= top; y += STEP) {
                if (!biomes.test(chunk.getBiomeId(x, y, z))) continue;
                min = Math.min(min, y);
                max = Math.max(max, y);
            }
        }
        return max < min ? null : new Range(Math.max(floor, min - STEP), Math.min(level.getMaxBlockY(), max + STEP));
    }
}
