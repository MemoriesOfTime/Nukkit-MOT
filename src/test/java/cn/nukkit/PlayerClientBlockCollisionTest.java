package cn.nukkit;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockFence;
import cn.nukkit.block.BlockStairs;
import cn.nukkit.block.BlockThin;
import cn.nukkit.blockentity.BlockEntityCauldron;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.anvil.ChunkSection;
import cn.nukkit.level.format.leveldb.BlockStateMapping;
import cn.nukkit.level.format.leveldb.LevelDBConstants;
import cn.nukkit.level.format.leveldb.structure.BlockStateSnapshot;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.*;
import cn.nukkit.network.protocol.types.BlockChangeEntry;
import cn.nukkit.network.protocol.types.SubChunkRequestResult;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.CollisionHelper;
import cn.nukkit.utils.Hash;
import org.cloudburstmc.nbt.NbtMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.Map;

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
    @EnumSource(value = GameVersion.class, names = {"V1_26_60", "V1_26_70"})
    void hangingIcicleHasClearanceWestOfTheCenteredTip(GameVersion version) {
        var blocks = ground(1);
        Block tip = Block.get(ICICLE, 3);
        tip.setComponents(0, FLOOR, 0);
        blocks.put("0:64:0", tip);
        var player = player(blocks);
        player.gameVersion = version;
        player.protocol = version.getProtocol();
        var west = new SimpleAxisAlignedBB(-0.30, FLOOR + 0.4, 0.20, 0.28, FLOOR + 2.2, 0.78);
        assertFalse(player.level.hasCollision(player, west, false));
        assertTrue(player.level.hasCollision(player, west.getOffsetBoundingBox(0.05, 0, 0), false));
    }

    @ParameterizedTest
    @CsvSource({"V1_21_111, 1", "V1_21_120, 0.875", "V1_21_124_NETEASE, 0.875", "V1_26_70, 0.875"})
    void statueHeightFollowsTheClientEvenWithASharedPalette(GameVersion version, double height) {
        var player = standingAt(Block.get(WAXED_OXIDIZED_COPPER_GOLEM_STATUE, 3), version);
        Block statue = player.level.getBlock(1, FLOOR, 0, 0);
        var box = player.getBlockView().forCollision(statue).getBoundingBox();
        assertEquals(FLOOR + height, box.getMaxY());
        assertEquals(height == 1 ? 1 : 1.1875, box.getMinX());
        assertEquals(FLOOR + 0.875, statue.getBoundingBox().getMaxY());
        var feet = new SimpleAxisAlignedBB(1.2, FLOOR + 0.99, 0.2, 1.8, FLOOR + 1.01, 0.8);
        assertEquals(height == 1, CollisionHelper.hasExposedBlockSupport(player.level, player, feet));
    }

    @ParameterizedTest
    @CsvSource({"V1_17_40, 0.2, 0.2", "V1_18_0, 0.2, 0.2", "V1_18_10, 0.4375, 0.3125", "V1_26_70, 0.4375, 0.3125"})
    void candleCountOnlyChangesTheBoundsOnNewerClients(GameVersion version, double single, double four) {
        var player = standingAt(Block.get(CANDLE), version);
        Block candle = player.level.getBlock(1, FLOOR, 0, 0);
        assertEquals(1 + single, player.getBlockView().forCollision(candle).getBoundingBox().getMinX(), 1e-6);
        Block lit = Block.get(RED_CANDLE, 7, player.level, 0, FLOOR, 0, 0);
        var box = player.getBlockView().forCollision(lit).getBoundingBox();
        assertEquals(four, box.getMinZ(), 1e-6);
        assertEquals(1 - four, box.getMaxX(), 1e-6);
        assertEquals(FLOOR + 0.375, box.getMaxY());
    }

    @Test
    void legacyBoundsFollowTheSentBlockWhenItReplacesAPlaceholder() {
        var player = standingAt(Block.get(COPPER_GOLEM_STATUE), GameVersion.V1_18_0);
        player.usedChunks.put(Level.chunkHash(0, 0), true);
        Block statue = player.level.getBlock(1, FLOOR, 0, 0);
        var view = player.getBlockView();
        assertEquals(INFO_UPDATE, view.forCollision(statue).getId());
        var update = new UpdateBlockPacket();
        update.x = 1;
        update.y = FLOOR;
        update.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(player.gameVersion, CANDLE, 0);
        view.onPacketSent(update);
        Block visible = view.forCollision(statue);
        assertEquals(CANDLE, visible.getId());
        assertEquals(1.2, visible.getBoundingBox().getMinX(), 1e-6);
        assertEquals(1.1875, statue.getBoundingBox().getMinX());
    }

    @ParameterizedTest
    @CsvSource({"V1_19_20, true", "V1_21_50_NETEASE, true", "V1_21_70, true",
            "V1_21_80, false", "V1_21_93_NETEASE, false", "V1_21_130_NETEASE, false", "V1_26_70, false"})
    void columnOffsetsFollowTheClientAtTheOriginAndNegativeCoordinates(GameVersion version, boolean legacy) {
        var player = standingAt(Block.get(AIR), version);
        var view = player.getBlockView();
        Block bamboo = Block.get(BAMBOO, 0, player.level, 0, FLOOR, 0, 0);
        Block tip = Block.get(POINTED_DRIPSTONE, 0, player.level, 0, FLOOR, 0, 0);
        var stalk = view.forCollision(bamboo).getBoundingBox();
        var spike = view.forCollision(tip).getBoundingBox();
        assertEquals(legacy ? 0.0625 : 0.316667, stalk.getMinX(), 1e-6);
        assertEquals(legacy ? 0.0625 : 0.383333, stalk.getMinZ(), 1e-6);
        assertEquals(legacy ? 0.1875 : 0.220833, spike.getMinX(), 1e-6);
        assertEquals(legacy ? 0.1875 : 0.254167, spike.getMinZ(), 1e-6);
        assertEquals(0.316667, bamboo.getBoundingBox().getMinX(), 1e-6);
        assertEquals(0.220833, tip.getBoundingBox().getMinX(), 1e-6);
        if (!legacy) return;

        Block thick = Block.get(BAMBOO, 1, player.level, -1, FLOOR + 1, -1, 0);
        var wide = view.forCollision(thick).getBoundingBox();
        assertEquals(-0.3125, wide.getMinX(), 1e-6);
        assertEquals(-0.625, wide.getMaxZ(), 1e-6);
        tip.setComponents(-1, FLOOR, -1);
        var shifted = view.forCollision(tip).getBoundingBox();
        assertEquals(-0.8125, shifted.getMinX(), 1e-6);
        assertEquals(-0.7375, shifted.getMinZ(), 1e-6);
    }

    @ParameterizedTest
    @EnumSource(value = GameVersion.class, names = {"V1_21_80", "V1_21_93_NETEASE", "V1_21_110_26",
            "V1_21_124_NETEASE", "V1_21_130_28", "V1_21_130", "V1_21_130_NETEASE", "V1_26_20_26",
            "V1_26_20", "V1_26_40", "V1_26_44", "V1_26_50_27", "V1_26_50"})
    void columnOffsetsWrapOnlyTheXProductAtNegativeCoordinates(GameVersion version) {
        var player = standingAt(Block.get(AIR), version);
        Block bamboo = Block.get(BAMBOO, 1, player.level, -687, FLOOR, -42, 0);
        var stalk = player.getBlockView().forCollision(bamboo).getBoundingBox();
        assertEquals(-686.650024, stalk.getMinX(), 0.0001);
        assertEquals(-41.549999, stalk.getMinZ(), 0.0001);
        assertEquals(-686.55, bamboo.getBoundingBox().getMinX(), 1e-6);

        Block tip = Block.get(POINTED_DRIPSTONE, 0, player.level, -687, FLOOR, -42, 0);
        var spike = player.getBlockView().forCollision(tip).getBoundingBox();
        assertEquals(-686.762512, spike.getMinX(), 0.0001);
        assertEquals(-41.712502, spike.getMinZ(), 0.0001);
        assertEquals(-686.7125, tip.getBoundingBox().getMinX(), 1e-6);
    }

    @Test
    void sulfurPlaceholderOnlyGetsAnOffsetAfterSendingDripstone() {
        var player = standingAt(Block.get(AIR), GameVersion.V1_26_20);
        Block spike = Block.get(SULFUR_SPIKE, 0, player.level, 765, FLOOR, 8, 0);
        player.usedChunks.put(Level.chunkHash(spike.getChunkX(), spike.getChunkZ()), true);
        var view = player.getBlockView();
        Block placeholder = view.forCollision(spike);
        assertEquals(INFO_UPDATE, placeholder.getId());
        assertEquals(765, placeholder.getBoundingBox().getMinX());
        assertEquals(766, placeholder.getBoundingBox().getMaxX());

        var update = new UpdateBlockPacket();
        update.x = 765;
        update.y = FLOOR;
        update.z = 8;
        update.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(player.gameVersion, POINTED_DRIPSTONE, 0);
        view.onPacketSent(update);
        Block tip = view.forCollision(spike);
        assertEquals(POINTED_DRIPSTONE, tip.getId());
        assertEquals(765.420833, tip.getBoundingBox().getMinX(), 1e-6);
    }

    @ParameterizedTest
    @CsvSource({"V1_26_30, 765.420833, 8.404167", "V1_26_50, 765.420833, 8.404167",
            "V1_26_60, 765.1875, 8.420833", "V1_26_70, 765.1875, 8.420833"})
    void sulfurAndDripstoneTipsShareTheColumnOffset(GameVersion version, double minX, double minZ) {
        var player = standingAt(Block.get(AIR), version);
        for (int id : new int[]{SULFUR_SPIKE, POINTED_DRIPSTONE}) {
            Block tip = Block.get(id, 0, player.level, 765, FLOOR, 8, 0);
            var box = player.getBlockView().forCollision(tip).getBoundingBox();
            assertEquals(minX, box.getMinX(), 1e-6);
            assertEquals(minZ, box.getMinZ(), 1e-6);
            assertEquals(765.1875, tip.getBoundingBox().getMinX(), 1e-6);
        }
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
        player.usedChunks.put(Level.chunkHash(0, 0), true);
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
        var update = new UpdateBlockPacket();
        update.x = x;
        update.y = y;
        update.z = z;
        update.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(player.gameVersion, AIR, 0);
        view.onPacketSent(update);
        assertFalse(view.forCollision(plant).collidesWithBB(tip));
        view.clear();
        player.gameVersion = GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
        assertFalse(view.forCollision(plant).collidesWithBB(tip));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void standingOnPlaceholderPastFlightTimeoutNeedsNoCorrection(boolean hashed) {
        boolean original = GlobalBlockPalette.useHashedBlockNetworkIds();
        try {
            GlobalBlockPalette.setUseHashedBlockNetworkIds(hashed);
            TestPlayer player = standingAt(Block.get(POPLAR_TRAPDOOR, 10), GameVersion.V1_21_130_NETEASE);
            Mockito.when(player.getServer().getDifficulty()).thenReturn(2);
            Mockito.when(player.level.getGameRules()).thenReturn(GameRules.getDefault());
            player.lastUpdate = TICK[0];
            player.speed = new Vector3();
            player.onGround = true;
            player.place(1.975, FLOOR + 1, 0.5);
            for (int tick = 0; tick < 180; tick++) {
                player.input(1.975, FLOOR + 1, null);
                player.onUpdate(++TICK[0]);
                assertTrue(player.isOnGround(), "tick " + tick);
                assertEquals(0, player.getInAirTicks());
            }
            assertEquals(0, player.motionPackets);
            assertEquals(0, player.selfPositionPackets);
        } finally {
            GlobalBlockPalette.setUseHashedBlockNetworkIds(original);
        }
    }

    @Test
    void sameOpenTrapdoorIsSolidOnlyForTheClientReceivingAPlaceholder() {
        Block trapdoor = Block.get(POPLAR_TRAPDOOR, 10);
        TestPlayer player = standingAt(trapdoor, GameVersion.V1_21_130_NETEASE);
        var edge = new SimpleAxisAlignedBB(1.7, FLOOR + 0.9, 0.3, 2.2, FLOOR + 1.1, 0.7);
        assertTrue(player.level.hasCollision(player, edge, false));
        assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, edge));
        assertEquals(1, CollisionHelper.getCollisionCubes(player.level, player, edge, false, false).size());
        assertEquals(INFO_UPDATE, CollisionHelper.getCollisionBlocks(player.level, edge, player, true).get(0).getId());
        assertFalse(player.level.hasCollision(null, edge, false));
        player.place(1.975, FLOOR + 1, 0.5);
        assertTrue(player.move(0.002, 0, 0));
        assertTrue(player.isOnGround());
        player.gameVersion = GameVersion.V1_26_70;
        player.protocol = player.gameVersion.getProtocol();
        assertFalse(player.move(0, 0, 0));
        assertFalse(player.isOnGround());
        assertFalse(player.level.hasCollision(player, edge, false));
        assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, player, edge));
        assertTrue(CollisionHelper.getCollisionCubes(player.level, player, edge, false, false).isEmpty());
        assertTrue(CollisionHelper.getCollisionBlocks(player.level, edge, player, false).isEmpty());
        assertSame(trapdoor, player.level.getBlock(1, FLOOR, 0, 0));
        assertEquals(10, trapdoor.getDamage());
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
        player.usedChunks.put(Level.chunkHash(x >> 4, z >> 4), true);
        player.getBlockView().retainUntilSent(Block.get(AIR, 0, player.level, x, FLOOR, z), null);
        assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, player, feet));

        player.getBlockView().clear();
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

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void savedChorusConnectionsFollowTheChunkAndTheLastUpdate(boolean hashed) {
        var plant = savedState("chorus_plant", NbtMap.builder()
                .putBoolean("minecraft:connection_up", true).putBoolean("minecraft:connection_down", false)
                .putBoolean("minecraft:connection_north", true).putBoolean("minecraft:connection_south", false)
                .putBoolean("minecraft:connection_east", false).putBoolean("minecraft:connection_west", false).build());
        var player = viewingSnapshot(plant);
        var edge = new SimpleAxisAlignedBB(1.4, FLOOR + 0.98, 0.01, 1.6, FLOOR + 1.02, 0.08);
        var view = player.getBlockView();
        var update = new UpdateBlockPacket();
        update.x = 1;
        update.y = FLOOR;
        boolean original = GlobalBlockPalette.useHashedBlockNetworkIds();
        try {
            GlobalBlockPalette.setUseHashedBlockNetworkIds(hashed);
            for (GameVersion version : new GameVersion[]{GameVersion.V1_26_70, GameVersion.V1_26_60}) {
                player.gameVersion = version;
                player.protocol = version.getProtocol();
                assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, edge));
                assertFalse(player.level.hasCollision(player, edge.getOffsetBoundingBox(0, 0, 0.91), false));
                update.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(version, CHORUS_PLANT, 0);
                view.onPacketSent(update);
                assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, player, edge));
                assertTrue(view.hasOverrides());
                update.blockRuntimeId = hashed ? Hash.hashBlock(plant.toCompoundTag())
                        : GlobalBlockPalette.getPaletteByProtocol(version).getRuntimeId(plant.toCompoundTag());
                view.onPacketSent(update);
                assertFalse(view.hasOverrides());
                assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, edge));
            }
            player.gameVersion = GameVersion.V1_26_50;
            player.protocol = player.gameVersion.getProtocol();
            assertFalse(player.level.hasCollision(player, edge, false));
            assertEquals(0, plant.getLegacyData());
        } finally {
            GlobalBlockPalette.setUseHashedBlockNetworkIds(original);
        }
    }

    @Test
    void wallSignRailRetainsTheFacingLostByItsLegacyAlias() {
        var sign = savedState("cherry_hanging_sign", NbtMap.builder()
                .putBoolean("attached_bit", true).putBoolean("hanging", false)
                .putInt("facing_direction", 2).putInt("ground_sign_direction", 0).build());
        var player = viewingSnapshot(sign);
        var west = new SimpleAxisAlignedBB(1.01, FLOOR + 0.9, 0.4, 1.1, FLOOR + 1.05, 0.6);
        var north = new SimpleAxisAlignedBB(1.4, FLOOR + 0.9, 0.01, 1.6, FLOOR + 1.05, 0.1);
        assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, west));
        assertFalse(player.level.hasCollision(player, north, false));
        player.gameVersion = GameVersion.V1_26_60;
        player.protocol = player.gameVersion.getProtocol();
        assertFalse(player.level.hasCollision(player, west, false));
        assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, north));
    }

    @Test
    void unmappedSavedStatesAreSolidOnlyForClientsReceivingThePlaceholder() {
        var stem = savedState("melon_stem", NbtMap.builder().putInt("facing_direction", 1).putInt("growth", 0).build());
        var player = viewingSnapshot(stem);
        var center = new SimpleAxisAlignedBB(1.4, FLOOR + 0.4, 0.4, 1.6, FLOOR + 0.7, 0.6);
        assertEquals(INFO_UPDATE, stem.getLegacyId());
        assertFalse(player.level.hasCollision(player, center, false));
        assertTrue(player.level.hasCollision(null, center, false));
        player.gameVersion = GameVersion.V1_26_60;
        player.protocol = player.gameVersion.getProtocol();
        assertTrue(player.level.hasCollision(player, center, false));
        var pot = savedState("cauldron", NbtMap.builder()
                .putString("cauldron_liquid", "powder_snow").putInt("fill_level", 0).build());
        player = viewingSnapshot(pot);
        assertFalse(player.level.hasCollision(player, center, false));
        assertTrue(player.level.hasCollision(player, center.getOffsetBoundingBox(0.4, 0, 0), false));
        var base = new SimpleAxisAlignedBB(1.4, FLOOR + 0.3, 0.4, 1.6, FLOOR + 0.32, 0.6);
        assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, base));
    }

    @ParameterizedTest
    @EnumSource(GameVersion.class)
    void dyedCauldronRestoresTheVisibleRimAfterTheAirUpdate(GameVersion version) {
        Block cauldron = Block.get(CAULDRON_BLOCK, 4);
        TestPlayer player = Mockito.spy(standingAt(cauldron, version));
        player.usedChunks.put(Level.chunkHash(0, 0), true);
        Mockito.doReturn(player.chunk).when(player.level).getChunkIfLoaded(0, 0);
        Mockito.when(player.chunk.getBlockData(1, FLOOR, 0, 0)).thenReturn(4);
        Mockito.doCallRealMethod().when(player.chunk).getBlockRuntimeId(version, 1, FLOOR, 0, 0);
        Mockito.when(player.level.getChunkPlayers(0, 0)).thenReturn(Map.of(1, player));
        Mockito.doCallRealMethod().when(player.level).sendBlocks(Mockito.eq(player), Mockito.any(Vector3[].class),
                Mockito.eq(UpdateBlockPacket.FLAG_ALL_PRIORITY));
        BlockEntityCauldron entity = Mockito.mock(BlockEntityCauldron.class);
        entity.level = player.level;
        entity.x = 1;
        entity.y = FLOOR;
        entity.namedTag = new CompoundTag();
        Mockito.when(entity.getBlock()).thenReturn(cauldron);
        Mockito.doCallRealMethod().when(entity).setCustomColor(1, 2, 3);

        entity.setCustomColor(1, 2, 3);

        var updates = ArgumentCaptor.forClass(UpdateBlockPacket.class);
        Mockito.verify(player, Mockito.times(2)).dataPacket(updates.capture());
        var rim = new SimpleAxisAlignedBB(1.01, FLOOR + 0.98, 0.3, 1.08, FLOOR + 1.01, 0.7);
        for (UpdateBlockPacket packet : updates.getAllValues()) {
            assertEquals(UpdateBlockPacket.FLAG_ALL_PRIORITY, packet.flags);
            assertEquals(1, packet.x);
            assertEquals(FLOOR, packet.y);
            assertEquals(0, packet.z);
            boolean restored = packet == updates.getValue();
            if (version.getProtocol() < ProtocolInfo.v1_2_13) {
                assertEquals(restored ? CAULDRON_BLOCK : AIR, packet.blockId);
                assertEquals(restored ? 4 : 0, packet.blockData);
            } else {
                assertEquals(GlobalBlockPalette.getOrCreateRuntimeId(version, restored ? CAULDRON_BLOCK : AIR,
                        restored ? 4 : 0), packet.blockRuntimeId);
            }
            player.getBlockView().onPacketSent(packet);
            assertEquals(restored, CollisionHelper.hasExposedBlockSupport(player.level, player, rim));
        }
        Mockito.verify(entity).spawnToAll();
    }

    @Test
    void legacyUpdateMatchesChunkBytesAndThePlayersSurface() {
        GameVersion version = GameVersion.V1_2_10;
        ChunkSection section = new ChunkSection(FLOOR >> 4);
        section.setBlock(0, 0, 0, DRIED_GHAST, 0);
        byte[] column = section.getBytes(version);
        assertEquals(GRASS, column[0] & 0xff);

        TestPlayer player = standingAt(Block.get(AIR), version);
        player.usedChunks.put(Level.chunkHash(0, 0), true);
        UpdateBlockPacket packet = new UpdateBlockPacket();
        packet.gameVersion = version;
        packet.protocol = version.getProtocol();
        packet.x = 1;
        packet.y = FLOOR;
        packet.blockId = DRIED_GHAST;
        packet.encode();
        BinaryStream encoded = new BinaryStream(packet.getBuffer());
        assertEquals(UpdateBlockPacket.NETWORK_ID, encoded.getByte());
        assertEquals(0, encoded.getShort());
        assertEquals(new BlockVector3(1, FLOOR, 0), encoded.getBlockVector3());
        assertEquals(column[0] & 0xff, encoded.getUnsignedVarInt());
        assertEquals(column[4096] & 15, encoded.getUnsignedVarInt() & 15);
        player.getBlockView().onPacketSent(packet);
        Block visible = player.getBlockView().forCollision(player.level.getBlock(1, FLOOR, 0, 0));
        assertEquals(GRASS, visible.getId());
        var feet = new SimpleAxisAlignedBB(1.9, FLOOR + 0.98, 0.2, 2.5, FLOOR + 1.01, 0.8);
        assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, feet));
    }

    @Test
    void rawChunkBytesAndLegacyDefaultAliasesChooseTheSentShape() {
        var edge = new SimpleAxisAlignedBB(1.90, FLOOR + 0.9, 0.3, 1.98, FLOOR + 1.1, 0.7);
        TestPlayer player = standingAt(Block.get(DRIED_GHAST), GameVersion.V1_2_10);
        Block visible = CollisionHelper.getCollisionBlocks(player.level, edge, player, true).get(0);
        assertEquals(GRASS, visible.getId());
        player = standingAt(Block.get(COMPOSTER), GameVersion.V1_13_0);
        var bottom = new SimpleAxisAlignedBB(1.4, FLOOR + 0.1, 0.4, 1.6, FLOOR + 0.15, 0.6);
        assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, bottom));
        assertEquals(0, CollisionHelper.getCollisionBlocks(player.level, bottom, player, false).get(0).getDamage());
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

    @ParameterizedTest
    @CsvSource({"V1_2_13, 819", "V1_6_0, 840", "V1_11_0, 787", "V1_12_0, 819"})
    void extendedStemFacingsDoNotOverwriteTheNativeState(GameVersion version, int runtime) {
        assertEquals(runtime, GlobalBlockPalette.getOrCreateRuntimeId(version, MELON_STEM, 7));
        assertEquals(MELON_STEM << Block.DATA_BITS | 7, GlobalBlockPalette.getLegacyFullId(version, runtime));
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

    @Test
    void sharedProtocolNumberDoesNotMergeNetEaseAndStandardPalettes() {
        TestPlayer player = standingAt(Block.get(AZALEA), GameVersion.V1_20_50_NETEASE);
        Block block = player.level.getBlock(1, FLOOR, 0, 0);
        assertEquals(INFO_UPDATE, player.getBlockView().forCollision(block).getId());
        player.gameVersion = GameVersion.V1_20_50;
        assertEquals(player.protocol, player.gameVersion.getProtocol());
        assertEquals(AZALEA, player.getBlockView().forCollision(block).getId());
    }

    private static BlockChangeEntry changeAtFeet(int wireId) {
        return new BlockChangeEntry(new BlockVector3(1, FLOOR, 0), Integer.toUnsignedLong(wireId),
                UpdateBlockPacket.FLAG_ALL, 0, BlockChangeEntry.MessageType.NONE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void secondaryUpdatesChangeDragWithoutReplacingTheSurface(boolean netEase) {
        GameVersion version = netEase ? GameVersion.V1_21_130_NETEASE : GameVersion.V1_26_70;
        TestPlayer player = standingAt(Block.get(SEAGRASS), version);
        player.usedChunks.put(Level.chunkHash(0, 0), true);
        int air = GlobalBlockPalette.getOrCreateRuntimeId(version, AIR, 0);
        int water = GlobalBlockPalette.getOrCreateRuntimeId(version, STILL_WATER, 0);
        Mockito.doReturn(player.chunk).when(player.level).getChunkIfLoaded(0, 0);
        Mockito.when(player.chunk.getBlockRuntimeId(version, 1, FLOOR, 0, 1)).thenReturn(air);
        Block primary = player.level.getBlock(1, FLOOR, 0, 0);
        Block extra = Block.get(AIR, 0, player.level, 1, FLOOR, 0, 1);
        Mockito.when(player.level.getBlock(primary, 1, false)).thenReturn(extra);
        var view = player.getBlockView();
        var packet = new UpdateSubChunkBlocksPacket();
        packet.position = new BlockVector3(0, FLOOR, 0);
        packet.extraBlocks.add(changeAtFeet(water));
        player.forceDataPacket(packet, null);
        assertEquals(WATER, view.fluidAt(primary));
        assertEquals(SEAGRASS, view.forCollision(primary).getId());
        var update = new UpdateBlockPacket();
        update.dataLayer = 1;
        update.x = 1;
        update.y = FLOOR;
        update.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(version, LAVA, 0);
        view.onPacketSent(update);
        assertEquals(netEase ? WATER : LAVA, view.fluidAt(primary));
        packet.extraBlocks.add(changeAtFeet(GlobalBlockPalette.getOrCreateRuntimeId(version, STILL_LAVA, 0)));
        player.forceDataPacket(packet, null);
        assertEquals(netEase ? WATER : LAVA, view.fluidAt(primary));
        packet.extraBlocks.add(changeAtFeet(GlobalBlockPalette.getOrCreateRuntimeId(version, BUBBLE_COLUMN, 0)));
        player.forceDataPacket(packet, null);
        assertEquals(netEase ? AIR : WATER, view.fluidAt(primary));
        packet.extraBlocks.add(changeAtFeet(GlobalBlockPalette.getOrCreateRuntimeId(version, STONE, 0)));
        player.forceDataPacket(packet, null);
        assertEquals(AIR, view.fluidAt(primary));
        assertFalse(view.hasOverrides());
        var feet = new SimpleAxisAlignedBB(1.2, FLOOR + 0.95, 0.2, 1.8, FLOOR + 1.05, 0.8);
        assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, player, feet));

        view.retainUntilSent(Block.get(STILL_WATER, 0, player.level, 1, FLOOR, 0, 1), null);
        assertEquals(WATER, view.fluidAt(primary));
        view.onPacketSent(new LevelChunkPacket());
        assertEquals(AIR, view.fluidAt(primary));
        assertFalse(view.hasOverrides());
    }

    @Test
    void singleLayerColumnsIgnoreWaterlogging() {
        TestPlayer player = standingAt(Block.get(AIR), GameVersion.V1_2_13_11);
        Block primary = player.level.getBlock(1, FLOOR, 0, 0);
        Block water = Block.get(WATER, 0, player.level, 1, FLOOR, 0, 1);
        Mockito.when(player.level.getBlock(primary, 1, false)).thenReturn(water);
        player.usedChunks.put(Level.chunkHash(0, 0), true);
        var view = player.getBlockView();
        view.retainUntilSent(water, null);
        assertEquals(AIR, view.fluidAt(primary));
        assertFalse(view.hasOverrides());
        player.gameVersion = GameVersion.V1_4_0;
        player.protocol = player.gameVersion.getProtocol();
        assertEquals(WATER, view.fluidAt(primary));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void lastStandardEntryInBatchDefinesTheVisibleSurface(boolean hashed) {
        boolean original = GlobalBlockPalette.useHashedBlockNetworkIds();
        try {
            GlobalBlockPalette.setUseHashedBlockNetworkIds(hashed);
            GameVersion version = GameVersion.V1_26_70;
            TestPlayer player = standingAt(Block.get(AIR), version);
            player.usedChunks.put(Level.chunkHash(0, 0), true);
            int air = GlobalBlockPalette.getOrCreateRuntimeId(version, AIR, 0);
            var chunk = player.chunk;
            Mockito.doReturn(chunk).when(player.level).getChunkIfLoaded(0, 0);
            Mockito.doReturn(air).when(chunk).getBlockRuntimeId(version, 1, FLOOR, 0, 0);
            var packet = new UpdateSubChunkBlocksPacket();
            packet.position = new BlockVector3(0, FLOOR, 0);
            packet.standardBlocks.add(changeAtFeet(GlobalBlockPalette.getOrCreateRuntimeId(version, STONE, 0)));
            packet.standardBlocks.add(changeAtFeet(GlobalBlockPalette.getOrCreateRuntimeId(version, CANDLE_CAKE, 1)));
            packet.extraBlocks.add(changeAtFeet(air));
            player.forceDataPacket(packet, null);
            var top = new SimpleAxisAlignedBB(1.4, FLOOR + 0.49, 0.4, 1.6, FLOOR + 0.51, 0.6);
            assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, top));
            assertFalse(player.level.hasCollision(player, top.getOffsetBoundingBox(0, 0.2, 0), false));
            assertFalse(player.level.hasCollision(null, top, false));

            packet.standardBlocks.clear();
            packet.standardBlocks.add(changeAtFeet(air));
            player.getBlockView().onPacketSent(packet);
            assertFalse(player.getBlockView().hasOverrides());
            assertFalse(player.level.hasCollision(player, top, false));
        } finally {
            GlobalBlockPalette.setUseHashedBlockNetworkIds(original);
        }
    }

    @Test
    void aVanillaStateWithoutALegacyIdCanReplaceAir() {
        TestPlayer player = standingAt(Block.get(AIR), GameVersion.V1_26_70);
        player.usedChunks.put(Level.chunkHash(0, 0), true);
        var update = new UpdateBlockPacket();
        update.x = 1;
        update.y = FLOOR;
        var state = savedState("unknown", NbtMap.EMPTY);
        update.blockRuntimeId = GlobalBlockPalette.shouldUseHashedBlockNetworkIds(player.gameVersion)
                ? Hash.hashBlock(state.toCompoundTag()) : state.getRuntimeId();
        player.getBlockView().onPacketSent(update);
        var edge = new SimpleAxisAlignedBB(1.1, FLOOR + 0.98, 0.1, 1.3, FLOOR + 1.02, 0.3);
        assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, edge));
        assertFalse(player.level.hasCollision(null, edge, false));
    }

    @Test
    void aLilyPadSentOverAirSupportsOnlyItsViewerAtClientHeight() {
        TestPlayer player = standingAt(Block.get(AIR), GameVersion.V1_26_70);
        var update = new UpdateBlockPacket();
        update.x = 1;
        update.y = FLOOR;
        update.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(player.gameVersion, WATER_LILY, 0);
        var view = player.getBlockView();
        view.onPacketSent(update);
        assertFalse(view.hasOverrides());
        player.usedChunks.put(Level.chunkHash(0, 0), true);
        view.onPacketSent(update);
        var feet = new SimpleAxisAlignedBB(1.2, FLOOR, 0.2, 1.8, FLOOR + 0.1, 0.8);
        assertTrue(player.level.hasCollision(player, feet, false));
        assertFalse(player.level.hasCollision(null, feet, false));
        assertEquals(AIR, player.level.getBlock(1, FLOOR, 0, 0).getId());
        player.lastUpdate = TICK[0];
        player.speed = new Vector3();
        player.place(1.5, FLOOR + 3.0 / 32, 0.5);
        for (int tick = 0; tick < 60; tick++) {
            player.input(1.5, FLOOR + 3.0 / 32, null);
            player.onUpdate(++TICK[0]);
            assertTrue(player.isOnGround(), "tick " + tick);
        }
        assertEquals(0, player.motionPackets);
        assertEquals(0, player.selfPositionPackets);
        view.clear();
        assertFalse(player.level.hasCollision(player, feet, false));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void pendingReloadStillAcceptsUpdatesForAnAlreadySentColumn(boolean pull) {
        TestPlayer player = standingAt(Block.get(AIR), GameVersion.V1_26_70);
        long column = Level.chunkHash(0, 0);
        player.usedChunks.put(column, false);
        var view = player.getBlockView();
        var update = new UpdateBlockPacket();
        update.x = 1;
        update.y = FLOOR;
        update.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(player.gameVersion, CANDLE_CAKE, 1);
        view.onPacketSent(update);
        assertFalse(view.hasOverrides());

        player.usedChunks.put(column, true);
        player.subChunkRequestState.onColumnSent(column, 1, pull);
        player.onChunkChanged(player.chunk);
        assertEquals(Boolean.FALSE, player.usedChunks.get(column));
        Block cell = player.level.getBlock(1, FLOOR, 0, 0);
        view.retainUntilSent(Block.get(STONE, 0, cell, 0), null);
        assertEquals(STONE, view.forCollision(cell).getId());
        view.onPacketSent(update);
        assertEquals(CANDLE_CAKE, view.forCollision(cell).getId());
        view.onPacketSent(new LevelChunkPacket());
        assertFalse(view.hasOverrides());
    }

    @ParameterizedTest
    @EnumSource(value = SubChunkRequestResult.class, names = {"SUCCESS", "SUCCESS_ALL_AIR"})
    void unsolicitedSectionsCannotEraseTheSurfaceOfAFullColumn(SubChunkRequestResult result) {
        TestPlayer player = standingAt(Block.get(AIR), GameVersion.V1_26_70);
        long column = Level.chunkHash(0, 0);
        player.usedChunks.put(column, true);
        player.subChunkRequestState.onColumnSent(column, TICK[0], false);
        var update = new UpdateBlockPacket();
        update.x = 1;
        update.y = FLOOR;
        update.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(player.gameVersion, STONE, 0);
        player.forceDataPacket(update, null);
        var feet = new SimpleAxisAlignedBB(1.2, FLOOR + 0.99, 0.2, 1.8, FLOOR + 1.01, 0.8);
        assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, feet));

        var response = new SubChunkPacket();
        response.centerPosition = new BlockVector3(0, FLOOR >> 4, 0);
        var entry = new SubChunkPacket.SubChunkData();
        entry.offset = new BlockVector3(0, 0, 0);
        entry.result = result;
        response.subChunks.add(entry);
        player.getBlockView().onPacketSent(response);
        assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, feet));
        player.forceDataPacket(response, null);
        assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, feet));

        player.forceDataPacket(new LevelChunkPacket(), null);
        assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, player, feet));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void allAirReplyHidesChangesMadeAfterTheSectionSnapshot(boolean pendingChange) {
        var player = standingAt(Block.get(STONE), GameVersion.V1_26_70);
        var chunk = new LevelDBChunk(null, 0, 0);
        var section = new LevelDBChunkSection(FLOOR >> 4);
        section.getStorages()[0].set(1, FLOOR & 15, 0, BlockStateMapping.get().getState(STONE, 0));
        section.getStorages()[1].set(1, FLOOR & 15, 0, BlockStateMapping.get().getState(WATER, 0));
        chunk.setSection(FLOOR >> 4, section);
        chunk.setGenerated();
        Mockito.doReturn(chunk).when(player.level).getChunkIfLoaded(0, 0);
        player.chunk = chunk;
        player.usedChunks.put(Level.chunkHash(0, 0), true);
        Block stone = player.level.getBlock(1, FLOOR, 0, 0);
        Block water = Block.get(WATER, 0, stone, 1);
        Mockito.when(player.level.getBlock(stone, 1, false)).thenReturn(water);
        var view = player.getBlockView();
        if (pendingChange) view.retainUntilSent(Block.get(AIR, 0, stone), null);
        var response = new SubChunkPacket();
        response.centerPosition = new BlockVector3(0, FLOOR >> 4, 0);
        var entry = new SubChunkPacket.SubChunkData();
        entry.offset = new BlockVector3(0, 0, 0);
        entry.result = SubChunkRequestResult.SUCCESS_ALL_AIR;
        response.subChunks.add(entry);

        view.onSubChunkSent(response, 0, null);
        assertEquals(AIR, view.forCollision(stone).getId());
        assertEquals(AIR, view.fluidAt(view.forCollision(stone)));
        var feet = new SimpleAxisAlignedBB(1.2, FLOOR + 0.99, 0.2, 1.8, FLOOR + 1.01, 0.8);
        assertFalse(CollisionHelper.hasExposedBlockSupport(player.level, player, feet));
        assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, null, feet));

        var update = new UpdateBlockPacket();
        update.x = 1;
        update.y = FLOOR;
        update.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(player.gameVersion, STONE, 0);
        view.onPacketSent(update);
        assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, feet));
        assertEquals(AIR, view.fluidAt(stone));
        update.dataLayer = 1;
        update.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(player.gameVersion, WATER, 0);
        view.onPacketSent(update);
        assertEquals(WATER, view.fluidAt(stone));
        assertFalse(view.hasOverrides());
    }

    @Test
    void allAirReplyClearsAnEmptySectionWithoutReadingIndividualBlocks() {
        var player = standingAt(Block.get(AIR), GameVersion.V1_26_70);
        var chunk = Mockito.spy(new LevelDBChunk(null, 0, 0));
        chunk.setGenerated();
        Mockito.doReturn(chunk).when(player.level).getChunkIfLoaded(0, 0);
        player.usedChunks.put(Level.chunkHash(0, 0), true);
        var view = player.getBlockView();
        view.retainUntilSent(Block.get(STONE, 0, player.level, 1, FLOOR, 0, 0), null);
        assertTrue(view.hasOverrides());
        var response = new SubChunkPacket();
        response.centerPosition = new BlockVector3(0, FLOOR >> 4, 0);
        var entry = new SubChunkPacket.SubChunkData();
        entry.offset = new BlockVector3(0, 0, 0);
        entry.result = SubChunkRequestResult.SUCCESS_ALL_AIR;
        response.subChunks.add(entry);

        view.onSubChunkSent(response, 0, null);
        assertFalse(view.hasOverrides());
        Mockito.verify(chunk, Mockito.never()).getBlockId(Mockito.anyInt(), Mockito.anyInt(), Mockito.anyInt(), Mockito.anyInt());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void onlyASuccessfulResendDiscardsTheReplacedSection(boolean relative) {
        TestPlayer player = standingAt(Block.get(STONE), relative ? GameVersion.V1_26_70 : GameVersion.V1_18_0);
        var view = player.getBlockView();
        var update = new UpdateBlockPacket();
        update.x = -17;
        update.y = -1;
        update.z = -4;
        update.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(player.gameVersion, STONE, 0);
        player.usedChunks.put(Level.chunkHash(-2, -1), true);
        view.onPacketSent(update);
        update.y = 0;
        view.onPacketSent(update);
        Block lower = Block.get(AIR, 0, player.level, -17, -1, -4, 0);
        Block upper = Block.get(AIR, 0, player.level, -17, 0, -4, 0);
        assertEquals(STONE, view.forCollision(lower).getId());
        assertEquals(STONE, view.forCollision(upper).getId());
        var packet = new SubChunkPacket();
        packet.protocol = player.protocol;
        packet.centerPosition = new BlockVector3(-1, 1, -2);
        var entry = new SubChunkPacket.SubChunkData();
        packet.subChunks.add(entry);
        entry.position = new BlockVector3(-2, -1, -1);
        entry.offset = new BlockVector3(-1, -2, 1);
        entry.result = SubChunkRequestResult.CHUNK_NOT_FOUND;
        view.onSubChunkSent(packet, 0, null);
        assertEquals(STONE, view.forCollision(lower).getId());
        entry.result = SubChunkRequestResult.SUCCESS_ALL_AIR;
        packet.dimension = 1;
        view.onSubChunkSent(packet, 0, null);
        assertEquals(STONE, view.forCollision(lower).getId());
        packet.dimension = 0;
        view.onSubChunkSent(packet, 0, null);
        assertEquals(AIR, view.forCollision(lower).getId());
        assertEquals(STONE, view.forCollision(upper).getId());
        entry.position.y++;
        entry.offset.y++;
        entry.result = SubChunkRequestResult.SUCCESS;
        view.onSubChunkSent(packet, 0, null);
        assertFalse(view.hasOverrides());
    }

    @Test
    void climbingRequiresAVisibleLadderAndOnlyFullColumnsReplaceIt() {
        TestPlayer player = standingAt(Block.get(AIR), GameVersion.V1_26_70);
        player.place(1.5, FLOOR, 0.5);
        player.usedChunks.put(Level.chunkHash(0, 0), true);
        var update = new UpdateBlockPacket();
        update.x = 1;
        update.y = FLOOR;
        update.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(player.gameVersion, LADDER, 2);
        assertFalse(player.isOnLadder());
        player.forceDataPacket(update, null);
        assertTrue(player.isOnLadder());
        var column = new LevelChunkPacket();
        column.requestSubChunks = true;
        player.getBlockView().onPacketSent(column);
        assertTrue(player.isOnLadder());
        column.requestSubChunks = false;
        player.getBlockView().onPacketSent(column);
        assertFalse(player.isOnLadder());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void perPlayerUpdateEndsWhenTheRealStateOrColumnIsResent(boolean hashed) {
        boolean original = GlobalBlockPalette.useHashedBlockNetworkIds();
        try {
            GlobalBlockPalette.setUseHashedBlockNetworkIds(hashed);
            TestPlayer player = standingAt(Block.get(CANDLE_CAKE, 1),
                    hashed ? GameVersion.V1_21_130_NETEASE : GameVersion.V1_21_124_NETEASE);
            var edge = new SimpleAxisAlignedBB(1.10, FLOOR + 0.9, 0.2, 1.25, FLOOR + 1.1, 0.4);
            var view = player.getBlockView();
            var update = new UpdateBlockPacket();
            update.x = 1;
            update.y = FLOOR;
            long column = Level.chunkHash(0, 0);
            player.usedChunks.put(column, true);
            Mockito.doReturn(player.chunk).when(player.level).getChunkIfLoaded(0, 0);
            int cake = GlobalBlockPalette.getOrCreateRuntimeId(player.gameVersion, CANDLE_CAKE, 1);
            Mockito.when(player.chunk.getBlockRuntimeId(player.gameVersion, 1, FLOOR, 0, 0)).thenReturn(cake);
            update.blockRuntimeId = GlobalBlockPalette.getOrCreateRuntimeId(player.gameVersion, INFO_UPDATE, 0);
            update.dataLayer = 1;
            view.onPacketSent(update);
            assertFalse(player.level.hasCollision(player, edge, false));
            update.dataLayer = 0;
            view.onPacketSent(update);
            assertTrue(player.level.hasCollision(player, edge, false));
            assertFalse(player.level.hasCollision(null, edge, false));
            assertEquals(CANDLE_CAKE, player.level.getBlock(1, FLOOR, 0, 0).getId());
            view.forgetColumn(column);
            assertFalse(player.level.hasCollision(player, edge, false));
            view.onPacketSent(update);
            assertTrue(CollisionHelper.hasExposedBlockSupport(player.level, player, edge));
            player.place(1.1, FLOOR + 1, 0.3);
            assertFalse(player.move(0, 0, 0));
            assertTrue(player.isOnGround());
            update.blockRuntimeId = cake;
            view.onPacketSent(update);
            assertFalse(player.level.hasCollision(player, edge, false));
            assertFalse(view.hasOverrides());
            assertTrue(player.move(0.002, 0, 0));
            assertFalse(player.isOnGround());
        } finally {
            GlobalBlockPalette.setUseHashedBlockNetworkIds(original);
        }
    }
}
