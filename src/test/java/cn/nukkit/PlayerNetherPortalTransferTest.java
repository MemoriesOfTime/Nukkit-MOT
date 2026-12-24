package cn.nukkit;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockNetherPortal;
import cn.nukkit.entity.Entity;
import cn.nukkit.event.Event;
import cn.nukkit.event.entity.EntityPortalEnterEvent;
import cn.nukkit.event.player.PlayerTeleportEvent.TeleportCause;
import cn.nukkit.level.Level;
import cn.nukkit.level.Location;
import cn.nukkit.level.Position;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.vibration.VibrationManager;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.plugin.PluginManager;
import cn.nukkit.scheduler.AsyncTask;
import cn.nukkit.scheduler.ServerScheduler;
import cn.nukkit.utils.CollisionHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Queue;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PlayerNetherPortalTransferTest {

    private Player player;
    private CollisionHelper collisions;
    private MockedStatic<BlockNetherPortal> portals;
    private final Queue<AsyncTask> lookups = new ArrayDeque<>();
    private final Queue<Runnable> transfers = new ArrayDeque<>();

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        Server server = mock(Server.class);
        server.vanillaPortals = true;
        server.portalTicks = 80;
        when(server.isNetherAllowed()).thenReturn(true);
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));

        ServerScheduler scheduler = mock(ServerScheduler.class);
        when(server.getScheduler()).thenReturn(scheduler);
        doAnswer(invocation -> {
            lookups.add(invocation.getArgument(1));
            return null;
        }).when(scheduler).scheduleAsyncTask(eq(InternalPlugin.INSTANCE), any(AsyncTask.class));
        doAnswer(invocation -> {
            transfers.add(invocation.getArgument(1));
            return null;
        }).when(scheduler).scheduleTask(eq(InternalPlugin.INSTANCE), any(Runnable.class));

        player = mock(Player.class);
        Field serverField = Entity.class.getDeclaredField("server");
        serverField.setAccessible(true);
        serverField.set(player, server);
        when(player.getServer()).thenReturn(server);
        when(player.isOnline()).thenReturn(true);
        when(player.isAlive()).thenReturn(true);
        player.level = mock(Level.class);
        player.boundingBox = new SimpleAxisAlignedBB(0, 64, 0, 0.6, 65.8, 0.6);
        collisions = mock(CollisionHelper.class);
        when(player.getCollisionHelper()).thenReturn(collisions);
        doCallRealMethod().when(player).checkBlockCollision();
        portals = mockStatic(BlockNetherPortal.class, call -> {
            String name = call.getMethod().getName();
            if (name.equals("isPortalDestinationReady") || name.equals("isPortalLoaded")
                    || name.equals("isYInRange") || name.equals("usablePortalChunk")) {
                return call.callRealMethod();
            }
            return RETURNS_DEFAULTS.answer(call);
        });
    }

    @AfterEach
    void tearDown() {
        if (portals != null) {
            portals.close();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ready", "left", "spectator", "teleport", "immediate"})
    void pendingEndTransferRequiresContinuousPortalContact(String state) {
        Level end = prepareEndPortal(true, false);
        when(end.populateChunk(anyInt(), anyInt(), eq(true))).thenReturn(false, true);
        player.checkBlockCollision();
        verify(player, never()).teleport(any(Position.class), eq(TeleportCause.END_PORTAL));
        switch (state) {
            case "left" -> when(collisions.getCollisionBlocks()).thenReturn(new Block[0]);
            case "spectator" -> when(player.isSpectator()).thenReturn(true);
            case "teleport", "immediate" -> {
                enableRealTeleports();
                teleportAway(state.equals("immediate"), TeleportCause.PLUGIN);
            }
        }
        player.checkBlockCollision();
        verify(player, times(state.equals("ready") ? 1 : 0)).teleport(any(Position.class), eq(TeleportCause.END_PORTAL));
        verify(player.getServer().getPluginManager()).callEvent(isA(EntityPortalEnterEvent.class));
        verify(player.getServer().getScheduler(), never()).scheduleDelayedTask(any(), any(Runnable.class), anyInt());
    }

    @ParameterizedTest
    @CsvSource({"false,false", "true,true", "true,false"})
    void endPlatformRequiresArrivalAtOriginalDestination(boolean accepted, boolean redirected) {
        Level end = prepareEndPortal(accepted, redirected);
        player.checkBlockCollision();
        verify(player).teleport(any(Position.class), eq(TeleportCause.END_PORTAL));
        verify(end, times(accepted && !redirected ? 100 : 0)).setBlockAt(anyInt(), anyInt(), anyInt(), anyInt());
        assertEquals(accepted && !redirected, player.namedTag.getBoolean("HasEnteredEnd"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void returningPlayerKeepsPlatformEvenWithoutAchievements(boolean legacyAchievement) {
        Level origin = player.level;
        Level end = prepareEndPortal(true, false);
        when(player.hasAchievement("theEnd")).thenReturn(legacyAchievement);
        player.checkBlockCollision();
        verify(end, times(legacyAchievement ? 0 : 100)).setBlockAt(anyInt(), anyInt(), anyInt(), anyInt());

        leavePortal();
        player.level = origin;
        player.namedTag = player.namedTag.clone();
        when(player.hasAchievement("theEnd")).thenReturn(false);
        when(collisions.getCollisionBlocks()).thenReturn(new Block[]{Block.get(Block.END_PORTAL)});
        player.checkBlockCollision();
        verify(player, times(2)).teleport(any(Position.class), eq(TeleportCause.END_PORTAL));
        verify(end, times(legacyAchievement ? 0 : 100)).setBlockAt(anyInt(), anyInt(), anyInt(), anyInt());
    }

    private Level prepareEndPortal(boolean accepted, boolean redirected) {
        player.namedTag = new CompoundTag();
        Server server = player.getServer();
        server.endEnabled = true;
        when(player.getLevel()).thenAnswer(call -> player.level);
        Level end = mock(Level.class);
        when(server.getLevelByName("the_end")).thenReturn(end);
        when(end.getProvider()).thenReturn(mock(LevelProvider.class));
        when(end.populateChunk(anyInt(), anyInt(), eq(true))).thenReturn(true);
        when(collisions.getCollisionBlocks()).thenReturn(new Block[]{Block.get(Block.END_PORTAL)});
        when(player.teleport(any(Position.class), eq(TeleportCause.END_PORTAL))).thenAnswer(call -> {
            Position destination = call.getArgument(0);
            if (accepted) {
                player.level = end;
                player.x = redirected ? 500 : destination.x;
                player.y = destination.y + 0.00001;
                player.z = destination.z;
            }
            return accepted;
        });
        return end;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void leavingPortalInSameWorldCancelsPendingTransfer(boolean lookupAlreadyFinished) {
        Position target = enterPortal();
        scheduleTransfer();
        if (lookupAlreadyFinished) {
            lookups.remove().onRun();
        }

        leavePortal();
        if (!lookupAlreadyFinished) {
            lookups.remove().onRun();
        }
        transfers.remove().run();

        portals.verify(() -> BlockNetherPortal.findNearestPortal(target));
        portals.verify(() -> BlockNetherPortal.spawnPortalAndGetPosition(any()), never());
        verify(player, never()).teleport(any(Position.class), eq(TeleportCause.NETHER_PORTAL));
        assertNull(player.portalPos);
        assertEquals(0, player.inPortalTicks);
    }

    @ParameterizedTest
    @CsvSource({
            "false, false, false", "true, false, false",
            "false, true, false", "true, true, false",
            "false, true, true", "true, true, true"
    })
    void successfulTeleportCancelsTransferBeforeCollisionUpdate(boolean immediate, boolean lookupFinished, boolean noEvent) {
        enableRealTeleports();
        enterPortal();
        scheduleTransfer();
        if (lookupFinished) {
            lookups.remove().onRun();
        }

        teleportAway(immediate, noEvent ? null : TeleportCause.PLUGIN);
        assertEquals(100, player.x);
        if (!lookupFinished) {
            lookups.remove().onRun();
        }
        transfers.remove().run();

        portals.verify(() -> BlockNetherPortal.spawnPortalAndGetPosition(any()), never());
        verify(player, never()).teleport(any(Position.class), eq(TeleportCause.NETHER_PORTAL));
        assertNull(player.portalPos);
        assertEquals(0, player.inPortalTicks);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void teleportFromPortalEnterEventDoesNotConsumeAnotherCountdown(boolean immediate) {
        enableRealTeleports();
        enterPortal();
        PluginManager pluginManager = player.getServer().getPluginManager();
        doAnswer(invocation -> {
            teleportAway(immediate, TeleportCause.PLUGIN);
            return null;
        }).when(pluginManager).callEvent(any(EntityPortalEnterEvent.class));

        player.inPortalTicks = 79;
        player.checkBlockCollision();

        assertEquals(100, player.x);
        assertNull(player.portalPos);
        assertEquals(0, player.inPortalTicks);
        assertTrue(lookups.isEmpty());
        assertTrue(transfers.isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"false, false", "true, false", "false, true", "true, true"})
    void unsuccessfulTeleportPreservesPendingAttempt(boolean immediate, boolean cancelledByEvent) {
        enableRealTeleports();
        Position target = enterPortal();
        scheduleTransfer();
        if (cancelledByEvent) {
            PluginManager pluginManager = player.getServer().getPluginManager();
            doAnswer(invocation -> {
                invocation.<Event>getArgument(0).setCancelled();
                return null;
            }).when(pluginManager).callEvent(any(Event.class));
        } else {
            when(player.setPositionAndRotation(any(Vector3.class), anyDouble(), anyDouble(), anyDouble())).thenReturn(false);
        }

        teleportAway(immediate, TeleportCause.PLUGIN);

        assertEquals(0, player.x);
        assertSame(target, player.portalPos);
        assertEquals(81, player.inPortalTicks);
        finishLookup();
        portals.verify(() -> BlockNetherPortal.spawnPortalAndGetPosition(target));
        verify(player).teleport(target.add(1.5, 1, 0.5), TeleportCause.NETHER_PORTAL);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void oldCallbackPreservesNewPortalAttempt(boolean changeWorld) {
        enterPortal();
        scheduleTransfer();
        leavePortal();
        if (changeWorld) {
            player.level = mock(Level.class);
        }
        Position nextTarget = enterPortal();

        finishLookup();

        assertSame(nextTarget, player.portalPos);
        assertEquals(40, player.inPortalTicks);
        portals.verify(() -> BlockNetherPortal.spawnPortalAndGetPosition(any()), never());
        verify(player, never()).teleport(any(Position.class), eq(TeleportCause.NETHER_PORTAL));

        scheduleTransfer();
        finishLookup();

        portals.verify(() -> BlockNetherPortal.spawnPortalAndGetPosition(nextTarget));
        verify(player).teleport(nextTarget.add(1.5, 1, 0.5), TeleportCause.NETHER_PORTAL);
        assertNull(player.portalPos);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void onlyNewestScheduledAttemptTransfersPlayer(boolean newerCompletesFirst) {
        enterPortal();
        scheduleTransfer();
        leavePortal();
        Position nextTarget = enterPortal();
        scheduleTransfer();
        lookups.remove().onRun();
        Runnable oldTransfer = transfers.remove();

        if (newerCompletesFirst) {
            finishLookup();
            oldTransfer.run();
        } else {
            oldTransfer.run();
            assertSame(nextTarget, player.portalPos);
            assertEquals(81, player.inPortalTicks);
            finishLookup();
        }

        portals.verify(() -> BlockNetherPortal.spawnPortalAndGetPosition(any()), times(1));
        verify(player, times(1)).teleport(any(Position.class), eq(TeleportCause.NETHER_PORTAL));
        verify(player).teleport(nextTarget.add(1.5, 1, 0.5), TeleportCause.NETHER_PORTAL);
        assertNull(player.portalPos);
        assertEquals(81, player.inPortalTicks);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void activeAttemptTransfersToExistingOrNewPortal(boolean portalExists) {
        enableRealTeleports();
        Position target = enterPortal();
        when(target.level.getVibrationManager()).thenReturn(mock(VibrationManager.class));
        doCallRealMethod().when(player).teleport(any(Position.class), eq(TeleportCause.NETHER_PORTAL));
        Position found = new Position(20, 70, 20, target.level);
        Position safe = new Position(20, 65, 20, target.level);
        if (portalExists) {
            portals.when(() -> BlockNetherPortal.findNearestPortal(target)).thenReturn(found);
            portals.when(() -> BlockNetherPortal.getSafePortal(found)).thenReturn(safe);
        }

        scheduleTransfer();
        finishLookup();

        portals.verify(() -> BlockNetherPortal.findNearestPortal(target));
        if (portalExists) {
            portals.verify(() -> BlockNetherPortal.spawnPortalAndGetPosition(any()), never());
            verify(player).teleport(safe, TeleportCause.NETHER_PORTAL);
        } else {
            portals.verify(() -> BlockNetherPortal.spawnPortalAndGetPosition(target));
            verify(player).teleport(target.add(1.5, 1, 0.5), TeleportCause.NETHER_PORTAL);
        }
        assertNull(player.portalPos);
        assertSame(target.level, player.level);
        assertEquals(81, player.inPortalTicks);
    }

    @ParameterizedTest
    @ValueSource(strings = {"offline", "dead", "changed-world"})
    void invalidPlayerCancelsCurrentAttempt(String state) {
        enterPortal();
        scheduleTransfer();
        switch (state) {
            case "offline" -> when(player.isOnline()).thenReturn(false);
            case "dead" -> when(player.isAlive()).thenReturn(false);
            case "changed-world" -> player.level = mock(Level.class);
            default -> throw new AssertionError(state);
        }

        finishLookup();

        portals.verify(() -> BlockNetherPortal.spawnPortalAndGetPosition(any()), never());
        verify(player, never()).teleport(any(Position.class), eq(TeleportCause.NETHER_PORTAL));
        assertNull(player.portalPos);
        assertEquals(0, player.inPortalTicks);
    }

    @Test
    void ungeneratedDestinationDefersTransferUntilGenerationCompletes() {
        Position target = new Position(10, 64, 10, mock(Level.class));
        BaseFullChunk chunk = mock(BaseFullChunk.class);
        when(chunk.isGenerated()).thenReturn(false);
        when(target.level.getChunk(anyInt(), anyInt(), eq(false))).thenReturn(chunk);
        when(target.level.getChunkIfLoaded(anyInt(), anyInt())).thenReturn(chunk);
        when(player.level.calculatePortalMirror(player)).thenReturn(target);
        when(collisions.getCollisionBlocks()).thenReturn(new Block[]{Block.get(Block.NETHER_PORTAL)});

        player.gamemode = Player.CREATIVE;
        player.inPortalTicks = 9;
        player.checkBlockCollision();
        assertSame(target, player.portalPos);
        verify(target.level, times(9)).generateChunk(anyInt(), anyInt(), eq(true));

        // At creative transfer tick (25), chunks are still generating: must defer and not spawn.
        player.inPortalTicks = 24;
        player.checkBlockCollision();
        assertTrue(lookups.isEmpty(), "async lookup must not run before destination chunks finish generating");
        portals.verify(() -> BlockNetherPortal.spawnPortalAndGetPosition(any()), never());
        verify(player, never()).teleport(any(Position.class), eq(TeleportCause.NETHER_PORTAL));
        assertSame(target, player.portalPos);
        assertEquals(24, player.inPortalTicks, "countdown stays poised to retry on the next tick");

        // Once generation completes, the next tick proceeds cleanly.
        when(chunk.isGenerated()).thenReturn(true);
        player.checkBlockCollision();
        assertEquals(1, lookups.size());
        finishLookup();

        portals.verify(() -> BlockNetherPortal.spawnPortalAndGetPosition(target));
        verify(player).teleport(target.add(1.5, 1, 0.5), TeleportCause.NETHER_PORTAL);
    }

    @Test
    void callbackRejectsSpawnWhenDestinationChunkUnloadsDuringLookup() {
        Position target = enterPortal();
        scheduleTransfer();
        lookups.remove().onRun();

        // Simulate destination chunk unloading while the async lookup was in flight.
        when(target.level.getChunkIfLoaded(anyInt(), anyInt())).thenReturn(null);
        transfers.remove().run();

        portals.verify(() -> BlockNetherPortal.spawnPortalAndGetPosition(any()), never());
        verify(player, never()).teleport(any(Position.class), eq(TeleportCause.NETHER_PORTAL));
        assertNull(player.portalPos);
        assertEquals(0, player.inPortalTicks);
    }

    @Test
    void callbackRejectsFoundPortalWhenFrameVanishesDuringLookup() {
        Position target = enterPortal();
        Position found = new Position(20, 70, 20, target.level);
        portals.when(() -> BlockNetherPortal.findNearestPortal(target)).thenReturn(found);
        scheduleTransfer();
        lookups.remove().onRun();

        // Frame block was broken before the main-thread callback executed.
        BaseFullChunk chunk = target.level.getChunkIfLoaded(found.getFloorX() >> 4, found.getFloorZ() >> 4);
        when(chunk.getBlockId(found.getFloorX() & 15, found.getFloorY(), found.getFloorZ() & 15)).thenReturn(Block.AIR);
        transfers.remove().run();

        portals.verify(() -> BlockNetherPortal.getSafePortal(any()), never());
        portals.verify(() -> BlockNetherPortal.spawnPortalAndGetPosition(any()), never());
        verify(player, never()).teleport(any(Position.class), eq(TeleportCause.NETHER_PORTAL));
        assertNull(player.portalPos);
        assertEquals(0, player.inPortalTicks);
    }

    @Test
    void netherReturnWorldRecordedOnlyAfterSuccessfulTransferAndClearedOnReturn() {
        enableRealTeleports();
        player.namedTag = new CompoundTag();
        Level overworld = player.level;
        when(overworld.getDimension()).thenReturn(Level.DIMENSION_OVERWORLD);
        when(overworld.getFolderName()).thenReturn("survival");

        Position netherTarget = enterPortal();
        when(netherTarget.level.getDimension()).thenReturn(Level.DIMENSION_NETHER);
        when(netherTarget.level.getVibrationManager()).thenReturn(mock(VibrationManager.class));
        doCallRealMethod().when(player).teleport(any(Position.class), eq(TeleportCause.NETHER_PORTAL));

        // Not written yet while merely warming up in the portal.
        assertFalse(player.namedTag.contains("NetherReturnWorld"));

        scheduleTransfer();
        finishLookup();
        assertEquals("survival", player.namedTag.getString("NetherReturnWorld"));
        assertSame(netherTarget.level, player.level);

        // Return trip back to overworld clears the tag after successful teleport.
        when(player.getServer().getLevelByName("survival")).thenReturn(overworld);
        Position overworldTarget = new Position(80, 64, 80, overworld);
        BaseFullChunk overworldChunk = mock(BaseFullChunk.class);
        when(overworldChunk.isGenerated()).thenReturn(true);
        when(overworld.getChunk(anyInt(), anyInt(), eq(false))).thenReturn(overworldChunk);
        when(overworld.getChunkIfLoaded(anyInt(), anyInt())).thenReturn(overworldChunk);
        when(netherTarget.level.calculatePortalMirror(player, overworld)).thenReturn(overworldTarget);

        player.inPortalTicks = 39;
        player.checkBlockCollision();
        assertSame(overworldTarget, player.portalPos);
        scheduleTransfer();
        finishLookup();

        assertSame(overworld, player.level);
        assertFalse(player.namedTag.contains("NetherReturnWorld"), "return world tag must be cleared after returning");
    }

    private Position enterPortal() {
        Position target = new Position(10, 64, 10, mock(Level.class));
        when(target.level.getMinBlockY()).thenReturn(0);
        when(target.level.getMaxBlockY()).thenReturn(127);
        BaseFullChunk chunk = mock(BaseFullChunk.class);
        when(chunk.isGenerated()).thenReturn(true);
        when(target.level.getChunk(anyInt(), anyInt(), eq(false))).thenReturn(chunk);
        when(target.level.getChunkIfLoaded(anyInt(), anyInt())).thenReturn(chunk);
        when(chunk.getBlockId(anyInt(), anyInt(), anyInt())).thenReturn(Block.NETHER_PORTAL);
        when(player.level.calculatePortalMirror(player)).thenReturn(target);
        when(collisions.getCollisionBlocks()).thenReturn(new Block[]{Block.get(Block.NETHER_PORTAL)});
        player.inPortalTicks = 39;
        player.checkBlockCollision();
        assertSame(target, player.portalPos);
        return target;
    }

    private void teleportAway(boolean immediate, TeleportCause cause) {
        Location destination = new Location(100, 80.5, 100, player.level);
        if (immediate) {
            player.teleportImmediate(destination, cause);
        } else {
            player.teleport(destination, cause);
        }
    }

    private void enableRealTeleports() {
        player.temporalVector = new Vector3();
        player.dummyBossBars = new HashMap<>();
        when(player.getLocation()).thenAnswer(invocation -> new Location(player.x, player.y, player.z, player.level));
        when(player.getLevel()).thenAnswer(invocation -> player.level);
        when(player.level.getVibrationManager()).thenReturn(mock(VibrationManager.class));
        when(player.setPositionAndRotation(any(Vector3.class), anyDouble(), anyDouble(), anyDouble()))
                .thenAnswer(invocation -> {
                    Position to = invocation.getArgument(0);
                    player.x = to.x;
                    player.y = to.y;
                    player.z = to.z;
                    player.level = to.level;
                    return true;
                });
        doCallRealMethod().when(player).checkTeleportDestination(any(Position.class));
        doCallRealMethod().when(player).teleport(any(Location.class), nullable(TeleportCause.class));
        doCallRealMethod().when(player).teleportImmediate(any(Location.class), nullable(TeleportCause.class));
    }

    private void scheduleTransfer() {
        player.inPortalTicks = 79;
        player.checkBlockCollision();
        assertFalse(lookups.isEmpty());
    }

    private void leavePortal() {
        when(collisions.getCollisionBlocks()).thenReturn(new Block[0]);
        player.checkBlockCollision();
    }

    private void finishLookup() {
        lookups.remove().onRun();
        transfers.remove().run();
    }
}
