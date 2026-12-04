package cn.nukkit.entity;

import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.entity.item.EntityItem;
import cn.nukkit.entity.passive.EntityCow;
import cn.nukkit.item.Item;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.sound.Sound;
import cn.nukkit.level.vibration.VibrationManager;
import cn.nukkit.math.NukkitMath;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.plugin.PluginManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class EntityFloorChunkCoordinatesTest {

    @BeforeAll
    static void init() {
        MockServer.init();
        Entity.registerEntity("Cow", EntityCow.class, true);
        Entity.registerEntity("Item", EntityItem.class, true);
    }

    @ParameterizedTest
    @CsvSource({
            "-0.5, -0.5, -1, -1",
            "-15.5, -15.5, -1, -1",
            "-16.5, -16.5, -2, -2",
            "-528.5, -1568.5, -34, -99",
            "-3904.5, -0.5, -245, -1"
    })
    void checkChunksAndSetPositionRegisterNegativeFractionalBoundaryInFloorChunk(
            double targetX, double targetZ, int expectedChunkX, int expectedChunkZ) {
        WorldFixture f = new WorldFixture();
        LevelDBChunk origin = f.chunk(0, 0);
        EntityCow cow = new EntityCow(origin, Entity.getDefaultNBT(new Vector3(0.5, 64, 0.5)));
        cow.server = f.server;
        cow.checkChunks();
        assertSame(cow, origin.getEntities().get(cow.getId()));

        assertTrue(cow.setPosition(new Vector3(targetX, 64, targetZ)));

        assertEquals(NukkitMath.floorDouble(targetX) >> 4, cow.getChunkX());
        assertEquals(NukkitMath.floorDouble(targetZ) >> 4, cow.getChunkZ());
        assertEquals(expectedChunkX, cow.getChunkX());
        assertEquals(expectedChunkZ, cow.getChunkZ());
        assertNotNull(cow.chunk);
        assertEquals(expectedChunkX, cow.chunk.getX());
        assertEquals(expectedChunkZ, cow.chunk.getZ());
        assertSame(f.chunk(expectedChunkX, expectedChunkZ), cow.chunk);
        assertSame(cow, f.chunk(expectedChunkX, expectedChunkZ).getEntities().get(cow.getId()));
        assertFalse(origin.getEntities().containsKey(cow.getId()));
        assertFalse(f.chunks.containsKey(Level.chunkHash(expectedChunkX + 1, expectedChunkZ))
                && (expectedChunkX + 1 != 0 || expectedChunkZ != 0));
    }

    @Test
    void negativeFractionalMoveAndCrossWorldSwitchUseFloorChunk() {
        WorldFixture firstWorld = new WorldFixture();
        LevelDBChunk origin = firstWorld.chunk(0, 0);
        EntityCow cow = new EntityCow(origin, Entity.getDefaultNBT(new Vector3(0.5, 64, 0.5)));
        cow.server = firstWorld.server;
        cow.checkChunks();

        assertTrue(cow.setPosition(new Vector3(-528.5, 64, -3904.5)));
        assertEquals(-34, cow.chunk.getX());
        assertEquals(-245, cow.chunk.getZ());
        assertSame(cow, firstWorld.chunk(-34, -245).getEntities().get(cow.getId()));

        WorldFixture targetWorld = new WorldFixture();
        cow.server = targetWorld.server;

        assertTrue(cow.setPosition(new Position(-0.5, 70, -16.5, targetWorld.level)));
        assertSame(targetWorld.level, cow.level);
        assertSame(targetWorld.chunk(-1, -2), cow.chunk);
        assertSame(cow, targetWorld.chunk(-1, -2).getEntities().get(cow.getId()));
        verify(targetWorld.level, never()).getChunk(0, -1, true);
    }

    @Test
    void entityCreateItemDropsSoundLightAndBlockEntityLookupsUseFloorChunkAtNegativeFraction() {
        WorldFixture f = new WorldFixture();
        Position negBoundary = new Position(-528.5, 64, -1568.5, f.level);

        Entity created = Entity.create(EntityCow.NETWORK_ID, negBoundary);
        assertNotNull(created);
        assertEquals(-34, created.chunk.getX());
        assertEquals(-99, created.chunk.getZ());
        assertSame(created, f.chunk(-34, -99).getEntities().get(created.getId()));
        assertFalse(f.chunks.containsKey(Level.chunkHash(-33, -98)));

        EntityItem dropped = f.level.dropAndGetItem(negBoundary, Item.get(Item.DIAMOND, 0, 1));
        assertNotNull(dropped);
        assertEquals(-34, dropped.chunk.getX());
        assertEquals(-99, dropped.chunk.getZ());
        assertSame(dropped, f.chunk(-34, -99).getEntities().get(dropped.getId()));

        LevelDBChunk chestChunk = f.chunk(-34, -99);
        ProbeTile chestTile = new ProbeTile(chestChunk, -529, 64, -1569);
        assertSame(chestTile, f.level.getBlockEntity(negBoundary));
        assertSame(chestTile, f.level.getBlockEntityIfLoaded(negBoundary));

        chestChunk.setBlockSkyLight(15, 64, 15, 0);
        chestChunk.setBlockLight(15, 64, 15, 11);
        assertEquals(11, f.level.getFullLight(negBoundary));

        DataPacket soundPacket = mock(DataPacket.class);
        Sound sound = new Sound(negBoundary.x, negBoundary.y, negBoundary.z) {
            @Override
            public DataPacket encode() {
                return soundPacket;
            }
        };
        f.level.addSound(sound, (cn.nukkit.Player[]) null);
        verify(f.level).addChunkPacket(-34, -99, soundPacket);
        verify(f.level, never()).addChunkPacket(-33, -98, soundPacket);

        ProbeTile negSectionTile = new ProbeTile(chestChunk, -529, 0, -1569);
        negSectionTile.y = -0.5;
        List<BlockEntity> minusOneSection = chestChunk.getBlockEntitiesOfSection(-1);
        assertTrue(minusOneSection.contains(negSectionTile));
    }

    private static final class ProbeTile extends BlockEntity {
        ProbeTile(FullChunk chunk, int x, int y, int z) {
            super(chunk, new CompoundTag().putString("id", "Chest").putInt("x", x).putInt("y", y).putInt("z", z));
        }

        @Override
        public boolean isBlockEntityValid() {
            return true;
        }
    }

    private static final class WorldFixture {
        final Server server = mock(Server.class);
        final PluginManager pluginManager = mock(PluginManager.class);
        final Level level = mock(Level.class);
        final LevelProvider provider = mock(LevelProvider.class);
        final Map<Long, LevelDBChunk> chunks = new HashMap<>();

        WorldFixture() {
            when(server.getPluginManager()).thenReturn(pluginManager);
            level.isBeingConverted = true;
            when(level.getServer()).thenReturn(server);
            when(level.getProvider()).thenReturn(provider);
            when(level.getDimensionData()).thenReturn(new DimensionData(0, -64, 319));
            when(level.getMinBlockY()).thenReturn(-64);
            when(level.getMaxBlockY()).thenReturn(319);
            when(level.isYInRange(anyInt())).thenAnswer(call -> {
                int y = call.getArgument(0);
                return y >= -64 && y <= 319;
            });
            when(level.getGameRules()).thenReturn(GameRules.getDefault());
            when(level.getChunkPlayers(anyInt(), anyInt())).thenReturn(Collections.emptyMap());
            when(level.getNearbyEntities(any(), any(), anyBoolean(), anyBoolean())).thenReturn(new Entity[0]);
            when(level.getVibrationManager()).thenReturn(mock(VibrationManager.class));
            when(provider.getLevel()).thenReturn(level);
            when(provider.getMinBlockY()).thenReturn(-64);
            when(provider.getMaxBlockY()).thenReturn(319);
            when(level.getChunk(anyInt(), anyInt())).thenAnswer(call ->
                    chunk(call.getArgument(0), call.getArgument(1)));
            when(level.getChunk(anyInt(), anyInt(), anyBoolean())).thenAnswer(call -> {
                int cx = call.getArgument(0);
                int cz = call.getArgument(1);
                boolean create = call.getArgument(2);
                return create ? chunk(cx, cz) : chunks.get(Level.chunkHash(cx, cz));
            });
            when(level.getChunkIfLoaded(anyInt(), anyInt())).thenAnswer(call ->
                    chunks.get(Level.chunkHash(call.getArgument(0), call.getArgument(1))));
            doCallRealMethod().when(level).getBlockEntity(any(Vector3.class));
            doCallRealMethod().when(level).getBlockEntity(nullable(FullChunk.class), any(Vector3.class));
            doCallRealMethod().when(level).getBlockEntityIfLoaded(any(Vector3.class));
            doCallRealMethod().when(level).getBlockEntityIfLoaded(nullable(FullChunk.class), any(Vector3.class));
            doCallRealMethod().when(level).getFullLight(any(Vector3.class));
            doCallRealMethod().when(level).addSound(any(Sound.class), nullable(cn.nukkit.Player[].class));
            doCallRealMethod().when(level).dropAndGetItem(any(Vector3.class), any(Item.class));
            doCallRealMethod().when(level).dropAndGetItem(any(Vector3.class), any(Item.class), nullable(Vector3.class));
            doCallRealMethod().when(level).dropAndGetItem(any(Vector3.class), any(Item.class), nullable(Vector3.class), anyInt());
            doCallRealMethod().when(level).dropAndGetItem(any(Vector3.class), any(Item.class), nullable(Vector3.class), anyBoolean(), anyInt());
        }

        LevelDBChunk chunk(int cx, int cz) {
            return chunks.computeIfAbsent(Level.chunkHash(cx, cz), ignored -> LevelDBChunk.getEmptyChunk(cx, cz, provider));
        }
    }
}
