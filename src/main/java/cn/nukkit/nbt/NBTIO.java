package cn.nukkit.nbt;

import cn.nukkit.item.Item;
import cn.nukkit.item.ItemID;
import cn.nukkit.nbt.stream.FastByteArrayOutputStream;
import cn.nukkit.nbt.stream.NBTInputStream;
import cn.nukkit.nbt.stream.NBTOutputStream;
import cn.nukkit.nbt.stream.PGZIPOutputStream;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.Tag;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.utils.ThreadCache;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.Objects;
import java.util.zip.*;

/**
 * A Named Binary Tag library for Nukkit Project
 */
public class NBTIO {

    private static final int MAX_RETAINED_OUT_BYTES = 1024 * 1024;
    private static final int GZIP_DIRECT_CHUNK_SIZE = 64 * 1024;
    private static final int NATIVE_GZIP_MAX_INPUT = 512 * 1024;
    private static final int GZIP_STREAM_COPY_SIZE = 8192;
    private static final byte[] GZIP_HEADER = new byte[]{
            0x1f, (byte) 0x8b, Deflater.DEFLATED, 0,
            0, 0, 0, 0,
            0, 3
    };

    private static final ThreadLocal<DirectGzipCompressor> GZIP_COMPRESSOR = ThreadLocal.withInitial(DirectGzipCompressor::new);

    private static void writePGZIPCompressed(byte[] raw, int length, OutputStream out) throws IOException {
        PGZIPOutputStream pgzip = new PGZIPOutputStream(new CloseShieldOutputStream(out));
        pgzip.write(raw, 0, length);
        pgzip.close();
    }

    /**
     * 只转发写入、不关闭目标流：PGZIPOutputStream.close() 会连带关闭目标流，而目标流归调用方所有
     * <p>
     * Forwards writes without closing the target: PGZIPOutputStream.close() closes it too,
     * but the target belongs to the caller
     */
    private static final class CloseShieldOutputStream extends FilterOutputStream {

        CloseShieldOutputStream(OutputStream out) {
            super(out);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            // 父类默认逐字节转发，这里保持整段写入
            // The superclass default forwards byte by byte; keep the bulk write
            out.write(b, off, len);
        }

        @Override
        public void close() throws IOException {
            out.flush();
        }
    }

    /**
     * 不超过 GZIP_DIRECT_CHUNK_SIZE 的输入在线程内压缩，更大的负载交给 PGZIP 分块并行（超过一块后线程内压缩会慢数倍）
     * <p>
     * Input up to GZIP_DIRECT_CHUNK_SIZE is compressed in-thread; larger payloads go to PGZIP blocks,
     * which compress in parallel (past one block the in-thread compressor is several times slower)
     */
    private static final class DirectGzipCompressor {
        final Deflater deflater = new Deflater(Deflater.BEST_SPEED, true);
        final CRC32 crc = new CRC32();
        final ByteBuffer inBuf = ByteBuffer.allocateDirect(GZIP_DIRECT_CHUNK_SIZE);
        final ByteBuffer outBuf = ByteBuffer.allocateDirect(GZIP_DIRECT_CHUNK_SIZE);
        final byte[] streamCopy = new byte[GZIP_STREAM_COPY_SIZE];
        final byte[] trailer = new byte[8];
        FastByteArrayOutputStream rawBuf = new FastByteArrayOutputStream(1024);
        boolean inUse;

        void releaseRawBuffer() {
            if (rawBuf.array.length > MAX_RETAINED_OUT_BYTES) {
                rawBuf = new FastByteArrayOutputStream(1024);
            } else {
                rawBuf.reset();
            }
        }

        byte[] tryCompressNative(byte[] raw, int length, int level, int fmt) {
            if (length < 0 || length > NATIVE_GZIP_MAX_INPUT
                    || !cn.nukkit.utils.nativeaccel.NukkitNative.isZlibEnabled()) {
                return null;
            }
            cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend =
                    cn.nukkit.utils.nativeaccel.NukkitNative.backend();
            if (backend == null) {
                return null;
            }
            int bound = backend.zlibCompressBound(length, fmt);
            if (bound <= 0 || bound > MAX_RETAINED_OUT_BYTES) {
                return null;
            }
            FastByteArrayOutputStream dst = ThreadCache.fbaos.get();
            dst.reset();
            if (dst.array.length < bound) {
                dst.array = new byte[bound];
            }
            int written = backend.zlibCompress(raw, 0, length, dst.array, 0, dst.array.length, level, fmt);
            if (written <= 0) {
                return null;
            }
            return java.util.Arrays.copyOf(dst.array, written);
        }

