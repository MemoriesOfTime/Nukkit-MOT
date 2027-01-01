package cn.nukkit.level;

import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.Vector3;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public interface ChunkLoader {

    int getLoaderId();

    boolean isLoaderActive();

    Position getPosition();

    double getX();

    double getZ();

    Level getLevel();

    void onChunkChanged(FullChunk chunk);

    /**
     * 区块仅重算了光照，方块、群系与方块实体均未变化。
     * <p>
     * Only the light of the chunk was recomputed. Its blocks, biomes and block entities are unchanged.
     */
    default void onChunkRelit(FullChunk chunk) {
        this.onChunkChanged(chunk);
    }

    void onChunkLoaded(FullChunk chunk);

    void onChunkUnloaded(FullChunk chunk);

    void onChunkPopulated(FullChunk chunk);

    void onBlockChanged(Vector3 block);
}
