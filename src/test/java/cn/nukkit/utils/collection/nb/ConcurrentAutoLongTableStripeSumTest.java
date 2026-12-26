package cn.nukkit.utils.collection.nb;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConcurrentAutoLongTableStripeSumTest {

    @Test
    void readsBothStripesFromLegacyTable() throws Exception {
        // 5867f40f0 wrote -11 at index 0 and 37 at index 8, independent of the test JVM's thread hashes.
        byte[] bytes = Base64.getMimeDecoder().decode("""
                rO0ABXNyADVjbi5udWtraXQudXRpbHMuY29sbGVjdGlvbi5uYi5Db25jdXJyZW50QXV0b0xvbmdUYWJsZZqke0JltiMLAgAB
                TAAEX2NhdHQAO0xjbi9udWtraXQvdXRpbHMvY29sbGVjdGlvbi9uYi9Db25jdXJyZW50QXV0b0xvbmdUYWJsZSRDQVQ7eHBz
                cgA5Y24ubnVra2l0LnV0aWxzLmNvbGxlY3Rpb24ubmIuQ29uY3VycmVudEF1dG9Mb25nVGFibGUkQ0FUGuOjRRaglbsCAARK
                ABBfZnV6enlfc3VtX2NhY2hlSgALX2Z1enp5X3RpbWVMAAVfbmV4dHEAfgABWwACX3R0AAJbSnhwAAAAAAAAAAAAAAAAAAAA
                AHB1cgACW0p4IAS1ErF1kwIAAHhwAAAAEP/////////1AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA
                AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAJQAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA
                AAAAAAAAAAAA
                """);
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
            var counter = (ConcurrentAutoLongTable) in.readObject();
            assertEquals(16, counter.internal_size());
            assertEquals(26L, counter.get());
            counter.increment();
            assertEquals(27L, counter.get());
        }
    }

    @Test
    void stripedUpdatesSetResetAndSerializationPreserveExactSum() throws Exception {
        ConcurrentAutoLongTable counter = new ConcurrentAutoLongTable();
        assertEquals(0L, counter.get());
        assertEquals(16, counter.internal_size());

        counter.add(25L);
        counter.decrement();
        counter.increment();
        counter.add(-5L);
        assertEquals(20L, counter.get());
        assertEquals(20, counter.intValue());
        assertEquals(20L, counter.longValue());
        assertEquals(20L, counter.estimate_get());
        assertEquals("20", counter.toString());

        counter.set(-20L);
        assertEquals(4, counter.internal_size());
        counter.decrement();
        assertEquals(-21L, counter.get());

        CountDownLatch start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(8);
        try {
            var futures = new ArrayList<Future<?>>(8);
            for (int t = 0; t < 8; t++) {
                futures.add(pool.submit(() -> {
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    for (int i = 0; i < 10_000; i++) {
                        counter.increment();
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> f : futures) {
                f.get(15, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        long expected = -21L + 80_000L;
        assertEquals(expected, counter.get());

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(counter);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            ConcurrentAutoLongTable restored = (ConcurrentAutoLongTable) in.readObject();
            assertEquals(expected, restored.get());
            restored.add(Long.MAX_VALUE - expected);
            assertEquals(Long.MAX_VALUE, restored.get());
            restored.increment();
            assertEquals(Long.MIN_VALUE, restored.get());
        }
    }
}
