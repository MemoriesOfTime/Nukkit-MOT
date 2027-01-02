package cn.nukkit.level;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.api.NonComputationAtomic;
import cn.nukkit.block.*;
import cn.nukkit.block.util.RedstoneToggleHelper;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityBeehive;
import cn.nukkit.blockentity.BlockEntitySpawnable;
import cn.nukkit.entity.BaseEntity;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityRideable;
import cn.nukkit.entity.custom.EntityDefinition;
import cn.nukkit.entity.custom.EntityManager;
import cn.nukkit.entity.item.EntityItem;
import cn.nukkit.entity.item.EntityXPOrb;
import cn.nukkit.entity.mob.EntityEnderDragon;
import cn.nukkit.entity.mob.EntitySnowGolem;
import cn.nukkit.entity.mob.enderdragon.EnderDragonFight;
import cn.nukkit.entity.passive.EntityIronGolem;
import cn.nukkit.entity.projectile.EntityArrow;
import cn.nukkit.entity.route.FlightNavigation;
import cn.nukkit.entity.weather.EntityLightning;
import cn.nukkit.event.block.BlockBreakEvent;
import cn.nukkit.event.block.BlockPlaceEvent;
import cn.nukkit.event.block.BlockUpdateEvent;
import cn.nukkit.event.entity.CreatureSpawnEvent;
import cn.nukkit.event.level.*;
import cn.nukkit.event.player.PlayerInteractEvent;
import cn.nukkit.event.player.PlayerInteractEvent.Action;
import cn.nukkit.event.weather.LightningStrikeEvent;
import cn.nukkit.item.*;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.level.biome.Biome;
import cn.nukkit.level.format.*;
import cn.nukkit.level.format.anvil.Anvil;
import cn.nukkit.level.format.generic.BaseChunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.generic.EmptyChunkSection;
import cn.nukkit.level.format.generic.serializer.NetworkChunkSerializer;
import cn.nukkit.level.format.leveldb.BlockStateMapping;
import cn.nukkit.level.format.leveldb.LevelDBProvider;
import cn.nukkit.level.format.leveldb.structure.BlockStateSnapshot;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection;
import cn.nukkit.level.format.modernanvil.ModernAnvil;
import cn.nukkit.level.generator.*;
import cn.nukkit.level.generator.populator.type.PopulatorJigsawStructure;
import cn.nukkit.level.generator.task.GenerationTask;
import cn.nukkit.level.generator.task.LightPopulationTask;
import cn.nukkit.level.generator.task.PopulationTask;
import cn.nukkit.level.particle.DestroyBlockParticle;
import cn.nukkit.level.particle.ItemBreakParticle;
import cn.nukkit.level.particle.Particle;
import cn.nukkit.level.persistence.PersistentDataContainer;
import cn.nukkit.level.persistence.impl.DelegatePersistentDataContainer;
import cn.nukkit.level.sound.Sound;
import cn.nukkit.level.tickingarea.TickingArea;
import cn.nukkit.level.tickingarea.manager.TickingAreaManager;
import cn.nukkit.level.vibration.SimpleVibrationManager;
import cn.nukkit.level.vibration.VibrationEvent;
import cn.nukkit.level.vibration.VibrationManager;
import cn.nukkit.level.vibration.VibrationType;
import cn.nukkit.math.*;
import cn.nukkit.math.BlockFace.Plane;
import cn.nukkit.metadata.BlockMetadataStore;
import cn.nukkit.metadata.MetadataValue;
import cn.nukkit.metadata.Metadatable;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.*;
import cn.nukkit.network.protocol.*;
import cn.nukkit.network.protocol.mapping.LevelSoundEventLegacy;
import cn.nukkit.network.protocol.types.clock.*;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.plugin.Plugin;
import cn.nukkit.scheduler.BlockUpdateScheduler;
import cn.nukkit.utils.*;
import cn.nukkit.utils.collection.nb.Long2ObjectNonBlockingMap;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.google.common.base.Preconditions;
import it.unimi.dsi.fastutil.ints.*;
import it.unimi.dsi.fastutil.longs.*;
import it.unimi.dsi.fastutil.objects.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.Getter;
import lombok.Setter;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.Void;
import java.lang.ref.SoftReference;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * @author MagicDroidX Nukkit Project
 */
public class Level implements ChunkManager, Metadatable {

    private static final AtomicInteger levelIdCounter = new AtomicInteger(1);
    private static final AtomicInteger chunkLoaderCounter = new AtomicInteger(1);

    public static final int BLOCK_UPDATE_NORMAL = 1;
    public static final int BLOCK_UPDATE_RANDOM = 2;
    public static final int BLOCK_UPDATE_SCHEDULED = 3;
    public static final int BLOCK_UPDATE_WEAK = 4;
    public static final int BLOCK_UPDATE_TOUCH = 5;
    public static final int BLOCK_UPDATE_REDSTONE = 6;
    public static final int BLOCK_UPDATE_TICK = 7;

    private static final BlockFace[] REDSTONE_UPDATE_FACES = BlockFace.values();

    public static final int TIME_DAY = 1000;
    public static final int TIME_NOON = 6000;
    public static final int TIME_SUNSET = 12000;
    public static final int TIME_NIGHT = 13000;
    public static final int TIME_MIDNIGHT = 18000;
    public static final int TIME_SUNRISE = 23000;

    public static final int TIME_FULL = 24000;

    // 客户端内置的主世界时钟 ID 与时间标记 ID，值需与原版客户端一致
    private static final long OVERWORLD_CLOCK_ID = 7194480507151251734L;
    private static final List<TimeMarkerData> OVERWORLD_TIME_MARKERS = List.of(
            new TimeMarkerData(2625810911898139949L, "minecraft:sunrise", TIME_SUNRISE, TIME_FULL),
            new TimeMarkerData(4918950784056990566L, "minecraft:night", TIME_NIGHT, TIME_FULL),
            new TimeMarkerData(6827470627776846754L, "minecraft:noon", TIME_NOON, TIME_FULL),
            new TimeMarkerData(-7184653752370368672L, "minecraft:midnight", TIME_MIDNIGHT, TIME_FULL),
            new TimeMarkerData(-4807795260250801598L, "minecraft:day", TIME_DAY, TIME_FULL),
            new TimeMarkerData(-1781951082890426794L, "minecraft:sunset", TIME_SUNSET, TIME_FULL));

    public static final int DIMENSION_OVERWORLD = 0;
    public static final int DIMENSION_NETHER = 1;
    public static final int DIMENSION_THE_END = 2;

    // Lower values use less memory
    public static final int MAX_BLOCK_CACHE = 1024;
    // 超出时整列刷新比逐格更新更便宜。Beyond this, refreshing the column is cheaper than updating its blocks.
    private static final int MAX_GENERATED_UPDATES = 4096;
    private static final double THUNDER_CHUNK_PROBABILITY = 1.0 / 100_000.0;

    // The blocks that can randomly tick
    private static final boolean[] randomTickBlocks = new boolean[Block.MAX_BLOCK_ID];
    public static final boolean[] xrayableBlocks = new boolean[Block.MAX_BLOCK_ID];

    static {
        randomTickBlocks[Block.GRASS] = true;
        randomTickBlocks[Block.FARMLAND] = true;
        randomTickBlocks[Block.MYCELIUM] = true;
        randomTickBlocks[Block.SAPLING] = true;
        randomTickBlocks[Block.LEAVES] = true;
        randomTickBlocks[Block.LEAVES2] = true;
        randomTickBlocks[Block.SNOW_LAYER] = true;
        randomTickBlocks[Block.ICE] = true;
        randomTickBlocks[Block.LAVA] = true;
        randomTickBlocks[Block.STILL_LAVA] = true;
        randomTickBlocks[Block.CACTUS] = true;
        randomTickBlocks[Block.BEETROOT_BLOCK] = true;
        randomTickBlocks[Block.CARROT_BLOCK] = true;
        randomTickBlocks[Block.POTATO_BLOCK] = true;
        randomTickBlocks[Block.MELON_STEM] = true;
        randomTickBlocks[Block.PUMPKIN_STEM] = true;
        randomTickBlocks[Block.WHEAT_BLOCK] = true;
        randomTickBlocks[Block.SUGARCANE_BLOCK] = true;
        randomTickBlocks[Block.NETHER_WART_BLOCK] = true;
        randomTickBlocks[Block.TORCHFLOWER_CROP] = true;
        randomTickBlocks[Block.PITCHER_CROP] = true;
        randomTickBlocks[Block.FIRE] = true;
        randomTickBlocks[Block.GLOWING_REDSTONE_ORE] = true;
        randomTickBlocks[Block.COCOA_BLOCK] = true;
        randomTickBlocks[Block.ICE_FROSTED] = true;
        randomTickBlocks[Block.VINE] = true;
        randomTickBlocks[Block.WATER] = true;
        randomTickBlocks[Block.STILL_WATER] = true;
        randomTickBlocks[Block.CAULDRON_BLOCK] = true;
        randomTickBlocks[Block.POINTED_DRIPSTONE] = true;
        randomTickBlocks[Block.BRITTLE_ICE] = true;
        randomTickBlocks[Block.ICICLE] = true;
        randomTickBlocks[Block.SULFUR_SPIKE] = true;

        randomTickBlocks[Block.BAMBOO] = true;
        randomTickBlocks[Block.BAMBOO_SAPLING] = true;
        randomTickBlocks[Block.CORAL_FAN] = true;
        randomTickBlocks[Block.CORAL_FAN_DEAD] = true;
        randomTickBlocks[Block.BLOCK_KELP] = true;
        randomTickBlocks[Block.SWEET_BERRY_BUSH] = true;

        randomTickBlocks[Block.CAVE_VINES] = true;
        randomTickBlocks[Block.CAVE_VINES_BODY_WITH_BERRIES] = true;
        randomTickBlocks[Block.CAVE_VINES_HEAD_WITH_BERRIES] = true;
        randomTickBlocks[Block.AZALEA_LEAVES] = true;
        randomTickBlocks[Block.AZALEA_LEAVES_FLOWERED] = true;
        randomTickBlocks[Block.AZALEA] = true;
        randomTickBlocks[Block.FLOWERING_AZALEA] = true;
        randomTickBlocks[Block.MANGROVE_PROPAGULE] = true;
        randomTickBlocks[Block.MANGROVE_LEAVES] = true;
        randomTickBlocks[Block.CHERRY_SAPLING] = true;
        randomTickBlocks[Block.CHERRY_LEAVES] = true;
        randomTickBlocks[Block.PALE_OAK_SAPLING] = true;
        randomTickBlocks[Block.PALE_OAK_LEAVES] = true;
        randomTickBlocks[Block.POPLAR_SAPLING] = true;
        randomTickBlocks[Block.ORANGE_POPLAR_LEAVES] = true;
        randomTickBlocks[Block.RED_POPLAR_LEAVES] = true;
        randomTickBlocks[Block.YELLOW_POPLAR_LEAVES] = true;
        randomTickBlocks[Block.CHORUS_FLOWER] = true;

        xrayableBlocks[Block.GOLD_ORE] = true;
        xrayableBlocks[Block.IRON_ORE] = true;
        xrayableBlocks[Block.COAL_ORE] = true;
        xrayableBlocks[Block.LAPIS_ORE] = true;
        xrayableBlocks[Block.DIAMOND_ORE] = true;
        xrayableBlocks[Block.REDSTONE_ORE] = true;
        xrayableBlocks[Block.GLOWING_REDSTONE_ORE] = true;
        xrayableBlocks[Block.EMERALD_ORE] = true;
        xrayableBlocks[Block.ANCIENT_DEBRIS] = true;
        xrayableBlocks[Block.COPPER_ORE] = true;
        xrayableBlocks[Block.DEEPSLATE_LAPIS_ORE] = true;
        xrayableBlocks[Block.DEEPSLATE_IRON_ORE] = true;
        xrayableBlocks[Block.DEEPSLATE_GOLD_ORE] = true;
        xrayableBlocks[Block.DEEPSLATE_REDSTONE_ORE] = true;
        xrayableBlocks[Block.LIT_DEEPSLATE_REDSTONE_ORE] = true;
        xrayableBlocks[Block.DEEPSLATE_DIAMOND_ORE] = true;
        xrayableBlocks[Block.DEEPSLATE_COAL_ORE] = true;
        xrayableBlocks[Block.DEEPSLATE_EMERALD_ORE] = true;
        xrayableBlocks[Block.DEEPSLATE_COPPER_ORE] = true;

        randomTickBlocks[Block.COPPER_BLOCK] = true;
        randomTickBlocks[Block.CUT_COPPER] = true;
        randomTickBlocks[Block.EXPOSED_COPPER] = true;
        randomTickBlocks[Block.EXPOSED_CUT_COPPER] = true;
        randomTickBlocks[Block.WEATHERED_COPPER] = true;
        randomTickBlocks[Block.WEATHERED_CUT_COPPER] = true;
        randomTickBlocks[Block.OXIDIZED_COPPER] = true;
        randomTickBlocks[Block.OXIDIZED_CUT_COPPER] = true;
        randomTickBlocks[Block.CUT_COPPER_STAIRS] = true;
        randomTickBlocks[Block.EXPOSED_CUT_COPPER_STAIRS] = true;
        randomTickBlocks[Block.WEATHERED_CUT_COPPER_STAIRS] = true;
        randomTickBlocks[Block.OXIDIZED_CUT_COPPER_STAIRS] = true;
        randomTickBlocks[Block.CUT_COPPER_SLAB] = true;
        randomTickBlocks[Block.EXPOSED_CUT_COPPER_SLAB] = true;
        randomTickBlocks[Block.WEATHERED_CUT_COPPER_SLAB] = true;
        randomTickBlocks[Block.OXIDIZED_CUT_COPPER_SLAB] = true;
        randomTickBlocks[Block.DOUBLE_CUT_COPPER_SLAB] = true;
        randomTickBlocks[Block.EXPOSED_DOUBLE_CUT_COPPER_SLAB] = true;
        randomTickBlocks[Block.WEATHERED_DOUBLE_CUT_COPPER_SLAB] = true;
        randomTickBlocks[Block.OXIDIZED_DOUBLE_CUT_COPPER_SLAB] = true;
        randomTickBlocks[Block.COPPER_BULB] = true;
        randomTickBlocks[Block.EXPOSED_COPPER_BULB] = true;
        randomTickBlocks[Block.WEATHERED_COPPER_BULB] = true;
        randomTickBlocks[Block.OXIDIZED_COPPER_BULB] = true;
        randomTickBlocks[Block.COPPER_LANTERN] = true;
        randomTickBlocks[Block.EXPOSED_COPPER_LANTERN] = true;
        randomTickBlocks[Block.WEATHERED_COPPER_LANTERN] = true;
        randomTickBlocks[Block.OXIDIZED_COPPER_LANTERN] = true;
        randomTickBlocks[Block.LIGHTNING_ROD] = true;
        randomTickBlocks[Block.EXPOSED_LIGHTNING_ROD] = true;
        randomTickBlocks[Block.WEATHERED_LIGHTNING_ROD] = true;
        randomTickBlocks[Block.OXIDIZED_LIGHTNING_ROD] = true;

        randomTickBlocks[Block.COPPER_CHEST] = true;
        randomTickBlocks[Block.EXPOSED_COPPER_CHEST] = true;
        randomTickBlocks[Block.WEATHERED_COPPER_CHEST] = true;
        randomTickBlocks[Block.OXIDIZED_COPPER_CHEST] = true;

        randomTickBlocks[Block.CHISELED_COPPER] = true;
        randomTickBlocks[Block.EXPOSED_CHISELED_COPPER] = true;
        randomTickBlocks[Block.WEATHERED_CHISELED_COPPER] = true;
        randomTickBlocks[Block.OXIDIZED_CHISELED_COPPER] = true;
        randomTickBlocks[Block.COPPER_GRATE] = true;
        randomTickBlocks[Block.EXPOSED_COPPER_GRATE] = true;
        randomTickBlocks[Block.WEATHERED_COPPER_GRATE] = true;
        randomTickBlocks[Block.OXIDIZED_COPPER_GRATE] = true;
        randomTickBlocks[Block.COPPER_DOOR] = true;
        randomTickBlocks[Block.EXPOSED_COPPER_DOOR] = true;
        randomTickBlocks[Block.WEATHERED_COPPER_DOOR] = true;
        randomTickBlocks[Block.OXIDIZED_COPPER_DOOR] = true;
        randomTickBlocks[Block.COPPER_TRAPDOOR] = true;
        randomTickBlocks[Block.EXPOSED_COPPER_TRAPDOOR] = true;
        randomTickBlocks[Block.WEATHERED_COPPER_TRAPDOOR] = true;
        randomTickBlocks[Block.OXIDIZED_COPPER_TRAPDOOR] = true;
        randomTickBlocks[Block.COPPER_GOLEM_STATUE] = true;
        randomTickBlocks[Block.EXPOSED_COPPER_GOLEM_STATUE] = true;
        randomTickBlocks[Block.WEATHERED_COPPER_GOLEM_STATUE] = true;
        randomTickBlocks[Block.OXIDIZED_COPPER_GOLEM_STATUE] = true;
        randomTickBlocks[Block.COPPER_BARS] = true;
        randomTickBlocks[Block.EXPOSED_COPPER_BARS] = true;
        randomTickBlocks[Block.WEATHERED_COPPER_BARS] = true;
        randomTickBlocks[Block.OXIDIZED_COPPER_BARS] = true;
        randomTickBlocks[Block.COPPER_CHAIN] = true;
        randomTickBlocks[Block.EXPOSED_COPPER_CHAIN] = true;
        randomTickBlocks[Block.WEATHERED_COPPER_CHAIN] = true;
        randomTickBlocks[Block.OXIDIZED_COPPER_CHAIN] = true;

        randomTickBlocks[BlockID.BUDDING_AMETHYST] = true;

        randomTickBlocks[Block.OPEN_EYEBLOSSOM] = true;
        randomTickBlocks[Block.CLOSED_EYEBLOSSOM] = true;
        randomTickBlocks[Block.CREAKING_HEART] = true;
    }

    @NonComputationAtomic
    public final Long2ObjectNonBlockingMap<Entity> updateEntities = new Long2ObjectNonBlockingMap<>();

    @NonComputationAtomic
    private final Long2ObjectNonBlockingMap<BlockEntity> blockEntities = new Long2ObjectNonBlockingMap<>();

    @NonComputationAtomic
    private final Map<Long, Player> players = new PlayerRangeMap();

    @NonComputationAtomic
    private final Long2ObjectNonBlockingMap<Entity> entities = new Long2ObjectNonBlockingMap<>();

    private final ConcurrentLinkedQueue<BlockEntity> updateBlockEntities = new ConcurrentLinkedQueue<>();

    private final Server server;

    private final int levelId;

    private volatile LevelProvider provider;
    private EnderDragonFight enderDragonFight;
    /**
     * 防止读取provider时卸载世界导致空指针
     */
    public final ReentrantReadWriteLock providerLock = new ReentrantReadWriteLock();

    private final Map<Integer, ChunkLoader> loaders = new ConcurrentHashMap<>();

    private final Map<Integer, Integer> loaderCounter = new ConcurrentHashMap<>();

    private final Object chunkLoaderRegistryLock = new Object();

    /**
     * Primitive keys avoid boxing and mix both coordinates of {@link #chunkHash(int, int)}.
     * Long.hashCode folds them into x ^ z, causing colliding bins for diagonal chunks.
     * Keep concurrent outer-map reads available to the chunk-loading pipeline.
     */
    private final Long2ObjectNonBlockingMap<Map<Integer, ChunkLoader>> chunkLoaders = new Long2ObjectNonBlockingMap<>();

    // Same coordinate mixing and concurrent publication as chunkLoaders, without boxed tree bins.
    private final Long2ObjectNonBlockingMap<Map<Integer, Player>> playerLoaders = new Long2ObjectNonBlockingMap<>();

    private final Map<Long, Deque<DataPacket>> chunkPackets = new ConcurrentHashMap<>();

    /**
     * 未使用区块的到期卸载队列：最旧优先，重新入队移到队尾，见 {@link ChunkUnloadQueue}。
     * <p>Chunks waiting out their unload grace period, oldest first; see {@link ChunkUnloadQueue}.
     */
    private final ChunkUnloadQueue unloadQueue = new ChunkUnloadQueue();

    // drain 的 Level 侧判断，缓存以避免每次卸载分配回调 / Level-side decisions for drain, cached to avoid per-pass callbacks.
    private final ChunkUnloadQueue.Target unloadTarget = new ChunkUnloadQueue.Target() {
        @Override
        public boolean isChunkInUse(long hash) {
            return Level.this.isChunkInUse(hash);
        }

        @Override
        public boolean isChunkSaveBacklogged() {
            return Level.this.isChunkSaveBacklogged();
        }

        @Override
        public boolean unloadChunk(long hash) {
            return Level.this.unloadChunk(Level.getHashX(hash), Level.getHashZ(hash), true);
        }
    };

    private int time;

    public boolean stopTime;

    public float skyLightSubtracted;

    private final String folderName;

    // 保留区块键，软引用被回收或因超限清除时整块重发。
    // Keep the chunk key so a collected or over-limit change set triggers a full resend.
    private final Long2ObjectOpenHashMap<SoftReference<IntSet>> changedBlocks = new Long2ObjectOpenHashMap<>();
    // 生成线程移交、世界线程下发的列改动。Column edits handed over by generation and announced on the level thread.
    private volatile Queue<GeneratedEdits> generatedEdits;

    /**
     * Hard ceiling on how many normal block updates one tick is allowed to perform.
     *
     * <p>The normal update queue is re-entrant: an update performed while draining it can push
     * more updates into the very same drain, so a runaway cascade (liquids, falling blocks,
     * redstone loops, a huge fill) keeps the main thread busy for as long as it produces work -
     * until the watchdog kills the server and the worlds are saved from whatever state they were
     * in. The ceiling turns that freeze into a stutter: the remainder simply stays in the queue
     * and is performed by the next tick, so nothing is lost. Ordinary play never reaches it.
     */
    private static final int MAX_NORMAL_UPDATES_PER_TICK =
            Math.max(1024, Integer.getInteger("nukkit.maxBlockUpdatesPerTick", 200_000));

    /** Block update work slower than this gets a line in the server log. */
    private static final long SLOW_BLOCK_UPDATE_NANOS =
            Math.max(1L, Long.getLong("nukkit.slowBlockUpdateMillis", 50L)) * 1_000_000L;

    /** At most one block update report per level per this many milliseconds. */
    private static final long BLOCK_UPDATE_REPORT_INTERVAL_MS = 10_000L;

    private final BlockUpdateScheduler updateQueue;
    private final Queue<QueuedUpdate> normalUpdateQueue = new ConcurrentLinkedDeque<>();
    /** Size of {@link #normalUpdateQueue}: the queue itself only counts in linear time. */
    private final AtomicInteger normalUpdateQueueSize = new AtomicInteger();
    private int normalBlockUpdatesLastTick;
    private int scheduledBlockUpdatesLastTick;
    private long blockUpdateNanosLastTick;
    private long blockUpdateFuseTrips;
    private long lastBlockUpdateReport;
    private final Map<Long, Set<Integer>> lightQueue = new ConcurrentHashMap<>(8, 0.9f, 1);

    private final Map<GameVersion, ConcurrentMap<Long, Int2ObjectMap<Player>>> chunkSendQueues = new ConcurrentHashMap<>();
    private final Map<GameVersion, LongSet> chunkSendTasks = new ConcurrentHashMap<>();
    private final Map<GameVersion, LongSet> pendingChunkRequests = new ConcurrentHashMap<>();

    @Getter
    private final FlightNavigation flightNavigation = new FlightNavigation();

    private final Cache<Long, Boolean> entityNearbyCacheDirty = Caffeine.newBuilder()
            .maximumSize(512)
            .expireAfterWrite(1, TimeUnit.SECONDS)
            .build();

    private final Cache<Long, Object> nearbyEntitiesCache = Caffeine.newBuilder()
            .maximumSize(4096)
            .expireAfterWrite(700, TimeUnit.MILLISECONDS)
            .build();

    public record NearbyPlayerTargets(List<Player> players) {
        private static final NearbyPlayerTargets EMPTY = new NearbyPlayerTargets(List.of());

        public NearbyPlayerTargets {
            players = List.copyOf(players);
        }
    }

    /** Live EntityRideable count in this level; lets the per-tick rideable proximity probe skip entirely when zero. */
    private final AtomicInteger rideableEntityCount = new AtomicInteger();

    private final Map<Long, Boolean> chunkPopulationQueue = new Long2ObjectNonBlockingMap<>();
    // 值为 3×3 锁的属主列 hash；并发实现保证世界线程与回调线程互见
    // Values are the owning column hash; the concurrent map keeps level and callback threads coherent
    private final Map<Long, Long> chunkPopulationLock = new Long2ObjectNonBlockingMap<>();
    private final Map<Long, ChunkLightRetry> chunkLightRetries = new Long2ObjectNonBlockingMap<>();
    // 同一列的加载补光和结构重照共用占用标记，否则后挂载的副本会覆盖先前的结果。
    // Load-time and structure light tasks share a column marker so their copies cannot replace each other.
    private LongSet chunkPlainLightTasks;
    private static final int RESTORED_LIGHT_RETRY_TICKS = 200;
    private Long2LongLinkedOpenHashMap restoredStructureLights;

    private synchronized LongSet plainLightTasks() {
        if (this.chunkPlainLightTasks == null) {
            this.chunkPlainLightTasks = LongSets.synchronize(new LongOpenHashSet());
        }
        return this.chunkPlainLightTasks;
    }

    private static final class ChunkLightRetry {
        // 主线程与各世界线程都会读写 busy
        // The main thread and level threads both read and write busy
        private volatile boolean busy;
    }
    private final Map<Long, Boolean> chunkGenerationQueue = new Long2ObjectNonBlockingMap<>();
    private final int chunkGenerationQueueSize;
    private final int chunkPopulationQueueSize;

    private final VibrationManager vibrationManager = new SimpleVibrationManager(this);

    private boolean autoSave;
    private boolean autoCompaction;
    @Getter
    @Setter
    private boolean saveOnUnloadEnabled = true;
    public volatile boolean isBeingConverted;

    private BlockMetadataStore blockMetadata;

    private final boolean useSections;

    private final Vector3 temporalVector;

    public int sleepTicks = 0;

    private final int chunkTickRadius;
    private final Long2IntMap chunkTickList = new Long2IntOpenHashMap();
    // 区域可能重叠。仅在区域变化时重建并发布并集，卸载检查无需逐区扫描。
    // Publish the union only on area changes so unload checks never scan overlapping areas.
    private volatile LongSet tickingAreaChunks;
    private final int chunksPerTicks;
    private final boolean clearChunksOnTick;

    private int updateLCG = ThreadLocalRandom.current().nextInt();

    private static final int LCG_CONSTANT = 1013904223;

    private volatile int tickRate;
    public volatile int tickRateTime = 0;
    public volatile int tickRateCounter = 0;

    // Notice: These shouldn't be used in the internal methods
    // Check the dimension id instead
    @Deprecated
    public final boolean isNether;
    @Deprecated
    public final boolean isEnd;

    private final Class<? extends Generator> generatorClass;
    // Own the generators in the level. A ThreadLocal value retains this level through
    // PopChunkManager's dimension supplier even after close() removes the main-thread value.
    // Weak keys also release generators whose temporary async worker has terminated.
    private final Map<Thread, Generator> generators = new WeakHashMap<>();

    private boolean raining;
    private int rainingIntensity;
    private int rainTime;
    private boolean thundering;
    private int thunderTime;

    private volatile long levelCurrentTick;

    private DimensionData dimensionData;

    public GameRules gameRules;

    private final boolean randomTickingEnabled;

    @Getter
    private ExecutorService asyncChuckExecutor;
    private ExecutorService asyncChunkLoadExecutor;
    private volatile boolean chunkLoadsClosing;
    // 每世界在飞异步读取上限,为共享池提供背压(取代原每世界有界队列)
    // Per-level in-flight cap for async reads, backpressure for the shared pool (replaces the old bounded queue)
    private Semaphore asyncChunkLoadSlots;
    // 已开始执行(含原生读)的任务数;close 排空只等这些,不排队的
    // Tasks that have started executing (native read included); close drains only these, never queued ones
    private final AtomicInteger runningAsyncChunkLoads = new AtomicInteger();
    // 排空超时;包内可变以便测试注入(生产只读,volatile 保证注入后可见)
    // Drain timeout; mutable for tests (read-only in production, volatile so an injection is visible)
    volatile long asyncChunkLoadDrainTimeoutMillis = 10_000L;
    private final Queue<NetworkChunkSerializer.NetworkChunkSerializerCallbackData> asyncChunkRequestCallbackQueue = new ConcurrentLinkedQueue<>();

    // 序列化失败时投递回主线程清理 tasks(tasks 非线程安全,async 线程不能直接碰)
    // Posted to main thread to clear tasks (tasks isn't thread-safe; async worker can't touch it)
    private final Queue<FailedChunkRequest> asyncChunkRequestFailedQueue = new ConcurrentLinkedQueue<>();

    // 任务提交 tick,用于超时自愈 / Submit tick for timeout self-healing
    private final Object2ObjectMap<GameVersion, Long2LongOpenHashMap> chunkSendTaskStartTick = new Object2ObjectOpenHashMap<>();

    // 区块请求代次(仅主线程):受理时分配单调 id,回调回传比对,不符即丢;id 不复用,收尾即删
    // Chunk request epochs (main thread): a monotonic id per acceptance, echoed by
    // callbacks and dropped on mismatch; ids are never reused, so entries are deleted on completion
    private final Object2ObjectMap<GameVersion, Long2LongOpenHashMap> chunkRequestEpochs = new Object2ObjectOpenHashMap<>();
    private long nextChunkRequestId;

    /**
     * 连接/角落位驱动的方块 id 白名单（楼梯/栅栏/玻璃板/铁栏/绊线），延迟初始化。
     * <p>
     * Lazy-initialized id whitelist of connection/corner-driven blocks (stairs/fences/panes/bars/tripwire).
     */
    private static volatile IntSet connectionDrivenBlockIds;
    private static final int CHUNK_SEND_TIMEOUT_TICKS = 200;

    // 异步区块加载:pending 去重 + 完成队列,主线程 doTick 中挂载 / Async chunk loading: pending dedup + completion queue, mounted on the main thread in doTick
    // 包内可见以便单元测试 / package-private for unit tests
    final ConcurrentHashMap<Long, PendingChunkLoad> pendingChunkLoads = new ConcurrentHashMap<>();
    final Queue<PendingChunkLoad> completedChunkLoads = new ConcurrentLinkedQueue<>();

    static final class PendingChunkLoad {
        final int x;
        final int z;
        final long hash;
        final LevelProvider provider;
        volatile BaseFullChunk chunk;
        volatile Throwable failure;
        volatile boolean invalidated;
        // 预读和玩家离开可分属不同线程。发布后与加载器注册共用 chunkLoaderRegistryLock。
        // Prefetch and disconnect can run on different threads. After publication use chunkLoaderRegistryLock.
        Set<Player> prefetchers;
        boolean prefetchOnly;

        PendingChunkLoad(int x, int z, long hash, LevelProvider provider) {
            this.x = x;
            this.z = z;
            this.hash = hash;
            this.provider = provider;
        }
    }

    static final class FailedChunkRequest {
        final GameVersion protocol;
        final int x;
        final int z;
        final long sequence;
        final ChunkRequestOwner owner;

        FailedChunkRequest(GameVersion protocol, int x, int z) {
            this(protocol, x, z, 0L);
        }

        FailedChunkRequest(GameVersion protocol, int x, int z, long sequence) {
            this(protocol, x, z, sequence, null);
        }

        FailedChunkRequest(GameVersion protocol, int x, int z, long sequence, ChunkRequestOwner owner) {
            this.owner = owner;
            this.protocol = protocol;
            this.x = x;
            this.z = z;
            this.sequence = sequence;
        }
    }

    private record ChunkCallbackContext(Level level, GameVersion protocol, int x, int z,
                                        long sequence, ChunkRequestOwner owner) { }

    private static final ThreadLocal<ChunkCallbackContext> CHUNK_CALLBACK_CONTEXT = new ThreadLocal<>();

    private void withChunkCallbackContext(GameVersion protocol, int x, int z, long sequence,
                                         ChunkRequestOwner owner, Runnable hook) {
        ChunkCallbackContext previous = CHUNK_CALLBACK_CONTEXT.get();
        CHUNK_CALLBACK_CONTEXT.set(new ChunkCallbackContext(this, protocol, x, z, sequence, owner));
        try { hook.run(); }
        finally {
            if (previous == null) CHUNK_CALLBACK_CONTEXT.remove();
            else CHUNK_CALLBACK_CONTEXT.set(previous);
        }
    }

    private ChunkRequestOwner scopedChunkCallbackOwner(GameVersion protocol, int x, int z, long sequence) {
        ChunkCallbackContext context = CHUNK_CALLBACK_CONTEXT.get();
        return context != null && context.level == this && context.protocol == protocol
                && context.x == x && context.z == z && context.sequence == sequence ? context.owner : null;
    }

    private final boolean antiXray;

    // === Parallel level tick fields ===
    private volatile boolean parallelTickEnabled;
    // 标记当前 GameLoop 是否被主动停止（按代隔离）
    private volatile AtomicBoolean currentIntentionalStop;
    private volatile GameLoop gameLoop;
    private volatile Thread levelThread;
    private volatile long nextLevelThreadTick;
    // 主线程在世界线程停止期间接管 tick 的最新服务器 tick；重启线程时判断实体 lastUpdate 所处时基域
    // Latest server tick while the primary thread ticked this level during a thread stop;
    // used on restart to pick the time-base domain the entities' lastUpdate values live in
    private volatile long mainThreadTakeoverTick;
    private final Queue<Runnable> syncTaskQueue = new LinkedBlockingQueue<>(1024);
    private final Queue<SyncPacketEntry> syncPacketQueue = new LinkedBlockingQueue<>(8192);
    // 生命周期锁：串化 start/stop 与接纳判定+入队；锁内绝不 join
    private final Object lifecycleLock = new Object();
    // 读锁内触发的延迟关闭标记，供 unload() 区分"延迟中"与"卡死中止"
    private volatile boolean closeDeferred;
    // close() 中止后的有界重试：直接放弃会留"已广播卸载但世界仍注册"的半卸载状态
    // Bounded retry after a close() abort; giving up would strand a half-unloaded level
    private static final int MAX_CLOSE_RETRIES = 5;
    private final AtomicInteger closeRetries = new AtomicInteger();
    private volatile boolean closeCompletionPending;
    // 全量存档进行中（世界线程），Watchdog 据此不把合法长存档误报为卡死
    // A full save is running on the level thread; the Watchdog uses this to skip
    // false "stopped responding" alarms for legitimately long saves
    private volatile boolean saveInProgress;
    private static final int QUEUE_WARN_THRESHOLD = 1000;
    private static final int QUEUE_CHECK_INTERVAL = 200;
    private int queueCheckCounter;

    // 用于实现世界监听的回调，参数为 (previousBlock, newBlock) / Callbacks for world listening, params (previousBlock, newBlock)
    private static final AtomicInteger callbackIdCounter = new AtomicInteger();
    private final Int2ObjectMap<BiConsumer<Block, Block>> callbackBlockSet = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectMap<BiConsumer<Long, DataPacket>> callbackChunkPacketSend = new Int2ObjectOpenHashMap<>();
    // 只读快照：注册/移除时在监视器内重建，热路径零锁零分配迭代
    @SuppressWarnings("unchecked")
    private volatile BiConsumer<Block, Block>[] callbackBlockSetSnapshot = new BiConsumer[0];
    @SuppressWarnings("unchecked")
    private volatile BiConsumer<Long, DataPacket>[] callbackChunkPacketSendSnapshot = new BiConsumer[0];

    public Level(Server server, String name, String path, Class<? extends LevelProvider> provider) {
        this.levelId = levelIdCounter.getAndIncrement();
        this.blockMetadata = new BlockMetadataStore(this);
        this.server = server;
        this.autoSave = server.getAutoSave();
        this.autoCompaction = server.isAutoCompactionEnabled();

        try {
            this.provider = provider.getConstructor(Level.class, String.class).newInstance(this, path);
        } catch (Exception e) {
            throw new LevelException("Caused by " + Utils.getExceptionMessage(e));
        }

        LevelProvider levelProvider = this.requireProvider();

        levelProvider.updateLevelName(name);

        this.server.getLogger().info(this.server.getLanguage().translateString("nukkit.level.preparing",
                TextFormat.GREEN + levelProvider.getName() + TextFormat.WHITE));

        this.generatorClass = Generator.getGenerator(levelProvider.getGenerator());

        try {
            this.useSections = (boolean) provider.getMethod("usesChunkSection").invoke(null);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        this.folderName = name;
        this.time = (int) levelProvider.getTime();

        this.raining = levelProvider.isRaining();
        this.rainTime = levelProvider.getRainTime();
        if (this.rainTime <= 0) {
            setRainTime(Utils.random.nextInt(168000) + 12000);
        }

        this.thundering = levelProvider.isThundering();
        this.thunderTime = levelProvider.getThunderTime();
        if (this.thunderTime <= 0) {
            setThunderTime(Utils.random.nextInt(168000) + 12000);
        }

        this.levelCurrentTick = levelProvider.getCurrentTick();
        this.updateQueue = new BlockUpdateScheduler(this, levelCurrentTick);

        this.chunkTickRadius = Math.min(this.server.getViewDistance(), Math.max(1, this.server.getServerConfig().chunkSettings().tickingRadius()));
        this.chunksPerTicks = this.server.getServerConfig().chunkSettings().tickingPerTick();
        this.chunkGenerationQueueSize = this.server.getServerConfig().chunkSettings().generationQueueSize();
        this.chunkPopulationQueueSize = this.server.getServerConfig().chunkSettings().generationPopulationQueueSize();
        this.chunkTickList.clear();
        this.clearChunksOnTick = this.server.getServerConfig().chunkSettings().clearChunkTickList();
        this.temporalVector = new Vector3(0, 0, 0);
        this.tickRate = 1;

        this.skyLightSubtracted = this.calculateSkylightSubtracted(1);

        this.isNether = name.equals("nether");
        this.isEnd = name.equals("the_end");

        this.randomTickingEnabled = !Server.noTickingWorlds.contains(name);

        this.antiXray = Server.antiXrayWorlds.contains(name);

        if (this.server.asyncChunkSending) {
            // 全服共享双 lane 池:忙世界可借闲世界的核,而非各自 1 线程
            // Server-wide shared lanes: a busy world borrows idle worlds' cores instead of one thread each
            this.asyncChuckExecutor = this.server.getChunkSerializationPool();
            this.asyncChunkLoadExecutor = this.server.getWorldChunkLoadPool();
            // 上限沿用原每世界队列容量公式
            // Cap reuses the old per-level queue capacity formula
            this.asyncChunkLoadSlots = new Semaphore(Math.max(16, this.chunkGenerationQueueSize));
        }

        // 注册方块变更回调，用于清理红石 override 标记 (issue #782)
        this.addCallbackBlockSet(RedstoneToggleHelper::onBlockChanged);
    }

    public static long chunkHash(int x, int z) {
        return (((long) x) << 32) | (z & 0xffffffffL);
    }

    @Deprecated
    public static long blockHash(int x, int y, int z) {
        DimensionData overworld = DimensionEnum.OVERWORLD.getDimensionData();
        if (y < overworld.getMinHeight() || y > overworld.getMaxHeight()) {
            throw new IllegalArgumentException("Y coordinate " + y + " is out of range!");
        }
        return blockHash(x, y, z, overworld);
    }

    public static long blockHash(int x, int y, int z, DimensionData dimensionData) {
        return (((long) x & (long) 0xFFFFFFF) << 36) | ((long) (capWorldY(y, dimensionData) - dimensionData.getMinHeight()) << 28) | ((long) z & (long) 0xFFFFFFF);
    }

    public static int localBlockHash(double x, double y, double z, DimensionData dimensionData) {
        byte hi = (byte) (((int) x & 15) + (((int) z & 15) << 4));
        short lo = (short) (capWorldY((int) y, dimensionData) - dimensionData.getMinHeight());
        return (hi & 0xFF) << 16 | lo;
    }

    public static Vector3 getBlockXYZ(long chunkHash, int blockHash, DimensionData dimensionData) {
        int hi = (byte) (blockHash >>> 16);
        int lo = (short) blockHash;
        int y = capWorldY(lo + dimensionData.getMinHeight(), dimensionData);
        int x = (hi & 0xF) + (getHashX(chunkHash) << 4);
        int z = ((hi >> 4) & 0xF) + (getHashZ(chunkHash) << 4);
        return new Vector3(x, y, z);
    }

    public static BlockVector3 blockHash(double x, double y, double z) {
        return new BlockVector3((int) x, (int) y, (int) z);
    }

    public static int chunkBlockHash(int x, int y, int z) {
        return (x << 12) | (z << 8) | y;
    }

    public static int getHashX(long hash) {
        return (int) (hash >> 32);
    }

    public static int getHashZ(long hash) {
        return (int) hash;
    }

    public static Vector3 getBlockXYZ(BlockVector3 hash) {
        return new Vector3(hash.x, hash.y, hash.z);
    }

    public static Chunk.Entry getChunkXZ(long hash) {
        return new Chunk.Entry(getHashX(hash), getHashZ(hash));
    }

    private static int capWorldY(int y, DimensionData dimensionData) {
        return Math.max(Math.min(y, dimensionData.getMaxHeight()), dimensionData.getMinHeight());
    }

    public static int generateChunkLoaderId(ChunkLoader loader) {
        if (loader.getLoaderId() == 0) {
            return chunkLoaderCounter.getAndIncrement();
        } else {
            throw new IllegalStateException("ChunkLoader has a loader id already assigned: " + loader.getLoaderId());
        }
    }

    public int getTickRate() {
        return tickRate;
    }

    public int getTickRateTime() {
        return tickRateTime;
    }

    public void setTickRate(int tickRate) {
        this.tickRate = tickRate;
    }

    public void initLevel() {
        Generator generator = getGenerator();
        this.dimensionData = generator.getDimensionData();
        //Anvil 不支持384世界高度
        if (this.dimensionData.getDimensionId() == DIMENSION_OVERWORLD && this.provider instanceof Anvil) {
            this.dimensionData = DimensionData.LEGACY_DIMENSION;
        }
        this.gameRules = this.requireProvider().getGamerules();
        if (this.dimensionData.getDimensionId() == DIMENSION_THE_END) {
            this.enderDragonFight = new EnderDragonFight(this);
        }
    }

    public EnderDragonFight getEnderDragonFight() {
        return this.enderDragonFight;
    }

    public Generator getGenerator() {
        Thread thread = Thread.currentThread();
        synchronized (this.generators) {
            if (this.generators.containsKey(thread)) {
                return this.generators.get(thread);
            }
        }
        // One thread owns each key. Construct outside the map monitor so provider access
        // and custom generator initialization cannot invert the lock order during close().
        Generator generator;
        try {
            generator = generatorClass.getConstructor(Map.class).newInstance(requireProvider().getGeneratorOptions());
            NukkitRandom rand = new NukkitRandom(getSeed());
            if (Server.getInstance().isPrimaryThread()) {
                generator.init(this, rand);
            }
            generator.init(new PopChunkManager(getSeed(), this::getDimensionData), rand);
        } catch (Throwable e) {
            Server.getInstance().getLogger().logException(e);
            generator = null;
        }
        synchronized (this.generators) {
            this.generators.put(thread, generator);
        }
        return generator;
    }

    public BlockMetadataStore getBlockMetadata() {
        return this.blockMetadata;
    }

    public Server getServer() {
        return server;
    }

    final public LevelProvider getProvider() {
        return this.provider;
    }

    @NotNull
    public final LevelProvider requireProvider() {
        LevelProvider levelProvider = getProvider();
        if (levelProvider == null) {
            LevelException levelException = new LevelException("The level \"" + getFolderName() + "\" is already closed (have no providers)");
            try {
                this.server.getLevels().remove(this.levelId);
                Level defaultLevel = Server.getInstance().getDefaultLevel();
                for (Player player : new ArrayList<>(this.getPlayers().values())) {
                    if (this == defaultLevel || defaultLevel == null) {
                        player.close(player.getLeaveMessage(), "Default level unload");
                    } else {
                        player.teleport(this.server.getDefaultLevel().getSafeSpawn(), null);
                    }
                }
            } catch (Exception e) {
                levelException.addSuppressed(e);
            }
            throw levelException;
        }
        return levelProvider;
    }

    final public int getId() {
        return this.levelId;
    }

    // === Parallel level tick methods ===

    public void startLevelThread() {
        synchronized (lifecycleLock) {
            // 避免与仍在退出的旧线程形成两个并发 doTick 循环
            // Avoid a second doTick loop racing the still-exiting old thread
            if (this.levelThread != null && this.levelThread.isAlive()) {
                server.getLogger().warning("Level thread for '" + this.getName() + "' is still running; not starting a new one");
                return;
            }
            this.parallelTickEnabled = true;
            // 首次启动对齐服务器 tick；正常重启从自身上次 tick 续跑（不取 max，避免滞后差值一次性前跳）；
            // 主线程接管过的世界必须重新对齐，判定用"发生过接管"标记而非数值比较（超载时服务器
            // tick 可落后 loop tick，数值比较会漏判，重启后实体 tickDiff 巨正）
            // First start aligns to the server tick, a restart resumes its own; realignment is decided by the
            // takeover marker, not a numeric compare (an overloaded server tick can trail the loop tick)
            long initialTick;
            boolean alignToServerTick = this.mainThreadTakeoverTick != 0L;
            if (this.nextLevelThreadTick <= 0 || alignToServerTick) {
                initialTick = (long) server.getTick();
            } else {
                initialTick = this.nextLevelThreadTick;
            }
            this.nextLevelThreadTick = initialTick;
            this.mainThreadTakeoverTick = 0L;
            if (alignToServerTick) {
                // 域切回 loop 时基：重置值须比首帧 tick 小 1——首帧回调先于 tick++，重置为
                // initialTick 则首帧 tickDiff==0，实体会被 onUpdate 判 false 逐出 updateEntities
                // Domain switch back to the loop base: reset to one below the first frame's tick (the callback
                // runs before tick++), or tickDiff==0 evicts every entity on the first frame
                for (Entity entity : this.getEntities()) {
                    entity.resetLastUpdate(initialTick - 1);
                }
            }
            AtomicBoolean intentionalStop = new AtomicBoolean(false);
            this.currentIntentionalStop = intentionalStop;
            this.gameLoop = GameLoop.builder()
                    .currentTick(initialTick)
                    .onStart(() -> server.getLogger().info("Level thread started: " + this.getName()))
                    .onTick((loop, startNanos) -> this.levelThreadTick((int) loop.getTick(), startNanos))
                    .onIdle(this::handleSyncPackets)
                    .onStop(() -> this.finishLevelThread(intentionalStop.get()))
                    .build();
            this.levelThread = new Thread(gameLoop::startLoop, "Level Thread - " + this.getName());
            this.levelThread.setDaemon(true);
            server.registerLevelThread(this.levelThread);
            this.levelThread.start();
        }
    }

    public void stopLevelThread() {
        Thread thread;
        synchronized (lifecycleLock) {
            thread = this.levelThread;
            if (thread == null || !thread.isAlive()) return;
            this.stopGameLoopIntentionally();
        }
        if (thread == Thread.currentThread()) return;
        try {
            thread.join(5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (thread.isAlive()) {
            server.getLogger().error("Level thread for '" + this.getName() + "' did not stop within 5s; interrupting");
            thread.interrupt();
        }
    }

    private void finishLevelThread(boolean intentional) {
        synchronized (lifecycleLock) {
            this.nextLevelThreadTick = Math.max(this.nextLevelThreadTick, this.gameLoop.getTick());
        }
        // 停止接收后仍由旧线程排空队列，回调期间不持有生命周期锁。
        // The retiring owner drains accepted work without holding the lifecycle lock.
        try {
            this.processScheduledTasks();
            this.handleSyncPackets();
        } finally {
            synchronized (lifecycleLock) {
                this.parallelTickEnabled = false;
            }
            server.unregisterLevelThread(Thread.currentThread());
        }
        if (intentional) {
            server.getLogger().info("Level thread stopped: " + this.getName());
        } else {
            server.getLogger().error("Level thread for '" + this.getName() + "' stopped unexpectedly");
        }
    }

    /**
     * 主线程在本世界线程停止期间接管 tick 时调用（Server.checkTickUpdates 两个接管点）：
     * 记录服务器时基；首次接管（域切换瞬间）统一重置全体实体 lastUpdate，避免跨域
     * tickDiff 巨跳（age 一次性结算/实体被移出 updateEntities）。从未并行的世界为 no-op。
     * <p>
     * Called when the primary thread ticks this level while its thread is stopped: records the
     * server-tick domain, and on the first takeover (domain switch) resets every entity's
     * lastUpdate so the first cross-domain tickDiff stays ~1 instead of jumping by the drift.
     * No-op for levels that never ran a thread.
     */
    public void noteMainThreadTakeoverTick(long serverTick) {
        if (this.gameLoop == null || serverTick <= this.mainThreadTakeoverTick) {
            return;
        }
        boolean firstTakeover = this.mainThreadTakeoverTick == 0L;
        this.mainThreadTakeoverTick = serverTick;
        if (firstTakeover) {
            // 重置值比接管首拍 tick 小 1：本拍 doTick 紧随其后，重置为 serverTick 会令首拍 tickDiff==0 逐出实体
            // Reset one below the takeover tick: doTick runs right after, and serverTick itself would make the first tickDiff 0
            for (Entity entity : this.getEntities()) {
                entity.resetLastUpdate(serverTick - 1);
            }
        }
    }

    /**
     * @return elapsed nanoseconds if tick executed, or -1 if skipped (tick rate limiting)
     */
    private long levelThreadTick(int currentTick, long startNanos) {
        processScheduledTasks();
        handleSyncPackets(); // Process queued packets at tick start; GameLoop onIdle also calls this to reduce latency

        // Periodic queue monitoring (runs even during tick rate limiting)
        if (++queueCheckCounter % QUEUE_CHECK_INTERVAL == 0) {
            checkQueueSizes();
        }

        // 快速路径：世界已关闭时直接停循环
        if (this.getProvider() == null) {
            this.stopGameLoopIntentionally();
            return -1;
        }

        // Handle player chunk network on level thread to avoid concurrent chunk state modification
        for (Player player : new ArrayList<>(this.getPlayers().values())) {
            if (player.isChangingLevel() || !player.isNetworkReady() || player.getLevel() != this) continue;
            player.drainTransferPackets();
            if (player.isChangingLevel() || player.getLevel() != this || player.closed) continue;
            player.checkNetwork();
            if (!player.isChangingLevel() && player.getLevel() == this) player.resetPacketCounters();
        }

        // 转换期间暂停 tick，队列任务/包仍会处理
        if (this.isBeingConverted) {
            return -1;
        }

        // Tick rate limiting（门槛对齐 Server.checkTickUpdates 的 tickRate > baseTickRate，
        // base-tick-rate > 1 时并行/非并行世界行为一致）
        if (this.isTickRateLimited()) {
            this.tickPlayersWhileThrottled(currentTick);
            return -1;
        }
        // 计数器重排与升/降速统一在下方 doTick 后的 autoTickRate 块内（master 语义）：
        // autoTickRate 关闭时 master 从不重排计数器（限流退化），此前每刻无条件重排与其不等价
        // Counter rearming and rate adjustment live in the autoTickRate block after doTick
        // (master semantics); with autoTickRate off, master never arms the counter

        this.providerLock.readLock().lock();
        try {
            if (this.getProvider() == null) {
                this.stopGameLoopIntentionally();
                return -1;
            }
            long start = System.currentTimeMillis();
            this.doTick(currentTick);
            this.nextLevelThreadTick = currentTick + 1L;
            this.tickRateTime = (int) (System.currentTimeMillis() - start);
            this.adjustAutoTickRate(this.tickRateTime);
        } finally {
            this.providerLock.readLock().unlock();
        }
        return System.nanoTime() - startNanos;
    }

    private void tickPlayersWhileThrottled(int currentTick) {
        for (Player player : new ArrayList<>(this.getPlayers().values())) {
            if (!player.spawned || player.closed || player.isChangingLevel()
                    || player.getLevel() != this || !player.isSpawnInitCompleted()) continue;
            try {
                player.onUpdate(currentTick);
            } catch (Exception e) {
                server.getLogger().error("Failed to tick player " + player.getName() + " in " + this.getName(), e);
            }
        }
    }

    /**
     * 限流判定与非并行路径（Server.checkTickUpdates）共用同一门槛：tickRate > baseTickRate。
     * <p>
     * Uses the same gate as the non-parallel path so both agree when base-tick-rate is configured above 1.
     */
    boolean isTickRateLimited() {
        return this.tickRate > this.server.getBaseTickRate() && --this.tickRateCounter > 0;
    }

    /**
     * 独立世界能在缩短一档的间隔内完成更新时逐步提速，主线程仍以 50 ms 为门槛。
     * <p>
     * A dedicated level can recover one slot at a time once the work fits. The main thread keeps its 50 ms threshold.
     */
    public void adjustAutoTickRate(int tickMs) {
        if (!this.server.isAutoTickRate()) {
            return;
        }
        if (this.tickRate > this.server.getBaseTickRate()
                && (tickMs < 50 || (this.isParallelTickEnabled() && tickMs < (this.tickRate - 1L) * 50))) {
            int r;
            this.setTickRate(r = this.tickRate - 1);
            if (r > this.server.getBaseTickRate()) {
                this.tickRateCounter = this.tickRate;
            }
            this.server.getLogger().debug("Raising level \"" + this.getName() + "\" tick rate to " + this.tickRate + " ticks");
        } else if (tickMs >= 50) {
            if (this.tickRate == this.server.getBaseTickRate()) {
                this.setTickRate(Math.max(this.server.getBaseTickRate() + 1,
                        Math.min(this.server.getAutoTickRateLimit(), tickMs / 50)));
                this.server.getLogger().debug("Level \"" + this.getName() + "\" took " + tickMs + "ms, setting tick rate to " + this.tickRate + " ticks");
            } else if ((tickMs / this.tickRate) >= 50 && this.tickRate < this.server.getAutoTickRateLimit()) {
                this.setTickRate(this.tickRate + 1);
                this.server.getLogger().debug("Level \"" + this.getName() + "\" took " + tickMs + "ms, setting tick rate to " + this.tickRate + " ticks");
            }
            this.tickRateCounter = this.tickRate;
        }
    }

    // 置 intentionalStop 再停循环，onStop 才不会误报 "stopped unexpectedly"
    private void stopGameLoopIntentionally() {
        AtomicBoolean intentionalStop = this.currentIntentionalStop;
        if (intentionalStop != null) {
            intentionalStop.set(true);
        }
        this.gameLoop.stop();
    }

    private void processScheduledTasks() {
        Runnable task;
        while ((task = syncTaskQueue.poll()) != null) {
            try {
                task.run();
            } catch (Exception e) {
                server.getLogger().logException(e);
            }
        }
    }

    public void addSyncPacketToQueue(Player player, DataPacket packet) {
        synchronized (lifecycleLock) {
            if (this.isParallelTickEnabled()) {
                if (!this.gameLoop.isRunning()) {
                    throw new RejectedExecutionException("Level packet queue stopping: " + this.getName());
                }
                player.reserveLevelPacket(this);
                if (!this.syncPacketQueue.offer(new SyncPacketEntry(player, packet))) {
                    player.releaseLevelPacket();
                    throw new RejectedExecutionException("Level packet queue full: " + this.getName());
                }
                this.gameLoop.wakeUp();
                return;
            }
        }
        this.forwardSyncPacket(player, packet);
    }

    protected void handleSyncPackets() {
        SyncPacketEntry entry;
        while ((entry = this.syncPacketQueue.poll()) != null) {
            Player player = entry.player();
            try {
                if (!player.isConnected() || player.deferTransferPacket(entry.packet())) continue;
                if (player.level != this) {
                    this.forwardSyncPacket(player, entry.packet());
                    continue;
                }
                if (!player.isNetworkReady() && player.deferPreSpawnPacket(entry.packet())) continue;
                player.handleDataPacket(entry.packet());
            } catch (Throwable t) {
                server.getLogger().error("Error while handling sync packet in world " + this.getName()
                        + " for player " + player.getName(), t);
            } finally {
                player.releaseLevelPacket();
            }
        }
    }

    private void forwardSyncPacket(Player player, DataPacket packet) {
        if (!player.isConnected() || player.deferTransferPacket(packet)) return;
        Level target = player.getLevel();
        if (target == null) return;
        if (target.isParallelTickEnabled()) {
            try {
                target.addSyncPacketToQueue(player, packet);
                return;
            } catch (RejectedExecutionException full) {
                // 旧队列已经接收，目标暂时饱和时仍需投递。
                // An accepted packet must survive backpressure at the destination.
                this.server.getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE,
                        () -> this.forwardSyncPacket(player, packet), 1);
                return;
            }
        }
        if (this.server.isPrimaryThread()) {
            player.handleDataPacket(packet);
        } else {
            this.server.getScheduler().scheduleTask(InternalPlugin.INSTANCE, () -> this.forwardSyncPacket(player, packet));
        }
    }

    /**
     * 队列满或世界线程停止中时明确拒绝，主线程不能越过已接收的任务。
     * <p>
     * Reject work on saturation or shutdown. The primary thread must never overtake accepted tasks.
     * @throws RejectedExecutionException if the level queue is full or stopping
     */
    public void scheduleSyncTask(Runnable task) {
        if (!this.tryScheduleSyncTask(task)) {
            throw new RejectedExecutionException("Level task queue full or stopping: " + this.getName());
        }
    }

    /** 可跳过的维护任务无需等待队列。Optional maintenance can skip a saturated tick. */
    @ApiStatus.Internal
    public boolean tryScheduleSyncTask(Runnable task) {
        synchronized (lifecycleLock) {
            if (this.isParallelTickEnabled()) {
                if (!this.gameLoop.isRunning() || !this.syncTaskQueue.offer(task)) return false;
                this.gameLoop.wakeUp();
                return true;
            }
        }
        if (this.server.isPrimaryThread()) {
            task.run();
        } else {
            this.server.getScheduler().scheduleTask(InternalPlugin.INSTANCE, () -> this.resumeAcceptedTask(task));
        }
        return true;
    }

    // 已交给主线程的任务可能撞上重启，不能丢弃任务或让关联 future 永久挂起。
    // A task accepted by the primary scheduler must survive a restart and complete its future.
    private void resumeAcceptedTask(Runnable task) {
        if (!this.tryScheduleSyncTask(task)) {
            this.server.getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE,
                    () -> this.resumeAcceptedTask(task), 1);
        }
    }

    /**
     * 在所属线程执行，拒绝入队或执行失败时通过 future 报告。主线程等待时须设置超时。
     * <p>
     * Run on the owner and report rejection or failure via the future. Bound waits on the primary thread.
     */
    public CompletableFuture<Void> scheduleSyncTaskAndWait(Runnable task) {
        try {
            if (this.isOwnThread()) {
                task.run();
                return CompletableFuture.completedFuture(null);
            }
            return CompletableFuture.runAsync(task, this::scheduleSyncTask);
        } catch (Exception e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    public boolean isOwnThread() {
        return this.isParallelTickEnabled() ? Thread.currentThread() == this.levelThread : this.server.isPrimaryThread();
    }

    public boolean isParallelTickEnabled() {
        return this.parallelTickEnabled && this.isLevelThreadAlive();
    }

    public boolean isLevelThreadAlive() {
        Thread t = this.levelThread;
        return t != null && t.isAlive();
    }

    public Thread getLevelThread() {
        return this.levelThread;
    }

    /**
     * @return 世界线程未运行时为 0 / 0 when the level thread is not running
     */
    public long getLevelThreadLastTickMillis() {
        GameLoop loop = this.gameLoop;
        return loop != null ? loop.getLastTickStartMillis() : 0L;
    }

    /**
     * @return 新实体 lastUpdate 应使用的 tick：并行模式为 GameLoop tick，否则为服务器 tick
     *         Tick used to initialize a new entity's lastUpdate: the GameLoop tick when parallel, otherwise the server tick
     */
    public long getTickForEntityInit() {
        GameLoop loop = this.gameLoop;
        return loop != null && this.isParallelTickEnabled() ? loop.getTick() : this.server.getTick();
    }

    public float getLevelTPS() {
        return gameLoop != null ? gameLoop.getTPS() : -1;
    }

    public float getLevelMSPT() {
        return gameLoop != null ? gameLoop.getMSPT() : -1;
    }

    private void checkQueueSizes() {
        int taskSize = syncTaskQueue.size();
        int packetSize = syncPacketQueue.size();
        if (taskSize > QUEUE_WARN_THRESHOLD) {
            server.getLogger().warning("Sync task queue for world '" + this.getName()
                    + "' is large (" + taskSize + "), server may be overloaded");
        }
        if (packetSize > QUEUE_WARN_THRESHOLD) {
            server.getLogger().warning("Sync packet queue for world '" + this.getName()
                    + "' is large (" + packetSize + "), server may be overloaded");
        }
    }

    public void close() {
        this.closeDeferred = false;
        // 读锁内调用 close 不能读→写升级，延迟到主线程下个调度点执行
        if (this.providerLock.getReadHoldCount() > 0) {
            this.closeDeferred = true;
            server.getLogger().warning("close() for level '" + this.getName()
                    + "' called while holding its provider read lock; deferring to the next primary-thread tick");
            this.server.getScheduler().scheduleTask(InternalPlugin.INSTANCE, this::close);
            return;
        }
        stopLevelThread();
        // 线程未确认停止时先重试再放弃；自身线程调用不算卡死
        Thread levelThread = this.levelThread;
        if (levelThread != null && levelThread.isAlive() && levelThread != Thread.currentThread()) {
            scheduleCloseRetry("level thread stuck; not tearing the provider down underneath it");
            return;
        }
        boolean interrupted = false;
        boolean locked = false;
        // 先关闭接纳并失效在途读取：新任务不再提交，已排队的启动后空转
        // Stop accepting and invalidate in-flight reads before tearing the provider down
        this.chunkLoadsClosing = true;
        for (PendingChunkLoad pending : this.pendingChunkLoads.values()) {
            pending.invalidated = true;
        }
        try {
            locked = this.providerLock.writeLock().tryLock(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            interrupted = true;
        }
        if (!locked) {
            scheduleCloseRetry("timed out acquiring provider write lock");
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
            return;
        }
        closeRetries.set(0);
        closeCompletionPending = false;
        try {
            interrupted = this.drainAsyncChunkLoads();
            this.closeProvider();
            this.enderDragonFight = null;
            this.provider = null;
            PopulatorJigsawStructure.onLevelClosed(this);
            this.generatedEdits = null;
            this.blockMetadata = null;
            this.server.getLevels().remove(this.levelId);
            synchronized (this.generators) {
                this.generators.clear();
            }
        } finally {
            this.providerLock.writeLock().unlock();
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void closeProvider() {
        if (this.enderDragonFight != null) {
            try {
                this.enderDragonFight.close();
            } catch (Exception e) {
                this.server.getLogger().error("Error closing Ender Dragon fight for level: " + this.getFolderName(), e);
            }
        }
        LevelProvider levelProvider = this.provider;
        if (levelProvider == null) {
            return;
        }
        if (this.autoSave) {
            try {
                this.save(true);
            } catch (Exception e) {
                this.server.getLogger().error("Error saving level before close: " + this.getName(), e);
            }
        }
        try {
            levelProvider.close();
        } catch (Exception e) {
            // Log error but don't propagate exception to ensure cleanup continues
            this.server.getLogger().error("Error closing level provider for: " + this.getName() + ", some resources may leak", e);
        }
    }

    /**
     * close() 中止后 1 秒在主线程重试，超次数才真正放弃。
     * <p>
     * Retries an aborted close() on the primary thread one second later, up to the attempt budget.
     */
    private void scheduleCloseRetry(String reason) {
        int attempt = closeRetries.incrementAndGet();
        if (attempt > MAX_CLOSE_RETRIES) {
            closeCompletionPending = false;
            server.getLogger().error("Level '" + this.getName() + "' close() giving up after " + MAX_CLOSE_RETRIES
                    + " retries (" + reason + "); the level remains registered in a half-unloaded state."
                    + " Resolve the cause and unload it manually.");
            return;
        }
        closeCompletionPending = true;
        server.getLogger().error("Level '" + this.getName() + "' close() aborted (" + reason + "); retrying "
                + attempt + "/" + MAX_CLOSE_RETRIES + " in 1s");
        this.server.getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE, this::close, 20);
    }

    /**
     * 有界排空本世界的异步区块读取:先批量失效 pending(排队未启动的任务此后空转,
     * 卸载不等他世界排入共享池的任务),再只等已在跑的原生读取;超时即放弃,迟到任务由
     * provider 的 closed 守卫安全空转,不无界挂起关服。序列化 lane 只碰主线程快照,无需等待。
     * 返回是否被中断。
     * <p>
     * Bounded drain: invalidate all pending first (queued tasks no-op; the close never waits
     * behind other worlds' queued work), then wait only for native reads already running; on
     * timeout, abandon — late tasks no-op safely through the provider's closed guard. The
     * serialization lane only touches main-thread snapshots and needs no wait.
     * Returns whether interrupted.
     */
    boolean drainAsyncChunkLoads() {
        if (this.asyncChunkLoadExecutor == null) {
            return false;
        }
        for (PendingChunkLoad pending : this.pendingChunkLoads.values()) {
            pending.invalidated = true;
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(this.asyncChunkLoadDrainTimeoutMillis);
        while (this.runningAsyncChunkLoads.get() > 0) {
            if (System.nanoTime() - deadline >= 0) {
                this.server.getLogger().warning("Async chunk loads for level " + this.getName() + " did not drain in time, abandoning wait");
                return false;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                return true;
            }
        }
        return false;
    }

    public void addSound(Vector3 pos, String sound) {
        this.addSound(pos, sound, (Player[]) null);
    }

    public void addSound(Vector3 pos, String sound, Player... players) {
        PlaySoundPacket packet = new PlaySoundPacket();
        packet.name = sound;
        packet.volume = 1;
        packet.pitch = 1;
        packet.x = pos.getFloorX();
        packet.y = pos.getFloorY();
        packet.z = pos.getFloorZ();

        if (players == null || players.length == 0) {
            addChunkPacket(pos.getFloorX() >> 4, pos.getFloorZ() >> 4, packet);
        } else {
            Server.broadcastPacket(players, packet);
        }
    }

    public void addSoundToViewers(Vector3 pos, cn.nukkit.level.Sound sound) {
        PlaySoundPacket packet = new PlaySoundPacket();
        packet.name = sound.getSound();
        packet.volume = 1f;
        packet.pitch = 1f;
        packet.x = pos.getFloorX();
        packet.y = pos.getFloorY();
        packet.z = pos.getFloorZ();
        addChunkPacket(pos.getFloorX() >> 4, pos.getFloorZ() >> 4, packet);
    }

    public void addSound(Vector3 pos, cn.nukkit.level.Sound sound) {
        this.addSound(pos, sound, 1, 1, (Player[]) null);
    }

    public void addSound(Vector3 pos, cn.nukkit.level.Sound sound, float volume, float pitch) {
        this.addSound(pos, sound, volume, pitch, (Player[]) null);
    }

    public void addSound(Vector3 pos, cn.nukkit.level.Sound sound, float volume, float pitch, Collection<Player> players) {
        this.addSound(pos, sound, volume, pitch, players.toArray(Player.EMPTY_ARRAY));
    }

    public void addSound(Vector3 pos, cn.nukkit.level.Sound sound, float volume, float pitch, Player... players) {
        Preconditions.checkArgument(volume >= 0 && volume <= 1, "Sound volume must be between 0 and 1");
        Preconditions.checkArgument(pitch >= 0, "Sound pitch must be higher than 0");

        PlaySoundPacket packet = new PlaySoundPacket();
        packet.name = sound.getSound();
        packet.volume = volume;
        packet.pitch = pitch;
        packet.x = pos.getFloorX();
        packet.y = pos.getFloorY();
        packet.z = pos.getFloorZ();

        if (players == null || players.length == 0) {
            addChunkPacket(pos.getFloorX() >> 4, pos.getFloorZ() >> 4, packet);
        } else {
            Server.broadcastPacket(players, packet);
        }
    }

    public void addSound(Sound sound) {
        this.addSound(sound, (Player[]) null);
    }

    public void addSound(Sound sound, Player player) {
        this.addSound(sound, new Player[]{player});
    }

    public void addSound(Sound sound, Player[] players) {
        DataPacket packet = sound.encode();
        if (packet != null) {
            if (players == null) {
                this.addChunkPacket((int) sound.x >> 4, (int) sound.z >> 4, packet);
            } else {
                Server.broadcastPacket(players, packet);
            }
        }
    }

    public void addSound(Sound sound, Collection<Player> players) {
        this.addSound(sound, players.toArray(Player.EMPTY_ARRAY));
    }

    public void addLevelSoundEvent(@NotNull Vector3 pos, int type, int data, int entityType) {
        this.addLevelSoundEvent(pos, type, data, entityType, null);
    }

    public void addLevelSoundEvent(@NotNull Vector3 pos, int type, int data, int entityType, Player[] players) {
        this.addLevelSoundEvent(pos, type, data, entityType, false, false, players);
    }

    public void addLevelSoundEvent(@NotNull Vector3 pos, int type, int data, int entityType, boolean isBaby, boolean isGlobal) {
        this.addLevelSoundEvent(pos, type, data, entityType, isBaby, isGlobal, null);
    }

    public void addLevelSoundEvent(@NotNull Vector3 pos, int type, int data, int entityType, boolean isBaby, boolean isGlobal, Player[] players) {
        String identifier = Entity.getEntityRuntimeMapping().get(entityType);
        if (identifier == null) {
            EntityDefinition entityDefinition = EntityManager.get().getDefinition(entityType);
            identifier = entityDefinition == null ? ":" : entityDefinition.getIdentifier();
        }
        this.addLevelSoundEvent(pos, type, data, identifier, isBaby, isGlobal, players);
    }

    public void addLevelSoundEvent(@NotNull Vector3 pos, int type) {
        this.addLevelSoundEvent(pos, type, null);
    }

    public void addLevelSoundEvent(@NotNull Vector3 pos, int type, Player[] players) {
        this.addLevelSoundEvent(pos, type, -1, players);
    }

    public void addLevelSoundEvent(int type, int pitch, int data, @NotNull Vector3 pos) {
        this.addLevelSoundEvent(type, pitch, data, pos, null);
    }

    public void addLevelSoundEvent(int type, int pitch, int data, @NotNull Vector3 pos, Player[] players) {
        this.addLevelSoundEvent(pos, type, data, ":", false, false, players);
    }

    public void addLevelSoundEvent(@NotNull Vector3 pos, int type, int data) {
        this.addLevelSoundEvent(pos, type, data, null);
    }

    public void addLevelSoundEvent(@NotNull Vector3 pos, int type, int data, Player[] players) {
        this.addLevelSoundEvent(pos, type, data, ":", false, false, players);
    }

    public void addLevelSoundEvent(@NotNull Vector3 pos, int type, int data, @NotNull String identifier, boolean isBaby, boolean isGlobal) {
        this.addLevelSoundEvent(pos, type, data, identifier, isBaby, isGlobal, null);
    }

    public void addLevelSoundEvent(@NotNull Vector3 pos, int type, int data, @NotNull String identifier, boolean isBaby, boolean isGlobal, Player[] players) {
        LevelSoundEventPacket pk = new LevelSoundEventPacket();
        pk.sound = type;
        pk.extraData = data;
        pk.entityIdentifier = identifier;
        pk.x = (float) pos.x;
        pk.y = (float) pos.y;
        pk.z = (float) pos.z;
        pk.isGlobal = isGlobal;
        pk.isBabyMob = isBaby;

        if (players == null) {
            // Keep the original chunk queue timing; the tick flush converts this
            // canonical packet to each viewer's protocol before broadcasting.
            this.addChunkPacket(pos.getFloorX() >> 4, pos.getFloorZ() >> 4, pk);
        } else {
            this.broadcastLevelSoundEvent(players, pk);
        }
    }

    private void broadcastLevelSoundEvent(Player[] players, LevelSoundEventPacket packet) {
        if (players == null || players.length == 0) {
            return;
        }
        LevelSoundEventPacket canonical = LevelSoundEventLegacy.normalize(packet);
        if (canonical == null) {
            return;
        }
        GameVersion firstVersion = players[0].getGameVersion();
        boolean uniform = true;
        for (int i = 1; i < players.length; i++) {
            if (players[i].getGameVersion() != firstVersion) {
                uniform = false;
                break;
            }
        }
        if (uniform) {
            broadcastLevelSoundEventTo(players, canonical, firstVersion);
            return;
        }
        Object2ObjectMap<GameVersion, ObjectList<Player>> targets = Server.groupPlayersByGameVersion(players);
        for (Map.Entry<GameVersion, ObjectList<Player>> entry : targets.entrySet()) {
            broadcastLevelSoundEventTo(entry.getValue().toArray(Player.EMPTY_ARRAY), canonical, entry.getKey());
        }
    }

    private static void broadcastLevelSoundEventTo(Player[] players, LevelSoundEventPacket canonical, GameVersion gameVersion) {
        LevelSoundEventPacket converted = LevelSoundEventLegacy.forProtocol(canonical, gameVersion);
        if (converted != null) {
            Server.broadcastPacket(players, converted);
        }
    }

    public void addLevelSoundEvent(Vector3 pos, int type, int pitch, int data, boolean isGlobal) {
        LevelSoundEventPacket pk = new LevelSoundEventPacket();
        pk.sound = type;
        pk.x = (float) pos.x;
        pk.y = (float) pos.y;
        pk.z = (float) pos.z;
        pk.isGlobal = isGlobal;
        if (type == LevelSoundEventPacket.SOUND_NOTE) {
            pk.extraData = LevelSoundEventLegacy.modernNoteExtraData(data, pitch);
            pk.entityIdentifier = ":";
        } else {
            pk.extraData = data;
            pk.entityIdentifier = LevelSoundEventLegacy.entityIdentifierFromV1Pitch(pitch);
        }

        // Same queued path as the modern overload; flush converts it per viewer.
        this.addChunkPacket(pos.getFloorX() >> 4, pos.getFloorZ() >> 4, pk);
    }

    public void addParticle(Particle particle) {
        this.addParticle(particle, (Player[]) null);
    }

    public void addParticle(Particle particle, Player player) {
        this.addParticle(particle, new Player[]{player});
    }

    public void addParticle(Particle particle, Player[] players) {
        addParticle(particle, players, 1);
    }

    public void addParticle(Particle particle, Player[] players, int count) {
        Object2ObjectMap<GameVersion, ObjectList<Player>> targets;
        if (players == null) {
            targets = Server.groupPlayersByGameVersion(this.getChunkPlayers(particle.getChunkX(), particle.getChunkZ()).values());
        } else {
            targets = Server.groupPlayersByGameVersion(players);
        }

        for (GameVersion protocolId : targets.keySet()) {
            ObjectList<Player> protocolPlayers = targets.get(protocolId);
            DataPacket[] packets = particle.mvEncode(protocolId);
            if (packets != null) {
                if (count == 1) {
                    Server.broadcastPackets(protocolPlayers.toArray(Player.EMPTY_ARRAY), packets);
                    continue;
                }

                List<DataPacket> packetList = Arrays.asList(packets);
                List<DataPacket> sendList = new ObjectArrayList<>();
                for (int i = 0; i < count; i++) {
                    sendList.addAll(packetList);
                }
                Server.broadcastPackets(protocolPlayers.toArray(Player.EMPTY_ARRAY), sendList.toArray(new DataPacket[0]));
            }
        }
    }

    public void addParticle(Particle particle, Collection<Player> players) {
        this.addParticle(particle, players.toArray(Player.EMPTY_ARRAY));
    }

    public void addParticleEffect(Vector3 pos, ParticleEffect particleEffect) {
        this.addParticleEffect(pos, particleEffect, -1, this.getDimension(), (Player[]) null);
    }

    public void addParticleEffect(Vector3 pos, ParticleEffect particleEffect, long uniqueEntityId) {
        this.addParticleEffect(pos, particleEffect, uniqueEntityId, this.getDimension(), (Player[]) null);
    }

    public void addParticleEffect(Vector3 pos, ParticleEffect particleEffect, long uniqueEntityId, int dimensionId) {
        this.addParticleEffect(pos, particleEffect, uniqueEntityId, dimensionId, (Player[]) null);
    }

    public void addParticleEffect(Vector3 pos, ParticleEffect particleEffect, long uniqueEntityId, int dimensionId, Collection<Player> players) {
        this.addParticleEffect(pos, particleEffect, uniqueEntityId, dimensionId, players.toArray(Player.EMPTY_ARRAY));
    }

    public void addParticleEffect(Vector3 pos, ParticleEffect particleEffect, long uniqueEntityId, int dimensionId, Player... players) {
        this.addParticleEffect(pos.asVector3f(), particleEffect.getIdentifier(), uniqueEntityId, dimensionId, players);
    }

    public void addParticleEffect(Vector3f pos, String identifier, long uniqueEntityId, int dimensionId, Player... players) {
        SpawnParticleEffectPacket pk = new SpawnParticleEffectPacket();
        pk.identifier = identifier;
        pk.uniqueEntityId = uniqueEntityId;
        pk.dimensionId = dimensionId;
        pk.position = pos;

        if (players == null || players.length == 0) {
            addChunkPacket(pos.getFloorX() >> 4, pos.getFloorZ() >> 4, pk);
        } else {
            Server.broadcastPacket(players, pk);
        }
    }

    public boolean getAutoSave() {
        return this.autoSave;
    }

    public void setAutoSave(boolean autoSave) {
        this.autoSave = autoSave;
    }

    public boolean isAutoCompaction() {
        return this.autoCompaction && this.autoSave;
    }

    public void setAutoCompaction(boolean autoCompaction) {
        this.autoCompaction = autoCompaction;
    }

    public boolean unload() {
        return this.unload(false);
    }

    public boolean unload(boolean force) {
        LevelUnloadEvent ev = new LevelUnloadEvent(this);

        if (this == this.server.getDefaultLevel() && !force) {
            ev.setCancelled();
        }

        this.server.getPluginManager().callEvent(ev);

        if (!force && ev.isCancelled()) {
            return false;
        }

        this.server.getLogger().info(this.server.getLanguage().translateString("nukkit.level.unloading",
                TextFormat.GREEN + this.getName() + TextFormat.WHITE));
        Level defaultLevel = this.server.getDefaultLevel();

        for (Player player : new ArrayList<>(this.getPlayers().values())) {
            if (this == defaultLevel || defaultLevel == null) {
                player.close(player.getLeaveMessage(), "Forced default level unload");
            } else {
                player.teleport(this.server.getDefaultLevel().getSafeSpawn());
            }
        }

        if (this == defaultLevel) {
            this.server.setDefaultLevel(null);
        }

        this.close();

        if (this.getProvider() != null) {
            if (this.closeDeferred) {
                this.server.getLogger().info("Level '" + this.getName()
                        + "' unload deferred (close was called under its provider read lock); completing on the next primary tick");
                return true;
            }
            if (this.closeCompletionPending) {
                this.server.getLogger().info("Level '" + this.getName()
                        + "' unload in progress: close aborted (stuck thread / lock timeout) and bounded retries are scheduled");
                return true;
            }
            // 重试耗尽仍未完成：如实返回失败（世界处于已广播卸载事件但仍注册的半卸载状态）
            this.server.getLogger().error("Level '" + this.getName()
                    + "' unload incomplete: close retries exhausted, the level remains registered.");
            return false;
        }

        return true;
    }

    public Map<Integer, Player> getChunkPlayers(int chunkX, int chunkZ) {
        long index = Level.chunkHash(chunkX, chunkZ);
        Map<Integer, Player> map = this.playerLoaders.get(index);
        if (map != null) {
            return new HashMap<>(map);
        } else {
            return new HashMap<>();
        }
    }

    public ChunkLoader[] getChunkLoaders(int chunkX, int chunkZ) {
        long index = Level.chunkHash(chunkX, chunkZ);
        Map<Integer, ChunkLoader> map = this.chunkLoaders.get(index);
        if (map != null) {
            return map.values().toArray(new ChunkLoader[0]);
        } else {
            return new ChunkLoader[0];
        }
    }

    public void addChunkPacket(int chunkX, int chunkZ, DataPacket packet) {
        long index = Level.chunkHash(chunkX, chunkZ);
        Deque<DataPacket> packets = chunkPackets.computeIfAbsent(index, i -> new ConcurrentLinkedDeque<>());
        packets.add(packet);
        try {
            for (BiConsumer<Long, DataPacket> consumer : this.callbackChunkPacketSendSnapshot) {
                consumer.accept(index, packet);
            }
        } catch (Exception e) {
            Server.getInstance().getLogger().error("Error while calling chunk packet send callback", e);
        }
    }

    public void registerChunkLoader(ChunkLoader loader, int chunkX, int chunkZ) {
        this.registerChunkLoader(loader, chunkX, chunkZ, true);
    }

    public void registerChunkLoader(ChunkLoader loader, int chunkX, int chunkZ, boolean autoLoad) {
        int loaderId = loader.getLoaderId();
        long chunkHash = Level.chunkHash(chunkX, chunkZ);

        // loadChunk 可能触发磁盘 IO，放在锁外
        synchronized (this.chunkLoaderRegistryLock) {
            Map<Integer, ChunkLoader> map = this.chunkLoaders.computeIfAbsent(chunkHash, k -> new ConcurrentHashMap<>());
            if (map.putIfAbsent(loaderId, loader) != null) {
                return;
            }
            if (loader instanceof Player) {
                this.playerLoaders.computeIfAbsent(chunkHash, k -> new ConcurrentHashMap<>()).put(loaderId, (Player) loader);
            }

            this.loaders.put(loaderId, loader);
            this.loaderCounter.merge(loaderId, 1, Integer::sum);

            this.cancelUnloadChunkRequest(chunkHash);
        }

        if (autoLoad) {
            this.loadChunk(chunkX, chunkZ);
        }
    }

    public void unregisterChunkLoader(ChunkLoader loader, int chunkX, int chunkZ) {
        int hash = loader.getLoaderId();
        long index = Level.chunkHash(chunkX, chunkZ);
        // 拆除须与注册互斥：unloadChunkRequest 留在锁内
        synchronized (this.chunkLoaderRegistryLock) {
            Map<Integer, ChunkLoader> chunkLoadersIndex = this.chunkLoaders.get(index);
            if (chunkLoadersIndex != null) {
                ChunkLoader oldLoader = chunkLoadersIndex.remove(hash);
                if (oldLoader != null) {
                    if (chunkLoadersIndex.isEmpty()) {
                        this.chunkLoaders.remove(index, chunkLoadersIndex);
                        this.playerLoaders.remove(index);
                        this.releaseLastChunkLoader(index, oldLoader);
                        this.unloadChunkRequest(chunkX, chunkZ, true);
                    } else {
                        Map<Integer, Player> playerLoadersIndex = this.playerLoaders.get(index);
                        if (playerLoadersIndex != null) {
                            playerLoadersIndex.remove(hash);
                        }
                    }

                    this.loaderCounter.compute(hash, (k, count) -> count == null || count <= 1 ? null : count - 1);
                    if (!this.loaderCounter.containsKey(hash)) {
                        this.loaders.remove(hash);
                    }
                }
            }
        }
    }

    public void checkTime() {
        if (!this.stopTime && this.gameRules.getBoolean(GameRule.DO_DAYLIGHT_CYCLE)) {
            this.time = (this.time + tickRate) % TIME_FULL;
        }
    }

    public void sendTime(Player... players) {
        List<Player> legacyPlayers = null;
        List<Player> initPlayers = null;
        List<Player> syncPlayers = null;
        for (Player player : players) {
            if (player.protocol < ProtocolInfo.v1_26_30) {
                if (legacyPlayers == null) {
                    legacyPlayers = new ArrayList<>();
                }
                legacyPlayers.add(player);
            } else if (player.worldClockSynced) {
                if (syncPlayers == null) {
                    syncPlayers = new ArrayList<>();
                }
                syncPlayers.add(player);
            } else {
                if (initPlayers == null) {
                    initPlayers = new ArrayList<>();
                }
                initPlayers.add(player);
            }
        }
        if (legacyPlayers != null) {
            SetTimePacket pk = new SetTimePacket();
            pk.time = this.time;
            Server.broadcastPacket(legacyPlayers.toArray(Player.EMPTY_ARRAY), pk);
        }
        if (initPlayers != null) {
            // InitializeRegistryData 本身携带 time/paused，首次同步即完成注册表初始化
            SyncWorldClocksPacket pk = new SyncWorldClocksPacket();
            pk.data = new InitializeRegistryData(List.of(new WorldClockData(
                    OVERWORLD_CLOCK_ID, "minecraft:overworld", this.time, this.isWorldClockPaused(), OVERWORLD_TIME_MARKERS)));
            for (Player player : initPlayers) {
                player.worldClockSynced = true;
            }
            Server.broadcastPacket(initPlayers.toArray(Player.EMPTY_ARRAY), pk);
        }
        if (syncPlayers != null) {
            SyncWorldClocksPacket pk = new SyncWorldClocksPacket();
            pk.data = new SyncStateData(List.of(new SyncWorldClockStateData(OVERWORLD_CLOCK_ID, this.time, this.isWorldClockPaused())));
            Server.broadcastPacket(syncPlayers.toArray(Player.EMPTY_ARRAY), pk);
        }
    }

    public void sendTime() {
        sendTime(this.players.values().toArray(Player.EMPTY_ARRAY));
    }

    /**
     * 世界时钟是否暂停，语义与 {@link #checkTime()} 的时间推进条件保持一致。
     * <p>
     * Whether the world clock is paused, matching the time-advance condition in {@link #checkTime()}.
     */
    public boolean isWorldClockPaused() {
        return this.stopTime || !this.gameRules.getBoolean(GameRule.DO_DAYLIGHT_CYCLE);
    }

    public GameRules getGameRules() {
        return gameRules;
    }

    @SuppressWarnings("unchecked")
    public void doTick(int currentTick) {
        updateBlockLight(lightQueue);
        this.checkTime();

        if (/*stopTime || !this.gameRules.getBoolean(GameRule.DO_DAYLIGHT_CYCLE) ||*/ currentTick % 6000 == 0) { // Keep the time in sync
            this.sendTime();
        }

        this.tickWeather();

        if (Server.getInstance().lightUpdates) {
            this.skyLightSubtracted = this.calculateSkylightSubtracted(1);
        }

        this.levelCurrentTick++;
        this.getFlightNavigation().reset();

        if (this.levelCurrentTick % 10 == 0) {
            this.unloadChunks();
        }

        long blockUpdateStart = System.nanoTime();
        this.scheduledBlockUpdatesLastTick = this.updateQueue.tick(this.levelCurrentTick);

        int performed = 0;
        QueuedUpdate queuedUpdate;
        while (performed < MAX_NORMAL_UPDATES_PER_TICK && (queuedUpdate = this.normalUpdateQueue.poll()) != null) {
            this.normalUpdateQueueSize.decrementAndGet();
            performed++;
            Block block = getBlock(queuedUpdate.block, queuedUpdate.block.layer);
            BlockUpdateEvent event = new BlockUpdateEvent(block);
            this.server.getPluginManager().callEvent(event);

            if (!event.isCancelled()) {
                BlockFace neighbor = queuedUpdate.neighbor;
                BaseFullChunk.runNaturalUpdate(() -> {
                    block.onUpdate(BLOCK_UPDATE_NORMAL);
                    if (neighbor != null) block.onNeighborChange(neighbor.getOpposite());
                });
            }
        }

        this.normalBlockUpdatesLastTick = performed;
        this.blockUpdateNanosLastTick = System.nanoTime() - blockUpdateStart;

        boolean fuseTripped = performed >= MAX_NORMAL_UPDATES_PER_TICK && !this.normalUpdateQueue.isEmpty();
        if (fuseTripped) {
            this.blockUpdateFuseTrips++;
        }
        if (fuseTripped || this.blockUpdateNanosLastTick > SLOW_BLOCK_UPDATE_NANOS) {
            this.reportBlockUpdateLoad(fuseTripped);
        }

        this.tickEntities(currentTick);
        if (this.enderDragonFight != null) {
            this.enderDragonFight.tick();
        }

        var updateBlockEntities = this.updateBlockEntities.iterator();
        while (updateBlockEntities.hasNext()) {
            BlockEntity be = updateBlockEntities.next();
            if (!be.isValid()) {
                be.scheduledForBlockEntityUpdate.set(false);
                updateBlockEntities.remove();
            } else if (!be.onUpdate()) {
                be.scheduledForBlockEntityUpdate.set(false);
                updateBlockEntities.remove();
            }
        }

        BaseFullChunk.runNaturalUpdate(this::tickChunks);
        this.resumeStructureLights();

        this.flushGeneratedEdits();
        this.flushBlockChanges();

        if (!this.asyncChunkRequestCallbackQueue.isEmpty()) {
            NetworkChunkSerializer.NetworkChunkSerializerCallbackData data;
            int count = (this.getPlayers().size() + 1) * this.server.chunksPerTick;
            for (int i = 0; i < count && (data = this.asyncChunkRequestCallbackQueue.poll()) != null; ++i) {
                // 被超时重试取代:并行 lane 下旧任务可能晚于新任务返回,丢掉免得旧快照落地客户端
                // Superseded by a timeout retry: with the parallel lane an older task can land last
                if (this.isSupersededChunkCallback(data)) {
                    continue;
                }
                this.chunkRequestCallback(data.getGameVersion(), data.getTimestamp(), data.getX(), data.getZ(), data.getSubChunkCount(), data.getPayload(),
                        data.getSubChunkBlobs(), data.getBiomes(), data.getBlockEntities(), data.getBorderBlocks(),
                        data.getSequence(), data.getRequestOwner());
            }
        }

        // 清 tasks 后下 tick 守卫(!contains)重新成立即自动重试
        // Clearing tasks lets the guard re-accept it next tick
        if (!this.asyncChunkRequestFailedQueue.isEmpty()) {
            this.drainFailedChunkRequests();
        }

        // 挂载异步加载完成的区块;不以配置为 gate,保证配置热切换后残留 pending 也能排空
        // Mount async-loaded chunks; not gated by config so leftover pending drains after a hot config toggle
        if (!this.completedChunkLoads.isEmpty()) {
            PendingChunkLoad pending;
            int count = (this.getPlayers().size() + 1) * this.server.chunksPerTick;
            for (int i = 0; i < count && (pending = this.completedChunkLoads.poll()) != null; ++i) {
                this.pendingChunkLoads.remove(pending.hash);
                this.mountChunk(pending);
            }
        }

        this.processChunkRequest();

        if (this.sleepTicks > 0 && --this.sleepTicks <= 0) {
            this.checkSleep();
        }

        for (Map.Entry<Long, Deque<DataPacket>> entry : this.chunkPackets.entrySet()) {
            Long index = entry.getKey();
            int chunkX = Level.getHashX(index);
            int chunkZ = Level.getHashZ(index);
            Map<Integer, Player> map = this.getChunkPlayers(chunkX, chunkZ);
            if (!map.isEmpty()) {
                Player[] chunkPlayers = map.values().toArray(Player.EMPTY_ARRAY);
                for (DataPacket pk : entry.getValue()) {
                    if (pk instanceof LevelSoundEventPacket soundEvent) {
                        this.broadcastLevelSoundEvent(chunkPlayers, soundEvent);
                    } else {
                        Server.broadcastPacket(chunkPlayers, pk);
                    }
                }
            }
        }
        this.chunkPackets.clear();

        if (gameRules.isStale()) {
            GameRulesChangedPacket packet = new GameRulesChangedPacket();
            packet.gameRulesMap = gameRules.getGameRules();
            Server.broadcastPacket(players.values().toArray(Player.EMPTY_ARRAY), packet);
            gameRules.refresh();
        }
    }

    // Retain at most 128 KiB per level; unusually large snapshots keep their old allocation cost.
    private static final int MAX_RETAINED_ENTITY_TICK_KEYS = 16_384;
    private long[] entityTickKeys;

    /** Materialize keys before callbacks, retaining fresh lookups and the old size-bound snapshot. */
    void tickEntities(int currentTick) {
        if (this.updateEntities.isEmpty()) return;
        long[] keys = this.entityTickKeys;
        PlayerRangeMap playerRanges = this.getPlayers() instanceof PlayerRangeMap map ? map : null;
        if (playerRanges != null) playerRanges.beginTick();
        // A callback may reenter: the nested update must never overwrite the outer snapshot.
        this.entityTickKeys = null;
        try {
            int count = this.updateEntities.size();
            if (keys == null || keys.length < count) keys = new long[count];
            var iterator = this.updateEntities.fastKeyIterator();
            int copied = 0;
            while (copied < count && iterator.hasNext()) keys[copied++] = iterator.nextLong();
            // keySetLong also zero-pads when concurrent removals shorten its traversal.
            Arrays.fill(keys, copied, count, 0L);
            for (int i = 0; i < count; i++) {
                long id = keys[i];
                Entity entity = this.updateEntities.get(id);
                if (entity == null) {
                    this.updateEntities.remove(id);
                    continue;
                }
                if (!this.updateEntity(entity, currentTick)) this.updateEntities.remove(id);
            }
        } finally {
            if (keys != null && keys.length <= MAX_RETAINED_ENTITY_TICK_KEYS) this.entityTickKeys = keys;
            if (playerRanges != null) playerRanges.endTick();
        }
    }

    /**
     * Runs one scheduled entity update. A mob asleep under entity activation is skipped but stays scheduled.
     *
     * @return {@code false} when the entity leaves the update list
     */
    boolean updateEntity(Entity entity, int currentTick) {
        if (entity.closed) {
            return false;
        }
        if (entity instanceof Player player && (player.isChangingLevel() || player.getLevel() != this)) {
            return true;
        }
        if (entity.isActivationThrottled(currentTick)) {
            return true;
        }
        return entity.onUpdate(currentTick);
    }

    void tickWeather() {
        if (this.getDimension() == DIMENSION_NETHER || this.getDimension() == DIMENSION_THE_END || !this.randomTickingEnabled()) {
            return;
        }
        if (this.gameRules.getBoolean(GameRule.DO_WEATHER_CYCLE)) {
            if (--this.rainTime <= 0 && !this.setRaining(!this.raining)) {
                setRainTime(Utils.random.nextInt(this.raining ? 12000 : 168000) + 12000);
            }
            if (--this.thunderTime <= 0 && !this.setThundering(!this.thundering)) {
                setThunderTime(this.thundering ? Utils.random.nextInt(12000) + 3600 : Utils.random.nextInt(168000) + 12000);
            }
        }
        if (this.isThundering()) {
            this.performThunderForLoadedChunks();
        }
    }

    void performThunderForLoadedChunks() {
        LevelProvider provider = this.requireProvider();
        int selected;
        long[] hashes;
        if (provider.getClass() == cn.nukkit.level.format.leveldb.LevelDBProvider.class
                || provider.getClass() == Anvil.class) {
            // Native providers can reject a miss without allocating a snapshot.
            int count = provider.getLoadedChunkCount();
            if (count <= 0) return;
            selected = nextThunderChunkIndex(0, count, THUNDER_CHUNK_PROBABILITY, Utils.random.nextDouble());
            if (selected >= count) return;
            hashes = provider.getLoadedChunkHashes();
        } else {
            hashes = provider.getLoadedChunkHashes();
            if (hashes.length == 0) return;
            selected = nextThunderChunkIndex(0, hashes.length, THUNDER_CHUNK_PROBABILITY, Utils.random.nextDouble());
        }
        while (selected < hashes.length) {
            long hash = hashes[selected];
            FullChunk chunk = provider.getLoadedChunk(hash);
            if (chunk != null) this.performThunder(hash, chunk, 0);
            int next = selected + 1;
            if (next >= hashes.length) return;
            selected = nextThunderChunkIndex(next, hashes.length, THUNDER_CHUNK_PROBABILITY, Utils.random.nextDouble());
        }
    }

    static int nextThunderChunkIndex(int start, int endExclusive, double probability, double sample) {
        if (!(probability > 0.0 && probability < 1.0) || !(sample >= 0.0 && sample < 1.0)
                || start < 0 || endExclusive < start) {
            throw new IllegalArgumentException("Invalid geometric thunder selection input");
        }
        if (start == endExclusive) return endExclusive;
        long failures = (long) Math.floor(Math.log1p(-sample) / Math.log1p(-probability));
        int remaining = endExclusive - start;
        if (failures >= remaining) return endExclusive;
        return start + (int) failures;
    }

    // Separate the roll from its effects so the rare path can be tested deterministically.
    void performThunder(long index, FullChunk chunk, int roll) {
        if (roll == 0) {
            if (!areNeighboringChunksLoaded(index) || !chunk.isGenerated()) return;
            int LCG = this.getUpdateLCG() >> 2;

            int chunkX = chunk.getX() << 4;
            int chunkZ = chunk.getZ() << 4;
            Vector3 vector = this.adjustPosToNearbyEntity(new Vector3(chunkX + (LCG & 0xf), 0, chunkZ + (LCG >> 8 & 0xf)));

            Biome biome = Biome.getBiome(this.getBiomeId(vector));
            if (!biome.canRain()) {
                return;
            }

            int bId = this.getBlockIdAt(vector.getFloorX(), vector.getFloorY(), vector.getFloorZ());
            if (bId != Block.TALL_GRASS && bId != Block.WATER)
                vector.y += 1;
            CompoundTag nbt = new CompoundTag()
                    .putList(new ListTag<DoubleTag>("Pos").add(new DoubleTag("", vector.x))
                            .add(new DoubleTag("", vector.y)).add(new DoubleTag("", vector.z)))
                    .putList(new ListTag<DoubleTag>("Motion").add(new DoubleTag("", 0))
                            .add(new DoubleTag("", 0)).add(new DoubleTag("", 0)))
                    .putList(new ListTag<FloatTag>("Rotation").add(new FloatTag("", 0))
                            .add(new FloatTag("", 0)));

            EntityLightning bolt = new EntityLightning(chunk, nbt);
            LightningStrikeEvent ev = new LightningStrikeEvent(this, bolt);
            server.getPluginManager().callEvent(ev);
            if (!ev.isCancelled()) {
                bolt.spawnToAll();
            } else {
                bolt.close();
            }
        }
    }

    public Vector3 adjustPosToNearbyEntity(Vector3 pos) {
        pos.y = this.getHighestBlockAt(pos.getFloorX(), pos.getFloorZ(), false);
        AxisAlignedBB boundingBox = new SimpleAxisAlignedBB(pos.x, pos.y, pos.z, pos.getX(), this.getMaxBlockY(), pos.getZ()).expand(3, 3, 3);
        List<Entity> list = new ArrayList<>();

        for (Entity entity : CollisionHelper.getCollidingEntities(this, boundingBox)) {
            if (entity.isAlive() && entity.canSeeSky()) {
                list.add(entity);
            }
        }

        if (!list.isEmpty()) {
            return list.get(Utils.random.nextInt(list.size())).getPosition();
        } else {
            if (pos.getY() == -1) {
                pos = pos.up(2);
            }

            return pos;
        }
    }

    public void checkSleep() {
        if (this.players.isEmpty()) {
            return;
        }

        int playerCount = 0;
        int sleepingPlayerCount = 0;
        for (Player p : this.getPlayers().values()) {
            playerCount++;
            if (p.isSleeping()) {
                sleepingPlayerCount++;
            }
        }

        if (playerCount > 0 && sleepingPlayerCount * 100 / playerCount >= this.gameRules.getInteger(GameRule.PLAYERS_SLEEPING_PERCENTAGE)) {
            int time = this.getTime() % Level.TIME_FULL;

            if ((time >= Level.TIME_NIGHT && time < Level.TIME_SUNRISE) || this.isThundering()) {
                this.setTime(this.getTime() + Level.TIME_FULL - time);
                this.setThundering(false);
                this.setRaining(false);

                for (Player p : this.getPlayers().values()) {
                    p.stopSleep();
                }
            }
        }
    }

    public void sendBlockExtraData(int x, int y, int z, int id, int data) {
        this.sendBlockExtraData(x, y, z, id, data, this.getChunkPlayers(x >> 4, z >> 4).values());
    }

    public void sendBlockExtraData(int x, int y, int z, int id, int data, Collection<Player> players) {
        this.sendBlockExtraData(x, y, z, id, data, players.toArray(Player.EMPTY_ARRAY));
    }

    public void sendBlockExtraData(int x, int y, int z, int id, int data, Player[] players) {
        LevelEventPacket pk = new LevelEventPacket();
        pk.evid = LevelEventPacket.EVENT_SET_DATA;
        pk.x = x + 0.5f;
        pk.y = y + 0.5f;
        pk.z = z + 0.5f;
        pk.data = (data << 8) | id;

        Server.broadcastPacket(players, pk);
    }

    public void sendBlocks(Player[] target, Vector3[] blocks) {
        this.sendBlocks(target, blocks, UpdateBlockPacket.FLAG_NONE, BlockLayer.NORMAL);
        this.sendBlocks(target, blocks, UpdateBlockPacket.FLAG_NONE, BlockLayer.WATERLOGGED);
    }

    public void sendBlocks(Player[] target, Vector3[] blocks, int flags) {
        this.sendBlocks(target, blocks, flags, BlockLayer.NORMAL);
        this.sendBlocks(target, blocks, flags, BlockLayer.WATERLOGGED);
    }

    public void sendBlocks(Player[] target, Vector3[] blocks, int flags, boolean optimizeRebuilds) {
        this.sendBlocks(target, blocks, flags, BlockLayer.NORMAL, optimizeRebuilds);
        this.sendBlocks(target, blocks, flags, BlockLayer.WATERLOGGED, optimizeRebuilds);
    }

    public void sendBlocks(Player[] target, Vector3[] blocks, int flags, int dataLayer) {
        this.sendBlocks(target, blocks, flags, dataLayer, false);
    }

    public void sendBlocks(Player[] target, Vector3[] blocks, int flags, int dataLayer, boolean optimizeRebuilds) {
        this.sendBlocks(target, blocks, flags, dataLayer, optimizeRebuilds, null);
    }

    public void sendBlocks(Player[] target, Vector3[] blocks, int flags, BlockLayer layer) {
        this.sendBlocks(target, blocks, flags, layer.ordinal());
    }

    public void sendBlocks(Player[] target, Vector3[] blocks, int flags, BlockLayer layer, boolean optimizeRebuilds) {
        this.sendBlocks(target, blocks, flags, layer.ordinal(), optimizeRebuilds);
    }

    private void sendBlocks(Player[] target, Vector3[] blocks, int flags, int dataLayer,
                            boolean optimizeRebuilds, FullChunk[] source) {
        LongSet chunks = null;
        if (optimizeRebuilds) {
            chunks = new LongOpenHashSet();
        }

        Long sourceIndex = source == null ? null : chunkHash(source[0].getX(), source[0].getZ());
        Object2ObjectMap<GameVersion, ObjectList<Player>> targets = Server.groupPlayersByGameVersion(target);
        for (Vector3 b : blocks) {
            if (b == null) {
                continue;
            }
            boolean first = !optimizeRebuilds;

            if (optimizeRebuilds) {
                long index = Level.chunkHash((int) b.x >> 4, (int) b.z >> 4);
                if (!chunks.contains(index)) {
                    chunks.add(index);
                    first = true;
                }
            }
            UpdateBlockPacket updateBlockPacket = new UpdateBlockPacket();
            updateBlockPacket.x = (int) b.x;
            updateBlockPacket.y = (int) b.y;
            updateBlockPacket.z = (int) b.z;
            updateBlockPacket.flags = first ? flags : UpdateBlockPacket.FLAG_NONE;
            updateBlockPacket.dataLayer = dataLayer;

            for (GameVersion gameVersion : targets.keySet()) {
                if (gameVersion.getProtocol() < ProtocolInfo.v1_4_0 && dataLayer > 0) {
                    continue; //1.4以前的版本不支持dataLayer
                }
                ObjectList<Player> players = targets.get(gameVersion);
                UpdateBlockPacket packet = (UpdateBlockPacket) updateBlockPacket.clone();
                FullChunk packetSource = source == null ? null : source[0];
                if (source != null) {
                    BaseFullChunk current = this.getLoadedChunkForTick(packetSource.getX(), packetSource.getZ());
                    // Keep the last mounted owner across both layers if a send hook unloads it.
                    if (current != null) source[0] = packetSource = current;
                }
                try {
                    if (gameVersion.getProtocol() > 201) {
                        if (b instanceof Block) {
                            packet.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(gameVersion, ((Block) b).getId(), ((Block) b).getDamage());
                        } else {
                            packet.blockRuntimeId = packetSource == null
                                    ? this.getBlockRuntimeId(gameVersion, (int) b.x, (int) b.y, (int) b.z, dataLayer)
                                    : packetSource.getBlockRuntimeId(gameVersion, (int) b.x & 0xf, (int) b.y, (int) b.z & 0xf, dataLayer);
                        }
                    } else {
                        Block bl = b instanceof Block ? (Block) b
                                : packetSource == null ? getBlock((int) b.x, (int) b.y, (int) b.z)
                                : getBlock(packetSource, (int) b.x, (int) b.y, (int) b.z, false);
                        packet.blockId = bl.getId();
                        packet.blockData = bl.getDamage();
                    }
                } catch (NoSuchElementException e) {
                    throw new IllegalStateException("Unable to create BlockUpdatePacket at (" + b.x + ", " + b.y + ", " + b.z + ") in " + getName() + " for players with protocol " + gameVersion);
                }

                this.sendBlockUpdate(players, packet, sourceIndex);
            }
        }
    }

    private void sendBlockUpdate(ObjectList<Player> players, UpdateBlockPacket packet, Long sourceIndex) {
        for (Player player : players) {
            // 前一个发送事件可能改变订阅。仅自动广播受此限制，插件仍可显式发送指定方块。
            // Earlier listeners can remove viewers. Explicit plugin sends may target any column.
            if (sourceIndex != null && (player.level != this || !player.usedChunks.containsKey(sourceIndex))) continue;
            player.dataPacket(packet);
        }
    }

    public void sendBlocks(Player target, Vector3[] blocks, int flags) {
        for (Vector3 b : blocks) {
            if (b == null) {
                continue;
            }

            UpdateBlockPacket updateBlockPacket = new UpdateBlockPacket();
            updateBlockPacket.x = (int) b.x;
            updateBlockPacket.y = (int) b.y;
            updateBlockPacket.z = (int) b.z;
            updateBlockPacket.flags = flags;

            try {
                if (target.protocol > 201) {
                    if (b instanceof Block) {
                        updateBlockPacket.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(target.getGameVersion(), ((Block) b).getId(), ((Block) b).getDamage());
                    } else {
                        updateBlockPacket.blockRuntimeId = this.getBlockRuntimeId(target.getGameVersion(), (int) b.x, (int) b.y, (int) b.z, 0);
                    }
                } else {
                    Block bl = b instanceof Block ? (Block) b : getBlock((int) b.x, (int) b.y, (int) b.z);
                    updateBlockPacket.blockId = bl.getId();
                    updateBlockPacket.blockData = bl.getDamage();
                }
            } catch (NoSuchElementException e) {
                throw new IllegalStateException("Unable to create BlockUpdatePacket at (" + b.x + ", " + b.y + ", " + b.z + ") in " + getName() + " for player " + target.getName() + " with protocol " + target.protocol);
            }

            target.dataPacket(updateBlockPacket);
        }
    }

    public static boolean isRandomTickBlock(int blockId) {
        return blockId >= 0 && blockId < randomTickBlocks.length && randomTickBlocks[blockId];
    }

    private void collectLoaderChunks() {
        int chunksPerLoader = Math.min(200, Math.max(1, (int) ((double) (this.chunksPerTicks - this.loaders.size()) / this.loaders.size() + 0.5)));
        int randRange = 3 + chunksPerLoader / 30;
        randRange = Math.min(randRange, this.chunkTickRadius);

        for (ChunkLoader loader : this.loaders.values()) {
            int chunkX = (int) loader.getX() >> 4;
            int chunkZ = (int) loader.getZ() >> 4;

            long index = Level.chunkHash(chunkX, chunkZ);
            int existingLoaders = Math.max(0, this.chunkTickList.getOrDefault(index, 0));
            this.chunkTickList.put(index, existingLoaders + 1);
            for (int chunk = 0; chunk < chunksPerLoader; ++chunk) {
                int dx = Utils.random.nextInt(randRange << 1) - randRange;
                int dz = Utils.random.nextInt(randRange << 1) - randRange;
                long hash = Level.chunkHash(dx + chunkX, dz + chunkZ);
                if (!this.chunkTickList.containsKey(hash) && requireProvider().isChunkLoaded(hash)) {
                    this.chunkTickList.put(hash, -1);
                }
            }
        }
    }

    private void tickChunks() {
        LongSet areas = this.tickingAreaChunks;
        if (this.chunksPerTicks <= 0 || this.loaders.isEmpty()) {
            this.chunkTickList.clear();
            if (areas == null) return;
        } else {
            this.collectLoaderChunks();
        }
        // 0 标记本刻的常加载区块，覆盖玩家候选可避免重复更新，下一刻重新收集。
        // Zero marks an area chunk for this tick, replacing any player candidate to tick it only once.
        if (areas != null) {
            for (long hash : areas) {
                this.chunkTickList.put(hash, 0);
            }
        }

        int randomTickSpeed = this.randomTickingEnabled() ? gameRules.getInteger(GameRule.RANDOM_TICK_SPEED) : 0;
        ObjectIterator<Long2IntMap.Entry> iter = Long2IntMaps.fastIterator(chunkTickList);
        while (iter.hasNext()) {
            Long2IntMap.Entry entry = iter.next();
            long index = entry.getLongKey();
            int loaders = entry.getIntValue();
            int chunkX = getHashX(index);
            int chunkZ = getHashZ(index);

            // 禁用区块刻时仍推进生成。已填充的区块也可能正被邻区的生成任务改写。
            // Advance population even with ticking disabled. A neighbour can still be writing a populated chunk.
            boolean ready = loaders == 0
                    ? this.populateChunk(chunkX, chunkZ) && !this.chunkPopulationLock.containsKey(index)
                    : areNeighboringChunksLoaded(index);
            BaseFullChunk chunk = ready && this.chunksPerTicks > 0 ? this.getLoadedChunkForTick(chunkX, chunkZ) : null;
            if (loaders <= 0 || chunk == null) {
                iter.remove();
            }
            if (chunk == null) continue;

            BaseFullChunk.scheduleEntityUpdates(chunk);
            if (randomTickSpeed <= 0) continue;
            if (this.useSections) {
                for (ChunkSection section : ((Chunk) chunk).getSections()) {
                    tickSection(index, section, randomTickSpeed);
                }
            } else {
                tickLegacyChunk(chunk, randomTickSpeed);
            }
        }

        if (this.clearChunksOnTick) {
            this.chunkTickList.clear();
        }
    }

    private void tickSection(long index, ChunkSection section, int randomTickSpeed) {
        if (section instanceof EmptyChunkSection || !section.mayHaveRandomTickBlocks()) return;
        int chunkX = getHashX(index);
        int chunkZ = getHashZ(index);
        int Y = section.getY();
        int i = 0;
        // Unknown providers and subclass overrides retain their virtual reads.
        if (randomTickSpeed > 1 && section.getClass() == LevelDBChunkSection.class) {
            while (randomTickSpeed - i > 1) {
                long sample = ((LevelDBChunkSection) section).sampleRandomTickBlocks(
                        randomTickSpeed - i, ThreadLocalRandom.current());
                i += (int) (sample >>> 44);
                int fullBlock = (int) sample;
                if (fullBlock != BlockID.AIR) {
                    int x = (int) (sample >>> 32) & 0xF;
                    int z = (int) (sample >>> 36) & 0xF;
                    int y = (int) (sample >>> 40) & 0xF;
                    Block block = Block.get(fullBlock, this, chunkX * 16 + x,
                            (Y << 4) + y, chunkZ * 16 + z);
                    block.onUpdate(BLOCK_UPDATE_RANDOM);
                }
            }
        }
        for (; i < randomTickSpeed; ++i) {
            int n = ThreadLocalRandom.current().nextInt();
            int x = n & 0xF;
            int z = n >> 8 & 0xF;
            int y = n >> 16 & 0xF;

            int fullBlock = section.getFullBlock(x, y, z);
            int blockId = fullBlock >> Block.DATA_BITS;
            if (isRandomTickBlock(blockId)) {
                Block block = Block.get(fullBlock, this, chunkX * 16 + x, (Y << 4) + y, chunkZ * 16 + z);
                block.onUpdate(BLOCK_UPDATE_RANDOM);
            }
        }
    }

    private void tickLegacyChunk(BaseFullChunk chunk, int randomTickSpeed) {
        boolean blockTest = true;
        for (int Y = 0; Y < 8 && (Y < 3 || blockTest); ++Y) {
            blockTest = false;
            for (int i = 0; i < randomTickSpeed; ++i) {
                int n = ThreadLocalRandom.current().nextInt();
                int x = n & 0xF;
                int z = n >> 8 & 0xF;
                int y = n >> 16 & 0xF;

                int[] state = chunk.getBlockState(x, y + (Y << 4), z);
                int blockId = state[0];
                blockTest |= blockId != 0 && state[1] != 0;
                if (blockId <= Block.MAX_BLOCK_ID && Level.randomTickBlocks[blockId]) {
                    Block block = Block.get(blockId, state[1], this, x, y + (Y << 4), z);
                    block.onUpdate(BLOCK_UPDATE_RANDOM);
                }
            }
        }
    }

    public boolean save() {
        return this.save(false);
    }

    public boolean save(boolean force) {
        if ((!this.autoSave || server.holdWorldSave) && !force) {
            return false;
        }

        // 大世界全量落盘可远超 Watchdog 阈值：标记进行中，看门狗对存档中的世界线程不误报卡死
        // A full save of a big world can far exceed the Watchdog threshold: mark it so
        // the watchdog does not misreport a saving level thread as hung
        this.saveInProgress = true;
        try {
            this.server.getPluginManager().callEvent(new LevelSaveEvent(this));

            LevelProvider levelProvider = requireProvider();
            levelProvider.setTime(this.time);
            levelProvider.setRaining(this.raining);
            levelProvider.setRainTime(this.rainTime);
            levelProvider.setThundering(this.thundering);
            levelProvider.setThunderTime(this.thunderTime);
            levelProvider.setCurrentTick(this.levelCurrentTick);
            levelProvider.setGameRules(this.gameRules);
            boolean fightSaved = true;
            if (this.enderDragonFight != null) {
                try {
                    this.enderDragonFight.saveForLevel();
                } catch (RuntimeException e) {
                    fightSaved = false;
                    this.server.getLogger().error("Error saving Ender Dragon fight for level: " + this.getFolderName(), e);
                }
            }
            this.saveChunks();
            levelProvider.saveLevelData();

            return fightSaved;
        } finally {
            this.saveInProgress = false;
        }
    }

    /**
     * 该世界是否正在世界线程上执行全量存档（供 Watchdog 区分合法长存档与卡死）。
     * <p>
     * Whether a full save is currently running on this level's thread (lets the
     * Watchdog tell a legitimately long save apart from a hang).
     */
    public boolean isSaveInProgress() {
        return this.saveInProgress;
    }

    public void saveChunks() {
        this.requireProvider().saveChunks();
    }

    public void updateAroundRedstone(@NotNull Vector3 pos) {
        this.updateAroundRedstone(pos, null);
    }

    public void updateAroundRedstone(@NotNull Vector3 pos, @Nullable BlockFace ignoredFace) {
        for (BlockFace side : REDSTONE_UPDATE_FACES) {
            if (ignoredFace != null && side == ignoredFace) {
                continue;
            }

            this.getBlock(pos.getSideVec(side)).onUpdate(BLOCK_UPDATE_REDSTONE);
        }
    }

    public void updateComparatorOutputLevel(Vector3 v) {
        this.updateComparatorOutputLevelSelective(v, true);
    }

    public void updateComparatorOutputLevelSelective(Vector3 v, boolean observer) {
        for (BlockFace face : Plane.HORIZONTAL) {
            Vector3 pos = v.getSideVec(face);

            if (this.isChunkLoaded((int) pos.x >> 4, (int) pos.z >> 4)) {
                Block block1 = this.getBlock(pos);

                if (block1.getId() == BlockID.OBSERVER) {
                    if (observer) {
                        block1.onNeighborChange(face.getOpposite());
                    }
                } else if (BlockRedstoneDiode.isDiode(block1)) {
                    block1.onUpdate(BLOCK_UPDATE_REDSTONE);
                } else if (block1.isNormalBlock()) {
                    pos = pos.getSideVec(face);
                    // Same rule as the first ring above: a block behind the solid one may sit in the
                    // next chunk, and a comparator there is not in memory - do not load it from disk.
                    if (!this.isChunkLoaded((int) pos.x >> 4, (int) pos.z >> 4)) {
                        continue;
                    }
                    block1 = this.getBlock(pos);

                    if (BlockRedstoneDiode.isDiode(block1)) {
                        block1.onUpdate(BLOCK_UPDATE_REDSTONE);
                    }
                }
            }
        }

        if (!observer) {
            return;
        }

        for (BlockFace face : Plane.VERTICAL) {
            Block block1 = this.getBlock(v.getSideVec(face));

            if (block1.getId() == BlockID.OBSERVER) {
                block1.onNeighborChange(face.getOpposite());
            }
        }
    }

    public void updateAroundObserver(Vector3 pos) {
        for (BlockFace face : BlockFace.values()) {
            Block neighborBlock = getBlock(pos.getSide(face));
            if (neighborBlock.getId() == BlockID.OBSERVER) {
                neighborBlock.onNeighborChange(face.getOpposite());
            }
        }
    }

    public void updateAround(Vector3 pos) {
        updateAround(pos, BlockLayer.NORMAL);
        updateAround(pos, BlockLayer.WATERLOGGED);
    }

    public void updateAround(Vector3 pos, BlockLayer layer) {
        this.updateAround(pos, layer.ordinal());
    }

    public void updateAround(Vector3 pos, int layer) {
        Block block = getBlock(pos);
        for (BlockFace face : BlockFace.values()) {
            Block side = block.getSideAtLayer(layer, face);
            // Layer 1 only holds waterlogging and is air almost everywhere. Updating that air
            // fires a BlockUpdateEvent and a no-op onUpdate, so skip it. If water reaches the
            // cell before the queue is drained, the setBlock that puts it there updates it.
            if (layer == BlockLayer.WATERLOGGED.ordinal() && side.getId() == Block.AIR) {
                continue;
            }
            this.queueNormalUpdate(new QueuedUpdate(side, face));
        }
    }

    private void queueNormalUpdate(QueuedUpdate update) {
        this.normalUpdateQueue.add(update);
        this.normalUpdateQueueSize.incrementAndGet();
    }

    @Deprecated
    public void updateAround(int x, int y, int z, int layer) {
        updateAround(new Vector3(x, y, z), layer);
        /*BlockUpdateEvent ev;
        this.server.getPluginManager().callEvent(
                ev = new BlockUpdateEvent(this.getBlock(x, y - 1, z, layer)));
        if (!ev.isCancelled()) {
            normalUpdateQueue.add(ev.getBlock());
        }

        this.server.getPluginManager().callEvent(
                ev = new BlockUpdateEvent(this.getBlock(x, y + 1, z, layer)));
        if (!ev.isCancelled()) {
            normalUpdateQueue.add(ev.getBlock());
        }

        this.server.getPluginManager().callEvent(
                ev = new BlockUpdateEvent(this.getBlock(x - 1, y, z, layer)));
        if (!ev.isCancelled()) {
            normalUpdateQueue.add(ev.getBlock());
        }

        this.server.getPluginManager().callEvent(
                ev = new BlockUpdateEvent(this.getBlock(x + 1, y, z, layer)));
        if (!ev.isCancelled()) {
            normalUpdateQueue.add(ev.getBlock());
        }

        this.server.getPluginManager().callEvent(
                ev = new BlockUpdateEvent(this.getBlock(x, y, z - 1, layer)));
        if (!ev.isCancelled()) {
            normalUpdateQueue.add(ev.getBlock());
        }

        this.server.getPluginManager().callEvent(
                ev = new BlockUpdateEvent(this.getBlock(x, y, z + 1, layer)));
        if (!ev.isCancelled()) {
            normalUpdateQueue.add(ev.getBlock());
        }*/
    }

    public void updateAround(int x, int y, int z, BlockLayer layer) {
        updateAround(new Vector3(x, y, z), layer.ordinal());
    }

    public void scheduleUpdate(Block pos, int delay) {
        this.scheduleUpdate(pos, pos, delay, 0, true);
    }

    public void scheduleUpdate(Block block, Vector3 pos, int delay) {
        this.scheduleUpdate(block, pos, delay, 0, true);
    }

    public void scheduleUpdate(Block block, Vector3 pos, int delay, int priority) {
        this.scheduleUpdate(block, pos, delay, priority, true);
    }

    public void scheduleUpdate(Block block, Vector3 pos, int delay, int priority, boolean checkArea) {
        if (block.getId() == 0 || (checkArea && !this.isChunkLoaded(block.getFloorX() >> 4, block.getFloorZ() >> 4))) {
            return;
        }

        BlockUpdateEntry entry = new BlockUpdateEntry(pos.floor(), block, ((long) delay) + levelCurrentTick, priority);

        if (!this.updateQueue.contains(entry)) {
            this.updateQueue.add(entry);
        }
    }

    public boolean cancelSheduledUpdate(Vector3 pos, Block block) {
        return this.updateQueue.remove(new BlockUpdateEntry(pos, block));
    }

    public boolean isUpdateScheduled(Vector3 pos, Block block) {
        return this.updateQueue.contains(new BlockUpdateEntry(pos, block));
    }

    public boolean isBlockTickPending(Vector3 pos, Block block) {
        return this.updateQueue.isBlockTickPending(pos, block);
    }

    public Set<BlockUpdateEntry> getPendingBlockUpdates(FullChunk chunk) {
        int minX = (chunk.getX() << 4) - 2;
        int maxX = minX + 18;
        int minZ = (chunk.getZ() << 4) - 2;
        int maxZ = minZ + 18;

        return this.getPendingBlockUpdates(new SimpleAxisAlignedBB(minX, 0, minZ, maxX, this.getMaxBlockY(), maxZ));
    }

    public Set<BlockUpdateEntry> getPendingBlockUpdates(AxisAlignedBB boundingBox) {
        return updateQueue.getPendingBlockUpdates(boundingBox);
    }

    /**
     * Normal block updates waiting for the next tick. A backlog that keeps growing means this
     * level produces block update work faster than the tick can perform it.
     */
    public int getNormalBlockUpdateBacklog() {
        return this.normalUpdateQueueSize.get();
    }

    /** Scheduled block updates waiting for their tick. */
    public int getScheduledBlockUpdateBacklog() {
        return this.updateQueue.getPendingCount();
    }

    /** Normal block updates performed by the last tick of this level. */
    public int getNormalBlockUpdatesLastTick() {
        return this.normalBlockUpdatesLastTick;
    }

    /** Scheduled block updates performed by the last tick of this level. */
    public int getScheduledBlockUpdatesLastTick() {
        return this.scheduledBlockUpdatesLastTick;
    }

    /** How long the last tick spent on both block update queues, in nanoseconds. */
    public long getBlockUpdateNanosLastTick() {
        return this.blockUpdateNanosLastTick;
    }

    /**
     * How many times the per-tick ceiling deferred normal block updates to the next tick. Anything
     * above zero is a cascade worth looking at: ordinary play never reaches the ceiling.
     */
    public long getBlockUpdateFuseTrips() {
        return this.blockUpdateFuseTrips;
    }

    /** The per-tick ceiling on normal block updates currently in force. */
    public static int getMaxNormalBlockUpdatesPerTick() {
        return MAX_NORMAL_UPDATES_PER_TICK;
    }

    private void reportBlockUpdateLoad(boolean fuseTripped) {
        long now = System.currentTimeMillis();
        if (now - this.lastBlockUpdateReport < BLOCK_UPDATE_REPORT_INTERVAL_MS) {
            return;
        }
        this.lastBlockUpdateReport = now;

        String load = "Block updates in level " + this.getFolderName()
                + ": normal " + this.normalBlockUpdatesLastTick + " done, " + this.normalUpdateQueueSize.get() + " queued"
                + "; scheduled " + this.scheduledBlockUpdatesLastTick + " done, " + this.updateQueue.getPendingCount() + " queued"
                + "; took " + (this.blockUpdateNanosLastTick / 1_000_000L) + "ms";

        if (fuseTripped) {
            this.server.getLogger().warning(load + "; hit the per-tick ceiling of " + MAX_NORMAL_UPDATES_PER_TICK
                    + ", the rest waits for the next tick (ceiling hit " + this.blockUpdateFuseTrips + " time(s) so far)");
        } else {
            this.server.getLogger().info(load);
        }
    }

    /**
     * @deprecated Use {@link CollisionHelper#getCollisionBlocks(Level, AxisAlignedBB)}
     * @see CollisionHelper#getCollisionBlocks(Level, AxisAlignedBB)
     */
    @Deprecated
    public @NotNull Block[] getCollisionBlocks(AxisAlignedBB bb) {
        return this.getCollisionBlocks(bb, false);
    }

    /**
     * @deprecated Use {@link CollisionHelper#getCollisionBlocks(Level, AxisAlignedBB)}
     * @see CollisionHelper#getCollisionBlocks(Level, AxisAlignedBB)
     */
    @Deprecated
    public @NotNull Block[] getCollisionBlocks(AxisAlignedBB boundingBox, boolean targetFirst) {
        return CollisionHelper.getCollisionBlocks(
                this,
                boundingBox,
                null,
                targetFirst,
                false
        ).toArray(Block.EMPTY_ARRAY);
    }

    /**
     * @deprecated Use {@link CollisionHelper#getCollisionBlocks(Level, AxisAlignedBB)}
     * @see CollisionHelper#getCollisionBlocks(Level, AxisAlignedBB)
     */
    @Deprecated
    public @NotNull Block[] getCollisionBlocks(AxisAlignedBB boundingBox, boolean targetFirst, boolean ignoreCollidesCheck) {
        return CollisionHelper.getCollisionBlocks(
                this,
                boundingBox,
                null,
                targetFirst,
                ignoreCollidesCheck,
                block -> block.getId() != BlockID.AIR
        ).toArray(Block.EMPTY_ARRAY);
    }

    /**
     * @deprecated Use {@link CollisionHelper#getCollisionBlocks(Level, AxisAlignedBB)}
     * @see CollisionHelper#getCollisionBlocks(Level, AxisAlignedBB)
     */
    @Deprecated
    public @NotNull Block[] getCollisionBlocks(AxisAlignedBB boundingBox, boolean targetFirst, boolean ignoreCollidesCheck, Predicate<Block> condition) {
        return CollisionHelper.getCollisionBlocks(
                this,
                boundingBox,
                null,
                targetFirst,
                ignoreCollidesCheck,
                condition
        ).toArray(Block.EMPTY_ARRAY);
    }

    /**
     * @deprecated Use {@link CollisionHelper#hasCollisionBlocks(Level, Entity, AxisAlignedBB, boolean)}
     * @see CollisionHelper#hasCollisionBlocks(Level, Entity, AxisAlignedBB, boolean)
     */
    @Deprecated
    public boolean hasCollisionBlocks(AxisAlignedBB boundingBox) {
        return CollisionHelper.hasCollisionBlocks(
                this,
                null,
                boundingBox
        );
    }

    /**
     * @deprecated Use {@link CollisionHelper#hasCollisionBlocks(Level, Entity, AxisAlignedBB, boolean)}
     * @see CollisionHelper#hasCollisionBlocks(Level, Entity, AxisAlignedBB, boolean)
     */
    @Deprecated
    public boolean hasCollisionBlocks(Entity entity, AxisAlignedBB boundingBox) {
        return CollisionHelper.hasCollisionBlocks(
                this,
                entity,
                boundingBox,
                false
        );
    }

    /**
     * @deprecated Use {@link CollisionHelper#hasCollisionBlocks(Level, Entity, AxisAlignedBB, boolean)}
     * @see CollisionHelper#hasCollisionBlocks(Level, Entity, AxisAlignedBB, boolean)
     */
    @Deprecated
    public boolean hasCollisionBlocks(Entity entity, AxisAlignedBB boundingBox, boolean checkCanPassThrough) {
        return CollisionHelper.hasCollisionBlocks(
                this,
                entity,
                boundingBox,
                checkCanPassThrough
        );
    }

    /**
     * @deprecated Use {@link CollisionHelper#getCollisionCubes(Level, Entity, AxisAlignedBB)}
     * @see CollisionHelper#getCollisionCubes(Level, Entity, AxisAlignedBB)
     */
    @Deprecated
    public AxisAlignedBB[] getCollisionCubes(Entity entity, AxisAlignedBB boundingBox) {
        return CollisionHelper.getCollisionCubes(
                this,
                entity,
                boundingBox
        ).toArray(AxisAlignedBB.EMPTY_ARRAY);
    }

    /**
     * @deprecated Use {@link CollisionHelper#getCollisionCubes(Level, Entity, AxisAlignedBB, boolean)}
     * @see CollisionHelper#getCollisionCubes(Level, Entity, AxisAlignedBB, boolean)
     */
    @Deprecated
    public AxisAlignedBB[] getCollisionCubes(Entity entity, AxisAlignedBB boundingBox, boolean entities) {
        return CollisionHelper.getCollisionCubes(
                this,
                entity,
                boundingBox,
                entities
        ).toArray(AxisAlignedBB.EMPTY_ARRAY);
    }

    /**
     * @deprecated Use {@link CollisionHelper#getCollisionCubes(Level, Entity, AxisAlignedBB, boolean, boolean)}
     * @see CollisionHelper#getCollisionCubes(Level, Entity, AxisAlignedBB, boolean, boolean)
     */
    @Deprecated
    public AxisAlignedBB[] getCollisionCubes(Entity entity, AxisAlignedBB boundingBox, boolean entities, boolean solidEntities) {
        return CollisionHelper.getCollisionCubes(
                this,
                entity,
                boundingBox,
                entities,
                solidEntities
        ).toArray(AxisAlignedBB.EMPTY_ARRAY);
    }

    public boolean isFullBlock(Vector3 pos) {
        AxisAlignedBB bb;
        if (pos instanceof Block) {
            if (((Block) pos).isSolid()) {
                return true;
            }
            bb = ((Block) pos).getBoundingBox();
        } else {
            bb = this.getBlock(pos).getBoundingBox();
        }

        return bb != null && bb.getAverageEdgeLength() >= 1;
    }

    public boolean hasCollision(Entity entity, AxisAlignedBB boundingBox, boolean entities) {
        if (CollisionHelper.hasCollisionBlocks(
                this,
                entity,
                boundingBox,
                true
        )) {
            return true;
        }

        if (entities) {
            return !CollisionHelper.getCollidingEntities(
                    this,
                    boundingBox.grow(0.25f, 0.25f, 0.25f),
                    entity
            ).isEmpty();
        }
        return false;
    }

    public int getFullLight(Vector3 pos) {
        int y = (int) pos.y;
        if (!this.isYInRange(y)) {
            return 0;
        }
        FullChunk chunk = this.getChunk((int) pos.x >> 4, (int) pos.z >> 4, false);
        int level = 0;
        if (chunk != null) {
            level = chunk.getBlockSkyLight((int) pos.x & 0x0f, y, (int) pos.z & 0x0f);
            level -= this.skyLightSubtracted;

            if (level < 15) {
                level = Math.max(chunk.getBlockLight((int) pos.x & 0x0f, y, (int) pos.z & 0x0f), level);
            }
        }

        return level;
    }

    public int calculateSkylightSubtracted(float tickDiff) {
        float light = 1 - (MathHelper.cos(this.calculateCelestialAngle(getTime(), tickDiff) * (6.2831855f)) * 2 + 0.5f);
        light = light < 0 ? 0 : light > 1 ? 1 : light;
        light = 1 - light;
        light = (float) ((double) light * (1.0 - (raining ? 1 : 0) * 0.3125));
        light = (float) ((double) light * (1.0 - (isThundering() ? 1 : 0) * 0.3125));
        light = 1 - light;
        return (int) (light * 11f);
    }

    public float calculateCelestialAngle(int time, float tickDiff) {
        float angle = ((float) time + tickDiff) / 24000f - 0.25f;

        if (angle < 0) {
            ++angle;
        }

        if (angle > 1) {
            --angle;
        }

        float i = 1 - (float) ((Math.cos((double) angle * Math.PI) + 1) / 2d);
        angle = angle + (i - angle) / 3;
        return angle;
    }

    public int getMoonPhase(long worldTime) {
        return (int) (worldTime / 24000 % 8 + 8) % 8;
    }

    public int getFullBlock(int x, int y, int z) {
        return this.getFullBlock(x, y, z, 0);
    }

    public int getFullBlock(int x, int y, int z, int layer) {
        return this.getFullBlock(null, x, y, z, layer);
    }

    public int getFullBlock(int x, int y, int z, BlockLayer layer) {
        return this.getFullBlock(x, y, z, layer.ordinal());
    }

    public int getFullBlock(FullChunk fullChunk, int x, int y, int z, BlockLayer layer) {
        return this.getFullBlock(fullChunk, x, y, z, layer.ordinal());
    }

    public int getFullBlock(FullChunk fullChunk, int x, int y, int z, int layer) {
        if (!isYInRange(y)) {
            return 0;
        }
        FullChunk chunk = fullChunk;
        int cx = x >> 4;
        int cz = z >> 4;
        if (chunk == null || chunk.getX() != cx || chunk.getZ() != cz) {
            chunk = getChunk(cx, cz, false);
        }
        return chunk.getFullBlock(x & 0x0f, y, z & 0x0f, layer);
    }

    public int getBlockRuntimeId(int x, int y, int z, int layer) {
        return this.getBlockRuntimeId(GameVersion.getLastVersion(), x, y, z, layer);
    }

    public int getBlockRuntimeId(int x, int y, int z, BlockLayer layer) {
        return this.getBlockRuntimeId(x, y, z, layer.ordinal());
    }

    @Deprecated
    public int getBlockRuntimeId(int protocolId, int x, int y, int z, int layer) {
        return this.getBlockRuntimeId(GameVersion.byProtocol(protocolId, Server.getInstance().onlyNetEaseMode), x, y, z, layer);
    }

    @Deprecated
    public int getBlockRuntimeId(int protocolId, int x, int y, int z, BlockLayer layer) {
        return this.getBlockRuntimeId(protocolId, x, y, z, layer.ordinal());
    }

    public int getBlockRuntimeId(GameVersion protocolId, int x, int y, int z, int layer) {
        return this.getChunk(x >> 4, z >> 4, false).getBlockRuntimeId(protocolId, x & 0x0f, y, z & 0x0f, layer);
    }

    public int getBlockRuntimeId(GameVersion protocolId, int x, int y, int z, BlockLayer layer) {
        return this.getBlockRuntimeId(protocolId, x, y, z, layer.ordinal());
    }

    public Set<Block> getBlockAround(@NotNull Vector3 pos) {
        return this.getBlockAround(pos, 0);
    }

    public Set<Block> getBlockAround(@NotNull Vector3 pos, int layer) {
        Set<Block> around = new HashSet<>();
        Block block = getBlock(pos);
        for (BlockFace face : BlockFace.values()) {
            Block side = block.getSideAtLayer(layer, face);
            around.add(side);
        }
        return around;
    }

    public Set<Block> getBlockAround(@NotNull Vector3 pos, BlockLayer layer) {
        return this.getBlockAround(pos, layer.ordinal());
    }

    public Block getBlock(Vector3 pos) {
        return getBlock(pos, 0);
    }

    public Block getBlock(Vector3 pos, int layer) {
        return this.getBlock(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ(), layer);
    }

    public Block getBlock(Vector3 pos, boolean load) {
        return getBlock(pos, 0, load);
    }

    public Block getBlock(Vector3 pos, int layer, boolean load) {
        return this.getBlock(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ(), layer, load);
    }

    public Block getBlock(Vector3 pos, BlockLayer layer) {
        return this.getBlock(pos, layer.ordinal());
    }

    public Block getBlock(Vector3 pos, BlockLayer layer, boolean load) {
        return this.getBlock(pos, layer.ordinal(), load);
    }

    public Block getBlock(int x, int y, int z) {
        return getBlock(x, y, z, 0);
    }

    public Block getBlock(int x, int y, int z, int layer) {
        return getBlock(x, y, z, layer, true);
    }

    public Block getBlock(int x, int y, int z, BlockLayer layer) {
        return this.getBlock(x, y, z, layer.ordinal());
    }

    public Block getBlock(int x, int y, int z, boolean load) {
        return getBlock(x, y, z, 0, load);
    }

    public Block getBlock(int x, int y, int z, int layer, boolean load) {
        return this.getBlock(null, x, y, z, layer, load);
    }

    public Block getBlock(int x, int y, int z, BlockLayer layer, boolean load) {
        return this.getBlock(x, y, z, layer.ordinal(), load);
    }

    public Block getBlock(FullChunk chunk, int x, int y, int z, boolean load) {
        return this.getBlock(chunk, x, y, z, BlockLayer.NORMAL.ordinal(), load);
    }

    public Block getBlock(FullChunk chunk, int x, int y, int z, BlockLayer layer, boolean load) {
        return this.getBlock(chunk, x, y, z, layer.ordinal(), load);
    }

    public Block getBlock(FullChunk chunk, int x, int y, int z, int layer, boolean load) {
        long pair = this.readBlockStatePair(chunk, x, y, z, layer, load);
        return Block.get((int) (pair >>> 32), (int) pair, this, x, y, z, layer);
    }

    /**
     * 读取方块状态对 {@code (id << 32) | meta}，不物化 Block 对象。
     * <p>
     * Reads the block state pair {@code (id << 32) | meta} without materialising a Block.
     * 越界、或 {@code load=false} 且区块未加载时返回 0（空气）；{@code load=true} 会同步加载区块。
     *
     * @return 状态对；高 32 位 id，低 32 位 meta
     */
    private long readBlockStatePair(FullChunk chunk, int x, int y, int z, int layer, boolean load) {
        if (isYInRange(y)) {
            int cx = x >> 4;
            int cz = z >> 4;
            if (chunk == null || chunk.getX() != cx || chunk.getZ() != cz) {
                if (load) {
                    chunk = getChunk(cx, cz);
                } else {
                    chunk = getChunkIfLoaded(cx, cz);
                }
            }
            if (chunk != null) {
                // Only exact built-in classes may bypass the virtual legacy state-array API.
                // The pair retains all 32 bits of both legacy fields under the original read lock.
                if (chunk.getClass() == LevelDBChunk.class) {
                    ChunkSection section = ((LevelDBChunk) chunk).getSection(y >> 4);
                    if (section.getClass() == LevelDBChunkSection.class) {
                        return ((LevelDBChunkSection) section).getBlockStatePair(x & 0xF, y & 0xF, z & 0xF, layer);
                    } else if (section.getClass() != EmptyChunkSection.class) {
                        int[] state = section.getBlockState(x & 0xF, y & 0xF, z & 0xF, layer);
                        return ((long) state[0] << 32) | (state[1] & 0xFFFFFFFFL);
                    }
                } else {
                    int[] state = chunk.getBlockState(x & 0xF, y, z & 0xF, layer);
                    return ((long) state[0] << 32) | (state[1] & 0xFFFFFFFFL);
                }
            }
        }
        return 0L;
    }

    public synchronized void updateAllLight(Vector3 pos) {
        this.updateBlockSkyLight((int) pos.x, (int) pos.y, (int) pos.z);
        this.addLightUpdate((int) pos.x, (int) pos.y, (int) pos.z);
    }

    public void updateBlockSkyLight(int x, int y, int z) {
    }

    public void updateBlockLight(Map<Long, Set<Integer>> map) {
        int size = map.size();
        if (size == 0) {
            return;
        }
        // Allocate traversal scratch only if a queued root changes its emitted light.
        Queue<Long> lightPropagationQueue = null;
        Queue<Object[]> lightRemovalQueue = null;
        LongOpenHashSet visited = null;
        LongOpenHashSet removalVisited = null;

        Iterator<Map.Entry<Long, Set<Integer>>> iter = map.entrySet().iterator();
        while (iter.hasNext() && size-- > 0) {
            Map.Entry<Long, Set<Integer>> entry = iter.next();
            iter.remove();
            long index = entry.getKey();
            BaseFullChunk chunk = getChunk(getHashX(index), getHashZ(index), false);
            Set<Integer> blocks = entry.getValue();

            for (int blockHash : blocks) {
                Vector3 pos = getBlockXYZ(index, blockHash, this.getDimensionData());
                if (chunk != null) {
                    int lcx = pos.getFloorX() & 0xF;
                    int lcz = pos.getFloorZ() & 0xF;
                    int oldLevel = chunk.getBlockLight(lcx, pos.getFloorY(), lcz);
                    int y = pos.getFloorY();
                    int newLevel = Block.getBlockLight(chunk.getBlockId(lcx, y, lcz), chunk.getBlockData(lcx, y, lcz));
                    if (oldLevel != newLevel) {
                        if (lightPropagationQueue == null) {
                            lightPropagationQueue = new ConcurrentLinkedQueue<>();
                            lightRemovalQueue = new ConcurrentLinkedQueue<>();
                            visited = new LongOpenHashSet();
                            removalVisited = new LongOpenHashSet();
                        }
                        chunk.setBlockLight(((int) pos.x) & 0x0f, (int) pos.y, ((int) pos.z) & 0x0f, newLevel & 0x0f);

                        long hash = Hash.hashBlock(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ());
                        if (newLevel < oldLevel) {
                            removalVisited.add(hash);
                            lightRemovalQueue.add(new Object[]{hash, oldLevel});
                        } else {
                            visited.add(hash);
                            lightPropagationQueue.add(hash);
                        }
                    }
                }
            }
        }

        if (lightPropagationQueue == null) {
            return;
        }

        while (!lightRemovalQueue.isEmpty()) {
            Object[] val = lightRemovalQueue.poll();
            long node = (long) val[0];
            int x = Hash.hashBlockX(node);
            int y = Hash.hashBlockY(node);
            int z = Hash.hashBlockZ(node);

            int lightLevel = (int) val[1];

            this.computeRemoveBlockLight(x - 1, y, z, lightLevel, lightRemovalQueue, lightPropagationQueue, removalVisited, visited);
            this.computeRemoveBlockLight(x + 1, y, z, lightLevel, lightRemovalQueue, lightPropagationQueue, removalVisited, visited);
            this.computeRemoveBlockLight(x, y - 1, z, lightLevel, lightRemovalQueue, lightPropagationQueue, removalVisited, visited);
            this.computeRemoveBlockLight(x, y + 1, z, lightLevel, lightRemovalQueue, lightPropagationQueue, removalVisited, visited);
            this.computeRemoveBlockLight(x, y, z - 1, lightLevel, lightRemovalQueue, lightPropagationQueue, removalVisited, visited);
            this.computeRemoveBlockLight(x, y, z + 1, lightLevel, lightRemovalQueue, lightPropagationQueue, removalVisited, visited);
        }

        while (!lightPropagationQueue.isEmpty()) {
            long node = lightPropagationQueue.poll();

            int x = Hash.hashBlockX(node);
            int y = Hash.hashBlockY(node);
            int z = Hash.hashBlockZ(node);

            int id = this.getBlockIdAt(x, y, z);
            int lightFilter = id >= Block.MAX_BLOCK_ID ? 15 : Block.lightFilter[id];
            int lightLevel = this.getBlockLightAt(x, y, z) - lightFilter;

            if (lightLevel >= 1) {
                this.computeSpreadBlockLight(x - 1, y, z, lightLevel, lightPropagationQueue, visited);
                this.computeSpreadBlockLight(x + 1, y, z, lightLevel, lightPropagationQueue, visited);
                this.computeSpreadBlockLight(x, y - 1, z, lightLevel, lightPropagationQueue, visited);
                this.computeSpreadBlockLight(x, y + 1, z, lightLevel, lightPropagationQueue, visited);
                this.computeSpreadBlockLight(x, y, z - 1, lightLevel, lightPropagationQueue, visited);
                this.computeSpreadBlockLight(x, y, z + 1, lightLevel, lightPropagationQueue, visited);
            }
        }
    }

    private void computeRemoveBlockLight(int x, int y, int z, int currentLight, Queue<Object[]> queue,
                                         Queue<Long> spreadQueue, Set<Long> visited, Set<Long> spreadVisited) {
        int current = this.getBlockLightAt(x, y, z);
        if (current != 0 && current < currentLight) {
            this.setBlockLightAt(x, y, z, 0);
            if (current > 1) {
                long index = Hash.hashBlock(x, y, z);
                if (!visited.contains(index)) {
                    visited.add(index);
                    queue.add(new Object[]{index, current});
                }
            }
        } else if (current >= currentLight) {
            long index = Hash.hashBlock(x, y, z);
            if (!spreadVisited.contains(index)) {
                spreadVisited.add(index);
                spreadQueue.add(index);
            }
        }
    }

    private void computeSpreadBlockLight(int x, int y, int z, int currentLight, Queue<Long> queue, Set<Long> visited) {
        int current = this.getBlockLightAt(x, y, z);
        if (current < currentLight - 1) {
            this.setBlockLightAt(x, y, z, currentLight);

            long index = Hash.hashBlock(x, y, z);
            if (!visited.contains(index)) {
                visited.add(index);
                if (currentLight > 1) {
                    queue.add(index);
                }
            }
        }
    }

    public void addLightUpdate(int x, int y, int z) {
        long index = chunkHash(x >> 4, z >> 4);
        Set<Integer> currentMap = this.lightQueue.computeIfAbsent(index, k -> ConcurrentHashMap.newKeySet(8));
        currentMap.add(Level.localBlockHash(x, y, z, this.getDimensionData()));
    }

    @Override
    public void setBlockFullIdAt(int x, int y, int z, int fullId) {
        this.setBlockFullIdAt(x, y, z, 0, fullId);
    }

    @Override
    public void setBlockFullIdAt(int x, int y, int z, int layer, int fullId) {
        Block block = Block.get(fullId >> Block.DATA_BITS, fullId & Block.DATA_MASK);
        this.setBlock(x, y, z, layer, block, false, false);
    }

    public boolean setBlock(Vector3 pos, Block block) {
        return this.setBlock(pos, 0, block);
    }

    public boolean setBlock(Vector3 pos, BlockLayer layer, Block block) {
        return this.setBlock(pos, layer.ordinal(), block);
    }

    public boolean setBlock(Vector3 pos, int layer, Block block) {
        return this.setBlock(pos, layer, block, false);
    }

    public boolean setBlock(Vector3 pos, Block block, boolean direct) {
        return this.setBlock(pos, 0, block, direct);
    }

    public boolean setBlock(Vector3 pos, int layer, Block block, boolean direct) {
        return this.setBlock(pos, layer, block, direct, true);
    }

    public boolean setBlock(Vector3 pos, BlockLayer layer, Block block, boolean direct) {
        return this.setBlock(pos, layer.ordinal(), block, direct);
    }

    public boolean setBlock(Vector3 pos, Block block, boolean direct, boolean update) {
        return this.setBlock(pos, 0, block, direct, update);
    }

    public boolean setBlock(Vector3 pos, BlockLayer layer, Block block, boolean direct, boolean update) {
        return this.setBlock(pos, layer.ordinal(), block, direct, update);
    }

    public boolean setBlock(Vector3 pos, int layer, Block block, boolean direct, boolean update) {
        return this.setBlock(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ(), layer, block, direct, update);
    }

    public boolean setBlock(int x, int y, int z, Block block, boolean direct, boolean update) {
        return this.setBlock(x, y, z, 0, block, direct, update);
    }

    public boolean setBlock(int x, int y, int z, BlockLayer layer, Block block, boolean direct, boolean update) {
        return this.setBlock(x, y, z, layer.ordinal(), block, direct, update);
    }

    public boolean setBlock(int x, int y, int z, int layer, Block block, boolean direct, boolean update) {
        if (!isYInRange(y) || layer < 0 || layer > this.requireProvider().getMaximumLayer()) {
            return false;
        }
        BaseFullChunk chunk = this.getChunk(x >> 4, z >> 4, true);
        BlockStateSnapshot snapshot = layer == 0 && chunk instanceof LevelDBChunk db && db.isGenerated()
                && this.isOwnThread() && this.playerLoaders.containsKey(chunkHash(x >> 4, z >> 4))
                ? db.getBlockStateSnapshot(x, y, z) : null;
        Block blockPrevious = chunk.getAndSetBlock(x & 0xF, y, z & 0xF, layer, block);
        if (blockPrevious.getFullId() == block.getFullId()) {
            return false;
        }
        block.x = x;
        block.y = y;
        block.z = z;
        block.level = this;
        block.layer = layer;
        // blockPrevious 来自 Block.get(id, damage)，未设置 level/坐标；此处补全供回调使用
        blockPrevious.x = x;
        blockPrevious.y = y;
        blockPrevious.z = z;
        blockPrevious.level = this;
        blockPrevious.layer = layer;
        retainClientBlock(chunk, blockPrevious, snapshot);

        try {
            for (BiConsumer<Block, Block> callback : this.callbackBlockSetSnapshot) {
                try {
                    callback.accept(blockPrevious, block);
                } catch (Exception e) {
                    Server.getInstance().getLogger().error("Error while calling block set callback", e);
                }
            }
        } catch (Exception e) {
            Server.getInstance().getLogger().error("Error while calling block set callback", e);
        }

        int cx = x >> 4;
        int cz = z >> 4;

        if (direct) {
            this.sendBlocks(this.getChunkPlayers(cx, cz).values().toArray(Player.EMPTY_ARRAY), new Block[]{block}, UpdateBlockPacket.FLAG_ALL_PRIORITY, block.layer);
        } else {
            this.addBlockChange(x, y, z);
        }

        for (ChunkLoader loader : this.getChunkLoaders(cx, cz)) {
            loader.onBlockChanged(block);
        }
        if (update) {
            if (blockPrevious.isTransparent() != block.isTransparent() || blockPrevious.getLightLevel() != block.getLightLevel()) {
                addLightUpdate(x, y, z);
            }
            BlockUpdateEvent ev = new BlockUpdateEvent(block);
            this.server.getPluginManager().callEvent(ev);
            if (!ev.isCancelled()) {
                for (Entity entity : this.getNearbyEntities(new SimpleAxisAlignedBB(x - 1, y - 1, z - 1, x + 1, y + 1, z + 1))) {
                    entity.scheduleUpdate();
                }
                block = ev.getBlock();
                block.onUpdate(BLOCK_UPDATE_NORMAL);
                block.getLevelBlock(layer == 0 ? BlockLayer.WATERLOGGED : BlockLayer.NORMAL).onUpdate(BLOCK_UPDATE_NORMAL);
                if (block.isTransparent()) {
                    this.antiXrayOnBlockChange(null, block, 1);
                }
                this.updateAround(new Vector3(x, y, z));
            }
        }
        return true;
    }

    /**
     * 破坏指定方块并生成破坏效果 <br/>
     * Break the specified block and generate destruction effects
     *
     * @param block 要破坏的方块实例 <br/>
     *              The block instance to break
     */
    public void breakBlock(@NotNull Block block) {
        if(block.isValid() && block.level == this) {
            this.setBlock(block, Block.get(Block.AIR));
            Position position = block.add(0.5, 0.5, 0.5);
            this.addParticle(new DestroyBlockParticle(position, block));
        }
    }

    private Block previousBlockForViewers(Vector3 pos, int layer) {
        if (layer < 0 || layer > 1 || this.server == null || !this.isOwnThread()) return null;
        Map<Integer, Player> viewers = this.playerLoaders.get(chunkHash(pos.getChunkX(), pos.getChunkZ()));
        return viewers == null || viewers.isEmpty() ? null : this.getBlock(pos, layer, false);
    }

    private static BlockStateSnapshot previousSnapshot(BaseFullChunk chunk, Block previous) {
        if (previous == null || previous.layer != 0 || !(chunk instanceof LevelDBChunk db) || !db.isGenerated()) return null;
        return db.getBlockStateSnapshot(previous.getFloorX(), previous.getFloorY(), previous.getFloorZ());
    }

    private void retainClientBlock(BaseFullChunk chunk, Block previous, BlockStateSnapshot snapshot) {
        if (previous == null || this.server == null || !this.isOwnThread()) return;
        Map<Integer, Player> viewers = this.playerLoaders.get(chunkHash(previous.getChunkX(), previous.getChunkZ()));
        if (viewers == null) return;
        chunk.recordBlockChange(previous, snapshot);
        for (Player viewer : viewers.values()) {
            viewer.getBlockView().retainUntilSent(previous, snapshot);
        }
    }

    private void addBlockChange(int x, int y, int z) {
        long index = chunkHash(x >> 4, z >> 4);
        synchronized (changedBlocks) {
            SoftReference<IntSet> changes = changedBlocks.computeIfAbsent(index,
                    key -> new SoftReference<>(new IntOpenHashSet(4)));
            IntSet blocks = changes.get();
            if (blocks == null) {
                return;
            }
            blocks.add(localBlockHash(x, y, z, this.getDimensionData()));
            if (blocks.size() > MAX_BLOCK_CACHE) {
                changes.clear();
            }
        }
    }

    private void flushBlockChanges() {
        synchronized (changedBlocks) {
            if (changedBlocks.isEmpty()) {
                return;
            }
            if (this.players.isEmpty()) {
                changedBlocks.clear();
                return;
            }
            // 发送事件可能再次修改同一区块。先移出本批变更，让新变更留到下一刻。
            // A send listener can edit the same column. Detach its batch so new edits survive until the next tick.
            for (long index : changedBlocks.keySet().toLongArray()) {
                this.sendBlockChanges(index, changedBlocks.remove(index));
            }
        }
    }

    private void sendBlockChanges(long index, SoftReference<IntSet> changes) {
        int chunkX = getHashX(index);
        int chunkZ = getHashZ(index);
        BaseFullChunk chunk = this.getLoadedChunkForTick(chunkX, chunkZ);
        if (chunk == null) {
            return;
        }
        Collection<Player> viewers = this.getChunkPlayers(chunkX, chunkZ).values();
        IntSet blocks = changes.get();
        if (blocks == null) {
            for (Player viewer : viewers) {
                if (viewer.level == this) viewer.onChunkChanged(chunk);
            }
            return;
        }

        boolean nativeLevel = this.getClass() == Level.class;
        if (nativeLevel && viewers.isEmpty()) {
            return;
        }
        Player[] targets = viewers.toArray(Player.EMPTY_ARRAY);
        Vector3[] positions = new Vector3[blocks.size()];
        DimensionData dimension = this.getDimensionData();
        IntIterator hashes = blocks.iterator();
        for (int i = 0; i < positions.length; i++) {
            positions[i] = getBlockXYZ(index, hashes.nextInt(), dimension);
        }
        if (nativeLevel) {
            FullChunk[] source = {chunk};
            this.sendBlocks(targets, positions, UpdateBlockPacket.FLAG_ALL, 0, false, source);
            this.sendBlocks(targets, positions, UpdateBlockPacket.FLAG_ALL, 1, false, source);
        } else {
            // Preserve custom levels' original public sendBlocks hook chain.
            this.sendBlocks(targets, positions, UpdateBlockPacket.FLAG_ALL);
        }
    }

    /**
     * 移交一次生成在已填充列中的改动，由世界线程通知已收到这些列的玩家。可在任意线程调用。
     * <p>
     * Hands over what a generation pass changed in populated columns. The level thread announces it to the players
     * that already have them. Safe to call from any thread.
     */
    @ApiStatus.Internal
    public void announceGeneratedEdits(GeneratedEdits edits) {
        if (edits.isEmpty()) return;
        synchronized (this) {
            if (this.generatedEdits == null) this.generatedEdits = new ConcurrentLinkedQueue<>();
            this.generatedEdits.add(edits);
        }
    }

    void flushGeneratedEdits() {
        Queue<GeneratedEdits> queue = this.generatedEdits;
        if (queue == null) return;
        GeneratedEdits edits;
        while ((edits = queue.poll()) != null) {
            for (GeneratedEdits.Column column : edits.columns()) this.announceGeneratedColumn(column);
        }
    }

    private void announceGeneratedColumn(GeneratedEdits.Column column) {
        BaseFullChunk chunk = this.getLoadedChunkForTick(column.x(), column.z());
        if (chunk == null) return;
        long index = chunk.getIndex();
        chunk.getGeneratedEditRevision().advance();
        // 重发中的玩家仍持有旧列。保留收件人，废弃整列快照，避免其稍后覆盖增量更新。
        // A reload leaves the old column visible. Keep the recipients but retire snapshots that could undo the edits.
        for (var entry : this.chunkSendTasks.entrySet()) {
            if (!entry.getValue().contains(index)) continue;
            this.releaseChunkRequest(entry.getKey(), index);
            this.getPendingChunkRequests(entry.getKey()).add(index);
        }
        // 结构直接写入的栅栏等方块还没有连接位。Fences and walls written by structures have no connections yet.
        chunk.setNeedsLegacyConnectionFix(true);
        List<Player> holders = new ArrayList<>();
        for (Player viewer : this.getChunkPlayers(column.x(), column.z()).values()) {
            if (viewer.level != this) continue;
            if (!viewer.hasClientChunk(index)) {
                if (this.hasChunkRequest(viewer, index)) viewer.onChunkChanged(chunk);
            } else if (column.size() > MAX_GENERATED_UPDATES || this.antiXrayEnabled()
                    || viewer.protocol < ProtocolInfo.v1_17_30) {
                // 逐格更新不经过矿石混淆，旧客户端也没有合并更新包。
                // Single updates bypass ore obfuscation, and older clients have no packet for grouped updates.
                viewer.onChunkChanged(chunk);
            } else {
                holders.add(viewer);
            }
        }
        if (holders.isEmpty()) return;

        this.fixLegacyBlockConnections(column.x(), column.z(), chunk);
        for (var group : Server.groupPlayersByGameVersion(holders).entrySet()) {
            this.sendGeneratedBlocks(index, group.getValue(), column.encode(chunk, group.getKey()));
        }
        // 方块实体可能先于方块到达客户端而被忽略。Block entities that arrive before their block are ignored by the client.
        for (BlockEntity blockEntity : chunk.getBlockEntities().values()) {
            if (!(blockEntity instanceof BlockEntitySpawnable spawnable)) continue;
            int y = blockEntity.getFloorY();
            if (!column.contains(blockEntity.getFloorX(), y, blockEntity.getFloorZ())) continue;
            for (Player holder : holders) {
                if (!GeneratedEdits.supportsBlockY(holder.protocol, y)) continue;
                if (holder.level == this && holder.hasClientChunk(index)) spawnable.spawnTo(holder);
            }
        }
    }

    private void sendGeneratedBlocks(long index, Collection<Player> holders, Collection<UpdateSubChunkBlocksPacket> packets) {
        for (UpdateSubChunkBlocksPacket packet : packets) {
            for (Player holder : holders) {
                if (holder.level == this && holder.hasClientChunk(index)) holder.dataPacket(packet);
            }
        }
    }

    public void antiXrayOnBlockChange(@Nullable Player player, @NotNull Vector3 vector3, int type) {
        if (!this.antiXrayEnabled()) {
            return;
        }

        //获取要发送的方块位置
        Vector3[] vector3Array;
        switch (type) {
            case 0 -> { //explode
                vector3 = vector3.floor();
                vector3Array = new Vector3[] {
                        vector3.add(1, 0, 0),
                        vector3.add(-1, 0, 0),
                        vector3.add(0, 1, 0),
                        vector3.add(0, -1, 0),
                        vector3.add(0, 0, 1),
                        vector3.add(0, 0, -1)
                };
            }
            case 1 -> { //block change
                vector3Array = new Vector3[26];
                int index = 0;
                for (int x = -1; x < 2; x++) {
                    for (int z = -1; z < 2; z++) {
                        for (int y = -1; y < 2; y++) {
                            if (x != 0 && y != 0 && z != 0) {
                                vector3Array[index] = vector3.add(x, y, z);
                                index++;
                            }
                        }
                    }
                }
            }
            case 2 -> { //player move
                vector3Array = new Vector3[100];
                int index = 0;
                for (int x = -2; x < 3; x++) {
                    for (int z = -2; z < 3; z++) {
                        for (int y = -1; y < 3; y++) {
                            vector3Array[index] = vector3.add(x, y, z);
                            index++;
                        }
                    }
                }
            }
            default -> {
                return;
            }
        }

        //发送给玩家
        for (Vector3 v : vector3Array) {
            if (v == null) {
                continue;
            }
            int x = (int) v.x;
            int y = (int) v.y;
            int z = (int) v.z;
            FullChunk fullChunk = player == null ? null : player.chunk;

            int fullId = this.getFullBlock(fullChunk, x, y, z, 0);
            int id = fullId >> Block.DATA_BITS;
            if (id >= Block.MAX_BLOCK_ID || !Level.xrayableBlocks[id]) {
                continue;
            }

            if (player == null) {
                Object2ObjectMap<GameVersion, ObjectList<Player>> players = Server.groupPlayersByGameVersion(this.getChunkPlayers(v.getChunkX(), v.getChunkZ()).values().toArray(Player.EMPTY_ARRAY));
                for (Map.Entry<GameVersion, ObjectList<Player>> entry : players.entrySet()) {
                    GameVersion gameVersion = entry.getKey();

                    UpdateBlockPacket pk = new UpdateBlockPacket();
                    pk.x = x;
                    pk.y = y;
                    pk.z = z;
                    pk.flags = UpdateBlockPacket.FLAG_ALL;

                    if (gameVersion.getProtocol() > ProtocolInfo.v1_2_10) {
                        pk.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(gameVersion, id, fullId & 0xf);
                    } else {
                        pk.blockId = id;
                        pk.blockData = fullId & 0xf;
                    }

                    for (Player p : entry.getValue()) {
                        p.dataPacket(pk);
                    }
                }
            } else {
                UpdateBlockPacket pk = new UpdateBlockPacket();
                pk.x = x;
                pk.y = y;
                pk.z = z;
                pk.flags = UpdateBlockPacket.FLAG_ALL;

                if (player.protocol > ProtocolInfo.v1_2_10) {
                    pk.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(player.getGameVersion(), id, fullId & 0xf);
                } else {
                    pk.blockId = id;
                    pk.blockData = fullId & 0xf;
                }

                player.dataPacket(pk);
            }
        }
    }

    public void dropItem(Vector3 source, Item item) {
        this.dropItem(source, item, null);
    }

    public void dropItem(Vector3 source, Item item, Vector3 motion) {
        this.dropItem(source, item, motion, 10);
    }

    public void dropItem(Vector3 source, Item item, Vector3 motion, int delay) {
        this.dropItem(source, item, motion, false, delay);
    }

    public void dropItem(Vector3 source, Item item, Vector3 motion, boolean dropAround, int delay) {
        if (item.getId() != 0 && item.getCount() > 0) {
            if (motion == null) {
                if (dropAround) {
                    float f = ThreadLocalRandom.current().nextFloat() * 0.5f;
                    float f1 = ThreadLocalRandom.current().nextFloat() * 6.2831855f;

                    motion = new Vector3(-MathHelper.sin(f1) * f, 0.20000000298023224, MathHelper.cos(f1) * f);
                } else {
                    motion = new Vector3(Utils.random.nextDouble() * 0.2 - 0.1, 0.2, Utils.random.nextDouble() * 0.2 - 0.1);
                }
            }

            CompoundTag itemTag = NBTIO.putItemHelper(item);
            itemTag.setName("Item");

            EntityItem itemEntity = new EntityItem(
                    this.getChunk((int) source.getX() >> 4, (int) source.getZ() >> 4, true),
                    new CompoundTag().putList(new ListTag<DoubleTag>("Pos").add(new DoubleTag("", source.getX()))
                                    .add(new DoubleTag("", source.getY())).add(new DoubleTag("", source.getZ())))

                            .putList(new ListTag<DoubleTag>("Motion").add(new DoubleTag("", motion.x))
                                    .add(new DoubleTag("", motion.y)).add(new DoubleTag("", motion.z)))

                            .putList(new ListTag<FloatTag>("Rotation")
                                    .add(new FloatTag("", ThreadLocalRandom.current().nextFloat() * 360))
                                    .add(new FloatTag("", 0)))

                            .putShort("Health", 5).putCompound("Item", itemTag).putShort("PickupDelay", delay));

            itemEntity.spawnToAll();
        }
    }

    public EntityItem dropAndGetItem(Vector3 source, Item item) {
        return this.dropAndGetItem(source, item, null);
    }

    public EntityItem dropAndGetItem(Vector3 source, Item item, Vector3 motion) {
        return this.dropAndGetItem(source, item, motion, 10);
    }

    public EntityItem dropAndGetItem(Vector3 source, Item item, Vector3 motion, int delay) {
        return this.dropAndGetItem(source, item, motion, false, delay);
    }

    public EntityItem dropAndGetItem(Vector3 source, Item item, Vector3 motion, boolean dropAround, int delay) {
        EntityItem itemEntity = null;

        if (motion == null) {
            if (dropAround) {
                float f = ThreadLocalRandom.current().nextFloat() * 0.5f;
                float f1 = ThreadLocalRandom.current().nextFloat() * 6.2831855f;

                motion = new Vector3(-MathHelper.sin(f1) * f, 0.20000000298023224, MathHelper.cos(f1) * f);
            } else {
                motion = new Vector3(Utils.random.nextDouble() * 0.2 - 0.1, 0.2,
                        Utils.random.nextDouble() * 0.2 - 0.1);
            }
        }

        CompoundTag itemTag = NBTIO.putItemHelper(item);
        itemTag.setName("Item");

        if (item.getId() > 0 && item.getCount() > 0) {
            itemEntity = (EntityItem) Entity.createEntity("Item",
                    this.getChunk((int) source.getX() >> 4, (int) source.getZ() >> 4, true),
                    new CompoundTag().putList(new ListTag<DoubleTag>("Pos").add(new DoubleTag("", source.getX()))
                                    .add(new DoubleTag("", source.getY())).add(new DoubleTag("", source.getZ())))

                            .putList(new ListTag<DoubleTag>("Motion").add(new DoubleTag("", motion.x))
                                    .add(new DoubleTag("", motion.y)).add(new DoubleTag("", motion.z)))

                            .putList(new ListTag<FloatTag>("Rotation")
                                    .add(new FloatTag("", ThreadLocalRandom.current().nextFloat() * 360))
                                    .add(new FloatTag("", 0)))

                            .putShort("Health", 5).putCompound("Item", itemTag).putShort("PickupDelay", delay));

            if (itemEntity != null) {
                itemEntity.spawnToAll();
            }
        }

        return itemEntity;
    }

    /**
     * 接受客户端预测破坏所需的最小服务端进度比例
     * <p>
     * Minimum server-side progress accepting a client-predicted destroy
     */
    private static final double FAST_BREAK_PROGRESS_TOLERANCE = 0.65d;

    private static boolean matchesAdventureBlock(Item item, String key, Block target) {
        if (!(item.getNamedTagEntry(key) instanceof ListTag<?> blocks)) return false;
        var palette = GlobalBlockPalette.getPaletteByProtocol(GameVersion.getFeatureVersion());
        CompoundTag state = palette.getBlockStateTag(target.getFullId());
        for (Tag tag : blocks.getAll()) {
            if (!(tag instanceof StringTag entry)) continue;
            String id = entry.data.indexOf(':') < 0 ? "minecraft:" + entry.data : entry.data;
            if (state != null && id.equals(state.getString("name"))) return true;
            // 兼容插件和旧存档写入的未扁平化标识符。
            // Plugins and older saves can still use legacy identifiers.
            int legacyId = RuntimeItems.getLegacyIdFromLegacyString(id);
            if (legacyId != -1 && legacyId == target.getItemId()) return true;
        }
        return false;
    }

    public Item useBreakOn(Vector3 vector) {
        return this.useBreakOn(vector, null);
    }

    public Item useBreakOn(Vector3 vector, Item item) {
        return this.useBreakOn(vector, item, null);
    }

    public Item useBreakOn(Vector3 vector, Item item, Player player) {
        return this.useBreakOn(vector, item, player, false);
    }

    public Item useBreakOn(Vector3 vector, Item item, Player player, boolean createParticles) {
        return useBreakOn(vector, null, item, player, createParticles);
    }

    public Item useBreakOn(Vector3 vector, BlockFace face, Item item, Player player, boolean createParticles) {
        if (player != null && player.getGamemode() > Player.ADVENTURE) {
            return null;
        }
        Block target = this.getBlock(vector);
        Item[] drops;
        int dropExp = target.getDropExp();

        if (item == null) {
            item = new ItemBlock(Block.get(BlockID.AIR), 0, 0);
        }

        boolean isSilkTouch = item.hasEnchantment(Enchantment.ID_SILK_TOUCH);

        if (player != null) {
            if (player.getGamemode() == Player.ADVENTURE && !matchesAdventureBlock(item, "CanDestroy", target)) {
                return null;
            }

            // 校验只用最快合法客户端的下限：位置惩罚在客户端逐刻生效，服务端却按完成时刻回溯整体时长。
            // The validation uses the fastest legitimate client as its floor: positional
            // penalties apply per tick on the client but retroactively here.
            double breakTime = target.calculateFastestLegitBreakTime(item, player);

            if (player.isCreative() && breakTime > 0.15) {
                breakTime = 0.15;
            }

            // 时间戳测量宽限从 3 tick（150ms）随挖掘时长增至 450ms 封顶：中段恰为
            // 65% 进度容差，短方块保留正阈值使瞬破仍被拒，长方块不被比例式放得过松
            double graceSeconds = Math.min(Math.max(0.15, breakTime * (1 - FAST_BREAK_PROGRESS_TOLERANCE)), 0.45);
            double requiredSeconds = breakTime - graceSeconds;

            Item[] eventDrops;
            if (isSilkTouch && target.canSilkTouch() || target.isDropOriginal(player)) {
                eventDrops = new Item[]{target.toItem()};
            } else {
                eventDrops = target.getDrops(player, item);
            }
            // lastBreak < 0 表示首次挖掘（初始值 -1），直接放行；否则验证已等待足够时间。
            // 直接比较已用时间与阈值而不构造截止时间：高等级挖掘疲劳会把阈值推到 long 溢出。
            boolean fastBreak = player.lastBreak >= 0
                    && (System.currentTimeMillis() - player.lastBreak) < requiredSeconds * 1000;
            BlockBreakEvent ev = new BlockBreakEvent(player, target, face, item, eventDrops, player.isCreative(), fastBreak);

            if ((player.isSurvival() || player.isAdventure()) && !target.isBreakable(item)) {
                ev.setCancelled();
            } else if (!player.isOp() && isInSpawnRadius(target)) {
                ev.setCancelled();
            } else if (this.isAllowDenyRestricted(target.getId(), target, player)) {
                ev.setCancelled();
            } else if (!ev.getInstaBreak() && ev.isFastBreak()) {
                ev.setCancelled();
            }

            this.server.getPluginManager().callEvent(ev);
            if (ev.isCancelled()) {
                return null;
            }

            player.lastBreak = System.currentTimeMillis();

            drops = ev.getDrops();
            dropExp = ev.getDropExp();
        } else if (!target.isBreakable(item)) {
            return null;
        } else if (item.hasEnchantment(Enchantment.ID_SILK_TOUCH)) {
            drops = new Item[]{target.toItem()};
        } else {
            drops = target.getDrops(null, item);
        }

        if (createParticles) {
            Map<Integer, Player> players = this.getChunkPlayers((int) target.x >> 4, (int) target.z >> 4);
            this.addParticle(new DestroyBlockParticle(target.add(0.5), target), players.values());
        }

        BlockEntity blockEntity = this.getBlockEntity(target);
        if (blockEntity != null) {
            if (blockEntity instanceof BlockEntityBeehive hive) {
                if (!isSilkTouch) {
                    hive.onBreak(player);
                }
            } else {
                blockEntity.onBreak();
            }
            blockEntity.close();

            this.updateComparatorOutputLevel(target);
        }

        target.onBreak(item, player);

        item.useOn(target);
        if (item.isTool() && item.getDamage() >= item.getMaxDurability()) {
            this.addSoundToViewers(target, cn.nukkit.level.Sound.RANDOM_BREAK);
            this.addParticle(new ItemBreakParticle(target, item));
            item = new ItemBlock(Block.get(BlockID.AIR), 0, 0);
        }

        if (this.gameRules.getBoolean(GameRule.DO_TILE_DROPS)
                && !CreativePlacementDropGuard.suppresses(this, player, target)) {
            if (!isSilkTouch && player != null && drops.length != 0) { // For example no xp from redstone if it's mined with stone pickaxe
                if (player.isSurvival() || player.isAdventure()) {
                    this.dropExpOrb(vector.add(0.5, 0.5, 0.5), dropExp);
                }
            }

            for (Item drop : drops) {
                if (drop.getCount() > 0) {
                    this.dropItem(vector.add(0.5, 0.5, 0.5), drop);
                }
            }
        }

        this.vibrationManager.callVibrationEvent(new VibrationEvent(player, vector.add(0.5, 0.5, 0.5), VibrationType.BLOCK_DESTROY));

        return item;
    }

    public void dropExpOrb(Vector3 source, int exp) {
        if (exp > 0) {
            dropExpOrb(source, exp, null);
        }
    }

    public void dropExpOrb(Vector3 source, int exp, Vector3 motion) {
        dropExpOrb(source, exp, motion, 10);
    }

    public void dropExpOrb(Vector3 source, int exp, Vector3 motion, int delay) {
        Random rand = ThreadLocalRandom.current();
        while (exp > 0) {
            int split = EntityXPOrb.getMaxOrbSize(exp);
            exp -= split;
            CompoundTag nbt = Entity.getDefaultNBT(source, motion == null ? new Vector3(
                            (rand.nextDouble() * 0.2 - 0.1) * 2,
                            rand.nextDouble() * 0.4,
                            (rand.nextDouble() * 0.2 - 0.1) * 2) : motion,
                    rand.nextFloat() * 360f, 0);
            nbt.putShort("Value", split);
            nbt.putShort("PickupDelay", delay);
            Entity.createEntity("XpOrb", this.getChunk(source.getChunkX(), source.getChunkZ()), nbt).spawnToAll();
        }
    }

    static int placeSoundData(GameVersion gameVersion, int blockId, int blockDamage) {
        if (gameVersion.getProtocol() > ProtocolInfo.v1_2_10) {
            return GlobalBlockPalette.getOrCreateRuntimeId(gameVersion, blockId, blockDamage);
        }
        // <= 1.2.10 has no block palette; the sound packet carries the legacy block ID.
        return blockId;
    }

    public Item useItemOn(@NotNull Vector3 vector, @NotNull Item item, @NotNull BlockFace face, float fx, float fy, float fz) {
        return this.useItemOn(vector, item, face, fx, fy, fz, null);
    }

    public Item useItemOn(@NotNull Vector3 vector, @NotNull Item item, @NotNull BlockFace face, float fx, float fy, float fz, @Nullable Player player) {
        return this.useItemOn(vector, item, face, fx, fy, fz, player, true);
    }

    @SuppressWarnings("unchecked")
    public Item useItemOn(@NotNull Vector3 vector, @NotNull Item item, @NotNull BlockFace face, float fx, float fy, float fz, @Nullable Player player, boolean playSound) {
        Block target = this.getBlock(vector);
        Block block = target.getSide(face);

        if (!isYInRange(block.getFloorY())) {
            return null;
        }

        if (target.getId() == Item.AIR) {
            return null;
        }

        if (item.getBlock() instanceof BlockScaffolding && face == BlockFace.UP && block.getId() == BlockID.SCAFFOLDING) {
            while (block instanceof BlockScaffolding) {
                block = block.up();
            }
        }

        if (player != null) {
            boolean checkHeldItem = item instanceof ItemBrush || (target instanceof BlockBeehive hive && hive.isFull()
                    && (item.getId() == ItemID.GLASS_BOTTLE || item.getId() == ItemID.SHEARS));
            long heldRevision = checkHeldItem ? player.getInventory().getHeldItemRevision() : 0;
            PlayerInteractEvent ev = new PlayerInteractEvent(player, item, target, face, Action.RIGHT_CLICK_BLOCK);

            if (player.getGamemode() > Player.ADVENTURE) {
                ev.setCancelled();
            }

            if (!player.isOp() && isInSpawnRadius(target)) {
                ev.setCancelled();
            }

            this.server.getPluginManager().callEvent(ev);

            if (!ev.isCancelled()) {
                if (target.onTouch(vector, item, face, fx, fy, fz, player, ev.getAction()) != 0) {
                    return item;
                }
                if (checkHeldItem && heldRevision != player.getInventory().getHeldItemRevision()) {
                    return null;
                }

                if ((!player.isSneaking() || player.getInventory().getItemInHand().isNull()) && target.canBeActivated()) {
                    int damageBefore = item.getDamage();
                    if (target.onActivate(item, player)) {
                        if (item.getDamage() > damageBefore && item.isTool() && item.getDamage() >= item.getMaxDurability()) {
                            this.addSoundToViewers(target, cn.nukkit.level.Sound.RANDOM_BREAK);
                            this.addParticle(new ItemBreakParticle(target, item));
                            item = new ItemBlock(Block.get(BlockID.AIR), 0, 0);
                        }

                        return item;
                    }
                }

                if (item.canBeActivated() && item.placesBlockOnActivate() && this.isDenyProtected(block, player)) {
                    return null;
                }

                if (item.canBeActivated() && item.onActivate(this, player, block, target, face, fx, fy, fz)) {
                    if (item.getCount() <= 0) {
                        item = new ItemBlock(Block.get(BlockID.AIR), 0, 0);
                    }
                    return item;
                }
            } else {
                if (item.getId() == ItemID.BUCKET && ItemBucket.getDamageByTarget(item.getDamage()) == BlockID.WATER) {
                    player.getLevel().sendBlocks(new Player[]{player}, new Block[]{Block.get(Block.AIR, 0, target.getLevelBlock(BlockLayer.WATERLOGGED))}, UpdateBlockPacket.FLAG_ALL_PRIORITY, BlockLayer.WATERLOGGED);
                }
                return null;
            }

            if (item.getId() == ItemID.BUCKET && ItemBucket.getDamageByTarget(item.getDamage()) == BlockID.WATER) {
                player.getLevel().sendBlocks(new Player[]{player}, new Block[]{target.getLevelBlock(BlockLayer.WATERLOGGED)}, UpdateBlockPacket.FLAG_ALL_PRIORITY, BlockLayer.WATERLOGGED);
            }
        } else if (target.canBeActivated()) {
            int damageBefore = item.getDamage();
            if (target.onActivate(item, null)) {
                if (item.getDamage() > damageBefore && item.isTool() && item.getDamage() >= item.getMaxDurability()) {
                    this.addSoundToViewers(target, cn.nukkit.level.Sound.RANDOM_BREAK);
                    this.addParticle(new ItemBreakParticle(target, item));
                    item = new ItemBlock(Block.get(BlockID.AIR), 0, 0);
                }

                return item;
            }
        }

        Block hand;

        if (item.canBePlaced()) {
            hand = item.getBlock();
            hand.position(block);
        } else {
            return null;
        }

        if (!(block.canBeReplaced() || (hand instanceof BlockSlab && block instanceof BlockSlab && hand.getId() == block.getId()))) {
            return null;
        }

        if (target.canBeReplaced()) {
            Block b = item.getBlockUnsafe();
            if (b != null && target.getId() == b.getId() && target.getDamage() == b.getDamage()) {
                return item; // No need to sync item
            }

            block = target;
            hand.position(block);
        }


        if (!hand.canPassThrough() && hand.getBoundingBox() != null) {
            if (this.isBlockPlacementObstructed(hand.getBoundingBox(), player)) {
                return null;
            }

            if (player != null) {
                Vector3 diff = player.getNextPosition().subtract(player.getPosition());
                //if (diff.lengthSquared() > 0.00001) {
                AxisAlignedBB bb = player.getBoundingBox().getOffsetBoundingBox(diff.x, diff.y, diff.z);
                bb.expand(-0.01, -0.01, -0.01);
                bb.setMinY(bb.getMinY() + 0.05);
                if (hand.getBoundingBox().intersectsWith(bb)) {
                    return null;
                }

                //}
            }

            /*if (realCount > 0) {
                return null;
            }*/
        }

        if (player != null) {
            BlockPlaceEvent event = new BlockPlaceEvent(player, hand, block, target, item);
            if (player.getGamemode() == Player.ADVENTURE && !matchesAdventureBlock(item, "CanPlaceOn", target)) {
                event.setCancelled();
            }

            if (!player.isOp() && isInSpawnRadius(target)) {
                event.setCancelled();
            }

            if (this.isAllowDenyRestricted(hand.getId(), block, player)) {
                event.setCancelled();
            }

            this.server.getPluginManager().callEvent(event);
            if (event.isCancelled()) {
                return null;
            }

            if (server.mobsFromBlocks) {
                boolean canSpawnGolem = item.getId() == Item.JACK_O_LANTERN
                        || item.getBlockId() == BlockID.CARVED_PUMPKIN
                        || (player.protocol < ProtocolInfo.v1_4_0 && item.getId() == Item.PUMPKIN);
                if (canSpawnGolem) {
                    if (block.getSide(BlockFace.DOWN).getId() == Item.SNOW_BLOCK && block.getSide(BlockFace.DOWN, 2).getId() == Item.SNOW_BLOCK) {
                        block.getLevel().setBlock(target, Block.get(BlockID.AIR));
                        block.getLevel().setBlock(target.add(0, -1, 0), Block.get(BlockID.AIR));

                        Position spawnPos = target.add(0.5, -1, 0.5);

                        CreatureSpawnEvent ev = new CreatureSpawnEvent(EntitySnowGolem.NETWORK_ID, spawnPos, CreatureSpawnEvent.SpawnReason.BUILD_SNOWMAN, player);
                        server.getPluginManager().callEvent(ev);

                        if (ev.isCancelled()) {
                            return null;
                        }

                        Entity.createEntity("SnowGolem", spawnPos).spawnToAll();

                        if (!player.isCreative()) {
                            item.setCount(item.getCount() - 1);
                            player.getInventory().setItemInHand(item);
                        }
                        return null;
                    } else if (block.getSide(BlockFace.DOWN).getId() == Item.IRON_BLOCK && block.getSide(BlockFace.DOWN, 2).getId() == Item.IRON_BLOCK) {
                        block = block.getSide(BlockFace.DOWN);
                        Block first, second = null;
                        if ((first = block.getSide(BlockFace.EAST)).getId() == Item.IRON_BLOCK && (second = block.getSide(BlockFace.WEST)).getId() == Item.IRON_BLOCK) {
                            block.getLevel().setBlock(first, Block.get(BlockID.AIR));
                            block.getLevel().setBlock(second, Block.get(BlockID.AIR));
                        } else if ((first = block.getSide(BlockFace.NORTH)).getId() == Item.IRON_BLOCK && (second = block.getSide(BlockFace.SOUTH)).getId() == Item.IRON_BLOCK) {
                            block.getLevel().setBlock(first, Block.get(BlockID.AIR));
                            block.getLevel().setBlock(second, Block.get(BlockID.AIR));
                        }

                        if (second != null) {
                            block.getLevel().setBlock(block, Block.get(BlockID.AIR));
                            block.getLevel().setBlock(block.add(0, -1, 0), Block.get(BlockID.AIR));

                            Position spawnPos = block.add(0.5, -1, 0.5);

                            CreatureSpawnEvent ev = new CreatureSpawnEvent(EntityIronGolem.NETWORK_ID, spawnPos, CreatureSpawnEvent.SpawnReason.BUILD_IRONGOLEM, player);
                            server.getPluginManager().callEvent(ev);

                            if (ev.isCancelled()) {
                                return null;
                            }

                            Entity.createEntity("IronGolem", spawnPos).spawnToAll();

                            if (!player.isCreative()) {
                                item.setCount(item.getCount() - 1);
                                player.getInventory().setItemInHand(item);
                            }
                            return null;
                        }
                    }
                }
            }
        }

        if (hand.getWaterloggingType() == Block.WaterloggingType.NO_WATERLOGGING && hand.canBeFlowedInto() && (block instanceof BlockLiquid || block.getLevelBlock(BlockLayer.WATERLOGGED) instanceof BlockLiquid)) {
            return null;
        }

        boolean liquidMoved = false;
        if ((block instanceof BlockLiquid) && ((BlockLiquid) block).usesWaterLogging()) {
            liquidMoved = true;
            this.setBlock(block, BlockLayer.WATERLOGGED, block, false, false);
            this.setBlock(block, BlockLayer.NORMAL, Block.get(BlockID.AIR), false, false);
            this.scheduleUpdate(block, 1);
        }

        boolean placed;
        try (CreativePlacementDropGuard.Scope ignored =
                     CreativePlacementDropGuard.enter(this, player, hand)) {
            placed = hand.place(item, block, target, face, fx, fy, fz, player);
        }
        if (!placed) {
            if (liquidMoved) {
                this.setBlock(block, BlockLayer.NORMAL, block, false, false);
                this.setBlock(block, BlockLayer.WATERLOGGED, Block.get(BlockID.AIR), false, false);
            }
            return null;
        }

        if (player != null) {
            if (!player.isCreative()) {
                item.setCount(item.getCount() - 1);
            }
        }


        if (playSound) {
            Object2ObjectMap<GameVersion, ObjectList<Player>> players = Server.groupPlayersByGameVersion(this.getChunkPlayers(hand.getChunkX(), hand.getChunkZ()).values());
            for (GameVersion gameVersion : players.keySet()) {
                ObjectList<Player> targets = players.get(gameVersion);
                int soundData = placeSoundData(gameVersion, hand.getId(), hand.getDamage());
                this.addLevelSoundEvent(hand, LevelSoundEventPacket.SOUND_PLACE, soundData, targets.toArray(Player.EMPTY_ARRAY));
            }
        }

        if (item.getCount() <= 0) {
            item = new ItemBlock(Block.get(BlockID.AIR), 0, 0);
        }
        this.vibrationManager.callVibrationEvent(new VibrationEvent(player, hand.add(0.5, 0.5, 0.5), VibrationType.BLOCK_PLACE));
        return item;
    }

    public boolean isInSpawnRadius(Vector3 vector3) {
        return server.getSpawnRadius() > -1 && new Vector2(vector3.x, vector3.z).distance(new Vector2(this.getSpawnLocation().x, this.getSpawnLocation().z)) <= server.getSpawnRadius();
    }

    /**
     * 允许/拒绝方块是否禁止该玩家改动此位置的方块：标记方块自身只有管理员能放置或破坏，
     * 其余位置只看同列下方最高的标记，且标记只保护其上方区域。
     * <p>
     * Whether allow/deny markers forbid this player from changing the block at the given
     * position. The markers themselves are operator-only; elsewhere the highest marker in
     * the column below decides, and markers protect only the area above them.
     */
    boolean isAllowDenyRestricted(int blockId, Vector3 pos, Player player) {
        if (player == null || player.isOp()) {
            return false;
        }
        return blockId == BlockID.ALLOW || blockId == BlockID.DENY || this.isDenyProtected(pos, player);
    }

    /**
     * 该位置是否处于拒绝方块保护范围内：同列下方最高的标记是拒绝方块时受保护，
     * 允许方块解除该列保护，管理员不受限制。
     * <p>
     * Whether the position lies inside a deny block's protected area: the column is protected
     * when the highest marker below it is a deny block, an allow marker lifts the protection,
     * and operators are exempt.
     */
    public boolean isDenyProtected(Vector3 pos, Player player) {
        if (player == null || player.isOp()) {
            return false;
        }
        int x = pos.getFloorX();
        int z = pos.getFloorZ();
        BaseFullChunk chunk = this.getChunkIfLoaded(x >> 4, z >> 4);
        if (chunk == null) {
            return false;
        }
        int localX = x & 0xf;
        int localZ = z & 0xf;
        for (int y = pos.getFloorY() - 1; y >= this.getMinBlockY(); y--) {
            int id = chunk.getBlockId(localX, y, localZ);
            if (id == BlockID.ALLOW) {
                return false;
            }
            if (id == BlockID.DENY) {
                return true;
            }
        }
        return false;
    }

    public Entity getEntity(long entityId) {
        return this.entities.get(entityId);
    }

    public Entity[] getEntities() {
        return entities.values().toArray(new Entity[0]);
    }

    /**
     * Checks whether an entity stands in the way of a block that would fill the given box.
     * Arrows, dropped items, spectators, entities without collision and the placing player never block a placement.
     *
     * @param bb     the box the placed block would fill
     * @param player the player placing the block, or {@code null}
     * @return {@code true} when at least one entity blocks the placement
     */
    public boolean isBlockPlacementObstructed(AxisAlignedBB bb, @Nullable Player player) {
        for (Entity e : CollisionHelper.getCollidingEntities(this, bb)) {
            if (e == player || e instanceof EntityArrow || e instanceof EntityItem || (e instanceof Player && ((Player) e).isSpectator()) || !e.canCollide()) {
                continue;
            }
            return true;
        }
        return false;
    }

    /**
     * @deprecated Use {@link CollisionHelper#getCollidingEntities(Level, AxisAlignedBB)}
     * @see CollisionHelper#getCollidingEntities(Level, AxisAlignedBB)
     */
    @Deprecated
    public Entity[] getCollidingEntities(AxisAlignedBB bb) {
        return this.getCollidingEntities(bb, null);
    }

    /**
     * @deprecated Use {@link CollisionHelper#getCollidingEntities(Level, AxisAlignedBB, Entity)}
     * @see CollisionHelper#getCollidingEntities(Level, AxisAlignedBB, Entity)
     */
    @Deprecated
    public Entity[] getCollidingEntities(AxisAlignedBB boundingBox, Entity entity) {
        return CollisionHelper.getCollidingEntities(this, boundingBox, entity).toArray(EMPTY_ENTITY_ARR);
    }

    public Entity[] getNearbyEntities(AxisAlignedBB bb) {
        return this.getNearbyEntities(bb, null);
    }

    private static final Entity[] EMPTY_ENTITY_ARR = new Entity[0];
    // ThreadLocal：并行世界线程并发做附近实体查询，共享静态缓冲会互相覆写
    private static final ThreadLocal<Entity[]> ENTITY_BUFFER = ThreadLocal.withInitial(() -> new Entity[512]);

    private static Iterator<Entity> entityScanIterator(Map<Long, Entity> entities) {
        Iterator<Entity> iterator = BaseFullChunk.nativeEntityScanIterator(entities);
        if (iterator != null) return iterator;
        if (entities instanceof EntityPresenceIndex index && !index.hasAnyEntities()) {
            return Collections.emptyIterator();
        }
        return entities.values().iterator();
    }

    public Entity[] getNearbyEntities(AxisAlignedBB bb, Entity entity, boolean loadChunks) {
        return getNearbyEntities(bb, entity, loadChunks, false);
    }

    public Entity[] getNearbyEntities(AxisAlignedBB bb, Entity entity) {
        return getNearbyEntities(bb, entity, false, false);
    }

    public Entity[] getNearbyEntities(AxisAlignedBB bb, Entity entity, boolean loadChunks, boolean isAiMob) {
        if (!isAiMob) {
            int index = 0;
            int minX = NukkitMath.floorDouble((bb.getMinX() - 2) * 0.0625);
            int maxX = NukkitMath.floorDouble((bb.getMaxX() + 2) * 0.0625);
            int minZ = NukkitMath.floorDouble((bb.getMinZ() - 2) * 0.0625);
            int maxZ = NukkitMath.floorDouble((bb.getMaxZ() + 2) * 0.0625);
            ArrayList<Entity> overflow = null;
            Entity[] buffer = ENTITY_BUFFER.get();
            try {
                for (int x = minX; x <= maxX; ++x) {
                    for (int z = minZ; z <= maxZ; ++z) {
                        Iterator<Entity> entities = entityScanIterator(this.getChunkEntities(x, z, loadChunks));
                        while (entities.hasNext()) {
                            Entity ent = entities.next();
                            if (ent != entity && ent.boundingBox.intersectsWith(bb)) {
                                if (index < buffer.length) {
                                    buffer[index] = ent;
                                } else {
                                    if (overflow == null) overflow = new ArrayList<>(1024);
                                    overflow.add(ent);
                                }
                                index++;
                            }
                        }
                    }
                }
                if (index == 0) return EMPTY_ENTITY_ARR;
                Entity[] copy;
                if (overflow == null) {
                    copy = Arrays.copyOfRange(buffer, 0, index);
                } else {
                    copy = new Entity[buffer.length + overflow.size()];
                    System.arraycopy(buffer, 0, copy, 0, buffer.length);
                    for (int i = 0; i < overflow.size(); i++) {
                        copy[buffer.length + i] = overflow.get(i);
                    }
                }
                return copy;
            } finally {
                // Clear the used prefix on overflow and on exceptional traversal too.
                // Otherwise the scratch buffer keeps Entity -> Level graphs alive.
                Arrays.fill(buffer, 0, Math.min(index, buffer.length), null);
            }
        } else {
            if (entity == null || entity.getLevel() != this) {
                return new Entity[]{};
            }
            long chunkHash = chunkHash(((int) entity.x) >> 4, ((int) entity.z) >> 4);
            Object cached = this.nearbyEntitiesCache.getIfPresent(entity.getId());
            if (entityNearbyCacheDirty.getIfPresent(chunkHash) == null && cached instanceof Entity[] entities) {
                return entities;
            }
            // Entering breeding (or another full query) needs non-player candidates.
            Entity[] entities = this.getNearbyEntities(bb, entity, loadChunks);
            this.nearbyEntitiesCache.put(entity.getId(), entities);
            entityNearbyCacheDirty.invalidate(chunkHash);
            return entities;
        }
    }

    /**
     * Cached candidates for native walking animals with a player-only target predicate.
     * Uses resident entities in legacy traversal order. A null result requests the full query.
     */
    public NearbyPlayerTargets getNearbyPlayerTargets(AxisAlignedBB bb, Entity entity) {
        if (entity.getLevel() != this) return NearbyPlayerTargets.EMPTY;
        Long id = entity.getId();
        Object cached = this.nearbyEntitiesCache.getIfPresent(id);
        // Keep using the full entry if a breeding or extension query populated it.
        if (cached instanceof Entity[]) return null;
        Long chunkHash = chunkHash(((int) entity.x) >> 4, ((int) entity.z) >> 4);
        if (entityNearbyCacheDirty.getIfPresent(chunkHash) == null && cached instanceof NearbyPlayerTargets players) {
            return players;
        }

        int minX = NukkitMath.floorDouble((bb.getMinX() - 2) * 0.0625);
        int maxX = NukkitMath.floorDouble((bb.getMaxX() + 2) * 0.0625);
        int minZ = NukkitMath.floorDouble((bb.getMinZ() - 2) * 0.0625);
        int maxZ = NukkitMath.floorDouble((bb.getMaxZ() + 2) * 0.0625);
        Player first = null;
        ArrayList<Player> found = null;
        for (int x = minX; x <= maxX; ++x) {
            for (int z = minZ; z <= maxZ; ++z) {
                Map<Long, Entity> chunkEntities = this.getChunkEntities(x, z, false);
                if (!(chunkEntities instanceof EntityPresenceIndex indexed)) {
                    if (chunkEntities.isEmpty()) continue;
                    return null;
                }
                List<Player> players = indexed.playersInIterationOrder();
                if (players == null) return null;
                for (int i = 0; i < players.size(); i++) {
                    Player player = players.get(i);
                    if (player.boundingBox.intersectsWith(bb)) {
                        // A custom player's callbacks can change the animal's targeting mode.
                        if (player.getClass() != Player.class) return null;
                        if (first == null) {
                            first = player;
                        } else {
                            if (found == null) {
                                found = new ArrayList<>(4);
                                found.add(first);
                            }
                            found.add(player);
                        }
                    }
                }
            }
        }
        NearbyPlayerTargets players = first == null ? NearbyPlayerTargets.EMPTY
                : new NearbyPlayerTargets(found == null ? List.of(first) : found);
        this.nearbyEntitiesCache.put(id, players);
        entityNearbyCacheDirty.invalidate(chunkHash);
        return players;
    }

    public void setDirtyNearby(Entity entity) {
        if (entity == null || entity.getLevel() != this) return;
        long chunkKey = chunkHash(((int) entity.x) >> 4, ((int) entity.z) >> 4);
        entityNearbyCacheDirty.put(chunkKey, true);
    }

    /**
     * 检查世界中是否有已登记的可骑乘实体，不检查存活状态或距离。
     * <p>
     * Checks for registered rideables in this level regardless of health or distance.
     */
    public boolean hasRideableEntities() {
        return this.rideableEntityCount.get() > 0;
    }

    /**
     * 骑乘检测专用查询：与 bb 相交的存活 EntityRideable。
     * <p>
     * Rideable proximity probe for the entity base tick. Deliberately bypasses
     * {@link #nearbyEntitiesCache}: that cache is keyed by entity id and serves the
     * per-entity-constant target-search box, while this probe uses a tiny grown box —
     * sharing the entries used to evict each other every tick. The live rideable
     * count check makes the common no-rideables case O(1).
     */
    public Entity[] getNearbyRideables(AxisAlignedBB bb, Entity entity) {
        if (this.rideableEntityCount.get() <= 0) {
            return EMPTY_ENTITY_ARR;
        }
        int minX = NukkitMath.floorDouble((bb.getMinX() - 2) * 0.0625);
        int maxX = NukkitMath.floorDouble((bb.getMaxX() + 2) * 0.0625);
        int minZ = NukkitMath.floorDouble((bb.getMinZ() - 2) * 0.0625);
        int maxZ = NukkitMath.floorDouble((bb.getMaxZ() + 2) * 0.0625);
        Entity[] result = EMPTY_ENTITY_ARR;
        int count = 0;
        for (int x = minX; x <= maxX; ++x) {
            for (int z = minZ; z <= maxZ; ++z) {
                Iterator<Entity> entities = BaseFullChunk.rideableCandidates(this.getChunkEntities(x, z, false));
                while (entities.hasNext()) {
                    Entity ent = entities.next();
                    if (ent != entity && ent instanceof EntityRideable && !ent.closed && ent.isAlive()
                            && ent.boundingBox.intersectsWith(bb)) {
                        if (count == result.length) {
                            result = count == 0 ? new Entity[2] : Arrays.copyOf(result, result.length * 2);
                        }
                        result[count++] = ent;
                    }
                }
            }
        }
        return count == result.length ? result : Arrays.copyOf(result, count);
    }

    @NonComputationAtomic
    public Map<Long, BlockEntity> getBlockEntities() {
        return blockEntities;
    }

    public BlockEntity getBlockEntityById(long blockEntityId) {
        return this.blockEntities.get(blockEntityId);
    }

    @NonComputationAtomic
    public Map<Long, Player> getPlayers() {
        return players;
    }

    public Map<Integer, ChunkLoader> getLoaders() {
        return loaders;
    }

    public BlockEntity getBlockEntity(Vector3 pos) {
        return this.getBlockEntity(null, pos);
    }

    public BlockEntity getBlockEntity(BlockVector3 pos) {
        return this.getBlockEntity(null, pos.asVector3());
    }

    public BlockEntity getBlockEntity(FullChunk chunk, Vector3 pos) {
        int by = pos.getFloorY();
        if (!isYInRange(by)) {
            return null;
        }

        int cx = (int) pos.x >> 4;
        int cz = (int) pos.z >> 4;
        if (chunk == null || cx != chunk.getX() || cz != chunk.getZ()) {
            chunk = this.getChunk(cx, cz, false);
        }

        if (chunk != null) {
            return chunk.getTile((int) pos.x & 0x0f, by, (int) pos.z & 0x0f);
        }

        return null;
    }

    public BlockEntity getBlockEntityIfLoaded(Vector3 pos) {
        return this.getBlockEntityIfLoaded(null, pos);
    }

    /**
     * 如果指定位置的区块已加载，则获取该位置的方块实体。
     * If the chunk at the specified position is loaded, retrieve the block entity at that position.
     *
     * @param chunk 要检查的区块，如果为 null 则尝试从世界中获取。
     *              The chunk to check. If it is null, attempt to retrieve it from the world.
     * @param pos   方块实体所在的位置。
     *              The position where the block entity is located.
     * @return 如果区块已加载且存在方块实体，则返回该方块实体；否则返回 null。
     *         If the chunk is loaded and there is a block entity, return the block entity; otherwise, return null.
     */
    public BlockEntity getBlockEntityIfLoaded(FullChunk chunk, Vector3 pos) {
        int by = pos.getFloorY();
        if (!isYInRange(by)) {
            return null;
        }

        int cx = (int) pos.x >> 4;
        int cz = (int) pos.z >> 4;
        if (chunk == null || cx != chunk.getX() || cz != chunk.getZ()) {
            chunk = this.getChunkIfLoaded(cx, cz);
        }

        if (chunk != null) {
            return chunk.getTile((int) pos.x & 0x0f, by, (int) pos.z & 0x0f);
        }

        return null;
    }

    public Map<Long, Entity> getChunkEntities(int X, int Z) {
        return getChunkEntities(X, Z, true);
    }

    public Map<Long, Entity> getChunkEntities(int X, int Z, boolean loadChunks) {
        FullChunk chunk = loadChunks ? this.getChunk(X, Z) : this.getChunkIfLoaded(X, Z);
        return chunk != null ? chunk.getEntities() : Collections.emptyMap();
    }

    public Map<Long, BlockEntity> getChunkBlockEntities(int X, int Z) {
        FullChunk chunk;
        return (chunk = this.getChunk(X, Z)) != null ? chunk.getBlockEntities() : Collections.emptyMap();
    }

    @Override
    public int getBlockIdAt(int x, int y, int z) {
        return getBlockIdAt(x, y, z, 0);
    }

    @Override
    public int getBlockIdAt(int x, int y, int z, int layer) {
        if (y < this.getMinBlockY() || y > this.getMaxBlockY()) {
            return 0;
        }

        return this.getChunk(x >> 4, z >> 4, true).getBlockId(x & 0x0f, y, z & 0x0f, layer);
    }

    public int getBlockIdAt(FullChunk chunk, int x, int y, int z) {
        return this.getBlockIdAt(chunk, x, y, z, 0);
    }

    public int getBlockIdAt(FullChunk chunk, int x, int y, int z, BlockLayer layer) {
        return this.getBlockIdAt(chunk, x, y, z, layer.ordinal());
    }

    public int getBlockIdAt(FullChunk chunk, int x, int y, int z, int layer) {
        if (y < this.getMinBlockY() || y > this.getMaxBlockY()) {
            return 0;
        }

        int cx = x >> 4;
        int cz = z >> 4;
        if (chunk == null || cx != chunk.getX() || cz != chunk.getZ()) {
            chunk = this.getChunk(x >> 4, z >> 4, true);
        }
        return chunk.getBlockId(x & 0x0f, y, z & 0x0f, layer);
    }

    @Override
    public void setBlockIdAt(int x, int y, int z, int id) {
        this.setBlockIdAt(x, y, z, 0, id);
    }

    @Override
    public void setBlockIdAt(int x, int y, int z, int layer, int id) {
        if (y < this.getMinBlockY() || y > this.getMaxBlockY()) {
            return;
        }

        BaseFullChunk chunk = this.getChunk(x >> 4, z >> 4, true);
        temporalVector.setComponents(x, y, z);
        Block previous = previousBlockForViewers(temporalVector, layer);
        BlockStateSnapshot snapshot = previousSnapshot(chunk, previous);
        chunk.setBlockId(x & 0x0f, y, z & 0x0f, layer, id & Block.ID_MASK);
        retainClientBlock(chunk, previous, snapshot);
        addBlockChange(x, y, z);
        for (ChunkLoader loader : this.getChunkLoaders(x >> 4, z >> 4)) {
            loader.onBlockChanged(temporalVector);
        }
    }

    @Override
    public void setBlockAt(int x, int y, int z, int id, int data) {
        this.setBlockAtLayer(x, y, z, 0, id, data);
    }

    @Override
    public boolean setBlockAtLayer(int x, int y, int z, int layer, int id, int data) {
        if (y < this.getMinBlockY() || y > this.getMaxBlockY()) {
            return false;
        }

        BaseFullChunk chunk = this.getChunk(x >> 4, z >> 4, true);
        temporalVector.setComponents(x, y, z);
        Block previous = previousBlockForViewers(temporalVector, layer);
        BlockStateSnapshot snapshot = previousSnapshot(chunk, previous);
        boolean changed = chunk.setBlockAtLayer(x & 0x0f, y, z & 0x0f, layer, id & Block.ID_MASK, data & Block.DATA_MASK);
        if (!changed) {
            return false;
        }

        retainClientBlock(chunk, previous, snapshot);
        addBlockChange(x, y, z);
        for (ChunkLoader loader : this.getChunkLoaders(x >> 4, z >> 4)) {
            loader.onBlockChanged(temporalVector);
        }
        return changed;
    }

    public int getBlockExtraDataAt(int x, int y, int z) {
        if (y < this.getMinBlockY() || y > this.getMaxBlockY()) {
            return 0;
        }

        return this.getChunk(x >> 4, z >> 4, true).getBlockExtraData(x & 0x0f, y, z & 0x0f);
    }

    public void setBlockExtraDataAt(int x, int y, int z, int id, int data) {
        if (y < this.getMinBlockY() || y > this.getMaxBlockY()) {
            return;
        }

        this.getChunk(x >> 4, z >> 4, true).setBlockExtraData(x & 0x0f, y, z & 0x0f, (data << 8) | id);

        this.sendBlockExtraData(x, y, z, id, data);
    }

    @Override
    public int getBlockDataAt(int x, int y, int z) {
        return this.getBlockDataAt(x, y, z, 0);
    }

    @Override
    public int getBlockDataAt(int x, int y, int z, int layer) {
        if (y < this.getMinBlockY() || y > this.getMaxBlockY()) {
            return 0;
        }

        return this.getChunk(x >> 4, z >> 4, true).getBlockData(x & 0x0f, y, z & 0x0f, layer);
    }

    @Override
    public void setBlockDataAt(int x, int y, int z, int data) {
        this.setBlockDataAt(x, y, z, 0, data);
    }

    @Override
    public void setBlockDataAt(int x, int y, int z, int layer, int data) {
        if (y < this.getMinBlockY() || y > this.getMaxBlockY()) {
            return;
        }

        BaseFullChunk chunk = this.getChunk(x >> 4, z >> 4, true);
        temporalVector.setComponents(x, y, z);
        Block previous = previousBlockForViewers(temporalVector, layer);
        BlockStateSnapshot snapshot = previousSnapshot(chunk, previous);
        chunk.setBlockData(x & 0x0f, y, z & 0x0f, layer, data & Block.DATA_MASK);
        retainClientBlock(chunk, previous, snapshot);
        addBlockChange(x, y, z);
        for (ChunkLoader loader : this.getChunkLoaders(x >> 4, z >> 4)) {
            loader.onBlockChanged(temporalVector);
        }
    }

    public synchronized int getBlockSkyLightAt(int x, int y, int z) {
        if (y < this.getMinBlockY() || y > this.getMaxBlockY()) {
            return 0;
        }

        return this.getChunk(x >> 4, z >> 4, true).getBlockSkyLight(x & 0x0f, y, z & 0x0f);
    }

    public synchronized void setBlockSkyLightAt(int x, int y, int z, int level) {
        if (y < this.getMinBlockY() || y > this.getMaxBlockY()) {
            return;
        }

        this.getChunk(x >> 4, z >> 4, true).setBlockSkyLight(x & 0x0f, y, z & 0x0f, level & 0x0f);
    }

    public synchronized int getBlockLightAt(int x, int y, int z) {
        if (y < this.getMinBlockY() || y > this.getMaxBlockY()) {
            return 0;
        }

        BaseFullChunk chunk = this.getChunkIfLoaded(x >> 4, z >> 4);
        return chunk == null ? 0 : chunk.getBlockLight(x & 0x0f, y, z & 0x0f);
    }

    public synchronized void setBlockLightAt(int x, int y, int z, int level) {
        if (y < this.getMinBlockY() || y > this.getMaxBlockY()) {
            return;
        }

        BaseFullChunk c = this.getChunkIfLoaded(x >> 4, z >> 4);
        if (null != c) {
            c.setBlockLight(x & 0x0f, y, z & 0x0f, level & 0x0f);
        }
    }

    /** 读取地表群系。<p>Returns the surface biome of the column. */
    public int getBiomeId(int x, int z) {
        return this.getChunk(x >> 4, z >> 4, true).getBiomeId(x & 0x0f, z & 0x0f);
    }

    public int getBiomeId(int x, int y, int z) {
        return this.getChunk(x >> 4, z >> 4, true).getBiomeId(x & 15, y, z & 15);
    }

    public int getBiomeId(Vector3 position) {
        return getBiomeId(position.getFloorX(), position.getFloorY(), position.getFloorZ());
    }

    /** 二维存档仍写入整列。<p>2D formats still update the entire column. */
    public void setBiomeId(int x, int y, int z, int biomeId) {
        this.getChunk(x >> 4, z >> 4, true).setBiomeId(x & 15, y, z & 15, biomeId & 0xff);
    }

    /** 覆盖整列，包括洞穴。<p>Replaces the full column, including caves. */
    public void setBiomeId(int x, int z, int biomeId) {
        this.getChunk(x >> 4, z >> 4, true).setBiomeId(x & 0x0f, z & 0x0f, biomeId & 0xff);
    }

    public void setBiomeId(int x, int z, byte biomeId) {
        this.getChunk(x >> 4, z >> 4, true).setBiomeId(x & 0x0f, z & 0x0f, biomeId & 0xff);
    }

    public int getHeightMap(int x, int z) {
        return this.getChunk(x >> 4, z >> 4, true).getHeightMap(x & 0x0f, z & 0x0f);
    }

    public void setHeightMap(int x, int z, int value) {
        this.getChunk(x >> 4, z >> 4, true).setHeightMap(x & 0x0f, z & 0x0f, value);
    }

    public int getBiomeColor(int x, int z) {
        return this.getChunk(x >> 4, z >> 4, true).getBiomeColor(x & 0x0f, z & 0x0f);
    }

    public void setBiomeColor(int x, int z, int R, int G, int B) {
        this.getChunk(x >> 4, z >> 4, true).setBiomeColor(x & 0x0f, z & 0x0f, R, G, B);
    }

    public Map<Long, ? extends FullChunk> getChunks() {
        return this.requireProvider().getLoadedChunks();
    }

    /** Loaded count without copying chunk values; zero after close. */
    public int getLoadedChunkCount() {
        LevelProvider levelProvider = this.provider;
        return levelProvider == null ? 0 : levelProvider.getLoadedChunkCount();
    }

    @Override
    public BaseFullChunk getChunk(int chunkX, int chunkZ) {
        return this.getChunk(chunkX, chunkZ, false);
    }

    public BaseFullChunk getChunk(int chunkX, int chunkZ, boolean create) {
        long index = Level.chunkHash(chunkX, chunkZ);
        BaseFullChunk chunk = this.requireProvider().getLoadedChunk(index);
        if (chunk == null) {
            chunk = this.forceLoadChunk(index, chunkX, chunkZ, create);
        } else if (this.isOwnThread()) {
            // Provider-direct loads bypass mounting. Do not reinitialize entities or fire ChunkLoadEvent.
            // provider 直载绕过挂载流程，不重复初始化实体或触发 ChunkLoadEvent。
            this.replayDeferredChunkWork(chunk);
        }
        return chunk;
    }

    private void replayDeferredChunkWork(BaseFullChunk chunk) {
        chunk.replayDeferredBlockUpdates();
        if (!chunk.takeStructureResumeRequest()) return;
        if (chunk.isStructureLightPending()) {
            this.queueRestoredLight(chunk.getIndex(), this.getCurrentTick());
        }
        if (!chunk.getPendingStructures().isEmpty()) {
            Generator generator = this.getGenerator();
            if (generator != null) generator.resumeStructures(chunk);
        }
    }

    private void queueRestoredLight(long index, long dueTick) {
        if (this.restoredStructureLights == null) this.restoredStructureLights = new Long2LongLinkedOpenHashMap();
        this.restoredStructureLights.put(index, dueTick);
    }

    void resumeStructureLights() {
        if (this.restoredStructureLights == null) return;
        long now = this.getCurrentTick();
        int batch = Math.min(this.restoredStructureLights.size(), PopulatorJigsawStructure.RELIGHT_BATCH_SIZE);
        for (int i = 0; i < batch; i++) {
            long index = this.restoredStructureLights.firstLongKey();
            long dueTick = this.restoredStructureLights.removeFirstLong();
            int x = getHashX(index);
            int z = getHashZ(index);
            BaseFullChunk chunk = this.getChunkIfLoaded(x, z);
            if (chunk == null || !chunk.isStructureLightPending()) continue;
            if (now < dueTick || this.plainLightTasks().contains(index) || this.isStructureLightAreaBusy(x, z)) {
                this.restoredStructureLights.put(index, dueTick);
                continue;
            }
            // 重启后光源可能还在磁盘上的相邻区块中，只读取已存在的列。
            // After a restart neighbouring emitters may still be on disk. Never generate new terrain here.
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) this.getChunk(x + dx, z + dz, false);
            }
            boolean submitted = this.tryScheduleStructureRelight(x, z, chunk, success -> {
                if (!success && this.provider != null) {
                    this.queueRestoredLight(index, this.getCurrentTick() + RESTORED_LIGHT_RETRY_TICKS);
                }
            });
            if (!submitted) this.queueRestoredLight(index, now + RESTORED_LIGHT_RETRY_TICKS);
        }
        if (this.restoredStructureLights.isEmpty()) this.restoredStructureLights = null;
    }

    @Nullable
    public BaseFullChunk getChunkIfLoaded(int chunkX, int chunkZ) {
        return this.requireProvider().getLoadedChunk(Level.chunkHash(chunkX, chunkZ));
    }

    private BaseFullChunk getLoadedChunkForTick(int chunkX, int chunkZ) {
        BaseFullChunk chunk = this.getChunkIfLoaded(chunkX, chunkZ);
        if (chunk != null && this.isOwnThread()) {
            this.replayDeferredChunkWork(chunk);
        }
        return chunk;
    }

    public void generateChunkCallback(int x, int z, BaseFullChunk chunk) {
        generateChunkCallback(x, z, chunk, true);
    }

    /**
     * 生成任务完成回调入口：并行世界投递到其世界线程执行，否则调用线程直调。
     * Entry point for generation-task completion, hopped to the level thread when parallel-ticked.
     */
    public void handleGenerationCallback(int x, int z, BaseFullChunk chunk, boolean isPopulated) {
        // 保留插件覆写的三参数入口。Preserve virtual dispatch to legacy generation hooks.
        if (isPopulated) {
            runGenerationCallbacks(() -> this.generateChunkCallback(x, z, chunk));
        } else {
            runGenerationCallbacks(() -> this.generateChunkCallback(x, z, chunk, false));
        }
    }

    /**
     * 多个生成回调须捆绑为单任务投递：逐个投递时世界线程可在邻居回调与中心回调之间
     * 插入完整 tick，丢失 master 同线程连续执行的序列原子性（setChunk 不合并方块数据，
     * 区块可被整块替换）。单个回调等价 {@link #handleGenerationCallback}。
     * <p>
     * Multiple generation callbacks must be bundled into one scheduled task: offered
     * one by one, the level thread can run a full tick between the neighbour and center
     * callbacks, losing master's same-thread sequence atomicity (setChunk does not merge
     * block data; a chunk can be replaced wholesale). A single callback is equivalent to
     * {@link #handleGenerationCallback}.
     */
    public void runGenerationCallbacks(Runnable callbacks) {
        if (!this.isParallelTickEnabled()) {
            callbacks.run();
            return;
        }
        try {
            this.scheduleSyncTask(callbacks);
        } catch (RejectedExecutionException full) {
            // 丢弃回调会泄漏填充锁和在途计数。
            // Dropping completion would leak population locks and in-flight counts.
            this.server.getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE,
                    () -> this.runGenerationCallbacks(callbacks), 1);
        }
    }

    public final void generateChunkCallback(final int x, final int z, BaseFullChunk chunk, final boolean isPopulated) {
        this.generateChunkCallback(x, z, chunk, isPopulated, false);
    }

    /**
     * 挂载只重算过光照的副本，回报是否真正挂载。地形没有变化，因此不重算连接位，也不要求玩家重新接收该列。
     * <p>
     * Mounts a copy whose light alone was recomputed and reports whether it was mounted. The terrain is
     * unchanged, so connections stay valid and players do not have to receive the column again.
     */
    public boolean tryGenerateChunkCallback(int x, int z, BaseFullChunk chunk) {
        this.providerLock.readLock().lock();
        try {
            LevelProvider levelProvider = this.getProvider();
            if (levelProvider == null) {
                return false;
            }
            chunk.setProvider(levelProvider);
            this.mountChunk(x, z, chunk, false, true);
            return true;
        } finally {
            this.providerLock.readLock().unlock();
        }
    }

    private void generateChunkCallback(final int x, final int z, BaseFullChunk chunk,
                                          final boolean isPopulated, boolean lightRecoveryCompleted) {
        this.providerLock.readLock().lock();
        try {
            LevelProvider levelProvider = this.getProvider();
            if (levelProvider == null) {
                return;
            }
            long index = Level.chunkHash(x, z);
            // 生成/population 经 chunk.setBlock 与 level.setBlockAt 直写，不触发方块更新，
            // 连接/角落位从未计算；挂上迁移标志，交给挂载/发送路径按邻居补算
            // Generation/population writes via chunk.setBlock and level.setBlockAt, bypassing
            // block updates, so connection/corner bits were never computed; flag the chunk for
            // the mount/send paths to recompute them from neighbours
            chunk.setNeedsLegacyConnectionFix(true);
            if (lightRecoveryCompleted || (this.chunkPopulationQueue.containsKey(index)
                    && !this.chunkLightRetries.containsKey(index))) {
                FullChunk oldChunk = this.getChunk(x, z, false);
                this.releaseChunkPopulationLocks(x, z);
                this.chunkPopulationQueue.remove(index);
                if (lightRecoveryCompleted) {
                    this.chunkLightRetries.remove(index);
                }
                chunk.setProvider(levelProvider);
                this.setChunk(x, z, chunk, false);
                chunk = this.getChunk(x, z, false);
                if (chunk != null && (oldChunk == null || !isPopulated) && chunk.isPopulated() && chunk.getProvider() != null) {
                    if (this.enderDragonFight != null) {
                        this.enderDragonFight.beforeChunkPopulateEvent(chunk);
                    }
                    this.server.getPluginManager().callEvent(new ChunkPopulateEvent(chunk));

                    for (ChunkLoader loader : this.getChunkLoaders(x, z)) {
                        loader.onChunkPopulated(chunk);
                    }

                    // population 完成才放行邻居的四邻门控：唤醒仍带迁移标志的邻居重试
                    // Population completion unblocks neighbours' four-neighbour gating: wake flagged neighbours to retry
                    this.retryLegacyConnectionFixForNeighbours(x, z);
                }
            } else if (this.chunkGenerationQueue.containsKey(index) || this.chunkPopulationLock.containsKey(index)) {
                this.chunkGenerationQueue.remove(index);
                chunk.setProvider(levelProvider);
                this.setChunk(x, z, chunk, false);
            } else {
                chunk.setProvider(levelProvider);
                this.setChunk(x, z, chunk, false);
            }
        } finally {
            this.providerLock.readLock().unlock();
        }
    }

    @Override
    public void setChunk(int chunkX, int chunkZ) {
        this.setChunk(chunkX, chunkZ, null);
    }

    @Override
    public void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk) {
        this.setChunk(chunkX, chunkZ, chunk, true);
    }

    public void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk, boolean unload) {
        this.mountChunk(chunkX, chunkZ, chunk, unload, false);
    }

    /**
     * @param relit 与被替换的区块相比是否只有光照不同 / whether the chunk differs from the one it replaces only in its light
     */
    void mountChunk(int chunkX, int chunkZ, BaseFullChunk chunk, boolean unload, boolean relit) {
        if (chunk == null) {
            return;
        }

        long index = Level.chunkHash(chunkX, chunkZ);
        // 区块对象即将被替换,任何 in-flight 异步读取结果都已过期,挂载时须丢弃
        // The chunk object is about to be replaced; any in-flight async read result is now stale and must be dropped on mount
        this.invalidatePendingChunkLoad(index);
        BaseFullChunk oldChunk = this.getChunk(chunkX, chunkZ, false);

        if (oldChunk != chunk) {
            if (unload && oldChunk != null) {
                this.unloadChunk(chunkX, chunkZ, false, false);
            } else if (oldChunk != null) {
                migrateChunkEntities(oldChunk, chunk);
            }
            this.requireProvider().setChunk(chunkX, chunkZ, chunk);
        }

        chunk.setChanged();

        if (!this.isChunkInUse(index)) {
            this.unloadChunkRequest(chunkX, chunkZ);
        } else {
            for (ChunkLoader loader : this.getChunkLoaders(chunkX, chunkZ)) {
                if (relit) {
                    loader.onChunkRelit(chunk);
                } else {
                    loader.onChunkChanged(chunk);
                }
            }
        }
    }

    private static void migrateChunkEntities(BaseFullChunk oldChunk, BaseFullChunk chunk) {
        for (Entity entity : new ArrayList<>(oldChunk.getEntities().values())) {
            chunk.addEntity(entity);
            oldChunk.removeEntity(entity);
            entity.chunk = chunk;
        }

        // 迁移时 PDC 随方块实体转移，旧区块无需创建替代实体。
        // The PDC moves with its block entity, so the old chunk needs no replacement.
        for (BlockEntity blockEntity : new ArrayList<>(oldChunk.getBlockEntities().values())) {
            chunk.addBlockEntity(blockEntity);
            oldChunk.detachBlockEntity(blockEntity);
            blockEntity.chunk = chunk;
        }
    }

    public int getHighestBlockAt(int x, int z) {
        return this.getHighestBlockAt(x, z, true);
    }

    public int getHighestBlockAt(int x, int z, boolean cache) {
        return this.getChunk(x >> 4, z >> 4, true).getHighestBlockAt(x & 0x0f, z & 0x0f, cache);
    }

    public BlockColor getMapColorAt(int x, int z) {
        BlockColor color = BlockColor.VOID_BLOCK_COLOR;

        Block block = getMapColoredBlockAt(x, z);
        if (block == null) {
            return color;
        }
        if (block instanceof BlockGlass) {
            color = this.getGrassColorAt(x, z);
        } else {
            color = new BlockColor(block.getColor().getARGB(), true);
        }

        //在z轴存在高度差的地方，颜色变深或变浅
        Block nzy = getMapColoredBlockAt(x, z - 1);
        if (nzy == null) {
            return color;
        }
        if (nzy.getFloorY() > block.getFloorY()) {
            color = darker(color, 0.875 - Math.min(5, nzy.getFloorY() - block.getFloorY()) * 0.05);
        } else if (nzy.getFloorY() < block.getFloorY()) {
            color = brighter(color, 0.875 - Math.min(5, block.getFloorY() - nzy.getFloorY()) * 0.05);
        }

        double deltaY = block.y - 128;
        if (deltaY > 0) {
            color = brighter(color, 1 - deltaY / (192 * 3));
        } else if (deltaY < 0) {
            color = darker(color, 1 - (-deltaY) / (192 * 3));
        }

        if ((block.getSide(BlockFace.UP) instanceof BlockWater || block.getSideAtLayer(BlockLayer.WATERLOGGED, BlockFace.UP) instanceof BlockWater)) {
            int r1 = color.getRed();
            int g1 = color.getGreen();
            int b1 = color.getBlue();
            BlockColor waterBlockColor = this.getWaterColorAt(x, z);
            //在水下
            if (block.y < 62) {
                //海平面为62格。离海平面越远颜色越接近海洋颜色
                double depth = 62 - block.y;
                if (depth > 32) return waterBlockColor;
                b1 = waterBlockColor.getBlue();
                double radio = Math.max(0.5, depth / 96.0);
                r1 += (waterBlockColor.getRed() - r1) * radio;
                g1 += (waterBlockColor.getGreen() - g1) * radio;
            } else {
                //湖泊 or 河流
                b1 = waterBlockColor.getBlue();
                r1 += (waterBlockColor.getRed() - r1) * 0.5;
                g1 += (waterBlockColor.getGreen() - g1) * 0.5;
            }
            color = new BlockColor(r1, g1, b1);
        }

        return color;
    }

    protected BlockColor brighter(BlockColor source, double factor) {
        int r = source.getRed();
        int g = source.getGreen();
        int b = source.getBlue();
        int alpha = source.getAlpha();

        int i = (int) (1.0 / (1.0 - factor));
        if (r == 0 && g == 0 && b == 0) {
            return new BlockColor(i, i, i, alpha);
        }
        if (r > 0 && r < i) r = i;
        if (g > 0 && g < i) g = i;
        if (b > 0 && b < i) b = i;

        return new BlockColor(Math.min((int) (r / factor), 255),
                Math.min((int) (g / factor), 255),
                Math.min((int) (b / factor), 255),
                alpha);
    }

    protected BlockColor darker(BlockColor source, double factor) {
        return new BlockColor(Math.max((int) (source.getRed() * factor), 0),
                Math.max((int) (source.getGreen() * factor), 0),
                Math.max((int) (source.getBlue() * factor), 0),
                source.getAlpha());
    }

    protected Block getMapColoredBlockAt(int x, int z) {
        int y = getHighestBlockAt(x, z);
        while (y > this.getMinBlockY()) {
            Block block = getBlock(new Vector3(x, y, z));
            if (block.getColor() == null) return null;
            if (block.getColor().getAlpha() == 0x00 || block instanceof BlockWater) {
                y--;
            } else {
                return block;
            }
        }
        return null;
    }

    public BlockColor getGrassColorAt(int x, int z) {
        int biome = this.getBiomeId(x, z);

        switch (biome) {
            case 0: //ocean
            case 7: //river
            case 9: //end
            case 24: //deep ocean
                return new BlockColor("#8eb971");
            case 1: //plains
            case 16: //beach
            case 129: //sunflower plains
                return new BlockColor("#91bd59");
            case 2: //desert
            case 8: //hell
            case 17: //desert hills
            case 35: //savanna
            case 36: //savanna plateau
            case 130: //desert m
            case 163: //savanna m
            case 164: //savanna plateau m
                return new BlockColor("#bfb755");
            case 3: //extreme hills
            case 20: //extreme hills edge
            case 25: //stone beach
            case 34: //extreme hills
            case 131: //extreme hills m
            case 162: //extreme hills plus m
                return new BlockColor("#8ab689");
            case 4: //forest
            case 132: //flower forest
                return new BlockColor("#79c05a");
            case 5: //taiga
            case 19: //taiga hills
            case 32: //mega taiga
            case 33: //mega taiga hills
            case 133: //taiga m
            case 160: //mega spruce taiga
                return new BlockColor("#86b783");
            case 6: //swamp
            case 134: //swampland m
                return new BlockColor("#6A7039");
            case 10: //frozen ocean
            case 11: //frozen river
            case 12: //ice plains
            case 30: //cold taiga
            case 31: //cold taiga hills
            case 140: //ice plains spikes
            case 158: //cold taiga m
                return new BlockColor("#80b497");
            case 14: //mushroom island
            case 15: //mushroom island shore
                return new BlockColor("#55c93f");
            case 18: //forest hills
            case 27: //birch forest
            case 28: //birch forest hills
            case 155: //birch forest m
            case 156: //birch forest hills m
                return new BlockColor("#88bb67");
            case 21: //jungle
            case 22: //jungle hills
            case 149: //jungle m
                return new BlockColor("#59c93c");
            case 23: //jungle edge
            case 151: //jungle edge m
                return new BlockColor("#64c73f");
            case 26: //cold beach
                return new BlockColor("#83b593");
            case 29: //roofed forest
            case 157: //roofed forest m
                return new BlockColor("#507a32");
            case 37: //mesa
            case 38: //mesa plateau f
            case 39: //mesa plateau
            case 165: //mesa bryce
            case 166: //mesa plateau f m
            case 167: //mesa plateau m
                return new BlockColor("#90814d");
            default:
                return BlockColor.GRASS_BLOCK_COLOR;
        }
    }

    public BlockColor getWaterColorAt(int x, int z) {
        int biome = this.getBiomeId(x, z);

        switch (biome) {
            case 2: //desert
            case 130: //desert m
                return new BlockColor("#32A598");
            case 4: //forest
                return new BlockColor("#1E97F2");
            case 132: //flower forest
                return new BlockColor("#20A3CC");
            case 5: //taiga
            case 19: //taiga hills
            case 133: //taiga m
            case 3: //extreme hills
            case 20: //extreme hills edge
            case 34: //extreme hills
            case 131: //extreme hills m
            case 162: //extreme hills plus m
                return new BlockColor("#1E6B82");
            case 6: //swamp
                return new BlockColor("#4c6559");
            case 134: //swampland m
                return new BlockColor("#4c6156");
            case 7: //river
                return new BlockColor("#0084FF");
            case 9: //end
                return new BlockColor("#62529e");
            case 8: //hell
                return new BlockColor("#905957");
            case 11: //frozen river
                return new BlockColor("#185390");
            case 12: //ice plains
            case 140: //ice plains spikes
                return new BlockColor("#14559b");
            case 14: //mushroom island
                return new BlockColor("#8a8997");
            case 15: //mushroom island shore
                return new BlockColor("#818193");
            case 16: //beach
                return new BlockColor("#157cab");
            case 17: //desert hills
                return new BlockColor("#1a7aa1");
            case 18: //forest hills
                return new BlockColor("#056bd1");
            case 21: //jungle
                return new BlockColor("#14A2C5");
            case 22: //jungle hills
            case 149: //jungle m
                return new BlockColor("#1B9ED8");
            case 23: //jungle edge
            case 151: //jungle edge m
                return new BlockColor("#0D8AE3");
            case 25: //stone beach
                return new BlockColor("#0d67bb");
            case 26: //cold beach
                return new BlockColor("#1463a5");
            case 27: //birch forest
            case 155: //birch forest m
                return new BlockColor("#0677ce");
            case 28: //birch forest hills
            case 156: //birch forest hills m
                return new BlockColor("#0a74c4");
            case 29: //roofed forest
            case 157: //roofed forest m
                return new BlockColor("#3B6CD1");
            case 30: //cold taiga
            case 158: //cold taiga m
                return new BlockColor("#205e83");
            case 31: //cold taiga hills
                return new BlockColor("#245b78");
            case 32: //mega taiga
            case 160: //mega spruce taiga
                return new BlockColor("#2d6d77");
            case 33: //mega taiga hills
                return new BlockColor("#286378");
            case 35: //savanna
            case 163: //savanna m
                return new BlockColor("#2C8B9C");
            case 36: //savanna plateau
            case 164: //savanna plateau m
                return new BlockColor("#2590A8");
            case 0: //ocean
            case 24: //deep ocean
                return new BlockColor("#1787D4");
            case 10: //frozen ocean
                return new BlockColor("#2570B5");
            default: // plains, sunflower plains, others
                return new BlockColor("#44AFF5");
            case 37: //mesa
                return new BlockColor("#4E7F81");
            case 38: //mesa plateau f
            case 39: //mesa plateau
            case 165: //mesa bryce
                return new BlockColor("#497F99");
            case 166: //mesa plateau f m
            case 167: //mesa plateau m
                return new BlockColor("#55809E");
        }
    }

    public boolean isChunkLoaded(int x, int z) {
        return this.requireProvider().isChunkLoaded(x, z);
    }

    private boolean areNeighboringChunksLoaded(long hash) {
        LevelProvider levelProvider = this.requireProvider();
        int x = getHashX(hash);
        int z = getHashZ(hash);
        return levelProvider.isChunkLoaded(chunkHash(x, z + 1)) &&
                levelProvider.isChunkLoaded(chunkHash(x, z - 1)) &&
                levelProvider.isChunkLoaded(chunkHash(x + 1, z)) &&
                levelProvider.isChunkLoaded(chunkHash(x - 1, z));
    }

    public boolean isChunkGenerated(int x, int z) {
        FullChunk chunk = this.getChunk(x, z);
        return chunk != null && chunk.isGenerated();
    }

    public boolean isChunkPopulated(int x, int z) {
        FullChunk chunk = this.getChunk(x, z);
        return chunk != null && chunk.isPopulated();
    }

    public Position getSpawnLocation() {
        return Position.fromObject(this.requireProvider().getSpawn(), this);
    }

    public void setSpawnLocation(Vector3 pos) {
        Position previousSpawn = this.getSpawnLocation();
        this.requireProvider().setSpawn(pos);
        this.server.getPluginManager().callEvent(new SpawnChangeEvent(this, previousSpawn));
        SetSpawnPositionPacket pk = new SetSpawnPositionPacket();
        pk.spawnType = SetSpawnPositionPacket.TYPE_WORLD_SPAWN;
        pk.x = pos.getFloorX();
        pk.y = pos.getFloorY();
        pk.z = pos.getFloorZ();
        pk.dimension = this.getDimension();
        for (Player p : getPlayers().values()) p.dataPacket(pk);
    }

    public void requestChunk(int x, int z, Player player) {
        int loaderId = player.getLoaderId();
        Preconditions.checkState(loaderId > 0, player.getName() + " has no chunk loader");
        long index = Level.chunkHash(x, z);
        if (this.isParallelTickEnabled() && !this.isOwnThread()) {
            this.resumeAcceptedTask(() -> {
                if (this.isChunkRecipient(player, index)) this.requestChunk(x, z, player);
            });
            return;
        }
        GameVersion version = player.getGameVersion();
        this.getChunkSendQueue(version).computeIfAbsent(index, k -> new Int2ObjectOpenHashMap<>()).put(loaderId, player);
        this.getPendingChunkRequests(version).add(index);
    }

    // 多人可能共用一次序列化，只有当前收件人需要等待。
    // Several players can share one serialization. Only its current recipients should wait.
    @ApiStatus.Internal
    public boolean hasChunkRequest(Player player, long index) {
        var recipients = this.getChunkSendQueue(player.getGameVersion()).get(index);
        return recipients != null && recipients.get(player.getLoaderId()) == player;
    }

    /**
     * 重照光后把区块重新发给正在使用它的玩家。1.2 起客户端自行计算光照，已收到的列不再重发。
     * <p>
     * Re-sends a chunk to the players currently using it after a relight. Clients have computed light themselves
     * since 1.2, so they keep a column they already received.
     */
    public void resendChunk(int x, int z) {
        long index = Level.chunkHash(x, z);
        // 同协议的收件人共用一次发送。先移除旧名单，避免已取消的请求搭上别人的重发。
        // Drop each old cohort before firing events, so a cancelled player cannot ride another player's resend.
        for (var entry : this.chunkSendQueues.entrySet()) {
            if (entry.getValue().remove(index) != null) {
                this.getPendingChunkRequests(entry.getKey()).remove(index);
                this.releaseChunkRequest(entry.getKey(), index);
            }
        }
        for (Player player : this.getChunkPlayers(x, z).values()) {
            if (player.isConnected() && player.getLevel() == this && player.getLoaderId() > 0) {
                player.requestChunkResend(x, z);
            }
        }
    }

    private static boolean shouldSendPullChunk(Player player, long index) {
        return player.needsPullChunkReplacement(index)
                || (player.isSubChunkPullMode() && !player.prefersFullColumn(index));
    }

    // 旧地形清除后，落脚区不能再等一次缓存补包。
    // Once old terrain is cleared, the landing must not wait for another cache round trip.
    private static boolean requiresInlineLanding(Player player, long index) {
        return PlayerChunkTransfer.clearsOverlappingColumns(player.getGameVersion())
                && player.isLandingColumn(index) && player.needsFullChunkReplacement(index);
    }

    /**
     * 切图或世界降频时，客户端仍在模拟下落。仅提前发送已受理且未开始序列化的落脚列。
     * <p>
     * Clients keep falling during world transfers and skipped level ticks. Expedite only accepted, unstarted landings.
     */
    @ApiStatus.Internal
    public void sendPendingLandingChunk(Player player) {
        GameVersion version = player.getGameVersion();
        if (this.getClass() != Level.class || !PlayerChunkTransfer.clearsOverlappingColumns(version)) return;
        int x = player.getChunkX();
        int z = player.getChunkZ();
        long index = chunkHash(x, z);
        if (!version.isNetEase() && !player.needsFullChunkReplacement(index)) return;
        if (player.usedChunks.get(index) != Boolean.FALSE || shouldSendPullChunk(player, index)
                || !this.getPendingChunkRequests(version).contains(index) || this.getChunkSendTasks(version).contains(index)) return;
        var queue = this.getChunkSendQueue(version);
        var recipients = queue.get(index);
        int loader = player.getLoaderId();
        if (recipients == null || recipients.get(loader) != player) return;
        if (!(this.getChunkIfLoaded(x, z) instanceof BaseChunk chunk) || !chunk.isGenerated() || !chunk.isPopulated()) return;
        // 自定义存储可能改写网络数据。Custom providers must retain their own serialization hooks.
        LevelProvider provider = chunk.getProvider();
        if (provider == null) return;
        Class<?> type = provider.getClass();
        if (type != LevelDBProvider.class && type != Anvil.class && type != ModernAnvil.class) return;

        // 不等待缓存往返，其他收件人仍由世界队列处理。Avoid a cache round trip and keep other recipients queued.
        this.fixLegacyBlockConnections(x, z, chunk);
        NetworkChunkSerializer.serialize(ObjectSets.singleton(version), chunk, result -> {
            if (!this.isChunkRecipient(player, index) || queue.get(index) != recipients || recipients.get(loader) != player) return;
            recipients.remove(loader);
            player.sendChunk(x, z, result.getSubchunks(), result.getStream().getBuffer(), this.getDimension());
        }, this.antiXrayEnabled(), this.getDimensionData());
    }

    private void sendChunk(int x, int z, long index, DataPacket packet) {
        for (GameVersion version : chunkSendTasks.keySet()) {
            this.sendChunkInternal(x, z, index, packet, version);
        }
    }

    private void sendChunkInternal(int x, int z, long index, DataPacket packet, GameVersion protocol) {
        ConcurrentMap<Long, Int2ObjectMap<Player>> queue = this.getChunkSendQueue(protocol);
        Int2ObjectMap<Player> owner = queue.get(index);
        if (!this.isChunkOwnerCurrent(protocol, index, owner) || !this.retainChunkRecipients(protocol, index)) return;
        for (Player player : owner.values()) {
            if (!this.isChunkOwnerCurrent(protocol, index, owner)) return;
            if (this.isChunkRecipient(player, index) && this.isChunkOwnerCurrent(protocol, index, owner)) {
                player.sendChunk(x, z, packet);
            }
        }
        this.completeChunkRequest(protocol, index, owner);
    }

    private boolean isChunkRecipient(Player player, long index) {
        return !player.isChangingLevel() && player.isConnected() && player.getLevel() == this
                && player.usedChunks.containsKey(index);
    }

    private boolean isChunkOwnerCurrent(GameVersion protocol, long index, Int2ObjectMap<Player> owner) {
        return owner != null && this.getChunkSendTasks(protocol).contains(index)
                && this.getChunkSendQueue(protocol).get(index) == owner;
    }

    private void completeChunkRequest(GameVersion protocol, long index, Int2ObjectMap<Player> owner) {
        ConcurrentMap<Long, Int2ObjectMap<Player>> queue = this.getChunkSendQueue(protocol);
        if (owner != null && queue.get(index) == owner && queue.remove(index, owner)) {
            this.releaseChunkRequest(protocol, index);
        }
    }

    private boolean retainChunkRecipients(GameVersion protocol, long index, Int2ObjectMap<Player> recipients) {
        if (recipients == null || this.getChunkSendQueue(protocol).get(index) != recipients) return false;
        return this.retainChunkRecipients(protocol, index);
    }

    private boolean retainChunkRecipients(GameVersion protocol, long index) {
        ConcurrentMap<Long, Int2ObjectMap<Player>> queue = this.getChunkSendQueue(protocol);
        Int2ObjectMap<Player> recipients = queue.get(index);
        if (recipients != null) {
            recipients.values().removeIf(player -> !this.isChunkRecipient(player, index));
            // Recipient hooks may reenter; never retire or dispatch a replacement cohort.
            if (queue.get(index) != recipients) return false;
            if (!recipients.isEmpty()) return true;
            if (!queue.remove(index, recipients)) return false;
        }
        this.releaseChunkRequest(protocol, index);
        return false;
    }

    private void processChunkRequest() {
        Long2ObjectMap<ObjectSet<GameVersion>> chunkRequests = null;
        for (GameVersion protocolId : this.pendingChunkRequests.keySet()) {
            LongSet pending = this.getPendingChunkRequests(protocolId);
            if (pending.isEmpty()) {
                continue;
            }
            LongSet tasks = this.getChunkSendTasks(protocolId);
            ConcurrentMap<Long, Int2ObjectMap<Player>> queue = this.getChunkSendQueue(protocolId);
            // 快照遍历 + 逐项移除：处理期间世界线程/回调仍可能新入队，尾随 clear() 会吞掉这些请求
            // Snapshot + per-item removal: concurrent enqueues must not be wiped by a trailing clear()
            for (long index : pending.toLongArray()) {
                pending.remove(index);
                // Discard departed recipients before chunk lookup and serialization.
                if (!this.retainChunkRecipients(protocolId, index, queue.get(index))) {
                    continue;
                }
                // 超时未回调则强制清除重试 / Force-clear and retry if no callback within timeout
                Long2LongOpenHashMap starts = this.chunkSendTaskStartTick.get(protocolId);
                long startTick = starts == null ? Long.MIN_VALUE : starts.getOrDefault(index, Long.MIN_VALUE);
                if (startTick != Long.MIN_VALUE && this.server.getTick() - startTick > CHUNK_SEND_TIMEOUT_TICKS
                        && tasks.contains(index)) {
                    server.getLogger().warning("Chunk send task timed out for index " + index + " in level " + this.getName() + ", forcing retry");
                    // retiring invalidates this submission's late results
                    this.releaseChunkRequest(protocolId, index);
                }
                if (!tasks.contains(index) && queue.containsKey(index)) {
                    // Preserve native iteration order while giving each accepted retry a new identity.
                    Int2ObjectMap<Player> recipients = queue.get(index);
                    queue.put(index, recipients.getClass() == Int2ObjectOpenHashMap.class
                            ? ((Int2ObjectOpenHashMap<Player>) recipients).clone()
                            : new Int2ObjectLinkedOpenHashMap<>(recipients));
                    if (chunkRequests == null) {
                        chunkRequests = new Long2ObjectOpenHashMap<>();
                    }
                    chunkRequests.computeIfAbsent(index, l -> new ObjectOpenHashSet<>()).add(protocolId);
                    tasks.add(index);
                }
            }
        }

        if (chunkRequests != null) {
            this.chunkRequestInternal(chunkRequests);
        }
    }

    /**
     * 旧世界迁移：1.26.50 之前保存（或按旧连接规则算过）的玻璃板/铁栏/栅栏/楼梯/绊线/栅栏门/墙
     * 没有或带有错误连接/角落位，而 v2193+ 客户端渲染完全由这些状态驱动。按邻居重算并写回，使已有建筑
     * 立即恢复连接外观。
     * <p>
     * 挂载尾段（finishChunkLoad）为主触发点（光照 population 同款模式），发送路径保留为兜底。
     * 标志由区块加载/生成路径设置（LevelDB 反序列化时检测磁盘状态缺 corner/connection 键；
     * 生成的区块经 chunk.setBlock/setBlockAt 直写不触发 update，也需补算；Anvil 连接位虽可经
     * DataExtra 落盘，但无法区分区块是否由旧版本保存，每次进程启动首个触发点保守重算一次）。
     * 四邻区块未加载或未 populate 时保留标志推迟重试（population 完成时会唤醒邻居重试），
     * 避免把跨界连接误算为断开；扫描成功后才清标志（中途异常保留待重试），重算后的状态
     * 落盘即升级为 1.26.50，标志自然消失。新放置方块的连接由 place/onUpdate 路径维护。
     * <p>
     * Legacy-world migration: panes/bars/fences/stairs/tripwire/fence gates/walls saved before
     * 1.26.50 (or before a connection-rule fix) carry no or stale connection/corner bits, yet
     * v2193+ clients render them purely from those states. Recompute the bits from neighbours so
     * existing builds regain their looks.
     * <p>
     * Primarily triggered from the mount tail (finishChunkLoad, same pattern as light
     * population), with the send path kept as a fallback. The flag is set on the chunk-load and
     * generation paths (LevelDB: a persisted per-chunk migration marker is the authoritative
     * source — missing/0 means recompute pending — because the load path upgrades keyless states
     * to keyed all-false ones that a save-before-recompute would otherwise bake, permanently
     * hiding the need; generated chunks are written via chunk.setBlock/setBlockAt which bypass
     * block updates and need the recompute too; Anvil bits persist via DataExtra, but a save
     * predating this fix cannot be told apart, so it conservatively recomputes once per process
     * start at the first trigger). While any horizontal neighbour chunk is
     * unloaded or unpopulated the flag is kept (population completion wakes flagged neighbours),
     * avoiding miscomputing cross-border connections as disconnected;
     * the flag is cleared only after a successful scan (an aborted one stays flagged for retry),
     * and the chunk is marked changed so the LevelDB marker persists (a missing marker would
     * retrigger the idempotent scan on every load).
     * Freshly placed blocks maintain connections via place/onUpdate.
     */
    private void fixLegacyBlockConnections(int x, int z, BaseFullChunk chunk) {
        if (chunk.getProvider() instanceof Anvil && !chunk.isLegacyConnectionsFixed()) {
            // Anvil：连接位虽可经 DataExtra(8bit) 落盘，但无法区分本次加载的区块是否由
            // 旧版本保存（缺连接位）；会话内首个触发点保守重算一次
            // Anvil: connection bits do persist via DataExtra (8-bit), but a chunk loaded this
            // process cannot be told apart from one last saved by an older build without them;
            // conservatively recompute once at the first trigger
            chunk.setNeedsLegacyConnectionFix(true);
        }
        if (!chunk.isNeedsLegacyConnectionFix()) {
            return;
        }
        if (!this.areHorizontalNeighboursPopulated(x, z)) {
            return;
        }
        IntSet targetIds = connectionDrivenBlockIds();
        try {
            int minY = this.getMinBlockY();
            int maxY = this.getMaxBlockY();
            int baseX = x << 4;
            int baseZ = z << 4;
            Chunk sectionedChunk = chunk instanceof Chunk ? (Chunk) chunk : null;
            ChunkSection[] sections = sectionedChunk == null ? null : sectionedChunk.getSections();
            int sectionOffset = sectionedChunk == null ? 0 : sectionedChunk.getSectionOffset();
            // 墙的 TALL/柱子位取决于上方墙的当前状态，须等上方墙算完再算；先收集，扫描后自顶向下处理
            // A wall's TALL/post bit depends on the state of the wall above, so collect walls here
            // and process them top-down after the scan
            IntArrayList wallPositions = new IntArrayList();
            for (int sectionY = minY >> 4; sectionY <= (maxY >> 4); sectionY++) {
                int sectionIndex = sectionY + sectionOffset;
                ChunkSection section = sections != null && sectionIndex >= 0 && sectionIndex < sections.length
                        ? sections[sectionIndex] : null;
                if (section != null && !section.mayContainBlockIds(targetIds)) {
                    continue;
                }
                int firstY = Math.max(minY, sectionY << 4);
                int lastY = Math.min(maxY, (sectionY << 4) + 15);
                for (int blockY = firstY; blockY <= lastY; blockY++) {
                    for (int bx = 0; bx < 16; bx++) {
                        for (int bz = 0; bz < 16; bz++) {
                            // getBlockIdAt 需要世界坐标；此处 bx/bz 是局部坐标，须走 getBlockId
                            // getBlockIdAt expects world coords while bx/bz are chunk-local; use getBlockId
                            int id = chunk.getBlockId(bx, blockY, bz);
                            if (id == 0 || !targetIds.contains(id)) {
                                continue;
                            }
                            Block block = this.getBlock(baseX + bx, blockY, baseZ + bz, BlockLayer.NORMAL);
                            if (block == null) {
                                continue;
                            }
                            boolean changed = false;
                            if (block instanceof BlockThin thin) {
                                changed = thin.updateConnections();
                            } else if (block instanceof BlockFence fence) {
                                changed = fence.updateConnections();
                            } else if (block instanceof BlockStairs stairs) {
                                changed = stairs.updateCorner();
                            } else if (block instanceof BlockTripWire wire) {
                                changed = wire.updateConnections();
                            } else if (block instanceof BlockFenceGate gate) {
                                changed = gate.updateInWall();
                            } else if (block instanceof BlockChorusPlant plant) {
                                this.repairDisconnectedChorus(chunk, plant);
                            } else if (block instanceof BlockWall) {
                                wallPositions.add(((blockY - minY) << 8) | (bx << 4) | bz);
                            }
                            if (changed) {
                                BaseFullChunk.runNaturalUpdate(() -> this.setBlock(block, BlockLayer.NORMAL, block, true, false));
                            }
                        }
                    }
                }
            }
            // 逆序即按 Y 从高到低：上方墙先定型，下层墙再读到已修正的上方状态
            // Reversed order is descending Y: upper walls are finalised before lower ones read them
            for (int i = wallPositions.size() - 1; i >= 0; i--) {
                int packed = wallPositions.getInt(i);
                int wallY = (packed >>> 8) + minY;
                int bx = (packed >>> 4) & 0xF;
                int bz = packed & 0xF;
                Block wallBlock = this.getBlock(baseX + bx, wallY, baseZ + bz, BlockLayer.NORMAL);
                if (wallBlock instanceof BlockWall wall && wall.autoConfigureState()) {
                    BaseFullChunk.runNaturalUpdate(() -> this.setBlock(wallBlock, BlockLayer.NORMAL, wallBlock, true, false));
                }
            }
            // 成功完成后才清标志：中途异常保留标志，待发送/邻居挂载时重试
            // Clear the flag only after a full pass; an aborted scan stays flagged for retry
            chunk.setNeedsLegacyConnectionFix(false);
            chunk.setLegacyConnectionsFixed(true);
            // 置脏让 LevelDB 落盘迁移完成标记：否则无方块改动的干净区块永不保存，
            // 标记缺失导致每次加载重复扫描
            // Mark changed so LevelDB persists the migration-done marker; otherwise a clean
            // chunk (no block writes) would never save and rescan on every load
            chunk.setChanged();
        } catch (Throwable t) {
            this.server.getLogger().error("Failed to fix legacy block connections in chunk " + x + ", " + z + " of level " + this.getFolderName(), t);
        }
    }

    private void repairDisconnectedChorus(BaseFullChunk chunk, BlockChorusPlant plant) {
        int x = plant.getFloorX();
        int y = plant.getFloorY();
        int z = plant.getFloorZ();
        // 所有连接组合的旧数据值都是 0，只有完整状态能区分已连接的植株。
        // All connection combinations share legacy meta 0. Preserve any explicit connections.
        if (chunk.getBlockStateSnapshot(x, y, z) != BlockStateMapping.get().getState(Block.CHORUS_PLANT, 0)) return;
        int connections = BlockChorusPlant.connectionMask(this, plant);
        if (connections != 0) {
            BaseFullChunk.runNaturalUpdate(() -> this.setBlockDataAt(x, y, z, connections));
        }
    }

    /**
     * 四邻须已加载且已 populate：population 直写不触发方块更新，邻居只生成未填充时扫描会把
     * 跨界连接误算为断开。旧世界磁盘区块加载即 populated，门控行为不变。
     * <p>
     * All four horizontal neighbours must be loaded AND populated: population writes bypass block
     * updates, so scanning next to a generated-but-unpopulated neighbour would miscompute
     * cross-border connections as disconnected. Disk chunks are populated on load, so the gate is
     * unchanged for legacy worlds.
     */
    private boolean areHorizontalNeighboursPopulated(int x, int z) {
        return isChunkLoadedAndPopulated(x + 1, z) && isChunkLoadedAndPopulated(x - 1, z)
                && isChunkLoadedAndPopulated(x, z + 1) && isChunkLoadedAndPopulated(x, z - 1);
    }

    private boolean isChunkLoadedAndPopulated(int x, int z) {
        BaseFullChunk chunk = this.getChunkIfLoaded(x, z);
        return chunk != null && chunk.isPopulated();
    }

    /**
     * 新区块挂载或 populate 完成后唤醒四邻中仍带迁移标志的区块重试——它们的四邻门控可能因此凑齐。
     * <p>
     * After a chunk mounts or completes population, re-attempt flagged neighbours — this may
     * complete their four-neighbour gating.
     */
    private void retryLegacyConnectionFixForNeighbours(int x, int z) {
        this.retryLegacyConnectionFix(x + 1, z);
        this.retryLegacyConnectionFix(x - 1, z);
        this.retryLegacyConnectionFix(x, z + 1);
        this.retryLegacyConnectionFix(x, z - 1);
    }

    private void retryLegacyConnectionFix(int x, int z) {
        BaseFullChunk chunk = this.getChunkIfLoaded(x, z);
        if (chunk != null && chunk.isNeedsLegacyConnectionFix()) {
            this.fixLegacyBlockConnections(x, z, chunk);
        }
    }

    private static IntSet connectionDrivenBlockIds() {
        IntSet ids = connectionDrivenBlockIds;
        if (ids != null) {
            return ids;
        }
        synchronized (Level.class) {
            if (connectionDrivenBlockIds == null) {
                IntOpenHashSet found = new IntOpenHashSet();
                found.add(Block.CHORUS_PLANT);
                Class<?>[] list = Block.list;
                if (list != null) {
                    for (int id = 0; id < list.length; id++) {
                        Class<?> type = list[id];
                        if (type != null && (BlockThin.class.isAssignableFrom(type)
                                || BlockFence.class.isAssignableFrom(type)
                                || BlockStairs.class.isAssignableFrom(type)
                                || BlockTripWire.class.isAssignableFrom(type)
                                || BlockFenceGate.class.isAssignableFrom(type)
                                || BlockWall.class.isAssignableFrom(type))) {
                            found.add(id);
                        }
                    }
                }
                connectionDrivenBlockIds = found;
            }
            return connectionDrivenBlockIds;
        }
    }

    /** Identity of an accepted request, without retaining departed recipients. */
    public static final class ChunkRequestOwner {
        private final WeakReference<Level> level;
        private final long index;
        private final Map<GameVersion, WeakReference<Int2ObjectMap<Player>>> owners;
        private BaseFullChunk.BlockChanges blockChanges;

        private ChunkRequestOwner(Level level, long index,
                                  Map<GameVersion, WeakReference<Int2ObjectMap<Player>>> owners) {
            this.level = new WeakReference<>(level);
            this.index = index;
            this.owners = Map.copyOf(owners);
        }

        @ApiStatus.Internal
        public void captureBlockChanges(BaseFullChunk chunk) {
            this.blockChanges = chunk.trackBlockChanges();
        }

        private boolean isCurrent(Level level, GameVersion protocol, long index) {
            if (this.level.get() != level || this.index != index) return false;
            WeakReference<Int2ObjectMap<Player>> reference = this.owners.get(level.getChunkProtocol(protocol));
            return reference != null && level.isChunkOwnerCurrent(protocol, index, reference.get());
        }
    }

    // 同一列的所有收件人共用序列化时的起点。插件单独发包时从发包事件开始跟踪。
    // Recipients share the serialization boundary. Standalone sends start tracking before the send event.
    @ApiStatus.Internal
    public BaseFullChunk.BlockChanges captureColumnChanges(long index, boolean fromRequest) {
        if (fromRequest) {
            ChunkCallbackContext context = CHUNK_CALLBACK_CONTEXT.get();
            if (context != null && context.level == this && context.owner != null
                    && context.owner.index == index && context.owner.blockChanges != null) {
                return context.owner.blockChanges;
            }
        }
        if (this.getProvider() == null || !this.isOwnThread()) return null;
        BaseFullChunk chunk = getChunkIfLoaded(getHashX(index), getHashZ(index));
        return chunk == null || !chunk.isGenerated() ? null : chunk.trackBlockChanges();
    }

    /** Main thread only: capture before provider lookup can reenter request processing. */
    public ChunkRequestOwner captureChunkRequestOwner(ObjectSet<GameVersion> protocols, int x, int z) {
        long index = Level.chunkHash(x, z);
        Map<GameVersion, WeakReference<Int2ObjectMap<Player>>> owners = new HashMap<>();
        for (GameVersion protocol : protocols) {
            Int2ObjectMap<Player> owner = this.getChunkSendTasks(protocol).contains(index)
                    ? this.getChunkSendQueue(protocol).get(index) : null;
            owners.put(this.getChunkProtocol(protocol), new WeakReference<>(owner));
        }
        return new ChunkRequestOwner(this, index, owners);
    }

    private void chunkRequestInternal(Long2ObjectMap<ObjectSet<GameVersion>> chunkRequests) {
        Long2ObjectMap<ChunkRequestOwner> owners = new Long2ObjectOpenHashMap<>();
        // Capture all cohorts before the first lookup can replace any pending request.
        for (long index : chunkRequests.keySet()) {
            owners.put(index, this.captureChunkRequestOwner(chunkRequests.get(index), getHashX(index), getHashZ(index)));
        }
        for (long index : chunkRequests.keySet()) {
            ObjectSet<GameVersion> protocols = new ObjectOpenHashSet<>(chunkRequests.get(index));
            int x = getHashX(index);
            int z = getHashZ(index);

            ChunkRequestOwner owner = owners.get(index);
            for (GameVersion protocol : chunkRequests.get(index)) {
                BaseFullChunk chunk = this.getChunk(x, z);
                if (!owner.isCurrent(this, protocol, index) || this.deferPopulatingChunk(protocol, index)) {
                    protocols.remove(protocol);
                    continue;
                }
                if (chunk != null) {
                    // 兜底：挂载尾段邻居未齐而保留标志的区块，发送前最后重试一次 / Fallback:
                    // last retry before sending for chunks still flagged after the mount tail
                    this.fixLegacyBlockConnections(x, z, chunk);
                    if (!owner.isCurrent(this, protocol, index)) {
                        protocols.remove(protocol);
                        continue;
                    }
                    BatchPacket packet = chunk.getChunkPacket(protocol);
                    if (packet != null && owner.isCurrent(this, protocol, index)) {
                        owner.captureBlockChanges(chunk);
                        this.withChunkCallbackContext(protocol, x, z, 0L, owner,
                                () -> this.sendChunkInternal(x, z, index, packet, protocol));
                        protocols.remove(protocol);
                    }
                }
            }

            protocols.removeIf(protocol -> !owner.isCurrent(this, protocol, index));
            if (protocols.isEmpty()) {
                continue;
            }

            long startTick = this.server.getTick();
            for (GameVersion protocol : protocols) {
                this.chunkSendTaskStartTick.computeIfAbsent(this.getChunkProtocol(protocol),
                        ignored -> new Long2LongOpenHashMap()).put(index, startTick);
            }
            // one id per acceptance, shared by this round's protocol buckets
            this.requireProvider().requestChunkTask(protocols, x, z, this.beginChunkRequest(protocols, index));
        }
    }

    private long beginChunkRequest(ObjectSet<GameVersion> protocols, long index) {
        long requestId = ++this.nextChunkRequestId;
        for (GameVersion protocol : protocols) {
            this.getChunkRequestEpochs(protocol).put(index, requestId);
        }
        return requestId;
    }

    /**
     * 该结果是否属于当前受理(主线程)；id 0(第三方不回传)不校验。
     * <p>
     * Whether the result belongs to the current submission; id 0 is exempt.
     */
    private boolean isChunkRequestCurrent(GameVersion protocol, long index, long requestId) {
        if (requestId == 0L) {
            return true;
        }
        Long2LongOpenHashMap epochs = this.chunkRequestEpochs.get(this.getChunkProtocol(protocol));
        return epochs != null && epochs.get(index) == requestId;
    }

    private boolean deferPopulatingChunk(GameVersion protocol, long index) {
        // 邻区可能在排队或异步序列化后开始写入。保留收件人，等写入结束后再取快照。
        // Neighbour writes can start after queueing or serialization. Keep the recipients for a fresh snapshot.
        if (!this.isChunkPopulationBusy(getHashX(index), getHashZ(index))) return false;
        this.releaseChunkRequest(protocol, index);
        this.getPendingChunkRequests(protocol).add(index);
        return true;
    }

    /**
     * 收尾一次受理：只清该协议桶的任务、代次与提交 tick。
     * <p>
     * Retires one submission: clears only this protocol bucket's task, epoch and submit tick.
     */
    private void releaseChunkRequest(GameVersion protocol, long index) {
        this.getChunkSendTasks(protocol).remove(index);
        Long2LongOpenHashMap epochs = this.chunkRequestEpochs.get(this.getChunkProtocol(protocol));
        if (epochs != null) {
            epochs.remove(index);
        }
        GameVersion protocolId = this.getChunkProtocol(protocol);
        Long2LongOpenHashMap starts = this.chunkSendTaskStartTick.get(protocolId);
        if (starts != null) {
            starts.remove(index);
            if (starts.isEmpty()) this.chunkSendTaskStartTick.remove(protocolId);
        }
    }

    /**
     * 排空异步清理队列(主线程)，丢弃代次不符的旧失败。
     * <p>
     * Drains the async failure queue (main thread), dropping failures of superseded submissions.
     */
    void drainFailedChunkRequests() {
        FailedChunkRequest failed;
        while ((failed = this.asyncChunkRequestFailedQueue.poll()) != null) {
            long index = Level.chunkHash(failed.x, failed.z);
            if (!this.isChunkRequestCurrent(failed.protocol, index, failed.sequence)
                    || (failed.owner != null && !failed.owner.isCurrent(this, failed.protocol, index))) {
                continue;
            }
            this.releaseChunkRequest(failed.protocol, index);
        }
    }

    public void asyncChunkRequestCallback(GameVersion gameVersion, long timestamp, int x, int z, int subChunkCount, byte[] payload) {
        this.asyncChunkRequestCallback(gameVersion, timestamp, x, z, subChunkCount, payload, null, null, null);
    }

    public void asyncChunkRequestCallback(GameVersion gameVersion, long timestamp, int x, int z, int subChunkCount, byte[] payload,
                                          List<byte[]> subChunkBlobs, byte[] biomes, byte[] blockEntities) {
        this.asyncChunkRequestCallback(gameVersion, timestamp, x, z, subChunkCount, payload, subChunkBlobs, biomes, blockEntities, null, 0L);
    }

    /**
     * async 线程调用,携带提交代次入队。/ Async-thread entry carrying the submit generation.
     */
    public void asyncChunkRequestCallback(GameVersion gameVersion, long timestamp, int x, int z, int subChunkCount, byte[] payload,
                                          List<byte[]> subChunkBlobs, byte[] biomes, byte[] blockEntities, long sequence) {
        byte[] borderBlocks = this.scopedChunkCallbackBorder(gameVersion, Level.chunkHash(x, z), sequence);
        this.asyncChunkRequestCallbackQueue.add(new NetworkChunkSerializer.NetworkChunkSerializerCallbackData(
                gameVersion, timestamp, x, z, subChunkCount, payload, subChunkBlobs, biomes, blockEntities, borderBlocks, sequence,
                this.scopedChunkCallbackOwner(gameVersion, x, z, sequence)));
    }

    public void asyncChunkRequestCallback(GameVersion gameVersion, long timestamp, int x, int z, int subChunkCount, byte[] payload,
                                          List<byte[]> subChunkBlobs, byte[] biomes, byte[] blockEntities, byte[] borderBlocks,
                                          long sequence) {
        this.withChunkCallbackBorder(new ChunkCallbackBorder(this, gameVersion, Level.chunkHash(x, z), sequence, null, borderBlocks),
                () -> this.asyncChunkRequestCallback(gameVersion, timestamp, x, z, subChunkCount, payload,
                        subChunkBlobs, biomes, blockEntities, sequence));
    }

    public void asyncChunkRequestCallback(GameVersion gameVersion, long timestamp, int x, int z, int subChunkCount, byte[] payload,
                                          List<byte[]> subChunkBlobs, byte[] biomes, byte[] blockEntities, long sequence,
                                          ChunkRequestOwner owner) {
        this.withChunkCallbackContext(gameVersion, x, z, sequence, owner,
                () -> this.asyncChunkRequestCallback(gameVersion, timestamp, x, z, subChunkCount, payload,
                        subChunkBlobs, biomes, blockEntities, sequence));
    }

    public void asyncChunkRequestCallback(GameVersion gameVersion, long timestamp, int x, int z, int subChunkCount, byte[] payload,
                                          List<byte[]> subChunkBlobs, byte[] biomes, byte[] blockEntities, byte[] borderBlocks,
                                          long sequence, ChunkRequestOwner owner) {
        this.withChunkCallbackBorder(new ChunkCallbackBorder(this, gameVersion, Level.chunkHash(x, z), sequence, owner, borderBlocks),
                () -> this.asyncChunkRequestCallback(gameVersion, timestamp, x, z, subChunkCount, payload,
                        subChunkBlobs, biomes, blockEntities, sequence, owner));
    }

    /**
     * 该异步结果是否已不属于当前受理(主线程)；代次 0 不校验。
     * <p>
     * Whether this async result no longer belongs to the current submission; epoch 0 is exempt.
     */
    boolean isSupersededChunkCallback(NetworkChunkSerializer.NetworkChunkSerializerCallbackData data) {
        if (data.getRequestOwner() != null && !data.getRequestOwner().isCurrent(
                this, data.getGameVersion(), Level.chunkHash(data.getX(), data.getZ()))) return true;
        return !this.isChunkRequestCurrent(data.getGameVersion(),
                Level.chunkHash(data.getX(), data.getZ()), data.getSequence());
    }

    /**
     * async 线程调用,仅入队(主线程 doTick 排空才清 tasks)。
     * <p>
     * Async-thread entry; just enqueues (main thread drains & clears tasks).
     */
    private record ChunkFailureContext(Level level, FailedChunkRequest request) { }

    private static final ThreadLocal<ChunkFailureContext> CHUNK_FAILURE_CONTEXT = new ThreadLocal<>();

    /**
     * 旧虚方法调用期间携带的 border 列表，按回调身份隔离。
     * <p>
     * Border list carried across legacy virtual calls, scoped by callback identity.
     */
    private record ChunkCallbackBorder(Level level, GameVersion protocol, long index, long sequence,
                                       ChunkRequestOwner owner, byte[] borderBlocks) { }

    private static final ThreadLocal<ChunkCallbackBorder> CHUNK_CALLBACK_BORDER = new ThreadLocal<>();

    private static void withChunkCallbackBorder(ChunkCallbackBorder border, Runnable hook) {
        ChunkCallbackBorder previous = CHUNK_CALLBACK_BORDER.get();
        CHUNK_CALLBACK_BORDER.set(border);
        try {
            hook.run();
        } finally {
            if (previous == null) CHUNK_CALLBACK_BORDER.remove();
            else CHUNK_CALLBACK_BORDER.set(previous);
        }
    }

    private byte[] scopedChunkCallbackBorder(GameVersion protocol, long index, long sequence) {
        ChunkCallbackBorder border = CHUNK_CALLBACK_BORDER.get();
        if (border == null || border.level != this || border.protocol != protocol
                || border.index != index || border.sequence != sequence) {
            return null;
        }
        ChunkCallbackContext context = CHUNK_CALLBACK_CONTEXT.get();
        ChunkRequestOwner owner = context != null && context.level == this && context.protocol == protocol
                && context.sequence == sequence && Level.chunkHash(context.x, context.z) == index
                ? context.owner : null;
        return border.owner == owner ? border.borderBlocks : null;
    }

    private boolean matchesChunkFailureContext(ChunkFailureContext context, GameVersion protocol, int x, int z) {
        return context != null && context.level == this && context.request.protocol == protocol
                && context.request.x == x && context.request.z == z;
    }

    private void withChunkFailureContext(FailedChunkRequest request, Runnable hook) {
        ChunkFailureContext previous = CHUNK_FAILURE_CONTEXT.get();
        CHUNK_FAILURE_CONTEXT.set(new ChunkFailureContext(this, request));
        try {
            hook.run();
        } finally {
            if (previous == null) CHUNK_FAILURE_CONTEXT.remove();
            else CHUNK_FAILURE_CONTEXT.set(previous);
        }
    }

    public void onAsyncChunkRequestFailed(GameVersion protocol, int x, int z) {
        ChunkFailureContext context = CHUNK_FAILURE_CONTEXT.get();
        this.asyncChunkRequestFailedQueue.add(this.matchesChunkFailureContext(context, protocol, x, z)
                ? context.request : new FailedChunkRequest(protocol, x, z, 0L));
    }

    public void onAsyncChunkRequestFailed(GameVersion protocol, int x, int z, long sequence) {
        ChunkFailureContext context = CHUNK_FAILURE_CONTEXT.get();
        if (this.matchesChunkFailureContext(context, protocol, x, z) && context.request.sequence == sequence) {
            this.onAsyncChunkRequestFailed(protocol, x, z);
        } else {
            this.withChunkFailureContext(new FailedChunkRequest(protocol, x, z, sequence),
                    () -> this.onAsyncChunkRequestFailed(protocol, x, z));
        }
    }

    public void onAsyncChunkRequestFailed(GameVersion protocol, int x, int z, long sequence, ChunkRequestOwner owner) {
        this.withChunkFailureContext(new FailedChunkRequest(protocol, x, z, sequence, owner),
                () -> this.onAsyncChunkRequestFailed(protocol, x, z, sequence));
    }

    public void chunkRequestCallback(GameVersion protocol, long timestamp, int x, int z, int subChunkCount, byte[] payload,
                                     List<byte[]> subChunkBlobs, byte[] biomes, byte[] blockEntities, ChunkRequestOwner owner) {
        this.chunkRequestCallback(protocol, timestamp, x, z, subChunkCount, payload,
                subChunkBlobs, biomes, blockEntities, null, 0L, owner);
    }

    public void chunkRequestCallback(GameVersion protocol, long timestamp, int x, int z, int subChunkCount, byte[] payload,
                                     List<byte[]> subChunkBlobs, byte[] biomes, byte[] blockEntities,
                                     long sequence, ChunkRequestOwner owner) {
        if (owner != null && !owner.isCurrent(this, protocol, Level.chunkHash(x, z))) return;
        this.withChunkCallbackContext(protocol, x, z, sequence, owner,
                () -> this.chunkRequestCallback(protocol, timestamp, x, z, subChunkCount, payload,
                        subChunkBlobs, biomes, blockEntities, sequence));
    }

    public void chunkRequestCallback(GameVersion protocol, long timestamp, int x, int z, int subChunkCount, byte[] payload,
                                     List<byte[]> subChunkBlobs, byte[] biomes, byte[] blockEntities, byte[] borderBlocks,
                                     long sequence, ChunkRequestOwner owner) {
        this.withChunkCallbackBorder(new ChunkCallbackBorder(this, protocol, Level.chunkHash(x, z), sequence, owner, borderBlocks),
                () -> this.chunkRequestCallback(protocol, timestamp, x, z, subChunkCount, payload,
                        subChunkBlobs, biomes, blockEntities, sequence, owner));
    }

    @Deprecated
    public void chunkRequestCallback(int protocol, long timestamp, int x, int z, int subChunkCount, byte[] payload) {
        this.chunkRequestCallback(GameVersion.byProtocol(protocol, this.getServer().onlyNetEaseMode), timestamp, x, z, subChunkCount, payload);
    }

    public void chunkRequestCallback(GameVersion protocol, long timestamp, int x, int z, int subChunkCount, byte[] payload) {
        this.chunkRequestCallback(protocol, timestamp, x, z, subChunkCount, payload, null, null, null);
    }

    public void chunkRequestCallback(GameVersion protocol, long timestamp, int x, int z, int subChunkCount, byte[] payload,
                                     List<byte[]> subChunkBlobs, byte[] biomes, byte[] blockEntities) {
        this.chunkRequestCallback(protocol, timestamp, x, z, subChunkCount, payload, subChunkBlobs, biomes, blockEntities, 0L);
    }

    /**
     * 序列化回调装配：按接收者能力分流(全量/全量+blob/子区块 shell)；代次不符的快照直接丢弃。
     * <p>
     * Serializer callback assembly: partitions recipients by delivery mode (full / blob /
     * sub-chunk shell); stale-epoch snapshots are dropped.
     */
    public void chunkRequestCallback(GameVersion protocol, long timestamp, int x, int z, int subChunkCount, byte[] payload,
                                     List<byte[]> subChunkBlobs, byte[] biomes, byte[] blockEntities, long sequence) {
        long index = Level.chunkHash(x, z);
        byte[] borderBlocks = this.scopedChunkCallbackBorder(protocol, index, sequence);
        ChunkRequestOwner scopedOwner = this.scopedChunkCallbackOwner(protocol, x, z, sequence);
        if (scopedOwner != null && !scopedOwner.isCurrent(this, protocol, index)) return;
        if (!this.isChunkRequestCurrent(protocol, index, sequence)) return;
        Int2ObjectMap<Player> recipients = this.getChunkSendQueue(protocol).get(index);
        if (!this.isChunkOwnerCurrent(protocol, index, recipients) || !this.retainChunkRecipients(protocol, index)) return;
        if (this.deferPopulatingChunk(protocol, index)) return;
        boolean anyBlobMode = false;
        boolean anyPullMode = false;
        for (Player player : recipients.values()) {
            if (this.isChunkRecipient(player, index) && matchMVChunkProtocol(protocol, player.getGameVersion())) {
                if (shouldSendPullChunk(player, index)) {
                    anyPullMode = true;
                }
                if (player.isClientBlobCacheActive()) {
                    anyBlobMode = true;
                }
            }
        }

        if (!this.isChunkOwnerCurrent(protocol, index, recipients)) return;

        // 缓存/拉取模式接收者存在时不能用 BatchPacket 快路径 / the BatchPacket fast path
        // only applies when no cache/pull-mode recipient remains
        if (server.cacheChunks && !anyBlobMode && !anyPullMode) {
            BatchPacket data = Player.getChunkCacheFromData(protocol, x, z, subChunkCount, payload, this.getDimension());
            BaseFullChunk chunk = getChunkIfLoaded(x, z);
            if (!this.isChunkOwnerCurrent(protocol, index, recipients)) return;
            // 存盘会清零修改计数，不能据此把已被修改的列重新放入缓存。
            // Saving can reset the dirty count while an obsolete column is still in flight.
            if (chunk != null && chunk.getChanges() <= timestamp
                    && (scopedOwner == null || scopedOwner.blockChanges == null || scopedOwner.blockChanges.isEmpty())
                    && this.isChunkOwnerCurrent(protocol, index, recipients)) {
                chunk.setChunkPacket(protocol, data);
            }
            if (!this.isChunkOwnerCurrent(protocol, index, recipients)) return;
            this.sendChunkInternal(x, z, index, data, protocol);
            return;
        }

        if (this.isChunkOwnerCurrent(protocol, index, recipients)) {
            if (!recipients.isEmpty()) {
                LevelChunkPacket blobPacket = null;
                LevelChunkPacket pullCachePacket = null;
                LevelChunkPacket pullRawPacket = null;
                long biomeBlobHash = 0;
                boolean biomeBlobPrepared = false;

                for (Player player : recipients.values()) {
                    if (!this.isChunkOwnerCurrent(protocol, index, recipients)) return;
                    if (!this.isChunkRecipient(player, index) || !matchMVChunkProtocol(protocol, player.getGameVersion())) {
                        continue;
                    }
                    if (shouldSendPullChunk(player, index)) {
                        // 热重载可能缺少生物群系快照。切图时拉取列必须继续使用拉取模式。
                        // Reloads can lack captured biomes. Keep pull shells in pull mode across world changes.
                        boolean useShell = biomes != null && !player.needsFullChunkReplacement(index);
                        if (useShell && player.isClientBlobCacheActive()) {
                            if (!biomeBlobPrepared) {
                                biomeBlobHash = XXHash64.hash(biomes);
                                this.server.getClientCacheBlobStore().put(biomeBlobHash, biomes);
                                biomeBlobPrepared = true;
                            }
                            if (player.tryTrackClientCacheBlob(biomeBlobHash, biomes)) {
                                if (pullCachePacket == null) {
                                    pullCachePacket = this.buildPullLevelChunkPacket(protocol, x, z, subChunkCount, true, biomeBlobHash, null, borderBlocks);
                                }
                                if (!this.isChunkOwnerCurrent(protocol, index, recipients)) return;
                                player.sendChunk(x, z, pullCachePacket);
                                continue;
                            }
                            // pending 超限降级为 raw shell / pending over cap: degrade to a raw shell
                        }
                        if (useShell) {
                            if (pullRawPacket == null) {
                                pullRawPacket = this.buildPullLevelChunkPacket(protocol, x, z, subChunkCount, false, 0, biomes, borderBlocks);
                            }
                            if (!this.isChunkOwnerCurrent(protocol, index, recipients)) return;
                            player.sendChunk(x, z, pullRawPacket);
                        } else {
                            if (!this.isChunkOwnerCurrent(protocol, index, recipients)) return;
                            player.sendChunk(x, z, subChunkCount, payload, this.getDimension());
                        }
                    } else if (player.isClientBlobCacheActive() && subChunkBlobs != null
                            && !requiresInlineLanding(player, index)) {
                        if (blobPacket == null) {
                            blobPacket = this.buildBlobLevelChunkPacket(protocol, x, z, subChunkCount, subChunkBlobs, biomes, blockEntities, borderBlocks);
                        }
                        if (player.tryOpenBlobTransaction(blobPacket.blobIds)) {
                            if (!this.isChunkOwnerCurrent(protocol, index, recipients)) return;
                            player.sendChunk(x, z, blobPacket);
                        } else {
                            // pending 超限降级全量 / pending over cap: degrade to a full send
                            if (!this.isChunkOwnerCurrent(protocol, index, recipients)) return;
                            player.sendChunk(x, z, subChunkCount, payload, this.getDimension());
                        }
                    } else {
                        if (!this.isChunkOwnerCurrent(protocol, index, recipients)) return;
                        player.sendChunk(x, z, subChunkCount, payload, this.getDimension());
                    }
                }
            }

            this.completeChunkRequest(protocol, index, recipients);
        }
    }

    public void chunkRequestCallback(GameVersion protocol, long timestamp, int x, int z, int subChunkCount, byte[] payload,
                                     List<byte[]> subChunkBlobs, byte[] biomes, byte[] blockEntities, byte[] borderBlocks,
                                     long sequence) {
        this.withChunkCallbackBorder(new ChunkCallbackBorder(this, protocol, Level.chunkHash(x, z), sequence, null, borderBlocks),
                () -> this.chunkRequestCallback(protocol, timestamp, x, z, subChunkCount, payload,
                        subChunkBlobs, biomes, blockEntities, sequence));
    }

    /**
     * 是否需要捕获结构化产物（blob/子区块装配原料）。
     * <p>
     * Whether structured capture (blob / sub-chunk assembly inputs) is wanted.
     */
    public boolean isClientCacheDeliveryWanted() {
        return this.server.getServerConfig().chunkSettings().clientCache()
                || this.server.getServerConfig().chunkSettings().subChunkRequests();
    }

    /**
     * 缓存模式整列装配：blobIds = 逐子区块哈希 + biomes 哈希，data = border 列表 + 方块实体 NBT。
     * <p>
     * Cached full-column assembly: blobIds = per-sub-chunk hashes + the biomes hash;
     * data = border list + block entity NBT.
     */
    // 包级可见供装配层单测（LevelBlobAssemblyPacketTest）/ package-private for the
    // assembly-layer unit test (LevelBlobAssemblyPacketTest)
    LevelChunkPacket buildBlobLevelChunkPacket(GameVersion protocol, int x, int z, int subChunkCount,
                                               List<byte[]> subChunkBlobs, byte[] biomes, byte[] blockEntities) {
        return this.buildBlobLevelChunkPacket(protocol, x, z, subChunkCount, subChunkBlobs, biomes, blockEntities, null);
    }

    LevelChunkPacket buildBlobLevelChunkPacket(GameVersion protocol, int x, int z, int subChunkCount,
                                               List<byte[]> subChunkBlobs, byte[] biomes, byte[] blockEntities,
                                               byte[] borderBlocks) {
        ClientCacheBlobStore store = this.server.getClientCacheBlobStore();
        long[] hashes = new long[subChunkBlobs.size() + 1];
        for (int i = 0; i < subChunkBlobs.size(); i++) {
            byte[] blob = subChunkBlobs.get(i);
            hashes[i] = XXHash64.hash(blob);
            store.put(hashes[i], blob);
        }
        hashes[subChunkBlobs.size()] = XXHash64.hash(biomes);
        store.put(hashes[subChunkBlobs.size()], biomes);

        byte[] border = borderBlocks == null || borderBlocks.length == 0 ? new byte[]{0} : borderBlocks;
        byte[] entities = blockEntities == null ? new byte[0] : blockEntities;
        byte[] data = new byte[border.length + entities.length];
        System.arraycopy(border, 0, data, 0, border.length);
        System.arraycopy(entities, 0, data, border.length, entities.length);

        LevelChunkPacket pk = new LevelChunkPacket();
        pk.chunkX = x;
        pk.chunkZ = z;
        pk.dimension = this.getDimension();
        pk.subChunkCount = subChunkCount;
        pk.cacheEnabled = true;
        pk.blobIds = hashes;
        pk.data = data;
        return pk;
    }

    /**
     * 拉取模式装配：LevelChunk 只带 biomes（缓存模式为 blob 哈希），方块数据由客户端按需拉取。
     * <p>
     * Pull-mode assembly: the LevelChunk carries only biomes (a blob hash when cached);
     * block data is pulled by the client on demand.
     */
    LevelChunkPacket buildPullLevelChunkPacket(GameVersion protocol, int x, int z, int subChunkCount,
                                               boolean cacheMode, long biomeBlobHash, byte[] biomes) {
        return this.buildPullLevelChunkPacket(protocol, x, z, subChunkCount, cacheMode, biomeBlobHash, biomes, null);
    }

    LevelChunkPacket buildPullLevelChunkPacket(GameVersion protocol, int x, int z, int subChunkCount,
                                               boolean cacheMode, long biomeBlobHash, byte[] biomes, byte[] borderBlocks) {
        byte[] border = borderBlocks == null || borderBlocks.length == 0 ? new byte[]{0} : borderBlocks;
        LevelChunkPacket pk = new LevelChunkPacket();
        pk.chunkX = x;
        pk.chunkZ = z;
        pk.dimension = this.getDimension();
        pk.requestSubChunks = true;
        pk.subChunkCount = 0;
        pk.subChunkLimit = subChunkCount;
        if (cacheMode) {
            pk.cacheEnabled = true;
            pk.blobIds = new long[]{biomeBlobHash};
            pk.data = border;
        } else {
            byte[] data = new byte[(biomes == null ? 0 : biomes.length) + border.length];
            if (biomes != null) {
                System.arraycopy(biomes, 0, data, 0, biomes.length);
            }
            System.arraycopy(border, 0, data, data.length - border.length, border.length);
            pk.data = data;
        }
        return pk;
    }

    public void removeEntity(Entity entity) {
        if (entity.getLevel() != this) {
            throw new LevelException("Invalid Entity level");
        }

        if (entity instanceof Player) {
            this.players.remove(entity.getId());
            this.checkSleep();
        } else {
            entity.close();
        }

        // removeEntity re-enters itself through Entity.close()'s finally; keep the count idempotent.
        if (this.entities.remove(entity.getId()) != null && entity instanceof EntityRideable) {
            this.rideableEntityCount.decrementAndGet();
        }
        this.updateEntities.remove(entity.getId());
    }

    public void addEntity(Entity entity) {
        if (entity.getLevel() != this) {
            throw new LevelException("Invalid Entity level");
        }

        if (entity instanceof Player) {
            this.players.put(entity.getId(), (Player) entity);
        }
        if (this.entities.put(entity.getId(), entity) == null && entity instanceof EntityRideable) {
            this.rideableEntityCount.incrementAndGet();
        }
    }

    public void addBlockEntity(BlockEntity blockEntity) {
        if (blockEntity.getLevel() != this) {
            throw new LevelException("Invalid BlockEntity level");
        }
        blockEntities.put(blockEntity.getId(), blockEntity);
    }

    public void scheduleBlockEntityUpdate(BlockEntity entity) {
        Preconditions.checkNotNull(entity, "entity");
        Preconditions.checkArgument(entity.getLevel() == this, "BlockEntity is not in this level");
        if (entity.scheduledForBlockEntityUpdate.compareAndSet(false, true)) {
            entity.setDirty();
            updateBlockEntities.add(entity);
        }
    }

    public void removeBlockEntity(BlockEntity entity) {
        Preconditions.checkNotNull(entity, "entity");
        Preconditions.checkArgument(entity.getLevel() == this, "BlockEntity is not in this level");

        entity.close();

        blockEntities.remove(entity.getId());
        entity.scheduledForBlockEntityUpdate.set(false);
        updateBlockEntities.remove(entity);
    }

    public boolean isChunkInUse(int x, int z) {
        return isChunkInUse(Level.chunkHash(x, z));
    }

    public boolean isChunkInUse(long hash) {
        Map<Integer, ChunkLoader> map = this.chunkLoaders.get(hash);
        LongSet areas = this.tickingAreaChunks;
        return (map != null && !map.isEmpty()) || (areas != null && areas.contains(hash));
    }

    @ApiStatus.Internal
    public void refreshTickingAreas(TickingAreaManager manager) {
        if (this.chunkLoadsClosing) return;
        if (!this.isOwnThread()) {
            // 排队或重试期间，世界线程可能已经删除区域。执行时再读取最新集合。
            // The owner may remove an area while this task is queued or retrying. Read the set on execution.
            this.resumeAcceptedTask(() -> this.refreshTickingAreas(manager));
            return;
        }
        LongSet previous = this.tickingAreaChunks;
        LongSet active = new LongOpenHashSet();
        Set<TickingArea> areas = manager.getStorage().supportsLevel(this) ? manager.getAllTickingArea() : Set.of();
        for (TickingArea area : areas) {
            if (!area.getLevelName().equals(this.getName())) continue;
            // 插件在注册后仍可修改区块集合。Plugins can still edit the set after registration.
            var chunks = area.getChunks();
            if (chunks.size() > TickingAreaManager.MAX_CHUNKS_PER_AREA) continue;
            for (var pos : chunks) {
                active.add(chunkHash(pos.x, pos.z));
            }
        }
        this.tickingAreaChunks = active.isEmpty() ? null : active;
        if (previous != null) {
            for (long hash : previous) {
                if (!active.contains(hash)) this.unloadChunkRequest(getHashX(hash), getHashZ(hash));
            }
        }
        for (long hash : active) {
            if (previous != null && previous.contains(hash)) continue;
            this.cancelUnloadChunkRequest(hash);
            this.loadChunk(getHashX(hash), getHashZ(hash));
        }
    }

    public boolean loadChunk(int x, int z) {
        return this.loadChunk(x, z, true);
    }

    public boolean loadChunk(int x, int z, boolean generate) {
        long index = Level.chunkHash(x, z);
        LevelProvider levelProvider = this.requireProvider();
        if (levelProvider.isChunkLoaded(index)) {
            BaseFullChunk chunk = levelProvider.getLoadedChunk(index);
            if (chunk != null && this.isOwnThread()) {
                this.replayDeferredChunkWork(chunk);
            }
            return chunk != null;
        }
        return forceLoadChunk(index, x, z, generate) != null;
    }

    private synchronized BaseFullChunk forceLoadChunk(long index, int x, int z, boolean generate) {
        BaseFullChunk chunk = this.requireProvider().getChunk(x, z, generate);

        if (chunk == null) {
            if (generate) {
                throw new IllegalStateException("Could not create new chunk");
            }
            return null;
        }

        return this.finishChunkLoad(index, x, z, chunk);
    }

    /**
     * 区块进入缓存后的共享挂载尾段:事件、实体初始化、光照任务、loader 通知;同步与异步加载路径共用
     * <p>
     * Shared mount tail after a chunk enters the cache: events, entity init, light task, loader callbacks; used by both sync and async load paths
     */
    private BaseFullChunk finishChunkLoad(long index, int x, int z, BaseFullChunk chunk) {
        if (chunk.getProvider() != null) {
            // Persisted ticks historically enter the Level scheduler before ChunkLoadEvent, while
            // entities and block entities remain initialized afterwards by initChunk().
            // 持久化方块刻应在 ChunkLoadEvent 前进入调度器;实体与方块实体仍由事件后的 initChunk 初始化
            this.replayDeferredChunkWork(chunk);
            this.server.getPluginManager().callEvent(new ChunkLoadEvent(chunk, !chunk.isGenerated()));
        } else {
            this.unloadChunk(x, z, false);
            return chunk;
        }

        chunk.initChunk();

        // 旧世界连接/角落位迁移：挂载即重算（光照 population 同款挂载尾段模式），并唤醒邻居重试
        // Legacy connection/corner-bit migration: fix on mount (same tail pattern as light
        // population) and wake neighbours so their four-neighbour gating may now pass
        this.fixLegacyBlockConnections(x, z, chunk);
        this.retryLegacyConnectionFixForNeighbours(x, z);

        if (!chunk.isLightPopulated() && chunk.isPopulated() && this.server.lightUpdates) {
            if (this.chunkLightRetries.containsKey(index)) {
                this.resumePendingLightRetry(index, x, z);
            } else if (!this.chunkPopulationQueue.containsKey(index) && this.plainLightTasks().add(index)) {
                try {
                    this.server.getScheduler().scheduleAsyncTask(InternalPlugin.INSTANCE,
                            new LightPopulationTask(this, chunk));
                } catch (RuntimeException | Error failure) {
                    this.plainLightTasks().remove(index);
                    this.server.getLogger().error("Failed to schedule light population for chunk " + x + ", " + z, failure);
                }
            }
        }

        if (this.isChunkInUse(index)) {
            this.cancelUnloadChunkRequest(index);
            for (ChunkLoader loader : this.getChunkLoaders(x, z)) {
                loader.onChunkLoaded(chunk);
            }
        } else {
            this.unloadQueue.request(index);
        }
        return chunk;
    }

    /**
     * 是否可用异步区块加载(配置开启且 provider 支持非主线程读取)
     * <p>
     * Whether async chunk loading is available (config enabled and provider supports off-thread reads)
     */
    public boolean isAsyncChunkLoadEnabled() {
        if (!this.server.asyncChunkSending || this.asyncChunkLoadExecutor == null) {
            return false;
        }
        LevelProvider levelProvider = this.getProvider();
        return levelProvider != null && levelProvider.isOffThreadChunkReadSupported();
    }

    /**
     * 区块写是否积压(积压时本 tick 暂停继续卸载,削峰;见 provider 的挂起写上限)
     * <p>
     * Whether chunk writes are backlogged (unloading pauses this tick while backlogged; see the provider's pending-write cap)
     */
    public boolean isChunkSaveBacklogged() {
        LevelProvider levelProvider = this.getProvider();
        return levelProvider != null && levelProvider.isChunkSaveBacklogged();
    }

    /**
     * 异步读取和解码，主线程挂载。返回 false 时玩家发送队列应稍后重试。
     * <p>
     * Reads and decodes off-thread, then mounts on the main thread. On rejection the player queue retries later.
     */
    public boolean requestChunkLoadAsync(int x, int z) {
        return this.requestChunkLoadAsync(chunkHash(x, z), null);
    }

    /** 预读可在玩家离开时撤销，普通读取传 null。 / Pass null for a regular read that outlives prefetchers. */
    @ApiStatus.Internal
    public boolean requestChunkLoadAsync(long index, @Nullable Player prefetcher) {
        LevelProvider levelProvider = this.getProvider();
        if (this.chunkLoadsClosing || levelProvider == null || !this.isAsyncChunkLoadEnabled()) {
            return false;
        }

        if (levelProvider.isChunkLoaded(index)) {
            return true;
        }

        PendingChunkLoad load = this.pendingChunkLoads.computeIfAbsent(index, hash -> {
            if (!this.asyncChunkLoadSlots.tryAcquire()) {
                return null;
            }
            PendingChunkLoad pending = new PendingChunkLoad(getHashX(hash), getHashZ(hash), hash, levelProvider);
            pending.prefetchOnly = prefetcher != null;
            try {
                this.asyncChunkLoadExecutor.execute(() -> this.readPendingChunk(pending));
            } catch (RejectedExecutionException e) {
                this.asyncChunkLoadSlots.release();
                return null;
            }
            return pending;
        });
        if (load == null) return false;
        synchronized (this.chunkLoaderRegistryLock) {
            if (load.invalidated) return false;
            if (prefetcher == null) {
                load.prefetchOnly = false;
            } else {
                if (load.prefetchers == null) load.prefetchers = new ReferenceArraySet<>();
                load.prefetchers.add(prefetcher);
            }
        }
        return true;
    }

    private void readPendingChunk(PendingChunkLoad pending) {
        this.runningAsyncChunkLoads.incrementAndGet();
        try {
            if (this.chunkLoadsClosing || pending.invalidated) return;
            pending.chunk = pending.provider.readChunkOffThread(pending.x, pending.z);
        } catch (Throwable t) {
            pending.failure = t;
            this.server.getLogger().error("Failed to read chunk " + pending.x + ", " + pending.z
                    + " asynchronously in level " + getFolderName(), t);
            if (t instanceof Error error) throw error;
        } finally {
            this.completedChunkLoads.add(pending);
            this.asyncChunkLoadSlots.release();
            this.runningAsyncChunkLoads.decrementAndGet();
        }
    }

    private void releaseLastChunkLoader(long index, ChunkLoader loader) {
        PendingChunkLoad pending = this.pendingChunkLoads.get(index);
        if (pending == null) return;
        if (pending.prefetchers != null) pending.prefetchers.remove(loader);
        if (pending.prefetchers == null || pending.prefetchers.isEmpty()) {
            pending.invalidated = true;
        } else {
            pending.prefetchOnly = true;
        }
    }

    @ApiStatus.Internal
    public void cancelChunkPrefetches(Player player) {
        if (this.asyncChunkLoadExecutor == null) return;
        for (PendingChunkLoad pending : this.pendingChunkLoads.values()) {
            synchronized (this.chunkLoaderRegistryLock) {
                Set<Player> owners = pending.prefetchers;
                if (owners == null || !owners.remove(player)) continue;
                // isChunkInUse 可被覆写，返回后再检查是否有人接手。Recheck claims after the virtual call.
                if (!this.isChunkInUse(pending.hash) && pending.prefetchOnly && owners.isEmpty()) {
                    pending.invalidated = true;
                }
            }
        }
    }

    void invalidatePendingChunkLoad(long hash) {
        PendingChunkLoad pending = this.pendingChunkLoads.get(hash);
        if (pending != null) {
            pending.invalidated = true;
        }
    }

    /**
     * 主线程挂载异步读取结果;槽位身份已变化(卸载/替换/同步加载抢先/世界重载)时丢弃解码副本。
     * 读取失败(failure)或磁盘不存在(chunk==null)时挂载空区块,与同步路径 readOrCreateChunk(create=true) 一致,
     * 避免坏区块被玩家 loadQueue 每 tick 重复读取造成磁盘/日志风暴
     * <p>
     * Mount an async read result on the main thread; drops the decoded copy if the slot identity changed (unload/replace/sync load won/level reload).
     * On read failure or absent-on-disk, mounts an empty chunk (matching the sync path readOrCreateChunk(create=true)) so a broken chunk isn't re-read every tick by the player's loadQueue, avoiding a disk/log storm
     */
    synchronized void mountChunk(PendingChunkLoad pending) {
        LevelProvider levelProvider = this.getProvider();
        if (this.chunkLoadsClosing || levelProvider == null || levelProvider.getLevel() == null
            || levelProvider != pending.provider || pending.invalidated
                || levelProvider.isChunkLoaded(pending.hash)) {
            return;
        }

        BaseFullChunk chunk = pending.chunk;
        if (chunk == null) {
            chunk = levelProvider.getEmptyChunk(pending.x, pending.z);
        }

        if (levelProvider.putChunkIfAbsent(pending.x, pending.z, chunk) != null) {
            return;
        }

        this.finishChunkLoad(pending.hash, pending.x, pending.z, chunk);
    }

    /** Whether the chunk is waiting to be unloaded. */
    public boolean isUnloadChunkRequested(long hash) {
        return this.unloadQueue.contains(hash);
    }

    public boolean unloadChunkRequest(int x, int z) {
        return this.unloadChunkRequest(x, z, true);
    }

    public boolean unloadChunkRequest(int x, int z, boolean safe) {
        if ((safe && this.isChunkInUse(x, z)) || this.isSpawnChunk(x, z)) {
            return false;
        }

        this.unloadQueue.request(Level.chunkHash(x, z));

        return true;
    }

    public void cancelUnloadChunkRequest(int x, int z) {
        this.cancelUnloadChunkRequest(Level.chunkHash(x, z));
    }

    public void cancelUnloadChunkRequest(long hash) {
        this.unloadQueue.cancel(hash);
    }

    public boolean unloadChunk(int x, int z) {
        return this.unloadChunk(x, z, true);
    }

    public boolean unloadChunk(int x, int z, boolean safe) {
        return this.unloadChunk(x, z, safe, true);
    }

    public synchronized boolean unloadChunk(int x, int z, boolean safe, boolean trySave) {
        if (safe && this.isChunkInUse(x, z)) {
            return false;
        }

        // 未挂载的异步读取也必须在卸载时失效,避免早退后任务继续读取并重新挂载
        // Invalidate unmounted async reads too, so the early return cannot let them keep reading and remount the chunk
        this.invalidatePendingChunkLoad(Level.chunkHash(x, z));

        if (!this.isChunkLoaded(x, z)) {
            return true;
        }

        BaseFullChunk chunk = this.getChunk(x, z);

        if (chunk != null && chunk.getProvider() != null) {
            ChunkUnloadEvent ev = new ChunkUnloadEvent(chunk);
            this.server.getPluginManager().callEvent(ev);
            if (ev.isCancelled()) {
                return false;
            }
        }

        try {
            LevelProvider levelProvider = this.requireProvider();
            if (chunk != null) {
                if (trySave && this.autoSave) {
                    if (chunk.hasChanged()) {
                        levelProvider.setChunk(x, z, chunk);
                        levelProvider.saveChunk(x, z);
                        this.saveChangedNeighbours(levelProvider, x, z);
                    }
                }
                for (ChunkLoader loader : this.getChunkLoaders(x, z)) {
                    loader.onChunkUnloaded(chunk);
                }
            }
            levelProvider.unloadChunk(x, z, safe);
        } catch (Exception e) {
            MainLogger logger = this.server.getLogger();
            logger.error(this.server.getLanguage().translateString("nukkit.level.chunkUnloadError", e.toString()));
            logger.logException(e);
        }

        return true;
    }

    /**
     * Writes the changed neighbours of a chunk that is being saved on unload.
     *
     * <p>A machine on a chunk border (a hopper feeding a chest across it, a double chest, a hopper
     * chain) moves items between two chunks within one tick. Saving only the unloading chunk leaves
     * its neighbour on disk in the state of the previous save, so a crash before that neighbour is
     * written duplicates or loses everything moved since: a hopper that had pushed a stack into a
     * chest across the border came back with the stack still inside AND the chest full. Saving the
     * changed neighbours in the same pass lands both sides of the border on disk together; a chunk
     * that did not change is skipped, so the extra work is bounded by what the unload queue would
     * have written a moment later anyway.
     */
    private void saveChangedNeighbours(LevelProvider levelProvider, int x, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                int nx = x + dx;
                int nz = z + dz;
                if (!this.isChunkLoaded(nx, nz)) {
                    continue;
                }
                BaseFullChunk neighbour = this.getChunk(nx, nz, false);
                if (neighbour != null && neighbour.hasChanged()) {
                    levelProvider.saveChunk(nx, nz);
                }
            }
        }
    }

    public boolean isSpawnChunk(int X, int Z) {
        Vector3 spawn = this.getSpawnLocation();
        return Math.abs(X - (spawn.getFloorX() >> 4)) <= 1 && Math.abs(Z - (spawn.getFloorZ() >> 4)) <= 1;
    }

    public Position getSafeSpawn() {
        return this.getSafeSpawn(null);
    }

    public Position getSafeSpawn(Vector3 spawn) {
        if (spawn == null) {
            spawn = this.getSpawnLocation();
        }
        if (this.generatorClass == Nether.class && spawn.equals(this.getSpawnLocation())) {
            return findNetherSpawn(spawn);
        }

        Vector3 pos = new Vector3(spawn.getFloorX(), (int) Math.floor(spawn.y + 0.1), spawn.getFloorZ());
        FullChunk chunk = this.getChunk((int) pos.x >> 4, (int) pos.z >> 4, false);
        double y = chunk != null && chunk.isGenerated() ? findSafeSpawnY(chunk, pos) : pos.y + 0.1;
        return new Position(pos.x + 0.5, y, pos.z + 0.5, this);
    }

    private Position findNetherSpawn(Vector3 spawn) {
        // 大片熔岩海可能覆盖数十个区块，向八个方向扩大步长以限制同步生成量。
        // Lava seas can span dozens of chunks. Probe eight directions at increasing distances to bound synchronous generation.
        for (int radius : new int[]{0, 1, 2, 4, 8, 16}) {
            Position safe = findNetherSpawnInRing(spawn, radius);
            if (safe != null) return safe;
        }
        throw new LevelException("No safe landing below the Nether roof near " + spawn);
    }

    private Position findNetherSpawnInRing(Vector3 spawn, int radius) {
        int step = Math.max(1, radius);
        for (int dx = -radius; dx <= radius; dx += step) {
            for (int dz = -radius; dz <= radius; dz += step) {
                if (radius > 0 && dx == 0 && dz == 0) continue;
                BaseFullChunk chunk = getChunk(spawn.getChunkX() + dx, spawn.getChunkZ() + dz, true);
                Position safe = prepareNetherLanding(chunk, spawn);
                if (safe != null) return safe;
            }
        }
        return null;
    }

    private Position prepareNetherLanding(BaseFullChunk chunk, Vector3 spawn) {
        // 内置下界原地生成基础地形。先排除整片实心岩壁和熔岩海，避免逐区块填充。
        // The built-in Nether generates in place. Skip solid rock and lava seas before running population.
        if (!chunk.isGenerated()) new GenerationTask(this, chunk).onRun();
        if (!chunk.isGenerated()) return null;
        Position candidate = findNetherLanding(chunk, spawn);
        if (candidate == null || chunk.isPopulated()) return candidate;

        // 装饰可能占据落点，必须在填充完成后重新选点。
        // Decoration can obstruct the landing, so choose again after population.
        int x = chunk.getX(), z = chunk.getZ();
        if (!reserveChunkPopulation(x, z)) return null;
        try {
            PopulationTask task = new PopulationTask(this, chunk);
            task.onRun();
            task.onCompletion(this.server);
        } catch (RuntimeException | Error failure) {
            abandonChunkPopulation(x, z);
            throw failure;
        }
        return chunk.isPopulated() ? findNetherLanding(chunk, spawn) : null;
    }

    private Position findNetherLanding(FullChunk chunk, Vector3 spawn) {
        Position best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (int column = 0; column < 256; column++) {
            int x = (chunk.getX() << 4) + (column >> 4);
            int z = (chunk.getZ() << 4) + (column & 15);
            int dx = x - spawn.getFloorX(), dz = z - spawn.getFloorZ();
            int distance = dx * dx + dz * dz;
            if (distance >= bestDistance) continue;
            int y = netherLandingY(chunk, column, spawn.getFloorY());
            if (y < 0) continue;
            best = new Position(x + 0.5, y + 0.1, z + 0.5, this);
            if (distance == 0) return best;
            bestDistance = distance;
        }
        return best;
    }

    private int netherLandingY(FullChunk chunk, int column, int targetY) {
        int x = column >> 4, z = column & 15;
        int best = -1, clearance = 0;
        for (int y = Math.min(127, getMaxBlockY()) - 1; y >= 0; y--) {
            int id = chunk.getBlockId(x, y, z);
            if (id == Block.AIR) {
                clearance++;
                continue;
            }
            if (clearance >= 2 && isNetherFloor(id) && hasNetherExit(chunk, column, y)) {
                if (best < 0 || Math.abs(y + 1 - targetY) < Math.abs(best - targetY)) best = y + 1;
                if (y + 1 <= targetY) break;
            }
            clearance = 0;
        }
        return best;
    }

    private static boolean isNetherFloor(int id) {
        return id != Block.MAGMA && Block.isBlockSolidById(id);
    }

    // 熔岩中的单格岩柱也有净空，至少要能向一侧平移一步。
    // A lone pillar in lava also has headroom. Require a safe step to one side.
    private static boolean hasNetherExit(FullChunk chunk, int column, int floorY) {
        for (BlockFace face : Plane.HORIZONTAL) {
            int x = (column >> 4) + face.getXOffset(), z = (column & 15) + face.getZOffset();
            if (x < 0 || x >= 16 || z < 0 || z >= 16) continue;
            if (isNetherFloor(chunk.getBlockId(x, floorY, z))
                    && chunk.getBlockId(x, floorY + 1, z) == Block.AIR
                    && chunk.getBlockId(x, floorY + 2, z) == Block.AIR) return true;
        }
        return false;
    }

    private double findSafeSpawnY(FullChunk chunk, Vector3 pos) {
        int x = (int) pos.x & 0x0f;
        int z = (int) pos.z & 0x0f;
        int minY = this.getMinBlockY();
        int maxY = this.getMaxBlockY();
        int groundY = NukkitMath.clamp((int) pos.y, minY + 1, maxY);
        // 下界顶层的单格空隙会让向上搜索穿过基岩，需先找到两格净空。
        // A one-block gap would push the upward search through the Nether roof.
        boolean belowRoof = groundY >= maxY - 1 && this.isNether();
        int requiredClearance = belowRoof ? 2 : 1;
        int clearance = 0;
        if (!belowRoof && (groundY == maxY || chunk.getBlockId(x, groundY - 1, z) == Block.AIR)) {
            clearance = 1;
        }
        for (; groundY >= minY; --groundY) {
            if (!blocksSpawn(chunk.getBlockState(x, groundY, z), pos, groundY)) {
                clearance++;
            } else if (clearance >= requiredClearance || groundY == minY) {
                break;
            } else {
                clearance = 0;
            }
        }
        if (groundY < minY) {
            return pos.y + 0.1;
        }

        // maxY 是最高方块坐标，玩家可站在其上方，无需读取越界方块。
        // Players can stand above the highest block without reading past the chunk.
        int feetY = groundY + 1;
        for (int y = feetY; y <= maxY && y <= feetY + 1; y++) {
            if (blocksSpawn(chunk.getBlockState(x, y, z), pos, y)) {
                feetY = y + 1;
            }
        }
        return feetY + 0.51;
    }

    private boolean blocksSpawn(int[] state, Vector3 pos, int y) {
        Block block = Block.get(state[0], state[1]);
        if (!block.isWater()) {
            return isFullBlock(block);
        }
        Generator generator = getGenerator();
        if (generator != null && generator.getClass() == Normal.class) {
            // 主世界出生点附近无陆地时，保留水面上方的落点。
            // Keep a world spawn above the surface when there is no nearby dry land.
            Vector3 spawn = requireProvider().getSpawn();
            return pos.getFloorX() == spawn.getFloorX() && pos.getFloorZ() == spawn.getFloorZ()
                    && y == Math.floor(spawn.y + 0.1) - 1;
        }
        return generator instanceof Flat;
    }

    public int getTime() {
        return time;
    }

    public boolean isDaytime() {
        return this.skyLightSubtracted < 4;
    }

    public long getCurrentTick() {
        return this.levelCurrentTick;
    }

    public VibrationManager getVibrationManager() {
        return this.vibrationManager;
    }

    public String getName() {
        return this.requireProvider().getName();
    }

    public String getFolderName() {
        return this.folderName;
    }

    public void setTime(int time) {
        this.time = time;
        this.sendTime();
    }

    public void stopTime() {
        this.stopTime = true;
        this.sendTime();
    }

    public void startTime() {
        this.stopTime = false;
        this.sendTime();
    }

    @Override
    public long getSeed() {
        return this.requireProvider().getSeed();
    }

    public void setSeed(int seed) {
        this.requireProvider().setSeed(seed);
    }

    public boolean populateChunk(int x, int z) {
        return this.populateChunk(x, z, false);
    }

    public boolean populateChunk(int x, int z, boolean force) {
        long index = Level.chunkHash(x, z);
        // PopulationTask publishes its populated flag before height and light work finishes.
        if (this.chunkPopulationQueue.containsKey(index)) {
            return false;
        }
        if (this.chunkLightRetries.containsKey(index)) {
            if (this.getChunkIfLoaded(x, z) == null) {
                this.getChunk(x, z, true);
            }
            this.resumePendingLightRetry(index, x, z);
            return false;
        }

        BaseFullChunk loadedChunk = this.getChunkIfLoaded(x, z);
        if (loadedChunk != null && loadedChunk.isPopulated()) {
            return true;
        }

        if (this.chunkPopulationQueue.size() >= this.chunkPopulationQueueSize && !force) {
            return false;
        }

        BaseFullChunk chunk = this.getChunk(x, z, true);
        if (chunk.isPopulated()) return true;
        if (!reserveChunkPopulation(x, z)) return false;
        try {
            this.server.getScheduler().scheduleAsyncTask(InternalPlugin.INSTANCE, new PopulationTask(this, chunk));
        } catch (RuntimeException | Error failure) {
            this.abandonChunkPopulation(x, z);
            Server server = this.server;
            if (server != null) {
                server.getLogger().error("Failed to schedule population for chunk " + x + ", " + z, failure);
            }
        }
        return false;
    }

    private synchronized boolean reserveChunkPopulation(int x, int z) {
        long index = chunkHash(x, z);
        for (int xx = x - 1; xx <= x + 1; xx++) {
            for (int zz = z - 1; zz <= z + 1; zz++) {
                if (this.chunkPopulationLock.containsKey(chunkHash(xx, zz))) return false;
            }
        }
        if (this.chunkPopulationQueue.putIfAbsent(index, Boolean.TRUE) != null) return false;
        for (int xx = x - 1; xx <= x + 1; xx++) {
            for (int zz = z - 1; zz <= z + 1; zz++) {
                this.chunkPopulationLock.put(chunkHash(xx, zz), Long.valueOf(index));
            }
        }
        return true;
    }

    /**
     * 释放该列 population 队列项与 3×3 锁。
     * <p>
     * Releases the column's population queue entry and 3x3 locks.
     */
    public void abandonChunkPopulation(int x, int z) {
        long index = Level.chunkHash(x, z);
        if (this.chunkPopulationQueue.remove(index) == null) {
            return;
        }
        this.releaseChunkPopulationLocks(x, z);
    }

    /**
     * 将该列转入独立的光照恢复任务。
     * <p>
     * Transfers the column to an independent light-recovery task.
     */
    public void scheduleChunkLightRetry(int x, int z, BaseFullChunk chunk) {
        this.scheduleChunkLightRetry(x, z, chunk, false);
    }

    /**
     * 将该列转入独立的光照恢复任务，完成后可选择重新下发区块。
     * <p>
     * Transfers the column to an independent light-recovery task and optionally re-sends the chunk
     * once relighting finishes.
     */
    public void scheduleChunkLightRetry(int x, int z, BaseFullChunk chunk, boolean resendAfterLight) {
        long index = Level.chunkHash(x, z);
        boolean pending = this.chunkPopulationQueue.containsKey(index);
        ChunkLightRetry retry = this.chunkLightRetries.get(index);
        if (retry != null && retry.busy) {
            return;
        }
        if (retry == null && pending) {
            retry = new ChunkLightRetry();
            this.chunkLightRetries.put(index, retry);
        }
        if (retry != null) {
            this.chunkPopulationQueue.remove(index);
            retry.busy = true;
        }
        Server server = this.server;
        if (server == null) {
            this.pauseChunkLightRetry(x, z);
            return;
        }
        try {
            server.getScheduler().scheduleAsyncTask(InternalPlugin.INSTANCE,
                    new LightPopulationTask(this, chunk, retry, resendAfterLight));
        } catch (RuntimeException | Error failure) {
            this.pauseChunkLightRetry(x, z);
            server.getLogger().error("Failed to schedule light retry for chunk " + x + ", " + z, failure);
        }
    }

    /** 填充队列是否还有空位。<p>Whether the population queue has room for another task. */
    @ApiStatus.Internal
    public boolean canStartPopulation() {
        return this.chunkPopulationQueue.size() < this.chunkPopulationQueueSize;
    }

    public boolean isChunkPopulationBusy(int x, int z) {
        long index = chunkHash(x, z);
        return this.chunkPopulationQueue.containsKey(index) || this.chunkLightRetries.containsKey(index)
                || this.chunkPopulationLock.containsKey(index);
    }

    /**
     * 检查会改写 3×3 光源快照的任务。重试仍持有中心的补光标记，故由首次提交单独检查该标记。
     * <p>
     * Checks for writers to the 3×3 light sources. Retries own the center marker, checked only on admission.
     */
    public boolean isStructureLightAreaBusy(int x, int z) {
        if (this.isChunkPopulationBusy(x, z)) return true;
        LongSet active = this.plainLightTasks();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                long index = chunkHash(x + dx, z + dz);
                ChunkLightRetry retry = this.chunkLightRetries.get(index);
                // 相隔两列的填充也能借用光源列；同样距离的补光只写各自的中心。
                // A population two chunks away can borrow this neighbour. A relight only writes its center.
                if (active.contains(index) || (retry != null && retry.busy) || this.chunkPopulationQueue.containsKey(index)
                        || this.chunkPopulationLock.getOrDefault(index, index) != index) return true;
            }
        }
        return false;
    }

    /**
     * 为已写入的结构区块强制重算光照并重发；列仍被 population 或光照任务占用时返回 false。
     * <p>
     * Forces a relight and resend for a written structure chunk; returns false while the column is
     * still owned by a population or light task. No receipt is created, so the task is never short-
     * circuited by the chunk's stale {@code lightPopulated} flag.
     */
    public boolean tryScheduleStructureRelight(int x, int z, BaseFullChunk chunk) {
        return this.tryScheduleStructureRelight(x, z, chunk, null);
    }

    /**
     * 与 {@link #tryScheduleStructureRelight(int, int, BaseFullChunk)} 相同，并在任务链结束（成功或最终失败）
     * 时在世界所属线程回调一次，供结构闸门决定是否继续重试。
     * <p>
     * Same as {@link #tryScheduleStructureRelight(int, int, BaseFullChunk)}, and reports the task
     * chain's final outcome once on the owning thread so the structure gate can retry after a failure.
     */
    public boolean tryScheduleStructureRelight(int x, int z, BaseFullChunk chunk, Consumer<Boolean> onFinished) {
        if (chunk == null || !chunk.isPopulated()) {
            return false;
        }
        long index = chunkHash(x, z);
        Server server = this.server;
        if (server == null || this.isStructureLightAreaBusy(x, z) || !this.plainLightTasks().add(index)) {
            return false;
        }
        try {
            server.getScheduler().scheduleAsyncTask(InternalPlugin.INSTANCE,
                    new LightPopulationTask(this, chunk, null, true, success -> {
                        this.plainLightTasks().remove(index);
                        if (onFinished != null) {
                            onFinished.accept(success);
                        } else if (!success) {
                            server.getLogger().error("Structure relight failed for chunk " + x + ", " + z);
                        }
                    }));
            return true;
        } catch (RuntimeException | Error failure) {
            this.plainLightTasks().remove(index);
            server.getLogger().error("Failed to schedule structure relight for chunk " + x + ", " + z, failure);
            return false;
        }
    }

    /**
     * 无回执普通补光任务结束时清除占用标记，避免结构重照闸门永久避让。
     * <p>
     * Clears the ordinary receipt-less light task marker when the task chain ends, so the structure
     * relight gate does not avoid the column forever.
     */
    public void unmarkPlainLightTask(int x, int z) {
        this.plainLightTasks().remove(Level.chunkHash(x, z));
    }

    public void pauseChunkLightRetry(int x, int z) {
        long index = Level.chunkHash(x, z);
        ChunkLightRetry retry = this.chunkLightRetries.get(index);
        if (retry == null) {
            return;
        }
        retry.busy = false;
        this.releaseChunkPopulationLocks(x, z);
    }

    public boolean isChunkLightRetryCurrent(int x, int z, Object receipt) {
        return receipt != null && this.chunkLightRetries.get(Level.chunkHash(x, z)) == receipt;
    }

    public void pauseChunkLightRetry(int x, int z, Object receipt) {
        if (this.isChunkLightRetryCurrent(x, z, receipt)) {
            this.pauseChunkLightRetry(x, z);
        }
    }

    /** 完成光照恢复并放行该列。<p>Finishes light recovery and admits the column. */
    public boolean completeChunkLightRetry(int x, int z, BaseFullChunk chunk, Object receipt) {
        if (this.isChunkLightRetryCurrent(x, z, receipt) && chunk.isLightPopulated()) {
            long index = Level.chunkHash(x, z);
            if (this.chunkPopulationLock.getOrDefault(index, index) != index) {
                return false;
            }
            this.generateChunkCallback(x, z, chunk, false, true);
            return true;
        }
        return false;
    }

    /**
     * 仅释放仍属于该列的 3×3 population 锁。
     * <p>
     * Releases only 3x3 population locks still owned by the column.
     */
    public void releaseChunkPopulationLocks(int x, int z) {
        long owner = Level.chunkHash(x, z);
        for (int xx = -1; xx <= 1; ++xx) {
            for (int zz = -1; zz <= 1; ++zz) {
                long index = Level.chunkHash(x + xx, z + zz);
                this.chunkPopulationLock.remove(index, owner);
            }
        }
    }

    private void resumePendingLightRetry(long index, int x, int z) {
        ChunkLightRetry retry = this.chunkLightRetries.get(index);
        if (retry == null || retry.busy) {
            return;
        }
        BaseFullChunk chunk = this.getChunkIfLoaded(x, z);
        if (chunk == null) {
            return;
        }
        if (chunk.isLightPopulated()) {
            this.completeChunkLightRetry(x, z, chunk, retry);
            return;
        }
        if (!chunk.isPopulated()) {
            this.chunkLightRetries.remove(index);
            this.releaseChunkPopulationLocks(x, z);
            return;
        }
        this.scheduleChunkLightRetry(x, z, chunk);
    }

    public void generateChunk(int x, int z) {
        this.generateChunk(x, z, false);
    }

    public void generateChunk(int x, int z, boolean force) {
        if (this.chunkGenerationQueue.size() >= this.chunkGenerationQueueSize && !force) {
            return;
        }

        long index = Level.chunkHash(x, z);
        if (this.chunkGenerationQueue.putIfAbsent(index, Boolean.TRUE) == null) {
            GenerationTask task = new GenerationTask(this, this.getChunk(x, z, true));
            this.server.getScheduler().scheduleAsyncTask(InternalPlugin.INSTANCE, task);
        }
    }

    public void regenerateChunk(int x, int z) {
        this.unloadChunk(x, z, false, false);
        this.cancelUnloadChunkRequest(x, z);
        LevelProvider levelProvider = requireProvider();
        levelProvider.setChunk(x, z, levelProvider.getEmptyChunk(x, z));
        this.generateChunk(x, z, true);
    }

    /**
     * Ticks between two chunk garbage collections of the same level.
     */
    public static final int CHUNK_GC_PERIOD = 100;

    /**
     * Whether this level collects chunk garbage on the given server tick. Each level collects once per
     * {@link #CHUNK_GC_PERIOD} ticks at its own phase, so the levels no longer collect all in one tick -
     * the tick that also runs the spawner, the autosave and every other 100/200/1200-tick task.
     */
    public boolean isChunkGarbageCollectionTick(int tick) {
        return Math.floorMod(tick, CHUNK_GC_PERIOD) == chunkGarbageCollectionPhase(this.levelId);
    }

    /**
     * Phase 1..99 of a level's chunk garbage collection, never 0: 0 is the phase every period of the server
     * divisible by 100 shares. Level ids walk the golden-ratio sequence, so consecutive ids land far apart.
     */
    static int chunkGarbageCollectionPhase(int levelId) {
        double spread = (levelId * 0.6180339887498949) % 1.0;
        return 1 + (int) (spread * (CHUNK_GC_PERIOD - 1));
    }

    public void doChunkGarbageCollection() {
        // Remove all invalid block entities
        if (!blockEntities.isEmpty()) {
            Iterator<BlockEntity> iter = blockEntities.values().iterator();
            while (iter.hasNext()) {
                BlockEntity blockEntity = iter.next();
                if (blockEntity != null) {
                    if (!blockEntity.isValid()) {
                        iter.remove();
                        blockEntity.close();
                    }
                } else {
                    iter.remove();
                }
            }
        }

        LevelProvider levelProvider = this.requireProvider();
        for (long index : levelProvider.getLoadedChunkHashes()) {
            if (!this.isUnloadChunkRequested(index)) {
                int X = getHashX(index);
                int Z = getHashZ(index);
                if (!this.isSpawnChunk(X, Z)) {
                    this.unloadChunkRequest(X, Z, true);
                }
            }
        }

        levelProvider.doGarbageCollection();
    }


    public void doGarbageCollection(long allocatedTime) {
        long start = System.currentTimeMillis();
        if (unloadChunks(allocatedTime, false)) {
            allocatedTime -= (System.currentTimeMillis() - start);
            provider.doGarbageCollection(allocatedTime);
        }
    }

    public void unloadChunks() {
        this.unloadChunks(false);
    }

    /** 强制卸载忽略宽限期、写积压与单次计数，清空调用时的队列快照；命令 /gc 依赖此行为 / A forced pass ignores grace, backlog and the count cap and walks the snapshot taken when it starts. */
    public void unloadChunks(boolean force) {
        this.unloadChunks(50, force);
    }

    /**
     * @param maxUnload 非 force 时单次最多卸载数 / per-pass cap unless forced
     * @param force     忽略宽限期、写积压与计数 / ignore grace, backlog and the cap
     */
    public void unloadChunks(int maxUnload, boolean force) {
        if (server.holdWorldSave && !force && this.saveOnUnloadEnabled) {
            return;
        }
        if (!force && this.isChunkSaveBacklogged()) {
            return;
        }

        this.unloadQueue.drain(this.unloadTarget, force, maxUnload, Long.MAX_VALUE);
    }

    /**
     * @param allocatedTime 本次卸载可用的毫秒数 / milliseconds this pass may use
     * @param force         忽略宽限期、写积压与计数 / ignore grace, backlog and the count cap
     * @return true 表示还有剩余预算给 provider GC / true when budget remains for the provider GC
     */
    private boolean unloadChunks(long allocatedTime, boolean force) {
        if (server.holdWorldSave && !force && this.saveOnUnloadEnabled) {
            return false;
        }
        // 写积压时本 tick 暂停卸载(unloadQueue 保留,下 tick 重试);返回 true 让 provider GC 继续用剩余预算
        // Pause unloading this tick while writes are backlogged (unloadQueue kept, retried next tick); return true so provider GC still uses the remaining budget
        if (!force && this.isChunkSaveBacklogged()) {
            return true;
        }

        return this.unloadQueue.drain(this.unloadTarget, force, Integer.MAX_VALUE,
                this.unloadQueue.now() + allocatedTime);
    }

    @Override
    public void setMetadata(String metadataKey, MetadataValue newMetadataValue) throws Exception {
        this.server.getLevelMetadata().setMetadata(this, metadataKey, newMetadataValue);
    }

    @Override
    public List<MetadataValue> getMetadata(String metadataKey) throws Exception {
        return this.server.getLevelMetadata().getMetadata(this, metadataKey);
    }

    @Override
    public boolean hasMetadata(String metadataKey) throws Exception {
        return this.server.getLevelMetadata().hasMetadata(this, metadataKey);
    }

    @Override
    public void removeMetadata(String metadataKey, Plugin owningPlugin) throws Exception {
        this.server.getLevelMetadata().removeMetadata(this, metadataKey, owningPlugin);
    }

    @SuppressWarnings("unused")
    public void addPlayerMovement(Entity entity, double x, double y, double z, double yaw, double pitch, double headYaw) {
        MovePlayerPacket pk = new MovePlayerPacket();
        pk.eid = entity.getId();
        pk.x = (float) x;
        pk.y = (float) y;
        pk.z = (float) z;
        pk.yaw = (float) yaw;
        pk.headYaw = (float) headYaw;
        pk.pitch = (float) pitch;
        pk.onGround = entity.onGround;

        if (entity.riding != null) {
            pk.ridingEid = entity.riding.getId();
            pk.mode = MovePlayerPacket.MODE_PITCH;
        }

        Server.broadcastPacket(entity.getViewers().values(), pk);
    }

    public void addEntityMovement(Entity entity, double x, double y, double z, double yaw, double pitch, double headYaw) {
        MoveEntityDeltaPacket pk2 = new MoveEntityDeltaPacket();
        pk2.eid = entity.getId();
        if (entity.lastX != x) {
            pk2.x = (float) x;
            pk2.flags |= MoveEntityDeltaPacket.FLAG_HAS_X;
        }
        // lastY is the raw position, while y may include the entity's base offset
        if (entity.lastY != entity.y) {
            pk2.y = (float) y;
            pk2.flags |= MoveEntityDeltaPacket.FLAG_HAS_Y;
        }
        if (entity.lastZ != z) {
            pk2.z = (float) z;
            pk2.flags |= MoveEntityDeltaPacket.FLAG_HAS_Z;
        }
        if (entity.lastPitch != pitch) {
            pk2.pitchDelta = (float) pitch;
            pk2.flags |= MoveEntityDeltaPacket.FLAG_HAS_PITCH;
        }
        double yawOffset = entity instanceof EntityEnderDragon ? EntityEnderDragon.MODEL_YAW_OFFSET : 0;
        if (entity.lastYaw != yaw) {
            pk2.yawDelta = (float) (yaw + yawOffset);
            pk2.flags |= MoveEntityDeltaPacket.FLAG_HAS_YAW;
        }
        if (entity.lastHeadYaw != headYaw) {
            pk2.headYawDelta = (float) (headYaw + yawOffset);
            pk2.flags |= MoveEntityDeltaPacket.FLAG_HAS_HEAD_YAW;
        }
        if (entity.onGround) {
            pk2.flags |= MoveEntityDeltaPacket.FLAG_ON_GROUND;
        }

        MoveEntityAbsolutePacket pk = null; // Lazily created for legacy clients only
        for (Player p : entity.getViewers().values()) {
            if (p.protocol < ProtocolInfo.v1_16_100) {
                if (pk == null) {
                    pk = new MoveEntityAbsolutePacket();
                    pk.eid = entity.getId();
                    pk.x = x;
                    pk.y = y;
                    pk.z = z;
                    pk.yaw = yaw + yawOffset;
                    pk.headYaw = headYaw + yawOffset;
                    pk.pitch = pitch;
                    pk.onGround = entity.onGround;
                }
                p.dataPacket(pk);
            } else {
                p.dataPacket(pk2);
            }
        }
    }

    public boolean isRaining() {
        return this.raining;
    }

    public boolean setRaining(boolean raining) {
        return this.setRaining(raining, ThreadLocalRandom.current().nextInt(50000) + 10000);
    }

    public boolean setRaining(boolean raining, int intensity) {
        WeatherChangeEvent ev = new WeatherChangeEvent(this, raining, intensity);
        this.server.getPluginManager().callEvent(ev);

        if (ev.isCancelled()) {
            return false;
        }

        this.raining = raining;
        this.rainingIntensity = ev.getIntensity();

        LevelEventPacket pk = new LevelEventPacket();
        // These numbers are from Minecraft

        if (raining) {
            pk.evid = LevelEventPacket.EVENT_START_RAIN;
            pk.data = this.rainingIntensity;
            setRainTime(Utils.random.nextInt(12000) + 12000);
        } else {
            pk.evid = LevelEventPacket.EVENT_STOP_RAIN;
            setRainTime(Utils.random.nextInt(168000) + 12000);
        }

        Server.broadcastPacket(this.getPlayers().values(), pk);

        return true;
    }

    public int getRainingIntensity() {
        return rainingIntensity;
    }

    public int getRainTime() {
        return this.rainTime;
    }

    public void setRainTime(int rainTime) {
        this.rainTime = rainTime;
    }

    public boolean isThundering() {
        return raining && this.thundering;
    }

    public boolean setThundering(boolean thundering) {
        ThunderChangeEvent ev = new ThunderChangeEvent(this, thundering);
        this.server.getPluginManager().callEvent(ev);

        if (ev.isCancelled()) {
            return false;
        }

        if (thundering && !raining) {
            setRaining(true);
        }

        this.thundering = thundering;

        LevelEventPacket pk = new LevelEventPacket();
        // These numbers are from Minecraft
        if (thundering) {
            pk.evid = LevelEventPacket.EVENT_START_THUNDER;
            int time = Utils.random.nextInt(12000) + 3600;
            pk.data = time;
            setThunderTime(time);
        } else {
            pk.evid = LevelEventPacket.EVENT_STOP_THUNDER;
            setThunderTime(Utils.random.nextInt(168000) + 12000);
        }

        Server.broadcastPacket(this.getPlayers().values(), pk);

        return true;
    }

    public int getThunderTime() {
        return this.thunderTime;
    }

    public void setThunderTime(int thunderTime) {
        this.thunderTime = thunderTime;
    }

    public void sendWeather(Player[] players) {
        if (players == null) {
            players = this.getPlayers().values().toArray(Player.EMPTY_ARRAY);
        }

        LevelEventPacket pk = new LevelEventPacket();

        if (this.raining) {
            pk.evid = LevelEventPacket.EVENT_START_RAIN;
            pk.data = this.rainingIntensity;
        } else {
            pk.evid = LevelEventPacket.EVENT_STOP_RAIN;
        }

        Server.broadcastPacket(players, pk);

        if (this.isThundering()) {
            pk.evid = LevelEventPacket.EVENT_START_THUNDER;
            pk.data = this.thunderTime;
        } else {
            pk.evid = LevelEventPacket.EVENT_STOP_THUNDER;
        }

        Server.broadcastPacket(players, pk);
    }

    public void sendWeather(Player player) {
        if (player != null) {
            this.sendWeather(new Player[]{player});
        }
    }

    public void sendWeather(Collection<Player> players) {
        if (players == null) {
            players = this.getPlayers().values();
        }
        this.sendWeather(players.toArray(Player.EMPTY_ARRAY));
    }

    public void setDimensionData(DimensionData data) {
        this.dimensionData = data;
    }

    public DimensionData getDimensionData() {
        return this.dimensionData;
    }

    public int getDimension() {
        return this.dimensionData.getDimensionId();
    }

    public final boolean isOverWorld() {
        return this.getDimension() == DIMENSION_OVERWORLD;
    }

    public final boolean isNether() {
        return this.getDimension() == DIMENSION_NETHER;
    }

    public final boolean isTheEnd() {
        return this.getDimension() == DIMENSION_THE_END;
    }

    public final boolean isYInRange(int y) {
        return y >= getMinBlockY() && y <= getMaxBlockY();
    }

    public final boolean isYInRange(double y) {
        return y >= getMinBlockY() && y <= getMaxBlockY();
    }

    @Override
    public int getMinBlockY() {
        return this.requireProvider().getMinBlockY();
    }

    @Override
    public int getMaxBlockY() {
        return this.requireProvider().getMaxBlockY();
    }

    private int ensureY(final int y) {
        return Math.max(Math.min(y, this.getMaxBlockY()), this.getMinBlockY());
    }

    /**
     * Check if a block can see the sky (no non-air blocks above it).
     */
    public boolean canBlockSeeSky(Vector3 pos) {
        return pos.getFloorY() >= this.getHighestBlockAt(pos.getFloorX(), pos.getFloorZ());
    }

    /**
     * Check if a block can see the sky (no non-air blocks above it).
     */
    public boolean canBlockSeeSky(Block block) {
        return (int) block.getY() >= this.getHighestBlockAt((int) block.getX(), (int) block.getZ());
    }

    private static final BlockFace[] REDSTONE_POWER_FACES = BlockFace.values();

    public int getStrongPower(Vector3 pos, BlockFace direction) {
        return this.getBlock(pos).getStrongPower(direction);
    }

    public int getStrongPower(Vector3 pos) {
        int i = 0;

        for (BlockFace face : REDSTONE_POWER_FACES) {
            i = Math.max(i, this.getStrongPower(pos.getSideVec(face), face));

            if (i >= 15) {
                return i;
            }
        }

        return i;
    }

    public boolean isSidePowered(Vector3 pos, BlockFace face) {
        return this.getRedstonePower(pos, face) > 0;
    }

    public int getRedstonePower(Vector3 pos, BlockFace face) {
        Block block = this.getBlock(pos);
        return block.isNormalBlock() ? this.getStrongPower(pos) : block.getWeakPower(face);
    }

    public boolean isBlockPowered(Vector3 pos) {
        for (BlockFace face : REDSTONE_POWER_FACES) {
            if (this.getRedstonePower(pos.getSideVec(face), face) > 0) {
                return true;
            }
        }
        return false;
    }

    public int isBlockIndirectlyGettingPowered(Vector3 pos) {
        int power = 0;

        for (BlockFace face : REDSTONE_POWER_FACES) {
            int blockPower = this.getRedstonePower(pos.getSideVec(face), face);

            if (blockPower >= 15) {
                return 15;
            }

            if (blockPower > power) {
                power = blockPower;
            }
        }

        return power;
    }

    public boolean isAreaLoaded(AxisAlignedBB bb) {
        if (bb.getMaxY() < this.getMinBlockY() || bb.getMinY() >= this.getMaxBlockY()) {
            return false;
        }
        double minBlockX = bb.getMinX();
        double minBlockZ = bb.getMinZ();
        double maxBlockX = bb.getMaxX();
        double maxBlockZ = bb.getMaxZ();
        int minX = NukkitMath.floorDouble(minBlockX) >> 4;
        int minZ = NukkitMath.floorDouble(minBlockZ) >> 4;
        // Scheduled block checks use a point-sized area. Keep this optimization
        // inside the virtual method so custom levels can still override it.
        if (minBlockX == maxBlockX && minBlockZ == maxBlockZ) {
            return this.isChunkLoaded(minX, minZ);
        }
        int maxX = NukkitMath.floorDouble(maxBlockX) >> 4;
        int maxZ = NukkitMath.floorDouble(maxBlockZ) >> 4;

        for (int x = minX; x <= maxX; ++x) {
            for (int z = minZ; z <= maxZ; ++z) {
                if (!this.isChunkLoaded(x, z)) {
                    return false;
                }
            }
        }

        return true;
    }

    public void addLevelEvent(Vector3 pos, int event) {
        this.addLevelEvent(pos, event, 0);
    }

    public void addLevelEvent(Vector3 pos, int event, int data) {
        LevelEventPacket pk = new LevelEventPacket();
        pk.evid = event;
        pk.x = (float) pos.x;
        pk.y = (float) pos.y;
        pk.z = (float) pos.z;
        pk.data = data;

        addChunkPacket(pos.getFloorX() >> 4, pos.getFloorZ() >> 4, pk);
    }

    private int getUpdateLCG() {
        return (this.updateLCG = (this.updateLCG * 3) ^ LCG_CONSTANT);
    }

    public boolean randomTickingEnabled() {
        return this.randomTickingEnabled;
    }

    public boolean isAnimalSpawningAllowedByTime() {
        int time = this.getTime() % TIME_FULL;
        return time < 13184 || time > 22800;
    }

    public boolean isMobSpawningAllowedByTime() {
        int time = this.getTime() % TIME_FULL;
        return time > 13184 && time < 22800;
    }

    public boolean shouldMobBurn(BaseEntity entity) {
        int time = this.getTime() % TIME_FULL;
        return !entity.isOnFire() && !this.raining && !entity.isBaby() && (time < 12567 || time > 23450) && !entity.isInsideOfWater() && entity.canSeeSky();
    }

    public boolean isMobSpawningAllowed() {
        return !Server.disabledSpawnWorlds.contains(getName()) && gameRules.getBoolean(GameRule.DO_MOB_SPAWNING);
    }

    public boolean antiXrayEnabled() {
        return this.antiXray;
    }

    public boolean createPortal(Block target, boolean fireCharge) {
        if (this.getDimension() == DIMENSION_THE_END) return false;
        final int maxPortalSize = 23;
        final int targX = target.getFloorX();
        final int targY = target.getFloorY();
        final int targZ = target.getFloorZ();
        //check if there's air above (at least 3 blocks)
        for (int i = 1; i < 4; i++) {
            if (this.getBlockIdAt(targX, targY + i, targZ) != BlockID.AIR) {
                return false;
            }
        }
        int sizePosX = 0;
        int sizeNegX = 0;
        int sizePosZ = 0;
        int sizeNegZ = 0;
        for (int i = 1; i < maxPortalSize; i++) {
            if (this.getBlockIdAt(targX + i, targY, targZ) == BlockID.OBSIDIAN) {
                sizePosX++;
            } else {
                break;
            }
        }
        for (int i = 1; i < maxPortalSize; i++) {
            if (this.getBlockIdAt(targX - i, targY, targZ) == BlockID.OBSIDIAN) {
                sizeNegX++;
            } else {
                break;
            }
        }
        for (int i = 1; i < maxPortalSize; i++) {
            if (this.getBlockIdAt(targX, targY, targZ + i) == BlockID.OBSIDIAN) {
                sizePosZ++;
            } else {
                break;
            }
        }
        for (int i = 1; i < maxPortalSize; i++) {
            if (this.getBlockIdAt(targX, targY, targZ - i) == BlockID.OBSIDIAN) {
                sizeNegZ++;
            } else {
                break;
            }
        }
        //plus one for target block
        int sizeX = sizePosX + sizeNegX + 1;
        int sizeZ = sizePosZ + sizeNegZ + 1;
        if (sizeX >= 2 && sizeX <= maxPortalSize) {
            //start scan from 1 block above base
            //find pillar or end of portal to start scan
            int scanX = targX;
            int scanY = targY + 1;
            for (int i = 0; i < sizePosX + 1; i++) {
                //this must be air
                if (this.getBlockIdAt(scanX + i, scanY, targZ) != BlockID.AIR) {
                    return false;
                }
                if (this.getBlockIdAt(scanX + i + 1, scanY, targZ) == BlockID.OBSIDIAN) {
                    scanX += i;
                    break;
                }
            }
            //make sure that the above loop finished
            if (this.getBlockIdAt(scanX + 1, scanY, targZ) != BlockID.OBSIDIAN) {
                return false;
            }

            int innerWidth = 0;
            LOOP:
            for (int i = 0; i < 21; i++) {
                int id = this.getBlockIdAt(scanX - i, scanY, targZ);
                switch (id) {
                    case BlockID.AIR:
                        innerWidth++;
                        break;
                    case BlockID.OBSIDIAN:
                        break LOOP;
                    default:
                        return false;
                }
            }
            int innerHeight = 0;
            LOOP:
            for (int i = 0; i < 21; i++) {
                int id = this.getBlockIdAt(scanX, scanY + i, targZ);
                switch (id) {
                    case BlockID.AIR:
                        innerHeight++;
                        break;
                    case BlockID.OBSIDIAN:
                        break LOOP;
                    default:
                        return false;
                }
            }
            if (!(innerWidth <= 21
                    && innerWidth >= 2
                    && innerHeight <= 21
                    && innerHeight >= 3)) {
                return false;
            }

            for (int height = 0; height < innerHeight + 1; height++) {
                if (height == innerHeight) {
                    for (int width = 0; width < innerWidth; width++) {
                        if (this.getBlockIdAt(scanX - width, scanY + height, targZ) != BlockID.OBSIDIAN) {
                            return false;
                        }
                    }
                } else {
                    if (this.getBlockIdAt(scanX + 1, scanY + height, targZ) != BlockID.OBSIDIAN
                            || this.getBlockIdAt(scanX - innerWidth, scanY + height, targZ) != BlockID.OBSIDIAN) {
                        return false;
                    }

                    for (int width = 0; width < innerWidth; width++) {
                        if (this.getBlockIdAt(scanX - width, scanY + height, targZ) != BlockID.AIR) {
                            return false;
                        }
                    }
                }
            }

            for (int height = 0; height < innerHeight; height++) {
                for (int width = 0; width < innerWidth; width++) {
                    this.setBlock(new Vector3(scanX - width, scanY + height, targZ), Block.get(BlockID.NETHER_PORTAL));
                }
            }

            if (fireCharge) {
                this.addSoundToViewers(target, cn.nukkit.level.Sound.MOB_GHAST_FIREBALL);
            } else {
                this.addLevelSoundEvent(target, LevelSoundEventPacket.SOUND_IGNITE);
            }
            return true;
        } else if (sizeZ >= 2 && sizeZ <= maxPortalSize) {
            //start scan from 1 block above base
            //find pillar or end of portal to start scan
            int scanY = targY + 1;
            int scanZ = targZ;
            for (int i = 0; i < sizePosZ + 1; i++) {
                //this must be air
                if (this.getBlockIdAt(targX, scanY, scanZ + i) != BlockID.AIR) {
                    return false;
                }
                if (this.getBlockIdAt(targX, scanY, scanZ + i + 1) == BlockID.OBSIDIAN) {
                    scanZ += i;
                    break;
                }
            }
            //make sure that the above loop finished
            if (this.getBlockIdAt(targX, scanY, scanZ + 1) != BlockID.OBSIDIAN) {
                return false;
            }

            int innerWidth = 0;
            LOOP:
            for (int i = 0; i < 21; i++) {
                int id = this.getBlockIdAt(targX, scanY, scanZ - i);
                switch (id) {
                    case BlockID.AIR:
                        innerWidth++;
                        break;
                    case BlockID.OBSIDIAN:
                        break LOOP;
                    default:
                        return false;
                }
            }
            int innerHeight = 0;
            LOOP:
            for (int i = 0; i < 21; i++) {
                int id = this.getBlockIdAt(targX, scanY + i, scanZ);
                switch (id) {
                    case BlockID.AIR:
                        innerHeight++;
                        break;
                    case BlockID.OBSIDIAN:
                        break LOOP;
                    default:
                        return false;
                }
            }
            if (!(innerWidth <= 21
                    && innerWidth >= 2
                    && innerHeight <= 21
                    && innerHeight >= 3)) {
                return false;
            }

            for (int height = 0; height < innerHeight + 1; height++) {
                if (height == innerHeight) {
                    for (int width = 0; width < innerWidth; width++) {
                        if (this.getBlockIdAt(targX, scanY + height, scanZ - width) != BlockID.OBSIDIAN) {
                            return false;
                        }
                    }
                } else {
                    if (this.getBlockIdAt(targX, scanY + height, scanZ + 1) != BlockID.OBSIDIAN
                            || this.getBlockIdAt(targX, scanY + height, scanZ - innerWidth) != BlockID.OBSIDIAN) {
                        return false;
                    }

                    for (int width = 0; width < innerWidth; width++) {
                        if (this.getBlockIdAt(targX, scanY + height, scanZ - width) != BlockID.AIR) {
                            return false;
                        }
                    }
                }
            }

            for (int height = 0; height < innerHeight; height++) {
                for (int width = 0; width < innerWidth; width++) {
                    this.setBlock(new Vector3(targX, scanY + height, scanZ - width), Block.get(BlockID.NETHER_PORTAL));
                }
            }

            if (fireCharge) {
                this.addSoundToViewers(target, cn.nukkit.level.Sound.MOB_GHAST_FIREBALL);
            } else {
                this.addLevelSoundEvent(target, LevelSoundEventPacket.SOUND_IGNITE);
            }
            return true;
        }

        return false;
    }

    public Position calculatePortalMirror(Vector3 portal) {
        return this.calculatePortalMirror(portal, null);
    }

    /**
     * Mirrors a portal position onto the paired dimension.
     *
     * @param overworld world a return trip from the Nether should land in, or {@code null}
     *                  to fall back to the server's default level
     */
    public Position calculatePortalMirror(Vector3 portal, Level overworld) {
        Level nether = Server.getInstance().getNetherWorld(this.getName());
        boolean fromNether = this.getDimension() == DIMENSION_NETHER || this == nether;
        Level target;
        if (fromNether) {
            target = overworld != null && overworld != this && overworld.getDimension() != DIMENSION_NETHER
                    ? overworld
                    : Server.getInstance().getDefaultLevel();
            if (target == null || target == this) {
                return null;
            }
        } else {
            if (nether == null) {
                return null;
            }
            target = nether;
        }

        double x;
        double z;
        int minY = 70;
        int maxY = fromNether ? 246 : 118;
        if (target.getMaxBlockY() > 0) {
            int safeMin = target.getMinBlockY() + 1;
            int safeMax = target.getMaxBlockY() - 10;
            if (safeMax >= safeMin) {
                minY = Math.max(safeMin, Math.min(minY, safeMax));
                maxY = Math.min(safeMax, Math.max(minY, maxY));
            }
        }
        double y = NukkitMath.clamp(portal.getFloorY(), minY, maxY);
        if (fromNether) {
            x = portal.getFloorX() << 3;
            z = portal.getFloorZ() << 3;
        } else {
            x = portal.getFloorX() >> 3;
            z = portal.getFloorZ() >> 3;
        }
        return new Position(x, y, z, target);
    }

    public boolean isBlockWaterloggedAt(FullChunk chunk, int x, int y, int z) {
        if (chunk == null || y < this.getMinBlockY() || y > this.getMaxBlockY()) {
            return false;
        }
        int block = chunk.getBlockId(x & 0x0f, y, z & 0x0f, BlockLayer.WATERLOGGED);
        return Block.isWater(block);
    }

    public boolean isRayCollidingWithBlocks(double srcX, double srcY, double srcZ, double dstX, double dstY, double dstZ, double stepSize) {
        Vector3 direction = new Vector3(dstX - srcX, dstY - srcY, dstZ - srcZ);
        double length = direction.length();
        Vector3 normalizedDirection = direction.divide(length);

        for (double t = 0.0; t < length; t += stepSize) {
            int x = (int) Math.round(srcX + normalizedDirection.x * t);
            int y = (int) Math.round(srcY + normalizedDirection.y * t);
            int z = (int) Math.round(srcZ + normalizedDirection.z * t);

            Block block = getBlock(x, y, z);
            if (block != null && block.getCollisionBoundingBox() != null) {
                AxisAlignedBB bb = block.getCollisionBoundingBox();
                if (bb.isVectorInside(x, y, z)) {
                    return true;
                }
            }
        }

        return false; // No collision with any blocks
    }

    public float getBlockDensity(Vector3 source, AxisAlignedBB boundingBox) {
        double xInterval = 1 / ((boundingBox.getMaxX() - boundingBox.getMinX()) * 2 + 1);
        double yInterval = 1 / ((boundingBox.getMaxY() - boundingBox.getMinY()) * 2 + 1);
        double zInterval = 1 / ((boundingBox.getMaxZ() - boundingBox.getMinZ()) * 2 + 1);
        double xOffset = (1 - Math.floor(1 / xInterval) * xInterval) / 2;
        double zOffset = (1 - Math.floor(1 / zInterval) * zInterval) / 2;

        if (xInterval >= 0 && yInterval >= 0 && zInterval >= 0) {
            int visibleBlocks = 0;
            int totalBlocks = 0;

            for (float x = 0; x <= 1; x = (float) ((double) x + xInterval)) {
                for (float y = 0; y <= 1; y = (float) ((double) y + yInterval)) {
                    for (float z = 0; z <= 1; z = (float) ((double) z + zInterval)) {
                        double blockX = boundingBox.getMinX() + (boundingBox.getMaxX() - boundingBox.getMinX()) * (double) x;
                        double blockY = boundingBox.getMinY() + (boundingBox.getMaxY() - boundingBox.getMinY()) * (double) y;
                        double blockZ = boundingBox.getMinZ() + (boundingBox.getMaxZ() - boundingBox.getMinZ()) * (double) z;

                        if (this.isRayCollidingWithBlocks(source.x, source.y, source.z, blockX + xOffset, blockY, blockZ + zOffset, 0.3)) {
                            visibleBlocks++;
                        }

                        totalBlocks++;
                    }
                }
            }

            return (float) visibleBlocks / (float) totalBlocks;
        } else {
            return 0;
        }
    }

    /**
     * 添加方块变更回调，参数为 (previousBlock, newBlock)。
     * <p>Adds a callback fired when a block changes; params are (previousBlock, newBlock).
     */
    public int addCallbackBlockSet(BiConsumer<Block, Block> consumer) {
        int id = callbackIdCounter.incrementAndGet();
        synchronized (callbackBlockSet) {
            callbackBlockSet.put(id, consumer);
            callbackBlockSetSnapshot = callbackBlockSet.values().toArray(new BiConsumer[0]);
        }
        return id;
    }

    /**
     * 仅传递新方块的旧版重载，保留以兼容现有插件。
     * <p>Legacy overload forwarding only the new block, kept for plugin compatibility.
     */
    public int addCallbackBlockSet(Consumer<Block> consumer) {
        return addCallbackBlockSet((previous, current) -> consumer.accept(current));
    }

    public void removeCallbackBlockSet(int id) {
        synchronized (callbackBlockSet) {
            callbackBlockSet.remove(id);
            callbackBlockSetSnapshot = callbackBlockSet.values().toArray(new BiConsumer[0]);
        }
    }

    /**
     * 添加区块数据包发送回调，当世界中有区块数据包被发送时，会触发回调
     *
     * @param consumer 回调
     * @return 回调id
     */
    public int addCallbackChunkPacketSend(BiConsumer<Long, DataPacket> consumer) {
        int id = callbackIdCounter.incrementAndGet();
        synchronized (callbackChunkPacketSend) {
            callbackChunkPacketSend.put(id, consumer);
            callbackChunkPacketSendSnapshot = callbackChunkPacketSend.values().toArray(new BiConsumer[0]);
        }
        return id;
    }

    public void removeCallbackChunkPacketSend(int id) {
        synchronized (callbackChunkPacketSend) {
            callbackChunkPacketSend.remove(id);
            callbackChunkPacketSendSnapshot = callbackChunkPacketSend.values().toArray(new BiConsumer[0]);
        }
    }

    public PersistentDataContainer getPersistentDataContainer(Vector3 position) {
        return this.getPersistentDataContainer(position, false);
    }

    public PersistentDataContainer getPersistentDataContainer(Vector3 position, boolean create) {
        BlockEntity blockEntity = this.getBlockEntity(position);
        if (blockEntity != null) {
            return blockEntity.getPersistentDataContainer();
        }

        if (create) {
            CompoundTag compound = BlockEntity.getDefaultCompound(position, BlockEntity.PERSISTENT_CONTAINER);
            blockEntity = BlockEntity.createBlockEntity(BlockEntity.PERSISTENT_CONTAINER, this.getChunk(position.getChunkX(), position.getChunkZ()), compound);

            if (blockEntity == null) {
                throw new IllegalStateException("Failed to create persistent container block entity at " + position);
            }
            return blockEntity.getPersistentDataContainer();
        }

        return new DelegatePersistentDataContainer() {
            @Override
            protected PersistentDataContainer createDelegate() {
                return getPersistentDataContainer(position, true);
            }
        };
    }

    public boolean hasPersistentDataContainer(Vector3 position) {
        BlockEntity blockEntity = this.getBlockEntity(position);
        return blockEntity != null && blockEntity.hasPersistentDataContainer();
    }

    private ConcurrentMap<Long, Int2ObjectMap<Player>> getChunkSendQueue(GameVersion protocol) {
        GameVersion protocolId = this.getChunkProtocol(protocol);
        return this.chunkSendQueues.computeIfAbsent(protocolId, i -> new ConcurrentHashMap<>());
    }

    private LongSet getChunkSendTasks(GameVersion protocol) {
        GameVersion protocolId = this.getChunkProtocol(protocol);
        // 同步包装：世界线程与登录/回调线程可能同时判定+入队；复合检查仍由调用方串行
        // Synchronized wrapper: the level thread and login/callback threads may check-and-add concurrently
        return this.chunkSendTasks.computeIfAbsent(protocolId, i -> LongSets.synchronize(new LongOpenHashSet()));
    }

    private Long2LongOpenHashMap getChunkRequestEpochs(GameVersion protocol) {
        GameVersion protocolId = this.getChunkProtocol(protocol);
        return this.chunkRequestEpochs.computeIfAbsent(protocolId, i -> new Long2LongOpenHashMap());
    }

    private LongSet getPendingChunkRequests(GameVersion protocol) {
        GameVersion protocolId = this.getChunkProtocol(protocol);
        return this.pendingChunkRequests.computeIfAbsent(protocolId, i -> LongSets.synchronize(new LongOpenHashSet()));
    }

    private GameVersion getChunkProtocol(GameVersion version) {
        int protocol = version.getProtocol();
        if (version.isNetEase()) {
            if (protocol >= GameVersion.V1_21_130_NETEASE.getProtocol()) {
                return GameVersion.V1_21_130_NETEASE;
            } else if (protocol >= GameVersion.V1_21_124_NETEASE.getProtocol()) {
                return GameVersion.V1_21_124_NETEASE;
            } else if (protocol >= GameVersion.V1_21_93_NETEASE.getProtocol()) {
                return GameVersion.V1_21_93_NETEASE;
            } else if (protocol >= GameVersion.V1_21_50_NETEASE.getProtocol()) {
                return GameVersion.V1_21_50_NETEASE;
            } else if (protocol >= GameVersion.V1_21_2_NETEASE.getProtocol()) {
                return GameVersion.V1_21_2_NETEASE;
            }
            return GameVersion.V1_20_50_NETEASE;
        }

        if (protocol >= GameVersion.V1_26_70.getProtocol()) {
            return GameVersion.V1_26_70;
        } else if (protocol >= GameVersion.V1_26_60.getProtocol()) {
            return GameVersion.V1_26_60;
        } else if (protocol >= GameVersion.V1_26_50_27.getProtocol()) {
            return GameVersion.V1_26_50;
        } else if (protocol >= GameVersion.V1_26_40.getProtocol()) {
            return GameVersion.V1_26_40;
        } else if (protocol >= GameVersion.V1_26_30.getProtocol()) {
            return GameVersion.V1_26_30;
        } else if (protocol >= GameVersion.V1_26_20_26.getProtocol()) {
            return GameVersion.V1_26_20;
        } else if (protocol >= GameVersion.V1_26_10.getProtocol()) {
            return GameVersion.V1_26_10;
        } else if (protocol >= GameVersion.V1_21_110_26.getProtocol()) {
            return GameVersion.V1_21_111;
        } else if (protocol >= GameVersion.V1_21_100.getProtocol()) {
            return GameVersion.V1_21_100;
        } else if (protocol >= ProtocolInfo.v1_21_90) {
            return GameVersion.V1_21_90;
        } else if (protocol >= ProtocolInfo.v1_21_80) {
            return GameVersion.V1_21_80;
        } else if (protocol >= ProtocolInfo.v1_21_70_24) {
            return GameVersion.V1_21_70;
        } else if (protocol >= ProtocolInfo.v1_21_60) {
            return GameVersion.V1_21_60;
        } else if (protocol >= ProtocolInfo.v1_21_50_26) {
            return GameVersion.V1_21_50;
        } else if (protocol >= ProtocolInfo.v1_21_40) {
            return GameVersion.V1_21_40;
        } else if (protocol >= ProtocolInfo.v1_21_30) {
            return GameVersion.V1_21_30;
        } else if (protocol >= ProtocolInfo.v1_21_20) {
            return GameVersion.V1_21_20;
        } else if (protocol >= ProtocolInfo.v1_21_0) {
            return GameVersion.V1_21_0;
        } else if (protocol >= ProtocolInfo.v1_20_80) {
            return GameVersion.V1_20_80;
        } else if (protocol >= ProtocolInfo.v1_20_70) {
            return GameVersion.V1_20_70;
        } else if (protocol >= ProtocolInfo.v1_20_60) {
            return GameVersion.V1_20_60;
        } else if (protocol >= ProtocolInfo.v1_20_50) {
            return GameVersion.V1_20_50;
        } else if (protocol >= ProtocolInfo.v1_20_40) {
            return GameVersion.V1_20_40;
        } else if (protocol >= ProtocolInfo.v1_20_30_24) {
            return GameVersion.V1_20_30;
        } else if (protocol >= ProtocolInfo.v1_20_10_21) {
            return GameVersion.V1_20_10;
        } else if (protocol >= ProtocolInfo.v1_20_0_23) {
            return GameVersion.V1_20_0;
        } else if (protocol >= ProtocolInfo.v1_19_80) { //调色板 物品运行时id
            return GameVersion.V1_19_80;
        } else if (protocol >= ProtocolInfo.v1_19_70_24) { //调色板 物品运行时id
            return GameVersion.V1_19_70;
        } else if (protocol >= ProtocolInfo.v1_19_60) { //调色板 物品运行时id
            return GameVersion.V1_19_60;
        } else if (protocol >= ProtocolInfo.v1_19_50_20) { //调色板 物品运行时id
            return GameVersion.V1_19_50;
        } else if (protocol >= ProtocolInfo.v1_19_20) { //调色板 物品运行时id
            return GameVersion.V1_19_20;
        } else if (protocol >= ProtocolInfo.v1_19_0_29) { //调色板 物品运行时id
            return GameVersion.V1_19_0;
        } else if (protocol >= ProtocolInfo.v1_18_30) { //调色板 物品运行时id
            return GameVersion.V1_18_30;
        } else if (protocol >= ProtocolInfo.v1_18_10_26) { //调色板修改
            return GameVersion.V1_18_10;
        } else if (protocol >= ProtocolInfo.v1_18_0) { //世界高度改变
            return GameVersion.V1_18_0;
        } else if (protocol >= ProtocolInfo.v1_17_40) {
            return GameVersion.V1_17_40;
        } else if (protocol >= ProtocolInfo.v1_17_30) {
            return GameVersion.V1_17_30;
        } else if (protocol >= ProtocolInfo.v1_17_10) {
            return GameVersion.V1_17_10;
        } else if (protocol >= ProtocolInfo.v1_17_0) {
            return GameVersion.V1_17_0;
        } else if (protocol >= ProtocolInfo.v1_16_210) {
            return GameVersion.V1_16_210;
        } else if (protocol >= ProtocolInfo.v1_16_100) {
            return GameVersion.V1_16_100;
        } else if (protocol >= ProtocolInfo.v1_16_0 && protocol <= ProtocolInfo.v1_16_100_52) {
            return GameVersion.V1_16_0;
        } else if (protocol == ProtocolInfo.v1_14_0 || protocol == ProtocolInfo.v1_14_60) {
            return GameVersion.V1_14_0;
        } else if (protocol == ProtocolInfo.v1_13_0) {
            return GameVersion.V1_13_0;
        } else if (protocol == ProtocolInfo.v1_12_0) {
            return GameVersion.V1_12_0;
        } else if (protocol >= ProtocolInfo.v1_2_13) {
            // Since 1.2.13 chunk sections use the paletted runtime-ID format, so
            // each protocol needs its own GameVersion/runtime table. Do not fold
            // these into V1_2_0 (the old 8-bit chunk format).
            return GameVersion.byProtocol(protocol, false);
        } else if (protocol >= ProtocolInfo.v1_2_0) {
            return GameVersion.V1_2_0;
        } else if (protocol == ProtocolInfo.v1_1_0) {
            return GameVersion.V1_1_0;
        }
        throw new IllegalArgumentException("Invalid chunk protocol: " + protocol);
    }

    private static boolean matchMVChunkProtocol(GameVersion chunkVersion, GameVersion playerVersion) {
        if (chunkVersion == playerVersion) return true;
        if (chunkVersion.isNetEase() != playerVersion.isNetEase()) return false;

        int chunk = chunkVersion.getProtocol();
        int player = playerVersion.getProtocol();

        if (chunk <= ProtocolInfo.v1_1_0) if (player <= ProtocolInfo.v1_1_0) return true;
        if (chunk == ProtocolInfo.v1_2_0)
            if (player >= ProtocolInfo.v1_2_0) if (player < ProtocolInfo.v1_2_13) return true;
        if (chunk == ProtocolInfo.v1_12_0) if (player == ProtocolInfo.v1_12_0) return true;
        if (chunk == ProtocolInfo.v1_13_0) if (player == ProtocolInfo.v1_13_0) return true;
        if (chunk == ProtocolInfo.v1_14_0)
            if (player == ProtocolInfo.v1_14_0 || player == ProtocolInfo.v1_14_60) return true;
        if (chunk == ProtocolInfo.v1_16_0)
            if (player >= ProtocolInfo.v1_16_0) if (player <= ProtocolInfo.v1_16_100_52) return true;
        if (chunk == ProtocolInfo.v1_16_100)
            if (player >= ProtocolInfo.v1_16_100) if (player < ProtocolInfo.v1_16_210) return true;
        if (chunk == ProtocolInfo.v1_16_210)
            if (player >= ProtocolInfo.v1_16_210) if (player < ProtocolInfo.v1_17_0) return true;
        if (chunk == ProtocolInfo.v1_17_0) if (player == ProtocolInfo.v1_17_0) return true;
        if (chunk == ProtocolInfo.v1_17_10)
            if (player >= ProtocolInfo.v1_17_10) if (player < ProtocolInfo.v1_17_30) return true;
        if (chunk == ProtocolInfo.v1_17_30) if (player == ProtocolInfo.v1_17_30) return true;
        if (chunk == ProtocolInfo.v1_17_40) if (player == ProtocolInfo.v1_17_40) return true;
        if (chunk == ProtocolInfo.v1_18_0) if (player == ProtocolInfo.v1_18_0) return true;
        if (chunk == ProtocolInfo.v1_18_10)
            if (player >= ProtocolInfo.v1_18_10_26) if (player < ProtocolInfo.v1_18_30) return true;
        if (chunk == ProtocolInfo.v1_18_30) if (player == ProtocolInfo.v1_18_30) return true;
        if (chunk == ProtocolInfo.v1_19_0)
            if (player >= ProtocolInfo.v1_19_0_29) if (player < ProtocolInfo.v1_19_20) return true;
        if (chunk == ProtocolInfo.v1_19_20)
            if (player >= ProtocolInfo.v1_19_20) if (player < ProtocolInfo.v1_19_50) return true;
        if (chunk == ProtocolInfo.v1_19_50)
            if (player >= ProtocolInfo.v1_19_50_20) if (player < ProtocolInfo.v1_19_60) return true;
        if (chunk == ProtocolInfo.v1_19_60)
            if (player >= ProtocolInfo.v1_19_60) if (player < ProtocolInfo.v1_19_70) return true;
        if (chunk == ProtocolInfo.v1_19_70)
            if (player >= ProtocolInfo.v1_19_70_24) if (player < ProtocolInfo.v1_19_80) return true;
        if (chunk == ProtocolInfo.v1_19_80) if (player == ProtocolInfo.v1_19_80) return true;
        if (chunk == ProtocolInfo.v1_20_0)
            if (player >= ProtocolInfo.v1_20_0_23) if (player < ProtocolInfo.v1_20_10_21) return true;
        if (chunk == ProtocolInfo.v1_20_10)
            if (player >= ProtocolInfo.v1_20_10_21) if (player < ProtocolInfo.v1_20_30_24) return true;
        if (chunk == ProtocolInfo.v1_20_30)
            if (player >= ProtocolInfo.v1_20_30_24) if (player < ProtocolInfo.v1_20_40) return true;
        if (chunk == ProtocolInfo.v1_20_40) if (player == ProtocolInfo.v1_20_40) return true;
        if (chunk == ProtocolInfo.v1_20_50) if (player == ProtocolInfo.v1_20_50) return true;
        if (chunk == ProtocolInfo.v1_20_60) if (player == ProtocolInfo.v1_20_60) return true;
        if (chunk == ProtocolInfo.v1_20_70) if (player == ProtocolInfo.v1_20_70) return true;
        if (chunk == ProtocolInfo.v1_20_80) if (player == ProtocolInfo.v1_20_80) return true;
        if (chunk == ProtocolInfo.v1_21_0)
            if (player >= ProtocolInfo.v1_21_0) if (player < ProtocolInfo.v1_21_20) return true;
        if (chunk == ProtocolInfo.v1_21_20) if (player == ProtocolInfo.v1_21_20) return true;
        if (chunk == ProtocolInfo.v1_21_30) if (player == ProtocolInfo.v1_21_30) return true;
        if (chunk == ProtocolInfo.v1_21_40) if (player == ProtocolInfo.v1_21_40) return true;
        if (chunk == ProtocolInfo.v1_21_50)
            if (player >= ProtocolInfo.v1_21_50_26) if (player < ProtocolInfo.v1_21_60) return true;
        if (chunk == ProtocolInfo.v1_21_60) if (player == ProtocolInfo.v1_21_60) return true;
        if (chunk == ProtocolInfo.v1_21_70)
            if (player >= ProtocolInfo.v1_21_70_24) if (player < ProtocolInfo.v1_21_80) return true;
        if (chunk == ProtocolInfo.v1_21_80) if (player == ProtocolInfo.v1_21_80) return true;
        if (chunk == ProtocolInfo.v1_21_90)
            if (player >= ProtocolInfo.v1_21_90) if (player <= ProtocolInfo.v1_21_93) return true;
        if (chunk == GameVersion.V1_21_100.getProtocol()) if (player == GameVersion.V1_21_100.getProtocol()) return true;
        if (chunk == GameVersion.V1_21_111.getProtocol())
            if (player >= GameVersion.V1_21_110_26.getProtocol()) if (player <= GameVersion.V1_26_0.getProtocol()) return true;
        if (chunk == GameVersion.V1_26_10.getProtocol())  if (player == GameVersion.V1_26_10.getProtocol()) return true;
        if (chunk == GameVersion.V1_26_20.getProtocol())
            if (player >= GameVersion.V1_26_20_26.getProtocol()) if (player < GameVersion.V1_26_30.getProtocol()) return true;
        if (chunk == GameVersion.V1_26_30.getProtocol())
            if (player >= GameVersion.V1_26_30.getProtocol()) if (player < GameVersion.V1_26_40.getProtocol()) return true;
        if (chunk == GameVersion.V1_26_40.getProtocol())
            if (player >= GameVersion.V1_26_40.getProtocol()) if (player < GameVersion.V1_26_50_27.getProtocol()) return true;
        if (chunk == GameVersion.V1_26_50.getProtocol())
            if (player >= GameVersion.V1_26_50_27.getProtocol()) if (player < GameVersion.V1_26_60.getProtocol()) return true;
        if (chunk == GameVersion.V1_26_60.getProtocol())
            if (player >= GameVersion.V1_26_60.getProtocol()) return true;
        if (chunk == GameVersion.V1_26_70.getProtocol())
            if (player >= GameVersion.V1_26_70.getProtocol()) return true;
        return false; //TODO Multiversion  Remember to update when block palette changes
    }

    private static class CharacterHashMap extends HashMap<Character, Object> {

        @Override
        public int size() {
            return Character.MAX_VALUE;
        }
    }

    @AllArgsConstructor
    @Data
    private static class QueuedUpdate {
        @NotNull
        private Block block;
        private BlockFace neighbor;
    }

    private record SyncPacketEntry(Player player, DataPacket packet) {}
}
