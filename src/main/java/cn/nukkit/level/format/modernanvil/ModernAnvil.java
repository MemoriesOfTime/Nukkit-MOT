package cn.nukkit.level.format.modernanvil;

import cn.nukkit.GameVersion;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.generic.BaseLevelProvider;
import cn.nukkit.level.format.generic.BaseRegionLoader;
import cn.nukkit.level.format.generic.serializer.NetworkChunkSerializer;
import cn.nukkit.level.generator.Generator;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.ChunkException;
import it.unimi.dsi.fastutil.objects.ObjectSet;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Pattern;

/**
 * Modern Java Edition anvil level provider (root-level chunk layout, 1.18+ palette sections,
 * negative section coordinates).
 * <p>
 * 现代 Java 版 anvil 世界格式（1.18+ 根级区块结构、调色板 section、负 section 坐标）。
 * <p>
 * The provider name is {@code modernanvil}. The legacy 1.12-derived format deliberately keeps the
 * historical {@code anvil} provider name and the {@code cn.nukkit.level.format.anvil} package so
 * plugins that reference those classes keep compiling. The two are told apart by {@code level.dat}'s
 * {@code DataVersion}, so existing worlds keep loading with the format they were written in.
 */
public class ModernAnvil extends BaseLevelProvider {

    /** First Java Edition data version with the flattened (1.13) block state model. */
    public static final int MIN_DATA_VERSION = 1519;

    /** First Java Edition data version using the root-level (1.18) chunk layout. */
    public static final int ROOT_LAYOUT_DATA_VERSION = 2844;

    public ModernAnvil(Level level, String path) throws IOException {
        super(level, path);
    }

    public static String getProviderName() {
        return "modernanvil";
    }

    public static byte getProviderOrder() {
        return ORDER_YZX;
    }

    public static boolean usesChunkSection() {
        return true;
    }

    public static boolean isValid(String path) {
        if (!new File(path + "/level.dat").exists() || !new File(path + "/region/").isDirectory()) {
            return false;
        }
        File[] regionFiles = new File(path + "/region/").listFiles((dir, name) -> Pattern.matches("^.+\\.mc[r|a]$", name));
        if (regionFiles == null) {
            return false;
        }
        for (File file : regionFiles) {
            if (!file.getName().endsWith(".mca")) {
                return false;
            }
        }
        return readDataVersion(path) >= MIN_DATA_VERSION;
    }

    private static int readDataVersion(String path) {
        try (FileInputStream fos = new FileInputStream(new File(path, "level.dat"));
             java.io.BufferedInputStream input = new java.io.BufferedInputStream(fos)) {
            CompoundTag root = NBTIO.readCompressed(input, ByteOrder.BIG_ENDIAN);
            CompoundTag data = root.getCompound("Data");
            return data == null ? -1 : data.getInt("DataVersion");
        } catch (Exception e) {
            return -1;
        }
    }

    public static void generate(String path, String name, long seed, Class<? extends Generator> generator) throws IOException {
        generate(path, name, seed, generator, new HashMap<>());
    }

    public static void generate(String path, String name, long seed, Class<? extends Generator> generator, Map<String, Object> options) throws IOException {
        if (!new File(path + "/region").exists()) {
            new File(path + "/region").mkdirs();
        }

        CompoundTag levelData = new CompoundTag("Data")
                .putInt("DataVersion", Chunk.DATA_VERSION)
                .putCompound("GameRules", new CompoundTag())
                .putLong("DayTime", 0)
                .putInt("GameType", 0)
                .putString("generatorName", Generator.getGeneratorName(generator))
                .putString("generatorOptions", String.valueOf(options.getOrDefault("preset", "")))
                .putInt("generatorVersion", 1)
                .putBoolean("hardcore", false)
                .putBoolean("initialized", true)
                .putLong("LastPlayed", System.currentTimeMillis() / 1000)
                .putString("LevelName", name)
                .putBoolean("raining", false)
                .putInt("rainTime", 0)
                .putLong("RandomSeed", seed)
                .putInt("SpawnX", 128)
                .putInt("SpawnY", 70)
                .putInt("SpawnZ", 128)
                .putBoolean("thundering", false)
                .putInt("thunderTime", 0)
                .putInt("version", 19133)
                .putLong("Time", 0)
                .putLong("SizeOnDisk", 0);

        NBTIO.writeGZIPCompressed(new CompoundTag().putCompound("Data", levelData),
                new FileOutputStream(path + "level.dat"), ByteOrder.BIG_ENDIAN);
    }

