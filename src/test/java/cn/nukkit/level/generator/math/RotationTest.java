package cn.nukkit.level.generator.math;

import cn.nukkit.block.BlockID;
import cn.nukkit.block.BlockStairs;
import cn.nukkit.level.generator.structure.StructureRotation;
import cn.nukkit.math.BlockFace;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 旧版 meta 的旋转/镜像：新增方块变种必须与同族最早 ID 完全一致。
 * <p>
 * Legacy meta rotation and mirroring: newer block variants must behave exactly like the oldest id
 * of the same family.
 */
class RotationTest {

    private static final int[] DOORS = {
            BlockID.WOODEN_DOOR_BLOCK, BlockID.IRON_DOOR_BLOCK, BlockID.SPRUCE_DOOR_BLOCK,
            BlockID.BIRCH_DOOR_BLOCK, BlockID.JUNGLE_DOOR_BLOCK, BlockID.ACACIA_DOOR_BLOCK,
            BlockID.DARK_OAK_DOOR_BLOCK, BlockID.CRIMSON_DOOR_BLOCK, BlockID.WARPED_DOOR_BLOCK,
            BlockID.MANGROVE_DOOR_BLOCK, BlockID.BAMBOO_DOOR, BlockID.CHERRY_DOOR_BLOCK,
            BlockID.PALE_OAK_DOOR, BlockID.POPLAR_DOOR, BlockID.COPPER_DOOR,
            BlockID.WAXED_OXIDIZED_COPPER_DOOR};

    private static final int[] FENCE_GATES = {
            BlockID.FENCE_GATE, BlockID.CRIMSON_FENCE_GATE, BlockID.WARPED_FENCE_GATE,
            BlockID.MANGROVE_FENCE_GATE, BlockID.BAMBOO_FENCE_GATE, BlockID.CHERRY_FENCE_GATE,
            BlockID.PALE_OAK_FENCE_GATE, BlockID.POPLAR_FENCE_GATE};

    private static final int[] BUTTONS = {
            BlockID.STONE_BUTTON, BlockID.ACACIA_BUTTON, BlockID.BIRCH_BUTTON,
            BlockID.DARK_OAK_BUTTON, BlockID.JUNGLE_BUTTON, BlockID.SPRUCE_BUTTON,
            BlockID.CRIMSON_BUTTON, BlockID.WARPED_BUTTON, BlockID.MANGROVE_BUTTON,
            BlockID.BAMBOO_BUTTON, BlockID.CHERRY_BUTTON, BlockID.PALE_OAK_BUTTON,
            BlockID.POPLAR_BUTTON, BlockID.POLISHED_BLACKSTONE_BUTTON};

    private static final int[] TRAPDOORS = {
            BlockID.TRAPDOOR, BlockID.IRON_TRAPDOOR, BlockID.ACACIA_TRAPDOOR,
            BlockID.BIRCH_TRAPDOOR, BlockID.DARK_OAK_TRAPDOOR, BlockID.JUNGLE_TRAPDOOR,
            BlockID.SPRUCE_TRAPDOOR, BlockID.CRIMSON_TRAPDOOR, BlockID.WARPED_TRAPDOOR,
            BlockID.MANGROVE_TRAPDOOR, BlockID.BAMBOO_TRAPDOOR, BlockID.CHERRY_TRAPDOOR,
            BlockID.PALE_OAK_TRAPDOOR, BlockID.POPLAR_TRAPDOOR, BlockID.COPPER_TRAPDOOR,
            BlockID.WAXED_OXIDIZED_COPPER_TRAPDOOR};

    private static final int[] STANDING_SIGNS = {
            BlockID.SIGN_POST, BlockID.SPRUCE_STANDING_SIGN, BlockID.BIRCH_STANDING_SIGN,
            BlockID.JUNGLE_STANDING_SIGN, BlockID.ACACIA_STANDING_SIGN,
            BlockID.DARKOAK_STANDING_SIGN, BlockID.CRIMSON_STANDING_SIGN,
            BlockID.WARPED_STANDING_SIGN, BlockID.MANGROVE_STANDING_SIGN,
            BlockID.BAMBOO_STANDING_SIGN, BlockID.CHERRY_STANDING_SIGN,
            BlockID.PALE_OAK_STANDING_SIGN, BlockID.POPLAR_STANDING_SIGN};

    private static final int[] WALL_SIGNS = {
            BlockID.WALL_SIGN, BlockID.SPRUCE_WALL_SIGN, BlockID.BIRCH_WALL_SIGN,
            BlockID.JUNGLE_WALL_SIGN, BlockID.ACACIA_WALL_SIGN, BlockID.DARKOAK_WALL_SIGN,
            BlockID.CRIMSON_WALL_SIGN, BlockID.WARPED_WALL_SIGN, BlockID.MANGROVE_WALL_SIGN,
            BlockID.BAMBOO_WALL_SIGN, BlockID.CHERRY_WALL_SIGN, BlockID.PALE_OAK_WALL_SIGN,
            BlockID.POPLAR_WALL_SIGN};

    private static final int[] WALLS = {
            BlockID.STONE_WALL, BlockID.BORDER_BLOCK, BlockID.BLACKSTONE_WALL,
            BlockID.POLISHED_BLACKSTONE_BRICK_WALL, BlockID.POLISHED_BLACKSTONE_WALL,
            BlockID.COBBLED_DEEPSLATE_WALL, BlockID.POLISHED_DEEPSLATE_WALL,
            BlockID.DEEPSLATE_TILE_WALL, BlockID.DEEPSLATE_BRICK_WALL, BlockID.MUD_BRICK_WALL,
            BlockID.TUFF_WALL, BlockID.POLISHED_TUFF_WALL, BlockID.TUFF_BRICK_WALL,
            BlockID.RESIN_BRICK_WALL, BlockID.SULFUR_WALL, BlockID.POLISHED_SULFUR_WALL,
            BlockID.SULFUR_BRICK_WALL, BlockID.CINNABAR_WALL, BlockID.POLISHED_CINNABAR_WALL,
            BlockID.CINNABAR_BRICK_WALL, BlockID.PACKED_ICE_BRICK_WALL, BlockID.SNOW_BRICK_WALL,
            BlockID.CALCITE_WALL, BlockID.POLISHED_CALCITE_WALL,
            BlockID.POLISHED_CALCITE_BRICK_WALL};

