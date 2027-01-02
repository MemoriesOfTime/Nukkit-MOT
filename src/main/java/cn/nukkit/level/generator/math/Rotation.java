package cn.nukkit.level.generator.math;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.block.BlockStairs;
import cn.nukkit.block.BlockTypes;

import java.lang.reflect.Field;
import java.util.function.Predicate;

public enum Rotation {
    NONE,
    CLOCKWISE_90,
    CLOCKWISE_180,
    COUNTERCLOCKWISE_90;

    private static final int MIRROR_X = 1;
    private static final int MIRROR_Z = 2;

    private static final int[] STAIRS_CLOCKWISE_90 = {2, 3, 1, 0, 6, 7, 5, 4};
    private static final int[] STAIRS_CLOCKWISE_180 = {1, 0, 3, 2, 5, 4, 7, 6};
    private static final int[] STAIRS_COUNTERCLOCKWISE_90 = {3, 2, 0, 1, 7, 6, 4, 5};

    /**
     * 2..5 水平朝向（N/S/W/E，与 {@code BlockFace.fromIndex} 一致）的旋转表；0、1 为竖直、6/7 不存在，保持原值。
     * <p>
     * Rotation tables for the 2..5 horizontal facing (N/S/W/E, as decoded by {@code BlockFace.fromIndex});
     * 0 and 1 are vertical, 6/7 never occur, and those entries keep the value.
     */
    private static final int[] FACING_CLOCKWISE_90 = {0, 1, 5, 4, 2, 3, 6, 7};
    private static final int[] FACING_CLOCKWISE_180 = {0, 1, 3, 2, 5, 4, 6, 7};
    private static final int[] FACING_COUNTERCLOCKWISE_90 = {0, 1, 4, 5, 3, 2, 6, 7};

    /**
     * 活板门低 2 位按 E/W/S/N 序（{@code BlockFace.fromReversedHorizontalIndex}）旋转。
     * <p>
     * Trapdoor low two bits are E/W/S/N ordered ({@code BlockFace.fromReversedHorizontalIndex}).
     */
    private static final int[] TRAPDOOR_CLOCKWISE_90 = {2, 3, 1, 0};
    private static final int[] TRAPDOOR_CLOCKWISE_180 = {1, 0, 3, 2};
    private static final int[] TRAPDOOR_COUNTERCLOCKWISE_90 = {3, 2, 0, 1};
    private static final int[] TRAPDOOR_MIRROR_X = {1, 0, 2, 3};
    private static final int[] TRAPDOOR_MIRROR_Z = {0, 1, 3, 2};

    /**
     * 栅栏/玻璃板/铁栏连接位：0x10=N、0x20=E、0x40=S、0x80=W，低 4 位是木种或染料。
     * <p>
     * Fence, pane and bar connection bits: 0x10 = north, 0x20 = east, 0x40 = south, 0x80 = west;
     * the low nibble carries the wood type or dye colour.
     */
    private static final int CONNECTION_NORTH = 0x10;
    private static final int CONNECTION_EAST = 0x20;
    private static final int CONNECTION_SOUTH = 0x40;
    private static final int CONNECTION_WEST = 0x80;
    private static final int CONNECTION_FLAGS = 0xF0;

    /**
     * 墙连接值每向 2 位（0 none、1 short、2 tall）：east 0-1、north 2-3、south 4-5、west 6-7，post 位 8。
     * 旧版 139 把这些位移到高 4 位，低 4 位是墙材质。
     * <p>
     * Wall connection values take two bits each (0 none, 1 short, 2 tall): east 0-1, north 2-3,
     * south 4-5, west 6-7 and post at bit 8. Legacy id 139 shifts them up by four bits and keeps
     * the wall material in the low nibble.
     */
    private static final int WALL_LEGACY_SHIFT = 4;

    /**
     * 站立告示牌用 0..15 角度、墙上告示牌用 2..5 朝向；按常量名收集以覆盖全部木材变种并自动去重别名。
     * <p>
     * Standing signs use a 0..15 angle and wall signs a 2..5 facing; collecting BlockID constants by
     * name covers every wood variant and lets aliases collapse onto the same id.
     */
    private static final boolean[] STANDING_SIGNS =
            buildIdTable(name -> name.equals("SIGN_POST") || name.endsWith("_STANDING_SIGN"));
    private static final boolean[] WALL_SIGNS =
            buildIdTable(name -> name.equals("WALL_SIGN") || name.endsWith("_WALL_SIGN"));

    private static boolean[] buildIdTable(Predicate<String> nameFilter) {
        boolean[] table = new boolean[Block.MAX_BLOCK_ID];
        for (Field field : BlockID.class.getFields()) {
            if (field.getType() != int.class || !nameFilter.test(field.getName())) {
                continue;
            }
            try {
                int id = field.getInt(null);
                if (id >= 0 && id < table.length) {
                    table[id] = true;
                }
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Unable to read " + field.getName(), e);
            }
        }
        return table;
    }

    private static boolean isStandingSign(int id) {
        return id >= 0 && id < STANDING_SIGNS.length && STANDING_SIGNS[id];
    }

    private static boolean isWallSign(int id) {
        return id >= 0 && id < WALL_SIGNS.length && WALL_SIGNS[id];
    }

    /**
     * 低 2 位四向朝向整体加 {@code delta}（模 4），其余位（开启、铰链、in_wall 等）原样保留。
     * <p>
     * Shifts the low two facing bits by {@code delta} modulo 4 and keeps every other bit.
     */
    private static int rotateFourWay(int meta, int delta) {
        return (meta + delta) & 0x3 | meta & ~0x3;
    }

    /**
     * 2..5 水平朝向按表旋转，0x8 按下位保留；竖直朝向原样返回。
     * <p>
     * Rotates the 2..5 horizontal facing with the table, keeping the 0x8 pressed bit; vertical
     * facings are returned unchanged.
     */
    private static int rotateFacing(int meta, int[] mapping) {
        final int extra = meta & 0x8;
        final int facing = meta & ~0x8;
        return facing >= 2 && facing <= 5 ? mapping[facing] | extra : meta;
    }

    /**
     * 活板门低 2 位按表旋转/镜像，上面位（上半、开启）保留。
     * <p>
     * Rotates or mirrors the trapdoor low two bits with the table, keeping the upper bits.
     */
    private static int rotateTrapdoor(int meta, int[] mapping) {
        return (meta & ~0x3) | mapping[meta & 0x3];
    }

    /**
     * 栅栏/玻璃板/铁栏的四向连接位按顺时针 90° 倍数轮转（N→E→S→W），低 4 位变种数据保留。
     * <p>
     * Rotates the fence/pane/bar four-way connection bits clockwise (N→E→S→W) by whole quarter
     * turns, keeping the variant/dye nibble.
     */
    private static int rotateThinConnections(int meta, int quarterTurns) {
        int flags = meta & CONNECTION_FLAGS;
        int rotated = switch (quarterTurns & 3) {
            case 1 -> flags << 1 | flags >>> 3;
            case 2 -> flags << 2 | flags >>> 2;
            case 3 -> flags << 3 | flags >>> 1;
            default -> flags;
        };
        return (meta & ~CONNECTION_FLAGS) | (rotated & CONNECTION_FLAGS);
    }

