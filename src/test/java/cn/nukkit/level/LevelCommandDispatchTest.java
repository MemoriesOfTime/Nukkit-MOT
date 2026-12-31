package cn.nukkit.level;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.command.CommandSender;
import cn.nukkit.command.SimpleCommandMap;
import cn.nukkit.command.defaults.GarbageCollectorCommand;
import cn.nukkit.command.defaults.ReloadCommand;
import cn.nukkit.command.defaults.SaveCommand;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.lang.TextContainer;
import cn.nukkit.network.SourceInterface;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.ServerScheduler;
import cn.nukkit.utils.ServerException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static cn.nukkit.level.ChunkLifecycleFixture.set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LevelCommandDispatchTest {
    private final ServerScheduler scheduler = mock(ServerScheduler.class);
    private final SimpleCommandMap commands = mock(SimpleCommandMap.class);
    private final CommandSender sender = mock(CommandSender.class);
    private final Queue<Runnable> primary = new ArrayDeque<>();
    private final List<String> messages = new ArrayList<>();
    private Server server;

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @BeforeEach
    void setup() {
        MockServer.reset();
        server = Server.getInstance();
        when(server.getLanguage()).thenReturn(new BaseLang("eng"));
        when(server.getScheduler()).thenReturn(scheduler);
        when(server.isPrimaryThread()).thenReturn(true);
        when(sender.getServer()).thenReturn(server);
        when(sender.getName()).thenReturn("test");
        when(sender.hasPermission(anyString())).thenReturn(true);
        doAnswer(call -> {
            messages.add(call.<TextContainer>getArgument(0).getText());
            return null;
        }).when(sender).sendMessage(any(TextContainer.class));
        doAnswer(call -> {
            primary.add(call.getArgument(1));
            return null;
        }).when(scheduler).scheduleTask(eq(InternalPlugin.INSTANCE), any(Runnable.class));
    }

    private Server parallelServer() throws Exception {
        Server parallel = mock(Server.class, CALLS_REAL_METHODS);
        set(parallel, "scheduler", scheduler);
        set(parallel, "parallelLevelTick", true);
        set(parallel, "commandMap", commands);
        return parallel;
    }

    @ParameterizedTest
    @ValueSource(strings = {"reload", "NUKKIT:RELOAD"})
    void levelThreadReleasesTheOwnerBeforeReloadCanWaitForItsSave(String line) throws Exception {
        Server parallel = parallelServer();
        doReturn(true).when(parallel).isLevelThread();
        when(commands.getCommand("nukkit:reload")).thenReturn(new ReloadCommand("reload"));

        assertTrue(parallel.dispatchCommandAndWait(sender, line, 1));
        verify(commands, never()).dispatch(any(), anyString());
        doReturn(true).when(parallel).isPrimaryThread();
        primary.remove().run();
        verify(commands).dispatch(sender, line);
        assertTrue(primary.isEmpty());
    }

    @Test
    void aTimedOutQueuedCommandCannotExecuteLater() throws Exception {
        Server parallel = parallelServer();
        assertFalse(parallel.dispatchCommandAndWait(sender, "difficulty 3", 1));
        primary.remove().run();
        verify(commands, never()).dispatch(any(), anyString());
    }

    @Test
    void aStartedCommandThatTimesOutHasAnUnknownOutcome() throws Exception {
        Server parallel = parallelServer();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(commands.dispatch(sender, "difficulty 3")).thenAnswer(call -> {
            started.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return true;
        });
        Queue<CompletableFuture<Void>> tasks = new ArrayDeque<>();
        doAnswer(call -> {
            tasks.add(CompletableFuture.runAsync(call.getArgument(1)));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            return null;
        }).when(scheduler).scheduleTask(eq(InternalPlugin.INSTANCE), any(Runnable.class));
        try {
            assertThrows(ServerException.class, () -> parallel.dispatchCommandAndWait(sender, "difficulty 3", 1));
        } finally {
            release.countDown();
            tasks.remove().get(5, TimeUnit.SECONDS);
        }
        verify(commands).dispatch(sender, "difficulty 3");
    }

    @Test
    void rejectedPeerCollectionIsReportedWithoutExecutingItInline() {
        Level peer = mock(Level.class);
        when(peer.getName()).thenReturn("peer");
        when(server.isPrimaryThread()).thenReturn(false);
        when(server.getLevels()).thenReturn(Map.of(1, peer));
        assertTrue(new GarbageCollectorCommand("gc").execute(sender, "gc", new String[0]));
        verify(peer).tryScheduleSyncTask(any());
        verify(peer, never()).doChunkGarbageCollection();
        verify(sender).sendMessage(contains("peer (busy)"));
    }

    @Test
    void saveDoesNotClaimSuccessWhenAWorldReturnsFalse() {
        Level world = mock(Level.class);
        when(server.getOnlinePlayers()).thenReturn(Map.of());
        when(server.getLevels()).thenReturn(Map.of(1, world));
        when(world.scheduleSyncTaskAndWait(any())).thenAnswer(call ->
                CompletableFuture.runAsync(call.getArgument(0), Runnable::run));
        executeSave();
        verify(world).save(true);
        assertFalse(messages.contains("commands.save.success"));
        verify(sender).sendMessage(contains("incomplete"));
    }

    @Test
    void saveFollowsThePlayerToTheNewLevelBeforeReportingSuccess() {
        TestPlayer player = onlinePlayer();
        player.publishSpawnInitCompleted();
        Level target = mock(Level.class);
        when(target.isParallelTickEnabled()).thenReturn(true);
        when(player.level.scheduleSyncTaskAndWait(any())).thenAnswer(call -> {
            player.setLevel(target);
            call.<Runnable>getArgument(0).run();
            return CompletableFuture.completedFuture(null);
        });
        Queue<Runnable> owner = new ArrayDeque<>();
        when(target.scheduleSyncTaskAndWait(any())).thenAnswer(call ->
                CompletableFuture.runAsync(call.getArgument(0), owner::add));
        executeSave();
        assertFalse(messages.contains("commands.save.success"));
        assertTrue(player.saved.isEmpty());
        owner.remove().run();
        while (!primary.isEmpty()) primary.remove().run();
        assertEquals(List.of(target), player.saved);
        assertTrue(messages.contains("commands.save.success"));
    }

    @Test
    void saveWaitsForLoginOwnerAndReportsDisconnectAsIncomplete() {
        TestPlayer player = onlinePlayer();
        when(server.isPrimaryThread()).thenReturn(false);
        when(server.isLevelThread()).thenReturn(true);
        executeSave();
        assertFalse(messages.contains("commands.save.success"));
        player.loggedIn = false;
        when(server.isPrimaryThread()).thenReturn(true);
        while (!primary.isEmpty()) primary.remove().run();
        assertTrue(player.saved.isEmpty());
        assertFalse(messages.contains("commands.save.success"));
        verify(sender).sendMessage(contains("incomplete"));
    }

    private TestPlayer onlinePlayer() {
        TestPlayer player = new TestPlayer();
        Level level = mock(Level.class);
        player.setLevel(level);
        when(level.isParallelTickEnabled()).thenReturn(true);
        when(server.getOnlinePlayers()).thenReturn(Map.of(new UUID(0, 1), player));
        when(server.getLevels()).thenReturn(Map.of());
        return player;
    }

    private void executeSave() {
        assertTrue(new SaveCommand("save").execute(sender, "save", new String[0]));
    }

    private static class TestPlayer extends Player {
        final List<Level> saved = new ArrayList<>();

        TestPlayer() {
            super(mock(SourceInterface.class), 1L, new InetSocketAddress("127.0.0.1", 1));
            loggedIn = true;
        }

        @Override public void save() {
            saved.add(level);
        }
    }
}
