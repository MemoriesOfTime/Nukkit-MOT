package cn.nukkit.level.generator;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.Biome;
import cn.nukkit.level.biome.BiomeSelector;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.noise.vanilla.f.NoiseGeneratorOctavesF;
import cn.nukkit.level.generator.populator.impl.*;
import cn.nukkit.level.generator.populator.overworld.*;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import com.google.common.collect.ImmutableList;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * Nukkit's terrain generator
 * Originally adapted from the PocketMine-MP generator by NycuRO and CreeperFace
 * Mostly rewritten by DaPorkchop_
 * <p>
 * The generator classes, and others related to terrain generation are theirs and are intended for NUKKIT USAGE and should not be copied/translated to other server software
 * such as BukkitPE, ClearSky, Genisys, PocketMine-MP, or others
 */
public class Normal extends Generator {
    public static final int BEDROCK_LAYER = -64;
    /**
     * 地形的版本。改变地形时递增，已探索的区块便会被视为旧地形，由新区块逐渐过渡，无需重置世界。
     * <p>
     * Version of the terrain. Raise it when the terrain changes: chunks explored before count as old and new chunks
     * blend into them, so worlds need no reset.
     */
    public static final int TERRAIN_VERSION = 1;

    private List<Populator> generationPopulators = ImmutableList.of(
            new PopulatorDeepslate(BEDROCK_LAYER),
            new PopulatorGroundCover(),
            new PopulatorIcebergs()
    );
    private final PopulatorNoiseCaves noiseCaves = new PopulatorNoiseCaves();
    private final PopulatorRavines ravines = new PopulatorRavines();
    private final Populator largeVeins = new PopulatorLargeVeins();
    private final Populator caveDecoration = new PopulatorCaveDecoration();
    private List<Populator> populators = ImmutableList.of(
            new PopulatorCaveStone(),
            new PopulatorCaves(BEDROCK_LAYER),
            PopulatorOreVeins.overworld(),
            // 紫水晶洞跨区块写入，必须放在 population 阶段：生成阶段写入会被随后生成的邻块整列覆盖
            // A geode writes across chunks, so it runs in the population pass; writing it during
            // generation lets the later neighbour-generation overwrite the columns
            new PopulatorAmethystGeode(),
            new PopulatorSpring(BlockID.WATER, BlockID.STONE, 6, 8, 255),
            new PopulatorSpring(BlockID.LAVA, BlockID.STONE, 4, 16, 255),
            new PopulatorBedrock(BEDROCK_LAYER)
    );
    public static final int seaHeight = 64; // should be 62
    public NoiseGeneratorOctavesF scaleNoise;
    public NoiseGeneratorOctavesF depthNoise;
    private ChunkManager level;
    private NukkitRandom nukkitRandom;
    private long localSeed1;
    private long localSeed2;
    private BiomeSelector selector;
    private OverworldTerrain terrain;

    public Normal() {
        this(Collections.emptyMap());
    }

    public Normal(Map<String, Object> options) {
        this.structurePopulators.addAll(List.of(
                new PopulatorFossil(),
                new PopulatorShipwreck(),
                new PopulatorSwampHut(),
                new PopulatorDesertPyramid(),
                new PopulatorJungleTemple(),
                new PopulatorIgloo(),
                new PopulatorPillagerOutpost(),
                new PopulatorOceanRuin(),
                new PopulatorVillage(),
                new PopulatorStronghold(),
                new PopulatorMineshaft(),
                new PopulatorDesertWell(),
                new PopulatorBuriedTreasure(),
                new PopulatorDungeon(),
                new PopulatorRuinedPortal(),
                new PopulatorWoodlandMansion(),
                new PopulatorAncientCity(),
                new PopulatorTrialChambers(),
                new PopulatorTrailRuins(),
                new PopulatorAbandonedCamp()
        ));
    }

    @Override
    public int getId() {
        return TYPE_INFINITE;
    }

    @Override
    public ChunkManager getChunkManager() {
        return level;
    }

    @Override
    public String getName() {
        return "normal";
    }

    @Override
    public Map<String, Object> getSettings() {
        return Collections.emptyMap();
    }

