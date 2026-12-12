package cn.nukkit.network.protocol;

import lombok.ToString;

@ToString
public class InitiateWebSocketConnectionPacket extends DataPacket {

    public static final byte NETWORK_ID = ProtocolInfo.INITIATE_WEB_SOCKET_CONNECTION_PACKET;

    public String serverUri = "";

    @Override
    public byte pid() {
        return NETWORK_ID;
    }

    /**
     * 该包仅由服务端下发给客户端，客户端不会回传，故不实现解码。
     * <p>
     * The packet is only sent from server to client and never sent back, so decoding is not implemented.
     */
    @Override
    public void decode() {
        this.decodeUnsupported();
    }

    @Override
    public void encode() {
        this.reset();
        this.putString(this.serverUri);
    }
}
