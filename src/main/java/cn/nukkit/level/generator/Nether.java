package cn.nukkit.level.generator;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.Biome;
import cn.nukkit.level.biome.BiomeCells;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.noise.ClimateNoise;
import cn.nukkit.level.generator.populator.impl.*;
import cn.nukkit.level.generator.populator.nether.*;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import com.google.common.collect.ImmutableList;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

public class Nether extends Generator {
    /** 地形的版本，见 {@link Normal#TERRAIN_VERSION}。<p>Version of the terrain, see {@link Normal#TERRAIN_VERSION}. */
    public static final int TERRAIN_VERSION = 1;

    private final List<Populator> generationPopulators = ImmutableList.of(
        new PopulatorBedrock()
    );
    private final List<Populator> populators = ImmutableList.of(
        PopulatorOreVeins.nether(),
        new PopulatorSpring(BlockID.LAVA, BlockID.NETHERRACK, 10, 10, 117),
        new PopulatorGlowStone(),
        new PopulatorNetherWart(),
        new PopulatorNetherFire(FIRE, NETHERRACK)
    );
    private ChunkManager level;
    private NukkitRandom nukkitRandom;
    private NetherTerrain terrain;
    private NetherSurface surface;
    private ClimateNoise temperature;
    private ClimateNoise humidity;
    private BiomeCells cells;

    public Nether() {
        this(Collections.emptyMap());
    }

    public Nether(final Map<String, Object> options) {
        this.structurePopulators.addAll(List.of(
                new PopulatorNetherFortress(),
                new PopulatorBastion(),
                new PopulatorRuinedPortal()
        ));
    }

    @Override
    public int getId() {
        return Generator.TYPE_NETHER;
    }

    @Override
    public int getDimension() {
        return Level.DIMENSION_NETHER;
    }

    @Override
    public void init(final ChunkManager level, final NukkitRandom random) {
        this.level = level;
        nukkitRandom = random;
        nukkitRandom.setSeed(this.level.getSeed());
        terrain = new NetherTerrain(nukkitRandom);
        surface = new NetherSurface(level.getSeed());
        temperature = new ClimateNoise(new SplittableRandom(level.getSeed()), -7, 1, 1);
        humidity = new ClimateNoise(new SplittableRandom(level.getSeed() + 1), -7, 1, 1);
        cells = new BiomeCells(ChunkRandom.mix(level.getSeed()));
    }

    @Override
    public void populateStructure(final int chunkX, final int chunkZ) {
        this.runStructurePopulators(this.level, this.structurePopulators, chunkX, chunkZ);
    }

    @Override
    public void generateChunk(final int chunkX, final int chunkZ) {
        final BaseFullChunk chunk = level.getChunk(chunkX, chunkZ);
        final NukkitRandom random = new ChunkRandom(level.getSeed(), chunkX, chunkZ);
        NetherSeam seam = NetherSeam.of(chunk, level);
        boolean[] rock = terrain.generate(chunkX, chunkZ, seam);
        boolean[] solid = surface.fillSolid(chunk, rock);
        byte[] columns = new byte[256];
        for (int column = 0; column < columns.length; column++) {
            int x = column >> 4, z = column & 15;
            int biome = seam.biomeAt(column, pickBiome(chunkX << 4 | x, chunkZ << 4 | z).id);
            columns[column] = (byte) biome;
            surface.fill(chunk, rock, solid, column, biome);
            chunk.setBlockId(x, 127, z, BlockID.BEDROCK);
            for (int i = 1; i < 5; i++) {
                if (random.nextBoundedInt(5) >= i) chunk.setBlockId(x, 127 - i, z, BlockID.BEDROCK);
            }
        }

        chunk.initializeBiomeColumns(columns);
        for (final Populator populator : generationPopulators) {
            populator.populate(level, chunkX, chunkZ, random, chunk);
        }
        chunk.setTerrainVersion(TERRAIN_VERSION);
    }

    @Override
    public void populateChunk(final int chunkX, final int chunkZ) {
        final BaseFullChunk chunk = level.getChunk(chunkX, chunkZ);
        final NukkitRandom random = new ChunkRandom(level.getSeed(), chunkX, chunkZ);

        for (final Populator populator : populators) {
            populator.populate(level, chunkX, chunkZ, random, chunk);
        }

        this.populateStructure(chunkX, chunkZ);

        // 区块内的每个群系都要装饰，否则植被会沿区块边界笔直中断。
        // Decorate for every biome in the chunk. Vegetation would end in a straight line along chunk borders otherwise.
        boolean[] done = new boolean[Biome.MAX_BIOMES];
        for (int i = 0; i < 256; i++) {
            int id = chunk.getBiomeId(i >> 4, 64, i & 15) & 0xff;
            if (done[id]) continue;
            done[id] = true;
            EnumBiome.getBiome(id).populateChunk(level, chunkX, chunkZ, random);
        }
    }

    @Override
    public Map<String, Object> getSettings() {
        return new HashMap<>();
    }

    @Override
    public String getName() {
        return "nether";
    }

    @Override
    public Vector3 getSpawn() {
        return new Vector3(0, 64, 0);
    }

    @Override
    public ChunkManager getChunkManager() {
        return level;
    }

    public EnumBiome pickBiome(final int x, final int z) {
        long cell = cells.cellAt(x, z);
        int cellX = Level.getHashX(cell), cellZ = Level.getHashZ(cell);
        return selectBiome(temperature.sample(cellX, cellZ), humidity.sample(cellX, cellZ));
    }

    // 原版下界仅采样两个水平参数，偏移也计入距离平方。
    // Vanilla's Nether preset samples two horizontal axes and includes the squared offset in the cost.
    static EnumBiome selectBiome(double temperature, double humidity) {
        double wastes = square(temperature) + square(humidity);
        double valley = square(temperature) + square(humidity + 0.5);
        double crimson = square(temperature - 0.4) + square(humidity);
        double warped = square(temperature) + square(humidity - 0.5) + square(0.375);
        double basalt = square(temperature + 0.5) + square(humidity) + square(0.175);
        double nearest = Math.min(Math.min(valley, crimson), Math.min(warped, basalt));
        if (wastes <= nearest) return EnumBiome.HELL;
        if (valley == nearest) return EnumBiome.SOUL_SAND_VALLEY;
        if (crimson == nearest) return EnumBiome.CRIMSON_FOREST;
        return warped == nearest ? EnumBiome.WARPED_FOREST : EnumBiome.BASALT_DELTAS;
    }

    private static double square(double value) {
        return value * value;
    }
}
