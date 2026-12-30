package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.block.Block;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.Biome;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.biome.type.CoveredBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.MathHelper;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;

import java.util.Map;
import java.util.Random;

/**
 * @author Angelic47
 * Nukkit Project
 */
public class PopulatorCaves extends Populator {
    private static final Map<Biome, Integer> CAVE_FLOORS = Map.of(
            EnumBiome.LUSH_CAVES.biome, Block.MOSS_BLOCK,
            EnumBiome.DRIPSTONE_CAVES.biome, Block.DRIPSTONE_BLOCK,
            EnumBiome.DEEP_DARK.biome, Block.SCULK,
            EnumBiome.SULFUR_CAVES.biome, Block.SULFUR,
            EnumBiome.ICE_CAVES.biome, Block.PACKED_ICE);

    private final int bedrockLayer;

    public PopulatorCaves(int bedrockLayer) {
        this.bedrockLayer = bedrockLayer;
    }

    public PopulatorCaves() {
        this(0);
    }

    protected int checkAreaSize = 8;

    private Random random;
    private ChunkManager level;

    public static int caveRarity = 7;
    public static int caveFrequency = 40;
    public static int caveMinAltitude = 8;
    public static int caveMaxAltitude = 67;
    public static int individualCaveRarity = 25;
    public static int caveSystemFrequency = 1;
    public static int caveSystemPocketChance = 0;
    public static int caveSystemPocketMinSize = 0;
    public static int caveSystemPocketMaxSize = 4;
    public static boolean evenCaveDistribution = false;

    public int worldHeightCap = 128;

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        this.level = level;
        this.random = new Random();
        this.random.setSeed(level.getSeed());
        long worldLong1 = this.random.nextLong();
        long worldLong2 = this.random.nextLong();

        int size = this.checkAreaSize;