    /**
     * 墙的四个 2 位连接值与 post 位按顺时针 90° 倍数重排，墙材质（旧版 139 的低 4 位）保留。
     * <p>
     * Rearranges a wall's four two-bit connection values and post bit by whole clockwise quarter
     * turns, keeping the wall material (the low nibble of legacy id 139).
     */
    private static int rotateWallConnections(int id, int meta, int quarterTurns) {
        int shift = id == BlockID.STONE_WALL ? WALL_LEGACY_SHIFT : 0;
        int fields = meta >>> shift;
        int east = fields & 0x3;
        int north = fields >>> 2 & 0x3;
        int south = fields >>> 4 & 0x3;
        int west = fields >>> 6 & 0x3;
        int rotated = switch (quarterTurns & 3) {
            case 1 -> north | west << 2 | east << 4 | south << 6;
            case 2 -> west | south << 2 | north << 4 | east << 6;
            case 3 -> south | east << 2 | west << 4 | north << 6;
            default -> east | north << 2 | south << 4 | west << 6;
        };
        return (meta & ((1 << shift) - 1)) | ((fields & ~0xFF | rotated) << shift);
    }

    /**
     * 楼梯 0..7 共用映射：0=east、1=west、2=south、3=north，bit2 为倒置，更高位原样保留。
     * <p>
     * Shared stair mapping (0=east, 1=west, 2=south, 3=north, bit2 upside-down); higher bits are kept.
     */
    private static int rotateStairs(int meta, int[] mapping) {
        int facing = meta & 0x7;
        return (meta & ~0x7) | mapping[facing];
    }

    /**
     * 低 2 位是 S/W/N/E 水平索引的方块（营火、讲台、宝库、雕刻南瓜等）按 {@code delta} 旋转，其余位保留。
     * <p>
     * Rotates blocks whose low two bits are the S/W/N/E horizontal index (campfire, lectern, vault,
     * carved pumpkin, ...) by {@code delta} and keeps every other bit.
     */
    private static int rotateCardinal(int meta, int delta) {
        return (meta & ~0x3) | ((meta + delta) & 0x3);
    }

    private static boolean isCardinalFacing(int id) {
        return id == BlockID.CARVED_PUMPKIN || id == BlockID.DECORATED_POT
                || id == BlockID.CAMPFIRE_BLOCK || id == BlockID.SOUL_CAMPFIRE_BLOCK
                || id == BlockID.LECTERN || id == BlockID.VAULT
                || id == BlockID.LOOM || id == BlockID.GRINDSTONE;
    }

    private static boolean isFurnace(int id) {
        return id == BlockID.FURNACE || id == BlockID.BURNING_FURNACE
                || id == BlockID.BLAST_FURNACE || id == BlockID.LIT_BLAST_FURNACE
                || id == BlockID.SMOKER || id == BlockID.LIT_SMOKER;
    }

    private static int rotateFurnace(int meta, int[] mapping) {
        // 模板调色板中 0、1、6、7 也是朝北，熔炉没有竖直朝向。
        // Furnace states 0, 1, 6 and 7 also mean north in the template palette.
        int facing = meta & 7;
        return (meta & ~7) | mapping[facing >= 2 && facing <= 5 ? facing : 2];
    }

    /**
     * 方解石柱、玄武岩与铁链的 meta 0/1/2 = y/x/z；旋转 90° 交换 x/z，其余位保持。
     * <p>
     * Calcite pillar, basalt and chain use meta 0/1/2 for y/x/z; a quarter turn swaps x and z and keeps
     * the other values.
     */
    private static int rotatePillarAxis(int meta) {
        return switch (meta % 3) {
            case 1 -> 2;
            case 2 -> 1;
            default -> meta;
        };
    }

    private static boolean isXyzPillarAxis(int id) {
        return id == BlockID.CALCITE_PILLAR || id == BlockID.BASALT
                || id == BlockID.POLISHED_BASALT || id == BlockID.CHAIN_BLOCK
                || id == BlockID.STRIPPED_MANGROVE_LOG || id == BlockID.STRIPPED_MANGROVE_WOOD
                || id == BlockID.STRIPPED_CHERRY_LOG || id == BlockID.STRIPPED_CHERRY_WOOD
                || id == BlockID.STRIPPED_PALE_OAK_LOG || id == BlockID.STRIPPED_PALE_OAK_WOOD
                || id == BlockID.STRIPPED_POPLAR_LOG || id == BlockID.STRIPPED_POPLAR_WOOD
                || id == BlockID.STRIPPED_BAMBOO_BLOCK;
    }

    /**
     * 非去皮原木皮方块（含旧版 {@code WOOD_BARK}）用 bit4=X、bit5=Z；90° 旋转交换两位，去皮位保留。
     * <p>
     * Non-stripped wood blocks (including legacy {@code WOOD_BARK}) use bit 4 = X and bit 5 = Z; a
     * quarter turn swaps them and keeps the stripped bit.
     */
    private static int rotateWoodBarkAxis(int meta) {
        return (meta & 0x30) != 0 ? meta ^ 0x30 : meta;
    }

    private static boolean isWoodBarkAxis(int id) {
        return id == BlockID.WOOD_BARK || id == BlockID.MANGROVE_WOOD
                || id == BlockID.CHERRY_WOOD || id == BlockID.PALE_OAK_WOOD || id == BlockID.POPLAR_WOOD;
    }

    /**
     * 下界传送门旧版 meta：1=X 轴、2=Z 轴（{@code BlockNetherPortal.PortalBuilder}）；90° 旋转交换 x/z。
     * <p>
     * Legacy Nether portal meta: 1 = X axis and 2 = Z axis
     * ({@code BlockNetherPortal.PortalBuilder}); a quarter turn swaps x and z.
     */
    private static int rotatePortalAxis(int meta) {
        return switch (meta & 0x3) {
            case 1 -> 2 | (meta & ~0x3);
            case 2 -> 1 | (meta & ~0x3);
            default -> meta;
        };
    }

