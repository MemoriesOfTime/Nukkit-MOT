package cn.nukkit;

import cn.nukkit.block.*;
import cn.nukkit.event.entity.EntityMotionEvent;
import cn.nukkit.event.player.PlayerInvalidMoveEvent;
import cn.nukkit.event.player.PlayerJumpEvent;
import cn.nukkit.event.player.PlayerKickEvent;
import cn.nukkit.event.player.PlayerMoveEvent;
import cn.nukkit.level.GameRules;
import cn.nukkit.math.Vector3;
import cn.nukkit.network.process.DataPacketManager;
import cn.nukkit.network.protocol.*;
import cn.nukkit.network.protocol.types.AuthInputAction;
import cn.nukkit.plugin.PluginManager;
import cn.nukkit.potion.Effect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

import java.util.Map;

import static cn.nukkit.PlayerMovementCollisionGateTest.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 验证下落速度偏差以及从收包到纠正、踢出的完整决策。
 * <p>
 * Checks fall speed and the path from movement packets to flight corrections and kicks.
 */
class PlayerFallCheckTest {

    private static final float GRAVITY = 0.08f;
    private static final float DRAG = 0.02f;
    private static final double DIFF_THRESHOLD = 1.0;

    /**
     * 计算期望下落速度（物理约定：负=下落）
     */
    private static double expectedVelocity(int inAirTicks, int startAirTicks) {
        double t = inAirTicks - startAirTicks;
        return (-GRAVITY / (double) DRAG) - (-GRAVITY / (double) DRAG) * Math.exp(-(double) DRAG * t);
    }

    private static boolean shouldTrigger(double speedY, int inAirTicks, int startAirTicks) {
        return Player.flightSpeedExcess(speedY, expectedVelocity(inAirTicks, startAirTicks)) > DIFF_THRESHOLD;
    }

    // ========== 正常下落：不触发 ==========

    @ParameterizedTest(name = "正常下落 inAirTicks={0}")
    @CsvSource({"21, 5", "30, 5", "50, 5", "100, 5", "149, 5"})
    void normalFalling_doesNotTrigger(int inAirTicks, int startAirTicks) {
        double ev = expectedVelocity(inAirTicks, startAirTicks);
        // 正常下落：speed.y = -expectedVelocity（符号相反，大小相等）
        double speedY = -ev;

        assertFalse(shouldTrigger(speedY, inAirTicks, startAirTicks),
                "正常下落不应触发校正: inAirTicks=" + inAirTicks + ", speed.y=" + speedY + ", expected=" + ev);
    }

    @Test
    void normalFallingWithSmallVariance_doesNotTrigger() {
        int inAirTicks = 50;
        int startAirTicks = 5;
        double ev = expectedVelocity(inAirTicks, startAirTicks);
        // 模拟客户端与服务端的微小物理误差（±0.5 blocks/tick）
        double speedY = -ev + 0.5;

        assertFalse(shouldTrigger(speedY, inAirTicks, startAirTicks),
                "小幅偏差下落不应触发校正");
    }

    // ========== 悬停：触发 ==========

    @ParameterizedTest(name = "悬停 inAirTicks={0}")
    @CsvSource({"25, 5", "30, 5", "50, 5"})
    void hovering_triggers(int inAirTicks, int startAirTicks) {
        double speedY = 0.001;

        assertTrue(shouldTrigger(speedY, inAirTicks, startAirTicks),
                "悬停应触发校正: inAirTicks=" + inAirTicks);
    }

    // ========== 非法上升：触发 ==========

    @Test
    void flyingUp_triggers() {
        int inAirTicks = 30;
        int startAirTicks = 5;
        double ev = expectedVelocity(inAirTicks, startAirTicks);
        // 作弊：以期望下落速度的相同幅度上升
        double speedY = ev;

        double diff = Player.flightSpeedExcess(speedY, ev);
        assertTrue(diff > DIFF_THRESHOLD,
                "非法上升 diff 应远大于阈值: diff=" + diff);
        assertTrue(shouldTrigger(speedY, inAirTicks, startAirTicks),
                "非法上升（speed.y=" + speedY + "）应触发校正");
    }

    @Test
    void slowFlyingUp_triggers() {
        int inAirTicks = 30;
        int startAirTicks = 5;
        // 缓慢上升 0.5 blocks/tick
        double speedY = -0.5;

        assertTrue(shouldTrigger(speedY, inAirTicks, startAirTicks),
                "缓慢上升应触发校正");
    }

    // ========== 方向区分：abs版本会漏判的场景 ==========

    @Test
    void absVersionWouldMiss_butSumVersionCatches() {
        int inAirTicks = 30;
        int startAirTicks = 5;
        double ev = expectedVelocity(inAirTicks, startAirTicks);
        // 作弊：上升速度恰好等于 abs(expectedVelocity)
        double speedY = ev; // 负值，与 expected 同号

        // abs 版本: |abs(ev) - abs(speedY)| = |abs(ev) - abs(ev)| = 0 → 漏判
        double absDiff = Math.abs(Math.abs(ev) - Math.abs(speedY));
        assertEquals(0, absDiff, 0.0001, "abs 版本 diff 为 0，会漏判");

        double sumDiff = Player.flightSpeedExcess(speedY, ev);
        assertTrue(sumDiff > DIFF_THRESHOLD, "sum 版本正确检测到非法上升: diff=" + sumDiff);
    }

    // ========== 边界条件 ==========

    @Test
    void fastDescentDoesNotTriggerButFreshLevelMovementDoes() {
        assertFalse(shouldTrigger(7.473, 151, 5));
        assertTrue(shouldTrigger(0, 30, 5));
    }

    @Test
    void earlyAirTicks_expectedVelocityPositive_doesNotTrigger() {
        // 起跳阶段 startAirTicks 较大，使 expectedVelocity > 0
        int inAirTicks = 21;
        int startAirTicks = 30; // 模拟跳跃后 startAirTicks > inAirTicks
        double ev = expectedVelocity(inAirTicks, startAirTicks);

        assertTrue(ev > 0, "跳跃上升阶段 expectedVelocity 应为正");
        assertFalse(shouldTrigger(-1.0, inAirTicks, startAirTicks),
                "expectedVelocity > 0 时不应触发（玩家在跳跃上升阶段）");
    }

