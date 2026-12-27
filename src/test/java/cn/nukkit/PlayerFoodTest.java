package cn.nukkit;

import cn.nukkit.entity.Attribute;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.event.entity.EntityRegainHealthEvent;
import cn.nukkit.event.player.PlayerFoodLevelChangeEvent;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.plugin.PluginManager;
import cn.nukkit.potion.Effect;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 玩家食物系统（{@link PlayerFood}）单元测试。
 * <p>
 * 覆盖以下核心机制：
 * <ul>
 *     <li>Exhaustion 阈值触发与溢出保留</li>
 *     <li>自然生命恢复条件（食物等级 ≥ 18）</li>
 *     <li>静止时食物值与饥饿效果</li>
 *     <li>和平模式下食物系统不重复触发恢复</li>
 * </ul>
 */
class PlayerFoodTest {

    private static Server originalServer;
    private static Server serverMock;
    private PluginManager plugins;

    @BeforeAll
    static void initServer() throws Exception {
        Field instanceField = Server.class.getDeclaredField("instance");
        instanceField.setAccessible(true);
        originalServer = (Server) instanceField.get(null);

        serverMock = mock(Server.class);
        when(serverMock.getDifficulty()).thenReturn(2);

        instanceField.set(null, serverMock);
    }

    @BeforeEach
    void initPlugins() {
        plugins = mock(PluginManager.class);
        when(serverMock.getPluginManager()).thenReturn(plugins);
    }

    @AfterAll
    static void restoreServer() throws Exception {
        Field instanceField = Server.class.getDeclaredField("instance");
        instanceField.setAccessible(true);
        instanceField.set(null, originalServer);
    }

    @Test
    void newAndExistingPlayersKeepTheirBedrockFoodReserves() {
        Player player = createPlayer();
        CompoundTag data = new CompoundTag();
        PlayerFood food = new PlayerFood(player, data);
        assertEquals(20, food.getLevel());
        assertEquals(5f, food.getFoodSaturationLevel());
        assertEquals(0, food.getExhaustion());
        assertEquals(20, data.getInt("foodLevel"));
        assertEquals(5f, data.getFloat("foodSaturationLevel"));

        data.putInt("foodLevel", 18).putFloat("foodSaturationLevel", 15.25f);
        PlayerFood existing = new PlayerFood(player, data);
        assertEquals(18, existing.getLevel());
        assertEquals(15.25f, existing.getFoodSaturationLevel());
        assertEquals(0, existing.getExhaustion());
    }

    @Test
    void savingFoodHonoursPluginOverrides() {
        PlayerFood food = new PlayerFood(createPlayer(), 8, 2) {
            @Override
            public int getLevel() {
                return 16;
            }

            @Override
            public float getFoodSaturationLevel() {
                return 11;
            }
        };
        CompoundTag data = new CompoundTag();
        food.save(data);
        assertEquals(16, data.getInt("foodLevel"));
        assertEquals(11f, data.getFloat("foodSaturationLevel"));
    }

    @Test
    void proxyLoginUsingLegacyConstructorRestoresExhaustionOnlyForInitialFoodData() {
        Player player = createPlayer();
        player.namedTag = new CompoundTag().putInt("foodLevel", 13).putFloat("foodSaturationLevel", 2)
                .putFloat("foodExhaustionLevel", 3.5f);
        player.foodData = new PlayerFood(player, 13, 2);
        assertEquals(3.5f, player.foodData.getExhaustion());
        assertEquals(0, new PlayerFood(player, 20, 20).getExhaustion());
    }

    @Test
    void nonNumericPluginTagDoesNotBreakLoginOrGetOverwritten() {
        CompoundTag data = new CompoundTag().putString("foodExhaustionLevel", "custom");
        PlayerFood food = new PlayerFood(createPlayer(), data);
        assertEquals(0, food.getExhaustion());
        food.save(data);
        assertEquals("custom", data.getString("foodExhaustionLevel"));
    }

    @Test
    void reconnectKeepsExhaustionButRestartsRegenerationTimer() {
        Player player = createPlayer();
        when(player.getHealth()).thenReturn(10f);
        when(player.getMaxHealth()).thenReturn(20);
        PlayerFood food = new PlayerFood(player, 20, 3.25f);
        food.updateFoodExpLevel(2.75);
        food.update(25);
        CompoundTag data = new CompoundTag();
        food.save(data);

        PlayerFood loaded = new PlayerFood(player, data);
        loaded.update(79);
        verify(player, never()).heal(any(EntityRegainHealthEvent.class));
        assertEquals(3.25f, loaded.getFoodSaturationLevel());
        assertEquals(2.75, loaded.getExhaustion());
        loaded.update(1);
        verify(player).heal(any(EntityRegainHealthEvent.class));
        assertEquals(2.25f, loaded.getFoodSaturationLevel());
        assertEquals(4.75, loaded.getExhaustion());
    }

