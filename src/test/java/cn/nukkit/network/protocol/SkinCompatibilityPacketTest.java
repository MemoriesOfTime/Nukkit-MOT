package cn.nukkit.network.protocol;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.entity.data.Skin;
import cn.nukkit.utils.BinaryStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkinCompatibilityPacketTest {

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @Test
    void oldPlayerSkinPacketUsesUnifiedSlimPredicate() {
        Skin skin = createSkin("slim", "{}");
        byte[] payload = encodeSkinPacket(skin, GameVersion.V1_5_0);

        BinaryStream in = new BinaryStream(payload);
        in.getUUID();
        assertEquals("geometry.humanoid.customSlim", in.getString());
        assertEquals("newSkin", in.getString());
        assertEquals("oldSkin", in.getString());
    }

    @Test
    void armSizeUsesStringBefore12640AndByteAfter12640() {
        byte[] slimLegacy = encodeSkinPacket(createSkin("slim", "{}"), GameVersion.V1_14_60);
        byte[] wideLegacy = encodeSkinPacket(createSkin("wide", "{}"), GameVersion.V1_14_60);
        assertTrue(contains(slimLegacy, "slim".getBytes(StandardCharsets.UTF_8)));
        assertFalse(contains(slimLegacy, "wide".getBytes(StandardCharsets.UTF_8)));
        assertTrue(contains(wideLegacy, "wide".getBytes(StandardCharsets.UTF_8)));
        assertFalse(contains(wideLegacy, "slim".getBytes(StandardCharsets.UTF_8)));

        assertEquals(0, readArmSizeByte(encodeSkinPacket(createSkin("slim", "{}"), GameVersion.V1_26_40)));
        assertEquals(1, readArmSizeByte(encodeSkinPacket(createSkin("wide", "{}"), GameVersion.V1_26_40)));
    }

    @Test
    void legacyGeometryIsSubstitutedFor12630() {
        Skin skin = createSkin("wide", Skin.STEVE_GEOMETRY_OLD);
        assertTrue(skin.isLegacyGeometry());

        byte[] payload = encodeSkinPacket(skin, GameVersion.V1_26_30);
        assertTrue(contains(payload, Skin.STEVE_GEOMETRY.getBytes(StandardCharsets.UTF_8)));
        assertFalse(contains(payload, Skin.STEVE_GEOMETRY_OLD.getBytes(StandardCharsets.UTF_8)));
    }

    private static Skin createSkin(String armSize, String geometryData) {
        Skin skin = new Skin();
        skin.setSkinId("test_skin");
        skin.setPlayFabId("test_playfab");
        skin.setSkinData(new byte[Skin.DOUBLE_SKIN_SIZE]);
        skin.setCapeData(new byte[Skin.SINGLE_SKIN_SIZE]);
        skin.setGeometryName("geometry.humanoid.custom");
        skin.setGeometryData(geometryData);
        skin.setGeometryDataEngineVersion("1.26.30");
        skin.setAnimationData("{}");
        skin.setCapeId("cape");
        skin.setFullSkinId("test_skin_full");
        skin.setArmSize(armSize);
        skin.setSkinColor("#0");
        skin.setTrusted(true);
        return skin;
    }

    private static byte[] encodeSkinPacket(Skin skin, GameVersion version) {
        PlayerSkinPacket packet = new PlayerSkinPacket();
        packet.uuid = UUID.fromString("12345678-1234-1234-1234-123456789abc");
        packet.skin = skin;
        packet.newSkinName = "newSkin";
        packet.oldSkinName = "oldSkin";
        packet.gameVersion = version;
        packet.protocol = version.getProtocol();
        packet.encode();
        byte[] encoded = Arrays.copyOf(packet.getBuffer(), packet.getCount());
        if (version.getProtocol() <= 274) {
            // DataPacket.reset() writes the legacy packet id plus a two-byte header.
            return Arrays.copyOfRange(encoded, 3, encoded.length);
        }
        BinaryStream header = new BinaryStream(encoded);
        header.getUnsignedVarInt();
        return Arrays.copyOfRange(encoded, header.getOffset(), encoded.length);
    }

    private static int readArmSizeByte(byte[] payload) {
        BinaryStream in = new BinaryStream(payload);
        in.getUUID();
        in.getString(); // skin id
        in.getString(); // PlayFab id (present for 1.16.210 through 1.26.50)
        in.getString(); // skin resource patch
        in.getImage(); // skin data
        in.getUnsignedVarInt(); // animations
        in.getImage(); // cape data
        in.getString(); // geometry data
        in.getString(); // geometry engine version
        in.getString(); // animation data
        in.getString(); // cape id
        in.getString(); // full skin id
        return in.getByte();
    }

    private static boolean contains(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }
}