    private static final int[] FENCES = {
            BlockID.FENCE, BlockID.NETHER_BRICK_FENCE, BlockID.MANGROVE_FENCE,
            BlockID.BAMBOO_FENCE, BlockID.CHERRY_FENCE, BlockID.PALE_OAK_FENCE,
            BlockID.POPLAR_FENCE, BlockID.CRIMSON_FENCE, BlockID.WARPED_FENCE};

    private static final int[] THIN = {
            BlockID.IRON_BARS, BlockID.GLASS_PANE, BlockID.STAINED_GLASS_PANE,
            BlockID.HARD_GLASS_PANE, BlockID.HARD_STAINED_GLASS_PANE,
            BlockID.COPPER_BARS, BlockID.EXPOSED_COPPER_BARS, BlockID.WEATHERED_COPPER_BARS,
            BlockID.OXIDIZED_COPPER_BARS, BlockID.WAXED_COPPER_BARS,
            BlockID.WAXED_EXPOSED_COPPER_BARS, BlockID.WAXED_WEATHERED_COPPER_BARS,
            BlockID.WAXED_OXIDIZED_COPPER_BARS};

    /**
     * 门的旧映射保持不变：低 2 位 +1，上半格原样。
     * <p>
     * The legacy door mapping is unchanged: low two bits +1, top halves keep their meta.
     */
    @Test
    void keepsLegacyDoorMappingAndAppliesItToEveryVariant() {
        assertEquals(1, Rotation.clockwise90(BlockID.WOODEN_DOOR_BLOCK, 0));
        assertEquals(0, Rotation.clockwise90(BlockID.WOODEN_DOOR_BLOCK, 3));
        assertEquals(3, Rotation.counterclockwise90(BlockID.WOODEN_DOOR_BLOCK, 0));
        assertEquals(2, Rotation.clockwise180(BlockID.WOODEN_DOOR_BLOCK, 0));
        assertEquals(0x8 | 2, Rotation.clockwise90(BlockID.WOODEN_DOOR_BLOCK, 0x8 | 2),
                "door top halves keep their meta");

        for (int id : DOORS) {
            for (int meta = 0; meta < 16; meta++) {
                assertEquals(Rotation.clockwise90(BlockID.WOODEN_DOOR_BLOCK, meta),
                        Rotation.clockwise90(id, meta), "clockwise90 " + id + "/" + meta);
                assertEquals(Rotation.counterclockwise90(BlockID.WOODEN_DOOR_BLOCK, meta),
                        Rotation.counterclockwise90(id, meta), "counterclockwise90 " + id + "/" + meta);
                assertEquals(Rotation.clockwise180(BlockID.WOODEN_DOOR_BLOCK, meta),
                        Rotation.clockwise180(id, meta), "clockwise180 " + id + "/" + meta);
                assertEquals(Rotation.mirrorX(BlockID.WOODEN_DOOR_BLOCK, meta),
                        Rotation.mirrorX(id, meta), "mirrorX " + id + "/" + meta);
                assertEquals(Rotation.mirrorZ(BlockID.WOODEN_DOOR_BLOCK, meta),
                        Rotation.mirrorZ(id, meta), "mirrorZ " + id + "/" + meta);
            }
        }
    }

    /**
     * 栅栏门：低 2 位按 +1/+2/+3 循环，其余位保留。
     * <p>
     * Fence gates cycle the low two bits by +1/+2/+3 and keep the other bits.
     */
    @Test
    void keepsLegacyFenceGateMappingAndAppliesItToEveryVariant() {
        assertEquals(1, Rotation.clockwise90(BlockID.FENCE_GATE, 0));
        assertEquals(0, Rotation.clockwise90(BlockID.FENCE_GATE, 3));
        assertEquals(2, Rotation.clockwise180(BlockID.FENCE_GATE, 0));
        assertEquals(3, Rotation.counterclockwise90(BlockID.FENCE_GATE, 0));

        for (int id : FENCE_GATES) {
            for (int meta = 0; meta < 16; meta++) {
                assertEquals(Rotation.clockwise90(BlockID.FENCE_GATE, meta),
                        Rotation.clockwise90(id, meta), "clockwise90 " + id + "/" + meta);
                assertEquals(Rotation.counterclockwise90(BlockID.FENCE_GATE, meta),
                        Rotation.counterclockwise90(id, meta), "counterclockwise90 " + id + "/" + meta);
                assertEquals(Rotation.clockwise180(BlockID.FENCE_GATE, meta),
                        Rotation.clockwise180(id, meta), "clockwise180 " + id + "/" + meta);
                assertEquals(Rotation.mirrorX(BlockID.FENCE_GATE, meta),
                        Rotation.mirrorX(id, meta), "mirrorX " + id + "/" + meta);
                assertEquals(Rotation.mirrorZ(BlockID.FENCE_GATE, meta),
                        Rotation.mirrorZ(id, meta), "mirrorZ " + id + "/" + meta);
            }
        }
    }

    /**
     * 按钮：2..5 朝向旋转，0x8 按下位保留。
     * <p>
     * Buttons rotate the 2..5 facing and keep the 0x8 pressed bit.
     */
    @Test
    void keepsLegacyButtonMappingAndAppliesItToEveryVariant() {
        assertEquals(5, Rotation.clockwise90(BlockID.STONE_BUTTON, 2));
        assertEquals(5 | 0x8, Rotation.clockwise90(BlockID.STONE_BUTTON, 2 | 0x8));
        assertEquals(4, Rotation.counterclockwise90(BlockID.STONE_BUTTON, 2));
        assertEquals(3, Rotation.clockwise180(BlockID.STONE_BUTTON, 2));
        assertEquals(0, Rotation.clockwise90(BlockID.STONE_BUTTON, 0), "vertical buttons keep their meta");

        for (int id : BUTTONS) {
            for (int meta = 0; meta < 16; meta++) {
                assertEquals(Rotation.clockwise90(BlockID.STONE_BUTTON, meta),
                        Rotation.clockwise90(id, meta), "clockwise90 " + id + "/" + meta);
                assertEquals(Rotation.counterclockwise90(BlockID.STONE_BUTTON, meta),
                        Rotation.counterclockwise90(id, meta), "counterclockwise90 " + id + "/" + meta);
                assertEquals(Rotation.clockwise180(BlockID.STONE_BUTTON, meta),
                        Rotation.clockwise180(id, meta), "clockwise180 " + id + "/" + meta);
                assertEquals(Rotation.mirrorX(BlockID.STONE_BUTTON, meta),
                        Rotation.mirrorX(id, meta), "mirrorX " + id + "/" + meta);
                assertEquals(Rotation.mirrorZ(BlockID.STONE_BUTTON, meta),
                        Rotation.mirrorZ(id, meta), "mirrorZ " + id + "/" + meta);
            }
        }
    }

