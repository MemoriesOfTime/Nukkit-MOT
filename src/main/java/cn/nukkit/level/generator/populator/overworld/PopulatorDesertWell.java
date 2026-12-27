package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.block.BlockID;
import cn.nukkit.block.BlockSlabStone;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.loot.ArchaeologyLoot;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;

import java.util.List;

public class PopulatorDesertWell extends Populator {
    @Override
    public void populate(final ChunkManager level, final int chunkX, final int chunkZ, final NukkitRandom random, final FullChunk chunk) {
        final int biome = chunk.getBiomeId(7, 7);
        if ((biome == EnumBiome.DESERT.id || biome == EnumBiome.DESERT_HILLS.id || biome == EnumBiome.DESERT_M.id) && random.nextBoundedInt(500) == 0) {
            final int x = (chunkX << 4) + random.nextBoundedInt(16);
            final int z = (chunkZ << 4) + random.nextBoundedInt(16);
            final int y = getHighestWorkableBlock(level, x, z, chunk);

            if (level.getBlockIdAt(x, y, z) != BlockID.SAND) {
                return;
            }

            BlockVector3 center = new BlockVector3(x, y, z);
            if (!hasFoundation(level, center)) {
                return;
            }
            placeBasin(level, center, random);
            placeRoofAndRim(level, center);
        }
    }

    private static boolean hasFoundation(ChunkManager level, BlockVector3 center) {
        for (int x = center.x - 2; x <= center.x + 2; x++) {
            for (int z = center.z - 2; z <= center.z + 2; z++) {
                if (level.getBlockIdAt(x, center.y - 1, z) == AIR && level.getBlockIdAt(x, center.y - 2, z) == AIR) {
                    return false;
                }
            }
        }
        return true;
    }

    private static void placeBasin(ChunkManager level, BlockVector3 center, NukkitRandom random) {
        for (int y = center.y - 2; y <= center.y; y++) {
            for (int x = center.x - 2; x <= center.x + 2; x++) {
                for (int z = center.z - 2; z <= center.z + 2; z++) {
                    level.setBlockAt(x, y, z, SANDSTONE);
                }
            }
        }
        var water = List.of(center, center.west(), center.south(), center.east(), center.north());
        for (BlockVector3 pos : water) {
            level.setBlockAt(pos.x, pos.y, pos.z, WATER);
            level.setBlockAt(pos.x, pos.y - 1, pos.z, SAND);
        }
        // 两层独立选点，允许上下重叠。
        for (int depth = 1; depth <= 2; depth++) {
            BlockVector3 pos = water.get(random.nextRange(0, water.size() - 1)).down(depth);
            ArchaeologyLoot.DESERT_WELL.place(level.getChunk(pos.x >> 4, pos.z >> 4), pos, random);
        }
    }

    private static void placeRoofAndRim(ChunkManager level, BlockVector3 center) {
        int x = center.x;
        int y = center.y;
        int z = center.z;
        for (int dx = -2; dx <= 2; ++dx) {
            for (int dz = -2; dz <= 2; ++dz) {
                if (dx == -2 || dx == 2 || dz == -2 || dz == 2) {
                    level.setBlockAt(x + dx, y + 1, z + dz, BlockID.SANDSTONE);
                }
            }
        }
        level.setBlockAt(x + 2, y + 1, z, BlockID.STONE_SLAB, BlockSlabStone.SANDSTONE);
        level.setBlockAt(x - 2, y + 1, z, BlockID.STONE_SLAB, BlockSlabStone.SANDSTONE);
        level.setBlockAt(x, y + 1, z + 2, BlockID.STONE_SLAB, BlockSlabStone.SANDSTONE);
        level.setBlockAt(x, y + 1, z - 2, BlockID.STONE_SLAB, BlockSlabStone.SANDSTONE);
        for (int dx = -1; dx <= 1; ++dx) {
            for (int dz = -1; dz <= 1; ++dz) {
                if (dx == 0 && dz == 0) {
                    level.setBlockAt(x + dx, y + 4, z + dz, BlockID.SANDSTONE);
                } else {
                    level.setBlockAt(x + dx, y + 4, z + dz, BlockID.STONE_SLAB, BlockSlabStone.SANDSTONE);
                }
            }
        }
        for (int dy = 1; dy <= 3; ++dy) {
            level.setBlockAt(x - 1, y + dy, z - 1, BlockID.SANDSTONE);
            level.setBlockAt(x - 1, y + dy, z + 1, BlockID.SANDSTONE);
            level.setBlockAt(x + 1, y + dy, z - 1, BlockID.SANDSTONE);
            level.setBlockAt(x + 1, y + dy, z + 1, BlockID.SANDSTONE);
        }
    }
}
