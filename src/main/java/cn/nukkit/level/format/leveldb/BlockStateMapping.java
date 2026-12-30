package cn.nukkit.level.format.leveldb;

import cn.nukkit.GameVersion;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockHangingSign;
import cn.nukkit.level.BlockPalette;
import cn.nukkit.level.format.leveldb.structure.BlockStateSnapshot;
import cn.nukkit.level.format.leveldb.updater.BlockStateUpdaterChunker;
import cn.nukkit.level.format.leveldb.updater.BlockStateUpdaterVanilla;
import cn.nukkit.level.format.leveldb.updater.BlockStateUpdater_1_26_60;
import cn.nukkit.level.format.leveldb.updater.BlockStateUpdater_1_26_70;
import cn.nukkit.math.BlockFace;
import it.unimi.dsi.fastutil.Hash;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenCustomHashMap;
import lombok.extern.log4j.Log4j2;
import net.jodah.expiringmap.ExpirationPolicy;
import net.jodah.expiringmap.ExpiringMap;
import org.cloudburstmc.blockstateupdater.*;
import org.cloudburstmc.blockstateupdater.util.tagupdater.CompoundTagUpdaterContext;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.common.util.Preconditions;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@Log4j2
public class BlockStateMapping {

    static final int MAX_CUSTOM_STATE_CACHE_SIZE = 4096;

    private static final BlockStateMapping INSTANCE = new BlockStateMapping(GameVersion.getFeatureVersion());
    private static final CompoundTagUpdaterContext CONTEXT;
    private static final int LATEST_UPDATER_VERSION;

    private final GameVersion version;

    private LegacyStateMapper legacyMapper;

    private int defaultRuntimeId = -1;
    private BlockStateSnapshot defaultState;

