package cn.nukkit.entity.data;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.entity.Entity;
import cn.nukkit.network.SourceInterface;
import cn.nukkit.network.protocol.SetEntityDataPacket;
import cn.nukkit.network.session.NetworkPlayerSession;
import cn.nukkit.utils.Binary;
import cn.nukkit.utils.BinaryStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.net.InetSocketAddress;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class LegacyMetadataCompatibilityTest {

    private static final int LEGACY_INTERACTIVE_TAG_ID = 39;

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @Test
    void interactiveTagAndNpcComponentUseTheRightSlotsFrom109To111() {
        EntityMetadata interactiveTag = new EntityMetadata();
        interactiveTag.putString(Entity.DATA_INTERACTIVE_TAG, "open");

        EntityMetadata at109 = encode(GameVersion.V1_9_0, interactiveTag);
        assertTrue(at109.exists(LEGACY_INTERACTIVE_TAG_ID));
        assertEquals("open", at109.getString(LEGACY_INTERACTIVE_TAG_ID));
        assertFalse(at109.exists(Entity.DATA_INTERACTIVE_TAG));

        EntityMetadata npcComponent = new EntityMetadata();
        npcComponent.putByte(Entity.DATA_HAS_NPC_COMPONENT, 1);
        assertFalse(encode(GameVersion.V1_9_0, npcComponent).exists(LEGACY_INTERACTIVE_TAG_ID));
        assertEquals("open", encode(GameVersion.V1_10_0, interactiveTag).getString(99));
        assertEquals(1, encode(GameVersion.V1_10_0, npcComponent).getByte(39));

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
        assertMapped(15, new int[]{15, 15, 15, 15});
        assertMapped(22, new int[]{-1, -1, 22, 22});
        assertMapped(23, new int[]{22, 22, 23, 23});
        assertMapped(29, new int[]{-1, -1, -1, 29});
        assertMapped(30, new int[]{28, 28, 29, 30});
        assertMapped(43, new int[]{41, 41, 42, 43});
        assertMapped(46, new int[]{-1, -1, -1, -1});
        assertMapped(47, new int[]{45, 44, 45, 46});
        assertMapped(48, new int[]{-1, 45, 46, 47});
        assertMapped(51, new int[]{-1, 48, 49, 50});
        assertMapped(52, new int[]{-1, -1, 50, 51});
        assertMapped(58, new int[]{-1, -1, 56, 57});
        assertMapped(59, new int[]{-1, -1, -1, 58});
        assertMapped(63, new int[]{-1, -1, -1, 62});
    }

    @Test
    void encodingUsesCurrentFlagsAfterInPlaceChanges() {
        LongEntityData flags = new LongEntityData(Entity.DATA_FLAGS, 0L);
        EntityMetadata metadata = new EntityMetadata().put(flags);
        flags.setData(bit(Entity.DATA_FLAG_LINGER));
        assertEquals(bit(44), encode(GameVersion.V1_2_10, metadata).getLong(Entity.DATA_FLAGS));
        assertEquals(bit(45), encode(GameVersion.V1_2_13, metadata).getLong(Entity.DATA_FLAGS));
        flags.data |= bit(Entity.DATA_FLAG_HAS_COLLISION);
        assertEquals(bit(46) | bit(47), encode(GameVersion.V1_10_0, metadata).getLong(Entity.DATA_FLAGS));
        metadata.put(flags);
        assertArrayEquals(new long[]{bit(44) | bit(45), bit(45) | bit(46), bit(46) | bit(47)}, flags.dataVersions);
    }

    @Test
    void extendedFlagsRespectShieldAndDashBoundariesAfterMutation() {
        LongEntityData extended = new LongEntityData(Entity.DATA_FLAGS_EXTENDED, bit(8));
        EntityMetadata metadata = new EntityMetadata().put(extended);
        assertFalse(encode(GameVersion.V1_7_0, metadata).exists(91));
        assertEquals(0, encode(GameVersion.V1_9_0, metadata).getLong(91));
        assertEquals(bit(7), encode(GameVersion.V1_10_0, metadata).getLong(91));
        extended.setData(bit(11));
        assertEquals(bit(9), encode(GameVersion.V1_10_0, metadata).getLong(91));
        assertEquals(bit(10), encode(GameVersion.V1_11_0, metadata).getLong(92));
        extended.data = bit(12);
        assertEquals(bit(10), encode(GameVersion.V1_10_0, metadata).getLong(91));
        assertEquals(bit(11), encode(GameVersion.V1_12_0, metadata).getLong(91));
        assertEquals(bit(11), encode(GameVersion.V1_19_40, metadata).getLong(92));
        assertEquals(bit(12), encode(GameVersion.V1_19_50_20, metadata).getLong(92));
    }

    @Test
    void unsupportedExtendedFlagsNeverLeakIntoTheNextSlot() {
        EntityMetadata metadata = new EntityMetadata().putLong(Entity.DATA_FLAGS_EXTENDED, -1L);
        assertEquals(0x7fL, encode(GameVersion.V1_8_0, metadata).getLong(91));
        assertEquals(0xffffL, encode(GameVersion.V1_10_0, metadata).getLong(91));
        assertEquals(bit(23) - 1, encode(GameVersion.V1_11_0, metadata).getLong(92));
        assertEquals(bit(24) - 1, encode(GameVersion.V1_12_0, metadata).getLong(91));
        assertEquals(bit(28) - 1, encode(GameVersion.V1_13_0, metadata).getLong(91));
        assertEquals(bit(31) - 1, encode(GameVersion.V1_16_0, metadata).getLong(91));
        assertEquals((bit(33) - 1) & ~bit(31), encode(GameVersion.V1_16_210, metadata).getLong(92));
        assertEquals((bit(43) - 1) & ~bit(31), encode(GameVersion.V1_19_40, metadata).getLong(92));
        assertEquals(-1L, encode(GameVersion.V1_19_50_20, metadata).getLong(92));
    }

    @Test
    void incrementalUpdatesPreserveBothWordsWhileLayingDown() {
        Player player = spy(createPlayer());
        doReturn(true).when(player).dataPacket(any(SetEntityDataPacket.class));
        player.setGenericFlag(Entity.DATA_FLAG_LAYING_DOWN, true);
        player.setDataFlag(Entity.DATA_FLAGS, Entity.DATA_FLAG_EATING, true);
        player.setDataFlagSelfOnly(Entity.DATA_FLAGS_EXTENDED, Entity.DATA_FLAG_LAYING_DOWN, false);

        var packets = ArgumentCaptor.forClass(SetEntityDataPacket.class);
        verify(player, times(3)).dataPacket(packets.capture());
        long[] expected = {bit(63), bit(63) | bit(62), bit(62)};
        for (int i = 0; i < expected.length; i++) {
            EntityMetadata update = packets.getAllValues().get(i).metadata;
            long flags = encode(GameVersion.V1_10_0, update).getLong(Entity.DATA_FLAGS);
            assertEquals(expected[i], flags & (bit(63) | bit(62)), "update " + i);
        }
    }

    private static Player createPlayer() {
        SourceInterface source = mock(SourceInterface.class);
        when(source.getSession(any(InetSocketAddress.class))).thenReturn(mock(NetworkPlayerSession.class));
        return new Player(source, 1L, new InetSocketAddress("127.0.0.1", 1));
    }

    @Test
    void highestFlagCanBeSetRepeatedlyAndCleared() {
        Player player = createPlayer();
        player.setDataFlag(Entity.DATA_FLAGS, Entity.DATA_FLAG_EATING, true, false);
        assertTrue(player.getDataFlag(Entity.DATA_FLAGS, Entity.DATA_FLAG_EATING));
        player.setDataFlagSelfOnly(Entity.DATA_FLAGS, Entity.DATA_FLAG_EATING, true);
        assertTrue(player.getDataPropertyLong(Entity.DATA_FLAGS) < 0);
        player.setDataFlag(Entity.DATA_FLAGS, Entity.DATA_FLAG_EATING, false, false);
        assertFalse(player.getDataFlag(Entity.DATA_FLAGS, Entity.DATA_FLAG_EATING));
        assertTrue(player.getDataPropertyLong(Entity.DATA_FLAGS) >= 0);
    }

    @Test
    void lingerAndCollisionRemainIndependentWhenCanDashIsSet() {
        long flags = bit(Entity.DATA_FLAG_CAN_DASH) | bit(Entity.DATA_FLAG_LINGER) | bit(Entity.DATA_FLAG_HAS_COLLISION);
        EntityMetadata metadata = new EntityMetadata().put(new LongEntityData(Entity.DATA_FLAGS, flags));
        assertEquals(bit(44) | bit(45), encode(GameVersion.V1_2_0, metadata).getLong(Entity.DATA_FLAGS));
        assertEquals(bit(45) | bit(46), encode(GameVersion.V1_6_0, metadata).getLong(Entity.DATA_FLAGS));
        assertEquals(bit(46) | bit(47), encode(GameVersion.V1_19_40, metadata).getLong(Entity.DATA_FLAGS));
        assertEquals(flags, encode(GameVersion.V1_19_50_20, metadata).getLong(Entity.DATA_FLAGS));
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

    private static void assertMapped(int flag, int[] bits) {
        EntityMetadata metadata = new EntityMetadata().putLong(Entity.DATA_FLAGS, 1L << flag);
        LongEntityData flags = (LongEntityData) metadata.get(Entity.DATA_FLAGS);
        assertArrayEquals(new long[]{bit(bits[1]), bit(bits[2]), bit(bits[3])}, flags.dataVersions, "flag " + flag);
        GameVersion[] versions = {GameVersion.V1_1_0, GameVersion.V1_2_10, GameVersion.V1_2_13, GameVersion.V1_7_0};
        for (int i = 0; i < versions.length; i++) {
            BinaryStream wire = new BinaryStream(Binary.writeMetadata(versions[i], metadata));
            assertEquals(1, wire.getUnsignedVarInt());
            assertEquals(Entity.DATA_FLAGS, wire.getUnsignedVarInt());
            assertEquals(Entity.DATA_TYPE_LONG, wire.getUnsignedVarInt());
            assertEquals(bit(bits[i]), wire.getVarLong(), versions[i] + " flag " + flag);
            assertEquals(0, wire.readableBytes());
        }
    }

    private static long bit(int value) {
        return value < 0 ? 0L : 1L << value;
    }
}
