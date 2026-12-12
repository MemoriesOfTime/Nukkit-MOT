package cn.nukkit.network.protocol.regression.decode;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.inventory.transaction.data.ReleaseItemData;
import cn.nukkit.inventory.transaction.data.UseItemData;
import cn.nukkit.network.protocol.*;
import cn.nukkit.network.protocol.regression.AbstractPacketRegressionTest;
import cn.nukkit.network.protocol.types.NetworkInventoryAction;
import cn.nukkit.network.protocol.types.inventory.ContainerType;
import cn.nukkit.network.protocol.types.inventory.InventoryLayout;
import cn.nukkit.network.protocol.types.inventory.InventoryTabLeft;
import cn.nukkit.network.protocol.types.inventory.InventoryTabRight;
import cn.nukkit.utils.BinaryStream;
import io.netty.buffer.Unpooled;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.AdventureSetting;
import org.cloudburstmc.protocol.bedrock.data.CommandBlockMode;
import org.cloudburstmc.protocol.bedrock.data.LevelEvent;
import org.cloudburstmc.protocol.bedrock.data.ResourcePackType;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityEventType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Decode regression tests for miscellaneous bidirectional packets.
 * CB Protocol encodes, Nukkit-MOT decodes.
 */
public class MiscDecodeRegressionTest extends AbstractPacketRegressionTest {

    @BeforeAll
    static void setUp() {
        MockServer.init();
    }

    static Stream<Arguments> versionsPreV594() {
        return filteredVersionsRange(291, ProtocolInfo.v1_20_10);
    }

    static Stream<Arguments> versionsFrom407() {
        return filteredVersions(ProtocolInfo.v1_16_0);
    }

    static Stream<Arguments> versionsFrom630() {
        return filteredVersions(ProtocolInfo.v1_20_50);
    }

    static Stream<Arguments> versionsFrom622() {
        return filteredVersions(ProtocolInfo.v1_20_40);
    }

    static Stream<Arguments> versionsFrom313() {
        return filteredVersions(313);
    }

    static Stream<Arguments> versionsFrom332() {
        return filteredVersions(332);
    }

    static Stream<Arguments> versionsFrom388() {
        return filteredVersions(388);
    }

    static Stream<Arguments> versionsFrom388ToV685() {
        return filteredVersionsRange(388, ProtocolInfo.v1_21_0);
    }

    static Stream<Arguments> versionsV428ToV671() {
        return filteredVersionsRange(ProtocolInfo.v1_16_210, ProtocolInfo.v1_20_80);
    }

    static Stream<Arguments> versionsFrom712() {
        return filteredVersions(712);
    }

    static Stream<Arguments> versionsFrom465() {
        return filteredVersions(465);
    }

    static Stream<Arguments> versionsFrom800() {
        return filteredVersions(ProtocolInfo.v1_21_80);
    }

    static Stream<Arguments> versionsFrom503() {
        return filteredVersions(ProtocolInfo.v1_18_30);
    }

    static Stream<Arguments> versionsFrom527() {
        return filteredVersions(ProtocolInfo.v1_19_0);
    }

    static Stream<Arguments> versionsFrom560() {
        return filteredVersions(ProtocolInfo.v1_19_50);
    }

    static Stream<Arguments> versionsFrom407PreV844() {
        return filteredVersionsRange(ProtocolInfo.v1_16_0, ProtocolInfo.v1_21_111);
    }

    static Stream<Arguments> versionsFrom486() {
        return filteredVersions(ProtocolInfo.v1_18_10);
    }

    static Stream<Arguments> versionsFrom486BeforeVolumeRemoval() {
        return filteredVersionsRange(ProtocolInfo.v1_18_10, ProtocolInfo.v1_26_70);
    }

    static Stream<Arguments> versionsFrom575() {
        return filteredVersions(ProtocolInfo.v1_19_70);
    }

    static Stream<Arguments> versionsFrom594() {
        return filteredVersions(ProtocolInfo.v1_20_10);
    }

    static Stream<Arguments> versionsFrom554() {
        return filteredVersions(ProtocolInfo.v1_19_30);
    }

    static Stream<Arguments> versionsFrom407ToV471() {
        return filteredVersionsRange(ProtocolInfo.v1_16_0, ProtocolInfo.v1_17_40);
    }

    static Stream<Arguments> versionsFrom407ToV554() {
        return filteredVersionsRange(ProtocolInfo.v1_16_0, ProtocolInfo.v1_19_30);
    }

    static Stream<Arguments> versionsFrom471ToV554() {
        return filteredVersionsRange(ProtocolInfo.v1_17_40, ProtocolInfo.v1_19_30);
    }

    static Stream<Arguments> versionsFrom407ToV560() {
        return filteredVersionsRange(ProtocolInfo.v1_16_0, ProtocolInfo.v1_19_50);
    }

    static Stream<Arguments> versionsAt471() {
        return Stream.of(Arguments.of(ProtocolInfo.v1_17_40));
    }

    static Stream<Arguments> versionsAt486And686() {
        return Stream.of(
                Arguments.of(ProtocolInfo.v1_18_10),
                Arguments.of(ProtocolInfo.v1_21_2)
        );
    }

    static Stream<Arguments> versionsAt557() {
        return Stream.of(Arguments.of(ProtocolInfo.v1_19_40));
    }

    static Stream<Arguments> versionsAt575() {
        return Stream.of(Arguments.of(ProtocolInfo.v1_19_70));
    }

    static Stream<Arguments> versionsAt712() {
        return Stream.of(Arguments.of(ProtocolInfo.v1_21_20));
    }

    static Stream<Arguments> versionsAt729() {
        return Stream.of(Arguments.of(ProtocolInfo.v1_21_30));
    }

    static Stream<Arguments> versionsForCraftResultsDeprecatedItemInstance() {
        return Stream.of(
                Arguments.of(ProtocolInfo.v1_16_220),
                Arguments.of(ProtocolInfo.v1_17_40),
                Arguments.of(ProtocolInfo.v1_18_10),
                Arguments.of(ProtocolInfo.v1_21_30),
                Arguments.of(ProtocolInfo.CURRENT_PROTOCOL)
        );
    }

    static Stream<Arguments> versionsFrom818() {
        return filteredVersions(818);
    }

    static Stream<Arguments> versionsFrom898() {
        return filteredVersions(ProtocolInfo.v1_21_130_28);
    }

    static Stream<Arguments> versionsFrom431() {
        return filteredVersions(ProtocolInfo.v1_16_220);
    }

    static Stream<Arguments> versions407To428() {
        return filteredVersionsRange(ProtocolInfo.v1_16_0, ProtocolInfo.v1_16_220);
    }

    static Stream<Arguments> versionsFrom428to748() {
        return filteredVersionsRange(ProtocolInfo.v1_16_210, ProtocolInfo.v1_21_40);
    }

    static Stream<Arguments> versionsV766ToV800() {
        return filteredVersionsRange(ProtocolInfo.v1_21_50, ProtocolInfo.v1_21_80);
    }

    static Stream<Arguments> versionsV712ToV748() {
        return filteredVersionsRange(ProtocolInfo.v1_21_20, ProtocolInfo.v1_21_40);
    }

    static Stream<Arguments> versionsAtV662() {
        return Stream.of(Arguments.of(ProtocolInfo.v1_20_70));
    }

    static Stream<Arguments> versionsAtV527() {
        return Stream.of(Arguments.of(ProtocolInfo.v1_19_0));
    }

    static Stream<Arguments> versionsAtV944() {
        return Stream.of(Arguments.of(ProtocolInfo.v1_26_10));
    }

    static Stream<Arguments> versionsAt1001() {
        return Stream.of(Arguments.of(ProtocolInfo.v1_26_30));
    }

    private PlayerAuthInputPacket decodeNetEasePlayerAuthInput(int protocol, GameVersion gameVersion, long inputFlags) {
        BinaryStream stream = new BinaryStream();
        stream.putLFloat(10.5f);
        stream.putLFloat(20.5f);
        stream.putVector3f(1.25f, 64.0f, -3.5f);
        stream.putLFloat(0.25f);
        stream.putLFloat(-0.5f);
        stream.putLFloat(30.5f);
        stream.putUnsignedVarLong(inputFlags);
        stream.putUnsignedVarInt(cn.nukkit.network.protocol.types.InputMode.TOUCH.ordinal());
        stream.putUnsignedVarInt(cn.nukkit.network.protocol.types.ClientPlayMode.NORMAL.ordinal());
        if (protocol >= ProtocolInfo.v1_19_0_29) {
            stream.putUnsignedVarInt(cn.nukkit.network.protocol.types.AuthInteractionModel.CROSSHAIR.ordinal());
        }
        if (protocol >= ProtocolInfo.v1_21_40) {
            stream.putVector2f(5.0f, 6.0f);
        }
        stream.putUnsignedVarLong(123L);
        stream.putVector3f(0.1f, 0.2f, 0.3f);
        if (gameVersion.isNetEase() && protocol >= ProtocolInfo.v1_16_200) {
            stream.putBoolean(false);
        }
        if (protocol >= ProtocolInfo.v1_19_70_24) {
            stream.putVector2f(0.6f, -0.4f);
            if (protocol >= ProtocolInfo.v1_21_40) {
                stream.putVector3f(0.0f, 1.0f, 0.0f);
            }
            if (protocol >= ProtocolInfo.v1_21_50) {
                stream.putVector2f(-0.25f, 0.75f);
            }
        }
        if (gameVersion.isNetEase() && protocol >= ProtocolInfo.v1_21_50) {
            // fixed NetEase tail since 766
            stream.putBoolean(false);
            stream.putLFloat(0.5f);
            stream.putLFloat(-0.5f);
            stream.putBoolean(false);
            stream.putBoolean(true);
            stream.putByte(0);
        }

        PlayerAuthInputPacket packet = new PlayerAuthInputPacket();
        packet.protocol = protocol;
        packet.gameVersion = gameVersion;
        packet.setBuffer(stream.getBuffer());
        packet.decode();
        return packet;
    }

    // ==================== NetworkStackLatencyPacket ====================

    @ParameterizedTest(name = "NetworkStackLatencyPacket pre-v332 v{0}")
    @MethodSource("allVersions")
    void networkStackLatency(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.NetworkStackLatencyPacket();
        cb.setTimestamp(123456789L);
        cb.setFromServer(true);

        NetworkStackLatencyPacket nk = crossEncode(cb, NetworkStackLatencyPacket::new, protocol);

        assertEquals(123456789L, nk.timestamp);
        // fromServer field only present from protocol 332 onward
        if (protocol >= 332) {
            assertTrue(nk.fromServer);
        }
    }

    // ==================== TickSyncPacket ====================

    @ParameterizedTest(name = "TickSyncPacket v{0}")
    @MethodSource("versionsFrom388ToV685")
    void tickSync(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.TickSyncPacket();
        cb.setRequestTimestamp(100L);
        cb.setResponseTimestamp(200L);

        TickSyncPacket nk = crossEncode(cb, TickSyncPacket::new, protocol);

        assertEquals(100L, nk.getRequestTimestamp());
        assertEquals(200L, nk.getResponseTimestamp());
    }

    // ==================== FilterTextPacket ====================

    @ParameterizedTest(name = "FilterTextPacket v{0}")
    @MethodSource("versionsV428ToV671")
    void filterText(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.FilterTextPacket();
        cb.setText("hello world");
        cb.setFromServer(false);

        FilterTextPacket nk = crossEncode(cb, FilterTextPacket::new, protocol);

        assertEquals("hello world", nk.text);
        assertFalse(nk.fromServer);
    }

    static Stream<Arguments> versionsPreV898() {
        return filteredVersionsRange(291, ProtocolInfo.v1_21_130_28);
    }

    // ==================== AnimatePacket ====================

    @ParameterizedTest(name = "AnimatePacket v{0}")
    @MethodSource("allVersions")
    void animateSwingArm(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.AnimatePacket();
        cb.setAction(org.cloudburstmc.protocol.bedrock.packet.AnimatePacket.Action.SWING_ARM);
        cb.setRuntimeEntityId(77L);
        cb.setData(0.5f); // written for v859+, ignored by older serializers

        AnimatePacket nk = crossEncode(cb, AnimatePacket::new, protocol);

        assertEquals(AnimatePacket.Action.SWING_ARM, nk.action);
        assertEquals(77L, nk.eid);
        if (protocol >= ProtocolInfo.v1_21_120) { // v859
            assertEquals(0.5f, nk.data, 0.001f);
        }
    }

    @ParameterizedTest(name = "AnimatePacket ROW_RIGHT v{0}")
    @MethodSource("versionsPreV898")
    void animateRowRight(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.AnimatePacket();
        cb.setAction(org.cloudburstmc.protocol.bedrock.packet.AnimatePacket.Action.ROW_RIGHT);
        cb.setRuntimeEntityId(55L);
        cb.setRowingTime(3.0f);
        cb.setData(0.0f);

        AnimatePacket nk = crossEncode(cb, AnimatePacket::new, protocol);

        assertEquals(AnimatePacket.Action.ROW_RIGHT, nk.action);
        assertEquals(55L, nk.eid);
        assertEquals(3.0f, nk.rowingTime, 0.001f);
    }

    // ==================== EmotePacket ====================

    @ParameterizedTest(name = "EmotePacket v{0}")
    @MethodSource("versionsFrom388")
    void emotePacket(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.EmotePacket();
        cb.setRuntimeEntityId(55L);
        cb.setEmoteId("emote-abc-123");
        cb.setXuid("xuid12345");
        cb.setPlatformId("Windows");
        cb.setEmoteDuration(20);
        // flags left empty → byte 0

        EmotePacket nk = crossEncode(cb, EmotePacket::new, protocol);

        assertEquals(55L, nk.runtimeId);
        assertEquals("emote-abc-123", nk.emoteID);
        assertEquals(0, nk.flags);
        if (protocol >= 589) { // v1_20_0 (CB EmoteSerializer_v589 adds xuid/platformId)
            assertEquals("xuid12345", nk.xuid);
            assertEquals("Windows", nk.platformId);
        }
        if (protocol >= ProtocolInfo.v1_21_30) { // v729
            assertEquals(20L, nk.emoteDuration);
        }
    }

    // ==================== ResourcePackChunkRequestPacket ====================

    @ParameterizedTest(name = "ResourcePackChunkRequestPacket v{0}")
    @MethodSource("allVersions")
    void resourcePackChunkRequest(int protocol) {
        UUID packId = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ResourcePackChunkRequestPacket();
        cb.setPackId(packId);
        cb.setPackVersion("1.2.3");
        cb.setChunkIndex(3);

        ResourcePackChunkRequestPacket nk = crossEncode(cb, ResourcePackChunkRequestPacket::new, protocol);

        assertEquals(packId, nk.packId);
        assertEquals("1.2.3", nk.packVersion);
        assertEquals(3, nk.chunkIndex);
    }

    // ==================== EntityEventPacket ====================

    @ParameterizedTest(name = "EntityEventPacket v{0}")
    @MethodSource("allVersions")
    void entityEvent(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.EntityEventPacket();
        cb.setRuntimeEntityId(88L);
        cb.setType(EntityEventType.HURT);  // ID = 2 in typeMap
        cb.setData(5);

        EntityEventPacket nk = crossEncode(cb, EntityEventPacket::new, protocol);

        assertEquals(88L, nk.eid);
        assertEquals(2, nk.event); // HURT maps to ID 2
        assertEquals(5, nk.data);
    }

    // ==================== MobEquipmentPacket ====================

    @ParameterizedTest(name = "MobEquipmentPacket v{0}")
    @MethodSource("allVersions")
    void mobEquipment(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.MobEquipmentPacket();
        cb.setRuntimeEntityId(42L);
        cb.setItem(org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR);
        cb.setInventorySlot(1);
        cb.setHotbarSlot(2);
        cb.setContainerId(3);

        MobEquipmentPacket nk = crossEncode(cb, MobEquipmentPacket::new, protocol);

        assertEquals(42L, nk.eid);
        assertNotNull(nk.item);
        assertTrue(nk.item.isNull());
        assertEquals(1, nk.inventorySlot);
        assertEquals(2, nk.hotbarSlot);
        assertEquals(3, nk.windowId);
    }

    // ==================== MobArmorEquipmentPacket ====================

    @ParameterizedTest(name = "MobArmorEquipmentPacket v{0}")
    @MethodSource("allVersions")
    void mobArmorEquipment(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.MobArmorEquipmentPacket();
        cb.setRuntimeEntityId(77L);
        cb.setHelmet(org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR);
        cb.setChestplate(org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR);
        cb.setLeggings(org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR);
        cb.setBoots(org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR);
        if (protocol >= ProtocolInfo.v1_21_20) {
            cb.setBody(org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR);
        }

        MobArmorEquipmentPacket nk = crossEncode(cb, MobArmorEquipmentPacket::new, protocol);

        assertEquals(77L, nk.eid);
        assertEquals(4, nk.slots.length);
        assertTrue(java.util.Arrays.stream(nk.slots).allMatch(item -> item != null && item.isNull()));
        if (protocol >= ProtocolInfo.v1_21_20) {
            assertTrue(nk.body.isNull());
        }
    }

    // ==================== PlayerEnchantOptionsPacket ====================

    @ParameterizedTest(name = "PlayerEnchantOptionsPacket v{0}")
    @MethodSource("versionsFrom407")
    void playerEnchantOptions(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.PlayerEnchantOptionsPacket();
        cb.getOptions().add(new org.cloudburstmc.protocol.bedrock.data.inventory.EnchantOptionData(
                5,
                2,
                java.util.List.of(new org.cloudburstmc.protocol.bedrock.data.inventory.EnchantData(1, 3)),
                java.util.List.of(new org.cloudburstmc.protocol.bedrock.data.inventory.EnchantData(2, 4)),
                java.util.List.of(),
                "sharpness",
                99
        ));

        PlayerEnchantOptionsPacket nk = crossEncode(cb, PlayerEnchantOptionsPacket::new, protocol);

        assertEquals(1, nk.options.size());
        PlayerEnchantOptionsPacket.EnchantOptionData option = nk.options.get(0);
        assertEquals(5, option.getMinLevel());
        assertEquals(2, option.getPrimarySlot());
        assertEquals(1, option.getEnchants0().size());
        assertEquals(1, option.getEnchants1().size());
        assertEquals("sharpness", option.getEnchantName());
        assertEquals(99, option.getEnchantNetId());
    }

    // ==================== ScriptCustomEventPacket ====================

    @ParameterizedTest(name = "ScriptCustomEventPacket v{0}")
    @MethodSource("versionsPreV594")
    void scriptCustomEvent(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ScriptCustomEventPacket();
        cb.setEventName("testEvent");
        cb.setData("eventPayload");

        ScriptCustomEventPacket nk = crossEncode(cb, ScriptCustomEventPacket::new, protocol);

        assertEquals("testEvent", nk.eventName);
        assertArrayEquals("eventPayload".getBytes(StandardCharsets.UTF_8), nk.eventData);
    }

    // ==================== DebugInfoPacket ====================

    @ParameterizedTest(name = "DebugInfoPacket v{0}")
    @MethodSource("versionsFrom407")
    void debugInfo(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.DebugInfoPacket();
        cb.setUniqueEntityId(42L);
        cb.setData("debug string");

        DebugInfoPacket nk = crossEncode(cb, DebugInfoPacket::new, protocol);

        assertEquals(42L, nk.entityId);
        assertEquals("debug string", nk.data);
    }

    // ==================== ResourcePackClientResponsePacket ====================

    @ParameterizedTest(name = "ResourcePackClientResponsePacket v{0}")
    @MethodSource("allVersions")
    void resourcePackClientResponse(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ResourcePackClientResponsePacket();
        cb.setStatus(org.cloudburstmc.protocol.bedrock.packet.ResourcePackClientResponsePacket.Status.HAVE_ALL_PACKS);
        // empty pack list → count = 0

        ResourcePackClientResponsePacket nk = crossEncode(cb, ResourcePackClientResponsePacket::new, protocol);

        // HAVE_ALL_PACKS ordinal = 2 (NONE=0, REFUSED=1, HAVE_ALL_PACKS=2, COMPLETED=3)
        assertEquals(org.cloudburstmc.protocol.bedrock.packet.ResourcePackClientResponsePacket.Status.HAVE_ALL_PACKS.ordinal(),
                nk.responseStatus);
        assertEquals(0, nk.packEntries.length);
    }

    // ==================== PacketViolationWarningPacket ====================

    @ParameterizedTest(name = "PacketViolationWarningPacket v{0}")
    @MethodSource("versionsFrom407")
    void packetViolationWarning(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.PacketViolationWarningPacket();
        cb.setType(org.cloudburstmc.protocol.bedrock.data.PacketViolationType.MALFORMED_PACKET);
        cb.setSeverity(org.cloudburstmc.protocol.bedrock.data.PacketViolationSeverity.WARNING);
        cb.setPacketCauseId(55);
        cb.setContext("test context");

        PacketViolationWarningPacket nk = crossEncode(cb, PacketViolationWarningPacket::new, protocol);

        assertEquals(PacketViolationWarningPacket.PacketViolationType.MALFORMED_PACKET, nk.type);
        assertEquals(PacketViolationWarningPacket.PacketViolationSeverity.WARNING, nk.severity);
        assertEquals(55, nk.packetId);
        assertEquals("test context", nk.context);
    }

    // ==================== EmoteListPacket ====================

    @ParameterizedTest(name = "EmoteListPacket v{0}")
    @MethodSource("versionsFrom407")
    void emoteList(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.EmoteListPacket();
        cb.setRuntimeEntityId(33L);
        // empty pieceIds list → count = 0

        EmoteListPacket nk = crossEncode(cb, EmoteListPacket::new, protocol);

        assertEquals(33L, nk.runtimeId);
        assertEquals(0, nk.pieceIds.size());
    }

    // ==================== ToggleCrafterSlotRequestPacket ====================

    @ParameterizedTest(name = "ToggleCrafterSlotRequestPacket v{0}")
    @MethodSource("versionsFrom630")
    void toggleCrafterSlotRequest(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ToggleCrafterSlotRequestPacket();
        cb.setBlockPosition(Vector3i.from(5, 60, -3));
        cb.setSlot((byte) 4);
        cb.setDisabled(true);

        ToggleCrafterSlotRequestPacket nk = crossEncode(cb, ToggleCrafterSlotRequestPacket::new, protocol);

        assertEquals(5.0f, nk.blockPosition.x, 0.001f);
        assertEquals(60.0f, nk.blockPosition.y, 0.001f);
        assertEquals(-3.0f, nk.blockPosition.z, 0.001f);
        assertEquals(4, nk.slot);
        assertTrue(nk.disabled);
    }

    // ==================== SetPlayerInventoryOptionsPacket ====================

    @ParameterizedTest(name = "SetPlayerInventoryOptionsPacket v{0}")
    @MethodSource("versionsFrom630")
    void setPlayerInventoryOptions(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.SetPlayerInventoryOptionsPacket();
        cb.setLeftTab(org.cloudburstmc.protocol.bedrock.data.inventory.InventoryTabLeft.SURVIVAL);
        cb.setRightTab(org.cloudburstmc.protocol.bedrock.data.inventory.InventoryTabRight.CRAFTING);
        cb.setFiltering(true);
        cb.setLayout(org.cloudburstmc.protocol.bedrock.data.inventory.InventoryLayout.DEFAULT);
        cb.setCraftingLayout(org.cloudburstmc.protocol.bedrock.data.inventory.InventoryLayout.NONE);

        SetPlayerInventoryOptionsPacket nk = crossEncode(cb, SetPlayerInventoryOptionsPacket::new, protocol);

        // CB ordinals match NK ordinals: SURVIVAL=6, CRAFTING=2, DEFAULT=2(NK:RECIPE_BOOK), NONE=0
        assertEquals(InventoryTabLeft.SURVIVAL, nk.leftTab);
        assertEquals(InventoryTabRight.CRAFTING, nk.rightTab);
        assertTrue(nk.filtering);
        assertEquals(InventoryLayout.RECIPE_BOOK, nk.layout);
        assertEquals(InventoryLayout.NONE, nk.craftingLayout);
    }

    // ==================== ServerboundDiagnosticsPacket ====================

    @ParameterizedTest(name = "ServerboundDiagnosticsPacket v{0}")
    @MethodSource("versionsFrom712")
    void serverboundDiagnostics(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ServerboundDiagnosticsPacket();
        cb.setAvgFps(60.0f);
        cb.setAvgServerSimTickTimeMS(1.5f);
        cb.setAvgClientSimTickTimeMS(2.0f);
        cb.setAvgBeginFrameTimeMS(0.1f);
        cb.setAvgInputTimeMS(0.2f);
        cb.setAvgRenderTimeMS(10.0f);
        cb.setAvgEndFrameTimeMS(0.3f);
        cb.setAvgRemainderTimePercent(80.0f);
        cb.setAvgUnaccountedTimePercent(5.0f);
        if (protocol >= ProtocolInfo.v1_26_30) {
            cb.getWhiskerScopes().add(new org.cloudburstmc.protocol.bedrock.data.diagnostics.WhiskerScopeDataSummary(
                    "scope", "  ", 10L, 20L, 30L));
        }

        ServerboundDiagnosticsPacket nk = crossEncode(cb, ServerboundDiagnosticsPacket::new, protocol);

        assertEquals(60.0f, nk.avgFps, 0.001f);
        assertEquals(1.5f, nk.avgServerSimTickTimeMS, 0.001f);
        assertEquals(2.0f, nk.avgClientSimTickTimeMS, 0.001f);
        assertEquals(0.1f, nk.avgBeginFrameTimeMS, 0.001f);
        assertEquals(0.2f, nk.avgInputTimeMS, 0.001f);
        assertEquals(10.0f, nk.avgRenderTimeMS, 0.001f);
        assertEquals(0.3f, nk.avgEndFrameTimeMS, 0.001f);
        assertEquals(80.0f, nk.avgRemainderTimePercent, 0.001f);
        assertEquals(5.0f, nk.avgUnaccountedTimePercent, 0.001f);
        if (protocol >= ProtocolInfo.v1_26_30) {
            assertEquals(1, nk.whiskerScopes.size());
            ServerboundDiagnosticsPacket.WhiskerScopeDataSummary scope = nk.whiskerScopes.get(0);
            assertEquals("scope", scope.label);
            assertEquals("  ", scope.indentation);
            assertEquals(10L, scope.totalHighCostNS);
            assertEquals(20L, scope.totalMidCostNS);
            assertEquals(30L, scope.totalLowCostNS);
        }
    }

    // ==================== SubChunkRequestPacket ====================

    @ParameterizedTest(name = "SubChunkRequestPacket v{0}")
    @MethodSource("versionsAt1001")
    void subChunkRequestV1001(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.SubChunkRequestPacket();
        cb.setDimension(2);
        cb.setSubChunkPosition(org.cloudburstmc.math.vector.Vector3i.from(1000, -4, -1000));
        cb.getPositionOffsets().add(org.cloudburstmc.math.vector.Vector3i.from(1, -2, 3));
        cb.getPositionOffsets().add(org.cloudburstmc.math.vector.Vector3i.from(-4, 5, -6));

        SubChunkRequestPacket nk = crossEncode(cb, SubChunkRequestPacket::new, protocol);

        assertEquals(2, nk.dimension);
        assertEquals(1000, nk.subChunkPosition.x);
        assertEquals(-4, nk.subChunkPosition.y);
        assertEquals(-1000, nk.subChunkPosition.z);
        assertEquals(2, nk.positionOffsets.size());
        assertEquals(1, nk.positionOffsets.get(0).x);
        assertEquals(-2, nk.positionOffsets.get(0).y);
        assertEquals(3, nk.positionOffsets.get(0).z);
    }

    @ParameterizedTest(name = "SubChunkRequestPacket rejects too many offsets v{0}")
    @MethodSource("versionsAt1001")
    void subChunkRequestRejectsTooManyOffsetsV1001(int protocol) {
        BinaryStream stream = new BinaryStream();
        stream.putUnsignedVarInt(ProtocolInfo.SUB_CHUNK_REQUEST_PACKET);
        stream.putVarInt(2);
        stream.putUnsignedVarInt(8193);

        SubChunkRequestPacket nk = new SubChunkRequestPacket();
        nk.protocol = protocol;
        nk.gameVersion = GameVersion.byProtocol(protocol, false);
        nk.setBuffer(stream.getBuffer());
        nk.getUnsignedVarInt();

        assertThrows(IllegalArgumentException.class, nk::decode);
    }

    // ==================== CommandBlockUpdatePacket ====================

