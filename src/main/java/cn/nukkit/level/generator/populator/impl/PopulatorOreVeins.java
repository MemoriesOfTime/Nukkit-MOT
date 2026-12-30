package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockStone;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.NukkitRandom;

import java.util.List;

/**
 * 1.18 起的矿脉分布：每种矿石在最佳高度附近呈三角分布，或在一段高度内均匀分布；深板岩与凝灰岩中换成深层矿石。
 * <p>
 * Ore distribution since 1.18. Each ore peaks around its best height or spreads evenly over a range, and turns into its
 * deepslate variant inside deepslate and tuff. Also holds the veins of the Nether.
 */
public class PopulatorOreVeins extends Populator {
    private static final int GRANITE = STONE << Block.DATA_BITS | BlockStone.GRANITE;
    private static final int DIORITE = STONE << Block.DATA_BITS | BlockStone.DIORITE;
    private static final int ANDESITE = STONE << Block.DATA_BITS | BlockStone.ANDESITE;

    /**
     * 群系构造时就会用到本类，那时 EnumBiome 的常量尚未就绪，因此这张表单独延迟加载。
     * <p>
     * Biomes use this class while they are constructed, when the constants of EnumBiome are not set yet. This table needs
     * them, so it is loaded separately.
     */
    private static final class Overworld {
        static final List<Vein> VEINS = List.of(
                blob(DIRT << Block.DATA_BITS, 33).even(7, 0, 160),
                blob(GRAVEL << Block.DATA_BITS, 33).even(14, -64, 319),
                blob(GRANITE, 64).even(2, 0, 60),
                blob(GRANITE, 64).even(1, 64, 128).oneIn(6),
                blob(DIORITE, 64).even(2, 0, 60),
                blob(DIORITE, 64).even(1, 64, 128).oneIn(6),
                blob(ANDESITE, 64).even(2, 0, 60),
                blob(ANDESITE, 64).even(1, 64, 128).oneIn(6),
                blob(TUFF << Block.DATA_BITS, 64).even(2, -64, 0),
                blob(CLAY_BLOCK << Block.DATA_BITS, 33).even(46, -64, 255).in(EnumBiome.LUSH_CAVES),

                ore(COAL_ORE, DEEPSLATE_COAL_ORE, 17).even(30, 136, 319),
                ore(COAL_ORE, DEEPSLATE_COAL_ORE, 17).peaked(20, 0, 192).hidden(0.5f),
                ore(IRON_ORE, DEEPSLATE_IRON_ORE, 9).peaked(90, 80, 384),
                ore(IRON_ORE, DEEPSLATE_IRON_ORE, 9).peaked(10, -24, 56),
                ore(IRON_ORE, DEEPSLATE_IRON_ORE, 4).even(10, -64, 72),
                ore(GOLD_ORE, DEEPSLATE_GOLD_ORE, 9).peaked(4, -64, 32).hidden(0.5f),
                ore(GOLD_ORE, DEEPSLATE_GOLD_ORE, 9).even(1, -64, -48).oneIn(2).hidden(0.5f),
                ore(REDSTONE_ORE, DEEPSLATE_REDSTONE_ORE, 8).even(4, -64, 15),
                ore(REDSTONE_ORE, DEEPSLATE_REDSTONE_ORE, 8).peaked(8, -96, -32),
                ore(DIAMOND_ORE, DEEPSLATE_DIAMOND_ORE, 4).peaked(7, -144, 16).hidden(0.5f),
                ore(DIAMOND_ORE, DEEPSLATE_DIAMOND_ORE, 8).even(2, -64, -4).hidden(0.5f),
                ore(DIAMOND_ORE, DEEPSLATE_DIAMOND_ORE, 12).peaked(1, -144, 16).oneIn(9).hidden(0.7f),
                ore(DIAMOND_ORE, DEEPSLATE_DIAMOND_ORE, 8).peaked(4, -144, 16).hidden(1),
                ore(LAPIS_ORE, DEEPSLATE_LAPIS_ORE, 7).peaked(2, -32, 32),
                ore(LAPIS_ORE, DEEPSLATE_LAPIS_ORE, 7).even(4, -64, 64).hidden(1),
                ore(COPPER_ORE, DEEPSLATE_COPPER_ORE, 10).peaked(16, -16, 112),
                // 溶洞中的铜矿更大。Copper veins are larger in dripstone caves.
                ore(COPPER_ORE, DEEPSLATE_COPPER_ORE, 20).peaked(16, -16, 112).in(EnumBiome.DRIPSTONE_CAVES)
        );
    }

