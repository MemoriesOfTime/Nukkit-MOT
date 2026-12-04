package cn.nukkit.level.explosion;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.Sound;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.particle.Particle;
import cn.nukkit.level.vibration.SimpleVibrationManager;
import cn.nukkit.level.vibration.VibrationManager;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.plugin.PluginManager;
import cn.nukkit.utils.collection.nb.Long2ObjectNonBlockingMap;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Native entity constructors, chunk registration, ray collision and dispatcher; sparse air world. */
final class ProjectileNativeFixture {
    static Server server;

    static void boot() {
        MockServer.init();
        MockServer.reset();
        server = MockServer.get();
        server.getServerConfig().customBlockSettings().autoDownloadVanillaPalette(false);
        Mockito.lenient().when(server.getPluginManager()).thenReturn(new PluginManager(server, null));
        Mockito.lenient().when(server.getLanguage()).thenReturn(new BaseLang("eng"));
        Mockito.lenient().when(server.isPrimaryThread()).thenReturn(true);
        Mockito.lenient().when(server.getViewDistance()).thenReturn(4);
    }

    static void restoreServer() {
        MockServer.reset();
    }

    static <T extends MemoryLevel> T level(Class<T> type, int ignoredBlockId) throws Exception {
        return type.getDeclaredConstructor().newInstance();
    }

    static class MemoryLevel extends Level {
        final LevelDBChunk chunk;
        final Long2ObjectNonBlockingMap<Entity> actors = new Long2ObjectNonBlockingMap<>();

        public MemoryLevel() {
            super(server, "memory", "", MemoryLevelProvider.class);
            this.chunk = new LevelDBChunk(getProvider(), 0, 0);
            getProvider().setChunk(0, 0, this.chunk);
        }

        List<cn.nukkit.item.Item> allDrops() {
            List<cn.nukkit.item.Item> items = new ArrayList<>();
            for (Entity entity : actors.values()) {
                if (!entity.closed && entity instanceof cn.nukkit.entity.item.EntityItem item) {
                    items.add(item.getItem().clone());
                }
            }
            return items;
        }

        @Override public Server getServer() { return server; }
        @Override public BaseFullChunk getChunkIfLoaded(int x, int z) { return chunk; }
        @Override public BaseFullChunk getChunk(int x, int z) { return chunk; }
        @Override public BaseFullChunk getChunk(int x, int z, boolean create) { return chunk; }
        @Override public DimensionData getDimensionData() { return DimensionData.LEGACY_DIMENSION; }
        @Override public GameRules getGameRules() { return GameRules.getDefault(); }
        @Override public Map<Integer, Player> getChunkPlayers(int x, int z) { return Collections.emptyMap(); }
        @Override public Map<Long, Player> getPlayers() { return Collections.emptyMap(); }
        @Override public void addEntity(Entity entity) { actors.put(entity.getId(), entity); }
        @Override public void removeEntity(Entity entity) { actors.remove(entity.getId()); }
        @Override public Entity getEntity(long id) { return actors.get(id); }
        @Override public Block getBlock(int x, int y, int z, int layer) { return Block.get(Block.AIR, 0, this, x, y, z, layer); }
        @Override public Block getBlock(int x, int y, int z) { return getBlock(x, y, z, 0); }
        @Override public Block getBlock(int x, int y, int z, boolean load) { return getBlock(x, y, z, 0); }
        @Override public Block getBlock(int x, int y, int z, int layer, boolean load) { return getBlock(x, y, z, layer); }
        @Override public Block getBlock(Vector3 pos, boolean load) { return getBlock(pos, 0); }
        @Override public Block getBlock(Vector3 pos, int layer, boolean load) { return getBlock(pos, layer); }
        @Override public Block getBlock(Vector3 pos) { return getBlock(pos, 0); }
        @Override public Block getBlock(Vector3 pos, int layer) { return getBlock(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ(), layer); }
        @Override public Entity[] getNearbyEntities(AxisAlignedBB box, Entity ignored) { return new Entity[0]; }
        @Override public void addParticle(Particle particle) {}
        @Override public void addSound(Vector3 pos, Sound sound) {}
        @Override public void addLevelSoundEvent(Vector3 pos, int event) {}
        @Override public void addLevelEvent(Vector3 pos, int event) {}
        @Override public VibrationManager getVibrationManager() { return new SimpleVibrationManager(this); }
    }

