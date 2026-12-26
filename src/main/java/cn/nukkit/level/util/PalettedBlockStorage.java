package cn.nukkit.level.util;

import cn.nukkit.GameVersion;
import cn.nukkit.Server;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.ChunkException;
import cn.nukkit.utils.nativeaccel.NukkitNative;
import cn.nukkit.utils.nativeaccel.NukkitNativeBackend;
import io.netty.buffer.ByteBuf;
import it.unimi.dsi.fastutil.ints.*;

import java.util.Arrays;

public class PalettedBlockStorage {

    protected static final int SIZE = 4096; // 16 * 16 * 16
    private static final int MAX_VAR_INT_BYTES = 5;
    public static final byte COPY_LAST_MARKER = (byte) ((0x7F << 1) | 1);

    private static final class NativeBiomeScratch {
        static final int MAX_RETAINED_BATCH_WORDS = 16 * 1024;
        static final int MAX_RETAINED_CONVERTED = 2048;
        static final int MAX_RETAINED_OUT_BYTES = 64 * 1024;
        boolean inUse;
        final int[] words = new int[1024];
        final int[] palette = new int[256];
        final int[] meta = new int[3];
        int[] batchMeta = new int[32 * 4];
        final int[] batchDesc = new int[32 * 5];
        int[] batchWords = new int[32 * 256];
        int[] batchPal = new int[32 * 16];
        final short[] shortHeights = new short[256];
        byte[] outBytes = new byte[4096];
    }

    private static final ThreadLocal<NativeBiomeScratch> NATIVE_SCRATCH =
            ThreadLocal.withInitial(NativeBiomeScratch::new);

    protected IntList palette;
    protected BitArray bitArray;
    private Int2IntMap paletteIndexLookup;
    private boolean externallyOwned;
    private volatile boolean shared;

    public static PalettedBlockStorage createFromBlockPalette() {
        return createFromBlockPalette(BitArrayVersion.V2, 0);
    }

    @Deprecated
    public static PalettedBlockStorage createFromBlockPalette(int protocol) {
        return PalettedBlockStorage.createFromBlockPalette(BitArrayVersion.V2, protocol);
    }

    @Deprecated
    public static PalettedBlockStorage createFromBlockPalette(BitArrayVersion version, int protocol) {
        return PalettedBlockStorage.createFromBlockPalette(version, GameVersion.byProtocol(protocol, Server.getInstance().onlyNetEaseMode));
    }

    public static PalettedBlockStorage createFromBlockPalette(GameVersion gameVersion) {
        return PalettedBlockStorage.createFromBlockPalette(BitArrayVersion.V2, gameVersion);
    }

    public static PalettedBlockStorage createFromBlockPalette(BitArrayVersion version, GameVersion gameVersion) {
        int runtimeId;
        if (gameVersion.getProtocol() >= ProtocolInfo.v1_16_100) {
            runtimeId = GlobalBlockPalette.getOrCreateRuntimeId(gameVersion, 0); // Air is first
        } else {
            runtimeId = 0;
        }
        return new PalettedBlockStorage(version, runtimeId);
    }