    @ParameterizedTest(name = "CommandBlockUpdatePacket (block) v{0}")
    @MethodSource("allVersions")
    void commandBlockUpdate(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.CommandBlockUpdatePacket();
        cb.setBlock(true);
        cb.setBlockPosition(Vector3i.from(10, 64, -5));
        cb.setMode(CommandBlockMode.REPEATING); // ordinal 1
        cb.setRedstoneMode(false);
        cb.setConditional(true);
        cb.setCommand("/say hello");
        cb.setLastOutput("");
        cb.setName("cmd1");
        cb.setFilteredName("cmd1");
        cb.setOutputTracked(true);
        cb.setTickDelay(5);
        cb.setExecutingOnFirstTick(false);

        CommandBlockUpdatePacket nk = crossEncode(cb, CommandBlockUpdatePacket::new, protocol);

        assertTrue(nk.isBlock);
        assertEquals(10, nk.x);
        assertEquals(64, nk.y);
        assertEquals(-5, nk.z);
        assertEquals(1, nk.commandBlockMode); // REPEATING ordinal = 1
        assertFalse(nk.isRedstoneMode);
        assertTrue(nk.isConditional);
        assertEquals("/say hello", nk.command);
        assertTrue(nk.shouldTrackOutput);
        if (protocol >= ProtocolInfo.v1_12_0) {
            assertEquals(5, nk.tickDelay);
            assertFalse(nk.executingOnFirstTick);
        }
        if (protocol >= ProtocolInfo.v1_21_60) {
            assertEquals("cmd1", nk.filteredName);
        }
    }

    // ==================== BossEventPacket ====================

    @ParameterizedTest(name = "BossEventPacket (health percent) v{0}")
    @MethodSource("allVersions")
    void bossEventHealthPercent(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.BossEventPacket();
        cb.setBossUniqueEntityId(100L);
        cb.setAction(org.cloudburstmc.protocol.bedrock.packet.BossEventPacket.Action.UPDATE_PERCENTAGE); // ordinal 4 = NK TYPE_HEALTH_PERCENT
        cb.setHealthPercentage(0.75f);

        BossEventPacket nk = crossEncode(cb, BossEventPacket::new, protocol);

        assertEquals(100L, nk.bossEid);
        assertEquals(BossEventPacket.TYPE_HEALTH_PERCENT, nk.type);
        assertEquals(0.75f, nk.healthPercent, 0.001f);
    }

    @ParameterizedTest(name = "BossEventPacket (hide) v{0}")
    @MethodSource("allVersions")
    void bossEventHide(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.BossEventPacket();
        cb.setBossUniqueEntityId(200L);
        cb.setAction(org.cloudburstmc.protocol.bedrock.packet.BossEventPacket.Action.REMOVE); // ordinal 2 = NK TYPE_HIDE

        BossEventPacket nk = crossEncode(cb, BossEventPacket::new, protocol);

        assertEquals(200L, nk.bossEid);
        assertEquals(BossEventPacket.TYPE_HIDE, nk.type);
    }

    // ==================== AdventureSettingsPacket ====================

    @ParameterizedTest(name = "AdventureSettingsPacket v{0}")
    @MethodSource("allVersions")
    void adventureSettings(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.AdventureSettingsPacket();
        cb.getSettings().add(AdventureSetting.AUTO_JUMP); // bit 5 (0x20 = 32) in flags1
        cb.setCommandPermission(org.cloudburstmc.protocol.bedrock.data.command.CommandPermission.GAME_DIRECTORS); // ordinal 1
        cb.setPlayerPermission(org.cloudburstmc.protocol.bedrock.data.PlayerPermission.MEMBER); // ordinal 1
        cb.setUniqueEntityId(999L);

        AdventureSettingsPacket nk = crossEncode(cb, AdventureSettingsPacket::new, protocol);

        assertEquals(32L, nk.flags); // AUTO_JUMP = bit 5 = 0x20
        assertEquals(1L, nk.commandPermission); // GAME_DIRECTORS ordinal = 1
        assertEquals(1L, nk.playerPermission); // MEMBER ordinal = 1
        assertEquals(999L, nk.entityUniqueId);
    }

    // ==================== ContainerClosePacket ====================

    @ParameterizedTest(name = "ContainerClosePacket v{0}")
    @MethodSource("allVersions")
    void containerClose(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ContainerClosePacket();
        cb.setId((byte) 5);
        cb.setServerInitiated(false);
        cb.setType(org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType.NONE);

        ContainerClosePacket nk = crossEncode(cb, ContainerClosePacket::new, protocol);

        assertEquals(5, nk.windowId);
        if (protocol >= ProtocolInfo.v1_16_100) {
            assertFalse(nk.wasServerInitiated);
        }
        if (protocol >= ProtocolInfo.v1_21_0) {
            assertEquals(ContainerType.NONE, nk.type);
        }
    }

    @ParameterizedTest(name = "ContainerClosePacket (server initiated) v{0}")
    @MethodSource("allVersions")
    void containerCloseServerInitiated(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ContainerClosePacket();
        cb.setId((byte) 5);
        if (protocol >= ProtocolInfo.v1_16_100) {
            cb.setServerInitiated(true);
        }
        if (protocol >= ProtocolInfo.v1_21_0) {
            cb.setType(org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType.CONTAINER);
        }

        ContainerClosePacket nk = crossEncode(cb, ContainerClosePacket::new, protocol);

        assertEquals(5, nk.windowId);
        if (protocol >= ProtocolInfo.v1_16_100) {
            assertTrue(nk.wasServerInitiated);
        }
        if (protocol >= ProtocolInfo.v1_21_0) {
            assertEquals(ContainerType.CONTAINER, nk.type);
        }
    }

    // ==================== RespawnPacket ====================

    @ParameterizedTest(name = "RespawnPacket v{0}")
    @MethodSource("allVersions")
    void respawn(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.RespawnPacket();
        cb.setPosition(org.cloudburstmc.math.vector.Vector3f.from(128.5f, 64.0f, -48.0f));
        cb.setState(org.cloudburstmc.protocol.bedrock.packet.RespawnPacket.State.CLIENT_READY); // ordinal 2
        cb.setRuntimeEntityId(77L);

        RespawnPacket nk = crossEncode(cb, RespawnPacket::new, protocol);

        assertEquals(128.5f, nk.x, 0.001f);
        assertEquals(64.0f, nk.y, 0.001f);
        assertEquals(-48.0f, nk.z, 0.001f);
        if (protocol >= 388) {
            assertEquals(RespawnPacket.STATE_CLIENT_READY_TO_SPAWN, nk.respawnState); // 2
            assertEquals(77L, nk.runtimeEntityId);
        }
    }

    // ==================== PlayerActionPacket ====================

    @ParameterizedTest(name = "PlayerActionPacket v{0}")
    @MethodSource("allVersions")
    void playerAction(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.PlayerActionPacket();
        cb.setRuntimeEntityId(55L);
        cb.setAction(org.cloudburstmc.protocol.bedrock.data.PlayerActionType.START_BREAK); // ordinal 0
        cb.setBlockPosition(Vector3i.from(10, 64, -5));
        cb.setResultPosition(Vector3i.from(10, 63, -5));
        cb.setFace(1);

        PlayerActionPacket nk = crossEncode(cb, PlayerActionPacket::new, protocol);

        assertEquals(55L, nk.entityId);
        assertEquals(PlayerActionPacket.ACTION_START_BREAK, nk.action); // 0
        assertEquals(10, nk.x);
        assertEquals(64, nk.y);
        assertEquals(-5, nk.z);
        assertEquals(1, nk.face);
        if (protocol >= ProtocolInfo.v1_19_0_29) {
            assertEquals(10, nk.resultPosition.x);
            assertEquals(63, nk.resultPosition.y);
            assertEquals(-5, nk.resultPosition.z);
        }
    }

    // ==================== MovePlayerPacket ====================

    @ParameterizedTest(name = "MovePlayerPacket v{0}")
    @MethodSource("allVersions")
    void movePlayer(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket();
        cb.setRuntimeEntityId(88L);
        cb.setPosition(org.cloudburstmc.math.vector.Vector3f.from(10.5f, 64.0f, -20.5f));
        cb.setRotation(org.cloudburstmc.math.vector.Vector3f.from(30.0f, 180.0f, 180.0f)); // pitch, yaw, headYaw
        cb.setMode(org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket.Mode.NORMAL); // ordinal 0
        cb.setOnGround(true);
        cb.setRidingRuntimeEntityId(0L);
        cb.setTick(1000L);

        MovePlayerPacket nk = crossEncode(cb, MovePlayerPacket::new, protocol);

        assertEquals(88L, nk.eid);
        assertEquals(10.5f, nk.x, 0.001f);
        assertEquals(64.0f, nk.y, 0.001f);
        assertEquals(-20.5f, nk.z, 0.001f);
        assertEquals(30.0f, nk.pitch, 0.001f);
        assertEquals(180.0f, nk.yaw, 0.001f);
        assertEquals(180.0f, nk.headYaw, 0.001f);
        assertEquals(MovePlayerPacket.MODE_NORMAL, nk.mode);
        assertTrue(nk.onGround);
        assertEquals(0L, nk.ridingEid);
        if (protocol >= ProtocolInfo.v1_16_100) {
            assertEquals(1000L, nk.frame);
        }
    }

    // ==================== PositionTrackingDBClientRequestPacket ====================

    @ParameterizedTest(name = "PositionTrackingDBClientRequestPacket v{0}")
    @MethodSource("versionsFrom407")
    void positionTrackingDBClientRequest(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.PositionTrackingDBClientRequestPacket();
        cb.setAction(org.cloudburstmc.protocol.bedrock.packet.PositionTrackingDBClientRequestPacket.Action.QUERY); // ordinal 0
        cb.setTrackingId(42);

        PositionTrackingDBClientRequestPacket nk = crossEncode(cb, PositionTrackingDBClientRequestPacket::new, protocol);

        assertEquals(PositionTrackingDBClientRequestPacket.Action.QUERY, nk.getAction());
        assertEquals(42, nk.getTrackingId());
    }

    // ==================== PositionTrackingDBServerBroadcastPacket ====================

    @ParameterizedTest(name = "PositionTrackingDBServerBroadcastPacket v{0}")
    @MethodSource("versionsFrom428to748")
    void positionTrackingDBServerBroadcast(int protocol) {
        byte[] tagBytes;
        try {
            // wire carries uncompressed network NBT, matching the encode side's writeNetwork
            tagBytes = cn.nukkit.nbt.NBTIO.writeNetwork(new cn.nukkit.nbt.tag.CompoundTag(""));
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }

        var stream = new cn.nukkit.utils.BinaryStream();
        stream.putUnsignedVarInt(ProtocolInfo.POS_TRACKING_SERVER_BROADCAST_PACKET);
        stream.putByte((byte) PositionTrackingDBServerBroadcastPacket.Action.UPDATE.ordinal());
        stream.putVarInt(42);
        stream.put(tagBytes);

        PositionTrackingDBServerBroadcastPacket nk = new PositionTrackingDBServerBroadcastPacket();
        nk.protocol = protocol;
        nk.setBuffer(stream.getBuffer());
        nk.getUnsignedVarInt();
        nk.decode();

        assertEquals(PositionTrackingDBServerBroadcastPacket.Action.UPDATE,
                readField(nk, "action", PositionTrackingDBServerBroadcastPacket.Action.class));
        assertEquals(42, readField(nk, "trackingId", Integer.class));
        assertNull(nk.getPosition());
    }

    // ==================== NPCRequestPacket ====================

    @ParameterizedTest(name = "NPCRequestPacket v{0}")
    @MethodSource("allVersions")
    void npcRequest(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.NpcRequestPacket();
        cb.setRuntimeEntityId(77L);
        cb.setRequestType(org.cloudburstmc.protocol.bedrock.data.NpcRequestType.SET_ACTION); // ordinal 0
        cb.setCommand("/say hello");
        cb.setActionType(2);
        cb.setSceneName("scene1");

        NPCRequestPacket nk = crossEncode(cb, NPCRequestPacket::new, protocol);

        assertEquals(77L, nk.entityRuntimeId);
        assertEquals(NPCRequestPacket.RequestType.SET_ACTIONS, nk.requestType); // ordinal 0
        assertEquals("/say hello", nk.commandString);
        assertEquals(2, nk.actionType);
        if (protocol >= ProtocolInfo.v1_17_10) {
            assertEquals("scene1", nk.sceneName);
        }
    }

    // ==================== CreatePhotoPacket ====================

    @ParameterizedTest(name = "CreatePhotoPacket v{0}")
    @MethodSource("versionsFrom465")
    void createPhoto(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.CreatePhotoPacket();
        cb.setId(12345L); // actorUniqueId
        cb.setPhotoName("photo_001");
        cb.setPhotoItemName("minecraft:photo");

        CreatePhotoPacket nk = crossEncode(cb, CreatePhotoPacket::new, protocol);

        assertEquals(12345L, nk.getActorUniqueId());
        assertEquals("photo_001", nk.getPhotoName());
        assertEquals("minecraft:photo", nk.getPhotoItemName());
    }

    // ==================== SetPlayerGameTypePacket ====================

    @ParameterizedTest(name = "SetPlayerGameTypePacket v{0}")
    @MethodSource("allVersions")
    void setPlayerGameType(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.SetPlayerGameTypePacket();
        cb.setGamemode(1); // creative

        SetPlayerGameTypePacket nk = crossEncode(cb, SetPlayerGameTypePacket::new, protocol);

        assertEquals(1, nk.gamemode);
    }

    // ==================== PlayerHotbarPacket ====================

    @ParameterizedTest(name = "PlayerHotbarPacket v{0}")
    @MethodSource("allVersions")
    void playerHotbar(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.PlayerHotbarPacket();
        cb.setSelectedHotbarSlot(3);
        cb.setContainerId(0); // INVENTORY
        cb.setSelectHotbarSlot(true);

        PlayerHotbarPacket nk = crossEncode(cb, PlayerHotbarPacket::new, protocol);

        assertEquals(3, nk.selectedHotbarSlot);
        assertEquals(0, nk.windowId);
        assertTrue(nk.selectHotbarSlot);
    }

    // ==================== ShowCreditsPacket ====================

    @ParameterizedTest(name = "ShowCreditsPacket v{0}")
    @MethodSource("allVersions")
    void showCredits(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ShowCreditsPacket();
        cb.setRuntimeEntityId(11L);
        cb.setStatus(org.cloudburstmc.protocol.bedrock.packet.ShowCreditsPacket.Status.END_CREDITS); // ordinal 1

        ShowCreditsPacket nk = crossEncode(cb, ShowCreditsPacket::new, protocol);

        assertEquals(11L, nk.eid);
        assertEquals(ShowCreditsPacket.STATUS_END_CREDITS, nk.status); // 1
    }

    // ==================== InteractPacket ====================

    @ParameterizedTest(name = "InteractPacket (open inventory) v{0}")
    @MethodSource("allVersions")
    void interactOpenInventory(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.InteractPacket();
        cb.setRuntimeEntityId(99L);
        cb.setAction(org.cloudburstmc.protocol.bedrock.packet.InteractPacket.Action.OPEN_INVENTORY); // ordinal 6
        cb.setMousePosition(null);

        InteractPacket nk = crossEncode(cb, InteractPacket::new, protocol);

        assertEquals(99L, nk.target);
        assertEquals(InteractPacket.ACTION_OPEN_INVENTORY, nk.action); // 6
    }

    // ==================== SetDifficultyPacket ====================

    @ParameterizedTest(name = "SetDifficultyPacket v{0}")
    @MethodSource("allVersions")
    void setDifficulty(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.SetDifficultyPacket();
        cb.setDifficulty(2); // NORMAL

        SetDifficultyPacket nk = crossEncode(cb, SetDifficultyPacket::new, protocol);

        assertEquals(2, nk.difficulty);
    }

    // ==================== DisconnectPacket ====================

    @ParameterizedTest(name = "DisconnectPacket v{0}")
    @MethodSource("allVersions")
    void disconnect(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.DisconnectPacket();
        cb.setReason(org.cloudburstmc.protocol.bedrock.data.DisconnectFailReason.UNKNOWN); // ordinal 0
        cb.setMessageSkipped(false);
        cb.setKickMessage("You have been disconnected.");
        cb.setFilteredMessage("You have been disconnected.");

        DisconnectPacket nk = crossEncode(cb, DisconnectPacket::new, protocol);

        assertFalse(nk.hideDisconnectionScreen);
        assertEquals("You have been disconnected.", nk.message);
        if (protocol >= ProtocolInfo.v1_20_40) { // v622
            assertEquals(cn.nukkit.network.protocol.types.DisconnectFailReason.UNKNOWN, nk.reason);
        }
        if (protocol >= ProtocolInfo.v1_21_20) { // v712
            assertEquals("You have been disconnected.", nk.filteredMessage);
        }
    }

    /**
     * Verifies that v1001 (1.26.30) DisconnectFailReason ordinals map correctly
     * between Nukkit-MOT and CloudburstMC. The enum is used as a wire varint
     * (ordinal), so any missing/duplicated entry would corrupt the reason.
     */
    @ParameterizedTest(name = "DisconnectPacket v{0} v1001 reasons round-trip")
    @MethodSource("versionsFrom622")
    void disconnectV1001Reasons(int protocol) {
        for (var cbReason : new org.cloudburstmc.protocol.bedrock.data.DisconnectFailReason[]{
                org.cloudburstmc.protocol.bedrock.data.DisconnectFailReason.HOST_DISCONNECTED,
                org.cloudburstmc.protocol.bedrock.data.DisconnectFailReason.EDITOR_JOIN_INTENT_POLICY_FAILURE,
                org.cloudburstmc.protocol.bedrock.data.DisconnectFailReason.NETHER_NET_IDENTITY_NOT_ALLOWED,
                org.cloudburstmc.protocol.bedrock.data.DisconnectFailReason.INVALID_NAME,
                org.cloudburstmc.protocol.bedrock.data.DisconnectFailReason.EXPIRED_TOKEN,
                org.cloudburstmc.protocol.bedrock.data.DisconnectFailReason.HOST_ACCEPTS_NO_TYPE_OF_AUTH,
                org.cloudburstmc.protocol.bedrock.data.DisconnectFailReason.NOT_AUTHENTICATED_FAST_FAIL,
                org.cloudburstmc.protocol.bedrock.data.DisconnectFailReason.EDITOR_NOT_ALLOWED,
                org.cloudburstmc.protocol.bedrock.data.DisconnectFailReason.MISSING_STRUCTURE_DATA,
                org.cloudburstmc.protocol.bedrock.data.DisconnectFailReason.NONCE_NOT_VALID,
                org.cloudburstmc.protocol.bedrock.data.DisconnectFailReason.SCRIPT_WATCHDOG_EXCEPTION
        }) {
            var cb = new org.cloudburstmc.protocol.bedrock.packet.DisconnectPacket();
            cb.setReason(cbReason);
            cb.setMessageSkipped(true);

            DisconnectPacket nk = crossEncode(cb, DisconnectPacket::new, protocol);

            // Ordinal is the wire value, so it must match for both the id and the constant name.
            assertEquals(cbReason.ordinal(), nk.reason.ordinal(),
                    "ordinal mismatch for " + cbReason + " at v" + protocol);
            assertEquals(cbReason.name(), nk.reason.name(),
                    "name mismatch for " + cbReason + " at v" + protocol);
        }
    }

    // ==================== PlayerLocationPacket ====================

    @ParameterizedTest(name = "PlayerLocationPacket v{0}")
    @MethodSource("versionsFrom800")
    void playerLocation(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.PlayerLocationPacket();
        cb.setType(org.cloudburstmc.protocol.bedrock.packet.PlayerLocationPacket.Type.COORDINATES); // ordinal 0
        cb.setTargetEntityId(55L);
        cb.setPosition(org.cloudburstmc.math.vector.Vector3f.from(10.5f, 64.0f, -20.5f));

        PlayerLocationPacket nk = crossEncode(cb, PlayerLocationPacket::new, protocol);

        assertEquals(PlayerLocationPacket.Type.COORDINATES, nk.getType());
        assertEquals(55L, nk.getTargetEntityId());
        assertEquals(10.5f, nk.getPosition().x, 0.001f);
        assertEquals(64.0f, nk.getPosition().y, 0.001f);
        assertEquals(-20.5f, nk.getPosition().z, 0.001f);
    }

    // ==================== TrimDataPacket ====================

    @ParameterizedTest(name = "TrimDataPacket v{0}")
    @MethodSource("versionsFrom582")
    void trimData(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.TrimDataPacket();
        cb.getPatterns().add(new org.cloudburstmc.protocol.bedrock.data.TrimPattern("minecraft:iron_ingot", "sentry"));
        cb.getMaterials().add(new org.cloudburstmc.protocol.bedrock.data.TrimMaterial(
                "gold", "yellow", "minecraft:gold_ingot"));

        TrimDataPacket nk = crossEncode(cb, TrimDataPacket::new, protocol);

        assertEquals(1, nk.getPatterns().size());
        assertEquals("minecraft:iron_ingot", nk.getPatterns().get(0).itemName());
        assertEquals("sentry", nk.getPatterns().get(0).patternId());
        assertEquals(1, nk.getMaterials().size());
        assertEquals("gold", nk.getMaterials().get(0).materialId());
        assertEquals("yellow", nk.getMaterials().get(0).color());
        assertEquals("minecraft:gold_ingot", nk.getMaterials().get(0).itemName());
    }

    // ==================== JigsawStructureDataPacket ====================

    @ParameterizedTest(name = "JigsawStructureDataPacket v{0}")
    @MethodSource("versionsFrom712")
    void jigsawStructureData(int protocol) {
        byte[] tagBytes;
        try {
            tagBytes = cn.nukkit.nbt.NBTIO.write(new cn.nukkit.nbt.tag.CompoundTag("")
                    .putString("name", "village/plains/houses")
                    .putInt("max_depth", 7), java.nio.ByteOrder.BIG_ENDIAN, false);
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }

        var stream = new cn.nukkit.utils.BinaryStream();
        stream.putUnsignedVarInt(ProtocolInfo.JIGSAW_STRUCTURE_DATA_PACKET);
        stream.put(tagBytes);

        JigsawStructureDataPacket nk = new JigsawStructureDataPacket();
        nk.protocol = protocol;
        nk.setBuffer(stream.getBuffer());
        nk.getUnsignedVarInt();
        nk.decode();

        assertNotNull(nk.nbt);
        assertEquals("village/plains/houses", nk.nbt.getString("name"));
        assertEquals(7, nk.nbt.getInt("max_depth"));
    }

    // ==================== LevelSoundEvent1Packet ====================

    static Stream<Arguments> versionsPreV332() {
        return filteredVersionsRange(291, 332);
    }

    @ParameterizedTest(name = "LevelSoundEvent1Packet v{0}")
    @MethodSource("versionsPreV332")
    void levelSoundEvent1(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.LevelSoundEvent1Packet();
        cb.setSound(org.cloudburstmc.protocol.bedrock.data.SoundEvent.HIT); // ID 1 in v291 typeMap
        cb.setPosition(org.cloudburstmc.math.vector.Vector3f.from(5.5f, 64.0f, -10.5f));
        cb.setExtraData(-1);
        cb.setPitch(1);
        cb.setBabySound(false);
        cb.setRelativeVolumeDisabled(false);

        LevelSoundEventPacketV1 nk = crossEncode(cb, LevelSoundEventPacketV1::new, protocol);

        assertEquals(1, nk.sound); // HIT = ID 1
        assertEquals(5.5f, nk.x, 0.001f);
        assertEquals(64.0f, nk.y, 0.001f);
        assertEquals(-10.5f, nk.z, 0.001f);
        assertEquals(-1, nk.extraData);
        assertEquals(1, nk.pitch);
        assertFalse(nk.isBabyMob);
        assertFalse(nk.isGlobal);
    }

    // ==================== LevelSoundEvent2Packet (v313-v766) ====================

    static Stream<Arguments> versionsFrom428() {
        return filteredVersions(ProtocolInfo.v1_16_210);
    }

    static Stream<Arguments> versionsFrom448() {
        return filteredVersions(ProtocolInfo.v1_17_10);
    }

    static Stream<Arguments> versionsFrom582() {
        return filteredVersions(ProtocolInfo.v1_19_80);
    }

    static Stream<Arguments> versionsFrom649() {
        return filteredVersions(ProtocolInfo.v1_20_60);
    }

    static Stream<Arguments> versionsFrom685() {
        return filteredVersions(ProtocolInfo.v1_21_0);
    }

    static Stream<Arguments> versionsFrom748PreV818() {
        return filteredVersionsRange(ProtocolInfo.v1_21_40, ProtocolInfo.v1_21_90);
    }

    static Stream<Arguments> versionsFrom729() {
        return filteredVersions(ProtocolInfo.v1_21_30);
    }

    static Stream<Arguments> versionsFrom924() {
        return filteredVersions(ProtocolInfo.v1_26_0);
    }

    static Stream<Arguments> versionsFrom313PreV786() {
        return filteredVersionsRange(313, ProtocolInfo.v1_21_70);
    }

    @ParameterizedTest(name = "LevelSoundEvent2Packet v{0}")
    @MethodSource("versionsFrom313PreV786")
    void levelSoundEvent2(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.LevelSoundEvent2Packet();
        cb.setSound(org.cloudburstmc.protocol.bedrock.data.SoundEvent.HIT); // ID 1 in typeMap
        cb.setPosition(org.cloudburstmc.math.vector.Vector3f.from(3.0f, 70.0f, -5.0f));
        cb.setExtraData(-1);
        cb.setIdentifier("");
        cb.setBabySound(false);
        cb.setRelativeVolumeDisabled(false);

        LevelSoundEventPacketV2 nk = crossEncode(cb, LevelSoundEventPacketV2::new, protocol);

        assertEquals(1, nk.sound); // HIT = ID 1
        assertEquals(3.0f, nk.x, 0.001f);
        assertEquals(70.0f, nk.y, 0.001f);
        assertEquals(-5.0f, nk.z, 0.001f);
        assertEquals(-1, nk.extraData);
        assertEquals("", nk.entityIdentifier);
        assertFalse(nk.isBabyMob);
        assertFalse(nk.isGlobal);
    }

    // ==================== LevelSoundEventPacket ====================

    @ParameterizedTest(name = "LevelSoundEventPacket v{0}")
    @MethodSource("versionsFrom332")
    void levelSoundEvent(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.LevelSoundEventPacket();
        cb.setSound(org.cloudburstmc.protocol.bedrock.data.SoundEvent.HIT); // ID 1 in v332 typeMap
        cb.setPosition(org.cloudburstmc.math.vector.Vector3f.from(5.5f, 64.0f, -10.5f));
        cb.setExtraData(-1);
        cb.setIdentifier("");
        cb.setBabySound(false);
        cb.setRelativeVolumeDisabled(false);
        cb.setEntityUniqueId(-1L);

        LevelSoundEventPacket nk = crossEncode(cb, LevelSoundEventPacket::new, protocol);

        assertEquals(1, nk.sound); // HIT = ID 1
        assertEquals(5.5f, nk.x, 0.001f);
        assertEquals(64.0f, nk.y, 0.001f);
        assertEquals(-10.5f, nk.z, 0.001f);
        assertEquals(-1, nk.extraData);
        assertEquals("", nk.entityIdentifier);
        assertFalse(nk.isBabyMob);
        assertFalse(nk.isGlobal);
        if (protocol >= ProtocolInfo.v1_21_70_24) {
            assertEquals(-1L, nk.entityUniqueId);
        }
    }

    @ParameterizedTest(name = "LevelSoundEventPacket string sound names v{0}")
    @MethodSource("versionsAt1001")
    void levelSoundEventV1001CommonSoundNames(int protocol) {
        assertLevelSoundEventV1001Name(protocol, org.cloudburstmc.protocol.bedrock.data.SoundEvent.STEP, LevelSoundEventPacket.SOUND_STEP);
        assertLevelSoundEventV1001Name(protocol, org.cloudburstmc.protocol.bedrock.data.SoundEvent.BREAK, LevelSoundEventPacket.SOUND_BREAK);
        assertLevelSoundEventV1001Name(protocol, org.cloudburstmc.protocol.bedrock.data.SoundEvent.ITEM_USE_ON, LevelSoundEventPacket.SOUND_ITEM_USE_ON);
        assertLevelSoundEventV1001Name(protocol, org.cloudburstmc.protocol.bedrock.data.SoundEvent.ATTACK, LevelSoundEventPacket.SOUND_ATTACK);
        assertLevelSoundEventV1001Name(protocol, org.cloudburstmc.protocol.bedrock.data.SoundEvent.USE_SMITHING_TABLE, LevelSoundEventPacket.SOUND_SMITHING_TABLE_USE);
    }

