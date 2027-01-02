package cn.nukkit.level;

import cn.nukkit.GameVersion;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.format.leveldb.BlockStateMapping;
import cn.nukkit.math.BlockFace;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.*;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.utils.Hash;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntMaps;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import lombok.extern.log4j.Log4j2;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteOrder;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;

@Log4j2
public class BlockPalette {

    private static final int MISSING_LEGACY_MAPPING_CACHE_SIZE = 1024;

    private final int protocol;
    private final GameVersion gameVersion;
    private final Int2IntOpenHashMap legacyToRuntimeId = new Int2IntOpenHashMap();
    private final Int2IntOpenHashMap runtimeIdToLegacy = new Int2IntOpenHashMap();
    private final Int2IntOpenHashMap stateHashToLegacy = new Int2IntOpenHashMap();
    private final Int2IntOpenHashMap stateHashToRuntime = new Int2IntOpenHashMap();
    private final Int2IntOpenHashMap legacyToHashId = new Int2IntOpenHashMap();

    private final Cache<Integer, Integer> legacyToRuntimeIdCache = CacheBuilder.newBuilder()
            .maximumSize(MISSING_LEGACY_MAPPING_CACHE_SIZE)
            .expireAfterAccess(5, TimeUnit.MINUTES)
            .build();

    private volatile Int2IntMap collisionByRuntime;
    private volatile Int2IntMap collisionByHash;
    private volatile boolean locked;
    private volatile long networkVersion;
    private volatile boolean networkMappingReady;
    /**
     * 结构导出与移动方块共用的原始状态。
     * <p>
     * Raw states shared by structure export and moving blocks.
     */
    private volatile Map<Integer, CompoundTag> legacyStateTags;
    private Map<Integer, CompoundTag> numericStateOverrides;
    /**
     * 方块名 → 调色板状态条目，供跨版本状态回退使用，首次需要时构建。
     * <p>
     * Block name to palette state entries, built on first use for cross-version state fallback.
     */
    private volatile Map<String, List<Map.Entry<Integer, CompoundTag>>> stateTagsByName;

    @Deprecated
    public BlockPalette(int protocol) {
        this(GameVersion.byProtocol(protocol, Server.getInstance().onlyNetEaseMode));
    }

    public BlockPalette(GameVersion gameVersion) {
        this.protocol = gameVersion.getProtocol();
        this.gameVersion = gameVersion;

        legacyToRuntimeId.defaultReturnValue(-1);
        runtimeIdToLegacy.defaultReturnValue(-1);
        stateHashToLegacy.defaultReturnValue(-1);
        stateHashToRuntime.defaultReturnValue(-1);
        legacyToHashId.defaultReturnValue(-1);

        loadBlockStates(true);
        this.lock();
    }

    private ListTag<CompoundTag> paletteFor(int protocol) {
        String name = locatePaletteResource(protocol);
        try (InputStream stream = Server.class.getClassLoader().getResourceAsStream(name)) {
            if (stream == null) {
                throw new AssertionError("Unable to locate block state nbt " + protocol);
            }
            //noinspection unchecked
            return (ListTag<CompoundTag>) NBTIO.readTag(new BufferedInputStream(new GZIPInputStream(stream)), ByteOrder.BIG_ENDIAN, false);
        } catch (IOException e) {
            throw new AssertionError("Unable to load block palette " + protocol, e);
        }
    }

    /**
     * 无专属 dat 时按协议号向下回退到最近有资源的版本；网易版优先借同协议标准调色板（hashid 使 rid 序号不进线）。
     * <p>
     * Falls back to the nearest lower protocol with a resource; a NetEase version prefers the
     * standard palette of the same protocol (hash ids keep rid ordering off the wire).
     */
    private String locatePaletteResource(int protocol) {
        if (gameVersion.isNetEase()) {
            String ownName = "runtime_block_states_netease_" + protocol + ".dat";
            if (resourceExists(ownName)) {
                return ownName;
            }
            // borrow the same-protocol standard palette (floored) first, then the NetEase ladder
            String standard = findNearestPaletteResource("runtime_block_states_", protocol);
            if (standard != null) {
                log.info("{} missing dedicated palette, using standard palette {}", gameVersion, standard);
                return standard;
            }
            String netease = findNearestPaletteResource("runtime_block_states_netease_", protocol);
            return netease != null ? netease : ownName;
        }
        String standard = findNearestPaletteResource("runtime_block_states_", protocol);
        return standard != null ? standard : "runtime_block_states_" + protocol + ".dat";
    }

