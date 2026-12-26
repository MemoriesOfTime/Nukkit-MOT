package cn.nukkit.level.format.modernanvil.util;

/**
 * Java Edition "no value spans two longs" packed integer array, as used by the
 * {@code block_states}/{@code biomes} palettes since 1.16.
 * <p>
 * 自 1.16 起 Java 版调色板使用的紧凑位数组：每个值完整落在一个 long 内，跨 long 不切分。
 */
public final class BitStorage {

    private final int bits;
    private final int size;
    private final int valuesPerLong;
    private final long mask;
    private final long[] data;

    public BitStorage(int bits, int size) {
        this(bits, size, null);
    }

    /**
     * @param data existing backing array; when {@code null} a zero-filled array of the correct
     *             length is allocated. A supplied array must already have that length.
     */
    public BitStorage(int bits, int size, long[] data) {
        if (bits < 1 || bits > 32) {
            throw new IllegalArgumentException("Unsupported bit width: " + bits);
        }
        this.bits = bits;
        this.size = size;
        this.valuesPerLong = 64 / bits;
        this.mask = bits == 32 ? 0xFFFFFFFFL : (1L << bits) - 1;
        int expected = length(bits, size);
        if (data == null) {
            this.data = new long[expected];
        } else {
            if (data.length != expected) {
                throw new IllegalArgumentException("Expected " + expected + " longs for " + bits + " bits, got " + data.length);
            }
            this.data = data;
        }
    }

    public static int length(int bits, int size) {
        int valuesPerLong = 64 / bits;
        return (size + valuesPerLong - 1) / valuesPerLong;
    }

    /**
     * Smallest bit width able to hold {@code paletteSize} distinct values, never below {@code minBits}.
     */
    /**
     * Reads one value from the pre-1.16 (1.13–1.15) layout, where a value may span two longs.
     * <p>
     * 读取 1.13–1.15 的旧布局：单个值可以跨越两个 long。
     */
    public static int unpackSpanned(long[] data, int bits, int index) {
        int bitIndex = index * bits;
        int start = bitIndex >>> 6;
        int offset = bitIndex & 63;
        long mask = bits == 32 ? 0xFFFFFFFFL : (1L << bits) - 1;
        long value = data[start] >>> offset;
        int end = (bitIndex + bits - 1) >>> 6;
        if (end != start) {
            value |= data[end] << (64 - offset);
        }
        return (int) (value & mask);
    }

    /**
     * Detects the bit width of a legacy section. 1.13–1.15 pack values across longs, 1.16–1.17 use
     * the same no-spanning layout as 1.18. The array length tells the two apart.
     * <p>
     * 探测旧版 section 的位宽：1.13–1.15 跨 long 打包，1.16–1.17 与 1.18 一样不跨 long，用数组长度区分。
     */
    public static int legacyBits(int paletteBits, int dataLength) {
        if (dataLength == length(paletteBits, 4096)) {
            return paletteBits;
        }
        int detected = (int) Math.floor(dataLength * 64.0 / 4096.0);
        return Math.max(4, Math.min(32, detected));
    }

    /** Whether a legacy section's long array uses the spanning (pre-1.16) layout. */
    public static boolean isSpanned(int bits, int dataLength) {
        return dataLength != length(bits, 4096);
    }

    public static int bitsFor(int paletteSize, int minBits) {
        int bits = Math.max(minBits, 1);
        while ((1L << bits) < paletteSize && bits < 32) {
            bits++;
        }
        return bits;
    }

    public int getBits() {
        return bits;
    }

    public int getSize() {
        return size;
    }

    public long[] getData() {
        return data;
    }

    public int get(int index) {
        int cell = index / valuesPerLong;
        int offset = (index % valuesPerLong) * bits;
        return (int) ((data[cell] >>> offset) & mask);
    }

    public void set(int index, int value) {
        int cell = index / valuesPerLong;
        int offset = (index % valuesPerLong) * bits;
        long l = data[cell] & ~(mask << offset);
        data[cell] = l | ((value & mask) << offset);
    }

    public BitStorage copy() {
        return new BitStorage(bits, size, data.clone());
    }
}
