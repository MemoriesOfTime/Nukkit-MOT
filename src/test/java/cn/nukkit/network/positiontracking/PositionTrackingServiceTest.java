package cn.nukkit.network.positiontracking;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.level.Level;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.PositionTrackingDBServerBroadcastPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PositionTrackingServiceTest {

    private static Level level(String name, int dimension) {
        Level level = mock(Level.class);
        lenient().when(level.getFolderName()).thenReturn(name);
        lenient().when(level.getDimension()).thenReturn(dimension);
        return level;
    }

    @Test
    void allocatesReusesAndInvalidatesHandles(@TempDir Path dir) {
        PositionTrackingService service = new PositionTrackingService(dir.resolve("position-tracking.json").toFile());
        Level level = level("world", 0);

        int first = service.addOrReusePosition(level, 1, 64, 2);
        assertEquals(1, first);
        assertEquals(first, service.addOrReusePosition(level, 1, 64, 2));
        assertEquals(new PositionTrackingService.TrackedPosition("world", 1, 64, 2, 0),
                service.getPosition(level, first));

        int second = service.addOrReusePosition(level, 4, 64, 5);
        assertEquals(2, second);
        service.invalidate(level, first);
        assertNull(service.getPosition(level, first));
        assertEquals(3, service.addOrReusePosition(level, 1, 64, 2));
    }

    @Test
    void persistsRecordsAcrossReload(@TempDir Path dir) {
        Path file = dir.resolve("position-tracking.json");
        PositionTrackingService service = new PositionTrackingService(file.toFile());
        Level level = level("nether", 1);

        int handle = service.addOrReusePosition(level, 3, 70, 5);
        PositionTrackingService reloaded = new PositionTrackingService(file.toFile());

        assertEquals(new PositionTrackingService.TrackedPosition("nether", 3, 70, 5, 1),
                reloaded.getPosition(level, handle));
        assertEquals(handle + 1, reloaded.addOrReusePosition(level, 9, 70, 9));
    }

    @Test
    void registerExistingKeepsAllocatorAhead(@TempDir Path dir) {
        PositionTrackingService service = new PositionTrackingService(dir.resolve("position-tracking.json").toFile());
        Level level = level("world", 0);

        service.registerExisting(7, level, 10, 80, 10);

        assertEquals(new PositionTrackingService.TrackedPosition("world", 10, 80, 10, 0), service.getPosition(level, 7));
        assertEquals(8, service.addOrReusePosition(level, 11, 80, 11));
    }

    @Test
    void sameHandleInDifferentWorldsRemainsIndependent(@TempDir Path dir) {
        Path file = dir.resolve("position-tracking.json");
        PositionTrackingService service = new PositionTrackingService(file.toFile());
        Level overworld = level("world", 0);
        Level secondOverworld = level("world2", 0);
        service.registerExisting(1, overworld, 10, 64, 10);
        service.registerExisting(1, secondOverworld, 20, 70, 20);

        PositionTrackingService reloaded = new PositionTrackingService(file.toFile());
        assertEquals(new PositionTrackingService.TrackedPosition("world", 10, 64, 10, 0),
                reloaded.getPosition(overworld, 1));
        assertEquals(new PositionTrackingService.TrackedPosition("world2", 20, 70, 20, 0),
                reloaded.getPosition(secondOverworld, 1));
        assertEquals(2, reloaded.addOrReusePosition(overworld, 30, 80, 30));

        reloaded.invalidate(overworld, 1);
        assertNull(reloaded.getPosition(overworld, 1));
        assertNotNull(reloaded.getPosition(secondOverworld, 1));
    }

    @Test
    void invalidateBroadcastsDestroyToWorldPlayers(@TempDir Path dir) {
        PositionTrackingService service = new PositionTrackingService(dir.resolve("position-tracking.json").toFile());
        Level level = level("world", 0);
        int handle = service.addOrReusePosition(level, 1, 64, 2);

        Server server = mock(Server.class);
        Player player = mock(Player.class);
        player.protocol = ProtocolInfo.v1_16_0;

        lenient().when(level.getServer()).thenReturn(server);
        lenient().when(server.getOnlinePlayers()).thenReturn(Map.of(UUID.randomUUID(), player));
        lenient().when(player.isConnected()).thenReturn(true);
        lenient().when(player.getLevel()).thenReturn(level);

        service.invalidate(level, handle);

        ArgumentCaptor<DataPacket> captor = ArgumentCaptor.forClass(DataPacket.class);
        verify(player).dataPacket(captor.capture());
        PositionTrackingDBServerBroadcastPacket packet = (PositionTrackingDBServerBroadcastPacket) captor.getValue();
        assertEquals(PositionTrackingDBServerBroadcastPacket.Action.DESTROY, packet.getAction());
        assertEquals(2, packet.getStatus());
        assertNotNull(packet.getPosition());
    }

    @Test
    void invalidateSkipsDestroyForUnsupportedProtocol(@TempDir Path dir) {
        PositionTrackingService service = new PositionTrackingService(dir.resolve("position-tracking.json").toFile());
        Level level = level("world", 0);
        int handle = service.addOrReusePosition(level, 1, 64, 2);

        Server server = mock(Server.class);
        Player player = mock(Player.class);
        player.protocol = ProtocolInfo.v1_14_60;

        lenient().when(level.getServer()).thenReturn(server);
        lenient().when(server.getOnlinePlayers()).thenReturn(Map.of(UUID.randomUUID(), player));
        lenient().when(player.isConnected()).thenReturn(true);
        lenient().when(player.getLevel()).thenReturn(level);

        service.invalidate(level, handle);

        assertNull(service.getPosition(level, handle));
        verify(player, never()).dataPacket(org.mockito.ArgumentMatchers.any(DataPacket.class));
    }

    @Test
    void invalidateSkipsPlayersInOtherWorlds(@TempDir Path dir) {
        PositionTrackingService service = new PositionTrackingService(dir.resolve("position-tracking.json").toFile());
        Level overworld = level("world", 0);
        Level secondOverworld = level("world2", 0);
        int handle = service.addOrReusePosition(overworld, 1, 64, 2);
        service.registerExisting(handle, secondOverworld, 10, 64, 10);

        Server server = mock(Server.class);
        Player overworldPlayer = mock(Player.class);
        overworldPlayer.protocol = ProtocolInfo.v1_16_0;
        Player otherWorldPlayer = mock(Player.class);
        otherWorldPlayer.protocol = ProtocolInfo.v1_16_0;

        lenient().when(overworld.getServer()).thenReturn(server);
        lenient().when(server.getOnlinePlayers()).thenReturn(Map.of(
                UUID.randomUUID(), overworldPlayer,
                UUID.randomUUID(), otherWorldPlayer));
        lenient().when(overworldPlayer.isConnected()).thenReturn(true);
        lenient().when(overworldPlayer.getLevel()).thenReturn(overworld);
        lenient().when(otherWorldPlayer.isConnected()).thenReturn(true);
        lenient().when(otherWorldPlayer.getLevel()).thenReturn(secondOverworld);

        service.invalidate(overworld, handle);

        verify(overworldPlayer).dataPacket(org.mockito.ArgumentMatchers.any(DataPacket.class));
        verify(otherWorldPlayer, never()).dataPacket(org.mockito.ArgumentMatchers.any(DataPacket.class));
        assertNotNull(service.getPosition(secondOverworld, handle));
    }
}
