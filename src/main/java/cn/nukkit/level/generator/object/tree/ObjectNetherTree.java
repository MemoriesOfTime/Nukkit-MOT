package cn.nukkit.level.generator.object.tree;

import cn.nukkit.block.Block;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.generator.populator.helper.PopulatorHelpers;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;

public abstract class ObjectNetherTree extends ObjectTree {
    private static final int CAP_RADIUS = 2;
    protected final int treeHeight;

    public ObjectNetherTree() {
        this(new NukkitRandom().nextBoundedInt(9) + 4);
    }

    public ObjectNetherTree(final int treeHeight) {
        this.treeHeight = treeHeight;
    }

    @Override
    public int getTreeHeight() {
        return treeHeight;
    }

    @Override
    public void placeObject(final ChunkManager level, final int x, final int y, final int z, final NukkitRandom random) {
        if (checkY(level, y + treeHeight) || !PopulatorHelpers.canDecorateAt(level, x, z)) {
            return;
        }

        placeTrunk(level, x, y, z, random, getTreeHeight());

        final int mid = CAP_RADIUS;
        for (int yy = y - 3 + treeHeight; yy <= y + treeHeight - 1; ++yy) {
            for (int xx = x - mid; xx <= x + mid; xx++) {
                final int xOff = Math.abs(xx - x);
                for (int zz = z - mid; zz <= z + mid; zz += mid * 2) {
                    if (xOff == mid && random.nextBoundedInt(2) == 0) continue;
                    if (!PopulatorHelpers.canDecorateAt(level, xx, zz)) continue;
                    if (Block.isBlockSolidById(level.getBlockIdAt(xx, yy, zz))) continue;
                    level.setBlockAt(xx, yy, zz, random.nextBoundedInt(20) == 0 ? Block.SHROOMLIGHT : getLeafBlock());
                }
            }

            for (int zz = z - mid; zz <= z + mid; zz++) {
                final int zOff = Math.abs(zz - z);
                for (int xx = x - mid; xx <= x + mid; xx += mid * 2) {
                    if (zOff == mid && random.nextBoundedInt(2) == 0) continue;
                    if (!PopulatorHelpers.canDecorateAt(level, xx, zz)) continue;
                    if (Block.isBlockSolidById(level.getBlockIdAt(xx, yy, zz))) continue;
                    level.setBlockAt(xx, yy, zz, random.nextBoundedInt(20) == 0 ? Block.SHROOMLIGHT : getLeafBlock());
                }
            }
        }

        for (int yy = y - 4 + treeHeight; yy <= y + treeHeight - 3; ++yy) {
            placeFringe(level, new BlockVector3(x, yy, z), random);
        }

        for (int xx = x - mid + 1; xx <= x + mid - 1; xx++) {
            for (int zz = z - mid + 1; zz <= z + mid - 1; zz++) {
                if (!PopulatorHelpers.canDecorateAt(level, xx, zz)) continue;
                if (Block.isBlockSolidById(level.getBlockIdAt(xx, y + treeHeight, zz))) continue;
                level.setBlockAt(xx, y + treeHeight, zz, getLeafBlock());
            }
        }
    }

    private void placeFringe(ChunkManager level, BlockVector3 center, NukkitRandom random) {
        int y = center.y;
        for (int x = center.x - CAP_RADIUS; x <= center.x + CAP_RADIUS; x++) {
            for (int z = center.z - CAP_RADIUS; z <= center.z + CAP_RADIUS; z += CAP_RADIUS * 2) {
                if (!PopulatorHelpers.canDecorateAt(level, x, z)) continue;
                if (Block.isBlockSolidById(level.getBlockIdAt(x, y, z)) || random.nextBoundedInt(3) != 0) continue;
                for (int i = 0; i < random.nextBoundedInt(5); i++) {
                    if (Block.isBlockSolidById(level.getBlockIdAt(x, y - i, z))) continue;
                    level.setBlockAt(x, y - i, z, getLeafBlock());
                }
            }
        }

        for (int z = center.z - CAP_RADIUS; z <= center.z + CAP_RADIUS; z++) {
            for (int x = center.x - CAP_RADIUS; x <= center.x + CAP_RADIUS; x += CAP_RADIUS * 2) {
                if (!PopulatorHelpers.canDecorateAt(level, x, z)) continue;
                if (Block.isBlockSolidById(level.getBlockIdAt(x, y, z)) || random.nextBoundedInt(3) != 0) continue;
                for (int i = 0; i < random.nextBoundedInt(4); i++) {
                    if (Block.isBlockSolidById(level.getBlockIdAt(x, y - i, z))) continue;
                    level.setBlockAt(x, y - i, z, getLeafBlock());
                }
            }
        }
    }

    private boolean checkY(final ChunkManager chunkManager, final int y) {
        return y > chunkManager.getMaxBlockY() - 1;
    }

    @Override
    protected void placeTrunk(final ChunkManager level, final int x, final int y, final int z, final NukkitRandom random, final int trunkHeight) {
        level.setBlockAt(x, y, z, getTrunkBlock());
        for (int yy = 0; yy < trunkHeight; ++yy) {
            if (checkY(level, y + yy)) { // 防止长出下界顶部基岩层
                continue;
            }
            final int blockId = level.getBlockIdAt(x, y + yy, z);
            if (overridable(blockId)) {
                level.setBlockAt(x, y + yy, z, getTrunkBlock());
            }
        }
    }
}