package cn.nukkit.utils;

import cn.nukkit.utils.nativeaccel.NukkitNative;
import cn.nukkit.utils.nativeaccel.NukkitNativeBackend;
import org.xerial.snappy.Snappy;

import java.io.IOException;
import java.util.Arrays;

public class SnappyCompression {

    private static final int MAX_RETAINED_SCRATCH_BYTES = 256 * 1024;
    private static final ThreadLocal<byte[]> COMPRESS_SCRATCH =
            ThreadLocal.withInitial(() -> new byte[32 * 1024]);

    public static byte[] compress(byte[] data) throws IOException {
        if (data == null) {
            throw new NullPointerException("data");
        }
        if (NukkitNative.isZlibEnabled()) {
            NukkitNativeBackend backend = NukkitNative.backend();
            if (backend != null) {
                int bound = backend.zlibCompressBound(data.length, NukkitNativeBackend.ZLIB_FMT_SNAPPY);
                if (bound > 0) {
                    byte[] dst;
                    if (bound <= MAX_RETAINED_SCRATCH_BYTES) {
                        dst = COMPRESS_SCRATCH.get();
                        if (dst.length < bound) {
                            dst = new byte[Math.min(MAX_RETAINED_SCRATCH_BYTES, Math.max(bound, dst.length << 1))];
                            COMPRESS_SCRATCH.set(dst);
                        }
                    } else {
                        dst = new byte[bound];
                    }
                    int written = backend.zlibCompress(
                            data, 0, data.length,
                            dst, 0, dst.length,
                            1, NukkitNativeBackend.ZLIB_FMT_SNAPPY);
                    if (written > 0) {
                        return dst.length == written && bound > MAX_RETAINED_SCRATCH_BYTES
                                ? dst
                                : Arrays.copyOf(dst, written);
                    }
                }
            }
        }
        return Snappy.compress(data);
    }

    public static byte[] compressPrefixed(byte[] hdr, int hdrLen, byte[] src, int srcOff, int srcLen) throws IOException {
        if (hdrLen < 0 || (hdrLen > 0 && (hdr == null || hdrLen > hdr.length))
                || src == null || srcOff < 0 || srcLen < 0 || srcOff > src.length - srcLen) {
            throw new IndexOutOfBoundsException();
        }
        if (NukkitNative.isZlibEnabled()) {
            NukkitNativeBackend backend = NukkitNative.backend();
            if (backend != null) {
                int totalIn = Math.addExact(hdrLen, srcLen);
                int bound = backend.zlibCompressBound(totalIn, NukkitNativeBackend.ZLIB_FMT_SNAPPY);
                if (bound > 0) {
                    byte[] dst = bound <= MAX_RETAINED_SCRATCH_BYTES ? COMPRESS_SCRATCH.get() : new byte[bound];
                    if (dst.length < bound) {
                        dst = new byte[bound];
                    }
                    int written = backend.zlibCompressPrefixed(
                            hdr, hdrLen, src, srcOff, srcLen,
                            dst, 0, dst.length,
                            1, NukkitNativeBackend.ZLIB_FMT_SNAPPY);
                    if (written > 0) {
                        return dst.length == written && bound > MAX_RETAINED_SCRATCH_BYTES
                                ? dst
                                : Arrays.copyOf(dst, written);
                    }
                }
            }
        }
        byte[] concat = new byte[Math.addExact(hdrLen, srcLen)];
        if (hdrLen > 0) {
            System.arraycopy(hdr, 0, concat, 0, hdrLen);
        }
        if (srcLen > 0) {
            System.arraycopy(src, srcOff, concat, hdrLen, srcLen);
        }
        return compress(concat);
    }

    public static byte[] decompress(byte[] data, int maxSize) throws IOException {
        if (data == null) {
            throw new NullPointerException("data");
        }
        if (NukkitNative.isZlibEnabled()) {
            NukkitNativeBackend backend = NukkitNative.backend();
            if (backend != null) {
                int length = backend.snappyUncompressedLen(data, 0, data.length);
                if (length < 0) {
                    throw new IOException("Invalid Snappy frame header");
                }
                if (maxSize > 0 && length >= maxSize) {
                    throw new IOException("Decompress data exceeds maximum size");
                }
                if (length == 0) {
                    return new byte[0];
                }
                byte[] buffer = new byte[length];
                int rc = backend.zlibDecompress(
                        data, 0, data.length,
                        buffer, 0, length,
                        NukkitNativeBackend.ZLIB_FMT_SNAPPY);
                if (rc != length) {
                    throw new IOException("Failed to decompress Snappy payload (rc=" + rc + ")");
                }
                return buffer;
            }
        }
        int length = Snappy.uncompressedLength(data);
        if (maxSize > 0 && length >= maxSize) {
            throw new IOException("Decompress data exceeds maximum size");
        }
        byte[] buffer = new byte[length];
        Snappy.uncompress(data, 0, data.length, buffer, 0);
        return buffer;
    }

}
