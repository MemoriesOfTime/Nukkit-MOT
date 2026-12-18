package cn.nukkit.level.format.modernanvil.mapping;

import cn.nukkit.level.biome.Biome;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.network.protocol.ProtocolInfo;

import java.util.HashMap;

/**
 * Bedrock ↔ Java Edition biome name translation for chunks written by the modern Anvil provider.
 * <p>
 * Bedrock 与 Java 版 1.18 起共用大部分群系标识，但旧存档仍使用 {@code ice_plains}、
 * {@code mesa_bryce} 等旧名。本类只负责名字映射，未知名字由调用方决定回退。
 */
public final class JeBiomeMapping {

    private static final HashMap<String, String> BEDROCK_TO_JAVA = new HashMap<>();
    private static final HashMap<String, String> JAVA_TO_BEDROCK = new HashMap<>();

    /**
     * Forward pairs in the order that decides the canonical name when several Bedrock names share
     * one Java name; a HashMap alone would make that choice depend on hash order.
     * <p>
     * 正向对照按顺序保存，反查同一 Java 名时以先出现者为准；HashMap 本身不保证顺序。
     */
    private static final String[] FORWARD = {
            "bamboo_jungle", "bamboo_jungle",
            "bamboo_jungle_hills", "bamboo_jungle",
            "basalt_deltas", "basalt_deltas",
            "beach", "beach",
            "birch_forest", "birch_forest",
            "birch_forest_hills", "birch_forest",
            "birch_forest_hills_mutated", "old_growth_birch_forest",
            "birch_forest_mutated", "old_growth_birch_forest",
            "cold_beach", "snowy_beach",
            "cold_ocean", "cold_ocean",
            "cold_taiga", "snowy_taiga",
            "cold_taiga_hills", "snowy_taiga",
            "cold_taiga_mutated", "snowy_taiga",
            "crimson_forest", "crimson_forest",
            "deep_cold_ocean", "deep_cold_ocean",
            "deep_dark", "deep_dark",
            "deep_frozen_ocean", "deep_frozen_ocean",
            "deep_lukewarm_ocean", "deep_lukewarm_ocean",
            "deep_ocean", "deep_ocean",
            "deep_warm_ocean", "deep_warm_ocean",
            "desert", "desert",
            "desert_hills", "desert",
            "desert_mutated", "desert",
            "dripstone_caves", "dripstone_caves",
            "extreme_hills", "windswept_hills",
            "extreme_hills_edge", "windswept_hills",
            "extreme_hills_mutated", "windswept_gravelly_hills",
            "extreme_hills_plus_trees", "windswept_forest",
            "extreme_hills_plus_trees_mutated", "windswept_gravelly_hills",
            "flower_forest", "flower_forest",
            "forest", "forest",
            "forest_hills", "forest",
            "frozen_ocean", "frozen_ocean",
            "frozen_peaks", "frozen_peaks",
            "frozen_river", "frozen_river",
            "grove", "grove",
            "hell", "nether_wastes",
            "ice_mountains", "snowy_plains",
            "ice_plains", "snowy_plains",
            "ice_plains_spikes", "ice_spikes",
            "jagged_peaks", "jagged_peaks",
            "jungle", "jungle",
            "jungle_edge", "sparse_jungle",
            "jungle_edge_mutated", "sparse_jungle",
            "jungle_hills", "jungle",
            "jungle_mutated", "jungle",
            "legacy_frozen_ocean", "frozen_ocean",
            "lukewarm_ocean", "lukewarm_ocean",
            "lush_caves", "lush_caves",
            "mangrove_swamp", "mangrove_swamp",
            "meadow", "meadow",
            "mega_taiga", "old_growth_pine_taiga",
            "mega_taiga_hills", "old_growth_pine_taiga",
            "mesa", "badlands",
            "mesa_bryce", "eroded_badlands",
            "mesa_plateau", "badlands",
            "mesa_plateau_mutated", "badlands",
            "mesa_plateau_stone", "wooded_badlands",
            "mesa_plateau_stone_mutated", "wooded_badlands",
            "mushroom_island", "mushroom_fields",
            "mushroom_island_shore", "mushroom_fields",
            "ocean", "ocean",
            "plains", "plains",
            "redwood_taiga_hills_mutated", "old_growth_spruce_taiga",
            "redwood_taiga_mutated", "old_growth_spruce_taiga",
            "river", "river",
            "roofed_forest", "dark_forest",
            "roofed_forest_mutated", "dark_forest",
            "savanna", "savanna",
            "savanna_mutated", "windswept_savanna",
            "savanna_plateau", "savanna_plateau",
            "savanna_plateau_mutated", "windswept_savanna",
            "snowy_slopes", "snowy_slopes",
            "soulsand_valley", "soul_sand_valley",
            "stone_beach", "stony_shore",
            "stony_peaks", "stony_peaks",
            "sunflower_plains", "sunflower_plains",
            "swampland", "swamp",
            "swampland_mutated", "swamp",
            "taiga", "taiga",
            "taiga_hills", "taiga",
            "taiga_mutated", "taiga",
            "the_end", "the_end",
            "warm_ocean", "warm_ocean",
            "warped_forest", "warped_forest",
    };