    private boolean resourceExists(String name) {
        try (InputStream stream = Server.class.getClassLoader().getResourceAsStream(name)) {
            return stream != null;
        } catch (IOException ignored) {
            return false;
        }
    }

    private String findNearestPaletteResource(String prefix, int protocol) {
        GameVersion[] values = GameVersion.values();
        boolean netease = prefix.endsWith("netease_");
        for (int i = values.length - 1; i >= 0; i--) { // values() declared ascending; backwards = descending protocol
            GameVersion candidate = values[i];
            if (candidate.isNetEase() != netease || candidate.getProtocol() > protocol) {
                continue;
            }
            String name = prefix + candidate.getProtocol() + ".dat";
            try (InputStream stream = Server.class.getClassLoader().getResourceAsStream(name)) {
                if (stream != null) {
                    if (candidate.getProtocol() != protocol) {
                        log.info("{} missing dedicated palette, falling back to {} palette", gameVersion, candidate);
                    }
                    return name;
                }
            } catch (IOException ignored) {
            }
        }
        return null;
    }

    private void loadBlockStates(boolean register) {
        // 首次推动时重新解压调色板会延迟活塞臂，客户端可能预测两次推动。网易 898 复用 1.21.111。
        // Re-reading NBT on the first push delays the arm and can double the predicted push. NetEase 898 shares 1.21.111.
        boolean retain = !register || protocol >= ProtocolInfo.v1_26_60
                || gameVersion == GameVersion.V1_21_111 || gameVersion == GameVersion.V1_21_130_NETEASE;
        Map<Integer, CompoundTag> tags = retain ? new HashMap<>() : null;
        Map<Integer, CompoundTag> numeric = new HashMap<>();
        List<CompoundTag> states = paletteFor(protocol).getAll();
        // 普通状态先于覆盖项。同一 ID 的哈希表保留第一项，数字表采用最后一项。
        // Stable order matters. After normal states come overloads. Hashes use the first entry and numeric IDs the last.
        states.sort(Comparator.comparing(state -> state.getBoolean("stateOverload")));
        for (CompoundTag state : states) {
            int id = state.getInt("id");
            int data = state.getShort("data");
            int runtimeId = state.getInt("runtimeId");
            boolean alias = state.getBoolean("stateAlias");
            state.remove("id").remove("data").remove("runtimeId").remove("stateOverload").remove("stateAlias");
            if (register) this.registerState(id, data, runtimeId, state, alias);
            if (alias && id == BlockID.CHORUS_PLANT && protocol >= ProtocolInfo.v1_26_60) {
                // 六个方向位只用于选取完整状态，反查保留插件可见的 meta 0。
                // Use face bits to select the full state, keeping plugin-visible meta 0 on reverse lookup.
                data = chorusConnections(state.getCompound("states"));
                if (register) {
                    int connected = id << Block.DATA_BITS | data;
                    this.legacyToRuntimeId.put(connected, runtimeId);
                    this.legacyToHashId.put(connected, Hash.hashBlock(state));
                }
            } else if (alias) {
                continue;
            }
            if (!retain) continue;
            int fullId = id << Block.DATA_BITS | data;
            if (tags.putIfAbsent(fullId, state) != null) numeric.put(fullId, state);
        }
        this.numericStateOverrides = numeric;
        this.legacyStateTags = tags;
    }

    private static int chorusConnections(CompoundTag states) {
        int mask = 0;
        for (BlockFace face : BlockFace.values()) {
            if (states.getBoolean("minecraft:connection_" + face.getName())) {
                mask |= 1 << face.getIndex();
            }
        }
        return mask;
    }

