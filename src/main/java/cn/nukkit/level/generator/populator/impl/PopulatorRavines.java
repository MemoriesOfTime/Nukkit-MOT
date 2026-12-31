package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.ChunkRandom;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.MathHelper;
import cn.nukkit.math.NukkitRandom;

/**
 * 峡谷：又深又窄、两壁参差的裂谷，部分在地表敞开。整条峡谷由起点区块决定，经过的每个区块各自挖出自己的一段。
 * <p>
 * Ravines: deep and narrow rifts with uneven walls, some of them open to the sky. The chunk a ravine starts in decides
 * its whole course, and every chunk along the way digs its own part.
 * <p>
 * Modelled after CanyonWorldCarver of <a href="https://www.minecraft.net/">Minecraft</a> Java Edition.
 */
public class PopulatorRavines extends Populator {
    private static final long SALT = 0x4A71E5L;
    /** 每 1024 个区块的起点数。<p>Starting points per 1024 chunks. */
    private static final int FREQUENCY = 14;
    private static final int MAX_LENGTH = 112;
    private static final int RANGE = MAX_LENGTH / 16 + 1;
    private static final int LAVA_LEVEL = -55;

    /** 预测的地面高出海面的格数。<p>How far the ground is expected to lie above the sea. */
    @FunctionalInterface
    public interface Elevation {
        float at(int x, int z);
    }

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        carve(level, chunk, column -> 1, (x, z) -> Float.MAX_VALUE);
    }

    public void carve(ChunkManager level, FullChunk chunk, PopulatorNoiseCaves.Openness openness, Elevation elevation) {
        int chunkX = chunk.getX(), chunkZ = chunk.getZ();
        for (int x = chunkX - RANGE; x <= chunkX + RANGE; x++) {
            for (int z = chunkZ - RANGE; z <= chunkZ + RANGE; z++) {
                long hash = ChunkRandom.mix(level.getSeed() ^ SALT ^ Level.chunkHash(x, z));
                if ((hash & 1023) >= FREQUENCY) continue;
                Ravine ravine = new Ravine(new ChunkRandom(hash, x, z), x << 4, z << 4);
                if (ravine.passesUnderWater(elevation)) continue;
                for (int i = 0; i < ravine.length; i++) {
                    if (ravine.radius[i] > 0) dig(level, chunk, ravine, i, openness);
                }
            }
        }
    }

    private static final class Ravine {
        private final int length;
        private final double[] x;
        private final double[] y;
        private final double[] z;
        private final double[] radius;
        private final double[] height;
        /** 每一层的收窄程度，形成岩架。<p>How much each layer narrows, which forms ledges. */
        private final float[] narrowing = new float[256];

        Ravine(NukkitRandom random, int minX, int minZ) {
            double x = minX + random.nextBoundedInt(16), y = 10 + random.nextBoundedInt(64), z = minZ + random.nextBoundedInt(16);
            float yaw = random.nextFloat() * 2 * (float) Math.PI, pitch = (random.nextFloat() - 0.5f) / 4;
            // 梯形分布，多数峡谷宽度适中。Trapezoidal, so most ravines are of medium width.
            float thickness = random.nextFloat() * 2 + random.nextFloat() * 4;
            this.length = (int) (MAX_LENGTH * (0.75f + random.nextFloat() * 0.25f));
            this.x = new double[length];
            this.y = new double[length];
            this.z = new double[length];
            this.radius = new double[length];
            this.height = new double[length];
            float narrow = 1;
            for (int i = 0; i < narrowing.length; i++) {
                if (i == 0 || random.nextBoundedInt(3) == 0) narrow = 1 + random.nextFloat() * random.nextFloat();
                narrowing[i] = narrow * narrow;
            }
            float turn = 0, tilt = 0;
            for (int i = 0; i < length; i++) {
                double size = 1.5 + MathHelper.sin(i * (float) Math.PI / length) * thickness;
                x += MathHelper.cos(yaw) * MathHelper.cos(pitch);
                y += MathHelper.sin(pitch);
                z += MathHelper.sin(yaw) * MathHelper.cos(pitch);
                pitch = pitch * 0.7f + tilt * 0.05f;
                yaw += turn * 0.05f;
                tilt = tilt * 0.8f + (random.nextFloat() - random.nextFloat()) * random.nextFloat() * 2;
                turn = turn * 0.5f + (random.nextFloat() - random.nextFloat()) * random.nextFloat() * 4;
                this.x[i] = x;
                this.y[i] = y;
                this.z[i] = z;
                this.height[i] = size * 3 * (0.75f + random.nextFloat() * 0.25f);
                this.radius[i] = random.nextBoundedInt(4) == 0 ? 0 : size * (0.75f + random.nextFloat() * 0.25f);
            }
        }

        // 整条放弃，而不是只在有水的区块停下，否则峡谷会沿区块边界断开。
        // Give up the whole ravine. Stopping only in chunks with water would cut it off along their borders.
        boolean passesUnderWater(Elevation elevation) {
            for (int i = 0; i < length; i += 6) {
                if (elevation.at((int) Math.floor(x[i]), (int) Math.floor(z[i])) < 2) return true;
            }
            return false;
        }
    }

    private static void dig(ChunkManager level, FullChunk chunk, Ravine ravine, int step, PopulatorNoiseCaves.Openness openness) {
        double centerX = ravine.x[step] - (chunk.getX() << 4), centerY = ravine.y[step], centerZ = ravine.z[step] - (chunk.getZ() << 4);
        double radius = ravine.radius[step], height = ravine.height[step];
        int minX = Math.max(0, (int) Math.floor(centerX - radius)), maxX = Math.min(15, (int) Math.floor(centerX + radius));
        int minZ = Math.max(0, (int) Math.floor(centerZ - radius)), maxZ = Math.min(15, (int) Math.floor(centerZ + radius));
        int minY = Math.max(level.getMinBlockY() + 1, (int) Math.floor(centerY - height)), maxY = (int) Math.floor(centerY + height);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                float open = openness.at(x << 4 | z);
                if (open <= 0) continue;
                double dx = (x + 0.5 - centerX) / radius / open, dz = (z + 0.5 - centerZ) / radius / open, flat = dx * dx + dz * dz;
                if (flat >= 1) continue;
                boolean grass = false, dug = false;
                for (int y = PopulatorIcebergs.withoutIceberg(chunk, x, maxY, z); y >= minY; y--) {
                    double dy = (y + 0.5 - centerY) / height;
                    if (flat * ravine.narrowing[y & 255] + dy * dy / 6 < 1) {
                        int block = chunk.getBlockId(x, y, z);
                        if (PopulatorIcebergs.isWater(block, y)) break;
                        grass |= block == GRASS || block == MYCELIUM;
                        if (block != AIR && block != STILL_LAVA) chunk.setBlockId(x, y, z, y <= LAVA_LEVEL ? STILL_LAVA : AIR);
                        dug = true;
                    } else if (dug) {
                        PopulatorCaves.coverFloor(chunk, new BlockVector3(x, y, z), grass);
                        dug = false;
                        grass = false;
                    }
                }
            }
        }
    }
}
