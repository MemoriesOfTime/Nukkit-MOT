package cn.nukkit.network.protocol.regression.encode;

import cn.nukkit.MockServer;
import cn.nukkit.entity.Attribute;
import cn.nukkit.level.GameRules;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.Vector2f;
import cn.nukkit.math.Vector3f;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.*;
import cn.nukkit.network.protocol.mapping.LevelSoundEventMap;
import cn.nukkit.network.protocol.regression.AbstractPacketRegressionTest;
import cn.nukkit.network.protocol.types.*;
import cn.nukkit.network.protocol.types.camera.CameraFadeInstruction;
import cn.nukkit.network.protocol.types.camera.CameraFovInstruction;
import cn.nukkit.network.protocol.types.camera.CameraPreset;
import cn.nukkit.network.protocol.types.camera.CameraSplineInstruction;
import org.cloudburstmc.protocol.bedrock.data.SoundEvent;
import org.cloudburstmc.protocol.common.util.OptionalBoolean;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.awt.*;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Cross-decode regression tests for packets with complex version branching or initialization requirements.
 */
public class ComplexPacketRegressionTest extends AbstractPacketRegressionTest {

    @BeforeAll
    static void setUp() {
        MockServer.init();
        Attribute.init();
    }

    // --- Version Sources ---

    static Stream<Arguments> versionsFrom332() {
        return filteredVersions(332);
    }

    static Stream<Arguments> versionsPre332() {
        // SpawnParticleEffectPacket first registered in CB Protocol v313
        return filteredVersionsRange(313, 332);
    }

    static Stream<Arguments> versionsFrom662to748() {
        return filteredVersionsRange(ProtocolInfo.v1_20_70, ProtocolInfo.v1_21_40);
    }

    static Stream<Arguments> versionsFrom748to898() {
        return filteredVersionsRange(ProtocolInfo.v1_21_40, ProtocolInfo.v1_21_130_28);
    }

    static Stream<Arguments> versionsFrom898() {
        return filteredVersions(ProtocolInfo.v1_21_130_28);
    }

    static Stream<Arguments> versionsFrom924() {
        return filteredVersions(ProtocolInfo.v1_26_0);
    }

    static Stream<Arguments> versionsPre662() {
        return filteredVersionsRange(291, ProtocolInfo.v1_20_70);
    }

    static Stream<Arguments> versionsPre898() {
        return filteredVersionsRange(291, ProtocolInfo.v1_21_130_28);
    }

    static Stream<Arguments> versionsFrom786() {
        return filteredVersions(ProtocolInfo.v1_21_70);
    }

    static Stream<Arguments> versionsPre786ForLSE() {
        // LevelSoundEventPacket exists from v332 but entityUniqueId not until v786
        return filteredVersionsRange(332, ProtocolInfo.v1_21_70);
    }

    static Stream<Arguments> versionsFrom407To503() {
        return filteredVersionsRange(ProtocolInfo.v1_16_0, ProtocolInfo.v1_18_30);
    }

    // ==================== MobEffectPacket ====================

    @ParameterizedTest(name = "Infinite effect duration v{0}")
    @MethodSource("versionsFrom332")
    void infiniteEffectDuration(int protocolVersion) {
        var packet = new MobEffectPacket();
        packet.protocol = protocolVersion;
        packet.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        packet.eventId = MobEffectPacket.EVENT_ADD;
        packet.effectId = cn.nukkit.potion.Effect.NIGHT_VISION;
        packet.duration = -1;
        packet.encode();

        var decoded = crossDecode(packet, org.cloudburstmc.protocol.bedrock.packet.MobEffectPacket.class);
        assertEquals(protocolVersion < ProtocolInfo.v1_21_40 ? Integer.MAX_VALUE : -1, decoded.getDuration());
        assertEquals(-1, packet.duration);
    }

    @ParameterizedTest(name = "MobEffectPacket v{0} (<662)")
    @MethodSource("versionsPre662")
    void testMobEffectPacketPre662(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.MobEffectPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.eid = 42;
        nukkitPacket.eventId = cn.nukkit.network.protocol.MobEffectPacket.EVENT_ADD;
        nukkitPacket.effectId = 1; // Speed
        nukkitPacket.amplifier = 0;
        nukkitPacket.particles = true;
        nukkitPacket.duration = 600;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.MobEffectPacket.class);

