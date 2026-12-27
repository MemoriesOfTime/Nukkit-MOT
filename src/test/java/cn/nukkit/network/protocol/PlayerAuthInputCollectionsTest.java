package cn.nukkit.network.protocol;

import cn.nukkit.network.protocol.regression.AbstractPacketRegressionTest;
import cn.nukkit.network.protocol.types.AuthInputAction;
import cn.nukkit.network.protocol.types.PlayerActionType;
import cn.nukkit.network.protocol.types.PlayerBlockActionData;
import com.sun.management.ThreadMXBean;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.ClientPlayMode;
import org.cloudburstmc.protocol.bedrock.data.InputInteractionModel;
import org.cloudburstmc.protocol.bedrock.data.InputMode;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.lang.management.ManagementFactory;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class PlayerAuthInputCollectionsTest extends AbstractPacketRegressionTest {

    private static Stream<Arguments> supportedVersions() {
        return filteredVersions(ProtocolInfo.v1_20_0);
    }

    @ParameterizedTest(name = "v{0}")
    @MethodSource("supportedVersions")
    void immutableInputFlagsDoNotPreventDecoding(int protocol) {
        var packet = new PlayerAuthInputPacket();
        Set<AuthInputAction> empty = Set.of();
        packet.setInputData(empty);
        crossEncode(referencePacket(), () -> packet, protocol);
        assertEquals(packet.getCount(), packet.getOffset());
        assertSame(empty, packet.getInputData());
        assertTrue(packet.getInputData().isEmpty());

        var movement = referencePacket();
        movement.getInputData().add(PlayerAuthInputData.UP);
        for (var flags : List.of(empty, Set.of(AuthInputAction.PERFORM_BLOCK_ACTIONS),
                Collections.<AuthInputAction>emptySet())) {
            packet.reuse();
            packet.setInputData(flags);
            crossEncode(movement, () -> packet, protocol);
            assertEquals(packet.getCount(), packet.getOffset());
            assertEquals(Set.of(AuthInputAction.UP), packet.getInputData());
        }
    }

    @Test
    void decodeKeepsMutableInputFlagsSharedWithTheCaller() {
        var packet = new PlayerAuthInputPacket();
        var flags = new HashSet<>(Set.of(AuthInputAction.PERFORM_BLOCK_ACTIONS));
        packet.setInputData(flags);
        var movement = referencePacket();
        movement.getInputData().add(PlayerAuthInputData.UP);
        crossEncode(movement, () -> packet, ProtocolInfo.v1_21_111);
        assertSame(flags, packet.getInputData());
        assertEquals(Set.of(AuthInputAction.UP), flags);
    }

    @ParameterizedTest(name = "v{0}")
    @MethodSource("supportedVersions")
    void ordinaryMovementLeavesTheLegacyActionMapEmptyAndMutable(int protocol) {
        var reference = referencePacket();
        reference.getInputData().add(PlayerAuthInputData.UP);
        PlayerAuthInputPacket packet = crossEncode(reference, PlayerAuthInputPacket::new, protocol);
        assertEquals(packet.getCount(), packet.getOffset());
        assertEquals(123L, packet.getTick());
        assertTrue(packet.getInputData().contains(AuthInputAction.UP));
        assertFalse(packet.hasBlockActionData());
        assertTrue(packet.getBlockActionData().isEmpty());
        assertTrue(packet.getDecodedBlockActions().isEmpty());

        var action = new PlayerBlockActionData(PlayerActionType.START_DESTROY_BLOCK, null, -1);
        assertNull(packet.getBlockActionData().put(action.getAction(), action));
        assertTrue(packet.hasBlockActionData());
        assertSame(action, packet.getBlockActionData().get(action.getAction()));
        assertTrue(packet.getDecodedBlockActions().isEmpty());
    }

    @Tag("perf")
    @Test
    void movementDefersTheLegacyMapAndReplaySnapshotUntilFirstUse() {
        assumeTrue(ManagementFactory.getThreadMXBean() instanceof ThreadMXBean);
        var allocations = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        assumeTrue(allocations.isThreadAllocatedMemorySupported() && allocations.isThreadAllocatedMemoryEnabled());

        var reference = referencePacket();
        reference.getInputData().add(PlayerAuthInputData.UP);
        int protocol = ProtocolInfo.v1_21_111;
        byte[] movement = crossEncode(reference, PlayerAuthInputPacket::new, protocol).getBuffer();
        reference.getInputData().add(PlayerAuthInputData.PERFORM_BLOCK_ACTIONS);
        reference.getPlayerActions().add(referenceAction(1));
        byte[] breaking = crossEncode(reference, PlayerAuthInputPacket::new, protocol).getBuffer();

        var packets = new PlayerAuthInputPacket[2048];
        for (int i = 0; i < packets.length; i++) {
            var packet = new PlayerAuthInputPacket();
            packet.protocol = protocol;
            packet.gameVersion = cn.nukkit.GameVersion.byProtocol(protocol, false);
            packet.setBuffer(movement);
            packet.getUnsignedVarInt();
            packet.decode();
            assertTrue(packet.getDecodedBlockActions().isEmpty());
            assertFalse(packet.hasBlockActionData());
            packets[i] = packet;
        }

        // Each deferred EnumMap needs at least one compressed reference per action type.
        long minMapBytes = (long) packets.length * PlayerActionType.values().length * Integer.BYTES;
        long start = allocations.getCurrentThreadAllocatedBytes();
        for (var packet : packets) {
            packet.getBlockActionData();
        }
        long mapBytes = allocations.getCurrentThreadAllocatedBytes() - start;
        assertTrue(mapBytes >= minMapBytes, "Legacy map was already allocated during movement");

        long first = decodeActionBytes(allocations, packets, breaking);
        long reused = decodeActionBytes(allocations, packets, breaking);
        assertTrue(first - reused >= minMapBytes, "Replay snapshot was already allocated before a block action");
    }

    private static long decodeActionBytes(ThreadMXBean allocations, PlayerAuthInputPacket[] packets, byte[] frame) {
        long start = allocations.getCurrentThreadAllocatedBytes();
        for (var packet : packets) {
            packet.setBuffer(frame, 0);
            packet.getUnsignedVarInt();
            packet.decode();
        }
        return allocations.getCurrentThreadAllocatedBytes() - start;
    }

    @ParameterizedTest(name = "v{0}")
    @MethodSource("supportedVersions")
    void explicitNullOnlyFiltersTheCurrentFrame(int protocol) {
        var reference = referencePacket();
        reference.getInputData().add(PlayerAuthInputData.PERFORM_BLOCK_ACTIONS);
        reference.getPlayerActions().add(referenceAction(1));
        var packet = crossEncode(reference, PlayerAuthInputPacket::new, protocol);
        packet.setBlockActionData(null);
        assertNull(packet.getBlockActionData());
        assertFalse(packet.hasBlockActionData());
        assertTrue(packet.getDecodedBlockActions().isEmpty());

        reference.getPlayerActions().add(referenceAction(2));
        packet.reuse();
        crossEncode(reference, () -> packet, protocol);
        assertEquals(packet.getCount(), packet.getOffset());
        assertEquals(List.of(1, 2), packet.getDecodedBlockActions().stream()
                .map(action -> action.getPosition().getX()).toList());
        assertEquals(2, packet.getBlockActionData().get(PlayerActionType.PREDICT_DESTROY_BLOCK).getPosition().getX());

        packet.reuse();
        crossEncode(referencePacket(), () -> packet, protocol);
        assertEquals(packet.getCount(), packet.getOffset());
        assertFalse(packet.getInputData().contains(AuthInputAction.PERFORM_BLOCK_ACTIONS));
        assertFalse(packet.hasBlockActionData());
        assertTrue(packet.getDecodedBlockActions().isEmpty());
    }

    @Test
    void shallowCloneBeforeFirstDecodeSharesReplayState() {
        var original = new PlayerAuthInputPacket();
        var clone = (PlayerAuthInputPacket) original.clone();
        var reference = referencePacket();
        reference.getInputData().add(PlayerAuthInputData.PERFORM_BLOCK_ACTIONS);
        reference.getPlayerActions().add(referenceAction(1));
        reference.getPlayerActions().add(referenceAction(2));

        crossEncode(reference, () -> clone, ProtocolInfo.v1_26_60);
        assertEquals(clone.getCount(), clone.getOffset());
        assertSame(original.getBlockActionData(), clone.getBlockActionData());
        assertEquals(List.of(1, 2), original.getDecodedBlockActions().stream()
                .map(action -> action.getPosition().getX()).toList());
        assertEquals(original.getDecodedBlockActions(), clone.getDecodedBlockActions());

        crossEncode(referencePacket(), () -> original, ProtocolInfo.v1_26_60);
        assertEquals(original.getCount(), original.getOffset());
        assertTrue(clone.getBlockActionData().isEmpty());
        assertTrue(clone.getDecodedBlockActions().isEmpty());
    }

    private static org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket referencePacket() {
        var packet = new org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket();
        packet.setRotation(Vector3f.ZERO);
        packet.setPosition(Vector3f.from(1.25f, 64, -3.5f));
        packet.setMotion(Vector2f.ZERO);
        packet.setInputMode(InputMode.MOUSE);
        packet.setPlayMode(ClientPlayMode.NORMAL);
        packet.setInputInteractionModel(InputInteractionModel.CROSSHAIR);
        packet.setTick(123L);
        packet.setDelta(Vector3f.ZERO);
        packet.setAnalogMoveVector(Vector2f.ZERO);
        packet.setInteractRotation(Vector2f.ZERO);
        packet.setCameraOrientation(Vector3f.ZERO);
        packet.setRawMoveVector(Vector2f.ZERO);
        return packet;
    }

    private static org.cloudburstmc.protocol.bedrock.data.PlayerBlockActionData referenceAction(int x) {
        var action = new org.cloudburstmc.protocol.bedrock.data.PlayerBlockActionData();
        action.setAction(org.cloudburstmc.protocol.bedrock.data.PlayerActionType.BLOCK_PREDICT_DESTROY);
        action.setBlockPosition(Vector3i.from(x, 64, 0));
        action.setFace(1);
        return action;
    }
}
