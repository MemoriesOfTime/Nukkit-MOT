package cn.nukkit.level.generator;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.biome.BiomeSelector.Terrain;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.noise.vanilla.d.NoiseGeneratorOctavesD;
import cn.nukkit.level.generator.noise.vanilla.f.NoiseGeneratorOctavesF;
import cn.nukkit.math.MathHelper;
import cn.nukkit.math.NukkitRandom;

import java.util.function.BiFunction;

import static cn.nukkit.level.generator.noise.nukkit.d.NoiseD.lerp;

/**
 * Normal 的密度网格。相邻区块的公共边使用完全相同的世界坐标和权重。
 * <p>
 * Density grid for Normal. Adjacent chunks use identical samples and weights on shared edges.
 * <p>
 * Adapted from Nukkit's Normal generator by DaPorkchop_, NycuRO and CreeperFace. For Nukkit usage only.
 */
final class OverworldTerrain {
    private static final int[] WEIGHTS = {1, 4, 6, 4, 1};

    private final BiFunction<Integer, Integer, Terrain> sampler;
    private final NoiseGeneratorOctavesD minimum;
    private final NoiseGeneratorOctavesD maximum;
    private final NoiseGeneratorOctavesD main;
    private final ThreadLocal<Grid> grids = ThreadLocal.withInitial(Grid::new);

    OverworldTerrain(NukkitRandom random, BiFunction<Integer, Integer, Terrain> sampler) {
        this.sampler = sampler;
        // 保留旧生成器的随机数消耗顺序，后续的 scaleNoise 和 depthNoise 依赖它。
        // The public scaleNoise and depthNoise generators depend on this RNG order.
        minimum = new NoiseGeneratorOctavesD(random, 16);
        maximum = new NoiseGeneratorOctavesD(random, 16);
        main = new NoiseGeneratorOctavesD(random, 8);
    }

    void generate(FullChunk chunk, NoiseGeneratorOctavesF depthNoise) {
        Grid grid = grids.get();
        int gridX = chunk.getX() << 2, gridZ = chunk.getZ() << 2;
        grid.sampleDepth(depthNoise, gridX, gridZ);
        // 保留原来的缩放精度，用 double 计算坐标，避免远处的整数溢出和公共边舍入差。
        // Keep the original scales but use double coordinates to avoid overflow and mismatched edges.
        main.generateNoiseOctaves(grid.main, gridX, 0, gridZ, 5, 33, 5, 11.406866f, 4.277575f, 11.406866f);
        minimum.generateNoiseOctaves(grid.minimum, gridX, 0, gridZ, 5, 33, 5, 684.412f, 684.412f, 684.412f);
        maximum.generateNoiseOctaves(grid.maximum, gridX, 0, gridZ, 5, 33, 5, 684.412f, 684.412f, 684.412f);

        // 5×5 个密度点各向外采两点，每个气候样本可被多个点复用。
        // A two-sample margin around the 5×5 density grid lets adjacent kernels reuse climate samples.
        for (int i = 0; i < grid.samples.length; i++) {
            int x = (gridX + i / 9 - 2) * 4;
            int z = (gridZ + i % 9 - 2) * 4;
            grid.samples[i] = sampler.apply(x, z);
        }
        for (int i = 0; i < 25; i++) grid.computeDensity(i);
        for (int i = 0; i < 256; i++) grid.fillColumn(chunk, i);
    }

    private static final class Grid {
        private final Terrain[] samples = new Terrain[81];
        private float[] depth;
        private final float[] point = new float[1];
        private final double[] main = new double[5 * 5 * 33];
        private final double[] minimum = new double[main.length];
        private final double[] maximum = new double[main.length];
        private final float[] density = new float[main.length];