    @Nested
    class FlightCheck {
        private final Map<String, Block> blocks = ground(1);
        private final TestPlayer player = player(blocks);
        private final PluginManager plugins = player.getServer().getPluginManager();
        private PlayerKickEvent kick;

        @BeforeEach
        void setUp() {
            Mockito.when(player.getServer().getDifficulty()).thenReturn(2);
            Mockito.when(player.level.getGameRules()).thenReturn(GameRules.getDefault());
            player.lastUpdate = TICK[0];
            player.onGround = true;
            player.protocol = ProtocolInfo.v1_26_70;
            player.gameVersion = GameVersion.byProtocol(player.protocol, false);
            Mockito.doAnswer(call -> {
                kick = call.getArgument(0);
                kick.setCancelled();
                return null;
            }).when(plugins).callEvent(Mockito.any(PlayerKickEvent.class));
        }

        @ParameterizedTest
        @CsvSource({"false,4.25", "true,4.25", "false,4.295", "true,4.295"})
        void supportedEdgeLandingAndStationaryReportsAreSafe(boolean netEase, double x) {
            player.protocol = netEase ? ProtocolInfo.v1_21_2 : ProtocolInfo.v1_26_70;
            player.gameVersion = GameVersion.byProtocol(player.protocol, netEase);
            player.place(x, FLOOR + 0.121338, 0.5);
            player.recalculateBoundingBox(false);
            player.inAirTicks = 50;
            player.onGround = false;
            for (int i = 0; i <= 200; i++) {
                player.input(x, FLOOR, null);
                player.onUpdate(++TICK[0]);
            }
            assertEquals(FLOOR, player.y);
            assertEquals(0, player.motionPackets);
            assertNull(kick);
            Mockito.verify(plugins, Mockito.never()).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
        }

        private void assertNoCorrection() {
            assertEquals(0, player.motionPackets);
            assertEquals(0, player.selfPositionPackets);
            assertNull(kick);
        }

        private void assertCorrectedAndKicked() {
            assertEquals(1, player.motionPackets);
            assertNotNull(kick);
            assertEquals(PlayerKickEvent.Reason.FLYING_DISABLED, kick.getReasonEnum());
            assertTrue(kick.getExtraData().contains("type=MOVE"));
            assertTrue(player.getInAirTicks() >= 150);
        }

        private void putBlock(Block block, int x, int y) {
            block.setComponents(x, y, 0);
            blocks.put(x + ":" + y + ":0", block);
        }

        @Test
        void standingOnTheOuterEdgeOfAFenceIsSupported() {
            putBlock(new BlockFence(), 3, FLOOR);
            player.place(3.85, FLOOR + 1.7, 0.5);
            player.recalculateBoundingBox(false);
            player.onGround = false;
            for (int i = 0; i < 220; i++) {
                player.input(3.85, FLOOR + 1.5, null);
                player.onUpdate(++TICK[0]);
            }
            assertEquals(FLOOR + 1.5, player.y, 0.0001);
            assertNoCorrection();
        }

        @ParameterizedTest
        @CsvSource({"true,0.09376", "false,0.18251"})
        void bedrockSurfaceSupportsStandingButNotHovering(boolean lilyPad, double height) {
            putBlock(lilyPad ? new BlockWaterLily() : new BlockTrapdoor(), 0, FLOOR);
            player.place(0.5, FLOOR + 1, 0.5);
            player.onGround = false;
            for (int i = 0; i < 210; i++) {
                player.input(0.5, FLOOR + height, null);
                player.onUpdate(++TICK[0]);
            }
            assertEquals(FLOOR + height, player.y, 0.0001);
            assertNoCorrection();
            for (int i = 0; i < 210 && kick == null; i++) {
                player.input(0.5, FLOOR + 0.25, null);
                player.onUpdate(++TICK[0]);
            }
            assertCorrectedAndKicked();
        }

        @Test
        void highFallOntoSlimeCanBounceWithoutAJumpAction() {
            putBlock(new BlockSlime(), 0, FLOOR - 1);
            player.place(0.5, FLOOR + 4.246578, 0.5);
            player.onGround = false;
            for (double height : new double[]{0.673646, 0}) {
                player.input(0.5, FLOOR + height, null);
                player.onUpdate(++TICK[0]);
            }
            // NetEase 898, Y=301 to Y=5. The first two rebound positions arrived together.
            reboundUntilLanding(FLOOR, 3.429876, 2);
            assertEquals(FLOOR, player.y);
            assertNoCorrection();
        }

        private void reboundUntilLanding(double top, double velocity, int firstBatch) {
            double y = top;
            for (int i = 0; i < 80; i++) {
                y = Math.max(top, y + velocity);
                player.input(0.5, y, null);
                if (i + 1 >= firstBatch) player.onUpdate(++TICK[0]);
                if (y == top) break;
                velocity = (velocity - 0.08) * 0.98;
            }
        }

        @ParameterizedTest
        @ValueSource(ints = {0, 4})
        void fallingFramesBeforeSlimeContactDoNotConsumeReboundVelocity(int offset) {
            putBlock(new BlockSlime(), 0, FLOOR - 1);
            player.place(0.5, FLOOR + 231, 0.5);
            player.onGround = false;
            double y = player.y;
            double velocity = 0;
            int landings = 0;
            for (int frame = 1; frame <= 230 && landings < 3; frame++) {
                velocity = (velocity - 0.08) * 0.98;
                y += velocity;
                if (y <= FLOOR) {
                    y = FLOOR;
                    velocity = -velocity;
                    landings++;
                }
                player.input(0.5, y, null);
                if ((frame + offset) % 8 == 0 || landings == 3) player.onUpdate(++TICK[0]);
            }
            assertEquals(3, landings);
            assertEquals(FLOOR, player.y);
            assertNoCorrection();
        }

        @Test
        void powderSnowSlowsMovementOnlyWhileInContact() {
            TestPlayer sinking = Mockito.spy(player);
            Mockito.doReturn(true).when(sinking).isInPowderSnow();
            sinking.place(0.5, FLOOR + 30, 0.5);
            sinking.onGround = false;
            for (int i = 1; i <= 200; i++) {
                sinking.input(0.5, FLOOR + 30 - i * 0.1176, null);
                sinking.onUpdate(++TICK[0]);
            }
            assertEquals(0, sinking.motionPackets);
            assertNull(kick);

            Mockito.doReturn(false).when(sinking).isInPowderSnow();
            for (int i = 0; i < 210 && kick == null; i++) {
                sinking.input(0.5, FLOOR + 6.48, null);
                sinking.onUpdate(++TICK[0]);
                if (i < 20) assertNull(kick);
            }
            assertEquals(1, sinking.motionPackets);
            assertNotNull(kick);
            assertEquals(PlayerKickEvent.Reason.FLYING_DISABLED, kick.getReasonEnum());
        }

