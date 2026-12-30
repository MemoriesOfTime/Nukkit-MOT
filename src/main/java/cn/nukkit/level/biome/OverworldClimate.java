package cn.nukkit.level.biome;

import cn.nukkit.level.Level;
import cn.nukkit.level.generator.Normal;
import cn.nukkit.level.generator.noise.ClimateNoise;
import cn.nukkit.math.NukkitMath;

import java.util.SplittableRandom;

import static cn.nukkit.level.biome.EnumBiome.*;
import static cn.nukkit.level.generator.noise.nukkit.d.NoiseD.lerp;

/**
 * 按原版 OverworldBiomeBuilder 的气候区间选群系。地表区间铺满水平参数空间，只有洞穴需要比较距离。
 * <p>
 * Uses vanilla OverworldBiomeBuilder ranges. Surface ranges tile the horizontal climate space,
 * so only cave candidates require a distance comparison.
 * <p>
 * Adapted from Minecraft Java Edition 26.4 (<a href="https://www.minecraft.net/">Minecraft</a>),
 * OverworldBiomeBuilder, NoiseData and TerrainProvider. Uses Nukkit's Perlin noise and terrain density.
 */
final class OverworldClimate {
    // Normal 的密度公式中每单位 baseHeight 对应 17 格。/ Normal raises the terrain 17 blocks per base height unit.
    static final int HEIGHT_SCALE = 17;
    private static final double[] TEMPERATURE = {-0.45, -0.15, 0.2, 0.55};
    private static final double[] HUMIDITY = {-0.35, -0.1, 0.1, 0.3};
    private static final double[] EROSION = {-0.78, -0.375, -0.2225, 0.05, 0.45, 0.55};
    // Quantized vanilla spawn-target ranges (x10000): continents start at inland, the rest span the full range.
    private static final long FULL_MIN = -10_000, FULL_MAX = 10_000, INLAND_MIN = -1_100, RIVER_CLEARANCE = 1_600;
    // 格点中心的最大偏移（格）与边界弯曲幅度（4 格为单位）。
    // Largest offset of a cell centre, in cells, and how far borders bend, in quarter-resolution blocks.
    private static final double EDGE_JITTER = 0.45, BEND = 34;
    // 每个方块自身的偏移，使边界两侧零星混杂。Offset of each single block, which speckles both sides of a border.
    private static final double SPECKLE = 0.3;
    // 雪线两侧交错积雪的温度范围。Temperature range over which snow thins out on both sides of the cold border.
    private static final double FROST_RANGE = 0.03;
    private static final double[] RELIEF = {1, 0.85, 0.6};
    private static final EnumBiome[] OCEANS = {NEW_FROZEN_OCEAN, COLD_OCEAN, OCEAN, LUKEWARM_OCEAN, WARM_OCEAN};
    private static final EnumBiome[] DEEP_OCEANS = {DEEP_FROZEN_OCEAN, DEEP_COLD_OCEAN, DEEP_OCEAN, DEEP_LUKEWARM_OCEAN, WARM_OCEAN};
    private static final EnumBiome[][] MIDDLE = {
            {ICE_PLAINS, ICE_PLAINS, ICE_PLAINS, COLD_TAIGA, TAIGA},
            {PLAINS, PLAINS, FOREST, TAIGA, MEGA_SPRUCE_TAIGA},
            {FLOWER_FOREST, PLAINS, FOREST, BIRCH_FOREST, ROOFED_FOREST},
            {SAVANNA, SAVANNA, FOREST, JUNGLE, JUNGLE},
            {DESERT, DESERT, DESERT, DESERT, DESERT}
    };
    private static final EnumBiome[][] MIDDLE_VARIANTS = {
            {ICE_PLAINS_SPIKES, null, COLD_TAIGA, null, null},
            {DAPPLED_FOREST, null, null, null, MEGA_TAIGA},
            {SUNFLOWER_PLAINS, null, null, BIRCH_FOREST_M, null},
            {null, null, PLAINS, JUNGLE_EDGE, BAMBOO_JUNGLE},
            {null, null, null, null, null}
    };
    private static final EnumBiome[][] PLATEAUS = {
            {ICE_PLAINS, ICE_PLAINS, ICE_PLAINS, COLD_TAIGA, COLD_TAIGA},
            {MEADOW, MEADOW, FOREST, TAIGA, MEGA_SPRUCE_TAIGA},
            {MEADOW, MEADOW, MEADOW, MEADOW, PALE_GARDEN},
            {SAVANNA_PLATEAU, SAVANNA_PLATEAU, FOREST, FOREST, JUNGLE},
            {MESA, MESA, MESA, MESA_PLATEAU_F, MESA_PLATEAU_F}
    };
    private static final EnumBiome[][] PLATEAU_VARIANTS = {
            {ICE_PLAINS_SPIKES, null, null, null, null},
            {CHERRY_GROVE, null, MEADOW, MEADOW, MEGA_TAIGA},
            {CHERRY_GROVE, CHERRY_GROVE, FOREST, BIRCH_FOREST, null},
            {null, null, null, null, null},
            {MESA_BRYCE, MESA_BRYCE, null, null, null}
    };