    /**
     * Explicit Java → Bedrock choices, inserted before the forward table so they win the reverse
     * lookup. They also pin names that have no Bedrock counterpart of their own.
     * <p>
     * 显式反查表，先于正向表写入，既保证选用的 Bedrock 名，也覆盖 Java 版独有群系。
     */
    private static final String[] REVERSE_EXPLICIT = {
            "cherry_grove", "flower_forest",
            "pale_garden", "roofed_forest",
            "dappled_forest", "forest",
            "sulfur_caves", "dripstone_caves",
            "ice_caves", "frozen_ocean",
            "old_growth_birch_forest", "birch_forest_mutated",
            "old_growth_pine_taiga", "mega_taiga",
            "old_growth_spruce_taiga", "redwood_taiga_mutated",
            "eroded_badlands", "mesa_bryce",
            "wooded_badlands", "mesa_plateau_stone",
            "windswept_hills", "extreme_hills",
            "windswept_forest", "extreme_hills_plus_trees",
            "windswept_gravelly_hills", "extreme_hills_mutated",
            "windswept_savanna", "savanna_mutated",
            "snowy_plains", "ice_plains",
            "snowy_beach", "cold_beach",
            "snowy_taiga", "cold_taiga",
            "ice_spikes", "ice_plains_spikes",
            "mushroom_fields", "mushroom_island",
            "sparse_jungle", "jungle_edge",
            "stony_shore", "stone_beach",
            "dark_forest", "roofed_forest",
            "swamp", "swampland",
            "badlands", "mesa",
            "nether_wastes", "hell",
            "soul_sand_valley", "soulsand_valley",
            "the_void", "plains",
            "end_barrens", "the_end",
            "end_highlands", "the_end",
            "end_midlands", "the_end",
            "small_end_islands", "the_end",
            "warm_ocean", "warm_ocean",
            "deep_warm_ocean", "deep_warm_ocean",
    };

    static {
        for (int i = 0; i < REVERSE_EXPLICIT.length; i += 2) {
            JAVA_TO_BEDROCK.putIfAbsent(REVERSE_EXPLICIT[i], REVERSE_EXPLICIT[i + 1]);
        }
        for (int i = 0; i < FORWARD.length; i += 2) {
            BEDROCK_TO_JAVA.put(FORWARD[i], FORWARD[i + 1]);
            JAVA_TO_BEDROCK.putIfAbsent(FORWARD[i + 1], FORWARD[i]);
        }
    }