        @ParameterizedTest
        @ValueSource(doubles = {0.6566, 2.59162})
        void bedReboundCanShareTheLandingTick(double rebound) {
            putBlock(new BlockBed(), 0, FLOOR);
            player.place(0.5, FLOOR + 6.37107, 0.5);
            player.onGround = false;
            player.inAirTicks = 119;
            player.input(0.5, FLOOR + 2.812453, null);
            player.onUpdate(++TICK[0]);
            double top = FLOOR + 0.56251;
            player.input(0.5, top, null);
            reboundUntilLanding(top, rebound, 1);
            assertEquals(top, player.y, 0.0001);
            assertNoCorrection();
            hover(210);
            assertCorrectedAndKicked();
        }

        @ParameterizedTest
        @CsvSource({"3.747764,1.614683,2.047052", "2.13808,0.96065,1.12925", "4.273,2.142,2.047"})
        void landingAndReboundingFromSlimeInOneTickIsSafe(double from, double before, double rebound) {
            putBlock(new BlockSlime(), 0, FLOOR - 1);
            player.place(0.5, FLOOR + from, 0.5);
            player.onGround = false;
            player.inAirTicks = 70;
            player.input(0.5, FLOOR + before, null);
            player.onUpdate(++TICK[0]);
            player.input(0.5, FLOOR, null);
            reboundUntilLanding(FLOOR, rebound, 1);
            assertEquals(FLOOR, player.y);
            assertNoCorrection();
        }

        @ParameterizedTest
        @ValueSource(doubles = {0, 0.03, 0.15})
        void honeySlowsDescentButCannotSupportAHoverBesideTheWall(double oscillation) {
            for (int y = FLOOR; y < FLOOR + 40; y++) putBlock(new BlockHoneyBlock(), 0, y);
            player.place(1.24, FLOOR + 32, 0.5);
            player.recalculateBoundingBox(false);
            player.onGround = false;
            for (int i = 1; i <= 200; i++) {
                player.input(1.24, FLOOR + 32 - i * 0.12, null);
                player.onUpdate(++TICK[0]);
            }
            assertEquals(FLOOR + 8, player.y, 0.0001);
            assertNoCorrection();

            for (int i = 0; i < 210 && kick == null; i++) {
                player.input(1.24, FLOOR + 8 + i % 2 * oscillation, null);
                player.onUpdate(++TICK[0]);
            }
            assertCorrectedAndKicked();
        }

        @Test
        void sprintJumpCanShareTheLandingBatchAfterALongFall() {
            player.place(-0.85, FLOOR + 4.762278, 0.5);
            player.inAirTicks = 93;
            player.onGround = false;
            player.input(-0.57, FLOOR + 1.535834, null);
            player.onUpdate(++TICK[0]);
            player.onUpdate(++TICK[0]);
            player.onUpdate(++TICK[0]);

            // 实测三帧同批，已离地 0.7532 格，但相对上次结算仍然是下降。
            // Three captured frames land and jump 0.7532 blocks, still below the previous settled position.
            player.input(-0.29, FLOOR, null);
            player.input(0.30, FLOOR + 0.42, AuthInputAction.START_JUMPING);
            player.input(0.64, FLOOR + 0.7532, null);
            player.onUpdate(++TICK[0]);
            assertEquals(FLOOR + 0.7532, player.y, 0.0001);

            double y = FLOOR + 0.7532;
            double velocity = 0.3332;
            for (int i = 1; i <= 10; i++) {
                velocity = (velocity - 0.08) * 0.98;
                y = Math.max(FLOOR, y + velocity);
                player.input(0.64 + i * 0.32, y, null);
                player.onUpdate(++TICK[0]);
            }
            assertEquals(FLOOR, player.y, 0.0001);
            assertNoCorrection();
        }

        @Test
        void landingAndTakeoffQueuedWhileThePreviousFrameWaitsForSettlement() throws InterruptedException {
            player.gameVersion = GameVersion.V1_21_130_NETEASE;
            player.protocol = player.gameVersion.getProtocol();
            player.place(-0.30624, FLOOR + 1.25221, 0.5);
            player.inAirTicks = 40;
            player.onGround = false;
            for (int x = 4; x <= 7; x++) putBlock(new BlockStone(), x, FLOOR - 1);

            // 网易端实测。上一帧收包后主线程停顿 360 毫秒，积压七帧在下一刻才收到。
            // NetEase trace. The main thread stalled for 360 ms after receipt, then drained seven frames one tick later.
            player.input(0.02104, FLOOR + 1.17677, null);
            Thread.sleep(360);
            player.onUpdate(++TICK[0]);
            player.input(0.34436, FLOOR + 1.02443, null);
            player.input(0.66406, FLOOR + 0.79675, null);
            player.input(0.98047, FLOOR + 0.49521, null);
            player.input(1.29388, FLOOR + 0.12131, null);
            player.input(1.60457, FLOOR, null);
            player.input(2.21469, FLOOR + 0.42, AuthInputAction.START_JUMPING);
            player.input(2.5733, FLOOR + 0.75321, null);
            player.onUpdate(++TICK[0]);
            assertEquals(2.5733, player.x, 0.0001);

            double[] heights = {1.00135, 1.16612, 1.2492, 1.25221, 1.17677, 1.02443, 0.79675, 0.49521, 0.12131, 0};
            for (int i = 0; i < heights.length; i++) {
                player.input(2.5733 + (i + 1) * 0.33, FLOOR + heights[i], null);
                player.onUpdate(TICK[0] += i == 0 ? 7 : 1);
            }
            assertEquals(FLOOR, player.y, 0.0001);
            assertNoCorrection();
            Mockito.verify(plugins, Mockito.never()).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
        }

