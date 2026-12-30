package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.ChunkRandom;
import cn.nukkit.level.generator.noise.nukkit.f.SimplexF;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;

/**
 * 1.18 起的洞穴：带石柱的大厅（奶酪）、长隧道（意面）与窄缝（面条），以及各有水位的地下湖。
 * 在生成阶段运行，结果只取决于世界种子与坐标，相邻区块自然衔接。
 * <p>
 * The caves of 1.18: halls with pillars (cheese), long tunnels (spaghetti) and narrow cracks (noodles), plus
 * underground lakes with water levels of their own. Runs while the chunk is generated. The result depends only on the
 * world seed and the position, so caves continue across chunk borders.
 */
public class PopulatorNoiseCaves extends Populator {
    private static final int MIN_Y = -60;
    private static final int LAVA_LEVEL = -55;
    /** 河床与海底之下保留的岩层。<p>Rock kept below river and sea beds. */
    private static final int WET_ROOF = 9;
    private static final int DRY_ROOF = 7;
    private static final int HALL_TOP = 56;
    private static final int LAKE_TOP = 40;

    private static final int CELL_XZ = 16, CELL_Y = 12;
    private static final int DRY = Integer.MIN_VALUE;
    private static final int CLOSED = -1;

    private Noises noises;

    private record Noises(long seed, SimplexF hall, SimplexF pillar, SimplexF tunnelA, SimplexF tunnelB, SimplexF crackA,
                          SimplexF crackB, SimplexF region, SimplexF lake) {
        static Noises of(long seed) {
            NukkitRandom random = NukkitRandom.seeded(seed ^ 0xCA5E5L);
            return new Noises(seed, noise(random, 2), noise(random, 1), noise(random, 1), noise(random, 1),
                    noise(random, 1), noise(random, 1), noise(random, 1), noise(random, 1));
        }

        private static SimplexF noise(NukkitRandom random, int octaves) {
            return new SimplexF(random, octaves, 0.45f, 1);
        }
    }

