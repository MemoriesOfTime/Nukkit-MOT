package cn.nukkit;

import cn.nukkit.block.*;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityEndGateway;
import cn.nukkit.blockentity.BlockEntityMovingBlock;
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
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.math.Vector3f;
import cn.nukkit.nbt.tag.CompoundTag;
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
import org.junit.jupiter.params.provider.*;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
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

    @ParameterizedTest
    @EnumSource(BlockFace.class)
    void delayedInputRetainsBothHalfStepsInEveryPistonDirection(BlockFace direction) {
        TestPlayer player = player(ground(1));
        Vector3 origin = new Vector3(1.5, FLOOR + 3, 0.5);
        player.place(origin.x, origin.y, origin.z);
        BlockEntityPistonArm piston = Mockito.mock(BlockEntityPistonArm.class);
        for (int step = 1; step <= 2; step++) {
            piston.lastProgress = piston.progress;
            piston.progress = 0.5f * step;
            player.onPushByPiston(piston, direction);
            Vector3 expected = origin.add(direction.getUnitVector().multiply(piston.progress));
            assertEquals(0, player.distanceSquared(expected), 1.0E-8);
            player.step(origin.x, origin.y, origin.z);
            assertEquals(0, player.distanceSquared(expected), 1.0E-8);
        }
        assertEquals(0, player.selfPositionPackets);
    }

    @ParameterizedTest
    @CsvSource({"1, 1.8, 0", "1, 1.85, 1", "2, 1.8, 1", "1, -0.8, 0", "1, -0.85, 1", "2, -0.8, 1"})
    void onlyTheMovingFaceCanEjectARiderBeforeTheFirstPush(int state, double distance, int corrections) {
        Map<String, Block> blocks = ground(1);
        TestPlayer player = player(blocks);
        player.gameVersion = GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
        Vector3 source = new Vector3(1, FLOOR, 0);
        BlockEntityPistonArm arm = Mockito.mock(BlockEntityPistonArm.class);
        arm.facing = BlockFace.EAST;
        arm.state = state;
        arm.extending = true;
        arm.attachedBlocks = List.of(source.asBlockVector3());
        BlockEntityMovingBlock moving = Mockito.mock(BlockEntityMovingBlock.class);
        Mockito.when(moving.getMovingBounds(player.getBlockView()))
                .thenReturn(new SimpleAxisAlignedBB(source, source.add(1, 0.5, 1)));
        Mockito.when(player.level.getBlockEntityIfLoaded(source.west())).thenReturn(arm);
        Mockito.when(player.level.getBlockEntityIfLoaded(source.east())).thenReturn(moving);

        put(blocks, new BlockPiston(4), 0, FLOOR, 0);
        put(blocks, new BlockSlabStone(), 1, FLOOR, 0);
        player.place(1.49, FLOOR + 0.5, 0.5);
        player.onGround = true;
        player.step(1.5, FLOOR + 0.5, 0.5);
        put(blocks, new BlockPistonHead(4), 1, FLOOR, 0);
        put(blocks, new BlockPistonExtension(), 2, FLOOR, 0);
        player.step(1.5 + distance, FLOOR + (distance > 0 ? 0.9216 : 0.5), 0.5);

        assertEquals(corrections, player.selfPositionPackets);
        assertEquals(corrections == 0 && distance > 0 ? 3.3 : 1.5, player.x, 1e-5);
    }

    private static TestPlayer startPistonWithRider(Block block, double foot, boolean pulling) {
        block.setComponents(pulling ? 130 : 127, 4, 128);
        return startPositionedPiston(block, foot, pulling);
    }

    private static TestPlayer startPositionedPiston(Block block, double foot, boolean pulling) {
        Map<String, Block> blocks = new HashMap<>();
        TestPlayer player = player(blocks);
        player.receiptIntervalMillis = 50;
        player.gameVersion = GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
        player.getServer().serverAuthoritativeMovementMode = 2;
        int x = block.getFloorX();
        int z = block.getFloorZ();
        put(blocks, pulling ? new BlockPistonSticky(4) : new BlockPiston(5), pulling ? x - 2 : x + 1, 4, z);
        put(blocks, block, x, 4, z);
        installWestwardMove(player, block, pulling);
        player.place(x + 0.51, foot, z + 0.5);
        player.onGround = true;
        player.step(x + 0.5, foot, z + 0.5);
        assertEquals(x + 0.5, player.x);
        put(blocks, pulling ? new BlockAir() : new BlockPistonHead(5), x, 4, z);
        put(blocks, new BlockPistonExtension(), x - 1, 4, z);
        return player;
    }

    private static void installWestwardMove(TestPlayer player, Block block, boolean pulling) {
        Vector3 source = new Vector3(block.x, block.y, block.z);
        Vector3 base = source.add(pulling ? -2 : 1, 0, 0);
        BlockEntityPistonArm arm = Mockito.mock(BlockEntityPistonArm.class);
        arm.facing = pulling ? BlockFace.EAST : BlockFace.WEST;
        arm.state = pulling ? 3 : 1;
        arm.extending = !pulling;
        arm.sticky = pulling;
        arm.progress = pulling ? 1 : 0;
        arm.lastProgress = pulling ? 1.5f : -0.5f;
        arm.attachedBlocks = List.of(source.asBlockVector3());
        LevelProvider provider = Mockito.mock(LevelProvider.class);
        Mockito.when(player.chunk.getProvider()).thenReturn(provider);
        Mockito.when(provider.getLevel()).thenReturn(player.level);
        Mockito.when(player.level.getServer()).thenReturn(player.getServer());
        CompoundTag tag = BlockEntity.getDefaultCompound(source.west(), BlockEntity.MOVING_BLOCK)
                .putInt("pistonPosX", base.getFloorX()).putInt("pistonPosY", base.getFloorY())
                .putInt("pistonPosZ", base.getFloorZ())
                .putBoolean("expanding", !pulling)
                .putCompound("movingBlock", new CompoundTag().putInt("id", block.getId()).putInt("meta", block.getDamage()));
        BlockEntityMovingBlock moving = new BlockEntityMovingBlock(player.chunk, tag);
        Mockito.when(player.level.getBlockEntityIfLoaded(base)).thenReturn(arm);
        Mockito.when(player.level.getBlockEntityIfLoaded(source.west())).thenReturn(moving);
    }

    @ParameterizedTest
    @CsvSource({"16384,V1_1_0,4.766378", "-65537,V1_21_130_NETEASE,4.766378", "131072,V1_26_70,4.766378",
            "1048576,V1_26_70,4.766378", "4194304,V1_26_70,4.766378", "8388609,V1_26_70,4.766378",
            "-8388609,V1_1_0,4.766378", "-257,V1_26_70,4.00001"})
    void aPostPullRoundsBothContactPointsToTheWireCoordinates(int base, GameVersion version, double y) {
        Map<String, Block> blocks = new HashMap<>();
        TestPlayer player = player(blocks);
        player.gameVersion = version;
        player.protocol = version.getProtocol();
        player.getServer().serverAuthoritativeMovementMode = 2;
        put(blocks, new BlockPistonSticky(4), base, 4, base);
        put(blocks, new BlockPistonExtension(), base + 1, 4, base);
        BlockFence fence = new BlockFence();
        fence.setComponents(base + 2, 4, base);
        installWestwardMove(player, fence, true);
        float start = (float) (base + (version == GameVersion.V1_26_70 ? 2 : 1.7));
        float z = (float) (base + 0.5);
        float end = (float) (base + (version == GameVersion.V1_26_70 ? 1.075 : 0.7));
        player.place(start, 5.00001, z);
        player.onGround = true;
        player.packetStep(end, y, z);

        assertEquals(start, player.x);
        assertEquals(5.00001, player.y, 1.0E-5);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"85,4.92161,contact", "85,4.766378,contact", "139,4.766378,contact",
            "85,4.766378,idle", "85,4.766378,detached", "85,4.766378,reverse", "85,4.7,drop",
            "85,4.766378,side", "85,4.766378,past", "85,4.766378,hidden", "1,4.766378,solid",
            "85,4.766378,distant", "85,4.766378,corner", "85,4.766378,wrongEdge", "85,4.766378,late",
            "85,4.766378,masked", "85,4.766378,maskedBase",
            "139,4.5358505,contact", "85,4.2315335,contact", "85,4.00001,contact", "139,4.45747,drop"})
    void fallingInsideTheBaseBeforeTheFirstPullHoldsOnlyThePostContact(int id, double y, String mode) {
        TestPlayer player = startPistonWithRider(Block.get(id), id == 1 ? 5.00001 : 5.50001, true);
        BlockEntityPistonArm arm = (BlockEntityPistonArm) player.level.getBlockEntityIfLoaded(new Vector3(128, 4, 128));
        double x = id == 139 ? 129.9 : mode.equals("distant") ? 131 : 130;
        double z = mode.equals("corner") ? 128.99 : 128.5;
        player.place(x, 5.00001, z);
        player.onGround = true;
        if (mode.equals("idle")) arm.state = 0;
        if (mode.equals("late")) arm.progress = 0.5f;
        if (mode.equals("detached")) arm.attachedBlocks = List.of();
        if (mode.equals("reverse")) arm.facing = BlockFace.WEST;
        if (mode.equals("hidden")) put(player.blocks, new BlockAir(), 129, 4, 128);
        if (mode.startsWith("masked")) {
            player.usedChunks.put(Level.chunkHash(8, 8), true);
            int hidden = mode.equals("maskedBase") ? 128 : 129;
            int visible = mode.equals("maskedBase") ? Block.STONE : Block.AIR;
            player.getBlockView().retainUntilSent(Block.get(visible, 0, player.level, hidden, 4, 128), null);
        }
        double target = id == 139 ? 128.95 : mode.equals("wrongEdge") ? 129.1 : 129.075;
        player.step(mode.equals("past") ? 128.2 : target, y, mode.equals("side") ? 128.6 : z);

        assertEquals(x, player.x, 1.0E-5);
        assertEquals(5.00001, player.y, 1.0E-5);
        assertEquals(z, player.z, 1.0E-5);
        boolean contact = mode.equals("contact");
        assertEquals(contact ? 0 : 1, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.times(contact ? 0 : 1))
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @Test
    void aPullCannotHoldThePlayerAgainstABaseStillVisibleAsAir() {
        TestPlayer player = startPistonWithRider(new BlockFence(), 5.50001, true);
        player.place(130, 5.00001, 128.5);
        player.onGround = true;
        player.usedChunks.put(Level.chunkHash(8, 8), true);
        player.getBlockView().retainUntilSent(Block.get(Block.AIR, 0, player.level, 128, 4, 128), null);
        player.step(129.075, 4.766378, 128.5);

        assertEquals(129.075, player.x, 1.0E-5);
        assertEquals(4.766378, player.y, 1.0E-5);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"1,V1_26_70,false", "85,V1_26_70,false", "139,V1_26_70,false",
            "85,V1_1_0,true", "139,V1_1_0,true", "85,V1_21_130_NETEASE,true", "139,V1_21_130_NETEASE,false"})
    void firstFallWaitsOnlyForAPostRetractingUnderThePlayer(int id, GameVersion version, boolean connected) {
        TestPlayer player = startPistonWithRider(Block.get(id), id == 1 ? 5.00001 : 5.50001, true);
        player.gameVersion = version;
        player.protocol = version.getProtocol();
        double start = connected ? 129.7 : id == 139 ? 129.9 : 130;
        player.place(start, 5.00001, 128.5);
        player.onGround = true;
        player.packetStep(start, 4.92161, 128.5);

        assertEquals(id == 1 ? 4.92161 : 5.00001, player.y, 1.0E-5);
        if (id == 1) return;
        double end = connected ? 128.7 : id == 139 ? 128.95 : 129.075;
        player.packetStep(end, 4.766378, 128.5);
        assertEquals(start, player.x, 1.0E-5);
        assertEquals(5.00001, player.y, 1.0E-5);
        BlockEntityPistonArm arm = (BlockEntityPistonArm) player.level.getBlockEntityIfLoaded(new Vector3(128, 4, 128));
        arm.lastProgress = 1;
        arm.progress = 0.5f;
        player.onPushByPiston(arm, BlockFace.WEST);
        arm.lastProgress = 0.5f;
        arm.progress = 0;
        player.onPushByPiston(arm, BlockFace.WEST);
        put(player.blocks, Block.get(id), 129, 4, 128);
        player.packetStep(end, 5.00001, 128.5);
        assertEquals(end, player.x, 1.0E-5);
        assertEquals(5.00001, player.y, 1.0E-5);
        assertTrue(player.onGround);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"0.5,edge,true", "1,edge,true", "0.5,beyond,false", "0.5,stationary,false",
            "1,detached,false", "0.5,wall,false", "1,native,false", "1,skip,false", "1.5,edge,false"})
    void aBatchedPistonPushRequiresTwoMatchingFramesOnTheVisibleTop(float progress, String scene, boolean allowed) {
        TestPlayer player = startPistonWithRider(Block.get(Block.POPLAR_TRAPDOOR), 5.00001, false);
        if (!scene.equals("native")) {
            player.gameVersion = GameVersion.V1_21_130_NETEASE;
            player.protocol = player.gameVersion.getProtocol();
        }
        player.onGround = true;
        player.receiptIntervalMillis = 50;
        BlockEntityPistonArm arm = (BlockEntityPistonArm) player.level.getBlockEntityIfLoaded(new Vector3(128, 4, 128));
        arm.progress = progress;
        arm.lastProgress = progress - 0.5f;
        if (scene.equals("stationary")) arm.state = 2;
        if (scene.equals("detached")) arm.attachedBlocks = List.of();
        if (scene.equals("wall")) put(player.blocks, new BlockStone(), 125, 5, 128);

        float x = scene.equals("beyond") ? 125.65f : 125.7f;
        if (!scene.equals("skip")) player.handleDataPacket(player.movementPacket(126.5f, 4.92161f, 128.5f));
        player.handleDataPacket(player.movementPacket(x, 4.766378f, 128.5f));
        TICK[0]++;
        player.handleMovement(player.newPosition, 1);
        assertEquals(allowed ? x : 127.5, player.x, 0.0001);
        assertEquals(allowed ? 0 : 1, player.selfPositionPackets);
        if (allowed) {
            assertEquals(4.766378, player.y, 0.0001);
            Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                    .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
        }
    }

    @ParameterizedTest
    @CsvSource({"0.5,4.18251,true", "1,4.18251,true", "0.5,4.18751,false"})
    void batchedEjectionFromAMovingTrapdoorRequiresTheVisibleTop(float progress, double y, boolean allowed) {
        TestPlayer player = startPistonWithRider(Block.get(Block.TRAPDOOR), y, false);
        player.onGround = true;
        player.usedChunks.put(Level.chunkHash(7, 8), true);
        player.getBlockView().retainUntilSent(Block.get(Block.AIR, 0, player.level, 127, 4, 128), null);
        BlockEntityPistonArm arm = (BlockEntityPistonArm) player.level.getBlockEntityIfLoaded(new Vector3(128, 4, 128));
        arm.progress = progress;
        arm.lastProgress = progress - 0.5f;
        player.handleDataPacket(player.movementPacket(126.5, y - 0.0784, 128.5));
        player.handleDataPacket(player.movementPacket(125.7, y - 0.233632, 128.5));
        TICK[0]++;
        player.handleMovement(player.newPosition, 1);

        assertEquals(allowed ? 125.7 : 127.5, player.x, 1.0E-5);
        assertEquals(allowed ? y - 0.233632 : y, player.y, 1.0E-5);
        assertEquals(allowed ? 0 : 1, player.selfPositionPackets);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aPanelRiderCanFallSidewaysInTheSameInputBatch(boolean lands) {
        TestPlayer player = startPistonWithRider(Block.get(Block.POPLAR_TRAPDOOR), 4.18251, false);
        Mockito.when(player.level.getGameRules()).thenReturn(GameRules.getDefault());
        put(player.blocks, new BlockStone(), 127, 3, 129);
        BlockEntityPistonArm arm = (BlockEntityPistonArm) player.level.getBlockEntityIfLoaded(new Vector3(128, 4, 128));
        arm.lastProgress = 0;
        arm.progress = 0.5f;
        player.onPushByPiston(arm, BlockFace.WEST);
        player.step(127.5, 4.18251, 128.5);
        arm.lastProgress = 0.5f;
        arm.progress = 1;
        player.onPushByPiston(arm, BlockFace.WEST);
        player.lastUpdate = TICK[0];
        player.handleDataPacket(player.movementPacket(127.5, 4.18251, 129.3));
        player.handleDataPacket(player.movementPacket(127.5, 4.10411, 129.3));
        if (lands) player.handleDataPacket(player.movementPacket(127.5, 4.00001, 129.3));
        player.onUpdate(++TICK[0]);

        assertEquals(127.5, player.x);
        assertEquals(129.3f, player.z);
        assertEquals(lands ? 4.00001 : 4.10411, player.y, 1.0E-5);
        player.handleDataPacket(player.movementPacket(127.5, 4.00001, 129.3));
        player.onUpdate(++TICK[0]);
        assertPostLanding(player, 129.3f, 0);
    }

    @ParameterizedTest
    @CsvSource({"V1_26_70,clear", "V1_21_130_NETEASE,clear", "V1_1_0,clear", "V1_26_70,wall",
            "V1_26_70,ceiling", "V1_26_70,void", "V1_26_70,detached", "V1_26_70,reverse",
            "V1_26_70,drift", "V1_26_70,sink", "V1_26_70,hover"})
    void aPanelExitNeedsTheMovingHeadAndAClearLanding(GameVersion version, String scene) {
        TestPlayer player = startPistonWithRider(new BlockTrapdoor(), 4.18251, false);
        player.gameVersion = version;
        player.protocol = version.getProtocol();
        BlockEntityPistonArm arm = (BlockEntityPistonArm) player.level.getBlockEntityIfLoaded(new Vector3(128, 4, 128));
        if (scene.equals("detached")) arm.attachedBlocks = List.of();
        if (!scene.equals("void")) put(player.blocks, new BlockStone(), 127, 3, 129);
        if (scene.equals("wall")) put(player.blocks, new BlockStone(), 127, 4, 129);
        if (scene.equals("ceiling")) put(player.blocks, new BlockStone(), 127, 5, 129);
        for (float progress : new float[]{0.5f, 1}) {
            arm.lastProgress = arm.progress;
            arm.progress = progress;
            player.onPushByPiston(arm, BlockFace.WEST);
        }
        if (scene.equals("reverse")) arm.facing = BlockFace.EAST;
        double y = switch (scene) {
            case "sink" -> 3.82;
            case "hover" -> 4.14;
            default -> 4.00001;
        };
        player.step(127.5, y, scene.equals("drift") ? 129.36f : 129.3f);

        if (scene.equals("clear")) {
            assertEquals(127.5, player.x);
            assertPostLanding(player, 129.3f, 0);
        } else {
            assertEquals(126.5, player.x);
            assertEquals(128.5, player.z);
            assertEquals(4.18251, player.y, 1.0E-5);
        }
    }

    @Test
    void firstPistonStepDoesNotFlagARiderOnTheClientTrapdoorSurface() {
        TestPlayer player = startPistonWithRider(Block.get(Block.POPLAR_TRAPDOOR), 4.18251, false);
        player.step(128.300003, 4.18251, 128.5);

        assertEquals(127.5, player.x);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"0,0,free", "1,0,free", "2,0,free", "3,0,free", "2,1,free", "2,6,free",
            "2,0,detached", "2,0,ceiling", "2,0,side", "2,0,air", "2,0,off", "2,0,reverse",
            "2,0,masked", "2,0,stalled"})
    void pushedComposterCanEjectARiderOntoThePistonBase(int steps, int fill, String scene) {
        var bin = new BlockComposter(fill);
        double y = 4.00001 + bin.getInteriorFloorHeight();
        TestPlayer player = startPistonWithRider(bin, y, false);
        BlockEntityPistonArm arm = (BlockEntityPistonArm) player.level.getBlockEntityIfLoaded(new Vector3(128, 4, 128));
        for (int i = 0; i < steps; i++) {
            arm.lastProgress = arm.progress;
            arm.progress = Math.min(1, arm.progress + 0.5f);
            player.onPushByPiston(arm, BlockFace.WEST);
            // 首次推动和最后一条站立输入在同一刻，step 会推进下一刻。
            // The first push shares the last standing tick. The next step advances the tick.
            if (i + 1 < steps) TICK[0]++;
        }
        if (steps == 3) {
            arm.state = 2;
            arm.attachedBlocks = List.of();
            Mockito.when(player.level.getBlockEntityIfLoaded(new Vector3(126, 4, 128))).thenReturn(null);
            put(player.blocks, bin, 126, 4, 128);
        }
        assertEquals(Math.max(126.5, 127.5 - steps * 0.5), player.x, 0.0001);
        switch (scene) {
            case "detached" -> arm.attachedBlocks = List.of();
            case "ceiling" -> put(player.blocks, new BlockStone(), 127, 6, 128);
            case "off" -> arm.state = 2;
            case "reverse" -> arm.facing = BlockFace.EAST;
            case "stalled" -> arm.lastProgress = 1;
            case "masked" -> {
                player.usedChunks.put(Level.chunkHash(7, 8), true);
                Block air = Block.get(Block.AIR, 0, player.level, 126, 4, 128);
                player.getBlockView().retainUntilSent(air, null);
            }
        }
        player.step(128.550003, scene.equals("air") ? 5.05 : 5.00001, scene.equals("side") ? 128.65 : 128.5);
        if (!scene.equals("free")) {
            assertEquals(126.5, player.x, 1.0E-5);
            assertTrue(player.selfPositionPackets > 0);
            return;
        }
        assertEquals(128.550003, player.x, 1.0E-5);
        assertEquals(5.00001, player.y, 1.0E-5);
        assertTrue(player.onGround);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"0,0.0784,true", "1,0.0784,true", "2,0.0784,true", "7,0.0784,true",
            "1,0.04,false", "1,0.095,false", "1,-0.0784,false"})
    void aBackwardEjectionMayIncludeTheFirstGravityStep(int fill, double drop, boolean wait) {
        double foot = 4.00001 + Math.max(2, 2 * fill + 1) / 16d;
        TestPlayer player = startPistonWithRider(new BlockComposter(fill), foot, false);
        player.step(128.300003, foot - drop, 128.5);
        assertEquals(127.5, player.x);
        assertEquals(foot, player.y, 1.0E-6);
        assertEquals(wait ? 0 : 1, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.times(wait ? 0 : 1))
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"65537,front", "-131073,back", "1048576,corner", "-4194305,corner", "65537,past"})
    void pistonEjectionChecksTheRoundedLeadingAndSideFaces(int base, String exit) {
        BlockComposter bin = new BlockComposter(0);
        bin.setComponents(base - 1, 4, base);
        TestPlayer player = startPositionedPiston(bin, 4.12501, false);
        float x = (float) (base + (exit.equals("back") ? 0.3 : -2.3));
        float z = (float) (base + (exit.equals("corner") ? 1.3 : 0.5));
        if (exit.equals("past")) x = Math.nextDown(x);
        player.packetStep(x, 4.04661, z);

        boolean held = exit.equals("back") || exit.equals("past");
        assertEquals(held ? base - 0.5 : x, player.x);
        assertEquals(held ? base + 0.5 : z, player.z);
        assertEquals(held ? 4.12501 : 4.04661, player.y, 1.0E-5);
        assertEquals(exit.equals("past") ? 1 : 0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.times(exit.equals("past") ? 1 : 0))
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"131072,0", "-1048577,0", "4194304,0", "4194304,6"})
    void aRoundedCornerExitStillHasTwoClearLegsAfterTheFirstPull(int base, int fill) {
        BlockComposter bin = new BlockComposter(fill);
        bin.setComponents(base + 2, 4, base);
        TestPlayer player = startPositionedPiston(bin, 4.00001 + bin.getInteriorFloorHeight(), true);
        put(player.blocks, new BlockStone(), base, 3, base + 1);
        BlockEntityPistonArm arm = (BlockEntityPistonArm) player.level.getBlockEntityIfLoaded(new Vector3(base, 4, base));
        arm.lastProgress = 1;
        arm.progress = 0.5f;
        player.onPushByPiston(arm, BlockFace.WEST);
        double y = fill == 0 ? 4.04661 : 4.00001;
        player.packetStep(base + 0.7, y, base + 1.3);

        assertEquals((float) (base + 0.7), player.x);
        assertEquals((float) (base + 1.3), player.z);
        assertEquals(y, player.y, 1.0E-5);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {131072, -1048577, 4194304})
    void aBatchedEjectionTestsFootSupportBeforeRoundingTheEdge(int base) {
        Block door = Block.get(Block.POPLAR_TRAPDOOR);
        door.setComponents(base - 1, 4, base);
        TestPlayer player = startPositionedPiston(door, 5.00001, false);
        player.gameVersion = GameVersion.V1_21_130_NETEASE;
        player.protocol = player.gameVersion.getProtocol();
        player.onGround = true;
        BlockEntityPistonArm arm = (BlockEntityPistonArm) player.level.getBlockEntityIfLoaded(new Vector3(base, 4, base));
        arm.progress = 0.5f;
        arm.lastProgress = 0;
        player.handleDataPacket(player.movementPacket(base - 1.5, 4.92161, base + 0.5));
        player.handleDataPacket(player.movementPacket(base - 2.3, 4.766378, base + 0.5));
        TICK[0]++;
        player.handleMovement(player.newPosition, 1);

        assertEquals((float) (base - 2.3), player.x);
        assertEquals(4.766378, player.y, 1.0E-5);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"center,true", "edge,true", "air,true", "wall,false", "ceiling,false", "void,false",
            "detached,false", "late,false", "past,false", "side,false", "shaft,true", "plate,false", "shaftWall,false"})
    void theRestoredComposterOnlyAllowsAnExitOntoTheVisibleFloor(String scene, boolean lands) {
        TestPlayer player = startPistonWithRider(new BlockComposter(0), 4.12501, false);
        BlockEntityPistonArm arm = (BlockEntityPistonArm) player.level.getBlockEntityIfLoaded(new Vector3(128, 4, 128));
        if (scene.equals("detached")) arm.attachedBlocks = List.of();
        for (int i = 0; i < 2; i++) {
            arm.lastProgress = arm.progress;
            arm.progress += 0.5f;
            player.onPushByPiston(arm, BlockFace.WEST);
            if (i == 0) TICK[0]++;
        }
        assertEquals(126.5, player.x);
        arm.lastProgress = 1;
        player.packetStep(126, 4.04661, 128.5);
        player.onPushByPiston(arm, BlockFace.WEST);
        arm.state = 2;
        arm.attachedBlocks = List.of();
        put(player.blocks, new BlockComposter(0), 126, 4, 128);
        if (!scene.equals("void")) put(player.blocks, new BlockStone(), 125, 3, 128);
        if (scene.equals("ceiling")) put(player.blocks, new BlockStone(), 125, 5, 128);
        if (scene.equals("air") || scene.equals("wall")) {
            player.usedChunks.put(Level.chunkHash(7, 8), true);
            Block previous = Block.get(scene.equals("wall") ? Block.STONE : Block.AIR, 0, player.level, 125, 4, 128);
            player.getBlockView().retainUntilSent(previous, null);
            put(player.blocks, scene.equals("wall") ? new BlockAir() : new BlockStone(), 125, 4, 128);
        }
        if (scene.equals("late")) TICK[0] += 4;
        if (scene.equals("shaftWall")) put(player.blocks, new BlockStone(), 127, 4, 127);
        put(player.blocks, new BlockStone(), 127, 3, 128);
        double x = switch (scene) {
            case "edge" -> 125.7;
            case "past" -> 125.25;
            case "shaft", "shaftWall" -> 127.5625;
            case "plate" -> 127.25;
            default -> 125.5;
        };
        double z = x > 127 ? 128 : scene.equals("side") ? 128.625 : 128.5;
        player.packetStep(x, 4.00001, z);
        assertEquals(lands ? (float) x : 126.5, player.x);
        assertEquals(lands ? 4.00001 : 4.12501, player.y, 1.0E-5);
        assertEquals(lands ? z : 128.5, player.z);
        int rejected = lands || x > 127 ? 0 : 1;
        assertEquals(rejected, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.times(rejected))
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @Test
    void playerInsideTheComposterCannotBeEjectedIntoThePistonBase() {
        TestPlayer player = startPistonWithRider(new BlockComposter(1), 4.18751, false);
        player.step(128.300003, 4.18751, 128.5);
        assertEquals(127.5, player.x);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"0,0.8,0", "1,-0.8,0", "2,0,0", "6,0,0", "0,0.85,1", "1,0.75,1"})
    void composterEjectionRequiresContactWithBothMovingFaces(int fill, double lateral, int corrections) {
        double foot = 4.00001 + Math.max(2, 2 * fill + 1) / 16d;
        TestPlayer player = startPistonWithRider(new BlockComposter(fill), foot, false);
        player.step(125.699997, fill < 2 ? foot - 0.0784 : 4.92161, 128.5 + lateral);
        assertEquals(corrections, player.selfPositionPackets);
        assertEquals(corrections == 0 ? 125.699997 : 127.5, player.x, 1.0E-6);
        assertEquals(corrections == 0 ? 128.5 + lateral : 128.5, player.z, 1.0E-6);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.times(corrections))
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"128.699997,5.00001,0", "128.65,5.00001,1", "128.699997,4.90,1", "128.699997,5.015,1"})
    void pulledComposterCanEjectARiderOntoThePistonBase(double x, double y, int corrections) {
        TestPlayer player = startPistonWithRider(new BlockComposter(3), 4.43751, true);
        player.step(x, y, 128.5);
        assertEquals(corrections, player.selfPositionPackets);
        assertEquals(corrections == 0 ? x : 130.5, player.x, 1.0E-6);
        assertEquals(corrections == 0 ? y : 4.43751, player.y, 1.0E-6);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.times(corrections))
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @Test
    void firstFallCanStillOverlapTheFrontOfTheMovingComposter() {
        TestPlayer player = startPistonWithRider(new BlockComposter(0), 4.12501, false);
        player.step(125.85, 4.04661, 128.5);
        assertEquals(125.85, player.x, 1.0E-6);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @Test
    void pulledComposterCanEjectARiderAroundTheBase() {
        TestPlayer player = startPistonWithRider(new BlockComposter(0), 4.12501, true);
        player.step(128.699997, 4.04661, 129.300003);
        assertEquals(128.699997, player.x, 1.0E-6);
        assertEquals(129.300003, player.z, 1.0E-6);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    private static TestPlayer pullComposter(int steps) {
        TestPlayer player = startPistonWithRider(new BlockComposter(0), 4.12501, true);
        for (int x = 128; x <= 131; x++) {
            put(player.blocks, new BlockStone(), x, 3, 128);
            put(player.blocks, new BlockStone(), x, 3, 129);
        }
        BlockEntityPistonArm arm = (BlockEntityPistonArm) player.level.getBlockEntityIfLoaded(new Vector3(128, 4, 128));
        for (int i = 0; i < steps; i++) {
            arm.lastProgress = arm.progress;
            arm.progress = Math.max(0, arm.progress - 0.5f);
            player.onPushByPiston(arm, BlockFace.WEST);
            TICK[0]++;
        }
        if (steps == 3) {
            arm.state = 0;
            arm.attachedBlocks = List.of();
            Mockito.when(player.level.getBlockEntityIfLoaded(new Vector3(129, 4, 128))).thenReturn(null);
            put(player.blocks, new BlockComposter(0), 129, 4, 128);
        }
        return player;
    }

    @ParameterizedTest
    @CsvSource({"1,4.04661", "1,4.00001", "2,4.00001"})
    void delayedSideExitFromThePulledComposterClearsTheBase(int steps, double y) {
        TestPlayer player = pullComposter(steps);
        assertEquals(130.5 - steps * 0.5, player.x, 1.0E-5);
        player.step(128.699997, y, 129.300003);

        assertEquals(128.699997, player.x, 1.0E-6);
        assertEquals(y, player.y, 1.0E-6);
        assertEquals(129.300003, player.z, 1.0E-6);
        assertEquals(y < 4.001, player.onGround);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"128.699997,129.300003,false", "129.699997,129.300003,false", "130.5,129.300003,false",
            "131.300003,128.5,false", "128.699997,129.300003,true", "129.699997,129.300003,true",
            "130.5,129.300003,true", "131.300003,128.5,true"})
    void delayedExitAfterThePulledComposterReappearsStillChecksThePath(double x, double z, boolean wall) {
        TestPlayer player = pullComposter(3);
        if (wall) put(player.blocks, new BlockStone(), Math.max(129, (int) x), 5, (int) z);
        player.step(x, 4.00001, z);

        assertEquals(wall ? 129.5 : x, player.x, 1.0E-6);
        assertEquals(wall ? 4.12501 : 4.00001, player.y, 1.0E-6);
        assertEquals(wall ? 128.5 : z, player.z, 1.0E-6);
        if (!wall) assertTrue(player.onGround);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void delayedPistonExitChecksTheWallVisibleToThisPlayer(boolean visible) {
        TestPlayer player = pullComposter(3);
        player.usedChunks.put(Level.chunkHash(8, 8), true);
        Block previous = Block.get(visible ? Block.STONE : Block.AIR, 0, player.level, 129, 5, 129);
        player.getBlockView().retainUntilSent(previous, null);
        put(player.blocks, visible ? new BlockAir() : new BlockStone(), 129, 5, 129);
        player.step(128.699997, 4.00001, 129.300003);

        assertEquals(visible ? 129.5 : 128.699997, player.x, 1.0E-6);
        assertEquals(visible ? 128.5 : 129.300003, player.z, 1.0E-6);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @Test
    void oppositePistonExitsResyncWithoutCrossingTheBase() {
        TestPlayer player = startPistonWithRider(new BlockComposter(0), 4.12501, false);
        player.step(127.89375, 4.12501, 128.5);
        BlockEntityPistonArm arm = (BlockEntityPistonArm) player.level.getBlockEntityIfLoaded(new Vector3(128, 4, 128));
        arm.lastProgress = 0;
        arm.progress = 0.5f;
        player.onPushByPiston(arm, BlockFace.WEST);
        player.step(129.300003, 4.04661, 128.5);
        for (int i = 0; i < 3; i++) player.step(129.300003, 4.00001, 128.5);

        assertTrue(player.x < 128);
        assertEquals(1, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    private static TestPlayer retractBesidePlayer(int id, double height) {
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, new BlockStone(), 128, 3, 127);
        put(blocks, new BlockPistonSticky(3), 128, 4, 128);
        TestPlayer player = player(blocks);
        player.gameVersion = GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
        player.place(128.5, height, 127.699997);
        player.onGround = false;
        player.onPushByPiston(retractingArm(), BlockFace.SOUTH);
        put(blocks, Block.get(id), 128, 4, 127);
        return player;
    }

    private static BlockEntityPistonArm retractingArm() {
        BlockEntityPistonArm piston = Mockito.mock(BlockEntityPistonArm.class);
        piston.state = 3;
        piston.sticky = true;
        piston.facing = BlockFace.NORTH;
        return piston;
    }

    @ParameterizedTest
    @ValueSource(doubles = {127.05, 127.1, 127.2})
    void theFirstStepIntoARetractingPistonWaitsForTheClientToReachItsTop(double startZ) {
        TestPlayer player = retractBesidePlayer(Block.AIR, 4.92161);
        player.place(128.5, 4.92161, startZ);
        BlockEntityPistonArm arm = retractingArm();
        arm.lastProgress = 1;
        arm.progress = 0.5f;
        player.onPushByPiston(arm, BlockFace.SOUTH);
        player.onPushByPiston(arm, BlockFace.NORTH);

        player.step(128.5, 4.766378, 128.05);
        assertEquals(startZ, player.z, 0.0001);
        assertEquals(4.92161, player.y, 0.0001);
        assertEquals(0, player.selfPositionPackets);

        arm.lastProgress = 0.5f;
        arm.progress = 0;
        player.onPushByPiston(arm, BlockFace.SOUTH);
        player.step(128.5, 5.00001, 128.05);
        assertEquals(128.05, player.z, 0.0001);
        assertEquals(5.00001, player.y, 0.0001);
        assertTrue(player.onGround);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"4.766378,127.6,0", "4.766378,127.7,0", "4.766378,128.3,1", "4.92161,128.3,1",
            "4.766378,127.69,1", "4.766378,127.72,0",
            "4.92161,127.6,0", "4.92161,127.7,0", "4.92161,127.69,1", "4.92161,127.3,1"})
    void retractedWallSettlesAtTheBaseOrOnTheSameSideOfThePost(double height, double target, int resets) {
        TestPlayer player = retractBesidePlayer(Block.AIR, height);
        player.place(128.5, height, 127.1);
        BlockEntityPistonArm arm = retractingArm();
        arm.lastProgress = 0.5f;
        player.onPushByPiston(arm, BlockFace.SOUTH);
        player.step(128.5, 4.5358505, 128.05);
        arm.lastProgress = 0;
        player.onPushByPiston(arm, BlockFace.SOUTH);
        put(player.blocks, new BlockWall(), 128, 4, 127);
        player.step(128.5, 4.2315335, target);
        for (int i = 0; i < 3; i++) player.step(128.5, 4.00001, target);

        // 128 处的浮点间距翻倍，轻微越界应精确停在底座侧面。
        // Float spacing doubles at 128. A small overshoot must stop exactly at the base face.
        assertEquals(resets == 0 ? Math.min(target, 127.7) : 127.6, player.z, 0.0001);
        assertEquals(4.00001, player.y, 0.0001);
        assertTrue(player.onGround);
        assertEquals(resets, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"repeated", "wall", "noPush"})
    void aPistonStepCannotEnterTheBaseOrAWallOnTop(String route) {
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, new BlockPistonSticky(3), 128, 4, 128);
        if (route.equals("wall")) put(blocks, new BlockStone(), 128, 5, 128);
        TestPlayer player = player(blocks);
        player.place(128.5, 4.92161, 127.1);
        player.onGround = false;
        if (!route.equals("noPush")) player.onPushByPiston(retractingArm(), BlockFace.SOUTH);
        player.step(128.5, 4.766378, 128.05);
        if (!route.equals("noPush")) {
            for (int i = 0; i < 3; i++) player.step(128.5, route.equals("wall") ? 5.00001 : 4.766378, 128.05);
        }
        assertEquals(127.1, player.z, 0.0001);
        assertEquals(4.92161, player.y, 0.0001);
        assertEquals(1, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.times(route.equals("noPush") ? 1 : 0))
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {Block.FENCE, Block.COBBLESTONE_WALL, Block.FENCE_GATE_OAK})
    void jumpingBesideAPostStillChecksItsUpperHalf(int id) {
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, Block.get(id), 128, 4, 127);
        TestPlayer player = player(blocks);
        player.place(128.5, 4.5358505, 126.85);
        player.onGround = false;
        player.step(128.5, 4.5358505, 127.5);
        assertEquals(126.85, player.z, 1.0E-6);

        player.place(128.5, 5.50001, 126.85);
        player.step(128.5, 5.50001, 127.5);
        assertEquals(127.5, player.z, 1.0E-6);
    }

    private static TestPlayer startPostFall(int baseZ, BlockFace facing, float shift) {
        int dz = facing.getZOffset();
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, new BlockStone(), 128, 3, baseZ + dz);
        put(blocks, new BlockPistonSticky(facing.getOpposite().getIndex()), 128, 4, baseZ);
        TestPlayer player = player(blocks);
        player.gameVersion = GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
        Mockito.when(player.level.getGameRules()).thenReturn(GameRules.getDefault());
        player.lastUpdate = TICK[0];
        float edge = baseZ + 0.5f + 1.5f * dz;
        player.place(128.5, 5.00001, edge);
        player.onGround = false;
        BlockEntityPistonArm arm = retractingArm();
        arm.facing = facing;
        arm.lastProgress = 1;
        arm.progress = 0.5f;
        player.onPushByPiston(arm, facing.getOpposite());
        assertEquals(edge - dz * 0.5, player.z, 1.0E-5);
        receiveFallingInput(player, 4.92161f, edge - dz * shift);
        assertEquals(4.92161, player.y, 1.0E-5);
        return player;
    }

    @ParameterizedTest
    @CsvSource({"85,true,false", "139,true,false", "85,false,false", "139,false,false",
            "85,true,true", "139,true,true", "85,false,true", "139,false,true"})
    void aRestoredPostHoldsThePlayerOnTheSideAlreadyReached(int id, boolean restoreEarly, boolean inside) {
        TestPlayer player = startPostFall(128, BlockFace.NORTH, 0);
        player.onUpdate(++TICK[0]);
        if (restoreEarly) put(player.blocks, Block.get(id), 128, 4, 127);
        receiveFallingInput(player, 4.5358505f, inside ? 127.925f : 127.7f);
        float side = restoreEarly ? 127 : 127.7f;
        assertEquals(side, player.z, 1.0E-5);
        if (!restoreEarly) put(player.blocks, Block.get(id), 128, 4, 127);
        float destination = inside ? 128.3f : 127.7f;
        receiveFallingInput(player, 4.2315335f, destination);
        receiveFallingInput(player, 4.00001f, destination);
        assertPostLanding(player, side, restoreEarly || inside ? 1 : 0);
    }

    @ParameterizedTest
    @CsvSource({"85,0", "139,0", "85,1", "139,1", "85,2", "139,2"})
    void roundingAtTheBaseFaceDoesNotBlockTheLastFall(int id, int lost) {
        TestPlayer player = startPostFall(0, BlockFace.SOUTH, 0.05f);
        float[] heights = {4.766378f, 4.5358505f, 4.2315335f, 4.00001f};
        for (int i = 0; i < lost; i++) player.onUpdate(++TICK[0]);
        receiveFallingInput(player, heights[lost], 1.3f);
        put(player.blocks, Block.get(id), 128, 4, 1);
        for (int i = lost + 1; i < heights.length; i++) receiveFallingInput(player, heights[i], 1.3f);
        assertPostLanding(player, 1.3f, 0);
    }

    @ParameterizedTest
    @CsvSource({"85,1,128", "139,2,128", "85,4,128", "139,15,128", "85,2,65536", "139,4,-65537"})
    void aDelayedReportInsideTheBaseCanOnlySettleOnTheOriginalSide(int id, int lost, int baseZ) {
        TestPlayer player = startPostFall(baseZ, BlockFace.SOUTH, 0.1f);
        for (int i = 0; i < lost; i++) player.onUpdate(++TICK[0]);
        receiveFallingInput(player, 4.00001f, baseZ + 0.7f);
        put(player.blocks, Block.get(id), 128, 4, baseZ + 1);
        for (int i = 0; i < 3 && player.selfPositionPackets == 0; i++) receiveFallingInput(player, 4.00001f, baseZ + 0.7f);
        assertPostLanding(player, baseZ + 1.9f, 1);
    }

    @ParameterizedTest
    @CsvSource({"1048576,SOUTH", "-1048577,NORTH"})
    void farWallDriftCannotHideARetractedFence(int baseZ, BlockFace facing) {
        TestPlayer player = startPostFall(baseZ, facing, 0);
        int dz = facing.getZOffset();
        put(player.blocks, new BlockFence(), 128, 4, baseZ + dz);
        float contact = baseZ + 0.5f + dz * 0.8f;
        for (float y : new float[]{4.766378f, 4.5358505f, 4.2315335f, 4.00001f}) {
            receiveFallingInput(player, y, contact);
        }
        assertPostLanding(player, baseZ + 0.5f + dz * 1.5f, 1);
    }

    @Test
    void landingClippedOutOfTheBaseIsSynchronizedImmediately() {
        TestPlayer player = startPostFall(128, BlockFace.NORTH, 0.05f);
        for (int i = 0; i < 3; i++) player.onUpdate(++TICK[0]);
        receiveFallingInput(player, 4.00001f, 127.925f);
        assertPostLanding(player, 127.7f, 1);
    }

    private static void assertPostLanding(TestPlayer player, float z, int corrections) {
        assertEquals(z, player.z, 1.0E-5);
        assertEquals(4.00001, player.y, 1.0E-5);
        assertTrue(player.onGround);
        assertEquals(0, player.getInAirTicks());
        assertEquals(corrections, player.selfPositionPackets);
        assertEquals(0, player.motionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"85,1", "85,2", "85,4", "85,9", "139,2"})
    void lostInputAfterHalfAPullCannotCrossThePostOrTriggerASpeedViolation(int id, int missing) {
        TestPlayer player = retractBesidePlayer(Block.AIR, 5.00001);
        Mockito.when(player.level.getGameRules()).thenReturn(GameRules.getDefault());
        player.lastUpdate = TICK[0];
        player.place(128.5, 5.00001, 127);
        BlockEntityPistonArm arm = retractingArm();
        arm.lastProgress = 1;
        arm.progress = 0.5f;
        player.onPushByPiston(arm, BlockFace.SOUTH);
        assertEquals(127.5, player.z, 0.0001);

        receiveFallingInput(player, 4.92161f, 127);
        assertEquals(127, player.z, 0.0001);
        assertEquals(4.92161, player.y, 0.0001);
        put(player.blocks, Block.get(id), 128, 4, 127);
        for (int i = 0; i < missing; i++) player.onUpdate(++TICK[0]);
        receiveFallingInput(player, 4.2315335f, 127.7f);
        for (int i = 0; i < 25 && player.selfPositionPackets == 0; i++) receiveFallingInput(player, 4.00001f, 127.7f);

        assertEquals(127, player.z, 0.0001);
        assertEquals(1, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"85,2,true", "85,2,false", "85,3,true", "85,4,true",
            "139,2,true", "139,2,false", "139,3,false", "139,4,false"})
    void firstBatchOfAPostPullCanIncludeSeveralFallingFrames(int id, int batch, boolean all) {
        TestPlayer player = retractBesidePlayer(Block.AIR, 5.00001);
        Mockito.when(player.level.getGameRules()).thenReturn(GameRules.getDefault());
        player.lastUpdate = TICK[0];
        player.receiptIntervalMillis = 50;
        player.place(128.5, 5.00001, 127);
        BlockEntityPistonArm arm = retractingArm();
        arm.lastProgress = 1;
        arm.progress = 0.5f;
        player.onPushByPiston(arm, BlockFace.SOUTH);
        assertEquals(127.5, player.z, 0.0001);

        double[] heights = {4.92161, 4.766378, 4.5358505, 4.2315335, 4.00001};
        for (int i = all ? 0 : batch - 1; i < batch; i++) {
            player.handleDataPacket(player.movementPacket(128.5, heights[i], 127));
        }
        player.onUpdate(++TICK[0]);
        assertEquals(heights[batch - 1], player.y, 1.0E-5);
        assertEquals(127, player.z, 1.0E-5);
        put(player.blocks, Block.get(id), 128, 4, 127);
        for (int i = batch; i < batch + 12 && player.selfPositionPackets == 0; i++) {
            double z = i == batch ? 127.925 : i == batch + 1 ? 128.3 : 127.7;
            player.handleDataPacket(player.movementPacket(128.5, heights[Math.min(4, i)], z));
            player.onUpdate(++TICK[0]);
            assertEquals(127, player.z, 1.0E-5);
        }
        assertPostLanding(player, 127, 1);
    }

    @ParameterizedTest
    @CsvSource({"128,16,false", "128,17,true", "128,18,false", "128,19,false", "128,22,true",
            "-65537,19,false", "65536,19,false", "1048576,19,false", "-1048577,19,false"})
    void postRestoredAtTheFallDeadlineCannotLeaveThePlayerInMidair(int base, int missing, boolean straight) {
        TestPlayer player = startPostFall(base, BlockFace.SOUTH, 0.1f);
        put(player.blocks, new BlockWall(), 128, 4, base + 1);
        float edge = base + 1.9f;
        for (int i = 0; i < missing; i++) player.onUpdate(++TICK[0]);
        float[] heights = {4.766378f, 4.5358505f, 4.2315335f, 4.00001f};
        for (int i = 0; i < heights.length && player.selfPositionPackets == 0; i++) {
            float z = straight ? edge : base + (i == 0 ? 1.075f : 0.7f);
            receiveFallingInput(player, heights[i], z);
            assertEquals(edge, player.z, 1.0E-5);
        }
        receiveFallingInput(player, 4.00001f, edge);
        assertPostLanding(player, edge, 1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"solid", "void", "reverse", "overhead", "lateral", "sink", "irregular"})
    void settlingAfterTheDeadlineStillChecksThePostAndTheFloor(String scene) {
        TestPlayer player = startPostFall(128, BlockFace.NORTH, 0.1f);
        put(player.blocks, scene.equals("solid") ? new BlockStone() : new BlockWall(), 128, 4, 127);
        if (scene.equals("void")) put(player.blocks, new BlockAir(), 128, 3, 127);
        if (scene.equals("reverse")) put(player.blocks, new BlockPistonSticky(2), 128, 4, 128);
        if (scene.equals("overhead")) put(player.blocks, new BlockStone(), 128, 5, 127);
        for (int i = 0; i < 19; i++) player.onUpdate(++TICK[0]);
        double x = scene.equals("lateral") ? 128.53 : 128.5;
        double y = scene.equals("sink") ? 3.85 : scene.equals("irregular") ? 4.65 : 4.2315335;
        player.handleDataPacket(player.movementPacket(x, y, 127.925));
        player.onUpdate(++TICK[0]);
        assertEquals(128.5, player.x, 1.0E-5);
        assertEquals(127.1, player.z, 1.0E-5);
        assertEquals(scene.equals("solid") ? 5 : 4.92161, player.y, 1.0E-5);
        assertEquals(scene.equals("solid") ? 1 : 0, player.selfPositionPackets);
    }

    @ParameterizedTest
    @CsvSource({"0,true", "4,true", "18,true", "19,true", "22,true", "0,false", "18,false", "19,false"})
    void aRestoredCubeResyncsAboveOnlyTheSurfaceAlreadySent(int missing, boolean visible) {
        TestPlayer player = startPostFall(128, BlockFace.NORTH, 0.1f);
        player.usedChunks.put(Level.chunkHash(8, 7), true);
        Block previous = Block.get(visible ? Block.STONE : Block.AIR, 0, player.level, 128, 4, 127);
        player.getBlockView().retainUntilSent(previous, null);
        put(player.blocks, visible ? new BlockAir() : new BlockStone(), 128, 4, 127);
        for (int i = 0; i < missing; i++) player.onUpdate(++TICK[0]);
        receiveFallingInput(player, 4.766378f, 127.1f);
        assertEquals(127.1, player.z, 1.0E-5);
        assertEquals(visible ? 5 : 4.766378, player.y, 1.0E-5);
        assertEquals(visible ? 1 : 0, player.selfPositionPackets);
        float feet = visible ? 5.00001f : 4.00001f;
        for (int i = 0; i < 25; i++) receiveFallingInput(player, feet, 127.1f);
        assertEquals(feet, player.y, 1.0E-5);
        assertTrue(player.onGround);
        assertEquals(0, player.getInAirTicks());
        assertEquals(visible ? 1 : 0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {5, 6})
    void aRestoredCubeCannotLiftThePlayerThroughAnotherBlock(int ceiling) {
        TestPlayer player = startPostFall(128, BlockFace.NORTH, 0.1f);
        put(player.blocks, new BlockStone(), 128, 4, 127);
        put(player.blocks, new BlockStone(), 128, ceiling, 127);
        receiveFallingInput(player, 4.2315335f, 127.1f);
        assertEquals(127.1, player.z, 1.0E-5);
        assertEquals(4.92161, player.y, 1.0E-5);
        assertEquals(0, player.selfPositionPackets);
    }

    @ParameterizedTest
    @ValueSource(strings = {"disabled", "spectator", "noClip", "riding"})
    void aRestoredBlockRespectsCollisionExemptions(String mode) {
        TestPlayer player = startPostFall(128, BlockFace.NORTH, 0.1f);
        put(player.blocks, new BlockStone(), 128, 4, 127);
        switch (mode) {
            case "disabled" -> MockServer.get().getServerConfig().playerSettings().movementCollisionCheck(false);
            case "spectator" -> player.gamemode = Player.SPECTATOR;
            case "noClip" -> player.noClip = true;
            case "riding" -> player.riding = Mockito.mock(cn.nukkit.entity.Entity.class);
        }
        player.step(128.5, 4.766378, player.z);
        assertEquals(4.766378, player.y, 1.0E-5);
        assertEquals(0, player.selfPositionPackets);
    }

    @ParameterizedTest
    @CsvSource({"17,0.01", "18,0.05", "19,0.075", "22,0.07"})
    void aDelayedFallClearOfTheFenceKeepsItsLateralMovement(int missing, float shift) {
        TestPlayer player = startPostFall(128, BlockFace.NORTH, 0);
        put(player.blocks, new BlockFence(), 128, 4, 127);
        for (int i = 0; i < missing; i++) player.onUpdate(++TICK[0]);
        for (float y : new float[]{4.766378f, 4.5358505f, 4.2315335f, 4.00001f}) {
            receiveFallingInput(player, y, 127 + shift);
            assertEquals(127 + shift, player.z, 1.0E-5);
            assertEquals(y, player.y, 1.0E-5);
        }
        assertPostLanding(player, 127 + shift, 0);
    }

    @ParameterizedTest
    @CsvSource({"85,4.00001", "139,4.00001", "139,4.5358505"})
    void aLatePushCannotNudgeAFlushPlayerInsideTheBase(int id, double height) {
        TestPlayer player = retractBesidePlayer(Block.AIR, height);
        Mockito.when(player.level.getGameRules()).thenReturn(GameRules.getDefault());
        player.lastUpdate = TICK[0];
        player.onGround = height < 4.1;
        player.recalculateBoundingBox(false);
        BlockEntityPistonArm arm = retractingArm();
        arm.lastProgress = 0.5f;
        player.onPushByPiston(arm, BlockFace.SOUTH);
        put(player.blocks, Block.get(id), 128, 4, 127);
        assertEquals(127.7, player.z, 0.0001);
        assertEquals(127.7 + player.getWidth() / 2, player.getBoundingBox().getMaxZ(), 0.0001);

        for (int i = 0; i < 8; i++) receiveFallingInput(player, 4.00001f, 127.7f);
        assertEquals(127.7, player.z, 0.0001);
        assertEquals(4.00001, player.y, 0.0001);
        assertTrue(player.onGround);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    private static TestPlayer pulledOntoBase(double startZ) {
        TestPlayer player = retractBesidePlayer(Block.MOVING_BLOCK, 5.00001);
        player.place(128.5, 5.00001, startZ);
        BlockEntityPistonArm arm = retractingArm();
        arm.lastProgress = 1;
        arm.progress = 0.5f;
        player.onPushByPiston(arm, BlockFace.SOUTH);
        arm.lastProgress = 0.5f;
        arm.progress = 0;
        player.onPushByPiston(arm, BlockFace.SOUTH);
        assertEquals(startZ + 1, player.z, 0.0001);

        return player;
    }

    @ParameterizedTest
    @ValueSource(doubles = {127.05, 127.1, 127.2})
    void aDelayedFirstFallCannotUndoTwoPistonPushes(double startZ) {
        TestPlayer player = pulledOntoBase(startZ);
        player.step(128.5, 4.92161, startZ);
        assertEquals(startZ + 1, player.z, 0.0001);
        assertEquals(5.00001, player.y, 0.0001);
        put(player.blocks, new BlockWall(), 128, 4, 127);
        player.step(128.5, 4.766378, 128.05);
        player.step(128.5, 5.00001, 128.05);
        assertEquals(128.05, player.z, 0.0001);
        assertEquals(5.00001, player.y, 0.0001);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"1,top", "3,top", "4,top", "7,top", "12,top", "19,top",
            "1,base", "2,base", "4,base", "7,base", "12,base", "16,base", "6,rest"})
    void delayedStepsAtTheTopOfAStickyPistonStayAboveTheBase(int delay, String end) {
        TestPlayer player = pulledOntoBase(127.1);
        put(player.blocks, new BlockWall(), 128, 4, 127);
        TICK[0] += delay - 1;
        if (end.equals("rest")) player.step(128.5, 5.00001, 127.1);
        player.step(128.5, 4.92161, 127.1);
        boolean blocked = end.equals("base");
        player.step(128.5, 4.766378, blocked ? 127.1 : 128.05);
        assertEquals(128.1, player.z, 0.0001);
        assertEquals(5.00001, player.y, 0.0001);
        assertEquals(0, player.selfPositionPackets);

        if (blocked) {
            player.step(128.5, 4.5358505, 128.05);
            player.step(128.5, 4.2315335, 128.3);
            player.step(128.5, 4.00001, 128.3);
        } else {
            player.step(128.5, 5.00001, 128.05);
        }
        assertEquals(blocked ? 128.1 : 128.05, player.z, 0.0001);
        assertEquals(5.00001, player.y, 0.0001);
        assertEquals(blocked ? 1 : 0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"21,4.92161,127.1", "6,4.9,127.1", "6,4.92161,127.12"})
    void thePistonDoesNotProtectUnrelatedInput(int delay, double y, double z) {
        TestPlayer player = pulledOntoBase(127.1);
        put(player.blocks, new BlockWall(), 128, 4, 127);
        TICK[0] += delay - 1;
        player.step(128.5, y, z);
        assertEquals(128.1, player.z, 0.0001);
        assertEquals(5.00001, player.y, 0.0001);
        assertEquals(1, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager()).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"1,wall,true", "6,wall,true", "14,wall,true", "14,fence,true", "17,wall,true",
            "1,fall,true", "3,fall,true", "5,fall,true", "7,fall,true", "16,fall,true",
            "14,solid,false", "14,border,false", "14,ceiling,false", "14,void,false", "14,drift,false", "14,cross,false"})
    void aDelayedLandingAgainstTheSameBaseMustHaveRoomAndSupport(int delay, String route, boolean lands) {
        TestPlayer player = pulledOntoBase(127.1);
        int post = switch (route) {
            case "solid" -> Block.STONE;
            case "border" -> Block.BORDER_BLOCK;
            case "fence" -> Block.FENCE;
            default -> Block.COBBLE_WALL;
        };
        put(player.blocks, Block.get(post), 128, 4, 127);
        if (route.equals("ceiling")) put(player.blocks, new BlockStone(), 128, 5, 127);
        if (route.equals("void")) player.blocks.remove("128:3:127");
        TICK[0] += delay - 1;
        player.step(128.5, 4.92161, 127.1);
        player.step(128.5, 4.766378, 127.1);
        player.step(128.5, 4.5358505, 128.05);
        if (route.equals("fall")) player.step(128.5, 4.2315335, 127.7);
        double z = route.equals("cross") ? 127.3 : route.equals("drift") ? 127.69 : 127.7;
        player.step(128.5, 4.00001, z);

        assertEquals(lands ? 127.7 : 128.1, player.z, 0.0001);
        assertEquals(lands ? 4.00001 : 5.00001, player.y, 0.0001);
        if (lands) {
            assertTrue(player.onGround);
            assertEquals(0, player.selfPositionPackets);
            Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                    .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void repeatedOldInputsInsideTheBaseWaitForTheResetToArrive(boolean legacy) {
        TestPlayer player = pulledOntoBase(127.1);
        player.gameVersion = legacy ? GameVersion.V1_1_0 : GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
        player.getServer().serverAuthoritativeMovementMode = 2;
        put(player.blocks, new BlockWall(), 128, 4, 127);
        TICK[0] += 10;
        player.packetStep(128.5, 4.2315335, 128.3);
        assertEquals(1, player.selfPositionPackets);
        for (int i = 0; i < 15; i++) player.packetStep(128.5, 4.00001, 128.3);
        assertEquals(128.1, player.z, 0.0001);
        assertEquals(5.00001, player.y, 0.0001);
        assertEquals(2, player.selfPositionPackets);
        assertNotNull(player.forceMovement);

        TICK[0] += 6;
        player.packetStep(128.5, 4.00001, 128.3);
        assertEquals(3, player.selfPositionPackets);
        player.packetStep(128.5, 5.00002, 128.1);
        assertNull(player.forceMovement);
        player.forceMovement = player.getLocation();
        player.packetStep(128.5, 4.00001, 128.3);
        assertEquals(4, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @Test
    void reappearingComposterRestoresAReachableFloorAboveThePlayersFeet() {
        TestPlayer player = retractBesidePlayer(Block.COMPOSTER, 4.04661);
        for (int i = 0; i < 4; i++) player.step(128.5, 4.00001, 127.699997);

        assertEquals(1, player.selfPositionPackets);
        assertEquals(127.5, player.z, 1.0E-6);
        assertEquals(4.125, player.y, 1.0E-6);
        assertTrue(player.onGround);
        assertTrue(player.fallGrounded);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"0,127.699997", "1,127.71", "3,127.71", "8,127.71"})
    void retractingComposterClearsTheRimEvenAtFloorHeight(int fill, double z) {
        BlockComposter bin = new BlockComposter(fill);
        double floor = 4 + bin.getInteriorFloorHeight();
        TestPlayer player = retractBesidePlayer(Block.AIR, floor + 0.00001);
        put(player.blocks, bin, 128, 4, 127);
        player.place(128.5, floor + 0.00001, z);

        for (int i = 0; i < 4; i++) player.step(128.5, 4.00001, 127.699997);
        assertEquals(1, player.selfPositionPackets);
        assertEquals(127.5, player.z, 1.0E-6);
        assertEquals(floor, player.y, 1.0E-6);
        assertTrue(player.onGround);

        for (int i = 0; i < 6; i++) player.packetStep(128.5, floor + 0.00001, 127.7);
        assertEquals(127.5, player.z, 1.0E-6);
        assertEquals(1, player.selfPositionPackets);

        player.packetStep(128.5, floor + 0.00001, 127.5);
        player.packetStep(128.5, floor + 0.00001, 127.55);
        assertEquals(127.55, player.z, 1.0E-5);
        assertEquals(1, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @ValueSource(doubles = {127.54, 127.575})
    void retractingComposterDoesNotSinkOrRecenterAPlayerInsideTheRim(double z) {
        TestPlayer player = retractBesidePlayer(Block.COMPOSTER, 4.12501);
        player.place(128.5, 4.12501, z);

        for (int i = 0; i < 4; i++) player.packetStep(128.5, 4.00001, z);
        assertEquals(1, player.selfPositionPackets);
        assertEquals(z, player.z, 1.0E-5);
        assertEquals(4.125, player.y, 1.0E-5);
        assertTrue(player.onGround);

        for (int i = 0; i < 25; i++) player.packetStep(128.5, 4.12501, z);
        assertEquals(0, player.getInAirTicks());
        assertEquals(1, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ceiling", "higher", "disabled"})
    void aBlockedOrUnrelatedComposterMustNotRecenterThePlayer(String scene) {
        double height = scene.equals("higher") ? 4.15 : 4.12501;
        TestPlayer player = retractBesidePlayer(Block.COMPOSTER, height);
        if (scene.equals("ceiling")) put(player.blocks, new BlockStone(), 128, 5, 127);
        if (scene.equals("disabled")) player.getServer().getServerConfig().playerSettings().movementCollisionCheck(false);

        for (int i = 0; i < 4; i++) player.step(128.5, 4.00001, 127.699997);
        assertEquals(127.699997, player.z, 1.0E-5);
        assertEquals(scene.equals("disabled") ? 4.00001 : height, player.y, 1.0E-5);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void pistonLandingWaitsForTheInterpolatedPosition(boolean legacy) {
        TestPlayer player = retractBesidePlayer(Block.FENCE, 4.5358505);
        player.gameVersion = legacy ? GameVersion.V1_1_0 : GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
        player.getServer().serverAuthoritativeMovementMode = 2;
        player.step(128.5, 4.2315335, 128.300003);
        for (int i = 0; i < 3; i++) player.step(128.5, 4.00001, 128.300003);
        assertEquals(1, player.selfPositionPackets);
        assertNotNull(player.forceMovement);

        TICK[0]++;
        player.packetStep(128.5, 4.000013, 128.25);
        player.packetStep(128.5, 4.000017, 128.05);
        assertEquals(1, player.selfPositionPackets);
        assertEquals(127.699997, player.z, 1.0E-6);
        assertNotNull(player.forceMovement);
        player.packetStep(128.5, 4.00002, 127.699997);
        assertNull(player.forceMovement);
        assertEquals(1, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @Test
    void pistonCorrectionKeepsThePlayerOutOfTheBaseAndSettlesTheFall() {
        TestPlayer player = retractBesidePlayer(Block.FENCE, 4.5358505);
        player.step(128.5, 4.2315335, 128.300003);
        for (int i = 0; i < 3; i++) player.step(128.5, 4.00001, 128.300003);

        assertEquals(1, player.selfPositionPackets);
        assertEquals(127.699997, player.z, 1.0E-6);
        assertEquals(4.00001, player.y, 1.0E-6);
        assertTrue(player.onGround);
        assertTrue(player.fallGrounded);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"85,4.9", "139,4.9", "85,4.82", "139,4.82"})
    void retractingPostDoesNotTurnAnUnrelatedHeightIntoAFall(int id, double height) {
        TestPlayer player = retractBesidePlayer(id, height);
        player.step(128.5, 4.2315335, 127.699997);
        player.step(128.5, 4.00001, 127.699997);
        assertEquals(height, player.y, 1.0E-6);
        assertEquals(0, player.selfPositionPackets);
    }

    @ParameterizedTest
    @CsvSource({"85,0,0", "139,0,0", "85,1,0", "139,1,0", "1,0,0", "85,4,0", "85,0,0.03"})
    void retractedPostAllowsOnlyAStraightLanding(int id, int delay, double drift) {
        TestPlayer player = retractBesidePlayer(id, delay == 1 ? 4.766378 : 4.5358505);
        if (delay == 1) player.step(128.5, 4.5358505, 127.699997);
        else TICK[0] += delay;
        player.step(128.5 + drift, 4.2315335, 127.699997);
        player.step(128.5 + drift, 4.00001, 127.699997);
        if (id != Block.STONE && delay <= 1 && drift == 0) {
            assertEquals(4.00001, player.y, 1.0E-6);
            assertTrue(player.onGround);
            assertTrue(player.fallGrounded);
            assertEquals(0, player.selfPositionPackets);
            Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                    .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
        } else {
            assertEquals(4.5358505, player.y, 1.0E-6);
        }
    }

    @ParameterizedTest
    @CsvSource({"85,127.73", "139,127.73", "85,127.68", "139,127.68"})
    void recenteringOnThePistonDoesNotStartAFallThroughThePost(int id, double z) {
        TestPlayer player = fallingBesidePiston(128, 4.766378, z);
        player.onPushByPiston(retractingArm(), BlockFace.SOUTH);
        put(player.blocks, Block.get(id), 128, 4, 127);
        player.step(128.5, 4.5358505, 127.7f);
        player.step(128.5, 4.2315335, 127.7f);
        player.step(128.5, 4.00001, 127.7f);

        assertEquals(127.7f, player.z);
        assertTrue(player.y > 4.5);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"85,128,0.77", "139,128,0.77", "85,128,0.82", "139,128,0.82",
            "85,-4194305,0.77", "139,-4194305,0.77", "85,-4194305,0.82", "139,-4194305,0.82"})
    void recenteringOnThePistonCanFinishAnObservedFall(int id, int base, double distance) {
        float edge = (float) (base - 0.3);
        TestPlayer player = fallingBesidePiston(base, 4.92161, edge);
        Mockito.when(player.level.getGameRules()).thenReturn(GameRules.getDefault());
        player.lastUpdate = TICK[0];
        receiveFallingInput(player, 4.766378f, edge);
        player.place(128.5, player.y, base + 0.5 - distance);
        player.recalculateBoundingBox(false);
        player.onPushByPiston(retractingArm(), BlockFace.SOUTH);
        put(player.blocks, Block.get(id), 128, 4, base - 1);
        receiveFallingInput(player, 4.5358505f, edge);
        receiveFallingInput(player, 4.2315335f, edge);
        receiveFallingInput(player, 4.00001f, edge);
        assertPostLanding(player, edge, 0);
    }

    @ParameterizedTest
    @CsvSource({"85,127.73", "139,127.73", "85,127.68", "139,127.68"})
    void anUnverifiedSidewaysStepDoesNotQualifyForAnInstantLanding(int id, double z) {
        TestPlayer player = fallingBesidePiston(128, 4.766378, z);
        player.onPushByPiston(retractingArm(), BlockFace.SOUTH);
        put(player.blocks, Block.get(id), 128, 4, 127);
        player.step(128.5, 4.00001, 127.7f);
        assertEquals(4.766378, player.y, 1.0E-6);
    }

    @ParameterizedTest
    @CsvSource({"85,4.5358505", "139,4.5358505", "1,4.5358505", "85,4.2315335", "139,4.2315335",
            "1,4.2315335", "85,4.00001", "139,4.00001", "1,4.00001"})
    void clientWidthCanRecenterThePlayerBeforeLandingBesideARetractedPost(int id, double nextY) {
        TestPlayer player = retractBesidePlayer(id, 4.766378);
        player.place(128.5, 4.766378, 128 - player.getWidth() / 2d);
        player.recalculateBoundingBox(false);
        player.step(128.5, nextY, (float) 127.7);
        player.step(128.5, 4.00001, (float) 127.7);

        if (id == Block.STONE) {
            assertTrue(player.y > 4.5);
            return;
        }
        assertEquals(4.00001, player.y, 1.0E-6);
        assertEquals((float) 127.7, player.z, 1.0E-6);
        assertTrue(player.onGround);
        assertTrue(player.fallGrounded);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"85,1,true", "139,2,true", "85,3,true", "85,6,true", "85,7,true", "139,18,true",
            "85,19,false", "1,2,false"})
    void missingInputDoesNotTrapAFallingPlayerBesideARetractedPost(int id, int missing, boolean lands) {
        TestPlayer player = retractBesidePlayer(id, 4.766378);
        Mockito.when(player.level.getGameRules()).thenReturn(GameRules.getDefault());
        player.lastUpdate = TICK[0];
        for (float y : new float[]{4.5358505f, 4.2315335f, 4.00001f}) {
            if (y < 4.1f) {
                for (int i = 0; i < missing; i++) player.onUpdate(++TICK[0]);
            }
            receiveFallingInput(player, y, 127.7f);
            // 活塞在本刻的玩家移动结算后完成最后一步。
            // The arm finishes retracting after movement in the same tick.
            if (y > 4.5f) player.onPushByPiston(retractingArm(), BlockFace.SOUTH);
        }
        if (!lands) {
            assertTrue(player.y > 4.5);
            return;
        }
        assertEquals(4.00001, player.y, 1.0E-5);
        assertTrue(player.onGround);
        assertEquals(0, player.getInAirTicks());
        assertEquals(0, player.selfPositionPackets);
        assertEquals(0, player.motionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    private static void receiveFallingInput(TestPlayer player, float y, float z) {
        var packet = new PlayerAuthInputPacket();
        packet.protocol = player.protocol;
        packet.gameVersion = player.gameVersion;
        packet.setTick(TICK[0] + 1);
        packet.setPosition(new Vector3f(128.5f, y + 1.62f, z));
        player.handleDataPacket(packet);
        player.onUpdate(++TICK[0]);
    }

    private static TestPlayer fallingBesidePiston(int base, double height, double z) {
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, new BlockStone(), 128, 3, base - 1);
        put(blocks, new BlockPistonSticky(3), 128, 4, base);
        TestPlayer player = player(blocks);
        player.gameVersion = GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
        player.place(128.5, height, z);
        player.recalculateBoundingBox(false);
        player.onGround = false;
        return player;
    }

    @ParameterizedTest
    @CsvSource({"131072,85", "-131073,139", "1048576,85", "-1048577,139", "2097152,85", "-2097153,139",
            "4194304,85", "-4194305,139"})
    void aRoundedWidthAdjustmentDoesNotInterruptTheFall(int base, int id) {
        TestPlayer player = fallingBesidePiston(base, 4.766378, base - 0.29);
        player.onPushByPiston(retractingArm(), BlockFace.SOUTH);
        put(player.blocks, Block.get(id), 128, 4, base - 1);
        float edge = (float) (base - 0.3);
        player.step(128.5, 4.5358505, edge);
        player.step(128.5, 4.2315335, edge);
        player.step(128.5, 4.00001, edge);
        assertPostLanding(player, edge, 0);
    }

    @ParameterizedTest
    @ValueSource(ints = {131072, -1048577, 4194304})
    void aLateLandingMayReconcileTheServerWidthWithTheRoundedBaseFace(int base) {
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, new BlockStone(), 128, 3, base - 1);
        put(blocks, new BlockPistonSticky(3), 128, 4, base);
        TestPlayer player = player(blocks);
        player.gameVersion = GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
        Mockito.when(player.level.getGameRules()).thenReturn(GameRules.getDefault());
        player.lastUpdate = TICK[0];
        float edge = (float) (base - 0.3);
        player.place(128.5, 4.92161, edge);
        player.onGround = false;
        receiveFallingInput(player, 4.766378f, edge);
        player.place(128.5, player.y, base - player.getWidth() / 2d);
        player.recalculateBoundingBox(false);
        player.onUpdate(++TICK[0]);
        player.onPushByPiston(retractingArm(), BlockFace.SOUTH);
        put(blocks, new BlockWall(), 128, 4, base - 1);
        for (int i = 0; i < 8; i++) player.onUpdate(++TICK[0]);
        receiveFallingInput(player, 4.00001f, edge);
        assertPostLanding(player, edge, 0);
    }

    @ParameterizedTest
    @CsvSource({"1048576,true", "1048576,false", "4194304,true", "-131073,false"})
    void aRoundedBaseBoundaryAcceptsOnlyTheTopOrTheSupportedSide(int base, boolean top) {
        Map<String, Block> blocks = new HashMap<>();
        put(blocks, new BlockStone(), 128, 3, base + 1);
        put(blocks, new BlockPistonSticky(2), 128, 4, base);
        TestPlayer player = player(blocks);
        player.gameVersion = GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
        float start = (float) (base + 1.9);
        player.place(128.5, 5.00001, start);
        BlockEntityPistonArm arm = retractingArm();
        arm.facing = BlockFace.SOUTH;
        arm.lastProgress = 1;
        arm.progress = 0.5f;
        player.onPushByPiston(arm, BlockFace.NORTH);
        arm.lastProgress = 0.5f;
        arm.progress = 0;
        player.onPushByPiston(arm, BlockFace.NORTH);
        put(blocks, new BlockWall(), 128, 4, base + 1);
        TICK[0] += 5;
        player.packetStep(128.5, 4.92161, start);
        player.packetStep(128.5, 4.766378, top ? base + 0.95 : start);
        assertEquals(0, player.selfPositionPackets);
        if (!top) player.packetStep(128.5, 4.5358505, base + 0.95);
        double end = top ? base + 0.95 : base + 1.3;
        player.packetStep(128.5, top ? 5.00001 : 4.00001, end);
        assertEquals((float) end, player.z);
        assertEquals(top ? 5.00001 : 4.00001, player.y, 1.0E-5);
        assertTrue(player.onGround);
        assertEquals(0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"4,land,true", "5,land,true", "8,land,true", "9,land,true", "20,land,true", "21,land,false",
            "5,fall,true", "5,solid,false", "5,void,false", "5,drift,false", "5,late,false"})
    void aLateLandingCanOnlyReconcileTheWidthDifferenceAtTheSameBase(int delay, String route, boolean lands) {
        TestPlayer player = retractBesidePlayer(Block.AIR, 4.92161);
        Mockito.when(player.level.getGameRules()).thenReturn(GameRules.getDefault());
        player.lastUpdate = TICK[0];
        receiveFallingInput(player, 4.766378f, 127.7f);
        player.place(128.5, player.y, 128 - player.getWidth() / 2d);
        player.recalculateBoundingBox(false);
        player.onUpdate(++TICK[0]);
        if (route.equals("late")) player.onUpdate(++TICK[0]);
        player.onPushByPiston(retractingArm(), BlockFace.SOUTH);
        put(player.blocks, route.equals("solid") ? new BlockStone() : new BlockFence(), 128, 4, 127);
        if (route.equals("void")) player.blocks.remove("128:3:127");
        for (int i = 1; i < delay; i++) player.onUpdate(++TICK[0]);
        if (route.equals("fall")) receiveFallingInput(player, 4.2315335f, 127.7f);
        receiveFallingInput(player, 4.00001f, route.equals("drift") ? 127.69f : 127.7f);
        if (!lands) {
            assertTrue(player.y > 4.5);
            return;
        }
        assertEquals(4.00001, player.y, 1.0E-5);
        assertEquals(127.7f, player.z);
        assertTrue(player.onGround);
        assertEquals(0, player.getInAirTicks());
        assertEquals(0, player.selfPositionPackets);
        assertEquals(0, player.motionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"0.01,127.71", "0,127.72", "0,127.69"})
    void retractedPostDoesNotAllowArbitraryDriftOrMovementIntoTheBase(double driftX, double z) {
        TestPlayer player = retractBesidePlayer(Block.FENCE, 4.5358505);
        double startZ = 128 - player.getWidth() / 2d;
        player.place(128.5, 4.5358505, startZ);
        player.recalculateBoundingBox(false);
        player.step(128.5 + driftX, 4.00001, z);

        assertEquals(4.5358505, player.y, 1.0E-6);
        assertEquals(128.5, player.x, 1.0E-6);
        assertEquals(startZ, player.z, 1.0E-6);
    }

    private static TestPlayer pushedPastStone() {
        Map<String, Block> blocks = ground(1);
        TestPlayer player = player(blocks);
        player.place(2.31, FLOOR, 0.5);
        BlockEntityPistonArm piston = Mockito.mock(BlockEntityPistonArm.class);
        piston.progress = 0.5f;
        player.onPushByPiston(piston, BlockFace.EAST);
        assertEquals(2.81, player.x, 1.0E-6);
        player.step(2.31, FLOOR, 0.5);
        assertEquals(2.81, player.x, 1.0E-6, "previous input arrived before the client simulated the push");

        piston.lastProgress = 0.5f;
        piston.progress = 1;
        player.onPushByPiston(piston, BlockFace.EAST);
        put(blocks, new BlockStone(), 2, FLOOR, 0);
        put(blocks, new BlockStone(), 1, FLOOR, 0);
        return player;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void staleInputCannotUndoTheFirstHalfOfAPistonPush(boolean delayed) {
        TestPlayer player = pushedPastStone();
        player.step(2.31, FLOOR, 0.5);
        if (delayed) player.step(1.7, FLOOR, 0.5);
        assertEquals(3.31, player.x, 1.0E-6);
        assertEquals(0, player.selfPositionPackets);
        player.step(3.3, FLOOR, 0.5);
        assertEquals(3.3, player.x, 1.0E-6);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
        player.step(2.31, FLOOR, 0.5);
        assertEquals(3.3, player.x, 1.0E-6);
        assertEquals(1, player.selfPositionPackets, "once acknowledged the same input must hit the wall");
    }

    @Test
    void delayedPistonOverlapResyncsAtThePushDestinationWithoutASpeedViolation() {
        TestPlayer player = pushedPastStone();
        player.step(2.31, FLOOR, 0.5);
        player.step(1.7, FLOOR, 0.5);
        player.step(1.7, FLOOR, 0.5);
        assertEquals(0, player.selfPositionPackets);
        player.step(1.7, FLOOR, 0.5);
        assertEquals(3.31, player.x, 1.0E-6);
        assertEquals(1, player.selfPositionPackets);
        assertNotNull(player.forceMovement);
        assertEquals(3.31, player.forceMovement.x, 1.0E-6);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
    }

    @ParameterizedTest
    @CsvSource({"false, 2.30, false", "true, 2.30, true", "false, 2.29, false", "true, 2.29, true", "false, 2.28, true"})
    void pistonCanEjectTheClientSidewaysOnlyIntoClearSpace(boolean wall, double x, boolean blocked) {
        Map<String, Block> blocks = ground(1);
        TestPlayer player = player(blocks);
        player.gameVersion = GameVersion.V1_21_130_NETEASE;
        player.protocol = player.gameVersion.getProtocol();
        player.place(1.5, FLOOR, 0.5);
        player.recalculateBoundingBox(false);
        BlockEntityPistonArm arm = Mockito.mock(BlockEntityPistonArm.class);
        arm.progress = 0.5f;
        player.onPushByPiston(arm, BlockFace.SOUTH);
        player.step(1.5, FLOOR, 0.5);
        arm.lastProgress = 0.5f;
        arm.progress = 1;
        player.onPushByPiston(arm, BlockFace.SOUTH);
        put(blocks, new BlockStone(), 1, FLOOR, 0);
        if (wall) put(blocks, new BlockStone(), 2, FLOOR, 0);
        for (int i = 0; i < 2; i++) player.step(1.5, FLOOR, 0.5);
        player.step(x, FLOOR, 0.5);
        player.step(x, FLOOR, 0.5);
        assertEquals(blocked ? 1.5 : x, player.x, 1.0E-6);
        assertEquals(blocked ? 1.5 : 0.5, player.z, 1.0E-6);
        assertEquals(blocked ? 1 : 0, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager(), Mockito.never())
                .callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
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
    void pistonOverlapHandlingExpiresEvenWithoutAnAcknowledgement() {
        TestPlayer player = pushedPastStone();
        TICK[0] += 10;
        player.step(1.7, FLOOR, 0.5);
        assertEquals(3.31, player.x, 1.0E-6);
        assertEquals(1, player.selfPositionPackets);
        Mockito.verify(player.getServer().getPluginManager()).callEvent(Mockito.any(PlayerInvalidMoveEvent.class));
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
                Arguments.of(new BlockChorusPlant(), -0.18),
                Arguments.of(new BlockBamboo(), 0.35),
                Arguments.of(new BlockPointedDripstone(), 0.14),
                Arguments.of(new BlockSulfurSpike(), 0.14),
                Arguments.of(new BlockIcicle(), 0.0125));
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
    @CsvSource({"V1_21_70, 687.4, 8", "V1_21_80, 687.4, 11",
            "V1_21_130_NETEASE, 687.4, 11", "V1_21_130_NETEASE, 688.08, 8",
            "V1_26_50, 687.4, 11", "V1_26_50, 688.08, 8",
            "V1_26_60, 687.4, 8.2", "V1_26_60, 688.08, 11",
            "V1_26_70, 687.4, 8.2", "V1_26_70, 688.08, 11"})
    void walkingBesideBambooAfterXSeedOverflow(GameVersion version, double x, double lastAcceptedZ) {
        Map<String, Block> blocks = new HashMap<>();
        for (int z = 5; z <= 11; z++) {
            put(blocks, new BlockStone(), 687, FLOOR - 1, z);
            put(blocks, new BlockStone(), 688, FLOOR - 1, z);
        }
        put(blocks, new BlockBamboo(1), 687, FLOOR, 8);
        put(blocks, new BlockBamboo(1), 687, FLOOR + 1, 8);
        TestPlayer player = player(blocks);
        player.gameVersion = version;
        assertColumnWalk(player, x, lastAcceptedZ);
    }

    @ParameterizedTest
    @CsvSource({"V1_21_130_NETEASE, 764.9, 11", "V1_21_130_NETEASE, 766.14, 8",
            "V1_21_130, 764.9, 11", "V1_26_50, 764.9, 11", "V1_26_60, 764.9, 8",
            "V1_26_70, 764.9, 8", "V1_26_70, 764.79, 11"})
    void walkingBesideDripstoneAfterXSeedOverflow(GameVersion version, double x, double lastAcceptedZ) {
        Map<String, Block> blocks = new HashMap<>();
        for (int z = 5; z <= 11; z++) {
            put(blocks, new BlockStone(), 764, FLOOR - 1, z);
            put(blocks, new BlockStone(), 765, FLOOR - 1, z);
            put(blocks, new BlockStone(), 766, FLOOR - 1, z);
        }
        put(blocks, new BlockPointedDripstone(6), 765, FLOOR, 8);
        put(blocks, new BlockPointedDripstone(2), 765, FLOOR + 1, 8);
        put(blocks, new BlockPointedDripstone(0), 765, FLOOR + 2, 8);
        TestPlayer player = player(blocks);
        player.gameVersion = version;
        assertColumnWalk(player, x, lastAcceptedZ);
    }

    private static void assertColumnWalk(TestPlayer player, double x, double lastAcceptedZ) {
        player.protocol = player.gameVersion.getProtocol();
        player.place(x, FLOOR, 6);

        for (int tick = 1; tick <= 25; tick++) {
            double z = 6 + tick * 0.2;
            player.packetStep(x, FLOOR, z);
            if (z > lastAcceptedZ) break;
            assertEquals(z, player.z, 1.0E-5);
        }
        assertEquals(lastAcceptedZ, player.z, 1.0E-5);
        assertEquals(0, player.selfPositionPackets);
        assertNull(player.forceMovement);
    }

    @Test
    void walkingIntoTheCenteredIcicleStopsAtItsEdge() {
        Map<String, Block> blocks = ground(1);
        put(blocks, new BlockIcicle(), 2, FLOOR, 0);
        TestPlayer player = player(blocks);
        player.gameVersion = GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
        player.place(1.9, FLOOR, 0.14);
        for (int tick = 1; tick <= 5; tick++) {
            player.packetStep(1.9 + tick * 0.2, FLOOR, 0.14);
        }
        assertEquals(1, player.selfPositionPackets);
        assertEquals(2.1, player.x, 1e-6);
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
    @CsvSource({"0,false", "1,false", "2,true", "2,false"})
    void endGatewayCooldownControlsTeleportationWithoutCreatingAWall(int dimension, boolean cooldown) {
        Map<String, Block> blocks = ground(1);
        BlockEndGateway gateway = new BlockEndGateway();
        put(blocks, gateway, 2, FLOOR, 0);
        TestPlayer player = player(blocks);
        BlockEntityEndGateway actor = Mockito.mock(BlockEntityEndGateway.class);
        Mockito.when(player.level.getDimension()).thenReturn(dimension);
        Mockito.when(player.level.getBlockEntity(gateway)).thenReturn(actor);
        Mockito.when(actor.isTeleportCooldown()).thenReturn(cooldown);
        for (int i = 1; i <= 8; i++) player.packetStep(0.5 + 0.25 * i, FLOOR, 0.5);
        assertEquals(2.5, player.x, 1.0E-6);
        assertEquals(0, player.selfPositionPackets);
        gateway.onEntityCollide(player);
        boolean teleports = dimension == Level.DIMENSION_THE_END && !cooldown;
        Mockito.verify(actor, Mockito.times(teleports ? 1 : 0)).teleportEntity(player);
    }

    @ParameterizedTest
    @ValueSource(ints = {6, 7})
    void legacyLightAliasesDoNotBlockPlayersLikeEndRods(int meta) {
        Map<String, Block> blocks = ground(1);
        Block light = Block.get(BlockID.END_ROD, meta);
        put(blocks, light, 2, FLOOR, 0);
        TestPlayer player = player(blocks);
        for (int i = 1; i <= 12; i++) player.packetStep(0.5 + 0.25 * i, FLOOR, 0.5);
        assertEquals(3.5, player.x, 1.0E-6);
        assertEquals(0, player.selfPositionPackets);
        assertTrue(light.canPassThrough());
        assertNull(light.getBoundingBox());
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
        player.usedChunks.put(Level.chunkHash(0, 0), true);
        for (int y = 18; y <= 35; y++) {
            put(blocks, new BlockBubbleColumn(0), 0, y, 0);
            if (!visible) player.getBlockView().retainUntilSent(Block.get(Block.AIR, 0, player.level, 0, y, 0), null);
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
        player.usedChunks.put(Level.chunkHash(0, 0), true);
        int height = switch (scene) {
            case "partial" -> 6;
            case "short", "exit", "lip" -> 10;
            default -> 18;
        };
        for (int y = FLOOR; y < FLOOR + height; y++) {
            Block column = new BlockBubbleColumn(scene.equals("reverse") ? 1 : 0);
            if (scene.equals("visible") || scene.equals("hidden")) {
                int before = scene.equals("visible") ? Block.BUBBLE_COLUMN : Block.AIR;
                player.getBlockView().retainUntilSent(Block.get(before, 0, player.level, 0, y, 0), null);
            }
            put(blocks, scene.equals("air") || scene.equals("visible") ? new BlockAir() : column, 0, y, 0);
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
        player.blocks = blocks;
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
        private Map<String, Block> blocks;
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