        private void sampleDepth(NoiseGeneratorOctavesF noise, int x, int z) {
            // 插件仍按整片网格调用。内置浮点噪声按绝对坐标采样，避免先缩放再加偏移的舍入差。
            // Keep plugin overrides batched. Sample built-in float noise at absolute coordinates to avoid double rounding.
            if (noise.getClass() != NoiseGeneratorOctavesF.class) {
                depth = noise.generateNoiseOctaves(depth, x, z, 5, 5, 200f, 200f, 0.5f);
                return;
            }
            if (depth == null) depth = new float[25];
            for (int i = 0; i < 25; i++) {
                depth[i] = noise.generateNoiseOctaves(point, x + i / 5, z + i % 5, 1, 1, 200f, 200f, 0.5f)[0];
            }
        }

        private void computeDensity(int index) {
            float height = 0, variation = 0;
            int start = (index / 5) * 9 + index % 5;
            for (int dx = 0; dx < 5; dx++) {
                for (int dz = 0; dz < 5; dz++) {
                    var sample = samples[start + dx * 9 + dz];
                    float weight = WEIGHTS[dx] * WEIGHTS[dz] / 256f;
                    height += sample.baseHeight() * weight;
                    variation += sample.variation() * weight;
                }
            }

            float base = (height * 4 - 1) / 8 + depthOffset(depth[index]) * 0.2f;
            float center = 8.5f + base * 8.5f / 2;
            float spread = variation * 0.9f + 0.1f;
            int first = index * 33;
            for (int y = 0; y < 33; y++) {
                int i = first + y;
                double low = minimum[i] / 512, high = maximum[i] / 512;
                // 两组噪声的高度差越大，切换区间越宽，避免在一个网格内跳完整段高差。
                // Widen the blend for large vertical separations so one cell cannot switch the full relief abruptly.
                double width = Math.max(10, Math.abs(high - low) * spread * 2.5);
                double offset = MathHelper.denormalizeClamp(low, high, (main[i] / width + 1) / 2);
                // 保留负偏移的四分之一幅度，让跨越基准面的两端按同一斜率插值。
                // Keep the quarter-strength negative offset but interpolate both sides at the same gradient.
                if (offset < 0) offset *= 0.25;
                float value = (float) (offset - (y - center) * 6 / spread);
                if (y > 29) {
                    float fade = (y - 29) / 3f;
                    value = value * (1 - fade) - 10 * fade;
                }
                density[i] = value;
            }
            // 单层噪声尖峰会形成悬空薄片。对称权重保留线性坡度，不混入顶部渐隐区。
            // A lone spike can leave a thin floating shelf. Symmetric weights preserve linear slopes below the top fade.
            float previous = density[first];
            for (int i = first + 1; i < first + 29; i++) {
                float current = density[i];
                density[i] = (previous + 6 * current + density[i + 1]) / 8;
                previous = current;
            }
        }

        private static float depthOffset(float noise) {
            float depth = noise / 8000;
            if (depth < 0) depth *= -0.3f;
            depth = depth * 3 - 2;
            return depth < 0 ? Math.max(depth / 2, -1) / 1.4f / 2 : Math.min(depth, 1) / 8;
        }

        private void fillColumn(FullChunk chunk, int column) {
            int x = column >> 4, z = column & 15;
            int index = ((x >> 2) * 5 + (z >> 2)) * 33;
            double lower = interpolate(index, x, z);
            for (int y = 0; y < 256; y += 8) {
                double upper = interpolate(++index, x, z);
                for (int dy = 0; dy < 8; dy++) {
                    boolean solid = lerp(dy * 0.125, lower, upper) > 0;
                    if (!solid && y + dy > Normal.seaHeight) continue;
                    chunk.setBlockId(x, y + dy, z, solid ? BlockID.STONE : BlockID.STILL_WATER);
                }
                lower = upper;
            }
        }

        private double interpolate(int i, int x, int z) {
            double tx = (x & 3) * 0.25;
            double near = lerp(tx, density[i], density[i + 5 * 33]);
            double far = lerp(tx, density[i + 33], density[i + 6 * 33]);
            return lerp((z & 3) * 0.25, near, far);
        }
    }
}
