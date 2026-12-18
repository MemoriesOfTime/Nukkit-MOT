package cn.nukkit.level;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.math.Vector3;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.network.protocol.LevelSoundEventPacketV1;
import cn.nukkit.network.protocol.LevelSoundEventPacketV2;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

class LevelSoundEventBroadcastTest {

    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    @Test
    void mixedViewersReceiveProtocolAppropriatePackets() {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        Player modern = mock(Player.class);
        Player v18 = mock(Player.class);
        Player v17 = mock(Player.class);
        Player v11 = mock(Player.class);
        when(modern.getGameVersion()).thenReturn(GameVersion.getLastVersion());
        when(v18.getGameVersion()).thenReturn(GameVersion.V1_8_0);
        when(v17.getGameVersion()).thenReturn(GameVersion.V1_7_0);
        when(v11.getGameVersion()).thenReturn(GameVersion.V1_1_0);

        level.addLevelSoundEvent(new Vector3(0.5, 64, 0.5),
                LevelSoundEventPacket.SOUND_AMBIENT, -1, "minecraft:chicken", true, true,
                new Player[]{modern, v18, v17, v11});

        LevelSoundEventPacket modernPk = assertInstanceOf(LevelSoundEventPacket.class, capture(modern));
        assertEquals(LevelSoundEventPacket.SOUND_AMBIENT, modernPk.sound);
        assertEquals("minecraft:chicken", modernPk.entityIdentifier);
        assertTrue(modernPk.isBabyMob);
        assertTrue(modernPk.isGlobal);

        LevelSoundEventPacketV2 v18Pk = assertInstanceOf(LevelSoundEventPacketV2.class, capture(v18));
        assertEquals(LevelSoundEventPacket.SOUND_AMBIENT, v18Pk.sound);
        assertEquals("minecraft:chicken", v18Pk.entityIdentifier);
        assertTrue(v18Pk.isBabyMob);
        assertTrue(v18Pk.isGlobal);

        LevelSoundEventPacketV1 v17Pk = assertInstanceOf(LevelSoundEventPacketV1.class, capture(v17));
        assertEquals(10, v17Pk.sound);
        assertEquals(4874, v17Pk.pitch);
        assertTrue(v17Pk.isBabyMob);
        assertTrue(v17Pk.isGlobal);

        LevelSoundEventPacketV1 v11Pk = assertInstanceOf(LevelSoundEventPacketV1.class, capture(v11));
        assertEquals(9, v11Pk.sound);
        assertEquals(4874, v11Pk.pitch);
    }

    @Test
    void uniformViewersUseDirectBroadcastPath() {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        Player first = mock(Player.class);
        Player second = mock(Player.class);
        when(first.getGameVersion()).thenReturn(GameVersion.V1_1_0);
        when(second.getGameVersion()).thenReturn(GameVersion.V1_1_0);

        level.addLevelSoundEvent(new Vector3(0.5, 64, 0.5),
                LevelSoundEventPacket.SOUND_AMBIENT, -1, "minecraft:chicken", false, false,
                new Player[]{first, second});

        LevelSoundEventPacketV1 firstPk = assertInstanceOf(LevelSoundEventPacketV1.class, capture(first));
        LevelSoundEventPacketV1 secondPk = assertInstanceOf(LevelSoundEventPacketV1.class, capture(second));
        assertEquals(9, firstPk.sound);
        assertEquals(4874, firstPk.pitch);
        assertEquals(9, secondPk.sound);
        assertEquals(4874, secondPk.pitch);
    }

    @Test
    void legacyPitchOverloadBuildsCanonicalPackets() {
        Level level = mock(Level.class, CALLS_REAL_METHODS);
        doNothing().when(level).addChunkPacket(anyInt(), anyInt(), any());
        ArgumentCaptor<DataPacket> captor = ArgumentCaptor.forClass(DataPacket.class);

        level.addLevelSoundEvent(new Vector3(0.5, 64, 0.5), LevelSoundEventPacket.SOUND_AMBIENT, 4874, -1, true);
        level.addLevelSoundEvent(new Vector3(0.5, 64, 0.5), LevelSoundEventPacket.SOUND_NOTE, 12, 5, false);

        verify(level, times(2)).addChunkPacket(anyInt(), anyInt(), captor.capture());
        LevelSoundEventPacket ambient = assertInstanceOf(LevelSoundEventPacket.class, captor.getAllValues().get(0));
        assertEquals(LevelSoundEventPacket.SOUND_AMBIENT, ambient.sound);
        assertEquals("minecraft:chicken", ambient.entityIdentifier);
        assertEquals(-1, ambient.extraData);
        assertTrue(ambient.isGlobal);

        LevelSoundEventPacket note = assertInstanceOf(LevelSoundEventPacket.class, captor.getAllValues().get(1));
        assertEquals(LevelSoundEventPacket.SOUND_NOTE, note.sound);
        assertEquals(":", note.entityIdentifier);
        assertEquals((6 << 8) | 12, note.extraData);
        assertFalse(note.isGlobal);
    }

    @Test
    void placeSoundDataUsesLegacyBlockIdBeforeOneTwoThirteen() {
        assertEquals(Block.COMMAND_BLOCK, Level.placeSoundData(GameVersion.V1_2_10, Block.COMMAND_BLOCK, 0));
        assertEquals(GlobalBlockPalette.getOrCreateRuntimeId(GameVersion.V1_2_13, Block.COMMAND_BLOCK, 0),
                Level.placeSoundData(GameVersion.V1_2_13, Block.COMMAND_BLOCK, 0));
        assertEquals(GlobalBlockPalette.getOrCreateRuntimeId(GameVersion.V1_4_0, Block.COMMAND_BLOCK, 0),
                Level.placeSoundData(GameVersion.V1_4_0, Block.COMMAND_BLOCK, 0));
    }

    private static DataPacket capture(Player player) {
        ArgumentCaptor<DataPacket> captor = ArgumentCaptor.forClass(DataPacket.class);
        verify(player).dataPacket(captor.capture());
        return captor.getValue();
    }
}
