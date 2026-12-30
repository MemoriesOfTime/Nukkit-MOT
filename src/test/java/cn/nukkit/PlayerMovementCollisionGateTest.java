package cn.nukkit;

import cn.nukkit.block.*;
import cn.nukkit.blockentity.BlockEntityPistonArm;
import cn.nukkit.event.EventPriority;
import cn.nukkit.event.HandlerList;
import cn.nukkit.event.Listener;
import cn.nukkit.event.player.PlayerInvalidMoveEvent;
import cn.nukkit.event.player.PlayerJumpEvent;
import cn.nukkit.event.player.PlayerMoveEvent;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.item.ItemElytra;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.Location;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.math.Vector3f;
import cn.nukkit.network.SourceInterface;
import cn.nukkit.network.process.DataPacketManager;
import cn.nukkit.network.protocol.*;
import cn.nukkit.network.protocol.types.AuthInputAction;
import cn.nukkit.network.session.NetworkPlayerSession;
import cn.nukkit.plugin.Plugin;
import cn.nukkit.plugin.PluginManager;
import cn.nukkit.potion.Effect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** Movement collision regression coverage using native handleMovement and real block shapes. */
class PlayerMovementCollisionGateTest {
    static final int FLOOR = 64;
    static final int[] TICK = {1000};

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void sprintJumpMatchesBedrockEveryTick(boolean holdJump) throws Exception {
        Map<String, Block> blocks = ground(1);
        for (int x = 4; x <= 133; x++) put(blocks, new BlockStone(), x, FLOOR - 1, 0);
        TestPlayer player = player(blocks);
        player.enableFood();
        player.setSprinting(true, false);

        // 原版平地疾跑 16 刻后连续跳 30 次，起始饱和度和消耗均为零。
        // BDS 1.26.70.3, 16 flat sprint ticks then 30 jumps, zero initial saturation and exhaustion.
        var trace = getClass().getResourceAsStream("sprint-jump-1.26.70.csv");
        assertNotNull(trace);
        try (var reader = new BufferedReader(new InputStreamReader(trace, StandardCharsets.UTF_8))) {
            reader.readLine();
            for (int tick = 1; tick <= 376; tick++) {
                String[] row = reader.readLine().split(",");
                AuthInputAction jump = row[2].equals("1") ? AuthInputAction.START_JUMPING : null;
                if (holdJump && tick > 17) jump = AuthInputAction.JUMPING;
                player.foodStep(Double.parseDouble(row[0]), Double.parseDouble(row[1]), jump);
                int hunger = player.getFoodData().getLevel();
                assertEquals(Integer.parseInt(row[3]), hunger, "hunger at tick " + tick);
                double total = 4 * (20 - hunger) + player.getFoodData().getExhaustion();
                assertEquals(Double.parseDouble(row[4]), total, 0.0001, "exhaustion at tick " + tick);
            }
            assertNull(reader.readLine());
        }
    }

    @Test
    void movementAndNextTickSettleAgainstTheSamePluginFoodData() {
        TestPlayer player = Mockito.spy(player(ground(1)));
        player.enableFood();
        PlayerFood custom = new PlayerFood(player, 20, 0);
        Mockito.doReturn(custom).when(player).getFoodData();
        custom.addBedrockExhaustion(3.9);
        player.setSprinting(true, false);

        player.foodStep(0.3, 0.42, AuthInputAction.START_JUMPING);
        assertEquals(4.1, custom.getExhaustion(), 1.0E-6);
        assertEquals(20, custom.getLevel());
        player.foodStep(0.6, 0.75, AuthInputAction.JUMPING);
        assertEquals(19, custom.getLevel());
        assertEquals(0.1, custom.getExhaustion(), 1.0E-6);
        assertTrue(player.canEat(false));
        assertEquals(20, player.foodData.getLevel());
        assertEquals(0, player.foodData.getExhaustion());
    }

    @Test
    void normalJumpsCostOnceAndWalkingIsFree() {
        TestPlayer player = player(ground(1));
        player.enableFood();
        player.foodStep(0, 0.42, AuthInputAction.START_JUMPING);
        player.foodStep(0, 0.75, AuthInputAction.START_JUMPING);
        player.foodStep(0, 0, null);
        player.foodStep(0.2, 0, null);
        assertEquals(0.05, player.foodData.getExhaustion(), 1.0E-6);
        player.foodStep(0.4, 0.42, AuthInputAction.START_JUMPING);
        assertEquals(0.1, player.foodData.getExhaustion(), 1.0E-6);
    }

    @Test
    void sprintOffLedgeCountsLastLevelStepBeforeTheFirstFallingTick() {
        TestPlayer player = player(ground(1));
        player.enableFood();
        player.setSprinting(true, false);
        player.place(4.0554657, FLOOR, 0.5);
        player.step(4.3360748, FLOOR, 0.5);
        assertEquals(0.028061, player.foodData.getExhaustion(), 1.0E-6);
        player.step(4.6166992, FLOOR - 0.0784, 0.5);
        assertEquals(0.028061, player.foodData.getExhaustion(), 1.0E-6);
    }

    @Test
    void sprintFallOnlyChargesHorizontalLandingDistance() {
        TestPlayer player = player(ground(1));
        player.enableFood();
        player.setSprinting(true, false);
        player.place(0.5, FLOOR + 2, 0.5);
        for (int i = 1; i <= 6; i++) {
            player.foodStep(0.28 * i, 2 - 0.3 * i, null);
            assertEquals(0, player.foodData.getExhaustion());
        }
        player.foodStep(0.28 * 7, 0, null);
        assertEquals(0.028, player.foodData.getExhaustion(), 1.0E-6);
    }

    @Test
    void slowWaterMovementIncludesVerticalDistanceWithoutJumpCost() {
        TestPlayer player = player(ground(1));
        player.enableFood();
        player.inWater = true;
        player.foodStep(0.1, 0, null);
        assertEquals(0.001, player.foodData.getExhaustion(), 1.0E-6);
        player.foodStep(0.1, 0.16, AuthInputAction.START_JUMPING);
        assertEquals(0.0026, player.foodData.getExhaustion(), 1.0E-6);
    }

    @Test
    void cancelledJumpDoesNotChargeOrCarryOverToNextMove() {
        TestPlayer player = player(ground(1));
        player.enableFood();
        PluginManager plugins = player.getServer().getPluginManager();
        Mockito.doAnswer(call -> {
            call.getArgument(0, PlayerMoveEvent.class).setCancelled();
            return null;
        }).doNothing().when(plugins).callEvent(Mockito.any(PlayerMoveEvent.class));
        player.foodStep(0, 0.42, AuthInputAction.START_JUMPING);
        assertEquals(FLOOR, player.y);
        player.forceMovement = null;
        player.foodStep(0, 0.42, null);
        assertEquals(FLOOR + 0.42, player.y, 0.00001);
        assertEquals(0, player.foodData.getExhaustion());
    }

    @ParameterizedTest
    @ValueSource(ints = {ProtocolInfo.v1_1_0, ProtocolInfo.v1_2_0})
    void legacyJumpNeedsAcceptedUpwardMovement(int protocol) {
        TestPlayer player = player(ground(1));
        player.enableFood();
        DataPacketManager.registerDefaultProcessors();
        player.protocol = protocol;
        player.gameVersion = GameVersion.byProtocol(player.protocol, false);
        var jump = new PlayerActionPacket();
        jump.protocol = protocol;
        jump.gameVersion = player.gameVersion;
        jump.action = PlayerActionPacket.ACTION_JUMP;
        TICK[0]++;
        player.handleDataPacket(jump);
        player.onUpdate(TICK[0]);
        assertEquals(0, player.foodData.getExhaustion());
        player.packetStep(0.5, FLOOR + 0.42, 0.5);
        assertEquals(0.05, player.foodData.getExhaustion(), 1.0E-6);
        int jumpEvents = protocol == ProtocolInfo.v1_1_0 ? 0 : 1;
        Mockito.verify(player.getServer().getPluginManager(), Mockito.times(jumpEvents))
                .callEvent(Mockito.any(PlayerJumpEvent.class));
    }

    @Test
    void staleLegacyJumpDoesNotChargeAnUnrelatedAscent() {
        TestPlayer player = player(ground(1));
        player.enableFood();
        player.protocol = ProtocolInfo.v1_2_0;
        player.gameVersion = GameVersion.byProtocol(player.protocol, false);
        var jump = new PlayerActionPacket();
        jump.action = PlayerActionPacket.ACTION_JUMP;
        player.handleDataPacket(jump);
        player.onUpdate(++TICK[0]);
        player.onUpdate(++TICK[0]);

        player.packetStep(0.5, FLOOR + 0.42, 0.5);

        assertEquals(0, player.foodData.getExhaustion());
    }

    @Test
    void flightAndDisabledFoodIgnoreGroundAndJumpCosts() {
        TestPlayer player = player(ground(1));
        player.enableFood();
        player.setSprinting(true, false);
        player.adventureSettings.set(AdventureSettings.Type.FLYING, true);
        player.foodStep(0.3, 0, null);
        player.foodStep(0.6, 0.42, AuthInputAction.START_JUMPING);
        player.adventureSettings.set(AdventureSettings.Type.FLYING, false);
        player.setFoodEnabled(false);
        player.foodStep(0.9, 0, null);
        player.foodStep(1.2, 0.42, AuthInputAction.START_JUMPING);
        assertEquals(0, player.foodData.getExhaustion());
    }

    @Test
    void slowWalkIntoWallIsRejectedWithoutCorrection() {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockStone(), 2, FLOOR, 0);
        put(blocks, new BlockStone(), 2, FLOOR + 1, 0);
        TestPlayer player = player(blocks);

        for (double x = 0.7; x <= 1.71; x += 0.2) {
            player.step(x, FLOOR, 0.5);
            assertEquals(x, player.x, 1.0E-6, "open floor is accepted");
        }
        player.step(1.75, FLOOR, 0.5);
        assertEquals(1.75, player.x, 1.0E-6, "contact within the horizontal tolerance is accepted");

