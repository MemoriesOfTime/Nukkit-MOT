package cn.nukkit.level.generator;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.noise.nukkit.f.SimplexF;
import cn.nukkit.math.NukkitRandom;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static cn.nukkit.level.generator.ExploredChunks.*;

/**
 * 下界新区块与旧地形的衔接。旧区块边缘的岩石与洞室先原样向外延伸，再逐渐变为新地形，群系也随之过渡。
 * <p>
 * Joins a new chunk of the Nether to land explored with an older terrain. Rock and caverns along the edge of an old chunk
 * first continue outwards and then turn into the new terrain. Biomes change over in the same way.
 */
final class NetherSeam {
    /** 附近没有旧区块。<p>No old chunk nearby. */
    static final NetherSeam NONE = new NetherSeam();

    private static final int RANGE = 2, REACH = 26;
    private static final Set<Integer> ROCK = Set.of(BlockID.NETHERRACK, BlockID.SOUL_SAND, BlockID.SOUL_SOIL, BlockID.BASALT,
            BlockID.BLACKSTONE, BlockID.CRIMSON_NYLIUM, BlockID.WARPED_NYLIUM, BlockID.GRAVEL, BlockID.MAGMA, BlockID.BEDROCK,
            BlockID.QUARTZ_ORE, BlockID.NETHER_GOLD_ORE, BlockID.ANCIENT_DEBRIS, BlockID.BLOCK_NETHER_WART_BLOCK,
            BlockID.WARPED_WART_BLOCK);

    // 新地形所占的比例。Share of the new terrain.
    private final float[] fresh = new float[256];
    private final float[][] old = new float[256][];
    private final int[] biome = new int[256];

    /** 旧区块边缘各列的岩石（-5 为空，5 为实）与群系。<p>Rock (-5 is open, 5 is solid) and biome of the columns along the edge of an old chunk. */
    private record Edge(int minX, int minZ, byte[][] rock, int[] biomes) {
        static final int BYTES = EDGE * (NetherTerrain.HEIGHT + 16 + 4 + 4);

        static Edge read(BaseFullChunk chunk, int chunkX, int chunkZ) {
            byte[][] rock = new byte[EDGE][NetherTerrain.HEIGHT];
            int[] biomes = new int[EDGE];
            for (int i = 0; i < EDGE; i++) {
                int x = EDGE_X[i], z = EDGE_Z[i];
                biomes[i] = chunk.getBiomeId(x, 64, z);
                // 上下平均，使洞顶与地面在过渡中平缓移动。Averaged vertically, so ceilings and floors move smoothly.
                for (int y = 0; y < NetherTerrain.HEIGHT; y++) {
                    int value = ROCK.contains(chunk.getBlockId(x, y, z)) ? 1 : -1;
                    for (int near = Math.max(0, y - 2); near <= Math.min(NetherTerrain.HEIGHT - 1, y + 2); near++) rock[i][near] += value;
                }
            }
            return new Edge(chunkX << 4, chunkZ << 4, rock, biomes);
        }
    }

    private NetherSeam() {
        Arrays.fill(fresh, 1);
        Arrays.fill(biome, -1);
    }

    static NetherSeam of(BaseFullChunk chunk, ChunkManager level) {
        LevelProvider provider = chunk.getProvider();
        if (provider == null) return NONE;
        List<Edge> edges = ExploredChunks.<Edge>of(provider, RANGE, Nether.TERRAIN_VERSION, Edge.BYTES)
                .around(provider, chunk.getX(), chunk.getZ(), Edge::read);
        return edges.isEmpty() ? NONE : new NetherSeam(chunk.getX() << 4, chunk.getZ() << 4, edges, level.getSeed());
    }

    private NetherSeam(int minX, int minZ, List<Edge> edges, long seed) {
        this();
        SimplexF noise = new SimplexF(NukkitRandom.seeded(seed ^ 0x5EA35L), 2, 0.5f, 1);
        for (int i = 0; i < 256; i++) join(i, minX + (i >> 4), minZ + (i & 15), edges, noise);
    }

    private void join(int column, int x, int z, List<Edge> edges, SimplexF noise) {
        double nearest = Double.POSITIVE_INFINITY;
        for (Edge edge : edges) {
            for (int i = 0; i < EDGE; i++) {
                double distance = distance(edge, i, x, z);
                if (distance >= nearest) continue;
                nearest = distance;
                biome[column] = edge.biomes[i];
            }
        }
        double bend = noise.noise2D(x / 13f, z / 13f, true);
        if (nearest > 11 + 5 * bend) biome[column] = -1;
        double t = (nearest - 1) / (REACH + 6 * bend);
        if (t >= 1) return;
        fresh[column] = (float) (t * t * (3 - 2 * t));

        float[] sum = new float[NetherTerrain.HEIGHT];
        float weights = 0;
        for (Edge edge : edges) {
            for (int i = 0; i < EDGE; i++) {
                double distance = distance(edge, i, x, z);
                if (distance > nearest + 5) continue;
                float weight = (float) (1 / (distance * distance));
                weights += weight;
                for (int y = 0; y < sum.length; y++) sum[y] += weight * edge.rock[i][y];
            }
        }
        for (int y = 0; y < sum.length; y++) sum[y] /= 5 * weights;
        old[column] = sum;
    }

    private static double distance(Edge edge, int i, int x, int z) {
        return Math.hypot(edge.minX + EDGE_X[i] - x, edge.minZ + EDGE_Z[i] - z);
    }

    /** 将新地形的密度与旧区块的岩石混合，正值为实心。<p>Mixes the density of the new terrain with the rock of old chunks. Positive values are solid. */
    double blend(int column, int y, double density) {
        if (old[column] == null) return density;
        return fresh[column] * Math.max(-1, Math.min(1, density)) + (1 - fresh[column]) * old[column][y];
    }

    /** 该列的群系，紧邻旧区块处沿用其群系。<p>Biome of a column, which next to an old chunk is the biome of that chunk. */
    int biomeAt(int column, int fallback) {
        return biome[column] < 0 ? fallback : biome[column];
    }
}
