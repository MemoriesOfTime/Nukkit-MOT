package cn.nukkit.level;

import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LevelThunderSelectionTest {
    @Test void losingRollDoesNotInspectChunkOrNeighbors() {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        FullChunk chunk = mock(FullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        doReturn(provider).when(level).requireProvider();
        level.performThunder(42, chunk, 1);
        level.performThunder(42, chunk, 99999);
        verifyNoInteractions(provider);
        verifyNoInteractions(chunk);
    }

    @Test void frozenWeatherKeepsTheTimersButStillSelectsLightningDuringThunder() {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        level.gameRules = GameRules.getDefault();
        level.gameRules.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        level.setRainTime(120);
        level.setThunderTime(60);
        doReturn(Level.DIMENSION_OVERWORLD).when(level).getDimension();
        doReturn(true).when(level).randomTickingEnabled();
        doNothing().when(level).performThunderForLoadedChunks();
        doReturn(false, true).when(level).isThundering();

        level.tickWeather();
        verify(level, never()).performThunderForLoadedChunks();
        level.tickWeather();
        verify(level).performThunderForLoadedChunks();
        assertEquals(120, level.getRainTime());
        assertEquals(60, level.getThunderTime());
        level.gameRules.setGameRule(GameRule.DO_WEATHER_CYCLE, true);
        level.tickWeather();
        verify(level, times(2)).performThunderForLoadedChunks();
        assertEquals(119, level.getRainTime());
        assertEquals(59, level.getThunderTime());
    }

    @Test void winningBoundaryRollDoesNotAccessTheChunkAcrossAnUnloadedNeighbor() {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        FullChunk chunk = mock(FullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        doReturn(provider).when(level).requireProvider();
        when(provider.isChunkLoaded(anyLong())).thenReturn(true);
        when(provider.isChunkLoaded(Level.chunkHash(0, -1))).thenReturn(false);
        level.performThunder(Level.chunkHash(0, 0), chunk, 0);
        verify(provider).isChunkLoaded(Level.chunkHash(0, -1));
        verifyNoInteractions(chunk);
    }

    @Test void winningInteriorRollEntersTheLightningPathOnlyForGeneratedChunks() {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        FullChunk chunk = mock(FullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        doReturn(provider).when(level).requireProvider();
        when(provider.isChunkLoaded(anyLong())).thenReturn(true);
        level.performThunder(42, chunk, 0);
        verify(chunk, never()).getX();
        when(chunk.isGenerated()).thenReturn(true);
        RuntimeException reachedLightningBody = new RuntimeException("reached chunk coordinates");
        doThrow(reachedLightningBody).when(chunk).getX();
        assertSame(reachedLightningBody,
                assertThrows(RuntimeException.class, () -> level.performThunder(42, chunk, 0)));
        verify(provider, times(8)).isChunkLoaded(anyLong());
    }

    @Test void geometricThunderSelectionChoosesTheExpectedGapAndStopsAtEnd() {
        assertEquals(7, Level.nextThunderChunkIndex(5, 10, 0.2, 0.4));
        assertEquals(10, Level.nextThunderChunkIndex(5, 10, 0.2, 0.96));
    }

    @Test void geometricSkipsMatchIndependentPerChunkThunderProbability() {
        int chunks = 8;
        int trials = 100_000;
        double probability = 0.2;
        int[] observed = new int[chunks];
        Random random = new Random(0x4b4dL);

        for (int trial = 0; trial < trials; trial++) {
            int next = 0;
            while (next < chunks) {
                int selected = Level.nextThunderChunkIndex(next, chunks, probability, random.nextDouble());
                if (selected == chunks) break;
                observed[selected]++;
                next = selected + 1;
            }
        }

        double expected = trials * probability;
        double chiSquared = 0;
        for (int count : observed) {
            double delta = count - expected;
            chiSquared += delta * delta / expected;
        }
        assertTrue(chiSquared < 30.0,
                "per-chunk hit counts differ from Bernoulli(p): chi-square=" + chiSquared);
    }

    @Test void loadedThunderSelectionUsesHashSnapshotInsteadOfChunkMapCopy() {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        LevelProvider provider = mock(LevelProvider.class);
        doReturn(provider).when(level).requireProvider();
        when(provider.getLoadedChunkHashes()).thenReturn(new long[0]);

        level.performThunderForLoadedChunks();

        verify(provider).getLoadedChunkHashes();
        verify(provider, never()).getLoadedChunks();
        verify(level, never()).getChunks();
    }
}
