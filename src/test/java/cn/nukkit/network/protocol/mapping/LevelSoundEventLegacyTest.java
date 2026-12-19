package cn.nukkit.network.protocol.mapping;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.network.protocol.LevelSoundEventPacketV1;
import cn.nukkit.network.protocol.LevelSoundEventPacketV2;
import cn.nukkit.network.protocol.ProtocolInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LevelSoundEventLegacyTest {

    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    @Test
    void entityIdentifiersMapToFullIdsAndBack() {
        assertEquals(4874, LevelSoundEventLegacy.fullEntityId("minecraft:chicken"));
        assertEquals("minecraft:chicken", LevelSoundEventLegacy.entityIdentifierFromV1Pitch(4874));
        assertEquals(307, LevelSoundEventLegacy.fullEntityId("minecraft:npc"));
        assertEquals("minecraft:npc", LevelSoundEventLegacy.entityIdentifierFromV1Pitch(307));
        assertEquals(1, LevelSoundEventLegacy.fullEntityId(":"));
        assertEquals(":", LevelSoundEventLegacy.entityIdentifierFromV1Pitch(1));
    }

    @Test
    void v1EntityIdsUsePreOneEightActorTypeValues() {
        assertEquals(33753888, LevelSoundEventLegacy.fullEntityId("minecraft:zombie"));
        assertEquals("minecraft:zombie", LevelSoundEventLegacy.entityIdentifierFromV1Pitch(33753888));
        assertEquals("minecraft:zombie", LevelSoundEventLegacy.entityIdentifierFromV1Pitch(32));
        assertEquals(783, LevelSoundEventLegacy.fullEntityId("minecraft:villager"));
        assertEquals("minecraft:villager", LevelSoundEventLegacy.entityIdentifierFromV1Pitch(783));
        assertEquals(50531182, LevelSoundEventLegacy.fullEntityId("minecraft:drowned"));
        assertEquals(35740442, LevelSoundEventLegacy.fullEntityId("minecraft:skeleton_horse"));

        LevelSoundEventPacketV1 client = new LevelSoundEventPacketV1();
        client.protocol = ProtocolInfo.v1_7_0;
        client.sound = LevelSoundEventPacket.SOUND_AMBIENT;
        client.pitch = 33753888;
        client.extraData = -1;

        LevelSoundEventPacket normalized = LevelSoundEventLegacy.normalize(client);
        assertNotNull(normalized);
        assertEquals("minecraft:zombie", normalized.entityIdentifier);

        LevelSoundEventPacket canonical = new LevelSoundEventPacket();
        canonical.sound = LevelSoundEventPacket.SOUND_AMBIENT;
        canonical.entityIdentifier = "minecraft:zombie";
        LevelSoundEventPacketV1 target = assertInstanceOf(LevelSoundEventPacketV1.class,
                LevelSoundEventLegacy.forProtocol(canonical, ProtocolInfo.v1_7_0));
        assertEquals(33753888, target.pitch);
    }

    @Test
    void soundDefaultMapsForEveryLegacyFamily() {
        int[][] cases = {
                {ProtocolInfo.v1_1_0, 106},
                {ProtocolInfo.v1_2_0, 161},
                {ProtocolInfo.v1_2_5_11, 166},
                {ProtocolInfo.v1_2_5, 166},
                {ProtocolInfo.v1_2_6, 166},
                {ProtocolInfo.v1_2_7, 166},
                {ProtocolInfo.v1_2_10, 166},
                {ProtocolInfo.v1_2_13, 178},
                {ProtocolInfo.v1_2_13_11, 178},
        };
        for (int[] testCase : cases) {
            int protocol = testCase[0];
            int legacySound = testCase[1];
            LevelSoundEventPacketV1 out = assertInstanceOf(LevelSoundEventPacketV1.class,
                    LevelSoundEventLegacy.forProtocol(defaultPacket(), protocol));
            assertEquals(legacySound, out.sound, "protocol " + protocol);

            LevelSoundEventPacketV1 in = new LevelSoundEventPacketV1();
            in.protocol = protocol;
            in.sound = legacySound;
            LevelSoundEventPacket normalized = LevelSoundEventLegacy.normalize(in);
            assertNotNull(normalized, "protocol " + protocol);
            assertEquals(LevelSoundEventPacket.SOUND_DEFAULT, normalized.sound);
        }
    }

    @Test
    void legacySoundTablesFollowHistoricalNumbering() {
        assertEquals(9, v1Sound(LevelSoundEventPacket.SOUND_AMBIENT, ProtocolInfo.v1_1_0));
        assertEquals(10, v1Sound(LevelSoundEventPacket.SOUND_AMBIENT, ProtocolInfo.v1_2_0));
        assertEquals(72, v1Sound(LevelSoundEventPacket.SOUND_NOTE, ProtocolInfo.v1_1_0));
        assertEquals(77, v1Sound(LevelSoundEventPacket.SOUND_NOTE, ProtocolInfo.v1_2_0));
        assertEquals(78, v1Sound(LevelSoundEventPacket.SOUND_NOTE, ProtocolInfo.v1_2_5));
        assertEquals(81, v1Sound(LevelSoundEventPacket.SOUND_NOTE, ProtocolInfo.v1_2_13));
        assertEquals(103, v1Sound(LevelSoundEventPacket.SOUND_GUARDIAN_FLOP, ProtocolInfo.v1_2_0));
        assertEquals(104, v1Sound(LevelSoundEventPacket.SOUND_GUARDIAN_FLOP, ProtocolInfo.v1_2_5));
    }

    @Test
    void stopRecordMapsThroughLegacyGaps() {
        assertEquals(102, v1Sound(LevelSoundEventPacket.SOUND_STOP_RECORD, ProtocolInfo.v1_2_0));
        assertEquals(103, v1Sound(LevelSoundEventPacket.SOUND_STOP_RECORD, ProtocolInfo.v1_2_5));
        assertEquals(113, v1Sound(LevelSoundEventPacket.SOUND_STOP_RECORD, ProtocolInfo.v1_2_13));
        assertEquals(113, v1Sound(LevelSoundEventPacket.SOUND_STOP_RECORD, ProtocolInfo.v1_2_13_11));

        LevelSoundEventPacket normalized = LevelSoundEventLegacy.normalize(v1Packet(ProtocolInfo.v1_2_0, 102));
        assertNotNull(normalized);
        assertEquals(LevelSoundEventPacket.SOUND_STOP_RECORD, normalized.sound);
        normalized = LevelSoundEventLegacy.normalize(v1Packet(ProtocolInfo.v1_2_5, 103));
        assertNotNull(normalized);
        assertEquals(LevelSoundEventPacket.SOUND_STOP_RECORD, normalized.sound);
    }

    @Test
    void oneTwoThirteenUsesItsOwnSoundRange() {
        assertNull(LevelSoundEventLegacy.forProtocol(
                packet(LevelSoundEventPacket.SOUND_ITEM_TRIDENT_HIT), ProtocolInfo.v1_2_13));
        assertNull(LevelSoundEventLegacy.forProtocol(
                packet(LevelSoundEventPacket.SOUND_IMITATE_ENDERMITE), ProtocolInfo.v1_2_13));
        assertNull(LevelSoundEventLegacy.normalize(v1Packet(ProtocolInfo.v1_2_13, 179)));

        LevelSoundEventPacketV1 ambient = assertInstanceOf(LevelSoundEventPacketV1.class,
                LevelSoundEventLegacy.forProtocol(packet(LevelSoundEventPacket.SOUND_AMBIENT), ProtocolInfo.v1_2_13_11));
        assertEquals(LevelSoundEventPacket.SOUND_AMBIENT, ambient.sound);
    }

    @Test
    void v1IdentityProtocolsRejectUnsupportedSounds() {
        assertEquals(238, v1Sound(LevelSoundEventPacket.SOUND_SWOOP, ProtocolInfo.v1_7_0));
        assertNull(LevelSoundEventLegacy.forProtocol(
                packet(LevelSoundEventPacket.SOUND_BLOCK_BAMBOO_SAPLING_PLACE), ProtocolInfo.v1_7_0));
        assertNull(LevelSoundEventLegacy.normalize(v1Packet(ProtocolInfo.v1_7_0, 239)));

        assertEquals(213, v1Sound(LevelSoundEventPacket.SOUND_BUCKET_EMPTY_FISH, ProtocolInfo.v1_4_0));
        assertNull(LevelSoundEventLegacy.forProtocol(
                packet(LevelSoundEventPacket.SOUND_BUBBLE_UP), ProtocolInfo.v1_4_0));
        assertNull(LevelSoundEventLegacy.normalize(v1Packet(ProtocolInfo.v1_4_0, 214)));
        assertNull(LevelSoundEventLegacy.forProtocol(
                packet(LevelSoundEventPacket.SOUND_BLOCK_FLETCHING_TABLE_USE), ProtocolInfo.v1_7_0));
        assertNull(LevelSoundEventLegacy.forProtocol(
                packet(LevelSoundEventPacket.SOUND_LT_REACTION_GLOW_STICK), ProtocolInfo.v1_7_0));
        assertNull(LevelSoundEventLegacy.forProtocol(
                packet(LevelSoundEventPacket.SOUND_LT_REACTION_SALT), ProtocolInfo.v1_7_0));
        assertNull(LevelSoundEventLegacy.normalize(v1Packet(ProtocolInfo.v1_7_0, 187)));
        assertNull(LevelSoundEventLegacy.normalize(v1Packet(ProtocolInfo.v1_7_0, 195)));
        assertNull(LevelSoundEventLegacy.normalize(v1Packet(ProtocolInfo.v1_7_0, 198)));
    }

    @Test
    void v2RejectsUndefinedAndUnsupportedSounds() {
        assertNull(LevelSoundEventLegacy.normalize(v2Packet(LevelSoundEventPacket.SOUND_ITEM_SHIELD_BLOCK)));
        assertNull(LevelSoundEventLegacy.forProtocol(
                packet(LevelSoundEventPacket.SOUND_ITEM_SHIELD_BLOCK), ProtocolInfo.v1_8_0));
        assertNull(LevelSoundEventLegacy.forProtocol(
                packet(LevelSoundEventPacket.SOUND_BLOCK_FLETCHING_TABLE_USE), ProtocolInfo.v1_8_0));
        assertNull(LevelSoundEventLegacy.normalize(v2Packet(LevelSoundEventPacket.SOUND_BLOCK_FLETCHING_TABLE_USE)));

        LevelSoundEventPacketV2 highest = assertInstanceOf(LevelSoundEventPacketV2.class,
                LevelSoundEventLegacy.forProtocol(packet(LevelSoundEventPacket.SOUND_CANT_BREED), ProtocolInfo.v1_8_0));
        assertEquals(LevelSoundEventPacket.SOUND_CANT_BREED, highest.sound);
        LevelSoundEventPacket normalized = LevelSoundEventLegacy.normalize(highest);
        assertNotNull(normalized);
        assertEquals(LevelSoundEventPacket.SOUND_CANT_BREED, normalized.sound);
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

    @Test
    void blockExtraDataConvertsBetweenLegacyProtocols() {
        int runtimeId213 = GlobalBlockPalette.getOrCreateRuntimeId(GameVersion.V1_2_13, Block.STONE, 0);

        LevelSoundEventPacketV1 source = new LevelSoundEventPacketV1();
        source.protocol = ProtocolInfo.v1_2_10;
        source.gameVersion = GameVersion.V1_2_10;
        source.sound = LevelSoundEventPacket.SOUND_PLACE;
        source.extraData = Block.STONE;
        source.pitch = 1;

        LevelSoundEventPacket canonical = LevelSoundEventLegacy.normalize(source);
        assertNotNull(canonical);
        LevelSoundEventPacketV1 target = assertInstanceOf(LevelSoundEventPacketV1.class,
                LevelSoundEventLegacy.forProtocol(canonical, GameVersion.V1_2_13));
        assertEquals(LevelSoundEventPacket.SOUND_PLACE, target.sound);
        assertEquals(runtimeId213, target.extraData);

        LevelSoundEventPacketV1 reply = new LevelSoundEventPacketV1();
        reply.protocol = ProtocolInfo.v1_2_13;
        reply.gameVersion = GameVersion.V1_2_13;
        reply.sound = LevelSoundEventPacket.SOUND_PLACE;
        reply.extraData = runtimeId213;
        reply.pitch = 1;

        LevelSoundEventPacket normalized = LevelSoundEventLegacy.normalize(reply);
        assertNotNull(normalized);
        LevelSoundEventPacketV1 back = assertInstanceOf(LevelSoundEventPacketV1.class,
                LevelSoundEventLegacy.forProtocol(normalized, GameVersion.V1_2_10));
        assertEquals(Block.STONE, back.extraData);
    }

    @Test
    void blockExtraDataPreservesStateAcrossLegacyAndModernProtocols() {
        int runtimeId213 = GlobalBlockPalette.getOrCreateRuntimeId(GameVersion.V1_2_13, Block.WOOL, 3);
        int runtimeId313 = GlobalBlockPalette.getOrCreateRuntimeId(GameVersion.V1_8_0, Block.WOOL, 3);
        int runtimeIdModern = GlobalBlockPalette.getOrCreateRuntimeId(GameVersion.V1_21_130, Block.WOOL, 3);

        LevelSoundEventPacketV1 legacy = new LevelSoundEventPacketV1();
        legacy.protocol = ProtocolInfo.v1_2_13;
        legacy.gameVersion = GameVersion.V1_2_13;
        legacy.sound = LevelSoundEventPacket.SOUND_STEP;
        legacy.extraData = runtimeId213;

        LevelSoundEventPacket canonical = LevelSoundEventLegacy.normalize(legacy);
        assertNotNull(canonical);
        LevelSoundEventPacketV2 v18 = assertInstanceOf(LevelSoundEventPacketV2.class,
                LevelSoundEventLegacy.forProtocol(canonical, GameVersion.V1_8_0));
        assertEquals(runtimeId313, v18.extraData);
        LevelSoundEventPacket modern = LevelSoundEventLegacy.forProtocol(canonical, GameVersion.V1_21_130);
        assertEquals(runtimeIdModern, modern.extraData);
        assertNotSame(canonical, modern);

        LevelSoundEventPacket modernSource = new LevelSoundEventPacket();
        modernSource.protocol = ProtocolInfo.v1_21_130;
        modernSource.gameVersion = GameVersion.V1_21_130;
        modernSource.sound = LevelSoundEventPacket.SOUND_STEP;
        modernSource.extraData = runtimeIdModern;
        modernSource.entityIdentifier = ":";

        LevelSoundEventPacketV1 toOld = assertInstanceOf(LevelSoundEventPacketV1.class,
                LevelSoundEventLegacy.forProtocol(modernSource, GameVersion.V1_2_10));
        assertEquals(Block.WOOL, toOld.extraData);
    }

    @Test
    void blockExtraDataConvertsFromSixBitLegacyPalette() {
        int runtimeId388 = GlobalBlockPalette.getOrCreateRuntimeId(GameVersion.V1_13_0, Block.WOOL, 3);
        int runtimeId313 = GlobalBlockPalette.getOrCreateRuntimeId(GameVersion.V1_8_0, Block.WOOL, 3);

        LevelSoundEventPacket source = new LevelSoundEventPacket();
        source.protocol = ProtocolInfo.v1_13_0;
        source.gameVersion = GameVersion.V1_13_0;
        source.sound = LevelSoundEventPacket.SOUND_STEP;
        source.extraData = runtimeId388;
        source.entityIdentifier = ":";

        LevelSoundEventPacketV2 target = assertInstanceOf(LevelSoundEventPacketV2.class,
                LevelSoundEventLegacy.forProtocol(source, GameVersion.V1_8_0));
        assertEquals(runtimeId313, target.extraData);
    }

    @Test
    void hashedBlockExtraDataConvertsToLegacyProtocol() {
        boolean oldHashed = GlobalBlockPalette.useHashedBlockNetworkIds();
        try {
            GlobalBlockPalette.setUseHashedBlockNetworkIds(true);
            int hashId = GlobalBlockPalette.getOrCreateRuntimeId(GameVersion.V1_21_130, Block.WOOL, 3);
            assertNotEquals(GlobalBlockPalette.getOrCreateRuntimeId(GameVersion.V1_21_130, Block.WOOL, 0), hashId);

            LevelSoundEventPacket source = new LevelSoundEventPacket();
            source.protocol = ProtocolInfo.v1_21_130;
            source.gameVersion = GameVersion.V1_21_130;
            source.sound = LevelSoundEventPacket.SOUND_STEP;
            source.extraData = hashId;
            source.entityIdentifier = ":";

            LevelSoundEventPacketV1 target = assertInstanceOf(LevelSoundEventPacketV1.class,
                    LevelSoundEventLegacy.forProtocol(source, GameVersion.V1_2_10));
            assertEquals(Block.WOOL, target.extraData);
        } finally {
            GlobalBlockPalette.setUseHashedBlockNetworkIds(oldHashed);
        }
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

    private static LevelSoundEventPacket defaultPacket() {
        return packet(LevelSoundEventPacket.SOUND_DEFAULT);
    }

    private static LevelSoundEventPacket packet(int sound) {
        LevelSoundEventPacket packet = new LevelSoundEventPacket();
        packet.sound = sound;
        packet.entityIdentifier = ":";
        return packet;
    }

    private static LevelSoundEventPacketV1 v1Packet(int protocol, int sound) {
        LevelSoundEventPacketV1 packet = new LevelSoundEventPacketV1();
        packet.protocol = protocol;
        packet.sound = sound;
        return packet;
    }

    private static LevelSoundEventPacketV2 v2Packet(int sound) {
        LevelSoundEventPacketV2 packet = new LevelSoundEventPacketV2();
        packet.protocol = ProtocolInfo.v1_8_0;
        packet.sound = sound;
        return packet;
    }

    private static int v1Sound(int modernSound, int protocol) {
        LevelSoundEventPacketV1 legacy = assertInstanceOf(LevelSoundEventPacketV1.class,
                LevelSoundEventLegacy.forProtocol(packet(modernSound), protocol));
        return legacy.sound;
    }
}
