package cn.nukkit.block;

import cn.nukkit.block.properties.enums.DripstoneThickness;
import cn.nukkit.blockentity.BlockEntityPistonArm;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemFlintSteel;
import cn.nukkit.level.Level;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BlockCollisionShapeTest {

    @BeforeAll
    static void initializeBlocks() {
        Block.init();
    }

    @ParameterizedTest
    @CsvSource({"0, WEST, NORTH", "1, NORTH, EAST", "2, EAST, SOUTH", "3, SOUTH, WEST"})
    void bothDoorHalvesFollowTheLowerOpenBitAndUpperHinge(int direction, BlockFace closed, BlockFace openLeft) {
        Level level = mock(Level.class);
        BlockDoor lower = new BlockDoorSpruce(direction);
        BlockDoor upper = new BlockDoorSpruce(BlockDoor.DOOR_TOP_BIT);
        lower.level = level;
        upper.level = level;
        upper.setComponents(0, 1, 0);
        when(level.getBlock(0, 0, 0, 0)).thenReturn(lower);
        when(level.getBlock(0, 1, 0, 0)).thenReturn(upper);

        for (BlockDoor half : List.of(lower, upper)) {
            lower.setDamage(direction);
            upper.setDamage(BlockDoor.DOOR_TOP_BIT);
            assertDoorPanel(half, closed);
            lower.setDamage(direction | BlockDoor.DOOR_OPEN_BIT);
            assertDoorPanel(half, openLeft);
            upper.setDamage(BlockDoor.DOOR_TOP_BIT | BlockDoor.DOOR_HINGE_BIT);
            assertDoorPanel(half, openLeft.getOpposite());
            lower.setDamage(direction);
            assertDoorPanel(half, closed);
        }
    }

    @ParameterizedTest
    @CsvSource({"0, WEST", "1, EAST", "2, NORTH", "3, SOUTH"})
    void openTrapdoorLiesAgainstItsSupportForEitherHalf(int direction, BlockFace side) {
        int open = direction | BlockTrapdoor.TRAPDOOR_OPEN_BIT;
        assertDoorPanel(new BlockTrapdoor(open), side);
        assertDoorPanel(new BlockTrapdoor(open | BlockTrapdoor.TRAPDOOR_TOP_BIT), side);
    }

    private static void assertDoorPanel(Block block, BlockFace expected) {
        AxisAlignedBB box = block.getCollisionBoundingBox();
        for (BlockFace face : BlockFace.Plane.HORIZONTAL) {
            assertEquals(face == expected, box.isVectorInside(0.5 + face.getXOffset() * 0.4,
                    block.y + 0.5, 0.5 + face.getZOffset() * 0.4), face::name);
        }
    }

    @ParameterizedTest
    @CsvSource({"0, SOUTH", "1, WEST", "2, NORTH", "3, EAST"})
    void cocoaGrowsAwayFromItsSupportingLog(int direction, BlockFace support) {
        BlockCocoa cocoa = new BlockCocoa(direction);
        for (int age = 0; age <= 2; age++) {
            cocoa.setDamage(direction | (age << 2));
            assertEquals(support, cocoa.getBlockFace());
            AxisAlignedBB box = cocoa.getBoundingBox();
            assertTrue(box.isVectorInside(0.5 + support.getXOffset() * 0.4, 0.5, 0.5 + support.getZOffset() * 0.4));
            assertFalse(box.isVectorInside(0.5 - support.getXOffset() * 0.4, 0.5, 0.5 - support.getZOffset() * 0.4));
            assertEquals((7 - age * 2) / 16d, box.getMinY());
            assertEquals((4 + age * 2) / 16d, box.getMaxX() - box.getMinX());
            assertEquals((4 + age * 2) / 16d, box.getMaxZ() - box.getMinZ());
        }
    }

    @Test
    void enchantingTableIsTwelvePixelsHigh() {
        Block table = Block.get(BlockID.ENCHANTING_TABLE);
        table.setComponents(10d, 20d, 30d);

        assertEquals(20.75d, table.getCollisionBoundingBox().getMaxY(), 1e-12);
    }

    @Test
    void grassPathIsFifteenPixelsHigh() {
        Block path = Block.get(BlockID.GRASS_PATH);
        path.setComponents(10d, 20d, 30d);

        assertEquals(20d + 15d / 16d, path.getBoundingBox().getMaxY(), 1e-12);
    }

    @Test
    void farmlandIsFifteenPixelsHigh() {
        Block farmland = Block.get(BlockID.FARMLAND);
        farmland.setComponents(10d, 20d, 30d);

        assertEquals(20d + 15d / 16d, farmland.getBoundingBox().getMaxY(), 1e-12);
    }

    @Test
    void soulSandIsFourteenPixelsHigh() {
        Block soulSand = Block.get(BlockID.SOUL_SAND);
        soulSand.setComponents(10d, 20d, 30d);

        assertEquals(20d + 14d / 16d, soulSand.getBoundingBox().getMaxY(), 1e-12);
    }

    @Test
    void mudIsFourteenPixelsHigh() {
        Block mud = Block.get(BlockID.MUD);
        mud.setComponents(10d, 20d, 30d);

        assertInstanceOf(BlockMud.class, mud);
        assertEquals(20d + 14d / 16d, mud.getBoundingBox().getMaxY(), 1e-12);
        assertEquals(20d + 14d / 16d, mud.getCollisionBoundingBox().getMaxY(), 1e-12);
        assertEquals(20d, mud.getBoundingBox().getMinY(), 1e-12);
    }

    @Test
    void loneGlassPaneStaysACentrePost() {
        Block pane = Block.get(BlockID.GLASS_PANE);
        pane.setComponents(0d, 0d, 0d);

        assertEquals(7d / 16d, pane.getBoundingBox().getMinX(), 1e-12);
        assertEquals(9d / 16d, pane.getBoundingBox().getMaxX(), 1e-12);
        assertEquals(7d / 16d, pane.getBoundingBox().getMinZ(), 1e-12);
        assertEquals(9d / 16d, pane.getBoundingBox().getMaxZ(), 1e-12);
    }

    @Test
    void stonecuttersKeepTheirOwnHeights() {
        // BDS：旧切石机（245）满格，新切石机（452）9px 高 / old stonecutter is a full cube, stonecutter_block is 9px
        Block legacy = Block.get(BlockID.STONECUTTER);
        legacy.setComponents(10d, 20d, 30d);
        assertEquals(21d, legacy.getBoundingBox().getMaxY(), 1e-12);

        Block modern = Block.get(BlockID.STONECUTTER_BLOCK);
        modern.setComponents(10d, 20d, 30d);
        assertEquals(20d + 9d / 16d, modern.getBoundingBox().getMaxY(), 1e-12);
    }

    @Test
    void hopperMatchesTheBedrockShape() {
        Block hopper = Block.get(BlockID.HOPPER_BLOCK);
        hopper.setComponents(0d, 0d, 0d);
        // 法兰以下的四角为空 / the corners below the flange are open
        AxisAlignedBB cornerUnderFlange = new SimpleAxisAlignedBB(0.01d, 0.01d, 0.01d, 0.2d, 0.6d, 0.2d);
        // 法兰（y10-11px 满幅）/ the flange spans the full footprint
        AxisAlignedBB flange = new SimpleAxisAlignedBB(0.3d, 0.63d, 0.3d, 0.7d, 0.7d, 0.7d);
        // 漏斗体（内缩 4-12px）/ the inset funnel body
        AxisAlignedBB funnel = new SimpleAxisAlignedBB(0.4d, 0.3d, 0.4d, 0.6d, 0.6d, 0.6d);
        // 法兰之上的 2px 壁 / the 2px wall above the flange
        AxisAlignedBB wall = new SimpleAxisAlignedBB(0.01d, 0.7d, 0.4d, 0.1d, 0.9d, 0.6d);
        // 朝下时的底部出料管 / the bottom spout tube when facing down
        AxisAlignedBB spout = new SimpleAxisAlignedBB(0.4d, 0.01d, 0.4d, 0.6d, 0.2d, 0.6d);

        assertFalse(hopper.collidesWithBB(cornerUnderFlange));
        assertTrue(hopper.collidesWithBB(flange));
        assertTrue(hopper.collidesWithBB(funnel));
        assertTrue(hopper.collidesWithBB(wall));
        assertTrue(hopper.collidesWithBB(spout));

        List<AxisAlignedBB> boxes = new ArrayList<>();
        hopper.addCollisionBoxesToList(new SimpleAxisAlignedBB(0d, 0d, 0d, 1d, 1d, 1d), boxes);
        assertEquals(7, boxes.size());
    }

    @Test
    void sidewaysHopperMovesItsSpout() {
        Block north = Block.get(BlockID.HOPPER_BLOCK, 2);
        north.setComponents(0d, 0d, 0d);
        AxisAlignedBB sideSpout = new SimpleAxisAlignedBB(0.4d, 0.3d, 0.01d, 0.6d, 0.45d, 0.2d);
        AxisAlignedBB bottomTube = new SimpleAxisAlignedBB(0.4d, 0.01d, 0.4d, 0.6d, 0.2d, 0.6d);

        assertTrue(north.collidesWithBB(sideSpout));
        assertFalse(north.collidesWithBB(bottomTube));
    }

    @Test
    void snowLayerGrowsTwoPixelsPerLayer() {
        for (int layers = 0; layers < 8; layers++) {
            Block snow = Block.get(BlockID.SNOW_LAYER, layers);
            snow.setComponents(0d, 0d, 0d);

            assertEquals(layers / 8d, snow.getMaxY(), 1e-12);
        }
    }

    @Test
    void cauldronHasAFreeCavityAndSolidBottomAndRim() {
        Block cauldron = Block.get(BlockID.CAULDRON_BLOCK, 6);
        cauldron.setComponents(0d, 0d, 0d);
        AxisAlignedBB cavity = new SimpleAxisAlignedBB(0.2d, 5d / 16d + 0.001d, 0.2d,
                0.8d, 0.95d, 0.8d);
        AxisAlignedBB bottom = new SimpleAxisAlignedBB(0.2d, 0.1d, 0.2d, 0.8d, 0.2d, 0.8d);
        AxisAlignedBB rim = new SimpleAxisAlignedBB(0.01d, 0.7d, 0.2d, 0.1d, 0.9d, 0.8d);

        assertFalse(cauldron.collidesWithBB(cavity, true));
        assertTrue(cauldron.collidesWithBB(bottom, true));
        assertTrue(cauldron.collidesWithBB(rim, true));

        List<AxisAlignedBB> boxes = new ArrayList<>();
        cauldron.addCollisionBoxesToList(cavity, boxes);
        assertTrue(boxes.isEmpty());
        cauldron.addCollisionBoxesToList(bottom, boxes);
        assertEquals(1, boxes.size());
    }

    @ParameterizedTest
    @CsvSource({"0, 2", "1, 3", "2, 5", "3, 7", "4, 9", "5, 11", "6, 13", "7, 15", "8, 15"})
    void composterKeepsItsWallsAndRaisesOnlyTheFloor(int fill, int pixels) {
        BlockComposter composter = new BlockComposter(fill);
        composter.setComponents(1, 64, -3);
        double floor = 64 + pixels / 16d;
        AxisAlignedBB inside = new SimpleAxisAlignedBB(1.2, floor, -2.8, 1.8, 65.5, -2.2);
        assertFalse(composter.collidesWithBB(inside));
        assertFalse(composter.collidesWithBB(inside, true));
        assertTrue(composter.collidesWithBB(inside.getOffsetBoundingBox(0, -0.01, 0)));
        for (BlockFace face : BlockFace.Plane.HORIZONTAL) {
            assertTrue(composter.collidesWithBB(inside.getOffsetBoundingBox(
                    face.getXOffset() * 0.1, 0, face.getZOffset() * 0.1)));
        }
        List<AxisAlignedBB> parts = new ArrayList<>();
        composter.addCollisionBoxesToList(inside, parts);
        assertTrue(parts.isEmpty());
        composter.addCollisionBoxesToList(inside.getOffsetBoundingBox(0, -0.01, 0), parts);
        assertEquals(1, parts.size());
        assertEquals(floor, parts.get(0).getMaxY());
    }

    @ParameterizedTest
    @CsvSource({"0, DOWN", "1, UP", "2, SOUTH", "3, NORTH", "4, EAST", "5, WEST"})
    void pistonPlateOnlyCoversTheFrontOfTheArm(int meta, BlockFace front) {
        BlockPistonHead head = new BlockPistonHead(meta);
        AxisAlignedBB center = new SimpleAxisAlignedBB(0.45, 0.45, 0.45, 0.55, 0.55, 0.55);
        assertTrue(head.collidesWithBB(center));
        assertFalse(head.collidesWithBB(center.getOffsetBoundingBox(0.2, 0.2, 0.2)));
        AxisAlignedBB corner = new SimpleAxisAlignedBB(0.29, 0.29, 0.29, 0.30, 0.30, 0.30);
        for (BlockFace face : BlockFace.values()) {
            double distance = face.getAxisDirection() == BlockFace.AxisDirection.POSITIVE ? 0.5 : 0.1;
            AxisAlignedBB sample = corner.getOffsetBoundingBox(face.getXOffset() * distance,
                    face.getYOffset() * distance, face.getZOffset() * distance);
            assertEquals(front == face, head.collidesWithBB(sample, true), face::name);
            List<AxisAlignedBB> parts = new ArrayList<>();
            head.addCollisionBoxesToList(sample, parts);
            assertEquals(front == face ? 1 : 0, parts.size());
        }
    }

    @Test
    void unusedPistonDirectionsMatchTheDownwardPaletteAlias() {
        for (int meta : new int[]{6, 7}) {
            assertEquals(BlockFace.DOWN, new BlockPiston(meta).getBlockFace());
            assertEquals(BlockFace.DOWN, new BlockPistonSticky(meta).getBlockFace());
            assertEquals(BlockFace.DOWN, new BlockPistonHead(meta).getBlockFace());
            assertEquals(BlockFace.DOWN, new BlockPistonHeadSticky(meta).getBlockFace());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void pistonHeadAcrossAChunkBoundaryNeedsAnExtendedOwner(boolean sticky) {
        BlockPistonHead head = sticky ? new BlockPistonHeadSticky(4) : new BlockPistonHead(4);
        head.setComponents(16, 64, -1);
        head.level = mock(Level.class);
        AxisAlignedBB box = new SimpleAxisAlignedBB(16.8, 64, -1, 17, 65, 0);
        assertFalse(head.collidesWithBB(box));
        BlockEntityPistonArm arm = mock(BlockEntityPistonArm.class);
        when(head.level.getBlockEntityIfLoaded(new Vector3(15, 64, -1))).thenReturn(arm);
        arm.state = 0;
        assertFalse(head.collidesWithBB(box));
        arm.state = 2;
        arm.progress = 1;
        assertTrue(head.collidesWithBB(box));
        List<AxisAlignedBB> parts = new ArrayList<>();
        head.addCollisionBoxesToList(box, parts);
        assertEquals(1, parts.size());
    }

    @Test
    void pistonPlateFollowsTheProgressOfItsBase() {
        BlockPistonHead head = new BlockPistonHead(0);
        head.level = mock(Level.class);
        BlockEntityPistonArm arm = mock(BlockEntityPistonArm.class);
        when(head.level.getBlockEntityIfLoaded(new Vector3(0, 1, 0))).thenReturn(arm);
        arm.state = 1;
        AxisAlignedBB corner = new SimpleAxisAlignedBB(0, 0, 0, 0.2, 0.25, 0.2);
        AxisAlignedBB base = new SimpleAxisAlignedBB(0, 1, 0, 1, 2, 1);
        assertFalse(head.collidesWithBB(new SimpleAxisAlignedBB(0, 0, 0, 1, 1, 1)));
        arm.progress = 0.5f;
        assertFalse(head.collidesWithBB(corner));
        assertTrue(head.collidesWithBB(corner.getOffsetBoundingBox(0, 0.5, 0)));
        assertFalse(head.collidesWithBB(base));
        arm.state = 2;
        arm.progress = 1;
        assertTrue(head.collidesWithBB(corner));
        assertFalse(head.collidesWithBB(corner.getOffsetBoundingBox(0, 0.5, 0)));
        assertTrue(head.collidesWithBB(new SimpleAxisAlignedBB(0.32, 0.8, 0.32, 0.34, 0.9, 0.34)));
        assertFalse(head.collidesWithBB(base));
        arm.state = 3;
        arm.progress = 0.125f;
        assertTrue(head.collidesWithBB(corner.getOffsetBoundingBox(0, 0.75, 0)));
        assertFalse(head.collidesWithBB(base));
    }

    @Test
    void standingOnAShriekerTriggersContactWithoutBlockingMovement() {
        BlockSculkShrieker shrieker = new BlockSculkShrieker();
        AxisAlignedBB player = new SimpleAxisAlignedBB(0.2, 0.5, 0.2, 0.8, 2.3, 0.8);
        assertFalse(shrieker.collidesWithBB(player));
        assertTrue(shrieker.collidesWithBB(player, true));
        assertTrue(shrieker.collidesWithBB(player.getOffsetBoundingBox(0, -0.01, 0)));
    }

    @Test
    void dripleafOnlySupportsPlayersAtTheLeafAndKeepsItsStepTrigger() {
        BlockDripleafBig leaf = new BlockDripleafBig(4);
        AxisAlignedBB below = new SimpleAxisAlignedBB(0.2, 0, 0.2, 0.8, 0.625, 0.8);
        AxisAlignedBB above = below.getOffsetBoundingBox(0, 0.9375, 0);
        assertFalse(leaf.collidesWithBB(below, true));
        assertTrue(leaf.collidesWithBB(above, true));
        for (int meta = 4; meta <= 6; meta++) {
            leaf.setDamage(meta);
            assertFalse(leaf.canPassThrough());
            assertEquals(0.6875, leaf.getBoundingBox().getMinY());
            assertEquals(meta == 6 ? 0.8125 : 0.9375, leaf.getBoundingBox().getMaxY());
        }
        assertTrue(new BlockDripleafBig(7).canPassThrough());
        assertTrue(new BlockDripleafBig(0).canPassThrough());
    }

    @Test
    void defaultCollisionBoxesPreserveVirtualShapePredicate() {
        Block stair = Block.get(BlockID.WOOD_STAIRS, 0);
        stair.setComponents(0d, 0d, 0d);
        AxisAlignedBB upperStep =
                new SimpleAxisAlignedBB(0.75d, 0.75d, 0.25d, 0.9d, 0.9d, 0.4d);

        assertFalse(stair.getCollisionBoundingBox().intersectsWith(upperStep));
        List<AxisAlignedBB> boxes = new ArrayList<>();
        stair.addCollisionBoxesToList(upperStep, boxes);
        assertEquals(1, boxes.size());
    }

    @ParameterizedTest
    @CsvSource({"0, 0.75, 0.25", "1, 0.25, 0.75", "2, 0.75, 0.75", "3, 0.25, 0.25"})
    void stairTurnsUseTheCorrectQuarterOfTheStep(int facing, double leftX, double leftZ) {
        AxisAlignedBB left = new SimpleAxisAlignedBB(leftX - 0.1, 0.6, leftZ - 0.1, leftX + 0.1, 0.9, leftZ + 0.1);
        AxisAlignedBB opposite = left.getOffsetBoundingBox(1 - 2 * leftX, 0, 1 - 2 * leftZ);
        BlockStairs stair = new BlockStairsWood(facing);
        assertTrue(stair.collidesWithBB(left));
        assertFalse(stair.collidesWithBB(opposite));
        stair.setDamage(facing | (BlockStairs.CORNER_OUTER_LEFT << BlockStairs.CORNER_SHIFT));
        assertTrue(stair.collidesWithBB(left));
        stair.setDamage(facing | (BlockStairs.CORNER_OUTER_RIGHT << BlockStairs.CORNER_SHIFT));
        assertFalse(stair.collidesWithBB(left));
        stair.setDamage(facing | (BlockStairs.CORNER_INNER_LEFT << BlockStairs.CORNER_SHIFT));
        assertFalse(stair.collidesWithBB(opposite));
        stair.setDamage(facing | (BlockStairs.CORNER_INNER_RIGHT << BlockStairs.CORNER_SHIFT));
        assertTrue(stair.collidesWithBB(opposite));
        List<AxisAlignedBB> boxes = new ArrayList<>();
        stair.addCollisionBoxesToList(opposite, boxes);
        assertEquals(1, boxes.size());
    }

    /**
     * Collision boxes must match the client (minecraft-data bedrock/1.26.30
     * blockCollisionShapes.json). A server-only full cube lifts, blocks or holds players
     * where the client sees air.
     */
    @Nested
    class VanillaShapes {

        private static final double EPS = 1.0E-6;
        // Bedrock column (10, -3) selects X/Z steps 7 and 3 out of 0..15.
        private static final double DRIPSTONE_X = 10.5 - 1 / 120d;
        private static final double DRIPSTONE_Z = -2.5 - 9 / 120d;

        private static void assertBox(AxisAlignedBB box, double minX, double minY, double minZ,
                                      double maxX, double maxY, double maxZ) {
            assertEquals(minX, box.getMinX(), EPS);
            assertEquals(minY, box.getMinY(), EPS);
            assertEquals(minZ, box.getMinZ(), EPS);
            assertEquals(maxX, box.getMaxX(), EPS);
            assertEquals(maxY, box.getMaxY(), EPS);
            assertEquals(maxZ, box.getMaxZ(), EPS);
        }

        private static BlockPointedDripstone dripstone(DripstoneThickness thickness, boolean hanging) {
            BlockPointedDripstone block = new BlockPointedDripstone();
            block.setThickness(thickness);
            block.setHanging(hanging);
            block.setComponents(10, 40, -3);
            return block;
        }

        @Test
        void grindstoneExtendsAlongItsWallAttachmentOnly() {
            assertBox(new BlockGrindstone().getBoundingBox(), 0.125, 0, 0.125, 0.875, 1, 0.875);
            assertBox(new BlockGrindstone(4).getBoundingBox(), 0.125, 0, 0.125, 0.875, 1, 0.875);
            assertBox(new BlockGrindstone(8).getBoundingBox(), 0.125, 0.125, 0, 0.875, 0.875, 1);
            assertBox(new BlockGrindstone(9).getBoundingBox(), 0, 0.125, 0.125, 1, 0.875, 0.875);
        }

        @Test
        void endRodFollowsItsPlacementAxis() {
            for (int i = 0; i < 2; i++) {
                assertBox(new BlockEndRod(i).getBoundingBox(), 0.375, 0, 0.375, 0.625, 1, 0.625);
                assertBox(new BlockEndRod(i + 2).getBoundingBox(), 0.375, 0.375, 0, 0.625, 0.625, 1);
                assertBox(new BlockEndRod(i + 4).getBoundingBox(), 0, 0.375, 0.375, 1, 0.625, 0.625);
            }
        }

        @ParameterizedTest
        @ValueSource(ints = {6, 7})
        void invisibleLightAliasesHaveNoEndRodCollision(int data) {
            BlockEndRod rod = new BlockEndRod(data);
            assertTrue(rod.canPassThrough());
            assertNull(rod.getBoundingBox());
            assertNull(rod.getCollisionBoundingBox());
        }

        @Test
        void smallBlocksRetainTheirSolidCenters() {
            assertBox(new BlockChorusPlant().getBoundingBox(), 0.125, 0.125, 0.125, 0.875, 0.875, 0.875);
            assertBox(new BlockConduit().getBoundingBox(), 0.25, 0, 0.25, 0.75, 0.5, 0.75);
            assertBox(new BlockDriedGhast(15).getBoundingBox(), 0.1875, 0, 0.1875, 0.8125, 0.625, 0.8125);
            assertBox(new BlockCopperGolemStatue(3).getBoundingBox(), 0.1875, 0, 0.1875, 0.8125, 0.875, 0.8125);
            assertBox(new BlockCake(6).getBoundingBox(), 0.8125, 0, 0.0625, 0.9375, 0.5, 0.9375);
        }

        static IntStream candleCakeIds() {
            return IntStream.rangeClosed(BlockID.CANDLE_CAKE, BlockID.BLACK_CANDLE_CAKE);
        }

        static IntStream candleIds() {
            return IntStream.rangeClosed(BlockID.CANDLE, BlockID.BLACK_CANDLE);
        }

        @ParameterizedTest
        @MethodSource("candleIds")
        void candleCountSetsTheFootprintIndependentlyOfTheFlame(int id) {
            for (int lit : new int[]{0, BlockCandle.LIT_BIT}) {
                assertBox(Block.get(id, lit).getBoundingBox(), 0.4375, 0, 0.4375, 0.5625, 0.375, 0.5625);
                assertBox(Block.get(id, lit | 1).getBoundingBox(), 0.3125, 0, 0.4375, 0.6875, 0.375, 0.625);
                assertBox(Block.get(id, lit | 2).getBoundingBox(), 0.3125, 0, 0.375, 0.625, 0.375, 0.6875);
                assertBox(Block.get(id, lit | 3).getBoundingBox(), 0.3125, 0, 0.3125, 0.6875, 0.375, 0.625);
            }
        }

        @ParameterizedTest
        @ValueSource(ints = {BlockID.LANTERN, BlockID.SOUL_LANTERN, BlockID.COPPER_LANTERN,
                BlockID.WAXED_OXIDIZED_COPPER_LANTERN})
        void hangingLanternsHaveClearanceBelowTheBase(int id) {
            assertBox(Block.get(id, 0).getBoundingBox(), 0.3125, 0, 0.3125, 0.6875, 0.5, 0.6875);
            assertBox(Block.get(id, 1).getBoundingBox(), 0.3125, 0.125, 0.3125, 0.6875, 0.625, 0.6875);
        }

        @ParameterizedTest
        @CsvSource({"584, 7, 10", "585, 5, 10", "586, 4, 10", "587, 3, 8"})
        void amethystGrowsFromItsSupportingFaceInWorldCoordinates(int id, int height, int width) {
            for (BlockFace face : BlockFace.values()) {
                Block crystal = Block.get(id, face.getIndex());
                crystal.setComponents(-17, 73, 31);
                AxisAlignedBB box = crystal.getBoundingBox();
                Vector3 center = crystal.add(0.5, 0.5, 0.5).subtract(face.getUnitVector().multiply(0.5 - height / 32d));
                double dx = (face.getXOffset() == 0 ? width : height) / 32d;
                double dy = (face.getYOffset() == 0 ? width : height) / 32d;
                double dz = (face.getZOffset() == 0 ? width : height) / 32d;
                assertBox(box, center.x - dx, center.y - dy, center.z - dz, center.x + dx, center.y + dy, center.z + dz);
            }
        }

        @ParameterizedTest
        @MethodSource("candleCakeIds")
        void lightingAndExtinguishingACandleLeavesTheCakeIntact(int id) {
            BlockCandleCake cake = assertInstanceOf(BlockCandleCake.class, Block.get(id));
            cake.level = mock(Level.class);
            AxisAlignedBB westEdge = new SimpleAxisAlignedBB(0.0625, 0, 0.25, 0.1875, 0.5, 0.75);
            assertFalse(cake.isLit());
            assertTrue(cake.collidesWithBB(westEdge));

            assertTrue(cake.onActivate(new ItemFlintSteel(), null));
            assertTrue(cake.isLit());
            assertBox(cake.getCollisionBoundingBox(), 0.0625, 0, 0.0625, 0.9375, 0.5, 0.9375);
            assertTrue(cake.collidesWithBB(westEdge));
            assertFalse(cake.collidesWithBB(westEdge.getOffsetBoundingBox(-0.125, 0, 0)));

            assertTrue(cake.onActivate(Item.AIR_ITEM, null));
            assertFalse(cake.isLit());
            assertTrue(cake.collidesWithBB(westEdge));
        }

        @Test
        void iciclesStayCenteredAtEveryThicknessWhileSulfurSpikesFollowTheColumn() {
            double[] radii = {3 / 16d, 4 / 16d, 5 / 16d, 6 / 16d, 3 / 16d};
            for (int meta = 0; meta < 20; meta++) {
                Block icicle = new BlockIcicle(meta);
                icicle.setComponents(-1, 64, 2);
                double radius = radii[meta >> 2];
                double bottom = meta == 2 || meta == 3 ? 64.3125 : 64;
                double top = meta < 2 ? 64.6875 : 65;
                assertBox(icicle.getBoundingBox(), -0.5 - radius, bottom, 2.5 - radius,
                        -0.5 + radius, top, 2.5 + radius);
            }
            assertBox(new BlockSulfurSpike().getBoundingBox(), 0.220833, 0, 0.254167, 0.595833, 0.6875, 0.629167);
        }

        @Test
        void bambooSharesTheColumnOffsetAcrossHeightsAndThicknesses() {
            BlockBamboo stalk = new BlockBamboo();
            assertBox(stalk.getBoundingBox(), 0.316667, 0, 0.383333, 0.441667, 1, 0.508333);
            stalk.setComponents(-1, 64, -1);
            assertBox(stalk.getBoundingBox(), -0.583333, 64, -0.683333, -0.458333, 65, -0.558333);
            stalk.setDamage(1);
            stalk.setComponents(-1, 65, -1);
            assertBox(stalk.getBoundingBox(), -0.583333, 65, -0.683333, -0.395833, 66, -0.495833);
        }

        @Test
        void snifferEggMatchesBedrockShape() {
            BlockSnifferEgg egg = new BlockSnifferEgg();
            egg.setComponents(10, 40, -3);
            assertBox(egg.getBoundingBox(), 10 + 1 / 16d, 40, -3 + 2 / 16d, 10 + 15 / 16d, 41, -3 + 14 / 16d);
        }

        @Test
        void standingTipIsElevenSixteenthsHighAndSixWide() {
            assertBox(dripstone(DripstoneThickness.TIP, false).getBoundingBox(),
                    DRIPSTONE_X - 3 / 16d, 40, DRIPSTONE_Z - 3 / 16d,
                    DRIPSTONE_X + 3 / 16d, 40 + 11 / 16d, DRIPSTONE_Z + 3 / 16d);
        }

        @Test
        void hangingTipStartsFiveSixteenthsUp() {
            assertBox(dripstone(DripstoneThickness.TIP, true).getBoundingBox(),
                    DRIPSTONE_X - 3 / 16d, 40 + 5 / 16d, DRIPSTONE_Z - 3 / 16d,
                    DRIPSTONE_X + 3 / 16d, 41, DRIPSTONE_Z + 3 / 16d);
        }

        @Test
        void widthFollowsThicknessInBothDirections() {
            double[][] expected = {
                    // thickness ordinal -> half width in sixteenths
                    {DripstoneThickness.MERGE.ordinal(), 3},
                    {DripstoneThickness.FRUSTUM.ordinal(), 4},
                    {DripstoneThickness.MIDDLE.ordinal(), 5},
                    {DripstoneThickness.BASE.ordinal(), 6}};
            for (double[] row : expected) {
                DripstoneThickness thickness = DripstoneThickness.values()[(int) row[0]];
                double half = row[1] / 16d;
                for (boolean hanging : new boolean[]{false, true}) {
                    assertBox(dripstone(thickness, hanging).getBoundingBox(),
                            DRIPSTONE_X - half, 40, DRIPSTONE_Z - half,
                            DRIPSTONE_X + half, 41, DRIPSTONE_Z + half);
                }
            }
        }
    }

    @Nested
    class Shelf {

        private BlockShelf shelfFacing(BlockFace face) {
            BlockShelf shelf = new BlockShelfOak();
            shelf.setComponents(0d, 0d, 0d);
            shelf.setBlockFace(face);
            return shelf;
        }

        @Test
        void aShelfLeavesElevenPixelsOfTheBlockFree() {
            BlockShelf shelf = shelfFacing(BlockFace.SOUTH);
            AxisAlignedBB inFrontOfTheShelf =
                    new SimpleAxisAlignedBB(0.2d, 0d, 0.4d, 0.8d, 1.8d, 0.95d);

            assertFalse(shelf.collidesWithBB(inFrontOfTheShelf));

            List<AxisAlignedBB> boxes = new ArrayList<>();
            shelf.addCollisionBoxesToList(inFrontOfTheShelf, boxes);
            assertTrue(boxes.isEmpty());
        }

        @Test
        void aShelfStillStopsWhatTouchesItsBoards() {
            BlockShelf shelf = shelfFacing(BlockFace.SOUTH);
            AxisAlignedBB lowerBoard = new SimpleAxisAlignedBB(0.2d, 0.05d, 0.05d, 0.8d, 0.2d, 0.25d);
            AxisAlignedBB topBoard = new SimpleAxisAlignedBB(0.2d, 0.8d, 0.2d, 0.8d, 0.95d, 0.3d);
            AxisAlignedBB nicheBetweenTheBoards =
                    new SimpleAxisAlignedBB(0.2d, 0.4d, 0.25d, 0.8d, 0.6d, 0.3d);

            assertTrue(shelf.collidesWithBB(lowerBoard));
            assertTrue(shelf.collidesWithBB(topBoard));
            assertFalse(shelf.collidesWithBB(nicheBetweenTheBoards));

            List<AxisAlignedBB> boxes = new ArrayList<>();
            shelf.addCollisionBoxesToList(lowerBoard, boxes);
            assertEquals(1, boxes.size());
        }

        @Test
        void everyFacingKeepsTheShelfAgainstItsOwnWall() {
            assertEquals(0.3125d, shelfFacing(BlockFace.SOUTH).getBoundingBox().getMaxZ(), 1e-12);
            assertEquals(0.6875d, shelfFacing(BlockFace.NORTH).getBoundingBox().getMinZ(), 1e-12);
            assertEquals(0.3125d, shelfFacing(BlockFace.EAST).getBoundingBox().getMaxX(), 1e-12);
            assertEquals(0.6875d, shelfFacing(BlockFace.WEST).getBoundingBox().getMinX(), 1e-12);
        }
    }

    /** The inner quarter of a fence, wall or pane corner is free, the arms are not. */
    @Nested
    class CrossShapes {

        /** A block whose stretched box is fixed, as if its neighbours connected to it. */
        private static <T extends Block> T at(T block) {
            block.setComponents(10d, 64d, 20d);
            return block;
        }

        private static final class Fence extends BlockFence {
            private final AxisAlignedBB box;
            Fence(AxisAlignedBB box) { this.box = box; }
            @Override protected AxisAlignedBB recalculateBoundingBox() { return box; }
        }

        private static final class Wall extends BlockWall {
            private final AxisAlignedBB box;
            Wall(AxisAlignedBB box) { this.box = box; }
            @Override protected AxisAlignedBB recalculateBoundingBox() { return box; }
        }

        private static final class Pane extends BlockGlassPane {
            private final AxisAlignedBB box;
            Pane(AxisAlignedBB box) { this.box = box; }
            @Override protected AxisAlignedBB recalculateBoundingBox() { return box; }
        }

        private static AxisAlignedBB cell(double minX, double minZ, double maxX, double maxZ, double height) {
            return new SimpleAxisAlignedBB(10 + minX, 64, 20 + minZ, 10 + maxX, 64 + height, 20 + maxZ);
        }

        /** A thin probe standing on the ground in the given point of the cell. */
        private static AxisAlignedBB probe(double x, double z) {
            return new SimpleAxisAlignedBB(10 + x - 0.02, 64.1, 20 + z - 0.02, 10 + x + 0.02, 65, 20 + z + 0.02);
        }

        @ParameterizedTest
        @ValueSource(ints = {BlockID.GLASS_PANE, BlockID.STAINED_GLASS_PANE, BlockID.IRON_BARS, BlockID.COPPER_BARS})
        void paneAndBarArmsOnlyExtendTowardConnectedNeighbours(int id) {
            Block pane = at(Block.get(id));
            pane.level = mock(Level.class);
            for (int mask = 0; mask < 16; mask++) {
                for (BlockFace face : BlockFace.Plane.HORIZONTAL) {
                    boolean connected = (mask & 1 << face.getHorizontalIndex()) != 0;
                    int x = 10 + face.getXOffset();
                    int z = 20 + face.getZOffset();
                    Block adjacent = Block.get(connected ? BlockID.STONE : BlockID.AIR, 0, pane.level, x, 64, z);
                    when(pane.level.getBlock(x, 64, z, 0)).thenReturn(adjacent);
                }
                for (BlockFace face : BlockFace.Plane.HORIZONTAL) {
                    boolean connected = (mask & 1 << face.getHorizontalIndex()) != 0;
                    int dx = face.getXOffset();
                    int dz = face.getZOffset();
                    assertEquals(connected, pane.collidesWithBB(probe(0.5 + dx * 0.4, 0.5 + dz * 0.4)));
                    if (connected && Integer.bitCount(mask) == 1) {
                        assertFalse(pane.collidesWithBB(probe(0.5 - dx * 0.04, 0.5 - dz * 0.04)));
                    }
                }
            }
        }

        @Test
        void fenceCornerLeavesTheInnerQuarterFree() {
            // Connected to the west and to the south: the core box is 0..0.625 x 0.375..1.
            Block fence = at(new Fence(cell(0, 0.375, 0.625, 1, 1.5)));
            assertFalse(fence.collidesWithBB(probe(0.2, 0.8)), "inner quarter of the corner");
            assertFalse(fence.collidesWithBB(probe(0.2, 0.8), true), "inner quarter of the corner");
            assertTrue(fence.collidesWithBB(probe(0.5, 0.5)), "post");
            assertTrue(fence.collidesWithBB(probe(0.1, 0.5)), "west arm");
            assertTrue(fence.collidesWithBB(probe(0.5, 0.9)), "south arm");

            List<AxisAlignedBB> boxes = new ArrayList<>();
            fence.addCollisionBoxesToList(new SimpleAxisAlignedBB(9, 63, 19, 12, 67, 22), boxes);
            assertEquals(2, boxes.size(), "an L is two arms, the post lies inside them");
            for (AxisAlignedBB box : boxes) {
                assertEquals(65.5, box.getMaxY(), 1e-12, "a fence stays a block and a half high");
            }
        }

        @Test
        void outlineOfTheFenceStaysTheStretchedBox() {
            Block fence = at(new Fence(cell(0, 0.375, 0.625, 1, 1.5)));
            assertTrue(fence.collidesWithBB(probe(0.2, 0.8), false));
        }

        @Test
        void straightFenceAndLonePostAreUnchanged() {
            AxisAlignedBB straight = cell(0, 0.375, 1, 0.625, 1.5);
            List<AxisAlignedBB> boxes = new ArrayList<>();
            at(new Fence(straight)).addCollisionBoxesToList(straight.grow(1, 1, 1), boxes);
            assertEquals(List.of(straight).toString(), boxes.toString());

            AxisAlignedBB post = cell(0.375, 0.375, 0.625, 0.625, 1.5);
            boxes.clear();
            at(new Fence(post)).addCollisionBoxesToList(post.grow(1, 1, 1), boxes);
            assertEquals(List.of(post).toString(), boxes.toString());
        }

        @Test
        void wallCornerHasAThickPostAndNarrowArms() {
            // Connected to the east and to the north: 0.25..1 x 0..0.75.
            Block wall = at(new Wall(cell(0.25, 0, 1, 0.75, 1.5)));
            assertFalse(wall.collidesWithBB(probe(0.9, 0.1)), "inner quarter");
            assertTrue(wall.collidesWithBB(probe(0.27, 0.5)), "post edge");
            assertFalse(wall.collidesWithBB(probe(0.9, 0.29)), "beside the east arm");
            assertTrue(wall.collidesWithBB(probe(0.9, 0.5)), "east arm");
            assertTrue(wall.collidesWithBB(probe(0.5, 0.05)), "north arm");
        }

        @Test
        void straightWallWithoutPostKeepsItsNarrowBox() {
            AxisAlignedBB straight = cell(0.3125, 0, 0.6875, 1, 1.5);
            List<AxisAlignedBB> boxes = new ArrayList<>();
            at(new Wall(straight)).addCollisionBoxesToList(straight.grow(1, 1, 1), boxes);
            assertEquals(List.of(straight).toString(), boxes.toString());
        }

        @Test
        void paneCrossLeavesAllFourQuartersFree() {
            Block pane = at(new Pane(cell(0, 0, 1, 1, 1)));
            assertFalse(pane.collidesWithBB(probe(0.2, 0.2)));
            assertFalse(pane.collidesWithBB(probe(0.8, 0.2)));
            assertFalse(pane.collidesWithBB(probe(0.2, 0.8)));
            assertFalse(pane.collidesWithBB(probe(0.8, 0.8)));
            assertTrue(pane.collidesWithBB(probe(0.5, 0.1)));
            assertTrue(pane.collidesWithBB(probe(0.9, 0.5)));
        }
    }
}
