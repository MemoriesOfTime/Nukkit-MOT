package cn.nukkit.level.format;

import cn.nukkit.GameVersion;
import cn.nukkit.Server;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.Vector3;
import cn.nukkit.utils.Utils;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.objects.ObjectSet;

import javax.annotation.Nullable;
import java.util.Map;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public interface LevelProvider {

    byte ORDER_YZX = 0;
    byte ORDER_ZXY = 1;

    @Deprecated
    default void requestChunkTask(IntSet protocols, int chunkX, int chunkZ) {
        Server.mvw("LevelProvider#requestChunkTask(IntSet, int, int) is deprecated, please use LevelProvider#requestChunkTask(ObjectSet<GameVersion>, int, int) instead.");
        requestChunkTask(Utils.intSet2GameVersionSet(protocols, false), chunkX, chunkZ);
    }

    void requestChunkTask(ObjectSet<GameVersion> protocols, int chunkX, int chunkZ);

    /**
     * 带提交代次的区块序列化请求：异步回调会把该代次带回，供 {@link Level} 丢弃已被超时重试取代的旧结果；
     * 默认实现忽略代次并退化为原方法，第三方 provider 无需改动。
     * <p>
     * Chunk serialization request carrying a submit generation; the async callback returns it so the
     * level can drop results superseded by a timeout retry. The default implementation ignores the
     * generation and delegates to the legacy method, so third-party providers keep working unchanged.
     *
     * @param sequence 提交代次，0 表示不参与代次校验 / submit generation; 0 disables the check
     */
    default void requestChunkTask(ObjectSet<GameVersion> protocols, int chunkX, int chunkZ, long sequence) {
        requestChunkTask(protocols, chunkX, chunkZ);
    }

    String getPath();

    /**
     * Directory that holds {@code region/} (and, for Java Edition 1.18+, sibling storage folders).
     * Defaults to {@link #getPath()}; the modern anvil provider points it at
     * {@code dimensions/minecraft/overworld/} for 26.1+ vanilla worlds.
     * <p>
     * 存放 {@code region/}（以及 1.18+ 同级存储目录）的目录。默认等于 {@link #getPath()}；
     * modern anvil 对 26.1+ 原版世界指向 {@code dimensions/minecraft/overworld/}。
     */
    default String getRegionPath() {
        return getPath();
    }

    String getGenerator();

    Map<String, Object> getGeneratorOptions();

    BaseFullChunk getLoadedChunk(int X, int Z);

    BaseFullChunk getLoadedChunk(long hash);

    BaseFullChunk getChunk(int X, int Z);

    BaseFullChunk getChunk(int X, int Z, boolean create);

    /**
     * 是否支持在非主线程安全读取区块(纯解码,不修改区块缓存)
     * <p>
     * Whether chunks can be safely read and decoded off the main thread (pure decode, no cache mutation)
     */
    default boolean isOffThreadChunkReadSupported() {
        return false;
    }

    /**
     * 在非主线程读取并解码区块;返回 null 表示磁盘不存在;必须支持并发调用，且须自行与 close() 互斥
     * （Level 关闭的有界排空超时后可能在读取进行中拆除底层存储）。
     * <p>
     * Read and decode a chunk off the main thread; null means absent on disk; must be safe for concurrent
     * calls and exclude close() itself (Level's bounded drain may time out mid-read).
     */
    @Nullable
    default BaseFullChunk readChunkOffThread(int chunkX, int chunkZ) {
        throw new UnsupportedOperationException();
    }

    /**
     * 不解码方块即可得知的存档区块地形版本，见 {@link BaseFullChunk#getTerrainVersion()}。区块不存在时返回 -1，未知时返回 0。
     * 可在任意线程调用。
     * <p>
     * Terrain version of a saved chunk as far as it is known without decoding blocks, see
     * {@link BaseFullChunk#getTerrainVersion()}. Returns -1 when there is no such chunk and 0 when unknown.
     * Callable from any thread.
     */
    default int peekTerrainVersion(int chunkX, int chunkZ) {
        return 0;
    }

    /**
     * 主线程挂载解码结果:仅当缓存中无此区块时放入;返回 null 表示成功放入,否则返回已存在的区块
     * <p>
     * Mount a decoded chunk on the main thread: only inserted if absent; returns null on success, or the existing chunk
     */
    @Nullable
    default BaseFullChunk putChunkIfAbsent(int chunkX, int chunkZ, BaseFullChunk chunk) {
        throw new UnsupportedOperationException();
    }

    /**
     * 挂起区块写是否积压(用于卸载削峰:积压时 Level 本 tick 暂停继续卸载脏区块)
     * <p>
     * Whether pending chunk writes are backlogged (throttles unloading: Level pauses further dirty-chunk unloads this tick)
     */
    default boolean isChunkSaveBacklogged() {
        return false;
    }

    BaseFullChunk getEmptyChunk(int chunkX, int chunkZ);

    void saveChunks();

    void saveChunk(int X, int Z);

    void saveChunk(int X, int Z, FullChunk chunk);

    void unloadChunks();

    boolean loadChunk(int X, int Z);

    boolean loadChunk(int X, int Z, boolean create);

    boolean unloadChunk(int X, int Z);

    boolean unloadChunk(int X, int Z, boolean safe);

    boolean isChunkGenerated(int X, int Z);

    boolean isChunkPopulated(int X, int Z);

    boolean isChunkLoaded(int X, int Z);

    boolean isChunkLoaded(long hash);

    void setChunk(int chunkX, int chunkZ, FullChunk chunk);

    String getName();

    boolean isRaining();

    void setRaining(boolean raining);

    int getRainTime();

    void setRainTime(int rainTime);

    boolean isThundering();

    void setThundering(boolean thundering);

    int getThunderTime();

    void setThunderTime(int thunderTime);

    long getCurrentTick();

    void setCurrentTick(long currentTick);

    long getTime();

    void setTime(long value);

    long getSeed();

    void setSeed(long value);

    Vector3 getSpawn();

    void setSpawn(Vector3 pos);

    Map<Long, ? extends FullChunk> getLoadedChunks();

    /**
     * Hashes of the loaded chunks at the time of the call, see {@link cn.nukkit.level.Level#chunkHash(int, int)}.
     * <p>
     * A caller that only needs coordinates should prefer this to {@link #getLoadedChunks()}: that one copies
     * the whole map and boxes every key.
     */
    default long[] getLoadedChunkHashes() {
        Map<Long, ? extends FullChunk> chunks = this.getLoadedChunks();
        long[] hashes = new long[chunks.size()];
        int i = 0;
        for (Long hash : chunks.keySet()) {
            hashes[i++] = hash;
        }
        return hashes;
    }

    /**
     * Number of loaded chunks, without copying them.
     */
    default int getLoadedChunkCount() {
        return this.getLoadedChunks().size();
    }

    void doGarbageCollection();

    default void doGarbageCollection(long time) {

    }

    Level getLevel();

    void close();

    void saveLevelData();

    void updateLevelName(String name);

    GameRules getGamerules();

    void setGameRules(GameRules rules);

    default int getMaximumLayer() {
        return 0;
    }

    default int getMinBlockY() {
        Level level = this.getLevel();
        return Math.max((level == null ? DimensionData.LEGACY_DIMENSION : level.getDimensionData()).getMinHeight(), 0);
    }

    default int getMaxBlockY() {
        Level level = this.getLevel();
        return Math.min((level == null ? DimensionData.LEGACY_DIMENSION : level.getDimensionData()).getMaxHeight(), 255);
    }
}
