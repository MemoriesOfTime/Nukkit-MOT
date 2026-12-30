package cn.nukkit;

import cn.nukkit.PlayerMovementCollisionGateTest.TestPlayer;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockFence;
import cn.nukkit.block.BlockStairs;
import cn.nukkit.block.BlockThin;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.leveldb.BlockStateMapping;
import cn.nukkit.level.format.leveldb.LevelDBConstants;
import cn.nukkit.level.format.leveldb.structure.BlockStateSnapshot;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.utils.CollisionHelper;
import org.cloudburstmc.nbt.NbtMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

import static cn.nukkit.PlayerMovementCollisionGateTest.*;
import static cn.nukkit.block.BlockID.*;
import static org.junit.jupiter.api.Assertions.*;

class PlayerClientBlockCollisionTest {
    private static TestPlayer standingAt(Block block, GameVersion version) {
        var blocks = ground(1);
        block.setComponents(1, FLOOR, 0);
        blocks.put("1:" + FLOOR + ":0", block);
        TestPlayer player = player(blocks);
        player.gameVersion = version;
        player.protocol = version.getProtocol();
        return player;
    }

    @ParameterizedTest
    @EnumSource(value = GameVersion.class, names = {"V1_21_130_NETEASE", "V1_26_70"})
    void projectedWallCornerAndStraightWallHaveDifferentEdges(GameVersion version) {
        var northEast = Block.get(COBBLESTONE_WALL, 4176);
        var player = standingAt(northEast, version);
        var corner = new SimpleAxisAlignedBB(1.85, FLOOR + 0.1, 0.04, 1.95, FLOOR + 0.9, 0.15);
        assertTrue(player.level.hasCollision(player, corner, false));
        assertFalse(player.level.hasCollision(null, corner, false));
        var narrow = standingAt(Block.get(COBBLESTONE_WALL, 320), version);
        var lip = new SimpleAxisAlignedBB(1.26, FLOOR + 0.1, 0.04, 1.29, FLOOR + 0.9, 0.15);
        assertFalse(narrow.level.hasCollision(narrow, lip, false));
    }

