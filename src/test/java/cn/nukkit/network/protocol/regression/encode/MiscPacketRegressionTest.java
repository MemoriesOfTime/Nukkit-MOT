package cn.nukkit.network.protocol.regression.encode;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.level.GameRules;
import cn.nukkit.math.Vector3f;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.CompressionProvider;
import cn.nukkit.network.Network;
import cn.nukkit.network.protocol.*;
import cn.nukkit.network.protocol.regression.AbstractPacketRegressionTest;
import cn.nukkit.network.protocol.types.MovementEffectType;
import cn.nukkit.network.protocol.types.ServerAuthMovementMode;
import cn.nukkit.network.protocol.v113.ContainerSetContentPacket_v113;
import cn.nukkit.network.protocol.v113.ProtocolInfo_v113;
import cn.nukkit.utils.Binary;
import cn.nukkit.utils.BinaryStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

public class MiscPacketRegressionTest extends AbstractPacketRegressionTest {

    private static final int LEGACY_PROTOCOL_113 = ProtocolInfo.v1_1_0;
    private static final String LEGACY_113_MOVE_PLAYER_HEX =
            "0B0000A03F00008042000020C0000048410000624200000A42000163";
    private static final String LEGACY_113_START_GAME_HEX =
            "0202060000A03F00008142000070C0000028410000A241540204080A14400F0101000000803E0000003F01000008776F726C642D696405526574726F00";
    private static final String LEGACY_113_CONTAINER_SET_CONTENT_HEX = "00160000";
    private static final java.util.UUID LEGACY_PLAYER_LIST_UUID =
            java.util.UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static Network network;

    @BeforeAll
    static void setUp() {
        MockServer.init();
        network = new Network(MockServer.get());
        org.mockito.Mockito.lenient().when(MockServer.get().getNetwork()).thenReturn(network);
    }

    @Test
    void testLegacy113LoginPacketBatchDecodesWhenPlayerProtocolUnknown() {
        Player player = org.mockito.Mockito.mock(Player.class);
        player.protocol = Integer.MAX_VALUE;

        byte[] skinBytes = new byte[64 * 32 * 4];
        java.util.UUID clientUuid = java.util.UUID.fromString("12345678-1234-5678-9abc-def012345678");
        byte[] batchPayload = buildLegacy113LoginBatch("TestUser", clientUuid, 12345L, skinBytes);

        var packets = new ArrayList<DataPacket>();
        assertTrue(network.processBatch(batchPayload, packets, CompressionProvider.NONE, 7, player));
        assertEquals(1, packets.size());
        assertInstanceOf(LoginPacket.class, packets.get(0));

        LoginPacket loginPacket = (LoginPacket) packets.get(0);
        assertEquals(ProtocolInfo.v1_1_0, loginPacket.getProtocol());
        assertEquals("TestUser", loginPacket.username);
        assertEquals(clientUuid, loginPacket.clientUUID);
        assertEquals(12345L, loginPacket.clientId);
        assertNotNull(loginPacket.skin);
        assertEquals("legacy-skin", loginPacket.skin.getSkinId());
        assertEquals(64, loginPacket.skin.getSkinData().width);
        assertEquals(32, loginPacket.skin.getSkinData().height);
    }

    // Real-world MCPE 1.1.x clients ride RakNet protocol 8 (same as MCPE 1.2-1.5) but keep
    // the 1-byte inner batch header, so the header width cannot be inferred from the RakNet
    // version alone. Guards the regression from issue #927.
    @Test
    void testLegacy113LoginPacketBatchDecodesOnRakNet8WhenPlayerProtocolUnknown() {
        Player player = org.mockito.Mockito.mock(Player.class);
        player.protocol = Integer.MAX_VALUE;

        byte[] skinBytes = new byte[64 * 32 * 4];
        java.util.UUID clientUuid = java.util.UUID.fromString("12345678-1234-5678-9abc-def012345678");
        byte[] batchPayload = buildLegacy113LoginBatch("TestUser", clientUuid, 12345L, skinBytes);

        var packets = new ArrayList<DataPacket>();
        assertTrue(network.processBatch(batchPayload, packets, CompressionProvider.NONE, 8, player));
        assertEquals(1, packets.size());
        assertInstanceOf(LoginPacket.class, packets.get(0));

        LoginPacket loginPacket = (LoginPacket) packets.get(0);
        assertEquals(ProtocolInfo.v1_1_0, loginPacket.getProtocol());
        assertEquals("TestUser", loginPacket.username);
        assertEquals(clientUuid, loginPacket.clientUUID);
        assertEquals(12345L, loginPacket.clientId);
        assertNotNull(loginPacket.skin);
        assertEquals("legacy-skin", loginPacket.skin.getSkinId());
        assertEquals(64, loginPacket.skin.getSkinData().width);
        assertEquals(32, loginPacket.skin.getSkinData().height);
    }

    // The first login batch is decoded on the RakNet event loop before the main-thread tick
    // creates the Player (session.setPlayer), so player == null is the common pre-login state;
    // it must be sniffed the same way as an un-negotiated player.
    @Test
    void testLegacy113LoginPacketBatchDecodesOnRakNet8BeforePlayerCreated() {
        byte[] skinBytes = new byte[64 * 32 * 4];
        java.util.UUID clientUuid = java.util.UUID.fromString("12345678-1234-5678-9abc-def012345678");
        byte[] batchPayload = buildLegacy113LoginBatch("TestUser", clientUuid, 12345L, skinBytes);

        var packets = new ArrayList<DataPacket>();
        assertTrue(network.processBatch(batchPayload, packets, CompressionProvider.NONE, 8, null));
        assertEquals(1, packets.size());
        assertInstanceOf(LoginPacket.class, packets.get(0));
        assertEquals(ProtocolInfo.v1_1_0, ((LoginPacket) packets.get(0)).getProtocol());
    }

    // 1.2-1.5 clients share RakNet 8 with 1.0/1.1: the null-player sniff must not misread
    // their 3-byte-header login as 1-byte.
    @Test
    void testLegacy137LoginPacketBatchDecodesOnRakNet8BeforePlayerCreated() {
        byte[] skinBytes = new byte[64 * 32 * 4];
        java.util.UUID clientUuid = java.util.UUID.fromString("87654321-4321-8765-cba9-876543210fed");
        byte[] batchPayload = buildLoginBatchSince137(ProtocolInfo.v1_2_0, clientUuid, skinBytes);

        var packets = new ArrayList<DataPacket>();
        assertTrue(network.processBatch(batchPayload, packets, CompressionProvider.NONE, 8, null));
        assertEquals(1, packets.size());
        assertInstanceOf(LoginPacket.class, packets.get(0));
        assertEquals(ProtocolInfo.v1_2_0, ((LoginPacket) packets.get(0)).getProtocol());
    }

