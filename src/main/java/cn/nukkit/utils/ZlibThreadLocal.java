package cn.nukkit.utils;

import cn.nukkit.Server;
import cn.nukkit.nbt.stream.FastByteArrayOutputStream;
import cn.nukkit.utils.nativeaccel.NukkitNative;
import cn.nukkit.utils.nativeaccel.NukkitNativeBackend;

import java.io.IOException;
import java.util.Arrays;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

public final class ZlibThreadLocal implements ZlibProvider {

    private static final int NATIVE_CRITICAL_MAX_INPUT = 256 * 1024;
    private static final int NATIVE_MAX_DECOMPRESSED = 1024 * 1024;
    static final int MAX_RAW_STORED_BLOCK_LENGTH = 32763;

    private static final ThreadLocal<Inflater> INFLATER = ThreadLocal.withInitial(Inflater::new);
    private static final ThreadLocal<Deflater> DEFLATER = ThreadLocal.withInitial(Deflater::new);
    private static final ThreadLocal<Inflater> INFLATER_RAW = ThreadLocal.withInitial(() -> new Inflater(true));
    private static final ThreadLocal<Deflater> DEFLATER_RAW = ThreadLocal.withInitial(() -> new Deflater(7, true));
    private static final ThreadLocal<byte[]> BUFFER = ThreadLocal.withInitial(() -> new byte[8192]);
    private static final ThreadLocal<byte[]> NATIVE_IN_SCRATCH = ThreadLocal.withInitial(() -> new byte[64 * 1024]);

    private static byte[] tryNativeDeflate(byte[] data, int length, int level, int format) {
        if (!NukkitNative.isZlibEnabled() || length < 0 || length > data.length || length > NATIVE_CRITICAL_MAX_INPUT) {
            return null;
        }
        if (level == Deflater.NO_COMPRESSION
                && (format != NukkitNativeBackend.ZLIB_FMT_RAW || length <= 0 || length > MAX_RAW_STORED_BLOCK_LENGTH)) {
            return null;
        }
        NukkitNativeBackend backend = NukkitNative.backend();
        if (backend == null) {
            return null;
        }
        int bound = backend.zlibCompressBound(length, format);
        if (bound <= 0 || bound > NATIVE_MAX_DECOMPRESSED) {
            return null;
        }
        FastByteArrayOutputStream bos = ThreadCache.fbaos.get();
        bos.reset();
        if (bos.array.length < bound) {
            bos.array = new byte[bound];
        }
        int written = backend.zlibCompress(data, 0, length, bos.array, 0, bos.array.length, level, format);
        if (written < 0) {
            return null;
        }
        return Arrays.copyOf(bos.array, written);
    }

    private static byte[] tryNativeDeflateMulti(byte[][] datas, int level, int format) {
        if (!NukkitNative.isZlibEnabled() || datas == null) {
            return null;
        }
        if (datas.length == 1 && datas[0] != null) {
            return tryNativeDeflate(datas[0], datas[0].length, level, format);
        }
        int total = 0;
        for (byte[] chunk : datas) {
            if (chunk == null) {
                return null;
            }
            total += chunk.length;
            if (total > NATIVE_CRITICAL_MAX_INPUT) {
                return null;
            }
        }
        byte[] joined = NATIVE_IN_SCRATCH.get();
        if (joined.length < total) {
            joined = new byte[total];
            if (total <= NATIVE_CRITICAL_MAX_INPUT) {
                NATIVE_IN_SCRATCH.set(joined);
            }
        }
        int pos = 0;
        for (byte[] chunk : datas) {
            System.arraycopy(chunk, 0, joined, pos, chunk.length);
            pos += chunk.length;
        }
        return tryNativeDeflate(joined, total, level, format);
    }

