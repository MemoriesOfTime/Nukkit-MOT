package cn.nukkit.level.generator.noise;

import cn.nukkit.level.generator.noise.vanilla.d.NoiseGeneratorImprovedD;
import cn.nukkit.math.NukkitRandom;

import java.util.SplittableRandom;

/**
 * 两组独立的柏林噪声以略有差异的频率叠加，保留原版各气候轴的尺度与振幅。
 * <p>
 * Combines independent Perlin stacks at slightly different frequencies to match vanilla climate scales.
 * <p>
 * Adapted from Minecraft Java Edition 26.4 (<a href="https://www.minecraft.net/">Minecraft</a>), NormalNoise.
 */
public final class ClimateNoise {
    private static final double SECOND_SCALE = 1.0181268882175227;

    private final NoiseGeneratorImprovedD[] first;
    private final NoiseGeneratorImprovedD[] second;
    private final double frequency;
    private final double[] weights;
    private final int activeOctaveCount;
    private byte[] packedPerms;
    private double[] packedParams;

    public ClimateNoise(SplittableRandom random, int firstOctave, double... amplitudes) {
        frequency = Math.scalb(1.0, firstOctave);
        weights = new double[amplitudes.length];
        first = new NoiseGeneratorImprovedD[weights.length];
        second = new NoiseGeneratorImprovedD[weights.length];
        int min = amplitudes.length, max = -1;
        int active = 0;
        for (int i = 0; i < weights.length; i++) {
            if (amplitudes[i] == 0) continue;
            first[i] = new NoiseGeneratorImprovedD(NukkitRandom.seeded(random.nextLong()));
            second[i] = new NoiseGeneratorImprovedD(NukkitRandom.seeded(random.nextLong()));
            min = Math.min(min, i);
            max = i;
            active++;
        }
        if (max < 0) throw new IllegalArgumentException("At least one octave must have nonzero amplitude");
        this.activeOctaveCount = active;
        // 原版按非零倍频跨度估计方差，末尾的零仍参与权重归一化。
        // Only active octaves set the deviation, but trailing zeros still count towards the amplitude sum.
        double deviation = 0.1 * (1 + 1.0 / (max - min + 1));
        double amplitude = 1.0 / (6 * deviation * (2 - Math.scalb(1.0, 1 - amplitudes.length)));
        for (int i = 0; i < weights.length; i++) {
            weights[i] = Math.scalb(amplitudes[i] * amplitude, -i);
        }
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public int activeOctaves() {
        return this.activeOctaveCount;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public byte[] ensurePackedPerms() {
        byte[] p = this.packedPerms;
        if (p != null) {
            return p;
        }
        p = new byte[this.activeOctaveCount * 1024];
        this.packNativeInto(p, 0, null, 0);
        this.packedPerms = p;
        return p;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public double[] ensurePackedParams() {
        double[] d = this.packedParams;
        if (d != null) {
            return d;
        }
        d = new double[this.activeOctaveCount * 8];
        this.packNativeInto(null, 0, d, 0);
        this.packedParams = d;
        return d;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public int packNativeInto(byte[] dstPerms, int permOctaveOffset, double[] dstParams, int paramOctaveOffset) {
        double scale = this.frequency;
        int written = 0;
        for (int i = 0; i < this.weights.length; i++) {
            double w = this.weights[i];
            if (w != 0) {
                NoiseGeneratorImprovedD f = this.first[i];
                NoiseGeneratorImprovedD s = this.second[i];
                if (dstPerms != null) {
                    int pBase = (permOctaveOffset + written) * 1024;
                    int[] fp = f.rawPermutations();
                    int[] sp = s.rawPermutations();
                    for (int k = 0; k < 512; k++) {
                        dstPerms[pBase + k] = (byte) fp[k];
                        dstPerms[pBase + 512 + k] = (byte) sp[k];
                    }
                }
                if (dstParams != null) {
                    int dBase = (paramOctaveOffset + written) * 8;
                    dstParams[dBase] = scale;
                    dstParams[dBase + 1] = w;
                    dstParams[dBase + 2] = f.xCoord;
                    dstParams[dBase + 3] = f.yCoord;
                    dstParams[dBase + 4] = f.zCoord;
                    dstParams[dBase + 5] = s.xCoord;
                    dstParams[dBase + 6] = s.yCoord;
                    dstParams[dBase + 7] = s.zCoord;
                }
                written++;
            }
            scale *= 2;
        }
        return written;
    }

    public double sample(double x, double z) {
        double result = 0;
        double scale = frequency;
        for (int i = 0; i < weights.length; i++) {
            if (weights[i] != 0) {
                double sx = x * scale, sz = z * scale;
                result += weights[i] * (first[i].sampleXZ(sx, sz) + second[i].sampleXZ(sx * SECOND_SCALE, sz * SECOND_SCALE));
            }
            scale *= 2;
        }
        return result;
    }
}