    public static int clockwise90(final int id, int meta) {
        if (BlockTypes.isStairs(id)) {
            return rotateStairs(meta, STAIRS_CLOCKWISE_90);
        }
        if (BlockTypes.isDoor(id)) {
            return (meta & 0x8) != 0 ? meta : rotateFourWay(meta, 1);
        }
        if (BlockTypes.isFenceGate(id)) {
            return rotateFourWay(meta, 1);
        }
        if (BlockTypes.isButton(id) || isWallSign(id)) {
            return rotateFacing(meta, FACING_CLOCKWISE_90);
        }
        if (isFurnace(id)) {
            return rotateFurnace(meta, FACING_CLOCKWISE_90);
        }
        if (BlockTypes.isTrapdoor(id)) {
            return rotateTrapdoor(meta, TRAPDOOR_CLOCKWISE_90);
        }
        if (BlockTypes.isWall(id)) {
            return rotateWallConnections(id, meta, 1);
        }
        if (BlockTypes.isFence(id) || BlockTypes.isThin(id)) {
            return rotateThinConnections(meta, 1);
        }
        if (isStandingSign(id)) {
            return (meta + 4) % 16;
        }
        if (isCardinalFacing(id)) {
            return rotateCardinal(meta, 1);
        }
        if (isXyzPillarAxis(id)) {
            return rotatePillarAxis(meta);
        }
        if (isWoodBarkAxis(id)) {
            return rotateWoodBarkAxis(meta);
        }
        switch (id) {
            case BlockID.TORCH:
            case BlockID.UNLIT_REDSTONE_TORCH:
            case BlockID.REDSTONE_TORCH:
                switch (meta) {
                    case 1 -> {
                        return 3;
                    }
                    case 2 -> {
                        return 4;
                    }
                    case 3 -> {
                        return 2;
                    }
                    case 4 -> {
                        return 1;
                    }
                }
                break;

            case BlockID.RAIL:
                switch (meta) {
                    case 6 -> {
                        return 7;
                    }
                    case 7 -> {
                        return 8;
                    }
                    case 8 -> {
                        return 9;
                    }
                    case 9 -> {
                        return 6;
                    }
                }

            case BlockID.POWERED_RAIL:
            case BlockID.DETECTOR_RAIL:
            case BlockID.ACTIVATOR_RAIL:
                switch (meta & 0x7) {
                    case 0 -> {
                        return 1 | meta & ~0x7;
                    }
                    case 1 -> {
                        return meta & ~0x7;
                    }
                    case 2 -> {
                        return 5 | meta & ~0x7;
                    }
                    case 3 -> {
                        return 4 | meta & ~0x7;
                    }
                    case 4 -> {
                        return 2 | meta & ~0x7;
                    }
                    case 5 -> {
                        return 3 | meta & ~0x7;
                    }
                }
                break;

            case BlockID.LEVER: {
                final int thrown = meta & 0x8;
                switch (meta & ~0x8) {
                    case 1 -> {
                        return 3 | thrown;
                    }
                    case 2 -> {
                        return 4 | thrown;
                    }
                    case 3 -> {
                        return 2 | thrown;
                    }
                    case 4 -> {
                        return 1 | thrown;
                    }
                    case 5 -> {
                        return 6 | thrown;
                    }
                    case 6 -> {
                        return 5 | thrown;
                    }
                    case 7 -> {
                        return thrown;
                    }
                    case 0 -> {
                        return 7 | thrown;
                    }
                }
                break;
            }

            case BlockID.END_PORTAL_FRAME:
            case BlockID.COCOA:
            case BlockID.TRIPWIRE_HOOK: {
                final int extra = meta & ~0x3;
                final int withoutFlags = meta & 0x3;
                switch (withoutFlags) {
                    case 0 -> {
                        return 1 | extra;
                    }
                    case 1 -> {
                        return 2 | extra;
                    }
                    case 2 -> {
                        return 3 | extra;
                    }
                    case 3 -> {
                        return extra;
                    }
                }
                break;
            }
            case BlockID.STANDING_BANNER:
                return (meta + 4) % 16;

            case BlockID.LADDER:
            case BlockID.WALL_BANNER:
            case BlockID.CHEST:
            case BlockID.ENDER_CHEST:
            case BlockID.TRAPPED_CHEST:
            case BlockID.HOPPER_BLOCK: {
                final int extra = meta & 0x8;
                final int withoutFlags = meta & ~0x8;
                switch (withoutFlags) {
                    case 2 -> {
                        return 5 | extra;
                    }
                    case 3 -> {
                        return 4 | extra;
                    }
                    case 4 -> {
                        return 2 | extra;
                    }
                    case 5 -> {
                        return 3 | extra;
                    }
                }
                break;
            }
            case BlockID.DISPENSER:
            case BlockID.DROPPER:
            case BlockID.END_ROD:
                final int dispPower = meta & 0x8;
                switch (meta & ~0x8) {
                    case 2 -> {
                        return 5 | dispPower;
                    }
                    case 3 -> {
                        return 4 | dispPower;
                    }
                    case 4 -> {
                        return 2 | dispPower;
                    }
                    case 5 -> {
                        return 3 | dispPower;
                    }
                }
                break;

            case BlockID.PUMPKIN:
            case BlockID.JACK_O_LANTERN:
                switch (meta) {
                    case 0 -> {
                        return 1;
                    }
                    case 1 -> {
                        return 2;
                    }
                    case 2 -> {
                        return 3;
                    }
                    case 3 -> {
                        return 0;
                    }
                }
                break;

            case BlockID.HAY_BALE:
            case BlockID.LOG:
            case BlockID.LOG2:
            case BlockID.QUARTZ_BLOCK:
            case BlockID.PURPUR_BLOCK:
            case BlockID.BONE_BLOCK:
            case BlockID.MANGROVE_LOG:
            case BlockID.CHERRY_LOG:
            case BlockID.PALE_OAK_LOG:
            case BlockID.POPLAR_LOG:
            case BlockID.BAMBOO_BLOCK:
                if (meta >= 4 && meta <= 11) meta ^= 0xc;
                break;

            case BlockID.UNPOWERED_COMPARATOR:
            case BlockID.POWERED_COMPARATOR:
            case BlockID.UNPOWERED_REPEATER:
            case BlockID.POWERED_REPEATER:
                final int dir = meta & 0x03;
                final int delay = meta - dir;
                switch (dir) {
                    case 0 -> {
                        return 1 | delay;
                    }
                    case 1 -> {
                        return 2 | delay;
                    }
                    case 2 -> {
                        return 3 | delay;
                    }
                    case 3 -> {
                        return delay;
                    }
                }
                break;

            case BlockID.PISTON:
            case BlockID.STICKY_PISTON:
            case BlockID.PISTON_HEAD:
            case BlockID.PISTON_HEAD_STICKY:
            case BlockID.BARREL:
            case 137: //BlockID.COMMAND_BLOCK
            case 188: //BlockID.REPEATING_COMMAND_BLOCK
            case 189: //BlockID.CHAIN_COMMAND_BLOCK
                final int rest = meta & ~0x7;
                switch (meta & 0x7) {
                    case 2 -> {
                        return 5 | rest;
                    }
                    case 3 -> {
                        return 4 | rest;
                    }
                    case 4 -> {
                        return 2 | rest;
                    }
                    case 5 -> {
                        return 3 | rest;
                    }
                }
                break;

            case BlockID.BROWN_MUSHROOM_BLOCK:
            case BlockID.RED_MUSHROOM_BLOCK:
                if (meta >= 10) return meta;
                return meta * 3 % 10;

            case BlockID.VINE:
                return (meta << 1 | meta >> 3) & 0xf;

            case BlockID.ANVIL:
                final int damage = meta & ~0x3;
                switch (meta & 0x3) {
                    case 0 -> {
                        return 3 | damage;
                    }
                    case 2 -> {
                        return 1 | damage;
                    }
                    case 1 -> {
                        return damage;
                    }
                    case 3 -> {
                        return 2 | damage;
                    }
                }
                break;

            case BlockID.BED_BLOCK:
                return meta & ~0x3 | meta + 1 & 0x3;

            case BlockID.OBSERVER: {
                final int powered = meta & 0x8;
                switch (meta & 0x7) {
                    case 2 -> {
                        return 5 | powered;
                    }
                    case 3 -> {
                        return 4 | powered;
                    }
                    case 4 -> {
                        return 2 | powered;
                    }
                    case 5 -> {
                        return 3 | powered;
                    }
                }
                break;
            }

            case BlockID.SKULL_BLOCK, BlockID.DRAGON_HEAD:
            case BlockID.PURPLE_GLAZED_TERRACOTTA:
            case BlockID.WHITE_GLAZED_TERRACOTTA:
            case BlockID.ORANGE_GLAZED_TERRACOTTA:
            case BlockID.MAGENTA_GLAZED_TERRACOTTA:
            case BlockID.LIGHT_BLUE_GLAZED_TERRACOTTA:
            case BlockID.YELLOW_GLAZED_TERRACOTTA:
            case BlockID.LIME_GLAZED_TERRACOTTA:
            case BlockID.PINK_GLAZED_TERRACOTTA:
            case BlockID.GRAY_GLAZED_TERRACOTTA:
            case BlockID.SILVER_GLAZED_TERRACOTTA:
            case BlockID.CYAN_GLAZED_TERRACOTTA:
            case BlockID.BLUE_GLAZED_TERRACOTTA:
            case BlockID.BROWN_GLAZED_TERRACOTTA:
            case BlockID.GREEN_GLAZED_TERRACOTTA:
            case BlockID.RED_GLAZED_TERRACOTTA:
            case BlockID.BLACK_GLAZED_TERRACOTTA:
                switch (meta) {
                    case 2 -> {
                        return 5;
                    }
                    case 3 -> {
                        return 4;
                    }
                    case 4 -> {
                        return 2;
                    }
                    case 5 -> {
                        return 3;
                    }
                }
                break;

            case BlockID.NETHER_PORTAL:
                return rotatePortalAxis(meta);

            case BlockID.ITEM_FRAME_BLOCK:
                switch (meta) {
                    case 0 -> {
                        return 2;
                    }
                    case 1 -> {
                        return 3;
                    }
                    case 2 -> {
                        return 1;
                    }
                    case 3 -> {
                        return 0;
                    }
                }
                break;

        }

        return meta;
    }