        byte[] compressToBytes(byte[] raw, int length) throws IOException {
            if (length > GZIP_DIRECT_CHUNK_SIZE) {
                byte[] nativeGz = tryCompressNative(
                        raw, length, Deflater.BEST_SPEED, cn.nukkit.utils.nativeaccel.NukkitNativeBackend.ZLIB_FMT_GZIP);
                if (nativeGz != null) {
                    return nativeGz;
                }
            }
            FastByteArrayOutputStream dst = ThreadCache.fbaos.get().reset();
            compressToStream(raw, length, dst);
            return dst.toByteArray();
        }

        void compressToStream(byte[] raw, int length, OutputStream out) throws IOException {
            if (length > GZIP_DIRECT_CHUNK_SIZE) {
                byte[] nativeGz = tryCompressNative(
                        raw, length, Deflater.BEST_SPEED, cn.nukkit.utils.nativeaccel.NukkitNativeBackend.ZLIB_FMT_GZIP);
                if (nativeGz != null) {
                    out.write(nativeGz, 0, nativeGz.length);
                    out.flush();
                    return;
                }
                writePGZIPCompressed(raw, length, out);
                return;
            }
            try {
                out.write(GZIP_HEADER);
                crc.reset();
                crc.update(raw, 0, length);
                deflater.reset();
                inBuf.clear();
                inBuf.put(raw, 0, length);
                inBuf.flip();
                deflater.setInput(inBuf);
                while (!deflater.needsInput()) {
                    writeDeflated(out);
                }
                deflater.finish();
                while (!deflater.finished()) {
                    writeDeflated(out);
                }
                writeTrailer(trailer, (int) crc.getValue(), length);
                out.write(trailer);
                out.flush();
            } finally {
                deflater.reset();
            }
        }

        private void writeDeflated(OutputStream out) throws IOException {
            outBuf.clear();
            int written = deflater.deflate(outBuf);
            if (written > 0) {
                writeDirectToStream(outBuf, written, streamCopy, out);
            }
        }

        private static void writeDirectToStream(ByteBuffer src, int len, byte[] copyBuf, OutputStream out) throws IOException {
            int offset = 0;
            while (offset < len) {
                int chunk = Math.min(len - offset, copyBuf.length);
                src.get(offset, copyBuf, 0, chunk);
                out.write(copyBuf, 0, chunk);
                offset += chunk;
            }
        }

        private static void writeTrailer(byte[] trailer, int crcValue, int uncompressedLength) {
            trailer[0] = (byte) crcValue;
            trailer[1] = (byte) (crcValue >>> 8);
            trailer[2] = (byte) (crcValue >>> 16);
            trailer[3] = (byte) (crcValue >>> 24);
            trailer[4] = (byte) uncompressedLength;
            trailer[5] = (byte) (uncompressedLength >>> 8);
            trailer[6] = (byte) (uncompressedLength >>> 16);
            trailer[7] = (byte) (uncompressedLength >>> 24);
        }
    }

    public static CompoundTag putItemHelper(Item item) {
        return putItemHelper(item, null);
    }

    public static CompoundTag putItemHelper(Item item, Integer slot) {
        return putItemHelper(item, slot, ProtocolInfo.CURRENT_PROTOCOL);
    }

    public static CompoundTag putItemHelper(Item item, Integer slot, int protocol) {
        CompoundTag tag = new CompoundTag((String) null)
                .putByte("Count", item.getCount())
                .putShort("Damage", item.getDamage());

        int id = item.getId();
        if (id == ItemID.STRING_IDENTIFIED_ITEM) {
            tag.putString("Name", item.getNamespaceId(protocol));
        } else {
            tag.putShort("id", item.getId() & 0xFFFF);
        }

        if (slot != null) {
            tag.putByte("Slot", slot);
        }

        if (item.hasCompoundTag()) {
            tag.putCompound("tag", item.getNamedTag());
        }

        return tag;
    }

