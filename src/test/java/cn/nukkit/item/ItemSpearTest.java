package cn.nukkit.item;

import cn.nukkit.*;
import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityLiving;
import cn.nukkit.event.Cancellable;
import cn.nukkit.event.Event;
import cn.nukkit.event.entity.EntityDamageByEntityEvent;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.event.entity.EntityMotionEvent;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.level.Level;
import cn.nukkit.level.Location;
import cn.nukkit.level.Sound;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.plugin.PluginManager;
import cn.nukkit.potion.Effect;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;

import static cn.nukkit.item.ItemSpear.ChargeTickResult.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * {@link ItemSpear} 的蓄力戳刺、连击耐久与疾跳事件测试。
 * <p>
 * Tests for {@link ItemSpear}: charge stab, jab durability, and lunge events.
 */
class ItemSpearTest {

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @Nested
    class Damage {
        private final Player player = mock(Player.class);
        private final SpearTarget target = mock(SpearTarget.class);

        @BeforeEach
        void setUp() {
            Level level = mock(Level.class);
            PlayerInventory inventory = mock(PlayerInventory.class);
            when(player.getInventory()).thenReturn(inventory);
            when(player.getLevel()).thenReturn(level);
            when(player.isCreative()).thenReturn(true);
            when(player.isUsingItem()).thenReturn(true);
            when(player.getEyeHeight()).thenReturn(1.62f);
            when(player.add(anyDouble(), anyDouble(), anyDouble())).thenReturn(new Location(0, 65.62, 0));
            when(player.getDirectionVector()).thenReturn(new Vector3(0, 0, 1));
            when(player.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(-0.3, 64, -0.3, 0.3, 65.8, 0.3));
            when(level.getBlock(any(Vector3.class))).thenReturn(Block.get(Block.AIR));
            when(level.getNearbyEntities(any(AxisAlignedBB.class), eq(player))).thenReturn(new Entity[]{target});
            when(target.isAlive()).thenReturn(true);
            when(target.getHeight()).thenReturn(1.8f);
            when(target.add(anyDouble(), anyDouble(), anyDouble())).thenReturn(new Location(0, 64.9, 3));
            when(target.attack(any(EntityDamageByEntityEvent.class))).thenReturn(true);
        }

        @ParameterizedTest
        @CsvSource({"5.6, 0, 6", "5.6, -4.4, 10", "10, 4.4, 6"})
        void ironSpearChargeScalesWithClosingSpeed(double attackerSpeed, double targetSpeed, float expectedDamage) {
            ItemSpear spear = new ItemSpearIron();
            when(player.getRecentVelocity()).thenReturn(new Vector3(0, 0, attackerSpeed / 20));
            target.motionZ = targetSpeed / 20;

            assertEquals(HIT, spear.onChargeTick(player, spear.getChargeDelayTicks(), new Long2IntOpenHashMap()));
            assertEquals(expectedDamage, damageEvent().getFinalDamage());
        }

        @ParameterizedTest
        @CsvSource({"wooden, 15", "golden, 15", "stone, 17", "copper, 17", "iron, 20", "diamond, 22", "netherite, 25"})
        void chargeUsesMaterialMultiplier(String material, float expectedDamage) {
            ItemSpear spear = (ItemSpear) Item.fromString("minecraft:" + material + "_spear");
            when(player.getRecentVelocity()).thenReturn(new Vector3(0, 0, 20.25 / 20));

            assertEquals(HIT, spear.onChargeTick(player, spear.getChargeDelayTicks(), new Long2IntOpenHashMap()));
            assertEquals(expectedDamage, damageEvent().getFinalDamage());
        }

        @Test
        void chargeAppliesSharpnessWithLungeEnchantedOnTheSpear() {
            ItemSpear spear = new ItemSpearIron();
            spear.addEnchantment(Enchantment.getEnchantment(Enchantment.ID_DAMAGE_ALL).setLevel(2),
                    Enchantment.getEnchantment(Enchantment.ID_LUNGE).setLevel(3));
            when(player.getRecentVelocity()).thenReturn(new Vector3(0, 0, 0.5));

            assertEquals(HIT, spear.onChargeTick(player, spear.getChargeDelayTicks(), new Long2IntOpenHashMap()));
            assertEquals(12, damageEvent().getFinalDamage());
        }