    public static int counterclockwise90(final int id, int meta) {
        if (BlockTypes.isStairs(id)) {
            return rotateStairs(meta, STAIRS_COUNTERCLOCKWISE_90);
        }
        if (BlockTypes.isDoor(id)) {
            return (meta & 0x8) != 0 ? meta : rotateFourWay(meta, 3);
        }
        if (BlockTypes.isFenceGate(id)) {
            return rotateFourWay(meta, 3);
        }
        if (BlockTypes.isButton(id) || isWallSign(id)) {
            return rotateFacing(meta, FACING_COUNTERCLOCKWISE_90);
        }
        if (isFurnace(id)) {
            return rotateFurnace(meta, FACING_COUNTERCLOCKWISE_90);
        }
        if (BlockTypes.isTrapdoor(id)) {
            return rotateTrapdoor(meta, TRAPDOOR_COUNTERCLOCKWISE_90);
        }
        if (BlockTypes.isWall(id)) {
            return rotateWallConnections(id, meta, 3);
        }
        if (BlockTypes.isFence(id) || BlockTypes.isThin(id)) {
            return rotateThinConnections(meta, 3);
        }
        if (isStandingSign(id)) {
            return (meta + 12) % 16;
        }
        if (isCardinalFacing(id)) {
            return rotateCardinal(meta, 3);
        }
        if (isXyzPillarAxis(id)) {
            return rotatePillarAxis(meta);
        }
        if (isWoodBarkAxis(id)) {
            return rotateWoodBarkAxis(meta);
        }
        switch (id) {
            case BlockID.TORCH:
            case BlockID.UNLIT_REDSTONE_TORCH:
            case BlockID.REDSTONE_TORCH:
                switch (meta) {
                    case 3 -> {
                        return 1;
                    }
                    case 4 -> {
                        return 2;
                    }
                    case 2 -> {
                        return 3;
                    }
                    case 1 -> {
                        return 4;
                    }
                }
                break;

            case BlockID.RAIL:
                switch (meta) {
                    case 7 -> {
                        return 6;
                    }
                    case 8 -> {
                        return 7;
                    }
                    case 9 -> {
                        return 8;
                    }
                    case 6 -> {
                        return 9;
                    }
                }

            case BlockID.POWERED_RAIL:
            case BlockID.DETECTOR_RAIL:
            case BlockID.ACTIVATOR_RAIL:
                final int power = meta & ~0x7;
                switch (meta & 0x7) {
                    case 1 -> {
                        return power;
                    }
                    case 0 -> {
                        return 1 | power;
                    }
                    case 5 -> {
                        return 2 | power;
                    }
                    case 4 -> {
                        return 3 | power;
                    }
                    case 2 -> {
                        return 4 | power;
                    }
                    case 3 -> {
                        return 5 | power;
                    }
                }
                break;

            case BlockID.LEVER: {
                final int thrown = meta & 0x8;
                switch (meta & ~0x8) {
                    case 3 -> {
                        return 1 | thrown;
                    }
                    case 4 -> {
                        return 2 | thrown;
                    }
                    case 2 -> {
                        return 3 | thrown;
                    }
                    case 1 -> {
                        return 4 | thrown;
                    }
                    case 6 -> {
                        return 5 | thrown;
                    }
                    case 5 -> {
                        return 6 | thrown;
                    }
                    case 0 -> {
                        return 7 | thrown;
                    }
                    case 7 -> {
                        return thrown;
                    }
                }
                break;
            }

            case BlockID.END_PORTAL_FRAME:
            case BlockID.COCOA:
            case BlockID.TRIPWIRE_HOOK: {
                final int extra = meta & ~0x3;
                final int withoutFlags = meta & 0x3;
                switch (withoutFlags) {
                    case 1 -> {
                        return extra;
                    }
                    case 2 -> {
                        return 1 | extra;
                    }
                    case 3 -> {
                        return 2 | extra;
                    }
                    case 0 -> {
                        return 3 | extra;
                    }
                }
                break;
            }
            case BlockID.STANDING_BANNER:
                return (meta + 12) % 16;

            case BlockID.LADDER:
            case BlockID.WALL_BANNER:
            case BlockID.CHEST:
            case BlockID.ENDER_CHEST:
            case BlockID.TRAPPED_CHEST:
            case BlockID.HOPPER_BLOCK: {
                final int extra = meta & 0x8;
                final int withoutFlags = meta & ~0x8;
                switch (withoutFlags) {
                    case 5 -> {
                        return 2 | extra;
                    }
                    case 4 -> {
                        return 3 | extra;
                    }
                    case 2 -> {
                        return 4 | extra;
                    }
                    case 3 -> {
                        return 5 | extra;
                    }
                }
                break;
            }
            case BlockID.DISPENSER:
            case BlockID.DROPPER:
            case BlockID.END_ROD:
                final int dispPower = meta & 0x8;
                switch (meta & ~0x8) {
                    case 5 -> {
                        return 2 | dispPower;
                    }
                    case 4 -> {
                        return 3 | dispPower;
                    }
                    case 2 -> {
                        return 4 | dispPower;
                    }
                    case 3 -> {
                        return 5 | dispPower;
                    }
                }
                break;
            case BlockID.PUMPKIN:
            case BlockID.JACK_O_LANTERN:
                switch (meta) {
                    case 1 -> {
                        return 0;
                    }
                    case 2 -> {
                        return 1;
                    }
                    case 3 -> {
                        return 2;
                    }
                    case 0 -> {
                        return 3;
                    }
                }
                break;
            case BlockID.HAY_BALE:
            case BlockID.LOG:
            case BlockID.LOG2:
            case BlockID.QUARTZ_BLOCK:
            case BlockID.PURPUR_BLOCK:
            case BlockID.BONE_BLOCK:
            case BlockID.MANGROVE_LOG:
            case BlockID.CHERRY_LOG:
            case BlockID.PALE_OAK_LOG:
            case BlockID.POPLAR_LOG:
            case BlockID.BAMBOO_BLOCK:
                if (meta >= 4 && meta <= 11) meta ^= 0xc;
                break;

            case BlockID.UNPOWERED_COMPARATOR:
            case BlockID.POWERED_COMPARATOR:
            case BlockID.UNPOWERED_REPEATER:
            case BlockID.POWERED_REPEATER:
                final int dir = meta & 0x03;
                final int delay = meta - dir;
                switch (dir) {
                    case 1 -> {
                        return delay;
                    }
                    case 2 -> {
                        return 1 | delay;
                    }
                    case 3 -> {
                        return 2 | delay;
                    }
                    case 0 -> {
                        return 3 | delay;
                    }
                }
                break;

            case BlockID.PISTON:
            case BlockID.STICKY_PISTON:
            case BlockID.PISTON_HEAD:
            case BlockID.PISTON_HEAD_STICKY:
            case BlockID.BARREL:
            case 137: //BlockID.COMMAND_BLOCK
            case 188: //BlockID.REPEATING_COMMAND_BLOCK
            case 189: //BlockID.CHAIN_COMMAND_BLOCK
                final int rest = meta & ~0x7;
                switch (meta & 0x7) {
                    case 5 -> {
                        return 2 | rest;
                    }
                    case 4 -> {
                        return 3 | rest;
                    }
                    case 2 -> {
                        return 4 | rest;
                    }
                    case 3 -> {
                        return 5 | rest;
                    }
                }
                break;

            case BlockID.BROWN_MUSHROOM_BLOCK:
            case BlockID.RED_MUSHROOM_BLOCK:
                if (meta >= 10) return meta;
                return meta * 7 % 10;

            case BlockID.VINE:
                return (meta >> 1 | meta << 3) & 0xf;

            case BlockID.ANVIL:
                final int damage = meta & ~0x3;
                switch (meta & 0x3) {
                    case 0 -> {
                        return 1 | damage;
                    }
                    case 2 -> {
                        return 3 | damage;
                    }
                    case 1 -> {
                        return 2 | damage;
                    }
                    case 3 -> {
                        return damage;
                    }
                }
                break;

            case BlockID.BED_BLOCK:
                return meta & ~0x3 | meta - 1 & 0x3;

            case BlockID.OBSERVER: {
                final int powered = meta & 0x8;
                switch (meta & 0x7) {
                    case 2 -> {
                        return 4 | powered;
                    }
                    case 3 -> {
                        return 5 | powered;
                    }
                    case 4 -> {
                        return 3 | powered;
                    }
                    case 5 -> {
                        return 2 | powered;
                    }
                }
                break;
            }

            case BlockID.SKULL_BLOCK, BlockID.DRAGON_HEAD:
            case BlockID.PURPLE_GLAZED_TERRACOTTA:
            case BlockID.WHITE_GLAZED_TERRACOTTA:
            case BlockID.ORANGE_GLAZED_TERRACOTTA:
            case BlockID.MAGENTA_GLAZED_TERRACOTTA:
            case BlockID.LIGHT_BLUE_GLAZED_TERRACOTTA:
            case BlockID.YELLOW_GLAZED_TERRACOTTA:
            case BlockID.LIME_GLAZED_TERRACOTTA:
            case BlockID.PINK_GLAZED_TERRACOTTA:
            case BlockID.GRAY_GLAZED_TERRACOTTA:
            case BlockID.SILVER_GLAZED_TERRACOTTA:
            case BlockID.CYAN_GLAZED_TERRACOTTA:
            case BlockID.BLUE_GLAZED_TERRACOTTA:
            case BlockID.BROWN_GLAZED_TERRACOTTA:
            case BlockID.GREEN_GLAZED_TERRACOTTA:
            case BlockID.RED_GLAZED_TERRACOTTA:
            case BlockID.BLACK_GLAZED_TERRACOTTA:
                switch (meta) {
                    case 2 -> {
                        return 4;
                    }
                    case 3 -> {
                        return 5;
                    }
                    case 4 -> {
                        return 3;
                    }
                    case 5 -> {
                        return 2;
                    }
                }
                break;

            case BlockID.NETHER_PORTAL:
                return rotatePortalAxis(meta);

            case BlockID.ITEM_FRAME_BLOCK:
                switch (meta) {
                    case 0 -> {
                        return 3;
                    }
                    case 1 -> {
                        return 2;
                    }
                    case 2 -> {
                        return 0;
                    }
                    case 3 -> {
                        return 1;
                    }
                }
                break;

        }

        return meta;
    }

