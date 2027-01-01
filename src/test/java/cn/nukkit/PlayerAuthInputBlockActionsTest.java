package cn.nukkit;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockAir;
import cn.nukkit.block.BlockLayer;
import cn.nukkit.block.BlockStone;
import cn.nukkit.event.player.PlayerInteractEvent;
import cn.nukkit.event.server.DataPacketReceiveEvent;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.item.Item;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.Vector3;
import cn.nukkit.network.SourceInterface;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.PlayerAuthInputPacket;
import cn.nukkit.network.protocol.UpdateBlockPacket;
import cn.nukkit.network.protocol.regression.AbstractPacketRegressionTest;
import cn.nukkit.network.protocol.types.PlayerActionType;
import cn.nukkit.network.protocol.types.PlayerBlockActionData;
import cn.nukkit.network.session.NetworkPlayerSession;
import cn.nukkit.plugin.PluginManager;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.ClientPlayMode;
import org.cloudburstmc.protocol.bedrock.data.InputInteractionModel;
import org.cloudburstmc.protocol.bedrock.data.InputMode;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.cloudburstmc.protocol.bedrock.data.PlayerActionType.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises reference-encoded input through the real player handler and its authoritative break path. */
class PlayerAuthInputBlockActionsTest extends AbstractPacketRegressionTest {

    private static Stream<Arguments> rejectedBlocks() {
        return Stream.of(589, 844, 2168, 2169)
                .flatMap(protocol -> Stream.of(Arguments.of(protocol, 1), Arguments.of(protocol, 2)));
    }

    @ParameterizedTest(name = "v{0}, rejected block {1}")
    @MethodSource("rejectedBlocks")
    void everyPredictedBreakIsJudgedAndOnlyRejectedBlockIsRestored(int protocol, int rejectedX) {
        Harness harness = new Harness(protocol, rejectedX);
        PlayerAuthInputPacket packet = input(protocol,
                action(BLOCK_PREDICT_DESTROY, 1), action(BLOCK_PREDICT_DESTROY, 2));

        harness.player.handleDataPacket(packet);

        assertEquals(List.of(1, 2), harness.breaks,
                "Both predicted removals must reach the authoritative break check, including repeated action types");
        assertEquals(List.of(rejectedX), harness.restored,
                "A rejected prediction must resend that block without restoring the accepted neighbor");
        harness.assertRestoredLayers(List.of(rejectedX));
    }

    @ParameterizedTest
    @ValueSource(ints = {Player.SURVIVAL, Player.ADVENTURE})
    void onlySuccessfulPredictedBreaksConsumeFood(int gameMode) {
        Harness harness = new Harness(2169, 2);
        harness.player.gamemode = gameMode;
        harness.player.foodData = Mockito.spy(new PlayerFood(harness.player, 20, 0));

        harness.player.handleDataPacket(input(2169,
                action(BLOCK_PREDICT_DESTROY, 1), action(BLOCK_PREDICT_DESTROY, 2)));

        assertEquals(List.of(1, 2), harness.breaks);
        assertEquals(List.of(2), harness.restored);
        Mockito.verify(harness.player.foodData).addBedrockExhaustion(0.005);
        Mockito.verify(harness.player.foodData).updateFoodExpLevel(0.005);
    }

    @ParameterizedTest(name = "v{0}")
    @ValueSource(ints = {589, 844, 2168, 2169, 2193, 2225, 2259})
    void continuingOnNextBlockAfterPredictionKeepsTheNewBreakActive(int protocol) {
        Harness harness = new Harness(protocol, -1);
        Mockito.when(harness.level.getBlock(Mockito.any(Vector3.class), Mockito.eq(false))).thenReturn(new BlockStone());

        harness.player.handleDataPacket(input(protocol,
                action(BLOCK_PREDICT_DESTROY, 1), action(BLOCK_CONTINUE_DESTROY, 2)));

        assertEquals(List.of("break:1", "start:2"), harness.trace);
        assertTrue(harness.player.isBreakingBlock());
        assertEquals(2, harness.player.breakingBlock.getFloorX());
        Mockito.verify(MockServer.get().getPluginManager()).callEvent(Mockito.any(PlayerInteractEvent.class));
    }