    public int getProtocol() {
        return this.protocol;
    }

    public GameVersion getGameVersion() {
        return this.gameVersion;
    }

    public Int2IntMap getLegacyToRuntimeIdMap() {
        return Int2IntMaps.unmodifiable(this.legacyToRuntimeId);
    }

    /** Generation of the completed network mapping; an in-progress rebuild cannot be cached. */
    public long getNetworkVersion() {
        return this.locked && this.networkMappingReady ? this.networkVersion : -1;
    }

    public synchronized void clearStates() {
        this.networkMappingReady = false;
        this.locked = false;
        this.collisionByHash = null;
        this.collisionByRuntime = null;
        this.legacyToRuntimeId.clear();
        this.runtimeIdToLegacy.clear();
        this.stateHashToLegacy.clear();
        this.stateHashToRuntime.clear();
        this.legacyToHashId.clear();
        this.legacyToRuntimeIdCache.invalidateAll();
    }

    public synchronized void remapRuntimeIds(Int2IntMap runtimeIdMapping, int vanillaStateCount) {
        if (vanillaStateCount < 0) {
            throw new IllegalArgumentException("Vanilla state count must be nonnegative");
        }
        Int2IntOpenHashMap remappedLegacyToRuntime = new Int2IntOpenHashMap(this.legacyToRuntimeId.size());
        for (Int2IntMap.Entry entry : this.legacyToRuntimeId.int2IntEntrySet()) {
            int runtimeId = entry.getIntValue();
            if (runtimeId >= 0 && runtimeId < vanillaStateCount) {
                remappedLegacyToRuntime.put(entry.getIntKey(), remapRuntimeId(runtimeIdMapping, runtimeId));
            }
        }
        Int2IntOpenHashMap remappedRuntimeToLegacy = new Int2IntOpenHashMap(this.runtimeIdToLegacy.size());
        for (Int2IntMap.Entry entry : this.runtimeIdToLegacy.int2IntEntrySet()) {
            if (entry.getIntKey() < 0 || entry.getIntKey() >= vanillaStateCount) {
                continue;
            }
            int replacement = remapRuntimeId(runtimeIdMapping, entry.getIntKey());
            if (remappedRuntimeToLegacy.containsKey(replacement)) {
                throw new IllegalArgumentException("Duplicate replacement for runtime ID " + replacement
                        + " in palette for " + this.gameVersion + " (protocol " + this.protocol + ")");
            }
            remappedRuntimeToLegacy.put(replacement, entry.getIntValue());
        }
        Int2IntOpenHashMap remappedStateHashToRuntime = new Int2IntOpenHashMap(this.stateHashToRuntime.size());
        for (Int2IntMap.Entry entry : this.stateHashToRuntime.int2IntEntrySet()) {
            int runtimeId = entry.getIntValue();
            if (runtimeId >= 0 && runtimeId < vanillaStateCount) {
                remappedStateHashToRuntime.put(entry.getIntKey(), remapRuntimeId(runtimeIdMapping, runtimeId));
            }
        }

        this.networkMappingReady = false;
        this.locked = false;
        this.collisionByHash = null;
        this.collisionByRuntime = null;
        this.legacyToRuntimeId.clear();
        this.legacyToRuntimeId.putAll(remappedLegacyToRuntime);
        this.runtimeIdToLegacy.clear();
        this.runtimeIdToLegacy.putAll(remappedRuntimeToLegacy);
        this.stateHashToRuntime.clear();
        this.stateHashToRuntime.putAll(remappedStateHashToRuntime);
        this.legacyToRuntimeIdCache.invalidateAll();
    }

    private int remapRuntimeId(Int2IntMap mapping, int runtimeId) {
        int replacement = mapping.getOrDefault(runtimeId, -1);
        if (replacement < 0) {
            throw new IllegalArgumentException("Missing replacement for runtime ID " + runtimeId
                    + " in palette for " + this.gameVersion + " (protocol " + this.protocol + ")");
        }
        return replacement;
    }

