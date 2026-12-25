package cn.nukkit.network.session;

import cn.nukkit.network.CompressionProvider;
import cn.nukkit.network.protocol.BatchPacket;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.MoveEntityAbsolutePacket;
import cn.nukkit.network.protocol.MoveEntityDeltaPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.protocol.SetEntityMotionPacket;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.nativeaccel.NukkitNative;
import cn.nukkit.utils.nativeaccel.NukkitNativeBackend;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;

/** Frames outgoing packets with reusable scratch storage for built-in synchronous compression. */
final class PacketBatcher {
    static final int MAX_BATCH_BYTES = 3 * 1024 * 1024;
    // One idle scratch per thread: retained memory <= thread count * (3 MiB + one varint).
    static final int MAX_RETAINED_BYTES = MAX_BATCH_BYTES + 5;
    private static final int MAX_ARRAY_SIZE = Integer.MAX_VALUE - 8;
    private static final int NATIVE_PACKET_RUN_CAP = 256;
    private static final int MAX_FRAMED_MOVEMENT_PACKET_BYTES = 40;
    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);
    private static final ClassValue<Boolean> DIRECT_BUFFER = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                return type.getMethod("getBuffer").getDeclaringClass() == BinaryStream.class
                        && type.getMethod("getBufferUnsafe").getDeclaringClass() == BinaryStream.class
                        && type.getMethod("getCount").getDeclaringClass() == BinaryStream.class;
            } catch (NoSuchMethodException impossible) {
                return false;
            }
        }
    };

    private PacketBatcher() { }

    static boolean supports(CompressionProvider provider) {
        // Plugins may provide codecs with different input ownership. Keep their original path.
        return provider == CompressionProvider.NONE || provider == CompressionProvider.ZLIB
                || provider == CompressionProvider.ZLIB_RAW || provider == CompressionProvider.SNAPPY
                || provider == CompressionProvider.NETEASE_UNKNOWN;
    }

    static byte[] compressBorrowed(CompressionProvider provider, BinaryStream batched, int level)
            throws Exception {
        // The provider can change while encode() or a preceding split callback runs.
        // Unknown codecs may retain their input, so only built-ins receive leased storage.
        BinaryStream input = supports(provider) ? batched : new BinaryStream(batched.getBuffer());
        return provider.compress(input, level);
    }

    /** The consumer must finish reading the stream before returning; it must not retain the stream. */
    static void send(Collection<DataPacket> packets, Consumer<BinaryStream> send) {
        Scratch scratch = SCRATCH.get();
        BinaryStream batched = scratch.idle;
        scratch.idle = null; // A reentrant send leases another stream, never the active one.
        if (batched == null) batched = new BinaryStream();
        try {
            if (packets instanceof List<DataPacket> list) {
                int n = list.size();
                boolean useNative = n >= 2 && NukkitNative.isNetworkEnabled();
                for (int i = 0; i < n; ) {
                    if (useNative) {
                        int consumed = tryBatchNativeRun(scratch, batched, list, i, n);
                        if (consumed > 0) {
                            i += consumed;
                            continue;
                        }
                    }
                    batchOne(batched, list.get(i), send);
                    i++;
                }
            } else {
                for (DataPacket packet : packets) {
                    batchOne(batched, packet, send);
                }
            }
            if (batched.getCount() > 0) {
                send.accept(batched);
            }
        } finally {
            batched.reset();
            if (batched.getBufferUnsafe().length <= MAX_RETAINED_BYTES && scratch.idle == null) {
                scratch.idle = batched;
            }
        }
    }

    private static void batchOne(BinaryStream batched, DataPacket packet, Consumer<BinaryStream> send) {
        if (packet instanceof BatchPacket) {
            throw new IllegalArgumentException("Cannot batch BatchPacket");
        }
        packet.tryEncode();
        int length;
        byte[] source;
        boolean borrowed = DIRECT_BUFFER.get(packet.getClass());
        if (borrowed) {
            length = packet.getCount();
            source = packet.getBufferUnsafe();
            if (source == null || length < 0 || length > source.length) {
                source = packet.getBuffer();
                length = source.length;
                borrowed = false;
            }
        } else {
            source = packet.getBuffer();
            length = source.length;
        }
        if (shouldFlushBatch(batched, length)) {
            if (borrowed) source = Arrays.copyOf(source, length);
            send.accept(batched);
            batched.reset();
        }
        append(batched, source, length);
    }

    static void sendWithFreshBuffers(Collection<DataPacket> packets, Consumer<BinaryStream> send) {
        BinaryStream batched = new BinaryStream();
        for (DataPacket packet : packets) {
            if (packet instanceof BatchPacket) {
                throw new IllegalArgumentException("Cannot batch BatchPacket");
            }
            packet.tryEncode();
            byte[] buf = packet.getBuffer();
            if (shouldFlushBatch(batched, buf.length)) {
                send.accept(batched);
                batched = new BinaryStream();
            }
            batched.putUnsignedVarInt(buf.length);
            batched.put(buf);
        }
        if (batched.getCount() > 0) {
            send.accept(batched);
        }
    }

    private static boolean shouldFlushBatch(BinaryStream batched, int nextPacketBytes) {
        int batchBytes = batched.getCount();
        return batchBytes > 0 && nextPacketBytes > MAX_BATCH_BYTES - batchBytes;
    }

    private static void append(BinaryStream stream, byte[] source, int length) {
        int prefixBytes = 1;
        for (int remaining = length >>> 7; remaining != 0; remaining >>>= 7) prefixBytes++;
        int previousCount = stream.getCount();
        long required = (long) previousCount + prefixBytes + length;
        if (required > MAX_ARRAY_SIZE) throw new OutOfMemoryError("Packet batch is too large");
        byte[] buffer = stream.getBufferUnsafe();
        if (required > buffer.length) {
            int capacity = (int) Math.max(required, Math.min((long) buffer.length * 2, MAX_RETAINED_BYTES));
            stream.setBuffer(Arrays.copyOf(buffer, capacity));
            stream.setCount(previousCount);
        }
        stream.putUnsignedVarInt(length);
        System.arraycopy(source, 0, stream.getBufferUnsafe(), stream.getCount(), length);
        stream.setCount((int) required);
    }

    private static byte[] ensureBatchedCapacity(BinaryStream stream, int extraBytes) {
        long required = (long) stream.getCount() + extraBytes;
        if (required > MAX_ARRAY_SIZE) {
            throw new OutOfMemoryError("Packet batch is too large");
        }
        byte[] buffer = stream.getBufferUnsafe();
        if (required > buffer.length) {
            int prevCount = stream.getCount();
            int capacity = (int) Math.max(required, Math.min((long) buffer.length * 2L, MAX_RETAINED_BYTES));
            buffer = Arrays.copyOf(buffer, capacity);
            stream.setBuffer(buffer);
            stream.setCount(prevCount);
        }
        return buffer;
    }

    private static int varUIntBytes(int v) {
        int bytes = 1;
        for (int rem = v >>> 7; rem != 0; rem >>>= 7) {
            bytes++;
        }
        return bytes;
    }

    private static void finalizeNativeEncodedRun(List<DataPacket> list, int start, int count,
                                                 byte[] batchedBuf, int baseOffset, int[] endOffsets) {
        int prevEnd = 0;
        for (int k = 0; k < count; k++) {
            DataPacket pkt = list.get(start + k);
            int curEnd = endOffsets[k];
            int totalEntryBytes = curEnd - prevEnd;
            int hdr = totalEntryBytes <= 128 ? 1 : varUIntBytes(totalEntryBytes - 2);
            int bodyLen = totalEntryBytes - hdr;
            int bodyStart = baseOffset + prevEnd + hdr;
            pkt.finishNativeOwnedBatchEncode(Arrays.copyOfRange(batchedBuf, bodyStart, bodyStart + bodyLen), bodyLen);
            prevEnd = curEnd;
        }
    }

    private static int tryBatchNativeRun(Scratch scratch, BinaryStream batched, List<DataPacket> list, int start, int total) {
        if (scratch.nativeInUse) {
            return 0;
        }
        int room = MAX_BATCH_BYTES - batched.getCount();
        int maxRun = Math.min(total - start, Math.min(NATIVE_PACKET_RUN_CAP, room / MAX_FRAMED_MOVEMENT_PACKET_BYTES));
        if (maxRun < 2) {
            return 0;
        }
        DataPacket first = list.get(start);
        if (first == null || !DIRECT_BUFFER.get(first.getClass())) {
            return 0;
        }
        if (first.isEncoded) {
            return tryBatchPreEncodedRun(scratch, batched, list, start, Math.min(total - start, NATIVE_PACKET_RUN_CAP));
        }
        Class<?> cls = first.getClass();
        if (cls == MoveEntityDeltaPacket.class) {
            return tryBatchMoveDeltaRun(scratch, batched, list, start, maxRun);
        }
        if (cls == MoveEntityAbsolutePacket.class) {
            return tryBatchMoveAbsRun(scratch, batched, list, start, maxRun);
        }
        if (cls == SetEntityMotionPacket.class) {
            return tryBatchMotionRun(scratch, batched, list, start, maxRun);
        }
        return 0;
    }

    private static int tryBatchMoveDeltaRun(Scratch scratch, BinaryStream batched, List<DataPacket> list, int start, int maxRun) {
        DataPacket first = list.get(start);
        if (first.protocol < ProtocolInfo.v1_16_100) {
            return 0;
        }
        int bucket = MoveEntityDeltaPacket.nativeFormatBucket(first.protocol);
        int count = 1;
        while (count < maxRun) {
            DataPacket p = list.get(start + count);
            if (p == null || p.isEncoded || p.getClass() != MoveEntityDeltaPacket.class
                    || p.protocol < ProtocolInfo.v1_16_100
                    || !DIRECT_BUFFER.get(p.getClass())
                    || MoveEntityDeltaPacket.nativeFormatBucket(p.protocol) != bucket) {
                break;
            }
            count++;
        }
        if (count < 2) {
            return 0;
        }
        NukkitNativeBackend backend = NukkitNative.backend();
        if (backend == null) {
            return 0;
        }
        scratch.ensureNativeArrays();
        scratch.nativeInUse = true;
        try {
            long[] eids = scratch.nativeEids;
            int[] flags = scratch.nativeFlags;
            byte[] bools = scratch.nativeBytes;
            int[] xyz = scratch.nativeXyzBits;
            double[] rot = scratch.nativeRotDeg;
            int[] ends = scratch.nativeEndOffsets;
            for (int k = 0; k < count; k++) {
                MoveEntityDeltaPacket d = (MoveEntityDeltaPacket) list.get(start + k);
                eids[k] = d.eid;
                flags[k] = d.flags;
                bools[k] = d.nativeBooleanMask();
                int b3 = k * 3;
                xyz[b3] = Float.floatToRawIntBits(d.x);
                xyz[b3 + 1] = Float.floatToRawIntBits(d.y);
                xyz[b3 + 2] = Float.floatToRawIntBits(d.z);
                rot[b3] = d.pitchDelta;
                rot[b3 + 1] = d.yawDelta;
                rot[b3 + 2] = d.headYawDelta;
            }
            int reserve = count * MAX_FRAMED_MOVEMENT_PACKET_BYTES;
            byte[] buf = ensureBatchedCapacity(batched, reserve);
            int basePos = batched.getCount();
            int written = backend.netEncodeMoveDeltaBatch(
                    first.packetId(),
                    count, eids, flags, bools, xyz, rot, bucket, true,
                    buf, basePos, buf.length - basePos, ends);
            if (written <= 0) {
                return 0;
            }
            batched.setCount(basePos + written);
            finalizeNativeEncodedRun(list, start, count, buf, basePos, ends);
            return count;
        } finally {
            scratch.nativeInUse = false;
        }
    }

    private static int tryBatchMoveAbsRun(Scratch scratch, BinaryStream batched, List<DataPacket> list, int start, int maxRun) {
        DataPacket first = list.get(start);
        if (first.protocol <= 274) {
            return 0;
        }
        int count = 1;
        while (count < maxRun) {
            DataPacket p = list.get(start + count);
            if (p == null || p.isEncoded || p.getClass() != MoveEntityAbsolutePacket.class
                    || p.protocol <= 274
                    || !DIRECT_BUFFER.get(p.getClass())) {
                break;
            }
            count++;
        }
        if (count < 2) {
            return 0;
        }
        NukkitNativeBackend backend = NukkitNative.backend();
        if (backend == null) {
            return 0;
        }
        scratch.ensureNativeArrays();
        scratch.nativeInUse = true;
        try {
            long[] eids = scratch.nativeEids;
            byte[] flags = scratch.nativeBytes;
            int[] xyz = scratch.nativeXyzBits;
            double[] rot = scratch.nativeRotDeg;
            int[] ends = scratch.nativeEndOffsets;
            for (int k = 0; k < count; k++) {
                MoveEntityAbsolutePacket a = (MoveEntityAbsolutePacket) list.get(start + k);
                eids[k] = a.eid;
                flags[k] = a.nativeMovementFlags();
                int b3 = k * 3;
                xyz[b3] = Float.floatToRawIntBits((float) a.x);
                xyz[b3 + 1] = Float.floatToRawIntBits((float) a.y);
                xyz[b3 + 2] = Float.floatToRawIntBits((float) a.z);
                rot[b3] = a.pitch;
                rot[b3 + 1] = a.yaw;
                rot[b3 + 2] = a.headYaw;
            }
            int reserve = count * MAX_FRAMED_MOVEMENT_PACKET_BYTES;
            byte[] buf = ensureBatchedCapacity(batched, reserve);
            int basePos = batched.getCount();
            int written = backend.netEncodeMoveAbsBatch(
                    first.packetId(),
                    count, eids, flags, xyz, rot, true,
                    buf, basePos, buf.length - basePos, ends);
            if (written <= 0) {
                return 0;
            }
            batched.setCount(basePos + written);
            finalizeNativeEncodedRun(list, start, count, buf, basePos, ends);
            return count;
        } finally {
            scratch.nativeInUse = false;
        }
    }

    private static int tryBatchMotionRun(Scratch scratch, BinaryStream batched, List<DataPacket> list, int start, int maxRun) {
        DataPacket first = list.get(start);
        if (first.protocol <= 274) {
            return 0;
        }
        int bucket = first.protocol >= ProtocolInfo.v1_20_70 ? 1 : 0;
        int count = 1;
        while (count < maxRun) {
            DataPacket p = list.get(start + count);
            if (p == null || p.isEncoded || p.getClass() != SetEntityMotionPacket.class
                    || p.protocol <= 274
                    || !DIRECT_BUFFER.get(p.getClass())
                    || (p.protocol >= ProtocolInfo.v1_20_70 ? 1 : 0) != bucket) {
                break;
            }
            count++;
        }
        if (count < 2) {
            return 0;
        }
        NukkitNativeBackend backend = NukkitNative.backend();
        if (backend == null) {
            return 0;
        }
        scratch.ensureNativeArrays();
        scratch.nativeInUse = true;
        try {
            long[] eids = scratch.nativeEids;
            int[] mot = scratch.nativeXyzBits;
            long[] ticks = scratch.nativeTicks;
            int[] ends = scratch.nativeEndOffsets;
            for (int k = 0; k < count; k++) {
                SetEntityMotionPacket m = (SetEntityMotionPacket) list.get(start + k);
                eids[k] = m.eid;
                int b3 = k * 3;
                mot[b3] = Float.floatToRawIntBits(m.motionX);
                mot[b3 + 1] = Float.floatToRawIntBits(m.motionY);
                mot[b3 + 2] = Float.floatToRawIntBits(m.motionZ);
                ticks[k] = m.tick;
            }
            int reserve = count * MAX_FRAMED_MOVEMENT_PACKET_BYTES;
            byte[] buf = ensureBatchedCapacity(batched, reserve);
            int basePos = batched.getCount();
            int written = backend.netEncodeMotionBatch(
                    first.packetId(),
                    count, eids, mot, ticks, bucket, true,
                    buf, basePos, buf.length - basePos, ends);
            if (written <= 0) {
                return 0;
            }
            batched.setCount(basePos + written);
            finalizeNativeEncodedRun(list, start, count, buf, basePos, ends);
            return count;
        } finally {
            scratch.nativeInUse = false;
        }
    }

    /**
     * Frames pre-encoded raw packet slices into {@code dst} with VarUInt length prefixes in a single native pass
     * (falling back to pure Java when native networking is inactive).
     */
    static int framePreEncodedSlices(byte[] srcConcat, int[] sliceOffsets, int[] sliceLengths, int count,
                                     byte[] dst, int dstOff, int dstCap) {
        if (count < 0 || dst == null || dstOff < 0 || dstCap < 0 || dstOff > dst.length - dstCap) {
            return -1;
        }
        if (count == 0) {
            return 0;
        }
        if (NukkitNative.isNetworkEnabled()) {
            NukkitNativeBackend backend = NukkitNative.backend();
            if (backend != null) {
                int w = backend.netFrameVaruintSlices(
                        srcConcat, 0, srcConcat.length, sliceOffsets, sliceLengths, count, dst, dstOff, dstCap);
                if (w >= 0) {
                    return w;
                }
            }
        }
        int pos = dstOff;
        int limit = dstOff + dstCap;
        for (int i = 0; i < count; i++) {
            int off = sliceOffsets[i];
            int len = sliceLengths[i];
            int hdr = varUIntBytes(len);
            if (off < 0 || len < 0 || off > srcConcat.length - len || pos + hdr + len > limit) {
                return -2;
            }
            int v = len;
            while ((v & ~0x7F) != 0) {
                dst[pos++] = (byte) ((v & 0x7F) | 0x80);
                v >>>= 7;
            }
            dst[pos++] = (byte) v;
            System.arraycopy(srcConcat, off, dst, pos, len);
            pos += len;
        }
        return pos - dstOff;
    }

    private static int tryBatchPreEncodedRun(Scratch scratch, BinaryStream batched, List<DataPacket> list, int start, int limit) {
        if (limit < 2) {
            return 0;
        }
        scratch.ensureNativeArrays();
        byte[] concat = scratch.nativePreConcat;
        int[] offsets = scratch.nativeFlags;
        int[] lengths = scratch.nativeEndOffsets;
        int count = 0;
        int concatPos = 0;
        int framedTotal = 0;
        int room = MAX_BATCH_BYTES - batched.getCount();
        while (count < limit) {
            DataPacket p = list.get(start + count);
            if (p == null || (p instanceof BatchPacket) || !p.isEncoded || !DIRECT_BUFFER.get(p.getClass())) {
                break;
            }
            byte[] raw = p.getBufferUnsafe();
            int len = p.getCount();
            if (raw == null || len < 0 || len > raw.length || concatPos + len > concat.length) {
                break;
            }
            int entryBytes = varUIntBytes(len) + len;
            if (batched.getCount() + framedTotal + entryBytes > MAX_BATCH_BYTES || framedTotal + entryBytes > room) {
                break;
            }
            System.arraycopy(raw, 0, concat, concatPos, len);
            offsets[count] = concatPos;
            lengths[count] = len;
            concatPos += len;
            framedTotal += entryBytes;
            count++;
        }
        if (count < 2) {
            return 0;
        }
        scratch.nativeInUse = true;
        try {
            byte[] dst = ensureBatchedCapacity(batched, framedTotal);
            int basePos = batched.getCount();
            int written = framePreEncodedSlices(concat, offsets, lengths, count, dst, basePos, dst.length - basePos);
            if (written <= 0) {
                return 0;
            }
            batched.setCount(basePos + written);
            return count;
        } finally {
            scratch.nativeInUse = false;
        }
    }

    private static final class Scratch {
        private BinaryStream idle;
        private boolean nativeInUse;
        private long[] nativeEids;
        private long[] nativeTicks;
        private int[] nativeFlags;
        private byte[] nativeBytes;
        private byte[] nativePreConcat;
        private int[] nativeXyzBits;
        private double[] nativeRotDeg;
        private int[] nativeEndOffsets;

        void ensureNativeArrays() {
            if (this.nativeEids == null) {
                this.nativeEids = new long[NATIVE_PACKET_RUN_CAP];
                this.nativeTicks = new long[NATIVE_PACKET_RUN_CAP];
                this.nativeFlags = new int[NATIVE_PACKET_RUN_CAP];
                this.nativeBytes = new byte[NATIVE_PACKET_RUN_CAP];
                this.nativePreConcat = new byte[64 * 1024];
                this.nativeXyzBits = new int[NATIVE_PACKET_RUN_CAP * 3];
                this.nativeRotDeg = new double[NATIVE_PACKET_RUN_CAP * 3];
                this.nativeEndOffsets = new int[NATIVE_PACKET_RUN_CAP];
            }
        }
    }
}