    @Override
    public int getMinBlockY() {
        Level levelTemp = this.level;
        return (levelTemp == null ? cn.nukkit.level.DimensionData.LEGACY_DIMENSION : levelTemp.getDimensionData()).getMinHeight();
    }

    @Override
    public int getMaxBlockY() {
        Level levelTemp = this.level;
        return (levelTemp == null ? cn.nukkit.level.DimensionData.LEGACY_DIMENSION : levelTemp.getDimensionData()).getMaxHeight();
    }

    @Override
    public Chunk getEmptyChunk(int chunkX, int chunkZ) {
        return Chunk.getEmptyChunk(chunkX, chunkZ, this);
    }

    public static ChunkSection createChunkSection(int sectionY) {
        return new ChunkSection(sectionY, false);
    }

    @Override
    public void requestChunkTask(ObjectSet<GameVersion> protocols, int x, int z) throws ChunkException {
        this.requestChunkTask(protocols, x, z, 0L);
    }

    @Override
    public void requestChunkTask(ObjectSet<GameVersion> protocols, int x, int z, long sequence) throws ChunkException {
        Level.ChunkRequestOwner owner = getLevel().getClass() == Level.class
                ? getLevel().captureChunkRequestOwner(protocols, x, z) : null;
        Chunk chunk = (Chunk) this.getChunk(x, z, false);
        if (chunk == null) {
            throw new ChunkException("Invalid Chunk Set");
        }

        long timestamp = chunk.getChanges();
        ExecutorService executor = this.getServer().asyncChunkSending ? this.level.getAsyncChuckExecutor() : null;
        if (executor == null) {
            this.requestChunkTaskSync(protocols, chunk, timestamp, x, z, sequence, owner);
            return;
        }

        final Chunk chunkClone = chunk.cloneForChunkSending();
        try {
            executor.execute(() -> {
                try {
                    NetworkChunkSerializer.serialize(protocols, chunkClone, callback ->
                            getLevel().asyncChunkRequestCallback(callback.getGameVersion(), timestamp, x, z,
                                    callback.getSubchunks(), callback.getStream().getBuffer(), callback.getSubChunkBlobs(),
                                    callback.getBiomes(), callback.getBlockEntities(), callback.getBorderBlocks(),
                                    sequence, owner),
                            level.antiXrayEnabled(), getLevel().getDimensionData(), getLevel().isClientCacheDeliveryWanted());
                } catch (Throwable t) {
                    getLevel().getServer().getLogger().error("Async chunk serialization failed for chunk (" + x + ", " + z + ")", t);
                    for (GameVersion gv : protocols) {
                        getLevel().onAsyncChunkRequestFailed(gv, x, z, sequence, owner);
                    }
                }
            });
        } catch (RejectedExecutionException e) {
            this.requestChunkTaskSync(protocols, chunk, timestamp, x, z, sequence, owner);
        }
    }

    private void requestChunkTaskSync(ObjectSet<GameVersion> protocols, Chunk chunk, long timestamp, int x, int z,
                                      long sequence, Level.ChunkRequestOwner owner) {
        try {
            NetworkChunkSerializer.serialize(protocols, chunk, callback ->
                    this.getLevel().chunkRequestCallback(callback.getGameVersion(), timestamp, x, z,
                            callback.getSubchunks(), callback.getStream().getBuffer(), callback.getSubChunkBlobs(),
                            callback.getBiomes(), callback.getBlockEntities(), callback.getBorderBlocks(),
                            sequence, owner),
                    level.antiXrayEnabled(), this.level.getDimensionData(), this.level.isClientCacheDeliveryWanted());
        } catch (Throwable t) {
            getLevel().getServer().getLogger().error("Sync chunk serialization failed for chunk (" + x + ", " + z + ")", t);
            for (GameVersion gv : protocols) {
                getLevel().onAsyncChunkRequestFailed(gv, x, z, sequence, owner);
            }
        }
    }

