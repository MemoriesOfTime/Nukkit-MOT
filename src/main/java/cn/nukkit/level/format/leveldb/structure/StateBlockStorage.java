package cn.nukkit.level.format.leveldb.structure;

import cn.nukkit.GameVersion;
import cn.nukkit.Nukkit;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.BlockPalette;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.anvil.util.BlockStorage;
import cn.nukkit.level.format.anvil.util.NibbleArray;
import cn.nukkit.level.format.leveldb.BlockStateMapping;
import cn.nukkit.level.format.leveldb.updater.BlockStateUpdaterVanilla;
import cn.nukkit.level.util.*;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.Hash;
import cn.nukkit.utils.ThreadCache;
import cn.nukkit.utils.nativeaccel.NativeWorldMirror;
import cn.nukkit.utils.nativeaccel.NukkitNative;
import cn.nukkit.utils.nativeaccel.NukkitNativeBackend;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufInputStream;
import io.netty.buffer.ByteBufOutputStream;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.extern.log4j.Log4j2;
import org.cloudburstmc.nbt.*;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.StampedLock;

import static cn.nukkit.level.format.leveldb.LevelDBConstants.SUB_CHUNK_SIZE;

@Log4j2
public class StateBlockStorage {

    /**
     * PocketMine-MP writes this private key into every block state it stores. Vanilla palettes
     * do not contain it and states are matched as whole NBT maps, so a world saved by PMMP
     * matches nothing at all - down to minecraft:air - and loads as solid info_update.
     * Dropping the key here keeps everything downstream working with plain vanilla states.
     */
    private static final String PMMP_DATA_VERSION = "PMMPDataVersion";

    private static final int SECTION_SIZE = 16 * 16 * 16;
    private static final int MAX_VAR_INT_BYTES = 5;
    private static final int MAX_CACHED_PALETTE_ENTRIES = 512;
    private static final int LINEAR_PALETTE_LOOKUP_LIMIT = 8;

    private static final ThreadLocal<NetworkScratch> NETWORK_SCRATCH = new ThreadLocal<>();

    private static NetworkScratch acquireScratch() {
        NetworkScratch scratch = NETWORK_SCRATCH.get();
        if (scratch != null) {
            NETWORK_SCRATCH.set(null);
            return scratch;
        }
        return new NetworkScratch();
    }

    private static void releaseScratch(NetworkScratch scratch) {
        if (scratch.retainable() && NETWORK_SCRATCH.get() == null) {
            NETWORK_SCRATCH.set(scratch);
        }
    }

    private static final class NetworkScratch {
        int[] networkIds = new int[32];
        int[] networkIndex = new int[32];
        int[] networkPalette = new int[32];
        byte[] xrayFlags = new byte[32];
        Int2IntOpenHashMap paletteLookup;

        byte[] ensureXrayFlags(int size) {
            if (xrayFlags.length < size) {
                xrayFlags = new byte[Math.max(size, xrayFlags.length << 1)];
            }
            return xrayFlags;
        }

        int[] ensureIds(int size) {
            if (networkIds.length < size) {
                networkIds = new int[Math.max(size, networkIds.length << 1)];
            }
            return networkIds;
        }

        int[] ensureIndex(int size) {
            if (networkIndex.length < size) {
                networkIndex = new int[Math.max(size, networkIndex.length << 1)];
            }
            Arrays.fill(networkIndex, 0, size, -1);
            return networkIndex;
        }

        int[] ensurePalette(int size) {
            if (networkPalette.length < size) {
                networkPalette = new int[Math.max(size, networkPalette.length << 1)];
            }
            return networkPalette;
        }

        Int2IntOpenHashMap lookup() {
            if (paletteLookup == null) {
                paletteLookup = new Int2IntOpenHashMap(32);
                paletteLookup.defaultReturnValue(-1);
            } else {
                paletteLookup.clear();
            }
            return paletteLookup;
        }

        boolean retainable() {
            return networkIds.length <= MAX_CACHED_PALETTE_ENTRIES
                    && networkIndex.length <= MAX_CACHED_PALETTE_ENTRIES
                    && networkPalette.length <= MAX_CACHED_PALETTE_ENTRIES + 1
                    && (paletteLookup == null || paletteLookup.size() <= MAX_CACHED_PALETTE_ENTRIES);
        }
    }

    // No chunk/provider references. Limit retained serialized bytes across all loaded sections/versions.
    private static final Cache<Long, NetworkEntry> NETWORK_BYTES = Caffeine.newBuilder()
            .maximumWeight(Math.min(32L << 20, Runtime.getRuntime().maxMemory() / 64))
            .weigher((Long key, NetworkEntry entry) -> entry.weight())
            .expireAfterAccess(1, TimeUnit.MINUTES)
            .build();

    private List<BlockStateSnapshot> palette;
    private BitArray bitArray;
    private volatile boolean shared;
    // Snapshot acknowledgements must also notice public storage mutations that bypass section setters.

    /**
     * 单元与调色板的发布锁:写独占,读乐观,仅观测到并发写时退化为共享读。
     * <p>
     * Publication lock for cells and palette: exclusive writes, optimistic reads that fall
     * back to the shared lock only when a writer was observed.
     */
    private final StampedLock cellsLock = new StampedLock();

    /**
     * Bumped by every change of the stored states. Whoever read cells together with a version knows
     * they still hold while {@link #getVersion()} returns the same value.
     */
    private volatile int version;
    private boolean networkCacheable = true;

    //用于兼容1.13以下版本
    private byte[] blockIds;
    private NibbleArray blockData;

    public StateBlockStorage() {
        // A fresh layer contains only air: allocate cell words on its first mutation.
        this(BitArrayVersion.V0);
    }

