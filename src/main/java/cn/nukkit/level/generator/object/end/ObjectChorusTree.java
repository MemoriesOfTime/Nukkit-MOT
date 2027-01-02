package cn.nukkit.level.generator.object.end;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockChorusPlant;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.generator.object.BasicGenerator;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;

import static cn.nukkit.block.BlockID.AIR;

/**
 * @author GoodLucky777
 */
public class ObjectChorusTree extends BasicGenerator {

    @Override
    public boolean generate(ChunkManager level, NukkitRandom rand, Vector3 position) {
        return this.generate(level, rand, position, 8);
    }

    public boolean generate(ChunkManager level, NukkitRandom rand, Vector3 position, int maxSize) {
        placePlant(level, position);
        this.growImmediately(level, rand, position, maxSize, 0);
        return true;
    }

    public void growImmediately(ChunkManager level, NukkitRandom random, Vector3 position, int maxSize, int age) {
        // Random height
        int height = 1 + random.nextBoundedInt(4);
        if (age == 0) {
            height++;
        }

        // Grow upward
        for (int y = 1; y <= height; y++) {
            Vector3 next = position.up(y);
            if (!this.isHorizontalAir(level, next)) {
                return;
            }
            placePlant(level, next);
        }

        if (age < 4) {
            // Grow horizontally
            int attempt = random.nextBoundedInt(4);
            if (age == 0) {
                attempt++;
            }

            for (int i = 0; i < attempt; i++) {
                BlockFace face = BlockFace.Plane.HORIZONTAL.random(random);
                Vector3 check = position.up(height).getSide(face);
                if (level.getBlockIdAt(check.getFloorX(), check.getFloorY(), check.getFloorZ()) != AIR
                        || level.getBlockIdAt(check.getFloorX(), check.getFloorY() - 1, check.getFloorZ()) != AIR
                        || Math.abs(check.getFloorX() - position.getFloorX()) >= maxSize
                        || Math.abs(check.getFloorZ() - position.getFloorZ()) >= maxSize
                        || !this.isHorizontalAirExcept(level, check, face.getOpposite())) {
                    continue;
                }
                placePlant(level, check);
                this.growImmediately(level, random, check, maxSize, age + 1);
            }
        } else {
            // Death
            level.setBlockAt(position.getFloorX(), position.getFloorY() + height, position.getFloorZ(), Block.CHORUS_FLOWER);
        }
    }

    private static void placePlant(ChunkManager level, Vector3 pos) {
        int connections = BlockChorusPlant.connectionMask(level, pos);
        level.setBlockAt(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ(), Block.CHORUS_PLANT, connections);

        // 生成时不触发邻居更新，分叉处已有的茎也要连回新枝。
        // Population skips neighbour updates, so existing stems must also connect back to a new branch.
        for (BlockFace face : BlockFace.values()) {
            if ((connections & (1 << face.getIndex())) == 0) continue;
            Vector3 side = pos.getSide(face);
            if (level.getBlockIdAt(side.getFloorX(), side.getFloorY(), side.getFloorZ()) == Block.CHORUS_PLANT) {
                level.setBlockDataAt(side.getFloorX(), side.getFloorY(), side.getFloorZ(), BlockChorusPlant.connectionMask(level, side));
            }
        }
    }

    private boolean isHorizontalAir(ChunkManager level, Vector3 vector3) {
        for (BlockFace face : BlockFace.Plane.HORIZONTAL) {
            Vector3 side = vector3.getSide(face);
            if (level.getBlockIdAt(side.getFloorX(), side.getFloorY(), side.getFloorZ()) != AIR) {
                return false;
            }
        }
        return true;
    }

    private boolean isHorizontalAirExcept(ChunkManager level, Vector3 vector3, BlockFace except) {
        for (BlockFace face : BlockFace.Plane.HORIZONTAL) {
            if (face != except) {
                Vector3 side = vector3.getSide(face);
                if (level.getBlockIdAt(side.getFloorX(), side.getFloorY(), side.getFloorZ()) != AIR) {
                    return false;
                }
            }
        }
        return true;
    }
}
