package cn.nukkit.level.biome;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.impl.EndBiome;
import cn.nukkit.level.biome.impl.beach.BeachBiome;
import cn.nukkit.level.biome.impl.beach.ColdBeachBiome;
import cn.nukkit.level.biome.impl.caves.*;
import cn.nukkit.level.biome.impl.cherry.CherryGroveBiome;
import cn.nukkit.level.biome.impl.desert.DesertBiome;
import cn.nukkit.level.biome.impl.desert.DesertHillsBiome;
import cn.nukkit.level.biome.impl.desert.DesertMBiome;
import cn.nukkit.level.biome.impl.extremehills.*;
import cn.nukkit.level.biome.impl.forest.DappledForestBiome;
import cn.nukkit.level.biome.impl.forest.FlowerForestBiome;
import cn.nukkit.level.biome.impl.forest.ForestBiome;
import cn.nukkit.level.biome.impl.forest.ForestHillsBiome;
import cn.nukkit.level.biome.impl.iceplains.IcePlainsBiome;
import cn.nukkit.level.biome.impl.iceplains.IcePlainsHillsBiome;
import cn.nukkit.level.biome.impl.iceplains.IcePlainsSpikesBiome;
import cn.nukkit.level.biome.impl.iceplains.IcePlainsSpikesBiome.PopulatorIceSpikes;
import cn.nukkit.level.biome.impl.jungle.*;
import cn.nukkit.level.biome.impl.mesa.*;
import cn.nukkit.level.biome.impl.mushroom.MushroomIslandBiome;
import cn.nukkit.level.biome.impl.mushroom.MushroomIslandShoreBiome;
import cn.nukkit.level.biome.impl.nether.*;
import cn.nukkit.level.biome.impl.ocean.*;
import cn.nukkit.level.biome.impl.plains.MeadowBiome;
import cn.nukkit.level.biome.impl.plains.PlainsBiome;
import cn.nukkit.level.biome.impl.plains.SunflowerPlainsBiome;
import cn.nukkit.level.biome.impl.river.FrozenRiverBiome;
import cn.nukkit.level.biome.impl.river.RiverBiome;
import cn.nukkit.level.biome.impl.roofedforest.PaleGardenBiome;
import cn.nukkit.level.biome.impl.roofedforest.RoofedForestBiome;
import cn.nukkit.level.biome.impl.roofedforest.RoofedForestMBiome;
import cn.nukkit.level.biome.impl.savanna.SavannaBiome;
import cn.nukkit.level.biome.impl.savanna.SavannaMBiome;
import cn.nukkit.level.biome.impl.savanna.SavannaPlateauBiome;
import cn.nukkit.level.biome.impl.savanna.SavannaPlateauMBiome;
import cn.nukkit.level.biome.impl.swamp.MangroveSwampBiome;
import cn.nukkit.level.biome.impl.swamp.SwampBiome;
import cn.nukkit.level.biome.impl.swamp.SwamplandMBiome;
import cn.nukkit.level.biome.impl.taiga.*;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.populator.impl.MushroomPopulator;
import cn.nukkit.level.generator.populator.impl.PopulatorBambooForest;
import cn.nukkit.level.generator.populator.impl.PopulatorFallenTree;
import cn.nukkit.level.generator.populator.impl.PopulatorOreVeins;
import cn.nukkit.level.generator.populator.impl.PopulatorPumpkin;
import cn.nukkit.level.generator.populator.impl.PopulatorTree;
import cn.nukkit.level.generator.populator.impl.PopulatorUnderwaterFloor;
import cn.nukkit.level.generator.populator.impl.WaterIcePopulator;
import cn.nukkit.level.generator.populator.impl.tree.*;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.level.generator.populator.type.PopulatorSurfaceBlock;
import cn.nukkit.math.NukkitRandom;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * @author DaPorkchop_
 * <p>
 * A more effective way of accessing specific biomes (to prevent Biome.getBiome(Biome.OCEAN) and such)
 * Also just looks cleaner than listing everything as static final in {@link Biome}
 * </p>
 */