        @Test
        void airborneLowPointsCannotRenewJumpGrace() {
            player.place(0.5, FLOOR + 3, 0.5);
            player.onGround = false;
            for (int i = 0; i < 110 && kick == null; i++) {
                player.input(0.5, FLOOR + 2.95, null);
                player.onUpdate(++TICK[0]);
                player.input(0.5, FLOOR + 2.85, null);
                player.input(0.5, FLOOR + 3, AuthInputAction.START_JUMPING);
                player.onUpdate(++TICK[0]);
            }
            assertCorrectedAndKicked();
        }

        @Test
        void oneTickCannotContainRepeatedLandingsFromAHover() {
            player.place(0.5, FLOOR + 1, 0.5);
            player.onGround = false;
            for (int i = 0; i < 210 && kick == null; i++) {
                double x = 0.5 + (i % 2) * 0.1;
                for (int step = 1; step <= 4; step++) player.input(x, FLOOR + 1 - step * 0.25, null);
                player.input(x, FLOOR + 0.42, AuthInputAction.START_JUMPING);
                player.input(x, FLOOR + 0.753, null);
                player.input(x, FLOOR + 1, null);
                player.onUpdate(++TICK[0]);
            }
            assertCorrectedAndKicked();
        }

        @Test
        void jumpBeforeQueuedLandingIsStillAJump() {
            player.protocol = ProtocolInfo.v1_20_0;
            player.gameVersion = GameVersion.byProtocol(player.protocol, false);
            MockServer.get().serverAuthoritativeMovementMode = 0;
            player.place(0.5, FLOOR + 1.5, 0.5);
            player.inAirTicks = 42;
            player.onGround = false;
            var landing = new MovePlayerPacket();
            landing.protocol = player.protocol;
            landing.gameVersion = player.gameVersion;
            landing.x = landing.z = 0.5f;
            landing.y = FLOOR + 1.62f;
            player.handleDataPacket(landing);
            var jump = new PlayerActionPacket();
            jump.protocol = player.protocol;
            jump.gameVersion = player.gameVersion;
            jump.action = PlayerActionPacket.ACTION_JUMP;
            player.handleDataPacket(jump);
            player.onUpdate(++TICK[0]);

            assertTrue(player.onGround);
            assertNull(kick);
            Mockito.verify(plugins).callEvent(Mockito.any(PlayerJumpEvent.class));
        }

        @ParameterizedTest
        @ValueSource(ints = {ProtocolInfo.v1_19_20, ProtocolInfo.v1_19_30_23, ProtocolInfo.v1_20_10,
                ProtocolInfo.v1_20_30_24, ProtocolInfo.v1_26_70})
        void staleFlightRequestsResyncOnceWithoutClearingAirTime(int protocol) {
            DataPacketManager.registerDefaultProcessors();
            player.protocol = protocol;
            player.gameVersion = GameVersion.byProtocol(protocol, false);
            player.inAirTicks = 48;
            for (int i = 0; i < 2; i++) {
                if (protocol < ProtocolInfo.v1_19_30_23) {
                    var settings = new AdventureSettingsPacket();
                    settings.protocol = protocol;
                    settings.gameVersion = player.gameVersion;
                    settings.entityUniqueId = player.getId();
                    settings.setFlag(AdventureSettingsPacket.FLYING, true);
                    player.handleDataPacket(settings);
                } else if (protocol < ProtocolInfo.v1_20_30_24) {
                    var request = new RequestAbilityPacket();
                    request.protocol = protocol;
                    request.gameVersion = player.gameVersion;
                    request.setBuffer(new byte[]{18, 1, 1, 0, 0, 0, 0});
                    request.decode();
                    assertTrue(request.feof());
                    player.handleDataPacket(request);
                } else {
                    player.input(0.5, FLOOR, AuthInputAction.START_FLYING);
                }
            }
            assertNull(kick);
            assertFalse(player.getAdventureSettings().get(AdventureSettings.Type.FLYING));
            assertEquals(0, player.abilityPackets);
            player.resetPacketCounters();
            assertEquals(1, player.abilityPackets);
            assertEquals(48, player.getInAirTicks());
        }

        @Test
        void legacyNoClipIsRejectedEvenWithAFlightRequest() {
            DataPacketManager.registerDefaultProcessors();
            player.protocol = ProtocolInfo.v1_19_20;
            player.gameVersion = GameVersion.byProtocol(player.protocol, false);
            var settings = new AdventureSettingsPacket();
            settings.protocol = player.protocol;
            settings.gameVersion = player.gameVersion;
            settings.entityUniqueId = player.getId();
            settings.setFlag(AdventureSettingsPacket.NO_CLIP, true);
            settings.setFlag(AdventureSettingsPacket.FLYING, true);
            player.handleDataPacket(settings);
            assertNotNull(kick);
            assertTrue(kick.getExtraData().contains("NO_CLIP"));
            assertFalse(player.getAdventureSettings().get(AdventureSettings.Type.NO_CLIP));
        }

        @ParameterizedTest
        @CsvSource({"1,1", "2,1", "20,1", "80,1", "128,1", "256,1", "80,2", "128,2", "256,3", "256,4", "256,8"})
        void jumpBoostIsDeterminedAtTakeoffEvenIfItExpires(int level, int batch) {
            if (batch > 1) {
                player.protocol = ProtocolInfo.v1_21_130;
                player.gameVersion = GameVersion.byProtocol(player.protocol, true);
            }
            var boost = new Effect(Effect.JUMP, "Jump Boost", 34, 255, 76).setAmplifier(level - 1).setDuration(2);
            player.getEffects().put(Effect.JUMP, boost);
            double y = FLOOR;
            double velocity = 0.42 + 0.1 * level;
            for (int tick = 0; tick < 500; tick++) {
                if (tick == 2) player.getEffects().remove(Effect.JUMP);
                // 网易客户端单帧最多上移 16 格，内部速度仍按起跳冲量衰减。
                // The NetEase client caps a step at 16 blocks but retains the launch velocity.
                y = Math.max(FLOOR, y + (batch == 1 ? velocity : Math.min(16, velocity)));
                player.input(0.5, y, tick == 0 ? AuthInputAction.START_JUMPING : null);
                if (tick % batch == 0 || y == FLOOR) {
                    player.onUpdate(++TICK[0]);
                    assertEquals(y, player.y, 0.0001, "jump tick " + tick);
                }
                if (batch > 1 && tick == 0) player.onUpdate(++TICK[0]);
                if (y == FLOOR) break;
                velocity = (velocity - 0.08) * 0.98;
            }
            assertEquals(FLOOR, player.y);
            assertTrue(player.onGround);
            assertNull(kick);
            assertEquals(0, player.selfPositionPackets);
            Mockito.verify(plugins, Mockito.never()).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
        }