    private static byte[] tryNativeInflate(byte[] data, int maxSize, int format) {
        if (!NukkitNative.isZlibEnabled() || data == null || data.length == 0 || data.length > NATIVE_CRITICAL_MAX_INPUT) {
            return null;
        }
        NukkitNativeBackend backend = NukkitNative.backend();
        if (backend == null) {
            return null;
        }
        // ZlibThreadLocal enforces strict `< maxSize` (throws when inflated >= maxSize).
        int maxAllowed = maxSize > 0 ? Math.min(maxSize - 1, NATIVE_MAX_DECOMPRESSED) : NATIVE_MAX_DECOMPRESSED;
        if (maxAllowed <= 0) {
            return null;
        }
        FastByteArrayOutputStream bos = ThreadCache.fbaos.get();
        bos.reset();
        int cap = (int) Math.min((long) maxAllowed, Math.max(4096L, Math.max((long) bos.array.length, (long) data.length * 6L)));
        if (bos.array.length < cap) {
            bos.array = new byte[cap];
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            int dstCap = Math.min(bos.array.length, maxAllowed);
            int decoded = backend.zlibDecompress(data, 0, data.length, bos.array, 0, dstCap, format);
            if (decoded > 0) {
                return Arrays.copyOf(bos.array, decoded);
            }
            if (attempt == 1 || decoded != NukkitNativeBackend.ZLIB_ERR_INSUFFICIENT_SPACE || dstCap >= maxAllowed) {
                return null;
            }
            int grown = (int) Math.min((long) maxAllowed, Math.max((long) dstCap * 4L, (long) data.length * 16L));
            if (grown <= bos.array.length) {
                return null;
            }
            bos.array = new byte[grown];
        }
        return null;
    }

    @Override
    public byte[] deflate(byte[][] datas, int level) throws IOException {
        byte[] nativeOut = tryNativeDeflateMulti(datas, level, NukkitNativeBackend.ZLIB_FMT_ZLIB);
        if (nativeOut != null) {
            return nativeOut;
        }
        Deflater deflater = DEFLATER.get();
        try {
            deflater.reset();
            deflater.setLevel(level);
            FastByteArrayOutputStream bos = ThreadCache.fbaos.get();
            bos.reset();
            byte[] buffer = BUFFER.get();

            for (byte[] data : datas) {
                deflater.setInput(data);
                while (!deflater.needsInput()) {
                    int i = deflater.deflate(buffer);
                    bos.write(buffer, 0, i);
                }
            }
            deflater.finish();
            while (!deflater.finished()) {
                int i = deflater.deflate(buffer);
                bos.write(buffer, 0, i);
            }
            //Deflater::end is called the time when the process exits.
            return bos.toByteArray();
        } finally {
            deflater.reset();
        }
    }

    @Override
    public byte[] deflate(byte[] data, int level) throws IOException {
        byte[] nativeOut = data != null ? tryNativeDeflate(data, data.length, level, NukkitNativeBackend.ZLIB_FMT_ZLIB) : null;
        if (nativeOut != null) {
            return nativeOut;
        }
        Deflater deflater = DEFLATER.get();
        try {
            deflater.reset();
            deflater.setLevel(level);
            deflater.setInput(data);
            deflater.finish();
            FastByteArrayOutputStream bos = ThreadCache.fbaos.get();
            bos.reset();
            byte[] buffer = BUFFER.get();
            while (!deflater.finished()) {
                int i = deflater.deflate(buffer);
                bos.write(buffer, 0, i);
            }
            //Deflater::end is called the time when the process exits.
            return bos.toByteArray();
        } finally {
            deflater.reset();
        }
    }

    @Override
    public byte[] deflateRaw(byte[][] datas, int level) throws IOException {
        byte[] nativeOut = tryNativeDeflateMulti(datas, level, NukkitNativeBackend.ZLIB_FMT_RAW);
        if (nativeOut != null) {
            return nativeOut;
        }
        Deflater deflater = DEFLATER_RAW.get();
        try {
            deflater.reset();
            deflater.setLevel(level);
            FastByteArrayOutputStream bos = ThreadCache.fbaos.get();
            bos.reset();
            byte[] buffer = BUFFER.get();

            for (byte[] data : datas) {
                deflater.setInput(data);
                while (!deflater.needsInput()) {
                    int i = deflater.deflate(buffer);
                    bos.write(buffer, 0, i);
                }
            }
            deflater.finish();
            while (!deflater.finished()) {
                int i = deflater.deflate(buffer);
                bos.write(buffer, 0, i);
            }
            //Deflater::end is called the time when the process exits.
            return bos.toByteArray();
        } finally {
            deflater.reset();
        }
    }

