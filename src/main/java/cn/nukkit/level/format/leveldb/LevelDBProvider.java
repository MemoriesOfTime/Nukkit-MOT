package cn.nukkit.level.format.leveldb;

import cn.nukkit.GameVersion;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseChunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.generic.serializer.NetworkChunkSerializer;
import cn.nukkit.level.format.leveldb.serializer.*;
import cn.nukkit.level.format.leveldb.structure.*;
import cn.nukkit.level.generator.Flat;
import cn.nukkit.level.generator.Generator;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.Task;
import cn.nukkit.utils.*;
import com.google.common.util.concurrent.ThreadFactoryBuilder;
import io.netty.buffer.*;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import lombok.extern.log4j.Log4j2;
import net.daporkchop.ldbjni.DBProvider;
import net.daporkchop.ldbjni.LevelDB;
import net.daporkchop.lib.natives.FeatureBuilder;
import org.cloudburstmc.nbt.*;
import org.iq80.leveldb.*;

import javax.annotation.Nullable;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.Map.Entry;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Function;

import static cn.nukkit.level.format.leveldb.LevelDBConstants.*;
import static cn.nukkit.level.format.leveldb.LevelDBKey.*;

@Log4j2
public class LevelDBProvider implements LevelProvider {

    private static final DBProvider JAVA_LDB_PROVIDER = (DBProvider) FeatureBuilder.create(LevelDBProvider.class).addJava("net.daporkchop.ldbjni.java.JavaDBProvider").build();
    private static final byte[] FINALIZATION_STATE_ENCODING_KEY = "NukkitMOTFinalizationStateEncoding".getBytes(StandardCharsets.UTF_8);
    private static final byte[] FINALIZATION_STATE_ENCODING_BEDROCK = new byte[]{1};
    private static final int LAST_LEGACY_FINALIZATION_STORAGE_VERSION = 8;
    private static final byte CONNECTION_FIX_VERSION = 2;
    private static final byte[] CONN_FIX_DONE = new byte[]{CONNECTION_FIX_VERSION};
    private static final byte[] CONN_FIX_PENDING = new byte[]{0};

    protected final Long2ObjectMap<BaseFullChunk> chunks = Long2ObjectMaps.synchronize(new Long2ObjectOpenHashMap<>());

    private static final int CHUNK_INDEX_SIDE = 128;

    // 子类能直接改写 chunks，无法保证索引与之同步。
    // A subclass can mutate chunks directly, bypassing publication to the index.
    private volatile AtomicReferenceArray<LoadedChunk> chunkIndex =
            getClass() == LevelDBProvider.class ? new AtomicReferenceArray<>(CHUNK_INDEX_SIDE * CHUNK_INDEX_SIDE) : null;

    private record LoadedChunk(long hash, BaseFullChunk chunk) { }

    protected final DB db;

    protected Level level;

    protected final String path;

    protected CompoundTag levelData;
    private Vector3 spawn;
    private Long cachedSeed;

    protected volatile boolean closed;
    protected final Lock gcLock;
    // 读锁保护异步读，写锁保护 DB 关闭。/ Read lock guards reads; write lock guards DB close.
    private final ReadWriteLock dbReadCloseLock = new ReentrantReadWriteLock();
    private final ExecutorService executor;
    /** Latest serialized level.dat not yet on disk; the writer thread (or close) takes it. */
    private final AtomicReference<byte[]> pendingLevelDat = new AtomicReference<>();

    // 每区块单写槽：新 batch 覆盖旧 batch，读取前先落盘。
    // One slot per chunk: newest batch wins and commits before reads.
    private final ConcurrentHashMap<Long, PendingWrite> pendingWrites = new ConcurrentHashMap<>();
    private volatile boolean pendingWriteBacklogWarned;
    // 重试耗尽的槽位数；与 failed 标记为 true 的条目数一致。
    // Slots with retries exhausted; matches the number of entries flagged failed.
    private final AtomicInteger failedWrites = new AtomicInteger();
    private volatile long nextFailedWriteRetryAt;

    private static final int MAX_PENDING_WRITE_RETRIES = 3;

    // 关闭超时参数；包内可变以便测试注入。/ Mutable close timeouts for tests.
    long closeDrainTimeoutMillis = TimeUnit.MINUTES.toMillis(10);
    long closeSweepLockTimeoutMillis = TimeUnit.SECONDS.toMillis(5);
    long closeSweepBudgetMillis = TimeUnit.SECONDS.toMillis(60);
    long databaseCloseTimeoutMillis = TimeUnit.SECONDS.toMillis(5);
    private final CompletableFuture<Void> databaseClosed = new CompletableFuture<>();
    private final AtomicBoolean databaseCloseStarted = new AtomicBoolean();
    private volatile boolean deferNativeCloseWait;
    // 失败槽位的重试间隔与保留上限；包内可变以便测试注入。
    // Retry interval and retention cap for failed slots; mutable for tests.
    long failedWriteRetryIntervalMillis = TimeUnit.SECONDS.toMillis(30);
    int maxRetainedFailedWrites = 1024;

    // 字段仅在持有 lock 时读写 / Fields are read and written only while holding lock
    static final class PendingWrite {
        // Metadata lock never spans native DB I/O; commitLock serializes writers and readers.
        final ReentrantLock lock = new ReentrantLock();
        final ReentrantLock commitLock = new ReentrantLock();
        WriteBatch batch;
        EntitySerializer.Cleanup cleanup;
        List<LevelDBChunkSection.SaveToken> sections;
        long sequence;
        volatile long durableSequence;
        boolean writing;
        long changeSnapshot;
        LevelDBChunk chunkRef;
        int retries;
        Throwable failure;
        // 例外：重试清扫需免锁筛选候选，故用 volatile 保证可见性。
        // Exception: the retry sweep selects candidates lock-free, so this stays volatile.
        volatile boolean failed;
        // 例外：清扫在锁外用 CAS 抢占排队名额，同槽位至多一个待执行的重投任务。
        // Exception: the sweep claims a queue slot by CAS outside the lock, capping re-drives at one per slot.
        final AtomicBoolean retryQueued = new AtomicBoolean();
    }

    private enum PendingWriteCommit {
        COMMITTED,
        RETRY,
        FAILED
    }

    private Task autoCompactionTask;