        @ParameterizedTest
        @CsvSource({"1, 5", "2, 6", "3, 7", "4, 9", "5, 10"})
        void sharpnessJabsMatchBedrockDamageTable(int level, float expectedDamage) {
            ItemSpear spear = new ItemSpearIron();
            spear.addEnchantment(Enchantment.getEnchantment(Enchantment.ID_DAMAGE_ALL).setLevel(level));

            assertTrue(spear.onJab(player));
            assertEquals(expectedDamage, damageEvent().getFinalDamage());
        }

        @ParameterizedTest
        @CsvSource({"false, 4", "true, 10"})
        void fallingWithASpearDoesNotAddCriticalDamage(boolean charge, float expectedDamage) {
            ItemSpear spear = new ItemSpearIron();
            player.speed = new Vector3(0, 1, 0);
            when(player.getAdventureSettings()).thenReturn(mock(AdventureSettings.class));
            doCallRealMethod().when(target).attack(any(EntityDamageByEntityEvent.class));
            doCallRealMethod().when(target).applyCriticalHitModifier(any(EntityDamageEvent.class));

            var ordinaryHit = new EntityDamageByEntityEvent(player, target, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 4);
            target.applyCriticalHitModifier(ordinaryHit);
            assertEquals(6, ordinaryHit.getFinalDamage());

            if (charge) {
                when(player.getRecentVelocity()).thenReturn(new Vector3(0, -1, 0.5));
                assertEquals(HIT, spear.onChargeTick(player, spear.getChargeDelayTicks(), new Long2IntOpenHashMap()));
            } else {
                assertTrue(spear.onJab(player));
            }

            EntityDamageByEntityEvent event = damageEvent();
            assertEquals(expectedDamage, event.getFinalDamage());
            assertFalse(event.isApplicable(EntityDamageEvent.DamageModifier.CRITICAL));
        }

        @ParameterizedTest
        @ValueSource(ints = {Effect.STRENGTH, Effect.WEAKNESS})
        void chargeIgnoresStrengthAndWeakness(int effectId) {
            ItemSpear spear = new ItemSpearIron();
            when(player.getRecentVelocity()).thenReturn(new Vector3(0, 0, 0.5));
            when(player.hasEffect(effectId)).thenReturn(true);
            when(player.getEffect(effectId)).thenReturn(new Effect(effectId, "test effect", 0, 0, 0));

            assertEquals(HIT, spear.onChargeTick(player, spear.getChargeDelayTicks(), new Long2IntOpenHashMap()));
            assertEquals(10, damageEvent().getFinalDamage());
        }

        private EntityDamageByEntityEvent damageEvent() {
            var event = ArgumentCaptor.forClass(EntityDamageByEntityEvent.class);
            verify(target).attack(event.capture());
            return event.getValue();
        }

        private abstract static class SpearTarget extends EntityLiving {
            private SpearTarget() {
                super(null, null);
            }

            @Override
            public boolean attack(EntityDamageEvent source) {
                this.applyCriticalHitModifier(source);
                return true;
            }

            @Override
            public void applyCriticalHitModifier(EntityDamageEvent source) {
                super.applyCriticalHitModifier(source);
            }
        }
    }

    /**
     * The charge can hit during the damage window and only when closing on a target fast enough.
     */
    @Nested
    class Charge {

        private static ItemSpear spear(boolean hits, AtomicInteger attempts) {
            return new ItemSpearIron() {
                @Override
                boolean chargeStab(Player player, int ticksUsed, Long2IntMap lastContactTicks) {
                    attempts.incrementAndGet();
                    return hits;
                }
            };
        }

        private static Player player(ItemSpear spear) {
            Player player = Mockito.mock(Player.class);
            PlayerInventory inventory = Mockito.mock(PlayerInventory.class);
            Mockito.when(player.getInventory()).thenReturn(inventory);
            Mockito.when(player.getLevel()).thenReturn(Mockito.mock(Level.class));
            Mockito.when(player.isUsingItem()).thenReturn(true);
            Mockito.when(inventory.getItemInHandFast()).thenReturn(spear);
            Mockito.when(inventory.setItemInHandIfUnchanged(same(spear), eq(0L))).thenReturn(true);
            return player;
        }

