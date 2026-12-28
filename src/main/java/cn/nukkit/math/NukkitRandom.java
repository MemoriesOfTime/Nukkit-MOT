package cn.nukkit.math;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.concurrent.atomic.AtomicLongFieldUpdater;
import java.util.zip.CRC32;

/**
 * @author Angelic47
 * Nukkit Project
 */
public class NukkitRandom {
    // 保留子类可访问的 seed 字段，避免每次取随机数都锁住插件可见的对象。
    // Keep the seed field accessible to subclasses without locking the plugin-visible instance on every draw.
    private static final AtomicLongFieldUpdater<NukkitRandom> SEED =
            AtomicLongFieldUpdater.newUpdater(NukkitRandom.class, "seed");
    protected volatile long seed;

    public NukkitRandom() {
        this(-1);
    }

    public NukkitRandom(long seeds) {
        if (seeds == -1) {
            seeds = System.currentTimeMillis() / 1000L;
        }
        this.setSeed(seeds);
    }

    /**
     * 用 {@code seed} 播种；{@code -1} 也按普通种子处理，避免触发构造器的“取当前时间”语义。
     * <p>
     * Seeds a random with {@code seed}; {@code -1} is treated as a plain seed instead of triggering
     * the constructor's "current time" behaviour.
     */
    public static NukkitRandom seeded(long seed) {
        NukkitRandom random = new NukkitRandom(0L);
        random.setSeed(seed);
        return random;
    }

    public void setSeed(long seeds) {
        CRC32 crc32 = new CRC32();
        ByteBuffer buffer = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN);
        buffer.putInt((int) seeds);
        crc32.update(buffer.array());
        SEED.set(this, crc32.getValue());
    }

    public final long getSeed() {
        return seed;
    }

    /** 恢复已消费过随机数的状态，避免 setSeed 再次计算 CRC。<p>Restore a stream without hashing its state again. */
    public static NukkitRandom fromState(long state) {
        NukkitRandom random = new NukkitRandom(0L);
        random.seed = state;
        return random;
    }

    public int nextSignedInt() {
        long current;
        int value;
        do {
            current = this.seed;
            value = ((int) (current * 65535 + 31337) >> 8) + 1337;
        } while (!SEED.compareAndSet(this, current, current ^ value));
        return value;
    }

    public int nextInt() {
        return this.nextSignedInt() & 0x7fffffff;
    }

    public double nextDouble() {
        return (double) this.nextInt() / 0x7fffffff;
    }

    public float nextFloat() {
        return (float) this.nextInt() / 0x7fffffff;
    }

    public float nextSignedFloat() {
        return (float) this.nextInt() / 0x7fffffff;
    }

    public double nextSignedDouble() {
        return (double) this.nextSignedInt() / 0x7fffffff;
    }

    public boolean nextBoolean() {
        return (this.nextSignedInt() & 0x01) == 0;
    }

    public int nextRange() {
        return nextRange(0, 0x7fffffff);
    }

    public int nextRange(int start) {
        return nextRange(start, 0x7fffffff);
    }

    public int nextRange(int start, int end) {
        return start + (this.nextInt() % (end + 1 - start));
    }

    public int nextBoundedInt(int bound) {
        return bound == 0 ? 0 : this.nextInt() % bound;
    }

    /**
     * Fisher-Yates 洗牌，随机源固定时结果可复现。
     * <p>
     * Fisher-Yates shuffle, reproducible for a fixed random source.
     */
    public <T> void shuffle(List<T> list) {
        for (int i = list.size() - 1; i > 0; i--) {
            int j = this.nextBoundedInt(i + 1);
            T value = list.get(i);
            list.set(i, list.get(j));
            list.set(j, value);
        }
    }
}