    public static int clockwise180(final int id, final int meta) {
        if (BlockTypes.isStairs(id)) {
            return rotateStairs(meta, STAIRS_CLOCKWISE_180);
        }
        if (BlockTypes.isDoor(id)) {
            return (meta & 0x8) != 0 ? meta : rotateFourWay(meta, 2);
        }
        if (BlockTypes.isFenceGate(id)) {
            return rotateFourWay(meta, 2);
        }
        if (BlockTypes.isButton(id) || isWallSign(id)) {
            return rotateFacing(meta, FACING_CLOCKWISE_180);
        }
        if (isFurnace(id)) {
            return rotateFurnace(meta, FACING_CLOCKWISE_180);
        }
        if (BlockTypes.isTrapdoor(id)) {
            return rotateTrapdoor(meta, TRAPDOOR_CLOCKWISE_180);
        }
        if (BlockTypes.isWall(id)) {
            return rotateWallConnections(id, meta, 2);
        }
        if (BlockTypes.isFence(id) || BlockTypes.isThin(id)) {
            return rotateThinConnections(meta, 2);
        }
        if (isStandingSign(id)) {
            return (meta + 8) % 16;
        }
        if (isCardinalFacing(id)) {
            return rotateCardinal(meta, 2);
        }
        switch (id) {
            case BlockID.TORCH:
            case BlockID.UNLIT_REDSTONE_TORCH:
            case BlockID.REDSTONE_TORCH:
                switch (meta) {
                    case 1 -> {
                        return 2;
                    }
                    case 2 -> {
                        return 1;
                    }
                    case 3 -> {
                        return 4;
                    }
                    case 4 -> {
                        return 3;
                    }
                    // 5 is vertical
                }
                break;

            case BlockID.RAIL:
                switch (meta) {
                    case 6 -> {
                        return 8;
                    }
                    case 7 -> {
                        return 9;
                    }
                    case 8 -> {
                        return 6;
                    }
                    case 9 -> {
                        return 7;
                    }
                }


            case BlockID.POWERED_RAIL:
            case BlockID.DETECTOR_RAIL:
            case BlockID.ACTIVATOR_RAIL:
                switch (meta & 0x7) {
                    case 0 -> {
                        return meta & ~0x7;
                    }
                    case 1 -> {
                        return 1 | meta & ~0x7;
                    }
                    case 2 -> {
                        return 3 | meta & ~0x7;
                    }
                    case 3 -> {
                        return 2 | meta & ~0x7;
                    }
                    case 4 -> {
                        return 5 | meta & ~0x7;
					}
					case 5 -> {
						return 4 | meta & ~0x7;
					}
				}
				break;

			case BlockID.LEVER: {
				final int thrown = meta & 0x8;
				switch (meta & ~0x8) {
					case 1 -> {
						return 2 | thrown;
					}
					case 2 -> {
						return 1 | thrown;
					}
					case 3 -> {
						return 4 | thrown;
					}
					case 4 -> {
						return 3 | thrown;
					}
					case 5 -> {
						return 5 | thrown;
					}
					case 6 -> {
						return 6 | thrown;
					}
					case 7 -> {
						return 7 | thrown;
					}
					case 0 -> {
						return thrown;
					}
				}
				break;
			}

			case BlockID.END_PORTAL_FRAME:
			case BlockID.COCOA:
			case BlockID.TRIPWIRE_HOOK: {
				final int extra = meta & ~0x3;
				final int withoutFlags = meta & 0x3;
				switch (withoutFlags) {
					case 0 -> {
						return 2 | extra;
					}
					case 1 -> {
						return 3 | extra;
					}
					case 2 -> {
						return extra;
					}
					case 3 -> {
						return 1 | extra;
					}
				}
				break;
			}
			case BlockID.STANDING_BANNER:
				return (meta + 8) % 16;

			case BlockID.LADDER:
			case BlockID.WALL_BANNER:
			case BlockID.CHEST:
			case BlockID.ENDER_CHEST:
			case BlockID.TRAPPED_CHEST:
			case BlockID.HOPPER_BLOCK: {
				final int extra = meta & 0x8;
				final int withoutFlags = meta & ~0x8;
				switch (withoutFlags) {
					case 2 -> {
						return 3 | extra;
					}
					case 3 -> {
						return 2 | extra;
					}
					case 4 -> {
						return 5 | extra;
					}
					case 5 -> {
						return 4 | extra;
					}
				}
				break;
			}
			case BlockID.DISPENSER:
			case BlockID.DROPPER:
			case BlockID.END_ROD:
				final int dispPower = meta & 0x8;
				switch (meta & ~0x8) {
					case 2 -> {
						return 3 | dispPower;
					}
					case 3 -> {
						return 2 | dispPower;
					}
					case 4 -> {
						return 5 | dispPower;
					}
					case 5 -> {
						return 4 | dispPower;
					}
				}
				break;

			case BlockID.PUMPKIN:
			case BlockID.JACK_O_LANTERN:
				switch (meta) {
					case 0 -> {
						return 2;
					}
					case 1 -> {
						return 3;
					}
					case 2 -> {
						return 0;
					}
					case 3 -> {
						return 1;
					}
				}
				break;

			case BlockID.HAY_BALE:
			case BlockID.LOG:
			case BlockID.LOG2:
			case BlockID.QUARTZ_BLOCK:
			case BlockID.PURPUR_BLOCK:
			case BlockID.BONE_BLOCK, BlockID.NETHER_PORTAL:
				break;

			case BlockID.UNPOWERED_COMPARATOR:
			case BlockID.POWERED_COMPARATOR:
			case BlockID.UNPOWERED_REPEATER:
			case BlockID.POWERED_REPEATER:
				final int dir = meta & 0x03;
				final int delay = meta - dir;
				switch (dir) {
					case 0 -> {
						return 2 | delay;
					}
					case 1 -> {
						return 3 | delay;
					}
					case 2 -> {
						return delay;
					}
					case 3 -> {
						return 1 | delay;
					}
				}
				break;

			case BlockID.PISTON:
			case BlockID.STICKY_PISTON:
			case BlockID.PISTON_HEAD:
			case BlockID.PISTON_HEAD_STICKY:
			case BlockID.BARREL:
			case 137: //BlockID.COMMAND_BLOCK
			case 188: //BlockID.REPEATING_COMMAND_BLOCK
			case 189: //BlockID.CHAIN_COMMAND_BLOCK
				final int rest = meta & ~0x7;
				switch (meta & 0x7) {
					case 2 -> {
						return 3 | rest;
					}
					case 3 -> {
						return 2 | rest;
					}
					case 4 -> {
						return 5 | rest;
					}
					case 5 -> {
						return 4 | rest;
					}
				}
				break;

			case BlockID.BROWN_MUSHROOM_BLOCK:
			case BlockID.RED_MUSHROOM_BLOCK:
				if (meta >= 10) return meta;
				return meta * 9 % 10;

			case BlockID.VINE:
				return (meta << 2 | meta >> 2) & 0xf;

			case BlockID.ANVIL:
				final int damage = meta & ~0x3;
				switch (meta & 0x3) {
					case 0 -> {
						return 2 | damage;
					}
					case 2 -> {
						return damage;
					}
					case 1 -> {
						return 3 | damage;
					}
					case 3 -> {
						return 1 | damage;
					}
				}
				break;

			case BlockID.BED_BLOCK:
				return meta & ~0x3 | meta + 2 & 0x3;

			case BlockID.OBSERVER: {
				final int powered = meta & 0x8;
				switch (meta & 0x7) {
					case 2 -> {
						return 3 | powered;
					}
					case 3 -> {
						return 2 | powered;
					}
					case 4 -> {
						return 5 | powered;
					}
					case 5 -> {
						return 4 | powered;
					}
				}
				break;
			}

			case BlockID.SKULL_BLOCK, BlockID.DRAGON_HEAD:
			case BlockID.PURPLE_GLAZED_TERRACOTTA:
			case BlockID.WHITE_GLAZED_TERRACOTTA:
			case BlockID.ORANGE_GLAZED_TERRACOTTA:
			case BlockID.MAGENTA_GLAZED_TERRACOTTA:
			case BlockID.LIGHT_BLUE_GLAZED_TERRACOTTA:
			case BlockID.YELLOW_GLAZED_TERRACOTTA:
			case BlockID.LIME_GLAZED_TERRACOTTA:
			case BlockID.PINK_GLAZED_TERRACOTTA:
			case BlockID.GRAY_GLAZED_TERRACOTTA:
			case BlockID.SILVER_GLAZED_TERRACOTTA:
			case BlockID.CYAN_GLAZED_TERRACOTTA:
			case BlockID.BLUE_GLAZED_TERRACOTTA:
			case BlockID.BROWN_GLAZED_TERRACOTTA:
			case BlockID.GREEN_GLAZED_TERRACOTTA:
			case BlockID.RED_GLAZED_TERRACOTTA:
			case BlockID.BLACK_GLAZED_TERRACOTTA:
				switch (meta) {
					case 2 -> {
						return 3;
					}
					case 3 -> {
						return 2;
					}
					case 4 -> {
						return 5;
					}
					case 5 -> {
						return 4;
					}
				}
				break;

			case BlockID.ITEM_FRAME_BLOCK:
				switch (meta) {
					case 0 -> {
						return 1;
					}
					case 1 -> {
						return 0;
					}
					case 2 -> {
						return 3;
					}
					case 3 -> {
						return 2;
					}
				}
				break;

		}

		return meta;
	}