        @Test
        void chargeThatMissesCostsNothing() {
            AtomicInteger attempts = new AtomicInteger();
            ItemSpear spear = spear(false, attempts);
            assertEquals(NO_HIT, spear.onChargeTick(player(spear), 40, new Long2IntOpenHashMap()));
            assertEquals(1, attempts.get());
            assertEquals(0, spear.getDamage());
        }

        @Test
        void chargeThatHitsWearsTheSpearDown() {
            AtomicInteger attempts = new AtomicInteger();
            ItemSpear spear = spear(true, attempts);
            assertEquals(DURABILITY_UPDATED, spear.onChargeTick(player(spear), 40, new Long2IntOpenHashMap()));
            assertEquals(1, spear.getDamage());
        }

        @Test
        void chargeBeforeTheWarmUpDoesNotStrike() {
            AtomicInteger attempts = new AtomicInteger();
            ItemSpear spear = spear(true, attempts);
            assertEquals(NO_HIT, spear.onChargeTick(player(spear), 11, new Long2IntOpenHashMap()));
            assertEquals(0, attempts.get());
            assertEquals(0, spear.getDamage());
        }

        @Test
        void chargeAfterTheDamageWindowDoesNotStrike() {
            AtomicInteger attempts = new AtomicInteger();
            ItemSpear spear = spear(true, attempts);
            assertEquals(NO_HIT, spear.onChargeTick(player(spear), 12 + 225 + 1, new Long2IntOpenHashMap()));
            assertEquals(0, attempts.get());
            assertEquals(0, spear.getDamage());
        }

        @Test
        void chargeWindowFollowsVanillaKineticWeapon() {
            assertEquals(15, new ItemSpearWood().getChargeDelayTicks());
            assertEquals(300, new ItemSpearWood().getChargeDamageTicks());
            assertEquals(14, new ItemSpearGold().getChargeDelayTicks());
            assertEquals(12, new ItemSpearIron().getChargeDelayTicks());
            assertEquals(225, new ItemSpearIron().getChargeDamageTicks());
            assertEquals(8, new ItemSpearNetherite().getChargeDelayTicks());
            assertEquals(175, new ItemSpearNetherite().getChargeDamageTicks());

            assertFalse(ItemSpear.isChargeInWindow(11, 12, 225));
            assertTrue(ItemSpear.isChargeInWindow(12, 12, 225));
            assertTrue(ItemSpear.isChargeInWindow(237, 12, 225));
            assertFalse(ItemSpear.isChargeInWindow(238, 12, 225));
        }

        @Test
        void chargeNeedsVanillaClosingSpeed() {
            Vector3 look = new Vector3(0, 0, 1);
            Vector3 still = new Vector3(0, 0, 0);
            // Sprinting on the ground, 5.6 blocks per second, at a standing target.
            assertTrue(ItemSpear.isChargeFastEnough(ItemSpear.relativeChargeSpeed(new Vector3(0, 0, 0.28), still, look)));
            // Walking, 4.3 blocks per second, is too slow.
            assertFalse(ItemSpear.isChargeFastEnough(ItemSpear.relativeChargeSpeed(new Vector3(0, 0, 0.215), still, look)));
            // Standing still.
            assertFalse(ItemSpear.isChargeFastEnough(ItemSpear.relativeChargeSpeed(still, still, look)));
            // Chasing a target that runs away just as fast closes nothing.
            assertFalse(ItemSpear.isChargeFastEnough(
                    ItemSpear.relativeChargeSpeed(new Vector3(0, 0, 0.28), new Vector3(0, 0, 0.28), look)));
            // Walking into a target that walks towards the spear closes fast enough.
            assertTrue(ItemSpear.isChargeFastEnough(
                    ItemSpear.relativeChargeSpeed(new Vector3(0, 0, 0.215), new Vector3(0, 0, -0.1), look)));
            // Running sideways to the look does not count.
            assertFalse(ItemSpear.isChargeFastEnough(ItemSpear.relativeChargeSpeed(new Vector3(0.28, 0, 0), still, look)));
        }
    }