public enum EnumBiome {
    OCEAN(0, new OceanBiome()),
    PLAINS(1, new PlainsBiome()),
    DESERT(2, new DesertBiome()),
    EXTREME_HILLS(3, new ExtremeHillsBiome()),
    FOREST(4, new ForestBiome()),
    TAIGA(5, new TaigaBiome()),
    SWAMP(6, new SwampBiome()),
    RIVER(7, new RiverBiome()),
    HELL(8, new WastelandsBiome()),
    END(9, new EndBiome()),
    FROZEN_OCEAN(10, new FrozenOceanBiome()),
    FROZEN_RIVER(11, new FrozenRiverBiome()),
    ICE_PLAINS(12, new IcePlainsBiome()),
    ICE_MOUNTAINS(13, new IcePlainsHillsBiome()),
    MUSHROOM_ISLAND(14, new MushroomIslandBiome()),
    MUSHROOM_ISLAND_SHORE(15, new MushroomIslandShoreBiome()),
    BEACH(16, new BeachBiome()),
    DESERT_HILLS(17, new DesertHillsBiome()),
    FOREST_HILLS(18, new ForestHillsBiome()),
    TAIGA_HILLS(19, new TaigaHillsBiome()),
    EXTREME_HILLS_EDGE(20, new ExtremeHillsEdgeBiome()),
    JUNGLE(21, new JungleBiome()),
    JUNGLE_HILLS(22, new JungleHillsBiome()),
    JUNGLE_EDGE(23, new JungleEdgeBiome()),
    DEEP_OCEAN(24, new DeepOceanBiome()),
    STONE_BEACH(25, new StoneBeachBiome()),
    COLD_BEACH(26, new ColdBeachBiome()),
    BIRCH_FOREST(27, new ForestBiome(ForestBiome.TYPE_BIRCH)),
    BIRCH_FOREST_HILLS(28, new ForestHillsBiome(ForestHillsBiome.TYPE_BIRCH)),
    ROOFED_FOREST(29, new RoofedForestBiome()),
    COLD_TAIGA(30, new ColdTaigaBiome()),
    COLD_TAIGA_HILLS(31, new ColdTaigaHillsBiome()),
    MEGA_TAIGA(32, new MegaTaigaBiome()),
    MEGA_TAIGA_HILLS(33, new MegaTaigaHillsBiome()),
    EXTREME_HILLS_PLUS(34, new ExtremeHillsPlusBiome()),
    SAVANNA(35, new SavannaBiome()),
    SAVANNA_PLATEAU(36, new SavannaPlateauBiome()),
    MESA(37, new MesaBiome()),
    MESA_PLATEAU_F(38, new MesaPlateauFBiome()),
    MESA_PLATEAU(39, new MesaPlateauBiome()),
    WARM_OCEAN(40, new WarmOceanBiome()),
    DEEP_WARM_OCEAN(41, new WarmDeepOceanBiome()),
    LUKEWARM_OCEAN(42, new LukewarmOceanBiome()),
    DEEP_LUKEWARM_OCEAN(43, new LukewarmDeepOceanBiome()),
    COLD_OCEAN(44, new ColdOceanBiome()),
    DEEP_COLD_OCEAN(45, new ColdDeepOceanBiome()),
    NEW_FROZEN_OCEAN(46, new NewFrozenOceanBiome()),
    DEEP_FROZEN_OCEAN(47, new FrozenDeepOceanBiome()),
    // All biomes below this comment are mutated variants of existing biomes
    @Deprecated
    JUNGLE_BAMBOO(48, new BambooJungleBiome()),
    BAMBOO_JUNGLE(48, new BambooJungleBiome()),
    BAMBOO_JUNGLE_HILLS(49, new BambooJungleHillsBiome()),
    SUNFLOWER_PLAINS(129, new SunflowerPlainsBiome()),
    DESERT_M(130, new DesertMBiome()),
    EXTREME_HILLS_M(131, new ExtremeHillsMBiome()),
    FLOWER_FOREST(132, new FlowerForestBiome()),
    TAIGA_M(133, new TaigaMBiome()),
    SWAMPLAND_M(134, new SwamplandMBiome()),
    // No, the following jumps in IDs are NOT mistakes
    ICE_PLAINS_SPIKES(140, new IcePlainsSpikesBiome()),
    JUNGLE_M(149, new JungleMBiome()),
    JUNGLE_EDGE_M(151, new JungleEdgeMBiome()),
    BIRCH_FOREST_M(155, new ForestBiome(ForestBiome.TYPE_BIRCH_TALL)),
    BIRCH_FOREST_HILLS_M(156, new ForestHillsBiome(ForestBiome.TYPE_BIRCH_TALL)),
    ROOFED_FOREST_M(157, new RoofedForestMBiome()),
    COLD_TAIGA_M(158, new ColdTaigaMBiome()),
    MEGA_SPRUCE_TAIGA(160, new MegaSpruceTaigaBiome()),
    MEGA_SPRUCE_TAIGA_HILLS(161, new MegaSpruceTaigaHillsBiome()),
    EXTREME_HILLS_PLUS_M(162, new ExtremeHillsPlusMBiome()),
    SAVANNA_M(163, new SavannaMBiome()),
    SAVANNA_PLATEAU_M(164, new SavannaPlateauMBiome()),
    MESA_BRYCE(165, new MesaBryceBiome()),
    MESA_PLATEAU_F_M(166, new MesaPlateauFMBiome()),
    MESA_PLATEAU_M(167, new MesaPlateauMBiome()),
    SOUL_SAND_VALLEY(178, new SoulSandValleyBiome()),
    CRIMSON_FOREST(179, new CrimsonForestBiome()),
    WARPED_FOREST(180, new WarpedForestBiome()),
    BASALT_DELTAS(181, new BasaltDeltasBiome()),
    JAGGED_PEAKS(182, new JaggedPeaksBiome()),
    FROZEN_PEAKS(183, new FrozenPeaksBiome()),
    SNOWY_SLOPES(184, new SnowySlopesBiome()),
    GROVE(185, new GroveBiome()),
    MEADOW(186, new MeadowBiome()),
    LUSH_CAVES(187, new LushCavesBiome()),
    DRIPSTONE_CAVES(188, new DripstoneCavesBiome()),
    STONY_PEAKS(189, new StonyPeaksBiome()),
    DEEP_DARK(190, new DeepDarkBiome()),
    MANGROVE_SWAMP(191, new MangroveSwampBiome()),
    CHERRY_GROVE(192, new CherryGroveBiome()),
    PALE_GARDEN(193, new PaleGardenBiome()),
    SULFUR_CAVES(194, new SulfurCavesBiome()),
    DAPPLED_FOREST(195, new DappledForestBiome()),
    ICE_CAVES(196, new IceCavesBiome());