    @Test
    void levelSoundEventV1001DecodesCompleteCloudburstSoundNameSet() {
        // 只遍历 v1_26_30 codec 注册的声音；全局 SoundEvent 枚举自 Beta15 起包含
        // 1.26.70 新增声音 / iterate only the sounds registered by the v1_26_30 codec; the
        // global SoundEvent enum has contained 1.26.70-only sounds since Beta15
        var serializer = (org.cloudburstmc.protocol.bedrock.codec.v332.serializer.LevelSoundEventSerializer_v332)
                cn.nukkit.network.protocol.regression.ProtocolCodecMapping
                        .getCodec(ProtocolInfo.v1_26_30)
                        .getPacketDefinition(org.cloudburstmc.protocol.bedrock.packet.LevelSoundEventPacket.class)
                        .getSerializer();
        java.util.List<org.cloudburstmc.protocol.bedrock.data.SoundEvent> sounds = new java.util.ArrayList<>();
        serializer.getTypeMap().forEach((id, sound) -> sounds.add(sound));
        for (org.cloudburstmc.protocol.bedrock.data.SoundEvent sound : sounds) {
            String name = sound.getSerializeName();
            if ("undefined".equals(name)) {
                continue;
            }

            LevelSoundEventPacket nk = decodeLevelSoundEventV1001Name(sound);
            assertNotEquals(LevelSoundEventPacket.SOUND_UNDEFINED, nk.sound, "Unknown Nukkit sound id for Cloudburst sound name: " + name);
            assertEquals(nk.getCount(), nk.getOffset(), "LevelSoundEventPacket decode should consume the full payload");

            nk.encode();
            var cbRoundTrip = crossDecode(nk, org.cloudburstmc.protocol.bedrock.packet.LevelSoundEventPacket.class);
            assertNotNull(cbRoundTrip.getSound(), "Unknown Cloudburst sound name encoded after round trip for: " + name);
            assertEquals(name, cbRoundTrip.getSound().getSerializeName());
        }
    }

    private void assertLevelSoundEventV1001Name(int protocol, org.cloudburstmc.protocol.bedrock.data.SoundEvent sound, int expectedSound) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.LevelSoundEventPacket();
        cb.setSound(sound);
        cb.setPosition(org.cloudburstmc.math.vector.Vector3f.from(5.5f, 64.0f, -10.5f));
        cb.setExtraData(-1);
        cb.setIdentifier("");
        cb.setBabySound(false);
        cb.setRelativeVolumeDisabled(false);
        cb.setEntityUniqueId(-1L);

        LevelSoundEventPacket nk = crossEncode(cb, LevelSoundEventPacket::new, protocol);

