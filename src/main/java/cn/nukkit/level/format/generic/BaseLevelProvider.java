package cn.nukkit.level.format.generic;

import cn.nukkit.Server;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.generator.Generator;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.IntArrayTag;
import cn.nukkit.utils.ChunkException;
import cn.nukkit.utils.LevelException;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import lombok.extern.log4j.Log4j2;
import org.jetbrains.annotations.Nullable;

import java.io.*;
import java.lang.ref.WeakReference;
import java.nio.ByteOrder;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
@Log4j2
public abstract class BaseLevelProvider implements LevelProvider {

    protected Level level;

    protected final String path;

    protected CompoundTag levelData;

    private Vector3 spawn;
    private Long cachedSeed;

    /**
     * Java Edition world generation settings: 1.16–1.21.x keep them under {@code Data.WorldGenSettings},
     * 26.x moves them to {@code data/minecraft/world_gen_settings.dat}. Empty for worlds without them.
     * <p>
     * Java 版世界生成设置：1.16–1.21.x 在 {@code Data.WorldGenSettings}，26.x 移到
     * {@code data/minecraft/world_gen_settings.dat}；没有时为空的 compound。
     */
    private final CompoundTag jeWorldGenSettings;

    protected final AtomicReference<BaseRegionLoader> lastRegion = new AtomicReference<>();

    protected final Long2ObjectMap<BaseRegionLoader> regions = new Long2ObjectOpenHashMap<>();

    protected final ConcurrentMap<Long, BaseFullChunk> chunks = new ConcurrentHashMap<>();

    private final ThreadLocal<WeakReference<BaseFullChunk>> lastChunk = new ThreadLocal<>();

    public BaseLevelProvider(Level level, String path) throws IOException {
        this.level = level;
        this.path = path;
        File file_path = new File(this.path);
        if (!file_path.exists() && !file_path.mkdirs()) {
            throw new LevelException("Could not create the directory " + file_path);
        }
        CompoundTag levelData;
        File levelDatFile = new File(getPath(), "level.dat");
        try (FileInputStream fos = new FileInputStream(levelDatFile); BufferedInputStream input = new BufferedInputStream(fos)) {
            levelData = NBTIO.readCompressed(input, ByteOrder.BIG_ENDIAN);
        } catch (Exception e) {
            log.fatal("Failed to load the level.dat file at {}, attempting to load level.dat.bak instead!", levelDatFile.getAbsolutePath(), e);
            try {
                File bak = new File(getPath(), "level.dat.bak");
                if (!bak.isFile()) {
                    log.fatal("The file {} does not exists!", bak.getAbsolutePath());
                    FileNotFoundException ex = new FileNotFoundException("The file " + bak.getAbsolutePath() + " does not exists!");
                    ex.addSuppressed(e);
                    throw ex;
                }
                try (FileInputStream fos = new FileInputStream(bak); BufferedInputStream input = new BufferedInputStream(fos)) {
                    levelData = NBTIO.readCompressed(input, ByteOrder.BIG_ENDIAN);
                } catch (Exception e2) {
                    log.fatal("Failed to load the level.dat.bak file at {}", levelDatFile.getAbsolutePath());
                    e2.addSuppressed(e);
                    throw e2;
                }
            } catch (Exception e2) {
                LevelException ex = new LevelException("Could not load the level.dat and the level.dat.bak files. You might need to restore them from a backup!", e);
                ex.addSuppressed(e2);
                throw ex;
            }
        }

        if (levelData.get("Data") instanceof CompoundTag) {
            this.levelData = levelData.getCompound("Data");
        } else {
            throw new LevelException("Invalid level.dat");
        }

        this.jeWorldGenSettings = this.readJeWorldGenSettings();

        if (!this.levelData.contains("generatorName")) {
            this.levelData.putString("generatorName", this.detectGeneratorName());
        }

        if (!this.levelData.contains("generatorOptions")) {
            this.levelData.putString("generatorOptions", "");
        }

        this.spawn = this.readSpawn();
    }

