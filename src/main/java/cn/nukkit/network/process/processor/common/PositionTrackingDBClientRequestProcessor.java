package cn.nukkit.network.process.processor.common;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.PlayerHandle;
import cn.nukkit.network.positiontracking.PositionTrackingService;
import cn.nukkit.network.process.DataPacketProcessor;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.PositionTrackingDBClientRequestPacket;
import cn.nukkit.network.protocol.PositionTrackingDBServerBroadcastPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import org.jetbrains.annotations.NotNull;

/**
 * 响应客户端对磁石追踪句柄的位置查询。
 * <p>
 * Answers client position queries for lodestone tracking handles.
 */
public final class PositionTrackingDBClientRequestProcessor
        extends DataPacketProcessor<PositionTrackingDBClientRequestPacket> {

    public static final PositionTrackingDBClientRequestProcessor INSTANCE = new PositionTrackingDBClientRequestProcessor();

    @Override
    public void handle(@NotNull PlayerHandle playerHandle, @NotNull PositionTrackingDBClientRequestPacket packet) {
        Player player = playerHandle.player;
        if (player.getLevel() == null || packet.getAction() != PositionTrackingDBClientRequestPacket.Action.QUERY) {
            return;
        }
        int trackingId = packet.getTrackingId();
        if (trackingId <= 0) {
            return;
        }

        PositionTrackingDBServerBroadcastPacket response = new PositionTrackingDBServerBroadcastPacket();
        PositionTrackingService service = player.getServer().getPositionTrackingService();
        PositionTrackingService.TrackedPosition position = service == null ? null : service.getPosition(player.getLevel(), trackingId);
        if (position == null) {
            response.setAction(PositionTrackingDBServerBroadcastPacket.Action.NOT_FOUND);
            response.setTrackingId(trackingId);
        } else {
            response.setAction(PositionTrackingDBServerBroadcastPacket.Action.UPDATE);
            response.setTrackingId(trackingId);
            response.setPosition(position.x(), position.y(), position.z());
            response.setStatus(0);
            response.setDimension(position.dimension());
        }
        player.dataPacket(response);
    }

    @Override
    public int getPacketId() {
        return ProtocolInfo.toNewProtocolID(ProtocolInfo.POS_TRACKING_CLIENT_REQUEST_PACKET);
    }

    @Override
    public Class<? extends DataPacket> getPacketClass() {
        return PositionTrackingDBClientRequestPacket.class;
    }

    @Override
    public boolean isSupported(GameVersion gameVersion) {
        return gameVersion.getProtocol() >= ProtocolInfo.v1_16_0;
    }
}