        assertEquals(42, cbPacket.getRuntimeEntityId());
        assertEquals(1, cbPacket.getEvent().ordinal());
        assertEquals(1, cbPacket.getEffectId());
        assertEquals(0, cbPacket.getAmplifier());
        assertTrue(cbPacket.isParticles());
        assertEquals(600, cbPacket.getDuration());
    }

    @ParameterizedTest(name = "MobEffectPacket v{0} (662-748, LLong tick)")
    @MethodSource("versionsFrom662to748")
    void testMobEffectPacketLLongTick(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.MobEffectPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.eid = 42;
        nukkitPacket.eventId = cn.nukkit.network.protocol.MobEffectPacket.EVENT_ADD;
        nukkitPacket.effectId = 1;
        nukkitPacket.amplifier = 0;
        nukkitPacket.particles = true;
        nukkitPacket.duration = 600;
        nukkitPacket.tick = 1000L;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.MobEffectPacket.class);

        assertEquals(42, cbPacket.getRuntimeEntityId());
        assertEquals(1, cbPacket.getEffectId());
        assertEquals(600, cbPacket.getDuration());
        assertEquals(1000L, cbPacket.getTick());
    }

    @ParameterizedTest(name = "MobEffectPacket v{0} (748-898, VarLong tick)")
    @MethodSource("versionsFrom748to898")
    void testMobEffectPacketVarLongTick(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.MobEffectPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.eid = 42;
        nukkitPacket.eventId = cn.nukkit.network.protocol.MobEffectPacket.EVENT_ADD;
        nukkitPacket.effectId = 1;
        nukkitPacket.amplifier = 0;
        nukkitPacket.particles = true;
        nukkitPacket.duration = 600;
        nukkitPacket.tick = 1000L;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.MobEffectPacket.class);

        assertEquals(42, cbPacket.getRuntimeEntityId());
        assertEquals(1, cbPacket.getEffectId());
        assertEquals(600, cbPacket.getDuration());
        assertEquals(1000L, cbPacket.getTick());
    }

    @ParameterizedTest(name = "MobEffectPacket v{0} (>=898, + ambient)")
    @MethodSource("versionsFrom898")
    void testMobEffectPacketWithAmbient(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.MobEffectPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.eid = 42;
        nukkitPacket.eventId = cn.nukkit.network.protocol.MobEffectPacket.EVENT_ADD;
        nukkitPacket.effectId = 1;
        nukkitPacket.amplifier = 0;
        nukkitPacket.particles = true;
        nukkitPacket.duration = 600;
        nukkitPacket.tick = 1000L;
        nukkitPacket.ambient = false;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.MobEffectPacket.class);

        assertEquals(42, cbPacket.getRuntimeEntityId());
        assertEquals(1, cbPacket.getEffectId());
        assertEquals(600, cbPacket.getDuration());
    }

    // ==================== AnimatePacket ====================

    @ParameterizedTest(name = "AnimatePacket v{0} (<898, VarInt action)")
    @MethodSource("versionsPre898")
    void testAnimatePacketPreV898(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.AnimatePacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.action = cn.nukkit.network.protocol.AnimatePacket.Action.SWING_ARM;
        nukkitPacket.eid = 42;
        if (protocolVersion >= ProtocolInfo.v1_21_120) {
            nukkitPacket.data = 0.0f;
        }
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.AnimatePacket.class);

        assertEquals(1, cbPacket.getAction().ordinal());
        assertEquals(42, cbPacket.getRuntimeEntityId());
    }

    @ParameterizedTest(name = "AnimatePacket v{0} (>=898, Byte action)")
    @MethodSource("versionsFrom898")
    void testAnimatePacketFromV898(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.AnimatePacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.action = cn.nukkit.network.protocol.AnimatePacket.Action.SWING_ARM;
        nukkitPacket.eid = 42;
        nukkitPacket.data = 0.0f;
        nukkitPacket.swingSource = cn.nukkit.network.protocol.AnimatePacket.SwingSource.NONE;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.AnimatePacket.class);

        assertEquals(1, cbPacket.getAction().ordinal());
        assertEquals(42, cbPacket.getRuntimeEntityId());
    }

    // ==================== UpdateAttributesPacket ====================

    @ParameterizedTest(name = "UpdateAttributesPacket v{0}")
    @MethodSource("allVersions")
    void testUpdateAttributesPacket(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.UpdateAttributesPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.entityId = 42;
        nukkitPacket.entries = new Attribute[]{
                Attribute.getAttribute(Attribute.MAX_HEALTH).setValue(20.0f)
        };
        if (protocolVersion >= ProtocolInfo.v1_16_100) {
            nukkitPacket.frame = 100;
        }
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.UpdateAttributesPacket.class);

        assertEquals(42, cbPacket.getRuntimeEntityId());
        assertFalse(cbPacket.getAttributes().isEmpty());
        var attr = cbPacket.getAttributes().get(0);
        assertEquals("minecraft:health", attr.getName());
        assertEquals(20.0f, attr.getValue(), 0.001f);
    }

    // ==================== LevelSoundEventPacket ====================

    @ParameterizedTest(name = "LevelSoundEventPacket v{0} (<786)")
    @MethodSource("versionsPre786ForLSE")
    void testLevelSoundEventPacketPre786(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.LevelSoundEventPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.sound = cn.nukkit.network.protocol.LevelSoundEventPacket.SOUND_EXPLODE; // 48
        nukkitPacket.x = 100.5f;
        nukkitPacket.y = 64.0f;
        nukkitPacket.z = 200.5f;
        nukkitPacket.extraData = -1;
        nukkitPacket.entityIdentifier = "";
        nukkitPacket.isBabyMob = false;
        nukkitPacket.isGlobal = false;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.LevelSoundEventPacket.class);

        assertEquals(100.5f, cbPacket.getPosition().getX(), 0.001f);
        assertEquals(64.0f, cbPacket.getPosition().getY(), 0.001f);
        assertEquals(200.5f, cbPacket.getPosition().getZ(), 0.001f);
        assertEquals(-1, cbPacket.getExtraData());
        assertEquals("", cbPacket.getIdentifier());
        assertFalse(cbPacket.isBabySound());
        assertFalse(cbPacket.isRelativeVolumeDisabled());
    }

    @ParameterizedTest(name = "LevelSoundEventPacket v{0} (>=786, entityUniqueId)")
    @MethodSource("versionsFrom786")
    void testLevelSoundEventPacketFrom786(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.LevelSoundEventPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.sound = cn.nukkit.network.protocol.LevelSoundEventPacket.SOUND_EXPLODE;
        nukkitPacket.x = 100.5f;
        nukkitPacket.y = 64.0f;
        nukkitPacket.z = 200.5f;
        nukkitPacket.extraData = -1;
        nukkitPacket.entityIdentifier = "";
        nukkitPacket.isBabyMob = false;
        nukkitPacket.isGlobal = false;
        nukkitPacket.entityUniqueId = -1L;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.LevelSoundEventPacket.class);

        assertEquals(100.5f, cbPacket.getPosition().getX(), 0.001f);
        assertEquals(64.0f, cbPacket.getPosition().getY(), 0.001f);
        assertEquals(200.5f, cbPacket.getPosition().getZ(), 0.001f);
        assertEquals(-1, cbPacket.getExtraData());
        assertFalse(cbPacket.isBabySound());
        assertFalse(cbPacket.isRelativeVolumeDisabled());
    }

    @Test
    void testLavaChickenSoundEventUsesProtocolSpecificOrdinal() {
        assertLevelSoundEventEncodesTo(ProtocolInfo.v1_21_93,
                LevelSoundEventPacket.SOUND_RECORD_LAVA_CHICKEN, SoundEvent.RECORD_LAVA_CHICKEN);
        assertLevelSoundEventEncodesTo(ProtocolInfo.v1_21_100,
                LevelSoundEventPacket.SOUND_RECORD_LAVA_CHICKEN, SoundEvent.RECORD_LAVA_CHICKEN);
    }

    @Test
    void testLevelSoundEventV1001EncodesSoundNames() {
        assertLevelSoundEventEncodesTo(ProtocolInfo.v1_26_30,
                LevelSoundEventPacket.SOUND_ATTACK, SoundEvent.ATTACK);
        assertLevelSoundEventEncodesTo(ProtocolInfo.v1_26_30,
                LevelSoundEventPacket.SOUND_SMITHING_TABLE_USE, SoundEvent.USE_SMITHING_TABLE);
    }

    @Test
    void testLevelSoundEventMapPublicApi() {
        assertEquals("attack", LevelSoundEventMap.getName(LevelSoundEventPacket.SOUND_ATTACK));
        assertEquals(LevelSoundEventPacket.SOUND_ATTACK, LevelSoundEventMap.getId("attack"));
        assertTrue(LevelSoundEventMap.isKnownName("smithing_table.use"));
        assertEquals(LevelSoundEventPacket.SOUND_UNDEFINED, LevelSoundEventMap.getId("unknown.sound"));
        assertEquals(LevelSoundEventMap.UNDEFINED_NAME, LevelSoundEventMap.getName(LevelSoundEventPacket.SOUND_UNDEFINED));
        assertTrue(LevelSoundEventMap.getNames().contains("record.lava_chicken"));
    }

    @Test
    void testLevelSoundEventV1001EncodesCompleteCloudburstSoundNameSet() {
        java.util.List<String> nukkitNames = new java.util.ArrayList<>();
        // v1_26_30 的 Cloudburst codec 不包含 1.26.70 起新增的声音（614+），只比对到该边界之前
        // CB's v1_26_30 codec predates the 1.26.70 sounds (614+); compare only below that boundary
        int lastSoundKnownAtV1001 = LevelSoundEventPacket.SOUND_CONVERT_TO_FROSTBITE;
        for (int sound = LevelSoundEventPacket.SOUND_ITEM_USE_ON; sound < lastSoundKnownAtV1001; sound++) {
            String name = encodeLevelSoundEventName(ProtocolInfo.v1_26_30, sound);
            if (!"undefined".equals(name)) {
                nukkitNames.add(name);
            }
        }

        java.util.Set<String> duplicateNames = nukkitNames.stream()
                .filter(name -> java.util.Collections.frequency(nukkitNames, name) > 1)
                .collect(java.util.stream.Collectors.toCollection(java.util.TreeSet::new));
        assertTrue(duplicateNames.isEmpty(), "Duplicate LevelSoundEventPacket v1001 sound names: " + duplicateNames);

        java.util.Set<String> nukkitNameSet = new java.util.TreeSet<>(nukkitNames);
        // 用 v1_26_30 codec 注册的 TypeMap 而非全局 SoundEvent 枚举：Beta15 起枚举包含
        // 1.26.70 新增声音，但不属于 v1001 / use the v1_26_30 codec's TypeMap instead of the
        // global SoundEvent enum, which now contains 1.26.70-only sounds
        var serializer = (org.cloudburstmc.protocol.bedrock.codec.v332.serializer.LevelSoundEventSerializer_v332)
                cn.nukkit.network.protocol.regression.ProtocolCodecMapping
                        .getCodec(ProtocolInfo.v1_26_30)
                        .getPacketDefinition(org.cloudburstmc.protocol.bedrock.packet.LevelSoundEventPacket.class)
                        .getSerializer();
        java.util.Set<String> cloudburstNameSet = new java.util.TreeSet<>();
        serializer.getTypeMap().forEach((id, sound) -> {
            String name = sound.getSerializeName();
            if (!"undefined".equals(name)) {
                cloudburstNameSet.add(name);
            }
        });
        // Nukkit 的名称表是全局的（可写出晚于 v1001 的名称，如 1.26.40 的 mount），
        // 因此只要求 v1001 codec 的全部名称均可编码，允许 Nukkit 多出更新版本的名字
        // Nukkit's name table is global (it can emit names newer than v1001, e.g. mount
        // from 1.26.40), so require full v1001 codec coverage and allow the extras
        java.util.Set<String> missing = new java.util.TreeSet<>(cloudburstNameSet);
        missing.removeAll(nukkitNameSet);
        assertTrue(missing.isEmpty(), "Missing v1001 Cloudburst sound names: " + missing);
    }

    private void assertLevelSoundEventEncodesTo(int protocolVersion, int sound, SoundEvent expectedSound) {
        var nukkitPacket = new LevelSoundEventPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.sound = sound;
        nukkitPacket.x = 100.5f;
        nukkitPacket.y = 64.0f;
        nukkitPacket.z = 200.5f;
        nukkitPacket.extraData = -1;
        nukkitPacket.entityIdentifier = "";
        nukkitPacket.isBabyMob = false;
        nukkitPacket.isGlobal = false;
        nukkitPacket.entityUniqueId = -1L;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.LevelSoundEventPacket.class);

        assertEquals(expectedSound, cbPacket.getSound());
    }

    private String encodeLevelSoundEventName(int protocolVersion, int sound) {
        var nukkitPacket = new LevelSoundEventPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.sound = sound;
        nukkitPacket.x = 100.5f;
        nukkitPacket.y = 64.0f;
        nukkitPacket.z = 200.5f;
        nukkitPacket.extraData = -1;
        nukkitPacket.entityIdentifier = "";
        nukkitPacket.isBabyMob = false;
        nukkitPacket.isGlobal = false;
        nukkitPacket.entityUniqueId = -1L;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.LevelSoundEventPacket.class);

        assertNotNull(cbPacket.getSound(), "Unknown Cloudburst sound name encoded for Nukkit sound id " + sound);
        return cbPacket.getSound().getSerializeName();
    }

    // ==================== SpawnParticleEffectPacket ====================

    @ParameterizedTest(name = "SpawnParticleEffectPacket v{0} (<332)")
    @MethodSource("versionsPre332")
    void testSpawnParticleEffectPacketPre332(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.SpawnParticleEffectPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.dimensionId = 0;
        nukkitPacket.position = new Vector3f(100.5f, 64.0f, 200.5f);
        nukkitPacket.identifier = "minecraft:explosion_particle";
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.SpawnParticleEffectPacket.class);

        assertEquals(0, cbPacket.getDimensionId());
        assertEquals(100.5f, cbPacket.getPosition().getX(), 0.001f);
        assertEquals(64.0f, cbPacket.getPosition().getY(), 0.001f);
        assertEquals(200.5f, cbPacket.getPosition().getZ(), 0.001f);
        assertEquals("minecraft:explosion_particle", cbPacket.getIdentifier());
    }

    @ParameterizedTest(name = "SpawnParticleEffectPacket v{0} (>=332)")
    @MethodSource("versionsFrom332")
    void testSpawnParticleEffectPacketFrom332(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.SpawnParticleEffectPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.dimensionId = 0;
        nukkitPacket.uniqueEntityId = -1;
        nukkitPacket.position = new Vector3f(100.5f, 64.0f, 200.5f);
        nukkitPacket.identifier = "minecraft:explosion_particle";
        if (protocolVersion >= ProtocolInfo.v1_18_30) {
            nukkitPacket.molangVariablesJson = Optional.empty();
        }
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.SpawnParticleEffectPacket.class);

        assertEquals(0, cbPacket.getDimensionId());
        assertEquals(-1, cbPacket.getUniqueEntityId());
        assertEquals(100.5f, cbPacket.getPosition().getX(), 0.001f);
        assertEquals(64.0f, cbPacket.getPosition().getY(), 0.001f);
        assertEquals(200.5f, cbPacket.getPosition().getZ(), 0.001f);
        assertEquals("minecraft:explosion_particle", cbPacket.getIdentifier());
    }

    // ==================== CommandOutputPacket ====================

    static Stream<Arguments> versionsPreV898() {
        // v291 serializer path: origin ordinal, byte type, UVarInt successCount, internal→messageId order
        return filteredVersionsRange(291, 898);
    }

    static Stream<Arguments> versionsFromV898() {
        // v898 serializer path: string origin, LLong playerId, string type, LInt successCount, messageId→internal order
        return filteredVersions(898);
    }

    @ParameterizedTest(name = "CommandOutputPacket v{0} (<898, PLAYER origin)")
    @MethodSource("versionsPreV898")
    void testCommandOutputPacketPreV898(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.CommandOutputPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.commandOriginData = new CommandOriginData(
                CommandOriginData.Origin.PLAYER,
                UUID.fromString("12345678-1234-1234-1234-123456789abc"),
                "req-1",
                null
        );
        nukkitPacket.type = CommandOutputType.LAST_OUTPUT;
        nukkitPacket.successCount = 1;
        nukkitPacket.messages.add(new CommandOutputMessage(false, "commands.success", new String[]{"param1"}));
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.CommandOutputPacket.class);

        assertEquals(org.cloudburstmc.protocol.bedrock.data.command.CommandOriginType.PLAYER,
                cbPacket.getCommandOriginData().getOrigin());
        assertEquals("req-1", cbPacket.getCommandOriginData().getRequestId());
        assertEquals(org.cloudburstmc.protocol.bedrock.data.command.CommandOutputType.LAST_OUTPUT, cbPacket.getType());
        assertEquals(1, cbPacket.getSuccessCount());
        assertEquals(1, cbPacket.getMessages().size());
        assertEquals("commands.success", cbPacket.getMessages().get(0).getMessageId());
        assertFalse(cbPacket.getMessages().get(0).isInternal());
        assertEquals(1, cbPacket.getMessages().get(0).getParameters().length);
        assertEquals("param1", cbPacket.getMessages().get(0).getParameters()[0]);
    }

    @ParameterizedTest(name = "CommandOutputPacket v{0} (<898, DEV_CONSOLE with playerId)")
    @MethodSource("versionsPreV898")
    void testCommandOutputPacketDevConsole(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.CommandOutputPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.commandOriginData = new CommandOriginData(
                CommandOriginData.Origin.DEV_CONSOLE,
                UUID.fromString("12345678-1234-1234-1234-123456789abc"),
                "req-2",
                99L
        );
        nukkitPacket.type = CommandOutputType.ALL_OUTPUT;
        nukkitPacket.successCount = 3;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.CommandOutputPacket.class);

        assertEquals(org.cloudburstmc.protocol.bedrock.data.command.CommandOriginType.DEV_CONSOLE,
                cbPacket.getCommandOriginData().getOrigin());
        assertEquals("req-2", cbPacket.getCommandOriginData().getRequestId());
        assertEquals(99L, cbPacket.getCommandOriginData().getPlayerId());
        assertEquals(org.cloudburstmc.protocol.bedrock.data.command.CommandOutputType.ALL_OUTPUT, cbPacket.getType());
        assertEquals(3, cbPacket.getSuccessCount());
    }

    @ParameterizedTest(name = "CommandOutputPacket v{0} (>=898, new format)")
    @MethodSource("versionsFromV898")
    void testCommandOutputPacketV898(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.CommandOutputPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.commandOriginData = new CommandOriginData(
                CommandOriginData.Origin.PLAYER,
                UUID.fromString("12345678-1234-1234-1234-123456789abc"),
                "req-3",
                -1L
        );
        nukkitPacket.type = CommandOutputType.LAST_OUTPUT;
        nukkitPacket.successCount = 2;
        nukkitPacket.messages.add(new CommandOutputMessage(true, "msg.id1", new String[]{"a", "b"}));
        nukkitPacket.messages.add(new CommandOutputMessage(false, "msg.id2", new String[]{}));
        nukkitPacket.data = null;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.CommandOutputPacket.class);

        assertEquals("req-3", cbPacket.getCommandOriginData().getRequestId());
        assertEquals(org.cloudburstmc.protocol.bedrock.data.command.CommandOutputType.LAST_OUTPUT, cbPacket.getType());
        assertEquals(2, cbPacket.getSuccessCount());
        assertEquals(2, cbPacket.getMessages().size());
        assertEquals("msg.id1", cbPacket.getMessages().get(0).getMessageId());
        assertTrue(cbPacket.getMessages().get(0).isInternal());
        assertEquals(2, cbPacket.getMessages().get(0).getParameters().length);
        assertEquals("msg.id2", cbPacket.getMessages().get(1).getMessageId());
        assertFalse(cbPacket.getMessages().get(1).isInternal());
    }

    // ==================== ItemComponentPacket ====================

    static Stream<Arguments> versionsFrom419to776() {
        // v419 serializer: identifier + NBT only
        return filteredVersionsRange(419, ProtocolInfo.v1_21_60);
    }

    static Stream<Arguments> versionsFrom776() {
        // v776 serializer: identifier + runtimeId + componentBased + version + NBT
        return filteredVersions(ProtocolInfo.v1_21_60);
    }

    @ParameterizedTest(name = "ItemComponentPacket v{0} (419-776, simple)")
    @MethodSource("versionsFrom419to776")
    void testItemComponentPacketPre776(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.ItemComponentPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.entries.add(new cn.nukkit.network.protocol.ItemComponentPacket.ItemDefinition(
                "custom:test_item", 0, false, 0,
                new CompoundTag("").putString("name", "test").putInt("maxStack", 64)
        ));
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.ItemComponentPacket.class);

        assertEquals(1, cbPacket.getItems().size());
        assertEquals("custom:test_item", cbPacket.getItems().get(0).getIdentifier());
    }

    @ParameterizedTest(name = "ItemComponentPacket v{0} (>=776, with runtimeId)")
    @MethodSource("versionsFrom776")
    void testItemComponentPacketFrom776(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.ItemComponentPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.entries.add(new cn.nukkit.network.protocol.ItemComponentPacket.ItemDefinition(
                "custom:sword", 500, true, 1,
                new CompoundTag("").putString("name", "sword")
        ));
        nukkitPacket.entries.add(new cn.nukkit.network.protocol.ItemComponentPacket.ItemDefinition(
                "custom:shield", 501, false, 0,
                new CompoundTag("")
        ));
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.ItemComponentPacket.class);

        assertEquals(2, cbPacket.getItems().size());
        assertEquals("custom:sword", cbPacket.getItems().get(0).getIdentifier());
        assertEquals(500, cbPacket.getItems().get(0).getRuntimeId());
        assertTrue(cbPacket.getItems().get(0).isComponentBased());
        assertEquals("custom:shield", cbPacket.getItems().get(1).getIdentifier());
        assertEquals(501, cbPacket.getItems().get(1).getRuntimeId());
        assertFalse(cbPacket.getItems().get(1).isComponentBased());
    }

    @ParameterizedTest(name = "ItemComponentPacket v{0} (empty entries)")
    @MethodSource("versionsFrom419to776")
    void testItemComponentPacketEmpty(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.ItemComponentPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.ItemComponentPacket.class);

        assertTrue(cbPacket.getItems().isEmpty());
    }

    // ==================== CameraPresetsPacket ====================

    static Stream<Arguments> versionsFrom818() {
        // v818 serializer: binary format with OptionalNull fields
        return filteredVersions(818);
    }

    static Stream<Arguments> cameraPresetsVersions618to818() {
        return filteredVersionsRange(618, 818);
    }

    @ParameterizedTest(name = "CameraPresetsPacket v{0} (618-818)")
    @MethodSource("cameraPresetsVersions618to818")
    void testCameraPresetsPacketPreV818(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.CameraPresetsPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);

        var preset = new CameraPreset();
        preset.setIdentifier("minecraft:free");
        preset.setParentPreset("");
        preset.setPlayEffect(OptionalBoolean.empty());
        preset.setSnapToTarget(OptionalBoolean.empty());
        preset.setContinueTargeting(OptionalBoolean.empty());
        preset.setAlignTargetAndCameraForward(OptionalBoolean.empty());
        nukkitPacket.getPresets().add(preset);
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.CameraPresetsPacket.class);

        assertEquals(1, cbPacket.getPresets().size());
        assertEquals("minecraft:free", cbPacket.getPresets().get(0).getIdentifier());
    }

    @ParameterizedTest(name = "CameraPresetsPacket v{0} (>=818, minimal preset)")
    @MethodSource("versionsFrom818")
    void testCameraPresetsPacketMinimal(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.CameraPresetsPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);

        var preset = new CameraPreset();
        preset.setIdentifier("minecraft:free");
        preset.setParentPreset("");
        preset.setPlayEffect(OptionalBoolean.empty());
        preset.setSnapToTarget(OptionalBoolean.empty());
        preset.setContinueTargeting(OptionalBoolean.empty());
        preset.setAlignTargetAndCameraForward(OptionalBoolean.empty());
        nukkitPacket.getPresets().add(preset);
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.CameraPresetsPacket.class);

        assertEquals(1, cbPacket.getPresets().size());
        var cbPreset = cbPacket.getPresets().get(0);
        assertEquals("minecraft:free", cbPreset.getIdentifier());
        assertEquals("", cbPreset.getParentPreset());
    }

    @ParameterizedTest(name = "CameraPresetsPacket v{0} (>=818, with optional fields)")
    @MethodSource("versionsFrom818")
    void testCameraPresetsPacketWithFields(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.CameraPresetsPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);

        var preset = new CameraPreset();
        preset.setIdentifier("minecraft:custom_cam");
        preset.setParentPreset("minecraft:free");
        preset.setPos(new Vector3f(10.0f, 20.0f, 30.0f));
        preset.setPitch(45.0f);
        preset.setYaw(90.0f);
        preset.setPlayEffect(OptionalBoolean.of(true));
        preset.setSnapToTarget(OptionalBoolean.empty());
        preset.setContinueTargeting(OptionalBoolean.empty());
        preset.setAlignTargetAndCameraForward(OptionalBoolean.empty());
        if (protocolVersion >= ProtocolInfo.v1_21_20) {
            preset.setViewOffset(new Vector2f(1.0f, 2.0f));
            preset.setRadius(5.0f);
        }
        nukkitPacket.getPresets().add(preset);
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.CameraPresetsPacket.class);

        assertEquals(1, cbPacket.getPresets().size());
        var cbPreset = cbPacket.getPresets().get(0);
        assertEquals("minecraft:custom_cam", cbPreset.getIdentifier());
        assertEquals("minecraft:free", cbPreset.getParentPreset());
        assertNotNull(cbPreset.getPos());
        assertEquals(10.0f, cbPreset.getPos().getX(), 0.001f);
        assertEquals(20.0f, cbPreset.getPos().getY(), 0.001f);
        assertEquals(30.0f, cbPreset.getPos().getZ(), 0.001f);
        assertEquals(45.0f, cbPreset.getPitch(), 0.001f);
        assertEquals(90.0f, cbPreset.getYaw(), 0.001f);
    }

    // ==================== CameraAimAssistPresetsPacket ====================

    @ParameterizedTest(name = "CameraAimAssistPresetsPacket v{0} (latest)")
    @MethodSource("versionsFrom924")
    void testCameraAimAssistPresetsPacketLatest(int protocolVersion) {
        var nukkitPacket = new CameraAimAssistPresetsPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);

        var categoriesField = readField(nukkitPacket, "categories", java.util.List.class);

        var categoryGroup = new cn.nukkit.network.protocol.types.camera.CameraAimAssistCategories();
        categoryGroup.setIdentifier("legacy_group");

        var category = new cn.nukkit.network.protocol.types.camera.CameraAimAssistCategory();
        category.setName("mobs");
        category.getEntityPriorities().add(new cn.nukkit.network.protocol.types.camera.CameraAimAssistPriority("minecraft:zombie", 10));
        category.getBlockPriorities().add(new cn.nukkit.network.protocol.types.camera.CameraAimAssistPriority("minecraft:chest", 5));
        category.getBlockTagPriorities().add(new cn.nukkit.network.protocol.types.camera.CameraAimAssistPriority("minecraft:logs", 4));
        category.getEntityTypeFamiliesPriorities().add(new cn.nukkit.network.protocol.types.camera.CameraAimAssistPriority("undead", 3));
        category.setEntityDefaultPriorities(7);
        category.setBlockDefaultPriorities(8);
        categoryGroup.getCategories().add(category);
        categoriesField.add(categoryGroup);

        var presetsField = readField(nukkitPacket, "presets", java.util.List.class);
        var preset = new cn.nukkit.network.protocol.types.camera.CameraAimAssistPresetDefinition();
        preset.setIdentifier("default_preset");
        preset.getBlockExclusionList().add("minecraft:barrel");
        preset.getEntityExclusionList().add("minecraft:cow");
        preset.getBlockTagExclusionList().add("leaves");
        preset.getEntityTypeFamiliesExclusionList().add("aquatic");
        preset.getLiquidTargetingList().add("water");
        preset.getItemSettings().add(new cn.nukkit.network.protocol.types.camera.CameraAimAssistItemSettings("minecraft:bow", "mobs"));
        preset.setDefaultItemSettings("mobs");
        preset.setHandSettings("hands");
        presetsField.add(preset);

        nukkitPacket.setOperation(cn.nukkit.network.protocol.types.camera.CameraAimAssistOperation.ADD_TO_EXISTING);
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.CameraAimAssistPresetsPacket.class);

        assertEquals(1, cbPacket.getCategoryDefinitions().size());
        var cbCategory = cbPacket.getCategoryDefinitions().get(0);
        assertEquals("mobs", cbCategory.getName());
        assertEquals("minecraft:zombie", cbCategory.getEntityPriorities().get(0).getName());
        assertEquals("minecraft:chest", cbCategory.getBlockPriorities().get(0).getName());
        assertEquals("minecraft:logs", cbCategory.getBlockTagPriorities().get(0).getName());
        assertEquals("undead", cbCategory.getEntityTypeFamiliesPriorities().get(0).getName());
        assertEquals(7, cbCategory.getEntityDefaultPriorities());
        assertEquals(8, cbCategory.getBlockDefaultPriorities());

        assertEquals(1, cbPacket.getPresets().size());
        var cbPreset = cbPacket.getPresets().get(0);
        assertEquals("default_preset", cbPreset.getIdentifier());
        assertEquals(java.util.List.of("minecraft:barrel"), cbPreset.getBlockExclusionList());
        assertEquals(java.util.List.of("minecraft:cow"), cbPreset.getEntityExclusionList());
        assertEquals(java.util.List.of("leaves"), cbPreset.getBlockTagExclusionList());
        assertEquals(java.util.List.of("aquatic"), cbPreset.getEntityTypeFamiliesExclusionList());
        assertEquals(java.util.List.of("water"), cbPreset.getLiquidTargetingList());
        assertEquals("mobs", cbPreset.getDefaultItemSettings());
        assertEquals("hands", cbPreset.getHandSettings());
        assertEquals(org.cloudburstmc.protocol.bedrock.data.camera.CameraAimAssistOperation.ADD_TO_EXISTING, cbPacket.getOperation());
    }

    // ==================== StartGamePacket ====================
    // Full cross-version StartGame coverage is still impractical, but the latest protocol
    // branch can be regression-tested with a constrained payload.

    @ParameterizedTest(name = "StartGamePacket v{0} (latest minimal)")
    @MethodSource("versionsFrom924")
    void testStartGamePacketLatest(int protocolVersion) {
        var nukkitPacket = new StartGamePacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.entityUniqueId = 1;
        nukkitPacket.entityRuntimeId = 1;
        nukkitPacket.playerGamemode = 0;
        nukkitPacket.x = 0.0f;
        nukkitPacket.y = 64.0f;
        nukkitPacket.z = 0.0f;
        nukkitPacket.yaw = 0.0f;
        nukkitPacket.pitch = 0.0f;
        nukkitPacket.seed = 12345;
        nukkitPacket.dimension = 0;
        nukkitPacket.generator = 1;
        nukkitPacket.worldGamemode = 0;
        nukkitPacket.difficulty = 2;
        nukkitPacket.spawnX = 0;
        nukkitPacket.spawnY = 64;
        nukkitPacket.spawnZ = 0;
        nukkitPacket.gameRules = GameRules.getDefault();
        nukkitPacket.levelId = "level-1";
        nukkitPacket.worldName = "TestWorld";
        nukkitPacket.premiumWorldTemplateId = "";
        nukkitPacket.currentTick = 123L;
        nukkitPacket.enchantmentSeed = 0;
        nukkitPacket.multiplayerCorrelationId = "corr-1";
        nukkitPacket.vanillaVersion = cn.nukkit.utils.Utils.getVersionByProtocol(protocolVersion);
        nukkitPacket.authoritativeMovementMode = AuthoritativeMovementMode.SERVER;
        nukkitPacket.rewindHistorySize = 40;
        nukkitPacket.blockDefinitions = java.util.Collections.emptyList();
        nukkitPacket.playerPropertyData = new CompoundTag("");
        nukkitPacket.networkPermissions = NetworkPermissions.DEFAULT;
        nukkitPacket.serverId = "server-1";
        nukkitPacket.worldId = "world-1";
        nukkitPacket.scenarioId = "scenario-1";
        nukkitPacket.ownerIdentifier = "owner-1";
        nukkitPacket.eduEditionOffer = 1;
        nukkitPacket.permissionLevel = 1;
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.StartGamePacket.class);

        assertEquals(1, cbPacket.getUniqueEntityId());
        assertEquals(1, cbPacket.getRuntimeEntityId());
        assertEquals("TestWorld", cbPacket.getLevelName());
        assertEquals("level-1", cbPacket.getLevelId());
        assertEquals(123L, cbPacket.getCurrentTick());
        assertEquals("server-1", cbPacket.getServerId());
        assertEquals("world-1", cbPacket.getWorldId());
        assertEquals("scenario-1", cbPacket.getScenarioId());
        assertEquals("owner-1", cbPacket.getOwnerId());
        assertFalse(cbPacket.isInventoriesServerAuthoritative());
        assertEquals(1, cbPacket.getEduEditionOffers());
        assertEquals(1, cbPacket.getDefaultPlayerPermission().ordinal());
        assertEquals(38, cbPacket.getGamerules().size());
        for (var rule : cbPacket.getGamerules()) {
            if ("randomtickspeed".equals(rule.getName())) {
                assertEquals(3, rule.getValue());
            }
            if ("dodaylightcycle".equals(rule.getName())) {
                assertEquals(true, rule.getValue());
            }
        }
    }

    @ParameterizedTest(name = "StartGamePacket v{0} (legacy minimal)")
    @MethodSource("versionsFrom407To503")
    void testStartGamePacketLegacy(int protocolVersion) {
        var nukkitPacket = new StartGamePacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.entityUniqueId = 1;
        nukkitPacket.entityRuntimeId = 1;
        nukkitPacket.playerGamemode = 0;
        nukkitPacket.x = 0.0f;
        nukkitPacket.y = 64.0f;
        nukkitPacket.z = 0.0f;
        nukkitPacket.yaw = 0.0f;
        nukkitPacket.pitch = 0.0f;
        nukkitPacket.seed = 12345;
        nukkitPacket.dimension = 0;
        nukkitPacket.generator = 1;
        nukkitPacket.worldGamemode = 0;
        nukkitPacket.difficulty = 2;
        nukkitPacket.spawnX = 0;
        nukkitPacket.spawnY = 64;
        nukkitPacket.spawnZ = 0;
        nukkitPacket.gameRules = new GameRules();
        nukkitPacket.levelId = "level-legacy";
        nukkitPacket.worldName = "LegacyWorld";
        nukkitPacket.premiumWorldTemplateId = "";
        nukkitPacket.currentTick = 123L;
        nukkitPacket.enchantmentSeed = 0;
        nukkitPacket.multiplayerCorrelationId = "corr-legacy";
        nukkitPacket.vanillaVersion = cn.nukkit.utils.Utils.getVersionByProtocol(protocolVersion);
        nukkitPacket.authoritativeMovementMode = AuthoritativeMovementMode.SERVER;
        nukkitPacket.rewindHistorySize = 40;
        nukkitPacket.blockDefinitions = java.util.Collections.emptyList();
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.StartGamePacket.class);

        assertEquals(1, cbPacket.getUniqueEntityId());
        assertEquals(1, cbPacket.getRuntimeEntityId());
        assertEquals("LegacyWorld", cbPacket.getLevelName());
        assertEquals("level-legacy", cbPacket.getLevelId());
        assertEquals(123L, cbPacket.getCurrentTick());
        assertEquals(org.cloudburstmc.protocol.bedrock.data.AuthoritativeMovementMode.SERVER,
                cbPacket.getAuthoritativeMovementMode());
        if (protocolVersion >= ProtocolInfo.v1_16_100) {
            assertFalse(cbPacket.isInventoriesServerAuthoritative());
        }
    }

    // ==================== ClientboundMapItemDataPacket ====================

    static Stream<Arguments> versionsFrom354() {
        return filteredVersions(354);
    }

    @ParameterizedTest(name = "ClientboundMapItemDataPacket v{0} (scale only)")
    @MethodSource("versionsFrom354")
    void testClientboundMapItemDataPacketScaleOnly(int protocolVersion) {
        var nukkitPacket = new ClientboundMapItemDataPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.mapId = 1;
        nukkitPacket.dimensionId = 0;
        nukkitPacket.isLocked = false;
        // non-zero + negative origin: zigzag vs unsigned block-position encodings differ here
        nukkitPacket.origin = new BlockVector3(10, 64, -5);
        nukkitPacket.scale = 4;
        nukkitPacket.eids = new long[]{10L};
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.ClientboundMapItemDataPacket.class);

        assertEquals(1L, cbPacket.getUniqueMapId());
        assertEquals(Byte.valueOf((byte) 4), cbPacket.getScale());
        if (protocolVersion >= ProtocolInfo.v1_19_20) {
            assertEquals(10, cbPacket.getOrigin().getX());
            assertEquals(64, cbPacket.getOrigin().getY());
            assertEquals(-5, cbPacket.getOrigin().getZ());
        }
    }

    static Stream<Arguments> versionsFrom544() {
        return filteredVersions(544);
    }

    // Note: CB Protocol v354 serializer has a bug where deserialize() calls writeMapDecorations()
    // instead of readMapDecorations(). Fixed in v544 serializer. Test starts from v544.
    @ParameterizedTest(name = "ClientboundMapItemDataPacket v{0} (decorations)")
    @MethodSource("versionsFrom544")
    void testClientboundMapItemDataPacketDecorations(int protocolVersion) {
        var nukkitPacket = new ClientboundMapItemDataPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.mapId = 2;
        nukkitPacket.dimensionId = 0;
        nukkitPacket.isLocked = true;
        nukkitPacket.origin = new BlockVector3(100, 64, -200);
        nukkitPacket.scale = 1;

        var tracked = new ClientboundMapItemDataPacket.MapTrackedObject();
        tracked.type = ClientboundMapItemDataPacket.MapTrackedObject.TYPE_BLOCK;
        tracked.x = 100;
        tracked.y = 64;
        tracked.z = 200;
        nukkitPacket.trackedEntities = new ClientboundMapItemDataPacket.MapTrackedObject[]{tracked};

        var decorator = new ClientboundMapItemDataPacket.MapDecorator();
        decorator.icon = 0;
        decorator.rotation = 8;
        decorator.offsetX = 10;
        decorator.offsetZ = 20;
        decorator.label = "";
        decorator.color = new Color(255, 0, 0);
        nukkitPacket.decorators = new ClientboundMapItemDataPacket.MapDecorator[]{decorator};
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.ClientboundMapItemDataPacket.class);

        assertEquals(2, cbPacket.getUniqueMapId());
        assertTrue(cbPacket.isLocked());
        assertEquals(100, cbPacket.getOrigin().getX());
        assertEquals(64, cbPacket.getOrigin().getY());
        assertEquals(-200, cbPacket.getOrigin().getZ());
        assertEquals(1, cbPacket.getDecorations().size());
        var cbDecoration = cbPacket.getDecorations().get(0);
        assertEquals(8, cbDecoration.getRotation());
        assertEquals(10, cbDecoration.getXOffset());
        assertEquals(20, cbDecoration.getYOffset());
    }

    @Test
    void testClientboundMapItemDataPacketImageV2168() {
        var nukkitPacket = new ClientboundMapItemDataPacket();
        nukkitPacket.protocol = ProtocolInfo.v1_26_40;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(ProtocolInfo.v1_26_40, false);
        nukkitPacket.mapId = 3;
        nukkitPacket.dimensionId = 0;
        nukkitPacket.scale = 0;
        nukkitPacket.width = 2;
        nukkitPacket.height = 2;
        nukkitPacket.image = new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.ClientboundMapItemDataPacket.class);

        assertEquals(2, cbPacket.getWidth().intValue());
        assertEquals(2, cbPacket.getHeight().intValue());
        assertEquals(4, cbPacket.getColors().length, "image pixels must be sent as colors on v2168");
    }

    // ==================== CraftingDataPacket v2168 (real data) ====================

    @Test
    void testCraftingDataPacketV2168RealData() {
        var nukkitPacket = new cn.nukkit.network.protocol.CraftingDataPacket();
        nukkitPacket.protocol = ProtocolInfo.v1_26_40;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(ProtocolInfo.v1_26_40, false);

        // shaped with an empty slot (INVALID ingredient path)
        var shaped = new cn.nukkit.inventory.ShapedRecipe(cn.nukkit.item.Item.get(cn.nukkit.item.ItemID.STICK),
                new String[]{"A", " "}, java.util.Map.of('A', cn.nukkit.item.Item.get(cn.nukkit.item.ItemID.COAL)),
                java.util.Collections.emptyList());
        shaped.setId(UUID.randomUUID());
        nukkitPacket.addShapedRecipe(shaped);

        // shapeless with a normal ingredient (DEFAULT descriptor path)
        var shapeless = new cn.nukkit.inventory.ShapelessRecipe(cn.nukkit.item.Item.get(cn.nukkit.item.ItemID.STICK),
                java.util.List.of(cn.nukkit.item.Item.get(cn.nukkit.item.ItemID.COAL)));
        shapeless.setId(UUID.randomUUID());
        nukkitPacket.addShapelessRecipe(shapeless);

        // furnace + blast furnace + smoker (no longer crash: FurnaceRecipe must not be cast to ShapelessRecipe)
        var furnace = new cn.nukkit.inventory.FurnaceRecipe(cn.nukkit.item.Item.get(cn.nukkit.item.ItemID.IRON_INGOT),
                cn.nukkit.item.Item.get(cn.nukkit.item.ItemID.COAL));
        furnace.setId(UUID.randomUUID());
        nukkitPacket.addFurnaceRecipe(furnace);
        var blast = new cn.nukkit.inventory.BlastFurnaceRecipe(cn.nukkit.item.Item.get(cn.nukkit.item.ItemID.IRON_INGOT),
                cn.nukkit.item.Item.get(cn.nukkit.item.ItemID.COAL));
        blast.setId(UUID.randomUUID());
        nukkitPacket.addFurnaceRecipe(blast);
        var smoker = new cn.nukkit.inventory.SmokerRecipe(cn.nukkit.item.Item.get(cn.nukkit.item.ItemID.COOKED_BEEF),
                cn.nukkit.item.Item.get(cn.nukkit.item.ItemID.RAW_BEEF));
        smoker.setId(UUID.randomUUID());
        nukkitPacket.addFurnaceRecipe(smoker);

        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.CraftingDataPacket.class,
                helperWithItemDefinitions());

        assertEquals(1, cbPacket.getShapedData().size());
        assertEquals(4, cbPacket.getShapelessData().size(), "shapeless + 3 furnace recipes");
        assertEquals("furnace", cbPacket.getShapelessData().get(1).getTag());
        assertEquals("blast_furnace", cbPacket.getShapelessData().get(2).getTag());
        assertEquals("smoker", cbPacket.getShapelessData().get(3).getTag());
        assertEquals(1, cbPacket.getShapelessData().get(1).getIngredients().size(), "furnace ingredient");
        assertEquals(2, cbPacket.getShapedData().get(0).getIngredients().size(),
                "shaped ingredients must match width*height incl. the empty slot");
    }

    private static java.util.function.Consumer<org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper> helperWithItemDefinitions() {
        var gameVersion = cn.nukkit.GameVersion.byProtocol(ProtocolInfo.v1_26_40, false);
        return helper -> {
            var itemDefinitions = org.cloudburstmc.protocol.common.SimpleDefinitionRegistry
                    .<org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition>builder();
            var seen = new java.util.HashSet<Integer>();
            for (var entry : cn.nukkit.item.RuntimeItems.getMapping(gameVersion).getItemPaletteEntries()) {
                if (!seen.add(entry.getRuntimeId())) {
                    continue;
                }
                itemDefinitions.add(new org.cloudburstmc.protocol.bedrock.data.definitions.SimpleItemDefinition(
                        entry.getIdentifier(), entry.getRuntimeId(), false));
            }
            helper.setItemDefinitions(itemDefinitions.build());
            helper.setBlockDefinitions(org.cloudburstmc.protocol.common.SimpleDefinitionRegistry
                    .<org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition>builder().build());
        };
    }

    // ==================== CraftingDataPacket blast/smoker (all versions) ====================

    /**
     * 烟熏炉/高炉配方编码在所有协议版本上都不能崩溃 / Smoker & blast furnace
     * recipe encoding must not crash on any protocol version.
     * <p>
     * 低版本走 legacy furnace 编码（tag 固定 CRAFTING_TAG_FURNACE），
     * v1_26_20_26+ 走 shapeless tag 区分，v2168 走 encodeV2168。
     */
    @ParameterizedTest(name = "CraftingDataPacket blast+smoker v{0}")
    @MethodSource("allVersions")
    void testCraftingDataPacketBlastSmokerAllVersions(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.CraftingDataPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);

        var furnace = new cn.nukkit.inventory.FurnaceRecipe(cn.nukkit.item.Item.get(cn.nukkit.item.ItemID.IRON_INGOT),
                cn.nukkit.item.Item.get(cn.nukkit.item.ItemID.IRON_INGOT));
        furnace.setId(UUID.randomUUID());
        nukkitPacket.addFurnaceRecipe(furnace);

        var blast = new cn.nukkit.inventory.BlastFurnaceRecipe(cn.nukkit.item.Item.get(cn.nukkit.item.ItemID.IRON_INGOT),
                cn.nukkit.item.Item.get(cn.nukkit.item.ItemID.IRON_INGOT));
        blast.setId(UUID.randomUUID());
        nukkitPacket.addFurnaceRecipe(blast);

        var smoker = new cn.nukkit.inventory.SmokerRecipe(cn.nukkit.item.Item.get(cn.nukkit.item.ItemID.COOKED_BEEF),
                cn.nukkit.item.Item.get(cn.nukkit.item.ItemID.RAW_BEEF));
        smoker.setId(UUID.randomUUID());
        nukkitPacket.addFurnaceRecipe(smoker);

        // 仅验证编码不抛异常；跨版本解码需要每版本物品定义注册表，此处不覆盖。
        // Encoding must not throw; cross-version decode needs per-version item-definition
        // registries and is intentionally not covered here.
        assertDoesNotThrow(nukkitPacket::encode, "CraftingDataPacket with blast+smoker recipes must encode on protocol " + protocolVersion);
    }

    // ==================== CameraInstructionPacket ====================

    static Stream<Arguments> versionsFromV630() {
        return filteredVersions(ProtocolInfo.v1_20_30_24);
    }

    @ParameterizedTest(name = "CameraInstructionPacket v{0} (clear)")
    @MethodSource("versionsFromV630")
    void testCameraInstructionPacketClear(int protocolVersion) {
        var nukkitPacket = new CameraInstructionPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.setClear(OptionalBoolean.of(true));
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.CameraInstructionPacket.class);

        assertTrue(cbPacket.getClear().isPresent());
        assertTrue(cbPacket.getClear().getAsBoolean());
    }

    static Stream<Arguments> versionsFrom827() {
        return filteredVersions(ProtocolInfo.v1_21_100);
    }

    @ParameterizedTest(name = "CameraInstructionPacket v{0} (fov)")
    @MethodSource("versionsFrom827")
    void testCameraInstructionPacketFov(int protocolVersion) {
        var nukkitPacket = new CameraInstructionPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.setFovInstruction(new CameraFovInstruction(85.0f, 0.5f,
                cn.nukkit.network.protocol.types.camera.CameraEase.EASE_IN_QUAD, true));
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.CameraInstructionPacket.class);

        assertEquals(85.0f, cbPacket.getFovInstruction().getFov(), 0.001f);
        assertEquals(0.5f, cbPacket.getFovInstruction().getEaseTime(), 0.001f);
        // v944+ carries the ease as serialize name; ordinal 6 must not leak through as a wrong name
        assertEquals(org.cloudburstmc.protocol.bedrock.data.camera.CameraEase.EASE_IN_QUAD,
                cbPacket.getFovInstruction().getEaseType());
        assertTrue(cbPacket.getFovInstruction().isClear());
    }

    @ParameterizedTest(name = "CameraInstructionPacket v{0} (spline)")
    @MethodSource("versionsFrom859")
    void testCameraInstructionPacketSpline(int protocolVersion) {
        var nukkitPacket = new CameraInstructionPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.setSplineInstruction(new CameraSplineInstruction(
                2.0f,
                cn.nukkit.network.protocol.types.camera.CameraSplineType.CATMULL_ROM,
                java.util.List.of(),
                java.util.List.of(new CameraSplineInstruction.SplineProgressOption(0.5f, 1.0f,
                        cn.nukkit.network.protocol.types.camera.CameraEase.SPRING)),
                java.util.List.of(new CameraSplineInstruction.SplineRotationOption(new Vector3f(10f, 20f, 30f), 0.25f,
                        cn.nukkit.network.protocol.types.camera.CameraEase.EASE_IN_QUAD)),
                "main_menu", true));
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.CameraInstructionPacket.class);

        var cbSpline = cbPacket.getSplineInstruction();
        assertNotNull(cbSpline);
        assertEquals(2.0f, cbSpline.getTotalTime(), 0.001f);
        assertEquals(1, cbSpline.getProgressKeyFrames().size());
        var cbProgress = cbSpline.getProgressKeyFrames().get(0);
        assertEquals(0.5f, cbProgress.getValue(), 0.001f);
        assertEquals(1.0f, cbProgress.getTime(), 0.001f);
        var cbRotation = cbSpline.getRotationOption().get(0);
        assertEquals(10.0f, cbRotation.getKeyFrameValues().getX(), 0.001f);
        assertEquals(0.25f, cbRotation.getKeyFrameTimes(), 0.001f);
        if (protocolVersion >= ProtocolInfo.v1_26_0) {
            // v924+ carries eases plus identifier/json; string vs byte is verified byte-for-byte by crossDecode
            assertEquals(org.cloudburstmc.protocol.bedrock.data.camera.CameraEase.SPRING, cbProgress.getEase());
            assertEquals(org.cloudburstmc.protocol.bedrock.data.camera.CameraEase.EASE_IN_QUAD, cbRotation.getEase());
            assertEquals("main_menu", cbSpline.getSplineIdentifier());
            assertTrue(cbSpline.isLoadFromJson());
        }
    }

    @ParameterizedTest(name = "CameraInstructionPacket v{0} (fade)")
    @MethodSource("versionsFromV630")
    void testCameraInstructionPacketFade(int protocolVersion) {
        var nukkitPacket = new CameraInstructionPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.setFadeInstruction(new CameraFadeInstruction(
                new CameraFadeInstruction.TimeData(1.0f, 2.0f, 1.0f),
                new Color(255, 0, 0)
        ));
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.CameraInstructionPacket.class);

        assertNotNull(cbPacket.getFadeInstruction());
    }

    // ==================== DebugDrawerPacket ====================

    static Stream<Arguments> versionsFrom859() {
        return filteredVersions(859);
    }

    @ParameterizedTest(name = "DebugDrawerPacket v{0} (empty shapes)")
    @MethodSource("versionsFrom818")
    void testDebugDrawerPacketEmpty(int protocolVersion) {
        var nukkitPacket = new DebugDrawerPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        // empty shapes list
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.DebugDrawerPacket.class);

        assertTrue(cbPacket.getShapes().isEmpty());
    }

    @ParameterizedTest(name = "DebugDrawerPacket v{0} (text shape, v859+)")
    @MethodSource("versionsFrom859")
    void testDebugDrawerPacketTextShape(int protocolVersion) {
        var nukkitPacket = new DebugDrawerPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        var textShape = new cn.nukkit.network.protocol.types.debugshape.DebugText(
                1L, 0,
                new Vector3f(10.0f, 20.0f, 30.0f),
                1.0f,
                null, // rotation
                null, // totalTimeLeft
                new Color(255, 0, 0),
                "hello"
        );
        nukkitPacket.shapes.add(textShape);
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.DebugDrawerPacket.class);

        assertEquals(1, cbPacket.getShapes().size());
        var cbShape = cbPacket.getShapes().get(0);
        assertInstanceOf(org.cloudburstmc.protocol.bedrock.data.debugshape.DebugText.class, cbShape);
        assertEquals("hello", ((org.cloudburstmc.protocol.bedrock.data.debugshape.DebugText) cbShape).getText());
    }

    /**
     * v1001 (1.26.30) introduced four new debug shape types. The CB DebugDrawerSerializer_v1001
     * only writes these shapes for v1001+, so restrict tests to that version.
     */
    static Stream<Arguments> versionsAtV1_26_30() {
        return Stream.of(Arguments.of(ProtocolInfo.v1_26_30));
    }

    @ParameterizedTest(name = "DebugDrawerPacket v{0} (cylinder shape)")
    @MethodSource("versionsAtV1_26_30")
    void testDebugDrawerPacketCylinderShape(int protocolVersion) {
        var nukkitPacket = new DebugDrawerPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.shapes.add(new cn.nukkit.network.protocol.types.debugshape.DebugCylinder(
                1L, 0,
                new Vector3f(10.0f, 20.0f, 30.0f),
                1.0f, null, null,
                new Color(255, 0, 0),
                new Vector2f(2.0f, 3.0f),
                new Vector2f(4.0f, 5.0f),
                6.0f, 16
        ));
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket, org.cloudburstmc.protocol.bedrock.packet.DebugDrawerPacket.class);

        assertEquals(1, cbPacket.getShapes().size());
        var cbShape = cbPacket.getShapes().get(0);
        assertInstanceOf(org.cloudburstmc.protocol.bedrock.data.debugshape.DebugCylinder.class, cbShape);
        var cylinder = (org.cloudburstmc.protocol.bedrock.data.debugshape.DebugCylinder) cbShape;
        assertEquals(2.0f, cylinder.getRadiusX().getX(), 0.001f);
        assertEquals(3.0f, cylinder.getRadiusX().getY(), 0.001f);
        assertEquals(4.0f, cylinder.getRadiusZ().getX(), 0.001f);
        assertEquals(5.0f, cylinder.getRadiusZ().getY(), 0.001f);
        assertEquals(6.0f, cylinder.getHeight(), 0.001f);
        assertEquals(16, cylinder.getSegments());
    }

    @ParameterizedTest(name = "DebugDrawerPacket v{0} (pyramid shape with depth)")
    @MethodSource("versionsAtV1_26_30")
    void testDebugDrawerPacketPyramidShapeWithDepth(int protocolVersion) {
        var nukkitPacket = new DebugDrawerPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.shapes.add(new cn.nukkit.network.protocol.types.debugshape.DebugPyramid(
                1L, 0,
                new Vector3f(10.0f, 20.0f, 30.0f),
                1.0f, null, null,
                new Color(0, 255, 0),
                2.0f, 3.0f, 4.0f
        ));
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket, org.cloudburstmc.protocol.bedrock.packet.DebugDrawerPacket.class);

        assertEquals(1, cbPacket.getShapes().size());
        var cbShape = cbPacket.getShapes().get(0);
        assertInstanceOf(org.cloudburstmc.protocol.bedrock.data.debugshape.DebugPyramid.class, cbShape);
        var pyramid = (org.cloudburstmc.protocol.bedrock.data.debugshape.DebugPyramid) cbShape;
        assertEquals(2.0f, pyramid.getWidth(), 0.001f);
        assertEquals(3.0f, pyramid.getDepth(), 0.001f);
        assertEquals(4.0f, pyramid.getHeight(), 0.001f);
    }

    @ParameterizedTest(name = "DebugDrawerPacket v{0} (pyramid shape without depth)")
    @MethodSource("versionsAtV1_26_30")
    void testDebugDrawerPacketPyramidShapeWithoutDepth(int protocolVersion) {
        var nukkitPacket = new DebugDrawerPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.shapes.add(new cn.nukkit.network.protocol.types.debugshape.DebugPyramid(
                1L, 0,
                new Vector3f(10.0f, 20.0f, 30.0f),
                1.0f, null, null,
                new Color(0, 255, 0),
                2.0f, null, 4.0f
        ));
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket, org.cloudburstmc.protocol.bedrock.packet.DebugDrawerPacket.class);

        assertEquals(1, cbPacket.getShapes().size());
        var cbShape = cbPacket.getShapes().get(0);
        assertInstanceOf(org.cloudburstmc.protocol.bedrock.data.debugshape.DebugPyramid.class, cbShape);
        var pyramid = (org.cloudburstmc.protocol.bedrock.data.debugshape.DebugPyramid) cbShape;
        assertEquals(2.0f, pyramid.getWidth(), 0.001f);
        assertNull(pyramid.getDepth(), "depth should be absent on the wire when null");
        assertEquals(4.0f, pyramid.getHeight(), 0.001f);
    }

    @ParameterizedTest(name = "DebugDrawerPacket v{0} (ellipsoid shape)")
    @MethodSource("versionsAtV1_26_30")
    void testDebugDrawerPacketEllipsoidShape(int protocolVersion) {
        var nukkitPacket = new DebugDrawerPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.shapes.add(new cn.nukkit.network.protocol.types.debugshape.DebugEllipsoid(
                1L, 0,
                new Vector3f(10.0f, 20.0f, 30.0f),
                1.0f, null, null,
                new Color(0, 0, 255),
                new Vector3f(1.0f, 2.0f, 3.0f),
                24
        ));
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket, org.cloudburstmc.protocol.bedrock.packet.DebugDrawerPacket.class);

        assertEquals(1, cbPacket.getShapes().size());
        var cbShape = cbPacket.getShapes().get(0);
        assertInstanceOf(org.cloudburstmc.protocol.bedrock.data.debugshape.DebugEllipsoid.class, cbShape);
        var ellipsoid = (org.cloudburstmc.protocol.bedrock.data.debugshape.DebugEllipsoid) cbShape;
        assertEquals(1.0f, ellipsoid.getRadii().getX(), 0.001f);
        assertEquals(2.0f, ellipsoid.getRadii().getY(), 0.001f);
        assertEquals(3.0f, ellipsoid.getRadii().getZ(), 0.001f);
        assertEquals(24, ellipsoid.getSegments());
    }

    @ParameterizedTest(name = "DebugDrawerPacket v{0} (cone shape)")
    @MethodSource("versionsAtV1_26_30")
    void testDebugDrawerPacketConeShape(int protocolVersion) {
        var nukkitPacket = new DebugDrawerPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.shapes.add(new cn.nukkit.network.protocol.types.debugshape.DebugCone(
                1L, 0,
                new Vector3f(10.0f, 20.0f, 30.0f),
                1.0f, null, null,
                new Color(255, 255, 0),
                new Vector2f(2.0f, 3.0f),
                4.0f, 12
        ));
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket, org.cloudburstmc.protocol.bedrock.packet.DebugDrawerPacket.class);

        assertEquals(1, cbPacket.getShapes().size());
        var cbShape = cbPacket.getShapes().get(0);
        assertInstanceOf(org.cloudburstmc.protocol.bedrock.data.debugshape.DebugCone.class, cbShape);
        var cone = (org.cloudburstmc.protocol.bedrock.data.debugshape.DebugCone) cbShape;
        assertEquals(2.0f, cone.getRadii().getX(), 0.001f);
        assertEquals(3.0f, cone.getRadii().getY(), 0.001f);
        assertEquals(4.0f, cone.getHeight(), 0.001f);
        assertEquals(12, cone.getSegments());
    }

    // ==================== AvailableCommandsPacket ====================

    static Stream<Arguments> versionsFrom313() {
        return filteredVersions(313);
    }

    @ParameterizedTest(name = "AvailableCommandsPacket v{0} (empty)")
    @MethodSource("versionsFrom313")
    void testAvailableCommandsPacketEmpty(int protocolVersion) {
        var nukkitPacket = new AvailableCommandsPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);
        nukkitPacket.commands = java.util.Collections.emptyMap();
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.AvailableCommandsPacket.class);

        assertTrue(cbPacket.getCommands().isEmpty());
    }

    // ==================== InventoryTransactionPacket ====================
    // Skipped: Nukkit writes hasNetworkIds as a separate boolean for all protocol >= 407,
    // but CB Protocol v407 serializer embeds network ID handling inside readInventoryActions().
    // The encoding formats are incompatible for cross-decode testing.

    @SuppressWarnings("unchecked")
    private static <T> T readField(Object instance, String fieldName, Class<T> type) {
        try {
            var field = instance.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            return (T) field.get(instance);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Failed to read field " + fieldName, e);
        }
    }

    // ==================== v944 Packets ====================

    static Stream<Arguments> versionsFrom944() {
        return filteredVersions(ProtocolInfo.v1_26_10);
    }

    // ==================== LocatorBarPacket ====================

    @ParameterizedTest(name = "LocatorBarPacket v{0}")
    @MethodSource("versionsFrom944")
    void testLocatorBarPacket(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.LocatorBarPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);

        var waypoint = new cn.nukkit.network.protocol.types.LocatorBarWaypoint();
        waypoint.updateFlag = 1;
        waypoint.visible = true;
        waypoint.worldPosition = new cn.nukkit.network.protocol.types.LocatorBarWaypoint.WorldPosition(
                new Vector3f(100.5f, 64.0f, 200.5f), 0);
        waypoint.textureId = 5;
        waypoint.color = Color.RED;
        waypoint.clientPositionAuthority = false;
        waypoint.entityUniqueId = null;

        nukkitPacket.waypoints.add(new cn.nukkit.network.protocol.LocatorBarPacket.Payload(
                cn.nukkit.network.protocol.LocatorBarPacket.Action.ADD,
                UUID.fromString("12345678-1234-1234-1234-123456789abc"),
                waypoint));
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.LocatorBarPacket.class);

        assertEquals(1, cbPacket.getWaypoints().size());
        var cbWaypoint = cbPacket.getWaypoints().get(0);
        assertEquals(org.cloudburstmc.protocol.bedrock.packet.LocatorBarPacket.Action.ADD, cbWaypoint.getActionFlag());
        assertEquals(UUID.fromString("12345678-1234-1234-1234-123456789abc"), cbWaypoint.getGroupHandle());
        assertEquals(1, cbWaypoint.getWaypoint().getUpdateFlag());
        assertTrue(cbWaypoint.getWaypoint().getVisible());
        assertEquals(100.5f, cbWaypoint.getWaypoint().getWorldPosition().getPosition().getX(), 0.001f);
        assertEquals(64.0f, cbWaypoint.getWaypoint().getWorldPosition().getPosition().getY(), 0.001f);
        assertEquals(200.5f, cbWaypoint.getWaypoint().getWorldPosition().getPosition().getZ(), 0.001f);
    }

    @ParameterizedTest(name = "LocatorBarPacket REMOVE v{0}")
    @MethodSource("versionsFrom944")
    void testLocatorBarPacketRemove(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.LocatorBarPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);

        var waypoint = new cn.nukkit.network.protocol.types.LocatorBarWaypoint();
        waypoint.updateFlag = 0;

        nukkitPacket.waypoints.add(new cn.nukkit.network.protocol.LocatorBarPacket.Payload(
                cn.nukkit.network.protocol.LocatorBarPacket.Action.REMOVE,
                UUID.fromString("00000000-0000-0000-0000-000000000001"),
                waypoint));
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.LocatorBarPacket.class);

        assertEquals(1, cbPacket.getWaypoints().size());
        assertEquals(org.cloudburstmc.protocol.bedrock.packet.LocatorBarPacket.Action.REMOVE,
                cbPacket.getWaypoints().get(0).getActionFlag());
    }

    // ==================== SyncWorldClocksPacket ====================

    @ParameterizedTest(name = "SyncWorldClocksPacket SyncState v{0}")
    @MethodSource("versionsFrom944")
    void testSyncWorldClocksPacketSyncState(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.SyncWorldClocksPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);

        java.util.List<cn.nukkit.network.protocol.types.clock.SyncWorldClockStateData> clockData = new java.util.ArrayList<>();
        clockData.add(new cn.nukkit.network.protocol.types.clock.SyncWorldClockStateData(1, 6000, false));
        clockData.add(new cn.nukkit.network.protocol.types.clock.SyncWorldClockStateData(2, 12000, true));

        nukkitPacket.data = new cn.nukkit.network.protocol.types.clock.SyncStateData(clockData);
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.SyncWorldClocksPacket.class);

        assertNotNull(cbPacket.getData());
        assertTrue(cbPacket.getData() instanceof org.cloudburstmc.protocol.bedrock.data.clock.SyncStateData);
        var syncData = (org.cloudburstmc.protocol.bedrock.data.clock.SyncStateData) cbPacket.getData();
        assertEquals(2, syncData.getClockData().size());
        assertEquals(1, syncData.getClockData().get(0).getClockId());
        assertEquals(6000, syncData.getClockData().get(0).getTime());
        assertFalse(syncData.getClockData().get(0).isPaused());
        assertEquals(2, syncData.getClockData().get(1).getClockId());
        assertEquals(12000, syncData.getClockData().get(1).getTime());
        assertTrue(syncData.getClockData().get(1).isPaused());
    }

    // ==================== ClientboundAttributeLayerSyncPacket ====================

    @ParameterizedTest(name = "ClientboundAttributeLayerSyncPacket UpdateLayers v{0}")
    @MethodSource("versionsFrom944")
    void testClientboundAttributeLayerSyncPacketUpdateLayers(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.ClientboundAttributeLayerSyncPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);

        var settings = new cn.nukkit.network.protocol.types.attributelayer.AttributeLayerSettings(
                1,
                new cn.nukkit.network.protocol.types.attributelayer.AttributeLayerSettings.FloatWeight(0.5f),
                true,
                false
        );

        var boolAttr = new cn.nukkit.network.protocol.types.attributelayer.BoolAttributeData(
                true,
                cn.nukkit.network.protocol.types.attributelayer.BoolAttributeData.Operation.OVERRIDE
        );

        var envAttr = new cn.nukkit.network.protocol.types.attributelayer.EnvironmentAttributeData(
                "test_attribute",
                null,
                boolAttr,
                null,
                0,
                100,
                cn.nukkit.network.protocol.types.attributelayer.EnvironmentAttributeData.CameraEase.LINEAR
        );

        var layerData = new cn.nukkit.network.protocol.types.attributelayer.AttributeLayerData(
                "test_layer",
                0,
                settings,
                java.util.Collections.singletonList(envAttr)
        );

        nukkitPacket.data = new cn.nukkit.network.protocol.types.attributelayer.UpdateAttributeLayersData(
                java.util.Collections.singletonList(layerData));
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.ClientboundAttributeLayerSyncPacket.class);

        assertNotNull(cbPacket.getData());
        assertTrue(cbPacket.getData() instanceof org.cloudburstmc.protocol.bedrock.data.attributelayer.UpdateAttributeLayersData);
    }

    @ParameterizedTest(name = "ClientboundAttributeLayerSyncPacket RemoveEnvAttrs v{0}")
    @MethodSource("versionsFrom944")
    void testClientboundAttributeLayerSyncPacketRemoveEnvAttrs(int protocolVersion) {
        var nukkitPacket = new cn.nukkit.network.protocol.ClientboundAttributeLayerSyncPacket();
        nukkitPacket.protocol = protocolVersion;
        nukkitPacket.gameVersion = cn.nukkit.GameVersion.byProtocol(protocolVersion, false);

        nukkitPacket.data = new cn.nukkit.network.protocol.types.attributelayer.RemoveEnvironmentAttributesData(
                "test_layer",
                0,
                java.util.Arrays.asList("attr1", "attr2")
        );
        nukkitPacket.encode();

        var cbPacket = crossDecode(nukkitPacket,
                org.cloudburstmc.protocol.bedrock.packet.ClientboundAttributeLayerSyncPacket.class);

        assertNotNull(cbPacket.getData());
        assertTrue(cbPacket.getData() instanceof org.cloudburstmc.protocol.bedrock.data.attributelayer.RemoveEnvironmentAttributesData);
    }
}