    public static Item getItemHelper(CompoundTag tag) {
        if ((!tag.contains("id") && !tag.contains("Name"))
                || !tag.contains("Count")) {
            return Item.get(0);
        }

        int damage = !tag.contains("Damage") ? 0 : tag.getShort("Damage");
        int count = tag.getByte("Count");
        Item item;

        if (tag.containsShort("id")) {
            int id = (short) tag.getShort("id");
            try {
                item = Item.get((short) tag.getShort("id"), damage, count);
            } catch (Exception e) {
                item = Item.fromString(tag.getString("id"));
                item.setDamage(damage);
                item.setCount(count);
            }
        } else {
            item = Item.fromString(tag.getString("Name"));
            if (item.getDamage() == 0) {
                item.setDamage(damage);
            }
            item.setCount(count);
        }

        if (item.count > item.getMaxStackSize()) {
            item.count = item.getMaxStackSize();
            tag.putByte("Count", item.getMaxStackSize());
        }

        Tag tagTag = tag.get("tag");
        if (tagTag instanceof CompoundTag) {
            item.setNamedTag((CompoundTag) tagTag);
        }

        return item;
    }

    public static CompoundTag read(File file) throws IOException {
        return read(file, ByteOrder.BIG_ENDIAN);
    }

    public static CompoundTag read(File file, ByteOrder endianness) throws IOException {
        if (!file.exists()) return null;
        return read(new FileInputStream(file), endianness);
    }

    public static CompoundTag read(InputStream inputStream) throws IOException {
        return read(inputStream, ByteOrder.BIG_ENDIAN);
    }

    public static CompoundTag read(InputStream inputStream, ByteOrder endianness) throws IOException {
        return read(inputStream, endianness, false);
    }

    public static CompoundTag read(InputStream inputStream, ByteOrder endianness, boolean network) throws IOException {
        try (NBTInputStream stream = new NBTInputStream(inputStream, endianness, network)) {
            Tag tag = Tag.readNamedTag(stream);
            if (tag instanceof CompoundTag) {
                return (CompoundTag) tag;
            }
            throw new IOException("Root tag must be a named compound tag");
        }
    }

    /**
     * Reads a compound tag with safe allocation enabled on the underlying stream.
     * Use this for untrusted (network) NBT payloads so that oversized length/size
     * values use growing backed lists instead of pre-allocating a single large array.
     *
     * @see NBTInputStream#readSafely()
     */
    public static CompoundTag readSafely(InputStream inputStream, ByteOrder endianness, boolean network) throws IOException {
        try (NBTInputStream stream = new NBTInputStream(inputStream, endianness, network).readSafely()) {
            Tag tag = Tag.readNamedTag(stream);
            if (tag instanceof CompoundTag) {
                return (CompoundTag) tag;
            }
            throw new IOException("Root tag must be a named compound tag");
        }
    }

    public static CompoundTag readSafely(InputStream inputStream, ByteOrder endianness) throws IOException {
        return readSafely(inputStream, endianness, false);
    }

    /**
     * Reads a headerless tag value (no leading type id / name), the counterpart of
     * {@link #writeValue(Tag, ByteOrder, boolean)}. Used by {@code LevelEventGenericPacket}.
     * Adapted from PowerNukkitX.
     */
    public static CompoundTag readValue(InputStream inputStream, ByteOrder endianness, boolean network) throws IOException {
        try (NBTInputStream stream = new NBTInputStream(inputStream, endianness, network)) {
            return stream.readValue(Tag.TAG_Compound);
        }
    }

    public static Tag readNetwork(InputStream inputStream) throws IOException {
        try (NBTInputStream stream = new NBTInputStream(inputStream, ByteOrder.LITTLE_ENDIAN, true)) {
            return Tag.readNamedTag(stream);
        }
    }

