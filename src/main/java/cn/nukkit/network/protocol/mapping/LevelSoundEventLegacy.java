package cn.nukkit.network.protocol.mapping;

import cn.nukkit.GameVersion;
import cn.nukkit.block.Block;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.network.protocol.LevelSoundEventPacketV1;
import cn.nukkit.network.protocol.LevelSoundEventPacketV2;
import cn.nukkit.network.protocol.ProtocolInfo;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * 在新版音效事件表示与旧版 V1/V2 包格式之间转换。
 * <p>
 * Converts level sound events between the modern representation and the legacy
 * V1/V2 packet formats.
 */
public final class LevelSoundEventLegacy {

    private static final int DEFAULT_ENTITY_TYPE = 1;
    private static final String DEFAULT_ENTITY_IDENTIFIER = ":";
    private static final int NO_LEGACY_SOUND = -1;
    private static final int MAX_IDENTITY_SOUND_ID = 238; // 239 is UNDEFINED through 1.7
    private static final int V1_4_MAX_SOUND_ID = 213; // 214 is UNDEFINED in 1.4.0
    private static final int MAX_V2_SOUND_ID = 254; // 255 is UNDEFINED in 1.8.0

    // Legacy sound IDs are the array indexes; values are modern sound IDs.
    private static final int[] SOUND_IDS_113 = {
            0, 1, 2, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16,
            17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32,
            33, 34, 35, 36, 37, 39, 40, 41, 42, 44, 45, 46, 47, 48, 49, 50,
            51, 52, 53, 54, 55, 60, 61, 62, 63, 64, 65, 66, 67, 68, 69, 70,
            73, 74, 75, 76, 77, 78, 79, 80, 81, 82, 83, 84, 85, 86, 87, 88,
            89, 90, 91, 92, 93, 114, 115, 116, 117, 118, 119, 120, 121, 122, 123, 124,
            125, 126, 127, 129, 130, 131, 132, 133, 134, 135, 186, -1,
    };

    private static final int[] SOUND_IDS_137 = {
            0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15,
            16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31,
            32, 33, 34, 35, 36, 37, 39, 40, 41, 42, 44, 45, 46, 47, 48, 49,
            50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63, 64, 65,
            66, 67, 68, 69, 70, 73, 74, 75, 76, 77, 78, 79, 80, 81, 82, 83,
            84, 85, 86, 87, 88, 89, 90, 91, 92, 93, 101, 102, 103, 104, 105, 106,
            107, 108, 109, 110, 111, 112, 113, 114, 115, 116, 117, 118, 119, 120, 121, 122,
            123, 124, 125, 126, 127, 129, 130, 131, 132, 133, 134, 135, 136, 137, 138, 139,
            140, 141, 142, 143, 144, 145, 146, 147, 148, 149, 150, -1, 152, 153, 154, 155,
            156, 157, 158, 159, 160, 161, 162, 163, 164, 165, 166, 167, 168, 169, 170, 171,
            172, 186, -1,
    };

    private static final int[] SOUND_IDS_150 = {
            0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15,
            16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31,
            32, 33, 34, 35, 36, 37, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48,
            49, 50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63, 64,
            65, 66, 67, 68, 69, 70, 73, 74, 75, 76, 77, 78, 79, 80, 81, 82,
            83, 84, 85, 86, 87, 88, 89, 90, 91, 92, 93, 101, 102, 103, 104, 105,
            106, 107, 108, 109, 110, 111, 112, 113, 114, 115, 116, 117, 118, 119, 120, 121,
            122, 123, 124, 125, 126, 127, 129, 130, 131, 132, 133, 134, 135, 136, 137, 138,
            139, 140, 141, 142, 143, 144, 145, 146, 147, 148, 149, 150, -1, 152, 153, 154,
            155, 156, 157, 158, 159, 160, 161, 162, 163, 164, 165, 166, 167, 168, 169, 170,
            171, 172, 173, 174, 175, 176, 186, -1,
    };

    private static final int[] SOUND_IDS_223 = buildSoundIds223();

    private static final Map<Integer, Integer> SOUND_MAP_113 = buildSoundMap(SOUND_IDS_113);
    private static final Map<Integer, Integer> SOUND_MAP_137 = buildSoundMap(SOUND_IDS_137);
    private static final Map<Integer, Integer> SOUND_MAP_150 = buildSoundMap(SOUND_IDS_150);
    private static final Map<Integer, Integer> SOUND_MAP_223 = buildSoundMap(SOUND_IDS_223);

