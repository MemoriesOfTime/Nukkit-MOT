package cn.nukkit.scoreboard.scoreboard;

import cn.nukkit.network.protocol.types.DisplaySlot;
import cn.nukkit.scoreboard.displayer.IScoreboardViewer;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class ScoreboardTest {

    @Test
    void clearingLinesNotifiesEachViewerOncePerLine() {
        Scoreboard board = new Scoreboard("round", "Round");
        board.addLine("Red", 1);
        board.addLine("Blue", 2);
        List<IScoreboardLine> lines = List.copyOf(board.getLines().values());
        IScoreboardViewer viewer = mock(IScoreboardViewer.class);
        board.addViewer(viewer, DisplaySlot.SIDEBAR);
        board.addViewer(viewer, DisplaySlot.LIST);

        assertTrue(board.removeAllLine(true));
        assertTrue(board.getLines().isEmpty());
        assertFalse(board.removeAllLine(true));
        for (IScoreboardLine line : lines) {
            verify(viewer).removeLine(line);
        }
    }

    @Test
    void silentClearDoesNotSendLineRemovals() {
        Scoreboard board = new Scoreboard("round", "Round");
        board.addLine("Red", 1);
        IScoreboardViewer viewer = mock(IScoreboardViewer.class);
        board.addViewer(viewer, DisplaySlot.SIDEBAR);

        assertTrue(board.removeAllLine(false));
        assertTrue(board.getLines().isEmpty());
        verify(viewer, never()).removeLine(any());
    }
}
