package cn.nukkit.level.format.leveldb.structure;

import cn.nukkit.GameVersion;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.block.custom.container.BlockStorageContainer;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.Chunk;
import cn.nukkit.level.format.ChunkSection;
import cn.nukkit.level.format.generic.EmptyChunkSection;
import cn.nukkit.level.format.leveldb.BlockStateMapping;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.utils.Binary;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.nativeaccel.NukkitNativeBackend;
import cn.nukkit.utils.Utils;
import cn.nukkit.utils.Zlib;
import it.unimi.dsi.fastutil.ints.IntSet;
import lombok.extern.log4j.Log4j2;

import javax.annotation.Nullable;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;

import static cn.nukkit.level.format.generic.EmptyChunkSection.EMPTY_DATA_ARRAY;
import static cn.nukkit.level.format.generic.EmptyChunkSection.EMPTY_ID_ARRAY;

@Log4j2
public class LevelDBChunkSection implements ChunkSection {

    private volatile WeakReference<LevelDBChunk> parent;

    protected final int y;
    // 读路径无锁访问:层数组整体替换后以一次 volatile 写发布(见 createLayerUnsafe)。
    // Lock-free reads: the array is replaced as a whole and published by one volatile store (see createLayerUnsafe).
    protected volatile StateBlockStorage[] storages;

    // Positive-only memo. Storage replacement or mutation must recheck the palette.
    private volatile StateBlockStorage randomTickStorage;
    private volatile int randomTickStorageVersion;


    protected byte[] blockLight;
    protected byte[] skyLight;
    protected byte[] compressedLight;
    protected boolean hasBlockLight;
    protected boolean hasSkyLight;


    protected boolean dirty;
    private long saveRevision;
    private boolean wasAttached;
    private SaveToken savedToken;

    protected ReadWriteLock lock = new ReentrantReadWriteLock();
    protected Lock readLock = lock.readLock();
    protected Lock writeLock = lock.writeLock();
    private final ReentrantLock skyLightLock = new ReentrantLock();

    public LevelDBChunkSection(int y) {
        this(null, y);
    }

    public LevelDBChunkSection(LevelDBChunk parent, int y) {
        this.setParent(parent);
        this.y = y;
        this.storages = new StateBlockStorage[]{ new StateBlockStorage(), new StateBlockStorage() };
    }

    public LevelDBChunkSection(int y, @Nullable StateBlockStorage[] storages, boolean hasSkyLight) {
        this(null, y, storages, null, null, null, false, hasSkyLight);
    }

    /**
     * @deprecated Use {@link #LevelDBChunkSection(int, StateBlockStorage[], boolean)} instead
     */
    @Deprecated
    public LevelDBChunkSection(int y, @Nullable StateBlockStorage[] storages) {
        this(null, y, storages, null, null, null, false, false);
    }

    public LevelDBChunkSection(LevelDBChunk parent, int y, @Nullable StateBlockStorage[] storages, byte[] blockLight, byte[] skyLight, byte[] compressedLight, boolean hasBlockLight, boolean hasSkyLight) {
        this.setParent(parent);
        this.y = y;

        if (storages == null || storages.length == 0) {
            this.storages = new StateBlockStorage[]{ new StateBlockStorage(), new StateBlockStorage() };
            return;
        }

        int maxLayer = -1;
        for (int i = storages.length - 1; i >= 0; i--) {
            if (storages[i] != null) {
                if (maxLayer == -1) {
                    maxLayer = i;
                }
                continue;
            }

            if (maxLayer == -1) {
                continue;
            }

            storages[i] = new StateBlockStorage();
        }

        if (maxLayer == -1) {
            this.storages = new StateBlockStorage[]{ new StateBlockStorage(), new StateBlockStorage() };
            return;
        }

        int count = maxLayer + 1;
        this.storages = Arrays.copyOf(storages, count);

        this.blockLight = blockLight;
        this.skyLight = skyLight;
        this.compressedLight = compressedLight;
        this.hasBlockLight = hasBlockLight;
        this.hasSkyLight = hasSkyLight;
    }

    @Nullable
    public LevelDBChunk getParent() {
        return parent.get();
    }

    public void setParent(LevelDBChunk parent) {
        this.writeLock.lock();
        try {
            if (this.parent != null && this.parent.get() != parent && this.wasAttached) {
                this.saveRevision++;
                this.dirty = true;
                this.savedToken = null;
            }
            this.parent = new WeakReference<>(parent);
            this.wasAttached |= parent != null;
            // Set hasSkyLight based on dimension (Overworld = 0 has sky light).
            // 异步解码挂载时 level 可能已被 close 置空，回退 legacy（主世界，含天光）
            // The level may be nulled by close during async decode attach; fall back to legacy (overworld, with skylight)
            if (parent != null && parent.getProvider() != null) {
                Level levelTemp = parent.getProvider().getLevel();
                this.hasSkyLight = (levelTemp == null ? DimensionData.LEGACY_DIMENSION : levelTemp.getDimensionData()).getDimensionId() == 0;
            }
        } finally {
            this.writeLock.unlock();
        }
    }

    @Override
    public int getY() {
        return y;
    }

    @Override
    public int getBlockId(int x, int y, int z) {
        return getBlockId(x, y, z, 0);
    }

    @Override
    public int getBlockId(int x, int y, int z, int layer) {
        StateBlockStorage storage = this.storageForLayer(layer);
        return storage == null ? BlockID.AIR : storage.getBlockState(x, y, z).getLegacyId();
    }

