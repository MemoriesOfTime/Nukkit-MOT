package cn.nukkit.network.protocol.types;

/**
 * 在线音乐播放状态，线路上为小写字符串。
 * <p>
 * Online music playback state; lowercase string on the wire.
 *
 * @since v2250 1.26.70.23
 */
public enum MusicPlaybackState {
    LOCAL("local"),
    ONLINE("online"),
    NOT_FOUND("notfound"),
    PENDING("pending");

    private final String name;

    MusicPlaybackState(String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }

    public static MusicPlaybackState fromName(String name) {
        for (MusicPlaybackState state : values()) {
            if (state.name.equals(name)) {
                return state;
            }
        }
        return PENDING;
    }
}
