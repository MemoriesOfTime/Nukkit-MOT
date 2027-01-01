package cn.nukkit.level.biome.impl.iceplains;

import cn.nukkit.block.Block;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.populator.helper.PopulatorHelpers;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;

/**
 * @author DaPorkchop_
 * Nukkit Project
 */
public class IcePlainsSpikesBiome extends IcePlainsBiome {

    public IcePlainsSpikesBiome() {
        super();

        PopulatorIceSpikes iceSpikes = new PopulatorIceSpikes();
        this.addPopulator(iceSpikes);
    }

    @Override
    public int getSurfaceId(int x, int y, int z) {
        return SNOW_BLOCK << Block.DATA_BITS;
    }

    @Override
    public String getName() {
        return "Ice Plains Spikes";
    }


    /**
     * @author DaPorkchop_
     * <p>
     * Please excuse this mess, but it runs way faster than the correct method
     */
    public static class PopulatorIceSpikes extends Populator {

        @Override
        public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
            for (int i = 0; i < 8; i++) {
                int x = (chunkX << 4) + random.nextBoundedInt(16);
                int z = (chunkZ << 4) + random.nextBoundedInt(16);
                if (!EnumBiome.canPlant(this, chunk.getBiomeId(x & 15, z & 15), level)) continue;
                if (!PopulatorHelpers.canDecorateAt(level, x, z)) continue;
                var base = new BlockVector3(x, getHighestWorkableBlock(x, z, chunk), z);
                if (random.nextBoundedInt(16) == 0) growTall(level, base, random);
                else growWide(level, base, random);
            }
        }

        private static void growTall(ChunkManager level, BlockVector3 base, NukkitRandom random) {
            int top = base.y + 10 + random.nextBoundedInt(16) + random.nextBoundedInt(31);
            for (int y = base.y; y <= top; y++) {
                // 保留四角原有的随机顺序。Keep the original draw order for the four corners.
                for (int x = base.x + 1; x >= base.x - 1; x--) {
                    for (int z = base.z + 1; z >= base.z - 1; z--) {
                        if (x != base.x && z != base.z && (y == top || !random.nextBoolean())) continue;
                        if (!PopulatorHelpers.canDecorateAt(level, x, z)) continue;
                        level.setBlockAt(x, y, z, PACKED_ICE);
                    }
                }
            }
            level.setBlockAt(base.x, top + 1, base.z, PACKED_ICE);
            level.setBlockAt(base.x, top + 2, base.z, PACKED_ICE);
        }

        private static void growWide(ChunkManager level, BlockVector3 base, NukkitRandom random) {
            int height = 10 + random.nextBoundedInt(16);
            int radius = 4;
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    double distance = Math.sqrt(dx * dx + dz * dz);
                    if (distance > radius) continue;
                    // 只随机改变柱顶，避免逐格留空切断冰刺。
                    // Vary the column tops only. Random gaps inside the spike can detach blocks.
                    int top = base.y + (int) (height * (1 - distance / radius));
                    if (distance > 0 && random.nextBoolean()) top++;
                    int x = base.x + dx, z = base.z + dz;
                    if (!PopulatorHelpers.canDecorateAt(level, x, z)) continue;
                    for (int y = base.y; y <= top; y++) {
                        level.setBlockAt(x, y, z, PACKED_ICE);
                    }
                }
            }
        }

        public int getHighestWorkableBlock(int x, int z, FullChunk chunk) {
            return chunk.getHighestBlockAt(x & 0xF, z & 0xF) - 5;
        }
    }
}
