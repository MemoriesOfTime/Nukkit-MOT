package cn.nukkit.level.generator;

import cn.nukkit.level.Level;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;

/**
 * 用旧地形探索过的区块，新区块据此逐渐过渡，已有的世界便不必重置。同一世界的生成线程共用一份缓存。
 * <p>
 * Chunks explored with an older terrain. New chunks use them to change over gradually, so existing worlds need no reset.
 * All generation threads of a world share one cache.
 *
 * @param <T> 从旧区块读取的内容 <p>what is read from an old chunk
 */
final class ExploredChunks<T> {
    /** 区块边缘的列数，及各列在区块内的坐标。<p>Number of columns along the edge of a chunk and where they lie in it. */
    static final int EDGE = 60;
    static final int[] EDGE_X = new int[EDGE], EDGE_Z = new int[EDGE];

    static {
        for (int i = 0; i < 15; i++) {
            EDGE_X[i] = EDGE_Z[i + 15] = i;
            EDGE_X[i + 15] = EDGE_Z[i + 30] = 15;
            EDGE_X[i + 30] = EDGE_Z[i + 45] = 15 - i;
        }
    }

    private static final Map<LevelProvider, ExploredChunks<?>> WORLDS = Collections.synchronizedMap(new WeakHashMap<>());

    /** 每个世界的缓存最多占用的大致字节数。<p>Rough number of bytes that the cache of a world may take up. */
    private static final int MAX_BYTES = 16 << 20;
    /** 没有内容的条目占用的大致字节数。<p>Rough number of bytes of an entry without content. */
    private static final int ENTRY_BYTES = 128;

    private final int range;
    private final int width;
    private final int terrainVersion;
    private final Cache<Long, Optional<T>> cache;

    @FunctionalInterface
    interface Reader<T> {
        /** 区块对过渡没有用处时返回 null。<p>Returns null when the chunk is of no use for blending. */
        T read(BaseFullChunk chunk, int chunkX, int chunkZ);
    }

    private ExploredChunks(int range, int terrainVersion, int bytes) {
        this.range = range;
        this.width = 2 * range + 1;
        this.terrainVersion = terrainVersion;
        this.cache = Caffeine.newBuilder().maximumWeight(MAX_BYTES)
                .weigher((Long hash, Optional<T> old) -> old.isPresent() ? ENTRY_BYTES + bytes : ENTRY_BYTES).build();
    }

    /**
     * @param range 旧区块的影响范围，以区块计。<p>How far an old chunk reaches, in chunks.
     * @param bytes 从一个旧区块读取的内容的大致字节数。<p>Rough number of bytes that are read from one old chunk.
     */
    @SuppressWarnings("unchecked")
    static <T> ExploredChunks<T> of(LevelProvider provider, int range, int terrainVersion, int bytes) {
        return (ExploredChunks<T>) WORLDS.computeIfAbsent(provider, key -> new ExploredChunks<>(range, terrainVersion, bytes));
    }

    /**
     * 从区块出发穿过未探索的区域，读取范围内最先遇到的旧区块。它们背后的旧区块不会影响这里。
     * <p>
     * Spreads from a chunk through unexplored land and reads the old chunks met first. Whatever lies behind those has no
     * influence here.
     */
    List<T> around(LevelProvider provider, int chunkX, int chunkZ, Reader<T> reader) {
        List<T> found = new ArrayList<>();
        boolean[] seen = new boolean[width * width];
        ArrayDeque<Integer> open = new ArrayDeque<>();
        open.add(seen.length / 2);
        seen[seen.length / 2] = true;
        while (!open.isEmpty()) {
            int cell = open.remove(), x = cell / width, z = cell % width;
            for (int side = 0; side < 4; side++) {
                int nextX = x + (side - 1) % 2, nextZ = z + (side - 2) % 2;
                if (nextX < 0 || nextX >= width || nextZ < 0 || nextZ >= width) continue;
                int next = nextX * width + nextZ;
                if (seen[next]) continue;
                seen[next] = true;
                Optional<T> old = lookUp(provider, chunkX + nextX - range, chunkZ + nextZ - range, reader);
                if (old.isEmpty()) open.add(next);
                else found.add(old.get());
            }
        }
        return found;
    }

    private Optional<T> lookUp(LevelProvider provider, int chunkX, int chunkZ, Reader<T> reader) {
        long hash = Level.chunkHash(chunkX, chunkZ);
        Optional<T> old = cache.getIfPresent(hash);
        if (old != null) return old;

        BaseFullChunk chunk = provider.getLoadedChunk(chunkX, chunkZ);
        if (chunk == null) {
            // 此类存档只能看到已加载的区块，该区块以后可能才加载，因此不缓存。
            // Such a world only reveals loaded chunks. This one may be loaded later, so do not cache the answer.
            if (!provider.isOffThreadChunkReadSupported()) return Optional.empty();
            int version = provider.peekTerrainVersion(chunkX, chunkZ);
            if (version != -1 && version != terrainVersion) chunk = provider.readChunkOffThread(chunkX, chunkZ);
        }
        // 尚不存在的区块以后只会由新地形生成，因此结果不会过期。
        // A missing chunk can only be filled by the new terrain later, so the answer never goes stale.
        old = chunk == null || !chunk.isGenerated() || chunk.getTerrainVersion() == terrainVersion
                ? Optional.empty() : Optional.ofNullable(reader.read(chunk, chunkX, chunkZ));
        cache.put(hash, old);
        return old;
    }
}