    public static PalettedBlockStorage fromBiomeColumns(byte[] columns) {
        int first = columns[0] & 255;
        if (columns.length >= 256 && NukkitNative.isChunkEnabled()) {
            NukkitNativeBackend backend = NukkitNative.backend();
            if (backend != null) {
                NativeBiomeScratch sc = NATIVE_SCRATCH.get();
                if (!sc.inUse) {
                    sc.inUse = true;
                    try {
                        int wordCount = backend.chunkPackBiomeColumns2d(
                                columns, sc.words, 1024, sc.palette, 256, sc.meta);
                        if (wordCount == 0 && sc.meta[0] == 0) {
                            return createWithDefaultState(BitArrayVersion.V0, first);
                        }
                        if (wordCount > 0) {
                            BitArrayVersion ver = BitArrayVersion.get(sc.meta[0], true);
                            int palLen = sc.meta[1];
                            int[] words = Arrays.copyOf(sc.words, wordCount);
                            IntArrayList pal = new IntArrayList(Math.max(16, palLen));
                            pal.addElements(0, sc.palette, 0, palLen);
                            PalettedBlockStorage out = new PalettedBlockStorage(ver.createPalette(SIZE, words), pal);
                            out.externallyOwned = false;
                            return out;
                        }
                    } finally {
                        sc.inUse = false;
                    }
                }
            }
        }
        PalettedBlockStorage storage = createWithDefaultState(BitArrayVersion.V0, first);
        for (int column = 0; column < 256; column++) {
            int id = columns[column] & 255;
            if (id == first) continue;
            for (int y = 0; y < 16; y++) {
                storage.setBlock((column << 4) | y, id);
            }
        }
        return storage;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public static PalettedBlockStorage createFromNativeWordsAndPalette(
            int bitsPerEntry,
            int[] srcWords, int wordsOffset, int wordsLen,
            int[] srcPalette, int paletteOffset, int paletteLen) {
        if (bitsPerEntry == 0 || wordsLen == 0 || paletteLen <= 1) {
            int defState = paletteLen > 0 ? srcPalette[paletteOffset] : 0;
            return createWithDefaultState(BitArrayVersion.V0, defState);
        }
        BitArrayVersion ver = BitArrayVersion.get(bitsPerEntry, true);
        int[] words = Arrays.copyOfRange(srcWords, wordsOffset, wordsOffset + wordsLen);
        IntArrayList pal = new IntArrayList(Math.max(4, paletteLen));
        pal.addElements(0, srcPalette, paletteOffset, paletteLen);
        PalettedBlockStorage out = new PalettedBlockStorage(ver.createPalette(SIZE, words), pal);
        out.externallyOwned = false;
        return out;
    }

    public static PalettedBlockStorage createWithDefaultState(int defaultState) {
        return createWithDefaultState(BitArrayVersion.V2, defaultState);
    }

    public static PalettedBlockStorage createWithDefaultState(BitArrayVersion version, int defaultState) {
        return new PalettedBlockStorage(version, defaultState);
    }

    protected PalettedBlockStorage(BitArrayVersion version, int defaultState) {
        this.bitArray = version.createPalette(SIZE);
        this.palette = new IntArrayList(16);
        this.palette.add(defaultState);
        // Uniform biome sections do not need a reverse index. Keep it lazy until
        // a second state is added; the palette and cell words stay unchanged.
    }

    protected PalettedBlockStorage(BitArray bitArray, IntList palette) {
        this.externallyOwned = true;
        this.palette = palette;
        this.bitArray = bitArray;
        if (palette.size() > 1) {
            this.createPaletteIndex(palette.size());
        }
    }

    private PalettedBlockStorage(PalettedBlockStorage source) {
        boolean share = !source.externallyOwned && source.getClass() == PalettedBlockStorage.class;
        this.bitArray = share ? source.bitArray : source.bitArray.copy();
        this.palette = share ? source.palette : new IntArrayList(source.palette);
        // Creation and writes belong to the owning thread. Executor submission publishes
        // the clone to its worker; both volatile flags are set before that handoff, and
        // neither owner mutates the shared backing arrays without first detaching them.
        if (share) {
            source.shared = true;
            this.shared = true;
        }
        // The independent copy needs the derived reverse index only when written.
    }

    private void ensureWritable() {
        if (this.shared) {
            this.bitArray = this.bitArray.copy();
            this.palette = new IntArrayList(this.palette);
            this.shared = false;
        }
    }

    private void createPaletteIndex(int capacity) {
        this.paletteIndexLookup = new Int2IntOpenHashMap(capacity);
        this.paletteIndexLookup.defaultReturnValue(-1);
        for (int i = 0; i < this.palette.size(); i++) {
            // A stored palette may contain duplicates: retain the original last-index rule.
            this.paletteIndexLookup.put(this.palette.getInt(i), i);
        }
    }

    protected int getPaletteHeader(BitArrayVersion version) {
        return getPaletteHeader(version, true);
    }

    protected int getPaletteHeader(BitArrayVersion version, boolean runtime) {
        return (version.getId() << 1) | (runtime ? 1 : 0);
    }

    protected int getIndex(int x, int y, int z) {
        return (x << 8) | (z << 4) | y;
    }

    public int getBlock(int index) {
        return this.palette.getInt(this.bitArray.get(index));
    }

    public int getBlock(int x, int y, int z) {
        return this.getBlock(getIndex(x, y, z));
    }

    public int getBlock(BlockVector3 pos) {
        return this.getBlock(getIndex(pos.x, pos.y, pos.z));
    }

    public void setBlock(int x, int y, int z, int runtimeId) {
        this.setBlock(this.getIndex(x, y, z), runtimeId);
    }

    public void setBlock(int index, int runtimeId) {
        try {
            this.ensureWritable();
            int id = this.idFor(runtimeId);
            this.bitArray.set(index, id);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unable to set block runtime ID: " + runtimeId + ", palette: " + palette, e);
        }
    }

    /**
     * {@link #setBlock(int, int)} that also returns the palette index the cell received. A caller that feeds
     * many cells with the same runtime ID may pass that index to {@link #setPaletteIndex(int, int)} for the
     * following cells: indices never change once assigned (growing the bit array copies them), so the result
     * is exactly what repeated setBlock calls would produce.
     */
    public int setBlockReturningIndex(int index, int runtimeId) {
        try {
            this.ensureWritable();
            int id = this.idFor(runtimeId);
            this.bitArray.set(index, id);
            return id;
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unable to set block runtime ID: " + runtimeId + ", palette: " + palette, e);
        }
    }

    /** Points a cell at a palette index returned earlier by {@link #setBlockReturningIndex(int, int)}. */
    public void setPaletteIndex(int index, int paletteIndex) {
        this.ensureWritable();
        this.bitArray.set(index, paletteIndex);
    }

    public void setBlock(BlockVector3 pos, int value) {
        this.setBlock(getIndex(pos.x, pos.y, pos.z), value);
    }

    public void readFromStorage(ByteBuf byteBuf) {
        short header = byteBuf.readUnsignedByte();

        BitArrayVersion version  = BitArrayVersion.get(header >> 1, true);

        this.ensureWritable();
        this.palette.clear();
        if (this.paletteIndexLookup != null) {
            this.paletteIndexLookup.clear();
        }

        int paletteSize = 1;
        if (version == BitArrayVersion.V0) {
            this.bitArray = version.createPalette(SIZE, null);
        } else {
            int expectedWordSize = version.getWordsForSize(SIZE);
            int[] words = readWordsLE(byteBuf, expectedWordSize);
            this.bitArray = version.createPalette(SIZE, words);
            paletteSize = byteBuf.readIntLE();
        }

        if (version.getMaxEntryValue() < paletteSize - 1) {
            throw new ChunkException("Invalid paletteSize size: " + paletteSize + ", max: " + version.getMaxEntryValue());
        }

        if (paletteSize <= 1) {
            this.paletteIndexLookup = null;
        } else if (this.paletteIndexLookup == null) {
            this.createPaletteIndex(16);
        }

        for (int i = 0; i < paletteSize; i++) {
            int runtimeId = byteBuf.readIntLE();
            this.palette.add(runtimeId);
            if (this.paletteIndexLookup != null) {
                this.paletteIndexLookup.put(runtimeId, i);
            }
            if (runtimeId < 0) {
                Server.getInstance().getLogger().warning("Invalid runtimeId: " + runtimeId + ", palette: " + palette);
            }
        }
    }

    public void writeToStorage(ByteBuf byteBuf) {
        int paletteSize = this.palette.size();
        BitArrayVersion version = paletteSize <= 1 ? BitArrayVersion.V0 : this.bitArray.getVersion();
        int header = this.getPaletteHeader(version, true);
        if (NukkitNative.isChunkEnabled() && byteBuf != null && paletteSize > 0) {
            NukkitNativeBackend backend = NukkitNative.backend();
            NativeBiomeScratch sc = backend != null ? NATIVE_SCRATCH.get() : null;
            if (sc != null && !sc.inUse && paletteSize <= sc.palette.length) {
                sc.inUse = true;
                try {
                    boolean writePalHdr = version != BitArrayVersion.V0;
                    int[] words = writePalHdr ? this.bitArray.getWords() : null;
                    int wordsLen = writePalHdr ? words.length : 0;
                    int[] palInts = sc.palette;
                    if (this.palette instanceof IntArrayList ial) {
                        System.arraycopy(ial.elements(), 0, palInts, 0, paletteSize);
                    } else {
                        for (int i = 0; i < paletteSize; i++) {
                            palInts[i] = this.palette.getInt(i);
                        }
                    }
                    int totalBytes = 1 + (wordsLen << 2) + (writePalHdr ? 4 : 0) + (paletteSize << 2);
                    byteBuf.ensureWritable(totalBytes);
                    int wIdx = byteBuf.writerIndex();
                    int written = -1;
                    if (byteBuf.hasMemoryAddress() && byteBuf.nioBufferCount() == 1) {
                        written = backend.chunkWriteStorageWordsToAddress(
                                header, words, wordsLen, writePalHdr, paletteSize,
                                palInts, paletteSize, byteBuf.memoryAddress() + wIdx, totalBytes);
                    } else if (byteBuf.hasArray()) {
                        written = backend.chunkWriteStorageWordsToArray(
                                header, words, wordsLen, writePalHdr, paletteSize,
                                palInts, paletteSize, byteBuf.array(), byteBuf.arrayOffset() + wIdx, totalBytes);
                    }
                    if (written == totalBytes) {
                        byteBuf.writerIndex(wIdx + totalBytes);
                        return;
                    }
                } finally {
                    sc.inUse = false;
                }
            }
        }
        byteBuf.writeByte(header);

        if (version != BitArrayVersion.V0) {
            for (int i : this.bitArray.getWords()) {
                byteBuf.writeIntLE(i);
            }
            byteBuf.writeIntLE(paletteSize);
        }

        for (int id : this.palette) {
            byteBuf.writeIntLE(id);
        }
    }

    public void writeTo(BinaryStream stream) {
        this.writeTo(stream, null);
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public static boolean tryWriteBiomes3dBatchNative(
            PalettedBlockStorage[] storages,
            int count,
            BinaryStream stream,
            GameVersion gameVersion) {
        if (count <= 0 || count > 32 || storages == null || storages.length < count
                || stream == null || stream.getClass() != BinaryStream.class
                || !NukkitNative.isChunkEnabled()) {
            return false;
        }
        NukkitNativeBackend backend = NukkitNative.backend();
        if (backend == null) {
            return false;
        }
        NativeBiomeScratch sc = NATIVE_SCRATCH.get();
        if (sc.inUse) {
            return false;
        }
        sc.inUse = true;
        try {
            if (sc.batchMeta.length < count * 5) {
                sc.batchMeta = new int[count * 5];
            }
            int[] desc = sc.batchMeta;
            int[] allWords = sc.batchWords;
            int[] allPal = sc.batchPal;
            int wordsPos = 0;
            int palPos = 0;
            int reserveBytes = 0;
            for (int i = 0; i < count; i++) {
                PalettedBlockStorage s = storages[i];
                if (s == null || s.getClass() != PalettedBlockStorage.class) {
                    return false;
                }
                BitArray ba = s.bitArray;
                if (ba == null || ba.size() != SIZE) {
                    return false;
                }
                Class<?> baCls = ba.getClass();
                if (baCls != SingletonBitArray.class && baCls != Pow2BitArray.class && baCls != PaddedBitArray.class) {
                    return false;
                }
                int palLen = s.palette.size();
                if (palLen <= 0) {
                    return false;
                }
                BitArrayVersion ver = ba.getVersion();
                int headerByte = s.getPaletteHeader(ver, true);
                int wOff = wordsPos;
                int wLen = 0;
                if (ver != BitArrayVersion.V0) {
                    int[] w = ba.getWords();
                    wLen = w.length;
                    if (wordsPos + wLen > allWords.length) {
                        allWords = Arrays.copyOf(allWords, Math.max(wordsPos + wLen, allWords.length << 1));
                        sc.batchWords = allWords;
                    }
                    System.arraycopy(w, 0, allWords, wordsPos, wLen);
                    wordsPos += wLen;
                }
                int pOff = palPos;
                if (palPos + palLen > allPal.length) {
                    allPal = Arrays.copyOf(allPal, Math.max(palPos + palLen, allPal.length << 1));
                    sc.batchPal = allPal;
                }
                for (int p = 0; p < palLen; p++) {
                    allPal[palPos + p] = cn.nukkit.level.biome.Biome.getBiomeIdOrCorrect(gameVersion, s.palette.getInt(p));
                }
                palPos += palLen;
                int dBase = i * 5;
                desc[dBase] = headerByte;
                desc[dBase + 1] = wOff;
                desc[dBase + 2] = wLen;
                desc[dBase + 3] = pOff;
                desc[dBase + 4] = palLen;
                reserveBytes += 1 + (wLen << 2) + (palLen + 1) * MAX_VAR_INT_BYTES;
            }
            stream.reserve(reserveBytes);
            int startCount = stream.getCount();
            byte[] buf = stream.getBufferUnsafe();
            int written = backend.chunkWriteBiomes3dBatch(
                    count, desc, allWords, wordsPos, allPal, palPos,
                    buf, startCount, buf.length - startCount);
            if (written < 0) {
                return false;
            }
            stream.setCount(startCount + written);
            return true;
        } finally {
            sc.inUse = false;
        }
    }

    public void writeTo(BinaryStream stream, Int2IntFunction idConvert) {
        if (idConvert == null && stream.getClass() == BinaryStream.class && NukkitNative.isChunkEnabled()) {
            NukkitNativeBackend backend = NukkitNative.backend();
            if (backend != null) {
                BitArrayVersion ver = bitArray.getVersion();
                int[] words = ver == BitArrayVersion.V0 ? null : bitArray.getWords();
                int wordLen = words == null ? 0 : words.length;
                int palSize = this.palette.size();
                int[] palArr = (this.palette instanceof IntArrayList ial) ? ial.elements() : this.palette.toIntArray();
                int reserve = 1 + (wordLen << 2) + (palSize + 1) * MAX_VAR_INT_BYTES;
                stream.reserve(reserve);
                int startCount = stream.getCount();
                byte[] outBuf = stream.getBufferUnsafe();
                int written = backend.chunkWritePalettedSection(
                        getPaletteHeader(ver),
                        words == null ? new int[0] : words, wordLen,
                        palArr, palSize,
                        outBuf, startCount, outBuf.length - startCount);
                if (written >= 0) {
                    stream.setCount(startCount + written);
                    return;
                }
            }
        }
        stream.putByte((byte) getPaletteHeader(bitArray.getVersion()));

        if (bitArray.getVersion() != BitArrayVersion.V0) {
            // Bound converted varints without invoking a possibly stateful converter twice.
            int[] words = bitArray.getWords();
            int wordBytes = Math.multiplyExact(words.length, Integer.BYTES);
            int paletteBytes = Math.multiplyExact(Math.addExact(palette.size(), 1), MAX_VAR_INT_BYTES);
            stream.reserve(Math.addExact(wordBytes, paletteBytes));
            for (int word : words) {
                stream.putLInt(word);
            }

            stream.putVarInt(palette.size());
        }

        for (int i = 0; i < this.palette.size(); i++) {
            int id = this.palette.getInt(i);
            if (idConvert != null) {
                id = idConvert.applyAsInt(id);
            }
            stream.putVarInt(id);
        }
    }

    private static int[] readWordsLE(ByteBuf buffer, int expectedWordSize) {
        int[] words = new int[expectedWordSize];
        int byteCount = expectedWordSize << 2;
        int start = buffer.readerIndex();
        if (buffer.readableBytes() >= byteCount) {
            if (expectedWordSize >= 64 && NukkitNative.isChunkEnabled()) {
                NukkitNativeBackend nativeBackend = NukkitNative.backend();
                if (nativeBackend != null) {
                    int rc = -1;
                    if (buffer.hasMemoryAddress()) {
                        rc = nativeBackend.chunkReadWordsLeFromAddress(buffer.memoryAddress() + start, words, expectedWordSize);
                    } else if (buffer.hasArray()) {
                        rc = nativeBackend.chunkReadWordsLeFromArray(buffer.array(), buffer.arrayOffset() + start, words, expectedWordSize);
                    }
                    if (rc == 0) {
                        buffer.readerIndex(start + byteCount);
                        return words;
                    }
                }
            }
            for (int i = 0; i < expectedWordSize; ++i) {
                words[i] = buffer.getIntLE(start + (i << 2));
            }
            buffer.readerIndex(start + byteCount);
        } else {
            for (int i = 0; i < expectedWordSize; ++i) {
                words[i] = buffer.readIntLE();
            }
        }
        return words;
    }

    private void onResize(BitArrayVersion version) {
        BitArray old = this.bitArray;
        if (old != null && old.size() == SIZE && version != BitArrayVersion.V0) {
            Class<?> cls = old.getClass();
            if (cls == SingletonBitArray.class && old.get(0) == 0) {
                this.bitArray = version.createPalette(SIZE);
                return;
            }
            if ((cls == Pow2BitArray.class || cls == PaddedBitArray.class) && NukkitNative.isChunkEnabled()) {
                NukkitNativeBackend backend = NukkitNative.backend();
                if (backend != null) {
                    int[] srcWords = old.getWords();
                    int dstWordsLen = version.getWordsForSize(SIZE);
                    int[] dstWords = new int[dstWordsLen];
                    if (backend.chunkRepackWords(
                            srcWords, srcWords.length, old.getVersion().getId(),
                            dstWords, dstWordsLen, version.getId()) == 0) {
                        this.bitArray = version.createPalette(SIZE, dstWords);
                        return;
                    }
                }
            }
        }
        BitArray newBitArray = version.createPalette();

        for (int i = 0; i < SIZE; i++) {
            newBitArray.set(i, this.bitArray.get(i));
        }
        this.bitArray = newBitArray;
    }

    private int idFor(int runtimeId) {
        if (this.paletteIndexLookup == null) {
            if (this.palette.size() == 1 && this.palette.getInt(0) == runtimeId) {
                return 0;
            }
            this.createPaletteIndex(this.palette.size() > 1 ? this.palette.size() : 16);
        }
        int index = this.paletteIndexLookup.get(runtimeId);
        if (index != -1) {
            return index;
        }

        index = this.palette.size();
        BitArrayVersion version = this.bitArray.getVersion();
        if (index > version.getMaxEntryValue()) {
            BitArrayVersion next = version.next();
            if (next != null) {
                this.onResize(next);
            }
        }
        this.palette.add(runtimeId);
        this.paletteIndexLookup.put(runtimeId, index);
        return index;
    }

    public boolean isEmpty() {
        if (this.palette.size() == 1) {
            return true;
        }
        for (int word : this.bitArray.getWords()) {
            if (Integer.toUnsignedLong(word) != 0L) {
                return false;
            }
        }
        return true;
    }

    public PalettedBlockStorage copy() {
        return new PalettedBlockStorage(this);
    }

    public boolean contentEquals(PalettedBlockStorage other) {
        if (this == other) return true;
        if (other == null || !this.palette.equals(other.palette)) return false;
        return Arrays.equals(this.bitArray.getWords(), other.bitArray.getWords());
    }

    boolean sharesBackingWith(PalettedBlockStorage other) {
        return other != null && (this == other || (this.bitArray == other.bitArray && this.palette == other.palette));
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public static byte[] tryWriteData3dBatchNativeToBytes(
            short[] heightMap,
            cn.nukkit.level.format.leveldb.structure.LevelDBChunk chunk,
            int minSectionY,
            int maxSectionY) {
        int secCount = maxSectionY - minSectionY + 1;
        if (heightMap == null || heightMap.length < 256 || chunk == null
                || secCount < 0 || secCount > 32
                || !NukkitNative.isChunkEnabled()) {
            return null;
        }
        NukkitNativeBackend backend = NukkitNative.backend();
        if (backend == null) {
            return null;
        }
        NativeBiomeScratch sc = NATIVE_SCRATCH.get();
        if (sc.inUse) {
            return null;
        }
        sc.inUse = true;
        try {
            int[] desc = sc.batchDesc;
            int[] allWords = sc.batchWords;
            int[] allPal = sc.batchPal;
            int wordsPos = 0;
            int palPos = 0;
            int maxOutBytes = 512;
            PalettedBlockStorage lastStorage = null;

            for (int sectionY = minSectionY, idx = 0; sectionY <= maxSectionY; sectionY++, idx++) {
                int dBase = idx * 5;
                PalettedBlockStorage storage = chunk.getBiomeStorage(sectionY);
                if (storage == null || storage.getClass() != PalettedBlockStorage.class) {
                    return null;
                }
                if (lastStorage != null && storage.sharesBackingWith(lastStorage)) {
                    desc[dBase] = -2;
                    desc[dBase + 1] = 0;
                    desc[dBase + 2] = 0;
                    desc[dBase + 3] = 0;
                    desc[dBase + 4] = 0;
                    maxOutBytes += 1;
                    continue;
                }

                int palLen = storage.palette.size();
                if (palLen <= 0) {
                    return null;
                }
                BitArray ba = storage.bitArray;
                BitArrayVersion ver = palLen <= 1 ? BitArrayVersion.V0 : (ba == null ? null : ba.getVersion());
                if (ver == null) {
                    return null;
                }
                int wOff = wordsPos;
                int wLen = 0;
                if (ver != BitArrayVersion.V0) {
                    Class<?> baCls = ba.getClass();
                    if ((baCls != Pow2BitArray.class && baCls != PaddedBitArray.class) || ba.size() != SIZE) {
                        return null;
                    }
                    int[] w = ba.getWords();
                    wLen = w.length;
                    if (wordsPos + wLen > allWords.length) {
                        allWords = Arrays.copyOf(allWords, Math.max(wordsPos + wLen, allWords.length << 1));
                        sc.batchWords = allWords;
                    }
                    System.arraycopy(w, 0, allWords, wordsPos, wLen);
                    wordsPos += wLen;
                }
                int pOff = palPos;
                if (palPos + palLen > allPal.length) {
                    allPal = Arrays.copyOf(allPal, Math.max(palPos + palLen, allPal.length << 1));
                    sc.batchPal = allPal;
                }
                if (storage.palette instanceof IntArrayList ial) {
                    System.arraycopy(ial.elements(), 0, allPal, palPos, palLen);
                } else {
                    for (int p = 0; p < palLen; p++) {
                        allPal[palPos + p] = storage.palette.getInt(p);
                    }
                }
                palPos += palLen;

                desc[dBase] = storage.getPaletteHeader(ver, true);
                desc[dBase + 1] = wOff;
                desc[dBase + 2] = wLen;
                desc[dBase + 3] = pOff;
                desc[dBase + 4] = palLen;
                maxOutBytes += 1 + (wLen << 2) + (wLen > 0 ? 4 : 0) + (palLen << 2);
                lastStorage = storage;
            }

            byte[] outBuf = sc.outBytes;
            if (outBuf.length < maxOutBytes) {
                outBuf = new byte[Math.max(maxOutBytes, outBuf.length << 1)];
                sc.outBytes = outBuf;
            }
            int written = backend.chunkWriteData3dBatchToArray(
                    heightMap, secCount, desc, allWords, wordsPos, allPal, palPos,
                    outBuf, 0, maxOutBytes);
            if (written < 512 || written > maxOutBytes) {
                return null;
            }
            return Arrays.copyOf(outBuf, written);
        } finally {
            if (sc.batchWords.length > NativeBiomeScratch.MAX_RETAINED_BATCH_WORDS) {
                sc.batchWords = new int[32 * 256];
            }
            if (sc.batchPal.length > NativeBiomeScratch.MAX_RETAINED_CONVERTED) {
                sc.batchPal = new int[32 * 16];
            }
            if (sc.outBytes.length > NativeBiomeScratch.MAX_RETAINED_OUT_BYTES) {
                sc.outBytes = new byte[4096];
            }
            sc.inUse = false;
        }
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public static boolean tryReadData3dBatchNative(
            byte[] data3d,
            int secCount,
            int[] outHeightMap,
            PalettedBlockStorage[] outBiomes) {
        if (data3d == null || data3d.length < 512 || secCount < 0 || secCount > 32
                || outHeightMap == null || outHeightMap.length < 256
                || outBiomes == null || outBiomes.length < secCount
                || !NukkitNative.isChunkEnabled()) {
            return false;
        }
        NukkitNativeBackend backend = NukkitNative.backend();
        if (backend == null) {
            return false;
        }
        NativeBiomeScratch sc = NATIVE_SCRATCH.get();
        if (sc.inUse) {
            return false;
        }
        sc.inUse = true;
        try {
            int maxPossibleWords = Math.max(256, data3d.length >>> 2);
            if (sc.batchWords.length < maxPossibleWords) {
                sc.batchWords = new int[maxPossibleWords];
            }
            if (sc.batchPal.length < maxPossibleWords) {
                sc.batchPal = new int[maxPossibleWords];
            }
            short[] shortHeights = sc.shortHeights;
            int[] desc = sc.batchDesc;
            int[] words = sc.batchWords;
            int[] pal = sc.batchPal;
            int rc = backend.chunkReadData3dBatch(
                    data3d, 0, data3d.length, secCount,
                    shortHeights, desc,
                    words, words.length,
                    pal, pal.length);
            if (rc < 0) {
                return false;
            }
            PalettedBlockStorage lastNonNull = null;
            for (int s = 0; s < secCount; s++) {
                int dBase = s * 5;
                int tag = desc[dBase];
                if (tag == -2) {
                    if (s == 0 || lastNonNull == null) {
                        return false;
                    }
                    outBiomes[s] = lastNonNull.copy();
                } else if (tag == 0) {
                    int singleId = pal[desc[dBase + 3]];
                    PalettedBlockStorage created = createWithDefaultState(BitArrayVersion.V0, singleId);
                    outBiomes[s] = created;
                    lastNonNull = created;
                } else {
                    BitArrayVersion ver = BitArrayVersion.get(tag, true);
                    int wOff = desc[dBase + 1];
                    int wLen = desc[dBase + 2];
                    int pOff = desc[dBase + 3];
                    int pLen = desc[dBase + 4];
                    int[] secWords = Arrays.copyOfRange(words, wOff, wOff + wLen);
                    IntArrayList palList = new IntArrayList(Math.max(16, pLen));
                    palList.addElements(0, pal, pOff, pLen);
                    PalettedBlockStorage created = new PalettedBlockStorage(ver.createPalette(SIZE, secWords), palList);
                    created.externallyOwned = false;
                    outBiomes[s] = created;
                    lastNonNull = created;
                }
            }
            for (int i = 0; i < 256; i++) {
                outHeightMap[i] = shortHeights[i] & 0xFFFF;
            }
            return true;
        } finally {
            if (sc.batchWords.length > NativeBiomeScratch.MAX_RETAINED_BATCH_WORDS) {
                sc.batchWords = new int[32 * 256];
            }
            if (sc.batchPal.length > NativeBiomeScratch.MAX_RETAINED_CONVERTED) {
                sc.batchPal = new int[32 * 16];
            }
            sc.inUse = false;
        }
    }
}