    @ParameterizedTest(name = "v{0}")
    @ValueSource(ints = {589, 844, 2168, 2169, 2193, 2225, 2259})
    void cancelledStartOnNextBlockAfterPredictionIsNotRetried(int protocol) {
        Harness harness = new Harness(protocol, -1);
        PluginManager manager = MockServer.get().getPluginManager();
        Mockito.doAnswer(invocation -> {
            invocation.getArgument(0, PlayerInteractEvent.class).setCancelled();
            return null;
        }).when(manager).callEvent(Mockito.any(PlayerInteractEvent.class));

        harness.player.handleDataPacket(input(protocol,
                action(BLOCK_PREDICT_DESTROY, 1), action(START_BREAK, 2)));

        Mockito.verify(manager).callEvent(Mockito.any(PlayerInteractEvent.class));
        assertFalse(harness.player.isBreakingBlock());
        harness.assertRestoredLayers(List.of(2));
    }

    @ParameterizedTest(name = "v{0}")
    @ValueSource(ints = {589, 844, 2168, 2169})
    void interleavedStartsStayBetweenTheBreaksTheySeparate(int protocol) {
        Harness harness = new Harness(protocol, -1);
        PlayerAuthInputPacket packet = input(protocol,
                action(BLOCK_PREDICT_DESTROY, 1), action(START_BREAK, 2),
                action(BLOCK_PREDICT_DESTROY, 2), action(START_BREAK, 3));

        harness.player.handleDataPacket(packet);

        assertEquals(List.of("break:1", "start:2", "break:2", "start:3"), harness.trace,
                "Grouping all completions first must not move the second completion ahead of its own start");
        assertEquals(List.of(), harness.restored);
        harness.assertRestoredLayers(List.of());
    }

    @ParameterizedTest(name = "legacy map v{0}")
    @ValueSource(ints = {589, 844, 2168, 2169})
    void manuallyPopulatedLegacyMapStillCompletesBeforeStartingNextBlock(int protocol) {
        Harness harness = new Harness(protocol, 1);
        PlayerAuthInputPacket packet = new PlayerAuthInputPacket();
        packet.setPosition(new cn.nukkit.math.Vector3f(0, 65.62f, 0));
        packet.getBlockActionData().put(PlayerActionType.START_DESTROY_BLOCK,
                new PlayerBlockActionData(PlayerActionType.START_DESTROY_BLOCK, new BlockVector3(2, 64, 0), 1));
        packet.getBlockActionData().put(PlayerActionType.PREDICT_DESTROY_BLOCK,
                new PlayerBlockActionData(PlayerActionType.PREDICT_DESTROY_BLOCK, new BlockVector3(1, 64, 0), 1));

        harness.player.handleDataPacket(packet);

        assertEquals(List.of("break:1", "start:2"), harness.trace);
        assertEquals(List.of(1), harness.restored);
        harness.assertRestoredLayers(List.of(1));
    }

    @Test
    void subclassActionsAreVisibleToThePresenceCheckAndPlayer() {
        Harness harness = new Harness(844, -1);
        var actions = new EnumMap<PlayerActionType, PlayerBlockActionData>(PlayerActionType.class);
        var packet = new PlayerAuthInputPacket() {
            @Override
            public Map<PlayerActionType, PlayerBlockActionData> getBlockActionData() {
                return actions;
            }
        };
        packet.setPosition(new cn.nukkit.math.Vector3f(0, 65.62f, 0));
        assertFalse(packet.hasBlockActionData());
        actions.put(PlayerActionType.PREDICT_DESTROY_BLOCK,
                new PlayerBlockActionData(PlayerActionType.PREDICT_DESTROY_BLOCK, new BlockVector3(1, 64, 0), 1));
        assertTrue(packet.hasBlockActionData());

        harness.player.handleDataPacket(packet);
        assertEquals(List.of(1), harness.breaks);
    }

