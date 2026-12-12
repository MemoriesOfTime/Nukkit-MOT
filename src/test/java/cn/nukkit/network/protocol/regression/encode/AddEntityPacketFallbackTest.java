package cn.nukkit.network.protocol.regression.encode;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.entity.Attribute;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.data.EntityMetadata;
import cn.nukkit.entity.item.EntityBalloon;
import cn.nukkit.entity.item.EntityCushion;
import cn.nukkit.entity.item.EntityLeashKnot;
import cn.nukkit.entity.item.EntityTripodCamera;
import cn.nukkit.entity.mob.EntityElderGuardianGhost;
import cn.nukkit.entity.mob.EntityFrostbite;
import cn.nukkit.entity.mob.EntityParched;
import cn.nukkit.entity.passive.*;
import cn.nukkit.entity.projectile.EntityIceBall;
import cn.nukkit.entity.projectile.EntityIceBomb;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.network.protocol.AddEntityPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.protocol.regression.AbstractPacketRegressionTest;
import cn.nukkit.network.protocol.types.EntityLink;
import cn.nukkit.network.protocol.types.PropertySyncData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 验证 AddEntityPacket 在收到未注册 network id 时不再抛 IllegalStateException，
 * 而是回退为 minecraft:item 标识符（issue #800）。
 * <p>
 * Verifies AddEntityPacket no longer throws IllegalStateException on unregistered network ids
 * and instead falls back to minecraft:item.
 * <p>
 * 同时验证高版本实体的版本回退：旧客户端收到不认识的标识符时替换为对应年代已有的实体。
 * <p>
 * Also verifies the version-gated identifier fallbacks for entities newer than the viewer.
 */
public class AddEntityPacketFallbackTest extends AbstractPacketRegressionTest {

    @BeforeAll
    static void setUp() {
        MockServer.init();
        Attribute.init();
    }

    /**
     * The reported regression: network id 10086 on protocol 844 used to throw
     * {@code IllegalStateException} and drop the entire batched packet queue, which
     * prevented chunks from loading. It must now encode successfully.
     */
    @Test
    void unknownNetworkIdDoesNotThrow() {
        AddEntityPacket pk = newPacket(10086, ProtocolInfo.v1_21_111);
        assertDoesNotThrow(pk::encode);
    }

    /**
     * The encoded packet must round-trip through the CloudburstMC codec with the
     * safe fallback identifier, so the rest of the batched packets are delivered.
     */
    @Test
    void unknownNetworkIdFallsBackToItem() {
        AddEntityPacket pk = newPacket(10086, ProtocolInfo.v1_21_111);
        pk.encode();

        var cbPacket = crossDecode(pk, org.cloudburstmc.protocol.bedrock.packet.AddEntityPacket.class);
        assertEquals("minecraft:item", cbPacket.getIdentifier(),
                "Unknown network id should fall back to minecraft:item to keep the batch intact");
    }

    /**
     * Regression for the specific ids reported in issue #800 (10086, 10089, 10090) at the
     * user's protocol (844). All three must encode safely.
     */
    @Test
    void issue800ReportedIdsAreSafe() {
        for (int id : new int[]{10086, 10089, 10090}) {
            AddEntityPacket pk = newPacket(id, ProtocolInfo.v1_21_111);
            assertDoesNotThrow(pk::encode, "id " + id + " must not crash encode()");
        }
    }

    // ==================== New high-version entity fallbacks ====================