    /** Layer zero only. Null asks the caller to use the normal per-block level reads. */
    @Nullable
    public Boolean tryHasNonAirInColumn(int x, int z, int low, int high) {
        if (getClass() != LevelDBChunkSection.class || (x | z | low | high) >>> 4 != 0 || low > high) {
            return null;
        }
        StateBlockStorage storage = this.storageForLayer(0);
        Boolean result = storage == null ? Boolean.FALSE : storage.tryHasNonAirInColumn(x, z, low, high);
        return this.storageForLayer(0) == storage ? result : null;
    }

    public boolean mayContainBlockId(int legacyId) {
        StateBlockStorage storage = this.storageForLayer(0);
        return storage != null && storage.paletteMayContain(legacyId);
    }

    @Override
    public void setBlockId(int x, int y, int z, int id) {
        this.setBlockId(x, y, z, 0, id);
    }

    @Override
    public void setBlockId(int x, int y, int z, int layer, int id) {
        try {
            this.writeLock.lock();

            if (!this.hasLayerUnsafe(layer)) {
                if (id == BlockID.AIR) {
                    return;
                }

                this.createLayerUnsafe(layer);
            }

            StateBlockStorage storage = this.storages[layer];
            int previous = storage.get(x, y, z);
            int fullId = (id << Block.DATA_BITS) | (previous & Block.DATA_MASK);

            if (previous == fullId) {
                return;
            }

            storage.set(x, y, z, fullId);

            dirty = true;
            this.saveRevision++;
            parent.get().onSubChunkBlockChanged(this, x, y, z, layer, previous, fullId);
        } finally {
            this.writeLock.unlock();
        }
    }

    @Override
    public boolean setFullBlockId(int x, int y, int z, int fullId) {
        return this.setFullBlockId(x, y, z, 0, fullId);
    }

    @Override
    public int getBlockData(int x, int y, int z) {
        return getBlockData(x, y, z, 0);
    }

    @Override
    public int getBlockData(int x, int y, int z, int layer) {
        StateBlockStorage storage = this.storageForLayer(layer);
        return storage == null ? 0 : storage.getBlockState(x, y, z).getLegacyData();
    }

    @Override
    public void setBlockData(int x, int y, int z, int data) {
        this.setBlockData(x, y, z, 0, data);
    }

    @Override
    public void setBlockData(int x, int y, int z, int layer, int data) {
        try {
            this.writeLock.lock();

            if (!this.hasLayerUnsafe(layer)) {
                return;
            }

            StateBlockStorage storage = this.storages[layer];
            int previous = storage.get(x, y, z);
            int fullId = (previous & ~Block.DATA_MASK) | (data & Block.DATA_MASK);

            if (previous == fullId) {
                return;
            }

            storage.set(x, y, z, fullId);

            dirty = true;
            this.saveRevision++;
            parent.get().onSubChunkBlockChanged(this, x, y, z, layer, previous, fullId);
        } finally {
            this.writeLock.unlock();
        }
    }

    @Override
    public int getFullBlock(int x, int y, int z) {
        return getFullBlock(x, y, z, 0);
    }

    @Override
    public int getFullBlock(int x, int y, int z, int layer) {
        StateBlockStorage storage = this.storageForLayer(layer);
        return storage == null ? BlockID.AIR : storage.get(x, y, z);
    }

    /**
     * Batch at most sixteen consecutive random samples under one read lock. Stop at the
     * first ticking block: its callback must run after unlocking and before the next RNG
     * draw or state read. The result stores consumed attempts in bits 44+, local x/z/y
     * in bits 32/36/40, and the full block in bits 0..31; air means no callback.
     */
    public long sampleRandomTickBlocks(int attempts, Random random) {
        int limit = Math.min(attempts, 16);
        if (limit <= 0) {
            return 0L;
        }
        this.readLock.lock();
        try {
            StateBlockStorage storage = this.hasLayerUnsafe(0) ? this.storages[0] : null;
            for (int consumed = 1; consumed <= limit; consumed++) {
                int n = random.nextInt();
                int x = n & 0xF;
                int z = n >>> 8 & 0xF;
                int y = n >>> 16 & 0xF;
                int fullBlock = storage == null ? BlockID.AIR : storage.get(x, y, z);
                if (Level.isRandomTickBlock(fullBlock >> Block.DATA_BITS)) {
                    int position = x | (z << 4) | (y << 8);
                    return ((long) consumed << 44) | ((long) position << 32)
                            | (fullBlock & 0xffffffffL);
                }
            }
            return (long) limit << 44;
        } finally {
            this.readLock.unlock();
        }
    }

    @Override
    public int[] getBlockState(int x, int y, int z, int layer) {
        StateBlockStorage storage = this.storageForLayer(layer);
        if (storage == null) {
            return new int[] { BlockID.AIR, 0 };
        }

        BlockStateSnapshot blockState = storage.getBlockState(x, y, z);
        return new int[] { blockState.getLegacyId(), blockState.getLegacyData() };
    }

    /** One palette lookup, retaining all 32 bits of both legacy fields without a temporary array. */
    public long getBlockStatePair(int x, int y, int z, int layer) {
        StateBlockStorage storage = this.storageForLayer(layer);
        if (storage == null) {
            return 0L;
        }

        BlockStateSnapshot state = storage.getBlockState(x, y, z);
        return ((long) state.getLegacyId() << 32) | (state.getLegacyData() & 0xffffffffL);
    }