    public synchronized void registerState(int blockId, int data, int runtimeId, CompoundTag blockState) {
        this.registerState(blockId, data, runtimeId, blockState, false);
    }

    private void registerState(int blockId, int data, int runtimeId, CompoundTag blockState, boolean alias) {
        if (this.locked) {
            throw new IllegalStateException("Block palette is already locked!");
        }

        Block.registerKnownState(blockId, data);

        int legacyId = blockId << Block.DATA_BITS | data;
        if (!alias) {
            this.legacyToRuntimeId.put(legacyId, runtimeId);
        }
        this.runtimeIdToLegacy.putIfAbsent(runtimeId, legacyId);
        int stateHash = Hash.hashBlock(blockState);
        this.stateHashToLegacy.putIfAbsent(stateHash, legacyId);
        this.stateHashToRuntime.putIfAbsent(stateHash, runtimeId);
        if (!alias) {
            this.legacyToHashId.putIfAbsent(legacyId, stateHash);
        }
    }

    /**
     * 老调色板只有一个骷髅头方块，头型存在方块实体里；为拆分后的头方块补充出站别名。
     * <p>
     * Older palettes have a single skull block carrying the head type in its block entity; add outgoing aliases for split heads.
     * Aliases only fill forward lookups; native states keep their canonical reverse mappings.
     */
    private void registerLegacySkullAliases() {
        int[] heads = {BlockID.WITHER_SKELETON_SKULL, BlockID.ZOMBIE_HEAD,
                BlockID.PLAYER_HEAD, BlockID.CREEPER_HEAD, BlockID.DRAGON_HEAD,
                BlockID.PIGLIN_HEAD};
        for (int meta = 0; meta < 6; meta++) {
            int skull = BlockID.SKULL_BLOCK << Block.DATA_BITS | meta;
            int runtimeId = this.legacyToRuntimeId.get(skull);
            if (runtimeId == -1) {
                continue;
            }
            for (int head : heads) {
                int fullId = head << Block.DATA_BITS | meta;
                if (!this.legacyToRuntimeId.containsKey(fullId)) {
                    this.legacyToRuntimeId.put(fullId, runtimeId);
                    if (this.legacyToHashId.containsKey(skull)) {
                        this.legacyToHashId.putIfAbsent(fullId, this.legacyToHashId.get(skull));
                    }
                }
            }
        }
        this.legacyToRuntimeIdCache.invalidateAll();
    }

    public synchronized void lock() {
        this.networkMappingReady = false;
        if (!this.locked) {
            this.registerLegacySkullAliases();
        }
        this.locked = true;
        this.trim();
    }

    /**
     * Shrinks the internal fastutil maps after bulk registration to release unused capacity.
     */
    public synchronized void trim() {
        // Direct public trims also rehash live mappings. Publish only after every native map completes.
        this.networkMappingReady = false;
        this.legacyToRuntimeId.trim();
        this.runtimeIdToLegacy.trim();
        this.stateHashToLegacy.trim();
        this.stateHashToRuntime.trim();
        this.legacyToHashId.trim();
        this.networkVersion++;
        this.networkMappingReady = true;
    }

    public int getRuntimeId(int id) {
        return this.getRuntimeId(id, 0);
    }

    public int getRuntimeId(int id, int meta) {
        int legacyId = protocol >= 388 ? ((id << Block.DATA_BITS) | meta) : ((id << 4) | meta);
        int runtimeId;
        runtimeId = legacyToRuntimeId.get(legacyId);
        if (runtimeId == -1) {
            runtimeId = getMaskedMeta(legacyToRuntimeId, id, meta);
        }
        if (runtimeId == -1) {
            runtimeId = legacyToRuntimeId.get(id << Block.DATA_BITS);
            if (runtimeId == -1) {
                Integer cache = legacyToRuntimeIdCache.getIfPresent(legacyId);
                if (cache == null) {
                    logMissingRuntimeIdMapping("({}) Missing block runtime id mappings for {}:{}", gameVersion, id, meta);
                    runtimeId = legacyToRuntimeId.get(BlockID.INFO_UPDATE << Block.DATA_BITS);
                    legacyToRuntimeIdCache.put(legacyId, runtimeId);
                } else {
                    runtimeId = cache;
                }
            }
        }
        return runtimeId;
    }