    private static final class NetherOres {
        static final List<Vein> VEINS = List.of(
                blob(MAGMA << Block.DATA_BITS, 33).even(4, 27, 36),
                blob(GRAVEL << Block.DATA_BITS, 33).even(2, 5, 41),
                blob(BLACKSTONE << Block.DATA_BITS, 33).even(2, 5, 31),
                blob(SOUL_SAND << Block.DATA_BITS, 12).even(12, 1, 31).in(EnumBiome.SOUL_SAND_VALLEY),
                blob(QUARTZ_ORE << Block.DATA_BITS, 14).even(16, 10, 117),
                blob(QUARTZ_ORE << Block.DATA_BITS, 14).even(16, 10, 117).in(EnumBiome.BASALT_DELTAS),
                blob(NETHER_GOLD_ORE << Block.DATA_BITS, 10).even(10, 10, 117),
                blob(NETHER_GOLD_ORE << Block.DATA_BITS, 10).even(10, 10, 117).in(EnumBiome.BASALT_DELTAS),
                // 基岩版的远古残骸比 Java 版多。Bedrock Edition has more ancient debris than Java Edition.
                blob(ANCIENT_DEBRIS << Block.DATA_BITS, 3).even(2, 8, 23).hidden(1).loose(),
                blob(ANCIENT_DEBRIS << Block.DATA_BITS, 2).even(3, 8, 119).hidden(1).loose(),
                // 封在岩石中的熔岩。Lava sealed in rock.
                blob(LAVA << Block.DATA_BITS, 1).even(24, 10, 117).hidden(1).loose()
        );
    }

    private static final List<Vein> MOUNTAINS = List.of(
            ore(EMERALD_ORE, DEEPSLATE_EMERALD_ORE, 3).peaked(100, -16, 480),
            ore(MONSTER_EGG, INFESTED_DEEPSLATE, 9).even(14, -64, 63)
    );

    private static final List<Vein> BADLANDS = List.of(
            ore(GOLD_ORE, DEEPSLATE_GOLD_ORE, 9).even(50, 32, 256)
    );

    private final List<Vein> veins;

    private PopulatorOreVeins(List<Vein> veins) {
        this.veins = veins;
    }

    /** 主世界各处都有的岩石团块与矿石。<p>Rock blobs and ores found all over the Overworld. */
    public static PopulatorOreVeins overworld() {
        return new PopulatorOreVeins(Overworld.VEINS);
    }

    /** 下界的岩石团块与矿石。<p>Rock blobs and ores of the Nether. */
    public static PopulatorOreVeins nether() {
        return new PopulatorOreVeins(NetherOres.VEINS);
    }

    /** 山地群系独有的绿宝石与虫蚀石。<p>Emeralds and infested stone, which only mountain biomes have. */
    public static PopulatorOreVeins mountains() {
        return new PopulatorOreVeins(MOUNTAINS);
    }

    /** 恶地额外的金矿。<p>The extra gold of badlands. */
    public static PopulatorOreVeins badlands() {
        return new PopulatorOreVeins(BADLANDS);
    }