    /**
     * Reads a cuboid of block state pairs under one read lock.
     *
     * <p>Each cell is encoded exactly like {@link #getBlockStatePair}. Bounds are section-local and
     * inclusive; cells are written column by column in x, z, y order, the order a bounding-box scan
     * visits them: {@code out[base + (x - x0) * strideX + (z - z0) * strideZ + (y - y0)]}.
     *
     * <p>A bounding-box scan used to lock and unlock the section once per cell - a horse visits about
     * eighty cells every tick. One acquisition per section gives the same values (the cuboid is now read
     * atomically) without the per-cell synchronisation.
     *
     * @return the {@link #getBlockVersion(int) version} of the layer the cells were read from
     */
    public int getBlockStatePairs(int layer, int x0, int y0, int z0, int x1, int y1, int z1,
                                  long[] out, int base, int strideX, int strideZ) {
        this.readLock.lock();
        try {
            StateBlockStorage storage = this.hasLayerUnsafe(layer) ? this.storages[layer] : null;
            for (int x = x0; x <= x1; x++) {
                for (int z = z0; z <= z1; z++) {
                    int index = base + (x - x0) * strideX + (z - z0) * strideZ;
                    for (int y = y0; y <= y1; y++, index++) {
                        if (storage == null) {
                            out[index] = 0L;
                            continue;
                        }
                        BlockStateSnapshot state = storage.getBlockState(x, y, z);
                        out[index] = ((long) state.getLegacyId() << 32) | (state.getLegacyData() & 0xffffffffL);
                    }
                }
            }
            return storage == null ? -1 : storage.getVersion();
        } finally {
            this.readLock.unlock();
        }
    }

    /**
     * Version of a layer's states, or -1 while the layer does not exist; unchanged means no cell of the
     * layer changed. Read without the lock: an answer that races a writer is either the old version
     * (the reader's cells are consistent with it) or a new one (the reader rescans).
     */
    public int getBlockVersion(int layer) {
        StateBlockStorage[] storages = this.storages;
        StateBlockStorage storage = layer < storages.length ? storages[layer] : null;
        return storage == null ? -1 : storage.getVersion();
    }

    @Override
    public boolean setBlock(int x, int y, int z, int blockId) {
        return setBlockAtLayer(x, y, z, 0, blockId, 0);
    }

    @Override
    public boolean setBlock(int x, int y, int z, int blockId, int meta) {
        return setBlock(x, y, z, 0, blockId, meta);
    }

    @Override
    public boolean setBlockAtLayer(int x, int y, int z, int layer, int blockId) {
        return setBlockAtLayer(x, y, z, layer, blockId, 0);
    }

    @Override
    public boolean setBlockAtLayer(int x, int y, int z, int layer, int blockId, int meta) {
        return setBlock(x, y, z, layer, blockId, meta);
    }

    @Override
    public Block getAndSetBlock(int x, int y, int z, int layer, Block block) {
        int fullId;
        BlockStateSnapshot state = null;
        int previous;
        try {
            this.writeLock.lock();

            StateBlockStorage storage;
            if (!this.hasLayerUnsafe(layer)) {
                if (block.getId() == BlockID.AIR) {
                    return Block.get(BlockID.AIR);
                }
                previous = BlockID.AIR;

                this.createLayerUnsafe(layer);

                storage = this.storages[layer];

                if (block instanceof BlockStorageContainer container) {
                    state = BlockStateMapping.get().getStateUnsafe(container.getStateNbt());
                }

                fullId = block.getFullId();
            } else {
                storage = this.storages[layer];
                previous = storage.get(x, y, z);

                if (block instanceof BlockStorageContainer container) {
                    state = BlockStateMapping.get().getStateUnsafe(container.getStateNbt());
                }

                fullId = block.getFullId();

                if (previous == fullId) {
                    return Block.fromFullId(previous);
                }
            }

            if (state != null) {
                storage.set(x, y, z, state);
            } else {
                storage.set(x, y, z, fullId);
            }

            dirty = true;
            this.saveRevision++;
            parent.get().onSubChunkBlockChanged(this, x, y, z, layer, previous, fullId);
        } finally {
            this.writeLock.unlock();
        }
        return Block.fromFullId(previous);
    }

    @Override
    public Block getAndSetBlock(int x, int y, int z, Block block) {
        return getAndSetBlock(x, y, z, 0, block);
    }

    @Override
    public boolean setFullBlockId(int x, int y, int z, int layer, int fullId) {
        try {
            this.writeLock.lock();

            StateBlockStorage storage;
            int previous;
            if (!this.hasLayerUnsafe(layer)) {
                if (fullId == BlockID.AIR) {
                    return false;
                }

                this.createLayerUnsafe(layer);

                storage = this.storages[layer];
                previous = BlockID.AIR;
            } else {
                storage = this.storages[layer];
                previous = storage.get(x, y, z);

                if (previous == fullId) {
                    return false;
                }
            }

            storage.set(x, y, z, fullId);

            dirty = true;
            this.saveRevision++;
            parent.get().onSubChunkBlockChanged(this, x, y, z, layer, previous, fullId);
            return true;
        } finally {
            this.writeLock.unlock();
        }
    }

    public boolean setBlock(int x, int y, int z, int layer, int blockId, int meta) {
        return setFullBlockId( x, y, z, layer, (blockId << Block.DATA_BITS) | (meta & Block.DATA_MASK));
    }

