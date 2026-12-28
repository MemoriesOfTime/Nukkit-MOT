package cn.nukkit.network.process.processor.common;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.PlayerHandle;
import cn.nukkit.entity.passive.EntityNPCEntity;
import cn.nukkit.event.player.PlayerDialogRespondedEvent;
import cn.nukkit.form.handler.FormDialogHandler;
import cn.nukkit.form.response.FormResponseDialog;
import cn.nukkit.form.window.FormWindowDialog;
import cn.nukkit.network.process.DataPacketProcessor;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.NPCDialoguePacket;
import cn.nukkit.network.protocol.NPCRequestPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jetbrains.annotations.NotNull;

@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NPCRequestProcessor extends DataPacketProcessor<NPCRequestPacket> {

    public static final NPCRequestProcessor INSTANCE = new NPCRequestProcessor();

    @Override
    public void handle(@NotNull PlayerHandle playerHandle, @NotNull NPCRequestPacket pk) {
        Player player = playerHandle.player;
        if (!player.spawned || !player.isAlive()) {
            return;
        }
        if (isEditRequest(pk.requestType) && !EntityNPCEntity.canEdit(player)) {
            return;
        }

        boolean hasScene = pk.sceneName != null && !pk.sceneName.isEmpty();
        FormWindowDialog dialog;
        EntityNPCEntity npc = null;
        if (hasScene) {
            dialog = playerHandle.getDialogWindows().getIfPresent(pk.sceneName);
            if (dialog == null) {
                return;
            }
            if (pk.requestType == NPCRequestPacket.RequestType.EXECUTE_CLOSING_COMMANDS) {
                playerHandle.getDialogWindows().invalidate(pk.sceneName);
            }
            // 插件可以把独立的对话框绑定到同一个 NPC。
            // Plugins can bind their own dialogs to the same NPC.
            if (dialog.getBindEntity() instanceof EntityNPCEntity bound && bound.getDialog() == dialog) {
                npc = bound;
            }
        } else if (player.level.getEntity(pk.entityRuntimeId) instanceof EntityNPCEntity target) {
            npc = target;
            dialog = npc.getDialog();
            if (dialog == null) {
                return;
            }
        } else {
            return;
        }
        if (npc != null && (npc.level != player.level || npc.isClosed() || !player.canInteract(npc, 12))) {
            return;
        }

        FormResponseDialog response = new FormResponseDialog(pk, dialog);
        for (FormDialogHandler handler : dialog.getHandlers()) {
            handler.handle(player, response);
        }
        player.getServer().getPluginManager().callEvent(new PlayerDialogRespondedEvent(player, dialog, response));

        if (!hasScene || pk.requestType != NPCRequestPacket.RequestType.EXECUTE_ACTION || response.getClickedButton() == null) {
            return;
        }
        // The client cannot close a named dialog on its own after a button click.
        NPCDialoguePacket closeWindowPacket = new NPCDialoguePacket();
        closeWindowPacket.setUniqueEntityId(pk.entityRuntimeId);
        closeWindowPacket.setSceneName(response.getSceneName());
        closeWindowPacket.setAction(NPCDialoguePacket.Action.CLOSE);
        player.dataPacket(closeWindowPacket);
        if (response.getClickedButton().getNextDialog() != null) {
            response.getClickedButton().getNextDialog().send(player);
        }
    }

    private static boolean isEditRequest(NPCRequestPacket.RequestType type) {
        return switch (type) {
            case SET_ACTIONS, SET_NAME, SET_SKIN, SET_INTERACTION_TEXT -> true;
            case EXECUTE_ACTION, EXECUTE_OPENING_COMMANDS, EXECUTE_CLOSING_COMMANDS -> false;
        };
    }

    @Override
    public int getPacketId() {
        return ProtocolInfo.toNewProtocolID(ProtocolInfo.NPC_REQUEST_PACKET);
    }

    @Override
    public Class<? extends DataPacket> getPacketClass() {
        return NPCRequestPacket.class;
    }

    @Override
    public boolean isSupported(GameVersion gameVersion) {
        return gameVersion.getProtocol() >= ProtocolInfo.v1_1_0;
    }
}
