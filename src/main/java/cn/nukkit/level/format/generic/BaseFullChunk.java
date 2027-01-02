package cn.nukkit.level.format.generic;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockEntityHolder;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityDecoratedPot;
import cn.nukkit.blockentity.PersistentDataContainerBlockEntity;
import cn.nukkit.entity.Entity;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.GeneratedEdits;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.EntityPresenceIndex;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.leveldb.serializer.EntityNbtAdapter;
import cn.nukkit.level.format.leveldb.serializer.EntityNbtLoadStatus;
import cn.nukkit.level.format.leveldb.structure.BlockStateSnapshot;
import cn.nukkit.level.persistence.PersistentDataContainer;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.NukkitMath;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.NumberTag;
import cn.nukkit.nbt.tag.Tag;
import cn.nukkit.network.protocol.BatchPacket;
import cn.nukkit.utils.collection.nb.Long2ObjectNonBlockingMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.jetbrains.annotations.ApiStatus;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongFieldUpdater;
import java.util.function.BiConsumer;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public abstract class BaseFullChunk implements FullChunk, ChunkManager {

    private static final AtomicLongFieldUpdater<BaseFullChunk> MODIFICATION_VERSION_UPDATER =
            AtomicLongFieldUpdater.newUpdater(BaseFullChunk.class, "modificationVersion");

    protected Long2ObjectNonBlockingMap<Entity> entities;

    private volatile PickupEntityIndex pickupEntityIndex;

    private transient volatile WeakReference<BaseFullChunk> lookupReference;
    private transient WeakReference<BlockChanges> blockChanges;
    private final transient GeneratedEdits.Revision generatedEditRevision = new GeneratedEdits.Revision();

    protected Long2ObjectNonBlockingMap<BlockEntity> tiles;

    private transient boolean hasDecoratedPots;

    protected Long2ObjectNonBlockingMap<BlockEntity> tileList;

    /**
     * 方块实体的 section 索引（key = 世界 section Y，((int) y) >> 4）：子区块序列化按段取用，
     * 免去每个子区块全列扫描。懒构建缓存，增删经 {@link #blockEntityRevision} 失效；
     * clone/转换路径直接 putAll 到全新 chunk，缓存为 null 会整体重建，无失同步步风险。
     * <p>
     * Section index of block entities (key = world section Y, ((int) y) >> 4): sub-chunk
     * serialization reads one section instead of scanning the whole column. Lazily built
     * and cached, invalidated on add/remove via {@link #blockEntityRevision}; clone and
     * conversion paths putAll into fresh chunks whose null cache rebuilds wholly, so they
     * cannot desynchronize.
     */
    private transient Int2ObjectOpenHashMap<List<BlockEntity>> blockEntitiesBySection;

    /**
     * 方块实体增删的失效版本号。写入方必须先完成全部 tiles 写入再自增——读到新 revision
     * 的并发读者才能保证看到新数据（seqlock 先数据后版本；AtomicInteger 提供 volatile 发布）。
     * <p>
     * Invalidation version for block entity add/remove. Writers must finish all tiles
     * writes before incrementing, so a concurrent reader that observes the new revision
     * is guaranteed to see the new data (seqlock: data first, then version; the
     * AtomicInteger provides volatile publication).
     */
    private final transient AtomicInteger blockEntityRevision = new AtomicInteger();

    private transient int blockEntitiesBySectionRevision;

    /**
     * encoded as:
     *
     * (x &lt;&lt; 4) | z
     */
    protected byte[] biomes;

    protected byte[] blocks;

    protected byte[] data;

    protected byte[] skyLight;

    protected byte[] blockLight;

    protected short[] heightMap;

    protected List<CompoundTag> NBTtiles;

    /**
     * Raw NBT of tiles that failed to construct at load time (unregistered/unknown id, or a
     * constructor that threw). Retained verbatim and round-tripped on save so foreign/modded
     * tile data is not silently destroyed. Keyed by the same packed local index as {@link #tileList}.
     */
    protected Long2ObjectNonBlockingMap<CompoundTag> unknownTiles;

    protected List<CompoundTag> NBTentities;

    /**
     * Raw entity NBT that could not be converted into a live Nukkit entity at load time
     * (unregistered/unknown id, e.g. residual custom entities from a removed plugin).
     * <p>
     * 仅在 {@link #initChunk()} 阶段由 {@code PRESERVE_ONLY} 状态填充；Anvil 等不支持
     * 独立 actor 存储的格式在 {@code toNBT()} 时将其原样回写，避免存档数据在保存周期丢失（issue #800）。
     */
    protected List<CompoundTag> preservedEntityNbt = Collections.emptyList();

    /**
     * 解码阶段(可能在异步线程)解析出的待调度方块更新;坐标/Level 字段在 {@link #initChunk()}(主线程)才设置并调用 scheduleUpdate,避免异步线程触碰 Level 游戏状态
     * <p>
     * Block updates parsed during decode (potentially off-thread); position/Level are filled in {@link #initChunk()} (main thread) before scheduleUpdate, so the off-thread path never touches Level game state
     */
    protected List<PendingBlockUpdate> pendingBlockUpdates;

    protected Map<Integer, Integer> extraData;

    protected LevelProvider provider;
    protected Class<? extends LevelProvider> providerClass;

    private int x;
    private int z;
    private long hash;

    protected AtomicLong changes = new AtomicLong();
    private volatile long modificationVersion;
    // 自然更新期间非空；生成任务用它收集改动。Set during natural updates. Generation uses it to collect its edits.
    private static final ThreadLocal<GeneratedEdits> NATURAL_UPDATE = new ThreadLocal<>();
    private static final GeneratedEdits UNTRACKED = new GeneratedEdits() {
        @Override
        public void record(BaseFullChunk chunk, int x, int y, int z, int layer) {
        }
    };
    private volatile boolean structureProtected;
    private volatile boolean structureLightPending;
    private boolean structuresToResume;
    private volatile Map<String, Long> pendingStructures = Map.of();

    private volatile int terrainVersion;

    protected boolean isInit;

    protected boolean lightPopulated;

    /**
     * 1.26.50 前保存的连接/角落位缺失，区块发送前需按邻居重算一次；随状态升级落盘自然清除。
     * <p>
     * Connection/corner bits predate 1.26.50 and must be recomputed from neighbours before the
     * chunk is sent; clears naturally once the upgraded state is saved.
     */
    protected boolean needsLegacyConnectionFix;

    /**
     * 会话内已成功重算过连接/角落位（内存态，不落盘）：Anvil 每次进程启动只需重算一次，
     * 避免每次区块请求都触发全量扫描。
     * <p>
     * Connections were successfully recomputed this process (in-memory only, never persisted):
     * Anvil recomputes once per process start instead of a full scan on every chunk request.
     */
    protected boolean legacyConnectionsFixed;

    private transient int terrainWaitTicks;
    private transient int lastTerrainWaitTick = -1;

    protected Map<GameVersion, BatchPacket> chunkPackets;

    // 跨区块扫描时复用弱引用，避免线程缓存延长区块的生命周期。
    // Reuse the reference across lookups without keeping chunks alive in thread-local caches.
    final WeakReference<BaseFullChunk> lookupReference() {
        WeakReference<BaseFullChunk> ref = lookupReference;
        if (ref == null) {
            ref = new WeakReference<>(this);
            lookupReference = ref;
        }
        return ref;
    }

    @Override
    public BaseFullChunk clone() {
        if (this.entities != null) this.entityIndex();
        BaseFullChunk chunk;
        try {
            chunk = (BaseFullChunk) super.clone();
            chunk.lookupReference = null;
            chunk.blockChanges = null;
        } catch (CloneNotSupportedException e) {
            return null;
        }
        if (this.biomes != null) {
            chunk.biomes = this.biomes.clone();
        }

        if (this.blocks != null) {
            chunk.blocks = this.blocks.clone();
        }

        if (this.data != null) {
            chunk.data = this.data.clone();
        }

        if (this.skyLight != null) {
            chunk.skyLight = this.skyLight.clone();
        }

        if (this.blockLight != null) {
            chunk.blockLight = this.blockLight.clone();
        }

        if (this.heightMap != null) {
            chunk.heightMap = this.getHeightMapArray().clone();
        }
        chunk.changes = new AtomicLong(this.changes.get());
        return chunk;
    }

    /**
     * 光照副本挂载时由 Level 从当前区块迁移实体，避免恢复快照中已离开的玩家或已移除的方块实体。
     * <p>
     * Level migrates live registrations at mount time. Discard snapshot references to departed
     * players and removed block entities without mutating the source chunk.
     */
    public void detachRuntimeContainers() {
        this.entities = null;
        this.pickupEntityIndex = null;
        this.tiles = null;
        this.hasDecoratedPots = false;
        this.tileList = null;
        this.blockEntitiesBySection = null;

        if (this.unknownTiles != null) {
            Long2ObjectNonBlockingMap<CompoundTag> unknownTiles = new Long2ObjectNonBlockingMap<>();
            unknownTiles.putAll(this.unknownTiles);
            this.unknownTiles = unknownTiles;
        }

        this.extraData = this.extraData == null ? null : new HashMap<>(this.extraData);
    }

    protected BaseFullChunk cloneForChunkSending() {
        BaseFullChunk chunk;
        try {
            chunk = (BaseFullChunk)super.clone();
            chunk.lookupReference = null;
            chunk.blockChanges = null;
        } catch (CloneNotSupportedException e) {
            return null;
        }
        chunk.changes = new AtomicLong(this.changes.get());

        if (this.tiles != null) {
            chunk.tiles = new Long2ObjectNonBlockingMap<>();
            chunk.tiles.putAll(this.tiles);
        }

        chunk.entities = null;
        chunk.pickupEntityIndex = null;
        chunk.tileList = null;
        chunk.NBTentities = null;
        chunk.NBTtiles = null;
        chunk.unknownTiles = null;
        chunk.extraData = null;
        chunk.pendingBlockUpdates = null;
        return chunk;
    }

    @Deprecated
    public void setChunkPacket(int protocol, BatchPacket packet) {
        this.setChunkPacket(GameVersion.byProtocol(protocol, Server.getInstance().onlyNetEaseMode), packet);
    }

    public void setChunkPacket(GameVersion protocol, BatchPacket packet) {
        if (packet != null) {
            packet.trim();
            if (this.chunkPackets == null) {
                this.chunkPackets = new Object2ObjectOpenHashMap<>();
            }
            this.chunkPackets.put(protocol, packet);
        }
    }

    @Deprecated
    public BatchPacket getChunkPacket(int protocol) {
        return getChunkPacket(GameVersion.byProtocol(protocol, Server.getInstance().onlyNetEaseMode));
    }

    public BatchPacket getChunkPacket(GameVersion protocol) {
        if (this.chunkPackets == null) {
            return null;
        }
        BatchPacket pk = this.chunkPackets.get(protocol);
        if (pk != null) {
            pk.trim();
        }
        return pk;
    }

    /** Main-thread lifecycle query: native entity and block-entity initialization has completed. */
    public boolean isInitialized() {
        return this.isInit;
    }

    @Override
    public void initChunk() {
        LevelProvider initProviderTemp = this.getProvider();
        if (initProviderTemp != null && initProviderTemp.getLevel() != null && !this.isInit) {
            boolean changed = this.hasChanged();
            if (this.NBTentities != null) {
                for (CompoundTag nbt : NBTentities) {
                    // 复用 LevelDB 路径的归一化逻辑：无法识别/无效的实体 NBT 不创建实体
                    // Reuse the LevelDB normalization: unrecognized/invalid entity NBT does not create a live entity
                    EntityNbtLoadStatus status = EntityNbtAdapter.normalizeForNukkitLoad(nbt);
                    if (status != EntityNbtLoadStatus.LOADABLE) {
                        // PRESERVE_ONLY：保留原始 NBT，让保存周期回写，避免静默丢失存档数据（issue #800）
                        // PRESERVE_ONLY: retain raw NBT so the save cycle can write it back instead of silently dropping saved data
                        if (status == EntityNbtLoadStatus.PRESERVE_ONLY) {
                            if (this.preservedEntityNbt.isEmpty()) {
                                this.preservedEntityNbt = new ArrayList<>();
                            }
                            this.preservedEntityNbt.add(nbt);
                        }
                        changed = true;
                        continue;
                    }
                    ListTag<? extends Tag> pos = nbt.getList("Pos");
                    if (NukkitMath.floorDouble(((NumberTag<?>) pos.get(0)).getData().doubleValue()) >> 4 != this.x || NukkitMath.floorDouble(((NumberTag<?>) pos.get(2)).getData().doubleValue()) >> 4 != this.z) {
                        changed = true;
                        continue;
                    }
                    Entity entity = Entity.createEntity(nbt.getString("id"), this, nbt);
                    if (entity != null) {
                        changed = true;
                    }
                }
                this.NBTentities = null;
            }

            if (this.NBTtiles != null) {
                for (CompoundTag nbt : NBTtiles) {
                    if (nbt != null) {
                        if (!nbt.contains("id")) {
                            changed = true;
                            continue;
                        }
                        if ((nbt.getInt("x") >> 4) != this.x || ((nbt.getInt("z") >> 4) != this.z)) {
                            changed = true;
                            continue;
                        }
                        String id = nbt.getString("id");
                        int legacyNameIndex = id.indexOf("BlockEntity");
                        if (legacyNameIndex >= 0) {
                            // Strip only the first marker, including legacy embedded names.
                            id = id.substring(0, legacyNameIndex) + id.substring(legacyNameIndex + "BlockEntity".length());
                        }
                        BlockEntity blockEntity = BlockEntity.createBlockEntity(id, this, nbt);
                        if (blockEntity == null) {
                            // Valid id and coordinates, but the tile type could not be built
                            // (unregistered/unknown type such as a modded or custom tile, or a
                            // constructor that threw). Retain the raw NBT so it is round-tripped on
                            // save instead of being permanently deleted. Do NOT set changed=true:
                            // force-marking the chunk dirty here is exactly what turned a transient
                            // load failure into permanent, irreversible data loss.
                            this.retainUnknownTile(nbt);
                        }
                    }
                }
                this.NBTtiles = null;
            }

            this.replayDeferredBlockUpdates();

            this.setChanged(changed);

            this.isInit = true;
        }
    }

    /**
     * 在主线程回放解码阶段暂存的方块更新调度,与 Entity/Tile 的延迟初始化模式对齐
     * <p>
     * Replay deferred block-update scheduling on the main thread, mirroring the deferred init pattern used for entities/tiles
     */
    public void replayDeferredBlockUpdates() {
        List<PendingBlockUpdate> updates = this.pendingBlockUpdates;
        if (updates == null) return;
        if (updates.isEmpty()) {
            this.pendingBlockUpdates = null;
            return;
        }
        LevelProvider providerTemp = this.provider;
        Level levelTemp = providerTemp == null ? null : providerTemp.getLevel();
        if (levelTemp == null) {
            this.pendingBlockUpdates = null;
            return;
        }
        for (PendingBlockUpdate update : updates) {
            update.apply(levelTemp);
        }
        this.pendingBlockUpdates = null;
    }

    /**
     * 供跨包 provider 在解码阶段(可能在异步线程)暂存解析出的方块更新;{@link #initChunk()}(主线程)回放后清空
     * <p>
     * Lets a cross-package provider stash parsed block updates at decode time (potentially off-thread); {@link #initChunk()} (main thread) replays and clears them
     */
    public void setPendingBlockUpdates(List<PendingBlockUpdate> updates) {
        this.pendingBlockUpdates = updates;
    }

    /**
     * 返回尚未在主线程回放的方块更新。
     * <p>
     * Returns block updates that have not yet been replayed on the main thread.
     */
    public List<PendingBlockUpdate> getDeferredBlockUpdates() {
        return this.pendingBlockUpdates;
    }

    /**
     * 解码阶段收集的待调度方块更新载体:仅保存方块身份与计时,坐标/Level 字段延迟到主线程回放时设置
     * <p>
     * Carrier for a deferred block update captured at decode time: holds only block identity and timing; position/Level are applied during main-thread replay
     */
    public static final class PendingBlockUpdate {
        private final Block block;
        private final int x;
        private final int y;
        private final int z;
        private final int layer;
        private final int delay;
        private final int priority;

        public PendingBlockUpdate(Block block, int x, int y, int z, int delay, int priority) {
            this(block, x, y, z, 0, delay, priority);
        }

        public PendingBlockUpdate(Block block, int x, int y, int z, int layer, int delay, int priority) {
            this.block = block;
            this.x = x;
            this.y = y;
            this.z = z;
            this.layer = layer;
            this.delay = delay;
            this.priority = priority;
        }

        void apply(Level level) {
            Block block = this.block;
            block.x = this.x;
            block.y = this.y;
            block.z = this.z;
            block.layer = this.layer;
            block.level = level;
            level.scheduleUpdate(block, block, this.delay, this.priority, false);
        }

        public Block getBlock() {
            return this.block;
        }

        public int getX() {
            return this.x;
        }

        public int getY() {
            return this.y;
        }

        public int getZ() {
            return this.z;
        }

        public int getDelay() {
            return this.delay;
        }

        public int getPriority() {
            return this.priority;
        }

    }

    @Override
    public final long getIndex() {
        return hash;
    }

    @Override
    public final int getX() {
        return x;
    }

    @Override
    public final int getZ() {
        return z;
    }

    @Override
    public void setPosition(int x, int z) {
        this.x = x;
        this.z = z;
        this.hash = Level.chunkHash(x, z);
    }

    @Override
    public final void setX(int x) {
        this.x = x;
        this.hash = Level.chunkHash(x, z);
    }

    @Override
    public final void setZ(int z) {
        this.z = z;
        this.hash = Level.chunkHash(x, z);
    }

    @Override
    public LevelProvider getProvider() {
        return provider;
    }

    @Override
    public void setProvider(LevelProvider provider) {
        this.provider = provider;

        if (provider != null) {
            this.providerClass = provider.getClass();
        }
    }

    @Override
    public int getBiomeId(int x, int z) {
        return this.biomes[(x << 4) | z] & 0xFF;
    }

    @Override
    public void setBiomeId(int x, int z, byte biomeId) {
        this.setChanged();
        this.biomes[(x << 4) | z] = biomeId;
    }

    @Override
    public void setBiomeId(int x, int z, int biomeId) {
        this.biomes[(x << 4) | z] = (byte) biomeId;
        this.setChanged();
    }

    @Override
    public int getBiomeColor(int x, int z) {
        return 0;
    }

    @Override
    public void setBiomeColor(int x, int z, int r, int g, int b) {
    }

    @Override
    public int getHeightMap(int x, int z) {
        LevelProvider providerTemp = this.getProvider();
        return this.heightMap[(z << 4) | x] + (providerTemp == null ? 0 : providerTemp.getMinBlockY());
    }

    @Override
    public void setHeightMap(int x, int z, int value) {
        //基岩版3d-data保存heightMap是以0为索引保存的，所以这里需要减去世界最小值，详情查看
        //Bedrock Edition 3d-data saves the height map start from index of 0, so need to subtract the world minimum height here, see for details:
        //https://github.com/bedrock-dev/bedrock-level/blob/main/src/include/data_3d.h#L115
        LevelProvider providerTemp = this.getProvider();
        this.heightMap[(z << 4) | x] = (short) (value - (providerTemp == null ? 0 : providerTemp.getMinBlockY()));
        this.setChanged();
    }

    @Override
    public void recalculateHeightMap() {
        for (int z = 0; z < 16; ++z) {
            for (int x = 0; x < 16; ++x) {
                recalculateHeightMapColumn(x, z);
            }
        }
    }

    @Override
    public int recalculateHeightMapColumn(int x, int z) {
        int minY = 0;
        int maxY = 255;
        LevelProvider providerTemp = this.provider;
        if (providerTemp != null) {
            Level levelTemp = providerTemp.getLevel();
            if (levelTemp != null) {
                minY = levelTemp.getMinBlockY();
                maxY = levelTemp.getMaxBlockY();
            }
        }

        for (int y = maxY; y >= minY; --y) {
            if (getBlockId(x, y, z) != BlockID.AIR) {
                setHeightMap(x, z, y + 1);
                return y;
            }
        }

        setHeightMap(x, z, minY);
        return minY;
    }

    @Override
    public int getBlockExtraData(int x, int y, int z) {
        int index = Level.chunkBlockHash(x, y, z);
        if (this.extraData != null && this.extraData.containsKey(index)) {
            return this.extraData.get(index);
        }

        return 0;
    }

    @Override
    public void setBlockExtraData(int x, int y, int z, int data) {
        if (data == 0) {
            if (this.extraData != null) {
                this.extraData.remove(Level.chunkBlockHash(x, y, z));
            }
        } else {
            if (this.extraData == null) this.extraData = new Int2ObjectOpenHashMap<>();
            this.extraData.put(Level.chunkBlockHash(x, y, z), data);
        }

        this.setChanged(true);
    }

    @Override
    public void populateSkyLight() {
        LevelProvider providerTemp = this.getProvider();
        int minY = providerTemp == null ? 0 : providerTemp.getMinBlockY();
        int maxY = providerTemp == null ? 255 : providerTemp.getMaxBlockY();
        // basic light calculation
        for (int z = 0; z < 16; ++z) {
            for (int x = 0; x < 16; ++x) { // iterating over all columns in chunk
                // heightMap stores y + 1, so top-most block Y = heightMap - 1
                int top = this.getHeightMap(x, z) - 1;

                int y;

                for (y = maxY; y > top; --y) {
                    // all the blocks above the top-most block are exposed to sun and
                    // thus have a skylight value of 15
                    this.setBlockSkyLight(x, y, z, 15);
                }

                int nextLight = 15; // light value that will be applied starting with the next block
                int nextDecrease = 0; // decrease that that will be applied starting with the next block

                // Process from top-most block downward
                for (y = top; y >= minY; --y) {
                    nextLight -= nextDecrease;
                    int light = nextLight; // this light value will be applied for this block. The following checks are all about the next blocks

                    if (light < 0) {
                        light = 0;
                    }

                    this.setBlockSkyLight(x, y, z, light);

                    if (light == 0) { // skipping block checks, because everything under a block that has a skylight value
                                      // of 0 also has a skylight value of 0
                        continue;
                    }

                    // START of checks for the next block
                    int id = this.getBlockId(x, y, z);

                    if (!Block.isBlockTransparentById(id)) { // if we encounter an opaque block, all the blocks under it will
                                           // have a skylight value of 0 (the block itself has a value of 15, if it's a top-most block)
                        nextLight = 0;
                    } else if (Block.getBlockDiffusesSkyLight(id)) {
                        nextDecrease += 1; // skylight value decreases by one for each block under a block
                                           // that diffuses skylight. The block itself has a value of 15 (if it's a top-most block)
                    } else {
                        nextDecrease += Block.getBlockLightFilter(id); // blocks under a light filtering block will have a skylight value
                                                            // decreased by the lightFilter value of that block. The block itself
                                                            // has a value of 15 (if it's a top-most block)
                    }
                    // END of checks for the next block
                }
            }
        }
    }

    @Override
    public void populateBlockLight() {
        LevelProvider providerTemp = this.getProvider();
        int minY = providerTemp == null ? 0 : providerTemp.getMinBlockY();
        int maxY = providerTemp == null ? 255 : providerTemp.getMaxBlockY();
        IntArrayFIFOQueue pending = new IntArrayFIFOQueue();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int y = minY; y <= maxY; y++) {
                    int emitted = Block.getBlockLight(this.getBlockId(x, y, z), this.getBlockData(x, y, z));
                    if (emitted > 0) {
                        this.setBlockLight(x, y, z, emitted);
                    }
                    if (this.getBlockLight(x, y, z) > 1) {
                        pending.enqueue(((y - minY) << 8) | (z << 4) | x);
                    }
                }
            }
        }
        propagateBlockLight(pending, minY, maxY);
    }

    /** Complete the within-chunk wave in every direction, retaining pre-existing boundary light. */
    protected final void propagateBlockLight(IntArrayFIFOQueue pending, int minY, int maxY) {
        while (!pending.isEmpty()) {
            int node = pending.dequeueInt();
            int x = node & 15;
            int z = (node >>> 4) & 15;
            int y = (node >>> 8) + minY;
            int light = this.getBlockLight(x, y, z);
            if (light <= 1) continue;
            propagateBlockLightToNeighbor(x - 1, y, z, light, minY, maxY, pending);
            propagateBlockLightToNeighbor(x + 1, y, z, light, minY, maxY, pending);
            propagateBlockLightToNeighbor(x, y - 1, z, light, minY, maxY, pending);
            propagateBlockLightToNeighbor(x, y + 1, z, light, minY, maxY, pending);
            propagateBlockLightToNeighbor(x, y, z - 1, light, minY, maxY, pending);
            propagateBlockLightToNeighbor(x, y, z + 1, light, minY, maxY, pending);
        }
    }

    private void propagateBlockLightToNeighbor(int x, int y, int z, int sourceLight,
                                               int minY, int maxY, IntArrayFIFOQueue pending) {
        if (x < 0 || x >= 16 || z < 0 || z >= 16 || y < minY || y > maxY) return;
        int filter = Block.getBlockLightFilter(this.getBlockId(x, y, z));
        int light = sourceLight - Math.max(1, filter);
        if (light > 0 && light > this.getBlockLight(x, y, z)) {
            this.setBlockLight(x, y, z, light);
            if (light > 1) pending.enqueue(((y - minY) << 8) | (z << 4) | x);
        }
    }

    @Override
    public int getHighestBlockAt(int x, int z) {
        return this.getHighestBlockAt(x, z, true);
    }

    @Override
    public int getHighestBlockAt(int x, int z, boolean cache) {
        int minY = 0;
        int maxY = 127; // Don't go out of bounds when nether chunk is unloading
        LevelProvider providerTemp = this.provider;
        if (providerTemp != null) {
            Level levelTemp = providerTemp.getLevel();
            if (levelTemp != null) {
                minY = levelTemp.getMinBlockY();
                maxY = levelTemp.getMaxBlockY();
            } else {
                cache = false;
            }
        } else {
            cache = false;
        }

        if (cache) {
            int h = this.getHeightMap(x, z);
            if (h > minY && h <= maxY + 1) {
                int highestY = h - 1;
                // Verify cache is not stale
                if (getBlockId(x, highestY, z) != BlockID.AIR) {
                    return highestY;
                }
            }
        }

        for (int y = maxY; y >= minY; --y) {
            if (getBlockId(x, y, z) != BlockID.AIR) {
                if (cache) {
                    this.setHeightMap(x, z, y + 1);
                }
                return y;
            }
        }
        if (cache) {
            this.setHeightMap(x, z, minY);
        }
        return minY;
    }

    @Override
    public void addEntity(Entity entity) {
        if (this.entities == null) {
            this.entities = new Long2ObjectNonBlockingMap<>();
        }
        this.entityIndex().addEntity(entity);
        if (!(entity instanceof Player) && this.isInit) {
            this.setChanged();
        }
    }

    @Override
    public void removeEntity(Entity entity) {
        if (this.entities != null) {
            this.entityIndex().removeEntity(entity.getId());
            if (!(entity instanceof Player) && this.isInit) {
                this.setChanged();
            }
        }
    }

    @Override
    public void addBlockEntity(BlockEntity blockEntity) {
        if (this.tiles == null) {
            this.tiles = new Long2ObjectNonBlockingMap<>();
            this.tileList = new Long2ObjectNonBlockingMap<>();
        }
        this.tiles.put(blockEntity.getId(), blockEntity);
        if (blockEntity instanceof BlockEntityDecoratedPot) {
            this.hasDecoratedPots = true;
        }
        int y = blockEntity.getFloorY() - this.getProvider().getMinBlockY();
        int index = ((blockEntity.getFloorZ() & 0x0f) << 16) | ((blockEntity.getFloorX() & 0x0f) << 12) | y;
        if (this.unknownTiles != null) {
            this.unknownTiles.remove(index); // a real tile now occupies this slot
        }
        var existing = this.tileList.put(index, blockEntity);
        if (existing != null && existing != blockEntity) {
            this.tiles.remove(existing.getId());
            existing.onReplacedWith(blockEntity);
            existing.close();
        }
        // seqlock：须在全部 tiles 写入后自增 / seqlock: bump after all tiles writes
        this.blockEntityRevision.incrementAndGet();
        if (this.isInit) {
            this.setChanged();
        }
    }

    @Override
    public void removeBlockEntity(BlockEntity blockEntity) {
        if (this.tiles != null) {
            this.detachBlockEntity(blockEntity);

            if (!(blockEntity instanceof PersistentDataContainerBlockEntity) && blockEntity.hasPersistentDataContainer()) {
                this.createPersistentBlockContainer(blockEntity, blockEntity.getPersistentDataContainer().getStorage());
            }
        }
    }

    /**
     * 只解除方块实体与区块的登记，不创建 PDC 替代实体、不关闭实体；区块迁移用。
     * <p>
     * Unregisters a block entity without creating a PDC replacement or closing it; used when a
     * chunk is migrated to a new instance.
     */
    public void detachBlockEntity(BlockEntity blockEntity) {
        if (this.tiles == null) {
            return;
        }
        this.tiles.remove(blockEntity.getId());
        int y = blockEntity.getFloorY() - this.getProvider().getMinBlockY();
        int index = ((blockEntity.getFloorZ() & 0x0f) << 16) | ((blockEntity.getFloorX() & 0x0f) << 12) | y;
        this.tileList.remove(index, blockEntity);

        // seqlock：须在全部 tiles 写入后自增 / seqlock: bump after all tiles writes
        this.blockEntityRevision.incrementAndGet();
        if (this.isInit) {
            this.setChanged();
        }
    }

    private BlockEntity createPersistentBlockContainer(Vector3 pos, CompoundTag storage) {
        CompoundTag tag = BlockEntity.getDefaultCompound(pos, BlockEntity.PERSISTENT_CONTAINER);
        tag.putCompound(PersistentDataContainer.STORAGE_TAG, storage);
        return BlockEntity.createBlockEntity(BlockEntity.PERSISTENT_CONTAINER, this, tag);
    }

    @Override
    public Map<Long, Entity> getEntities() {
        return entities == null ? Collections.emptyMap() : entityIndex();
    }

    /** Schedules resident entities in the chunk map's existing iteration order. */
    public static void scheduleEntityUpdates(FullChunk chunk) {
        Map<Long, Entity> entities = chunk.getEntities();
        if (entities instanceof PickupEntityIndex indexed) {
            indexed.scheduleUpdates();
        } else if (!(entities instanceof EntityPresenceIndex indexed) || indexed.hasAnyEntities()) {
            for (Entity entity : entities.values()) {
                entity.scheduleUpdate();
            }
        }
    }

    /** Return the next free offset, or -1 for an ordinary scan without modifying the buffer. */
    @ApiStatus.Internal
    public static int collectDenseNearby(Map<Long, Entity> entities, AxisAlignedBB box, Entity except,
                                         Entity[] target, int offset) {
        if (entities instanceof PickupEntityIndex index && box.getClass() == SimpleAxisAlignedBB.class) {
            return index.collectNearby((SimpleAxisAlignedBB) box, except, target, offset);
        }
        return -1;
    }

    /** Returns a read-only iterator for native entity maps, or null for alternate maps. */
    public static Iterator<Entity> nativeEntityScanIterator(Map<Long, Entity> entities) {
        return entities instanceof PickupEntityIndex index ? index.readOnlyNativeIterator() : null;
    }

    /**
     * 调用方仍需在遍历时检查骑乘类型和实体状态。
     * <p>
     * Callers must still check rideability and live entity state during traversal.
     */
    @ApiStatus.Internal
    public static Iterator<Entity> rideableCandidates(Map<Long, Entity> entities) {
        if (entities instanceof PickupEntityIndex index) return index.rideableCandidates();
        if (entities instanceof EntityPresenceIndex index && !index.hasRideableEntities()) {
            return Collections.emptyIterator();
        }
        return entities.values().iterator();
    }

    private PickupEntityIndex entityIndex() {
        PickupEntityIndex index = this.pickupEntityIndex;
        if (index != null && index.backing() == this.entities) return index;
        synchronized (this) {
            // Conversion and chunk sending can replace the backing map. A live clone shares both.
            if (this.pickupEntityIndex == null || this.pickupEntityIndex.backing() != this.entities) {
                this.pickupEntityIndex = new PickupEntityIndex(this.entities);
            }
            return this.pickupEntityIndex;
        }
    }

    @Override
    public boolean hasPickupEntities(boolean itemsOnly) {
        return this.entities != null && this.entityIndex().hasPickupEntities(itemsOnly);
    }

    @Override
    public Map<Long, BlockEntity> getBlockEntities() {
        return tiles == null ? Collections.emptyMap() : tiles;
    }

    /**
     * 取某世界 section 内的方块实体（子区块序列化用），无则返回空列表。section 索引懒
     * 构建并缓存，增删方块实体后自动重建；revision 在遍历前捕获，并发新增至多延后到
     * 下一次重建可见。
     * <p>
     * Block entities of one world section (sub-chunk serialization); empty list when
     * none. The section index is lazily built and cached, rebuilt after any
     * add/remove; the revision is captured before iterating, so a concurrent add is
     * at worst deferred to the next rebuild.
     */
    public List<BlockEntity> getBlockEntitiesOfSection(int worldSectionY) {
        if (this.tiles == null || this.tiles.isEmpty()) {
            return Collections.emptyList();
        }
        int revision = this.blockEntityRevision.get();
        if (this.blockEntitiesBySection == null || this.blockEntitiesBySectionRevision != revision) {
            Int2ObjectOpenHashMap<List<BlockEntity>> index = new Int2ObjectOpenHashMap<>();
            for (BlockEntity blockEntity : this.tiles.values()) {
                index.computeIfAbsent((int) blockEntity.y >> 4, k -> new ArrayList<>()).add(blockEntity);
            }
            this.blockEntitiesBySection = index;
            this.blockEntitiesBySectionRevision = revision;
        }
        List<BlockEntity> list = this.blockEntitiesBySection.get(worldSectionY);
        return list == null ? Collections.emptyList() : list;
    }

    /**
     * Raw NBT of tiles whose type could not be constructed at load time, kept verbatim so the
     * data survives a load/save round-trip instead of being silently deleted. Consumed by the
     * disk chunk serializers only; never sent to clients.
     */
    public Collection<CompoundTag> getUnknownTiles() {
        return this.unknownTiles == null ? Collections.emptyList() : this.unknownTiles.values();
    }

    /**
     * Returns entity NBT records that could not be turned into live Nukkit entities at load time
     * (e.g. residual custom entities from a removed plugin). Survives a load/save round-trip on
     * formats without dedicated actor storage (Anvil) instead of being silently deleted.
     * <p>
     * 仅由区块序列化器消费；不会发送给客户端（issue #800）。
     */
    public List<CompoundTag> getPreservedEntityNbt() {
        return this.preservedEntityNbt == null ? Collections.emptyList() : this.preservedEntityNbt;
    }

    /**
     * Retain a tile NBT that could not be turned into a {@link BlockEntity} (unknown/unregistered
     * type or failing constructor) so it is preserved on the next save rather than deleted.
     */
    private void retainUnknownTile(CompoundTag nbt) {
        if (this.getProvider() == null) {
            return;
        }
        int index = ((nbt.getInt("z") & 0x0f) << 16) | ((nbt.getInt("x") & 0x0f) << 12)
                | (nbt.getInt("y") - this.getProvider().getMinBlockY());
        if (this.tileList != null && this.tileList.get(index) != null) {
            return; // a successfully-constructed tile already occupies this slot
        }
        if (this.unknownTiles == null) {
            this.unknownTiles = new Long2ObjectNonBlockingMap<>();
        }
        this.unknownTiles.put(index, nbt);
    }

    /**
     * Drop a retained unknown-tile NBT (see {@link #retainUnknownTile}) once the block at this
     * position can no longer host a block entity — e.g. it was broken to air or replaced with a
     * non-tile block such as stone. Without this, a removed/replaced modded tile would be
     * resurrected from {@link #unknownTiles} on the next save. Coordinates are chunk-local
     * (x, z in 0..15; y absolute).
     */
    protected void removeInvalidUnknownTile(int x, int y, int z) {
        if (this.unknownTiles == null || this.getProvider() == null) {
            return;
        }
        int index = ((z & 0x0f) << 16) | ((x & 0x0f) << 12) | (y - this.getProvider().getMinBlockY());
        if (!this.unknownTiles.containsKey(index)) {
            return;
        }
        // Keep it while the slot can still legitimately hold a block entity: the matching tile may
        // simply not be constructed yet, and a real tile placed later is deduplicated by
        // addBlockEntity(). Only drop it when the current block clearly cannot host one.
        if (!(Block.get(this.getBlockId(x, y, z)) instanceof BlockEntityHolder)) {
            this.unknownTiles.remove(index);
        }
    }

    @Override
    public Map<Integer, Integer> getBlockExtraDataArray() {
        return extraData == null ? Collections.emptyMap() : extraData;
    }

    @Override
    public BlockEntity getTile(int x, int y, int z) {
        if (this.tileList == null || this.getProvider() == null)  {
            return null;
        }
        int capY = y - this.getProvider().getMinBlockY();
        return this.tileList.get((z << 16) | (x << 12) | capY);

    }

    @Override
    public boolean isLoaded() {
        return this.getProvider() != null && this.getProvider().isChunkLoaded(this.x, this.z);
    }

    @Override
    public boolean load() throws IOException {
        return this.load(true);
    }

    @Override
    public boolean load(boolean generate) throws IOException {
        return this.getProvider() != null && this.getProvider().getChunk(this.x, this.z, true) != null;
    }

    @Override
    public boolean unload() throws Exception {
        return this.unload(provider.getLevel().getAutoSave(), true);
    }

    @Override
    public boolean unload(boolean save) throws Exception {
        return this.unload(save, true);
    }

    @Override
    public boolean unload(boolean save, boolean safe) {
        LevelProvider provider = this.getProvider();
        if (provider == null) {
            return true;
        }
        if (save && this.hasChanged()) {
            provider.saveChunk(this.x, this.z);
        }
        if (safe) {
            for (Entity entity : this.getEntities().values()) {
                if (entity instanceof Player) {
                    return false;
                }
            }
        }
        for (Entity entity : new ArrayList<>(this.getEntities().values())) {
            if (entity instanceof Player) {
                continue;
            }
            entity.close();
        }

        for (BlockEntity blockEntity : new ArrayList<>(this.getBlockEntities().values())) {
            blockEntity.close();
        }
        this.provider = null;
        return true;
    }

    @Override
    public byte[] getBlockIdArray() {
        return this.blocks;
    }

    @Override
    public byte[] getBlockDataArray() {
        return this.data;
    }

    @Override
    public byte[] getBlockSkyLightArray() {
        return this.skyLight;
    }

    @Override
    public byte[] getBlockLightArray() {
        return this.blockLight;
    }

    @Override
    public byte[] getBiomeIdArray() {
        if (!this.has3dBiomes()) return this.biomes;
        byte[] surface = new byte[256];
        for (int i = 0; i < surface.length; i++) {
            int id = getBiomeId(i >> 4, i & 15);
            surface[i] = id >= 0 && id <= 255 ? (byte) id : 0;
        }
        return surface;
    }

    @Override
    public void setBiomeIdArray(byte[] biomeIdArray) {
        this.biomes = biomeIdArray;
        this.setChanged();
    }

    @Override
    public short[] getHeightMapArray() {
        return this.heightMap;
    }

    public long getChanges() {
        // 旧插件可跨存盘周期持有并修改物品，复用异步写入快照前也要检查。
        if (hasDecoratedPots && tiles != null) {
            for (BlockEntity tile : tiles.values()) {
                if (tile instanceof BlockEntityDecoratedPot pot && pot.chunk == this && pot.getInventory().pollLegacyItemChange()) {
                    setChanged();
                }
            }
        }
        return changes.get();
    }

    // 邻区装饰、流体和连接位更新都会改写已填充区块，不能算作玩家编辑。
    // Neighbour decoration, fluids and connection fixes can change populated terrain without a player edit.
    public static void runNaturalUpdate(Runnable action) {
        if (NATURAL_UPDATE.get() != null) {
            action.run();
            return;
        }
        NATURAL_UPDATE.set(UNTRACKED);
        try {
            action.run();
        } finally {
            NATURAL_UPDATE.remove();
        }
    }

    /**
     * 执行生成写入，并把其在已填充列中的改动收集到 {@code edits}。
     * <p>
     * Runs generation writes and collects what they change in populated columns into {@code edits}.
     */
    @ApiStatus.Internal
    public static void runGeneration(GeneratedEdits edits, Runnable action) {
        GeneratedEdits outer = NATURAL_UPDATE.get();
        NATURAL_UPDATE.set(edits);
        try {
            action.run();
        } finally {
            if (outer == null) NATURAL_UPDATE.remove();
            else NATURAL_UPDATE.set(outer);
        }
    }

    protected final boolean shouldRecordBlockEdit() {
        if (!this.isPopulated()) return false;
        GeneratedEdits natural = NATURAL_UPDATE.get();
        return natural == null ? !this.structureProtected : natural != UNTRACKED;
    }

    /**
     * 供不提供坐标的子类使用，自然更新中的改动不会被收集。
     * <p>
     * For subclasses that pass no position. Edits made by natural updates are not collected.
     */
    protected final void recordBlockEdit() {
        if (this.isPopulated() && NATURAL_UPDATE.get() == null && !this.structureProtected) {
            this.structureProtected = true;
            this.setChanged();
        }
    }

    protected final void recordBlockEdit(int x, int y, int z, int layer) {
        GeneratedEdits natural = NATURAL_UPDATE.get();
        if (natural == null) {
            this.recordBlockEdit();
        } else if (this.isPopulated()) {
            natural.record(this, x, y, z, layer);
        }
    }

    public boolean isStructureProtected() {
        return this.structureProtected;
    }

    public boolean isStructureLightPending() {
        return this.structureLightPending;
    }

    public void setStructureLightPending(boolean pending) {
        this.structureLightPending = pending;
        this.setChanged();
    }

    public Map<String, Long> getPendingStructures() {
        return this.pendingStructures;
    }

    public void addPendingStructure(String name, long randomState) {
        Map<String, Long> starts = new HashMap<>(this.pendingStructures);
        starts.put(name, randomState);
        this.pendingStructures = Map.copyOf(starts);
        this.setChanged();
    }

    public void removePendingStructure(String name) {
        Map<String, Long> starts = new HashMap<>(this.pendingStructures);
        if (starts.remove(name) != null) {
            this.pendingStructures = Map.copyOf(starts);
            this.setChanged();
        }
    }

    /**
     * 生成该区块地形的 {@link cn.nukkit.level.generator.Normal#TERRAIN_VERSION}。0 表示由更早的版本、插件或其他软件生成。
     * <p>
     * The {@link cn.nukkit.level.generator.Normal#TERRAIN_VERSION} this chunk was generated with. 0 when an older
     * release, a plugin or other software made it.
     */
    public int getTerrainVersion() {
        return this.terrainVersion;
    }

    public void setTerrainVersion(int version) {
        this.terrainVersion = version;
    }

    public CompoundTag saveStructureState() {
        CompoundTag starts = new CompoundTag();
        this.pendingStructures.forEach(starts::putLong);
        CompoundTag state = new CompoundTag().putBoolean("Protected", this.structureProtected).putCompound("Starts", starts);
        if (this.structureLightPending) state.putBoolean("Relight", true);
        if (this.terrainVersion != 0) state.putInt("Terrain", this.terrainVersion);
        return state;
    }

    public void loadStructureState(CompoundTag data) {
        // 旧存档没有编辑记录，已填充的区块按有人使用过处理。
        // Older saves lack edit history. Treat populated chunks as previously used.
        this.structureProtected = data.getBoolean("Protected", this.isPopulated());
        this.structureLightPending = data.getBoolean("Relight");
        this.terrainVersion = data.getInt("Terrain");
        CompoundTag starts = data.getCompound("Starts");
        Map<String, Long> pending = new HashMap<>();
        starts.getTags().keySet().forEach(name -> pending.put(name, starts.getLong(name)));
        this.pendingStructures = Map.copyOf(pending);
        this.structuresToResume = this.isPopulated() && (this.structureLightPending || !pending.isEmpty());
    }

    public boolean takeStructureResumeRequest() {
        if (!this.structuresToResume) return false;
        this.structuresToResume = false;
        return true;
    }

    /** 不随存盘清零的修改版本。<p>Modification version that is not reset by saving. */
    public long getModificationVersion() {
        return this.modificationVersion;
    }

    @ApiStatus.Internal
    public GeneratedEdits.Revision getGeneratedEditRevision() {
        return this.generatedEditRevision;
    }

    // 同一快照可以发给多个玩家。仅在途快照持有起点，区块本身不保留历史。
    // Several players can share a snapshot. Only outstanding sends retain history, never the chunk itself.
    @ApiStatus.Internal
    public static final class BlockChanges {
        private Block previous;
        private BlockStateSnapshot state;
        private BlockChanges next;

        private BlockChanges() {
        }

        public boolean isEmpty() {
            return next == null;
        }

        public void forEach(BiConsumer<Block, BlockStateSnapshot> consumer) {
            for (BlockChanges cursor = this; cursor.next != null; cursor = cursor.next) {
                consumer.accept(cursor.previous, cursor.state);
            }
        }
    }

    @ApiStatus.Internal
    public BlockChanges trackBlockChanges() {
        BlockChanges tail = blockChanges == null ? null : blockChanges.get();
        if (tail == null) {
            tail = new BlockChanges();
            blockChanges = new WeakReference<>(tail);
        }
        return tail;
    }

    @ApiStatus.Internal
    public void recordBlockChange(Block previous, BlockStateSnapshot state) {
        if (blockChanges == null) return;
        BlockChanges tail = blockChanges.get();
        if (tail == null) {
            blockChanges = null;
            return;
        }
        tail.previous = previous.clone();
        tail.previous.level = null;
        tail.state = state;
        tail.next = new BlockChanges();
        blockChanges = new WeakReference<>(tail.next);
    }

    /**
     * 累计该列等待最终地形的 tick 数，同一 tick 内多名玩家等待只计一次。
     * <p>
     * Counts the ticks this column has waited for its final terrain. Several players waiting in one tick count once.
     */
    @ApiStatus.Internal
    public int countTerrainWait(int tick) {
        if (this.lastTerrainWaitTick != tick) {
            this.lastTerrainWaitTick = tick;
            this.terrainWaitTicks++;
        }
        return this.terrainWaitTicks;
    }

    @Override
    public boolean hasChanged() {
        return this.getChanges() != 0;
    }

    @Override
    public void setChanged() {
        this.changes.incrementAndGet();
        MODIFICATION_VERSION_UPDATER.incrementAndGet(this);
        chunkPackets = null;
    }

    @Override
    public void setChanged(boolean changed) {
        if (changed) {
            setChanged();
        } else {
            changes.set(0);
        }
    }

    /**
     * Atomically clear dirty flag only if no new modifications occurred since the snapshot.
     * Used by async save to avoid clearing changes made during the save window.
     *
     * @param snapshot the changes value captured before serialization
     * @return true if successfully cleared, false if new changes were made
     */
    public boolean clearChangesIfUnmodified(long snapshot) {
        return changes.compareAndSet(snapshot, 0);
    }

    @Override
    public byte[] toFastBinary() {
        return this.toBinary();
    }

    @Override
    public boolean isLightPopulated() {
        return this.lightPopulated;
    }

    @Override
    public void setLightPopulated() {
        this.setLightPopulated(true);
    }

    @Override
    public void setLightPopulated(boolean value) {
        this.lightPopulated = value;
        this.setChanged();
    }

    public boolean isNeedsLegacyConnectionFix() {
        return this.needsLegacyConnectionFix;
    }

    public void setNeedsLegacyConnectionFix(boolean value) {
        this.needsLegacyConnectionFix = value;
    }

    public boolean isLegacyConnectionsFixed() {
        return this.legacyConnectionsFixed;
    }

    public void setLegacyConnectionsFixed(boolean value) {
        this.legacyConnectionsFixed = value;
    }

    @Override
    public int getBlockIdAt(int x, int y, int z) {
        return getBlockIdAt(x, y, z, 0);
    }

    @Override
    public int getBlockIdAt(int x, int y, int z, int layer) {
        if (x >> 4 == this.x && z >> 4 == this.z) {
            return getBlockId(x & 15, y, z & 15, layer);
        }
        return 0;
    }

    @Override
    public void setBlockFullIdAt(int x, int y, int z, int fullId) {
        setFullBlockId(x, y, z, 0, fullId);
    }

    @Override
    public void setBlockFullIdAt(int x, int y, int z, int layer, int fullId) {
        if (x >> 4 == getX() && z >> 4 == getZ()) {
            setFullBlockId(x & 15, y, z & 15, layer, fullId);
        }
    }

    @Override
    public boolean setBlockAtLayer(int x, int y, int z, int layer, int blockId) {
        return setBlockAtLayer(x, y, z, layer, blockId, 0);
    }

    @Override
    public boolean setBlockAtLayer(int x, int y, int z, int layer, int blockId, int meta) {
        int oldId = getBlockId(x, y, z, layer);
        int oldData = getBlockData(x, y, z, layer);
        if (oldId != blockId || oldData != meta) {
            setBlock(x, y, z, layer, blockId);
            setBlockData(x, y, z, layer, meta);
            return true;
        } else {
            return false;
        }
    }

    @Override
    public void setBlockIdAt(int x, int y, int z, int id) {
        setBlockIdAt(x, y, z, 0, id);
    }

    @Override
    public void setBlockIdAt(int x, int y, int z, int layer, int id) {
        if (x >> 4 == this.x && z >> 4 == this.z) {
            setBlockId(x & 15, y, z & 15, layer, id);
        }
    }

    @Override
    public void setBlockAt(int x, int y, int z, int id, int data) {
        if (x >> 4 == getX() && z >> 4 == getZ()) {
            setBlock(x & 15, y, z & 15, id, data);
        }
    }

    @Override
    public int getBlockDataAt(int x, int y, int z) {
        return getBlockDataAt(x, y, z, 0);
    }

    @Override
    public int getBlockDataAt(int x, int y, int z, int layer) {
        if (x >> 4 == this.x && z >> 4 == this.z) {
            return getBlockData(x & 15, y, z & 15, layer);
        }
        return 0;
    }

    @Override
    public void setBlockDataAt(int x, int y, int z, int data) {
        setBlockDataAt(x, y, z, 0, data);
    }

    @Override
    public void setBlockDataAt(int x, int y, int z, int layer, int data) {
        if (x >> 4 == this.x && z >> 4 == this.z) {
            setBlockData(x & 15, y, z & 15, layer, data);
        }
    }

    @Override
    public BaseFullChunk getChunk(int chunkX, int chunkZ) {
        if (chunkX == this.x && chunkZ == this.z) return this;
        return null;
    }

    @Override
    public void setChunk(int chunkX, int chunkZ) {
        setChunk(chunkX, chunkZ, null);
    }

    @Override
    public void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk) {
        throw new UnsupportedOperationException();
    }

    @Override
    public long getSeed() {
        throw new UnsupportedOperationException("Chunk does not have a seed");
    }

    @Override
    public int getMinBlockY() {
        return this.getProvider().getMinBlockY();
    }

    @Override
    public int getMaxBlockY() {
        return this.getProvider().getMaxBlockY();
    }

    public boolean compress() {
        if (this.chunkPackets == null) {
            return false;
        }
        for (BatchPacket pk : this.chunkPackets.values()) {
            if (pk != null) {
                pk.trim();
            }
        }
        return !this.chunkPackets.isEmpty();
    }
}