        @ParameterizedTest
        @ValueSource(doubles = {0.5, 0.55})
        void groundedInputInSameBatchDoesNotConsumeJumpVelocity(double x) {
            player.getEffects().put(Effect.JUMP, new Effect(Effect.JUMP, "Jump Boost", 34, 255, 76).setAmplifier(127));
            player.input(x, FLOOR, null);
            double velocity = 0.42 + 0.1 * 128;
            double y = FLOOR + velocity;
            player.input(x, y, AuthInputAction.START_JUMPING);
            player.onUpdate(++TICK[0]);
            assertEquals(y, player.y, 0.0001);
            y += (velocity - 0.08) * 0.98;
            player.input(x, y, null);
            player.onUpdate(++TICK[0]);
            assertEquals(y, player.y, 0.0001);
            assertEquals(0, player.selfPositionPackets);
        }

        @ParameterizedTest
        @ValueSource(ints = {Effect.SLOW_FALLING, Effect.LEVITATION})
        void resettingFallDistanceInMidairDoesNotEraseTheUpwardJumpImpulse(int id) {
            player.getEffects().put(Effect.JUMP, new Effect(Effect.JUMP, "Jump Boost", 34, 255, 76).setAmplifier(127));
            player.getEffects().put(id, new Effect(id, "effect", 0, 0, 0));
            player.input(0.5, FLOOR + 13.22, AuthInputAction.START_JUMPING);
            player.onUpdate(++TICK[0]);
            // EntityLiving.entityBaseTick resets fall distance every tick with these effects.
            player.resetFallDistance();
            player.getEffects().remove(Effect.JUMP);
            player.input(0.5, FLOOR + 13.22 + 12.8772, null);
            player.onUpdate(++TICK[0]);
            assertEquals(FLOOR + 26.0972, player.y, 0.0001);
            assertEquals(0, player.selfPositionPackets);
        }

        @ParameterizedTest
        @ValueSource(ints = {2, 5})
        void delayedJumpFramesOnlyConsumeTheirOwnVelocity(int frames) {
            player.protocol = ProtocolInfo.v1_21_130;
            player.gameVersion = GameVersion.byProtocol(player.protocol, true);
            player.getEffects().put(Effect.JUMP, new Effect(Effect.JUMP, "Jump Boost", 34, 255, 76).setAmplifier(255));
            double velocity = 26.02;
            double y = FLOOR;
            for (int i = 0; i < 46; i++) {
                y += Math.min(16, velocity);
                player.input(0.5, y, i == 0 ? AuthInputAction.START_JUMPING : null);
                player.onUpdate(++TICK[0]);
                velocity = (velocity - 0.08) * 0.98;
            }
            assertEquals(FLOOR + 626.3751, player.y, 0.001);
            for (int i = 0; i < 7; i++) player.onUpdate(++TICK[0]);
            for (int i = 0; i < frames; i++) {
                y += velocity;
                player.input(0.5, y, null);
                velocity = (velocity - 0.08) * 0.98;
            }
            player.onUpdate(++TICK[0]);
            assertEquals(y, player.y, 0.0001);
            assertEquals(0, player.selfPositionPackets);
            assertNull(kick);
        }

        @ParameterizedTest
        @CsvSource({"8,9,true", "1,9,false", "8,10,false", "16,16,true", "20,21,false"})
        void largeBoostBatchesRequireARealServerGap(int gap, int frames, boolean allowed) {
            player.protocol = ProtocolInfo.v1_21_130;
            player.gameVersion = GameVersion.byProtocol(player.protocol, true);
            player.getEffects().put(Effect.JUMP, new Effect(Effect.JUMP, "Jump Boost", 34, 255, 76).setAmplifier(255));
            double velocity = 26.02;
            double y = FLOOR;
            for (int frame = 0; frame < 30; frame++) {
                y += Math.min(16, velocity);
                player.input(0.5, y, frame == 0 ? AuthInputAction.START_JUMPING : null);
                player.onUpdate(++TICK[0]);
                velocity = (velocity - 0.08) * 0.98;
            }
            player.getEffects().remove(Effect.JUMP);
            assertEquals(0, player.selfPositionPackets);
            for (int i = 1; i < gap; i++) player.onUpdate(++TICK[0]);
            ++TICK[0];
            for (int frame = 0; frame < frames; frame++) {
                y += velocity;
                player.input(0.5, y, null);
                velocity = (velocity - 0.08) * 0.98;
            }
            player.onUpdate(TICK[0]);
            if (allowed) {
                assertEquals(y, player.y, 0.0001);
                assertNoCorrection();
            } else {
                assertTrue(player.selfPositionPackets > 0);
                assertTrue(player.y < y);
            }
        }

        @ParameterizedTest
        @ValueSource(ints = {2, 4, 8})
        void oneBatchedFallAndSubsequentFastDescentNeverCountAsFlight(int batch) {
            player.place(6.5, 475, 0.5);
            player.onGround = false;
            double y = player.y;
            double velocity = 0;
            for (int i = 1; i <= 165; i++) {
                velocity = (velocity - 0.08) * 0.98;
                y += velocity;
                player.input(6.5, y, null);
                if (i < 151 || i >= 150 + batch) player.onUpdate(++TICK[0]);
            }
            assertEquals(y, player.y, 0.0001);
            assertEquals(0, player.selfPositionPackets);
            assertNull(kick);
            Mockito.verify(plugins, Mockito.never()).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
        }

        @ParameterizedTest
        @ValueSource(doubles = {0.0, 0.12, -0.08})
        void sustainedUnsupportedFlightRequiresCorrectionAndFreshEvidence(double dy) {
            player.place(0.5, 110, 0.5);
            player.onGround = false;
            int correction = -1;
            for (int i = 1; i <= 200 && kick == null; i++) {
                player.input(0.5, 111 + dy * i, null);
                player.onUpdate(++TICK[0]);
                if (player.motionPackets > 0 && correction < 0) correction = i;
            }

            assertTrue(correction > 20 && correction < 150);
            assertCorrectedAndKicked();
        }