    public LevelDBProvider(Level level, String path) {
        this.level = level;
        this.path = path;
        Path dirPath = Paths.get(path);
        final PreparedLevelDB prepared;
        try {
            // Check reservation before reading/writing level.dat or attempting a second DB open.
            prepared = PreparedLevelDB.forConstructor(path);
            this.levelData = prepared == null ? readLevelData(dirPath) : prepared.metadata();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }

        if (!this.levelData.contains("Generator")) {
            this.levelData.putInt("Generator", Generator.TYPE_INFINITE);
        }

        if (!this.levelData.contains("generatorOptions")) {
            this.levelData.putString("generatorOptions", "");
        }

        // 接管数据库前校验，避免生成区块时反复失败。
        // Validate before taking ownership of the DB to prevent repeated chunk generation failures.
        if ("flat".equalsIgnoreCase(getGenerator())) {
            int surfaceY = new Flat(getGeneratorOptions()).getSpawn().getFloorY();
            // 基岩版用 32767 表示自动选高。只解析运行时坐标，保留存档标记。
            // Bedrock uses 32767 for automatic height. Keep the marker on disk.
            if (!levelData.contains("SpawnY") || levelData.getInt("SpawnY") == Short.MAX_VALUE) {
                this.spawn = new Vector3(levelData.getInt("SpawnX"), surfaceY, levelData.getInt("SpawnZ"));
            }
        }

        try {
            this.db = prepared == null ? openDB(dirPath.resolve("db").toFile()) : prepared.borrow();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        this.migrateLegacyNukkitFinalizationStates();

        this.gcLock = new ReentrantLock();

        ThreadFactoryBuilder builder = new ThreadFactoryBuilder();
        builder.setNameFormat("LevelDB Executor for " + this.getName());
        builder.setUncaughtExceptionHandler((thread, ex) -> Server.getInstance().getLogger().error("Exception in " + thread.getName(), ex));
        this.executor = Executors.newSingleThreadExecutor(builder.build());
        if (prepared != null) prepared.constructed(this);

        if (level.isAutoCompaction()) {
            int delay = level.getServer().getAutoCompactionTicks();
            this.autoCompactionTask = new Task() {
                @Override
                public void onRun(int currentTick) {
                    if (closed || !level.isAutoCompaction()) {
                        this.cancel();
                        return;
                    }
                    CompletableFuture.runAsync(new AutoCompaction(), LevelDBProvider.this.executor);
                }
            };
            level.getServer().getScheduler().scheduleDelayedRepeatingTask(InternalPlugin.INSTANCE, autoCompactionTask, delay + ThreadLocalRandom.current().nextInt(delay), delay);
        }
    }

    /** File IO belongs to the preparation worker when a world is restored asynchronously. */
    static CompoundTag readLevelData(Path dirPath) throws IOException {
        Files.createDirectories(dirPath);
        CompoundTag levelData;
        Path levelDatFile = dirPath.resolve("level.dat");
        boolean primaryLoaded = true;
        try (InputStream stream = Files.newInputStream(levelDatFile)) {
            //noinspection ResultOfMethodCallIgnored
            stream.skip(8);
            levelData = NBTIO.read(stream, ByteOrder.LITTLE_ENDIAN);
        } catch (IOException e) {
            primaryLoaded = false;
            log.fatal("Failed to load the level.dat file at {}, attempting to load level.dat.bak instead!", levelDatFile, e);
            try {
                Path bakPath = levelDatFile.resolveSibling("level.dat.bak");
                if (!bakPath.toFile().isFile()) {
                    log.fatal("The file {} does not exists!", bakPath);
                    FileNotFoundException ex = new FileNotFoundException("The file " + bakPath + " does not exists!");
                    ex.addSuppressed(e);
                    throw ex;
                }
                try (InputStream stream = Files.newInputStream(bakPath)) {
                    //noinspection ResultOfMethodCallIgnored
                    stream.skip(8);
                    levelData = NBTIO.read(stream, ByteOrder.LITTLE_ENDIAN);
                } catch (Exception e2) {
                    log.fatal("Failed to load the level.dat.bak file at {}", levelDatFile);
                    e2.addSuppressed(e);
                    throw e2;
                }
            } catch (Exception e2) {
                LevelException ex = new LevelException("Could not load the level.dat and the level.dat.bak files. You might need to restore them from a backup!", e);
                ex.addSuppressed(e2);
                throw ex;
            }
        }

        try {
            // A recovered backup may be the only readable copy after an interrupted startup.
            if (primaryLoaded) {
                Files.copy(levelDatFile, levelDatFile.resolveSibling("level.dat.bak"), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            log.warn("Failed to backup level.dat to level.dat.bak", e);
        }

        return levelData;
    }

    /** Restore owns the path reservation and waits outside the main thread before renaming. */
    public void deferNativeCloseWait() {
        this.deferNativeCloseWait = true;
    }

    /** Completes only when native DB.close has returned successfully, including timeout cleanup. */
    public CompletionStage<Void> databaseClosed() {
        return this.databaseClosed.minimalCompletionStage();
    }

    @SuppressWarnings("unused")
    public static String getProviderName() {
        return "leveldb";
    }

    @SuppressWarnings("unused")
    public static byte getProviderOrder() {
        return ORDER_ZXY;
    }

    @SuppressWarnings("unused")
    public static boolean usesChunkSection() {
        return true;
    }

    public static boolean isValid(String path) {
        // A 26.1+ Java world also has level.dat; never claim it as LevelDB even if a stale db/ exists.
        return new File(path + "/level.dat").exists()
                && new File(path + "/db").isDirectory()
                && !new File(path, "dimensions/minecraft/overworld/region").isDirectory();
    }

    @SuppressWarnings("unused")
    public static void generate(String path, String name, long seed, Class<? extends Generator> generator) throws IOException {
        generate(path, name, seed, generator, new HashMap<>());
    }

    public static void generate(String path, String name, long seed, Class<? extends Generator> generator, Map<String, String> options) throws IOException {
        Path dirPath = Paths.get(path);
        Path dbPath = dirPath.resolve("db");
        boolean flat = generator == Flat.class;
        int generatorType = flat ? Generator.TYPE_FLAT
                : Integer.parseInt(options.getOrDefault("Generator", Generator.TYPE_INFINITE + ""));
        String preset = options.getOrDefault("preset", "");
        int spawnY = 70;

        CompoundTag levelData = new CompoundTag();
        if (flat) {
            String layers = options.getOrDefault("FlatWorldLayers", "");
            String stripped = preset.stripLeading();
            if (layers.isBlank() && (stripped.startsWith("{") || stripped.startsWith("["))) {
                layers = preset;
            }
            if (layers.isBlank()) {
                levelData.putString("generatorName", "flat");
                if (preset.isBlank()) {
                    preset = Flat.DEFAULT_PRESET;
                }
                layers = Flat.toFlatWorldLayers(preset);
            } else {
                // Native JSON uses the numeric generator alone to distinguish it from MOT's old placeholder.
                preset = "";
            }
            levelData.putString("FlatWorldLayers", layers);
            spawnY = new Flat(Map.of("FlatWorldLayers", layers)).getSpawn().getFloorY();
        } else {
            levelData.putString("generatorName", Generator.getGeneratorName(generator));
        }
        levelData
                .putInt("Generator", generatorType)
                .putString("generatorOptions", preset)
                .putString("LevelName", name)
                .putLong("RandomSeed", seed)
                .putInt("SpawnX", 128)
                .putInt("SpawnY", spawnY)
                .putInt("SpawnZ", 128);

        updateLevelData(levelData);
        GameRules.getDefault().writeBedrockNBT(levelData);

        Files.createDirectories(dbPath);
        try (OutputStream stream = Files.newOutputStream(dirPath.resolve("level.dat"))) {
            byte[] data = NBTIO.write(levelData, ByteOrder.LITTLE_ENDIAN);
            stream.write(Binary.writeLInt(CURRENT_STORAGE_VERSION));
            stream.write(Binary.writeLInt(data.length));
            stream.write(data);
        }

        DB db = openDB(dbPath.toFile());
        db.close();
    }

    protected static DB openDB(File dir) throws IOException {
        Options options = new Options()
                .createIfMissing(true)
                .compressionType(CompressionType.ZLIB_RAW)
                .cacheSize(1024L * 1024L * Server.getInstance().levelDbCache)
                .writeBufferSize(1024 * 1024 * writeBufferSizeMb(getTotalPhysicalMemory()))
                .blockSize(64 * 1024);
        return Server.getInstance().useNativeLevelDB ? LevelDB.PROVIDER.open(dir, options) : JAVA_LDB_PROVIDER.open(dir, options);
    }

    static int writeBufferSizeMb(long totalMemoryBytes) {
        long gib = 1024L * 1024L * 1024L;
        if (totalMemoryBytes < gib) {
            return 2;
        } else if (totalMemoryBytes <= 2 * gib) {
            return 4;
        } else if (totalMemoryBytes <= 6 * gib) {
            return 8;
        }
        return 16;
    }

    private static long getTotalPhysicalMemory() {
        var operatingSystem = ManagementFactory.getOperatingSystemMXBean();
        if (operatingSystem instanceof com.sun.management.OperatingSystemMXBean systemBean) {
            return systemBean.getTotalMemorySize();
        }
        return Runtime.getRuntime().maxMemory();
    }

    private void migrateLegacyNukkitFinalizationStates() {
        byte[] encodingMarker = this.db.get(FINALIZATION_STATE_ENCODING_KEY);
        if (Arrays.equals(encodingMarker, FINALIZATION_STATE_ENCODING_BEDROCK)) {
            return;
        }
        int storageVersion = this.levelData.getInt("StorageVersion");
        if (storageVersion <= 0 || storageVersion > LAST_LEGACY_FINALIZATION_STORAGE_VERSION) {
            return;
        }

        Set<ByteBuffer> legacyNukkitChunks = findLegacyNukkitChunkMarkers(this.db, this.path);
        int migrated = 0;
        try (DBIterator iterator = this.db.iterator(); WriteBatch writeBatch = this.db.createWriteBatch()) {
            while (iterator.hasNext()) {
                Entry<byte[], byte[]> entry = iterator.next();
                byte[] key = entry.getKey();
                if (!isFinalizationStateKey(key)) {
                    continue;
                }

                int legacyValue = readFinalizationStateValue(entry.getValue());
                if (!isLegacyNukkitFinalizationState(key, legacyValue, legacyNukkitChunks)) {
                    continue;
                }

                ChunkState state = switch (legacyValue) {
                    case 0, 1 -> ChunkState.GENERATED;
                    case 2 -> ChunkState.POPULATED;
                    case 3 -> ChunkState.FINISHED;
                    default -> throw new IllegalArgumentException("Unsupported legacy Nukkit chunk finalization state: " + legacyValue);
                };
                writeBatch.put(Arrays.copyOf(key, key.length), serializeFinalizationState(state));
                migrated++;
            }

            // Remember a successful empty scan as well, so old unchanged worlds
            // do not repeat both complete database scans on every open.
            writeBatch.put(FINALIZATION_STATE_ENCODING_KEY, FINALIZATION_STATE_ENCODING_BEDROCK);
            this.db.write(writeBatch);
        } catch (IOException e) {
            throw new RuntimeException("Unable to migrate legacy Nukkit LevelDB finalization states for " + this.path, e);
        }

        if (migrated == 0) {
            return; // The DB marker is enough; do not rewrite unchanged metadata.
        }
        this.levelData.putInt("StorageVersion", CURRENT_STORAGE_VERSION);
        this.saveLevelData();
        log.info("Migrated {} legacy Nukkit LevelDB finalization states for {}", migrated, this.getName());
    }

    static boolean hasLegacyNukkitFinalizationState(DB db, String path) {
        Set<ByteBuffer> legacyNukkitChunks = findLegacyNukkitChunkMarkers(db, path);
        try (DBIterator iterator = db.iterator()) {
            while (iterator.hasNext()) {
                Entry<byte[], byte[]> entry = iterator.next();
                if (!isFinalizationStateKey(entry.getKey())) {
                    continue;
                }
                if (isLegacyNukkitFinalizationState(entry.getKey(), readFinalizationStateValue(entry.getValue()), legacyNukkitChunks)) {
                    return true;
                }
            }
        } catch (RuntimeException e) {
            throw new RuntimeException("Unable to scan LevelDB finalization states for " + path, e);
        }
        return false;
    }

    static boolean isLegacyNukkitFinalizationState(byte[] finalizationKey, int value, Set<ByteBuffer> legacyNukkitChunks) {
        if (value == ChunkState.FINISHED.ordinal()) {
            return true;
        }
        return legacyNukkitChunks.contains(ByteBuffer.wrap(finalizationKey))
                && (value == ChunkState.GENERATED.ordinal() || value == ChunkState.POPULATED.ordinal());
    }

    private static Set<ByteBuffer> findLegacyNukkitChunkMarkers(DB db, String path) {
        Set<ByteBuffer> chunks = new HashSet<>();
        try (DBIterator iterator = db.iterator()) {
            while (iterator.hasNext()) {
                byte[] key = iterator.next().getKey();
                if (isLegacyNukkitChunkMarkerKey(key)) {
                    chunks.add(ByteBuffer.wrap(toFinalizationStateKey(key)));
                }
            }
        } catch (RuntimeException e) {
            throw new RuntimeException("Unable to scan LevelDB Nukkit chunk markers for " + path, e);
        }
        return chunks;
    }

    private static boolean isLegacyNukkitChunkMarkerKey(byte[] key) {
        if (key.length == 10) {
            return key[8] == NUKKIT_BLOCK_LIGHT.getCode() || key[8] == NUKKIT_SKY_LIGHT.getCode();
        }
        if (key.length == 14) {
            return key[12] == NUKKIT_BLOCK_LIGHT.getCode() || key[12] == NUKKIT_SKY_LIGHT.getCode();
        }
        return false;
    }

    private static byte[] toFinalizationStateKey(byte[] nukkitMarkerKey) {
        if (nukkitMarkerKey.length == 10) {
            byte[] key = Arrays.copyOf(nukkitMarkerKey, 9);
            key[8] = STATE_FINALIZATION.getCode();
            return key;
        }
        byte[] key = Arrays.copyOf(nukkitMarkerKey, 13);
        key[12] = STATE_FINALIZATION.getCode();
        return key;
    }

    private static boolean isFinalizationStateKey(byte[] key) {
        return (key.length == 9 && key[8] == STATE_FINALIZATION.getCode())
                || (key.length == 13 && key[12] == STATE_FINALIZATION.getCode());
    }

    public static void updateLevelData(CompoundTag levelData) {
        boolean flat = levelData.getInt("Generator") == Generator.TYPE_FLAT;
        levelData.putLong("LastPlayed", System.currentTimeMillis() / 1000)
                .putString("baseGameVersion", "*")
                .putString("InventoryVersion", Utils.getVersionByProtocol(PALETTE_VERSION))
                .putInt("NetworkVersion", PALETTE_VERSION)
                .putList(new ListTag<>("MinimumCompatibleClientVersion", CURRENT_LEVEL_VERSION))
                .putList(new ListTag<>("lastOpenedWithVersion", LAST_OPENED_LEVEL_VERSION))
                .putInt("StorageVersion", CURRENT_STORAGE_VERSION);
        if (!flat || !levelData.contains("WorldVersion")) {
            levelData.putInt("WorldVersion", 1);
        }

        if (!levelData.contains("DayCycleStopTime")) {
            levelData.putInt("DayCycleStopTime", -1);
        }

        levelData.putIntIfAbsent("Difficulty", 0);
        levelData.putByteIfAbsent("ForceGameType", 0);
        levelData.putIntIfAbsent("GameType", 0);
        levelData.putIntIfAbsent("Platform", 2);
        levelData.putLongIfAbsent("Time", 0);
        levelData.putByteIfAbsent("eduLevel", 0);
        levelData.putByteIfAbsent("hasBeenLoadedInCreative", 1); // this actually determines whether achievements can be earned in this world
        levelData.putByteIfAbsent("immutableWorld", 0);
        levelData.putFloatIfAbsent("lightningLevel", 0);
        levelData.putIntIfAbsent("lightningTime", 1);
        levelData.putFloatIfAbsent("rainLevel", 0);
        levelData.putIntIfAbsent("rainTime", 1);
        levelData.putByteIfAbsent("spawnMobs", 1);
        levelData.putByteIfAbsent("texturePacksRequired", 0);
        levelData.putLongIfAbsent("currentTick", 1);
        levelData.putIntIfAbsent("LimitedWorldOriginX", 128);
        levelData.putIntIfAbsent("LimitedWorldOriginY", Short.MAX_VALUE);
        levelData.putIntIfAbsent("LimitedWorldOriginZ", 128);
        levelData.putIntIfAbsent("limitedWorldWidth", 16);
        levelData.putIntIfAbsent("limitedWorldDepth", 16);
        levelData.putLongIfAbsent("worldStartCount", ((long) Integer.MAX_VALUE) & 0xffffffffL);
        levelData.putByteIfAbsent("bonusChestEnabled", 0);
        levelData.putByteIfAbsent("bonusChestSpawned", 1);
        levelData.putByteIfAbsent("CenterMapsToOrigin", 0);
        levelData.putByteIfAbsent("commandsEnabled", 1);
        levelData.putByteIfAbsent("ConfirmedPlatformLockedContent", 0);
        levelData.putByteIfAbsent("educationFeaturesEnabled", 0);
        levelData.putIntIfAbsent("eduOffer", 0);
        levelData.putByteIfAbsent("hasLockedBehaviorPack", 0);
        levelData.putByteIfAbsent("hasLockedResourcePack", 0);
        levelData.putByteIfAbsent("isFromLockedTemplate", 0);
        levelData.putByteIfAbsent("isFromWorldTemplate", 0);
        levelData.putByteIfAbsent("isSingleUseWorld", 0);
        levelData.putByteIfAbsent("isWorldTemplateOptionLocked", 0);
        levelData.putByteIfAbsent("LANBroadcast", 1);
        levelData.putByteIfAbsent("LANBroadcastIntent", 1);
        levelData.putByteIfAbsent("MultiplayerGame", 1);
        levelData.putByteIfAbsent("MultiplayerGameIntent", 1);
        levelData.putIntIfAbsent("PlatformBroadcastIntent", 3);
        levelData.putIntIfAbsent("XBLBroadcastIntent", 3);
        levelData.putIntIfAbsent("NetherScale", 8);
        levelData.putStringIfAbsent("prid", "");
        levelData.putByteIfAbsent("requiresCopiedPackRemovalCheck", 0);
        levelData.putIntIfAbsent("serverChunkTickRange", 4);
        levelData.putByteIfAbsent("SpawnV1Villagers", 0);
        levelData.putByteIfAbsent("startWithMapEnabled", 0);
        levelData.putByteIfAbsent("useMsaGamertagsOnly", 0);
        levelData.putIntIfAbsent("permissionsLevel", 0);
        levelData.putIntIfAbsent("playerPermissionsLevel", 1);
        levelData.putByteIfAbsent("isCreatedInEditor", 0);
        levelData.putByteIfAbsent("isExportedFromEditor", 0);
        levelData.putStringIfAbsent("BiomeOverride", "");
        if (!levelData.contains("FlatWorldLayers")) {
            levelData.putString("FlatWorldLayers", flat
                    ? Flat.toFlatWorldLayers(levelData.getString("generatorOptions")) : DEFAULT_FLAT_WORLD_LAYERS);
        }
        levelData.putCompoundIfAbsent("world_policies", new CompoundTag(Collections.emptyMap()));
        levelData.putCompoundIfAbsent("experiments", new CompoundTag()
                .putByte("experiments_ever_used", 0)
                .putByte("saved_with_toggled_experiments", 0));
    }

    @Override
    public void saveLevelData() {
        updateLevelData(levelData);

        // Serialize on the caller (it owns levelData); the file IO goes to the provider's writer
        // thread. Autosave used to truncate and rewrite level.dat on MAIN, and a truncate waits
        // for the filesystem journal: on a busy HDD that held the tick for 5 s.
        byte[] image;
        try {
            byte[] data = NBTIO.write(levelData, ByteOrder.LITTLE_ENDIAN);
            image = new byte[8 + data.length];
            System.arraycopy(Binary.writeLInt(CURRENT_STORAGE_VERSION), 0, image, 0, 4);
            System.arraycopy(Binary.writeLInt(data.length), 0, image, 4, 4);
            System.arraycopy(data, 0, image, 8, data.length);
        } catch (IOException e) {
            throw new RuntimeException("Unable to save level.dat: " + path, e);
        }
        if (this.pendingLevelDat.getAndSet(image) != null) {
            return; // A queued write has not started yet; it will take this newer image.
        }
        ExecutorService writer = this.executor;
        if (writer != null) {
            try {
                // Single writer thread: saves land in call order; close() writes what is left.
                writer.execute(() -> this.writePendingLevelDat(false));
                return;
            } catch (RejectedExecutionException closing) {
                // Provider closing: write on the caller as before.
            }
        }
        this.writePendingLevelDat(true);
    }

    /** Replaces level.dat through a sibling file, so a crash never leaves it truncated. */
    private void writePendingLevelDat(boolean rethrow) {
        byte[] image = this.pendingLevelDat.getAndSet(null);
        if (image == null) return;
        Path target = Paths.get(path, "level.dat");
        Path temporary = target.resolveSibling("level.dat.tmp");
        try {
            Files.write(temporary, image);
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            if (rethrow) throw new RuntimeException("Unable to save level.dat: " + path, e);
            log.error("Unable to save level.dat: {}", path, e);
        }
    }

    @Override
    public void requestChunkTask(ObjectSet<GameVersion> protocols, int chunkX, int chunkZ) {
        this.requestChunkTask(protocols, chunkX, chunkZ, 0L);
    }

    @Override
    public void requestChunkTask(ObjectSet<GameVersion> protocols, int chunkX, int chunkZ, long sequence) {
        Level.ChunkRequestOwner owner = getLevel().getClass() == Level.class
                ? getLevel().captureChunkRequestOwner(protocols, chunkX, chunkZ) : null;
        LevelDBChunk chunk = (LevelDBChunk) this.getChunk(chunkX, chunkZ, false);
        if (chunk == null) {
            throw new ChunkException("Invalid Chunk Set");
        }

        long timestamp = chunk.getChanges();

        // 池可能为 null（配置关，或世界早于热重载打开开关而创建）：回退同步序列化，与 SubChunkRequestProcessor 一致
        // The executor can be null (config off, or the world predates a hot reload turning it on):
        // serialize synchronously, same fallback as SubChunkRequestProcessor
        ExecutorService executor = this.getServer().asyncChunkSending ? this.level.getAsyncChuckExecutor() : null;
        if (executor == null) {
            this.requestChunkTaskSync(protocols, chunk, timestamp, chunkX, chunkZ, sequence, owner);
            return;
        }

        if (owner != null) owner.captureBlockChanges(chunk);
        final BaseChunk chunkClone = chunk.cloneForChunkSending();
        try {
            executor.execute(() -> {
                try {
                    NetworkChunkSerializer.serialize(protocols, chunkClone, networkChunkSerializerCallback -> {
                        getLevel().asyncChunkRequestCallback(networkChunkSerializerCallback.getGameVersion(),
                                timestamp,
                                chunkX,
                                chunkZ,
                                networkChunkSerializerCallback.getSubchunks(),
                                networkChunkSerializerCallback.getStream().getBuffer(),
                                networkChunkSerializerCallback.getSubChunkBlobs(),
                                networkChunkSerializerCallback.getBiomes(),
                                networkChunkSerializerCallback.getBlockEntities(),
                                networkChunkSerializerCallback.getBorderBlocks(),
                                sequence, owner
                        );
                    }, level.antiXrayEnabled(), getLevel().getDimensionData(), getLevel().isClientCacheDeliveryWanted());
                } catch (Throwable t) {
                    getLevel().getServer().getLogger().error("Async chunk serialization failed for chunk (" + chunkX + ", " + chunkZ + ")", t);
                    for (GameVersion gv : protocols) {
                        getLevel().onAsyncChunkRequestFailed(gv, chunkX, chunkZ, sequence, owner);
                    }
                }
            });
        } catch (RejectedExecutionException e) {
            // 关服中池已停：同步兜底，不让请求丢失 / pool already down during shutdown: sync fallback
            this.requestChunkTaskSync(protocols, chunk, timestamp, chunkX, chunkZ, sequence, owner);
        }
    }

    /**
     * 主线程同步序列化（async-chunks 关闭 / 世界早于开关创建 / 执行器已关停）
     * <p>
     * Main-thread serialization (async-chunks off / world predates the setting / executor shut down)
     */
    private void requestChunkTaskSync(ObjectSet<GameVersion> protocols, BaseChunk chunk, long timestamp, int chunkX, int chunkZ, long sequence, Level.ChunkRequestOwner owner) {
        try {
            NetworkChunkSerializer.serialize(protocols, chunk, networkChunkSerializerCallback -> {
                if (owner != null) owner.captureBlockChanges(chunk);
                this.getLevel().chunkRequestCallback(networkChunkSerializerCallback.getGameVersion(),
                        timestamp,
                        chunkX,
                        chunkZ,
                        networkChunkSerializerCallback.getSubchunks(),
                        networkChunkSerializerCallback.getStream().getBuffer(),
                        networkChunkSerializerCallback.getSubChunkBlobs(),
                        networkChunkSerializerCallback.getBiomes(),
                        networkChunkSerializerCallback.getBlockEntities(),
                        networkChunkSerializerCallback.getBorderBlocks(), sequence, owner
                );
            }, level.antiXrayEnabled(), this.level.getDimensionData(), this.level.isClientCacheDeliveryWanted());
        } catch (Throwable t) {
            getLevel().getServer().getLogger().error("Sync chunk serialization failed for chunk (" + chunkX + ", " + chunkZ + ")", t);
            for (GameVersion gv : protocols) {
                getLevel().onAsyncChunkRequestFailed(gv, chunkX, chunkZ, sequence, owner);
            }
        }
    }

    @Override
    public Map<String, Object> getGeneratorOptions() {
        Map<String, Object> options = new Object2ObjectOpenHashMap<>();
        String preset = levelData.getString("generatorOptions");
        options.put("preset", preset);
        if (!"flat".equalsIgnoreCase(getGenerator())) {
            return options;
        }
        String layers = levelData.getString("FlatWorldLayers");
        // Old MOT could also write Generator=2, but always stored its name and the placeholder together.
        if ("flat".equalsIgnoreCase(levelData.getString("generatorName")) && DEFAULT_FLAT_WORLD_LAYERS.equals(layers.trim())) {
            return options;
        }
        if (!preset.isBlank()) {
            options.put("Generator", levelData.getInt("Generator"));
        } else {
            options.put("FlatWorldLayers", layers);
        }
        return options;
    }

    @Override
    public BaseFullChunk getLoadedChunk(int chunkX, int chunkZ) {
        long index = Level.chunkHash(chunkX, chunkZ);
        return this.chunks.get(index);
    }

    @Override
    public BaseFullChunk getLoadedChunk(long hash) {
        var index = this.chunkIndex;
        if (index != null) {
            LoadedChunk entry = index.get(chunkSlot(hash));
            if (entry != null && entry.hash == hash) return entry.chunk;
        }
        return this.chunks.get(hash);
    }

    private static int chunkSlot(long hash) {
        // 两轴交叉错开，避免间隔 64 或 128 个区块的区域整片争用同一批槽位。
        // Stagger both axes so areas 64 or 128 chunks apart do not evict each other wholesale.
        int x = Level.getHashX(hash);
        int z = Level.getHashZ(hash);
        int mask = CHUNK_INDEX_SIDE - 1;
        int row = (x + (z >> 2)) & mask;
        int col = (z - (x >> 2)) & mask;
        return row * CHUNK_INDEX_SIDE + col;
    }

    private void publishChunk(long hash, BaseFullChunk chunk) {
        synchronized (this.chunks) {
            this.chunks.put(hash, chunk);
            var index = this.chunkIndex;
            if (index != null) index.set(chunkSlot(hash), new LoadedChunk(hash, chunk));
        }
    }

    private boolean removeChunk(long hash, BaseFullChunk chunk) {
        synchronized (this.chunks) {
            if (!this.chunks.remove(hash, chunk)) return false;
            var index = this.chunkIndex;
            if (index != null) {
                int slot = chunkSlot(hash);
                LoadedChunk entry = index.get(slot);
                if (entry != null && entry.hash == hash) index.set(slot, null);
            }
            return true;
        }
    }

    @Override
    public Map<Long, BaseFullChunk> getLoadedChunks() {
        // Chunk-coordinate Long keys often share x ^ z, which makes Guava's boxed
        // snapshot overflow its buckets and rebuild through an exception.
        // Keep the detached, read-only snapshot contract and synchronize iteration.
        synchronized (this.chunks) {
            Long2ObjectOpenHashMap<BaseFullChunk> snapshot = new Long2ObjectOpenHashMap<>(this.chunks);
            // Match ImmutableMap's non-null value contract for callers of the unsafe map API.
            if (snapshot.containsValue(null)) {
                throw new NullPointerException("Loaded chunk snapshot contains a null chunk");
            }
            return Collections.unmodifiableMap(snapshot);
        }
    }

    @Override
    public long[] getLoadedChunkHashes() {
        synchronized (this.chunks) {
            return this.chunks.keySet().toLongArray();
        }
    }

    @Override
    public int getLoadedChunkCount() {
        return this.chunks.size();
    }

    /**
     * 返回内部区块表的原始引用（非并发），仅限持有 chunks 监视器的调用方使用。
     * Prefer {@link #getLoadedChunks()} (snapshot).
     */
    @Deprecated
    public Long2ObjectMap<? extends FullChunk> getLoadedChunksUnsafe() {
        synchronized (this.chunks) {
            // 旧插件可能长期持有可写表。The caller can retain and mutate the live map indefinitely.
            this.chunkIndex = null;
            return this.chunks;
        }
    }

    @Override
    public boolean isChunkLoaded(int chunkX, int chunkZ) {
        return this.isChunkLoaded(Level.chunkHash(chunkX, chunkZ));
    }

    @Override
    public boolean isChunkLoaded(long hash) {
        return this.chunks.containsKey(hash);
    }

    @Override
    public boolean loadChunk(int chunkX, int chunkZ) {
        return this.loadChunk(chunkX, chunkZ, false);
    }

    @Override
    public boolean loadChunk(int chunkX, int chunkZ, boolean create) {
        long index = Level.chunkHash(chunkX, chunkZ);
        if (this.chunks.containsKey(index)) {
            return true;
        }

        return this.readOrCreateChunk(chunkX, chunkZ, create) != null;
    }

    /**
     * 逐区块持久化 1.26.50 连接位迁移标记：缺失/0=需按邻居重算。仅凭状态键检测不够——加载路径
     * 会把无键状态升级为带键(全 false)并随保存落盘，"已保存但未重算"的区块重载后状态带键而
     * 失去标志（连接永久显示为断开）；此标记是唯一可靠事实源，缺失（旧版本保存/外部工具重写）
     * 一律重算，幂等扫描代价一次性。
     * <p>
     * Per-chunk persisted 1.26.50 connection-migration marker: missing or older than
     * {@link #CONNECTION_FIX_VERSION} = recompute from neighbours. State-keys detection alone is
     * insufficient — the load path upgrades keyless states to keyed (all-false) ones that get baked
     * by any save before the recompute, so on reload such chunks look migrated and silently lose the
     * flag (connections render detached forever). This marker is the authoritative source; a missing
     * marker (saved by older builds or rewritten by external tools) always triggers one idempotent
     * recompute pass. Bumping the version forces a rescan after a connection-rule change.
     */
    private void applyConnectionFixMarker(DB db, int chunkX, int chunkZ, int dimensionId, ChunkBuilder chunkBuilder) {
        byte[] marker = db.get(LevelDBKey.NUKKIT_CONN_FIX_DONE.getKey(chunkX, chunkZ, dimensionId));
        if (marker == null || marker.length == 0 || marker[0] < CONNECTION_FIX_VERSION) {
            chunkBuilder.needsLegacyConnectionFix();
        }
    }

    @Nullable
    public LevelDBChunk readChunk(int chunkX, int chunkZ) {
        // Point lookups here feed LevelDB's seek-triggered compaction; read the column through one iterator.
        try (ChunkColumnReader db = ChunkColumnReader.column(this.db, chunkX, chunkZ, this.level.getDimensionData().getDimensionId())) {
            return this.readChunk(db, chunkX, chunkZ);
        }
    }

    @Nullable
    private LevelDBChunk readChunk(DB db, int chunkX, int chunkZ) {
        byte[] versionData = db.get(VERSION.getKey(chunkX, chunkZ, this.level.getDimensionData().getDimensionId()));
        if (versionData == null || versionData.length != 1) {
            versionData = db.get(VERSION_OLD.getKey(chunkX, chunkZ, this.level.getDimensionData().getDimensionId()));
            if (versionData == null || versionData.length != 1) {
                return null;
            }
        }

        ChunkBuilder chunkBuilder = new ChunkBuilder(chunkX, chunkZ, this);

        byte[] finalized = db.get(STATE_FINALIZATION.getKey(chunkX, chunkZ, this.level.getDimensionData().getDimensionId()));
        chunkBuilder.state(deserializeFinalizationState(finalized));
        this.applyConnectionFixMarker(db, chunkX, chunkZ, this.level.getDimensionData().getDimensionId(), chunkBuilder);

        byte chunkVersion = versionData[0];

        if (chunkVersion < 7) {
            chunkBuilder.dirty();
        }

        ChunkSerializers.deserializeChunk(db, chunkBuilder, chunkVersion);

        Data3dSerializer.deserialize(db, chunkBuilder);
        if (!chunkBuilder.hasBiome3d()) {
            Data2dSerializer.deserialize(db, chunkBuilder);
        }

        BlockEntitySerializer.loadBlockEntities(db, chunkBuilder);
        EntitySerializer.loadEntities(db, chunkBuilder);

        byte[] tickingData = db.get(PENDING_TICKS.getKey(chunkX, chunkZ, this.level.getDimension()));
        if (tickingData != null && tickingData.length != 0) {
            loadBlockTickingQueue(tickingData, false);
        }

        byte[] randomTickingData = db.get(RANDOM_TICKS.getKey(chunkX, chunkZ, this.level.getDimension()));
        if (randomTickingData != null && randomTickingData.length != 0) {
            loadBlockTickingQueue(randomTickingData, true);
        }

        LevelDBChunk chunk = chunkBuilder.build();
        loadStructureState(db, chunk, this.level.getDimensionData().getDimensionId());
        chunk.preserveTerrainBlending();

        if (chunkVersion <= 2) {
            chunk.setHeightmapOrBiomesDirty();
        }

        return chunk;
    }

    @Override
    public boolean unloadChunk(int chunkX, int chunkZ) {
        return this.unloadChunk(chunkX, chunkZ, true);
    }

    @Override
    public boolean unloadChunk(int chunkX, int chunkZ, boolean safe) {
        long index = Level.chunkHash(chunkX, chunkZ);
        LevelDBChunk chunk = (LevelDBChunk) this.chunks.get(index);
        if (chunk == null) {
            return false;
        }
        chunk.writeLock().lock();
        try {
            if (this.chunks.get(index) != chunk) {
                return false;
            }
            this.saveDetachedChunk(index, chunk);
            return chunk.unload(false, safe) && this.removeChunk(index, chunk);
        } finally {
            chunk.writeLock().unlock();
        }
    }

    /**
     * 卸载和替换必须与同一代区块的批量保存互斥，避免旧快照覆盖新数据。
     * <p>
     * Serialize detach and batch capture for the same chunk so an older snapshot cannot win.
     */
    private void saveDetachedChunk(long index, LevelDBChunk levelDBChunk) {
        int chunkX = Level.getHashX(index);
        int chunkZ = Level.getHashZ(index);
        // async-chunks 同时控制保存。/ async-chunks also controls saving.
        if (Server.getInstance().asyncChunkSending) {
            // 只复用"同一 chunk 对象"暂存的 batch：changes 计数器跨对象可碰撞，仅比对数值会把
            // 别的 chunk 的 batch 误认成本块已暂存，未保存变更被静默丢弃；chunkRef 即身份凭据
            // Reuse a batch staged from the SAME object only: the changes counter collides across
            // generations; chunkRef is the identity token
            boolean staged = false;
            PendingWrite pw = this.pendingWrites.get(index);
            if (pw != null) {
                pw.lock.lock();
                try {
                    staged = pw.batch != null && pw.chunkRef == levelDBChunk
                            && pw.changeSnapshot == levelDBChunk.getChanges();
                    pw.chunkRef = null;
                } finally {
                    pw.lock.unlock();
                }
            }
            if (!staged && levelDBChunk.hasChanged() && levelDBChunk.isGenerated()) {
                this.stagePendingWrite(index, chunkX, chunkZ, levelDBChunk, false);
                this.enqueueCommit(index);
            }
        } else {
            // 回退到同步保存前先排空。/ Drain before synchronous fallback.
            this.commitPendingWrite(index);
            if (levelDBChunk.hasChanged()) {
                this.saveChunkSync(chunkX, chunkZ, levelDBChunk);
            }
        }
    }

    @Override
    public void saveChunk(int chunkX, int chunkZ) {
        long hash = Level.chunkHash(chunkX, chunkZ);
        this.saveCurrentChunk(hash, (LevelDBChunk) this.getChunk(chunkX, chunkZ), false);
    }

    private void saveCurrentChunk(long hash, LevelDBChunk chunk, boolean dirtyOnly) {
        if (chunk == null || (dirtyOnly && !chunk.hasChanged())) return;
        chunk.writeLock().lock();
        try {
            if (this.chunks.get(hash) == chunk && (!dirtyOnly || chunk.hasChanged())) {
                this.saveChunk(Level.getHashX(hash), Level.getHashZ(hash), chunk);
            }
        } finally {
            chunk.writeLock().unlock();
        }
    }

    @Override
    public void saveChunk(int chunkX, int chunkZ, FullChunk chunk) {
        this.saveChunkFuture(chunkX, chunkZ, chunk);
    }

    public CompletableFuture<Void> saveChunkFuture(int chunkX, int chunkZ, FullChunk fullChunk) {
        if (!(fullChunk instanceof LevelDBChunk chunk)) {
            throw new IllegalArgumentException("Only LevelDB chunks are supported");
        }

        chunk.setX(chunkX);
        chunk.setZ(chunkZ);

        if (!chunk.isGenerated()) {
            return CompletableFuture.completedFuture(null);
        }

        long hash = Level.chunkHash(chunkX, chunkZ);
        PendingWriteTicket ticket = this.stagePendingWrite(hash, chunkX, chunkZ, chunk, true);
        try {
            return CompletableFuture.runAsync(() -> {
                this.commitPendingWrite(hash);
                // An earlier queued task may have discarded a failed slot. Absence is not ACK.
                if (ticket.slot().durableSequence < ticket.sequence()) {
                    throw new DBException("Chunk snapshot was not durably committed at " + chunkX + ", " + chunkZ);
                }
            }, this.executor);
        } catch (RejectedExecutionException e) {
            // The caller owns the durability fence. Rejection must never write on its thread.
            return CompletableFuture.failedFuture(e);
        }
    }

    public void saveChunkSync(int chunkX, int chunkZ, FullChunk fullChunk) {
        if (!(fullChunk instanceof LevelDBChunk chunk)) {
            throw new IllegalArgumentException("Only LevelDB chunks are supported");
        }

        chunk.setX(chunkX);
        chunk.setZ(chunkZ);

        if (!chunk.isGenerated()) {
            return;
        }

        // 同步保存也经写槽，避免旧 batch 后落盘。/ Sync saves use the slot to preserve order.
        long hash = Level.chunkHash(chunkX, chunkZ);
        this.stagePendingWrite(hash, chunkX, chunkZ, chunk, true);
        this.commitPendingWrite(hash);
    }

    /**
     * 序列化并替换槽内 batch；{@code keepChunkRef} 控制是否保留区块引用。
     * Serializes and replaces the staged batch; {@code keepChunkRef} controls chunk retention.
     */
    private record PendingWriteTicket(PendingWrite slot, long sequence) {}

    private PendingWriteTicket stagePendingWrite(long hash, int chunkX, int chunkZ, LevelDBChunk chunk, boolean keepChunkRef) {
        long snapshot = chunk.getChanges();
        CapturedBatch captured = this.save0(chunkX, chunkZ, chunk);
        WriteBatch batch = captured.batch();
        PendingWriteTicket[] ticket = new PendingWriteTicket[1];
        this.pendingWrites.compute(hash, (h, pw) -> {
            if (pw == null) {
                pw = new PendingWrite();
            }
            pw.lock.lock();
            try {
                if (pw.batch != null) {
                    closeBatchQuietly(pw.batch, this.getName());
                }
                pw.batch = batch;
                pw.cleanup = captured.cleanup();
                pw.sections = captured.sections();
                pw.sequence++;
                ticket[0] = new PendingWriteTicket(pw, pw.sequence);
                pw.changeSnapshot = snapshot;
                pw.chunkRef = keepChunkRef ? chunk : null;
                pw.retries = 0;
                pw.failure = null;
                // 新批次取代失败批次，重试预算随之重置。/ A new batch supersedes the failed one and resets its budget.
                this.clearPendingWriteFailure(pw);
            } finally {
                pw.lock.unlock();
            }
            return pw;
        });
        this.warnOnPendingWriteBacklog();
        touchShutdownProgress();
        return ticket[0];
    }

    /**
     * 槽位里已有与区块当前版本一致的待写批次(排队中或写入中)。/ A slot holds a queued or writing batch matching the chunk's current version.
     */
    private boolean isPendingWriteCurrent(long hash, LevelDBChunk chunk) {
        PendingWrite pw = this.pendingWrites.get(hash);
        if (pw == null) {
            return false;
        }
        pw.lock.lock();
        try {
            return (pw.batch != null || pw.writing) && pw.chunkRef == chunk && pw.changeSnapshot == chunk.getChanges();
        } finally {
            pw.lock.unlock();
        }
    }

    /**
     * 提交最新槽位；同一屏障内最多重试 {@value MAX_PENDING_WRITE_RETRIES} 次。
     * Commits the latest slot with bounded retries in one barrier.
     */
    private void commitPendingWrite(long hash) {
        // Same order as readChunkOffThread: DB lifetime, per-slot IO, short metadata lock.
        this.dbReadCloseLock.readLock().lock();
        try {
            for (;;) {
                PendingWrite pw = this.pendingWrites.get(hash);
                if (pw == null) return;
                PendingWriteCommit result;
                Throwable failure;
                pw.commitLock.lock();
                pw.lock.lock();
                try {
                    if (this.pendingWrites.get(hash) != pw) continue;
                    result = this.commitPendingWriteLocked(hash, pw);
                    failure = pw.failure;
                } finally {
                    pw.lock.unlock();
                    pw.commitLock.unlock();
                }
                if (result == PendingWriteCommit.RETRY) continue;
                this.removeEmptyPendingWrite(hash, pw);
                if (result == PendingWriteCommit.FAILED) {
                    throw new DBException("Failed to commit chunk at " + Level.getHashX(hash) + ", " + Level.getHashZ(hash), failure);
                }
                if (this.pendingWrites.get(hash) == null) return;
            }
        } finally {
            this.dbReadCloseLock.readLock().unlock();
        }
    }

    /** Bounded lock acquisition for shutdown; it never waits behind native I/O on metadata. */
    private boolean tryCommitPendingWrite(long hash, long lockTimeoutMillis) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(lockTimeoutMillis);
        boolean databaseLocked = false;
        try {
            databaseLocked = this.dbReadCloseLock.readLock().tryLock(lockTimeoutMillis, TimeUnit.MILLISECONDS);
            if (!databaseLocked) return false;
            for (;;) {
                PendingWrite pw = this.pendingWrites.get(hash);
                if (pw == null) return true;
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0 || !pw.commitLock.tryLock(remaining, TimeUnit.NANOSECONDS)) return false;
                PendingWriteCommit result;
                try {
                    remaining = deadline - System.nanoTime();
                    if (remaining <= 0 || !pw.lock.tryLock(remaining, TimeUnit.NANOSECONDS)) return false;
                    try {
                        if (this.pendingWrites.get(hash) != pw) continue;
                        result = this.commitPendingWriteLocked(hash, pw);
                    } finally {
                        pw.lock.unlock();
                    }
                } finally {
                    pw.commitLock.unlock();
                }
                this.removeEmptyPendingWrite(hash, pw);
                if (result == PendingWriteCommit.FAILED) return false;
                if (this.pendingWrites.get(hash) == null) return true;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (databaseLocked) this.dbReadCloseLock.readLock().unlock();
        }
    }

    /**
     * Enter and leave with both locks held. Native read/write happens with metadata UNLOCKED.
     * A newer staged snapshot may replace the slot while the captured batch is being written.
     */
    private PendingWriteCommit commitPendingWriteLocked(long hash, PendingWrite pw) {
        WriteBatch batch = pw.batch;
        if (batch == null) return PendingWriteCommit.COMMITTED;
        EntitySerializer.Cleanup cleanup = pw.cleanup;
        List<LevelDBChunkSection.SaveToken> sections = pw.sections;
        long sequence = pw.sequence;
        long changeSnapshot = pw.changeSnapshot;
        LevelDBChunk chunk = pw.chunkRef;
        pw.batch = null;
        pw.cleanup = null;
        pw.sections = null;
        pw.writing = true;
        Throwable error = null;
        pw.lock.unlock();
        try {
            if (cleanup != null) {
                // The old entity digest is read through an iterator too, see ChunkColumnReader.
                try (ChunkColumnReader reader = ChunkColumnReader.pointReads(this.db)) {
                    cleanup.apply(reader, batch);
                }
            }
            this.db.write(batch);
            // Metadata is unlocked, and ACK never waits for a section writer. A successful
            // older in-flight batch may acknowledge unchanged sections even if superseded.
            if (sections != null) sections.forEach(LevelDBChunkSection.SaveToken::acknowledge);
        } catch (Exception failure) {
            error = failure;
        } finally {
            pw.lock.lock();
            pw.writing = false;
        }
        if (error == null) {
            pw.durableSequence = Math.max(pw.durableSequence, sequence);
            // drain 阶段 watchdog 仅靠此处心跳。/ The drain's only heartbeat for the watchdog.
            touchShutdownProgress();
        }
        if (pw.sequence != sequence) {
            // A newer main-thread snapshot owns the metadata/retry budget now. It will be
            // committed next; never restore an older failed batch over it or clear its changes.
            closeBatchQuietly(batch, this.getName());
            return error == null ? PendingWriteCommit.COMMITTED : PendingWriteCommit.RETRY;
        }
        if (error == null) {
            pw.failure = null;
            this.clearPendingWriteFailure(pw);
            if (chunk != null) chunk.clearChangesIfUnmodified(changeSnapshot);
            closeBatchQuietly(batch, this.getName());
            return PendingWriteCommit.COMMITTED;
        }
        pw.failure = error;
        if (pw.retries < MAX_PENDING_WRITE_RETRIES) {
            pw.retries++;
            pw.batch = batch;
            pw.cleanup = cleanup;
            pw.sections = sections;
            log.warn("Chunk write failed for {} at {}, {} (retry {}/{})", this.getName(),
                    Level.getHashX(hash), Level.getHashZ(hash), pw.retries, MAX_PENDING_WRITE_RETRIES, error);
            return PendingWriteCommit.RETRY;
        }
        if (pw.failed || this.tryReserveFailedWrite(pw)) {
            pw.batch = batch;
            pw.cleanup = cleanup;
            pw.sections = sections;
            log.warn("Chunk write remains pending for {} at {}, {} after {} retries: {}", this.getName(),
                    Level.getHashX(hash), Level.getHashZ(hash), MAX_PENDING_WRITE_RETRIES, error.toString());
        } else {
            closeBatchQuietly(batch, this.getName());
            log.error("Discarding chunk write for {} at {}, {} after {} retries; {} failed writes already retained (limit {}) - this chunk's changes are lost",
                    this.getName(), Level.getHashX(hash), Level.getHashZ(hash), MAX_PENDING_WRITE_RETRIES,
                    this.failedWrites.get(), this.maxRetainedFailedWrites, error);
        }
        return PendingWriteCommit.FAILED;
    }

    /**
     * 原子预留保留额度并标记槽位；超限返回 {@code false}。调用方须持有 {@code pw.lock}。
     * Atomically reserves a retention slot and flags the entry; returns {@code false} at the cap. Requires {@code pw.lock}.
     */
    private boolean tryReserveFailedWrite(PendingWrite pw) {
        if (pw.failed) {
            return true;
        }
        // 先占位再校验，避免多个槽位同时通过检查后一起越过上限。
        // Claim first and validate after, so concurrent slots cannot both pass the check and overshoot the cap.
        if (this.failedWrites.incrementAndGet() > this.maxRetainedFailedWrites) {
            this.failedWrites.decrementAndGet();
            return false;
        }
        pw.failed = true;
        return true;
    }

    /** 清除重试耗尽标记；调用方须持有 {@code pw.lock}。/ Clears the retry-exhausted flag with {@code pw.lock} held. */
    private void clearPendingWriteFailure(PendingWrite pw) {
        if (pw.failed) {
            pw.failed = false;
            this.failedWrites.decrementAndGet();
        }
    }

    private void removeEmptyPendingWrite(long hash, PendingWrite pw) {
        this.pendingWrites.compute(hash, (h, cur) -> {
            if (cur != pw) {
                return cur;
            }
            cur.lock.lock();
            try {
                if (cur.batch != null || cur.writing) {
                    return cur;
                }
                this.clearPendingWriteFailure(cur);
                return null;
            } finally {
                cur.lock.unlock();
            }
        });
    }

    /**
     * 按间隔重投失败槽位，故障恢复后即可落盘。
     * Re-drives failed slots on an interval so they land once the fault clears.
     */
    private void retryFailedWrites() {
        if (this.closed || this.failedWrites.get() <= 0) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now < this.nextFailedWriteRetryAt) {
            return;
        }
        this.nextFailedWriteRetryAt = now + this.failedWriteRetryIntervalMillis;
        for (Entry<Long, PendingWrite> entry : this.pendingWrites.entrySet()) {
            // 免锁筛选：漏选的槽位会在下一轮清扫补上。/ Lock-free filter: a missed slot is picked up next sweep.
            PendingWrite pw = entry.getValue();
            // executor 阻塞时不重复排队，否则恢复后会形成重投风暴。
            // Skip slots already queued, or a blocked executor turns recovery into a re-drive storm.
            if (pw.failed && pw.retryQueued.compareAndSet(false, true)) {
                this.enqueueRetry(entry.getKey(), pw);
            }
        }
    }

    private void enqueueRetry(long hash, PendingWrite pw) {
        Runnable retry = () -> {
            // 先释放排队名额，任务执行期间可再接受一次清扫排队。
            // Release the queue slot first, so one further sweep may queue while this runs.
            pw.retryQueued.set(false);
            try {
                this.commitPendingWrite(hash);
            } catch (DBException ignored) {
                // 失败已记录；batch 留待下一轮清扫。/ Failure logged; the batch waits for the next sweep.
            }
        };
        try {
            this.executor.execute(retry);
        } catch (RejectedExecutionException e) {
            // Shutdown/rejection leaves the slot for the explicit shutdown drain.
            pw.retryQueued.set(false);
        }
    }

    private void enqueueCommit(long hash) {
        Runnable commit = () -> {
            try {
                this.commitPendingWrite(hash);
            } catch (DBException ignored) {
                // 失败已记录；batch 留待重试。/ Failure logged; batch remains pending.
            }
        };
        try {
            this.executor.execute(commit);
        } catch (RejectedExecutionException e) {
            // No caller-thread native I/O; explicit shutdown drain owns remaining slots.
        }
    }

    private static void closeBatchQuietly(WriteBatch batch, String levelName) {
        try {
            batch.close();
        } catch (IOException e) {
            log.error("Failed to close WriteBatch for {}", levelName, e);
        }
    }

    private void warnOnPendingWriteBacklog() {
        Server server = Server.getInstance();
        if (server == null) {
            return;
        }
        int size = this.getActivePendingWriteCount();
        int max = server.maxPendingChunkWrites;
        if (size >= max) {
            if (!this.pendingWriteBacklogWarned) {
                this.pendingWriteBacklogWarned = true;
                log.warn("Pending chunk writes for {} reached {} (limit {}); chunk unloading will pause until the backlog drains", this.getName(), size, max);
            }
        } else if (this.pendingWriteBacklogWarned && size <= max / 2) {
            this.pendingWriteBacklogWarned = false;
        }
    }

    /**
     * 仍可推进的挂起写数；失败槽位由重试清扫驱动，不参与背压。
     * Pending writes that can still progress; failed slots are driven by the retry sweep and stay out of backpressure.
     */
    private int getActivePendingWriteCount() {
        return Math.max(0, this.pendingWrites.size() - this.failedWrites.get());
    }

    /** 挂起的区块写数（含失败槽位）。/ Number of pending chunk writes, failed slots included. */
    public int getPendingWriteCount() {
        return this.pendingWrites.size();
    }

    /** 重试耗尽、等待清扫重投的槽位数。/ Retry-exhausted slots awaiting the retry sweep. */
    public int getFailedWriteCount() {
        return this.failedWrites.get();
    }

    @Override
    public boolean isChunkSaveBacklogged() {
        Server server = Server.getInstance();
        return server != null && this.getActivePendingWriteCount() >= server.maxPendingChunkWrites;
    }

    private static void touchShutdownProgress() {
        Server server = Server.getInstance();
        if (server != null) {
            server.touchShutdownProgress();
        }
    }

    private record CapturedBatch(WriteBatch batch, EntitySerializer.Cleanup cleanup,
                                 List<LevelDBChunkSection.SaveToken> sections) {}

    private static void loadStructureState(DB db, LevelDBChunk chunk, int dimension) {
        byte[] data = db.get(LevelDBKey.NUKKIT_STRUCTURE_STATE.getKey(chunk.getX(), chunk.getZ(), dimension));
        try {
            chunk.loadStructureState(data == null ? new CompoundTag() : NBTIO.read(data, ByteOrder.LITTLE_ENDIAN));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read structure state for " + chunk.getX() + ", " + chunk.getZ(), e);
        }
    }

    private CapturedBatch save0(int chunkX, int chunkZ, LevelDBChunk chunk) {
        chunk.prepareStorageSave();
        byte[] structures;
        try {
            structures = NBTIO.write(chunk.saveStructureState(), ByteOrder.LITTLE_ENDIAN);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot save structure state for " + chunkX + ", " + chunkZ, e);
        }
        WriteBatch writeBatch = this.db.createWriteBatch();
        writeBatch.put(LevelDBKey.NUKKIT_STRUCTURE_STATE.getKey(chunkX, chunkZ, this.level.getDimensionData().getDimensionId()), structures);
        List<LevelDBChunkSection.SaveToken> sections = new ArrayList<>();

        if (chunk.isSubChunksDirty()) {
            ChunkSerializers.serializeChunk(writeBatch, chunk, CURRENT_LEVEL_CHUNK_VERSION, sections::add);
        }

        if (chunk.isHeightmapOrBiomesDirty()) {
            if (chunk.has3dBiomes()) {
                Data3dSerializer.serialize(writeBatch, chunk);
            } else {
                Data2dSerializer.serialize(writeBatch, chunk);
            }
        }

        writeBatch.put(LevelDBKey.VERSION.getKey(chunkX, chunkZ, this.level.getDimension()), CHUNK_VERSION_SAVE_DATA);
        writeBatch.put(LevelDBKey.VERSION_OLD.getKey(chunkX, chunkZ, this.level.getDimension()), LEGACY_CHUNK_VERSION_SAVE_DATA);
        // 标志仍在=未完成重算，写 0 保持下次加载重试；扫描完成后由 Level 置标志+setChanged 触发落盘 1
        // A still-set flag writes 0 so the next load retries; once the scan completes Level clears the
        // flag and marks the chunk changed, persisting 1
        writeBatch.put(LevelDBKey.NUKKIT_CONN_FIX_DONE.getKey(chunkX, chunkZ, this.level.getDimensionData().getDimensionId()),
                chunk.isNeedsLegacyConnectionFix() ? CONN_FIX_PENDING : CONN_FIX_DONE);
        // 地形混合标记描述区块的生成历史，保存已有区块时保留原记录。
        // Blending records describe terrain generation history and survive saves of existing chunks.
        if (!chunk.shouldPreserveTerrainBlending()) {
            writeBatch.put(LevelDBKey.GENERATED_PRE_CAVES_AND_CLIFFS_BLENDING.getKey(chunkX, chunkZ, this.level.getDimension()), GENERATED_PRE_CAVES_AND_CLIFFS_BLENDING_SAVE_DATA);
            writeBatch.put(LevelDBKey.BLENDING_DATA.getKey(chunkX, chunkZ, this.level.getDimension()), BLENDING_DATA_SAVE_DATA);
        }
        writeBatch.put(FINALIZATION_STATE_ENCODING_KEY, FINALIZATION_STATE_ENCODING_BEDROCK);
        writeBatch.put(STATE_FINALIZATION.getKey(chunkX, chunkZ, this.level.getDimensionData().getDimensionId()), serializeFinalizationState(chunk.getState()));

        BlockEntitySerializer.saveBlockEntities(writeBatch, chunk);
        EntitySerializer.Cleanup entityCleanup = EntitySerializer.snapshotEntities(writeBatch, chunk);

        Collection<BlockUpdateEntry> blockUpdateEntries = null;
        // TODO randomBlockUpdate
        //Collection<BlockUpdateEntry> randomBlockUpdateEntries = null;
        long currentTick = 0;

        LevelProvider provider;
        if ((provider = chunk.getProvider()) != null) {
            Level level = provider.getLevel();
            currentTick = level.getCurrentTick();
            //dirty?
            blockUpdateEntries = level.getPendingBlockUpdates(chunk);
            //randomBlockUpdateEntries = level.getPendingRandomBlockUpdates(chunk);
        }

        byte[] pendingScheduledTicksKey = PENDING_TICKS.getKey(chunkX, chunkZ, this.level.getDimension());
        List<BaseFullChunk.PendingBlockUpdate> deferredBlockUpdates = chunk.getDeferredBlockUpdates();
        if ((blockUpdateEntries != null && !blockUpdateEntries.isEmpty())
                || (deferredBlockUpdates != null && !deferredBlockUpdates.isEmpty())) {
            NbtMap ticks = saveBlockTickingQueue(blockUpdateEntries, deferredBlockUpdates, currentTick);
            if (ticks != null) {
                ByteBuf byteBuf = PooledByteBufAllocator.DEFAULT.heapBuffer();
                try {
                    try (NBTOutputStream outputStream = NbtUtils.createWriterLE(new ByteBufOutputStream(byteBuf))) {
                        outputStream.writeTag(ticks);
                    }
                    writeBatch.put(pendingScheduledTicksKey, Utils.convertByteBuf2Array(byteBuf));
                } catch (IOException e) {
                    throw new RuntimeException(e);
                } finally {
                    byteBuf.release();
                }
            } else {
                writeBatch.delete(pendingScheduledTicksKey);
            }
        } else {
            writeBatch.delete(pendingScheduledTicksKey);
        }

       /* byte[] pendingRandomTicksKey = RANDOM_TICKS.getKey(chunkX, chunkZ);
        if (randomBlockUpdateEntries != null && !randomBlockUpdateEntries.isEmpty()) {
            CompoundTag ticks = saveBlockTickingQueue(randomBlockUpdateEntries, currentTick);
            if (ticks != null) {
                try {
                    writeBatch.put(pendingRandomTicksKey, NBTIO.write(ticks, ByteOrder.LITTLE_ENDIAN));
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            } else {
                writeBatch.delete(pendingRandomTicksKey);
            }
        } else {
            writeBatch.delete(pendingRandomTicksKey);
        }*/

        writeBatch.delete(DATA_2D_LEGACY.getKey(chunkX, chunkZ, this.level.getDimension()));
        writeBatch.delete(LEGACY_TERRAIN.getKey(chunkX, chunkZ, this.level.getDimension()));

        return new CapturedBatch(writeBatch, entityCleanup, List.copyOf(sections));
    }

    @Override
    public void saveChunks() {
        for (long hash : this.getLoadedChunkHashes()) {
            this.saveCurrentChunk(hash, (LevelDBChunk) this.chunks.get(hash), true);
        }
    }

    @Override
    public void unloadChunks() {
        this.unloadChunksUnsafe(false);
    }

    private void unloadChunksUnsafe(boolean wait) {
        int failedCaptures = 0;
        for (long hash : this.getLoadedChunkHashes()) {
            LevelDBChunk chunk = (LevelDBChunk) this.chunks.get(hash);
            if (chunk == null) {
                continue;
            }
            chunk.writeLock().lock();
            try {
                if (this.chunks.get(hash) != chunk) continue;
                if (wait && !this.stageOnClose(hash, chunk)) failedCaptures++;
                chunk.unload(!wait && level.isSaveOnUnloadEnabled(), false);
                this.removeChunk(hash, chunk);
            } finally {
                chunk.writeLock().unlock();
            }
        }
        if (failedCaptures != 0) {
            log.error("Close could not capture {} dirty chunks for: {}; latest revisions were not saved",
                    failedCaptures, this.getName());
        }
    }

    private boolean stageOnClose(long hash, LevelDBChunk chunk) {
        if (!chunk.isGenerated() || !chunk.hasChanged() || this.isPendingWriteCurrent(hash, chunk)) {
            return true;
        }
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                this.stagePendingWrite(hash, chunk.getX(), chunk.getZ(), chunk, true);
                break;
            } catch (Exception failure) {
                if (attempt == 2) {
                    log.error("Unsaved chunk {}, {} after {} close capture attempts for: {}",
                            chunk.getX(), chunk.getZ(), attempt, this.getName(), failure);
                    return false;
                }
                log.warn("Retrying close capture for chunk {}, {} in: {}",
                        chunk.getX(), chunk.getZ(), this.getName(), failure);
            }
        }
        // 提交被拒时，关闭前的最终清扫仍会处理已暂存的写入。
        // A rejected submission leaves the staged slot for the final close sweep.
        try {
            this.executor.execute(() -> this.commitPendingWrite(hash));
        } catch (RejectedExecutionException e) {
            log.error("Failed to enqueue chunk {}, {} during close for: {}", chunk.getX(), chunk.getZ(), this.getName(), e);
        }
        return true;
    }

    @Override
    public BaseFullChunk getChunk(int chunkX, int chunkZ) {
        return this.getChunk(chunkX, chunkZ, false);
    }

    @Override
    public BaseFullChunk getChunk(int chunkX, int chunkZ, boolean create) {
        long index = Level.chunkHash(chunkX, chunkZ);
        BaseFullChunk chunk = this.chunks.get(index);
        if (chunk == null) {
            chunk = this.readOrCreateChunk(chunkX, chunkZ, create);
        }
        return chunk;
    }

    @Override
    public boolean isOffThreadChunkReadSupported() {
        return !this.closed && this.level != null;
    }

    @Override
    public BaseFullChunk readChunkOffThread(int chunkX, int chunkZ) {
        // 读锁允许并发读，并与 DB 关闭互斥。/ Read lock permits concurrent reads and excludes DB close.
        this.dbReadCloseLock.readLock().lock();
        try {
            // 持锁后复检关闭状态。/ Recheck closed state under the lock.
            if (this.closed) {
                return null;
            }
            // 固定本次解码的 level 引用。/ Snapshot level for this decode.
            Level levelSnapshot = this.level;
            if (levelSnapshot == null) {
                return null;
            }
            // 读取前提交挂起写。/ Commit pending data before reading.
            this.commitPendingWrite(Level.chunkHash(chunkX, chunkZ));
            // 仅解码；缓存挂载与 ticking 留给主线程。/ Decode only; mount and ticking stay on the main thread.
            return this.readChunkDeferred(chunkX, chunkZ, levelSnapshot);
        } finally {
            this.dbReadCloseLock.readLock().unlock();
        }
    }

    @Override
    public int peekTerrainVersion(int chunkX, int chunkZ) {
        this.dbReadCloseLock.readLock().lock();
        try {
            Level levelSnapshot = this.level;
            if (this.closed || levelSnapshot == null) {
                return -1;
            }
            this.commitPendingWrite(Level.chunkHash(chunkX, chunkZ));
            int dimension = levelSnapshot.getDimensionData().getDimensionId();
            // 区块总有版本键，缺失即不存在。/ Every chunk has a version key, so its absence means no chunk.
            try (ChunkColumnReader db = ChunkColumnReader.pointReads(this.db)) {
                if (db.get(VERSION.getKey(chunkX, chunkZ, dimension)) == null
                        && db.get(VERSION_OLD.getKey(chunkX, chunkZ, dimension)) == null) {
                    return -1;
                }
                byte[] data = db.get(NUKKIT_STRUCTURE_STATE.getKey(chunkX, chunkZ, dimension));
                return data == null ? 0 : NBTIO.read(data, ByteOrder.LITTLE_ENDIAN).getInt("Terrain");
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read structure state for " + chunkX + ", " + chunkZ, e);
        } finally {
            this.dbReadCloseLock.readLock().unlock();
        }
    }

    /**
     * 异步解码；ticking 延迟到 {@link BaseFullChunk#initChunk()}。
     * Async decode with ticking deferred to {@link BaseFullChunk#initChunk()}.
     */
    @Nullable
    private LevelDBChunk readChunkDeferred(int chunkX, int chunkZ, Level levelSnapshot) {
        // Same column read as readChunk: no point lookups for LevelDB to charge seeks to.
        try (ChunkColumnReader db = ChunkColumnReader.column(this.db, chunkX, chunkZ, levelSnapshot.getDimensionData().getDimensionId())) {
            return this.readChunkDeferred(db, chunkX, chunkZ, levelSnapshot);
        }
    }

    @Nullable
    private LevelDBChunk readChunkDeferred(DB db, int chunkX, int chunkZ, Level levelSnapshot) {
        byte[] versionData = db.get(VERSION.getKey(chunkX, chunkZ, levelSnapshot.getDimensionData().getDimensionId()));
        if (versionData == null || versionData.length != 1) {
            versionData = db.get(VERSION_OLD.getKey(chunkX, chunkZ, levelSnapshot.getDimensionData().getDimensionId()));
            if (versionData == null || versionData.length != 1) {
                return null;
            }
        }

        ChunkBuilder chunkBuilder = new ChunkBuilder(chunkX, chunkZ, this);

        byte[] finalized = db.get(STATE_FINALIZATION.getKey(chunkX, chunkZ, levelSnapshot.getDimensionData().getDimensionId()));
        chunkBuilder.state(deserializeFinalizationState(finalized));
        this.applyConnectionFixMarker(db, chunkX, chunkZ, levelSnapshot.getDimensionData().getDimensionId(), chunkBuilder);

        byte chunkVersion = versionData[0];

        if (chunkVersion < 7) {
            chunkBuilder.dirty();
        }

        ChunkSerializers.deserializeChunk(db, chunkBuilder, chunkVersion);

        Data3dSerializer.deserialize(db, chunkBuilder);
        if (!chunkBuilder.hasBiome3d()) {
            Data2dSerializer.deserialize(db, chunkBuilder);
        }

        BlockEntitySerializer.loadBlockEntities(db, chunkBuilder);
        EntitySerializer.loadEntities(db, chunkBuilder);

        // 解析 ticking，由主线程挂载时调度。/ Parse ticking; schedule it during main-thread mount.
        List<BaseFullChunk.PendingBlockUpdate> tickingSink = new ArrayList<>();
        byte[] tickingData = db.get(PENDING_TICKS.getKey(chunkX, chunkZ, levelSnapshot.getDimension()));
        if (tickingData != null && tickingData.length != 0) {
            this.loadBlockTickingQueueDeferred(tickingData, false, tickingSink);
        }
        byte[] randomTickingData = db.get(RANDOM_TICKS.getKey(chunkX, chunkZ, levelSnapshot.getDimension()));
        if (randomTickingData != null && randomTickingData.length != 0) {
            this.loadBlockTickingQueueDeferred(randomTickingData, true, tickingSink);
        }
        if (!tickingSink.isEmpty()) {
            List<BaseFullChunk.PendingBlockUpdate> sinkCopy = tickingSink;
            chunkBuilder.dataLoader((chunk, provider) -> chunk.setPendingBlockUpdates(sinkCopy));
        }

        LevelDBChunk chunk = chunkBuilder.build();
        loadStructureState(db, chunk, levelSnapshot.getDimensionData().getDimensionId());
        chunk.preserveTerrainBlending();

        if (chunkVersion <= 2) {
            chunk.setHeightmapOrBiomesDirty();
        }

        return chunk;
    }

    @Override
    public synchronized BaseFullChunk putChunkIfAbsent(int chunkX, int chunkZ, BaseFullChunk chunk) {
        if (!(chunk instanceof LevelDBChunk)) {
            throw new IllegalArgumentException("Only LevelDB chunks are supported");
        }
        long index = Level.chunkHash(chunkX, chunkZ);
        BaseFullChunk existing = this.chunks.get(index);
        if (existing != null) {
            return existing;
        }
        chunk.setProvider(this);
        chunk.setPosition(chunkX, chunkZ);
        this.publishChunk(index, chunk);
        return null;
    }

    @Override
    public LevelDBChunk getEmptyChunk(int chunkX, int chunkZ) {
        return LevelDBChunk.getEmptyChunk(chunkX, chunkZ, this);
    }

    public DB getDatabase() {
        return db;
    }

    /**
     * 读取世界级键的原始值；读锁与 DB 关闭互斥，关闭后抛 {@link DBException}。
     * <p>
     * Reads a world-level key under the lock that excludes DB close; throws {@link DBException} when closed.
     */
    @Nullable
    public byte[] readWorldKey(byte[] key) {
        this.dbReadCloseLock.readLock().lock();
        try {
            if (this.closed) {
                throw new DBException("LevelDB is closed for: " + this.getName());
            }
            return this.db.get(key);
        } finally {
            this.dbReadCloseLock.readLock().unlock();
        }
    }

    /**
     * 写入世界级键；读锁与 DB 关闭互斥，关闭后抛 {@link DBException}。
     * <p>
     * Writes a world-level key under the lock that excludes DB close; throws {@link DBException} when closed.
     */
    public void writeWorldKey(byte[] key, byte[] value) {
        this.dbReadCloseLock.readLock().lock();
        try {
            if (this.closed) {
                throw new DBException("LevelDB is closed for: " + this.getName());
            }
            this.db.put(key, value);
        } finally {
            this.dbReadCloseLock.readLock().unlock();
        }
    }

    @Override
    public void setChunk(int chunkX, int chunkZ, FullChunk chunk) {
        if (!(chunk instanceof LevelDBChunk)) throw new IllegalArgumentException("Only LevelDB chunks are supported");
        chunk.setProvider(this);
        chunk.setPosition(chunkX, chunkZ);
        long index = Level.chunkHash(chunkX, chunkZ);

        for (;;) {
            LevelDBChunk previous = (LevelDBChunk) this.chunks.get(index);
            if (previous == null) {
                if (this.putChunkIfAbsent(chunkX, chunkZ, (LevelDBChunk) chunk) == null) return;
                continue;
            }

            previous.writeLock().lock();
            try {
                if (this.chunks.get(index) != previous) continue;
                if (previous == chunk) return;
                this.saveDetachedChunk(index, previous);
                this.publishChunk(index, (LevelDBChunk) chunk);
            } finally {
                previous.writeLock().unlock();
            }
            previous.unload(false, false);
            return;
        }
    }

    @SuppressWarnings("unused")
    public static LevelDBChunkSection createChunkSection(int chunkY) {
        return new LevelDBChunkSection(chunkY);
    }

    private boolean chunkExists(int chunkX, int chunkZ) {
        // 检查前提交挂起写。/ Commit pending data before checking.
        this.commitPendingWrite(Level.chunkHash(chunkX, chunkZ));
        byte[] data = this.db.get(VERSION.getKey(chunkX, chunkZ, this.level.getDimension()));
        if (data == null || data.length == 0) {
            data = this.db.get(VERSION_OLD.getKey(chunkX, chunkZ, this.level.getDimension()));
        }
        return data != null && data.length != 0;
    }

    @Override
    public boolean isChunkGenerated(int chunkX, int chunkZ) {
        BaseFullChunk chunk = this.getChunk(chunkX, chunkZ);
        return chunk != null && chunk.isGenerated();
    }

    @Override
    public boolean isChunkPopulated(int chunkX, int chunkZ) {
        BaseFullChunk chunk = this.getChunk(chunkX, chunkZ);
        return chunk != null && chunk.isPopulated();
    }

    private synchronized LevelDBChunk readOrCreateChunk(int chunkX, int chunkZ, boolean create) {
        if (this.closed) {
            return null;
        }
        // 读取前提交挂起写。/ Commit pending data before reading.
        this.commitPendingWrite(Level.chunkHash(chunkX, chunkZ));
        // 锁内复查：loadChunk 的 containsKey 预检在锁外，并发加载同坐标时这里返回既有实例，
        // 避免产生双实例后 put 覆盖先装载者的修改
        // Re-check under the lock: loadChunk's containsKey pre-check is outside it, so a
        // concurrent load of the same coordinate returns the existing instance instead of
        // creating a second one whose put overwrites the first loader's changes
        LevelDBChunk existing = (LevelDBChunk) this.chunks.get(Level.chunkHash(chunkX, chunkZ));
        if (existing != null) {
            return existing;
        }
        LevelDBChunk chunk = null;
        try {
            chunk = this.readChunk(chunkX, chunkZ);
        } catch (Exception ex) {
            Server.getInstance().getLogger().error("Failed to read chunk " + chunkX + ", " + chunkZ, ex);
        }

        if (chunk == null && create) {
            chunk = this.getEmptyChunk(chunkX, chunkZ);
        } else if (chunk == null) {
            return null;
        }

        this.publishChunk(Level.chunkHash(chunkX, chunkZ), chunk);
        return chunk;
    }

    @Override
    public synchronized void close() {
        if (this.closed) {
            return;
        }

        try {
            if (this.autoCompactionTask != null) {
                this.autoCompactionTask.cancel();
                this.autoCompactionTask = null;
            }

            gcLock.lock();

            try {
                this.unloadChunksUnsafe(true);
            } catch (Exception e) {
                log.error("Error unloading chunks during close for: {}", this.getName(), e);
            }
            this.closed = true;
            this.level = null;
            this.executor.shutdown();
            boolean drained = false;
            try {
                // 轮询本身不算进度:心跳只来自 executor 的每次落盘,否则 executor 真死会被误判为健康。
                // Polling is not progress: the heartbeat comes only from executor commits, or a dead executor looks healthy.
                long drainDeadline = System.currentTimeMillis() + this.closeDrainTimeoutMillis;
                // 首条 5 秒内即出,避免序列化后紧接着又一段静默。/ First line lands within 5s to avoid another silent gap after serialization.
                long lastDrainLog = System.currentTimeMillis() - 25000;
                while (!(drained = this.executor.awaitTermination(Math.max(1L,
                        Math.min(5000L, drainDeadline - System.currentTimeMillis())), TimeUnit.MILLISECONDS))) {
                    if (System.currentTimeMillis() >= drainDeadline) {
                        break;
                    }
                    if (System.currentTimeMillis() - lastDrainLog >= 30000) {
                        lastDrainLog = System.currentTimeMillis();
                        // 传 String[] 走 varargs 重载;三个散参 String 会被 (String,String,String) 重载
                        // 当作 onlyPrefix 吞掉,导致输出键名而非翻译
                        // Pass a String[] for the varargs overload; three loose Strings hit the
                        // (String,String,String) overload, which treats the count as onlyPrefix
                        // and prints the raw key instead of the translation
                        Server server = Server.getInstance();
                        var language = server == null ? null : server.getLanguage();
                        if (language != null) {
                            log.info(language.translateString("nukkit.shutdown.waitingWrites",
                                    new String[]{this.getName(), String.valueOf(this.pendingWrites.size())}));
                        } else {
                            log.info("Waiting for {} pending chunk writes for {}", this.pendingWrites.size(), this.getName());
                        }
                    }
                }
                if (!drained) {
                    log.warn("LevelDB executor did not terminate in time, forcing shutdown for: {}", this.getName());
                    java.util.List<Runnable> droppedTasks = this.executor.shutdownNow();
                    if (!droppedTasks.isEmpty()) {
                        log.warn("Dropped {} pending tasks during forced shutdown", droppedTasks.size());
                    }
                    if (!this.executor.awaitTermination(5, TimeUnit.SECONDS)) {
                        log.error("LevelDB executor did not terminate even after forced shutdown for: {}", this.getName());
                    }
                }
            } catch (InterruptedException e) {
                this.executor.shutdownNow();
            }
            // A level.dat write dropped by a forced shutdown (or never queued) still lands.
            this.writePendingLevelDat(false);
            // 限时抢救残留 batch；持续故障时每槽写入可能耗时数秒，故两条路径共用同一预算。
            // Flush leftover batches within a budget; a sustained fault costs seconds per slot, so both paths share it.
            long deadline = System.currentTimeMillis() + this.closeSweepBudgetMillis;
            if (drained) {
                int abandoned = 0;
                for (Long hash : new ArrayList<>(this.pendingWrites.keySet())) {
                    if (System.currentTimeMillis() >= deadline) {
                        abandoned++;
                        continue;
                    }
                    // 单个槽位失败不得中断其余槽位的排空。/ One failing slot must not abort the remaining flushes.
                    try {
                        this.commitPendingWrite(hash);
                        touchShutdownProgress();
                    } catch (DBException e) {
                        log.error("Failed to flush pending chunk write at {}, {} during close for: {}",
                                Level.getHashX(hash), Level.getHashZ(hash), this.getName(), e);
                    }
                }
                if (abandoned > 0) {
                    log.warn("Close-time flush budget of {} ms exhausted for: {}; {} pending chunk writes abandoned",
                            this.closeSweepBudgetMillis, this.getName(), abandoned);
                }
            } else if (!this.pendingWrites.isEmpty()) {
                log.warn("Executor drain timed out with {} pending chunk writes for: {}; attempting bounded inline flush", this.pendingWrites.size(), this.getName());
                int abandoned = 0;
                for (Long hash : new ArrayList<>(this.pendingWrites.keySet())) {
                    if (System.currentTimeMillis() >= deadline
                            || !this.tryCommitPendingWrite(hash, this.closeSweepLockTimeoutMillis)) {
                        abandoned++;
                    } else {
                        touchShutdownProgress();
                    }
                }
                if (abandoned > 0) {
                    log.warn("{} pending chunk writes abandoned during close for: {}", abandoned, this.getName());
                }
            }
        } finally {
            // daemon 串行等待读取并关闭 DB；当前线程仅限时等待。
            // A daemon excludes readers and closes DB; this thread waits with a timeout.
            CompletableFuture<Void> databaseClose = this.startDatabaseClose();
            try {
                if (!this.deferNativeCloseWait) {
                    databaseClose.get(this.databaseCloseTimeoutMillis, TimeUnit.MILLISECONDS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("Interrupted while waiting for database close for: {}; cleanup will continue in background", this.getName());
            } catch (TimeoutException e) {
                log.warn("Database close did not finish in time for: {}; cleanup will continue in background", this.getName());
            } catch (ExecutionException e) {
                log.error("Unexpected error closing database: {}", this.getName(), e.getCause());
            } finally {
                this.gcLock.unlock();
            }
        }
    }

    private CompletableFuture<Void> startDatabaseClose() {
        CompletableFuture<Void> completion = this.databaseClosed;
        if (!this.databaseCloseStarted.compareAndSet(false, true)) return completion;
        Thread cleanup = new Thread(() -> {
            this.dbReadCloseLock.writeLock().lock();
            try {
                this.closeDatabase();
                completion.complete(null);
            } catch (Throwable t) {
                completion.completeExceptionally(t);
            } finally {
                this.dbReadCloseLock.writeLock().unlock();
            }
        }, "LevelDB close for " + this.getName());
        cleanup.setDaemon(true);
        cleanup.start();
        return completion;
    }

    private void closeDatabase() throws IOException {
        this.db.close();
    }

    @Override
    public String getPath() {
        return path;
    }

    @Override
    public String getGenerator() {
        String name = this.levelData.getString("generatorName");
        return name.isBlank() && levelData.getInt("Generator") == Generator.TYPE_FLAT ? "flat" : name;
    }

    public Server getServer() {
        return this.level.getServer();
    }

    @Override
    public Level getLevel() {
        return level;
    }

    @Override
    public String getName() {
        return this.levelData.getString("LevelName");
    }

    @Override
    public boolean isRaining() {
        return this.levelData.getFloat("rainLevel") > 0;
    }

    @Override
    public void setRaining(boolean raining) {
        this.levelData.putFloat("rainLevel", raining ? 1.0f : 0);
    }

    @Override
    public int getRainTime() {
        return this.levelData.getInt("rainTime");
    }

    @Override
    public void setRainTime(int rainTime) {
        this.levelData.putInt("rainTime", rainTime);
    }

    @Override
    public boolean isThundering() {
        return this.levelData.getFloat("lightningLevel") > 0;
    }

    @Override
    public void setThundering(boolean thundering) {
        this.levelData.putFloat("lightningLevel", thundering ? 1.0f : 0);
    }

    @Override
    public int getThunderTime() {
        return this.levelData.getInt("lightningTime");
    }

    @Override
    public void setThunderTime(int thunderTime) {
        this.levelData.putInt("lightningTime", thunderTime);
    }

    @Override
    public long getCurrentTick() {
        return this.levelData.getLong("currentTick");
    }

    @Override
    public void setCurrentTick(long currentTick) {
        this.levelData.putLong("currentTick", currentTick);
    }

    @Override
    public long getTime() {
        return this.levelData.getLong("Time");
    }

    @Override
    public void setTime(long value) {
        this.levelData.putLong("Time", value);
    }

    @Override
    public long getSeed() {
        if (this.cachedSeed == null) {
            this.cachedSeed = this.levelData.getLong("RandomSeed");
        }
        return this.cachedSeed;
    }

    @Override
    public void setSeed(long value) {
        this.cachedSeed = null;
        this.levelData.putLong("RandomSeed", value);
    }

    @Override
    public Vector3 getSpawn() {
        if (this.spawn == null) {
            this.spawn = new Vector3(this.levelData.getInt("SpawnX"), this.levelData.getInt("SpawnY"), this.levelData.getInt("SpawnZ"));
        }
        return this.spawn;
    }

    @Override
    public void setSpawn(Vector3 pos) {
        this.levelData.putInt("SpawnX", pos.getFloorX());
        this.levelData.putInt("SpawnY", pos.getFloorY());
        this.levelData.putInt("SpawnZ", pos.getFloorZ());
        this.spawn = pos;
    }

    @Override
    public GameRules getGamerules() {
        GameRules rules = GameRules.getDefault();
        rules.readBedrockNBT(this.levelData);
        return rules;
    }

    public void setLevelData(CompoundTag levelData, GameRules gameRules) {
        this.levelData = levelData;

        this.setGameRules(gameRules);
    }

    @Override
    public void setGameRules(GameRules rules) {
        rules.writeBedrockNBT(this.levelData);
    }

    private int lastPosition = 0;

    @Override
    public void doGarbageCollection() {
        //leveldb不需要回收regions
        this.retryFailedWrites();
    }

    @Override
    public void doGarbageCollection(long time) {
        this.retryFailedWrites();
    }

    public CompoundTag getLevelData() {
        return levelData;
    }

    @Override
    public void updateLevelName(String name) {
        if (!this.getName().equals(name)) {
            this.levelData.putString("LevelName", name);
        }
    }

    @Override
    public int getMaximumLayer() {
        return 1;
    }

    @Override
    public int getMinBlockY() {
        Level levelTemp = this.level;
        return (levelTemp == null ? DimensionData.LEGACY_DIMENSION : levelTemp.getDimensionData()).getMinHeight();
    }

    @Override
    public int getMaxBlockY() {
        Level levelTemp = this.level;
        return (levelTemp == null ? DimensionData.LEGACY_DIMENSION : levelTemp.getDimensionData()).getMaxHeight();
    }

    protected static BlockVector3 deserializeExtraDataKey(int chunkVersion, int key) {
        return chunkVersion >= 3 ? new BlockVector3((key >> 12) & 0xf, key & 0xff, (key >> 8) & 0xf)
                // pre-1.0, 7 bits were used because the build height limit was lower
                : new BlockVector3((key >> 11) & 0xf, key & 0x7f, (key >> 7) & 0xf);
    }

    protected StateBlockStorage[] deserializeLegacyExtraData(int chunkX, int chunkZ, int chunkVersion) {
        byte[] extraRawData = this.db.get(BLOCK_EXTRA_DATA.getKey(chunkX, chunkZ, this.level.getDimension()));
        if (extraRawData == null || extraRawData.length == 0) {
            return null;
        }

        StateBlockStorage[] extraDataLayers = new StateBlockStorage[16];
        BinaryStream stream = new BinaryStream(extraRawData);
        int count = stream.getLInt();
        for (int i = 0; i < count; i++) {
            int posKey = stream.getLInt();
            int fullBlock = stream.getLShort();

            int blockId = fullBlock & 0xff;
            int blockData = (fullBlock >> 8) & 0xf;

            BlockVector3 pos = deserializeExtraDataKey(chunkVersion, posKey);
            int chunkY = pos.y >> 4;
            StateBlockStorage storage = extraDataLayers[chunkY];
            if (storage == null) {
                storage = new StateBlockStorage();
                extraDataLayers[chunkY] = storage;
            }
            storage.set(pos.x, pos.y & 0xF, pos.z, (blockId << Block.DATA_BITS) | blockData);
        }
        return extraDataLayers;
    }

    protected void loadBlockTickingQueue(byte[] data, boolean tickingQueueTypeIsRandom) {
        for (ParsedTickingEntry entry : parseBlockTickingQueue(data)) {
            // 随机刻调度保持禁用。/ Random-tick scheduling remains disabled.
            if (tickingQueueTypeIsRandom) {
                continue;
            }
            entry.applyNow(this.level);
        }
    }

    /**
     * 解析延迟 ticking，由 {@link BaseFullChunk#initChunk()} 回放。
     * Parses deferred ticking for replay by {@link BaseFullChunk#initChunk()}.
     */
    protected void loadBlockTickingQueueDeferred(byte[] data, boolean tickingQueueTypeIsRandom, List<BaseFullChunk.PendingBlockUpdate> sink) {
        if (tickingQueueTypeIsRandom) {
            return;
        }
        for (ParsedTickingEntry entry : parseBlockTickingQueue(data)) {
            BaseFullChunk.PendingBlockUpdate pending = entry.toPending();
            if (pending != null) {
                sink.add(pending);
            }
        }
    }

    /**
     * 仅解析 ticking NBT，不修改 Level。/ Parses ticking NBT without mutating Level.
     */
    private List<ParsedTickingEntry> parseBlockTickingQueue(byte[] data) {
        NbtMap ticks;
        try (NBTInputStream reader = NbtUtils.createReaderLE(new ByteBufInputStream(Unpooled.wrappedBuffer(data)))) {
            ticks = (NbtMap) reader.readTag();
        } catch (IOException e) {
            throw new ChunkException("Corrupted block ticking data", e);
        }

        int currentTick = ticks.getInt("currentTick");
        List<ParsedTickingEntry> entries = new ArrayList<>();
        for (NbtMap nbtMap : ticks.getList("tickList", NbtType.COMPOUND)) {
            Block block = null;

            NbtMap state = nbtMap.getCompound("blockState");
            //noinspection ResultOfMethodCallIgnored
            state.hashCode();
            if (state.containsKey("name")) {
                BlockStateSnapshot blockState = BlockStateMapping.get().getStateUnsafe(state);
                if (blockState == null) {
                    NbtMap updatedState = BlockStateMapping.get().updateVanillaState(state);
                    blockState = BlockStateMapping.get().getUpdatedOrCustom(state, updatedState);
                }
                block = Block.get(blockState.getLegacyId(), blockState.getLegacyData());
            } else if (nbtMap.containsKey("tileID")) {
                block = Block.get(nbtMap.getByte("tileID") & 0xff);
            }

            if (block == null) {
                log.debug("Unavailable block ticking entry skipped: {}", nbtMap);
                continue;
            }
            int x = nbtMap.getInt("x");
            int y = nbtMap.getInt("y");
            int z = nbtMap.getInt("z");
            int delay = (int) (nbtMap.getLong("time") - currentTick);
            int priority = nbtMap.getInt("p"); // Nukkit only

            entries.add(new ParsedTickingEntry(block, x, y, z, delay, priority));
        }
        return entries;
    }

    /**
     * 可立即调度或转为 {@link BaseFullChunk.PendingBlockUpdate}。
     * Applies immediately or converts to {@link BaseFullChunk.PendingBlockUpdate}.
     */
    private static final class ParsedTickingEntry {
        final Block block;
        final int x;
        final int y;
        final int z;
        final int delay;
        final int priority;

        ParsedTickingEntry(Block block, int x, int y, int z, int delay, int priority) {
            this.block = block;
            this.x = x;
            this.y = y;
            this.z = z;
            this.delay = delay;
            this.priority = priority;
        }

        void applyNow(Level level) {
            Block block = this.block;
            block.x = this.x;
            block.y = this.y;
            block.z = this.z;
            block.level = level;
            level.scheduleUpdate(block, block, this.delay, this.priority, false);
        }

        BaseFullChunk.PendingBlockUpdate toPending() {
            return new BaseFullChunk.PendingBlockUpdate(this.block, this.x, this.y, this.z, this.delay, this.priority);
        }
    }

    @Nullable
    protected NbtMap saveBlockTickingQueue(Collection<BlockUpdateEntry> entries, long currentTick) {
        return this.saveBlockTickingQueue(entries, null, currentTick);
    }

    @Nullable
    protected NbtMap saveBlockTickingQueue(Collection<BlockUpdateEntry> entries,
                                           Collection<BaseFullChunk.PendingBlockUpdate> deferredEntries,
                                           long currentTick) {
        ArrayList<NbtMap> list = new ArrayList<>();
        if (entries != null) {
            for (BlockUpdateEntry entry : entries) {
                Block block = entry.block;

                NbtMap blockTag = BlockStateMapping.get().getBlockStateFromFullId(block.getFullId()).getVanillaState();
                Vector3 pos = entry.pos;
                int priority = entry.priority;

                NbtMapBuilder tag = NbtMap.builder()
                        .putInt("x", pos.getFloorX())
                        .putInt("y", pos.getFloorY())
                        .putInt("z", pos.getFloorZ())
                        .putCompound("blockState", blockTag)
                        .putLong("time", entry.delay - currentTick);

                if (priority != 0) {
                    tag.putInt("p", priority); // Nukkit only
                }

                list.add(tag.build());
            }
        }

        if (deferredEntries != null) {
            for (BaseFullChunk.PendingBlockUpdate entry : deferredEntries) {
                NbtMap blockTag = BlockStateMapping.get().getBlockStateFromFullId(entry.getBlock().getFullId()).getVanillaState();
                NbtMapBuilder tag = NbtMap.builder()
                        .putInt("x", entry.getX())
                        .putInt("y", entry.getY())
                        .putInt("z", entry.getZ())
                        .putCompound("blockState", blockTag)
                        .putLong("time", entry.getDelay());
                if (entry.getPriority() != 0) {
                    tag.putInt("p", entry.getPriority());
                }
                list.add(tag.build());
            }
        }

        return list.isEmpty() ? null : NbtMap.builder()
                .putInt("currentTick", 0)
                .putList("tickList", NbtType.COMPOUND, list).build();
    }

    public void forEachChunks(Function<FullChunk, Boolean> action) {
        forEachChunks(action, false);
    }

    public void forEachChunks(Function<FullChunk, Boolean> action, boolean skipCorrupted) {
        try (DBIterator iter = db.iterator()) {
            Set<Long> seenChunks = new HashSet<>();
            while (iter.hasNext()) {
                Entry<byte[], byte[]> entry = iter.next();
                byte[] key = entry.getKey();
                if (!isChunkVersionKeyForDimension(key, this.level.getDimensionData().getDimensionId())) {
                    continue;
                }

                int chunkX = Binary.readLInt(key);
                int chunkZ = Binary.readLInt(key, 4);
                long index = Level.chunkHash(chunkX, chunkZ);
                if (!seenChunks.add(index)) {
                    continue;
                }
                BaseFullChunk chunk = this.chunks.get(index);
                if (chunk == null) {
                    try {
                        chunk = this.readChunk(chunkX, chunkZ);
                    } catch (Exception e) {
                        if (!skipCorrupted) {
                            throw e;
                        }
                        log.error("Skipped corrupted chunk {} {}", chunkX, chunkZ, e);
                        continue;
                    }
                }

                if (chunk == null) {
                    continue;
                }

                if (!action.apply(chunk)) {
                    break;
                }
            }
        } catch (Exception e) {
            throw new RuntimeException("iteration failed", e);
        }
    }

    static boolean isChunkVersionKeyForDimension(byte[] key, int currentDimension) {
        if (key.length != 9 && key.length != 13) {
            return false;
        }

        boolean hasDimension = key.length == 13;
        byte type = key[hasDimension ? 12 : 8];
        if (type != VERSION.getCode() && type != VERSION_OLD.getCode()) {
            return false;
        }
        if (!hasDimension) {
            return currentDimension == 0;
        }
        return Binary.readLInt(key, 8) == currentDimension;
    }

    private class AutoCompaction implements Runnable {
        @Override
        public void run() {
            if (!level.isAutoCompaction() || !canRun()) {
                return;
            }

            log.debug("Running AutoCompaction... ({})", path);
            boolean locked = false;
            try {
                locked = gcLock.tryLock(500, TimeUnit.MILLISECONDS);
                if (!locked) {
                    return;
                }

                if (!canRun()) {
                    return;
                }

                AtomicInteger count = new AtomicInteger();
                forEachChunks(chunk -> {
                    //TODO: chunk.compressBiomes();
                    boolean next;
                    if (chunk.compress()) {
                        chunk.setChanged();

                        count.incrementAndGet();

                        next = canRun();
                        if (next) {
//                            writeChunk((LevelDbChunk) chunk, true, true); //TODO: save subchunks
                        }
                    } else {
                        next = canRun();
                    }
                    return next;
                }, true);
                log.debug("{} chunks have been compressed ({})", count, path);
            } catch (InterruptedException e) {
                log.debug("AutoCompaction interrupted", e);
            } finally {
                if (locked) {
                    gcLock.unlock();
                }
            }
        }

        private boolean canRun() {
            return !closed && level != null && level.getPlayers().isEmpty();
        }
    }

    static {
        log.info("native LevelDB provider: {}", Server.getInstance().useNativeLevelDB && LevelDB.PROVIDER.isNative());
    }
}
