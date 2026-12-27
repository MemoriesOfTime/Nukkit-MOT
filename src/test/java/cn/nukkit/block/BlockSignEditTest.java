package cn.nukkit.block;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityHangingSign;
import cn.nukkit.blockentity.BlockEntitySign;
import cn.nukkit.event.block.SignChangeEvent;
import cn.nukkit.event.block.SignColorChangeEvent;
import cn.nukkit.event.block.SignGlowEvent;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemDye;
import cn.nukkit.item.ItemHoneycomb;
import cn.nukkit.level.Level;
import cn.nukkit.level.Sound;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.BlockEntityDataPacket;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.LevelEventPacket;
import cn.nukkit.network.protocol.OpenSignPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.plugin.PluginManager;
import cn.nukkit.utils.DyeColor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BlockSignEditTest {

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @AfterEach
    void resetServer() {
        MockServer.reset();
    }

    private record SignFixture(Level level, FullChunk chunk, BlockEntitySign sign,
                               PluginManager pluginManager) {
    }

    private static SignFixture createSignFixture(BlockSignPost block, int x, int y, int z, CompoundTag extraNbt) {
        Level level = mock(Level.class);
        FullChunk chunk = mock(FullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        Server server = MockServer.get();
        server.getServerConfig().gameFeatureSettings().vanillaSignBehavior(true);
        PluginManager pluginManager = mock(PluginManager.class);

        when(chunk.getX()).thenReturn(x >> 4);
        when(chunk.getZ()).thenReturn(z >> 4);
        when(chunk.getProvider()).thenReturn(provider);
        when(provider.getLevel()).thenReturn(level);
        when(level.getServer()).thenReturn(server);
        when(level.getChunkPlayers(anyInt(), anyInt())).thenReturn(Collections.emptyMap());
        when(level.getBlock(anyInt(), anyInt(), anyInt())).thenReturn(block);
        when(level.getBlock(anyInt(), anyInt(), anyInt(), anyBoolean())).thenReturn(block);
        when(server.getPluginManager()).thenReturn(pluginManager);

        block.level = level;
        block.x = x;
        block.y = y;
        block.z = z;

        CompoundTag nbt = new CompoundTag()
                .putString("id", BlockEntity.SIGN)
                .putInt("x", x)
                .putInt("y", y)
                .putInt("z", z);
        if (extraNbt != null) {
            for (var tag : extraNbt.getAllTags()) {
                nbt.put(tag.getName(), tag);
            }
        }
        BlockEntitySign sign = block instanceof BlockHangingSign
                ? new BlockEntityHangingSign(chunk, nbt.putString("id", BlockEntity.HANGING_SIGN))
                : new BlockEntitySign(chunk, nbt);

        when(level.getBlockEntity(any(Vector3.class))).thenReturn(sign);
        return new SignFixture(level, chunk, sign, pluginManager);
    }

    private static Player mockPlayer(long id, int protocol, double x, double y, double z, List<DataPacket> sent) {
        Player player = mock(Player.class);
        player.protocol = protocol;
        player.x = x;
        player.y = y;
        player.z = z;
        when(player.getId()).thenReturn(id);
        when(player.isAlive()).thenReturn(true);
        when(player.getGameVersion()).thenReturn(GameVersion.byProtocol(protocol, false));
        when(player.isAdventure()).thenReturn(false);
        when(player.isSneaking()).thenReturn(false);
        when(player.isCreative()).thenReturn(false);
        when(player.getGamemode()).thenReturn(0);
        when(player.distanceSquared(any(Vector3.class))).thenAnswer(inv -> {
            Vector3 v = inv.getArgument(0);
            double dx = player.x - v.x;
            double dy = player.y - v.y;
            double dz = player.z - v.z;
            return dx * dx + dy * dy + dz * dz;
        });
        when(player.dataPacket(any(DataPacket.class))).thenAnswer(inv -> {
            sent.add(inv.getArgument(0));
            return true;
        });
        return player;
    }

    @Test
    void standingSignReopensFrontAndBackForModernClient() {
        // meta=0 faces +Z
        BlockSignPost post = new BlockSignPost(0);
        SignFixture fixture = createSignFixture(post, 10, 64, 10, null);
        List<DataPacket> sent = new ArrayList<>();

        Player frontPlayer = mockPlayer(101L, ProtocolInfo.v1_19_80, 10.5, 64, 12.5, sent);
        when(fixture.level().getEntity(101L)).thenReturn(frontPlayer);
        assertTrue(post.onActivate(Item.AIR_ITEM.clone(), frontPlayer));

        OpenSignPacket frontOpen = sent.stream()
                .filter(OpenSignPacket.class::isInstance)
                .map(OpenSignPacket.class::cast)
                .findFirst().orElseThrow();
        assertTrue(frontOpen.isFrontSide());
        assertEquals(101L, fixture.sign().getEditorEntityRuntimeId());

        // Submit back edit? Submit front first, clearing lock cleanly
        CompoundTag submitFront = new CompoundTag()
                .putString("id", BlockEntity.SIGN)
                .putCompound(BlockEntitySign.TAG_FRONT_TEXT, new CompoundTag().putString(BlockEntitySign.TAG_TEXT_BLOB, "Front Line"));
        assertTrue(fixture.sign().updateCompoundTag(submitFront, frontPlayer));
        assertEquals("Front Line", fixture.sign().getText()[0]);
        assertEquals(-1L, fixture.sign().getEditorEntityRuntimeId());

        sent.clear();
        Player backPlayer = mockPlayer(102L, ProtocolInfo.v1_20_0, 10.5, 64, 8.0, sent);
        when(fixture.level().getEntity(102L)).thenReturn(backPlayer);
        assertTrue(post.onActivate(Item.AIR_ITEM.clone(), backPlayer));

        OpenSignPacket backOpen = sent.stream()
                .filter(OpenSignPacket.class::isInstance)
                .map(OpenSignPacket.class::cast)
                .findFirst().orElseThrow();
        assertFalse(backOpen.isFrontSide());

        CompoundTag submitBack = new CompoundTag()
                .putString("id", BlockEntity.SIGN)
                .putCompound(BlockEntitySign.TAG_BACK_TEXT, new CompoundTag().putString(BlockEntitySign.TAG_TEXT_BLOB, "Back Line"));
        assertTrue(fixture.sign().updateCompoundTag(submitBack, backPlayer));
        assertEquals("Front Line", fixture.sign().getText(true)[0]);
        assertEquals("Back Line", fixture.sign().getText(false)[0]);
        assertEquals("", fixture.sign().getText(false)[1]);
        assertEquals(-1L, fixture.sign().getEditorEntityRuntimeId());

        ArgumentCaptor<SignChangeEvent> eventCaptor = ArgumentCaptor.forClass(SignChangeEvent.class);
        verify(fixture.pluginManager(), times(2)).callEvent(eventCaptor.capture());
        assertTrue(eventCaptor.getAllValues().get(0).isFrontSide());
        assertFalse(eventCaptor.getAllValues().get(1).isFrontSide());
    }

    @Test
    void wallSignBoardOffsetTreatsStandingCloseToFrontAsFront() {
        // Wall sign meta=3 -> BlockFace.SOUTH (+Z), player standing at z = 10.2 (in front of the wall slab at 10.0..10.125, still < center 10.5)
        BlockWallSign wallSign = new BlockWallSign(BlockFace.SOUTH.getIndex());
        createSignFixture(wallSign, 10, 64, 10, null);
        List<DataPacket> sent = new ArrayList<>();
        Player closePlayer = mockPlayer(201L, ProtocolInfo.v1_19_80, 10.5, 64, 10.2, sent);

        assertTrue(wallSign.onActivate(Item.AIR_ITEM.clone(), closePlayer));
        OpenSignPacket packet = sent.stream()
                .filter(OpenSignPacket.class::isInstance)
                .map(OpenSignPacket.class::cast)
                .findFirst().orElseThrow();
        assertTrue(packet.isFrontSide(), "Standing close in front of a wall sign should open frontSide=true");
    }

    @Test
    void hangingSignSupportsChainingAndRespectsFacingAngle() {
        BlockHangingSignOak hanging = new BlockHangingSignOak();
        // Unattached facing SOUTH (+Z)
        hanging.setFacingDirection(BlockFace.SOUTH.getIndex());
        createSignFixture(hanging, 5, 70, 5, null);

        // Chaining another hanging sign should yield false to allow block placement
        List<DataPacket> sent = new ArrayList<>();
        Player player = mockPlayer(301L, ProtocolInfo.v1_20_10, 5.5, 70, 7.0, sent);
        assertFalse(hanging.onActivate(hanging.toItem(), player));
        assertTrue(sent.isEmpty());

        assertTrue(hanging.onActivate(Item.AIR_ITEM.clone(), player));
        OpenSignPacket openFront = sent.stream()
                .filter(OpenSignPacket.class::isInstance)
                .map(OpenSignPacket.class::cast)
                .findFirst().orElseThrow();
        assertTrue(openFront.isFrontSide());

        // Clear lock before testing back of attached hanging sign (attached dir 4 = 90° -> -X normal)
        createSignFixture(hanging, 5, 70, 5, null);
        hanging.setAttached(true);
        hanging.setAttachedDirection(4);
        sent.clear();
        Player backSidePlayer = mockPlayer(302L, ProtocolInfo.v1_20_10, 7.0, 70, 5.5, sent);
        assertTrue(hanging.onActivate(Item.AIR_ITEM.clone(), backSidePlayer));
        OpenSignPacket openBack = sent.stream()
                .filter(OpenSignPacket.class::isInstance)
                .map(OpenSignPacket.class::cast)
                .findFirst().orElseThrow();
        assertFalse(openBack.isFrontSide());
    }

    @Test
    void honeycombWaxesAxeScrapesAndWaxedSignRejectsEditsAndDye() {
        BlockSignPost post = new BlockSignPost(0);
        SignFixture fixture = createSignFixture(post, 0, 64, 0, null);
        List<DataPacket> sent = new ArrayList<>();
        Player player = mockPlayer(401L, ProtocolInfo.v1_20_10, 0.5, 64, 2.0, sent);
        when(fixture.level().getEntity(401L)).thenReturn(player);

        Item honeycomb = new ItemHoneycomb(0, 2);
        assertTrue(post.onActivate(honeycomb, player));
        assertTrue(fixture.sign().isWaxed());
        assertEquals(1, honeycomb.getCount());
        assertEquals(-1L, fixture.sign().getEditorEntityRuntimeId());
        verify(fixture.chunk(), atLeastOnce()).setChanged();
        verify(fixture.level()).addLevelEvent(any(Vector3.class), eq(LevelEventPacket.EVENT_PARTICLE_WAX_ON));

        // Waxed sign rejects empty-hand reopen and dye, plays waxed interact fail sound
        sent.clear();
        assertTrue(post.onActivate(Item.AIR_ITEM.clone(), player));
        assertTrue(sent.stream().noneMatch(OpenSignPacket.class::isInstance));
        verify(fixture.level()).addSound(any(Vector3.class), eq(Sound.BLOCK_SIGN_WAXED_INTERACT_FAIL));

        Item redDye = new ItemDye(DyeColor.RED.getDyeData(), 1);
        assertTrue(post.onActivate(redDye, player));
        assertEquals(1, redDye.getCount());

        // Waxed sign also rejects direct updateCompoundTag while clearing modern editor lock
        fixture.sign().setEditorEntityRuntimeId(player.getId());
        CompoundTag blockedSubmit = new CompoundTag()
                .putString("id", BlockEntity.SIGN)
                .putCompound(BlockEntitySign.TAG_FRONT_TEXT, new CompoundTag().putString(BlockEntitySign.TAG_TEXT_BLOB, "Blocked"));
        assertFalse(fixture.sign().updateCompoundTag(blockedSubmit, player));
        assertEquals(-1L, fixture.sign().getEditorEntityRuntimeId());

        // Axe scrapes wax off and reduces durability
        Item axe = Item.get(Item.DIAMOND_AXE);
        assertTrue(post.onActivate(axe, player));
        assertFalse(fixture.sign().isWaxed());
        assertTrue(axe.getDamage() > 0);
        verify(fixture.level()).addLevelEvent(any(Vector3.class), eq(LevelEventPacket.EVENT_PARTICLE_WAX_OFF));

        // Axe on an unwaxed sign falls through to opening the editor without consuming durability
        Item unwaxedClickAxe = Item.get(Item.DIAMOND_AXE);
        sent.clear();
        assertTrue(post.onActivate(unwaxedClickAxe, player));
        assertEquals(0, unwaxedClickAxe.getDamage());
        assertTrue(sent.stream().anyMatch(OpenSignPacket.class::isInstance));
    }

    @Test
    void doubleSidedDyeGlowAndSameStateFallbackOpensEditor() {
        BlockSignPost post = new BlockSignPost(0);
        SignFixture fixture = createSignFixture(post, 0, 64, 0, null);
        List<DataPacket> frontSent = new ArrayList<>();
        List<DataPacket> backSent = new ArrayList<>();
        Player frontPlayer = mockPlayer(501L, ProtocolInfo.v1_20_10, 0.5, 64, 2.0, frontSent);
        Player backPlayer = mockPlayer(502L, ProtocolInfo.v1_20_10, 0.5, 64, -1.5, backSent);

        // Glow back side independently
        Item glowInk = new ItemDye(ItemDye.GLOW_INK_SAC, 2);
        assertTrue(post.onActivate(glowInk, backPlayer));
        assertTrue(fixture.sign().isGlowing(false));
        assertFalse(fixture.sign().isGlowing(true));
        assertEquals(1, glowInk.getCount());
        ArgumentCaptor<SignGlowEvent> glowCaptor = ArgumentCaptor.forClass(SignGlowEvent.class);
        verify(fixture.pluginManager()).callEvent(glowCaptor.capture());
        assertFalse(glowCaptor.getValue().isFrontSide());

        // Clicking back side again with glow ink when already glowing opens editor on back side!
        backSent.clear();
        assertTrue(post.onActivate(glowInk, backPlayer));
        OpenSignPacket backReopen = backSent.stream()
                .filter(OpenSignPacket.class::isInstance)
                .map(OpenSignPacket.class::cast)
                .findFirst().orElseThrow();
        assertFalse(backReopen.isFrontSide());

        // Clear lock before testing front red dye + same-color reopen
        fixture.sign().setEditorEntityRuntimeId(null);
        Item redDye = new ItemDye(DyeColor.RED.getDyeData(), 2);
        assertTrue(post.onActivate(redDye, frontPlayer));
        assertEquals(DyeColor.RED.getSignColor(), fixture.sign().getColor(true));
        assertEquals(DyeColor.BLACK.getSignColor(), fixture.sign().getColor(false));
        ArgumentCaptor<SignColorChangeEvent> colorCaptor = ArgumentCaptor.forClass(SignColorChangeEvent.class);
        verify(fixture.pluginManager()).callEvent(colorCaptor.capture());
        assertTrue(colorCaptor.getValue().isFrontSide());

        frontSent.clear();
        assertTrue(post.onActivate(redDye, frontPlayer));
        OpenSignPacket frontReopen = frontSent.stream()
                .filter(OpenSignPacket.class::isInstance)
                .map(OpenSignPacket.class::cast)
                .findFirst().orElseThrow();
        assertTrue(frontReopen.isFrontSide());
    }

    @Test
    void editLockDistancesRestartResetSneakAndSpoofProtection() {
        // Stale runtime ID stored on disk is cleared when chunk loads
        CompoundTag diskNbt = new CompoundTag().putLong(BlockEntitySign.TAG_LOCKED_FOR_EDITING_BY, 999L);
        BlockSignPost post = new BlockSignPost(0);
        SignFixture fixture = createSignFixture(post, 0, 64, 0, diskNbt);
        assertEquals(-1L, fixture.sign().getEditorEntityRuntimeId());

        List<DataPacket> sentA = new ArrayList<>();
        List<DataPacket> sentB = new ArrayList<>();
        Player playerA = mockPlayer(601L, ProtocolInfo.v1_20_10, 0.5, 64, 2.0, sentA);
        Player playerB = mockPlayer(602L, ProtocolInfo.v1_20_10, 0.5, 64, 3.0, sentB);
        when(fixture.level().getEntity(601L)).thenReturn(playerA);

        // Sneaking player must not open editor
        when(playerA.isSneaking()).thenReturn(true);
        assertFalse(post.onActivate(Item.AIR_ITEM.clone(), playerA));
        when(playerA.isSneaking()).thenReturn(false);

        // Player A acquires lock
        assertTrue(post.onActivate(Item.AIR_ITEM.clone(), playerA));
        assertTrue(fixture.sign().isEditedByOther(playerB));
        assertFalse(post.onActivate(Item.AIR_ITEM.clone(), playerB));

        // Spoofed submit from Player B must be cancelled and must NOT strip Player A's lock
        doAnswer(inv -> {
            if (inv.getArgument(0) instanceof SignChangeEvent ev) {
                assertTrue(ev.isCancelled());
            }
            return null;
        }).when(fixture.pluginManager()).callEvent(any());
        CompoundTag spoofed = new CompoundTag()
                .putString("id", BlockEntity.SIGN)
                .putCompound(BlockEntitySign.TAG_FRONT_TEXT, new CompoundTag().putString(BlockEntitySign.TAG_TEXT_BLOB, "Hacked"));
        assertFalse(fixture.sign().updateCompoundTag(spoofed, playerB));
        assertEquals(601L, fixture.sign().getEditorEntityRuntimeId());

        // Cancelled SignChangeEvent by real editor still releases the lock on >= 1.19.80
        reset(fixture.pluginManager());
        doAnswer(inv -> {
            if (inv.getArgument(0) instanceof SignChangeEvent ev) {
                ev.setCancelled();
            }
            return null;
        }).when(fixture.pluginManager()).callEvent(any());
        assertFalse(fixture.sign().updateCompoundTag(spoofed, playerA));
        assertEquals(-1L, fixture.sign().getEditorEntityRuntimeId());

        // Distance > 13 blocks unlocks sign for other players
        assertTrue(post.onActivate(Item.AIR_ITEM.clone(), playerA));
        playerA.z = 25.0;
        assertFalse(fixture.sign().isEditedByOther(playerB));
        assertTrue(post.onActivate(Item.AIR_ITEM.clone(), playerB));
    }

    @Test
    void legacyClientsBelow11980PreserveIncrementalEditsAndCrossVersionCompat() {
        BlockSignPost post = new BlockSignPost(0);
        SignFixture fixture = createSignFixture(post, 0, 64, 0, null);
        List<DataPacket> legacySent = new ArrayList<>();
        List<DataPacket> modernSent = new ArrayList<>();
        Player client11973 = mockPlayer(701L, ProtocolInfo.v1_19_70, 0.5, 64, 2.0, legacySent);
        Player client120 = mockPlayer(702L, ProtocolInfo.v1_20_10, 0.5, 64, 2.0, modernSent);
        when(fixture.level().getEntity(701L)).thenReturn(client11973);

        // Simulate placement edit lock for 1.19.73 client: openEditor sets lock, NO OpenSignPacket sent
        fixture.sign().openEditor(client11973, true);
        assertEquals(701L, fixture.sign().getEditorEntityRuntimeId());
        assertTrue(legacySent.stream().noneMatch(OpenSignPacket.class::isInstance));

        // 1.19.73 sends BlockEntityDataPacket per typed character; lock must NOT be cleared
        CompoundTag key1 = new CompoundTag().putString("id", BlockEntity.SIGN).putString(BlockEntitySign.TAG_TEXT_BLOB, "A");
        assertTrue(fixture.sign().updateCompoundTag(key1, client11973));
        assertEquals(701L, fixture.sign().getEditorEntityRuntimeId());
        CompoundTag key2 = new CompoundTag().putString("id", BlockEntity.SIGN).putString(BlockEntitySign.TAG_TEXT_BLOB, "AB");
        assertTrue(fixture.sign().updateCompoundTag(key2, client11973));
        assertEquals("AB", fixture.sign().getText()[0]);

        // Re-clicking placed sign on 1.19.73 must not send OpenSignPacket
        legacySent.clear();
        assertFalse(post.onActivate(Item.AIR_ITEM.clone(), client11973));
        assertTrue(legacySent.isEmpty());

        // Legacy 1.19.73 lock must NEVER permanently lock out 1.20+ player
        assertFalse(fixture.sign().isEditedByOther(client120));
        assertTrue(post.onActivate(Item.AIR_ITEM.clone(), client120));
        assertTrue(modernSent.stream().anyMatch(OpenSignPacket.class::isInstance));

        // Same-dye click on 1.19.73 returns false and resends BlockEntityDataPacket sync instead of opening editor
        fixture.sign().setEditorEntityRuntimeId(null);
        legacySent.clear();
        Item blackDye = new ItemDye(DyeColor.BLACK.getDyeData(), 1);
        assertFalse(post.onActivate(blackDye, client11973));
        assertTrue(legacySent.stream().anyMatch(BlockEntityDataPacket.class::isInstance));
        assertTrue(legacySent.stream().noneMatch(OpenSignPacket.class::isInstance));

        // Legacy 1.1 client uses Text1..Text4 and keeps its lock during editing
        Player client11 = mockPlayer(703L, ProtocolInfo.v1_1_0, 0.5, 64, 2.0, new ArrayList<>());
        when(fixture.level().getEntity(703L)).thenReturn(client11);
        fixture.sign().openEditor(client11, true);
        CompoundTag legacy11Tag = new CompoundTag()
                .putString("id", BlockEntity.SIGN)
                .putString("Text1", "Line1")
                .putString("Text2", "Line2")
                .putString("Text3", "")
                .putString("Text4", "");
        assertTrue(fixture.sign().updateCompoundTag(legacy11Tag, client11));
        assertEquals("Line1", fixture.sign().getText()[0]);
        assertEquals("Line2", fixture.sign().getText()[1]);
        assertEquals(703L, fixture.sign().getEditorEntityRuntimeId());

        CompoundTag spawn11 = fixture.sign().getSpawnCompound(ProtocolInfo.v1_1_0);
        assertEquals("Line1", spawn11.getString("Text1"));
        assertEquals("Line2", spawn11.getString("Text2"));
    }

    @Test
    void adventureAndDenyProtectionBlockSignActivation() {
        BlockSignPost post = new BlockSignPost(0);
        SignFixture fixture = createSignFixture(post, 0, 64, 0, null);
        List<DataPacket> sent = new ArrayList<>();
        Player player = mockPlayer(801L, ProtocolInfo.v1_20_10, 0.5, 64, 2.0, sent);

        when(player.isAdventure()).thenReturn(true);
        assertFalse(post.onActivate(Item.AIR_ITEM.clone(), player));
        assertTrue(sent.isEmpty());

        when(player.isAdventure()).thenReturn(false);
        when(fixture.level().isDenyProtected(post, player)).thenReturn(true);
        assertFalse(post.onActivate(Item.AIR_ITEM.clone(), player));
        assertTrue(sent.isEmpty());
    }

    @Test
    void standingSignMeta8FacesNorth() {
        // meta=8 faces north (-Z): z < block center is front, z > block center is back
        BlockSignPost northPost = new BlockSignPost(8);
        createSignFixture(northPost, 10, 64, 10, null);
        List<DataPacket> sent = new ArrayList<>();
        Player northFront = mockPlayer(901L, ProtocolInfo.v1_20_10, 10.5, 64, 8.0, sent);
        assertTrue(northPost.onActivate(Item.AIR_ITEM.clone(), northFront));
        assertTrue(sent.stream().filter(OpenSignPacket.class::isInstance).map(OpenSignPacket.class::cast).findFirst().orElseThrow().isFrontSide());

        sent.clear();
        Player northBack = mockPlayer(902L, ProtocolInfo.v1_20_10, 10.5, 64, 12.5, sent);
        assertTrue(northPost.onActivate(Item.AIR_ITEM.clone(), northBack));
        assertFalse(sent.stream().filter(OpenSignPacket.class::isInstance).map(OpenSignPacket.class::cast).findFirst().orElseThrow().isFrontSide());
    }

    @Test
    void chunkLoadDoesNotBroadcastStaleEditorLock() throws Exception {
        Level level = mock(Level.class);
        FullChunk chunk = mock(FullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        when(chunk.getX()).thenReturn(0);
        when(chunk.getZ()).thenReturn(0);
        when(chunk.getProvider()).thenReturn(provider);
        when(provider.getLevel()).thenReturn(level);
        when(level.getServer()).thenReturn(MockServer.get());

        List<DataPacket> viewerPackets = new ArrayList<>();
        // 观察者的运行时 ID 恰好等于磁盘中残留的锁 ID，最容易被误判为编辑者
        Player viewer = mockPlayer(999L, ProtocolInfo.v1_20_10, 0.5, 64, 2.0, viewerPackets);
        viewer.spawned = true;
        when(level.getChunkPlayers(0, 0)).thenReturn(Map.of(1, viewer));

        CompoundTag diskNbt = new CompoundTag()
                .putString("id", BlockEntity.SIGN)
                .putInt("x", 0).putInt("y", 64).putInt("z", 0)
                .putLong(BlockEntitySign.TAG_LOCKED_FOR_EDITING_BY, 999L);
        new BlockEntitySign(chunk, diskNbt);

        BlockEntityDataPacket spawnPkt = viewerPackets.stream()
                .filter(BlockEntityDataPacket.class::isInstance)
                .map(BlockEntityDataPacket.class::cast)
                .findFirst().orElseThrow();
        CompoundTag syncedNbt = NBTIO.read(spawnPkt.namedTag, ByteOrder.LITTLE_ENDIAN, true);
        assertEquals(-1L, syncedNbt.getLong(BlockEntitySign.TAG_LOCKED_FOR_EDITING_BY));
    }
}
