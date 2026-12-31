package cn.nukkit.level.generator;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.biome.type.WateryBiome;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.noise.nukkit.f.SimplexF;
import cn.nukkit.math.NukkitRandom;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static cn.nukkit.level.generator.ExploredChunks.*;

/**
 * 新区块与旧地形的衔接。紧邻旧区块处沿用其地面高度与群系，再随距离逐渐变为新地形，因此已有的世界不必重置。
 * <p>
 * Joins a new chunk to land explored with an older terrain. Next to an old chunk it keeps that chunk's ground height and
 * biome and turns into the new terrain with distance, so existing worlds need no reset.
 */
final class TerrainSeam {
    /** 附近没有旧区块。<p>No old chunk nearby. */
    static final TerrainSeam NONE = new TerrainSeam();

    private static final int RANGE = 6;
    private static final double REACH = RANGE * 16;
    // 旧群系延伸的平均距离与起伏。Mean distance old biomes reach into new land, and how much it varies.
    private static final double BIOME_REACH = 27, BIOME_BEND = 14, WARP = 7;
    private static final int SEA = Normal.seaHeight;
    // 树木、水和多数建筑材料不算地面。Trees, water and most building materials are not ground.
    private static final Set<Integer> GROUND = Set.of(BlockID.GRASS, BlockID.DIRT, BlockID.STONE, BlockID.SAND,
            BlockID.GRAVEL, BlockID.SANDSTONE, BlockID.RED_SANDSTONE, BlockID.PODZOL, BlockID.MYCELIUM, BlockID.CLAY_BLOCK,
            BlockID.TERRACOTTA, BlockID.STAINED_TERRACOTTA, BlockID.SNOW_BLOCK, BlockID.GRASS_PATH, BlockID.FARMLAND,
            BlockID.MOSS_BLOCK, BlockID.MUD, BlockID.CALCITE, BlockID.DEEPSLATE);

    // 地面 = 新地面 + shift + pull × (target − 新地面)。Ground = new ground + shift + pull × (target − new ground).
    private final float[] shift = new float[256];
    private final float[] pull = new float[256];
    private final float[] target = new float[256];
    private final float[] openness = new float[256];
    private final int[] oldBiome = new int[256];
    private final boolean[] wasWet = new boolean[256];
    private final boolean[] keepsBiome = new boolean[256];

    private TerrainSeam() {
        Arrays.fill(openness, 1);
        Arrays.fill(oldBiome, -1);
    }

    /** 新地形每列最高的实心方块。<p>The highest solid block of every column in the new terrain. */
    interface Surface {
        int[] of(int chunkX, int chunkZ);
    }

    /**
     * 旧区块边缘的各列：地面高度、比新地形高出多少、地表群系，以及地面是否在水下。
     * <p>
     * The columns along the edge of an old chunk: height of the ground, how far that lies above the new terrain, its
     * biome, and whether it is under water.
     */
    private record Edge(int minX, int minZ, int[] heights, int[] offsets, int[] biomes, boolean[] wet) {
        static final int BYTES = EDGE * (3 * 4 + 1) + 4 * 16;

        static Edge read(BaseFullChunk chunk, int chunkX, int chunkZ, Surface surface) {
            int[] ground = new int[EDGE], heights = new int[EDGE], offsets = new int[EDGE], biomes = new int[EDGE];
            boolean[] wet = new boolean[EDGE];
            for (int i = 0; i < EDGE; i++) {
                int x = EDGE_X[i], z = EDGE_Z[i], y = chunk.getHighestBlockAt(x, z, false);
                while (y >= 0 && !GROUND.contains(chunk.getBlockId(x, y, z))) y--;
                if (y < 0) return null;
                ground[i] = y;
                biomes[i] = chunk.getBiomeId(x, y, z);
                wet[i] = y < SEA;
            }
            int[] fresh = surface.of(chunkX, chunkZ), window = new int[5];
            for (int i = 0; i < EDGE; i++) {
                // 取中位数，忽略墙壁等单薄的建筑。The median ignores walls and other thin structures.
                for (int j = 0; j < window.length; j++) window[j] = ground[(i + j + EDGE - 2) % EDGE];
                Arrays.sort(window);
                heights[i] = window[2];
                offsets[i] = heights[i] - fresh[EDGE_X[i] << 4 | EDGE_Z[i]];
            }
            return new Edge(chunkX << 4, chunkZ << 4, heights, offsets, biomes, wet);
        }
    }

    static TerrainSeam of(BaseFullChunk chunk, ChunkManager level, Surface surface) {
        LevelProvider provider = chunk.getProvider();
        if (provider == null) return NONE;
        List<Edge> edges = ExploredChunks.<Edge>of(provider, RANGE, Normal.TERRAIN_VERSION, Edge.BYTES)
                .around(provider, chunk.getX(), chunk.getZ(), (old, x, z) -> Edge.read(old, x, z, surface));
        return edges.isEmpty() ? NONE : new TerrainSeam(chunk.getX() << 4, chunk.getZ() << 4, edges, level.getSeed());
    }

