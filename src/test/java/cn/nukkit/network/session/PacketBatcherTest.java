package cn.nukkit.network.session;

import cn.nukkit.MockServer;
import cn.nukkit.network.CompressionProvider;
import cn.nukkit.network.protocol.BatchPacket;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.utils.BinaryStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class PacketBatcherTest {
    @BeforeAll
    static void initialize() { MockServer.init(); }

    @Test
    void nonEmptyBatchesMatchTheFormerEncoderByteForByte() {
        for (int[] sizes : new int[][]{{}, {0}, {1, 127, 128, 16383, 16384},
                {2097151, 1048571, 0, 1}, {PacketBatcher.MAX_BATCH_BYTES - 4, 1, 2},
                {PacketBatcher.MAX_BATCH_BYTES, 1}, {PacketBatcher.MAX_BATCH_BYTES + 1, 0}}) {
            List<DataPacket> packets = new ArrayList<>();
            for (int size : sizes) packets.add(new RawPacket(size, 19));
            List<byte[]> expected = collect(packets, false);
            expected.removeIf(batch -> batch.length == 0);
            List<byte[]> actual = collect(packets, true);
            assertEquals(expected.size(), actual.size(), Arrays.toString(sizes));
            for (int i = 0; i < expected.size(); i++) {
                assertArrayEquals(expected.get(i), actual.get(i), Arrays.toString(sizes) + " batch " + i);
            }
        }
    }

    @Test
    void randomBatchesAndSparePacketCapacityDoNotLeakPadding() {
        Random random = new Random(26_09_2026);
        for (int run = 0; run < 30; run++) {
            List<DataPacket> packets = new ArrayList<>();
            for (int p = 0; p < 20; p++) packets.add(new RawPacket(random.nextInt(32000), 67));
            assertArrayEquals(collect(packets, false).get(0), collect(packets, true).get(0));
        }
    }

    @Test
    void customGetBufferOverridesKeepTheirPayloadAndInvocationCount() {
        int[] calls = {0};
        RawPacket packet = new RawPacket(8192, 512) {
            @Override public byte[] getBuffer() {
                calls[0]++;
                return new byte[]{4, 5, 6};
            }
        };
        assertArrayEquals(new byte[]{3, 4, 5, 6}, collect(List.of(packet), true).get(0));
        assertEquals(1, calls[0]);
        calls[0] = 0;
        List<DataPacket> split = List.of(new RawPacket(PacketBatcher.MAX_BATCH_BYTES, 0), packet);
        List<byte[]> result = collect(split, true);
        assertArrayEquals(new byte[]{3, 4, 5, 6}, result.get(result.size() - 1));
        assertEquals(1, calls[0]);
    }

    @Test
    void splitSnapshotsThePendingPacketBeforeInvokingThePreviousSend() {
        RawPacket first = new RawPacket(PacketBatcher.MAX_BATCH_BYTES - 1, 0);
        RawPacket second = new RawPacket(50, 12);
        List<DataPacket> packets = List.of(first, second);
        List<byte[]> expected = collect(packets, false);
        List<byte[]> actual = new ArrayList<>();
        PacketBatcher.send(packets, stream -> {
            actual.add(stream.getBuffer());
            Arrays.fill(second.getBufferUnsafe(), (byte) 41);
        });
        assertEquals(expected.size(), actual.size());
        for (int i = 0; i < expected.size(); i++) assertArrayEquals(expected.get(i), actual.get(i));
    }

    @Test
    void allBuiltInCodecsKeepOwnedResultsAfterScratchReuse() throws Exception {
        List<DataPacket> packets = List.of(new RawPacket(32768, 55), new RawPacket(101, 17));
        byte[] expected = collect(packets, false).get(0);
        for (CompressionProvider provider : new CompressionProvider[]{CompressionProvider.NONE,
                CompressionProvider.ZLIB, CompressionProvider.ZLIB_RAW, CompressionProvider.SNAPPY,
                CompressionProvider.NETEASE_UNKNOWN}) {
            AtomicReference<byte[]> compressed = new AtomicReference<>();
            PacketBatcher.send(packets, stream -> {
                try { compressed.set(provider.compress(stream, 1)); }
                catch (Exception failure) { throw new AssertionError(failure); }
            });
            byte[] beforeReuse = compressed.get().clone();
            PacketBatcher.send(List.of(new RawPacket(65536, 99)), ignored -> { });
            assertArrayEquals(beforeReuse, compressed.get());
            CompressionProvider decoder = provider == CompressionProvider.NETEASE_UNKNOWN
                    ? CompressionProvider.ZLIB_RAW : provider;
            assertArrayEquals(expected, decoder.decompress(compressed.get()));
        }
    }

    @Test
    void nestedSendNeverOverwritesTheActiveOuterBuffer() {
        PacketBatcher.send(List.of(new RawPacket(512, 0)), outer -> {
            byte[] saved = outer.getBuffer();
            PacketBatcher.send(List.of(new RawPacket(8192, 0)), inner -> assertNotSame(outer, inner));
            assertArrayEquals(saved, outer.getBuffer());
        });
    }

    @Test
    void ordinaryBuffersAreReusedButOversizedBuffersAreNotRetained() throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        try {
            executor.submit(() -> {
                AtomicReference<BinaryStream> first = new AtomicReference<>();
                PacketBatcher.send(List.of(new RawPacket(4096, 0)), first::set);
                PacketBatcher.send(List.of(new RawPacket(100, 0)), stream -> assertSame(first.get(), stream));
                PacketBatcher.send(List.of(new RawPacket(PacketBatcher.MAX_RETAINED_BYTES + 1, 0)), first::set);
                PacketBatcher.send(List.of(new RawPacket(1, 0)), stream -> {
                    assertNotSame(first.get(), stream);
                    assertTrue(stream.getBufferUnsafe().length <= PacketBatcher.MAX_RETAINED_BYTES);
                });
            }).get();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void largeBatchesReuseScratchWithoutDoublingPastTheRetentionLimit() throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        try {
            executor.submit(() -> {
                List<DataPacket> packets = new ArrayList<>();
                for (int i = 0; i < 6; i++) packets.add(new RawPacket(500 * 1024, 0));
                byte[] expected = collect(packets, false).get(0);
                AtomicReference<byte[]> previous = new AtomicReference<>();
                PacketBatcher.send(packets, stream -> {
                    assertArrayEquals(expected, stream.getBuffer());
                    previous.set(stream.getBufferUnsafe());
                });
                int[] replacements = {0};
                for (int i = 0; i < 8; i++) {
                    PacketBatcher.send(packets, stream -> {
                        assertArrayEquals(expected, stream.getBuffer());
                        if (previous.getAndSet(stream.getBufferUnsafe()) != stream.getBufferUnsafe()) {
                            replacements[0]++;
                        }
                    });
                }
                System.out.println("PacketBatcher scratch replacements/8 warm sends: " + replacements[0]
                        + ", capacity=" + previous.get().length);
                assertEquals(0, replacements[0], "large batches must keep their warmed scratch");
                assertTrue(previous.get().length <= PacketBatcher.MAX_BATCH_BYTES + 5);
            }).get();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void throwingSendAndEncodingFailureReleaseCleanScratch() {
        assertThrows(IllegalStateException.class, () -> PacketBatcher.send(List.of(new RawPacket(500, 0)),
                ignored -> { throw new IllegalStateException("send failed"); }));
        assertThrows(IllegalArgumentException.class, () -> PacketBatcher.send(
                List.of(new RawPacket(90, 0), new BatchPacket()), ignored -> { }));
        List<DataPacket> next = List.of(new RawPacket(71, 0));
        assertArrayEquals(collect(next, false).get(0), collect(next, true).get(0));
    }

    @Test
    void concurrentThreadsUseDifferentScratchStreams() throws Exception {
        AtomicReference<BinaryStream> main = new AtomicReference<>();
        PacketBatcher.send(List.of(new RawPacket(500, 0)), main::set);
        var executor = Executors.newSingleThreadExecutor();
        try {
            executor.submit(() -> PacketBatcher.send(List.of(new RawPacket(500, 0)),
                    stream -> assertNotSame(main.get(), stream))).get();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void customCompressionProvidersKeepTheOriginalOwnershipPath() {
        CompressionProvider custom = new CompressionProvider() {
            public byte[] compress(BinaryStream packet, int level) { return packet.getBuffer(); }
            public byte[] decompress(byte[] compressed) { return compressed; }
        };
        assertFalse(PacketBatcher.supports(custom));
        assertTrue(PacketBatcher.supports(CompressionProvider.NONE));
        assertTrue(PacketBatcher.supports(CompressionProvider.ZLIB));
        assertTrue(PacketBatcher.supports(CompressionProvider.ZLIB_RAW));
        assertTrue(PacketBatcher.supports(CompressionProvider.SNAPPY));
        assertTrue(PacketBatcher.supports(CompressionProvider.NETEASE_UNKNOWN));
    }

    @Test
    void changingCodecDuringEncodingOrBetweenFlushesCannotRetainLeasedStorage() {
        for (boolean duringEncoding : new boolean[]{true, false}) {
            AtomicReference<CompressionProvider> current = new AtomicReference<>(CompressionProvider.NONE);
            List<BinaryStream> retained = new ArrayList<>();
            List<byte[]> expected = new ArrayList<>();
            CompressionProvider custom = new CompressionProvider() {
                public byte[] compress(BinaryStream input, int level) {
                    retained.add(input);
                    expected.add(input.getBuffer());
                    return input.getBufferUnsafe();
                }
                public byte[] decompress(byte[] input) { return input; }
            };
            RawPacket packet = new RawPacket(71, 9) {
                @Override public void encode() {
                    if (duringEncoding) current.set(custom);
                }
            };
            packet.isEncoded = false;
            List<DataPacket> packets = duringEncoding ? List.of(packet)
                    : List.of(new RawPacket(PacketBatcher.MAX_BATCH_BYTES, 0), packet);
            PacketBatcher.send(packets, stream -> {
                try {
                    PacketBatcher.compressBorrowed(current.get(), stream, 1);
                    if (!duringEncoding) current.set(custom);
                } catch (Exception error) { throw new AssertionError(error); }
            });
            PacketBatcher.send(List.of(new RawPacket(65536, 0)), ignored -> { });
            assertEquals(1, retained.size());
            assertArrayEquals(expected.get(0), retained.get(0).getBuffer());
        }
    }

    @Test
    void nativeBatchMovementAndMotionRunsMatchJavaByteForByteAndFrameSlices() {
        if (!cn.nukkit.utils.nativeaccel.NukkitNative.isAvailable()) {
            return;
        }
        try {
            for (int proto : new int[]{
                    cn.nukkit.network.protocol.ProtocolInfo.v1_20_0_23,
                    cn.nukkit.network.protocol.ProtocolInfo.v1_26_40,
                    cn.nukkit.network.protocol.ProtocolInfo.v1_26_60}) {
                List<DataPacket> javaList = buildMixedMovementBatch(proto);
                List<DataPacket> rustList = buildMixedMovementBatch(proto);

                cn.nukkit.utils.nativeaccel.NukkitNative.setV11OverridesForTest(false, false, false, false, false);
                List<byte[]> javaOut = collect(javaList, true);

                cn.nukkit.utils.nativeaccel.NukkitNative.setV11OverridesForTest(false, true, false, false, false);
                List<byte[]> rustOut = collect(rustList, true);

                assertEquals(javaOut.size(), rustOut.size());
                for (int b = 0; b < javaOut.size(); b++) {
                    assertArrayEquals(javaOut.get(b), rustOut.get(b), "PacketBatcher wire mismatch proto=" + proto);
                }
                for (int i = 0; i < javaList.size(); i++) {
                    assertTrue(rustList.get(i).isEncoded);
                    assertArrayEquals(javaList.get(i).getBuffer(), rustList.get(i).getBuffer());
                }
            }

            byte[] concat = new byte[512];
            new Random(99).nextBytes(concat);
            int[] offs = {0, 20, 180};
            int[] lens = {20, 150, 260};
            byte[] jFramed = new byte[512];
            byte[] rFramed = new byte[512];
            cn.nukkit.utils.nativeaccel.NukkitNative.setV11OverridesForTest(false, false, false, false, false);
            int jLen = PacketBatcher.framePreEncodedSlices(concat, offs, lens, 3, jFramed, 0, jFramed.length);
            cn.nukkit.utils.nativeaccel.NukkitNative.setV11OverridesForTest(false, true, false, false, false);
            int rLen = PacketBatcher.framePreEncodedSlices(concat, offs, lens, 3, rFramed, 0, rFramed.length);
            assertEquals(jLen, rLen);
            assertArrayEquals(Arrays.copyOf(jFramed, jLen), Arrays.copyOf(rFramed, rLen));
        } finally {
            cn.nukkit.utils.nativeaccel.NukkitNative.resetOverridesForTest();
        }
    }

    private static List<DataPacket> buildMixedMovementBatch(int proto) {
        List<DataPacket> list = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            cn.nukkit.network.protocol.MoveEntityDeltaPacket d = new cn.nukkit.network.protocol.MoveEntityDeltaPacket();
            d.protocol = proto;
            d.eid = 100L + i;
            d.flags = 0x3F | ((i & 1) != 0 ? cn.nukkit.network.protocol.MoveEntityDeltaPacket.FLAG_ON_GROUND : 0);
            d.x = i * 1.5f;
            d.y = 65.0f;
            d.z = -i * 2.25f;
            d.pitchDelta = i * 3.0;
            d.yawDelta = i * 15.0;
            d.headYawDelta = -i * 10.0;
            d.forceMove = (i & 2) != 0;
            d.forceCompletion = (i & 4) != 0;
            list.add(d);
        }
        list.add(new RawPacket(48, 0));
        for (int i = 0; i < 8; i++) {
            cn.nukkit.network.protocol.MoveEntityAbsolutePacket a = new cn.nukkit.network.protocol.MoveEntityAbsolutePacket();
            a.protocol = proto;
            a.eid = 500L + i;
            a.x = 10.0 + i;
            a.y = 70.5;
            a.z = -20.0 - i;
            a.pitch = 12.0;
            a.yaw = 90.0 + i * 5.0;
            a.headYaw = 95.0 + i * 5.0;
            a.onGround = true;
            a.teleport = (i & 2) != 0;
            a.forceCompletion = (i & 1) != 0;
            list.add(a);
        }
        for (int i = 0; i < 8; i++) {
            cn.nukkit.network.protocol.SetEntityMotionPacket m = new cn.nukkit.network.protocol.SetEntityMotionPacket();
            m.protocol = proto;
            m.eid = 900L + i;
            m.motionX = 0.15f * i;
            m.motionY = -0.08f;
            m.motionZ = -0.12f * i;
            m.tick = 4200L + i;
            list.add(m);
        }
        return list;
    }

    private static List<byte[]> collect(Collection<DataPacket> packets, boolean candidate) {
        List<byte[]> result = new ArrayList<>();
        Consumer<BinaryStream> sink = stream -> result.add(stream.getBuffer());
        if (candidate) PacketBatcher.send(packets, sink); else baseline(packets, sink);
        return result;
    }

    static void baseline(Collection<DataPacket> packets, Consumer<BinaryStream> send) {
        BinaryStream batched = new BinaryStream();
        for (DataPacket packet : packets) {
            if (packet instanceof BatchPacket) throw new IllegalArgumentException("Cannot batch BatchPacket");
            packet.tryEncode();
            byte[] bytes = packet.getBuffer();
            if (batched.getCount() + bytes.length > PacketBatcher.MAX_BATCH_BYTES) {
                send.accept(batched);
                batched = new BinaryStream();
            }
            batched.putUnsignedVarInt(bytes.length);
            batched.put(bytes);
        }
        send.accept(batched);
    }

    static class RawPacket extends DataPacket {
        RawPacket(int length, int spare) {
            byte[] data = new byte[length + spare];
            new Random(length).nextBytes(data);
            setBuffer(data);
            setCount(length);
            isEncoded = true;
        }
        @Override public byte pid() { return 1; }
        @Override public void encode() { throw new AssertionError("already encoded"); }
        @Override public void decode() { throw new AssertionError("outbound only"); }
    }
}
