package cn.nukkit;

import cn.nukkit.block.*;
import cn.nukkit.event.entity.EntityMotionEvent;
import cn.nukkit.event.player.PlayerInvalidMoveEvent;
import cn.nukkit.event.player.PlayerJumpEvent;
import cn.nukkit.event.player.PlayerKickEvent;
import cn.nukkit.event.player.PlayerMoveEvent;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.level.Level;
import cn.nukkit.math.Vector3;
import cn.nukkit.math.Vector3f;
import cn.nukkit.network.process.DataPacketManager;
import cn.nukkit.network.protocol.*;
import cn.nukkit.network.protocol.types.AuthInputAction;
import cn.nukkit.plugin.PluginManager;
import cn.nukkit.potion.Effect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

import java.util.Map;
import java.util.stream.Stream;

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
            assertTrue(player.isOnGround());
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

        @Test
        void theOuterLipOfAWallArmSupportsAPlayer() {
            putBlock(new BlockStone(), 0, FLOOR);
            var wall = new BlockWall();
            wall.setComponents(0, FLOOR, 1);
            blocks.put("0:" + FLOOR + ":1", wall);
            player.place(-0.02, FLOOR + 1.75, 0.9);
            player.onGround = false;
            for (int tick = 0; tick < 210; tick++) {
                var packet = new PlayerAuthInputPacket();
                packet.protocol = player.protocol;
                packet.gameVersion = player.gameVersion;
                packet.setTick(tick + 1);
                packet.setPosition(new Vector3f(-0.02f, FLOOR + 1.5f + 1.62f, 0.9f));
                player.handleDataPacket(packet);
                player.onUpdate(++TICK[0]);
            }
            assertEquals(FLOOR + 1.5, player.y, 0.0001);
            assertTrue(player.isOnGround());
            assertNoCorrection();
        }

        private static Stream<Arguments> bedrockSupports() {
            return Stream.of(
                    Arguments.of(new BlockChest(2), 0.5, 0.95),
                    Arguments.of(new BlockEnderChest(2), -0.26, 0.95),
                    Arguments.of(new BlockCactus(), 0.5, 1),
                    Arguments.of(new BlockCampfire(), 0.5, 0.4375),
                    Arguments.of(new BlockBell(), 0.5, 0.8125),
                    Arguments.of(new BlockBell(8), 0.5, 0.9375),
                    Arguments.of(new BlockLightningRod(2), 0.5, 0.625),
                    Arguments.of(new BlockAmethystCluster(1), 0, 0.4375),
                    Arguments.of(new BlockAmethystBudSmall(4), 0.9, 0.75),
                    Arguments.of(new BlockHeavyCore(), 0.5, 0.5),
                    Arguments.of(new BlockBrewingStand(), 0.1, 0.125),
                    Arguments.of(new BlockEndPortal(), 0.5, 0.25),
                    Arguments.of(new BlockEndPortalFrame(4), 0.5, 1),
                    Arguments.of(new BlockEndPortalFrame(4), 0, 0.8125),
                    Arguments.of(new BlockAzalea(), 0.5, 1),
                    Arguments.of(new BlockHangingSignOak(2), 0.5, 1),
                    Arguments.of(new BlockLantern(), 0.5, 0.5),
                    Arguments.of(new BlockSoulLantern(1), 0.5, 0.625),
                    Arguments.of(new BlockCandle(4), 0.5, 0.375),
                    Arguments.of(new BlockCandleWhite(3), 0.5, 0.375),
                    Arguments.of(new BlockPitcherCrop(), 0.5, 0.1875),
                    Arguments.of(new BlockPitcherCrop(2), 0.5, 0.3125));
        }

        @ParameterizedTest
        @MethodSource("bedrockSupports")
        void landingOnAPartialBlockDoesNotStartAFlightCorrection(Block block, double x, double height) {
            putBlock(block, 0, FLOOR);
            player.place(x, FLOOR + height + 0.25, 0.5);
            player.inAirTicks = 50;
            player.onGround = false;
            for (int tick = 0; tick < 210; tick++) {
                player.input(x, FLOOR + height + 0.00001, null);
                player.onUpdate(++TICK[0]);
            }
            assertEquals(FLOOR + height, player.y, 0.0001);
            assertTrue(player.isOnGround());
            assertNoCorrection();
        }

        @ParameterizedTest
        @CsvSource({"false,0,0.5175", "false,-1,-0.48250002", "true,1,0.9", "true,-1,-1.1"})
        void roundedLandingOnAnInnerEdgeStillNeedsFootContact(boolean egg, int blockX, float x) {
            putBlock(egg ? new BlockTurtleEgg() : new BlockTrapdoor(9), blockX, FLOOR);
            double top = FLOOR + (egg ? 0.45 : 1) + 0.00001;
            player.place(x, top + 0.25, 0.5);
            player.onGround = false;
            for (int tick = 0; tick < 210 && kick == null; tick++) {
                player.input(x, top, null);
                player.onUpdate(++TICK[0]);
            }
            assertTrue(player.isOnGround());
            assertNoCorrection();

            for (int tick = 0; tick < 210 && kick == null; tick++) {
                player.input(Math.nextDown(x), top, null);
                player.onUpdate(++TICK[0]);
            }
            assertCorrectedAndKicked();
        }

        @ParameterizedTest
        @CsvSource({"1,0,1", "44,0,0.5", "54,2,0.95"})
        void standingStillAfterAPistonLiftRegainsSupportWhenTheBlockArrives(int id, int meta, double height) {
            double y = FLOOR + 1 + height + 0.00001;
            player.place(0.5, y - 0.5, 0.5);
            player.onGround = false;
            player.input(0.5, y, null);
            player.onUpdate(++TICK[0]);
            assertFalse(player.isOnGround());

            putBlock(Block.get(id, meta), 0, FLOOR + 1);
            for (int tick = 0; tick < 40; tick++) {
                player.input(0.5, y, null);
                player.onUpdate(++TICK[0]);
                assertTrue(player.isOnGround());
                assertEquals(0, player.getInAirTicks());
            }
            assertNoCorrection();
        }

        @ParameterizedTest
        @CsvSource({"0,0.5", "4,0", "4,1"})
        void hoveringAtEyeHeightRequiresAnEyeUnderThePlayersFeet(int meta, double x) {
            putBlock(new BlockEndPortalFrame(meta), 0, FLOOR);
            player.place(x, FLOOR + 1.25, 0.5);
            player.onGround = false;
            for (int i = 0; i < 210 && kick == null; i++) {
                player.input(x, FLOOR + 1, null);
                player.onUpdate(++TICK[0]);
            }
            assertCorrectedAndKicked();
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
            assertTrue(player.isOnGround());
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
        @ValueSource(ints = {Block.CAVE_VINES, Block.CAVE_VINES_BODY_WITH_BERRIES, Block.CAVE_VINES_HEAD_WITH_BERRIES,
                Block.WEEPING_VINES, Block.TWISTING_VINES, Block.WATER, Block.STILL_WATER, Block.LAVA, Block.STILL_LAVA,
                Block.BUBBLE_COLUMN, Block.POWDER_SNOW})
        void aVisibleClimbOrFloatEndsWhenTheColumnIsRestored(int id) {
            putBlock(new BlockAir(), 0, FLOOR + 3);
            player.usedChunks.put(Level.chunkHash(0, 0), true);
            var update = new UpdateBlockPacket();
            update.y = FLOOR + 3;
            update.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(player.gameVersion, id, 0);
            player.getBlockView().onPacketSent(update);
            player.place(0.5, FLOOR + 3, 0.5);
            player.onGround = false;
            hover(205);
            assertNoCorrection();

            player.getBlockView().onPacketSent(new LevelChunkPacket());
            hover(210);
            assertCorrectedAndKicked();
        }

        @ParameterizedTest
        @CsvSource({"0,8,5", "1,8,5", "1,9,0", "1,10,4", "1,11,0", "1,415,0"})
        void hidingTheVisibleFluidRestoresGravity(int layer, int id, int data) {
            int y = FLOOR + 3;
            putBlock(layer == 0 ? Block.get(id, data) : Block.get(Block.SEAGRASS), 0, y);
            Block extra = Block.get(id, data, player.level, 0, y, 0, 1);
            Mockito.when(player.level.getBlock(Mockito.any(Vector3.class), Mockito.eq(1), Mockito.eq(false)))
                    .thenAnswer(call -> layer == 1 && call.<Vector3>getArgument(0).getFloorY() == y ? extra : null);
            player.usedChunks.put(Level.chunkHash(0, 0), true);
            Mockito.doReturn(player.chunk).when(player.level).getChunkIfLoaded(0, 0);
            int fluid = GlobalBlockPalette.getOrCreateRuntimeId(player.gameVersion, id, data);
            Mockito.when(player.chunk.getBlockRuntimeId(player.gameVersion, 0, y, 0, layer)).thenReturn(fluid);
            player.place(0.5, y, 0.5);
            player.onGround = false;
            hover(205);
            assertNoCorrection();
            assertFalse(player.onGround);

            var update = new UpdateBlockPacket();
            update.dataLayer = layer;
            update.y = y;
            update.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(player.gameVersion, Block.AIR, 0);
            player.getBlockView().onPacketSent(update);
            hover(210);
            assertCorrectedAndKicked();
        }

        @ParameterizedTest
        @CsvSource({"9,20,0.175", "9,21,0.175", "415,14,0.7", "415,20,0.7", "415,35,0.7",
                "462,20,-0.0588", "561,22,-0.1176", "30,21,-0.00392"})
        void fallingAfterLeavingAVisibleBlockUsesTheRemainingVelocity(int id, int ticks, double velocity) {
            player.usedChunks.put(Level.chunkHash(0, 0), true);
            Mockito.doReturn(player.chunk).when(player.level).getChunkIfLoaded(0, 0);
            var update = new UpdateBlockPacket();
            update.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(player.gameVersion, id, 0);
            for (int y = FLOOR + 3; y <= FLOOR + 31; y++) {
                putBlock(new BlockAir(), 0, y);
                update.y = y;
                player.getBlockView().onPacketSent(update);
            }
            double y = FLOOR + (velocity < 0 ? 8 : 3);
            player.place(0.5, y, 0.5);
            player.onGround = false;
            for (int i = 0; i < ticks; i++) {
                y += velocity;
                player.input(0.5, y, null);
                player.onUpdate(++TICK[0]);
            }
            assertEquals(y, player.y, 0.0001);
            assertNoCorrection();
            player.getBlockView().onPacketSent(new LevelChunkPacket());
            // 气泡柱和游泳保留上浮速度，脱离减速方块后从第一步重力开始下落。
            // Upward momentum persists. Leaving a slowing block restarts descent at the first gravity step.
            velocity = Math.max(0, velocity);
            for (int i = 0; i < 50 && y > FLOOR; i++) {
                velocity = (velocity - 0.08) * 0.98;
                y = Math.max(FLOOR, y + velocity);
                player.input(0.5, y, null);
                player.onUpdate(++TICK[0]);
            }
            assertEquals(FLOOR, player.y, 0.0001);
            assertTrue(player.isOnGround());
            assertNoCorrection();
        }

        @ParameterizedTest
        @ValueSource(doubles = {0, 0.03})
        void berryBushSlowsDescentButCannotSustainAHover(double oscillation) {
            for (int y = FLOOR; y < FLOOR + 24; y++) putBlock(new BlockSweetBerryBush(), 0, y);
            player.place(0.5, FLOOR + 20, 0.5);
            player.onGround = false;
            for (int i = 1; i <= 200; i++) {
                player.input(0.5, FLOOR + 20 - i * 0.0588, null);
                player.onUpdate(++TICK[0]);
            }
            assertEquals(FLOOR + 8.24, player.y, 0.0001);
            assertNoCorrection();

            for (int i = 0; i < 210 && kick == null; i++) {
                player.input(0.5, FLOOR + 8.24 + i % 2 * oscillation, null);
                player.onUpdate(++TICK[0]);
            }
            assertCorrectedAndKicked();
        }

        @ParameterizedTest
        @CsvSource({"9,101,100.7009964", "11,101,100.7999954", "561,1000,999.70098877"})
        void lastFloatTouchingTheCellIsSafeButTheNextOneCannotHover(int id, int x, float edge) {
            putBlock(Block.get(id), x, FLOOR + 3);
            player.place(edge, FLOOR + 3, 0.5);
            player.onGround = false;
            for (int i = 0; i < 205; i++) {
                player.input(edge, FLOOR + 3, null);
                player.onUpdate(++TICK[0]);
            }
            assertNoCorrection();
            for (int i = 0; i < 210 && kick == null; i++) {
                player.input(Math.nextDown(edge), FLOOR + 3, null);
                player.onUpdate(++TICK[0]);
            }
            assertCorrectedAndKicked();
        }

        @Test
        void fallingAlongTheOuterEdgeOfPowderSnowCanHitSuccessiveLoweredTops() {
            for (int y = FLOOR; y < FLOOR + 24; y++) putBlock(Block.get(Block.POWDER_SNOW), 101, y);
            float edge = 100.70098877f;
            player.place(edge, FLOOR + 20.90001, 0.5);
            player.onGround = false;
            // 实测每三格落到一次 0.9 高的碰撞面，随后从静止重新下落。
            // The client hit a lowered top every three blocks and resumed from rest.
            double[] offsets = {0.82161, 0.666378, 0.43585, 0.131533, -0.245098, -0.692596, -1.209544, -1.794553, -2.09999};
            for (int base = FLOOR + 20; base > FLOOR + 3; base -= 3) {
                for (double offset : offsets) {
                    player.input(edge, base + offset, null);
                    player.onUpdate(++TICK[0]);
                }
            }
            assertEquals(FLOOR + 2.90001, player.y, 0.0001);
            assertNoCorrection();
        }

        @ParameterizedTest
        @ValueSource(ints = {Block.CAVE_VINES, Block.TWISTING_VINES, Block.POWDER_SNOW, Block.STILL_WATER, Block.LAVA})
        void nearbyClimbableBlocksAndFluidsCannotSupportAHover(int id) {
            putBlock(Block.get(id), 1, FLOOR + 3);
            putBlock(Block.get(id), 0, FLOOR + 1);
            player.place(0.5, FLOOR + 3, 0.5);
            player.onGround = false;
            hover(210);
            assertCorrectedAndKicked();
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

        @ParameterizedTest
        @ValueSource(ints = {Block.LADDER, Block.VINES, Block.CAVE_VINES, Block.CAVE_VINES_BODY_WITH_BERRIES,
                Block.CAVE_VINES_HEAD_WITH_BERRIES, Block.WEEPING_VINES, Block.TWISTING_VINES})
        void onlyTheClimbableBlockAtTheFeetSuspendsGravity(int id) {
            int y = FLOOR + 3;
            putBlock(Block.get(id), 0, y);
            player.place(0.5, y, 0.5);
            player.onGround = false;
            hover(205);
            assertNoCorrection();

            putBlock(new BlockAir(), 0, y);
            putBlock(Block.get(id), 0, y + 1);
            hover(210);
            assertCorrectedAndKicked();
        }

        @ParameterizedTest
        @ValueSource(ints = {0, 5, 10, 15, 20, 21, 22, 23})
        void delayedGravityAfterRevokingFlightDoesNotInterruptTheFall(int delay) {
            double y = FLOOR + 64;
            player.setAllowFlight(true);
            player.place(0.5, y, 0.5);
            player.onGround = false;
            for (int i = 0; i < 180; i++) {
                player.input(0.5, y, null);
                player.onUpdate(++TICK[0]);
            }
            player.setAllowFlight(false);
            for (int i = 0; i < delay; i++) {
                player.input(0.5, y, null);
                player.onUpdate(++TICK[0]);
            }
            double velocity = 0;
            while (y > FLOOR) {
                velocity = (velocity - 0.08) * 0.98;
                y = Math.max(FLOOR, y + velocity);
                player.input(0.5, y, null);
                player.onUpdate(++TICK[0]);
            }
            assertTrue(player.isOnGround());
            assertNoCorrection();
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void flightPermissionGraceExpiresDespiteRepeatedFlightRequests(boolean serverWide) {
            if (serverWide) Mockito.when(player.getServer().getAllowFlight()).thenReturn(true);
            else player.setAllowFlight(true);
            hover(180);
            if (serverWide) Mockito.when(player.getServer().getAllowFlight()).thenReturn(false);
            else player.setAllowFlight(false);
            for (int i = 0; i < 210 && kick == null; i++) {
                if (!serverWide && i % 10 == 0) player.setAllowFlight(false);
                if (i == 90) {
                    assertEquals(1, player.motionPackets);
                    assertNull(kick);
                }
                player.input(0.5, FLOOR + 3, AuthInputAction.START_FLYING);
                player.onUpdate(++TICK[0]);
            }
            assertFalse(player.getAllowFlight());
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
        void dimensionLoadingPausesOnlyUntilTheMatchingReplyOrTimeout(boolean reply) {
            player.gameVersion = GameVersion.V1_21_130_NETEASE;
            player.protocol = player.gameVersion.getProtocol();
            player.place(0.5, FLOOR + 3, 0.5);
            player.onGround = false;
            player.speed = new Vector3();
            player.setDimension(2);
            player.finishDimensionLoading(-1);
            hover(180);
            assertNoCorrection();
            assertFalse(player.isOnGround());
            Mockito.verify(plugins, Mockito.never()).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));

            if (reply) player.finishDimensionLoading(0);
            hover(35);
            assertEquals(reply ? 1 : 0, player.motionPackets);
            hover(180);
            assertCorrectedAndKicked();
        }

        @Test
        void movingWithoutSupportIsCheckedEvenWhenTheLoadingReplyIsMissing() {
            player.gameVersion = GameVersion.V1_21_130_NETEASE;
            player.protocol = player.gameVersion.getProtocol();
            player.place(0.5, FLOOR + 3, 0.5);
            player.onGround = false;
            player.speed = new Vector3();
            player.setDimension(2);
            for (int tick = 0; tick < 180 && kick == null; tick++) {
                player.input(tick % 2 == 0 ? 0.51 : 0.5, FLOOR + 3, null);
                player.onUpdate(++TICK[0]);
            }
            assertCorrectedAndKicked();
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
        void aBounceEndingAtTheStartingHeightKeepsTheLastFrame() {
            putBlock(new BlockSlime(), 0, FLOOR - 1);
            player.input(0.5, FLOOR, null);
            player.onUpdate(++TICK[0]);
            player.input(0.5, FLOOR + 0.10383, null);
            player.input(0.5, FLOOR, null);
            player.onUpdate(++TICK[0]);
            assertEquals(FLOOR, player.y, 0.0001);
            assertTrue(player.isOnGround());
            assertNoCorrection();
        }

        @Test
        void legacyBatchCanEndAtItsStartingPoint() {
            player.gameVersion = GameVersion.V1_12_0;
            player.protocol = player.gameVersion.getProtocol();
            for (float x : new float[]{0.75f, 0.5f}) {
                var packet = new MovePlayerPacket();
                packet.protocol = player.protocol;
                packet.gameVersion = player.gameVersion;
                packet.x = x;
                packet.y = FLOOR + 1.62f;
                packet.z = 0.5f;
                player.handleDataPacket(packet);
            }
            player.onUpdate(++TICK[0]);
            assertEquals(0.5, player.x, 0.0001);
            assertNoCorrection();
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

        @ParameterizedTest
        @CsvSource({"9,9,true", "20,20,true", "1,9,false", "8,10,false", "20,21,false", "22,10,false"})
        void longFallBatchesRequireARealServerGap(int gap, int frames, boolean allowed) {
            player.place(0.5, 220, 0.5);
            player.onGround = false;
            player.input(0.5, 217, null);
            player.onUpdate(++TICK[0]);
            for (int i = 1; i < gap; i++) player.onUpdate(++TICK[0]);
            for (int i = 1; i <= frames; i++) player.input(0.5, 217 - i * 3, null);
            player.onUpdate(++TICK[0]);
            if (allowed) {
                assertEquals(217 - frames * 3, player.y, 0.0001);
                assertNoCorrection();
            } else {
                assertTrue(player.selfPositionPackets > 0);
                assertTrue(player.y > 217 - frames * 3);
            }
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void stationaryMidairLandingCanBeginABatchedFall(boolean delayed) {
            double y = 164.5;
            player.place(0.5, y, 0.5);
            player.onGround = true;
            player.input(0.5, y, null);
            player.onUpdate(++TICK[0]);
            if (delayed) {
                for (int i = 0; i < 21; i++) player.onUpdate(++TICK[0]);
            }
            double velocity = 0;
            player.input(0.5, y, null);
            for (int i = 1; i < 20; i++) {
                y += velocity;
                velocity = (velocity - 0.08) * 0.98;
                player.input(0.5, y, null);
            }
            player.onUpdate(++TICK[0]);
            if (delayed) {
                assertEquals(y, player.y, 0.0001);
                assertNoCorrection();
            } else {
                assertTrue(player.selfPositionPackets > 0);
            }
        }

        @ParameterizedTest
        @ValueSource(doubles = {5, -1})
        void aGapDoesNotAuthorizeAnOversizedOrReversedFirstStep(double firstDrop) {
            player.place(0.5, 220, 0.5);
            player.onGround = false;
            player.input(0.5, 217, null);
            player.onUpdate(++TICK[0]);
            for (int i = 1; i < 10; i++) player.onUpdate(++TICK[0]);
            player.input(0.5, 217 - firstDrop, null);
            for (int i = 1; i <= 8; i++) player.input(0.5, 217 - firstDrop - i * 2, null);
            assertTrue(player.selfPositionPackets > 0);
        }

        @Test
        void delayedWalkingFallCanCrossMoreThanOneBlock() {
            sendWalkingFall(6, 0.24);
            assertEquals(1.94, player.x, 0.0001);
            assertEquals(206, player.y, 0.0001);
            assertNoCorrection();
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void delayedWalkingFallStillChecksTheMiddleOfThePath(boolean wall) {
            if (wall) {
                for (int y = 211; y <= 216; y++) putBlock(new BlockStone(), 1, y);
            } else {
                for (int x = 0; x <= 2; x++) putBlock(new BlockStone(), x, 213);
            }
            sendWalkingFall(6, 0.24);
            assertEquals(0.5, player.x, 0.0001);
            assertEquals(218, player.y, 0.0001);
            assertTrue(player.selfPositionPackets > 0);
        }

        @ParameterizedTest
        @CsvSource({"1,0.24", "6,0.6"})
        void walkingFallCannotBuyExtraTimeOrSpeed(int gap, double stride) {
            sendWalkingFall(gap, stride);
            assertTrue(player.selfPositionPackets > 0);
            assertTrue(player.y > 206);
        }

        private void sendWalkingFall(int gap, double stride) {
            player.place(0.5, 220, 0.5);
            player.onGround = false;
            player.input(0.5, 218, null);
            player.onUpdate(++TICK[0]);
            for (int i = 1; i < gap; i++) player.onUpdate(++TICK[0]);
            for (int i = 1; i <= 6; i++) player.input(0.5 + stride * i, 218 - i * 2, null);
            player.onUpdate(++TICK[0]);
        }

        @ParameterizedTest
        @CsvSource({"4194312,0.5,true", "-4194312,-0.5,true", "128,0.5,false", "4194312,1,false"})
        void delayedFallOnlyDiscountsOneRepresentableStep(double x, double stride, boolean allowed) {
            player.place(x, 220, 0.5);
            player.onGround = false;
            player.input(x, 218, null);
            player.onUpdate(++TICK[0]);
            for (int i = 1; i < 20; i++) player.onUpdate(++TICK[0]);
            for (int i = 1; i <= 20; i++) player.input(x + stride * i, 218 - i * 2, null);
            player.onUpdate(++TICK[0]);
            if (allowed) {
                assertEquals(x + stride * 20, player.x, 0.0001);
                assertEquals(178, player.y, 0.0001);
                assertNoCorrection();
            } else {
                assertTrue(player.selfPositionPackets > 0);
                assertTrue(player.y > 178);
            }
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void aLongGapOnlyCoversIndividuallyPacedSteps(boolean continuous) {
            player.input(0.5, FLOOR, null);
            player.onUpdate(++TICK[0]);
            for (int i = 1; i < 20; i++) player.onUpdate(++TICK[0]);
            for (int i = 1; i <= 20; i++) {
                double distance = continuous || i == 20 ? 0.24 * i : 0;
                player.input(0.5 + distance, FLOOR, null);
            }
            player.onUpdate(++TICK[0]);
            assertEquals(continuous ? 5.3 : 0.5, player.x, 0.0001);
            assertEquals(continuous ? 0 : 1, player.selfPositionPackets);
        }

        @Test
        void longFallCanCatchUpAfterAServerStall() throws InterruptedException {
            player.place(0.5, 220, 0.5);
            player.onGround = false;
            player.input(0.5, 218.5, null);
            Thread.sleep(450);
            player.onUpdate(++TICK[0]);
            for (int i = 1; i <= 9; i++) player.input(0.5, 218.5 - i * 1.5, null);
            player.onUpdate(++TICK[0]);
            assertEquals(205, player.y, 0.0001);
            assertNoCorrection();
        }

        @Test
        void aGapDoesNotAuthorizeASuddenAccelerationOnTheLastReport() {
            player.place(0.5, 220, 0.5);
            player.onGround = false;
            player.input(0.5, 219, null);
            player.onUpdate(++TICK[0]);
            for (int i = 1; i < 9; i++) player.onUpdate(++TICK[0]);
            for (int i = 1; i <= 8; i++) player.input(0.5, 219 - i, null);
            assertEquals(0, player.selfPositionPackets);
            player.input(0.5, 208, null);
            assertEquals(1, player.selfPositionPackets);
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
