package cn.nukkit.entity.projectile;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.mob.EntityEndermite;
import cn.nukkit.event.entity.CreatureSpawnEvent;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.event.player.PlayerTeleportEvent.TeleportCause;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.vibration.VibrationManager;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.Vector3;
import cn.nukkit.utils.Utils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EntityEnderPearlCeilingTeleportTest {
    private final Map<BlockVector3, Integer> blocks = new HashMap<>();
    private Level level;
    private BaseFullChunk chunk;
    private Player shooter;

    @BeforeEach
    void setUp() {
        MockServer.init();
        level = mock(Level.class);
        level.isBeingConverted = true;
        when(level.getServer()).thenReturn(MockServer.get());
        when(level.getGameRules()).thenReturn(GameRules.getDefault());
        when(level.getMinBlockY()).thenReturn(-64);
        when(level.getMaxBlockY()).thenReturn(319);
        when(level.getVibrationManager()).thenReturn(mock(VibrationManager.class));
        chunk = mock(BaseFullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        when(chunk.getProvider()).thenReturn(provider);
        when(chunk.isGenerated()).thenReturn(true);
        when(provider.getLevel()).thenReturn(level);
        when(level.getChunkIfLoaded(0, 0)).thenReturn(chunk);
        when(level.getCollidingEntities(any(AxisAlignedBB.class), any(Entity.class))).thenReturn(new Entity[0]);
        when(chunk.getBlockId(anyInt(), anyInt(), anyInt(), eq(0))).thenAnswer(i ->
                blocks.getOrDefault(new BlockVector3(i.getArgument(0), i.getArgument(1), i.getArgument(2)), Block.AIR));
        when(level.getBlock(any(FullChunk.class), anyInt(), anyInt(), anyInt(), eq(0), eq(false)))
                .thenAnswer(i -> blockAt(i.getArgument(1), i.getArgument(2), i.getArgument(3)));
        when(level.getBlock(anyInt(), anyInt(), anyInt()))
                .thenAnswer(i -> blockAt(i.getArgument(0), i.getArgument(1), i.getArgument(2)));

        shooter = mock(Player.class);
        when(shooter.getLevel()).thenReturn(level);
        when(shooter.getWidth()).thenCallRealMethod();
        when(shooter.getHeight()).thenCallRealMethod();
        when(shooter.getScale()).thenReturn(1f);
        when(shooter.teleport(any(Vector3.class), eq(TeleportCause.ENDER_PEARL))).thenReturn(true);
        shooter.x = 7.5;
        shooter.y = 64;
        shooter.z = 10.5;
    }

    @AfterEach
    void tearDown() {
        MockServer.reset();
    }

    private Block blockAt(int x, int y, int z) {
        int id = blocks.getOrDefault(new BlockVector3(x, y, z), Block.AIR);
        return Block.get(id, 0, level, x, y, z);
    }

    private void tunnel(int entrance, int wall) {
        for (int x = entrance; x < wall; x++) {
            blocks.put(new BlockVector3(x, 63, 10), Block.STONE);
            blocks.put(new BlockVector3(x, 65, 10), Block.STONE);
        }
        blocks.put(new BlockVector3(wall, 64, 10), Block.STONE);
    }

    private void throwPearl(Vector3 start, Vector3 motion) {
        shooter.x = start.x;
        shooter.z = start.z;
        EntityEnderPearl pearl = new EntityEnderPearl(chunk, Entity.getDefaultNBT(start, motion), shooter);
        int tick = MockServer.get().getTick();
        for (int i = 0; i < 6 && !pearl.closed; i++) {
            pearl.onUpdate(++tick);
        }
        assertTrue(pearl.hadCollision);
        assertTrue(pearl.closed);
    }

    private Vector3 destination() {
        ArgumentCaptor<Vector3> destination = ArgumentCaptor.forClass(Vector3.class);
        verify(shooter).teleport(destination.capture(), eq(TeleportCause.ENDER_PEARL));
        return destination.getValue();
    }

    @Test
    void lowersDestinationBelowCeilingWhenHeadWouldEmbedInSolidBlock() {
        Vector3 position = new Vector3(1234.5, 87.75, -1387.5);
        when(level.getChunkIfLoaded(position.getChunkX(), position.getChunkZ())).thenReturn(chunk);
        when(chunk.getBlockId(1234 & 15, 88, -1388 & 15, 0)).thenReturn(Block.STONE);
        blocks.put(new BlockVector3(1234, 88, -1388), Block.STONE);
        EntityEnderPearl pearl = new EntityEnderPearl(chunk, Entity.getDefaultNBT(shooter), shooter);
        assertTrue(pearl.adjustForCeiling(position, 0.3, 1.8));
        assertEquals(86.2, position.y, 1e-6);
    }

    @Test
    void preservesDestinationWhenHeadIsClear() {
        Vector3 position = new Vector3(10.5, 64, 10.5);
        EntityEnderPearl pearl = new EntityEnderPearl(chunk, Entity.getDefaultNBT(position), shooter);
        assertTrue(pearl.adjustForCeiling(position, 0.3, 1.8));
        assertEquals(64.0, position.y, 1e-6);
    }

    @Test
    void clampsToFloorTopWhenSpaceBelowCeilingIsOneBlockGap() {
        tunnel(10, 11);
        Vector3 position = new Vector3(10.5, 64.75, 10.5);
        EntityEnderPearl pearl = new EntityEnderPearl(chunk, Entity.getDefaultNBT(position), shooter);
        assertFalse(pearl.adjustForCeiling(position, 0.3, 1.8));
        assertEquals(64.0, position.y, 1e-6);
    }

    @Test
    void stepsBackToPreviousClearPositionWhenLandingInOneBlockSlit() {
        tunnel(10, 11);
        EntityEnderPearl pearl = new EntityEnderPearl(
                chunk, Entity.getDefaultNBT(new Vector3(10.5, 64.75, 10.5)), shooter);
        pearl.lastX = 9.2;
        pearl.lastY = 64.2;
        pearl.lastZ = 10.5;

        Vector3 dest = pearl.resolveTeleportDestination();
        assertNotNull(dest);
        assertEquals(9.2, dest.x, 1e-6);
        assertEquals(64.2, dest.y, 1e-6);
        assertEquals(10.5, dest.z, 1e-6);
    }

    @Test
    void stepsBackTowardShooterWhenLastPositionIsAlsoBlocked() {
        tunnel(10, 11);
        EntityEnderPearl pearl = new EntityEnderPearl(
                chunk, Entity.getDefaultNBT(new Vector3(10.5, 64.75, 10.5)), shooter);
        pearl.lastX = 10.3;
        pearl.lastY = 64.75;
        pearl.lastZ = 10.5;

        Vector3 dest = pearl.resolveTeleportDestination();
        assertNotNull(dest);
        assertEquals(9.5, dest.x, 1e-6);
        assertEquals(64.0, dest.y, 1e-6);
        assertEquals(10.5, dest.z, 1e-6);
    }

    @Test
    void firstTickCollisionFallsBackToLaunchPosition() {
        tunnel(10, 11);
        Vector3 start = new Vector3(9.5, 64.62, 10.5);
        throwPearl(start, new Vector3(1.5, 0, 0));
        assertEquals(start, destination());
    }

    @ParameterizedTest
    @CsvSource({"false, false", "true, false", "true, true"})
    void fallbackRequiresGeneratedChunksAcrossPlayerWidth(boolean loaded, boolean generated) {
        blocks.put(new BlockVector3(10, 63, 15), Block.STONE);
        blocks.put(new BlockVector3(10, 65, 15), Block.STONE);
        blocks.put(new BlockVector3(11, 64, 15), Block.STONE);
        if (loaded) {
            BaseFullChunk neighbor = mock(BaseFullChunk.class);
            when(level.getChunkIfLoaded(0, 1)).thenReturn(neighbor);
            when(neighbor.isGenerated()).thenReturn(generated);
        }

        // 珍珠未越过 Z=16，但两个回退位置的玩家碰撞箱都会跨界。
        Vector3 start = new Vector3(9.5, 64.62, 15.8);
        throwPearl(start, new Vector3(1.5, 0, 0));

        if (generated) {
            assertEquals(start, destination());
        } else {
            verify(shooter, never()).teleport(any(Vector3.class), eq(TeleportCause.ENDER_PEARL));
            verify(shooter, never()).attack(any(EntityDamageEvent.class));
        }
        verify(level, never()).getChunk(anyInt(), anyInt(), anyBoolean());
    }

    @Test
    void deepSlitDoesNotTeleportOrDamageShooter() {
        tunnel(9, 12);
        throwPearl(new Vector3(7.5, 64.62, 10.5), new Vector3(1.5, 0, 0));
        verify(shooter, never()).teleport(any(Vector3.class), eq(TeleportCause.ENDER_PEARL));
        verify(shooter, never()).attack(any(EntityDamageEvent.class));
        verify(level, never()).addLevelEvent(any(Vector3.class), anyInt());
    }

    @Test
    void pearlSpawnEventIdentifiesEndermiteAndThrower() {
        blocks.put(new BlockVector3(10, 63, 10), Block.STONE);
        var server = MockServer.get();
        var plugins = server.getPluginManager();
        doAnswer(call -> {
            CreatureSpawnEvent event = call.getArgument(0);
            event.setCancelled();
            return null;
        }).when(plugins).callEvent(any(CreatureSpawnEvent.class));

        boolean mobsFromBlocks = server.mobsFromBlocks;
        try (var random = mockStatic(Utils.class, CALLS_REAL_METHODS)) {
            server.mobsFromBlocks = true;
            random.when(() -> Utils.rand(1, 20)).thenReturn(5);
            throwPearl(new Vector3(10.5, 65.62, 10.5), new Vector3(0, -1.5, 0));
        } finally {
            server.mobsFromBlocks = mobsFromBlocks;
        }

        var spawn = ArgumentCaptor.forClass(CreatureSpawnEvent.class);
        verify(plugins).callEvent(spawn.capture());
        assertEquals(EntityEndermite.NETWORK_ID, spawn.getValue().getEntityNetworkId());
        assertEquals(CreatureSpawnEvent.SpawnReason.ENDER_PEARL, spawn.getValue().getReason());
        assertSame(shooter, spawn.getValue().getCreator());
    }

    @Test
    void cancelledTeleportDoesNotDamageShooter() {
        when(shooter.teleport(any(Vector3.class), eq(TeleportCause.ENDER_PEARL))).thenReturn(false);
        blocks.put(new BlockVector3(10, 63, 10), Block.STONE);
        throwPearl(new Vector3(10.5, 65.62, 10.5), new Vector3(0, -1.5, 0));
        assertEquals(new Vector3(10.5, 64, 10.5), destination());
        verify(shooter, never()).attack(any(EntityDamageEvent.class));
        verify(level, never()).addLevelEvent(any(Vector3.class), anyInt());
    }

    @ParameterizedTest
    @CsvSource({"64.62, 1.2, -0.9", "65.62, 0.9, -1.2"})
    void railDoesNotDisplaceLanding(double startY, double speedX, double speedY) {
        blocks.put(new BlockVector3(10, 63, 10), Block.STONE);
        blocks.put(new BlockVector3(10, 64, 10), Block.RAIL);
        throwPearl(new Vector3(9.5, startY, 10.5), new Vector3(speedX, speedY, 0));
        assertEquals(new Vector3(10.5, 64, 10.5), destination());
    }

    @ParameterizedTest
    @CsvSource({"false, false, 1", "true, false, 1", "false, true, 1", "false, true, 1.5", "false, false, 0.5"})
    void ceilingFitsBodyAfterTeleport(boolean swimming, boolean crawling, float scale) {
        when(shooter.isSwimming()).thenReturn(swimming);
        when(shooter.isCrawling()).thenReturn(crawling);
        when(shooter.getScale()).thenReturn(scale);
        blocks.put(new BlockVector3(10, 65, 10), Block.STONE);
        throwPearl(new Vector3(10.5, 63.42, 10.5), new Vector3(0, 1.5, 0));
        assertEquals(65 - 1.8 * scale, destination().y, 1e-6);
    }

    @Test
    void scaledWidthIncludesAdjacentCeiling() {
        when(shooter.getScale()).thenReturn(2f);
        blocks.put(new BlockVector3(11, 65, 10), Block.STONE);
        EntityEnderPearl pearl = new EntityEnderPearl(
                chunk, Entity.getDefaultNBT(new Vector3(10.5, 64, 10.5)), shooter);
        Vector3 dest = pearl.resolveTeleportDestination();
        assertNotNull(dest);
        assertEquals(65 - 3.6, dest.y, 1e-6);
    }
}
