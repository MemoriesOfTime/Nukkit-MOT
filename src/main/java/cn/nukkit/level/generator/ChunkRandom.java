package cn.nukkit.level.generator;

import cn.nukkit.level.Level;
import cn.nukkit.math.NukkitRandom;

/**
 * 装饰单个区块用的随机流，由世界种子与区块坐标唯一确定。
 * <p>
 * {@link NukkitRandom} 的状态转移会合并，抽取几千次后只在极短的环里循环，有时仅剩 4 个值。单个区块的矿脉就会
 * 用掉这么多次，之后的草木反复落在同几处，整块区块要么过密要么光秃。它仍用于地形噪声与结构选址，已有世界中的结构
 * 因此留在原处。
 * <p>
 * Random stream for decorating one chunk, determined by the world seed and the chunk position.
 * <p>
 * State transitions of {@link NukkitRandom} merge, so after a few thousand draws it only walks a very short loop,
 * sometimes of just 4 values. The ore veins of a single chunk use up that many draws. Plants and trees then keep
 * hitting the same few spots, which leaves whole chunks either overgrown or bare. Terrain noise and structure
 * placement stay on {@link NukkitRandom}, so structures keep their places in existing worlds.
 */
public final class ChunkRandom extends NukkitRandom {

    private static final long GAMMA = 0x9E3779B97F4A7C15L;

    private long state;

    public ChunkRandom(long worldSeed, int chunkX, int chunkZ) {
        super(0);
        this.setSeed(mix(worldSeed) ^ Level.chunkHash(chunkX, chunkZ));
    }

    @Override
    public void setSeed(long seed) {
        super.setSeed(seed);
        this.state = mix(seed);
    }

    // SplitMix64：周期 2^64，每个输出都充分混合。SplitMix64 has a period of 2^64 and mixes every output thoroughly.
    @Override
    public int nextSignedInt() {
        this.state += GAMMA;
        return (int) (mix(this.state) >>> 32);
    }

    /** SplitMix64 的混合函数，可用作坐标散列。<p>The SplitMix64 finalizer, which also serves as a hash for positions. */
    public static long mix(long value) {
        value = (value ^ value >>> 30) * 0xBF58476D1CE4E5B9L;
        value = (value ^ value >>> 27) * 0x94D049BB133111EBL;
        return value ^ value >>> 31;
    }
}
