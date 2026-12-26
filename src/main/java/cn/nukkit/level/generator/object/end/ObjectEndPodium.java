package cn.nukkit.level.generator.object.end;

import cn.nukkit.block.Block;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.generator.object.BasicGenerator;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;

/**
 * 生成末影龙战斗的祭坛与出口传送门。
 * <p>
 * Generates the Ender Dragon fight podium and exit portal.
 */
public class ObjectEndPodium extends BasicGenerator {

    @Override
    public boolean generate(ChunkManager level, NukkitRandom random, Vector3 position) {
        return generate(level, position, false);
    }

    public boolean generate(ChunkManager level, Vector3 position, boolean active) {
        int centerX = position.getFloorX();
        int centerY = position.getFloorY();
        int centerZ = position.getFloorZ();
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                int square = x * x + z * z;
                if (square > 12) {
                    continue;
                }
                int px = centerX + x;
                int pz = centerZ + z;
                boolean inner = square <= 6;
                level.setBlockAt(px, centerY - 1, pz, inner ? Block.BEDROCK : Block.END_STONE);
                int id = inner ? (active ? Block.END_PORTAL : Block.AIR) : Block.BEDROCK;
                level.setBlockAt(px, centerY, pz, id);
                clearAbove(level, new BlockVector3(px, centerY, pz));
            }
        }
        for (int dy = 0; dy < 4; dy++) {
            level.setBlockAt(centerX, centerY + dy, centerZ, Block.BEDROCK);
        }
        level.setBlockAt(centerX + 1, centerY + 2, centerZ, Block.TORCH, 1);
        level.setBlockAt(centerX - 1, centerY + 2, centerZ, Block.TORCH, 2);
        level.setBlockAt(centerX, centerY + 2, centerZ + 1, Block.TORCH, 3);
        level.setBlockAt(centerX, centerY + 2, centerZ - 1, Block.TORCH, 4);
        return true;
    }

    private static void clearAbove(ChunkManager level, BlockVector3 base) {
        for (int y = base.y + 1; y <= base.y + 32; y++) {
            if (level.getBlockIdAt(base.x, y, base.z) != Block.AIR) {
                level.setBlockAt(base.x, y, base.z, Block.AIR);
            }
        }
    }

    // 修补跨区块的门面，保留玩家在祭坛上方的建筑。 / Repair the portal across chunk boundaries without clearing builds above it.
    public void repairPortal(ChunkManager level, BlockVector3 center, boolean active) {
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                int square = x * x + z * z;
                if (square == 0 || square > 6) {
                    continue;
                }
                boolean portal = level.getBlockIdAt(center.x + x, center.y, center.z + z) == Block.END_PORTAL;
                if (portal != active) {
                    level.setBlockAt(center.x + x, center.y, center.z + z, active ? Block.END_PORTAL : Block.AIR);
                }
            }
        }
    }
}