    private int lastPosition = 0;

    @Override
    public void doGarbageCollection(long time) {
        long start = System.currentTimeMillis();
        int maxIterations = size();
        if (lastPosition > maxIterations) lastPosition = 0;
        int i;
        synchronized (chunks) {
            Iterator<BaseFullChunk> iter = chunks.values().iterator();
            if (lastPosition != 0) {
                int tmpI = lastPosition;
                while (tmpI-- != 0 && iter.hasNext()) iter.next();
            }
            for (i = 0; i < maxIterations; i++) {
                if (!iter.hasNext()) {
                    iter = chunks.values().iterator();
                }
                if (!iter.hasNext()) break;
                BaseFullChunk chunk = iter.next();
                if (chunk == null) continue;
                if (chunk.isGenerated() && chunk.isPopulated() && chunk instanceof Chunk) {
                    chunk.compress();
                    if (System.currentTimeMillis() - start >= time) break;
                }
            }
        }
        lastPosition += i;
    }

    @Override
    public synchronized BaseFullChunk loadChunk(long index, int chunkX, int chunkZ, boolean create) {
        int regionX = getRegionIndexX(chunkX);
        int regionZ = getRegionIndexZ(chunkZ);
        BaseRegionLoader region = this.loadRegion(regionX, regionZ);
        BaseFullChunk chunk;
        try {
            chunk = region.readChunk(chunkX - (regionX << 5), chunkZ - (regionZ << 5));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        if (chunk == null) {
            if (create) {
                chunk = this.getEmptyChunk(chunkX, chunkZ);
                putChunk(index, chunk);
            }
        } else {
            putChunk(index, chunk);
        }
        return chunk;
    }

    @Override
    public boolean isOffThreadChunkReadSupported() {
        return this.level != null;
    }

    @Override
    public synchronized BaseFullChunk readChunkOffThread(int chunkX, int chunkZ) {
        // Regions share a RandomAccessFile; seek+read is not atomic, so serialize with the main thread.
        int regionX = getRegionIndexX(chunkX);
        int regionZ = getRegionIndexZ(chunkZ);
        BaseRegionLoader region = this.loadRegion(regionX, regionZ);
        try {
            return region.readChunk(chunkX - (regionX << 5), chunkZ - (regionZ << 5));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public synchronized void saveChunk(int X, int Z) {
        BaseFullChunk chunk = this.getChunk(X, Z);
        if (chunk != null) {
            try {
                this.loadRegion(X >> 5, Z >> 5).writeChunk(chunk);
            } catch (Exception e) {
                throw new ChunkException("Error saving chunk (" + X + ", " + Z + ')', e);
            }
        }
    }

    @Override
    public synchronized void saveChunk(int x, int z, FullChunk chunk) {
        if (!(chunk instanceof Chunk)) {
            throw new ChunkException("Invalid Chunk class");
        }
        int regionX = x >> 5;
        int regionZ = z >> 5;
        this.loadRegion(regionX, regionZ);
        chunk.setX(x);
        chunk.setZ(z);
        try {
            this.getRegion(regionX, regionZ).writeChunk(chunk);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    protected synchronized BaseRegionLoader loadRegion(int x, int z) {
        BaseRegionLoader tmp = lastRegion.get();
        if (tmp != null && x == tmp.getX() && z == tmp.getZ()) {
            return tmp;
        }
        long index = Level.chunkHash(x, z);
        synchronized (regions) {
            BaseRegionLoader region = this.regions.get(index);
            if (region == null) {
                try {
                    region = new RegionLoader(this, x, z);
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
                this.regions.put(index, region);
            }
            lastRegion.set(region);
            return region;
        }
    }

    @Override
    public int getMaximumLayer() {
        return 1;
    }
}
