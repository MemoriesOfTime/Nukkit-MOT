package cn.nukkit.level;

import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.utils.MainLogger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EnumLevelRetentionTest {
    @BeforeAll
    static void initializeServer() { MockServer.init(); }

    private static Level level() {
        Server server = mock(Server.class);
        Map<Integer, Level> levels = new HashMap<>();
        when(server.getLevels()).thenReturn(levels);
        when(server.getLogger()).thenReturn(mock(MainLogger.class));
        Level level = new Level(server, mock(LevelProvider.class));
        levels.put(level.getId(), level);
        return level;
    }

    @Test
    void closeClearsOnlyTheMatchingDefaultDimension() {
        Level oldNether = EnumLevel.NETHER.level;
        Level oldEnd = EnumLevel.THE_END.level;
        try {
            Level closing = level();
            Level stillOpen = level();
            EnumLevel.NETHER.level = closing;
            EnumLevel.THE_END.level = stillOpen;
            closing.close();
            assertNull(EnumLevel.NETHER.getLevel(), "a closed level must not remain in the static dimension registry");
            assertSame(stillOpen, EnumLevel.THE_END.getLevel());
        } finally {
            EnumLevel.NETHER.level = oldNether;
            EnumLevel.THE_END.level = oldEnd;
        }
    }

    @Test
    void providerCloseFailureStillReleasesTheRegisteredLevel() {
        Level oldNether = EnumLevel.NETHER.level;
        try {
            Level closing = level();
            EnumLevel.NETHER.level = closing;
            doThrow(new IllegalStateException("test provider close failure")).when(closing.getProvider()).close();
            assertDoesNotThrow(closing::close);
            assertNull(EnumLevel.NETHER.getLevel());
        } finally {
            EnumLevel.NETHER.level = oldNether;
        }
    }

    @Test
    void lateCloseOfPreviousInstanceDoesNotClearReplacement() {
        Level oldNether = EnumLevel.NETHER.level;
        try {
            Level previous = level();
            Level replacement = level();
            EnumLevel.NETHER.level = replacement;
            previous.close();
            assertSame(replacement, EnumLevel.NETHER.getLevel());
        } finally {
            EnumLevel.NETHER.level = oldNether;
        }
    }
}
