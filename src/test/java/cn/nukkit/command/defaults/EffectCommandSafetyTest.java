package cn.nukkit.command.defaults;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.command.CommandSender;
import cn.nukkit.command.utils.CommandLogger;
import cn.nukkit.entity.Entity;
import cn.nukkit.event.entity.EntityPotionEffectEvent;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.level.Location;
import cn.nukkit.network.SourceInterface;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.MobEffectPacket;
import cn.nukkit.potion.Effect;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import java.net.InetSocketAddress;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EffectCommandSafetyTest {

    @BeforeAll
    static void init() {
        MockServer.init();
        Effect.init();
        when(MockServer.get().getLanguage()).thenReturn(new BaseLang("eng"));
    }

    private Player playerWithEffects() {
        var player = spy(new Player(mock(SourceInterface.class), 1L, new InetSocketAddress("127.0.0.1", 19132)));
        doReturn("Alex").when(player).getName();
        doReturn(true).when(player).dataPacket(any(DataPacket.class));
        player.getEffects().put(Effect.NIGHT_VISION, Effect.getEffect(Effect.NIGHT_VISION).setDuration(-1));
        player.getEffects().put(Effect.HASTE, Effect.getEffect(Effect.HASTE).setDuration(200));
        return player;
    }

    @ParameterizedTest
    @CsvSource({"clear, night_vision", "night_vision, 0"})
    void removingOneEffectKeepsTheOthersAndFailsIfRepeated(String first, String second) {
        var player = playerWithEffects();
        var level = MockServer.get().getDefaultLevel();
        var sender = mock(CommandSender.class);
        when(sender.getLocation()).thenReturn(new Location(0, 64, 0, level));
        when(level.getEntities()).thenReturn(new Entity[]{player});
        var command = new EffectCommand("effect");
        var log = mock(CommandLogger.class, RETURNS_SELF);
        var result = command.getParamTree().matchAndParse(sender, "effect", new String[]{"@p", first, second});
        assertNotNull(result);
        assertEquals(1, command.execute(sender, "effect", result, log));
        assertFalse(player.hasEffect(Effect.NIGHT_VISION));
        verify(player).removeEffect(Effect.NIGHT_VISION, EntityPotionEffectEvent.Cause.COMMAND);
        assertEquals(0, command.execute(sender, "effect", result, log));
        verify(log).addError("commands.effect.failure.notActive", Effect.getEffect(Effect.NIGHT_VISION).getName(), "Alex");
        assertTrue(player.hasEffect(Effect.HASTE));
    }

    @Test
    void onlyOmittingTheEffectNameClearsAllEffects() {
        var player = playerWithEffects();
        doNothing().when(player).sendCommandOutput(any());
        var command = new EffectCommand("effect");
        var tree = command.getParamTree();
        assertNull(tree.matchAndParse(player, "effect", new String[]{"@s", "clear", "unknown_effect"}));
        assertNull(tree.matchAndParse(player, "effect", new String[]{"@s", "clear", "haste", "1"}));
        var result = tree.matchAndParse(player, "effect", new String[]{"@s", "clear"});
        assertNotNull(result);
        assertEquals(1, command.execute(player, "effect", result, mock(CommandLogger.class, RETURNS_SELF)));
        assertTrue(player.getEffects().isEmpty());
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
