package cn.nukkit.entity.data;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.entity.Entity;
import cn.nukkit.utils.Binary;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LegacyMetadataCompatibilityTest {

    private static final int LEGACY_INTERACTIVE_TAG_ID = 39;

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @Test
    void interactiveTagAndNpcComponentUseTheRightSlotAt110And111() {
        EntityMetadata interactiveTag = new EntityMetadata();
        interactiveTag.putString(Entity.DATA_INTERACTIVE_TAG, "open");

        EntityMetadata at110 = encode(GameVersion.V1_10_0, interactiveTag);
        assertTrue(at110.exists(LEGACY_INTERACTIVE_TAG_ID));
        assertEquals("open", at110.getString(LEGACY_INTERACTIVE_TAG_ID));
        assertFalse(at110.exists(Entity.DATA_INTERACTIVE_TAG));

        EntityMetadata npcComponent = new EntityMetadata();
        npcComponent.putByte(Entity.DATA_HAS_NPC_COMPONENT, 1);
        assertFalse(encode(GameVersion.V1_10_0, npcComponent).exists(LEGACY_INTERACTIVE_TAG_ID),
                "1.10 has no DATA_HAS_NPC_COMPONENT field");

        EntityMetadata at111 = encode(GameVersion.V1_11_0, interactiveTag);
        assertTrue(at111.exists(Entity.DATA_INTERACTIVE_TAG));
        assertEquals("open", at111.getString(Entity.DATA_INTERACTIVE_TAG));
        assertFalse(at111.exists(LEGACY_INTERACTIVE_TAG_ID));

        EntityMetadata npcAt111 = encode(GameVersion.V1_11_0, npcComponent);
        assertTrue(npcAt111.exists(LEGACY_INTERACTIVE_TAG_ID),
                "1.11 puts DATA_HAS_NPC_COMPONENT at the old interactive-tag slot");
    }

    @Test
    void legacyFlagVersionsDropCanDashAndShiftBoundaryBits() {
        assertArrayEquals(new long[]{0L, 0L, 0L},
                EntityMetadata.convertFlagsToDataVersions(1L << Entity.DATA_FLAG_CAN_DASH));

        assertMapped(15, 15, 15, 15);
        assertMapped(23, 22, 23, 23);
        assertMapped(43, 41, 42, 43);
        assertMapped(47, 45, 45, 46);
        assertMapped(48, 45, 46, 47);
    }

    @Test
    void alwaysShowNametagFoldsIntoFlagsFor1210() {
        for (GameVersion version : new GameVersion[]{GameVersion.V1_2_0, GameVersion.V1_2_10}) {
            EntityMetadata metadata = new EntityMetadata();
            metadata.putLong(Entity.DATA_FLAGS, 0L);
            metadata.putByte(Entity.DATA_ALWAYS_SHOW_NAMETAG, 1);

            EntityMetadata encoded = encode(version, metadata);
            LongEntityData flags = (LongEntityData) encoded.get(Entity.DATA_FLAGS);
            assertNotNull(flags, "DATA_FLAGS must be encoded for " + version);
            assertTrue((flags.getData() & (1L << Entity.DATA_FLAG_ALWAYS_SHOW_NAMETAG)) != 0,
                    "always-show-nametag must fold into DATA_FLAGS for " + version);
        }
    }

    private static EntityMetadata encode(GameVersion version, EntityMetadata metadata) {
        return Binary.readMetadata(Binary.writeMetadata(version, metadata));
    }

    private static void assertMapped(int flag, int expected137, int expected223, int expected291) {
        assertArrayEquals(
                new long[]{bit(expected137), bit(expected223), bit(expected291)},
                EntityMetadata.convertFlagsToDataVersions(1L << flag),
                "flag " + flag);
    }

    private static long bit(int value) {
        return 1L << value;
    }
}
