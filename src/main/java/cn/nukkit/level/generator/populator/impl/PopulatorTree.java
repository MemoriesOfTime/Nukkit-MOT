package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockSapling;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.object.tree.ObjectTree;
import cn.nukkit.level.generator.populator.helper.PopulatorHelpers;
import cn.nukkit.level.generator.populator.type.PopulatorCount;
import cn.nukkit.math.NukkitMath;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.tag.CompoundTag;

import java.util.concurrent.ThreadLocalRandom;

/**
 * @author DaPorkchop_
 * Nukkit Project
 */
public class PopulatorTree extends PopulatorCount {

    private final int type;

    public PopulatorTree() {
        this(BlockSapling.OAK);
    }

    public PopulatorTree(int type) {
        this.type = type;
    }

    @Override
    public void populateCount(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        int x = NukkitMath.randomRange(random, chunkX << 4, (chunkX << 4) + 15);
        int z = NukkitMath.randomRange(random, chunkZ << 4, (chunkZ << 4) + 15);
        if (chunk != null && !EnumBiome.canPlant(this, chunk.getBiomeId(x & 15, z & 15), level)) return;
        int y = PopulatorHelpers.findTreeY(level, x, z);
        if (y < 3) {
            return;
        }
        ObjectTree.growTree(level, x, y, z, random, this.type);

        ThreadLocalRandom r;
        if ((type == BlockSapling.OAK || type == BlockSapling.BIRCH) && (r = ThreadLocalRandom.current()).nextInt(1000) < 2) {
            int bx = x, bz = z;
            if (r.nextBoolean()) {
                bz++;
            } else if (r.nextBoolean()) {
                bz--;
            } else {
                bx += r.nextBoolean() ? 1 : -1;
            }

            int by = y;
            int maxY = level.getMaxBlockY();
            do {
                if (by >= maxY - 1) {
                    return;
                }

                by++;
            } while (level.getBlockIdAt(bx, by + 1, bz) != Block.LEAVES);

            level.setBlockAt(bx, by, bz, Block.BEE_NEST);

            BlockEntity.createBlockEntity(BlockEntity.BEEHIVE, level.getChunk(chunkX, chunkZ), new CompoundTag()
                    .putString("id", BlockEntity.BEEHIVE)
                    .putInt("x", bx)
                    .putInt("y", by)
                    .putInt("z", bz));
        }
    }
}
