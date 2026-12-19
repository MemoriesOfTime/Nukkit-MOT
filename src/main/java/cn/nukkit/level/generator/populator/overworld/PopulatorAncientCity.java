package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.Biome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.populator.type.PopulatorJigsawStructure;
import cn.nukkit.level.generator.structure.AncientCityStructure;
import cn.nukkit.level.generator.structure.RandomSpreadPlacement;
import cn.nukkit.level.generator.structure.jigsaw.JigsawLayout;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.network.protocol.ProtocolInfo;

import java.util.Set;

/**
 * 远古城市只在深暗之域的候选区块起始，结构边缘可以跨越群系。
 * <p>
 * Ancient cities start in deep dark candidate chunks. Their edges may cross biome boundaries.
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>).
 */
public class PopulatorAncientCity extends PopulatorJigsawStructure {

    private static final Set<String> HIGHLANDS = Set.of(
            "extreme_hills", "extreme_hills_mutated", "extreme_hills_plus_trees", "extreme_hills_plus_trees_mutated",
            "ice_mountains", "jagged_peaks", "frozen_peaks", "stony_peaks", "snowy_slopes",
            "savanna_plateau", "savanna_plateau_mutated", "mesa_plateau", "mesa_plateau_mutated",
            "mesa_plateau_stone", "mesa_plateau_stone_mutated");

    static final int SALT = 0x01327220;
    static final int MIN_DISTANCE = 8;
    static final int MAX_DISTANCE = 24;

    /**
     * 原版 {@code setLargeFeatureWithSalt} 的乘数，保证同一区域在任意线程得到同一候选区块。
     * <p>
     * Vanilla {@code setLargeFeatureWithSalt} multipliers, so a region always yields the same chunk.
     */
    private static final long REGION_X_MULTIPLIER = 341873128712L;
    private static final long REGION_Z_MULTIPLIER = 132897987541L;
    private static final long LOOT_SEED_SALT = 0x2545F4914F6CDD1DL;

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        final long seed = level.getSeed();
        if (chunk == null || !isStartChunk(seed, chunkX, chunkZ) || AncientCityStructure.START_Y < level.getMinBlockY()
                || !isDeepDarkStart(chunk, AncientCityStructure.START_Y)) {
            return;
        }

        final JigsawLayout layout = AncientCityStructure.layout(level, chunkX << 4,
                AncientCityStructure.START_Y, chunkZ << 4, randomWithSeed(layoutSeed(seed, chunkX, chunkZ)));
        if (layout.isEmpty()) {
            return;
        }
        // 城市远大于 population 窗口，所有覆盖区块 populate 后再写，避免被后续生成/population 覆盖；
        // 等待范围含胡须外扩的 12 格
        // The city is far wider than the population window, so write only after every covered chunk
        // is populated, preventing later generation/population from overwriting its blocks; the gate
        // includes the 12-block beard margin
        this.whenChunksPopulated(new Start(chunk, 0), AncientCityStructure.gateBounds(layout), world -> {
            AncientCityStructure.applyTerrainAdaptation(level, layout);
            layout.place(level);
            if (world != null) {
                AncientCityStructure.postProcess(world, level, layout,
                        randomWithSeed(layoutSeed(seed, chunkX, chunkZ) ^ LOOT_SEED_SALT));
            }
        });
    }

    static boolean isDeepDarkStart(FullChunk chunk, int y) {
        int biome = chunk.getBiomeId(7, y, 7);
        String name = Biome.getBiomeNameFromId(ProtocolInfo.CURRENT_PROTOCOL, biome);
        if ("deep_dark".equals(name)) return true;
        // Normal 把地表群系复制到整列。没有独立地下群系时，以山地和高原近似低侵蚀区。
        // Normal repeats the surface biome vertically. Approximate low erosion by highlands
        // only when the underground sample has no distinct biome.
        return name != null && HIGHLANDS.contains(name) && biome == chunk.getBiomeId(7, 64, 7);
    }

    /**
     * 该区块是否为所在区域唯一候选：区域种子后按三角分布（两次抽样取平均）取偏移。
     * <p>
     * Whether the chunk is its region's single candidate; offsets use a triangular distribution
     * (two samples averaged) drawn from the region seed.
     */
    static boolean isStartChunk(long seed, int chunkX, int chunkZ) {
        return RandomSpreadPlacement.isCandidate(seed, chunkX, chunkZ, MAX_DISTANCE, MIN_DISTANCE, SALT,
                RandomSpreadPlacement.Spread.TRIANGULAR);
    }

    static int regionCoordinate(int chunk) {
        return Math.floorDiv(chunk, MAX_DISTANCE);
    }

    static long layoutSeed(long seed, int chunkX, int chunkZ) {
        return seed ^ chunkX * REGION_X_MULTIPLIER ^ chunkZ * REGION_Z_MULTIPLIER ^ SALT;
    }

    /**
     * {@code NukkitRandom(long)} 把 -1 当成“取当前时间”，因此用 setSeed 播种。
     * <p>
     * {@code NukkitRandom(long)} treats -1 as "use current time", so seed via {@code setSeed}.
     */
    static NukkitRandom randomWithSeed(long seed) {
        return NukkitRandom.seeded(seed);
    }
}