    static Stream<Arguments> introductionBoundaries() {
        return Stream.of(
                Arguments.of(EntityTraderLlama.NETWORK_ID, ProtocolInfo.v1_19_0, "minecraft:llama",
                        ProtocolInfo.v1_19_10, "minecraft:trader_llama"),
                Arguments.of(EntityNautilus.NETWORK_ID, ProtocolInfo.v1_21_120, "minecraft:squid",
                        ProtocolInfo.v1_21_130, "minecraft:nautilus"),
                Arguments.of(EntityZombieNautilus.NETWORK_ID, ProtocolInfo.v1_21_120, "minecraft:drowned",
                        ProtocolInfo.v1_21_130, "minecraft:zombie_nautilus"),
                Arguments.of(EntityParched.NETWORK_ID, ProtocolInfo.v1_21_120, "minecraft:skeleton",
                        ProtocolInfo.v1_21_130, "minecraft:parched"),
                Arguments.of(EntityCamelHusk.NETWORK_ID, ProtocolInfo.v1_21_120, "minecraft:zombie",
                        ProtocolInfo.v1_21_130, "minecraft:camel_husk"),
                Arguments.of(EntitySulfurCube.NETWORK_ID, ProtocolInfo.v1_26_10, "minecraft:slime",
                        ProtocolInfo.v1_26_20, "minecraft:sulfur_cube"),
                Arguments.of(EntityCushion.NETWORK_ID, ProtocolInfo.v1_26_30, "minecraft:armor_stand",
                        ProtocolInfo.v1_26_40, "minecraft:cushion"),
                Arguments.of(EntityFrostbite.NETWORK_ID, ProtocolInfo.v1_26_60, "minecraft:zombie",
                        ProtocolInfo.v1_26_70, "minecraft:frostbite"),
                Arguments.of(EntityIceBall.NETWORK_ID, ProtocolInfo.v1_26_60, "minecraft:snowball",
                        ProtocolInfo.v1_26_70, "minecraft:ice_ball"),
                Arguments.of(EntityElderGuardianGhost.NETWORK_ID, ProtocolInfo.v1_10_0, "minecraft:elder_guardian",
                        ProtocolInfo.v1_13_0, "minecraft:elder_guardian_ghost")
        );
    }

    @ParameterizedTest(name = "network id {0}: v{1} -> {2}, v{3} -> {4}")
    @MethodSource("introductionBoundaries")
    void fallsBackBelowIntroductionAndKeepsIdentifierAtIntroduction(
            int type, int belowProtocol, String fallback, int atProtocol, String actual) {
        assertEncodedIdentifier(type, belowProtocol, false, fallback);
        assertEncodedIdentifier(type, atProtocol, false, actual);
    }

    static Stream<Arguments> fallbackIdentifiers() {
        return Stream.of(
                Arguments.of(EntityTraderLlama.NETWORK_ID, "minecraft:llama"),
                Arguments.of(EntityNautilus.NETWORK_ID, "minecraft:squid"),
                Arguments.of(EntityZombieNautilus.NETWORK_ID, "minecraft:drowned"),
                Arguments.of(EntityParched.NETWORK_ID, "minecraft:skeleton"),
                Arguments.of(EntityCamelHusk.NETWORK_ID, "minecraft:zombie"),
                Arguments.of(EntitySulfurCube.NETWORK_ID, "minecraft:slime"),
                Arguments.of(EntityCushion.NETWORK_ID, "minecraft:armor_stand"),
                Arguments.of(EntityFrostbite.NETWORK_ID, "minecraft:zombie"),
                Arguments.of(EntityIceBall.NETWORK_ID, "minecraft:snowball"),
                Arguments.of(EntityElderGuardianGhost.NETWORK_ID, "minecraft:elder_guardian")
        );
    }

    /**
     * 回退标识符必须从首个字符串标识符协议（1.8.0）起就可用，避免回退到旧客户端仍不认识的实体。
     * <p>
     * Fallback identifiers must already exist at the first string-identifier protocol (1.8.0),
     * so a fallback never points at an entity the old client still does not know.
     */
    @ParameterizedTest(name = "network id {0} at v313 -> {1}")
    @MethodSource("fallbackIdentifiers")
    void fallbackIsValidFromFirstStringProtocol(int type, String expected) {
        assertEncodedIdentifier(type, ProtocolInfo.v1_8_0, false, expected);
    }

