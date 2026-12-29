package cn.nukkit.command;

import cn.nukkit.MockServer;
import cn.nukkit.scoreboard.manager.IScoreboardManager;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SimpleCommandMapTest {
    @Test
    void nullCommandNameIsTreatedAsAnUnknownCommand() {
        var server = MockServer.get();
        when(server.getScoreboardManager()).thenReturn(mock(IScoreboardManager.class));
        SimpleCommandMap commands = new SimpleCommandMap(server);
        assertNull(commands.getCommand(null));
        assertNotNull(commands.getCommand("help"));
    }
}