    /** Reads the Java seed/generator source, without touching the Nukkit-specific level.dat keys.
     * <p>
     * 读取 Java 版 seed/generator 来源，不碰 Nukkit 自有 level.dat 键。 */
    private CompoundTag readJeWorldGenSettings() {
        CompoundTag settings = this.levelData.getCompound("WorldGenSettings");
        if (!settings.getTags().isEmpty()) {
            return settings;
        }

        File file = new File(this.path, "data/minecraft/world_gen_settings.dat");
        if (!file.isFile()) {
            return new CompoundTag();
        }
        try (InputStream input = new BufferedInputStream(new FileInputStream(file))) {
            CompoundTag root = NBTIO.readCompressed(input, ByteOrder.BIG_ENDIAN);
            if (root.get("data") instanceof CompoundTag data) {
                return data;
            }
            if (root.get("Data") instanceof CompoundTag data) {
                return data;
            }
        } catch (Exception e) {
            log.warn("Unable to read Java Edition world generation settings at {}", file, e);
        }
        return new CompoundTag();
    }

    /** Maps the Java overworld generator type to a Nukkit generator name; unknown types keep the default.
     * <p>
     * 把 Java 主世界生成器类型映射为 Nukkit 生成器名；未知类型保留默认值。 */
    private String detectGeneratorName() {
        CompoundTag generator = this.jeWorldGenSettings.getCompound("dimensions")
                .getCompound("minecraft:overworld")
                .getCompound("generator");
        String type = generator.getString("type");
        return switch (type) {
            case "minecraft:flat" -> "flat";
            case "minecraft:debug" -> "void";
            // Noise, large biomes and amplified all use the normal generator; Nukkit has no
            // equivalent for the latter two, so the default is the closest available.
            default -> Generator.getGenerator("DEFAULT").getSimpleName().toLowerCase(Locale.ROOT);
        };
    }

    private Vector3 readSpawn() {
        CompoundTag spawnTag = this.levelData.getCompound("spawn");
        if (spawnTag.get("pos") instanceof IntArrayTag pos && pos.data.length >= 3) {
            return new Vector3(pos.data[0], pos.data[1], pos.data[2]);
        }
        return new Vector3(this.levelData.getInt("SpawnX"), this.levelData.getInt("SpawnY"),
                this.levelData.getInt("SpawnZ"));
    }

    public abstract BaseFullChunk loadChunk(long index, int chunkX, int chunkZ, boolean create);

    public int size() {
        return this.chunks.size();
    }

    @Override
    public void unloadChunks() {
        Iterator<BaseFullChunk> iter = chunks.values().iterator();
        while (iter.hasNext()) {
            iter.next().unload(level.getAutoSave(), false);
            iter.remove();
        }
    }

    @Override
    public String getGenerator() {
        return this.levelData.getString("generatorName");
    }

    @Override
    public Map<String, Object> getGeneratorOptions() {
        return new HashMap<String, Object>() {
            {
                put("preset", levelData.getString("generatorOptions"));
            }
        };
    }

    @Override
    public Map<Long, BaseFullChunk> getLoadedChunks() {
        Long2ObjectOpenHashMap<BaseFullChunk> snapshot = new Long2ObjectOpenHashMap<>(this.chunks);
        if (snapshot.containsValue(null)) {
            throw new NullPointerException("Loaded chunk snapshot contains a null chunk");
        }
        return Collections.unmodifiableMap(snapshot);
    }

    @Override
    public long[] getLoadedChunkHashes() {
        LongArrayList hashes = new LongArrayList(this.chunks.size());
        for (Long hash : this.chunks.keySet()) {
            hashes.add(hash.longValue());
        }
        return hashes.toLongArray();
    }

    @Override
    public int getLoadedChunkCount() {
        return this.chunks.size();
    }

    @Override
    public boolean isChunkLoaded(int X, int Z) {
        return isChunkLoaded(Level.chunkHash(X, Z));
    }

    public void putChunk(long index, BaseFullChunk chunk) {
        chunks.put(index, chunk);
    }

    @Override
    public BaseFullChunk putChunkIfAbsent(int chunkX, int chunkZ, BaseFullChunk chunk) {
        chunk.setProvider(this);
        chunk.setPosition(chunkX, chunkZ);
        return this.chunks.putIfAbsent(Level.chunkHash(chunkX, chunkZ), chunk);
    }

    @Override
    public boolean isChunkLoaded(long hash) {
        return this.chunks.containsKey(hash);
    }

    public BaseRegionLoader getRegion(int x, int z) {
        long index = Level.chunkHash(x, z);
        synchronized (regions) {
            return this.regions.get(index);
        }
    }

