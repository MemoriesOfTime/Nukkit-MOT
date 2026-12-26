package cn.nukkit.network.positiontracking;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.PlayerHandle;
import cn.nukkit.Server;
import cn.nukkit.level.Level;
import cn.nukkit.network.process.DataPacketManager;
import cn.nukkit.network.process.processor.common.PositionTrackingDBClientRequestProcessor;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.PositionTrackingDBClientRequestPacket;
import cn.nukkit.network.protocol.PositionTrackingDBServerBroadcastPacket;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PositionTrackingDBClientRequestProcessorTest {

    private static Level level(String name) {
        Level level = mock(Level.class);
        lenient().when(level.getFolderName()).thenReturn(name);
        lenient().when(level.getDimension()).thenReturn(2);
        return level;
    }

    private static Player player(Server server, Level level) {
        Player player = mock(Player.class);
        lenient().when(player.getServer()).thenReturn(server);
        lenient().when(player.getLevel()).thenReturn(level);
        return player;
    }

    private static PositionTrackingDBServerBroadcastPacket exchange(Player player, int trackingId) {
        PositionTrackingDBClientRequestPacket request = new PositionTrackingDBClientRequestPacket();
        request.setAction(PositionTrackingDBClientRequestPacket.Action.QUERY);
        request.setTrackingId(trackingId);

        PositionTrackingDBClientRequestProcessor.INSTANCE.handle(new PlayerHandle(player), request);

        ArgumentCaptor<DataPacket> captor = ArgumentCaptor.forClass(DataPacket.class);
        verify(player).dataPacket(captor.capture());
        return (PositionTrackingDBServerBroadcastPacket) captor.getValue();
    }

    @Test
    void isRegisteredForSupportedProtocols() {
        DataPacketManager.registerDefaultProcessors();

        assertEquals(0x9a, PositionTrackingDBClientRequestProcessor.INSTANCE.getPacketId());
        assertSame(PositionTrackingDBClientRequestProcessor.INSTANCE,
                DataPacketManager.getProcessor(GameVersion.V1_16_0, 0x9a));
    }

    @Test
    void respondsWithUpdateForKnownHandle(@TempDir Path dir) {
        PositionTrackingService service = new PositionTrackingService(dir.resolve("position-tracking.json").toFile());
        Level level = level("world");
        int handle = service.addOrReusePosition(level, 10, 64, 20);
        Server server = mock(Server.class);
        lenient().when(server.getPositionTrackingService()).thenReturn(service);
        Player player = player(server, level);

        PositionTrackingDBServerBroadcastPacket response = exchange(player, handle);

        assertEquals(PositionTrackingDBServerBroadcastPacket.Action.UPDATE, response.getAction());
        assertEquals(0, response.getStatus());
        assertEquals(2, response.getDimension());
        assertEquals(10, response.getPosition().x);
        assertEquals(64, response.getPosition().y);
        assertEquals(20, response.getPosition().z);
    }

    @Test
    void respondsWithNotFoundForUnknownHandle(@TempDir Path dir) {
        PositionTrackingService service = new PositionTrackingService(dir.resolve("position-tracking.json").toFile());
        Server server = mock(Server.class);
        lenient().when(server.getPositionTrackingService()).thenReturn(service);
        Player player = player(server, level("world"));

        PositionTrackingDBServerBroadcastPacket response = exchange(player, 99);

        assertEquals(PositionTrackingDBServerBroadcastPacket.Action.NOT_FOUND, response.getAction());
        assertNull(response.getPosition());
    }

    @Test
    void rejectsHandleFromAnotherWorld(@TempDir Path dir) {
        PositionTrackingService service = new PositionTrackingService(dir.resolve("position-tracking.json").toFile());
        int handle = service.addOrReusePosition(level("world"), 10, 64, 20);
        Server server = mock(Server.class);
        lenient().when(server.getPositionTrackingService()).thenReturn(service);
        Player player = player(server, level("world2"));

        PositionTrackingDBServerBroadcastPacket response = exchange(player, handle);

        assertEquals(PositionTrackingDBServerBroadcastPacket.Action.NOT_FOUND, response.getAction());
        assertNull(response.getPosition());
    }

    @Test
    void rejectsUnknownRequestAction() {
        PositionTrackingDBClientRequestPacket packet = new PositionTrackingDBClientRequestPacket();
        packet.setBuffer(new byte[]{1, 0});

        assertThrows(IllegalArgumentException.class, packet::decode);
    }
}