    public int getCollisionOverride(int wireId, boolean hashed) {
        Int2IntMap shapes = hashed ? this.collisionByHash : this.collisionByRuntime;
        if (shapes == null) {
            shapes = BlockStateMapping.get().buildCollisionOverrides(this, hashed);
            if (hashed) this.collisionByHash = shapes;
            else this.collisionByRuntime = shapes;
        }
        return shapes.getOrDefault(wireId, -1);
    }

    public int getLegacyFullId(int runtimeId) {
        return runtimeIdToLegacy.get(runtimeId);
    }

    /**
     * 从哈希ID获取完整的旧方块ID
     * Get full legacy block ID from hash ID
     * <p>
     * 哈希ID是通过方块状态NBT计算得出的哈希值，用于新版本的方块网络传输
     * Hash ID is calculated from block state NBT and used for block network transmission in newer versions
     *
     * @param hashId 方块状态的哈希ID / hash ID of the block state
     * @return 完整的旧方块ID (blockId << Block.DATA_BITS | meta)，如果找不到则返回-1 / full legacy block ID, returns -1 if not found
     */
    public int getLegacyFullIdFromHashId(int hashId) {
        return stateHashToLegacy.get(hashId);
    }

    public int getLegacyFullId(CompoundTag blockState) {
        return stateHashToLegacy.get(Hash.hashBlock(blockState));
    }

    public int getRuntimeId(CompoundTag blockState) {
        return stateHashToRuntime.get(Hash.hashBlock(blockState));
    }

    /**
     * 先按状态哈希精确匹配；新版本改过属性集时退回同名方块中状态最接近的一档。
     * <p>
     * Exact state-hash lookup first; when a newer/older version changed the state set,
     * fall back to the closest state of the same block name (vanilla-like upgrade).
     */
    public int getLegacyFullIdWithFallback(CompoundTag blockState) {
        int direct = this.getLegacyFullId(blockState);
        // The palette index is a 32-bit hash, so a hit may be a collision with a different state.
        if (direct >= 0 && this.matchesLegacyFullId(direct, blockState)) {
            return direct;
        }
        String name = blockState.getString("name");
        if (name.isEmpty()) {
            return -1;
        }
        List<Map.Entry<Integer, CompoundTag>> candidates = this.statesByName().get(name);
        if (candidates == null) {
            return -1;
        }
        CompoundTag wanted = blockState.getCompound("states");
        int best = -1;
        int bestScore = -1;
        for (Map.Entry<Integer, CompoundTag> candidate : candidates) {
            int score = matchingStates(candidate.getValue().getCompound("states"), wanted);
            if (score > bestScore) {
                bestScore = score;
                best = candidate.getKey();
            }
        }
        return best;
    }

    /**
     * Whether a legacy full id really carries {@code blockState}; the state index is a 32-bit hash
     * and different states can collide, so a hit has to be verified before it is trusted.
     * <p>
     * 校验某个 legacy full id 是否确实对应给定状态；状态索引是 32 位哈希，不同状态可能碰撞。
     */
    public boolean matchesLegacyFullId(int legacyFullId, CompoundTag blockState) {
        CompoundTag actual = this.getBlockStateTag(legacyFullId);
        if (actual == null || !actual.getString("name").equals(blockState.getString("name"))) {
            return false;
        }
        CompoundTag actualStates = actual.getCompound("states");
        CompoundTag wanted = blockState.getCompound("states");
        if (actualStates.getTags().size() != wanted.getTags().size()) {
            return false;
        }
        for (Map.Entry<String, Tag> entry : actualStates.getTags().entrySet()) {
            Tag wantedValue = wanted.get(entry.getKey());
            if (wantedValue == null || !sameStateValue(entry.getValue(), wantedValue)) {
                return false;
            }
        }
        return true;
    }

