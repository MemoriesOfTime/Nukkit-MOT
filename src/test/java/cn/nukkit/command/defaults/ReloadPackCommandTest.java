package cn.nukkit.command.defaults;

import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.command.CommandSender;
import cn.nukkit.lang.TextContainer;
import cn.nukkit.lang.TranslationContainer;
import cn.nukkit.resourcepacks.ResourcePackManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class ReloadPackCommandTest {

    @BeforeAll
    static void initialize() {
        MockServer.init();
    }

    @Test
    void reloadsOnlyServerDataPacks() {
        Server server = mock(Server.class);
        CommandSender sender = mock(CommandSender.class);
        ResourcePackManager manager = mock(ResourcePackManager.class);
        when(sender.getServer()).thenReturn(server);
        when(sender.hasPermission("nukkit.command.reloadpack")).thenReturn(true);
        when(server.getResourcePackManager()).thenReturn(manager);
        when(server.getOnlinePlayers()).thenReturn(Collections.emptyMap());
        when(manager.reloadPacksWithResult(false)).thenReturn(new ResourcePackManager.ReloadResult(2, 1, 0));

        assertTrue(new ReloadPackCommand("reloadpack").execute(sender, "reloadpack", new String[0]));

        verify(manager).reloadPacksWithResult(false);
        verify(manager, never()).reloadPacks();
    }

    @Test
    void reportsFailedLoaders() {
        Server server = mock(Server.class);
        CommandSender sender = mock(CommandSender.class);
        ResourcePackManager manager = mock(ResourcePackManager.class);
        when(sender.getServer()).thenReturn(server);
        when(sender.hasPermission("nukkit.command.reloadpack")).thenReturn(true);
        when(server.getResourcePackManager()).thenReturn(manager);
        when(server.getOnlinePlayers()).thenReturn(Collections.emptyMap());
        when(manager.reloadPacksWithResult(false)).thenReturn(new ResourcePackManager.ReloadResult(2, 1, 1));

        assertTrue(new ReloadPackCommand("reloadpack").execute(sender, "reloadpack", new String[0]));

        ArgumentCaptor<TextContainer> messages = ArgumentCaptor.forClass(TextContainer.class);
        verify(sender, times(3)).sendMessage(messages.capture());
        assertTrue(messages.getAllValues().stream()
                .anyMatch(message -> message instanceof TranslationContainer translation
                        && "nukkit.command.reloadpack.failed".equals(translation.getText())));
    }

    @Test
    void requiresPermission() {
        Server server = mock(Server.class);
        CommandSender sender = mock(CommandSender.class);
        when(sender.getServer()).thenReturn(server);
        when(sender.hasPermission("nukkit.command.reloadpack")).thenReturn(false);

        assertTrue(new ReloadPackCommand("reloadpack").execute(sender, "reloadpack", new String[0]));

        verifyNoInteractions(server);
    }
}
