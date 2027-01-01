package cn.nukkit;

import cn.nukkit.network.protocol.UpdateAbilitiesPacket;
import cn.nukkit.network.protocol.types.AbilityLayer;
import cn.nukkit.network.protocol.types.PlayerAbility;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.*;

class AdventureSettingsTest {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void spectatorKeepsOperatorStatusWithoutBuildOrMineAbilities(boolean operator) {
        Player player = mock(Player.class);
        player.gameVersion = GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
        when(player.isOp()).thenReturn(operator);
        when(player.isSpectator()).thenReturn(true);
        var settings = new AdventureSettings(player);
        settings.set(AdventureSettings.Type.BUILD, false);
        settings.set(AdventureSettings.Type.MINE, false);
        settings.update(false);

        var sent = ArgumentCaptor.forClass(UpdateAbilitiesPacket.class);
        verify(player).dataPacket(sent.capture());
        var packet = sent.getValue();
        assertEquals(operator ? UpdateAbilitiesPacket.PlayerPermission.OPERATOR
                : UpdateAbilitiesPacket.PlayerPermission.MEMBER, packet.getPlayerPermission());
        assertEquals(2, packet.getAbilityLayers().size());
        assertEquals(AbilityLayer.Type.SPECTATOR, packet.getAbilityLayers().get(1).getLayerType());
        for (var layer : packet.getAbilityLayers()) {
            assertEquals(operator, layer.getAbilityValues().contains(PlayerAbility.OPERATOR_COMMANDS));
            assertFalse(layer.getAbilityValues().contains(PlayerAbility.BUILD));
            assertFalse(layer.getAbilityValues().contains(PlayerAbility.MINE));
        }
    }
}