        @Test
        void batchedNearHoverWithSmallHeightChangesIsStillChecked() {
            player.place(0.5, 110, 0.5);
            player.onGround = false;
            for (int i = 1; i <= 200 && kick == null; i++) {
                double y = 110 - i * 0.02;
                player.input(0.5, y + 0.01, null);
                player.input(0.5, y, null);
                player.onUpdate(++TICK[0]);
            }
            assertCorrectedAndKicked();
        }

        @Test
        void repeatedDeniedRequestsCannotHideAirbornePositions() {
            hover(3);
            for (int i = 0; i < 210 && kick == null; i++) {
                player.input(0.5, FLOOR + 3, AuthInputAction.START_FLYING);
                player.onUpdate(++TICK[0]);
            }
            assertFalse(player.getAdventureSettings().get(AdventureSettings.Type.FLYING));
            assertCorrectedAndKicked();
        }

        @Test
        void batchedOscillationsWithoutNetDescentAreStillChecked() {
            for (int i = 0; i < 210 && kick == null; i++) {
                double y = FLOOR + 3 + (i % 2) * 0.15;
                player.input(0.5, y, null);
                player.input(0.5, y, null);
                player.onUpdate(++TICK[0]);
            }
            assertCorrectedAndKicked();
        }

        @Test
        void shortInputGapsDoNotGenerateOrEraseFlightEvidence() {
            player.place(0.5, 100, 0.5);
            player.onGround = false;
            for (int tick = 1; tick <= 255 && kick == null; tick++) {
                boolean fresh = tick % 18 < 12;
                if (fresh) player.input(0.5, 100, null);
                int motions = player.motionPackets;
                player.onUpdate(++TICK[0]);
                if (!fresh) {
                    assertEquals(motions, player.motionPackets);
                    assertNull(kick);
                }
            }
            assertEquals(1, player.motionPackets);
            assertNotNull(kick);
            assertTrue(player.getInAirTicks() >= 150);
        }

        @Test
        void aFallingClientThatPausesDuringTheSameGapsLandsNormally() {
            player.place(0.5, 310, 0.5);
            player.onGround = false;
            double y = player.y;
            double velocity = 0;
            for (int tick = 1; tick <= 240 && y > FLOOR; tick++) {
                if (tick % 18 < 12) {
                    velocity = (velocity - 0.08) * 0.98;
                    y = Math.max(FLOOR, y + velocity);
                    player.input(0.5, y, null);
                }
                player.onUpdate(++TICK[0]);
            }
            assertTrue(player.onGround);
            assertEquals(FLOOR, player.y);
            assertNoCorrection();
        }

        @Test
        void flatMovementOffTheEdgeCannotKeepTheLastGroundContact() {
            player.place(4.25, FLOOR, 0.5);
            for (int i = 1; i <= 220 && kick == null; i++) {
                player.input(4.25 + i * 0.04, FLOOR, null);
                player.onUpdate(++TICK[0]);
            }
            assertCorrectedAndKicked();
        }

        @Test
        void revokingPersonalFlightAllowsLandingButNotContinuedHover() {
            player.setAllowFlight(true);
            hover(200);
            assertEquals(0, player.motionPackets);
            assertNull(kick);
            player.setAllowFlight(false);
            for (int i = 1; i <= 10; i++) {
                player.input(0.5, FLOOR + Math.max(0, 3 - 0.04 * i * i), null);
                player.onUpdate(++TICK[0]);
            }
            assertEquals(FLOOR, player.y);
            assertEquals(0, player.motionPackets);
            assertNull(kick);
            hover(200);
            assertEquals(1, player.motionPackets);
            assertNotNull(kick);
            assertTrue(player.getInAirTicks() >= 150);
        }

        @ParameterizedTest
        @ValueSource(ints = {ProtocolInfo.v1_2_0, ProtocolInfo.v1_20_0})
        void legacyClaimOfGroundContactCannotSustainFlight(int protocol) {
            player.protocol = protocol;
            player.gameVersion = GameVersion.byProtocol(protocol, false);
            MockServer.get().serverAuthoritativeMovementMode = 0;
            for (int i = 0; i < 210 && kick == null; i++) {
                var move = new MovePlayerPacket();
                move.protocol = protocol;
                move.gameVersion = player.gameVersion;
                move.x = 0.5f + i * 0.025f;
                move.y = FLOOR + 6 + 1.62f;
                move.z = 0.5f;
                move.onGround = true;
                player.handleDataPacket(move);
                player.onUpdate(++TICK[0]);
            }
            assertCorrectedAndKicked();
        }

        @ParameterizedTest
        @ValueSource(doubles = {0.09376, 0.6})
        void fallDamageToleranceCannotSustainAHoverAboveTheFloor(double height) {
            for (int i = 0; i < 220 && kick == null; i++) {
                player.input(0.5, FLOOR + height, null);
                player.onUpdate(++TICK[0]);
            }
            assertCorrectedAndKicked();
        }

        @Test
        void removingTheFloorOnlyCountsNewUnsupportedReports() {
            player.input(0.5, FLOOR, null);
            player.onUpdate(++TICK[0]);
            blocks.clear();
            for (int i = 0; i < 210; i++) player.onUpdate(++TICK[0]);
            assertEquals(0, player.motionPackets);
            assertNull(kick);
            for (int i = 0; i < 210 && kick == null; i++) {
                player.input(0.5, FLOOR, null);
                player.onUpdate(++TICK[0]);
            }
            assertCorrectedAndKicked();
        }

        @Test
        void horizontalHoverAfterLongFallCannotBeKickedOnTheFirstDeviation() {
            player.inAirTicks = 155;
            player.place(0.5, 100, 0.5);
            player.onGround = false;
            for (int i = 1; i <= 60 && kick == null; i++) {
                player.input(0.5 + i * 0.05, 100, null);
                player.onUpdate(++TICK[0]);
                if (i <= 5) assertEquals(0, player.motionPackets);
                if (i == 10) assertEquals(1, player.motionPackets);
                if (i <= 30) assertNull(kick);
            }
            assertEquals(1, player.motionPackets);
            assertNotNull(kick);
        }

