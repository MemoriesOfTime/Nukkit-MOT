package cn.nukkit.level.generator;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.Biome;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.biome.impl.nether.NetherBiome;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.noise.ClimateNoise;
import cn.nukkit.level.generator.noise.nukkit.f.SimplexF;
import cn.nukkit.level.generator.object.ore.OreType;
import cn.nukkit.level.generator.populator.impl.*;
import cn.nukkit.level.generator.populator.nether.PopulatorBastion;
import cn.nukkit.level.generator.populator.nether.PopulatorGlowStone;
import cn.nukkit.level.generator.populator.nether.PopulatorNetherFortress;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import cn.nukkit.utils.Utils;
import com.google.common.collect.ImmutableList;

import java.util.*;

public class Nether extends Generator {
    private final int lavaHeight = 32;
    private final List<Populator> generationPopulators = ImmutableList.of(
        new PopulatorBedrock()
    );
    private final List<Populator> populators = ImmutableList.of(
        new PopulatorLava() {{
            setBaseAmount(1);
            setRandomAmount(2);
        }},
        new PopulatorGlowStone(),
        new PopulatorOre(BlockID.NETHERRACK, new OreType[]{
            new OreType(Block.get(BlockID.QUARTZ_ORE), 20, 16, 0, 117, BlockID.NETHERRACK),
            new OreType(Block.get(BlockID.SOUL_SAND), 1, 64, 30, /*31*/ 105, BlockID.NETHERRACK),
            new OreType(Block.get(BlockID.GRAVEL), 2, 64, 5, /*41*/ 105, BlockID.NETHERRACK),
            new OreType(Block.get(BlockID.LAVA), 32, 1, 0, lavaHeight, BlockID.NETHERRACK),
            new OreType(Block.get(BlockID.MAGMA), 32, 16, 26, lavaHeight + 1, BlockID.NETHERRACK),
            new OreType(Block.get(BlockID.NETHER_GOLD_ORE), 5, 16, 10, 117, BlockID.NETHERRACK),
            new OreType(Block.get(BlockID.ANCIENT_DEBRIS), 2, 2, 8, 119, BlockID.NETHERRACK),
            new OreType(Block.get(BlockID.ANCIENT_DEBRIS), 1, 3, 8, 22, BlockID.NETHERRACK),
        }),
        new PopulatorNetherWart(),
        new PopulatorNetherFire(FIRE, NETHERRACK)
    );
    private final SimplexF[] noiseGen = new SimplexF[3];
    private ChunkManager level;
    private NukkitRandom nukkitRandom;
    private ClimateNoise temperature;
    private ClimateNoise humidity;
    private long localSeed1;
    private long localSeed2;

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

        for (int i = 0; i < noiseGen.length; i++) {
            noiseGen[i] = new SimplexF(nukkitRandom, 4, 1 / 4f, 1 / 64f);
        }

        temperature = new ClimateNoise(new SplittableRandom(level.getSeed()), -7, 1, 1);
        humidity = new ClimateNoise(new SplittableRandom(level.getSeed() + 1), -7, 1, 1);

        nukkitRandom.setSeed(this.level.getSeed());
        localSeed1 = Utils.random.nextLong();
        localSeed2 = Utils.random.nextLong();
    }

    @Override
    public void populateStructure(final int chunkX, final int chunkZ) {
        this.runStructurePopulators(this.level, this.structurePopulators, chunkX, chunkZ);
    }

    @Override
    public void generateChunk(final int chunkX, final int chunkZ) {
        final int baseX = chunkX << 4;
        final int baseZ = chunkZ << 4;
        nukkitRandom.setSeed(chunkX * localSeed1 ^ chunkZ * localSeed2 ^ level.getSeed());

        final BaseFullChunk chunk = level.getChunk(chunkX, chunkZ);
        byte[] columns = new byte[256];
        for (int column = 0; column < columns.length; column++) {
            int x = column >> 4, z = column & 15;
            final NetherBiome biome = (NetherBiome) pickBiome(baseX + x, baseZ + z).biome;
            columns[column] = (byte) biome.getId();

            chunk.setBlockId(x, 0, z, BlockID.BEDROCK);
            for (int i = 0; i < nukkitRandom.nextBoundedInt(6); i++) {
                chunk.setBlockId(x, 126 - i, z, biome.getMiddleBlock());
            }
            chunk.setBlockId(x, 126, z, biome.getMiddleBlock());
            chunk.setBlockId(x, 127, z, BlockID.BEDROCK);
            for (int y = 1; y < 127; ++y) {
                if (getNoise(baseX | x, y, baseZ | z) > 0) {
                    chunk.setBlockId(x, y, z, biome.getMiddleBlock());
                    continue;
                }
                if (y <= lavaHeight) {
                    chunk.setBlockId(x, y, z, BlockID.LAVA);
                    chunk.setBlockLight(x, y + 1, z, 15);
                }
            }
            for (int y = 1; y < 127; ++y) {
                if (getNoise(baseX | x, y, baseZ | z) > 0 && chunk.getBlockId(x, y + 1, z) == 0) {
                    chunk.setBlockId(x, y, z, biome.getCoverBlock());
                }
            }
        }

        chunk.initializeBiomeColumns(columns);
        for (final Populator populator : generationPopulators) {
            populator.populate(level, chunkX, chunkZ, nukkitRandom, chunk);
        }
    }

    @Override
    public void populateChunk(final int chunkX, final int chunkZ) {
        final BaseFullChunk chunk = level.getChunk(chunkX, chunkZ);
        nukkitRandom.setSeed(0xdeadbeef ^ (long) chunkX << 8 ^ chunkZ ^ level.getSeed());

        final Biome biome = EnumBiome.getBiome(chunk.getBiomeId(7, 7));

        for (final Populator populator : populators) {
            populator.populate(level, chunkX, chunkZ, nukkitRandom, chunk);
        }

        this.populateStructure(chunkX, chunkZ);

        biome.populateChunk(level, chunkX, chunkZ, nukkitRandom);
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

    public float getNoise(final int x, final int y, final int z) {
        float val = 0f;
        for (int i = 0; i < noiseGen.length; i++) {
            val += noiseGen[i].noise3D(x >> i, y, z >> i, true);
        }
        return val;
    }

    public EnumBiome pickBiome(final int x, final int z) {
        return selectBiome(temperature.sample(x * 0.25, z * 0.25), humidity.sample(x * 0.25, z * 0.25));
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
