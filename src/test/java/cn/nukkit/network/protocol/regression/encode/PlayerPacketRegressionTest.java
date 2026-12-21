package cn.nukkit.network.protocol.regression.encode;

import cn.nukkit.MockServer;
import cn.nukkit.entity.data.EntityMetadata;
import cn.nukkit.entity.data.Skin;
import cn.nukkit.item.Item;
import cn.nukkit.math.Vector2f;
import cn.nukkit.math.Vector3f;
import cn.nukkit.network.protocol.*;
import cn.nukkit.network.protocol.regression.AbstractPacketRegressionTest;
import cn.nukkit.utils.BinaryStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.awt.*;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

public class PlayerPacketRegressionTest extends AbstractPacketRegressionTest {

    @BeforeAll
    static void setUp() {
        MockServer.init();
    }

    static Stream<Arguments> versionsFrom313() {
        return filteredVersions(313);
    }

    static Stream<Arguments> versionsFrom407() {
        return filteredVersions(407);
    }

    static Stream<Arguments> versionsFrom419() {
        return filteredVersions(419);
    }

    static Stream<Arguments> versionsFrom671() {
        return filteredVersions(671);
    }

    static Stream<Arguments> versionsPre553() {
        return filteredVersionsRange(291, 553);
    }

    @ParameterizedTest(name = "PlayerListPacket ADD v{0}")
    @MethodSource("versionsFrom313")
    void testPlayerListPacketAdd(int protocolVersion) {
        var nukkitPacket = new PlayerListPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.type = PlayerListPacket.TYPE_ADD;
        nukkitPacket.entries = new PlayerListPacket.Entry[]{
                new PlayerListPacket.Entry(
                        UUID.fromString("12345678-1234-1234-1234-123456789abc"),
                        42,
                        "TestPlayer",
                        createMinimalSkin(),
                        "xuid",
                        Color.WHITE
                )
        };
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.PlayerListPacket.class);

