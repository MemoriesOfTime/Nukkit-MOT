package cn.nukkit.nbt;

import cn.nukkit.item.Item;
import cn.nukkit.item.ItemID;
import cn.nukkit.nbt.stream.FastByteArrayOutputStream;
import cn.nukkit.nbt.stream.NBTInputStream;
import cn.nukkit.nbt.stream.NBTOutputStream;
import cn.nukkit.nbt.stream.NBTTagNameInterner;
import cn.nukkit.nbt.stream.PGZIPOutputStream;
import cn.nukkit.nbt.tag.ByteArrayTag;
import cn.nukkit.nbt.tag.ByteTag;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.DoubleTag;
import cn.nukkit.nbt.tag.EndTag;
import cn.nukkit.nbt.tag.FloatTag;
import cn.nukkit.nbt.tag.IntArrayTag;
import cn.nukkit.nbt.tag.IntTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.LongArrayTag;
import cn.nukkit.nbt.tag.LongTag;
import cn.nukkit.nbt.tag.ShortTag;
import cn.nukkit.nbt.tag.StringTag;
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
        return read(data, endianness, false);
    }

    public static CompoundTag read(byte[] data, ByteOrder endianness, boolean network) throws IOException {
        Objects.requireNonNull(data, "data");
        CompoundTag nativeRoot = tryNativeReadSingle(data, 0, data.length, endianness, network, null);
        if (nativeRoot != null) {
            return nativeRoot;
        }
        return read(new ByteArrayInputStream(data), endianness, network);
    }

    public static void readAll(
            byte[] data,
            ByteOrder endianness,
            boolean network,
            java.util.function.Consumer<CompoundTag> consumer
    ) throws IOException {
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(consumer, "consumer");
        if (data.length == 0) {
            return;
        }
        if (tryNativeReadAll(data, endianness, network, consumer)) {
            return;
        }
        ByteArrayInputStream raw = new ByteArrayInputStream(data);
        try (NBTInputStream stream = new NBTInputStream(raw, endianness, network)) {
            while (raw.available() > 0) {
                Tag tag = Tag.readNamedTag(stream);
                if (!(tag instanceof CompoundTag compound)) {
                    throw new IOException("Root tag must be a named compound tag");
                }
                consumer.accept(compound);
            }
        }
    }

    public static CompoundTag readSlice(
            byte[] data,
            int offset,
            int length,
            ByteOrder endianness,
            boolean network,
            int[] consumedOut
    ) throws IOException {
        Objects.requireNonNull(data, "data");
        if (offset < 0 || length < 0 || offset > data.length - length) {
            throw new IndexOutOfBoundsException("offset=" + offset + " length=" + length + " data.length=" + data.length);
        }
        CompoundTag nativeSlice = tryNativeReadSingle(data, offset, length, endianness, network, consumedOut);
        if (nativeSlice != null) {
            return nativeSlice;
        }
        ByteArrayInputStream is = new ByteArrayInputStream(data, offset, length);
        int before = is.available();
        CompoundTag root = read(is, endianness, network);
        if (consumedOut != null && consumedOut.length > 0) {
            consumedOut[0] = before - is.available();
        }
        return root;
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

    private static final int INITIAL_NATIVE_TAPE_LONGS = 16 * 1024;
    private static final int MAX_RETAINED_NATIVE_TAPE_LONGS = 64 * 1024;
    private static final int MAX_NATIVE_TAPE_LONGS = 256 * 1024;
    private static final int MIN_NATIVE_TAPE_SINGLE_BYTES =
            Integer.getInteger("nukkit.native.nbt.minTapeBytes", 512);

    private static final int ID_VALUE_CACHE_SIZE = 512;
    private static final int ID_VALUE_CACHE_MASK = ID_VALUE_CACHE_SIZE - 1;
    private static final java.util.concurrent.atomic.AtomicReferenceArray<InternedIdValue> ID_VALUE_CACHE =
            new java.util.concurrent.atomic.AtomicReferenceArray<>(ID_VALUE_CACHE_SIZE);

    private record InternedIdValue(byte[] ascii, String value) {}

    private static String internIdentifierAsciiValue(byte[] buf, int off, int len) {
        int h = 0x811c9dc5;
        for (int i = 0; i < len; i++) {
            h ^= (buf[off + i] & 0xff);
            h *= 0x01000193;
        }
        int s1 = h & ID_VALUE_CACHE_MASK;
        InternedIdValue e1 = ID_VALUE_CACHE.get(s1);
        if (e1 != null && e1.ascii.length == len && java.util.Arrays.equals(e1.ascii, 0, len, buf, off, off + len)) {
            return e1.value;
        }
        int s2 = ((h >>> 9) ^ (h >>> 18)) & ID_VALUE_CACHE_MASK;
        InternedIdValue e2 = ID_VALUE_CACHE.get(s2);
        if (e2 != null && e2.ascii.length == len && java.util.Arrays.equals(e2.ascii, 0, len, buf, off, off + len)) {
            return e2.value;
        }
        String decoded = new String(buf, off, len, java.nio.charset.StandardCharsets.ISO_8859_1);
        if (e1 == null) {
            ID_VALUE_CACHE.compareAndSet(s1, null, new InternedIdValue(java.util.Arrays.copyOfRange(buf, off, off + len), decoded));
        } else if (e2 == null) {
            ID_VALUE_CACHE.compareAndSet(s2, null, new InternedIdValue(java.util.Arrays.copyOfRange(buf, off, off + len), decoded));
        }
        return decoded;
    }

    private static final java.lang.invoke.VarHandle NBT_INT_LE =
            java.lang.invoke.MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);
    private static final java.lang.invoke.VarHandle NBT_INT_BE =
            java.lang.invoke.MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.BIG_ENDIAN);
    private static final java.lang.invoke.VarHandle NBT_LONG_LE =
            java.lang.invoke.MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);
    private static final java.lang.invoke.VarHandle NBT_LONG_BE =
            java.lang.invoke.MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.BIG_ENDIAN);

    private static final class NativeTapeScratch {
        long[] tape = new long[INITIAL_NATIVE_TAPE_LONGS];
        final int[] meta2 = new int[2];
        final int[] cursor1 = new int[1];
        boolean inUse;

        void trimIfOversized() {
            if (this.tape.length > MAX_RETAINED_NATIVE_TAPE_LONGS) {
                this.tape = new long[INITIAL_NATIVE_TAPE_LONGS];
            }
        }
    }

    private static final ThreadLocal<NativeTapeScratch> NATIVE_TAPE_SCRATCH =
            ThreadLocal.withInitial(NativeTapeScratch::new);

    private static int selectNativeNbtFmt(ByteOrder endianness, boolean network) {
        if (network) {
            return endianness == ByteOrder.LITTLE_ENDIAN
                    ? cn.nukkit.utils.nativeaccel.NukkitNativeBackend.NBT_FMT_NETWORK
                    : cn.nukkit.utils.nativeaccel.NukkitNativeBackend.NBT_FMT_NETWORK_BE;
        }
        return endianness == ByteOrder.LITTLE_ENDIAN
                ? cn.nukkit.utils.nativeaccel.NukkitNativeBackend.NBT_FMT_LE
                : cn.nukkit.utils.nativeaccel.NukkitNativeBackend.NBT_FMT_BE;
    }

    private static int parseTapeWithRetry(
            cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend,
            NativeTapeScratch sc,
            byte[] data, int offset, int length,
            int fmt, boolean allowMultiRoot
    ) {
        int activeCap = Math.min(sc.tape.length,
                Math.max(256, Math.min(MAX_NATIVE_TAPE_LONGS, (int) Math.min((long) MAX_NATIVE_TAPE_LONGS, ((long) length << 1) + 16L))));
        int rc = backend.nbtParseTape(data, offset, length, fmt, allowMultiRoot, 512,
                sc.tape, activeCap, sc.meta2);
        while (rc == cn.nukkit.utils.nativeaccel.NukkitNativeBackend.ZLIB_ERR_INSUFFICIENT_SPACE) {
            if (activeCap < sc.tape.length) {
                activeCap = sc.tape.length;
            } else if (sc.tape.length < MAX_NATIVE_TAPE_LONGS) {
                int nextCap = Math.min(MAX_NATIVE_TAPE_LONGS, Math.max(sc.tape.length << 1, INITIAL_NATIVE_TAPE_LONGS));
                if (nextCap <= sc.tape.length) {
                    break;
                }
                sc.tape = new long[nextCap];
                activeCap = nextCap;
            } else {
                break;
            }
            rc = backend.nbtParseTape(data, offset, length, fmt, allowMultiRoot, 512,
                    sc.tape, activeCap, sc.meta2);
        }
        return rc;
    }

    private static CompoundTag tryNativeReadSingle(
            byte[] data, int offset, int length,
            ByteOrder endianness, boolean network,
            int[] consumedOut
    ) {
        if (length <= 0 || offset < 0 || offset > data.length - length
                || !cn.nukkit.utils.nativeaccel.NukkitNative.isNbtEnabled()
                || (length < MIN_NATIVE_TAPE_SINGLE_BYTES
                        && !cn.nukkit.utils.nativeaccel.NukkitNative.isNbtTestOverrideActive())) {
            return null;
        }
        cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend =
                cn.nukkit.utils.nativeaccel.NukkitNative.backend();
        if (backend == null) {
            return null;
        }
        NativeTapeScratch tl = NATIVE_TAPE_SCRATCH.get();
        boolean own = tl.inUse;
        NativeTapeScratch sc = own ? new NativeTapeScratch() : tl;
        if (!own) {
            sc.inUse = true;
        }
        try {
            int fmt = selectNativeNbtFmt(endianness, network);
            int rc = parseTapeWithRetry(backend, sc, data, offset, length, fmt, false);
            if (rc != 1) {
                return null;
            }
            sc.cursor1[0] = 0;
            Tag root = materializeTapeNode(data, fmt, sc.tape, sc.cursor1);
            if (!(root instanceof CompoundTag compound)) {
                return null;
            }
            if (consumedOut != null && consumedOut.length > 0) {
                consumedOut[0] = sc.meta2[1];
            }
            return compound;
        } finally {
            if (!own) {
                sc.trimIfOversized();
                sc.inUse = false;
            }
        }
    }

    private static boolean tryNativeReadAll(
            byte[] data, ByteOrder endianness, boolean network,
            java.util.function.Consumer<CompoundTag> consumer
    ) {
        if (!cn.nukkit.utils.nativeaccel.NukkitNative.isReadAllEnabled()) {
            return false;
        }
        cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend =
                cn.nukkit.utils.nativeaccel.NukkitNative.backend();
        if (backend == null) {
            return false;
        }
        NativeTapeScratch tl = NATIVE_TAPE_SCRATCH.get();
        boolean own = tl.inUse;
        NativeTapeScratch sc = own ? new NativeTapeScratch() : tl;
        if (!own) {
            sc.inUse = true;
        }
        try {
            int fmt = selectNativeNbtFmt(endianness, network);
            int rootCount = parseTapeWithRetry(backend, sc, data, 0, data.length, fmt, true);
            if (rootCount < 0) {
                return false;
            }
            sc.cursor1[0] = 0;
            for (int r = 0; r < rootCount; r++) {
                Tag t = materializeTapeNode(data, fmt, sc.tape, sc.cursor1);
                if (!(t instanceof CompoundTag ct)) {
                    return false;
                }
                consumer.accept(ct);
            }
            return true;
        } finally {
            if (!own) {
                sc.trimIfOversized();
                sc.inUse = false;
            }
        }
    }

    private static Tag materializeTapeNode(byte[] data, int fmt, long[] tape, int[] cursor1) {
        int idx = cursor1[0]++;
        int slot = idx << 1;
        long hdr = tape[slot];
        long payload = tape[slot + 1];
        int type = (int) (hdr & 0xFFL);
        int flags = (int) ((hdr >>> 8) & 0xFFL);
        int nameLen = (int) ((hdr >>> 16) & 0xFFFFL);
        int nameOff = (int) (hdr >>> 32);
        String name = nameLen == 0
                ? ""
                : NBTTagNameInterner.intern(
                        data, nameOff, nameLen,
                        (flags & cn.nukkit.utils.nativeaccel.NukkitNativeBackend.NBT_TAPE_FLAG_NAME_ASCII) != 0);

        return switch (type) {
            case Tag.TAG_Byte -> new ByteTag(name, (int) payload);
            case Tag.TAG_Short -> new ShortTag(name, (int) payload);
            case Tag.TAG_Int -> new IntTag(name, (int) payload);
            case Tag.TAG_Long -> new LongTag(name, payload);
            case Tag.TAG_Float -> new FloatTag(name, Float.intBitsToFloat((int) payload));
            case Tag.TAG_Double -> new DoubleTag(name, Double.longBitsToDouble(payload));
            case Tag.TAG_Byte_Array -> {
                int len = (int) (payload >>> 32);
                int off = (int) payload;
                byte[] bytes = len == 0 ? new byte[0] : java.util.Arrays.copyOfRange(data, off, off + len);
                yield new ByteArrayTag(name, bytes);
            }
            case Tag.TAG_String -> {
                int strLen = (int) (payload >>> 32);
                int strOff = (int) payload;
                String val;
                if (strLen == 0) {
                    val = "";
                } else if ((flags & cn.nukkit.utils.nativeaccel.NukkitNativeBackend.NBT_TAPE_FLAG_STR_ASCII) != 0) {
                    if (strLen <= 48 && (name == "Name" || name == "id" || name == "name"
                            || name == "identifier" || name == "ActorIdentifier")) {
                        val = internIdentifierAsciiValue(data, strOff, strLen);
                    } else {
                        val = new String(data, strOff, strLen, java.nio.charset.StandardCharsets.ISO_8859_1);
                    }
                } else {
                    val = new String(data, strOff, strLen, java.nio.charset.StandardCharsets.UTF_8);
                }
                yield new StringTag(name, val);
            }
            case Tag.TAG_List -> {
                int elemType = (int) ((payload >>> 32) & 0xFFL);
                int count = (int) payload;
                java.util.ArrayList<Tag> list = count == 0 ? new java.util.ArrayList<>(0) : new java.util.ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    list.add(materializeTapeNode(data, fmt, tape, cursor1));
                }
                ListTag<Tag> lt = new ListTag<>(name, list);
                lt.type = (byte) elemType;
                yield lt;
            }
            case Tag.TAG_Compound -> {
                int childCount = (int) Math.min(payload, 1 << 28);
                boolean mayHaveDup = (flags & cn.nukkit.utils.nativeaccel.NukkitNativeBackend.NBT_TAPE_FLAG_COMPOUND_DUP_KEYS) != 0;
                java.util.HashMap<String, Tag> map;
                if (mayHaveDup) {
                    map = new java.util.HashMap<>();
                } else if (childCount <= 0) {
                    map = new java.util.HashMap<>(2);
                } else if (childCount <= 2) {
                    map = new java.util.HashMap<>(4);
                } else if (childCount <= 5) {
                    map = new java.util.HashMap<>(8);
                } else if (childCount <= 11) {
                    map = new java.util.HashMap<>(16);
                } else {
                    map = new java.util.HashMap<>((int) Math.ceil(childCount / 0.75d) + 1);
                }
                while (true) {
                    int peekSlot = cursor1[0] << 1;
                    if (((int) (tape[peekSlot] & 0xFFL)) == Tag.TAG_End) {
                        cursor1[0]++;
                        break;
                    }
                    Tag child = materializeTapeNode(data, fmt, tape, cursor1);
                    map.put(child.getName(), child);
                }
                yield new CompoundTag(name, map);
            }
            case Tag.TAG_Int_Array -> {
                int len = (int) (payload >>> 32);
                int off = (int) payload;
                yield new IntArrayTag(name, decodeNativeIntArray(data, off, len, fmt));
            }
            case Tag.TAG_Long_Array -> {
                int len = (int) (payload >>> 32);
                int off = (int) payload;
                yield new LongArrayTag(name, decodeNativeLongArray(data, off, len, fmt));
            }
            default -> new EndTag();
        };
    }

    private static int[] decodeNativeIntArray(byte[] data, int off, int len, int fmt) {
        if (len == 0) {
            return new int[0];
        }
        int[] out = new int[len];
        if (fmt == cn.nukkit.utils.nativeaccel.NukkitNativeBackend.NBT_FMT_NETWORK
                || fmt == cn.nukkit.utils.nativeaccel.NukkitNativeBackend.NBT_FMT_NETWORK_BE) {
            int p = off;
            for (int i = 0; i < len; i++) {
                int raw = 0;
                int shift = 0;
                while (true) {
                    int b = data[p++] & 0xFF;
                    raw |= (b & 0x7F) << shift;
                    if ((b & 0x80) == 0) {
                        break;
                    }
                    shift += 7;
                }
                out[i] = (raw >>> 1) ^ -(raw & 1);
            }
            return out;
        }
        java.lang.invoke.VarHandle vh = fmt == cn.nukkit.utils.nativeaccel.NukkitNativeBackend.NBT_FMT_BE
                ? NBT_INT_BE : NBT_INT_LE;
        for (int i = 0; i < len; i++) {
            out[i] = (int) vh.get(data, off + (i << 2));
        }
        return out;
    }

    private static long[] decodeNativeLongArray(byte[] data, int off, int len, int fmt) {
        if (len == 0) {
            return new long[0];
        }
        long[] out = new long[len];
        if (fmt == cn.nukkit.utils.nativeaccel.NukkitNativeBackend.NBT_FMT_NETWORK
                || fmt == cn.nukkit.utils.nativeaccel.NukkitNativeBackend.NBT_FMT_NETWORK_BE) {
            int p = off;
            for (int i = 0; i < len; i++) {
                long raw = 0L;
                int shift = 0;
                while (true) {
                    int b = data[p++] & 0xFF;
                    raw |= (long) (b & 0x7F) << shift;
                    if ((b & 0x80) == 0) {
                        break;
                    }
                    shift += 7;
                }
                out[i] = (raw >>> 1) ^ -(raw & 1L);
            }
            return out;
        }
        java.lang.invoke.VarHandle vh = fmt == cn.nukkit.utils.nativeaccel.NukkitNativeBackend.NBT_FMT_BE
                ? NBT_LONG_BE : NBT_LONG_LE;
        for (int i = 0; i < len; i++) {
            out[i] = (long) vh.get(data, off + (i << 3));
        }
        return out;
    }

    private static int toNativeNbtFormat(ByteOrder order, boolean network) {
        return selectNativeNbtFmt(order, network);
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
