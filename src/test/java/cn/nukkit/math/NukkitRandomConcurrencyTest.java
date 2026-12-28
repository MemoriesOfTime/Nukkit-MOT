package cn.nukkit.math;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NukkitRandomConcurrencyTest {
    @Test
    void pluginMonitorDoesNotBlockWorldRandomDraws() throws Exception {
        NukkitRandom random = NukkitRandom.seeded(301L);
        ExecutorService world = Executors.newSingleThreadExecutor();
        try {
            synchronized (random) {
                assertEquals(3452161, world.submit(random::nextSignedInt).get(5, TimeUnit.SECONDS));
            }
        } finally {
            world.shutdownNow();
        }
    }

    @Test
    void concurrentDrawsConsumeTheSameSequenceAsMaster() throws Exception {
        NukkitRandom random = NukkitRandom.seeded(301L);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(4);
        var sums = new ArrayList<Future<Long>>();
        try {
            for (int i = 0; i < 4; i++) sums.add(workers.submit(() -> {
                start.await();
                long sum = 0;
                for (int j = 0; j < 10_000; j++) sum += random.nextSignedInt();
                return sum;
            }));
            start.countDown();
            long total = 0;
            for (Future<Long> sum : sums) total += sum.get(5, TimeUnit.SECONDS);
            assertEquals(199889723496L, total);
            assertEquals(2106254800L, random.getSeed());
            random.setSeed(301L);
            assertEquals(3452161, random.nextSignedInt());
            assertEquals(-6194540, NukkitRandom.fromState(random.getSeed()).nextSignedInt());
        } finally {
            workers.shutdownNow();
        }
    }
}