    private static final ExpiringMap<NbtMap, NbtMap> BLOCK_UPDATE_CACHE = ExpiringMap.builder()
            .maxSize(1024)
            .expiration(60L, TimeUnit.SECONDS)
            .expirationPolicy(ExpirationPolicy.ACCESSED)
            .build();
    private final Int2ObjectMap<BlockStateSnapshot> runtime2State = new Int2ObjectOpenHashMap<>();
    private final Object2ObjectMap<NbtMap, BlockStateSnapshot> paletteMap = new Object2ObjectOpenCustomHashMap<>(new Hash.Strategy<>() {
        @Override
        public int hashCode(NbtMap nbtMap) {
            return nbtMap.hashCode();
        }

        @Override
        public boolean equals(NbtMap nbtMap, NbtMap nbtMap2) {
            return Objects.equals(nbtMap, nbtMap2);
        }
    });
    private final AtomicInteger customCacheEvictions = new AtomicInteger();
    private final Map<NbtMap, BlockStateSnapshot> customCacheMap = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<NbtMap, BlockStateSnapshot> eldest) {
            boolean shouldRemove = this.size() > MAX_CUSTOM_STATE_CACHE_SIZE;
            if (shouldRemove) {
                customCacheEvictions.incrementAndGet();
            }
            return shouldRemove;
        }
    };

    static {
        INSTANCE.setLegacyMapper(new NukkitLegacyMapper());
        NukkitLegacyMapper.registerStates(INSTANCE);

        List<BlockStateUpdater> blockStateUpdaters = new ArrayList<>();
        blockStateUpdaters.add(BlockStateUpdaterBase.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_10_0.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_12_0.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_13_0.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_14_0.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_15_0.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_16_0.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_16_210.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_17_30.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_17_40.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_18_10.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_18_30.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_19_0.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_19_20.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_19_70.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_19_80.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_20_0.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_20_10.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_20_30.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_20_40.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_20_50.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_20_60.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_20_70.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_20_80.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_21_0.INSTANCE);

        blockStateUpdaters.add(BlockStateUpdaterChunker.INSTANCE);

        blockStateUpdaters.add(BlockStateUpdater_1_21_10.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_21_20.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_21_30.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_21_40.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_21_60.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_21_110.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_26_30.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_26_50.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_26_60.INSTANCE);
        blockStateUpdaters.add(BlockStateUpdater_1_26_70.INSTANCE);

        blockStateUpdaters.add(BlockStateUpdaterVanilla.INSTANCE);

        CompoundTagUpdaterContext context = new CompoundTagUpdaterContext();
        blockStateUpdaters.forEach(updater -> updater.registerUpdaters(context));
        CONTEXT = context;
        LATEST_UPDATER_VERSION = context.getLatestVersion();
    }

    public static BlockStateMapping get() {
        return INSTANCE;
    }

    public BlockStateMapping(GameVersion version) {
        this(version, null);
    }

    public BlockStateMapping(GameVersion version, LegacyStateMapper legacyStateMapper) {
        this.version = version;
        this.legacyMapper = legacyStateMapper;
    }

    public boolean containsState(NbtMap state) {
        return paletteMap.containsKey(state);
    }

    public void registerState(int runtimeId, NbtMap state) {
        registerState(runtimeId, state, -1, -1);
    }

    /**
     * 注册一个块状态，可选地预设 legacyId/legacyData。
     * <p>
     * 用于修正 vanilla 合并方块（如 lava_cauldron 在 1.20+ 合并进 cauldron）的反查遮蔽问题：
     * {@code runtimeIdToLegacy.putIfAbsent} 会让主 id 先注册而遮蔽被合并 id，预设 legacyId 可覆盖。
     * <p>
     * Registers a block state with optional preset legacyId/legacyData. Fixes reverse-lookup shadowing
     * for merged vanilla blocks (e.g. lava_cauldron merged into cauldron in 1.20+), where
     * {@code runtimeIdToLegacy.putIfAbsent} lets the primary id win and shadow the merged id.
     *
     * @param runtimeId palette 中的运行时 id / runtime id in the palette
     * @param state     vanilla 块状态 NbtMap / vanilla block state NbtMap
     * @param legacyId  预设 legacy id（-1 表示延迟从调色板反查）/ preset legacy id (-1 = lazy lookup)
     * @param legacyData 预设 legacy data（-1 表示延迟从调色板反查）/ preset legacy data (-1 = lazy lookup)
     */
    public void registerState(int runtimeId, NbtMap state, int legacyId, int legacyData) {
        Preconditions.checkArgument(!this.runtime2State.containsKey(runtimeId),
                "Mapping for runtimeId " + runtimeId + " is already created!");
        Preconditions.checkArgument(!this.paletteMap.containsKey(state),
                "Mapping for state is already created: " + state);

        BlockStateSnapshot blockState = BlockStateSnapshot.builder()
                .version(this.version)
                .vanillaState(state)
                .runtimeId(runtimeId)
                .legacyId(legacyId)
                .legacyData(legacyData)
                .build();
        this.runtime2State.put(runtimeId, blockState);
        this.paletteMap.put(state, blockState);
    }

    public void remapRuntimeIds(Int2IntMap runtimeIdMapping) {
        Int2ObjectMap<BlockStateSnapshot> remapped = new Int2ObjectOpenHashMap<>(this.runtime2State.size());
        for (Int2ObjectMap.Entry<BlockStateSnapshot> entry : this.runtime2State.int2ObjectEntrySet()) {
            int replacement = runtimeIdMapping.getOrDefault(entry.getIntKey(), -1);
            Preconditions.checkArgument(replacement >= 0,
                    "Missing replacement for runtimeId " + entry.getIntKey() + " in mapping for " + this.version);
            Preconditions.checkArgument(!remapped.containsKey(replacement),
                    "Duplicate replacement for runtimeId " + replacement + " in mapping for " + this.version);
            remapped.put(replacement, entry.getValue().toBuilder().runtimeId(replacement).build());
        }

        BlockStateSnapshot remappedDefault = this.defaultState == null ? null
                : remapped.get(runtimeIdMapping.getOrDefault(this.defaultState.getRuntimeId(), -1));
        this.clearMapping();
        this.runtime2State.putAll(remapped);
        for (BlockStateSnapshot state : remapped.values()) {
            this.paletteMap.put(state.getVanillaState(), state);
        }
        this.defaultState = remappedDefault;
        this.defaultRuntimeId = remappedDefault == null ? -1 : remappedDefault.getRuntimeId();
    }

    public void clearMapping() {
        this.runtime2State.clear();
        this.paletteMap.clear();
        synchronized (this.customCacheMap) {
            this.customCacheMap.clear();
        }
        this.customCacheEvictions.set(0);
    }

    public void setLegacyMapper(LegacyStateMapper legacyStateMapper) {
        this.legacyMapper = legacyStateMapper;
    }

    public LegacyStateMapper getLegacyMapper() {
        return this.legacyMapper;
    }

    public GameVersion getVersion() {
        return this.version;
    }

    public BlockStateSnapshot getBlockStateFromFullId(int fullId) {
        return getState(fullId >> Block.DATA_BITS, fullId & Block.DATA_MASK);
    }

    public BlockStateSnapshot getState(int legacyId, int data) {
        int runtimeId = this.legacyMapper.legacyToRuntime(legacyId, data);
        if (runtimeId == -1) {
            log.warn("Can not find state! No legacy2runtime mapping for " + legacyId + ":" + data);
            return this.getDefaultState();
        }
        return this.getState(runtimeId);
    }

    public BlockStateSnapshot getState(int runtimeId) {
        BlockStateSnapshot blockStateSnapshot = this.runtime2State.get(runtimeId);
        if (blockStateSnapshot == null) {
            log.warn("Can not find state! No runtime2State mapping for {}", runtimeId);
            return this.getDefaultState();
        }
        return blockStateSnapshot;
    }

    public BlockStateSnapshot getState(NbtMap vanillaState) {
        BlockStateSnapshot blockStateSnapshot = this.paletteMap.get(vanillaState);
        if (blockStateSnapshot == null) {
            log.warn("Can not find block state! " + vanillaState);
            return this.getDefaultState();
        }
        return blockStateSnapshot;
    }

    /**
     * 只索引不能从 legacy ID 还原碰撞的原版状态，保持世界读写和插件看到的 ID 不变。
     * <p>
     * Index only shapes lost in legacy conversion, leaving world storage and plugin IDs intact.
     */
    public Int2IntMap buildCollisionOverrides(BlockPalette palette, boolean hashed) {
        Int2IntMap shapes = new Int2IntOpenHashMap();
        for (BlockStateSnapshot state : this.runtime2State.values()) {
            int shape = collisionOverride(state, palette.getGameVersion());
            if (shape == -1) continue;
            int wire;
            if (hashed) {
                wire = cn.nukkit.utils.Hash.hashBlock(state.toCompoundTag());
            } else {
                wire = palette.getGameVersion() == this.version ? state.getRuntimeId()
                        : palette.getRuntimeId(state.toCompoundTag());
            }
            if (wire != -1) shapes.put(wire, shape);
        }
        return shapes;
    }

    private int collisionOverride(BlockStateSnapshot state, GameVersion target) {
        NbtMap tag = state.getVanillaState();
        String name = tag.getString("name");
        if (!name.startsWith("minecraft:")) return -1;
        NbtMap properties = tag.getCompound("states");
        if (name.equals("minecraft:chorus_plant") && (target == this.version || target == GameVersion.V1_26_60)) {
            int connections = 0;
            for (BlockFace face : BlockFace.values()) {
                if (properties.getBoolean("minecraft:connection_" + face.getName())) {
                    connections |= 1 << face.getIndex();
                }
            }
            return connections == 0 ? -1 : Block.CHORUS_PLANT << Block.DATA_BITS | connections;
        }
        if (target != this.version) return -1;
        if (name.endsWith("_hanging_sign") && !properties.getBoolean("hanging")) {
            int facing = properties.getInt("facing_direction");
            int data = state.getLegacyData();
            int corrected = (data & ~BlockHangingSign.FACING_DIRECTION_MASK) | facing;
            if (corrected != data) return state.getLegacyId() << Block.DATA_BITS | corrected;
        }
        if (this.legacyMapper.runtimeToFullId(state.getRuntimeId()) != -1) return -1;
        return switch (name) {
            case "minecraft:frame" -> Block.ITEM_FRAME_BLOCK << Block.DATA_BITS;
            case "minecraft:glow_frame" -> Block.GLOW_FRAME << Block.DATA_BITS;
            case "minecraft:melon_stem" -> Block.MELON_STEM << Block.DATA_BITS;
            case "minecraft:pumpkin_stem" -> Block.PUMPKIN_STEM << Block.DATA_BITS;
            case "minecraft:chalkboard" -> Block.AIR;
            case "minecraft:cauldron" -> Block.CAULDRON_BLOCK << Block.DATA_BITS | properties.getInt("fill_level");
            // 剩下的无映射原版状态有完整碰撞面。单格替换空气时也必须能落脚。
            // Remaining unmapped vanilla states are cubes, including when sent over air.
            default -> Block.INFO_UPDATE << Block.DATA_BITS;
        };
    }

    public BlockStateSnapshot getStateUnsafe(NbtMap vanillaState) {
        return this.paletteMap.get(vanillaState);
    }

    public BlockStateSnapshot getBlockState(NbtMap tag, NbtMap newTag) {
        BlockStateSnapshot blockStateSnapshot = this.getStateUnsafe(newTag);
        if (blockStateSnapshot != null) {
            return blockStateSnapshot;
        }
        log.debug("Unknown block state: " + tag);
        return BlockStateSnapshot.builder().vanillaState(tag).runtimeId(this.getDefaultState().getRuntimeId()).version(this.version).custom(true).build();
    }

    public int getRuntimeId(int legacyId, int data) {
        int runtimeId = this.legacyMapper.legacyToRuntime(legacyId, data);
        if (runtimeId == -1) {
            log.warn("Can not find runtimeId! No legacy2runtime mapping for {}:{}", legacyId, data);
            return this.getDefaultRuntimeId();
        }
        return runtimeId;
    }

    public int getFullId(int runtimeId) {
        int fullId = this.legacyMapper.runtimeToFullId(runtimeId);
        if (fullId == -1) {
            log.warn("Can not find legacyId! No runtime2FullId mapping for {}", runtimeId);
            fullId = this.legacyMapper.runtimeToFullId(this.getDefaultRuntimeId());
            Preconditions.checkArgument(fullId != -1, "Can not find fullId for default runtimeId: " + this.getDefaultRuntimeId());
        }
        return fullId;
    }

    public int getLegacyId(int runtimeId) {
        int legacyId = this.legacyMapper.runtimeToLegacyId(runtimeId);
        if (legacyId == -1) {
            log.warn("Can not find legacyId! No runtime2legacy mapping for " + runtimeId);
            legacyId = this.legacyMapper.runtimeToLegacyId(this.getDefaultRuntimeId());
            Preconditions.checkArgument(legacyId != -1, "Can not find legacyId for default runtimeId: " + this.getDefaultRuntimeId());
        }
        return legacyId;
    }

    public int getLegacyData(int runtimeId) {
        int data = this.legacyMapper.runtimeToLegacyData(runtimeId);
        if (data == -1) {
            log.warn("Can not find legacyId! No runtime2legacy mapping for " + runtimeId);
            data = this.legacyMapper.runtimeToLegacyData(this.getDefaultRuntimeId());
            Preconditions.checkArgument(data != -1, "Can not find legacyData for default runtimeId: " + this.getDefaultRuntimeId());        }
        return data;
    }

    public void setDefaultBlock(int legacyId, int legacyData) {
        int runtimeId = this.legacyMapper.legacyToRuntime(legacyId, legacyData);
        Preconditions.checkArgument(runtimeId != -1, "Can not find runtimeId mapping for default block: " + legacyId + ":" + legacyData);
        this.defaultRuntimeId = runtimeId;

        BlockStateSnapshot state = this.runtime2State.get(runtimeId);
        Preconditions.checkNotNull(state, "Can not find state for default block: " + legacyId + ":" + legacyData);
        this.defaultState = state;
    }

    public int getDefaultRuntimeId() {
        if (this.defaultRuntimeId == -1) {
            this.setDefaultBlock(Block.INFO_UPDATE, 0);
        }
        return this.defaultRuntimeId;
    }

    public BlockStateSnapshot getDefaultState() {
        if (this.defaultState == null) {
            this.setDefaultBlock(Block.INFO_UPDATE, 0);
        }
        return this.defaultState;
    }

    public BlockStateSnapshot updateState(NbtMap state) {
        BlockStateSnapshot blockState = this.paletteMap.get(state);
        if (blockState == null) {
            blockState = this.updateStateUnsafe(state);
        }
        return blockState;
    }

    public BlockStateSnapshot updateStateUnsafe(NbtMap state) {
        return this.getState(this.updateVanillaState(state));
    }

    public BlockStateSnapshot getUpdatedState(NbtMap state) {
        if (this.paletteMap.get(state) == null) {
            return this.getState(this.updateVanillaState(state));
        }
        return null;
    }

    public NbtMap updateVanillaState(NbtMap state) {
        NbtMap cached = BLOCK_UPDATE_CACHE.get(state);
        if (cached == null) {
            int version = state.getInt("version"); // TODO: validate this when updating next time

            // 1.18.10/1.18.30/1.19.0/1.19.20 三个版本号一致，避免漏掉更新，这里版本号-1处理
            if (version == 17959425) {
                version -= 1;
            }

            cached = CONTEXT.update(state, LATEST_UPDATER_VERSION == version ? version - 1 : version);

            BLOCK_UPDATE_CACHE.put(state, cached);
        }
        return cached;
    }

    public BlockStateSnapshot getUpdatedOrCustom(NbtMap state) {
        return this.getUpdatedOrCustom(state, this.updateVanillaState(state));
    }

    public BlockStateSnapshot getUpdatedOrCustom(NbtMap state, NbtMap updated) {
        BlockStateSnapshot blockState = this.getStateUnsafe(updated);
        if (blockState != null) {
            return blockState;
        }

        synchronized (this.customCacheMap) {
            blockState = this.customCacheMap.get(state);
            if (blockState != null) {
                return blockState;
            }

            blockState = BlockStateSnapshot.builder()
                    .vanillaState(state)
                    .runtimeId(this.getDefaultState().getRuntimeId())
                    .version(this.version)
                    .custom(true)
                    .build();
            this.customCacheMap.put(state, blockState);
            return blockState;
        }
    }

    /**
     * Returns the current number of cached custom states for bounded-cache assertions in tests.
     */
    int getCustomCacheSizeForTesting() {
        synchronized (this.customCacheMap) {
            return this.customCacheMap.size();
        }
    }

    /**
     * Returns how many custom cache entries were evicted by the LRU policy during tests.
     */
    int getCustomCacheEvictionsForTesting() {
        return this.customCacheEvictions.get();
    }
}