    public StateBlockStorage(BitArrayVersion version) {
        this.bitArray = version.createPalette();
        this.palette = new ObjectArrayList<>(16);
        this.palette.add(BlockStateMapping.get().getState(0, 0));

        this.blockIds = null;
        this.blockData = null;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public static StateBlockStorage createFilled(BlockStateSnapshot singleState) {
        StateBlockStorage s = new StateBlockStorage(BitArrayVersion.V0);
        s.palette.clear();
        s.palette.add(singleState);
        s.bitArray.set(0, 0);
        return s;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public static StateBlockStorage createGeneratedOwned(
            BitArray ownedArray,
            BlockStateSnapshot s0,
            BlockStateSnapshot s1,
            BlockStateSnapshot s2OrNull) {
        StateBlockStorage s = new StateBlockStorage(BitArrayVersion.V0);
        s.bitArray = ownedArray;
        s.palette.clear();
        s.palette.add(s0);
        s.palette.add(s1);
        if (s2OrNull != null) {
            s.palette.add(s2OrNull);
        }
        return s;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public static StateBlockStorage createGeneratedOwnedFromIds(
            int bitsPerEntry,
            int[] srcWords, int wordsOff, int wordsLen,
            int[] blockIds, int palOff, int palLen,
            BlockStateMapping mapping) {
        if (bitsPerEntry == 0 || palLen <= 1) {
            int singleId = palLen > 0 ? blockIds[palOff] : BlockID.AIR;
            return singleId == BlockID.AIR
                    ? new StateBlockStorage()
                    : createFilled(mapping.getState(singleId, 0));
        }
        BitArrayVersion ver = BitArrayVersion.get(bitsPerEntry, true);
        BitArray arr = ver.createPalette(SECTION_SIZE);
        System.arraycopy(srcWords, wordsOff, arr.getWords(), 0, wordsLen);
        ObjectArrayList<BlockStateSnapshot> pal = new ObjectArrayList<>(Math.max(4, palLen));
        for (int i = 0; i < palLen; i++) {
            pal.add(mapping.getState(blockIds[palOff + i], 0));
        }
        StateBlockStorage storage = new StateBlockStorage(arr, pal, null, null);
        storage.networkCacheable = true;
        return storage;
    }

    private static final ThreadLocal<int[]> TL_SAFE_NATIVE_WORDS_2048 =
            ThreadLocal.withInitial(() -> new int[2048]);

    @org.jetbrains.annotations.ApiStatus.Internal
    public boolean tryUnpackCanonicalBlastResistances(
            double[] outRes4096, double[] palScratch256, double airSentinel) {
        long stamp = this.cellsLock.tryOptimisticRead();
        if (stamp != 0L) {
            try {
                boolean ok = this.unpackCanonicalBlastResistancesBody(
                        outRes4096, palScratch256, airSentinel, true, stamp);
                if (this.cellsLock.validate(stamp)) {
                    return ok;
                }
            } catch (IndexOutOfBoundsException | NullPointerException | java.util.ConcurrentModificationException ignored) {
                // Retry under shared read lock below.
            }
        }
        long rStamp = this.cellsLock.readLock();
        try {
            return this.unpackCanonicalBlastResistancesBody(
                    outRes4096, palScratch256, airSentinel, false, rStamp);
        } finally {
            this.cellsLock.unlockRead(rStamp);
        }
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public boolean exportFullBlockIdsYxz(int[] dstYxz, int dstOffset, int[] palScratch) {
        long stamp = this.cellsLock.tryOptimisticRead();
        if (stamp != 0L) {
            try {
                boolean ok = this.exportFullBlockIdsYxzBody(dstYxz, dstOffset, palScratch);
                if (this.cellsLock.validate(stamp)) {
                    return ok;
                }
            } catch (IndexOutOfBoundsException | NullPointerException | java.util.ConcurrentModificationException ignored) {
                // Retry under shared read lock below.
            }
        }
        long rStamp = this.cellsLock.readLock();
        try {
            return this.exportFullBlockIdsYxzBody(dstYxz, dstOffset, palScratch);
        } finally {
            this.cellsLock.unlockRead(rStamp);
        }
    }

    private boolean exportFullBlockIdsYxzBody(int[] dstYxz, int dstOffset, int[] palScratch) {
        List<BlockStateSnapshot> pal = this.palette;
        if (pal == null || pal.isEmpty()) {
            Arrays.fill(dstYxz, dstOffset, dstOffset + SECTION_SIZE, 0);
            return true;
        }
        int palSize = pal.size();
        if (palSize == 1) {
            BlockStateSnapshot s0 = pal.get(0);
            if (s0 == null) {
                return false;
            }
            int full0 = ((s0.getLegacyId() << Block.DATA_BITS) | s0.getLegacyData()) & 0x00FF_FFFF;
            Arrays.fill(dstYxz, dstOffset, dstOffset + SECTION_SIZE, full0);
            return true;
        }
        if (palSize > palScratch.length) {
            return false;
        }
        for (int i = 0; i < palSize; i++) {
            BlockStateSnapshot s = pal.get(i);
            if (s == null) {
                return false;
            }
            palScratch[i] = ((s.getLegacyId() << Block.DATA_BITS) | s.getLegacyData()) & 0x00FF_FFFF;
        }
        BitArray ba = this.bitArray;
        if (ba == null) {
            return false;
        }
        BitArrayVersion ver = ba.getVersion();
        int[] words = ba.getWords();
        if (ver == BitArrayVersion.V0 || words == null || words.length == 0) {
            Arrays.fill(dstYxz, dstOffset, dstOffset + SECTION_SIZE, palScratch[0]);
            return true;
        }
        if (ver == BitArrayVersion.V1 && words.length >= 128) {
            for (int col = 0; col < 256; col++) {
                int w = (words[col >> 1] >>> ((col & 1) << 4)) & 0xFFFF;
                int outCol = dstOffset + col;
                for (int ly = 0; ly < 16; ly++) {
                    dstYxz[outCol + (ly << 8)] = palScratch[(w >>> ly) & 1];
                }
            }
            return true;
        }
        if (ver == BitArrayVersion.V2 && words.length >= 256) {
            for (int col = 0; col < 256; col++) {
                int w = words[col];
                int outCol = dstOffset + col;
                for (int ly = 0; ly < 16; ly++) {
                    int slot = (w >>> (ly << 1)) & 3;
                    if (slot >= palSize) return false;
                    dstYxz[outCol + (ly << 8)] = palScratch[slot];
                }
            }
            return true;
        }
        if (ver == BitArrayVersion.V4 && words.length >= 512) {
            for (int col = 0; col < 256; col++) {
                int w0 = words[col << 1];
                int w1 = words[(col << 1) | 1];
                int outCol = dstOffset + col;
                for (int ly = 0; ly < 8; ly++) {
                    int s0 = (w0 >>> (ly << 2)) & 15;
                    int s1 = (w1 >>> (ly << 2)) & 15;
                    if (s0 >= palSize || s1 >= palSize) return false;
                    dstYxz[outCol + (ly << 8)] = palScratch[s0];
                    dstYxz[outCol + ((ly + 8) << 8)] = palScratch[s1];
                }
            }
            return true;
        }
        for (int col = 0; col < 256; col++) {
            int cellBase = col << 4;
            int outCol = dstOffset + col;
            for (int ly = 0; ly < 16; ly++) {
                int slot = ba.get(cellBase | ly);
                if (slot < 0 || slot >= palSize) return false;
                dstYxz[outCol + (ly << 8)] = palScratch[slot];
            }
        }
        return true;
    }

    private boolean unpackCanonicalBlastResistancesBody(
            double[] outRes4096, double[] palScratch256, double airSentinel,
            boolean snapshotWordsForNative, long stamp) {
        List<BlockStateSnapshot> pal = this.palette;
        BitArray cells = this.bitArray;
        if (pal == null || cells == null || cells.size() != SECTION_SIZE) {
            return false;
        }
        int palSize = pal.size();
        if (palSize <= 0 || palSize > palScratch256.length) {
            return false;
        }
        for (int i = 0; i < palSize; i++) {
            BlockStateSnapshot snap = pal.get(i);
            if (snap == null || snap.isCustom()) {
                return false;
            }
            int id = snap.getLegacyId();
            if (id == BlockID.AIR) {
                palScratch256[i] = airSentinel;
            } else {
                double r = Block.canonicalBlastResistance(id, snap.getLegacyData());
                if (Double.isNaN(r) || !Double.isFinite(r) || r < 0d) {
                    return false;
                }
                palScratch256[i] = r;
            }
        }
        BitArrayVersion ver = cells.getVersion();
        if (ver == BitArrayVersion.V0 || cells.getClass() == SingletonBitArray.class) {
            int idx0 = cells.get(0);
            if (idx0 < 0 || idx0 >= palSize) {
                return false;
            }
            Arrays.fill(outRes4096, 0, SECTION_SIZE, palScratch256[idx0]);
            return true;
        }
        Class<?> baCls = cells.getClass();
        if (baCls != Pow2BitArray.class && baCls != PaddedBitArray.class) {
            return false;
        }
        int[] words = cells.getWords();
        if (ver == BitArrayVersion.V1 && palSize >= 2 && words.length >= 128) {
            boolean allOnes = true;
            for (int w = 0; w < 128; w++) {
                if (words[w] != -1) {
                    allOnes = false;
                    break;
                }
            }
            if (allOnes) {
                Arrays.fill(outRes4096, 0, SECTION_SIZE, palScratch256[1]);
                return true;
            }
        }
        NukkitNativeBackend backend = NukkitNative.backend();
        if (backend != null && (NukkitNative.isChunkEnabled() || NukkitNative.isExplosionEnabled())) {
            int wLen = words.length;
            int[] nativeWords = words;
            if (snapshotWordsForNative) {
                if (wLen > 2048) {
                    return false;
                }
                nativeWords = TL_SAFE_NATIVE_WORDS_2048.get();
                System.arraycopy(words, 0, nativeWords, 0, wLen);
                if (!this.cellsLock.validate(stamp)) {
                    return false;
                }
            }
            int rc = backend.chunkUnpackBlastResistances(
                    nativeWords, wLen, ver.getId(), palScratch256, palSize, outRes4096);
            if (rc == 0) {
                return true;
            }
            if (rc == -2) {
                return false;
            }
        }
        for (int i = 0; i < SECTION_SIZE; i++) {
            int slot = cells.get(i);
            if (slot < 0 || slot >= palSize) {
                return false;
            }
            outRes4096[i] = palScratch256[slot];
        }
        return true;
    }

    protected StateBlockStorage(BitArray bitArray, List<BlockStateSnapshot> palette, byte[] blockIds, NibbleArray blockData) {
        // Protected callers retain access to these arrays/lists; their edits have no version callback.
        this.networkCacheable = false;
        this.palette = palette;
        this.bitArray = bitArray;
        this.blockIds = blockIds;
        this.blockData = blockData;
    }

    private static int getPaletteHeader(BitArrayVersion version, boolean runtime) {
        return (version.getId() << 1) | (runtime ? 1 : 0);
    }

    public void writeToStorage(ByteBuf byteBuf) {
        int paletteSize = this.palette.size();
        BitArrayVersion version = paletteSize <= 1 ? BitArrayVersion.V0 : bitArray.getVersion();
        int header = getPaletteHeader(version, false);
        if (NukkitNative.isChunkEnabled() && byteBuf != null && paletteSize > 0) {
            NukkitNativeBackend backend = NukkitNative.backend();
            if (backend != null) {
                boolean writePalHdr = version != BitArrayVersion.V0;
                int[] words = writePalHdr ? bitArray.getWords() : null;
                int wordsLen = writePalHdr ? words.length : 0;
                int palBytes = 0;
                boolean canFastWrite = true;
                for (int i = 0; i < paletteSize; i++) {
                    byte[] enc = this.palette.get(i).getEncodedVanillaStateLE();
                    if (enc == null) {
                        canFastWrite = false;
                        break;
                    }
                    palBytes += enc.length;
                }
                if (canFastWrite) {
                    int prefixBytes = 1 + (wordsLen << 2) + (writePalHdr ? 4 : 0);
                    byteBuf.ensureWritable(prefixBytes + palBytes);
                    int wIdx = byteBuf.writerIndex();
                    int written = -1;
                    if (byteBuf.hasMemoryAddress() && byteBuf.nioBufferCount() == 1) {
                        written = backend.chunkWriteStorageWordsToAddress(
                                header, words, wordsLen, writePalHdr, paletteSize,
                                null, 0, byteBuf.memoryAddress() + wIdx, prefixBytes);
                    } else if (byteBuf.hasArray()) {
                        written = backend.chunkWriteStorageWordsToArray(
                                header, words, wordsLen, writePalHdr, paletteSize,
                                null, 0, byteBuf.array(), byteBuf.arrayOffset() + wIdx, prefixBytes);
                    }
                    if (written == prefixBytes) {
                        byteBuf.writerIndex(wIdx + prefixBytes);
                        for (int i = 0; i < paletteSize; i++) {
                            byteBuf.writeBytes(this.palette.get(i).getEncodedVanillaStateLE());
                        }
                        return;
                    }
                }
            }
        }
        byteBuf.writeByte(header);

        if (version != BitArrayVersion.V0) {
            for (int word : bitArray.getWords()) {
                byteBuf.writeIntLE(word);
            }

            byteBuf.writeIntLE(paletteSize);
        }

        NBTOutputStream outputStream = null;
        try {
            for (int i = 0; i < paletteSize; i++) {
                BlockStateSnapshot state = this.palette.get(i);
                byte[] cached = state.getEncodedVanillaStateLE();
                if (cached != null) {
                    byteBuf.writeBytes(cached);
                } else {
                    if (outputStream == null) {
                        outputStream = NbtUtils.createWriterLE(new ByteBufOutputStream(byteBuf));
                    }
                    outputStream.writeTag(state.getVanillaState());
                }
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            if (outputStream != null) {
                try {
                    outputStream.close();
                } catch (IOException e) {
                    log.error("Failed to close NBT stream", e);
                }
            }
        }
    }

    public synchronized void readFromStorage(ByteBuf buffer, ChunkBuilder chunkBuilder) {
        long stamp = this.cellsLock.writeLock();
        try {
            this.readFromStorageLocked(buffer, chunkBuilder);
        } finally {
            this.cellsLock.unlockWrite(stamp);
        }
    }

    private void readFromStorageLocked(ByteBuf buffer, ChunkBuilder chunkBuilder) {
        this.version++;
        short header = buffer.readUnsignedByte();

        if (header == -1) {
            return;
        }

        this.ensureWritable();
        this.palette.clear();
        this.version++;

        BitArrayVersion version = BitArrayVersion.get(header >> 1, true);

        int paletteSize = 1;
        if (version == BitArrayVersion.V0) {
            this.bitArray = version.createPalette(SUB_CHUNK_SIZE, null);
        } else {
            int expectedWordSize = version.getWordsForSize(SUB_CHUNK_SIZE);
            int[] words = readWordsLE(buffer, expectedWordSize);
            paletteSize = buffer.readIntLE();
            this.bitArray = version.createPalette(SUB_CHUNK_SIZE, words);
        }

        if (version.getMaxEntryValue() < paletteSize - 1) {
            throw new IllegalArgumentException(
                    chunkBuilder.debugString() + " Palette (version " + version.name() + ") is too large. Max size " + version.getMaxEntryValue() + ". Actual size " + paletteSize
            );
        }

        NBTInputStream inputStream = null;
        try {
            inputStream = NbtUtils.createReaderLE(new ByteBufInputStream(buffer));
            for (int i = 0; i < paletteSize; ++i) {
                try {
                    NbtMap state = (NbtMap) inputStream.readTag();
                    if (state.containsKey(PMMP_DATA_VERSION)) {
                        NbtMapBuilder withoutForeignKeys = state.toBuilder();
                        withoutForeignKeys.remove(PMMP_DATA_VERSION);
                        state = withoutForeignKeys.build();
                    }
                    //noinspection ResultOfMethodCallIgnored
                    state.hashCode(); // cache hashCode

                    BlockStateSnapshot blockState = BlockStateMapping.get().getStateUnsafe(state);
                    if (blockState == null) {
                        // 磁盘状态缺 1.26.50 corner/connection 键 => 区块发送前需按邻居重算连接位
                        // Serialized state lacks 1.26.50 corner/connection keys => recompute from neighbours before sending
                        if (BlockStateUpdaterVanilla.needsConnectionRecompute(state)) {
                            chunkBuilder.needsLegacyConnectionFix();
                        }
                        NbtMap updatedState = BlockStateMapping.get().updateVanillaState(state);
                        blockState = BlockStateMapping.get().getUpdatedOrCustom(state, updatedState);
                        if (!blockState.isCustom()) {
                            if (Nukkit.DEBUG > 1) {
                                log.info("[{}] Updated unmapped block state: {} => {}", chunkBuilder.debugString(), state, blockState.getVanillaState());
                            }
                            chunkBuilder.dirty();
                        }

                        if (Nukkit.DEBUG > 1 && blockState.getRuntimeId() == BlockStateMapping.get().getDefaultRuntimeId()) {
                            log.info("[{}] Chunk contains unknown block {}  => {}", chunkBuilder.debugString(), state, updatedState);
                        }
                    } else if (BlockStateUpdaterVanilla.needsBorderConnectionRecompute(state)) {
                        chunkBuilder.needsLegacyConnectionFix();
                    }

                    if (Nukkit.DEBUG > 1 && this.palette.contains(blockState)) {
                        log.info("[{}] Palette contains block state twice: {}", chunkBuilder.debugString(), state);
                    }
                    this.palette.add(blockState);
                } catch (Exception e) {
                    log.error("[{}] Unable to deserialize chunk block state", chunkBuilder.debugString(), e);
                }
            }
        } finally {
            // Invalidate observations made while the previous palette was still being replaced.
            this.version++;
            try {
                if (inputStream != null) {
                    inputStream.close();
                }
            } catch (Exception e) {
                log.error("Failed to close NBT stream", e);
            }
        }
    }

    public BlockStateSnapshot getBlockState(int index) {
        // 乐观读:无竞争时零锁开销,只有读到 grow/compress/readFromStorage 重塑的中间态才加锁重读。
        // Optimistic read: no locking when uncontended; a mid-rebuild state from grow/compress/
        // readFromStorage re-reads under the lock.
        long stamp = this.cellsLock.tryOptimisticRead();
        try {
            List<BlockStateSnapshot> palette = this.palette;
            BitArray cells = this.bitArray;
            int paletteIndex;
            if (cells instanceof Pow2BitArray pow2) {
                paletteIndex = pow2.get(index);
            } else if (cells instanceof PaddedBitArray padded) {
                paletteIndex = padded.get(index);
            } else {
                paletteIndex = cells.get(index);
            }
            if (paletteIndex >= 0 && paletteIndex < palette.size()) {
                BlockStateSnapshot snapshot = palette.get(paletteIndex);
                if (snapshot != null && this.cellsLock.validate(stamp)) {
                    return snapshot;
                }
            }
        } catch (IndexOutOfBoundsException ignored) {
            // A rebuild shrank the palette under this read; the locked path reports any real error.
        }
        return this.getBlockStateLocked(index);
    }

    private BlockStateSnapshot getBlockStateLocked(int index) {
        long stamp = this.cellsLock.readLock();
        try {
            return this.palette.get(this.bitArray.get(index));
        } finally {
            this.cellsLock.unlockRead(stamp);
        }
    }

    /** Null leaves a contended, borrowed or virtual column to the scalar block reader. */
    @javax.annotation.Nullable
    Boolean tryHasNonAirInColumn(int x, int z, int low, int high) {
        if (getClass() != StateBlockStorage.class || !this.networkCacheable) {
            return null;
        }
        long stamp = this.cellsLock.tryOptimisticRead();
        if (stamp == 0L) {
            return null;
        }
        boolean found = false;
        try {
            List<BlockStateSnapshot> states = this.palette;
            BitArray cells = this.bitArray;
            int base = (x << 8) | (z << 4);
            for (int y = high; y >= low; y--) {
                BlockStateSnapshot state = states.get(cells.get(base | y));
                if (state == null || state.getClass() != BlockStateSnapshot.class) {
                    return null;
                }
                if (state.getLegacyId() != BlockID.AIR) {
                    found = true;
                    break;
                }
            }
        } catch (IndexOutOfBoundsException ignored) {
            // A concurrent palette rebuild needs the normal read and diagnostic path.
            return null;
        }
        return this.cellsLock.validate(stamp) ? Boolean.valueOf(found) : null;
    }

    public BlockStateSnapshot getBlockState(int x, int y, int z) {
        return this.getBlockState(elementIndex(x, y, z));
    }

    /**
     * 调色板是否可能含指定 legacy id，已替换的条目可能残留。
     * <p>
     * Whether the palette may hold {@code legacyId}; replaced entries can linger.
     */
    public boolean paletteMayContain(int legacyId) {
        long stamp = this.cellsLock.readLock();
        try {
            List<BlockStateSnapshot> palette = this.palette;
            for (int i = 0, size = palette.size(); i < size; i++) {
                BlockStateSnapshot state = palette.get(i);
                if (state != null && state.getLegacyId() == legacyId) {
                    return true;
                }
            }
            return false;
        } finally {
            this.cellsLock.unlockRead(stamp);
        }
    }

    public int get(int index) {
        long stamp = this.cellsLock.tryOptimisticRead();
        try {
            List<BlockStateSnapshot> palette = this.palette;
            BitArray cells = this.bitArray;
            int paletteIndex;
            if (cells instanceof Pow2BitArray pow2) {
                paletteIndex = pow2.get(index);
            } else if (cells instanceof PaddedBitArray padded) {
                paletteIndex = padded.get(index);
            } else {
                paletteIndex = cells.get(index);
            }
            if (paletteIndex >= 0 && paletteIndex < palette.size()) {
                BlockStateSnapshot snapshot = palette.get(paletteIndex);
                if (snapshot != null) {
                    int legacyId = snapshot.getLegacyId();
                    int legacyData = snapshot.getLegacyData();
                    if (this.cellsLock.validate(stamp)) {
                        return legacyId << Block.DATA_BITS | legacyData;
                    }
                }
            }
        } catch (IndexOutOfBoundsException ignored) {
            // A rebuild shrank the palette under this read; the locked path reports any real error.
        }
        return this.getLocked(index);
    }

    private int getLocked(int index) {
        long stamp = this.cellsLock.readLock();
        try {
            BlockStateSnapshot snapshot = this.palette.get(this.bitArray.get(index));
            return snapshot.getLegacyId() << Block.DATA_BITS | snapshot.getLegacyData();
        } finally {
            this.cellsLock.unlockRead(stamp);
        }
    }

    public int get(int x, int y, int z) {
        return this.get(elementIndex(x, y, z));
    }

    public int get(BlockVector3 pos) {
        return this.get(elementIndex(pos.x, pos.y, pos.z));
    }

    public synchronized void set(int index, BlockStateSnapshot value) {
        long stamp = this.cellsLock.writeLock();
        try {
            this.ensureWritable();
            int paletteIndex = this.getOrAdd(value);
            this.bitArray.set(index, paletteIndex);
            if(this.blockIds != null && this.blockData != null) {
                this.blockIds[index] = (byte) (value.getLegacyId() & 0xff);
                this.blockData.set(index, (byte) (value.getLegacyData() & 0xf));
            }
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unable to set value: " + value + ", palette: " + palette, e);
        } finally {
            this.version++;
            this.cellsLock.unlockWrite(stamp);
        }
    }

    /** See {@link #version}. */
    public int getVersion() {
        return this.version;
    }

    public void set(int x, int y, int z, BlockStateSnapshot value) {
        this.set(elementIndex(x, y, z), value);
    }

    public void set(int x, int y, int z, int value) {
        this.set(elementIndex(x, y, z), BlockStateMapping.get().getBlockStateFromFullId(value));
    }

    public void set(BlockVector3 pos, int value) {
        this.set(elementIndex(pos.x, pos.y, pos.z), BlockStateMapping.get().getBlockStateFromFullId(value));
    }

    @Deprecated
    public void writeTo(int protocol, BinaryStream stream, boolean antiXray) {
        this.writeTo(GameVersion.byProtocol(protocol, Server.getInstance().onlyNetEaseMode), stream, antiXray);
    }

    public synchronized void writeTo(GameVersion protocol, BinaryStream stream, boolean antiXray) {
        // No upper protocol bound: from v1_16_100 on the layer bytes depend on the protocol only through the
        // block palette, the hash-ID mode and the network ids, and all three are part of the cache key below.
        // A future protocol that changes the layer encoding itself must add its own key component.
        if (!this.networkCacheable || getClass() != StateBlockStorage.class || protocol.getProtocol() < ProtocolInfo.v1_20_0_23
                || (antiXray && NukkitNative.isChunkEnabled() && NukkitNative.isAntiXray3dEnabled())) {
            this.writeToUncached(protocol, stream, antiXray);
            return;
        }
        BlockPalette blockPalette = GlobalBlockPalette.getPaletteByProtocol(protocol);
        long paletteVersion = blockPalette.getNetworkVersion();
        if (blockPalette.getClass() != BlockPalette.class || paletteVersion < 0) {
            this.writeToUncached(protocol, stream, antiXray);
            return;
        }
        int paletteSize = this.palette.size();
        GameVersion mappingVersion = BlockStateMapping.get().getVersion();
        for (int i = 0; i < paletteSize; i++) {
            BlockStateSnapshot state = this.palette.get(i);
            // Foreign-version snapshots may resolve legacy IDs through a replaceable live mapper on every read.
            // Null entries keep the lazy per-cell read of the uncoded path instead of failing the id precompute.
            if (state == null || state.getClass() != BlockStateSnapshot.class
                    || state.getVersion() != mappingVersion) {
                this.writeToUncached(protocol, stream, antiXray);
                return;
            }
        }
        boolean useHash = GlobalBlockPalette.shouldUseHashedBlockNetworkIds(protocol);
        NetworkScratch scratch = acquireScratch();
        try {
            int[] networkIds = scratch.ensureIds(paletteSize);
            for (int i = 0; i < paletteSize; i++) {
                BlockStateSnapshot state = this.palette.get(i);
                networkIds[i] = networkId(blockPalette, useHash, antiXray, state);
            }
            BitArrayVersion cellsVersion = this.bitArray.getVersion();
            int[] cells = this.bitArray.getWords();
            // V0 keeps its only index in SingletonBitArray.value while getWords() stays empty.
            boolean singleton = cellsVersion == BitArrayVersion.V0;
            int singletonIndex = singleton ? this.bitArray.get(0) : 0;
            // 内容寻址:cells 词表(或 V0 单值)加逐调色板项网络 ID 完全决定编码字节,与对象身份无关;
            // 命中以逐词比对确认,指纹碰撞不可能误命中。
            // <p>
            // Content addressing: the cell words (or V0 singleton) plus per-entry network ids fully
            // determine the encoded bytes; every hit is confirmed word-by-word, so a collision never mis-hits.
            Long fingerprint = contentFingerprint(cellsVersion, singletonIndex, cells, networkIds, paletteSize,
                    blockPalette, paletteVersion, useHash);
            NetworkEntry entry = NETWORK_BYTES.getIfPresent(fingerprint);
            if (entry == null) {
                // Caffeine's atomic load coalesces concurrent cold requests from independent async copies.
                entry = NETWORK_BYTES.get(fingerprint, ignored -> {
                    BinaryStream encoded = ThreadCache.acquireBinaryStream();
                    try {
                        this.writeToUncached(protocol, encoded, antiXray, blockPalette, useHash, networkIds, paletteSize, scratch);
                        return new NetworkEntry(cellsVersion, singletonIndex, cells, networkIds, paletteSize,
                                encoded.getBuffer(), blockPalette, paletteVersion, useHash);
                    } finally {
                        ThreadCache.releaseBinaryStream(encoded);
                    }
                });
            }
            if (blockPalette.getNetworkVersion() != paletteVersion
                    || GlobalBlockPalette.shouldUseHashedBlockNetworkIds(protocol) != useHash
                    || !entry.matches(cellsVersion, singletonIndex, cells, networkIds, paletteSize,
                    blockPalette, paletteVersion, useHash)) {
                NETWORK_BYTES.invalidate(fingerprint);
                this.writeToUncached(protocol, stream, antiXray, blockPalette, useHash, null, 0, scratch);
                return;
            }
            stream.put(entry.bytes);
        } finally {
            releaseScratch(scratch);
        }
    }

    private void writeToUncached(GameVersion protocol, BinaryStream stream, boolean antiXray) {
        BlockPalette blockPalette = protocol.getProtocol() >= ProtocolInfo.v1_16_100
                ? GlobalBlockPalette.getPaletteByProtocol(protocol) : null;
        boolean useHash = protocol.getProtocol() >= ProtocolInfo.v1_16_100
                && GlobalBlockPalette.shouldUseHashedBlockNetworkIds(protocol);
        NetworkScratch scratch = acquireScratch();
        try {
            this.writeToUncached(protocol, stream, antiXray, blockPalette, useHash, null, 0, scratch);
        } finally {
            releaseScratch(scratch);
        }
    }

    private void writeToUncached(GameVersion protocol, BinaryStream stream, boolean antiXray,
                                 BlockPalette blockPalette, boolean useHash, int[] networkIds,
                                 int networkIdCount, NetworkScratch scratch) {
        if (protocol.getProtocol() >= ProtocolInfo.v1_16_100 && getClass() == StateBlockStorage.class) {
            writeSizedNetworkPalette(stream, antiXray, blockPalette, useHash, networkIds, networkIdCount, scratch);
            return;
        }
        PalettedBlockStorage palettedBlockStorage = protocol.getProtocol() >= ProtocolInfo.v1_16_100
                ? PalettedBlockStorage.createWithDefaultState(useHash ? blockPalette.getHashId(0, 0) : blockPalette.getRuntimeId(0, 0))
                : PalettedBlockStorage.createFromBlockPalette(protocol);

        // Resolve the palette and network-ID format once per section, as in anvil BlockStorage.
        // Older protocols still need GlobalBlockPalette's legacy runtime-ID tables.
        if (protocol.getProtocol() >= ProtocolInfo.v1_16_100) {
            // A section holds 4096 cells but only a handful of states. Translate each palette entry once, when
            // a cell first uses it, instead of looking the state up in the protocol palette for every cell.
            // Cells are still fed to the network storage one by one in the same order with the same ids, so
            // the encoded section is byte for byte what the per-cell lookup produced, for every protocol.
            // The network palette index a cell gets depends only on its state and on which states came first,
            // so it is resolved once per storage palette entry as well; -1 marks an entry not met yet.
            int paletteSize = this.palette.size();
            int[] networkIndex = scratch.ensureIndex(paletteSize);
            for (int i = 0; i < SECTION_SIZE; i++) {
                int local = this.bitArray.get(i);
                if (local >= 0 && local < paletteSize) {
                    int known = networkIndex[local];
                    if (known >= 0) {
                        palettedBlockStorage.setPaletteIndex(i, known);
                    } else {
                        BlockStateSnapshot snapshot = this.palette.get(local);
                        int networkId = networkIds != null && local < networkIdCount ? networkIds[local]
                                : networkId(blockPalette, useHash, antiXray, snapshot);
                        networkIndex[local] = palettedBlockStorage.setBlockReturningIndex(i, networkId);
                    }
                } else {
                    // Out of the palette: keep the per-cell read, including the exception it throws.
                    palettedBlockStorage.setBlock(i, networkId(blockPalette, useHash, antiXray, get(i)));
                }
            }
        } else {
            for (int i = 0; i < SECTION_SIZE; i++) {
                int fullId = get(i);
                int id = fullId >> Block.DATA_BITS;
                int meta = fullId & Block.DATA_MASK;
                if (antiXray && id < Block.MAX_BLOCK_ID && Level.xrayableBlocks[id]) {
                    id = Block.STONE;
                    meta = 0;
                }
                palettedBlockStorage.setBlock(i, GlobalBlockPalette.getOrCreateRuntimeId(protocol, id, meta));
            }
        }

        palettedBlockStorage.writeTo(stream);
    }

    private static int networkId(BlockPalette blockPalette, boolean useHash, boolean antiXray, BlockStateSnapshot snapshot) {
        int fullId = snapshot.getLegacyId() << Block.DATA_BITS | snapshot.getLegacyData();
        int id = fullId >> Block.DATA_BITS;
        if (antiXray && id >= 0 && id < Block.MAX_BLOCK_ID && Level.xrayableBlocks[id]) {
            return networkId(blockPalette, useHash, true, Block.STONE << Block.DATA_BITS);
        }
        // 同版本快照保留完整网络状态；legacy meta 无法表达新增的连接属性。
        // Matching snapshots retain the full network state; legacy meta cannot express newer connection properties.
        if (!snapshot.isCustom() && snapshot.getVersion() == blockPalette.getGameVersion()) {
            if (!useHash) {
                return snapshot.getRuntimeId();
            }
            int meta = fullId & Block.DATA_MASK;
            if (blockPalette.getRuntimeId(id, meta) == snapshot.getRuntimeId()) {
                return blockPalette.getHashId(id, meta);
            }
            return Hash.hashBlock(toCompoundTag(snapshot.getVanillaState()));
        }
        if (!snapshot.isCustom() && blockPalette.getGameVersion() == GameVersion.V1_26_60 && has12660State(id)) {
            CompoundTag state = toCompoundTag(snapshot.getVanillaState());
            if (useHash) {
                return Hash.hashBlock(state);
            }
            int runtimeId = blockPalette.getRuntimeId(state);
            if (runtimeId != -1) {
                return runtimeId;
            }
        }
        return networkId(blockPalette, useHash, false, fullId);
    }

    private static boolean has12660State(int id) {
        return id == Block.FIRE || id == Block.SOUL_FIRE || id == Block.REDSTONE_WIRE || id == Block.CHORUS_PLANT;
    }

    private static CompoundTag toCompoundTag(NbtMap state) {
        CompoundTag states = new CompoundTag();
        for (var entry : state.getCompound("states").entrySet()) {
            Object value = entry.getValue();
            if (value instanceof Byte number) {
                states.putByte(entry.getKey(), number);
            } else if (value instanceof Integer number) {
                states.putInt(entry.getKey(), number);
            } else if (value instanceof String string) {
                states.putString(entry.getKey(), string);
            } else {
                throw new IllegalArgumentException("Unsupported block state property: " + entry.getKey());
            }
        }
        return new CompoundTag()
                .putString("name", state.getString("name"))
                .putCompound("states", states);
    }

    private static int networkId(BlockPalette blockPalette, boolean useHash, boolean antiXray, int fullId) {
        int id = fullId >> Block.DATA_BITS;
        int meta = fullId & Block.DATA_MASK;
        if (antiXray && id >= 0 && id < Block.MAX_BLOCK_ID && Level.xrayableBlocks[id]) {
            id = Block.STONE;
            meta = 0;
        }
        return useHash ? blockPalette.getHashId(id, meta) : blockPalette.getRuntimeId(id, meta);
    }

    private static final byte[] ZERO_V2_WORD_BYTES = new byte[256 * Integer.BYTES];
    private static final byte[] SOLID_V2_WORD_BYTES;

    static {
        byte[] solid = new byte[256 * Integer.BYTES];
        Arrays.fill(solid, (byte) 0x55);
        SOLID_V2_WORD_BYTES = solid;
    }

    /**
     * Discover the emitted palette using thread-local scratch arrays and pack 32-bit cell words directly
     * into the output stream without intermediate BitArray/int[]/IntArrayList/Int2IntOpenHashMap allocations.
     * Keeps the original first-use ordering, air at index zero, alias merging and minimum V2 width on the wire.
     */
    private void writeSizedNetworkPalette(BinaryStream stream, boolean antiXray,
                                          BlockPalette blockPalette, boolean useHash,
                                          int[] networkIds, int networkIdCount, NetworkScratch scratch) {
        int paletteSize = this.palette.size();
        int air = useHash ? blockPalette.getHashId(0, 0) : blockPalette.getRuntimeId(0, 0);

        if (this.bitArray.getClass() == SingletonBitArray.class && this.bitArray.size() == SECTION_SIZE) {
            int local = this.bitArray.get(0);
            if (local < 0 || local >= paletteSize) {
                get(0);
            }
            BlockStateSnapshot snapshot = this.palette.get(local);
            int id = networkIds != null && local < networkIdCount ? networkIds[local]
                    : networkId(blockPalette, useHash, antiXray,
                    snapshot.getLegacyId() << Block.DATA_BITS | snapshot.getLegacyData());
            stream.reserve(1 + 256 * Integer.BYTES + 3 * MAX_VAR_INT_BYTES);
            stream.putByte((byte) getPaletteHeader(BitArrayVersion.V2, true));
            stream.put(id == air ? ZERO_V2_WORD_BYTES : SOLID_V2_WORD_BYTES);
            if (id == air) {
                stream.putVarInt(1);
                stream.putVarInt(air);
            } else {
                stream.putVarInt(2);
                stream.putVarInt(air);
                stream.putVarInt(id);
            }
            return;
        }

        int[] networkIndex = scratch.ensureIndex(paletteSize);
        int[] networkPalette = scratch.ensurePalette(Math.max(2, paletteSize + 1));
        networkPalette[0] = air;
        int networkPaletteSize = 1;
        Int2IntOpenHashMap paletteLookup = null;

        Class<?> bitArrayClass = this.bitArray.getClass();
        boolean directWords = (bitArrayClass == Pow2BitArray.class || bitArrayClass == PaddedBitArray.class)
                && this.bitArray.size() == SECTION_SIZE;
        int[] srcWords = directWords ? this.bitArray.getWords() : null;
        int srcBits = directWords ? this.bitArray.getVersion().getId() : 0;

        if (directWords && paletteSize > 0 && NukkitNative.isChunkEnabled()
                && stream.getClass() == BinaryStream.class) {
            NukkitNativeBackend nativeBackend = NukkitNative.backend();
            if (nativeBackend != null) {
                boolean useXray3d = antiXray && NukkitNative.isAntiXray3dEnabled();
                int[] resolvedIds;
                byte[] xrayFlags = null;
                boolean idsOk = true;
                if (!useXray3d && networkIds != null && networkIdCount >= paletteSize) {
                    resolvedIds = networkIds;
                } else {
                    resolvedIds = scratch.ensureIds(paletteSize);
                    xrayFlags = useXray3d ? scratch.ensureXrayFlags(paletteSize) : null;
                    for (int p = 0; p < paletteSize; p++) {
                        BlockStateSnapshot snap = this.palette.get(p);
                        if (snap == null) {
                            idsOk = false;
                            break;
                        }
                        if (useXray3d) {
                            resolvedIds[p] = networkId(blockPalette, useHash, false, snap);
                            int lid = snap.getLegacyId();
                            byte fl = 0;
                            if (lid >= 0 && lid < Block.MAX_BLOCK_ID) {
                                if (!Block.isBlockTransparentById(lid)) {
                                    fl |= NukkitNativeBackend.XRAY_PAL_OPAQUE;
                                }
                                if (Level.xrayableBlocks[lid]) {
                                    fl |= NukkitNativeBackend.XRAY_PAL_ORE;
                                }
                            }
                            xrayFlags[p] = fl;
                        } else {
                            resolvedIds[p] = networkId(blockPalette, useHash, antiXray, snap);
                        }
                    }
                }
                if (idsOk) {
                    int maxNetPalette = paletteSize + (useXray3d ? 2 : 1);
                    int maxOutWords = maxNetPalette <= 4 ? 256
                            : maxNetPalette <= 8 ? 410
                            : maxNetPalette <= 16 ? 512
                            : maxNetPalette <= 32 ? 683
                            : maxNetPalette <= 64 ? 820
                            : maxNetPalette <= 256 ? 1024 : 2048;
                    int reserveBytes = 1 + (maxOutWords << 2) + (maxNetPalette + 1) * MAX_VAR_INT_BYTES;
                    stream.reserve(reserveBytes);
                    int startCount = stream.getCount();
                    byte[] outBuf = stream.getBufferUnsafe();
                    int written;
                    if (useXray3d) {
                        int stoneNetId = networkId(blockPalette, useHash, false, Block.STONE << Block.DATA_BITS);
                        // Without adjacent subchunk boundary planes, treat section-face cells as potentially exposed
                        // (borderOpaqueDefault = false) so ores resting on section boundaries are never falsely hidden.
                        written = nativeBackend.chunkWriteNetworkSectionXray64(
                                srcWords, srcWords.length, srcBits,
                                resolvedIds, xrayFlags, paletteSize,
                                air, stoneNetId, null, false,
                                outBuf, startCount, outBuf.length - startCount);
                    } else {
                        written = nativeBackend.chunkWriteNetworkSection(
                                srcWords, srcWords.length, srcBits,
                                resolvedIds, paletteSize, air,
                                outBuf, startCount, outBuf.length - startCount);
                    }
                    if (written >= 0) {
                        stream.setCount(startCount + written);
                        return;
                    }
                }
            }
        }
        int srcEntries = directWords ? 32 / srcBits : 0;
        int srcMask = directWords ? this.bitArray.getVersion().getMaxEntryValue() : 0;

        int remaining = paletteSize;
        if (directWords) {
            int cellIndex = 0;
            outer:
            for (int sw = 0; sw < srcWords.length && cellIndex < SECTION_SIZE; sw++) {
                int srcWord = srcWords[sw];
                int limit = Math.min(SECTION_SIZE, cellIndex + srcEntries);
                while (cellIndex < limit) {
                    int local = srcWord & srcMask;
                    srcWord >>>= srcBits;
                    if (local < 0 || local >= paletteSize) {
                        get(cellIndex); // Preserve the original palette-read exception for corrupt cell indices.
                    }
                    if (networkIndex[local] < 0) {
                        networkPaletteSize = assignNetworkPaletteSlot(local, antiXray, blockPalette, useHash,
                                networkIds, networkIdCount, networkIndex, networkPalette, networkPaletteSize,
                                paletteLookup, scratch);
                        if (paletteLookup == null && networkPaletteSize > LINEAR_PALETTE_LOOKUP_LIMIT) {
                            paletteLookup = scratch.paletteLookup;
                        }
                        if (--remaining == 0) {
                            break outer;
                        }
                    }
                    cellIndex++;
                }
            }
        } else {
            for (int i = 0; i < SECTION_SIZE; i++) {
                int local = this.bitArray.get(i);
                if (local < 0 || local >= paletteSize) {
                    get(i); // Preserve the original palette-read exception for corrupt cell indices.
                }
                if (networkIndex[local] >= 0) {
                    continue;
                }
                networkPaletteSize = assignNetworkPaletteSlot(local, antiXray, blockPalette, useHash,
                        networkIds, networkIdCount, networkIndex, networkPalette, networkPaletteSize,
                        paletteLookup, scratch);
                if (paletteLookup == null && networkPaletteSize > LINEAR_PALETTE_LOOKUP_LIMIT) {
                    paletteLookup = scratch.paletteLookup;
                }
                if (--remaining == 0) {
                    break;
                }
            }
        }

        BitArrayVersion version = BitArrayVersion.V2;
        while (networkPaletteSize - 1 > version.getMaxEntryValue()) {
            version = version.next();
        }
        int outWordCount = version.getWordsForSize(SECTION_SIZE);
        int dstBits = version.getId();
        int dstEntries = 32 / dstBits;

        int streamStart = stream.getCount();
        try {
            stream.putByte((byte) getPaletteHeader(version, true));
            int wordBytes = Math.multiplyExact(outWordCount, Integer.BYTES);
            int paletteBytes = Math.multiplyExact(Math.addExact(networkPaletteSize, 1), MAX_VAR_INT_BYTES);
            stream.reserve(Math.addExact(wordBytes, paletteBytes));

            int cellIndex = 0;
            if (directWords) {
                int srcWordIdx = 0;
                int srcSlot = 0;
                int srcWord = srcWords[0];
                for (int w = 0; w < outWordCount; w++) {
                    int outWord = 0;
                    int dstShift = 0;
                    int limit = Math.min(SECTION_SIZE, cellIndex + dstEntries);
                    while (cellIndex < limit) {
                        if (srcSlot == srcEntries) {
                            srcWord = srcWords[++srcWordIdx];
                            srcSlot = 0;
                        }
                        int local = srcWord & srcMask;
                        srcWord >>>= srcBits;
                        srcSlot++;
                        if (local < 0 || local >= paletteSize) {
                            get(cellIndex); // Also validate cells beyond an early palette-discovery exit.
                        }
                        outWord |= networkIndex[local] << dstShift;
                        dstShift += dstBits;
                        cellIndex++;
                    }
                    stream.putLInt(outWord);
                }
            } else {
                for (int w = 0; w < outWordCount; w++) {
                    int outWord = 0;
                    int dstShift = 0;
                    int limit = Math.min(SECTION_SIZE, cellIndex + dstEntries);
                    while (cellIndex < limit) {
                        int local = this.bitArray.get(cellIndex);
                        if (local < 0 || local >= paletteSize) {
                            get(cellIndex); // Also validate cells beyond an early palette-discovery exit.
                        }
                        outWord |= networkIndex[local] << dstShift;
                        dstShift += dstBits;
                        cellIndex++;
                    }
                    stream.putLInt(outWord);
                }
            }

            stream.putVarInt(networkPaletteSize);
            for (int i = 0; i < networkPaletteSize; i++) {
                stream.putVarInt(networkPalette[i]);
            }
        } catch (RuntimeException | Error failure) {
            stream.setCount(streamStart);
            throw failure;
        }
    }

    private int assignNetworkPaletteSlot(int local, boolean antiXray, BlockPalette blockPalette, boolean useHash,
                                         int[] networkIds, int networkIdCount, int[] networkIndex,
                                         int[] networkPalette, int networkPaletteSize,
                                         Int2IntOpenHashMap paletteLookup, NetworkScratch scratch) {
        BlockStateSnapshot snapshot = this.palette.get(local);
        int id = networkIds != null && local < networkIdCount ? networkIds[local]
                : networkId(blockPalette, useHash, antiXray,
                snapshot.getLegacyId() << Block.DATA_BITS | snapshot.getLegacyData());
        int index = -1;
        if (paletteLookup != null) {
            index = paletteLookup.get(id);
        } else {
            for (int p = 0; p < networkPaletteSize; p++) {
                if (networkPalette[p] == id) {
                    index = p;
                    break;
                }
            }
        }
        if (index < 0) {
            index = networkPaletteSize++;
            networkPalette[index] = id;
            if (paletteLookup != null) {
                paletteLookup.put(id, index);
            } else if (networkPaletteSize > LINEAR_PALETTE_LOOKUP_LIMIT) {
                Int2IntOpenHashMap map = scratch.lookup();
                for (int p = 0; p < networkPaletteSize; p++) {
                    map.put(networkPalette[p], p);
                }
            }
        }
        networkIndex[local] = index;
        return networkPaletteSize;
    }

    private void grow(BitArrayVersion version) {
        if (this.bitArray.getVersion() == BitArrayVersion.V0 && this.bitArray.get(0) == 0) {
            // A singleton has only index zero. Start at the previous default width
            // without copying 4096 zeros or immediately growing through V1 again.
            this.bitArray = BitArrayVersion.V2.createPalette(SECTION_SIZE);
            return;
        }
        BitArray old = this.bitArray;
        if (old != null && old.size() == SECTION_SIZE && version != BitArrayVersion.V0 && NukkitNative.isChunkEnabled()) {
            Class<?> cls = old.getClass();
            if (cls == Pow2BitArray.class || cls == PaddedBitArray.class) {
                NukkitNativeBackend backend = NukkitNative.backend();
                if (backend != null) {
                    int[] srcWords = old.getWords();
                    int dstWordsLen = version.getWordsForSize(SECTION_SIZE);
                    int[] dstWords = new int[dstWordsLen];
                    if (backend.chunkRepackWords(
                            srcWords, srcWords.length, old.getVersion().getId(),
                            dstWords, dstWordsLen, version.getId()) == 0) {
                        this.bitArray = version.createPalette(SECTION_SIZE, dstWords);
                        return;
                    }
                }
            }
        }
        BitArray newBitArray = version.createPalette(SECTION_SIZE);
        for (int i = 0; i < SECTION_SIZE; i++) {
            newBitArray.set(i, this.bitArray.get(i));
        }
        this.bitArray = newBitArray;
    }

    /**
     * 调用方须已持有 cellsLock 写锁:公共 {@link #compress()} 会重入不可重入的写锁而死锁,
     * 容量耗尽只能走 {@link #compressLocked()}。
     * <p>
     * Callers must already hold the cellsLock write lock: the public {@link #compress()} would
     * re-enter the non-reentrant write lock and deadlock, so exhaustion goes to {@link #compressLocked()}.
     *
     * @return palette index
     */
    private int getOrAdd(BlockStateSnapshot snapshot) {
        int index = this.palette.indexOf(snapshot);
        if (index != -1) {
            return index;
        }

        boolean compressed = false;
        while (true) {
            index = this.palette.size();
            BitArrayVersion version = this.bitArray.getVersion();
            if (index <= version.getMaxEntryValue()) {
                this.palette.add(snapshot);
                return index;
            }
            BitArrayVersion next = version.next();
            if (next != null) {
                this.grow(next);
            } else if (compressed || !this.compressLocked()) {
                throw new IndexOutOfBoundsException("too many elements");
            } else {
                // 压缩重建了调色板与位阵,压缩前算出的插入点与位宽已失效,交给循环头重算。
                // Compression rebuilt palette and cells, so the loop head recomputes both.
                compressed = true;
            }
        }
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

    /** Unknown/custom states are not evidence that a connection-driven block is absent. */
    public boolean mayContainBlockIds(IntSet blockIds) {
        if (this.palette == null || this.palette.isEmpty()) {
            return true;
        }
        for (BlockStateSnapshot state : this.palette) {
            if (state == null || state.isCustom()) {
                return true;
            }
            int id = state.getLegacyId();
            if (id < 0 || id >= Block.MAX_BLOCK_ID || id == Block.INFO_UPDATE || blockIds.contains(id)) {
                return true;
            }
        }
        return false;
    }

    public byte[] getBlockIds() {
        if (!this.isEmpty()) {
            this.computeOldData();
            return Arrays.copyOf(blockIds, blockIds.length);
        } else {
            return new byte[BlockStorage.SECTION_SIZE];
        }
    }

    public byte[] getBlockData() {
        if (!this.isEmpty()) {
            this.computeOldData();
            return this.blockData.getData();
        } else {
            return new byte[2048];
        }
    }

    /**
     * @return dirty
     */
    public synchronized boolean compress() {
        long stamp = this.cellsLock.writeLock();
        try {
            return this.compressLocked();
        } finally {
            this.cellsLock.unlockWrite(stamp);
        }
    }

    private boolean compressLocked() {
        if (this.palette.isEmpty()) {
            return false;
        }

        int count = this.palette.size();
        if (count == 1 && this.palette.get(0).getLegacyId() == BlockID.AIR) {
            return false;
        }

        boolean noBlock = true;
        for (int i = 0; i < count; i++) {
            int id = this.palette.get(i).getLegacyId();
            if (id == BlockID.AIR) {
                continue;
            }
            noBlock = false;
            break;
        }
        if (noBlock) {
            this.version++;
            BlockStateSnapshot firstId = this.palette.get(0);
            this.palette = new ObjectArrayList<>(1);
            this.palette.add(firstId);

//            Arrays.fill(this.bitArray.getWords(), 0);
            this.bitArray = BitArrayVersion.V1.createPalette(SECTION_SIZE);
            this.shared = false;
            this.version++;
            return true;
        }

        if (count <= SECTION_SIZE && NukkitNative.isChunkEnabled() && this.tryCompressNativeLocked(count)) {
            return true;
        }

        BitArrayVersion version = BitArrayVersion.V2;
        BitArray newArray = version.createPalette(SECTION_SIZE);
        ObjectArrayList<BlockStateSnapshot> newPalette = new ObjectArrayList<>(count);
        newPalette.add(this.palette.get(0));
        // Remap each old palette entry once, instead of searching an expanding list
        // for every cell. Keep entry zero and first-use order exactly as before.
        int[] remapped = new int[count];
        Arrays.fill(remapped, -1);
        remapped[0] = 0;
        Object2IntOpenHashMap<BlockStateSnapshot> indices = new Object2IntOpenHashMap<>(count);
        indices.defaultReturnValue(-1);
        indices.put(this.palette.get(0), 0);
        for (int i = 0; i < SECTION_SIZE; i++) {
            int paletteIndex = this.bitArray.get(i);
            int newIndex = remapped[paletteIndex];
            if (newIndex == -1) {
                BlockStateSnapshot snapshot = this.palette.get(paletteIndex);
                newIndex = indices.getInt(snapshot);
                if (newIndex == -1) {
                    newIndex = newPalette.size();
                    newPalette.add(snapshot);
                    indices.put(snapshot, newIndex);
                }
                remapped[paletteIndex] = newIndex;

                if (newIndex > version.getMaxEntryValue()) {
                    version = version.next();
                    BitArray growArray = version.createPalette(SECTION_SIZE);
                    for (int j = 0; j < i; j++) {
                        growArray.set(j, newArray.get(j));
                    }
                    newArray = growArray;
                }
            }

            newArray.set(i, newIndex);
        }
        // Drop the historical high-water capacity together with unused states.
        newPalette.trim();
        this.bitArray = newArray;
        this.palette = newPalette;
        this.shared = false;
        this.version++;
        return true;
    }

    protected void computeOldData() {
        if (this.blockIds == null || this.blockData == null) {
            this.blockIds = new byte[SECTION_SIZE];
            this.blockData = new NibbleArray(BlockStorage.SECTION_SIZE);

            for (int i = 0; i < this.bitArray.size(); i++) {
                int fullId = this.get(i);
                this.blockIds[i] = (byte) ((fullId >> Block.DATA_BITS) & 0xff);
                this.blockData.set(i, (byte) (fullId & 0xf));
            }
        }
    }

    private void ensureWritable() {
        if (this.shared) {
            this.bitArray = this.bitArray.copy();
            this.palette = new ObjectArrayList<>(this.palette);
            this.shared = false;
        }
    }

    public synchronized StateBlockStorage copy() {
        // External constructor aliases and subclass hooks cannot participate in COW.
        boolean share = this.networkCacheable && getClass() == StateBlockStorage.class;
        StateBlockStorage copy = new StateBlockStorage(
                share ? this.bitArray : this.bitArray.copy(),
                share ? this.palette : new ObjectArrayList<>(this.palette),
                this.blockIds != null ? this.blockIds.clone() : null,
                this.blockData != null ? this.blockData.copy(): null
        );
        // The storage monitor orders snapshot creation with live writes. Both owners detach
        // before touching shared cells/palette; legacy arrays remain private deep copies.
        // Executor submission publishes the initialized clone (including the volatile flag)
        // to the serializer: all pre-submit writes happen-before its reads. Later live writes
        // touch only detached arrays, so the worker never reads partially changed words.
        if (share) {
            this.shared = true;
            copy.shared = true;
        }
        copy.networkCacheable = true;
        return copy;
    }

    /**
     * 内容寻址条目:持有 cells、V0 单值与逐项网络 ID 的快照副本用于逐词命中确认,指纹碰撞不可能误命中;
     * 数组构造时克隆,条目不随后续原地修改漂移。
     * <p>
     * Content-addressed entry: snapshot copies of the cells, V0 singleton value and per-entry
     * network ids for the word-by-word hit check; arrays are cloned, so the entry never drifts.
     */
    private static final class NetworkEntry {
        private final BitArrayVersion version;
        private final int singletonIndex;
        private final int[] words;
        private final int[] networkIds;
        private final byte[] bytes;
        private final BlockPalette palette;
        private final long paletteVersion;
        private final boolean hashed;

        private NetworkEntry(BitArrayVersion version, int singletonIndex, int[] words, int[] networkIds,
                             int networkIdCount, byte[] bytes, BlockPalette palette, long paletteVersion,
                             boolean hashed) {
            this.version = version;
            this.singletonIndex = singletonIndex;
            this.words = words.clone();
            this.networkIds = Arrays.copyOf(networkIds, networkIdCount);
            this.bytes = bytes;
            this.palette = palette;
            this.paletteVersion = paletteVersion;
            this.hashed = hashed;
        }

        private boolean matches(BitArrayVersion version, int singletonIndex, int[] words, int[] networkIds,
                                int networkIdCount, BlockPalette palette, long paletteVersion, boolean hashed) {
            return this.version == version && this.singletonIndex == singletonIndex && this.hashed == hashed
                    && this.paletteVersion == paletteVersion && this.palette == palette
                    && this.networkIds.length == networkIdCount
                    && Arrays.equals(this.words, words)
                    && Arrays.equals(this.networkIds, 0, networkIdCount, networkIds, 0, networkIdCount);
        }

        private int weight() {
            return this.bytes.length + 256 + 4 * (this.words.length + this.networkIds.length);
        }
    }

    private static final long CELL_PRIME = 0x9E3779B97F4A7C15L;
    private static final long PALETTE_PRIME = 0xC2B2AE35D247B573L;
    private static final long BLOCK_PRIME = 0x9E3779B185EBCA87L;

    /**
     * murmur3 式逐词步进:不可简化为"旋转后异或"的仿射折叠——其位置权重以 64 为周期,
     * 相隔 64 个 word(或调色板位)的贡献会同权重碰撞,失配校验反而逐出正确条目,缓存每次重建。
     * <p>
     * Murmur3-style per-word step. A plain rotate-then-xor fold must not replace it: its positional
     * weights repeat every 64 rounds, so contributions 64 words (or palette slots) apart collide
     * and the failed match evicts the good entry, rebuilding the cache on every encode.
     */
    private static long mixWord(long h, long word, long prime) {
        long k = word * prime;
        k = Long.rotateLeft(k, 31);
        k *= BLOCK_PRIME;
        h ^= k;
        return Long.rotateLeft(h, 27) * 5 + 0x52DCE729;
    }

    /** Murmur-style 64-bit mix; quality only affects hit rate, exactness is restored by {@link NetworkEntry#matches}. */
    private static long contentFingerprint(BitArrayVersion version, int singletonIndex, int[] cells, int[] networkIds,
                                           int networkIdCount, BlockPalette palette, long paletteVersion, boolean hashed) {
        long h = 0x9E3779B97F4A7C15L;
        h = mixWord(h, singletonIndex & 0xFFFFFFFFL, CELL_PRIME);
        for (int cell : cells) {
            h = mixWord(h, cell & 0xFFFFFFFFL, CELL_PRIME);
        }
        for (int i = 0; i < networkIdCount; i++) {
            h = mixWord(h, networkIds[i] & 0xFFFFFFFFL, PALETTE_PRIME);
        }
        h = mixWord(h, version.ordinal(), PALETTE_PRIME);
        h = mixWord(h, cells.length, PALETTE_PRIME);
        h = mixWord(h, networkIdCount, PALETTE_PRIME);
        h = mixWord(h, paletteVersion, PALETTE_PRIME);
        h = mixWord(h, System.identityHashCode(palette) & 0xFFFFFFFFL, PALETTE_PRIME);
        if (hashed) {
            h ^= CELL_PRIME;
        }
        h ^= h >>> 33;
        h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33;
        h *= 0xc4ceb9fe1a85ec53L;
        h ^= h >>> 33;
        return h;
    }

    /**
     * Check if this storage may contain light-emitting blocks.
     * This is a fast check that only looks at the palette, not every block position.
     * If this returns false, the storage definitely has no light sources.
     * If this returns true, the storage may have light sources (needs full scan).
     *
     * @return true if light sources may exist, false if definitely none
     */
    public boolean maybeHasLightSource() {
        for (BlockStateSnapshot state : this.palette) {
            if (Block.getBlockLight(state.getLegacyId(), state.getLegacyData()) > 0) {
                return true;
            }
        }
        return false;
    }

    /** Unused palette entries are harmless false positives; do not scan all 4096 cells. */
    public boolean mayHaveRandomTickBlocks() {
        // Legacy subclasses may expose ticking blocks through their virtual reads.
        if (this.getClass() != StateBlockStorage.class) {
            return true;
        }
        // Large or long-lived palettes cost more to inspect than the usual three samples.
        // Keep those on the existing path rather than trading three reads for a full scan.
        if (this.palette.size() > 16) {
            return true;
        }
        for (int i = 0; i < this.palette.size(); i++) {
            if (Level.isRandomTickBlock(this.palette.get(i).getLegacyId())) {
                return true;
            }
        }
        return false;
    }

    public static int elementIndex(int x, int y, int z) {
        int index = (x << 8) | (z << 4) | y;
        if (index < 0 || index >= SUB_CHUNK_SIZE) {
            throw new IllegalArgumentException("Invalid index: " + x + ", " + y + ", " + z);
        }
        return index;
    }

    private static final class CompactScratch {
        boolean inUse;
        final int[] equiv = new int[SECTION_SIZE];
        final int[] dstWords = new int[SECTION_SIZE / 2];
        final int[] dstOrder = new int[SECTION_SIZE];
    }

    private static final ThreadLocal<CompactScratch> COMPACT_SCRATCH =
            ThreadLocal.withInitial(CompactScratch::new);

    private static BitArrayVersion selectCompactBitVersion(int palLen) {
        BitArrayVersion version = BitArrayVersion.V2;
        while (palLen - 1 > version.getMaxEntryValue()) {
            version = version.next();
        }
        return version;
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

    private boolean tryCompressNativeLocked(int count) {
        BitArray oldCells = this.bitArray;
        if (oldCells == null || oldCells.size() != SECTION_SIZE) {
            return false;
        }
        Class<?> cls = oldCells.getClass();
        if (cls != Pow2BitArray.class && cls != PaddedBitArray.class) {
            return false;
        }
        List<BlockStateSnapshot> pal = this.palette;
        for (int i = 0; i < count; i++) {
            BlockStateSnapshot snap = pal.get(i);
            if (snap == null || snap.getClass() != BlockStateSnapshot.class) {
                return false;
            }
        }
        NukkitNativeBackend backend = NukkitNative.backend();
        if (backend == null) {
            return false;
        }
        CompactScratch tl = COMPACT_SCRATCH.get();
        boolean borrowed = !tl.inUse;
        CompactScratch scratch = borrowed ? tl : new CompactScratch();
        if (borrowed) {
            scratch.inUse = true;
        }
        try {
            int[] equiv = scratch.equiv;
            if (count <= 32) {
                for (int p = 0; p < count; p++) {
                    BlockStateSnapshot sp = pal.get(p);
                    int canon = p;
                    for (int q = 0; q < p; q++) {
                        if (pal.get(q).equals(sp)) {
                            canon = q;
                            break;
                        }
                    }
                    equiv[p] = canon;
                }
            } else {
                Object2IntOpenHashMap<BlockStateSnapshot> seen = new Object2IntOpenHashMap<>(count);
                seen.defaultReturnValue(-1);
                for (int p = 0; p < count; p++) {
                    BlockStateSnapshot sp = pal.get(p);
                    int existing = seen.getInt(sp);
                    if (existing == -1) {
                        seen.put(sp, p);
                        equiv[p] = p;
                    } else {
                        equiv[p] = existing;
                    }
                }
            }
            int[] srcWords = oldCells.getWords();
            int newPalLen = backend.chunkCompactSection(
                    srcWords, srcWords.length, oldCells.getVersion().getId(),
                    equiv, count,
                    scratch.dstWords, scratch.dstWords.length,
                    scratch.dstOrder, scratch.dstOrder.length);
            if (newPalLen < 1) {
                return false;
            }
            BitArrayVersion targetVersion = selectCompactBitVersion(newPalLen);
            int outWordsLen = targetVersion.getWordsForSize(SECTION_SIZE);
            BitArray newArray = targetVersion.createPalette(
                    SECTION_SIZE, Arrays.copyOf(scratch.dstWords, outWordsLen));
            ObjectArrayList<BlockStateSnapshot> newPalette = new ObjectArrayList<>(newPalLen);
            int[] order = scratch.dstOrder;
            for (int k = 0; k < newPalLen; k++) {
                newPalette.add(pal.get(order[k]));
            }
            newPalette.trim();
            this.bitArray = newArray;
            this.palette = newPalette;
            this.shared = false;
            this.version++;
            return true;
        } finally {
            if (borrowed) {
                scratch.inUse = false;
            }
        }
    }

    /**
     * Synchronizes this layer's packed block indices and classified palette directly into a Rust
     * {@code WorldMirror}. Palette classification runs outside the non-reentrant {@link StampedLock},
     * while the native {@code int[]} borrow runs under a shared read lock after verifying the version.
     * Returns the validated storage version on success, or {@link Integer#MIN_VALUE} on fallback.
     */
    @org.jetbrains.annotations.ApiStatus.Internal
    public int syncToNativeWorld(NukkitNativeBackend backend, long worldHandle,
                                 int cx, int cz, int sy,
                                 byte[] palScratch, NativeWorldMirror.BlockCellClassifier classifier) {
        StampedLock readLock = this.cellsLock;
        for (int attempt = 0; attempt < 2; attempt++) {
            int ver;
            int palSize;
            boolean singleton;
            BlockStateSnapshot singleSnap = null;
            BlockStateSnapshot[] snaps = null;
            long rStamp = readLock.readLock();
            try {
                List<BlockStateSnapshot> pal = this.palette;
                BitArray cells = this.bitArray;
                ver = this.version;
                if (pal == null || cells == null || (palSize = pal.size()) <= 0) {
                    return Integer.MIN_VALUE;
                }
                if (cells.getClass() == SingletonBitArray.class) {
                    int idx = cells.get(0);
                    if (idx < 0 || idx >= palSize) {
                        return Integer.MIN_VALUE;
                    }
                    singleton = true;
                    singleSnap = pal.get(idx);
                } else {
                    Class<?> cls = cells.getClass();
                    if ((cls != Pow2BitArray.class && cls != PaddedBitArray.class) || cells.size() != SECTION_SIZE) {
                        return Integer.MIN_VALUE;
                    }
                    singleton = false;
                    snaps = new BlockStateSnapshot[palSize];
                    for (int i = 0; i < palSize; i++) {
                        snaps[i] = pal.get(i);
                    }
                }
            } finally {
                readLock.unlockRead(rStamp);
            }

            if (singleton) {
                byte clsByte = classifier.classify(singleSnap);
                rStamp = readLock.readLock();
                try {
                    if (this.version != ver) {
                        continue;
                    }
                    return backend.simWorldSyncSingleton(worldHandle, cx, cz, sy, ver, clsByte) == 0 ? ver : Integer.MIN_VALUE;
                } finally {
                    readLock.unlockRead(rStamp);
                }
            }

            byte[] classes = palScratch != null && palScratch.length >= palSize ? palScratch : new byte[palSize];
            for (int i = 0; i < palSize; i++) {
                classes[i] = classifier.classify(snaps[i]);
            }
            rStamp = readLock.readLock();
            try {
                if (this.version != ver) {
                    continue;
                }
                BitArray cells = this.bitArray;
                if (cells == null || cells.size() != SECTION_SIZE) {
                    return Integer.MIN_VALUE;
                }
                Class<?> cls = cells.getClass();
                boolean isPow2 = cls == Pow2BitArray.class;
                if (!isPow2 && cls != PaddedBitArray.class) {
                    return Integer.MIN_VALUE;
                }
                int[] words = cells.getWords();
                int bits = cells.getVersion().getId();
                return backend.simWorldSyncPacked(worldHandle, cx, cz, sy, ver, words, words.length, bits, isPow2, classes, palSize) == 0
                        ? ver : Integer.MIN_VALUE;
            } finally {
                readLock.unlockRead(rStamp);
            }
        }
        return Integer.MIN_VALUE;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public int stageForNativeChunkBatch(NativeWorldMirror.BatchSyncScratch scratch,
                                        int sy,
                                        NativeWorldMirror.BlockCellClassifier classifier) {
        StampedLock lock = this.cellsLock;
        for (int attempt = 0; attempt < 2; attempt++) {
            int ver;
            int palSize;
            int mode;
            int bits = 0;
            int neededWords = 0;
            int wOff = scratch.wordsPos;
            BlockStateSnapshot singleSnap = null;
            BlockStateSnapshot[] snaps = null;

            if (attempt == 0) {
                long optStamp = lock.tryOptimisticRead();
                if (optStamp == 0L) {
                    continue;
                }
                try {
                    List<BlockStateSnapshot> pal = this.palette;
                    BitArray cells = this.bitArray;
                    ver = this.version;
                    if (pal == null || cells == null || (palSize = pal.size()) <= 0) {
                        if (lock.validate(optStamp)) {
                            return Integer.MIN_VALUE;
                        }
                        continue;
                    }
                    Class<?> cls = cells.getClass();
                    if (cls == SingletonBitArray.class) {
                        int idx = cells.get(0);
                        if (idx < 0 || idx >= palSize) {
                            if (lock.validate(optStamp)) {
                                return Integer.MIN_VALUE;
                            }
                            continue;
                        }
                        mode = 0;
                        singleSnap = pal.get(idx);
                    } else if ((cls == Pow2BitArray.class || cls == PaddedBitArray.class) && cells.size() == SECTION_SIZE) {
                        mode = cls == Pow2BitArray.class ? 1 : 2;
                        bits = cells.getVersion().getId();
                        if (bits <= 0 || bits > 16) {
                            return Integer.MIN_VALUE;
                        }
                        int epw = 32 / bits;
                        neededWords = (SECTION_SIZE + epw - 1) / epw;
                        int[] words = cells.getWords();
                        if (words == null || words.length < neededWords) {
                            if (lock.validate(optStamp)) {
                                return Integer.MIN_VALUE;
                            }
                            continue;
                        }
                        scratch.ensureWordsCapacity(wOff + neededWords);
                        System.arraycopy(words, 0, scratch.allWords, wOff, neededWords);
                        snaps = scratch.ensureSnapScratch(palSize);
                        for (int i = 0; i < palSize; i++) {
                            snaps[i] = pal.get(i);
                        }
                    } else {
                        if (lock.validate(optStamp)) {
                            return Integer.MIN_VALUE;
                        }
                        continue;
                    }
                } catch (RuntimeException ignored) {
                    continue;
                }
                if (!lock.validate(optStamp)) {
                    continue;
                }
            } else {
                long rStamp = lock.readLock();
                try {
                    List<BlockStateSnapshot> pal = this.palette;
                    BitArray cells = this.bitArray;
                    ver = this.version;
                    if (pal == null || cells == null || (palSize = pal.size()) <= 0) {
                        return Integer.MIN_VALUE;
                    }
                    Class<?> cls = cells.getClass();
                    if (cls == SingletonBitArray.class) {
                        int idx = cells.get(0);
                        if (idx < 0 || idx >= palSize) {
                            return Integer.MIN_VALUE;
                        }
                        mode = 0;
                        singleSnap = pal.get(idx);
                    } else if ((cls == Pow2BitArray.class || cls == PaddedBitArray.class) && cells.size() == SECTION_SIZE) {
                        mode = cls == Pow2BitArray.class ? 1 : 2;
                        bits = cells.getVersion().getId();
                        if (bits <= 0 || bits > 16) {
                            return Integer.MIN_VALUE;
                        }
                        int epw = 32 / bits;
                        neededWords = (SECTION_SIZE + epw - 1) / epw;
                        int[] words = cells.getWords();
                        if (words == null || words.length < neededWords) {
                            return Integer.MIN_VALUE;
                        }
                        scratch.ensureWordsCapacity(wOff + neededWords);
                        System.arraycopy(words, 0, scratch.allWords, wOff, neededWords);
                        snaps = scratch.ensureSnapScratch(palSize);
                        for (int i = 0; i < palSize; i++) {
                            snaps[i] = pal.get(i);
                        }
                    } else {
                        return Integer.MIN_VALUE;
                    }
                } finally {
                    lock.unlockRead(rStamp);
                }
            }

            if (mode == 0) {
                byte clsByte = classifier.classify(singleSnap);
                scratch.appendSingleton(sy, clsByte);
                return ver;
            }
            int pOff = scratch.palPos;
            scratch.ensurePalCapacity(pOff + palSize);
            byte[] palOut = scratch.allPal;
            for (int i = 0; i < palSize; i++) {
                palOut[pOff + i] = classifier.classify(snaps[i]);
            }
            scratch.commitPacked(sy, mode, wOff, neededWords, bits, pOff, palSize);
            return ver;
        }
        return Integer.MIN_VALUE;
    }

    int scanHeightMapSectionNative(NukkitNativeBackend backend,
                                   int secBaseY, int loY, int hiY,
                                   byte[] palScratch, long[] unresolvedIo4, int[] heightsOut256) {
        if (this.getClass() != StateBlockStorage.class || !this.networkCacheable) {
            return -1;
        }
        long stamp = this.cellsLock.readLock();
        try {
            List<BlockStateSnapshot> pal = this.palette;
            BitArray cells = this.bitArray;
            if (pal == null || cells == null || cells.size() != SECTION_SIZE) {
                return -1;
            }
            int palSize = pal.size();
            if (palSize <= 0 || palSize > SECTION_SIZE) {
                return -1;
            }
            Class<?> cls = cells.getClass();
            int srcBits;
            int singletonIdx = -1;
            int[] words = null;
            int wordsLen = 0;
            if (cls == SingletonBitArray.class) {
                srcBits = 0;
                singletonIdx = cells.get(0);
            } else if (cls == Pow2BitArray.class || cls == PaddedBitArray.class) {
                srcBits = cells.getVersion().getId();
                words = cells.getWords();
                wordsLen = words.length;
            } else {
                return -1;
            }
            byte[] nonAir = palScratch.length >= palSize ? palScratch : new byte[palSize];
            boolean anyNonAir = false;
            for (int i = 0; i < palSize; i++) {
                BlockStateSnapshot snap = pal.get(i);
                if (snap == null) {
                    return -1;
                }
                boolean na = snap.getLegacyId() != BlockID.AIR;
                nonAir[i] = na ? (byte) 1 : (byte) 0;
                anyNonAir |= na;
            }
            if (!anyNonAir) {
                return Long.bitCount(unresolvedIo4[0]) + Long.bitCount(unresolvedIo4[1])
                        + Long.bitCount(unresolvedIo4[2]) + Long.bitCount(unresolvedIo4[3]);
            }
            return backend.chunkScanHeightMapSection(
                    words, wordsLen, srcBits, singletonIdx,
                    nonAir, palSize, secBaseY, loY, hiY,
                    unresolvedIo4, heightsOut256);
        } finally {
            this.cellsLock.unlockRead(stamp);
        }
    }

    int tryPopulateSkyLightNative(NukkitNativeBackend backend,
                                  boolean skipAboveTop,
                                  byte[] palScratch, int[] top256,
                                  int secBottom, int localLo, int localHi,
                                  int[] nextLight256, int[] nextDecrease256, int[] zeroTop256,
                                  byte[] skyIo2048) {
        if (this.getClass() != StateBlockStorage.class || !this.networkCacheable) {
            return -1;
        }
        long stamp = this.cellsLock.readLock();
        try {
            List<BlockStateSnapshot> pal = this.palette;
            BitArray cells = this.bitArray;
            if (pal == null || cells == null || cells.size() != SECTION_SIZE) {
                return -1;
            }
            int palSize = pal.size();
            if (palSize <= 0 || palSize > SECTION_SIZE) {
                return -1;
            }
            Class<?> cls = cells.getClass();
            int srcBits;
            int singletonIdx = -1;
            int[] words = null;
            int wordsLen = 0;
            if (cls == SingletonBitArray.class) {
                srcBits = 0;
                singletonIdx = cells.get(0);
            } else if (cls == Pow2BitArray.class || cls == PaddedBitArray.class) {
                srcBits = cells.getVersion().getId();
                words = cells.getWords();
                wordsLen = words.length;
            } else {
                return -1;
            }
            byte[] atten = palScratch.length >= palSize ? palScratch : new byte[palSize];
            for (int i = 0; i < palSize; i++) {
                BlockStateSnapshot snap = pal.get(i);
                if (snap == null) {
                    return -1;
                }
                int id = snap.getLegacyId();
                if (!Block.isBlockTransparentById(id)) {
                    atten[i] = (byte) 255;
                } else if (Block.getBlockDiffusesSkyLight(id)) {
                    atten[i] = 1;
                } else {
                    int f = Block.getBlockLightFilter(id);
                    if (f < 0 || f > 15) {
                        return -1;
                    }
                    atten[i] = (byte) f;
                }
            }
            return backend.chunkPopulateSkyLight(
                    words, wordsLen, srcBits, singletonIdx,
                    skipAboveTop, false,
                    atten, palSize,
                    top256, secBottom, localLo, localHi,
                    nextLight256, nextDecrease256, zeroTop256,
                    skyIo2048);
        } finally {
            this.cellsLock.unlockRead(stamp);
        }
    }


    @org.jetbrains.annotations.ApiStatus.Internal
    public int computeHiddenOresMask64Native(long[] outMask64) {
        if (outMask64 == null || outMask64.length < 64 || !NukkitNative.isChunkEnabled()) {
            return -1;
        }
        NukkitNativeBackend backend = NukkitNative.backend();
        if (backend == null) {
            return -1;
        }
        long stamp = this.cellsLock.readLock();
        try {
            BitArray cells = this.bitArray;
            List<BlockStateSnapshot> pal = this.palette;
            if (cells == null || pal == null || cells.size() != SECTION_SIZE) {
                return -1;
            }
            Class<?> cls = cells.getClass();
            if (cls != Pow2BitArray.class && cls != PaddedBitArray.class) {
                return -1;
            }
            int palSize = pal.size();
            byte[] flags = new byte[palSize];
            for (int p = 0; p < palSize; p++) {
                BlockStateSnapshot snap = pal.get(p);
                if (snap == null) return -1;
                int lid = snap.getLegacyId();
                byte fl = 0;
                if (lid >= 0 && lid < Block.MAX_BLOCK_ID) {
                    if (!Block.isBlockTransparentById(lid)) fl |= NukkitNativeBackend.XRAY_PAL_OPAQUE;
                    if (Level.xrayableBlocks[lid]) fl |= NukkitNativeBackend.XRAY_PAL_ORE;
                }
                flags[p] = fl;
            }
            int[] words = cells.getWords();
            return backend.chunkComputeHiddenOresMask64(words, words.length, cells.getVersion().getId(), flags, palSize, null, false, outMask64);
        } finally {
            this.cellsLock.unlockRead(stamp);
        }
    }

    boolean stageRuntimeLightFilterForNative(int slot, int flagsBase, int[] secMeta,
                                             int[][] wordsHolder, int[] wordsCursor,
                                             byte[][] palHolder, int[] palCursor) {
        if (this.getClass() != StateBlockStorage.class || !this.networkCacheable) {
            return false;
        }
        int savedWordsCursor = wordsCursor[0];
        int savedPalCursor = palCursor[0];
        long stamp = this.cellsLock.tryOptimisticRead();
        if (stamp != 0L) {
            try {
                boolean ok = this.stageRuntimeLightFilterBody(
                        slot, flagsBase, secMeta, wordsHolder, wordsCursor, palHolder, palCursor);
                if (this.cellsLock.validate(stamp)) {
                    return ok;
                }
            } catch (IndexOutOfBoundsException | NullPointerException | java.util.ConcurrentModificationException ignored) {
                // Restore cursors and retry under shared read lock below.
            }
            wordsCursor[0] = savedWordsCursor;
            palCursor[0] = savedPalCursor;
        }
        long rStamp = this.cellsLock.readLock();
        try {
            return this.stageRuntimeLightFilterBody(
                    slot, flagsBase, secMeta, wordsHolder, wordsCursor, palHolder, palCursor);
        } finally {
            this.cellsLock.unlockRead(rStamp);
        }
    }

    private boolean stageRuntimeLightFilterBody(int slot, int flagsBase, int[] secMeta,
                                                int[][] wordsHolder, int[] wordsCursor,
                                                byte[][] palHolder, int[] palCursor) {
        List<BlockStateSnapshot> pal = this.palette;
        BitArray cells = this.bitArray;
        if (pal == null || cells == null || cells.size() != SECTION_SIZE) {
            return false;
        }
        int palSize = pal.size();
        if (palSize <= 0 || palSize > SECTION_SIZE) {
            return false;
        }
        Class<?> cls = cells.getClass();
        int srcBits;
        int singletonIdx = -1;
        int wOff = 0;
        int wLen = 0;
        if (cls == SingletonBitArray.class) {
            srcBits = 0;
            singletonIdx = cells.get(0);
            if (singletonIdx < 0 || singletonIdx >= palSize) {
                return false;
            }
        } else if (cls == Pow2BitArray.class || cls == PaddedBitArray.class) {
            srcBits = cells.getVersion().getId();
            int[] srcWords = cells.getWords();
            wLen = srcWords.length;
            wOff = wordsCursor[0];
            int[] dstWords = wordsHolder[0];
            if (wOff + wLen > dstWords.length) {
                int nextCap = Math.max(dstWords.length << 1, wOff + wLen);
                dstWords = Arrays.copyOf(dstWords, nextCap);
                wordsHolder[0] = dstWords;
            }
            System.arraycopy(srcWords, 0, dstWords, wOff, wLen);
            wordsCursor[0] = wOff + wLen;
        } else {
            return false;
        }

        int pOff = palCursor[0];
        byte[] dstPal = palHolder[0];
        if (pOff + palSize > dstPal.length) {
            int nextCap = Math.max(dstPal.length << 1, pOff + palSize);
            dstPal = Arrays.copyOf(dstPal, nextCap);
            palHolder[0] = dstPal;
        }
        int[] lightFilterTable = Block.lightFilter;
        for (int i = 0; i < palSize; i++) {
            BlockStateSnapshot snap = pal.get(i);
            if (snap == null || snap.isCustom()) {
                return false;
            }
            int id = snap.getLegacyId();
            if (id < 0) {
                return false;
            }
            int filter = (lightFilterTable == null || id >= Block.MAX_BLOCK_ID || id >= lightFilterTable.length)
                    ? 15
                    : lightFilterTable[id];
            if (filter < 0 || filter > 15) {
                return false;
            }
            dstPal[pOff + i] = (byte) (filter & 0x0F);
        }
        palCursor[0] = pOff + palSize;

        int base = slot * 7;
        secMeta[base] = flagsBase;
        secMeta[base + 1] = wOff;
        secMeta[base + 2] = wLen;
        secMeta[base + 3] = srcBits;
        secMeta[base + 4] = singletonIdx;
        secMeta[base + 5] = pOff;
        secMeta[base + 6] = palSize;
        return true;
    }

    private static boolean isBeaconMineralBlockId(int id) {
        return id == Block.IRON_BLOCK
                || id == Block.GOLD_BLOCK
                || id == Block.EMERALD_BLOCK
                || id == Block.DIAMOND_BLOCK
                || id == Block.NETHERITE_BLOCK;
    }

    private record BeaconPaletteMemo(int version, List<BlockStateSnapshot> paletteRef,
                                     long mineralMask, long transparentMask) {}

    private volatile BeaconPaletteMemo beaconPaletteMemo;

    @org.jetbrains.annotations.ApiStatus.Internal
    public int checkPaletteMaskBoxOptimistic(NukkitNativeBackend backend, boolean transparentMode,
                                             int x0, int y0, int z0, int x1, int y1, int z1) {
        if (this.getClass() != StateBlockStorage.class || !this.networkCacheable) {
            return -1;
        }
        long stamp = this.cellsLock.tryOptimisticRead();
        if (stamp != 0L) {
            try {
                int res = this.checkPaletteMaskBoxBody(
                        backend, transparentMode, x0, y0, z0, x1, y1, z1, true, stamp);
                if (res >= 0 && this.cellsLock.validate(stamp)) {
                    return res;
                }
            } catch (IndexOutOfBoundsException | NullPointerException | java.util.ConcurrentModificationException ignored) {
                // Concurrent writer mutated palette/cells; retry under shared readLock below.
            }
        }
        long rStamp = this.cellsLock.readLock();
        try {
            return this.checkPaletteMaskBoxBody(
                    backend, transparentMode, x0, y0, z0, x1, y1, z1, false, rStamp);
        } finally {
            this.cellsLock.unlockRead(rStamp);
        }
    }

    private int checkPaletteMaskBoxBody(NukkitNativeBackend backend, boolean transparentMode,
                                        int x0, int y0, int z0, int x1, int y1, int z1,
                                        boolean snapshotWordsForNative, long stamp) {
        List<BlockStateSnapshot> pal = this.palette;
        BitArray cells = this.bitArray;
        int ver = this.version;
        if (pal == null || cells == null || cells.size() != SECTION_SIZE) {
            return -1;
        }
        int palSize = pal.size();
        if (palSize <= 0 || palSize > 64) {
            return -1;
        }
        BeaconPaletteMemo memo = this.beaconPaletteMemo;
        long mask64;
        if (memo != null && memo.version == ver && memo.paletteRef == pal) {
            mask64 = transparentMode ? memo.transparentMask : memo.mineralMask;
        } else {
            long mineralMask = 0L;
            long transparentMask = 0L;
            for (int i = 0; i < palSize; i++) {
                BlockStateSnapshot snap = pal.get(i);
                if (snap == null || snap.isCustom()) {
                    return -1;
                }
                int id = snap.getLegacyId();
                if (id < 0) {
                    return -1;
                }
                long bit = 1L << i;
                if (isBeaconMineralBlockId(id)) {
                    mineralMask |= bit;
                }
                if (Block.isBlockTransparentById(id)) {
                    transparentMask |= bit;
                }
            }
            this.beaconPaletteMemo = new BeaconPaletteMemo(ver, pal, mineralMask, transparentMask);
            mask64 = transparentMode ? transparentMask : mineralMask;
        }
        Class<?> cls = cells.getClass();
        if (cls == SingletonBitArray.class) {
            int sIdx = cells.get(0);
            if (sIdx < 0 || sIdx >= palSize) {
                return -1;
            }
            return ((mask64 >>> sIdx) & 1L) != 0L ? 1 : 0;
        }
        if (mask64 == 0L) {
            return 0;
        }
        boolean isPow2 = cls == Pow2BitArray.class;
        if (!isPow2 && cls != PaddedBitArray.class) {
            return -1;
        }
        int[] words = cells.getWords();
        int wLen = words.length;
        int[] nativeWords = words;
        if (snapshotWordsForNative) {
            if (wLen > 2048) {
                return -1;
            }
            nativeWords = TL_SAFE_NATIVE_WORDS_2048.get();
            System.arraycopy(words, 0, nativeWords, 0, wLen);
            if (!this.cellsLock.validate(stamp)) {
                return -1;
            }
        }
        int rc = backend.chunkCheckPaletteMaskBox(
                nativeWords, wLen, cells.getVersion().getId(), isPow2, mask64,
                x0, y0, z0, x1, y1, z1);
        return rc >= 0 ? rc : -1;
    }
}
