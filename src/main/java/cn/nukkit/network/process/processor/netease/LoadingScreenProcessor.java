package cn.nukkit.network.process.processor.netease;

import cn.nukkit.GameVersion;
import cn.nukkit.PlayerHandle;
import cn.nukkit.api.OnlyNetEase;
import cn.nukkit.level.PlayerChunkTransfer;
import cn.nukkit.network.process.DataPacketProcessor;
import cn.nukkit.network.protocol.ServerboundLoadingScreenPacket;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jetbrains.annotations.NotNull;

@OnlyNetEase
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class LoadingScreenProcessor extends DataPacketProcessor<ServerboundLoadingScreenPacket> {

    public static final LoadingScreenProcessor INSTANCE = new LoadingScreenProcessor();

    @Override
    public void handle(@NotNull PlayerHandle handle, @NotNull ServerboundLoadingScreenPacket packet) {
        if (packet.loadingScreenType == ServerboundLoadingScreenPacket.TYPE_STOP_LOADING_SCREEN
                && packet.loadingScreenId != null) {
            handle.player.finishDimensionLoading(packet.loadingScreenId);
        }
    }

    @Override
    public int getPacketId() {
        return ServerboundLoadingScreenPacket.NETWORK_ID;
    }

    @Override
    public Class<ServerboundLoadingScreenPacket> getPacketClass() {
        return ServerboundLoadingScreenPacket.class;
    }

    @Override
    public boolean isSupported(GameVersion gameVersion) {
        return PlayerChunkTransfer.needsNetEaseViewSync(gameVersion);
    }
}