    private final ClimateNoise shift;
    private final ClimateNoise temperatureNoise;
    private final ClimateNoise humidityNoise;
    private final ClimateNoise continentalnessNoise;
    private final ClimateNoise erosionNoise;
    private final ClimateNoise weirdnessNoise;
    private final ClimateNoise bendNoise;
    private final long edgeSeed;
    private final ClimateNoise[] reliefNoise = new ClimateNoise[3];
    private final ClimateNoise frostNoise;

    OverworldClimate(long seed) {
        SplittableRandom random = new SplittableRandom(seed);
        shift = new ClimateNoise(random, -3, 1, 1, 1, 0);
        temperatureNoise = new ClimateNoise(random, -10, 1.5, 0, 1, 0, 0, 0);
        humidityNoise = new ClimateNoise(random, -8, 1, 1, 0, 0, 0, 0);
        continentalnessNoise = new ClimateNoise(random, -9, 1, 1, 2, 2, 2, 1, 1, 1, 1);
        erosionNoise = new ClimateNoise(random, -9, 1, 1, 0, 1, 1);
        weirdnessNoise = new ClimateNoise(random, -7, 1, 2, 1, 0, 0, 0);
        bendNoise = new ClimateNoise(random, -6, 1, 1, 1, 1, 1);
        edgeSeed = random.nextLong();
        for (int i = 0; i < reliefNoise.length; i++) reliefNoise[i] = new ClimateNoise(random, i - 5, 1);
        frostNoise = new ClimateNoise(random, -2, 1, 1, 1);
    }

    /**
     * 方块所在的列。气候每 4×4 格采样一次，方块归入抖动后最近的格点，边界因此像原版一样参差，而不是光滑的曲线。
     * <p>
     * The column that owns a block. Climate is sampled once per 4×4 cell and a block takes the cell whose jittered
     * centre is closest, which gives borders the uneven vanilla outline instead of a smooth curve.
     */
    Column columnAt(int x, int z) {
        long cell = cellAt(x, z);
        return sample(Level.getHashX(cell) << 2, Level.getHashZ(cell) << 2);
    }

    /** 整个区块的 {@link #columnAt}，按 x << 4 | z 排列。<p>{@link #columnAt} for a whole chunk, ordered by x << 4 | z. */
    Column[] columnsOf(int chunkX, int chunkZ) {
        Column[] columns = new Column[256];
        // 抖动最多取到区块外一格，6×6 个气候格即可覆盖。Jitter reaches at most one cell beyond the chunk.
        Column[] cells = new Column[36];
        for (int i = 0; i < columns.length; i++) {
            long cell = cellAt(chunkX << 4 | i >> 4, chunkZ << 4 | i & 15);
            int cellX = Level.getHashX(cell), cellZ = Level.getHashZ(cell);
            int index = (cellX - (chunkX << 2) + 1) * 6 + cellZ - (chunkZ << 2) + 1;
            if (cells[index] == null) cells[index] = sample(cellX << 2, cellZ << 2);
            columns[i] = cells[index];
        }
        return columns;
    }

