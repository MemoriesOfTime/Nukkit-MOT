package cn.nukkit.level;

import cn.nukkit.Server;
import cn.nukkit.level.format.generic.BaseFullChunk;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Quarantine must not enter population/generation queues, including through a neighbour. */
class QuarantinedChunkAdmissionTest {
    private Level level(BaseFullChunk centre) {
        Server server = mock(Server.class);
        server.asyncChunkLoadCompletion = true;
        Level level = spy(new Level(server, null, null, 1) {});
        doReturn(centre).when(level).getChunk(anyInt(), anyInt(), eq(true));
        doReturn(centre).when(level).getChunkIfLoaded(anyInt(), anyInt());
        return level;
    }

    private static BaseFullChunk failed() {
        BaseFullChunk chunk = mock(BaseFullChunk.class);
        when(chunk.isReadFailurePlaceholder()).thenReturn(true);
        return chunk;
    }

    @Test
    void failedCentreCannotBePopulatedOrGeneratedEvenWhenForced() throws Exception {
        Level level = level(failed());
        assertFalse(level.populateChunk(3, 5, true));
        assertDoesNotThrow(() -> level.generateChunk(3, 5, true));
        verify(level.getServer(), never()).getScheduler();
    }

    @Test
    void populatedFailurePlaceholderCannotPassLoadedChunkFastPath() throws Exception {
        BaseFullChunk centre = failed();
        when(centre.isPopulated()).thenReturn(true);
        Level level = level(centre);
        assertFalse(level.populateChunk(3, 5, true));
        verify(level.getServer(), never()).getScheduler();
    }

    @Test
    void failedNeighbourCannotBeGeneratedByPopulation() throws Exception {
        BaseFullChunk centre = mock(BaseFullChunk.class);
        Level level = level(centre);
        doReturn(failed()).when(level).getChunk(4, 6, true);
        assertFalse(level.populateChunk(3, 5, true));
        verify(level.getServer(), never()).getScheduler();
    }
}