    /**
     * Regression: 1.21.110+ clients jab with a spear through the attack button
     * ({@code USE_ITEM_ACTION_USE_AS_ATTACK}). The core ignored that action, so a jab neither hit nor
     * wore the spear down. A jab that hits must cost one durability point like any melee hit.
     */
    @Nested
    class JabDurability {

        private static ItemSpear spear(boolean hits) {
            return new ItemSpearIron() {
                @Override
                boolean stab(Player player) {
                    return hits;
                }
            };
        }

        private static Player player(boolean creative) {
            Player player = Mockito.mock(Player.class);
            PlayerInventory inventory = Mockito.mock(PlayerInventory.class);
            Mockito.when(player.getInventory()).thenReturn(inventory);
            Mockito.when(inventory.getItemInHandFast()).thenReturn(Item.get(Item.AIR));
            Mockito.when(player.isCreative()).thenReturn(creative);
            return player;
        }

        @Test
        void jabThatHitsWearsTheSpearDown() {
            ItemSpear spear = spear(true);
            assertTrue(spear.onJab(player(false)));
            assertEquals(1, spear.getDamage());
            assertTrue(spear.onJab(player(false)));
            assertEquals(2, spear.getDamage());
        }

        @Test
        void missedJabCostsNothing() {
            ItemSpear spear = spear(false);
            assertFalse(spear.onJab(player(false)));
            assertEquals(0, spear.getDamage());
        }

        @Test
        void creativeJabKeepsTheSpear() {
            ItemSpear spear = spear(true);
            assertTrue(spear.onJab(player(true)));
            assertEquals(0, spear.getDamage());
        }

        @Test
        void brokenSpearDoesNotJab() {
            ItemSpear spear = spear(true);
            spear.setDamage(spear.getMaxDurability());
            assertFalse(spear.onJab(player(false)));
            assertEquals(spear.getMaxDurability(), spear.getDamage());
        }

        @Test
        void jabWithoutLungeKeepsStill() {
            Player player = player(false);
            ItemSpear spear = spear(true);

            assertTrue(spear.onJab(player));

            verify(player, never()).setMotion(any(Vector3.class));
        }

        @Test
        void jabCoolDownFollowsVanillaSwingDuration() {
            assertEquals(13, new ItemSpearWood().getJabCooldownTicks());
            assertEquals(19, new ItemSpearIron().getJabCooldownTicks());
            assertEquals(23, new ItemSpearNetherite().getJabCooldownTicks());
        }
    }

    @Nested
    class LungeEvent {
        @Test
        void cancellationLeavesMotionSoundAndFoodUntouched() throws Exception {
            Fixture fixture = new Fixture();
            doAnswer(call -> {
                Event event = call.getArgument(0);
                assertEquals("cn.nukkit.event.player.PlayerSpearLungeEvent", event.getClass().getName());
                assertSame(fixture.player, ((cn.nukkit.event.player.PlayerEvent) event).getPlayer());
                assertSame(fixture.spear, event.getClass().getMethod("getSpear").invoke(event));
                ((Cancellable) event).setCancelled(true);
                return null;
            }).when(fixture.events).callEvent(any(Event.class));

            fixture.lunge();

            verify(fixture.player, never()).setMotion(any(Vector3.class));
            verify(fixture.level, never()).addSound(any(), eq(Sound.ITEM_SPEAR_LUNGE));
            verify(fixture.food, never()).addBedrockExhaustion(anyDouble());
            verify(fixture.food, never()).updateFoodExpLevel(anyDouble());
        }

        @Test
        void allowedLungeKeepsVanillaImpulseSoundAndFood() throws Exception {
            Fixture fixture = new Fixture();

            fixture.lunge();

            verify(fixture.events).callEvent(any(Event.class));
            verify(fixture.player).setMotion(new Vector3(0.2, 0.3, 1.3));
            verify(fixture.level).addSound(fixture.player, Sound.ITEM_SPEAR_LUNGE);
            verify(fixture.food).addBedrockExhaustion(4);
            verify(fixture.food).updateFoodExpLevel(4);
        }

