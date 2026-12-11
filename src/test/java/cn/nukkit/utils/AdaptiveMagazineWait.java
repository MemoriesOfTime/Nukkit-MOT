package cn.nukkit.utils;

import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 等待任务完成或 Netty adaptive magazine 锁等待，避免把低速 CI 执行误判为阻塞。
 * <p>Waits for task completion or a Netty adaptive magazine lock wait without mistaking slow CI execution for blockage.
 */
public final class AdaptiveMagazineWait {
    private AdaptiveMagazineWait() {
    }

    public static boolean awaitCompletion(Future<?> future, Thread worker) throws ExecutionException, InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (true) {
            try {
                future.get(10, TimeUnit.MILLISECONDS);
                return true;
            } catch (TimeoutException stillRunning) {
                if (isMagazineRetirement(worker.getStackTrace()) || System.nanoTime() >= deadline) {
                    return false;
                }
            }
        }
    }

    public static boolean isMagazineRetirement(StackTraceElement[] stack) {
        return Arrays.stream(stack).anyMatch(frame -> frame.getClassName().equals("io.netty.buffer.AdaptivePoolingAllocator$Magazine")
                && frame.getMethodName().equals("free"));
    }
}