    private static int matchingStates(CompoundTag candidate, CompoundTag wanted) {
        int score = 0;
        for (Map.Entry<String, Tag> entry : candidate.getTags().entrySet()) {
            Tag wantedValue = wanted.get(entry.getKey());
            if (wantedValue != null && sameStateValue(entry.getValue(), wantedValue)) {
                score++;
            }
        }
        return score;
    }

    private static boolean sameStateValue(Tag first, Tag second) {
        if (first instanceof NumberTag<?> a && second instanceof NumberTag<?> b) {
            return a.getData().longValue() == b.getData().longValue();
        }
        if (first instanceof StringTag a && second instanceof StringTag b) {
            return a.data.equals(b.data);
        }
        return false;
    }

    private Map<String, List<Map.Entry<Integer, CompoundTag>>> statesByName() {
        Map<String, List<Map.Entry<Integer, CompoundTag>>> index = this.stateTagsByName;
        if (index == null) {
            synchronized (this) {
                index = this.stateTagsByName;
                if (index == null) {
                    index = new HashMap<>();
                    for (Map.Entry<Integer, CompoundTag> entry : this.legacyStateTags().entrySet()) {
                        String name = entry.getValue().getString("name");
                        index.computeIfAbsent(name, key -> new ArrayList<>()).add(entry);
                    }
                    // Stable order: an ambiguous fallback must always pick the same state, and the
                    // lowest legacy id is the block's Bedrock default state.
                    for (List<Map.Entry<Integer, CompoundTag>> candidates : index.values()) {
                        candidates.sort(Map.Entry.comparingByKey());
                    }
                    this.stateTagsByName = index;
                }
            }
        }
        return index;
    }

    /**
     * 取方块状态对应的调色板原始 NBT（含 name/version/states），结构导出用。
     * <p>
     * Returns the raw palette state NBT for a block (name/version/states); used by structure export.
     * Falls back to {@code null} when the protocol palette has no such state.
     */
    public CompoundTag getBlockStateTag(int legacyFullId) {
        return this.legacyStateTags().get(legacyFullId);
    }

    public CompoundTag getNetworkBlockStateTag(int wireId, boolean hashed) {
        int fullId = hashed ? getLegacyFullIdFromHashId(wireId) : getLegacyFullId(wireId);
        CompoundTag canonical = getBlockStateTag(fullId);
        return hashed ? canonical : this.numericStateOverrides.getOrDefault(fullId, canonical);
    }

    private Map<Integer, CompoundTag> legacyStateTags() {
        if (this.legacyStateTags == null) {
            synchronized (this) {
                if (this.legacyStateTags == null) this.loadBlockStates(false);
            }
        }
        return this.legacyStateTags;
    }

    /**
     * 获取方块的哈希ID (使用默认meta值0)
     * Get hash ID of a block (using default meta value 0)
     *
     * @param id 方块ID / block ID
     * @return 方块的哈希ID / hash ID of the block
     */
    public int getHashId(int id) {
        return this.getHashId(id, 0);
    }

    /**
     * 获取方块的哈希ID
     * Get hash ID of a block
     * <p>
     * 哈希ID用于新版本协议(1.19.80+)的方块网络传输，基于方块状态NBT的哈希值
     * Hash ID is used for block network transmission in newer protocols (1.19.80+), based on block state NBT hash
     *
     * @param id 方块ID / block ID
     * @param meta 方块元数据值 / block metadata value
     * @return 方块的哈希ID，如果找不到则返回INFO_UPDATE方块的哈希ID / hash ID of the block, returns INFO_UPDATE block's hash ID if not found
     */
    public int getHashId(int id, int meta) {
        int legacyId = protocol >= 388 ? ((id << Block.DATA_BITS) | meta) : ((id << 4) | meta);
        int hashId = legacyToHashId.get(legacyId);
        if (hashId == -1) {
            hashId = getMaskedMeta(legacyToHashId, id, meta);
        }
        if (hashId == -1) {
            hashId = legacyToHashId.get(id << Block.DATA_BITS);
            if (hashId == -1) {
                hashId = legacyToHashId.get(BlockID.INFO_UPDATE << Block.DATA_BITS);
            }
        }
        return hashId;
    }