    @Override
    public byte[] deflateRaw(byte[] data, int level) throws IOException {
        return deflateRaw(data, data.length, level);
    }

    byte[] deflateRaw(byte[] data, int length, int level) throws IOException {
        int effectiveLevel = length < Server.getInstance().networkCompressionThreshold ? 0 : level;
        byte[] nativeOut = data != null ? tryNativeDeflate(data, length, effectiveLevel, NukkitNativeBackend.ZLIB_FMT_RAW) : null;
        if (nativeOut != null) {
            return nativeOut;
        }
        Deflater deflater = DEFLATER_RAW.get();
        try {
            deflater.reset();
            deflater.setLevel(effectiveLevel);
            deflater.setInput(data, 0, length);
            deflater.finish();
            FastByteArrayOutputStream bos = ThreadCache.fbaos.get();
            bos.reset();
            byte[] buffer = BUFFER.get();
            while (!deflater.finished()) {
                int i = deflater.deflate(buffer);
                bos.write(buffer, 0, i);
            }
            //Deflater::end is called the time when the process exits.
            return bos.toByteArray();
        } finally {
            deflater.reset();
        }
    }

    @Override
    public byte[] inflate(byte[] data, int maxSize) throws IOException {
        byte[] nativeOut = tryNativeInflate(data, maxSize, NukkitNativeBackend.ZLIB_FMT_ZLIB);
        if (nativeOut != null) {
            return nativeOut;
        }
        Inflater inflater = INFLATER.get();
        try {
            inflater.reset();
            inflater.setInput(data);
            inflater.finished();
            FastByteArrayOutputStream bos = ThreadCache.fbaos.get();
            bos.reset();

            byte[] buffer = BUFFER.get();
            try {
                int length = 0;
                while (!inflater.finished()) {
                    int i = inflater.inflate(buffer);
                    if (i == 0) {
                        throw new IOException("Could not decompress data");
                    }
                    length += i;
                    if (maxSize > 0 && length >= maxSize) {
                        throw new IOException("Inflated data exceeds maximum size");
                    }
                    bos.write(buffer, 0, i);
                }
                return bos.toByteArray();
            } catch (DataFormatException e) {
                throw new IOException("Unable to inflate Zlib stream", e);
            }
        } finally {
            inflater.reset();
        }
    }

    @Override
    public byte[] inflateRaw(byte[] data, int maxSize) throws IOException {
        byte[] nativeOut = tryNativeInflate(data, maxSize, NukkitNativeBackend.ZLIB_FMT_RAW);
        if (nativeOut != null) {
            return nativeOut;
        }
        Inflater inflater = INFLATER_RAW.get();
        try {
            inflater.reset();
            inflater.setInput(data);
            inflater.finished();
            FastByteArrayOutputStream bos = ThreadCache.fbaos.get();
            bos.reset();

            byte[] buffer = BUFFER.get();
            try {
                int length = 0;
                while (!inflater.finished()) {
                    int i = inflater.inflate(buffer);
                    if (i == 0) {
                        throw new IOException("Could not decompress data");
                    }
                    length += i;
                    if (maxSize > 0 && length >= maxSize) {
                        throw new IOException("Inflated data exceeds maximum size");
                    }
                    bos.write(buffer, 0, i);
                }
                return bos.toByteArray();
            } catch (DataFormatException e) {
                throw new IOException("Unable to inflate Zlib stream", e);
            }
        } finally {
            inflater.reset();
        }
    }
}