    private static List<DataPacket> decodeInMixedMode(byte[] batch, int raknetProtocol, Player player) {
        boolean previous = MockServer.get().netEaseMode;
        MockServer.get().netEaseMode = true;
        try {
            var packets = new ArrayList<DataPacket>();
            assertTrue(network.processBatch(batch, packets, CompressionProvider.NONE, raknetProtocol, player));
            return packets;
        } finally {
            MockServer.get().netEaseMode = previous;
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {138, 260})
    void unsupportedLegacyLoginPreservesProtocolForDisconnect(int protocol) {
        assertFalse(ProtocolInfo.SUPPORTED_PROTOCOLS.contains(protocol));
        byte[] batch = buildLoginBatchSince137(protocol, LEGACY_PLAYER_LIST_UUID, new byte[64 * 32 * 4]);
        var packets = decodeInMixedMode(batch, 8, null);
        var login = assertInstanceOf(LoginPacket.class, packets.get(0));
        assertEquals(protocol, login.getProtocol());

        var disconnect = new DisconnectPacket();
        disconnect.protocol = login.getProtocol();
        disconnect.gameVersion = login.getGameVersion();
        disconnect.message = "old";
        disconnect.encode();
        assertArrayEquals(new byte[]{DisconnectPacket.NETWORK_ID, 0, 0, 0, 3, 'o', 'l', 'd'}, disconnect.getBuffer());
    }

    @ParameterizedTest
    @ValueSource(ints = {ProtocolInfo.v1_1_0, ProtocolInfo.v1_2_0, ProtocolInfo.v1_5_0})
    void legacyLoginDeterminesHeaderForFollowingFramesInMixedMode(int protocol) {
        var batch = new BinaryStream();
        byte[] skin = new byte[64 * 32 * 4];
        if (protocol == ProtocolInfo.v1_1_0) {
            batch.put(buildLegacy113LoginBatch("TestUser113", LEGACY_PLAYER_LIST_UUID, 54321L, skin));
            batch.putByteArray(new byte[]{SetPlayerGameTypePacket.NETWORK_ID, 2});
            batch.putByteArray(new byte[]{ProtocolInfo_v113.CONTAINER_CLOSE_PACKET, 7});
        } else {
            batch.put(buildLoginBatchSince137(protocol, LEGACY_PLAYER_LIST_UUID, skin));
            batch.putByteArray(new byte[]{SetPlayerGameTypePacket.NETWORK_ID, 0, 0, 2});
            batch.putByteArray(new byte[]{ContainerClosePacket.NETWORK_ID, 0, 0, 7});
        }
        var packets = decodeInMixedMode(batch.getBuffer(), 8, null);
        assertEquals(protocol, assertInstanceOf(LoginPacket.class, packets.get(0)).getProtocol());
        assertEquals(1, assertInstanceOf(SetPlayerGameTypePacket.class, packets.get(1)).gamemode);
        assertEquals(7, assertInstanceOf(ContainerClosePacket.class, packets.get(2)).windowId);
        assertEquals(protocol, packets.get(2).protocol);
    }

    @ParameterizedTest
    @ValueSource(ints = {ProtocolInfo.v1_6_0_5, ProtocolInfo.v1_6_0, ProtocolInfo.v1_7_0, ProtocolInfo.v1_20_50})
    void rakNet8KeepsVarIntHeadersAfterModernStandardLogin(int protocol) {
        byte[] firstBatch = buildLoginBatchSince137(protocol, LEGACY_PLAYER_LIST_UUID, new byte[64 * 32 * 4]);
        var login = assertInstanceOf(LoginPacket.class, decodeInMixedMode(firstBatch, 8, null).get(0));
        assertEquals(protocol, login.getProtocol());
        assertSame(GameVersion.byProtocol(protocol, false), login.getGameVersion());

        Player player = org.mockito.Mockito.mock(Player.class);
        player.protocol = login.getProtocol();
        org.mockito.Mockito.when(player.getGameVersion()).thenReturn(login.getGameVersion());

        byte[] batch = {1, ClientToServerHandshakePacket.NETWORK_ID, 4, PlayerHotbarPacket.NETWORK_ID, 5, 0, 1};
        var packets = decodeInMixedMode(batch, 8, player);
        assertInstanceOf(ClientToServerHandshakePacket.class, packets.get(0));
        var hotbar = assertInstanceOf(PlayerHotbarPacket.class, packets.get(1));
        assertSame(login.getGameVersion(), hotbar.gameVersion);
        assertEquals(5, hotbar.selectedHotbarSlot);
    }

    @ParameterizedTest
    @ValueSource(ints = {9, 10, 11})
    void modernRakNetKeepsStandardVersionInMixedMode(int raknetProtocol) {
        Player player = org.mockito.Mockito.mock(Player.class);
        player.protocol = ProtocolInfo.v1_20_50;
        var batch = new BinaryStream();
        batch.putByteArray(new byte[]{PlayerHotbarPacket.NETWORK_ID, 5, 0, 1});
        var packets = decodeInMixedMode(batch.getBuffer(), raknetProtocol, player);
        assertSame(GameVersion.V1_20_50, packets.get(0).gameVersion);
    }

    @Test
    void netEaseUsesVarIntHeadersBeforeAndAfterNegotiation() {
        // VarInt packet ID 193 followed by big-endian protocol 860.
        byte[] settings = {6, (byte) 0xc1, 1, 0, 0, 3, 0x5c};
        var packets = decodeInMixedMode(settings, 8, null);
        var request = assertInstanceOf(RequestNetworkSettingsPacket.class, packets.get(0));
        assertEquals(GameVersion.V1_21_124_NETEASE.getProtocol(), request.protocolVersion);

        Player player = org.mockito.Mockito.mock(Player.class);
        player.protocol = request.protocolVersion;
        org.mockito.Mockito.when(player.getGameVersion()).thenReturn(GameVersion.V1_21_124_NETEASE);
        byte[] hotbar = {4, PlayerHotbarPacket.NETWORK_ID, 5, 0, 1};
        var packet = decodeInMixedMode(hotbar, 8, player).get(0);
        assertEquals(5, assertInstanceOf(PlayerHotbarPacket.class, packet).selectedHotbarSlot);
    }

    @Test
    void rakNet8DoesNotPublishFallbackVersionBeforeLoginDispatch() {
        Player player = org.mockito.Mockito.mock(Player.class);
        player.protocol = Integer.MAX_VALUE;
        byte[] batch = buildLegacy113LoginBatch("TestUser113", LEGACY_PLAYER_LIST_UUID, 54321L, new byte[64 * 32 * 4]);
        var packets = decodeInMixedMode(batch, 8, player);
        assertEquals(ProtocolInfo.v1_1_0, assertInstanceOf(LoginPacket.class, packets.get(0)).getProtocol());
        assertEquals(Integer.MAX_VALUE, player.protocol);
    }

    @Test
    void rakNet8ResolvesNetEaseVersionBeforeReadingHeaderWhenOnlyProtocolIsKnown() {
        Player player = org.mockito.Mockito.mock(Player.class);
        player.protocol = GameVersion.V1_21_124_NETEASE.getProtocol();
        byte[] hotbar = {4, PlayerHotbarPacket.NETWORK_ID, 5, 0, 1};
        var packet = decodeInMixedMode(hotbar, 8, player).get(0);
        assertSame(GameVersion.V1_21_124_NETEASE, packet.gameVersion);
        assertEquals(5, assertInstanceOf(PlayerHotbarPacket.class, packet).selectedHotbarSlot);
    }

    @Test
    void rejectsTruncatedThreeByteHeader() {
        Player player = org.mockito.Mockito.mock(Player.class);
        player.protocol = ProtocolInfo.v1_2_0;
        byte[] batch = {2, ClientToServerHandshakePacket.NETWORK_ID, 0};
        var result = network.processBatchMeasured(batch, new ArrayList<>(), CompressionProvider.NONE, 8, player, false);
        assertInstanceOf(java.net.ProtocolException.class, result.failure());
    }

    @Test
    void testLegacy137LoginPacketBatchDecodesWhenPlayerProtocolUnknown() {
        Player player = org.mockito.Mockito.mock(Player.class);
        player.protocol = Integer.MAX_VALUE;

        byte[] skinBytes = new byte[64 * 32 * 4];
        java.util.UUID clientUuid = java.util.UUID.fromString("87654321-4321-8765-cba9-876543210fed");
        byte[] batchPayload = buildLoginBatchSince137(ProtocolInfo.v1_2_0, clientUuid, skinBytes);

        var packets = new ArrayList<DataPacket>();
        assertTrue(network.processBatch(batchPayload, packets, CompressionProvider.NONE, 8, player));
        assertEquals(1, packets.size());
        assertInstanceOf(LoginPacket.class, packets.get(0));

        LoginPacket loginPacket = (LoginPacket) packets.get(0);
        assertEquals(ProtocolInfo.v1_2_0, loginPacket.getProtocol());
        assertEquals("TestUser137", loginPacket.username);
        assertEquals(clientUuid, loginPacket.clientUUID);
        assertEquals(54321L, loginPacket.clientId);
        assertNotNull(loginPacket.skin);
        assertEquals("legacy137-skin", loginPacket.skin.getSkinId());
        assertEquals(64, loginPacket.skin.getSkinData().width);
        assertEquals(32, loginPacket.skin.getSkinData().height);
    }

    static Stream<Arguments> versionsFrom313to799() {
        // RiderJumpPacket was removed in v800
        return filteredVersionsRange(313, 799);
    }

    static Stream<Arguments> versionsFrom313() {
        return filteredVersions(313);
    }

    static Stream<Arguments> versionsFrom354() {
        return filteredVersions(354);
    }

    static Stream<Arguments> versionsFrom388() {
        return filteredVersions(388);
    }

    static Stream<Arguments> versionsFrom407() {
        return filteredVersions(407);
    }

    static Stream<Arguments> versionsFrom503() {
        return filteredVersions(503);
    }

    static Stream<Arguments> versionsFrom685() {
        return filteredVersions(685);
    }

    static Stream<Arguments> versionsFrom575() {
        return filteredVersions(575);
    }

    static Stream<Arguments> versionsFrom748() {
        return filteredVersions(748);
    }

    static Stream<Arguments> versionsFrom748ToV898() {
        return filteredVersionsRange(748, ProtocolInfo.v1_21_130);
    }

    static Stream<Arguments> versionsFrom748to818() {
        // SetMovementAuthorityPacket only exists in v748-v818
        return filteredVersionsRange(748, 818);
    }

    static Stream<Arguments> versionsFrom800() {
        return filteredVersions(800);
    }

    private static String encodeLegacy113BodyHex(DataPacket packet) {
        packet.encode();
        byte[] raw = packet.getBuffer();
        return Binary.bytesToHexString(Binary.subBytes(raw, 1, raw.length - 1));
    }

    private static byte[] buildLegacy113LoginBatch(String username, java.util.UUID clientUuid, long clientId, byte[] skinBytes) {
        String authJwt = fakeJwt("{\"extraData\":{\"displayName\":\"" + username + "\",\"identity\":\"" + clientUuid + "\"}}");
        String authPayload = "{\"chain\":[\"" + authJwt + "\"]}";
        String skinJwt = fakeJwt("{\"ClientRandomId\":" + clientId
                + ",\"SkinId\":\"legacy-skin\",\"SkinData\":\""
                + Base64.getEncoder().encodeToString(skinBytes) + "\"}");

        BinaryStream loginPayload = new BinaryStream();
        byte[] authBytes = authPayload.getBytes(StandardCharsets.UTF_8);
        byte[] skinTokenBytes = skinJwt.getBytes(StandardCharsets.UTF_8);
        loginPayload.putLInt(authBytes.length);
        loginPayload.put(authBytes);
        loginPayload.putLInt(skinTokenBytes.length);
        loginPayload.put(skinTokenBytes);

        BinaryStream loginPacket = new BinaryStream();
        loginPacket.putInt(ProtocolInfo.v1_1_0);
        loginPacket.putByte((byte) 0); // gameEdition
        loginPacket.putByteArray(loginPayload.getBuffer());

        BinaryStream rawPacket = new BinaryStream();
        rawPacket.putByte(LoginPacket.NETWORK_ID);
        rawPacket.put(loginPacket.getBuffer());

        BinaryStream batch = new BinaryStream();
        batch.putByteArray(rawPacket.getBuffer());
        return batch.getBuffer();
    }

    public static byte[] buildLoginBatchSince137(int protocol, UUID clientUuid, byte[] skinBytes) {
        String authJwt = fakeJwt("{\"extraData\":{\"displayName\":\"TestUser137\",\"identity\":\"" + clientUuid + "\"}}");
        String authPayload = "{\"chain\":[\"" + authJwt + "\"]}";
        String skinJwt = fakeJwt("{\"ClientRandomId\":54321,\"SkinId\":\"legacy137-skin\",\"SkinData\":\""
                + Base64.getEncoder().encodeToString(skinBytes) + "\"}");

        BinaryStream loginPayload = new BinaryStream();
        byte[] authBytes = authPayload.getBytes(StandardCharsets.UTF_8);
        byte[] skinTokenBytes = skinJwt.getBytes(StandardCharsets.UTF_8);
        loginPayload.putLInt(authBytes.length);
        loginPayload.put(authBytes);
        loginPayload.putLInt(skinTokenBytes.length);
        loginPayload.put(skinTokenBytes);

        BinaryStream loginPacket = new BinaryStream();
        loginPacket.putInt(protocol);
        loginPacket.putByteArray(loginPayload.getBuffer());

        BinaryStream rawPacket = new BinaryStream();
        rawPacket.putByte(LoginPacket.NETWORK_ID);
        if (protocol <= ProtocolInfo.v1_5_0) {
            rawPacket.putShort(0);
        }
        rawPacket.put(loginPacket.getBuffer());

        BinaryStream batch = new BinaryStream();
        batch.putByteArray(rawPacket.getBuffer());
        return batch.getBuffer();
    }

    private static String fakeJwt(String payloadJson) {
        return encodeBase64("{}") + "." + encodeBase64(payloadJson) + ".signature";
    }

    private static String encodeBase64(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void testMovePlayerPacketLegacy113MatchesGenisysProHex() {
        var nukkitPacket = new MovePlayerPacket();
        nukkitPacket.protocol = LEGACY_PROTOCOL_113;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(LEGACY_PROTOCOL_113, false);
        nukkitPacket.eid = 11;
        nukkitPacket.x = 1.25f;
        nukkitPacket.y = 64.0f;
        nukkitPacket.z = -2.5f;
        nukkitPacket.pitch = 12.5f;
        nukkitPacket.yaw = 56.5f;
        nukkitPacket.headYaw = 34.5f;
        nukkitPacket.mode = MovePlayerPacket.MODE_NORMAL;
        nukkitPacket.onGround = true;
        nukkitPacket.ridingEid = 99;

        assertEquals(LEGACY_113_MOVE_PLAYER_HEX, encodeLegacy113BodyHex(nukkitPacket));
    }

    @Test
    void testMovePlayerPacketLegacy113DecodesGenisysProHex() {
        var nukkitPacket = new MovePlayerPacket();
        nukkitPacket.protocol = LEGACY_PROTOCOL_113;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(LEGACY_PROTOCOL_113, false);
        nukkitPacket.setBuffer(Binary.hexStringToBytes(LEGACY_113_MOVE_PLAYER_HEX));
        nukkitPacket.decode();

        assertEquals(11, nukkitPacket.eid);
        assertEquals(1.25f, nukkitPacket.x);
        assertEquals(64.0f, nukkitPacket.y);
        assertEquals(-2.5f, nukkitPacket.z);
        assertEquals(12.5f, nukkitPacket.pitch);
        assertEquals(56.5f, nukkitPacket.yaw);
        assertEquals(34.5f, nukkitPacket.headYaw);
        assertEquals(MovePlayerPacket.MODE_NORMAL, nukkitPacket.mode);
        assertTrue(nukkitPacket.onGround);
        assertEquals(99, nukkitPacket.ridingEid);
    }

    @Test
    void testStartGamePacketLegacy113MatchesGenisysProHex() {
        var nukkitPacket = new StartGamePacket();
        nukkitPacket.protocol = LEGACY_PROTOCOL_113;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(LEGACY_PROTOCOL_113, false);
        nukkitPacket.entityUniqueId = 1;
        nukkitPacket.entityRuntimeId = 2;
        nukkitPacket.playerGamemode = 3;
        nukkitPacket.x = 1.25f;
        nukkitPacket.y = 64.5f;
        nukkitPacket.z = -3.75f;
        nukkitPacket.pitch = 10.5f;
        nukkitPacket.yaw = 20.25f;
        nukkitPacket.seed = 42;
        nukkitPacket.dimension = 1;
        nukkitPacket.generator = 2;
        nukkitPacket.worldGamemode = 4;
        nukkitPacket.difficulty = 5;
        nukkitPacket.spawnX = 10;
        nukkitPacket.spawnY = 64;
        nukkitPacket.spawnZ = -8;
        nukkitPacket.hasAchievementsDisabled = true;
        nukkitPacket.dayCycleStopTime = -1;
        nukkitPacket.eduMode = false;
        nukkitPacket.rainLevel = 0.25f;
        nukkitPacket.lightningLevel = 0.5f;
        nukkitPacket.commandsEnabled = true;
        nukkitPacket.isTexturePacksRequired = false;
        nukkitPacket.gameRules = new GameRules();
        nukkitPacket.levelId = "world-id";
        nukkitPacket.worldName = "Retro";
        nukkitPacket.premiumWorldTemplateId = "";

        assertEquals(LEGACY_113_START_GAME_HEX, encodeLegacy113BodyHex(nukkitPacket));
    }

    @Test
    void testContainerSetContentPacketLegacy113MatchesGenisysProEntityIdEncoding() {
        var nukkitPacket = new ContainerSetContentPacket_v113();
        nukkitPacket.protocol = LEGACY_PROTOCOL_113;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(LEGACY_PROTOCOL_113, false);
        nukkitPacket.windowid = ContainerSetContentPacket_v113.SPECIAL_INVENTORY;
        nukkitPacket.eid = 11;
        nukkitPacket.slots = cn.nukkit.item.Item.EMPTY_ARRAY;
        nukkitPacket.hotbar = new int[0];

        assertEquals(LEGACY_113_CONTAINER_SET_CONTENT_HEX, encodeLegacy113BodyHex(nukkitPacket));
    }

    @Test
    void testContainerSetContentPacketLegacy113DecodesLegacyEntityIdEncoding() {
        var nukkitPacket = new ContainerSetContentPacket_v113();
        nukkitPacket.protocol = LEGACY_PROTOCOL_113;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(LEGACY_PROTOCOL_113, false);
        nukkitPacket.setBuffer(Binary.hexStringToBytes(LEGACY_113_CONTAINER_SET_CONTENT_HEX));
        nukkitPacket.decode();

        assertEquals(ContainerSetContentPacket_v113.SPECIAL_INVENTORY, nukkitPacket.windowid);
        assertEquals(11, nukkitPacket.eid);
        assertEquals(0, nukkitPacket.slots.length);
        assertEquals(0, nukkitPacket.hotbar.length);
    }

    @Test
    void testContainerOpenPacketLegacy113UsesSignedVarLongEntityId() {
        var nukkitPacket = new cn.nukkit.network.protocol.ContainerOpenPacket();
        nukkitPacket.protocol = LEGACY_PROTOCOL_113;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(LEGACY_PROTOCOL_113, false);
        nukkitPacket.windowId = 11;
        nukkitPacket.type = 0;
        nukkitPacket.x = 10;
        nukkitPacket.y = 64;
        nukkitPacket.z = -8;
        nukkitPacket.entityId = -1;

        // 1.1.5 client reads windowId/type bytes, NetworkBlockPosition, then EntityUniqueID as
        // a zig-zag var-long (-1 => 0x01). A raw unsigned var-int would decode as -2147483648 and
        // send the client down its entity-container path, where fetchEntity() returning null traps.
        assertEquals("0B0014400F01", encodeLegacy113BodyHex(nukkitPacket));
    }

    @Test
    void testLegacy113RuntimeEntityIdsUseUnsignedVarLong() {
        var addPainting = new AddPaintingPacket();
        addPainting.protocol = LEGACY_PROTOCOL_113;
        addPainting.gameVersion = cn.nukkit.GameVersion.byProtocol(LEGACY_PROTOCOL_113, false);
        addPainting.entityUniqueId = 11;
        addPainting.entityRuntimeId = 20;
        addPainting.title = "";
        assertTrue(encodeLegacy113BodyHex(addPainting).startsWith("1614"));

        var setEntityData = new SetEntityDataPacket();
        setEntityData.protocol = LEGACY_PROTOCOL_113;
        setEntityData.gameVersion = cn.nukkit.GameVersion.byProtocol(LEGACY_PROTOCOL_113, false);
        setEntityData.eid = 11;
        setEntityData.metadata = new cn.nukkit.entity.data.EntityMetadata();
        assertTrue(encodeLegacy113BodyHex(setEntityData).startsWith("0B"));

        var updateAttributes = new UpdateAttributesPacket();
        updateAttributes.protocol = LEGACY_PROTOCOL_113;
        updateAttributes.gameVersion = cn.nukkit.GameVersion.byProtocol(LEGACY_PROTOCOL_113, false);
        updateAttributes.entityId = 11;
        assertTrue(encodeLegacy113BodyHex(updateAttributes).startsWith("0B"));

        var moveEntity = new MoveEntityAbsolutePacket();
        moveEntity.protocol = LEGACY_PROTOCOL_113;
        moveEntity.gameVersion = cn.nukkit.GameVersion.byProtocol(LEGACY_PROTOCOL_113, false);
        moveEntity.eid = 11;
        assertTrue(encodeLegacy113BodyHex(moveEntity).startsWith("0B"));
    }

    @Test
    void testPlayerListPacketLegacy113UsesLegacyEntityIdEncoding() {
        var skin = new cn.nukkit.entity.data.Skin();
        skin.setSkinId("legacy-test-skin");
        skin.setSkinData(new byte[cn.nukkit.entity.data.Skin.DOUBLE_SKIN_SIZE]);
        skin.setGeometryData("{\"marker\":\"geometry-must-not-be-sent\"}");

        var nukkitPacket = new PlayerListPacket();
        nukkitPacket.protocol = LEGACY_PROTOCOL_113;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(LEGACY_PROTOCOL_113, false);
        nukkitPacket.type = PlayerListPacket.TYPE_ADD;
        nukkitPacket.entries = new PlayerListPacket.Entry[]{
                new PlayerListPacket.Entry(LEGACY_PLAYER_LIST_UUID, 11, "Tester", skin, "xbox-id-must-not-be-sent")
        };

        byte[] body = Binary.hexStringToBytes(encodeLegacy113BodyHex(nukkitPacket));
        BinaryStream in = new BinaryStream(body);
        assertEquals(PlayerListPacket.TYPE_ADD, in.getByte());
        assertEquals(1, in.getUnsignedVarInt());
        assertEquals(LEGACY_PLAYER_LIST_UUID, in.getUUID());
        assertEquals(11, in.getVarLong());
        assertEquals("Tester", in.getString());
        assertEquals("Standard_Custom", in.getString());
        assertEquals(cn.nukkit.entity.data.Skin.DOUBLE_SKIN_SIZE, in.getByteArray().length);
        assertEquals(body.length, in.getOffset(),
                "1.1 PlayerList ADD must end after the skin payload; no xbox id or geometry is written");
        assertFalse(new String(body, StandardCharsets.ISO_8859_1).contains("xbox-id-must-not-be-sent"));
        assertFalse(new String(body, StandardCharsets.ISO_8859_1).contains("geometry-must-not-be-sent"));
    }

    @Test
    void testPlayerListPacketLegacy113FallsBackToSteveForHdSkin() {
        var skin = new cn.nukkit.entity.data.Skin();
        skin.setSkinId("legacy-hd-skin");
        skin.setSkinData(new byte[cn.nukkit.entity.data.Skin.SKIN_128_128_SIZE]);

        var nukkitPacket = new PlayerListPacket();
        nukkitPacket.protocol = LEGACY_PROTOCOL_113;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(LEGACY_PROTOCOL_113, false);
        nukkitPacket.type = PlayerListPacket.TYPE_ADD;
        nukkitPacket.entries = new PlayerListPacket.Entry[]{
                new PlayerListPacket.Entry(LEGACY_PLAYER_LIST_UUID, 11, "HDSkin", skin)
        };

        byte[] body = Binary.hexStringToBytes(encodeLegacy113BodyHex(nukkitPacket));
        BinaryStream in = new BinaryStream(body);
        in.getByte();
        in.getUnsignedVarInt();
        in.getUUID();
        in.getVarLong();
        in.getString();
        assertEquals("Standard_Steve", in.getString());
        assertEquals(cn.nukkit.entity.data.Skin.DOUBLE_SKIN_SIZE, in.getByteArray().length);
        assertEquals(body.length, in.getOffset());
    }

    @Test
    void testLevelSoundEventV2UsesDedicatedPacketClassInPool() {
        int v2Id = ProtocolInfo.toNewProtocolID(ProtocolInfo.LEVEL_SOUND_EVENT_PACKET_V2);
        var pool = network.getPacketPool(GameVersion.V1_8_0);
        assertInstanceOf(LevelSoundEventPacketV2.class, pool.getPacket(v2Id));
        assertEquals(v2Id, pool.getPacketId(LevelSoundEventPacketV2.class));

        int modernId = ProtocolInfo.toNewProtocolID(ProtocolInfo.LEVEL_SOUND_EVENT_PACKET);
        assertInstanceOf(LevelSoundEventPacket.class, pool.getPacket(modernId));
        assertEquals(modernId, pool.getPacketId(LevelSoundEventPacket.class));
    }

    @ParameterizedTest(name = "GameRulesChangedPacket v{0}")
    @MethodSource("versionsFrom313")
    void testGameRulesChangedPacket(int protocolVersion) {
        var nukkitPacket = new GameRulesChangedPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.gameRules = new GameRules();
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.GameRulesChangedPacket.class);

        assertNotNull(cbPacket.getGameRules());
    }

    @ParameterizedTest(name = "AvailableEntityIdentifiersPacket v{0}")
    @MethodSource("versionsFrom313")
    void testAvailableEntityIdentifiersPacket(int protocolVersion) {
        var nukkitPacket = new AvailableEntityIdentifiersPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.AvailableEntityIdentifiersPacket.class);

        assertNotNull(cbPacket);
    }

