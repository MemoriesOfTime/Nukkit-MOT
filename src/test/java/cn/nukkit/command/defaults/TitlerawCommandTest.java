package cn.nukkit.command.defaults;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.command.SimpleCommandMap;
import cn.nukkit.command.utils.CommandLogger;
import cn.nukkit.entity.Entity;
import cn.nukkit.level.Location;
import cn.nukkit.network.protocol.SetTitlePacket;
import cn.nukkit.scoreboard.manager.IScoreboardManager;
import cn.nukkit.scoreboard.scoreboard.Scoreboard;
import cn.nukkit.scoreboard.scorer.PlayerScorer;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.*;

class TitlerawCommandTest {
    private final Player alex = player("Alex");
    private final Player steve = player("Steve");
    private final Scoreboard points = new Scoreboard("points", "points");

    @BeforeEach
    void setUp() {
        var server = MockServer.get();
        when(server.getDefaultLevel().getEntities()).thenReturn(new Entity[]{alex, steve});
        var manager = mock(IScoreboardManager.class);
        when(manager.getScoreboard("points")).thenReturn(points);
        when(server.getScoreboardManager()).thenReturn(manager);
    }

    @Test
    void unmatchedSelectorDoesNotOccupyATranslationSlot() {
        var packet = run("""
                @a actionbar {"rawtext":[{"translate":"%%2","with":{"rawtext":[{"selector":"@e[name=xxx]"},{"text":"2"},{"text":"3"}]}}]}""");
        assertEquals(SetTitlePacket.TYPE_ACTIONBAR_JSON, packet.type);
        assertEquals(JsonParser.parseString("""
                {"rawtext":[{"translate":"%%2","with":{"rawtext":[{"text":"2"},{"text":"3"}]}}]}"""),
                JsonParser.parseString(packet.text));
    }

    @Test
    void matchingSelectorRetainsItsTranslationSlot() {
        var packet = run("""
                @a title {"rawtext":[{"translate":"%%2","with":{"rawtext":[{"selector":"@e[name=Alex]"},{"text":"2"},{"text":"3"}]}}]}""");
        assertEquals(SetTitlePacket.TYPE_TITLE_JSON, packet.type);
        assertEquals(JsonParser.parseString("""
                {"rawtext":[{"translate":"%%2","with":{"rawtext":[{"text":"Alex"},{"text":"2"},{"text":"3"}]}}]}"""),
                JsonParser.parseString(packet.text));
    }

    @Test
    void missingScoreIsSkippedButZeroIsKept() {
        points.addLine("zero", 0);

        var packet = run("""
                @a subtitle {"rawtext":[{"score":{"name":"absent","objective":"points"}},{"score":{"name":"zero","objective":"points"}}]}""");
        assertEquals(SetTitlePacket.TYPE_SUBTITLE_JSON, packet.type);
        assertEquals(JsonParser.parseString("""
                {"rawtext":[{"text":"0"}]}"""), JsonParser.parseString(packet.text));
    }

    @Test
    void selectorsAreResolvedOnceForTheWholeAudience() {
        doAnswer(invocation -> {
            doReturn("Changed").when(alex).getName();
            return true;
        }).when(alex).dataPacket(any(SetTitlePacket.class));
        var packet = run("""
                @a title {"rawtext":[{"selector":"@s"}]}""");
        assertEquals(packet.text, title(steve).text);
    }

    @Test
    void selfSelectorUsesTheExecutorButWildcardScoresBelongToEachRecipient() {
        points.addLine(new PlayerScorer(alex), 8);
        var packet = run("""
                @a title {"rawtext":[{"translate":"%%2","with":{"rawtext":[{"selector":"@s"},{"score":{"name":"*","objective":"points"}}]}}]}""");
        assertEquals(JsonParser.parseString("""
                {"rawtext":[{"translate":"%%2","with":{"rawtext":[{"text":"Alex"},{"text":"8"}]}}]}"""),
                JsonParser.parseString(packet.text));
        assertEquals(JsonParser.parseString("""
                {"rawtext":[{"translate":"%%2","with":{"rawtext":[{"text":"Alex"},{"score":{"name":"*","objective":"points"}}]}}]}"""),
                JsonParser.parseString(title(steve).text));
    }

    private Player player(String name) {
        var player = mock(Player.class, CALLS_REAL_METHODS);
        doReturn(name).when(player).getName();
        doReturn(UUID.randomUUID()).when(player).getUniqueId();
        doReturn(new Location(0, 64, 0, MockServer.get().getDefaultLevel())).when(player).getLocation();
        doReturn(true).when(player).dataPacket(any(SetTitlePacket.class));
        return player;
    }

    private SetTitlePacket run(String arguments) {
        var command = new TitlerawCommand("titleraw");
        var args = SimpleCommandMap.parseArguments(arguments).toArray(String[]::new);
        var result = command.getParamTree().matchAndParse(alex, "titleraw", args);
        assertNotNull(result);
        assertEquals(1, command.execute(alex, "titleraw", result, mock(CommandLogger.class, RETURNS_SELF)));
        return title(alex);
    }

    private SetTitlePacket title(Player player) {
        var packet = ArgumentCaptor.forClass(SetTitlePacket.class);
        verify(player).dataPacket(packet.capture());
        return packet.getValue();
    }
}