    private TerrainSeam(int minX, int minZ, List<Edge> edges, long seed) {
        this();
        SimplexF noise = new SimplexF(NukkitRandom.seeded(seed ^ 0x5EA35L), 3, 0.5f, 1);
        for (int i = 0; i < 256; i++) {
            int x = minX + (i >> 4), z = minZ + (i & 15);
            join(i, x, z, edges, noise);
        }
    }

    private void join(int column, int x, int z, List<Edge> edges, SimplexF noise) {
        double warpX = noise.noise2D(x / 26f, z / 26f, true) * WARP, warpZ = noise.noise2D(x / 26f + 71, z / 26f - 53, true) * WARP;
        double heights = 0, offsets = 0, spread = 0, weights = 0, nearest = Double.POSITIVE_INFINITY, nearestBiome = Double.POSITIVE_INFINITY;
        for (Edge edge : edges) {
            int offsetX = edge.minX() - x, offsetZ = edge.minZ() - z;
            // 远处的区块无需逐列计算。Chunks further away do not need every column.
            int gap = Math.max(Math.max(offsetX, -offsetX - 15), Math.max(offsetZ, -offsetZ - 15));
            if (gap >= REACH) continue;
            int step = gap > 24 ? 5 : 1;
            for (int i = 0; i < EDGE; i += step) {
                int dx = offsetX + EDGE_X[i], dz = offsetZ + EDGE_Z[i];
                double distance = dx * dx + dz * dz;
                double weight = 1 / distance - 1 / (REACH * REACH);
                if (weight <= 0) continue;
                weight *= weight * step;
                heights += weight * edge.heights()[i];
                offsets += weight * edge.offsets()[i];
                spread += weight * Math.abs(edge.offsets()[i]);
                weights += weight;
                nearest = Math.min(nearest, distance);
                double warped = (dx + warpX) * (dx + warpX) + (dz + warpZ) * (dz + warpZ);
                if (warped < nearestBiome) {
                    nearestBiome = warped;
                    oldBiome[column] = edge.biomes()[i];
                    wasWet[column] = edge.wet()[i];
                }
            }
        }
        if (weights == 0) return;

        spread /= weights;
        // 高差越大，过渡越长。The larger the difference in height, the longer the slope.
        double distance = Math.sqrt(nearest), length = Math.min(REACH, 40 + spread);
        double fade = 1 - smooth((distance - 1) / (length - 1));
        // 新旧地形相近时整体平移，河谷等地貌得以延续。相差很大时平移会叠高无关的山峰，改为向旧地面收拢。
        // Similar terrain is moved as a whole, so valleys and the like carry on. Where the two have nothing in common that
        // would pile hills on top of hills, so the ground is drawn towards the old height instead.
        double unlike = smooth((spread - 6) / 18);
        shift[column] = (float) (fade * (1 - unlike) * offsets / weights);
        pull[column] = (float) (fade * unlike);
        target[column] = (float) (heights / weights);
        openness[column] = (float) Math.max(0, Math.min(1, (distance - 5) / 16));
        keepsBiome[column] = Math.sqrt(nearestBiome) < BIOME_REACH + BIOME_BEND * noise.noise2D(x / 44f - 19, z / 44f + 37, true);
    }

    private static double smooth(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }

    /**
     * 该列的地形需要抬升的格数。
     * <p>
     * How many blocks the terrain of a column has to be raised.
     *
     * @param ground 新地形在该列的地面。<p>Ground of the new terrain in that column.
     */
    float shiftAt(int column, int ground) {
        return shift[column] + pull[column] * (target[column] - ground);
    }

    /** 该列洞穴的宽度比例。洞穴在旧区块前收拢，不会被笔直切断。<p>Width of caves in a column. They close before an old chunk instead of being cut off flat. */
    float opennessAt(int column) {
        return openness[column];
    }

    /**
     * 该列的地表群系。高度过渡会让海洋变成陆地，反之亦然，因此只采用与地面高度相符的群系。
     * <p>
     * Surface biome of a column. Changing heights can turn sea into land and the other way round, so only a biome that
     * suits the ground is used.
     */
    int biomeAt(int column, int biome, int ground) {
        int old = oldBiome[column];
        if (old < 0 || !keepsBiome[column] && Math.abs(shift[column]) < 2 && pull[column] < 0.05f) return biome;
        boolean oldSuits = suits(old, ground) || wasWet[column] && ground < SEA, suits = suits(biome, ground);
        if (oldSuits && (keepsBiome[column] || !suits)) return old;
        if (suits) return biome;
        boolean cold = EnumBiome.getBiome(keepsBiome[column] ? old : biome).isFreezing();
        if (ground < SEA) return (cold ? EnumBiome.FROZEN_RIVER : EnumBiome.RIVER).id;
        if (ground <= SEA + 4) return (cold ? EnumBiome.COLD_BEACH : EnumBiome.BEACH).id;
        return (cold ? EnumBiome.ICE_PLAINS : EnumBiome.PLAINS).id;
    }

    private static boolean suits(int biome, int ground) {
        if (EnumBiome.getBiome(biome) instanceof WateryBiome) return ground < SEA;
        boolean shore = biome == EnumBiome.BEACH.id || biome == EnumBiome.COLD_BEACH.id || biome == EnumBiome.STONE_BEACH.id;
        return ground >= SEA - 3 && (!shore || ground <= SEA + 5);
    }
}