    /**
     * 活板门低 2 位按 E/W/S/N 解码，旋转结果必须与坐标 {@link StructureRotation#rotateFace} 一致。
     * <p>
     * Trapdoor low two bits decode as E/W/S/N; the rotated meta must match the coordinate
     * {@link StructureRotation#rotateFace} result instead of a hard-coded table.
     */
    @Test
    void rotatesTrapdoorMetaWithTheSameFaceAsItsCoordinates() {
        for (int meta = 0; meta < 16; meta++) {
            BlockFace source = BlockFace.fromReversedHorizontalIndex(meta & 0x3);
            assertRotatedFace(BlockID.TRAPDOOR, meta, 1, StructureRotation.rotateFace(source, 1));
            assertRotatedFace(BlockID.TRAPDOOR, meta, 3, StructureRotation.rotateFace(source, 3));
            assertRotatedFace(BlockID.TRAPDOOR, meta, 2, StructureRotation.rotateFace(source, 2));
            assertEquals(Rotation.clockwise180(BlockID.TRAPDOOR, meta),
                    Rotation.clockwise90(BlockID.TRAPDOOR, Rotation.clockwise90(BlockID.TRAPDOOR, meta)),
                    "two quarter turns equal a half turn: " + meta);
        }

        for (int id : TRAPDOORS) {
            for (int meta = 0; meta < 16; meta++) {
                assertEquals(Rotation.clockwise90(BlockID.TRAPDOOR, meta),
                        Rotation.clockwise90(id, meta), "clockwise90 " + id + "/" + meta);
                assertEquals(Rotation.counterclockwise90(BlockID.TRAPDOOR, meta),
                        Rotation.counterclockwise90(id, meta), "counterclockwise90 " + id + "/" + meta);
                assertEquals(Rotation.clockwise180(BlockID.TRAPDOOR, meta),
                        Rotation.clockwise180(id, meta), "clockwise180 " + id + "/" + meta);
            }
        }
    }

    private static void assertRotatedFace(int id, int meta, int quarterTurns, BlockFace expected) {
        int rotated = switch (quarterTurns) {
            case 1 -> Rotation.clockwise90(id, meta);
            case 2 -> Rotation.clockwise180(id, meta);
            case 3 -> Rotation.counterclockwise90(id, meta);
            default -> meta;
        };
        assertEquals(expected, BlockFace.fromReversedHorizontalIndex(rotated & 0x3),
                "rotated face for meta " + meta + " by " + quarterTurns);
        assertEquals(meta & ~0x3, rotated & ~0x3, "non-facing bits preserved for meta " + meta);
        assertEquals(expected, coordinateFace(BlockFace.fromReversedHorizontalIndex(meta & 0x3), quarterTurns),
                "coordinate transform for meta " + meta + " by " + quarterTurns);
    }

    /**
     * 用模板坐标变换求本地朝向旋转后的方向：中心格与其朝向邻居同时变换，两点差值即世界朝向。
     * <p>
     * Derives the rotated direction from the template coordinate transform by transforming a centre
     * cell and its neighbour in that direction; the delta between the two targets is the world face.
     */
    private static BlockFace coordinateFace(BlockFace face, int quarterTurns) {
        int size = 4;
        int x = 1;
        int z = 1;
        long origin = StructureRotation.transform(x, z, size, size, quarterTurns, 0);
        long neighbour = StructureRotation.transform(x + face.getXOffset(), z + face.getZOffset(),
                size, size, quarterTurns, 0);
        int dx = (int) (neighbour >> 32) - (int) (origin >> 32);
        int dz = (int) neighbour - (int) origin;
        if (dx == 1) {
            return BlockFace.EAST;
        }
        if (dx == -1) {
            return BlockFace.WEST;
        }
        if (dz == 1) {
            return BlockFace.SOUTH;
        }
        if (dz == -1) {
            return BlockFace.NORTH;
        }
        throw new IllegalArgumentException("Not a horizontal step: " + dx + "," + dz);
    }

    /**
     * 活板门镜像：X 轴互换东/西，Z 轴互换南/北，其余位保留。
     * <p>
     * Trapdoor mirrors swap east/west on the X axis and north/south on the Z axis, keeping other bits.
     */
    @Test
    void mirrorsTrapdoorsOnTheirFacingAxis() {
        assertEquals(1, Rotation.mirrorX(BlockID.SPRUCE_TRAPDOOR, 0));
        assertEquals(0, Rotation.mirrorX(BlockID.SPRUCE_TRAPDOOR, 1));
        assertEquals(2, Rotation.mirrorX(BlockID.SPRUCE_TRAPDOOR, 2));
        assertEquals(3, Rotation.mirrorX(BlockID.SPRUCE_TRAPDOOR, 3));
        assertEquals(3, Rotation.mirrorZ(BlockID.SPRUCE_TRAPDOOR, 2));
        assertEquals(2, Rotation.mirrorZ(BlockID.SPRUCE_TRAPDOOR, 3));
        assertEquals(0x4 | 0x8 | 1, Rotation.mirrorX(BlockID.SPRUCE_TRAPDOOR, 0x4 | 0x8));

        for (int id : TRAPDOORS) {
            for (int meta = 0; meta < 16; meta++) {
                assertEquals(Rotation.mirrorX(BlockID.TRAPDOOR, meta),
                        Rotation.mirrorX(id, meta), "mirrorX " + id + "/" + meta);
                assertEquals(Rotation.mirrorZ(BlockID.TRAPDOOR, meta),
                        Rotation.mirrorZ(id, meta), "mirrorZ " + id + "/" + meta);
            }
        }
    }