        @Test
        void jabLungesEvenWhenItMisses() {
            Fixture fixture = new Fixture();
            when(fixture.spear.getMaxDurability()).thenReturn(100);
            doCallRealMethod().when(fixture.spear).onJab(fixture.player);

            assertFalse(fixture.spear.onJab(fixture.player));

            verify(fixture.spear).stab(fixture.player);
            verify(fixture.player).setMotion(new Vector3(0.2, 0.3, 1.3));
            verify(fixture.level).addSound(fixture.player, Sound.ITEM_SPEAR_LUNGE);
            verify(fixture.food).addBedrockExhaustion(4);
            verify(fixture.food).updateFoodExpLevel(4);
        }

        @Test
        void jabThatHitsStillLungesAndWearsTheSpear() {
            Fixture fixture = new Fixture();
            when(fixture.spear.getMaxDurability()).thenReturn(100);
            when(fixture.spear.stab(fixture.player)).thenReturn(true);
            doCallRealMethod().when(fixture.spear).onJab(fixture.player);

            assertTrue(fixture.spear.onJab(fixture.player));

            verify(fixture.player).setMotion(new Vector3(0.2, 0.3, 1.3));
            verify(fixture.spear).damageSpear(fixture.player);
        }

        @Test
        void chargeAttackNeverLunges() {
            Fixture fixture = new Fixture();
            Long2IntMap contacts = new Long2IntOpenHashMap();
            when(fixture.spear.getMaxDurability()).thenReturn(100);
            when(fixture.spear.getChargeDamageTicks()).thenReturn(100);
            when(fixture.spear.chargeStab(fixture.player, 10, contacts)).thenReturn(true);
            when(fixture.player.getInventory()).thenReturn(mock(PlayerInventory.class));
            when(fixture.player.isUsingItem()).thenReturn(true);
            doCallRealMethod().when(fixture.spear).onChargeTick(fixture.player, 10, contacts);

            assertEquals(HIT, fixture.spear.onChargeTick(fixture.player, 10, contacts));

            verify(fixture.spear).chargeStab(fixture.player, 10, contacts);
            verify(fixture.events, never()).callEvent(any(Event.class));
            verify(fixture.player, never()).setMotion(any(Vector3.class));
            verify(fixture.food, never()).addBedrockExhaustion(anyDouble());
            verify(fixture.food, never()).updateFoodExpLevel(anyDouble());
        }

        @Test
        void unenchantedSpearDoesNotEmitLungeOrMotion() throws Exception {
            Fixture fixture = new Fixture();
            when(fixture.spear.getEnchantmentLevel(Enchantment.ID_LUNGE)).thenReturn(0);

            fixture.lunge();

            verifyNoInteractions(fixture.events);
            verify(fixture.player, never()).setMotion(any(Vector3.class));
        }

        @Test
        void lungeHandlersAreSeparateFromGenericMotionHandlers() throws Exception {
            assertNotSame(EntityMotionEvent.getHandlers(), assertDoesNotThrow(() -> Class.forName("cn.nukkit.event.player.PlayerSpearLungeEvent")).getDeclaredMethod("getHandlers").invoke(null));
        }

        private static final class Fixture {
            final ItemSpear spear = mock(ItemSpear.class);
            final Player player = mock(Player.class);
            final PlayerFood food = spy(new PlayerFood(player, 20, 0));
            final Level level = mock(Level.class);
            final PluginManager events = mock(PluginManager.class);

            Fixture() {
                Server server = mock(Server.class);
                when(server.getPluginManager()).thenReturn(events);
                when(player.getServer()).thenReturn(server);
                when(player.getLevel()).thenReturn(level);
                when(player.getFoodData()).thenReturn(food);
                when(player.isSurvival()).thenReturn(true);
                when(player.getDirectionVector()).thenAnswer(ignored -> new Vector3(0, 0, 1));
                when(player.getMotion()).thenReturn(new Vector3(0.2, 0.3, 0.4));
                when(spear.getEnchantmentLevel(Enchantment.ID_LUNGE)).thenReturn(1);
            }

            void lunge() throws Exception {
                Method lunge = ItemSpear.class.getDeclaredMethod("applyLunge", Player.class);
                lunge.setAccessible(true);
                lunge.invoke(spear, player);
            }
        }
    }
}