    @ParameterizedTest(name = "decoded snapshot v{0}")
    @ValueSource(ints = {589, 844, 2168, 2169})
    void decodedSequenceIsAReadOnlySnapshotWithoutMutablePacketAliases(int protocol) {
        Harness harness = new Harness(protocol, -1);
        PlayerAuthInputPacket packet = input(protocol, action(BLOCK_PREDICT_DESTROY, 1),
                action(BLOCK_PREDICT_DESTROY, 2), action(START_BREAK, 3));
        List<PlayerBlockActionData> snapshot = packet.getDecodedBlockActions();
        assertThrows(UnsupportedOperationException.class, snapshot::clear);
        assertThrows(UnsupportedOperationException.class, () -> snapshot.remove(snapshot.size() - 1));
        snapshot.get(0).getPosition().setComponents(4, 64, 0);
        snapshot.get(1).setPosition(new BlockVector3(5, 64, 0));
        snapshot.get(2).setAction(PlayerActionType.PREDICT_DESTROY_BLOCK);

        assertEquals(List.of(1, 2, 3), packet.getDecodedBlockActions().stream()
                .map(action -> action.getPosition().getX()).toList());
        assertEquals(2, packet.getBlockActionData().get(PlayerActionType.PREDICT_DESTROY_BLOCK)
                .getPosition().getX(), "snapshot mutations must not alias the legacy map");
        harness.player.handleDataPacket(packet);
        assertEquals(List.of("break:1", "break:2", "start:3"), harness.trace,
                "snapshot mutations must not change replay or trigger lossy legacy-map fallback");
        harness.assertRestoredLayers(List.of());
    }

    @Test void emptyActionsReuseImmutableResult() {
        var packet=new PlayerAuthInputPacket();
        assertSame(packet.getDecodedBlockActions(),packet.getDecodedBlockActions());
        assertSame(Player.orderBlockActions(List.of()),Player.orderBlockActions(List.of()));
        assertThrows(UnsupportedOperationException.class,()->Player.orderBlockActions(List.of()).add(
                new PlayerBlockActionData(PlayerActionType.START_DESTROY_BLOCK,new BlockVector3(),1)));
    }
    @Test void legacyMapActionsRemainAvailableForFallback() {
        var packet=new PlayerAuthInputPacket();
        var action=new PlayerBlockActionData(PlayerActionType.START_DESTROY_BLOCK,new BlockVector3(),1);
        packet.getBlockActionData().put(action.getAction(),action);
        assertTrue(packet.getDecodedBlockActions().isEmpty());
        assertEquals(List.of(action),Player.orderBlockActions(packet.getBlockActionData().values()));
    }

    private static Stream<Arguments> legacyMapEdits() {
        return Stream.of(589, 844, 2168, 2169)
                .flatMap(protocol -> Stream.of(LegacyMapEdit.values()).map(edit -> Arguments.of(protocol, edit)));
    }

    @ParameterizedTest(name = "legacy listener v{0}: {1}")
    @MethodSource("legacyMapEdits")
    void receiveListenersCanStillChangeDecodedActionsThroughLegacyMap(int protocol, LegacyMapEdit edit) {
        Harness harness = new Harness(protocol, 4);
        PlayerAuthInputPacket packet = input(protocol, action(BLOCK_PREDICT_DESTROY, 1),
                action(BLOCK_PREDICT_DESTROY, 2), action(START_BREAK, 3));
        harness.packetListener = received -> {
            PlayerBlockActionData replacement = new PlayerBlockActionData(
                    PlayerActionType.PREDICT_DESTROY_BLOCK, new BlockVector3(4, 64, 0), 1);
            switch (edit) {
                case CLEAR -> received.getBlockActionData().clear();
                case REMOVE -> received.getBlockActionData().remove(PlayerActionType.PREDICT_DESTROY_BLOCK);
                case PUT -> received.getBlockActionData().put(PlayerActionType.PREDICT_DESTROY_BLOCK, replacement);
                case SET_MAP -> {
                    var replacementMap = new EnumMap<PlayerActionType, PlayerBlockActionData>(PlayerActionType.class);
                    replacementMap.put(PlayerActionType.PREDICT_DESTROY_BLOCK, replacement);
                    received.setBlockActionData(replacementMap);
                }
                case SET_POSITION -> received.getBlockActionData().get(PlayerActionType.PREDICT_DESTROY_BLOCK)
                        .setPosition(new BlockVector3(4, 64, 0));
                case MUTATE_POSITION -> received.getBlockActionData().get(PlayerActionType.PREDICT_DESTROY_BLOCK)
                        .getPosition().setComponents(4, 64, 0);
            }
        };

        harness.player.handleDataPacket(packet);

        List<String> expectedTrace = switch (edit) {
            case CLEAR -> List.of();
            case REMOVE -> List.of("start:3");
            case SET_MAP -> List.of("break:4");
            default -> List.of("break:4", "start:3");
        };
        List<Integer> expectedBreaks = edit == LegacyMapEdit.CLEAR || edit == LegacyMapEdit.REMOVE
                ? List.of() : List.of(4);
        assertEquals(expectedTrace, harness.trace,
                "An event listener's map edit must override the decoded actions before execution");
        assertEquals(expectedBreaks, harness.breaks, "Removed or replaced predictions must never execute");
        assertEquals(expectedBreaks, harness.restored, "The replacement still uses the authoritative rejection path");
        harness.assertRestoredLayers(expectedBreaks);
    }