    /**
     * 用协议对应的 AvailableEntityIdentifiers 数据独立校验回退标识符，不依赖编码字节。
     * <p>
     * Independently validates the fallback against the protocol's advertised entity identifier
     * list instead of relying on the encoded bytes.
     */
    static Stream<Arguments> identifierListChecks() {
        return Stream.of(
                Arguments.of(EntityTraderLlama.NETWORK_ID, ProtocolInfo.v1_8_0, "minecraft:llama"),
                Arguments.of(EntityTraderLlama.NETWORK_ID, ProtocolInfo.v1_19_0, "minecraft:llama"),
                Arguments.of(EntityNautilus.NETWORK_ID, ProtocolInfo.v1_8_0, "minecraft:squid"),
                Arguments.of(EntityNautilus.NETWORK_ID, ProtocolInfo.v1_21_120, "minecraft:squid"),
                Arguments.of(EntityZombieNautilus.NETWORK_ID, ProtocolInfo.v1_8_0, "minecraft:drowned"),
                Arguments.of(EntityZombieNautilus.NETWORK_ID, ProtocolInfo.v1_21_120, "minecraft:drowned"),
                Arguments.of(EntityParched.NETWORK_ID, ProtocolInfo.v1_8_0, "minecraft:skeleton"),
                Arguments.of(EntityParched.NETWORK_ID, ProtocolInfo.v1_21_120, "minecraft:skeleton"),
                Arguments.of(EntityCamelHusk.NETWORK_ID, ProtocolInfo.v1_8_0, "minecraft:zombie"),
                Arguments.of(EntityCamelHusk.NETWORK_ID, ProtocolInfo.v1_21_120, "minecraft:zombie"),
                Arguments.of(EntitySulfurCube.NETWORK_ID, ProtocolInfo.v1_8_0, "minecraft:slime"),
                Arguments.of(EntitySulfurCube.NETWORK_ID, ProtocolInfo.v1_26_10, "minecraft:slime"),
                Arguments.of(EntityCushion.NETWORK_ID, ProtocolInfo.v1_8_0, "minecraft:armor_stand"),
                Arguments.of(EntityCushion.NETWORK_ID, ProtocolInfo.v1_26_30, "minecraft:armor_stand"),
                Arguments.of(EntityFrostbite.NETWORK_ID, ProtocolInfo.v1_8_0, "minecraft:zombie"),
                Arguments.of(EntityFrostbite.NETWORK_ID, ProtocolInfo.v1_26_60, "minecraft:zombie"),
                Arguments.of(EntityFrostbite.NETWORK_ID, ProtocolInfo.v1_26_70, "minecraft:frostbite"),
                Arguments.of(EntityIceBall.NETWORK_ID, ProtocolInfo.v1_8_0, "minecraft:snowball"),
                Arguments.of(EntityIceBall.NETWORK_ID, ProtocolInfo.v1_26_60, "minecraft:snowball"),
                Arguments.of(EntityIceBall.NETWORK_ID, ProtocolInfo.v1_26_70, "minecraft:ice_ball"),
                Arguments.of(EntityElderGuardianGhost.NETWORK_ID, ProtocolInfo.v1_8_0, "minecraft:elder_guardian"),
                Arguments.of(EntityElderGuardianGhost.NETWORK_ID, ProtocolInfo.v1_10_0, "minecraft:elder_guardian"),
                Arguments.of(EntityIceBomb.NETWORK_ID, ProtocolInfo.v1_8_0, "minecraft:ice_bomb"),
                Arguments.of(EntityBalloon.NETWORK_ID, ProtocolInfo.v1_8_0, "minecraft:balloon"),
                Arguments.of(EntityAgent.NETWORK_ID, ProtocolInfo.v1_8_0, "minecraft:agent"),
                Arguments.of(EntityTripodCamera.NETWORK_ID, ProtocolInfo.v1_8_0, "minecraft:tripod_camera"),
                Arguments.of(EntityLeashKnot.NETWORK_ID, ProtocolInfo.v1_8_0, "minecraft:leash_knot")
        );
    }

    @ParameterizedTest(name = "v{1} advertises {2}")
    @MethodSource("identifierListChecks")
    void fallbackIdentifierIsAdvertisedByTargetProtocol(int type, int protocol, String expected) {
        Set<String> identifiers = advertisedIdentifiers(protocol);
        assertTrue(identifiers.contains(expected),
                () -> "Protocol " + protocol + " identifier list does not advertise " + expected
                        + " for network id " + type);
    }

    // ==================== Education / technical entities ====================