    /**
     * 通过 fullId 直接查询 runtimeId，跳过 id/meta 的拆分与重组
     * Get runtimeId directly by fullId (blockId << DATA_BITS | meta), skipping id/meta split
     */
    public int getRuntimeIdByFullId(int legacyFullId) {
        int runtimeId = legacyToRuntimeId.get(legacyFullId);
        if (runtimeId == -1) {
            runtimeId = getMaskedMeta(legacyToRuntimeId, legacyFullId >> Block.DATA_BITS, legacyFullId & Block.DATA_MASK);
        }
        if (runtimeId == -1) {
            int id = legacyFullId >> Block.DATA_BITS;
            runtimeId = legacyToRuntimeId.get(id << Block.DATA_BITS);
            if (runtimeId == -1) {
                Integer cache = legacyToRuntimeIdCache.getIfPresent(legacyFullId);
                if (cache == null) {
                    logMissingRuntimeIdMapping("({}) Missing block runtime id mappings for fullId:{}", gameVersion, legacyFullId);
                    runtimeId = legacyToRuntimeId.get(BlockID.INFO_UPDATE << Block.DATA_BITS);
                    legacyToRuntimeIdCache.put(legacyFullId, runtimeId);
                } else {
                    runtimeId = cache;
                }
            }
        }
        return runtimeId;
    }

    /**
     * 通过 fullId 直接查询 hashId，跳过 id/meta 的拆分与重组
     * Get hashId directly by fullId (blockId << DATA_BITS | meta), skipping id/meta split
     */
    public int getHashIdByFullId(int legacyFullId) {
        int hashId = legacyToHashId.get(legacyFullId);
        if (hashId == -1) {
            hashId = getMaskedMeta(legacyToHashId, legacyFullId >> Block.DATA_BITS, legacyFullId & Block.DATA_MASK);
        }
        if (hashId == -1) {
            int id = legacyFullId >> Block.DATA_BITS;
            hashId = legacyToHashId.get(id << Block.DATA_BITS);
            if (hashId == -1) {
                hashId = legacyToHashId.get(BlockID.INFO_UPDATE << Block.DATA_BITS);
            }
        }
        return hashId;
    }

    /**
     * 按 1.26.50 连接/角落位的 meta 降级查询：完整 meta 未命中时依次尝试剥离高 4 位、高 3 位，
     * 让旧协议调色板（无 connection/corner 变体）与 LevelDB 存储仍能按基础 meta
     * （朝向/颜色/木种等）命中，而不是直接跌落到 data=0。
     * <p>
     * Degrades meta carrying 1.26.50 connection/corner bits: when the full meta misses, retry with
     * the upper bits (first 4, then 3) stripped so older-protocol palettes (without connection/corner
     * variants) and LevelDB storage still resolve the base meta (orientation/color/wood) instead of
     * falling straight through to data=0.
     */
    private int getMaskedMeta(Int2IntOpenHashMap map, int id, int meta) {
        int shift = protocol >= 388 ? Block.DATA_BITS : 4;
        if (meta > 0x07) {
            int value = map.get((id << shift) | (meta & 0x0f));
            if (value != -1) {
                return value;
            }
        }
        if (meta > 0x03) {
            int value = map.get((id << shift) | (meta & 0x07));
            if (value != -1) {
                return value;
            }
        }
        return -1;
    }

    private void logMissingRuntimeIdMapping(String message, Object... args) {
        if (this.gameVersion == GameVersion.getLastVersion() || this.gameVersion == GameVersion.getLastNetEaseVersion()) {
            log.info(message, args);
            return;
        }
        log.debug(message, args);
    }

}
