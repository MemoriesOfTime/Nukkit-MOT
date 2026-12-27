package cn.nukkit.level.biome;

import cn.nukkit.GameVersion;
import cn.nukkit.Server;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.network.protocol.ProtocolInfo;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public abstract class Biome implements BlockID {

    public static final int MAX_BIOMES = 256;
    public static final Biome[] biomes = new Biome[MAX_BIOMES];
    public static final List<Biome> unorderedBiomes = new ObjectArrayList<>();
    private static final Int2ObjectMap<String> runtimeId2Identifier = new Int2ObjectOpenHashMap<>();
    private static final CompoundTag biomeDefinitions;

    private final ArrayList<Populator> populators = new ArrayList<>();
    private int id;
    private float baseHeight = 0.1f;
    private float heightVariation = 0.3f;

    static {
        String name = "biome_id_map.json";
        if (Server.getInstance().netEaseMode) {
            name = "biome_id_map_netease.json";
        }
        try (InputStream stream = Biome.class.getClassLoader().getResourceAsStream(name)) {
            JsonObject json = JsonParser.parseReader(new InputStreamReader(stream)).getAsJsonObject();
            for (String identifier : json.keySet()) {
                int biomeId = json.get(identifier).getAsInt();
                runtimeId2Identifier.put(biomeId, identifier);
            }
        } catch (NullPointerException | IOException e) {
            throw new AssertionError("Unable to load biome mapping from biome_id_map.json", e);
        }

        //TODO Multiversion
        try (InputStream stream = Biome.class.getClassLoader().getResourceAsStream("biome_definitions_786.dat")) {
            if (stream == null) {
                throw new AssertionError("Unable to locate block biome_definitions_786");
            }
            biomeDefinitions = (CompoundTag) NBTIO.readTag(new BufferedInputStream(stream), ByteOrder.LITTLE_ENDIAN, true);
        } catch (IOException e) {
            throw new AssertionError("Unable to locate block biome_definitions_786", e);
        }

        loadMissingBiomeDefinitions();
    }

    /**
     * 读取 1.26.70 群系定义，补齐 786.dat 缺失的 194–196（降雨、标签与基础标量）。
     * <p>
     * Loads the 1.26.70 biome definitions to fill 194-196 missing from 786.dat (rain, tags and basic scalars).
     */
    private static void loadMissingBiomeDefinitions() {
        try (InputStream stream = Biome.class.getClassLoader().getResourceAsStream("biome/stripped_biome_definitions_2259.json")) {
            if (stream == null) {
                throw new AssertionError("Unable to locate biome/stripped_biome_definitions_2259.json");
            }
            JsonObject json = JsonParser.parseReader(new InputStreamReader(stream)).getAsJsonObject();
            for (String key : json.keySet()) {
                String identifier = key.startsWith("minecraft:") ? key.substring("minecraft:".length()) : key;
                if (biomeDefinitions.contains(identifier)) continue;
                JsonObject data = json.getAsJsonObject(key);
                ListTag<StringTag> tags = new ListTag<>("tags");
                for (JsonElement tag : data.getAsJsonArray("tags")) {
                    tags.add(new StringTag("", tag.getAsString()));
                }
                float scale = data.get("scale").getAsFloat();
                biomeDefinitions.putCompound(new CompoundTag(identifier)
                        .putBoolean("rain", data.get("rain").getAsBoolean())
                        .putList(tags)
                        .putFloat("temperature", data.get("temperature").getAsFloat())
                        .putFloat("downfall", data.get("downfall").getAsFloat())
                        .putFloat("depth", data.get("depth").getAsFloat())
                        .putFloat("height", scale)
                        .putFloat("scale", scale));
            }
        } catch (IOException e) {
            throw new AssertionError("Unable to locate biome/stripped_biome_definitions_2259.json", e);
        }
    }

    public static String getBiomeNameFromId(int protocol, int biomeId) {
        return runtimeId2Identifier.get(biomeId);
    }

    public static int getBiomeIdOrCorrect(int biomeId) {
        return getBiomeIdOrCorrect(GameVersion.getLastVersion(), biomeId);
    }

    public static int getBiomeIdOrCorrect(GameVersion protocol, int biomeId) {
        if (runtimeId2Identifier.containsKey(biomeId) && (protocol == null || isBiomeSupported(protocol, biomeId))) {
            return biomeId;
        }
        return EnumBiome.OCEAN.id;
    }

    private static boolean isBiomeSupported(GameVersion protocol, int biomeId) {
        return switch (biomeId) {
            case 182, 183, 184, 185, 186, 187, 188, 189 -> protocol.getProtocol() >= ProtocolInfo.v1_18_0;
            // 与 Level.getChunkProtocol 使用同一调色板边界，避免重发时改变群系。
            case 190, 191 -> protocol.getProtocol() >= ProtocolInfo.v1_19_0_29;
            case 192 -> protocol.getProtocol() >= ProtocolInfo.v1_20_0_23;
            case 193 -> protocol.getProtocol() >= ProtocolInfo.v1_21_50_26;
            case 194 -> protocol.getProtocol() >= ProtocolInfo.v1_26_20_26;
            case 195 -> protocol.getProtocol() >= ProtocolInfo.v1_26_40;
            case 196 -> protocol.getProtocol() >= ProtocolInfo.v1_26_70;
            default -> true;
        };
    }

    public static CompoundTag getBiomeDefinitions(int biomeId) {
        return getBiomeDefinitions(getBiomeNameFromId(ProtocolInfo.CURRENT_PROTOCOL, biomeId));
    }

    public static CompoundTag getBiomeDefinitions(String biomeName) {
        return biomeDefinitions.getCompound(biomeName);
    }

    protected static void register(int id, Biome biome) {
        biome.setId(id);
        biomes[id] = biome;
        unorderedBiomes.add(biome);
    }

    public static Biome getBiome(int id) {
        Biome biome = id >= 0 && id < biomes.length ? biomes[id] : null;
        return biome != null ? biome : EnumBiome.OCEAN.biome;
    }

    /**
     * Get Biome by name.
     *
     * @param name Name of biome. Name could contain symbol "_" instead of space
     * @return Biome. Null - when biome was not found
     */
    public static Biome getBiome(String name) {
        for (Biome biome : biomes) {
            if (biome != null) {
                if (biome.getName().equalsIgnoreCase(name.replace("_", " "))) return biome;
            }
        }
        return null;
    }

    public void clearPopulators() {
        this.populators.clear();
    }

    public void addPopulator(Populator populator) {
        this.populators.add(populator);
    }

    public void populateChunk(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random) {
        FullChunk chunk = level.getChunk(chunkX, chunkZ);
        for (Populator populator : populators) {
            populator.populate(level, chunkX, chunkZ, random, chunk);
        }
    }

    public ArrayList<Populator> getPopulators() {
        return populators;
    }

    public int getId() {
        return id;
    }

    public void setId(int id) {
        this.id = id;
    }

    public abstract String getName();

    public void setBaseHeight(float baseHeight) {
        this.baseHeight = baseHeight;
    }

    public void setHeightVariation(float heightVariation)   {
        this.heightVariation = heightVariation;
    }

    public float getBaseHeight() {
        return baseHeight;
    }

    public float getHeightVariation() {
        return heightVariation;
    }

    @Override
    public int hashCode() {
        return id;
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == null) return false;
        if (obj instanceof Biome) return hashCode() == obj.hashCode();
        return false;
    }

    /**
     * Whether or not water should freeze into ice on generation
     *
     * @return overhang
     */
    public boolean isFreezing() {
        return false;
    }

    /**
     * Whether or not overhangs should generate in this biome (places where solid blocks generate over air)
     *
     * This should probably be used with a custom max elevation or things can look stupid
     *
     * @return overhang
     */
    public boolean doesOverhang()   {
        return false;
    }

    /**
     * How much offset should be added to the min/max heights at this position
     *
     * @param x x
     * @param z z
     * @return height offset
     */
    public int getHeightOffset(int x, int z)    {
        return 0;
    }

    public boolean canRain() {
        return true;
    }
}
