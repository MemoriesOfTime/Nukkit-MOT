package cn.nukkit.level;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.command.CommandSender;
import cn.nukkit.command.defaults.WorldCommand;
import cn.nukkit.event.entity.EntityLevelChangeEvent;
import cn.nukkit.event.player.PlayerQuitEvent;
import cn.nukkit.event.player.PlayerTeleportEvent;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.level.format.anvil.Anvil;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.Flat;
import cn.nukkit.level.generator.task.GenerationTask;
import cn.nukkit.level.generator.task.PopulationTask;
import cn.nukkit.level.tickingarea.TickingArea;
import cn.nukkit.level.tickingarea.manager.SimpleTickingAreaManager;
import cn.nukkit.level.tickingarea.storage.TickingAreaStorage;
import cn.nukkit.network.SourceInterface;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.TextPacket;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.ServerScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LevelThreadOwnershipTest {
    private final CountDownLatch ticking = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final Semaphore ticks = new Semaphore(0);
    private final AtomicInteger generated = new AtomicInteger();
    private Level level;

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @BeforeEach
    void setUp(@TempDir Path world) throws Exception {
        MockServer.reset();
        Server server = Server.getInstance();
        Thread primary = Thread.currentThread();
        when(server.getLanguage()).thenReturn(new BaseLang("eng"));
        when(server.getScheduler()).thenReturn(mock(ServerScheduler.class));
        when(server.isPrimaryThread()).thenAnswer(call -> Thread.currentThread() == primary);
        when(server.getBaseTickRate()).thenReturn(1);
        Anvil.generate(world + "/", "owner", 0L, Flat.class);
        this.level = new Level(server, "owner", world + "/", Anvil.class) {
            @Override
            public void generateChunkCallback(int x, int z, BaseFullChunk chunk) {
                generated.incrementAndGet();
                super.generateChunkCallback(x, z, chunk);
            }

            @Override
            public void doTick(int currentTick) {
                ticks.release();
                ticking.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("test tick blocked");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
            }
        };
        level.setDimensionData(DimensionData.LEGACY_DIMENSION);
        level.gameRules = GameRules.getDefault();
    }

    @AfterEach
    void tearDown() {
        release.countDown();
        level.close();
    }

    @Test
    void tickingAreaChangesWaitForTheLevelThread() throws Exception {
        var manager = tickingAreaManager();
        var area = new TickingArea("test", level.getName(), new TickingArea.ChunkPos(42, -9));
        level.startLevelThread();
        assertTrue(ticking.await(5, TimeUnit.SECONDS));
        manager.addTickingArea(area);
        assertFalse(level.isChunkLoaded(42, -9));
        release.countDown();
        level.scheduleSyncTaskAndWait(() -> {
            assertTrue(level.isChunkLoaded(42, -9));
            assertTrue(level.isChunkInUse(42, -9));
        }).get(5, TimeUnit.SECONDS);

        manager.removeTickingArea("test");
        level.scheduleSyncTaskAndWait(() -> {
            assertFalse(level.isChunkInUse(42, -9));
            assertTrue(level.isUnloadChunkRequested(Level.chunkHash(42, -9)));
        }).get(5, TimeUnit.SECONDS);
    }

    @Test
    void removingLastAreaRetriesAfterTheLevelQueueDrains() throws Exception {
        var manager = tickingAreaManager();
        manager.addTickingArea(new TickingArea("pinned", level.getName(), new TickingArea.ChunkPos(42, -9)));
        assertTrue(level.isChunkInUse(42, -9));
        level.startLevelThread();
        assertTrue(ticking.await(5, TimeUnit.SECONDS));
        var drained = new CountDownLatch(1024);
        for (int i = 0; i < 1024; i++) level.scheduleSyncTask(drained::countDown);

        manager.removeTickingArea("pinned");
        assertFalse(manager.containTickingArea("pinned"));
        assertTrue(level.isChunkInUse(42, -9));
        var retry = org.mockito.ArgumentCaptor.forClass(Runnable.class);
        verify(Server.getInstance().getScheduler()).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), retry.capture(), eq(1));

        release.countDown();
        assertTrue(drained.await(5, TimeUnit.SECONDS));
        retry.getValue().run();
        level.scheduleSyncTaskAndWait(() -> {
            assertFalse(level.isChunkInUse(42, -9));
            assertTrue(level.isUnloadChunkRequested(Level.chunkHash(42, -9)));
        }).get(5, TimeUnit.SECONDS);
    }

    @Test
    void queuedAreaRefreshDoesNotRestoreAnAreaRemovedOnTheOwner() throws Exception {
        var manager = tickingAreaManager();
        level.startLevelThread();
        assertTrue(ticking.await(5, TimeUnit.SECONDS));
        // 先入队的删除任务会在主线程提交添加之后、刷新之前执行。
        // The owner processes the queued removal after registration but before the refresh.
        var removal = level.scheduleSyncTaskAndWait(() -> manager.removeTickingArea("pending"));
        manager.addTickingArea(new TickingArea("pending", level.getName(), new TickingArea.ChunkPos(42, -9)));
        assertTrue(manager.containTickingArea("pending"));

        release.countDown();
        removal.get(5, TimeUnit.SECONDS);
        level.scheduleSyncTaskAndWait(() -> {
            assertFalse(manager.containTickingArea("pending"));
            assertFalse(level.isChunkInUse(42, -9));
            assertFalse(level.isChunkLoaded(42, -9));
        }).get(5, TimeUnit.SECONDS);
    }

    private SimpleTickingAreaManager tickingAreaManager() {
        var levels = new HashMap<Integer, Level>();
        levels.put(level.getId(), level);
        when(Server.getInstance().getLevels()).thenReturn(levels);
        var storage = mock(TickingAreaStorage.class);
        when(storage.supportsLevel(level)).thenReturn(true);
        return new SimpleTickingAreaManager(storage);
    }

    @Test
    void capacityCannotMoveWorkOntoThePrimaryThread() throws Exception {
        level.startLevelThread();
        assertTrue(ticking.await(5, TimeUnit.SECONDS));
        AtomicInteger completed = new AtomicInteger();
        CountDownLatch drained = new CountDownLatch(1024);
        for (int i = 0; i < 1024; i++) {
            level.scheduleSyncTask(() -> {
                if (level.isOwnThread()) completed.incrementAndGet();
                drained.countDown();
            });
        }
        assertThrows(RejectedExecutionException.class, () -> level.scheduleSyncTask(completed::incrementAndGet));
        var overflow = level.scheduleSyncTaskAndWait(completed::incrementAndGet);
        assertInstanceOf(RejectedExecutionException.class, assertThrows(CompletionException.class, overflow::join).getCause());
        Player player = mock(Player.class);
        TextPacket packet = new TextPacket();
        for (int i = 0; i < 8192; i++) level.addSyncPacketToQueue(player, packet);
        assertThrows(RejectedExecutionException.class, () -> level.addSyncPacketToQueue(player, packet));
        verify(player, never()).handleDataPacket(any());
        assertEquals(0, completed.get());
        release.countDown();
        assertTrue(drained.await(5, TimeUnit.SECONDS));
        assertEquals(1024, completed.get());
    }

    @Test
    void acceptedWorkCanWaitOutAFullQueueAfterStartup() throws Exception {
        ServerScheduler scheduler = Server.getInstance().getScheduler();
        BlockingQueue<Runnable> primary = new LinkedBlockingQueue<>();
        doAnswer(call -> {
            primary.add(call.getArgument(1));
            return null;
        }).when(scheduler).scheduleTask(eq(InternalPlugin.INSTANCE), any(Runnable.class));
        doAnswer(call -> {
            primary.add(call.getArgument(1));
            return null;
        }).when(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), any(Runnable.class), eq(1));
        BlockingQueue<Thread> owners = new LinkedBlockingQueue<>();
        var accepted = CompletableFuture.supplyAsync(() ->
                level.scheduleSyncTaskAndWait(() -> owners.add(Thread.currentThread()))).get(5, TimeUnit.SECONDS);
        level.startLevelThread();
        assertTrue(ticking.await(5, TimeUnit.SECONDS));
        CountDownLatch drained = new CountDownLatch(1024);
        for (int i = 0; i < 1024; i++) level.scheduleSyncTask(drained::countDown);
        primary.remove().run();
        level.runGenerationCallbacks(() -> owners.add(Thread.currentThread()));
        assertFalse(accepted.isDone());
        assertEquals(2, primary.size());
        assertFalse(level.tryScheduleSyncTask(() -> fail("maintenance must not run")));
        release.countDown();
        assertTrue(drained.await(5, TimeUnit.SECONDS));
        primary.remove().run();
        primary.remove().run();
        accepted.get(5, TimeUnit.SECONDS);
        assertSame(level.getLevelThread(), owners.poll(5, TimeUnit.SECONDS));
        assertSame(level.getLevelThread(), owners.poll(5, TimeUnit.SECONDS));
    }

    @Test
    void worldCommandDoesNotWaitForTheThreadRequestingDispatch() throws Exception {
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission(anyString())).thenReturn(true);
        when(sender.getName()).thenReturn("block");
        Level target = mock(Level.class);
        Position spawn = new Position(640, 4, 128, target);
        when(target.getSafeSpawn()).thenReturn(spawn);
        BlockingQueue<Thread> owners = new LinkedBlockingQueue<>();
        Player player = new TransferPlayer() {
            @Override
            public boolean teleport(Position pos, PlayerTeleportEvent.TeleportCause cause) {
                assertSame(spawn, pos);
                owners.add(Thread.currentThread());
                return true;
            }
        };
        player.setLevel(level);
        when(Server.getInstance().getPlayer("visitor")).thenReturn(player);
        when(Server.getInstance().getLevelByName("target")).thenReturn(target);

        WorldCommand command = new WorldCommand("world");
        String[] args = {"target", "visitor"};
        assertTrue(command.execute(sender, "world", args));
        assertSame(Thread.currentThread(), owners.remove());
        level.startLevelThread();
        assertTrue(ticking.await(5, TimeUnit.SECONDS));
        assertTrue(command.execute(sender, "world", args));
        assertTrue(owners.isEmpty());
        for (int i = 0; i < 1023; i++) level.scheduleSyncTask(() -> {});
        assertFalse(command.execute(sender, "world", args));
        release.countDown();
        assertSame(level.getLevelThread(), owners.poll(5, TimeUnit.SECONDS));
        assertTrue(owners.isEmpty());
    }

    @Test
    void reentrantQuitListenerCannotTearDownBeforeTheDisconnectSave() {
        TransferPlayer player = new TransferPlayer();
        player.setLevel(level);
        player.enableSave();
        release.countDown();
        level.startLevelThread();
        var plugins = Server.getInstance().getPluginManager();
        doAnswer(call -> {
            player.close("", "", false);
            return null;
        }).when(plugins).callEvent(any(PlayerQuitEvent.class));
        player.close("", "", false);
        assertTrue(player.closed);
        assertEquals(1, player.saves.size());
        assertSame(level.getLevelThread(), player.saves.remove());
    }

    @Test
    void queueSaturationDefersDisconnectSaveUntilBeforeTeardown() throws Exception {
        TransferPlayer player = new TransferPlayer();
        player.setLevel(level);
        player.enableSave();
        level.startLevelThread();
        assertTrue(ticking.await(5, TimeUnit.SECONDS));
        CountDownLatch drained = new CountDownLatch(1024);
        for (int i = 0; i < 1024; i++) level.scheduleSyncTask(drained::countDown);
        player.close("", "", false);
        assertTrue(player.saves.isEmpty());
        assertFalse(player.closed);
        var retry = org.mockito.ArgumentCaptor.forClass(Runnable.class);
        verify(Server.getInstance().getScheduler()).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), retry.capture(), eq(1));
        release.countDown();
        assertTrue(drained.await(5, TimeUnit.SECONDS));
        retry.getValue().run();
        assertTrue(player.closed);
        assertSame(level.getLevelThread(), player.saves.remove());
        assertTrue(player.saves.isEmpty());
    }

    @Test
    void restartFinishesOldWorkOnItsOwnerBeforeRunningNewWork() throws Exception {
        assertTrue(level.isOwnThread());
        assertFalse(CompletableFuture.supplyAsync(level::isOwnThread).get(5, TimeUnit.SECONDS));
        level.startLevelThread();
        assertTrue(ticking.await(5, TimeUnit.SECONDS));
        assertFalse(level.isOwnThread());
        Thread old = level.getLevelThread();
        BlockingQueue<Thread> owners = new LinkedBlockingQueue<>();
        var first = level.scheduleSyncTaskAndWait(() -> {
            assertTrue(level.isOwnThread(), "the retiring level thread still owns queued work");
            owners.add(Thread.currentThread());
        });
        Thread stopper = new Thread(level::stopLevelThread);
        stopper.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (stopper.getState() != Thread.State.TIMED_WAITING && System.nanoTime() < deadline) {
            Thread.sleep(1);
        }
        assertEquals(Thread.State.TIMED_WAITING, stopper.getState());
        release.countDown();
        stopper.join(5000);
        assertFalse(stopper.isAlive());
        assertTrue(first.isDone());
        first.get(1, TimeUnit.SECONDS);
        assertFalse(old.isAlive());
        assertTrue(level.isOwnThread());
        level.startLevelThread();
        level.scheduleSyncTaskAndWait(() -> owners.add(Thread.currentThread())).get(5, TimeUnit.SECONDS);
        assertSame(old, owners.remove());
        assertSame(level.getLevelThread(), owners.remove());
        assertTrue(owners.isEmpty());
    }

    @Test
    void disabledParallelismRetainsGenerationAndPopulationOverrides() {
        BaseFullChunk center = level.getChunk(0, 0, true);
        center.setGenerated();
        new GenerationTask(level, center).onCompletion(Server.getInstance());
        assertEquals(1, generated.getAndSet(0));
        new PopulationTask(level, center).onCompletion(Server.getInstance());
        assertEquals(9, generated.get());
    }

    @Test
    void transferFromALevelOnPrimaryWaitsForItsLastUpdate() throws Exception {
        TransferPlayer player = new TransferPlayer();
        Level source = player.getLevel();
        BlockingQueue<Runnable> callbacks = new LinkedBlockingQueue<>();
        doAnswer(call -> {
            callbacks.add(call.getArgument(0));
            return null;
        }).when(source).scheduleSyncTask(any());
        release.countDown();
        level.startLevelThread();
        Position destination = new Position(640, 4, 128, level);
        var move = CompletableFuture.supplyAsync(() -> player.setPosition(destination));
        Runnable fence = callbacks.poll(3, TimeUnit.SECONDS);
        assertNotNull(fence);
        assertSame(source, player.getLevel());
        assertFalse(move.isDone());
        fence.run();
        assertTrue(move.get(5, TimeUnit.SECONDS));
        assertSame(level, player.getLevel());
        level.removeEntity(player);
    }

    @Test
    void cancelledTransferReleasesOwnershipAndAllowsRoundTrip() {
        TransferPlayer player = new TransferPlayer();
        Level source = player.level;
        release.countDown();
        level.startLevelThread();
        var plugins = Server.getInstance().getPluginManager();
        doAnswer(call -> {
            call.<EntityLevelChangeEvent>getArgument(0).setCancelled();
            return null;
        }).doNothing().when(plugins).callEvent(any(EntityLevelChangeEvent.class));
        Position destination = new Position(640, 4, 128, level);
        assertFalse(player.setPosition(destination));
        assertSame(source, player.level);
        assertFalse(player.isChangingLevel());
        assertTrue(player.setPosition(destination));
        assertTrue(player.setPosition(new Position(128, 4, 128, source)));
        assertFalse(player.isChangingLevel());
        assertSame(source, player.level);
        assertFalse(level.getPlayers().containsValue(player));
    }

    @Test
    void closeDuringTransferDoesNotRepublishAClosedPlayer() {
        TransferPlayer player = new TransferPlayer();
        release.countDown();
        level.startLevelThread();
        player.onSwitch = () -> player.close("", "", false);
        assertFalse(player.setPosition(new Position(640, 4, 128, level)));
        assertFalse(player.isChangingLevel());
        assertFalse(player.isConnected());
        assertTrue(player.isClosed());
        assertFalse(level.getPlayers().containsValue(player));
    }

    @Test
    void targetCannotSeeOldCoordinatesOrHandlePacketsDuringTransfer() throws Exception {
        TransferPlayer player = new TransferPlayer();
        release.countDown();
        level.startLevelThread();
        assertTrue(ticking.await(5, TimeUnit.SECONDS));
        player.onSwitch = () -> {
            level.addSyncPacketToQueue(player, new TextPacket());
            ticks.drainPermits();
            try {
                assertTrue(ticks.tryAcquire(2, 5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            assertTrue(player.networkPositions.isEmpty());
            assertTrue(player.packetPositions.isEmpty());
        };
        assertTrue(player.setPosition(new Position(640, 4, 128, level)));
        assertEquals(640, player.networkPositions.poll(5, TimeUnit.SECONDS));
        assertEquals(640, player.packetPositions.poll(5, TimeUnit.SECONDS));
        level.removeEntity(player);
    }

    @Test
    void packetsAcceptedBeforeTransferStayAheadOfNewArrivals() throws Exception {
        BlockingQueue<DataPacket> received = new LinkedBlockingQueue<>();
        TransferPlayer player = new TransferPlayer() {
            @Override
            public void handleDataPacket(DataPacket packet) {
                received.add(packet);
            }
        };
        Level target = player.level;
        player.setLevel(level);
        TextPacket first = new TextPacket();
        TextPacket second = new TextPacket();
        release.countDown();
        level.startLevelThread();
        assertTrue(ticking.await(5, TimeUnit.SECONDS));
        level.scheduleSyncTaskAndWait(() -> {
            level.addSyncPacketToQueue(player, first);
            level.addSyncPacketToQueue(player, second);
            assertTrue(player.setPosition(new Position(640, 4, 128, target)));
            assertTrue(player.isPacketProcessingPaused(), "new traffic must wait for the old queue");
        }).get(5, TimeUnit.SECONDS);
        ticks.drainPermits();
        assertTrue(ticks.tryAcquire(2, 5, TimeUnit.SECONDS));
        assertTrue(received.isEmpty());
        player.drainTransferPackets();
        assertSame(first, received.remove());
        assertSame(second, received.remove());
        assertTrue(received.isEmpty());
        assertFalse(player.isPacketProcessingPaused());
    }

    @Test
    void cancelledTransferDrainsAcceptedPacketsOnTheOriginalOwner() throws Exception {
        TransferPlayer player = new TransferPlayer();
        Position target = new Position(640, 4, 128, player.level);
        player.setLevel(level);
        level.addEntity(player);
        var plugins = Server.getInstance().getPluginManager();
        doAnswer(call -> {
            call.<EntityLevelChangeEvent>getArgument(0).setCancelled();
            return null;
        }).when(plugins).callEvent(any(EntityLevelChangeEvent.class));
        release.countDown();
        level.startLevelThread();
        assertTrue(ticking.await(5, TimeUnit.SECONDS));
        level.scheduleSyncTaskAndWait(() -> {
            level.addSyncPacketToQueue(player, new TextPacket());
            assertFalse(player.setPosition(target));
            assertTrue(player.isPacketProcessingPaused());
        }).get(5, TimeUnit.SECONDS);
        assertEquals(128, player.packetPositions.poll(5, TimeUnit.SECONDS));
        level.scheduleSyncTaskAndWait(() -> {}).get(5, TimeUnit.SECONDS);
        assertSame(level, player.level);
        assertFalse(player.isPacketProcessingPaused());
        assertTrue(player.packetPositions.isEmpty());
        level.removeEntity(player);
    }

    @Test
    void fullQueueCannotLeaveATransferredPlayerPermanentlyPaused() throws Exception {
        TransferPlayer player = new TransferPlayer();
        Position target = new Position(640, 4, 128, player.level);
        player.setLevel(level);
        TransferPlayer other = new TransferPlayer();
        other.setLevel(level);
        TextPacket packet = new TextPacket();
        release.countDown();
        level.startLevelThread();
        assertTrue(ticking.await(5, TimeUnit.SECONDS));
        level.scheduleSyncTaskAndWait(() -> {
            for (int i = 0; i < 8192; i++) level.addSyncPacketToQueue(other, packet);
            assertThrows(RejectedExecutionException.class, () -> level.addSyncPacketToQueue(player, packet));
            assertTrue(player.setPosition(target));
            assertFalse(player.isPacketProcessingPaused());
        }).get(5, TimeUnit.SECONDS);
        ticks.drainPermits();
        assertTrue(ticks.tryAcquire(2, 5, TimeUnit.SECONDS));
        assertEquals(8192, other.packetPositions.size());
        assertThrows(RejectedExecutionException.class, () -> level.addSyncPacketToQueue(player, packet));
        assertTrue(player.packetPositions.isEmpty());
    }

    @Test
    void aSecondTransferLeavesRemainingPacketsForTheNewOwner() throws Exception {
        CountDownLatch returned = new CountDownLatch(1);
        TransferPlayer player = new TransferPlayer() {
            final Level original = this.level;

            @Override
            public void handleDataPacket(DataPacket packet) {
                super.handleDataPacket(packet);
                if (this.level != original && setPosition(new Position(128, 4, 128, original))) {
                    returned.countDown();
                }
            }
        };
        Level source = player.level;
        release.countDown();
        level.startLevelThread();
        player.onSwitch = () -> {
            if (player.level == level) {
                assertTrue(player.deferTransferPacket(new TextPacket()));
                assertTrue(player.deferTransferPacket(new TextPacket()));
            }
        };
        assertTrue(player.setPosition(new Position(640, 4, 128, level)));
        assertTrue(returned.await(5, TimeUnit.SECONDS));
        level.scheduleSyncTaskAndWait(() -> {}).get(5, TimeUnit.SECONDS);
        assertSame(source, player.level);
        assertEquals(640, player.packetPositions.remove());
        assertTrue(player.packetPositions.isEmpty());
        assertTrue(player.isPacketProcessingPaused());
        player.drainTransferPackets();
        assertEquals(128, player.packetPositions.remove());
        assertFalse(player.isPacketProcessingPaused());
    }

    private static class TransferPlayer extends Player {
        final BlockingQueue<Integer> networkPositions = new LinkedBlockingQueue<>();
        final BlockingQueue<Integer> packetPositions = new LinkedBlockingQueue<>();
        final BlockingQueue<Thread> saves = new LinkedBlockingQueue<>();
        Runnable onSwitch = () -> {};

        TransferPlayer() {
            super(mock(SourceInterface.class), 1L, new InetSocketAddress("127.0.0.1", 19199));
            loggedIn = true;
            spawned = true;
            publishSpawnInitCompleted();
            x = 128;
        }

        void enableSave() { username = "test"; }
        @Override public void save() {
            assertFalse(closed);
            saves.add(Thread.currentThread());
        }
        @Override protected void preSwitchLevel() {}
        @Override protected void afterSwitchLevel() { onSwitch.run(); }
        @Override protected void checkChunks() {}
        @Override public void checkNetwork() { networkPositions.add(getFloorX()); }
        @Override public void handleDataPacket(DataPacket packet) { packetPositions.add(getFloorX()); }
    }

    @Test
    void throttledTicksStillUpdateSpawnedPlayers() throws Exception {
        Player player = ChunkLifecycleFixture.player(level);
        player.spawned = true;
        when(player.isSpawnInitCompleted()).thenReturn(true);
        level.getPlayers().put(player.getId(), player);
        level.setTickRate(4);
        level.tickRateCounter = 4;
        level.startLevelThread();
        assertTrue(ticking.await(5, TimeUnit.SECONDS));
        verify(player, times(3)).onUpdate(anyInt());
    }
}