    /**
     * 一种矿脉。{@code hidden} 是紧邻空气的方块被放弃的比例，因此挖掘比在洞壁上寻找收获更多。
     * <p>
     * One kind of vein. {@code hidden} is the share of blocks given up when they touch air, so digging pays off more
     * than searching cave walls.
     */
    private record Vein(int stone, int deepslate, int size, int count, int rarity, boolean peaked, int minY, int maxY,
                        float hidden, boolean scattered, EnumBiome biome) {
        Vein even(int count, int minY, int maxY) {
            return new Vein(stone, deepslate, size, count, rarity, false, minY, maxY, hidden, scattered, biome);
        }

        Vein peaked(int count, int minY, int maxY) {
            return new Vein(stone, deepslate, size, count, rarity, true, minY, maxY, hidden, scattered, biome);
        }

        Vein oneIn(int rarity) {
            return new Vein(stone, deepslate, size, count, rarity, peaked, minY, maxY, hidden, scattered, biome);
        }

        Vein hidden(float share) {
            return new Vein(stone, deepslate, size, count, rarity, peaked, minY, maxY, share, scattered, biome);
        }

        /** 零星散布，每处 0 到 {@code size} 块。<p>Scattered loosely, 0 to {@code size} blocks at a time. */
        Vein loose() {
            return new Vein(stone, deepslate, size, count, rarity, peaked, minY, maxY, hidden, true, biome);
        }

        Vein in(EnumBiome biome) {
            return new Vein(stone, deepslate, size, count, rarity, peaked, minY, maxY, hidden, scattered, biome);
        }

        int pickY(NukkitRandom random) {
            int range = maxY - minY;
            if (!peaked) return minY + random.nextBoundedInt(range + 1);
            return minY + random.nextBoundedInt(range / 2 + 1) + random.nextBoundedInt(range - range / 2 + 1);
        }
    }

    private static Vein ore(int stone, int deepslate, int size) {
        return new Vein(stone << Block.DATA_BITS, deepslate << Block.DATA_BITS, size, 1, 1, false, 0, 0, 0, false, null);
    }