    /**
     * 按钮镜像：东西朝向沿 X 互换、南北朝向沿 Z 互换，按下位保留。
     * <p>
     * Button mirrors swap east/west on the X axis and north/south on the Z axis, keeping the
     * pressed bit.
     */
    @Test
    void mirrorsButtonsOnTheirFacingAxis() {
        assertEquals(5, Rotation.mirrorX(BlockID.CRIMSON_BUTTON, 4));
        assertEquals(4, Rotation.mirrorX(BlockID.CRIMSON_BUTTON, 5));
        assertEquals(2, Rotation.mirrorX(BlockID.CRIMSON_BUTTON, 2));
        assertEquals(3, Rotation.mirrorZ(BlockID.CRIMSON_BUTTON, 2));
        assertEquals(2, Rotation.mirrorZ(BlockID.CRIMSON_BUTTON, 3));
        assertEquals(5 | 0x8, Rotation.mirrorX(BlockID.CRIMSON_BUTTON, 4 | 0x8));
        assertEquals(0, Rotation.mirrorX(BlockID.CRIMSON_BUTTON, 0), "vertical buttons ignore mirrors");
    }

    @Test
    void rotatesAndMirrorsDragonHeadsLikeSkulls() {
        int skull = BlockID.SKULL_BLOCK;
        int head = BlockID.DRAGON_HEAD;
        for (BlockFace face : BlockFace.values()) {
            int meta = face.getIndex();
            assertEquals(Rotation.clockwise90(skull, meta), Rotation.clockwise90(head, meta));
            assertEquals(Rotation.counterclockwise90(skull, meta), Rotation.counterclockwise90(head, meta));
            assertEquals(Rotation.clockwise180(skull, meta), Rotation.clockwise180(head, meta));
            assertEquals(Rotation.mirrorX(skull, meta), Rotation.mirrorX(head, meta));
            assertEquals(Rotation.mirrorZ(skull, meta), Rotation.mirrorZ(head, meta));
        }
    }

    /**
     * 告示牌：站立牌按 0..15 角度、墙上牌按 2..5 朝向旋转/镜像。
     * <p>
     * Signs: standing signs use the 0..15 angle and wall signs the 2..5 facing.
     */
    @Test
    void rotatesAndMirrorsSigns() {
        assertEquals(13, Rotation.mirrorX(BlockID.SPRUCE_STANDING_SIGN, 3));
        assertEquals(5, Rotation.mirrorZ(BlockID.SPRUCE_STANDING_SIGN, 3));
        assertEquals(3, Rotation.clockwise90(BlockID.SPRUCE_STANDING_SIGN, 15));
        assertEquals(12, Rotation.counterclockwise90(BlockID.SPRUCE_STANDING_SIGN, 0));
        assertEquals(15, Rotation.clockwise180(BlockID.SPRUCE_STANDING_SIGN, 7));

        assertEquals(5, Rotation.mirrorX(BlockID.SPRUCE_WALL_SIGN, 4));
        assertEquals(2, Rotation.mirrorX(BlockID.SPRUCE_WALL_SIGN, 2));
        assertEquals(3, Rotation.mirrorZ(BlockID.SPRUCE_WALL_SIGN, 2));
        assertEquals(5, Rotation.clockwise90(BlockID.SPRUCE_WALL_SIGN, 2));

        for (int id : STANDING_SIGNS) {
            for (int meta = 0; meta < 16; meta++) {
                assertEquals(Rotation.clockwise90(BlockID.SIGN_POST, meta),
                        Rotation.clockwise90(id, meta), "clockwise90 " + id + "/" + meta);
                assertEquals(Rotation.counterclockwise90(BlockID.SIGN_POST, meta),
                        Rotation.counterclockwise90(id, meta), "counterclockwise90 " + id + "/" + meta);
                assertEquals(Rotation.clockwise180(BlockID.SIGN_POST, meta),
                        Rotation.clockwise180(id, meta), "clockwise180 " + id + "/" + meta);
                assertEquals(Rotation.mirrorX(BlockID.SIGN_POST, meta),
                        Rotation.mirrorX(id, meta), "mirrorX " + id + "/" + meta);
                assertEquals(Rotation.mirrorZ(BlockID.SIGN_POST, meta),
                        Rotation.mirrorZ(id, meta), "mirrorZ " + id + "/" + meta);
            }
        }

        for (int id : WALL_SIGNS) {
            for (int meta = 0; meta < 16; meta++) {
                assertEquals(Rotation.clockwise90(BlockID.WALL_SIGN, meta),
                        Rotation.clockwise90(id, meta), "clockwise90 " + id + "/" + meta);
                assertEquals(Rotation.counterclockwise90(BlockID.WALL_SIGN, meta),
                        Rotation.counterclockwise90(id, meta), "counterclockwise90 " + id + "/" + meta);
                assertEquals(Rotation.clockwise180(BlockID.WALL_SIGN, meta),
                        Rotation.clockwise180(id, meta), "clockwise180 " + id + "/" + meta);
                assertEquals(Rotation.mirrorX(BlockID.WALL_SIGN, meta),
                        Rotation.mirrorX(id, meta), "mirrorX " + id + "/" + meta);
                assertEquals(Rotation.mirrorZ(BlockID.WALL_SIGN, meta),
                        Rotation.mirrorZ(id, meta), "mirrorZ " + id + "/" + meta);
            }
        }
    }