    public Biome pickBiome(int x, int z) {
        return this.selector.pickBiome(x, z);
    }

    @Override
    public void init(ChunkManager level, NukkitRandom random) {
        this.level = level;
        this.nukkitRandom = random;
        SplittableRandom random1 = new SplittableRandom();
        this.nukkitRandom.setSeed(this.level.getSeed());
        this.localSeed1 = random1.nextLong();
        this.localSeed2 = random1.nextLong();
        this.nukkitRandom.setSeed(this.level.getSeed());
        this.selector = new BiomeSelector(this.nukkitRandom, level.getSeed());
        this.structurePopulators.removeIf(PopulatorOceanMonument.class::isInstance);
        this.structurePopulators.add(new PopulatorOceanMonument(this.selector));

        this.terrain = new OverworldTerrain(random, usesDefaultBiomePicker()
                ? selector::sampleTerrain : (x, z) -> new BiomeSelector.Terrain(pickBiome(x, z)));
        this.scaleNoise = new NoiseGeneratorOctavesF(random, 10);
        this.depthNoise = new NoiseGeneratorOctavesF(random, 16);
    }

    // 仅覆写 pickBiome 的插件接管高度。群系对象相同也不能据此判断是否覆写。
    // Only an override of pickBiome controls height. An override may return the same biome as the climate.
    private boolean usesDefaultBiomePicker() {
        try {
            return getClass().getMethod("pickBiome", int.class, int.class).getDeclaringClass() == Normal.class;
        } catch (NoSuchMethodException e) {
            throw new AssertionError(e);
        }
    }

    @Override
    public void populateStructure(final int chunkX, final int chunkZ) {
        this.runStructurePopulators(this.level, this.structurePopulators, chunkX, chunkZ);
    }

    @Override
    public void generateChunk(final int chunkX, final int chunkZ) {
        this.nukkitRandom.setSeed(chunkX * localSeed1 ^ chunkZ * localSeed2 ^ this.level.getSeed());

        BaseFullChunk chunk = level.getChunk(chunkX, chunkZ);
        TerrainSeam seam = TerrainSeam.of(chunk, this.level, (x, z) -> this.terrain.surfaceOf(x, z, this.depthNoise));
        this.terrain.generate(chunk, this.depthNoise, seam);
        this.selector.fillBiomes(chunk, this.level.getMinBlockY(), seam::biomeAt);

        //populate chunk
        for (Populator populator : this.generationPopulators) {
            populator.populate(this.level, chunkX, chunkZ, this.nukkitRandom, chunk);
        }
        this.noiseCaves.carve(this.level, chunk, seam::opennessAt);
        this.largeVeins.populate(this.level, chunkX, chunkZ, this.nukkitRandom, chunk);
        this.ravines.carve(this.level, chunk, seam::opennessAt, this.selector::predictElevation);
        this.selector.blendSnow(chunk, this.level.getMaxBlockY());
        chunk.setTerrainVersion(TERRAIN_VERSION);
    }

    @Override
    public void populateChunk(int chunkX, int chunkZ) {
        NukkitRandom random = new ChunkRandom(this.level.getSeed(), chunkX, chunkZ);
        for (Populator populator : this.populators) {
            populator.populate(this.level, chunkX, chunkZ, random, level.getChunk(chunkX, chunkZ));
        }

        this.populateStructure(chunkX, chunkZ);

        this.caveDecoration.populate(level, chunkX, chunkZ, random, level.getChunk(chunkX, chunkZ));
        EnumBiome.populateOverworld(level, level.getChunk(chunkX, chunkZ), random);
    }

    @Override
    public Vector3 getSpawn() {
        // 初始化前没有气候采样器；子类保留旧的出生点契约。
        // Before initialization there is no climate sampler; subclasses keep the legacy spawn contract.
        if (this.selector == null || this.getClass() != Normal.class) {
            return new Vector3(0.5, 256, 0.5);
        }
        Vector3 spawn = this.selector.findSpawn();
        return new Vector3(spawn.x + 0.5, this.level.getMaxBlockY(), spawn.z + 0.5);
    }
}
