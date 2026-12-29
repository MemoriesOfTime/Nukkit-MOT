package cn.nukkit.command.defaults;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.command.CommandSender;
import cn.nukkit.command.SimpleCommandMap;
import cn.nukkit.command.utils.CommandLogger;
import cn.nukkit.entity.Entity;
import cn.nukkit.level.Level;
import cn.nukkit.level.Location;
import cn.nukkit.scoreboard.manager.ScoreboardManager;
import cn.nukkit.scoreboard.scoreboard.Scoreboard;
import cn.nukkit.scoreboard.scorer.PlayerScorer;
import cn.nukkit.scoreboard.storage.IScoreboardStorage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExecuteCommandTest {
    private final ExecuteCommand execute = new ExecuteCommand("execute");
    private final CommandLogger log = mock(CommandLogger.class, RETURNS_SELF);
    private final CommandSender block = mock(CommandSender.class);
    private final Player player = mock(Player.class);
    private final Level world = mock(Level.class);
    private final Level nether = mock(Level.class);
    private final Scoreboard a = new Scoreboard("a", "a");
    private final Scoreboard b = new Scoreboard("b", "b");
    private CommandSender dispatched;

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @BeforeEach
    void setUp() {
        var server = MockServer.get();
        when(block.getServer()).thenReturn(server);
        when(block.getName()).thenReturn("block");
        when(block.getLocation()).thenAnswer(i -> new Location(33, 70, -42, 60, 15, world));
        when(player.getServer()).thenReturn(server);
        when(player.getName()).thenReturn("Alex");
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getLocation()).thenAnswer(i -> new Location(100, 64, 200, 10, 5, world));
        when(player.clone()).thenAnswer(i -> player.getLocation());
        when(player.isEntity()).thenReturn(true);
        when(player.asEntity()).thenReturn(player);
        when(world.getEntities()).thenReturn(new Entity[]{player});
        when(world.getFolderName()).thenReturn("world");
        when(server.getDefaultLevel()).thenReturn(world);
        when(nether.getDimension()).thenReturn(Level.DIMENSION_NETHER);
        when(server.getNetherWorld("world")).thenReturn(nether);
        var storage = mock(IScoreboardStorage.class);
        when(storage.readScoreboard()).thenReturn(Map.of("a", a, "b", b));
        doReturn(new ScoreboardManager(storage)).when(server).getScoreboardManager();
        var commands = mock(SimpleCommandMap.class);
        when(commands.getCommands()).thenReturn(Map.of("probe", execute));
        when(server.getCommandMap()).thenReturn(commands);
        doCallRealMethod().when(server).dispatchCommandAndWait(any(), anyString(), eq(10_000L));
        doAnswer(invocation -> {
            CommandSender sender = invocation.getArgument(0);
            String line = invocation.getArgument(1);
            if (line.startsWith("execute ")) return run(sender, line.substring(8)) > 0;
            assertEquals("probe", line);
            dispatched = sender;
            return true;
        }).when(server).dispatchCommand(any(), anyString());
    }

    @Test
    void onlyAnInvokedCommandCanReportAnExecutionFailure() {
        assertEquals(0, run(block, "as @p if score @s a matches 1 run probe"));
        verify(log).addError("commands.execute.falseCondition", "if", "score");
        verify(log, never()).addError("commands.execute.failed", "probe", "Alex");
        doReturn(false).when(MockServer.get()).dispatchCommand(any(), eq("probe"));
        assertEquals(0, run(block, "as @p at @s run probe"));
        verify(log).addError("commands.execute.failed", "probe", "Alex");
    }

    @Test
    void positionedCentersOnlyAbsoluteHorizontalIntegersBeforeChangingDimension() {
        assertEquals(1, run(block, "in nether positioned 3 77 5 in overworld run probe"));
        assertEquals(28, dispatched.getLocation().x);
        assertEquals(77, dispatched.getLocation().y);
        assertEquals(44, dispatched.getLocation().z);
        assertEquals(1, run(block, "in nether positioned 3.0 77 5.0 in overworld run probe"));
        assertEquals(24, dispatched.getLocation().x);
        assertEquals(40, dispatched.getLocation().z);
    }

    private int run(CommandSender sender, String line) {
        var args = SimpleCommandMap.parseArguments(line).toArray(String[]::new);
        var result = execute.getParamTree().matchAndParse(sender, "execute", args);
        assertNotNull(result, line);
        return execute.execute(sender, "execute", result, log);
    }

    @Test
    void asChangesOnlyTheExecutorUntilAtOrPositioned() {
        assertEquals(1, run(block, "as @p run probe"));
        assertSame(player, dispatched.asEntity());
        assertEquals(block.getLocation(), dispatched.getLocation());
        assertEquals(60, dispatched.getLocation().yaw);
        assertEquals(15, dispatched.getLocation().pitch);
        assertEquals(1, run(block, "as @p at @s run probe"));
        assertEquals(player.getLocation(), dispatched.getLocation());
        assertEquals(1, run(block, "as @p positioned ~1 ~ ~-1 run probe"));
        assertEquals(34, dispatched.getLocation().x);
        assertEquals(-43, dispatched.getLocation().z);
    }

    @Test
    void vanillaDimensionsUseTheExecutionPositionAndScaleOnlyHorizontalCoordinates() {
        assertEquals(1, run(block, "as @p in overworld run probe"));
        assertSame(world, dispatched.getLocation().level);
        assertSame(player, dispatched.asEntity());
        assertEquals(1, run(block, "in nether run probe"));
        assertSame(nether, dispatched.getLocation().level);
        assertEquals(33.0 / 8, dispatched.getLocation().x);
        assertEquals(-42.0 / 8, dispatched.getLocation().z);
        assertEquals(70, dispatched.getLocation().y);
        assertFalse(dispatched.isEntity());
        assertEquals("block", dispatched.getName());
        var end = mock(Level.class);
        when(end.getDimension()).thenReturn(Level.DIMENSION_THE_END);
        when(MockServer.get().getLevelByName("the_end")).thenReturn(end);
        assertEquals(1, run(dispatched, "in the_end run probe"));
        assertSame(end, dispatched.getLocation().level);
        assertEquals(33, dispatched.getLocation().x);
        assertEquals(-42, dispatched.getLocation().z);
        when(MockServer.get().getLevelByName("custom")).thenReturn(world);
        assertEquals(1, run(block, "in custom run probe"));
        assertSame(world, dispatched.getLocation().level);
        assertEquals(0, run(block, "in unloaded run probe"));
    }

    @Test
    void missingAndResetScoresNeverMatchEvenZeroOrNegatedRanges() {
        var scorer = new PlayerScorer(player);
        assertEquals(0, run(player, "if score @s a matches 0 run probe"));
        assertNull(dispatched);
        assertEquals(1, run(player, "unless score @s a matches 2.. run probe"));
        assertSame(player, dispatched);
        a.addLine(scorer, 0);
        assertEquals(1, run(player, "if score @s a matches 0"));
        assertEquals(0, run(player, "unless score @s a matches ..0"));
        a.removeLine(scorer);
        assertEquals(0, run(player, "if score @s a matches !2.."));
        assertEquals(1, run(player, "unless score @s a matches 0"));
        assertEquals(1, run(player, "unless score @s absent matches 0"));
    }

    @Test
    void comparisonsReadBothObjectivesAndRequireBothScores() {
        var scorer = new PlayerScorer(player);
        a.addLine(scorer, 3);
        b.addLine(scorer, 5);
        assertEquals(0, run(player, "if score @s a = @s b"));
        assertEquals(1, run(player, "if score @s a < @s b run probe"));
        assertSame(player, dispatched);
        assertEquals(1, run(player, "if score @s a matches !..2"));
        assertEquals(0, run(player, "if score @s a matches !3..5"));
        b.removeLine(scorer);
        assertEquals(1, run(player, "unless score @s a < @s b"));
        assertEquals(0, run(player, "if score @s b < @s a"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"x", "..", "!", "!..", "+3", "1..2..3", "2147483648", "-2147483649.."})
    void malformedRangesAreSyntaxErrorsEvenForUnless(String range) {
        a.addLine(new PlayerScorer(player), 0);
        assertEquals(0, run(player, "unless score @s a matches " + range + " run probe"));
        verify(log).addSyntaxErrors(5);
        assertNull(dispatched);
    }
}