    @Test
    void pluginResetInsideCancelledFoodEventIsSilentAndRestoresFullReserves() {
        Player player = createPlayer();
        PlayerFood food = new PlayerFood(player, 8, 2);
        food.updateFoodExpLevel(3);
        doAnswer(call -> {
            call.getArgument(0, PlayerFoodLevelChangeEvent.class).setCancelled();
            food.reset();
            return null;
        }).doThrow(new AssertionError("reset re-entered food listener"))
                .when(plugins).callEvent(any(PlayerFoodLevelChangeEvent.class));

        food.setLevel(7, 1);

        verify(plugins).callEvent(any(PlayerFoodLevelChangeEvent.class));
        assertEquals(20, food.getLevel());
        assertEquals(20f, food.getFoodSaturationLevel());
        assertEquals(0, food.getExhaustion());
    }

    @Test
    void respawnRestoresBedrockDefaultsAndClearsExhaustionAndTimer() {
        Player player = createPlayer();
        when(player.getHealth()).thenReturn(10f);
        when(player.getMaxHealth()).thenReturn(20);
        PlayerFood food = new PlayerFood(player, 18, 3.25f);
        food.updateFoodExpLevel(2.75);
        food.update(50);

        food.resetOnRespawn();

        assertEquals(20, food.getLevel());
        assertEquals(5f, food.getFoodSaturationLevel());
        assertEquals(0, food.getExhaustion());
        food.update(30);
        verify(player, never()).heal(any(EntityRegainHealthEvent.class));
    }

    @Test
    void respawnStillAllowsPluginsToCancelFoodChange() {
        Player player = createPlayer();
        PlayerFood food = new PlayerFood(player, 9, 8);
        doAnswer(call -> {
            PlayerFoodLevelChangeEvent event = call.getArgument(0);
            assertEquals(20, event.getFoodLevel());
            assertEquals(5f, event.getFoodSaturationLevel());
            event.setCancelled();
            return null;
        }).when(plugins).callEvent(any(PlayerFoodLevelChangeEvent.class));

        food.resetOnRespawn();

        verify(plugins).callEvent(any(PlayerFoodLevelChangeEvent.class));
        assertEquals(9, food.getLevel());
        assertEquals(8f, food.getFoodSaturationLevel());
    }

    @Test
    void pluginExhaustionSettlesImmediatelyWithoutTheBedrockCap() {
        PlayerFood food = new PlayerFood(createPlayer(), 20, 1);
        food.updateFoodExpLevel(8);
        assertEquals(0, food.getFoodSaturationLevel());
        assertEquals(19, food.getLevel());

        food.updateFoodExpLevel(26.5);
        assertEquals(13, food.getLevel());
        assertEquals(2.5, food.getExhaustion());
        food.updateFoodExpLevel(1.5);
        assertEquals(12, food.getLevel());
        verify(plugins, times(9)).callEvent(any(PlayerFoodLevelChangeEvent.class));
        food.update(1);
        assertEquals(12, food.getLevel());
    }

    @Test
    void pluginExhaustionSharesRemainderButLeavesQueuedGameCostsForLaterTicks() {
        PlayerFood food = new PlayerFood(createPlayer(), 20, 0);
        food.addBedrockExhaustion(10.5);
        food.updateFoodExpLevel(1.5);
        assertEquals(19, food.getLevel());
        assertEquals(8, food.getExhaustion());
        food.update(1);
        assertEquals(18, food.getLevel());
        food.update(1);
        assertEquals(17, food.getLevel());
        assertEquals(0, food.getExhaustion());
    }

    @Test
    void negativePluginAdjustmentOffsetsTheNextCharge() {
        PlayerFood food = new PlayerFood(createPlayer(), 20, 0);
        food.updateFoodExpLevel(-4);
        food.updateFoodExpLevel(4);
        assertEquals(0, food.getExhaustion());
        assertEquals(20, food.getLevel());
        verifyNoInteractions(plugins);
    }