    public static final class MemoryLevelProvider implements LevelProvider {
        private final Level level;
        private final Map<Long, BaseFullChunk> chunks = new HashMap<>();
        private String name = "memory";
        private GameRules gameRules = GameRules.getDefault();
        private Vector3 spawn = new Vector3(0, 64, 0);
        private boolean raining;
        private int rainTime = 12000;
        private boolean thundering;
        private int thunderTime = 12000;
        private long currentTick;
        private long time;
        private long seed;

        public MemoryLevelProvider(Level level, String path) {
            this.level = level;
        }

        public static boolean usesChunkSection() {
            return true;
        }

        @Override public void requestChunkTask(ObjectSet<GameVersion> protocols, int chunkX, int chunkZ) {}
        @Override public String getPath() { return ""; }
        @Override public String getGenerator() { return "flat"; }
        @Override public Map<String, Object> getGeneratorOptions() { return Collections.emptyMap(); }
        @Override public BaseFullChunk getLoadedChunk(int x, int z) { return chunks.get(Level.chunkHash(x, z)); }
        @Override public BaseFullChunk getLoadedChunk(long hash) { return chunks.get(hash); }
        @Override public BaseFullChunk getChunk(int x, int z) { return chunks.get(Level.chunkHash(x, z)); }
        @Override public BaseFullChunk getChunk(int x, int z, boolean create) { return chunks.get(Level.chunkHash(x, z)); }
        @Override public BaseFullChunk getEmptyChunk(int x, int z) { return new LevelDBChunk(this, x, z); }
        @Override public void saveChunks() {}
        @Override public void saveChunk(int x, int z) {}
        @Override public void saveChunk(int x, int z, FullChunk chunk) {}
        @Override public void unloadChunks() {}
        @Override public boolean loadChunk(int x, int z) { return isChunkLoaded(x, z); }
        @Override public boolean loadChunk(int x, int z, boolean create) { return isChunkLoaded(x, z); }
        @Override public boolean unloadChunk(int x, int z) { return false; }
        @Override public boolean unloadChunk(int x, int z, boolean safe) { return false; }
        @Override public boolean isChunkGenerated(int x, int z) { return isChunkLoaded(x, z); }
        @Override public boolean isChunkPopulated(int x, int z) { return isChunkLoaded(x, z); }
        @Override public boolean isChunkLoaded(int x, int z) { return chunks.containsKey(Level.chunkHash(x, z)); }
        @Override public boolean isChunkLoaded(long hash) { return chunks.containsKey(hash); }
        @Override public void setChunk(int chunkX, int chunkZ, FullChunk chunk) {
            if (chunk instanceof BaseFullChunk base) {
                chunks.put(Level.chunkHash(chunkX, chunkZ), base);
            }
        }
        @Override public String getName() { return name; }
        @Override public boolean isRaining() { return raining; }
        @Override public void setRaining(boolean raining) { this.raining = raining; }
        @Override public int getRainTime() { return rainTime; }
        @Override public void setRainTime(int rainTime) { this.rainTime = rainTime; }
        @Override public boolean isThundering() { return thundering; }
        @Override public void setThundering(boolean thundering) { this.thundering = thundering; }
        @Override public int getThunderTime() { return thunderTime; }
        @Override public void setThunderTime(int thunderTime) { this.thunderTime = thunderTime; }
        @Override public long getCurrentTick() { return currentTick; }
        @Override public void setCurrentTick(long currentTick) { this.currentTick = currentTick; }
        @Override public long getTime() { return time; }
        @Override public void setTime(long value) { this.time = value; }
        @Override public long getSeed() { return seed; }
        @Override public void setSeed(long value) { this.seed = value; }
        @Override public Vector3 getSpawn() { return spawn; }
        @Override public void setSpawn(Vector3 pos) { this.spawn = pos; }
        @Override public Map<Long, ? extends FullChunk> getLoadedChunks() { return chunks; }
        @Override public void doGarbageCollection() {}
        @Override public Level getLevel() { return level; }
        @Override public void close() {}
        @Override public void saveLevelData() {}
        @Override public void updateLevelName(String name) { this.name = name; }
        @Override public GameRules getGamerules() { return gameRules; }
        @Override public void setGameRules(GameRules rules) { this.gameRules = rules; }
    }
}