    /**
     * 观察者的 0x8 充能位不参与朝向匹配，旋转后原样保留。
     * <p>
     * The observer's 0x8 powered bit is not part of its facing and survives every rotation.
     */
    @Test
    void rotatesPoweredObservers() {
        assertEquals(0x8 | 5, Rotation.clockwise90(BlockID.OBSERVER, 0x8 | 2));
        assertEquals(0x8 | 4, Rotation.counterclockwise90(BlockID.OBSERVER, 0x8 | 2));
        assertEquals(0x8 | 3, Rotation.clockwise180(BlockID.OBSERVER, 0x8 | 2));
        assertEquals(0x8 | 5, Rotation.mirrorX(BlockID.OBSERVER, 0x8 | 4));
        assertEquals(0x8 | 3, Rotation.mirrorZ(BlockID.OBSERVER, 0x8 | 2));
        assertEquals(5, Rotation.clockwise90(BlockID.OBSERVER, 2), "unpowered observers keep the old mapping");
    }

    /**
     * 营火、讲台、宝库、雕刻南瓜与饰纹陶罐的低 2 位是 S/W/N/E 水平索引；旋转循环、镜像按轴互换，其余位保留。
     * <p>
     * Campfire, lectern, vault, carved pumpkin and decorated pot store the S/W/N/E horizontal index in
     * the low two bits; rotation cycles it, mirrors swap it by axis, and every other bit is kept.
     */
    @Test
    void rotatesAndMirrorsCardinalFacingFamilies() {
        int[] ids = {
                BlockID.CARVED_PUMPKIN, BlockID.DECORATED_POT, BlockID.CAMPFIRE_BLOCK,
                BlockID.SOUL_CAMPFIRE_BLOCK, BlockID.LECTERN, BlockID.VAULT, BlockID.LOOM, BlockID.GRINDSTONE};
        for (int id : ids) {
            for (int facing = 0; facing < 4; facing++) {
                assertEquals((facing + 1) & 3, Rotation.clockwise90(id, facing) & 3, id + " clockwise90");
                assertEquals((facing + 3) & 3, Rotation.counterclockwise90(id, facing) & 3, id + " ccw90");
                assertEquals((facing + 2) & 3, Rotation.clockwise180(id, facing) & 3, id + " 180");
            }
            assertEquals(3, Rotation.mirrorX(id, 1) & 3, id + " mirrorX west->east");
            assertEquals(1, Rotation.mirrorX(id, 3) & 3, id + " mirrorX east->west");
            assertEquals(0, Rotation.mirrorZ(id, 2) & 3, id + " mirrorZ north->south");
            assertEquals(2, Rotation.mirrorZ(id, 0) & 3, id + " mirrorZ south->north");
        }

        // 上层位（营火熄灭、讲台成书、宝库状态/预兆）不得被朝向变换改写
        // Upper bits (extinguished campfire, lectern book, vault state/ominous) must survive
        assertEquals(0x4 | 2, Rotation.clockwise90(BlockID.CAMPFIRE_BLOCK, 0x4 | 1));
        assertEquals(0x4 | 3, Rotation.mirrorX(BlockID.LECTERN, 0x4 | 1));
        assertEquals(0x17, Rotation.mirrorX(BlockID.VAULT, 0x14 | 1));
        assertEquals(0x7, Rotation.clockwise90(BlockID.GRINDSTONE, 0x6));
        assertEquals(0x8, Rotation.mirrorZ(BlockID.GRINDSTONE, 0xA));
    }

    @Test
    void furnacesRotateAndMirrorTheirHorizontalFacingIncludingPaletteAliases() {
        int[] ids = {BlockID.FURNACE, BlockID.BURNING_FURNACE, BlockID.BLAST_FURNACE,
                BlockID.LIT_BLAST_FURNACE, BlockID.SMOKER, BlockID.LIT_SMOKER};
        for (int id : ids) {
            for (int north : new int[]{0, 1, 2, 6, 7}) {
                assertEquals(5, Rotation.clockwise90(id, north));
                assertEquals(4, Rotation.counterclockwise90(id, north));
                assertEquals(3, Rotation.clockwise180(id, north));
                assertEquals(3, Rotation.mirrorZ(id, north));
            }
            assertEquals(2, Rotation.clockwise90(id, 4));
            assertEquals(3, Rotation.clockwise90(id, 5));
            assertEquals(4, Rotation.clockwise90(id, 3));
            assertEquals(5, Rotation.mirrorX(id, 4));
            assertEquals(4, Rotation.mirrorX(id, 5));
            assertEquals(2, Rotation.mirrorZ(id, 3));
        }
    }

    /**
     * 木桶与粘性活塞头沿用活塞的 6 向朝向表：D/U 不参与水平旋转，其余按 S/W/N/E 轴变换，附加位保留。
     * <p>
     * Barrels and sticky piston heads share the piston's six-way facing table: D/U ignore horizontal
     * turns, the rest follow the S/W/N/E axes, and extra bits are preserved.
     */
    @Test
    void rotatesAndMirrorsBarrelAndStickyPistonHead() {
        int[] ids = {BlockID.BARREL, BlockID.PISTON_HEAD_STICKY};
        for (int id : ids) {
            assertEquals(2, Rotation.clockwise90(id, 4) & 0x7, id + " west->north");
            assertEquals(5, Rotation.clockwise90(id, 2) & 0x7, id + " north->east");
            assertEquals(4, Rotation.counterclockwise90(id, 2) & 0x7, id + " north->west");
            assertEquals(3, Rotation.clockwise180(id, 2) & 0x7, id + " north->south");
            assertEquals(5, Rotation.clockwise180(id, 4) & 0x7, id + " west->east");
            assertEquals(0, Rotation.clockwise90(id, 0) & 0x7, id + " down stays down");
            assertEquals(1, Rotation.clockwise90(id, 1) & 0x7, id + " up stays up");
            assertEquals(5, Rotation.mirrorX(id, 4) & 0x7, id + " mirror X west->east");
            assertEquals(3, Rotation.mirrorZ(id, 2) & 0x7, id + " mirror Z north->south");
        }
        assertEquals(0x8 | 2, Rotation.clockwise90(BlockID.BARREL, 0x8 | 4), "barrel open bit");
        assertEquals(0x8 | 2, Rotation.clockwise90(BlockID.PISTON_HEAD_STICKY, 0x8 | 4), "piston short bit");

        // 活塞底座与头必须使用同一张朝向表，平移/旋转后不会错位
        // A piston base and its head must share one facing table so movement and rotation stay aligned
        for (int meta = 0; meta < 16; meta++) {
            assertEquals(Rotation.clockwise90(BlockID.PISTON, meta),
                    Rotation.clockwise90(BlockID.PISTON_HEAD_STICKY, meta), "piston head cw90 " + meta);
            assertEquals(Rotation.counterclockwise90(BlockID.PISTON, meta),
                    Rotation.counterclockwise90(BlockID.PISTON_HEAD_STICKY, meta), "piston head ccw90 " + meta);
            assertEquals(Rotation.clockwise180(BlockID.PISTON, meta),
                    Rotation.clockwise180(BlockID.PISTON_HEAD_STICKY, meta), "piston head 180 " + meta);
            assertEquals(Rotation.mirrorX(BlockID.PISTON, meta),
                    Rotation.mirrorX(BlockID.PISTON_HEAD_STICKY, meta), "piston head mirrorX " + meta);
            assertEquals(Rotation.mirrorZ(BlockID.PISTON, meta),
                    Rotation.mirrorZ(BlockID.PISTON_HEAD_STICKY, meta), "piston head mirrorZ " + meta);
        }
    }

