package cn.nukkit.level;

import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.network.protocol.LevelSoundEventPacketV1;
import cn.nukkit.network.protocol.LevelSoundEventPacketV2;
import cn.nukkit.network.protocol.ProtocolInfo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LevelSoundEventLegacyTest {

    @Test
    void entityIdentifiersMapToFullIdsAndBack() {
        assertEquals(4874, LevelSoundEventLegacy.fullEntityId("minecraft:chicken"));
        assertEquals("minecraft:chicken", LevelSoundEventLegacy.entityIdentifier(4874));
        assertEquals(1, LevelSoundEventLegacy.fullEntityId(":"));
        assertEquals(":", LevelSoundEventLegacy.entityIdentifier(1));
    }

    @Test
    void v1ShortEntityIdIsConvertedToFullId() {
        assertEquals("minecraft:chicken", LevelSoundEventLegacy.entityIdentifierFromV1Pitch(10));
        assertEquals("minecraft:chicken", LevelSoundEventLegacy.entityIdentifierFromV1Pitch(4874));

        LevelSoundEventPacketV1 client = new LevelSoundEventPacketV1();
        client.protocol = ProtocolInfo.v1_7_0;
        client.sound = LevelSoundEventPacket.SOUND_AMBIENT;
        client.pitch = 10;
        client.extraData = -1;

        LevelSoundEventPacket canonical = LevelSoundEventLegacy.normalize(client);
        assertNotNull(canonical);
        assertEquals("minecraft:chicken", canonical.entityIdentifier);

        LevelSoundEventPacketV1 target = assertInstanceOf(LevelSoundEventPacketV1.class,
                LevelSoundEventLegacy.forProtocol(canonical, ProtocolInfo.v1_7_0));
        assertEquals(4874, target.pitch);
    }

    @Test
    void modernSoundIsConvertedForEveryProtocolFamily() {
        LevelSoundEventPacket source = modernSound();
        LevelSoundEventPacket canonical = LevelSoundEventLegacy.normalize(source);

        LevelSoundEventPacket v1 = LevelSoundEventLegacy.forProtocol(canonical, ProtocolInfo.v1_7_0);
        LevelSoundEventPacketV1 legacyV1 = assertInstanceOf(LevelSoundEventPacketV1.class, v1);
        assertEquals(4874, legacyV1.pitch);
        assertEquals(-1, legacyV1.extraData);
        assertEquals(source.x, legacyV1.x);
        assertEquals(source.y, legacyV1.y);
        assertEquals(source.z, legacyV1.z);
        assertTrue(legacyV1.isBabyMob);
        assertTrue(legacyV1.isGlobal);

        LevelSoundEventPacket v2 = LevelSoundEventLegacy.forProtocol(canonical, ProtocolInfo.v1_8_0);
        LevelSoundEventPacketV2 legacyV2 = assertInstanceOf(LevelSoundEventPacketV2.class, v2);
        assertEquals(source.sound, legacyV2.sound);
        assertEquals("minecraft:chicken", legacyV2.entityIdentifier);
        assertEquals(-1, legacyV2.extraData);

        assertSame(canonical, LevelSoundEventLegacy.forProtocol(canonical, ProtocolInfo.v1_9_0));
    }

    @Test
    void v1SoundMappingAndEntityIdentifierRoundTrip() {
        LevelSoundEventPacket source = modernSound();
        LevelSoundEventPacket canonical = LevelSoundEventLegacy.normalize(source);

        LevelSoundEventPacketV1 v1 = assertInstanceOf(LevelSoundEventPacketV1.class,
                LevelSoundEventLegacy.forProtocol(canonical, ProtocolInfo.v1_1_0));
        assertEquals(9, v1.sound, "ambient is legacy sound index 9 in 1.1");
        assertEquals(4874, v1.pitch);

        LevelSoundEventPacket normalized = LevelSoundEventLegacy.normalize(v1);
        assertNotNull(normalized);
        assertEquals(source.sound, normalized.sound);
        assertEquals("minecraft:chicken", normalized.entityIdentifier);
        assertEquals(source.x, normalized.x);
        assertEquals(source.y, normalized.y);
        assertEquals(source.z, normalized.z);
        assertEquals(source.extraData, normalized.extraData);
    }

    @Test
    void v1ClientPayloadRestoresEntityIdentifierAndNotePitch() {
        LevelSoundEventPacketV1 ambient = new LevelSoundEventPacketV1();
        ambient.protocol = ProtocolInfo.v1_1_0;
        ambient.sound = 9;
        ambient.x = 1.5f;
        ambient.y = 64.0f;
        ambient.z = -2.5f;
        ambient.extraData = -1;
        ambient.pitch = 4874;
        ambient.isBabyMob = true;

        LevelSoundEventPacket normalized = LevelSoundEventLegacy.normalize(ambient);
        assertNotNull(normalized);
        assertEquals(LevelSoundEventPacket.SOUND_AMBIENT, normalized.sound);
        assertEquals("minecraft:chicken", normalized.entityIdentifier);
        assertEquals(-1, normalized.extraData);
        assertTrue(normalized.isBabyMob);

        LevelSoundEventPacketV1 note = new LevelSoundEventPacketV1();
        note.protocol = ProtocolInfo.v1_7_0;
        note.sound = LevelSoundEventPacket.SOUND_NOTE;
        note.extraData = 0;
        note.pitch = 12;

        LevelSoundEventPacket normalizedNote = LevelSoundEventLegacy.normalize(note);
        assertNotNull(normalizedNote);
        assertEquals(LevelSoundEventPacket.SOUND_NOTE, normalizedNote.sound);

        LevelSoundEventPacketV1 roundTrip = assertInstanceOf(LevelSoundEventPacketV1.class,
                LevelSoundEventLegacy.forProtocol(normalizedNote, ProtocolInfo.v1_7_0));
        assertEquals(note.extraData, roundTrip.extraData);
        assertEquals(note.pitch, roundTrip.pitch);
    }

    @Test
    void v2ClientPayloadIsNormalized() {
        LevelSoundEventPacketV2 legacy = new LevelSoundEventPacketV2();
        legacy.protocol = ProtocolInfo.v1_8_0;
        legacy.sound = LevelSoundEventPacket.SOUND_AMBIENT;
        legacy.x = 1.5f;
        legacy.y = 64.0f;
        legacy.z = -2.5f;
        legacy.extraData = 17;
        legacy.entityIdentifier = "minecraft:chicken";
        legacy.isBabyMob = true;
        legacy.isGlobal = true;

        LevelSoundEventPacket normalized = LevelSoundEventLegacy.normalize(legacy);
        assertNotNull(normalized);
        assertEquals(LevelSoundEventPacket.SOUND_AMBIENT, normalized.sound);
        assertEquals("minecraft:chicken", normalized.entityIdentifier);
        assertEquals(17, normalized.extraData);
        assertTrue(normalized.isBabyMob);
        assertTrue(normalized.isGlobal);
    }

    @Test
    void legacyPitchNoteDataUsesCurrentInstrumentOrder() {
        assertEquals((6 << 8) | 12, LevelSoundEventLegacy.modernNoteExtraData(5, 12));

        LevelSoundEventPacket modern = new LevelSoundEventPacket();
        modern.sound = LevelSoundEventPacket.SOUND_NOTE;
        modern.extraData = (6 << 8) | 12;
        modern.x = 1.5f;
        modern.y = 64.0f;
        modern.z = -2.5f;

        LevelSoundEventPacketV1 legacy = assertInstanceOf(LevelSoundEventPacketV1.class,
                LevelSoundEventLegacy.forProtocol(LevelSoundEventLegacy.normalize(modern), ProtocolInfo.v1_7_0));
        assertEquals(5, legacy.extraData);
        assertEquals(12, legacy.pitch);
    }

    private static LevelSoundEventPacket modernSound() {
        LevelSoundEventPacket packet = new LevelSoundEventPacket();
        packet.sound = LevelSoundEventPacket.SOUND_AMBIENT;
        packet.x = 1.5f;
        packet.y = 64.0f;
        packet.z = -2.5f;
        packet.extraData = -1;
        packet.entityIdentifier = "minecraft:chicken";
        packet.isBabyMob = true;
        packet.isGlobal = true;
        return packet;
    }
}