    private static final Map<String, Integer> IDENTIFIER_TO_FULL_ID;
    private static final Map<Integer, String> FULL_ID_TO_IDENTIFIER;
    private static final Map<Integer, Integer> SHORT_ID_TO_FULL_ID;

    static {
        Map<String, Integer> identifierToFullId = new HashMap<>();
        Map<Integer, String> fullIdToIdentifier = new HashMap<>();
        Map<Integer, Integer> shortIdToFullId = new HashMap<>();
        try (InputStream stream = LevelSoundEventLegacy.class.getClassLoader()
                .getResourceAsStream("entity_identifiers_id_map.json")) {
            if (stream == null) {
                throw new IllegalStateException("Missing entity_identifiers_id_map.json");
            }
            JsonObject object = JsonParser.parseReader(
                    new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
                JsonArray ids = entry.getValue().getAsJsonArray();
                if (ids.isEmpty()) {
                    continue;
                }
                int fullId = ids.get(0).getAsInt();
                int shortId = ids.size() > 1 ? ids.get(1).getAsInt() : fullId;
                identifierToFullId.put(entry.getKey(), fullId);
                fullIdToIdentifier.putIfAbsent(fullId, entry.getKey());
                shortIdToFullId.putIfAbsent(shortId, fullId);
            }
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
        IDENTIFIER_TO_FULL_ID = Map.copyOf(identifierToFullId);
        FULL_ID_TO_IDENTIFIER = Map.copyOf(fullIdToIdentifier);
        SHORT_ID_TO_FULL_ID = Map.copyOf(shortIdToFullId);
    }

    private LevelSoundEventLegacy() {
    }

    public static LevelSoundEventPacket normalize(LevelSoundEventPacket packet) {
        if (packet instanceof LevelSoundEventPacketV1 legacy) {
            return normalizeV1(legacy);
        }
        if (packet instanceof LevelSoundEventPacketV2 legacy) {
            return normalizeV2(legacy);
        }
        return packet;
    }

    static LevelSoundEventPacket forProtocol(LevelSoundEventPacket canonical, int protocol) {
        return forProtocol(canonical, protocol, GameVersion.byProtocol(protocol, false));
    }

    public static LevelSoundEventPacket forProtocol(LevelSoundEventPacket canonical, GameVersion gameVersion) {
        return forProtocol(canonical, gameVersion.getProtocol(), gameVersion);
    }

    private static LevelSoundEventPacket forProtocol(LevelSoundEventPacket canonical, int protocol, GameVersion gameVersion) {
        int extraData = convertBlockExtraData(canonical, gameVersion);
        if (protocol <= ProtocolInfo.v1_7_0) {
            LevelSoundEventPacketV1 legacy = toV1(canonical, protocol, extraData);
            if (legacy != null) {
                legacy.protocol = protocol;
            }
            return legacy;
        }
        if (protocol <= ProtocolInfo.v1_8_0) {
            LevelSoundEventPacketV2 legacy = toV2(canonical, extraData);
            if (legacy != null) {
                legacy.protocol = protocol;
            }
            return legacy;
        }
        if (extraData != canonical.extraData) {
            LevelSoundEventPacket copy = copyForTarget(canonical, extraData);
            copy.protocol = protocol;
            copy.gameVersion = gameVersion;
            return copy;
        }
        return canonical;
    }

    private static int convertBlockExtraData(LevelSoundEventPacket packet, GameVersion targetVersion) {
        if (targetVersion == null || packet.protocol == Integer.MAX_VALUE || !isBlockExtraDataSound(packet.sound)) {
            return packet.extraData;
        }
        GameVersion sourceVersion = sourceVersion(packet);
        if (sourceVersion == null || (sourceVersion.getProtocol() == targetVersion.getProtocol()
                && sourceVersion.isNetEase() == targetVersion.isNetEase())) {
            return packet.extraData;
        }
        int fullId = decodeBlockExtraData(sourceVersion, packet.extraData);
        if (fullId < 0) {
            return packet.extraData;
        }
        return encodeBlockExtraData(targetVersion, fullId);
    }

    private static GameVersion sourceVersion(LevelSoundEventPacket packet) {
        GameVersion gameVersion = packet.gameVersion;
        if (gameVersion != null && gameVersion.getProtocol() == packet.protocol) {
            return gameVersion;
        }
        return GameVersion.byProtocol(packet.protocol, false);
    }

    private static int decodeBlockExtraData(GameVersion sourceVersion, int extraData) {
        if (sourceVersion.getProtocol() <= ProtocolInfo.v1_2_10) {
            return extraData < 0 ? -1 : extraData << Block.DATA_BITS;
        }
        return GlobalBlockPalette.shouldUseHashedBlockNetworkIds(sourceVersion)
                ? GlobalBlockPalette.getLegacyFullIdFromHashId(sourceVersion, extraData)
                : GlobalBlockPalette.getLegacyFullId(sourceVersion, extraData);
    }

    private static int encodeBlockExtraData(GameVersion targetVersion, int fullId) {
        int blockId = fullId >> Block.DATA_BITS;
        if (targetVersion.getProtocol() <= ProtocolInfo.v1_2_10) {
            return blockId;
        }
        return GlobalBlockPalette.getOrCreateRuntimeId(targetVersion, blockId, fullId & Block.DATA_MASK);
    }

    // Sounds whose extraData carries a block state ID.
    private static boolean isBlockExtraDataSound(int sound) {
        return switch (sound) {
            case LevelSoundEventPacket.SOUND_ITEM_USE_ON,
                 LevelSoundEventPacket.SOUND_HIT,
                 LevelSoundEventPacket.SOUND_STEP,
                 LevelSoundEventPacket.SOUND_PLACE,
                 LevelSoundEventPacket.SOUND_HEAVY_STEP,
                 LevelSoundEventPacket.SOUND_LAND,
                 LevelSoundEventPacket.SOUND_POWER_ON,
                 LevelSoundEventPacket.SOUND_POWER_OFF,
                 LevelSoundEventPacket.SOUND_PRESSURE_PLATE_CLICK_OFF,
                 LevelSoundEventPacket.SOUND_PRESSURE_PLATE_CLICK_ON,
                 LevelSoundEventPacket.SOUND_BUTTON_CLICK_OFF,
                 LevelSoundEventPacket.SOUND_BUTTON_CLICK_ON,
                 LevelSoundEventPacket.SOUND_DOOR_OPEN,
                 LevelSoundEventPacket.SOUND_DOOR_CLOSE,
                 LevelSoundEventPacket.SOUND_TRAPDOOR_OPEN,
                 LevelSoundEventPacket.SOUND_TRAPDOOR_CLOSE,
                 LevelSoundEventPacket.SOUND_FENCE_GATE_OPEN,
                 LevelSoundEventPacket.SOUND_FENCE_GATE_CLOSE,
                 LevelSoundEventPacket.SOUND_BRUSH,
                 LevelSoundEventPacket.SOUND_BRUSH_COMPLETED,
                 LevelSoundEventPacket.SOUND_CRAFTER_CRAFT,
                 LevelSoundEventPacket.SOUND_CRAFTER_FAILED,
                 LevelSoundEventPacket.SOUND_COPPER_BULB_ON,
                 LevelSoundEventPacket.SOUND_COPPER_BULB_OFF,
                 LevelSoundEventPacket.SOUND_PLACE_ITEM,
                 LevelSoundEventPacket.SOUND_SINGLE_ITEM_SWAP,
                 LevelSoundEventPacket.SOUND_MULTI_ITEM_SWAP -> true;
            default -> false;
        };
    }

    private static LevelSoundEventPacket copyForTarget(LevelSoundEventPacket source, int extraData) {
        LevelSoundEventPacket copy = new LevelSoundEventPacket();
        copy.sound = source.sound;
        copy.x = source.x;
        copy.y = source.y;
        copy.z = source.z;
        copy.extraData = extraData;
        copy.entityIdentifier = source.entityIdentifier;
        copy.isBabyMob = source.isBabyMob;
        copy.isGlobal = source.isGlobal;
        copy.entityUniqueId = source.entityUniqueId;
        copy.fireAtPosition = source.fireAtPosition;
        return copy;
    }

    static int fullEntityId(String identifier) {
        if (identifier == null || identifier.isEmpty() || DEFAULT_ENTITY_IDENTIFIER.equals(identifier)) {
            return DEFAULT_ENTITY_TYPE;
        }
        return IDENTIFIER_TO_FULL_ID.getOrDefault(identifier, DEFAULT_ENTITY_TYPE);
    }

    public static String entityIdentifierFromV1Pitch(int pitch) {
        String identifier = FULL_ID_TO_IDENTIFIER.get(pitch);
        if (identifier != null) {
            return identifier;
        }
        Integer fullId = SHORT_ID_TO_FULL_ID.get(pitch);
        return fullId == null
                ? DEFAULT_ENTITY_IDENTIFIER
                : FULL_ID_TO_IDENTIFIER.getOrDefault(fullId, DEFAULT_ENTITY_IDENTIFIER);
    }

    public static int modernNoteExtraData(int legacyExtraData, int legacyPitch) {
        return swapNoteInstrument((legacyExtraData & 0xFF) << 8 | (legacyPitch & 0xFF));
    }

    private static LevelSoundEventPacket normalizeV1(LevelSoundEventPacketV1 legacy) {
        int sound = legacySoundToModern(legacy.sound & 0xFF, legacy.protocol);
        if (sound < 0) {
            return null;
        }

        LevelSoundEventPacket modern = new LevelSoundEventPacket();
        modern.sound = sound;
        modern.x = legacy.x;
        modern.y = legacy.y;
        modern.z = legacy.z;
        modern.isBabyMob = legacy.isBabyMob;
        modern.isGlobal = legacy.isGlobal;
        modern.entityUniqueId = legacy.entityUniqueId;
        if (sound == LevelSoundEventPacket.SOUND_NOTE) {
            int extraData = (legacy.extraData & 0xFF) << 8 | (legacy.pitch & 0xFF);
            modern.extraData = swapNoteInstrument(extraData);
            modern.entityIdentifier = DEFAULT_ENTITY_IDENTIFIER;
        } else {
            modern.extraData = legacy.extraData;
            modern.entityIdentifier = entityIdentifierFromV1Pitch(legacy.pitch);
        }
        modern.protocol = legacy.protocol;
        modern.gameVersion = legacy.gameVersion;
        return modern;
    }

    private static LevelSoundEventPacket normalizeV2(LevelSoundEventPacketV2 legacy) {
        int sound = legacy.sound & 0xFF;
        if (sound > MAX_V2_SOUND_ID || !isKnownIdentitySound(sound)) {
            return null;
        }
        LevelSoundEventPacket modern = new LevelSoundEventPacket();
        modern.sound = sound;
        modern.x = legacy.x;
        modern.y = legacy.y;
        modern.z = legacy.z;
        modern.extraData = sound == LevelSoundEventPacket.SOUND_NOTE
                ? swapNoteInstrument(legacy.extraData)
                : legacy.extraData;
        modern.entityIdentifier = legacy.entityIdentifier;
        modern.isBabyMob = legacy.isBabyMob;
        modern.isGlobal = legacy.isGlobal;
        modern.entityUniqueId = legacy.entityUniqueId;
        modern.protocol = legacy.protocol;
        modern.gameVersion = legacy.gameVersion;
        return modern;
    }

    private static LevelSoundEventPacketV1 toV1(LevelSoundEventPacket packet, int protocol, int extraData) {
        int sound = modernSoundToLegacy(packet.sound, protocol);
        if (sound < 0 || sound > 0xFF) {
            return null;
        }

        LevelSoundEventPacketV1 legacy = new LevelSoundEventPacketV1();
        legacy.sound = sound;
        legacy.x = packet.x;
        legacy.y = packet.y;
        legacy.z = packet.z;
        if (packet.sound == LevelSoundEventPacket.SOUND_NOTE) {
            int noteData = swapNoteInstrument(packet.extraData);
            legacy.extraData = noteData >> 8;
            legacy.pitch = noteData & 0xFF;
        } else {
            legacy.extraData = extraData;
            legacy.pitch = fullEntityId(packet.entityIdentifier);
        }
        legacy.isBabyMob = packet.isBabyMob;
        legacy.isGlobal = packet.isGlobal;
        return legacy;
    }

    private static LevelSoundEventPacketV2 toV2(LevelSoundEventPacket packet, int extraData) {
        if (packet.sound < 0 || packet.sound > MAX_V2_SOUND_ID || !isKnownIdentitySound(packet.sound)) {
            return null;
        }

        LevelSoundEventPacketV2 legacy = new LevelSoundEventPacketV2();
        legacy.sound = packet.sound;
        legacy.x = packet.x;
        legacy.y = packet.y;
        legacy.z = packet.z;
        legacy.extraData = packet.sound == LevelSoundEventPacket.SOUND_NOTE
                ? swapNoteInstrument(packet.extraData)
                : extraData;
        legacy.entityIdentifier = packet.entityIdentifier == null
                ? DEFAULT_ENTITY_IDENTIFIER
                : packet.entityIdentifier;
        legacy.isBabyMob = packet.isBabyMob;
        legacy.isGlobal = packet.isGlobal;
        return legacy;
    }

    private static int swapNoteInstrument(int extraData) {
        int instrument = extraData >> 8;
        int pitch = extraData & 0xFF;
        instrument = switch (instrument) {
            case 5 -> 6;
            case 6 -> 5;
            case 7 -> 8;
            case 8 -> 7;
            default -> instrument;
        };
        return instrument << 8 | pitch;
    }

    private static int legacySoundToModern(int sound, int protocol) {
        int[] soundIds = legacySoundIds(protocol);
        if (soundIds == null) {
            return sound >= 0 && sound <= maxIdentitySound(protocol) && isKnownIdentitySound(sound)
                    ? sound : NO_LEGACY_SOUND;
        }
        if (sound < 0 || sound >= soundIds.length) {
            return NO_LEGACY_SOUND;
        }
        return soundIds[sound];
    }

    private static int modernSoundToLegacy(int sound, int protocol) {
        if (sound < 0) {
            return NO_LEGACY_SOUND;
        }
        Map<Integer, Integer> soundMap = legacySoundMap(protocol);
        if (soundMap == null) {
            return sound <= maxIdentitySound(protocol) && isKnownIdentitySound(sound)
                    ? sound : NO_LEGACY_SOUND;
        }
        Integer legacy = soundMap.get(sound);
        return legacy == null ? NO_LEGACY_SOUND : legacy;
    }

    private static int maxIdentitySound(int protocol) {
        return protocol == ProtocolInfo.v1_4_0 ? V1_4_MAX_SOUND_ID : MAX_IDENTITY_SOUND_ID;
    }

    private static boolean isKnownIdentitySound(int sound) {
        return sound != LevelSoundEventPacket.SOUND_BLOCK_FLETCHING_TABLE_USE
                && (sound < LevelSoundEventPacket.SOUND_LT_REACTION_GLOW_STICK
                || sound > LevelSoundEventPacket.SOUND_LT_REACTION_SALT);
    }

    private static int[] legacySoundIds(int protocol) {
        return switch (protocol) {
            case ProtocolInfo.v1_1_0 -> SOUND_IDS_113;
            case ProtocolInfo.v1_2_0 -> SOUND_IDS_137;
            case ProtocolInfo.v1_2_5_11, ProtocolInfo.v1_2_5, ProtocolInfo.v1_2_6,
                    ProtocolInfo.v1_2_7, ProtocolInfo.v1_2_10 -> SOUND_IDS_150;
            case ProtocolInfo.v1_2_13, ProtocolInfo.v1_2_13_11 -> SOUND_IDS_223;
            default -> null;
        };
    }

    private static Map<Integer, Integer> legacySoundMap(int protocol) {
        return switch (protocol) {
            case ProtocolInfo.v1_1_0 -> SOUND_MAP_113;
            case ProtocolInfo.v1_2_0 -> SOUND_MAP_137;
            case ProtocolInfo.v1_2_5_11, ProtocolInfo.v1_2_5, ProtocolInfo.v1_2_6,
                    ProtocolInfo.v1_2_7, ProtocolInfo.v1_2_10 -> SOUND_MAP_150;
            case ProtocolInfo.v1_2_13, ProtocolInfo.v1_2_13_11 -> SOUND_MAP_223;
            default -> null;
        };
    }

    private static int[] buildSoundIds223() {
        int[] soundIds = new int[179];
        for (int legacyId = 0; legacyId < 178; legacyId++) {
            soundIds[legacyId] = legacyId;
        }
        // 1.2.13 lacks IMITATE_ENDERMITE and uses 178 for SOUND_DEFAULT; STOP_RECORD (113) stays valid.
        soundIds[151] = NO_LEGACY_SOUND;
        soundIds[178] = LevelSoundEventPacket.SOUND_DEFAULT;
        return soundIds;
    }

    private static Map<Integer, Integer> buildSoundMap(int[] legacyToModern) {
        Map<Integer, Integer> soundMap = new HashMap<>();
        for (int legacyId = 0; legacyId < legacyToModern.length; legacyId++) {
            int modernId = legacyToModern[legacyId];
            if (modernId >= 0) {
                soundMap.put(modernId, legacyId);
            }
        }
        return Map.copyOf(soundMap);
    }
}
