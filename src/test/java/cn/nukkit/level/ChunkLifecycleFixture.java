package cn.nukkit.level;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.entity.Entity;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.plugin.PluginManager;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Shared fixtures for chunk lifecycle tests. */
public final class ChunkLifecycleFixture {
    static final int CHUNK_X = 3;
    static final int CHUNK_Z = 5;
    static final long INDEX = Level.chunkHash(CHUNK_X, CHUNK_Z);

    private ChunkLifecycleFixture() {
    }

    static LevelDBChunk chunk() {
        LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(CHUNK_X, CHUNK_Z, provider());
        chunk.initChunk();
        chunk.setPopulated();
        return chunk;
    }

    public static LevelDBChunk emptyChunk(int x, int z) {
        return LevelDBChunk.getEmptyChunk(x, z, provider());
    }

    public static void publishGeneratedEdits(Level level, GeneratedEdits edits) {
        edits.refreshHeights();
        level.announceGeneratedEdits(edits);
        level.flushGeneratedEdits();
    }

    static LevelProvider provider() {
        Level providerLevel = mock(Level.class);
        when(providerLevel.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        LevelProvider provider = mock(LevelProvider.class);
        when(provider.getLevel()).thenReturn(providerLevel);
        when(provider.getMinBlockY()).thenReturn(-64);
        when(provider.getMaxBlockY()).thenReturn(319);
        return provider;
    }

    static Level mountingLevel(BaseFullChunk old) throws Exception {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        set(level, "provider", provider());
        doNothing().when(level).invalidatePendingChunkLoad(anyLong());
        doReturn(true).when(level).isChunkInUse(anyLong());
        doReturn(new ChunkLoader[0]).when(level).getChunkLoaders(anyInt(), anyInt());
        doReturn(old).when(level).getChunk(CHUNK_X, CHUNK_Z, false);
        return level;
    }

    static Level sendingLevel() throws Exception {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        Server server = mock(Server.class);
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
        set(level, "server", server);
        set(level, "chunkSendQueues", new Object2ObjectOpenHashMap<>());
        set(level, "pendingChunkRequests", new Object2ObjectOpenHashMap<>());
        set(level, "chunkSendTasks", new Object2ObjectOpenHashMap<>());
        set(level, "chunkRequestEpochs", new Object2ObjectOpenHashMap<>());
        set(level, "chunkSendTaskStartTick", new Object2ObjectOpenHashMap<>());
        return level;
    }

    static Player player(Level level) throws Exception {
        Player player = player(11L);
        when(player.isConnected()).thenReturn(true);
        when(player.getLevel()).thenReturn(level);
        when(player.getGameVersion()).thenReturn(GameVersion.V1_21_130);
        set(player, "connected", true);
        set(player, "level", level);
        set(player, "server", level.getServer());
        set(player, "loadQueue", new LongLinkedOpenHashSet());
        set(player, "usedChunks", new ConcurrentHashMap<Long, Boolean>());
        set(player, "chunkDeliveryEpoch", 0L);
        set(player, "chunkOrderEpoch", 0L);
        doCallRealMethod().when(player).requestChunkResend(anyInt(), anyInt());
        doCallRealMethod().when(player).sendChunk(anyInt(), anyInt(), any());
        doReturn(true).when(player).dataPacket(any());
        return player;
    }

    static Entity entity(long id) {
        Entity entity = mock(Entity.class);
        when(entity.getId()).thenReturn(id);
        return entity;
    }

    static Player player(long id) {
        Player player = mock(Player.class);
        when(player.getId()).thenReturn(id);
        when(player.getLoaderId()).thenReturn((int) id);
        return player;
    }

    static BlockEntity tile(long id) throws Exception {
        BlockEntity tile = mock(BlockEntity.class);
        when(tile.getId()).thenReturn(id);
        when(tile.getFloorX()).thenReturn(49 + (int) (id - 99));
        when(tile.getFloorY()).thenReturn(64);
        when(tile.getFloorZ()).thenReturn(81);
        when(tile.hasPersistentDataContainer()).thenReturn(false);
        set(tile, "y", 64.0);
        return tile;
    }

    static GameVersion protocol(Level level) throws Exception {
        return (GameVersion) method("getChunkProtocol", GameVersion.class).invoke(level, GameVersion.V1_21_130);
    }

    @SuppressWarnings("unchecked")
    static Map<GameVersion, ConcurrentMap<Long, Int2ObjectMap<Player>>> sendQueues(Level level) throws Exception {
        return (Map<GameVersion, ConcurrentMap<Long, Int2ObjectMap<Player>>>) get(level, "chunkSendQueues");
    }

    static Map<GameVersion, LongSet> sendTasks(Level level) throws Exception {
        return get(level, "chunkSendTasks");
    }

    static Map<GameVersion, LongSet> pending(Level level) throws Exception {
        return get(level, "pendingChunkRequests");
    }

    @SuppressWarnings("unchecked")
    static Map<GameVersion, Long2LongOpenHashMap> requestEpochs(Level level) throws Exception {
        return (Map<GameVersion, Long2LongOpenHashMap>) get(level, "chunkRequestEpochs");
    }

    static void prepareInFlight(Level level, GameVersion protocol, Player player, long epoch) throws Exception {
        Int2ObjectMap<Player> owner = new Int2ObjectOpenHashMap<>();
        owner.put(11, player);
        sendQueues(level).computeIfAbsent(protocol, ignored -> new ConcurrentHashMap<>()).put(INDEX, owner);
        sendTasks(level).computeIfAbsent(protocol, ignored -> new LongOpenHashSet()).add(INDEX);
        requestEpochs(level).computeIfAbsent(protocol, ignored -> new Long2LongOpenHashMap()).put(INDEX, epoch);
        @SuppressWarnings("unchecked")
        Map<GameVersion, Long2LongOpenHashMap> starts = (Map<GameVersion, Long2LongOpenHashMap>) get(level, "chunkSendTaskStartTick");
        starts.computeIfAbsent(protocol, ignored -> new Long2LongOpenHashMap()).put(INDEX, 1L);
    }

    static boolean retainRecipients(Level level, GameVersion protocol, Int2ObjectMap<Player> recipients) throws Exception {
        return (boolean) method("retainChunkRecipients", GameVersion.class, long.class, Int2ObjectMap.class)
                .invoke(level, protocol, INDEX, recipients);
    }

    static boolean isRequestCurrent(Level level, GameVersion protocol, long epoch) throws Exception {
        return (boolean) method("isChunkRequestCurrent", GameVersion.class, long.class, long.class)
                .invoke(level, protocol, INDEX, epoch);
    }

    static void setUsedChunks(Player player, Map<Long, Boolean> usedChunks) throws Exception {
        set(player, "usedChunks", usedChunks);
    }

    public static void invokeProcessChunkRequest(Level level) throws Exception {
        method("processChunkRequest").invoke(level);
    }

    @SuppressWarnings("unchecked")
    static <T> T get(Object target, String name) throws Exception {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return (T) field.get(target);
            } catch (NoSuchFieldException ignored) {
                // Mockito subclasses declare no fields.
            }
        }
        throw new NoSuchFieldException(name);
    }

    static void set(Object target, String name, Object value) throws Exception {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
                // Mockito subclasses declare no fields.
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static Method method(String name, Class<?>... types) throws NoSuchMethodException {
        Method method = Level.class.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method;
    }
}
