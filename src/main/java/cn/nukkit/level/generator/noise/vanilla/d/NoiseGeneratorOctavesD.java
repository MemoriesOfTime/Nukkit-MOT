package cn.nukkit.level.generator.noise.vanilla.d;

import cn.nukkit.math.MathHelper;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.utils.nativeaccel.NukkitNative;
import cn.nukkit.utils.nativeaccel.NukkitNativeBackend;

import java.util.Arrays;

public class NoiseGeneratorOctavesD {
    private static final int MAX_NATIVE_OCTAVES = 32;
    private static final int MAX_NATIVE_CELLS = 65536;
    private static final ThreadLocal<double[]> COORDS_SCRATCH = ThreadLocal.withInitial(() -> new double[MAX_NATIVE_OCTAVES * 3]);

    /**
     * Collection of noise generation functions.  Output is combined to produce different octaves of noise.
     */
    private final NoiseGeneratorImprovedD[] generatorCollection;
    private final int octaves;
    private final int[] packedPerms;

    public NoiseGeneratorOctavesD(NukkitRandom seed, int octavesIn) {
        this.octaves = octavesIn;
        this.generatorCollection = new NoiseGeneratorImprovedD[octavesIn];
        int[] perms = (octavesIn > 0 && octavesIn <= MAX_NATIVE_OCTAVES) ? new int[octavesIn * 512] : null;

        for (int i = 0; i < octavesIn; ++i) {
            NoiseGeneratorImprovedD gen = new NoiseGeneratorImprovedD(seed);
            this.generatorCollection[i] = gen;
            if (perms != null) {
                System.arraycopy(gen.rawPermutations(), 0, perms, i * 512, 512);
            }
        }
        this.packedPerms = perms;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public int getOctaves() {
        return this.octaves;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public int[] packedPerms() {
        return this.packedPerms;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public void fillPackedCoords(double[] dst3PerOctave) {
        for (int j = 0; j < this.octaves; ++j) {
            NoiseGeneratorImprovedD g = this.generatorCollection[j];
            int c3 = j * 3;
            dst3PerOctave[c3] = g.xCoord;
            dst3PerOctave[c3 + 1] = g.yCoord;
            dst3PerOctave[c3 + 2] = g.zCoord;
        }
    }

    /*
     * pars:(par2,3,4=noiseOffset ; so that adjacent noise segments connect) (pars5,6,7=x,y,zArraySize),(pars8,10,12 =
     * x,y,z noiseScale)
     */
    public double[] generateNoiseOctaves(double[] noiseArray, int xOffset, int yOffset, int zOffset, int xSize, int ySize, int zSize, double xScale, double yScale, double zScale) {
        if (this.packedPerms != null && NukkitNative.isWorldgenEnabled()
                && xSize > 0 && ySize > 0 && zSize > 0
                && xSize <= MAX_NATIVE_CELLS && ySize <= MAX_NATIVE_CELLS && zSize <= MAX_NATIVE_CELLS) {
            long xy = (long) xSize * (long) ySize;
            long totalLong = xy <= MAX_NATIVE_CELLS ? xy * (long) zSize : -1L;
            if (totalLong > 0L && totalLong <= MAX_NATIVE_CELLS) {
                int total = (int) totalLong;
                double[] out = noiseArray != null ? noiseArray : new double[total];
                if (out.length >= total) {
                    NukkitNativeBackend backend = NukkitNative.backend();
                    if (backend != null) {
                        double[] coords = COORDS_SCRATCH.get();
                        for (int j = 0; j < this.octaves; ++j) {
                            NoiseGeneratorImprovedD g = this.generatorCollection[j];
                            int c3 = j * 3;
                            coords[c3] = g.xCoord;
                            coords[c3 + 1] = g.yCoord;
                            coords[c3 + 2] = g.zCoord;
                        }
                        if (backend.worldgenOctavesD(
                                this.packedPerms, coords, this.octaves,
                                out, xOffset, yOffset, zOffset,
                                xSize, ySize, zSize,
                                xScale, yScale, zScale) == 0) {
                            if (out.length > total) {
                                Arrays.fill(out, total, out.length, 0.0D);
                            }
                            return out;
                        }
                    }
                }
            }
        }
        if (noiseArray == null) {
            noiseArray = new double[xSize * ySize * zSize];
        } else {
            Arrays.fill(noiseArray, 0.0D);
        }

        double d3 = 1.0D;

        for (int j = 0; j < this.octaves; ++j) {
            double d0 = (double) xOffset * d3 * xScale;
            double d1 = (double) yOffset * d3 * yScale;
            double d2 = (double) zOffset * d3 * zScale;
            long k = MathHelper.floor_double_long(d0);
            long l = MathHelper.floor_double_long(d2);
            d0 = d0 - (double) k;
            d2 = d2 - (double) l;
            k = k % 16777216L;
            l = l % 16777216L;
            d0 = d0 + (double) k;
            d2 = d2 + (double) l;
            this.generatorCollection[j].populateNoiseArray(noiseArray, d0, d1, d2, xSize, ySize, zSize, xScale * d3, yScale * d3, zScale * d3, d3);
            d3 /= 2.0D;
        }

        return noiseArray;
    }

    /*
     * Bouncer function to the main one with some default arguments.
     */
    public double[] generateNoiseOctaves(double[] noiseArray, int xOffset, int zOffset, int xSize, int zSize, double xScale, double zScale, double p_76305_10_) {
        return this.generateNoiseOctaves(noiseArray, xOffset, 10, zOffset, xSize, 1, zSize, xScale, 1.0D, zScale);
    }
}