    static Stream<Arguments> educationIdentifiers() {
        return Stream.of(
                Arguments.of(EntityIceBomb.NETWORK_ID, "minecraft:ice_bomb"),
                Arguments.of(EntityBalloon.NETWORK_ID, "minecraft:balloon"),
                Arguments.of(EntityAgent.NETWORK_ID, "minecraft:agent"),
                Arguments.of(EntityTripodCamera.NETWORK_ID, "minecraft:tripod_camera"),
                Arguments.of(EntityLeashKnot.NETWORK_ID, "minecraft:leash_knot")
        );
    }

    /**
     * 教育版实体自 1.4 起已存在，字符串标识符路径起始于 1.8，因此不需要回退。
     * <p>
     * Education entities exist since 1.4 while the string-identifier path starts at 1.8,
     * so they must pass through unchanged.
     */
    @ParameterizedTest(name = "education id {0} at v313 -> {1}")
    @MethodSource("educationIdentifiers")
    void educationIdentifiersRemainUnchangedOnStringPath(int type, String expected) {
        assertEncodedIdentifier(type, ProtocolInfo.v1_8_0, false, expected);
    }

    /**
     * 1.8 之前的协议走数字 type 路径，不受字符串回退影响。
     * <p>
     * Protocols before 1.8 use the numeric type path and are unaffected by string fallbacks.
     */
    @Test
    void preStringProtocolsKeepNumericEntityType() {
        for (int type : new int[]{EntityIceBomb.NETWORK_ID, EntityBalloon.NETWORK_ID}) {
            AddEntityPacket pk = newPacket(type, ProtocolInfo.v1_7_0);
            pk.encode();

            var decoded = crossDecode(pk, org.cloudburstmc.protocol.bedrock.packet.AddEntityPacket.class);
            assertEquals(type, decoded.getEntityType(),
                    "v1.7.0 must keep the numeric entity type for id " + type);
            assertNull(decoded.getIdentifier(),
                    "v1.7.0 must not write an identifier string for id " + type);
        }
    }

    // ==================== NetEase ====================

    @Test
    void netEaseProtocolGatesMatchVanillaProtocol() {
        assertEncodedIdentifier(EntityNautilus.NETWORK_ID, ProtocolInfo.v1_21_130, true, "minecraft:nautilus");
        assertEncodedIdentifier(EntityNautilus.NETWORK_ID, ProtocolInfo.v1_21_124, true, "minecraft:squid");
    }

    // ==================== Helpers ====================

    private void assertEncodedIdentifier(int type, int protocol, boolean netEase, String expected) {
        AddEntityPacket pk = newPacket(type, protocol, netEase);
        pk.encode();

        var cbPacket = crossDecode(pk, org.cloudburstmc.protocol.bedrock.packet.AddEntityPacket.class);
        assertEquals(expected, cbPacket.getIdentifier(),
                "network id " + type + " at protocol " + protocol + (netEase ? " (NetEase)" : ""));
    }

    private static Set<String> advertisedIdentifiers(int protocol) {
        CompoundTag identifiers = Entity.getEntityIdentifiers(protocol);
        assertNotNull(identifiers, "No entity identifier list for protocol " + protocol);
        ListTag<CompoundTag> idList = identifiers.getList("idlist", CompoundTag.class);
        return idList.getAll().stream()
                .map(tag -> tag.getString("id"))
                .collect(Collectors.toSet());
    }

    private static AddEntityPacket newPacket(int type, int protocol) {
        return newPacket(type, protocol, false);
    }

    private static AddEntityPacket newPacket(int type, int protocol, boolean netEase) {
        AddEntityPacket pk = new AddEntityPacket();
        pk.protocol = protocol;
        pk.gameVersion = GameVersion.byProtocol(protocol, netEase);
        pk.entityUniqueId = 1L;
        pk.entityRuntimeId = 1L;
        pk.type = type;
        pk.id = null; // force getIdentifier() resolution via mapping/EntityManager
        pk.x = 0f;
        pk.y = 64f;
        pk.z = 0f;
        pk.metadata = new EntityMetadata();
        pk.attributes = new Attribute[0];
        pk.links = new EntityLink[0];
        pk.properties = new PropertySyncData(new int[]{}, new float[]{});
        return pk;
    }
}