    /**
     * 沿 X 轴镜像（东西互换）后的旧版 meta；先镜像后旋转，与坐标变换顺序一致。
     * <p>
     * Legacy metadata after mirroring across the X axis (east/west swap); mirror first then rotate,
     * matching the coordinate transform order.
     */
    public static int mirrorX(final int id, int meta) {
        return mirror(id, meta, MIRROR_X);
    }

    /**
     * 沿 Z 轴镜像（南北互换）后的旧版 meta。
     * <p>
     * Legacy metadata after mirroring across the Z axis (north/south swap).
     */
    public static int mirrorZ(final int id, int meta) {
        return mirror(id, meta, MIRROR_Z);
    }

    /**
     * 水平朝向位于被翻转轴上时等价于转 180°，否则不变；铁轨曲线、门轴、告示牌角度、活板门、藤蔓附着位
     * 以及栅栏/玻璃板/铁栏连接位与墙连接值单独处理。
     * <p>
     * A horizontal facing on the flipped axis is a 180° turn, otherwise unchanged; rail curves, door
     * hinges, sign rotations, trapdoors, vine attachments, fence/pane/bar connection bits and wall
     * connection values are handled separately. Mushroom blocks have no verified mirror mapping and
     * keep their meta.
     */
    private static int mirror(final int id, int meta, int axis) {
        if (BlockTypes.isStairs(id)) {
            boolean onAxis = (meta & 0x2) == 0 ? axis == MIRROR_X : axis == MIRROR_Z;
            if (!onAxis) {
                return meta;
            }
            int corner = (meta & BlockStairs.CORNER_MASK) >> BlockStairs.CORNER_SHIFT;
            int mirroredCorner = mirrorStairCorner(corner, axis);
            return clockwise180(id, meta) & ~BlockStairs.CORNER_MASK
                    | mirroredCorner << BlockStairs.CORNER_SHIFT;
        }
        if (isStandingSign(id)) {
            // ground_sign_direction 0..15：沿 X 轴反射为 -r，沿 Z 轴反射为 8-r
            // ground_sign_direction 0..15: an X reflection is -r and a Z reflection is 8-r
            return axis == MIRROR_X ? (16 - meta) & 0xf : (8 - meta) & 0xf;
        }
        if (BlockTypes.isWall(id)) {
            return mirrorWallConnections(id, meta, axis);
        }
        if (BlockTypes.isFence(id) || BlockTypes.isThin(id)) {
            return mirrorThinConnections(meta, axis);
        }
        switch (id) {
            case BlockID.RAIL:
                if (axis == MIRROR_X) {
                    return switch (meta) {
                        case 2 -> 3;
                        case 3 -> 2;
                        case 6 -> 7;
                        case 7 -> 6;
                        case 8 -> 9;
                        case 9 -> 8;
                        default -> meta;
                    };
                }
                return switch (meta) {
                    case 4 -> 5;
                    case 5 -> 4;
                    case 6 -> 9;
                    case 7 -> 8;
                    case 8 -> 7;
                    case 9 -> 6;
                    default -> meta;
                };
            case BlockID.POWERED_RAIL:
            case BlockID.DETECTOR_RAIL:
            case BlockID.ACTIVATOR_RAIL: {
                int power = meta & 0x8;
                int direction = meta & 0x7;
                if (axis == MIRROR_X) {
                    direction = switch (direction) {
                        case 2 -> 3;
                        case 3 -> 2;
                        default -> direction;
                    };
                } else {
                    direction = switch (direction) {
                        case 4 -> 5;
                        case 5 -> 4;
                        default -> direction;
                    };
                }
                return power | direction;
            }
            case BlockID.STANDING_BANNER:
                // ground_sign_direction 0..15：沿 X 轴反射为 -r，沿 Z 轴反射为 8-r
                // ground_sign_direction 0..15: an X reflection is -r and a Z reflection is 8-r
                return axis == MIRROR_X ? (16 - meta) & 0xf : (8 - meta) & 0xf;
            case BlockID.VINE:
                // 附着位：1=south、2=west、4=north、8=east
                // Attachment bits: 1=south, 2=west, 4=north, 8=east
                return axis == MIRROR_X
                        ? (meta & 0x5) | ((meta & 0x2) << 2) | ((meta & 0x8) >> 2)
                        : (meta & 0xA) | ((meta & 0x1) << 2) | ((meta & 0x4) >> 2);
            default:
                break;
        }
        if (BlockTypes.isDoor(id)) {
            int result = meta;
            if (cardinalAxis(meta & 0x3) == axis) {
                result = (meta & ~0x3) | ((meta + 2) & 0x3);
            }
            // 反射总会交换门的左右轴，与原版 Mirror 对 HINGE 的 cycle 一致
            // A reflection always swaps the door hinge side, matching vanilla Mirror's HINGE cycle
            return result ^ 0x10;
        }
        if (BlockTypes.isFenceGate(id) || isCardinalFacing(id)) {
            return cardinalAxis(meta & 0x3) == axis ? (meta & ~0x3) | ((meta + 2) & 0x3) : meta;
        }
        if (BlockTypes.isTrapdoor(id)) {
            return rotateTrapdoor(meta, axis == MIRROR_X ? TRAPDOOR_MIRROR_X : TRAPDOOR_MIRROR_Z);
        }
        if (facingAxis(id, meta) != axis) {
            return meta;
        }
        return clockwise180(id, meta);
    }