    /**
     * 方解石柱、玄武岩与铁链的 0/1/2 = y/x/z：90°/270° 交换 x/z，180° 与镜像不改变轴向。
     * <p>
     * Calcite pillar, basalt and chain use 0/1/2 for y/x/z: a quarter or three-quarter turn swaps x/z
     * while a half turn and mirrors keep the axis.
     */
    @Test
    void rotatesCalcitePillarAxis() {
        int[] ids = {BlockID.CALCITE_PILLAR, BlockID.BASALT, BlockID.POLISHED_BASALT, BlockID.CHAIN_BLOCK};
        for (int id : ids) {
            assertEquals(2, Rotation.clockwise90(id, 1), id + " cw90 x->z");
            assertEquals(1, Rotation.clockwise90(id, 2), id + " cw90 z->x");
            assertEquals(0, Rotation.clockwise90(id, 0), id + " cw90 y");
            assertEquals(2, Rotation.counterclockwise90(id, 1), id + " ccw90 x->z");
            assertEquals(1, Rotation.counterclockwise90(id, 2), id + " ccw90 z->x");
            assertEquals(1, Rotation.clockwise180(id, 1), id + " 180 keeps x");
            assertEquals(2, Rotation.clockwise180(id, 2), id + " 180 keeps z");
            assertEquals(1, Rotation.mirrorX(id, 1), id + " mirror keeps x");
            assertEquals(2, Rotation.mirrorZ(id, 2), id + " mirror keeps z");
        }
    }

    /**
     * 新原木沿用 BlockWood 的 4=X、8=Z 轴位；新去皮原木/去皮木与旧版去皮木用 0/1/2=y/x/z；
     * 非去皮木（含旧版 WOOD_BARK）用 bit4=X、bit5=Z。
     * <p>
     * Modern logs keep BlockWood's 4 = X / 8 = Z axis bits; modern stripped logs and stripped wood use
     * 0/1/2 = y/x/z like legacy stripped wood; non-stripped wood (including legacy {@code WOOD_BARK})
     * uses bit 4 = X and bit 5 = Z.
     */
    @Test
    void rotatesModernWoodAxis() {
        int[] logAxis = {
                BlockID.MANGROVE_LOG, BlockID.CHERRY_LOG,
                BlockID.PALE_OAK_LOG, BlockID.POPLAR_LOG, BlockID.BAMBOO_BLOCK};
        for (int id : logAxis) {
            assertEquals(8, Rotation.clockwise90(id, 4), id + " x->z");
            assertEquals(4, Rotation.clockwise90(id, 8), id + " z->x");
            assertEquals(8, Rotation.counterclockwise90(id, 4), id + " ccw x->z");
            assertEquals(4, Rotation.counterclockwise90(id, 8), id + " ccw z->x");
            assertEquals(4, Rotation.clockwise180(id, 4), id + " 180 keeps x");
            assertEquals(8, Rotation.clockwise180(id, 8), id + " 180 keeps z");
            assertEquals(4, Rotation.mirrorX(id, 4), id + " mirror keeps x");
            assertEquals(8, Rotation.mirrorZ(id, 8), id + " mirror keeps z");
        }

        int[] strippedAxis = {
                BlockID.STRIPPED_MANGROVE_LOG, BlockID.STRIPPED_MANGROVE_WOOD,
                BlockID.STRIPPED_BAMBOO_BLOCK, BlockID.STRIPPED_CHERRY_LOG, BlockID.STRIPPED_CHERRY_WOOD,
                BlockID.STRIPPED_PALE_OAK_LOG, BlockID.STRIPPED_PALE_OAK_WOOD,
                BlockID.STRIPPED_POPLAR_LOG, BlockID.STRIPPED_POPLAR_WOOD};
        for (int id : strippedAxis) {
            assertEquals(2, Rotation.clockwise90(id, 1), id + " cw x->z");
            assertEquals(1, Rotation.clockwise90(id, 2), id + " cw z->x");
            assertEquals(2, Rotation.counterclockwise90(id, 1), id + " ccw x->z");
            assertEquals(1, Rotation.counterclockwise90(id, 2), id + " ccw z->x");
            assertEquals(1, Rotation.clockwise180(id, 1), id + " 180 keeps x");
            assertEquals(2, Rotation.mirrorZ(id, 2), id + " mirror keeps z");
        }

        int[] barkAxis = {
                BlockID.WOOD_BARK, BlockID.MANGROVE_WOOD,
                BlockID.CHERRY_WOOD, BlockID.PALE_OAK_WOOD, BlockID.POPLAR_WOOD};
        for (int id : barkAxis) {
            assertEquals(32, Rotation.clockwise90(id, 16), id + " cw bit4->bit5");
            assertEquals(16, Rotation.clockwise90(id, 32), id + " cw bit5->bit4");
            assertEquals(32, Rotation.counterclockwise90(id, 16), id + " ccw bit4->bit5");
            assertEquals(16, Rotation.counterclockwise90(id, 32), id + " ccw bit5->bit4");
            assertEquals(16, Rotation.clockwise180(id, 16), id + " 180 keeps bit4");
            assertEquals(32, Rotation.clockwise180(id, 32), id + " 180 keeps bit5");
            assertEquals(16, Rotation.mirrorX(id, 16), id + " mirror keeps bit4");
            assertEquals(32, Rotation.mirrorZ(id, 32), id + " mirror keeps bit5");
            assertEquals(40, Rotation.clockwise90(id, 24),
                    id + " keeps the stripped bit while swapping the axis");
        }
    }

