package cn.nukkit.level.generator;

import cn.nukkit.Server;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.populator.impl.PopulatorAmethystGeode;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.level.generator.populator.type.PopulatorJigsawStructure;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.MainLogger;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public abstract class Generator implements BlockID {
    public static final int TYPE_OLD = 0;
    public static final int TYPE_INFINITE = 1;
    public static final int TYPE_FLAT = 2;
    public static final int TYPE_NETHER = 3;
    public static final int TYPE_THE_END = 4;
    public static final int TYPE_VOID = 5;

    final List<Populator> structurePopulators = new ArrayList<>();

    public abstract int getId();

    public DimensionData getDimensionData() {
        DimensionData dimensionData = DimensionEnum.getDataFromId(this.getDimension());
        if (dimensionData == null) {
            dimensionData = DimensionEnum.OVERWORLD.getDimensionData();
        }
        return dimensionData;
    }

    @Deprecated
    public int getDimension() {
        return Level.DIMENSION_OVERWORLD;
    }

    private static final Map<String, Class<? extends Generator>> nameList = new HashMap<>();

    private static final Map<Integer, Class<? extends Generator>> typeList = new HashMap<>();

    public static boolean addGenerator(Class<? extends Generator> clazz, String name, int type) {
        name = name.toLowerCase(Locale.ROOT);
        if (clazz != null && !Generator.nameList.containsKey(name)) {
            Generator.nameList.put(name, clazz);
            if (!Generator.typeList.containsKey(type)) {
                Generator.typeList.put(type, clazz);
            }
            return true;
        }
        return false;
    }

    public static String[] getGeneratorList() {
        String[] keys = new String[Generator.nameList.size()];
        return Generator.nameList.keySet().toArray(keys);
    }

    public static Class<? extends Generator> getGenerator(String name) {
        name = name.toLowerCase(Locale.ROOT);
        if (Generator.nameList.containsKey(name)) {
            return Generator.nameList.get(name);
        }
        return OldNormal.class;
    }

    public static Class<? extends Generator> getGenerator(int type) {
        if (Generator.typeList.containsKey(type)) {
            return Generator.typeList.get(type);
        }
        return OldNormal.class;
    }

    public static String getGeneratorName(Class<? extends Generator> c) {
        for (Map.Entry<String, Class<? extends Generator>> entry : Generator.nameList.entrySet()) {
            if (entry.getValue() == c) {
                return entry.getKey();
            }
        }
        return "unknown";
    }

    public static int getGeneratorType(Class<? extends Generator> c) {
        for (Map.Entry<Integer, Class<? extends Generator>> entry : Generator.typeList.entrySet()) {
            if (entry.getValue() == c) {
                return entry.getKey();
            }
        }
        return Generator.TYPE_INFINITE;
    }

    public static CompoundTag loadNBT(final String path) {
        try (final InputStream inputStream = Server.class.getClassLoader().getResourceAsStream(path)) {
            return NBTIO.readCompressed(inputStream);
        } catch (final IOException e) {
            MainLogger.getLogger().error("Error while loading: " + path);
            throw new RuntimeException(e);
        }
    }

    public abstract void init(ChunkManager level, NukkitRandom random);

    public abstract void populateStructure(final int chunkX, final int chunkZ);

    /**
     * 在 population 线程内执行结构 populator，并使用不受 3×3 窗口限制的区块访问器。
     * <p>
     * Runs structure populators inside the population task with an unbounded chunk accessor.
     */
    protected final void runStructurePopulators(final ChunkManager source, final List<Populator> populators,
                                                final int chunkX, final int chunkZ) {
        final BaseFullChunk chunk = source.getChunk(chunkX, chunkZ);
        if (chunk == null || chunk.getProvider() == null) {
            return;
        }

        final long seed = 0xdeadbeef ^ (long) chunkX << 8 ^ chunkZ ^ source.getSeed();
        final ChunkManager structureLevel = new StructureChunkManager(chunk.getProvider(), source.getSeed());
        for (final Populator populator : populators) {
            populator.populate(structureLevel, chunkX, chunkZ, new NukkitRandom(seed), chunk);
        }
    }

    /**
     * 挂载时没有 population 的 3×3 窗口，直接从存档起点恢复。
     * <p>
     * Chunk mounting has no 3x3 population window. Resume from the saved start itself.
     */
    public final void resumeStructures(BaseFullChunk chunk) {
        ChunkManager level = new StructureChunkManager(chunk.getProvider(), chunk.getProvider().getSeed());
        Map<String, Long> starts = chunk.getPendingStructures();
        // 紫水晶洞原本在普通装饰阶段消耗同一随机流，恢复时也只重放该结构。
        // Geodes share the decoration RNG. Resume the geode alone, never the entire decoration pass.
        Long geode = starts.get(PopulatorAmethystGeode.class.getSimpleName());
        if (geode != null) {
            new PopulatorAmethystGeode().populate(level, chunk.getX(), chunk.getZ(), NukkitRandom.fromState(geode), chunk);
        }
        for (Populator populator : this.structurePopulators) {
            Long state = starts.get(populator.getClass().getSimpleName());
            if (state != null && populator instanceof PopulatorJigsawStructure) {
                populator.populate(level, chunk.getX(), chunk.getZ(), NukkitRandom.fromState(state), chunk);
            }
        }
    }

    public abstract void generateChunk(int chunkX, int chunkZ);

    public abstract void populateChunk(int chunkX, int chunkZ);

    public abstract Map<String, Object> getSettings();

    public abstract String getName();

    public abstract Vector3 getSpawn();

    public abstract ChunkManager getChunkManager();
}