    // 只绑定内置实例，插件后加的同类填充器仍按原来的方式运行。
    // Bind only built-in instances. Plugins may add their own instances of the same classes.
    private static final Map<Populator, Biome> COLUMN_FEATURES = new IdentityHashMap<>();

    static {
        for (EnumBiome type : values()) {
            for (Populator feature : type.biome.getPopulators()) {
                if (feature instanceof PopulatorSurfaceBlock || feature instanceof PopulatorTree
                        || feature instanceof PopulatorTreeFeature
                        || feature instanceof JungleTreePopulator || feature instanceof JungleBigTreePopulator
                        || feature instanceof PopulatorBambooForest || feature instanceof DarkOakTreePopulator
                        || feature instanceof SavannaTreePopulator || feature instanceof SpruceBigTreePopulator
                        || feature instanceof SwampTreePopulator || feature instanceof WaterIcePopulator
                        || feature instanceof PopulatorUnderwaterFloor || feature instanceof MushroomPopulator
                        || feature instanceof PopulatorFallenTree || feature instanceof PopulatorPumpkin
                        || feature instanceof PopulatorIceSpikes || feature instanceof PopulatorOreVeins) {
                    COLUMN_FEATURES.put(feature, type.biome);
                }
            }
        }
    }

    public final int id;
    public final Biome biome;
    final float initialBaseHeight;
    final float initialHeightVariation;

    EnumBiome(int id, Biome biome) {
        Biome.register(id, biome);
        this.id = id;
        this.biome = biome;
        this.initialBaseHeight = biome.getBaseHeight();
        this.initialHeightVariation = biome.getHeightVariation();
    }

    /** 只筛选新版主世界的植被落点，允许树冠跨界。<p>Filter roots in modern worlds only. Canopies may cross borders. */
    public static boolean canPlant(Populator feature, int biomeId, ChunkManager level) {
        Biome owner = COLUMN_FEATURES.get(feature);
        return owner == null || owner.getId() == biomeId || level.getMinBlockY() >= 0;
    }

    /**
     * 保留中心群系的插件回调，只为相邻群系补跑按落点筛选的植被和结冰。
     * <p>
     * Preserve the center biome's plugin callbacks. Only run column-aware vegetation and ice for other biomes.
     */
    public static void populateOverworld(ChunkManager level, FullChunk chunk, NukkitRandom random) {
        int cx = chunk.getX(), cz = chunk.getZ();
        int center = chunk.getBiomeId(7, 7);
        Biome primary = getBiome(center);
        primary.populateChunk(level, cx, cz, random);
        boolean iceApplied = primary.isFreezing() && primary.getPopulators().stream().anyMatch(WaterIcePopulator.class::isInstance);
        boolean[] visited = new boolean[Biome.MAX_BIOMES];
        for (int i = 0; i < 256; i++) {
            int id = chunk.getBiomeId(i >> 4, i & 15);
            if (id == center || id < 0 || id >= visited.length || visited[id]) continue;
            visited[id] = true;
            Biome biome = getBiome(id);
            for (Populator feature : biome.getPopulators()) {
                if (COLUMN_FEATURES.get(feature) != biome) continue;
                if (iceApplied && feature instanceof WaterIcePopulator) continue;
                iceApplied |= feature instanceof WaterIcePopulator;
                feature.populate(level, cx, cz, random, chunk);
            }
        }
    }

    /** 未注册的 ID 不能沿用 getBiome 的海洋回退值。<p>Do not treat getBiome's fallback for unknown IDs as ocean. */
    public static boolean isOcean(int id) {
        return id >= 0 && id < Biome.MAX_BIOMES && Biome.biomes[id] instanceof OceanBiome;
    }

    /**
     * Return the biome ID corresponding to the current enum instance.
     *
     * @return The biome ID.
     */
    public int getId() {
        return this.id;
    }

    /**
     * Return the biome corresponding to the current enum instance.
     *
     * @return The biome.
     */
    public Biome getBiome() {
        return this.biome;
    }

    /**
     * You really shouldn't use this method if you can help it, reference the biomes directly!
     *
     * @param id biome id
     * @return biome
     */
    public static Biome getBiome(int id) {
        return Biome.getBiome(id);
    }

    /**
     * You really shouldn't use this method if you can help it, reference the biomes directly!
     *
     * @param name biome name
     * @return biome
     */
    public static Biome getBiome(String name) {
        return Biome.getBiome(name);
    }
}
