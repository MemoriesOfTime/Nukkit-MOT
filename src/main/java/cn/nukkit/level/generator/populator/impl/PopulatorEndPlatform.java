package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.End;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;

public class PopulatorEndPlatform extends Populator {

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        Vector3 spawn = End.spawnPoint();
        if (spawn.getFloorX() >> 4 != chunkX || spawn.getFloorZ() >> 4 != chunkZ) {
            return;
        }

        this.place(level);
    }

    public void place(ChunkManager level) {
        Vector3 spawn = End.spawnPoint();
        int centerX = spawn.getFloorX();
        int centerZ = spawn.getFloorZ();
        // 平台顶面比出生点低一格，黑曜石再低一层，再往上三层清空
        int surfaceY = spawn.getFloorY() - 1;

        for (int x = centerX - 2; x <= centerX + 2; x++) {
            for (int z = centerZ - 2; z <= centerZ + 2; z++) {
                level.setBlockAt(x, surfaceY - 1, z, OBSIDIAN);
                for (int y = surfaceY; y <= surfaceY + 2; y++) {
                    level.setBlockAt(x, y, z, AIR);
                }
            }
        }
    }

}