        assertEquals(expectedSound, nk.sound);
        assertEquals(nk.getCount(), nk.getOffset(), "LevelSoundEventPacket decode should consume the full payload");
    }

    private LevelSoundEventPacket decodeLevelSoundEventV1001Name(org.cloudburstmc.protocol.bedrock.data.SoundEvent sound) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.LevelSoundEventPacket();
        cb.setSound(sound);
        cb.setPosition(org.cloudburstmc.math.vector.Vector3f.from(5.5f, 64.0f, -10.5f));
        cb.setExtraData(-1);
        cb.setIdentifier("");
        cb.setBabySound(false);
        cb.setRelativeVolumeDisabled(false);
        cb.setEntityUniqueId(-1L);

        return crossEncode(cb, LevelSoundEventPacket::new, ProtocolInfo.v1_26_30);
    }

    // ==================== BlockEntityDataPacket ====================

    @ParameterizedTest(name = "BlockEntityDataPacket v{0}")
    @MethodSource("allVersions")
    void blockEntityData(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.BlockEntityDataPacket();
        cb.setBlockPosition(Vector3i.from(10, 64, -5));
        cb.setData(org.cloudburstmc.nbt.NbtMap.EMPTY);

        BlockEntityDataPacket nk = crossEncode(cb, BlockEntityDataPacket::new, protocol);

        assertEquals(10, nk.x);
        assertEquals(64, nk.y);
        assertEquals(-5, nk.z);
        assertNotNull(nk.namedTag);
        assertTrue(nk.namedTag.length > 0);
    }

    // ==================== MapCreateLockedCopyPacket ====================

    static Stream<Arguments> versionsFrom354() {
        return filteredVersions(354);
    }

    @ParameterizedTest(name = "MapCreateLockedCopyPacket v{0}")
    @MethodSource("versionsFrom354")
    void mapCreateLockedCopy(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.MapCreateLockedCopyPacket();
        cb.setOriginalMapId(111111L);
        cb.setNewMapId(222222L);

        MapCreateLockedCopyPacket nk = crossEncode(cb, MapCreateLockedCopyPacket::new, protocol);

        assertEquals(111111L, nk.originalMapId);
        assertEquals(222222L, nk.newMapId);
    }

    // ==================== TextPacket ====================

    @ParameterizedTest(name = "TextPacket SYSTEM v{0}")
    @MethodSource("allVersions")
    void textPacketSystem(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.TextPacket();
        cb.setType(org.cloudburstmc.protocol.bedrock.packet.TextPacket.Type.SYSTEM);
        cb.setNeedsTranslation(false);
        cb.setMessage("Hello World");
        cb.setXuid("");
        cb.setPlatformChatId("");
        cb.setSourceName("");
        cb.setFilteredMessage("");

        TextPacket nk = crossEncode(cb, TextPacket::new, protocol);

        assertEquals(TextPacket.TYPE_SYSTEM, nk.type);
        assertEquals("Hello World", nk.message);
    }

    @ParameterizedTest(name = "TextPacket CHAT v{0}")
    @MethodSource("allVersions")
    void textPacketChat(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.TextPacket();
        cb.setType(org.cloudburstmc.protocol.bedrock.packet.TextPacket.Type.CHAT);
        cb.setNeedsTranslation(false);
        cb.setSourceName("Steve");
        cb.setMessage("Hello everyone");
        cb.setXuid("");
        cb.setPlatformChatId("");
        cb.setFilteredMessage("");

        TextPacket nk = crossEncode(cb, TextPacket::new, protocol);

        assertEquals(TextPacket.TYPE_CHAT, nk.type);
        assertEquals("Steve", nk.source);
        assertEquals("Hello everyone", nk.message);
    }

    // ==================== BookEditPacket ====================

    @ParameterizedTest(name = "BookEditPacket SIGN_BOOK v{0}")
    @MethodSource("allVersions")
    void bookEditSignBook(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.BookEditPacket();
        cb.setAction(org.cloudburstmc.protocol.bedrock.packet.BookEditPacket.Action.SIGN_BOOK);
        cb.setInventorySlot(0);
        cb.setTitle("My Book");
        cb.setAuthor("TestAuthor");
        cb.setXuid("1234567890");

        BookEditPacket nk = crossEncode(cb, BookEditPacket::new, protocol);

        assertEquals(BookEditPacket.Action.SIGN_BOOK, nk.action);
        assertEquals("My Book", nk.title);
        assertEquals("TestAuthor", nk.author);
        assertEquals("1234567890", nk.xuid);
    }

    @ParameterizedTest(name = "BookEditPacket SWAP_PAGES v{0}")
    @MethodSource("allVersions")
    void bookEditSwapPages(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.BookEditPacket();
        cb.setAction(org.cloudburstmc.protocol.bedrock.packet.BookEditPacket.Action.SWAP_PAGES);
        cb.setInventorySlot(0);
        cb.setPageNumber(2);
        cb.setSecondaryPageNumber(5);

        BookEditPacket nk = crossEncode(cb, BookEditPacket::new, protocol);

        assertEquals(BookEditPacket.Action.SWAP_PAGES, nk.action);
        assertEquals(2, nk.pageNumber);
        assertEquals(5, nk.secondaryPageNumber);
    }

    @ParameterizedTest(name = "BookEditPacket ADD_PAGE v{0}")
    @MethodSource("allVersions")
    void bookEditAddPage(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.BookEditPacket();
        cb.setAction(org.cloudburstmc.protocol.bedrock.packet.BookEditPacket.Action.ADD_PAGE);
        cb.setInventorySlot(0);
        cb.setPageNumber(1);
        cb.setText("Page content");
        cb.setPhotoName("");

        BookEditPacket nk = crossEncode(cb, BookEditPacket::new, protocol);

        assertEquals(BookEditPacket.Action.ADD_PAGE, nk.action);
        assertEquals(1, nk.pageNumber);
        assertEquals("Page content", nk.text);
        assertEquals("", nk.photoName);
    }

    // ==================== CommandRequestPacket ====================

    @ParameterizedTest(name = "CommandRequestPacket v{0}")
    @MethodSource("allVersions")
    void commandRequest(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.CommandRequestPacket();
        cb.setCommand("/say Hello");
        cb.setCommandOriginData(new org.cloudburstmc.protocol.bedrock.data.command.CommandOriginData(
                org.cloudburstmc.protocol.bedrock.data.command.CommandOriginType.PLAYER,
                java.util.UUID.randomUUID(),
                "",
                0L
        ));
        cb.setInternal(false);

        CommandRequestPacket nk = crossEncode(cb, CommandRequestPacket::new, protocol);

        assertEquals("/say Hello", nk.command);
        assertEquals(cn.nukkit.network.protocol.types.CommandOriginData.Origin.PLAYER, nk.data.type);
        assertFalse(nk.internal);
    }

    // ==================== MoveEntityAbsolutePacket ====================

    @ParameterizedTest(name = "MoveEntityAbsolutePacket v{0}")
    @MethodSource("allVersions")
    void moveEntityAbsolute(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.MoveEntityAbsolutePacket();
        cb.setRuntimeEntityId(33L);
        cb.setOnGround(true);
        cb.setTeleported(false);
        cb.setForceMove(false);
        cb.setPosition(org.cloudburstmc.math.vector.Vector3f.from(5.5f, 64.0f, -10.5f));
        // three distinct angles so a yaw/headYaw byte-order swap cannot pass
        // (160 rather than 180: the byte angle for 180 reads back as -180)
        cb.setRotation(org.cloudburstmc.math.vector.Vector3f.from(30.0f, 90.0f, 160.0f)); // pitch, yaw, headYaw

        MoveEntityAbsolutePacket nk = crossEncode(cb, MoveEntityAbsolutePacket::new, protocol);

        assertEquals(33L, nk.eid);
        assertTrue(nk.onGround);
        assertFalse(nk.teleport);
        assertEquals(5.5f, (float) nk.x, 0.5f);  // byte-angle precision ~1.4 degrees
        assertEquals(64.0f, (float) nk.y, 0.5f);
        assertEquals(-10.5f, (float) nk.z, 0.5f);
        assertEquals(30.0f, nk.pitch, 2.0f); // byte-angle ~1.4 degree precision
        assertEquals(90.0f, nk.yaw, 2.0f);
        assertEquals(160.0f, nk.headYaw, 2.0f);
    }

    // ==================== InteractPacket ====================

    @ParameterizedTest(name = "InteractPacket MOUSEOVER v{0}")
    @MethodSource("allVersions")
    void interactMouseover(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.InteractPacket();
        cb.setAction(org.cloudburstmc.protocol.bedrock.packet.InteractPacket.Action.MOUSEOVER);
        cb.setRuntimeEntityId(33L);
        cb.setMousePosition(org.cloudburstmc.math.vector.Vector3f.from(0.5f, 1.0f, 0.0f));

        InteractPacket nk = crossEncode(cb, InteractPacket::new, protocol);

        assertEquals(InteractPacket.ACTION_MOUSEOVER, nk.action);
        assertEquals(33L, nk.target);
        // Pre-v1_2_0 (protocol < 137) no position; all our supported protocols >= 291 have it
        assertEquals(0.5f, nk.x, 0.001f);
        assertEquals(1.0f, nk.y, 0.001f);
        assertEquals(0.0f, nk.z, 0.001f);
    }

    // ==================== ShowProfilePacket ====================

    @ParameterizedTest(name = "ShowProfilePacket v{0}")
    @MethodSource("allVersions")
    void showProfile(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ShowProfilePacket();
        cb.setXuid("2535454796833386");

        ShowProfilePacket nk = crossEncode(cb, ShowProfilePacket::new, protocol);

        assertEquals("2535454796833386", nk.xuid);
    }

    // ==================== TransferPacket ====================

    @ParameterizedTest(name = "TransferPacket v{0}")
    @MethodSource("allVersions")
    void transfer(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.TransferPacket();
        cb.setAddress("play.example.com");
        cb.setPort(19132);
        cb.setReloadWorld(false);

        TransferPacket nk = crossEncode(cb, TransferPacket::new, protocol);

        assertEquals("play.example.com", nk.address);
        assertEquals(19132, nk.port);
        if (protocol >= ProtocolInfo.v1_21_30) { // v729
            assertFalse(nk.reloadWorld);
        }
    }

    // ==================== UpdatePlayerGameTypePacket ====================

    @ParameterizedTest(name = "UpdatePlayerGameTypePacket v{0}")
    @MethodSource("versionsFrom407")
    void updatePlayerGameType(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.UpdatePlayerGameTypePacket();
        cb.setGameType(org.cloudburstmc.protocol.bedrock.data.GameType.CREATIVE);
        cb.setEntityId(99L);
        cb.setTick(500L);

        UpdatePlayerGameTypePacket nk = crossEncode(cb, UpdatePlayerGameTypePacket::new, protocol);

        assertEquals(cn.nukkit.network.protocol.types.GameType.CREATIVE, nk.gameType);
        assertEquals(99L, nk.entityId);
        if (protocol >= ProtocolInfo.v1_20_80) { // v671
            assertEquals(500L, nk.tick);
        }
    }

    // ==================== ChangeMobPropertyPacket ====================

    @ParameterizedTest(name = "ChangeMobPropertyPacket v{0}")
    @MethodSource("versionsFrom503")
    void changeMobProperty(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ChangeMobPropertyPacket();
        cb.setUniqueEntityId(12L);
        cb.setProperty("minecraft:is_angry");
        cb.setBoolValue(true);
        cb.setStringValue("");
        cb.setIntValue(0);
        cb.setFloatValue(0.0f);

        ChangeMobPropertyPacket nk = crossEncode(cb, ChangeMobPropertyPacket::new, protocol);

        assertEquals(12L, nk.getUniqueEntityId());
        assertEquals("minecraft:is_angry", nk.getProperty());
        assertTrue(nk.isBoolValue());
    }

    // ==================== AgentAnimationPacket ====================

    @ParameterizedTest(name = "AgentAnimationPacket v{0}")
    @MethodSource("versionsFrom594")
    void agentAnimation(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.AgentAnimationPacket();
        cb.setAnimation((byte) 0); // ARM_SWING
        cb.setRuntimeEntityId(77L);

        AgentAnimationPacket nk = crossEncode(cb, AgentAnimationPacket::new, protocol);

        assertEquals(0, nk.animation);
        assertEquals(77L, nk.runtimeEntityId);
    }

    // ==================== PhotoTransferPacket ====================

    @ParameterizedTest(name = "PhotoTransferPacket v{0}")
    @MethodSource("allVersions")
    void photoTransfer(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.PhotoTransferPacket();
        cb.setName("photo_001.png");
        cb.setData("rawbytes".getBytes(StandardCharsets.UTF_8));
        cb.setBookId("book-uuid-123");
        cb.setPhotoType(org.cloudburstmc.protocol.bedrock.data.PhotoType.PORTFOLIO);
        cb.setSourceType(org.cloudburstmc.protocol.bedrock.data.PhotoType.PORTFOLIO);
        cb.setOwnerId(55L);
        cb.setNewPhotoName("photo_new.png");

        PhotoTransferPacket nk = crossEncode(cb, PhotoTransferPacket::new, protocol);

        assertEquals("photo_001.png", nk.photoName);
        assertEquals("rawbytes", nk.photoData);
        assertEquals("book-uuid-123", nk.bookId);
        if (protocol >= ProtocolInfo.v1_17_30) { // v465
            assertEquals(55L, nk.ownerActorUniqueId);
            assertEquals("photo_new.png", nk.newPhotoName);
        }
    }

    // ==================== UpdateClientInputLocksPacket ====================

    @ParameterizedTest(name = "UpdateClientInputLocksPacket v{0}")
    @MethodSource("versionsFrom560")
    void updateClientInputLocks(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.UpdateClientInputLocksPacket();
        cb.setLockComponentData(0); // no locks
        cb.setServerPosition(org.cloudburstmc.math.vector.Vector3f.from(1.5f, 64.5f, -2.5f));

        UpdateClientInputLocksPacket nk = crossEncode(cb, UpdateClientInputLocksPacket::new, protocol);

        assertEquals(0, nk.lockComponentData);
        if (protocol < ProtocolInfo.v1_26_10) {
            assertEquals(1.5f, nk.serverPosition.x, 0.001f);
            assertEquals(64.5f, nk.serverPosition.y, 0.001f);
            assertEquals(-2.5f, nk.serverPosition.z, 0.001f);
        }
    }

    // ==================== UnlockedRecipesPacket ====================

    @ParameterizedTest(name = "UnlockedRecipesPacket v{0}")
    @MethodSource("versionsFrom575")
    void unlockedRecipes(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.UnlockedRecipesPacket();
        cb.setAction(org.cloudburstmc.protocol.bedrock.packet.UnlockedRecipesPacket.ActionType.NEWLY_UNLOCKED);
        cb.getUnlockedRecipes().add("minecraft:crafting_table");
        cb.getUnlockedRecipes().add("minecraft:furnace");

        UnlockedRecipesPacket nk = crossEncode(cb, UnlockedRecipesPacket::new, protocol);

        assertEquals(UnlockedRecipesPacket.ActionType.NEWLY_UNLOCKED, nk.getAction());
        assertEquals(2, nk.getUnlockedRecipes().size());
        assertTrue(nk.getUnlockedRecipes().contains("minecraft:crafting_table"));
        assertTrue(nk.getUnlockedRecipes().contains("minecraft:furnace"));
    }

    // ==================== ContainerOpenPacket ====================

    @ParameterizedTest(name = "ContainerOpenPacket v{0}")
    @MethodSource("allVersions")
    void containerOpen(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ContainerOpenPacket();
        cb.setId((byte) 3);
        cb.setType(org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType.CONTAINER); // id=0
        cb.setBlockPosition(Vector3i.from(8, 64, -4));
        cb.setUniqueEntityId(-1L);

        ContainerOpenPacket nk = crossEncode(cb, ContainerOpenPacket::new, protocol);

        assertEquals(3, nk.windowId);
        assertEquals(0, nk.type); // CONTAINER id = 0
        assertEquals(8, nk.x);
        assertEquals(64, nk.y);
        assertEquals(-4, nk.z);
        assertEquals(-1L, nk.entityId);
    }

    // ==================== PlayerArmorDamagePacket ====================

    @ParameterizedTest(name = "PlayerArmorDamagePacket v{0}")
    @MethodSource("versionsFrom407PreV844")
    void playerArmorDamage(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.PlayerArmorDamagePacket();
        cb.getFlags().add(org.cloudburstmc.protocol.bedrock.data.PlayerArmorDamageFlag.HELMET);
        cb.getFlags().add(org.cloudburstmc.protocol.bedrock.data.PlayerArmorDamageFlag.BOOTS);
        cb.getDamage()[0] = 3; // HELMET
        cb.getDamage()[3] = 2; // BOOTS

        PlayerArmorDamagePacket nk = crossEncode(cb, PlayerArmorDamagePacket::new, protocol);

        assertTrue(nk.flags.contains(PlayerArmorDamagePacket.PlayerArmorDamageFlag.HELMET));
        assertTrue(nk.flags.contains(PlayerArmorDamagePacket.PlayerArmorDamageFlag.BOOTS));
        assertEquals(3, nk.damage[0]); // HELMET
        assertEquals(2, nk.damage[3]); // BOOTS
    }

    // ==================== PlayerStartItemCoolDownPacket ====================

    @ParameterizedTest(name = "PlayerStartItemCoolDownPacket v{0}")
    @MethodSource("versionsFrom486")
    void playerStartItemCoolDown(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.PlayerStartItemCooldownPacket();
        cb.setItemCategory("minecraft:goat_horn");
        cb.setCooldownDuration(40);

        PlayerStartItemCoolDownPacket nk = crossEncode(cb, PlayerStartItemCoolDownPacket::new, protocol);

        assertEquals("minecraft:goat_horn", nk.getItemCategory());
        assertEquals(40, nk.getCoolDownDuration());
    }

    // ==================== SetTitlePacket ====================

    @ParameterizedTest(name = "SetTitlePacket TITLE v{0}")
    @MethodSource("allVersions")
    void setTitleTitle(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.SetTitlePacket();
        cb.setType(org.cloudburstmc.protocol.bedrock.packet.SetTitlePacket.Type.TITLE);
        cb.setText("Hello World");
        cb.setFadeInTime(10);
        cb.setStayTime(70);
        cb.setFadeOutTime(20);
        cb.setXuid("");
        cb.setPlatformOnlineId("");
        cb.setFilteredTitleText("");

        SetTitlePacket nk = crossEncode(cb, SetTitlePacket::new, protocol);

        assertEquals(SetTitlePacket.TYPE_TITLE, nk.type);
        assertEquals("Hello World", nk.text);
        assertEquals(10, nk.fadeInTime);
        assertEquals(70, nk.stayTime);
        assertEquals(20, nk.fadeOutTime);
    }

    // ==================== ToastRequestPacket ====================

    @ParameterizedTest(name = "ToastRequestPacket v{0}")
    @MethodSource("versionsFrom527")
    void toastRequest(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ToastRequestPacket();
        cb.setTitle("Server Message");
        cb.setContent("Welcome to the server!");

        ToastRequestPacket nk = crossEncode(cb, ToastRequestPacket::new, protocol);

        assertEquals("Server Message", nk.title);
        assertEquals("Welcome to the server!", nk.content);
    }

    // ==================== CodeBuilderPacket ====================

    @ParameterizedTest(name = "CodeBuilderPacket v{0}")
    @MethodSource("versionsFrom407")
    void codeBuilder(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.CodeBuilderPacket();
        cb.setUrl("https://code.minecraft.net/session/abc");
        cb.setOpening(true);

        CodeBuilderPacket nk = crossEncode(cb, CodeBuilderPacket::new, protocol);

        assertEquals("https://code.minecraft.net/session/abc", nk.url);
        assertTrue(nk.isOpening);
    }

    // ==================== OnScreenTextureAnimationPacket ====================

    @ParameterizedTest(name = "OnScreenTextureAnimationPacket v{0}")
    @MethodSource("versionsFrom354")
    void onScreenTextureAnimation(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.OnScreenTextureAnimationPacket();
        cb.setEffectId(1234L);

        OnScreenTextureAnimationPacket nk = crossEncode(cb, OnScreenTextureAnimationPacket::new, protocol);

        assertEquals(1234, nk.effectId);
    }

    // ==================== CurrentStructureFeaturePacket ====================

    @ParameterizedTest(name = "CurrentStructureFeaturePacket v{0}")
    @MethodSource("versionsFrom712")
    void currentStructureFeature(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.CurrentStructureFeaturePacket();
        cb.setCurrentStructureFeature("minecraft:trial_chambers");

        CurrentStructureFeaturePacket nk = crossEncode(cb, CurrentStructureFeaturePacket::new, protocol);

        assertEquals("minecraft:trial_chambers", nk.currentStructureFeature);
    }

    // ==================== ChangeDimensionPacket ====================

    @ParameterizedTest(name = "ChangeDimensionPacket v{0}")
    @MethodSource("allVersions")
    void changeDimension(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ChangeDimensionPacket();
        cb.setDimension(1); // Nether
        cb.setPosition(org.cloudburstmc.math.vector.Vector3f.from(128.0f, 64.0f, -64.0f));
        cb.setRespawn(true);
        cb.setLoadingScreenId(null);

        ChangeDimensionPacket nk = crossEncode(cb, ChangeDimensionPacket::new, protocol);

        assertEquals(1, nk.dimension);
        assertEquals(128.0f, nk.x, 0.001f);
        assertEquals(64.0f, nk.y, 0.001f);
        assertEquals(-64.0f, nk.z, 0.001f);
        assertTrue(nk.respawn);
    }

    // ==================== TakeItemEntityPacket ====================

    @ParameterizedTest(name = "TakeItemEntityPacket v{0}")
    @MethodSource("allVersions")
    void takeItemEntity(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.TakeItemEntityPacket();
        cb.setItemRuntimeEntityId(10L);
        cb.setRuntimeEntityId(20L);

        TakeItemEntityPacket nk = crossEncode(cb, TakeItemEntityPacket::new, protocol);

        assertEquals(10L, nk.target);
        assertEquals(20L, nk.entityId);
    }

    // ==================== NetworkChunkPublisherUpdatePacket ====================

    @ParameterizedTest(name = "NetworkChunkPublisherUpdatePacket v{0}")
    @MethodSource("versionsFrom313")
    void networkChunkPublisherUpdate(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.NetworkChunkPublisherUpdatePacket();
        cb.setPosition(Vector3i.from(100, 64, -200));
        cb.setRadius(8);

        NetworkChunkPublisherUpdatePacket nk = crossEncode(cb, NetworkChunkPublisherUpdatePacket::new, protocol);

        assertEquals(100, nk.position.x);
        assertEquals(64, nk.position.y);
        assertEquals(-200, nk.position.z);
        assertEquals(8, nk.radius);
    }

    // ==================== AwardAchievementPacket ====================

    @ParameterizedTest(name = "AwardAchievementPacket v{0}")
    @MethodSource("versionsFrom685")
    void awardAchievement(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.AwardAchievementPacket();
        cb.setAchievementId(42);

        AwardAchievementPacket nk = crossEncode(cb, AwardAchievementPacket::new, protocol);

        assertEquals(42, nk.achievementId);
    }

    // ==================== CameraShakePacket ====================

    @ParameterizedTest(name = "CameraShakePacket v{0}")
    @MethodSource("versionsFrom428")
    void cameraShake(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.CameraShakePacket();
        cb.setIntensity(0.5f);
        cb.setDuration(2.0f);
        cb.setShakeType(org.cloudburstmc.protocol.bedrock.data.CameraShakeType.ROTATIONAL); // ordinal 1
        cb.setShakeAction(org.cloudburstmc.protocol.bedrock.data.CameraShakeAction.ADD);    // ordinal 0

        CameraShakePacket nk = crossEncode(cb, CameraShakePacket::new, protocol);

        assertEquals(0.5f, nk.intensity, 0.001f);
        assertEquals(2.0f, nk.duration, 0.001f);
        assertEquals(CameraShakePacket.CameraShakeType.ROTATIONAL, nk.shakeType); // ordinal 1
        assertEquals(CameraShakePacket.CameraShakeAction.ADD, nk.shakeAction);    // ordinal 0
    }

    // ==================== ChunkRadiusUpdatedPacket ====================

    @ParameterizedTest(name = "ChunkRadiusUpdatedPacket v{0}")
    @MethodSource("allVersions")
    void chunkRadiusUpdated(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ChunkRadiusUpdatedPacket();
        cb.setRadius(10);

        ChunkRadiusUpdatedPacket nk = crossEncode(cb, ChunkRadiusUpdatedPacket::new, protocol);

        assertEquals(10, nk.radius);
    }

    // ==================== OpenSignPacket ====================

    @ParameterizedTest(name = "OpenSignPacket v{0}")
    @MethodSource("versionsFrom582")
    void openSign(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.OpenSignPacket();
        cb.setPosition(Vector3i.from(5, 64, -10));
        cb.setFrontSide(true);

        OpenSignPacket nk = crossEncode(cb, OpenSignPacket::new, protocol);

        assertEquals(5, nk.getPosition().x);
        assertEquals(64, nk.getPosition().y);
        assertEquals(-10, nk.getPosition().z);
        assertTrue(nk.isFrontSide());
    }

    // ==================== SetHudPacket ====================

    @ParameterizedTest(name = "SetHudPacket v{0}")
    @MethodSource("versionsFrom649")
    void setHud(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.SetHudPacket();
        cb.getElements().add(org.cloudburstmc.protocol.bedrock.data.HudElement.HOTBAR);   // ordinal 5
        cb.getElements().add(org.cloudburstmc.protocol.bedrock.data.HudElement.HEALTH);   // ordinal 6
        cb.setVisibility(org.cloudburstmc.protocol.bedrock.data.HudVisibility.HIDE);      // ordinal 0

        SetHudPacket nk = crossEncode(cb, SetHudPacket::new, protocol);

        assertEquals(2, nk.getElements().size());
        assertTrue(nk.getElements().contains(cn.nukkit.network.protocol.types.hub.HudElement.HOTBAR));
        assertTrue(nk.getElements().contains(cn.nukkit.network.protocol.types.hub.HudElement.HEALTH));
        assertEquals(cn.nukkit.network.protocol.types.hub.HudVisibility.HIDE, nk.getVisibility());
    }

    // ==================== SetMovementAuthorityPacket ====================

    @ParameterizedTest(name = "SetMovementAuthorityPacket v{0}")
    @MethodSource("versionsFrom748PreV818")
    void setMovementAuthority(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.SetMovementAuthorityPacket();
        cb.setMovementMode(org.cloudburstmc.protocol.bedrock.data.AuthoritativeMovementMode.SERVER); // ordinal 1

        SetMovementAuthorityPacket nk = crossEncode(cb, SetMovementAuthorityPacket::new, protocol);

        // SERVER ordinal = 1 → ServerAuthMovementMode.SERVER_AUTHORITATIVE_V2
        assertEquals(cn.nukkit.network.protocol.types.ServerAuthMovementMode.SERVER_AUTHORITATIVE_V2,
                nk.serverAuthMovementMode);
    }

    // ==================== NPCDialoguePacket ====================

    @ParameterizedTest(name = "NPCDialoguePacket v{0}")
    @MethodSource("versionsFrom448")
    void npcDialogue(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.NpcDialoguePacket();
        cb.setUniqueEntityId(999L);
        cb.setAction(org.cloudburstmc.protocol.bedrock.packet.NpcDialoguePacket.Action.OPEN); // ordinal 0
        cb.setDialogue("Welcome to the village!");
        cb.setSceneName("village_intro");
        cb.setNpcName("Village Elder");
        cb.setActionJson("{}");

        NPCDialoguePacket nk = crossEncode(cb, NPCDialoguePacket::new, protocol);

        assertEquals(999L, nk.getUniqueEntityId());
        assertEquals(NPCDialoguePacket.Action.OPEN, nk.getAction());
        assertEquals("Welcome to the village!", nk.getDialogue());
        assertEquals("village_intro", nk.getSceneName());
        assertEquals("Village Elder", nk.getNpcName());
        assertEquals("{}", nk.getActionJson());
    }

    // ==================== CameraAimAssistPacket ====================

    @ParameterizedTest(name = "CameraAimAssistPacket v{0}")
    @MethodSource("versionsFrom729")
    void cameraAimAssist(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.CameraAimAssistPacket();
        cb.setPresetId("default_preset");
        cb.setViewAngle(org.cloudburstmc.math.vector.Vector2f.from(45.0f, 30.0f));
        cb.setDistance(5.0f);
        cb.setTargetMode(org.cloudburstmc.protocol.bedrock.packet.CameraAimAssistPacket.TargetMode.ANGLE); // ordinal 0
        cb.setAction(org.cloudburstmc.protocol.bedrock.data.camera.AimAssistAction.SET); // ordinal 0
        cb.setShowDebugRender(false);

        CameraAimAssistPacket nk = crossEncode(cb, CameraAimAssistPacket::new, protocol);

        if (protocol >= ProtocolInfo.v1_21_50) { // v766
            assertEquals("default_preset", nk.getPresetId());
        }
        assertEquals(45.0f, nk.getViewAngle().x, 0.001f);
        assertEquals(30.0f, nk.getViewAngle().y, 0.001f);
        assertEquals(5.0f, nk.getDistance(), 0.001f);
        assertEquals(CameraAimAssistPacket.TargetMode.ANGLE, nk.getTargetMode());
        assertEquals(CameraAimAssistPacket.Action.SET, nk.getAction());
        if (protocol >= ProtocolInfo.v1_21_100) { // v827
            assertFalse(nk.isShowDebugRender());
        }
    }

    // ==================== AddBehaviorTreePacket ====================

    @ParameterizedTest(name = "AddBehaviorTreePacket v{0}")
    @MethodSource("allVersions")
    void addBehaviorTree(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.AddBehaviorTreePacket();
        cb.setBehaviorTreeJson("{\"type\":\"sequence\"}");

        AddBehaviorTreePacket nk = crossEncode(cb, AddBehaviorTreePacket::new, protocol);

        assertEquals("{\"type\":\"sequence\"}", nk.behaviorTreeJson);
    }

    // ==================== ServerboundDataStorePacket ====================

    @ParameterizedTest(name = "ServerboundDataStorePacket decode v{0}")
    @MethodSource("versionsFrom898")
    void serverboundDataStoreDecode(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ServerboundDataStorePacket();
        boolean v2259 = protocol >= ProtocolInfo.v1_26_70;
        if (v2259) {
            cb.getUpdate().setDataStoreName("screen_state:search/filters.keyword");
        } else {
            cb.getUpdate().setDataStoreName("screen_state");
            cb.getUpdate().setProperty("search");
            cb.getUpdate().setPath("filters.keyword");
        }
        cb.getUpdate().setData("village");
        cb.getUpdate().setUpdateCount(4);
        if (protocol >= ProtocolInfo.v1_26_0) {
            cb.getUpdate().setPathUpdateCount(6);
        }

        ServerboundDataStorePacket nk = crossEncode(cb, ServerboundDataStorePacket::new, protocol);

        assertNotNull(nk.getUpdate());
        assertEquals("screen_state", nk.getUpdate().getDataStoreName());
        assertEquals("search", nk.getUpdate().getProperty());
        assertEquals("filters.keyword", nk.getUpdate().getPath());
        assertEquals(cn.nukkit.network.protocol.types.datastore.DataStorePropertyType.STRING, nk.getUpdate().getPropertyType());
        assertEquals("village", nk.getUpdate().getData());
        assertEquals(4, nk.getUpdate().getPropertyUpdateCount());
        if (v2259) {
            assertEquals(4, nk.getUpdate().getPathUpdateCount());
        } else if (protocol >= ProtocolInfo.v1_26_0) {
            assertEquals(6, nk.getUpdate().getPathUpdateCount());
        } else {
            assertEquals(0, nk.getUpdate().getPathUpdateCount());
        }
    }

    @Test
    void serverboundDataStoreRejectsEmptyKeys() {
        // schema declares MinLength = 1 for Data Store Name and Property
        assertThrows(IllegalArgumentException.class, () -> decodeDataStoreFrame("", "prop", "path"),
                "empty Data Store Name must be rejected");
        assertThrows(IllegalArgumentException.class, () -> decodeDataStoreFrame("store", "", "path"),
                "empty Property must be rejected");
    }

    @Test
    void serverboundDataStoreAcceptsEmptyPath() {
        // Path has no MinLength in the schema
        ServerboundDataStorePacket nk = assertDoesNotThrow(() -> decodeDataStoreFrame("store", "prop", ""));
        assertEquals("", nk.getUpdate().getPath());
    }

    @Test
    void serverboundDataStoreRejectsOverLengthStrings() {
        assertThrows(IllegalArgumentException.class,
                () -> decodeDataStoreFrame("s".repeat(1001), "prop", "path"),
                "Data Store Name MaxLength is 1000");
        assertThrows(IllegalArgumentException.class,
                () -> decodeDataStoreFrame("store", "p".repeat(1001), "path"),
                "Property MaxLength is 1000");
        assertThrows(IllegalArgumentException.class,
                () -> decodeDataStoreFrame("store", "prop", "p".repeat(1001)),
                "Path MaxLength is 1000");
        assertThrows(IllegalArgumentException.class, () -> decodeDataStoreFrame("store", "prop", "path", "v".repeat(5001)),
                "string value MaxLength is 5000");
    }

    private static ServerboundDataStorePacket decodeDataStoreFrame(String name, String property, String path) {
        return decodeDataStoreFrame(name, property, path, "value");
    }

    private static ServerboundDataStorePacket decodeDataStoreFrame(String name, String property, String path, String stringValue) {
        BinaryStream s = new BinaryStream();
        s.putString(name);
        s.putString(property);
        s.putString(path);
        s.putUnsignedVarInt(2); // string variant
        s.putString(stringValue);
        s.putLInt(1); // property update count
        ServerboundDataStorePacket nk = new ServerboundDataStorePacket();
        nk.protocol = ProtocolInfo.v1_21_130;
        nk.gameVersion = GameVersion.V1_21_130;
        nk.setBuffer(s.getBuffer());
        nk.decode();
        return nk;
    }

    // ==================== ClientboundDataDrivenUIShowScreenPacket ====================

    @ParameterizedTest(name = "ClientboundDataDrivenUICloseScreenPacket decode v{0}")
    @MethodSource("versionsFrom924")
    void clientboundDataDrivenUICloseScreenDecode(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ClientboundDataDrivenUICloseScreenPacket();
        if (protocol >= ProtocolInfo.v1_26_10) {
            cb.setFormId(44);
        }

        ClientboundDataDrivenUICloseScreenPacket nk = crossEncode(cb, ClientboundDataDrivenUICloseScreenPacket::new, protocol);

        if (protocol >= ProtocolInfo.v1_26_10) {
            assertEquals(44, nk.formId);
        } else {
            assertNull(nk.formId);
        }
    }

    @ParameterizedTest(name = "ClientboundDataDrivenUIShowScreenPacket v{0}")
    @MethodSource("versionsFrom924")
    void clientboundDataDrivenUIShowScreen(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ClientboundDataDrivenUIShowScreenPacket();
        cb.setScreenId("hud_screen");

        ClientboundDataDrivenUIShowScreenPacket nk = crossEncode(cb, ClientboundDataDrivenUIShowScreenPacket::new, protocol);

        assertEquals("hud_screen", nk.screenId);
    }

    // ==================== CameraPacket ====================

    @ParameterizedTest(name = "CameraPacket v{0}")
    @MethodSource("allVersions")
    void cameraPacket(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.CameraPacket();
        cb.setCameraUniqueEntityId(11L);
        cb.setPlayerUniqueEntityId(22L);

        CameraPacket nk = crossEncode(cb, CameraPacket::new, protocol);

        assertEquals(11L, nk.cameraUniqueId);
        assertEquals(22L, nk.playerUniqueId);
    }

    // ==================== AnimateEntityPacket ====================

    @ParameterizedTest(name = "AnimateEntityPacket v{0}")
    @MethodSource("versionsFrom428")
    void animateEntity(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.AnimateEntityPacket();
        cb.setAnimation("animation.character.walk");
        cb.setNextState("default");
        cb.setStopExpression("query.any_animation_finished");
        cb.setStopExpressionVersion(16777216);
        cb.setController("__runtime_controller");
        cb.setBlendOutTime(0.0f);
        cb.getRuntimeEntityIds().add(55L);

        AnimateEntityPacket nk = crossEncode(cb, AnimateEntityPacket::new, protocol);

        assertEquals("animation.character.walk", nk.getAnimation());
        assertEquals("default", nk.getNextState());
        assertEquals("query.any_animation_finished", nk.getStopExpression());
        if (protocol >= ProtocolInfo.v1_17_30) { // v465
            assertEquals(16777216, nk.getStopExpressionVersion());
        }
        assertEquals("__runtime_controller", nk.getController());
        assertEquals(0.0f, nk.getBlendOutTime(), 0.001f);
        assertEquals(1, nk.getEntityRuntimeIds().size());
        assertEquals(55L, nk.getEntityRuntimeIds().get(0));
    }

    // ==================== LevelEventPacket ====================

    @ParameterizedTest(name = "LevelEventPacket v{0}")
    @MethodSource("allVersions")
    void levelEvent(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.LevelEventPacket();
        cb.setType(LevelEvent.SOUND_CLICK);
        cb.setPosition(Vector3f.from(1.0f, 64.0f, -5.0f));
        cb.setData(42);

        LevelEventPacket nk = crossEncode(cb, LevelEventPacket::new, protocol);

        assertEquals(LevelEventPacket.EVENT_SOUND_CLICK, nk.evid); // TypeMap ID = 1000
        assertEquals(1.0f, nk.x, 0.001f);
        assertEquals(64.0f, nk.y, 0.001f);
        assertEquals(-5.0f, nk.z, 0.001f);
        assertEquals(42, nk.data);
    }

    // ==================== MoveEntityDeltaPacket ====================

    @ParameterizedTest(name = "MoveEntityDeltaPacket v{0}")
    @MethodSource("allVersions")
    void moveEntityDelta(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.MoveEntityDeltaPacket();
        cb.setRuntimeEntityId(99L);
        cb.getFlags().add(org.cloudburstmc.protocol.bedrock.packet.MoveEntityDeltaPacket.Flag.HAS_X);
        cb.getFlags().add(org.cloudburstmc.protocol.bedrock.packet.MoveEntityDeltaPacket.Flag.HAS_Y);
        cb.getFlags().add(org.cloudburstmc.protocol.bedrock.packet.MoveEntityDeltaPacket.Flag.HAS_Z);
        // Set both int delta (v291/v388: VarInt) and float (v419+: FloatLE)
        cb.setDeltaX(5);
        cb.setDeltaY(64);
        cb.setDeltaZ(-3);
        cb.setX(5.0f);
        cb.setY(64.0f);
        cb.setZ(-3.0f);

        MoveEntityDeltaPacket nk = crossEncode(cb, MoveEntityDeltaPacket::new, protocol);

        // v291 serializer starts flags at 0 and ORs in set flags → 0b111 = 7
        // v388+ serializer starts flags at 0xFFFF and clears unset flags
        if (protocol < ProtocolInfo.v1_13_0) {
            int expectedFlags = MoveEntityDeltaPacket.FLAG_HAS_X | MoveEntityDeltaPacket.FLAG_HAS_Y | MoveEntityDeltaPacket.FLAG_HAS_Z;
            assertEquals(expectedFlags, nk.flags);
        } else {
            // Verify HAS_X, HAS_Y, HAS_Z flags are set (others may vary by CB library version)
            assertTrue((nk.flags & MoveEntityDeltaPacket.FLAG_HAS_X) != 0);
            assertTrue((nk.flags & MoveEntityDeltaPacket.FLAG_HAS_Y) != 0);
            assertTrue((nk.flags & MoveEntityDeltaPacket.FLAG_HAS_Z) != 0);
        }
        assertEquals(5.0f, nk.x, 0.001f);
        assertEquals(64.0f, nk.y, 0.001f);
        assertEquals(-3.0f, nk.z, 0.001f);
    }

    // ==================== ClientboundTextureShiftPacket ====================

    @ParameterizedTest(name = "ClientboundTextureShiftPacket v{0}")
    @MethodSource("versionsFrom924")
    void clientboundTextureShift(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ClientboundTextureShiftPacket();
        cb.setAction(org.cloudburstmc.protocol.bedrock.packet.ClientboundTextureShiftPacket.Action.START);
        cb.setCollectionName("textures");
        cb.setFromStep("step1");
        cb.setToStep("step2");
        cb.setAllSteps(java.util.List.of("step1", "step2"));
        cb.setCurrentLengthTicks(100L);
        cb.setTotalLengthTicks(200L);
        cb.setEnabled(true);

        ClientboundTextureShiftPacket nk = crossEncode(cb, ClientboundTextureShiftPacket::new, protocol);

        assertEquals(ClientboundTextureShiftPacket.ACTION_START, nk.action);
        assertEquals("textures", nk.collectionName);
        assertEquals("step1", nk.fromStep);
        assertEquals("step2", nk.toStep);
        assertEquals(2, nk.allSteps.length);
        assertEquals("step1", nk.allSteps[0]);
        assertEquals("step2", nk.allSteps[1]);
        assertEquals(100L, nk.currentLengthInTicks);
        assertEquals(200L, nk.totalLengthInTicks);
        assertTrue(nk.enabled);
    }

    // ==================== ResourcePackChunkDataPacket ====================

    @ParameterizedTest(name = "ResourcePackChunkDataPacket v{0}")
    @MethodSource("allVersions")
    void resourcePackChunkData(int protocol) {
        UUID packId = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ResourcePackChunkDataPacket();
        cb.setPackId(packId);
        cb.setPackVersion("1.2.3");
        cb.setChunkIndex(2);
        cb.setProgress(65536L);
        cb.setData(Unpooled.wrappedBuffer(new byte[]{1, 2, 3}));

        ResourcePackChunkDataPacket nk = crossEncode(cb, ResourcePackChunkDataPacket::new, protocol);

        assertEquals(packId, nk.packId);
        assertEquals("1.2.3", nk.packVersion);
        assertEquals(2, nk.chunkIndex);
        assertEquals(65536L, nk.progress);
        assertArrayEquals(new byte[]{1, 2, 3}, nk.data);
    }

    // ==================== ResourcePackDataInfoPacket ====================

    @ParameterizedTest(name = "ResourcePackDataInfoPacket v{0}")
    @MethodSource("versionsFrom388")
    void resourcePackDataInfo(int protocol) {
        UUID packId = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
        byte[] sha256 = new byte[]{0x1, 0x2, 0x3, 0x4};
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ResourcePackDataInfoPacket();
        cb.setPackId(packId);
        cb.setPackVersion("1.2.3");
        cb.setMaxChunkSize(1024L);
        cb.setChunkCount(3L);
        cb.setCompressedPackSize(100000L);
        cb.setHash(sha256);
        cb.setPremium(false);
        cb.setType(ResourcePackType.RESOURCES);

        ResourcePackDataInfoPacket nk = crossEncode(cb, ResourcePackDataInfoPacket::new, protocol);

        assertEquals(packId, nk.packId);
        assertEquals("1.2.3", nk.packVersion);
        assertEquals(1024, nk.maxChunkSize);
        assertEquals(3, nk.chunkCount);
        assertEquals(100000L, nk.compressedPackSize);
        assertArrayEquals(sha256, nk.sha256);
        assertFalse(nk.premium);
        // ResourcePackType.RESOURCES maps to TypeMap ID 6 in v388+ codecs
        assertEquals(6, nk.type);
    }

    // ==================== CameraAimAssistPresetsPacket ====================

    @ParameterizedTest(name = "CameraAimAssistPresetsPacket v{0}")
    @MethodSource("versionsV766ToV800")
    void cameraAimAssistPresets(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.CameraAimAssistPresetsPacket();

        var categories = new org.cloudburstmc.protocol.bedrock.data.camera.CameraAimAssistCategories();
        categories.setIdentifier("default_group");

        var category = new org.cloudburstmc.protocol.bedrock.data.camera.CameraAimAssistCategory();
        category.setName("mobs");
        category.getEntityPriorities().add(new org.cloudburstmc.protocol.bedrock.data.camera.CameraAimAssistPriority("minecraft:zombie", 10));
        category.getBlockPriorities().add(new org.cloudburstmc.protocol.bedrock.data.camera.CameraAimAssistPriority("minecraft:chest", 5));
        category.setEntityDefaultPriorities(7);
        category.setBlockDefaultPriorities(8);
        categories.getCategories().add(category);
        cb.getCategories().add(categories);

        var preset = new org.cloudburstmc.protocol.bedrock.data.camera.CameraAimAssistPresetDefinition();
        preset.setIdentifier("default_preset");
        preset.setCategories("default_group");
        preset.getExclusionList().add("minecraft:cow");
        preset.getLiquidTargetingList().add("water");
        preset.getItemSettings().add(new org.cloudburstmc.protocol.bedrock.data.camera.CameraAimAssistItemSettings("minecraft:bow", "mobs"));
        preset.setDefaultItemSettings("mobs");
        preset.setHandSettings("hands");
        cb.getPresets().add(preset);
        if (protocol >= ProtocolInfo.v1_21_60) {
            cb.setOperation(org.cloudburstmc.protocol.bedrock.data.camera.CameraAimAssistOperation.ADD_TO_EXISTING);
        }

        CameraAimAssistPresetsPacket nk = crossEncode(cb, CameraAimAssistPresetsPacket::new, protocol);

        var decodedCategories = readField(nk, "categories", List.class);
        assertEquals(1, decodedCategories.size());
        var decodedCategoryGroup = (cn.nukkit.network.protocol.types.camera.CameraAimAssistCategories) decodedCategories.get(0);
        assertEquals("default_group", decodedCategoryGroup.getIdentifier());
        assertEquals(1, decodedCategoryGroup.getCategories().size());

        var decodedCategory = decodedCategoryGroup.getCategories().get(0);
        assertEquals("mobs", decodedCategory.getName());
        assertEquals(1, decodedCategory.getEntityPriorities().size());
        assertEquals("minecraft:zombie", decodedCategory.getEntityPriorities().get(0).getName());
        assertEquals(10, decodedCategory.getEntityPriorities().get(0).getPriority());
        assertEquals(1, decodedCategory.getBlockPriorities().size());
        assertEquals("minecraft:chest", decodedCategory.getBlockPriorities().get(0).getName());
        assertEquals(5, decodedCategory.getBlockPriorities().get(0).getPriority());
        assertEquals(7, decodedCategory.getEntityDefaultPriorities());
        assertEquals(8, decodedCategory.getBlockDefaultPriorities());

        var decodedPresets = readField(nk, "presets", List.class);
        assertEquals(1, decodedPresets.size());
        var decodedPreset = (cn.nukkit.network.protocol.types.camera.CameraAimAssistPresetDefinition) decodedPresets.get(0);
        assertEquals("default_preset", decodedPreset.getIdentifier());
        if (protocol < ProtocolInfo.v1_21_60) {
            assertEquals("default_group", decodedPreset.getCategories());
        }
        assertEquals(List.of("minecraft:cow"), decodedPreset.getExclusionList());
        assertEquals(List.of("water"), decodedPreset.getLiquidTargetingList());
        assertEquals(1, decodedPreset.getItemSettings().size());
        assertEquals("minecraft:bow", decodedPreset.getItemSettings().get(0).getItemId());
        assertEquals("mobs", decodedPreset.getItemSettings().get(0).getCategory());
        assertEquals("mobs", decodedPreset.getDefaultItemSettings());
        assertEquals("hands", decodedPreset.getHandSettings());
        if (protocol >= ProtocolInfo.v1_21_60) {
            assertEquals(cn.nukkit.network.protocol.types.camera.CameraAimAssistOperation.ADD_TO_EXISTING, nk.getOperation());
        }
    }

    @ParameterizedTest(name = "CameraAimAssistPresetsPacket v{0} (>=924)")
    @MethodSource("versionsFrom924")
    void cameraAimAssistPresetsLatest(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.CameraAimAssistPresetsPacket();

        var category = new org.cloudburstmc.protocol.bedrock.data.camera.CameraAimAssistCategory();
        category.setName("mobs");
        category.getEntityPriorities().add(new org.cloudburstmc.protocol.bedrock.data.camera.CameraAimAssistPriority("minecraft:zombie", 10));
        category.getBlockPriorities().add(new org.cloudburstmc.protocol.bedrock.data.camera.CameraAimAssistPriority("minecraft:chest", 5));
        category.getBlockTagPriorities().add(new org.cloudburstmc.protocol.bedrock.data.camera.CameraAimAssistPriority("minecraft:logs", 4));
        category.getEntityTypeFamiliesPriorities().add(new org.cloudburstmc.protocol.bedrock.data.camera.CameraAimAssistPriority("undead", 3));
        category.setEntityDefaultPriorities(7);
        category.setBlockDefaultPriorities(8);
        cb.getCategoryDefinitions().add(category);

        var preset = new org.cloudburstmc.protocol.bedrock.data.camera.CameraAimAssistPresetDefinition();
        preset.setIdentifier("default_preset");
        preset.getBlockExclusionList().add("minecraft:barrel");
        preset.getEntityExclusionList().add("minecraft:cow");
        preset.getBlockTagExclusionList().add("leaves");
        preset.getEntityTypeFamiliesExclusionList().add("aquatic");
        preset.getLiquidTargetingList().add("water");
        preset.getItemSettings().add(new org.cloudburstmc.protocol.bedrock.data.camera.CameraAimAssistItemSettings("minecraft:bow", "mobs"));
        preset.setDefaultItemSettings("mobs");
        preset.setHandSettings("hands");
        cb.getPresets().add(preset);
        cb.setOperation(org.cloudburstmc.protocol.bedrock.data.camera.CameraAimAssistOperation.ADD_TO_EXISTING);

        CameraAimAssistPresetsPacket nk = crossEncode(cb, CameraAimAssistPresetsPacket::new, protocol);

        var decodedCategories = readField(nk, "categories", List.class);
        assertEquals(1, decodedCategories.size());
        var decodedCategoryGroup = (cn.nukkit.network.protocol.types.camera.CameraAimAssistCategories) decodedCategories.get(0);
        assertEquals("", decodedCategoryGroup.getIdentifier());
        assertEquals(1, decodedCategoryGroup.getCategories().size());

        var decodedCategory = decodedCategoryGroup.getCategories().get(0);
        assertEquals("mobs", decodedCategory.getName());
        assertEquals("minecraft:zombie", decodedCategory.getEntityPriorities().get(0).getName());
        assertEquals("minecraft:chest", decodedCategory.getBlockPriorities().get(0).getName());
        assertEquals("minecraft:logs", decodedCategory.getBlockTagPriorities().get(0).getName());
        assertEquals("undead", decodedCategory.getEntityTypeFamiliesPriorities().get(0).getName());
        assertEquals(7, decodedCategory.getEntityDefaultPriorities());
        assertEquals(8, decodedCategory.getBlockDefaultPriorities());

        var decodedPresets = readField(nk, "presets", List.class);
        assertEquals(1, decodedPresets.size());
        var decodedPreset = (cn.nukkit.network.protocol.types.camera.CameraAimAssistPresetDefinition) decodedPresets.get(0);
        assertEquals("default_preset", decodedPreset.getIdentifier());
        assertEquals(List.of("minecraft:barrel"), decodedPreset.getBlockExclusionList());
        assertEquals(List.of("minecraft:cow"), decodedPreset.getEntityExclusionList());
        assertEquals(List.of("leaves"), decodedPreset.getBlockTagExclusionList());
        assertEquals(List.of("aquatic"), decodedPreset.getEntityTypeFamiliesExclusionList());
        assertEquals(List.of("water"), decodedPreset.getLiquidTargetingList());
        assertEquals("mobs", decodedPreset.getDefaultItemSettings());
        assertEquals("hands", decodedPreset.getHandSettings());
        assertEquals(cn.nukkit.network.protocol.types.camera.CameraAimAssistOperation.ADD_TO_EXISTING, nk.getOperation());
    }

    // ==================== InventoryTransactionPacket ====================

    @ParameterizedTest(name = "InventoryTransactionPacket v{0}")
    @MethodSource("versionsFrom431")
    void inventoryTransaction(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket();
        cb.setLegacyRequestId(0);
        cb.setTransactionType(org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType.ITEM_RELEASE);
        cb.getActions().add(new org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryActionData(
                org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventorySource.fromContainerWindowId(0),
                4,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR
        ));
        cb.setActionType(InventoryTransactionPacket.RELEASE_ITEM_ACTION_RELEASE);
        cb.setHotbarSlot(2);
        cb.setItemInHand(org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR);
        cb.setHeadPosition(Vector3f.from(1.5f, 64.0f, -2.5f));

        InventoryTransactionPacket nk = crossEncode(cb, InventoryTransactionPacket::new, protocol);

        assertEquals(0, nk.legacyRequestId);
        assertEquals(InventoryTransactionPacket.TYPE_RELEASE_ITEM, nk.transactionType);
        assertEquals(1, nk.actions.length);
        assertEquals(0, nk.actions[0].sourceType);
        assertEquals(0, nk.actions[0].windowId);
        assertEquals(4, nk.actions[0].inventorySlot);
        assertTrue(nk.actions[0].oldItem.isNull());
        assertTrue(nk.actions[0].newItem.isNull());
        assertInstanceOf(ReleaseItemData.class, nk.transactionData);

        var releaseItemData = (ReleaseItemData) nk.transactionData;
        assertEquals(InventoryTransactionPacket.RELEASE_ITEM_ACTION_RELEASE, releaseItemData.actionType);
        assertEquals(2, releaseItemData.hotbarSlot);
        assertTrue(releaseItemData.itemInHand.isNull());
        assertEquals(1.5f, releaseItemData.headRot.x, 0.001f);
        assertEquals(64.0f, releaseItemData.headRot.y, 0.001f);
        assertEquals(-2.5f, releaseItemData.headRot.z, 0.001f);
        assertFalse(nk.hasNetworkIds);
        assertEquals(nk.getCount(), nk.getOffset(), "InventoryTransactionPacket decode should consume the full payload");
    }

    @ParameterizedTest(name = "InventoryTransactionPacket v1001 signed pseudo-window id v{0}")
    @MethodSource("versionsAt1001")
    void inventoryTransactionV1001SignedPseudoWindowId(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket();
        cb.setLegacyRequestId(0);
        cb.setTransactionType(org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType.ITEM_RELEASE);
        cb.getActions().add(new org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryActionData(
                org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventorySource.fromNonImplementedTodo(NetworkInventoryAction.SOURCE_TYPE_CRAFTING_RESULT),
                0,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR
        ));
        cb.setActionType(InventoryTransactionPacket.RELEASE_ITEM_ACTION_RELEASE);
        cb.setHotbarSlot(2);
        cb.setItemInHand(org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR);
        cb.setHeadPosition(Vector3f.from(1.5f, 64.0f, -2.5f));

        InventoryTransactionPacket nk = crossEncode(cb, InventoryTransactionPacket::new, protocol);

        assertEquals(1, nk.actions.length);
        assertEquals(NetworkInventoryAction.SOURCE_TODO, nk.actions[0].sourceType);
        assertEquals(NetworkInventoryAction.SOURCE_TYPE_CRAFTING_RESULT, nk.actions[0].windowId);
        assertTrue(nk.isCraftingPart);
        assertEquals(nk.getCount(), nk.getOffset(), "InventoryTransactionPacket decode should consume the full payload");
    }

    @ParameterizedTest(name = "InventoryTransactionPacket v1001 item use signed fields v{0}")
    @MethodSource("versionsAt1001")
    void inventoryTransactionV1001ItemUseSignedFields(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket();
        cb.setLegacyRequestId(0);
        cb.setTransactionType(org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType.ITEM_USE);
        cb.getActions().add(new org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryActionData(
                org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventorySource.fromContainerWindowId(0),
                4,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR
        ));
        cb.setActionType(InventoryTransactionPacket.USE_ITEM_ACTION_CLICK_AIR);
        cb.setTriggerType(org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction.TriggerType.PLAYER_INPUT);
        cb.setBlockPosition(Vector3i.from(5, 60, -10));
        cb.setBlockFace(1);
        cb.setHotbarSlot(3);
        cb.setItemInHand(org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR);
        cb.setPlayerPosition(Vector3f.from(1.25f, 64.0f, -3.5f));
        cb.setClickPosition(Vector3f.from(0.5f, 0.5f, 0.5f));
        cb.setBlockDefinition(new org.cloudburstmc.protocol.bedrock.data.definitions.SimpleBlockDefinition(
                "test:block_42",
                42,
                NbtMap.EMPTY
        ));
        cb.setClientInteractPrediction(org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction.PredictedResult.SUCCESS);
        cb.setClientCooldownState((byte) 7);

        InventoryTransactionPacket nk = crossEncode(cb, InventoryTransactionPacket::new, protocol, helper -> helper.setBlockDefinitions(
                org.cloudburstmc.protocol.common.SimpleDefinitionRegistry
                        .<org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition>builder()
                        .add(new org.cloudburstmc.protocol.bedrock.data.definitions.SimpleBlockDefinition(
                                "test:block_42",
                                42,
                                NbtMap.EMPTY
                        ))
                        .build()
        ));

        assertInstanceOf(UseItemData.class, nk.transactionData);
        var itemUse = (UseItemData) nk.transactionData;
        assertEquals(InventoryTransactionPacket.USE_ITEM_ACTION_CLICK_AIR, itemUse.actionType);
        assertEquals(1, itemUse.triggerType);
        assertEquals(5, itemUse.blockPos.x);
        assertEquals(60, itemUse.blockPos.y);
        assertEquals(-10, itemUse.blockPos.z);
        assertEquals(1, itemUse.face.getIndex());
        assertEquals(1, itemUse.clientInteractPrediction);
        assertEquals(7, itemUse.clientCooldownState);
        assertEquals(nk.getCount(), nk.getOffset(), "InventoryTransactionPacket decode should consume the full payload");
    }

    @ParameterizedTest(name = "InventoryTransactionPacket v{0} with network ids")
    @MethodSource("versions407To428")
    void inventoryTransactionWithNetworkIds(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket();
        cb.setLegacyRequestId(0);
        cb.setUsingNetIds(true);
        cb.setTransactionType(org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType.ITEM_RELEASE);
        cb.getActions().add(new org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryActionData(
                org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventorySource.fromContainerWindowId(0),
                4,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR,
                321
        ));
        cb.setActionType(InventoryTransactionPacket.RELEASE_ITEM_ACTION_RELEASE);
        cb.setHotbarSlot(2);
        cb.setItemInHand(org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR);
        cb.setHeadPosition(Vector3f.from(1.5f, 64.0f, -2.5f));

        InventoryTransactionPacket nk = crossEncode(cb, InventoryTransactionPacket::new, protocol);

        assertEquals(0, nk.legacyRequestId);
        assertTrue(nk.hasNetworkIds);
        assertEquals(1, nk.actions.length);
        assertEquals(321, nk.actions[0].stackNetworkId);
        assertInstanceOf(ReleaseItemData.class, nk.transactionData);
        assertEquals(nk.getCount(), nk.getOffset(), "InventoryTransactionPacket decode should consume the full payload");
    }

    @ParameterizedTest(name = "InventoryTransactionPacket v{0} with legacy slots")
    @MethodSource("versionsFrom407")
    void inventoryTransactionWithLegacySlots(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket();
        cb.setLegacyRequestId(-4);
        cb.setTransactionType(org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType.ITEM_RELEASE);
        cb.getLegacySlots().add(new org.cloudburstmc.protocol.bedrock.data.inventory.transaction.LegacySetItemSlotData(
                0,
                new byte[]{1, 3, 5}
        ));
        cb.getActions().add(new org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryActionData(
                org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventorySource.fromContainerWindowId(0),
                4,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR
        ));
        cb.setActionType(InventoryTransactionPacket.RELEASE_ITEM_ACTION_RELEASE);
        cb.setHotbarSlot(2);
        cb.setItemInHand(org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR);
        cb.setHeadPosition(Vector3f.from(1.5f, 64.0f, -2.5f));

        InventoryTransactionPacket nk = crossEncode(cb, InventoryTransactionPacket::new, protocol);

        assertEquals(-4, nk.legacyRequestId);
        assertEquals(1, nk.legacySlots.size());
        assertEquals(0, nk.legacySlots.get(0).containerId);
        assertArrayEquals(new byte[]{1, 3, 5}, nk.legacySlots.get(0).slots);
        assertEquals(1, nk.actions.length);
        assertEquals(4, nk.actions[0].inventorySlot);
        assertInstanceOf(ReleaseItemData.class, nk.transactionData);
        assertEquals(nk.getCount(), nk.getOffset(), "InventoryTransactionPacket decode should consume the full payload");
    }

    // ==================== PlayerAuthInputPacket ====================

    @ParameterizedTest(name = "PlayerAuthInputPacket v{0}")
    @MethodSource("versionsFrom527")
    void playerAuthInput(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket();
        cb.setRotation(Vector3f.from(10.5f, 20.5f, 30.5f));
        cb.setPosition(Vector3f.from(1.25f, 64.0f, -3.5f));
        cb.setMotion(org.cloudburstmc.math.vector.Vector2f.from(0.25f, -0.5f));
        cb.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.UP);
        cb.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.JUMPING);
        cb.setInputMode(org.cloudburstmc.protocol.bedrock.data.InputMode.TOUCH);
        cb.setPlayMode(org.cloudburstmc.protocol.bedrock.data.ClientPlayMode.NORMAL);
        cb.setInputInteractionModel(org.cloudburstmc.protocol.bedrock.data.InputInteractionModel.CROSSHAIR);
        cb.setTick(123L);
        cb.setDelta(Vector3f.from(0.1f, 0.2f, 0.3f));

        if (protocol >= ProtocolInfo.v1_19_70) {
            cb.setAnalogMoveVector(org.cloudburstmc.math.vector.Vector2f.from(0.6f, -0.4f));
        }
        if (protocol >= ProtocolInfo.v1_21_40) {
            cb.setInteractRotation(org.cloudburstmc.math.vector.Vector2f.from(5.0f, 6.0f));
            cb.setCameraOrientation(Vector3f.from(0.0f, 1.0f, 0.0f));
        }
        if (protocol >= ProtocolInfo.v1_21_50) {
            cb.setRawMoveVector(org.cloudburstmc.math.vector.Vector2f.from(-0.25f, 0.75f));
        }

        PlayerAuthInputPacket nk = crossEncode(cb, PlayerAuthInputPacket::new, protocol);

        assertEquals(10.5f, nk.getPitch(), 0.001f);
        assertEquals(20.5f, nk.getYaw(), 0.001f);
        assertEquals(30.5f, nk.getHeadYaw(), 0.001f);
        assertEquals(1.25f, nk.getPosition().x, 0.001f);
        assertEquals(64.0f, nk.getPosition().y, 0.001f);
        assertEquals(-3.5f, nk.getPosition().z, 0.001f);
        assertEquals(0.25d, nk.getMotion().x, 0.001d);
        assertEquals(-0.5d, nk.getMotion().y, 0.001d);
        assertTrue(nk.getInputData().contains(cn.nukkit.network.protocol.types.AuthInputAction.UP));
        assertTrue(nk.getInputData().contains(cn.nukkit.network.protocol.types.AuthInputAction.JUMPING));
        assertEquals(cn.nukkit.network.protocol.types.InputMode.TOUCH, nk.getInputMode());
        assertEquals(cn.nukkit.network.protocol.types.ClientPlayMode.NORMAL, nk.getPlayMode());
        assertEquals(cn.nukkit.network.protocol.types.AuthInteractionModel.CROSSHAIR, nk.getInteractionModel());
        assertEquals(123L, nk.getTick());
        assertEquals(0.1f, nk.getDelta().x, 0.001f);
        assertEquals(0.2f, nk.getDelta().y, 0.001f);
        assertEquals(0.3f, nk.getDelta().z, 0.001f);

        if (protocol >= ProtocolInfo.v1_19_70) {
            assertNotNull(nk.getAnalogMoveVector());
            assertEquals(0.6f, nk.getAnalogMoveVector().x, 0.001f);
            assertEquals(-0.4f, nk.getAnalogMoveVector().y, 0.001f);
        }
        if (protocol >= ProtocolInfo.v1_21_40) {
            assertNotNull(nk.getInteractRotation());
            assertEquals(5.0f, nk.getInteractRotation().x, 0.001f);
            assertEquals(6.0f, nk.getInteractRotation().y, 0.001f);
            assertNotNull(nk.getCameraOrientation());
            assertEquals(1.0f, nk.getCameraOrientation().y, 0.001f);
        }
        if (protocol >= ProtocolInfo.v1_21_50) {
            assertNotNull(nk.getRawMoveVector());
            assertEquals(-0.25f, nk.getRawMoveVector().x, 0.001f);
            assertEquals(0.75f, nk.getRawMoveVector().y, 0.001f);
        }
        assertEquals(nk.getCount(), nk.getOffset(), "PlayerAuthInputPacket decode should consume the full payload");
    }

    @Test
    void playerAuthInputNetEase12150UsesSingleFlagOffset() {
        PlayerAuthInputPacket packet = decodeNetEasePlayerAuthInput(
                ProtocolInfo.v1_21_50,
                GameVersion.V1_21_50_NETEASE,
                1L << 55
        );

        assertTrue(packet.getInputData().contains(cn.nukkit.network.protocol.types.AuthInputAction.CAMERA_RELATIVE_MOVEMENT_ENABLED));
        assertFalse(packet.getInputData().contains(cn.nukkit.network.protocol.types.AuthInputAction.START_USING_ITEM));
        assertNotNull(packet.getRawMoveVector());
        assertEquals(-0.25f, packet.getRawMoveVector().x, 0.001f);
        assertEquals(0.75f, packet.getRawMoveVector().y, 0.001f);
        assertEquals(packet.getCount(), packet.getOffset(), "NetEase v766 PlayerAuthInputPacket decode should consume the full payload");
    }

    @Test
    void playerAuthInputNetEase12150SkipsHiddenFlags() {
        PlayerAuthInputPacket packet = decodeNetEasePlayerAuthInput(
                ProtocolInfo.v1_21_50,
                GameVersion.V1_21_50_NETEASE,
                1L << 44
        );

        assertFalse(packet.getInputData().contains(cn.nukkit.network.protocol.types.AuthInputAction.RECEIVED_SERVER_DATA));
        assertTrue(packet.getInputData().isEmpty());
        assertEquals(packet.getCount(), packet.getOffset(), "NetEase v766 hidden flags should be ignored during PlayerAuthInputPacket decode");
    }

    @Test
    void playerAuthInputNetEase12193UsesDoubleFlagOffset() {
        PlayerAuthInputPacket packet = decodeNetEasePlayerAuthInput(
                ProtocolInfo.v1_21_93,
                GameVersion.V1_21_93_NETEASE,
                1L << 55
        );

        assertTrue(packet.getInputData().contains(cn.nukkit.network.protocol.types.AuthInputAction.START_USING_ITEM));
        assertFalse(packet.getInputData().contains(cn.nukkit.network.protocol.types.AuthInputAction.CAMERA_RELATIVE_MOVEMENT_ENABLED));
        assertNotNull(packet.getRawMoveVector());
        assertEquals(-0.25f, packet.getRawMoveVector().x, 0.001f);
        assertEquals(0.75f, packet.getRawMoveVector().y, 0.001f);
        assertEquals(packet.getCount(), packet.getOffset(), "NetEase v819 PlayerAuthInputPacket decode should consume the full payload");
    }

    @Test
    void playerAuthInputNetEase12193SkipsHiddenFlags() {
        PlayerAuthInputPacket packet = decodeNetEasePlayerAuthInput(
                ProtocolInfo.v1_21_93,
                GameVersion.V1_21_93_NETEASE,
                (1L << 44) | (1L << 45)
        );

        assertFalse(packet.getInputData().contains(cn.nukkit.network.protocol.types.AuthInputAction.RECEIVED_SERVER_DATA));
        assertFalse(packet.getInputData().contains(cn.nukkit.network.protocol.types.AuthInputAction.IN_CLIENT_PREDICTED_IN_VEHICLE));
        assertTrue(packet.getInputData().isEmpty());
        assertEquals(packet.getCount(), packet.getOffset(), "NetEase v819 hidden flags should be ignored during PlayerAuthInputPacket decode");
    }

    @ParameterizedTest(name = "PlayerAuthInputPacket v{0} with embedded item interaction")
    @MethodSource("versionsAt471")
    void playerAuthInputWithEmbeddedItemInteraction(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket();
        cb.setRotation(Vector3f.from(10.5f, 20.5f, 30.5f));
        cb.setPosition(Vector3f.from(1.25f, 64.0f, -3.5f));
        cb.setMotion(org.cloudburstmc.math.vector.Vector2f.from(0.25f, -0.5f));
        cb.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.UP);
        cb.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.PERFORM_ITEM_INTERACTION);
        cb.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.PERFORM_ITEM_STACK_REQUEST);
        cb.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.PERFORM_BLOCK_ACTIONS);
        cb.setInputMode(org.cloudburstmc.protocol.bedrock.data.InputMode.TOUCH);
        cb.setPlayMode(org.cloudburstmc.protocol.bedrock.data.ClientPlayMode.NORMAL);
        cb.setTick(123L);
        cb.setDelta(Vector3f.from(0.1f, 0.2f, 0.3f));

        var itemUseTransaction = new org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction();
        itemUseTransaction.setLegacyRequestId(0);
        itemUseTransaction.getActions().add(new org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryActionData(
                org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventorySource.fromContainerWindowId(0),
                4,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR
        ));
        itemUseTransaction.setActionType(InventoryTransactionPacket.USE_ITEM_ACTION_CLICK_BLOCK);
        itemUseTransaction.setBlockPosition(org.cloudburstmc.math.vector.Vector3i.from(1, 62, -3));
        itemUseTransaction.setBlockFace(2);
        itemUseTransaction.setHotbarSlot(1);
        itemUseTransaction.setItemInHand(org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR);
        itemUseTransaction.setPlayerPosition(Vector3f.from(1.25f, 64.0f, -3.5f));
        itemUseTransaction.setClickPosition(Vector3f.from(0.5f, 1.0f, 0.25f));
        itemUseTransaction.setBlockDefinition(new org.cloudburstmc.protocol.bedrock.data.definitions.SimpleBlockDefinition(
                "test:block_42",
                42,
                org.cloudburstmc.nbt.NbtMap.EMPTY
        ));
        cb.setItemUseTransaction(itemUseTransaction);

        cb.setItemStackRequest(new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequest(
                77,
                new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction[]{
                        new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CreateAction(3)
                },
                new String[0]
        ));

        var blockAction = new org.cloudburstmc.protocol.bedrock.data.PlayerBlockActionData();
        blockAction.setAction(org.cloudburstmc.protocol.bedrock.data.PlayerActionType.START_BREAK);
        blockAction.setBlockPosition(org.cloudburstmc.math.vector.Vector3i.from(10, 64, -2));
        blockAction.setFace(1);
        cb.getPlayerActions().add(blockAction);

        PlayerAuthInputPacket nk = crossEncode(cb, PlayerAuthInputPacket::new, protocol, helper -> helper.setBlockDefinitions(
                org.cloudburstmc.protocol.common.SimpleDefinitionRegistry
                        .<org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition>builder()
                        .add(new org.cloudburstmc.protocol.bedrock.data.definitions.SimpleBlockDefinition(
                                "test:block_42",
                                42,
                                org.cloudburstmc.nbt.NbtMap.EMPTY
                        ))
                        .build()
        ));

        assertTrue(nk.getInputData().contains(cn.nukkit.network.protocol.types.AuthInputAction.PERFORM_ITEM_INTERACTION));
        assertTrue(nk.getInputData().contains(cn.nukkit.network.protocol.types.AuthInputAction.PERFORM_ITEM_STACK_REQUEST));
        assertTrue(nk.getInputData().contains(cn.nukkit.network.protocol.types.AuthInputAction.PERFORM_BLOCK_ACTIONS));
        assertNotNull(nk.getItemUseTransaction());
        assertEquals(InventoryTransactionPacket.TYPE_USE_ITEM, nk.getItemUseTransaction().transactionType);
        assertEquals(1, nk.getItemUseTransaction().actions.length);
        assertEquals(0, nk.getItemUseTransaction().actions[0].sourceType);
        assertEquals(0, nk.getItemUseTransaction().actions[0].windowId);
        assertEquals(4, nk.getItemUseTransaction().actions[0].inventorySlot);
        assertFalse(nk.getItemUseTransaction().hasNetworkIds);
        assertInstanceOf(UseItemData.class, nk.getItemUseTransaction().transactionData);
        var itemUse = (UseItemData) nk.getItemUseTransaction().transactionData;
        assertEquals(InventoryTransactionPacket.USE_ITEM_ACTION_CLICK_BLOCK, itemUse.actionType);
        assertEquals(1, itemUse.blockPos.x);
        assertEquals(62, itemUse.blockPos.y);
        assertEquals(-3, itemUse.blockPos.z);
        assertEquals(2, itemUse.face.getIndex());
        assertEquals(1, itemUse.hotbarSlot);
        assertEquals(42, itemUse.blockRuntimeId);
        assertEquals(1.25f, itemUse.playerPos.x, 0.001f);
        assertEquals(64.0f, itemUse.playerPos.y, 0.001f);
        assertEquals(-3.5f, itemUse.playerPos.z, 0.001f);
        assertEquals(0.5f, itemUse.clickPos.x, 0.001f);
        assertEquals(1.0f, itemUse.clickPos.y, 0.001f);
        assertEquals(0.25f, itemUse.clickPos.z, 0.001f);
        assertNotNull(itemUse.itemInHand);
        assertTrue(itemUse.itemInHand.isNull());
        assertNotNull(nk.getItemStackRequest());
        assertEquals(77, nk.getItemStackRequest().getRequestId());
        assertEquals(1, nk.getBlockActionData().size());
        assertEquals(nk.getCount(), nk.getOffset(), "PlayerAuthInputPacket decode should consume the full payload");
    }

    /**
     * v2168 PlayerAuthInput 内嵌 ItemUseTransaction 新格式：actions 双布尔守卫、
     * actionType(VarInt)、triggerType/blockFace/clientInteractPrediction/clientCooldownState(byte)、
     * InventorySource 双布尔守卫。验证 Nukkit-MOT 正确解码且消费完整负载。
     * <p>
     * v2168 PlayerAuthInput embedded ItemUseTransaction new shape: double-boolean actions guard,
     * actionType(VarInt), triggerType/blockFace/clientInteractPrediction/clientCooldownState as bytes,
     * InventorySource double-boolean guard. Verifies Nukkit-MOT decodes correctly and consumes the full payload.
     */
    @ParameterizedTest(name = "PlayerAuthInputPacket v{0} v2168 embedded item interaction new shape")
    @MethodSource("versionsAt2168")
    void playerAuthInputWithItemInteractionV2168(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket();
        cb.setRotation(Vector3f.from(10.5f, 20.5f, 30.5f));
        cb.setPosition(Vector3f.from(1.25f, 64.0f, -3.5f));
        cb.setMotion(org.cloudburstmc.math.vector.Vector2f.from(0.25f, -0.5f));
        cb.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.UP);
        cb.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.PERFORM_ITEM_INTERACTION);
        cb.setInputMode(org.cloudburstmc.protocol.bedrock.data.InputMode.TOUCH);
        cb.setPlayMode(org.cloudburstmc.protocol.bedrock.data.ClientPlayMode.NORMAL);
        cb.setInputInteractionModel(org.cloudburstmc.protocol.bedrock.data.InputInteractionModel.CROSSHAIR);
        cb.setInteractRotation(org.cloudburstmc.math.vector.Vector2f.from(5.0f, 6.0f));
        cb.setTick(123L);
        cb.setDelta(Vector3f.from(0.1f, 0.2f, 0.3f));
        cb.setAnalogMoveVector(org.cloudburstmc.math.vector.Vector2f.from(0.6f, -0.4f));
        cb.setCameraOrientation(Vector3f.from(0.0f, 1.0f, 0.0f));
        cb.setRawMoveVector(org.cloudburstmc.math.vector.Vector2f.from(-0.25f, 0.75f));

        var itemUseTransaction = new org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction();
        itemUseTransaction.setLegacyRequestId(0);
        itemUseTransaction.getActions().add(new org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryActionData(
                org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventorySource.fromContainerWindowId(0),
                4,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR
        ));
        itemUseTransaction.setActionType(InventoryTransactionPacket.USE_ITEM_ACTION_CLICK_BLOCK);
        itemUseTransaction.setTriggerType(org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction.TriggerType.SIMULATION_TICK);
        itemUseTransaction.setBlockPosition(org.cloudburstmc.math.vector.Vector3i.from(10, 50, 20));
        itemUseTransaction.setBlockFace(1);
        itemUseTransaction.setHotbarSlot(0);
        itemUseTransaction.setItemInHand(org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR);
        itemUseTransaction.setPlayerPosition(Vector3f.from(1.25f, 64.0f, -3.5f));
        itemUseTransaction.setClickPosition(Vector3f.from(0.5f, 1.0f, 0.25f));
        itemUseTransaction.setBlockDefinition(new org.cloudburstmc.protocol.bedrock.data.definitions.SimpleBlockDefinition(
                "test:block_42",
                42,
                org.cloudburstmc.nbt.NbtMap.EMPTY
        ));
        itemUseTransaction.setClientInteractPrediction(org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction.PredictedResult.FAILURE);
        itemUseTransaction.setClientCooldownState(5);
        cb.setItemUseTransaction(itemUseTransaction);

        PlayerAuthInputPacket nk = crossEncode(cb, PlayerAuthInputPacket::new, protocol, helper -> helper.setBlockDefinitions(
                org.cloudburstmc.protocol.common.SimpleDefinitionRegistry
                        .<org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition>builder()
                        .add(new org.cloudburstmc.protocol.bedrock.data.definitions.SimpleBlockDefinition(
                                "test:block_42",
                                42,
                                org.cloudburstmc.nbt.NbtMap.EMPTY
                        ))
                        .build()
        ));

        assertNotNull(nk.getItemUseTransaction());
        assertEquals(1, nk.getItemUseTransaction().actions.length);
        assertEquals(NetworkInventoryAction.SOURCE_CONTAINER, nk.getItemUseTransaction().actions[0].sourceType);
        assertEquals(0, nk.getItemUseTransaction().actions[0].windowId);
        assertEquals(4, nk.getItemUseTransaction().actions[0].inventorySlot);
        assertInstanceOf(UseItemData.class, nk.getItemUseTransaction().transactionData);
        var itemUse = (UseItemData) nk.getItemUseTransaction().transactionData;
        assertEquals(InventoryTransactionPacket.USE_ITEM_ACTION_CLICK_BLOCK, itemUse.actionType);
        assertEquals(2, itemUse.triggerType);
        assertEquals(10, itemUse.blockPos.x);
        assertEquals(50, itemUse.blockPos.y);
        assertEquals(20, itemUse.blockPos.z);
        assertEquals(1, itemUse.face.getIndex());
        assertEquals(42, itemUse.blockRuntimeId);
        assertEquals(0, itemUse.clientInteractPrediction);
        assertEquals((byte) 5, itemUse.clientCooldownState);
        assertEquals(nk.getCount(), nk.getOffset(), "PlayerAuthInputPacket decode should consume the full payload");
    }

    /**
     * 回归（v2168）：default 分支动作（如 STOP_DESTROY_BLOCK）此前不消费 position+face，导致后续字段错位。
     * <p>
     * Regression (v2168): default-branch actions (e.g. STOP_DESTROY_BLOCK) previously skipped position+face and desynced later fields.
     */
    @ParameterizedTest(name = "PlayerAuthInputPacket v{0} with default-branch block actions")
    @MethodSource("versionsAt2168")
    void playerAuthInputWithDefaultBranchBlockActions(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket();
        cb.setRotation(Vector3f.from(10.5f, 20.5f, 30.5f));
        cb.setPosition(Vector3f.from(1.25f, 64.0f, -3.5f));
        cb.setMotion(org.cloudburstmc.math.vector.Vector2f.from(0.25f, -0.5f));
        cb.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.UP);
        cb.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.PERFORM_BLOCK_ACTIONS);
        cb.setInputMode(org.cloudburstmc.protocol.bedrock.data.InputMode.TOUCH);
        cb.setPlayMode(org.cloudburstmc.protocol.bedrock.data.ClientPlayMode.NORMAL);
        cb.setInputInteractionModel(org.cloudburstmc.protocol.bedrock.data.InputInteractionModel.CROSSHAIR);
        cb.setTick(456L);
        cb.setDelta(Vector3f.from(0.5f, 0.6f, 0.7f));
        if (protocol >= ProtocolInfo.v1_19_70) {
            cb.setAnalogMoveVector(org.cloudburstmc.math.vector.Vector2f.from(0.33f, -0.66f));
        }
        if (protocol >= ProtocolInfo.v1_21_40) {
            cb.setInteractRotation(org.cloudburstmc.math.vector.Vector2f.from(7.0f, 8.0f));
            cb.setCameraOrientation(Vector3f.from(0.0f, 2.0f, 0.0f));
        }
        if (protocol >= ProtocolInfo.v1_21_50) {
            cb.setRawMoveVector(org.cloudburstmc.math.vector.Vector2f.from(-0.5f, 0.25f));
        }

        // 显式 case：START_DESTROY_BLOCK（Nukkit 走 switch 内分支，原本就正确）
        var startBreak = new org.cloudburstmc.protocol.bedrock.data.PlayerBlockActionData();
        startBreak.setAction(org.cloudburstmc.protocol.bedrock.data.PlayerActionType.START_BREAK);
        startBreak.setBlockPosition(org.cloudburstmc.math.vector.Vector3i.from(10, 64, -2));
        startBreak.setFace(1);
        cb.getPlayerActions().add(startBreak);

        // default 分支：STOP_DESTROY_BLOCK（Nukkit 序号 2，不在显式 case 中，此前会漏读 position+face）
        var stopBreak = new org.cloudburstmc.protocol.bedrock.data.PlayerBlockActionData();
        stopBreak.setAction(org.cloudburstmc.protocol.bedrock.data.PlayerActionType.STOP_BREAK);
        stopBreak.setBlockPosition(org.cloudburstmc.math.vector.Vector3i.from(11, 65, -3));
        stopBreak.setFace(2);
        cb.getPlayerActions().add(stopBreak);

        // default 分支：BLOCK_INTERACT（Nukkit INTERACT_WITH_BLOCK，序号 25）
        var blockInteract = new org.cloudburstmc.protocol.bedrock.data.PlayerBlockActionData();
        blockInteract.setAction(org.cloudburstmc.protocol.bedrock.data.PlayerActionType.BLOCK_INTERACT);
        blockInteract.setBlockPosition(org.cloudburstmc.math.vector.Vector3i.from(12, 66, -4));
        blockInteract.setFace(3);
        cb.getPlayerActions().add(blockInteract);

        PlayerAuthInputPacket nk = crossEncode(cb, PlayerAuthInputPacket::new, protocol);

        var actions = nk.getBlockActionData();
        assertEquals(3, actions.size(), "all three block actions should be decoded");

        var start = actions.get(cn.nukkit.network.protocol.types.PlayerActionType.START_DESTROY_BLOCK);
        assertNotNull(start, "START_DESTROY_BLOCK must be present");
        assertEquals(10, start.getPosition().x);
        assertEquals(64, start.getPosition().y);
        assertEquals(-2, start.getPosition().z);
        assertEquals(1, start.getFacing());

        // default 分支动作现在必须携带正确的 position+face（此前为 null/-1）
        var stop = actions.get(cn.nukkit.network.protocol.types.PlayerActionType.STOP_DESTROY_BLOCK);
        assertNotNull(stop, "STOP_DESTROY_BLOCK must be present");
        assertEquals(11, stop.getPosition().x);
        assertEquals(65, stop.getPosition().y);
        assertEquals(-3, stop.getPosition().z);
        assertEquals(2, stop.getFacing());

        var interact = actions.get(cn.nukkit.network.protocol.types.PlayerActionType.INTERACT_WITH_BLOCK);
        assertNotNull(interact, "INTERACT_WITH_BLOCK must be present");
        assertEquals(12, interact.getPosition().x);
        assertEquals(66, interact.getPosition().y);
        assertEquals(-4, interact.getPosition().z);
        assertEquals(3, interact.getFacing());

        // 若 position+face 未被消费，后续这些字段会错位并导致断言失败。
        // <p>Without consuming position+face, these later fields would read garbage and fail.
        if (protocol >= ProtocolInfo.v1_19_70) {
            assertNotNull(nk.getAnalogMoveVector());
            assertEquals(0.33f, nk.getAnalogMoveVector().x, 0.001f);
            assertEquals(-0.66f, nk.getAnalogMoveVector().y, 0.001f);
        }
        if (protocol >= ProtocolInfo.v1_21_40) {
            assertNotNull(nk.getCameraOrientation());
            assertEquals(2.0f, nk.getCameraOrientation().y, 0.001f);
        }
        if (protocol >= ProtocolInfo.v1_21_50) {
            assertNotNull(nk.getRawMoveVector());
            assertEquals(-0.5f, nk.getRawMoveVector().x, 0.001f);
            assertEquals(0.25f, nk.getRawMoveVector().y, 0.001f);
        }
        assertEquals(nk.getCount(), nk.getOffset(), "PlayerAuthInputPacket decode should consume the full payload");
    }

    @ParameterizedTest(name = "PlayerAuthInputPacket v{0} with item interaction triggerType and clientInteractPrediction")
    @MethodSource("versionsV712ToV748")
    void playerAuthInputWithItemInteractionV712(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket();
        cb.setRotation(Vector3f.from(10.5f, 20.5f, 30.5f));
        cb.setPosition(Vector3f.from(1.25f, 64.0f, -3.5f));
        cb.setMotion(org.cloudburstmc.math.vector.Vector2f.from(0.25f, -0.5f));
        cb.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.UP);
        cb.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.PERFORM_ITEM_INTERACTION);
        cb.setInputMode(org.cloudburstmc.protocol.bedrock.data.InputMode.TOUCH);
        cb.setPlayMode(org.cloudburstmc.protocol.bedrock.data.ClientPlayMode.NORMAL);
        cb.setInputInteractionModel(org.cloudburstmc.protocol.bedrock.data.InputInteractionModel.CROSSHAIR);
        cb.setTick(123L);
        cb.setDelta(Vector3f.from(0.1f, 0.2f, 0.3f));
        cb.setAnalogMoveVector(org.cloudburstmc.math.vector.Vector2f.from(0.6f, -0.4f));

        var itemUseTransaction = new org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction();
        itemUseTransaction.setLegacyRequestId(0);
        itemUseTransaction.getActions().add(new org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryActionData(
                org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventorySource.fromContainerWindowId(0),
                2,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR
        ));
        itemUseTransaction.setActionType(InventoryTransactionPacket.USE_ITEM_ACTION_CLICK_AIR);
        itemUseTransaction.setTriggerType(org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction.TriggerType.PLAYER_INPUT);
        itemUseTransaction.setBlockPosition(org.cloudburstmc.math.vector.Vector3i.from(5, 60, -10));
        itemUseTransaction.setBlockFace(0);
        itemUseTransaction.setHotbarSlot(3);
        itemUseTransaction.setItemInHand(org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR);
        itemUseTransaction.setPlayerPosition(Vector3f.from(1.25f, 64.0f, -3.5f));
        itemUseTransaction.setClickPosition(Vector3f.from(0.5f, 0.5f, 0.5f));
        itemUseTransaction.setBlockDefinition(new org.cloudburstmc.protocol.bedrock.data.definitions.SimpleBlockDefinition(
                "test:block_7",
                7,
                org.cloudburstmc.nbt.NbtMap.EMPTY
        ));
        itemUseTransaction.setClientInteractPrediction(org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction.PredictedResult.SUCCESS);
        cb.setItemUseTransaction(itemUseTransaction);

        PlayerAuthInputPacket nk = crossEncode(cb, PlayerAuthInputPacket::new, protocol, helper -> helper.setBlockDefinitions(
                org.cloudburstmc.protocol.common.SimpleDefinitionRegistry
                        .<org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition>builder()
                        .add(new org.cloudburstmc.protocol.bedrock.data.definitions.SimpleBlockDefinition(
                                "test:block_7",
                                7,
                                org.cloudburstmc.nbt.NbtMap.EMPTY
                        ))
                        .build()
        ));

        assertTrue(nk.getInputData().contains(cn.nukkit.network.protocol.types.AuthInputAction.PERFORM_ITEM_INTERACTION));
        assertNotNull(nk.getItemUseTransaction());
        assertEquals(InventoryTransactionPacket.TYPE_USE_ITEM, nk.getItemUseTransaction().transactionType);
        assertInstanceOf(UseItemData.class, nk.getItemUseTransaction().transactionData);
        var itemUse = (UseItemData) nk.getItemUseTransaction().transactionData;
        assertEquals(InventoryTransactionPacket.USE_ITEM_ACTION_CLICK_AIR, itemUse.actionType);
        assertEquals(1, itemUse.triggerType); // PLAYER_INPUT ordinal
        assertEquals(5, itemUse.blockPos.x);
        assertEquals(60, itemUse.blockPos.y);
        assertEquals(-10, itemUse.blockPos.z);
        assertEquals(3, itemUse.hotbarSlot);
        assertEquals(1.25f, itemUse.playerPos.x, 0.001f);
        assertEquals(64.0f, itemUse.playerPos.y, 0.001f);
        assertEquals(-3.5f, itemUse.playerPos.z, 0.001f);
        assertEquals(0.5f, itemUse.clickPos.x, 0.001f);
        assertEquals(0.5f, itemUse.clickPos.y, 0.001f);
        assertEquals(0.5f, itemUse.clickPos.z, 0.001f);
        assertEquals(7, itemUse.blockRuntimeId);
        assertEquals(1, itemUse.clientInteractPrediction); // SUCCESS ordinal
        assertNotNull(itemUse.itemInHand);
        assertTrue(itemUse.itemInHand.isNull());
        assertNotNull(nk.getAnalogMoveVector());
        assertEquals(0.6f, nk.getAnalogMoveVector().x, 0.001f);
        assertEquals(nk.getCount(), nk.getOffset(), "PlayerAuthInputPacket decode should consume the full payload");
    }

    @ParameterizedTest(name = "PlayerAuthInputPacket v{0} with item interaction clientCooldownState")
    @MethodSource("versionsAtV944")
    void playerAuthInputWithItemInteractionV944(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket();
        cb.setRotation(Vector3f.from(10.5f, 20.5f, 30.5f));
        cb.setPosition(Vector3f.from(1.25f, 64.0f, -3.5f));
        cb.setMotion(org.cloudburstmc.math.vector.Vector2f.from(0.25f, -0.5f));
        cb.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.UP);
        cb.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.PERFORM_ITEM_INTERACTION);
        cb.setInputMode(org.cloudburstmc.protocol.bedrock.data.InputMode.TOUCH);
        cb.setPlayMode(org.cloudburstmc.protocol.bedrock.data.ClientPlayMode.NORMAL);
        cb.setInputInteractionModel(org.cloudburstmc.protocol.bedrock.data.InputInteractionModel.CROSSHAIR);
        cb.setInteractRotation(org.cloudburstmc.math.vector.Vector2f.from(5.0f, 6.0f));
        cb.setTick(123L);
        cb.setDelta(Vector3f.from(0.1f, 0.2f, 0.3f));
        cb.setAnalogMoveVector(org.cloudburstmc.math.vector.Vector2f.from(0.6f, -0.4f));
        cb.setCameraOrientation(Vector3f.from(0.0f, 1.0f, 0.0f));
        cb.setRawMoveVector(org.cloudburstmc.math.vector.Vector2f.from(-0.25f, 0.75f));

        var itemUseTransaction = new org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction();
        itemUseTransaction.setLegacyRequestId(0);
        itemUseTransaction.getActions().add(new org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryActionData(
                org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventorySource.fromContainerWindowId(0),
                0,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR
        ));
        itemUseTransaction.setActionType(InventoryTransactionPacket.USE_ITEM_ACTION_CLICK_BLOCK);
        itemUseTransaction.setTriggerType(org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction.TriggerType.SIMULATION_TICK);
        itemUseTransaction.setBlockPosition(org.cloudburstmc.math.vector.Vector3i.from(10, 50, 20));
        itemUseTransaction.setBlockFace(1);
        itemUseTransaction.setHotbarSlot(0);
        itemUseTransaction.setItemInHand(org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR);
        itemUseTransaction.setPlayerPosition(Vector3f.from(1.25f, 64.0f, -3.5f));
        itemUseTransaction.setClickPosition(Vector3f.from(0.5f, 1.0f, 0.25f));
        itemUseTransaction.setBlockDefinition(new org.cloudburstmc.protocol.bedrock.data.definitions.SimpleBlockDefinition(
                "test:block_42",
                42,
                org.cloudburstmc.nbt.NbtMap.EMPTY
        ));
        itemUseTransaction.setClientInteractPrediction(org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction.PredictedResult.FAILURE);
        itemUseTransaction.setClientCooldownState(5);
        cb.setItemUseTransaction(itemUseTransaction);

        PlayerAuthInputPacket nk = crossEncode(cb, PlayerAuthInputPacket::new, protocol, helper -> helper.setBlockDefinitions(
                org.cloudburstmc.protocol.common.SimpleDefinitionRegistry
                        .<org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition>builder()
                        .add(new org.cloudburstmc.protocol.bedrock.data.definitions.SimpleBlockDefinition(
                                "test:block_42",
                                42,
                                org.cloudburstmc.nbt.NbtMap.EMPTY
                        ))
                        .build()
        ));

        assertNotNull(nk.getItemUseTransaction());
        assertInstanceOf(UseItemData.class, nk.getItemUseTransaction().transactionData);
        var itemUse = (UseItemData) nk.getItemUseTransaction().transactionData;
        assertEquals(2, itemUse.triggerType); // SIMULATION_TICK ordinal
        assertEquals(0, itemUse.clientInteractPrediction); // FAILURE ordinal
        assertEquals((byte) 5, itemUse.clientCooldownState);
        assertEquals(10, itemUse.blockPos.x);
        assertEquals(50, itemUse.blockPos.y);
        assertEquals(20, itemUse.blockPos.z);
        assertEquals(1.25f, itemUse.playerPos.x, 0.001f);
        assertEquals(64.0f, itemUse.playerPos.y, 0.001f);
        assertEquals(-3.5f, itemUse.playerPos.z, 0.001f);
        assertEquals(0.5f, itemUse.clickPos.x, 0.001f);
        assertEquals(1.0f, itemUse.clickPos.y, 0.001f);
        assertEquals(0.25f, itemUse.clickPos.z, 0.001f);
        assertEquals(nk.getCount(), nk.getOffset(), "PlayerAuthInputPacket decode should consume the full payload");
    }

    @ParameterizedTest(name = "PlayerAuthInputPacket v1001 keeps embedded item interaction legacy shape v{0}")
    @MethodSource("versionsAt1001")
    void playerAuthInputWithItemInteractionV1001UsesLegacyEmbeddedShape(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket();
        cb.setRotation(Vector3f.from(10.5f, 20.5f, 30.5f));
        cb.setPosition(Vector3f.from(1.25f, 64.0f, -3.5f));
        cb.setMotion(org.cloudburstmc.math.vector.Vector2f.from(0.25f, -0.5f));
        cb.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.UP);
        cb.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.PERFORM_ITEM_INTERACTION);
        cb.setInputMode(org.cloudburstmc.protocol.bedrock.data.InputMode.TOUCH);
        cb.setPlayMode(org.cloudburstmc.protocol.bedrock.data.ClientPlayMode.NORMAL);
        cb.setInputInteractionModel(org.cloudburstmc.protocol.bedrock.data.InputInteractionModel.CROSSHAIR);
        cb.setInteractRotation(org.cloudburstmc.math.vector.Vector2f.from(5.0f, 6.0f));
        cb.setTick(123L);
        cb.setDelta(Vector3f.from(0.1f, 0.2f, 0.3f));
        cb.setAnalogMoveVector(org.cloudburstmc.math.vector.Vector2f.from(0.6f, -0.4f));
        cb.setCameraOrientation(Vector3f.from(0.0f, 1.0f, 0.0f));
        cb.setRawMoveVector(org.cloudburstmc.math.vector.Vector2f.from(-0.25f, 0.75f));

        var itemUseTransaction = new org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction();
        itemUseTransaction.setLegacyRequestId(0);
        itemUseTransaction.getActions().add(new org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryActionData(
                org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventorySource.fromContainerWindowId(0),
                4,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR,
                org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR
        ));
        itemUseTransaction.setActionType(InventoryTransactionPacket.USE_ITEM_ACTION_CLICK_BLOCK);
        itemUseTransaction.setTriggerType(org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction.TriggerType.SIMULATION_TICK);
        itemUseTransaction.setBlockPosition(org.cloudburstmc.math.vector.Vector3i.from(10, 50, 20));
        itemUseTransaction.setBlockFace(1);
        itemUseTransaction.setHotbarSlot(0);
        itemUseTransaction.setItemInHand(org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR);
        itemUseTransaction.setPlayerPosition(Vector3f.from(1.25f, 64.0f, -3.5f));
        itemUseTransaction.setClickPosition(Vector3f.from(0.5f, 1.0f, 0.25f));
        itemUseTransaction.setBlockDefinition(new org.cloudburstmc.protocol.bedrock.data.definitions.SimpleBlockDefinition(
                "test:block_42",
                42,
                org.cloudburstmc.nbt.NbtMap.EMPTY
        ));
        itemUseTransaction.setClientInteractPrediction(org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction.PredictedResult.FAILURE);
        itemUseTransaction.setClientCooldownState(5);
        cb.setItemUseTransaction(itemUseTransaction);

        PlayerAuthInputPacket nk = crossEncode(cb, PlayerAuthInputPacket::new, protocol, helper -> helper.setBlockDefinitions(
                org.cloudburstmc.protocol.common.SimpleDefinitionRegistry
                        .<org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition>builder()
                        .add(new org.cloudburstmc.protocol.bedrock.data.definitions.SimpleBlockDefinition(
                                "test:block_42",
                                42,
                                org.cloudburstmc.nbt.NbtMap.EMPTY
                        ))
                        .build()
        ));

        assertNotNull(nk.getItemUseTransaction());
        assertEquals(1, nk.getItemUseTransaction().actions.length);
        assertEquals(NetworkInventoryAction.SOURCE_CONTAINER, nk.getItemUseTransaction().actions[0].sourceType);
        assertEquals(0, nk.getItemUseTransaction().actions[0].windowId);
        assertEquals(4, nk.getItemUseTransaction().actions[0].inventorySlot);
        assertInstanceOf(UseItemData.class, nk.getItemUseTransaction().transactionData);
        var itemUse = (UseItemData) nk.getItemUseTransaction().transactionData;
        assertEquals(InventoryTransactionPacket.USE_ITEM_ACTION_CLICK_BLOCK, itemUse.actionType);
        assertEquals(2, itemUse.triggerType);
        assertEquals(10, itemUse.blockPos.x);
        assertEquals(50, itemUse.blockPos.y);
        assertEquals(20, itemUse.blockPos.z);
        assertEquals(1, itemUse.face.getIndex());
        assertEquals(42, itemUse.blockRuntimeId);
        assertEquals(0, itemUse.clientInteractPrediction);
        assertEquals((byte) 5, itemUse.clientCooldownState);
        assertEquals(nk.getCount(), nk.getOffset(), "PlayerAuthInputPacket decode should consume the full payload");
    }

    @ParameterizedTest(name = "PlayerAuthInputPacket v{0} with vehicle prediction")
    @MethodSource("versionsAtV662")
    void playerAuthInputWithVehiclePrediction(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket();
        cb.setRotation(Vector3f.from(10.5f, 20.5f, 30.5f));
        cb.setPosition(Vector3f.from(1.25f, 64.0f, -3.5f));
        cb.setMotion(org.cloudburstmc.math.vector.Vector2f.from(0.25f, -0.5f));
        cb.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.UP);
        cb.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.IN_CLIENT_PREDICTED_IN_VEHICLE);
        cb.setInputMode(org.cloudburstmc.protocol.bedrock.data.InputMode.MOUSE);
        cb.setPlayMode(org.cloudburstmc.protocol.bedrock.data.ClientPlayMode.NORMAL);
        cb.setInputInteractionModel(org.cloudburstmc.protocol.bedrock.data.InputInteractionModel.CLASSIC);
        cb.setTick(999L);
        cb.setDelta(Vector3f.from(0.0f, 0.0f, 0.0f));
        cb.setVehicleRotation(org.cloudburstmc.math.vector.Vector2f.from(45.0f, -30.0f));
        cb.setPredictedVehicle(12345L);
        cb.setAnalogMoveVector(org.cloudburstmc.math.vector.Vector2f.from(0.8f, 0.2f));

        PlayerAuthInputPacket nk = crossEncode(cb, PlayerAuthInputPacket::new, protocol);

        assertTrue(nk.getInputData().contains(cn.nukkit.network.protocol.types.AuthInputAction.IN_CLIENT_PREDICTED_IN_VEHICLE));
        assertNotNull(nk.getVehicleRotation());
        assertEquals(45.0f, nk.getVehicleRotation().x, 0.001f);
        assertEquals(-30.0f, nk.getVehicleRotation().y, 0.001f);
        assertEquals(12345L, nk.getPredictedVehicle());
        assertNotNull(nk.getAnalogMoveVector());
        assertEquals(0.8f, nk.getAnalogMoveVector().x, 0.001f);
        assertEquals(0.2f, nk.getAnalogMoveVector().y, 0.001f);
        assertEquals(nk.getCount(), nk.getOffset(), "PlayerAuthInputPacket decode should consume the full payload");
    }

    @ParameterizedTest(name = "PlayerAuthInputPacket v{0} with VR gaze direction")
    @MethodSource("versionsAtV527")
    void playerAuthInputVRMode(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket();
        cb.setRotation(Vector3f.from(15.0f, 25.0f, 35.0f));
        cb.setPosition(Vector3f.from(2.0f, 65.0f, -4.0f));
        cb.setMotion(org.cloudburstmc.math.vector.Vector2f.from(0.5f, -0.3f));
        cb.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.JUMPING);
        cb.setInputMode(org.cloudburstmc.protocol.bedrock.data.InputMode.MOUSE);
        cb.setPlayMode(org.cloudburstmc.protocol.bedrock.data.ClientPlayMode.REALITY);
        cb.setInputInteractionModel(org.cloudburstmc.protocol.bedrock.data.InputInteractionModel.CLASSIC);
        cb.setVrGazeDirection(Vector3f.from(1.0f, 0.0f, 0.0f));
        cb.setTick(50L);
        cb.setDelta(Vector3f.from(0.0f, 0.1f, 0.0f));

        PlayerAuthInputPacket nk = crossEncode(cb, PlayerAuthInputPacket::new, protocol);

        assertEquals(15.0f, nk.getPitch(), 0.001f);
        assertEquals(25.0f, nk.getYaw(), 0.001f);
        assertEquals(35.0f, nk.getHeadYaw(), 0.001f);
        assertTrue(nk.getInputData().contains(cn.nukkit.network.protocol.types.AuthInputAction.JUMPING));
        assertEquals(cn.nukkit.network.protocol.types.ClientPlayMode.REALITY, nk.getPlayMode());
        assertNotNull(nk.getVrGazeDirection());
        assertEquals(1.0f, nk.getVrGazeDirection().x, 0.001f);
        assertEquals(0.0f, nk.getVrGazeDirection().y, 0.001f);
        assertEquals(0.0f, nk.getVrGazeDirection().z, 0.001f);
        assertEquals(50L, nk.getTick());
        assertEquals(nk.getCount(), nk.getOffset(), "PlayerAuthInputPacket decode should consume the full payload");
    }

    // ==================== SyncEntityPropertyPacket ====================

    @ParameterizedTest(name = "SyncEntityPropertyPacket v{0}")
    @MethodSource("versionsFrom486")
    void syncEntityProperty(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.SyncEntityPropertyPacket();
        cb.setData(NbtMap.builder()
                .putString("name", "minecraft:zombie")
                .putInt("health", 20)
                .build());

        SyncEntityPropertyPacket nk = crossEncode(cb, SyncEntityPropertyPacket::new, protocol);

        assertNotNull(nk.getData());
        assertEquals("minecraft:zombie", nk.getData().getString("name"));
        assertEquals(20, nk.getData().getInt("health"));
    }

    // ==================== ItemStackRequestPacket ====================

    @ParameterizedTest(name = "ItemStackRequestPacket pre-v471 legacy action ids v{0}")
    @MethodSource("versionsFrom407ToV471")
    void itemStackRequestPreV471LegacyActionIds(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ItemStackRequestPacket();
        cb.getRequests().add(new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequest(
                7,
                new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction[]{
                        new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CraftResultsDeprecatedAction(
                                new org.cloudburstmc.protocol.bedrock.data.inventory.ItemData[]{
                                        org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR
                                },
                                2
                        ),
                        new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CraftNonImplementedAction()
                },
                protocol >= ProtocolInfo.v1_16_200 ? new String[]{"legacy-filter"} : new String[0]
        ));

        ItemStackRequestPacket nk = crossEncode(cb, ItemStackRequestPacket::new, protocol);

        assertEquals(1, nk.getRequests().size());
        var request = nk.getRequests().get(0);
        assertEquals(7, request.getRequestId());
        assertEquals(2, request.getActions().length);
        assertInstanceOf(cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CraftResultsDeprecatedAction.class, request.getActions()[0]);
        var resultAction = (cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CraftResultsDeprecatedAction) request.getActions()[0];
        assertEquals(1, resultAction.getResultItems().length);
        assertTrue(resultAction.getResultItems()[0].isNull());
        assertEquals(2, resultAction.getTimesCrafted());
        assertInstanceOf(cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CraftNonImplementedAction.class, request.getActions()[1]);
        if (protocol >= ProtocolInfo.v1_16_200) {
            assertArrayEquals(new String[]{"legacy-filter"}, request.getFilterStrings());
        } else {
            assertArrayEquals(new String[0], request.getFilterStrings());
        }
        assertEquals(cn.nukkit.network.protocol.types.inventory.itemstack.request.TextProcessingEventOrigin.BLOCK_ENTITY_DATA_TEXT,
                request.getTextProcessingEventOrigin());
        assertEquals(nk.getCount(), nk.getOffset(), "ItemStackRequestPacket decode should consume the full payload");
    }

    @ParameterizedTest(name = "ItemStackRequestPacket v{0} craft results use item instance")
    @MethodSource("versionsForCraftResultsDeprecatedItemInstance")
    void itemStackRequestCraftResultsDeprecatedUsesItemInstance(int protocol) {
        var gameVersion = GameVersion.byProtocol(protocol, false);
        int runtimeId = cn.nukkit.item.RuntimeItems.getMapping(gameVersion)
                .toRuntime(cn.nukkit.item.Item.DIAMOND_SWORD, 0)
                .getRuntimeId();

        ItemStackRequestPacket nk = decodeRawItemStackRequestPacket(protocol, stream -> {
            stream.putUnsignedVarInt(1);
            stream.putVarInt(91);
            stream.putUnsignedVarInt(1);

            if (protocol >= ProtocolInfo.v1_26_40) {
                // v2168: 主 VarUInt 紧凑 id + 跳 7 重复字节 / primary compact VarUInt id + skip-7 duplicate byte
                // v1_26_60: 16 让位 CRAFT_RESERVED，RESULTS 紧凑 17→18（重复字节全枚举 18→20）
                // v1_26_60: 16 yields to CRAFT_RESERVED, compact RESULTS 17->18 (duplicate full-enum 18->20)
                boolean v2225 = protocol >= ProtocolInfo.v1_26_60;
                stream.putUnsignedVarInt(v2225 ? 18 : 17);
                stream.putByte((byte) (v2225 ? 20 : 18));
                stream.putUnsignedVarInt(1);
                writeItemInstanceV2168(stream, "minecraft:diamond_sword", 1, 0, 0);
            } else {
                stream.putByte((byte) craftResultsDeprecatedActionId(protocol));
                stream.putUnsignedVarInt(1);
                writeItemInstance(stream, runtimeId, 1, 0, 0);
            }
            stream.putByte((byte) 1);

            if (protocol >= ProtocolInfo.v1_16_200) {
                stream.putUnsignedVarInt(0);
            }
            if (protocol >= ProtocolInfo.v1_19_30) {
                stream.putLInt(-1);
            }
        });

        assertEquals(1, nk.getRequests().size());
        var request = nk.getRequests().get(0);
        assertEquals(91, request.getRequestId());
        assertEquals(1, request.getActions().length);
        assertInstanceOf(cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CraftResultsDeprecatedAction.class,
                request.getActions()[0]);
        var action = (cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CraftResultsDeprecatedAction)
                request.getActions()[0];
        assertEquals(1, action.getTimesCrafted());
        assertEquals(1, action.getResultItems().length);
        assertEquals(cn.nukkit.item.Item.DIAMOND_SWORD, action.getResultItems()[0].getId());
        assertEquals(1, action.getResultItems()[0].getCount());
    }

    @ParameterizedTest(name = "ItemStackRequestPacket pre-v554 without text origin v{0}")
    @MethodSource("versionsFrom407ToV554")
    void itemStackRequestBeforeTextProcessingOrigin(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ItemStackRequestPacket();
        cb.getRequests().add(new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequest(
                42,
                new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction[]{
                        new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CreateAction(3)
                },
                protocol >= ProtocolInfo.v1_16_200 ? new String[]{"rename-me"} : new String[0]
        ));

        ItemStackRequestPacket nk = crossEncode(cb, ItemStackRequestPacket::new, protocol);

        assertEquals(1, nk.getRequests().size());
        var request = nk.getRequests().get(0);
        assertEquals(42, request.getRequestId());
        assertEquals(1, request.getActions().length);
        assertInstanceOf(cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CreateAction.class, request.getActions()[0]);
        assertEquals(3, ((cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CreateAction) request.getActions()[0]).getSlot());
        if (protocol >= ProtocolInfo.v1_16_200) {
            assertArrayEquals(new String[]{"rename-me"}, request.getFilterStrings());
        } else {
            assertArrayEquals(new String[0], request.getFilterStrings());
        }
        assertEquals(cn.nukkit.network.protocol.types.inventory.itemstack.request.TextProcessingEventOrigin.BLOCK_ENTITY_DATA_TEXT,
                request.getTextProcessingEventOrigin());
        assertEquals(nk.getCount(), nk.getOffset(), "ItemStackRequestPacket decode should consume the full payload");
    }

    @ParameterizedTest(name = "ItemStackRequestPacket pre-v560 container slot types v{0}")
    @MethodSource("versionsFrom407ToV560")
    void itemStackRequestPreV560ContainerSlotTypes(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ItemStackRequestPacket();
        cb.getRequests().add(new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequest(
                55,
                new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction[]{
                        new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.TakeAction(
                                1,
                                new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequestSlotData(
                                        org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType.HOTBAR,
                                        2,
                                        777,
                                        null
                                ),
                                new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequestSlotData(
                                        org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType.INVENTORY,
                                        9,
                                        888,
                                        null
                                )
                        )
                },
                protocol >= ProtocolInfo.v1_16_200 ? new String[]{"move"} : new String[0]
        ));

        ItemStackRequestPacket nk = crossEncode(cb, ItemStackRequestPacket::new, protocol);

        assertEquals(1, nk.getRequests().size());
        var request = nk.getRequests().get(0);
        assertEquals(55, request.getRequestId());
        assertEquals(1, request.getActions().length);
        assertInstanceOf(cn.nukkit.network.protocol.types.inventory.itemstack.request.action.TakeAction.class, request.getActions()[0]);
        var action = (cn.nukkit.network.protocol.types.inventory.itemstack.request.action.TakeAction) request.getActions()[0];
        assertEquals(cn.nukkit.network.protocol.types.inventory.ContainerSlotType.HOTBAR, action.getSource().getContainer());
        assertEquals(2, action.getSource().getSlot());
        assertEquals(777, action.getSource().getStackNetworkId());
        assertEquals(cn.nukkit.network.protocol.types.inventory.ContainerSlotType.INVENTORY, action.getDestination().getContainer());
        assertEquals(9, action.getDestination().getSlot());
        assertEquals(888, action.getDestination().getStackNetworkId());
        assertEquals(nk.getCount(), nk.getOffset(), "ItemStackRequestPacket decode should consume the full payload");
    }

    @ParameterizedTest(name = "ItemStackRequestPacket v{0} with grindstone and loom actions")
    @MethodSource("versionsAt471")
    void itemStackRequestV471ActionIds(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ItemStackRequestPacket();
        cb.getRequests().add(new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequest(
                99,
                new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction[]{
                        new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CraftGrindstoneAction(12, 0, 5),
                        new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CraftLoomAction("minecraft:flower_banner_pattern", 0)
                },
                new String[0]
        ));

        ItemStackRequestPacket nk = crossEncode(cb, ItemStackRequestPacket::new, protocol);

        assertEquals(1, nk.getRequests().size());
        var request = nk.getRequests().get(0);
        assertEquals(99, request.getRequestId());
        assertEquals(2, request.getActions().length);
        assertInstanceOf(cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CraftGrindstoneAction.class, request.getActions()[0]);
        var grindstoneAction = (cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CraftGrindstoneAction) request.getActions()[0];
        assertEquals(12, grindstoneAction.getRecipeNetworkId());
        assertEquals(5, grindstoneAction.getRepairCost());
        assertInstanceOf(cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CraftLoomAction.class, request.getActions()[1]);
        assertEquals("minecraft:flower_banner_pattern",
                ((cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CraftLoomAction) request.getActions()[1]).getPatternId());
        assertArrayEquals(new String[0], request.getFilterStrings());
        assertEquals(nk.getCount(), nk.getOffset(), "ItemStackRequestPacket decode should consume the full payload");
    }

    @ParameterizedTest(name = "ItemStackRequestPacket v{0}")
    @MethodSource("versionsFrom554")
    void itemStackRequest(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ItemStackRequestPacket();
        cb.getRequests().add(new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequest(
                42,
                new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction[]{
                        new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CreateAction(3)
                },
                new String[]{"rename-me"},
                org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.TextProcessingEventOrigin.ANVIL_TEXT
        ));

        ItemStackRequestPacket nk = crossEncode(cb, ItemStackRequestPacket::new, protocol);

        assertEquals(1, nk.getRequests().size());
        var request = nk.getRequests().get(0);
        assertEquals(42, request.getRequestId());
        assertEquals(1, request.getActions().length);
        assertInstanceOf(cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CreateAction.class, request.getActions()[0]);
        assertEquals(3, ((cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CreateAction) request.getActions()[0]).getSlot());
        assertArrayEquals(new String[]{"rename-me"}, request.getFilterStrings());
        assertEquals(cn.nukkit.network.protocol.types.inventory.itemstack.request.TextProcessingEventOrigin.ANVIL_TEXT,
                request.getTextProcessingEventOrigin());
    }

    @ParameterizedTest(name = "ItemStackRequestPacket v{0} item-container action ids")
    @MethodSource("versionsAt486And686")
    void itemStackRequestItemContainerActionIds(int protocol) {
        var gameVersion = GameVersion.byProtocol(protocol, false);
        ItemStackRequestPacket nk = decodeRawItemStackRequestPacket(protocol, stream -> {
            stream.putUnsignedVarInt(1);
            stream.putVarInt(73);
            stream.putUnsignedVarInt(2);

            stream.putByte((byte) 7);
            stream.putByte((byte) 3);
            writeStackRequestSlotData(stream, gameVersion,
                    cn.nukkit.network.protocol.types.inventory.ContainerSlotType.HOTBAR, null, 2, 777);
            writeStackRequestSlotData(stream, gameVersion,
                    cn.nukkit.network.protocol.types.inventory.ContainerSlotType.INVENTORY, null, 9, 888);

            stream.putByte((byte) 8);
            stream.putByte((byte) 1);
            writeStackRequestSlotData(stream, gameVersion,
                    cn.nukkit.network.protocol.types.inventory.ContainerSlotType.INVENTORY, null, 9, 888);
            writeStackRequestSlotData(stream, gameVersion,
                    cn.nukkit.network.protocol.types.inventory.ContainerSlotType.HOTBAR, null, 2, 777);

            if (protocol >= ProtocolInfo.v1_16_200) {
                stream.putUnsignedVarInt(0);
            }
            if (protocol >= ProtocolInfo.v1_19_30) {
                stream.putLInt(-1);
            }
        });

        assertEquals(1, nk.getRequests().size());
        var request = nk.getRequests().get(0);
        assertEquals(2, request.getActions().length);
        assertInstanceOf(cn.nukkit.network.protocol.types.inventory.itemstack.request.action.PlaceInItemContainerAction.class, request.getActions()[0]);
        assertInstanceOf(cn.nukkit.network.protocol.types.inventory.itemstack.request.action.TakeFromItemContainerAction.class, request.getActions()[1]);

        var placeAction = (cn.nukkit.network.protocol.types.inventory.itemstack.request.action.PlaceInItemContainerAction) request.getActions()[0];
        assertEquals(3, placeAction.getCount());
        assertEquals(cn.nukkit.network.protocol.types.inventory.ContainerSlotType.HOTBAR, placeAction.getSource().getContainer());
        assertEquals(777, placeAction.getSource().getStackNetworkId());
        assertEquals(cn.nukkit.network.protocol.types.inventory.ContainerSlotType.INVENTORY, placeAction.getDestination().getContainer());
        assertEquals(888, placeAction.getDestination().getStackNetworkId());

        var takeAction = (cn.nukkit.network.protocol.types.inventory.itemstack.request.action.TakeFromItemContainerAction) request.getActions()[1];
        assertEquals(1, takeAction.getCount());
        assertEquals(888, takeAction.getSource().getStackNetworkId());
        assertEquals(777, takeAction.getDestination().getStackNetworkId());
        assertEquals(nk.getCount(), nk.getOffset(), "ItemStackRequestPacket decode should consume the full payload");
    }

    @ParameterizedTest(name = "ItemStackRequestPacket v{0} auto craft ingredients")
    @MethodSource("versionsAt557")
    void itemStackRequestV557AutoCraftIngredients(int protocol) {
        var gameVersion = GameVersion.byProtocol(protocol, false);
        int runtimeId = cn.nukkit.item.RuntimeItems.getMapping(gameVersion)
                .toRuntime(cn.nukkit.item.Item.DIAMOND_SWORD, 0)
                .getRuntimeId();

        ItemStackRequestPacket nk = decodeRawItemStackRequestPacket(protocol, stream -> {
            stream.putUnsignedVarInt(1);
            stream.putVarInt(314);
            stream.putUnsignedVarInt(1);

            stream.putByte((byte) cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ItemStackRequestActionType.CRAFT_RECIPE_AUTO.getId());
            stream.putUnsignedVarInt(12);
            stream.putByte((byte) 4);
            stream.putByte((byte) 1);
            stream.putByte((byte) cn.nukkit.network.protocol.types.inventory.descriptor.ItemDescriptorType.DEFAULT.ordinal());
            stream.putLShort(runtimeId);
            stream.putLShort(0);
            stream.putVarInt(2);

            stream.putUnsignedVarInt(1);
            stream.putString("auto");
            stream.putLInt(cn.nukkit.network.protocol.types.inventory.itemstack.request.TextProcessingEventOrigin.ANVIL_TEXT.getId());
        });

        var request = nk.getRequests().get(0);
        assertInstanceOf(cn.nukkit.network.protocol.types.inventory.itemstack.request.action.AutoCraftRecipeAction.class, request.getActions()[0]);
        var action = (cn.nukkit.network.protocol.types.inventory.itemstack.request.action.AutoCraftRecipeAction) request.getActions()[0];
        assertEquals(4, action.getTimesCrafted());
        assertEquals(1, action.getIngredients().size());
        var ingredient = action.getIngredients().get(0);
        assertEquals(2, ingredient.getCount());
        assertInstanceOf(cn.nukkit.network.protocol.types.inventory.descriptor.DefaultDescriptor.class, ingredient.getDescriptor());
        var descriptor = (cn.nukkit.network.protocol.types.inventory.descriptor.DefaultDescriptor) ingredient.getDescriptor();
        assertEquals(cn.nukkit.item.Item.DIAMOND_SWORD, descriptor.getItemId());
        assertTrue(descriptor.match(cn.nukkit.item.Item.get(cn.nukkit.item.Item.DIAMOND_SWORD, 0, 1)));
    }

    @ParameterizedTest(name = "ItemStackRequestPacket v{0} complex alias descriptor")
    @MethodSource("versionsAt575")
    void itemStackRequestV575ComplexAliasDescriptor(int protocol) {
        ItemStackRequestPacket nk = decodeRawItemStackRequestPacket(protocol, stream -> {
            stream.putUnsignedVarInt(1);
            stream.putVarInt(88);
            stream.putUnsignedVarInt(1);

            stream.putByte((byte) cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ItemStackRequestActionType.CRAFT_RECIPE_AUTO.getId());
            stream.putUnsignedVarInt(77);
            stream.putByte((byte) 1);
            stream.putByte((byte) 1);
            stream.putByte((byte) cn.nukkit.network.protocol.types.inventory.descriptor.ItemDescriptorType.COMPLEX_ALIAS.ordinal());
            stream.putString("minecraft:planks");
            stream.putVarInt(3);

            stream.putUnsignedVarInt(0);
            stream.putLInt(cn.nukkit.network.protocol.types.inventory.itemstack.request.TextProcessingEventOrigin.ANVIL_TEXT.getId());
        });

        var request = nk.getRequests().get(0);
        var action = (cn.nukkit.network.protocol.types.inventory.itemstack.request.action.AutoCraftRecipeAction) request.getActions()[0];
        assertEquals(1, action.getIngredients().size());
        var ingredient = action.getIngredients().get(0);
        assertEquals(3, ingredient.getCount());
        assertInstanceOf(cn.nukkit.network.protocol.types.inventory.descriptor.ComplexAliasDescriptor.class, ingredient.getDescriptor());
        assertEquals("minecraft:planks",
                ((cn.nukkit.network.protocol.types.inventory.descriptor.ComplexAliasDescriptor) ingredient.getDescriptor()).getName());
    }

    @ParameterizedTest(name = "ItemStackRequestPacket v{0} craft counts and required dynamic ids")
    @MethodSource("versionsAt712")
    void itemStackRequestV712CraftCountsAndDynamicIds(int protocol) {
        var gameVersion = GameVersion.byProtocol(protocol, false);
        int runtimeId = cn.nukkit.item.RuntimeItems.getMapping(gameVersion)
                .toRuntime(cn.nukkit.item.Item.APPLE, 0)
                .getRuntimeId();

        ItemStackRequestPacket nk = decodeRawItemStackRequestPacket(protocol, stream -> {
            stream.putUnsignedVarInt(1);
            stream.putVarInt(101);
            stream.putUnsignedVarInt(6);

            stream.putByte((byte) cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ItemStackRequestActionType.CRAFT_RECIPE.getId());
            stream.putUnsignedVarInt(12);
            stream.putByte((byte) 4);

            stream.putByte((byte) cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ItemStackRequestActionType.CRAFT_CREATIVE.getId());
            stream.putUnsignedVarInt(9);
            stream.putByte((byte) 2);

            stream.putByte((byte) cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ItemStackRequestActionType.CRAFT_REPAIR_AND_DISENCHANT.getId());
            stream.putUnsignedVarInt(7);
            stream.putByte((byte) 3);
            stream.putVarInt(11);

            stream.putByte((byte) cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ItemStackRequestActionType.CRAFT_LOOM.getId());
            stream.putString("minecraft:flower_banner_pattern");
            stream.putByte((byte) 5);

            stream.putByte((byte) cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ItemStackRequestActionType.CRAFT_RECIPE_AUTO.getId());
            stream.putUnsignedVarInt(21);
            stream.putByte((byte) 7);
            stream.putByte((byte) 6);
            stream.putByte((byte) 1);
            stream.putByte((byte) cn.nukkit.network.protocol.types.inventory.descriptor.ItemDescriptorType.DEFAULT.ordinal());
            stream.putLShort(runtimeId);
            stream.putLShort(0);
            stream.putVarInt(1);

            stream.putByte((byte) cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ItemStackRequestActionType.TAKE.getId());
            stream.putByte((byte) 2);
            writeStackRequestSlotData(stream, gameVersion,
                    cn.nukkit.network.protocol.types.inventory.ContainerSlotType.DYNAMIC_CONTAINER, 88, 1, 300);
            writeStackRequestSlotData(stream, gameVersion,
                    cn.nukkit.network.protocol.types.inventory.ContainerSlotType.INVENTORY, 0, 5, 400);

            stream.putUnsignedVarInt(1);
            stream.putString("counts");
            stream.putLInt(cn.nukkit.network.protocol.types.inventory.itemstack.request.TextProcessingEventOrigin.ANVIL_TEXT.getId());
        });

        var request = nk.getRequests().get(0);
        assertEquals(6, request.getActions().length);
        assertEquals(4, ((cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CraftRecipeAction) request.getActions()[0]).getNumberOfRequestedCrafts());
        assertEquals(2, ((cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CraftCreativeAction) request.getActions()[1]).getNumberOfRequestedCrafts());
        var grindstoneAction = (cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CraftGrindstoneAction) request.getActions()[2];
        assertEquals(3, grindstoneAction.getNumberOfRequestedCrafts());
        assertEquals(11, grindstoneAction.getRepairCost());
        assertEquals(5, ((cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CraftLoomAction) request.getActions()[3]).getTimesCrafted());
        var autoCraftAction = (cn.nukkit.network.protocol.types.inventory.itemstack.request.action.AutoCraftRecipeAction) request.getActions()[4];
        assertEquals(7, autoCraftAction.getNumberOfRequestedCrafts());
        assertEquals(6, autoCraftAction.getTimesCrafted());
        assertEquals(1, autoCraftAction.getIngredients().size());
        var takeAction = (cn.nukkit.network.protocol.types.inventory.itemstack.request.action.TakeAction) request.getActions()[5];
        assertEquals(88, takeAction.getSource().getDynamicId());
        assertEquals(0, takeAction.getDestination().getDynamicId());
    }

    @ParameterizedTest(name = "ItemStackRequestPacket v{0} optional dynamic ids")
    @MethodSource("versionsAt729")
    void itemStackRequestV729OptionalDynamicIds(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ItemStackRequestPacket();
        cb.getRequests().add(new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequest(
                202,
                new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction[]{
                        new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.TakeAction(
                                1,
                                new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequestSlotData(
                                        org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType.DYNAMIC_CONTAINER,
                                        0,
                                        500,
                                        new org.cloudburstmc.protocol.bedrock.data.inventory.FullContainerName(
                                                org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType.DYNAMIC_CONTAINER,
                                                null
                                        )
                                ),
                                new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequestSlotData(
                                        org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType.INVENTORY,
                                        1,
                                        600,
                                        new org.cloudburstmc.protocol.bedrock.data.inventory.FullContainerName(
                                                org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType.INVENTORY,
                                                null
                                        )
                                )
                        )
                },
                new String[]{"optional"},
                org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.TextProcessingEventOrigin.ANVIL_TEXT
        ));

        ItemStackRequestPacket nk = crossEncode(cb, ItemStackRequestPacket::new, protocol);

        var request = nk.getRequests().get(0);
        var takeAction = (cn.nukkit.network.protocol.types.inventory.itemstack.request.action.TakeAction) request.getActions()[0];
        assertNull(takeAction.getSource().getDynamicId());
        assertNull(takeAction.getDestination().getDynamicId());
    }

    // ==================== LoginPacket ====================

    @ParameterizedTest(name = "LoginPacket v{0}")
    @MethodSource("versionsFrom594")
    void loginPacket(int protocol) {
        UUID clientUuid = UUID.fromString("12345678-1234-5678-9abc-def012345678");
        byte[] skinBytes = new byte[64 * 32 * 4];

        var cb = new org.cloudburstmc.protocol.bedrock.packet.LoginPacket();
        cb.setProtocolVersion(protocol);
        cb.setAuthPayload(new org.cloudburstmc.protocol.bedrock.data.auth.CertificateChainPayload(
                List.of(fakeJwt("{\"extraData\":{\"displayName\":\"TestUser\",\"identity\":\"" + clientUuid + "\"}}")),
                org.cloudburstmc.protocol.bedrock.data.auth.AuthType.FULL
        ));
        cb.setClientJwt(fakeJwt("{\"ClientRandomId\":12345,\"SkinId\":\"custom-skin\",\"SkinData\":\""
                + Base64.getEncoder().encodeToString(skinBytes) + "\"}"));

        LoginPacket nk = crossEncode(cb, LoginPacket::new, protocol);

        assertEquals(protocol, nk.getProtocol());
        assertEquals("TestUser", nk.username);
        assertEquals(clientUuid, nk.clientUUID);
        assertEquals(12345L, nk.clientId);
        assertNotNull(nk.skin);
        assertEquals("custom-skin", nk.skin.getSkinId());
        assertEquals(64, nk.skin.getSkinData().width);
        assertEquals(32, nk.skin.getSkinData().height);
        assertEquals(skinBytes.length, nk.skin.getSkinData().data.length);
    }

    // ==================== PlayerSkinPacket ====================

    @ParameterizedTest(name = "PlayerSkinPacket v{0}")
    @MethodSource("versionsFrom388")
    void playerSkinPacket(int protocol) {
        UUID uuid = UUID.fromString("12345678-1234-1234-1234-123456789abc");
        byte[] skinBytes = new byte[64 * 32 * 4];

        var cb = new org.cloudburstmc.protocol.bedrock.packet.PlayerSkinPacket();
        cb.setUuid(uuid);
        cb.setNewSkinName("newSkin");
        cb.setOldSkinName("oldSkin");
        cb.setTrustedSkin(true);
        cb.setSkin(org.cloudburstmc.protocol.bedrock.data.skin.SerializedSkin.builder()
                .skinId("test_skin_id")
                .playFabId("")
                .skinResourcePatch("{\"geometry\":{\"default\":\"geometry.humanoid.custom\"}}")
                .skinData(org.cloudburstmc.protocol.bedrock.data.skin.ImageData.of(skinBytes))
                .capeData(org.cloudburstmc.protocol.bedrock.data.skin.ImageData.EMPTY)
                .geometryData("")
                .geometryDataEngineVersion("")
                .animationData("")
                .capeId("")
                .fullSkinId("")
                .armSize("")
                .skinColor("")
                .color(java.awt.Color.WHITE)
                .personaPieces(java.util.Collections.emptyList())
                .tintColors(java.util.Collections.emptyList())
                .premium(false)
                .persona(false)
                .capeOnClassic(false)
                .animations(java.util.Collections.emptyList())
                .trusted(true)
                .profileHash("test_profile_hash")
                .build());

        PlayerSkinPacket nk = crossEncode(cb, PlayerSkinPacket::new, protocol);

        assertEquals(uuid, nk.uuid);
        assertEquals("newSkin", nk.newSkinName);
        assertEquals("oldSkin", nk.oldSkinName);
        assertNotNull(nk.skin);
        assertEquals("test_skin_id", nk.skin.getSkinId());
        assertEquals(64, nk.skin.getSkinData().width);
        assertEquals(32, nk.skin.getSkinData().height);
        assertTrue(nk.skin.isTrusted());
    }

    // ==================== AddVolumeEntityPacket ====================

    @ParameterizedTest(name = "AddVolumeEntityPacket v{0}")
    @MethodSource("versionsFrom486BeforeVolumeRemoval")
    void addVolumeEntityPacket(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.AddVolumeEntityPacket();
        cb.setId(100);
        cb.setData(NbtMap.builder().putString("name", "test_volume").build());
        cb.setIdentifier("custom:volume");
        cb.setInstanceName("test_instance");
        cb.setEngineVersion("1.20.0");
        cb.setMinBounds(Vector3i.from(0, 1, 2));
        cb.setMaxBounds(Vector3i.from(3, 4, 5));
        cb.setDimension(1);

        AddVolumeEntityPacket nk = crossEncode(cb, AddVolumeEntityPacket::new, protocol);

        assertEquals(100L, nk.getId());
        assertNotNull(nk.getData());
        assertEquals("test_volume", nk.getData().getString("name"));
        assertEquals("custom:volume", nk.getIdentifier());
        assertEquals("test_instance", nk.getInstanceName());
        assertEquals("1.20.0", nk.getEngineVersion());
    }

    // ==================== CameraPresetsPacket ====================

    @ParameterizedTest(name = "CameraPresetsPacket v{0}")
    @MethodSource("versionsFrom818")
    void cameraPresetsPacket(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.CameraPresetsPacket();
        cb.getPresets().add(org.cloudburstmc.protocol.bedrock.data.camera.CameraPreset.builder()
                .identifier("minecraft:custom_cam")
                .parentPreset("minecraft:free")
                .pos(Vector3f.from(10.0f, 20.0f, 30.0f))
                .pitch(45.0f)
                .yaw(90.0f)
                .playEffect(org.cloudburstmc.protocol.common.util.OptionalBoolean.of(true))
                .build());

        CameraPresetsPacket nk = crossEncode(cb, CameraPresetsPacket::new, protocol);

        assertEquals(1, nk.getPresets().size());
        var preset = nk.getPresets().get(0);
        assertEquals("minecraft:custom_cam", preset.getIdentifier());
        assertEquals("minecraft:free", preset.getParentPreset());
        assertNotNull(preset.getPos());
        assertEquals(10.0f, preset.getPos().x, 0.001f);
        assertEquals(20.0f, preset.getPos().y, 0.001f);
        assertEquals(30.0f, preset.getPos().z, 0.001f);
        assertEquals(45.0f, preset.getPitch(), 0.001f);
        assertEquals(90.0f, preset.getYaw(), 0.001f);
        assertTrue(preset.getPlayEffect().isPresent());
        assertTrue(preset.getPlayEffect().getAsBoolean());
    }

    // ==================== CameraInstructionPacket ====================

    @ParameterizedTest(name = "CameraInstructionPacket v{0}")
    @MethodSource("versionsFrom630")
    void cameraInstructionPacket(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.CameraInstructionPacket();
        cb.setClear(org.cloudburstmc.protocol.common.util.OptionalBoolean.of(true));

        CameraInstructionPacket nk = crossEncode(cb, CameraInstructionPacket::new, protocol);

        assertTrue(nk.getClear().isPresent());
        assertTrue(nk.getClear().getAsBoolean());
    }

    static Stream<Arguments> versionsFrom827() {
        return filteredVersions(ProtocolInfo.v1_21_100);
    }

    @ParameterizedTest(name = "CameraInstructionPacket FOV v{0}")
    @MethodSource("versionsFrom827")
    void cameraInstructionFov(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.CameraInstructionPacket();
        // non-trivial floats: big-endian reads of LE floats land far outside the 0.001 delta
        cb.setFovInstruction(new org.cloudburstmc.protocol.bedrock.data.camera.CameraFovInstruction(
                85.0f, 0.5f, org.cloudburstmc.protocol.bedrock.data.camera.CameraEase.LINEAR, true));

        CameraInstructionPacket nk = crossEncode(cb, CameraInstructionPacket::new, protocol);

        assertNotNull(nk.getFovInstruction());
        assertEquals(85.0f, nk.getFovInstruction().getFov(), 0.001f);
        assertEquals(0.5f, nk.getFovInstruction().getEaseTime(), 0.001f);
        assertEquals(cn.nukkit.network.protocol.types.camera.CameraEase.LINEAR, nk.getFovInstruction().getEaseType());
        assertTrue(nk.getFovInstruction().isClear());
    }

    static Stream<Arguments> versionsFrom860() {
        return filteredVersions(860);
    }

    @ParameterizedTest(name = "CameraInstructionPacket SPLINE v{0}")
    @MethodSource("versionsFrom860")
    void cameraInstructionSpline(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.CameraInstructionPacket();
        cb.setSplineInstruction(new org.cloudburstmc.protocol.bedrock.data.camera.CameraSplineInstruction(
                2.0f,
                org.cloudburstmc.protocol.bedrock.data.camera.CameraSplineType.CATMULL_ROM,
                java.util.List.of(),
                java.util.List.of(new org.cloudburstmc.protocol.bedrock.data.camera.CameraSplineInstruction.SplineProgressOption(
                        0.5f, 1.0f, org.cloudburstmc.protocol.bedrock.data.camera.CameraEase.SPRING)),
                java.util.List.of(new org.cloudburstmc.protocol.bedrock.data.camera.CameraSplineInstruction.SplineRotationOption(
                        org.cloudburstmc.math.vector.Vector3f.from(10f, 20f, 30f), 0.25f,
                        org.cloudburstmc.protocol.bedrock.data.camera.CameraEase.EASE_IN_QUAD)),
                "main_menu", true));

        CameraInstructionPacket nk = crossEncode(cb, CameraInstructionPacket::new, protocol);

        var spline = nk.getSplineInstruction();
        assertNotNull(spline);
        assertEquals(2.0f, spline.getTotalTime(), 0.001f);
        assertEquals(cn.nukkit.network.protocol.types.camera.CameraSplineType.CATMULL_ROM, spline.getType());
        var progress = spline.getProgressKeyFrames().get(0);
        assertEquals(0.5f, progress.getValue(), 0.001f);
        assertEquals(1.0f, progress.getTime(), 0.001f);
        var rotation = spline.getRotationOption().get(0);
        assertEquals(10.0f, rotation.getKeyFrameValues().getX(), 0.001f);
        assertEquals(0.25f, rotation.getKeyFrameTimes(), 0.001f);
        if (protocol >= ProtocolInfo.v1_26_0) {
            // v924+: easing functions and identifier/json are on the wire in both byte and string eras
            assertEquals(cn.nukkit.network.protocol.types.camera.CameraEase.SPRING, progress.getEasingFunc());
            assertEquals(cn.nukkit.network.protocol.types.camera.CameraEase.EASE_IN_QUAD, rotation.getEase());
            assertEquals("main_menu", spline.getSplineIdentifier());
            assertTrue(spline.isLoadFromJson());
        } else {
            // pre-v924: no easing/identifier on the wire; decode applies LINEAR defaults
            assertEquals(cn.nukkit.network.protocol.types.camera.CameraEase.LINEAR, progress.getEasingFunc());
            assertEquals(cn.nukkit.network.protocol.types.camera.CameraEase.LINEAR, rotation.getEase());
        }
    }

    // ==================== CameraAimAssistActorPriorityPacket ====================

    @ParameterizedTest(name = "CameraAimAssistActorPriorityPacket v{0}")
    @MethodSource("versionsFrom924")
    void cameraAimAssistActorPriorityPacket(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.CameraAimAssistActorPriorityPacket();
        cb.setPriorityData(List.of(
                new org.cloudburstmc.protocol.bedrock.data.camera.AimAssistActorPriorityData(0, 1, 2, 100),
                new org.cloudburstmc.protocol.bedrock.data.camera.AimAssistActorPriorityData(1, 0, 3, 50)
        ));

        CameraAimAssistActorPriorityPacket nk = crossEncode(cb, CameraAimAssistActorPriorityPacket::new, protocol);

        assertEquals(2, nk.priorities.size());
        assertEquals(0, nk.priorities.get(0).getPresetIndex());
        assertEquals(1, nk.priorities.get(0).getCategoryIndex());
        assertEquals(2, nk.priorities.get(0).getActorIndex());
        assertEquals(100, nk.priorities.get(0).getPriorityValue());
        assertEquals(1, nk.priorities.get(1).getPresetIndex());
        assertEquals(50, nk.priorities.get(1).getPriorityValue());
    }

    // ==================== CameraSplinePacket ====================

    @ParameterizedTest(name = "CameraSplinePacket v{0}")
    @MethodSource("versionsFrom924")
    void cameraSplinePacket(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.CameraSplinePacket();
        cb.setSplines(List.of(new org.cloudburstmc.protocol.bedrock.data.camera.CameraSplineDefinition(
                "spline1",
                new org.cloudburstmc.protocol.bedrock.data.camera.CameraSplineInstruction(
                        5.0f,
                        org.cloudburstmc.protocol.bedrock.data.camera.CameraSplineType.CATMULL_ROM,
                        List.of(Vector3f.from(0.0f, 0.0f, 0.0f), Vector3f.from(10.0f, 20.0f, 30.0f)),
                        List.of(new org.cloudburstmc.protocol.bedrock.data.camera.CameraSplineInstruction.SplineProgressOption(
                                0.5f, 1.0f, org.cloudburstmc.protocol.bedrock.data.camera.CameraEase.EASE_IN_OUT_SINE
                        )),
                        List.of(new org.cloudburstmc.protocol.bedrock.data.camera.CameraSplineInstruction.SplineRotationOption(
                                Vector3f.from(45.0f, 90.0f, 0.0f), 2.0f, org.cloudburstmc.protocol.bedrock.data.camera.CameraEase.LINEAR
                        ))
                )
        )));

        CameraSplinePacket nk = crossEncode(cb, CameraSplinePacket::new, protocol);

        assertEquals(1, nk.splines.size());
        var spline = nk.splines.get(0);
        assertEquals("spline1", spline.getName());
        assertEquals(5.0f, spline.getInstruction().getTotalTime(), 0.001f);
        assertEquals(cn.nukkit.network.protocol.types.camera.CameraSplineType.CATMULL_ROM, spline.getInstruction().getType());
        assertEquals(2, spline.getInstruction().getCurve().size());
        assertEquals(10.0f, spline.getInstruction().getCurve().get(1).x, 0.001f);
        assertEquals(1, spline.getInstruction().getProgressKeyFrames().size());
        assertEquals(0.5f, spline.getInstruction().getProgressKeyFrames().get(0).getValue(), 0.001f);
        assertEquals(cn.nukkit.network.protocol.types.camera.CameraEase.EASE_IN_OUT_SINE,
                spline.getInstruction().getProgressKeyFrames().get(0).getEasingFunc());
        assertEquals(1, spline.getInstruction().getRotationOption().size());
        assertEquals(2.0f, spline.getInstruction().getRotationOption().get(0).getKeyFrameTimes(), 0.001f);
    }

    // ==================== VoxelShapesPacket ====================

    @ParameterizedTest(name = "VoxelShapesPacket v{0}")
    @MethodSource("versionsFrom924")
    void voxelShapesPacket(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.VoxelShapesPacket();
        cb.setShapes(List.of(new org.cloudburstmc.protocol.bedrock.data.SerializableVoxelShape(
                new org.cloudburstmc.protocol.bedrock.data.SerializableVoxelShape.SerializableCells(
                        (short) 2, (short) 3, (short) 2, List.of((short) 1, (short) 0, (short) 1)
                ),
                List.of(0.0f, 0.5f, 1.0f),
                List.of(0.0f, 1.0f, 2.0f, 3.0f),
                List.of(0.0f, 0.5f, 1.0f)
        )));
        cb.setNameMap(java.util.Map.of("minecraft:stone", 1, "minecraft:dirt", 2));

        VoxelShapesPacket nk = crossEncode(cb, VoxelShapesPacket::new, protocol);

        assertEquals(1, nk.shapes.size());
        var shape = nk.shapes.get(0);
        assertEquals(2, shape.getCells().getXSize());
        assertEquals(3, shape.getCells().getYSize());
        assertEquals(2, shape.getCells().getZSize());
        assertEquals(3, shape.getCells().getStorage().size());
        assertEquals(3, shape.getXCoordinates().size());
        assertEquals(4, shape.getYCoordinates().size());
        assertEquals(3, shape.getZCoordinates().size());
        assertEquals(2, nk.nameMap.size());
        assertEquals(1, nk.nameMap.get("minecraft:stone"));
        assertEquals(2, nk.nameMap.get("minecraft:dirt"));
    }

    // ==================== ScriptMessagePacket ====================

    @ParameterizedTest(name = "ScriptMessagePacket v{0}")
    @MethodSource("versionsFrom486")
    void scriptMessage(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ScriptMessagePacket();
        cb.setChannel("test:channel");
        cb.setMessage("{\"value\":42}");

        ScriptMessagePacket nk = crossEncode(cb, ScriptMessagePacket::new, protocol);

        assertEquals("test:channel", nk.channel);
        assertEquals("{\"value\":42}", nk.message);
        assertEquals(nk.getCount(), nk.getOffset(), "ScriptMessagePacket decode should consume the full payload");
    }

    // ==================== ServerStoreInfoPacket ====================

    static Stream<Arguments> versionsFrom975() {
        return filteredVersions(ProtocolInfo.v1_26_20);
    }

    @ParameterizedTest(name = "ServerStoreInfoPacket v{0}")
    @MethodSource("versionsFrom975")
    void serverStoreInfo(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ServerStoreInfoPacket();
        cb.setStore(new org.cloudburstmc.protocol.bedrock.data.ClientStoreEntrypointConfiguration("store-1", "Test Shop"));

        ServerStoreInfoPacket nk = crossEncode(cb, ServerStoreInfoPacket::new, protocol);

        assertNotNull(nk.store);
        assertEquals("store-1", nk.store.getStoreId());
        assertEquals("Test Shop", nk.store.getStoreName());
        assertEquals(nk.getCount(), nk.getOffset(), "ServerStoreInfoPacket decode should consume the full payload");
    }

    // ==================== ServerPresenceInfoPacket ====================

    @ParameterizedTest(name = "ServerPresenceInfoPacket v{0}")
    @MethodSource("versionsFrom975")
    void serverPresenceInfo(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ServerPresenceInfoPacket();
        cb.setPresenceConfiguration(new org.cloudburstmc.protocol.bedrock.data.PresenceConfiguration(
                "exp-name", "world-name", "rich-1"));

        ServerPresenceInfoPacket nk = crossEncode(cb, ServerPresenceInfoPacket::new, protocol);

        assertNotNull(nk.presenceConfiguration);
        if (protocol >= ProtocolInfo.v1_26_40) {
            // v2168 起线上仅剩 optional richPresenceId / only an optional richPresenceId remains on the wire since v2168
            assertNull(nk.presenceConfiguration.getExperienceName());
            assertNull(nk.presenceConfiguration.getWorldName());
            assertEquals("rich-1", nk.presenceConfiguration.getRichPresenceId());
        } else {
            assertEquals("exp-name", nk.presenceConfiguration.getExperienceName());
            assertEquals("world-name", nk.presenceConfiguration.getWorldName());
            if (protocol >= ProtocolInfo.v1_26_30) {
                assertEquals("rich-1", nk.presenceConfiguration.getRichPresenceId());
            } else {
                assertNull(nk.presenceConfiguration.getRichPresenceId());
            }
        }
        assertEquals(nk.getCount(), nk.getOffset(), "ServerPresenceInfoPacket decode should consume the full payload");
    }

    // ==================== SendPartyDestinationCookiePacket ====================

    static Stream<Arguments> versionsFrom1001() {
        return filteredVersions(ProtocolInfo.v1_26_30);
    }

    @ParameterizedTest(name = "SendPartyDestinationCookiePacket v{0}")
    @MethodSource("versionsFrom1001")
    void sendPartyDestinationCookie(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.SendPartyDestinationCookiePacket();
        cb.setCookie("cookie-data");
        cb.setIntent(org.cloudburstmc.protocol.bedrock.packet.SendPartyDestinationCookiePacket.Intent.OPT_IN);
        cb.setDestinationName("my-destination");

        SendPartyDestinationCookiePacket nk = crossEncode(cb, SendPartyDestinationCookiePacket::new, protocol);

        assertEquals("cookie-data", nk.cookie);
        assertEquals(SendPartyDestinationCookiePacket.Intent.OPT_IN, nk.intent);
        assertEquals("my-destination", nk.destinationName);
        assertEquals(nk.getCount(), nk.getOffset(), "SendPartyDestinationCookiePacket decode should consume the full payload");
    }

    // ==================== ClientboundUpdateSoundDataPacket ====================

    @ParameterizedTest(name = "ClientboundUpdateSoundDataPacket v{0}")
    @MethodSource("versionsFrom1001")
    void clientboundUpdateSoundData(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ClientboundUpdateSoundDataPacket();
        cb.setServerSoundHandle(123456789L);
        if (protocol >= ProtocolInfo.v1_26_60) {
            cb.setEvent(new org.cloudburstmc.protocol.bedrock.data.sound.SetVolumeSoundData(0.8f));
        } else if (protocol >= ProtocolInfo.v1_26_40) {
            cb.setVolume(new org.cloudburstmc.protocol.bedrock.data.sound.SetVolumeSoundData(0.8f));
            cb.setPitch(new org.cloudburstmc.protocol.bedrock.data.sound.SetPitchSoundData(1.25f));
            cb.setFade(new org.cloudburstmc.protocol.bedrock.data.sound.FadeSoundData(0.5f, 2.0f));
            cb.setSeekTo(new org.cloudburstmc.protocol.bedrock.data.sound.SeekToSoundData(3.5f));
            cb.setStop(new org.cloudburstmc.protocol.bedrock.data.sound.StopSoundData());
            cb.setPause(new org.cloudburstmc.protocol.bedrock.data.sound.PauseSoundData());
            cb.setResume(new org.cloudburstmc.protocol.bedrock.data.sound.ResumeSoundData());
        }

        ClientboundUpdateSoundDataPacket nk = crossEncode(cb, ClientboundUpdateSoundDataPacket::new, protocol);

        assertEquals(123456789L, nk.serverSoundHandle);
        if (protocol >= ProtocolInfo.v1_26_60) {
            assertEquals(0.8f, nk.volume, 1e-4f);
            assertFalse(nk.stop);
            assertFalse(nk.pause);
            assertFalse(nk.resume);
        } else if (protocol >= ProtocolInfo.v1_26_40) {
            assertTrue(nk.stop);
            assertEquals(0.8f, nk.volume, 1e-4f);
            assertEquals(1.25f, nk.pitch, 1e-4f);
            assertEquals(0.5f, nk.fadeTargetVolume, 1e-4f);
            assertEquals(2.0f, nk.fadeDuration, 1e-4f);
            assertEquals(3.5f, nk.seekToSeconds, 1e-4f);
            assertTrue(nk.pause);
            assertTrue(nk.resume);
        } else {
            // CB v1001 serializer 固定写 "stop" / the CB v1001 serializer always writes "stop"
            assertEquals("stop", nk.type);
        }
        assertEquals(nk.getCount(), nk.getOffset(), "ClientboundUpdateSoundDataPacket decode should consume the full payload");
    }

    // ==================== ItemStackRequestPacket v2168 action payloads ====================

    static Stream<Arguments> versionsAt2168() {
        return Stream.of(Arguments.of(ProtocolInfo.v1_26_40));
    }

    /**
     * 覆盖 v2168 专属的动作载荷变化：slot stackNetworkId、MINE_BLOCK stackNetworkId、
     * 砂轮 recipeNetworkId 均改为 LInt。
     * <p>
     * Covers v2168-specific action payload changes: slot stackNetworkId, MINE_BLOCK
     * stackNetworkId and grindstone recipeNetworkId all became LInt.
     */
    @ParameterizedTest(name = "ItemStackRequestPacket v{0} v2168 action payloads")
    @MethodSource("versionsAt2168")
    void itemStackRequestV2168ActionPayloads(int protocol) {
        var hotbar = new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequestSlotData(
                org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType.HOTBAR, 2, 777,
                new org.cloudburstmc.protocol.bedrock.data.inventory.FullContainerName(
                        org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType.HOTBAR, null));
        var inventory = new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequestSlotData(
                org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType.INVENTORY, 9, 888,
                new org.cloudburstmc.protocol.bedrock.data.inventory.FullContainerName(
                        org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType.INVENTORY, 5));

        var cb = new org.cloudburstmc.protocol.bedrock.packet.ItemStackRequestPacket();
        cb.getRequests().add(new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequest(
                64,
                new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction[]{
                        new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.TakeAction(3, hotbar, inventory),
                        new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.MineBlockAction(4, 55, 999123),
                        new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CraftGrindstoneAction(77, 1, 12),
                        new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CraftLoomAction("minecraft:cre_pattern", 2),
                        new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.BeaconPaymentAction(1, 10)
                },
                new String[0]
        ));

        ItemStackRequestPacket nk = crossEncode(cb, ItemStackRequestPacket::new, protocol);

        assertEquals(1, nk.getRequests().size());
        var request = nk.getRequests().get(0);
        assertEquals(64, request.getRequestId());
        assertEquals(5, request.getActions().length);

        var take = assertInstanceOf(cn.nukkit.network.protocol.types.inventory.itemstack.request.action.TakeAction.class,
                request.getActions()[0]);
        assertEquals(3, take.getCount());
        assertEquals(cn.nukkit.network.protocol.types.inventory.ContainerSlotType.HOTBAR, take.getSource().getContainer());
        assertEquals(2, take.getSource().getSlot());
        assertEquals(777, take.getSource().getStackNetworkId());
        assertEquals(cn.nukkit.network.protocol.types.inventory.ContainerSlotType.INVENTORY, take.getDestination().getContainer());
        assertEquals(9, take.getDestination().getSlot());
        assertEquals(888, take.getDestination().getStackNetworkId());
        assertEquals(Integer.valueOf(5), take.getDestination().getDynamicId());

        var mine = assertInstanceOf(cn.nukkit.network.protocol.types.inventory.itemstack.request.action.MineBlockAction.class,
                request.getActions()[1]);
        assertEquals(4, mine.getHotbarSlot());
        assertEquals(55, mine.getPredictedDurability());
        assertEquals(999123, mine.getStackNetworkId());

        var grindstone = assertInstanceOf(cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CraftGrindstoneAction.class,
                request.getActions()[2]);
        assertEquals(77, grindstone.getRecipeNetworkId());
        assertEquals(1, grindstone.getNumberOfRequestedCrafts());
        assertEquals(12, grindstone.getRepairCost());

        var loom = assertInstanceOf(cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CraftLoomAction.class,
                request.getActions()[3]);
        assertEquals("minecraft:cre_pattern", loom.getPatternId());
        assertEquals(2, loom.getTimesCrafted());

        var beacon = assertInstanceOf(cn.nukkit.network.protocol.types.inventory.itemstack.request.action.BeaconPaymentAction.class,
                request.getActions()[4]);
        assertEquals(1, beacon.getPrimaryEffect());
        assertEquals(10, beacon.getSecondaryEffect());

        assertEquals(nk.getCount(), nk.getOffset(), "ItemStackRequestPacket decode should consume the full payload");
    }

    /**
     * v2168 CRAFT_RECIPE_AUTO ingredients 采用新格式（对应 cb readIngredient2）：
     * VarUInt type + 重复 type byte + 分支主体 + unsignedShortLE count。
     * 覆盖 DEFAULT ingredient（含 identifier + aux）和 INVALID ingredient 的解码。
     * <p>
     * v2168 CRAFT_RECIPE_AUTO ingredients use the new shape (mirrors cb readIngredient2):
     * VarUInt type + duplicate type byte + per-type body + unsignedShortLE count.
     * Covers DEFAULT ingredient (identifier + aux) and INVALID ingredient decoding.
     */
    @ParameterizedTest(name = "ItemStackRequestPacket v{0} v2168 AutoCraft ingredients")
    @MethodSource("versionsAt2168")
    void itemStackRequestV2168AutoCraftIngredients(int protocol) {
        var stickDef = new org.cloudburstmc.protocol.bedrock.data.definitions.SimpleItemDefinition("minecraft:stick", 320, false);
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ItemStackRequestPacket();
        cb.getRequests().add(new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequest(
                200,
                new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction[]{
                        new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.AutoCraftRecipeAction(
                                100, // recipeNetworkId
                                2,   // numberOfRequestedCrafts
                                java.util.List.of(
                                        new org.cloudburstmc.protocol.bedrock.data.inventory.descriptor.ItemDescriptorWithCount(
                                                new org.cloudburstmc.protocol.bedrock.data.inventory.descriptor.DefaultDescriptor(
                                                        stickDef, 0, "minecraft:stick"),
                                                5 // count
                                        ),
                                        new org.cloudburstmc.protocol.bedrock.data.inventory.descriptor.ItemDescriptorWithCount(
                                                org.cloudburstmc.protocol.bedrock.data.inventory.descriptor.InvalidDescriptor.INSTANCE,
                                                0
                                        )
                                ),
                                2    // timesCrafted
                        )
                },
                new String[0]
        ));

        ItemStackRequestPacket nk = crossEncode(cb, ItemStackRequestPacket::new, protocol);

        assertEquals(1, nk.getRequests().size());
        var request = nk.getRequests().get(0);
        assertEquals(200, request.getRequestId());
        assertEquals(1, request.getActions().length);
        var auto = assertInstanceOf(cn.nukkit.network.protocol.types.inventory.itemstack.request.action.AutoCraftRecipeAction.class,
                request.getActions()[0]);
        assertEquals(100, auto.getRecipeNetworkId());
        assertEquals(2, auto.getNumberOfRequestedCrafts());
        assertEquals(2, auto.getIngredients().size());

        // DEFAULT ingredient: 解析为 minecraft:stick, aux=0, count=5
        var ing0 = auto.getIngredients().get(0);
        assertEquals(5, ing0.getCount());
        assertInstanceOf(cn.nukkit.network.protocol.types.inventory.descriptor.DefaultDescriptor.class, ing0.getDescriptor());
        var def0 = (cn.nukkit.network.protocol.types.inventory.descriptor.DefaultDescriptor) ing0.getDescriptor();
        assertEquals(cn.nukkit.item.Item.fromString("minecraft:stick").getId(), def0.getItemId());
        assertEquals(0, def0.getAuxValue());

        // INVALID ingredient: count=0
        var ing1 = auto.getIngredients().get(1);
        assertEquals(0, ing1.getCount());
        assertInstanceOf(cn.nukkit.network.protocol.types.inventory.descriptor.InvalidDescriptor.class, ing1.getDescriptor());

        assertEquals(nk.getCount(), nk.getOffset(), "ItemStackRequestPacket decode should consume the full payload");
    }

    @Test
    void itemStackRequestV2168AutoCraftUnknownAndMalformedIngredientIdentifiersFallBackToAir() {
        ItemStackRequestPacket packet = decodeRawItemStackRequestPacket(ProtocolInfo.v1_26_40, stream -> {
            stream.putUnsignedVarInt(1);   // requests
            stream.putVarInt(201);          // requestId
            stream.putUnsignedVarInt(1);   // actions
            stream.putUnsignedVarInt(11);  // CRAFT_RECIPE_AUTO
            stream.putByte((byte) 13);      // duplicate type byte
            stream.putUnsignedVarInt(100); // recipeNetworkId
            stream.putByte((byte) 1);       // repetitions
            stream.putUnsignedVarInt(2);   // ingredients
            stream.putUnsignedVarInt(1);   // DEFAULT descriptor
            stream.putByte((byte) 1);       // duplicate descriptor type
            stream.putString("minecraft:unknown_identifier");
            stream.putVarInt(0);            // aux
            stream.putLShort(1);            // count
            stream.putUnsignedVarInt(1);   // DEFAULT descriptor
            stream.putByte((byte) 1);       // duplicate descriptor type
            stream.putString("minecraft:stick:32768"); // metadata does not fit in a short
            stream.putVarInt(0);            // aux
            stream.putLShort(1);            // count
            stream.putUnsignedVarInt(0);   // filter strings
            stream.putLInt(-1);             // no text processing origin
        });

        var request = packet.getRequests().get(0);
        var auto = assertInstanceOf(cn.nukkit.network.protocol.types.inventory.itemstack.request.action.AutoCraftRecipeAction.class,
                request.getActions()[0]);
        assertEquals(2, auto.getIngredients().size());
        var unknownDescriptor = assertInstanceOf(cn.nukkit.network.protocol.types.inventory.descriptor.DefaultDescriptor.class,
                auto.getIngredients().get(0).getDescriptor());
        assertEquals(cn.nukkit.item.Item.AIR, unknownDescriptor.getItemId());
        var malformedDescriptor = assertInstanceOf(cn.nukkit.network.protocol.types.inventory.descriptor.DefaultDescriptor.class,
                auto.getIngredients().get(1).getDescriptor());
        assertEquals(cn.nukkit.item.Item.AIR, malformedDescriptor.getItemId());
        assertEquals(packet.getCount(), packet.getOffset(), "ItemStackRequestPacket decode should consume the full payload");
    }

    private ItemStackRequestPacket decodeRawItemStackRequestPacket(int protocol, Consumer<BinaryStream> packetBodyWriter) {
        var packet = new ItemStackRequestPacket();
        packet.protocol = protocol;
        packet.gameVersion = GameVersion.byProtocol(protocol, false);

        var stream = new BinaryStream();
        stream.putUnsignedVarInt(packet.packetId());
        packetBodyWriter.accept(stream);

        packet.setBuffer(stream.getBuffer());
        packet.getUnsignedVarInt();
        packet.decode();
        assertEquals(packet.getCount(), packet.getOffset(), "ItemStackRequestPacket decode should consume the full payload");
        return packet;
    }

    private void writeStackRequestSlotData(BinaryStream stream, GameVersion gameVersion,
                                           cn.nukkit.network.protocol.types.inventory.ContainerSlotType container,
                                           Integer dynamicId, int slot, int stackNetworkId) {
        int protocol = gameVersion.getProtocol();
        stream.putByte((byte) container.getId(gameVersion));
        if (protocol >= ProtocolInfo.v1_21_30) {
            stream.putBoolean(dynamicId != null);
            if (dynamicId != null) {
                stream.putLInt(dynamicId);
            }
        } else if (protocol >= ProtocolInfo.v1_21_20) {
            stream.putLInt(dynamicId == null ? 0 : dynamicId);
        }
        stream.putByte((byte) slot);
        stream.putVarInt(stackNetworkId);
    }

    private static int craftResultsDeprecatedActionId(int protocol) {
        if (protocol >= ProtocolInfo.v1_18_10_26) {
            return cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ItemStackRequestActionType
                    .CRAFT_RESULTS_DEPRECATED.getId();
        }
        if (protocol >= ProtocolInfo.v1_17_40) {
            return 17;
        }
        if (protocol >= ProtocolInfo.v1_16_210) {
            return 15;
        }
        if (protocol >= ProtocolInfo.v1_16_200) {
            return 14;
        }
        return 13;
    }

    private static void writeItemInstanceV2168(BinaryStream stream, String identifier, int count, int damage, int blockRuntimeId) {
        BinaryStream userData = new BinaryStream();
        userData.putLShort(0);
        userData.putLInt(0);
        userData.putLInt(0);

        stream.putUnsignedVarInt(1); // descriptor type DEFAULT
        stream.putByte((byte) 1);    // duplicate type byte
        stream.putString(identifier);
        stream.putVarInt(damage);
        stream.putLShort(count);
        stream.putUnsignedVarInt(blockRuntimeId);
        stream.putByteArray(userData.getBuffer());
    }

    private static void writeItemInstance(BinaryStream stream, int runtimeId, int count, int damage, int blockRuntimeId) {
        BinaryStream userData = new BinaryStream();
        userData.putLShort(0);
        userData.putLInt(0);
        userData.putLInt(0);

        stream.putVarInt(runtimeId);
        stream.putLShort(count);
        stream.putUnsignedVarInt(damage);
        stream.putVarInt(blockRuntimeId);
        stream.putByteArray(userData.getBuffer());
    }

    private static <T> T readField(Object instance, String fieldName, Class<T> type) {
        try {
            var field = instance.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            return type.cast(field.get(instance));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Failed to read field " + fieldName, e);
        }
    }

    private static String fakeJwt(String payloadJson) {
        return encodeBase64("{}") + "." + encodeBase64(payloadJson) + ".signature";
    }

    private static String encodeBase64(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    // ==================== v944 Packets ====================

    static Stream<Arguments> versionsFrom944() {
        return filteredVersions(ProtocolInfo.v1_26_10);
    }

    // ==================== PartyChangedPacket ====================

    @ParameterizedTest(name = "PartyChangedPacket decode v{0}")
    @MethodSource("versionsFrom944")
    void partyChangedDecode(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.PartyChangedPacket();
        cb.setParty(new org.cloudburstmc.protocol.bedrock.packet.PartyChangedPacket.PartyInfo("test-party-456", false));

        PartyChangedPacket nk = crossEncode(cb, PartyChangedPacket::new, protocol);

        assertEquals("test-party-456", nk.partyId);
    }

    // ==================== ServerboundDataDrivenScreenClosedPacket ====================

    @ParameterizedTest(name = "ServerboundDataDrivenScreenClosedPacket decode v{0}")
    @MethodSource("versionsFrom944")
    void serverboundDataDrivenScreenClosedDecode(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ServerboundDataDrivenScreenClosedPacket();
        cb.setFormId(99);
        cb.setCloseReason(org.cloudburstmc.protocol.bedrock.packet.ServerboundDataDrivenScreenClosedPacket.CloseReason.CLIENT_CANCELED);

        ServerboundDataDrivenScreenClosedPacket nk = crossEncode(cb, ServerboundDataDrivenScreenClosedPacket::new, protocol);

        assertEquals(99, nk.formId);
        assertEquals(cn.nukkit.network.protocol.ServerboundDataDrivenScreenClosedPacket.CloseReason.CLIENT_CANCELED, nk.closeReason);
    }

    @ParameterizedTest(name = "ServerboundDataDrivenScreenClosedPacket INVALID_FORM decode v{0}")
    @MethodSource("versionsFrom944")
    void serverboundDataDrivenScreenClosedInvalidFormDecode(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ServerboundDataDrivenScreenClosedPacket();
        cb.setFormId(50);
        cb.setCloseReason(org.cloudburstmc.protocol.bedrock.packet.ServerboundDataDrivenScreenClosedPacket.CloseReason.INVALID_FORM);

        ServerboundDataDrivenScreenClosedPacket nk = crossEncode(cb, ServerboundDataDrivenScreenClosedPacket::new, protocol);

        assertEquals(50, nk.formId);
        assertEquals(cn.nukkit.network.protocol.ServerboundDataDrivenScreenClosedPacket.CloseReason.INVALID_FORM, nk.closeReason);
    }

    // ==================== LocatorBarPacket ====================

    @ParameterizedTest(name = "LocatorBarPacket decode v{0}")
    @MethodSource("versionsFrom944")
    void locatorBarDecode(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.LocatorBarPacket();

        var cbWaypoint = new org.cloudburstmc.protocol.bedrock.data.LocatorBarWaypoint();
        cbWaypoint.setUpdateFlag(2);
        cbWaypoint.setVisible(true);
        cbWaypoint.setWorldPosition(new org.cloudburstmc.protocol.bedrock.data.LocatorBarWaypoint.WorldPosition(
                org.cloudburstmc.math.vector.Vector3f.from(50.0f, 32.0f, 100.0f), 1));
        cbWaypoint.setTextureId(10);
        cbWaypoint.setColor(java.awt.Color.BLUE);
        cbWaypoint.setClientPositionAuthority(true);
        cbWaypoint.setEntityUniqueId(12345L);

        var payload = new org.cloudburstmc.protocol.bedrock.packet.LocatorBarPacket.Payload(
                org.cloudburstmc.protocol.bedrock.packet.LocatorBarPacket.Action.UPDATE,
                UUID.fromString("87654321-4321-4321-4321-cba987654321"),
                cbWaypoint);

        cb.getWaypoints().add(payload);

        LocatorBarPacket nk = crossEncode(cb, LocatorBarPacket::new, protocol);

        assertEquals(1, nk.waypoints.size());
        var nkPayload = nk.waypoints.get(0);
        assertEquals(cn.nukkit.network.protocol.LocatorBarPacket.Action.UPDATE, nkPayload.actionFlag);
        assertEquals(UUID.fromString("87654321-4321-4321-4321-cba987654321"), nkPayload.groupHandle);
        assertEquals(2, nkPayload.waypoint.updateFlag);
        assertTrue(nkPayload.waypoint.visible);
        assertEquals(50.0f, nkPayload.waypoint.worldPosition.position.getX(), 0.001f);
        assertEquals(32.0f, nkPayload.waypoint.worldPosition.position.getY(), 0.001f);
        assertEquals(100.0f, nkPayload.waypoint.worldPosition.position.getZ(), 0.001f);
        assertEquals(1, nkPayload.waypoint.worldPosition.dimension);
        if (protocol < ProtocolInfo.v1_26_20) {
            assertEquals(10, nkPayload.waypoint.textureId);
        } else {
            assertNull(nkPayload.waypoint.textureId);
        }
        assertEquals(java.awt.Color.BLUE.getRGB(), nkPayload.waypoint.color.getRGB());
        assertTrue(nkPayload.waypoint.clientPositionAuthority);
        assertEquals(12345L, (long) nkPayload.waypoint.entityUniqueId);
    }

    // ==================== SyncWorldClocksPacket ====================

    @ParameterizedTest(name = "SyncWorldClocksPacket SyncState decode v{0}")
    @MethodSource("versionsFrom944")
    void syncWorldClocksSyncStateDecode(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.SyncWorldClocksPacket();

        var clockData = new java.util.ArrayList<org.cloudburstmc.protocol.bedrock.data.clock.SyncWorldClockStateData>();
        clockData.add(new org.cloudburstmc.protocol.bedrock.data.clock.SyncWorldClockStateData(1, 6000, false));
        clockData.add(new org.cloudburstmc.protocol.bedrock.data.clock.SyncWorldClockStateData(2, 12000, true));

        cb.setData(new org.cloudburstmc.protocol.bedrock.data.clock.SyncStateData(clockData));

        SyncWorldClocksPacket nk = crossEncode(cb, SyncWorldClocksPacket::new, protocol);

        assertNotNull(nk.data);
        assertTrue(nk.data instanceof cn.nukkit.network.protocol.types.clock.SyncStateData);
        var syncData = (cn.nukkit.network.protocol.types.clock.SyncStateData) nk.data;
        assertEquals(2, syncData.clockData.size());
        assertEquals(1, syncData.clockData.get(0).clockId);
        assertEquals(6000, syncData.clockData.get(0).time);
        assertFalse(syncData.clockData.get(0).paused);
        assertEquals(2, syncData.clockData.get(1).clockId);
        assertEquals(12000, syncData.clockData.get(1).time);
        assertTrue(syncData.clockData.get(1).paused);
    }

    // ==================== ClientboundAttributeLayerSyncPacket ====================

    @ParameterizedTest(name = "ClientboundAttributeLayerSyncPacket RemoveEnvAttrs decode v{0}")
    @MethodSource("versionsFrom944")
    void clientboundAttributeLayerSyncRemoveEnvAttrsDecode(int protocol) {
        var cb = new org.cloudburstmc.protocol.bedrock.packet.ClientboundAttributeLayerSyncPacket();

        cb.setData(new org.cloudburstmc.protocol.bedrock.data.attributelayer.RemoveEnvironmentAttributesData(
                "my_layer",
                0,
                List.of("attr_a", "attr_b")
        ));

        ClientboundAttributeLayerSyncPacket nk = crossEncode(cb, ClientboundAttributeLayerSyncPacket::new, protocol);

        assertNotNull(nk.data);
        assertTrue(nk.data instanceof cn.nukkit.network.protocol.types.attributelayer.RemoveEnvironmentAttributesData);
        var removeData = (cn.nukkit.network.protocol.types.attributelayer.RemoveEnvironmentAttributesData) nk.data;
        assertEquals("my_layer", removeData.layerName);
        assertEquals(0, removeData.dimension);
        assertEquals(2, removeData.attributes.size());
        assertEquals("attr_a", removeData.attributes.get(0));
        assertEquals("attr_b", removeData.attributes.get(1));
    }

}