    @Override
    public int getBlockSkyLight(int x, int y, int z) {
        this.skyLightLock.lock();
        try {
            if (this.skyLight == null) {
                if (!hasSkyLight) {
                    return 0;
                } else if (compressedLight == null) {
                    return 15;
                }
                this.skyLight = getSkyLightArray();
            }
            int sl = this.skyLight[(y << 7) | (z << 3) | (x >> 1)] & 0xff;
            return (x & 1) == 0 ? sl & 0x0f : sl >> 4;
        } finally {
            this.skyLightLock.unlock();
        }
    }

    @Override
    public void setBlockSkyLight(int x, int y, int z, int level) {
        this.skyLightLock.lock();
        try {
            if (this.skyLight == null) {
                if (hasSkyLight && compressedLight != null) {
                    this.skyLight = getSkyLightArray();
                } else if (level == (hasSkyLight ? 15 : 0)) {
                    return;
                } else {
                    this.skyLight = new byte[2048];
                    if (hasSkyLight) {
                        Arrays.fill(this.skyLight, (byte) 0xFF);
                    }
                }
            }
            int i = (y << 7) | (z << 3) | (x >> 1);
            int old = this.skyLight[i] & 0xff;
            if ((x & 1) == 0) {
                this.skyLight[i] = (byte) ((old & 0xf0) | (level & 0x0f));
            } else {
                this.skyLight[i] = (byte) (((level & 0x0f) << 4) | (old & 0x0f));
            }
        } finally {
            this.skyLightLock.unlock();
        }
    }

    @Override
    public int getBlockLight(int x, int y, int z) {
        if (blockLight == null && !hasBlockLight) {
            return 0;
        }
        this.blockLight = getLightArray();
        int l = blockLight[(y << 7) | (z << 3) | (x >> 1)] & 0xff;
        if ((x & 1) == 0) {
            return l & 0x0f;
        }
        return l >> 4;
    }

    @Override
    public void setBlockLight(int x, int y, int z, int level) {
        if (this.blockLight == null) {
            if (hasBlockLight) {
                this.blockLight = getLightArray();
            } else if (level == 0) {
                return;
            } else {
                this.blockLight = new byte[2048];
            }
        }
        int i = (y << 7) | (z << 3) | (x >> 1);
        int old = this.blockLight[i] & 0xff;
        if ((x & 1) == 0) {
            this.blockLight[i] = (byte) ((old & 0xf0) | (level & 0x0f));
        } else {
            this.blockLight[i] = (byte) (((level & 0x0f) << 4) | (old & 0x0f));
        }
    }

    @Deprecated
    @Override
    public byte[] getIdExtraArray(int layer) {
        log.error("Deprecated method called: getIdExtraArray");
        // no longer supported
        return EMPTY_ID_ARRAY;
    }

    @Deprecated
    @Override
    public byte[] getIdArray(int layer) {
        log.error("Deprecated method called: getIdArray");
        // no longer supported
        return EMPTY_ID_ARRAY;
    }

    @Deprecated
    @Override
    public byte[] getIdArray() {
        log.error("Deprecated method called: getIdArray");
        // no longer supported
        return EMPTY_ID_ARRAY;
    }

    @Deprecated
    @Override
    public byte[] getDataArray() {
        log.error("Deprecated method called: getDataArray");
        // no longer supported
        return EMPTY_DATA_ARRAY;
    }

    @Deprecated
    @Override
    public byte[] getDataArray(int layer) {
        log.error("Deprecated method called: getDataArray");
        // no longer supported
        return EMPTY_DATA_ARRAY;
    }

    @Deprecated
    @Override
    public byte[] getDataExtraArray(int layer) {
        log.error("Deprecated method called: getDataExtraArray");
        // no longer supported
        return EMPTY_DATA_ARRAY;
    }

    @Override
    public byte[] getSkyLightArray() {
        if (skyLight != null) {
            return skyLight.clone();
        }

        if (!hasSkyLight) {
            return new byte[EmptyChunkSection.EMPTY_LIGHT_ARR.length];
        }

        if (compressedLight != null && inflate() && skyLight != null) {
            return skyLight.clone();
        }

        return EmptyChunkSection.EMPTY_SKY_LIGHT_ARR.clone();
    }

    private boolean inflate() {
        try {
            if (compressedLight != null && compressedLight.length != 0) {
                byte[] inflated = Zlib.inflate(compressedLight);
                blockLight = Arrays.copyOfRange(inflated, 0, 2048);
                if (inflated.length > 2048) {
                    skyLight = Arrays.copyOfRange(inflated, 2048, 4096);
                } else {
                    skyLight = new byte[2048];
                    if (hasSkyLight) {
                        Arrays.fill(skyLight, (byte) 0xFF);
                    }
                }
                compressedLight = null;
            } else {
                blockLight = new byte[2048];
                skyLight = new byte[2048];
                if (hasSkyLight) {
                    Arrays.fill(skyLight, (byte) 0xFF);
                }
            }
            return true;
        } catch (IOException e) {
            log.error("Failed to decompress a chunk section", e);
            return false;
        }
    }

    @Override
    public byte[] getLightArray() {
        if (this.blockLight != null) return this.blockLight;
        if (this.hasBlockLight) {
            this.inflate();
            if (this.blockLight != null) return this.blockLight;
        }
        return EmptyChunkSection.EMPTY_LIGHT_ARR;
    }

    @Override
    public boolean isEmpty() {
        try {
            this.readLock.lock();

            for (StateBlockStorage storage : this.storages) {
                if (storage == null) {
                    continue;
                }

                if (!storage.isEmpty()) {
                    return false;
                }
            }

            return true;
        } finally {
            this.readLock.unlock();
        }
    }

    @Override
    public boolean hasLayer(int layer) {
        try {
            this.readLock.lock();

            return this.hasLayerUnsafe(layer);
        } finally {
            this.readLock.unlock();
        }
    }