    /**
     * 该方块当前水平朝向所在的轴：1=X（东西）、2=Z（南北）、0=不适用。
     * <p>
     * Axis of the block's current horizontal facing: 1 = X (east/west), 2 = Z (north/south),
     * 0 = not applicable.
     */
    private static int facingAxis(int id, int meta) {
        if (isFurnace(id)) {
            int facing = meta & 7;
            return facing == 4 || facing == 5 ? MIRROR_X : MIRROR_Z;
        }
        if (BlockTypes.isButton(id) || isWallSign(id)) {
            return switch (meta & 0x7) {
                case 4, 5 -> MIRROR_X;
                case 2, 3 -> MIRROR_Z;
                default -> 0;
            };
        }
        switch (id) {
            case BlockID.TORCH:
            case BlockID.UNLIT_REDSTONE_TORCH:
            case BlockID.REDSTONE_TORCH:
                return switch (meta) {
                    case 1, 2 -> MIRROR_X;
                    case 3, 4 -> MIRROR_Z;
                    default -> 0;
                };
            case BlockID.LADDER:
            case BlockID.WALL_BANNER:
            case BlockID.CHEST:
            case BlockID.ENDER_CHEST:
            case BlockID.TRAPPED_CHEST:
            case BlockID.HOPPER_BLOCK:
            case BlockID.DISPENSER:
            case BlockID.DROPPER:
            case BlockID.END_ROD:
            case BlockID.PISTON:
            case BlockID.STICKY_PISTON:
            case BlockID.PISTON_HEAD:
            case BlockID.PISTON_HEAD_STICKY:
            case BlockID.BARREL:
            case 137: //BlockID.COMMAND_BLOCK
            case 188: //BlockID.REPEATING_COMMAND_BLOCK
            case 189: //BlockID.CHAIN_COMMAND_BLOCK
            case BlockID.SKULL_BLOCK, BlockID.DRAGON_HEAD:
            case BlockID.PURPLE_GLAZED_TERRACOTTA:
            case BlockID.WHITE_GLAZED_TERRACOTTA:
            case BlockID.ORANGE_GLAZED_TERRACOTTA:
            case BlockID.MAGENTA_GLAZED_TERRACOTTA:
            case BlockID.LIGHT_BLUE_GLAZED_TERRACOTTA:
            case BlockID.YELLOW_GLAZED_TERRACOTTA:
            case BlockID.LIME_GLAZED_TERRACOTTA:
            case BlockID.PINK_GLAZED_TERRACOTTA:
            case BlockID.GRAY_GLAZED_TERRACOTTA:
            case BlockID.SILVER_GLAZED_TERRACOTTA:
            case BlockID.CYAN_GLAZED_TERRACOTTA:
            case BlockID.BLUE_GLAZED_TERRACOTTA:
            case BlockID.BROWN_GLAZED_TERRACOTTA:
            case BlockID.GREEN_GLAZED_TERRACOTTA:
            case BlockID.RED_GLAZED_TERRACOTTA:
            case BlockID.BLACK_GLAZED_TERRACOTTA:
            case BlockID.OBSERVER:
                return switch (meta & 0x7) {
                    case 4, 5 -> MIRROR_X;
                    case 2, 3 -> MIRROR_Z;
                    default -> 0;
                };
            case BlockID.LEVER:
                return switch (meta & 0x7) {
                    case 1, 2 -> MIRROR_X;
                    case 3, 4 -> MIRROR_Z;
                    default -> 0;
                };
            case BlockID.END_PORTAL_FRAME:
            case BlockID.COCOA:
            case BlockID.TRIPWIRE_HOOK:
                return cardinalAxis(meta & 0x3);
            case BlockID.ITEM_FRAME_BLOCK:
                return switch (meta & 0x3) {
                    case 0, 1 -> MIRROR_X; // 0=west、1=east
                    default -> MIRROR_Z;
                };
            default:
                break;
        }
        switch (id) {
            case BlockID.ANVIL:
            case BlockID.BED_BLOCK:
            case BlockID.PUMPKIN:
            case BlockID.JACK_O_LANTERN:
            case BlockID.UNPOWERED_COMPARATOR:
            case BlockID.POWERED_COMPARATOR:
            case BlockID.UNPOWERED_REPEATER:
            case BlockID.POWERED_REPEATER:
                return cardinalAxis(meta & 0x3);
            default:
                return 0;
        }
    }