        private void hover(int ticks) {
            for (int i = 0; i < ticks && kick == null; i++) {
                player.input(0.5, FLOOR + 3, null);
                player.onUpdate(++TICK[0]);
            }
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void pluginCanPreventFlightCorrectionAndKick(boolean cancel) {
            Mockito.doAnswer(call -> {
                PlayerInvalidMoveEvent event = call.getArgument(0);
                if (cancel) event.setCancelled();
                else event.setRevert(false);
                return null;
            }).when(plugins).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
            hover(200);
            Mockito.verify(plugins, Mockito.atLeastOnce()).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
            assertEquals(0, player.motionPackets);
            assertNull(kick);
        }

        @Test
        void cancelledMotionPacketCannotCountAsDelivered() {
            player.cancelMotionPacket = true;
            hover(200);
            assertTrue(player.motionPackets > 0);
            assertNull(kick);
            player.cancelMotionPacket = false;
            hover(20);
            assertNull(kick);
            hover(20);
            assertNotNull(kick);
        }

        @Test
        void cancelledMotionEventCannotCountAsDelivered() {
            Server server = player.getServer();
            boolean previous = server.callEntityMotionEv;
            try {
                server.callEntityMotionEv = true;
                player.justCreated = false;
                Mockito.doAnswer(call -> {
                    EntityMotionEvent event = call.getArgument(0);
                    event.setCancelled();
                    return null;
                }).when(plugins).callEvent(Mockito.any(EntityMotionEvent.class));
                hover(200);
                Mockito.verify(plugins, Mockito.atLeastOnce()).callEvent(Mockito.any(EntityMotionEvent.class));
                assertEquals(0, player.motionPackets);
                assertNull(kick);
            } finally {
                server.callEntityMotionEv = previous;
            }
        }

        @ParameterizedTest
        @ValueSource(ints = {Effect.LEVITATION, Effect.SLOW_FALLING})
        void legalAirEffectsClearEvidenceOnlyWhileActive(int id) {
            hover(60);
            assertEquals(1, player.motionPackets);
            player.getEffects().put(id, new Effect(id, "effect", 0, 0, 0).setDuration(200));
            hover(200);
            assertEquals(1, player.motionPackets);
            assertNull(kick);
            player.getEffects().remove(id);
            hover(20);
            assertNull(kick);
            hover(180);
            assertEquals(2, player.motionPackets);
            assertNotNull(kick);
        }

        @ParameterizedTest
        @CsvSource({"80,1", "80,4", "256,1", "256,3"})
        void levitationCanEndBeforeTheApex(int level, int batch) {
            var levitation = new Effect(Effect.LEVITATION, "Levitation", 0, 0, 0).setAmplifier(level - 1);
            player.getEffects().put(Effect.LEVITATION, levitation);
            double y = FLOOR;
            double velocity = 0;
            for (int tick = 1; tick <= 800; tick++) {
                if (tick == 73) player.getEffects().remove(Effect.LEVITATION);
                velocity = (tick <= 72 ? 0.8 * velocity + 0.01 * level : velocity - 0.08) * 0.98;
                y = Math.max(FLOOR, y + velocity);
                player.input(0.5, y, null);
                if (tick % batch == 0 || y == FLOOR) {
                    player.onUpdate(++TICK[0]);
                    if (tick <= 72) player.resetFallDistance();
                    assertEquals(y, player.y, 0.0001, "levitation tick " + tick);
                }
                if (y == FLOOR) break;
            }
            assertTrue(player.onGround);
            assertEquals(FLOOR, player.y);
            assertNull(kick);
            assertEquals(0, player.motionPackets);
            assertEquals(0, player.selfPositionPackets);
        }

        @Test
        void expiredLevitationCannotGrantANewLiftOrSustainHover() {
            player.place(0.5, FLOOR + 2, 0.5);
            player.onGround = false;
            var levitation = new Effect(Effect.LEVITATION, "Levitation", 0, 0, 0).setAmplifier(255);
            player.getEffects().put(Effect.LEVITATION, levitation);
            player.input(0.5, FLOOR + 3, null);
            player.onUpdate(++TICK[0]);
            player.getEffects().remove(Effect.LEVITATION);
            player.input(0.5, FLOOR + 14, null);
            assertNull(player.newPosition);
            assertEquals(1, player.selfPositionPackets);
            hover(200);
            assertEquals(1, player.motionPackets);
            assertNotNull(kick);
        }

        @Test
        void finalLevitationFramesCanArriveTogetherAfterServerExpiry() {
            player.place(0.5, 385.98251, 0.5);
            player.onGround = false;
            var levitation = new Effect(Effect.LEVITATION, "Levitation", 0, 0, 0).setAmplifier(255);
            player.getEffects().put(Effect.LEVITATION, levitation);
            // Protocol 2259 reported two final upward steps in the same tick.
            player.input(0.5, 397.59592, null);
            player.onUpdate(++TICK[0]);
            player.getEffects().remove(Effect.LEVITATION);
            player.input(0.5, 409.20963, null);
            player.input(0.5, 420.82358, null);
            player.onUpdate(++TICK[0]);
            assertEquals(420.82358, player.y, 0.0001);
            assertEquals(0, player.selfPositionPackets);
        }

        @Test
        void batchedFallCannotHideAnOversizedStep() {
            player.place(0.5, 100, 0.5);
            player.onGround = false;
            player.input(0.5, 97, null);
            player.input(0.5, 94, null);
            player.input(0.5, 89, null);
            assertEquals(1, player.selfPositionPackets);
            assertEquals(100, player.y);
        }

        @Test
        void extraReportsCannotExtendVerticalAllowanceIndefinitely() {
            player.place(0.5, 100, 0.5);
            player.onGround = false;
            for (int i = 1; i <= 8; i++) player.input(0.5, 100 - 3.8 * i, null);
            assertEquals(0, player.selfPositionPackets);
            player.input(0.5, 100 - 3.8 * 9, null);
            assertEquals(1, player.selfPositionPackets);
        }

        @Test
        void highJumpBoostDoesNotAuthorizeAnotherLaunchOrAHover() {
            var boost = new Effect(Effect.JUMP, "Jump Boost", 34, 255, 76).setAmplifier(255);
            player.getEffects().put(Effect.JUMP, boost);
            player.input(11, FLOOR + 14, AuthInputAction.START_JUMPING);
            assertNull(player.newPosition);
            player.input(1.6, FLOOR + 14, AuthInputAction.START_JUMPING);
            assertNull(player.newPosition);
            player.input(0.5, FLOOR - 14, null);
            assertNull(player.newPosition);
            player.input(0.5, FLOOR + 27, AuthInputAction.START_JUMPING);
            assertNull(player.newPosition);
            player.input(0.5, FLOOR + 2, AuthInputAction.START_JUMPING);
            player.onUpdate(++TICK[0]);
            player.input(0.5, FLOOR + 16, AuthInputAction.START_JUMPING);
            assertNull(player.newPosition);
            assertEquals(5, player.selfPositionPackets);
            for (int i = 0; i < 200 && kick == null; i++) {
                player.input(0.5, FLOOR + 2 + i * 0.1, AuthInputAction.START_JUMPING);
                player.onUpdate(++TICK[0]);
            }
            assertEquals(1, player.motionPackets);
            assertNotNull(kick);
        }

        @Test
        void interruptedJumpCanResumeAfterALongGapWithoutCorrection() {
            player.place(0.5, 90, 0.5);
            player.onGround = false;
            player.input(0.5, 91, null);
            player.onUpdate(++TICK[0]);
            for (int tick = 0; tick < 200; tick++) player.onUpdate(++TICK[0]);
            double y = player.y;
            double velocity = 0;
            for (int tick = 0; tick < 40 && y > FLOOR; tick++) {
                velocity = (velocity - 0.08) * 0.98;
                y = Math.max(FLOOR, y + velocity);
                player.input(0.5, y, null);
                player.onUpdate(++TICK[0]);
            }
            assertTrue(player.onGround);
            assertNull(kick);
            assertEquals(0, player.motionPackets);
        }

        @Test
        void midAirWindChargeClearsPreviousEvidence() {
            player.place(0.5, 100, 0.5);
            player.onGround = false;
            player.inAirTicks = 150;
            for (int tick = 0; tick < 10; tick++) {
                player.input(0.5, 101, null);
                player.onUpdate(++TICK[0]);
            }
            assertEquals(1, player.motionPackets);
            assertTrue(player.setMotion(new Vector3(0, 1, 0)));
            double y = player.y;
            double velocity = 1;
            for (int tick = 0; tick < 80 && y > FLOOR; tick++) {
                y = Math.max(FLOOR, y + velocity);
                velocity = (velocity - 0.08) * 0.98;
                player.input(0.5, y, null);
                player.onUpdate(++TICK[0]);
            }
            assertTrue(player.onGround);
            assertNull(kick);
            assertEquals(2, player.motionPackets);
        }

        @Test
        void aBatchDoesNotSupplyTheLastViolationButContinuousHoverIsStillChecked() {
            player.inAirTicks = 155;
            hover(5);
            player.input(0.5, FLOOR + 3.1, null);
            player.input(0.5, FLOOR + 3.2, null);
            player.onUpdate(++TICK[0]);
            assertEquals(0, player.motionPackets);
            assertNull(kick);

            for (int i = 0; i < 70 && kick == null; i++) {
                player.input(0.5, FLOOR + 3.2, null);
                player.input(0.5, FLOOR + 3.2, null);
                player.onUpdate(++TICK[0]);
            }
            assertEquals(1, player.motionPackets);
            assertNotNull(kick);
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void confirmedDescentAfterCorrectionClearsTheIncident(boolean batched) {
            player.place(0.5, 100, 0.5);
            player.onGround = false;
            player.inAirTicks = 155;
            for (int i = 0; i < 10; i++) {
                player.input(0.5, 101, null);
                player.onUpdate(++TICK[0]);
            }
            assertEquals(1, player.motionPackets);
            player.input(0.5, 97.2, null);
            if (batched) player.input(0.5, 93.4, null);
            player.onUpdate(++TICK[0]);
            double y = batched ? 93.4 : 97.2;
            assertEquals(y, player.y, 0.0001);
            for (int i = 0; i < 24; i++) {
                player.input(0.5, y, null);
                player.onUpdate(++TICK[0]);
            }
            assertEquals(2, player.motionPackets);
            assertNull(kick);
        }

        @Test
        void movementLockClearsTheCorrectionBeforeUnlocking() {
            hover(80);
            assertEquals(1, player.motionPackets);
            player.setLockMovementInput(true);
            hover(200);
            assertNull(kick);
            player.setLockMovementInput(false);
            hover(20);
            assertNull(kick);
            hover(50);
            assertEquals(2, player.motionPackets);
            assertNotNull(kick);
        }

        @ParameterizedTest
        @ValueSource(ints = {19, 20, 150, 228})
        void jumpAfterWaitingAtTheEdgeUsesANewTakeoff(int wait) {
            player.place(4.25, FLOOR + 0.121338, 0.5);
            player.onGround = false;
            for (int i = 0; i <= wait; i++) {
                player.input(4.25, FLOOR, null);
                player.onUpdate(++TICK[0]);
            }
            double velocity = 0.42;
            double y = FLOOR;
            for (int i = 0; i < 20; i++) {
                y = Math.max(FLOOR, y + velocity);
                player.input(4.25, y, i == 0 ? AuthInputAction.START_JUMPING : null);
                player.onUpdate(++TICK[0]);
                if (y == FLOOR) break;
                velocity = (velocity - 0.08) * 0.98;
            }
            assertEquals(FLOOR, player.y);
            assertNull(kick);
            assertEquals(0, player.motionPackets);
        }

        @Test
        void speedYZero_doesNotTriggerAfterRevert() {
            player.place(0.5, FLOOR + 3, 0.5);
            player.onGround = false;
            player.inAirTicks = 30;
            Mockito.doAnswer(call -> {
                PlayerMoveEvent event = call.getArgument(0);
                event.setCancelled();
                return null;
            }).when(plugins).callEvent(Mockito.any(PlayerMoveEvent.class));
            for (int i = 0; i < 150; i++) {
                player.input(0.5, FLOOR + 3.1, null);
                player.onUpdate(++TICK[0]);
            }
            assertEquals(150, player.selfPositionPackets);
            assertEquals(0, player.speed.y);
            assertEquals(FLOOR + 3, player.y);
            assertEquals(0, player.motionPackets);
            assertNull(kick);
            Mockito.verify(plugins, Mockito.never()).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
        }

        @Test
        void noInputCannotReuseTheLastJumpVelocity() {
            player.input(0.5, FLOOR + 1.249207, null);
            player.onUpdate(++TICK[0]);
            assertFalse(player.onGround);
            for (int i = 0; i < 200; i++) player.onUpdate(++TICK[0]);
            assertNull(kick);
            Mockito.verify(plugins, Mockito.never()).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
        }
    }
}
