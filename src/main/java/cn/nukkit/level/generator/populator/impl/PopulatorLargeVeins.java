package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockStone;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.ChunkRandom;
import cn.nukkit.level.generator.noise.nukkit.f.SimplexF;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.utils.Hash;

/**
 * 1.18 起的巨型矿脉：Y 0 以上是混有花岗岩的铜矿，以下是混有凝灰岩的铁矿。它们像洞穴一样蜿蜒，跨越许多区块，
 * 结果只取决于世界种子与坐标。
 * <p>
 * The large veins of 1.18: copper in granite above Y 0 and iron in tuff below. They wind like caves over many chunks and
 * only depend on the world seed and the position.
 */
public class PopulatorLargeVeins extends Populator {
    private static final Kind COPPER = new Kind(1, 0, 50, COPPER_ORE << Block.DATA_BITS,
            RAW_COPPER_BLOCK << Block.DATA_BITS, STONE << Block.DATA_BITS | BlockStone.GRANITE);
    private static final Kind IRON = new Kind(-1, -60, -8, DEEPSLATE_IRON_ORE << Block.DATA_BITS,
            RAW_IRON_BLOCK << Block.DATA_BITS, TUFF << Block.DATA_BITS);

    // 只有噪声达到此值的区域才有矿脉。Veins only occur where the noise reaches this value.
    private static final float RICH = 0.55f;
    private static final float THICKNESS = 0.1f;

    private Noises noises;

    private record Kind(int sign, int minY, int maxY, int ore, int raw, int rock) {
        // 靠近上下界时矿脉收窄。Veins taper off towards the bounds of their range.
        float taper(int y) {
            return Math.max(0, 20 - Math.min(y - minY, maxY - y)) * 0.01f;
        }
    }

    private record Noises(long seed, SimplexF richness, SimplexF bendA, SimplexF bendB, SimplexF gap) {
        static Noises of(long seed) {
            NukkitRandom random = NukkitRandom.seeded(seed ^ 0x0EE5L);
            return new Noises(seed, noise(random), noise(random), noise(random), noise(random));
        }

        private static SimplexF noise(NukkitRandom random) {
            return new SimplexF(random, 1, 0.5f, 1);
        }
    }

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        if (level.getMinBlockY() > IRON.minY) return;
        if (noises == null || noises.seed != level.getSeed()) noises = Noises.of(level.getSeed());
        fill(chunk, noises, COPPER);
        fill(chunk, noises, IRON);
    }

    private static void fill(FullChunk chunk, Noises noise, Kind kind) {
        int chunkX = chunk.getX(), chunkZ = chunk.getZ();
        NoiseGrid rich = new NoiseGrid(chunkX, chunkZ, kind.minY, kind.maxY, (x, y, z) ->
                kind.sign * noise.richness.noise3D(x / 170f, y / 170f, z / 170f, true) - kind.taper(y));
        if (rich.max() < RICH) return;
        NoiseGrid bendA = new NoiseGrid(chunkX, chunkZ, kind.minY, kind.maxY, (x, y, z) -> noise.bendA.noise3D(x / 34f, y / 34f, z / 34f, true));
        NoiseGrid bendB = new NoiseGrid(chunkX, chunkZ, kind.minY, kind.maxY, (x, y, z) -> noise.bendB.noise3D(x / 34f, y / 34f, z / 34f, true));
        for (int i = 0; i < 256; i++) {
            int x = i >> 4, z = i & 15;
            for (int y = kind.minY; y <= kind.maxY; y++) {
                float richness = rich.at(x, y, z);
                if (richness < RICH || Math.max(Math.abs(bendA.at(x, y, z)), Math.abs(bendB.at(x, y, z))) > THICKNESS) continue;
                int block = chunk.getBlockId(x, y, z);
                if (block != STONE && block != DEEPSLATE) continue;
                int worldX = chunkX << 4 | x, worldZ = chunkZ << 4 | z;
                long hash = ChunkRandom.mix(noise.seed ^ Hash.hashBlock(worldX, y, worldZ));
                if (chance(hash) > 0.7f) continue;
                boolean ore = chance(hash >>> 16) < 0.1f + Math.min(0.2f, richness - RICH)
                        && noise.gap.noise3D(worldX / 22f, y / 22f, worldZ / 22f, true) > -0.3f;
                chunk.setFullBlockId(x, y, z, !ore ? kind.rock : chance(hash >>> 32) < 0.02f ? kind.raw : kind.ore);
            }
        }
    }

    private static float chance(long bits) {
        return (bits & 0xffff) / 65536f;
    }
}
