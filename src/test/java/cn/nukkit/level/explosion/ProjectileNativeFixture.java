package cn.nukkit.level.explosion;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.level.*;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.LevelDBProvider;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.particle.Particle;
import cn.nukkit.level.vibration.*;
import cn.nukkit.math.*;
import cn.nukkit.plugin.PluginManager;
import cn.nukkit.utils.collection.nb.Long2ObjectNonBlockingMap;
import org.objenesis.ObjenesisStd;

import java.util.*;

import static org.mockito.Mockito.*;

/** Native entity constructors, chunk registration, ray collision and dispatcher; sparse air world. */
final class ProjectileNativeFixture {
    private static final ObjenesisStd OBJENESIS = new ObjenesisStd();
    static Server server;
    private static PluginManager previousPlugins;

    static void boot() {
        MockServer.init();
        server = Server.getInstance();
        previousPlugins = server.getPluginManager();
        when(server.getPluginManager()).thenReturn(new PluginManager(server, null));
    }

    static void restoreServer() {
        if (server != null && previousPlugins != null) {
            when(server.getPluginManager()).thenReturn(previousPlugins);
        }
    }

    static <T extends MemoryLevel> T level(Class<T> type, int ignoredBlockId) {
        T level = OBJENESIS.newInstance(type);
        level.actors = new Long2ObjectNonBlockingMap<>();
        try {
            var updateEntities = Level.class.getField("updateEntities");
            updateEntities.setAccessible(true);
            updateEntities.set(level, new Long2ObjectNonBlockingMap<Entity>());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        LevelDBProvider provider = mock(LevelDBProvider.class);
        when(provider.getLevel()).thenReturn(level);
        level.testProvider = provider;
        level.chunk = new LevelDBChunk(provider, 0, 0);
        when(provider.getChunk(0, 0)).thenReturn(level.chunk);
        when(provider.getChunk(0, 0, false)).thenReturn(level.chunk);
        when(provider.getChunk(0, 0, true)).thenReturn(level.chunk);
        when(provider.getLoadedChunk(0, 0)).thenReturn(level.chunk);
        when(provider.getLoadedChunk(Level.chunkHash(0, 0))).thenReturn(level.chunk);
        return level;
    }

    static class MemoryLevel extends Level {
        LevelDBProvider testProvider;
        LevelDBChunk chunk;
        Long2ObjectNonBlockingMap<Entity> actors;

        public MemoryLevel() { super(null, "", "", null); }

        java.util.List<cn.nukkit.item.Item> allDrops() {
            java.util.List<cn.nukkit.item.Item> items = new java.util.ArrayList<>();
            for (Entity entity : actors.values()) if (!entity.closed && entity instanceof cn.nukkit.entity.item.EntityItem item) items.add(item.getItem().clone());
            return items;
        }

        @Override public Server getServer() { return server; }
        @Override public BaseFullChunk getChunkIfLoaded(int x, int z) { return chunk; }
        @Override public BaseFullChunk getChunk(int x, int z) { return chunk; }
        @Override public BaseFullChunk getChunk(int x, int z, boolean create) { return chunk; }
        @Override public DimensionData getDimensionData() { return DimensionData.LEGACY_DIMENSION; }
        @Override public int getMinBlockY() { return 0; }
        @Override public int getMaxBlockY() { return 255; }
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
}
