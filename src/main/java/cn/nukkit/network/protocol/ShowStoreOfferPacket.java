package cn.nukkit.network.protocol;

import lombok.ToString;

import java.util.UUID;

/**
 * 服务端要求客户端打开商店页面的下发包；线格式随协议版本变化。
 * <p>
 * Server-to-client packet asking the client to open a store page; the wire format changes across protocol versions.
 */
@ToString
public class ShowStoreOfferPacket extends DataPacket {

    public static final byte NETWORK_ID = ProtocolInfo.SHOW_STORE_OFFER_PACKET;

    public static final byte REDIRECT_MARKETPLACE = 0;
    public static final byte REDIRECT_DRESSING_ROOM = 1;
    public static final byte REDIRECT_SERVER_PAGE = 2;

    /**
     * v859（1.21.120）之前使用；之后改用 {@link #offerUuid}。
     * <p>
     * Used before v859 (1.21.120); {@link #offerUuid} replaced it afterwards.
     */
    public String offerId = "";

    /**
     * v859（1.21.120）起使用。
     * <p>
     * Used since v859 (1.21.120).
     */
    public UUID offerUuid = new UUID(0L, 0L);

    /**
     * {@link #REDIRECT_MARKETPLACE}、{@link #REDIRECT_DRESSING_ROOM} 或 {@link #REDIRECT_SERVER_PAGE}。
     * <p>
     * One of {@link #REDIRECT_MARKETPLACE}, {@link #REDIRECT_DRESSING_ROOM} or {@link #REDIRECT_SERVER_PAGE}.
     */
    public byte redirectType;

    /**
     * v630（1.20.50）之前的字段，之后由 {@link #redirectType} 取代。
     * <p>
     * Field before v630 (1.20.50), superseded by {@link #redirectType} afterwards.
     */
    public boolean shownToAll;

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
        if (this.protocol >= ProtocolInfo.v1_21_120) {
            this.putUUID(this.offerUuid);
            this.putByte(this.redirectType);
        } else if (this.protocol >= ProtocolInfo.v1_20_50) {
            this.putString(this.offerId);
            this.putByte(this.redirectType);
        } else {
            this.putString(this.offerId);
            this.putBoolean(this.shownToAll);
        }
    }
}
