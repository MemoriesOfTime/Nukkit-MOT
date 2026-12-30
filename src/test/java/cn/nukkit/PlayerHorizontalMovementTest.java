package cn.nukkit;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockBlueIce;
import cn.nukkit.block.BlockStone;
import cn.nukkit.block.BlockTrapdoor;
import cn.nukkit.event.player.PlayerInvalidMoveEvent;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.Location;
import cn.nukkit.math.Vector3;
import cn.nukkit.math.Vector3f;
import cn.nukkit.network.protocol.MovePlayerPacket;
import cn.nukkit.network.protocol.PlayerActionPacket;
import cn.nukkit.network.protocol.PlayerAuthInputPacket;
import cn.nukkit.network.protocol.types.AuthInputAction;
import cn.nukkit.potion.Effect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Random;

import static cn.nukkit.PlayerMovementCollisionGateTest.*;
import static org.junit.jupiter.api.Assertions.*;

class PlayerHorizontalMovementTest {
    private static final double[] JUMP_HEIGHTS = {0.42, 0.753, 1.001, 1.166, 1.249, 1.252, 1.177, 1.024, 0.797, 0.495, 0.121, 0};
    private final Map<String, Block> blocks = ground(1);
    private final TestPlayer player = player(blocks);

    PlayerHorizontalMovementTest() {
        for (int x = 4; x <= 80; x++) put(new BlockStone(), x, FLOOR - 1);
        Mockito.when(player.level.getGameRules()).thenReturn(GameRules.getDefault());
        player.lastUpdate = TICK[0];
        player.receiptIntervalMillis = 50;
        player.onGround = true;
        player.gameVersion = GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
    }

    private void put(Block block, int x, int y) {
        block.setComponents(x, y, 0);
        blocks.put(x + ":" + y + ":0", block);
    }

    private void move(double x) {
        input(x, FLOOR, false);
        assertTrue(player.onUpdate(++TICK[0]));
    }

    private void input(double x, double y, boolean jump) {
        if (player.isMovementServerAuthoritative()) {
            player.input(x, y, jump ? AuthInputAction.START_JUMPING : null);
            return;
        }
        if (jump) {
            var action = new PlayerActionPacket();
            action.protocol = player.protocol;
            action.gameVersion = player.gameVersion;
            action.action = PlayerActionPacket.ACTION_JUMP;
            player.handleDataPacket(action);
        }
        var packet = new MovePlayerPacket();
        packet.protocol = player.protocol;
        packet.gameVersion = player.gameVersion;
        packet.x = (float) x;
        packet.y = (float) (y + 1.62f);
        packet.z = 0.5f;
        player.handleDataPacket(packet);
    }

    @ParameterizedTest
    @EnumSource(value = GameVersion.class, names = {"V1_2_0", "V1_20_0", "V1_21_2_NETEASE", "V1_21_130_NETEASE", "V1_26_70"})
    void sustainedSpeedOnOpenGroundRollsBackToTheLastAcceptedPosition(GameVersion version) {
        player.gameVersion = version;
        player.protocol = version.getProtocol();
        move(0.75);
        assertEquals(0.75, player.x);
        double before = player.x;
        for (int i = 0; i < 20 && player.forceMovement == null; i++) {
            before = player.x;
            move(before + 1);
        }
        assertNotNull(player.forceMovement);
        assertEquals(before, player.x);
        assertEquals(before, player.forceMovement.x);
        assertEquals(1, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager()).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
        move(before);
        assertNull(player.forceMovement);
        move(before + 0.25);
        assertEquals(before + 0.25, player.x);
    }

    @Test
    void firstLargeHorizontalMoveCannotChangeTheUnseededRollbackPoint() {
        player.firstMove = true;
        player.lastX = player.lastY = player.lastZ = 0;
        move(8.5);
        assertEquals(0.5, player.x);
        assertEquals(FLOOR, player.y);
        assertEquals(0.5, player.z);
        assertNotNull(player.forceMovement);
        assertEquals(1, player.selfPositionPackets);
    }

