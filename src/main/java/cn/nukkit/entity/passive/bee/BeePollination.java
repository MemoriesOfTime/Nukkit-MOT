package cn.nukkit.entity.passive.bee;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockCrops;
import cn.nukkit.block.BlockDoublePlant;
import cn.nukkit.block.BlockID;
import cn.nukkit.entity.EntityFlying;
import cn.nukkit.entity.passive.EntityBee;
import cn.nukkit.entity.route.FlightPath;
import cn.nukkit.event.block.BlockGrowEvent;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.particle.BoneMealParticle;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.Vector3;

import java.util.HashMap;
import java.util.Map;

public final class BeePollination {
    private BeePollination() {
    }

    public static boolean isFlower(int id, int meta) {
        return switch (id) {
            case BlockID.DANDELION, BlockID.RED_FLOWER, BlockID.WITHER_ROSE, BlockID.FLOWERING_AZALEA,
                    BlockID.AZALEA_LEAVES_FLOWERED, BlockID.MANGROVE_PROPAGULE, BlockID.PITCHER_PLANT,
                    BlockID.TORCHFLOWER, BlockID.CHERRY_LEAVES, BlockID.PINK_PETALS, BlockID.WILDFLOWERS,
                    BlockID.CACTUS_FLOWER, BlockID.CHORUS_FLOWER, BlockID.SPORE_BLOSSOM, BlockID.OPEN_EYEBLOSSOM -> true;
            case BlockID.DOUBLE_PLANT -> switch (meta & 7) {
                case BlockDoublePlant.SUNFLOWER, BlockDoublePlant.LILAC,
                        BlockDoublePlant.ROSE_BUSH, BlockDoublePlant.PEONY -> true;
                default -> false;
            };
            default -> false;
        };
    }

    public static FlightPath findFlower(EntityFlying bee) {
        Map<BlockVector3, Vector3> flowers = new HashMap<>();
        BlockVector3 column = bee.asBlockVector3();
        for (column.x = bee.getFloorX() - 6; column.x <= bee.getFloorX() + 6; column.x++) {
            for (column.z = bee.getFloorZ() - 6; column.z <= bee.getFloorZ() + 6; column.z++) {
                collectColumn(bee.level, column, flowers);
            }
        }
        return FlightPath.plan(bee, flowers);
    }

    private static void collectColumn(Level level, BlockVector3 column, Map<BlockVector3, Vector3> flowers) {
        FullChunk chunk = level.getChunkIfLoaded(column.getChunkX(), column.getChunkZ());
        if (chunk == null || !chunk.isGenerated()) {
            return;
        }
        int x = column.x & 15, z = column.z & 15;
        int low = Math.max(column.y - 4, level.getMinBlockY());
        int high = Math.min(column.y + 4, level.getMaxBlockY());
        for (int y = high; y >= low; y--) {
            int id = chunk.getBlockId(x, y, z);
            if (id == BlockID.AIR || !isFlower(id, id == BlockID.DOUBLE_PLANT ? chunk.getBlockData(x, y, z) : 0)
                    || chunk.getBlockId(x, y, z, 1) != BlockID.AIR) {
                continue;
            }
            addHoverCells(level.getBlock(chunk, column.x, y, column.z, 0, false), flowers);
        }
    }

    private static void addHoverCells(Block plant, Map<BlockVector3, Vector3> flowers) {
        BlockVector3 cell = plant.asBlockVector3();
        Vector3 flower = cell.asVector3();
        if (plant.getId() == BlockID.SPORE_BLOSSOM) {
            flowers.put(cell.down(), flower);
        } else if (plant.getId() == BlockID.WITHER_ROSE) {
            flowers.put(cell.up(), flower);
        } else if (plant.canPassThrough()) {
            flowers.put(cell, flower);
        } else {
            for (BlockFace face : BlockFace.values()) {
                flowers.put(cell.getSide(face), flower);
            }
        }
    }

    public static boolean growCrop(EntityBee bee) {
        Level level = bee.level;
        if (!level.getGameRules().getBoolean(GameRule.MOB_GRIEFING)) {
            return false;
        }
        for (int depth = 1; depth <= 2; depth++) {
            Block block = level.getBlock(bee.down(depth), false);
            if (block.isAir()) {
                continue;
            }
            boolean grew = block instanceof BlockCrops crop ? crop.growOneStage() : growFruit(block);
            if (grew) {
                level.addParticle(new BoneMealParticle(block));
            }
            return grew;
        }
        return false;
    }

    private static boolean growFruit(Block block) {
        int meta = block.getDamage();
        Block next = block.clone();
        if (block.getId() == BlockID.SWEET_BERRY_BUSH && meta < 3) {
            next.setDamage(meta + 1);
        } else if (block.getId() == BlockID.COCOA && meta < 8) {
            next.setDamage(meta + 4);
        } else {
            return false;
        }
        BlockGrowEvent event = new BlockGrowEvent(block, next);
        block.level.getServer().getPluginManager().callEvent(event);
        return !event.isCancelled() && block.level.setBlock(block, event.getNewState(), false, true);
    }
}
