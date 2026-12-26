package cn.nukkit.level.generator.object.mushroom;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockFungus;
import cn.nukkit.level.Level;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

import static cn.nukkit.block.BlockID.*;

/**
 * 收集骨粉催生的巨型菌方块，供插件在生成前审查。
 * <p>
 * Stages bone-meal-grown huge fungi for plugin review.
 */
public final class HugeFungus {
    // BDS 1.26.71.1 样本中，粗柄按株统计，斜角按格统计。
    // BDS 1.26.71.1 estimates per fungus and per corner block, respectively.
    private static final float THICK_STEM_CHANCE = 38f / 716;
    private static final float THICK_STEM_CORNER_CHANCE = 214f / 1812;

    private final Level level;
    private final BlockVector3 origin;
    private final RandomGenerator random;
    private final int stem;
    private final int wart;
    private final Map<BlockVector3, Block> blocks = new LinkedHashMap<>();

    private HugeFungus(BlockFungus fungus, RandomGenerator random) {
        this.level = fungus.getLevel();
        this.origin = fungus.asBlockVector3();
        this.random = random;
        boolean crimson = fungus.getId() == CRIMSON_FUNGUS;
        this.stem = crimson ? CRIMSON_STEM : WARPED_STEM;
        this.wart = crimson ? BLOCK_NETHER_WART_BLOCK : WARPED_WART_BLOCK;
    }

    public static List<Block> generate(BlockFungus fungus, RandomGenerator random) {
        int height = random.nextInt(4, 14);
        if (random.nextInt(12) == 0) {
            height *= 2;
        }
        // BDS requires one block of headroom above the cap, even for a doubled stem.
        if (fungus.getFloorY() + height + 1 > fungus.getLevel().getMaxBlockY()) {
            return List.of();
        }
        HugeFungus shape = new HugeFungus(fungus, random);
        int bottom = Math.max(0, height - 5 - random.nextInt(1 + height / 3));
        shape.placeStem(shape.origin, height);
        if (random.nextFloat() < THICK_STEM_CHANCE) {
            for (BlockFace face : BlockFace.Plane.HORIZONTAL) {
                BlockVector3 side = shape.origin.getSide(face);
                shape.placeStem(side, height);
                shape.placeStem(side.getSide(face.rotateY()), height);
            }
        }
        for (int dy = bottom; dy <= height; dy++) {
            shape.placeLayer(dy, bottom, height);
        }
        return new ArrayList<>(shape.blocks.values());
    }

    private void placeStem(BlockVector3 base, int height) {
        boolean corner = base.x != origin.x && base.z != origin.z;
        for (int dy = 0; dy < height; dy++) {
            if (corner && random.nextFloat() >= THICK_STEM_CORNER_CHANCE) continue;
            Block target = blockAt(base.up(dy));
            if (target != null && canReplace(target, stem)) {
                put(target, stem);
            }
        }
    }

    public static boolean canReplace(Block target, int newId) {
        if (target.canBeReplaced()) return true;
        if (newId != CRIMSON_STEM && newId != WARPED_STEM) return false;

        return switch (target.getId()) {
            case RED_FLOWER, TORCHFLOWER, WITHER_ROSE,
                    SUGARCANE_BLOCK, PUMPKIN_STEM, MELON_STEM, LILY_PAD, NETHER_WART_BLOCK,
                    COCOA, CARROT_BLOCK, POTATO_BLOCK, CHORUS_PLANT, CHORUS_FLOWER, TORCHFLOWER_CROP,
                    PITCHER_CROP, BEETROOT_BLOCK, SWEET_BERRY_BUSH, CRIMSON_FUNGUS, WARPED_FUNGUS,
                    WEEPING_VINES, TWISTING_VINES, CAVE_VINES, CAVE_VINES_BODY_WITH_BERRIES,
                    CAVE_VINES_HEAD_WITH_BERRIES, SPORE_BLOSSOM,
                    PINK_PETALS, WILDFLOWERS, BIG_DRIPLEAF, SMALL_DRIPLEAF -> true;
            default -> false;
        };
    }

    private void placeLayer(int dy, int bottom, int height) {
        int radius = dy < height - random.nextInt(3) ? 2 : 1;
        if (height - bottom > 8 && dy < bottom + 4) {
            radius = 3;
        }
        boolean fringe = dy < bottom + 3;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                Block target = blockAt(origin.add(dx, dy, dz));
                if (target == null || !target.canBeReplaced()) continue;

                boolean edgeX = Math.abs(dx) == radius;
                boolean edgeZ = Math.abs(dz) == radius;
                boolean inside = dy != height && !edgeX && !edgeZ;
                if (!fringe) {
                    placeCapBlock(target, inside, edgeX && edgeZ);
                } else if (!inside) {
                    placeFringe(target);
                }
            }
        }
    }

    private void placeFringe(Block target) {
        Block below = blockAt(target.asBlockVector3().down());
        if (below != null && below.getId() == wart) {
            put(target, wart);
        } else if (random.nextFloat() < 0.15f) {
            put(target, wart);
            if (wart == BLOCK_NETHER_WART_BLOCK && random.nextInt(11) == 0) {
                placeVines(target);
            }
        }
    }

    private void placeCapBlock(Block target, boolean inside, boolean corner) {
        float lightChance = inside ? 0.1f : corner ? 0.01f : 0.0005f;
        float wartChance = inside ? 0.2f : corner ? 0.7f : 0.98f;
        if (random.nextFloat() < lightChance) {
            put(target, SHROOMLIGHT);
        } else if (random.nextFloat() < wartChance) {
            put(target, wart);
            float vineChance = inside ? 0.1f : corner ? 0.083f : 0.07f;
            if (random.nextFloat() < vineChance && wart == BLOCK_NETHER_WART_BLOCK) {
                placeVines(target);
            }
        }
    }

    private void placeVines(Block cap) {
        BlockVector3 pos = cap.asBlockVector3().down();
        Block target = blockAt(pos);
        if (target == null || !target.isAir()) return;

        int length = random.nextInt(1, 6);
        if (random.nextInt(7) == 0) length *= 2;
        for (int i = 0; i <= length; i++) {
            int age = random.nextInt(23, 25);
            blocks.put(pos, Block.get(WEEPING_VINES, age, target));
            if (i == length) break;
            pos = pos.down();
            target = blockAt(pos);
            if (target == null || !target.isAir()) break;
        }
    }

    private Block blockAt(BlockVector3 pos) {
        Block planned = blocks.get(pos);
        if (planned != null) return planned;
        if (pos.y < level.getMinBlockY() || pos.y > level.getMaxBlockY()) return null;
        var chunk = level.getChunkIfLoaded(pos.x >> 4, pos.z >> 4);
        if (chunk == null || !chunk.isGenerated()) return null;
        return level.getBlock(pos.x, pos.y, pos.z, 0);
    }

    private void put(Block target, int id) {
        blocks.put(target.asBlockVector3(), Block.get(id, 0, target));
    }
}
