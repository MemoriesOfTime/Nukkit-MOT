package cn.nukkit.network.process.processor.common;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.PlayerHandle;
import cn.nukkit.Server;
import cn.nukkit.command.NPCCommandSender;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.passive.EntityNPCEntity;
import cn.nukkit.event.player.PlayerDialogRespondedEvent;
import cn.nukkit.form.element.ElementDialogButton;
import cn.nukkit.form.handler.FormDialogHandler;
import cn.nukkit.form.window.Dialog;
import cn.nukkit.form.window.FormWindowDialog;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.math.Vector3;
import cn.nukkit.network.SourceInterface;
import cn.nukkit.network.protocol.NPCDialoguePacket;
import cn.nukkit.network.protocol.NPCRequestPacket;
import cn.nukkit.network.protocol.NPCRequestPacket.RequestType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetSocketAddress;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NPCRequestProcessorTest {

    private Server server;
    private Player player;
    private PlayerHandle handle;
    private EntityNPCEntity npc;
    private FormWindowDialog dialog;

    @BeforeEach
    void setUp() {
        MockServer.reset();
        server = MockServer.get();
        Level level = server.getDefaultLevel();
        level.isBeingConverted = true;
        when(level.getServer()).thenReturn(server);
        LevelProvider provider = mock(LevelProvider.class);
        when(provider.getLevel()).thenReturn(level);
        FullChunk chunk = mock(FullChunk.class);
        when(chunk.getProvider()).thenReturn(provider);
        npc = new EntityNPCEntity(chunk, Entity.getDefaultNBT(new Vector3(0, 64, 0)));
        when(level.getEntity(npc.getId())).thenReturn(npc);
        dialog = npc.getDialog();
        dialog.addButton("greet");

        player = spy(new Player(mock(SourceInterface.class), 1L, new InetSocketAddress("127.0.0.1", 19132)));
        doReturn(true).when(player).dataPacket(any());
        player.spawned = true;
        player.y = 64;
        player.z = -2;
        handle = new PlayerHandle(player);
    }

    @ParameterizedTest
    @EnumSource(value = RequestType.class, names = {"SET_ACTIONS", "SET_NAME", "SET_SKIN", "SET_INTERACTION_TEXT"})
    void survivalCannotEditThroughEitherDialogPath(RequestType type) {
        npc.onInteract(player, null, null);
        assertSame(dialog, handle.getDialogWindows().getIfPresent(dialog.getSceneName()));
        FormDialogHandler observer = mock(FormDialogHandler.class);
        dialog.addHandler(observer);

        for (String scene : new String[]{"", dialog.getSceneName()}) {
            NPCRequestPacket packet = request(type, scene);
            packet.commandString = type == RequestType.SET_ACTIONS ? "[]" : "changed";
            packet.actionType = 2;
            NPCRequestProcessor.INSTANCE.handle(handle, packet);
        }

        assertEquals(1, dialog.getButtons().size());
        assertEquals("greet", dialog.getButtons().get(0).getText());
        assertEquals("NPC", dialog.getTitle());
        assertEquals("", dialog.getContent());
        assertEquals(0, npc.getVariant());
        verifyNoInteractions(observer);
        verify(server.getPluginManager(), never()).callEvent(any(PlayerDialogRespondedEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"true, false", "false, true", "true, true"})
    void onlyCreativeOperatorsGetTheEditorAndCanSave(boolean op, boolean creative) {
        doReturn(op).when(player).isOp();
        player.gamemode = creative ? Player.CREATIVE : Player.SURVIVAL;
        boolean editor = op && creative;
        npc.onInteract(player, null, null);
        verify(player).showDialogWindow(dialog, !editor);
        assertEquals(editor ? "action.interact.edit" : "action.interact.talk", npc.getInteractButtonText(player));

        NPCRequestPacket packet = request(RequestType.SET_NAME, "");
        packet.commandString = "Guide";
        NPCRequestProcessor.INSTANCE.handle(handle, packet);
        assertEquals(editor ? "Guide" : "NPC", dialog.getTitle());
    }

    @ParameterizedTest
    @CsvSource({"false, true", "true, false"})
    void editorRechecksPermissionsWhenSavingActions(boolean op, boolean creative) {
        doReturn(true).when(player).isOp();
        player.gamemode = Player.CREATIVE;
        npc.onInteract(player, null, null);
        verify(player).showDialogWindow(dialog, false);

        doReturn(op).when(player).isOp();
        player.gamemode = creative ? Player.CREATIVE : Player.SURVIVAL;
        NPCRequestPacket edit = request(RequestType.SET_ACTIONS, "");
        edit.commandString = "[]";
        NPCRequestProcessor.INSTANCE.handle(handle, edit);

        assertEquals(1, dialog.getButtons().size());
        assertEquals("greet", dialog.getButtons().get(0).getText());
        verify(server.getPluginManager(), never()).callEvent(any(PlayerDialogRespondedEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"false, true, 2", "true, false, 2", "true, true, 12.01"})
    void invalidPlayerStateOrDistanceBlocksBuiltInRequests(boolean spawned, boolean alive, double distance) {
        npc.onInteract(player, null, null);
        player.spawned = spawned;
        doReturn(alive).when(player).isAlive();
        player.z = -distance;
        doReturn(true).when(player).isOp();
        player.gamemode = Player.CREATIVE;

        NPCRequestPacket edit = request(RequestType.SET_NAME, "");
        edit.commandString = "Guide";
        NPCRequestProcessor.INSTANCE.handle(handle, edit);
        NPCRequestProcessor.INSTANCE.handle(handle, request(RequestType.EXECUTE_ACTION, ""));
        NPCRequestProcessor.INSTANCE.handle(handle, request(RequestType.EXECUTE_ACTION, dialog.getSceneName()));

        assertEquals("NPC", dialog.getTitle());
        verify(server, never()).dispatchCommand(any(), anyString());
        verify(server.getPluginManager(), never()).callEvent(any(PlayerDialogRespondedEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"true, false", "false, true"})
    void cachedDialogRejectsClosedOrCrossLevelNpc(boolean closed, boolean changedLevel) {
        npc.onInteract(player, null, null);
        npc.closed = closed;
        if (changedLevel) {
            player.level = mock(Level.class);
        }

        NPCRequestProcessor.INSTANCE.handle(handle, request(RequestType.EXECUTE_ACTION, dialog.getSceneName()));

        verify(server, never()).dispatchCommand(any(), anyString());
        verify(server.getPluginManager(), never()).callEvent(any(PlayerDialogRespondedEvent.class));
    }

    @ParameterizedTest
    @NullAndEmptySource
    void nearbyPlayersCanClickConfiguredButtonsWithoutASceneName(String scene) {
        player.z = -12;
        NPCRequestProcessor.INSTANCE.handle(handle, request(RequestType.EXECUTE_ACTION, scene));

        verify(server).dispatchCommand(any(NPCCommandSender.class), eq("greet"));
        verify(player, never()).dataPacket(any(NPCDialoguePacket.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void ordinaryPlayersCanUseConfiguredActions(boolean creative) {
        player.gamemode = creative ? Player.CREATIVE : Player.SURVIVAL;
        dialog.addButton(new ElementDialogButton("Welcome", "welcome", null, ElementDialogButton.Mode.ON_ENTER));
        dialog.addButton(new ElementDialogButton("Bye", "leave", null, ElementDialogButton.Mode.ON_EXIT));
        npc.onInteract(player, null, null);
        String scene = dialog.getSceneName();

        NPCRequestProcessor.INSTANCE.handle(handle, request(RequestType.EXECUTE_OPENING_COMMANDS, scene));
        NPCRequestProcessor.INSTANCE.handle(handle, request(RequestType.EXECUTE_ACTION, scene));
        NPCRequestProcessor.INSTANCE.handle(handle, request(RequestType.EXECUTE_CLOSING_COMMANDS, scene));

        verify(server).dispatchCommand(any(NPCCommandSender.class), eq("welcome"));
        verify(server).dispatchCommand(any(NPCCommandSender.class), eq("greet"));
        verify(server).dispatchCommand(any(NPCCommandSender.class), eq("leave"));
        verify(server.getPluginManager(), times(3)).callEvent(any(PlayerDialogRespondedEvent.class));
        assertNull(handle.getDialogWindows().getIfPresent(scene));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void customDialogKeepsCallbacksAndNavigation(boolean boundToDistantNpc) {
        player.z = -20;
        FormWindowDialog custom = new FormWindowDialog("Plugin", "", boundToDistantNpc ? npc : player);
        Dialog next = mock(Dialog.class);
        custom.addButton(new ElementDialogButton("Next", "", next));
        FormDialogHandler callback = mock(FormDialogHandler.class);
        custom.addHandler(callback);
        custom.send(player);
        String scene = custom.getSceneName();

        NPCRequestPacket click = request(RequestType.EXECUTE_ACTION, scene);
        click.entityRuntimeId = custom.getEntityId();
        NPCRequestProcessor.INSTANCE.handle(handle, click);

        verify(callback).handle(eq(player), argThat(r -> r.getClickedButton() == custom.getButtons().get(0)));
        verify(player).dataPacket(argThat(p -> p instanceof NPCDialoguePacket close
                && close.getAction() == NPCDialoguePacket.Action.CLOSE && scene.equals(close.getSceneName())));
        verify(next).send(player);
        verify(server.getPluginManager()).callEvent(any(PlayerDialogRespondedEvent.class));
        verify(server, never()).dispatchCommand(any(), anyString());
        NPCRequestPacket close = request(RequestType.EXECUTE_CLOSING_COMMANDS, scene);
        close.entityRuntimeId = custom.getEntityId();
        NPCRequestProcessor.INSTANCE.handle(handle, close);
        verify(callback).handle(eq(player), argThat(r -> r.getRequestType() == RequestType.EXECUTE_CLOSING_COMMANDS));
        assertNull(handle.getDialogWindows().getIfPresent(scene));
    }

    @Test
    void invalidButtonDoesNotRunAnAction() {
        NPCRequestPacket packet = request(RequestType.EXECUTE_ACTION, "");
        packet.actionType = 5;
        NPCRequestProcessor.INSTANCE.handle(handle, packet);
        verify(server, never()).dispatchCommand(any(), anyString());
    }

    private NPCRequestPacket request(RequestType type, String scene) {
        NPCRequestPacket packet = new NPCRequestPacket();
        packet.entityRuntimeId = npc.getId();
        packet.sceneName = scene;
        packet.requestType = type;
        packet.commandString = "";
        return packet;
    }
}
