package cn.nukkit.level.generator;

import cn.nukkit.level.generator.noise.vanilla.d.NoiseGeneratorOctavesD;
import cn.nukkit.math.NukkitRandom;

/**
 * 下界的岩石：靠近顶部与底部逐渐合拢，中间是相连的洞室。相邻区块的公共边使用完全相同的采样。
 * <p>
 * Rock of the Nether. It closes in towards the roof and the floor, with connected caverns in between. Adjacent chunks use
 * identical samples on shared edges.
 * <p>
 * Modelled after the noise settings of <a href="https://www.minecraft.net/">Minecraft</a> Java Edition.
 */
final class NetherTerrain {
    static final int HEIGHT = 128;
    private static final int ROWS = HEIGHT / 8 + 1;
    private static final double WIDE = 684.412, TALL = WIDE * 3;

    private final NoiseGeneratorOctavesD minimum;
    private final NoiseGeneratorOctavesD maximum;
    private final NoiseGeneratorOctavesD main;
    private final double[] low = new double[25 * ROWS], high = new double[low.length], blend = new double[low.length];
    private final double[] density = new double[low.length];

    NetherTerrain(NukkitRandom random) {
        minimum = new NoiseGeneratorOctavesD(random, 16);
        maximum = new NoiseGeneratorOctavesD(random, 16);
        main = new NoiseGeneratorOctavesD(random, 8);
    }

    /** 区块中的岩石，按 (x << 4 | z) * 128 + y 排列。<p>The rock of a chunk, ordered by (x << 4 | z) * 128 + y. */
    boolean[] generate(int chunkX, int chunkZ, NetherSeam seam) {
        int gridX = chunkX << 2, gridZ = chunkZ << 2;
        main.generateNoiseOctaves(blend, gridX, 0, gridZ, 5, ROWS, 5, WIDE / 80, TALL / 60, WIDE / 80);
        minimum.generateNoiseOctaves(low, gridX, 0, gridZ, 5, ROWS, 5, WIDE, TALL, WIDE);
        maximum.generateNoiseOctaves(high, gridX, 0, gridZ, 5, ROWS, 5, WIDE, TALL, WIDE);
        for (int i = 0; i < density.length; i++) {
            int y = i % ROWS * 8;
            double share = Math.max(0, Math.min(1, (blend[i] / 10 + 1) / 2));
            double value = lerp(share, low[i] / 512, high[i] / 512);
            value = lerp(Math.min(1, (HEIGHT - y) / 24.0), 120, value);
            density[i] = lerp(Math.min(1, (y + 8) / 32.0), 320, value);
        }

        boolean[] rock = new boolean[256 * HEIGHT];
        for (int column = 0; column < 256; column++) {
            int x = column >> 4, z = column & 15, first = ((x >> 2) * 5 + (z >> 2)) * ROWS;
            for (int row = 0; row < ROWS - 1; row++) {
                double lower = interpolate(first + row, x, z), upper = interpolate(first + row + 1, x, z);
                for (int dy = 0; dy < 8; dy++) {
                    int y = row * 8 + dy;
                    double value = lerp(dy * 0.125, lower, upper);
                    rock[column * HEIGHT + y] = seam.blend(column, y, value / 50) > 0;
                }
            }
        }
        return rock;
    }

    private double interpolate(int i, int x, int z) {
        double tx = (x & 3) * 0.25;
        double near = lerp(tx, density[i], density[i + 5 * ROWS]);
        double far = lerp(tx, density[i + ROWS], density[i + 6 * ROWS]);
        return lerp((z & 3) * 0.25, near, far);
    }

    private static double lerp(double t, double from, double to) {
        return from + t * (to - from);
    }
}