    /**
     * 楼梯 corner 位随镜像翻转：JE 沿 X（FRONT_BACK）只翻 outer，沿 Z（LEFT_RIGHT）翻 inner 与 outer。
     * <p>
     * Stair corner bits follow the mirror: JE's X mirror (FRONT_BACK) only swaps outer shapes while its
     * Z mirror (LEFT_RIGHT) swaps inner and outer shapes.
     */
    private static int mirrorStairCorner(int corner, int axis) {
        if (axis == MIRROR_X) {
            return switch (corner) {
                case BlockStairs.CORNER_OUTER_LEFT -> BlockStairs.CORNER_OUTER_RIGHT;
                case BlockStairs.CORNER_OUTER_RIGHT -> BlockStairs.CORNER_OUTER_LEFT;
                default -> corner;
            };
        }
        return switch (corner) {
            case BlockStairs.CORNER_INNER_LEFT -> BlockStairs.CORNER_INNER_RIGHT;
            case BlockStairs.CORNER_INNER_RIGHT -> BlockStairs.CORNER_INNER_LEFT;
            case BlockStairs.CORNER_OUTER_LEFT -> BlockStairs.CORNER_OUTER_RIGHT;
            case BlockStairs.CORNER_OUTER_RIGHT -> BlockStairs.CORNER_OUTER_LEFT;
            default -> corner;
        };
    }

    /**
     * 栅栏/玻璃板/铁栏连接位镜像：X 轴互换东西，Z 轴互换南北，低 4 位变种数据保留。
     * <p>
     * Mirrors the fence/pane/bar connection bits: the X axis swaps east/west and the Z axis
     * swaps north/south, keeping the variant/dye nibble.
     */
    private static int mirrorThinConnections(int meta, int axis) {
        int flags = meta & CONNECTION_FLAGS;
        int mirrored;
        if (axis == MIRROR_X) {
            mirrored = (flags & (CONNECTION_NORTH | CONNECTION_SOUTH))
                    | (flags & CONNECTION_EAST) << 2
                    | (flags & CONNECTION_WEST) >>> 2;
        } else {
            mirrored = (flags & (CONNECTION_EAST | CONNECTION_WEST))
                    | (flags & CONNECTION_NORTH) << 2
                    | (flags & CONNECTION_SOUTH) >>> 2;
        }
        return (meta & ~CONNECTION_FLAGS) | mirrored;
    }

    /**
     * 墙连接值镜像：X 轴互换东西，Z 轴互换南北，post 位与墙材质均保留。
     * <p>
     * Mirrors the wall connection values: the X axis swaps east/west and the Z axis swaps
     * north/south, keeping the post bit and the wall material.
     */
    private static int mirrorWallConnections(int id, int meta, int axis) {
        int shift = id == BlockID.STONE_WALL ? WALL_LEGACY_SHIFT : 0;
        int fields = meta >>> shift;
        int east = fields & 0x3;
        int north = fields >>> 2 & 0x3;
        int south = fields >>> 4 & 0x3;
        int west = fields >>> 6 & 0x3;
        int mirrored = axis == MIRROR_X
                ? west | north << 2 | south << 4 | east << 6
                : east | south << 2 | north << 4 | west << 6;
        return (meta & ((1 << shift) - 1)) | ((fields & ~0xFF | mirrored) << shift);
    }

    /**
     * 0=south、1=west、2=north、3=east 的四向朝向：1/3 在 X 轴，0/2 在 Z 轴。
     * <p>
     * Four-way facing in S/W/N/E order: 1/3 lie on the X axis and 0/2 on the Z axis.
     */
    private static int cardinalAxis(int cardinal) {
        return switch (cardinal) {
            case 1, 3 -> MIRROR_X;
            default -> MIRROR_Z;
        };
    }
}