    private static Vein blob(int block, int size) {
        return new Vein(block, block, size, 1, 1, false, 0, 0, 0, false, null);
    }

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        int top = level.getMinBlockY();
        for (int i = 0; i < 256; i += 5) top = Math.max(top, chunk.getHighestBlockAt(i >> 4, i & 15, false));
        Rock rock = new Rock(level, chunk);
        for (Vein vein : veins) {
            for (int i = 0; i < vein.count; i++) {
                if (vein.rarity > 1 && random.nextBoundedInt(vein.rarity) != 0) continue;
                int x = random.nextBoundedInt(16), z = random.nextBoundedInt(16), y = vein.pickY(random);
                if (y < level.getMinBlockY() || y > top + vein.size / 8) continue;
                if (vein.biome != null && chunk.getBiomeId(x, y, z) != vein.biome.id) continue;
                if (!EnumBiome.canPlant(this, chunk.getBiomeId(x, z), level)) continue;
                if (vein.scattered) scatter(vein, rock, random, chunkX << 4 | x, y, chunkZ << 4 | z);
                else place(vein, rock, random, chunkX << 4 | x, y, chunkZ << 4 | z);
            }
        }
    }

    private static void scatter(Vein vein, Rock rock, NukkitRandom random, int x, int y, int z) {
        for (int i = random.nextBoundedInt(vein.size + 1); i > 0; i--) {
            rock.replace(vein, random, x + spread(random, i - 1), y + spread(random, i - 1), z + spread(random, i - 1));
        }
    }

    private static int spread(NukkitRandom random, int distance) {
        return Math.round((random.nextFloat() - random.nextFloat()) * distance);
    }

    // 沿一条倾斜线段放置一串球体，中段最粗。A string of spheres along a tilted line, thickest in the middle.
    private static void place(Vein vein, Rock rock, NukkitRandom random, int x, int y, int z) {
        double angle = random.nextFloat() * Math.PI, reach = vein.size / 8.0;
        double lengthX = Math.sin(angle) * reach, lengthZ = Math.cos(angle) * reach;
        int from = y + random.nextBoundedInt(3) - 2, to = y + random.nextBoundedInt(3) - 2;
        double[] radius = new double[vein.size];
        for (int i = 0; i < vein.size; i++) {
            radius[i] = ((Math.sin(Math.PI * i / vein.size) + 1) * random.nextDouble() * vein.size / 16 + 1) / 2;
        }
        double spacing = 2 * Math.sqrt(reach * reach + (to - from) * (to - from) / 4.0) / vein.size;
        for (int i = 0; i < vein.size; i++) {
            if (isInsideAnother(radius, i, spacing)) continue;
            double t = (double) i / vein.size;
            fill(vein, rock, random, x + lengthX * (1 - 2 * t), from + (to - from) * t, z + lengthZ * (1 - 2 * t), radius[i]);
        }
    }

    // 大团块的球体大多完全落在相邻球体之内。In large blobs most spheres lie completely within another one.
    private static boolean isInsideAnother(double[] radius, int index, double spacing) {
        for (int i = 0; i < radius.length; i++) {
            double distance = Math.abs(i - index) * spacing;
            if (radius[i] - distance > radius[index] || i < index && radius[i] - distance == radius[index]) return true;
        }
        return false;
    }

    private static void fill(Vein vein, Rock rock, NukkitRandom random, double centerX, double centerY, double centerZ, double radius) {
        int maxX = (int) Math.floor(centerX + radius), maxY = (int) Math.floor(centerY + radius), maxZ = (int) Math.floor(centerZ + radius);
        for (int blockX = (int) Math.floor(centerX - radius); blockX <= maxX; blockX++) {
            double dx = (blockX + 0.5 - centerX) / radius;
            if (dx * dx >= 1) continue;
            for (int blockZ = (int) Math.floor(centerZ - radius); blockZ <= maxZ; blockZ++) {
                double dz = (blockZ + 0.5 - centerZ) / radius;
                if (dx * dx + dz * dz >= 1) continue;
                for (int blockY = (int) Math.floor(centerY - radius); blockY <= maxY; blockY++) {
                    double dy = (blockY + 0.5 - centerY) / radius;
                    if (dx * dx + dy * dy + dz * dz < 1) rock.replace(vein, random, blockX, blockY, blockZ);
                }
            }
        }
    }

    /** 区块及其相邻区块中的岩石。<p>The rock of a chunk and its neighbours. */
    private static final class Rock {
        private final ChunkManager level;
        private final int minY;
        private final int maxY;
        private FullChunk current;

        Rock(ChunkManager level, FullChunk chunk) {
            this.level = level;
            this.minY = level.getMinBlockY();
            this.maxY = level.getMaxBlockY();
            this.current = chunk;
        }

        void replace(Vein vein, NukkitRandom random, int x, int y, int z) {
            if (y < minY || y > maxY || !select(x, z)) return;
            int block = current.getBlockId(x & 15, y, z & 15);
            boolean deep = block == DEEPSLATE || block == TUFF;
            if (!deep && block != STONE && block != NETHERRACK) return;
            // 相邻区块若有玩家建造过，就不再改动。Leave neighbours alone once players have built there.
            if (current instanceof BaseFullChunk base && base.isStructureProtected()) return;
            if (vein.hidden > 0 && (vein.hidden >= 1 || random.nextFloat() < vein.hidden) && touchesAir(x, y, z)) return;
            select(x, z);
            current.setFullBlockId(x & 15, y, z & 15, deep ? vein.deepslate : vein.stone);
        }

        private boolean touchesAir(int x, int y, int z) {
            return isAir(x + 1, y, z) || isAir(x - 1, y, z) || isAir(x, y + 1, z)
                    || isAir(x, y - 1, z) || isAir(x, y, z + 1) || isAir(x, y, z - 1);
        }

        private boolean isAir(int x, int y, int z) {
            return y >= minY && y <= maxY && select(x, z) && current.getBlockId(x & 15, y, z & 15) == AIR;
        }

        private boolean select(int x, int z) {
            if (current == null || current.getX() != x >> 4 || current.getZ() != z >> 4) {
                current = level.getChunk(x >> 4, z >> 4);
            }
            return current != null;
        }
    }
}