    /** 各列洞穴的宽度比例，0 表示不挖。<p>Scales the width of caves per column. Nothing is dug where it is 0. */
    @FunctionalInterface
    public interface Openness {
        float at(int column);
    }

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        carve(level, chunk, column -> 1);
    }

    public void carve(ChunkManager level, FullChunk chunk, Openness openness) {
        // 0–255 的世界没有足够的深度。Worlds limited to 0–255 are not deep enough.
        if (level.getMinBlockY() > MIN_Y) return;
        if (noises == null || noises.seed != level.getSeed()) noises = Noises.of(level.getSeed());
        Noises noise = noises;

        int chunkX = chunk.getX(), chunkZ = chunk.getZ();
        int[] roof = new int[256];
        float[] width = new float[256];
        int top = MIN_Y;
        for (int i = 0; i < 256; i++) {
            width[i] = openness.at(i);
            roof[i] = width[i] <= 0 ? MIN_Y - 1 : roofOf(chunk, i >> 4, i & 15, noise);
            top = Math.max(top, roof[i]);
        }
        if (top <= MIN_Y) return;

        NoiseGrid halls = new NoiseGrid(chunkX, chunkZ, MIN_Y, Math.min(top, HALL_TOP),
                (x, y, z) -> noise.hall.noise3D(x / 88f, y / 46f, z / 88f, true) - hallLimit(y));
        NoiseGrid tunnelA = new NoiseGrid(chunkX, chunkZ, MIN_Y, top, (x, y, z) -> noise.tunnelA.noise3D(x / 96f, y / 58f, z / 96f, true));
        NoiseGrid tunnelB = new NoiseGrid(chunkX, chunkZ, MIN_Y, top, (x, y, z) -> noise.tunnelB.noise3D(x / 96f, y / 58f, z / 96f, true));
        NoiseGrid crackA = new NoiseGrid(chunkX, chunkZ, MIN_Y, Math.min(top, HALL_TOP), (x, y, z) -> noise.crackA.noise3D(x / 52f, y / 40f, z / 52f, true));
        NoiseGrid crackB = new NoiseGrid(chunkX, chunkZ, MIN_Y, Math.min(top, HALL_TOP), (x, y, z) -> noise.crackB.noise3D(x / 52f, y / 40f, z / 52f, true));
        Lakes lakes = new Lakes(noise, chunkX, chunkZ);

        Pillars pillars = new Pillars(noise, chunkX, chunkZ, top);
        boolean[] dug = new boolean[256 * (top - MIN_Y + 1)];
        for (int cell = 0; cell < tunnelA.cells() * 16; cell++) {
            int row = cell >> 4, cellX = cell >> 2 & 3, cellZ = cell & 3;
            boolean low = row < halls.cells();
            boolean hall = low && halls.max(cellX, row, cellZ) > 0;
            boolean tunnel = Math.max(tunnelA.closestToZero(cellX, row, cellZ), tunnelB.closestToZero(cellX, row, cellZ)) < TUNNEL;
            boolean crack = low && Math.max(crackA.closestToZero(cellX, row, cellZ), crackB.closestToZero(cellX, row, cellZ)) < CRACK;
            if (!hall && !tunnel && !crack) continue;
            for (int i = 0; i < 64; i++) {
                int x = cellX << 2 | i >> 4, z = cellZ << 2 | i >> 2 & 3, y = MIN_Y + (row << 2) + (i & 3);
                if (y > roof[x << 4 | z]) continue;
                float open = width[x << 4 | z];
                boolean cave = tunnel && Math.max(Math.abs(tunnelA.at(x, y, z)), Math.abs(tunnelB.at(x, y, z))) < TUNNEL * open
                        || crack && Math.max(Math.abs(crackA.at(x, y, z)), Math.abs(crackB.at(x, y, z))) < CRACK * open
                        || hall && halls.at(x, y, z) > 0.6f * (1 - open) && !pillars.cover(x, y, z);
                if (cave) dug[(y - MIN_Y) << 8 | x << 4 | z] = true;
            }
        }
        dig(chunk, dug, top, lakes);
    }

    private static final float TUNNEL = 0.082f, CRACK = 0.04f;

    /** 大厅在深处最多，接近地表时消失。<p>Halls are most common at depth and fade out towards the surface. */
    private static float hallLimit(int y) {
        float limit = 0.42f;
        if (y < -46) limit += (-46 - y) * 0.015f;
        if (y > -4) limit += (y + 4) * 0.0045f;
        if (y > 36) limit += (y - 36) * 0.02f;
        return limit;
    }

    /** 该列允许挖到的最高处。<p>The highest block of a column that caves may reach. */
    private static int roofOf(FullChunk chunk, int x, int z, Noises noise) {
        int y = chunk.getHighestBlockAt(x, z, false);
        boolean wet = false;
        while (y > MIN_Y && isWater(chunk.getBlockId(x, y, z))) {
            wet = true;
            y--;
        }
        if (wet) return y - WET_ROOF;
        // 只有部分地区的隧道通到地表，岩顶向那里逐渐变薄。
        // Tunnels only break through the surface in some regions. The rock above them thins out towards those.
        float entrance = noise.region.noise2D((chunk.getX() << 4 | x) / 210f, (chunk.getZ() << 4 | z) / 210f, true);
        return y - (int) Math.max(0, Math.min(DRY_ROOF, (0.2f - entrance) * 70));
    }

    private static boolean isWater(int block) {
        return block == STILL_WATER || block == WATER || block == ICE;
    }

    private static void dig(FullChunk chunk, boolean[] dug, int top, Lakes lakes) {
        for (int i = 0; i < 256; i++) {
            int x = i >> 4, z = i & 15;
            boolean above = false, grass = false;
            for (int y = top; y >= MIN_Y; y--) {
                if (dug[(y - MIN_Y) << 8 | i]) {
                    int content = lakes.contentAt(x, y, z);
                    if (content != CLOSED) {
                        int block = chunk.getBlockId(x, y, z);
                        if (!above) grass = false;
                        grass |= block == GRASS || block == MYCELIUM;
                        chunk.setBlockId(x, y, z, content);
                        above = content == AIR;
                        continue;
                    }
                }
                if (above) PopulatorCaves.coverFloor(chunk, new BlockVector3(x, y, z), grass);
                above = false;
            }
        }
    }

    /** 大厅里的石柱，几乎垂直，因此每 4 格高只取一次噪声。<p>Pillars in halls. They are almost vertical, so one sample serves four blocks of height. */
    private static final class Pillars {
        private final Noises noise;
        private final int minX;
        private final int minZ;
        private final byte[] known;

        Pillars(Noises noise, int chunkX, int chunkZ, int top) {
            this.noise = noise;
            this.minX = chunkX << 4;
            this.minZ = chunkZ << 4;
            this.known = new byte[256 * ((top - MIN_Y >> 2) + 1)];
        }

        boolean cover(int x, int y, int z) {
            int layer = y - MIN_Y >> 2, i = layer << 8 | x << 4 | z;
            if (known[i] == 0) {
                float value = noise.pillar.noise3D((minX + x) / 11f, layer / 17f, (minZ + z) / 11f, true);
                known[i] = (byte) (value > 0.62f ? 1 : -1);
            }
            return known[i] > 0;
        }
    }

    /**
     * 地下水按抖动的 16×12×16 单元划分，每个单元有自己的水位。水位不同的单元之间留出岩壁，水不会悬在空中。
     * <p>
     * Ground water is split into jittered 16×12×16 cells with a level of their own. Rock is left between cells whose
     * levels differ, so water never hangs in the air.
     */
    private static final class Lakes {
        private static final int ROWS = (LAKE_TOP + 24 - MIN_Y) / CELL_Y + 3;
        private static final int BASE_ROW = Math.floorDiv(MIN_Y, CELL_Y) - 1;

        private final int[] centers = new int[9 * ROWS * 3];
        private final int[] levels = new int[9 * ROWS];
        private boolean dry = true;

        Lakes(Noises noise, int chunkX, int chunkZ) {
            for (int i = 0; i < levels.length; i++) {
                int column = i / ROWS, cellX = chunkX - 1 + column / 3, cellZ = chunkZ - 1 + column % 3, row = BASE_ROW + i % ROWS;
                long hash = ChunkRandom.mix(noise.seed ^ cellX * 0x9E3779B97F4A7C15L ^ row * 0xC2B2AE3D27D4EB4FL ^ cellZ * 0x165667B19E3779F9L);
                int x = cellX * CELL_XZ + (int) (hash & 15) * 10 / 16;
                int y = row * CELL_Y + (int) (hash >>> 8 & 15) * 9 / 16;
                int z = cellZ * CELL_XZ + (int) (hash >>> 16 & 15) * 10 / 16;
                centers[i * 3] = x - (chunkX << 4);
                centers[i * 3 + 1] = y;
                centers[i * 3 + 2] = z - (chunkZ << 4);
                levels[i] = levelOf(noise, x, y, z);
                dry &= levels[i] == DRY;
            }
        }

        private static int levelOf(Noises noise, int x, int y, int z) {
            if (y > LAKE_TOP || noise.lake.noise3D(x / 150f, y / 62f, z / 150f, true) < 0.3f) return DRY;
            // 同一片区域共用一个水位，湖面才会连成一片。A whole area shares its level, so lakes form one even surface.
            int area = Math.floorDiv(y, 40);
            float offset = noise.lake.noise3D(Math.floorDiv(x, 64) * 0.7f + 91, area * 3.1f, Math.floorDiv(z, 64) * 0.7f + 57, true);
            return area * 40 + 16 + Math.round(offset * 4) * 3;
        }

        int contentAt(int x, int y, int z) {
            if (y <= LAVA_LEVEL) return STILL_LAVA;
            if (dry) return AIR;
            int row = Math.floorDiv(y, CELL_Y) - BASE_ROW;
            int nearest = -1, second = -1, nearestDistance = Integer.MAX_VALUE, secondDistance = Integer.MAX_VALUE;
            for (int column = 0; column < 9; column++) {
                for (int r = Math.max(0, row - 1); r <= Math.min(ROWS - 1, row + 1); r++) {
                    int i = column * ROWS + r;
                    int dx = centers[i * 3] - x, dy = centers[i * 3 + 1] - y, dz = centers[i * 3 + 2] - z;
                    int distance = dx * dx + dy * dy + dz * dz;
                    if (distance < nearestDistance) {
                        second = nearest;
                        secondDistance = nearestDistance;
                        nearest = i;
                        nearestDistance = distance;
                    } else if (distance < secondDistance) {
                        second = i;
                        secondDistance = distance;
                    }
                }
            }
            if (nearest < 0) return AIR;
            boolean wet = y <= levels[nearest];
            if (second >= 0 && wet != y <= levels[second] && secondDistance - nearestDistance < 26) return CLOSED;
            if (!wet) return AIR;
            return y <= LAVA_LEVEL + 2 ? CLOSED : STILL_WATER;
        }
    }
}