    public static Tag readTag(InputStream inputStream, ByteOrder endianness, boolean network) throws IOException {
        try (NBTInputStream stream = new NBTInputStream(inputStream, endianness, network)) {
            return Tag.readNamedTag(stream);
        }
    }

    public static CompoundTag read(byte[] data) throws IOException {
        return read(data, ByteOrder.BIG_ENDIAN);
    }

    public static CompoundTag read(byte[] data, ByteOrder endianness) throws IOException {
        return read(new ByteArrayInputStream(data), endianness);
    }

    public static CompoundTag read(byte[] data, ByteOrder endianness, boolean network) throws IOException {
        return read(new ByteArrayInputStream(data), endianness, network);
    }

    public static CompoundTag readCompressed(InputStream inputStream) throws IOException {
        return readCompressed(inputStream, ByteOrder.BIG_ENDIAN);
    }

    public static CompoundTag readCompressed(InputStream inputStream, ByteOrder endianness) throws IOException {
        return read(gzipInput(inputStream), endianness);
    }

    /**
     * GZIPInputStream pulls compressed input through a 512-byte buffer by default, i.e. one
     * read call on a file per 512 bytes of a player profile. 8 KiB on both layers keeps a
     * profile read to a handful of calls; payloads themselves are copied in bulk by NBTInputStream.
     */
    private static InputStream gzipInput(InputStream compressed) throws IOException {
        return new BufferedInputStream(new GZIPInputStream(compressed, 8192), 8192);
    }

    private static byte[] tryNativeDecompressGzipBytes(byte[] data, int offset, int length) {
        if (data == null || offset < 0 || length < 18 || offset > data.length - length
                || length > NATIVE_GZIP_MAX_INPUT
                || !cn.nukkit.utils.nativeaccel.NukkitNative.isZlibEnabled()) {
            return null;
        }
        cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend =
                cn.nukkit.utils.nativeaccel.NukkitNative.backend();
        if (backend == null) {
            return null;
        }
        int expected = backend.gzipUncompressedLen(data, offset, length);
        if (expected < 0 || expected > 4 * 1024 * 1024) {
            return null;
        }
        byte[] out = new byte[expected];
        int decoded = backend.zlibDecompress(
                data, offset, length, out, 0, expected,
                cn.nukkit.utils.nativeaccel.NukkitNativeBackend.ZLIB_FMT_GZIP);
        return decoded == expected ? out : null;
    }

    public static byte[] compressGzip(byte[] raw) throws IOException {
        Objects.requireNonNull(raw, "raw");
        DirectGzipCompressor compressor = GZIP_COMPRESSOR.get();
        if (!compressor.inUse) {
            compressor.inUse = true;
            try {
                return compressor.compressToBytes(raw, raw.length);
            } finally {
                compressor.inUse = false;
            }
        }
        ByteArrayOutputStream fallback = new ByteArrayOutputStream(Math.max(64, raw.length >> 1));
        try (GZIPOutputStream gz = new GZIPOutputStream(fallback)) {
            gz.write(raw);
        }
        return fallback.toByteArray();
    }

