package cn.nukkit.level.generator;

import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;

/**
 * 结构生成使用的区块访问器：不限制 population 的 3×3 窗口，按需从 provider 解析区块。
 * <p>
 * Chunk accessor for structure generation: unbounded, resolving chunks from the provider on demand.
 */
final class StructureChunkManager extends SimpleChunkManager {

    private final LevelProvider provider;

    StructureChunkManager(LevelProvider provider, long seed) {
        super(seed);
        this.provider = provider;
    }

    @Override
    public BaseFullChunk getChunk(int chunkX, int chunkZ) {
        BaseFullChunk chunk = this.provider.getLoadedChunk(chunkX, chunkZ);
        return chunk != null ? chunk : this.provider.getChunk(chunkX, chunkZ, true);
    }

    @Override
    public void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk) {
        throw new UnsupportedOperationException("Structure generation resolves chunks by coordinate");
    }

    @Override
    public int getMinBlockY() {
        return this.provider.getMinBlockY();
    }

    @Override
    public int getMaxBlockY() {
        return this.provider.getMaxBlockY();
    }
}
