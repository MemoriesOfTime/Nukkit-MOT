package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockSapling;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityBeehive;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.object.tree.ObjectTree;
import cn.nukkit.level.generator.populator.helper.PopulatorHelpers;
import cn.nukkit.level.generator.populator.type.PopulatorCount;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.NukkitMath;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;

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
            BlockFace facing = BlockFace.fromHorizontalIndex(r.nextInt(4));
            int bx = x + facing.getXOffset();
            int bz = z + facing.getZOffset();
            int by = y;
            int maxY = level.getMaxBlockY();
            do {
                if (by >= maxY - 1) {
                    return;
                }

                by++;
            } while (level.getBlockIdAt(bx, by + 1, bz) != Block.LEAVES);

            FullChunk nestChunk = level.getChunk(bx >> 4, bz >> 4);
            if (nestChunk == null || nestChunk.getProvider() == null || level.getBlockIdAt(bx, by, bz) != Block.AIR) {
                return;
            }
            level.setBlockAt(bx, by, bz, Block.BEE_NEST, facing.getHorizontalIndex());
            CompoundTag nest = BlockEntity.getDefaultCompound(new Vector3(bx, by, bz), BlockEntity.BEEHIVE);
            ListTag<CompoundTag> bees = new ListTag<>("Occupants");
            int count = r.nextInt(2, 4);
            for (int i = 0; i < count; i++) {
                bees.add(new BlockEntityBeehive.Occupant(r.nextInt(1, 601), "Bee", new CompoundTag()).saveNBT());
            }
            BlockActorSpawnTask.place(nestChunk.getProvider().getLevel(), nest.putList(bees), 2);
        }
    }
}