    protected static int getRegionIndexX(int chunkX) {
        return chunkX >> 5;
    }

    protected static int getRegionIndexZ(int chunkZ) {
        return chunkZ >> 5;
    }

    @Override
    public String getPath() {
        return path;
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
        return this.levelData.getBoolean("raining");
    }

    @Override
    public void setRaining(boolean raining) {
        this.levelData.putBoolean("raining", raining);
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
        return this.levelData.getBoolean("thundering");
    }

    @Override
    public void setThundering(boolean thundering) {
        this.levelData.putBoolean("thundering", thundering);
    }

    @Override
    public int getThunderTime() {
        return this.levelData.getInt("thunderTime");
    }

    @Override
    public void setThunderTime(int thunderTime) {
        this.levelData.putInt("thunderTime", thunderTime);
    }

    @Override
    public long getCurrentTick() {
        return this.levelData.getLong("Time");
    }

    @Override
    public void setCurrentTick(long currentTick) {
        this.levelData.putLong("Time", currentTick);
    }

    @Override
    public long getTime() {
        return this.levelData.getLong("DayTime");
    }

    @Override
    public void setTime(long value) {
        this.levelData.putLong("DayTime", value);
    }

    @Override
    public long getSeed() {
        if (this.cachedSeed == null) {
            long legacy = this.levelData.contains("RandomSeed")
                    ? this.levelData.getLong("RandomSeed") : 0;
            long javaSeed = this.jeWorldGenSettings.getLong("seed");
            // A Nukkit-owned world writes RandomSeed; a Java world keeps the real seed in its
            // WorldGenSettings. A zero legacy value next to a Java seed means the key was only
            // materialized by a save, so the Java seed is the authoritative one.
            this.cachedSeed = legacy != 0 || javaSeed == 0 ? legacy : javaSeed;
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
        return spawn;
    }

    @Override
    public void setSpawn(Vector3 pos) {
        this.levelData.putInt("SpawnX", pos.getFloorX());
        this.levelData.putInt("SpawnY", pos.getFloorY());
        this.levelData.putInt("SpawnZ", pos.getFloorZ());
        if (this.levelData.get("spawn") instanceof CompoundTag spawnTag) {
            // 1.21.9+ clients read spawn.pos; keep the compound in sync with the legacy keys.
            spawnTag.putIntArray("pos", new int[]{pos.getFloorX(), pos.getFloorY(), pos.getFloorZ()});
        }
        spawn = pos;
    }

    @Override
    public GameRules getGamerules() {
        GameRules rules = GameRules.getDefault();

        if (this.levelData.contains("GameRules"))
            rules.readNBT(this.levelData.getCompound("GameRules"));

        return rules;
    }

    @Override
    public void setGameRules(GameRules rules) {
        this.levelData.putCompound("GameRules", rules.writeNBT());
    }

    @Override
    public synchronized void doGarbageCollection() {
        // synchronized 于 provider:防止关闭正在被异步区块读取(readChunkOffThread)使用的 region 文件
        // synchronized on the provider: prevents closing a region file currently used by an off-thread chunk read
        int limit = (int) (System.currentTimeMillis() - 50);
        synchronized (regions) {
            if (regions.isEmpty()) {
                return;
            }

            ObjectIterator<BaseRegionLoader> iter = regions.values().iterator();
            while (iter.hasNext()) {
                BaseRegionLoader loader = iter.next();

                if (loader.lastUsed <= limit) {
                    try {
                        loader.close();
                    } catch (IOException e) {
                        throw new RuntimeException("Unable to close RegionLoader", e);
                    }
                    lastRegion.set(null);
                    iter.remove();
                }
            }
        }
    }

    @Override
    public void saveChunks() {
        for (BaseFullChunk chunk : this.chunks.values()) {
            if (chunk.getChanges() != 0) {
                this.saveChunk(chunk.getX(), chunk.getZ());
                chunk.setChanged(false);
                Server server = Server.getInstance();
                if (server != null) {
                    server.touchShutdownProgress();
                }
            }
        }
    }

    public CompoundTag getLevelData() {
        return levelData;
    }

    @Override
    public void saveLevelData() {
        String file = this.path + "level.dat";
        File old = new File(file);
        if (old.exists()) {
            try {
                com.google.common.io.Files.copy(old, new File(file + ".bak"));
            } catch (IOException e) {
                Server.getInstance().getLogger().logException(e);
            }
        }
        try {
            NBTIO.writeGZIPCompressed(new CompoundTag().putCompound("Data", this.levelData), new FileOutputStream(file));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public void updateLevelName(String name) {
        if (!this.getName().equals(name)) {
            this.levelData.putString("LevelName", name);
        }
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
        return loadChunk(index, chunkX, chunkZ, create) != null;
    }

    @Override
    public boolean unloadChunk(int X, int Z) {
        return this.unloadChunk(X, Z, true);
    }

    @Override
    public boolean unloadChunk(int X, int Z, boolean safe) {
        long index = Level.chunkHash(X, Z);
        BaseFullChunk chunk = this.chunks.get(index);
        if (chunk != null && chunk.unload(false, safe)) {
            lastChunk.set(null);
            this.chunks.remove(index, chunk);
            return true;
        }
        return false;
    }

    @Override
    public BaseFullChunk getChunk(int chunkX, int chunkZ) {
        return this.getChunk(chunkX, chunkZ, false);
    }

    @Override
    public BaseFullChunk getLoadedChunk(int chunkX, int chunkZ) {
        BaseFullChunk tmp = this.getThreadLastChunk();
        if (tmp != null && tmp.getX() == chunkX && tmp.getZ() == chunkZ) {
            return tmp;
        }
        long index = Level.chunkHash(chunkX, chunkZ);
        return rememberChunk(chunks.get(index));
    }

    @Override
    public BaseFullChunk getLoadedChunk(long hash) {
        BaseFullChunk tmp = this.getThreadLastChunk();
        if (tmp != null && tmp.getIndex() == hash) {
            return tmp;
        }
        return rememberChunk(chunks.get(hash));
    }

    @Override
    public BaseFullChunk getChunk(int chunkX, int chunkZ, boolean create) {
        BaseFullChunk tmp = this.getThreadLastChunk();
        if (tmp != null && tmp.getX() == chunkX && tmp.getZ() == chunkZ) {
            return tmp;
        }
        long index = Level.chunkHash(chunkX, chunkZ);
        tmp = rememberChunk(chunks.get(index));
        if (tmp == null) {
            return rememberChunk(this.loadChunk(index, chunkX, chunkZ, create));
        }
        return tmp;
    }

    private BaseFullChunk rememberChunk(BaseFullChunk chunk) {
        lastChunk.set(chunk == null ? null : chunk.lookupReference());
        return chunk;
    }

    @Nullable
    protected final BaseFullChunk getThreadLastChunk() {
        var ref = lastChunk.get();
        if (ref == null) {
            return null;
        }
        return ref.get();
    }

    @Override
    public void setChunk(int chunkX, int chunkZ, FullChunk chunk) {
        if (!(chunk instanceof BaseFullChunk)) {
            throw new ChunkException("Invalid Chunk class");
        }
        chunk.setProvider(this);
        chunk.setPosition(chunkX, chunkZ);
        long index = Level.chunkHash(chunkX, chunkZ);
        if (this.chunks.containsKey(index) && !this.chunks.get(index).equals(chunk)) {
            this.unloadChunk(chunkX, chunkZ, false);
        }
        this.chunks.put(index, (BaseFullChunk) chunk);
    }

    @Override
    public boolean isChunkPopulated(int chunkX, int chunkZ) {
        BaseFullChunk chunk = this.getChunk(chunkX, chunkZ);
        return chunk != null && chunk.isPopulated();
    }

    @Override
    public synchronized void close() {
        this.unloadChunks();
        synchronized (regions) {
            ObjectIterator<BaseRegionLoader> iter = this.regions.values().iterator();

            while (iter.hasNext()) {
                try {
                    iter.next().close();
                } catch (IOException e) {
                    throw new RuntimeException("Unable to close RegionLoader", e);
                }
                lastRegion.set(null);
                iter.remove();
            }
        }
        this.level = null;
    }

    @Override
    public boolean isChunkGenerated(int chunkX, int chunkZ) {
        BaseRegionLoader region = this.getRegion(chunkX >> 5, chunkZ >> 5);
        return region != null && region.chunkExists(chunkX - (region.getX() << 5), chunkZ - (region.getZ() << 5)) && this.getChunk(chunkX - (region.getX() << 5), chunkZ - (region.getZ() << 5), true).isGenerated();
    }
}