    @Override
    public byte[] getBytes(GameVersion gameVersion) {
        try {
            this.readLock.lock();

            //TODO: properly mv support
            byte[] ids = this.storages[0].getBlockIds();
            byte[] data = this.storages[0].getBlockData();
            byte[] merged = new byte[ids.length + data.length];
            System.arraycopy(ids, 0, merged, 0, ids.length);
            System.arraycopy(data, 0, merged, ids.length, data.length);
            if (gameVersion.getProtocol() < ProtocolInfo.v1_2_0) {
                ByteBuffer buffer = ByteBuffer.allocate(10240);
                byte[] skyLight = new byte[2048];
                byte[] blockLight = new byte[2048];
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        int i = (x << 7) | (z << 3);
                        for (int y = 0; y < 16; y += 2) {
                            int b1 = this.getBlockSkyLight(x, y, z);
                            int b2 = this.getBlockSkyLight(x, y + 1, z);
                            skyLight[i | (y >> 1)] = (byte) ((b2 << 4) | b1);
                            b1 = this.getBlockLight(x, y, z);
                            b2 = this.getBlockLight(x, y + 1, z);
                            blockLight[i | (y >> 1)] = (byte) ((b2 << 4) | b1);
                        }
                    }
                }
                return buffer
                        .put(merged)
                        .put(skyLight)
                        .put(blockLight)
                        .array();
            }
            return merged;
        } finally {
            this.readLock.unlock();
        }
    }

    @Override
    public int getMaximumLayer() {
        return 1;
    }

    @Deprecated
    @Override
    public CompoundTag toNBT() {
        log.error("Deprecated method called: LevelDBChunkSection#toNBT()");
        return null;
    }

    protected boolean hasLayerUnsafe(int layer) {
        if (layer >= this.storages.length) {
            return false;
        }
        return this.storages[layer] != null;
    }

    /**
     * 无锁读用的层存储;缺失的层按空气处理。
     * <p>
     * Layer storage for lock-free reads; a missing layer reads as air.
     */
    @Nullable
    public final StateBlockStorage storageForLayer(int layer) {
        StateBlockStorage[] storages = this.storages;
        return layer < storages.length ? storages[layer] : null;
    }

    protected void createLayer(int layer) {
        try {
            this.writeLock.lock();

            this.createLayerUnsafe(layer);
        } finally {
            this.writeLock.unlock();
        }
    }

    protected void createLayerUnsafe(int layer) {
        // 复制到新数组后一次 volatile 写发布:读者要么看不到新层,要么看到构造完整的层。
        // Copy into a fresh array and publish with one volatile store: a reader either misses
        // the new layer or sees fully constructed storages, never a half-built one.
        StateBlockStorage[] current = this.storages;
        StateBlockStorage[] storages = Arrays.copyOf(current, Math.max(current.length, layer + 1));

        for (int i = layer; i >= 0; i--) {
            if (storages[i] != null) {
                continue;
            }
            storages[i] = new StateBlockStorage();
        }
        this.storages = storages;
    }

    @Override
    public void writeTo(GameVersion gameVersion, BinaryStream stream, boolean antiXray) {
        try {
            this.readLock.lock();

            int layers = this.hasLayer(1) ? 2 : 1;

            if (gameVersion.getProtocol() >= ProtocolInfo.v1_19_80) {
                stream.putByte((byte) 9);
                stream.putByte((byte) layers);
                stream.putByte((byte) this.y);
            } else if (gameVersion.getProtocol() >= ProtocolInfo.v1_4_0) {
                stream.putByte((byte) 8);
                stream.putByte((byte) layers);
            } else {
                // 1.2.13 uses the single-layer paletted subchunk (format 1).
                stream.putByte((byte) 1);
                StateBlockStorage storage = this.storageForLayer(0);
                if (storage == null) {
                    storage = new StateBlockStorage();
                }
                storage.writeTo(gameVersion, stream, antiXray);
                return;
            }

            for (int i = 0; i < layers; i++) {
                this.storages[i].writeTo(gameVersion, stream, antiXray);
            }
        } finally {
            this.readLock.unlock();
        }
    }

    @Override
    public boolean mayHaveRandomTickBlocks() {
        // Legacy subclasses may expose ticking blocks through their virtual reads.
        if (this.getClass() != LevelDBChunkSection.class) {
            return true;
        }
        StateBlockStorage[] current = this.storages;
        StateBlockStorage storage = current.length == 0 ? null : current[0];
        if (storage != null && storage == this.randomTickStorage
                && storage.getVersion() == this.randomTickStorageVersion) {
            return true;
        }
        // A busy writer is not evidence of an empty section. Fall back to the usual samples.
        if (!this.readLock.tryLock()) {
            return true;
        }
        try {
            storage = this.hasLayerUnsafe(0) ? this.storages[0] : null;
            if (storage != null && storage.mayHaveRandomTickBlocks()) {
                this.randomTickStorageVersion = storage.getVersion();
                this.randomTickStorage = storage;
                return true;
            }
            // Never memoize a negative: borrowed data and dynamic mappings can change
            // without the storage mutation counter.
            this.randomTickStorage = null;
            return false;
        } finally {
            this.readLock.unlock();
        }
    }


    public StateBlockStorage[] getStorages() {
        return storages;
    }

    @Override
    public boolean compress() {
        try {
            this.writeLock.lock();

            if (this.isEmpty()) {
                return false;
            }

            boolean dirty = false;
            boolean checkRemove = true;
            for (int i = this.storages.length - 1; i >= 0; i--) {
                StateBlockStorage storage = this.storages[i];
                if (storage == null) {
                    continue;
                }
                dirty |= storage.compress();

                if (checkRemove) {
                    if (storage.isEmpty() && i > 0) {
                        this.storages = Arrays.copyOfRange(this.storages, 0, i);
                    } else {
                        checkRemove = false;
                    }
                }
            }

            if (blockLight != null) {
                byte[] arr1 = blockLight;
                hasBlockLight = !Utils.isByteArrayEmpty(arr1);
                byte[] arr2;
                this.skyLightLock.lock();
                try {
                    if (skyLight != null) {
                        arr2 = skyLight;
                        hasSkyLight = !Utils.isByteArrayEmpty(arr2);
                    } else if (hasSkyLight) {
                        arr2 = EmptyChunkSection.EMPTY_SKY_LIGHT_ARR;
                    } else {
                        arr2 = EmptyChunkSection.EMPTY_LIGHT_ARR;
                    }
                    skyLight = null;
                } finally {
                    this.skyLightLock.unlock();
                }
                blockLight = null;
                byte[] toDeflate = null;
                if (hasBlockLight && hasSkyLight && arr2 != EmptyChunkSection.EMPTY_SKY_LIGHT_ARR) {
                    toDeflate = Binary.appendBytes(arr1, arr2);
                } else if (hasBlockLight) {
                    toDeflate = arr1;
                }
                if (toDeflate != null) {
                    try {
                        compressedLight = Zlib.deflate(toDeflate, 1);
                        dirty = true;
                    } catch (Exception e) {
                        log.error("Error compressing the light data", e);
                    }
                }
            }

            this.dirty |= dirty;
            if (dirty) this.saveRevision++;

            return dirty;
        } finally {
            this.writeLock.unlock();
        }
    }

    @Override
    public ChunkSection copy() {
        try {
            this.readLock.lock();

            int count = this.storages.length;
            StateBlockStorage[] storages = new StateBlockStorage[count];
            for (int i = 0; i < count; i++) {
                StateBlockStorage storage = this.storages[i];
                if (storage == null) {
                    continue;
                }
                storages[i] = storage.copy();
            }
            this.skyLightLock.lock();
            try {
                byte[] copiedSkyLight = this.skyLight == null ? null : this.skyLight.clone();
                return new LevelDBChunkSection(null, this.y, storages,
                        this.blockLight == null ? null : this.blockLight.clone(), copiedSkyLight,
                        this.compressedLight == null ? null : this.compressedLight.clone(),
                        this.hasBlockLight, this.hasSkyLight);
            } finally {
                this.skyLightLock.unlock();
            }
        } finally {
            this.readLock.unlock();
        }
    }

    @Override
    public boolean isDirty() {
        this.readLock.lock();
        try {
            return this.dirty || this.savedToken != null && !this.savedToken.sameStorageRevision();
        } finally {
            this.readLock.unlock();
        }
    }

    @Override
    public void setDirty() {
        this.writeLock.lock();
        try {
            this.dirty = true;
            this.saveRevision++;
        } finally {
            this.writeLock.unlock();
        }
    }

    /** Capture bytes and their exact ownership/revision together; no section lock escapes. */
    public SaveToken captureSave(Chunk owner, int sectionY, Consumer<StateBlockStorage[]> encode) {
        this.readLock.lock();
        try {
            if (!this.dirty && (this.savedToken == null || this.savedToken.matches(owner, sectionY))) return null;
            SaveToken token = new SaveToken(owner, sectionY);
            encode.accept(this.storages);
            return token;
        } finally {
            this.readLock.unlock();
        }
    }

    /** An ACK token retains neither an unloaded chunk nor its provider after the batch is gone. */
    public final class SaveToken {
        private final WeakReference<Chunk> owner;
        private final WeakReference<cn.nukkit.level.format.LevelProvider> provider;
        private final int x, z, sectionY;
        private final long revision;
        private final StateBlockStorage[] storages;
        private final int[] versions;

        private SaveToken(Chunk owner, int sectionY) {
            this.owner = new WeakReference<>(owner);
            this.provider = new WeakReference<>(owner.getProvider());
            this.x = owner.getX();
            this.z = owner.getZ();
            this.sectionY = sectionY;
            this.revision = saveRevision;
            this.storages = LevelDBChunkSection.this.storages.clone();
            this.versions = new int[this.storages.length];
            for (int i = 0; i < this.storages.length; i++) {
                this.versions[i] = this.storages[i] == null ? 0 : this.storages[i].getVersion();
            }
        }

        private boolean sameStorageRevision() {
            if (this.revision != saveRevision || this.storages.length != LevelDBChunkSection.this.storages.length) return false;
            for (int i = 0; i < this.storages.length; i++) {
                if (this.storages[i] != LevelDBChunkSection.this.storages[i]
                        || this.storages[i] != null && this.versions[i] != this.storages[i].getVersion()) return false;
            }
            return true;
        }

        private boolean matches(Chunk current, int y) {
            return current != null && this.owner.get() == current && this.provider.get() == current.getProvider()
                    && this.x == current.getX() && this.z == current.getZ() && this.sectionY == y
                    && sameStorageRevision();
        }

        /** Called only after successful DB.write; never wait behind main-thread section work. */
        public void acknowledge() {
            if (!writeLock.tryLock()) return;
            try {
                LevelDBChunk current = getParent();
                if (matches(current, this.sectionY) && current.getSection(this.sectionY) == LevelDBChunkSection.this) {
                    dirty = false;
                    savedToken = this;
                }
            } finally {
                writeLock.unlock();
            }
        }
    }

    @Override
    public boolean mayContainBlockIds(IntSet blockIds) {
        this.readLock.lock();
        try {
            // Migration has always read layer 0; waterlogged/extra-layer blocks do not widen it.
            return this.hasLayerUnsafe(0)
                    ? this.storages[0].mayContainBlockIds(blockIds)
                    : blockIds.contains(Block.AIR);
        } finally {
            this.readLock.unlock();
        }
    }

    @Override
    public boolean maybeHasLightSource() {
        try {
            this.readLock.lock();

            for (StateBlockStorage storage : this.storages) {
                if (storage != null && storage.maybeHasLightSource()) {
                    return true;
                }
            }
            return false;
        } finally {
            this.readLock.unlock();
        }
    }

    public boolean hasNonEmptyLayer1() {
        this.readLock.lock();
        try {
            StateBlockStorage[] cur = this.storages;
            if (cur == null || cur.length < 2 || cur[1] == null) {
                return false;
            }
            StateBlockStorage layer1 = cur[1];
            return !layer1.isEmpty() || layer1.get(0) != 0;
        } finally {
            this.readLock.unlock();
        }
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public StateBlockStorage layer0StorageOrNull() {
        StateBlockStorage[] cur = this.storages;
        return (cur != null && cur.length > 0) ? cur[0] : null;
    }

    int scanHeightMapSectionNative(NukkitNativeBackend backend, int secBaseY, int loY, int hiY,
                                   byte[] palScratch, long[] unresolvedIo4, int[] heightsOut256) {
        this.readLock.lock();
        try {
            StateBlockStorage[] cur = this.storages;
            StateBlockStorage s0 = (cur != null && cur.length > 0) ? cur[0] : null;
            if (s0 == null) {
                return Long.bitCount(unresolvedIo4[0]) + Long.bitCount(unresolvedIo4[1])
                        + Long.bitCount(unresolvedIo4[2]) + Long.bitCount(unresolvedIo4[3]);
            }
            return s0.scanHeightMapSectionNative(backend, secBaseY, loY, hiY, palScratch, unresolvedIo4, heightsOut256);
        } finally {
            this.readLock.unlock();
        }
    }

    static byte airSkyLightAttenuation() {
        if (!Block.isBlockTransparentById(BlockID.AIR)) {
            return (byte) 255;
        }
        if (Block.getBlockDiffusesSkyLight(BlockID.AIR)) {
            return 1;
        }
        int f = Block.getBlockLightFilter(BlockID.AIR);
        return (f >= 0 && f <= 15) ? (byte) f : 1;
    }

    boolean canPopulateSkyLightSectionNative() {
        this.readLock.lock();
        try {
            return this.compressedLight == null;
        } finally {
            this.readLock.unlock();
        }
    }

    boolean isImplicitZeroSkyLight() {
        return this.skyLight == null && !this.hasSkyLight && this.compressedLight == null;
    }

    int stageSkyLightSectionNative(NukkitNativeBackend backend,
                                   byte[] palScratch, int[] top256,
                                   int secBottom, int localLo, int localHi,
                                   int[] nextLight256, int[] nextDecrease256, int[] zeroTop256,
                                   byte[] skyIo2048) {
        this.readLock.lock();
        try {
            if (this.compressedLight != null) {
                return -1;
            }
            byte[] existingSl = this.skyLight;
            if (existingSl != null) {
                System.arraycopy(existingSl, 0, skyIo2048, 0, 2048);
            } else if (this.hasSkyLight) {
                Arrays.fill(skyIo2048, (byte) 0xFF);
            } else {
                Arrays.fill(skyIo2048, (byte) 0);
            }
            boolean skipAboveTop = existingSl == null && this.hasSkyLight;
            StateBlockStorage[] cur = this.storages;
            StateBlockStorage s0 = (cur != null && cur.length > 0) ? cur[0] : null;
            if (s0 == null) {
                palScratch[0] = airSkyLightAttenuation();
                return backend.chunkPopulateSkyLight(
                        null, 0, 0, 0,
                        skipAboveTop, false,
                        palScratch, 1,
                        top256, secBottom, localLo, localHi,
                        nextLight256, nextDecrease256, zeroTop256,
                        skyIo2048);
            }
            return s0.tryPopulateSkyLightNative(
                    backend, skipAboveTop, palScratch, top256,
                    secBottom, localLo, localHi,
                    nextLight256, nextDecrease256, zeroTop256, skyIo2048);
        } finally {
            this.readLock.unlock();
        }
    }

    private static boolean isAllBytes(byte[] arr, byte val) {
        for (int i = 0; i < arr.length; i++) {
            if (arr[i] != val) {
                return false;
            }
        }
        return true;
    }

    void commitNativeSkyLight(byte[] stagedSky) {
        this.skyLightLock.lock();
        try {
            byte[] existing = this.skyLight;
            if (existing != null) {
                System.arraycopy(stagedSky, 0, existing, 0, 2048);
                return;
            }
            if (this.compressedLight == null) {
                if (this.hasSkyLight && isAllBytes(stagedSky, (byte) 0xFF)) {
                    return;
                }
                if (!this.hasSkyLight && isAllBytes(stagedSky, (byte) 0)) {
                    return;
                }
            }
            this.skyLight = stagedSky;
        } finally {
            this.skyLightLock.unlock();
        }
    }

    void fillSkyLightZero() {
        this.skyLightLock.lock();
        try {
            if (this.skyLight == null) {
                if (!this.hasSkyLight && this.compressedLight == null) {
                    return;
                }
                if (this.hasSkyLight && this.compressedLight != null) {
                    this.skyLight = this.getSkyLightArray();
                } else {
                    this.skyLight = new byte[2048];
                    return;
                }
            }
            Arrays.fill(this.skyLight, (byte) 0);
        } finally {
            this.skyLightLock.unlock();
        }
    }

    void fillSkyLightZeroColumns(int[] zeroTopY, int secBottom, int localLow) {
        this.skyLightLock.lock();
        try {
            if (this.skyLight == null) {
                if (!this.hasSkyLight && this.compressedLight == null) {
                    return;
                }
                if (this.hasSkyLight && this.compressedLight != null) {
                    this.skyLight = this.getSkyLightArray();
                } else {
                    this.skyLight = new byte[2048];
                    if (this.hasSkyLight) {
                        Arrays.fill(this.skyLight, (byte) 0xFF);
                    }
                }
            }
            byte[] sl = this.skyLight;
            for (int lz = 0; lz < 16; lz++) {
                int row = lz << 4;
                int zOff = lz << 3;
                for (int lx = 0; lx < 16; lx++) {
                    int topZero = zeroTopY[row | lx];
                    if (topZero < secBottom + localLow) {
                        continue;
                    }
                    int localHigh = Math.min(15, topZero - secBottom);
                    int byteCol = zOff | (lx >> 1);
                    int mask = (lx & 1) == 0 ? 0xF0 : 0x0F;
                    for (int ly = localHigh; ly >= localLow; --ly) {
                        int idx = (ly << 7) | byteCol;
                        sl[idx] = (byte) (sl[idx] & mask);
                    }
                }
            }
        } finally {
            this.skyLightLock.unlock();
        }
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public long getSaveRevision() {
        return this.saveRevision;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public boolean hasCompressedLight() {
        return this.compressedLight != null;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public boolean canStageRuntimeBlockLight() {
        if (this.getClass() != LevelDBChunkSection.class) {
            return false;
        }
        this.readLock.lock();
        try {
            return this.compressedLight == null && !(this.blockLight == null && this.hasBlockLight);
        } finally {
            this.readLock.unlock();
        }
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public boolean stageRuntimeBlockLightSection(int slot, int[] secMeta,
                                                 int[][] wordsHolder, int[] wordsCursor,
                                                 byte[][] palHolder, int[] palCursor,
                                                 byte[] allBlIo) {
        if (this.getClass() != LevelDBChunkSection.class || this.compressedLight != null) {
            return false;
        }
        this.readLock.lock();
        try {
            if (this.compressedLight != null) {
                return false;
            }
            byte[] existingBl = this.blockLight;
            if (existingBl == null && this.hasBlockLight) {
                return false;
            }
            int flags = (15 << 12);
            if (existingBl != null) {
                flags |= NukkitNativeBackend.BL_SEC_FLAG_HAS_EXISTING_BL;
                System.arraycopy(existingBl, 0, allBlIo, slot << 11, 2048);
            }
            StateBlockStorage[] cur = this.storages;
            StateBlockStorage s0 = (cur != null && cur.length > 0) ? cur[0] : null;
            if (s0 == null) {
                int base = slot * 7;
                secMeta[base] = flags | NukkitNativeBackend.BL_SEC_FLAG_EMPTY;
                secMeta[base + 1] = 0;
                secMeta[base + 2] = 0;
                secMeta[base + 3] = 0;
                secMeta[base + 4] = 0;
                secMeta[base + 5] = 0;
                secMeta[base + 6] = 0;
                return true;
            }
            return s0.stageRuntimeLightFilterForNative(
                    slot, flags, secMeta,
                    wordsHolder, wordsCursor,
                    palHolder, palCursor);
        } finally {
            this.readLock.unlock();
        }
    }

    void commitStagedBlockLight(byte[] allBlIo, int off) {
        this.writeLock.lock();
        try {
            byte[] existing = this.blockLight;
            if (existing != null) {
                System.arraycopy(allBlIo, off, existing, 0, 2048);
            } else {
                this.blockLight = Arrays.copyOfRange(allBlIo, off, off + 2048);
            }
            this.hasBlockLight = true;
            this.dirty = true;
            this.saveRevision++;
        } finally {
            this.writeLock.unlock();
        }
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public int checkBeaconMineralLayerNative(NukkitNativeBackend backend, int x0, int ly, int z0, int x1, int z1) {
        if (this.getClass() != LevelDBChunkSection.class) {
            return -1;
        }
        StateBlockStorage s0 = this.layer0StorageOrNull();
        if (s0 == null) {
            return 0;
        }
        int res = s0.checkPaletteMaskBoxOptimistic(backend, false, x0, ly, z0, x1, ly, z1);
        return this.layer0StorageOrNull() == s0 ? res : -1;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public int checkSkyTransparentColumnNative(NukkitNativeBackend backend, int lx, int lz, int y0, int y1) {
        if (this.getClass() != LevelDBChunkSection.class) {
            return -1;
        }
        StateBlockStorage s0 = this.layer0StorageOrNull();
        if (s0 == null) {
            return Block.isBlockTransparentById(BlockID.AIR) ? 1 : 0;
        }
        int res = s0.checkPaletteMaskBoxOptimistic(backend, true, lx, y0, lz, lx, y1, lz);
        return this.layer0StorageOrNull() == s0 ? res : -1;
    }

}
