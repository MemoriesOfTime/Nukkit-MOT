package cn.nukkit.blockentity;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.block.PlayerBlockView;
import cn.nukkit.entity.Entity;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.generic.serializer.NetworkChunkSerializer;
import cn.nukkit.level.vibration.VibrationManager;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.BlockEntityDataPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.protocol.UpdateBlockPacket;
import cn.nukkit.plugin.PluginManager;
import cn.nukkit.utils.Hash;
import cn.nukkit.utils.serverconfig.ServerConfig;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BlockEntityMovingBlockRestoreTest {

    private static final String TEST_BLOCK_ENTITY = "MovingBlockRestoreTest";

    @BeforeAll
    static void initRegistries() {
        Block.init();
        BlockEntity.registerBlockEntity(BlockEntity.MOVING_BLOCK, BlockEntityMovingBlock.class);
        BlockEntity.registerBlockEntity(TEST_BLOCK_ENTITY, RestoredTestBlockEntity.class);
    }

    @ParameterizedTest
    @EnumSource(BlockFace.class)
    void movingSlabOnlyBlocksTheCellsReachedByThePiston(BlockFace face) {
        for (boolean extending : new boolean[]{true, false}) {
            BlockEntityPistonArm arm = mock(BlockEntityPistonArm.class);
            arm.facing = face;
            arm.extending = extending;
            arm.state = extending ? 1 : 3;
            BlockEntityMovingBlock actor = movingBlock(BlockID.SLAB, 0, arm);
            Block moving = Block.get(BlockID.MOVING_BLOCK, 0, actor);
            BlockFace travel = extending ? face : face.getOpposite();
            var probe = new SimpleAxisAlignedBB(-16.8, 73.1, 31.2, -16.2, 73.4, 31.8);
            AxisAlignedBB start = probe.getOffsetBoundingBox(-travel.getXOffset(), -travel.getYOffset(), -travel.getZOffset());
            arm.progress = extending ? 0 : 1;
            arm.lastProgress = extending ? -0.5f : 1.5f;
            assertTrue(moving.collidesWithBB(start));
            assertFalse(moving.collidesWithBB(probe));
            arm.lastProgress = arm.progress;
            arm.progress = 0.5f;
            assertTrue(moving.collidesWithBB(start));
            boolean negative = travel == BlockFace.WEST || travel == BlockFace.DOWN || travel == BlockFace.NORTH;
            assertEquals(negative, moving.collidesWithBB(probe));
            arm.lastProgress = 0.5f;
            arm.progress = extending ? 1 : 0;
            assertEquals(!negative, moving.collidesWithBB(start));
            assertTrue(moving.collidesWithBB(probe));
            arm.lastProgress = arm.progress;
            assertFalse(moving.collidesWithBB(start));
            assertTrue(moving.collidesWithBB(probe));
            assertFalse(moving.collidesWithBB(probe.getOffsetBoundingBox(0, 0.5, 0)));
        }
    }

    @Test
    void movingBlocksWithoutACarriedShapeDoNotCreateInvisibleWalls() {
        Block moving = Block.get(BlockID.MOVING_BLOCK);
        assertNull(moving.getBoundingBox());
        for (int id : new int[]{BlockID.AIR, BlockID.MOVING_BLOCK, BlockID.TORCH}) {
            BlockEntityMovingBlock actor = movingBlock(id, 0, null);
            moving.position(actor);
            assertNull(moving.getBoundingBox());
        }
        BlockEntityMovingBlock actor = movingBlock(BlockID.SLAB, 8, null);
        moving.position(actor);
        assertEquals(73.5, moving.getBoundingBox().getMinY());
        assertEquals(74, moving.getBoundingBox().getMaxY());
        assertEquals(0, actor.getBlock().getY());
    }

    @Test
    void originalMovingBlockApiKeepsItsTrapdoorBoundsAndRiderSupport() {
        BlockEntityMovingBlock actor = movingBlock(BlockID.TRAPDOOR, 0, null);
        assertEquals(73.1825, actor.getMovingBounds().getMaxY(), 1.0E-6);
        var feet = new SimpleAxisAlignedBB(-16.8, 73.1874, 31.2, -16.2, 73.1876, 31.8);
        assertTrue(actor.supportsRider(feet));
        assertFalse(actor.supportsRider(feet.getOffsetBoundingBox(0, 0.1, 0)));
    }

    @ParameterizedTest
    @CsvSource({"0,0,0.1825", "4,0.8175,1", "8,0,1"})
    void movingTrapdoorUsesTheViewersInnerFace(int meta, double bottom, double top) {
        BlockEntityMovingBlock actor = movingBlock(BlockID.POPLAR_TRAPDOOR, meta, null);
        var box = new SimpleAxisAlignedBB(-16.8, 73.18251, 31.2, -16.2, 74.98, 31.8);
        Player current = watcher(actor, GameVersion.V1_26_70, box);
        Player older = watcher(actor, GameVersion.V1_21_130_NETEASE, box);
        AxisAlignedBB panel = actor.getMovingBounds(current.getBlockView());
        assertEquals(73 + bottom, panel.getMinY(), 1.0E-6);
        assertEquals(73 + top, panel.getMaxY(), 1.0E-6);
        AxisAlignedBB replacement = actor.getMovingBounds(older.getBlockView());
        assertEquals(73, replacement.getMinY());
        assertEquals(74, replacement.getMaxY());
        if (meta == 0) {
            assertFalse(panel.intersectsWith(box));
            assertTrue(replacement.intersectsWith(box));
            assertEquals(73.1875, actor.getMovingBounds(null).getMaxY());
            var feet = new SimpleAxisAlignedBB(-16.8, 73.18241, 31.2, -16.2, 73.18261, 31.8);
            assertTrue(actor.supportsRider(current.getBlockView(), feet));
            assertFalse(actor.supportsRider(current.getBlockView(), feet.getOffsetBoundingBox(0, 0.005, 0)));
            assertFalse(actor.supportsRider(older.getBlockView(), feet));
            assertTrue(actor.supportsRider(older.getBlockView(), feet.getOffsetBoundingBox(0, 0.8175, 0)));
        }
    }

    @Test
    void carriedTrapdoorOnlyPushesThePlayerWhoSeesASolidReplacement() {
        BlockEntityPistonArm arm = mock(BlockEntityPistonArm.class);
        arm.facing = BlockFace.WEST;
        arm.extending = true;
        arm.state = 1;
        arm.lastProgress = 0.5f;
        arm.progress = 1;
        BlockEntityMovingBlock actor = movingBlock(BlockID.POPLAR_TRAPDOOR, 10, arm);
        Block moving = Block.get(BlockID.MOVING_BLOCK, 0, actor);
        var center = new SimpleAxisAlignedBB(-16.8, 73, 31.2, -16.2, 74.8, 31.8);
        Player current = watcher(actor, GameVersion.V1_26_70, center);
        Player older = watcher(actor, GameVersion.V1_21_130_NETEASE, center);
        Entity mob = mock(Entity.class);
        when(mob.getBoundingBox()).thenReturn(center);
        when(actor.level.getCollidingEntities(any(AxisAlignedBB.class))).thenReturn(new Entity[]{current, older, mob});

        assertFalse(current.getBlockView().forCollision(moving).collidesWithBB(center));
        assertTrue(older.getBlockView().forCollision(moving).collidesWithBB(center));
        assertFalse(moving.collidesWithBB(center));
        actor.moveCollidedEntities(arm, BlockFace.WEST);
        verify(arm).moveEntity(older, BlockFace.WEST);
        verify(arm, never()).moveEntity(current, BlockFace.WEST);
        verify(arm, never()).moveEntity(mob, BlockFace.WEST);
        assertEquals(BlockID.POPLAR_TRAPDOOR, actor.getBlock().getId());
    }

    @Test
    void stationaryReplacementAtTheDestinationCannotPushOrCarryTheViewer() {
        BlockEntityPistonArm arm = mock(BlockEntityPistonArm.class);
        arm.facing = BlockFace.EAST;
        arm.extending = true;
        arm.state = 1;
        arm.progress = 0.5f;
        BlockEntityMovingBlock actor = movingBlock(BlockID.POPLAR_TRAPDOOR, 10, arm);
        var body = new SimpleAxisAlignedBB(-17.45, 73.1, 31.2, -17.01, 74.9, 31.8);
        Player player = watcher(actor, GameVersion.V1_26_70, body);
        when(player.hasClientChunk(Level.chunkHash(-2, 1))).thenReturn(true);
        when(actor.level.getCollidingEntities(any(AxisAlignedBB.class))).thenReturn(new Entity[]{player});
        PlayerBlockView view = player.getBlockView();
        Block moving = Block.get(BlockID.MOVING_BLOCK, 0, actor);
        view.retainUntilSent(Block.get(BlockID.STONE, 0, actor), null);
        assertEquals(BlockID.STONE, view.forCollision(moving).getId());
        assertFalse(view.forCollision(moving).collidesWithBB(body));

        actor.moveCollidedEntities(arm, BlockFace.EAST);
        verify(arm, never()).moveEntity(player, BlockFace.EAST);
        assertNull(actor.getMovingBounds(view));
        assertFalse(actor.supportsRider(view, new SimpleAxisAlignedBB(-16.8, 73.99, 31.2, -16.2, 74.01, 31.8)));
        view.clear();
        AxisAlignedBB visible = actor.getMovingBounds(view);
        assertNotNull(visible);
        view.retainUntilSent(moving, null);
        assertEquals(visible.getMinX(), actor.getMovingBounds(view).getMinX());
    }

    private static Player watcher(BlockEntityMovingBlock actor, GameVersion version, AxisAlignedBB box) {
        Player player = mock(Player.class);
        player.level = actor.level;
        when(player.getGameVersion()).thenReturn(version);
        when(player.getBlockView()).thenReturn(new PlayerBlockView(player));
        when(player.getBoundingBox()).thenReturn(box);
        return player;
    }

    @Test
    void aRiderTouchingBothTheArmAndItsLoadMovesOnlyOncePerHalfStep() {
        BlockEntityMovingBlock load = movingBlock(BlockID.STONE, 0, null);
        Level level = load.level;
        BlockEntityPistonArm arm = new BlockEntityPistonArm(load.chunk,
                BlockEntity.getDefaultCompound(load.piston.asVector3(), BlockEntity.PISTON_ARM)
                        .putInt("facing", BlockFace.EAST.getIndex()));
        Entity rider = mock(Entity.class);
        when(rider.canBePushed()).thenReturn(true);
        when(rider.getPosition()).thenReturn(new Position(-17.5, 73, 31.5, level));
        var body = new SimpleAxisAlignedBB(-17.8, 73, 31.2, -17.2, 74.8, 31.8);
        when(rider.getBoundingBox()).thenReturn(body);
        when(level.getBlockEntity(load.asBlockVector3())).thenReturn(load);
        when(level.getServer().getPluginManager()).thenReturn(mock(PluginManager.class));
        when(level.getCollidingEntities(any(AxisAlignedBB.class))).thenAnswer(call ->
                body.intersectsWith(call.getArgument(0)) ? new Entity[]{rider} : new Entity[0]);
        arm.move(true, new ArrayList<>(List.of(load.piston.getSide(BlockFace.EAST))));
        when(level.getServer().getTick()).thenReturn(1);
        assertTrue(arm.onUpdate());
        verify(rider).onPushByPiston(arm, BlockFace.EAST);

        body.offset(0.5, 0, 0);
        when(level.getServer().getTick()).thenReturn(2);
        assertTrue(arm.onUpdate());
        verify(rider, times(2)).onPushByPiston(arm, BlockFace.EAST);
        when(level.getServer().getTick()).thenReturn(3);
        assertFalse(arm.onUpdate());
        verify(rider, times(2)).onPushByPiston(arm, BlockFace.EAST);
    }

    @ParameterizedTest
    @EnumSource(BlockFace.class)
    void retractingArmNeverPushesEntitiesBehindThePiston(BlockFace face) {
        BlockEntityMovingBlock moving = movingBlock(BlockID.SLAB, 0, null);
        Level level = moving.level;
        BlockEntityPistonArm arm = new BlockEntityPistonArm(moving.chunk,
                BlockEntity.getDefaultCompound(moving.piston.asVector3(), BlockEntity.PISTON_ARM)
                        .putInt("facing", face.getIndex()).putByte("State", 2).putFloat("Progress", 1));
        arm.move(false, List.of());
        Entity entity = mock(Entity.class);
        when(entity.canBePushed()).thenReturn(true);
        when(entity.getPosition()).thenReturn(new Position(0, 64, 0, level));
        when(level.getServer().getPluginManager()).thenReturn(mock(PluginManager.class));
        when(level.getCollidingEntities(any(AxisAlignedBB.class))).thenReturn(new Entity[]{entity});
        when(level.getServer().getTick()).thenReturn(1);
        arm.onUpdate();
        ArgumentCaptor<AxisAlignedBB> query = ArgumentCaptor.forClass(AxisAlignedBB.class);
        verify(level).getCollidingEntities(query.capture());
        assertEquals(arm.x + face.getXOffset() * 0.5, query.getValue().getMinX());
        assertEquals(arm.y + face.getYOffset() * 0.5, query.getValue().getMinY());
        assertEquals(arm.z + face.getZOffset() * 0.5, query.getValue().getMinZ());
        verify(entity).onPushByPiston(arm, face);
    }

    @ParameterizedTest
    @CsvSource({"V1_21_130_NETEASE,shown,true", "V1_21_130_NETEASE,hidden,false",
            "V1_21_130_NETEASE,rotated,false", "V1_21_130_NETEASE,replaced,false",
            "V1_21_130_NETEASE,unloaded,false", "V1_21_130_NETEASE,normal,false",
            "V1_21_130,shown,false", "V1_26_70,shown,false"})
    void stickyHeadIsRestoredOnlyForTheAffectedViewAfterExtension(GameVersion version, String scene, boolean resend) {
        BlockEntityMovingBlock moving = movingBlock(BlockID.STONE, 0, null);
        Level level = moving.level;
        boolean sticky = !scene.equals("normal");
        BlockEntityPistonArm arm = new BlockEntityPistonArm(moving.chunk,
                BlockEntity.getDefaultCompound(new Vector3(-17, 73, 31), BlockEntity.PISTON_ARM)
                        .putInt("facing", BlockFace.EAST.getIndex()).putBoolean("Sticky", sticky));
        Player player = watcher(moving, version, new SimpleAxisAlignedBB(-16, 74, 31, -15, 76, 32));
        when(player.hasClientChunk(Level.chunkHash(-1, 1))).thenReturn(!scene.equals("unloaded"));
        when(level.getChunkPlayers(-1, 1)).thenReturn(Map.of(1, player));
        int id = sticky ? BlockID.PISTON_HEAD_STICKY : BlockID.PISTON_HEAD;
        Block head = Block.get(scene.equals("replaced") ? BlockID.STONE : id, 4, level, -16, 73, 31);
        when(level.getBlock(new Vector3(-16, 73, 31), false)).thenReturn(head);
        if (scene.equals("hidden") || scene.equals("rotated")) {
            int previous = scene.equals("hidden") ? BlockID.AIR : id;
            player.getBlockView().retainUntilSent(Block.get(previous, 5, level, -16, 73, 31), null);
        }
        when(level.getCollidingEntities(any(AxisAlignedBB.class))).thenReturn(new Entity[0]);
        when(level.getServer().getTick()).thenReturn(10);
        arm.move(true, new ArrayList<>());
        when(level.getServer().getTick()).thenReturn(11);
        assertTrue(arm.onUpdate());
        assertTrue(arm.onUpdate());
        verify(level, never()).sendBlocks(any(Player.class), any(Vector3[].class), anyInt());
        assertFalse(arm.onUpdate());
        assertEquals(2, arm.state);
        verify(level, times(resend ? 1 : 0)).sendBlocks(eq(player), eq(new Block[]{head}), eq(UpdateBlockPacket.FLAG_ALL));
        verify(level, times(resend ? 1 : 0)).sendBlocks(any(Player.class), any(Vector3[].class), anyInt());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void pistonGivesTheClientTwoTicksToSimulateBothHalfSteps(boolean extending) {
        BlockEntityMovingBlock moving = movingBlock(BlockID.STONE, 0, null);
        Level level = moving.level;
        BlockEntityPistonArm arm = new BlockEntityPistonArm(moving.chunk,
                BlockEntity.getDefaultCompound(moving.piston.asVector3(), BlockEntity.PISTON_ARM)
                        .putInt("facing", BlockFace.EAST.getIndex()));
        when(level.getCollidingEntities(any(AxisAlignedBB.class))).thenReturn(new Entity[0]);
        when(level.getServer().getTick()).thenReturn(10);
        arm.move(extending, List.of());
        assertTrue(arm.onUpdate());
        assertEquals(extending ? 0 : 1, arm.progress);
        verify(level, never()).getCollidingEntities(any(AxisAlignedBB.class));

        when(level.getServer().getTick()).thenReturn(11);
        assertTrue(arm.onUpdate());
        assertEquals(0.5, arm.progress);
        when(level.getServer().getTick()).thenReturn(12);
        assertTrue(arm.onUpdate());
        assertEquals(extending ? 1 : 0, arm.progress);
        verify(level, times(2)).getCollidingEntities(any(AxisAlignedBB.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reloadingAPistonKeepsItsPendingHalfStep(boolean extending) {
        BlockEntityMovingBlock moving = movingBlock(BlockID.SLAB, 0, null);
        int state = extending ? 1 : 3;
        BlockEntityPistonArm arm = new BlockEntityPistonArm(moving.chunk,
                BlockEntity.getDefaultCompound(moving.piston.asVector3(), BlockEntity.PISTON_ARM)
                        .putInt("facing", BlockFace.EAST.getIndex()).putByte("State", state).putByte("NewState", state)
                        .putBoolean("Extending", extending).putFloat("Progress", 0.5f));
        assertEquals(extending ? 0 : 1, arm.lastProgress);
        assertEquals(state, arm.newState);
    }

    @ParameterizedTest
    @ValueSource(ints = {ProtocolInfo.v1_26_60, ProtocolInfo.v1_26_70})
    void clientCanResolveTheCarriedStateAndDirection(int protocol) {
        BlockEntityPistonArm arm = mock(BlockEntityPistonArm.class);
        arm.facing = BlockFace.EAST;
        arm.extending = true;
        BlockEntityMovingBlock actor = movingBlock(BlockID.SLAB, 8, arm);
        CompoundTag tag = actor.getSpawnCompound(protocol);
        CompoundTag carried = tag.getCompound("movingBlock");
        assertEquals("minecraft:smooth_stone_slab", carried.getString("name"));
        assertEquals("top", carried.getCompound("states").getString("minecraft:vertical_half"));
        assertTrue(tag.getBoolean("expanding"));
        for (int older : new int[]{ProtocolInfo.v1_21_130, ProtocolInfo.v1_26_50}) {
            CompoundTag legacy = actor.getSpawnCompound(older);
            assertEquals(BlockID.SLAB, legacy.getCompound("movingBlock").getInt("id"));
            assertEquals(8, legacy.getCompound("movingBlock").getInt("meta"));
            assertFalse(legacy.contains("expanding"));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void pistonSendsTheCarriedStateForTheViewersPalette(boolean expanding) throws IOException {
        BlockEntityPistonArm arm = mock(BlockEntityPistonArm.class);
        arm.facing = BlockFace.WEST;
        arm.state = expanding ? 1 : 3;
        arm.extending = expanding;
        BlockEntityMovingBlock actor = movingBlock(BlockID.POPLAR_TRAPDOOR, 10, arm);
        CompoundTag standard = sentActor(actor, GameVersion.V1_21_130);
        assertEquals(BlockID.INFO_UPDATE, standard.getCompound("movingBlock").getInt("id"));
        assertEquals(0, standard.getCompound("movingBlock").getInt("meta"));
        assertFalse(standard.contains("expanding"));

        CompoundTag older = sentActor(actor, GameVersion.V1_21_130_NETEASE);
        assertEquals("minecraft:info_update", older.getCompound("movingBlock").getString("name"));
        assertEquals(expanding, older.getBoolean("expanding"));
        CompoundTag current = sentActor(actor, GameVersion.V1_26_70);
        assertEquals("minecraft:poplar_trapdoor", current.getCompound("movingBlock").getString("name"));
        assertEquals(expanding, current.getBoolean("expanding"));
        assertEquals(BlockID.POPLAR_TRAPDOOR, actor.getBlock().getId());
        assertEquals(10, actor.getBlock().getDamage());
    }

    @ParameterizedTest
    @EnumSource(value = GameVersion.class, names = {"V1_2_0", "V1_12_0", "V1_17_0", "V1_21_50_NETEASE"})
    void numericMovingBlockMatchesTheClientFallback(GameVersion version) throws IOException {
        BlockEntityMovingBlock actor = movingBlock(BlockID.POPLAR_TRAPDOOR, 10, null);
        CompoundTag carried = sentActor(actor, version).getCompound("movingBlock");
        boolean byteId = version == GameVersion.V1_2_0;
        assertEquals(byteId ? BlockID.POPLAR_TRAPDOOR & 255 : BlockID.INFO_UPDATE, carried.getInt("id"));
        assertEquals(byteId ? 10 : 0, carried.getInt("meta"));
        assertFalse(carried.contains("name"));
    }

    private static CompoundTag sentActor(BlockEntityMovingBlock actor, GameVersion version) throws IOException {
        Player viewer = mock(Player.class);
        viewer.protocol = version.getProtocol();
        when(viewer.getGameVersion()).thenReturn(version);
        actor.spawnTo(viewer);
        ArgumentCaptor<BlockEntityDataPacket> packet = ArgumentCaptor.forClass(BlockEntityDataPacket.class);
        verify(viewer).dataPacket(packet.capture());
        CompoundTag sent = NBTIO.read(packet.getValue().namedTag, ByteOrder.LITTLE_ENDIAN, true);
        byte[] chunk = NetworkChunkSerializer.serializeBlockEntities(List.of(actor), version.getProtocol(), version.isNetEase());
        assertEquals(sent, NBTIO.read(chunk, ByteOrder.LITTLE_ENDIAN, true));
        return sent;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void movingStateMatchesTheExactEntryUsedByBlockUpdates(boolean hashed) throws IOException {
        boolean previous = GlobalBlockPalette.useHashedBlockNetworkIds();
        try {
            GlobalBlockPalette.setUseHashedBlockNetworkIds(hashed);
            int id = BlockID.COBBLED_DEEPSLATE_DOUBLE_SLAB;
            BlockEntityMovingBlock actor = movingBlock(id, 0, null);
            for (GameVersion version : List.of(GameVersion.V1_26_60, GameVersion.V1_26_70)) {
                CompoundTag state = sentActor(actor, version).getCompound("movingBlock");
                int expected = GlobalBlockPalette.getOrCreateRuntimeId(version, id, 0);
                int actual = hashed ? Hash.hashBlock(state) : GlobalBlockPalette.getPaletteByProtocol(version).getRuntimeId(state);
                assertEquals(expected, actual, version::toString);
            }
        } finally {
            GlobalBlockPalette.setUseHashedBlockNetworkIds(previous);
        }
    }

    @Test
    void extensionSendsTheArmBeforeTheCarriedStateInTheSameTick() throws IOException {
        Level level = mock(Level.class);
        Server server = mock(Server.class);
        when(level.getServer()).thenReturn(server);
        when(server.getServerConfig()).thenReturn(new ServerConfig());
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
        when(level.getVibrationManager()).thenReturn(mock(VibrationManager.class));
        BaseFullChunk chunk = mock(BaseFullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        when(chunk.getProvider()).thenReturn(provider);
        when(provider.getLevel()).thenReturn(level);
        when(level.getChunk(0, 0)).thenReturn(chunk);
        when(level.getMaxBlockY()).thenReturn(319);
        when(level.isSidePowered(any(Block.class), any())).thenReturn(true);
        Block base = Block.get(BlockID.PISTON, BlockFace.EAST.getIndex(), new Position(8, 64, 8, level));
        Position source = new Position(7, 64, 8, level);
        BlockEntityPistonArm arm = new BlockEntityPistonArm(chunk,
                BlockEntity.getDefaultCompound(base, BlockEntity.PISTON_ARM).putInt("facing", BlockFace.WEST.getIndex()));
        when(level.getBlockEntity(any(Vector3.class))).thenAnswer(i -> base.equals(i.getArgument(0)) ? arm : null);
        when(level.getBlockEntityIfLoaded(any(Vector3.class))).thenAnswer(i -> level.getBlockEntity(i.<Vector3>getArgument(0)));
        doAnswer(i -> {
            BlockEntity actor = i.getArgument(0);
            doReturn(actor).when(level).getBlockEntity(eq(new Vector3(actor.x, actor.y, actor.z)));
            return null;
        }).when(chunk).addBlockEntity(any(BlockEntityMovingBlock.class));
        when(level.getBlock(anyInt(), anyInt(), anyInt(), anyInt())).thenAnswer(i -> {
            Position position = new Position(i.<Integer>getArgument(0), i.<Integer>getArgument(1), i.<Integer>getArgument(2), level);
            return Block.get(position.equals(source) ? BlockID.STONE : BlockID.AIR, 0, position);
        });
        when(level.getBlock(any(Vector3.class))).thenAnswer(i -> {
            Vector3 pos = i.getArgument(0);
            return level.getBlock(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ(), 0);
        });
        Player viewer = mock(Player.class);
        viewer.spawned = true;
        viewer.protocol = ProtocolInfo.v1_21_130;
        when(viewer.getGameVersion()).thenReturn(GameVersion.V1_21_130_NETEASE);
        Player standard = mock(Player.class);
        standard.spawned = true;
        standard.protocol = ProtocolInfo.CURRENT_PROTOCOL;
        when(standard.getGameVersion()).thenReturn(GameVersion.V1_26_70);
        when(level.getChunkPlayers(0, 0)).thenReturn(Map.of(1, viewer, 2, standard));

        base.onUpdate(Level.BLOCK_UPDATE_REDSTONE);

        ArgumentCaptor<BlockEntityDataPacket> packets = ArgumentCaptor.forClass(BlockEntityDataPacket.class);
        verify(viewer, times(2)).dataPacket(packets.capture());
        CompoundTag start = NBTIO.read(packets.getAllValues().get(0).namedTag, ByteOrder.LITTLE_ENDIAN, true);
        assertEquals(BlockEntity.PISTON_ARM, start.getString("id"));
        assertEquals(1, start.getByte("State"));
        CompoundTag moving = NBTIO.read(packets.getAllValues().get(1).namedTag, ByteOrder.LITTLE_ENDIAN, true);
        assertEquals(BlockEntity.MOVING_BLOCK, moving.getString("id"));
        assertEquals("minecraft:stone", moving.getCompound("movingBlock").getString("name"));
        assertEquals(6, moving.getInt("x"));
        ArgumentCaptor<BlockEntityDataPacket> current = ArgumentCaptor.forClass(BlockEntityDataPacket.class);
        verify(standard, times(2)).dataPacket(current.capture());
        assertEquals(6, current.getAllValues().get(0).x);
        assertEquals(8, current.getAllValues().get(1).x);
    }

    private static BlockEntityMovingBlock movingBlock(int id, int meta, BlockEntityPistonArm arm) {
        Level level = mock(Level.class);
        BaseFullChunk chunk = mock(BaseFullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        when(chunk.getProvider()).thenReturn(provider);
        when(provider.getLevel()).thenReturn(level);
        when(level.getServer()).thenReturn(mock(Server.class));
        Position destination = new Position(-17, 73, 31, level);
        Vector3 origin = arm == null ? destination.west(2) : destination.getSide(arm.facing.getOpposite(), arm.extending ? 2 : 1);
        CompoundTag nbt = BlockEntity.getDefaultCompound(destination, BlockEntity.MOVING_BLOCK)
                .putInt("pistonPosX", origin.getFloorX())
                .putInt("pistonPosY", origin.getFloorY())
                .putInt("pistonPosZ", origin.getFloorZ())
                .putBoolean("expanding", arm != null && arm.extending)
                .putCompound("movingBlock", new CompoundTag().putInt("id", id).putInt("meta", meta));
        BlockEntityMovingBlock actor = new BlockEntityMovingBlock(chunk, nbt);
        when(level.getBlockEntityIfLoaded(any(Vector3.class))).thenAnswer(i ->
                i.<Vector3>getArgument(0).equals(destination) ? actor : arm);
        return actor;
    }

    @Test
    void orphanedMovingBlockRestoresItsSavedBlockEntity() {
        Level level = mock(Level.class);
        Server server = mock(Server.class);
        BaseFullChunk chunk = mock(BaseFullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        lenient().when(chunk.getProvider()).thenReturn(provider);
        lenient().when(provider.getLevel()).thenReturn(level);
        lenient().when(level.getServer()).thenReturn(server);
        lenient().when(level.getChunk(0, 0)).thenReturn(chunk);
        lenient().when(level.isChunkLoaded(0, 0)).thenReturn(false);

        CompoundTag movingEntity = new CompoundTag()
                .putString("id", TEST_BLOCK_ENTITY)
                .putInt("x", 0)
                .putInt("y", 64)
                .putInt("z", 0)
                .putInt("payload", 42);
        CompoundTag nbt = BlockEntity.getDefaultCompound(new Vector3(0, 64, 0), BlockEntity.MOVING_BLOCK)
                .putInt("pistonPosX", 0)
                .putInt("pistonPosY", 64)
                .putInt("pistonPosZ", 0)
                .putCompound("movingBlock", new CompoundTag()
                        .putInt("id", BlockID.CHEST)
                        .putInt("meta", 0))
                .putCompound("movingEntity", movingEntity);

        BlockEntityMovingBlock movingBlock = new BlockEntityMovingBlock(chunk, nbt);
        clearInvocations(chunk);

        movingBlock.onUpdate();

        ArgumentCaptor<BlockEntity> restoredCaptor = ArgumentCaptor.forClass(BlockEntity.class);
        verify(chunk).addBlockEntity(restoredCaptor.capture());
        RestoredTestBlockEntity restored = (RestoredTestBlockEntity) restoredCaptor.getValue();
        assertEquals(42, restored.namedTag.getInt("payload"));
        assertEquals(0, restored.getFloorX());
        assertEquals(64, restored.getFloorY());
        assertEquals(0, restored.getFloorZ());
    }

    public static final class RestoredTestBlockEntity extends BlockEntity {

        public RestoredTestBlockEntity(FullChunk chunk, CompoundTag nbt) {
            super(chunk, nbt);
        }

        @Override
        public boolean isBlockEntityValid() {
            return true;
        }
    }
}