    private enum LegacyMapEdit {
        CLEAR, REMOVE, PUT, SET_MAP, SET_POSITION, MUTATE_POSITION
    }

    private PlayerAuthInputPacket input(int protocol,
            org.cloudburstmc.protocol.bedrock.data.PlayerBlockActionData... actions) {
        var packet = new org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket();
        packet.setRotation(Vector3f.ZERO);
        packet.setPosition(Vector3f.from(0, 65.62f, 0));
        packet.setMotion(Vector2f.ZERO);
        packet.setInputMode(InputMode.MOUSE);
        packet.setPlayMode(ClientPlayMode.NORMAL);
        packet.setInputInteractionModel(InputInteractionModel.CROSSHAIR);
        packet.setTick(100);
        packet.setDelta(Vector3f.ZERO);
        packet.setAnalogMoveVector(Vector2f.ZERO);
        packet.setInteractRotation(Vector2f.ZERO);
        packet.setCameraOrientation(Vector3f.ZERO);
        packet.setRawMoveVector(Vector2f.ZERO);
        packet.getInputData().add(PlayerAuthInputData.PERFORM_BLOCK_ACTIONS);
        packet.getPlayerActions().addAll(List.of(actions));

        // Cloudburst currently exposes 2168, not 2169; their auth-input wire shape is shared.
        PlayerAuthInputPacket decoded = crossEncode(packet, PlayerAuthInputPacket::new,
                protocol == 2169 ? 2168 : protocol);
        if (protocol == 2169) {
            PlayerAuthInputPacket latest = new PlayerAuthInputPacket();
            latest.protocol = protocol;
            latest.gameVersion = GameVersion.byProtocol(protocol, false);
            latest.setBuffer(decoded.getBuffer());
            latest.getUnsignedVarInt();
            latest.decode();
            decoded = latest;
        }
        assertEquals(decoded.getCount(), decoded.getOffset(), "The complete input payload must be consumed");
        return decoded;
    }

    private static org.cloudburstmc.protocol.bedrock.data.PlayerBlockActionData action(
            org.cloudburstmc.protocol.bedrock.data.PlayerActionType type, int x) {
        var action = new org.cloudburstmc.protocol.bedrock.data.PlayerBlockActionData();
        action.setAction(type);
        action.setBlockPosition(Vector3i.from(x, 64, 0));
        action.setFace(1);
        return action;
    }

    private static final class Harness {
        final TestPlayer player;
        final Level level;
        final List<Integer> breaks = new ArrayList<>();
        final List<Integer> restored = new ArrayList<>();
        final List<Integer> restoredLayer1 = new ArrayList<>();
        final List<String> restorationOrder = new ArrayList<>();
        final List<String> trace = new ArrayList<>();
        Consumer<PlayerAuthInputPacket> packetListener = packet -> {};

