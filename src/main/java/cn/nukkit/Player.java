package cn.nukkit;

import cn.nukkit.AdventureSettings.Type;
import cn.nukkit.api.OnlyNetEase;
import cn.nukkit.block.*;
import cn.nukkit.blockentity.*;
import cn.nukkit.command.Command;
import cn.nukkit.command.CommandSender;
import cn.nukkit.command.data.CommandDataVersions;
import cn.nukkit.command.defaults.HelpCommand;
import cn.nukkit.command.utils.RawText;
import cn.nukkit.ddui.DataDrivenScreen;
import cn.nukkit.entity.*;
import cn.nukkit.entity.data.*;
import cn.nukkit.entity.data.property.EntityProperty;
import cn.nukkit.entity.data.warden.WardenWarningData;
import cn.nukkit.entity.item.*;
import cn.nukkit.entity.mob.EntityWalkingMob;
import cn.nukkit.entity.mob.EntityWolf;
import cn.nukkit.entity.passive.EntityHappyGhast;
import cn.nukkit.entity.passive.EntityVillager;
import cn.nukkit.entity.projectile.EntityArrow;
import cn.nukkit.entity.projectile.EntityThrownTrident;
import cn.nukkit.event.block.WaterFrostEvent;
import cn.nukkit.event.entity.*;
import cn.nukkit.event.entity.EntityDamageEvent.DamageCause;
import cn.nukkit.event.entity.EntityDamageEvent.DamageModifier;
import cn.nukkit.event.inventory.InventoryCloseEvent;
import cn.nukkit.event.inventory.InventoryPickupArrowEvent;
import cn.nukkit.event.inventory.InventoryPickupItemEvent;
import cn.nukkit.event.inventory.InventoryPickupTridentEvent;
import cn.nukkit.event.player.*;
import cn.nukkit.event.player.PlayerInteractEvent.Action;
import cn.nukkit.event.player.PlayerTeleportEvent.TeleportCause;
import cn.nukkit.event.server.DataPacketReceiveEvent;
import cn.nukkit.event.server.DataPacketSendEvent;
import cn.nukkit.form.window.FormWindow;
import cn.nukkit.form.window.FormWindowDialog;
import cn.nukkit.inventory.*;
import cn.nukkit.inventory.request.ItemStackRequestHandler;
import cn.nukkit.inventory.transaction.*;
import cn.nukkit.inventory.transaction.action.BeaconItemAction;
import cn.nukkit.inventory.transaction.action.DropItemAction;
import cn.nukkit.inventory.transaction.action.InventoryAction;
import cn.nukkit.inventory.transaction.action.SlotChangeAction;
import cn.nukkit.inventory.transaction.data.ReleaseItemData;
import cn.nukkit.inventory.transaction.data.UseItemData;
import cn.nukkit.inventory.transaction.data.UseItemOnEntityData;
import cn.nukkit.item.*;
import cn.nukkit.item.customitem.CustomItemDefinition;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.item.enchantment.EnchantmentFrostWalker;
import cn.nukkit.item.food.Food;
import cn.nukkit.lang.CommandOutputContainer;
import cn.nukkit.lang.LangCode;
import cn.nukkit.lang.TextContainer;
import cn.nukkit.lang.TranslationContainer;
import cn.nukkit.level.*;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.End;
import cn.nukkit.level.generator.Flat;
import cn.nukkit.level.generator.populator.impl.PopulatorEndPlatform;
import cn.nukkit.level.generator.populator.type.PopulatorJigsawStructure;
import cn.nukkit.level.particle.ItemBreakParticle;
import cn.nukkit.level.particle.PunchBlockParticle;
import cn.nukkit.level.sound.ExperienceOrbSound;
import cn.nukkit.level.vibration.VibrationEvent;
import cn.nukkit.level.vibration.VibrationType;
import cn.nukkit.math.*;
import cn.nukkit.metadata.MetadataValue;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.*;
import cn.nukkit.network.NetherNetInterface;
import cn.nukkit.network.SourceInterface;
import cn.nukkit.network.encryption.LoginChainVerifier;
import cn.nukkit.network.encryption.PrepareEncryptionTask;
import cn.nukkit.network.process.DataPacketManager;
import cn.nukkit.network.process.UsingItemReceive;
import cn.nukkit.network.process.processor.common.ClientCacheBlobStatusProcessor;
import cn.nukkit.network.process.processor.common.SubChunkRequestProcessor;
import cn.nukkit.network.protocol.*;
import cn.nukkit.network.protocol.netease.NeteaseJsonPacket;
import cn.nukkit.network.protocol.netease.PyRpcPacket;
import cn.nukkit.network.protocol.netease.pyrpc.PyRpcSubPacket;
import cn.nukkit.network.protocol.types.*;
import cn.nukkit.network.protocol.types.debugshape.DebugShape;
import cn.nukkit.network.protocol.types.inventory.ContainerSlotType;
import cn.nukkit.network.protocol.types.inventory.FullContainerName;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.ItemStackRequest;
import cn.nukkit.network.session.NetherNetPlayerSession;
import cn.nukkit.network.session.NetworkPlayerSession;
import cn.nukkit.network.session.NetworkPlayerSession.ImmediatePacketMode;
import cn.nukkit.network.session.login.SessionLoginPhase;
import cn.nukkit.permission.PermissibleBase;
import cn.nukkit.permission.Permission;
import cn.nukkit.permission.PermissionAttachment;
import cn.nukkit.permission.PermissionAttachmentInfo;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.plugin.Plugin;
import cn.nukkit.potion.Effect;
import cn.nukkit.potion.Potion;
import cn.nukkit.resourcepacks.ResourcePack;
import cn.nukkit.scheduler.AsyncTask;
import cn.nukkit.scoreboard.displayer.IScoreboardViewer;
import cn.nukkit.scoreboard.scoreboard.IScoreboard;
import cn.nukkit.scoreboard.scoreboard.IScoreboardLine;
import cn.nukkit.scoreboard.scorer.PlayerScorer;
import cn.nukkit.utils.*;
import com.google.common.base.Strings;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.collect.BiMap;
import com.google.common.collect.HashBiMap;
import com.google.common.collect.Maps;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.*;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.log4j.Log4j2;
import org.apache.commons.math3.util.FastMath;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLConnection;
import java.nio.ByteOrder;
import java.util.*;
import java.util.List;
import java.util.Map.Entry;
import java.util.Queue;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The Player class
 *
 * @author MagicDroidX &amp; Box
 * Nukkit Project
 */
@Log4j2
public class Player extends EntityHuman implements CommandSender, InventoryHolder, ChunkLoader, IPlayer, IScoreboardViewer {

    public static final Player[] EMPTY_ARRAY = new Player[0];

    public static final int SURVIVAL = 0;
    public static final int CREATIVE = 1;
    public static final int ADVENTURE = 2;
    public static final int SPECTATOR = 3;
    public static final int VIEW = SPECTATOR;

    private static final double CREATIVE_BREAK_POSITION_EPSILON = 1.0E-4;
    // Bedrock resting contact can sit 0.005 blocks below the collision top. This
    // controls packets only; the authoritative position still stays on the floor.
    private static final double CREATIVE_BREAK_CORRECTION_TOLERANCE = 0.01;
    private static final int CREATIVE_BREAK_CORRECTION_TICKS = 5;

    public static final int CRAFTING_SMALL = 0;
    public static final int CRAFTING_BIG = 1;
    public static final int ANVIL_WINDOW_ID = 2;
    public static final int ENCHANT_WINDOW_ID = 3;
    public static final int BEACON_WINDOW_ID = 4;
    public static final int LOOM_WINDOW_ID = 2;
    public static final int GRINDSTONE_WINDOW_ID = 5;
    public static final int SMITHING_WINDOW_ID = 6;
    /**
     * @since 649 1.20.60
     * 自1.20.60开始，需要发送ContainerOpenPacket给玩家才能正常打开讲台上的书
     * 在原版中id按顺序增加，但测试中采用固定id也可正常实现功能
     */
    public static final int LECTERN_WINDOW_ID = 7;
    public static final int STONECUTTER_WINDOW_ID = 8;
    public static final int CARTOGRAPHY_WINDOW_ID = 9;

    // 后续创建的窗口应该从此数值开始
    public static final int MINIMUM_OTHER_WINDOW_ID = Utils.dynamic(10);

    @Deprecated
    public static final int CRAFTING_ANVIL = 2;
    @Deprecated
    public static final int CRAFTING_ENCHANT = 3;
    @Deprecated
    public static final int CRAFTING_BEACON = 4;
    @Deprecated
    public static final int CRAFTING_SMITHING = 1003;
    @Deprecated
    public static final int CRAFTING_LOOM = 1004;

    public static final int TRADE_WINDOW_ID = 500;

    public static final float DEFAULT_SPEED = 0.1f;
    public static final float MAXIMUM_SPEED = 0.5f;
    // 疾跑跳的均速约为 0.35 格/刻，起跳单帧可超过 0.6 格。
    // Sprint jumps average about 0.35 blocks/tick but a takeoff frame can exceed 0.6.
    private static final double HORIZONTAL_SPEED_PER_TICK = 0.4;
    private static final double ICE_SPEED_PER_TICK = 1.2;
    private static final double HORIZONTAL_BURST = 1.2;
    // 实测连续疾跑跳的起跳帧可达 0.6122 格，远处的单精度坐标可将其舍入为 0.625。
    // A sprint takeoff reaches 0.6122 blocks in the recorded trace and can round to 0.625 at distance.
    private static final double SPRINT_TAKEOFF_STRIDE = 0.625;
    // 两格高通道中每三刻落地再起跳，实测起跳帧接近 0.679 格。
    // Repeated three-tick jumps under a two-block ceiling reach almost 0.679 blocks on takeoff.
    private static final double LOW_CEILING_TAKEOFF_STRIDE = 0.68;
    private static final int HORIZONTAL_CATCH_UP_TICKS = 8;
    private static final int HORIZONTAL_CARRY_TICKS = 3;
    // 超过一秒的卡顿会合并近两秒的跑跳输入。仅扩大逐段检查的范围，不按包数补时间。
    // A stall can batch nearly two seconds of sprinting. Keep the path for validation without granting time per packet.
    private static final int MAX_MOVEMENT_PATH_STEPS = 40;
    private static final double MOVEMENT_PACKET_LIMIT_SQUARED = 100;
    private static final double NORMAL_JUMP_HEIGHT = 1.26;
    private static final double HORIZONTAL_DRAG = 0.91;
    private static final int IMPULSE_LATENCY_TICKS = 3;
    private static final int IMPULSE_EXPIRY_TICKS = 40;
    private static final double MOVEMENT_COLLISION_TOLERANCE = 0.1;
    private static final double PISTON_CONTACT_EPSILON = 0.001;
    private static final double LOW_PROFILE_HEIGHT = 0.6;
    private static final double STANDING_HEIGHT = 1.8;
    private static final double MOVEMENT_DESYNC_LIMIT_SQUARED = 9;
    private static final double MOVEMENT_DESYNC_STUCK_SQUARED = 0.25;
    private static final int MOVEMENT_DESYNC_TICKS = 20;
    private static final int FLIGHT_VIOLATION_SAMPLES = 5;
    private static final int FLIGHT_GROUND_RECHECK_SAMPLES = 20;
    private static final int FLIGHT_SAMPLE_GAP_TICKS = 20;
    private static final int FLIGHT_CORRECTION_GRACE_TICKS = 20;
    private static final int FLIGHT_KICK_MIN_AIR_TICKS = 150;
    private static final int MAX_VERTICAL_STEPS = 8;
    private static final double CLIPPED_JUMP_STEP = 16;
    public static final float DEFAULT_FLY_SPEED = 0.05f;
    public static final float DEFAULT_VERTICAL_FLY_SPEED = 1.0f;

    public static final int PERMISSION_CUSTOM = 3;
    public static final int PERMISSION_OPERATOR = 2;
    public static final int PERMISSION_MEMBER = 1;
    public static final int PERMISSION_VISITOR = 0;

    public static final int RESOURCE_PACK_CHUNK_SIZE = 100 * 1024; // 100 KB

    protected final SourceInterface interfaz;
    protected final NetworkPlayerSession networkSession;

    public boolean playedBefore;
    public volatile boolean spawned = false;
    // 发送出生区块早于首次出生，网络所有权必须先于实体更新交接。
    // Spawn terrain precedes first spawn, so network ownership moves before entity ticking.
    private volatile boolean networkReady;
    private volatile Thread transferOwner;
    private volatile boolean transferPacketsPending;
    private int queuedLevelPackets;
    private volatile boolean spawnInitCompleted = false;
    private final AtomicBoolean closeTeardownExecuted = new AtomicBoolean(false);
    private volatile boolean saveBeforeTeardown;
    private boolean closing;
    // 入队和所有权发布共用此锁，处理包时不持锁。
    // Pair deferred admission with ownership publication, never with packet handlers.
    private final Object preSpawnPacketLock = new Object();
    private final ArrayDeque<DataPacket> preSpawnDeferredPackets = new ArrayDeque<>();
    private final AtomicBoolean preSpawnDrainScheduled = new AtomicBoolean(false);
    public volatile boolean loggedIn = false;
    protected boolean loginVerified = false;
    private int unverifiedPackets;
    protected boolean loginPacketReceived;
    protected boolean awaitingEncryptionHandshake;
    public volatile int gamemode;
    public long lastBreak = -1;
    private BlockVector3 lastBreakPosition = new BlockVector3();

    protected final WardenWarningData wardenWarningData = new WardenWarningData();

    /**
     * Last block position (floor coords) at which a STEP/SWIM/ELYTRA_GLIDE vibration was emitted.
     * Movement vibrations are emitted only when the player crosses into a new block (vanilla
     * cadence), not on every movement packet.
     */
    private int lastMovementVibrationX = Integer.MIN_VALUE;
    private int lastMovementVibrationY = Integer.MIN_VALUE;
    private int lastMovementVibrationZ = Integer.MIN_VALUE;

    protected int windowCnt = MINIMUM_OTHER_WINDOW_ID;

    // 窗口/表单 ID 分配锁：包处理（世界线程）与插件 API（主线程）并发分配时保证唯一
    // Lock for window/form id allocation across the world-thread packet path and main-thread plugin APIs
    private final Object windowIdLock = new Object();

    protected final BiMap<Inventory, Integer> windows = Maps.synchronizedBiMap(HashBiMap.create());
    protected final BiMap<Integer, Inventory> windowIndex = windows.inverse();
    protected final Set<Integer> permanentWindows = new IntOpenHashSet();
    // Most recently opened non-permanent window; getTopWindow() is deterministic
    // regardless of the undefined iteration order of the {@link HashBiMap} windows.
    protected Inventory topWindow;
    private boolean inventoryOpen;
    protected int closingWindowId = Integer.MIN_VALUE;

    public Vector3 speed = null;
    /**
     * Server tick at which {@link #speed} last took a real movement, and how many ticks that
     * movement spanned. {@code speed} is only refreshed when a new position arrives, so without the
     * tick a player who stopped would keep the speed of his last step.
     */
    private int speedSampleTick = -1;
    private int speedSampleTicks = 1;
    private Vector3 pendingLanding;
    private int pendingLandingStep;
    private int pendingMovementSteps;
    private List<Vector3> pendingMovementPath;
    // 合包中的跳跃输入只对应所在帧，不能用于其他帧。
    // Keep jump inputs tied to their own frames within a batch.
    private long pendingSprintJumpMask;
    private boolean irregularMovementInput;
    private long lastClientMovementTick;
    private int lastFlightSampleTick = -1;
    private int groundedMovementSamples;
    private double previousFlightDrop;
    private boolean previousFlightIrregular;
    private int flightViolations;
    private int flightCorrectionTick = -1;

    public final HashSet<String> achievements = new HashSet<>();

    public int craftingType = CRAFTING_SMALL;

    protected PlayerUIInventory playerUIInventory;
    protected CraftingGrid craftingGrid;
    protected CraftingTransaction craftingTransaction;
    protected EnchantTransaction enchantTransaction;
    protected RepairItemTransaction repairItemTransaction;
    protected LoomTransaction loomTransaction;
    protected SmithingTransaction smithingTransaction;
    protected GrindstoneTransaction grindstoneTransaction;
    protected StonecutterTransaction stonecutterTransaction;
    protected TradingTransaction tradingTransaction;

    protected long randomClientId;

    protected Location forceMovement = null;

    private Level deniedCreativeBreakLevel;
    private BlockVector3 deniedCreativeBreakBlock;
    private int deniedCreativeBreakExpiresAtTick;

    protected Location teleportPosition = null;
    private Level pendingEndPortalOrigin;

    protected int lastTeleportTick = -1;

    protected volatile boolean connected = true;
    protected final InetSocketAddress rawSocketAddress;
    protected InetSocketAddress socketAddress;
    protected boolean removeFormat = true;

    protected String username;
    protected String unverifiedUsername = "";
    protected String iusername;
    protected String displayName;

    /**
     * Client protocol version
     */
    public int protocol = Integer.MAX_VALUE;
    /**
     * Client game version
     */
    @Getter
    protected GameVersion gameVersion = GameVersion.getLastVersion();
    /**
     * Client RakNet protocol version
     */
    public int raknetProtocol;
    /**
     * Client version string
     */
    protected String version;

    protected int startAction = -1;

    protected Vector3 sleeping = null;

    private final int loaderId;

    public final Map<Long, Boolean> usedChunks = new ConcurrentHashMap<>();
    @Getter
    private final PlayerBlockView blockView = new PlayerBlockView(this);

    private int chunksSent = 0;
    // 异步回调读取代次，只有所属线程写入。Async callbacks read the epochs, only the owner writes.
    private volatile long chunkDeliveryEpoch;
    private volatile long chunkOrderEpoch;
    private PlayerChunkTransfer chunkTransfer;
    @OnlyNetEase
    private Int2ObjectOpenHashMap<PlayerChunkTransfer> dimensionTransfers;
    @OnlyNetEase
    private boolean awaitingWorldLanding;
    private MovePlayerPacket pendingWorldPosition;
    private int pendingWorldPositionTick;
    @OnlyNetEase
    private Location netEaseWorldLanding;
    @OnlyNetEase
    private boolean sendingViewChunks;
    @OnlyNetEase
    private int lastOuterChunkTick;
    @OnlyNetEase
    private Integer joinRecipeDeadline;
    @OnlyNetEase
    private int resumeWorldViewTick;
    @OnlyNetEase
    private Integer dimensionLoadingScreenId;
    @OnlyNetEase
    private int dimensionLoadingStartTick;
    private boolean chunkPublisherUpdatePending;
    private ChunkSubmissionGuard chunkSubmissionGuard;
    private PublisherSubmissionGuard publisherSubmissionGuard;

    private record ChunkSubmissionGuard(DataPacket packet, Level sourceLevel, long sourceEpoch,
                                        long index, boolean tracked) { }

    private record PublisherSubmissionGuard(DataPacket packet, Level sourceLevel, long sourceEpoch,
                                             long orderEpoch, int radius, double x, double y, double z) { }

    private record ChunkRetry(Level sourceLevel, long deliveryEpoch, long orderEpoch, long index) { }

    private boolean hasSpawnChunks;
    /** 主线程独占，保持视野与距离顺序 / Main-thread owned; preserves FOV and distance order. */
    protected final LongLinkedOpenHashSet loadQueue = new LongLinkedOpenHashSet();
    /** 重试队列上限：超限丢弃，由重排窗口按 usedChunks 重建候选 / Retry queue cap: over-cap entries drop and the reorder window rebuilds candidates from usedChunks. */
    static final int MAX_PENDING_CHUNK_RETRIES = 256;
    private final Queue<ChunkRetry> pendingChunkRetries = newPendingRetryQueue();

    @SuppressWarnings("unchecked")
    static <T> Queue<T> newPendingRetryQueue() {
        return (Queue<T>) new ArrayBlockingQueue<>(MAX_PENDING_CHUNK_RETRIES);
    }

    protected int nextChunkOrderRun = 1;
    // 客户端缓存协商与事务状态 / Client cache negotiation & transaction state
    private boolean clientCacheSupported = false;
    // 供 ClientCacheBlobStatusProcessor 读取（经 PlayerHandle 桥接）/ read by
    // ClientCacheBlobStatusProcessor (bridged via PlayerHandle)
    PlayerBlobCacheState blobCacheState;
    // 子区块延期队列与流量记账，由 SubChunkRequestProcessor 驱动（经 PlayerHandle 桥接）
    // / Deferred sub-chunk queue and flow accounting, driven by SubChunkRequestProcessor
    // (bridged via PlayerHandle)
    final PlayerSubChunkRequestState subChunkRequestState = new PlayerSubChunkRequestState();
    // 供 checkNetwork 检测跨区块/转向即时重排 / For checkNetwork cross-chunk/turn instant reorder
    private int lastOrderChunkX = Integer.MIN_VALUE;
    private int lastOrderChunkZ = Integer.MIN_VALUE;
    private double lastOrderYaw = Double.NaN;
    private ChunkOrderState lastChunkOrderState;
    private boolean chunkOrderDirty = true;
    private LongArrayList inFovScratch;
    private LongArrayList outFovScratch;

    record ChunkOrderState(Level level, long deliveryEpoch, int centerX, int centerZ,
                           int chunkRadius, int orderRadius, boolean spawned) { }

    static boolean shouldSkipChunkOrdering(boolean queueEmpty, boolean orderDirty, boolean retriesEmpty,
                                           boolean noPendingChunkSends, boolean publisherUpdatePending,
                                           ChunkOrderState current, ChunkOrderState previous) {
        return queueEmpty && !orderDirty && retriesEmpty && noPendingChunkSends && !publisherUpdatePending
                && current.equals(previous);
    }

    // 借鉴 PNX,默认 100° / Adapted from PNX, default 100°
    private static final double FOV_DEGREES = 100.0;

    // 首个收包事件早于 UUID 分配。Plugins can query visibility before login assigns a UUID.
    protected final Map<UUID, Player> hiddenPlayers = Collections.synchronizedMap(new HashMap<>());
    /** Server tick at which the cool down of an item category ends. */
    protected final Map<String, Integer> itemCoolDownEnds = new ConcurrentHashMap<>(2);

    /**
     * 已向本观察者下发 PlayerList(ADD) 的玩家型实体 UUID，用于去重防网易客户端隐形；
     * 玩家型 NPC 条目在握手后延迟移除（见 {@code PlayerEntitySkinSender}）。
     * <p>
     * Player-like entity UUIDs registered via PlayerList ADD for this viewer, deduplicating to avoid
     * the NetEase invisibility bug; NPC entries are removed shortly after the handshake.
     */
    public final Set<UUID> sentSkins = ConcurrentHashMap.newKeySet();

    /**
     * 已向本观察者确认过的皮肤指纹，键为被观察玩家 UUID；用于抑制网易 V860 的重复皮肤确认
     * （对同一列表项二次确认会隐藏该实体，见 {@code PlayerEntitySkinSender#prepareConfirmSkin}）。
     * <p>
     * Skin fingerprints already confirmed to this viewer, keyed by subject UUID; suppresses duplicate
     * NetEase V860 confirmations, which would hide the entity when the same entry is confirmed twice.
     */
    public final Map<UUID, String> confirmedSkins = new ConcurrentHashMap<>();

    protected Vector3 newPosition = null;
    int pendingJumpTick = -1;

    protected int chunkRadius;
    protected int viewDistance;

    protected Position spawnPosition;
    protected Position spawnBlockPosition;

    protected int inAirTicks = 0;
    protected int startAirTicks = 5;
    private double effectAscentVelocity;
    protected int lastInAirTick = 0;

    protected volatile AdventureSettings adventureSettings;
    protected Color locatorBarColor;

    protected boolean checkMovement = true;
    private long lastHorizontalTime;
    private int lastHorizontalTick;
    private long pendingInputTime;
    private double horizontalExcess;
    private int delayedBatchTicks;
    private int delayedSprintTicks;
    private boolean singleInputDelay;
    private int lastWholeStepAxes;
    private double lastStepDrop;
    private int horizontalCarryStartTick;
    private Vector3 horizontalImpulse;
    private int horizontalImpulseTick;
    private int lastPistonPushTick = -1;
    private int nextPistonResetTick;
    private BlockFace lastCarriedDirection;
    private int movementBlockedSinceTick = -1;

    private PermissibleBase perm;
    /**
     * Option to hide admin permissions from player list tab in client.
     * Admin player shown in server list will look same as normal player.
     */
    private boolean showAdmin = true;
    /**
     * Option not to spawn the player for others.
     */
    public boolean showToOthers = true;

    /**
     * Player's client-side walk speed. Remember to call getAdventureSettings().update() if changed.
     */
    @Getter
    @Setter
    private float walkSpeed = DEFAULT_SPEED;
    /**
     * Player's client-side fly speed. Remember to call getAdventureSettings().update() if changed.
     */
    @Getter
    @Setter
    private float flySpeed = DEFAULT_FLY_SPEED;
    /**
     * Player's client-side vertical fly speed. Remember to call getAdventureSettings().update() if changed.
     */
    @Getter
    @Setter
    private float verticalFlySpeed = DEFAULT_VERTICAL_FLY_SPEED;

    private int exp = 0;
    private int expLevel = 0;

    protected PlayerFood foodData = null;

    private Entity killer = null;

    private final AtomicReference<Locale> locale = new AtomicReference<>(null);

    private int hash;

    private String buttonText = "";

    protected boolean enableClientCommand = true;

    private BlockEnderChest viewingEnderChest = null;

    protected LoginChainData loginChainData;

    public Block breakingBlock = null;
    private PlayerBlockActionData lastBlockAction;

    private static final int NO_SHIELD_DELAY = 10;
    private static final int CHUNK_ORDER_INTERVAL = 20;
    @OnlyNetEase
    private static final int JOIN_RECIPE_TIMEOUT_TICKS = 80;
    private static final int TELEPORT_CHUNK_READY_OFFSET = 1;
    private static final int TELEPORT_ACK_TICKS = 60;
    @OnlyNetEase
    private static final int WORLD_TELEPORT_ACK_TICKS = 200;
    // 出生/传送额外等待列方块数据的上限(tick)，超时即放行
    // Upper bound (ticks) spawn/teleport waits for column block data before releasing
    private static final int DATA_WAIT_TICKS = 40;
    // 每 tick 最多检查的排队列数。未就绪的列只推进填充，不占用发送额度
    // Queued columns examined per tick. A column that is not ready only advances its population and keeps the send budget
    private static final int CHUNK_SCANS_PER_TICK = 64;
    // 等待地形定稿的上限(tick)，无法填充的邻区不能一直留下空洞
    // Upper bound (ticks) a column waits for its final terrain, so a neighbour that never populates cannot leave a hole
    private static final int TERRAIN_WAIT_TICKS = 100;
    private int noShieldTicks;

    public int pickedXPOrb = 0;
    private boolean canPickupXP = true;

    protected int formWindowCount = 0;
    public Map<Integer, FormWindow> formWindows = Collections.synchronizedMap(new Int2ObjectOpenHashMap<>());
    protected Map<Integer, FormWindow> serverSettings = new ConcurrentHashMap<>();

    protected Map<Long, DummyBossBar> dummyBossBars = Collections.synchronizedMap(new LinkedHashMap<>());

    protected Cache<String, FormWindowDialog> dialogWindows = CacheBuilder.newBuilder().expireAfterAccess(5, TimeUnit.MINUTES).build();

    private LoginChainVerifier.Verification pendingLoginVerification;
    protected AsyncTask preLoginEventTask = null;
    protected boolean shouldLogin = false;
    /**
     * onCompletion 有异步派发与资源包流程手动调用两条触发路径，该标记保证 processLogin 只执行一次。
     * <p>
     * onCompletion fires both through async collection and a manual call from the pack flow;
     * this keeps processLogin single-shot.
     */
    protected boolean loginDataProcessed = false;
    private final LinkedHashMap<UUID, PendingResourcePack> pendingResourcePacks = new LinkedHashMap<>();
    private boolean resourcePackChunkSendScheduled;

    private int lastEmote;
    private int lastEnderPearl = 20;
    private int lastChorusFruitTeleport = 20;
    public volatile long lastSkinChange = -1;
    private double lastRightClickTime = 0.0;
    private long lastClickAirTime = 0;
    private long itemUseGeneration;
    private int usingItemSlot = -1;
    private CrossbowInput crossbowInput;
    private SpearCharge spearCharge;
    private SpearPress spearPress;
    /**
     * Server tick of the last accepted spear jab ({@link InventoryTransactionPacket#USE_ITEM_ACTION_USE_AS_ATTACK}).
     */
    private int lastSpearJabTick = Integer.MIN_VALUE;
    private BlockVector3 lastRightClickPos = null;
    private final IntOpenHashSet processedItemStackRequestIds = new IntOpenHashSet();
    private int processedItemStackRequestTick = Integer.MIN_VALUE;
    public EntityFishingHook fishing = null;
    public boolean formOpen;
    public boolean locallyInitialized;
    // v1001+（1.26.30）客户端是否已收到世界时钟注册表（InitializeRegistryData），由 Level.sendTime 首次同步时置位
    public boolean worldClockSynced;
    private boolean foodEnabled = true;
    private int failedTransactions;
    private int timeSinceRest;
    private boolean inSoulSand;
    private boolean dimensionChangeInProgress;
    private int riptideTicks;

    @Setter
    private volatile boolean needSendData;
    @Setter
    private volatile boolean needSendAdventureSettings;
    private volatile boolean needSendFoodLevel;
    @Setter
    private volatile boolean needSendInventory;
    private volatile boolean needSendHeldItem;
    private volatile boolean needSendRotation;
    private volatile boolean dimensionFix560;
    private volatile boolean needSendUpdateClientInputLocksPacket;

    /**
     * 用于修复1.20.0连续执行despawnFromAll和spawnToAll导致玩家移动不显示问题
     */
    private int lastDespawnFromAllTick;
    /**
     * 用于修复1.20.0连续执行despawnFromAll和spawnToAll导致玩家移动不显示问题
     */
    private boolean needSpawnToAll;

    @Getter
    @Setter
    protected List<PlayerFogPacket.Fog> fogStack = new ArrayList<>();

    private final @NotNull PlayerHandle playerHandle = new PlayerHandle(this);

    /**
     * Default kick message for flying
     */
    private static final String MSG_FLYING_NOT_ENABLED = "Flying is not enabled on this server";
    private static final String MSG_FLAT_HEIGHT = "This flat world requires Minecraft 1.18 or newer at this location.";

    private boolean lockCameraInput;

    private boolean lockMovementInput;

    /**
     * 上一次被甜浆果丛伤害的tick
     */
    protected int lastSweetBerryBushDamageTick;

    /**
     * 当前风弹爆发或重锤猛击的冲击点高度（NaN 表示无）；落地时只结算该点以下的摔落。
     * <p>
     * Height of the active wind-charge burst or mace smash impulse (NaN when none);
     * on landing only the drop below this height deals fall damage.
     */
    private double impulseImpactY = Double.NaN;

    private float speedToSend = DEFAULT_SPEED;

    private final Long2ObjectMap<ShapeInstance> shapes = new Long2ObjectOpenHashMap<>();

    private record ShapeInstance(DebugShape shape, int expirationTick) {
    }

    public int getStartActionTick() {
        return startAction;
    }

    /**
     * @deprecated use {@link #setUsingItem(boolean)} instead
     */
    @Deprecated(forRemoval = true)
    public void startAction() {
        this.setUsingItem(true);
    }

    /**
     * @deprecated use {@link #setUsingItem(boolean)} instead
     */
    @Deprecated(forRemoval = true)
    public void stopAction() {
        this.setUsingItem(false);
    }

    public int getLastEnderPearlThrowingTick() {
        return lastEnderPearl;
    }

    public void onThrowEnderPearl() {
        this.lastEnderPearl = this.server.getTick();
    }

    public int getLastChorusFruitTeleport() {
        return lastChorusFruitTeleport;
    }

    public void onChorusFruitTeleport() {
        this.lastChorusFruitTeleport = this.server.getTick();
    }

    public int getLastInAirTick() {
        return this.lastInAirTick;
    }

    /**
     * Set last spin attack tick to current tick
     */
    public void onSpinAttack(int riptideLevel) {
        this.riptideTicks = 50 + (riptideLevel << 5);
    }

    public BlockEnderChest getViewingEnderChest() {
        return viewingEnderChest;
    }

    public void setViewingEnderChest(BlockEnderChest chest) {
        if (chest == null && this.viewingEnderChest != null) {
            this.viewingEnderChest.getViewers().remove(this);
        } else if (chest != null) {
            chest.getViewers().add(this);
        }
        this.viewingEnderChest = chest;
    }

    public TranslationContainer getLeaveMessage() {
        return new TranslationContainer(TextFormat.YELLOW + "%multiplayer.player.left", this.displayName);
    }

    /**
     * This might disappear in the future.
     * Please use getUniqueId() instead (IP + clientId + name combo, in the future it'll change to real UUID for online auth)
     *
     * @return random client id
     */
    public Long getClientId() {
        return randomClientId;
    }

    @Override
    public boolean isBanned() {
        return this.server.getNameBans().isBanned(this.username);
    }

    @Override
    public void setBanned(boolean value) {
        if (value) {
            this.server.getNameBans().addBan(this.username, null, null, null);
            this.kick(PlayerKickEvent.Reason.NAME_BANNED, "You are banned!");
        } else {
            this.server.getNameBans().remove(this.username);
        }
    }

    @Override
    public boolean isWhitelisted() {
        return this.server.isWhitelisted(this.username.toLowerCase(Locale.ROOT));
    }

    @Override
    public void setWhitelisted(boolean value) {
        if (value) {
            this.server.addWhitelist(this.username.toLowerCase(Locale.ROOT));
        } else {
            this.server.removeWhitelist(this.username.toLowerCase(Locale.ROOT));
        }
    }

    @Override
    public Player getPlayer() {
        return this;
    }

    @Override
    public Long getFirstPlayed() {
        return this.namedTag != null ? this.namedTag.getLong("firstPlayed") : null;
    }

    @Override
    public Long getLastPlayed() {
        return this.namedTag != null ? this.namedTag.getLong("lastPlayed") : null;
    }

    @Override
    public boolean hasPlayedBefore() {
        return this.playedBefore;
    }

    public AdventureSettings getAdventureSettings() {
        return adventureSettings;
    }

    public void setAdventureSettings(AdventureSettings adventureSettings) {
        this.adventureSettings = adventureSettings.clone(this);
        this.adventureSettings.update();
    }

    public void resetInAirTicks() {
        if (this.inAirTicks != 0) {
            this.startAirTicks = 5;
        }
        this.inAirTicks = 0;
        // 缓降和漂浮每 tick 重置摔落距离，此时仍可能有合法的上升速度。
        // Slow Falling and Levitation reset fall distance every tick, even during ascent.
        if (this.onGround || this.effectAscentVelocity <= 0
                || !this.hasEffect(Effect.SLOW_FALLING) && !this.hasEffect(Effect.LEVITATION)) {
            this.effectAscentVelocity = 0;
            this.lastFlightSampleTick = -1;
        }
        this.resetFlightCheck();
    }

    public void setAllowFlight(boolean value) {
        boolean changed = this.getAllowFlight() != value;
        this.adventureSettings.set(Type.ALLOW_FLIGHT, value);
        if (!value && (this.gamemode == SURVIVAL || this.gamemode == ADVENTURE)) {
            this.adventureSettings.set(Type.FLYING, false);
        }
        // 同一权限的重发不能清空已经积累的悬空样本。
        // Resending an unchanged permission must not erase existing hover samples.
        this.adventureSettings.update(changed);
        if (changed && !value && !this.onGround) this.startAirTicks = FLIGHT_SAMPLE_GAP_TICKS;
    }

    public boolean getAllowFlight() {
        return this.adventureSettings != null && this.adventureSettings.get(Type.ALLOW_FLIGHT);
    }

    /**
     * Scale the packet and tick movement sanity limits for an authorized player who is actually
     * flying faster than vanilla. The limits are squared distances, so the speed ratio must be
     * squared as well. Everyone else keeps the original limits unchanged.
     */
    double movementSanityLimitSquared(double vanillaLimitSquared) {
        if (this.adventureSettings == null
                || !this.adventureSettings.get(Type.ALLOW_FLIGHT)
                || !this.adventureSettings.get(Type.FLYING)) {
            return vanillaLimitSquared;
        }

        float configuredFlySpeed = this.getFlySpeed();
        if (!Float.isFinite(configuredFlySpeed) || configuredFlySpeed <= DEFAULT_FLY_SPEED) {
            return vanillaLimitSquared;
        }

        double speedRatio = (double) configuredFlySpeed / DEFAULT_FLY_SPEED;
        return vanillaLimitSquared * speedRatio * speedRatio;
    }

    private double launchSpeedLimit(Vector3 origin) {
        Effect boost = this.getEffect(Effect.JUMP);
        double limit = boost == null ? 0 : 0.42 + 0.1 * (Math.min(boost.getAmplifier(), 255) + 1);
        boolean falling = this.speed != null && this.speed.y > 0 && !this.isSneaking()
                && this.server.getTick() - this.speedSampleTick <= MAX_VERTICAL_STEPS;
        if (limit == 0 && !falling) return 0;
        AxisAlignedBB feet = this.clientFeet(origin);
        if (!CollisionHelper.hasExposedBlockSupport(this.level, this, feet)) return 0;
        // 落地帧的位移被方块截短，反弹上限按终端速度计算，床只保留至多 75%。
        // Landing clips the last step. Bound the rebound by terminal speed, with at most 75% retained on beds.
        if (falling) {
            double terminalSpeed = this.getGravity() / this.getDrag();
            if (this.touchesClientBlock(feet, Block.SLIME_BLOCK)) {
                return Math.max(limit, terminalSpeed);
            }
            if (this.touchesClientBlock(feet, Block.BED_BLOCK)) {
                return Math.max(limit, terminalSpeed * 0.75);
            }
        }
        return limit;
    }

    private double levitationSpeedLimit() {
        // 漂浮每步向 0.05 × 等级靠近，再施加阻力，故实际速度上限更低。
        // Levitation approaches 0.05 blocks per level before drag further limits the speed.
        Effect effect = this.getEffect(Effect.LEVITATION);
        return effect == null ? 0 : 0.05 * (Math.min(effect.getAmplifier(), 255) + 1);
    }

    private double nextAscentVelocity(double velocity) {
        return Math.max(0, (velocity - this.getGravity()) * (1 - this.getDrag()));
    }

    private boolean hasMovementTime(int steps) {
        if (this.newPosition == null || this.pendingMovementPath == null || this.lastHorizontalTime == 0) return false;
        int elapsed = this.server.getTick() - this.lastHorizontalTick;
        return steps <= elapsed + 1 || this.movementTimeNanos() - this.lastHorizontalTime >= (steps - 1) * 50_000_000L;
    }

    private boolean isBubbleAscent(Vector3 target) {
        if (this.pendingMovementPath == null) return false;
        int size = this.pendingMovementPath.size();
        // 收包时 newPosition 仍是前一帧，结算时则是 target 本身。
        // At receipt newPosition is the preceding frame. At settlement it is the target itself.
        int count = size + (this.newPosition == target ? 1 : 2);
        if (count > FLIGHT_SAMPLE_GAP_TICKS || !this.hasMovementTime(count)) return false;
        AxisAlignedBB inside = this.clientEffectProbe(0.001f, 0.001f);
        Vector3 from = this;
        double speed = 0;
        for (int i = 0; i < count; i++) {
            Vector3 point = i < size ? this.pendingMovementPath.get(i) : i == size ? this.newPosition : target;
            double rise = point.y - from.y;
            // 柱顶的连续加速会超过水中的 0.7。首帧回落也可能与上升一起到达。
            // Successive surface boosts can exceed the submerged 0.7. The batch may include the first falling step.
            if (rise > 0.9 || point.maxPlainDistance(this) > 1) return false;
            double next = (speed - this.getGravity()) * (1 - this.getDrag());
            if (rise < 0 && Math.abs(rise - next) > 1.0E-4) return false;
            // 离开向上气泡柱后，只保留上一帧受重力和阻力衰减的余速。
            // Outside an upward column only the previous step's momentum survives gravity and drag.
            if (rise > Math.max(0, next) + 1.0E-4 && CollisionHelper.getCollisionBlocks(
                    this.level, inside, this, true, true, block -> block instanceof BlockBubbleColumn
                            && block.getDamage() == BlockBubbleColumn.DIRECTION_UP).isEmpty()) return false;
            inside.offset(point.x - from.x, rise, point.z - from.z);
            speed = rise;
            from = point;
        }
        return true;
    }

    private boolean isContinuousFall(int steps, double terminalSpeed, double finalDrop) {
        if (!this.hasMovementTime(steps) || this.pendingMovementPath.size() >= FLIGHT_SAMPLE_GAP_TICKS) return false;
        int elapsed = this.server.getTick() - this.lastHorizontalTick;

        // 空中传送后静止输入也有接收时间，但未必已有飞行样本。缺少近期速度时从静止开始核算。
        // Stationary input after a midair teleport has a receipt time but may lack a flight sample. Start from rest in that case.
        double limit = this.lastFlightSampleTick < 0 || elapsed > FLIGHT_SAMPLE_GAP_TICKS + 1
                ? this.getGravity() : terminalSpeed;
        // 上次在地板上截停的浅降可能还未达到重发阈值，客户端的下一批从地板下开始。
        // A shallow clipped fall needs no reset, so the client's next batch can start below the floor.
        if (limit < 1 && this.onGround && this.canMissFloor(this) && this.hasFootSupport(this)) limit = 1;
        double y = this.y;
        for (Vector3 position : this.pendingMovementPath) {
            double drop = y - position.y;
            if (drop < 0 || drop > limit) return false;
            limit = Math.min(terminalSpeed, drop + this.getGravity());
            y = position.y;
        }
        double last = y - this.newPosition.y;
        // 收包时 newPosition 仍为前一帧，结算时才是终点。
        // At receipt newPosition is still the previous frame. At settlement it is the endpoint.
        return last >= 0 && last <= limit && finalDrop <= last + this.getGravity();
    }

    private boolean allowsLongMovement(Vector3 target, int steps) {
        if (this.allowsVerticalMovement(target, steps)) return true;
        // 收包与结算共用距离检查。合包中的起跳可暂时超出平均速度，结算仍须逐段检查路径和时间。
        // A batched takeoff can momentarily exceed the average speed. Settlement still checks time and every segment.
        if (this.pendingMovementPath == null || this.newPosition == null || this.hasAerialMovement()
                || !this.checksMovementCollision() || !this.checksHorizontalSpeed() || this.isCreative()) return false;
        int size = this.pendingMovementPath.size();
        boolean queued = this.newPosition == target;
        int count = size + (queued ? 1 : 2);
        if (count > MAX_MOVEMENT_PATH_STEPS || queued && size == 0) return false;
        if (Math.abs(target.y - this.y) > NORMAL_JUMP_HEIGHT) {
            // 最后一帧可能刚好漏过地板。只有触及精度边界的短步下落能等到结算时修正。
            // A short final drop at a precision boundary may need to be clipped to the floor at settlement.
            Vector3 previous = queued ? this.pendingMovementPath.get(size - 1) : this.newPosition;
            double drop = previous.y - target.y;
            if (target.y > this.y || drop <= 0 || drop > this.getStepHeight()
                    || this.y - previous.y > NORMAL_JUMP_HEIGHT || !this.canMissFloor(target)) return false;
        }
        double travel = minimumRoundedTravel(this, target, count);
        double limit = HORIZONTAL_SPEED_PER_TICK * count + HORIZONTAL_BURST;
        boolean timed = this.hasMovementTime(count);
        if (travel <= limit && (!queued || timed)) return true;
        if (this.pendingSprintJumpMask == 0) return false;
        if (!timed && (this.delayedSprintTicks == 0 || !this.hasMovementTime(Math.max(1, count - this.delayedSprintTicks)))) return false;
        double extra = this.lowCeilingSprintExtra(this.newPosition, HORIZONTAL_SPEED_PER_TICK);
        return extra > 0 && travel <= limit + extra;
    }

    private boolean allowsVerticalMovement(Vector3 target, int steps) {
        if (steps < 1 || steps > FLIGHT_SAMPLE_GAP_TICKS) return false;
        double dx = target.x - this.x;
        double dz = target.z - this.z;
        double horizontalSquared = dx * dx + dz * dz;
        double dy = target.y - this.y;
        double travel = HORIZONTAL_SPEED_PER_TICK * FLIGHT_SAMPLE_GAP_TICKS;
        if (horizontalSquared > 1 && (dy >= 0 || horizontalSquared > travel * travel
                && minimumRoundedTravel(this, target, FLIGHT_SAMPLE_GAP_TICKS) > travel)) return false;
        if (steps > MAX_VERTICAL_STEPS && dy >= 0) {
            if (dy > 0 && this.isBubbleAscent(target)) return true;
            // 只有已验证的上升能补发更长的轨迹。收包和结算可能跨一刻，客户端时钟不增加额度。
            // Only a verified ascent may catch up after a real gap. Receipt and settlement can straddle one tick.
            int elapsed = this.server.getTick() - this.lastFlightSampleTick;
            if (this.effectAscentVelocity <= 0 || this.lastFlightSampleTick < 0
                    || elapsed > FLIGHT_SAMPLE_GAP_TICKS || steps > elapsed + 1) return false;
        }
        double step = target.y - (this.newPosition == null ? this.y : this.newPosition.y);
        if (dy < 0) {
            double terminalSpeed = this.getGravity() / this.getDrag();
            return steps > 1 && -step <= terminalSpeed && -dy <= terminalSpeed * steps
                    && (steps <= MAX_VERTICAL_STEPS && horizontalSquared <= 1
                        || step <= 0 && this.isContinuousFall(steps, terminalSpeed, -step));
        }

        double velocity = this.effectAscentVelocity;
        if (velocity <= 0) {
            Vector3 origin = this.pendingLanding == null ? this : this.pendingLanding;
            velocity = this.launchSpeedLimit(origin);
            if (velocity > 0) {
                steps -= this.pendingLandingStep;
                if (steps < 1) return false;
                dy = target.y - origin.y;
            }
        }
        double levitation = this.levitationSpeedLimit();
        velocity = Math.max(velocity, levitation);
        if (velocity <= 0) return false;
        // 按实际收到的位置数计算上限，不使用客户端声明的时间差。
        // Bound both the last step and the batch using received positions, never client time.
        double total = velocity;
        for (int i = 1; i < steps; i++) {
            velocity = Math.max(levitation, this.nextAscentVelocity(velocity));
            total += velocity;
        }
        return step <= velocity + 1.0E-4 && dy <= total + 1.0E-4;
    }

    void armDeniedCreativeBreakCorrection(BlockVector3 blockPos) {
        if (!this.isCreative() || this.noClip || this.riding != null
                || blockPos.distanceSquared(this) > 4
                || blockPos.getY() + CREATIVE_BREAK_POSITION_EPSILON >= this.y) {
            return;
        }

        Block block = this.level.getBlock(blockPos.asVector3(), false);
        AxisAlignedBB feet = this.boundingBox.clone().shrink(0.05, 0, 0.05);
        feet.setMinY(this.y - 0.05);
        feet.setMaxY(this.y + CREATIVE_BREAK_POSITION_EPSILON);
        if (!block.collidesWithBB(feet)) {
            return;
        }

        this.deniedCreativeBreakLevel = this.level;
        this.deniedCreativeBreakBlock = new BlockVector3(
                blockPos.getX(), blockPos.getY(), blockPos.getZ());
        this.deniedCreativeBreakExpiresAtTick = this.server.getTick()
                + CREATIVE_BREAK_CORRECTION_TICKS;
    }

    private Vector3 correctDeniedCreativeBreakMovement(Vector3 clientPos) {
        if (this.deniedCreativeBreakBlock == null) {
            return clientPos;
        }
        if (!this.isCreative() || this.noClip || this.riding != null
                || this.level != this.deniedCreativeBreakLevel
                || this.server.getTick() > this.deniedCreativeBreakExpiresAtTick) {
            this.clearDeniedCreativeBreakCorrection();
            return clientPos;
        }
        if (clientPos.y >= this.y) {
            return clientPos;
        }

        Block block = this.level.getBlock(this.deniedCreativeBreakBlock.asVector3(), false);
        AxisAlignedBB targetFeet = this.boundingBox
                .getOffsetBoundingBox(clientPos.x - this.x, 0, clientPos.z - this.z)
                .shrink(0.05, 0, 0.05);
        targetFeet.setMinY(clientPos.y);
        targetFeet.setMaxY(this.y + CREATIVE_BREAK_POSITION_EPSILON);
        if (!block.collidesWithBB(targetFeet)) {
            this.clearDeniedCreativeBreakCorrection();
            return clientPos;
        }

        // Locate the highest crossed surface using the block's actual collision
        // predicate. getBoundingBox() alone omits the upper half of stairs.
        // Testing the interval above each midpoint makes the search monotonic,
        // including blocks whose collision consists of disconnected pieces.
        double lowerY = clientPos.y;
        double upperY = this.y + CREATIVE_BREAK_POSITION_EPSILON;
        for (int probe = 0; probe < 40 && upperY - lowerY > 1.0E-7; probe++) {
            double middleY = (lowerY + upperY) * 0.5;
            targetFeet.setMinY(middleY);
            if (block.collidesWithBB(targetFeet)) {
                lowerY = middleY;
            } else {
                upperY = middleY;
            }
        }
        // A replacement block may enclose the current feet. Preserve the existing
        // denial guard without pushing the player above their accepted height.
        double floorY = Math.min(this.y, upperY);
        double crossedAt = (this.y - floorY) / (this.y - clientPos.y);
        targetFeet.offset(-(clientPos.x - this.x) * (1 - crossedAt), 0,
                -(clientPos.z - this.z) * (1 - crossedAt));
        targetFeet.setMinY(floorY - CREATIVE_BREAK_POSITION_EPSILON);
        targetFeet.setMaxY(floorY + CREATIVE_BREAK_POSITION_EPSILON);
        if (!block.collidesWithBB(targetFeet)) {
            // Diagonal motion may enter this column after passing below its top.
            this.clearDeniedCreativeBreakCorrection();
            return clientPos;
        }

        return new Vector3(clientPos.x, floorY, clientPos.z);
    }

    private void clearDeniedCreativeBreakCorrection() {
        this.deniedCreativeBreakLevel = null;
        this.deniedCreativeBreakBlock = null;
    }

    public void setAllowModifyWorld(boolean value) {
        this.adventureSettings.set(Type.WORLD_IMMUTABLE, !value);
        this.adventureSettings.set(Type.MINE, value);
        this.adventureSettings.set(Type.BUILD, value);
        this.adventureSettings.update();
    }

    public void setAllowInteract(boolean value) {
        setAllowInteract(value, value);
    }

    public void setAllowInteract(boolean value, boolean containers) {
        this.adventureSettings.set(Type.WORLD_IMMUTABLE, !value);
        this.adventureSettings.set(Type.DOORS_AND_SWITCHED, value);
        this.adventureSettings.set(Type.OPEN_CONTAINERS, containers);
        this.adventureSettings.update();
    }

    public void setAutoJump(boolean value) {
        this.adventureSettings.set(Type.AUTO_JUMP, value);
        this.adventureSettings.update();
    }

    public boolean hasAutoJump() {
        return this.adventureSettings.get(Type.AUTO_JUMP);
    }

    @Override
    public void spawnTo(Player player) {
        if (this.spawned && player.spawned &&
                this.isAlive() && player.isAlive()
                && player.getLevel() == this.level && player.canSee(this) &&
                (!this.isSpectator() || (this.server.useClientSpectator && player.protocol >= ProtocolInfo.v1_19_30)) &&
                this.showToOthers) {
            super.spawnTo(player);
            if (this.isSpectator()) {
                UpdatePlayerGameTypePacket pk = new UpdatePlayerGameTypePacket();
                pk.gameType = GameType.from(getClientFriendlyGamemode(gamemode));
                pk.entityId = this.getId();
                player.dataPacket(pk);
            }
        }
    }

    public boolean getRemoveFormat() {
        return removeFormat;
    }

    public void setRemoveFormat() {
        this.setRemoveFormat(true);
    }

    public void setRemoveFormat(boolean remove) {
        this.removeFormat = remove;
    }

    public boolean canSee(Player player) {
        return !this.hiddenPlayers.containsKey(player.getUniqueId());
    }

    public void hidePlayer(Player player) {
        if (this == player) {
            return;
        }
        this.hiddenPlayers.put(player.getUniqueId(), player);
        // 不清 sentSkins：despawn 只发 RemoveEntityPacket，不下发 PlayerList(REMOVE)，
        // 清掉会让随后的 showPlayer 重发 ADD，触发网易 V860 玩家隐形。保留记录则 spawnTo
        // 的 ADD 守卫会去重，实体仅由 AddPlayerPacket 重新生成。Tab 条目不受影响。
        // <p>
        // Don't clear sentSkins: despawn only sends RemoveEntityPacket, not PlayerList(REMOVE),
        // so clearing would make showPlayer resend ADD and trigger NetEase V860 invisibility.
        // Keeping the record lets the spawnTo ADD guard deduplicate; the entity is respawned via
        // AddPlayerPacket and the Tab entry is untouched.
        player.despawnFrom(this);
    }

    public void showPlayer(Player player) {
        if (this == player) {
            return;
        }
        this.hiddenPlayers.remove(player.getUniqueId());
        if (player.isOnline()) {
            player.spawnTo(this);
        }
    }

    @Override
    public boolean canCollideWith(Entity entity) {
        return false;
    }

    public boolean canPickupXP() {
        return this.canPickupXP;
    }

    public void setCanPickupXP(boolean canPickupXP) {
        this.canPickupXP = canPickupXP;
    }

    @Override
    public void resetFallDistance() {
        super.resetFallDistance();
        this.resetInAirTicks();
    }

    /**
     * 记录最新冲击点，冲击点以上部分的摔落不造成伤害。
     * <p>
     * Records the latest impulse impact; the drop above its height deals no fall damage.
     */
    public void setIgnoreFallDamageFromCurrentImpulse(double impactY) {
        this.impulseImpactY = impactY;
    }

    /**
     * 合并重锤猛击冲击点，保留较低高度以延续当前冲击的摔落结算。
     * <p>
     * Merges a mace smash impact, keeping the lower height for the active impulse.
     */
    public void setIgnoreFallDamageFromCurrentMaceSmash(double impactY) {
        this.impulseImpactY = Double.isNaN(this.impulseImpactY) ? impactY : Math.min(this.impulseImpactY, impactY);
    }

    @Override
    protected void updateFallState(boolean onGround) {
        if (onGround && !Double.isNaN(this.impulseImpactY) && this.highestPosition > this.y) {
            // 先把最高点收窄到冲击点，父类按收窄后的高度结算并重置
            // Clamp the apex to the impulse height first; the superclass settles and resets from there
            this.highestPosition = this.y + Math.max(0, Math.min(this.highestPosition - this.y, this.impulseImpactY - this.y));
            this.impulseImpactY = Double.NaN;
        }
        super.updateFallState(onGround);
    }

    @Override
    public boolean isOnline() {
        return this.connected && this.loggedIn;
    }

    @Override
    public boolean isOp() {
        return this.server.isOp(this.username);
    }

    @Override
    public void setOp(boolean value) {
        if (value == this.isOp()) {
            return;
        }

        if (value) {
            this.server.addOp(this.username);
        } else {
            this.server.removeOp(this.username);
        }

        this.recalculatePermissions();
        this.adventureSettings.update();
        this.sendCommandData();
    }

    /**
     * Set visibility of player's admin status on the player list
     */
    public void setShowAdmin(boolean showAdmin) {
        this.showAdmin = showAdmin;
    }

    /**
     * Get visibility of player's admin status on the player list
     */
    public boolean showAdmin() {
        return this.showAdmin;
    }

    @Override
    public boolean isPermissionSet(String name) {
        return this.perm.isPermissionSet(name);
    }

    @Override
    public boolean isPermissionSet(Permission permission) {
        return this.perm.isPermissionSet(permission);
    }

    @Override
    public boolean hasPermission(String name) {
        return this.perm != null && this.perm.hasPermission(name);
    }

    @Override
    public boolean hasPermission(Permission permission) {
        return this.perm.hasPermission(permission);
    }

    @Override
    public PermissionAttachment addAttachment(Plugin plugin) {
        return this.addAttachment(plugin, null);
    }

    @Override
    public PermissionAttachment addAttachment(Plugin plugin, String name) {
        return this.addAttachment(plugin, name, null);
    }

    @Override
    public PermissionAttachment addAttachment(Plugin plugin, String name, Boolean value) {
        return this.perm.addAttachment(plugin, name, value);
    }

    @Override
    public void removeAttachment(PermissionAttachment attachment) {
        this.perm.removeAttachment(attachment);
    }

    @Override
    public void recalculatePermissions() {
        this.server.getPluginManager().unsubscribeFromPermission(Server.BROADCAST_CHANNEL_USERS, this);
        this.server.getPluginManager().unsubscribeFromPermission(Server.BROADCAST_CHANNEL_ADMINISTRATIVE, this);

        if (this.perm == null) {
            return;
        }

        this.perm.recalculatePermissions();

        if (this.hasPermission(Server.BROADCAST_CHANNEL_USERS)) {
            this.server.getPluginManager().subscribeToPermission(Server.BROADCAST_CHANNEL_USERS, this);
        }

        if (this.hasPermission(Server.BROADCAST_CHANNEL_ADMINISTRATIVE)) {
            this.server.getPluginManager().subscribeToPermission(Server.BROADCAST_CHANNEL_ADMINISTRATIVE, this);
        }

        if (this.enableClientCommand && spawned) this.sendCommandData();
    }

    /**
     * Are commands enabled for this player on the client side
     *
     * @return commands enabled
     */
    public boolean isEnableClientCommand() {
        return this.enableClientCommand;
    }

    public void setEnableClientCommand(boolean enable) {
        this.enableClientCommand = enable;
        SetCommandsEnabledPacket pk = new SetCommandsEnabledPacket();
        pk.enabled = enable;
        this.dataPacket(pk);
        if (enable) this.sendCommandData();
    }

    public void sendCommandData() {
        Map<String, CommandDataVersions> data = new LinkedHashMap<>();

        for (Command command : this.server.getCommandMap().getCommands().values()) {
            //1.20.0+客户端自带help命令
            if (this.protocol >= ProtocolInfo.v1_20_0_23) {
                if (command instanceof HelpCommand || "help".equalsIgnoreCase(command.getName())) {
                    continue;
                }
            }
            if (!command.testPermissionSilent(this) || !command.isRegistered()) {
                continue;
            }

            data.put(command.getName(), command.generateCustomCommandData(this));
        }

        if (!data.isEmpty()) {
            AvailableCommandsPacket pk = new AvailableCommandsPacket();
            pk.commands = data;
            this.dataPacket(pk);
        }
    }

    @Override
    public Map<String, PermissionAttachmentInfo> getEffectivePermissions() {
        return this.perm.getEffectivePermissions();
    }

    public Player(SourceInterface interfaz, Long clientID, InetSocketAddress socketAddress) {
        super(null, new CompoundTag());
        this.interfaz = interfaz;
        this.networkSession = interfaz.getSession(socketAddress);
        this.perm = new PermissibleBase(this);
        this.server = Server.getInstance();
        this.rawSocketAddress = socketAddress;
        this.socketAddress = socketAddress;
        this.loaderId = Level.generateChunkLoaderId(this);
        this.gamemode = this.server.getGamemode();
        this.setLevel(this.server.getDefaultLevel());
        this.viewDistance = this.server.getViewDistance();
        this.chunkRadius = viewDistance;
        this.boundingBox = new SimpleAxisAlignedBB(0, 0, 0, 0, 0, 0);
    }

    @Override
    protected void initEntity() {
        super.initEntity();

        this.addDefaultWindows();
    }

    @Override
    public boolean isEntity() {
        return true;
    }

    @Override
    public Entity asEntity() {
        return this;
    }

    @Override
    public boolean isPlayer() {
        return true;
    }

    @Override
    public Player asPlayer() {
        return this;
    }

    public void removeAchievement(String achievementId) {
        achievements.remove(achievementId);
    }

    public boolean hasAchievement(String achievementId) {
        return achievements.contains(achievementId);
    }

    public boolean isConnected() {
        return connected;
    }

    public String getDisplayName() {
        return this.displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
        updatePlayerListData(true);
    }

    @Override
    public void setSkin(Skin skin) {
        Skin previousSkin = this.getSkin();
        // 公共默认皮肤不能承载单账号归属；其余皮肤未声明归属时继承当前账号，覆盖异步预登录路径
        // The shared default cannot carry a per-account owner; other skins inherit it when omitted,
        // covering async pre-login paths
        if (previousSkin != null && !previousSkin.getUdid().isEmpty() && skin.getUdid().isEmpty()) {
            if (skin == Skin.NO_PERSONA_SKIN) {
                skin = previousSkin.getDefaultSkin();
            } else {
                skin.setUdid(previousSkin.getUdid());
            }
        }
        if (skin.isFullyTransparent()) {
            skin = skin.getDefaultSkin();
        }
        super.setSkin(skin);
        if (!this.spawned) {
            return;
        }

        Player[] playerListViewers = this.server.playerList.values().stream()
                .filter(viewer -> viewer.sentSkins.contains(this.getUniqueId()))
                .filter(viewer -> !PlayerEntitySkinSender.requiresRetainedEntry(viewer))
                .toArray(Player[]::new);
        if (playerListViewers.length > 0) {
            this.server.updatePlayerListData(
                    new PlayerListPacket.Entry(this.getUniqueId(), this.getId(), this.displayName, skin, this.loginChainData.getXUID(), this.getLocatorBarColor()),
                    playerListViewers);
        }

        for (Player viewer : this.server.playerList.values()) {
            if (!PlayerEntitySkinSender.requiresRetainedEntry(viewer)
                    || !viewer.sentSkins.contains(this.getUniqueId())) {
                continue;
            }
            viewer.confirmedSkins.remove(this.getUniqueId());
            PlayerSkinPacket packet = new PlayerSkinPacket();
            packet.uuid = this.getUniqueId();
            packet.skin = skin;
            packet.newSkinName = skin.getSkinId();
            packet.oldSkinName = previousSkin != null ? previousSkin.getSkinId() : "";
            viewer.dataPacket(packet);
        }
    }

    public Color getLocatorBarColor() {
        if (this.locatorBarColor == null) {
            ThreadLocalRandom random = ThreadLocalRandom.current();
            this.locatorBarColor = new Color(random.nextFloat(), random.nextFloat(), random.nextFloat());
        }
        return this.locatorBarColor;
    }

    public void setLocatorBarColor(Color locatorBarColor) {
        this.locatorBarColor = locatorBarColor;
        updatePlayerListData(true);
    }

    void updatePlayerListData(boolean onlyWhenSpawned) {
        if (this.spawned || !onlyWhenSpawned) {
            PlayerListPacket.Entry entry = new PlayerListPacket.Entry(
                    this.getUniqueId(), this.getId(), this.displayName, this.getSkin(),
                    this.loginChainData.getXUID(), this.getLocatorBarColor());
            Player[] standardViewers = this.server.playerList.values().stream()
                    .filter(viewer -> viewer.sentSkins.contains(this.getUniqueId()))
                    .filter(viewer -> !PlayerEntitySkinSender.requiresRetainedEntry(viewer))
                    .toArray(Player[]::new);
            if (standardViewers.length > 0) {
                this.server.updatePlayerListData(entry, standardViewers);
            }

            this.server.playerList.values().stream()
                    .filter(viewer -> viewer.sentSkins.contains(this.getUniqueId()))
                    .filter(PlayerEntitySkinSender::requiresRetainedEntry)
                    .forEach(viewer -> PlayerEntitySkinSender.replacePlayerListEntry(viewer, entry));
        }
    }

    public String getRawAddress() {
        return this.rawSocketAddress.getAddress().getHostAddress();
    }

    public int getRawPort() {
        return this.rawSocketAddress.getPort();
    }

    public InetSocketAddress getRawSocketAddress() {
        return this.rawSocketAddress;
    }

    public String getAddress() {
        return this.socketAddress.getAddress().getHostAddress();
    }

    public int getPort() {
        return this.socketAddress.getPort();
    }

    public InetSocketAddress getSocketAddress() {
        return this.socketAddress;
    }

    public Position getNextPosition() {
        return this.newPosition != null ? new Position(this.newPosition.x, this.newPosition.y, this.newPosition.z, this.level) : this.getPosition();
    }

    public boolean isSleeping() {
        return this.sleeping != null;
    }

    // EaseCation uses a compact sleeping body; ordinary posture and wire offsets stay native.
    @Override
    public float getWidth() {
        return this.isSleeping() ? 0.2f : super.getWidth();
    }

    @Override
    public float getLength() {
        return this.isSleeping() ? 0.2f : super.getLength();
    }

    @Override
    public float getHeight() {
        return this.isSleeping() ? 0.2f : super.getHeight();
    }

    @Override
    public float getEyeHeight() {
        return this.isSleeping() ? 0.18f : super.getEyeHeight();
    }

    public int getInAirTicks() {
        return this.inAirTicks;
    }

    /**
     * Returns whether the player is currently using an item (right-click and hold).
     *
     * @return whether the player is currently using an item
     */
    public boolean isUsingItem() {
        return this.startAction >= 0 && this.getDataFlag(DATA_FLAGS, DATA_FLAG_ACTION)
                && (this.usingItemSlot < 0 || (this.inventory != null && this.inventory.getHeldItemIndex() == this.usingItemSlot));
    }

    public void setUsingItem(boolean value) {
        this.itemUseGeneration++;
        if (!value && this.crossbowInput != null) {
            this.crossbowInput.reset();
        }
        this.spearPress = null;
        this.spearCharge = value && this.inventory != null
                && this.inventory.getItemInHandFast() instanceof ItemSpear spear && spear.isSupportedOn(this.gameVersion)
                ? new SpearCharge(this.inventory.getHeldItemRevision(), this.level, this.gamemode) : null;
        this.startAction = value ? this.server.getTick() : -1;
        this.usingItemSlot = value && this.inventory != null ? this.inventory.getHeldItemIndex() : -1;
        this.setDataFlag(DATA_FLAGS, DATA_FLAG_ACTION, value);
    }

    public String getButtonText() {
        return this.buttonText;
    }

    public void setButtonText(String text) {
        if (!text.equals(buttonText)) {
            this.buttonText = text;
            this.setDataPropertyAndSendOnlyToSelf(new StringEntityData(Entity.DATA_INTERACTIVE_TAG, this.buttonText));
        }
    }

    public void unloadChunk(int x, int z) {
        this.unloadChunk(x, z, null);
    }

    public void unloadChunk(int x, int z, Level level) {
        long index = Level.chunkHash(x, z);
        if (this.releaseChunkSubscription(level == null ? this.level : level, index) && this.loadQueue.remove(index)) {
            this.chunkOrderDirty = true;
        }
    }

    private boolean releaseChunkSubscription(Level level, long index) {
        int x = Level.getHashX(index);
        int z = Level.getHashZ(index);
        Level sourceLevel = this.level;
        long sourceEpoch = this.chunkDeliveryEpoch;
        long sourceOrderEpoch = this.chunkOrderEpoch;
        if (this.usedChunks.containsKey(index)) {
            // Only live entities have viewers; abandoning a chunk must not reload it from storage.
            for (Entity entity : level.getChunkEntities(x, z, false).values()) {
                if (entity == this) continue;
                entity.despawnFrom(this);
                if (this.level != sourceLevel || this.chunkDeliveryEpoch != sourceEpoch
                        || this.chunkOrderEpoch != sourceOrderEpoch) return false;
            }

            if (this.spawned && this.subChunkRequestState != null && PlayerChunkTransfer.clearsOverlappingColumns(this.gameVersion)) {
                this.getOrCreateChunkTransfer().rememberUnloadedColumn(index);
            }
            if (this.usedChunks.remove(index) != null) {
                this.chunkOrderDirty = true;
            }
        }
        if (this.blockView != null) this.blockView.forgetColumn(index);
        if (this.subChunkRequestState != null) this.subChunkRequestState.forgetColumn(index);
        level.unregisterChunkLoader(this, x, z);
        return true;
    }

    private PlayerChunkTransfer getOrCreateChunkTransfer() {
        if (this.chunkTransfer == null) {
            this.chunkTransfer = new PlayerChunkTransfer(this, this.subChunkRequestState, this.loadQueue);
        }
        return this.chunkTransfer;
    }

    @ApiStatus.Internal
    public boolean isChangingLevel() {
        return this.transferOwner != null;
    }

    private boolean transferTo(Level target, BooleanSupplier move) {
        Level source = this.level;
        Thread caller = Thread.currentThread();
        if (this.transferOwner == caller) return move.getAsBoolean();
        if (this.isChangingLevel()) return false;
        if (target == null || source == target || source == null
                || (!source.isParallelTickEnabled() && !target.isParallelTickEnabled())) {
            return move.getAsBoolean();
        }
        synchronized (this.preSpawnPacketLock) {
            if (this.closing || !this.connected || this.transferOwner != null || this.level != source) return false;
            this.transferOwner = caller;
        }
        try {
            // 旧线程可能已进入玩家更新，等它越过本轮后才允许拆卸旧视野。
            // An update may have passed the guard already. Fence it before dismantling the old view.
            boolean sourceOwner = source.isParallelTickEnabled() ? source.isOwnThread() : this.server.isPrimaryThread();
            if (!sourceOwner && !this.awaitSourceTick(source)) return false;
            return this.level == source && !this.closed && move.getAsBoolean();
        } finally {
            synchronized (this.preSpawnPacketLock) {
                // 旧世界可能还没有取出已接收的包，新包不能越过这批包。
                // Keep ingress paused until the old owner hands off all accepted packets.
                if (this.queuedLevelPackets > 0) this.transferPacketsPending = true;
                this.transferOwner = null;
            }
        }
    }

    private boolean awaitSourceTick(Level source) {
        CompletableFuture<Void> ready = new CompletableFuture<>();
        try {
            source.scheduleSyncTask(() -> ready.complete(null));
            ready.get(5, TimeUnit.SECONDS);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException | TimeoutException | RejectedExecutionException e) {
            this.server.getLogger().warning("Cannot transfer " + this.getName() + " from " + source.getName(), e);
            return false;
        }
    }

    private static final long LONG_TICK_GRACE_MILLIS = 60_000L;
    private static final long LONG_TICK_GRACE_MILLIS_PRIMARY = 25_000L;
    // 主线程等待总预算硬封顶：宽限+轮次上界加 stop join/teardown 会逼近 Watchdog 60s 阈值；非主线程不受监控，不设预算
    // Hard cap so the grace+rounds bound plus stop-join/teardown stays under the 60s Watchdog threshold; non-primary waiters are unmonitored
    private static final long LEVEL_THREAD_WAIT_BUDGET_MILLIS_PRIMARY = 35_000L;

    private boolean levelThreadUnresponsive(CompletableFuture<Void> future, Level level) {
        // tick 开始时间戳在单次 tick 内不推进，执行中的长 tick 会被误判成无进展，故辅以 tick 年龄宽限
        // The tick-start timestamp freezes mid-tick, so a running long tick looks like no-progress; the age grace covers that
        boolean primaryWaiter = this.server.isPrimaryThread();
        long graceMillis = primaryWaiter ? LONG_TICK_GRACE_MILLIS_PRIMARY : LONG_TICK_GRACE_MILLIS;
        int rounds = primaryWaiter ? 2 : 5;
        long deadlineMillis = primaryWaiter
                ? System.currentTimeMillis() + LEVEL_THREAD_WAIT_BUDGET_MILLIS_PRIMARY
                : Long.MAX_VALUE;
        long lastProgressMillis = level.getLevelThreadLastTickMillis();
        for (int round = 0; round < rounds; round++) {
            long waitMillis = 10_000L;
            if (deadlineMillis != Long.MAX_VALUE) {
                waitMillis = Math.min(waitMillis, deadlineMillis - System.currentTimeMillis());
                if (waitMillis <= 0) {
                    this.server.getLogger().warning("Level thread for '" + level.getName()
                            + "' still busy at the end of the primary-thread wait budget; treating as stuck");
                    return true;
                }
            }
            try {
                future.get(waitMillis, TimeUnit.MILLISECONDS);
                return false;
            } catch (TimeoutException e) {
                long nowProgress = level.getLevelThreadLastTickMillis();
                if (deadlineMillis != Long.MAX_VALUE && System.currentTimeMillis() >= deadlineMillis) {
                    this.server.getLogger().warning("Level thread for '" + level.getName()
                            + "' still busy at the end of the primary-thread wait budget; treating as stuck");
                    return true;
                }
                if (nowProgress > lastProgressMillis) {
                    lastProgressMillis = nowProgress;
                    this.server.getLogger().warning("Level thread for '" + level.getName()
                            + "' is still busy (ticks are progressing); extending the wait");
                    continue;
                }
                long tickAgeMillis = lastProgressMillis > 0 ? System.currentTimeMillis() - lastProgressMillis : -1L;
                if (tickAgeMillis >= 0 && tickAgeMillis < graceMillis) {
                    this.server.getLogger().warning("Level thread for '" + level.getName()
                            + "' is mid-tick (" + (tickAgeMillis / 1000) + "s so far); extending the wait");
                    round--; // 宽限不消耗轮次 / the grace does not consume a round
                    continue;
                }
                this.server.getLogger().warning("Level thread for '" + level.getName()
                        + "' is unresponsive with no tick progress beyond the grace; treating as stuck");
                return true;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return true;
            } catch (ExecutionException e) {
                this.server.getLogger().logException(e.getCause());
                return false;
            }
        }
        this.server.getLogger().warning("Level thread for '" + level.getName()
                + "' keeps ticking but never completes the task; treating as stuck");
        return true;
    }

    /**
     * 仅在线程退出后补做收尾，仍存活的线程会在退出前排空已接收任务。
     * <p>
     * Only fall back after the owner exits. A live owner still drains its accepted work on shutdown.
     */
    private void runAfterLevelThreadStops(Level level, String action, Runnable queuedAction) {
        level.stopLevelThread();
        if (!level.isLevelThreadAlive()) {
            queuedAction.run();
        } else {
            this.server.getLogger().error("Level thread for '" + level.getName()
                    + "' remains stuck, leaving '" + action + "' on its owner");
        }
    }

    private void unloadChunks(boolean online) {
        ++this.chunkDeliveryEpoch;
        if (this.level != null) this.level.cancelChunkPrefetches(this);
        this.chunkPublisherUpdatePending = false;
        this.pendingChunkRetries.clear();
        this.pendingWorldPosition = null;
        this.netEaseWorldLanding = null;
        if (online && this.spawned && this.protocol >= ProtocolInfo.v1_19_10) {
            this.getOrCreateChunkTransfer().rememberColumns();
            if (PlayerChunkTransfer.needsNetEaseViewSync(this.gameVersion)) {
                // 网易端会恢复该维度上次的地形，离开前发送的清空包无效。回到该维度时再清理。
                // NetEase restores terrain per dimension and ignores clears on exit. Clear it on return.
                if (this.dimensionTransfers == null) this.dimensionTransfers = new Int2ObjectOpenHashMap<>(3);
                this.dimensionTransfers.put(this.level.getDimension(), this.chunkTransfer);
                this.lastTeleportTick = -1;
                this.sendingViewChunks = true;
                this.awaitingWorldLanding |= this.usedChunks.containsValue(Boolean.TRUE);
                // 服务器队列清空后，旧图外圈仍可能堵在网络中。连切时优先发送落脚区。
                // Outer columns can remain in flight after the queue drains. Prioritize landings on rapid switches.
                int tick = this.server.getTick();
                boolean recent = this.lastOuterChunkTick != 0 && tick - this.lastOuterChunkTick <= CHUNK_ORDER_INTERVAL;
                boolean expanding = this.lastChunkOrderState != null && this.chunkRadius > this.lastChunkOrderState.chunkRadius
                        && this.chunkRoundTripTicks() > 1;
                if (this.awaitingWorldLanding && (recent || expanding || this.resumeWorldViewTick != 0
                        || !this.loadQueue.isEmpty() || this.usedChunks.containsValue(Boolean.FALSE))) {
                    // 连切期间留出一次网络往返，避免上一张图刚恢复的外圈排到下一次传送前面。
                    // Give the last transfer one round trip before resuming its outer columns on a slow connection.
                    this.resumeWorldViewTick = tick + CHUNK_ORDER_INTERVAL + this.chunkRoundTripTicks();
                }
            }
        } else {
            this.chunkTransfer = null;
            this.dimensionTransfers = null;
            this.sendingViewChunks = false;
            this.awaitingWorldLanding = false;
            this.resumeWorldViewTick = 0;
            this.dimensionLoadingScreenId = null;
        }
        // 已声明的缓存哈希属于连接，换图后仍可能收到缺失请求。旧图的坐标请求必须失效。
        // A connection may report missing hashes after a switch. Retire requests tied to the old world.
        if (online && this.blobCacheState != null && this.subChunkRequestState != null
                && (!this.gameVersion.isNetEase() || PlayerChunkTransfer.clearsOverlappingColumns(this.gameVersion))) {
            this.subChunkRequestState.clearChunkRequests();
        } else {
            this.clearBlobCacheState();
        }
        for (long index : this.usedChunks.keySet()) {
            int chunkX = Level.getHashX(index);
            int chunkZ = Level.getHashZ(index);
            this.level.unregisterChunkLoader(this, chunkX, chunkZ);

            Map<Long, Entity> chunkEntities = level.getChunkEntities(chunkX, chunkZ, false);
            Iterator<Entity> entities = BaseFullChunk.nativeEntityScanIterator(chunkEntities);
            if (entities == null) entities = chunkEntities.values().iterator();
            while (entities.hasNext()) {
                Entity entity = entities.next();
                if (entity == this) continue;
                if (online) {
                    entity.despawnFrom(this);
                } else {
                    entity.hasSpawned.remove(loaderId);
                }
            }
        }

        if (this.blockView != null) this.blockView.clear();
        this.usedChunks.clear();
        this.loadQueue.clear();
    }

    public Position getSpawn() {
        if (this.spawnBlockPosition != null && this.spawnBlockPosition.isValid()) {
            return this.spawnBlockPosition;
        } else if (this.spawnPosition != null && this.spawnPosition.isValid()) {
            return this.spawnPosition;
        } else {
            return this.server.getDefaultLevel().getSafeSpawn();
        }
    }

    private boolean canEnterFlatPosition(Position target) {
        Level world = target.level != null ? target.level : this.level;
        if (this.protocol >= ProtocolInfo.v1_18_0 || world == null || !(world.getGenerator() instanceof Flat flat)) {
            return true;
        }
        // 旧客户端收不到负高度区块，但已生成区块可能有玩家搭建的平台。
        // Older clients cannot see negative sections, but players may have built a platform above them.
        if (target.y < 1) {
            return false;
        }
        if (flat.supportsLegacyHeight(target.getFloorY())) {
            return true;
        }
        FullChunk chunk = world.getChunk(target.getChunkX(), target.getChunkZ(), false);
        if (chunk == null || !chunk.isGenerated()) {
            return false;
        }
        for (int y = Math.min(target.getFloorY() - 1, 255); y >= 0; y--) {
            int[] state = chunk.getBlockState(target.getFloorX() & 15, y, target.getFloorZ() & 15);
            if (world.isFullBlock(Block.get(state[0], state[1]))) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private Position compatibleSpawn(Position target) {
        if (canEnterFlatPosition(target)) {
            return target;
        }
        Position fallback = (target.level != null ? target.level : this.level).getSafeSpawn();
        if (canEnterFlatPosition(fallback)) {
            return fallback;
        }
        this.close(this.getLeaveMessage(), MSG_FLAT_HEIGHT);
        return null;
    }

    public void checkSpawnBlockPosition() {
        if (this.spawnBlockPosition != null && this.spawnBlockPosition.isValid()) {
            Block spawnBlock = spawnBlockPosition.getLevelBlock();
            if (spawnBlock == null || !isValidRespawnBlock(spawnBlock)) {
                this.spawnBlockPosition = null;
                this.sendMessage(new TranslationContainer(TextFormat.GRAY + "%tile." + (this.getLevel().getDimension() == Level.DIMENSION_OVERWORLD ? "bed" : "respawn_anchor") + ".notValid"));
            }
        }
    }

    protected boolean isValidRespawnBlock(Block block) {
        if (block.getId() == BlockID.RESPAWN_ANCHOR && block.getLevel().getDimension() == Level.DIMENSION_NETHER) {
            BlockRespawnAnchor anchor = (BlockRespawnAnchor) block;
            return anchor.getCharge() > 0;
        }
        if (block.getId() == BlockID.BED_BLOCK && block.getLevel().getDimension() == Level.DIMENSION_OVERWORLD) {
            BlockBed bed = (BlockBed) block;
            return bed.isBedValid();
        }

        return false;
    }

    @ApiStatus.Internal
    public boolean hasClientChunk(long index) {
        // 重发排队和首次发送均标记为 false，但重发期间客户端仍持有旧列。
        // Both first sends and queued resends are false. A resend leaves the previous column visible.
        Boolean sent = this.usedChunks.get(index);
        return sent == Boolean.TRUE || sent == Boolean.FALSE && this.subChunkRequestState != null
                && this.subChunkRequestState.hasSentColumn(index);
    }

    public void sendChunk(int x, int z, DataPacket packet) {
        if (!this.connected) {
            return;
        }

        long index = Level.chunkHash(x, z);
        LevelChunkPacket shell = packet instanceof LevelChunkPacket column && column.requestSubChunks ? column : null;
        if (shell == null && this.needsPullChunkReplacement(index)) {
            shell = this.chunkTransfer.rebuildShell(index);
            if (shell == null) {
                this.requestChunkRetry(index);
                return;
            }
            packet = shell;
        }
        Level sourceLevel = this.level;
        long sourceEpoch = this.chunkDeliveryEpoch;
        long sourceOrderEpoch = this.chunkOrderEpoch;
        boolean tracked = this.usedChunks.containsKey(index);
        boolean submitted = false;
        ChunkSubmissionGuard previousGuard = this.chunkSubmissionGuard;
        ChunkSubmissionGuard guard = new ChunkSubmissionGuard(packet, sourceLevel, sourceEpoch, index, tracked);
        var changes = this.blockView != null && packet instanceof BatchPacket && sourceLevel != null
                ? sourceLevel.captureColumnChanges(index, true) : null;
        this.chunkSubmissionGuard = guard;
        try {
            submitted = this.dataPacket(packet);
        } finally {
            this.chunkSubmissionGuard = previousGuard;
            if (!submitted && tracked) {
                // 插件取消(DataPacketSendEvent)同样走重试，每个重排窗口内每 tick 一次 / A plugin cancel (DataPacketSendEvent) retries too, once per tick until the next reorder
                this.dispatchChunkRetry(new ChunkRetry(sourceLevel, sourceEpoch, sourceOrderEpoch, index));
            }
        }
        if (!submitted || !isChunkSubmissionContextCurrent(sourceLevel, sourceEpoch, index, tracked)) {
            return;
        }
        if (this.blockView != null && packet instanceof BatchPacket) this.blockView.onColumnSent(index, changes);
        this.usedChunks.put(index, Boolean.TRUE);
        this.chunksSent++;

        this.trackColumnSent(index, shell);

        if (this.spawned) {
            for (Entity entity : this.level.getChunkEntities(x, z).values()) {
                if (this != entity && !entity.closed && entity.isAlive()) {
                    entity.spawnTo(this);
                }
            }
        }

        // 只有按需拉取的列才随子区块发送方块实体，同一玩家也可能收到完整列。
        // Only requested sections carry their own block entities. The same player can also receive full columns.
        if (this.protocol >= ProtocolInfo.v1_19_10 && shell == null) {
            for (BlockEntity blockEntity : this.level.getChunkBlockEntities(x, z).values()) {
                if (!(blockEntity instanceof BlockEntityItemFrame) && !(blockEntity instanceof BlockEntityCampfire))
                    continue;
                ((BlockEntitySpawnable) blockEntity).spawnTo(this);
            }
        }

        // 加载期间再次传送，客户端可能丢弃新落点外围的空列。整圈发完仍未确认时再补齐。
        // A second teleport can discard outer padding. Retry after the view drains if loading is still unconfirmed.
        if (this.dimensionLoadingScreenId != null && this.chunkRadius < PlayerChunkTransfer.DIMENSION_LOADING_RADIUS
                && (this.dimensionFix560 || index == Level.chunkHash(this.getChunkX(), this.getChunkZ())
                || this.loadQueue.isEmpty() && !this.usedChunks.containsValue(Boolean.FALSE))) {
            this.getOrCreateChunkTransfer().completeDimensionView();
            if (!this.isChunkSubmissionContextCurrent(sourceLevel, sourceEpoch, index, tracked)) return;
        }

        if (this.dimensionFix560 && this.isChunkSubmissionContextCurrent(sourceLevel, sourceEpoch, index, tracked)) {
            this.finishDimensionChange(guard);
        }
    }

    private void finishDimensionChange(ChunkSubmissionGuard column) {
        Location landing = this.teleportPosition;
        boolean correctLanding = landing != null && PlayerChunkTransfer.clearsOverlappingColumns(this.gameVersion)
                && !this.gameVersion.isNetEase();
        if (correctLanding && column.index != Level.chunkHash(landing.getChunkX(), landing.getChunkZ())) return;

        this.dimensionFix560 = false;
        PlayerActionPacket action = new PlayerActionPacket();
        action.action = PlayerActionPacket.ACTION_DIMENSION_CHANGE_SUCCESS;
        action.entityId = this.getId();
        // 弱网下客户端的换维度确认可能晚于落脚列数秒，期间旧高度会让玩家卡进地面。
        // The dimension acknowledgement can lag the landing by seconds, leaving the player inside the ground.
        if (this.dataPacket(action) && correctLanding && landing == this.teleportPosition
                && this.isChunkSubmissionContextCurrent(column.sourceLevel, column.sourceEpoch, column.index, column.tracked)) {
            this.sendPosition(landing, MovePlayerPacket.MODE_RESET);
        }
    }

    private boolean isChunkSubmissionContextCurrent(Level sourceLevel, long sourceEpoch,
                                                     long index, boolean tracked) {
        return this.connected && this.level == sourceLevel && this.chunkDeliveryEpoch == sourceEpoch
                && (!tracked || this.usedChunks.containsKey(index));
    }

    boolean isChunkOwnerThread() {
        Thread owner = this.transferOwner;
        if (owner != null) return owner == Thread.currentThread();
        Level current = this.level;
        return current != null && this.isNetworkReady() && current.isParallelTickEnabled()
                ? current.isOwnThread() : this.server.isPrimaryThread();
    }

    /** 非所属线程仅投递。Only the chunk owner can apply retries directly. */
    void requestChunkRetry(long index) {
        this.dispatchChunkRetry(new ChunkRetry(this.level, this.chunkDeliveryEpoch, this.chunkOrderEpoch, index));
    }

    private void dispatchChunkRetry(ChunkRetry retry) {
        if (this.isChunkOwnerThread()) {
            this.applyChunkRetry(retry);
            return;
        }
        this.pendingChunkRetries.offer(retry);
    }

    private boolean isChunkOrderCurrent(Level source, long deliveryEpoch, long orderEpoch) {
        return this.connected && this.level == source && this.chunkDeliveryEpoch == deliveryEpoch
                && this.chunkOrderEpoch == orderEpoch;
    }

    private void applyChunkRetry(ChunkRetry retry) {
        if (this.isChunkOrderCurrent(retry.sourceLevel(), retry.deliveryEpoch(), retry.orderEpoch())
                && this.usedChunks.get(retry.index()) == Boolean.FALSE) {
            this.loadQueue.add(retry.index());
        }
    }

    void drainChunkRetries() {
        ChunkRetry retry;
        while ((retry = this.pendingChunkRetries.poll()) != null) {
            this.applyChunkRetry(retry);
        }
    }

    @Deprecated
    public void sendChunk(int x, int z, int subChunkCount, byte[] payload) {
        log.warn("Player#sendChunk(int x, int z, int subChunkCount, byte[] payload) is deprecated");
        this.sendChunk(x, z, subChunkCount, payload, 0);
    }

    public void sendChunk(int x, int z, int subChunkCount, byte[] payload, int dimension) {
        if (!this.connected) {
            return;
        }

        LevelChunkPacket pk = new LevelChunkPacket();
        pk.chunkX = x;
        pk.chunkZ = z;
        pk.dimension = dimension;
        pk.subChunkCount = subChunkCount;
        pk.data = payload;

        this.sendChunk(x, z, pk);
    }

    /**
     * 网易端过早恢复缓存会漏装未主动请求的层。已引用的哈希仍需响应。
     * <p>
     * NetEase can drop unsolicited sections sent by hash. Existing cache misses still need answers.
     */
    public boolean isClientBlobCacheActive() {
        return !this.sendingViewChunks && this.clientCacheSupported
                && this.server.getServerConfig().chunkSettings().clientCache()
                && this.gameVersion.getProtocol() >= ProtocolInfo.v1_18_0;
    }

    /**
     * 旧协议不能正确渲染随子区块发送的方块实体。
     * <p>
     * Older clients cannot render block entities sent with individual sections.
     */
    public boolean isSubChunkPullMode() {
        return this.server.getServerConfig().chunkSettings().subChunkRequests()
                && this.gameVersion.getProtocol() >= ProtocolInfo.v1_19_10;
    }

    /**
     * 已安装的拉取列不能用整列覆盖，切图或重新进入视距时需要沿用发送方式。
     * <p>
     * Keep the previous mode on transfer or re-entry. Clients reject full replacements of pull shells.
     */
    @ApiStatus.Internal
    public boolean needsFullChunkReplacement(long index) {
        return this.chunkTransfer != null && this.chunkTransfer.needsFullColumn(index);
    }

    /**
     * 落脚区不能等待拉取，远处或高延迟时额外的往返会拖延地形加载。
     * <p>
     * Avoid waiting for pulls at the landing, in distant columns or on high-latency links.
     */
    @ApiStatus.Internal
    public boolean prefersFullColumn(long index) {
        if (!PlayerChunkTransfer.clearsOverlappingColumns(this.gameVersion)) return false;
        if (this.chunkRoundTripTicks() > 1 || this.isLandingColumn(index)) return true;
        long dx = this.getChunkX() - Level.getHashX(index);
        long dz = this.getChunkZ() - Level.getHashZ(index);
        return dx * dx + dz * dz > PlayerChunkTransfer.REQUIRED_VIEW_RADIUS_SQUARED;
    }

    @ApiStatus.Internal
    public boolean isLandingColumn(long index) {
        return this.isNearChunk(index, TELEPORT_CHUNK_READY_OFFSET);
    }

    private boolean isNearChunk(long index, int distance) {
        return Math.abs(Level.getHashX(index) - this.getChunkX()) <= distance
                && Math.abs(Level.getHashZ(index) - this.getChunkZ()) <= distance;
    }

    @ApiStatus.Internal
    public boolean needsPullChunkReplacement(long index) {
        return this.chunkTransfer != null && this.chunkTransfer.needsPullColumn(index);
    }

    @ApiStatus.Internal
    public void retrySubChunkFill(PlayerChunkTransfer.ColumnRefresh fill) {
        long index = Level.chunkHash(fill.subChunkPosition.x, fill.subChunkPosition.z);
        if (this.subChunkRequestState.columnReceipt(index) == fill.receipt) {
            this.getOrCreateChunkTransfer().retryFill(index, fill);
        } else {
            this.subChunkRequestState.rejectJoinedPulls(fill);
        }
    }

    @ApiStatus.Internal
    public void onClientSubChunkRequest(int dimension, BlockVector3 center, List<BlockVector3> offsets) {
        if (this.chunkTransfer == null || this.level == null || this.level.getDimension() != dimension
                || !PlayerChunkTransfer.clearsOverlappingColumns(this.gameVersion)) return;
        var data = this.level.getDimensionData();
        int min = DimensionData.networkMinSectionY(data);
        int end = min + (data.getHeight() >> 4);
        for (BlockVector3 offset : offsets) {
            int y = center.y + offset.y;
            if (y < min || y >= end) continue;
            this.chunkTransfer.retryEarlyFill(Level.chunkHash(center.x + offset.x, center.z + offset.z));
        }
    }

    public void setClientCacheSupported(boolean supported) {
        this.clientCacheSupported = supported;
    }

    private PlayerBlobCacheState getOrCreateBlobCacheState() {
        if (this.blobCacheState == null) {
            this.blobCacheState = new PlayerBlobCacheState(this.server.getClientCacheBlobStore(),
                    Math.max(64, this.server.getServerConfig().chunkSettings().blobPendingCap()));
        }
        return this.blobCacheState;
    }

    /**
     * 网易端会等旧图的缓存补发。新进入视距的列发完之前直接携带方块数据。
     * <p>
     * NetEase waits for old cache misses. Send newly visible columns inline until the view is complete.
     */
    public boolean tryOpenBlobTransaction(long[] hashes) {
        if (!this.isClientBlobCacheActive() || this.level == null) {
            return false;
        }
        boolean accepted = this.getOrCreateBlobCacheState().tryOpenTransaction(hashes, this.server.getTick());
        if (!accepted) {
            log.debug("{}({}): client cache pending cap hit, chunk degrades to a full send", this.getName(), this.getId());
        }
        return accepted;
    }

    /**
     * 记账单个 blob（子区块条目用）；pending 超限返回 false。
     * <p>
     * Tracks a single blob (sub-chunk entries); false over the pending cap.
     */
    public boolean tryTrackClientCacheBlob(long hash, byte[] payload) {
        if (!this.isClientBlobCacheActive() || this.level == null) {
            return false;
        }
        return this.getOrCreateBlobCacheState().trackBlob(hash, payload, this.server.getTick());
    }

    /**
     * 连接不再需要等待缓存补发时，释放所有缓存引用。
     * <p>
     * Release cache references when the connection no longer needs pending responses.
     */
    private void clearBlobCacheState() {
        if (this.blobCacheState != null) {
            this.blobCacheState.clear();
            this.blobCacheState = null;
        }
        if (this.subChunkRequestState != null) {
            this.subChunkRequestState.clear();
        }
    }

    /**
     * blob 事务与 trackBlob 独立记账的超时（tick），取值依据见 checkNetwork 清扫处注释。
     * <p>
     * Blob transaction and standalone trackBlob timeout in ticks; see the sweep comment
     * in checkNetwork for the rationale.
     */
    private static final int BLOB_TRANSACTION_TIMEOUT_TICKS = 1200;

    // 1.2 起客户端自行计算光照。Clients have computed light themselves since 1.2.
    private boolean receivesChunkLight() {
        return this.protocol < ProtocolInfo.v1_2_0;
    }

    @ApiStatus.Internal
    public void requestChunkResend(int x, int z) {
        long index = Level.chunkHash(x, z);
        // 补光不会改变客户端已有的列，重发只会让地形闪烁。
        // A relight changes nothing in a column the client already has. Sending it again only makes terrain flicker.
        if (!this.receivesChunkLight() && this.usedChunks.get(index) == Boolean.TRUE) return;
        // 重排后已发出的列也可能仍在队列中。保留位置，只使已有订阅失效。
        // An already delivered column can still be queued after a reorder. Invalidate it without moving it.
        if (this.loadQueue.contains(index)) {
            this.usedChunks.replace(index, Boolean.FALSE);
            return;
        }
        if ((this.chunkTransfer != null && this.chunkTransfer.awaitingClear(index))
                || PopulatorJigsawStructure.isPending(this.level, x, z)) {
            return;
        }
        this.usedChunks.put(index, Boolean.FALSE);
        this.requestChunkIfAllowed(index, this.chunkDeliveryEpoch, this.chunkOrderEpoch);
    }

    /**
     * 取消只跳过当前列。返回 false 表示事件使整个发送队列失效。
     * <p>
     * Cancellation skips one column. False means the event invalidated the entire send pass.
     */
    private boolean requestChunkIfAllowed(long index, long deliveryEpoch, long orderEpoch) {
        Level source = this.level;
        int x = Level.getHashX(index);
        int z = Level.getHashZ(index);
        PlayerChunkRequestEvent event = new PlayerChunkRequestEvent(this, x, z);
        this.server.getPluginManager().callEvent(event);
        if (!this.isChunkOrderCurrent(source, deliveryEpoch, orderEpoch)) {
            return false;
        }
        if (!event.isCancelled() && this.usedChunks.get(index) == Boolean.FALSE) {
            source.requestChunk(x, z, this);
        }
        return true;
    }

    private boolean hasChunkPopulationInputs(int x, int z) {
        BaseFullChunk center = this.level.getChunkIfLoaded(x, z);
        if (center == null) {
            this.level.requestChunkLoadAsync(x, z);
            return false;
        }
        if (center.isPopulated()) return true;

        // 邻区尚未读取或队列已满时推迟填充，避免主线程同步读盘。
        // Defer population on a cache miss or a full read queue to avoid synchronous disk reads.
        boolean ready = true;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if ((dx | dz) == 0 || this.level.getChunkIfLoaded(x + dx, z + dz) != null) continue;
                if (!this.level.requestChunkLoadAsync(x + dx, z + dz)) return false;
                ready = false;
            }
        }
        return ready;
    }

    /**
     * 邻区装饰会越界改写已填充的列。邻区填充完毕前就下发，之后每次改写都要重发整列，表现为区块闪烁。
     * 返回该列是否仍需等待，同时推进尚未填充的邻区。
     * <p>
     * Neighbour decoration writes across the border into populated columns. A column delivered before its neighbours
     * are populated has to be delivered again after each of those writes, which shows up as flickering chunks.
     * Returns whether the column still has to wait and advances the neighbours that are not populated yet.
     */
    private boolean awaitsNeighbourDecoration(BaseFullChunk center, boolean asyncLoad) {
        Level source = this.level;
        long deliveryEpoch = this.chunkDeliveryEpoch;
        long orderEpoch = this.chunkOrderEpoch;
        boolean waiting = false;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if ((dx | dz) == 0) continue;
                int x = center.getX() + dx;
                int z = center.getZ() + dz;
                BaseFullChunk neighbour = source.getChunkIfLoaded(x, z);
                // 连接位已按四邻算完的列，四邻都装饰过，最多只差未加载的角落，已探索的地形不必多读一圈。
                // Once connections were settled, all four sides have decorated and at most an unloaded corner is
                // missing. Explored terrain needs no extra ring of reads.
                if (neighbour == null ? !center.isNeedsLegacyConnectionFix() : neighbour.isPopulated()) continue;
                waiting |= !this.advancePopulation(x, z, asyncLoad);
                // 同步加载的事件可能切图，剩下的坐标仍属于原世界。
                // A synchronous load event can switch worlds. The remaining coordinates belong to the old one.
                if (!this.isChunkOrderCurrent(source, deliveryEpoch, orderEpoch)) return true;
            }
        }
        return waiting;
    }

    private boolean advancePopulation(int x, int z, boolean asyncLoad) {
        return (!asyncLoad || this.hasChunkPopulationInputs(x, z)) && this.level.populateChunk(x, z);
    }

    /**
     * 最近一列等待期间先填充后面的列，发送仍按队列顺序。该列尚未读取时返回 false。
     * <p>
     * Populates the columns behind the nearest one while it waits. Sends still follow queue order.
     * Returns false if the column itself has not been read yet.
     */
    private boolean populateAhead(int x, int z, boolean asyncLoad) {
        BaseFullChunk chunk = this.level.getChunkIfLoaded(x, z);
        if (chunk == null) {
            if (asyncLoad) this.level.requestChunkLoadAsync(x, z);
            return false;
        }
        if (chunk.isPopulated()) {
            this.awaitsNeighbourDecoration(chunk, asyncLoad);
        } else {
            this.advancePopulation(x, z, asyncLoad);
        }
        return true;
    }

    /** 该列不会再被生成改写，或已等满上限。<p>Whether generation is done with the column, or it has waited long enough. */
    private boolean isTerrainFinal(int x, int z, boolean asyncLoad) {
        boolean waiting = PopulatorJigsawStructure.isPending(this.level, x, z);
        BaseFullChunk chunk = this.level.getChunkIfLoaded(x, z);
        if (chunk == null) return !waiting;
        waiting |= this.awaitsNeighbourDecoration(chunk, asyncLoad);
        return !waiting || chunk.countTerrainWait(this.server.getTick()) > TERRAIN_WAIT_TICKS;
    }

    private int chunkRoundTripTicks() {
        long ping = this.networkSession == null ? 0 : this.networkSession.getPing();
        return Math.max(0, Math.min(CHUNK_ORDER_INTERVAL, (int) Math.ceil(ping / 50.0)));
    }

    // 只预读下一批中心列。加载器注册、填充和请求事件仍按原队列顺序执行。
    // Only prefetch the next batch of centers. Loader registration, population and events stay in queue order.
    private void prefetchChunks(LongIterator iter, int budget) {
        while (budget > 0 && iter.hasNext()) {
            long index = iter.nextLong();
            if (this.chunkTransfer != null && this.chunkTransfer.awaitingClear(index)) continue;
            --budget;
            if (this.level.getChunkIfLoaded(Level.getHashX(index), Level.getHashZ(index)) == null
                    && !this.level.requestChunkLoadAsync(index, this)) break;
        }
    }

    protected void sendNextChunk() {
        if (!this.connected) {
            return;
        }
        boolean waitingForSpawn = this.sendingViewChunks && this.hasSpawnChunks && !this.spawned;
        if (waitingForSpawn && this.server.getTick() - this.lastOuterChunkTick < this.chunkRoundTripTicks()) return;
        Level sourceLevel = this.level;
        long sourceEpoch = this.chunkDeliveryEpoch;
        long sourceOrderEpoch = this.chunkOrderEpoch;

        // 首次出生未确认和连切期间，旧世界的整列突发会挡住下一张地图的落点。
        // A burst before spawn confirmation or during rapid switches can block the next landing.
        int sendsLeft = server.chunksPerTick;
        if (this.resumeWorldViewTick != 0 || waitingForSpawn) sendsLeft = Math.min(1, sendsLeft);
        boolean asyncLoad = !loadQueue.isEmpty() && sourceLevel.isAsyncChunkLoadEnabled();
        int readsLeft = sendsLeft;
        // 新订阅的列也按每 tick 发送量限流；已在等待的列不占额度，不会挡住后面已就绪的列。
        // New subscriptions share the per-tick rate. Columns that were already waiting use no budget, so they never
        // hold back ready columns behind them.
        int startsLeft = sendsLeft;
        int scansLeft = CHUNK_SCANS_PER_TICK;
        boolean blocked = false;
        boolean landingFirst = false;
        LongIterator iter = loadQueue.longIterator();
        while (iter.hasNext() && sendsLeft > 0 && startsLeft > 0 && readsLeft > 0 && scansLeft-- > 0) {
            long index = iter.nextLong();
            if (this.chunkTransfer != null && this.chunkTransfer.awaitingClear(index)) continue;
            // 重排后旧请求可能已完成。跨世界落点还需核对当前世界的发送记录。
            // A send can finish after a reorder. Only skip columns actually sent in the current world.
            if (this.usedChunks.get(index) == Boolean.TRUE && this.subChunkRequestState != null
                    && this.subChunkRequestState.hasSentColumn(index)) {
                iter.remove();
                continue;
            }
            int chunkX = Level.getHashX(index);
            int chunkZ = Level.getHashZ(index);

            boolean ready;
            try {
                if (blocked) {
                    if (!sourceLevel.canStartPopulation()) break;
                    // 传送落脚区就绪前只填充它需要的列，远处的任务会与其争抢处理器。
                    // Until a teleport landing is ready, populate only what it needs. Distant tasks compete for the CPU.
                    if (landingFirst && !this.isNearChunk(index, TELEPORT_CHUNK_READY_OFFSET + 1)) continue;
                    if (!this.populateAhead(chunkX, chunkZ, asyncLoad)) --readsLeft;
                    if (!this.isChunkOrderCurrent(sourceLevel, sourceEpoch, sourceOrderEpoch)) return;
                    continue;
                }
                boolean waited = this.usedChunks.put(index, Boolean.FALSE) != null;
                sourceLevel.registerChunkLoader(this, chunkX, chunkZ, false);
                if (asyncLoad && !this.hasChunkPopulationInputs(chunkX, chunkZ)) {
                    --readsLeft;
                    continue;
                }
                // 同步读盘同样受读取额度限制。Synchronous reads share the read budget.
                if (!asyncLoad && sourceLevel.getChunkIfLoaded(chunkX, chunkZ) == null) --readsLeft;

                // 邻区装饰仍可能改写已生成的列。Neighbour decoration can still write a populated column.
                ready = sourceLevel.populateChunk(chunkX, chunkZ)
                        && !sourceLevel.isChunkPopulationBusy(chunkX, chunkZ)
                        && this.isChunkOrderCurrent(sourceLevel, sourceEpoch, sourceOrderEpoch)
                        && this.isTerrainFinal(chunkX, chunkZ, asyncLoad);
                // 同步加载触发的插件事件可能已重建队列。
                // A synchronous chunk load can fire events that replace the queue.
                if (!this.isChunkOrderCurrent(sourceLevel, sourceEpoch, sourceOrderEpoch)) return;
                if (ready) iter.remove();
                else if (!waited) --startsLeft;
            } catch (Exception ex) {
                server.getLogger().logException(ex);
                return;
            }
            if (!ready) {
                if (this.spawned && this.teleportPosition == null) continue;
                // 保中心向外顺序，避免外圈幽灵区块（等价 Allay enqueueFirst+break）。
                // Preserve center-out order to avoid ghost chunks (cf. Allay enqueueFirst+break).
                blocked = true;
                landingFirst = this.spawned && this.isLandingColumn(index);
                continue;
            }
            --sendsLeft;
            if (!this.requestChunkIfAllowed(index, sourceEpoch, sourceOrderEpoch)) {
                return;
            }
        }

        if (asyncLoad && (sendsLeft == 0 || startsLeft == 0)) {
            try {
                this.prefetchChunks(iter, readsLeft);
            } catch (RuntimeException ex) {
                server.getLogger().logException(ex);
            }
        }

        this.checkSpawnChunks();
    }

    private void checkSpawnChunks() {
        if (!this.hasSpawnChunks && this.chunksSent >= server.spawnThreshold && this.isSpawnAreaDataReady()) {
            this.hasSpawnChunks = true;

            if (this.protocol <= ProtocolInfo.v1_5_0) {
                this.doFirstSpawn();
            }

            this.sendPlayStatus(PlayStatusPacket.PLAYER_SPAWN);

            if (protocol <= ProtocolInfo.v1_5_0) {
                this.server.getPluginManager().callEvent(new PlayerLocallyInitializedEvent(this));
                this.publishSpawnInitCompleted();
            }
        }
    }

    @ApiStatus.Internal
    public boolean isPacketProcessingPaused() {
        return this.isChangingLevel() || this.transferPacketsPending;
    }

    @ApiStatus.Internal
    public void reserveLevelPacket(Level owner) {
        synchronized (this.preSpawnPacketLock) {
            if (this.level != owner || this.transferPacketsPending
                    || (this.isChangingLevel() && this.queuedLevelPackets > 0)) {
                throw new RejectedExecutionException("Player packet queue changing owner");
            }
            this.queuedLevelPackets++;
        }
    }

    @ApiStatus.Internal
    public void releaseLevelPacket() {
        synchronized (this.preSpawnPacketLock) {
            this.queuedLevelPackets--;
        }
    }

    @ApiStatus.Internal
    public boolean deferTransferPacket(DataPacket packet) {
        if (!this.isPacketProcessingPaused()) return false;
        synchronized (this.preSpawnPacketLock) {
            if (!this.isPacketProcessingPaused()) return false;
            this.preSpawnDeferredPackets.add(packet);
            this.transferPacketsPending = true;
            return true;
        }
    }

    @ApiStatus.Internal
    public void drainTransferPackets() {
        if (this.transferPacketsPending && !this.isChangingLevel()) this.drainDeferredPackets(this.level);
    }

    public boolean deferPreSpawnPacket(DataPacket packet) {
        synchronized (this.preSpawnPacketLock) {
            if (this.isNetworkReady()) return false;
            this.preSpawnDeferredPackets.add(packet);
        }
        if (this.preSpawnDrainScheduled.compareAndSet(false, true)) {
            this.server.getScheduler().scheduleTask(InternalPlugin.INSTANCE, () -> {
                this.preSpawnDrainScheduled.set(false);
                if (!this.isNetworkReady() && !this.isChangingLevel()) this.drainDeferredPackets(null);
            });
        }
        return true;
    }

    private void drainDeferredPackets(Level owner) {
        while (true) {
            DataPacket packet;
            synchronized (this.preSpawnPacketLock) {
                // 已排队的命令也能再次传送玩家，余下的包须跟随新世界。
                // A deferred command can transfer the player again. Leave the tail for the new owner.
                if (owner != null && (this.level != owner || this.isChangingLevel() || this.queuedLevelPackets > 0)) return;
                packet = this.preSpawnDeferredPackets.pollFirst();
                if (packet == null) {
                    this.transferPacketsPending = this.transferPacketsPending && this.queuedLevelPackets > 0;
                    return;
                }
            }
            if (!this.isConnected()) {
                synchronized (this.preSpawnPacketLock) {
                    this.preSpawnDeferredPackets.clear();
                    this.transferPacketsPending = false;
                }
                return;
            }
            try {
                this.handleDataPacket(packet);
            } catch (Throwable t) {
                this.server.getLogger().error("Error while handling deferred packet for " + this.getName(), t);
            }
        }
    }

    protected void doFirstSpawn() {
        if (this.spawned) {
            return;
        }

        this.locallyInitialized = true;

        if (this.protocol < ProtocolInfo.v1_2_0) {
            this.adventureSettings.update();
            this.sendPotionEffects(this);
            this.sendData(this, this.dataProperties.clone());
            this.getLevel().sendTime(this);
        }

        if (this.protocol >= ProtocolInfo.v1_21_60) {
            // 弱网下有序配方包会挡住入服传送。先给新地图留出发送窗口。
            // The ordered recipe batch can block a join teleport on slow links. Give terrain a head start.
            if (this.sendingViewChunks && this.chunkRoundTripTicks() > 1) {
                this.joinRecipeDeadline = this.server.getTick() + JOIN_RECIPE_TIMEOUT_TICKS;
            } else {
                this.server.sendRecipeList(this);
            }
        }

        this.noDamageTicks = 60;
        this.setAirTicks(400);

        if (this.hasPermission(Server.BROADCAST_CHANNEL_USERS)) {
            this.server.getPluginManager().subscribeToPermission(Server.BROADCAST_CHANNEL_USERS, this);
        }

        if (this.hasPermission(Server.BROADCAST_CHANNEL_ADMINISTRATIVE)) {
            this.server.getPluginManager().subscribeToPermission(Server.BROADCAST_CHANNEL_ADMINISTRATIVE, this);
        }

        boolean dead = this.getHealth() < 1;
        this.checkSpawnBlockPosition();
        PlayerRespawnEvent respawnEvent = new PlayerRespawnEvent(this, this.level.getSafeSpawn(dead ? this.getSpawn() : this), true);
        this.server.getPluginManager().callEvent(respawnEvent);
        Position respawnPosition = compatibleSpawn(respawnEvent.getRespawnPosition());
        if (respawnPosition == null) {
            return;
        }

        if (dead) {
            if (this.server.isHardcore()) {
                this.setBanned(true);
                return;
            }

            this.teleport(respawnPosition, null);

            if (this.protocol < ProtocolInfo.v1_13_0) {
                RespawnPacket respawnPacket = new RespawnPacket();
                respawnPacket.x = (float) respawnPosition.x;
                respawnPacket.y = (float) respawnPosition.y;
                respawnPacket.z = (float) respawnPosition.z;
                this.dataPacket(respawnPacket);
            }

            this.setHealth(this.getMaxHealth());
            this.getFoodData().resetOnRespawn();
            this.sendData(this);
        } else {
            this.setPosition(respawnPosition);
            this.sendPosition(respawnPosition, yaw, pitch, MovePlayerPacket.MODE_RESET);
            this.forceMovement = this.teleportPosition = Location.fromObject(respawnPosition, respawnPosition.level, yaw, pitch, headYaw);
            this.nextChunkOrderRun = 0;

            if (this.protocol < ProtocolInfo.v1_5_0) {
                RespawnPacket respawnPacket = new RespawnPacket();
                respawnPacket.x = (float) respawnPosition.x;
                respawnPacket.y = (float) respawnPosition.y;
                respawnPacket.z = (float) respawnPosition.z;
                this.dataPacket(respawnPacket);
            }

            this.getLevel().sendTime(this);
            this.getLevel().sendWeather(this);
        }

        this.finishFirstSpawn();
    }

    private boolean markSpawnedAfterDrainingPackets() {
        // 锁外排空、仅"空检查+置位"持锁并循环到空，保证与入队的全序且包处理不持锁
        while (true) {
            this.drainDeferredPackets(null);
            // A deferred packet can kick the player and tear down the inventory.
            if (this.closed) {
                return false;
            }
            synchronized (this.preSpawnPacketLock) {
                if (this.preSpawnDeferredPackets.isEmpty()) {
                    this.spawned = true;
                    return true;
                }
            }
        }
    }

    private void finishFirstSpawn() {
        if (!this.markSpawnedAfterDrainingPackets()) {
            return;
        }

        this.sendMovementSpeed();

        if (this.protocol < ProtocolInfo.v1_2_0) {
            this.sendAllInventories();
            this.inventory.sendHeldItemIfNotAir(this);
        }

        PlayerJoinEvent playerJoinEvent = new PlayerJoinEvent(this,
                new TranslationContainer(TextFormat.YELLOW + "%multiplayer.player.joined", new String[]{this.displayName})
        );

        this.server.getPluginManager().callEvent(playerJoinEvent);

        if (!playerJoinEvent.getJoinMessage().toString().isBlank()) {
            this.server.broadcastMessage(playerJoinEvent.getJoinMessage());
        }

        for (long index : this.usedChunks.keySet()) {
            int chunkX = Level.getHashX(index);
            int chunkZ = Level.getHashZ(index);
            for (Entity entity : this.level.getChunkEntities(chunkX, chunkZ).values()) {
                if (this != entity && !entity.closed && entity.isAlive()) {
                    entity.spawnTo(this);
                }
            }
        }

        // Prevent PlayerTeleportEvent during player spawn
        //this.teleport(pos, null);

        if (!this.isSpectator() || this.server.useClientSpectator) {
            this.spawnToAll();
        }

        this.sendFogStack();
        this.sendCameraPresets();

        if (this.canUseNetEaseModApi()) {
            this.sendNetEaseLevelGravityReset();
        }

        if (server.updateChecks && this.isOp()) {
            CompletableFuture.runAsync(() -> {
                try {
                    URLConnection request = URI.create(Nukkit.BRANCH).toURL().openConnection();
                    request.connect();
                    InputStreamReader content = new InputStreamReader((InputStream) request.getContent());
                    String latest = "git-" + JsonParser.parseReader(content).getAsJsonObject().get("sha").getAsString().substring(0, 7);
                    content.close();

                    if (Nukkit.getBranch().equals("master") && !server.getNukkitVersion().equals(latest)
                            && !server.getNukkitVersion().equals("git-null")) {
                        this.sendMessage("§c[Nukkit-MOT][Update] §eThere is a new build of §cNukkit§3-§dMOT §eavailable! Current: " + server.getNukkitVersion() + " Latest: " + latest);
                    }
                } catch (Exception ignore) {
                }
            });
        }
    }

    private void publishNetworkReady() {
        while (true) {
            this.drainDeferredPackets(null);
            synchronized (this.preSpawnPacketLock) {
                if (this.preSpawnDeferredPackets.isEmpty()) {
                    this.networkReady = !this.closed;
                    return;
                }
            }
        }
    }

    @ApiStatus.Internal
    public boolean isNetworkReady() {
        return this.networkReady || this.isSpawnInitCompleted();
    }

    /** 出生事件结束后才允许实体更新。Enable entity ticks after spawn events finish. */
    public void publishSpawnInitCompleted() {
        if (!this.networkReady) this.publishNetworkReady();
        this.spawnInitCompleted = !this.closed;
    }

    public boolean isSpawnInitCompleted() {
        return this.spawnInitCompleted;
    }

    // 弱网下，插件可能先扩大视距再切图。等一个往返，避免把旧图的外围列排在新落点之前。
    // Plugins can expand the radius before teleporting. Give a slow link one round trip before filling the old world.
    @OnlyNetEase
    private boolean deferViewExpansion() {
        ChunkOrderState old = this.lastChunkOrderState;
        return old != null && this.spawned && old.spawned && old.chunkRadius < this.chunkRadius
                && old.level == this.level && old.deliveryEpoch == this.chunkDeliveryEpoch
                && old.centerX == this.getChunkX() && old.centerZ == this.getChunkZ()
                && this.teleportPosition == null && !this.sendingViewChunks
                && PlayerChunkTransfer.needsNetEaseViewSync(this.gameVersion)
                && this.chunkRoundTripTicks() > 1;
    }

    protected boolean orderChunks() {
        if (!this.connected) return false;

        Level sourceLevel = this.level;
        long sourceEpoch = this.chunkDeliveryEpoch;
        int centerX = this.getChunkX();
        int centerZ = this.getChunkZ();
        int radius = spawned ? this.chunkRadius : Math.max(this.chunkRadius, server.c_s_spawnThreshold);
        int nextOrder = CHUNK_ORDER_INTERVAL;
        if (this.resumeWorldViewTick != 0) {
            int remaining = this.resumeWorldViewTick - this.server.getTick();
            if (remaining > 0) {
                // 圆形队列须包含落脚区的四角。对客户端发布的视距不变。
                // Include all four landing corners in the circular queue without shrinking the published view.
                radius = Math.min(radius, TELEPORT_CHUNK_READY_OFFSET + 1);
                nextOrder = remaining - 1;
            } else {
                this.resumeWorldViewTick = 0;
                // 插件可设极小视距，恢复整圈时半径可能不变。Small plugin views may have the same radius.
                this.chunkOrderDirty = true;
            }
        } else if (this.deferViewExpansion()) {
            radius = this.lastChunkOrderState.orderRadius;
            nextOrder = this.chunkRoundTripTicks();
        }
        ChunkOrderState orderState = new ChunkOrderState(sourceLevel, sourceEpoch, centerX, centerZ,
                this.chunkRadius, radius, this.spawned);
        // Scan pending sends only when all constant-time checks would allow skipping.
        if (shouldSkipChunkOrdering(this.loadQueue.isEmpty(), this.chunkOrderDirty,
                this.pendingChunkRetries.isEmpty(), true, this.chunkPublisherUpdatePending,
                orderState, this.lastChunkOrderState) && !this.usedChunks.containsValue(Boolean.FALSE)) {
            this.nextChunkOrderRun = nextOrder;
            return true;
        }

        this.chunkOrderDirty = false;
        this.lastChunkOrderState = orderState;
        long sourceOrderEpoch = ++this.chunkOrderEpoch;
        this.nextChunkOrderRun = nextOrder;
        this.lastOrderChunkX = centerX;
        this.lastOrderChunkZ = centerZ;
        this.lastOrderYaw = this.yaw;

        Long2ObjectOpenHashMap<Boolean> lastChunk = this.queueViewChunks(centerX, centerZ, radius);
        // 即使只走过一条区块边界，缓存补发也可能堵住下一张图的落脚列。
        // Cache misses from even a single view shift can stall the next world's landing column.
        if (!this.loadQueue.isEmpty() && PlayerChunkTransfer.needsNetEaseViewSync(this.gameVersion)) {
            this.sendingViewChunks = true;
        }
        if (this.resumeWorldViewTick != 0) {
            this.loadQueue.removeIf((long index) -> !this.isLandingColumn(index));
        }
        LongIterator keys = lastChunk.keySet().iterator();
        while (keys.hasNext()) {
            long index = keys.nextLong();
            this.unloadChunk(Level.getHashX(index), Level.getHashZ(index));
            if (!this.connected || this.level != sourceLevel || this.chunkDeliveryEpoch != sourceEpoch
                    || this.chunkOrderEpoch != sourceOrderEpoch) return true;
        }
        if (this.chunkTransfer != null) {
            this.chunkTransfer.clearOutsideView();
            if (!this.connected || this.level != sourceLevel || this.chunkDeliveryEpoch != sourceEpoch
                    || this.chunkOrderEpoch != sourceOrderEpoch) return true;
        }

        if (this.protocol >= ProtocolInfo.v1_8_0) {
            if (this.chunkPublisherUpdatePending || !loadQueue.isEmpty() || !lastChunk.isEmpty()) {
                NetworkChunkPublisherUpdatePacket packet = new NetworkChunkPublisherUpdatePacket();
                packet.position = this.asBlockVector3();
                packet.radius = this.chunkPublisherRadius();
                this.sendChunkViewPacket(packet);
            }
        }

        return true;
    }

    private Long2ObjectOpenHashMap<Boolean> queueViewChunks(int centerX, int centerZ, int radius) {
        loadQueue.clear();
        Long2ObjectOpenHashMap<Boolean> lastChunk = new Long2ObjectOpenHashMap<>(this.usedChunks);

        // Before the first spawn the client already waits for every chunk inside the publisher
        // radius (chunkRadius, never below 3). Capping the pre-spawn radius to sqrt(spawn-threshold)
        // left the outer ring unsent, so the client hung in the air until its own timeout and only
        // then sent SetLocalPlayerAsInitialized. PocketMine-MP and PowerNukkitX send the full view
        // distance before spawn and use the threshold only to decide when PLAYER_SPAWN goes out.
        int radiusSqr = radius * radius;

        // FOV 朝向优先(借鉴 PNX):视野内先入队,组内近→远;LongLinkedOpenHashSet 保插入序
        // FOV direction priority (PNX): in-FOV first, near-to-far within group; LongLinkedOpenHashSet keeps order
        double dirX = -Math.sin(Math.toRadians(this.yaw));
        double dirZ = Math.cos(Math.toRadians(this.yaw));
        double cosFov = Math.cos(Math.toRadians(FOV_DEGREES));
        LongArrayList inFov = this.inFovScratch;
        LongArrayList outFov = this.outFovScratch;
        // A nested order pass must never overwrite the lists in use.
        this.inFovScratch = null;
        this.outFovScratch = null;
        if (inFov == null) inFov = new LongArrayList();
        if (outFov == null) outFov = new LongArrayList();

        long index;
        for (int x = 0; x <= radius; x++) {
            int xx = x * x;
            for (int z = 0; z <= x; z++) {
                int distanceSqr = xx + z * z;
                if (distanceSqr > radiusSqr) continue;

                /* Top right quadrant */
                index = Level.chunkHash(centerX + x, centerZ + z);
                this.classifyChunkForFov(index, x, z, dirX, dirZ, cosFov, inFov, outFov, lastChunk);
                /* Top left quadrant */
                index = Level.chunkHash(centerX - x - 1, centerZ + z);
                this.classifyChunkForFov(index, -x - 1, z, dirX, dirZ, cosFov, inFov, outFov, lastChunk);
                /* Bottom right quadrant */
                index = Level.chunkHash(centerX + x, centerZ - z - 1);
                this.classifyChunkForFov(index, x, -z - 1, dirX, dirZ, cosFov, inFov, outFov, lastChunk);
                /* Bottom left quadrant */
                index = Level.chunkHash(centerX - x - 1, centerZ - z - 1);
                this.classifyChunkForFov(index, -x - 1, -z - 1, dirX, dirZ, cosFov, inFov, outFov, lastChunk);
                if (x != z) {
                    /* Top right quadrant mirror */
                    index = Level.chunkHash(centerX + z, centerZ + x);
                    this.classifyChunkForFov(index, z, x, dirX, dirZ, cosFov, inFov, outFov, lastChunk);
                    /* Top left quadrant mirror */
                    index = Level.chunkHash(centerX - z - 1, centerZ + x);
                    this.classifyChunkForFov(index, -z - 1, x, dirX, dirZ, cosFov, inFov, outFov, lastChunk);
                    /* Bottom right quadrant mirror */
                    index = Level.chunkHash(centerX + z, centerZ - x - 1);
                    this.classifyChunkForFov(index, z, -x - 1, dirX, dirZ, cosFov, inFov, outFov, lastChunk);
                    /* Bottom left quadrant mirror */
                    index = Level.chunkHash(centerX - z - 1, centerZ - x - 1);
                    this.classifyChunkForFov(index, -z - 1, -x - 1, dirX, dirZ, cosFov, inFov, outFov, lastChunk);
                }
            }
        }

        for (int i = 0; i < inFov.size(); i++) this.loadQueue.add(inFov.getLong(i));
        for (int i = 0; i < outFov.size(); i++) this.loadQueue.add(outFov.getLong(i));
        inFov.clear();
        outFov.clear();
        if (inFov.elements().length <= 1024) this.inFovScratch = inFov;
        if (outFov.elements().length <= 1024) this.outFovScratch = outFov;
        return lastChunk;
    }

    private int chunkPublisherRadius() {
        // 加载期间移动发布中心会让客户端淘汰它仍在等待的外围列。
        // Moving the publisher while loading can evict outer columns the client still needs.
        int radius = this.dimensionLoadingScreenId == null ? this.chunkRadius : Math.max(PlayerChunkTransfer.DIMENSION_LOADING_RADIUS, this.chunkRadius);
        return radius << 4;
    }

    @OnlyNetEase
    @ApiStatus.Internal
    public void finishDimensionLoading(int screenId) {
        if (this.dimensionLoadingScreenId == null || this.dimensionLoadingScreenId != screenId) return;
        this.dimensionLoadingScreenId = null;
        this.chunkTransfer.finishDimensionView();
        if (this.chunkRadius < PlayerChunkTransfer.DIMENSION_LOADING_RADIUS) {
            this.chunkPublisherUpdatePending = true;
            this.nextChunkOrderRun = 0;
        }
    }

    // 清理旧列不能计入新区块或传送就绪条件 / Clearing old terrain must not advance teleport readiness.
    @ApiStatus.Internal
    public final boolean sendChunkViewPacket(DataPacket packet) {
        PublisherSubmissionGuard previousGuard = this.publisherSubmissionGuard;
        PublisherSubmissionGuard guard = new PublisherSubmissionGuard(packet, this.level, this.chunkDeliveryEpoch,
                this.chunkOrderEpoch, this.chunkRadius, this.x, this.y, this.z);
        this.publisherSubmissionGuard = guard;
        boolean publisher = packet instanceof NetworkChunkPublisherUpdatePacket;
        if (publisher) this.chunkPublisherUpdatePending = true;
        boolean submitted = false;
        try {
            submitted = this.dataPacket(packet);
            return submitted && this.isPublisherSubmissionContextCurrent(guard);
        } finally {
            this.publisherSubmissionGuard = previousGuard;
            if (this.isPublisherSubmissionContextCurrent(guard)) {
                if (publisher) this.chunkPublisherUpdatePending = !submitted;
                else if (!submitted) this.chunkOrderDirty = true;
            }
            if (!submitted || this.chunkPublisherUpdatePending) this.nextChunkOrderRun = 0;
        }
    }

    private boolean isPublisherSubmissionContextCurrent(PublisherSubmissionGuard guard) {
        return this.connected && this.level == guard.sourceLevel && this.chunkDeliveryEpoch == guard.sourceEpoch
                && this.chunkOrderEpoch == guard.orderEpoch && this.chunkRadius == guard.radius
                && Double.compare(this.x, guard.x) == 0 && Double.compare(this.y, guard.y) == 0
                && Double.compare(this.z, guard.z) == 0;
    }

    private void classifyChunkForFov(long index, int dx, int dz, double dirX, double dirZ, double cosFov,
                                     LongArrayList inFov, LongArrayList outFov, Long2ObjectOpenHashMap<Boolean> lastChunk) {
        if (this.usedChunks.get(index) != Boolean.TRUE) {
            if (isChunkInFov(dx, dz, dirX, dirZ, cosFov)) {
                inFov.add(index);
            } else {
                outFov.add(index);
            }
        }
        lastChunk.remove(index);
    }

    /**
     * 视野锥判定(借鉴 PNX);近距离(&lt;4)强制视野内防抖动。
     * <p>
     * FOV cone test (PNX); &lt;4 chunks forced in-FOV to avoid jitter.
     */
    private static boolean isChunkInFov(int dx, int dz, double dirX, double dirZ, double cosFov) {
        long distSq = (long) dx * dx + (long) dz * dz;
        if (distSq < 16) {
            return true;
        }
        double len = Math.sqrt(distSq);
        double dot = dirX * (dx / len) + dirZ * (dz / len);
        return dot >= cosFov;
    }

    @Deprecated
    public boolean batchDataPacket(DataPacket packet) {
        return this.dataPacket(packet);
    }

    /**
     * other is identifer
     *
     * @param packet packet to send
     * @return packet successfully sent
     */
    public boolean dataPacket(DataPacket packet) {
        if (!this.connected) {
            return false;
        }

        ChunkSubmissionGuard chunkGuard = this.chunkSubmissionGuard;
        if (chunkGuard != null && chunkGuard.packet != packet) chunkGuard = null;
        // 发送事件可切图或退订。只检查原有订阅，保留插件主动发送视距外方块的能力。
        // Listeners can switch worlds or unload columns. Explicit sends can start outside the view.
        boolean terrain = packet instanceof SubChunkPacket || packet instanceof UpdateBlockPacket
                || packet instanceof UpdateSubChunkBlocksPacket || packet instanceof BlockEntityDataPacket;
        Level sourceLevel = this.level;
        long sourceEpoch = terrain ? this.chunkDeliveryEpoch : 0L;
        long blockIndex = 0L;
        boolean trackedBlock = false;
        PublisherSubmissionGuard publisherGuard = this.publisherSubmissionGuard;
        if (publisherGuard != null && publisherGuard.packet != packet) publisherGuard = null;
        Location landing = packet instanceof MovePlayerPacket move && this.isWorldLandingPosition(move)
                ? this.teleportPosition : null;
        packet = packet.clone();
        packet.protocol = this.protocol;
        packet.gameVersion = this.gameVersion;
        var changes = this.columnChanges(packet, chunkGuard != null);

        if (server.callDataPkSendEv) {
            if (packet instanceof UpdateBlockPacket block) {
                blockIndex = Level.chunkHash(block.x >> 4, block.z >> 4);
                trackedBlock = this.usedChunks.containsKey(blockIndex);
            } else if (packet instanceof UpdateSubChunkBlocksPacket blocks && blocks.position != null) {
                blockIndex = Level.chunkHash(blocks.position.x >> 4, blocks.position.z >> 4);
                trackedBlock = this.usedChunks.containsKey(blockIndex);
            } else if (packet instanceof BlockEntityDataPacket tile) {
                blockIndex = Level.chunkHash(tile.x >> 4, tile.z >> 4);
                trackedBlock = this.usedChunks.containsKey(blockIndex);
            }
            DataPacketSendEvent ev = new DataPacketSendEvent(this, packet);
            this.server.getPluginManager().callEvent(ev);
            if (ev.isCancelled()) {
                return false;
            }
        }

        if (terrain && !this.isChunkSubmissionContextCurrent(sourceLevel, sourceEpoch, blockIndex, trackedBlock)) {
            return false;
        }
        if (chunkGuard != null && !this.isChunkSubmissionContextCurrent(chunkGuard.sourceLevel,
                chunkGuard.sourceEpoch, chunkGuard.index, chunkGuard.tracked)) {
            return false;
        }
        if (publisherGuard != null && !this.isPublisherSubmissionContextCurrent(publisherGuard)) {
            return false;
        }

        if (Nukkit.DEBUG > 2 /*&& !server.isIgnoredPacket(packet.getClass())*/) {
            log.trace("Outbound {}: {}", this.getName(), packet);
        }

        if (landing != null) {
            if (!this.connected || this.teleportPosition != landing || this.level != landing.level) return false;
            if (this.pendingWorldPosition == null) this.pendingWorldPositionTick = this.server.getTick();
            this.pendingWorldPosition = (MovePlayerPacket) packet;
        } else {
            this.networkSession.sendPacket(packet);
            if (terrain || packet instanceof LevelChunkPacket) recordBlockPacket(packet, changes);
        }
        return true;
    }

    private BaseFullChunk.BlockChanges columnChanges(DataPacket packet, boolean fromRequest) {
        if (!(packet instanceof LevelChunkPacket column) || column.requestSubChunks
                || this.blockView == null || this.level == null) return null;
        return this.level.captureColumnChanges(Level.chunkHash(column.chunkX, column.chunkZ), fromRequest);
    }

    private void recordBlockPacket(DataPacket packet, BaseFullChunk.BlockChanges changes) {
        if (this.blockView == null) return;
        if (changes != null && packet instanceof LevelChunkPacket column) {
            this.blockView.onColumnSent(column, changes);
        } else {
            this.blockView.onPacketSent(packet);
        }
    }

    private boolean isWorldLandingPosition(MovePlayerPacket move) {
        if (this.dimensionFix560 || this.teleportPosition == null || move.eid != this.getId()) return false;
        if (move.mode != MovePlayerPacket.MODE_TELEPORT && move.mode != MovePlayerPacket.MODE_RESET) return false;
        if (move.x != (float) this.teleportPosition.x || move.z != (float) this.teleportPosition.z
                || move.y != (float) (this.teleportPosition.y + this.getBaseOffset())) return false;
        if (this.awaitingWorldLanding || this.pendingWorldPosition != null) return true;
        return PlayerChunkTransfer.clearsOverlappingColumns(this.gameVersion)
                && this.needsFullChunkReplacement(Level.chunkHash(this.getChunkX(), this.getChunkZ()));
    }

    public int dataPacket(DataPacket packet, boolean needACK) {
        return this.dataPacket(packet) ? 0 : -1;
    }

    /**
     * 0 is true
     * -1 is false
     * other is identifer
     *
     * @param packet packet to send
     * @return packet successfully sent
     */
    @Deprecated
    public boolean directDataPacket(DataPacket packet) {
        return this.dataPacket(packet);
    }

    @Deprecated
    public int directDataPacket(DataPacket packet, boolean needACK) {
        return this.directDataPacket(packet) ? 0 : -1;
    }

    public void forceDataPacket(DataPacket packet, Runnable callback) {
        this.forceDataPacket(packet, callback, ImmediatePacketMode.QUEUED_FLUSH);
    }

    public void forceDataPacket(DataPacket packet, Runnable callback, ImmediatePacketMode mode) {
        packet.protocol = this.protocol;
        packet.gameVersion = this.gameVersion;
        var changes = this.columnChanges(packet, false);

        if (server.callDataPkSendEv) {
            new DataPacketSendEvent(this, packet).call();
            // forceDataPacket不允许取消事件
        }

        this.networkSession.sendImmediatePacket(packet, (callback == null ? () -> {
        } : callback), mode);
        recordBlockPacket(packet, changes);
    }

    @OnlyNetEase
    public boolean sendPyRpcData(byte[] data) {
        return this.sendPyRpcData(data, PyRpcPacket.DEFAULT_MSG_ID);
    }

    @OnlyNetEase
    public boolean sendPyRpcData(byte[] data, long msgId) {
        if (!this.canUseNetEaseModApi()) {
            return false;
        }
        PyRpcPacket packet = new PyRpcPacket();
        packet.setData(data);
        packet.setMsgId(msgId);
        return this.dataPacket(packet);
    }

    @OnlyNetEase
    public boolean sendPyRpc(PyRpcSubPacket subPacket) {
        return this.sendPyRpc(subPacket, PyRpcPacket.DEFAULT_MSG_ID);
    }

    @OnlyNetEase
    public boolean sendPyRpc(PyRpcSubPacket subPacket, long msgId) {
        if (!this.canUseNetEaseModApi()) {
            return false;
        }
        return this.dataPacket(PyRpcPacket.createSubPacket(subPacket, msgId));
    }

    @OnlyNetEase
    public boolean modNotifyToClient(String modName, String systemName, String eventName, Map<String, ?> eventData) {
        if (!this.canUseNetEaseModApi()) {
            return false;
        }
        return this.dataPacket(PyRpcPacket.createModEventPacket(modName, systemName, eventName, eventData));
    }

    @OnlyNetEase
    public boolean modNotifyToClientEncrypted(String modName, String systemName, String eventName,
                                              String data, Function<String, String> encMethod) {
        if (!this.canUseNetEaseModApi()) {
            return false;
        }
        return this.dataPacket(PyRpcPacket.createEncryptedModEventPacket(
            modName, systemName, eventName, data, encMethod
        ));
    }

    private boolean canUseNetEaseModApi() {
        return this.gameVersion != null && this.gameVersion.isNetEase();
    }

    /**
     * Get network latency
     *
     * @return network latency in milliseconds
     */
    public int getPing() {
        return this.interfaz.getNetworkLatency(this);
    }

    public boolean sleepOn(Vector3 pos) {
        if (!this.isOnline()) {
            return false;
        }

        Entity[] e = this.level.getNearbyEntities(this.boundingBox.grow(2, 1, 2), this);
        for (Entity p : e) {
            if (p instanceof Player) {
                if (((Player) p).sleeping != null && pos.distance(((Player) p).sleeping) <= 0.1) {
                    return false;
                }
            }
        }

        PlayerBedEnterEvent ev;
        this.server.getPluginManager().callEvent(ev = new PlayerBedEnterEvent(this, this.level.getBlock(pos)));
        if (ev.isCancelled()) {
            return false;
        }

        Vector3 previousSleeping = this.sleeping;
        this.sleeping = pos.clone();
        this.recalculateBoundingBox(false);
        if (!this.teleport(new Location(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5, this.yaw, this.pitch, this.headYaw, this.level), null)) {
            this.sleeping = previousSleeping;
            this.recalculateBoundingBox(false);
            return false;
        }

        this.setDataProperty(new IntPositionEntityData(DATA_PLAYER_BED_POSITION, (int) pos.x, (int) pos.y, (int) pos.z));
        this.setDataFlag(DATA_PLAYER_FLAGS, DATA_PLAYER_FLAG_SLEEP, true);

        if (this.getServer().bedSpawnpoints) {
            //if (!this.getSpawn().equals(pos)) {
            //    this.setSpawn(pos);
            this.setSpawnBlock(pos);
            this.sendTranslation("§7%tile.bed.respawnSet");
            //}
        }

        this.level.sleepTicks = 60;
        this.timeSinceRest = 0;

        return true;
    }

    public void setSpawn(Vector3 pos) {
        Level level;
        if (!(pos instanceof Position)) {
            level = this.level;
        } else {
            level = ((Position) pos).getLevel();
        }
        this.spawnPosition = new Position(pos.x, pos.y, pos.z, level);
        this.sendSpawnPos(this.spawnPosition);
    }

    /**
     * 设置保存玩家重生位置的方块的位置。当未知时可能为空。
     * <p>
     * Sets the position of the block that holds the player respawn position. May be null when unknown.
     * <p>
     * 设置保存着玩家重生位置的方块的位置。可以设置为空。
     *
     * @param spawnBlock 床位或重生锚的位置<br>The position of a bed or respawn anchor
     */
    public void setSpawnBlock(@Nullable Vector3 spawnBlock) {
        if (spawnBlock == null) {
            this.spawnBlockPosition = null;
        } else {
            Level level;
            if (spawnBlock instanceof Position position && position.isValid()) {
                level = position.level;
            } else {
                level = this.level;
            }
            this.spawnBlockPosition = new Position(spawnBlock.x, spawnBlock.y, spawnBlock.z, level);
            this.sendSpawnPos(this.spawnBlockPosition);
        }
    }

    private void sendSpawnPos(Position pos) {
        SetSpawnPositionPacket pk = new SetSpawnPositionPacket();
        pk.spawnType = SetSpawnPositionPacket.TYPE_PLAYER_SPAWN;
        pk.x = pos.getFloorX();
        pk.y = pos.getFloorY();
        pk.z = pos.getFloorZ();
        pk.dimension = pos.level.getDimension();
        this.dataPacket(pk);
    }

    public void stopSleep() {
        if (this.sleeping != null) {
            Level sleepingLevel = this.level;
            try {
                this.server.getPluginManager().callEvent(new PlayerBedLeaveEvent(
                        this, sleepingLevel.getBlock(this.sleeping, false)));
            } finally {
                this.sleeping = null;
                this.removeDataProperty(DATA_PLAYER_BED_POSITION);
                this.setDataFlag(DATA_PLAYER_FLAGS, DATA_PLAYER_FLAG_SLEEP, false);
                this.recalculateBoundingBox(false);
                sleepingLevel.sleepTicks = 0;

                try {
                    this.relocateBlockedBedWake();
                } catch (RuntimeException failure) {
                    log.warn("module=core event=bed_wake_refused player={} world={} x={} y={} z={} reason={}",
                            this.getName(), this.level == null ? "unknown" : this.level.getFolderName(),
                            this.x, this.y, this.z, failure.getClass().getSimpleName());
                } finally {
                    // A relocation listener may have started a new sleep: do not animate it awake.
                    if (this.sleeping == null) {
                        AnimatePacket pk = new AnimatePacket();
                        pk.eid = this.id;
                        pk.action = AnimatePacket.Action.WAKE_UP;
                        this.dataPacket(pk);
                    }
                }
            }
        }
    }

    /** Best effort: failure or plugin cancellation never suppresses wake or grants immunity. */
    private void relocateBlockedBedWake() {
        if (!this.isOnline() || !this.isAlive() || this.sleeping != null) return;
        NetworkPlayerSession wakeSession = this.getNetworkSession();
        Location current = this.getLocation();
        if (this.hasLoadedStandingBedSpace(current)) {
            return;
        }
        Level currentLevel = current.getLevel();
        if (currentLevel == null || !Double.isFinite(current.x)
                || !Double.isFinite(current.y) || !Double.isFinite(current.z)) {
            return;
        }
        int centerX = current.getFloorX();
        int centerY = current.getFloorY();
        int centerZ = current.getFloorZ();
        // Never use the old bed vector: a sleeper may have changed level or position.
        for (int ring = 0; ring <= 2; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                    double x = centerX + dx + 0.5;
                    double z = centerZ + dz + 0.5;
                    if (!this.hasLoadedBedWakeHalo(currentLevel, x, z)) continue;
                    for (int supportY = centerY - 1; supportY <= centerY; supportY++) {
                        Block support = currentLevel.getBlock(centerX + dx, supportY, centerZ + dz, false);
                        if (isBedWakeHazard(support) || support.canPassThrough()) continue;
                        AxisAlignedBB supportBox = support.getCollisionBoundingBox();
                        if (supportBox == null) continue;
                        double y = supportBox.getMaxY();
                        // At most the local floor/bed surface, never an upward roof scan.
                        if (y < current.y - 1 || y > current.y + 0.5625) continue;
                        Location candidate = new Location(x, y, z, this.yaw, this.pitch, this.headYaw, currentLevel);
                        if (!this.hasLoadedStandingBedSpace(candidate)) continue;
                        PlayerTeleportEvent event = new PlayerTeleportEvent(
                                this, current, candidate, TeleportCause.PLUGIN);
                        this.server.getPluginManager().callEvent(event);
                        // Respect a listener's own teleport, quit, death or newly entered bed.
                        if (this.level != currentLevel || this.x != current.x
                                || this.y != current.y || this.z != current.z || this.sleeping != null
                                || !this.isOnline() || !this.isAlive()
                                || this.getNetworkSession() != wakeSession) return;
                        if (!event.isCancelled() && this.hasLoadedStandingBedTeleportSpace(event.getTo())) {
                            this.teleport(event.getTo(), null); // The standard event was already fired once.
                        }
                        return; // Cancellation must not be bypassed with another candidate.
                    }
                }
            }
        }
    }

    /** Match Player.teleport's existing integral-Y adjustment before authorizing its final target. */
    private boolean hasLoadedStandingBedTeleportSpace(Location target) {
        if (target == null) return false;
        double y = target.y == target.getFloorY() ? target.y + 0.00001 : target.y;
        return this.hasLoadedStandingBedSpace(new Location(
                target.x, y, target.z, target.yaw, target.pitch, target.headYaw, target.getLevel()));
    }

    /** Shape getters may read neighbouring blocks: require their horizontal halo first. */
    private boolean hasLoadedBedWakeHalo(Level level, double x, double z) {
        double radius = super.getWidth() * this.scale / 2d;
        if (level == null || !Double.isFinite(x) || !Double.isFinite(z)
                || !Double.isFinite(radius) || radius <= 0 || radius > 4
                || Math.abs(x) > ENTITY_COORDINATES_MAX_VALUE - 8
                || Math.abs(z) > ENTITY_COORDINATES_MAX_VALUE - 8) {
            return false;
        }
        int minChunkX = (NukkitMath.floorDouble(x - radius) - 1) >> 4;
        int maxChunkX = (NukkitMath.floorDouble(x + radius) + 1) >> 4;
        int minChunkZ = (NukkitMath.floorDouble(z - radius) - 1) >> 4;
        int maxChunkZ = (NukkitMath.floorDouble(z + radius) + 1) >> 4;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                BaseFullChunk chunk = level.getChunkIfLoaded(cx, cz);
                if (chunk == null || !chunk.isInitialized() || !chunk.isGenerated()
                        || !chunk.isPopulated()) return false;
            }
        }
        return true;
    }

    /** Full standing body, independent of the sleeper's preceding sneak/swim/glide pose. */
    private boolean hasLoadedStandingBedSpace(Location position) {
        if (position == null || !Double.isFinite(position.y)
                || !this.hasLoadedBedWakeHalo(position.getLevel(), position.x, position.z)) return false;
        Level level = position.getLevel();
        double radius = super.getWidth() * this.scale / 2d;
        double height = 1.8d * this.scale;
        if (!Double.isFinite(height) || height <= 0 || height > 16) return false;
        double epsilon = 0.000001;
        // Native teleports raise integral feet Y by 1E-5; this still counts as floor support.
        double supportEpsilon = 0.0001;
        AxisAlignedBB body = new SimpleAxisAlignedBB(
                position.x - radius + epsilon, position.y + epsilon, position.z - radius + epsilon,
                position.x + radius - epsilon, position.y + height - epsilon, position.z + radius - epsilon);
        AxisAlignedBB feet = new SimpleAxisAlignedBB(
                body.getMinX(), position.y - supportEpsilon, body.getMinZ(),
                body.getMaxX(), position.y + epsilon, body.getMaxZ());
        int minX = NukkitMath.floorDouble(body.getMinX());
        int maxX = NukkitMath.floorDouble(body.getMaxX());
        int minY = NukkitMath.floorDouble(position.y - supportEpsilon);
        int maxY = NukkitMath.floorDouble(body.getMaxY());
        int minZ = NukkitMath.floorDouble(body.getMinZ());
        int maxZ = NukkitMath.floorDouble(body.getMaxZ());
        if (minY < level.getMinBlockY() || maxY > level.getMaxBlockY()) return false;
        if ((long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1) > 512) return false;
        boolean supported = false;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = minY; y <= maxY; y++) {
                    for (int layer = 0; layer <= 1; layer++) {
                        Block block = level.getBlock(x, y, z, layer, false);
                        if (isBedWakeHazard(block)) return false;
                        if (block.canPassThrough()) continue;
                        AxisAlignedBB box = block.getCollisionBoundingBox();
                        if (box == null) continue;
                        if (box.intersectsWith(body)) return false;
                        if (box.getMaxY() <= position.y + supportEpsilon && box.intersectsWith(feet)) supported = true;
                    }
                }
            }
        }
        return supported;
    }

    private static boolean isBedWakeHazard(Block block) {
        return block.isLiquid() || switch (block.getId()) {
            case BlockID.FIRE, BlockID.SOUL_FIRE, BlockID.CACTUS, BlockID.MAGMA,
                    BlockID.CAMPFIRE_BLOCK, BlockID.SOUL_CAMPFIRE_BLOCK,
                    BlockID.SWEET_BERRY_BUSH, BlockID.WITHER_ROSE, BlockID.POWDER_SNOW -> true;
            default -> false;
        };
    }

    public Vector3 getSleepingPos() {
        return this.sleeping;
    }

    public boolean awardAchievement(String achievementId) {
        if (!this.server.achievementsEnabled) {
            return false;
        }

        Achievement achievement = Achievement.achievements.get(achievementId);

        if (achievement == null || hasAchievement(achievementId)) {
            return false;
        }

        for (String id : achievement.requires) {
            if (!this.hasAchievement(id)) {
                return false;
            }
        }
        PlayerAchievementAwardedEvent event = new PlayerAchievementAwardedEvent(this, achievementId);
        this.server.getPluginManager().callEvent(event);

        if (event.isCancelled()) {
            return false;
        }

        this.achievements.add(achievementId);
        achievement.broadcast(this);
        return true;
    }

    /**
     * Get player's gamemode
     * <p>
     * 0 = survival
     * 1 = creative
     * 2 = adventure
     * 3 = spectator
     *
     * @return gamemode (number)
     */
    public int getGamemode() {
        return gamemode;
    }

    /**
     * Returns a client-friendly gamemode of the specified real gamemode
     * This function takes care of handling gamemodes known to MCPE (as of 1.1.0.3, that includes Survival, Creative and Adventure)
     */
    private int getClientFriendlyGamemode(int gamemode) {
        gamemode &= 0x03;
        if (gamemode == Player.SPECTATOR) {
            //1.19.30+使用真正的旁观模式
            if (this.server.useClientSpectator && this.protocol >= ProtocolInfo.v1_19_30) {
                return GameType.SPECTATOR.ordinal();
            }
            return Player.CREATIVE;
        }
        return gamemode;
    }

    /**
     * Set player's gamemode
     *
     * @param gamemode new gamemode
     * @return gamemode changed
     */
    public boolean setGamemode(int gamemode) {
        return this.setGamemode(gamemode, false, null);
    }

    public boolean setGamemode(int gamemode, boolean clientSide) {
        return this.setGamemode(gamemode, clientSide, null);
    }

    public boolean setGamemode(int gamemode, boolean clientSide, AdventureSettings newSettings) {
        if (gamemode == 5) {
            gamemode = this.server.getDefaultGamemode();
        } else if (gamemode == 6) {
            gamemode = SPECTATOR;
        }
        if (gamemode < 0 || gamemode > 3 || this.gamemode == gamemode) {
            return false;
        }

        if (newSettings == null) {
            newSettings = this.adventureSettings.clone(this);
            // 冒险模式仍需基础权限，客户端才会按 CanDestroy 和 CanPlaceOn 判断具体方块。
            // Adventure needs the base grants before the client checks CanDestroy and CanPlaceOn.
            newSettings.set(Type.WORLD_IMMUTABLE, gamemode == SPECTATOR);
            newSettings.set(Type.MINE, gamemode != SPECTATOR);
            newSettings.set(Type.BUILD, gamemode != SPECTATOR);
            newSettings.set(Type.NO_PVM, gamemode == SPECTATOR);
            newSettings.set(Type.ALLOW_FLIGHT, (gamemode & 0x01) > 0);
            newSettings.set(Type.NO_CLIP, gamemode == SPECTATOR);
            newSettings.set(Type.FLYING, switch (gamemode) {
                case CREATIVE -> newSettings.get(Type.FLYING);
                case SPECTATOR -> true;
                default -> false;
            });
        }

        PlayerGameModeChangeEvent ev;
        this.server.getPluginManager().callEvent(ev = new PlayerGameModeChangeEvent(this, gamemode, newSettings));

        if (ev.isCancelled()) {
            return false;
        }

        // Resolve transient items under the accepted transition's old mode: recover finite
        // items and discard creative items before a delayed close can use the new mode.
        // Cancelled transitions must leave the inventory available to its current owner.
        this.resetTransientItemUse();
        this.resetCraftingGridType();
        this.resolveOpenTradeInputs();

        this.gamemode = gamemode;

        if (this.server.useClientSpectator) {
            List<Player> updatePlayers = this.hasSpawned.values().stream().filter(p -> p.protocol >= ProtocolInfo.v1_19_30).filter(p -> p != this).toList();
            ArrayList<Player> spawnPlayers = new ArrayList<>(this.hasSpawned.values());
            spawnPlayers.removeAll(updatePlayers);

            if (this.isSpectator()) {
                this.keepMovement = true;
                this.onGround = false;
                spawnPlayers.forEach(this::despawnFrom);
            } else {
                this.keepMovement = false;
                spawnPlayers.forEach(this::spawnTo);
            }

            if (!clientSide) {
                UpdatePlayerGameTypePacket pk = new UpdatePlayerGameTypePacket();
                pk.gameType = GameType.from(getClientFriendlyGamemode(gamemode));
                pk.entityId = this.getId();
                Server.broadcastPacket(updatePlayers, pk);
            }
        } else {
            if (this.isSpectator()) {
                this.keepMovement = true;
                this.onGround = false;
                this.despawnFromAll();
            } else {
                this.keepMovement = false;
                this.spawnToAll();
            }
        }

        this.namedTag.putInt("playerGameType", this.gamemode);

        if (!clientSide) {
            SetPlayerGameTypePacket pk = new SetPlayerGameTypePacket();
            pk.gamemode = getClientFriendlyGamemode(gamemode);
            this.dataPacket(pk);
        }

        if (this.isSpectator()) {
            // Tp not on ground to not fly slowly
            this.teleport(this.add(0, 0.0001, 0), null);
        }

        this.setAdventureSettings(ev.getNewAdventureSettings());

        if (this.isSpectator()) {
            this.noClip = true;
            this.setDataFlag(DATA_FLAGS, DATA_FLAG_SILENT, true, false);
            this.setDataFlag(DATA_FLAGS, DATA_FLAG_HAS_COLLISION, false);

            if (this.protocol < ProtocolInfo.v1_16_0) {
                InventoryContentPacket inventoryContentPacket = new InventoryContentPacket();
                inventoryContentPacket.inventoryId = InventoryContentPacket.SPECIAL_CREATIVE;
                this.dataPacket(inventoryContentPacket);
            }
        } else {
            this.noClip = false;
            this.setDataFlag(DATA_FLAGS, DATA_FLAG_SILENT, false, false);
            this.setDataFlag(DATA_FLAGS, DATA_FLAG_HAS_COLLISION, true);

            if (this.protocol < ProtocolInfo.v1_16_0) {
                InventoryContentPacket inventoryContentPacket = new InventoryContentPacket();
                inventoryContentPacket.inventoryId = InventoryContentPacket.SPECIAL_CREATIVE;
                inventoryContentPacket.slots = Item.getCreativeItems(this.gameVersion).toArray(Item.EMPTY_ARRAY);
                this.dataPacket(inventoryContentPacket);
            }
        }

        this.resetFallDistance();

        this.inventory.sendContents(this);
        this.inventory.sendHeldItem(this.hasSpawned.values());
        this.offhandInventory.sendContents(this);
        this.offhandInventory.sendContents(this.getViewers().values());

        this.inventory.sendCreativeContents();
        return true;
    }

    /**
     * 模式切换边界上按旧模式结算已打开交易界面的输入槽：创造物品丢弃、
     * 有限物品收回背包；交易会话保持打开，与工作站窗口的结算方式一致。
     * Resolve open trade inputs at a mode-switch boundary under the old mode, so a
     * delayed close under the new mode cannot resurrect or destroy them; the trade
     * session itself stays open, mirroring how station windows are resolved.
     */
    private void resolveOpenTradeInputs() {
        TradeInventory tradeInventory = this.getTradeInventory();
        if (tradeInventory == null) {
            return;
        }
        this.returnUiItems(tradeInventory.getItem(0), tradeInventory.getItem(1));
        tradeInventory.clear(0);
        tradeInventory.clear(1);
    }

    /**
     * Send adventure settings
     */
    public void sendSettings() {
        this.adventureSettings.update();
    }

    /**
     * Check player game mode
     *
     * @return whether player is in survival mode
     */
    public boolean isSurvival() {
        return this.gamemode == SURVIVAL;
    }

    /**
     * Check player game mode
     *
     * @return whether player is in creative mode
     */
    public boolean isCreative() {
        return this.gamemode == CREATIVE;
    }

    /**
     * Check player game mode
     *
     * @return whether player is in spectator mode
     */
    public boolean isSpectator() {
        return this.gamemode == SPECTATOR;
    }

    @Override
    public boolean canFreeze() {
        return !this.isSpectator() && super.canFreeze();
    }

    /**
     * Check player game mode
     *
     * @return whether player is in adventure mode
     */
    public boolean isAdventure() {
        return this.gamemode == ADVENTURE;
    }

    /**
     * Whether this player's client can render a {@code MobEffectPacket} for the
     * given effect id without crashing. Effects are still applied server-side
     * regardless of this value; it only gates whether the packet is sent.
     * <p>
     * Wind Charged / Weaving / Oozing / Infested were introduced in 1.21.0
     * (protocol v685); sending them to older clients crashes the client.
     * Freezing was introduced in 1.26.70 (protocol v2259).
     *
     * @param effectId effect id to check
     * @return whether the player's client can receive a packet for this effect
     */
    public boolean canReceiveEffectPacket(int effectId) {
        if (this.protocol < ProtocolInfo.v1_21_0) {
            return effectId != Effect.WIND_CHARGED
                    && effectId != Effect.WEAVING
                    && effectId != Effect.OOZING
                    && effectId != Effect.INFESTED
                    && effectId != Effect.FREEZING;
        }
        return this.protocol >= ProtocolInfo.v1_26_70 || effectId != Effect.FREEZING;
    }

    @Override
    public Item[] getDrops() {
        if (!this.isCreative() && !this.isSpectator()) {
            if (this.inventory != null) {
                List<Item> drops = new ArrayList<>(this.inventory.getContents().values());
                drops.addAll(this.offhandInventory.getContents().values());
                drops.addAll(this.playerUIInventory.getContents().values());
                drops.removeIf(Item::isKeepOnDeath);
                return drops.toArray(Item.EMPTY_ARRAY);
            }
            return Item.EMPTY_ARRAY;
        }

        return Item.EMPTY_ARRAY;
    }

    @Override
    protected void checkGroundState(double movX, double movY, double movZ, double dx, double dy, double dz) {
        // 服务端自动上台阶时，平滑处理会暂时让逻辑坐标低于碰撞箱。
        // Server-side step smoothing can leave the reported Y below the collision box.
        Vector3 feet = this.ySize == 0 ? this : new Vector3(this.x, this.boundingBox.getMinY(), this.z);
        this.onGround = this.hasFootSupport(feet) || this.ySize == 0 && this.landedBeforeMoving(dx, dy, dz);
        this.isCollided = this.onGround;
    }

    private boolean landedBeforeMoving(double dx, double dy, double dz) {
        double travel = dx * dx + dz * dz;
        if (dy > 1.0E-4 || travel == 0 || travel > HORIZONTAL_SPEED_PER_TICK * HORIZONTAL_SPEED_PER_TICK) return false;

        // 基岩版先结算垂直碰撞，再横移，落在棱上后同一帧就可能离开。
        // Bedrock resolves Y first, so a landing can move past the edge in the same frame.
        Vector3 previous = new Vector3(this.x - dx, this.y, this.z - dz);
        if (this.hasFootSupport(previous)) return true;

        // 落在低面后自动跨上高边时，脚底可能原高停一帧。前后必须各有可达的支撑面。
        // Auto-stepping after a landing can hold Y for one frame. Require both reachable surfaces.
        if (dy < -1.0E-4 || this.pendingMovementSteps != 1 || this.speed == null
                || this.speed.y <= 0 || this.server.getTick() - this.speedSampleTick > 1) return false;
        double gravity = this.getGravity();
        AxisAlignedBB low = this.clientFeet(previous);
        low.setMinY(this.y - Math.min(this.getStepHeight(), this.speed.y + gravity));
        low.setMaxY(this.y - gravity);
        if (!CollisionHelper.hasExposedBlockSupport(this.level, this, low)) return false;
        AxisAlignedBB high = this.clientFeet(this);
        high.setMinY(this.y - gravity);
        return CollisionHelper.hasExposedBlockSupport(this.level, this, high);
    }

    @Override
    protected void checkBlockCollision() {
        if (this.isSpectator()) {
            this.tickEndPortal(false);
            if (this.blocksAround == null) {
                this.blocksAround = new ArrayList<>();
            }
            if (this.collisionBlocks == null) {
                this.collisionBlocks = new ArrayList<>();
            }
            return;
        }

        boolean netherPortal = false;
        boolean endPortal = false;
        boolean scaffolding = false;

        for (Block block : getCollisionHelper().getCollisionBlocks()) {
            switch (block.getId()) {
                case Block.NETHER_PORTAL:
                    netherPortal = true;
                    continue;
                case Block.END_PORTAL:
                    endPortal = true;
                    continue;
                case Block.SCAFFOLDING:
                    scaffolding = true;
                    break;
            }

            this.handleBlockCollision(block);
        }

        this.setDataFlag(DATA_FLAGS_EXTENDED, DATA_FLAG_IN_SCAFFOLDING, scaffolding);

        AxisAlignedBB scanBoundingBox = this.boundingBox.getOffsetBoundingBox(0, -0.125, 0);
        scanBoundingBox.setMaxY(this.boundingBox.getMinY());

        List<Block> scaffoldingUnder = CollisionHelper.getCollisionBlocks(
                this.level,
                scanBoundingBox,
                null,
                true,
                true,
                block -> block.getId() == BlockID.SCAFFOLDING
        );

        this.setDataFlag(DATA_FLAGS_EXTENDED, DATA_FLAG_OVER_SCAFFOLDING, !scaffoldingUnder.isEmpty());

        this.tickEndPortal(endPortal);

        if (netherPortal) {
            this.inPortalTicks++;
        } else {
            this.inPortalTicks = 0;
            this.portalPos = null;
        }

        if (this.server.isNetherAllowed()) {
            if (this.server.vanillaPortals && (this.inPortalTicks == 40 || this.inPortalTicks == 10 && this.gamemode == CREATIVE) && this.portalPos == null) {
                // Without a remembered world call the 1-arg overload so levels/tests overriding
                // calculatePortalMirror(Vector3) keep working unchanged.
                Level returnLevel = this.netherReturnLevel();
                Position portalPos = returnLevel == null
                        ? this.level.calculatePortalMirror(this)
                        : this.level.calculatePortalMirror(this, returnLevel);
                if (portalPos == null) {
                    return;
                }

                warmPortalDestinationChunks(portalPos);
                this.portalPos = portalPos;
            }

            if (this.inPortalTicks == this.server.portalTicks || (this.server.vanillaPortals && this.inPortalTicks == 25 && this.gamemode == CREATIVE)) {
                if (this.server.vanillaPortals && this.portalPos != null
                        && !BlockNetherPortal.isPortalDestinationReady(this.portalPos)) {
                    // Destination chunks are still generating asynchronously: keep warming
                    // them on the server thread and retry on the next tick rather than
                    // racing chunk generation with portal search or frame construction.
                    warmPortalDestinationChunks(this.portalPos);
                    this.inPortalTicks--;
                    return;
                }

                EntityPortalEnterEvent ev = new EntityPortalEnterEvent(this, EntityPortalEnterEvent.PortalType.NETHER);

                if (this.portalPos == null && this.inPortalTicks >= 80) {
                    ev.setCancelled();
                }

                this.getServer().getPluginManager().callEvent(ev);

                if (ev.isCancelled()) {
                    this.portalPos = null;
                    return;
                }

                if (server.vanillaPortals) {
                    final Position portalTarget = this.portalPos;
                    if (portalTarget == null) {
                        return;
                    }
                    this.inPortalTicks = 81;
                    final Level portalOrigin = this.level;
                    this.getServer().getScheduler().scheduleAsyncTask(InternalPlugin.INSTANCE, new AsyncTask() {
                        @Override
                        public void onRun() {
                            Position foundPortal = BlockNetherPortal.findNearestPortal(portalTarget);
                            getServer().getScheduler().scheduleTask(InternalPlugin.INSTANCE, () -> {
                                // 目标对象同时标识本次请求，旧回调不能传送玩家或清理新请求。
                                // The target identifies this attempt; stale callbacks must not teleport or clear a newer attempt.
                                if (portalPos != portalTarget) {
                                    return;
                                }
                                portalPos = null;
                                if (!isOnline() || !isAlive() || level != portalOrigin) {
                                    inPortalTicks = 0;
                                    return;
                                }
                                if (foundPortal == null) {
                                    if (!BlockNetherPortal.isPortalDestinationReady(portalTarget)) {
                                        // Destination chunks unloaded or are no longer generated; do not
                                        // build a frame on ungenerated terrain.
                                        inPortalTicks = 0;
                                        return;
                                    }
                                    Position spawnedPortal = BlockNetherPortal.spawnPortalAndGetPosition(portalTarget);
                                    Position frame = spawnedPortal != null ? spawnedPortal : portalTarget;
                                    if (teleport(frame.add(1.5, 1, 0.5), TeleportCause.NETHER_PORTAL)) {
                                        updateNetherReturnWorld(portalOrigin, frame.level);
                                    }
                                } else {
                                    if (!BlockNetherPortal.isPortalLoaded(foundPortal)) {
                                        // Candidate frame vanished or its chunk unloaded while the worker ran.
                                        inPortalTicks = 0;
                                        return;
                                    }
                                    Position safeExit = BlockNetherPortal.getSafePortal(foundPortal);
                                    if (teleport(safeExit, TeleportCause.NETHER_PORTAL)) {
                                        updateNetherReturnWorld(portalOrigin, safeExit.level);
                                    }
                                }
                            });
                        }
                    });
                } else {
                    if (this.getLevel().getDimension() == Level.DIMENSION_NETHER) {
                        Level origin = this.level;
                        Level returnLevel = this.netherReturnLevel();
                        Level targetLevel = returnLevel != null ? returnLevel : this.getServer().getDefaultLevel();
                        if (targetLevel != null && this.teleport(targetLevel.getSafeSpawn(), TeleportCause.NETHER_PORTAL)) {
                            updateNetherReturnWorld(origin, targetLevel);
                        }
                    } else {
                        Level nether = this.getServer().getNetherWorld(this.level.getName());
                        if (nether != null) {
                            Level origin = this.level;
                            if (this.teleport(nether.getSafeSpawn(), TeleportCause.NETHER_PORTAL)) {
                                updateNetherReturnWorld(origin, nether);
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Player data tag storing the non-Nether world a player departed from through a portal.
     */
    private static final String NETHER_RETURN_WORLD_TAG = "NetherReturnWorld";

    private static void warmPortalDestinationChunks(Position portalPos) {
        if (portalPos == null || portalPos.level == null) {
            return;
        }
        int originChunkX = portalPos.getFloorX() >> 4;
        int originChunkZ = portalPos.getFloorZ() >> 4;
        for (int x = -1; x < 2; x++) {
            for (int z = -1; z < 2; z++) {
                int chunkX = originChunkX + x;
                int chunkZ = originChunkZ + z;
                FullChunk chunk = portalPos.level.getChunk(chunkX, chunkZ, false);
                if (chunk == null || !chunk.isGenerated()) {
                    portalPos.level.generateChunk(chunkX, chunkZ, true);
                }
            }
        }
    }

    private void updateNetherReturnWorld(Level origin, Level destination) {
        if (this.namedTag == null || origin == null || destination == null) {
            return;
        }
        if (origin.getDimension() != Level.DIMENSION_NETHER
                && destination.getDimension() == Level.DIMENSION_NETHER) {
            this.namedTag.putString(NETHER_RETURN_WORLD_TAG, origin.getFolderName());
        } else if (origin.getDimension() == Level.DIMENSION_NETHER
                && destination.getDimension() != Level.DIMENSION_NETHER) {
            this.namedTag.remove(NETHER_RETURN_WORLD_TAG);
        }
    }

    /**
     * Returns the remembered non-Nether world to return to from the Nether, or {@code null}
     * if unknown or no longer loaded.
     */
    private Level netherReturnLevel() {
        String world = this.namedTag == null ? null : this.namedTag.getString(NETHER_RETURN_WORLD_TAG);
        if (world == null || world.isEmpty()) {
            return null;
        }
        Level level = this.server.getLevelByName(world);
        return level != null && level.getDimension() != Level.DIMENSION_NETHER ? level : null;
    }

    /**
     * Internal: Check nearby entities and try to pick them up
     */
    protected void checkNearEntities() {
        for (Entity entity : CollisionHelper.getPickupEntities(this.level, this.boundingBox.grow(1, 0.5, 1), false)) {
            //entity.scheduleUpdate();

            if (!entity.isAlive()) {
                continue;
            }

            this.pickupEntity(entity, true);
        }
    }

    private boolean checksMovementCollision() {
        return !this.isSpectator() && !this.noClip && this.riding == null
                && this.server.getServerConfig().playerSettings().movementCollisionCheck();
    }

    private static double wallContact(double from, double to) {
        if (Math.abs(to) <= Math.abs(from)) return to;

        // 在 2 的幂处，贴墙一侧的浮点间距翻倍，客户端中心可逐帧偏向墙面。
        // At powers of two the wall-side float spacing doubles, so the reported center can drift toward the face.
        float face = (float) Math.rint(to);
        float contact = (float) (face - Math.copySign(0.3, face));
        if (Math.ulp(face) <= 1.0E-6 || Math.ulp(face) <= Math.ulp(contact)) return to;
        if (Math.abs(to) > Math.abs(face) || Math.abs((float) from) > Math.abs(contact)) return to;
        return Math.abs(to) > Math.abs(contact) ? contact : to;
    }

    private Vector3 resolveWallContact(Vector3 target) {
        double x = wallContact(this.x, target.x);
        double z = wallContact(this.z, target.z);
        if ((x == target.x && z == target.z) || this.getScale() != 1 || !this.checksMovementCollision()) return target;

        // 从贴面位置分别向两轴探测，避免沿墙移动时碰到相邻方块的内部接缝。
        // Probe each axis from contact, so a seam between adjacent wall blocks cannot stop a slide.
        double drop = this.y - target.y;
        double feet = this.onGround && drop > 1.0E-4 && drop <= this.getStepHeight() ? this.y : target.y;
        AxisAlignedBB probe = playerContactBox(this.clientBody(), x, z).offset(x - this.x, 0, z - this.z);
        probe.setMinY(feet + MOVEMENT_COLLISION_TOLERANCE);
        probe.setMaxY(feet + LOW_PROFILE_HEIGHT - MOVEMENT_COLLISION_TOLERANCE);
        if (x != target.x && !this.hasWallFace(probe.addCoord(target.x - x, 0, 0), target.x, BlockFace.Axis.X)) {
            x = target.x;
        }
        if (z != target.z && !this.hasWallFace(probe.addCoord(0, 0, target.z - z), target.z, BlockFace.Axis.Z)) {
            z = target.z;
        }
        if (x == target.x && z == target.z) return target;

        // 贴墙的客户端碰撞箱可能收窄到无法探测地板。仅在新落点仍有支撑时保留高度。
        // A collapsed client box can miss the floor. Keep the height only over actual support at the new position.
        Vector3 contact = new Vector3(x, feet, z);
        if (feet > target.y && !this.hasFootSupport(contact)) contact.y = target.y;
        return contact;
    }

    private boolean hasWallFace(AxisAlignedBB probe, double coordinate, BlockFace.Axis axis) {
        BlockFace.AxisDirection direction = coordinate < 0 ? BlockFace.AxisDirection.POSITIVE : BlockFace.AxisDirection.NEGATIVE;
        BlockFace side = BlockFace.fromAxis(direction, axis);
        double cell = Math.rint(coordinate) - (coordinate < 0 ? 1 : 0);
        for (Block block : CollisionHelper.getCollisionBlocks(this.level, probe, this, false)) {
            if (block.getAxis(axis) == cell && block.isSideFull(side) && blocksPlayerContact(block, probe)) return true;
        }
        return false;
    }

    /** Two pose-independent bands tolerate client/server stance disagreement and foot contact. */
    private boolean isMovementBlocked(Vector3 target) {
        if (!this.checksMovementCollision()) return false;

        double dx = target.x - this.x;
        double dy = target.y - this.y;
        double dz = target.z - this.z;
        AxisAlignedBB box = this.boundingBox.getOffsetBoundingBox(dx, dy, dz);
        double tolerance = this.movementCollisionTolerance(box);
        // 贴墙漂移的宽容量在远处可能超过整根细柱，收回时要保留柱心的阻挡。
        // At distance the wall-slide allowance can hide an entire narrow post during a pull.
        if (dy < 0 && this.lastPistonPushTick >= 0 && this.server.getTick() - this.lastPistonPushTick <= FLIGHT_SAMPLE_GAP_TICKS) {
            tolerance = Math.min(tolerance, MOVEMENT_COLLISION_TOLERANCE);
        }
        AxisAlignedBB probe = box.shrink(tolerance, 0, tolerance);
        if (this.blocksBothPoses(probe, box.getMinY(), null)) return true;

        // 长距离合包可能越过地板或墙，必须逐帧检查。
        // Long batches may cross a floor or wall between endpoints. Check every received segment.
        double horizontalSquared = dx * dx + dz * dz;
        if (horizontalSquared > 1 && horizontalSquared + dy * dy > MOVEMENT_PACKET_LIMIT_SQUARED
                && !this.hasAerialMovement()) return !this.hasClearMovementPath(target, HORIZONTAL_SPEED_PER_TICK);
        boolean blocked = this.crossesWall(this, target, probe)
                || horizontalSquared <= 1 && this.crossesVerticalBarrier(this, target, probe);
        return blocked && !this.hasClearMovementPath(target, Double.POSITIVE_INFINITY);
    }

    private boolean hasAerialMovement() {
        return this.isGliding() || this.riptideTicks > 0
                || this.adventureSettings != null && this.adventureSettings.get(Type.FLYING);
    }

    private boolean crossesVerticalBarrier(Vector3 from, Vector3 to, AxisAlignedBB probe) {
        double dy = to.y - from.y;
        if (dy == 0 || this.hasAerialMovement()) return false;
        double dx = to.x - from.x;
        double dz = to.z - from.z;
        double scale = Math.min(1, this.getScale());
        double fromFeet = from.y + (this.boundingBox.getMinY() - this.y);
        double feet = fromFeet + dy;
        AxisAlignedBB occupied = null;
        if (dy < 0) {
            double step = this.getStepHeight() * scale;
            // 跨过整个台阶高度的下落不能再借用踏步容差进入地面。
            // A fall longer than a step must not use the step allowance to sink into the floor.
            probe.setMinY(feet + (-dy > step ? MOVEMENT_COLLISION_TOLERANCE * scale : step));
            probe.setMaxY(fromFeet + step);
        } else {
            double coreTop = (LOW_PROFILE_HEIGHT - MOVEMENT_COLLISION_TOLERANCE) * scale;
            probe.setMinY(fromFeet + coreTop);
            probe.setMaxY(feet + coreTop);
            // A piston may insert a block into the old core before lifting the player out.
            occupied = probe.getOffsetBoundingBox(-dx, 0, -dz);
            occupied.setMinY(fromFeet + MOVEMENT_COLLISION_TOLERANCE * scale);
            occupied.setMaxY(fromFeet + coreTop);
        }
        if (!this.collidesWithSolid(probe, occupied)) {
            return false;
        }
        return (dx == 0 && dz == 0)
                || this.collidesWithSolid(probe.getOffsetBoundingBox(-dx, 0, -dz), occupied);
    }

    private boolean blocksBothPoses(AxisAlignedBB probe, double feet, AxisAlignedBB occupied) {
        double scale = Math.min(1, this.getScale());
        probe.setMinY(feet + MOVEMENT_COLLISION_TOLERANCE * scale);
        probe.setMaxY(feet + (LOW_PROFILE_HEIGHT - MOVEMENT_COLLISION_TOLERANCE) * scale);
        if (!this.collidesWithSolid(probe, occupied)) return false;
        double step = this.getStepHeight() * scale;
        probe.setMinY(feet + step);
        probe.setMaxY(feet + STANDING_HEIGHT * scale - step);
        // 上层探针可能完全落在栅栏上方的格子里。查找范围要包含脚下格，碰撞仍以探针为准。
        // The upper band may lie entirely above a fence's cell. Include the feet cell without lowering the band.
        return this.hasBlockingContact(probe.addCoord(0, -step, 0), probe, occupied);
    }

    private boolean crossesWall(Vector3 from, Vector3 to, AxisAlignedBB box) {
        double dx = to.x - from.x;
        double dz = to.z - from.z;
        double width = box.getMaxX() - box.getMinX();
        if (dx * dx + dz * dz <= width * width) return false;

        // 在较高的脚底高度检查，允许上台阶和走下边缘。仅用外接矩形排除空路径，避免误挡斜向移动。
        // Sweep at the higher foot level for steps and ledges. The enclosing box alone would cut off diagonal paths.
        AxisAlignedBB probe = box.clone();
        double scale = Math.min(1, this.getScale());
        double feet = Math.max(from.y, to.y);
        probe.setMinY(feet + MOVEMENT_COLLISION_TOLERANCE * scale);
        probe.setMaxY(feet + (LOW_PROFILE_HEIGHT - MOVEMENT_COLLISION_TOLERANCE) * scale);
        double span = Math.sqrt(dx * dx + dz * dz);
        if (span <= 10 && !this.level.hasCollision(this, probe.addCoord(-dx, 0, -dz), false)) return false;

        AxisAlignedBB occupied = probe.getOffsetBoundingBox(-dx, 0, -dz);
        occupied.setMaxY(feet + (STANDING_HEIGHT - this.getStepHeight()) * scale);
        int steps = Math.min(64, (int) Math.ceil(span / Math.min(0.25, width)));
        for (int i = 1; i < steps; i++) {
            probe.offset(-dx / steps, 0, -dz / steps);
            if (this.blocksBothPoses(probe, feet, occupied)) return true;
        }
        return false;
    }

    private boolean hasClearMovementPath(Vector3 target, double maxStride) {
        // 合包可能包含起跳前和落地后的移动。截断的路径不能证明整段可通行。
        // A batch can include the approach and landing. A truncated path cannot establish clearance.
        int size = this.pendingMovementPath == null ? 0 : this.pendingMovementPath.size();
        if (size == 0) return this.hasClearAxisPath(this, target);
        if (size >= MAX_MOVEMENT_PATH_STEPS) return false;
        double remaining = Math.hypot(target.x - this.x, target.z - this.z) + HORIZONTAL_BURST;
        // 绕柱折返的路程可能远大于净位移。只按服务端经过的时间放行，终点仍需独立限速。
        // A detour can be much longer than its chord. Use server time and still check endpoint speed separately.
        if (this.lastHorizontalTime != 0) {
            double receiptTicks = (this.pendingInputTime - this.lastHorizontalTime) / 50_000_000d;
            double elapsed = Math.max(this.server.getTick() - this.lastHorizontalTick, receiptTicks);
            remaining = Math.max(remaining, HORIZONTAL_SPEED_PER_TICK * Math.min(elapsed, size + 1));
        }
        double launch = Math.max(this.effectAscentVelocity, this.launchSpeedLimit(this));
        double maxRise = Math.max(this.getStepHeight(), launch + 1.0E-4);
        double height = 0;
        for (int i = 0; i <= size && launch > 0; i++) {
            height += launch;
            launch = this.nextAscentVelocity(launch);
        }
        double ceiling = Math.max(this.y, target.y) + Math.max(NORMAL_JUMP_HEIGHT, height + 1.0E-4);
        double terminalSpeed = this.getGravity() / this.getDrag();
        boolean aerial = this.hasAerialMovement();
        Vector3 previous = this;
        for (int i = 0; i <= size; i++) {
            Vector3 point = i == size ? target : this.pendingMovementPath.get(i);
            double stride = Math.hypot(point.x - previous.x, point.z - previous.z);
            double dy = point.y - previous.y;
            if (stride > maxStride + 1.0E-4) {
                double step = Math.hypot(minimumAxisStep(previous.x, point.x), minimumAxisStep(previous.z, point.z));
                if (step > maxStride + 1.0E-4 && !(dy >= 0.4 && step <= SPRINT_TAKEOFF_STRIDE
                        && this.hasFootSupport(previous)) && this.lowCeilingTakeoffStride(previous, point, i) == 0) return false;
            }
            remaining -= stride >= 1 ? minimumRoundedTravel(previous, point, 1) : stride;
            if (remaining < 0 || !aerial && (point.y > ceiling || dy > maxRise || dy < -terminalSpeed)) return false;
            AxisAlignedBB box = this.boundingBox.getOffsetBoundingBox(point.x - this.x, point.y - this.y, point.z - this.z);
            double tolerance = this.movementCollisionTolerance(box);
            AxisAlignedBB probe = box.shrink(tolerance, 0, tolerance);
            if (this.blocksBothPoses(probe, point.y, null)) return false;
            if ((this.crossesWall(previous, point, probe) || this.crossesVerticalBarrier(previous, point, probe))
                    && !this.hasClearAxisPath(previous, point)) return false;
            previous = point;
        }
        return true;
    }

    private boolean hasClearAxisPath(Vector3 from, Vector3 to) {
        double dx = to.x - from.x;
        double dy = to.y - from.y;
        double dz = to.z - from.z;
        if (dx == 0 && dz == 0 || dy >= 0 && (dx == 0 || dz == 0)) return false;
        if (!this.hasAerialMovement() && this.unassistedDistance(dx, dz, 1) > HORIZONTAL_BURST) return false;

        // 基岩版单帧依次解算 Y、X、Z。仅在整个人物能沿这三段通过时接受拐角或下落。
        // Bedrock resolves Y, X, Z in order. Require clearance for the full body on every segment.
        AxisAlignedBB body = playerContactBox(this.clientBody(),
                Math.max(Math.abs(from.x), Math.abs(to.x)), Math.max(Math.abs(from.z), Math.abs(to.z)));
        body.offset(from.x - this.x, from.y - this.y, from.z - this.z);
        if (dy != 0 && this.collidesWithSolid(body.addCoord(0, dy, 0), null)) return false;
        body.offset(0, dy, 0);
        if (dx != 0 && this.collidesWithSolid(body.addCoord(dx, 0, 0), null)) return false;
        body.offset(dx, 0, 0);
        return dz == 0 || !this.collidesWithSolid(body.addCoord(0, 0, dz), null);
    }

    private double movementCollisionTolerance(AxisAlignedBB box) {
        float coordinate = (float) Math.max(Math.max(Math.abs(box.getMinX()), Math.abs(box.getMaxX())),
                Math.max(Math.abs(box.getMinZ()), Math.abs(box.getMaxZ())));
        // Never invert the horizontal probe for a small player at far float coordinates.
        double maxTolerance = Math.min(0.25, Math.min(box.getMaxX() - box.getMinX(),
                box.getMaxZ() - box.getMinZ()) * 0.45);
        return Math.min(maxTolerance, Math.max(MOVEMENT_COLLISION_TOLERANCE * Math.min(1, this.getScale()),
                2 * Math.ulp(coordinate)));
    }

    private boolean collidesWithSolid(AxisAlignedBB probe, AxisAlignedBB occupied) {
        if (!this.level.hasCollision(this, probe, false)) {
            return false;
        }
        return this.hasBlockingContact(probe, probe, occupied);
    }

    private boolean hasBlockingContact(AxisAlignedBB search, AxisAlignedBB probe, AxisAlignedBB occupied) {
        return !CollisionHelper.getCollisionBlocks(this.level, search, this, true, true,
                block -> blocksPlayerContact(block, probe) && (occupied == null || !block.collidesWithBB(occupied))).isEmpty();
    }

    private void groundBlockedMovement(Vector3 target) {
        double tolerance = this.movementCollisionTolerance(this.boundingBox);
        AxisAlignedBB feet = this.boundingBox.shrink(tolerance, 0, tolerance);
        double feetY = feet.getMinY();
        feet.setMaxY(feetY + this.getStepHeight() * Math.min(1, this.getScale()));
        // 一批下降输入可能跨过地面，但空中贴墙移动不能提前结算摔落。
        // A batched descent can cross the floor. Sliding along a wall above it must not settle a fall.
        feet.setMinY(Math.max(feetY - 0.75, Math.min(feetY, target.y) - 1.0E-4));
        // Keep the exposed-top rule: body contact with a stacked wall cannot ground a player.
        this.onGround = CollisionHelper.hasExposedBlockSupport(this.level, this, feet) || this.hasFootSupport(this);
        if (target.y < this.y && this.onGround && this.movementBlockedSinceTick == this.server.getTick()) {
            // 跨区块时客户端可能还没收到地面。首次受阻时仅补发脚边一层，避免反复下沉和回拉。
            // A client may be missing the floor across a chunk boundary. Refresh one layer once before correcting.
            double floor = Math.floor(Math.max(feet.getMinY(), target.y) + 1.0E-4);
            AxisAlignedBB surface = new SimpleAxisAlignedBB(target.x - 1, floor, target.z - 1,
                    target.x + 1, floor + 1, target.z + 1);
            List<Block> blocks = CollisionHelper.getCollisionBlocks(this.level, surface, this, false, false);
            if (!blocks.isEmpty()) {
                this.level.sendBlocks(this, blocks.toArray(Block[]::new), UpdateBlockPacket.FLAG_ALL);
            }
        }
        this.isCollided = this.onGround;
        this.updateFallState(this.onGround);
    }

    private Location liftOntoSupport(Location pos) {
        AxisAlignedBB feet = this.boundingBox.clone();
        feet.setMaxY(feet.getMinY() + this.getStepHeight() * Math.min(1, this.getScale()));
        double top = feet.getMinY();
        for (AxisAlignedBB shape : CollisionHelper.getCollisionCubes(this.level, this, feet)) {
            if (shape.getMaxY() <= feet.getMaxY()) {
                top = Math.max(top, shape.getMaxY());
            }
        }
        double lift = top - feet.getMinY();
        // 重同步必须接受门禁允许的姿态，不能用完整站立盒再次拒绝低顶棚。
        // Resync must accept every pose admitted by the movement gate, including under low ceilings.
        if (lift <= 0 || this.isMovementBlocked(pos.add(0, lift, 0))) {
            return pos;
        }
        return new Location(pos.x, pos.y + lift, pos.z, pos.yaw, pos.pitch, pos.headYaw, pos.level);
    }

    private AxisAlignedBB clientBody() {
        // 基岩版可用 0.6 格宽的脚底站在边缘，服务端碰撞盒宽度只有 0.58 格。
        // Bedrock can stand on an edge with a 0.6-wide footprint despite the server's 0.58-wide box.
        double radius = Math.max(0.6 * this.getScale(), this.boundingBox.getMaxX() - this.boundingBox.getMinX()) / 2;
        return new SimpleAxisAlignedBB(this.x - radius, this.y, this.z - radius,
                this.x + radius, this.boundingBox.getMaxY(), this.z + radius);
    }

    private AxisAlignedBB clientFeet(Vector3 position) {
        AxisAlignedBB feet = this.clientBody();
        if (position != this) feet.offset(position.x - this.x, position.y - this.y, position.z - this.z);
        // 客户端以 float 计算脚底边缘。只补偿半宽的一个浮点间距，避免容差随世界坐标增长。
        // Bedrock computes the foot edges in floats. Use one ULP of the radius, independent of world coordinates.
        double rounding = Math.ulp(0.3f * this.getScale());
        feet.expand(rounding, 0, rounding);
        feet.setMaxY(position.y + 1.0E-4);
        // 基岩版睡莲顶面高 3/32 格，服务端碰撞盒仅高 1/64 格。只在实际踩到睡莲时补足差值。
        // Bedrock stands 3/32 above the cell, but the server shape is 1/64 high. Bridge only a real lily pad.
        double base = Math.floor(position.y);
        if (Math.abs(position.y - base - 3.0 / 32) <= 1.0E-4) {
            feet.setMinY(base);
            if (this.touchesClientBlock(feet, Block.WATER_LILY)) return feet;
        }
        feet.setMinY(position.y - 1.0E-4);
        return feet;
    }

    private boolean touchesClientBlock(AxisAlignedBB box, int id) {
        return !CollisionHelper.getCollisionBlocks(this.level, box, this, true, true,
                block -> block.getId() == id && block.collidesWithBB(box, true)).isEmpty();
    }

    private boolean hasFootSupport(Vector3 position) {
        return CollisionHelper.hasExposedBlockSupport(this.level, this, this.clientFeet(position));
    }

    private void exhaustMovement(double horizontalSquared, double dy, boolean jumped) {
        PlayerFood food = this.getFoodData();
        if (food == null || !this.isFoodEnabled() || this.isGliding() || this.teleportPosition != null
                || (this.adventureSettings != null && this.adventureSettings.get(Type.FLYING))) {
            return;
        }
        if (this.isInsideOfWater()) {
            food.addBedrockExhaustion(0.01 * Math.sqrt(horizontalSquared + dy * dy));
        } else if (jumped) {
            food.addBedrockExhaustion(this.isSprinting() ? 0.2 : 0.05);
        } else if (this.isSprinting() && this.onGround && (dy == 0 || this.hasFootSupport(this))) {
            food.addBedrockExhaustion(0.1 * Math.sqrt(horizontalSquared));
        }
    }

    private boolean checksHorizontalSpeed() {
        return this.checkMovement && !this.isSpectator() && !this.noClip && this.riding == null
                && this.riptideTicks <= 0 && !this.isGliding() && !this.getAllowFlight();
    }

    private double accountForBatchDelay(Vector3 target, double gap) {
        int delay = this.delayedBatchTicks;
        int sprintDelay = this.delayedSprintTicks;
        this.delayedBatchTicks = 0;
        this.delayedSprintTicks = 0;
        if (this.lastHorizontalTime == 0) return gap;
        int steps = this.pendingMovementPath == null ? 1 : this.pendingMovementPath.size() + 1;
        int spare = (int) gap - steps;
        if (spare <= 0 && sprintDelay == 0 && delay == 0) return gap;
        double distance = target.maxPlainDistance(this);
        if (steps > MAX_MOVEMENT_PATH_STEPS || distance <= 1.0E-4
                || !this.checksMovementCollision() || !this.checksHorizontalSpeed() || this.isCreative()) return gap;

        // 同一段顶头连跳的输入可能分多批到达。只结转服务端实际多等的整刻，每批先扣除已使用的时间。
        // Consecutive ceiling jumps may arrive in several batches. Carry only unused whole ticks of server time.
        if ((spare > 0 || sprintDelay > 0) && gap <= MAX_MOVEMENT_PATH_STEPS
                && this.isLowCeilingSprintBatch(target, steps)) {
            int remaining = Math.max(0, sprintDelay + spare);
            this.delayedSprintTicks = Math.min(remaining, Math.max(HORIZONTAL_CATCH_UP_TICKS, spare));
            return Math.min(gap + sprintDelay, steps);
        }
        if (steps == 1 && distance > HORIZONTAL_SPEED_PER_TICK) return gap;

        // 仅相邻两批移动可以分摊实际等待时间，单帧之后只有经过逐步检查的长合包才能补用。
        // Share unused time once. After one late input only a fully checked long batch may catch up.
        if (spare > 0 && gap > HORIZONTAL_CATCH_UP_TICKS && spare <= HORIZONTAL_CARRY_TICKS + HORIZONTAL_CATCH_UP_TICKS
                && (steps == 1 || this.hasClearMovementPath(target, HORIZONTAL_SPEED_PER_TICK))) {
            this.delayedBatchTicks = Math.min(spare, HORIZONTAL_CATCH_UP_TICKS);
            this.singleInputDelay = steps == 1;
            return gap - this.delayedBatchTicks;
        }
        if (delay > 0 && gap < steps && (!this.singleInputDelay || steps >= HORIZONTAL_CATCH_UP_TICKS)
                && this.hasClearMovementPath(target, HORIZONTAL_SPEED_PER_TICK)) {
            return Math.min(steps, gap + delay);
        }
        return gap;
    }

    private boolean isLowCeilingSprintBatch(Vector3 target, int steps) {
        if (!this.isSprinting()) return false;
        double rise = 2 - STANDING_HEIGHT;
        double fall = this.getGravity() * (1 - this.getDrag());
        Vector3 previous = this;
        double lastDrop = this.lastStepDrop;
        for (int i = 0; i < steps; i++) {
            Vector3 point = i == steps - 1 ? target : this.pendingMovementPath.get(i);
            double drop = previous.y - point.y;
            if (drop < 0) {
                if (this.lowCeilingTakeoffStride(previous, point, i) == 0) return false;
            } else {
                boolean first = Math.abs(lastDrop + rise) <= 1.0E-4 && Math.abs(drop - fall) <= 1.0E-4;
                boolean landing = Math.abs(lastDrop - fall) <= 1.0E-4 && Math.abs(drop - (rise - fall)) <= 1.0E-4;
                if (!first && !landing) return false;
                if (Math.hypot(point.x - previous.x, point.z - previous.z) > HORIZONTAL_SPEED_PER_TICK) return false;
                if (i == 0 && !this.hasTwoBlockClearance(previous.add(0, first ? -rise : fall - rise, 0))) return false;
            }
            lastDrop = drop;
            previous = point;
        }
        return steps == 1 || this.hasClearMovementPath(target, HORIZONTAL_SPEED_PER_TICK);
    }

    private double lowCeilingTakeoffStride(Vector3 from, Vector3 to, int index) {
        double rise = 2 - STANDING_HEIGHT;
        if ((this.pendingSprintJumpMask & (1L << index)) == 0 || this.getScale() != 1
                || this.getHeight() != (float) STANDING_HEIGHT || Math.abs(to.y - from.y - rise) > 1.0E-4) return 0;

        // 顶头后先下落 0.0784 格，再落地。只接受平地起跳或该落地帧后的起跳。
        // A ceiling hit drops 0.0784 blocks before landing. Require a level step or that landing before takeoff.
        double drop = index == 0 ? this.lastStepDrop : (index == 1 ? this : this.pendingMovementPath.get(index - 2)).y - from.y;
        double landingDrop = rise - this.getGravity() * (1 - this.getDrag());
        if (Math.abs(drop) > 1.0E-4 && Math.abs(drop - landingDrop) > 1.0E-4) return 0;
        double stride = Math.hypot(to.x - from.x, to.z - from.z);
        return stride > 0 && stride <= LOW_CEILING_TAKEOFF_STRIDE && this.hasTwoBlockClearance(from) ? stride : 0;
    }

    private boolean hasTwoBlockClearance(Vector3 from) {
        if (!this.hasFootSupport(from)) return false;
        // 客户端先解算 Y，顶面接触应在起跳点。排除侧墙和原本已占据的方块。
        // Bedrock resolves Y first. Check the underside at takeoff, excluding walls and existing overlaps.
        AxisAlignedBB head = this.clientFeet(from).offset(0, 2, 0);
        return this.hasBlockingContact(head, head, head.getOffsetBoundingBox(0, -0.001, 0));
    }

    private double lowCeilingSprintExtra(Vector3 target, double rate) {
        int size = this.pendingMovementPath == null ? 0 : this.pendingMovementPath.size();
        if (size >= MAX_MOVEMENT_PATH_STEPS) return 0;
        double extra = 0;
        Vector3 previous = this;
        for (int i = 0; i <= size; i++) {
            Vector3 point = i == size ? target : this.pendingMovementPath.get(i);
            extra += Math.max(0, this.lowCeilingTakeoffStride(previous, point, i) - rate);
            previous = point;
        }
        return extra;
    }

    private double horizontalTravelExcess(Vector3 target, double gap) {
        if (this.isCreative() || !this.checksHorizontalSpeed()) return 0;

        // 按服务端时间补回延迟合包的距离。卡顿时客户端仍以 20 Hz 移动，客户端时钟和包数不增加额度。
        // Clients keep moving at 20 Hz through stalls. Only server time replenishes travel, never packet count.
        int tick = this.server.getTick();
        int ticks = tick - this.lastHorizontalTick;
        double elapsed = this.lastHorizontalTime == 0 ? HORIZONTAL_CATCH_UP_TICKS : Math.min(HORIZONTAL_CATCH_UP_TICKS, gap);
        double distance = this.unassistedDistance(target.x - this.x, target.z - this.z, elapsed);
        if (distance > HORIZONTAL_BURST && this.exitsComposterOntoPiston(target)) {
            distance = this.unassistedDistance(target.x - this.lastX, target.z - this.lastZ, elapsed);
        }
        // 基础上限已包含疾跑跳，不能再叠加一次疾跑修饰符。
        // The base limit already includes sprint jumps, so do not count the sprint modifier twice.
        double speed = this.speedToSend;
        EntityMovementSpeedModifier sprint = this.getMovementSpeedModifiers().get(EntityMovementSpeedModifier.SPRINTING);
        if (sprint != null && sprint.isSend() && sprint.getOperation() == EntityMovementSpeedModifier.Operation.MULTIPLY
                && sprint.getValue() > 1) {
            speed /= sprint.getValue();
        }
        speed = Math.max(this.getWalkSpeed(), speed);
        double multiplier = Double.isFinite(speed) ? Math.max(1, speed / DEFAULT_SPEED) : 1;
        double allowed = HORIZONTAL_SPEED_PER_TICK * multiplier * elapsed;
        int steps = this.pendingMovementPath == null ? 1 : this.pendingMovementPath.size() + 1;
        // 首批输入也可能集中到达。帧数明显超前时，不能再靠逐帧舍入放大可走距离。
        // The first batch may arrive early. Excess frames must not add a per-step rounding allowance.
        double excess = this.horizontalExcess + distance - HORIZONTAL_SPEED_PER_TICK * gap;
        double carriedTicks = Math.max(0, -this.horizontalExcess) / HORIZONTAL_SPEED_PER_TICK;
        if ((distance > allowed || this.horizontalExcess > 0) && gap > elapsed
                && steps + HORIZONTAL_CARRY_TICKS > elapsed && steps <= MAX_MOVEMENT_PATH_STEPS
                && (excess <= HORIZONTAL_BURST || steps <= gap + HORIZONTAL_CARRY_TICKS + carriedTicks)
                && this.hasClearMovementPath(target, HORIZONTAL_SPEED_PER_TICK)) {
            elapsed = Math.min(gap, steps + HORIZONTAL_CARRY_TICKS);
            allowed = Math.max(allowed, HORIZONTAL_SPEED_PER_TICK * elapsed);
        }
        // 只抵扣本批已验证的起跳增量，不消除已有超速，也不为后续移动积攒额度。
        // Offset only verified takeoff travel in this batch. Never erase prior excess or bank a bonus.
        if (distance > allowed && this.pendingSprintJumpMask != 0 && steps <= elapsed + 1) {
            double extra = this.lowCeilingSprintExtra(target, HORIZONTAL_SPEED_PER_TICK * multiplier);
            if (extra > 0 && (steps == 1 || this.hasClearMovementPath(target, Double.POSITIVE_INFINITY))) {
                allowed = Math.min(distance, allowed + extra);
            }
        }
        if (distance > allowed && this.onSlipperySurface()) {
            allowed = Math.max(allowed, ICE_SPEED_PER_TICK * elapsed);
        } else if (distance > allowed || this.horizontalExcess > 0) {
            // 较慢的合包也需扣除取整误差以抵消先前的偏差，但不能积攒额外的移动额度。
            // Slower batches can pay off previous rounding error, but must not accumulate extra travel credit.
            double rounded = this.minimumBatchTravel(target, elapsed, distance);
            double floor = allowed - Math.max(0, this.horizontalExcess);
            distance = Math.min(distance, Math.max(floor, rounded));
        }
        // 积压的输入可能分多批到达。后续慢速移动不能增加剩余额度或延长有效期。
        // Delayed inputs can arrive in several batches. Slower steps must not increase or renew the remaining credit.
        double carry = 0;
        if (this.lastHorizontalTime != 0 && ticks > 1 && ticks <= HORIZONTAL_CATCH_UP_TICKS) {
            this.horizontalCarryStartTick = tick;
            carry = HORIZONTAL_SPEED_PER_TICK * (ticks - 1);
        } else if (ticks == 1 && tick - this.horizontalCarryStartTick < HORIZONTAL_CARRY_TICKS) {
            carry = Math.max(0, -this.horizontalExcess);
        }
        return Math.max(-carry, this.horizontalExcess + distance - allowed);
    }

    private static int wholeStepAxes(Vector3 from, Vector3 to) {
        int axes = Math.abs(to.x - from.x) >= 1 ? 1 : 0;
        return Math.abs(to.z - from.z) >= 1 ? axes | 2 : axes;
    }

    private double minimumBatchTravel(Vector3 target, double elapsed, double distance) {
        double timed = elapsed >= 2 ? minimumRoundedTravel(this, target, elapsed) : distance;
        int size = this.pendingMovementPath == null ? 0 : this.pendingMovementPath.size();
        if (size >= MAX_MOVEMENT_PATH_STEPS || minimumRoundedTravel(this, target, size + 1) >= timed - 1.0E-6) return timed;

        // 半格精度下，连续的输入可能交替前进一格和零格。合包不能把两次整步拼成连续超速。
        // At half-block precision a whole step can alternate with zero. Compare adjacent inputs across batch boundaries.
        Vector3 previous = this;
        int axes = this.lastWholeStepAxes;
        int steps = 0;
        for (int i = 0; i <= size; i++) {
            Vector3 point = i == size ? target : this.pendingMovementPath.get(i);
            if (point.equals(previous)) continue;
            int next = wholeStepAxes(previous, point);
            if ((axes & next) != 0) return timed;
            previous = point;
            axes = next;
            steps++;
        }
        // 逐段取整只影响最短路程，时间额度仍按服务端时钟计算。
        // Per-step rounding affects only the distance estimate. Time still comes from the server clock.
        double rounded = minimumRoundedTravel(this, target, steps);
        if (rounded >= timed || steps <= Math.max(1, elapsed)) return Math.min(timed, rounded);
        if (!this.hasClearMovementPath(target, HORIZONTAL_SPEED_PER_TICK)) return timed;
        return Math.hypot(checkedAxisTravel(this.x, target.x, steps), checkedAxisTravel(this.z, target.z, steps));
    }

    private static double checkedAxisTravel(double from, double to, int steps) {
        // 合包逐帧检查后，按每帧半个刻度计算斜向分量，奇数帧末尾的整步只算半个周期。
        // After checking every stride, account for half a spacing per frame and an unmatched last whole step.
        double travel = Math.abs(to - from);
        double spacing = Math.ulp((float) Math.max(Math.abs(from), Math.abs(to)));
        if (spacing == 0.25 && travel <= spacing * steps) return travel / 2;
        double rounded = roundedAxisTravel(from, to, steps);
        return rounded < travel ? Math.min(rounded, steps * 0.25) : rounded;
    }

    private static double minimumAxisStep(double from, double to) {
        // 客户端每轴独立取整。整格和零格交替时按两帧均摊，再扣半个刻度。整段仍须独立限速。
        // Each axis rounds independently. Average alternating whole and zero steps before allowing half an interval of rounding.
        double spacing = Math.ulp((float) Math.max(Math.abs(from), Math.abs(to)));
        if (spacing == 0.5 && Math.abs(to - from) == 1) {
            // 非整格起点只能扣除两个端点的舍入量，剩余步长仍然超过平地限速。
            // At half-block centres only the two endpoints can round away. The remaining step still exceeds walking speed.
            return from == Math.rint(from) ? 0.25 : 0.5;
        }
        return Math.max(0, Math.abs(to - from) - Math.min(0.25, spacing / 2));
    }

    private static double minimumRoundedTravel(Vector3 from, Vector3 to, double elapsed) {
        return Math.hypot(roundedAxisTravel(from.x, to.x, elapsed), roundedAxisTravel(from.z, to.z, elapsed));
    }

    private static double roundedAxisTravel(double from, double to, double elapsed) {
        // 半格精度下，移动的两侧独立取整会交替报告一格和零格。奇数帧可多出半格。
        // At half-block precision the two faces can round to alternating whole and zero steps. Odd batches can end half a block ahead.
        double spacing = Math.ulp((float) Math.max(Math.abs(from), Math.abs(to)));
        double travel = Math.abs(to - from);
        if (spacing != 0.5 || travel < spacing) return travel;
        double limit = spacing * elapsed;
        if (to == Math.rint(to)) {
            if (from == Math.rint(from)) limit += spacing;
            else if (Math.ulp((float) from) < spacing) limit += spacing / 2;
        }
        return travel <= limit ? travel / 2 : travel;
    }

    // 移动包按单调时钟计时，服务器卡顿时收包间隔可能长于逻辑刻。
    // Measure packet intervals on a monotonic clock. A stalled server tick can span several inputs.
    long movementTimeNanos() {
        return System.nanoTime();
    }

    private void recordHorizontalSample(long time, double excess) {
        this.pendingInputTime = 0;
        this.lastHorizontalTick = this.server.getTick();
        this.lastHorizontalTime = time;
        this.horizontalExcess = excess > HORIZONTAL_BURST ? 0 : excess;
        this.lastWholeStepAxes = 0;
        this.lastStepDrop = 0;
    }

    private boolean onSlipperySurface() {
        AxisAlignedBB feet = this.clientFeet(this);
        feet.setMinY(this.y - this.getStepHeight());
        return !CollisionHelper.getCollisionBlocks(this.level, feet, this, true, false,
                block -> block.getFrictionFactor() >= 0.9).isEmpty();
    }

    private double unassistedDistance(double dx, double dz, double elapsed) {
        int age = this.server.getTick() - this.horizontalImpulseTick;
        if (age > IMPULSE_EXPIRY_TICKS) this.horizontalImpulse = null;
        if (this.horizontalImpulse != null) {
            // 仅扣除沿服务端冲量方向的位移。合包时累加空气阻力衰减后的速度，留出几刻网络延迟。
            // Only discount motion along the sent impulse. Sum air drag over a batch and allow delivery latency.
            double steps = Math.min(elapsed, age + 1);
            double decay = Math.pow(HORIZONTAL_DRAG, Math.max(0, age - steps - IMPULSE_LATENCY_TICKS));
            double travel = decay * (1 - Math.pow(HORIZONTAL_DRAG, steps)) / (1 - HORIZONTAL_DRAG);
            Vector3 impulse = this.horizontalImpulse;
            double along = (dx * impulse.x + dz * impulse.z) / impulse.lengthSquared();
            double used = Math.max(0, Math.min(along, travel));
            dx -= impulse.x * used;
            dz -= impulse.z * used;
        }
        return Math.sqrt(dx * dx + dz * dz);
    }

    @Override
    public void onPushByPiston(BlockEntityPistonArm piston, BlockFace direction) {
        double x = this.x;
        double y = this.y;
        double z = this.z;
        super.onPushByPiston(piston, direction);
        // 收回的方块在最后一步恢复，即便玩家已被底座挡住，碰撞也会改变。
        // The pulled block reappears on the last step even if the base stops the player.
        boolean pulling = piston.state == 3 && !piston.extending && piston.facing == direction.getOpposite();
        // 玩家可能已贴住底座。服务端的窄碰撞箱不应再把玩家往底座里推半个宽差。
        // A player already flush with the base must not be nudged inward by the narrower server box.
        if (pulling && y == this.y && (x != this.x || z != this.z)
                && Math.abs(Math.hypot(this.x - x, this.z - z) - (0.6 - this.getWidth()) / 2) <= PISTON_CONTACT_EPSILON
                && this.alignsWithPistonBase(new Vector3(x, y, z))) {
            this.setComponents(x, y, z);
            this.recalculateBoundingBox(false);
        }
        if ((pulling && piston.progress == 0) || this.x != x || this.y != y || this.z != z) {
            this.lastPistonPushTick = this.server.getTick();
            // 恢复方块时活塞会清空附着列表。迟到的挤出仍须来自脚下同一方块。
            // The arm clears its list on restoration. A late exit must still match the rider's original block.
            boolean pushing = piston.state == 1 && piston.extending && piston.facing == direction;
            this.lastCarriedDirection = (pulling || pushing) && piston.attachedBlocks != null && piston.attachedBlocks.contains(
                    this.temporalVector.setComponents(this.lastX, this.lastY, this.lastZ).asBlockVector3()) ? direction : null;
        }
    }

    private boolean exitsComposterOntoPiston(Vector3 target) {
        // 客户端可能已被挤回底座顶面，服务端却已推进两次。只扣除同一堆肥桶的实际推移。
        // Both half-pushes may precede the client's exit onto the base. Discount only that composter's actual push.
        if (this.lastPistonPushTick < 0 || this.server.getTick() - this.lastPistonPushTick > IMPULSE_LATENCY_TICKS
                || this.lastY != this.y || target.y <= this.y || target.y - this.y > 1) return false;
        Block block = level.getBlock(target.getFloorX(), getFloorY(), target.getFloorZ(), false);
        if (!(this.blockView.forCollision(block) instanceof BlockPistonBase base)
                || Math.abs(target.y - base.y - 1) > PISTON_CONTACT_EPSILON) return false;
        BlockFace direction = base.getBlockFace();
        int dx = direction.getXOffset();
        int dz = direction.getZOffset();
        if (direction.getYOffset() != 0 || Math.abs(this.x - this.lastX - dx) > PISTON_CONTACT_EPSILON
                || Math.abs(this.z - this.lastZ - dz) > PISTON_CONTACT_EPSILON
                || getFloorX() != base.x + 2 * dx || getFloorZ() != base.z + 2 * dz
                || (dx == 0 && this.x != target.x) || (dz == 0 && this.z != target.z)) return false;
        if (!(level.getBlockEntityIfLoaded(base) instanceof BlockEntityPistonArm arm)
                || !arm.extending || arm.state != 1 || arm.facing != direction
                || arm.progress != 1 || arm.lastProgress != 0.5f
                || !arm.attachedBlocks.contains(base.asBlockVector3().getSide(direction))) return false;
        Block moving = level.getBlock(getFloorX(), getFloorY(), getFloorZ(), false);
        if (!(this.blockView.forCollision(moving) instanceof BlockPistonExtension)
                || !(level.getBlockEntityIfLoaded(moving) instanceof BlockEntityMovingBlock actor)
                || !(actor.getBlock() instanceof BlockComposter)
                || !actor.supportsRider(this.blockView, this.clientFeet(this))) return false;
        AxisAlignedBB body = this.clientBody().offset(0, target.y - this.y, 0);
        return !this.collidesWithSolid(body.addCoord(target.x - this.x, 0, target.z - this.z), null);
    }

    private static boolean matchesPistonContact(double coordinate, double face) {
        // 远处的贴面坐标在网络上传输为 float。只补上精确的舍入结果，不扩大允许的穿入距离。
        // A distant contact is sent as a float. Match that exact rounding without widening the allowed penetration.
        return Math.abs(coordinate - face) <= PISTON_CONTACT_EPSILON || coordinate == (float) face;
    }

    private boolean isPistonEjection(Vector3 target, boolean towardBase) {
        double dx = target.x - this.x;
        double dz = target.z - this.z;
        double dy = target.y - this.y;
        boolean diagonal = dx != 0 && dz != 0;
        if (!this.onGround || dy < -0.5 || dy > 1
                || towardBase && (diagonal || Math.abs(dy) > PISTON_CONTACT_EPSILON && !this.isPistonFall(-dy, 1))) return false;

        // 客户端可能在服务端首次推进前就被挤到前缘，或暂时退到原方块背面。
        // Before the first server push the client may reach the leading face or briefly exit through the back.
        boolean alongX = Math.abs(dx) > Math.abs(dz);
        BlockFace direction = alongX ? (dx > 0 ? BlockFace.EAST : BlockFace.WEST)
                : (dz > 0 ? BlockFace.SOUTH : BlockFace.NORTH);
        if (towardBase) direction = direction.getOpposite();
        Vector3 source = new Vector3(getFloorX(), NukkitMath.floorDouble(this.y - PISTON_CONTACT_EPSILON), getFloorZ());
        if (towardBase && target.y >= source.y + 1 - PISTON_CONTACT_EPSILON) return false;
        if (!this.isPistonStarting(source, direction, false)) {
            if (!towardBase && !diagonal && this.isBatchedPistonEjection(source, direction, target)) return true;
            // 收回时正前方是底座，玩家只能到达底座顶面或从侧面挤出。
            // A retraction leads into the base. Only its top and the side exits are reachable.
            if (towardBase || !this.isPistonStarting(source, direction, true)) return false;
            if (!diagonal && (Math.abs(target.y - source.y - 1) > PISTON_CONTACT_EPSILON
                    || !this.hasFootSupport(target))) return false;
        }

        Vector3 dest = source.getSide(direction);
        Block block = level.getBlock(dest.getFloorX(), dest.getFloorY(), dest.getFloorZ(), false);
        if (!(this.blockView.forCollision(block) instanceof BlockPistonExtension moving)) return false;
        AxisAlignedBB carried = moving.getCollisionBoundingBox();
        AxisAlignedBB body = this.clientBody();
        if (carried == null || !body.offset(0, -PISTON_CONTACT_EPSILON, 0).intersectsWith(carried)) return false;
        double radius = (body.getMaxX() - body.getMinX()) / 2;
        double position = alongX ? target.x : target.z;
        double edge = alongX ? (dx > 0 ? carried.getMaxX() : carried.getMinX())
                : (dz > 0 ? carried.getMaxZ() : carried.getMinZ());
        double sign = Math.signum(alongX ? dx : dz);
        double gap = (position - edge) * sign;
        boolean flush = matchesPistonContact(position, edge + sign * (radius + (towardBase ? 0 : 1)));
        if (Math.abs(carried.getMaxY() - this.y) <= PISTON_CONTACT_EPSILON) return flush && !diagonal && dy <= 0.5;
        if (!(level.getBlockEntityIfLoaded(dest) instanceof BlockEntityMovingBlock actor)) return false;

        // 凹面内起步时，第一帧下落可能仍与前沿相交。斜向挤出则必须同时贴住前沿和侧沿。
        // A rider falling out of a recess can still overlap the leading edge. A diagonal exit must touch both edges.
        double gravity = this.getGravity() * (1 - this.getDrag());
        if (!flush && (towardBase || diagonal || gap < 1 || gap > 1 + radius
                || Math.abs(dy + gravity) > PISTON_CONTACT_EPSILON)) return false;
        if (dy > 0.5) {
            double drop = carried.getMaxY() - target.y;
            if (Math.abs(drop) > PISTON_CONTACT_EPSILON && Math.abs(drop - gravity) > PISTON_CONTACT_EPSILON) return false;
        }
        if (diagonal) {
            double side = alongX ? (dz > 0 ? carried.getMaxZ() : carried.getMinZ())
                    : (dx > 0 ? carried.getMaxX() : carried.getMinX());
            if (!matchesPistonContact(alongX ? target.z : target.x, side + Math.copySign(radius, alongX ? dz : dx))) return false;
        }
        AxisAlignedBB feet = this.clientFeet(this).offset(direction.getXOffset(), 0, direction.getZOffset());
        return actor.supportsRider(this.blockView, feet);
    }

    private boolean isBatchedPistonEjection(Vector3 source, BlockFace direction, Vector3 target) {
        if (this.pendingMovementPath == null || this.pendingMovementPath.size() != 1) return false;
        // 客户端先随方块前进一格，再从前缘挤出。两帧同刻到达时，活塞可能已推进半格。
        // A rider can advance one block then exit at the leading face. When both frames arrive together the arm may have advanced.
        int dx = direction.getXOffset();
        int dz = direction.getZOffset();
        double first = this.getGravity() * (1 - this.getDrag());
        double second = (first + this.getGravity()) * (1 - this.getDrag());
        if (this.pendingMovementPath.get(0).distanceSquared(this.add(dx, -first, dz)) > PISTON_CONTACT_EPSILON * PISTON_CONTACT_EPSILON
                || Math.abs(target.y - this.y + first + second) > PISTON_CONTACT_EPSILON) return false;
        Vector3 base = source.getSide(direction.getOpposite());
        if (!(level.getBlockEntityIfLoaded(base) instanceof BlockEntityPistonArm arm)
                || arm.state != 1 || !arm.extending || arm.facing != direction
                || (arm.progress != 0.5f && arm.progress != 1) || arm.progress - arm.lastProgress != 0.5f
                || !arm.attachedBlocks.contains(source.asBlockVector3())) return false;

        Vector3 dest = source.getSide(direction);
        Block block = level.getBlock(dest.getFloorX(), dest.getFloorY(), dest.getFloorZ(), false);
        if (!(this.blockView.forCollision(block) instanceof BlockPistonExtension)
                || !(level.getBlockEntityIfLoaded(dest) instanceof BlockEntityMovingBlock actor)) return false;
        AxisAlignedBB body = this.clientBody();
        double radius = (body.getMaxX() - body.getMinX()) / 2;
        double edge = dx == 0 ? dest.z + 0.5 + dz * (0.5 + radius) : dest.x + 0.5 + dx * (0.5 + radius);
        if (!matchesPistonContact(dx == 0 ? target.z : target.x, edge)
                || this.collidesWithSolid(body.addCoord(target.x - this.x, 0, target.z - this.z), null)) return false;
        AxisAlignedBB feet = this.clientFeet(this).offset(dx, 0, dz);
        if (!actor.supportsRider(this.blockView, feet)) return false;
        // 脚底中心和离开前的边沿都必须在同一可见顶面上。
        // Require support both under the rider and just inside the visible leading edge.
        Vector3 contact = new Vector3(dx == 0 ? target.x : edge - dx * PISTON_CONTACT_EPSILON, this.y,
                dz == 0 ? target.z : edge - dz * PISTON_CONTACT_EPSILON);
        return actor.supportsRider(this.blockView, this.clientFeet(contact));
    }

    private boolean isPistonStarting(Vector3 source, BlockFace direction, boolean pulling) {
        Vector3 base = source.getSide(direction, pulling ? 2 : -1);
        if (!(level.getBlockEntityIfLoaded(base) instanceof BlockEntityPistonArm arm)) return false;
        boolean starting = pulling
                ? arm.state == 3 && !arm.extending && arm.progress == 1 && arm.facing == direction.getOpposite()
                : arm.state == 1 && arm.extending && arm.progress == 0 && arm.facing == direction;
        return starting && arm.attachedBlocks.contains(source.asBlockVector3());
    }

    private static boolean canMissFloor(float center, float radius) {
        // 客户端会逐帧平移碰撞箱。跨过精度边界后，两侧仍可在后续的整格坐标上舍入到同一点。
        // The client translates the retained box. Its faces can round together on later whole blocks past the boundary.
        float spacing = Math.ulp(center);
        return center - radius == center + radius || spacing > radius
                && (Math.ulp(Math.nextDown(Math.abs(center))) <= radius || spacing == 0.5f && center == Math.rint(center));
    }

    private boolean canMissFloor(Vector3 position) {
        float radius = Math.max(0.6f, this.getWidth()) * this.getScale() / 2;
        return canMissFloor((float) position.x, radius) || canMissFloor((float) position.z, radius);
    }

    private Vector3 clipCollapsedMovement(Vector3 target) {
        int size = this.pendingMovementPath == null ? 0 : this.pendingMovementPath.size();
        if (size >= MAX_MOVEMENT_PATH_STEPS) return target;
        if (!this.canMissFloor(target)) return target;
        if (!this.checksMovementCollision() || this.hasAerialMovement()) return target;

        // 合包的倒数第二帧可能已经在地板下。逐段保留实际接触点，不能从未裁剪的脚底开始扫碰撞。
        // The preceding report may already be below the floor. Sweep each step from the previous contact.
        Vector3 from = this;
        Vector3 previous = this;
        for (int i = 0; i < size; i++) {
            Vector3 point = this.pendingMovementPath.get(i);
            from = this.clipCollapsedStep(from, point, previous);
            if (from != point) this.pendingMovementPath.set(i, from);
            previous = point;
        }
        Vector3 landing = this.clipCollapsedStep(from, target, previous);
        if (size == 0 || landing == target) return landing;
        return this.hasClearMovementPath(landing, Double.POSITIVE_INFINITY) ? landing : target;
    }

    private Vector3 clipCollapsedStep(Vector3 from, Vector3 target, Vector3 previous) {
        if (target.y > from.y + 1.0E-4) return target;
        float radius = Math.max(0.6f, this.getWidth()) * this.getScale() / 2;
        float x = (float) from.x;
        float z = (float) from.z;
        double dx = target.x - from.x;
        double dz = target.z - from.z;
        if (dx != 0 && dz != 0 || !canMissFloor(x, radius) && !canMissFloor(z, radius)) return target;
        boolean alongX = dx != 0;
        boolean roundedFall = (from != this || !this.onGround) && target.y < from.y && Math.ulp(alongX ? x : z) == 0.5f
                && Math.abs(alongX ? dx : dz) == 1;
        // 贴墙时客户端可能连续前进，步幅取相邻输入，碰撞仍从上次接触点计算。
        // At a wall measure stride between reports but resolve the move from actual contact.
        if (!roundedFall && minimumRoundedTravel(previous, target, 1) > HORIZONTAL_SPEED_PER_TICK + 1.0E-4) return target;

        // 远处两侧可能舍入到同一坐标，客户端会穿过地板。取下降途中第一个顶面，包括向上伸出半格的栅栏。
        // Both faces may round to one coordinate. Stop the fall at the first surface, including fences extending half a block up.
        AxisAlignedBB path = this.clientBody().offset(from.x - this.x, 0, from.z - this.z);
        path.setMinY(target.y - 0.5);
        path.setMaxY(from.y + 1.0E-4);
        double top = target.y;
        for (AxisAlignedBB shape : CollisionHelper.getCollisionCubes(this.level, this, path)) {
            if (shape.getMaxY() <= path.getMaxY()) top = Math.max(top, shape.getMaxY());
        }
        if (dx == 0 && dz == 0 && from == this) return top > target.y ? new Vector3(target.x, top, target.z) : target;
        if (top <= target.y && Math.abs(target.y - from.y) > 1.0E-4) return target;

        // 客户端也可能漏掉另一轴上的墙面。只保留到墙面的位移，走出边缘后不能沿用原地面。
        // The client can miss walls on the other axis too. Stop at contact without carrying support past a ledge.
        AxisAlignedBB body = this.clientBody().offset(from.x - this.x, top - this.y, from.z - this.z);
        for (AxisAlignedBB shape : CollisionHelper.getCollisionCubes(this.level, this, body.addCoord(dx, 0, dz))) {
            if (alongX) dx = shape.calculateXOffset(body, dx);
            else dz = shape.calculateZOffset(body, dz);
        }
        Vector3 landing = new Vector3(from.x + dx, top, from.z + dz);
        return this.hasFootSupport(landing) ? landing : target;
    }

    private boolean shouldSyncClippedFall(Vector3 landing, Vector3 reported) {
        if (landing.y <= reported.y) return false;
        if (landing.y - reported.y > this.getStepHeight() || this.y > landing.y + 1.0E-4) return true;

        // 同一批输入可以包含完整的一跳，起点和落点等高也要纠正穿过地板的最后一帧。
        // An entire jump can arrive together. A landing below the surface still needs a reset even at zero net rise.
        if (this.pendingMovementPath == null) return false;
        for (Vector3 point : this.pendingMovementPath) {
            if (point.y > landing.y + 1.0E-4) return true;
        }
        return false;
    }

    private void holdCollapsedFall(Vector3 target, boolean fall) {
        // 等待上一帧同步，避免每刻重复发送或叠加回退偏移。
        // Allow time for the previous reset to arrive without accumulating rollback offsets.
        int tick = this.server.getTick();
        boolean retry = this.movementBlockedSinceTick < 0 || tick - this.movementBlockedSinceTick >= IMPULSE_LATENCY_TICKS;
        if (this.x != target.x || this.z != target.z || retry && fall) {
            this.movementBlockedSinceTick = tick;
            this.sendPosition(this.getLocation(), MovePlayerPacket.MODE_RESET);
        }
        this.handleStationaryInput();
    }

    private boolean handleMovementCollision(Location from, Vector3 target, int tickDiff) {
        // 活塞每次推进半格。旧输入不能撤销推力或把短暂的方块重叠计为超速。
        // A late pre-push sample must not undo a half-step or turn a brief piston overlap into a speed violation.
        if (this.lastPistonPushTick >= 0) {
            int age = this.server.getTick() - this.lastPistonPushTick;
            double previousDistance = target.distanceSquared(from);
            double currentDistance = target.distanceSquared(this);
            BlockPistonSticky base = age <= FLIGHT_SAMPLE_GAP_TICKS && target.y <= this.y ? this.pulledOntoBase(from) : null;
            if (base != null && this.canLandAtBaseFace(base, target)) {
                if (target.y - base.y <= PISTON_CONTACT_EPSILON) return false;
                this.handleStationaryInput();
                return true;
            }
            if (base != null && this.holdPistonTop(from, target, base)) return true;
            // 活塞可能在移动结算后才收回。只为已经开始的下落保留短时断流窗口。
            // Retraction can finish after movement settles. Keep the flight gap only for a fall already in progress.
            boolean falling = target.y < this.y && this.wasFallingAtPistonPush();
            int limit = falling ? FLIGHT_SAMPLE_GAP_TICKS : HORIZONTAL_CATCH_UP_TICKS;
            Vector3 surface = falling && currentDistance <= 4 ? this.restoredPullSurface(target, age) : null;
            if (surface != null) {
                this.correctPistonOverlap(surface);
                return true;
            }
            if (age <= limit && previousDistance <= 4 && currentDistance <= 9) {
                boolean stale = age <= IMPULSE_LATENCY_TICKS && previousDistance <= 1.0E-8 && currentDistance > 1.0E-8;
                boolean sinking = target.y < this.y && target.getFloorX() == getFloorX() && target.getFloorZ() == getFloorZ()
                        && this.restoredComposterFloor(target) != null;
                if (!stale && !sinking && !this.isMovementBlocked(target) && !this.overlapsPistonBase(target)) return false;
                if (!stale && previousDistance <= 1 && currentDistance <= 4 && this.canExitPistonSideways(from, target)) return false;
                // 贴着柱子落地时，不能把活塞已完成的半格推移算进玩家的下落距离。
                // A landing beside the post need not cover the half-step the piston has already applied.
                boolean nearby = currentDistance <= 1 || previousDistance <= 1 && currentDistance <= 4;
                if (!stale && nearby && (age <= IMPULSE_LATENCY_TICKS || falling) && this.canLandBesidePiston(target)) return false;
                boolean approachingFloor = falling && age < limit && target.y > target.getFloorY() + PISTON_CONTACT_EPSILON
                        && (this.canLandBesidePiston(new Vector3(target.x, target.getFloorY(), target.z))
                            || target.getFloorY() == getFloorY()
                            && this.canLandBesidePiston(new Vector3(this.x, getFloorY(), this.z)));
                if (age <= IMPULSE_LATENCY_TICKS || approachingFloor) this.handleStationaryInput();
                else this.correctPistonOverlap(this.pistonOverlapLanding(target));
                return true;
            }
        }
        // 底座也可能被判为可踏上的台阶，不能把短暂的反向挤出当成向底座移动。
        // The base can qualify as a step. Wait for the push without applying a transient position inside it.
        if (target.distanceSquared(this) > MAXIMUM_SPEED && this.checksHorizontalSpeed() && this.isPistonEjection(target, true)) {
            this.handleStationaryInput();
            return true;
        }
        if (!this.isMovementBlocked(target) || this.canExitMovingBlock(this, target)) return false;
        this.handleBlockedMovement(from, target, tickDiff);
        return true;
    }

    private boolean holdStartingPull(Vector3 target) {
        // 回拉前的下落可能与底座重叠。先验证柱子前缘，贴墙修正会抹掉这个接触点。
        // A fall before retraction can overlap the base. Check the post's leading edge before wall clipping erases it.
        if (!this.onGround || target.y >= this.y || this.y - getFloorY() > PISTON_CONTACT_EPSILON
                || !this.isPistonFall(this.y - target.y, 5) || !this.checksHorizontalSpeed() || !this.checksMovementCollision()) return false;
        double dx = target.x - this.x;
        double dz = target.z - this.z;
        double distanceSquared = dx * dx + dz * dz;
        boolean vertical = distanceSquared <= 1.0E-8;
        if (distanceSquared > 1.5 * 1.5 || !vertical && dx != 0 && dz != 0) return false;
        for (BlockFace pull : BlockFace.Plane.HORIZONTAL) {
            double travel = vertical ? 0 : dx * pull.getXOffset() + dz * pull.getZOffset();
            if (!vertical && travel <= 0) continue;
            // 脚底距底座中心约 1.2 到 1.5 格，浮点舍入后可缩到 1 格。
            // Feet are 1.2 to 1.5 blocks from the base center, as little as one after rounding.
            Vector3 base = this.add(pull.getUnitVector().multiply(1.25)).floor().down();
            // 相邻两列的中心可能编码成同一个浮点数。
            // The centers of two adjacent columns may encode to the same float.
            boolean alongX = pull.getXOffset() != 0;
            double side = alongX ? this.z : this.x;
            if (this.isRetractingPost(base, pull, travel)
                    || (float) (side - 0.5) == side && this.isRetractingPost(alongX ? base.north() : base.west(), pull, travel)) {
                this.handleStationaryInput();
                return true;
            }
        }
        return false;
    }

    private boolean isRetractingPost(Vector3 base, BlockFace pull, double travel) {
        BlockFace face = pull.getOpposite();
        if (!this.isPistonStarting(base.getSide(face, 2), pull, true)) return false;
        Block block = level.getBlock(base.getFloorX(), base.getFloorY(), base.getFloorZ(), false);
        if (!(this.blockView.forCollision(block) instanceof BlockPistonSticky piston) || piston.getBlockFace() != face) return false;
        Vector3 front = base.getSide(face);
        Block head = level.getBlock(front.getFloorX(), front.getFloorY(), front.getFloorZ(), false);
        return this.blockView.forCollision(head) instanceof BlockPistonExtension moving
                && this.touchesPulledPost(moving.getCollisionBoundingBox(), pull, travel);
    }

    private boolean touchesPulledPost(@Nullable AxisAlignedBB post, BlockFace pull, double travel) {
        if (post == null || post.getMaxY() <= this.y) return false;
        boolean alongX = pull.getXOffset() != 0;
        double side = alongX ? this.z : this.x;
        double min = alongX ? post.getMinZ() : post.getMinX();
        double max = alongX ? post.getMaxZ() : post.getMaxX();
        double radius = 0.3 * this.getScale();
        if ((side + radius <= min || side - radius >= max) && side != (float) ((min + max) * 0.5)) return false;
        double edge = switch (pull) {
            case EAST -> post.getMaxX();
            case WEST -> post.getMinX();
            case SOUTH -> post.getMaxZ();
            case NORTH -> post.getMinZ();
            default -> throw new IllegalArgumentException("Horizontal pull required");
        };
        double position = alongX ? this.x : this.z;
        int sign = pull.getXOffset() + pull.getZOffset();
        double gap = (position - edge) * sign;
        // 先分别舍入两个接触点。跨浮点精度边界时，它们之间未必相差整整一格。
        // Round both contacts separately. Across a precision boundary they may not be exactly a block apart.
        double contact = edge + sign * radius;
        if (gap > 0.5 || (gap < radius - PISTON_CONTACT_EPSILON && position != (float) contact)) return false;
        return travel == 0 || Math.abs(position + sign * travel - (float) (contact + sign)) <= PISTON_CONTACT_EPSILON;
    }

    @Nullable
    private BlockPistonSticky pulledOntoBase(Vector3 from) {
        // 两次推移可先于客户端反馈。只保护沿活塞方向恰好被拉到底座顶面的玩家。
        // Two pushes can precede client feedback. Only guard a full pull from the head onto the same base.
        if (from.y != this.y || this.y - getFloorY() > PISTON_CONTACT_EPSILON
                || Math.abs(from.distanceSquared(this) - 1) > PISTON_CONTACT_EPSILON || !this.checksMovementCollision()) return null;
        // 恰好压在方块边界时，沿拉力方向取底座所在格。
        // On an exact cell boundary, sample toward the base.
        int x = NukkitMath.floorDouble(this.x + (this.x - from.x) * PISTON_CONTACT_EPSILON);
        int z = NukkitMath.floorDouble(this.z + (this.z - from.z) * PISTON_CONTACT_EPSILON);
        Block support = level.getBlock(x, getFloorY() - 1, z, false);
        if (!(this.blockView.forCollision(support) instanceof BlockPistonSticky base)) return null;
        BlockFace face = base.getBlockFace();
        if (face.getYOffset() != 0 || Math.abs(this.x + face.getXOffset() - from.x) > 1.0E-6
                || Math.abs(this.z + face.getZOffset() - from.z) > 1.0E-6) return null;
        return base;
    }

    private boolean canLandAtBaseFace(BlockPistonSticky base, Vector3 target) {
        if (this.getScale() != 1 || target.getFloorY() != base.getFloorY()) return false;
        BlockFace face = base.getBlockFace();
        double x = face.getXOffset() == 0 ? this.x : base.x + 0.5 + face.getXOffset() * 0.8;
        double z = face.getZOffset() == 0 ? this.z : base.z + 0.5 + face.getZOffset() * 0.8;
        if (!matchesPistonContact(target.x, x) || !matchesPistonContact(target.z, z)
                || !this.hasFootSupport(new Vector3(target.x, base.y, target.z))) return false;

        // 客户端可能先落地，细柱随后在身边恢复。贴住底座下落时只允许这一根柱子重叠。
        // The client can land before the post returns. A descent flush with the base may overlap only that post.
        AxisAlignedBB path = playerContactBox(this.clientBody(), target.x, target.z);
        path.offset(target.x - this.x, 0, target.z - this.z);
        path.setMinY(base.y + PISTON_CONTACT_EPSILON);
        List<Block> contacts = CollisionHelper.getCollisionBlocks(this.level, path, this, false, true,
                block -> blocksPlayerContact(block, path));
        if (contacts.size() != 1) return false;
        Block post = contacts.get(0);
        return post.y == base.y && post.x == base.x + face.getXOffset() && post.z == base.z + face.getZOffset()
                && (post instanceof BlockFence || post instanceof BlockWall && post.getId() != Block.BORDER_BLOCK);
    }

    private boolean isPistonFall(double drop, int frames) {
        // 回拉开始前可能合并了整格下落，正常重力下第 5 帧触及底面。
        // A full block of falling can be batched before the first pull. Normal gravity reaches the floor on frame five.
        double speed = 0;
        double distance = 0;
        for (int i = 0; i < frames; i++) {
            speed = (speed + this.getGravity()) * (1 - this.getDrag());
            distance += speed;
            if (Math.abs(drop - Math.min(distance, 1)) <= PISTON_CONTACT_EPSILON) return true;
        }
        return false;
    }

    private boolean holdPistonTop(Vector3 from, Vector3 target, BlockPistonSticky base) {
        // 宽柱可能让客户端在原处多下落一帧，再短暂报到底座内。不能将水平位移计作超速。
        // A wide post may add a second falling frame before the client briefly reports inside the base.
        double drop = this.y - target.y;
        if (target.x == from.x && target.z == from.z) {
            if (drop > PISTON_CONTACT_EPSILON && !this.isPistonFall(drop, 2)) return false;
        } else if (target.x < base.x || target.x > base.x + 1 || target.z < base.z || target.z > base.z + 1
                || target.getFloorY() != base.getFloorY() || drop <= PISTON_CONTACT_EPSILON) {
            return false;
        }
        if (drop <= this.getStepHeight()) {
            this.handleStationaryInput();
        } else {
            this.revertMovement(this.getLocation());
            this.nextPistonResetTick = this.server.getTick();
        }
        return true;
    }

    private boolean overlapsPistonBase(Vector3 target) {
        if (target.y > this.y || !this.checksMovementCollision()) return false;
        // 回拉时客户端可能先报底座内部的坐标，下一帧才站到顶面。踏步容差不能把这一帧当成水平超速。
        // A pull can place the feet inside the base one frame before stepping up. Do not charge the blocked step as speed.
        AxisAlignedBB feet = playerContactBox(this.clientBody(), target.x, target.z);
        feet.offset(target.x - this.x, target.y - this.y, target.z - this.z);
        feet.setMaxY(target.y + this.getStepHeight());
        return !CollisionHelper.getCollisionBlocks(this.level, feet, this, true, true,
                block -> block instanceof BlockPistonBase && blocksPlayerContact(block, feet)).isEmpty();
    }

    private boolean canExitMovingBlock(Vector3 origin, Vector3 target) {
        double dx = target.x - origin.x;
        double dz = target.z - origin.z;
        if (target.y > origin.y) return false;
        boolean alongX;
        if (origin == this) {
            if (dx == 0 || dz == 0 || dx * dx + dz * dz <= 1 || !this.isPistonEjection(target, false)) return false;
            alongX = Math.abs(dx) > Math.abs(dz);
        } else {
            // 斜向挤出的两段贴面坐标分别舍入，合起来可能超出单帧的距离和速度上限。
            // Independently rounded contacts can exceed both the distance and speed limits in one frame.
            if (this.lastCarriedDirection == null || this.lastCarriedDirection.getYOffset() != 0
                    || this.server.getTick() - this.lastPistonPushTick > IMPULSE_LATENCY_TICKS
                    || target.distanceSquared(origin) <= 1.0E-8 || target.distanceSquared(this) > 9) return false;
            if (this.exitsRestoredComposter(origin, target)) return true;
            alongX = this.lastCarriedDirection.getXOffset() != 0;
            if (!this.followsCarriedBlock(origin, target, alongX)) return false;
        }

        // 客户端可能先侧移再往底座方向移动，直线会切过底座。两段都不能穿过新障碍。
        // The client can exit sideways before travelling toward the base. Check both legs around the corner.
        double sx = alongX ? 0 : dx;
        double sz = alongX ? dz : 0;
        double dy = target.y - origin.y;
        AxisAlignedBB body = playerContactBox(this.clientBody(), target.x, target.z)
                .offset(origin.x - this.x, 0, origin.z - this.z);
        if (this.collidesWithSolid(body.addCoord(sx, dy, sz), body)) return false;
        body.offset(sx, dy, sz);
        return !this.collidesWithSolid(body.addCoord(dx - sx, 0, dz - sz), null);
    }

    private boolean followsCarriedBlock(Vector3 origin, Vector3 target, boolean alongX) {
        BlockFace direction = this.lastCarriedDirection;
        if (origin.y != this.y || target.y < origin.getFloorY() || (alongX ? origin.z != this.z : origin.x != this.x)) return false;
        if (origin.y - target.y > 0.5 && (target.y - origin.getFloorY() > PISTON_CONTACT_EPSILON
                || !this.hasFootSupport(target))) return false;
        double shift = (this.x - origin.x) * direction.getXOffset() + (this.z - origin.z) * direction.getZOffset();
        if (shift != 0.5 && shift != 1) return false;

        Vector3 dest = origin.floor().getSide(direction);
        double edge = 0.5 + 0.3 * this.getScale();
        double axis = alongX ? target.x : target.z;
        double other = alongX ? target.z : target.x;
        double center = (alongX ? dest.x : dest.z) + 0.5;
        double across = (alongX ? dest.z : dest.x) + 0.5;
        int sign = direction.getXOffset() + direction.getZOffset();
        boolean side = matchesPistonContact(other, across + Math.copySign(edge, other - across));
        // 活塞头占据原方块时，客户端可能已从门板侧边迈出并下落。
        // The client may step off the side of a panel as the extending head takes its place.
        if (side && axis == (alongX ? origin.x : origin.z) && target.y < origin.y
                && this.stepsOffPistonHead(origin, target, shift)) return true;
        boolean corner = side && matchesPistonContact(axis, center + sign * edge);
        // 方块恢复前，客户端也可能从原方块侧边或背面离开。
        // Before restoration the client may also exit along the side or back of the original block.
        boolean near = side && (matchesPistonContact(axis, center + sign * (edge - 1))
                || axis == (alongX ? origin.x : origin.z));
        boolean back = matchesPistonContact(axis, center - sign * (1 + edge))
                && other == (alongX ? origin.z : origin.x);
        if (!corner && !near && !back) return false;
        if (!(level.getBlockEntityIfLoaded(dest.getSide(direction)) instanceof BlockEntityPistonArm arm)
                || arm.extending || arm.facing != direction.getOpposite() || shift != 1 - arm.progress) return false;
        Block block = level.getBlock(dest.getFloorX(), dest.getFloorY(), dest.getFloorZ(), false);
        Block visible = this.blockView.forCollision(block);
        if (visible instanceof BlockComposter bin) {
            return arm.state == 0 && arm.lastProgress == 0 && shift == 1
                    && Math.abs(bin.y + bin.getInteriorFloorHeight() - origin.y) < PISTON_CONTACT_EPSILON
                    && this.hasFootSupport(this);
        }
        if (!corner || arm.state != 3 || !arm.attachedBlocks.contains(origin.asBlockVector3())
                || !(visible instanceof BlockPistonExtension)
                || !(level.getBlockEntityIfLoaded(dest) instanceof BlockEntityMovingBlock actor)) return false;
        AxisAlignedBB feet = this.clientFeet(origin).offset(direction.getXOffset(), 0, direction.getZOffset());
        return actor.supportsRider(this.blockView, feet);
    }

    private boolean stepsOffPistonHead(Vector3 origin, Vector3 target, double shift) {
        BlockFace direction = this.lastCarriedDirection;
        Vector3 base = origin.floor().getSide(direction.getOpposite());
        if (!(level.getBlockEntityIfLoaded(base) instanceof BlockEntityPistonArm arm)
                || !arm.extending || arm.facing != direction || arm.progress != shift
                || arm.state != 1 && arm.state != 2) return false;
        Block block = level.getBlock(origin.getFloorX(), origin.getFloorY(), origin.getFloorZ(), false);
        return this.blockView.forCollision(block) instanceof BlockPistonHead head && head.getBlockFace() == direction
                && head.collidesWithBB(this.clientBody().offset(origin.x - this.x, 0, origin.z - this.z))
                && (this.isPistonFall(origin.y - target.y, 3) || this.hasFootSupport(target));
    }

    // 重发恢复方块内部的坐标会使客户端不断被拉回。只在原列验证并结算真实表面。
    // Resending a position inside a restored block can loop. Resolve only a verified surface in the original column.
    private Vector3 restoredPullSurface(Vector3 target, int age) {
        double top = getFloorY() + 1;
        if (!this.checksMovementCollision() || this.getScale() != 1 || !this.isPistonFall(top - this.y, 4)
                || !this.isPistonFall(top - target.y, 5)) return null;
        Block block = this.restoredBlockAlongPull(target);
        if (block == null) return null;

        AxisAlignedBB body = playerContactBox(this.clientBody(), this.x, this.z);
        if (block instanceof BlockFence || block instanceof BlockWall && block.getId() != Block.BORDER_BLOCK) {
            if (age < FLIGHT_SAMPLE_GAP_TICKS
                    || age == FLIGHT_SAMPLE_GAP_TICKS && target.y <= getFloorY() + PISTON_CONTACT_EPSILON) return null;
            if (target.x == this.x && target.z == this.z && !this.isMovementBlocked(target)) return null;
            AxisAlignedBB path = body.addCoord(target.x - this.x, 0, target.z - this.z);
            if (!block.collidesWithBB(path)) return null;
            Vector3 floor = new Vector3(this.x, getFloorY(), this.z);
            return this.canLandBesidePiston(floor) ? floor : null;
        }

        if (!blocksPlayerContact(block, body)) return null;
        List<AxisAlignedBB> shapes = new ArrayList<>();
        block.addCollisionBoxesToList(body, shapes);
        if (shapes.size() != 1) return null;
        AxisAlignedBB box = shapes.get(0);
        if (box.getMinY() != block.y || box.getMaxY() != top || box.getMaxX() - box.getMinX() != 1
                || box.getMaxZ() - box.getMinZ() != 1) return null;
        body.offset(0, top - this.y, 0);
        return this.collidesWithSolid(body, null) ? null : new Vector3(this.x, top, this.z);
    }

    private Block restoredBlockAlongPull(Vector3 target) {
        for (BlockFace direction : BlockFace.Plane.HORIZONTAL) {
            int dx = direction.getXOffset();
            int dz = direction.getZOffset();
            if (dx == 0 && target.x != this.x || dz == 0 && target.z != this.z) continue;
            double travel = dx * (target.x - this.x) + dz * (target.z - this.z);
            if (travel < 0 || travel > 1.5) continue;
            int x = NukkitMath.floorDouble(this.x + dx * 1.5);
            int z = NukkitMath.floorDouble(this.z + dz * 1.5);
            double edge = (dx == 0 ? z : x) + 0.5 - (dx + dz) * 1.5;
            double position = dx == 0 ? this.z : this.x;
            double limit = edge + (dx + dz) * MOVEMENT_COLLISION_TOLERANCE;
            if (Math.abs(position - edge) > MOVEMENT_COLLISION_TOLERANCE && !matchesPistonContact(position, limit)) continue;
            Block block = level.getBlock(x, getFloorY(), z, false);
            if (!(this.blockView.forCollision(block) instanceof BlockPistonSticky base)
                    || base.getBlockFace() != direction.getOpposite()) continue;
            return this.blockView.forCollision(level.getBlock(x - dx, getFloorY(), z - dz, false));
        }
        return null;
    }

    private Vector3 pistonOverlapLanding(Vector3 target) {
        Vector3 landing = new Vector3(this.x, target.y, this.z);
        if ((target.x == this.x && target.z == this.z) || !this.canLandBesidePiston(landing)) {
            return this.restoredComposterFloor(target);
        }
        return landing;
    }

    private void correctPistonOverlap(@Nullable Vector3 landing) {
        if (landing != null) {
            this.setComponents(landing);
            this.recalculateBoundingBox(false);
            this.updateMovementGround();
        }
        this.revertMovement(this.getLocation());
        // 客户端分帧插值到安全落点，旧坐标不能每帧触发重发。
        // The client interpolates to the safe landing. Do not resend the reset on each intermediate frame.
        if (landing != null) this.nextPistonResetTick = this.server.getTick() + FLIGHT_SAMPLE_GAP_TICKS;
    }

    private boolean exitsRestoredComposter(Vector3 from, Vector3 target) {
        // 两次推移后，客户端可能在桶壁恢复时才报出落点。必须核实脚下的桶和刚完成的推移。
        // A landing can arrive after the rim reappears. Check the bin underfoot and the completed push.
        if (this.getScale() != 1 || this.y != from.y || this.y <= target.y || this.y - target.y > this.getStepHeight()
                || Math.abs(target.y - getFloorY()) > PISTON_CONTACT_EPSILON) return false;
        int dx = this.lastCarriedDirection.getXOffset();
        int dz = this.lastCarriedDirection.getZOffset();
        if (this.x != from.x + dx || this.z != from.z + dz) return false;
        Block block = level.getBlock(getFloorX(), getFloorY(), getFloorZ(), false);
        if (!(this.blockView.forCollision(block) instanceof BlockComposter bin)
                || Math.abs(this.y - bin.y - bin.getInteriorFloorHeight()) > PISTON_CONTACT_EPSILON) return false;
        Block source = level.getBlock(getFloorX() - 2 * dx, getFloorY(), getFloorZ() - 2 * dz, false);
        if (!(this.blockView.forCollision(source) instanceof BlockPistonBase base)
                || base.getBlockFace() != this.lastCarriedDirection
                || !(level.getBlockEntityIfLoaded(base) instanceof BlockEntityPistonArm arm)
                || !arm.extending || arm.state != 2 || arm.facing != base.getBlockFace()
                || arm.progress != 1 || arm.lastProgress != 1 || !this.hasFootSupport(target)) return false;
        boolean sideways = dx == 0 ? this.x != target.x : this.z != target.z;
        Block occupied;
        Vector3 start;
        if (sideways) {
            // 侧移从推移前的位置开始。只能从活塞杆旁离开，不能穿过头部或底座。
            // Side exits start before the push. Allow leaving the shaft, never crossing the plate or base.
            if (from.distanceSquared(target) > 1 || (dx == 0 ? target.getFloorZ() != from.getFloorZ()
                    : target.getFloorX() != from.getFloorX())) return false;
            Block original = level.getBlock(from.getFloorX(), from.getFloorY(), from.getFloorZ(), false);
            if (!(this.blockView.forCollision(original) instanceof BlockPistonHead head)
                    || head.getBlockFace() != this.lastCarriedDirection) return false;
            occupied = head;
            start = from;
        } else {
            if (this.x != bin.x + 0.5 || this.z != bin.z + 0.5) return false;
            double position = dx == 0 ? target.z : target.x;
            double center = dx == 0 ? this.z : this.x;
            int sign = dx + dz;
            if (position != center + sign && !matchesPistonContact(position, center + 0.8 * sign)) return false;
            occupied = bin;
            start = this;
        }

        AxisAlignedBB body = playerContactBox(this.clientBody(), target.x, target.z)
                .offset(start.x - this.x, 0, start.z - this.z);
        if (sideways && !occupied.collidesWithBB(body)) return false;
        Vector3 travel = target.subtract(start);
        if (occupied.collidesWithBB(body.getOffsetBoundingBox(travel.x, travel.y, travel.z))) return false;
        AxisAlignedBB path = body.addCoord(travel.x, travel.y, travel.z);
        return CollisionHelper.getCollisionBlocks(this.level, path, this, true, true,
                hit -> !hit.equals(occupied) && blocksPlayerContact(hit, path)).isEmpty();
    }

    private Vector3 restoredComposterFloor(Vector3 target) {
        if (!this.checksMovementCollision()) return null;
        Block block = level.getBlock(getFloorX(), getFloorY(), getFloorZ(), false);
        if (!(this.blockView.forCollision(block) instanceof BlockComposter bin)) return null;
        Vector3 floor = bin.add(0.5, bin.getInteriorFloorHeight(), 0.5);
        double rise = floor.y - this.y;
        if (rise < -1.0E-4 || rise > this.getStepHeight()) return null;
        AxisAlignedBB body = playerContactBox(this.clientBody(), floor.x, floor.z);
        // 脚底已到桶底高度时，收回的桶壁仍可能与玩家重叠。不要把玩家纠正回桶壁内。
        // The restored rim can overlap a player already at floor height. Do not send them back into the rim.
        if (rise <= 0 && !bin.collidesWithBB(body)) {
            if (target.y >= floor.y - 1.0E-4) return null;
            floor.setComponents(this.x, floor.y, this.z);
        }
        if (!this.hasFootSupport(floor)) return null;
        body.offset(floor.x - this.x, rise, floor.z - this.z);
        return this.collidesWithSolid(body, null) ? null : floor;
    }

    private boolean wasFallingAtPistonPush() {
        return this.inAirTicks > 0 && this.lastFlightSampleTick >= this.lastPistonPushTick - 1;
    }

    private boolean continuesPistonFall(double current, double position) {
        if (this.wasFallingAtPistonPush() || this.x != this.lastX || this.z != this.lastZ) return true;
        // 没有下落样本或实际推移时，贴面只能补偿碰撞箱宽差及其浮点舍入。
        // Without a fall sample or actual push, accept only the width adjustment and its float rounding.
        double offset = (0.6 - this.getWidth()) * this.getScale() / 2;
        return Math.abs(position - current) <= offset + PISTON_CONTACT_EPSILON
                || position == (float) (current + Math.copySign(offset, position - current));
    }

    private boolean canLandBesidePiston(Vector3 target) {
        // 已落地的输入经浮点往返后可能相差不到万分之一格。
        // A grounded input can differ by less than 1e-4 after a float round trip.
        if (target.y >= this.y && target.distanceSquared(this) > 1.0E-8) return false;
        // 柱子恢复时可能漏掉前两帧，较大的落差必须符合起始下落或已有的空中样本。
        // The restored post can hide the first two frames. Larger drops need that initial fall or a recent airborne sample.
        if (this.y - target.y > this.getStepHeight() && !this.isPistonFall(getFloorY() + 1 - this.y, 2)
                && !this.wasFallingAtPistonPush()) return false;
        boolean straight = Math.abs(target.x - this.x) <= 1.0E-6 && Math.abs(target.z - this.z) <= 1.0E-6
                && (this.y - target.y <= this.getStepHeight()
                    || target.getFloorY() == getFloorY() && !this.overlapsPistonBase(target));
        if (!straight && !this.alignsWithPistonBase(target)) return false;
        boolean supported = this.hasFootSupport(target);
        if (!supported) {
            // 柱子恢复时，玩家可能已经在柱内下落。只接受从顶部到台阶高度内的重力轨迹。
            // The post can return around a falling player. Follow gravity from the top to within one step of the floor.
            double top = getFloorY() + 1;
            if (target.getFloorY() != getFloorY() || !this.isPistonFall(top - this.y, 2)
                    || !this.isPistonFall(top - target.y, 3)
                    || !this.hasFootSupport(new Vector3(target.x, getFloorY(), target.z))) return false;
        }

        // 收回的细柱可能与玩家重叠。只能落到裸露地面，不能进入新碰撞面或穿过整块。
        // A retracted post may overlap the player. Land on exposed ground without crossing a new face.
        AxisAlignedBB path = playerContactBox(this.boundingBox, target.x, target.z);
        // 玩家原先已陷入底座时，沿脱离后的垂直路径检查，避免底座本身挡住出口。
        // When already embedded, test the vertical path at contact so the base itself cannot block escape.
        if (!straight && this.overlapsPistonBase(this) && !this.overlapsPistonBase(target)) {
            path.offset(target.x - this.x, 0, target.z - this.z);
        } else {
            path = path.addCoord(target.x - this.x, 0, target.z - this.z);
        }
        path.setMinY(target.y + PISTON_CONTACT_EPSILON);
        // 第一帧下落后柱顶可能只比脚高 0.58 格，检查范围不应要求柱子高于其实际顶面。
        // After the first falling frame a post can be only 0.58 blocks above the feet. Stop at its actual top.
        path.setMaxY(Math.min(this.y + this.getStepHeight(), getFloorY() + 1.5));
        List<AxisAlignedBB> contacts = CollisionHelper.getCollisionCubes(this.level, this, path);
        for (AxisAlignedBB shape : contacts) {
            if (!shape.intersectsWith(this.boundingBox) || shape.getMinY() > path.getMinY() || shape.getMaxY() < path.getMaxY()
                    || shape.getMaxX() - shape.getMinX() >= 1 && shape.getMaxZ() - shape.getMinZ() >= 1) return false;
        }
        // 客户端先报到底座内时，柱子可能尚未恢复。只沿原列结算已到达的地面。
        // An inside-base report may precede the post. Settle only a clear vertical descent in the original column.
        return !contacts.isEmpty() || straight && supported && !this.isMovementBlocked(target);
    }

    // 收回时可以退出与底座的浅重叠。超出宽差的横移本身不能证明下落。
    // Retraction can clear a shallow overlap. A sideways step beyond the width difference cannot establish a fall.
    private boolean alignsWithPistonBase(Vector3 target) {
        if (target.getFloorY() != this.getFloorY() || this.getScale() != 1) return false;
        for (BlockFace face : BlockFace.Plane.HORIZONTAL) {
            int dx = face.getXOffset();
            int dz = face.getZOffset();
            if (dx == 0 && target.x != this.x || dz == 0 && target.z != this.z) continue;
            double center = (dx == 0 ? getFloorZ() : getFloorX()) + 0.5;
            int sign = dx + dz;
            double position = dx == 0 ? target.z : target.x;
            double current = dx == 0 ? this.z : this.x;
            if (!matchesPistonContact(position, center + 0.2 * sign) || (current - center) * sign < 0) continue;
            // 浮点舍入可能超过允许的嵌入深度，须从真实贴面计算上限。
            // Measure penetration from the physical face. Wire rounding alone can exceed the limit.
            double limit = center + (0.2 + MOVEMENT_COLLISION_TOLERANCE) * sign;
            if ((current - limit) * sign > 0) continue;
            if (target.y <= getFloorY() + PISTON_CONTACT_EPSILON && !this.continuesPistonFall(current, position)) continue;
            Block block = level.getBlock(getFloorX() + dx, getFloorY(), getFloorZ() + dz, false);
            return this.blockView.forCollision(block) instanceof BlockPistonSticky base && base.getBlockFace() == face.getOpposite();
        }
        return false;
    }

    private boolean canExitPistonSideways(Vector3 from, Vector3 target) {
        if (from.y != this.y || from.y != target.y) return false;
        boolean sideways = this.x != from.x && target.x == from.x || this.z != from.z && target.z == from.z;
        if (!sideways) return false;

        // 客户端可能从原位置向侧面挤出。两端各自的落点之间的斜线会穿过新推入的方块。
        // A client may exit sideways from its original position. The chord between the two exits cuts through the block.
        AxisAlignedBB start = playerContactBox(this.boundingBox, target.x, target.z)
                .offset(from.x - this.x, 0, from.z - this.z);
        double dx = target.x - from.x;
        double dz = target.z - from.z;
        return this.blocksBothPoses(start.clone(), from.y, null)
                && !this.collidesWithSolid(start.getOffsetBoundingBox(dx, 0, dz), null)
                && !this.collidesWithSolid(start.addCoord(dx, 0, dz), start);
    }

    private void handleBlockedMovement(Location from, Vector3 target, int tickDiff) {
        int tick = this.server.getTick();
        if (this.movementBlockedSinceTick < 0) this.movementBlockedSinceTick = tick;
        int held = tick - this.movementBlockedSinceTick;
        Vector3 delta = target.subtract(this);
        // 等待补发的地面时服务端坐标未变，水平距离包含受阻期间的多刻移动。
        // The held position stays fixed while the floor update is in flight, so travel spans multiple ticks.
        boolean landing = this.onGround && delta.y < -MOVEMENT_COLLISION_TOLERANCE;
        if (landing) {
            tickDiff = Math.max(tickDiff, Math.min(held + 1, HORIZONTAL_CATCH_UP_TICKS));
        }
        double distanceSquared = delta.lengthSquared();
        boolean stuck = distanceSquared > MOVEMENT_DESYNC_STUCK_SQUARED && held >= MOVEMENT_DESYNC_TICKS;
        boolean fast = delta.horizontalDistanceSquared() > MAXIMUM_SPEED * (double) tickDiff * tickDiff && this.checksHorizontalSpeed();
        if (fast || stuck || distanceSquared > MOVEMENT_DESYNC_LIMIT_SQUARED) {
            this.movementBlockedSinceTick = -1;
            from.setComponents(this.x, this.y, this.z);
            Location correction = this.liftOntoSupport(from);
            // 补发地面后仍卡住时，只修正服务端自身的脚底重叠，绝不采纳受阻的坐标。
            // If the floor refresh did not free the player, lift our own overlapping feet without accepting the blocked move.
            boolean lift = landing && stuck && distanceSquared <= 1 && correction.y > this.y;
            if (lift || this.shouldRevertInvalidMove()) {
                this.updateMovementGround();
                this.firstMove = false;
                this.revertMovement(correction);
                return;
            }
        }
        this.groundBlockedMovement(target);
        this.handleStationaryInput();
    }

    private boolean shouldRevertInvalidMove() {
        PlayerInvalidMoveEvent event = new PlayerInvalidMoveEvent(this, true);
        this.server.getPluginManager().callEvent(event);
        return !event.isCancelled() && event.isRevert();
    }

    protected void handleMovement(Vector3 clientPos, int tickDiff) {
        boolean jumpInput = this.consumeJumpInput(tickDiff);
        if (!this.isAlive() || !this.spawned || this.teleportPosition != null || this.isSleeping()) return;

        if (!this.isSpectator() && !this.isCreative()
                && clientPos.distanceSquared(this.temporalVector.setComponents(this.lastX, this.lastY, this.lastZ)) > 1.0) {
            this.level.setDirtyNearby(this);
        }

        long now = this.pendingInputTime == 0 ? this.movementTimeNanos() : this.pendingInputTime;
        double gap = this.lastHorizontalTime == 0 ? tickDiff
                : Math.max(this.server.getTick() - this.lastHorizontalTick, (now - this.lastHorizontalTime) / 50_000_000d);
        double distanceSquared = clientPos.distanceSquared(this);
        if (distanceSquared == 0) {
            if (this.inAirTicks > 0 && this.hasJumpSupport(clientPos, gap)) this.recordTakeoff(0, 0);
            this.lastPistonPushTick = -1;
            this.movementBlockedSinceTick = -1;
            this.handleStationaryInput();
            return;
        }

        double tickDiffSq = (double) tickDiff * tickDiff;
        Location from = new Location(this.lastX, this.lastY, this.lastZ, this.lastYaw, this.lastPitch, this.level);
        if (!this.canProcessMovement(clientPos, distanceSquared, tickDiffSq)) {
            this.revertMovement(from);
            return;
        }

        Vector3 corrected = this.correctDeniedCreativeBreakMovement(clientPos);
        Vector3 landing = this.clipCollapsedMovement(corrected);
        boolean fall = this.shouldSyncClippedFall(landing, corrected);
        if (landing != corrected && this.onGround && landing.x == this.x && landing.z == this.z
                && Math.abs(landing.y - this.y) <= 1.0E-4) {
            this.holdCollapsedFall(corrected, fall);
            return;
        }
        if (this.holdStartingPull(landing)) return;
        Vector3 target = this.resolveWallContact(landing);
        boolean ejected = this.lastPistonPushTick >= 0 && this.canExitMovingBlock(from, target);
        if (!ejected && this.handleMovementCollision(from, target, tickDiff)) return;
        double dy = target.y - this.y;
        double dx = target.x - this.x, dz = target.z - this.z;
        double horizontalSquared = dx * dx + dz * dz;
        gap = this.accountForBatchDelay(target, gap);
        double excess = this.horizontalTravelExcess(target, gap);
        if (excess > HORIZONTAL_BURST && !ejected && !this.isPistonEjection(target, false) && this.shouldRevertInvalidMove()) {
            this.revertExcessMovement(from, excess, distanceSquared);
            return;
        }

        Vector3 origin = this.pendingLanding == null ? this : this.pendingLanding;
        double rise = target.y - origin.y;
        double boostSpeed = rise > 1.0E-4 && this.effectAscentVelocity == 0 ? this.launchSpeedLimit(origin) : 0;
        boolean takeoff = boostSpeed > 0 || jumpInput && rise > 1.0E-4 && this.hasFootSupport(origin)
                || (jumpInput || this.inAirTicks > 0) && this.hasJumpSupport(target, gap);
        boolean jumping = jumpInput && this.onGround && this.pendingMovementSteps == 1 && dy >= -1.0E-4;
        int pushTick = this.pistonFallTick(from, target, horizontalSquared);
        boolean accepted = this.applyClientMovement(target, tickDiffSq, excess > HORIZONTAL_BURST);
        // 起跳与上台阶同时发生时，客户端在下一帧才着地。
        // A jump onto a step stays airborne until the following frame.
        if (accepted && jumping && this.onGround) {
            this.onGround = false;
            this.isCollided = false;
        }
        Location to = this.getLocation();
        if (!accepted || !this.publishMovement(from, to)) {
            // 受阻时 fastMove 保留了推移后的位置。回到原处可能落入已恢复的方块。
            // A blocked fastMove keeps the pushed position. The original point may now contain a restored block.
            this.revertMovement(!accepted && this.lastPistonPushTick >= 0 ? to : from);
            return;
        }

        this.recordHorizontalSample(now, excess);
        boolean contact = landing.x != corrected.x || landing.z != corrected.z || this.shouldSyncWallContact(landing, target, dy);
        this.syncMovementPosition(clientPos.y, corrected.y, contact || fall);
        this.recordMovementSample(from, to, tickDiff);
        if (takeoff) this.recordTakeoff(Math.max(0, rise), boostSpeed);
        this.finishMovement(horizontalSquared, dy, jumpInput && takeoff);
        if (!this.onGround) this.lastPistonPushTick = pushTick;
    }

    private boolean shouldSyncWallContact(Vector3 landing, Vector3 target, double dy) {
        if (target == landing) return false;
        if (target.y > landing.y) return true;
        // 收回时客户端可能落到底座内。及时同步明显的偏差，但不能因贴墙舍入打断移动。
        // A pull can end inside the base on the client. Correct a substantial overlap without interrupting wall slides.
        return this.lastPistonPushTick >= 0 && this.onGround && dy < 0
                && landing.distanceSquared(target) > MOVEMENT_COLLISION_TOLERANCE * MOVEMENT_COLLISION_TOLERANCE
                && this.overlapsPistonBase(landing);
    }

    private void revertExcessMovement(Location from, double excess, double distanceSquared) {
        log.debug("{}: rejected movement, excess={}, distanceSquared={}", this.username, excess, distanceSquared);
        // 首次移动前 lastXYZ 可能还未初始化，回到当前服务端坐标。
        // Before the first accepted move lastXYZ may be unseeded. Use the authoritative position.
        from.setComponents(this.x, this.y, this.z);
        this.firstMove = false;
        this.revertMovement(from);
    }

    private int pistonFallTick(Vector3 from, Vector3 target, double shift) {
        int tick = this.lastPistonPushTick;
        if (tick < 0 || target.y >= this.y) return -1;
        int age = this.server.getTick() - tick;
        if (age >= FLIGHT_SAMPLE_GAP_TICKS) return -1;

        // 客户端可能先贴住底座，柱子随后才在身边恢复。沿推力轴的正常下落不续期。
        // The client may reach the base before the post returns around it. Keep the deadline for a fall along the push axis.
        double offset = (0.6 - this.getWidth()) * this.getScale() / 2 + PISTON_CONTACT_EPSILON;
        if (age < IMPULSE_LATENCY_TICKS && shift <= offset * offset) return tick;
        if (shift > 1 || target.x != this.x && target.z != this.z) return -1;
        double top = getFloorY() + 1;
        boolean alongX = target.x != this.x;
        if (this.isPistonFall(top - this.y, 2) && this.isPistonFall(top - target.y, 4)
                && this.continuesPistonFall(alongX ? this.x : this.z, alongX ? target.x : target.z)) return tick;
        if (age >= IMPULSE_LATENCY_TICKS || this.y != from.y || this.x != from.x && this.z != from.z
                || Math.abs(this.distanceSquared(from) - 0.25) > 1.0E-6) return -1;
        double start = this.x == from.x ? from.z : from.x;
        double end = this.x == from.x ? target.z : target.x;
        // 在远处，容差对应的贴面坐标也会被舍入。
        // At distance the contact limit itself rounds to a wire coordinate.
        double limit = Math.copySign(MOVEMENT_COLLISION_TOLERANCE, end - start);
        if (Math.abs(end - start) > MOVEMENT_COLLISION_TOLERANCE && end != (float) (start + limit)) return -1;
        // 半格推移后，首批输入可能已合并落地前的几帧。仍从原来的推移时刻计时。
        // The first batch after a half-step can include several falling frames. Preserve the original push deadline.
        return this.isPistonFall(this.y - target.y, 4) ? tick : -1;
    }

    private void finishMovement(double horizontalSquared, double dy, boolean jumped) {
        if (this.riding == null && this.inventory != null) {
            this.exhaustMovement(horizontalSquared, dy, jumped);
            this.handleEnchantmentInMove();
        }
        if (this.nextChunkOrderRun > 20) this.nextChunkOrderRun = 20;
        this.level.antiXrayOnBlockChange(this, this, 2);
        this.needSendRotation = false;
        this.resetClientMovement();
    }

    private void syncMovementPosition(double reported, double corrected, boolean clipped) {
        if (clipped) {
            // 等待旧落脚点的确认会撤销已经接受的沿墙移动。
            // Waiting for an old foothold's acknowledgement would undo accepted travel along the wall.
            this.sendPosition(this.getLocation(), MovePlayerPacket.MODE_RESET);
            this.forceMovement = null;
        } else if (corrected - reported > CREATIVE_BREAK_CORRECTION_TOLERANCE) {
            Location correction = this.getLocation().add(0, 0.00001, 0);
            this.sendPosition(correction, MovePlayerPacket.MODE_NORMAL);
            this.forceMovement = correction;
        } else {
            this.forceMovement = null;
        }
    }

    private boolean consumeJumpInput(int tickDiff) {
        // 旧版动作与坐标可相隔一刻，合包的跳跃动作可能等到下一次结算。
        // Legacy actions can precede a position by one tick. Batched jumps can wait until the next settlement.
        boolean jumpInput = this.pendingJumpTick != -1
                && this.server.getTick() - this.pendingJumpTick <= Math.max(1, Math.min(MAX_VERTICAL_STEPS, tickDiff));
        this.pendingJumpTick = -1;
        return jumpInput;
    }

    private boolean canProcessMovement(Vector3 target, double distanceSquared, double tickDiffSq) {
        double limit = this.movementSanityLimitSquared(225);
        if (distanceSquared / tickDiffSq > limit && !this.allowsLongMovement(target, this.pendingMovementSteps)) {
            log.debug("{}: distanceSquared={} > {}", this.username, distanceSquared, limit * tickDiffSq);
            return false;
        }
        if (this.chunk != null && this.chunk.isGenerated()) return true;
        BaseFullChunk chunk = this.level.getChunk(target.getChunkX(), target.getChunkZ(), false);
        if (chunk == null || !chunk.isGenerated()) {
            this.nextChunkOrderRun = 0;
            return false;
        }
        if (this.chunk != null) this.chunk.removeEntity(this);
        this.chunk = chunk;
        return true;
    }

    private boolean applyClientMovement(Vector3 target, double tickDiffSq, boolean speedApproved) {
        this.movementBlockedSinceTick = -1;
        double dy = target.y - this.y;
        this.fastMove(target.x - this.x, dy, target.z - this.z);

        double diffX = this.x - target.x;
        double diffZ = this.z - target.z;
        if (diffX != 0 || this.y != target.y || diffZ != 0) {
            // 同一次移动只发一次事件，保留插件对超速回拉的决定。
            // Preserve a plugin's speed decision instead of firing twice for the same move.
            double correction = (diffX * diffX + diffZ * diffZ) / tickDiffSq;
            if (!speedApproved && correction > MAXIMUM_SPEED && this.checksHorizontalSpeed() && this.shouldRevertInvalidMove()) {
                log.debug("{}: diffHSpeed={} > MAXIMUM_SPEED={}", this.username, correction, MAXIMUM_SPEED);
                return false;
            }
            this.setComponents(target);
            this.recalculateBoundingBox(false);
            this.checkChunks();
            this.updateMovementGround();
        } else {
            this.checkSwimmingState();
        }
        return true;
    }

    private void updateMovementGround() {
        if (!this.isSpectator()) {
            this.checkGroundState(0, 0, 0, 0, 0, 0);
        }
        this.updateFallState(this.onGround);
        this.checkSwimmingState();
    }

    private boolean publishMovement(Location from, Location to) {
        if (this.firstMove) {
            this.setLastLocation(to);
            this.firstMove = false;
            return true;
        }

        PlayerMoveEvent moveEvent = new PlayerMoveEvent(this, from, to);
        this.server.getPluginManager().callEvent(moveEvent);
        if (moveEvent.isCancelled()) return false;

        if (this.canBeDamagedBySweetBerryBush()) {
            this.attack(new EntityDamageEvent(this, DamageCause.CONTACT, 1));
            this.lastSweetBerryBushDamageTick = this.server.getTick();
        }
        this.setLastLocation(to);
        this.blocksAround = null;
        this.collisionBlocks = null;

        if (this.isGliding()) {
            this.tryEmitMovementVibration(VibrationType.ELYTRA_GLIDE);
        } else if (this.isSwimming()) {
            if (!this.isSneaking()) this.tryEmitMovementVibration(VibrationType.SWIM);
        } else if (this.isInsideOfWater() && !this.isSneaking()) {
            // Vanilla SWIM fires only for actual travel in water.
            if (from.distanceSquared(to) > 1.0E-8) this.tryEmitMovementVibration(VibrationType.SWIM);
        } else if (this.isOnGround() && !this.isSneaking()) {
            this.tryEmitMovementVibration(VibrationType.STEP);
        }

        if (!to.equals(moveEvent.getTo())) {
            this.teleport(moveEvent.getTo(), null);
        } else {
            this.addMovement(this.x, this.y, this.z, this.yaw, this.pitch, this.headYaw, this.legacyMovementViewers());
            this.broadcastMovement();
        }
        return true;
    }

    private void revertMovement(Location from) {
        this.movementBlockedSinceTick = -1;
        this.setComponents(from);
        this.recalculateBoundingBox(false);
        this.setLastLocation(from);
        this.needSendRotation = false;
        Location correction = from.add(0, 0.00001, 0);
        this.sendPosition(correction, MovePlayerPacket.MODE_NORMAL);
        this.forceMovement = correction;
        if (this.speed == null) this.speed = new Vector3();
        else this.speed.setComponents(0, 0, 0);
        this.resetClientMovement();
    }

    private void recordMovementSample(Location from, Location to, int tickDiff) {
        if (this.speed == null) this.speed = new Vector3();
        int size = this.pendingMovementPath == null ? 0 : this.pendingMovementPath.size();
        while (size > 0 && this.pendingMovementPath.get(size - 1).equals(to)) size--;
        Vector3 previous = size == 0 ? from : this.pendingMovementPath.get(size - 1);
        this.lastWholeStepAxes = wholeStepAxes(previous, to);
        this.lastStepDrop = previous.y - to.y;
        this.speed.setComponents(from.x - to.x, from.y - to.y, from.z - to.z);
        this.speedSampleTick = this.server.getTick();
        this.speedSampleTicks = Math.max(1, tickDiff);
    }

    private void recordTakeoff(double rise, double boostSpeed) {
        this.startAirTicks = Math.max(this.startAirTicks, this.inAirTicks + 5);
        // 客户端可能把首帧位移截到 16 格，但仍保留完整的起跳速度。
        // A client can clip the first step at 16 blocks without reducing its launch velocity.
        this.effectAscentVelocity = rise >= CLIPPED_JUMP_STEP - 1.0E-4 ? boostSpeed : Math.min(rise, boostSpeed);
        this.resetFlightCheck();
    }

    protected void handleEnchantmentInMove() {
        Item boots = this.inventory.getBootsFast();

        Enchantment frostWalker = boots.getEnchantment(Enchantment.ID_FROST_WALKER);
        int frostWalkerLevel = frostWalker == null ? 0 : frostWalker.getLevel();
        if (frostWalkerLevel > 0 && !this.isSpectator() && this.y >= this.level.getMinBlockY() && this.y <= this.level.getMaxBlockY()) {
            // Take the min before adding 2 so a malformed high level cannot overflow 2 + level negative
            int radius = 2 + Math.min(frostWalkerLevel, EnchantmentFrostWalker.MAX_FREEZE_RADIUS - 2);
            for (int coordX = this.getFloorX() - radius; coordX < this.getFloorX() + radius + 1; coordX++) {
                for (int coordZ = this.getFloorZ() - radius; coordZ < this.getFloorZ() + radius + 1; coordZ++) {
                    Block block = level.getBlock(coordX, this.getFloorY() - 1, coordZ);
                    if (block instanceof BlockWater water && water.getFluidHeightPercent() < 0.15) {
                        if (level.getBlock(coordX, this.getFloorY(), coordZ).isAir()) {
                            WaterFrostEvent ev = new WaterFrostEvent(block);
                            server.getPluginManager().callEvent(ev);
                            if (!ev.isCancelled()) {
                                level.setBlock(block, Block.get(Block.FROSTED_ICE), true, false);
                                level.scheduleUpdate(level.getBlock(block), ThreadLocalRandom.current().nextInt(20, 40));
                            }
                        }
                    }
                }
            }
        }

        Enchantment soulSpeedEnchantment = boots.getEnchantment(Enchantment.ID_SOUL_SPEED);
        if (soulSpeedEnchantment != null && soulSpeedEnchantment.getLevel() > 0) {
            int down = this.getLevel().getBlockIdAt(chunk, getFloorX(), getFloorY() - 1, getFloorZ());
            if (this.inSoulSand && down != BlockID.SOUL_SAND) {
                this.inSoulSand = false;
                this.removeMovementSpeedModifier(EntityMovementSpeedModifier.SOUL_SPEED_ENCHANTMENT);
            } else if (down == BlockID.SOUL_SAND) {
                float soulSpeed = (soulSpeedEnchantment.getLevel() * 0.105f) + 1.3f;
                EntityMovementSpeedModifier current = this.getMovementSpeedModifiers().get(EntityMovementSpeedModifier.SOUL_SPEED_ENCHANTMENT);
                if (!this.inSoulSand || current == null || Float.compare(current.getValue(), soulSpeed) != 0) {
                    this.inSoulSand = true;
                    this.addMovementSpeedModifier(new EntityMovementSpeedModifier(EntityMovementSpeedModifier.SOUL_SPEED_ENCHANTMENT, soulSpeed, EntityMovementSpeedModifier.Operation.MULTIPLY));
                }
            }
        } else if (this.inSoulSand) {
            this.inSoulSand = false;
            this.removeMovementSpeedModifier(EntityMovementSpeedModifier.SOUL_SPEED_ENCHANTMENT);
        }
    }

    private void handleStationaryInput() {
        if (this.lastYaw != this.yaw || this.lastPitch != this.pitch) {
            if (!this.firstMove) {
                Location from = new Location(this.x, this.y, this.z, this.lastYaw, this.lastPitch, this.level);
                Location to = this.getLocation();
                PlayerMoveEvent moveEvent = new PlayerMoveEvent(this, from, to);
                this.server.getPluginManager().callEvent(moveEvent);
                if (moveEvent.isCancelled()) {
                    this.teleport(from, null);
                    return;
                }
                this.lastYaw = to.yaw;
                this.lastPitch = to.pitch;
                if (!to.equals(moveEvent.getTo())) {
                    this.teleport(moveEvent.getTo(), null);
                } else {
                    this.needSendRotation = true;
                }
            } else {
                // Seed the rollback position when the first input only changes rotation.
                this.lastX = this.x;
                this.lastY = this.y;
                this.lastZ = this.z;
                this.lastYaw = this.yaw;
                this.lastPitch = this.pitch;
                this.needSendRotation = true;
                this.firstMove = false;
            }
        }
        if (this.speed == null) this.speed = new Vector3(0, 0, 0);
        else this.speed.setComponents(0, 0, 0);
    }

    private int nextMovementSteps() {
        // 同批起跳前的地面输入不能提前消耗跳跃速度，也不能增加垂直距离上限。
        // Ground reports before takeoff neither consume launch velocity nor buy extra height.
        return this.newPosition == null || Math.abs(this.newPosition.y - this.y) <= 1.0E-4
                ? 1 : this.pendingMovementSteps + 1;
    }

    private static boolean isJumpStep(Vector3 from, Vector3 to) {
        if (from.distanceSquared(to) <= 1) return true;
        double horizontal = minimumRoundedTravel(from, to, 1);
        double dy = to.y - from.y;
        return horizontal * horizontal + dy * dy <= 1;
    }

    private boolean hasJumpSupport(Vector3 target, double elapsed) {
        // 主线程卡顿后，落地和再次起跳可能紧随上一批结算。收包间隔能反映实际经过的时间。
        // A landing and takeoff may settle one tick after a stall. The server's receipt gap still spans the jump.
        int size = this.pendingMovementPath == null ? 0 : this.pendingMovementPath.size();
        if (size < 2 || size >= MAX_MOVEMENT_PATH_STEPS || size + 1 > elapsed + HORIZONTAL_CARRY_TICKS) return false;
        Vector3 lowest = this;
        Vector3 previous = this;
        for (Vector3 point : this.pendingMovementPath) {
            if (!isJumpStep(previous, point)) return false;
            if (point.y < lowest.y) lowest = point;
            previous = point;
        }
        return lowest != this && isJumpStep(previous, target) && target.y - lowest.y > 1.0E-4
                && Math.max(target.y, this.y) - lowest.y <= NORMAL_JUMP_HEIGHT
                && this.hasFootSupport(lowest) && this.hasClearMovementPath(target, Double.POSITIVE_INFINITY);
    }

    private void rememberPendingLanding() {
        // 落地与反弹可能在同一批。仅保留与上一段下降相符的低点，起跳时再验证支撑面。
        // A batch may include both landing and rebound. Keep a reachable low point and verify support at launch.
        int steps = this.pendingMovementSteps;
        if (steps < 1 || steps > MAX_VERTICAL_STEPS || this.newPosition == null || this.newPosition.y >= this.y
                || this.speed == null || this.speed.y <= 0 || this.newPosition.maxPlainDistance(this) > 1
                || this.pendingLanding != null && this.newPosition.y >= this.pendingLanding.y) return;

        double gravity = this.getGravity();
        double maxSpeed = Math.min(gravity / this.getDrag(), this.speed.y + gravity * steps);
        if (this.y - this.newPosition.y > maxSpeed * steps) return;
        this.pendingLanding = this.newPosition;
        this.pendingLandingStep = steps;
    }

    private void recordMovementInput(long clientTick, boolean jump) {
        // 主线程可能在收包后、结算前卡顿。此时积压的输入会在下一次收包才到达。
        // A stall after receipt delays settlement. The queued frames only arrive in the next input pass.
        this.pendingInputTime = this.movementTimeNanos();
        if (this.newPosition != null) {
            if (this.pendingMovementPath == null) this.pendingMovementPath = new ArrayList<>(MAX_MOVEMENT_PATH_STEPS);
            if (this.pendingMovementPath.size() < MAX_MOVEMENT_PATH_STEPS) this.pendingMovementPath.add(this.newPosition);
        }
        if (jump && this.isSprinting()) {
            int index = this.pendingMovementPath == null ? 0 : this.pendingMovementPath.size();
            this.pendingSprintJumpMask |= 1L << index;
        }
        this.rememberPendingLanding();
        // 旧协议没有输入时钟。客户端时钟只能标记缺帧，不能决定宽限时长。
        // Legacy inputs have no clock. Client ticks can flag gaps but never grant extra time.
        this.irregularMovementInput = this.pendingMovementSteps > 0
                || clientTick != 0 && this.lastClientMovementTick != 0 && clientTick != this.lastClientMovementTick + 1;
        this.lastClientMovementTick = clientTick;
        this.pendingMovementSteps = this.nextMovementSteps();
    }

    private void clearMovementInputs() {
        // 坐标没变的输入可能跳过 handleMovement，仍需结算时间，避免站立积攒位移。
        // Unchanged coordinates can skip handleMovement. Settle their time too so idling cannot bank travel.
        if (this.pendingInputTime != 0 && (this.newPosition == null || this.newPosition.equals(this))) {
            this.lastPistonPushTick = -1;
            this.delayedBatchTicks = 0;
            this.delayedSprintTicks = 0;
            this.recordHorizontalSample(this.pendingInputTime, Math.max(0, this.horizontalExcess - HORIZONTAL_SPEED_PER_TICK));
        }
        this.newPosition = null;
        this.pendingInputTime = 0;
        this.pendingLanding = null;
        this.pendingLandingStep = 0;
        this.pendingMovementSteps = 0;
        if (this.pendingMovementPath != null) this.pendingMovementPath.clear();
        this.pendingSprintJumpMask = 0;
        this.irregularMovementInput = false;
    }

    protected void resetClientMovement() {
        this.clearMovementInputs();
        if (this.forceMovement != null) {
            this.delayedBatchTicks = 0;
            this.delayedSprintTicks = 0;
        }
        this.lastPistonPushTick = -1;
        this.nextPistonResetTick = 0;
        this.pendingJumpTick = -1;
        this.movementBlockedSinceTick = -1;
    }

    protected void setLastLocation(Location location) {
        this.lastX = location.getX();
        this.lastY = location.getY();
        this.lastZ = location.getZ();
        this.lastYaw = location.getYaw();
        this.lastHeadYaw = location.getHeadYaw();
        this.lastPitch = location.getPitch();
    }

    private List<Player> legacyMovementViewers() {
        Collection<Player> currentViewers = this.getViewers().values();
        List<Player> legacyViewers = new ArrayList<>();
        for (Player viewer : currentViewers) {
            if (viewer.protocol < ProtocolInfo.v1_7_0) {
                legacyViewers.add(viewer);
            }
        }
        return legacyViewers;
    }

    @Override
    public void addMovement(double x, double y, double z, double yaw, double pitch, double headYaw) {
        //this.sendPosition(x, y, z, yaw, pitch, MovePlayerPacket.MODE_NORMAL, this.getViewers().values());
        this.addMovement(x, y, z, yaw, pitch, headYaw, this.getViewers().values());
    }

    public void addMovement(double x, double y, double z, double yaw, double pitch, double headYaw, Collection<Player> viewers) {
        this.sendPosition(x, y, z, yaw, pitch, headYaw, MovePlayerPacket.MODE_NORMAL, viewers);
    }

    @Override
    public boolean setMotion(Vector3 motion) {
        if (!super.setMotion(motion)) {
            return false;
        }
        this.sendMotion(motion);
        this.trackVerticalImpulse();
        return true;
    }

    private boolean sendMotion(Vector3 motion) {
        if (this.chunk == null || !this.spawned) {
            return false;
        }
        this.addMotion(this.motionX, this.motionY, this.motionZ);
        SetEntityMotionPacket pk = new SetEntityMotionPacket();
        pk.eid = this.id;
        pk.motionX = (float) motion.x;
        pk.motionY = (float) motion.y;
        pk.motionZ = (float) motion.z;
        if (!this.dataPacket(pk)) return false;
        this.horizontalImpulse = Float.isFinite(pk.motionX) && Float.isFinite(pk.motionZ)
                && (pk.motionX != 0 || pk.motionZ != 0) ? new Vector3(pk.motionX, 0, pk.motionZ) : null;
        this.horizontalImpulseTick = this.server.getTick();
        return true;
    }

    /**
     * Set player's server side motion. Does not send updated motion to client.
     * @param motion new motion vector
     */
    public void setMotionLocally(Vector3 motion) {
        if (!this.justCreated) {
            EntityMotionEvent ev = new EntityMotionEvent(this, motion);
            ev.call();
            if (ev.isCancelled()) {
                return;
            }
        }

        this.motionX = motion.x;
        this.motionY = motion.y;
        this.motionZ = motion.z;
        this.trackVerticalImpulse();
    }

    private void trackVerticalImpulse() {
        if (this.motionY > 0) {
            // 风弹等冲量可能在长时间下落后出现，宽限从受力时刻开始。
            // A wind charge can launch a player long after takeoff.
            double drag = this.getDrag();
            double ascent = Math.log1p(drag * this.motionY / this.getGravity()) / drag;
            this.startAirTicks = this.inAirTicks + (int) (ascent * 2 + 5);
            this.resetFlightCheck();
        }
    }

    /**
     * Send all default attributes
     */
    public void sendAttributes() {
        UpdateAttributesPacket pk = new UpdateAttributesPacket();
        pk.entityId = this.getId();
        PlayerFood food = this.getFoodData();
        pk.entries = new Attribute[]{
                Attribute.getAttribute(Attribute.MAX_HEALTH).setMaxValue(this.getMaxHealth()).setValue(health > 0 ? (health < getMaxHealth() ? health : getMaxHealth()) : 0),
                Attribute.getAttribute(Attribute.MAX_HUNGER).setValue(food.getLevel()).setDefaultValue(food.getMaxLevel()),
                Attribute.getAttribute(Attribute.MOVEMENT_SPEED).setValue(this.speedToSend).setDefaultValue(this.getMovementSpeed()),
                this.knockBackResistanceAttributeEntry(),
                Attribute.getAttribute(Attribute.EXPERIENCE_LEVEL).setValue(this.expLevel),
                Attribute.getAttribute(Attribute.EXPERIENCE).setValue(((float) this.exp) / calculateRequireExperience(this.expLevel))
        };
        this.dataPacket(pk);
    }

    /**
     * 上次同步给客户端的击退抗性值，[-1, 0) 表示尚未同步过。
     * <p>
     * Last knockback resistance value sent to the client; values in [-1, 0) mean never sent.
     */
    private float lastSentKnockBackResistance = -1f;

    /**
     * 构造击退抗性属性条目并更新已同步值缓存。
     * <p>
     * Builds the knockback resistance attribute entry and refreshes the last-sent cache.
     */
    private Attribute knockBackResistanceAttributeEntry() {
        float value = Math.max(0, Math.min(1, (float) this.getKnockBackResistance()));
        this.lastSentKnockBackResistance = value;
        return Attribute.getAttribute(Attribute.KNOCKBACK_RESISTANCE).setValue(value);
    }

    /**
     * 将当前击退抗性通过属性包同步给客户端，盔甲变化后调用；值未变化时跳过发包。
     * <p>
     * Syncs the current knockback resistance to the client via the attribute packet, called after armour changes; skips the packet when the value is unchanged.
     */
    public void sendKnockBackResistanceAttribute() {
        float value = Math.max(0f, Math.min(1f, (float) this.getKnockBackResistance()));
        if (value == this.lastSentKnockBackResistance) {
            return;
        }
        this.setAttribute(this.knockBackResistanceAttributeEntry());
    }

    public void sendFogStack() {
        PlayerFogPacket pk = new PlayerFogPacket();
        pk.setFogStack(this.fogStack);
        this.dataPacket(pk);
    }

    public void sendCameraPresets() {
        if (this.protocol < ProtocolInfo.v1_20_0_23) {
            return;
        }
        CameraPresetsPacket pk = new CameraPresetsPacket();
        pk.getPresets().addAll(CameraPresetManager.getPresets().values());
        this.dataPacket(pk);
    }

    /**
     * 下发 SET_LEVEL_GRAVITY 消息（NeteaseJsonPacket），将客户端世界重力重置为原版默认 -0.08。
     * <p>
     * Sends a SET_LEVEL_GRAVITY message (NeteaseJsonPacket) resetting the client's
     * level gravity to the vanilla default of -0.08 (negative pulls down).
     */
    private void sendNetEaseLevelGravityReset() {
        JsonObject payload = new JsonObject();
        payload.addProperty("eventName", NeteaseJsonPacket.EVENT_SET_LEVEL_GRAVITY);
        payload.addProperty("gravity", -0.08f);
        NeteaseJsonPacket pk = new NeteaseJsonPacket();
        pk.json = payload.toString();
        this.dataPacket(pk);
    }

    @Override
    public boolean onUpdate(int currentTick) {
        if (!this.loggedIn) {
            return false;
        }

        // 首次出生期间只推进时基，避免第一次实体更新累积登录耗时。
        // Advance the clock during first spawn to exclude login time from the first update.
        if (this.level != null && this.level.isParallelTickEnabled() && !this.spawnInitCompleted) {
            this.lastUpdate = currentTick;
            return true;
        }

        int tickDiff = currentTick - this.lastUpdate;

        if (tickDiff <= 0) {
            return true;
        }

        this.lastUpdate = currentTick;

        // Bedrock checks the selected slot after processing the tick's equipment changes.
        if (this.usingItemSlot >= 0 && this.inventory != null && this.inventory.getHeldItemIndex() != this.usingItemSlot) {
            this.setUsingItem(false);
        }

        this.failedTransactions = 0;

        if (this.riptideTicks > 0) {
            this.riptideTicks -= tickDiff;
        }

        if (this.fishing != null && this.age % 20 == 0) {
            if (this.distanceSquared(fishing) > 1089) { // 33 blocks
                this.stopFishing(false);
            }
        }

        if (!this.isAlive() && this.spawned) {
            //++this.deadTicks;
            //if (this.deadTicks >= 10) {
            this.despawnFromAll(); // HACK: fix "dead" players
            //}
            return true;
        }

        if (this.spawned) {
            if (this.needSpawnToAll) {
                this.needSpawnToAll = false;
                this.spawnToAll();
            }

            if (!this.tickFood(tickDiff)) {
                return false;
            }

            // handleMovement 会清空输入。落地前的下降帧不能消耗新获得的反弹速度。
            // handleMovement clears the inputs. Pre-landing steps must not age a new rebound.
            int movementSteps = this.pendingMovementSteps;
            if (this.pendingLanding != null && this.effectAscentVelocity == 0) {
                movementSteps = Math.max(1, movementSteps - this.pendingLandingStep);
            }
            boolean irregularInput = this.irregularMovementInput;
            boolean stationary = this.newPosition == null || this.newPosition.equals(this);
            if (this.newPosition != null) {
                this.handleMovement(this.newPosition, tickDiff);
            } else if (movementSteps > 0 && this.speed == null) {
                this.speed = new Vector3();
            }
            this.clearMovementInputs();

            if (this.needSendRotation) {
                //1.7.0-
                this.addMovement(this.x, this.y, this.z, this.yaw, this.pitch, this.headYaw,
                        this.legacyMovementViewers());
                //1.7.0+
                this.broadcastMovement();
                this.needSendRotation = false;
            }

            this.motionX = this.motionY = this.motionZ = 0; // HACK: fix player knockback being messed up

            if (!this.isSpectator() && this.isAlive()) {
                this.checkNearEntities();
            }

            this.entityBaseTick(tickDiff);

            if (this.getServer().getDifficulty() == 0 && this.level.getGameRules().getBoolean(GameRule.NATURAL_REGENERATION)
                    && this.getHealth() < this.getMaxHealth() && this.age % 20 == 0) {
                this.heal(1);
            }

            if (this.isOnFire() && this.lastUpdate % 10 == 0) {
                if (this.isCreative() && !this.isInsideOfFire()) {
                    this.extinguish();
                } else if (this.getLevel().isRaining() && this.canSeeSky()) {
                    this.extinguish();
                }
            }

            if (!this.isSpectator() && this.speed != null) {
                if (this.isGroundedForFlight(movementSteps, stationary)) {
                    if (this.isGliding()) {
                        this.setGliding(false);
                    }
                    this.resetFallDistance();
                } else {
                    this.lastInAirTick = server.getTick();

                    if (!this.checkFlight(movementSteps, stationary, irregularInput)) {
                        return false;
                    }

                    if (this.y > highestPosition) {
                        this.highestPosition = this.y;
                    }

                    // Wiki: 使用鞘翅滑翔时在垂直高度下降率低于每刻 0.5 格的情况下，摔落高度被重置为 1 格。
                    if (this.isSwimming() || this.isGliding() && isSafeElytraLanding(this.speed.y)) {
                        this.resetFallDistance();
                    } else if (this.isGliding()) {
                        this.resetInAirTicks();
                    } else {
                        ++this.inAirTicks;
                    }
                }

                this.updateElytraDurability();
            }
        }

        this.checkTeleportPosition();

        /*if (currentTick % 20 == 0) {
            this.checkInteractNearby();
        }*/

        if (this.spawned && !this.dummyBossBars.isEmpty() && currentTick % 100 == 0) {
            new ArrayList<>(this.dummyBossBars.values()).forEach(DummyBossBar::updateBossEntityPosition);
        }

        // Shields were added in 1.10
        // Change this if you map shields to some other item for old versions
        if (this.protocol >= ProtocolInfo.v1_10_0) {
            updateBlockingFlag();
        }

        if (!this.isSleeping()) {
            this.timeSinceRest++;
        }

        if (protocol >= ProtocolInfo.v1_20_10_21) {
            if (this.age%200 == 0) {
                this.dataPacket(new NetworkStackLatencyPacket());
            }
        }

        this.removeExpiredShapes();

        return true;
    }

    private boolean tickFood(int tickDiff) {
        PlayerFood food = this.getFoodData();
        if (food == null) return true;

        // 迷之炖菜的饱和效果要在饥饿值结算前生效，否则实体更新会先扣掉一刻。
        // Finish stew before hunger updates so the entity tick cannot spend its first saturation tick early.
        if (this.inventory != null && this.isUsingItem() && this.inventory.getItemInHandFast() instanceof ItemSuspiciousStew) {
            this.processAutoCompletion();
            if (!this.isConnected() || !this.isAlive()) return false;
        }
        // 先结算上一刻的移动消耗，效果到期前也必须计入最后一刻。
        // Settle the previous movement and count the last tick of effects before they expire.
        food.update(tickDiff);
        return true;
    }

    private boolean isGroundedForFlight(int movementSteps, boolean stationary) {
        // 活塞可能在玩家到达终点后才还原脚下的方块。原地输入不会触发移动落地检测。
        // A piston can restore the floor after arrival. Stationary reports skip the movement landing check.
        if (!this.onGround && stationary && movementSteps > 0 && this.hasFootSupport(this)) {
            this.onGround = true;
            this.isCollided = true;
            this.updateFallState(true);
            return true;
        }
        if (this.isGliding()) return this.onGround && this.hasFootSupport(this);
        if (!this.onGround || !this.checkMovement || this.server.getAllowFlight() || this.getAllowFlight()) {
            return this.onGround;
        }
        // 原地输入和移除地板不一定触发移动落地检测。
        // Stationary inputs and floor removal may skip the movement landing check.
        if (movementSteps == 0) return this.inAirTicks == 0;
        if (this.inAirTicks == 0 && ++this.groundedMovementSamples < FLIGHT_GROUND_RECHECK_SAMPLES) {
            return true;
        }
        this.groundedMovementSamples = 0;
        return this.hasFootSupport(this);
    }

    private void resetFlightCheck() {
        this.previousFlightDrop = 0;
        this.previousFlightIrregular = false;
        this.flightViolations = 0;
        this.flightCorrectionTick = -1;
    }

    private boolean checkFlight(int movementSteps, boolean stationary, boolean irregularInput) {
        int tick = this.server.getTick();
        // 切维确认后加载界面仍会重复上报空中落点。只暂停静止样本，丢失关闭通知也不能无限续期。
        // A loading screen may repeat an airborne destination after the dimension ack. Bound the pause to idle samples.
        if (stationary && this.dimensionLoadingScreenId != null
                && tick - this.dimensionLoadingStartTick < WORLD_TELEPORT_ACK_TICKS) {
            this.resetInAirTicks();
            return true;
        }
        int span = this.lastFlightSampleTick < 0 ? 0 : tick - this.lastFlightSampleTick;
        boolean fresh = movementSteps > 0 && (stationary || this.speedSampleTick == tick);
        if (fresh) {
            this.lastFlightSampleTick = tick;
        } else if (span > 0 && span <= FLIGHT_SAMPLE_GAP_TICKS) {
            // 短时断流暂停重力推算，避免用等待时间放大下一帧偏差或反复纠正。
            // Freeze the fall estimate across short gaps instead of inflating the next deviation or correcting again.
            this.startAirTicks++;
        }
        // 起跳后效果到期不影响已获得的速度，空中重复跳跃也不能续期。
        // Expiry cannot undo a launch, and midair jump inputs cannot renew it.
        if (this.effectAscentVelocity > 0) {
            // 同批先落地再反弹时，净位移可能仍向下。
            // The net displacement can still be downward in a landing and rebound batch.
            boolean descending = this.speed.y >= 0 && (!irregularInput || this.startAirTicks <= this.inAirTicks);
            if (fresh && (stationary || descending)) this.effectAscentVelocity = 0;
            // 短暂断流期间保留速度，避免补到的位置与等待时间重复扣减。
            // Do not charge a short gap and the delayed positions for the same motion.
            int steps = fresh ? Math.min(movementSteps, FLIGHT_SAMPLE_GAP_TICKS) : (span > FLIGHT_SAMPLE_GAP_TICKS ? 1 : 0);
            for (int i = 0; i < steps; i++) {
                this.effectAscentVelocity = this.nextAscentVelocity(this.effectAscentVelocity);
            }
            this.startAirTicks = Math.max(this.startAirTicks, this.inAirTicks + 1);
        }
        if (fresh && !stationary && this.speed.y < 0) {
            // 到期通知和最后的上升包可能交错，最多预留一次漂浮加速，仍受药效上限约束。
            // Expiry can cross the last inputs in transit. Allow one more acceleration, capped by the effect.
            double limit = this.levitationSpeedLimit();
            double lift = Math.min(limit, -this.speed.y + 0.2 * limit);
            this.effectAscentVelocity = Math.max(this.effectAscentVelocity, lift);
        }
        // 收回飞行权限时，在途位置仍可能是悬停。只从服务端最后一次允许飞行时起留出一秒。
        // In-flight reports may still show hovering. Allow one second from the last server-authorized flight tick.
        if (this.server.getAllowFlight() || this.getAllowFlight()) {
            this.startAirTicks = Math.max(this.startAirTicks, this.inAirTicks + FLIGHT_SAMPLE_GAP_TICKS);
            this.resetFlightCheck();
            return true;
        }
        if (this.inAirTicks <= 20) {
            if (fresh) {
                double speedY = stationary ? 0 : this.speed.y;
                double drop = this.previousFlightDrop + speedY;
                this.previousFlightDrop = speedY;
                // 等到首次超差时玩家可能已离开流体或减速方块。只提前检查上浮和慢速下落。
                // Contact may end before the first deviation. Probe early only on ascent or slow descent.
                if (!stationary && this.inAirTicks >= this.startAirTicks && speedY <= 2 * this.getGravity()
                        && this.hasClientFallModifier(speedY, drop)) {
                    this.resetInAirTicks();
                }
            }
            return true;
        }
        if (span > FLIGHT_SAMPLE_GAP_TICKS || !this.checkMovement
                || this.isGliding() || this.isSwimming() || this.isInPowderSnow() || this.isSleeping() || this.isImmobile()
                || this.isLockMovementInput() || this.teleportPosition != null || this.forceMovement != null
                || this.riptideTicks > 0 || this.riding != null
                || this.hasEffect(Effect.LEVITATION) || this.hasEffect(Effect.SLOW_FALLING)) {
            this.startAirTicks = Math.max(this.startAirTicks, this.inAirTicks + 5);
            this.resetFlightCheck();
            return true;
        }
        if (!fresh || span == 0) return true;
        if (this.isOnLadder()) {
            this.resetFallDistance();
            return true;
        }

        double speedY = stationary ? 0 : this.speed.y;
        return this.evaluateFlight(speedY, irregularInput || span != 1, tick);
    }

    static double flightSpeedExcess(double speedY, double expectedVelocity) {
        // speed 保存的是起点减终点。下落过快由距离和碰撞检查处理。
        // speed is from minus to. Distance and collision checks handle fast descent.
        return expectedVelocity < 0 ? -speedY - expectedVelocity : 0;
    }

    // 仅玩家可见的替换方块不会触发世界方块的接触回调。只修正重力推算，不触发伤害或流体效果。
    // Per-player blocks have no world contact callbacks. Adjust gravity checks without applying damage or fluid effects.
    private boolean hasClientFallModifier(double speedY, double drop) {
        boolean sinking = speedY > 0 && drop > 1.0E-4;
        // 细雪的下落碰撞使用完整宽度，即使擦边时没有触发格内减速。
        // Powder snow catches a falling body at full width, even outside the inset slowdown probe.
        if (sinking && this.touchesClientBlock(this.clientBody(), Block.POWDER_SNOW)) return true;
        AxisAlignedBB inside = this.clientEffectProbe(0.001f, 0.001f);
        return !CollisionHelper.getCollisionBlocks(this.level, inside, this, true, true,
                block -> block.getId() == Block.POWDER_SNOW
                        || sinking && (block.getId() == Block.SWEET_BERRY_BUSH || block.getId() == Block.COBWEB)
                        || this.touchesClientFluid(block)).isEmpty();
    }

    // 客户端先以 float 计算身体边界，再收缩到最小为中心点。提前合并半宽和收缩量会漏掉边缘格。
    // The client rounds the faces to floats before contracting them. Combining the offsets can skip an edge cell.
    private AxisAlignedBB clientEffectProbe(float horizontal, float vertical) {
        float radius = Math.max(0.6f, this.getWidth()) * this.getScale() / 2;
        float x = (float) this.x;
        float y = (float) this.y;
        float z = (float) this.z;
        float top = y + (float) (this.boundingBox.getMaxY() - this.y);
        float center = (y + top) / 2;
        return new SimpleAxisAlignedBB(
                Math.min(x - radius + horizontal, x), Math.min(y + vertical, center), Math.min(z - radius + horizontal, z),
                Math.max(x + radius - horizontal, x), Math.max(top - vertical, center), Math.max(z + radius - horizontal, z));
    }

    private boolean touchesClientFluid(Block block) {
        int fluid = this.blockView.fluidAt(block);
        if (fluid == Block.AIR) return false;
        // 流体阻力按探测范围两端所在的格判断，液面高度只影响浸没。
        // Drag includes the cells at both ends of the probe. Fluid height only affects submersion.
        AxisAlignedBB probe = fluid == Block.LAVA ? this.clientEffectProbe(0.1f, 0.4f) : this.clientEffectProbe(0.001f, 0.401f);
        return block.x + 1 > probe.getMinX() && block.x <= probe.getMaxX()
                && block.y + 1 > probe.getMinY() && block.y <= probe.getMaxY()
                && block.z + 1 > probe.getMinZ() && block.z <= probe.getMaxZ();
    }

    private boolean evaluateFlight(double speedY, boolean irregular, int tick) {
        // 合包只看相邻两批的净下降量，避免上下摆动掩盖悬停，也不将单批上升当成单帧速度。
        // Net descent across two batches distinguishes bobbing from falling without inferring single-step speed.
        double drag = this.getDrag();
        double drop = this.previousFlightDrop + speedY;
        boolean descending = drop >= 2 * this.getGravity() * (1 - drag);
        boolean repeatedBatch = irregular && this.previousFlightIrregular;
        this.previousFlightDrop = speedY;
        this.previousFlightIrregular = irregular;
        double expectedVelocity = -this.getGravity() / drag * (1 - FastMath.exp(-drag * (this.inAirTicks - this.startAirTicks)));
        double diff = flightSpeedExcess(irregular ? Math.max(0, speedY) : speedY, expectedVelocity);
        // 再次进入气泡柱后，上升可能先于速度超差结束。保留合包的实际上升方向来判断接触。
        // A second bubble launch may leave the water before the first deviation. Probe with the actual batch direction.
        if ((speedY < 0 || diff > 1) && this.hasClientFallModifier(speedY, drop)) {
            this.resetInAirTicks();
            return true;
        }
        if (diff <= 1) {
            this.resetFlightCheck();
            return true;
        }
        // 蜂蜜块只减缓贴墙下滑，不支撑悬停或上升。
        // Honey slows a slide on contact but cannot support hovering or climbing.
        if (descending && speedY > 0 && this.touchesClientBlock(this.clientBody(), Block.HONEY_BLOCK)) {
            this.resetInAirTicks();
            return true;
        }
        if (irregular && (!repeatedBatch || descending)) {
            return true;
        }
        // 落地检测会收窄脚底，站在方块边缘时仍可能有支撑。
        // The narrower landing probe may miss support at a block edge.
        if (this.hasFootSupport(this)) {
            this.resetInAirTicks();
            return true;
        }
        if (this.flightCorrectionTick >= 0 && tick - this.flightCorrectionTick <= FLIGHT_CORRECTION_GRACE_TICKS) {
            return true;
        }
        if (++this.flightViolations < FLIGHT_VIOLATION_SAMPLES) {
            return true;
        }
        boolean correcting = this.flightCorrectionTick < 0;
        if (!correcting && this.inAirTicks < FLIGHT_KICK_MIN_AIR_TICKS) {
            return true;
        }
        if (correcting && !this.correctFlight(expectedVelocity)) {
            this.flightViolations = 0;
            return true;
        }
        if (log.isDebugEnabled()) {
            log.debug("Flight check {} for {} protocol={} netEase={} serverAuth={} tps={} ping={} airTicks={} samples={} dy={} expected={}",
                    correcting ? "correction" : "kick", this.username, this.protocol, this.gameVersion != null && this.gameVersion.isNetEase(),
                    this.isMovementServerAuthoritative(), this.server.getTicksPerSecond(), this.getPing(),
                    this.inAirTicks, this.flightViolations, -speedY, expectedVelocity);
        }
        if (correcting) {
            this.flightViolations = 0;
            this.flightCorrectionTick = tick;
            return true;
        }
        this.resetFlightCheck();
        return !this.kick(PlayerKickEvent.Reason.FLYING_DISABLED, MSG_FLYING_NOT_ENABLED, true,
                "type=MOVE, expectedVelocity=" + expectedVelocity + ", diff=" + diff + ", speed.y=" + speedY
                        + ", inAirTicks=" + this.inAirTicks);
    }

    private boolean correctFlight(double expectedVelocity) {
        if (!this.shouldRevertInvalidMove()) return false;
        // 插件可以分别取消移动纠正、冲量或发包。只有实际下发才能开始等待回传。
        // A plugin can veto the correction, motion or packet before it reaches the client.
        Vector3 motion = new Vector3(0, expectedVelocity, 0);
        return super.setMotion(motion) && motion.y < 0 && this.sendMotion(motion);
    }

    static boolean isSafeElytraLanding(double verticalSpeed) {
        return verticalSpeed < 0.5;
    }

    static boolean isUsableElytra(Item item) {
        return item != null && item.getId() == ItemID.ELYTRA && item.getDamage() < item.getMaxDurability() - 1;
    }

    void updateElytraDurability() {
        if (!this.isGliding()) {
            return;
        }

        PlayerInventory playerInventory = this.getInventory();
        if (playerInventory == null) {
            return;
        }

        Item chestplate = playerInventory.getChestplateFast();
        if (!isUsableElytra(chestplate)) {
            this.setGliding(false);
            return;
        }

        if (chestplate.isUnbreakable() || (this.gamemode & 0x01) != 0 || this.age % 20 != 0) {
            return;
        }

        int unbreakingLevel = chestplate.getEnchantmentLevel(Enchantment.ID_DURABILITY);
        if (unbreakingLevel > 0 && ThreadLocalRandom.current().nextInt(unbreakingLevel + 1) != 0) {
            return;
        }

        int newDamage = chestplate.getDamage() + 1;
        chestplate.setDamage(newDamage);
        playerInventory.setChestplate(chestplate);
        if (newDamage >= chestplate.getMaxDurability() - 1) {
            this.setGliding(false);
        }
    }

    private void updateBlockingFlag() {
        boolean shouldBlock = getNoShieldTicks() == 0
                && (this.isSneaking() || getRiding() != null)
                && (this.getInventory().getItemInHand() instanceof ItemShield || this.getOffhandInventory().getItem(0) instanceof ItemShield);

        if (isBlocking() != shouldBlock) {
            this.setBlocking(shouldBlock);
        }

        /*boolean shieldInHand = this.getInventory().getItemInHandFast() instanceof ItemShield;
        boolean shieldInOffhand = this.getOffhandInventory().getItemFast(0) instanceof ItemShield;
        if (isBlocking()) {
            if (!isSneaking() || (!shieldInHand && !shieldInOffhand)) {
                this.setBlocking(false);
            }
        } else if (isSneaking() && (shieldInHand || shieldInOffhand)) {
            this.setBlocking(true);
        }*/
    }

    @Override
    public boolean entityBaseTick(int tickDiff) {
        //解决插件异步卸载世界导致的问题
        if (this.level == null || this.level.getProvider() == null) {
            log.warn("Player {} has no valid level", this.getName());
            Level defaultLevel = this.server.getDefaultLevel();
            if (this.level == defaultLevel || defaultLevel == null || defaultLevel.getProvider() == null) {
                this.close(this.getLeaveMessage(), "Default level unload");
            } else {
                this.teleport(defaultLevel.getSafeSpawn(), null);
            }
        }

        boolean hasUpdated = false;
        if (isUsingItem()) {
            if (noShieldTicks < NO_SHIELD_DELAY) {
                noShieldTicks = NO_SHIELD_DELAY;
                hasUpdated = true;
            }

            if (this.spearCharge != null) {
                hasUpdated |= this.tickSpearCharge();
            } else if (!(this.inventory.getItemInHandFast() instanceof ItemSuspiciousStew)) {
                hasUpdated |= this.processAutoCompletion();
            }
        } else {
            if (noShieldTicks > 0) {
                noShieldTicks -= tickDiff;
                hasUpdated = true;
            }
            if (noShieldTicks < 0) {
                noShieldTicks = 0;
                hasUpdated = true;
            }
        }
        return super.entityBaseTick(tickDiff) || hasUpdated;
    }

    @Override
    protected void onFreezingStateUpdated(int previousFreezingTicks) {
        // 碰撞检查可能提前返回，仍须在此清理残留减速。
        // Collision checks may return early; clear stale slowdown here.
        if (!this.isAlive() || this.isSpectator() || this.getFreezingTicks() <= 0) {
            this.removeMovementSpeedModifier(EntityMovementSpeedModifier.FREEZING);
            return;
        }

        if (this.isInPowderSnow()) {
            EntityFreezeEvent event = new EntityFreezeEvent(this);
            this.server.getPluginManager().callEvent(event);
            if (event.isCancelled()) {
                this.removeMovementSpeedModifier(EntityMovementSpeedModifier.FREEZING);
                return;
            }
            if (previousFreezingTicks <= 0 && this.getFreezingTicks() > 0 && this.canFreeze()) {
                this.setSprinting(false);
            }
        }

        if (this.getFreezingTicks() <= 0) {
            this.removeMovementSpeedModifier(EntityMovementSpeedModifier.FREEZING);
            return;
        }
        this.addMovementSpeedModifier(EntityMovementSpeedModifier.of(EntityMovementSpeedModifier.FREEZING,
                this.getFreezingTicks() * (float) -3.58e-4, EntityMovementSpeedModifier.Operation.ADD));
    }

    private boolean tryAcceptClickAir() {
        long currentClickAirTime = System.currentTimeMillis();
        if (!this.server.doNotLimitInteractions && currentClickAirTime - this.lastClickAirTime < 100) {
            return false;
        }
        this.lastClickAirTime = currentClickAirTime;
        return true;
    }

    private boolean tickSpearCharge() {
        SpearCharge charge = this.spearCharge;
        long revision = this.inventory.getHeldItemRevision();
        if (revision != charge.heldItemRevision || this.level != charge.level || this.gamemode != charge.gamemode
                || !this.isAlive() || !(this.inventory.getItemInHandFast() instanceof ItemSpear)) {
            this.setUsingItem(false);
            return true;
        }
        ItemSpear spear = (ItemSpear) this.inventory.getItemInHand();
        var result = spear.onChargeTick(this, this.server.getTick() - this.startAction, charge.lastContactTicks);
        if (result == ItemSpear.ChargeTickResult.NO_HIT) {
            return false;
        }

        long updatedRevision = this.inventory.getHeldItemRevision();
        if (this.spearCharge == charge && updatedRevision != revision) {
            // 只允许本次命中的耐久回写延续冲锋。
            // Only this hit's durability update may carry the charge forward.
            if (result == ItemSpear.ChargeTickResult.DURABILITY_UPDATED && updatedRevision == revision + 1
                    && spear.equalsExact(this.inventory.getItemInHandFast())) {
                charge.heldItemRevision = updatedRevision;
            } else {
                this.setUsingItem(false);
            }
        }
        return true;
    }

    private static final class SpearCharge {
        private final Long2IntMap lastContactTicks = new Long2IntOpenHashMap();
        private final Level level;
        private final int gamemode;
        private long heldItemRevision;

        private SpearCharge(long heldItemRevision, Level level, int gamemode) {
            this.heldItemRevision = heldItemRevision;
            this.level = level;
            this.gamemode = gamemode;
        }
    }

    private record SpearPress(long heldItemRevision, boolean allowed) {
    }

    // Only items implementing the two-click callback can finish without a use duration.
    private static final ClassValue<Boolean> HAS_USE_CALLBACK = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                return type.getMethod("onUse", Player.class, int.class).getDeclaringClass() != Item.class;
            } catch (ReflectiveOperationException | SecurityException | LinkageError failure) {
                return false;
            }
        }
    };

    private void handleUseItemPress(Item held, UseItemData use, long revision) {
        if (!this.spawned || !this.isAlive() || this.isSpectator() || use.hand != 0) {
            return;
        }
        if (revision != this.inventory.getHeldItemRevision() || use.hotbarSlot != this.inventory.getHeldItemIndex()
                || use.itemInHand == null || !held.equalsFast(use.itemInHand)) {
            this.needSendHeldItem = true;
            return;
        }
        if (use.hasTriggerType && (use.triggerType < UseItemData.TRIGGER_UNKNOWN
                || use.triggerType > UseItemData.TRIGGER_SIMULATION_TICK)) {
            return;
        }
        boolean continuation = use.hasTriggerType && use.triggerType == UseItemData.TRIGGER_SIMULATION_TICK;
        if (held instanceof ItemSpear spear) {
            if (continuation) {
                if (this.spearPress != null && this.spearPress.heldItemRevision() == revision && this.spearPress.allowed()) {
                    this.tryStartUsingHeldItem(spear, use.face, revision);
                }
            } else if (!this.isUsingItem()) {
                this.acceptSpearPress(spear, use.face, revision);
            }
        } else if (this.isUsingItem()) {
            // Both triggers dispatch an interaction without restarting the hold timer.
            if (this.clickHeldItem(held, use.face, revision, null)) {
                this.completeItemUse(held, !continuation);
            }
        } else {
            this.tryStartUsingHeldItem(held, use.face, revision);
        }
    }

    private void sendIdleItemUse(long frame) {
        // setUsingItem(false) sends nothing when the server is already idle. Correct only the owner.
        SetEntityDataPacket packet = new SetEntityDataPacket();
        packet.eid = this.getId();
        packet.frame = frame;
        packet.metadata = new EntityMetadata().put(this.getDataProperty(DATA_FLAGS));
        packet.syncedProperties = this.propertySyncData();
        this.dataPacket(packet);
    }

    // ViaProxy may send only the start flag. On Bedrock a flag can confirm a pending
    // spear press, but cannot create a new press after release or a hotbar change.
    boolean tryStartUsingHeldItem(Item item) {
        if (!this.isJavaClient() && (!(item instanceof ItemSpear) || this.spearPress == null
                || !this.spearPress.allowed() || this.spearPress.heldItemRevision() != this.inventory.getHeldItemRevision())) {
            return false;
        }
        return this.tryStartUsingHeldItem(item, this.getDirection(), this.inventory.getHeldItemRevision());
    }

    private boolean tryStartUsingHeldItem(Item item, BlockFace face, long heldRevision) {
        if (item instanceof ItemCrossbow crossbow) {
            return this.crossbowInput().start(crossbow);
        }
        SpearPress press = null;
        if (item instanceof ItemSpear spear) {
            if (this.isSpectator() || !spear.isSupportedOn(this.gameVersion)
                    || spear.getDamage() >= spear.getMaxDurability()) {
                return false;
            }
            if (this.spearPress != null && this.spearPress.heldItemRevision() == heldRevision) {
                press = this.spearPress;
            }
        }
        if (!UsingItemReceive.shouldStartUsing(
                this.spawned && this.isAlive(),
                this.isSpectator() && this.server.useClientSpectator,
                this.isUsingItem(),
                UsingItemReceive.isHoldToUseItem(item))) {
            return false;
        }
        if (!this.clickHeldItem(item, face, heldRevision, press)) {
            return false;
        }
        this.setUsingItem(true);
        return true;
    }

    private boolean clickHeldItem(Item item, BlockFace face, long heldRevision, SpearPress press) {
        long generation = this.itemUseGeneration;
        Vector3 direction = this.getDirectionVector();
        boolean allowed = press != null ? press.allowed() : this.allowRightClickAir(item, direction, face);
        if (!allowed || generation != this.itemUseGeneration || heldRevision != this.inventory.getHeldItemRevision()) {
            this.needSendHeldItem = true;
            return false;
        }
        if (press != null) {
            this.spearPress = null;
        }
        if (!item.onClickAir(this, direction) || !item.canRelease()
                || generation != this.itemUseGeneration || heldRevision != this.inventory.getHeldItemRevision()) {
            return false;
        }
        if ((this.isSurvival() || this.isAdventure()) && !item.equalsExact(this.inventory.getItemInHandFast())) {
            // Inventory listeners can replace the requested stack or interrupt the press.
            if (!this.inventory.setItemInHandIfUnchanged(item, heldRevision)
                    || generation != this.itemUseGeneration || this.inventory.getHeldItemRevision() != heldRevision + 1) {
                return false;
            }
            Item stored = this.inventory.getItemInHand();
            if (!item.equalsExact(stored) || !UsingItemReceive.isHoldToUseItem(stored)) {
                return false;
            }
        }
        return generation == this.itemUseGeneration && this.isConnected() && this.spawned && this.isAlive();
    }

    private boolean allowRightClickAir(Item item, Vector3 direction, BlockFace face) {
        PlayerInteractEvent event = new PlayerInteractEvent(this, item, direction, face, Action.RIGHT_CLICK_AIR);
        if (this.isSpectator()) {
            event.setCancelled();
        }
        this.server.getPluginManager().callEvent(event);
        return !event.isCancelled();
    }

    private void acceptSpearPress(ItemSpear spear, BlockFace face, long revision) {
        if (!spear.isSupportedOn(this.gameVersion) || (this.spearPress != null
                && this.spearPress.heldItemRevision() == revision && this.spearPress.allowed())) {
            return;
        }
        long generation = this.itemUseGeneration;
        boolean allowed = this.allowRightClickAir(spear, this.getDirectionVector(), face);
        if (!allowed) {
            this.needSendHeldItem = true;
        }
        if (generation == this.itemUseGeneration && this.inventory.getHeldItemRevision() == revision) {
            this.spearPress = new SpearPress(revision, allowed);
        }
    }

    /**
     * 区分弩的新操作与持续输入，保证一个装填会话只完成一次。
     * <p>
     * Separates fresh crossbow input from continuation, completing each charge session once.
     */
    private static final class CrossbowInput {
        private enum Source { INVENTORY_TRANSACTION, AUTH_INPUT }
        private enum Trigger { START_ONLY, CLICK, CONTINUE }

        private final Player player;
        private boolean handling;
        private int startedAtTick;
        private HandState chargingHand;
        private ItemCrossbow chargingItem;
        private long generation;
        private long legacyBlockedRevision = -1;
        private int lastUnknownTick;
        private boolean autoCharge;
        private Source source;

        private CrossbowInput(Player player) {
            this.player = player;
        }

        private boolean start(ItemCrossbow crossbow) {
            if (crossbow.isLoaded()) legacyBlockedRevision = -1;
            return handle(crossbow, Trigger.START_ONLY, player.getDirection());
        }

        private void release(ReleaseItemData data) {
            var inventory = player.getInventory();
            try {
                if (inventory.getHeldItemIndex() == data.hotbarSlot
                        && inventory.getItemInHand() instanceof ItemCrossbow crossbow
                        && data.itemInHand != null && crossbow.equalsFast(data.itemInHand)) {
                    if (autoCharge) tick();
                    else if (isCharging()) handle(crossbow, Trigger.CONTINUE, player.getDirection());
                    legacyBlockedRevision = -1;
                }
            } finally {
                player.setUsingItem(false);
            }
        }

        private boolean tick() {
            if (!autoCharge || player.getServer().getTick() - startedAtTick < chargingItem.getFullChargeDuration()) {
                return false;
            }
            var inventory = player.getInventory();
            if (!(inventory.getItemInHand() instanceof ItemCrossbow crossbow)) {
                player.setUsingItem(false);
                return false;
            }
            if (!handle(crossbow, Trigger.CONTINUE, player.getDirection())) return false;
            if (crossbow.isLoaded()) legacyBlockedRevision = inventory.getHeldItemRevision();
            return true;
        }

        private void click(UseItemData data, Source inputSource) {
            if (source != null && source != inputSource) return;
            var inventory = player.getInventory();
            if (data.hand != 0 || (data.hasTriggerType && (data.triggerType < UseItemData.TRIGGER_UNKNOWN
                    || data.triggerType > UseItemData.TRIGGER_SIMULATION_TICK))) {
                return;
            }
            if (inventory.getHeldItemIndex() != data.hotbarSlot
                    || !(inventory.getItemInHand() instanceof ItemCrossbow crossbow)
                    || data.itemInHand == null || !crossbow.equalsFast(data.itemInHand)) {
                inventory.sendHeldItem(player);
                return;
            }
            boolean continuation = data.hasTriggerType
                    && data.triggerType == UseItemData.TRIGGER_SIMULATION_TICK;
            if (isCharging() && data.hasTriggerType && data.triggerType == UseItemData.TRIGGER_PLAYER_INPUT) {
                return;
            }
            boolean loaded = crossbow.isLoaded();
            boolean ambiguous = data.hasTriggerType && data.triggerType == UseItemData.TRIGGER_UNKNOWN;
            if (ambiguous) {
                int now = player.getServer().getTick();
                boolean held = now - lastUnknownTick <= 1;
                lastUnknownTick = now;
                // 部分客户端蓄满后不发 RELEASE。连续输入和仍持空弩的尾包不能触发射击。
                // Some clients omit RELEASE after charging. Ignore continuous input and stale uncharged packets.
                if (loaded && legacyBlockedRevision == inventory.getHeldItemRevision()
                        && (held || !(data.itemInHand instanceof ItemCrossbow bow) || !bow.isLoaded())) return;
            }
            boolean freshClick = !continuation && (!isCharging() || !data.hasTriggerType);
            if (handle(crossbow, freshClick ? Trigger.CLICK : Trigger.CONTINUE, data.face)) {
                // 两种传输没有共享操作 ID；连接内固定来源，避免跨入口重复执行。
                // The transports share no operation ID; pin the source for this connection.
                source = inputSource;
                autoCharge = isCharging() && ambiguous;
                if (!loaded && crossbow.isLoaded()) legacyBlockedRevision = inventory.getHeldItemRevision();
            }
        }

        private void reset() {
            generation++;
            autoCharge = false;
            chargingHand = null;
            chargingItem = null;
        }

        private boolean isCharging() {
            return chargingHand != null;
        }

        private boolean handle(ItemCrossbow crossbow, Trigger trigger, BlockFace face) {
            if (handling || !player.isConnected() || !player.spawned || !player.isAlive() || player.isSpectator()) {
                return false;
            }
            if (isCharging() && (!chargingHand.matches() || !chargingItem.equalsExact(crossbow))) {
                player.setUsingItem(false);
                return false;
            }
            boolean freshClick = trigger != Trigger.CONTINUE;
            if (crossbow.isLoaded() && trigger != Trigger.CLICK) {
                return false;
            }
            if (!crossbow.isLoaded() && !isCharging() && !freshClick) {
                return false;
            }
            if (isCharging() && trigger == Trigger.START_ONLY) {
                return false;
            }
            if (isCharging() && player.getServer().getTick() - startedAtTick < crossbow.getChargeDuration()) {
                return false;
            }
            if (freshClick && !player.tryAcceptClickAir()) {
                return false;
            }
            handling = true;
            try {
                var inventory = player.getInventory();
                HandState hand = new HandState();
                long inputGeneration = generation;
                if (freshClick) {
                    PlayerInteractEvent event = new PlayerInteractEvent(player, crossbow,
                            player.getDirectionVector(), face, Action.RIGHT_CLICK_AIR);
                    player.getServer().getPluginManager().callEvent(event);
                    if (event.isCancelled() || !hand.isCurrentInput(crossbow, inputGeneration)) {
                        player.setUsingItem(false);
                        inventory.sendHeldItem(player);
                        return false;
                    }
                }
                if (crossbow.isLoaded()) {
                    crossbow.onClickAir(player, player.getDirectionVector());
                } else if (!isCharging()) {
                    if (!crossbow.onClickAir(player, player.getDirectionVector())
                            || !hand.isCurrentInput(crossbow, inputGeneration)) {
                        player.setUsingItem(false);
                        inventory.sendHeldItem(player);
                        return false;
                    }
                    startedAtTick = player.getServer().getTick();
                    chargingItem = (ItemCrossbow) crossbow.clone();
                    chargingHand = hand;
                    player.setUsingItem(true);
                    player.getLevel().addLevelSoundEvent(player, LevelSoundEventPacket.SOUND_CROSSBOW_LOADING_START);
                } else {
                    int ticksUsed = player.getServer().getTick() - startedAtTick;
                    player.setUsingItem(false);
                    if (hand.isCurrentInput(crossbow, inputGeneration + 1)) {
                        crossbow.onUse(player, ticksUsed);
                    }
                }
                return true;
            } finally {
                handling = false;
            }
        }

        private final class HandState {
            private final int slot = player.getInventory().getHeldItemIndex();
            private final long revision = player.getInventory().getHeldItemRevision();
            private final Level level = player.getLevel();
            private final int gamemode = player.getGamemode();

            private boolean matches() {
                var inventory = player.getInventory();
                return slot == inventory.getHeldItemIndex() && revision == inventory.getHeldItemRevision()
                        && level == player.getLevel() && gamemode == player.getGamemode();
            }

            private boolean isCurrentInput(ItemCrossbow crossbow, long expectedGeneration) {
                return player.isConnected() && player.spawned && player.isAlive()
                        && generation == expectedGeneration && matches()
                        && crossbow.equalsExact(player.getInventory().getItemInHand());
            }
        }
    }

    private CrossbowInput crossbowInput() {
        if (this.crossbowInput == null) {
            this.crossbowInput = new CrossbowInput(this);
        }
        return this.crossbowInput;
    }

    @ApiStatus.Internal
    public long getCrossbowInputGeneration() {
        return this.crossbowInput == null ? 0 : this.crossbowInput.generation;
    }

    @ApiStatus.Internal
    public void resetCrossbowInputState() {
        if (this.crossbowInput != null) {
            if (this.crossbowInput.isCharging()) this.setUsingItem(false);
            else this.crossbowInput.reset();
        }
    }

    private void resetTransientItemUse() {
        if ((this.inventory != null && this.startAction >= 0) || this.spearPress != null || this.spearCharge != null) {
            this.setUsingItem(false);
        } else {
            // A world switch can interrupt a callback before the use flag has been set.
            this.itemUseGeneration++;
            this.resetCrossbowInputState();
        }
    }

    /**
     * Processes server-side auto-completion for consumable items.
     *
     * @return true if auto-completion was triggered
     */
    boolean processAutoCompletion() {
        if (this.crossbowInput != null && this.crossbowInput.isCharging()) {
            return this.crossbowInput.tick();
        }
        return this.completeItemUse(this.inventory.getItemInHand(), false);
    }

    private boolean completeItemUse(Item heldItem, boolean clicked) {
        int duration = heldItem.getUseDuration();
        if (duration < 0 || (duration == 0 && !clicked) || !heldItem.canRelease()) {
            return false;
        }
        int ticksUsed = this.server.getTick() - this.startAction;
        if (duration == 0) {
            // Preserve MOT's two-click finish only for items that implement it.
            if (UsingItemReceive.shouldIgnoreDuplicateClickAirStart(true, true, ticksUsed)
                    || !HAS_USE_CALLBACK.get(heldItem.getClass())) {
                return false;
            }
        } else {
            // Match the two-tick finish tolerance in these items' onUse, never on passive ticks.
            if (clicked && (heldItem instanceof ItemPotion || heldItem instanceof ItemOminousBottle
                    || heldItem instanceof ItemBucket)) {
                duration -= 2;
            }
            if (ticksUsed < duration) {
                return false;
            }
        }
        this.setUsingItem(false);
        if (!heldItem.onUse(this, ticksUsed) && this.inventory != null) {
            this.inventory.sendContents(this);
        }
        return true;
    }

    public void checkInteractNearby() {
        int interactDistance = isCreative() ? 5 : 3;
        if (canInteract(this, interactDistance)) {
            EntityInteractable e = getEntityPlayerLookingAt(interactDistance);
            if (e != null) {
                String buttonText = e.getInteractButtonText(this);
                if (buttonText == null) {
                    buttonText = "";
                }
                setButtonText(buttonText);
            } else {
                setButtonText("");
            }
        } else {
            setButtonText("");
        }
    }

    /**
     * Returns the Entity the player is looking at currently
     *
     * @param maxDistance the maximum distance to check for entities
     * @return Entity|null    either NULL if no entity is found or an instance of the entity
     */
    public EntityInteractable getEntityPlayerLookingAt(int maxDistance) {
        EntityInteractable entity = null;

        if (temporalVector != null) {
            Entity[] nearbyEntities = level.getNearbyEntities(boundingBox.grow(maxDistance, maxDistance, maxDistance), this);

            try {
                BlockIterator itr = new BlockIterator(level, getPosition(), getDirectionVector(), getEyeHeight(), maxDistance);
                if (itr.hasNext()) {
                    Block block;
                    while (itr.hasNext()) {
                        block = itr.next();
                        entity = getEntityAtPosition(nearbyEntities, block.getFloorX(), block.getFloorY(), block.getFloorZ());
                        if (entity != null) {
                            break;
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }

        return entity;
    }

    private static EntityInteractable getEntityAtPosition(Entity[] nearbyEntities, int x, int y, int z) {
        for (Entity nearestEntity : nearbyEntities) {
            if (nearestEntity.getFloorX() == x && nearestEntity.getFloorY() == y && nearestEntity.getFloorZ() == z
                    && nearestEntity instanceof EntityInteractable
                    && ((EntityInteractable) nearestEntity).canDoInteraction()) {
                return (EntityInteractable) nearestEntity;
            }
        }
        return null;
    }

    public void checkNetwork() {
        this.drainChunkRetries();

        if (this.protocol < ProtocolInfo.v1_16_100 && !this.isOnline()) {
            return;
        }

        if (!this.isOnline()) {
            return;
        }

        Level nowLevel = this.getLevel();
        nowLevel.providerLock.readLock().lock();

        try {
            int curChunkX = this.getChunkX();
            int curChunkZ = this.getChunkZ();
            // 跨区块或转向>45° 立即重排(等价 PNX),不等 nextChunkOrderRun
            // Reorder on cross-chunk or turn>45° (cf. PNX), not waiting for nextChunkOrderRun
            boolean crossedChunk = curChunkX != this.lastOrderChunkX || curChunkZ != this.lastOrderChunkZ;
            double yawDelta = this.yaw - this.lastOrderYaw;
            yawDelta = ((yawDelta + 180) % 360 + 360) % 360 - 180;   // 归一到 [-180,180) / wrap to [-180,180)
            boolean turned = !Double.isNaN(this.lastOrderYaw) && Math.abs(yawDelta) > 45.0;
            if (this.nextChunkOrderRun-- <= 0 || this.chunk == null || crossedChunk || turned) {
                this.orderChunks();
            }

            if (this.blobCacheState != null) {
                int expired = this.blobCacheState.closeExpired(this.server.getTick(), BLOB_TRANSACTION_TIMEOUT_TICKS);
                if (expired > 0) {
                    log.debug("{}({}): force-closed {} expired client cache transactions/tracked blobs", this.getName(), this.getId(), expired);
                }
            }

            // miss 补发先排空：兑现的是已发出的哈希引用，子区块队列可多等一 tick；
            // 随后子区块：先发送异步已完成的应答（预算/字节账本内），再按 in-flight 余量提交延期请求
            // / Miss backlog drains first: it fulfills already-sent hash references,
            // while the sub-chunk queue can wait another tick; then sub-chunks: async
            // completions are sent first (within the entry/byte ledgers), then deferred
            // requests are submitted with the remaining in-flight credit
            ClientCacheBlobStatusProcessor.drainDeferredMissResponses(this.playerHandle);

            if (this.chunkTransfer != null) this.chunkTransfer.tick();
            SubChunkRequestProcessor.tickRequests(this.playerHandle);

            if (!this.loadQueue.isEmpty() || !this.spawned) {
                this.sendNextChunk();
            }
            if (this.teleportPosition != null && this.spawned && this.level == nowLevel
                    && (this.awaitingWorldLanding || this.pendingWorldPosition != null || nowLevel.tickRateCounter > 1)) {
                nowLevel.sendPendingLandingChunk(this);
            }
            if (this.pendingWorldPosition != null && this.level == nowLevel) {
                this.flushWorldPosition();
            }
        } finally {
            nowLevel.providerLock.readLock().unlock();
        }
        if (this.level == nowLevel) this.finishViewDelivery();
    }

    private void flushWorldPosition() {
        int tick = this.server.getTick();
        long landing = Level.chunkHash(this.getChunkX(), this.getChunkZ());
        // 旧地形会把玩家挤进相邻区块。仅等待重叠的落脚列，避免生成失败时一直阻塞传送。
        // Old terrain can push the player across a chunk boundary. Bound the wait if generation stalls.
        if (this.usedChunks.get(landing) == Boolean.FALSE && this.needsFullChunkReplacement(landing)
                && tick - this.pendingWorldPositionTick < DATA_WAIT_TICKS
                && (this.loadQueue.contains(landing) || this.level.hasChunkRequest(this, landing))) return;

        MovePlayerPacket position = this.pendingWorldPosition;
        this.pendingWorldPosition = null;
        this.networkSession.sendPacket(position);
        if (position.mode == MovePlayerPacket.MODE_TELEPORT) {
            this.lastTeleportTick = tick;
            if (PlayerChunkTransfer.needsNetEaseViewSync(this.gameVersion)) this.netEaseWorldLanding = this.forceMovement;
        }
    }

    private static double horizontalCorrectionErrorSquared(Vector3 position, Vector3 target) {
        // 远坐标的舍入误差可能超过确认半径，只消除实际下发坐标的精确回显误差。
        // At long distances rounding can exceed the acknowledgement radius. Only discount an exact wire echo.
        if (position.x == (float) target.x && position.z == (float) target.z) return 0;
        double dx = position.x - target.x;
        double dz = position.z - target.z;
        return dx * dx + dz * dz;
    }

    private static boolean matchesCorrection(Vector3 position, Vector3 target) {
        double dy = position.y - target.y;
        return horizontalCorrectionErrorSquared(position, target) + dy * dy <= 0.1;
    }

    private boolean overlapsRestoredComposter(Vector3 position) {
        // 桶内的可移动范围比位置确认半径小，留在桶壁内的旧输入不能确认纠正。
        // The bin is narrower than the acknowledgement radius. A stale position in the rim cannot confirm a reset.
        if (this.nextPistonResetTick == 0 || !this.checksMovementCollision()) return false;
        Block block = level.getBlock(getFloorX(), getFloorY(), getFloorZ(), false);
        if (!(this.blockView.forCollision(block) instanceof BlockComposter bin)) return false;
        AxisAlignedBB body = playerContactBox(this.clientBody(), position.x, position.z);
        return bin.collidesWithBB(body.offset(position.x - this.x, position.y - this.y, position.z - this.z));
    }

    private boolean acceptsMovementPosition(Vector3 position, boolean revert) {
        if (this.forceMovement == null || !revert && matchesCorrection(position, this.forceMovement)
                && !this.overlapsRestoredComposter(position)) {
            this.nextPistonResetTick = 0;
            return true;
        }
        // 回拉到底座顶面后，尚在途中的下落包不应连续打断客户端。仍拒绝旧坐标，超时重发。
        // After a piston correction, reject in-flight positions without resetting every frame. Retry on timeout.
        if (!revert && this.nextPistonResetTick != 0) {
            int tick = this.server.getTick();
            if (tick < this.nextPistonResetTick) return false;
            this.nextPistonResetTick = tick + FLIGHT_SAMPLE_GAP_TICKS;
        }
        this.sendPosition(this.forceMovement, MovePlayerPacket.MODE_RESET);
        return false;
    }

    private boolean awaitingTeleportPosition(Vector3 position) {
        if (this.lastTeleportTick == -1 || this.forceMovement == null) return false;
        // 没有确认位时，首个到达终点的坐标即为确认。lastXYZ 已是终点，不能用它过滤旧包。
        // Without an ACK bit the destination confirms the teleport. lastXYZ already holds that destination.
        if (!matchesCorrection(position, this.forceMovement)) return this.server.getTick() - this.lastTeleportTick < 20;
        this.lastTeleportTick = -1;
        return false;
    }

    @OnlyNetEase
    private boolean discardWorldPrediction(PlayerAuthInputPacket input, Vector3 position) {
        Location landing = this.netEaseWorldLanding;
        boolean idle = this.riding == null && this.horizontalImpulse == null
                && input.getMotion() != null && input.getMotion().lengthSquared() == 0;
        if (this.forceMovement == landing && this.lastTeleportTick != -1) {
            if (input.getInputData().contains(AuthInputAction.HANDLE_TELEPORT)) {
                this.lastTeleportTick = -1;
                return false;
            }
            // 断流后实测确认晚到 157 tick。只为仍在回报旧位置的静止玩家延长等待。
            // After a blackout the acknowledgement took up to 157 ticks. Only wait longer for idle, stale input.
            int age = this.server.getTick() - this.lastTeleportTick;
            if (age < TELEPORT_ACK_TICKS) return true;
            if (idle && age < WORLD_TELEPORT_ACK_TICKS && !matchesCorrection(position, landing)) return true;
        }

        this.netEaseWorldLanding = null;
        if (!idle || this.forceMovement != null || this.lastTeleportTick != -1) return false;
        if (this.x != landing.x || this.z != landing.z) return false;
        // 确认包回显目标，下一帧才会模拟旧地形碰撞。不能据此把视距中心移到邻列。
        // The acknowledgement echoes the target. The first simulated frame can still collide with old terrain.
        if (horizontalCorrectionErrorSquared(position, landing) > 0.1) this.forceMovement = landing;
        return false;
    }

    @OnlyNetEase
    void finishViewDelivery() {
        if (!this.connected) return;
        if (this.sendingViewChunks && this.spawned && this.resumeWorldViewTick == 0
                && this.loadQueue.isEmpty() && !this.usedChunks.containsValue(Boolean.FALSE)
                && (this.chunkTransfer == null || !this.chunkTransfer.hasPendingRefreshes())) {
            this.sendingViewChunks = false;
        }
        if (this.joinRecipeDeadline != null && (!this.sendingViewChunks
                || this.server.getTick() - this.joinRecipeDeadline >= 0)) {
            this.joinRecipeDeadline = null;
            this.server.sendRecipeList(this);
        }
    }

    public boolean canInteract(Vector3 pos, double maxDistance) {
        return this.canInteract(pos, maxDistance, 6.0);
    }

    public boolean canInteract(Vector3 pos, double maxDistance, double maxDiff) {
        if (this.distanceSquared(pos) > maxDistance * maxDistance) {
            return false;
        }

        Vector2 dV = this.getDirectionPlane();
        return (dV.dot(new Vector2(pos.x, pos.z)) - dV.dot(new Vector2(this.x, this.z))) >= -maxDiff;
    }

    private void tickEndPortal(boolean touching) {
        if (!touching || !this.server.endEnabled) {
            this.inEndPortalTicks = 0;
            this.pendingEndPortalOrigin = null;
            return;
        }
        if (++this.inEndPortalTicks == 1) {
            this.pendingEndPortalOrigin = this.level;
            EntityPortalEnterEvent event = new EntityPortalEnterEvent(this, EntityPortalEnterEvent.PortalType.END);
            this.server.getPluginManager().callEvent(event);
            if (event.isCancelled()) {
                this.pendingEndPortalOrigin = null;
            }
        }
        if (this.pendingEndPortalOrigin == null) {
            return;
        }
        if (this.pendingEndPortalOrigin != this.level || !this.isOnline() || !this.isAlive() || this.isSpectator()) {
            this.pendingEndPortalOrigin = null;
            return;
        }
        if (this.level.getDimension() == Level.DIMENSION_THE_END) {
            this.pendingEndPortalOrigin = null;
            if (this.server.vanillaPortals && this.getSpawn().getLevel().getDimension() == Level.DIMENSION_OVERWORLD) {
                this.teleport(this.getSpawn(), TeleportCause.END_PORTAL);
            } else {
                this.teleport(this.server.getDefaultLevel().getSafeSpawn(), TeleportCause.END_PORTAL);
            }
            return;
        }
        this.enterEnd(this.level);
    }

    private void enterEnd(Level origin) {
        Level end = this.server.getLevelByName("the_end");
        if (end == null || end.getProvider() == null) {
            this.pendingEndPortalOrigin = null;
            return;
        }
        Vector3 spawn = End.spawnPoint();
        int x = spawn.getFloorX();
        int z = spawn.getFloorZ();
        for (int cx = (x - 2) >> 4; cx <= (x + 2) >> 4; cx++) {
            for (int cz = (z - 2) >> 4; cz <= (z + 2) >> 4; cz++) {
                if (!end.populateChunk(cx, cz, true) || this.pendingEndPortalOrigin != origin) {
                    return;
                }
            }
        }
        this.pendingEndPortalOrigin = null;
        Position destination = new Position(x + 0.5, spawn.y - 1, z + 0.5, end);
        if (!this.teleport(destination, TeleportCause.END_PORTAL) || this.level != end
                || this.x != destination.x || this.z != destination.z || Math.abs(this.y - destination.y) > 0.0001) {
            return;
        }
        if (!this.namedTag.getBoolean("HasEnteredEnd")) {
            // 旧存档可能只有成就记录。 / Older saves may only have the achievement.
            if (!this.hasAchievement("theEnd")) {
                new PopulatorEndPlatform().place(end);
            }
            this.namedTag.putBoolean("HasEnteredEnd", true);
        }
        if (origin.getDimension() == Level.DIMENSION_OVERWORLD) {
            this.awardAchievement("theEnd");
        }
    }

    private boolean canInteractEntity(Vector3 pos, double maxDistance) {
        double pointX = pos.x;
        double pointZ = pos.z;
        double distanceSquared;
        if (pos instanceof Entity entity && !(entity instanceof Player) && entity.boundingBox != null) {
            // A big body puts its visible head and tail far away from the centre point: the
            // bounding box can extend well beyond the entity position. Measured from the
            // centre, a hit on the head was farther than the
            // reach even though the sword touched the model, and the facing check refused a
            // player who faced the head while the centre was behind his back. The hit is
            // measured to the nearest point of the bounding box instead; a player standing
            // inside the body is at distance zero. Players keep the centre measurement so the
            // PvP reach does not change by a single block.
            AxisAlignedBB box = entity.boundingBox;
            double eyeY = this.y + this.getEyeHeight();
            double nearestX = NukkitMath.clamp(this.x, box.getMinX(), box.getMaxX());
            double nearestY = NukkitMath.clamp(eyeY, box.getMinY(), box.getMaxY());
            double nearestZ = NukkitMath.clamp(this.z, box.getMinZ(), box.getMaxZ());
            double dx = nearestX - this.x;
            double dy = nearestY - eyeY;
            double dz = nearestZ - this.z;
            distanceSquared = dx * dx + dy * dy + dz * dz;
            pointX = nearestX;
            pointZ = nearestZ;
            if (distanceSquared > maxDistance * maxDistance) {
                return false;
            }
            // A big body overlaps terrain and encloses players standing next to it, so the
            // client reports a hit while the crosshair rests on a wall.
            // The swing has to reach the body without crossing a block; see MeleeLineOfSight.
            Vector3 look = this.getDirectionVector();
            Level level = this.level;
            if (!MeleeLineOfSight.clear(this.x, eyeY, this.z, look.x, look.y, look.z, box, maxDistance,
                    (bx, by, bz) -> {
                        Block block = level.getBlock(bx, by, bz, false);
                        if (block == null || block.getId() == BlockID.AIR || block.canPassThrough()) {
                            return null;
                        }
                        return block.getBoundingBox();
                    })) {
                return false;
            }
        } else {
            distanceSquared = this.distanceSquared(pos);
        }
        if (distanceSquared > maxDistance * maxDistance) {
            return false;
        }

        Vector2 dV = this.getDirectionPlane();
        return (dV.dot(new Vector2(pointX, pointZ)) - dV.dot(new Vector2(this.x, this.z))) >= -0.87;
    }

    protected void processLogin() {
        String lowerName = this.username.toLowerCase(Locale.ROOT);
        if (!this.server.isWhitelisted(lowerName)) {
            this.kick(PlayerKickEvent.Reason.NOT_WHITELISTED, server.whitelistReason);
            return;
        } else if (this.isBanned()) {
            String reason = this.server.getNameBans().getEntires().get(lowerName).getReason();
            this.kick(PlayerKickEvent.Reason.NAME_BANNED, "You are banned!" + (reason.isEmpty() ? "" : (" Reason: " + reason)));
            return;
        } else if (!server.strongIPBans && this.server.getIPBans().isBanned(this.getAddress())) {
            this.kick(PlayerKickEvent.Reason.IP_BANNED, "Your IP is banned!");
            return;
        }

        for (Player p : new ArrayList<>(this.server.playerList.values())) {
            if (p != this && p.username != null) {
                if (p.username.equalsIgnoreCase(this.username)) {
                    if (this.server.isDuplicateLoginKeepingExistingSession()) {
                        // The session that is already in the world stays and the newcomer is the one
                        // that is refused: closing the older session hands the world to whoever knocks
                        // last, so a player carrying loot loses it to a stranger reusing the nickname.
                        // A stale session still times out by itself.
                        this.close("", "disconnectionScreen.loggedinOtherLocation");
                        return;
                    }
                    p.close("", "disconnectionScreen.loggedinOtherLocation");
                    break;
                }
                if (this.getUniqueId().equals(p.getUniqueId())) {
                    if (this.server.isDuplicateLoginKeepingExistingSession()) {
                        this.server.getLogger().warning("Refused the login of " + this.username + ": "
                                + p.getName() + " is already playing under identity " + this.getUniqueId());
                        this.close("", "disconnectionScreen.loggedinOtherLocation");
                        return;
                    }
                    this.server.getLogger().warning("Evicting " + p.getName() + " as a duplicate login of "
                            + this.username + ": both resolved to identity " + this.getUniqueId());
                    p.close("", "disconnectionScreen.loggedinOtherLocation");
                    break;
                }
            }
        }

        CompoundTag nbt;
        File legacyDataFile = new File(server.getDataPath() + "players/" + lowerName + ".dat");
        File dataFile = new File(server.getDataPath() + "players/" + this.uuid.toString() + ".dat");
        if (this.server.savePlayerDataByUuid) {
            if (!loginChainData.isXboxAuthed() && !dataFile.exists()) {
                // The identity of unauthenticated players is no longer taken from the client, so
                // data saved under their previous UUID has to follow them over — unless the name
                // was last used by an Xbox authenticated account, whose data must stay with it.
                Optional<Server.NameEntry> previousIdentity = this.server.lookupNameEntry(lowerName);
                boolean authedOwner = previousIdentity.isPresent()
                        && previousIdentity.get().provenance() == Server.NameProvenance.XBOX_AUTHED;
                if (authedOwner) {
                    this.server.getLogger().info("Not migrating player data for " + this.username
                            + ": the name was last used by an Xbox authenticated account");
                } else if (previousIdentity.isPresent() && this.server.migratePlayerData(previousIdentity.get().uuid(), this.uuid)
                        == PlayerDataMigrator.Result.FAILED) {
                    this.server.getLogger().warning("Aborted login of " + this.username + ": player data migration from "
                            + previousIdentity.get().uuid() + " to " + this.uuid + " failed and will be retried");
                    this.close("", "Failed to load your player data, please reconnect");
                    return;
                }
            }
            boolean dataFound = dataFile.exists();
            if (!dataFound && legacyDataFile.exists()) {
                // 按名直读，不经查找表解析——否则条目指向认证账户或塌缩身份时绕过守卫
                // Read by name directly; lookup resolution would bypass the migration guards
                nbt = this.server.getLegacyPlayerDataByName(lowerName);
                if (!legacyDataFile.delete()) {
                    this.server.getLogger().warning("Could not delete legacy player data for " + this.username);
                }
            } else {
                nbt = this.server.getOfflinePlayerData(this.uuid, !dataFound);
            }
        } else {
            boolean legacyMissing = !legacyDataFile.exists();
            if (legacyMissing && dataFile.exists()) {
                nbt = this.server.getOfflinePlayerData(this.uuid, false);
            } else {
                nbt = this.server.getOfflinePlayerData(lowerName, legacyMissing);
            }
        }

        if (nbt == null) {
            this.close(this.getLeaveMessage(), "Invalid data");
            return;
        }

        if (loginChainData.isXboxAuthed() || !server.xboxAuth) {
            server.updateName(this.uuid, this.username, loginChainData.isXboxAuthed());
        }

        this.playedBefore = (nbt.getLong("lastPlayed") - nbt.getLong("firstPlayed")) > 1;

        nbt.putString("NameTag", this.username);

        this.setExperience(nbt.getInt("EXP"), nbt.getInt("expLevel"));

        if (this.server.getForceGamemode()) {
            this.gamemode = this.server.getGamemode();
            nbt.putInt("playerGameType", this.gamemode);
        } else {
            this.gamemode = nbt.getInt("playerGameType") & 0x03;
        }

        this.adventureSettings = new AdventureSettings(this)
                .set(Type.WORLD_IMMUTABLE, isSpectator())
                .set(Type.MINE, !isSpectator())
                .set(Type.BUILD, !isSpectator())
                .set(Type.NO_PVM, this.isSpectator())
                .set(Type.AUTO_JUMP, true)
                .set(Type.ALLOW_FLIGHT, isCreative() || isSpectator())
                .set(Type.NO_CLIP, isSpectator())
                .set(Type.FLYING, isSpectator());

        this.noClip = isSpectator();

        Level level;
        if ((level = this.server.getLevelByName(nbt.getString("Level"))) == null || nbt.getShort("Health") < 1) {
            this.setLevel(this.server.getDefaultLevel());
            nbt.putString("Level", this.level.getName());
            Position sp = this.level.getSpawnLocation();
            nbt.getList("Pos", DoubleTag.class)
                    .add(0, new DoubleTag("0", sp.x))
                    .add(1, new DoubleTag("1", sp.y))
                    .add(2, new DoubleTag("2", sp.z));
        } else {
            this.setLevel(level);
        }

        if (nbt.contains("SpawnLevel")) {
            Level spawnLevel = server.getLevelByName(nbt.getString("SpawnLevel"));
            if (spawnLevel != null) {
                this.spawnPosition = new Position(
                        nbt.getInt("SpawnX"),
                        nbt.getInt("SpawnY"),
                        nbt.getInt("SpawnZ"),
                        level
                );
            }
        }

        if (nbt.contains("SpawnBlockLevel")) {
            Level spawnBlockLevel = server.getLevelByName(nbt.getString("SpawnBlockLevel"));
            if (nbt.contains("SpawnBlockPositionX") && nbt.contains("SpawnBlockPositionY") && nbt.contains("SpawnBlockPositionZ")) {
                this.spawnBlockPosition = new Position(nbt.getInt("SpawnBlockPositionX"), nbt.getInt("SpawnBlockPositionY"), nbt.getInt("SpawnBlockPositionZ"), spawnBlockLevel);
            }
        }

        this.timeSinceRest = nbt.getInt("TimeSinceRest");

        ListTag<StringTag> fogIdentifiers = nbt.getList("fogIdentifiers", StringTag.class);
        ListTag<StringTag> userProvidedFogIds = nbt.getList("userProvidedFogIds", StringTag.class);
        for (int i = 0; i < fogIdentifiers.size(); i++) {
            this.fogStack.add(i, new PlayerFogPacket.Fog(Identifier.tryParse(fogIdentifiers.get(i).data), userProvidedFogIds.get(i).data));
        }


        for (Tag achievement : nbt.getCompound("Achievements").getAllTags()) {
            if (!(achievement instanceof ByteTag)) {
                continue;
            }

            if (((ByteTag) achievement).getData() > 0) {
                this.achievements.add(achievement.getName());
            }
        }

        nbt.putLong("lastPlayed", System.currentTimeMillis() / 1000);

        UUID uuid = getUniqueId();
        nbt.putLong("UUIDLeast", uuid.getLeastSignificantBits());
        nbt.putLong("UUIDMost", uuid.getMostSignificantBits());
        if (loginChainData.isXboxAuthed()) {
            // 认证账户的存档带 XUID 标记，迁移器拒绝把它移交给离线身份
            // Authenticated saves carry the XUID marker; the migrator refuses to hand it to an offline identity
            String xuid = loginChainData.getXUID();
            nbt.putString("XUID", xuid == null || xuid.isEmpty() ? "authenticated" : xuid);
        }

        if (this.server.getAutoSave()) {
            if (this.server.savePlayerDataByUuid) {
                this.server.saveOfflinePlayerData(this.uuid, nbt, true);
            } else {
                this.server.saveOfflinePlayerData(this.username, nbt, true);
            }
        }

        this.sendPlayStatus(PlayStatusPacket.LOGIN_SUCCESS);

        ListTag<DoubleTag> posList = nbt.getList("Pos", DoubleTag.class);

        super.init(this.level.getChunk((int) posList.get(0).data >> 4, (int) posList.get(2).data >> 4, true), nbt);

        this.foodData = new PlayerFood(this, this.namedTag);

        // Restore warden warning state (per-player, persists across reconnect/restart)
        this.wardenWarningData.warningLevel = this.namedTag.getInt("wardenWarningLevel");
        this.wardenWarningData.lastWarningTick = this.namedTag.getLong("wardenLastWarningTick");
        this.wardenWarningData.lastShriekTick = this.namedTag.getLong("wardenLastShriekTick");

        if (this.isSpectator()) {
            this.keepMovement = true;
            this.onGround = false;
        }

        this.forceMovement = this.teleportPosition = this.getLocation();

        ResourcePacksInfoPacket infoPacket = new ResourcePacksInfoPacket();
        infoPacket.resourcePackEntries = this.server.getResourcePackManager().getResourceStack(this.gameVersion);
        ResourcePack[] behaviorPacks = this.server.getResourcePackManager().getBehaviorStack(this.gameVersion);
        if (this.protocol >= ProtocolInfo.v1_21_30) {
            // Since v1.21.30, behaviour packs are merged into the resource pack list
            ResourcePack[] resourcePacks = infoPacket.resourcePackEntries;
            ResourcePack[] merged = new ResourcePack[resourcePacks.length + behaviorPacks.length];
            System.arraycopy(resourcePacks, 0, merged, 0, resourcePacks.length);
            System.arraycopy(behaviorPacks, 0, merged, resourcePacks.length, behaviorPacks.length);
            infoPacket.resourcePackEntries = merged;
        } else {
            infoPacket.behaviourPackEntries = behaviorPacks;
        }
        if (behaviorPacks.length > 0) {
            infoPacket.hasAddonPacks = true;
        }
        infoPacket.mustAccept = this.server.getForceResources();
        this.dataPacket(infoPacket);
        this.syncLoginPhase(SessionLoginPhase.RESOURCE_PACK);
    }

    private boolean rejectIfServerFull() {
        return this.server.getOnlinePlayers().size() >= this.server.getMaxPlayers()
                && this.kick(PlayerKickEvent.Reason.SERVER_FULL, "disconnectionScreen.serverFull", false);
    }

    protected void completeLoginSequence() {
        if (this.loggedIn) {
            this.server.getLogger().debug("(BUG) Tried to call completeLoginSequence but player is already logged in");
            return;
        }

        if (this.rejectIfServerFull()) {
            return;
        }

        PlayerLoginEvent ev;
        this.server.getPluginManager().callEvent(ev = new PlayerLoginEvent(this, "Plugin reason"));
        if (ev.isCancelled()) {
            this.close(this.getLeaveMessage(), ev.getKickMessage());
            return;
        }

        Position loginPosition = compatibleSpawn(this);
        if (loginPosition == null) {
            return;
        }
        if (loginPosition != this) {
            this.setPosition(loginPosition);
            this.forceMovement = this.teleportPosition = this.getLocation();
        }

        if (this.protocol < ProtocolInfo.v1_2_0) {
            this.completeLegacyLoginSequence();
            return;
        }

        if (this.protocol >= ProtocolInfo.v1_18_30) {
            DimensionDataPacket dimensionDataPacket = DimensionDataPacket.createIfModified();
            if (dimensionDataPacket != null) {
                this.forceDataPacket(dimensionDataPacket, null);
            }
        }

        if (this.protocol >= ProtocolInfo.v1_21_120) {
            this.forceDataPacket(JigsawStructureDataPacket.getCachedPacket(), null);
        }

        if (this.protocol >= ProtocolInfo.v1_26_20_26) {
            this.forceDataPacket(VoxelShapesPacket.getCachedPacket(this.protocol), null);
        }

        StartGamePacket startGamePacket = new StartGamePacket();
        startGamePacket.entityUniqueId = this.id;
        startGamePacket.entityRuntimeId = this.id;
        startGamePacket.playerGamemode = this.getClientFriendlyGamemode(this.gamemode);
        startGamePacket.x = (float) this.x;
        startGamePacket.y = (float) this.y;
        startGamePacket.z = (float) this.z;
        startGamePacket.yaw = (float) this.yaw;
        startGamePacket.pitch = (float) this.pitch;
        startGamePacket.dimension = (byte) (this.level.getDimension() & 0xff);
        startGamePacket.worldGamemode = this.getClientFriendlyGamemode(this.gamemode);
        startGamePacket.difficulty = this.server.getDifficulty();
        startGamePacket.spawnX = this.getFloorX();
        startGamePacket.spawnY = this.getFloorY();
        startGamePacket.spawnZ = this.getFloorZ();
        startGamePacket.commandsEnabled = this.enableClientCommand;
        startGamePacket.experiments.addAll(this.getExperiments());
        startGamePacket.gameRules = this.getLevel().getGameRules();
        startGamePacket.worldName = this.getServer().getNetwork().getName();
        startGamePacket.version = this.getLoginChainData().getGameVersion();
        startGamePacket.vanillaVersion = Utils.getVersionByProtocol(this.protocol);
        if (this.getLevel().isRaining()) {
            startGamePacket.rainLevel = this.getLevel().getRainTime();
            if (this.getLevel().isThundering()) {
                startGamePacket.lightningLevel = this.getLevel().getThunderTime();
            }
        }
        startGamePacket.authoritativeMovementMode = this.getAuthoritativeMovementMode();
        startGamePacket.isServerAuthoritativeBlockBreaking = this.isServerAuthoritativeBlockBreaking();
        startGamePacket.isInventoryServerAuthoritative = this.isInventoryServerAuthoritative();
        startGamePacket.blockNetworkIdsHashed = GlobalBlockPalette.shouldUseHashedBlockNetworkIds(this.gameVersion);
        startGamePacket.playerPropertyData = EntityProperty.getPlayerPropertyCache();
        this.forceDataPacket(startGamePacket, null);

        this.loggedIn = true;
        this.syncLoginPhase(SessionLoginPhase.LOGGED_IN);
        this.server.getLogger().info(this.getServer().getLanguage().translateString("nukkit.player.logIn",
                TextFormat.AQUA + this.username + TextFormat.WHITE,
                this.getAddress(),
                String.valueOf(this.getPort()),
                this.protocol + " (" + this.gameVersion.toString() + ", " + this.getTransportName() + ")"));

        this.setDataFlag(DATA_FLAGS, DATA_FLAG_CAN_CLIMB, true, false);
        this.setDataFlag(DATA_FLAGS, DATA_FLAG_CAN_SHOW_NAMETAG, true, false);
        this.setDataProperty(new ByteEntityData(DATA_ALWAYS_SHOW_NAMETAG, 1), false);

        try {
            if (this.protocol >= ProtocolInfo.v1_8_0) {
                if (this.protocol >= ProtocolInfo.v1_12_0) {
                    if (this.protocol >= ProtocolInfo.v1_16_100) {
                        if (this.protocol >= ProtocolInfo.v1_17_0) {
                            //注册实体属性
                            for (SyncEntityPropertyPacket pk : EntityProperty.getPacketCache()) {
                                this.dataPacket(pk);
                            }
                        }
                        ItemComponentPacket itemComponentPacket = new ItemComponentPacket();
                        if (this.protocol >= ProtocolInfo.v1_21_60) {
                            Collection<ItemComponentPacket.ItemDefinition> vanillaItems = RuntimeItems.getMapping(this.gameVersion).getVanillaItemDefinitions();
                            Set<Entry<String, CustomItemDefinition>> itemDefinitions = Item.getCustomItemDefinition().entrySet();
                            List<ItemComponentPacket.ItemDefinition> entries = new ArrayList<>(vanillaItems.size() + itemDefinitions.size());
                            entries.addAll(vanillaItems);
                            if (!itemDefinitions.isEmpty()) {
                                for (Entry<String, CustomItemDefinition> entry : itemDefinitions) {
                                    try {
                                        Item item = Item.fromString(entry.getKey());
                                        CustomItemDefinition def = entry.getValue();
                                        entries.add(new ItemComponentPacket.ItemDefinition(
                                                entry.getKey(),
                                                item.getNetworkId(this.protocol),
                                                def.isComponentBased(),
                                                def.getVersion(),
                                                def.getNbt(this.protocol)
                                        ));
                                    } catch (Exception e) {
                                        log.error("ItemComponentPacket encoding error", e);
                                    }
                                }
                            }
                            for (RuntimeItemMapping.RuntimeEntry paletteEntry : RuntimeItems.getMapping(this.gameVersion).getItemPaletteEntries()) {
                                if (paletteEntry.isCustomItem() && Item.getCustomItemDefinition(paletteEntry.getIdentifier()) == null) {
                                    entries.add(new ItemComponentPacket.ItemDefinition(
                                            paletteEntry.getIdentifier(),
                                            paletteEntry.getRuntimeId(),
                                            false,
                                            2, // ItemVersion.NONE: 方块物品形态 / block item form
                                            null
                                    ));
                                }
                            }
                            itemComponentPacket.setEntries(entries);
                        } else {
                            if (!Item.getCustomItemDefinition().isEmpty()) {
                                HashMap<String, CustomItemDefinition> itemDefinition = Item.getCustomItemDefinition();
                                List<ItemComponentPacket.ItemDefinition> entries = new ArrayList<>(itemDefinition.size());
                                int i = 0;
                                for (var entry : itemDefinition.entrySet()) {
                                    try {
                                        Item item = Item.fromString(entry.getKey());
                                        CustomItemDefinition def = entry.getValue();
                                        entries.add(new ItemComponentPacket.ItemDefinition(
                                                entry.getKey(),
                                                item.getNetworkId(this.protocol),
                                                def.isComponentBased(),
                                                def.getVersion(),
                                                def.getNbt(this.protocol).putShort("minecraft:identifier", i)
                                        ));
                                        i++;
                                    } catch (Exception e) {
                                        log.error("ItemComponentPacket encoding error", e);
                                    }
                                }
                                itemComponentPacket.setEntries(entries);
                            }
                        }
                        this.dataPacket(itemComponentPacket);
                    }
                    this.dataPacket(BiomeDefinitionListPacket.getCachedPacket(this.gameVersion));
                }
                this.dataPacket(new AvailableEntityIdentifiersPacket());
            }

            if (this.protocol >= ProtocolInfo.v1_16_100) {
                this.sendSpawnPos(this);
            }
            this.getLevel().sendTime(this);

            SetDifficultyPacket difficultyPacket = new SetDifficultyPacket();
            difficultyPacket.difficulty = this.server.getDifficulty();
            this.dataPacket(difficultyPacket);

            SetCommandsEnabledPacket commandsPacket = new SetCommandsEnabledPacket();
            commandsPacket.enabled = this.isEnableClientCommand();
            this.dataPacket(commandsPacket);

            this.adventureSettings.update();

            GameRulesChangedPacket gameRulesPK = new GameRulesChangedPacket();
            gameRulesPK.gameRulesMap = level.getGameRules().getGameRules();
            this.dataPacket(gameRulesPK);

            this.server.sendFullPlayerListData(this);
            this.sendAttributes();

            if (this.protocol < ProtocolInfo.v1_16_0 && this.gamemode == Player.SPECTATOR) {
                InventoryContentPacket inventoryContentPacket = new InventoryContentPacket();
                inventoryContentPacket.inventoryId = ContainerIds.CREATIVE;
                this.dataPacket(inventoryContentPacket);
            } else {
                this.inventory.sendCreativeContents();
            }
            this.sendAllInventories();
            this.inventory.sendHeldItemIfNotAir(this);

            // BDS sends armor trim templates and materials before the CraftingDataPacket
            if (this.protocol >= ProtocolInfo.v1_19_80) {
                this.dataPacket(TrimDataPacket.getCachedPacket(this.gameVersion));
            }
            if (this.protocol < ProtocolInfo.v1_21_60) {
                this.server.sendRecipeList(this);
            }

            if (this.isEnableClientCommand()) {
                this.sendCommandData();
            }

            this.sendPotionEffects(this);

            if (this.isSpectator()) {
                this.setDataFlag(DATA_FLAGS, DATA_FLAG_SILENT, true);
                this.setDataFlag(DATA_FLAGS, DATA_FLAG_HAS_COLLISION, false);
            }
            this.sendData(this, this.dataProperties.clone());

            if (!this.server.checkOpMovement && this.isOp()) {
                this.setCheckMovement(false);
            }

            if (this.isOp() || this.hasPermission("nukkit.textcolor")) {
                this.setRemoveFormat(false);
            }

            this.server.addOnlinePlayer(this);
            this.publishNetworkReady();
        } catch (Exception e) {
            this.close("", "Internal Server Error");
            this.server.getLogger().logException(e);
        }
    }

    private void completeLegacyLoginSequence() {
        Position spawnPosition = this.getSpawn();

        this.server.addOnlinePlayer(this);
        this.loggedIn = true;
        this.syncLoginPhase(SessionLoginPhase.LOGGED_IN);

        if (this.isCreative()) {
            this.inventory.setHeldItemSlot(0);
        } else {
            this.inventory.setHeldItemSlot(this.inventory.getHotbarSlotIndex(0));
        }

        if (this.isSpectator()) {
            this.keepMovement = true;
        }

        StartGamePacket startGamePacket = new StartGamePacket();
        startGamePacket.entityUniqueId = this.id;
        startGamePacket.entityRuntimeId = this.id;
        startGamePacket.playerGamemode = this.getClientFriendlyGamemode(this.gamemode);
        startGamePacket.x = (float) this.x;
        startGamePacket.y = (float) this.y;
        startGamePacket.z = (float) this.z;
        startGamePacket.yaw = (float) this.yaw;
        startGamePacket.pitch = (float) this.pitch;
        startGamePacket.seed = -1;
        startGamePacket.dimension = (byte) (this.level.getDimension() & 0xff);
        startGamePacket.worldGamemode = this.getClientFriendlyGamemode(this.gamemode);
        startGamePacket.difficulty = this.server.getDifficulty();
        startGamePacket.spawnX = spawnPosition.getFloorX();
        startGamePacket.spawnY = spawnPosition.getFloorY();
        startGamePacket.spawnZ = spawnPosition.getFloorZ();
        startGamePacket.hasAchievementsDisabled = true;
        startGamePacket.dayCycleStopTime = -1;
        startGamePacket.eduMode = false;
        startGamePacket.commandsEnabled = this.isEnableClientCommand();
        startGamePacket.gameRules = this.getLevel().getGameRules();
        startGamePacket.levelId = "";
        startGamePacket.worldName = this.getServer().getNetwork().getName();
        startGamePacket.version = this.getLoginChainData().getGameVersion();
        startGamePacket.vanillaVersion = Utils.getVersionByProtocol(this.protocol);
        this.forceDataPacket(startGamePacket, null);

        this.server.getLogger().info(this.getServer().getLanguage().translateString("nukkit.player.logIn",
                TextFormat.AQUA + this.username + TextFormat.WHITE,
                this.getAddress(),
                String.valueOf(this.getPort()),
                this.protocol + " (" + this.gameVersion.toString() + ", " + this.getTransportName() + ")"));

        this.setDataFlag(DATA_FLAGS, DATA_FLAG_CAN_CLIMB, true, false);
        this.setDataFlag(DATA_FLAGS, DATA_FLAG_CAN_SHOW_NAMETAG, true, false);
        this.setDataProperty(new ByteEntityData(DATA_ALWAYS_SHOW_NAMETAG, 1), false);

        try {
            this.getLevel().sendTime(this);
            this.sendAttributes();
            this.inventory.sendCreativeContents();
            this.server.sendFullPlayerListData(this);
            this.server.sendRecipeList(this);

            if (this.isEnableClientCommand()) {
                this.sendCommandData();
            }

            if (this.isOp() || this.hasPermission("nukkit.textcolor")) {
                this.setRemoveFormat(false);
            }

            this.forceMovement = this.getLocation();
            this.teleportPosition = this.getLocation();
            this.publishNetworkReady();
        } catch (Exception e) {
            this.close("", "Internal Server Error");
            this.server.getLogger().logException(e);
        }
    }

    private boolean acceptLoginProtocol(LoginPacket login) {
        // 不支持的协议会跳过用户名解码，断开连接时仍需使用原始协议号。
        // Unsupported protocols skip username decoding but still need the wire protocol for disconnect.
        this.protocol = login.getProtocol();
        GameVersion version = login.getGameVersion();
        if (version != null && this.gameVersion != version) {
            this.gameVersion = version;
            this.syncGameVersion(version);
        }
        if (version == null || !ProtocolInfo.SUPPORTED_PROTOCOLS.contains(this.protocol)) {
            this.close("", "You are running unsupported Minecraft version");
            this.server.getLogger().debug("Disconnected with unsupported protocol " + this.protocol);
            return false;
        }
        return true;
    }

    static Item getBlockPickItem(Block block, boolean addUserData) {
        Item item;
        if (block instanceof BlockShulkerBox box) {
            // Picking a new box must not duplicate the original item's plugin data.
            item = box.toPickItem();
        } else if (block instanceof BlockCommandBlock || block instanceof BlockStructureBlock
                || block instanceof BlockDaylightDetector || block instanceof BlockShelf) {
            // 拾取保留方块 ID（包括反向传感器），朝向、供电等状态由新位置决定。
            item = Item.getBlockItem(block.getId());
        } else {
            item = block.toItem();
        }
        if (!addUserData) {
            return item;
        }
        BlockEntity tile = block.getLevel().getBlockEntityIfLoaded(block);
        CompoundTag nbt = tile == null ? null : tile.getCleanedNBT();
        if (nbt == null) {
            return item;
        }
        nbt.remove(BlockShulkerBox.SOURCE_ITEM_TAG);
        if (!nbt.isEmpty()) {
            item.setCustomBlockData(nbt);
            item.setLore("+(DATA)");
        }
        return item;
    }

    public void handleDataPacket(DataPacket packet) {
        if (!connected) {
            return;
        }

        int pid = packet.packetId();
        SessionLoginPhase loginPhase = this.getCurrentLoginPhase();
        if (!loginVerified && !isPreLoginVerifiedPacketAllowed(loginPhase, pid)) {
            server.getLogger().warning("Ignoring " + packet.getClass().getSimpleName() + " from " + getAddress() + " due to player not verified yet");
            if (unverifiedPackets++ > 100) {
                this.close("", "Too many failed login attempts");
            }
            return;
        }

        if (!loggedIn && !isPreLoginPacketAllowed(loginPhase, pid)) {
            server.getLogger().warning("Ignoring " + packet.getClass().getSimpleName() + " from " + username + " due to player not logged in yet");
            return;
        }

        if (packet.protocol == Integer.MAX_VALUE) {
            packet.protocol = this.protocol;
            packet.gameVersion = this.gameVersion;
        }

        DataPacketReceiveEvent ev = new DataPacketReceiveEvent(this, packet);
        this.server.getPluginManager().callEvent(ev);
        if (ev.isCancelled()) {
            return;
        }

        if (Nukkit.DEBUG > 2 /*&& !server.isIgnoredPacket(packet.getClass())*/) {
            log.trace("Inbound {}: {}", this.getName(), packet);
        }

        if (pid == ProtocolInfo.RESOURCE_PACKS_READY_FOR_VALIDATION_PACKET) {
            if (this.networkSession != null && this.networkSession.getState() != null) {
                this.networkSession.getState().getLogin().touchActivity();
            }
            return;
        }

        if (DataPacketManager.tryProcessPacket(this.playerHandle, packet)) {
            return;
        }

        // The remaining switch only accepts unsigned-byte legacy packet IDs.
        // Modern packets without a processor intentionally have no legacy pid().
        if (pid > 0xff) {
            return;
        }

        byte pidOld;
        try {
            pidOld = packet.pid();
        } catch (UnsupportedOperationException e) {
            return;
        }
        packetswitch:
        switch (pidOld) {
            case ProtocolInfo.LOGIN_PACKET:
                if (this.loginPacketReceived) {
                    this.close("", "Invalid login packet");
                    return;
                }

                this.syncLoginPacketReceived(true);
                this.networkSession.endLegacyInboundCompressionGraceWindow();
                this.syncLoginPhase(SessionLoginPhase.LOGIN_RECEIVED);

                LoginPacket loginPacket = (LoginPacket) packet;
                if (!this.acceptLoginProtocol(loginPacket)) {
                    break;
                }

                switch (this.server.spaceMode) {
                    case 0:
                        if (TextFormat.clean(loginPacket.username).contains(" ")) {
                            this.close("", "Invalid name (please remove spaces)");
                            return;
                        }
                        this.unverifiedUsername = TextFormat.clean(loginPacket.username);
                        break;
                    case 2:
                        if (protocol >= ProtocolInfo.v1_16_0) {
                            this.unverifiedUsername = Optional.ofNullable(TextFormat.clean(loginPacket.username))
                                    .map(s -> s.replace(" ", "_"))
                                    .orElse(null);
                        } else {
                            // There are compatibility issues in <1.16, ignore
                            this.unverifiedUsername = TextFormat.clean(loginPacket.username);
                        }
                        break;
                    default:
                        this.unverifiedUsername = TextFormat.clean(loginPacket.username);
                        break;
                }

                if (Server.getInstance().netEaseMode) {
                    if (Server.getInstance().onlyNetEaseMode && !this.gameVersion.isNetEase()) {
                        this.close("", "You are running unsupported Minecraft version");
                        this.server.getLogger().debug(this.unverifiedUsername + " disconnected with protocol (Reason:SupportedProtocols) " + this.gameVersion);
                        break;
                    }
                } else if (this.gameVersion.isNetEase()) {
                    this.close("", "You are running unsupported Minecraft version");
                    this.server.getLogger().debug(this.unverifiedUsername + " disconnected with protocol (Reason:SupportedProtocols) " + this.gameVersion);
                    break;
                }

                if (this.protocol < server.minimumProtocol) {
                    this.close("", "Multiversion support for this Minecraft version is disabled");
                    this.server.getLogger().debug(this.unverifiedUsername + " disconnected with protocol (Reason:minimumProtocol) " + this.gameVersion);
                    break;
                } else if (this.server.maximumProtocol >= Math.max(0, this.server.minimumProtocol) && this.protocol > this.server.maximumProtocol) {
                    this.close("", "Support for this Minecraft version is not enabled");
                    this.server.getLogger().debug(this.unverifiedUsername + " disconnected with unsupported protocol (Reason:maximumProtocol) " + this.gameVersion);
                    break;
                }

                if (loginPacket.skin == null) {
                    this.close("", "disconnectionScreen.invalidSkin");
                    return;
                }

                if (this.rejectIfServerFull()) {
                    return;
                }

                beginLoginVerification(loginPacket, LoginChainVerifier.shared());
                break;
            case ProtocolInfo.RESOURCE_PACK_CLIENT_RESPONSE_PACKET:
                ResourcePackClientResponsePacket responsePacket = (ResourcePackClientResponsePacket) packet;
                switch (responsePacket.responseStatus) {
                    case ResourcePackClientResponsePacket.STATUS_REFUSED:
                        this.close("", "disconnectionScreen.noReason");
                        break;
                    case ResourcePackClientResponsePacket.STATUS_SEND_PACKS:
                        this.pendingResourcePacks.clear();
                        for (ResourcePackClientResponsePacket.Entry entry : responsePacket.packEntries) {
                            ResourcePack resourcePack = this.server.getResourcePackManager().getPackById(entry.uuid);
                            if (resourcePack == null) {
                                this.close("", "disconnectionScreen.resourcePack");
                                break;
                            }

                            ResourcePackDataInfoPacket dataInfoPacket = new ResourcePackDataInfoPacket();
                            dataInfoPacket.packId = resourcePack.getPackId();
                            dataInfoPacket.packVersion = resourcePack.getPackVersion();
                            dataInfoPacket.maxChunkSize = RESOURCE_PACK_CHUNK_SIZE;
                            dataInfoPacket.chunkCount = MathHelper.ceil(resourcePack.getPackSize() / (float) RESOURCE_PACK_CHUNK_SIZE);
                            dataInfoPacket.compressedPackSize = resourcePack.getPackSize();
                            dataInfoPacket.sha256 = resourcePack.getSha256();
                            if (resourcePack.isBehaviourPack()) {
                                dataInfoPacket.type = ResourcePackDataInfoPacket.TYPE_BEHAVIOR;
                            } else {
                                dataInfoPacket.type = protocol < ProtocolInfo.v1_13_0 ? 1 : ResourcePackDataInfoPacket.TYPE_RESOURCE;
                            }
                            this.dataPacket(dataInfoPacket);
                        }
                        break;
                    case ResourcePackClientResponsePacket.STATUS_HAVE_ALL_PACKS:
                        ResourcePackStackPacket stackPacket = new ResourcePackStackPacket();
                        stackPacket.mustAccept = this.server.getForceResources() && !this.server.forceResourcesAllowOwnPacks;
                        stackPacket.resourcePackStack = this.server.getResourcePackManager().getResourceStack(this.gameVersion);
                        stackPacket.behaviourPackStack = this.server.getResourcePackManager().getBehaviorStack(this.gameVersion);
                        stackPacket.experiments.addAll(this.getExperiments());
                        this.dataPacket(stackPacket);
                        break;
                    case ResourcePackClientResponsePacket.STATUS_COMPLETED:
                        this.syncShouldLogin(true);
                        this.syncLoginPhase(SessionLoginPhase.READY_TO_LOGIN);

                        if (this.preLoginEventTask.isFinished()) {
                            this.preLoginEventTask.onCompletion(server);
                        }
                        break;
                }
                break;
            case ProtocolInfo.MOVE_PLAYER_PACKET:
                if (this.teleportPosition != null || !this.spawned || this.isMovementServerAuthoritative() || this.isLockMovementInput()) {
                    break;
                }

                MovePlayerPacket movePlayerPacket = (MovePlayerPacket) packet;
                if (!Float.isFinite(movePlayerPacket.x) || !Float.isFinite(movePlayerPacket.y) || !Float.isFinite(movePlayerPacket.z)
                        || !Float.isFinite(movePlayerPacket.yaw) || !Float.isFinite(movePlayerPacket.pitch) || !Float.isFinite(movePlayerPacket.headYaw)) {
                    server.getLogger().debug(username + ": infinite move player position");
                    break;
                }
                Vector3 newPos = new Vector3(movePlayerPacket.x, movePlayerPacket.y - this.getBaseOffset(), movePlayerPacket.z);
                if (this.awaitingTeleportPosition(newPos)) break;
                double dis = newPos.distanceSquared(this);

                if (this.forceMovement == null && this.newPosition == null && dis == 0
                        && movePlayerPacket.yaw % 360 == this.yaw && movePlayerPacket.pitch % 360 == this.pitch) {
                    this.recordMovementInput(0, false);
                    break;
                }

                double legacyMoveDistanceLimitSquared = movementSanityLimitSquared(MOVEMENT_PACKET_LIMIT_SQUARED);
                if (dis > legacyMoveDistanceLimitSquared && !this.allowsLongMovement(newPos, this.nextMovementSteps())) {
                    if (this.lastTeleportTick + 30 < this.server.getTick()) {
                        this.sendPosition(this.getLocation(), MovePlayerPacket.MODE_RESET);
                        log.debug("{}: move {} > {}", username, dis, legacyMoveDistanceLimitSquared);
                    }
                    break;
                }

                boolean revert = false;
                if (!this.isAlive() || !this.spawned) {
                    revert = true;
                    this.forceMovement = this.getLocation();
                }

                if (this.acceptsMovementPosition(newPos, revert)) {

                    movePlayerPacket.yaw %= 360;
                    movePlayerPacket.headYaw %= 360;
                    movePlayerPacket.pitch %= 360;

                    if (movePlayerPacket.yaw < 0) {
                        movePlayerPacket.yaw += 360;
                    }
                    if (movePlayerPacket.headYaw < 0) {
                        movePlayerPacket.headYaw += 360;
                    }

                    this.setRotation(movePlayerPacket.yaw, movePlayerPacket.pitch, movePlayerPacket.headYaw);
                    this.recordMovementInput(0, this.pendingJumpTick == this.server.getTick());
                    this.newPosition = newPos;
                    this.forceMovement = null;
                }
                break;
            case ProtocolInfo.PLAYER_AUTH_INPUT_PACKET:
                PlayerAuthInputPacket authPacket = (PlayerAuthInputPacket) packet;
                Vector3f inputPos = authPacket.getPosition();
                if (!Float.isFinite(inputPos.x) || !Float.isFinite(inputPos.y) || !Float.isFinite(inputPos.z)
                        || !Float.isFinite(authPacket.getYaw()) || !Float.isFinite(authPacket.getPitch()) || !Float.isFinite(authPacket.getHeadYaw())) {
                    server.getLogger().debug(username + ": infinite input position");
                    return;
                }
                this.handleAuthInputItemStackRequest(authPacket);

                if (!this.isMovementServerAuthoritative()) {
                    this.handleAuthInputHoldToUse(authPacket);
                    return;
                }

                // A creative client can finish several blocks in one input tick. Replaying the
                // legacy map silently loses all but the last action of each type, leaving blocks
                // hidden on the client without ever asking the level to break or restore them.
                // Only map-only packets need the ordering repair; decoded actions have wire order.
                List<PlayerBlockActionData> blockActions = authPacket.getDecodedBlockActions();
                if (blockActions.isEmpty() && authPacket.hasBlockActionData()) {
                    var legacyActions = authPacket.getBlockActionData();
                    if (legacyActions != null) {
                        blockActions = orderBlockActions(legacyActions.values());
                    }
                }
                if (!blockActions.isEmpty()) {
                    for (PlayerBlockActionData action : blockActions) {
                        BlockVector3 blockPos = action.getPosition();
                        if (blockPos == null) {
                            continue;
                        }
                        BlockFace blockFace = BlockFace.fromIndex(action.getFacing());
                        BlockVector3 lastBreakPos = this.lastBlockAction == null ? null : this.lastBlockAction.getPosition();
                        if (this.lastBlockAction != null && this.lastBlockAction.getAction() == PlayerActionType.PREDICT_DESTROY_BLOCK &&
                                action.getAction() == PlayerActionType.CONTINUE_DESTROY_BLOCK) {
                            // PREDICT already stopped the previous break. Aborting again would clear the new target.
                            this.onBlockBreakStart(blockPos.asVector3(), blockFace);
                        } else if (lastBreakPos != null && !lastBreakPos.equals(blockPos)) {
                            this.onBlockBreakAbort(lastBreakPos.asVector3(), BlockFace.DOWN);
                            if (action.getAction() != PlayerActionType.START_DESTROY_BLOCK && !endsBlockDestruction(action.getAction())) {
                                this.onBlockBreakStart(blockPos.asVector3(), blockFace);
                            }
                        }

                        switch (action.getAction()) {
                            case START_DESTROY_BLOCK -> this.onBlockBreakStart(blockPos.asVector3(), blockFace);
                            case ABORT_DESTROY_BLOCK, STOP_DESTROY_BLOCK -> this.onBlockBreakAbort(blockPos.asVector3(), blockFace);
                            case CONTINUE_DESTROY_BLOCK -> this.onBlockBreakContinue(blockPos.asVector3(), blockFace);
                            case PREDICT_DESTROY_BLOCK -> {
                                this.onBlockBreakAbort(blockPos.asVector3(), blockFace);
                                this.onBlockBreakComplete(blockPos, blockFace);
                            }
                        }
                        this.lastBlockAction = action;
                    }
                }

                if (protocol >= ProtocolInfo.v1_20_10_21 && authPacket.getInputData().contains(AuthInputAction.MISSED_SWING)) {
                    PlayerMissedSwingEvent pmse = new PlayerMissedSwingEvent(this);
                    if (this.isSpectator()) {
                        pmse.setCancelled();
                    }
                    this.server.getPluginManager().callEvent(pmse);
                    if (!pmse.isCancelled()) {
                        level.addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_ATTACK_NODAMAGE, -1, "minecraft:player", false, false);
                    }
                }

                if (this.isLockMovementInput()) {
                    return;
                }

                if (this.teleportPosition != null) {
                    if (this.lastTeleportTick != -1
                            && authPacket.getInputData().contains(AuthInputAction.HANDLE_TELEPORT)) {
                        this.lastTeleportTick = -1;
                    }
                    return;
                }

                boolean ignoreCoordinateMove = false;
                if (this.riding instanceof EntityMinecartAbstract) {
                    double inputY = authPacket.getMotion().getY();
                    if (inputY >= -1.001 && inputY <= 1.001) {
                        ((EntityMinecartAbstract) riding).setCurrentSpeed(inputY);
                    }
                } else if (this.riding instanceof EntityHappyGhast ghast) {
                    double moveVecX = NukkitMath.clamp(authPacket.getMotion().getX(), -1, 1);
                    double moveVecY = NukkitMath.clamp(authPacket.getMotion().getY(), -1, 1);
                    ghast.onPlayerInput(this, moveVecX, moveVecY);
                    ignoreCoordinateMove = true;
                } else if (this.riding instanceof EntityBoat boat) {
                    if (this.protocol >= ProtocolInfo.v1_21_130_28) {
                        boolean isMobileAndClassicMovement = authPacket.getInputMode() == InputMode.TOUCH && authPacket.getInteractionModel() == AuthInteractionModel.CLASSIC;
                        if (isMobileAndClassicMovement) {
                            boat.onPlayerInput(this,
                                    authPacket.getInputData().contains(AuthInputAction.PADDLE_LEFT),
                                    authPacket.getInputData().contains(AuthInputAction.PADDLE_RIGHT));
                        } else {
                            boat.onPlayerInput(this,
                                    NukkitMath.clamp(authPacket.getMotion().getX(), -1, 1),
                                    NukkitMath.clamp(authPacket.getMotion().getY(), -1, 1),
                                    authPacket.getInputData().contains(AuthInputAction.UP));
                        }
                        ignoreCoordinateMove = true;
                    } else {
                        if (authPacket.getInputData().contains(AuthInputAction.IN_CLIENT_PREDICTED_IN_VEHICLE)) {
                            if (this.riding.getId() == authPacket.getPredictedVehicle() && this.riding.isControlling(this)) {
                                if (this.temporalVector.setComponents(authPacket.getPosition().getX(), authPacket.getPosition().getY(), authPacket.getPosition().getZ()).distanceSquared(this.riding) < 100) {
                                    ((EntityBoat) this.riding).onInput(authPacket.getPosition().getX(), authPacket.getPosition().getY(), authPacket.getPosition().getZ(), authPacket.getHeadYaw());
                                    ignoreCoordinateMove = true;
                                }
                            }
                        }
                    }
                } else if (this.riding instanceof EntityControllable controllable
                        && this.protocol >= ProtocolInfo.v1_21_80) {
                    // Since 1.21.80 the client stopped sending PlayerInputPacket, so
                    // PlayerInputProcessor never runs any more and every controllable ride
                    // except the boat, the minecart and the happy ghast lost its input: a
                    // saddled horse could be mounted and then stood still forever. The move
                    // vector lives in the auth input packet now, and it drives the very same
                    // EntityControllable hook the legacy packet used to drive.
                    double moveVecX = NukkitMath.clamp(authPacket.getMotion().getX(), -1, 1);
                    double moveVecY = NukkitMath.clamp(authPacket.getMotion().getY(), -1, 1);
                    if (moveVecX != 0 || moveVecY != 0) {
                        controllable.onPlayerInput(this, moveVecX, moveVecY);
                    }
                }

                // Native Bedrock presses are processed after movement validation below.
                boolean authStartUsingItem = UsingItemReceive.authInputStartsUsingItem(authPacket) && this.isJavaClient();
                Item authHeldItem = !authStartUsingItem || this.inventory == null
                        ? null : this.inventory.getItemInHand();
                boolean authHoldToUse = UsingItemReceive.isHoldToUseItem(authHeldItem);
                if (!(authHeldItem instanceof ItemCrossbow) && !(authHeldItem instanceof ItemSpear)
                        && UsingItemReceive.shouldStartUsingFromAuthInput(
                        this.spawned && this.isAlive(),
                        this.isSpectator() && this.server.useClientSpectator,
                        this.isUsingItem(),
                        authHoldToUse,
                        authStartUsingItem)) {
                    this.tryStartUsingHeldItem(authHeldItem);
                }

                if (authPacket.getInputData().contains(AuthInputAction.START_SPRINTING)) {
                    PlayerToggleSprintEvent playerToggleSprintEvent = new PlayerToggleSprintEvent(this, true);
                    if ((this.getFoodData().getLevel() <= 6 && this.isFoodEnabled()) ||
                            this.riding != null || this.sleeping != null || this.hasEffect(Effect.BLINDNESS) ||
                            (this.isSneaking() && !authPacket.getInputData().contains(AuthInputAction.STOP_SNEAKING))) {
                        playerToggleSprintEvent.setCancelled(true);
                    }
                    this.server.getPluginManager().callEvent(playerToggleSprintEvent);
                    if (playerToggleSprintEvent.isCancelled()) {
                        this.needSendData = true;
                    } else {
                        this.setSprinting(true);
                        // A spear charge (minecraft:kinetic_weapon) is meant to be run with: it only
                        // strikes above a closing speed, and the spear does not slow the player down.
                        if (!UsingItemReceive.shouldKeepUsingDespiteStartSprinting(
                                this.isJavaClient(), authHoldToUse, authStartUsingItem)
                                && !(this.inventory != null && this.inventory.getItemInHandFast().isSpear())) {
                            this.setUsingItem(false);
                        }
                    }
                }

                if (authPacket.getInputData().contains(AuthInputAction.STOP_SPRINTING)) {
                    PlayerToggleSprintEvent playerToggleSneakEvent = new PlayerToggleSprintEvent(this, false);
                    if (this.riding != null || this.sleeping != null) {
                        playerToggleSneakEvent.setCancelled(true);
                    }
                    this.server.getPluginManager().callEvent(playerToggleSneakEvent);
                    if (playerToggleSneakEvent.isCancelled()) {
                        this.needSendData = true;
                    } else {
                        this.setSprinting(false);
                    }
                }

                if (authPacket.getInputData().contains(AuthInputAction.START_SNEAKING)) {
                    PlayerToggleSneakEvent event = new PlayerToggleSneakEvent(this, true);
                    this.server.getPluginManager().callEvent(event);
                    if (event.isCancelled()) {
                        this.needSendData = true;
                    } else {
                        this.setSneaking(true);
                    }
                }

                if (authPacket.getInputData().contains(AuthInputAction.STOP_SNEAKING)) {
                    PlayerToggleSneakEvent event = new PlayerToggleSneakEvent(this, false);
                    this.server.getPluginManager().callEvent(event);
                    if (event.isCancelled()) {
                        this.needSendData = true;
                    } else {
                        this.setSneaking(false);
                    }
                }

                if (authPacket.getInputData().contains(AuthInputAction.START_JUMPING)) {
                    PlayerJumpEvent playerJumpEvent = new PlayerJumpEvent(this);
                    this.server.getPluginManager().callEvent(playerJumpEvent);
                }

                if (authPacket.getInputData().contains(AuthInputAction.START_GLIDING)) {
                    boolean withoutElytra = false;
                    Item chestplate = this.getInventory().getChestplateFast();
                    if (!isUsableElytra(chestplate)) {
                        withoutElytra = true;
                    }
                    // A glide request without elytra is refused, never punished: the client asks
                    // for it whenever the player double taps jump, which happens all the time when
                    // a plugin takes the elytra off. Cancelling resyncs the client, and a player who
                    // keeps rising without wings is still caught by the movement check below.
                    PlayerToggleGlideEvent playerToggleGlideEvent = new PlayerToggleGlideEvent(this, true);
                    if (this.riding != null || this.sleeping != null || withoutElytra) {
                        playerToggleGlideEvent.setCancelled(true);
                    }
                    this.server.getPluginManager().callEvent(playerToggleGlideEvent);
                    if (playerToggleGlideEvent.isCancelled()) {
                        this.needSendData = true;
                    } else {
                        this.setGliding(true);
                    }
                }

                if (authPacket.getInputData().contains(AuthInputAction.STOP_GLIDING)) {
                    PlayerToggleGlideEvent playerToggleGlideEvent = new PlayerToggleGlideEvent(this, false);
                    this.server.getPluginManager().callEvent(playerToggleGlideEvent);
                    if (playerToggleGlideEvent.isCancelled()) {
                        this.needSendData = true;
                    } else {
                        this.setGliding(false);
                    }
                }

                if (authPacket.getInputData().contains(AuthInputAction.START_SWIMMING)) {
                    PlayerToggleSwimEvent ptse = new PlayerToggleSwimEvent(this, true);
                    if (this.riding != null || this.sleeping != null || !this.isInsideOfWater()) {
                        ptse.setCancelled(true);
                    }
                    this.server.getPluginManager().callEvent(ptse);
                    if (ptse.isCancelled()) {
                        this.needSendData = true;
                    } else {
                        this.setCrawling(false);
                        this.setSwimming(true);
                    }
                }

                if (authPacket.getInputData().contains(AuthInputAction.STOP_SWIMMING)) {
                    PlayerToggleSwimEvent ptse = new PlayerToggleSwimEvent(this, false);
                    this.server.getPluginManager().callEvent(ptse);
                    if (ptse.isCancelled()) {
                        this.needSendData = true;
                    } else {
                        this.setSwimming(false);
                    }
                }

                if (protocol >= ProtocolInfo.v1_20_30_24) {
                    if (this.protocol >= ProtocolInfo.v1_21_40) {
                        if (authPacket.getInputData().contains(AuthInputAction.START_SPIN_ATTACK)) {
                            Enchantment riptide = this.getInventory().getItemInHandFast().getEnchantment(Enchantment.ID_TRIDENT_RIPTIDE);
                            if (riptide != null) {
                                PlayerToggleSpinAttackEvent playerToggleSpinAttackEvent = new PlayerToggleSpinAttackEvent(this, true);

                                if (riptide.getLevel() < 1) {
                                    playerToggleSpinAttackEvent.setCancelled(true);
                                } else {
                                    boolean inWater = false;
                                    for (Block block : getCollisionHelper().getCollisionBlocks()) {
                                        if (block instanceof BlockWater || block.level.isBlockWaterloggedAt(this.chunk, (int) block.x, (int) block.y, (int) block.z)) {
                                            inWater = true;
                                            break;
                                        }
                                    }
                                    if (!(inWater || (this.getLevel().isRaining() && this.canSeeSky()))) {
                                        playerToggleSpinAttackEvent.setCancelled(true);
                                    }
                                }

                                server.getPluginManager().callEvent(playerToggleSpinAttackEvent);

                                if (playerToggleSpinAttackEvent.isCancelled()) {
                                    this.setNeedSendData(true);
                                } else {
                                    this.onSpinAttack(riptide.getLevel());
                                    this.setSpinAttack(true);
                                    this.setUsingItem(false);
                                    this.resetFallDistance();
                                    int riptideSound;
                                    if (riptide.getLevel() >= 3) {
                                        riptideSound = LevelSoundEventPacket.SOUND_ITEM_TRIDENT_RIPTIDE_3;
                                    } else if (riptide.getLevel() == 2) {
                                        riptideSound = LevelSoundEventPacket.SOUND_ITEM_TRIDENT_RIPTIDE_2;
                                    } else {
                                        riptideSound = LevelSoundEventPacket.SOUND_ITEM_TRIDENT_RIPTIDE_1;
                                    }
                                    this.getLevel().addLevelSoundEvent(this, riptideSound);
                                }
                            }
                        }

                        if (authPacket.getInputData().contains(AuthInputAction.STOP_SPIN_ATTACK)) {
                            PlayerToggleSpinAttackEvent playerToggleSpinAttackEvent = new PlayerToggleSpinAttackEvent(this, false);
                            this.server.getPluginManager().callEvent(playerToggleSpinAttackEvent);
                            if (playerToggleSpinAttackEvent.isCancelled()) {
                                this.needSendData = true;
                            } else {
                                this.setSpinAttack(false);
                            }
                        }
                    }

                    if (authPacket.getInputData().contains(AuthInputAction.START_FLYING)) {
                        this.handleAuthInputFlight(true);
                    }

                    if (authPacket.getInputData().contains(AuthInputAction.STOP_FLYING)) {
                        this.handleAuthInputFlight(false);
                    }

                }

                if (protocol >= ProtocolInfo.v1_20_30_24 //1.20.20.22开始爬行模式不属于实验性玩法
                        || (protocol >= ProtocolInfo.v1_20_10_21 && this.server.enableExperimentMode)) {
                    if (authPacket.getInputData().contains(AuthInputAction.START_CRAWLING)) {
                        PlayerToggleCrawlEvent playerToggleCrawlEvent = new PlayerToggleCrawlEvent(this, true);
                        if (this.riding != null || this.sleeping != null) {
                            playerToggleCrawlEvent.setCancelled(true);
                        }
                        this.server.getPluginManager().callEvent(playerToggleCrawlEvent);
                        if (playerToggleCrawlEvent.isCancelled()) {
                            this.needSendData = true;
                        } else {
                            this.setSwimming(false);
                            this.setCrawling(true);
                        }
                    }

                    if (authPacket.getInputData().contains(AuthInputAction.STOP_CRAWLING)) {
                        PlayerToggleCrawlEvent event = new PlayerToggleCrawlEvent(this, false);
                        this.server.getPluginManager().callEvent(event);
                        if (event.isCancelled()) {
                            this.needSendData = true;
                        } else {
                            this.setCrawling(false);
                        }
                    }
                }

                Vector3 clientPosition = authPacket.getPosition().subtract(0, this.riding == null ? this.getBaseOffset() : this.riding.getMountedOffset(this).getY(), 0).asVector3();
                if (this.netEaseWorldLanding != null && this.discardWorldPrediction(authPacket, clientPosition)) return;

                //发生传送时，丢弃客户端未处理传送前的所有移动包，避免错误处理传送前的坐标
                if (this.protocol >= ProtocolInfo.v1_19_60) {
                    if (this.lastTeleportTick != -1 && this.lastTeleportTick + TELEPORT_ACK_TICKS > this.server.getTick()) {
                        if (!authPacket.getInputData().contains(AuthInputAction.HANDLE_TELEPORT)) {
                            log.debug("Player {} is teleporting, but not handle teleport packet", this.username);
                            return;
                        }
                        this.lastTeleportTick = -1;
                    }
                } else if (this.awaitingTeleportPosition(clientPosition)) {
                    return;
                }

                double distSqrt = clientPosition.distanceSquared(this);
                // 同批反弹后回到原位时，末帧必须覆盖尚未结算的中间位置。
                // A bounce returning to the start must replace the pending intermediate position.
                if (this.forceMovement == null && this.newPosition == null && distSqrt == 0.0
                        && authPacket.getYaw() % 360 == this.yaw && authPacket.getPitch() % 360 == this.pitch) {
                    if (!ignoreCoordinateMove) this.recordMovementInput(authPacket.getTick(), false);
                    this.handleAuthInputHoldToUse(authPacket);
                    break;
                }

                double authInputDistanceLimitSquared = movementSanityLimitSquared(MOVEMENT_PACKET_LIMIT_SQUARED);
                if (distSqrt > authInputDistanceLimitSquared && !this.allowsLongMovement(clientPosition, this.nextMovementSteps())) {
                    this.sendPosition(this.getLocation(), MovePlayerPacket.MODE_RESET);
                    log.debug("{}: move {} > {}", username, distSqrt, authInputDistanceLimitSquared);
                    return;
                }

                boolean revertMotion = false;
                if (!this.isAlive() || !this.spawned) {
                    revertMotion = true;
                    this.forceMovement = this.getLocation();
                }

                if (this.acceptsMovementPosition(clientPosition, revertMotion)) {
                    float yaw = authPacket.getYaw() % 360;
                    float headYaw = authPacket.getHeadYaw() % 360;
                    float pitch = authPacket.getPitch() % 360;
                    if (yaw < 0) {
                        yaw += 360;
                    }
                    if (headYaw < 0) {
                        headYaw += 360;
                    }

                    this.setRotation(yaw, pitch, headYaw);
                    if (!ignoreCoordinateMove) {
                        boolean jump = authPacket.getInputData().contains(AuthInputAction.START_JUMPING)
                                || authPacket.getInputData().contains(AuthInputAction.JUMPING);
                        this.recordMovementInput(authPacket.getTick(), jump);
                        this.newPosition = clientPosition;
                        if (jump) {
                            this.pendingJumpTick = this.server.getTick();
                        }
                    }
                    this.forceMovement = null;
                    this.handleAuthInputHoldToUse(authPacket);
                }

                break;
            case ProtocolInfo.PLAYER_ACTION_PACKET:
                PlayerActionPacket playerActionPacket = (PlayerActionPacket) packet;
                if (!this.spawned || !this.isAlive() && playerActionPacket.action != PlayerActionPacket.ACTION_RESPAWN) {
                    break;
                }

                playerActionPacket.entityId = this.id;
                Vector3 pos = this.temporalVector.setComponents(playerActionPacket.x, playerActionPacket.y, playerActionPacket.z);
                BlockFace face = BlockFace.fromIndex(playerActionPacket.face);

                stopItemHold:
                switch (playerActionPacket.action) {
                    case PlayerActionPacket.ACTION_START_BREAK:
                        if (this.isServerAuthoritativeBlockBreaking()) break;
                        this.onBlockBreakStart(pos, face);
                        break;
                    case PlayerActionPacket.ACTION_ABORT_BREAK:
                    case PlayerActionPacket.ACTION_STOP_BREAK:
                        if (this.isServerAuthoritativeBlockBreaking()) break;
                        this.onBlockBreakAbort(pos, face);
                        break;
                    case PlayerActionPacket.ACTION_GET_UPDATED_BLOCK:
                    case PlayerActionPacket.ACTION_DROP_ITEM:
                        break;
                    case PlayerActionPacket.ACTION_STOP_SLEEPING:
                        this.stopSleep();
                        break;
                    case PlayerActionPacket.ACTION_RESPAWN:
                        this.handleRespawnRequest();
                        break;
                    case PlayerActionPacket.ACTION_JUMP:
                        if (this.isMovementServerAuthoritative() || this.isLockMovementInput()) break;
                        // 落地坐标可能尚未结算，飞行检查只看结算后的移动。
                        // The landing may still be queued. Check flight after movement is applied.
                        this.playerHandle.handleLegacyJump();
                        break packetswitch;
                    case PlayerActionPacket.ACTION_START_SPRINT:
                        if (this.isMovementServerAuthoritative() || this.isLockMovementInput()) break;
                        PlayerToggleSprintEvent playerToggleSprintEvent = new PlayerToggleSprintEvent(this, true);
                        this.server.getPluginManager().callEvent(playerToggleSprintEvent);
                        if (playerToggleSprintEvent.isCancelled()) {
                            this.needSendData = true;
                        } else {
                            this.setSprinting(true);
                        }
                        break packetswitch;
                    case PlayerActionPacket.ACTION_STOP_SPRINT:
                        if (this.isMovementServerAuthoritative() || this.isLockMovementInput()) break;
                        playerToggleSprintEvent = new PlayerToggleSprintEvent(this, false);
                        this.server.getPluginManager().callEvent(playerToggleSprintEvent);
                        if (playerToggleSprintEvent.isCancelled()) {
                            this.needSendData = true;
                        } else {
                            this.setSprinting(false);
                        }
                        break packetswitch;
                    case PlayerActionPacket.ACTION_START_SNEAK:
                        if (this.isMovementServerAuthoritative() || this.isLockMovementInput()) break;
                        PlayerToggleSneakEvent playerToggleSneakEvent = new PlayerToggleSneakEvent(this, true);
                        this.server.getPluginManager().callEvent(playerToggleSneakEvent);
                        if (playerToggleSneakEvent.isCancelled()) {
                            this.needSendData = true;
                        } else {
                            this.setSneaking(true);
                        }
                        break packetswitch;
                    case PlayerActionPacket.ACTION_STOP_SNEAK:
                        if (this.isMovementServerAuthoritative() || this.isLockMovementInput()) break;
                        playerToggleSneakEvent = new PlayerToggleSneakEvent(this, false);
                        this.server.getPluginManager().callEvent(playerToggleSneakEvent);
                        if (playerToggleSneakEvent.isCancelled()) {
                            this.needSendData = true;
                        } else {
                            this.setSneaking(false);
                        }
                        break packetswitch;
                    case PlayerActionPacket.ACTION_DIMENSION_CHANGE_SUCCESS:
                        this.sendPosition(this.getLocation(), MovePlayerPacket.MODE_RESET);
                        new ArrayList<>(this.dummyBossBars.values()).forEach(DummyBossBar::reshow);
                        break;
                    case PlayerActionPacket.ACTION_START_GLIDE:
                        if (this.isMovementServerAuthoritative() || this.isLockMovementInput()) break;
                        boolean withoutElytra = false;
                        Item chestplate = this.getInventory().getChestplateFast();
                        if (!isUsableElytra(chestplate)) {
                            withoutElytra = true;
                        }
                        // Refused, not punished: see ACTION_START_GLIDING above.
                        PlayerToggleGlideEvent playerToggleGlideEvent = new PlayerToggleGlideEvent(this, true);
                        if (this.riding != null || this.sleeping != null || withoutElytra) {
                            playerToggleGlideEvent.setCancelled(true);
                        }
                        this.server.getPluginManager().callEvent(playerToggleGlideEvent);
                        if (playerToggleGlideEvent.isCancelled()) {
                            this.needSendData = true;
                        } else {
                            this.setGliding(true);
                        }
                        break packetswitch;
                    case PlayerActionPacket.ACTION_STOP_GLIDE:
                        if (this.isMovementServerAuthoritative() || this.isLockMovementInput()) break;
                        playerToggleGlideEvent = new PlayerToggleGlideEvent(this, false);
                        this.server.getPluginManager().callEvent(playerToggleGlideEvent);
                        if (playerToggleGlideEvent.isCancelled()) {
                            this.needSendData = true;
                        } else {
                            this.setGliding(false);
                        }
                        break packetswitch;
                    case PlayerActionPacket.ACTION_CONTINUE_BREAK:
                        if (this.isServerAuthoritativeBlockBreaking()) break;
                        this.onBlockBreakContinue(pos, face);
                        break;
                    case PlayerActionPacket.ACTION_START_SWIMMING:
                        if (this.isMovementServerAuthoritative() || this.isLockMovementInput()) break;
                        PlayerToggleSwimEvent ptse = new PlayerToggleSwimEvent(this, true);
                        if (!this.isInsideOfWater()) {
                            ptse.setCancelled(true);
                        }
                        this.server.getPluginManager().callEvent(ptse);
                        if (ptse.isCancelled()) {
                            this.needSendData = true;
                        } else {
                            this.setCrawling(false);
                            this.setSwimming(true);
                        }
                        break;
                    case PlayerActionPacket.ACTION_STOP_SWIMMING:
                        if (this.isMovementServerAuthoritative() || this.isLockMovementInput()) break;
                        ptse = new PlayerToggleSwimEvent(this, false);
                        if (this.riding != null || this.sleeping != null) {
                            ptse.setCancelled(true);
                        }
                        this.server.getPluginManager().callEvent(ptse);
                        if (ptse.isCancelled()) {
                            this.needSendData = true;
                        } else {
                            this.setSwimming(false);
                        }
                        break;
                    case PlayerActionPacket.ACTION_STOP_SPIN_ATTACK:
                        if (this.isMovementServerAuthoritative() && protocol >= ProtocolInfo.v1_21_40) break;
                        PlayerToggleSpinAttackEvent playerToggleSpinAttackEvent = new PlayerToggleSpinAttackEvent(this, false);
                        playerToggleSpinAttackEvent.call();
                        if (playerToggleSpinAttackEvent.isCancelled()) {
                            this.needSendData = true;
                        } else {
                            this.setSpinAttack(false);
                        }
                        return;
                    case PlayerActionPacket.ACTION_MISSED_SWING:
                        // AuthInput already handles server-authoritative swings. Ignoring a swing must not end item use.
                        if (this.isMovementServerAuthoritative() || this.isLockMovementInput() || this.protocol < ProtocolInfo.v1_20_10_21) break packetswitch;
                        PlayerMissedSwingEvent pmse = new PlayerMissedSwingEvent(this);
                        this.server.getPluginManager().callEvent(pmse);
                        if (!pmse.isCancelled()) {
                            this.level.addSound(this, Sound.GAME_PLAYER_ATTACK_NODAMAGE);
                        }
                        break packetswitch;
                    case PlayerActionPacket.ACTION_START_CRAWLING:
                        if (this.isMovementServerAuthoritative()
                                || this.isLockMovementInput()
                                || this.protocol < ProtocolInfo.v1_20_10_21
                                || (!this.server.enableExperimentMode && this.protocol < ProtocolInfo.v1_20_30_24)) break;
                        PlayerToggleCrawlEvent playerToggleCrawlEvent = new PlayerToggleCrawlEvent(this, true);
                        this.server.getPluginManager().callEvent(playerToggleCrawlEvent);
                        if (playerToggleCrawlEvent.isCancelled()) {
                            this.needSendData = true;
                        } else {
                            this.setSwimming(false);
                            this.setCrawling(true);
                        }
                        break packetswitch;
                    case PlayerActionPacket.ACTION_STOP_CRAWLING:
                        if (this.isMovementServerAuthoritative()
                                || this.isLockMovementInput()
                                || this.protocol < ProtocolInfo.v1_20_10_21
                                || (!this.server.enableExperimentMode && this.protocol < ProtocolInfo.v1_20_30_24)) break;
                        playerToggleCrawlEvent = new PlayerToggleCrawlEvent(this, false);
                        this.server.getPluginManager().callEvent(playerToggleCrawlEvent);
                        if (playerToggleCrawlEvent.isCancelled()) {
                            this.needSendData = true;
                        } else {
                            this.setCrawling(false);
                        }
                        break packetswitch;
                    case PlayerActionPacket.ACTION_START_FLYING:
                        if (this.isMovementServerAuthoritative() || this.isLockMovementInput() || protocol < ProtocolInfo.v1_20_30_24) break;
                        if (!server.getAllowFlight() && !this.getAdventureSettings().get(Type.ALLOW_FLIGHT)) {
                            // Stale request, handled as START_FLYING above
                            this.needSendAdventureSettings = true;
                            break;
                        }
                        PlayerToggleFlightEvent playerToggleFlightEvent = new PlayerToggleFlightEvent(this, true);
                        this.getServer().getPluginManager().callEvent(playerToggleFlightEvent);
                        if (playerToggleFlightEvent.isCancelled()) {
                            this.needSendAdventureSettings = true;
                        } else {
                            this.getAdventureSettings().set(Type.FLYING, playerToggleFlightEvent.isFlying());
                        }
                        break packetswitch;
                    case PlayerActionPacket.ACTION_STOP_FLYING:
                        if (this.isMovementServerAuthoritative() || this.isLockMovementInput() || protocol < ProtocolInfo.v1_20_30_24) break;
                        playerToggleFlightEvent = new PlayerToggleFlightEvent(this, false);
                        this.getServer().getPluginManager().callEvent(playerToggleFlightEvent);
                        if (playerToggleFlightEvent.isCancelled()) {
                            this.needSendAdventureSettings = true;
                        } else {
                            this.getAdventureSettings().set(Type.FLYING, playerToggleFlightEvent.isFlying());
                        }
                        break packetswitch;
                    case PlayerActionPacket.ACTION_START_USING_ITEM:
                        if (this.inventory != null && this.startAction < 0) {
                            Item actionHeld = this.inventory.getItemInHand();
                            if (!this.tryStartUsingHeldItem(actionHeld) && !this.isJavaClient()
                                    && UsingItemReceive.isHoldToUseItem(actionHeld)) {
                                this.needSendData = true;
                            }
                        }
                        break packetswitch;
                    case PlayerActionPacket.ACTION_START_ITEM_USE_ON:
                    case PlayerActionPacket.ACTION_STOP_ITEM_USE_ON:
                        // ViaProxy Java uses these as block-interaction compatibility markers.
                        if (this.isJavaClient()) {
                            break packetswitch;
                        }
                        break;
                }

                if (UsingItemReceive.shouldClearUsingOnUnhandledPlayerAction(this.isJavaClient(), playerActionPacket.action)) {
                    this.setUsingItem(false);
                }
                break;
            case ProtocolInfo.INTERACT_PACKET:
                if (!this.spawned || !this.isAlive()) {
                    break;
                }

                //this.craftingType = CRAFTING_SMALL;

                InteractPacket interactPacket = (InteractPacket) packet;

                if (interactPacket.target == 0 && interactPacket.action == InteractPacket.ACTION_MOUSEOVER) {
                    this.setButtonText("");
                    break;
                }

                Entity targetEntity = interactPacket.target == this.getId() ? this : this.level.getEntity(interactPacket.target);

                if (interactPacket.action != InteractPacket.ACTION_OPEN_INVENTORY && (targetEntity == null || !this.isAlive() || !targetEntity.isAlive())) {
                    break;
                }

                if (interactPacket.action != InteractPacket.ACTION_OPEN_INVENTORY && (targetEntity instanceof EntityItem || targetEntity instanceof EntityArrow || targetEntity instanceof EntityXPOrb)) {
                    //this.kick(PlayerKickEvent.Reason.INVALID_PVE, "Attempting to interact with an invalid entity");
                    this.server.getLogger().warning(this.getServer().getLanguage().translateString("nukkit.player.invalidEntity", this.username));
                    break;
                }

                switch (interactPacket.action) {
                    case InteractPacket.ACTION_OPEN_INVENTORY:
                        if (!this.inventoryOpen) {
                            if (this.riding instanceof EntityChestBoat && this.riding == targetEntity) {
                                if (this.protocol >= ProtocolInfo.v1_19_0) {
                                    this.addWindow(((InventoryHolder) targetEntity).getInventory());
                                }
                            } else if (this.protocol >= 407) {
                                if (this.inventory.open(this)) {
                                    this.inventoryOpen = true;
                                    this.awardAchievement("openInventory");
                                }
                            }
                        } else if (Nukkit.DEBUG > 1) {
                            server.getLogger().debug(this.username + " tried to open inventory but one is already open");
                        }
                        break;
                    case InteractPacket.ACTION_MOUSEOVER:
                        if (interactPacket.target == 0 && this.protocol >= 313) {
                            break packetswitch;
                        }
                        String buttonText = "";
                        if (targetEntity instanceof EntityInteractable) {
                            buttonText = ((EntityInteractable) targetEntity).getInteractButtonText(this);
                            if (buttonText == null) {
                                buttonText = "";
                            }
                        }
                        this.setButtonText(buttonText);

                        this.getServer().getPluginManager().callEvent(new PlayerMouseOverEntityEvent(this, targetEntity));
                        break;
                    case InteractPacket.ACTION_VEHICLE_EXIT:
                        if (!(targetEntity instanceof EntityRideable) || this.riding != targetEntity) {
                            break;
                        }

                        ((EntityRideable) riding).dismountEntity(this);
                        break;
                }
                break;
            case ProtocolInfo.BLOCK_PICK_REQUEST_PACKET:
                if (!this.spawned || !this.isAlive() || this.inventory == null || this.inventoryOpen) {
                    return;
                }

                BlockPickRequestPacket pickRequestPacket = (BlockPickRequestPacket) packet;
                Block block = this.level.getBlock(pickRequestPacket.x, pickRequestPacket.y, pickRequestPacket.z, false);
                if (block.distanceSquared(this) > 1000) {
                    this.getServer().getLogger().debug(username + ": Block pick request for a block too far away");
                    return;
                }
                Item item = getBlockPickItem(block, pickRequestPacket.addUserData);

                PlayerBlockPickEvent pickEvent = new PlayerBlockPickEvent(this, block, item);
                if (this.isSpectator()) {
                    pickEvent.setCancelled();
                }

                this.server.getPluginManager().callEvent(pickEvent);

                if (!pickEvent.isCancelled()) {
                    boolean itemExists = false;
                    int itemSlot = -1;
                    for (int slot = 0; slot < this.inventory.getSize(); slot++) {
                        if (this.inventory.getItem(slot).equals(pickEvent.getItem())) {
                            if (slot < this.inventory.getHotbarSize()) {
                                this.inventory.setHeldItemSlot(slot);
                            } else {
                                itemSlot = slot;
                            }
                            itemExists = true;
                            break;
                        }
                    }

                    for (int slot = 0; slot < this.inventory.getHotbarSize(); slot++) {
                        if (this.inventory.getItem(slot).isNull()) {
                            if (!itemExists && this.isCreative()) {
                                this.inventory.setHeldItemSlot(slot);
                                this.inventory.setItemInHand(pickEvent.getItem());
                                break packetswitch;
                            } else if (itemSlot > -1) {
                                this.inventory.setHeldItemSlot(slot);
                                this.inventory.setItemInHand(this.inventory.getItem(itemSlot));
                                this.inventory.clear(itemSlot, true);
                                break packetswitch;
                            }
                        }
                    }

                    if (!itemExists && this.isCreative()) {
                        Item itemInHand = this.inventory.getItemInHand();
                        this.inventory.setItemInHand(pickEvent.getItem());
                        if (!this.inventory.isFull()) {
                            for (int slot = 0; slot < this.inventory.getSize(); slot++) {
                                if (this.inventory.getItem(slot).isNull()) {
                                    this.inventory.setItem(slot, itemInHand);
                                    break;
                                }
                            }
                        }
                    } else if (itemSlot > -1) {
                        Item itemInHand = this.inventory.getItemInHand();
                        this.inventory.setItemInHand(this.inventory.getItem(itemSlot));
                        this.inventory.setItem(itemSlot, itemInHand);
                    }
                }
                break;
            case ProtocolInfo.ANIMATE_PACKET:
                if (!this.spawned || !this.isAlive()) {
                    break;
                }

                AnimatePacket animatePacket = (AnimatePacket) packet;

                // prevent client send illegal packet to server and broadcast to other client and make other client crash
                if (animatePacket.action == null // illegal action id
                        || animatePacket.action == AnimatePacket.Action.WAKE_UP // these actions are only for server to client
                        || animatePacket.action == AnimatePacket.Action.CRITICAL_HIT
                        || animatePacket.action == AnimatePacket.Action.MAGIC_CRITICAL_HIT) {
                    break; // maybe we should cancel the event here? but if client send too many packets, server will lag
                }

                PlayerAnimationEvent animationEvent = new PlayerAnimationEvent(this, ((AnimatePacket) packet).action);
                this.server.getPluginManager().callEvent(animationEvent);
                if (animationEvent.isCancelled()) {
                    break;
                }

                AnimatePacket.Action animation = animationEvent.getAnimationType();

                switch (animation) {
                    case ROW_RIGHT:
                    case ROW_LEFT:
                        if (this.riding instanceof EntityBoat) {
                            if (this.protocol >= ProtocolInfo.v1_21_130_28) {
                                ((EntityBoat) this.riding).onPaddle(animation, 1); // Paddle time got removed from packet. Needs debugging!!
                            } else {
                                ((EntityBoat) this.riding).onPaddle(animation, ((AnimatePacket) packet).rowingTime);
                            }
                        }
                        break;
                }

                if (animationEvent.getAnimationType() == AnimatePacket.Action.SWING_ARM) {
                    this.setNoShieldTicks(NO_SHIELD_DELAY);
                }

                animatePacket.eid = this.getId();
                animatePacket.action = animationEvent.getAnimationType();
                for (Player player : this.getViewers().values()) {
                    // Skip row actions from lower version players to higher version viewers (causes unknown error)
                    if (player.protocol >= ProtocolInfo.v1_21_130_28 && this.protocol < ProtocolInfo.v1_21_130_28
                            && (animation == AnimatePacket.Action.ROW_RIGHT || animation == AnimatePacket.Action.ROW_LEFT)) {
                        continue;
                    }
                    player.dataPacket(packet);
                }
                break;
            case ProtocolInfo.ENTITY_EVENT_PACKET:
                if (!this.spawned || !this.isAlive()) {
                    break;
                }

                EntityEventPacket entityEventPacket = (EntityEventPacket) packet;

                if (entityEventPacket.event != EntityEventPacket.ENCHANT) {
                    this.craftingType = CRAFTING_SMALL;
                }

                switch (entityEventPacket.event) {
                    case EntityEventPacket.EATING_ITEM:
                        if (entityEventPacket.data == 0 || entityEventPacket.eid != this.id) {
                            break;
                        }

                        entityEventPacket.isEncoded = false;
                        entityEventPacket.originProtocol = this.protocol;
                        this.dataPacket(entityEventPacket);
                        Server.broadcastPacket(this.getViewers().values(), entityEventPacket);
                        break;
                    case EntityEventPacket.ENCHANT:
                        if (entityEventPacket.eid != this.id) {
                            break;
                        }

                        if (this.protocol >= ProtocolInfo.v1_16_0) {
                            Inventory inventory = this.getWindowById(ANVIL_WINDOW_ID);
                            if (inventory instanceof AnvilInventory) {
                                ((AnvilInventory) inventory).setCost(-entityEventPacket.data);
                            }
                            break;
                        }

                        int levels = entityEventPacket.data; // Sent as negative number of levels lost
                        if (levels < 0) {
                            this.setExperience(this.exp, this.expLevel + levels);
                        }
                        break;
                }
                break;
            case ProtocolInfo.CONTAINER_CLOSE_PACKET:
                ContainerClosePacket containerClosePacket = (ContainerClosePacket) packet;

                if (!this.spawned) {
                    return;
                }

                if (containerClosePacket.windowId == -1) {
                    // At least 1.21 does sometimes send windowId -1 when opening and closing containers quickly
                    if (this.inventoryOpen) {
                        this.inventoryOpen = false;

                        if (this.craftingType == CRAFTING_SMALL) {
                            for (Entry<Inventory, Integer> open : this.snapshotWindows()) {
                                if (open.getKey() instanceof ContainerInventory || open.getKey() instanceof PlayerEnderChestInventory) {
                                    this.server.getPluginManager().callEvent(new InventoryCloseEvent(open.getKey(), this));
                                    this.closingWindowId = Integer.MAX_VALUE;
                                    this.removeWindow(open.getKey(), true);
                                    this.closingWindowId = Integer.MIN_VALUE;
                                }
                            }
                            return;
                        }
                    }

                    this.craftingType = CRAFTING_SMALL;
                    this.resetCraftingGridType();
                    this.addWindow(this.craftingGrid, ContainerIds.NONE);
                    if (this.protocol >= 407) {
                        ContainerClosePacket pk = new ContainerClosePacket();
                        pk.windowId = -1;
                        pk.wasServerInitiated = false;
                        pk.type = containerClosePacket.type;
                        this.dataPacket(pk);
                    }
                    //TODO Find out why the correct id is not returned
                    TradeInventory tradeInventory = this.getTradeInventory();
                    if (tradeInventory != null) {
                        this.removeWindow(tradeInventory, true);
                    }
                } else if (this.windowIndex.containsKey(containerClosePacket.windowId)) {
                    this.inventoryOpen = false;
                    Inventory inn = this.windowIndex.get(containerClosePacket.windowId);
                    this.server.getPluginManager().callEvent(new InventoryCloseEvent(inn, this));
                    this.closingWindowId = containerClosePacket.windowId;
                    this.removeWindow(inn, true);
                    this.closingWindowId = Integer.MIN_VALUE;
                } else {  // Close the bugged inventory client refused with id -1 above
                    ContainerClosePacket pk = new ContainerClosePacket();
                    pk.windowId = containerClosePacket.windowId;
                    pk.wasServerInitiated = false;
                    pk.type = containerClosePacket.type;
                    this.dataPacket(pk);

//                    for (Inventory open : new ArrayList<>(this.windows.keySet())) {
//                        if (open instanceof ContainerInventory) {
//                            this.removeWindow(open);
//                        }
//                    }
                }
                break;
            case ProtocolInfo.BLOCK_ENTITY_DATA_PACKET: {
                if (!this.spawned || !this.isAlive()) {
                    break;
                }
                BlockEntityDataPacket blockEntityDataPacket = (BlockEntityDataPacket) packet;
                pos = this.temporalVector.setComponents(blockEntityDataPacket.x, blockEntityDataPacket.y, blockEntityDataPacket.z);
                BlockEntity target = pos.distanceSquared(this) <= 10000 ? this.level.getBlockEntity(pos) : null;
                boolean beaconUpdate = target instanceof BlockEntityBeacon;
                if (!beaconUpdate) {
                    this.craftingType = CRAFTING_SMALL;
                    this.resetCraftingGridType();
                }

                if (target instanceof BlockEntitySpawnable spawnable) {
                    if (beaconUpdate && this.isInventorySAIGateActive()) {
                        spawnable.spawnTo(this);
                        break;
                    }
                    CompoundTag nbt;
                    try {
                        nbt = NBTIO.read(blockEntityDataPacket.namedTag, ByteOrder.LITTLE_ENDIAN, true);
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }

                    if (!spawnable.updateCompoundTag(nbt, this)) {
                        spawnable.spawnTo(this);
                        if (beaconUpdate) {
                            this.needSendInventory = true;
                        }
                    } else if (beaconUpdate) {
                        this.resetCraftingGridType();
                    }
                }
                break;
            }
            default:
                break;
        }
    }

    public void handleItemStackRequests(List<ItemStackRequest> requests) {
        if (!this.spawned || !this.isAlive()) {
            log.debug("Player {} sent item stack request packet while not spawned or not alive", this.username);
            return;
        }
        if (this.isSpectator() && this.server.useClientSpectator) {
            this.needSendInventory = true;
            return;
        }
        if (requests.isEmpty()) {
            return;
        }

        List<ItemStackRequest> pendingRequests = new ArrayList<>(requests.size());
        synchronized (this.processedItemStackRequestIds) {
            int tick = this.server.getTick();
            if (this.processedItemStackRequestTick != tick) {
                this.processedItemStackRequestTick = tick;
                this.processedItemStackRequestIds.clear();
            }
            for (ItemStackRequest request : requests) {
                if (this.processedItemStackRequestIds.add(request.getRequestId())) pendingRequests.add(request);
            }
        }

        if (!pendingRequests.isEmpty()) {
            ItemStackRequestHandler.handleRequests(this, pendingRequests);
        }
    }

    private void handleAuthInputFlight(boolean flying) {
        if (flying && !this.server.getAllowFlight() && !this.getAllowFlight()) {
            // 权限刚被收回时客户端仍可能发出旧请求。同包的位置仍需正常结算。
            // Stale requests can outlive permission. Still process the position in the same packet.
            this.needSendAdventureSettings = true;
            return;
        }
        PlayerToggleFlightEvent event = new PlayerToggleFlightEvent(this, flying);
        if (this.isSpectator()) event.setCancelled();
        this.server.getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            this.needSendAdventureSettings = true;
        } else {
            this.getAdventureSettings().set(Type.FLYING, event.isFlying());
        }
    }

    private void handleAuthInputItemStackRequest(PlayerAuthInputPacket authPacket) {
        if (authPacket.getItemStackRequest() != null) {
            this.handleItemStackRequests(List.of(authPacket.getItemStackRequest()));
        }
    }

    private void handleAuthInputHoldToUse(PlayerAuthInputPacket authPacket) {
        InventoryTransactionPacket authUse = authPacket.getItemUseTransaction();
        boolean start = UsingItemReceive.authInputStartsUsingItem(authPacket);
        if (this.inventory == null || (!start && authUse == null)) {
            return;
        }
        Item held = this.inventory.getItemInHandFast();
        if (this.isJavaClient() && start && (held instanceof ItemCrossbow || held instanceof ItemSpear)) {
            this.tryStartUsingHeldItem(this.inventory.getItemInHand());
        }
        if (authUse != null && authUse.transactionType == InventoryTransactionPacket.TYPE_USE_ITEM
                && authUse.transactionData instanceof UseItemData use) {
            if (use.actionType == InventoryTransactionPacket.USE_ITEM_ACTION_CLICK_AIR) {
                this.handleHoldToUseClick(use, CrossbowInput.Source.AUTH_INPUT);
            } else if (use.actionType == InventoryTransactionPacket.USE_ITEM_ACTION_CLICK_BLOCK
                    && held instanceof ItemBrush && use.hotbarSlot == this.inventory.getHeldItemIndex()
                    && authUse.actions.length == 0 && this.spawned && this.isAlive()
                    && !(isSpectator() && server.useClientSpectator) && !isStaleBrushContinuation(use, false)) {
                // 内嵌刷取没有库存动作，不能触发旧交易的全背包重同步。
                handleBlockClick(use, false);
            }
        }
        if (start && !this.isJavaClient() && this.spawned && this.isAlive() && this.startAction < 0) {
            Item current = this.inventory.getItemInHand();
            if (current instanceof ItemSpear && this.tryStartUsingHeldItem(current)) {
                return;
            }
            if (UsingItemReceive.isHoldToUseItem(current)) {
                this.sendIdleItemUse(authPacket.getTick());
            }
        }
    }

    private boolean handleHoldToUseClick(UseItemData use, CrossbowInput.Source source) {
        long revision = this.inventory.getHeldItemRevision();
        Item held = this.inventory.getItemInHand();
        if (held instanceof ItemCrossbow || use.itemInHand instanceof ItemCrossbow) {
            this.crossbowInput().click(use, source);
        } else if (held instanceof ItemSpear || (!this.isJavaClient() && UsingItemReceive.isHoldToUseItem(held))) {
            this.handleUseItemPress(held, use, revision);
        } else if (use.itemInHand instanceof ItemSpear || (!this.isJavaClient()
                && use.hotbarSlot != this.inventory.getHeldItemIndex() && UsingItemReceive.isHoldToUseItem(use.itemInHand))) {
            // A delayed click must not select a previously held item.
            this.needSendHeldItem = true;
        } else {
            return false;
        }
        return true;
    }

    private boolean isStaleBrushContinuation(UseItemData use, boolean heldSlotChanged) {
        if (use.actionType != InventoryTransactionPacket.USE_ITEM_ACTION_CLICK_BLOCK
                || !use.hasTriggerType || use.triggerType != UseItemData.TRIGGER_SIMULATION_TICK) {
            return false;
        }
        // 必须在 equipItem 前判断，迟到的续用包不能重新选中已切走的刷子。
        if (heldSlotChanged) {
            return use.itemInHand instanceof ItemBrush || inventory.getUnclonedItem(use.hotbarSlot) instanceof ItemBrush;
        }
        return inventory.getItemInHandFast() instanceof ItemBrush && !isUsingItem();
    }

    private boolean prepareBlockInteraction(BlockVector3 pos, boolean heldSlotChanged) {
        long now = System.currentTimeMillis();
        boolean repeated = !server.doNotLimitInteractions && lastRightClickPos != null
                && now - lastRightClickTime < 100 && pos.distanceSquared(lastRightClickPos) < 0.00001;
        lastRightClickPos = pos;
        lastRightClickTime = now;
        if (repeated && isSpectator() && !server.useClientSpectator) {
            return false;
        }
        Item held = inventory.getItemInHandFast();
        // 可疑方块按游戏刻共享刷取冷却。高频续用包不应一直刷新通用限速窗口而无法推进。
        if (!heldSlotChanged && held instanceof ItemBrush) {
            return !repeated || level.getBlock(pos.x, pos.y, pos.z, false) instanceof BlockBrushable;
        }
        if (repeated && held.getBlockId() == BlockID.AIR) {
            return false;
        }
        if (UsingItemReceive.shouldKeepUsingOnClickBlock(this.isJavaClient(), this.isUsingItem(),
                UsingItemReceive.isHoldToUseItem(held), heldSlotChanged)) {
            return false;
        }
        this.setUsingItem(false);
        return true;
    }

    private void updateHeldItemAfterBlockUse(Item before, Item after, long revision) {
        if (before.getId() != after.getId() && after.getId() != Item.AIR) {
            server.getLogger().debug("Tried to set item " + after.getId() + " but " + this.username + " had item " + before.getId() + " in their hand slot");
        } else if (before instanceof ItemBrush) {
            if (!inventory.setItemInHandIfUnchanged(after, revision)) {
                this.needSendHeldItem = true;
            }
        } else {
            inventory.setItemInHand(after);
        }
        inventory.sendHeldItem(this.getViewers().values());
    }

    private void handleBlockClick(UseItemData use, boolean heldSlotChanged) {
        Level clickLevel = level;
        BlockVector3 pos = use.blockPos;
        if (!prepareBlockInteraction(pos, heldSlotChanged)) {
            return;
        }
        if (distance(pos.asVector3()) <= (isCreative() ? 13 : 7) && tryUseItemOnBlock(use)) {
            return;
        }
        if (level != clickLevel || pos.distanceSquared(this) > 10000) {
            return;
        }

        Block target = level.getBlock(pos.asVector3());
        Block adjacent = target.getSide(use.face);
        if (!sendRefusedBlockLayers(clickLevel, target) || !sendRefusedBlockLayers(clickLevel, adjacent)
                || level != clickLevel) {
            return;
        }
        if (target instanceof BlockDoor door && (door.getDamage() & 0x08) > 0) {
            Block part = target.down();
            if (part.getId() == target.getId() && !sendRefusedBlockLayers(clickLevel, part)) {
                return;
            }
        }
        resendRefusedBlockActors(clickLevel, pos.asVector3(), pos.getSide(use.face).asVector3());
    }

    private boolean tryUseItemOnBlock(UseItemData use) {
        Item held = inventory.getItemInHand();
        boolean consume = !isCreative() && !(isSpectator() && !server.useClientSpectator);
        // 客户端预测整栈消耗时可能上报空气。
        if (consume && !held.equals(use.itemInHand) && !UsingItemReceive.isPredictedFullConsumption(held, use.itemInHand)) {
            needSendHeldItem = true;
            return false;
        }

        Item before = consume ? held.clone() : null;
        long revision = inventory.getHeldItemRevision();
        Item result = level.useItemOn(use.blockPos.asVector3(), held, use.face,
                use.clickPos.x, use.clickPos.y, use.clickPos.z, this);
        if (!consume) {
            return result != null;
        }
        if (result == null) {
            needSendHeldItem = true;
            return false;
        }
        if (!result.equalsExact(before)) {
            updateHeldItemAfterBlockUse(before, result, revision);
        } else if (!before.equalsExact(use.itemInHand)) {
            needSendHeldItem = true;
        }
        return true;
    }

    public void handleInventoryTransactionPacket(InventoryTransactionPacket transactionPacket) {
        if (!this.spawned || !this.isAlive()) {
            log.debug("Player {} sent inventory transaction packet while not spawned or not alive", this.username);
            return;
        }

        // 旁观者模式检查：如果启用了客户端旁观模式，则完全阻止交互（不触发事件）
        // 如果未启用，则允许触发事件但不允许实际操作（假旁观模式，类似创造模式）
        // Spectator mode check: If client spectator mode is enabled, completely block interaction (no event trigger)
        // If not enabled, allow event trigger but prevent actual operation (fake spectator mode, similar to creative mode)
        if (this.isSpectator() && this.server.useClientSpectator) {
            this.needSendInventory = true;
            return;
        }

        PlayerInventory inventory = this.inventory;
        Level level = this.level;
        Server server = this.server;
        BlockFace face;
        Item item;

        // Nasty hack because the client won't change the right packet in survival when creating netherite stuff,
        // so we are emulating what Mojang should be sending
        if (getWindowById(SMITHING_WINDOW_ID) instanceof SmithingInventory smithingInventory
                && transactionPacket.transactionType == InventoryTransactionPacket.TYPE_MISMATCH
                && !smithingInventory.getResult().isNull()) {
            InventoryTransactionPacket fixedPacket = new InventoryTransactionPacket();
            fixedPacket.isRepairItemPart = true;
            fixedPacket.actions = new NetworkInventoryAction[8];

            Item fromIngredient = smithingInventory.getIngredient().clone();
            Item toIngredient = fromIngredient.decrement(1);

            Item fromEquipment = smithingInventory.getEquipment().clone();
            Item toEquipment = fromEquipment.decrement(1);

            Item fromTemplate = smithingInventory.getTemplate().clone();
            Item toTemplate = fromTemplate.decrement(1);

            Item fromResult = Item.get(Item.AIR);
            Item toResult = smithingInventory.getResult().clone();

            NetworkInventoryAction action = new NetworkInventoryAction();
            action.windowId = ContainerIds.UI;
            action.inventorySlot = SmithingInventory.SMITHING_INGREDIENT_UI_SLOT;
            action.oldItem = fromIngredient.clone();
            action.newItem = toIngredient.clone();
            fixedPacket.actions[0] = action;

            action = new NetworkInventoryAction();
            action.windowId = ContainerIds.UI;
            action.inventorySlot = SmithingInventory.SMITHING_EQUIPMENT_UI_SLOT;
            action.oldItem = fromEquipment.clone();
            action.newItem = toEquipment.clone();
            fixedPacket.actions[1] = action;

            action = new NetworkInventoryAction();
            action.windowId = ContainerIds.UI;
            action.inventorySlot = SmithingInventory.SMITHING_TEMPLATE_UI_SLOT;
            action.oldItem = fromTemplate.clone();
            action.newItem = toTemplate.clone();
            fixedPacket.actions[2] = action;

            int emptyPlayerSlot = -1;
            for (int slot = 0; slot < inventory.getSize(); slot++) {
                if (inventory.getItem(slot).isNull()) {
                    emptyPlayerSlot = slot;
                    break;
                }
            }
            if (emptyPlayerSlot == -1) {
                this.needSendInventory = true;
                return;
            } else {
                action = new NetworkInventoryAction();
                action.windowId = ContainerIds.INVENTORY;
                action.inventorySlot = emptyPlayerSlot;
                action.oldItem = Item.get(Item.AIR);
                action.newItem = toResult.clone();
                fixedPacket.actions[3] = action;

                action = new NetworkInventoryAction();
                action.sourceType = NetworkInventoryAction.SOURCE_TODO;
                action.windowId = NetworkInventoryAction.SOURCE_TYPE_ANVIL_RESULT;
                action.inventorySlot = 2;
                action.oldItem = toResult.clone();
                action.newItem = fromResult.clone();
                fixedPacket.actions[4] = action;

                action = new NetworkInventoryAction();
                action.sourceType = NetworkInventoryAction.SOURCE_TODO;
                action.windowId = NetworkInventoryAction.SOURCE_TYPE_ANVIL_INPUT;
                action.inventorySlot = 0;
                action.oldItem = toEquipment.clone();
                action.newItem = fromEquipment.clone();
                fixedPacket.actions[5] = action;

                action = new NetworkInventoryAction();
                action.sourceType = NetworkInventoryAction.SOURCE_TODO;
                action.windowId = NetworkInventoryAction.SOURCE_TYPE_ANVIL_MATERIAL;
                action.inventorySlot = 1;
                action.oldItem = toIngredient.clone();
                action.newItem = fromIngredient.clone();
                fixedPacket.actions[6] = action;

                action = new NetworkInventoryAction();
                action.sourceType = NetworkInventoryAction.SOURCE_TODO;
                action.windowId = NetworkInventoryAction.SOURCE_TYPE_ANVIL_MATERIAL;
                action.inventorySlot = 3;
                action.oldItem = toTemplate.clone();
                action.newItem = fromTemplate.clone();
                fixedPacket.actions[7] = action;

                transactionPacket = fixedPacket;
            }
        }

        List<InventoryAction> actions = new ArrayList<>();
        for (NetworkInventoryAction networkInventoryAction : transactionPacket.actions) {
            InventoryAction a = networkInventoryAction.createInventoryAction(this);

            if (a == null) {
                this.getServer().getLogger().debug("Unmatched inventory action from " + this.username + ": " + networkInventoryAction);
                this.needSendInventory = true;
                return;
            }

            if (a instanceof BeaconItemAction) {
                // 伴随提示的槽位扣款由客户端预演，服务器在方块实体确认包到达时结算。
                // The client predicts the debit in this packet. The server settles it on block entity confirmation.
                this.needSendInventory = true;
                return;
            }

            actions.add(a);
        }

        if (this.isInventoryServerAuthoritative()
                && transactionPacket.transactionType == InventoryTransactionPacket.TYPE_NORMAL
                && isServerAuthoritativeLegacyDropTransaction(transactionPacket, actions)) {
            InventoryTransaction transaction = new InventoryTransaction(this, actions);
            if (!transaction.execute()) {
                this.server.getLogger().debug("Failed to execute SAI legacy drop transaction from " + this.username
                        + " with actions: " + Arrays.toString(transactionPacket.actions));
                this.needSendInventory = true;
            }
            return;
        }

        if (this.shouldRejectLegacyInventoryUiTransaction(transactionPacket)) {
            this.server.getLogger().debug(this.username + ": dropping legacy InventoryTransaction UI transaction while SAI is enabled");
            this.needSendInventory = true;
            return;
        }

        if (transactionPacket.isCraftingPart) {
            if (LoomTransaction.isIn(actions)) {
                if (this.loomTransaction == null) {
                    this.loomTransaction = new LoomTransaction(this, actions);
                } else {
                    for (InventoryAction action : actions) {
                        this.loomTransaction.addAction(action);
                    }
                }
                if (this.loomTransaction.canExecute()) {
                    if (this.loomTransaction.execute()) {
                        level.addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_BLOCK_LOOM_USE);
                    }
                }
                this.loomTransaction = null;
                return;
            }

            if (StonecutterTransaction.isIn(actions)) {
                if (this.stonecutterTransaction == null) {
                    this.stonecutterTransaction = new StonecutterTransaction(this, actions);
                } else {
                    for (InventoryAction action : actions) {
                        this.stonecutterTransaction.addAction(action);
                    }
                }
                if (this.stonecutterTransaction.canExecute()) {
                    if (this.stonecutterTransaction.execute()) {
                        level.addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_BLOCK_STONECUTTER_USE);
                    }
                    this.stonecutterTransaction = null;
                } else if (this.stonecutterTransaction.getActionList().size() >= 4) {
                    this.setNeedSendInventory(true);
                    this.stonecutterTransaction = null;
                }
                return;
            }

            if (this.craftingTransaction == null) {
                this.craftingTransaction = new CraftingTransaction(this, actions);
            } else {
                for (InventoryAction action : actions) {
                    this.craftingTransaction.addAction(action);
                }
            }

            if (this.craftingTransaction.getPrimaryOutput() != null && this.craftingTransaction.canExecute()) {
                try {
                    this.craftingTransaction.execute();
                } catch (Exception e) {
                    this.server.getLogger().debug("Executing crafting transaction failed");
                }
                this.craftingTransaction = null;
            }
            return;
        } else if (this.protocol >= ProtocolInfo.v1_16_0 && transactionPacket.isEnchantingPart) {
            if (this.enchantTransaction == null) {
                this.enchantTransaction = new EnchantTransaction(this, actions);
            } else {
                for (InventoryAction action : actions) {
                    this.enchantTransaction.addAction(action);
                }
            }
            if (this.enchantTransaction.canExecute()) {
                this.enchantTransaction.execute();
                this.enchantTransaction = null;
            }
            return;
        } else if (this.protocol >= ProtocolInfo.v1_16_0 && transactionPacket.isRepairItemPart) {
            Sound sound = null;
            if (SmithingTransaction.isIn(actions)) {
                if (this.smithingTransaction == null) {
                    this.smithingTransaction = new SmithingTransaction(this, actions);
                } else {
                    for (InventoryAction action : actions) {
                        this.smithingTransaction.addAction(action);
                    }
                }
                if (this.smithingTransaction.canExecute()) {
                    try {
                        if (this.smithingTransaction.execute()) {
                            sound = Sound.SMITHING_TABLE_USE;
                        }
                    } finally {
                        this.smithingTransaction = null;
                    }
                }
            } else if (GrindstoneTransaction.isIn(actions)) {
                if (this.grindstoneTransaction == null) {
                    this.grindstoneTransaction = new GrindstoneTransaction(this, actions);
                } else {
                    for (InventoryAction action : actions) {
                        this.grindstoneTransaction.addAction(action);
                    }
                }
                if (this.grindstoneTransaction.canExecute()) {
                    if (this.grindstoneTransaction.execute()) {
                        Collection<Player> players = level.getChunkPlayers(getChunkX(), getChunkZ()).values();
                        players.remove(this);
                        if (!players.isEmpty()) {
                            level.addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_BLOCK_GRINDSTONE_USE);
                        }
                        int exp = this.grindstoneTransaction.getExperienceDropped();
                        if (exp > 0) {
                            Inventory grindstoneInv = this.getWindowById(Player.GRINDSTONE_WINDOW_ID);
                            if (grindstoneInv instanceof GrindstoneInventory gInv) {
                                Position grindstonePos = gInv.getHolder();
                                level.dropExpOrb(grindstonePos.add(0.5, 0.5, 0.5), exp);
                            }
                        }
                    }
                    this.grindstoneTransaction = null;
                }
            } else {
                if (this.repairItemTransaction == null) {
                    this.repairItemTransaction = new RepairItemTransaction(this, actions);
                } else {
                    for (InventoryAction action : actions) {
                        this.repairItemTransaction.addAction(action);
                    }
                }
                if (this.repairItemTransaction.canExecute()) {
                    this.repairItemTransaction.execute();
                    this.repairItemTransaction = null;
                }
            }

            if (sound != null) {
                Collection<Player> players = level.getChunkPlayers(getChunkX(), getChunkZ()).values();
                players.remove(this);
                if (!players.isEmpty()) {
                    level.addSound(this, sound, 1f, 1f, players);
                }
            }
            return;
        } else if (transactionPacket.isTradeItemPart) {
            if (this.tradingTransaction == null) {
                this.tradingTransaction = new TradingTransaction(this, actions);
            } else {
                for (InventoryAction action : actions) {
                    this.tradingTransaction.addAction(action);
                }
            }
            if (this.tradingTransaction.canExecute()) {
                this.tradingTransaction.execute();

                for (Inventory tradeInventoryView : this.tradingTransaction.getInventories()) {
                    if (tradeInventoryView instanceof TradeInventory tradeInventory) {
                        EntityVillager ent = tradeInventory.getHolder();
                        ent.namedTag.putBoolean("traded", true);
                        for (Tag tag : ent.getRecipes().getAll()) {
                            CompoundTag ta = (CompoundTag) tag;
                            if (ta.getCompound("buyA").getShort("id") == tradeInventory.getItem(0).getId()) {
                                int tradeXP = ta.getInt("traderExp");
                                this.level.dropExpOrb(this, ta.getByte("rewardExp"));
                                ent.addExperience(tradeXP);
                                this.level.addSound(this, Sound.RANDOM_ORB, 0, 3f, this);
                            }
                        }
                    }
                }

                this.tradingTransaction = null;
            }
            return;
        } else if (this.craftingTransaction != null) {
            if (!handleQuickCraft(transactionPacket, actions, this.craftingTransaction)) {
                this.craftingTransaction = null;
            }
            return;
        } else if (this.protocol >= ProtocolInfo.v1_16_0 && this.enchantTransaction != null) {
            if (!handleQuickCraft(transactionPacket, actions, this.enchantTransaction)) {
                this.enchantTransaction = null;
            }
            return;
        } else if (this.protocol >= ProtocolInfo.v1_16_0 && this.repairItemTransaction != null) {
            if (!handleQuickCraft(transactionPacket, actions, this.repairItemTransaction)) {
                this.repairItemTransaction = null;
            }
            return;
        } else if (this.protocol >= ProtocolInfo.v1_16_0 && this.smithingTransaction != null) {
            if (!handleQuickCraft(transactionPacket, actions, this.smithingTransaction)) {
                this.smithingTransaction = null;
            }
            return;
        } else if (this.grindstoneTransaction != null) {
            if (!handleQuickCraft(transactionPacket, actions, this.grindstoneTransaction)) {
                this.grindstoneTransaction = null;
            }
            return;
        }

        boolean resyncInventoryAfterLegacyTransaction = false;
        try {
            switch (transactionPacket.transactionType) {
                case InventoryTransactionPacket.TYPE_NORMAL:
                    if (this.isInventorySAIGateActive()) {
                        this.server.getLogger().debug(this.username + ": dropping legacy InventoryTransaction TYPE_NORMAL while SAI is enabled");
                        this.needSendInventory = true;
                        break;
                    }

                    InventoryTransaction transaction = new InventoryTransaction(this, actions);
                    if (!transaction.execute()) {
                        this.server.getLogger().debug("Failed to execute inventory transaction from " + this.username + " with actions: " + Arrays.toString(transactionPacket.actions));
                        failedTransactions++;
                        if (failedTransactions > 15) {
                            this.close("", "Too many failed inventory transactions");
                        }
                    }
                    break;
                case InventoryTransactionPacket.TYPE_MISMATCH:
                    if (transactionPacket.actions.length > 0) {
                        this.server.getLogger().debug("Expected 0 actions for mismatch, got " + transactionPacket.actions.length + ", " + Arrays.toString(transactionPacket.actions));
                    }
                    this.needSendInventory = true;
                    break;
                case InventoryTransactionPacket.TYPE_USE_ITEM:
                    resyncInventoryAfterLegacyTransaction = this.isInventoryServerAuthoritative();
                    UseItemData useItemData;
                    BlockVector3 blockVector;

                    try {
                        useItemData = (UseItemData) transactionPacket.transactionData;
                        blockVector = useItemData.blockPos;
                        face = useItemData.face;
                    } catch (Exception ignored) {
                        break;
                    }

                    if (useItemData.actionType == InventoryTransactionPacket.USE_ITEM_ACTION_CLICK_AIR
                            && this.handleHoldToUseClick(useItemData, CrossbowInput.Source.INVENTORY_TRANSACTION)) {
                        break;
                    }

                    boolean heldSlotChanged = inventory.getHeldItemIndex() != useItemData.hotbarSlot;
                    if (isStaleBrushContinuation(useItemData, heldSlotChanged)) {
                        return;
                    }
                    if (heldSlotChanged) {
                        inventory.equipItem(useItemData.hotbarSlot);
                    }

                    switch (useItemData.actionType) {
                        case InventoryTransactionPacket.USE_ITEM_ACTION_CLICK_BLOCK:
                            handleBlockClick(useItemData, heldSlotChanged);
                            break;
                        case InventoryTransactionPacket.USE_ITEM_ACTION_BREAK_BLOCK:
                            if (!this.spawned || !this.isAlive()) {
                                break;
                            }

                            this.resetCraftingGridType();

                            Item i = this.getInventory().getItemInHand();
                            Item oldItem = i.clone();
                            Level breakLevel = this.level;

                            if (this.canInteract(blockVector.add(0.5, 0.5, 0.5), this.isCreative() ? 13 : 7)
                                    && (i = this.level.useBreakOn(blockVector.asVector3(), face, i, this, true)) != null) {
                                if (this.isSurvival() || this.isAdventure()) {
                                    this.getFoodData().addBedrockExhaustion(0.005);
                                    if (!i.equals(oldItem) || i.getCount() != oldItem.getCount()) {
                                        if (oldItem.getId() == i.getId() || i.getId() == 0) {
                                            inventory.setItemInHand(i);
                                        } else {
                                            server.getLogger().debug("Tried to set item " + i.getId() + " but " + this.username + " had item " + oldItem.getId() + " in their hand slot");
                                        }
                                        inventory.sendHeldItem(this.getViewers().values());
                                    }
                                }
                                break;
                            }

                            this.armDeniedCreativeBreakCorrection(blockVector);
                            inventory.sendContents(this);
                            inventory.sendHeldItem(this);

                            if (blockVector.distanceSquared(this) < 10000) {
                                if (this.sendRefusedBlockLayers(breakLevel, blockVector.asVector3())) {
                                    this.resendRefusedBlockActors(breakLevel, blockVector.asVector3());
                                }
                            }
                            break;
                        case InventoryTransactionPacket.USE_ITEM_ACTION_CLICK_AIR:
                            if (!this.tryAcceptClickAir()) {
                                return;
                            }

                            Vector3 directionVector = this.getDirectionVector();
                            if (inventory.getHeldItemIndex() != useItemData.hotbarSlot) {
                                inventory.equipItem(useItemData.hotbarSlot);
                            }

                            // 旁观者模式检查：如果启用了客户端旁观模式，则完全阻止交互（不触发事件）
                            // 如果未启用，则允许触发事件但不允许实际破坏方块（假旁观模式，类似创造模式）
                            // Spectator mode check: If client spectator mode is enabled, completely block interaction (no event trigger)
                            // If not enabled, allow event trigger but prevent actual block breaking (fake spectator mode, similar to creative mode)
                            if (this.isSpectator() && this.server.useClientSpectator) {
                                return;
                            }

                            item = this.inventory.getItemInHand();
                            boolean predictedFullConsumption = UsingItemReceive.isPredictedFullConsumption(
                                    item, useItemData.itemInHand);
                            if (!UsingItemReceive.shouldUseClickAirItem(item, useItemData.itemInHand)) {
                                server.getLogger().debug(this.username + ": CLICK_AIR held item mismatch, server="
                                        + item + ", client=" + useItemData.itemInHand);
                                this.needSendHeldItem = true;
                                break;
                            }

                            if (UsingItemReceive.shouldIgnoreDuplicateClickAirStart(
                                    this.isUsingItem(),
                                    UsingItemReceive.isHoldToUseItem(item),
                                    this.startAction >= 0 ? this.server.getTick() - this.startAction : 0)) {
                                break;
                            }

                            if (!this.allowRightClickAir(item, directionVector, face)) {
                                this.needSendHeldItem = true;
                                break;
                            }

                            if (item.onClickAir(this, directionVector)) {
                                if (this.isSurvival() || this.isAdventure()) {
                                    if (item.getId() == 0 || this.inventory.getItemInHandFast().getId() == item.getId()) {
                                        this.inventory.setItemInHand(item);
                                    } else {
                                        server.getLogger().debug("Tried to set item " + item.getId() + " but " + this.username + " had item " + this.inventory.getItemInHandFast().getId() + " in their hand slot");
                                    }
                                }

                                if (!this.isUsingItem()) {
                                    this.setUsingItem(item.canRelease());
                                    break;
                                }

                                int ticksUsed = this.server.getTick() - this.startAction;
                                this.setUsingItem(false);
                                if (!item.onUse(this, ticksUsed)) {
                                    this.inventory.sendContents(this);
                                }
                            } else if (predictedFullConsumption) {
                                this.needSendHeldItem = true;
                            }
                            break;
                        case InventoryTransactionPacket.USE_ITEM_ACTION_USE_AS_ATTACK:
                            // 1.21.110+ clients jab with a spear through the attack button: they send this
                            // action and no USE_ITEM_ON_ENTITY attack, so without it the jab neither hit
                            // anything nor wore the spear down.
                            if (this.isSpectator() || !this.spawned || !this.isAlive()) {
                                break;
                            }
                            item = this.inventory.getItemInHand();
                            if (!(item instanceof ItemSpear spear)) {
                                break;
                            }
                            if (useItemData.itemInHand == null || !item.equalsFast(useItemData.itemInHand)) {
                                this.needSendHeldItem = true;
                                break;
                            }
                            int jabTick = this.server.getTick();
                            if (!isSpearJabReady(this.lastSpearJabTick, jabTick, spear.getJabCooldownTicks())) {
                                break;
                            }
                            this.lastSpearJabTick = jabTick;
                            spear.onJab(this);
                            break;
                        default:
                            break;
                    }
                    break;
                case InventoryTransactionPacket.TYPE_USE_ITEM_ON_ENTITY:
                    resyncInventoryAfterLegacyTransaction = this.isInventoryServerAuthoritative();
                    UseItemOnEntityData useItemOnEntityData = (UseItemOnEntityData) transactionPacket.transactionData;

                    Entity target = this.level.getEntity(useItemOnEntityData.entityRuntimeId);
                    if (target == null) {
                        return;
                    }

                    if (inventory.getHeldItemIndex() != useItemOnEntityData.hotbarSlot) {
                        inventory.equipItem(useItemOnEntityData.hotbarSlot);
                    }

                    if (!useItemOnEntityData.itemInHand.equalsFast(this.inventory.getItemInHand())) {
                        this.inventory.sendHeldItem(this);
                    }

                    item = this.inventory.getItemInHand();

                    switch (useItemOnEntityData.actionType) {
                        case InventoryTransactionPacket.USE_ITEM_ON_ENTITY_ACTION_INTERACT:
                            if (this.distanceSquared(target) > 256) {
                                this.getServer().getLogger().debug(username + ": target entity is too far away");
                                return;
                            }

                            this.breakingBlock = null;
                            this.setUsingItem(false);

                            PlayerInteractEntityEvent playerInteractEntityEvent = new PlayerInteractEntityEvent(this, target, item, useItemOnEntityData.clickPos);
                            if (this.isSpectator()) {
                                playerInteractEntityEvent.setCancelled();
                            }
                            getServer().getPluginManager().callEvent(playerInteractEntityEvent);

                            if (playerInteractEntityEvent.isCancelled()) {
                                break;
                            }

                            if (target.onInteract(this, item, useItemOnEntityData.clickPos) && (this.isSurvival() || this.isAdventure())) {
                                if (item.isTool()) {
                                    if (item.useOn(target) && item.getDamage() >= item.getMaxDurability()) {
                                        level.addSoundToViewers(this, Sound.RANDOM_BREAK);
                                        level.addParticle(new ItemBreakParticle(this, item));
                                        item = new ItemBlock(Block.get(BlockID.AIR));
                                    }
                                } else if (item.count > 1) {
                                    item.count--;
                                } else {
                                    item = new ItemBlock(Block.get(BlockID.AIR));
                                }

                                if (item.getId() == 0 || this.inventory.getItemInHandFast().getId() == item.getId()) {
                                    this.inventory.setItemInHand(item);
                                } else {
                                    server.getLogger().debug("Tried to set item " + item.getId() + " but " + this.username + " had item " + this.inventory.getItemInHandFast().getId() + " in their hand slot");
                                }
                            }
                            break;
                        case InventoryTransactionPacket.USE_ITEM_ON_ENTITY_ACTION_ATTACK:
                            if (target.getId() == this.getId()) {
                                this.kick(PlayerKickEvent.Reason.INVALID_PVP, "Tried to attack invalid player");
                                return;
                            }

                            if (!this.canInteractEntity(target, isCreative() ? 8 : 5)) {
                                break;
                            } else if (target instanceof Player playerTarget) {
                                if ((playerTarget.gamemode & 0x01) > 0 || !this.server.pvpEnabled) {
                                    break;
                                }
                            }

                            this.breakingBlock = null;
                            this.setUsingItem(false);

                            if (this.sleeping != null) {
                                this.getServer().getLogger().debug(username + ": USE_ITEM_ON_ENTITY_ACTION_ATTACK while sleeping");
                                return;
                            }

                            if (this.inventoryOpen) {
                                this.getServer().getLogger().debug(username + ": USE_ITEM_ON_ENTITY_ACTION_ATTACK while viewing inventory");
                                return;
                            }

                            Enchantment[] enchantments = item.getEnchantments();
                            float itemDamage = item.getAttackDamage(this);
                            float maceFallDistance = item.isMace() ? (float) (this.highestPosition - this.y) : 0f;
                            for (Enchantment enchantment : enchantments) {
                                itemDamage += enchantment.getDamageBonus(target, this);
                            }

                            Map<DamageModifier, Float> damage = new EnumMap<>(DamageModifier.class);
                            damage.put(DamageModifier.BASE, itemDamage);

                            float knockBack = 0.3f;
                            Enchantment knockBackEnchantment = item.getEnchantment(Enchantment.ID_KNOCKBACK);
                            if (knockBackEnchantment != null) {
                                knockBack += knockBackEnchantment.getLevel() * 0.1f;
                            }

                            EntityDamageByEntityEvent entityDamageByEntityEvent = new EntityDamageByEntityEvent(this, target, DamageCause.ENTITY_ATTACK, damage, knockBack, enchantments);
                            entityDamageByEntityEvent.setHitPosition(useItemOnEntityData.clickPos);
                            entityDamageByEntityEvent.setBreakShield(item.canBreakShield());
                            if (this.isSpectator()) {
                                entityDamageByEntityEvent.setCancelled();
                            }
                            if ((target instanceof Player) && !this.level.getGameRules().getBoolean(GameRule.PVP)) {
                                entityDamageByEntityEvent.setCancelled();
                            }

                            if (!target.attack(entityDamageByEntityEvent)) {
                                if (item.isTool() && !this.isCreative()) {
                                    this.inventory.sendContents(this);
                                }
                                break;
                            }

                            for (Enchantment enchantment : item.getEnchantments()) {
                                enchantment.doPostAttack(this, target);
                            }

                            if (item instanceof ItemMace mace) {
                                mace.onPostAttack(this, target, maceFallDistance, itemDamage);
                            }

                            if (item.isTool() && !this.isCreative()) {
                                if (item.useOn(target) && item.getDamage() >= item.getMaxDurability()) {
                                    level.addSoundToViewers(this, Sound.RANDOM_BREAK);
                                    level.addParticle(new ItemBreakParticle(this, item));
                                    this.inventory.setItemInHand(Item.get(0));
                                } else if (item.getId() == 0 || this.inventory.getItemInHandFast().getId() == item.getId()) {
                                    this.inventory.setItemInHand(item);
                                } else {
                                    server.getLogger().debug("Tried to set item " + item.getId() + " but " + this.username + " had item " + this.inventory.getItemInHandFast().getId() + " in their hand slot");
                                }
                            }
                            return;
                        default:
                            break;
                    }
                    break;
                case InventoryTransactionPacket.TYPE_RELEASE_ITEM:
                    resyncInventoryAfterLegacyTransaction = this.isInventoryServerAuthoritative();
                    if (this.isSpectator()) {
                        this.needSendInventory = true;
                        break;
                    }

                    ReleaseItemData releaseItemData = (ReleaseItemData) transactionPacket.transactionData;
                    boolean releasingSpear = this.inventory.getItemInHandFast() instanceof ItemSpear;
                    if ((releasingSpear || !this.isJavaClient()) && (releaseItemData.hand != 0
                            || releaseItemData.hotbarSlot != this.inventory.getHeldItemIndex())) {
                        break;
                    }
                    try {
                        switch (releaseItemData.actionType) {
                            case InventoryTransactionPacket.RELEASE_ITEM_ACTION_RELEASE:
                                if (this.inventory.getItemInHandFast() instanceof ItemCrossbow) {
                                    this.crossbowInput().release(releaseItemData);
                                    return;
                                }
                                if (this.isUsingItem()) {
                                    item = this.inventory.getItemInHand();
                                    int ticksUsed = this.server.getTick() - this.startAction;
                                    if (!item.onRelease(this, ticksUsed)) {
                                        this.inventory.sendContents(this);
                                    }
                                    // The finally block clears even an early or rejected release.
                                } else if (!releasingSpear) {
                                    this.inventory.sendContents(this);
                                }
                                return;
                            case InventoryTransactionPacket.RELEASE_ITEM_ACTION_CONSUME:
                                if (this.protocol >= 388) {
                                    break;
                                }

                                Item itemInHand = this.inventory.getItemInHand();
                                PlayerItemConsumeEvent consumeEvent = new PlayerItemConsumeEvent(this, itemInHand);
                                if (itemInHand.getId() == Item.POTION) {
                                    this.server.getPluginManager().callEvent(consumeEvent);
                                    if (consumeEvent.isCancelled()) {
                                        this.inventory.sendContents(this);
                                        break;
                                    }

                                    Potion potion = Potion.getPotion(itemInHand.getDamage());
                                    if (this.gamemode == SURVIVAL || this.gamemode == ADVENTURE) {
                                        this.getInventory().decreaseCount(this.getInventory().getHeldItemIndex());
                                        this.inventory.addItem(new ItemGlassBottle());
                                    }
                                    this.level.getVibrationManager().callVibrationEvent(new VibrationEvent(this, this.add(0, this.getEyeHeight()), VibrationType.DRINK));
                                    if (potion != null) {
                                        potion.applyPotion(this);
                                    }
                                } else {
                                    this.server.getPluginManager().callEvent(consumeEvent);
                                    if (consumeEvent.isCancelled()) {
                                        this.inventory.sendContents(this);
                                        break;
                                    }

                                    Food food = Food.getByRelative(itemInHand);
                                    if (food != null && food.eatenBy(this)) {
                                        this.getInventory().decreaseCount(this.getInventory().getHeldItemIndex());
                                        this.level.getVibrationManager().callVibrationEvent(new VibrationEvent(this, this.add(0, this.getEyeHeight()), VibrationType.EAT));
                                    }
                                }
                                return;
                            default:
                                this.getServer().getLogger().debug(username + ": unknown release item action type: " + releaseItemData.actionType);
                                break;
                        }
                    } finally {
                        this.setUsingItem(false);
                    }
                    break;
                default:
                    this.inventory.sendContents(this);
                    break;
            }
        } finally {
            if (resyncInventoryAfterLegacyTransaction) {
                this.needSendInventory = true;
            }
        }
    }

    private boolean shouldRejectLegacyInventoryUiTransaction(InventoryTransactionPacket packet) {
        return this.isInventorySAIGateActive()
                && (packet.transactionType == InventoryTransactionPacket.TYPE_NORMAL
                || packet.isCraftingPart
                || packet.isEnchantingPart
                || packet.isRepairItemPart
                || packet.isTradeItemPart);
    }

    static boolean isServerAuthoritativeLegacyDropTransaction(InventoryTransactionPacket packet, List<InventoryAction> actions) {
        if (packet.transactionType != InventoryTransactionPacket.TYPE_NORMAL
                || packet.actions == null
                || packet.actions.length != 2
                || actions.size() != 2) {
            return false;
        }

        DropItemAction dropAction = null;
        SlotChangeAction slotChange = null;
        for (InventoryAction action : actions) {
            if (action instanceof DropItemAction) {
                dropAction = (DropItemAction) action;
            } else if (action instanceof SlotChangeAction) {
                slotChange = (SlotChangeAction) action;
            } else {
                return false;
            }
        }
        if (dropAction == null || slotChange == null) {
            return false;
        }

        NetworkInventoryAction worldAction = null;
        NetworkInventoryAction containerAction = null;
        for (NetworkInventoryAction networkAction : packet.actions) {
            if (networkAction.sourceType == NetworkInventoryAction.SOURCE_WORLD) {
                if (worldAction != null) {
                    return false;
                }
                worldAction = networkAction;
            } else if (networkAction.sourceType == NetworkInventoryAction.SOURCE_CONTAINER) {
                if (containerAction != null) {
                    return false;
                }
                containerAction = networkAction;
            } else {
                return false;
            }
        }
        if (worldAction == null || containerAction == null) {
            return false;
        }

        if (worldAction.inventorySlot != InventoryTransactionPacket.ACTION_MAGIC_SLOT_DROP_ITEM
                || containerAction.windowId != ContainerIds.INVENTORY
                || slotChange.getSlot() != containerAction.inventorySlot
                || !(slotChange.getInventory() instanceof PlayerInventory)) {
            return false;
        }

        Item droppedItem = worldAction.newItem;
        Item oldItem = containerAction.oldItem;
        Item newItem = containerAction.newItem;
        if (droppedItem == null || droppedItem.isNull()
                || oldItem == null || oldItem.isNull()
                || newItem == null) {
            return false;
        }
        int droppedCount = droppedItem.getCount();
        // Client may report the emptied slot as AIR with a non-zero count → treat as 0.
        int remainingCount = newItem.isNull() ? 0 : newItem.getCount();
        // Count conservation only (drop + remainder = old). NBT is not re-checked
        // here: SlotChangeAction.isValid() validates it against server slot state.
        if (droppedCount <= 0 || oldItem.getCount() != remainingCount + droppedCount) {
            return false;
        }
        if (!droppedItem.equals(oldItem, true, false)) {
            return false;
        }
        return newItem.isNull() || newItem.equals(oldItem, true, false);
    }

    private boolean handleQuickCraft(InventoryTransactionPacket packet, List<InventoryAction> actions, InventoryTransaction transaction) {
        if (transaction.checkForItemPart(actions)) {
            for (InventoryAction action : actions) {
                transaction.addAction(action);
            }
            return true;
        } else {
            if (Nukkit.DEBUG > 1) {
                this.server.getLogger().debug(this.username + ": unexpected normal inventory action with incomplete transaction, refusing to execute " + packet);
            }
            this.removeAllWindows(false);
            this.needSendInventory = true;
            return false;
        }
    }

    /**
     * Replays the block actions of a single input tick in causal order.
     *
     * <p>{@link cn.nukkit.network.protocol.PlayerAuthInputPacket} collects the block actions of a
     * tick into an {@link java.util.EnumMap}, so the order in which the client sent them is lost and
     * the values are iterated by {@link PlayerActionType} ordinal instead. The client finishes a
     * block and reaches for the next one in one tick, sending
     * {@code PREDICT_DESTROY_BLOCK(finished)} followed by {@code START_DESTROY_BLOCK(next)}; the
     * ordinals replay that backwards, because {@code START_DESTROY_BLOCK} is the first constant of
     * the enum and {@code PREDICT_DESTROY_BLOCK} is close to the last. Starting the next block first
     * moves {@code lastBreak} to the current millisecond, and the completion that follows is then
     * judged against a timer that started an instant ago: {@link cn.nukkit.level.Level#useBreakOn}
     * reports {@code fastBreak} and the finished block is refused and sent back to the player.
     *
     * <p>Actions that END a destruction therefore run before the ones that begin or continue one.
     * The sort is stable, so actions of the same group keep the order they already had.
     */
    static List<PlayerBlockActionData> orderBlockActions(Collection<PlayerBlockActionData> actions) {
        if (actions.isEmpty()) {
            return List.of();
        }
        List<PlayerBlockActionData> ordered = new ArrayList<>(actions);
        if (ordered.size() > 1) {
            ordered.sort(Comparator.comparingInt(action -> endsBlockDestruction(action.getAction()) ? 0 : 1));
        }
        return ordered;
    }

    /**
     * Does this action end the destruction of a block rather than begin or continue one?
     */
    static boolean endsBlockDestruction(PlayerActionType action) {
        return action == PlayerActionType.PREDICT_DESTROY_BLOCK
                || action == PlayerActionType.ABORT_DESTROY_BLOCK
                || action == PlayerActionType.STOP_DESTROY_BLOCK;
    }

    private void onBlockBreakContinue(Vector3 pos, BlockFace face) {
        if (this.isBreakingBlock()) {
            Block block = this.level.getBlock(pos, false);
            this.level.addParticle(new PunchBlockParticle(pos, block, face));
        }
    }

    private void onBlockBreakStart(Vector3 pos, BlockFace face) {
        BlockVector3 blockPos = pos.asBlockVector3();
        long currentBreak = System.currentTimeMillis();

        // 旁观者模式检查：如果启用了客户端旁观模式，则完全阻止交互（不触发事件）
        // 如果未启用，则允许触发事件但不允许实际破坏方块（假旁观模式，类似创造模式）
        // Spectator mode check: If client spectator mode is enabled, completely block interaction (no event trigger)
        // If not enabled, allow event trigger but prevent actual block breaking (fake spectator mode, similar to creative mode)
        if (this.isSpectator() && this.server.useClientSpectator) {
            return;
        }

        // HACK: Client spams multiple left clicks so we need to skip them.
        if (((currentBreak - this.lastBreak) < 10 && this.lastBreakPosition.equals(blockPos)) || pos.distanceSquared(this) > 100) {
            return;
        }

        Level interactionLevel = this.level;
        Block target = interactionLevel.getBlock(pos);
        PlayerInteractEvent playerInteractEvent = new PlayerInteractEvent(this, this.inventory.getItemInHand(), target, face,
                target.getId() == 0 ? Action.LEFT_CLICK_AIR : Action.LEFT_CLICK_BLOCK);
        this.getServer().getPluginManager().callEvent(playerInteractEvent);
        if (playerInteractEvent.isCancelled()) {
            this.needSendHeldItem = true;
            if (this.sendRefusedBlockLayers(interactionLevel, pos)) {
                this.resendRefusedBlockActors(interactionLevel, pos);
            }
            return;
        }

        if (target.onTouch(this, playerInteractEvent.getAction()) != 0) {
            return;
        }

        Block block = target.getSide(face);
        if (block.getId() == Block.FIRE || block.getId() == Block.SOUL_FIRE) {
            this.level.setBlock(block, Block.get(BlockID.AIR), true);
            this.level.addLevelSoundEvent(block, LevelSoundEventPacket.SOUND_EXTINGUISH_FIRE);
            return;
        }

        // 假旁观模式：不显示破坏进度，类似创造模式
        // Fake spectator mode: Don't show break progress, similar to creative mode
        if (!this.isCreative() && !this.isSpectator()) {
            double breakTime = Math.ceil(target.calculateBreakTime(this.inventory.getItemInHand(), this) * 20);
            if (breakTime > 0) {
                LevelEventPacket pk = new LevelEventPacket();
                pk.evid = LevelEventPacket.EVENT_BLOCK_START_BREAK;
                pk.x = (float) pos.x;
                pk.y = (float) pos.y;
                pk.z = (float) pos.z;
                pk.data = (int) (65535 / breakTime);
                this.getLevel().addChunkPacket(pos.getFloorX() >> 4, pos.getFloorZ() >> 4, pk);

                // 优化反矿透时玩家的挖掘体验
                if (this.getLevel().antiXrayEnabled()) {
                    Vector3[] vector3s = new Vector3[5];
                    int index = 0;
                    for (BlockFace each : BlockFace.values()) {
                        if (each == face) {
                            continue;
                        }
                        int tmpX = target.getFloorX() + each.getXOffset();
                        int tmpY = target.getFloorY() + each.getYOffset();
                        int tmpZ = target.getFloorZ() + each.getZOffset();
                        int neighborBlockId = this.getLevel().getBlockIdAt(tmpX, tmpY, tmpZ);
                        if (neighborBlockId < Block.MAX_BLOCK_ID && Level.xrayableBlocks[neighborBlockId]) {
                            vector3s[index] = new Vector3(tmpX, tmpY, tmpZ);
                            index++;
                        }
                    }
                    this.getLevel().sendBlocks(new Player[]{this}, vector3s, UpdateBlockPacket.FLAG_ALL);
                }
            }
        }

        this.breakingBlock = target;
        this.lastBreak = currentBreak;
        this.lastBreakPosition = blockPos;
    }

    private void onBlockBreakAbort(Vector3 pos, BlockFace face) {
        if (pos.distanceSquared(this) < 100) {
            LevelEventPacket pk = new LevelEventPacket();
            pk.evid = LevelEventPacket.EVENT_BLOCK_STOP_BREAK;
            pk.x = (float) pos.x;
            pk.y = (float) pos.y;
            pk.z = (float) pos.z;
            pk.data = 0;
            this.getLevel().addChunkPacket(pos.getFloorX() >> 4, pos.getFloorZ() >> 4, pk);
        }
        this.breakingBlock = null;
    }

    private void onBlockBreakComplete(BlockVector3 blockPos, BlockFace face) {
        if (!this.spawned || !this.isAlive() || this.isSpectator()) {
            return;
        }

        this.resetCraftingGridType();

        Item handItem = this.getInventory().getItemInHand();
        Item clone = handItem.clone();
        Level breakLevel = this.level;

        boolean canInteract = this.canInteract(blockPos.add(0.5, 0.5, 0.5), this.isCreative() ? 13 : 7);
        if (canInteract) {
            handItem = this.level.useBreakOn(blockPos.asVector3(), face, handItem, this, true);
            if (handItem == null) {
                this.armDeniedCreativeBreakCorrection(blockPos);
                if (this.sendRefusedBlockLayers(breakLevel, blockPos.asVector3())) {
                    this.resendRefusedBlockActors(breakLevel, blockPos.asVector3());
                }
            } else if (this.isSurvival() || this.isAdventure()) {
                this.getFoodData().addBedrockExhaustion(0.005);
                if (handItem.equals(clone) && handItem.getCount() == clone.getCount()) {
                    return;
                }

                if (clone.getId() == handItem.getId() || handItem.getId() == 0) {
                    inventory.setItemInHand(handItem);
                } else {
                    server.getLogger().debug("Tried to set item " + handItem.getId() + " but " + this.username + " had item " + clone.getId() + " in their hand slot");
                }
                inventory.sendHeldItem(this.getViewers().values());
            }
            return;
        }

        inventory.sendContents(this);
        inventory.sendHeldItem(this);

        this.armDeniedCreativeBreakCorrection(blockPos);

        if (blockPos.distanceSquared(this) < 10000) {
            if (this.sendRefusedBlockLayers(breakLevel, blockPos.asVector3())) {
                this.resendRefusedBlockActors(breakLevel, blockPos.asVector3());
            }
        }
    }

    /**
     * 拒绝的预测交互后，仅从已加载区块的权威存储按层重发方块，不触发同步区块加载。
     * <p>
     * Restores both block layers from still-loaded authoritative storage after a refused prediction,
     * never triggering a synchronous chunk load. Returns false when the world or chunk became invalid.
     */
    private boolean sendRefusedBlockLayers(Level origin, Vector3 pos) {
        if (this.level != origin || !origin.isYInRange(pos.getFloorY())) {
            return false;
        }
        FullChunk loaded = origin.getChunkIfLoaded(pos.getFloorX() >> 4, pos.getFloorZ() >> 4);
        if (loaded == null) {
            return false;
        }
        for (BlockLayer layer : BlockLayer.values()) {
            // Packet listeners may teleport the player or replace/unload the chunk synchronously.
            if (this.level != origin || origin.getChunkIfLoaded(pos.getFloorX() >> 4, pos.getFloorZ() >> 4) != loaded) {
                return false;
            }
            Block block = origin.getBlock(loaded, pos.getFloorX(), pos.getFloorY(), pos.getFloorZ(), layer, false);
            origin.sendBlocks(new Player[]{this}, new Block[]{block}, UpdateBlockPacket.FLAG_ALL_PRIORITY, layer);
        }
        return this.level == origin && origin.getChunkIfLoaded(pos.getFloorX() >> 4, pos.getFloorZ() >> 4) == loaded;
    }

    /**
     * 方块层全部重发后，补发公开的方块实体数据，含互惠相邻的双箱另一半。
     * <p>
     * Resends public block-actor data after the block layers, including the second half of a live,
     * adjacent, reciprocal double chest; never opens or mutates a container.
     */
    private void resendRefusedBlockActors(Level origin, Vector3... positions) {
        if (this.level != origin) {
            return;
        }
        List<BlockEntitySpawnable> actors = new ArrayList<>();
        for (Vector3 pos : positions) {
            BlockEntity actor = origin.getBlockEntityIfLoaded(pos);
            if (actor instanceof BlockEntitySpawnable spawnable && !spawnable.closed
                    && spawnable.getLevel() == origin) {
                actors.add(spawnable);
            }
        }
        // A refused prediction can flip or remove both halves; only a live reciprocal pair is relevant.
        for (int i = 0; i < actors.size(); i++) {
            if (actors.get(i) instanceof BlockEntityChest chest) {
                BlockEntityChest pair = chest.getPair();
                if (pair != null && !pair.closed && pair.getLevel() == origin
                        && pair.getFloorY() == chest.getFloorY()
                        && Math.abs(pair.getFloorX() - chest.getFloorX())
                        + Math.abs(pair.getFloorZ() - chest.getFloorZ()) == 1
                        && pair.getPair() == chest && origin.getBlockEntityIfLoaded(pair) == pair
                        && !containsIdentity(actors, pair)) {
                    actors.add(pair);
                    if (!this.sendRefusedBlockLayers(origin, pair)) {
                        actors.remove(actors.size() - 1);
                    }
                }
            }
        }
        for (BlockEntitySpawnable actor : actors) {
            if (this.level == origin && !actor.closed && actor.getLevel() == origin
                    && origin.getBlockEntityIfLoaded(actor) == actor) {
                actor.spawnTo(this);
            }
        }
    }

    private static boolean containsIdentity(List<BlockEntitySpawnable> actors, BlockEntitySpawnable actor) {
        for (BlockEntitySpawnable present : actors) {
            if (present == actor) {
                return true;
            }
        }
        return false;
    }

    /**
     * Sends a chat message as this player
     *
     * @param message message to send
     * @return successful
     */
    public boolean chat(String message) {
        this.resetCraftingGridType();
        this.craftingType = CRAFTING_SMALL;

        if (this.removeFormat) {
            message = TextFormat.clean(message, true);
        }

        int maxMsgLength = this.protocol >= ProtocolInfo.v1_18_0 ? 512 : 255;

        for (String msg : message.split("\n")) {
            if (msg.length() <= maxMsgLength && !msg.trim().isEmpty()) {
                PlayerChatEvent chatEvent = new PlayerChatEvent(this, msg);
                this.server.getPluginManager().callEvent(chatEvent);
                if (!chatEvent.isCancelled()) {
                    this.server.broadcastMessage(this.getServer().getLanguage().translateString(chatEvent.getFormat(), new String[]{chatEvent.getPlayer().displayName, chatEvent.getMessage()}), chatEvent.getRecipients());
                }
            }
        }

        return true;
    }

    public void emote(EmotePacket emote) {
        for (Player player : this.getViewers().values()) {
            if (player.protocol >= ProtocolInfo.v1_16_0) {
                player.dataPacket(emote);
            }
        }
    }

    public boolean kick() {
        return this.kick("");
    }

    public boolean kick(String reason, boolean isAdmin) {
        return this.kick(PlayerKickEvent.Reason.UNKNOWN, reason, isAdmin);
    }

    public boolean kick(String reason) {
        return kick(PlayerKickEvent.Reason.UNKNOWN, reason);
    }

    public boolean kick(PlayerKickEvent.Reason reason) {
        return this.kick(reason, true);
    }

    public boolean kick(PlayerKickEvent.Reason reason, String reasonString) {
        return this.kick(reason, reasonString, true);
    }

    public boolean kick(PlayerKickEvent.Reason reason, boolean isAdmin) {
        return this.kick(reason, reason.toString(), isAdmin);
    }

    public boolean kick(PlayerKickEvent.Reason reason, String reasonString, boolean isAdmin) {
        return kick(reason, reasonString, isAdmin, "");
    }

    public boolean kick(PlayerKickEvent.Reason reason, String reasonString, boolean isAdmin, String extraData) {
        PlayerKickEvent ev;
        this.server.getPluginManager().callEvent(ev = new PlayerKickEvent(this, reason, reasonString, this.getLeaveMessage(), extraData));
        if (!ev.isCancelled()) {
            String message;
            if (isAdmin) {
                if (!this.isBanned()) {
                    message = "Kicked!" + (!reasonString.isEmpty() ? " Reason: " + reasonString : "");
                } else {
                    message = reasonString;
                }
            } else {
                if (reasonString.isEmpty()) {
                    message = "disconnectionScreen.noReason";
                } else {
                    message = reasonString;
                }
            }

            this.close(ev.getQuitMessage(), message);

            return true;
        }

        return false;
    }

    public void setViewDistance(int distance) {
        this.viewDistance = distance;
        if (this.chunkRadius != distance) {
            this.nextChunkOrderRun = 0;
        }
        this.chunkRadius = distance;

        ChunkRadiusUpdatedPacket pk = new ChunkRadiusUpdatedPacket();
        pk.radius = distance;

        this.dataPacket(pk);
    }

    public int getViewDistance() {
        return this.chunkRadius;
    }

    public int getMaximumViewDistance() {
        return this.viewDistance;
    }

    @Override
    public void sendMessage(String message) {
        TextPacket pk = new TextPacket();
        pk.type = TextPacket.TYPE_RAW;
        pk.message = this.server.getLanguage().translateString(message);
        this.dataPacket(pk);
    }

    @Override
    public void sendMessage(TextContainer message) {
        if (message instanceof TranslationContainer) {
            this.sendTranslation(message.getText(), ((TranslationContainer) message).getParameters());
            return;
        }
        this.sendMessage(message.getText());
    }

    public void sendCommandOutput(CommandOutputContainer container) {
        if (this.level.getGameRules().getBoolean(GameRule.SEND_COMMAND_FEEDBACK)) {
            var pk = new CommandOutputPacket();
            // 客户端只替换消息键，不解析参数中的 %key，因此参数需在服务端翻译
            // The client resolves the message id only, not %key parameters, so localize them here
            for (var msg : container.getMessages()) {
                String[] params = msg.getParameters();
                String[] localized = this.server.getLanguage().translateParamKeys(params);
                pk.messages.add(localized == params ? msg
                        : new CommandOutputMessage(msg.isInternal(), msg.getMessageId(), localized, msg.getRawMessage()));
            }
            pk.commandOriginData = new CommandOriginData(CommandOriginData.Origin.PLAYER, this.getUniqueId(), "", null);//Only players can effect
            pk.type = CommandOutputType.ALL_OUTPUT;//Useless
            pk.successCount = container.getSuccessCount();//Useless,maybe used for server-client interaction
            this.dataPacket(pk);
        }
    }

    public void sendRawTextMessage(RawText text) {
        TextPacket pk = new TextPacket();
        pk.type = TextPacket.TYPE_OBJECT;
        pk.message = text.toRawText();
        this.dataPacket(pk);
    }

    public void sendTranslation(String message) {
        this.sendTranslation(message, new String[0]);
    }

    public void sendTranslation(String message, String[] parameters) {
        TextPacket pk = new TextPacket();
        if (!this.server.isLanguageForced()) {
            pk.type = TextPacket.TYPE_TRANSLATION;
            pk.message = this.server.getLanguage().translateString(message, parameters, "nukkit.");
            pk.parameters = this.server.getLanguage().translateParamKeys(parameters);
        } else {
            pk.type = TextPacket.TYPE_RAW;
            pk.message = this.server.getLanguage().translateString(message, parameters);
        }
        this.dataPacket(pk);
    }

    public void sendChat(String message) {
        this.sendChat("", message);
    }

    public void sendChat(String source, String message) {
        TextPacket pk = new TextPacket();
        pk.type = TextPacket.TYPE_CHAT;
        pk.source = source;
        pk.message = this.server.getLanguage().translateString(message);
        this.dataPacket(pk);
    }

    public void sendPopup(String message) {
        TextPacket pk = new TextPacket();
        pk.type = TextPacket.TYPE_POPUP;
        pk.message = message;
        this.dataPacket(pk);
    }

    @Deprecated
    public void sendPopup(String message, String subtitle) {
        this.sendPopup(message);
    }

    public void sendPopupJukebox(String message) {
        TextPacket pk = new TextPacket();
        pk.type = TextPacket.TYPE_JUKEBOX_POPUP;
        pk.message = message;
        this.dataPacket(pk);
    }

    public void sendPopupJukebox(String message, String[] parameters, boolean isLocalized) {
        TextPacket pk = new TextPacket();
        pk.type = TextPacket.TYPE_JUKEBOX_POPUP;
        pk.message = message;
        pk.parameters = parameters;
        pk.isLocalized = isLocalized;
        this.dataPacket(pk);
    }

    public void sendTip(String message) {
        TextPacket pk = new TextPacket();
        pk.type = TextPacket.TYPE_TIP;
        pk.message = message;
        this.dataPacket(pk);
    }

    public void clearTitle() {
        SetTitlePacket pk = new SetTitlePacket();
        pk.type = SetTitlePacket.TYPE_CLEAR;
        this.dataPacket(pk);
    }

    /**
     * Resets both title animation times and subtitle for the next shown title
     */
    public void resetTitleSettings() {
        SetTitlePacket pk = new SetTitlePacket();
        pk.type = SetTitlePacket.TYPE_RESET;
        this.dataPacket(pk);
    }

    public void setSubtitle(String subtitle) {
        SetTitlePacket pk = new SetTitlePacket();
        pk.type = SetTitlePacket.TYPE_SUBTITLE;
        pk.text = Strings.isNullOrEmpty(subtitle) ? " " : subtitle;
        this.dataPacket(pk);
    }

    /**
     * 设置一个JSON文本副标题。
     * <p>
     * Set a JSON text subtitle.
     *
     * @param text JSON文本<br>JSON text
     */
    public void setRawTextSubTitle(RawText text) {
        SetTitlePacket pk = new SetTitlePacket();
        pk.type = SetTitlePacket.TYPE_SUBTITLE_JSON;
        pk.text = text.toRawText();
        this.dataPacket(pk);
    }

    public void setTitleAnimationTimes(int fadein, int duration, int fadeout) {
        SetTitlePacket pk = new SetTitlePacket();
        pk.type = SetTitlePacket.TYPE_ANIMATION_TIMES;
        pk.fadeInTime = fadein;
        pk.stayTime = duration;
        pk.fadeOutTime = fadeout;
        this.dataPacket(pk);
    }

    private void setTitle(String text) {
        SetTitlePacket packet = new SetTitlePacket();
        packet.text = text;
        packet.type = SetTitlePacket.TYPE_TITLE;
        this.dataPacket(packet);
    }

    public void sendTitle(String title) {
        this.sendTitle(title, null, 20, 20, 5);
    }

    public void sendTitle(String title, String subtitle) {
        this.sendTitle(title, subtitle, 20, 20, 5);
    }

    public void sendTitle(String title, String subtitle, int fadeIn, int stay, int fadeOut) {
        this.setTitleAnimationTimes(fadeIn, stay, fadeOut);
        if (!Strings.isNullOrEmpty(subtitle)) {
            this.setSubtitle(subtitle);
        }
        // Title won't send if an empty string is used
        this.setTitle(Strings.isNullOrEmpty(title) ? " " : title);
    }

    /**
     * 设置一个JSON文本标题。
     * <p>
     * Set a JSON text title.
     *
     * @param text JSON文本<br>JSON text
     */
    public void setRawTextTitle(RawText text) {
        SetTitlePacket pk = new SetTitlePacket();
        pk.type = SetTitlePacket.TYPE_TITLE_JSON;
        pk.text = text.toRawText();
        this.dataPacket(pk);
    }

    public void sendActionBar(String title) {
        this.sendActionBar(title, 1, 0, 1);
    }

    public void sendActionBar(String title, int fadein, int duration, int fadeout) {
        SetTitlePacket pk = new SetTitlePacket();
        pk.type = SetTitlePacket.TYPE_ACTION_BAR;
        pk.text = Strings.isNullOrEmpty(title) ? " " : title;
        pk.fadeInTime = fadein;
        pk.stayTime = duration;
        pk.fadeOutTime = fadeout;
        this.dataPacket(pk);
    }

    /**
     * fadein=1,duration=0,fadeout=1
     *
     * @see #setRawTextActionBar(RawText, int, int, int)
     */
    public void setRawTextActionBar(RawText text) {
        this.setRawTextActionBar(text, 1, 0, 1);
    }

    /**
     * 设置一个JSON ActionBar消息。
     * <p>
     * Set a JSON ActionBar text.
     *
     * @param text     JSON文本<br>JSON text
     * @param fadein   淡入时间
     * @param duration 持续时间
     * @param fadeout  淡出时间
     */
    public void setRawTextActionBar(RawText text, int fadein, int duration, int fadeout) {
        SetTitlePacket pk = new SetTitlePacket();
        pk.type = SetTitlePacket.TYPE_ACTIONBAR_JSON;
        pk.text = text.toRawText();
        pk.fadeInTime = fadein;
        pk.stayTime = duration;
        pk.fadeOutTime = fadeout;
        this.dataPacket(pk);
    }

    /**
     * 设置指定itemCategory物品的冷却：服务端记录冷却结束的tick，同时把冷却显示效果发给客户端
     * <p>
     * Start a cool down for the given item category. The end tick is tracked server side, so
     * {@link #isItemCoolDownEnd(String)} stays authoritative even when the client ignores the
     * display packet, and the packet is still sent to clients that understand it.
     *
     * @param coolDown     the cool down, in ticks; zero or less clears the cool down
     * @param itemCategory the item category
     */
    public void setItemCoolDown(int coolDown, String itemCategory) {
        if (coolDown > 0) {
            this.itemCoolDownEnds.put(itemCategory, this.server.getTick() + coolDown);
        } else {
            this.itemCoolDownEnds.remove(itemCategory);
        }

        if (this.protocol < ProtocolInfo.v1_18_10) {
            return;
        }
        PlayerStartItemCoolDownPacket pk = new PlayerStartItemCoolDownPacket();
        pk.setCoolDownDuration(coolDown);
        pk.setItemCategory(itemCategory);
        this.dataPacket(pk);
    }

    /**
     * 获取指定itemCategory冷却结束的tick，没有冷却时返回0
     * <p>
     * Gets the server tick at which the cool down of the given item category ends, or {@code 0}
     * when this player has no running cool down for it.
     *
     * @param itemCategory the item category
     * @return the end tick, or 0
     */
    public int getItemCoolDownEnd(String itemCategory) {
        Integer end = this.itemCoolDownEnds.get(itemCategory);
        if (end == null) {
            return 0;
        }
        if (this.server.getTick() >= end) {
            // remove(key, value): an unconditional remove could clobber a cool down recorded concurrently
            this.itemCoolDownEnds.remove(itemCategory, end);
            return 0;
        }
        return end;
    }

    /**
     * Whether a spear jab arriving at {@code nowTick} may act. The client already waits for the
     * spear's swing cool down before it sends the jab; the server only refuses jabs that come
     * clearly faster than that, allowing a few ticks of network jitter.
     */
    static boolean isSpearJabReady(int lastJabTick, int nowTick, int coolDownTicks) {
        if (lastJabTick == Integer.MIN_VALUE) {
            return true;
        }
        return nowTick - lastJabTick >= Math.max(1, coolDownTicks - SPEAR_JAB_JITTER_TICKS);
    }

    private static final int SPEAR_JAB_JITTER_TICKS = 3;

    /**
     * Velocity of this player in blocks per tick from the last accepted movement, or zero when no
     * movement came in the last {@value #RECENT_VELOCITY_TICKS} ticks (the player stands still).
     */
    public Vector3 getRecentVelocity() {
        return recentVelocity(this.speed, this.speedSampleTick, this.speedSampleTicks, this.server.getTick());
    }

    static Vector3 recentVelocity(Vector3 speed, int sampleTick, int sampleTicks, int nowTick) {
        if (speed == null || sampleTick < 0 || nowTick - sampleTick > RECENT_VELOCITY_TICKS) {
            return new Vector3(0, 0, 0);
        }
        double ticks = Math.max(1, sampleTicks);
        // speed holds from - to: the step backwards.
        return new Vector3(-speed.x / ticks, -speed.y / ticks, -speed.z / ticks);
    }

    private static final int RECENT_VELOCITY_TICKS = 2;

    /**
     * 判断指定itemCategory的冷却是否已经结束
     * <p>
     * Whether the cool down of the given item category has ended. Item behaviours must ask this
     * before acting: the cool down belongs to the player, not to a single item stack, so two
     * identical items in the inventory share one cool down.
     *
     * @param itemCategory the item category
     * @return true when the item may be used again
     */
    public boolean isItemCoolDownEnd(String itemCategory) {
        return this.getItemCoolDownEnd(itemCategory) == 0;
    }

    /**
     * 发送一个弹出式消息框给玩家
     * <p>
     * Send a Toast message box to the player
     *
     * @param title   the title
     * @param content the content
     */
    public void sendToast(String title, String content) {
        title = Strings.isNullOrEmpty(title) ? " " : title;
        content = Strings.isNullOrEmpty(content) ? " " : content;
        if (this.protocol < ProtocolInfo.v1_19_0) {
            this.sendTitle(title, content);
            return;
        }
        ToastRequestPacket pk = new ToastRequestPacket();
        pk.title = title;
        pk.content = content;
        this.dataPacket(pk);
    }

    @Override
    public void spawnToAll() {
        // 在1.20.0中同一tick连续执行despawnFromAll和spawnToAll会导致玩家移动不可见
        if (this.server.getTick() == this.lastDespawnFromAllTick) {
            this.needSpawnToAll = true;
            return;
        }
        super.spawnToAll();
    }

    @Override
    public void despawnFromAll() {
        super.despawnFromAll();
        this.lastDespawnFromAllTick = this.server.getTick();
    }

    @Override
    public void close() {
        this.close("");
    }

    public void close(String message) {
        this.close(message, "generic");
    }

    public void close(String message, String reason) {
        this.close(message, reason, true);
    }

    public void close(String message, String reason, boolean notify) {
        this.close(message, reason, notify, null);
    }

    /**
     * @param failReason 断连包的 wire 枚举（v1_20_40+ 编码为序数），null 保持 DISCONNECTED；
     *                   调用方须确认客户端协议认识该序数
     * @param failReason the wire fail reason (encoded as an ordinal since v1_20_40);
     *                   null keeps DISCONNECTED, the caller must ensure the client's protocol knows the ordinal
     */
    public void close(String message, String reason, boolean notify, DisconnectFailReason failReason) {
        this.close(new TextContainer(message), reason, notify, failReason);
    }

    public void close(TextContainer message) {
        this.close(message, "generic");
    }

    public void close(TextContainer message, String reason) {
        this.close(message, reason, true);
    }

    public void close(TextContainer message, String reason, boolean notify) {
        this.close(message, reason, notify, null);
    }

    public void close(TextContainer message, String reason, boolean notify, DisconnectFailReason failReason) {
        // 登录核验独立于世界线程，重复关闭也必须先撤销它。
        // Cancel login verification even if level teardown has already completed.
        LoginChainVerifier.Verification verification = this.pendingLoginVerification;
        if (verification != null) {
            this.pendingLoginVerification = null;
            verification.cancel();
        }
        if (this.closeTeardownExecuted.get()) return;
        boolean defer;
        synchronized (this.preSpawnPacketLock) {
            // 退出事件可以重入 close，不能抢在存档前拆除玩家。
            // A reentrant quit listener must not tear down the player before the save.
            if (this.closing) return;
            defer = this.transferOwner != null && this.transferOwner != Thread.currentThread();
            this.closing = !defer;
        }
        if (defer) {
            this.server.getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE,
                    () -> this.close(message, reason, notify, failReason), 1);
            return;
        }
        try {
            if (this.connected && !this.closed) {
                this.resetTransientItemUse();
                if (notify && !reason.isEmpty()) this.sendDisconnect(reason, failReason);
                this.connected = false;
                this.finishDisconnect(message, reason, notify);
            } else {
                this.teardownOnLevelThread();
            }

            if (this.perm != null) {
                this.perm.clearPermissions();
                this.perm = null;
            }

            if (this.loggedIn) {
                this.server.getLogger().warning("(BUG) Player still logged in");
                this.interfaz.close(this, notify ? reason : "");
                this.server.removeOnlinePlayer(this);
                this.loggedIn = false;
            }
        } finally {
            synchronized (this.preSpawnPacketLock) {
                this.closing = false;
            }
        }
    }

    private void sendDisconnect(String reason, DisconnectFailReason failReason) {
        DisconnectPacket pk = new DisconnectPacket();
        pk.reason = failReason != null ? failReason : DisconnectFailReason.DISCONNECTED;
        pk.message = !this.gameVersion.isNetEase() && this.protocol >= ProtocolInfo.v1_21_93
                ? TextFormat.clean(TextFormat.colorize(reason)) : reason;
        this.forceDataPacket(pk, null);
    }

    private PlayerQuitEvent notifyQuitAndSave(TextContainer message, String reason) {
        if (this.username == null || this.username.isEmpty()) return null;
        PlayerQuitEvent event = null;
        try {
            event = new PlayerQuitEvent(this, message, true, reason);
            this.server.getPluginManager().callEvent(event);
        } catch (Throwable t) {
            this.server.getLogger().logException(t);
        }
        if (this.loggedIn && (event == null || event.getAutoSave())) {
            try {
                this.saveSerializedWithLevelThread();
            } catch (Throwable t) {
                this.server.getLogger().logException(t);
            }
        }
        return event;
    }

    private void finishDisconnect(TextContainer message, String reason, boolean notify) {
        final boolean wasSpawned = this.spawned;
        PlayerQuitEvent ev;
        boolean broadcastQuit;
        try {
            ev = this.notifyQuitAndSave(message, reason);
            if (this.uuid != null) {
                new ArrayList<>(this.server.playerList.values()).stream()
                        .filter(player -> !player.canSee(this))
                        .forEach(player -> player.showPlayer(this));
                this.hiddenPlayers.clear();
            }

            broadcastQuit = ev != null && wasSpawned && !Objects.equals(this.username, "")
                    && !Objects.equals(ev.getQuitMessage().toString(), "");

            this.teardownOnLevelThread();
        } finally {
            this.interfaz.close(this, notify ? reason : "");

            if (this.loggedIn) {
                this.server.removeOnlinePlayer(this);
                // 从曾收到过本玩家皮肤的其他观察者处清理记录（REMOVE 已由 removeOnlinePlayer 广播）。
                // Clear this player's UUID from viewers that previously received its list entry;
                // the REMOVE itself is broadcast by removeOnlinePlayer.
                this.server.getOnlinePlayers().values().stream()
                        .filter(p -> p != this)
                        .forEach(p -> {
                            p.sentSkins.remove(this.getUniqueId());
                            p.confirmedSkins.remove(this.getUniqueId());
                        });
                this.loggedIn = false;
            }
        }

        if (broadcastQuit) {
            this.server.broadcastMessage(ev.getQuitMessage());
        }

        this.server.getPluginManager().unsubscribeFromPermission(Server.BROADCAST_CHANNEL_USERS, this);
        this.server.getLogger().info(this.getServer().getLanguage().translateString("nukkit.player.logOut",
                TextFormat.AQUA + (this.getName() == null ? this.unverifiedUsername : this.getName()) + TextFormat.WHITE,
                this.getAddress(),
                String.valueOf(this.getPort()),
                this.getServer().getLanguage().translateString(reason)));
    }

    /**
     * 断线状态拆除投递到所属世界线程（与 onUpdate 串行）；超时回落策略同存档。
     * <p>
     * Disconnect teardown hopped to the owning level's thread; same fallback policy as save.
     */
    private void teardownOnLevelThread() {
        if (this.closeTeardownExecuted.get()) {
            return;
        }
        Level level = this.getLevel();
        if (level == null || !level.isParallelTickEnabled() || this.transferOwner == Thread.currentThread()) {
            this.performCloseTeardown();
            return;
        }
        CompletableFuture<Void> future = level.scheduleSyncTaskAndWait(this::performCloseTeardown);
        try {
            future.get(5, TimeUnit.SECONDS);
        } catch (TimeoutException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
                runAfterLevelThreadStops(level, "teardown player " + this.getName(), this::performCloseTeardown);
            } else if (levelThreadUnresponsive(future, level)) {
                runAfterLevelThreadStops(level, "teardown player " + this.getName(), this::performCloseTeardown);
            }
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RejectedExecutionException && !this.closeTeardownExecuted.get()) {
                this.server.getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE, this::teardownOnLevelThread, 1);
                return;
            }
            this.server.getLogger().logException(e.getCause());
        }
    }

    /**
     * close() 的状态拆除段，须与所属世界线程串行执行。
     * <p>
     * State-teardown of close(); must be serialized with the owning level thread.
     */
    private void performCloseTeardown() {
        if (!this.closeTeardownExecuted.compareAndSet(false, true)) {
            return;
        }

        // 饱和时把断线存档与拆除合并，避免第二次投递先于重试执行。
        // On saturation, save on the teardown turn so separate retries cannot be reordered.
        if (this.saveBeforeTeardown) {
            try {
                this.save();
            } catch (Exception e) {
                this.server.getLogger().logException(e);
            }
        }

        if (this.fishing != null) {
            try {
                this.stopFishing(false);
            } catch (Throwable t) {
                this.server.getLogger().logException(t);
            }
        }

        try {
            this.removeAllWindows(true);
        } catch (Throwable t) {
            this.server.getLogger().logException(t);
        }

        // 各步异常隔离，保证末尾注销必然执行（否则玩家泄漏在 Server.players）
        try {
            DataDrivenScreen.removeActiveScreen(this);
        } catch (Throwable t) {
            this.server.getLogger().logException(t);
        }

        try {
            this.unloadChunks(false);
        } catch (Throwable t) {
            this.server.getLogger().logException(t);
        }

        try {
            super.close();
        } catch (Throwable t) {
            this.server.getLogger().logException(t);
        }

        this.spawned = false;
        this.spawnInitCompleted = false;
        this.networkReady = false;
        this.windows.clear();
        this.topWindow = null;
        this.hasSpawned.clear();
        this.spawnPosition = null;

        if (this.riding instanceof EntityRideable) {
            this.riding.passengers.remove(this);
        }

        this.riding = null;

        this.inventory = null;
        this.chunk = null;

        this.server.removePlayer(this);
        this.newPosition = null;
    }

    /**
     * 断线保存，并行世界时投递到其世界线程执行；超时后停止线程再回落调用线程。
     * Disconnect save, hopped to the level's thread with a stop-then-inline timeout fallback.
     */
    private void saveSerializedWithLevelThread() {
        Level level = this.getLevel();
        if (level == null || !level.isParallelTickEnabled() || this.transferOwner == Thread.currentThread()) {
            this.save();
            return;
        }
        AtomicBoolean saved = new AtomicBoolean(false);
        Runnable saveOnce = () -> {
            if (this.closed) {
                // master 在此路径会抛异常并留日志；静默跳过会让断线存档丢失无从排查
                // master surfaced this as a logged exception; skipping silently would make
                // the lost disconnect save invisible
                this.server.getLogger().warning("Skipping disconnect save for " + this.getName()
                        + ": player already closed (progress since the last save is lost)");
                return;
            }
            if (saved.compareAndSet(false, true)) {
                this.save();
            }
        };
        CompletableFuture<Void> future = level.scheduleSyncTaskAndWait(saveOnce);
        try {
            future.get(5, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            this.server.getLogger().warning("Level thread for '" + level.getName()
                    + "' did not save player " + this.getName() + " within 5s; waiting once more");
            if (levelThreadUnresponsive(future, level)) {
                runAfterLevelThreadStops(level, "save player " + this.getName(), saveOnce);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            runAfterLevelThreadStops(level, "save player " + this.getName(), saveOnce);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RejectedExecutionException && !saved.get()) {
                this.saveBeforeTeardown = true;
                return;
            }
            this.server.getLogger().logException(e.getCause());
        }
    }

    /**
     * 等待所属线程生成玩家快照，切换世界后跟随新线程。
     * <p>
     * Complete after the player's owner takes the snapshot, following ownership changes.
     */
    @ApiStatus.Internal
    public CompletableFuture<Void> saveOnOwner(boolean async) {
        CompletableFuture<Void> result = new CompletableFuture<>();
        this.schedulePlayerSave(async, result.orTimeout(60, TimeUnit.SECONDS));
        return result;
    }

    private void schedulePlayerSave(boolean async, CompletableFuture<Void> result) {
        if (result.isDone()) return;
        if (!this.isOnline()) {
            result.completeExceptionally(new IllegalStateException("Player disconnected: " + this.getName()));
            return;
        }
        if (this.isChangingLevel()) {
            this.server.getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE,
                    () -> this.schedulePlayerSave(async, result), 1);
            return;
        }

        Level owner = this.isNetworkReady() ? this.getLevel() : null;
        Runnable save = () -> {
            if (result.isDone()) return;
            Level current = this.isNetworkReady() ? this.getLevel() : null;
            if (owner != current || this.isChangingLevel() || !this.isOnline()) {
                this.schedulePlayerSave(async, result);
                return;
            }
            if (async) this.save(true);
            else this.save();
            result.complete(null);
        };
        CompletableFuture<Void> task;
        if (owner != null) {
            task = owner.scheduleSyncTaskAndWait(save);
        } else {
            // 登录还在主线程上，交接后必须再次确认归属。
            // Login runs on the primary thread until the network handover.
            Executor primary = this.server.isPrimaryThread() ? Runnable::run
                    : job -> this.server.getScheduler().scheduleTask(InternalPlugin.INSTANCE, job);
            task = CompletableFuture.runAsync(save, primary);
        }
        task.whenComplete((v, error) -> {
            if (error != null) result.completeExceptionally(error);
        });
    }

    /**
     * Save player data to disk
     */
    public void save() {
        this.save(false);
    }

    /**
     * Save player data to disk
     *
     * @param async save asynchronously
     */
    public void save(boolean async) {
        if (this.closed) {
            throw new IllegalStateException("Tried to save closed player");
        }

        super.saveNBT();

        if (this.level != null) {
            this.namedTag.putString("Level", this.level.getFolderName());
            if (this.spawnPosition != null && this.spawnPosition.getLevel() != null) {
                this.namedTag.putString("SpawnLevel", this.spawnPosition.getLevel().getFolderName());
                this.namedTag.putInt("SpawnX", this.spawnPosition.getFloorX());
                this.namedTag.putInt("SpawnY", this.spawnPosition.getFloorY());
                this.namedTag.putInt("SpawnZ", this.spawnPosition.getFloorZ());
            }

            if (spawnBlockPosition == null) {
                namedTag.remove("SpawnBlockPositionX").remove("SpawnBlockPositionY").remove("SpawnBlockPositionZ").remove("SpawnBlockLevel");
            } else if (spawnBlockPosition.isValid()) {
                namedTag.putInt("SpawnBlockPositionX", spawnBlockPosition.getFloorX())
                        .putInt("SpawnBlockPositionY", spawnBlockPosition.getFloorY())
                        .putInt("SpawnBlockPositionZ", spawnBlockPosition.getFloorZ())
                        .putString("SpawnBlockLevel", this.spawnBlockPosition.getLevel().getFolderName());
            }

            CompoundTag achievements = new CompoundTag();
            for (String achievement : this.achievements) {
                achievements.putByte(achievement, 1);
            }

            this.namedTag.putCompound("Achievements", achievements);

            this.namedTag.putInt("playerGameType", this.gamemode);
            this.namedTag.putLong("lastPlayed", System.currentTimeMillis() / 1000);

            this.namedTag.putString("lastIP", this.getAddress());

            this.namedTag.putInt("EXP", this.exp);
            this.namedTag.putInt("expLevel", this.expLevel);

            this.getFoodData().save(this.namedTag);

            this.namedTag.putInt("TimeSinceRest", this.timeSinceRest);

            ListTag<StringTag> fogIdentifiers = new ListTag<>("fogIdentifiers");
            ListTag<StringTag> userProvidedFogIds = new ListTag<>("userProvidedFogIds");
            this.fogStack.forEach(fog -> {
                fogIdentifiers.add(new StringTag("", fog.identifier().toString()));
                userProvidedFogIds.add(new StringTag("", fog.userProvidedId()));
            });
            this.namedTag.putList(fogIdentifiers);
            this.namedTag.putList(userProvidedFogIds);

            this.namedTag.putInt("wardenWarningLevel", this.wardenWarningData.warningLevel);
            this.namedTag.putLong("wardenLastWarningTick", this.wardenWarningData.lastWarningTick);
            this.namedTag.putLong("wardenLastShriekTick", this.wardenWarningData.lastShriekTick);

            if (!this.username.isEmpty() && this.namedTag != null) {
                if (this.server.savePlayerDataByUuid) {
                    this.server.saveOfflinePlayerData(this.uuid, this.namedTag, async);
                } else {
                    this.server.saveOfflinePlayerData(this.username, this.namedTag, async);
                }
            }
        }
    }

    /**
     * Get player's username
     *
     * @return username
     */
    @Override
    public String getName() {
        return this.username;
    }

    public LangCode getLanguageCode() {
        return LangCode.valueOf(this.getLoginChainData().getLanguageCode());
    }

    private static void clearInventoryOnDeath(Inventory inventory) {
        if (inventory == null) return;
        inventory.getContents().forEach((slot, item) -> {
            if (!item.isKeepOnDeath()) inventory.clear(slot);
        });
    }

    @Override
    public void kill() {
        if (!this.spawned) {
            return;
        }

        boolean showMessages = this.level.getGameRules().getBoolean(GameRule.SHOW_DEATH_MESSAGES);
        String message = "";
        List<String> params = new ArrayList<>();
        EntityDamageEvent cause = this.getLastDamageCause();

        if (showMessages) {
            params.add(this.displayName);

            switch (cause == null ? DamageCause.CUSTOM : cause.getCause()) {
                case ENTITY_ATTACK:
                case THORNS:
                    if (cause instanceof EntityDamageByEntityEvent) {
                        Entity e = ((EntityDamageByEntityEvent) cause).getDamager();
                        killer = e;
                        if (e instanceof Player) {
                            message = "death.attack.player";
                            params.add(((Player) e).displayName);
                            break;
                        } else if (e instanceof EntityLiving) {
                            message = "death.attack.mob";
                            params.add(!Objects.equals(e.getNameTag(), "") ? e.getNameTag() : e.getName());
                            break;
                        } else {
                            params.add("Unknown");
                        }
                    }
                    break;
                case PROJECTILE:
                    if (cause instanceof EntityDamageByEntityEvent) {
                        Entity e = ((EntityDamageByEntityEvent) cause).getDamager();
                        killer = e;
                        if (e instanceof Player) {
                            message = "death.attack.arrow";
                            params.add(((Player) e).displayName);
                        } else if (e instanceof EntityLiving) {
                            message = "death.attack.arrow";
                            params.add(!Objects.equals(e.getNameTag(), "") ? e.getNameTag() : e.getName());
                            break;
                        } else {
                            params.add("Unknown");
                        }
                    }
                    break;
                case VOID:
                    message = "death.attack.outOfWorld";
                    break;
                case FALL:
                    if (cause.getFinalDamage() > 2) {
                        message = "death.fell.accident.generic";
                        break;
                    }
                    message = "death.attack.fall";
                    break;

                case SUFFOCATION:
                    message = "death.attack.inWall";
                    break;

                case LAVA:
                    message = "death.attack.lava";
                    break;

                case MAGMA:
                    message = "death.attack.magma";
                    break;

                case FIRE:
                    message = "death.attack.onFire";
                    break;

                case FIRE_TICK:
                    message = "death.attack.inFire";
                    break;

                case DROWNING:
                    message = "death.attack.drown";
                    break;

                case FREEZING:
                    message = "death.attack.freeze";
                    break;

                case CONTACT:
                    if (cause instanceof EntityDamageByBlockEvent) {
                        int id = ((EntityDamageByBlockEvent) cause).getDamager().getId();
                        if (id == Block.CACTUS) {
                            message = "death.attack.cactus";
                        } else if (id == Block.ANVIL) {
                            message = "death.attack.anvil";
                        }
                    }
                    break;

                case BLOCK_EXPLOSION:
                case ENTITY_EXPLOSION:
                    if (cause instanceof EntityDamageByEntityEvent) {
                        Entity e = ((EntityDamageByEntityEvent) cause).getDamager();
                        killer = e;
                        if (e instanceof Player) {
                            message = "death.attack.explosion.player";
                            params.add(((Player) e).displayName);
                        } else if (e instanceof EntityLiving) {
                            message = "death.attack.explosion.player";
                            params.add(!Objects.equals(e.getNameTag(), "") ? e.getNameTag() : e.getName());
                            break;
                        } else {
                            message = "death.attack.explosion";
                        }
                    } else {
                        message = "death.attack.explosion";
                    }
                    break;
                case MAGIC:
                    message = "death.attack.magic";
                    break;
                case LIGHTNING:
                    message = "death.attack.lightningBolt";
                    break;
                case HUNGER:
                    message = "death.attack.starve";
                    break;
                default:
                    message = "death.attack.generic";
                    break;
            }
        }

        PlayerDeathEvent ev = new PlayerDeathEvent(this, this.getDrops(), new TranslationContainer(message, params.toArray(new String[0])), this.expLevel);
        ev.setKeepInventory(this.level.gameRules.getBoolean(GameRule.KEEP_INVENTORY));
        ev.setKeepExperience(ev.getKeepInventory()); // Same as above
        this.server.getPluginManager().callEvent(ev);

        if (!ev.isCancelled()) {
            this.resetTransientItemUse();
            if (this.fishing != null) {
                this.stopFishing(false);
            }

            this.extinguish();
            this.health = 0;
            this.removeAllEffects(EntityPotionEffectEvent.Cause.DEATH);
            this.scheduleUpdate();
            this.timeSinceRest = 0;

            if (this.getKiller() != null && this.getKiller() instanceof EntityWalkingMob && ((EntityWalkingMob) this.getKiller()).isAngryTo == this.getId()) {
                ((EntityWalkingMob) this.getKiller()).isAngryTo = -1; // Reset golem target
                if (this.getKiller() instanceof EntityWolf) {
                    ((EntityWolf) this.getKiller()).setAngry(false);
                }
            }

            if (!ev.getKeepInventory() && this.level.getGameRules().getBoolean(GameRule.DO_ENTITY_DROPS)) {
                for (Item item : ev.getDrops()) {
                    if (!item.hasEnchantment(Enchantment.ID_VANISHING_CURSE)) {
                        this.level.dropItem(this, item, null, true, 40);
                    }
                }

                clearInventoryOnDeath(this.inventory);
                clearInventoryOnDeath(this.offhandInventory);
                clearInventoryOnDeath(this.playerUIInventory);
            } else {
                // 发包给客户端清除不死图腾，防止影响自杀等操作
                if (Entity.isTotem(this.getOffhandInventory().getItemFast(0))) {
                    InventorySlotPacket pk = new InventorySlotPacket();
                    pk.slot = 0;
                    pk.item = Item.AIR_ITEM;
                    int id = this.getWindowId(this.getOffhandInventory());
                    if (id != -1) {
                        pk.inventoryId = id;
                        pk.containerNameData = new FullContainerName(ContainerSlotType.OFFHAND, ContainerIds.INVENTORY);
                        this.dataPacket(pk);
                    }
                }
                int id = this.getWindowId(this.getInventory());
                if (id != -1) {
                    for (Entry<Integer, Item> entry : this.getInventory().getContents().entrySet()) {
                        if (Entity.isTotem(entry.getValue())) {
                            InventorySlotPacket pk = new InventorySlotPacket();
                            pk.slot = entry.getKey();
                            pk.item = Item.AIR_ITEM;
                            pk.inventoryId = id;
                            pk.containerNameData = new FullContainerName(
                                    pk.slot < 9 ? ContainerSlotType.HOTBAR : ContainerSlotType.INVENTORY,
                                    id
                            );
                            this.dataPacket(pk);
                        }
                    }
                }
            }

            if (!ev.getKeepExperience() && this.level.getGameRules().getBoolean(GameRule.DO_ENTITY_DROPS)) {
                if (this.isSurvival() || this.isAdventure()) {
                    int exp = ev.getExperience() * 7;
                    if (exp > 100) exp = 100;
                    this.getLevel().dropExpOrb(this, exp);
                }
                this.setExperience(0, 0);
            }

            if (showMessages && !ev.getDeathMessage().toString().isEmpty()) {
                this.server.broadcast(ev.getDeathMessage(), Server.BROADCAST_CHANNEL_USERS);

                if (this.protocol >= ProtocolInfo.v1_19_10) {
                    DeathInfoPacket pk = new DeathInfoPacket();
                    if (ev.getDeathMessage() instanceof TranslationContainer) {
                        pk.messageTranslationKey = this.server.getLanguage().translateString(ev.getDeathMessage().getText(), ((TranslationContainer) ev.getDeathMessage()).getParameters(), null);
                    } else {
                        pk.messageTranslationKey = ev.getDeathMessage().getText();
                    }
                    this.dataPacket(pk);
                }
            }

            RespawnPacket pk = new RespawnPacket();
            Position pos = this.getSpawn();
            pk.x = (float) pos.x;
            pk.y = (float) pos.y;
            pk.z = (float) pos.z;
            pk.respawnState = RespawnPacket.STATE_SEARCHING_FOR_SPAWN;
            this.dataPacket(pk);

            if (level.getGameRules().getBoolean(GameRule.DO_IMMEDIATE_RESPAWN)) {
                SetHealthPacket healthPk = new SetHealthPacket();
                healthPk.health = this.getMaxHealth();
                this.dataPacket(healthPk);
            }
        }
    }

    protected boolean handleRespawnRequest() {
        if (!this.spawned || this.isAlive() || !this.isOnline()) {
            return false;
        }

        this.respawn();
        return true;
    }

    protected void respawn() {
        if (this.server.isHardcore()) {
            this.setBanned(true);
            return;
        }

        this.craftingType = CRAFTING_SMALL;
        this.resetCraftingGridType();

        this.checkSpawnBlockPosition();
        if (this.spawnBlockPosition != null && this.spawnBlockPosition.isValid()) {
            Block spawnBlock = this.spawnBlockPosition.getLevelBlock();
            if (spawnBlock.getId() == BlockID.RESPAWN_ANCHOR) {
                BlockRespawnAnchor respawnAnchor = (BlockRespawnAnchor) spawnBlock;
                respawnAnchor.setCharge(respawnAnchor.getCharge() - 1);
                respawnAnchor.getLevel().setBlock(respawnAnchor, spawnBlock);
                respawnAnchor.getLevel().scheduleUpdate(respawnAnchor, 10);
                respawnAnchor.getLevel().addSound(this, Sound.RESPAWN_ANCHOR_DEPLETE, 1, 1, this);
            }
        }
        PlayerRespawnEvent playerRespawnEvent = new PlayerRespawnEvent(this, this.getSpawn());
        this.server.getPluginManager().callEvent(playerRespawnEvent);

        Position respawnPos = compatibleSpawn(playerRespawnEvent.getRespawnPosition());
        if (respawnPos == null) {
            return;
        }

        this.teleport(respawnPos, null);

        if (this.protocol < 388) {
            RespawnPacket respawnPacket = new RespawnPacket();
            respawnPacket.x = (float) respawnPos.x;
            respawnPacket.y = (float) respawnPos.y;
            respawnPacket.z = (float) respawnPos.z;
            this.dataPacket(respawnPacket);
        }

        this.sendExperience();
        this.sendExperienceLevel();

        this.setSprinting(false, false);
        this.setSneaking(false);
        this.setSwimming(false);
        this.setGliding(false);
        this.setCrawling(false);

        this.extinguish();
        this.setDataProperty(new ShortEntityData(Player.DATA_AIR, 400), false);
        this.deadTicks = 0;
        this.noDamageTicks = 60;

        this.removeAllEffects(EntityPotionEffectEvent.Cause.DEATH);
        this.setHealth(this.getMaxHealth());
        this.getFoodData().resetOnRespawn();

        this.sendData(this);

        this.setMovementSpeed(DEFAULT_SPEED);

        this.adventureSettings.update();
        this.inventory.sendContents(this);
        this.inventory.sendArmorContents(this);
        this.offhandInventory.sendContents(this);

        this.spawnToAll();

        // 观察者死亡期间 spawnTo 被存活守卫跳过且客户端实体已被移除，重生后补驱视野内实体
        for (long index : this.usedChunks.keySet()) {
            int chunkX = Level.getHashX(index);
            int chunkZ = Level.getHashZ(index);
            for (Entity entity : this.level.getChunkEntities(chunkX, chunkZ, false).values()) {
                if (this != entity && !entity.closed && entity.isAlive()) {
                    entity.spawnTo(this);
                }
            }
        }

        this.scheduleUpdate();
    }

    @Override
    public void setHealth(float newHealth) {
        if (newHealth < 1) {
            newHealth = 0;
        }

        super.setHealth(newHealth);

        // HACK: solve the client-side absorption bug
        if (this.spawned) {
            UpdateAttributesPacket pk = new UpdateAttributesPacket();
            pk.entries = new Attribute[]{Attribute.getAttribute(Attribute.MAX_HEALTH).setMaxValue(this.getAbsorption() % 2 != 0 ? this.getMaxHealth() + 1 : this.getMaxHealth()).setValue(this.health > 0 ? (this.health < getMaxHealth() ? this.health : getMaxHealth()) : 0)};
            pk.entityId = this.id;
            this.dataPacket(pk);
        }
    }

    @Override
    public void setMaxHealth(int newMaxHealth) {
        super.setMaxHealth(newMaxHealth);

        if (this.spawned) {
            UpdateAttributesPacket pk = new UpdateAttributesPacket();
            pk.entries = new Attribute[]{Attribute.getAttribute(Attribute.MAX_HEALTH).setMaxValue(this.getAbsorption() % 2 != 0 ? this.getMaxHealth() + 1 : this.getMaxHealth()).setValue(this.health > 0 ? (this.health < getMaxHealth() ? this.health : getMaxHealth()) : 0)};
            pk.entityId = this.id;
            this.dataPacket(pk);
        }
    }

    public int getExperience() {
        return this.exp;
    }

    public int getExperienceLevel() {
        return this.expLevel;
    }

    public void addExperience(int add) {
        if (add == 0) return;
        int added = this.exp + add;
        int level = this.expLevel;
        int most = calculateRequireExperience(level);
        while (added >= most) {
            added -= most;
            level++;
            most = calculateRequireExperience(level);
        }
        this.setExperience(added, level);
    }

    public static int calculateRequireExperience(int level) {
        if (level >= 30) {
            return 112 + (level - 30) * 9;
        } else if (level >= 15) {
            return 37 + (level - 15) * 5;
        } else {
            return 7 + (level << 1);
        }
    }

    public void setExperience(int exp) {
        setExperience(exp, this.expLevel);
    }

    public void setExperience(int exp, int level) {
        PlayerExperienceChangeEvent ev = new PlayerExperienceChangeEvent(this, this.exp, this.expLevel, exp, level);
        this.server.getPluginManager().callEvent(ev);

        if (ev.isCancelled()) {
            return;
        }

        this.exp = ev.getNewExperience();
        this.expLevel = ev.getNewExperienceLevel();

        this.sendExperienceLevel(this.expLevel);
        this.sendExperience(this.exp);
    }

    public void sendExperience() {
        sendExperience(this.exp);
    }

    public void sendExperience(int exp) {
        if (this.spawned) {
            this.setAttribute(Attribute.getAttribute(Attribute.EXPERIENCE).setValue(Math.max(0f, Math.min(1f, ((float) exp) / calculateRequireExperience(this.expLevel)))));
        }
    }

    public void sendExperienceLevel() {
        sendExperienceLevel(this.expLevel);
    }

    public void sendExperienceLevel(int level) {
        if (this.spawned) {
            this.setAttribute(Attribute.getAttribute(Attribute.EXPERIENCE_LEVEL).setValue(level));
        }
    }

    public void setAttribute(Attribute attribute) {
        UpdateAttributesPacket pk = new UpdateAttributesPacket();
        pk.entries = new Attribute[]{attribute};
        pk.entityId = this.id;
        this.dataPacket(pk);
    }

    @Override
    public void setMovementSpeed(float speed) {
        setMovementSpeed(speed, true);
    }

    /**
     * 设置玩家基础移动速度，修饰符（疾跑、药水等）叠加在该基础值之上。
     * <p>
     * Sets the player's base movement speed; modifiers (sprinting, effects, etc.) apply on top of it.
     *
     * @param speed 基础移动速度，默认为 {@link #DEFAULT_SPEED} / Base movement speed, defaults to {@link #DEFAULT_SPEED}
     * @param send  是否向客户端发送更新后的速度属性 / Whether to send the updated speed attribute to the client
     */
    public void setMovementSpeed(float speed, boolean send) {
        if (speed < 0 || !Float.isFinite(speed)) {
            server.getLogger().debug("Invalid setMovementSpeed: " + speed);
            return;
        }
        super.setMovementSpeed(speed);
        this.speedToSend = this.recalculateMovementSpeedToSend();
        if (this.spawned && send) {
            this.sendMovementSpeed();
        }
    }

    /**
     * 仅重算发送给客户端的速度，不改动基础速度字段。
     * <p>
     * Recomputes the client-bound speed only, leaving the base speed field untouched.
     */
    @Override
    public void recalculateMovementSpeed() {
        this.speedToSend = this.recalculateMovementSpeedToSend();
    }

    public void sendMovementSpeed() {
        Attribute attribute = Attribute.getAttribute(Attribute.MOVEMENT_SPEED).setValue(speedToSend).setDefaultValue(this.getMovementSpeed());
        this.setAttribute(attribute);
    }

    public Entity getKiller() {
        return killer;
    }

    @Override
    public boolean attack(EntityDamageEvent source) {
        if (!this.isAlive()) {
            return false;
        }

        if (this.isSpectator() || (this.isCreative() && source.getCause() != DamageCause.SUICIDE)) {
            source.setCancelled();
            return false;
        } else if (source.getCause() == DamageCause.FALL && this.getAllowFlight()) {
            source.setCancelled();
            return false;
        } else if (source.getCause() == DamageCause.FALL) {
            Position pos = this.getPosition().floor().add(0.5, -1, 0.5);
            int block = this.getLevel().getBlockIdAt(chunk, (int) pos.x, (int) pos.y, (int) pos.z);
            if (block == Block.SLIME_BLOCK) {
                if (!this.isSneaking()) {
                    source.setCancelled();
                    this.resetFallDistance();
                    return false;
                }
            }
        }

        if (super.attack(source)) {
            if (this.getLastDamageCause() == source && this.spawned) {
                EntityEventPacket pk = new EntityEventPacket();
                pk.eid = this.id;
                pk.event = EntityEventPacket.HURT_ANIMATION;
                this.dataPacket(pk);
            }
            return true;
        } else {
            return false;
        }
    }

    /**
     * Drops an item on the ground in front of the player. Returns if the item drop was successful.
     *
     * @param item to drop
     * @return bool if the item was dropped or if the item was null
     */
    public boolean dropItem(Item item) {
        if (!this.spawned || !this.isAlive()) {
            return false;
        }

        if (item.isNull()) {
            this.server.getLogger().debug(this.username + " attempted to drop a null item (" + item + ')');
            return true;
        }

        Vector3 motion = this.getDirectionVector().multiply(0.4);

        this.level.dropItem(this.add(0, 1.3, 0), item, motion, 40);

        this.setUsingItem(false);
        return true;
    }

    /**
     * Drops an item on the ground in front of the player. Returns the dropped item.
     *
     * @param item to drop
     * @return EntityItem if the item was dropped or null if the item was null
     */
    public EntityItem dropAndGetItem(Item item) {
        if (!this.spawned || !this.isAlive()) {
            return null;
        }

        if (item.isNull()) {
            this.server.getLogger().debug(this.getName() + " attempted to drop a null item (" + item + ')');
            return null;
        }

        Vector3 motion = this.getDirectionVector().multiply(0.4);

        this.setUsingItem(false);

        return this.level.dropAndGetItem(this.add(0, 1.3, 0), item, motion, 40);
    }

    public void sendPosition(Vector3 pos) {
        this.sendPosition(pos, this.yaw, this.pitch, this.headYaw);
    }

    public void sendPosition(Vector3 pos, double yaw) {
        this.sendPosition(pos, yaw, this.pitch, yaw);
    }

    public void sendPosition(Vector3 pos, double yaw, double pitch) {
        this.sendPosition(pos, yaw, pitch, yaw, MovePlayerPacket.MODE_NORMAL);
    }

    public void sendPosition(Vector3 pos, double yaw, double pitch, int mode) {
        this.sendPosition(pos, yaw, pitch, yaw, mode, null);
    }

    public void sendPosition(Vector3 pos, double yaw, double pitch, double headYaw) {
        this.sendPosition(pos, yaw, pitch, headYaw, MovePlayerPacket.MODE_NORMAL);
    }

    public void sendPosition(Vector3 pos, double yaw, double pitch, double headYaw, int mode) {
        this.sendPosition(pos, yaw, pitch, headYaw, mode, null);
    }

    public void sendPosition(Vector3 pos, double yaw, double pitch, int mode, Player[] targets) {
        this.sendPosition(pos, yaw, pitch, yaw, mode, targets);
    }

    public void sendPosition(Location pos, int mode) {
        this.sendPosition(pos, pos.yaw, pos.pitch, pos.headYaw, mode, null);
    }

    public void sendPosition(Vector3 pos, double yaw, double pitch, double headYaw, int mode, Player[] targets) {
        MovePlayerPacket pk = new MovePlayerPacket();
        pk.eid = this.getId();
        pk.x = (float) pos.x;
        pk.y = (float) (pos.y + this.getBaseOffset());
        pk.z = (float) pos.z;
        pk.headYaw = (float) headYaw;
        pk.pitch = (float) pitch;
        pk.yaw = (float) yaw;
        pk.mode = mode;
        pk.onGround = this.onGround;

        if (this.riding != null) {
            pk.ridingEid = this.riding.getId();
            pk.mode = MovePlayerPacket.MODE_PITCH;
        }

        this.ySize = 0;

        if (targets != null) {
            Server.broadcastPacket(targets, pk);
        } else {
            this.clearMovementInputs();
            this.pendingJumpTick = -1;

            this.dataPacket(pk);
        }
    }

    public void sendPosition(double x, double y, double z, double yaw, double pitch, int mode, Collection<Player> targets) {
        this.sendPosition(x, y, z, yaw, pitch, yaw, mode, targets);
    }

    public void sendPosition(double x, double y, double z, double yaw, double pitch, double headYaw, int mode, Collection<Player> targets) {
        MovePlayerPacket pk = new MovePlayerPacket();
        pk.eid = this.getId();
        pk.x = (float) x;
        pk.y = (float) y + this.getBaseOffset();
        pk.z = (float) z;
        pk.headYaw = (float) headYaw;
        pk.pitch = (float) pitch;
        pk.yaw = (float) yaw;
        pk.mode = mode;
        pk.onGround = this.onGround;

        if (this.riding != null) {
            pk.ridingEid = this.riding.getId();
            pk.mode = MovePlayerPacket.MODE_PITCH;
        }

        this.ySize = 0;

        if (targets != null) {
            Server.broadcastPacket(targets, pk);
        } else {
            this.dataPacket(pk);
        }
    }

    @Override
    protected void checkChunks() {
        if (this.chunk == null || (this.chunk.getX() != this.getChunkX() || this.chunk.getZ() != this.getChunkZ())) {
            if (this.chunk != null) {
                this.chunk.removeEntity(this);
            }
            this.chunk = this.level.getChunk(this.getChunkX(), this.getChunkZ(), true);

            if (!this.justCreated) {
                Map<Integer, Player> newChunk = this.level.getChunkPlayers(this.getChunkX(), this.getChunkZ());
                newChunk.remove(this.loaderId);

                for (Player player : new ArrayList<>(this.hasSpawned.values())) {
                    if (!newChunk.containsKey(player.loaderId)) {
                        this.despawnFrom(player);
                    } else {
                        newChunk.remove(player.loaderId);
                    }
                }

                for (Player player : newChunk.values()) {
                    this.spawnTo(player);
                }
            }

            if (this.chunk == null) {
                return;
            }

            this.chunk.addEntity(this);
        }
    }

    /**
     * 传送目标 3×3 就绪判定：拉取模式下还要求各列已派发方块数据。
     * <p>
     * Readiness for the 3×3 around the teleport target: in pull mode each column
     * must also have dispatched its block data.
     */
    protected boolean checkTeleportPosition() {
        if (this.teleportPosition == null) return false;
        int chunkX = this.teleportPosition.getChunkX();
        int chunkZ = this.teleportPosition.getChunkZ();

        int chunkSendRadius = Math.max(0, this.spawned ? this.chunkRadius : Math.max(this.chunkRadius, this.server.c_s_spawnThreshold));
        int maxChunkOffset = Math.min(TELEPORT_CHUNK_READY_OFFSET, chunkSendRadius);
        long chunkSendRadiusSqr = (long) chunkSendRadius * chunkSendRadius;
        int tick = this.server.getTick();
        for (int X = -maxChunkOffset; X <= maxChunkOffset; ++X) {
            for (int Z = -maxChunkOffset; Z <= maxChunkOffset; ++Z) {
                if ((long) X * X + (long) Z * Z > chunkSendRadiusSqr) {
                    continue;
                }
                long index = Level.chunkHash(chunkX + X, chunkZ + Z);
                if (!this.usedChunks.containsKey(index) || !this.usedChunks.get(index)) {
                    return false;
                }
                if (!this.isColumnDataReady(index, tick)) {
                    return false;
                }
            }
        }

        this.spawnToAll();
        this.teleportPosition = null;
        this.recordHorizontalSample(this.movementTimeNanos(), 0);
        this.horizontalImpulse = null;
        this.awaitingWorldLanding = false;
        return true;
    }

    /**
     * 出生点 3×3 是否有地形数据：非拉取模式恒为 true。
     * <p>
     * Whether spawn's 3×3 has terrain data: always true outside pull mode.
     */
    private boolean isSpawnAreaDataReady() {
        if (!this.isSubChunkPullMode()) {
            return true;
        }
        int centerX = this.getChunkX();
        int centerZ = this.getChunkZ();
        int tick = this.server.getTick();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (!this.isColumnDataReady(Level.chunkHash(centerX + dx, centerZ + dz), tick)) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * 该列数据是否就绪；状态对象缺失(mock)时视为就绪。
     * <p>
     * Whether the column's data is ready; a missing state object (mocks) counts as ready.
     */
    private boolean isColumnDataReady(long index, int tick) {
        PlayerSubChunkRequestState state = this.subChunkRequestState;
        return state == null || state.isColumnDataReady(index, tick, DATA_WAIT_TICKS);
    }

    private void trackColumnSent(long index, LevelChunkPacket shell) {
        PlayerSubChunkRequestState state = this.subChunkRequestState;
        if (state == null) return;
        int tick = this.server == null ? 0 : this.server.getTick();
        if (this.sendingViewChunks && !this.isLandingColumn(index)) {
            this.lastOuterChunkTick = tick;
        }
        state.onColumnSent(index, tick, shell != null);
        if (shell != null && PlayerChunkTransfer.clearsOverlappingColumns(this.getGameVersion())) {
            // 网易端还会在上限位置生成碰撞占位块。NetEase also installs a placeholder at the limit.
            int limit = shell.subChunkLimit;
            if (this.gameVersion.isNetEase() && limit >= 0) limit++;
            state.rememberAdvertisedSections(index, this.level.getDimensionData(), limit);
            this.getOrCreateChunkTransfer().onColumnSent(index, shell);
        } else if (this.chunkTransfer != null) {
            this.chunkTransfer.onColumnSent(index, shell);
        }
    }

    protected void sendPlayStatus(int status) {
        sendPlayStatus(status, false);
    }

    protected void sendPlayStatus(int status, boolean immediate) {
        PlayStatusPacket pk = new PlayStatusPacket();
        pk.status = status;

        if (immediate) {
            this.forceDataPacket(pk, null);
        } else {
            this.dataPacket(pk);
        }
    }

    @ApiStatus.Internal
    public boolean checkTeleportDestination(Position target) {
        if (canEnterFlatPosition(target)) {
            return true;
        }
        this.sendMessage(MSG_FLAT_HEIGHT);
        return false;
    }

    @Override
    public boolean teleport(Location location, TeleportCause cause) {
        if (!this.isOnline()) {
            return false;
        }

        Location from = this.getLocation();
        Location to = location;

        if (cause != null) {
            PlayerTeleportEvent event = new PlayerTeleportEvent(this, from, to, cause);
            this.server.getPluginManager().callEvent(event);
            if (event.isCancelled()) return false;
            to = event.getTo();
        }

        Location destination = to;
        return this.transferTo(destination.level, () -> this.finishTeleport(from, destination));
    }

    private boolean finishTeleport(Location from, Location to) {
        // HACK: solve the client-side teleporting bug (inside into the block)
        if (super.teleport(to.getY() == to.getFloorY() ? to.add(0, 0.00001, 0) : to, null)) { // null to prevent fire of duplicate EntityTeleportEvent
            this.resetTransientItemUse();
            this.cancelPendingPortalTransfer();
            this.removeAllWindows();
            this.formOpen = false;

            this.lastX = this.x;
            this.lastY = this.y;
            this.lastZ = this.z;
            this.lastYaw = this.yaw;
            this.lastPitch = this.pitch;

            if (from.getLevel() == to.getLevel()) {
                this.lastTeleportTick = this.server.getTick();
            }
            this.teleportPosition = this.getLocation();
            this.forceMovement = this.teleportPosition.clone();

            if (this.dimensionChangeInProgress) {
                this.dimensionChangeInProgress = false;
            } else {
                this.sendPosition(this.teleportPosition, MovePlayerPacket.MODE_TELEPORT);
                this.checkTeleportPosition();
                new ArrayList<>(this.dummyBossBars.values()).forEach(DummyBossBar::reshow);
            }

            this.resetFallDistance();
            this.nextChunkOrderRun = 0;
            this.resetClientMovement();

            this.setSwimming(false);
            this.setCrawling(false);

            this.level.getVibrationManager().callVibrationEvent(new VibrationEvent(this, from.clone(), VibrationType.TELEPORT));

            this.stopFishing(false);
            return true;
        }

        return false;
    }

    private void cancelPendingPortalTransfer() {
        this.pendingEndPortalOrigin = null;
        // 已完成的传送已清空目标，保留其计时以避免在出口立即回传。
        // Completed transfers have no target; preserve their timer to prevent an immediate return trip.
        if (this.portalPos != null) {
            this.portalPos = null;
            this.inPortalTicks = 0;
        }
    }

    public void checkSwimmingState() {
        if (this.isSwimming() && !this.isInsideOfWater()) {
            this.setSwimming(false);
        }
    }

    protected void forceSendEmptyChunks() {
        int chunkPositionX = this.getFloorX() >> 4;
        int chunkPositionZ = this.getFloorZ() >> 4;
        for (int x = -chunkRadius; x < chunkRadius; x++) {
            for (int z = -chunkRadius; z < chunkRadius; z++) {
                LevelChunkPacket chunk = new LevelChunkPacket();
                chunk.chunkX = chunkPositionX + x;
                chunk.chunkZ = chunkPositionZ + z;
                chunk.dimension = this.level.getDimension();
                chunk.data = new byte[0];
                this.dataPacket(chunk);
            }
        }
    }

    public void teleportImmediate(Location location) {
        this.teleportImmediate(location, TeleportCause.PLUGIN);
    }

    public void teleportImmediate(Location location, TeleportCause cause) {
        this.transferTo(location.level, () -> this.finishImmediateTeleport(location, cause));
    }

    private boolean finishImmediateTeleport(Location location, TeleportCause cause) {
        Location from = this.getLocation();
        if (super.teleport(location.add(0, 0.00001, 0), cause)) {
            // 立即传送会自行重置位置，不能让本次换维度抑制下一次普通传送。
            // This transfer sends its own reset. Do not suppress the next regular teleport.
            this.dimensionChangeInProgress = false;
            this.cancelPendingPortalTransfer();
            this.removeAllWindows();
            this.formOpen = false;

            if (from.getLevel().getId() != location.getLevel().getId()) { // Different level, update compass position
                SetSpawnPositionPacket pk = new SetSpawnPositionPacket();
                pk.spawnType = SetSpawnPositionPacket.TYPE_WORLD_SPAWN;
                Position spawn = location.getLevel().getSpawnLocation();
                pk.x = spawn.getFloorX();
                pk.y = spawn.getFloorY();
                pk.z = spawn.getFloorZ();
                pk.dimension = location.getLevel().getDimension();
                this.dataPacket(pk);
            }

            this.teleportPosition = this.getLocation();
            this.forceMovement = this.teleportPosition.clone();
            // 向下切图时，重置模式可能沿用旧地形，把玩家挤到相邻区块。
            // A downward reset can push the player across a chunk boundary against the old terrain.
            boolean descending = from.y > this.y && PlayerChunkTransfer.clearsOverlappingColumns(this.gameVersion)
                    && this.needsFullChunkReplacement(Level.chunkHash(this.getChunkX(), this.getChunkZ()));
            boolean worldTeleport = !this.dimensionFix560 && from.level != this.level && (this.awaitingWorldLanding || descending);
            this.sendPosition(this.forceMovement, worldTeleport ? MovePlayerPacket.MODE_TELEPORT : MovePlayerPacket.MODE_RESET);

            this.resetFallDistance();
            this.orderChunks();
            this.nextChunkOrderRun = 0;
            this.checkTeleportPosition();
            this.resetClientMovement();

            this.setSwimming(false);
            this.setCrawling(false);

            //DummyBossBar
            new ArrayList<>(this.getDummyBossBars().values()).forEach(DummyBossBar::reshow);
            // Weather
            this.getLevel().sendWeather(this);
            // Update time
            this.getLevel().sendTime(this);
            return true;
        }
        return false;
    }

    /**
     * Shows a new FormWindow to the player
     * You can find out FormWindow result by listening to PlayerFormRespondedEvent
     *
     * @param window to show
     * @return form id to use in {@link PlayerFormRespondedEvent}
     */
    public int showFormWindow(FormWindow window) {
        return showFormWindow(window, nextFormWindowId());
    }

    /**
     * 表单 ID 自增须与窗口 ID 同锁：主线程插件 API 与世界线程包处理并发自增会重号。
     * <p>
     * Form-id increment shares the window-id lock: concurrent increments from main-thread
     * plugin APIs and world-thread packet handling would mint duplicate ids.
     */
    private int nextFormWindowId() {
        synchronized (this.windowIdLock) {
            return this.formWindowCount++;
        }
    }

    /**
     * Shows a new FormWindow to the player
     * You can find out FormWindow result by listening to PlayerFormRespondedEvent
     *
     * @param window to show
     * @param id     form id
     * @return form id to use in {@link PlayerFormRespondedEvent}
     */
    public int showFormWindow(FormWindow window, int id) {
        if (formOpen) return -1;
        ModalFormRequestPacket packet = new ModalFormRequestPacket();
        packet.formId = id;
        packet.data = window.getJSONData(this.gameVersion);
        this.formWindows.put(packet.formId, window);
        this.dataPacket(packet);
        this.formOpen = true;
        return id;
    }

    /**
     * Close form windows sent with showFormWindow
     */
    public void closeFormWindows() {
        this.formOpen = false;
        this.formWindows.clear();
        if (this.protocol >= ProtocolInfo.v1_21_2) {
            this.dataPacket(new ClientboundCloseFormPacket());
        }
    }

    public void showDialogWindow(FormWindowDialog dialog) {
        showDialogWindow(dialog, true);
    }

    /**
     * 向玩家展示一个NPC对话框.
     * <p>
     * Show dialog window to the player.
     *
     * @param dialog NPC对话框<br>the dialog
     * @param book   如果为true,将会立即更新该{@link FormWindowDialog#getSceneName()}<br>If true, the {@link FormWindowDialog#getSceneName()} will be updated immediately.
     */
    public void showDialogWindow(FormWindowDialog dialog, boolean book) {
        String actionJson = dialog.getButtonJSONData();

        if (book && dialogWindows.getIfPresent(dialog.getSceneName()) != null) dialog.updateSceneName();
        dialog.getBindEntity().setDataProperty(new ByteEntityData(Entity.DATA_HAS_NPC_COMPONENT, 1));
        dialog.getBindEntity().setDataProperty(new StringEntityData(Entity.DATA_NPC_SKIN_DATA, dialog.getSkinData()));
        dialog.getBindEntity().setDataProperty(new StringEntityData(Entity.DATA_NPC_ACTIONS, actionJson));
        dialog.getBindEntity().setDataProperty(new StringEntityData(Entity.DATA_INTERACTIVE_TAG, dialog.getContent()));

        NPCDialoguePacket packet = new NPCDialoguePacket();
        packet.setUniqueEntityId(dialog.getEntityId());
        packet.setAction(NPCDialoguePacket.Action.OPEN);
        packet.setDialogue(dialog.getContent());
        packet.setNpcName(dialog.getTitle());
        if (book) packet.setSceneName(dialog.getSceneName());
        packet.setActionJson(dialog.getButtonJSONData());
        if (book) this.dialogWindows.put(dialog.getSceneName(), dialog);
        this.dataPacket(packet);
    }

    /**
     * Shows a new setting page in game settings
     * You can find out settings result by listening to PlayerFormRespondedEvent
     *
     * @param window to show on settings page
     * @return form id to use in {@link PlayerFormRespondedEvent}
     */
    public int addServerSettings(FormWindow window) {
        int id = nextFormWindowId();

        this.serverSettings.put(id, window);
        return id;
    }

    /**
     * Creates and sends a BossBar to the player
     *
     * @param text   The BossBar message
     * @param length The BossBar percentage
     * @return bossBarId  The BossBar ID, you should store it if you want to remove or update the BossBar later
     */
    public long createBossBar(String text, int length) {
        return this.createBossBar(new DummyBossBar.Builder(this).text(text).length(length).build());
    }

    /**
     * Creates and sends a BossBar to the player
     *
     * @param dummyBossBar DummyBossBar Object (Instantiate it by the Class Builder)
     * @return bossBarId  The BossBar ID, you should store it if you want to remove or update the BossBar later
     * @see DummyBossBar.Builder
     */
    public long createBossBar(DummyBossBar dummyBossBar) {
        this.dummyBossBars.put(dummyBossBar.getBossBarId(), dummyBossBar);
        dummyBossBar.create();
        return dummyBossBar.getBossBarId();
    }

    /**
     * Get a DummyBossBar object
     *
     * @param bossBarId The BossBar ID
     * @return DummyBossBar object
     * @see DummyBossBar#setText(String) Set BossBar text
     * @see DummyBossBar#setLength(float) Set BossBar length
     * @see DummyBossBar#setColor(BossBarColor) Set BossBar color
     */
    public DummyBossBar getDummyBossBar(long bossBarId) {
        return this.dummyBossBars.getOrDefault(bossBarId, null);
    }

    /**
     * Get all DummyBossBar objects
     *
     * @return DummyBossBars Map
     */
    public Map<Long, DummyBossBar> getDummyBossBars() {
        return dummyBossBars;
    }

    /**
     * Updates a BossBar
     *
     * @param text      The new BossBar message
     * @param length    The new BossBar length
     * @param bossBarId The BossBar ID
     */
    public void updateBossBar(String text, int length, long bossBarId) {
        DummyBossBar bossBar = this.dummyBossBars.get(bossBarId);
        if (bossBar != null) {
            bossBar.setText(text);
            bossBar.setLength(length);
        }
    }

    /**
     * Removes a BossBar
     *
     * @param bossBarId The BossBar ID
     */
    public void removeBossBar(long bossBarId) {
        DummyBossBar bossBar = this.dummyBossBars.get(bossBarId);
        if (bossBar != null) {
            bossBar.destroy();
            this.dummyBossBars.remove(bossBarId);
        }
    }

    public int getWindowId(Inventory inventory) {
        if (this.windows.containsKey(inventory)) {
            return this.windows.get(inventory);
        }

        return -1;
    }

    public Inventory getWindowById(int id) {
        return this.windowIndex.get(id);
    }

    public int addWindow(Inventory inventory) {
        return this.addWindow(inventory, null);
    }

    public int addWindow(Inventory inventory, Integer forceId) {
        return addWindow(inventory, forceId, false);
    }

    public int addWindow(Inventory inventory, Integer forceId, boolean isPermanent) {
        return addWindow(inventory, forceId, isPermanent, false);
    }

    public int addWindow(Inventory inventory, Integer forceId, boolean isPermanent, boolean alwaysOpen) {
        int cnt;
        // 窗口 ID 分配为"检查-自增-写入"复合操作：包处理在世界线程、插件 API 在主线程，
        // 并发进入会分配重复 ID 且 forcePut 静默驱逐同 ID 旧映射
        // Window-id allocation is a check-then-increment-then-put compound: world-thread
        // packet handling races main-thread plugin APIs and would mint duplicate ids
        synchronized (this.windowIdLock) {
            if (this.windows.containsKey(inventory)) {
                return this.windows.get(inventory);
            }
            if (forceId == null) {
                this.windowCnt = cnt = Math.max(MINIMUM_OTHER_WINDOW_ID, ++this.windowCnt % 99);
            } else {
                cnt = forceId;
            }
            this.windows.forcePut(inventory, cnt);
        }

        if (isPermanent) {
            this.permanentWindows.add(cnt);
        } else {
            this.topWindow = inventory;
        }

        if (this.spawned && !this.inventoryOpen && inventory.open(this)) {
            return cnt;
        } else if (!alwaysOpen) {
            if (!this.permanentWindows.contains(cnt)) {
                this.windows.remove(inventory);
                if (this.topWindow == inventory) {
                    this.topWindow = null;
                }
            }

            return -1;
        } else {
            inventory.getViewers().add(this);
        }

        return cnt;
    }

    public Optional<Inventory> getTopWindow() {
        if (this.topWindow != null && this.windows.containsKey(this.topWindow)
                && !this.permanentWindows.contains(this.windows.get(this.topWindow))) {
            return Optional.of(this.topWindow);
        }
        // Re-scan if the tracked reference is stale (e.g. removed outside removeWindow).
        Inventory fallback = null;
        for (Entry<Inventory, Integer> entry : this.snapshotWindows()) {
            if (!this.permanentWindows.contains(entry.getValue())) {
                fallback = entry.getKey();
                break;
            }
        }
        this.topWindow = fallback;
        return Optional.ofNullable(fallback);
    }

    public void removeWindow(Inventory inventory) {
        this.removeWindow(inventory, false);
    }

    protected void removeWindow(Inventory inventory, boolean isResponse) {
        inventory.close(this);
        // TODO: This needs a proper fix
        // Requiring isResponse here causes issues with inventory events and an item duplication glitch
        if (/*isResponse &&*/ !this.permanentWindows.contains(this.getWindowId(inventory))) {
            this.windows.remove(inventory);
            if (inventory == this.topWindow) {
                this.topWindow = null;
            }
        }
    }

    public void sendAllInventories() {
        for (Inventory inv : this.snapshotWindowKeys()) {
            if (this.protocol < ProtocolInfo.v1_2_0 && !(inv instanceof PlayerInventory)) {
                continue;
            }
            inv.sendContents(this);

            if (inv instanceof PlayerInventory) {
                ((PlayerInventory) inv).sendArmorContents(this);
            }
        }
    }

    protected void addDefaultWindows() {
        this.addWindow(this.getInventory(), ContainerIds.INVENTORY, true, true);

        this.playerUIInventory = new PlayerUIInventory(this);
        this.addWindow(this.playerUIInventory, ContainerIds.UI, true);
        this.addWindow(this.offhandInventory, ContainerIds.OFFHAND, true, true);

        this.craftingGrid = this.playerUIInventory.getCraftingGrid();
        this.addWindow(this.craftingGrid, ContainerIds.NONE);
    }

    public PlayerUIInventory getUIInventory() {
        return playerUIInventory;
    }

    public PlayerCursorInventory getCursorInventory() {
        return this.playerUIInventory.getCursorInventory();
    }

    public CraftingGrid getCraftingGrid() {
        return this.craftingGrid;
    }

    public TradeInventory getTradeInventory() {
        for (Inventory inv : this.snapshotWindowKeys()) {
            if (inv instanceof TradeInventory) {
                return (TradeInventory) inv;
            }
        }
        return null;
    }

    public void setCraftingGrid(CraftingGrid grid) {
        this.craftingGrid = grid;
        this.addWindow(grid, ContainerIds.NONE);
    }

    public void resetCraftingGridType() {
        if (this.playerUIInventory != null) {
            Item[] drops;

            if (this.craftingGrid != null) {
                // Creative UI contents are free items: never return or drop them on reset.
                // Closing a full inventory must not publish them to survival players.
                drops = this.isCreative() ? Item.EMPTY_ARRAY
                        : this.inventory.addItem(this.craftingGrid.getContents().values().toArray(Item.EMPTY_ARRAY));
                this.craftingGrid.clearAll();

                for (Item drop : drops) {
                    this.level.dropItem(this, drop);
                }
            }

            drops = this.isCreative() ? Item.EMPTY_ARRAY
                    : this.inventory.addItem(this.getCursorInventory().getItem(0));
            this.playerUIInventory.getCursorInventory().clear(0);

            for (Item drop : drops) {
                this.level.dropItem(this, drop);
            }

            // Don't trust the client to handle this
            this.moveBlockUIContents(Player.ANVIL_WINDOW_ID); // LOOM_WINDOW_ID is the same as ANVIL_WINDOW_ID?
            this.moveBlockUIContents(Player.ENCHANT_WINDOW_ID);
            this.moveBlockUIContents(Player.GRINDSTONE_WINDOW_ID);
            this.moveBlockUIContents(Player.SMITHING_WINDOW_ID);
            this.moveBlockUIContents(Player.STONECUTTER_WINDOW_ID);
            this.moveBlockUIContents(Player.CARTOGRAPHY_WINDOW_ID);

            this.playerUIInventory.resetContents();

            if (this.craftingGrid instanceof BigCraftingGrid && this.connected) {
                this.craftingGrid = this.playerUIInventory.getCraftingGrid();
                this.addWindow(this.craftingGrid, ContainerIds.NONE);
            }

        }
        this.craftingType = CRAFTING_SMALL;
    }

    /**
     * Move all block UI contents back to player inventory or drop them
     * @param window window id
     */
    private void moveBlockUIContents(int window) {
        Inventory inventory = this.getWindowById(window);
        if (inventory instanceof FakeBlockUIComponent) {
            Item[] drops = this.isCreative() ? Item.EMPTY_ARRAY
                    : this.inventory.addItem(inventory.getContents().values().toArray(Item.EMPTY_ARRAY));
            inventory.clearAll();
            for (Item drop : drops) {
                this.level.dropItem(this, drop);
            }
        }
    }

    private List<Entry<Inventory, Integer>> snapshotWindows() {
        synchronized (this.windows) {
            return new ArrayList<>(this.windows.entrySet());
        }
    }

    private List<Inventory> snapshotWindowKeys() {
        synchronized (this.windows) {
            return new ArrayList<>(this.windows.keySet());
        }
    }

    private List<Entry<Integer, Inventory>> snapshotWindowIndex() {
        synchronized (this.windows) {
            return new ArrayList<>(this.windowIndex.entrySet());
        }
    }

    /**
     * Remove all windows
     */
    public void removeAllWindows() {
        removeAllWindows(false);
    }

    /**
     * Remove all windows
     *
     * @param permanent remove permanent windows
     */
    public void removeAllWindows(boolean permanent) {
        for (Entry<Integer, Inventory> entry : this.snapshotWindowIndex()) {
            if (!permanent && this.permanentWindows.contains(entry.getKey())) {
                continue;
            }

            this.removeWindow(entry.getValue());
        }
    }

    public int getClosingWindowId() {
        return this.closingWindowId;
    }

    @Override
    public void setMetadata(String metadataKey, MetadataValue newMetadataValue) {
        this.server.getPlayerMetadata().setMetadata(this, metadataKey, newMetadataValue);
    }

    @Override
    public List<MetadataValue> getMetadata(String metadataKey) {
        return this.server.getPlayerMetadata().getMetadata(this, metadataKey);
    }

    @Override
    public boolean hasMetadata(String metadataKey) {
        return this.server.getPlayerMetadata().hasMetadata(this, metadataKey);
    }

    @Override
    public void removeMetadata(String metadataKey, Plugin owningPlugin) {
        this.server.getPlayerMetadata().removeMetadata(this, metadataKey, owningPlugin);
    }

    @Override
    public void onChunkChanged(FullChunk chunk) {
        long index = Level.chunkHash(chunk.getX(), chunk.getZ());
        Level source = this.level;
        if (source != null && source.isParallelTickEnabled() && !this.isChunkOwnerThread()) {
            if (!source.tryScheduleSyncTask(() -> {
                if (source == this.level && !this.isChangingLevel()) this.invalidateChunk(index);
            })) {
                this.server.getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE, () -> {
                    if (source == this.level && !this.closed) this.onChunkChanged(chunk);
                }, 1);
            }
            return;
        }
        this.invalidateChunk(index);
    }

    @Override
    public void onChunkRelit(FullChunk chunk) {
        if (this.receivesChunkLight()) this.onChunkChanged(chunk);
    }

    private void invalidateChunk(long index) {
        // 已下发的列重载期间仍可被请求。Keep the column in view while the client is pulling its replacement.
        boolean reloading = this.subChunkRequestState != null && this.subChunkRequestState.invalidateColumn(index);
        if (reloading) {
            if (this.usedChunks.replace(index, Boolean.FALSE) != null) this.chunkOrderDirty = true;
        } else if (this.usedChunks.containsKey(index)) {
            // 首包失效时同步注销旧订阅，保留填充队列中的位置以便下一轮重试。
            // Retire the invalid first send and its loader without losing its place in the population queue.
            this.releaseChunkSubscription(this.level, index);
        }
    }

    @Override
    public void onChunkLoaded(FullChunk chunk) {
    }

    @Override
    public void onChunkPopulated(FullChunk chunk) {
    }

    @Override
    public void onChunkUnloaded(FullChunk chunk) {
    }

    @Override
    public void onBlockChanged(Vector3 block) {
    }

    @Override
    public int getLoaderId() {
        return this.loaderId;
    }

    @Override
    public boolean isLoaderActive() {
        return this.connected;
    }

    @Deprecated
    public static BatchPacket getChunkCacheFromData(int protocol, int chunkX, int chunkZ, int subChunkCount, byte[] payload) {
        log.warn("Player#getChunkCacheFromData(protocol, chunkX, chunkZ, subChunkCount, payload) is deprecated");
        return getChunkCacheFromData(protocol, chunkX, chunkZ, subChunkCount, payload, 0);
    }

    @Deprecated
    public static BatchPacket getChunkCacheFromData(int protocol, int chunkX, int chunkZ, int subChunkCount, byte[] payload, int dimension) {
        return getChunkCacheFromData(GameVersion.byProtocol(protocol, false), chunkX, chunkZ, subChunkCount, payload, dimension);
    }

    private static final int MAX_CACHED_CHUNK_PACKET_BYTES = 1024 * 1024;
    private static final ThreadLocal<LevelChunkPacket> CHUNK_CACHE_PACKET = new ThreadLocal<>();

    /**
     * Get chunk cache from data
     *
     * @param gameVersion      protocol version
     * @param chunkX        chunk x
     * @param chunkZ        chunk z
     * @param subChunkCount sub chunk count
     * @param payload       data
     * @return BatchPacket
     */
    public static BatchPacket getChunkCacheFromData(GameVersion gameVersion, int chunkX, int chunkZ, int subChunkCount, byte[] payload, int dimension) {
        int protocol = gameVersion.getProtocol();

        LevelChunkPacket pk = CHUNK_CACHE_PACKET.get();
        if (pk != null) {
            CHUNK_CACHE_PACKET.set(null);
        } else {
            pk = new LevelChunkPacket();
        }
        BinaryStream batched = ThreadCache.acquireBinaryStream();
        try {
            pk.chunkX = chunkX;
            pk.chunkZ = chunkZ;
            pk.dimension = dimension;
            pk.subChunkCount = subChunkCount;
            pk.cacheEnabled = false;
            pk.requestSubChunks = false;
            pk.subChunkLimit = 0;
            pk.blobIds = null;
            pk.data = payload;
            pk.clientBiomeUpdate = false;
            pk.protocol = protocol;
            pk.gameVersion = gameVersion;
            pk.isEncoded = false;
            pk.tryEncode();

            byte[] pkBuf = pk.getBufferUnsafe();
            int pkLen = pk.getCount();
            batched.reset();
            batched.reserve(5 + pkLen);
            batched.putUnsignedVarInt(pkLen);
            batched.put(pkBuf, 0, pkLen);

            BatchPacket compress = new BatchPacket();
            if (Server.getInstance().useSnappy && protocol >= ProtocolInfo.v1_19_30_23) {
                compress.payload = SnappyCompression.compress(batched.getBuffer());
            } else if (protocol >= ProtocolInfo.v1_16_0) {
                compress.payload = Zlib.deflateRaw(batched, Server.getInstance().networkCompressionLevel);
            } else {
                compress.payload = Zlib.deflatePre16Packet(batched.getBuffer(), Server.getInstance().networkCompressionLevel);
            }
            return compress;
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            ThreadCache.releaseBinaryStream(batched);
            byte[] pkRaw = pk.getBufferUnsafe();
            pk.data = null;
            pk.blobIds = null;
            pk.reset();
            if (pkRaw != null && pkRaw.length <= MAX_CACHED_CHUNK_PACKET_BYTES && CHUNK_CACHE_PACKET.get() == null) {
                CHUNK_CACHE_PACKET.set(pk);
            }
        }
    }

    /**
     * Check whether food is enabled or not
     *
     * @return food enabled
     */
    public boolean isFoodEnabled() {
        return !(this.isCreative() || this.isSpectator()) && this.foodEnabled;
    }

    /**
     * Enable or disable food
     *
     * @param foodEnabled food enabled
     */
    public void setFoodEnabled(boolean foodEnabled) {
        this.foodEnabled = foodEnabled;
    }

    /**
     * Get player's food data
     *
     * @return food data
     */
    public PlayerFood getFoodData() {
        return this.foodData;
    }

    /**
     * Send dimension change
     *
     * @param dimension dimension id
     */
    public void setDimension(int dimension) {
        this.chunkTransfer = this.dimensionTransfers == null ? null : this.dimensionTransfers.remove(dimension);
        this.dimensionChangeInProgress = true;

        ChangeDimensionPacket changeDimensionPacket = new ChangeDimensionPacket();
        changeDimensionPacket.dimension = dimension;
        changeDimensionPacket.x = (float) this.x;
        changeDimensionPacket.y = (float) this.y;
        changeDimensionPacket.z = (float) this.z;
        changeDimensionPacket.respawn = !this.isAlive();
        this.dimensionLoadingScreenId = this.spawned && PlayerChunkTransfer.needsNetEaseViewSync(this.gameVersion)
                ? (int) this.chunkDeliveryEpoch : null;
        if (this.dimensionLoadingScreenId != null) {
            this.dimensionLoadingStartTick = this.server.getTick();
            this.getOrCreateChunkTransfer().beginDimensionView();
        }
        changeDimensionPacket.loadingScreenId = this.dimensionLoadingScreenId;
        this.dataPacket(changeDimensionPacket);

        if (this.protocol >= ProtocolInfo.v1_8_0) {
            NetworkChunkPublisherUpdatePacket pk0 = new NetworkChunkPublisherUpdatePacket();
            pk0.position = this.asBlockVector3();
            pk0.radius = this.chunkPublisherRadius();
            this.sendChunkViewPacket(pk0);
        }

        if (this.protocol >= ProtocolInfo.v1_19_50_20) {
            this.dimensionFix560 = true;
        }
    }

    @Override
    public boolean setPosition(Vector3 pos) {
        if (pos instanceof Position target && target.level != null && target.level != this.level) {
            return this.transferTo(target.level, () -> super.setPosition(pos));
        }
        return super.setPosition(pos);
    }

    @Override
    protected void preSwitchLevel() {
        this.resetTransientItemUse();
        this.unloadChunks(true);
    }

    @Override
    protected void afterSwitchLevel() {
        // Send spawn to update compass position
        SetSpawnPositionPacket spawnPosition = new SetSpawnPositionPacket();
        spawnPosition.spawnType = SetSpawnPositionPacket.TYPE_WORLD_SPAWN;
        Position spawn = level.getSpawnLocation();
        spawnPosition.x = spawn.getFloorX();
        spawnPosition.y = spawn.getFloorY();
        spawnPosition.z = spawn.getFloorZ();
        spawnPosition.dimension = level.getDimension();
        this.dataPacket(spawnPosition);

        // Update time and weather
        level.sendTime(this);
        level.sendWeather(this);

        // Update game rules
        GameRulesChangedPacket packet = new GameRulesChangedPacket();
        packet.gameRulesMap = level.getGameRules().getGameRules();
        this.dataPacket(packet);

        // Reset sleeping timer
        this.timeSinceRest = 0;
    }

    /**
     * Enable or disable movement check
     *
     * @param checkMovement movement check enabled
     */
    public void setCheckMovement(boolean checkMovement) {
        this.checkMovement = checkMovement;
    }

    /**
     * @return player movement checks enabled
     */
    public boolean isCheckingMovement() {
        return this.checkMovement;
    }

    /**
     * Set locale
     *
     * @param locale locale
     */
    public synchronized void setLocale(Locale locale) {
        this.locale.set(locale);
    }

    /**
     * Get locale
     *
     * @return locale
     */
    public synchronized Locale getLocale() {
        return this.locale.get();
    }

    @Override
    public void setSprinting(boolean value) {
        this.setSprinting(value, true);
    }

    /**
     * Update movement speed to start/stop sprinting
     * @param value sprinting
     * @param send send updated speed to client
     */
    public void setSprinting(boolean value, boolean send) {
        if (isSprinting() != value) {
            super.setSprinting(value);
            // Metadata publication may synchronously change sprinting again.
            if (isSprinting() != value) return;
            if (value) {
                this.addMovementSpeedModifier(EntityMovementSpeedModifier.of(EntityMovementSpeedModifier.SPRINTING, 1.3f, EntityMovementSpeedModifier.Operation.MULTIPLY, send));
            } else {
                this.removeMovementSpeedModifier(EntityMovementSpeedModifier.SPRINTING);
            }
        }
    }

    @Override
    protected boolean canShortSneak() {
        return this.protocol >= ProtocolInfo.v1_20_10_21;
    }

    @Override
    public void setSneaking(boolean value) {
        if (isSneaking() != value) {
            super.setSneaking(value);
            if (value) {
                this.addMovementSpeedModifier(EntityMovementSpeedModifier.of(EntityMovementSpeedModifier.SNEAKING, 0.3f, EntityMovementSpeedModifier.Operation.MULTIPLY, false));
            } else {
                this.removeMovementSpeedModifier(EntityMovementSpeedModifier.SNEAKING);
            }
        }
    }

    @Override
    public void setCrawling(boolean value) {
        if (isCrawling() != value) {
            super.setCrawling(value);
            if (value) {
                this.addMovementSpeedModifier(EntityMovementSpeedModifier.of(EntityMovementSpeedModifier.CRAWLING, 0.3f, EntityMovementSpeedModifier.Operation.MULTIPLY, false));
            } else {
                this.removeMovementSpeedModifier(EntityMovementSpeedModifier.CRAWLING);
            }
        }
    }

    /**
     * Transfer player to other server
     *
     * @param address target server address
     */
    public void transfer(InetSocketAddress address) {
        transfer(address.getAddress().getHostAddress(), address.getPort());
    }

    /**
     * Transfer player to other server
     *
     * @param hostName target server address
     * @param port     target server port
     */
    public void transfer(String hostName, int port) {
        if (!this.connected || this.closed) {
            return;
        }
        TransferPacket pk = new TransferPacket();
        pk.address = hostName;
        pk.port = port;
        pk.reloadWorld = false;
        this.dataPacket(pk);
    }

    /**
     * Get player's LoginChainData
     *
     * @return login chain data
     */
    public LoginChainData getLoginChainData() {
        return this.loginChainData;
    }

    /**
     * Check if this player is connecting through ViaProxy (Java Edition client)
     *
     * @return true if the player is a Java Edition client
     */
    public boolean isJavaClient() {
        return this.loginChainData != null
                && this.loginChainData.getViaProxyAuthToken() != null
                && !this.loginChainData.getViaProxyAuthToken().isEmpty();
    }

    /**
     * Try to pick up an entity
     *
     * @param entity target
     * @param near   near
     * @return success
     */
    public boolean pickupEntity(Entity entity, boolean near) {
        if (!this.spawned || !this.isAlive() || !this.isOnline() || this.isSpectator() || entity.isClosed()) {
            return false;
        }

        if (near) {
            if (entity instanceof EntityArrow entityArrow && entityArrow.hadCollision) {
                Item item;
                if (entityArrow.namedTag != null && entityArrow.namedTag.containsCompound("item")) {
                    CompoundTag tag = entityArrow.namedTag.getCompound("item");
                    item = Item.get(tag.getInt("id"), tag.getInt("Damage"), tag.getInt("Count"));
                    if (tag.containsCompound("tag")) {
                        item.setCompoundTag(tag.getCompound("tag"));
                    }
                } else {
                    item = new ItemArrow();
                }
                int pickupMode = entityArrow.getPickupMode();
                boolean returnAmmo = !this.isCreative() && pickupMode != EntityArrow.PICKUP_NO_ITEM;
                if (returnAmmo && !this.inventory.canAddItem(item)) {
                    return false;
                }

                InventoryPickupArrowEvent ev = new InventoryPickupArrowEvent(this.inventory, entityArrow);

                if (pickupMode == EntityArrow.PICKUP_NONE || (pickupMode == EntityArrow.PICKUP_CREATIVE && !this.isCreative())) {
                    ev.setCancelled();
                }

                this.server.getPluginManager().callEvent(ev);
                if (ev.isCancelled()) {
                    return false;
                }

                TakeItemEntityPacket pk = new TakeItemEntityPacket();
                pk.entityId = this.getId();
                pk.target = entity.getId();
                Server.broadcastPacket(entity.getViewers().values(), pk);
                this.dataPacket(pk);

                if (returnAmmo) {
                    this.inventory.addItem(item.clone());
                }
                entity.close();
                return true;
            }
            if (entity instanceof EntityThrownTrident) {
                // Check Trident is returning to shooter
                EntityThrownTrident thrownTrident = (EntityThrownTrident) entity;
                if (thrownTrident.isNoClip()) {
                    if (thrownTrident.shootingEntity == null || !thrownTrident.shootingEntity.equals(this)) {
                        return false;
                    }
                } else if (!thrownTrident.hadCollision) {
                    return false;
                }

                if (!thrownTrident.isPlayer()) {
                    return false;
                }

                Item item = thrownTrident.getItem();
                if (!this.isCreative() && !this.inventory.canAddItem(item)) {
                    return false;
                }

                InventoryPickupTridentEvent ev = new InventoryPickupTridentEvent(this.inventory, thrownTrident);

                int pickupMode = thrownTrident.getPickupMode();
                if (pickupMode == EntityThrownTrident.PICKUP_NONE || (pickupMode == EntityThrownTrident.PICKUP_CREATIVE && !this.isCreative())) {
                    ev.setCancelled();
                }

                this.server.getPluginManager().callEvent(ev);
                if (ev.isCancelled()) {
                    return false;
                }

                TakeItemEntityPacket pk = new TakeItemEntityPacket();
                pk.entityId = this.getId();
                pk.target = entity.getId();
                Server.broadcastPacket(entity.getViewers().values(), pk);
                this.dataPacket(pk);

                if (!thrownTrident.isCreative()) {
                    if (inventory.getItem(thrownTrident.getFavoredSlot()).getId() == Item.AIR) {
                        inventory.setItem(thrownTrident.getFavoredSlot(), item.clone());
                    } else {
                        inventory.addItem(item.clone());
                    }
                }
                entity.close();
                return true;
            }
            if (entity instanceof EntityItem) {
                if (((EntityItem) entity).getPickupDelay() <= 0) {
                    Item item = ((EntityItem) entity).getItem();

                    if (item != null) {
                        if (!this.isCreative() && !this.inventory.canAddItem(item)) {
                            return false;
                        }

                        InventoryPickupItemEvent ev;
                        this.server.getPluginManager().callEvent(ev = new InventoryPickupItemEvent(this.inventory, (EntityItem) entity));
                        if (ev.isCancelled()) {
                            return false;
                        }

                        switch (item.getId()) {
                            case Item.WOOD, Item.WOOD2 -> this.awardAchievement("mineWood");
                            case Item.DIAMOND -> this.awardAchievement("diamond");
                        }

                        TakeItemEntityPacket pk = new TakeItemEntityPacket();
                        pk.entityId = this.getId();
                        pk.target = entity.getId();
                        Server.broadcastPacket(entity.getViewers().values(), pk);
                        this.dataPacket(pk);

                        this.inventory.addItem(item.clone());
                        entity.close();
                        return true;
                    }
                }
            }
        }

        if (pickedXPOrb < server.getTick() && entity instanceof EntityXPOrb xpOrb && this.boundingBox.isVectorInside(entity)) {
            if (xpOrb.getPickupDelay() <= 0) {
                int exp = xpOrb.getExp();
                entity.close();
                this.getLevel().addSound(new ExperienceOrbSound(this));
                pickedXPOrb = server.getTick();

                // Four armor slots, main hand and offhand; only damaged repairable items are candidates.
                int[] itemsWithMending = null;
                int mendingCount = 0;
                for (int i = 0; i < 4; i++) {
                    Item item = inventory.getArmorItem(i);
                    if (isMendingCandidate(item)) {
                        if (itemsWithMending == null) itemsWithMending = new int[6];
                        itemsWithMending[mendingCount++] = inventory.getSize() + i;
                    }
                }

                Item hand = inventory.getItemInHandFast();
                if (isMendingCandidate(hand)) {
                    if (itemsWithMending == null) itemsWithMending = new int[6];
                    itemsWithMending[mendingCount++] = inventory.getHeldItemIndex();
                }

                Item offhand = this.getOffhandInventory().getItem(0);
                if (isMendingCandidate(offhand)) {
                    if (itemsWithMending == null) itemsWithMending = new int[6];
                    itemsWithMending[mendingCount++] = -1;
                }

                if (mendingCount != 0) {
                    int itemToRepair = itemsWithMending[ThreadLocalRandom.current().nextInt(mendingCount)];
                    boolean isOffhand = itemToRepair == -1;

                    Item toRepair = isOffhand ? offhand : this.inventory.getItem(itemToRepair);
                    if (isMendingCandidate(toRepair)) {
                        int damage = toRepair.getDamage();
                        // Vanilla: 1 XP repairs 2 durability; XP left after the repair goes to the player
                        int repaired = (int) Math.min(damage, (long) exp << 1);
                        toRepair.setDamage(damage - repaired);
                        boolean applied = isOffhand
                                ? this.getOffhandInventory().setItem(0, toRepair)
                                : this.inventory.setItem(itemToRepair, toRepair);
                        if (applied) {
                            exp -= repaired >> 1;
                        }
                    }
                }

                if (exp > 0) {
                    this.addExperience(exp);
                }
                return true;
            }
        }

        return false;
    }

    private static boolean isMendingCandidate(Item item) {
        return item instanceof ItemDurable
                && item.getDamage() > 0
                && !item.isUnbreakable()
                && item.hasEnchantment(Enchantment.ID_MENDING);
    }

    @Override
    public int hashCode() {
        if ((this.hash == 0) || (this.hash == 485)) {
            this.hash = (485 + (getUniqueId() != null ? getUniqueId().hashCode() : 0));
        }

        return this.hash;
    }

    @Override
    public boolean equals(Object obj) {
        if (!(obj instanceof Player)) {
            return false;
        }
        Player other = (Player) obj;
        return this.getId() == other.getId() && Objects.equals(this.getUniqueId(), other.getUniqueId());
    }

    public boolean isBreakingBlock() {
        return this.breakingBlock != null;
    }

    /**
     * Show a window of a XBOX account's profile
     *
     * @param xuid XUID
     */
    public void showXboxProfile(String xuid) {
        ShowProfilePacket pk = new ShowProfilePacket();
        pk.xuid = xuid;
        this.dataPacket(pk);
    }

    /**
     * Start fishing
     *
     * @param fishingRod fishing rod item
     */
    public void startFishing(Item fishingRod) {
        CompoundTag nbt = new CompoundTag()
                .putList(new ListTag<DoubleTag>("Pos")
                        .add(new DoubleTag("", x))
                        .add(new DoubleTag("", y + this.getEyeHeight()))
                        .add(new DoubleTag("", z)))
                .putList(new ListTag<DoubleTag>("Motion")
                        .add(new DoubleTag("", -Math.sin(yaw / 180 + Math.PI) * Math.cos(pitch / 180 * Math.PI)))
                        .add(new DoubleTag("", -Math.sin(pitch / 180 * Math.PI)))
                        .add(new DoubleTag("", Math.cos(yaw / 180 * Math.PI) * Math.cos(pitch / 180 * Math.PI))))
                .putList(new ListTag<FloatTag>("Rotation")
                        .add(new FloatTag("", (float) yaw))
                        .add(new FloatTag("", (float) pitch)));
        double f = 1.1;
        EntityFishingHook fishingHook = (EntityFishingHook) Entity.createEntity("FishingHook", chunk, nbt, this);
        fishingHook.setMotion(new Vector3(-Math.sin(FastMath.toRadians(yaw)) * Math.cos(FastMath.toRadians(pitch)) * f * f, -Math.sin(FastMath.toRadians(pitch)) * f * f,
                Math.cos(FastMath.toRadians(yaw)) * Math.cos(FastMath.toRadians(pitch)) * f * f));
        ProjectileLaunchEvent ev = new ProjectileLaunchEvent(fishingHook);
        this.getServer().getPluginManager().callEvent(ev);
        if (ev.isCancelled()) {
            fishingHook.close();
        } else {
            this.fishing = fishingHook;
            fishingHook.rod = fishingRod;
            fishingHook.checkLure();
            fishingHook.spawnToAll();
            if (protocol >= ProtocolInfo.v1_20_0_23) {
                this.level.addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_THROW, -1, "minecraft:player", false, false);
            }
        }
    }

    /**
     * Stop fishing
     *
     * @param click clicked or forced
     */
    public void stopFishing(boolean click) {
        if (this.fishing != null && click) {
            fishing.reelLine();
        } else if (this.fishing != null) {
            this.fishing.close();
        }

        this.fishing = null;
    }

    @Override
    public boolean doesTriggerPressurePlate() {
        return this.gamemode != SPECTATOR;
    }

    public int getNoShieldTicks() {
        return this.noShieldTicks;
    }

    public void setNoShieldTicks(int noShieldTicks) {
        this.noShieldTicks = noShieldTicks;
    }

    @Override
    protected void onBlock(Entity entity, EntityDamageEvent event, boolean animate) {
        super.onBlock(entity, event, animate);
        if (event.isBreakShield()) {
            this.setNoShieldTicks(event.getShieldBreakCoolDown());
            this.setItemCoolDown(event.getShieldBreakCoolDown(), "shield");
        }
        if (animate) {
            this.setDataFlag(DATA_FLAGS_EXTENDED, DATA_FLAG_BLOCKED_USING_DAMAGED_SHIELD, true);
            this.getServer().getScheduler().scheduleTask(InternalPlugin.INSTANCE, () -> {
                if (this.isOnline()) {
                    this.setDataFlag(DATA_FLAGS_EXTENDED, DATA_FLAG_BLOCKED_USING_DAMAGED_SHIELD, false);
                }
            });
        }
    }

    /**
     * Get ticks since sleeping in the current world last time
     *
     * @return ticks since sleeping
     */
    public int getTimeSinceRest() {
        return timeSinceRest;
    }

    /**
     * Set ticks since sleeping in the current world last time
     *
     * @param ticks ticks since sleeping
     */
    public void setTimeSinceRest(int ticks) {
        this.timeSinceRest = ticks;
    }

    public NetworkPlayerSession getNetworkSession() {
        return this.networkSession;
    }

    private String getTransportName() {
        return this.interfaz instanceof NetherNetInterface ? "NetherNet" : "RakNet";
    }

    void queueResourcePackChunk(ResourcePack resourcePack, int chunkIndex) {
        PendingResourcePack pending = this.pendingResourcePacks.computeIfAbsent(resourcePack.getPackId(),
                ignored -> new PendingResourcePack(resourcePack));
        pending.request(chunkIndex);
        this.scheduleNextResourcePackChunk();
    }

    private void scheduleNextResourcePackChunk() {
        if (this.resourcePackChunkSendScheduled || this.pendingResourcePacks.isEmpty()) {
            return;
        }
        this.resourcePackChunkSendScheduled = true;
        this.server.getScheduler().scheduleTask(InternalPlugin.INSTANCE, this::sendNextResourcePackChunk);
    }

    private void sendNextResourcePackChunk() {
        this.resourcePackChunkSendScheduled = false;
        if (!this.connected) {
            this.pendingResourcePacks.clear();
            return;
        }

        Iterator<PendingResourcePack> iterator = this.pendingResourcePacks.values().iterator();
        PendingResourcePack pending = null;
        int chunkIndex = -1;
        while (iterator.hasNext()) {
            PendingResourcePack candidate = iterator.next();
            chunkIndex = candidate.pollChunkIndex();
            if (candidate.isEmpty()) {
                iterator.remove();
            }
            if (chunkIndex >= 0) {
                pending = candidate;
                break;
            }
        }
        if (pending == null) {
            return;
        }

        ResourcePackChunkDataPacket dataPacket = new ResourcePackChunkDataPacket();
        dataPacket.packId = pending.resourcePack.getPackId();
        dataPacket.packVersion = pending.resourcePack.getPackVersion();
        dataPacket.chunkIndex = chunkIndex;
        dataPacket.progress = (long) RESOURCE_PACK_CHUNK_SIZE * chunkIndex;
        dataPacket.data = pending.resourcePack.getPackChunk(RESOURCE_PACK_CHUNK_SIZE * chunkIndex, RESOURCE_PACK_CHUNK_SIZE);
        this.dataPacket(dataPacket);
        if (this.networkSession != null && this.networkSession.getState() != null) {
            this.networkSession.getState().getLogin().touchActivity();
        }

        if (!this.pendingResourcePacks.isEmpty()) {
            this.resourcePackChunkSendScheduled = true;
            this.server.getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE, this::sendNextResourcePackChunk, 1);
        }
    }

    /**
     * Tracks pending chunks per pack to avoid overwhelming clients with burst delivery.
     * <p>
     * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>)
     */
    static final class PendingResourcePack {
        private final ResourcePack resourcePack;
        private final BitSet requestedChunks = new BitSet();

        PendingResourcePack(ResourcePack resourcePack) {
            this.resourcePack = resourcePack;
        }

        void request(int chunkIndex) {
            this.requestedChunks.set(chunkIndex);
        }

        int pollChunkIndex() {
            int chunkIndex = this.requestedChunks.nextSetBit(0);
            if (chunkIndex >= 0) {
                this.requestedChunks.clear(chunkIndex);
            }
            return chunkIndex;
        }

        boolean isEmpty() {
            return this.requestedChunks.isEmpty();
        }
    }

    void beginLoginVerification(LoginPacket packet, LoginChainVerifier verifier) {
        if (pendingLoginVerification != null) {
            return;
        }
        Skin loginSkin = packet.skin;
        pendingLoginVerification = verifier.submit(packet.getBuffer(), (validated, failure) -> {
            if (pendingLoginVerification == null) {
                return;
            }
            pendingLoginVerification = null;
            if (this.closed || !this.isConnected() || this.getCurrentLoginPhase() != SessionLoginPhase.LOGIN_RECEIVED) {
                return;
            }
            if (failure instanceof ClientChainData.TooBigSkinException) {
                this.close("", "disconnectionScreen.invalidSkin");
                return;
            }
            if (failure != null || validated == null || !validated.isAuthenticationCurrent()) {
                this.server.getLogger().debug("Rejected login verification from " + this.getAddress()
                        + " (" + (failure == null ? "expired or missing result" : failure.getClass().getSimpleName()) + ")");
                this.close("", "disconnectionScreen.invalidName");
                return;
            }
            continueVerifiedLogin(loginSkin, validated);
        });
        if (pendingLoginVerification == null) {
            this.sendPlayStatus(PlayStatusPacket.LOGIN_FAILED_SERVER_FULL, true);
            this.close("", "disconnectionScreen.serverFull");
        }
    }

    /**
     * The name a verified login is known by: format codes removed and whitespace at either end
     * trimmed.
     * <p>
     * Clients can report {@code "Name "} or {@code " Name"} for the account that otherwise logs
     * in as {@code "Name"}. Left untrimmed, the padded form derived its own offline identity and
     * its own player data file, so one account owned two inventories and a relog between the two
     * spellings loaded whatever the other file still held. Trimming also stops the padded form
     * from slipping past a name ban, the whitelist and the duplicate login check. Spaces inside
     * the name are part of it and stay.
     *
     * @param chainUsername name from the verified login chain
     * @return the trimmed name, or {@code null} when the chain carries none
     */
    static String verifiedLoginName(String chainUsername) {
        String cleaned = TextFormat.clean(chainUsername);
        return cleaned == null ? null : cleaned.strip();
    }

    // Called only by the main-thread AsyncTask completion after successful verification.
    void continueVerifiedLogin(Skin loginSkin, ClientChainData validated) {
        this.loginChainData = validated;
        if (!loginChainData.isXboxAuthed() && server.xboxAuth) {
            this.close("", "disconnectionScreen.notAuthenticated");
            if (server.banXBAuthFailed) {
                this.server.getNetwork().blockAddress(this.socketAddress.getAddress(), 5);
                this.server.getLogger().notice("Blocked " + getAddress() + " for 5 seconds due to failed Xbox auth");
            }
            return;
        }

        if (this.server.isWaterdogCapable() && loginChainData.getWaterdogIP() != null) {
            this.socketAddress = new InetSocketAddress(this.loginChainData.getWaterdogIP(), this.getRawPort());
        }

        this.version = loginChainData.getGameVersion();

        // Use verified identity data from ClientChainData (signature-validated) as the source of truth
        // The name is trimmed before anything keys on it: whitelist, bans, the duplicate login
        // check, the name lookup table and the offline identity all see the same string.
        // Replace mode keeps its historical form ("Name " -> "Name_") and is not trimmed.
        String verifiedName = this.server.spaceMode == 2
                ? TextFormat.clean(loginChainData.getUsername())
                : verifiedLoginName(loginChainData.getUsername());
        if (this.server.spaceMode == 2 && protocol >= ProtocolInfo.v1_16_0) {
            verifiedName = verifiedName != null ? verifiedName.replace(" ", "_") : null;
        }
        if (this.isJavaClient() && !server.viaProxyUsernamePrefix.isBlank()) {
            verifiedName = server.viaProxyUsernamePrefix + verifiedName;
        }

        this.username = verifiedName;
        this.unverifiedUsername = null;
        this.displayName = this.username;
        this.iusername = Optional.ofNullable(this.username).map(s -> s.toLowerCase(Locale.ROOT)).orElse(null);
        this.setDataProperty(new StringEntityData(DATA_NAMETAG, this.username), false);

        this.server.getLogger().debug("Name: " + this.username + " Protocol: " + this.protocol + " Version: " + this.version);

        this.randomClientId = loginChainData.getClientId();
        this.minecraftId = loginChainData.getMinecraftId();

        boolean valid = true;
        // Length and characters are still checked on the raw name, exactly as before trimming
        // existed: a short name padded with a space ("gg ") keeps logging in.
        String rawVerifiedName = loginChainData.getUsername();
        int len = rawVerifiedName == null ? 0 : rawVerifiedName.length();
        if (((len > 16 || len < 3) && !gameVersion.isNetEase())
                || rawVerifiedName == null || rawVerifiedName.trim().isEmpty()
                || verifiedName == null || verifiedName.isBlank()) {
            valid = false;
        }

        if (valid && !gameVersion.isNetEase()) {
            for (int i = 0; i < len; i++) {
                char c = rawVerifiedName.charAt(i);
                if ((c >= 'a' && c <= 'z') ||
                        (c >= 'A' && c <= 'Z') ||
                        (c >= '0' && c <= '9') ||
                        c == '_' || c == ' '
                ) {
                    continue;
                }

                valid = false;
                break;
            }
        }

        if (!valid || Objects.equals(this.iusername, "rcon") || Objects.equals(this.iusername, "console")) {
            this.close("", "disconnectionScreen.invalidName");
            return;
        }

        // An Xbox login has its own profile and is not affected by an unfolded offline name.
        String foldBlock = loginChainData.isXboxAuthed() ? null : this.server.profileFoldBlockReason(this.iusername);
        if (foldBlock != null) {
            this.server.getLogger().warning("Refused the offline login of " + this.username + ": the player data "
                    + "saved under a padded spelling of this name was not folded at startup (" + foldBlock + ")");
            this.close("", "Your player data is unavailable, please contact the server administrators");
            return;
        }

        // 身份派生须在校验之后：名字清理后为空的登录已在上面被拒绝，派生异常才不会逃逸
        // Identity derivation must follow validation: names that clean to empty were
        // rejected above, so the derivation cannot throw past this point
        this.uuid = loginChainData.getClientUUID(verifiedName);
        this.rawUUID = Binary.writeUUID(this.uuid);

        // 网易皮肤归属：登录链 uid 即皮肤拥有者，写入 Skin 供换肤与存档携带
        // NetEase skin ownership: the login-chain uid owns this skin; stored on Skin for later
        // skin changes and persistence
        if (this.gameVersion.isNetEase()) {
            Long netEaseUid = loginChainData.getNetEaseUID();
            if (netEaseUid != null && netEaseUid > 0) {
                loginSkin.setUdid(Long.toString(netEaseUid));
            }
        }

        if (!loginSkin.isValid()) {
            this.close("", "disconnectionScreen.invalidSkin");
            return;
        }
        Skin skin = loginSkin;
        this.setSkin(skin.isPersona() && !this.getServer().personaSkins ? skin.getDefaultSkin() : skin);

        // NetherNet 跳过加密握手，登录链改用信令身份断言绑定，防止捕获的链被重放
        // NetherNet skips the encryption handshake, so bind the login chain to the signaling identity instead
        if (this.interfaz instanceof NetherNetInterface netherNet) {
            String identityRefusal = netherNet.checkIdentityBinding(
                    this.networkSession, this.loginChainData.getIdentityPublicKey());
            if (identityRefusal != null) {
                log.warn("Refusing a NetherNet login from {}: {}", this.getSocketAddress(), identityRefusal);
                this.close("", "disconnectionScreen.notAuthenticated");
                return;
            }
        }

        PlayerPreLoginEvent playerPreLoginEvent;
        this.server.getPluginManager().callEvent(playerPreLoginEvent = new PlayerPreLoginEvent(this, "Plugin reason"));
        if (playerPreLoginEvent.isCancelled()) {
            this.close("", playerPreLoginEvent.getKickMessage());
            return;
        }

        if (this.isEnableNetworkEncryption()) {
            PrepareEncryptionTask task = new PrepareEncryptionTask(this) {
                @Override
                public void onCompletion(Server server) {
                    if (!Player.this.isConnected()) {
                        return;
                    }

                    if (this.getHandshakeJwt() == null || this.getEncryptionKey() == null || this.getEncryptionCipher() == null || this.getDecryptionCipher() == null) {
                        Player.this.close("", "Network Encryption error");
                        return;
                    }

                    ServerToClientHandshakePacket pk = new ServerToClientHandshakePacket();
                    pk.setJwt(this.getHandshakeJwt());
                    Player.this.syncLoginPhase(SessionLoginPhase.ENCRYPTION_REQUEST_SENT);
                    Player.this.forceDataPacket(pk, () -> {
                        Player.this.syncAwaitingEncryptionHandshake(true);
                        Player.this.syncLoginPhase(SessionLoginPhase.AWAITING_ENCRYPTION_RESPONSE);
                        Player.this.getNetworkSession().beginLegacyInboundEncryptionGraceWindow();
                        Player.this.getNetworkSession().setEncryption(this.getEncryptionKey(), this.getEncryptionCipher(), this.getDecryptionCipher());
                    }, ImmediatePacketMode.DIRECT_WRITE);
                }
            };
            // 校验回调晚于本 tick 的任务派发。直接入池，完成回调仍由主线程处理。
            // Verification completes after dispatch. Skip the next tick's queue, keeping completion on main.
            try {
                this.server.getScheduler().getAsyncPool().execute(task);
            } catch (RejectedExecutionException rejected) {
                log.debug("Encryption task rejected", rejected);
                this.close("", "Network Encryption error");
            }
        } else {
            this.processPreLogin();
        }
    }

    protected void processPreLogin() {
        this.syncLoginVerified(true);
        this.syncLoginPhase(SessionLoginPhase.PRE_LOGIN);
        final Player playerInstance = this;

        this.preLoginEventTask = new AsyncTask() {
            private PlayerAsyncPreLoginEvent event;

            @Override
            public void onRun() {
                this.event = new PlayerAsyncPreLoginEvent(username, uuid, loginChainData, playerInstance.getSkin(), playerInstance.getAddress(), playerInstance.getPort());
                server.getPluginManager().callEvent(this.event);
            }

            @Override
            public void onCompletion(Server server) {
                if (!playerInstance.connected) {
                    return;
                }

                if (this.event.getLoginResult() == PlayerAsyncPreLoginEvent.LoginResult.KICK) {
                    // 拒绝发生在数据迁移与查找表变更之前
                    playerInstance.close(this.event.getKickMessage(), this.event.getKickMessage());
                    return;
                }

                // processLogin 须先于 shouldLogin 判断执行：资源包信息由它发出，客户端完成后才置
                // shouldLogin；守卫防止两条触发路径重复执行
                // processLogin must run ahead of the shouldLogin check (it sends the pack info
                // the client needs to finish); the guard keeps the two trigger paths single-shot
                if (!playerInstance.loginDataProcessed) {
                    playerInstance.loginDataProcessed = true;
                    playerInstance.processLogin();
                    if (!playerInstance.connected) {
                        return;
                    }
                }

                if (playerInstance.shouldLogin) {
                    playerInstance.setSkin(this.event.getSkin());
                    playerInstance.completeLoginSequence();
                    for (Consumer<Server> action : this.event.getScheduledActions()) {
                        action.accept(server);
                    }
                }
            }
        };

        this.server.getScheduler().scheduleAsyncTask(InternalPlugin.INSTANCE, this.preLoginEventTask);
    }

    static boolean isPreLoginVerifiedPacketAllowed(SessionLoginPhase phase, int packetId) {
        return switch (phase) {
            case CONNECTED, NETWORK_SETTINGS_NEGOTIATED -> packetId == ProtocolInfo.toNewProtocolID(ProtocolInfo.REQUEST_NETWORK_SETTINGS_PACKET)
                    || packetId == ProtocolInfo.toNewProtocolID(ProtocolInfo.LOGIN_PACKET)
                    || packetId == ProtocolInfo.toNewProtocolID(ProtocolInfo.BATCH_PACKET);
            case LOGIN_RECEIVED, ENCRYPTION_REQUEST_SENT, AWAITING_ENCRYPTION_RESPONSE -> packetId == ProtocolInfo.toNewProtocolID(ProtocolInfo.CLIENT_TO_SERVER_HANDSHAKE_PACKET)
                    || packetId == ProtocolInfo.toNewProtocolID(ProtocolInfo.BATCH_PACKET);
            case ENCRYPTION_RESPONSE_RECEIVED, PRE_LOGIN, RESOURCE_PACK, READY_TO_LOGIN -> packetId == ProtocolInfo.toNewProtocolID(ProtocolInfo.RESOURCE_PACK_CLIENT_RESPONSE_PACKET)
                    || packetId == ProtocolInfo.toNewProtocolID(ProtocolInfo.RESOURCE_PACK_CHUNK_REQUEST_PACKET)
                    || packetId == ProtocolInfo.RESOURCE_PACKS_READY_FOR_VALIDATION_PACKET
                    || packetId == ProtocolInfo.toNewProtocolID(ProtocolInfo.BATCH_PACKET);
            case LOGGED_IN, DISCONNECTED -> false;
        };
    }

    static boolean isPreLoginPacketAllowed(SessionLoginPhase phase, int packetId) {
        if (isPreLoginVerifiedPacketAllowed(phase, packetId)) {
            return true;
        }

        // PacketViolationWarningPacket can arrive at any pre-login phase
        if (packetId == ProtocolInfo.toNewProtocolID(ProtocolInfo.PACKET_VIOLATION_WARNING_PACKET)) {
            return phase != SessionLoginPhase.LOGGED_IN && phase != SessionLoginPhase.DISCONNECTED;
        }

        return switch (phase) {
            case PRE_LOGIN, RESOURCE_PACK, READY_TO_LOGIN -> packetId == ProtocolInfo.toNewProtocolID(ProtocolInfo.CLIENT_CACHE_STATUS_PACKET)
                    || packetId == ProtocolInfo.toNewProtocolID(ProtocolInfo.RESOURCE_PACK_CLIENT_RESPONSE_PACKET)
                    || packetId == ProtocolInfo.toNewProtocolID(ProtocolInfo.RESOURCE_PACK_CHUNK_REQUEST_PACKET)
                    || packetId == ProtocolInfo.toNewProtocolID(ProtocolInfo.BATCH_PACKET);
            case CONNECTED, NETWORK_SETTINGS_NEGOTIATED, LOGIN_RECEIVED, ENCRYPTION_REQUEST_SENT,
                    AWAITING_ENCRYPTION_RESPONSE, ENCRYPTION_RESPONSE_RECEIVED,
                    LOGGED_IN, DISCONNECTED -> false;
        };
    }

    private SessionLoginPhase getCurrentLoginPhase() {
        if (this.networkSession == null || this.networkSession.getState() == null) {
            return SessionLoginPhase.CONNECTED;
        }
        return this.networkSession.getState().getLogin().getPhase();
    }

    private void syncLoginVerified(boolean value) {
        this.loginVerified = value;
        if (this.networkSession != null && this.networkSession.getState() != null) {
            this.networkSession.getState().getLogin().setLoginVerified(value);
        }
    }

    private void syncLoginPacketReceived(boolean value) {
        this.loginPacketReceived = value;
        if (this.networkSession != null && this.networkSession.getState() != null) {
            this.networkSession.getState().getLogin().setLoginPacketReceived(value);
        }
    }

    private void syncAwaitingEncryptionHandshake(boolean value) {
        this.awaitingEncryptionHandshake = value;
        if (this.networkSession != null && this.networkSession.getState() != null) {
            this.networkSession.getState().getLogin().setAwaitingEncryptionHandshake(value);
        }
    }

    private void syncShouldLogin(boolean value) {
        this.shouldLogin = value;
        if (this.networkSession != null && this.networkSession.getState() != null) {
            this.networkSession.getState().getLogin().setShouldLogin(value);
        }
    }

    private void syncLoginPhase(SessionLoginPhase phase) {
        if (this.networkSession != null && this.networkSession.getState() != null) {
            this.networkSession.getState().getLogin().setPhase(phase);
        }
    }

    private void syncGameVersion(GameVersion gameVersion) {
        if (this.networkSession != null && this.networkSession.getState() != null) {
            this.networkSession.getState().getProtocol().setGameVersion(gameVersion);
        }
    }

    public boolean shouldLogin() {
        return this.shouldLogin;
    }

    @Override
    public String toString() {
        return "Player(name='" + getName() + "', location=" + super.toString() + ')';
    }

    @Override
    public void setAirTicks(int ticks) {
        if (this.airTicks != ticks) {
            if (this.spawned || ticks > this.airTicks) { // Don't consume air before spawned
                this.airTicks = ticks;
                this.setDataPropertyAndSendOnlyToSelf(new ShortEntityData(DATA_AIR, ticks));
            }
        }
    }

    private static boolean canGoThrough(Block block) {
        switch (block.getId()) {
            case BlockID.GLASS:
            case BlockID.ICE:
            case BlockID.GLOWSTONE:
            case BlockID.BEACON:
            case BlockID.SEA_LANTERN:
            case BlockID.STAINED_GLASS:
            case BlockID.HARD_GLASS:
            case BlockID.HARD_STAINED_GLASS:
            case BlockID.BARRIER: {
                return true;
            }
        }
        return false;
    }

    /**
     * 将物品添加到玩家的主要库存中，并将任何多余的物品丢在地上。
     * <p>
     * Add items to the player's main inventory and drop any excess items on the ground.
     *
     * @param items The items to give to the player.
     */
    public void giveItem(Item... items) {
        for (Item failed : getInventory().addItem(items)) {
            getLevel().dropItem(this, failed);
        }
    }

    /**
     * 回收界面（工作站/交易）输入物品：有限模式收回背包、溢出掉落在玩家处；
     * 创造模式物品是免费内容，直接丢弃，绝不让其进入有限世界。
     * Resolve transient UI input items under the current mode: finite modes recover
     * them into the backpack and drop the overflow at the player, creative discards
     * these free items so they never reach finite modes.
     *
     * @param items input items held by a transient UI (workstation or trade slots)
     */
    public void returnUiItems(Item... items) {
        // Creative UI contents are free items: never return or drop them on close.
        if (this.isCreative()) {
            return;
        }
        for (Item item : items) {
            if (item.isNull()) {
                continue;
            }
            Item[] drops = this.inventory.addItem(item);
            for (Item drop : drops) {
                if (!this.dropItem(drop)) {
                    this.level.dropItem(this, drop);
                }
            }
        }
    }

    public boolean isMovementServerAuthoritative() {
        return this.getAuthoritativeMovementMode() != AuthoritativeMovementMode.CLIENT;
    }

    public AuthoritativeMovementMode getAuthoritativeMovementMode() {
        if (this.protocol >= ProtocolInfo.v1_21_90) {
            return AuthoritativeMovementMode.SERVER_WITH_REWIND;
        }
        if (this.protocol < ProtocolInfo.v1_17_0) {
            return AuthoritativeMovementMode.CLIENT;
        }
        return AuthoritativeMovementMode.values()[this.server.serverAuthoritativeMovementMode];
    }

    public boolean isServerAuthoritativeBlockBreaking() {
        return this.server.serverAuthoritativeBlockBreaking && this.isMovementServerAuthoritative();
    }

    /**
     * Check if server authoritative inventory is enabled for this player
     * @return true if enabled and protocol supports it
     */
    public boolean isInventoryServerAuthoritative() {
        return this.server.serverAuthoritativeInventory && this.protocol >= ProtocolInfo.v1_16_100;
    }

    /**
     * 后端 SAI 丢包门限是否对该玩家生效。WDPE 代理玩家可能被宣告与后端相反的
     * SAI 标志，故对其禁用门限，按客户端实际包响应。
     * <p>
     * Whether the backend's SAI drop-gates apply to this player. WDPE-proxied
     * players may be advertised the opposite SAI flag, so
     * bypass the gates and respond to whichever packet path the client uses.
     */
    public boolean isInventorySAIGateActive() {
        if (this.server.useWaterdog && this.loginChainData != null
                && this.loginChainData.getWaterdogXUID() != null) {
            return false;
        }
        return this.isInventoryServerAuthoritative();
    }

    /**
     * Whether this connection proved it holds the private key of its login chain's identity: RakNet
     * through the Bedrock encryption handshake, NetherNet through the signaling assertion signed over
     * the DTLS fingerprints of the same connection. A well-signed chain without this proof may be a
     * replay of one the player sent to another server.
     */
    public boolean isLoginKeyProven() {
        if (this.networkSession instanceof NetherNetPlayerSession netherNet) {
            return netherNet.isIdentityKeyBound();
        }
        return this.isEnableNetworkEncryption();
    }

    public boolean isEnableNetworkEncryption() {
        // NetherNet 会话已由 DTLS 加密，客户端会以明文回应加密握手导致断连，故跳过
        // NetherNet rides DTLS and a real client answers the handshake in plaintext, so skip it
        if (this.interfaz instanceof NetherNetInterface) {
            return false;
        }
        return protocol >= ProtocolInfo.v1_7_0 && this.server.encryptionEnabled /*&& loginChainData.isXboxAuthed()*/;
    }

    private List<ExperimentData> getExperiments() {
        List<ExperimentData> experiments = new ObjectArrayList<>();
        //TODO Multiversion 当新版本删除部分实验性玩法时，这里也需要加上判断
        if (this.server.enableExperimentMode) {
            if (this.protocol < ProtocolInfo.v1_21_20) {
                experiments.add(new ExperimentData("data_driven_items", true));
            }
            experiments.add(new ExperimentData("experimental_custom_ui", true));
            experiments.add(new ExperimentData("upcoming_creator_features", true));
            if (this.protocol >= ProtocolInfo.v1_17_30 && this.protocol < ProtocolInfo.v1_20_70) {
                experiments.add(new ExperimentData("experimental_molang_features", true));
            }
            if (this.protocol >= ProtocolInfo.v1_20_0_23) {
                if (this.protocol < ProtocolInfo.v1_20_30) {
                    experiments.add(new ExperimentData("cameras", true));
                }
                if (this.protocol >= ProtocolInfo.v1_20_10_21 && this.protocol < ProtocolInfo.v1_20_30_24) {
                    experiments.add(new ExperimentData("short_sneaking", true));
                }
            }
            if (this.protocol >= ProtocolInfo.v1_21_80 && this.protocol < ProtocolInfo.v1_21_90) {
                experiments.add(new ExperimentData("experimental_graphics", true));
                experiments.add(new ExperimentData("locator_bar", true));
            }
            if (this.protocol >= ProtocolInfo.v1_21_100) {
                experiments.add(new ExperimentData("y_2025_drop_3", true));
            }
        }
        return experiments;
    }

    @Override
    public void display(IScoreboard scoreboard, DisplaySlot slot) {
        SetDisplayObjectivePacket pk = new SetDisplayObjectivePacket();
        pk.displaySlot = slot;
        pk.objectiveId = scoreboard.getObjectiveName();
        pk.displayName = scoreboard.getDisplayName();
        pk.criteria = scoreboard.getCriteriaName();
        pk.sortOrder = scoreboard.getSortOrder();
        this.dataPacket(pk);

        SetScorePacket pk2 = new SetScorePacket();
        pk2.infos = scoreboard.getLines().values().stream()
                .map(IScoreboardLine::toNetworkInfo)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
        pk2.action = SetScorePacket.Action.SET;
        this.dataPacket(pk2);

        PlayerScorer scorer = new PlayerScorer(this);
        IScoreboardLine line = scoreboard.getLine(scorer);
        if (slot == DisplaySlot.BELOW_NAME && line != null) {
            this.setScoreTag(line.getScore() + " " + scoreboard.getDisplayName());
        }
    }

    @Override
    public void hide(DisplaySlot slot) {
        SetDisplayObjectivePacket pk = new SetDisplayObjectivePacket();
        pk.displaySlot = slot;
        pk.objectiveId = "";
        pk.displayName = "";
        pk.criteria = "";
        pk.sortOrder = SortOrder.ASCENDING;
        this.dataPacket(pk);

        if (slot == DisplaySlot.BELOW_NAME) {
            this.setScoreTag("");
        }
    }


    @Override
    public void removeScoreboard(IScoreboard scoreboard) {
        RemoveObjectivePacket pk = new RemoveObjectivePacket();
        pk.objectiveId = scoreboard.getObjectiveName();

        this.dataPacket(pk);
    }

    @Override
    public void removeLine(IScoreboardLine line) {
        SetScorePacket packet = new SetScorePacket();
        packet.action = SetScorePacket.Action.REMOVE;
        SetScorePacket.ScoreInfo networkInfo = line.toNetworkInfo();
        if (networkInfo != null)
            packet.infos.add(networkInfo);
        this.dataPacket(packet);

        PlayerScorer scorer = new PlayerScorer(this);
        if (line.getScorer().equals(scorer) && line.getScoreboard().getViewers(DisplaySlot.BELOW_NAME).contains(this)) {
            this.setScoreTag("");
        }
    }

    @Override
    public void updateScore(IScoreboardLine line) {
        SetScorePacket packet = new SetScorePacket();
        packet.action = SetScorePacket.Action.SET;
        SetScorePacket.ScoreInfo networkInfo = line.toNetworkInfo();
        if (networkInfo != null) packet.infos.add(networkInfo);
        this.dataPacket(packet);

        PlayerScorer scorer = new PlayerScorer(this);
        if (line.getScorer().equals(scorer) && line.getScoreboard().getViewers(DisplaySlot.BELOW_NAME).contains(this)) {
            this.setScoreTag(line.getScore() + " " + line.getScoreboard().getDisplayName());
        }
    }

    public Map<Integer, FormWindow> getServerSettings() {
        return serverSettings;
    }

    public String getUsername() {
        return username;
    }

    public int getLastEmote() {
        return lastEmote;
    }

    public void setLastEmote(int lastEmote) {
        this.lastEmote = lastEmote;
    }

    public static boolean validateVehicleInput(float value) {
        return -1.1f <= value && value <= 1.1f; //data from ecnk
    }

    /**
     * Send current held item to client
     */
    private void syncHeldItem() {
        InventorySlotPacket pk = new InventorySlotPacket();
        pk.slot = this.inventory.getHeldItemIndex();
        pk.item = this.inventory.getItem(pk.slot);
        pk.inventoryId = ContainerIds.INVENTORY;
        pk.containerNameData = new FullContainerName(ContainerSlotType.HOTBAR, ContainerIds.INVENTORY);
        this.dataPacket(pk);
    }

    /**
     * 登录完成后由网络所属线程发送本刻积累的更新。
     * <p>
     * After login the network owner flushes accumulated updates each tick.
     */
    public void resetPacketCounters() {
        if (this.needSendAdventureSettings) {
            this.needSendAdventureSettings = false;
            this.adventureSettings.update(false);
        }
        if (this.needSendData) {
            this.needSendData = false;
            this.sendData(this); // Send data only once even if multiple actions fail
        }
        if (this.needSendFoodLevel) {
            this.needSendFoodLevel = false;
            this.getFoodData().sendFoodLevel();
        }
        if (this.needSendInventory && this.spawned) {
            this.needSendInventory = false;
            this.getCursorInventory().sendContents(this);
            this.sendAllInventories();
        }
        if (this.needSendHeldItem && this.spawned) {
            this.needSendHeldItem = false;
            this.syncHeldItem();
        }
        if (this.needSendUpdateClientInputLocksPacket) {
            this.needSendUpdateClientInputLocksPacket = false;
            this.sendUpdateClientInputLocksPacket();
        }
    }

    /**
     * Check whether player can eat (difficulty, gamemode, current food level)
     *
     * @param update send current food level to client
     * @return can eat
     */
    public boolean canEat(boolean update) {
        PlayerFood food = this.getFoodData();
        if (food.getLevel() < food.getMaxLevel() || this.isCreative() || this.server.getDifficulty() == 0) {
            return true;
        }
        if (update) {
            this.needSendFoodLevel = true;
        }
        return false;
    }

    public void setLockCameraInput(boolean lockCameraInput) {
        if (this.lockCameraInput != lockCameraInput) {
            this.lockCameraInput = lockCameraInput;
            if (this.protocol >= ProtocolInfo.v1_19_50) {
                this.needSendUpdateClientInputLocksPacket = true;
            }
        }
    }

    public void setLockMovementInput(boolean lockMovementInput) {
        if (this.lockMovementInput != lockMovementInput) {
            this.lockMovementInput = lockMovementInput;
            if (this.protocol >= ProtocolInfo.v1_19_50) {
                this.needSendUpdateClientInputLocksPacket = true;
            } else {
                this.setImmobile(lockMovementInput);
            }
        }
    }

    protected void sendUpdateClientInputLocksPacket() {
        if (this.protocol < ProtocolInfo.v1_19_50) {
            return;
        }

        UpdateClientInputLocksPacket packet = new UpdateClientInputLocksPacket();
        if (this.lockCameraInput) {
            packet.inputLockType.add(UpdateClientInputLocksPacket.InputLockType.CAMERA);
        }
        if (this.lockMovementInput) {
            packet.inputLockType.add(UpdateClientInputLocksPacket.InputLockType.MOVEMENT);
        }
        packet.setServerPosition(this.getLocation().add(0, this.getBaseOffset(), 0).asVector3f());

        this.dataPacket(packet);
    }

    public boolean isLockCameraInput() {
        return this.lockCameraInput;
    }

    public boolean isLockMovementInput() {
        return this.lockMovementInput;
    }

    @Override
    protected boolean canBeDamagedBySweetBerryBush() {
        if (this.server.getTick() - lastSweetBerryBushDamageTick < 10) return false;
        return super.canBeDamagedBySweetBerryBush();
    }

    /**
     * Add a movement speed modifier to the player.
     * 添加一个移动速度修改器到玩家
     *
     * @param modifier The movement speed modifier to add (要添加的移动速度修改器)
     */
    @Override
    public void addMovementSpeedModifier(EntityMovementSpeedModifier modifier) {
        super.addMovementSpeedModifier(modifier);
        this.speedToSend = this.recalculateMovementSpeedToSend();
        this.sendMovementSpeed();
    }

    /**
     * Remove a movement speed modifier from the player.
     * 从玩家移除移动速度修改器
     *
     * @param identifier The identifier of the movement speed modifier to remove (要移除的移动速度修改器的标识符)
     * @return True if the modifier was successfully removed, false otherwise (如果成功移除则返回true，否则返回false)
     */
    @Override
    public boolean removeMovementSpeedModifier(String identifier) {
        boolean isRemoved = super.removeMovementSpeedModifier(identifier);

        if (isRemoved) {
            this.speedToSend = this.recalculateMovementSpeedToSend();
            this.sendMovementSpeed();
        }

        return isRemoved;
    }

    public float recalculateMovementSpeedToSend() {
        float newMovementSpeed = this.getMovementSpeed();
        for (EntityMovementSpeedModifier modifier : this.getMovementSpeedModifiers().values()) {
            if (modifier.isSend()) {
                float value = modifier.getValue();
                if (modifier.getOperation() == EntityMovementSpeedModifier.Operation.MULTIPLY) {
                    if (value != 0) {
                        newMovementSpeed *= value;
                    }
                } else {
                    newMovementSpeed += value;
                }
            }
        }
        return Math.max(newMovementSpeed, 0.00f);
    }

    /**
     * Adds a debug shape to the player's view for visualization purposes.
     * 为玩家添加调试形状用于可视化
     *
     * @param shape The debug shape to add (添加的调试形状)
     */
    public void addShape(DebugShape shape) {
        if (this.protocol < ProtocolInfo.v1_21_90) {
            return;
        }

        int expirationTick = (shape.getTotalTimeLeft() != null && shape.getTotalTimeLeft() > 0) ? (int) (shape.getTotalTimeLeft() * 20) + this.getServer().getTick() : Integer.MAX_VALUE;
        this.shapes.put(shape.getId(), new ShapeInstance(shape, expirationTick));

        DebugDrawerPacket packet = new DebugDrawerPacket();
        packet.shapes.add(shape);
        this.dataPacket(packet);
    }

    /**
     * Removes a specific debug shape from the player's view.
     * 从玩家视图中移除指定的调试形状
     *
     * @param shape The debug shape to remove (要移除的调试形状)
     */
    public void removeShape(DebugShape shape) {
        if (this.shapes.remove(shape.getId()) == null) {
            return;
        }

        DebugDrawerPacket packet = new DebugDrawerPacket();
        packet.shapes.add(new DebugShape(shape.getId(), shape.getDimension()));
        this.dataPacket(packet);
    }

    /**
     * Removes all debug shapes from the player's view.
     * 移除玩家视图中的所有调试形状
     */
    public void removeAllShapes() {
        if (this.shapes.isEmpty()) {
            return;
        }

        DebugDrawerPacket packet = new DebugDrawerPacket();
        packet.shapes.addAll(this.shapes.values().stream().map(instance -> new DebugShape(instance.shape.getId(), instance.shape.getDimension())).toList());
        this.dataPacket(packet);

        this.shapes.clear();
    }

    /**
     * Removes expired debug shapes from the player's view based on their time-to-live.
     * 根据存活时间移除过期的调试形状
     */
    protected void removeExpiredShapes() {
        int now = this.getServer().getTick();
        List<DebugShape> entries = new ObjectArrayList<>();
        Iterator<ShapeInstance> iterator = this.shapes.values().iterator();
        while (iterator.hasNext()) {
            ShapeInstance instance = iterator.next();
            if (instance.expirationTick > now) {
                continue;
            }

            entries.add(new DebugShape(instance.shape.getId(), instance.shape.getDimension()));
            iterator.remove();
        }
        if (entries.isEmpty()) {
            return;
        }

        DebugDrawerPacket packet = new DebugDrawerPacket();
        packet.shapes.addAll(entries);
        this.dataPacket(packet);
    }

    /**
     * Returns the warden-related warning data for this player.
     *
     * @return the warden warning data
     */
    public WardenWarningData getWardenWarningData() {
        return this.wardenWarningData;
    }

    /**
     * Emits a movement vibration (STEP/SWIM/ELYTRA_GLIDE) only when the player has entered a new
     * block since the last emission — matching vanilla's per-block-boundary cadence instead of
     * firing on every movement packet.
     */
    private void tryEmitMovementVibration(VibrationType type) {
        int fx = this.getFloorX();
        int fy = this.getFloorY();
        int fz = this.getFloorZ();
        if (fx == this.lastMovementVibrationX && fy == this.lastMovementVibrationY && fz == this.lastMovementVibrationZ) {
            return;
        }
        this.lastMovementVibrationX = fx;
        this.lastMovementVibrationY = fy;
        this.lastMovementVibrationZ = fz;
        this.level.getVibrationManager().callVibrationEvent(
                new VibrationEvent(this, new Vector3(this.x, this.y + this.getEyeHeight(), this.z), type));
    }
}