        // v2168 made action per-entry; packet-level action is no longer set by the codec
        if (protocolVersion < cn.nukkit.network.protocol.ProtocolInfo.v1_26_40) {
            assertEquals(org.cloudburstmc.protocol.bedrock.packet.PlayerListPacket.Action.ADD, cbPacket.getAction());
        } else {
            assertEquals(org.cloudburstmc.protocol.bedrock.packet.PlayerListPacket.Action.ADD, cbPacket.getEntries().get(0).getAction());
        }
        assertEquals(1, cbPacket.getEntries().size());
        assertEquals("TestPlayer", cbPacket.getEntries().get(0).getName());
        assertEquals(42, cbPacket.getEntries().get(0).getEntityId());
    }

    @ParameterizedTest(name = "PlayerListPacket REMOVE v{0}")
    @MethodSource("versionsFrom313")
    void testPlayerListPacketRemove(int protocolVersion) {
        var nukkitPacket = new PlayerListPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.type = PlayerListPacket.TYPE_REMOVE;
        nukkitPacket.entries = new PlayerListPacket.Entry[]{
                new PlayerListPacket.Entry(UUID.randomUUID())
        };
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.PlayerListPacket.class);

        // v2168 made action per-entry; packet-level action is no longer set by the codec
        if (protocolVersion < cn.nukkit.network.protocol.ProtocolInfo.v1_26_40) {
            assertEquals(org.cloudburstmc.protocol.bedrock.packet.PlayerListPacket.Action.REMOVE, cbPacket.getAction());
        } else {
            assertEquals(org.cloudburstmc.protocol.bedrock.packet.PlayerListPacket.Action.REMOVE, cbPacket.getEntries().get(0).getAction());
        }
        assertEquals(1, cbPacket.getEntries().size());
    }

    @ParameterizedTest
    @ValueSource(ints = {ProtocolInfo.v1_2_0, ProtocolInfo.v1_2_5_11, ProtocolInfo.v1_2_5,
            ProtocolInfo.v1_2_6, ProtocolInfo.v1_2_7, ProtocolInfo.v1_2_10})
    void testPlayerListPacketAddPre223WritesUuidAndSkin(int protocol) {
        Skin skin = createMinimalSkin();
        byte[] cape = new byte[64 * 32 * 4];
        cape[0] = 42;
        skin.setCapeData(cape);
        var nukkitPacket = new PlayerListPacket();
        nukkitPacket.protocol = protocol;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocol, false);
        nukkitPacket.type = PlayerListPacket.TYPE_ADD;
        nukkitPacket.entries = new PlayerListPacket.Entry[]{
                new PlayerListPacket.Entry(
                        UUID.fromString("12345678-1234-1234-1234-123456789abc"),
                        42,
                        "TestPlayer",
                        skin,
                        "xuid"
                )
        };
        nukkitPacket.encode();

        BinaryStream stream = new BinaryStream(nukkitPacket.getBuffer());
        stream.getByte(); // packet id
        stream.getShort(); // sender sub-client id + target sub-client id
        assertEquals(PlayerListPacket.TYPE_ADD, stream.getByte());
        assertEquals(1, stream.getUnsignedVarInt());
        assertEquals(UUID.fromString("12345678-1234-1234-1234-123456789abc"), stream.getUUID());
        assertEquals(42, stream.getVarLong());
        assertEquals("TestPlayer", stream.getString());
        assertEquals("test_skin_id", stream.getString());
        assertArrayEquals(skin.getSkinData().data, stream.getByteArray());
        assertArrayEquals(cape, stream.getByteArray());
        assertEquals("geometry.humanoid.custom", stream.getString());
        assertEquals(skin.getGeometryData(), stream.getString());
        assertEquals("xuid", stream.getString());
        assertEquals(0, stream.readableBytes());
    }

    @Test
    void testPlayerListPacketRemovePre223WritesUuid() {
        var nukkitPacket = new PlayerListPacket();
        nukkitPacket.protocol = ProtocolInfo.v1_2_10;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(ProtocolInfo.v1_2_10, false);
        nukkitPacket.type = PlayerListPacket.TYPE_REMOVE;
        nukkitPacket.entries = new PlayerListPacket.Entry[]{
                new PlayerListPacket.Entry(UUID.fromString("12345678-1234-1234-1234-123456789abc"))
        };
        nukkitPacket.encode();

        BinaryStream stream = new BinaryStream(nukkitPacket.getBuffer());
        stream.getByte(); // packet id
        stream.getShort(); // sender sub-client id + target sub-client id
        assertEquals(PlayerListPacket.TYPE_REMOVE, stream.getByte());
        assertEquals(1, stream.getUnsignedVarInt());
        assertEquals(UUID.fromString("12345678-1234-1234-1234-123456789abc"), stream.getUUID());
        assertEquals(0, stream.readableBytes());
    }

    // ==================== CorrectPlayerMovePredictionPacket ====================

    @ParameterizedTest(name = "CorrectPlayerMovePredictionPacket PLAYER v{0}")
    @MethodSource("versionsFrom419")
    void testCorrectPlayerMovePredictionPacketPlayer(int protocolVersion) {
        var nukkitPacket = new CorrectPlayerMovePredictionPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.setPosition(new Vector3f(100.5f, 64.0f, 200.5f));
        nukkitPacket.setDelta(new Vector3f(1.0f, 0.5f, 2.0f));
        nukkitPacket.setOnGround(true);
        nukkitPacket.setTick(12345L);
        nukkitPacket.setPredictionType(CorrectPlayerMovePredictionPacket.PredictionType.PLAYER);
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.CorrectPlayerMovePredictionPacket.class);

        assertEquals(100.5f, cbPacket.getPosition().getX(), 0.001f);
        assertEquals(64.0f, cbPacket.getPosition().getY(), 0.001f);
        assertEquals(200.5f, cbPacket.getPosition().getZ(), 0.001f);
        assertEquals(1.0f, cbPacket.getDelta().getX(), 0.001f);
        assertEquals(0.5f, cbPacket.getDelta().getY(), 0.001f);
        assertEquals(2.0f, cbPacket.getDelta().getZ(), 0.001f);
        assertTrue(cbPacket.isOnGround());
        assertEquals(12345L, cbPacket.getTick());
    }

    @ParameterizedTest(name = "CorrectPlayerMovePredictionPacket VEHICLE v{0}")
    @MethodSource("versionsFrom671")
    void testCorrectPlayerMovePredictionPacketVehicle(int protocolVersion) {
        var nukkitPacket = new CorrectPlayerMovePredictionPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.setPosition(new Vector3f(100.5f, 64.0f, 200.5f));
        nukkitPacket.setDelta(new Vector3f(1.0f, 0.5f, 2.0f));
        nukkitPacket.setOnGround(false);
        nukkitPacket.setTick(12345L);
        nukkitPacket.setPredictionType(CorrectPlayerMovePredictionPacket.PredictionType.VEHICLE);
        nukkitPacket.setVehicleRotation(new Vector2f(90.0f, 45.0f));
        // non-null value: endianness of the optional float is invisible when it is never written
        nukkitPacket.setVehicleAngularVelocity(1.5f);
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.CorrectPlayerMovePredictionPacket.class);

        assertEquals(org.cloudburstmc.protocol.bedrock.data.PredictionType.VEHICLE, cbPacket.getPredictionType());
        assertEquals(100.5f, cbPacket.getPosition().getX(), 0.001f);
        assertEquals(90.0f, cbPacket.getVehicleRotation().getX(), 0.001f);
        assertEquals(45.0f, cbPacket.getVehicleRotation().getY(), 0.001f);
        if (protocolVersion >= ProtocolInfo.v1_21_20) {
            assertEquals(1.5f, cbPacket.getVehicleAngularVelocity(), 0.001f);
        }
    }

    // ==================== PlayerEnchantOptionsPacket ====================

    @ParameterizedTest(name = "PlayerEnchantOptionsPacket v{0}")
    @MethodSource("versionsFrom407")
    void testPlayerEnchantOptionsPacket(int protocolVersion) {
        var nukkitPacket = new PlayerEnchantOptionsPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        var enchantOption = new PlayerEnchantOptionsPacket.EnchantOptionData(
                1, // minLevel
                3, // primarySlot
                java.util.List.of(new PlayerEnchantOptionsPacket.EnchantData(0, 1)),
                java.util.List.of(),
                java.util.List.of(),
                "test_enchant",
                1 // enchantNetId
        );
        nukkitPacket.options.add(enchantOption);
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.PlayerEnchantOptionsPacket.class);

        assertEquals(1, cbPacket.getOptions().size());
        var option = cbPacket.getOptions().get(0);
        assertEquals(1, option.getCost());
        assertEquals(3, option.getPrimarySlot());
        assertEquals("test_enchant", option.getEnchantName());
        assertEquals(1, option.getEnchantNetId());
    }

    // ==================== AddPlayerPacket ====================

    static Stream<Arguments> versionsFrom291() {
        return filteredVersions(291);
    }

    @ParameterizedTest(name = "AddPlayerPacket v{0}")
    @MethodSource("versionsFrom291")
    void testAddPlayerPacket(int protocolVersion) {
        // CB v2168 codec still uses the v534 PlayerAbilities helper which cannot parse
        // the expanded ability flag set encoded by Nukkit-MOT for v2168. Skip cross-decode
        // until the upstream reference codec is updated.
        org.junit.jupiter.api.Assumptions.assumeTrue(
                protocolVersion < cn.nukkit.network.protocol.ProtocolInfo.v1_26_40,
                "CB v2168 codec PlayerAbilities helper is WIP");

        var nukkitPacket = new AddPlayerPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.uuid = UUID.fromString("12345678-1234-1234-1234-123456789abc");
        nukkitPacket.username = "TestPlayer";
        nukkitPacket.entityUniqueId = 1;
        nukkitPacket.entityRuntimeId = 1;
        nukkitPacket.platformChatId = "";
        nukkitPacket.x = 100.5f;
        nukkitPacket.y = 64.0f;
        nukkitPacket.z = 200.5f;
        nukkitPacket.speedX = 0.0f;
        nukkitPacket.speedY = 0.0f;
        nukkitPacket.speedZ = 0.0f;
        nukkitPacket.pitch = 0.0f;
        nukkitPacket.yaw = 90.0f;
        nukkitPacket.headYaw = 90.0f;
        nukkitPacket.item = Item.AIR_ITEM;
        nukkitPacket.gameType = 0;
        nukkitPacket.metadata = new EntityMetadata();
        nukkitPacket.deviceId = "";
        nukkitPacket.buildPlatform = -1;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.AddPlayerPacket.class);

        assertEquals("TestPlayer", cbPacket.getUsername());
        assertEquals(1, cbPacket.getRuntimeEntityId());
        assertEquals(1, cbPacket.getUniqueEntityId());
        assertEquals(100.5f, cbPacket.getPosition().getX(), 0.001f);
        assertEquals(64.0f, cbPacket.getPosition().getY(), 0.001f);
        assertEquals(200.5f, cbPacket.getPosition().getZ(), 0.001f);
        assertEquals("", cbPacket.getDeviceId());
        if (protocolVersion >= ProtocolInfo.v1_13_0) {
            assertEquals(org.cloudburstmc.protocol.bedrock.data.BuildPlatform.UNKNOWN, cbPacket.getBuildPlatform());
        }

        // Abilities floats: wire order is flySpeed -> verticalFlySpeed (776+) -> walkSpeed with
        // vanilla values. Guards against field-order/value swaps: equal-width floats never break
        // framing, so only semantic assertions catch them.
        if (protocolVersion >= ProtocolInfo.v1_19_10) {
            assertEquals(1, cbPacket.getAbilityLayers().size());
            var layer = cbPacket.getAbilityLayers().get(0);
            assertEquals(0.05f, layer.getFlySpeed(), 0.0f);
            assertEquals(0.1f, layer.getWalkSpeed(), 0.0f);
            if (protocolVersion >= ProtocolInfo.v1_21_60) {
                assertEquals(1.0f, layer.getVerticalFlySpeed(), 0.0f);
            } else {
                assertEquals(0.0f, layer.getVerticalFlySpeed(), 0.0f);
            }
        }
    }

    // ==================== PlayerSkinPacket ====================

    static Stream<Arguments> versionsFrom388() {
        return filteredVersions(388);
    }

    @ParameterizedTest(name = "PlayerSkinPacket v{0} (>=388)")
    @MethodSource("versionsFrom388")
    void testPlayerSkinPacket(int protocolVersion) {
        var nukkitPacket = new PlayerSkinPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.uuid = UUID.fromString("12345678-1234-1234-1234-123456789abc");
        nukkitPacket.newSkinName = "newSkin";
        nukkitPacket.oldSkinName = "oldSkin";

        // Create a minimal valid skin
        var skin = new Skin();
        skin.setSkinId("test_skin_id");
        skin.setSkinData(new byte[64 * 32 * 4]); // 64x32 skin
        skin.setCapeData(new byte[0]);
        skin.setGeometryName("");
        skin.setGeometryData("");
        skin.setSkinResourcePatch("{\"geometry\":{\"default\":\"geometry.humanoid.custom\"}}");
        skin.setTrusted(true);
        nukkitPacket.skin = skin;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.PlayerSkinPacket.class);

        assertEquals("newSkin", cbPacket.getNewSkinName());
        assertEquals("oldSkin", cbPacket.getOldSkinName());
    }

    private static Skin createMinimalSkin() {
        var skin = new Skin();
        skin.setSkinId("test_skin_id");
        skin.setSkinData(new byte[64 * 32 * 4]);
        skin.setCapeData(new byte[0]);
        skin.setGeometryName("geometry.humanoid.custom");
        skin.setGeometryData(Skin.STEVE_GEOMETRY);
        skin.setSkinResourcePatch("{\"geometry\":{\"default\":\"geometry.humanoid.custom\"}}");
        skin.setTrusted(true);
        return skin;
    }
}