    @ParameterizedTest
    @EnumSource(value = GameVersion.class, names = {"V1_21_130_NETEASE", "V1_26_70"})
    void projectedDoorEdgesMatchThePlayersStoppingPoint(GameVersion version) {
        var blocks = ground(1);
        TestPlayer player = player(blocks);
        player.gameVersion = version;
        player.protocol = version.getProtocol();
        for (int id : new int[]{WOODEN_DOOR_BLOCK, IRON_DOOR_BLOCK}) {
            Block lower = Block.get(id, 2, player.level, 1, FLOOR, 0, 0);
            Block upper = Block.get(id, 8, player.level, 1, FLOOR + 1, 0, 0);
            blocks.put("1:64:0", lower);
            blocks.put("1:65:0", upper);
            for (Block part : new Block[]{lower, upper}) {
                var box = player.getBlockView().forCollision(part).getBoundingBox();
                assertEquals(1.8175, box.getMinX(), 1e-7);
                assertEquals(2.0, box.getMaxX(), 1e-7);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(BlockFace.class)
    void olderChorusPlantsFollowVisibleNeighboursOnly(BlockFace face) {
        var blocks = ground(1);
        TestPlayer player = player(blocks);
        player.gameVersion = GameVersion.V1_21_130_NETEASE;
        player.protocol = player.gameVersion.getProtocol();
        Block plant = Block.get(CHORUS_PLANT, 0, player.level, 4, FLOOR, 4, 0);
        blocks.put("4:64:4", plant);
        int x = 4 + face.getXOffset(), y = FLOOR + face.getYOffset(), z = 4 + face.getZOffset();
        blocks.put(x + ":" + y + ":" + z, Block.get(CHORUS_PLANT, 0, player.level, x, y, z, 0));
        double px = 4.5 + face.getXOffset() * 0.45;
        double py = FLOOR + 0.5 + face.getYOffset() * 0.45;
        double pz = 4.5 + face.getZOffset() * 0.45;
        var tip = new SimpleAxisAlignedBB(px - 0.01, py - 0.01, pz - 0.01, px + 0.01, py + 0.01, pz + 0.01);
        var view = player.getBlockView();
        assertTrue(view.forCollision(plant).collidesWithBB(tip));
        String neighbour = x + ":" + y + ":" + z;
        Block removed = blocks.remove(neighbour);
        assertFalse(view.forCollision(plant).collidesWithBB(tip));
        blocks.put(neighbour, removed);
        player.gameVersion = GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
        assertFalse(view.forCollision(plant).collidesWithBB(tip));
    }

    @ParameterizedTest
    @ValueSource(ints = {6, 7})
    void legacyEndRodAndInvisibleLightUseDifferentShapes(int data) {
        var center = new SimpleAxisAlignedBB(1.4, FLOOR + 0.9, 0.4, 1.6, FLOOR + 1.1, 0.6);
        TestPlayer player = standingAt(Block.get(END_ROD, data), GameVersion.V1_12_0);
        assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, center));
        assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, player, center.getOffsetBoundingBox(0.3, 0, 0)));
        assertFalse(player.level.hasCollision(player, center, false));
        player.gameVersion = GameVersion.V1_14_60;
        player.protocol = player.gameVersion.getProtocol();
        assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, center));
        assertTrue(player.level.hasCollision(player, center, false));
        assertFalse(player.level.hasCollision(player, center.getOffsetBoundingBox(0.3, 0, 0), false));
        player.gameVersion = GameVersion.V1_16_0;
        player.protocol = player.gameVersion.getProtocol();
        assertFalse(player.level.hasCollision(player, center, false));
        assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, player, center));
    }

    @Test
    void netEaseCanStandOnAGatewayOutsideTheEndAndPassThroughItInTheEnd() {
        Block gateway = Block.get(END_GATEWAY);
        TestPlayer player = standingAt(gateway, GameVersion.V1_21_130_NETEASE);
        var feet = new SimpleAxisAlignedBB(1.9, FLOOR + 0.98, 0.2, 2.5, FLOOR + 1.01, 0.8);
        assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, feet));
        assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, player, feet.getOffsetBoundingBox(0, 0.1, 0)));
        assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, player, feet.getOffsetBoundingBox(0.11, 0, 0)));
        assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, null, feet));
        assertTrue(player.level.hasCollision(player, feet, false));
        player.lastUpdate = TICK[0];
        player.speed = new Vector3();
        player.onGround = false;
        player.place(1.5, FLOOR + 1.1, 0.5);
        for (int tick = 0; tick < 180; tick++) {
            player.input(tick % 2 == 0 ? 1.51 : 1.5, FLOOR + 1, null);
            player.onUpdate(++TICK[0]);
            assertTrue(player.isOnGround(), "tick " + tick);
            assertEquals(0, player.getInAirTicks());
        }
        assertEquals(0, player.motionPackets);
        assertEquals(0, player.selfPositionPackets);
        Mockito.when(player.level.getDimension()).thenReturn(Level.DIMENSION_THE_END);
        assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, player, feet));
        assertFalse(player.level.hasCollision(player, feet, false));
        Mockito.when(player.level.getDimension()).thenReturn(Level.DIMENSION_OVERWORLD);
        player.gameVersion = GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
        assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, player, feet));
        assertFalse(player.level.hasCollision(player, feet, false));
        assertTrue(gateway.canPassThrough());
    }

    @ParameterizedTest
    @CsvSource({"85, 1.5", "102, 1.0", "101, 1.0"})
    void connectionStatesReplaceNeighbourInferenceAtThePaletteBoundary(int id, double height) {
        int south = id == FENCE ? BlockFence.FLAG_CONNECTION_SOUTH : BlockThin.FLAG_CONNECTION_SOUTH;
        var edge = new SimpleAxisAlignedBB(1.46, FLOOR + height - 0.05, 0.9, 1.54, FLOOR + height + 0.05, 0.99);
        TestPlayer player = standingAt(Block.get(id, south), GameVersion.V1_26_50_27);
        assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, edge));
        player.gameVersion = GameVersion.V1_26_45;
        player.protocol = player.gameVersion.getProtocol();
        assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, player, edge));

        var blocks = ground(1);
        Block isolated = Block.get(id, 0);
        isolated.setComponents(1, FLOOR, 0);
        blocks.put("1:64:0", isolated);
        Block neighbour = Block.get(POPLAR_TRAPDOOR, 10);
        neighbour.setComponents(1, FLOOR, 1);
        blocks.put("1:64:1", neighbour);
        player = player(blocks);
        player.gameVersion = GameVersion.V1_21_130_NETEASE;
        player.protocol = player.gameVersion.getProtocol();
        assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, edge));
        player.gameVersion = GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
        assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, player, edge));
        assertEquals(0, isolated.getDamage());
    }

    @ParameterizedTest
    @EnumSource(value = BlockFace.class, names = {"NORTH", "SOUTH", "WEST", "EAST"})
    void fenceOnlyReachesTheVisibleFrontOfAStickyHead(BlockFace face) {
        var blocks = ground(1);
        Block fence = Block.get(FENCE);
        fence.setComponents(1, FLOOR, 0);
        blocks.put("1:64:0", fence);
        TestPlayer player = player(blocks);
        player.gameVersion = GameVersion.V1_21_130_NETEASE;
        player.protocol = player.gameVersion.getProtocol();

        int x = 1 + face.getXOffset();
        int z = face.getZOffset();
        Block head = Block.get(PISTON_HEAD_STICKY, face.getIndex(), player.level, x, FLOOR, z);
        blocks.put(x + ":64:" + z, head);
        double fx = 1.5 + 0.475 * face.getXOffset();
        double fz = 0.5 + 0.475 * face.getZOffset();
        var feet = new SimpleAxisAlignedBB(fx - 0.3, FLOOR + 1.49, fz - 0.3, fx + 0.3, FLOOR + 1.51, fz + 0.3);
        assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, feet));
        head.setDamage(face.getOpposite().getIndex());
        assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, player, feet));
        head.setDamage(face.getIndex());
        blocks.remove(x + ":64:" + z);
        assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, player, feet));
        blocks.put(x + ":64:" + z, head);
        player.gameVersion = GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
        assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, player, feet));
    }

    @Test
    void legacyCornerDependsOnWhetherTheNeighbourIsVisibleAsStairs() {
        var blocks = ground(1);
        int outerLeft = BlockStairs.CORNER_OUTER_LEFT << BlockStairs.CORNER_SHIFT;
        Block stairs = Block.get(WOODEN_STAIRS, outerLeft);
        stairs.setComponents(1, FLOOR, 0);
        blocks.put("1:64:0", stairs);
        Block other = Block.get(POPLAR_STAIRS, 3);
        other.setComponents(2, FLOOR, 0);
        blocks.put("2:64:0", other);
        TestPlayer player = player(blocks);
        var corner = new SimpleAxisAlignedBB(1.6, FLOOR + 0.9, 0.7, 1.8, FLOOR + 1.1, 0.9);
        player.gameVersion = GameVersion.V1_21_130_NETEASE;
        player.protocol = player.gameVersion.getProtocol();
        assertTrue(player.level.hasCollision(player, corner, false));
        Block oak = Block.get(WOODEN_STAIRS, 3);
        oak.setComponents(2, FLOOR, 0);
        blocks.put("2:64:0", oak);
        assertFalse(player.level.hasCollision(player, corner, false));
        blocks.remove("2:64:0");
        player.gameVersion = GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
        assertFalse(player.level.hasCollision(player, corner, false));
        assertEquals(outerLeft, stairs.getDamage());
    }

    private static BlockStateSnapshot savedState(String name, NbtMap properties) {
        NbtMap tag = NbtMap.builder().putString("name", "minecraft:" + name)
                .putCompound("states", properties).putInt("version", LevelDBConstants.STATE_VERSION).build();
        BlockStateSnapshot snapshot = BlockStateMapping.get().getStateUnsafe(tag);
        assertNotNull(snapshot, name);
        return snapshot;
    }

    private static TestPlayer viewingSnapshot(BlockStateSnapshot state) {
        TestPlayer player = standingAt(Block.get(state.getLegacyId(), state.getLegacyData()), GameVersion.V1_26_70);
        var section = new LevelDBChunkSection(FLOOR >> 4);
        section.getStorages()[0].set(1, FLOOR & 15, 0, state);
        var chunk = Mockito.mock(LevelDBChunk.class);
        Mockito.when(chunk.isGenerated()).thenReturn(true);
        Mockito.when(chunk.getSection(FLOOR >> 4)).thenReturn(section);
        Mockito.when(chunk.getBlockId(1, FLOOR, 0, 0)).thenReturn(state.getLegacyId());
        player.chunk = chunk;
        Mockito.doCallRealMethod().when(chunk).getBlockStateSnapshot(1, FLOOR, 0);
        Mockito.doReturn(chunk).when(player.level).getChunkIfLoaded(0, 0);
        player.usedChunks.put(Level.chunkHash(0, 0), true);
        return player;
    }

    @Test
    void savedChorusConnectionsFollowTheChunk() {
        var plant = savedState("chorus_plant", NbtMap.builder()
                .putBoolean("minecraft:connection_up", true).putBoolean("minecraft:connection_down", false)
                .putBoolean("minecraft:connection_north", true).putBoolean("minecraft:connection_south", false)
                .putBoolean("minecraft:connection_east", false).putBoolean("minecraft:connection_west", false).build());
        var player = viewingSnapshot(plant);
        var edge = new SimpleAxisAlignedBB(1.4, FLOOR + 0.98, 0.01, 1.6, FLOOR + 1.02, 0.08);
        for (GameVersion version : new GameVersion[]{GameVersion.V1_26_70, GameVersion.V1_26_60}) {
            player.gameVersion = version;
            player.protocol = version.getProtocol();
            assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, edge));
            assertFalse(player.level.hasCollision(player, edge.getOffsetBoundingBox(0, 0, 0.91), false));
        }
        player.gameVersion = GameVersion.V1_26_50;
        player.protocol = player.gameVersion.getProtocol();
        assertFalse(player.level.hasCollision(player, edge, false));
        assertEquals(0, plant.getLegacyData());
    }

    @ParameterizedTest
    @CsvSource({
            "V1_2_10, 24, false", "V1_2_10, 9, true", "V1_2_13, 24, true",
            "V1_12_0, 24, true", "V1_13_0, 24, true", "V1_14_0, 8, false", "V1_14_0, 24, true",
            "V1_16_0, 26, true", "V1_16_100, 9, false", "V1_26_70, 24, true"
    })
    void bothDoorHalvesUseTheHingeVisibleToTheClient(GameVersion version, int upper, boolean right) {
        var blocks = ground(1);
        TestPlayer player = player(blocks);
        player.protocol = version.getProtocol();
        player.gameVersion = version;
        Block bottom = Block.get(WOODEN_DOOR_BLOCK, 4, player.level, 1, FLOOR, 0, 0);
        Block top = Block.get(WOODEN_DOOR_BLOCK, upper, player.level, 1, FLOOR + 1, 0, 0);
        blocks.put("1:64:0", bottom);
        blocks.put("1:65:0", top);
        for (Block part : new Block[]{bottom, top}) {
            Block visible = player.getBlockView().forCollision(part);
            var north = new SimpleAxisAlignedBB(1.4, part.y + 0.3, 0, 1.6, part.y + 0.7, 0.1);
            assertEquals(!right, visible.collidesWithBB(north));
            assertEquals(right, visible.collidesWithBB(north.getOffsetBoundingBox(0, 0, 0.9)));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {WOODEN_DOOR_BLOCK, IRON_DOOR_BLOCK})
    void closedDoorKeepsItsDefaultFacingWhenSeveralAliasesShareOneRuntimeId(int id) {
        var version = GameVersion.V1_13_0;
        int runtime = GlobalBlockPalette.getOrCreateRuntimeId(version, id, 0);
        assertEquals(id << Block.DATA_BITS, GlobalBlockPalette.getLegacyFullId(version, runtime));

        var blocks = ground(1);
        TestPlayer player = player(blocks);
        player.gameVersion = version;
        player.protocol = version.getProtocol();
        Block bottom = Block.get(id, 0, player.level, 1, FLOOR, 0, 0);
        Block top = Block.get(id, 8, player.level, 1, FLOOR + 1, 0, 0);
        blocks.put("1:64:0", bottom);
        blocks.put("1:65:0", top);
        for (Block part : new Block[]{bottom, top}) {
            var bounds = player.getBlockView().forCollision(part).getBoundingBox();
            assertEquals(1.0, bounds.getMinX());
            assertEquals(1.1825, bounds.getMaxX(), 1e-7);
        }
    }

    @ParameterizedTest
    @CsvSource({"V1_13_0, 24, 414", "V1_14_0, 8, 413", "V1_14_0, 24, 414", "V1_16_0, 26, 3422"})
    void legacyDoorRuntimeIdKeepsTheUpperHalfAndHinge(GameVersion version, int data, int runtime) {
        assertEquals(runtime, GlobalBlockPalette.getOrCreateRuntimeId(version, WOODEN_DOOR_BLOCK, data));
    }

    @ParameterizedTest
    @CsvSource({"64, 24, 455", "65, 0, 463", "71, 8, 543", "71, 24, 559", "461, 0, 3205", "461, 16, 3221",
            "104, 39, 810", "105, 7, 819", "105, 47, 823"})
    void legacyPaletteKeepsExtendedDataSeparateFromBlockIds(int id, int data, int runtime) {
        GameVersion version = GameVersion.V1_12_0;
        assertEquals(runtime, GlobalBlockPalette.getOrCreateRuntimeId(version, id, data));
        assertEquals(id << Block.DATA_BITS | data, GlobalBlockPalette.getLegacyFullId(version, runtime));
        if (data < 16) {
            assertEquals(runtime, GlobalBlockPalette.getOrCreateRuntimeId(version, id << 4 | data));
        }
    }

    @Test
    void borderKeepsItsFullTopEvenThoughItExtendsWall() {
        TestPlayer player = standingAt(Block.get(BORDER_BLOCK), GameVersion.V1_26_70);
        var lip = new SimpleAxisAlignedBB(1.97, FLOOR + 1.49, 0.4, 2.55, FLOOR + 1.51, 0.6);
        assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, lip));
        assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, player, lip.getOffsetBoundingBox(0, 0.1, 0)));
        player = standingAt(Block.get(STONE_WALL), GameVersion.V1_26_70);
        assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, player, lip));
    }
}