    @Test
    void excessivePluginChargeCannotLoopAfterBothReservesAreEmpty() {
        PlayerFood food = new PlayerFood(createPlayer(), 20, 20);
        doAnswer(call -> {
            if (food.getLevel() == 0) throw new AssertionError("charging empty reserves");
            return null;
        }).when(plugins).callEvent(any(PlayerFoodLevelChangeEvent.class));

        food.updateFoodExpLevel(Double.MAX_VALUE);

        assertEquals(0, food.getLevel());
        assertEquals(0, food.getFoodSaturationLevel());
        assertEquals(0, food.getExhaustion());
        verify(plugins, times(40)).callEvent(any(PlayerFoodLevelChangeEvent.class));
    }

    @Test
    void pluginOverrideCanScaleGameplayChargesWithoutChangingTheirTiming() {
        PlayerFood food = new PlayerFood(createPlayer(), 20, 0) {
            @Override
            public void updateFoodExpLevel(double use) {
                super.updateFoodExpLevel(use * 0.5);
            }
        };
        food.addBedrockExhaustion(8);
        assertEquals(4, food.getExhaustion());
        assertEquals(20, food.getLevel());
        food.update(1);
        assertEquals(19, food.getLevel());
        assertEquals(0, food.getExhaustion());
        food.updateFoodExpLevel(8);
        assertEquals(18, food.getLevel());
    }

    @Test
    void throwingOverrideDoesNotLeaveSubsequentPluginCallsDeferred() {
        PlayerFood food = spy(new PlayerFood(createPlayer(), 20, 0));
        doThrow(new IllegalStateException("plugin")).when(food).updateFoodExpLevel(0.2);

        assertThrows(IllegalStateException.class, () -> food.addBedrockExhaustion(0.2));
        food.updateFoodExpLevel(4);

        assertEquals(19, food.getLevel());
        assertEquals(0, food.getExhaustion());
    }

    @Test
    void pluginExhaustionHonoursDisabledFoodSaturationAndPeaceful() {
        Player player = createPlayer();
        PlayerFood food = new PlayerFood(player, 20, 3);
        when(player.isFoodEnabled()).thenReturn(false);
        food.updateFoodExpLevel(5);
        when(player.isFoodEnabled()).thenReturn(true);
        when(player.hasEffect(Effect.SATURATION)).thenReturn(true);
        food.updateFoodExpLevel(5);
        when(player.hasEffect(Effect.SATURATION)).thenReturn(false);
        when(serverMock.getDifficulty()).thenReturn(0);
        try {
            food.updateFoodExpLevel(5);
            assertEquals(0, food.getExhaustion());
            assertEquals(3f, food.getFoodSaturationLevel());
            verifyNoInteractions(plugins);
        } finally {
            when(serverMock.getDifficulty()).thenReturn(2);
        }
    }

    @Test
    void pluginExhaustionKeepsDoublePrecisionAndHonoursEventCancellation() {
        PlayerFood food = new PlayerFood(createPlayer(), 20, 0);
        food.updateFoodExpLevel(3.99999999);
        food.update(1);
        verifyNoInteractions(plugins);
        assertEquals(20, food.getLevel());
        doAnswer(call -> {
            call.getArgument(0, PlayerFoodLevelChangeEvent.class).setCancelled();
            return null;
        }).when(plugins).callEvent(any(PlayerFoodLevelChangeEvent.class));

        food.updateFoodExpLevel(0.00000001);

        verify(plugins).callEvent(any(PlayerFoodLevelChangeEvent.class));
        assertEquals(20, food.getLevel());
        assertEquals(0, food.getExhaustion());
    }

    @Test
    void bedrockExhaustionConsumesAtExactThreshold() {
        PlayerFood food = new PlayerFood(createPlayer(), 20, 20);

        food.addBedrockExhaustion(4);
        assertEquals(20f, food.getFoodSaturationLevel());
        food.update(1);
        assertEquals(19f, food.getFoodSaturationLevel(), 0.0001f);
    }

    @Test
    void bedrockExhaustionRetainsOverflow() {
        PlayerFood food = new PlayerFood(createPlayer(), 20, 20);

        food.addBedrockExhaustion(6);
        food.update(1);
        assertEquals(19f, food.getFoodSaturationLevel(), 0.0001f);

        food.addBedrockExhaustion(2);
        food.update(1);
        assertEquals(18f, food.getFoodSaturationLevel(), 0.0001f);
    }

    @Test
    void bedrockExhaustionHandlesMultipleThresholdCrossings() {
        PlayerFood food = new PlayerFood(createPlayer(), 20, 20);

        food.addBedrockExhaustion(10);

        assertEquals(20f, food.getFoodSaturationLevel());
        food.update(1);
        assertEquals(19f, food.getFoodSaturationLevel());
        food.update(1);
        assertEquals(18f, food.getFoodSaturationLevel(), 0.0001f);
        food.addBedrockExhaustion(2);
        food.update(1);
        assertEquals(17f, food.getFoodSaturationLevel());
    }

