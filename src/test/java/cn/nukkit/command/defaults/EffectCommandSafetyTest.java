package cn.nukkit.command.defaults;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.command.utils.CommandLogger;
import cn.nukkit.event.entity.EntityPotionEffectEvent;
import cn.nukkit.level.Location;
import cn.nukkit.network.protocol.MobEffectPacket;
import cn.nukkit.potion.Effect;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EffectCommandSafetyTest {

    @BeforeAll
    static void init() {
        MockServer.init();
        Effect.init();
    }

    @Test
    void infiniteUsesTheBedrockDurationWithoutAllowingNegativeSeconds() {
        var player = mock(Player.class);
        var server = MockServer.get();
        when(player.getServer()).thenReturn(server);
        when(player.getLocation()).thenAnswer(i -> new Location(0, 64, 0, server.getDefaultLevel()));
        when(player.isEntity()).thenReturn(true);
        when(player.asEntity()).thenReturn(player);
        var command = new EffectCommand("effect");
        var log = mock(CommandLogger.class, RETURNS_SELF);
        String[] args = {"@s", "night_vision", "infinite", "1", "true"};
        var result = command.getParamTree().matchAndParse(player, "effect", args);
        assertNotNull(result);
        assertEquals(1, command.execute(player, "effect", result, log));
        var captured = ArgumentCaptor.forClass(Effect.class);
        verify(player).addEffect(captured.capture(), eq(EntityPotionEffectEvent.Cause.COMMAND));
        Effect effect = captured.getValue();
        assertEquals(Effect.NIGHT_VISION, effect.getId());
        assertEquals(-1, effect.getDuration());
        assertEquals(1, effect.getAmplifier());
        assertFalse(effect.isVisible());
        args[2] = "-1";
        result = command.getParamTree().matchAndParse(player, "effect", args);
        assertNotNull(result);
        assertEquals(0, command.execute(player, "effect", result, log));
        verify(log).addNumTooSmall(2, 0);
    }

    @Test
    void removingAnInfiniteEffectSendsItsLastDurationAmplifierAndParticles() {
        Player player = mock(Player.class);
        when(player.getServer()).thenReturn(MockServer.get());
        when(player.canReceiveEffectPacket(Effect.NIGHT_VISION)).thenReturn(true);
        Effect.getEffect(Effect.NIGHT_VISION).setDuration(-1).setAmplifier(2).setVisible(false).remove(player);

        var packet = ArgumentCaptor.forClass(MobEffectPacket.class);
        verify(player).dataPacket(packet.capture());
        var removal = packet.getValue();
        assertEquals(MobEffectPacket.EVENT_REMOVE, removal.eventId);
        assertEquals(Effect.NIGHT_VISION, removal.effectId);
        assertEquals(-1, removal.duration);
        assertEquals(2, removal.amplifier);
        assertFalse(removal.particles);
    }

    @Test
    void acceptsOnlyBoundedDurations() {
        assertTrue(EffectCommand.isSafeDurationSeconds(0));
        assertTrue(EffectCommand.isSafeDurationSeconds(EffectCommand.MAX_DURATION_SECONDS));

        assertFalse(EffectCommand.isSafeDurationSeconds(-1));
        assertFalse(EffectCommand.isSafeDurationSeconds(EffectCommand.MAX_DURATION_SECONDS + 1));
        assertFalse(EffectCommand.isSafeDurationSeconds(Integer.MAX_VALUE));
    }

    @Test
    void acceptsOnlyBoundedAmplifiers() {
        assertTrue(EffectCommand.isSafeAmplifier(0));
        assertTrue(EffectCommand.isSafeAmplifier(EffectCommand.MAX_AMPLIFIER));

        assertFalse(EffectCommand.isSafeAmplifier(-1));
        assertFalse(EffectCommand.isSafeAmplifier(EffectCommand.MAX_AMPLIFIER + 1));
        assertFalse(EffectCommand.isSafeAmplifier(Integer.MAX_VALUE));
    }

    @Test
    void vanillaUpperBoundsAreAccepted() {
        assertTrue(EffectCommand.isSafeDurationSeconds(999_999));
        assertTrue(EffectCommand.isSafeAmplifier(254));
    }

    @Test
    void valuesBeyondVanillaBoundsAreRejected() {
        assertFalse(EffectCommand.isSafeDurationSeconds(1_000_001));
        assertFalse(EffectCommand.isSafeDurationSeconds(9_999_999));
        assertFalse(EffectCommand.isSafeAmplifier(99999));
    }
}
