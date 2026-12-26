package cn.nukkit.block;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityHangingSign;
import cn.nukkit.blockentity.BlockEntitySign;
import cn.nukkit.event.block.SignChangeEvent;
import cn.nukkit.item.Item;
import cn.nukkit.level.Level;
import cn.nukkit.level.Sound;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.OpenSignPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.plugin.PluginManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BlockSignEditTest {

    private static final int X = 10;
    private static final int Y = 64;
    private static final int Z = -5;

    private Level level;
    private BaseFullChunk chunk;
    private PluginManager pluginManager;

    @BeforeEach
    void setUp() {
        MockServer.init();
        BlockEntity.registerBlockEntity(BlockEntity.SIGN, BlockEntitySign.class);
        BlockEntity.registerBlockEntity(BlockEntity.HANGING_SIGN, BlockEntityHangingSign.class);

        pluginManager = mock(PluginManager.class);
        Server server = mock(Server.class);
        when(server.getPluginManager()).thenReturn(pluginManager);

        level = mock(Level.class);
        when(level.getServer()).thenReturn(server);
        when(level.getChunkPlayers(anyInt(), anyInt())).thenReturn(Map.of());

        LevelProvider provider = mock(LevelProvider.class);
        when(provider.getLevel()).thenReturn(level);
        chunk = mock(BaseFullChunk.class);
        when(chunk.getProvider()).thenReturn(provider);
    }

    @Test
    void placedSignCanBeEditedAgain() {
        // Standing sign with the front facing south
        Block block = block(BlockID.SIGN_POST, 0);
        BlockEntitySign sign = sign(block, "old", "");
        Player player = player(1, ProtocolInfo.v1_19_80, 0.5, 3);

        assertTrue(block.onActivate(Item.get(Item.AIR), player));

        assertEditorOpened(player, true);
        assertEquals("old", sign.getText()[0]);

        assertTrue(sign.updateCompoundTag(update("new\nline", "ignored"), player));
        assertArrayEquals(new String[]{"new", "line", "", ""}, sign.getText());
        assertEquals("", backText(sign));

        // The editor is closed, the text cannot be changed until the sign is opened again
        assertFalse(sign.updateCompoundTag(update("again", ""), player));
        assertEquals("new", sign.getText()[0]);
        assertTrue(block.onActivate(Item.get(Item.AIR), player));
        assertTrue(sign.updateCompoundTag(update("again", ""), player));
        assertEquals("again", sign.getText()[0]);
    }

    @Test
    void backTextIsEditedFromBehind() {
        Block block = block(BlockID.SIGN_POST, 0);
        BlockEntitySign sign = sign(block, "front", "back");
        Player player = player(1, ProtocolInfo.v1_19_80, 0.5, -2);

        assertTrue(block.onActivate(Item.get(Item.AIR), player));
        assertEditorOpened(player, false);
        assertTrue(sign.updateCompoundTag(update("ignored", "new back"), player));

        assertEquals("front", sign.getText()[0]);
        assertEquals("new back", sign.getText(false)[0]);
        assertEquals("new back\n\n\n", backText(sign));

        ArgumentCaptor<SignChangeEvent> event = ArgumentCaptor.forClass(SignChangeEvent.class);
        verify(pluginManager).callEvent(event.capture());
        assertFalse(event.getValue().isFrontSide());
        assertEquals("new back", event.getValue().getLine(0));
    }

    @ParameterizedTest
    @CsvSource({
            // Standing signs: 0 = south, 4 = west, 8 = north, 12 = east
            "63, 0, 0.5, 3, true",
            "63, 0, 0.5, -2, false",
            "63, 4, -2, 0.5, true",
            "63, 4, 3, 0.5, false",
            "63, 8, 0.5, -2, true",
            "63, 12, 3, 0.5, true",
            "63, 14, 3, 3, true",
            "63, 14, -2, -2, false",
            // Wall signs: 2 = north, 3 = south, 4 = west, 5 = east
            "68, 2, 0.5, -2, true",
            "68, 3, 0.5, 3, true",
            "68, 4, -2, 0.5, true",
            "68, 5, 3, 0.5, true",
            "68, 5, -2, 0.5, false",
            // Standing right against the wall that holds the sign
            "68, 3, 0.5, 0.3, true",
            "68, 4, 0.7, 0.5, true",
            // Hanging signs: facing direction, then attached (0x180) with a ground direction
            "755, 3, 0.5, 3, true",
            "755, 3, 0.5, -2, false",
            "755, 5, 3, 0.5, true",
            "755, 384, 0.5, 3, true",
            "755, 416, -2, 0.5, true",
            "755, 416, 3, 0.5, false",
    })
    void editorOpensOnTheSideOfThePlayer(int id, int meta, double dx, double dz, boolean front) {
        Block block = block(id, meta);
        sign(block, "", "");
        Player player = player(1, ProtocolInfo.v1_19_80, dx, dz);

        assertTrue(block.onActivate(Item.get(Item.AIR), player));

        assertEditorOpened(player, front);
    }

    @Test
    void waxedSignCannotBeModified() {
        Block block = block(BlockID.SIGN_POST, 0);
        BlockEntitySign sign = sign(block, "old", "");
        sign.namedTag.putBoolean(BlockEntitySign.TAG_WAXED, true);
        Player player = player(1, ProtocolInfo.v1_19_80, 0.5, 3);

        assertTrue(block.onActivate(Item.get(Item.AIR), player));
        assertTrue(block.onActivate(Item.get(Item.DYE, 1), player));
        sign.openEditor(player, true);

        verify(player, never()).dataPacket(any(OpenSignPacket.class));
        verify(level, times(2)).addSound(any(Vector3.class), eq(Sound.BLOCK_SIGN_WAXED_INTERACT_FAIL));

        sign.setEditorEntityRuntimeId(player.getId());
        assertFalse(sign.updateCompoundTag(update("new", ""), player));
        assertEquals("old", sign.getText()[0]);

        sign.saveNBT();
        assertTrue(sign.namedTag.getBoolean(BlockEntitySign.TAG_WAXED));
        assertTrue(sign.getSpawnCompound().getBoolean(BlockEntitySign.TAG_WAXED));
    }

    @Test
    void signEditedByAnotherPlayerIsNotOpened() {
        Block block = block(BlockID.SIGN_POST, 0);
        BlockEntitySign sign = sign(block, "old", "");
        Player editor = player(1, ProtocolInfo.v1_19_80, 0.5, 3);
        Player other = player(2, ProtocolInfo.v1_19_80, 0.5, 2);
        assertTrue(block.onActivate(Item.get(Item.AIR), editor));

        assertFalse(block.onActivate(Item.get(Item.AIR), other));
        verify(other, never()).dataPacket(any(OpenSignPacket.class));
        assertFalse(sign.updateCompoundTag(update("other", ""), other));
        assertEquals(1, sign.getEditorEntityRuntimeId());

        // The editor walked away without sending the text back
        editor.z += 20;
        assertTrue(block.onActivate(Item.get(Item.AIR), other));
        assertEditorOpened(other, true);
        assertFalse(sign.updateCompoundTag(update("late", ""), editor));
        assertTrue(sign.updateCompoundTag(update("other", ""), other));
        assertEquals("other", sign.getText()[0]);
    }

    @Test
    void oldClientDoesNotKeepTheSignLocked() {
        Block block = block(BlockID.SIGN_POST, 0);
        BlockEntitySign sign = sign(block, "old", "");
        sign.setEditorEntityRuntimeId(player(1, ProtocolInfo.v1_19_70, 0.5, 3).getId());
        Player player = player(2, ProtocolInfo.v1_19_80, 0.5, 2);

        assertTrue(block.onActivate(Item.get(Item.AIR), player));

        assertEditorOpened(player, true);
    }

    @Test
    void savedEditorDoesNotLockTheSign() {
        Block block = block(BlockID.SIGN_POST, 0);
        player(1, ProtocolInfo.v1_19_80, 0.5, 3);
        sign(block, new CompoundTag().putLong(BlockEntitySign.TAG_LOCKED_FOR_EDITING_BY, 1));

        assertTrue(block.onActivate(Item.get(Item.AIR), player(2, ProtocolInfo.v1_19_80, 0.5, 3)));
    }

    @Test
    void cancelledChangeKeepsTheText() {
        Block block = block(BlockID.SIGN_POST, 0);
        BlockEntitySign sign = sign(block, "old", "");
        Player player = player(1, ProtocolInfo.v1_19_80, 0.5, 3);
        doAnswer(invocation -> {
            invocation.<SignChangeEvent>getArgument(0).setCancelled();
            return null;
        }).when(pluginManager).callEvent(any(SignChangeEvent.class));

        assertTrue(block.onActivate(Item.get(Item.AIR), player));
        assertFalse(sign.updateCompoundTag(update("new", ""), player));

        assertEquals("old", sign.getText()[0]);
    }

    @Test
    void playersWhoCannotEditDoNotReopenSigns() {
        Block block = block(BlockID.SIGN_POST, 0);
        sign(block, "old", "");
        Player oldClient = player(1, ProtocolInfo.v1_19_70, 0.5, 3);
        Player adventure = player(2, ProtocolInfo.v1_19_80, 0.5, 3);
        when(adventure.isAdventure()).thenReturn(true);
        Player denied = player(3, ProtocolInfo.v1_19_80, 0.5, 3);
        when(level.isDenyProtected(any(), eq(denied))).thenReturn(true);

        assertFalse(block.onActivate(Item.get(Item.AIR), oldClient));
        assertFalse(block.onActivate(Item.get(Item.AIR), adventure));
        assertFalse(block.onActivate(Item.get(Item.AIR), denied));
        assertFalse(block.onActivate(Item.get(Item.AIR), null));

        verify(oldClient, never()).dataPacket(any());
        verify(adventure, never()).dataPacket(any());
        verify(denied, never()).dataPacket(any());
    }

    @Test
    void oldClientsKeepEditingWhilePlacing() {
        BlockEntitySign sign = sign(block(BlockID.SIGN_POST, 0), "", "");
        Player player = player(1, ProtocolInfo.v1_19_70, 0.5, 3);
        sign.setEditorEntityRuntimeId(player.getId());

        // Sent again for every typed character
        assertTrue(sign.updateCompoundTag(update(null, null).putString("Text", "a"), player));
        assertTrue(sign.updateCompoundTag(update(null, null).putString("Text", "ab"), player));

        assertEquals("ab", sign.getText()[0]);
    }

    @Test
    void hangingSignsCanStillBeChained() {
        Block block = block(BlockID.OAK_HANGING_SIGN, 3);
        sign(block, "", "");
        Player player = player(1, ProtocolInfo.v1_19_80, 0.5, 3);

        assertFalse(block.onActivate(block.toItem(), player));
        verify(player, never()).dataPacket(any());
    }

    private Block block(int id, int meta) {
        Block block = Block.get(id, meta, level, X, Y, Z);
        when(level.getBlock(any(Vector3.class))).thenReturn(block);
        return block;
    }

    private BlockEntitySign sign(Block block, String front, String back) {
        return sign(block, update(front, back));
    }

    private BlockEntitySign sign(Block block, CompoundTag nbt) {
        nbt.putInt("x", X).putInt("y", Y).putInt("z", Z);
        BlockEntitySign sign = block instanceof BlockHangingSign
                ? new BlockEntityHangingSign(chunk, nbt)
                : new BlockEntitySign(chunk, nbt);
        when(level.getBlockEntity(any(Vector3.class))).thenReturn(sign);
        return sign;
    }

    private Player player(long id, int protocol, double dx, double dz) {
        Player player = mock(Player.class, CALLS_REAL_METHODS);
        doReturn(id).when(player).getId();
        doReturn(false).when(player).isAdventure();
        doReturn(false).when(player).getRemoveFormat();
        doReturn(true).when(player).dataPacket(any());
        player.protocol = protocol;
        player.x = X + dx;
        player.y = Y;
        player.z = Z + dz;
        when(level.getEntity(id)).thenReturn(player);
        return player;
    }

    private static CompoundTag update(String front, String back) {
        CompoundTag nbt = new CompoundTag().putString("id", BlockEntity.SIGN);
        if (front != null) {
            nbt.putCompound(new CompoundTag(BlockEntitySign.TAG_FRONT_TEXT).putString("Text", front));
        }
        if (back != null) {
            nbt.putCompound(new CompoundTag(BlockEntitySign.TAG_BACK_TEXT).putString("Text", back));
        }
        return nbt;
    }

    private static String backText(BlockEntitySign sign) {
        return sign.namedTag.getCompound(BlockEntitySign.TAG_BACK_TEXT).getString("Text");
    }

    private static void assertEditorOpened(Player player, boolean front) {
        ArgumentCaptor<OpenSignPacket> packet = ArgumentCaptor.forClass(OpenSignPacket.class);
        verify(player).dataPacket(packet.capture());
        assertEquals(new BlockVector3(X, Y, Z), packet.getValue().getPosition());
        assertEquals(front, packet.getValue().isFrontSide());
    }
}