    private long cellAt(int x, int z) {
        int cellX = (x - 2) >> 2, cellZ = (z - 2) >> 2;
        long speck = mix(Level.chunkHash(x, z) ^ ~edgeSeed);
        double dx = ((x - 2) & 3) * 0.25 + jitter((int) speck, SPECKLE);
        double dz = ((z - 2) & 3) * 0.25 + jitter((int) (speck >>> 32), SPECKLE);
        long nearest = 0;
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i < 4; i++) {
            long cell = Level.chunkHash(cellX + (i >> 1), cellZ + (i & 1));
            long hash = mix(cell ^ edgeSeed);
            double distanceX = (i >> 1) - dx + jitter((int) hash, EDGE_JITTER);
            double distanceZ = (i & 1) - dz + jitter((int) (hash >>> 32), EDGE_JITTER);
            double distance = distanceX * distanceX + distanceZ * distanceZ;
            if (distance < best) {
                best = distance;
                nearest = cell;
            }
        }
        return nearest;
    }

    private static double jitter(int hash, double range) {
        return hash * (range * 0x1p-31);
    }

    private static long mix(long value) {
        value = (value ^ value >>> 30) * 0xBF58476D1CE4E5B9L;
        value = (value ^ value >>> 27) * 0x94D049BB133111EBL;
        return value ^ value >>> 31;
    }

    /** 区块是否可能处于雪线过渡带。<p>Whether the chunk may lie where snow thins out. */
    boolean isNearFrostLine(int chunkX, int chunkZ) {
        return Math.abs(sample(chunkX << 4 | 8, chunkZ << 4 | 8).warmth()) < FROST_RANGE + 0.06;
    }

    /**
     * 过渡带内按细碎噪声决定是否积雪，过渡带以外返回 null，保留群系自身的地表。
     * <p>
     * Decides by fine noise whether snow lies on a block near the frost line. Returns null elsewhere, where the biome
     * keeps its own cover.
     */
    Boolean hasSnow(Column column, int x, int z) {
        double warmth = column.warmth();
        if (Math.abs(warmth) >= FROST_RANGE) return null;
        return warmth < FROST_RANGE * 2.2 * frostNoise.sample(x * 0.25, z * 0.25);
    }

    Column sample(int x, int z) {
        double sx = x * 0.25;
        double sz = z * 0.25;
        return new Column(sx + 4 * shift.sample(sx, sz), sz + 4 * shift.sample(sz, -sx));
    }

    long spawnFitness(long blockX, long blockZ) {
        return sample((int) blockX & ~3, (int) blockZ & ~3).spawnFitness();
    }

    /**
     * 原版 Climate.Parameter.distance 的平方，输入先按 Climate.quantizeCoord 量化。
     * <p>
     * Square of vanilla Climate.Parameter.distance; the value is quantized like Climate.quantizeCoord first.
     */
    static long spawnCost(double value, long min, long max) {
        long quantized = (long) ((float) value * 10000.0F);
        long above = quantized - max + 1;
        long below = min - quantized;
        long distance = above > 0 ? above : Math.max(below, 0);
        return distance * distance;
    }

    private static int band(double value, double[] boundaries) {
        int i = 0;
        while (i < boundaries.length && value >= boundaries[i]) {
            i++;
        }
        return i;
    }

    private static double smoothStep(double low, double high, double value) {
        double t = NukkitMath.clamp((value - low) / (high - low), 0, 1);
        return t * t * (3 - 2 * t);
    }

    final class Column {
        final EnumBiome surface;
        private final double temperature;
        private final double humidity;
        private final double continentalness;
        private final double erosion;
        private final double weirdness;
        private final int temperatureBand;
        private final int humidityBand;
        private final int erosionBand;
        private final boolean variant;
        private Caves caves;

        private final double x;
        private final double z;

        private Column(double x, double z) {
            this.x = x;
            this.z = z;
            // 温湿度只有极低频，边界会沿坐标轴笔直延伸数百格。只弯曲这两项的取样位置，地形高度不依赖它们。
            // Temperature and humidity only carry very low frequencies, so their borders can run dead straight along an
            // axis for hundreds of blocks. Bend the lookup of these two alone. Terrain height depends on neither.
            double bentX = x + BEND * bendNoise.sample(x, z), bentZ = z + BEND * bendNoise.sample(z, -x);
            temperature = temperatureNoise.sample(bentX, bentZ);
            humidity = humidityNoise.sample(bentX, bentZ);
            continentalness = continentalnessNoise.sample(x, z);
            erosion = erosionNoise.sample(x, z);
            weirdness = weirdnessNoise.sample(x, z);
            temperatureBand = band(temperature, TEMPERATURE);
            humidityBand = band(humidity, HUMIDITY);
            erosionBand = band(erosion, EROSION);
            // 原版按区间上界选变体，跨零的整个河谷区间共用一套。
            // Vanilla selects variants by the upper bound of the entire valley interval.
            variant = weirdness > -0.05;
            surface = selectSurface();
        }

        /**
         * 原版 spawn target 的偏差平方和：大陆性须进入 inland，weirdness 避开河谷带。
         * <p>
         * Squared deviation from the vanilla spawn target: inland continents, clear of the river band.
         */
        long spawnFitness() {
            long river = Math.min(spawnCost(weirdness, FULL_MIN, -RIVER_CLEARANCE),
                    spawnCost(weirdness, RIVER_CLEARANCE, FULL_MAX));
            return spawnCost(temperature, FULL_MIN, FULL_MAX)
                    + spawnCost(humidity, FULL_MIN, FULL_MAX)
                    + spawnCost(continentalness, INLAND_MIN, FULL_MAX)
                    + spawnCost(erosion, FULL_MIN, FULL_MAX)
                    + river;
        }

        private double warmth() {
            return temperature - TEMPERATURE[0];
        }

        /** 该列的地下群系；没有独立洞穴群系的高度为 null。<p>The biome below this column, or null where the surface biome wins. */
        EnumBiome caveAt(int y) {
            if (caves == null) caves = new Caves(this);
            return caves.at(y);
        }

        // 高度由连续气候决定，只有插件对默认高度的调整随群系叠加。
        // A biome boundary must not be a height step. Only add changes made to the default by plugins.
        double terrainY() {
            double seaFloor = lerp(smoothStep(-0.51, -0.44, continentalness), -28, -16);
            seaFloor = lerp(smoothStep(-1.1, -1.02, continentalness), 8, seaFloor);
            double land = smoothStep(-0.21, -0.135, continentalness);
            double offset = land == 0 ? seaFloor : lerp(land, seaFloor, landHeight());
            return Normal.seaHeight + offset + HEIGHT_SCALE * (surface.biome.getBaseHeight() - surface.initialBaseHeight);
        }

        private double landHeight() {
            double ridge = 1 - 3 * Math.abs(Math.abs(weirdness) - 2.0 / 3);
            double inland = smoothStep(-0.16, 0.30, continentalness);
            double hills = smoothStep(-0.4, 0.9, ridge);
            double plains = 4 + 8 * hills;
            double windswept = smoothStep(0.4, 0.45, erosion) * (1 - smoothStep(0.55, 0.6, erosion));
            plains += 15 * windswept * inland * smoothStep(-0.5, 0, ridge);

            double plateauErosion = smoothStep(-0.35, -0.1, erosion);
            double plateau = lerp(plateauErosion, 1, smoothStep(-0.1, 0.5, ridge));
            double uplands = plains + 44 * inland * plateau;
            double peak = 14 + 85 * inland + 46 * (1 - smoothStep(-0.85, -0.5, erosion));
            double mountains = lerp(smoothStep(-0.45, 1, ridge), plains, peak);
            double highlands = lerp(smoothStep(-0.5, -0.32, erosion), mountains, uplands);
            double height = lerp(smoothStep(-0.1, 0.2, erosion), highlands, plains);
            height += relief(height);
            // 高原两侧抬高时同步加宽、下切河谷，避免密度平滑把河床抬出水面。
            // Widen and deepen valleys on plateaus so smoothing the banks cannot lift the bed above sea level.
            double valley = inland * (1 - plateauErosion);
            double river = 1 - smoothStep(0, 0.13 + 0.05 * valley, Math.abs(weirdness));
            river *= 1 - smoothStep(-0.04, 0.12, continentalness) * (1 - smoothStep(-0.465, -0.355, erosion));
            height = lerp(river, height, -10 - 11 * valley);
            return lerp(smoothStep(0.55, 0.68, erosion), height, 1 + 8 * hills);
        }

        // 气候噪声过于平缓，山坡会成为光滑的圆顶。叠加逐级细化的山脊与沟壑，幅度随高度增长。
        // Climate alone is so smooth that hills become plain domes. Add ridges and gullies that branch into finer
        // ones and grow with height.
        private double relief(double height) {
            double strength = 1, sum = 0, total = 0;
            for (int i = 0; i < reliefNoise.length; i++) {
                double ridge = 1 - Math.min(1, 2.4 * Math.abs(reliefNoise[i].sample(x, z)));
                ridge *= ridge;
                sum += ridge * strength * RELIEF[i];
                total += RELIEF[i];
                strength = 0.35 + 0.65 * ridge;
            }
            double amplitude = 5 + 34 * smoothStep(8, 45, height) + 22 * smoothStep(55, 115, height);
            return amplitude * (sum / total - 0.28) * 1.6;
        }

        private EnumBiome selectSurface() {
            if (continentalness < -1.05) return MUSHROOM_ISLAND;
            if (continentalness < -0.455) return DEEP_OCEANS[temperatureBand];
            if (continentalness < -0.19) return OCEANS[temperatureBand];

            double absWeirdness = Math.abs(weirdness);
            if (absWeirdness < 0.05) {
                if (erosionBand <= 1 && continentalness >= 0.03) return inland();
                if (erosionBand == 6 && continentalness >= -0.11 && temperatureBand != 0) return swamp();
                return temperatureBand == 0 ? FROZEN_RIVER : RIVER;
            }
            if (absWeirdness < 0.26666667) return lowlands(true);
            if (absWeirdness < 0.4 || absWeirdness >= 0.93333333) return lowlands(false);
            return highlands(absWeirdness >= 0.56666667 && absWeirdness < 0.76666667);
        }

        private EnumBiome lowlands(boolean low) {
            if (continentalness < -0.11) {
                if (erosionBand <= 2) return STONE_BEACH;
                if (erosionBand == 5 && variant) return windswept(middle());
                if (low || (!variant && erosionBand >= 4)) {
                    if (temperatureBand == 0) return COLD_BEACH;
                    return temperatureBand == 4 ? DESERT : BEACH;
                }
                return middle();
            }
            if (erosionBand == 6 && temperatureBand != 0) return swamp();
            if (erosionBand == 5) {
                if (continentalness < 0.03) return windswept(middle());
                return low ? middle() : hills();
            }
            if (erosionBand >= 4) return middle();
            if (!low && erosionBand == 0) return slope();
            if (erosionBand <= 1 && temperatureBand == 0 && (!low || continentalness >= 0.03)) return slope();
            if (!low && erosionBand <= 2 && continentalness >= 0.3) return plateau();
            return erosionBand <= 1 || continentalness >= 0.03 ? inland() : middle();
        }

        private EnumBiome highlands(boolean peak) {
            if (erosionBand == 5) {
                if (continentalness >= 0.03) return hills();
                return windswept(peak ? hills() : middle());
            }
            if (erosionBand >= 4) return middle();
            if (erosionBand >= 2) {
                if (continentalness < 0.03) return middle();
                return erosionBand == 2 || continentalness >= 0.3 ? plateau() : inland();
            }
            if (!peak && continentalness < -0.11) return middle();
            if (erosionBand == 0) return peak || continentalness >= 0.03 ? peak() : slope();
            if (continentalness >= 0.03) return peak ? peak() : slope();
            return temperatureBand == 0 ? slope() : inland();
        }

        private EnumBiome swamp() {
            return temperatureBand >= 3 ? MANGROVE_SWAMP : SWAMP;
        }

        private EnumBiome middle() {
            EnumBiome alternative = MIDDLE_VARIANTS[temperatureBand][humidityBand];
            return variant && alternative != null ? alternative : MIDDLE[temperatureBand][humidityBand];
        }

        private EnumBiome inland() {
            if (temperatureBand != 4) return middle();
            if (humidityBand >= 3) return MESA_PLATEAU_F;
            return variant && humidityBand < 2 ? MESA_BRYCE : MESA;
        }

        private EnumBiome plateau() {
            EnumBiome alternative = PLATEAU_VARIANTS[temperatureBand][humidityBand];
            return variant && alternative != null ? alternative : PLATEAUS[temperatureBand][humidityBand];
        }

        private EnumBiome peak() {
            if (temperatureBand <= 2) return variant ? FROZEN_PEAKS : JAGGED_PEAKS;
            return temperatureBand == 3 ? STONY_PEAKS : inland();
        }

        private EnumBiome slope() {
            if (temperatureBand >= 3) return plateau();
            return humidityBand <= 1 ? SNOWY_SLOPES : GROVE;
        }

        private EnumBiome windswept(EnumBiome fallback) {
            return variant && temperatureBand > 1 && humidityBand < 4 ? SAVANNA_M : fallback;
        }

        private EnumBiome hills() {
            if (temperatureBand >= 3) return middle();
            if (humidityBand >= 3) return EXTREME_HILLS_PLUS;
            return temperatureBand < 2 && humidityBand < 2 ? EXTREME_HILLS_M : EXTREME_HILLS;
        }
    }

    private static final class Caves {
        private final double referenceY;
        private final EnumBiome nearest;
        private final double caveDistance;
        private final double surfaceDistance;
        private final double deepDarkDistance;

        Caves(Column column) {
            referenceY = column.terrainY();

            // 多倍频叠加偶尔会越过 [-1, 1]，此时原版的全范围参数也有距离。
            // Octaves can overshoot [-1, 1], so even a full-range parameter can have a cost.
            double temperature = distanceSquared(column.temperature, -1, 1);
            double humidity = distanceSquared(column.humidity, -1, 1);
            double continentalness = distanceSquared(column.continentalness, -1, 1);
            double erosion = distanceSquared(column.erosion, -1, 1);
            double weirdness = distanceSquared(column.weirdness, -1, 1);
            surfaceDistance = temperature + humidity + erosion + weirdness
                    + distanceSquared(column.continentalness, -1.2, 1);
            deepDarkDistance = temperature + humidity + continentalness + weirdness
                    + distanceSquared(column.erosion, -1, -0.375);

            double dry = distanceSquared(column.humidity, -1, 0.7);
            double dripstone = temperature + dry + erosion + weirdness
                    + distanceSquared(column.continentalness, 0.8, 1);
            double lush = temperature + continentalness + erosion + weirdness
                    + distanceSquared(column.humidity, 0.7, 1);
            double sulfur = temperature + dry + distanceSquared(column.continentalness, -0.19, 0.55)
                    + distanceSquared(column.erosion, 0.45, 1) + distanceSquared(column.weirdness, -1.1, -0.85);
            double ice = dry + erosion + distanceSquared(column.temperature, -1, -0.8)
                    + distanceSquared(column.continentalness, -1.05, -0.19) + distanceSquared(column.weirdness, 0.5, 1.1);
            caveDistance = Math.min(Math.min(dripstone, lush), Math.min(sulfur, ice));
            if (caveDistance == dripstone) nearest = DRIPSTONE_CAVES;
            else if (caveDistance == lush) nearest = LUSH_CAVES;
            else if (caveDistance == sulfur) nearest = SULFUR_CAVES;
            else nearest = ICE_CAVES;
        }

        EnumBiome at(int y) {
            double depth = (referenceY - y) / 128;
            double surface = surfaceDistance + Math.min(depth * depth, (depth - 1) * (depth - 1));
            double cave = caveDistance + distanceSquared(depth, 0.2, 0.9);
            double bottom = deepDarkDistance + (depth - 1.1) * (depth - 1.1);
            if (bottom < surface && bottom < cave) return DEEP_DARK;
            return cave < surface ? nearest : null;
        }

        private static double distanceSquared(double value, double min, double max) {
            double delta = Math.max(0, Math.max(min - value, value - max));
            return delta * delta;
        }
    }
}