    /**
     * 下界传送门旧版 meta 1=X、2=Z：90°/270° 交换两轴，180° 与镜像保持不变。
     * <p>
     * Legacy Nether portal meta is 1 = X and 2 = Z: quarter turns swap the axes while a half turn and
     * mirrors keep them.
     */
    @Test
    void rotatesNetherPortalAxis() {
        assertEquals(2, Rotation.clockwise90(BlockID.NETHER_PORTAL, 1));
        assertEquals(1, Rotation.clockwise90(BlockID.NETHER_PORTAL, 2));
        assertEquals(0, Rotation.clockwise90(BlockID.NETHER_PORTAL, 0));
        assertEquals(2, Rotation.counterclockwise90(BlockID.NETHER_PORTAL, 1));
        assertEquals(1, Rotation.counterclockwise90(BlockID.NETHER_PORTAL, 2));
        assertEquals(1, Rotation.clockwise180(BlockID.NETHER_PORTAL, 1));
        assertEquals(2, Rotation.clockwise180(BlockID.NETHER_PORTAL, 2));
        assertEquals(1, Rotation.mirrorX(BlockID.NETHER_PORTAL, 1));
        assertEquals(2, Rotation.mirrorZ(BlockID.NETHER_PORTAL, 2));
    }

    /**
     * 楼梯 corner 位随镜像翻转：JE 沿 X 只翻 outer，沿 Z 翻 inner 与 outer；不匹配的轴整体不动。
     * <p>
     * Stair corner bits follow the mirror: JE's X mirror only swaps outer shapes while its Z mirror
     * swaps inner and outer; a mirror on the other axis leaves the meta untouched.
     */
    @Test
    void mirrorsStairCornerBits() {
        int upsideDown = 0x4;
        int outerLeft = BlockStairs.CORNER_OUTER_LEFT << BlockStairs.CORNER_SHIFT;
        int innerLeft = BlockStairs.CORNER_INNER_LEFT << BlockStairs.CORNER_SHIFT;
        int stair = BlockID.DARK_OAK_WOODEN_STAIRS;

        // 0=east、1=west 在 X 轴：沿 X 镜像翻 outer，inner 不变，朝向转 180°
        // 0=east and 1=west lie on X: an X mirror flips outer, keeps inner and turns the facing
        assertEquals(1 | upsideDown | (BlockStairs.CORNER_OUTER_RIGHT << BlockStairs.CORNER_SHIFT),
                Rotation.mirrorX(stair, outerLeft | upsideDown));
        assertEquals(1 | upsideDown | innerLeft, Rotation.mirrorX(stair, innerLeft | upsideDown));

        // 2=south、3=north 在 Z 轴：沿 Z 镜像翻 inner 与 outer
        // 2=south and 3=north lie on Z: a Z mirror flips inner and outer
        assertEquals(3 | (BlockStairs.CORNER_INNER_RIGHT << BlockStairs.CORNER_SHIFT),
                Rotation.mirrorZ(stair, innerLeft | 2));
        assertEquals(3 | (BlockStairs.CORNER_OUTER_RIGHT << BlockStairs.CORNER_SHIFT),
                Rotation.mirrorZ(stair, outerLeft | 2));

        assertEquals(outerLeft, Rotation.mirrorZ(stair, outerLeft), "west-facing stair ignores a Z mirror");
        assertEquals(innerLeft | 2, Rotation.mirrorX(stair, innerLeft | 2), "south-facing stair ignores an X mirror");
    }

    /**
     * 墙连接值每向 2 位：旧版 139 从 bit4 起存、低 4 位是材质；独立 ID 从 bit0 起存、post 在 bit8。
     * <p>
     * Wall connection values take two bits per direction: legacy id 139 starts at bit 4 with the
     * material in the low nibble, independent ids start at bit 0 with the post bit at bit 8.
     */
    @Test
    void rotatesWallConnectionValues() {
        // 材质 3、east=short(1)、north=tall(2)、post：直角旋转只搬动四个方向值
        // Material 3, east = short(1), north = tall(2), post: quarter turns only move direction values
        int legacy = 3 | 1 << 4 | 2 << 6 | 1 << 12;
        assertEquals(3 | 2 << 4 | 1 << 8 | 1 << 12, Rotation.clockwise90(BlockID.STONE_WALL, legacy));
        assertEquals(3 | 1 << 6 | 2 << 10 | 1 << 12, Rotation.counterclockwise90(BlockID.STONE_WALL, legacy));
        assertEquals(3 | 2 << 8 | 1 << 10 | 1 << 12, Rotation.clockwise180(BlockID.STONE_WALL, legacy));
        assertEquals(3 | 2 << 6 | 1 << 10 | 1 << 12, Rotation.mirrorX(BlockID.STONE_WALL, legacy));
        assertEquals(3 | 1 << 4 | 2 << 8 | 1 << 12, Rotation.mirrorZ(BlockID.STONE_WALL, legacy));

        // 独立 ID 同一组连接值整体低 4 位：east=short、north=tall、post
        // The same values on an independent id sit four bits lower: east = short, north = tall, post
        int independent = 1 | 2 << 2 | 1 << 8;
        assertEquals(2 | 1 << 4 | 1 << 8, Rotation.clockwise90(BlockID.BLACKSTONE_WALL, independent));
        assertEquals(1 << 2 | 2 << 6 | 1 << 8, Rotation.counterclockwise90(BlockID.BLACKSTONE_WALL, independent));
        assertEquals(2 << 4 | 1 << 6 | 1 << 8, Rotation.clockwise180(BlockID.BLACKSTONE_WALL, independent));
        assertEquals(2 << 2 | 1 << 6 | 1 << 8, Rotation.mirrorX(BlockID.BLACKSTONE_WALL, independent));
        assertEquals(1 | 2 << 4 | 1 << 8, Rotation.mirrorZ(BlockID.BLACKSTONE_WALL, independent));
    }

