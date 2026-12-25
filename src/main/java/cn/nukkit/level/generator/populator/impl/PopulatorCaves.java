package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.block.Block;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.Biome;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.biome.impl.extremehills.ExtremeHillsMBiome;
import cn.nukkit.level.biome.impl.extremehills.FrozenPeaksBiome;
import cn.nukkit.level.biome.impl.extremehills.StoneBeachBiome;
import cn.nukkit.level.biome.impl.extremehills.StonyPeaksBiome;
import cn.nukkit.level.biome.impl.mesa.MesaBiome;
import cn.nukkit.level.biome.type.CoveredBiome;
import cn.nukkit.level.format.ChunkSection;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.generic.EmptyChunkSection;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.level.util.PalettedBlockStorage;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.MathHelper;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import cn.nukkit.utils.nativeaccel.NukkitNative;
import cn.nukkit.utils.nativeaccel.NukkitNativeBackend;

import java.util.Arrays;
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

    private static final int SURFACE_KIND_UNKNOWN = 0;
    private static final int SURFACE_KIND_STATIC = 1;
    private static final int SURFACE_KIND_XZ_LUT = 2;
    private static final int SURFACE_KIND_MESA_DYN = 3;

    private static final ClassValue<Integer> COVERED_SURFACE_KIND = new ClassValue<>() {
        @Override
        protected Integer computeValue(Class<?> type) {
            if (!CoveredBiome.class.isAssignableFrom(type)) {
                return SURFACE_KIND_UNKNOWN;
            }
            if (type == ExtremeHillsMBiome.class
                    || type == FrozenPeaksBiome.class
                    || type == StonyPeaksBiome.class
                    || type == StoneBeachBiome.class) {
                return SURFACE_KIND_XZ_LUT;
            }
            try {
                Class<?> decl = type.getMethod("getSurfaceId", int.class, int.class, int.class).getDeclaringClass();
                if (decl == MesaBiome.class) {
                    return SURFACE_KIND_MESA_DYN;
                }
                if (decl.getName().startsWith("cn.nukkit.level.biome.")
                        && decl != ExtremeHillsMBiome.class
                        && decl != FrozenPeaksBiome.class
                        && decl != StonyPeaksBiome.class
                        && decl != StoneBeachBiome.class) {
                    return SURFACE_KIND_STATIC;
                }
            } catch (NoSuchMethodException | SecurityException ignored) {
                return SURFACE_KIND_UNKNOWN;
            }
            return SURFACE_KIND_UNKNOWN;
        }
    };

    private static final class CaveNativeScratch {
        final int[] cfg13 = new int[13];
        final int[] biomeInfo256 = new int[256];
        final int[] xzLuts = new int[16 * 256];
        final int[] palScratch512 = new int[512];
        final long[] presentBiomes4 = new long[4];
        final byte[] biomes = new byte[384 * 256];
        final int[] cells = new int[384 * 256];
        final int[] dirtyIndices = new int[384 * 256];
    }

    private static final ThreadLocal<CaveNativeScratch> NATIVE_SCRATCH =
            ThreadLocal.withInitial(CaveNativeScratch::new);

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        if (this.getClass() == PopulatorCaves.class
                && chunk.getClass() == LevelDBChunk.class
                && NukkitNative.isTerrainEnabled()
                && tryPopulateNative(level, chunkX, chunkZ, (LevelDBChunk) chunk)) {
            return;
        }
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
        BlockVector3 min = new BlockVector3(
                Math.max(0, MathHelper.floor(center.x - radius.x) - 1),
                Math.max(bedrockLayer + 1, MathHelper.floor(center.y - radius.y) - 1),
                Math.max(0, MathHelper.floor(center.z - radius.z) - 1));
        BlockVector3 max = new BlockVector3(
                Math.min(16, MathHelper.floor(center.x + radius.x) + 1),
                Math.min(worldHeightCap - 8, MathHelper.floor(center.y + radius.y) + 1),
                Math.min(16, MathHelper.floor(center.z + radius.z) + 1));
        if (min.x >= max.x || min.z >= max.z) return true;
        if (touchesWater(chunk, min, max)) return false;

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

    private static boolean touchesWater(FullChunk chunk, BlockVector3 min, BlockVector3 max) {
        int depth = max.z - min.z;
        int columns = (max.x - min.x) * depth;
        for (int i = 0; i < columns; i++) {
            int x = min.x + i / depth, z = min.z + i % depth;
            boolean side = x == min.x || x == max.x - 1 || z == min.z || z == max.z - 1;
            for (int y = max.y + 1; y >= min.y - 1; y--) {
                int block = chunk.getBlockId(x, y, z);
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

    private boolean tryPopulateNative(ChunkManager level, int chunkX, int chunkZ, LevelDBChunk ldb) {
        NukkitNativeBackend backend = NukkitNative.backend();
        if (backend == null || this.checkAreaSize < 1 || this.checkAreaSize > 16 || caveFrequency <= 0) {
            return false;
        }
        int minAllowedY = this.bedrockLayer + caveMinAltitude;
        if (caveMaxAltitude < minAllowedY || caveSystemPocketMaxSize < caveSystemPocketMinSize) {
            return false;
        }
        int chunkMinY = ldb.getSectionOffset() == 0 ? 0 : -(ldb.getSectionOffset() << 4);
        int chunkMaxY = chunkMinY + (ldb.getSections().length << 4) - 1;
        int secLo = Math.max(chunkMinY >> 4, this.bedrockLayer >> 4);
        int secHi = Math.min(chunkMaxY >> 4, (this.worldHeightCap - 7) >> 4);
        while (secHi >= secLo) {
            ChunkSection topSec = ldb.getSection(secHi);
            if (topSec != null && topSec.getClass() != EmptyChunkSection.class) {
                break;
            }
            secHi--;
        }
        if (secLo > secHi) {
            return true;
        }
        int yBase = secLo << 4;
        int yLen = (secHi - secLo + 1) << 4;
        if (yLen <= 0 || yLen > 384) {
            return false;
        }

        CaveNativeScratch sc = NATIVE_SCRATCH.get();
        byte[] biomesBuf = sc.biomes;
        int[] cellsBuf = sc.cells;
        int[] palScratch = sc.palScratch512;
        long[] present = sc.presentBiomes4;
        Arrays.fill(present, 0L);

        boolean has3d = ldb.has3dBiomes();
        byte[] cols2d = has3d ? null : ldb.getBiomeIdArray();
        if (!has3d && cols2d == null) {
            return false;
        }

        PalettedBlockStorage prevBs = null;
        for (int sy = secLo; sy <= secHi; sy++) {
            int dyBase = (sy - secLo) << 4;
            int sectionCellBase = dyBase << 8;
            if (has3d) {
                PalettedBlockStorage bs = ldb.getBiomeStorage(sy);
                if (sy > secLo && bs == prevBs) {
                    System.arraycopy(biomesBuf, (dyBase - 16) << 8, biomesBuf, sectionCellBase, 4096);
                } else if (bs.isEmpty()) {
                    int bId = bs.getBlock(0) & 255;
                    present[bId >>> 6] |= 1L << (bId & 63);
                    Arrays.fill(biomesBuf, sectionCellBase, sectionCellBase + 4096, (byte) bId);
                } else {
                    for (int col = 0; col < 256; col++) {
                        int colCell = col << 4;
                        int outCol = sectionCellBase + col;
                        for (int ly = 0; ly < 16; ly++) {
                            int bId = bs.getBlock(colCell | ly) & 255;
                            present[bId >>> 6] |= 1L << (bId & 63);
                            biomesBuf[outCol + (ly << 8)] = (byte) bId;
                        }
                    }
                }
                prevBs = bs;
            } else {
                if (sy == secLo) {
                    for (int col = 0; col < 256; col++) {
                        int bId = cols2d[col] & 255;
                        present[bId >>> 6] |= 1L << (bId & 63);
                    }
                    for (int ly = 0; ly < 16; ly++) {
                        System.arraycopy(cols2d, 0, biomesBuf, (dyBase + ly) << 8, 256);
                    }
                } else {
                    System.arraycopy(biomesBuf, 0, biomesBuf, sectionCellBase, 4096);
                }
            }

            ChunkSection sec = ldb.getSection(sy);
            if (sec == null || sec.getClass() == EmptyChunkSection.class) {
                Arrays.fill(cellsBuf, sectionCellBase, sectionCellBase + 4096, 0);
            } else if (sec.getClass() == LevelDBChunkSection.class) {
                LevelDBChunkSection ldbSec = (LevelDBChunkSection) sec;
                cn.nukkit.level.format.leveldb.structure.StateBlockStorage st0 = ldbSec.storageForLayer(0);
                if (st0 == null) {
                    Arrays.fill(cellsBuf, sectionCellBase, sectionCellBase + 4096, 0);
                } else if (!st0.exportFullBlockIdsYxz(cellsBuf, sectionCellBase, palScratch)) {
                    for (int lx = 0; lx < 16; lx++) {
                        int xShift = lx << 4;
                        for (int lz = 0; lz < 16; lz++) {
                            int col = xShift | lz;
                            for (int ly = 0; ly < 16; ly++) {
                                cellsBuf[((dyBase + ly) << 8) | col] = ldbSec.getFullBlock(lx, ly, lz) & 0x00FF_FFFF;
                            }
                        }
                    }
                }
            } else {
                return false;
            }
        }

        int[] biomeInfo = sc.biomeInfo256;
        Arrays.fill(biomeInfo, 0);
        int lutSlots = 0;
        for (int w = 0; w < 4; w++) {
            long word = present[w];
            while (word != 0L) {
                int bit = Long.numberOfTrailingZeros(word);
                word &= word - 1L;
                int id = (w << 6) | bit;
                Biome b = EnumBiome.getBiome(id);
                Integer floorBlock = CAVE_FLOORS.get(b);
                if (floorBlock != null && !(b instanceof CoveredBiome)) {
                    biomeInfo[id] = NukkitNativeBackend.CAVE_BIOME_FLAG_CAVE_FLOOR
                            | ((floorBlock & 0x7FF) << Block.DATA_BITS);
                } else if (b instanceof CoveredBiome covered) {
                    if (floorBlock != null) {
                        return false;
                    }
                    int kind = COVERED_SURFACE_KIND.get(b.getClass());
                    if (kind == SURFACE_KIND_STATIC) {
                        biomeInfo[id] = NukkitNativeBackend.CAVE_BIOME_FLAG_COVERED_STATIC
                                | (covered.getSurfaceId(0, 64, 0) & 0x00FF_FFFF);
                    } else if (kind == SURFACE_KIND_XZ_LUT) {
                        if (lutSlots >= 16) {
                            return false;
                        }
                        int slot = lutSlots++;
                        int lutBase = slot << 8;
                        int[] luts = sc.xzLuts;
                        for (int lx = 0; lx < 16; lx++) {
                            int row = lutBase | (lx << 4);
                            for (int lz = 0; lz < 16; lz++) {
                                luts[row | lz] = covered.getSurfaceId(lx, 64, lz) & 0x00FF_FFFF;
                            }
                        }
                        biomeInfo[id] = NukkitNativeBackend.CAVE_BIOME_FLAG_COVERED_XZ_LUT | (slot << 24);
                    } else if (kind == SURFACE_KIND_MESA_DYN) {
                        biomeInfo[id] = NukkitNativeBackend.CAVE_BIOME_FLAG_COVERED_MESA_DYN;
                    } else {
                        return false;
                    }
                }
            }
        }

        int[] cfg = sc.cfg13;
        cfg[0] = this.bedrockLayer;
        cfg[1] = this.checkAreaSize;
        cfg[2] = this.worldHeightCap;
        cfg[3] = caveRarity;
        cfg[4] = caveFrequency;
        cfg[5] = caveMinAltitude;
        cfg[6] = caveMaxAltitude;
        cfg[7] = individualCaveRarity;
        cfg[8] = caveSystemFrequency;
        cfg[9] = caveSystemPocketChance;
        cfg[10] = caveSystemPocketMinSize;
        cfg[11] = caveSystemPocketMaxSize;
        cfg[12] = evenCaveDistribution ? 1 : 0;

        int totalCells = yLen * 256;
        int dirtyCount = backend.worldgenCarveCaves(
                level.getSeed(), chunkX, chunkZ,
                yBase, yLen,
                cfg, MathHelper.rawSinTable(),
                biomeInfo, sc.xzLuts, lutSlots * 256,
                biomesBuf, cellsBuf,
                sc.dirtyIndices, totalCells);
        if (dirtyCount < 0) {
            return false;
        }

        int[] dirty = sc.dirtyIndices;
        for (int i = 0; i < dirtyCount; i++) {
            int idx = dirty[i];
            int dy = idx >>> 8;
            int y = yBase + dy;
            int lx = (idx >>> 4) & 15;
            int lz = idx & 15;
            int val = cellsBuf[idx];
            if ((val & NukkitNativeBackend.CAVE_CELL_DYNAMIC_SURFACE_BIT) != 0) {
                Biome b = EnumBiome.getBiome(biomesBuf[idx] & 255);
                int fullSurface = b instanceof CoveredBiome cb ? cb.getSurfaceId(lx, y, lz) : (val & 0x00FF_FFFF);
                ldb.setFullBlockId(lx, y, lz, fullSurface);
            } else {
                ldb.setFullBlockId(lx, y, lz, val & 0x00FF_FFFF);
            }
        }
        return true;
    }
}
