package cn.nukkit.level;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.event.player.PlayerChunkRequestEvent;
import cn.nukkit.network.protocol.BatchPacket;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.ConcurrentMap;

import static cn.nukkit.level.ChunkLifecycleFixture.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 补光挂载后的区块重发须通过接收者过滤，并淘汰挂载前的在飞发送。
 * <p>
 * A relight resend must survive recipient filtering and retire the pre-mount in-flight submission.
 */
class ChunkResendTest {

    @Test
    void relightHonoursCancellationEvenWhenPlayersSharedAnInFlightRequest() throws Exception {
        Level level = sendingLevel();
        Player denied = player(level);
        Player allowed = player(level);
        when(allowed.getLoaderId()).thenReturn(12);
        doReturn(Map.of(11, denied, 12, allowed)).when(level).getChunkPlayers(CHUNK_X, CHUNK_Z);
        GameVersion protocol = protocol(level);
        prepareInFlight(level, protocol, denied, 42L);
        level.requestChunk(CHUNK_X, CHUNK_Z, allowed);
        var plugins = level.getServer().getPluginManager();
        doAnswer(call -> {
            PlayerChunkRequestEvent request = call.getArgument(0);
            if (request.getPlayer() == denied) request.setCancelled();
            return null;
        }).when(plugins).callEvent(any(PlayerChunkRequestEvent.class));

        level.resendChunk(CHUNK_X, CHUNK_Z);

        assertFalse(isRequestCurrent(level, protocol, 42L));
        Int2ObjectMap<Player> recipients = sendQueues(level).get(protocol).get(INDEX);
        assertTrue(retainRecipients(level, protocol, recipients));
        assertFalse(recipients.containsKey(11));
        assertSame(allowed, recipients.get(12));
    }

    @Test
    void relightLeavesARegisteredButStillQueuedColumnToTheFirstSend() throws Exception {
        Level level = sendingLevel();
        Player player = player(level);
        doReturn(Map.of(11, player)).when(level).getChunkPlayers(CHUNK_X, CHUNK_Z);
        LongSet queue = get(player, "loadQueue");
        queue.add(INDEX);

        level.resendChunk(CHUNK_X, CHUNK_Z);

        assertTrue(queue.contains(INDEX));
        assertFalse(player.usedChunks.containsKey(INDEX));
        verify(level.getServer().getPluginManager(), never()).callEvent(any(PlayerChunkRequestEvent.class));
        verify(level, never()).requestChunk(anyInt(), anyInt(), any());
    }

    @Test
    void relightDoesNotResurrectARequestAfterSwitchingWorldsInsideTheEvent() throws Exception {
        Level level = sendingLevel();
        Player player = player(level);
        Level destination = mock(Level.class);
        doReturn(Map.of(11, player)).when(level).getChunkPlayers(CHUNK_X, CHUNK_Z);
        prepareInFlight(level, protocol(level), player, 42L);
        var plugins = level.getServer().getPluginManager();
        doAnswer(call -> {
            player.level = destination;
            return null;
        }).when(plugins).callEvent(any(PlayerChunkRequestEvent.class));

        level.resendChunk(CHUNK_X, CHUNK_Z);

        assertSame(destination, player.level);
        assertFalse(sendQueues(level).get(protocol(level)).containsKey(INDEX));
        verify(destination, never()).requestChunk(anyInt(), anyInt(), any());
    }

    @Test
    void resendRearmsTrackingAndTheDeliveryFlipsItBack() throws Exception {
        Level level = sendingLevel();
        Player player = player(level);
        doReturn(Map.of(11, player)).when(level).getChunkPlayers(CHUNK_X, CHUNK_Z);

        level.resendChunk(CHUNK_X, CHUNK_Z);

        assertEquals(Boolean.FALSE, player.usedChunks.get(INDEX));
        GameVersion protocol = protocol(level);
        ConcurrentMap<Long, Int2ObjectMap<Player>> queue = sendQueues(level).get(protocol);
        Int2ObjectMap<Player> recipients = queue.get(INDEX);
        assertEquals(player, recipients.get(11));
        assertTrue(pending(level).get(protocol).contains(INDEX));
        assertTrue(retainRecipients(level, protocol, recipients));

        player.sendChunk(CHUNK_X, CHUNK_Z, new BatchPacket());
        assertEquals(Boolean.TRUE, player.usedChunks.get(INDEX));
    }

    @Test
    void resendRetiresAPreMountInFlightSubmission() throws Exception {
        Level level = sendingLevel();
        Player player = player(level);
        doReturn(Map.of(11, player)).when(level).getChunkPlayers(CHUNK_X, CHUNK_Z);
        GameVersion protocol = protocol(level);
        prepareInFlight(level, protocol, player, 42L);

        level.resendChunk(CHUNK_X, CHUNK_Z);

        assertFalse(sendTasks(level).get(protocol).contains(INDEX),
                "the pre-mount submission must be retired so its late callback is dropped");
        assertFalse(requestEpochs(level).get(protocol).containsKey(INDEX));
        assertTrue(pending(level).get(protocol).contains(INDEX));
        assertFalse(isRequestCurrent(level, protocol, 42L));
    }
}