    /**
     * 墙旋转/镜像不碰材质与 post 位，且双向可逆、两次 90° 等于 180°；所有独立 ID 墙共用同一映射。
     * <p>
     * Wall rotation/mirroring keeps the material and post bits, is reversible, two quarter turns
     * equal a half turn, and every independent-id wall shares one mapping.
     */
    @Test
    void wallRotationsKeepMaterialAndPostBits() {
        for (int id : WALLS) {
            boolean legacy = id == BlockID.STONE_WALL;
            int materialMask = legacy ? 0xF : 0;
            int postBit = legacy ? 1 << 12 : 1 << 8;
            int limit = legacy ? 0x2000 : 0x200;
            for (int meta = 0; meta < limit; meta++) {
                int rotated = Rotation.clockwise90(id, meta);
                assertEquals(meta & materialMask, rotated & materialMask, id + " keeps the material: " + meta);
                assertEquals(meta & postBit, rotated & postBit, id + " keeps the post bit: " + meta);
                assertEquals(meta, Rotation.counterclockwise90(id, rotated), id + " cw then ccw: " + meta);
                assertEquals(Rotation.clockwise180(id, meta), Rotation.clockwise90(id, rotated),
                        id + " two quarter turns equal a half turn: " + meta);
                assertEquals(meta, Rotation.mirrorX(id, Rotation.mirrorX(id, meta)),
                        id + " double X mirror: " + meta);
                assertEquals(meta, Rotation.mirrorZ(id, Rotation.mirrorZ(id, meta)),
                        id + " double Z mirror: " + meta);
                if (!legacy) {
                    assertEquals(Rotation.clockwise90(BlockID.BLACKSTONE_WALL, meta), rotated,
                            id + " shares the independent wall mapping: " + meta);
                }
            }
        }
    }

    /**
     * 栅栏/玻璃板/铁栏：连接位 0x10=N、0x20=E、0x40=S、0x80=W 顺时针轮转，低 4 位木种/染料保留。
     * <p>
     * Fences, panes and bars: connection bits 0x10 = north, 0x20 = east, 0x40 = south and
     * 0x80 = west rotate clockwise while the wood-type/dye nibble is kept.
     */
    @Test
    void rotatesFencePaneAndBarConnectionFlags() {
        int northEast = 0x10 | 0x20;
        int darkOakFence = 0x05 | northEast;
        assertEquals(0x05 | 0x20 | 0x40, Rotation.clockwise90(BlockID.FENCE, darkOakFence));
        assertEquals(0x05 | 0x80 | 0x10, Rotation.counterclockwise90(BlockID.FENCE, darkOakFence));
        assertEquals(0x05 | 0x40 | 0x80, Rotation.clockwise180(BlockID.FENCE, darkOakFence));
        assertEquals(0x05 | 0x10 | 0x80, Rotation.mirrorX(BlockID.FENCE, darkOakFence));
        assertEquals(0x05 | 0x40 | 0x20, Rotation.mirrorZ(BlockID.FENCE, darkOakFence));

        // 染色玻璃板低 4 位是颜色，连接位同样轮转
        // The stained pane's low nibble is the dye colour and must survive the flag rotation
        int redPane = 0x0E | northEast;
        assertEquals(0x0E | 0x20 | 0x40, Rotation.clockwise90(BlockID.STAINED_GLASS_PANE, redPane));
        assertEquals(0x0E | 0x10 | 0x80, Rotation.mirrorX(BlockID.STAINED_GLASS_PANE, redPane));
        assertEquals(0x20 | 0x40, Rotation.clockwise90(BlockID.GLASS_PANE, northEast));
        assertEquals(0x10 | 0x80, Rotation.mirrorX(BlockID.GLASS_PANE, northEast));

        for (int id : FENCES) {
            for (int meta = 0; meta < 256; meta++) {
                assertEquals(Rotation.clockwise90(BlockID.FENCE, meta), Rotation.clockwise90(id, meta),
                        "clockwise90 " + id + "/" + meta);
                assertEquals(Rotation.counterclockwise90(BlockID.FENCE, meta),
                        Rotation.counterclockwise90(id, meta), "counterclockwise90 " + id + "/" + meta);
                assertEquals(Rotation.clockwise180(BlockID.FENCE, meta), Rotation.clockwise180(id, meta),
                        "clockwise180 " + id + "/" + meta);
                assertEquals(Rotation.mirrorX(BlockID.FENCE, meta), Rotation.mirrorX(id, meta),
                        "mirrorX " + id + "/" + meta);
                assertEquals(Rotation.mirrorZ(BlockID.FENCE, meta), Rotation.mirrorZ(id, meta),
                        "mirrorZ " + id + "/" + meta);
            }
        }

        for (int id : THIN) {
            for (int meta = 0; meta < 256; meta++) {
                assertEquals(meta & 0x0F, Rotation.clockwise90(id, meta) & 0x0F,
                        id + " keeps the variant nibble: " + meta);
                assertEquals(Rotation.clockwise90(BlockID.GLASS_PANE, meta), Rotation.clockwise90(id, meta),
                        "clockwise90 " + id + "/" + meta);
                assertEquals(Rotation.counterclockwise90(BlockID.GLASS_PANE, meta),
                        Rotation.counterclockwise90(id, meta), "counterclockwise90 " + id + "/" + meta);
                assertEquals(Rotation.clockwise180(BlockID.GLASS_PANE, meta), Rotation.clockwise180(id, meta),
                        "clockwise180 " + id + "/" + meta);
                assertEquals(Rotation.mirrorX(BlockID.GLASS_PANE, meta), Rotation.mirrorX(id, meta),
                        "mirrorX " + id + "/" + meta);
                assertEquals(Rotation.mirrorZ(BlockID.GLASS_PANE, meta), Rotation.mirrorZ(id, meta),
                        "mirrorZ " + id + "/" + meta);
            }
        }
    }
}