    /**
     * Java Edition 1.13–1.17 numeric biome ids to Bedrock biome ids. Those worlds store numbers
     * rather than names, and the two registries diverge after id 39 (oceans, End, 1.16 caves),
     * so copying the number would pick a different biome. Values come from
     * {@code ChunkHeightAndBiomeFix.BIOMES_BY_ID} plus the 1.18 biome renames;
     * {@code -1} means "no Bedrock equivalent" and the caller falls back to plains.
     * <p>
     * Java 1.13–1.17 的数字群系 id 到 Bedrock 群系 id。旧存档只存数字，而两套注册表在 39 之后
     * （海洋、末地、1.16 洞穴）分叉，直接复制数字会变成另一个群系；-1 表示 Bedrock 没有对应群系。
     */
    private static final int[] LEGACY_IDS = {
            0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 46, 11, 12, 12, 14, 14,
            16, 2, 4, 5, 3, 21, 21, 23, 24, 25, 26, 27, 27, 29, 30, 30,
            32, 32, 34, 35, 36, 37, 38, 37, 9, 9, 9, 9, 40, 42, 44, 41,
            43, 45, 47, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
            -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
            -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
            -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
            -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, 1,
            -1, 129, 2, 131, 132, 5, 6, -1, -1, -1, -1, -1, 140, -1, -1, -1,
            -1, -1, -1, -1, -1, 21, -1, 23, -1, -1, -1, 155, 155, 29, 30, -1,
            160, 160, 131, 163, 163, 165, 38, 37, 48, 48, 178, 179, 180, 181, 188, 187,
            -1, 186, 185, 184, 183, 182, 189, -1, -1, -1, -1, -1, -1, -1, -1, -1,
            -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
            -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
            -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
            -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
    };

    /** Bedrock (Nukkit) biome id for a Java 1.13–1.17 numeric biome id, or -1 when unknown. */
    public static int fromLegacyId(int legacyId) {
        return legacyId >= 0 && legacyId < LEGACY_IDS.length ? LEGACY_IDS[legacyId] : -1;
    }

    private JeBiomeMapping() {
    }

    /**
     * Returns the Java Edition name for a Bedrock biome, or the input itself when it is unknown.
     * <p>
     * 未知的 Bedrock 群系名原样返回。
     */
    public static String toJava(String bedrockName) {
        return BEDROCK_TO_JAVA.getOrDefault(bedrockName, bedrockName);
    }

    /**
     * Returns the Bedrock name for a Java Edition biome, or {@code null} when it is unknown so the
     * caller can fall back to plains.
     * <p>
     * 未知的 Java 群系名返回 {@code null}，由调用方回退到平原。
     */
    public static String toBedrock(String javaName) {
        return JAVA_TO_BEDROCK.get(javaName);
    }

    private static volatile HashMap<String, Integer> nukkitIds;

    /**
     * Resolves a Bedrock biome identifier to Nukkit's biome id, or {@code -1} when no Nukkit biome
     * carries that identifier. {@link Biome#getBiome(String)} compares display names, which differ
     * from the identifiers for the legacy biomes ({@code swampland} is "Swamp", {@code hell} is
     * "Wastelands"), so the identifier table is used instead.
     * <p>
     * 把 Bedrock 群系标识解析成 Nukkit 的群系 id，找不到返回 {@code -1}。{@link Biome#getBiome(String)}
     * 比较的是显示名，旧群系的标识与显示名不一致（{@code swampland} 是 "Swamp"、{@code hell} 是
     * "Wastelands"），因此改为按标识查表。
     */
    public static int toNukkitId(String bedrockName) {
        HashMap<String, Integer> ids = nukkitIds;
        if (ids == null) {
            synchronized (JeBiomeMapping.class) {
                ids = nukkitIds;
                if (ids == null) {
                    ids = new HashMap<>();
                    for (EnumBiome biome : EnumBiome.values()) {
                        String identifier = Biome.getBiomeNameFromId(ProtocolInfo.CURRENT_PROTOCOL, biome.id);
                        if (identifier != null) {
                            ids.putIfAbsent(identifier, biome.id);
                        }
                    }
                    nukkitIds = ids;
                }
            }
        }
        Integer id = ids.get(bedrockName);
        if (id != null) {
            return id;
        }
        // Bedrock biomes Nukkit has no Biome class for still have a valid network id; keeping it
        // preserves the biome for clients and for the next Java save instead of flattening to plains.
        return switch (bedrockName) {
            case "lush_caves" -> 187;
            case "dripstone_caves" -> 188;
            case "stony_peaks" -> 189;
            case "deep_dark" -> 190;
            case "mangrove_swamp" -> 191;
            default -> -1;
        };
    }
}
