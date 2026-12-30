package cn.nukkit.level.util;

import cn.nukkit.GameVersion;
import cn.nukkit.Server;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.ChunkException;
import io.netty.buffer.ByteBuf;
import it.unimi.dsi.fastutil.ints.*;
import org.jetbrains.annotations.ApiStatus;

import java.util.Arrays;

public class PalettedBlockStorage {

    protected static final int SIZE = 4096; // 16 * 16 * 16
    private static final int MAX_VAR_INT_BYTES = 5;
    public static final byte COPY_LAST_MARKER = (byte) ((0x7F << 1) | 1);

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
            int[] words = new int[expectedWordSize];
            int i2 = 0;
            for (int i = 0; i < expectedWordSize; ++i) {
                words[i] = byteBuf.readIntLE();
            }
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
        byteBuf.writeByte(this.getPaletteHeader(version, true));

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

    // 网络版调色板使用有符号变长整数，存盘版使用定长小端整数。
    // Network palettes use signed varints where disk palettes use fixed little-endian ints.
    @ApiStatus.Internal
    public static PalettedBlockStorage readFromNetwork(BinaryStream stream) {
        BitArrayVersion version = BitArrayVersion.get(stream.getByte() >> 1, true);
        var storage = new PalettedBlockStorage(version, 0);
        int[] words = storage.bitArray.getWords();
        for (int i = 0; i < words.length; i++) words[i] = stream.getLInt();
        int count = version == BitArrayVersion.V0 ? 1 : stream.getVarInt();
        if (count < 1 || count > version.getMaxEntryValue() + 1) {
            throw new ChunkException("Invalid network palette size: " + count);
        }
        storage.palette.clear();
        for (int i = 0; i < count; i++) storage.palette.add(stream.getVarInt());
        return storage;
    }

    public void writeTo(BinaryStream stream) {
        this.writeTo(stream, id -> id);
    }

    public void writeTo(BinaryStream stream, Int2IntFunction idConvert) {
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

    private void onResize(BitArrayVersion version) {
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
}