    @ParameterizedTest(name = "BiomeDefinitionListPacket v{0}")
    @MethodSource("versionsFrom313to799")
    void testBiomeDefinitionListPacket(int protocolVersion) {
        var nukkitPacket = new BiomeDefinitionListPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.BiomeDefinitionListPacket.class);

        assertNotNull(cbPacket);
    }

    @ParameterizedTest(name = "RiderJumpPacket v{0}")
    @MethodSource("versionsFrom313to799")
    void testRiderJumpPacket(int protocolVersion) {
        var nukkitPacket = new RiderJumpPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.jumpStrength = 5;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.RiderJumpPacket.class);

        assertEquals(5, cbPacket.getJumpStrength());
    }

    @ParameterizedTest(name = "ResourcePacksInfoPacket v{0}")
    @MethodSource("versionsFrom313")
    void testResourcePacksInfoPacket(int protocolVersion) {
        var nukkitPacket = new ResourcePacksInfoPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.ResourcePacksInfoPacket.class);

        assertFalse(cbPacket.isForcedToAccept());
    }

    @ParameterizedTest(name = "ResourcePackStackPacket v{0}")
    @MethodSource("versionsFrom313")
    void testResourcePackStackPacket(int protocolVersion) {
        var nukkitPacket = new ResourcePackStackPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.ResourcePackStackPacket.class);

        assertFalse(cbPacket.isForcedToAccept());
        if (protocolVersion >= 388) {
            assertEquals("*", cbPacket.getGameVersion());
        }
    }

    @Test
    void testBiomeDefinitionListPacketV2168WithDefinitions() throws Exception {
        var nukkitPacket = new BiomeDefinitionListPacket();
        nukkitPacket.protocol = ProtocolInfo.v1_26_40;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(ProtocolInfo.v1_26_40, false);

        var gson = new com.google.gson.GsonBuilder()
                .registerTypeAdapter(java.awt.Color.class, new com.google.gson.TypeAdapter<java.awt.Color>() {
                    @Override
                    public void write(com.google.gson.stream.JsonWriter out, java.awt.Color color) {
                    }

                    @Override
                    public java.awt.Color read(com.google.gson.stream.JsonReader in) throws java.io.IOException {
                        if (in.peek() == com.google.gson.stream.JsonToken.NULL) {
                            in.nextNull();
                            return null;
                        }
                        int r = 0, g = 0, b = 0, a = 255;
                        in.beginObject();
                        while (in.hasNext()) {
                            switch (in.nextName()) {
                                case "r" -> r = in.nextInt();
                                case "g" -> g = in.nextInt();
                                case "b" -> b = in.nextInt();
                                case "a" -> a = in.nextInt();
                                default -> in.skipValue();
                            }
                        }
                        in.endObject();
                        return new java.awt.Color(r, g, b, a);
                    }
                })
                .registerTypeAdapter(cn.nukkit.block.Block.class, new com.google.gson.JsonDeserializer<cn.nukkit.block.Block>() {
                    @Override
                    public cn.nukkit.block.Block deserialize(com.google.gson.JsonElement json, java.lang.reflect.Type typeOfT,
                                                              com.google.gson.JsonDeserializationContext context) {
                        com.google.gson.JsonObject obj = json.getAsJsonObject();
                        return cn.nukkit.block.Block.get(obj.get("id").getAsInt(), obj.get("meta").getAsInt());
                    }
                })
                .create();
        var definitions = gson.fromJson(
                cn.nukkit.utils.Utils.loadJsonResource("biome/stripped_biome_definitions_844.json"),
                new com.google.gson.reflect.TypeToken<java.util.LinkedHashMap<String,
                        cn.nukkit.network.protocol.types.biome.BiomeDefinitionData>>() {}.getType());
        var field = BiomeDefinitionListPacket.class.getDeclaredField("biomeDefinitions");
        field.setAccessible(true);
        field.set(nukkitPacket, definitions);

        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.BiomeDefinitionListPacket.class);
        assertNotNull(cbPacket);
    }

    @Test
    void testResourcePacksInfoPacketV2168WithPackEntry() {
        var nukkitPacket = new ResourcePacksInfoPacket();
        nukkitPacket.protocol = ProtocolInfo.v1_26_40;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(ProtocolInfo.v1_26_40, false);
        nukkitPacket.resourcePackEntries = new cn.nukkit.resourcepacks.ResourcePack[]{testResourcePack()};
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.ResourcePacksInfoPacket.class);
        assertNotNull(cbPacket);
        assertEquals(1, cbPacket.getResourcePackInfos().size());
        assertEquals("1.0.0", cbPacket.getResourcePackInfos().get(0).getPackVersion());
    }

    @Test
    void testResourcePackStackPacketV2168WithPackEntry() {
        var nukkitPacket = new ResourcePackStackPacket();
        nukkitPacket.protocol = ProtocolInfo.v1_26_40;
        nukkitPacket.resourcePackStack = new cn.nukkit.resourcepacks.ResourcePack[]{testResourcePack()};
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.ResourcePackStackPacket.class);
        assertNotNull(cbPacket);
    }

    @Test
    void testGameRulesChangedPacketV2168WithRules() {
        var nukkitPacket = new GameRulesChangedPacket();
        nukkitPacket.protocol = ProtocolInfo.v1_26_40;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(ProtocolInfo.v1_26_40, false);
        Map<cn.nukkit.level.GameRule, GameRules.Value> gameRulesMap = new HashMap<>();
        gameRulesMap.put(cn.nukkit.level.GameRule.DO_DAYLIGHT_CYCLE,
                new GameRules.Value(GameRules.Type.BOOLEAN, false));
        gameRulesMap.put(cn.nukkit.level.GameRule.SHOW_COORDINATES,
                new GameRules.Value(GameRules.Type.BOOLEAN, true));
        nukkitPacket.gameRulesMap = gameRulesMap;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.GameRulesChangedPacket.class);
        assertNotNull(cbPacket);
        assertEquals(2, cbPacket.getGameRules().size());
    }

    private static cn.nukkit.resourcepacks.ResourcePack testResourcePack() {
        return new cn.nukkit.resourcepacks.ResourcePack() {
            @Override
            public String getPackName() {
                return "Test Pack";
            }

            @Override
            public UUID getPackId() {
                return UUID.fromString("00000000-0000-0000-0000-000000000001");
            }

            @Override
            public String getPackVersion() {
                return "1.0.0";
            }

            @Override
            public int getPackSize() {
                return 1024;
            }

            @Override
            public byte[] getSha256() {
                return new byte[32];
            }

            @Override
            public byte[] getPackChunk(int off, int len) {
                return new byte[0];
            }
        };
    }

    // ==================== MovementEffectPacket ====================

    @ParameterizedTest(name = "MovementEffectPacket v{0}")
    @MethodSource("versionsFrom748ToV898")
    void testMovementEffectPacket(int protocolVersion) {
        var nukkitPacket = new MovementEffectPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.targetRuntimeID = 100;
        nukkitPacket.effectType = MovementEffectType.DOLPHIN_BOOST;
        nukkitPacket.effectDuration = 200;
        nukkitPacket.tick = 12345L;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.MovementEffectPacket.class);

        assertEquals(100, cbPacket.getEntityRuntimeId());
        assertEquals(org.cloudburstmc.protocol.bedrock.data.MovementEffectType.DOLPHIN_BOOST, cbPacket.getEffectType());
        assertEquals(200, cbPacket.getDuration());
        assertEquals(12345L, cbPacket.getTick());
    }

    // ==================== SetMovementAuthorityPacket ====================

    @ParameterizedTest(name = "SetMovementAuthorityPacket v{0}")
    @MethodSource("versionsFrom748to818")
    void testSetMovementAuthorityPacket(int protocolVersion) {
        var nukkitPacket = new SetMovementAuthorityPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.serverAuthMovementMode = ServerAuthMovementMode.SERVER_AUTHORITATIVE_V2;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.SetMovementAuthorityPacket.class);

        assertEquals(org.cloudburstmc.protocol.bedrock.data.AuthoritativeMovementMode.SERVER, cbPacket.getMovementMode());
    }

    // ==================== PlayerLocationPacket ====================

    @ParameterizedTest(name = "PlayerLocationPacket COORDINATES v{0}")
    @MethodSource("versionsFrom800")
    void testPlayerLocationPacketCoordinates(int protocolVersion) {
        var nukkitPacket = new PlayerLocationPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.type = PlayerLocationPacket.Type.COORDINATES;
        nukkitPacket.targetEntityId = 100;
        nukkitPacket.position = new Vector3f(100.5f, 64.0f, 200.5f);
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.PlayerLocationPacket.class);

        assertEquals(org.cloudburstmc.protocol.bedrock.packet.PlayerLocationPacket.Type.COORDINATES, cbPacket.getType());
        assertEquals(100, cbPacket.getTargetEntityId());
        assertEquals(100.5f, cbPacket.getPosition().getX(), 0.001f);
        assertEquals(64.0f, cbPacket.getPosition().getY(), 0.001f);
        assertEquals(200.5f, cbPacket.getPosition().getZ(), 0.001f);
    }

    @ParameterizedTest(name = "PlayerLocationPacket HIDE v{0}")
    @MethodSource("versionsFrom800")
    void testPlayerLocationPacketHide(int protocolVersion) {
        var nukkitPacket = new PlayerLocationPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.type = PlayerLocationPacket.Type.HIDE;
        nukkitPacket.targetEntityId = 100;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.PlayerLocationPacket.class);

        assertEquals(org.cloudburstmc.protocol.bedrock.packet.PlayerLocationPacket.Type.HIDE, cbPacket.getType());
        assertEquals(100, cbPacket.getTargetEntityId());
    }

    // ==================== ToggleCrafterSlotRequestPacket ====================

    @ParameterizedTest(name = "ToggleCrafterSlotRequestPacket v{0}")
    @MethodSource("versionsFrom748")
    void testToggleCrafterSlotRequestPacket(int protocolVersion) {
        var nukkitPacket = new ToggleCrafterSlotRequestPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.setBlockPosition(new cn.nukkit.math.Vector3f(100, 64, 200));
        nukkitPacket.slot = 3;
        nukkitPacket.disabled = true;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.ToggleCrafterSlotRequestPacket.class);

        assertEquals(100, cbPacket.getBlockPosition().getX());
        assertEquals(64, cbPacket.getBlockPosition().getY());
        assertEquals(200, cbPacket.getBlockPosition().getZ());
        assertEquals(3, cbPacket.getSlot());
        assertTrue(cbPacket.isDisabled());
    }

    // ==================== CommandBlockUpdatePacket ====================

    @ParameterizedTest(name = "CommandBlockUpdatePacket BLOCK v{0}")
    @MethodSource("allVersions")
    void testCommandBlockUpdatePacketBlock(int protocolVersion) {
        var nukkitPacket = new CommandBlockUpdatePacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.isBlock = true;
        nukkitPacket.x = 100;
        nukkitPacket.y = 64;
        nukkitPacket.z = 200;
        nukkitPacket.commandBlockMode = 0;
        nukkitPacket.isRedstoneMode = false;
        nukkitPacket.isConditional = false;
        nukkitPacket.command = "say hello";
        nukkitPacket.lastOutput = "";
        nukkitPacket.name = "TestCommand";
        nukkitPacket.shouldTrackOutput = false;
        if (protocolVersion >= ProtocolInfo.v1_12_0) {
            nukkitPacket.tickDelay = 0;
            nukkitPacket.executingOnFirstTick = false;
        }
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.CommandBlockUpdatePacket.class);

        assertTrue(cbPacket.isBlock());
        assertEquals(100, cbPacket.getBlockPosition().getX());
        assertEquals(64, cbPacket.getBlockPosition().getY());
        assertEquals(200, cbPacket.getBlockPosition().getZ());
        assertEquals("say hello", cbPacket.getCommand());
        assertEquals("TestCommand", cbPacket.getName());
    }

    @ParameterizedTest(name = "CommandBlockUpdatePacket MINECART v{0}")
    @MethodSource("versionsFrom313")
    void testCommandBlockUpdatePacketMinecart(int protocolVersion) {
        var nukkitPacket = new CommandBlockUpdatePacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.isBlock = false;
        nukkitPacket.minecartEid = 42;
        nukkitPacket.command = "say world";
        nukkitPacket.lastOutput = "";
        nukkitPacket.name = "MinecartCmd";
        nukkitPacket.shouldTrackOutput = true;
        if (protocolVersion >= ProtocolInfo.v1_12_0) {
            nukkitPacket.tickDelay = 10;
            nukkitPacket.executingOnFirstTick = true;
        }
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.CommandBlockUpdatePacket.class);

        assertFalse(cbPacket.isBlock());
        assertEquals(42, cbPacket.getMinecartRuntimeEntityId());
        assertEquals("say world", cbPacket.getCommand());
        assertEquals("MinecartCmd", cbPacket.getName());
        assertTrue(cbPacket.isOutputTracked());
        if (protocolVersion >= ProtocolInfo.v1_12_0) {
            assertEquals(10, cbPacket.getTickDelay());
            assertTrue(cbPacket.isExecutingOnFirstTick());
        }
    }

    // ==================== AwardAchievementPacket ====================

    @ParameterizedTest(name = "AwardAchievementPacket v{0}")
    @MethodSource("versionsFrom685")
    void testAwardAchievementPacket(int protocolVersion) {
        var nukkitPacket = new AwardAchievementPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.achievementId = 42;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.AwardAchievementPacket.class);

        assertEquals(42, cbPacket.getAchievementId());
    }

    // ==================== ChangeMobPropertyPacket ====================

    @ParameterizedTest(name = "ChangeMobPropertyPacket v{0}")
    @MethodSource("versionsFrom503")
    void testChangeMobPropertyPacket(int protocolVersion) {
        var nukkitPacket = new ChangeMobPropertyPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.setUniqueEntityId(12345L);
        nukkitPacket.setProperty("test_property");
        nukkitPacket.setBoolValue(true);
        nukkitPacket.setStringValue("test_string");
        nukkitPacket.setIntValue(100);
        nukkitPacket.setFloatValue(1.5f);
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.ChangeMobPropertyPacket.class);

        assertEquals(12345L, cbPacket.getUniqueEntityId());
        assertEquals("test_property", cbPacket.getProperty());
        assertTrue(cbPacket.isBoolValue());
        assertEquals("test_string", cbPacket.getStringValue());
        assertEquals(100, cbPacket.getIntValue());
        assertEquals(1.5f, cbPacket.getFloatValue(), 0.001f);
    }

    // ==================== UpdateSoftEnumPacket ====================
    // TODO: Encoding format mismatch - CB Protocol uses helper.writeCommandEnum() which has different format

    // @ParameterizedTest(name = "UpdateSoftEnumPacket v{0}")
    // @MethodSource("allVersions")
    // void testUpdateSoftEnumPacket(int protocolVersion) {
    //     var nukkitPacket = new UpdateSoftEnumPacket();
    //     nukkitPacket.protocol = protocolVersion;
    //     nukkitPacket.name = "test_enum";
    //     nukkitPacket.values = new String[]{"value1", "value2"};
    //     nukkitPacket.type = UpdateSoftEnumPacket.Type.SET;
    //     nukkitPacket.encode();
    //
    //     var cbPacket = crossDecode(nukkitPacket,
    //             org.cloudburstmc.protocol.bedrock.packet.UpdateSoftEnumPacket.class);
    //
    //     assertNotNull(cbPacket.getSoftEnum());
    //     assertEquals("test_enum", cbPacket.getSoftEnum().getName());
    //     assertEquals(2, cbPacket.getSoftEnum().getValues().size());
    //     assertEquals("value1", cbPacket.getSoftEnum().getValues().get(0));
    //     assertEquals("value2", cbPacket.getSoftEnum().getValues().get(1));
    //     assertEquals(org.cloudburstmc.protocol.bedrock.data.command.SoftEnumUpdateType.REPLACE, cbPacket.getType());
    // }

    // ==================== UnlockedRecipesPacket ====================

    @ParameterizedTest(name = "UnlockedRecipesPacket v{0}")
    @MethodSource("versionsFrom575")
    void testUnlockedRecipesPacket(int protocolVersion) {
        var nukkitPacket = new UnlockedRecipesPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.action = UnlockedRecipesPacket.ActionType.NEWLY_UNLOCKED;
        nukkitPacket.getUnlockedRecipes().add("recipe1");
        nukkitPacket.getUnlockedRecipes().add("recipe2");
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.UnlockedRecipesPacket.class);

        assertEquals(2, cbPacket.getUnlockedRecipes().size());
        assertTrue(cbPacket.getUnlockedRecipes().contains("recipe1"));
        assertTrue(cbPacket.getUnlockedRecipes().contains("recipe2"));
    }

    // ==================== TrimDataPacket ====================

    static Stream<Arguments> versionsFrom582() {
        return filteredVersions(582);
    }

    @ParameterizedTest(name = "TrimDataPacket v{0}")
    @MethodSource("versionsFrom582")
    void testTrimDataPacket(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.TrimDataPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.getPatterns().add(new cn.nukkit.network.protocol.types.TrimPattern("item1", "pattern1"));
        nukkitPacket.getPatterns().add(new cn.nukkit.network.protocol.types.TrimPattern("item2", "pattern2"));
        nukkitPacket.getMaterials().add(new cn.nukkit.network.protocol.types.TrimMaterial("material1", "color1", "itemName1"));
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.TrimDataPacket.class);

        assertEquals(2, cbPacket.getPatterns().size());
        assertEquals("item1", cbPacket.getPatterns().get(0).getItemName());
        assertEquals("pattern1", cbPacket.getPatterns().get(0).getPatternId());
        assertEquals(1, cbPacket.getMaterials().size());
        assertEquals("material1", cbPacket.getMaterials().get(0).getMaterialId());
    }

    // ==================== EventPacket ====================

    @ParameterizedTest(name = "EventPacket v{0}")
    @MethodSource("allVersions")
    void testEventPacket(int protocolVersion) {
        var nukkitPacket = new EventPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.eid = 123456789L;
        nukkitPacket.unknown1 = 42;
        nukkitPacket.unknown2 = (byte) EventPacket.TYPE_BELL_BLOCK_USED;
        nukkitPacket.encode();

        var stream = new BinaryStream(nukkitPacket.getBuffer());
        stream.getUnsignedVarInt();

        assertEquals(123456789L, stream.getVarLong());
        assertEquals(42, stream.getVarInt());
        assertEquals((byte) EventPacket.TYPE_BELL_BLOCK_USED, stream.getByte());
        assertEquals(0, stream.readableBytes());
    }

    // ==================== LevelEventGenericPacket ====================

    @ParameterizedTest(name = "LevelEventGenericPacket v{0}")
    @MethodSource("versionsFrom388")
    void testLevelEventGenericPacket(int protocolVersion) {
        var nukkitPacket = new LevelEventGenericPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.eventId = 17;
        nukkitPacket.tag = new CompoundTag("")
                .putString("name", "test")
                .putInt("value", 7);
        nukkitPacket.encode();

        var stream = new BinaryStream(nukkitPacket.getBuffer());
        stream.getUnsignedVarInt();

        assertEquals(17, stream.getVarInt());
        // LevelEventGenericPacket writes a headerless (no root type id / name) NBT value.
        var decodedTag = stream.getTagValueNetworkLE();
        assertEquals("test", decodedTag.getString("name"));
        assertEquals(7, decodedTag.getInt("value"));
        assertEquals(0, stream.readableBytes());
    }

    // ==================== AddVolumeEntityPacket ====================

    static Stream<Arguments> versionsFrom440to465() {
        return filteredVersionsRange(440, 465);
    }

    static Stream<Arguments> versionsFrom465to486() {
        return filteredVersionsRange(465, 486);
    }

    static Stream<Arguments> versionsFrom486() {
        return filteredVersions(486);
    }

    static Stream<Arguments> versionsFrom486BeforeVolumeRemoval() {
        return filteredVersionsRange(486, ProtocolInfo.v1_26_70);
    }

    @ParameterizedTest(name = "AddVolumeEntityPacket v{0} (<465, minimal)")
    @MethodSource("versionsFrom440to465")
    void testAddVolumeEntityPacketMinimal(int protocolVersion) {
        var nukkitPacket = new AddVolumeEntityPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.setId(100);
        nukkitPacket.setData(new CompoundTag("").putString("name", "test_volume"));
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.AddVolumeEntityPacket.class);

        assertEquals(100, cbPacket.getId());
    }

    @ParameterizedTest(name = "AddVolumeEntityPacket v{0} (465-485, +engineVersion)")
    @MethodSource("versionsFrom465to486")
    void testAddVolumeEntityPacketWithEngine(int protocolVersion) {
        var nukkitPacket = new AddVolumeEntityPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.setId(100);
        nukkitPacket.setData(new CompoundTag("").putString("name", "test_volume"));
        nukkitPacket.setEngineVersion("1.17.40");
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.AddVolumeEntityPacket.class);

        assertEquals(100, cbPacket.getId());
        assertEquals("1.17.40", cbPacket.getEngineVersion());
    }

    @ParameterizedTest(name = "AddVolumeEntityPacket v{0} (>=485, full)")
    @MethodSource("versionsFrom486BeforeVolumeRemoval")
    void testAddVolumeEntityPacketFull(int protocolVersion) {
        var nukkitPacket = new AddVolumeEntityPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.setId(100);
        nukkitPacket.setData(new CompoundTag("").putString("name", "test_volume"));
        nukkitPacket.setEngineVersion("1.20.0");
        nukkitPacket.setIdentifier("custom:volume");
        nukkitPacket.setInstanceName("test_instance");
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.AddVolumeEntityPacket.class);

        assertEquals(100, cbPacket.getId());
        assertEquals("1.20.0", cbPacket.getEngineVersion());
        assertEquals("custom:volume", cbPacket.getIdentifier());
        assertEquals("test_instance", cbPacket.getInstanceName());
    }

    // ==================== UpdateTradePacket ====================

    @ParameterizedTest(name = "UpdateTradePacket v{0} (>=354)")
    @MethodSource("versionsFrom354")
    void testUpdateTradePacket(int protocolVersion) {
        var nukkitPacket = new UpdateTradePacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.windowId = 1;
        nukkitPacket.windowType = 15;
        nukkitPacket.size = 0;
        nukkitPacket.tradeTier = 2;
        nukkitPacket.traderUniqueEntityId = 42;
        nukkitPacket.playerUniqueEntityId = 1;
        nukkitPacket.displayName = "Villager";
        nukkitPacket.newTradingUi = true;
        nukkitPacket.usingEconomyTrade = false;
        // Empty offers NBT
        try {
            nukkitPacket.offers = cn.nukkit.nbt.NBTIO.write(new CompoundTag(""), java.nio.ByteOrder.LITTLE_ENDIAN, true);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.UpdateTradePacket.class);

        assertEquals(1, cbPacket.getContainerId());
        assertEquals(org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType.TRADE, cbPacket.getContainerType());
        assertEquals(2, cbPacket.getTradeTier());
        assertEquals(42, cbPacket.getTraderUniqueEntityId());
        assertEquals(1, cbPacket.getPlayerUniqueEntityId());
        assertEquals("Villager", cbPacket.getDisplayName());
        assertTrue(cbPacket.isNewTradingUi());
        assertFalse(cbPacket.isUsingEconomyTrade());
    }
}