    public static byte[] decompressGzip(byte[] data) throws IOException {
        Objects.requireNonNull(data, "data");
        byte[] nativeOut = tryNativeDecompressGzipBytes(data, 0, data.length);
        if (nativeOut != null) {
            return nativeOut;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, data.length << 1));
        byte[] buf = new byte[8192];
        try (InputStream in = gzipInput(new ByteArrayInputStream(data))) {
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        }
        return out.toByteArray();
    }

    public static CompoundTag readCompressed(byte[] data) throws IOException {
        return readCompressed(data, ByteOrder.BIG_ENDIAN);
    }

    public static CompoundTag readCompressed(byte[] data, ByteOrder endianness) throws IOException {
        byte[] raw = data != null ? tryNativeDecompressGzipBytes(data, 0, data.length) : null;
        if (raw != null) {
            return read(raw, endianness, true);
        }
        return read(new BufferedInputStream(new GZIPInputStream(new ByteArrayInputStream(data))), endianness, true);
    }

    public static CompoundTag readNetworkCompressed(InputStream inputStream) throws IOException {
        return readNetworkCompressed(inputStream, ByteOrder.BIG_ENDIAN);
    }

    public static CompoundTag readNetworkCompressed(InputStream inputStream, ByteOrder endianness) throws IOException {
        return read(gzipInput(inputStream), endianness);
    }

    public static CompoundTag readNetworkCompressed(byte[] data) throws IOException {
        return readNetworkCompressed(data, ByteOrder.BIG_ENDIAN);
    }

    public static CompoundTag readNetworkCompressed(byte[] data, ByteOrder endianness) throws IOException {
        byte[] raw = data != null ? tryNativeDecompressGzipBytes(data, 0, data.length) : null;
        if (raw != null) {
            return read(raw, endianness, true);
        }
        return read(new BufferedInputStream(new GZIPInputStream(new ByteArrayInputStream(data))), endianness, true);
    }

    public static byte[] write(CompoundTag tag) throws IOException {
        return write(tag, ByteOrder.BIG_ENDIAN);
    }

    public static byte[] write(CompoundTag tag, ByteOrder endianness) throws IOException {
        return write(tag, endianness, false);
    }

    public static byte[] write(CompoundTag tag, ByteOrder endianness, boolean network) throws IOException {
        return write((Tag) tag, endianness, network);
    }

    public static byte[] write(Tag tag, ByteOrder endianness, boolean network) throws IOException {
        FastByteArrayOutputStream baos = ThreadCache.fbaos.get().reset();
        try (NBTOutputStream stream = new NBTOutputStream(baos, endianness, network)) {
            Tag.writeNamedTag(tag, stream);
            return baos.toByteArray();
        }
    }

    public static byte[] write(Collection<CompoundTag> tags) throws IOException {
        return write(tags, ByteOrder.BIG_ENDIAN);
    }

    public static byte[] write(Collection<CompoundTag> tags, ByteOrder endianness) throws IOException {
        return write(tags, endianness, false);
    }

    public static byte[] write(Collection<CompoundTag> tags, ByteOrder endianness, boolean network) throws IOException {
        FastByteArrayOutputStream baos = ThreadCache.fbaos.get().reset();
        try (NBTOutputStream stream = new NBTOutputStream(baos, endianness, network)) {
            for (CompoundTag tag : tags) {
                Tag.writeNamedTag(tag, stream);
            }
            return baos.toByteArray();
        }
    }

    public static void write(CompoundTag tag, File file) throws IOException {
        write(tag, file, ByteOrder.BIG_ENDIAN);
    }

    public static void write(CompoundTag tag, File file, ByteOrder endianness) throws IOException {
        write(tag, new FileOutputStream(file), endianness);
    }

    public static void write(CompoundTag tag, OutputStream outputStream) throws IOException {
        write(tag, outputStream, ByteOrder.BIG_ENDIAN);
    }

    public static void write(CompoundTag tag, OutputStream outputStream, ByteOrder endianness) throws IOException {
        write(tag, outputStream, endianness, false);
    }

    public static void write(CompoundTag tag, OutputStream outputStream, ByteOrder endianness, boolean network) throws IOException {
        try (NBTOutputStream stream = new NBTOutputStream(outputStream, endianness, network)) {
            Tag.writeNamedTag(tag, stream);
        }
    }

    public static byte[] writeNetwork(Tag tag) throws IOException {
        FastByteArrayOutputStream baos = ThreadCache.fbaos.get().reset();
        try (NBTOutputStream stream = new NBTOutputStream(baos, ByteOrder.LITTLE_ENDIAN, true)) {
            Tag.writeNamedTag(tag, stream);
        }
        return baos.toByteArray();
    }

    /**
     * Writes a headerless tag value (no leading type id / name), used by
     * {@code LevelEventGenericPacket}. Unlike {@link #write(CompoundTag, ByteOrder, boolean)} /
     * {@link #writeNetwork(Tag)}, this omits the root named-tag header the Bedrock client does not
     * expect for that packet. Adapted from PowerNukkitX ({@code NBTIO.writeValue}).
     */
    public static byte[] writeValue(Tag tag, ByteOrder endianness, boolean network) throws IOException {
        FastByteArrayOutputStream baos = ThreadCache.fbaos.get().reset();
        try (NBTOutputStream stream = new NBTOutputStream(baos, endianness, network)) {
            stream.writeValue(tag);
            return baos.toByteArray();
        }
    }

    public static byte[] writeGZIPCompressed(CompoundTag tag) throws IOException {
        return writeGZIPCompressed(tag, ByteOrder.BIG_ENDIAN);
    }

    public static byte[] writeGZIPCompressed(CompoundTag tag, ByteOrder endianness) throws IOException {
        return writeGZIPCompressedBytes(tag, endianness, false);
    }

    public static void writeGZIPCompressed(CompoundTag tag, OutputStream outputStream) throws IOException {
        writeGZIPCompressed(tag, outputStream, ByteOrder.BIG_ENDIAN);
    }

    public static void writeGZIPCompressed(CompoundTag tag, OutputStream outputStream, ByteOrder endianness) throws IOException {
        writeGZIPCompressedStream(tag, outputStream, endianness, false);
    }

    public static byte[] writeNetworkGZIPCompressed(CompoundTag tag) throws IOException {
        return writeNetworkGZIPCompressed(tag, ByteOrder.BIG_ENDIAN);
    }

    public static byte[] writeNetworkGZIPCompressed(CompoundTag tag, ByteOrder endianness) throws IOException {
        return writeGZIPCompressedBytes(tag, endianness, true);
    }

    public static void writeNetworkGZIPCompressed(CompoundTag tag, OutputStream outputStream) throws IOException {
        writeNetworkGZIPCompressed(tag, outputStream, ByteOrder.BIG_ENDIAN);
    }

    public static void writeNetworkGZIPCompressed(CompoundTag tag, OutputStream outputStream, ByteOrder endianness) throws IOException {
        writeGZIPCompressedStream(tag, outputStream, endianness, true);
    }

    private static byte[] writeGZIPCompressedBytes(CompoundTag tag, ByteOrder endianness, boolean network) throws IOException {
        DirectGzipCompressor compressor = GZIP_COMPRESSOR.get();
        if (compressor.inUse) {
            ByteArrayOutputStream fallback = new ByteArrayOutputStream(256);
            write(tag, new GZIPOutputStream(fallback), endianness, network);
            return fallback.toByteArray();
        }
        compressor.inUse = true;
        try {
            compressor.rawBuf.reset();
            try (NBTOutputStream nbt = new NBTOutputStream(compressor.rawBuf, endianness, network)) {
                Tag.writeNamedTag(tag, nbt);
            }
            return compressor.compressToBytes(compressor.rawBuf.array, (int) compressor.rawBuf.position());
        } finally {
            compressor.inUse = false;
            compressor.releaseRawBuffer();
        }
    }

    private static void writeGZIPCompressedStream(
            CompoundTag tag,
            OutputStream outputStream,
            ByteOrder endianness,
            boolean network
    ) throws IOException {
        Objects.requireNonNull(outputStream, "outputStream");
        DirectGzipCompressor compressor = GZIP_COMPRESSOR.get();
        if (compressor.inUse) {
            write(tag, new GZIPOutputStream(outputStream), endianness, network);
            return;
        }
        compressor.inUse = true;
        try (OutputStream out = outputStream) {
            compressor.rawBuf.reset();
            try (NBTOutputStream nbt = new NBTOutputStream(compressor.rawBuf, endianness, network)) {
                Tag.writeNamedTag(tag, nbt);
            }
            compressor.compressToStream(compressor.rawBuf.array, (int) compressor.rawBuf.position(), out);
        } finally {
            compressor.inUse = false;
            compressor.releaseRawBuffer();
        }
    }

    public static void writeZLIBCompressed(CompoundTag tag, OutputStream outputStream) throws IOException {
        writeZLIBCompressed(tag, outputStream, ByteOrder.BIG_ENDIAN);
    }

    public static void writeZLIBCompressed(CompoundTag tag, OutputStream outputStream, ByteOrder endianness) throws IOException {
        writeZLIBCompressed(tag, outputStream, Deflater.DEFAULT_COMPRESSION, endianness);
    }

    public static void writeZLIBCompressed(CompoundTag tag, OutputStream outputStream, int level) throws IOException {
        writeZLIBCompressed(tag, outputStream, level, ByteOrder.BIG_ENDIAN);
    }

    public static void writeZLIBCompressed(CompoundTag tag, OutputStream outputStream, int level, ByteOrder endianness) throws IOException {
        if (level != Deflater.NO_COMPRESSION && cn.nukkit.utils.nativeaccel.NukkitNative.isZlibEnabled()) {
            DirectGzipCompressor compressor = GZIP_COMPRESSOR.get();
            if (!compressor.inUse) {
                compressor.inUse = true;
                byte[] nativeZlib;
                try {
                    compressor.rawBuf.reset();
                    try (NBTOutputStream nbt = new NBTOutputStream(compressor.rawBuf, endianness, false)) {
                        Tag.writeNamedTag(tag, nbt);
                    }
                    int rawLen = (int) compressor.rawBuf.position();
                    nativeZlib = compressor.tryCompressNative(
                            compressor.rawBuf.array, rawLen, level,
                            cn.nukkit.utils.nativeaccel.NukkitNativeBackend.ZLIB_FMT_ZLIB);
                } finally {
                    compressor.inUse = false;
                    compressor.releaseRawBuffer();
                }
                if (nativeZlib != null) {
                    try (OutputStream out = outputStream) {
                        out.write(nativeZlib, 0, nativeZlib.length);
                        out.flush();
                    }
                    return;
                }
            }
        }
        Deflater deflater = new Deflater(level);
        try {
            write(tag, new DeflaterOutputStream(outputStream, deflater), endianness);
        } finally {
            deflater.end();
        }
    }

    public static void safeWrite(CompoundTag tag, File file) throws IOException {
        File tmpFile = new File(file.getAbsolutePath() + "_tmp");
        if (tmpFile.exists()) {
            tmpFile.delete();
        }
        write(tag, tmpFile);
        Files.move(tmpFile.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    // ---------- ABI v11: Zero-Allocation Binary NBT Transcoder ----------

    private static final class NativeTranscodeScratch {
        byte[] buf = new byte[4096];
        final int[] consumed1 = new int[1];
        boolean inUse;
    }

    private static final ThreadLocal<NativeTranscodeScratch> TRANSCODE_SCRATCH =
            ThreadLocal.withInitial(NativeTranscodeScratch::new);

    private static int toNativeNbtFormat(ByteOrder order, boolean network) {
        if (network) {
            return cn.nukkit.utils.nativeaccel.NukkitNativeBackend.NBT_FMT_NETWORK;
        }
        return order == ByteOrder.LITTLE_ENDIAN
                ? cn.nukkit.utils.nativeaccel.NukkitNativeBackend.NBT_FMT_LE
                : cn.nukkit.utils.nativeaccel.NukkitNativeBackend.NBT_FMT_BE;
    }

    public static byte[] transcodeLeToNetwork(byte[] leBytes, boolean allowMultiRoot) throws IOException {
        java.util.Objects.requireNonNull(leBytes, "leBytes");
        return transcode(leBytes, 0, leBytes.length,
                ByteOrder.LITTLE_ENDIAN, false, ByteOrder.LITTLE_ENDIAN, true, allowMultiRoot);
    }

    public static byte[] transcodeNetworkToLe(byte[] networkBytes, boolean allowMultiRoot) throws IOException {
        java.util.Objects.requireNonNull(networkBytes, "networkBytes");
        return transcode(networkBytes, 0, networkBytes.length,
                ByteOrder.LITTLE_ENDIAN, true, ByteOrder.LITTLE_ENDIAN, false, allowMultiRoot);
    }

    public static byte[] transcode(byte[] data, ByteOrder srcOrder, boolean srcNetwork,
                                   ByteOrder dstOrder, boolean dstNetwork, boolean allowMultiRoot) throws IOException {
        java.util.Objects.requireNonNull(data, "data");
        return transcode(data, 0, data.length, srcOrder, srcNetwork, dstOrder, dstNetwork, allowMultiRoot);
    }

    public static byte[] transcode(byte[] data, int offset, int length,
                                   ByteOrder srcOrder, boolean srcNetwork,
                                   ByteOrder dstOrder, boolean dstNetwork,
                                   boolean allowMultiRoot) throws IOException {
        java.util.Objects.requireNonNull(data, "data");
        java.util.Objects.requireNonNull(srcOrder, "srcOrder");
        java.util.Objects.requireNonNull(dstOrder, "dstOrder");
        if (offset < 0 || length < 0 || offset > data.length - length) {
            throw new IndexOutOfBoundsException("offset=" + offset + " length=" + length + " data.length=" + data.length);
        }
        if (length == 0 && allowMultiRoot) {
            return new byte[0];
        }
        if (cn.nukkit.utils.nativeaccel.NukkitNative.isNbtEnabled()) {
            cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend =
                    cn.nukkit.utils.nativeaccel.NukkitNative.backend();
            if (backend != null) {
                int srcFmt = toNativeNbtFormat(srcOrder, srcNetwork);
                int dstFmt = toNativeNbtFormat(dstOrder, dstNetwork);
                NativeTranscodeScratch sc = TRANSCODE_SCRATCH.get();
                if (!sc.inUse) {
                    sc.inUse = true;
                    try {
                        long est = Math.max(256L, (long) length + (length >> 1) + 64L);
                        if (est <= MAX_RETAINED_OUT_BYTES) {
                            if (sc.buf.length < (int) est) {
                                sc.buf = new byte[(int) est];
                            }
                            int rc = backend.nbtTranscode(
                                    data, offset, length, srcFmt,
                                    sc.buf, 0, sc.buf.length, dstFmt,
                                    allowMultiRoot, 512, sc.consumed1);
                            if (rc >= 0) {
                                return java.util.Arrays.copyOf(sc.buf, rc);
                            }
                            if (rc != -2) {
                                throw new IOException("Malformed binary NBT payload (code " + rc + ")");
                            }
                        }
                        int exact = backend.nbtTranscode(
                                data, offset, length, srcFmt,
                                null, 0, 0, dstFmt,
                                allowMultiRoot, 512, sc.consumed1);
                        if (exact < 0) {
                            throw new IOException("Malformed binary NBT payload (code " + exact + ")");
                        }
                        byte[] out = new byte[exact];
                        int written = backend.nbtTranscode(
                                data, offset, length, srcFmt,
                                out, 0, exact, dstFmt,
                                allowMultiRoot, 512, sc.consumed1);
                        if (written != exact) {
                            throw new IOException("Binary NBT transcode size mismatch: " + written + " vs " + exact);
                        }
                        return out;
                    } finally {
                        if (sc.buf.length > MAX_RETAINED_OUT_BYTES) {
                            sc.buf = new byte[4096];
                        }
                        sc.inUse = false;
                    }
                }
            }
        }
        return transcodeJavaFallback(data, offset, length, srcOrder, srcNetwork, dstOrder, dstNetwork, allowMultiRoot);
    }

    private static byte[] transcodeJavaFallback(byte[] data, int offset, int length,
                                                ByteOrder srcOrder, boolean srcNetwork,
                                                ByteOrder dstOrder, boolean dstNetwork,
                                                boolean allowMultiRoot) throws IOException {
        if (length == 0) {
            if (allowMultiRoot) {
                return new byte[0];
            }
            throw new EOFException("Empty NBT payload");
        }
        java.io.ByteArrayInputStream raw = new java.io.ByteArrayInputStream(data, offset, length);
        try (NBTInputStream in = new NBTInputStream(raw, srcOrder, srcNetwork)) {
            if (!allowMultiRoot) {
                Tag tag = Tag.readNamedTag(in);
                return write(tag, dstOrder, dstNetwork);
            }
            java.util.List<CompoundTag> tags = new java.util.ArrayList<>();
            while (raw.available() > 0) {
                Tag tag = Tag.readNamedTag(in);
                if (!(tag instanceof CompoundTag compound)) {
                    throw new IOException("Root tag must be a named compound tag");
                }
                tags.add(compound);
            }
            return write(tags, dstOrder, dstNetwork);
        }
    }
}