        for (double x = 1.9; x <= 2.31; x += 0.2) {
            player.step(x, FLOOR, 0.5);
            assertEquals(1.75, player.x, 1.0E-6, "a position inside the wall is never adopted");
        }
        assertNull(player.forceMovement, "a short rejection sends no correction");
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.level, Mockito.never()).sendBlocks(Mockito.eq(player), Mockito.any(), Mockito.anyInt());

        // Further in, the existing correction-amount speed check (0.707 blocks) takes over.
        player.step(2.5, FLOOR, 0.5);
        assertEquals(1.75, player.x, 1.0E-6);
        assertEquals(1, player.selfPositionPackets);
        assertEquals(MovePlayerPacket.MODE_NORMAL, player.lastSendMode);
        assertNotNull(player.forceMovement);
    }

    @Test
    void sinkingWithinToleranceThenDroppingThroughAOneBlockFloorIsRejected() {
        TestPlayer player = player(ground(1));
        player.step(0.6, FLOOR, 0.5);
        player.step(0.6, FLOOR - 0.5, 0.5);
        assertEquals(FLOOR - 0.5, player.y, 1.0E-6, "foot tolerance");
        player.step(0.6, FLOOR - 1.6, 0.5);
        assertEquals(FLOOR - 0.5, player.y, 1.0E-6, "the floor cannot be crossed into the air below");
    }

    @ParameterizedTest
    @CsvSource({"0,0.42", "0.9,0.24", "0.25,0.25"})
    void motionOverTheFloorDoesNotSettleAFall(double start, double height) {
        TestPlayer player = player(ground(1));
        player.place(0.5, FLOOR + start, 0.5);
        player.onGround = start == 0;
        assertTrue(player.fastMove(0.15, height - start, 0));
        assertFalse(player.fallGrounded);
        assertFalse(player.onGround);
        player.step(0.8, FLOOR, 0.5);
        assertTrue(player.fallGrounded);
        assertTrue(player.onGround);
    }

    @Test
    void blockedHorizontalMovementOverTheFloorDoesNotLand() {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockStone(), 1, FLOOR, 0);
        put(blocks, new BlockStone(), 1, FLOOR + 1, 0);
        TestPlayer player = player(blocks);
        player.place(0.65, FLOOR + 0.42, 0.5);
        player.step(0.98, FLOOR + 0.42, 0.5);
        assertEquals(0.65, player.x, 1.0E-6);
        assertFalse(player.onGround);
        assertFalse(player.fallGrounded);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void jumpingAndSteppingOntoTheSameSlabLandOnDifferentFrames(boolean jump) {
        Map<String, Block> blocks = ground(1);
        put(blocks, Block.get(Block.STONE_SLAB), 1, FLOOR, 0);
        TestPlayer player = player(blocks);
        player.enableFood();
        player.input(0.71, FLOOR + 0.5, jump ? AuthInputAction.START_JUMPING : null);
        player.onUpdate(++TICK[0]);
        assertEquals(FLOOR + 0.5, player.y, 1.0E-4);
        assertEquals(!jump, player.onGround);
        player.input(0.85, FLOOR + 0.5, null);
        player.onUpdate(++TICK[0]);
        assertTrue(player.onGround);
        assertEquals(0, player.selfPositionPackets);
    }

    @Test
    void brushingALanternBelowItsRimDoesNotSettleTheFall() {
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, new BlockLantern(), 8, 4, 8);
        put(blocks, new BlockStone(), 8, 3, 8);
        TestPlayer player = player(blocks);
        player.place(7.9507227, 4.7967463, 8.009148);
        player.step(8.191792, 4.4952116, 8.012501);
        assertFalse(player.onGround);
        assertFalse(player.fallGrounded);
        player.step(8.434441, 4.1213074, 8.012501);
        assertFalse(player.onGround);
        player.step(8.678529, 4.5, 8.022863);
        assertTrue(player.onGround);
        assertTrue(player.fallGrounded);
        assertEquals(0, player.selfPositionPackets);
    }

    @ParameterizedTest
    @CsvSource({"0.18251,true", "0.18751,true", "0.178,false", "0.19,false"})
    void flatTrapdoorSupportsTheClientAndServerHeights(double height, boolean grounded) {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockTrapdoor(), 0, FLOOR, 0);
        TestPlayer player = player(blocks);
        player.place(0.5, FLOOR + 0.31, 0.5);
        player.step(0.6, FLOOR + height, 0.5);
        assertEquals(grounded, player.onGround);
        assertEquals(grounded, player.fallGrounded);
        assertEquals(0, player.selfPositionPackets);
    }

    @Test
    void aThinOverlapWithAStairSupportsTheStepUp() {
        Map<String, Block> blocks = ground(1);
        put(blocks, Block.get(Block.WOOD_STAIRS), 0, FLOOR, 0);
        TestPlayer player = player(blocks);
        player.place(0.0151825, FLOOR + 0.5, -0.2999907);
        player.recalculateBoundingBox(false);
        player.step(0.23089, FLOOR + 1, -0.2999907);
        assertTrue(player.onGround);
        assertTrue(player.fallGrounded);
        assertEquals(0, player.selfPositionPackets);
    }

    @ParameterizedTest
    @CsvSource({"1.24,1.4,true", "1.31,1.4,false", "1.24,1.7,false"})
    void landingBeforeTheHorizontalStepOnlyLastsOneFrame(double start, double end, boolean supported) {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockStone(), 0, FLOOR, 0);
        TestPlayer player = player(blocks);
        player.place(start, FLOOR + 1.024425, 0.5);
        player.step(end, FLOOR + 1, 0.5);
        assertEquals(supported, player.onGround);
        assertEquals(supported, player.fallGrounded);
        player.step(end + 0.1, FLOOR + 0.9216, 0.5);
        assertFalse(player.onGround);
    }

    @ParameterizedTest
    @CsvSource({"0,false", "6,true", "7,true"})
    void aLevelStepAcrossTheRimRequiresAReachableLowerFace(int fill, boolean supported) {
        Map<String, Block> blocks = ground(1);
        put(blocks, Block.get(Block.COMPOSTER, fill), 0, FLOOR, 0);
        TestPlayer player = player(blocks);
        player.enableFood();
        player.place(0.285872, FLOOR + 1.17676, 0.5);
        player.onGround = false;
        player.input(0.45751, FLOOR + 1.024425, null);
        player.onUpdate(++TICK[0]);
        assertFalse(player.onGround);
        player.input(0.633301, FLOOR + 1.024425, null);
        player.onUpdate(++TICK[0]);
        assertEquals(supported, player.onGround);
        player.input(0.8, FLOOR + 1.024425, null);
        player.onUpdate(++TICK[0]);
        assertFalse(player.onGround);
    }

    @Test
    void aServerStepUsesTheRaisedBoxDuringVerticalSmoothing() {
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, new BlockStone(), 0, FLOOR - 1, 0);
        put(blocks, Block.get(Block.STONE_SLAB), 1, FLOOR, 0);
        TestPlayer player = player(blocks);
        player.place(0.65, FLOOR, 0.5);
        player.onGround = true;
        assertTrue(player.move(0.75, 0, 0));
        assertEquals(1.4, player.x, 1.0E-6);
        assertEquals(FLOOR + 0.5, player.boundingBox.getMinY(), 1.0E-6);
        assertTrue(player.onGround);
        assertTrue(player.fallGrounded);
    }

    @Test
    void sprintJumpClippedByAStairCornerCanStayLevelForOneFrame() {
        Map<String, Block> blocks = ground(1);
        put(blocks, Block.get(Block.WOOD_STAIRS, 24), 0, FLOOR, 0);
        TestPlayer player = player(blocks);
        player.enableFood();
        player.place(-0.029854, FLOOR + 0.5, 0.473803);
        player.recalculateBoundingBox(false);
        PlayerAuthInputPacket packet = new PlayerAuthInputPacket();
        packet.protocol = player.protocol;
        packet.gameVersion = player.gameVersion;
        packet.setPosition(new Vector3f(0.297681f, FLOOR + 0.5f + 1.62f, 0.825038f));
        packet.setTick(1);
        packet.getInputData().add(AuthInputAction.SPRINTING);
        packet.getInputData().add(AuthInputAction.START_JUMPING);
        player.handleDataPacket(packet);
        player.onUpdate(++TICK[0]);
        assertEquals(0.297681, player.x, 1.0E-5);
        assertFalse(player.onGround);
        assertEquals(0, player.selfPositionPackets);
    }

    @Test
    void rejectedSinkKeepsThePlayerGrounded() {
        TestPlayer player = player(ground(4));
        player.step(0.6, FLOOR - 0.5, 0.5);
        player.onGround = false;
        player.step(0.6, FLOOR - 0.8, 0.5);
        assertEquals(FLOOR - 0.5, player.y, 1.0E-6);
        assertTrue(player.onGround, "held on the floor must not count as airborne");
        assertTrue(player.fallGrounded, "the blocked input must settle the fall");
        assertEquals(0, player.selfPositionPackets);
    }

    @Test
    void missingFloorIsResentOnceWithoutMovingOrFlaggingThePlayer() {
        TestPlayer player = player(ground(4));
        player.place(0.5, FLOOR - 0.32, 0.5);
        for (int i = 0; i < 5; i++) player.step(0.6, FLOOR - 0.84, 0.5);

        var sent = ArgumentCaptor.forClass(Vector3[].class);
        Mockito.verify(player.level).sendBlocks(Mockito.eq(player), sent.capture(), Mockito.eq(UpdateBlockPacket.FLAG_ALL));
        assertEquals(9, sent.getValue().length);
        for (Vector3 pos : sent.getValue()) {
            assertEquals(FLOOR - 1, pos.getFloorY());
            assertEquals(Block.STONE, ((Block) pos).getId());
        }
        assertEquals(FLOOR - 0.32, player.y, 1.0E-6);
        assertEquals(0, player.selfPositionPackets);
        player.step(0.6, FLOOR, 0.5);
        assertEquals(FLOOR, player.y);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @Test
    void mergedFallRefreshesTheLandingAreaBelowThePreviousPosition() {
        TestPlayer player = player(ground(4));
        player.place(0.89, FLOOR + 0.12, 0.5);
        player.step(1.3, FLOOR - 0.84, 0.5);

        var sent = ArgumentCaptor.forClass(Vector3[].class);
        Mockito.verify(player.level).sendBlocks(Mockito.eq(player), sent.capture(), Mockito.eq(UpdateBlockPacket.FLAG_ALL));
        assertEquals(9, sent.getValue().length);
        for (Vector3 pos : sent.getValue()) {
            assertEquals(FLOOR - 1, pos.getFloorY());
            assertTrue(pos.x >= 0 && pos.x <= 2);
        }
        assertEquals(0, player.selfPositionPackets);
    }

    @Test
    void fallingDuringFloorRefreshDoesNotTurnSeveralStepsIntoOneFastMove() {
        TestPlayer player = player(ground(4));
        // 网易低顶疾跑跳。补发地面前后，客户端仍按每刻约 0.287 格向前移动。
        // NetEase sprint jump under a low ceiling. The client keeps moving 0.287 blocks per tick during a refresh.
        player.place(0.38963, FLOOR - 0.03362, 0.5);
        player.step(0.67741, FLOOR - 0.26415, 0.5);
        TICK[0]++;
        player.step(1.25177, FLOOR - 0.9451, 0.5);
        player.step(1.5384, FLOOR - 1, 0.5);
        assertEquals(0.67741, player.x, 1.0E-6);
        assertEquals(FLOOR - 0.26415, player.y, 1.0E-6);
        assertEquals(0, player.selfPositionPackets);

        player.step(2.68825, FLOOR, 0.5);
        assertEquals(2.68825, player.x, 1.0E-6);
        assertEquals(FLOOR, player.y);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @Test
    void aStaleFloorCanLiftTheServerOutOfItsOwnOverlapWithoutFlaggingThePlayer() {
        TestPlayer player = player(ground(4));
        player.place(0.87546, FLOOR - 0.46415, 0.5);
        for (int i = 0; i < 20; i++) player.step(0.7, FLOOR - 1, 0.5);
        assertEquals(0, player.selfPositionPackets);
        player.step(0.7, FLOOR - 1, 0.5);

        assertEquals(0.87546, player.x);
        assertEquals(FLOOR, player.y);
        assertEquals(1, player.selfPositionPackets);
        assertEquals(MovePlayerPacket.MODE_NORMAL, player.lastSendMode);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
        player.packetStep(0.87546, FLOOR, 0.5);
        assertNull(player.forceMovement);
        assertEquals(1, player.selfPositionPackets);
    }

    @Test
    void clearlyStuckClientIsResyncedAfterOneSecond() {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockStone(), 2, FLOOR, 0);
        put(blocks, new BlockStone(), 2, FLOOR + 1, 0);
        TestPlayer player = player(blocks);
        player.step(1.7, FLOOR, 0.5);
        for (int i = 0; i < 20; i++) player.step(2.3, FLOOR, 0.5);
        assertEquals(0, player.selfPositionPackets);
        player.step(2.3, FLOOR, 0.5);
        assertEquals(1, player.selfPositionPackets);
        assertEquals(MovePlayerPacket.MODE_NORMAL, player.lastSendMode);
        assertNotNull(player.forceMovement);
        assertEquals(1.7, player.x, 1.0E-6);
        Mockito.verify(player.getServer().getPluginManager()).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @Test
    void fallingIntoThickGroundIsHeldThenResyncedOntoTheFloor() {
        TestPlayer player = player(ground(4));
        double lowest = fall(player, 12);
        assertTrue(lowest >= FLOOR - 0.6 - 1.0E-6, "server position sank to " + lowest);
        assertTrue(player.selfPositionPackets >= 1);
        assertEquals(MovePlayerPacket.MODE_NORMAL, player.lastSendMode);
        assertEquals(FLOOR, player.lastCorrectionY, 1.0E-4, "correction stands on the floor");
    }

    @Test
    void fallingFromAboveCannotUseStepHeightToEnterTheFloor() {
        TestPlayer player = player(ground(1));
        player.place(0.78, FLOOR + 1.79518, 0.94);
        player.onGround = false;
        player.step(0.96, FLOOR - 0.57713, 1.08);
        assertTrue(player.y >= FLOOR);
        player.step(0.96, FLOOR, 1.08);
        assertEquals(FLOOR, player.y, 0.0001);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @Test
    void fallingThroughAOneBlockFloorIsHeld() {
        TestPlayer player = player(ground(1));
        assertTrue(fall(player, 40) >= FLOOR - 0.6 - 1.0E-6);
    }

    @Test
    void resyncBeforeTheFirstAcceptedMoveUsesTheServerPosition() {
        TestPlayer player = player(ground(4));
        player.firstMove = true;
        player.lastX = player.lastY = player.lastZ = 0;
        player.step(0.5, FLOOR - 4, 0.5);
        assertEquals(1, player.selfPositionPackets);
        assertEquals(0.5, player.x, 1.0E-6);
        assertEquals(FLOOR, player.y, 1.0E-6);
        assertEquals(0.5, player.z, 1.0E-6);
    }

    @Test
    void smallShapeMismatchIsHeldWithoutRepeatedCorrections() {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockCauldron(), 1, FLOOR, 0);
        TestPlayer player = player(blocks);
        player.place(1.5, FLOOR + 1, 0.5);
        for (double y = FLOOR + 0.9; y > FLOOR + 0.32; y -= 0.1) player.step(1.5, y, 0.5);
        for (int i = 0; i < 200; i++) player.step(1.5, FLOOR + 0.3125, 0.5);
        assertEquals(0, player.selfPositionPackets);
        assertNull(player.forceMovement);
        assertTrue(player.y - (FLOOR + 0.3125) < 0.2);
        for (double y = FLOOR + 0.5; y <= FLOOR + 1.41; y += 0.3) {
            player.step(1.5, y, 0.5);
            assertEquals(y, player.y, 1.0E-6, "jumping back out is accepted");
        }
    }

    @Test
    void allowFlightServerSettingDoesNotDisableTheGate() {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockStone(), 2, FLOOR, 0);
        put(blocks, new BlockStone(), 2, FLOOR + 1, 0);
        TestPlayer player = player(blocks);
        Mockito.when(MockServer.get().getAllowFlight()).thenReturn(true);
        player.setCheckMovement(false);
        player.gamemode = Player.CREATIVE;
        player.step(1.7, FLOOR, 0.5);
        player.step(1.95, FLOOR, 0.5);
        player.step(2.2, FLOOR, 0.5);
        assertEquals(1.7, player.x, 1.0E-6);
    }

    @Test
    void stepUpOntoSlabAndStairsIsAccepted() {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockSlabStone(), 1, FLOOR, 0);
        put(blocks, new BlockStairsStone(), 2, FLOOR, 0);
        TestPlayer player = player(blocks);
        double[][] path = {{0.7, 64}, {0.9, 64.5}, {1.2, 64.5}, {1.5, 64.5},
                {1.8, 64.5}, {2.0, 64.5}, {2.3, 65}, {2.6, 65}};
        for (double[] point : path) {
            player.step(point[0], point[1], 0.5);
            assertEquals(point[0], player.x, 1.0E-6);
            assertEquals(point[1], player.y, 1.0E-6);
        }
        assertEquals(0, player.selfPositionPackets);
    }

    @Test
    void footLevelOverlapWithinStepHeightIsTolerated() {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockSlabStone(), 1, FLOOR, 0);
        TestPlayer player = player(blocks);
        for (double x = 0.7; x <= 1.51; x += 0.2) {
            player.step(x, FLOOR, 0.5);
            assertEquals(x, player.x, 1.0E-6);
        }
    }

    @Test
    void scaffoldingAndPowderSnowAreEnterable() {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockScaffolding(), 1, FLOOR, 0);
        put(blocks, new BlockScaffolding(), 1, FLOOR + 1, 0);
        put(blocks, Block.get(Block.POWDER_SNOW), 2, FLOOR, 0);
        put(blocks, Block.get(Block.POWDER_SNOW), 2, FLOOR + 1, 0);
        TestPlayer player = player(blocks);
        for (double x = 0.7; x <= 2.51; x += 0.2) {
            player.step(x, FLOOR, 0.5);
            assertEquals(x, player.x, 1.0E-6);
        }
        assertEquals(0, player.selfPositionPackets);
    }

    @Test
    void spectatorIsNotGated() {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockStone(), 1, FLOOR, 0);
        put(blocks, new BlockStone(), 1, FLOOR + 1, 0);
        TestPlayer player = player(blocks);
        player.gamemode = Player.SPECTATOR;
        for (double x = 0.7; x <= 1.51; x += 0.2) {
            player.step(x, FLOOR, 0.5);
            assertEquals(x, player.x, 1.0E-6);
        }
    }

    @Test
    void lowGapIsAcceptedWhateverPoseTheServerBelieves() {
        Map<String, Block> blocks = ground(1);
        for (int x = 1; x <= 3; x++) put(blocks, new BlockStone(), x, FLOOR + 1, 0);
        TestPlayer player = player(blocks);
        assertEquals(1.8f, player.getHeight(), 1.0E-6);
        for (double x = 0.7; x <= 2.51; x += 0.2) {
            player.step(x, FLOOR, 0.5);
            assertEquals(x, player.x, 1.0E-6);
        }
        assertEquals(0, player.selfPositionPackets);
    }

    @Test
    void lowCeilingResyncLiftsOntoSupportAndAcceptsClientAcknowledgement() {
        Map<String, Block> blocks = ground(4);
        put(blocks, new BlockStone(), 0, FLOOR + 1, 0);
        TestPlayer player = player(blocks);
        assertEquals(1.8f, player.getHeight(), 1.0E-6, "the server still records a standing pose");

        player.packetStep(0.5, FLOOR - 0.5, 0.5);
        assertEquals(FLOOR - 0.5, player.y, 0.00002, "the movement gate tolerates the foot overlap");
        assertEquals(0, player.selfPositionPackets);

        player.packetStep(0.5, FLOOR - 4.5, 0.5);
        assertEquals(1, player.selfPositionPackets);
        assertEquals(MovePlayerPacket.MODE_NORMAL, player.lastSendMode);
        assertEquals(FLOOR, player.lastCorrectionY, 1.0E-4, "resync lifts onto the floor below the low ceiling");

        player.packetStep(0.5, FLOOR, 0.5);
        assertNotNull(player.lastQueued, "the floor position acknowledges the correction");
        assertEquals(MovePlayerPacket.MODE_NORMAL, player.lastSendMode, "acknowledgement must not trigger MODE_RESET");
        assertEquals(1, player.selfPositionPackets);
    }

    @Test
    void risingThroughACeilingIsRejected() {
        Map<String, Block> blocks = ground(1);
        for (int x = -1; x <= 3; x++) for (int z = -1; z <= 1; z++)
            put(blocks, new BlockStone(), x, FLOOR + 2, z);
        TestPlayer player = player(blocks);
        double highest = FLOOR;
        for (double y = FLOOR + 0.3; y <= FLOOR + 3.61; y += 0.3) {
            player.step(0.5, y, 0.5);
            highest = Math.max(highest, player.y);
        }
        assertTrue(highest < FLOOR + 1.6, "low core must not enter the ceiling, highest=" + highest);
    }

    @Test
    void droppingBesideAnOverhangAndTuckingUnderItIsAccepted() {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockStone(), 2, FLOOR + 2, 0);
        TestPlayer player = player(blocks);
        player.place(1.5, FLOOR + 3.2, 0.5);
        player.step(2.3, FLOOR, 0.5);
        assertEquals(2.3, player.x, 1.0E-6);
        assertEquals(FLOOR, player.y, 1.0E-6);
    }

    @Test
    void batchedJumpOntoABlockIsAccepted() {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockStone(), 1, FLOOR, 0);
        TestPlayer player = player(blocks);
        player.step(1.5, FLOOR + 1, 0.5);
        assertEquals(1.5, player.x, 1.0E-6);
        assertEquals(FLOOR + 1, player.y, 1.0E-6);
    }

    @Test
    void risingOutOfABlockInsertedAtTheOldPositionIsAccepted() {
        Map<String, Block> blocks = ground(1);
        TestPlayer player = player(blocks);
        put(blocks, new BlockStone(), 0, FLOOR, 0);
        player.step(0.5, FLOOR + 0.5, 0.5);
        assertEquals(FLOOR + 0.5, player.y, 1.0E-6);
        player.step(0.5, FLOOR + 1, 0.5);
        assertEquals(FLOOR + 1, player.y, 1.0E-6);
    }

    @Test
    void diagonalTravelChecksTheCornerBetweenClearEndpoints() {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockStone(), 1, FLOOR, 1);
        TestPlayer player = player(blocks);
        player.place(2.5, FLOOR, 1.5);
        player.recalculateBoundingBox(false);
        player.step(1.5, FLOOR, 3.12);
        assertEquals(2.5, player.x, 1.0E-6);
        assertEquals(1.5, player.z, 1.0E-6);
        assertEquals(1, player.selfPositionPackets);
    }

    @Test
    void longMergedStepUnderCoverIsNotPathChecked() {
        Map<String, Block> blocks = new HashMap<>();
        for (int x = -1; x <= 1; x++) put(blocks, new BlockStone(), x, FLOOR + 3, 0);
        for (int x = 2; x <= 5; x++) {
            put(blocks, new BlockStone(), x, FLOOR - 1, 0);
            put(blocks, new BlockStone(), x, FLOOR + 2, 0);
        }
        TestPlayer player = player(blocks);
        player.place(0.5, FLOOR + 4, 0.5);
        player.step(4.5, FLOOR, 0.5);
        assertEquals(4.5, player.x, 1.0E-6);
        assertEquals(FLOOR, player.y, 1.0E-6);
        assertEquals(0, player.selfPositionPackets);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void walkingThroughOpenDoubleDoorsDoesNotPullThePlayerBack(boolean allowFlight) {
        Map<String, Block> blocks = new HashMap<>();
        for (int z = -12; z <= -11; z++) {
            for (int x = -11; x <= -5; x++) put(blocks, new BlockStone(), x, -6, z);
            int hinge = z == -12 ? 0 : BlockDoor.DOOR_HINGE_BIT;
            put(blocks, new BlockDoorSpruce(BlockDoor.DOOR_OPEN_BIT), -7, -5, z);
            put(blocks, new BlockDoorSpruce(BlockDoor.DOOR_TOP_BIT | hinge), -7, -4, z);
        }
        TestPlayer player = player(blocks);
        player.place(-5.5, -5, -11);
        player.setAllowFlight(allowFlight);
        for (int tick = 1; tick <= 20; tick++) {
            player.packetStep(-5.5 - tick * 0.25, -5, -11);
        }
        assertEquals(0, player.selfPositionPackets);
        assertEquals(-10.5, player.x, 1.0E-6);
        assertNull(player.forceMovement);
    }

    static Stream<Arguments> clearPathsBesideBlocks() {
        return Stream.of(
                Arguments.of(new BlockTrapdoor(10), 0.53),
                Arguments.of(new BlockTrapdoor(15), 0.47),
                Arguments.of(new BlockFenceGate(4), 0.5),
                Arguments.of(new BlockCocoa(0), 0.38),
                Arguments.of(new BlockCocoa(8), 0.125),
                Arguments.of(new BlockGrindstone(), -0.18),
                Arguments.of(new BlockDriedGhast(), -0.14),
                Arguments.of(new BlockCopperGolemStatue(), -0.14),
                Arguments.of(new BlockConduit(), -0.08),
                Arguments.of(new BlockBamboo(), 0.35),
                Arguments.of(new BlockPointedDripstone(), 0.14),
                Arguments.of(new BlockSulfurSpike(), 0.14),
                Arguments.of(new BlockIcicle(), 0.14));
    }

    @ParameterizedTest
    @MethodSource("clearPathsBesideBlocks")
    void walkingBesidePartialBlocksDoesNotPullThePlayerBack(Block block, double z) {
        Map<String, Block> blocks = ground(1);
        put(blocks, block, 2, FLOOR, 0);
        TestPlayer player = player(blocks);
        player.protocol = ProtocolInfo.v1_26_70;
        player.gameVersion = GameVersion.V1_26_70;
        player.place(0.5, FLOOR, z);
        for (int tick = 1; tick <= 15; tick++) {
            player.packetStep(0.5 + tick * 0.2, FLOOR, z);
        }
        assertEquals(0, player.selfPositionPackets);
        assertEquals(3.5, player.x, 1.0E-6);
        assertNull(player.forceMovement);
    }

    @ParameterizedTest
    @CsvSource({"0, 0.125", "1, 0.1875", "2, 0.3125"})
    void landingInsideAComposterReachesTheClientFloor(int fill, double height) {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockComposter(fill), 1, FLOOR, 0);
        TestPlayer player = player(blocks);
        player.place(1.5, FLOOR + 2, 0.5);
        player.packetStep(1.5, FLOOR + 1.5, 0.5);
        player.packetStep(1.5, FLOOR + 0.9, 0.5);
        player.packetStep(1.5, FLOOR + height, 0.5);
        assertEquals(FLOOR + height, player.y, 1.0E-5);
        assertEquals(0, player.selfPositionPackets);
    }

    @Test
    void walkingOnSlabsBesideTheEatenSideOfACakeIsAllowed() {
        Map<String, Block> blocks = new HashMap<>();
        for (int z = 125; z <= 132; z++) put(blocks, new BlockSlabStone(), 128, 4, z);
        put(blocks, new BlockCake(6), 128, 5, 128);
        TestPlayer player = player(blocks);
        player.protocol = ProtocolInfo.v1_26_70;
        player.gameVersion = GameVersion.V1_26_70;
        player.place(128.32, 4.5, 125.5);
        for (int tick = 1; tick <= 30; tick++) {
            // Bedrock reports feet slightly above the slab on some ticks.
            player.packetStep(128.32, 4.50001, 125.5 + tick * 0.2);
        }
        assertEquals(0, player.selfPositionPackets);
        assertEquals(131.5, player.z, 1.0E-6);
    }

    @ParameterizedTest
    @CsvSource({"28, 7, 0.85", "36, 6, 0.15"})
    void crawlingUnderTheOpenQuarterOfAnUpsideDownStair(int outer, int neighbour, double z) {
        Map<String, Block> blocks = ground(1);
        for (int x = -1; x <= 3; x++) put(blocks, new BlockSnowLayer(5), x, FLOOR, 0);
        put(blocks, new BlockStairsWood(outer), 1, FLOOR + 1, 0);
        put(blocks, new BlockStairsWood(neighbour), 2, FLOOR + 1, 0);
        assertCrawlThrough(player(blocks), FLOOR + 0.625, z);
    }

    static Stream<Arguments> tunnelFloors() {
        return Stream.of(
                Arguments.of(new BlockSculkSensor(), 4),
                Arguments.of(new BlockCalibratedSculkSensor(), 4),
                Arguments.of(new BlockSculkShrieker(), 4),
                Arguments.of(new BlockDaylightDetector(), 3),
                Arguments.of(new BlockDaylightDetectorInverted(), 3));
    }

    @ParameterizedTest
    @MethodSource("tunnelFloors")
    void crawlingAcrossAFlushFloorBelowAnUpperSlab(Block floor, int snowDepth) {
        Map<String, Block> blocks = ground(1);
        for (int x = 0; x <= 3; x++) {
            put(blocks, new BlockSnowLayer(snowDepth), x, FLOOR, 0);
            put(blocks, new BlockSlabStone(8), x, FLOOR + 1, 0);
        }
        put(blocks, floor, 2, FLOOR, 0);
        assertCrawlThrough(player(blocks), FLOOR + snowDepth / 8d, 0.5);
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 4})
    void crawlingUnderAHorizontalEndRod(int facing) {
        Map<String, Block> blocks = ground(1);
        for (int x = 0; x <= 3; x++) put(blocks, new BlockSnowLayer(5), x, FLOOR, 0);
        put(blocks, new BlockEndRod(facing), 2, FLOOR + 1, 0);
        assertCrawlThrough(player(blocks), FLOOR + 0.625, 0.5);
    }

    @ParameterizedTest
    @ValueSource(ints = {4, 6})
    void crawlingBelowABigDripleaf(int meta) {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockDripleafBig(meta), 2, FLOOR, 0);
        assertCrawlThrough(player(blocks), FLOOR, 0.5);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void crawlingBesideTheShaftOfADownwardPiston(boolean sticky) {
        Map<String, Block> blocks = ground(1);
        for (int x = 0; x <= 3; x++) {
            put(blocks, new BlockSnowLayer(2), x, FLOOR, -1);
            put(blocks, new BlockSnowLayer(2), x, FLOOR, 0);
        }
        put(blocks, sticky ? new BlockPistonSticky() : new BlockPiston(), 2, FLOOR + 1, 0);
        put(blocks, sticky ? new BlockPistonHeadSticky() : new BlockPistonHead(), 2, FLOOR, 0);
        TestPlayer player = player(blocks);
        BlockEntityPistonArm arm = Mockito.mock(BlockEntityPistonArm.class);
        arm.state = 2;
        arm.progress = 1;
        Mockito.when(player.level.getBlockEntityIfLoaded(new Vector3(2, FLOOR + 1, 0))).thenReturn(arm);
        assertCrawlThrough(player, FLOOR + 0.25, -0.05);
    }

    @Test
    void crawlingAlongASnowLayerBesideASporeBlossom() {
        Map<String, Block> blocks = ground(1);
        for (int x = 0; x <= 3; x++) put(blocks, new BlockSnowLayer(3), x, FLOOR, -1);
        put(blocks, new BlockSporeBlossom(), 2, FLOOR, 0);
        put(blocks, new BlockStone(), 2, FLOOR + 1, 0);
        assertCrawlThrough(player(blocks), FLOOR + 0.375, -0.05);
    }

    private static void assertCrawlThrough(TestPlayer player, double y, double z) {
        player.protocol = ProtocolInfo.v1_26_70;
        player.gameVersion = GameVersion.V1_26_70;
        player.setCrawling(true);
        player.place(0.5, y, z);
        for (int tick = 1; tick <= 30; tick++) {
            player.packetStep(0.5 + tick * 0.1, y, z);
        }
        assertEquals(0, player.selfPositionPackets);
        assertEquals(3.5, player.x, 1.0E-6);
        assertEquals(y, player.y, 1.0E-5);
    }

    @Test
    void rejectsMovementToFreeSpaceBehindAWall() {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockStone(), 2, FLOOR, 0);
        put(blocks, new BlockStone(), 2, FLOOR + 1, 0);
        TestPlayer player = player(blocks);
        player.step(8.5, FLOOR, 0.5);
        assertEquals(0.5, player.x, 1.0E-6);
        assertNotNull(player.forceMovement);
        assertEquals(1, player.selfPositionPackets);
    }

    private static Stream<Arguments> movementModes() {
        return Stream.of(
                Arguments.of(ProtocolInfo.v1_2_0, 0, false),
                Arguments.of(ProtocolInfo.v1_20_0, 0, false),
                Arguments.of(ProtocolInfo.v1_20_0, 1, false),
                Arguments.of(ProtocolInfo.v1_21_2, 0, true),
                Arguments.of(ProtocolInfo.v1_21_2, 1, true),
                Arguments.of(ProtocolInfo.v1_21_90, 2, false),
                Arguments.of(ProtocolInfo.v1_26_45, 2, false));
    }

    @ParameterizedTest
    @ValueSource(ints = {ProtocolInfo.v1_20_0, ProtocolInfo.v1_26_70})
    void boostedJumpStillChecksTheWholePathThroughACeiling(int protocol) {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockStone(), 0, FLOOR + 3, 0);
        TestPlayer player = player(blocks);
        player.protocol = protocol;
        player.gameVersion = GameVersion.byProtocol(protocol, false);
        MockServer.get().serverAuthoritativeMovementMode = 0;
        player.getEffects().put(Effect.JUMP, new Effect(Effect.JUMP, "Jump Boost", 34, 255, 76).setAmplifier(255));
        player.packetStep(0.5, FLOOR + 16, 0.5);
        assertNotNull(player.lastQueued);
        assertEquals(FLOOR, player.y);
        assertEquals(1, player.selfPositionPackets);
        assertNotNull(player.forceMovement);
    }

    @ParameterizedTest
    @MethodSource("movementModes")
    void packetMovementCannotSinkAndMustAcknowledgeCorrection(int protocol, int mode, boolean netease) {
        TestPlayer player = player(ground(4));
        player.protocol = protocol;
        player.gameVersion = GameVersion.byProtocol(protocol, netease);
        MockServer.get().serverAuthoritativeMovementMode = mode;
        player.packetStep(0.5, FLOOR - 0.8, 0.5);
        assertNotNull(player.lastQueued, "real packet handling must queue the input");
        assertEquals(FLOOR, player.y, 1.0E-6);
        assertEquals(0, player.selfPositionPackets);

        player.packetStep(0.5, FLOOR - 4, 0.5);
        assertEquals(1, player.selfPositionPackets);
        assertEquals(MovePlayerPacket.MODE_NORMAL, player.lastSendMode);
        assertNotNull(player.forceMovement);
        player.packetStep(0.5, FLOOR - 4, 0.5);
        assertNull(player.lastQueued, "unacknowledged correction rejects further movement");
        assertEquals(MovePlayerPacket.MODE_RESET, player.lastSendMode);
        player.packetStep(0.5, FLOOR, 0.5);
        assertNotNull(player.lastQueued);
        assertNull(player.forceMovement);
        player.packetStep(0.6, FLOOR + 0.42, 0.5);
        assertEquals(FLOOR + 0.42, player.y, 0.00002, "jump after correction is accepted");
    }

    @ParameterizedTest
    @ValueSource(floats = {0.1f, 0.25f, 0.5f, 1f, 2f})
    void scaledProbeAndBoundingBoxSurviveAcceptedAndRejectedMovement(float scale) {
        Map<String, Block> blocks = ground(1);
        for (int x = 1; x <= 3; x++) put(blocks, new BlockStone(), x, FLOOR + 1, 0);
        TestPlayer player = player(blocks);
        player.setScale(scale);
        for (double x = 0.7; x <= 1.51; x += 0.2) player.step(x, FLOOR, 0.5);
        assertEquals(1.5, player.x, 1.0E-6, "small player must fit below the ceiling");
        assertEquals(player.getWidth() * scale, player.boundingBox.getMaxX() - player.boundingBox.getMinX(), 1.0E-6);
        assertEquals(player.getHeight() * scale, player.boundingBox.getMaxY() - player.boundingBox.getMinY(), 1.0E-6);
        put(blocks, new BlockStone(), 2, FLOOR, 0);
        player.step(2.1, FLOOR, 0.5);
        assertEquals(1.5, player.x, 1.0E-6, "scaled core still rejects a full wall");
        player.step(2.4, FLOOR, 0.5);
        assertNotNull(player.forceMovement);
        assertEquals(player.getWidth() * scale, player.boundingBox.getMaxX() - player.boundingBox.getMinX(), 1.0E-6,
                "rollback preserves scaled width");
        assertEquals(player.getHeight() * scale, player.boundingBox.getMaxY() - player.boundingBox.getMinY(), 1.0E-6,
                "rollback preserves scaled height");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void pluginMaySuppressCorrectionWhilePositionStaysBlocked(boolean cancel) {
        TestPlayer player = player(ground(4));
        Plugin plugin = Mockito.mock(Plugin.class);
        Mockito.when(plugin.isEnabled()).thenReturn(true);
        PluginManager manager = new PluginManager(MockServer.get(), null);
        Mockito.when(MockServer.get().getPluginManager()).thenReturn(manager);
        int[] events = {0};
        manager.registerEvent(PlayerInvalidMoveEvent.class, new Listener() {}, EventPriority.NORMAL,
                (listener, event) -> {
                    PlayerInvalidMoveEvent move = (PlayerInvalidMoveEvent) event;
                    events[0]++;
                    if (cancel) move.setCancelled();
                    else move.setRevert(false);
                }, plugin);
        try {
            player.step(0.5, FLOOR - 4, 0.5);
            assertEquals(1, events[0]);
            assertEquals(FLOOR, player.y, 1.0E-6);
            assertNull(player.forceMovement);
            assertEquals(0, player.selfPositionPackets);
            assertEquals(0, player.speed.lengthSquared());
        } finally {
            HandlerList.unregisterAll(plugin);
        }
    }

    @Test
    void blockedInputPublishesRotationAtTheAuthoritativePosition() {
        TestPlayer player = player(ground(4));
        Plugin plugin = Mockito.mock(Plugin.class);
        Mockito.when(plugin.isEnabled()).thenReturn(true);
        PluginManager manager = new PluginManager(MockServer.get(), null);
        Mockito.when(MockServer.get().getPluginManager()).thenReturn(manager);
        int[] events = {0};
        manager.registerEvent(PlayerMoveEvent.class, new Listener() {}, EventPriority.NORMAL,
                (listener, event) -> {
                    PlayerMoveEvent move = (PlayerMoveEvent) event;
                    assertEquals(FLOOR, move.getFrom().y);
                    assertEquals(FLOOR, move.getTo().y);
                    assertEquals(45, move.getTo().yaw);
                    events[0]++;
                }, plugin);
        try {
            player.yaw = 45;
            player.step(0.5, FLOOR - 0.8, 0.5);
            assertEquals(1, events[0]);
            assertEquals(45, player.getYaw());
            assertEquals(0, player.speed.lengthSquared());
        } finally {
            HandlerList.unregisterAll(plugin);
        }
    }

    @Test
    void realTeleportHandshakeThenFallingCannotCrossThePlatform() {
        TestPlayer player = player(ground(1));
        player.place(0.5, FLOOR + 10, 0.5);
        assertTrue(player.teleport(new Location(0.5, FLOOR, 0.5, player.level), null));
        assertNotNull(player.teleportPosition, "teleport waits for client chunks");
        player.packetStep(0.5, FLOOR - 4, 0.5);
        assertNull(player.lastQueued, "unready teleport ignores movement");
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++)
            player.usedChunks.put(Level.chunkHash(x, z), true);
        assertTrue(player.checkTeleportPosition());
        assertNull(player.teleportPosition, "real chunk-ready handshake must retire teleport");
        player.packetStep(0.5, FLOOR, 0.5, true);
        assertNull(player.forceMovement, "client acknowledges the real teleport");
        assertTrue(fall(player, 40) >= FLOOR - 0.6 - 1.0E-6);
    }

    @ParameterizedTest
    @EnumSource(value = GameVersion.class, names = {"V1_12_0", "V1_17_0", "V1_21_130_NETEASE", "V1_26_70"})
    void distantCorrectionsAcceptTheSentFloatsButNotAnotherPosition(GameVersion version) {
        TestPlayer player = player(new HashMap<>());
        player.gameVersion = version;
        player.protocol = version.getProtocol();
        double x = 8_388_616.5;
        player.place(x, FLOOR + 1.15, -x);
        player.forceMovement = player.getLocation();
        player.lastTeleportTick = TICK[0];

        player.packetStep(x + 2, player.y, -x, true);
        assertNotNull(player.forceMovement);
        player.packetStep(x, player.y + 1, -x, true);
        assertNotNull(player.forceMovement);
        assertEquals(x, player.x);
        int packets = player.selfPositionPackets;
        player.packetStep(x, player.y, -x, true);
        assertNull(player.forceMovement);
        assertEquals(packets, player.selfPositionPackets);
        assertEquals((float) x, player.x);
        assertEquals((float) -x, player.z);
    }

    @ParameterizedTest
    @ValueSource(ints = {ProtocolInfo.v1_12_0, ProtocolInfo.v1_17_0, ProtocolInfo.v1_18_0,
            ProtocolInfo.v1_19_50, ProtocolInfo.v1_19_60})
    void fallingAfterTeleportAcknowledgesTheDestinationBeforeLanding(int protocol) {
        TestPlayer player = player(ground(1));
        player.protocol = protocol;
        player.gameVersion = GameVersion.byProtocol(protocol, false);
        assertTrue(player.teleport(new Location(2.5, FLOOR + 1.15, 0.5, player.level), null));
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++)
            player.usedChunks.put(Level.chunkHash(x, z), true);
        assertTrue(player.checkTeleportPosition());
        int packets = player.selfPositionPackets;

        player.packetStep(0.5, FLOOR, 0.5);
        assertNull(player.lastQueued);
        assertNotNull(player.forceMovement);
        player.packetStep(2.5, FLOOR + 1.15, 0.5);
        if (protocol >= ProtocolInfo.v1_19_60) {
            assertNotNull(player.forceMovement);
            player.packetStep(2.5, FLOOR + 1.15, 0.5, true);
        }
        assertNull(player.forceMovement);
        assertEquals(-1, player.lastTeleportTick);
        for (double height : new double[]{1.0716, 0.916368, 0.68584, 0.3815, 0.0049, 0}) {
            player.packetStep(2.5, FLOOR + height, 0.5);
        }
        assertEquals(FLOOR, player.y, 1e-4);
        assertTrue(player.onGround);
        assertEquals(packets, player.selfPositionPackets);
    }

    @ParameterizedTest
    @ValueSource(ints = {ProtocolInfo.v1_12_0, ProtocolInfo.v1_18_30})
    void missingPositionAcknowledgementDoesNotSuppressResetsIndefinitely(int protocol) {
        TestPlayer player = player(ground(1));
        player.protocol = protocol;
        player.gameVersion = GameVersion.byProtocol(protocol, false);
        player.forceMovement = player.getLocation();
        player.lastTeleportTick = TICK[0];
        player.packetStep(1.5, FLOOR, 0.5);
        assertEquals(0, player.selfPositionPackets);
        assertEquals(0.5, player.x);
        TICK[0] += 18;
        player.packetStep(1.5, FLOOR, 0.5);
        assertEquals(1, player.selfPositionPackets);
        assertEquals(0.5, player.x);
    }

    @Test
    void blockedWallContactCannotGroundAnAirbornePlayer() {
        Map<String, Block> blocks = new HashMap<>();
        for (int y = FLOOR - 1; y <= FLOOR + 2; y++) put(blocks, new BlockStone(), 1, y, 0);
        TestPlayer player = player(blocks);
        player.place(0.75, FLOOR, 0.5);
        player.onGround = false;
        player.step(0.9, FLOOR - 0.1, 0.5);
        assertEquals(0.75, player.x, 1.0E-6);
        assertFalse(player.onGround);
        assertFalse(player.fallGrounded);
    }

    @Test
    void acceptedInputRestartsTheStuckTimer() {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockStone(), 2, FLOOR, 0);
        put(blocks, new BlockStone(), 2, FLOOR + 1, 0);
        TestPlayer player = player(blocks);
        player.step(1.7, FLOOR, 0.5);
        for (int i = 0; i < 20; i++) player.step(2.3, FLOOR, 0.5);
        player.step(1.7, FLOOR, 0.5);
        player.step(2.3, FLOOR, 0.5);
        assertEquals(0, player.selfPositionPackets);
    }

    @Test
    void disablingCollisionCheckRestoresLegacyAcceptance() {
        TestPlayer player = player(ground(4));
        assertTrue(MockServer.get().getServerConfig().playerSettings().movementCollisionCheck());
        MockServer.get().getServerConfig().playerSettings().movementCollisionCheck(false);
        player.step(0.5, FLOOR - 0.8, 0.5);
        assertEquals(FLOOR - 0.8, player.y, 1.0E-6);
        assertEquals(0, player.selfPositionPackets);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void noClipAndRidingAreExempt(boolean noClip) {
        Map<String, Block> blocks = ground(4);
        TestPlayer player = player(blocks);
        if (noClip) player.noClip = true;
        else player.riding = Mockito.mock(cn.nukkit.entity.Entity.class);
        player.step(0.5, FLOOR - 0.8, 0.5);
        assertEquals(FLOOR - 0.8, player.y, 1.0E-6);
    }

    @Test
    void elytraKeepsGlidingOverTheLastFractionOfABlockUntilTouchdown() {
        Map<String, Block> blocks = ground(1);
        for (int x = 4; x <= 12; x++) put(blocks, new BlockStone(), x, FLOOR - 1, 0);
        TestPlayer player = player(blocks);
        player.enableFood();
        player.place(0.5, FLOOR + 0.967, 0.5);
        player.onGround = false;
        assertTrue(player.getInventory().setChestplate(new ItemElytra()));

        // 双端实测滑翔末段每刻下降约 0.15 格，仍有约 0.9 格水平速度。
        // Both clients descend about 0.15 blocks per tick while still gliding forward at about 0.9.
        double[] heights = {0.8173, 0.66775, 0.5182, 0.3687, 0.2192, 0.0697, 0};
        for (int i = 0; i < heights.length; i++) {
            player.input(0.5 + 0.9 * (i + 1), FLOOR + heights[i], i == 0 ? AuthInputAction.START_GLIDING : null);
            player.onUpdate(++TICK[0]);
            assertEquals(heights[i] > 0, player.isGliding(), "frame " + i);
        }
        assertEquals(6.8, player.x, 0.0001);
        assertTrue(player.isOnGround());
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));

        player.input(10, FLOOR, null);
        player.onUpdate(++TICK[0]);
        assertEquals(6.8, player.x, 0.0001);
        assertEquals(1, player.selfPositionPackets);
    }

    @ParameterizedTest
    @ValueSource(strings = {"creative", "flight", "elytra"})
    void authorizedAirTravelAcceptsMergedInputsAndRestoresSurvivalLimitOnReturn(String mode) {
        Map<String, Block> blocks = ground(1);
        for (int x = 4; x <= 11; x++) put(blocks, new BlockStone(), x, FLOOR - 1, 0);
        TestPlayer player = player(blocks);
        player.enableFood();
        player.place(0.5, FLOOR + 3, 0.5);
        player.onGround = false;
        boolean glide = mode.equals("elytra");
        if (glide) {
            assertTrue(player.getInventory().setChestplate(new ItemElytra()));
        } else {
            if (mode.equals("creative")) player.gamemode = Player.CREATIVE;
            player.setAllowFlight(true);
        }

        AuthInputAction start = glide ? AuthInputAction.START_GLIDING : AuthInputAction.START_FLYING;
        for (int frame = 1; frame <= 6; frame++) {
            player.input(0.5 + frame, FLOOR + 3 - frame * 0.25, frame == 1 ? start : null);
            if (frame % 3 != 0) continue;
            assertTrue(player.onUpdate(TICK[0] += 3));
            assertEquals(0.5 + frame, player.x);
            assertTrue(glide ? player.isGliding() : player.adventureSettings.get(AdventureSettings.Type.FLYING));
        }

        player.input(6.75, FLOOR, glide ? AuthInputAction.STOP_GLIDING : AuthInputAction.STOP_FLYING);
        player.onUpdate(++TICK[0]);
        assertFalse(player.isGliding());
        assertFalse(player.adventureSettings.get(AdventureSettings.Type.FLYING));
        assertTrue(player.isOnGround());
        player.gamemode = Player.SURVIVAL;
        player.setAllowFlight(false);
        player.input(7, FLOOR, null);
        player.onUpdate(++TICK[0]);
        assertEquals(7, player.x);
        assertEquals(0, player.selfPositionPackets);
        assertEquals(0, player.motionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));

        player.input(10, FLOOR, null);
        player.onUpdate(++TICK[0]);
        assertEquals(7, player.x);
        assertEquals(1, player.selfPositionPackets);
    }

    @ParameterizedTest
    @ValueSource(strings = {"gliding", "riptide", "flying"})
    void specialMotionSkipsVerticalPathInferenceButStillChecksDestination(String motion) {
        Map<String, Block> blocks = ground(1);
        TestPlayer player = player(blocks);
        if (motion.equals("gliding")) player.setGliding(true);
        else if (motion.equals("riptide")) player.onSpinAttack(1);
        else player.adventureSettings.set(AdventureSettings.Type.FLYING, true);
        player.step(0.5, FLOOR - 3, 0.5);
        assertEquals(FLOOR - 3, player.y, 1.0E-6, "thin floor path is exempt for special motion");
        player.step(0.5, FLOOR - 0.8, 0.5);
        assertEquals(FLOOR - 3, player.y, 1.0E-6, "solid destination stays blocked");
    }

    @ParameterizedTest
    @ValueSource(ints = {-1048580, 1048576})
    void farCoordinatesKeepFloatToleranceWithoutLosingScaledCollision(int origin) {
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, new BlockStone(), origin + 2, FLOOR, 0);
        put(blocks, new BlockStone(), origin + 2, FLOOR + 1, 0);
        TestPlayer player = player(blocks);
        player.place(origin + 1.7, FLOOR, 0.5);
        player.step(origin + 1.9, FLOOR, 0.5);
        assertEquals(origin + 1.9, player.x, 1.0E-6, "far-coordinate float contact is tolerated");
        player.step(origin + 2.2, FLOOR, 0.5);
        assertEquals(origin + 1.9, player.x, 1.0E-6);
        player.setScale(0.1f);
        player.place(origin + 1.9, FLOOR, 0.5);
        player.step(origin + 2.2, FLOOR, 0.5);
        assertEquals(origin + 1.9, player.x, 1.0E-6, "probe must not invert for a tiny player");
    }

    @ParameterizedTest
    @CsvSource({"-131072, false", "131072, true", "-262144, true", "262144, false",
            "-1048576, false", "1048576, true", "-4194304, true", "4194304, false"})
    void floatDriftAtAWallPreservesOnlyTravelAlongIt(int face, boolean wallX) {
        int cell = face < 0 ? face - 1 : face;
        float contact = (float) (face - Math.copySign(0.3, face));
        Map<String, Block> blocks = new HashMap<>();
        for (int i = 0; i < 4; i++) {
            put(blocks, new BlockStone(), wallX ? cell : i, FLOOR, wallX ? i : cell);
        }
        TestPlayer player = player(blocks);
        player.place(wallX ? contact : 0.5, FLOOR, wallX ? 0.5 : contact);
        for (int i = 1; i <= 12; i++) {
            double along = 0.5 + i * 0.25;
            float drift = (float) (face - Math.copySign(Math.max(0, 0.3 - i * 0.025), face));
            player.packetStep(wallX ? drift : along, FLOOR, wallX ? along : drift);
            assertEquals(wallX ? contact : along, player.x, 1.0E-6);
            assertEquals(wallX ? along : contact, player.z, 1.0E-6);
        }
        assertEquals(0, player.selfPositionPackets);
        player.packetStep(wallX ? cell + 0.5 : 3.5, FLOOR, wallX ? 3.5 : cell + 0.5);
        assertEquals(contact, wallX ? player.x : player.z);
    }

    @Test
    void floatDriftCannotSkipAnIntersectingWall() {
        int face = -131072;
        Map<String, Block> blocks = new HashMap<>();
        for (int x = 0; x < 3; x++) put(blocks, new BlockStone(), x, FLOOR, face - 1);
        put(blocks, new BlockStone(), 2, FLOOR, face);
        TestPlayer player = player(blocks);
        player.place(1.5, FLOOR, (float) (face + 0.3));
        player.packetStep(2.25, FLOOR, face);
        assertEquals(1.5, player.x);
    }

    @ParameterizedTest
    @ValueSource(ints = {BlockID.AIR, BlockID.POWDER_SNOW, BlockID.SCAFFOLDING})
    void floatDriftRequiresAnActualWall(int id) {
        int face = -131072;
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, Block.get(id), 4, FLOOR, face - 1);
        TestPlayer player = player(blocks);
        player.place(4.5, FLOOR, face + 0.5);
        player.packetStep(4.75, FLOOR, face + 0.125);
        assertEquals(4.75, player.x);
        assertEquals(face + 0.125, player.z);
    }

    @ParameterizedTest
    @CsvSource({"0, 0.29999998", "-1048576, 0", "131072, 0"})
    void floatDriftCannotTurnAWallSeamIntoAnObstacle(int face, double gap) {
        int cell = face > 0 ? face : face - 1;
        Map<String, Block> blocks = new HashMap<>();
        for (int x = 15; x <= 16; x++) put(blocks, new BlockStone(), x, FLOOR, cell);
        TestPlayer player = player(blocks);
        float contact = (float) (face + (face > 0 ? -0.3 : 0.3));
        player.place(15.5, FLOOR, contact);
        player.packetStep(15.75, FLOOR, face + gap);
        assertEquals(15.75, player.x);
        assertEquals(contact, player.z, 1.0E-6);
    }

    @ParameterizedTest
    @CsvSource({"4194304,151.25,true", "-4194304,151.25,true", "4194304,4194304,true",
            "4194304,4194309,true", "4194304,151.25,false", "4194304,4194304,false",
            "4194325,4194305,true", "-4194325,-4194305,true", "4194325,4194305,false",
            "4194325,4194309,true", "4194305,151.25,true", "4194305,151.25,false",
            "151,4194309,true", "151,4194309,false"})
    void landingAtHalfBlockPrecisionUsesTheFirstRealSurface(int x, double z, boolean floor) {
        Map<String, Block> blocks = new HashMap<>();
        double dz = z == 151.25 ? 0.22 : z == 4194309 ? 1 : 0;
        if (floor) {
            put(blocks, new BlockStone(), x, FLOOR - 1, (int) z);
            put(blocks, new BlockStone(), x, FLOOR - 1, (int) (z + dz));
        }
        TestPlayer player = player(blocks);
        player.place(x, FLOOR + 0.121307, z);
        player.onGround = false;
        player.packetStep(x, FLOOR - 0.323518, z + dz);
        assertEquals(x, player.x);
        assertEquals(z + dz, player.z, 0.0001);
        assertEquals(floor ? FLOOR : FLOOR - 0.323518, player.y, 0.0001);
        assertEquals(floor, player.onGround);
        assertEquals(floor ? 1 : 0, player.selfPositionPackets);
        if (floor) {
            assertEquals(MovePlayerPacket.MODE_RESET, player.lastSendMode);
            assertEquals(FLOOR, player.lastCorrectionY, 0.0001);
        }
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"4194304,true", "-4194304,true", "4194304,false", "-4194304,false"})
    void aBatchCanReachThePrecisionBoundaryOneFrameBeforeLanding(int z, boolean floor) {
        Map<String, Block> blocks = new HashMap<>();
        if (floor) put(blocks, new BlockStone(), 151, FLOOR - 1, z);
        TestPlayer player = player(blocks);
        player.protocol = ProtocolInfo.v1_26_70;
        player.gameVersion = GameVersion.V1_26_70;
        player.place(151.016724, FLOOR + 0.495212, z - Math.copySign(0.25, z));
        player.onGround = false;
        for (int frame = 1; frame <= 2; frame++) {
            var packet = new PlayerAuthInputPacket();
            packet.protocol = player.protocol;
            packet.gameVersion = player.gameVersion;
            packet.setTick(frame);
            float height = frame == 1 ? 0.121307f : -0.323518f;
            packet.setPosition(new Vector3f(frame == 1 ? 151.2401f : 151.46138f, FLOOR + height + 1.62f, z));
            player.handleDataPacket(packet);
        }
        TICK[0] += 2;
        player.handleMovement(player.newPosition, 2);
        assertEquals(z, player.z);
        assertEquals(151.46138, player.x, 0.0001);
        assertEquals(floor ? FLOOR : FLOOR - 0.323518, player.y, 0.0001);
        assertEquals(floor, player.onGround);
        assertEquals(floor ? 1 : 0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"8388616,true", "-8388616,true", "8388616,false", "-8388616,false"})
    void aCollapsedBatchUsesTheFloorBeforeTheLastFrame(int z, boolean floor) {
        Map<String, Block> blocks = new HashMap<>();
        if (floor) put(blocks, new BlockStone(), 129, FLOOR - 1, z);
        TestPlayer player = player(blocks);
        player.place(128.92865, FLOOR, z);
        player.onGround = true;
        player.handleDataPacket(player.movementPacket(129.03098f, FLOOR - 0.233632f, z));
        player.handleDataPacket(player.movementPacket(129.14369f, FLOOR - 0.464159f, z));
        TICK[0] += 2;
        player.handleMovement(player.newPosition, 2);
        assertEquals(129.14369, player.x, 0.0001);
        assertEquals(floor ? FLOOR : FLOOR - 0.464159, player.y, 0.0001);
        assertEquals(floor, player.onGround);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void aCollapsedBatchDoesNotLoseTheWallAfterAShallowFall(int split) {
        int x = 8388616;
        Map<String, Block> blocks = new HashMap<>();
        for (int z = 128; z <= 132; z++) put(blocks, new BlockStone(), x, 3, z);
        put(blocks, new BlockStone(), x, 4, 132);
        TestPlayer player = player(blocks);
        player.enableFood();
        player.receiptIntervalMillis = 50;
        player.place(x, 4, 128.5);
        float y = 4;
        float speed = 0;
        for (int i = 0; i <= 20; i++) {
            if (i > 0) {
                speed = (speed - 0.08f) * 0.98f;
                y += speed;
            }
            if (i == split + 1) TICK[0] += 19 - split;
            player.handleDataPacket(player.movementPacket(x, y, 128.5f + 0.2f * i));
            if (i == split || i == 20) player.onUpdate(++TICK[0]);
        }
        assertEquals(4, player.y, 0.0001);
        assertEquals(131.7, player.z, 0.0001);
        assertTrue(player.onGround);
        assertEquals(1, player.selfPositionPackets);
        assertEquals(MovePlayerPacket.MODE_RESET, player.lastSendMode);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"V1_21_130_NETEASE,true", "V1_26_70,true", "V1_26_70,false"})
    void aSecondBubbleLaunchRestartsTheFallEstimateOnlyWithContact(GameVersion version, boolean visible) {
        Map<String, Block> blocks = new HashMap<>();
        TestPlayer player = player(blocks);
        player.enableFood();
        player.gameVersion = version;
        player.protocol = version.getProtocol();
        player.getServer().serverAuthoritativeMovementMode = 2;
        for (int y = 18; y <= 35; y++) {
            if (visible) put(blocks, new BlockBubbleColumn(0), 0, y, 0);
        }
        // 客户端落回气泡柱后再次弹出。两帧一起送达，检查时可能已经离开水面。
        // Recorded positions cross the column twice. Paired inputs can leave the water before the next flight check.
        float[] heights = {
                28.599998f, 28.779999f, 29.057999f, 29.372038f, 29.781397f, 30.284168f,
                30.878485f, 31.562513f, 32.262516f, 32.962517f, 33.662518f, 34.462517f,
                35.262516f, 36.068115f, 36.7792f, 37.397667f, 37.925365f, 38.36411f,
                38.71568f, 38.981815f, 39.16423f, 39.264595f, 39.284554f, 39.22571f,
                39.08965f, 38.877907f, 38.592f, 38.23341f, 37.803593f, 37.30397f,
                36.735943f, 36.100876f, 35.40011f, 34.73496f, 34.16471f, 33.687466f,
                33.361366f, 33.183388f, 33.05057f, 32.96201f, 32.976818f, 33.092934f,
                33.248325f, 33.54221f, 33.971817f, 34.53443f, 35.167393f, 35.809296f,
                36.45996f, 37.01921f, 37.488876f, 37.87075f, 38.166588f, 38.378105f,
                38.506992f, 38.554905f, 38.523457f, 38.414238f, 38.228806f, 37.96868f
        };
        player.place(0.5, 28.6f, 0.5);
        player.speed = new Vector3();
        player.input(0.5, heights[0], null);
        player.onUpdate(++TICK[0]);
        for (int i = 1; i < heights.length; i++) {
            player.input(0.5, heights[i], null);
            if (i % 2 == 0) continue;
            player.onUpdate(++TICK[0]);
            player.onUpdate(++TICK[0]);
        }
        assertEquals(heights[heights.length - 1], player.y, 1.0E-4);
        assertEquals(0, player.selfPositionPackets);
        if (!visible) {
            assertTrue(player.motionPackets > 0);
            return;
        }
        assertEquals(0, player.motionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));

        for (int i = 0; i < 60; i++) {
            player.input(0.5, player.y, null);
            player.onUpdate(++TICK[0]);
        }
        assertTrue(player.motionPackets > 0);
    }

    @ParameterizedTest
    @CsvSource({"rise,true", "air,false", "reverse,false", "ceiling,false", "fast,false", "instant,false",
            "visible,true", "hidden,false", "partial,false", "lip,true", "short,false", "exit,true"})
    void longAscentRequiresAnUpwardBubbleColumnAndElapsedTime(String scene, boolean allowed) {
        Map<String, Block> blocks = new HashMap<>();
        TestPlayer player = player(blocks);
        int height = switch (scene) {
            case "partial" -> 6;
            case "short", "exit", "lip" -> 10;
            default -> 18;
        };
        for (int y = FLOOR; y < FLOOR + height; y++) {
            Block column = new BlockBubbleColumn(scene.equals("reverse") ? 1 : 0);
            put(blocks, scene.equals("air") || scene.equals("hidden") ? new BlockAir() : column, 0, y, 0);
        }
        if (scene.equals("ceiling")) put(blocks, new BlockStone(), 0, FLOOR + 6, 0);
        player.enableFood();
        player.receiptIntervalMillis = 50;
        player.onGround = false;
        player.input(0.5, FLOOR, null);
        player.onUpdate(++TICK[0]);
        if (!scene.equals("instant")) TICK[0] += 19;
        double step = scene.equals("fast") ? 1.1 : 0.7;
        double y = FLOOR;
        int frames = scene.equals("lip") ? 15 : 20;
        for (int i = 1; i <= frames; i++) {
            if (scene.equals("exit") && y >= FLOOR + height) step = (step - 0.08) * 0.98;
            y += step;
            player.input(0.5, y, null);
            if (scene.equals("short")) {
                assertEquals(Math.max(0, i - 15), player.selfPositionPackets);
                if (i == 15) assertEquals(FLOOR + 10.5, player.newPosition.y, 0.0001);
                if (i > 15) assertNull(player.newPosition);
            }
        }
        player.onUpdate(++TICK[0]);
        if (scene.equals("short")) {
            // 柱顶最后一帧仍能上升。继续匀速上升会触发位置重置，不能再结算已丢弃的前 15 帧。
            // The final step can leave the column. A reset for further constant ascent discards the queued 15 steps.
            assertEquals(FLOOR, player.y, 0.0001);
            assertEquals(5, player.selfPositionPackets);
        } else if (allowed) {
            assertEquals(y, player.y, 0.0001);
            assertEquals(0, player.selfPositionPackets);
            Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                    .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
        } else {
            assertTrue(player.selfPositionPackets > 0);
            assertTrue(player.y < FLOOR + 10);
        }
    }

    @ParameterizedTest
    @CsvSource({"8388609,0", "-8388609,0", "0,8388609", "0,-8388609", "16777224,-16777224"})
    void zeroWidthClientFootprintDoesNotTurnGravityIntoInvalidMoves(int x, int z) {
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, new BlockStone(), x, FLOOR - 1, z);
        TestPlayer player = player(blocks);
        player.place(x, FLOOR, z);
        player.onGround = true;
        assertEquals(FLOOR, fall(player, 24));
        assertTrue(player.selfPositionPackets > 0);
        assertEquals(MovePlayerPacket.MODE_RESET, player.lastSendMode);
        assertEquals(FLOOR, player.lastCorrectionY);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));

        blocks.clear();
        player.step(x, FLOOR - 0.0784, z);
        assertEquals(FLOOR - 0.0784, player.y, 1.0E-4);
    }

    @ParameterizedTest
    @CsvSource({"1,1", "44,0.5", "85,1.5", "107,1.5"})
    void fallingWithZeroClientWidthStopsOnTheFirstSurface(int id, double height) {
        int x = 8388616;
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, new BlockStone(), x, FLOOR - 1, 0);
        int meta = id == Block.FENCE ? BlockFence.FLAG_CONNECTION_WEST : 0;
        if (id == Block.FENCE) put(blocks, new BlockFence(), x - 1, FLOOR + 1, 0);
        put(blocks, Block.get(id, meta), x, FLOOR + 1, 0);
        TestPlayer player = player(blocks);
        player.protocol = ProtocolInfo.v1_26_70;
        player.gameVersion = GameVersion.V1_26_70;
        player.place(x, FLOOR + 4, 0.5);
        player.onGround = false;
        player.step(x, FLOOR + 0.25, 0.5);
        assertEquals(FLOOR + 1 + height, player.y);
        assertTrue(player.onGround);
        assertEquals(MovePlayerPacket.MODE_RESET, player.lastSendMode);
        assertEquals(player.y, player.lastCorrectionY);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @Test
    void fallingAtTheCellBoundaryMissesAnUnconnectedFencePost() {
        int x = 8388616;
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, new BlockFence(), x, FLOOR + 1, 0);
        TestPlayer player = player(blocks);
        player.protocol = ProtocolInfo.v1_26_70;
        player.gameVersion = GameVersion.V1_26_70;
        player.place(x, FLOOR + 4, 0.5);
        player.onGround = false;
        player.step(x, FLOOR + 0.25, 0.5);
        assertEquals(FLOOR + 0.25, player.y);
        assertFalse(player.onGround);
        assertEquals(0, player.selfPositionPackets);
    }

    @ParameterizedTest
    @CsvSource({"8388608,0", "8388609,0.5"})
    void aRealFootprintOrOversizedStrideKeepsTheFloorCheck(int x, double dz) {
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, new BlockStone(), x, FLOOR - 1, 0);
        TestPlayer player = player(blocks);
        player.place(x, FLOOR, 0);
        player.onGround = true;
        player.step(x, FLOOR - 1, dz);
        player.step(x, FLOOR - 4, dz);
        assertEquals(FLOOR, player.y);
        Mockito.verify(player.getServer().getPluginManager()).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"8388616,0", "-8388616,0", "0,8388616", "0,-8388616"})
    void aCollapsedFootprintCanWalkAlongTheOtherAxis(int x, int z) {
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, new BlockStone(), x, FLOOR - 1, z);
        put(blocks, new BlockStone(), x == 0 ? 1 : x, FLOOR - 1, z == 0 ? 1 : z);
        TestPlayer player = player(blocks);
        player.place(x, FLOOR, z);
        for (int step = 1; step <= 8; step++) {
            double nextX = x == 0 ? step * 0.2 : x;
            double nextZ = z == 0 ? step * 0.2 : z;
            player.packetStep(nextX, FLOOR - 0.0784, nextZ);
            assertEquals(nextX, player.x, 1.0E-5);
            assertEquals(nextZ, player.z, 1.0E-5);
            assertEquals(FLOOR, player.y, 1.0E-5);
            assertTrue(player.onGround);
        }
        assertEquals(0, player.selfPositionPackets);
        player.packetStep(x == 0 ? 1.8 : x, FLOOR - 0.77, z == 0 ? 1.8 : z);
        assertEquals(FLOOR, player.y, 1.0E-5);
        assertEquals(1, player.selfPositionPackets);
        assertEquals(MovePlayerPacket.MODE_RESET, player.lastSendMode);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @Test
    void aCollapsedFootprintAllowsOneRoundedStrideOnTheOtherAxis() {
        int x = 4194312;
        int z = 8388616;
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, new BlockStone(), x, FLOOR - 1, z);
        TestPlayer player = player(blocks);
        player.place(x, FLOOR, z);
        player.packetStep(x + 0.5, FLOOR - 0.0784, z);
        assertEquals(x + 0.5, player.x);
        assertEquals(FLOOR, player.y, 1.0E-5);
        assertTrue(player.onGround);
        assertEquals(0, player.selfPositionPackets);
    }

    @Test
    void aCollapsedFootprintDoesNotCarrySupportPastALedge() {
        int x = 8388616;
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, new BlockStone(), x, FLOOR - 1, 0);
        TestPlayer player = player(blocks);
        player.place(x, FLOOR, 1.25);
        player.packetStep(x, FLOOR - 0.0784, 1.45);
        assertEquals(FLOOR - 0.0784, player.y, 1.0E-4);
        assertFalse(player.onGround);
        assertEquals(0, player.selfPositionPackets);
    }

    @ParameterizedTest
    @CsvSource({"true,0", "true,0.0784", "false,0", "false,0.0784"})
    void aCollapsedFootprintStopsAtTheWallInsteadOfEnteringIt(boolean alongX, double drop) {
        int far = 8388616;
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, new BlockStone(), alongX ? 0 : far, FLOOR - 1, alongX ? far : 0);
        put(blocks, new BlockStone(), alongX ? 1 : far, FLOOR, alongX ? far : 1);
        TestPlayer player = player(blocks);
        player.place(alongX ? 0.65 : far, FLOOR, alongX ? far : 0.65);
        for (int i = 0; i < 10; i++) {
            player.packetStep(alongX ? 0.85 : far, FLOOR - drop, alongX ? far : 0.85);
            assertEquals(0.7, alongX ? player.x : player.z, 1.0E-5);
            assertEquals(FLOOR, player.y, 1.0E-5);
            assertTrue(player.onGround);
        }
        assertEquals(MovePlayerPacket.MODE_RESET, player.lastSendMode);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aCollapsedClientBoxAlongAWallStillNeedsRealFloorSupport(boolean floor) {
        int face = -262144;
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, new BlockStone(), 1, FLOOR, face - 1);
        put(blocks, new BlockStone(), 0, FLOOR - 1, face);
        if (floor) put(blocks, new BlockStone(), 1, FLOOR - 1, face);
        TestPlayer player = player(blocks);
        float contact = (float) (face + 0.3);
        player.place(1.25, FLOOR, contact);
        player.onGround = true;
        player.packetStep(1.5, FLOOR - 0.0784, face);
        assertEquals(1.5, player.x);
        assertEquals(contact, player.z);
        assertEquals(floor ? FLOOR : FLOOR - 0.0784, player.y, 0.0001);
        assertEquals(floor ? 1 : 0, player.selfPositionPackets);
        assertNull(player.forceMovement);
        if (floor) {
            assertEquals(MovePlayerPacket.MODE_RESET, player.lastSendMode);
            assertEquals(FLOOR, player.lastCorrectionY, 0.0001);
            player.packetStep(1.75, FLOOR, contact);
            assertEquals(1.75, player.x);
            assertEquals(1, player.selfPositionPackets);
        }
    }

    @Test
    void aBatchCanApproachAndSlideAlongTheSameWall() {
        int face = 1048576;
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, new BlockStone(), 1, FLOOR, face);
        TestPlayer player = player(blocks);
        player.place(0.5, FLOOR, face - 1);
        for (int i = 1; i <= 4; i++) {
            PlayerAuthInputPacket input = new PlayerAuthInputPacket();
            input.setTick(i);
            input.setPosition(new Vector3f(0.5f + i * 0.1875f, FLOOR + 1.62f, face - 1 + i * 0.25f));
            player.handleDataPacket(input);
        }
        player.handleMovement(player.newPosition, 1);
        assertEquals(1.25, player.x);
        assertEquals((float) (face - 0.3), player.z);
        assertEquals(0, player.selfPositionPackets);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aSingleFloatStepCanExceedTheSprintBudget(boolean alongX) {
        TestPlayer player = player(new HashMap<>());
        int x = alongX ? 4194400 : 0;
        int z = alongX ? 0 : -4194400;
        double dx = alongX ? 0.5 : 0.125;
        double dz = alongX ? 0.125 : -0.5;
        player.place(x, FLOOR, z);
        for (int i = 1; i <= 40; i++) {
            player.packetStep(x + dx * i, FLOOR, z + dz * i);
            assertEquals(x + dx * i, player.x);
            assertEquals(z + dz * i, player.z);
        }
        assertEquals(0, player.selfPositionPackets);
    }

    @ParameterizedTest
    @CsvSource({"0, 0.5, 0", "2097252, 0.5, 0", "4194400, 1, 0", "4194400, 0, 0.5", "4194400, 0.5, 0.5"})
    void coarseCoordinatesDoNotExemptOtherTravel(int x, double dx, double dz) {
        TestPlayer player = player(new HashMap<>());
        player.receiptIntervalMillis = 50;
        player.place(x, FLOOR, 0);
        for (int i = 1; i <= 40 && player.forceMovement == null; i++) {
            player.packetStep(x + dx * i, FLOOR, dz * i);
        }
        assertNotNull(player.forceMovement);
        assertEquals(1, player.selfPositionPackets);
    }

    @ParameterizedTest
    @CsvSource({"V1_1_0,1,false", "V1_1_0,50,false", "V1_1_0,100,true",
            "V1_26_70,1,false", "V1_26_70,50,false", "V1_26_70,100,true"})
    void receiptTimeOnlyCoversTheActualIntervalBetweenInputs(GameVersion version, int millis, boolean allowed) {
        TestPlayer player = player(new HashMap<>());
        player.gameVersion = version;
        player.protocol = version.getProtocol();
        player.receiptIntervalMillis = millis;
        player.place(0, FLOOR, 0);
        for (int i = 1; i <= 40 && player.forceMovement == null; i++) player.packetStep(i * 0.5, FLOOR, 0);
        assertEquals(allowed, player.forceMovement == null);
        assertEquals(allowed ? 0 : 1, player.selfPositionPackets);
        if (allowed) assertEquals(20, player.x);
    }

    /** Free fall from rest. Model a client obeying each server correction before falling again. */
    private static double fall(TestPlayer player, int ticks) {
        double y = player.y;
        double velocity = 0;
        double lowest = player.y;
        for (int i = 0; i < ticks; i++) {
            velocity = (velocity - 0.08) * 0.98;
            y += velocity;
            int corrections = player.selfPositionPackets;
            player.step(player.x, y, player.z);
            lowest = Math.min(lowest, player.y);
            if (player.selfPositionPackets > corrections) {
                y = player.lastCorrectionY;
                velocity = 0;
            }
        }
        return lowest;
    }

    static Map<String, Block> ground(int thickness) {
        Map<String, Block> blocks = new HashMap<>();
        for (int x = -1; x <= 3; x++) {
            for (int z = -1; z <= 1; z++) {
                for (int depth = 1; depth <= thickness; depth++) {
                    put(blocks, new BlockStone(), x, FLOOR - depth, z);
                }
            }
        }
        return blocks;
    }

    private static void put(Map<String, Block> blocks, Block block, int x, int y, int z) {
        block.setComponents(x, y, z);
        blocks.put(x + ":" + y + ":" + z, block);
    }

    private static void mockLoadedChunks(Level level, Map<String, Block> blocks) {
        // 按列复用区块，避免反复构建模拟对象拉长实测收包间隔。方块数据仍从当前地图读取。
        // Reuse chunk mocks by column so their construction does not inflate packet intervals. Read current blocks on each query.
        Map<Long, BaseFullChunk> loaded = new HashMap<>();
        Mockito.when(level.getChunkIfLoaded(Mockito.anyInt(), Mockito.anyInt())).thenAnswer(invocation -> {
            int cx = invocation.getArgument(0);
            int cz = invocation.getArgument(1);
            long key = Level.chunkHash(cx, cz);
            BaseFullChunk cached = loaded.get(key);
            if (cached != null) return cached;
            BaseFullChunk chunk = Mockito.mock(BaseFullChunk.class);
            Mockito.when(chunk.getX()).thenReturn(cx);
            Mockito.when(chunk.getZ()).thenReturn(cz);
            Mockito.when(chunk.isGenerated()).thenReturn(true);
            Mockito.when(chunk.getBlockId(Mockito.anyInt(), Mockito.anyInt(), Mockito.anyInt(), Mockito.eq(0)))
                    .thenAnswer(cell -> blocks.getOrDefault((cx * 16 + (int) cell.getArgument(0)) + ":"
                            + cell.getArgument(1) + ":" + (cz * 16 + (int) cell.getArgument(2)), new BlockAir()).getId());
            loaded.put(key, chunk);
            return chunk;
        });
    }

    static TestPlayer player(Map<String, Block> blocks) {
        MockServer.reset();
        TICK[0] = 1000;
        Level level = Mockito.mock(Level.class);
        Mockito.when(level.getMinBlockY()).thenReturn(-64);
        Mockito.when(level.getMaxBlockY()).thenReturn(319);
        Mockito.when(level.getVibrationManager())
                .thenReturn(Mockito.mock(cn.nukkit.level.vibration.VibrationManager.class));
        mockLoadedChunks(level, blocks);
        Mockito.when(level.getBlock(Mockito.any(FullChunk.class), Mockito.anyInt(), Mockito.anyInt(),
                Mockito.anyInt(), Mockito.eq(0), Mockito.eq(false))).thenAnswer(invocation -> {
            Block block = blocks.getOrDefault(invocation.getArgument(1) + ":" + invocation.getArgument(2)
                    + ":" + invocation.getArgument(3), new BlockAir());
            block.level = level;
            return block;
        });
        Mockito.when(level.getBlock(Mockito.anyInt(), Mockito.anyInt(), Mockito.anyInt(), Mockito.eq(0)))
                .thenAnswer(invocation -> {
                    Block block = blocks.getOrDefault(invocation.getArgument(0) + ":" + invocation.getArgument(1)
                            + ":" + invocation.getArgument(2), new BlockAir());
                    block.level = level;
                    return block;
                });
        Mockito.when(level.hasCollision(Mockito.any(), Mockito.any(), Mockito.eq(false))).thenCallRealMethod();
        Mockito.when(level.getBlock(Mockito.anyInt(), Mockito.anyInt(), Mockito.anyInt(), Mockito.eq(false)))
                .thenAnswer(i -> level.getBlock((int) i.getArgument(0), i.getArgument(1), i.getArgument(2), 0));

        BaseFullChunk chunk = (BaseFullChunk) level.getChunkIfLoaded(0, 0);
        Server server = MockServer.get();
        Mockito.when(server.getDefaultLevel()).thenReturn(level);
        Mockito.when(server.getViewDistance()).thenReturn(1);
        Mockito.when(server.getAllowFlight()).thenReturn(false);
        Mockito.when(server.getTick()).thenAnswer(invocation -> TICK[0]);
        Mockito.when(level.getChunk(0, 0, false)).thenReturn(chunk);
        Mockito.when(server.getPluginManager()).thenReturn(Mockito.mock(PluginManager.class));
        server.serverAuthoritativeMovementMode = 1;

        SourceInterface source = Mockito.mock(SourceInterface.class);
        Mockito.when(source.getSession(Mockito.any(InetSocketAddress.class)))
                .thenReturn(Mockito.mock(NetworkPlayerSession.class));
        TestPlayer player = new TestPlayer(source);
        player.level = level;
        player.chunk = chunk;
        player.spawned = true;
        player.loggedIn = true;
        player.loginVerified = true;
        player.protocol = ProtocolInfo.v1_21_70;
        player.gamemode = Player.SURVIVAL;
        player.setCheckMovement(true);
        player.lastTeleportTick = -1000;
        player.markAlive();
        player.temporalVector = new Vector3();
        player.adventureSettings = new AdventureSettings(player);
        player.boundingBox = new SimpleAxisAlignedBB(0.2, FLOOR, 0.2, 0.8, FLOOR + 1.8, 0.8);
        player.x = 0.5;
        player.y = FLOOR;
        player.z = 0.5;
        player.lastX = player.x;
        player.lastY = player.y;
        player.lastZ = player.z;
        player.firstMove = false;
        return player;
    }

    static final class TestPlayer extends Player {
        int lastSendMode = -1;
        int selfPositionPackets;
        int abilityPackets;
        int motionPackets;
        boolean cancelMotionPacket;
        private double lastCorrectionY = Double.NaN;
        private boolean fallGrounded;
        private boolean inWater;
        private Vector3 lastQueued;
        private int inputTick;
        int receiptIntervalMillis;

        @Override
        long movementTimeNanos() {
            return receiptIntervalMillis == 0 ? super.movementTimeNanos() : TICK[0] * receiptIntervalMillis * 1_000_000L;
        }

        private TestPlayer(SourceInterface source) {
            super(source, 1L, new InetSocketAddress("127.0.0.1", 19132));
        }

        private void markAlive() {
            this.health = 20;
        }

        private void enableFood() {
            Mockito.when(server.getDifficulty()).thenReturn(2);
            Mockito.when(level.getGameRules()).thenReturn(GameRules.getDefault());
            inventory = new PlayerInventory(this);
            foodData = new PlayerFood(this, 20, 0);
            lastUpdate = TICK[0];
            onGround = true;
            protocol = ProtocolInfo.v1_26_70;
            gameVersion = GameVersion.byProtocol(protocol, false);
        }

        PlayerAuthInputPacket movementPacket(double x, double y, double z) {
            var packet = new PlayerAuthInputPacket();
            packet.protocol = protocol;
            packet.gameVersion = gameVersion;
            packet.setTick(++inputTick);
            packet.setPosition(new Vector3f((float) x, (float) (y + getBaseOffset()), (float) z));
            return packet;
        }

        void input(double x, double y, AuthInputAction action) {
            var packet = movementPacket(x, y, 0.5);
            if (action != null) packet.getInputData().add(action);
            handleDataPacket(packet);
        }

        private void foodStep(double distance, double height, AuthInputAction jump) {
            input(0.5 + distance, FLOOR + height, jump);
            onUpdate(++TICK[0]);
        }

        @Override
        protected void checkNearEntities() {
        }

        @Override
        public boolean entityBaseTick(int tickDiff) {
            return true;
        }

        void place(double x, double y, double z) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.lastX = x;
            this.lastY = y;
            this.lastZ = z;
            this.boundingBox.setBounds(x - 0.3, y, z - 0.3, x + 0.3, y + this.getHeight(), z + 0.3);
        }

        private void step(double x, double y, double z) {
            TICK[0]++;
            this.handleMovement(new Vector3(x, y, z), 1);
        }

        private void packetStep(double x, double y, double z) {
            packetStep(x, y, z, false);
        }

        private void packetStep(double x, double y, double z, boolean acknowledgeTeleport) {
            TICK[0]++;
            newPosition = null;
            if (isMovementServerAuthoritative()) {
                PlayerAuthInputPacket packet = new PlayerAuthInputPacket();
                packet.setTick(++inputTick);
                packet.setPosition(new Vector3f((float) x, (float) (y + getBaseOffset()), (float) z));
                if (acknowledgeTeleport) packet.getInputData().add(AuthInputAction.HANDLE_TELEPORT);
                handleDataPacket(packet);
            } else {
                MovePlayerPacket packet = new MovePlayerPacket();
                packet.x = (float) x;
                packet.y = (float) (y + getBaseOffset());
                packet.z = (float) z;
                handleDataPacket(packet);
            }
            lastQueued = newPosition;
            if (lastQueued != null) handleMovement(lastQueued, 1);
            newPosition = null;
        }

        @Override
        public boolean isInsideOfWater() {
            return inWater;
        }

        @Override
        public boolean dataPacket(DataPacket packet) {
            if (packet instanceof AdventureSettingsPacket || packet instanceof UpdateAbilitiesPacket) abilityPackets++;
            if (packet instanceof SetEntityMotionPacket) {
                motionPackets++;
                return !cancelMotionPacket;
            }
            return true;
        }

        @Override
        public void sendPosition(double x, double y, double z, double yaw, double pitch, double headYaw,
                                 int mode, java.util.Collection<Player> targets) {
            if (targets == null || targets.contains(this)) {
                this.lastSendMode = mode;
                this.selfPositionPackets++;
            }
        }

        @Override
        public void sendPosition(Vector3 pos, double yaw, double pitch, double headYaw, int mode, Player[] targets) {
            if (targets == null || java.util.Arrays.asList(targets).contains(this)) {
                this.lastSendMode = mode;
                this.selfPositionPackets++;
                this.lastCorrectionY = pos.y;
            }
            if (targets == null) super.sendPosition(pos, yaw, pitch, headYaw, mode, null);
        }

        @Override
        protected void checkChunks() {
        }

        @Override
        protected void broadcastMovement() {
        }

        @Override
        protected void updateFallState(boolean onGround) {
            this.fallGrounded = onGround;
        }

        @Override
        public void checkSwimmingState() {
        }

        @Override
        public void spawnToAll() {
        }
    }
}