    @Test
    void exhaustionIsCappedAndDrainsOncePerTick() {
        Attribute.init();
        assertEquals(20f, Attribute.getAttribute(Attribute.EXHAUSTION).getMaxValue());
        PlayerFood food = new PlayerFood(createPlayer(), 20, 0.4f);
        food.addBedrockExhaustion(24);
        assertEquals(0.4f, food.getFoodSaturationLevel());

        food.update(1);
        assertEquals(0, food.getFoodSaturationLevel());
        assertEquals(20, food.getLevel());
        for (int tick = 1; tick <= 4; tick++) {
            food.update(1);
            assertEquals(20 - tick, food.getLevel());
        }
        food.update(1);
        assertEquals(16, food.getLevel());
    }

    @Test
    void idleAtFullHealthDoesNotConsumeFoodOrSaturation() {
        Player player = createPlayer();
        when(player.getHealth()).thenReturn(20f);
        when(player.getMaxHealth()).thenReturn(20);
        PlayerFood food = new PlayerFood(player, 20, 1);

        for (int tick = 0; tick < 1200; tick++) {
            food.update(1);
        }

        assertEquals(20, food.getLevel());
        assertEquals(1f, food.getFoodSaturationLevel(), 0.0001f);
    }

    @Test
    void hungerEffectConsumesFoodWhileIdleAtFullHealth() {
        Player player = createPlayer();
        when(player.getHealth()).thenReturn(20f);
        when(player.getMaxHealth()).thenReturn(20);
        Effect hunger = new Effect(Effect.HUNGER, "hunger", 0, 0, 0).setDuration(900);
        when(player.getEffect(Effect.HUNGER)).thenReturn(hunger);
        PlayerFood food = new PlayerFood(player, 20, 0);

        food.update(900);

        assertEquals(19, food.getLevel());
    }

    @Test
    void hungerOneReachesBedrockThresholdOnTickEightHundred() {
        Player player = createPlayer();
        Effect hunger = new Effect(Effect.HUNGER, "hunger", 0, 0, 0).setDuration(800);
        when(player.getEffect(Effect.HUNGER)).thenReturn(hunger);
        PlayerFood food = new PlayerFood(player, 20, 0);
        for (int tick = 1; tick < 800; tick++) {
            food.update(1);
            hunger.setDuration(hunger.getDuration() - 1);
        }
        assertEquals(20, food.getLevel());
        food.update(1);
        assertEquals(19, food.getLevel());
        assertEquals(0.000043869, food.getExhaustion(), 0.000001);
    }

    @Test
    void bedrockCountsBothEffectsUntilTheirLastTick() {
        Player player = createPlayer();
        Effect hunger = new Effect(Effect.HUNGER, "hunger", 0, 0, 0).setAmplifier(2).setDuration(40);
        Effect saturation = new Effect(Effect.SATURATION, "saturation", 0, 0, 0).setAmplifier(1).setDuration(7);
        when(player.getEffect(Effect.HUNGER)).thenReturn(hunger);
        when(player.getEffect(Effect.SATURATION)).thenReturn(saturation);
        PlayerFood food = new PlayerFood(player, 5, 0);

        food.update(41);

        assertEquals(19, food.getLevel());
        assertEquals(0f, food.getFoodSaturationLevel());
        assertEquals(0.6, food.getExhaustion(), 0.00001);
    }

    @Test
    void regenerationRequiresEightyEligibleTicksAndCostsSix() {
        Player player = createPlayer();
        when(player.getMaxHealth()).thenReturn(20);
        when(player.getHealth()).thenReturn(20f);
        PlayerFood food = new PlayerFood(player, 20, 0);
        food.addBedrockExhaustion(2.5);
        food.update(30);

        when(player.getHealth()).thenReturn(10f);
        food.update(50);
        verify(player, never()).heal(any(EntityRegainHealthEvent.class));
        food.update(29);
        verify(player, never()).heal(any(EntityRegainHealthEvent.class));
        food.update(1);
        verify(player).heal(any(EntityRegainHealthEvent.class));
        assertEquals(19, food.getLevel());
        assertEquals(4.5, food.getExhaustion());
        food.update(1);
        assertEquals(18, food.getLevel());
        assertEquals(0.5, food.getExhaustion());
    }

