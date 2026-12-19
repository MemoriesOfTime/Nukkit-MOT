package cn.nukkit.level.generator.task;

import cn.nukkit.block.Block;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseChunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.generic.EmptyChunkSection;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;

import java.util.Arrays;

/**
 * 方块光最多传播 14 格。用 3×3 区块的真实光源重建中心列，避免同时重照时互相读到旧光。
 * <p>
 * Block light travels at most 14 cells. Rebuild the center from emitters in a 3×3 snapshot
 * so concurrent relights never seed each other with stale light.
 */
final class StructureBlockLight {
    private static final int WIDTH = 48;
    private static final int AREA = WIDTH * WIDTH;
    private final BaseFullChunk[] chunks = new BaseFullChunk[9];
    private final BaseFullChunk[] sources = new BaseFullChunk[9];
    private final long[] versions = new long[9];
    private final IntArrayFIFOQueue pending = new IntArrayFIFOQueue();
    private int minY;
    private byte[] light;

    StructureBlockLight(BaseFullChunk center) {
        var provider = center.getProvider();
        if (provider == null) {
            return;
        }
        for (int i = 0; i < chunks.length; i++) {
            if (i == 4) continue;
            BaseFullChunk neighbour = neighbour(provider, center, i);
            if (neighbour != null) {
                sources[i] = neighbour;
                versions[i] = neighbour.getModificationVersion();
                chunks[i] = neighbour instanceof BaseChunk chunk ? chunk.cloneForChunkSending() : neighbour.clone();
            }
        }
    }

    private static BaseFullChunk neighbour(LevelProvider provider, BaseFullChunk center, int i) {
        int x = center.getX() + i % 3 - 1;
        int z = center.getZ() + i / 3 - 1;
        BaseFullChunk chunk = provider.getLoadedChunk(x, z);
        return chunk != null && chunk.isGenerated() ? chunk : null;
    }

    boolean isCurrent(BaseFullChunk center) {
        LevelProvider provider = center.getProvider();
        if (provider == null) return false;
        for (int i = 0; i < sources.length; i++) {
            if (i == 4) continue;
            BaseFullChunk live = neighbour(provider, center, i);
            // 原先缺失的邻区也可能已加载，并带来新的边界光源。
            // A newly loaded neighbour can introduce a light source across the border.
            if (live != sources[i] || (live != null && live.getModificationVersion() != versions[i])) return false;
        }
        return true;
    }

    void rebuild(BaseFullChunk center) {
        chunks[4] = center;
        minY = center.getMinBlockY();
        int maxY = center.getMaxBlockY();
        light = new byte[(maxY - minY + 1) * AREA];
        for (int i = 0; i < chunks.length; i++) {
            if (chunks[i] != null) {
                seedColumn(i, maxY);
            }
        }
        while (!pending.isEmpty()) {
            spread(pending.dequeueInt());
        }
        for (int y = minY; y <= maxY; y++) {
            for (int column = 0; column < 256; column++) {
                int x = column & 15;
                int z = column >> 4;
                int value = light[(y - minY) * AREA + (z + 16) * WIDTH + x + 16];
                if (center.getBlockLight(x, y, z) != value) {
                    center.setBlockLight(x, y, z, value);
                }
            }
        }
        // 主线程复核只需来源和版本，等待回调期间无需保留整片快照。
        // Only source identities and versions are needed while waiting for the main-thread check.
        Arrays.fill(chunks, null);
        light = null;
    }

    private void seedColumn(int index, int maxY) {
        BaseFullChunk chunk = chunks[index];
        int offset = index / 3 * 16 * WIDTH + index % 3 * 16;
        for (int y = minY; y <= maxY; y++) {
            if (chunk instanceof BaseChunk base) {
                var section = base.getSection(y >> 4);
                if (section instanceof EmptyChunkSection || !section.maybeHasLightSource()) {
                    y |= 15;
                    continue;
                }
            }
            seedLayer(chunk, y, (y - minY) * AREA + offset);
        }
    }

    private void seedLayer(BaseFullChunk chunk, int y, int offset) {
        for (int column = 0; column < 256; column++) {
            int x = column & 15;
            int z = column >> 4;
            int full = chunk.getFullBlock(x, y, z);
            int emission = Block.getBlockLight(full >>> Block.DATA_BITS, full & Block.DATA_MASK);
            if (emission > 0) {
                int pos = offset + z * WIDTH + x;
                light[pos] = (byte) emission;
                pending.enqueue(pos);
            }
        }
    }

    private void spread(int pos) {
        int value = light[pos];
        if (value <= 1) return;
        int x = pos % WIDTH;
        int z = pos % AREA / WIDTH;
        if (x > 0) visit(pos - 1, value);
        if (x < WIDTH - 1) visit(pos + 1, value);
        if (z > 0) visit(pos - WIDTH, value);
        if (z < WIDTH - 1) visit(pos + WIDTH, value);
        if (pos >= AREA) visit(pos - AREA, value);
        if (pos + AREA < light.length) visit(pos + AREA, value);
    }

    private void visit(int pos, int value) {
        if (light[pos] >= value - 1) return;
        int x = pos % WIDTH;
        int z = pos % AREA / WIDTH;
        BaseFullChunk chunk = chunks[(z >> 4) * 3 + (x >> 4)];
        if (chunk == null) return;
        int id = chunk.getBlockId(x & 15, minY + pos / AREA, z & 15);
        int next = value - Math.max(1, Block.getBlockLightFilter(id));
        if (next > light[pos]) {
            light[pos] = (byte) next;
            if (next > 1) pending.enqueue(pos);
        }
    }
}
