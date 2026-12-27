package cn.nukkit;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockBlueIce;
import cn.nukkit.block.BlockStone;
import cn.nukkit.event.player.PlayerInvalidMoveEvent;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.Location;
import cn.nukkit.math.Vector3;
import cn.nukkit.math.Vector3f;
import cn.nukkit.network.protocol.MovePlayerPacket;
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

import static cn.nukkit.PlayerMovementCollisionGateTest.*;
import static org.junit.jupiter.api.Assertions.*;

class PlayerHorizontalMovementTest {
    private final Map<String, Block> blocks = ground(1);
    private final TestPlayer player = player(blocks);

    PlayerHorizontalMovementTest() {
        for (int x = 4; x <= 80; x++) put(new BlockStone(), x, FLOOR - 1);
        Mockito.when(player.level.getGameRules()).thenReturn(GameRules.getDefault());
        player.lastUpdate = TICK[0];
        player.onGround = true;
        player.gameVersion = GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
    }

    private void put(Block block, int x, int y) {
        block.setComponents(x, y, 0);
        blocks.put(x + ":" + y + ":0", block);
    }

    private void move(double x) {
        if (player.isMovementServerAuthoritative()) {
            player.input(x, FLOOR, null);
        } else {
            MovePlayerPacket packet = new MovePlayerPacket();
            packet.protocol = player.protocol;
            packet.gameVersion = player.gameVersion;
            packet.x = (float) x;
            packet.y = FLOOR + 1.62f;
            packet.z = 0.5f;
            player.handleDataPacket(packet);
        }
        assertTrue(player.onUpdate(++TICK[0]));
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
    @ValueSource(ints = {1, 3, 6, 8})
    void bedrockSprintJumpTraceSurvivesDelayedDelivery(int batch) throws IOException {
        for (int x = 81; x <= 134; x++) put(new BlockStone(), x, FLOOR - 1);
        player.setSprinting(true, false);
        var trace = getClass().getResourceAsStream("sprint-jump-1.26.70.csv");
        assertNotNull(trace);
        try (var reader = new BufferedReader(new InputStreamReader(trace, StandardCharsets.UTF_8))) {
            reader.readLine();
            int pending = 0;
            for (int tick = 1; tick <= 376; tick++) {
                String[] row = reader.readLine().split(",");
                double x = 0.5 + Double.parseDouble(row[0]);
                double y = FLOOR + Double.parseDouble(row[1]);
                player.input(x, y, row[2].equals("1") ? AuthInputAction.START_JUMPING : null);
                if (++pending < batch && tick < 376) continue;
                player.onUpdate(TICK[0] += pending);
                pending = 0;
                assertEquals(x, player.x, 0.0001, "tick " + tick);
                assertEquals(y, player.y, 0.0001, "tick " + tick);
            }
        }
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @Test
    void sprintingDoesNotCountTheSprintBonusTwice() {
        player.setSprinting(true);
        for (int tick = 0; tick < 30 && player.forceMovement == null; tick++) move(player.x + 0.5);
        assertNotNull(player.forceMovement);
        assertEquals(1, player.selfPositionPackets);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void mergedSprintJumpCanClearOneBlockButNotTwo(boolean highWall) {
        put(new BlockStone(), 2, FLOOR);
        if (highWall) put(new BlockStone(), 2, FLOOR + 1);
        player.setSprinting(true);
        double[] heights = {0.42, 0.753, 1.001, 1.166, 1.249, 1.252, 1.177, 1.024, 0.797, 0.495, 0.121, 0};
        for (int i = 0; i < heights.length; i++) {
            player.input(0.5 + (i + 1) * 0.31, FLOOR + heights[i], i == 0 ? AuthInputAction.START_JUMPING : null);
        }
        player.onUpdate(TICK[0] += heights.length);
        assertEquals(highWall ? 0.5 : 4.22, player.x, 0.0001);
        assertEquals(highWall ? 1 : 0, player.selfPositionPackets);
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