    @ParameterizedTest
    @CsvSource({"V1_26_70,1", "V1_21_130_NETEASE,1", "V1_21_130_NETEASE,2", "V1_26_70,3",
            "V1_26_70,6", "V1_26_70,12", "V1_21_130_NETEASE,24", "V1_2_0,1"})
    void sprintJumpOnEveryLandingUnderTwoBlockCeiling(GameVersion version, int batch) {
        // 两端实测，起点 Z=100.5。原判定在第 22 刻回拉，之后用稳定步长继续跑。
        // Both clients started at Z=100.5 and were corrected at tick 22. Continue at steady strides.
        float[] z = {
                100.8274f, 101.03164f, 101.24298f, 101.7627f, 102.07195f, 102.378845f,
                102.98552f, 103.34225f, 103.692345f, 104.33833f, 104.71652f, 105.08616f,
                105.74992f, 106.13782f, 106.51628f, 107.18809f, 107.580376f, 107.96284f,
                108.638275f, 109.03255f, 109.41681f, 110.09389f
        };
        double[] stride = {0.67844, 0.3959, 0.38576};
        double[] height = {0.2, 0.1216, 0};
        player.gameVersion = version;
        player.protocol = version.getProtocol();
        player.setSprinting(true, false);
        for (int x = 0; x <= 80; x++) put(new BlockStone(), x, FLOOR + 2);
        double x = 0.5;
        move(x);
        for (int i = 0; i < 120; i++) {
            int phase = i % 3;
            x = i < z.length ? z[i] - 100.0 : x + stride[phase];
            input(x, FLOOR + height[phase], phase == 0);
            if ((i + 1) % batch != 0) continue;
            assertTrue(player.onUpdate(TICK[0] += batch));
            assertEquals(x, player.x, 0.0001, "tick " + (i + 1));
            assertEquals(FLOOR + height[phase], player.y, 0.0001);
        }
        assertEquals(0, player.selfPositionPackets);
        assertEquals(0, player.motionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @Test
    void lowCeilingSprintWithOneGroundStepBetweenJumpsDoesNotAccumulateExcess() {
        player.setSprinting(true);
        for (int x = 0; x <= 80; x++) put(new BlockStone(), x, FLOOR + 2);
        double[] stride = {0.5592, 0.3308, 0.3265, 0.4245};
        double[] height = {0.2, 0.1216, 0, 0};
        for (int i = 0; i < 160; i++) {
            int phase = i % 4;
            double x = player.x + stride[phase];
            input(x, FLOOR + height[phase], phase == 0);
            assertTrue(player.onUpdate(++TICK[0]));
            assertEquals(x, player.x, 0.0001, "tick " + (i + 1));
        }
        assertEquals(0, player.selfPositionPackets);
    }

    private double queueLowCeilingJumps(int start, int count) {
        double[] stride = {0.67844, 0.3959, 0.38576};
        double[] height = {0.2, 0.1216, 0};
        double x = player.x;
        for (int i = start; i < start + count; i++) {
            int phase = i % 3;
            x += stride[phase];
            input(x, FLOOR + height[phase], phase == 0);
        }
        return x;
    }

    @ParameterizedTest
    @CsvSource({"6,1", "6,2", "6,3", "1,2", "1,4", "1,6", "1,8", "1,12", "1,20"})
    void lowCeilingJumpsCatchUpAfterUnevenDelivery(int firstBatch, int delay) {
        player.setSprinting(true);
        for (int x = 0; x <= 80; x++) put(new BlockStone(), x, FLOOR + 2);
        move(0.5);
        int frame = 0;
        // 输入按 20 Hz 产生。第一批迟到，第二批赶上，服务端在等待期间仍逐刻更新。
        // Inputs stay at 20 Hz. Keep ticking the server while one batch lags and the next catches up.
        for (int batch = 0; frame < 100; batch++) {
            int size = batch % 2 == 0 ? firstBatch : Math.max(firstBatch, delay + 1);
            int wait = size + (batch % 2 == 0 ? delay : -delay);
            for (int i = 1; i < wait; i++) player.onUpdate(++TICK[0]);
            double x = queueLowCeilingJumps(frame, size);
            frame += size;
            assertTrue(player.onUpdate(++TICK[0]));
            assertEquals(x, player.x, 0.0001, "frame " + frame);
            assertEquals(0, player.selfPositionPackets);
        }
        assertEquals(0, player.motionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"2,3", "4,2", "8,5"})
    void jitteredLowCeilingInputsKeepTheirOrder(int maxDelay, int seed) {
        player.setSprinting(true);
        for (int x = 0; x <= 80; x++) put(new BlockStone(), x, FLOOR + 2);
        move(0.5);
        Random random = new Random(seed);
        int[] arrival = new int[121];
        for (int i = 1; i < arrival.length; i++) {
            arrival[i] = Math.max(arrival[i - 1], i + random.nextInt(maxDelay + 1));
        }
        int received = 0;
        while (received < 120) {
            int next = received + 1;
            while (next < 120 && arrival[next + 1] == arrival[next]) next++;
            for (int i = arrival[received] + 1; i < arrival[next]; i++) player.onUpdate(++TICK[0]);
            double x = queueLowCeilingJumps(received, next - received);
            assertTrue(player.onUpdate(++TICK[0]));
            assertEquals(x, player.x, 0.0001, "frame " + next);
            received = next;
        }
        assertEquals(0, player.selfPositionPackets);
    }

    @ParameterizedTest
    @ValueSource(strings = {"repeat", "idle", "early", "flat"})
    void delayedTakeoffCannotPayForUnrelatedOrEarlyTravel(String route) {
        player.setSprinting(true);
        for (int x = 0; x <= 24; x++) put(new BlockStone(), x, FLOOR + 2);
        move(0.5);
        int delay = route.equals("early") ? 8 : 12;
        for (int i = 0; i < delay; i++) player.onUpdate(++TICK[0]);
        double takeoff = queueLowCeilingJumps(0, 1);
        assertTrue(player.onUpdate(++TICK[0]));
        assertEquals(takeoff, player.x, 0.0001);
        if (route.equals("idle")) {
            input(player.x, player.y, false);
            player.onUpdate(++TICK[0]);
        }
        if (route.equals("repeat")) {
            double x = queueLowCeilingJumps(1, 13);
            assertTrue(player.onUpdate(++TICK[0]));
            assertEquals(x, player.x, 0.0001);
        }
        double before = player.x;
        if (route.equals("flat")) {
            for (int i = 1; i <= 13; i++) input(before + 0.35 * i, FLOOR, false);
        } else {
            queueLowCeilingJumps(route.equals("repeat") ? 14 : 1, 13);
        }
        player.onUpdate(++TICK[0]);
        assertNotNull(player.forceMovement);
        assertEquals(before, player.x);
        assertEquals(1, player.selfPositionPackets);
    }

    @Test
    void lowCeilingTakeoffPreservesEarlierExcess() {
        player.setSprinting(true);
        for (int x = 0; x <= 4; x++) put(new BlockStone(), x, FLOOR + 2);
        move(0.55);
        move(1.5);
        move(2.45);

        // 先累计 1.10 格超速，合法起跳后再多走 0.15 格就应触发 1.20 格上限。
        // A valid takeoff between 1.10 and 0.15 blocks of excess must preserve the 1.20-block limit.
        double takeoff = 2.45 + 0.67844;
        input(takeoff, FLOOR + 0.2, true);
        assertTrue(player.onUpdate(++TICK[0]));
        assertEquals(takeoff, player.x, 0.0001);
        assertNull(player.forceMovement);
        input(takeoff + 0.55, FLOOR + 0.1216, false);
        assertTrue(player.onUpdate(++TICK[0]));
        assertNotNull(player.forceMovement);
        assertEquals(takeoff, player.x, 0.0001);
        assertEquals(1, player.selfPositionPackets);
    }

    @ParameterizedTest
    @ValueSource(strings = {"open", "unsupported", "noJump", "noSprint", "flat", "fastJump", "fastFall",
            "earlyBatch", "wrongFrame", "wrongHeight", "twoTicks"})
    void lowCeilingDoesNotExemptSustainedSpeed(String route) {
        if (!route.equals("noSprint")) player.setSprinting(true);
        for (int x = 0; x <= 80; x++) {
            if (!route.equals("open")) put(new BlockStone(), x, FLOOR + 2);
            if (route.equals("unsupported")) blocks.remove(x + ":" + (FLOOR - 1) + ":0");
        }
        double[] stride = {0.67844, 0.3959, 0.38576};
        if (route.equals("fastJump")) stride[0] = 0.8;
        if (route.equals("fastFall")) stride[1] = stride[2] = 0.5;
        double[] height = {0.2, 0.1216, 0};
        if (route.equals("wrongHeight")) height[0] = 0.16;
        if (route.equals("twoTicks")) height = new double[]{0.2, 0};
        int jumpPhase = route.equals("wrongFrame") ? 1 : 0;
        int batch = route.equals("earlyBatch") || route.equals("wrongFrame") ? 3 : 1;
        int elapsed = route.equals("earlyBatch") ? 1 : batch;
        double x = player.x;
        move(x);
        for (int i = 0; i < 60 && player.forceMovement == null; i++) {
            int phase = i % height.length;
            x += stride[phase];
            input(x, FLOOR + (route.equals("flat") ? 0 : height[phase]), phase == jumpPhase && !route.equals("noJump"));
            if ((i + 1) % batch == 0) player.onUpdate(TICK[0] += elapsed);
        }
        assertNotNull(player.forceMovement);
        assertEquals(1, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager()).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void repeatedBatchesDependOnServerTimeNotPacketCount(int elapsed) {
        for (int tick = 0; tick < 16 && player.forceMovement == null; tick++) {
            for (int gap = 1; gap < elapsed; gap++) player.onUpdate(++TICK[0]);
            for (int i = 1; i <= 3; i++) player.input(player.x + i * 0.35, FLOOR, null);
            player.onUpdate(++TICK[0]);
        }
        if (elapsed == 1) {
            assertNotNull(player.forceMovement);
            assertEquals(1, player.selfPositionPackets);
        } else {
            assertEquals(17.3, player.x, 0.0001);
            assertEquals(0, player.selfPositionPackets);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void wallBetweenClearEndpointsBlocksMovementIndependentlyOfSpeed(boolean checkSpeed) {
        put(new BlockStone(), 2, FLOOR);
        put(new BlockStone(), 2, FLOOR + 1);
        player.setCheckMovement(checkSpeed);
        player.place(1.7, FLOOR, 0.5);
        move(3.5);
        assertEquals(1.7, player.x, 0.0001);
        assertEquals(0, player.speed.lengthSquared());
    }

    @Test
    void newlyInsertedBlockDoesNotPreventLeavingForFreeSpace() {
        put(new BlockStone(), 0, FLOOR);
        put(new BlockStone(), 0, FLOOR + 1);
        move(1.5);
        assertEquals(1.5, player.x);
        assertEquals(0, player.selfPositionPackets);
    }

    @Test
    void horizontalMovementDoesNotCheckAnEntireDiagonalRectangle() {
        put(new BlockStone(), 2, FLOOR);
        put(new BlockStone(), 2, FLOOR + 1);
        player.handleMovement(new Vector3(3.25, FLOOR, 3.25), 1);
        assertEquals(3.25, player.x);
        assertEquals(3.25, player.z);
        assertEquals(0, player.selfPositionPackets);
    }

    @Test
    void diagonalWallCrossingIsRefusedEvenWithASmallHeightChange() {
        Block wall = new BlockStone();
        wall.setComponents(1, FLOOR, 1);
        blocks.put("1:" + FLOOR + ":1", wall);
        player.handleMovement(new Vector3(2.5, FLOOR + 0.2, 2.5), 1);
        assertEquals(0.5, player.x);
        assertEquals(0.5, player.z);
        assertNotNull(player.forceMovement);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aSingleImpulseCanRoundACornerOnlyWhenBothAxesAreClear(boolean obstructed) {
        Block wall = new BlockStone();
        wall.setComponents(1, FLOOR, 1);
        blocks.put("1:" + FLOOR + ":1", wall);
        if (obstructed) put(new BlockStone(), 2, FLOOR);
        player.place(1.68, FLOOR, 0.68);
        assertTrue(player.setMotion(new Vector3(0.65, 0, 0.3)));
        player.handleMovement(new Vector3(2.3993, FLOOR, 1.0493), 1);

        assertEquals(obstructed ? 1.68 : 2.3993, player.x, 0.0001);
        assertEquals(obstructed ? 0.68 : 1.0493, player.z, 0.0001);
        assertEquals(obstructed ? 1 : 0, player.selfPositionPackets);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void fallingBeforeMovingIntoATunnelCannotBypassALedge(boolean ledge) {
        put(new BlockStone(), 2, FLOOR + 2);
        if (ledge) put(new BlockStone(), 1, FLOOR);
        player.place(1.69, FLOOR + 1.55, 0.5);
        player.onGround = false;
        player.input(2.1096, FLOOR + 0.1, null);
        player.onUpdate(++TICK[0]);

        assertEquals(ledge ? 1.69 : 2.1096, player.x, 0.0001);
        assertEquals(FLOOR + (ledge ? 1.55 : 0.1), player.y, 0.0001);
    }

    @ParameterizedTest
    @CsvSource({"10,0.4825,true", "11,0.5175,true", "14,0.4825,true", "15,0.5175,true",
            "10,0.4815,false", "11,0.5185,false"})
    void fallingIntoATunnelCanGrazeAnOpenTrapdoor(int meta, float z, boolean clear) {
        put(new BlockTrapdoor(meta), 1, FLOOR + 1);
        put(new BlockStone(), 2, FLOOR + 2);
        player.place(1.69, FLOOR + 1.55, z);
        player.onGround = false;
        player.handleMovement(new Vector3(2.1096, FLOOR + 0.1, z), 1);
        assertEquals(clear ? 2.1096 : 1.69, player.x, 0.0001);
        assertEquals(FLOOR + (clear ? 0.1 : 1.55), player.y, 0.0001);
    }

    @ParameterizedTest
    @CsvSource({"0.87083304,true", "0.870831,false"})
    void fallingBesideBambooDistinguishesRoundedContactFromOverlap(float z, boolean clear) {
        player.gameVersion = GameVersion.V1_26_60;
        player.protocol = player.gameVersion.getProtocol();
        put(Block.get(Block.BAMBOO, 1), 0, FLOOR + 1);
        put(new BlockStone(), 1, FLOOR + 2);
        player.place(0.69, FLOOR + 1.55, z);
        player.onGround = false;
        player.handleMovement(new Vector3(1.1096, FLOOR + 0.1, z), 1);
        assertEquals(clear ? 1.1096 : 0.69, player.x, 0.0001);
        assertEquals(FLOOR + (clear ? 0.1 : 1.55), player.y, 0.0001);
    }

    @ParameterizedTest
    @CsvSource({"0,96,0.1825", "513,111,0.09375", "8192,111,0.09375"})
    void fallingIntoATunnelCanGrazeTheEntranceAndLandOnAThinFloor(int base, int id, double height) {
        for (int x = base; x < base + 4; x++) {
            put(new BlockStone(), x, FLOOR - 1);
            put(Block.get(id), x, FLOOR);
        }
        put(new BlockStone(), base + 2, FLOOR + 2);
        player.place((float) (base + 1.7), FLOOR + height + 1.55, 0.5);
        player.onGround = false;
        player.input(base + 2.2796, FLOOR + height + 0.00001, null);
        player.onUpdate(++TICK[0]);
        assertEquals((float) (base + 2.2796), player.x, 0.0001);
        assertEquals(FLOOR + height, player.y, 0.0001);
        assertEquals(0, player.selfPositionPackets);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void roundingACornerOnlyAllowsTheNearestFloatToTheWall(boolean penetrate) {
        Block wall = new BlockStone();
        wall.setComponents(8193, FLOOR, 1);
        blocks.put("8193:" + FLOOR + ":1", wall);
        player.place(8193.58f, FLOOR, 0.58);
        assertTrue(player.setMotion(new Vector3(0.65, 0, 0.3)));
        float contact = 8194.3f;
        player.handleMovement(new Vector3(penetrate ? Math.nextDown(contact) : contact, FLOOR, 0.9493), 1);
        assertEquals(penetrate ? 8193.58f : contact, player.x, 0.0001);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3, 6})
    void serverKnockbackWithAirDragCanArriveInBatches(int batch) {
        move(0.75);
        assertTrue(player.setMotion(new Vector3(1.8, 0.4, 0)));
        double x = player.x;
        double velocity = 1.8;
        for (int i = 1; i <= 18; i++) {
            x += velocity + 0.2;
            velocity *= 0.91;
            player.input(x, FLOOR, null);
            if (i % batch == 0) {
                player.onUpdate(TICK[0] += batch);
                assertEquals(x, player.x, 0.0001);
            }
        }
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"opposite", "perpendicular", "cancelled", "expired", "vertical"})
    void unrelatedOrUndeliveredMotionCannotPayForHorizontalSpeed(String reason) {
        move(0.75);
        player.cancelMotionPacket = reason.equals("cancelled");
        Vector3 impulse = switch (reason) {
            case "vertical" -> new Vector3(0, 3, 0);
            case "opposite" -> new Vector3(-3, 0, 0);
            case "perpendicular" -> new Vector3(0, 0, 3);
            default -> new Vector3(3, 0, 0);
        };
        player.setMotion(impulse);
        if (reason.equals("expired")) {
            TICK[0] += 80;
            move(1);
        }
        double before = player.x;
        move(before + 3);
        assertEquals(before, player.x);
        assertNotNull(player.forceMovement);
    }

    @Test
    void knockbackCannotCarryAPlayerThroughAWall() {
        put(new BlockStone(), 2, FLOOR);
        put(new BlockStone(), 2, FLOOR + 1);
        move(1);
        assertTrue(player.setMotion(new Vector3(3, 0.4, 0)));
        move(4);
        assertEquals(1, player.x);
        assertNotNull(player.forceMovement);
    }

    @Test
    void clientClockJumpsCannotGrantExtraTravel() {
        move(0.75);
        var packet = new PlayerAuthInputPacket();
        packet.protocol = player.protocol;
        packet.gameVersion = player.gameVersion;
        packet.setTick(10_000);
        packet.setPosition(new Vector3f(3.75f, FLOOR + 1.62f, 0.5f));
        player.handleDataPacket(packet);
        player.onUpdate(++TICK[0]);
        assertEquals(0.75, player.x);
        assertNotNull(player.forceMovement);
        assertEquals(1, player.selfPositionPackets);
    }

    @Test
    void iceStillHasASpeedLimit() {
        for (int x = 0; x <= 24; x++) put(new BlockBlueIce(), x, FLOOR - 1);
        move(0.75);
        for (int i = 0; i < 10 && player.forceMovement == null; i++) move(player.x + 2);
        assertNotNull(player.forceMovement);
        assertEquals(1, player.selfPositionPackets);
    }

    @Test
    void iceMomentumIsAllowedButDoesNotPersistOnStone() {
        for (int x = 0; x <= 16; x++) put(new BlockBlueIce(), x, FLOOR - 1);
        for (int i = 1; i <= 20; i++) move(0.5 + 0.8 * i);
        assertEquals(16.5, player.x, 0.0001);
        assertEquals(0, player.selfPositionPackets);
        for (int i = 1; i <= 16 && player.forceMovement == null; i++) move(player.x + 0.8);
        assertNotNull(player.forceMovement);
    }

    @Test
    void speedEffectAndPluginSpeedAreCountedOnlyWhileActive() {
        player.addEffect(new Effect(Effect.SPEED, "Speed", 124, 175, 198).setAmplifier(3).setDuration(200));
        for (int i = 1; i <= 12; i++) move(0.5 + i * 0.55);
        assertEquals(7.1, player.x, 0.0001);
        player.removeEffect(Effect.SPEED);
        player.setMovementSpeed(0.3f);
        for (int i = 1; i <= 15; i++) move(7.1 + i);
        assertEquals(22.1, player.x, 0.0001);
        assertEquals(0, player.selfPositionPackets);
        player.setMovementSpeed(Player.DEFAULT_SPEED);
        for (int i = 1; i <= 12 && player.forceMovement == null; i++) move(player.x + 0.65);
        assertNotNull(player.forceMovement);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void sprintingWithSpeedTwoRemainsBoundedBeforeAndAfterRemoval(boolean removeEffect) {
        player.setSprinting(true);
        player.addEffect(new Effect(Effect.SPEED, "Speed", 124, 175, 198).setAmplifier(1).setDuration(200));
        for (int i = 1; i <= 20; i++) move(0.5 + i * 0.55);
        assertEquals(11.5, player.x, 0.0001);
        assertEquals(0, player.selfPositionPackets);

        if (removeEffect) player.removeEffect(Effect.SPEED);
        assertEquals(!removeEffect, player.hasEffect(Effect.SPEED));
        double step = removeEffect ? 0.55 : 0.70;
        for (int i = 0; i < 20 && player.forceMovement == null; i++) move(player.x + step);
        assertNotNull(player.forceMovement);
        assertEquals(1, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager()).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {Effect.JUMP, Effect.LEVITATION, Effect.SLOW_FALLING, Effect.SLOWNESS})
    void nonSpeedEffectsDoNotExemptHorizontalMovement(int effectId) {
        player.addEffect(new Effect(effectId, "effect", 0, 0, 0).setDuration(200));
        assertTrue(player.hasEffect(effectId));
        move(0.75);
        assertEquals(0.75, player.x);
        assertEquals(0, player.selfPositionPackets);
        move(3.75);
        assertEquals(0.75, player.x);
        assertEquals(1, player.selfPositionPackets);
    }

    @ParameterizedTest
    @ValueSource(strings = {"creative", "glide", "riptide"})
    void fastAirTravelCannotCrossAWallWithAClearEndpoint(String mode) {
        player.place(0.5, FLOOR + 3, 0.5);
        player.onGround = false;
        put(new BlockStone(), 2, FLOOR + 3);
        put(new BlockStone(), 2, FLOOR + 4);
        switch (mode) {
            case "creative" -> {
                player.gamemode = Player.CREATIVE;
                player.setAllowFlight(true);
                player.adventureSettings.set(AdventureSettings.Type.FLYING, true);
            }
            case "glide" -> player.setGliding(true);
            case "riptide" -> player.onSpinAttack(1);
        }
        player.input(4.5, FLOOR + 3, null);
        player.onUpdate(++TICK[0]);
        assertEquals(0.5, player.x);
        assertEquals(1, player.selfPositionPackets);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void pluginMaySuppressOneCorrectionButCannotOpenAWall(boolean wall) {
        if (wall) {
            put(new BlockStone(), 2, FLOOR);
            put(new BlockStone(), 2, FLOOR + 1);
        }
        var plugins = player.getServer().getPluginManager();
        Mockito.doAnswer(call -> {
            call.getArgument(0, PlayerInvalidMoveEvent.class).setCancelled();
            return null;
        }).when(plugins).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
        move(8.5);
        assertEquals(wall ? 0.5 : 8.5, player.x);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(plugins).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"unchecked", "spectator", "glide", "riptide", "flight", "noClip"})
    void specialMovementUsesExistingExemptions(String kind) {
        switch (kind) {
            case "unchecked" -> player.setCheckMovement(false);
            case "spectator" -> player.gamemode = Player.SPECTATOR;
            case "glide" -> player.setGliding(true);
            case "riptide" -> player.onSpinAttack(1);
            case "flight" -> player.setAllowFlight(true);
            case "noClip" -> player.noClip = true;
        }
        move(8.5);
        assertEquals(8.5, player.x);
        assertEquals(0, player.selfPositionPackets);
    }

    @ParameterizedTest
    @CsvSource({"V1_26_70,1,0", "V1_26_70,3,0", "V1_26_70,6,0", "V1_26_70,8,0", "V1_26_70,9,0", "V1_26_70,10,0",
            "V1_26_70,12,0", "V1_26_70,16,0", "V1_26_70,20,0", "V1_1_0,3,0", "V1_1_0,12,0", "V1_1_0,20,0",
            "V1_21_130_NETEASE,16,0", "V1_26_60,19,2", "V1_1_0,19,2", "V1_21_130_NETEASE,19,2",
            "V1_26_70,8,2", "V1_26_70,20,3", "V1_26_70,6,-2", "V1_26_70,7,3",
            "V1_26_60,19,8", "V1_1_0,12,5", "V1_21_130_NETEASE,10,6",
            "V1_26_70,19,-8", "V1_1_0,26,-10", "V1_21_130_NETEASE,20,-6"})
    void bedrockSprintJumpTraceSurvivesDelayedDelivery(GameVersion version, int batch, int jitter) throws IOException {
        player.gameVersion = version;
        player.protocol = version.getProtocol();
        for (int x = 81; x <= 134; x++) put(new BlockStone(), x, FLOOR - 1);
        player.setSprinting(true, false);
        var trace = getClass().getResourceAsStream("sprint-jump-1.26.70.csv");
        assertNotNull(trace);
        try (var reader = new BufferedReader(new InputStreamReader(trace, StandardCharsets.UTF_8))) {
            reader.readLine();
            int pending = 0;
            if (jitter != 0) move(0.5);
            int delay = jitter;
            for (int tick = 1; tick <= 376; tick++) {
                int wait = pending == 0 && jitter != 0 ? Math.min(batch, 377 - tick) + delay : 0;
                for (int i = 1; i < wait; i++) player.onUpdate(++TICK[0]);
                String[] row = reader.readLine().split(",");
                double x = 0.5 + Double.parseDouble(row[0]);
                double y = FLOOR + Double.parseDouble(row[1]);
                input(x, y, row[2].equals("1"));
                if (++pending < batch && tick < 376) continue;
                player.onUpdate(TICK[0] += jitter == 0 ? pending : 1);
                delay = -delay;
                pending = 0;
                assertEquals(x, player.x, 0.0001, "tick " + tick);
                assertEquals(y, player.y, 0.0001, "tick " + tick);
            }
        }
        assertEquals(0, player.motionPackets);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @Test
    void earlyBatchesStillRejectSustainedSpeed() {
        move(0.5);
        for (int batch = 0; batch < 2; batch++) {
            for (int i = 1; i < 15; i++) player.onUpdate(++TICK[0]);
            for (int i = 1; i <= 19; i++) input(player.x + 0.35 * i, FLOOR, false);
            player.onUpdate(++TICK[0]);
            assertEquals(7.15, player.x, 0.0001);
            assertEquals(batch, player.selfPositionPackets);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"fast", "wall", "idle", "stale", "repeat"})
    void delayedSprintNeedsAdjacentMovingBatchesAndClearance(String scene) {
        move(0.5);
        for (int i = 1; i < 27; i++) player.onUpdate(++TICK[0]);
        if (scene.equals("idle")) {
            move(0.5);
        } else {
            for (int i = 1; i <= 19; i++) input(0.5 + 0.35 * i, FLOOR, false);
            player.onUpdate(++TICK[0]);
            assertEquals(7.15, player.x, 0.0001);
        }
        if (scene.equals("stale")) move(player.x);
        if (scene.equals("wall")) {
            put(new BlockStone(), 10, FLOOR);
            put(new BlockStone(), 10, FLOOR + 1);
        }

        double before = player.x;
        int wait = scene.equals("fast") ? 1 : 11;
        for (int i = 1; i < wait; i++) player.onUpdate(++TICK[0]);
        for (int i = 1; i <= 19; i++) input(before + 0.35 * i, FLOOR, false);
        player.onUpdate(++TICK[0]);
        if (scene.equals("repeat")) {
            assertEquals(before + 6.65, player.x, 0.0001);
            before = player.x;
            for (int i = 1; i < wait; i++) player.onUpdate(++TICK[0]);
            for (int i = 1; i <= 19; i++) input(before + 0.35 * i, FLOOR, false);
            player.onUpdate(++TICK[0]);
        }
        assertEquals(before, player.x, 0.0001);
        assertEquals(1, player.selfPositionPackets);
        assertNotNull(player.forceMovement);
    }

    @ParameterizedTest
    @CsvSource({"true,19,11", "false,19,11", "true,9,1", "false,9,1"})
    void aSingleLatePositionSpendsItsOwnTimeBeforeSharingAnyWithASprint(boolean shortStep, int batch, int wait) {
        move(0.5);
        for (int i = 1; i < 9; i++) player.onUpdate(++TICK[0]);
        double start = shortStep ? 0.75 : 2.5;
        move(start);
        assertEquals(start, player.x);
        assertEquals(0, player.selfPositionPackets);

        for (int i = 1; i < wait; i++) player.onUpdate(++TICK[0]);
        for (int i = 1; i <= batch; i++) input(start + 0.35 * i, FLOOR, false);
        player.onUpdate(++TICK[0]);
        assertEquals(shortStep ? start + batch * 0.35 : start, player.x, 0.0001);
        assertEquals(shortStep ? 0 : 1, player.selfPositionPackets);
    }

    @ParameterizedTest
    @CsvSource({"clear,16,true", "clear,1,false", "gap,16,false", "wall,16,false", "tunnel,16,true", "excess,16,false"})
    void delayedSprintTakeoffNeedsTimeSupportAndClearance(String route, int elapsed, boolean accepted) {
        move(0.75);
        if (route.equals("gap")) blocks.remove("4:" + (FLOOR - 1) + ":0");
        if (route.equals("wall")) put(new BlockStone(), 3, FLOOR);
        if (route.equals("wall") || route.equals("tunnel")) put(new BlockStone(), 3, FLOOR + 1);
        double[] heights = {0.42, 0.753, 1.001, 1.166};
        double boost = route.equals("excess") ? 0.4 : 0.28;
        for (int i = 1; i <= 12; i++) input(0.75 + 0.32 * i, FLOOR, false);
        for (int i = 0; i < heights.length; i++) {
            input(0.75 + 0.32 * (13 + i) + boost, FLOOR + heights[i], i == 0);
        }
        player.onUpdate(TICK[0] += elapsed);
        assertEquals(accepted ? 6.15 : 0.75, player.x, 0.0001);
        if (accepted) assertEquals(0, player.selfPositionPackets);
    }

    @Test
    void aSprintJumpCanCrossTheQuarterBlockPrecisionBoundary() {
        for (int x = 2_097_147; x <= 2_097_154; x++) put(new BlockStone(), x, FLOOR - 1);
        player.place(2_097_147.875, FLOOR, 0.5);
        player.setSprinting(true, false);
        double x = 2_097_148.5;
        input(x, FLOOR + JUMP_HEIGHTS[0], true);
        player.onUpdate(++TICK[0]);
        double[] strides = {0.375, 0.375, 0.375, 0.375, 0.375, 0.375, 0.375, 0.375, 0.25, 0.25, 0.5, 0.5, 0, 0.5};
        for (int i = 1; i <= strides.length; i++) {
            int phase = i % JUMP_HEIGHTS.length;
            x += strides[i - 1];
            input(x, FLOOR + JUMP_HEIGHTS[phase], phase == 0);
        }
        player.onUpdate(TICK[0] += strides.length);
        assertEquals(x, player.x);
        assertEquals(FLOOR + JUMP_HEIGHTS[2], player.y, 0.0001);
        assertEquals(0, player.selfPositionPackets);
        assertEquals(0, player.motionPackets);
    }

    @ParameterizedTest
    @CsvSource({"4194324,clear,true", "-4194404,clear,true", "4194324,legacy,true", "4194324,fast,false",
            "4194324,wall,false", "4194324,short,false", "4194324,early,false", "4194324,gap,false",
            "2097172,clear,false", "128,clear,false"})
    void halfBlockRoundingNeedsTimeAndACompletePath(int base, String route, boolean accepted) {
        if (route.equals("legacy")) {
            player.gameVersion = GameVersion.V1_1_0;
            player.protocol = player.gameVersion.getProtocol();
        }
        for (int x = base; x <= base + 21; x++) put(new BlockStone(), x, FLOOR - 1);
        if (route.equals("wall")) {
            put(new BlockStone(), base + 4, FLOOR);
            put(new BlockStone(), base + 4, FLOOR + 1);
        }
        double start = base + 0.5;
        player.place(start, FLOOR, 0.5);
        player.setSprinting(true, false);
        move(start);
        int count = route.equals("gap") ? 5 : 20;
        double stride = route.equals("fast") ? 1 : 10d / count;
        for (int i = 1; i <= count; i++) {
            input(start + stride * i, FLOOR + (i == count ? 0.42 : 0), i == count);
        }
        int elapsed = switch (route) {
            case "short" -> 1;
            case "early" -> 12;
            default -> 20;
        };
        player.onUpdate(TICK[0] += elapsed);
        if (!accepted) {
            assertEquals(start, player.x);
            return;
        }
        assertEquals(start + 10, player.x);
        assertEquals(FLOOR + 0.42, player.y, 0.0001);
        assertEquals(0, player.selfPositionPackets);
        assertEquals(0, player.motionPackets);
    }

    @ParameterizedTest
    @CsvSource({"4194320,jump,true", "-4194404,jump,true", "4194320,legacy,true",
            "4194320,wall,false", "4194320,flat,false", "4194320,void,false", "4194320,short,false",
            "2097172,jump,false", "128,jump,false"})
    void aWholeStepBetweenRoundedHalfBlocksNeedsASupportedTakeoff(int base, String route, boolean accepted) {
        if (route.equals("legacy")) {
            player.gameVersion = GameVersion.V1_1_0;
            player.protocol = player.gameVersion.getProtocol();
        }
        for (int x = base + (route.equals("void") ? 1 : 0); x <= base + 6; x++) put(new BlockStone(), x, FLOOR - 1);
        if (route.equals("wall")) {
            put(new BlockStone(), base + 1, FLOOR);
            put(new BlockStone(), base + 1, FLOOR + 1);
        }
        double start = base + 0.5;
        player.place(start, FLOOR, 0.5);
        player.setSprinting(true, false);
        move(start);
        // 将实测轨迹第 52 至 65 帧移到半格精度处，起跳的两个端点恰好向相反方向舍入。
        // Moving recorded frames 52–65 to half-block precision rounds the two takeoff positions in opposite directions.
        double[] offsets = {1, 1, 1.5, 2, 2, 2.5, 3, 3, 3.5, 4, 4, 4.5, 5};
        for (int i = 0; i < offsets.length; i++) {
            int phase = i % JUMP_HEIGHTS.length;
            boolean flat = route.equals("flat");
            input(start + offsets[i], FLOOR + (flat ? 0 : JUMP_HEIGHTS[phase]), !flat && phase == 0);
        }
        player.onUpdate(TICK[0] += route.equals("short") ? 1 : offsets.length);
        assertEquals(accepted ? start + 5 : start, player.x);
        assertEquals(accepted ? FLOOR + 0.42 : FLOOR, player.y, 0.0001);
        if (accepted) {
            assertEquals(0, player.selfPositionPackets);
            assertEquals(0, player.motionPackets);
        }
    }

    @ParameterizedTest
    @CsvSource({"4194304,1", "-4194404,3", "4194304,12", "4194304,19", "4194304,20"})
    void halfBlockPrecisionCanAlternateWholeStepsAndZeros(int base, int batch) {
        for (int x = base; x <= base + 24; x++) put(new BlockStone(), x, FLOOR - 1);
        player.place(base, FLOOR, 0.5);
        player.setSprinting(true, false);
        move(base);
        int pending = 0;
        for (int frame = 1; frame <= 48; frame++) {
            int phase = (frame - 1) % JUMP_HEIGHTS.length;
            int x = base + (frame + 1) / 2;
            input(x, FLOOR + JUMP_HEIGHTS[phase], phase == 0);
            if (++pending < batch && frame != 48) continue;
            player.onUpdate(TICK[0] += pending);
            pending = 0;
            assertEquals(x, player.x, "frame " + frame);
            assertEquals(FLOOR + JUMP_HEIGHTS[phase], player.y, 0.0001);
        }
        assertEquals(0, player.selfPositionPackets);
        assertEquals(0, player.motionPackets);
        assertTrue(player.onGround);
    }

    @ParameterizedTest
    @CsvSource({"4194304,10,true", "4194304,20,true", "-4194304,12,true", "2097152,10,false"})
    void aBatchCanStartOnTheLastQuarterStep(int boundary, int batch, boolean accepted) {
        int direction = Integer.signum(boundary);
        for (int i = -1; i <= 11; i++) put(new BlockStone(), boundary + direction * i, FLOOR - 1);
        double start = boundary - direction * 0.25;
        player.place(start, FLOOR + JUMP_HEIGHTS[10], 0.5);
        player.onGround = false;
        player.setSprinting(true, false);
        for (int frame = 1; frame <= batch; frame++) {
            int phase = (frame + 10) % JUMP_HEIGHTS.length;
            input(boundary + direction * (frame / 2), FLOOR + JUMP_HEIGHTS[phase], phase == 0);
        }
        player.onUpdate(TICK[0] += batch);
        assertEquals(accepted ? boundary + direction * batch / 2 : start, player.x);
        if (accepted) {
            assertEquals(0, player.selfPositionPackets);
            assertEquals(0, player.motionPackets);
        }
    }

    @ParameterizedTest
    @CsvSource({
            "1,false,11100100", "-1,false,11100100", "1,true,11100100", "-1,true,11100100",
            "1,false,12100000", "-1,true,12100000", "1,false,44443210", "-1,true,44322101",
            "1,false,211021102110211021102110211021102110", "-1,true,221010021210022100122122212210121001"
    })
    void diagonalJumpKeepsTheZeroStepAtEitherEndOfABatch(int sign, boolean swap, String delays) {
        int boundary = 4_194_304;
        int x = sign * (swap ? boundary - 12 : boundary);
        int z = sign * (swap ? boundary : boundary - 12);
        for (int i = -1; i <= delays.length() / 2 + 1; i++) {
            for (int j = -1; j <= delays.length() / 4 + 1; j++) {
                BlockStone floor = new BlockStone();
                floor.setComponents(x + sign * (swap ? j : i), FLOOR - 1, z + sign * (swap ? i : j));
                blocks.put(floor.getFloorX() + ":" + (FLOOR - 1) + ":" + floor.getFloorZ(), floor);
            }
        }
        player.place(x - sign * 0.25, FLOOR, z - sign * 0.25);
        player.setSprinting(true, false);
        // 每个数字是该帧的到达延迟。半格精度轴交替移动 1 和 0，合包可能隐藏首尾的零步长。
        // Each digit is a delivery delay in ticks. Batches can hide either end of an alternating one/zero stride.
        for (int i = 0; i < delays.length(); i++) {
            int delay = delays.charAt(i) - '0';
            int previous = i == 0 ? 0 : delays.charAt(i - 1) - '0';
            for (int idle = previous; idle < delay; idle++) player.onUpdate(++TICK[0]);
            int phase = i % JUMP_HEIGHTS.length;
            float whole = sign * ((i + 1) / 2);
            float quarter = sign * i * 0.25f;
            float targetX = x + (swap ? quarter : whole);
            float targetZ = z + (swap ? whole : quarter);
            var packet = new PlayerAuthInputPacket();
            packet.gameVersion = player.gameVersion;
            packet.protocol = player.protocol;
            packet.setTick(i + 1);
            if (phase == 0) packet.getInputData().add(AuthInputAction.START_JUMPING);
            packet.setPosition(new Vector3f(targetX, (float) (FLOOR + JUMP_HEIGHTS[phase] + 1.62), targetZ));
            player.handleDataPacket(packet);
            if (i + 1 < delays.length() && delays.charAt(i + 1) < delays.charAt(i)) continue;
            player.onUpdate(++TICK[0]);
            assertEquals(targetX, player.x, "frame " + i);
            assertEquals(targetZ, player.z, "frame " + i);
            assertEquals(FLOOR + JUMP_HEIGHTS[phase], player.y, 1.0E-4);
        }
        assertEquals(0, player.selfPositionPackets);
        assertEquals(0, player.motionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never()).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"112", "122", "012"})
    void duplicateInputsCannotHideTwoWholeStepsInOneTick(String offsets) {
        int base = 4_194_320;
        for (int x = base; x <= base + 3; x++) put(new BlockStone(), x, FLOOR - 1);
        player.place(base, FLOOR, 0.5);
        move(base);
        for (int i = 0; i < offsets.length(); i++) input(base + offsets.charAt(i) - '0', FLOOR, false);
        player.onUpdate(++TICK[0]);
        assertEquals(base, player.x);
        assertEquals(1, player.selfPositionPackets);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aRoundedBatchStillNeedsClearanceAndCannotRepeatEveryTick(boolean wall) {
        int base = 4_194_320;
        for (int x = base; x <= base + 6; x++) put(new BlockStone(), x, FLOOR - 1);
        if (wall) {
            put(new BlockStone(), base + 2, FLOOR + 1);
            put(new BlockStone(), base + 2, FLOOR + 2);
        }
        player.place(base, FLOOR, 0.5);
        player.setSprinting(true, false);
        move(base);
        for (int frame = 1; frame <= 10; frame++) {
            input(base + (frame + 1) / 2, FLOOR + JUMP_HEIGHTS[frame - 1], frame == 1);
            if (frame % 5 != 0) continue;
            player.onUpdate(++TICK[0]);
            if (wall) break;
            assertEquals(base + 3, player.x);
        }
        assertEquals(wall ? base : base + 3, player.x);
        assertEquals(1, player.selfPositionPackets);
    }

    @Test
    void consecutiveWholeStepsStillExceedTheSpeedLimitAtHalfBlockPrecision() {
        int base = 4_194_304;
        for (int x = base; x <= base + 3; x++) put(new BlockStone(), x, FLOOR - 1);
        player.place(base, FLOOR, 0.5);
        move(base);
        for (int i = 1; i <= 3 && player.forceMovement == null; i++) move(base + i);
        assertTrue(player.x < base + 3);
        assertEquals(1, player.selfPositionPackets);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aWholeJumpInOneBatchStillCorrectsALandingBelowTheFloor(boolean moving) {
        int base = 4_194_320;
        for (int x = base; x <= base + 6; x++) put(new BlockStone(), x, FLOOR - 1);
        player.place(base, FLOOR, 0.5);
        player.setSprinting(true, false);
        for (int i = 0; i < JUMP_HEIGHTS.length; i++) {
            double height = i == JUMP_HEIGHTS.length - 1 ? -0.323518 : JUMP_HEIGHTS[i];
            input(moving ? base + (i + 1) / 2 : base, FLOOR + height, i == 0);
        }
        player.onUpdate(TICK[0] += JUMP_HEIGHTS.length);
        assertEquals(moving ? base + 6 : base, player.x);
        assertEquals(FLOOR, player.y);
        assertTrue(player.onGround);
        assertEquals(1, player.selfPositionPackets);
        assertEquals(MovePlayerPacket.MODE_RESET, player.lastSendMode);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"16,false", "16,true", "20,false", "20,true"})
    void aRoundedDiagonalLandingStillChecksTheWholePath(int batch, boolean wall) {
        int face = 4_194_304;
        float start = batch == 16 ? face + 10 : face + 0.5f;
        float startZ = face - batch * 0.25f + 0.75f;
        for (int x = (int) start; x <= start + batch / 2; x++) {
            for (int z = (int) startZ; z <= face; z++) {
                BlockStone floor = new BlockStone();
                floor.setComponents(x, FLOOR - 1, z);
                blocks.put(x + ":" + (FLOOR - 1) + ":" + z, floor);
            }
        }
        if (wall) {
            for (int y = FLOOR; y <= FLOOR + 2; y++) {
                BlockStone stone = new BlockStone();
                stone.setComponents((int) start + 2, y, (int) startZ + 1);
                blocks.put(stone.getFloorX() + ":" + y + ":" + stone.getFloorZ(), stone);
            }
        }
        int phaseBeforeBatch = 2 * JUMP_HEIGHTS.length - 1 - batch;
        player.place(start, FLOOR + JUMP_HEIGHTS[phaseBeforeBatch], startZ);
        player.onGround = false;
        player.setSprinting(true, false);
        for (int frame = 1; frame <= batch; frame++) {
            int phase = (phaseBeforeBatch + frame) % JUMP_HEIGHTS.length;
            var packet = new PlayerAuthInputPacket();
            packet.protocol = player.protocol;
            packet.gameVersion = player.gameVersion;
            packet.setTick(frame);
            if (phase == 0) packet.getInputData().add(AuthInputAction.START_JUMPING);
            double height = frame == batch ? -0.323518 : JUMP_HEIGHTS[phase];
            float x = start + (batch == 16 ? frame / 2 : frame * 0.5f);
            float z = Math.min(face, startZ + frame * 0.25f);
            packet.setPosition(new Vector3f(x, (float) (FLOOR + height + 1.62), z));
            player.handleDataPacket(packet);
        }
        player.onUpdate(TICK[0] += batch);
        if (wall) {
            assertEquals(start, player.x);
            return;
        }
        assertEquals(start + batch / 2, player.x);
        assertEquals(face, player.z);
        assertEquals(FLOOR, player.y);
        assertTrue(player.onGround);
        assertEquals(1, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"12,ground,true", "15,ground,true", "18,ground,true", "12,air,false", "18,air,false",
            "12,detour,true", "12,wall,false"})
    void repeatedJumpsBetweenAirborneEndpointsNeedALanding(int batch, String route, boolean supported) {
        int floor = route.equals("air") ? FLOOR + 2 : FLOOR;
        boolean detour = route.equals("detour") || route.equals("wall");
        if (route.equals("wall")) {
            put(new BlockStone(), 1, FLOOR);
            put(new BlockStone(), 1, FLOOR + 1);
        }
        int start = detour ? 6 : 4;
        player.place(0.5, floor + JUMP_HEIGHTS[start - 1], 0.5);
        player.inAirTicks = 40;
        player.onGround = false;
        for (int frame = 0; frame < 40 * batch && player.motionPackets == 0; frame++) {
            int phase = (frame + start) % JUMP_HEIGHTS.length;
            double offset = detour ? Math.abs(phase - 5) * 0.33 : 0;
            input(0.5 + offset, floor + JUMP_HEIGHTS[phase], phase == 0);
            if ((frame + 1) % batch == 0) player.onUpdate(TICK[0] += batch);
        }
        assertEquals(supported ? 0 : 1, player.motionPackets);
        assertEquals(0, player.selfPositionPackets);
    }

    @Test
    void sprintingDoesNotCountTheSprintBonusTwice() {
        player.setSprinting(true);
        for (int tick = 0; tick < 30 && player.forceMovement == null; tick++) move(player.x + 0.5);
        assertNotNull(player.forceMovement);
        assertEquals(1, player.selfPositionPackets);
    }

    @ParameterizedTest
    @CsvSource({"false,0", "true,0", "false,2", "true,2"})
    void mergedSprintJumpCanClearOneBlockButNotTwo(boolean highWall, int approach) {
        put(new BlockStone(), 2, FLOOR);
        if (highWall) put(new BlockStone(), 2, FLOOR + 1);
        player.setSprinting(true);
        double start = 0.5 - approach * 0.25;
        player.place(start, FLOOR, 0.5);
        for (int i = 1; i <= approach; i++) player.input(start + i * 0.25, FLOOR, null);
        for (int i = 0; i < JUMP_HEIGHTS.length; i++) {
            player.input(0.5 + (i + 1) * 0.31, FLOOR + JUMP_HEIGHTS[i], i == 0 ? AuthInputAction.START_JUMPING : null);
        }
        player.onUpdate(TICK[0] += JUMP_HEIGHTS.length + approach);
        assertEquals(highWall ? start : 4.22, player.x, 0.0001);
        assertEquals(highWall ? 1 : 0, player.selfPositionPackets);
    }

    @Test
    void mergedFallCanEnterATunnelAfterClearingTheRoof() {
        put(new BlockStone(), 4, FLOOR + 2);
        player.place(3.460618, FLOOR + 1.65373, 0.5);
        player.onGround = false;
        player.input(3.6946003, FLOOR + 0.93666, null);
        player.input(3.9330044, FLOOR + 0.155525, null);
        player.input(4.175432, FLOOR, null);
        player.onUpdate(TICK[0] += 3);

        assertEquals(4.175432, player.x, 0.0001);
        assertEquals(FLOOR, player.y, 0.0001);
        assertEquals(0, player.selfPositionPackets);
    }

    @Test
    void mergedFallCanPassBetweenAnUpperLedgeAndALowerTunnel() {
        put(new BlockStone(), 0, FLOOR + 1);
        put(new BlockStone(), 2, FLOOR + 2);
        player.place(1.03, FLOOR + 2, 0.5);
        player.input(1.31, FLOOR + 2, null);
        player.input(1.59, FLOOR + 1.9216, null);
        for (double y : new double[]{1.7664, 1.5358, 1.2315, 0.8549, 0.4074}) {
            player.input(1.7, FLOOR + y, null);
        }
        player.input(1.725, FLOOR, null);
        player.input(1.876, FLOOR, null);
        player.onUpdate(TICK[0] += 9);

        assertEquals(1.876, player.x, 0.0001);
        assertEquals(FLOOR, player.y, 0.0001);
        assertEquals(0, player.selfPositionPackets);
    }

    @Test
    void mergedFallCannotSkipAFloorBetweenTwoClearSamples() {
        put(new BlockStone(), 0, FLOOR + 2);
        player.place(0.5, FLOOR + 4, 0.5);
        player.onGround = false;
        player.input(0.55, FLOOR + 3, null);
        player.input(0.6, FLOOR + 0.1, null);
        player.input(0.65, FLOOR, null);
        player.onUpdate(TICK[0] += 3);

        assertEquals(FLOOR + 4, player.y, 0.0001);
        assertEquals(1, player.selfPositionPackets);
    }

    @ParameterizedTest
    @CsvSource({"false,false", "true,false", "true,true"})
    void clearingATwoBlockWallNeedsAnActualJumpBoostAndRoomAbove(boolean boosted, boolean roof) {
        put(new BlockStone(), 2, FLOOR);
        put(new BlockStone(), 2, FLOOR + 1);
        if (roof) put(new BlockStone(), 2, FLOOR + 2);
        if (boosted) {
            player.getEffects().put(Effect.JUMP, new Effect(Effect.JUMP, "Jump Boost", 34, 255, 76).setAmplifier(1));
        }
        double velocity = 0.62;
        double height = 0;
        for (int i = 1; i <= 16; i++) {
            height = Math.max(0, height + velocity);
            player.input(0.5 + i * 0.24, FLOOR + height, i == 1 ? AuthInputAction.START_JUMPING : null);
            velocity = (velocity - 0.08) * 0.98;
        }
        player.onUpdate(TICK[0] += 16);
        assertEquals(boosted && !roof ? 4.34 : 0.5, player.x, 0.0001);
        assertEquals(boosted && !roof ? 0 : 1, player.selfPositionPackets);
    }

    @Test
    void aBatchCanRoundACornerWithoutCrossingIt() {
        put(new BlockStone(), 1, FLOOR);
        put(new BlockStone(), 1, FLOOR + 1);
        for (int i = 1; i <= 8; i++) {
            var packet = new PlayerAuthInputPacket();
            packet.protocol = player.protocol;
            packet.gameVersion = player.gameVersion;
            packet.setTick(i);
            packet.setPosition(new Vector3f(0.5f + 0.32f * Math.max(0, i - 3),
                    FLOOR + 1.62f, 0.5f + 0.32f * Math.min(3, i)));
            player.handleDataPacket(packet);
        }
        player.onUpdate(TICK[0] += 8);
        assertEquals(2.1, player.x, 0.0001);
        assertEquals(1.46, player.z, 0.0001);
        assertEquals(0, player.selfPositionPackets);
    }

    @ParameterizedTest
    @CsvSource({"16,false,true", "3,false,false", "16,true,false"})
    void aMergedDetourNeedsBothServerTimeAndAClearRoute(int elapsed, boolean obstructed, boolean accepted) {
        player.place(0.25, FLOOR, 0.5);
        move(0.5);
        put(new BlockStone(), 1, FLOOR);
        put(new BlockStone(), 1, FLOOR + 1);
        if (obstructed) {
            Block wall = new BlockStone();
            wall.setComponents(1, FLOOR, 1);
            blocks.put("1:" + FLOOR + ":1", wall);
        }
        for (int i = 1; i <= 16; i++) {
            float x = 0.5f + 0.25f * Math.min(8, Math.max(0, i - 4));
            float z = 0.5f + 0.25f * Math.min(4, Math.min(i, 16 - i));
            var packet = new PlayerAuthInputPacket();
            packet.protocol = player.protocol;
            packet.gameVersion = player.gameVersion;
            packet.setTick(i + 1);
            packet.setPosition(new Vector3f(x, FLOOR + 1.62f, z));
            player.handleDataPacket(packet);
        }
        player.onUpdate(TICK[0] += elapsed);
        assertEquals(accepted ? 2.5 : 0.5, player.x, 0.0001);
        assertEquals(0.5, player.z, 0.0001);
        if (accepted) assertEquals(0, player.selfPositionPackets);
    }

    @ParameterizedTest
    @CsvSource({
            "29,diagonal,true", "30,diagonal,true", "29,straight,true", "30,straight,true",
            "29,legacy,true", "30,netease,true", "33,straight,true", "40,straight,true",
            "29,fast,false", "29,wall,false", "29,skip,false", "29,excess,false", "41,straight,false", "41,legacy,false"
    })
    void stalledSprintNeedsServerTimeAndEveryStep(int frames, String route, boolean accepted) {
        if (route.equals("legacy")) player.gameVersion = GameVersion.V1_2_0;
        if (route.equals("netease")) player.gameVersion = GameVersion.V1_21_130_NETEASE;
        player.protocol = player.gameVersion.getProtocol();
        boolean diagonal = route.equals("diagonal");
        int base = diagonal ? 4_194_280 : 0;
        for (int x = base; x < base + 20; x++) put(new BlockStone(), x, FLOOR - 1);
        if (route.equals("wall")) {
            put(new BlockStone(), base + 3, FLOOR);
            put(new BlockStone(), base + 3, FLOOR + 1);
        }
        player.receiptIntervalMillis = route.equals("fast") ? 50 : frames * 50;
        player.place(base + 0.5, FLOOR, 0.5);
        move(base + 0.75);
        double x = player.x;
        for (int i = 0; i < frames; i++) {
            int phase = (i - 18) % JUMP_HEIGHTS.length;
            double rise = i < 18 ? 0 : JUMP_HEIGHTS[phase];
            boolean jump = i >= 18 && phase == 0;
            x += diagonal ? (jump ? 0.5 : 0.25) : 0.3;
            if (route.equals("excess")) x += 0.16;
            if (route.equals("skip") && i == 6) continue;
            if (diagonal && i >= 18) {
                var packet = player.movementPacket(x, FLOOR + rise, 0.75);
                if (jump) packet.getInputData().add(AuthInputAction.START_JUMPING);
                player.handleDataPacket(packet);
            } else {
                input(x, FLOOR + rise, jump);
            }
        }
        player.onUpdate(++TICK[0]);
        assertEquals(diagonal && accepted ? 0.75 : 0.5, player.z, 0.0001);
        if (frames == 41) assertEquals(1, player.selfPositionPackets);
        assertEquals(accepted ? x : base + 0.75, player.x, 0.0001);
        if (accepted) {
            assertEquals(0, player.selfPositionPackets);
            assertEquals(0, player.motionPackets);
            Mockito.verify(player.getServer().getPluginManager(), Mockito.never()).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
        }
    }

    @ParameterizedTest
    @CsvSource({"1048596,28,clear", "1048596,28,wall", "1048596,28,beam", "1048596,28,fast",
            "4194324,36,clear", "4194324,36,wall", "4194324,36,beam", "4194324,36,fast"})
    void aRoundedSprintStillNeedsTimeAndClearancePastTheDistanceLimit(int base, int frames, String route) {
        for (int x = base; x <= base + 21; x++) put(new BlockStone(), x, FLOOR - 1);
        if (route.equals("wall")) {
            put(new BlockStone(), base + 5, FLOOR);
            put(new BlockStone(), base + 5, FLOOR + 1);
            put(new BlockStone(), base + 5, FLOOR + 2);
        } else if (route.equals("beam")) {
            put(new BlockStone(), base + 3, FLOOR + 1);
            put(new BlockStone(), base + 3, FLOOR + 2);
        }
        player.receiptIntervalMillis = route.equals("fast") ? 50 : frames * 50;
        player.place(base, FLOOR, 0.5);
        move(base + 0.5);
        double x = player.x;
        for (int i = 0; i < frames; i++) {
            int phase = i % JUMP_HEIGHTS.length;
            x += base == 1_048_596 ? (phase == 0 ? 0.625 : 0.375) : 0.5;
            input(x, FLOOR + JUMP_HEIGHTS[phase], phase == 0);
        }
        player.onUpdate(++TICK[0]);
        if (route.equals("clear")) {
            assertEquals(x, player.x);
            assertEquals(0, player.selfPositionPackets);
            assertEquals(0, player.motionPackets);
        } else {
            assertEquals(base + 0.5, player.x);
            assertTrue(player.selfPositionPackets > 0);
        }
    }

    @ParameterizedTest
    @CsvSource({"1, 1, false", "5, 1, true", "5, 2, true", "5, 3, true", "5, 4, false", "9, 1, false"})
    void splitBatchCanUseRemainingDistanceForThreeTicks(int elapsed, int singles, boolean accepted) {
        move(0.75);
        for (int tick = 1; tick < elapsed; tick++) player.onUpdate(++TICK[0]);
        for (int frame = 1; frame <= singles; frame++) move(0.75 + 0.35 * frame);
        double before = 0.75 + 0.35 * singles;
        assertEquals(before, player.x, 0.0001);
        for (int frame = 1; frame <= 5; frame++) player.input(before + 0.35 * frame, FLOOR, null);
        player.onUpdate(++TICK[0]);
        if (accepted) {
            assertNull(player.forceMovement);
            assertEquals(before + 1.75, player.x, 0.0001);
            assertEquals(0, player.selfPositionPackets);
            Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                    .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
        } else {
            assertNotNull(player.forceMovement);
            assertEquals(before, player.x, 0.0001);
            assertEquals(1, player.selfPositionPackets);
        }
    }

    @Test
    void slowFramesCannotIncreaseRemainingGapCredit() {
        move(0.75);
        player.onUpdate(++TICK[0]);
        move(1);
        move(1.125);
        move(1.25);
        assertEquals(0, player.selfPositionPackets);
        move(3.5);
        assertEquals(1.25, player.x);
        assertNotNull(player.forceMovement);
        assertEquals(1, player.selfPositionPackets);
    }

    @Test
    void stationaryReportsCannotBankTravelForASuddenMove() {
        move(0.75);
        for (int tick = 0; tick < 40; tick++) move(0.75);
        assertEquals(0, player.selfPositionPackets);
        move(3.75);
        assertEquals(0.75, player.x);
        assertNotNull(player.forceMovement);
    }

    @Test
    void teleportResetsOldKnockbackAndStartsTimingAtTheNewPosition() {
        move(0.75);
        assertTrue(player.setMotion(new Vector3(3, 0.4, 0)));
        assertTrue(player.teleport(new Location(6.5, FLOOR, 0.5, player.level), null));
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) player.usedChunks.put(Level.chunkHash(x, z), true);
        }
        assertTrue(player.checkTeleportPosition());
        player.input(6.5, FLOOR, AuthInputAction.HANDLE_TELEPORT);
        player.onUpdate(++TICK[0]);
        assertNull(player.forceMovement);
        int sent = player.selfPositionPackets;
        move(9.5);
        assertEquals(6.5, player.x, 0.0001);
        assertNotNull(player.forceMovement);
        assertEquals(sent + 1, player.selfPositionPackets);
    }
}
