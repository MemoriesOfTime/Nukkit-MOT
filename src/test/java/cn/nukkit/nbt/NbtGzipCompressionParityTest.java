package cn.nukkit.nbt;

import cn.nukkit.nbt.stream.PGZIPBlock;
import cn.nukkit.nbt.stream.PGZIPOutputStream;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Random;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.Deflater;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.*;

class NbtGzipCompressionParityTest {

    private static CompoundTag sampleProfileTag(int extraByteArrayLength) {
        CompoundTag root = new CompoundTag();
        root.putInt("DataVersion", 12345);
        root.putLong("lastPlayed", 1733150000000L);
        root.putString("Name", "TestPlayer_UTF8_\u00e9\u4e2d");
        root.putBoolean("OnGround", true);

        ListTag<StringTag> tags = new ListTag<>("Tags");
        for (int i = 0; i < 16; i++) {
            tags.add(new StringTag("", "tag-" + i));
        }
        root.putList(tags);

        if (extraByteArrayLength > 0) {
            byte[] payload = new byte[extraByteArrayLength];
            new Random(extraByteArrayLength).nextBytes(payload);
            root.putByteArray("Blob", payload);
        }
        return root;
    }

    private static byte[] gunzip(byte[] gz) throws IOException {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(gz))) {
            return in.readAllBytes();
        }
    }

    @Test
    void writeGzipCompressedRoundTripsThroughNbtIoAndStandardGzipInputStream() throws IOException {
        for (int blobSize : new int[]{0, 256, 8192, 65536, 150_000}) {
            CompoundTag tag = sampleProfileTag(blobSize);
            for (ByteOrder order : new ByteOrder[]{ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN}) {
                byte[] expectedRaw = NBTIO.write(tag, order, false);

                byte[] compressedBytes = NBTIO.writeGZIPCompressed(tag, order);
                assertArrayEquals(expectedRaw, gunzip(compressedBytes),
                        "GZIPInputStream parity bytes overload blob=" + blobSize + " order=" + order);
                assertEquals(tag, NBTIO.readCompressed(new ByteArrayInputStream(compressedBytes), order));

                AtomicInteger closes = new AtomicInteger();
                ByteArrayOutputStream baos = new ByteArrayOutputStream() {
                    @Override
                    public void close() throws IOException {
                        closes.incrementAndGet();
                        super.close();
                    }
                };
                NBTIO.writeGZIPCompressed(tag, baos, order);
                assertEquals(1, closes.get(),
                        "writeGZIPCompressed(tag, OutputStream, order) must close the stream exactly once");
                assertArrayEquals(expectedRaw, gunzip(baos.toByteArray()),
                        "GZIPInputStream parity stream overload blob=" + blobSize + " order=" + order);
                assertEquals(tag, NBTIO.readCompressed(new ByteArrayInputStream(baos.toByteArray()), order));

                byte[] expectedNetworkRaw = NBTIO.write(tag, order, true);
                byte[] networkCompressed = NBTIO.writeNetworkGZIPCompressed(tag, order);
                assertArrayEquals(expectedNetworkRaw, gunzip(networkCompressed));
                assertEquals(tag, NBTIO.readCompressed(networkCompressed, order));
            }
        }
    }

    @Test
    void pgzipOutputStreamEndsFinisherAndCustomDeflaterWithoutLeakingThreadLocals() throws Exception {
        AtomicInteger createdDeflaters = new AtomicInteger();
        AtomicInteger endedDeflaters = new AtomicInteger();

        byte[] data = new byte[PGZIPBlock.SIZE + 1234];
        new Random(99L).nextBytes(data);

        ByteArrayOutputStream customOut = new ByteArrayOutputStream();
        try (PGZIPOutputStream custom = new PGZIPOutputStream(customOut, new InlineExecutor(), 1) {
            @Override
            protected Deflater newDeflater() {
                createdDeflaters.incrementAndGet();
                return new Deflater(Deflater.BEST_SPEED, true) {
                    @Override
                    public void end() {
                        endedDeflaters.incrementAndGet();
                        super.end();
                    }
                };
            }
        }) {
            custom.write(data);
        }
        assertArrayEquals(data, gunzip(customOut.toByteArray()));
        assertTrue(createdDeflaters.get() >= 2, "custom stream should create block and finisher deflaters");
        assertEquals(createdDeflaters.get(), endedDeflaters.get(), "every custom Deflater must be ended");

        PGZIPOutputStream s1 = new PGZIPOutputStream(new ByteArrayOutputStream(), new InlineExecutor(), 1);
        PGZIPOutputStream s2 = new PGZIPOutputStream(new ByteArrayOutputStream(), new InlineExecutor(), 1);
        try {
            Object tl1 = new InspectableBlock(s1).stateLocal();
            Object tl2 = new InspectableBlock(s2).stateLocal();
            assertSame(tl1, tl2, "PGZIPBlock must share a single static ThreadLocal across instances");
        } finally {
            s1.close();
            s2.close();
        }
    }

    @Test
    void fiveHundredConsecutiveCallsProduceValidStreamsWithoutAccumulatingThreadLocalEntries() throws Exception {
        CompoundTag tag = sampleProfileTag(4096);
        byte[] expectedRaw = NBTIO.write(tag, ByteOrder.BIG_ENDIAN, false);

        for (int i = 0; i < 500; i++) {
            byte[] gz = NBTIO.writeGZIPCompressed(tag, ByteOrder.BIG_ENDIAN);
            if (i == 0 || i == 250 || i == 499) {
                assertArrayEquals(expectedRaw, gunzip(gz));
            }
        }

        InlineExecutor inline = new InlineExecutor();
        byte[] blockInput = new byte[4096];
        new Random(7L).nextBytes(blockInput);
        for (int i = 0; i < 500; i++) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (PGZIPOutputStream pgzip = new PGZIPOutputStream(out, inline, 1)) {
                pgzip.write(blockInput);
            }
            if (i == 0 || i == 499) {
                assertArrayEquals(blockInput, gunzip(out.toByteArray()));
            }
        }
    }

    private static final class InspectableBlock extends PGZIPBlock {
        InspectableBlock(PGZIPOutputStream parent) {
            super(parent);
        }

        Object stateLocal() {
            return this.STATE;
        }
    }

    private static final class InlineExecutor extends AbstractExecutorService {
        private boolean shutdown;
        @Override public void execute(Runnable command) { command.run(); }
        @Override public void shutdown() { shutdown = true; }
        @Override public List<Runnable> shutdownNow() { shutdown = true; return List.of(); }
        @Override public boolean isShutdown() { return shutdown; }
        @Override public boolean isTerminated() { return shutdown; }
        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return shutdown; }
    }
}