        Harness(int protocol, int rejectedX) {
            MockServer.reset();
            Server server = MockServer.get();
            server.serverAuthoritativeMovementMode = 1;
            level = Mockito.mock(Level.class);
            BaseFullChunk loaded = Mockito.mock(BaseFullChunk.class);
            Mockito.when(level.isYInRange(64)).thenReturn(true);
            Mockito.when(level.getChunkIfLoaded(0, 0)).thenReturn(loaded);
            Mockito.when(level.getBlock(Mockito.same(loaded), Mockito.anyInt(), Mockito.eq(64),
                    Mockito.eq(0), Mockito.any(BlockLayer.class), Mockito.eq(false))).thenCallRealMethod();
            Mockito.when(level.getBlock(Mockito.same(loaded), Mockito.anyInt(), Mockito.eq(64),
                    Mockito.eq(0), Mockito.anyInt(), Mockito.eq(false))).thenAnswer(invocation -> {
                int layer = invocation.getArgument(4);
                assertTrue(layer == 0 || layer == 1);
                Block block = layer == 0 ? new BlockStone() : new BlockAir();
                block.setComponents(invocation.getArgument(1, Integer.class),
                        invocation.getArgument(2, Integer.class), invocation.getArgument(3, Integer.class));
                block.layer = layer;
                block.level = level;
                return block;
            });
            PluginManager manager = server.getPluginManager();
            Mockito.when(server.getDefaultLevel()).thenReturn(level);
            Mockito.when(level.getBlock(Mockito.any(Vector3.class))).thenAnswer(invocation -> {
                Vector3 position = invocation.getArgument(0);
                BlockStone block = new BlockStone();
                block.setComponents(position.x, position.y, position.z);
                return block;
            });
            Mockito.doAnswer(invocation -> {
                if (invocation.getArgument(0) instanceof DataPacketReceiveEvent event
                        && event.getPacket() instanceof PlayerAuthInputPacket packet) {
                    packetListener.accept(packet);
                }
                if (invocation.getArgument(0) instanceof PlayerInteractEvent event) {
                    trace.add("start:" + event.getBlock().getFloorX());
                }
                return null;
            }).when(manager).callEvent(Mockito.any());

            SourceInterface source = Mockito.mock(SourceInterface.class);
            NetworkPlayerSession session = Mockito.mock(NetworkPlayerSession.class);
            Mockito.when(source.getSession(Mockito.any(InetSocketAddress.class)))
                    .thenReturn(session);
            player = new TestPlayer(source, protocol);
            Mockito.when(level.useBreakOn(Mockito.any(Vector3.class), Mockito.eq(BlockFace.UP),
                    Mockito.any(Item.class), Mockito.same(player), Mockito.eq(true))).thenAnswer(invocation -> {
                Vector3 position = invocation.getArgument(0);
                int x = position.getFloorX();
                breaks.add(x);
                trace.add("break:" + x);
                return x == rejectedX ? null : invocation.getArgument(2);
            });
            Mockito.doCallRealMethod().when(level).sendBlocks(Mockito.any(Player[].class), Mockito.any(Vector3[].class),
                    Mockito.anyInt(), Mockito.any(BlockLayer.class));
            Mockito.doAnswer(invocation -> {
                Player[] recipients = invocation.getArgument(0);
                assertEquals(List.of(player), List.of(recipients));
                assertEquals(UpdateBlockPacket.FLAG_ALL_PRIORITY, (int) invocation.getArgument(2));
                int layer = invocation.getArgument(3);
                assertTrue(layer == 0 || layer == 1);
                Vector3[] positions = invocation.getArgument(1);
                assertEquals(1, positions.length);
                for (Vector3 position : positions) {
                    assertEquals(64, position.getFloorY());
                    assertEquals(0, position.getFloorZ());
                    Block block = assertInstanceOf(Block.class, position);
                    assertEquals(layer, block.layer);
                    assertEquals(layer == 0 ? Block.STONE : Block.AIR, block.getId());
                    (layer == 0 ? restored : restoredLayer1).add(position.getFloorX());
                    restorationOrder.add(position.getFloorX() + ":" + layer);
                }
                return null;
            }).when(level).sendBlocks(Mockito.any(Player[].class), Mockito.any(Vector3[].class),
                    Mockito.anyInt(), Mockito.anyInt());
        }

        void assertRestoredLayers(List<Integer> expected) {
            assertEquals(expected, restoredLayer1,
                    "Layer 1 must restore exactly the rejected positions, without accepted neighbors");
            assertEquals(expected.stream().flatMap(x -> Stream.of(x + ":0", x + ":1")).toList(),
                    restorationOrder, "Each rejected block must restore layer 0 before layer 1");
            Mockito.verify(level, Mockito.never()).sendBlocks(Mockito.any(Player[].class),
                    Mockito.any(Vector3[].class), Mockito.anyInt());
        }
    }

    private static final class TestPlayer extends Player {
        TestPlayer(SourceInterface source, int protocol) {
            super(source, 1L, new InetSocketAddress("127.0.0.1", 19132));
            this.protocol = protocol;
            this.gameVersion = GameVersion.byProtocol(protocol, false);
            this.spawned = true;
            this.loggedIn = true;
            this.loginVerified = true;
            this.gamemode = Player.CREATIVE;
            this.health = 20;
            this.y = 64;
            this.temporalVector = new Vector3();
            this.inventory = Mockito.mock(PlayerInventory.class);
            Item handItem = Item.get(Item.AIR);
            Mockito.when(this.inventory.getItemInHand()).thenReturn(handItem);
            this.adventureSettings = new AdventureSettings(this);
        }

        @Override
        public boolean dataPacket(DataPacket packet) {
            return true;
        }
    }
}
