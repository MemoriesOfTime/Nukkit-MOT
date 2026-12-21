package cn.nukkit.network.protocol;

import lombok.ToString;

@ToString
public class PositionTrackingDBClientRequestPacket extends DataPacket {

    public static final byte NETWORK_ID = ProtocolInfo.POS_TRACKING_CLIENT_REQUEST_PACKET;
    
    private static final Action[] ACTIONS = Action.values();
    
    private Action action;
    private int trackingId;

    public Action getAction() {
        return action;
    }

    public void setAction(Action action) {
        this.action = action;
    }

    public int getTrackingId() {
        return trackingId;
    }

    public void setTrackingId(int trackingId) {
        this.trackingId = trackingId;
    }

    @Override
    public void encode() {
        reset();
        putByte((byte) action.ordinal());
        putVarInt(trackingId);
    }

    @Override
    public void decode() {
        int actionId = getByte();
        if (actionId < 0 || actionId >= ACTIONS.length) {
            throw new IllegalArgumentException("Unknown PositionTrackingDBClientRequest action: " + actionId);
        }
        action = ACTIONS[actionId];
        trackingId = getVarInt();
    }

    @Override
    public byte pid() {
        return NETWORK_ID;
    }

    public enum Action {
        QUERY
    }
}
