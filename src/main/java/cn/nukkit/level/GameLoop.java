package cn.nukkit.level;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

/**
 * Independent game loop for Level parallel ticking.
 * <p>
 * Adapted from Allay (<a href="https://github.com/AllayMC/Allay">Allay</a>)
 */
public final class GameLoop {

    private static final Logger log = LogManager.getLogger(GameLoop.class);

    private final AtomicBoolean running = new AtomicBoolean(true);
    private final Runnable onStart;
    private final GameLoopTickCallback onTickCallback;
    private final Runnable onIdle;
    private final Runnable onStop;
    private volatile Thread loopThread;
    private final int loopCountPerSec;
    private final long[] tickSummary;
    private final float[] msptSummary;
    private volatile int ringIndex;
    private volatile long tick;
    private volatile long lastTickStartMillis;

    private GameLoop(Runnable onStart, GameLoopTickCallback onTick,
                     Runnable onIdle, Runnable onStop,
                     int loopCountPerSec, long currentTick) {
        if (loopCountPerSec <= 0) {
            throw new IllegalArgumentException("loopCountPerSec must be > 0");
        }
        this.onStart = onStart;
        this.onTickCallback = onTick;
        this.onIdle = onIdle;
        this.onStop = onStop;
        this.loopCountPerSec = loopCountPerSec;
        this.tick = currentTick;
        this.tickSummary = new long[loopCountPerSec];
        this.msptSummary = new float[loopCountPerSec];
        // Default to 0; getTPS/getMSPT skip unset entries
    }

    public static GameLoopBuilder builder() {
        return new GameLoopBuilder();
    }

    public void startLoop() {
        loopThread = Thread.currentThread();
        long previousStart = 0;
        long elapsedNanos = -1;
        long nanoSleepTime = 0;
        long idealNanoPerTick = 1_000_000_000L / loopCountPerSec;
        try {
            onStart.run();
            while (running.get()) {
                long startTime = System.nanoTime();
                if (previousStart != 0) recordInterval(startTime - previousStart, elapsedNanos);
                previousStart = startTime;
                lastTickStartMillis = System.currentTimeMillis();
                elapsedNanos = -1;
                try {
                    elapsedNanos = (long) onTickCallback.onTick(this, startTime);
                } catch (Exception e) {
                    log.error("Exception in game loop tick " + tick, e);
                }
                // 逻辑时间每次迭代都推进（对齐旧主循环语义），跳过的迭代后实体 tickDiff 才能补上
                tick++;
                if (elapsedNanos >= 0) {
                    // 慢刻已占用后续跳刻的时间。下一次真正执行时最多追赶一刻。
                    // Skips consume the slow tick's overrun. Carry at most one tick into the next update.
                    nanoSleepTime = Math.max(nanoSleepTime, -idealNanoPerTick) + idealNanoPerTick - elapsedNanos;
                } else {
                    // Skipped or errored tick - still account for actual elapsed time
                    nanoSleepTime += idealNanoPerTick - (System.nanoTime() - startTime);
                }
                // 与主循环一样，超过一秒的积压不再追赶。
                nanoSleepTime = idle(Math.max(nanoSleepTime, -1_000_000_000L));
            }
        } finally {
            // finally 兜底：tick 抛 Error 时也清状态、触发 onStop
            running.set(false);
            lastTickStartMillis = 0L;
            loopThread = null;
            onStop.run();
        }
    }

    private long idle(long remaining) {
        while (remaining > 0 && running.get()) {
            long start = System.nanoTime();
            LockSupport.parkNanos(remaining);
            if (onIdle != null && running.get()) onIdle.run();
            remaining -= System.nanoTime() - start;
        }
        return remaining;
    }

    public void wakeUp() {
        Thread t = loopThread;
        if (t != null) {
            LockSupport.unpark(t);
        }
    }

    public void stop() {
        running.set(false);
        wakeUp();
    }

    public boolean isRunning() {
        return running.get();
    }

    public long getTick() {
        return tick;
    }

    public long getLastTickStartMillis() {
        return lastTickStartMillis;
    }

    public float getTPS() {
        int oldest = this.ringIndex;
        long nanos = 0;
        int completed = 0;
        for (int i = 0; i < tickSummary.length; i++) {
            long interval = tickSummary[(oldest + i) % tickSummary.length];
            nanos += Math.abs(interval);
            if (interval > 0) completed++;
        }
        return nanos == 0 ? 0 : Math.min(loopCountPerSec, completed * 1_000_000_000f / nanos);
    }

    public float getMSPT() {
        int oldest = this.ringIndex;
        float sum = 0;
        int count = 0;
        for (int i = 0; i < msptSummary.length; i++) {
            float m = msptSummary[(oldest + i) % msptSummary.length];
            if (m > 0) { sum += m; count++; }
        }
        return count > 0 ? sum / count : 0;
    }

    public float getTickUsage() {
        return getMSPT() / (1000f / loopCountPerSec);
    }

    // 相邻刻起点间隔含空闲时的收包开销。负数表示跳刻，只计时间。
    // Start-to-start intervals include idle packet handling. Skipped ticks contribute time only.
    private void recordInterval(long nanos, long workNanos) {
        tickSummary[ringIndex] = workNanos >= 0 ? nanos : -nanos;
        msptSummary[ringIndex] = Math.max(0, workNanos) / 1_000_000f;
        ringIndex = (ringIndex + 1) % tickSummary.length;
    }

    public static class GameLoopBuilder {
        private Runnable onStart = () -> {};
        private GameLoopTickCallback onTick = (gl, startNanos) -> 0L;
        private Runnable onIdle;
        private Runnable onStop = () -> {};
        private int loopCountPerSec = 20;
        private long currentTick = 0;

        public GameLoopBuilder onStart(Runnable onStart) {
            this.onStart = onStart;
            return this;
        }

        public GameLoopBuilder onTick(GameLoopTickCallback onTick) {
            this.onTick = onTick;
            return this;
        }

        public GameLoopBuilder onIdle(Runnable onIdle) {
            this.onIdle = onIdle;
            return this;
        }

        public GameLoopBuilder onStop(Runnable onStop) {
            this.onStop = onStop;
            return this;
        }

        public GameLoopBuilder loopCountPerSec(int loopCountPerSec) {
            this.loopCountPerSec = loopCountPerSec;
            return this;
        }

        public GameLoopBuilder currentTick(long currentTick) {
            this.currentTick = currentTick;
            return this;
        }

        public GameLoop build() {
            return new GameLoop(onStart, onTick, onIdle, onStop, loopCountPerSec, currentTick);
        }
    }

    /**
     * Callback for game loop tick.
     * @return elapsed nanoseconds, or a negative value for a skipped tick
     */
    @FunctionalInterface
    public interface GameLoopTickCallback {
        long onTick(GameLoop loop, long startNanos);
    }
}