        for (int x = chunkX - size; x <= chunkX + size; x++)
            for (int z = chunkZ - size; z <= chunkZ + size; z++) {
                long randomX = x * worldLong1;
                long randomZ = z * worldLong2;
                this.random.setSeed(randomX ^ randomZ ^ level.getSeed());
                generateChunk(x, z, chunk);
            }
    }

    protected void generateLargeCaveNode(long seed, FullChunk chunk, double x, double y, double z) {
        generateCaveNode(seed, chunk, x, y, z, 1.0F + this.random.nextFloat() * 6.0F, 0.0F, 0.0F, -1, -1, 0.5D);
    }

    protected void generateCaveNode(long seed, FullChunk chunk, double x, double y, double z, float radius, float angelOffset, float angel, int angle, int maxAngle, double scale) {
        int chunkX = chunk.getX();
        int chunkZ = chunk.getZ();

        double realX = (chunkX << 4) + 8;
        double realZ = (chunkZ << 4) + 8;

        float f1 = 0.0F;
        float f2 = 0.0F;

        Random localRandom = new Random(seed);

        if (maxAngle <= 0) {
            int checkAreaSize = (this.checkAreaSize << 4) - 16;
            maxAngle = checkAreaSize - localRandom.nextInt(checkAreaSize >> 2);
        }
        boolean isLargeCave = false;

        if (angle == -1) {
            angle = maxAngle >> 1;
            isLargeCave = true;
        }

        int randomAngel = localRandom.nextInt(maxAngle >> 1) + (maxAngle >> 2);
        boolean bigAngel = localRandom.nextInt(6) == 0;

        for (; angle < maxAngle; angle++) {
            double offsetXZ = 1.5D + MathHelper.sin(angle * 3.141593F / maxAngle) * radius * 1.0F;
            double offsetY = offsetXZ * scale;

            float cos = MathHelper.cos(angel);
            float sin = MathHelper.sin(angel);
            x += MathHelper.cos(angelOffset) * cos;
            y += sin;
            z += MathHelper.sin(angelOffset) * cos;

            if (bigAngel)
                angel *= 0.92F;
            else {
                angel *= 0.7F;
            }
            angel += f2 * 0.1F;
            angelOffset += f1 * 0.1F;

            f2 *= 0.9F;
            f1 *= 0.75F;
            f2 += (localRandom.nextFloat() - localRandom.nextFloat()) * localRandom.nextFloat() * 2.0F;
            f1 += (localRandom.nextFloat() - localRandom.nextFloat()) * localRandom.nextFloat() * 4.0F;

            if ((!isLargeCave) && (angle == randomAngel) && (radius > 1.0F) && (maxAngle > 0)) {
                generateCaveNode(localRandom.nextLong(), chunk, x, y, z, localRandom.nextFloat() * 0.5F + 0.5F, angelOffset - 1.570796F, angel / 3.0F, angle, maxAngle, 1.0D);
                generateCaveNode(localRandom.nextLong(), chunk, x, y, z, localRandom.nextFloat() * 0.5F + 0.5F, angelOffset + 1.570796F, angel / 3.0F, angle, maxAngle, 1.0D);
                return;
            }
            if ((!isLargeCave) && (localRandom.nextInt(4) == 0)) {
                continue;
            }

            // Check if distance to working point (x and z) too larger than working radius (maybe ??)
            double distanceX = x - realX;
            double distanceZ = z - realZ;
            double angelDiff = maxAngle - angle;
            double newRadius = radius + 2.0F + 16.0F;
            if (distanceX * distanceX + distanceZ * distanceZ - angelDiff * angelDiff > newRadius * newRadius) {
                return;
            }

            //Boundaries check.
            if ((x < realX - 16.0D - offsetXZ * 2.0D) || (z < realZ - 16.0D - offsetXZ * 2.0D) || (x > realX + 16.0D + offsetXZ * 2.0D) || (z > realZ + 16.0D + offsetXZ * 2.0D))
                continue;

            Vector3 center = new Vector3(x - (chunkX << 4), y, z - (chunkZ << 4));
            if (carve(chunk, center, new Vector3(offsetXZ, offsetY, offsetXZ)) && isLargeCave) break;
        }
    }

    private boolean carve(FullChunk chunk, Vector3 center, Vector3 radius) {
        BlockVector3 from = new BlockVector3(
                MathHelper.floor(center.x - radius.x) - 1,
                Math.max(bedrockLayer + 1, MathHelper.floor(center.y - radius.y) - 1),
                MathHelper.floor(center.z - radius.z) - 1);
        BlockVector3 to = new BlockVector3(
                MathHelper.floor(center.x + radius.x) + 1,
                Math.min(worldHeightCap - 8, MathHelper.floor(center.y + radius.y) + 1),
                MathHelper.floor(center.z + radius.z) + 1);
        BlockVector3 min = new BlockVector3(Math.max(0, from.x), from.y, Math.max(0, from.z));
        BlockVector3 max = new BlockVector3(Math.min(16, to.x), to.y, Math.min(16, to.z));
        if (min.x >= max.x || min.z >= max.z) return true;
        // 连同相邻区块一起检查，否则一侧停下、另一侧照挖，洞穴会沿区块边界断成平面，或在邻区的水边敞开。
        // Look at neighbouring chunks as well. If one side stops while the other keeps digging, the cave ends in a flat
        // wall along the chunk border or opens right next to water on the other side.
        if (touchesWater(chunk, from, to)) return false;

        int depth = max.z - min.z;
        int columns = (max.x - min.x) * depth;
        for (int i = 0; i < columns; i++) {
            int x = min.x + i / depth, z = min.z + i % depth;
            double dx = (x + 0.5 - center.x) / radius.x;
            double dz = (z + 0.5 - center.z) / radius.z;
            if (dx * dx + dz * dz >= 1) continue;
            int floorY = bedrockLayer;
            boolean grassFound = false;
            for (int y = max.y; y > min.y; y--) {
                double dy = (y - 0.5 - center.y) / radius.y;
                if (dy <= -0.7 || dx * dx + dy * dy + dz * dz >= 1) continue;
                Biome biome = EnumBiome.getBiome(chunk.getBiomeId(x, y, z));
                if (!(biome instanceof CoveredBiome) && !CAVE_FLOORS.containsKey(biome)) continue;
                int material = chunk.getBlockId(x, y, z);
                grassFound |= material == Block.GRASS || material == Block.MYCELIUM;
                floorY = y - 1;
                chunk.setBlock(x, y, z, floorY < bedrockLayer + 10 ? Block.LAVA : Block.AIR);
            }
            if (floorY >= bedrockLayer + 10) {
                coverFloor(chunk, new BlockVector3(x, floorY, z), grassFound);
            }
        }
        return true;
    }

    private boolean touchesWater(FullChunk chunk, BlockVector3 min, BlockVector3 max) {
        int depth = max.z - min.z;
        int columns = (max.x - min.x) * depth;
        for (int i = 0; i < columns; i++) {
            int x = min.x + i / depth, z = min.z + i % depth;
            boolean side = x == min.x || x == max.x - 1 || z == min.z || z == max.z - 1;
            FullChunk column = (x | z) >> 4 == 0 ? chunk : level.getChunk(chunk.getX() + (x >> 4), chunk.getZ() + (z >> 4));
            if (column == null) continue;
            for (int y = max.y + 1; y >= min.y - 1; y--) {
                int block = column.getBlockId(x & 15, y, z & 15);
                if (block == Block.WATER || block == Block.STILL_WATER) return true;
                if (!side && y > min.y - 1) y = min.y;
            }
        }
        return false;
    }

    static void coverFloor(FullChunk chunk, BlockVector3 floor, boolean grassFound) {
        int x = floor.x, y = floor.y, z = floor.z;
        int material = chunk.getBlockId(x, y, z);
        Biome biome = EnumBiome.getBiome(chunk.getBiomeId(x, y, z));
        if (grassFound && material == Block.DIRT && biome instanceof CoveredBiome covered) {
            chunk.setFullBlockId(x, y, z, covered.getSurfaceId(x, y, z));
            return;
        }
        if (material != Block.STONE && material != Block.DEEPSLATE) return;
        Integer cover = CAVE_FLOORS.get(biome);
        if (cover != null) chunk.setBlock(x, y, z, cover);
    }

    protected void generateChunk(int chunkX, int chunkZ, FullChunk generatingChunkBuffer) {
        int i = this.random.nextInt(this.random.nextInt(this.random.nextInt(caveFrequency) + 1) + 1);
        if (evenCaveDistribution)
            i = caveFrequency;
        if (this.random.nextInt(100) >= caveRarity)
            i = 0;

        for (int j = 0; j < i; j++) {
            double x = (chunkX << 4) + this.random.nextInt(16);

            int minY = bedrockLayer + caveMinAltitude;
            double y = evenCaveDistribution ? numberInRange(random, minY, caveMaxAltitude)
                    : minY + this.random.nextInt(this.random.nextInt(caveMaxAltitude - minY + 1) + 1);

            double z = (chunkZ << 4) + this.random.nextInt(16);

            int count = caveSystemFrequency;
            boolean largeCaveSpawned = false;
            if (this.random.nextInt(100) <= individualCaveRarity) {
                generateLargeCaveNode(this.random.nextLong(), generatingChunkBuffer, x, y, z);
                largeCaveSpawned = true;
            }

            if ((largeCaveSpawned) || (this.random.nextInt(100) <= caveSystemPocketChance - 1)) {
                count += numberInRange(random, caveSystemPocketMinSize, caveSystemPocketMaxSize);
            }
            while (count > 0) {
                count--;
                float f1 = this.random.nextFloat() * 6.283186f;
                float f2 = (this.random.nextFloat() - 0.5F) * 2.0F / 8.0F;
                float f3 = this.random.nextFloat() * 2.0F + this.random.nextFloat();

                generateCaveNode(this.random.nextLong(), generatingChunkBuffer, x, y, z, f3, f1, f2, 0, 0, 1.0D);
            }
        }
    }

    public static int numberInRange(Random random, int min, int max) {
        return min + random.nextInt(max - min + 1);
    }
}
