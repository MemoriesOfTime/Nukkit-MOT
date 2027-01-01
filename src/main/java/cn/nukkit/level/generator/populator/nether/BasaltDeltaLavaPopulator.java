package cn.nukkit.level.generator.populator.nether;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.NukkitRandom;

/**
 * 玄武岩三角洲地面上的浅熔岩池，一侧常有岩浆块镶边。
 * <p>
 * Shallow pools of lava in the floor of basalt deltas, often with magma along one side.
 * <p>
 * Modelled after DeltaFeature of <a href="https://www.minecraft.net/">Minecraft</a> Java Edition.
 */
public class BasaltDeltaLavaPopulator extends Populator {
    private static final int ATTEMPTS = 18;

    @Override
    public void populate(final ChunkManager level, final int chunkX, final int chunkZ, final NukkitRandom random, final FullChunk chunk) {
        for (int i = 0; i < ATTEMPTS; i++) {
            int x = random.nextBoundedInt(16), z = random.nextBoundedInt(16);
            if (chunk.getBiomeId(x, 64, z) != EnumBiome.BASALT_DELTAS.id) continue;
            for (int y = 125; y > 32; y--) {
                if (chunk.getBlockId(x, y, z) != AIR && chunk.getBlockId(x, y + 1, z) == AIR) {
                    pour(level, random, chunkX << 4 | x, y, chunkZ << 4 | z);
                }
            }
        }
    }

    private static void pour(ChunkManager level, NukkitRandom random, int x, int y, int z) {
        boolean rim = random.nextBoundedInt(10) != 0;
        int rimX = rim ? random.nextBoundedInt(3) : 0, rimZ = rim ? random.nextBoundedInt(3) : 0;
        int sizeX = 3 + random.nextBoundedInt(5), sizeZ = 3 + random.nextBoundedInt(5), size = Math.max(sizeX, sizeZ);
        for (int dx = -sizeX; dx <= sizeX; dx++) {
            for (int dz = -sizeZ; dz <= sizeZ; dz++) {
                if (Math.abs(dx) + Math.abs(dz) > size) continue;
                if (!isFloor(level, x + dx, y, z + dz)) continue;
                if (rimX != 0 && rimZ != 0) level.setBlockAt(x + dx, y, z + dz, MAGMA);
                if (isFloor(level, x + dx + rimX, y, z + dz + rimZ)) level.setBlockAt(x + dx + rimX, y, z + dz + rimZ, LAVA);
            }
        }
    }

    // 只在上方敞开、其余各面都封闭的地方倒入熔岩，不会流走。
    // Lava only goes where every side but the top is closed, so it stays put.
    private static boolean isFloor(ChunkManager level, int x, int y, int z) {
        var chunk = level.getChunk(x >> 4, z >> 4);
        if (chunk == null || chunk.isStructureProtected()) return false;
        int block = chunk.getBlockId(x & 15, y, z & 15);
        if (block != BASALT && block != BLACKSTONE && block != NETHERRACK && block != MAGMA && block != GRAVEL) return false;
        for (BlockFace face : BlockFace.values()) {
            boolean open = level.getBlockIdAt(x + face.getXOffset(), y + face.getYOffset(), z + face.getZOffset()) == AIR;
            if (open != (face == BlockFace.UP)) return false;
        }
        return true;
    }
}