    @Test
    void disabledRegenerationResetsTimerAndCancelledHealCostsNothing() {
        Player player = createPlayer();
        when(player.getMaxHealth()).thenReturn(20);
        when(player.getHealth()).thenReturn(10f);
        GameRules rules = player.getLevel().getGameRules();
        PlayerFood food = new PlayerFood(player, 20, 0);
        food.update(30);
        rules.setGameRule(GameRule.NATURAL_REGENERATION, false);
        food.update(1);
        rules.setGameRule(GameRule.NATURAL_REGENERATION, true);
        food.update(49);
        verify(player, never()).heal(any(EntityRegainHealthEvent.class));

        doAnswer(call -> {
            call.getArgument(0, EntityRegainHealthEvent.class).setCancelled();
            return null;
        }).when(player).heal(any(EntityRegainHealthEvent.class));
        food.update(31);
        verify(player).heal(any(EntityRegainHealthEvent.class));
        assertEquals(20, food.getLevel());
        assertEquals(0, food.getExhaustion());
    }

    @Test
    void naturalRegenerationDoesNotTriggerBelowFoodLevel18EvenWithSaturation() {
        Player player = createPlayer();
        when(player.getHealth()).thenReturn(10f);
        when(player.getMaxHealth()).thenReturn(20);
        PlayerFood food = new PlayerFood(player, 17, 5);

        food.update(80);

        verify(player, never()).heal(any(EntityRegainHealthEvent.class));
    }

    @Test
    void naturalRegenerationDoesNotTriggerWithoutFoodOrSaturation() {
        Player player = createPlayer();
        when(player.getHealth()).thenReturn(10f);
        when(player.getMaxHealth()).thenReturn(20);
        PlayerFood food = new PlayerFood(player, 17, 0);

        food.update(80);

        verify(player, never()).heal(any(EntityRegainHealthEvent.class));
    }

    @Test
    void naturalRegenerationAtFoodLevel18ConsumesFoodWithoutSaturation() {
        Player player = createPlayer();
        when(player.getHealth()).thenReturn(10f);
        when(player.getMaxHealth()).thenReturn(20);
        PlayerFood food = new PlayerFood(player, 18, 0);

        food.update(80);

        verify(player).heal(any(EntityRegainHealthEvent.class));
        assertEquals(17, food.getLevel());
    }

    @Test
    void peacefulConsumesOnlySaturationAndRestoresFoodWithRegenerationOff() {
        when(serverMock.getDifficulty()).thenReturn(0);
        try {
            Player player = createPlayer();
            player.getLevel().getGameRules().setGameRule(GameRule.NATURAL_REGENERATION, false);
            PlayerFood food = new PlayerFood(player, 7, 0.25f);
            food.addBedrockExhaustion(12);
            for (int tick = 0; tick <= 10; tick++) {
                player.age = 40 + tick;
                food.update(1);
                assertEquals(0, food.getFoodSaturationLevel());
                assertEquals(Math.max(0, 8 - tick * 4), food.getExhaustion());
                assertEquals(tick < 10 ? 8 : 9, food.getLevel());
            }
            verify(player, never()).attack(any(EntityDamageEvent.class));
        } finally {
            when(serverMock.getDifficulty()).thenReturn(2);
        }
    }

    @Test
    void starvationStillDamagesAtEightyTicksWithRegenerationOff() {
        Player player = createPlayer();
        player.getLevel().getGameRules().setGameRule(GameRule.NATURAL_REGENERATION, false);
        when(player.getHealth()).thenReturn(10f);
        PlayerFood food = new PlayerFood(player, 0, 0);
        food.update(79);
        verify(player, never()).attack(any(EntityDamageEvent.class));
        food.update(1);
        verify(player).attack(argThat((EntityDamageEvent event) ->
                event.getCause() == EntityDamageEvent.DamageCause.HUNGER && event.getFinalDamage() == 1));
    }

    @Test
    void peacefulModeDoesNotDoubleHeal() {
        when(serverMock.getDifficulty()).thenReturn(0);
        try {
            Player player = createPlayer();
            when(player.getHealth()).thenReturn(10f);
            when(player.getMaxHealth()).thenReturn(20);
            PlayerFood food = new PlayerFood(player, 20, 20);

            food.update(80);

            verify(player, never()).heal(any(EntityRegainHealthEvent.class));
        } finally {
            when(serverMock.getDifficulty()).thenReturn(2);
        }
    }

    private static Player createPlayer() {
        Player player = mock(Player.class);
        Level level = mock(Level.class);

        when(player.isFoodEnabled()).thenReturn(true);
        when(player.isAlive()).thenReturn(true);
        when(player.getServer()).thenReturn(serverMock);
        when(player.getLevel()).thenReturn(level);
        when(level.getGameRules()).thenReturn(GameRules.getDefault());

        return player;
    }
}
