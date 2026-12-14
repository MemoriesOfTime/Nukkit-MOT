package cn.nukkit.level.format.modernanvil.mapping;

import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.NumberTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.nbt.tag.Tag;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Bedrock → Java Edition block name and block state property translation.
 * <p>
 * Bedrock 与 Java 版共用 {@code minecraft:} 命名空间，方块名大多一致，但状态属性名与取值
 * 体系不同（例如 {@code weirdo_direction:0} 对应 {@code facing:"east"}，
 * {@code upside_down_bit:1} 对应 {@code half:"top"}）。本类保存这份双向对照表。
 * <p>
 * Only properties known to be valid Java Edition properties are emitted: an unknown Bedrock
 * property is dropped so the palette entry stays vanilla, and a Java property without a Bedrock
 * counterpart is dropped on the way back. Java Edition's state codec ignores unknown property keys
 * (the block decodes to its default state), but writing them still produces non-vanilla palette
 * entries and loses the value on the next read, so they are filtered here.
 */
public final class JePropertyMapping {

    private JePropertyMapping() {
    }

    private enum Kind {
        /** Bedrock 0/1 byte ↔ Java "true"/"false". */
        FLAG,
        /** Bedrock ordinal ↔ Java enum string. */
        ORDINAL,
        /** Bedrock integer, value preserved. */
        SAME,
        /** Bedrock string ↔ Java string, value preserved. */
        STRING,
        /** Bedrock string ↔ Java string through a value table (alternating be, je pairs). */
        STRING_MAP,
        /** Like {@link #SAME}, but the Bedrock side is an int tag (palette hashes include the type). */
        INT_SAME,
        /** Like {@link #ORDINAL}, but the Bedrock side is an int tag. */
        INT_ORDINAL
    }

    private record Rule(String bedrockKey, String javaKey, Kind kind, String[] values, boolean reverse) {
    }

    private static final List<Rule> RULES = new ArrayList<>();
    private static final Map<String, Rule> BY_BEDROCK_KEY = new HashMap<>();
    private static final Map<String, Rule> BY_JAVA_KEY = new HashMap<>();

    private static void rule(String bedrockKey, String javaKey, Kind kind, String... values) {
        rule(bedrockKey, javaKey, kind, true, values);
    }

    /** Bedrock string state whose value Java Edition uses unchanged (1.21+ namespaced states). */
    private static void ruleString(String bedrockKey, String javaKey, boolean reverse) {
        rule(bedrockKey, javaKey, Kind.STRING, reverse);
    }

    private static void ruleStringMap(String bedrockKey, String javaKey, String... pairs) {
        rule(bedrockKey, javaKey, Kind.STRING_MAP, true, pairs);
    }

    private static void rule(String bedrockKey, String javaKey, Kind kind, boolean reverse, String... values) {
        Rule rule = new Rule(bedrockKey, javaKey, kind, values, reverse);
        RULES.add(rule);
        BY_BEDROCK_KEY.put(bedrockKey, rule);
        if (reverse) {
            BY_JAVA_KEY.putIfAbsent(javaKey, rule);
        }
    }

    private static final Map<String, String> BE_TO_JE_BLOCK = new HashMap<>();
    private static final Map<String, String> JE_TO_BE_BLOCK = new HashMap<>();

    private static void rename(String bedrock, String java) {
        BE_TO_JE_BLOCK.put(bedrock, java);
        JE_TO_BE_BLOCK.putIfAbsent(java, bedrock);
    }

    /**
     * Bedrock-only spelling whose Java name is itself a different Bedrock block (lit/unlit pairs,
     * the legacy anvil), so it must not take over the reverse lookup.
     * <p>
     * 仅用于 Bedrock→Java：目标 Java 名在 Bedrock 里另有同名的另一个方块（lit/unlit 对、旧版铁砧），
     * 因此不能反过来占用 Java→Bedrock 的映射。
     */
    private static void renameForward(String bedrock, String java) {
        BE_TO_JE_BLOCK.put(bedrock, java);
    }

    /** Java's 16 dye colors, used to fold the per-color beds and banners onto Bedrock's one block. */
    private static final String[] DYE_COLORS = {
            "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
            "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black"
    };

    /** Bedrock {@code rail_direction} 0-9 in Java Edition's {@code shape} spelling. */
    private static final String[] RAIL_SHAPES = {
            "north_south", "east_west", "ascending_east", "ascending_west", "ascending_north",
            "ascending_south", "south_east", "south_west", "north_west", "north_east"
    };

    static {
        // Names Bedrock kept from the pre-flattening era while Java renamed them in 1.13+.
        rename("minecraft:grass_path", "minecraft:dirt_path");
        rename("minecraft:hardened_clay", "minecraft:terracotta");
        rename("minecraft:stone_stairs", "minecraft:cobblestone_stairs");
        rename("minecraft:brick_block", "minecraft:bricks");
        rename("minecraft:nether_brick", "minecraft:nether_bricks");
        rename("minecraft:end_bricks", "minecraft:end_stone_bricks");
        rename("minecraft:quartz_ore", "minecraft:nether_quartz_ore");
        rename("minecraft:waterlily", "minecraft:lily_pad");
        rename("minecraft:reeds", "minecraft:sugar_cane");
        rename("minecraft:noteblock", "minecraft:note_block");
        rename("minecraft:melon_block", "minecraft:melon");
        rename("minecraft:snow_layer", "minecraft:snow");
        rename("minecraft:snow", "minecraft:snow_block");
        rename("minecraft:lit_pumpkin", "minecraft:jack_o_lantern");
        rename("minecraft:frame", "minecraft:item_frame");
        rename("minecraft:wooden_button", "minecraft:oak_button");
        rename("minecraft:wooden_pressure_plate", "minecraft:oak_pressure_plate");
        rename("minecraft:wooden_door", "minecraft:oak_door");
        rename("minecraft:fence_gate", "minecraft:oak_fence_gate");
        rename("minecraft:trapdoor", "minecraft:oak_trapdoor");
        rename("minecraft:standing_sign", "minecraft:oak_sign");
        rename("minecraft:wall_sign", "minecraft:oak_wall_sign");
        rename("minecraft:flowing_water", "minecraft:water");
        rename("minecraft:flowing_lava", "minecraft:lava");
        rename("minecraft:unlit_redstone_torch", "minecraft:redstone_torch");
        rename("minecraft:powered_repeater", "minecraft:repeater");
        rename("minecraft:unpowered_repeater", "minecraft:repeater");
        rename("minecraft:powered_comparator", "minecraft:comparator");
        rename("minecraft:unpowered_comparator", "minecraft:comparator");
        rename("minecraft:lit_furnace", "minecraft:furnace");

        // Bedrock kept the legacy spelling while Java Edition renamed these in 1.13+.
        rename("minecraft:beetroot", "minecraft:beetroots");
        rename("minecraft:deadbush", "minecraft:dead_bush");
        rename("minecraft:dirt_with_roots", "minecraft:rooted_dirt");
        rename("minecraft:azalea_leaves_flowered", "minecraft:flowering_azalea_leaves");
        rename("minecraft:web", "minecraft:cobweb");
        rename("minecraft:magma", "minecraft:magma_block");
        rename("minecraft:slime", "minecraft:slime_block");
        rename("minecraft:mob_spawner", "minecraft:spawner");
        rename("minecraft:portal", "minecraft:nether_portal");
        rename("minecraft:golden_rail", "minecraft:powered_rail");
        rename("minecraft:waxed_copper", "minecraft:waxed_copper_block");
        rename("minecraft:undyed_shulker_box", "minecraft:shulker_box");
        rename("minecraft:trip_wire", "minecraft:tripwire");
        rename("minecraft:stonecutter_block", "minecraft:stonecutter");
        rename("minecraft:small_dripleaf_block", "minecraft:small_dripleaf");
        rename("minecraft:red_nether_brick", "minecraft:red_nether_bricks");
        rename("minecraft:prismarine_bricks_stairs", "minecraft:prismarine_brick_stairs");
        rename("minecraft:end_brick_stairs", "minecraft:end_stone_brick_stairs");
        rename("minecraft:normal_stone_slab", "minecraft:stone_slab");
        rename("minecraft:normal_stone_stairs", "minecraft:stone_stairs");
        rename("minecraft:silver_glazed_terracotta", "minecraft:light_gray_glazed_terracotta");
        renameForward("minecraft:deprecated_anvil", "minecraft:anvil");
        renameForward("minecraft:lit_redstone_lamp", "minecraft:redstone_lamp");
        renameForward("minecraft:lit_redstone_ore", "minecraft:redstone_ore");
        renameForward("minecraft:lit_deepslate_redstone_ore", "minecraft:deepslate_redstone_ore");
        renameForward("minecraft:lit_smoker", "minecraft:smoker");
        renameForward("minecraft:lit_blast_furnace", "minecraft:blast_furnace");

        // Bedrock spells these differently or keeps one block where Java splits by color.
        rename("minecraft:glow_frame", "minecraft:glow_item_frame");
        rename("minecraft:frog_spawn", "minecraft:frogspawn");
        // Bedrock 1.26.70 keeps one TNT block under the underwater_tnt name; Java still writes tnt.
        rename("minecraft:underwater_tnt", "minecraft:tnt");
        // Bedrock 26.x already spells the chain as iron_chain; Java 26.4 renamed chain -> iron_chain.
        rename("minecraft:moving_block", "minecraft:moving_piston");
        rename("minecraft:bed", "minecraft:white_bed");
        rename("minecraft:standing_banner", "minecraft:white_banner");
        rename("minecraft:wall_banner", "minecraft:white_wall_banner");
        renameForward("minecraft:piston_arm_collision", "minecraft:piston_head");
        renameForward("minecraft:sticky_piston_arm_collision", "minecraft:piston_head");
        for (String color : DYE_COLORS) {
            JE_TO_BE_BLOCK.putIfAbsent("minecraft:" + color + "_bed", "minecraft:bed");
            JE_TO_BE_BLOCK.putIfAbsent("minecraft:" + color + "_banner", "minecraft:standing_banner");
            JE_TO_BE_BLOCK.putIfAbsent("minecraft:" + color + "_wall_banner", "minecraft:wall_banner");
        }

        // --- orientation ---
        // "facing" and "axis" are one-to-many: the Bedrock key depends on the block, so the
        // reverse direction is block-aware (see toBedrock) and these rules stay forward-only.
        // Bedrock facing_direction order equals Java Direction (down, up, north, south, west, east)
        // for pistons/observers/hoppers/dispensers.
        rule("facing_direction", "facing", Kind.ORDINAL, false,
                "down", "up", "north", "south", "west", "east");
        // Stairs/trapdoor horizontal facing, Bedrock order east, west, south, north.
        rule("weirdo_direction", "facing", Kind.ORDINAL, false,
                "east", "west", "south", "north");
        // Doors/beds/banners, Bedrock order south, west, north, east.
        rule("direction", "facing", Kind.ORDINAL, false,
                "south", "west", "north", "east");
        // Wall torches: 1=east, 2=west, 3=south, 4=north, 5=up (0 unused).
        rule("torch_facing_direction", "facing", Kind.ORDINAL, false,
                "north", "east", "west", "south", "north", "up");
        rule("coral_direction", "facing", Kind.ORDINAL, false, "west", "east", "north", "south");
        rule("pillar_axis", "axis", Kind.ORDINAL, false, "x", "y", "z");
        rule("portal_axis", "axis", Kind.ORDINAL, false, "x", "z");
        rule("ground_sign_direction", "rotation", Kind.SAME);
        rule("rotation", "rotation", Kind.SAME, false);

        // --- halves / parts ---
        rule("upside_down_bit", "half", Kind.ORDINAL, false, "bottom", "top");
        rule("upper_block_bit", "half", Kind.ORDINAL, false, "lower", "upper");
        rule("head_piece_bit", "part", Kind.ORDINAL, "foot", "head");
        rule("door_hinge_bit", "hinge", Kind.ORDINAL, "left", "right");

        // --- flags ---
        rule("open_bit", "open", Kind.FLAG);
        rule("powered_bit", "powered", Kind.FLAG);
        rule("button_pressed_bit", "powered", Kind.FLAG, false);
        rule("triggered_bit", "triggered", Kind.FLAG);
        rule("lit", "lit", Kind.FLAG);
        rule("output_lit_bit", "lit", Kind.FLAG, false);
        rule("extinguished", "extinguished", Kind.FLAG);
        rule("explode_bit", "unstable", Kind.FLAG);
        rule("persistent_bit", "persistent", Kind.FLAG);
        rule("occupied_bit", "occupied", Kind.FLAG);
        rule("disarmed_bit", "disarmed", Kind.FLAG);
        rule("attached_bit", "attached", Kind.FLAG);
        rule("suspended_bit", "hanging", Kind.FLAG);
        rule("hanging", "hanging", Kind.FLAG, false);
        rule("conditional_bit", "conditional", Kind.FLAG);
        rule("end_portal_eye_bit", "eye", Kind.FLAG);
        rule("can_summon", "can_summon", Kind.FLAG);
        rule("crafting", "crafting", Kind.FLAG);
        rule("natural", "natural", Kind.FLAG);
        rule("bloom", "bloom", Kind.FLAG);
        rule("locked", "locked", Kind.FLAG);
        rule("output_subtract_bit", "subtract", Kind.FLAG);
        rule("wall_post_bit", "up", Kind.FLAG);
        // Rail data bit carries the powered state of powered/detector/activator rails; the block
        // decides whether Java even has a "powered" property (plain rails do not).
        rule("rail_data_bit", "powered", Kind.FLAG, false);
        rule("rail_direction", "shape", Kind.ORDINAL, false, RAIL_SHAPES);

        // --- counters ---
        rule("redstone_signal", "power", Kind.INT_SAME);
        rule("repeater_delay", "delay", Kind.INT_SAME);
        rule("age", "age", Kind.INT_SAME);
        rule("growth", "age", Kind.SAME, false);
        rule("age_bit", "stage", Kind.SAME);
        rule("honey_level", "honey_level", Kind.INT_SAME);
        rule("composter_fill_level", "level", Kind.SAME);
        rule("fill_level", "level", Kind.SAME, false);
        rule("liquid_depth", "level", Kind.SAME, false);
        rule("candles", "candles", Kind.SAME);
        rule("bite_counter", "bites", Kind.INT_SAME);
        rule("turtle_egg_count", "eggs", Kind.SAME);
        rule("moisturized_amount", "moisture", Kind.INT_SAME);
        // sculk_sensor_phase is an int in Bedrock but an enum string in Java; see the block-aware
        // key handlers below.
        rule("respawn_anchor_charge", "charges", Kind.SAME);

        // --- walls / redstone wires ---
        rule("redstone_east", "east", Kind.ORDINAL, false, "none", "side", "up");
        rule("redstone_north", "north", Kind.ORDINAL, false, "none", "side", "up");
        rule("redstone_south", "south", Kind.ORDINAL, false, "none", "side", "up");
        rule("redstone_west", "west", Kind.ORDINAL, false, "none", "side", "up");

        // --- brewing stand ---
        rule("brewing_stand_slot_a_bit", "has_bottle_0", Kind.FLAG);
        rule("brewing_stand_slot_b_bit", "has_bottle_1", Kind.FLAG);
        rule("brewing_stand_slot_c_bit", "has_bottle_2", Kind.FLAG);

        // --- 1.21+ Bedrock: these states moved to namespaced keys and carry string values ---
        // Stair corners, stored instead of Java's "shape" (Bedrock "none" is Java "straight").
        ruleStringMap("minecraft:corner", "shape",
                "none", "straight", "inner_left", "inner_left", "inner_right", "inner_right",
                "outer_left", "outer_left", "outer_right", "outer_right");
        // Big dripleaf: Bedrock spells the two tilted states with a "_tilt" suffix.
        ruleStringMap("big_dripleaf_tilt", "tilt",
                "none", "none", "unstable", "unstable", "partial_tilt", "partial", "full_tilt", "full");
        // Doors, fence gates, anvils, furnaces, ... moved from "direction" to cardinal_direction.
        ruleString("minecraft:cardinal_direction", "facing", false);
        // Observer keeps a namespaced duplication of facing_direction, as a string.
        ruleString("minecraft:facing_direction", "facing", false);
        // Amethyst clusters/buds: block_face is Java's "facing".
        ruleString("minecraft:block_face", "facing", false);
        // Slabs: Bedrock 1.21 dropped top_slot_bit here; top/bottom match Java "type" directly.
        ruleString("minecraft:vertical_half", "type", false);
        // Fences, panes, bars and chorus plants now store their connection bits.
        rule("minecraft:connection_north", "north", Kind.FLAG, false);
        rule("minecraft:connection_east", "east", Kind.FLAG, false);
        rule("minecraft:connection_south", "south", Kind.FLAG, false);
        rule("minecraft:connection_west", "west", Kind.FLAG, false);
        rule("minecraft:connection_up", "up", Kind.FLAG, false);
        rule("minecraft:connection_down", "down", Kind.FLAG, false);
        rule("in_wall_bit", "in_wall", Kind.FLAG);
        // 1.26.x states that Java stores under a different key or value set. Int-key states must be
        // written back as int tags because the palette hash includes the tag type.
        // 1.26.x 中 Java 用不同键/取值保存的状态；int 键必须写回 int tag，因为调色板哈希计入 tag 类型。
        rule("stability", "distance", Kind.INT_SAME);
        rule("brushed_progress", "dusted", Kind.INT_SAME);
        rule("bottom", "bottom", Kind.FLAG);
        rule("drag_down", "drag", Kind.FLAG);
        rule("tip", "tip", Kind.FLAG);
        rule("ominous", "ominous", Kind.FLAG);
        ruleString("vault_state", "vault_state", true);
        ruleString("orientation", "orientation", true);
        rule("trial_spawner_state", "trial_spawner_state", Kind.INT_ORDINAL,
                "inactive", "waiting_for_players", "active", "waiting_for_reward_ejection",
                "ejecting_reward", "cooldown");
        rule("powered_shelf_type", "side_chain", Kind.INT_ORDINAL,
                "unconnected", "right", "center", "left");
        ruleStringMap("structure_block_type", "mode",
                "save", "save", "load", "load", "corner", "corner", "data", "data",
                "invalid", "data", "export", "data");
    }

    /**
     * Java Edition names that were renamed after 1.13. Worlds written by 1.13–1.16 still use the old
     * names, and we always save with a modern {@code DataVersion}, so they must be normalised on read
     * instead of relying on the client's datafixers.
     * <p>
     * 1.13 之后被改名的 Java 方块名。1.13–1.16 的存档仍用旧名，而我们固定以较新 {@code DataVersion}
     * 落盘，因此必须在读取时归一化，不能依赖客户端 datafixer。
     */
    private static final Map<String, String> JAVA_LEGACY_NAMES = new HashMap<>();

    static {
        JAVA_LEGACY_NAMES.put("minecraft:grass", "minecraft:short_grass");
        JAVA_LEGACY_NAMES.put("minecraft:chain", "minecraft:iron_chain");
        JAVA_LEGACY_NAMES.put("minecraft:grass_path", "minecraft:dirt_path");
        JAVA_LEGACY_NAMES.put("minecraft:stonebrick", "minecraft:stone_bricks");
        JAVA_LEGACY_NAMES.put("minecraft:wooden_slab", "minecraft:oak_slab");
        JAVA_LEGACY_NAMES.put("minecraft:wooden_stairs", "minecraft:oak_stairs");
        JAVA_LEGACY_NAMES.put("minecraft:wooden_button", "minecraft:oak_button");
        JAVA_LEGACY_NAMES.put("minecraft:wooden_pressure_plate", "minecraft:oak_pressure_plate");
        JAVA_LEGACY_NAMES.put("minecraft:fence", "minecraft:oak_fence");
        JAVA_LEGACY_NAMES.put("minecraft:fence_gate", "minecraft:oak_fence_gate");
        JAVA_LEGACY_NAMES.put("minecraft:trapdoor", "minecraft:oak_trapdoor");
        JAVA_LEGACY_NAMES.put("minecraft:sign", "minecraft:oak_sign");
        JAVA_LEGACY_NAMES.put("minecraft:wall_sign", "minecraft:oak_wall_sign");
        JAVA_LEGACY_NAMES.put("minecraft:wooden_door", "minecraft:oak_door");
        // Snapshot-only spellings that the 1.15–1.17 datafixers renamed; none of them is a valid
        // modern block name, so normalising them unconditionally is safe. Copper snapshot names are
        // deliberately absent: weathered_copper_block existed with two different meanings.
        // 仅快照使用的旧名，由 1.15–1.17 datafixer 改名；它们都不是现代方块名，可以无条件归一化。
        // 铜的快照名故意不处理：weathered_copper_block 曾有两种含义。
        JAVA_LEGACY_NAMES.put("minecraft:bee_hive", "minecraft:beehive");
        JAVA_LEGACY_NAMES.put("minecraft:soul_fire_torch", "minecraft:soul_torch");
        JAVA_LEGACY_NAMES.put("minecraft:soul_fire_wall_torch", "minecraft:soul_wall_torch");
        JAVA_LEGACY_NAMES.put("minecraft:soul_fire_lantern", "minecraft:soul_lantern");
        JAVA_LEGACY_NAMES.put("minecraft:warped_fungi", "minecraft:warped_fungus");
        JAVA_LEGACY_NAMES.put("minecraft:crimson_fungi", "minecraft:crimson_fungus");
        JAVA_LEGACY_NAMES.put("minecraft:cave_vines_head", "minecraft:cave_vines");
        JAVA_LEGACY_NAMES.put("minecraft:cave_vines_body", "minecraft:cave_vines_plant");
        JAVA_LEGACY_NAMES.put("minecraft:azalea_leaves_flowers", "minecraft:flowering_azalea_leaves");
        JAVA_LEGACY_NAMES.put("minecraft:grimstone", "minecraft:deepslate");
        JAVA_LEGACY_NAMES.put("minecraft:grimstone_slab", "minecraft:cobbled_deepslate_slab");
        JAVA_LEGACY_NAMES.put("minecraft:grimstone_stairs", "minecraft:cobbled_deepslate_stairs");
        JAVA_LEGACY_NAMES.put("minecraft:grimstone_wall", "minecraft:cobbled_deepslate_wall");
        JAVA_LEGACY_NAMES.put("minecraft:polished_grimstone", "minecraft:polished_deepslate");
        JAVA_LEGACY_NAMES.put("minecraft:polished_grimstone_slab", "minecraft:polished_deepslate_slab");
        JAVA_LEGACY_NAMES.put("minecraft:polished_grimstone_stairs", "minecraft:polished_deepslate_stairs");
        JAVA_LEGACY_NAMES.put("minecraft:polished_grimstone_wall", "minecraft:polished_deepslate_wall");
        JAVA_LEGACY_NAMES.put("minecraft:grimstone_tiles", "minecraft:deepslate_tiles");
        JAVA_LEGACY_NAMES.put("minecraft:grimstone_tile_slab", "minecraft:deepslate_tile_slab");
        JAVA_LEGACY_NAMES.put("minecraft:grimstone_tile_stairs", "minecraft:deepslate_tile_stairs");
        JAVA_LEGACY_NAMES.put("minecraft:grimstone_tile_wall", "minecraft:deepslate_tile_wall");
        JAVA_LEGACY_NAMES.put("minecraft:grimstone_bricks", "minecraft:deepslate_bricks");
        JAVA_LEGACY_NAMES.put("minecraft:grimstone_brick_slab", "minecraft:deepslate_brick_slab");
        JAVA_LEGACY_NAMES.put("minecraft:grimstone_brick_stairs", "minecraft:deepslate_brick_stairs");
        JAVA_LEGACY_NAMES.put("minecraft:grimstone_brick_wall", "minecraft:deepslate_brick_wall");
        JAVA_LEGACY_NAMES.put("minecraft:chiseled_grimstone", "minecraft:chiseled_deepslate");
    }

    /** Maps a post-1.13 renamed Java block name onto its current name. */
    static String normalizeJavaName(String javaName) {
        return JAVA_LEGACY_NAMES.getOrDefault(javaName, javaName);
    }

    /**
     * Default state of every Java Edition block that has properties, needed to decode the bare
     * block name 26.3+ writes for a default state: the chunk only carries the name, and the Bedrock
     * palette has no equivalent "default" entry to look up. The table is data, not code, because
     * the default is per block rather than per property name.
     * <p>
     * 带属性方块在 Java 版的默认状态。26.3+ 对默认状态只写方块名，而 Bedrock 调色板没有等价的
     * “默认条目”，必须靠这份表还原属性；默认值按方块而非属性名变化，所以存为数据文件。
     */
    private static final Map<String, Map<String, String>> JAVA_DEFAULT_PROPERTIES = loadDefaultProperties();

    private static Map<String, Map<String, String>> loadDefaultProperties() {
        Map<String, Map<String, String>> defaults = new HashMap<>();
        try (InputStream in = JePropertyMapping.class.getResourceAsStream("/modernanvil/je_default_states.tsv")) {
            if (in == null) {
                throw new IllegalStateException("Missing resource modernanvil/je_default_states.tsv");
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty() || line.charAt(0) == '#') {
                    continue;
                }
                int tab = line.indexOf('\t');
                if (tab <= 0) {
                    continue;
                }
                Map<String, String> properties = new LinkedHashMap<>();
                for (String pair : line.substring(tab + 1).split(",")) {
                    int equals = pair.indexOf('=');
                    if (equals > 0) {
                        properties.put(pair.substring(0, equals), pair.substring(equals + 1));
                    }
                }
                defaults.put(line.substring(0, tab), Collections.unmodifiableMap(properties));
            }
        } catch (IOException e) {
            throw new IllegalStateException("Unable to read modernanvil block defaults", e);
        }
        return defaults;
    }

    /** Properties of the block's Java Edition default state, empty when the block has none. */
    public static Map<String, String> defaultProperties(String javaName) {
        return JAVA_DEFAULT_PROPERTIES.getOrDefault(javaName, Collections.emptyMap());
    }

    /**
     * Every block id that exists in Java Edition 26.4. Bedrock-only blocks (item frames, education
     * blocks, hard glass panes, ...) must never reach a Java palette entry; the client treats an
     * unknown id as air or fails to decode the section.
     * <p>
     * Java 26.4 中真实存在的方块名。Bedrock 专属方块不能写进 Java 调色板，否则客户端会按空气
     * 处理或解码失败。
     */
    private static final Set<String> JAVA_26_4_BLOCKS = loadJavaBlockNames();

    private static Set<String> loadJavaBlockNames() {
        Set<String> names = new HashSet<>();
        try (InputStream in = JePropertyMapping.class.getResourceAsStream("/modernanvil/je_26_4_blocks.txt")) {
            if (in == null) {
                throw new IllegalStateException("Missing resource modernanvil/je_26_4_blocks.txt");
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isEmpty() && line.charAt(0) != '#') {
                    names.add(line);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Unable to read modernanvil Java block names", e);
        }
        return Collections.unmodifiableSet(names);
    }

    static boolean isKnownJavaBlock(String name) {
        return JAVA_26_4_BLOCKS.contains(name);
    }

    /** Bedrock-only blocks that have a sensible Java stand-in; everything else becomes air. */
    private static String aliasJavaName(String name) {
        if ("minecraft:border_block".equals(name) || "minecraft:allow".equals(name)
                || "minecraft:deny".equals(name)) {
            return "minecraft:barrier";
        }
        if ("minecraft:hard_glass_pane".equals(name)) {
            return "minecraft:glass_pane";
        }
        if ("minecraft:hard_glass".equals(name)) {
            return "minecraft:glass";
        }
        if (name.startsWith("minecraft:hard_") && name.endsWith("_stained_glass_pane")) {
            return "minecraft:" + name.substring("minecraft:hard_".length());
        }
        if (name.startsWith("minecraft:hard_") && name.endsWith("_stained_glass")) {
            return "minecraft:" + name.substring("minecraft:hard_".length());
        }
        if ("minecraft:underwater_tnt".equals(name)) {
            return "minecraft:tnt";
        }
        if (name.startsWith("minecraft:colored_torch_") || "minecraft:underwater_torch".equals(name)) {
            return "minecraft:torch";
        }
        if ("minecraft:invisible_bedrock".equals(name)) {
            return "minecraft:bedrock";
        }
        if ("minecraft:glowingobsidian".equals(name)) {
            return "minecraft:obsidian";
        }
        return name;
    }

    static String renameToJava(String bedrockName) {
        String name = BE_TO_JE_BLOCK.getOrDefault(bedrockName, bedrockName);
        // Wood types: Bedrock only kept "darkoak" in the two sign blocks.
        if (name.endsWith("_standing_sign")) {
            name = name.substring(0, name.length() - "_standing_sign".length()) + "_sign";
        }
        if (name.startsWith("minecraft:darkoak_")) {
            name = "minecraft:dark_oak_" + name.substring("minecraft:darkoak_".length());
        }
        return name;
    }

    static String renameToBedrock(String javaName) {
        String mapped = JE_TO_BE_BLOCK.get(javaName);
        if (mapped != null) {
            return mapped;
        }
        // Mirrors renameToJava: only standing signs use the legacy "standing_sign" spelling, and only
        // the two dark oak signs keep Bedrock's "darkoak" spelling (hanging signs are already dark_oak).
        String name = javaName;
        // Bedrock has one hanging-sign block per wood type; the wall variant is a state of it.
        if (name.endsWith("_wall_hanging_sign")) {
            name = name.substring(0, name.length() - "_wall_hanging_sign".length()) + "_hanging_sign";
        }
        // Bedrock keeps one head/skull block per type; the wall variant is only the facing_direction
        // state, so fold Java's "_wall_head"/"_wall_skull" suffix back onto the base block.
        // Bedrock 每种头/头颅只有一个方块，墙挂变体仅由 facing_direction 表示，因此把 Java 的
        // "_wall_head"/"_wall_skull" 后缀折回基础方块名。
        if (name.endsWith("_wall_head")) {
            name = name.substring(0, name.length() - "_wall_head".length()) + "_head";
        }
        if (name.endsWith("_wall_skull")) {
            name = name.substring(0, name.length() - "_wall_skull".length()) + "_skull";
        }
        if (name.endsWith("_sign") && !name.endsWith("_wall_sign") && !name.endsWith("_hanging_sign")
                && !name.endsWith("_standing_sign")
                && !name.equals("minecraft:sign") && !name.equals("minecraft:standing_sign")) {
            name = name.substring(0, name.length() - "_sign".length()) + "_standing_sign";
        }
        if ("minecraft:dark_oak_standing_sign".equals(name)
                || "minecraft:dark_oak_wall_sign".equals(name)) {
            name = "minecraft:darkoak_" + name.substring("minecraft:dark_oak_".length());
        }
        return name;
    }

    /**
     * Bedrock block name for a Java state. Several Bedrock blocks collapse into one Java block
     * (lit/unlit pairs, torches, light levels, cave vines, cauldrons), so states decide the name
     * before the static rename table is consulted.
     * <p>
     * Java 状态对应的 Bedrock 方块名。多个 Bedrock 方块会收敛成同一个 Java 方块（lit/unlit 对、
     * 火把、光源等级、洞穴藤蔓、炼药锅），因此先按状态选名字，再走改名表。
     */
    static String toBedrockName(String javaName, Map<String, String> properties) {
        return switch (javaName) {
            case "minecraft:wall_torch" -> "minecraft:torch";
            case "minecraft:soul_wall_torch" -> "minecraft:soul_torch";
            case "minecraft:copper_wall_torch" -> "minecraft:copper_torch";
            case "minecraft:redstone_wall_torch", "minecraft:redstone_torch" ->
                    isTrue(properties.get("lit"), true)
                            ? "minecraft:redstone_torch" : "minecraft:unlit_redstone_torch";
            case "minecraft:furnace" ->
                    isTrue(properties.get("lit"), false) ? "minecraft:lit_furnace" : "minecraft:furnace";
            case "minecraft:smoker" ->
                    isTrue(properties.get("lit"), false) ? "minecraft:lit_smoker" : "minecraft:smoker";
            case "minecraft:blast_furnace" ->
                    isTrue(properties.get("lit"), false) ? "minecraft:lit_blast_furnace" : "minecraft:blast_furnace";
            case "minecraft:redstone_ore" ->
                    isTrue(properties.get("lit"), false) ? "minecraft:lit_redstone_ore" : "minecraft:redstone_ore";
            case "minecraft:deepslate_redstone_ore" ->
                    isTrue(properties.get("lit"), false)
                            ? "minecraft:lit_deepslate_redstone_ore" : "minecraft:deepslate_redstone_ore";
            case "minecraft:redstone_lamp" ->
                    isTrue(properties.get("lit"), false) ? "minecraft:lit_redstone_lamp" : "minecraft:redstone_lamp";
            case "minecraft:daylight_detector" ->
                    isTrue(properties.get("inverted"), false)
                            ? "minecraft:daylight_detector_inverted" : "minecraft:daylight_detector";
            case "minecraft:light" ->
                    "minecraft:light_block_" + clamp(parseInt(properties.get("level"), 15), 0, 15);
            case "minecraft:cave_vines" ->
                    isTrue(properties.get("berries"), false)
                            ? "minecraft:cave_vines_head_with_berries" : "minecraft:cave_vines";
            case "minecraft:cave_vines_plant" ->
                    isTrue(properties.get("berries"), false)
                            ? "minecraft:cave_vines_body_with_berries" : "minecraft:cave_vines";
            case "minecraft:repeater" ->
                    isTrue(properties.get("powered"), false)
                            ? "minecraft:powered_repeater" : "minecraft:unpowered_repeater";
            case "minecraft:comparator" ->
                    isTrue(properties.get("powered"), false)
                            ? "minecraft:powered_comparator" : "minecraft:unpowered_comparator";
            case "minecraft:cauldron", "minecraft:water_cauldron", "minecraft:lava_cauldron",
                 "minecraft:powder_snow_cauldron" -> "minecraft:cauldron";
            case "minecraft:piston_head" ->
                    "sticky".equals(properties.get("type"))
                            ? "minecraft:sticky_piston_arm_collision" : "minecraft:piston_arm_collision";
            // Bedrock keeps these plant parts in one block whose age/type state tells head from body.
            case "minecraft:kelp_plant" -> "minecraft:kelp";
            case "minecraft:tall_seagrass" -> "minecraft:seagrass";
            case "minecraft:big_dripleaf_stem" -> "minecraft:big_dripleaf";
            case "minecraft:twisting_vines_plant" -> "minecraft:twisting_vines";
            case "minecraft:weeping_vines_plant" -> "minecraft:weeping_vines";
            case "minecraft:attached_melon_stem" -> "minecraft:melon_stem";
            case "minecraft:attached_pumpkin_stem" -> "minecraft:pumpkin_stem";
            case "minecraft:mushroom_stem" -> "minecraft:brown_mushroom_block";
            default -> renameToBedrock(javaName);
        };
    }

    private static boolean isTrue(String value, boolean defaultValue) {
        return value == null ? defaultValue : Boolean.parseBoolean(value);
    }

    private static int parseInt(String value, int defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return defaultValue;
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.min(Math.max(value, min), max);
    }

    // ---------------------------------------------------------------------
    // waterlogging
    // ---------------------------------------------------------------------

    /** Java Edition property that holds the "water in this block" flag. */
    public static final String WATERLOGGED = "waterlogged";

    /**
     * Whether a Java Edition block state carries a {@code waterlogged} property. The default-state
     * table is the authority: it lists every block whose default state has properties, so the key is
     * present exactly when the property exists. A hand-maintained allowlist drifted from 26.4
     * (seagrass and kelp have no such property; leaves, barriers and shelves do).
     * <p>
     * Java 版方块状态是否带 {@code waterlogged} 属性。默认状态表就是权威：它覆盖所有默认状态带属性的
     * 方块，因此键存在等价于属性存在。手工白名单会与 26.4 脱节（海草/海带没有该属性，树叶、屏障、
     * 架子则有）。
     */
    public static boolean isWaterloggable(String javaName) {
        return defaultProperties(normalizeJavaName(javaName)).containsKey(WATERLOGGED);
    }

    /**
     * Marks a Java state as waterlogged when Java Edition can represent it.
     * <p>
     * 若 Java 版该方块支持含水，则给状态加上 {@code waterlogged=true}；否则原样返回，第二层的水
     * 由区块侧车保存。
     */
    public static JeBlockState withWaterlogged(JeBlockState state) {
        return isWaterloggable(state.getName()) ? state.with(WATERLOGGED, "true") : state;
    }

    /** Reads the {@code waterlogged} flag of a Java state. */
    public static boolean isWaterlogged(JeBlockState state) {
        return "true".equals(state.getProperty(WATERLOGGED));
    }


    // ---------------------------------------------------------------------
    // block-aware translation
    // ---------------------------------------------------------------------

    private static boolean isWallMounted(String javaBlock) {
        return javaBlock.endsWith("_button") || javaBlock.equals("minecraft:lever");
    }

    private static final String[] WALL_FACING = {"north", "south", "west", "east"};

    /** Six-face bitmask (Bedrock multi_face/vine families) to Java booleans. */
    private static void maskToJava(String[] names, int mask, Map<String, String> out) {
        for (int i = 0; i < names.length; i++) {
            out.put(names[i], (mask & (1 << i)) != 0 ? "true" : "false");
        }
    }

    private static int maskToBedrock(String[] names, Map<String, String> in) {
        int mask = 0;
        for (int i = 0; i < names.length; i++) {
            if (Boolean.parseBoolean(in.get(names[i]))) {
                mask |= 1 << i;
            }
        }
        return mask;
    }

    private static final String[] FACE_MASK = {"down", "up", "north", "south", "west", "east"};
    /** multi_face_direction_bits bit order: 1=down, 2=up, 4=south, 8=west, 16=north, 32=east. */
    private static final String[] MULTI_FACE_MASK = {"down", "up", "south", "west", "north", "east"};
    private static final String[] VINE_MASK = {"south", "west", "north", "east"};

    static Map<String, String> toJava(String javaBlock, CompoundTag bedrockStates) {
        return toJava(javaBlock, javaBlock, bedrockStates);
    }

    /**
     * Translates one Bedrock palette entry. {@code bedrockBlock} is the name before
     * {@link #renameToJava(String)}: several Bedrock blocks collapse onto one Java block
     * (lit_furnace/furnace, the 16 light_block_N, the cave_vines variants) and need different states.
     * <p>
     * 翻译一条 Bedrock 调色板条目。{@code bedrockBlock} 必须是改名前的名字：多个 Bedrock 方块会
     * 收敛到同一个 Java 方块（lit_furnace/furnace、16 个 light_block_N、cave_vines 变体），
     * 它们需要的状态不同。
     */
    static Map<String, String> toJava(String bedrockBlock, String javaBlock, CompoundTag bedrockStates) {
        Map<String, String> out = new LinkedHashMap<>();
        if (bedrockStates == null) {
            return out;
        }
        for (Map.Entry<String, Tag> entry : bedrockStates.getTags().entrySet()) {
            String key = entry.getKey();
            Tag tag = entry.getValue();
            if (applyBlockKeyToJava(bedrockBlock, key, tag, out)) {
                continue;
            }
            int value = number(tag);
            if (isWallMounted(javaBlock) && "facing_direction".equals(key)) {
                if (value <= 1) {
                    // 0 is DOWN (ceiling), 1 is UP (floor); Java names the attached face.
                    out.put("face", value == 0 ? "ceiling" : "floor");
                    out.put("facing", "north");
                } else {
                    out.put("face", "wall");
                    out.put("facing", WALL_FACING[Math.min(value - 2, 3)]);
                }
                continue;
            }
            switch (key) {
                case "multi_face_direction_bits" -> maskToJava(MULTI_FACE_MASK, value, out);
                case "huge_mushroom_bits" -> maskToJava(FACE_MASK, value, out);
                case "vine_direction_bits" -> maskToJava(VINE_MASK, value, out);
                case "wall_connection_type_east" -> out.put("east", wallToJava(entry.getValue()));
                case "wall_connection_type_north" -> out.put("north", wallToJava(entry.getValue()));
                case "wall_connection_type_south" -> out.put("south", wallToJava(entry.getValue()));
                case "wall_connection_type_west" -> out.put("west", wallToJava(entry.getValue()));
                case "pale_moss_carpet_side_east" -> out.put("east", wallToJava(entry.getValue()));
                case "pale_moss_carpet_side_north" -> out.put("north", wallToJava(entry.getValue()));
                case "pale_moss_carpet_side_south" -> out.put("south", wallToJava(entry.getValue()));
                case "pale_moss_carpet_side_west" -> out.put("west", wallToJava(entry.getValue()));
                default -> {
                    Rule rule = BY_BEDROCK_KEY.get(key);
                    if (rule != null) {
                        applyForward(rule, tag, out);
                    }
                    // No rule: not representable in Java Edition, dropped on purpose.
                }
            }
        }
        return out;
    }

    /** Full Bedrock palette entry to a Java state, including name-changing fixes and double slabs. */
    static JeBlockState toJavaState(String bedrockName, CompoundTag bedrockStates) {
        String javaName = renameToJava(bedrockName);
        Map<String, String> properties = toJava(bedrockName, javaName, bedrockStates);
        javaName = blockSpecificJavaName(bedrockName, javaName, bedrockStates, properties);
        String slabName = doubleSlabBaseName(javaName);
        if (slabName != null) {
            properties.put("type", "double");
            javaName = slabName;
        }
        javaName = normalizeJavaName(javaName);
        javaName = aliasJavaName(javaName);
        if (!isKnownJavaBlock(javaName)) {
            // Bedrock-only block: there is no valid Java id to write.
            return JeBlockState.AIR;
        }
        return new JeBlockState(javaName, properties);
    }

    private static final String[] HOPPER_FACING = {"down", "down", "north", "south", "west", "east"};

    /**
     * Bedrock state keys whose Java meaning depends on the concrete block. A {@code true} return
     * means the key is consumed and the generic rule table must not see it.
     * <p>
     * 语义随方块而变的 Bedrock 状态键；返回 true 表示已处理，通用规则表不得再看到该键。
     */
    private static boolean applyBlockKeyToJava(String block, String key, Tag tag, Map<String, String> out) {
        int value = number(tag);
        switch (key) {
            case "torch_facing_direction" -> {
                if (!isTorch(block)) {
                    return false;
                }
                String facing = torchFacing(tag);
                if (facing != null) {
                    out.put("facing", facing);
                }
                return true;
            }
            case "lever_direction" -> {
                if (!"minecraft:lever".equals(block)) {
                    return false;
                }
                putLeverToJava(tag, out);
                return true;
            }
            case "upper_block_bit" -> {
                if (!"minecraft:pale_moss_carpet".equals(block)) {
                    return false;
                }
                out.put("bottom", value == 0 ? "true" : "false");
                return true;
            }
            case "suspended_bit" -> {
                // Java tripwire has no equivalent of "strung up but unsupported".
                return "minecraft:trip_wire".equals(block);
            }
            case "facing_direction" -> {
                if (!"minecraft:hopper".equals(block)) {
                    return false;
                }
                // Java hoppers cannot face up; Bedrock 1 (up) degrades to down.
                out.put("facing", HOPPER_FACING[Math.min(Math.max(value, 0), HOPPER_FACING.length - 1)]);
                return true;
            }
            case "toggle_bit" -> {
                if (!"minecraft:hopper".equals(block)) {
                    return false;
                }
                out.put("enabled", value == 0 ? "true" : "false");
                return true;
            }
            case "open_bit" -> {
                // Lever keeps its on/off state in open_bit; Java calls it powered (doors keep "open").
                if (!"minecraft:lever".equals(block)) {
                    return false;
                }
                out.put("powered", value == 0 ? "false" : "true");
                return true;
            }
            case "output_subtract_bit" -> {
                if (!isComparator(block)) {
                    return false;
                }
                out.put("mode", value == 0 ? "compare" : "subtract");
                return true;
            }
            case "output_lit_bit" -> {
                if (!isComparator(block)) {
                    return false;
                }
                out.put("powered", value == 0 ? "false" : "true");
                return true;
            }
            case "repeater_delay" -> {
                if (!isRepeater(block)) {
                    return false;
                }
                out.put("delay", Integer.toString(Math.min(value + 1, 4)));
                return true;
            }
            case "extinguished" -> {
                if (!isCampfire(block)) {
                    return false;
                }
                out.put("lit", value == 0 ? "true" : "false");
                return true;
            }
            case "cauldron_liquid", "fill_level" -> {
                return "minecraft:cauldron".equals(block);
            }
            case "cluster_count" -> {
                if (!"minecraft:sea_pickle".equals(block)) {
                    return false;
                }
                out.put("pickles", Integer.toString(Math.min(value + 1, 4)));
                return true;
            }
            case "candles" -> {
                if (!isCandle(block)) {
                    return false;
                }
                out.put("candles", Integer.toString(Math.min(value + 1, 4)));
                return true;
            }
            case "bamboo_leaf_size" -> {
                if (!"minecraft:bamboo".equals(block)) {
                    return false;
                }
                String raw = stringValue(tag);
                out.put("leaves", switch (raw == null ? "" : raw) {
                    case "small_leaves" -> "small";
                    case "large_leaves" -> "large";
                    default -> "none";
                });
                return true;
            }
            case "bamboo_stalk_thickness" -> {
                if (!"minecraft:bamboo".equals(block)) {
                    return false;
                }
                out.put("age", "thick".equals(stringValue(tag)) ? "1" : "0");
                return true;
            }
            case "dripstone_thickness" -> {
                if (!isSpeleothem(block)) {
                    return false;
                }
                String raw = stringValue(tag);
                if (raw != null) {
                    out.put("thickness", "merge".equals(raw) ? "tip_merge" : raw);
                }
                return true;
            }
            case "hanging" -> {
                if (block.endsWith("_hanging_sign")) {
                    // Bedrock's hanging bit decides which Java block (ceiling vs wall) is emitted.
                    return true;
                }
                if ("minecraft:suspicious_sand".equals(block) || "minecraft:suspicious_gravel".equals(block)) {
                    // Bedrock has a hanging variant; Java has one block and no such property.
                    // Bedrock 有悬挂变体；Java 只有一个方块，没有该属性。
                    return true;
                }
                if (!isSpeleothem(block)) {
                    return false;
                }
                out.put("vertical_direction", value == 0 ? "up" : "down");
                return true;
            }
            case "growth" -> {
                if ("minecraft:leaf_litter".equals(block)) {
                    out.put("segment_amount", Integer.toString(Math.min(value + 1, 4)));
                    return true;
                }
                if ("minecraft:pink_petals".equals(block) || "minecraft:wildflowers".equals(block)) {
                    out.put("flower_amount", Integer.toString(Math.min(value + 1, 4)));
                    return true;
                }
                if ("minecraft:sweet_berry_bush".equals(block)) {
                    // Bedrock exposes growth 0..7; Java only has four age stages.
                    // Bedrock 的 growth 为 0..7；Java 只有四个 age 阶段。
                    out.put("age", Integer.toString(clamp(value, 0, 3)));
                    return true;
                }
                return applyCropAge(block, value, out);
            }
            case "propagule_stage" -> {
                if (!"minecraft:mangrove_propagule".equals(block)) {
                    return false;
                }
                out.put("age", Integer.toString(clamp(value, 0, 4)));
                return true;
            }
            case "books_stored" -> {
                if (!"minecraft:chiseled_bookshelf".equals(block)) {
                    return false;
                }
                // Six slot bits, LSB = slot 0.
                // 六个槽位位，最低位是 slot 0。
                for (int slot = 0; slot < 6; slot++) {
                    out.put("slot_" + slot + "_occupied", (value & (1 << slot)) != 0 ? "true" : "false");
                }
                return true;
            }
            case "turtle_egg_count" -> {
                if (!"minecraft:turtle_egg".equals(block)) {
                    return false;
                }
                out.put("eggs", Integer.toString(turtleEggs(tag)));
                return true;
            }
            case "cracked_state" -> {
                if (!"minecraft:turtle_egg".equals(block)) {
                    return false;
                }
                String raw = stringValue(tag);
                out.put("hatch", switch (raw == null ? "" : raw) {
                    case "cracked" -> "1";
                    case "max_cracked" -> "2";
                    default -> "0";
                });
                return true;
            }
            case "growing_plant_age" -> {
                if (!isCaveVines(block)) {
                    return false;
                }
                // Java cave_vines_plant carries berries only; the age lives on the head block.
                if (!"minecraft:cave_vines_body_with_berries".equals(block)) {
                    out.put("age", Integer.toString(Math.min(Math.max(value, 0), 25)));
                }
                return true;
            }
            case "redstone_signal" -> {
                if (!block.endsWith("_pressure_plate")) {
                    return false;
                }
                if (block.contains("weighted_pressure_plate")) {
                    out.put("power", Integer.toString(Math.min(Math.max(value, 0), 15)));
                } else {
                    out.put("powered", value == 0 ? "false" : "true");
                }
                return true;
            }
            case "height" -> {
                if (!"minecraft:snow_layer".equals(block) && !"minecraft:snow".equals(block)) {
                    return false;
                }
                // Bedrock height is 0..15; Java layers is 1..8.
                out.put("layers", Integer.toString(clamp(value + 1, 1, 8)));
                return true;
            }
            case "sculk_sensor_phase" -> {
                out.put("sculk_sensor_phase", switch (value) {
                    case 1 -> "active";
                    case 2 -> "cooldown";
                    default -> "inactive";
                });
                return true;
            }
            case "rail_direction" -> {
                if (!isRail(block)) {
                    return false;
                }
                if (value >= 0 && value < RAIL_SHAPES.length) {
                    out.put("shape", RAIL_SHAPES[value]);
                }
                return true;
            }
            case "direction" -> {
                if (block.endsWith("_door")) {
                    // Doors use east, south, west, north; beds and fence gates use south, west,
                    // north, east. Read both from the same Bedrock key, so the block decides.
                    if (value >= 0 && value < DOOR_DIRECTION.length) {
                        out.put("facing", DOOR_DIRECTION[value]);
                    }
                    return true;
                }
                if (!block.equals("minecraft:trapdoor") && !block.endsWith("_trapdoor")) {
                    return false;
                }
                // Trapdoors use the four horizontal values in east, west, south, north order.
                if (value >= 0 && value < STAIR_FACING.length) {
                    out.put("facing", STAIR_FACING[value]);
                }
                return true;
            }
            case "minecraft:cardinal_direction" -> {
                if (!block.endsWith("_door")) {
                    return false;
                }
                // 1.21.60 moved doors to a string state whose names are rotated 90° from Java's
                // facing: Bedrock "south" is Java east, "west" is south, and so on.
                String facing = DOOR_CARDINAL_TO_JAVA.get(stringValue(tag));
                if (facing != null) {
                    out.put("facing", facing);
                }
                return true;
            }
            case "rail_data_bit" -> {
                if (!isRail(block)) {
                    return false;
                }
                // Java's plain rail has no powered property; only the three powered varieties do.
                if (!"minecraft:rail".equals(block)) {
                    out.put("powered", value == 0 ? "false" : "true");
                }
                return true;
            }
            case "kelp_age" -> {
                if (!"minecraft:kelp".equals(block)) {
                    return false;
                }
                out.put("age", Integer.toString(clamp(value, 0, 25)));
                return true;
            }
            case "sea_grass_type" -> {
                if (!"minecraft:seagrass".equals(block)) {
                    return false;
                }
                String type = stringValue(tag);
                if ("double_top".equals(type)) {
                    out.put("half", "upper");
                } else if ("double_bot".equals(type)) {
                    out.put("half", "lower");
                }
                return true;
            }
            case "twisting_vines_age" -> {
                if (!"minecraft:twisting_vines".equals(block)) {
                    return false;
                }
                out.put("age", Integer.toString(clamp(value, 0, 25)));
                return true;
            }
            case "weeping_vines_age" -> {
                if (!"minecraft:weeping_vines".equals(block)) {
                    return false;
                }
                out.put("age", Integer.toString(clamp(value, 0, 25)));
                return true;
            }
            case "update_bit" -> {
                if (!isBedrockLeaves(block)) {
                    return false;
                }
                // Java has no update bit; leaves decay when distance reaches 7. Bedrock leaves that
                // are not persistent must not start decay ticking on import.
                out.put("distance", "1");
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    private static boolean isTorch(String bedrockName) {
        return switch (bedrockName) {
            case "minecraft:torch", "minecraft:soul_torch", "minecraft:redstone_torch",
                 "minecraft:unlit_redstone_torch", "minecraft:copper_torch" -> true;
            default -> false;
        };
    }

    private static boolean isComparator(String block) {
        return "minecraft:powered_comparator".equals(block)
                || "minecraft:unpowered_comparator".equals(block);
    }

    private static boolean isRepeater(String block) {
        return "minecraft:powered_repeater".equals(block)
                || "minecraft:unpowered_repeater".equals(block);
    }

    private static boolean isCampfire(String block) {
        return "minecraft:campfire".equals(block) || "minecraft:soul_campfire".equals(block);
    }

    private static boolean isCandle(String block) {
        return "minecraft:candle".equals(block) || block.endsWith("_candle");
    }

    private static boolean isSpeleothem(String block) {
        return "minecraft:icicle".equals(block) || "minecraft:pointed_dripstone".equals(block);
    }

    private static boolean isCaveVines(String block) {
        return "minecraft:cave_vines".equals(block)
                || "minecraft:cave_vines_head_with_berries".equals(block)
                || "minecraft:cave_vines_body_with_berries".equals(block);
    }

    /** Wall torch direction, or null for a floor torch ("unknown"/"top"). Legacy ordinals still work. */
    private static String torchFacing(Tag tag) {
        // Bedrock names the face the torch is attached to; Java names the direction it points,
        // so the two are opposite (east <-> west, north <-> south).
        if (tag instanceof StringTag stringTag) {
            return switch (stringTag.data) {
                case "east" -> "west";
                case "west" -> "east";
                case "north" -> "south";
                case "south" -> "north";
                default -> null;
            };
        }
        return switch (number(tag)) {
            case 1 -> "west";
            case 2 -> "east";
            case 3 -> "north";
            case 4 -> "south";
            default -> null;
        };
    }

    private static String wallTorchName(String javaName) {
        return switch (javaName) {
            case "minecraft:torch" -> "minecraft:wall_torch";
            case "minecraft:soul_torch" -> "minecraft:soul_wall_torch";
            case "minecraft:redstone_torch" -> "minecraft:redstone_wall_torch";
            case "minecraft:copper_torch" -> "minecraft:copper_wall_torch";
            default -> javaName;
        };
    }

    private static boolean applyCropAge(String block, int growth, Map<String, String> out) {
        int age;
        switch (block) {
            case "minecraft:beetroot" -> age = Math.min(growth / 2, 3);
            // Pitcher and torchflower crops keep all eight Java age stages, like Bedrock growth.
            case "minecraft:pitcher_crop", "minecraft:torchflower_crop" -> age = clamp(growth, 0, 7);
            default -> {
                return false;
            }
        }
        out.put("age", Integer.toString(age));
        return true;
    }

    private static int turtleEggs(Tag tag) {
        String raw = stringValue(tag);
        if (raw != null) {
            return switch (raw) {
                case "one_egg" -> 1;
                case "two_egg" -> 2;
                case "three_egg" -> 3;
                case "four_egg" -> 4;
                default -> 1;
            };
        }
        return Math.min(Math.max(number(tag) + 1, 1), 4);
    }

    private static String stringValue(Tag tag) {
        return tag instanceof StringTag stringTag ? stringTag.data : null;
    }

    private static boolean isRail(String block) {
        return switch (block) {
            case "minecraft:rail", "minecraft:powered_rail", "minecraft:detector_rail",
                 "minecraft:activator_rail" -> true;
            default -> false;
        };
    }

    /** Bedrock's leaves blocks; Java's {@code update_bit} counterpart is the decay distance. */
    private static boolean isBedrockLeaves(String block) {
        return block.endsWith("_leaves") || "minecraft:azalea_leaves_flowered".equals(block);
    }

    private static final String LIGHT_BLOCK_PREFIX = "minecraft:light_block_";

    /**
     * Name changes that need Bedrock states (wall torches, cauldrons, light levels, ...), together
     * with properties that only exist on the renamed Java block.
     * <p>
     * 依赖 Bedrock 状态才能确定的 Java 方块名（墙火把、炼药锅、光源等级等），以及这些改名方块
     * 独有的属性。
     */
    private static String blockSpecificJavaName(String bedrockName, String javaName, CompoundTag states,
                                                Map<String, String> out) {
        if (bedrockName.startsWith(LIGHT_BLOCK_PREFIX)) {
            int level = 0;
            try {
                level = Integer.parseInt(bedrockName.substring(LIGHT_BLOCK_PREFIX.length()));
            } catch (NumberFormatException ignored) {
                // Not a light block level: keep level 0.
            }
            out.put("level", Integer.toString(Math.min(Math.max(level, 0), 15)));
            return "minecraft:light";
        }
        if (isTorch(bedrockName)) {
            String facing = torchFacing(states.get("torch_facing_direction"));
            String name = facing == null ? javaName : wallTorchName(javaName);
            if ("minecraft:redstone_torch".equals(name) || "minecraft:redstone_wall_torch".equals(name)) {
                out.put("lit", "minecraft:unlit_redstone_torch".equals(bedrockName) ? "false" : "true");
            }
            return name;
        }
        // Bedrock keeps every head/skull type in one block: facing_direction 2..5 is a wall head,
        // while 0/1 (ceiling/floor) has no Java wall counterpart and becomes the floor head.
        // Bedrock 每种头只有一个方块：facing_direction 2..5 是墙挂头，0/1（天花板/地板）没有对应的
        // Java 墙挂方块，按地板头处理。
        if (isHeadBlock(javaName)) {
            int direction = clamp(states.getInt("facing_direction"), 0, 5);
            out.put("powered", "false");
            if (direction >= 2) {
                out.put("facing", FACING_6[direction]);
                return wallHeadName(javaName);
            }
            out.remove("facing");
            out.put("rotation", "0");
            return javaName;
        }
        if ("minecraft:quartz_block".equals(bedrockName) || "minecraft:purpur_block".equals(bedrockName)) {
            // Bedrock's legacy pillar form keeps the horizontal axis on the non-pillar block.
            // Bedrock 的旧柱形表示把水平轴存在非柱形方块上。
            String axis = states.getString("pillar_axis");
            if ("x".equals(axis) || "z".equals(axis)) {
                out.put("axis", axis);
                return "minecraft:quartz_block".equals(bedrockName)
                        ? "minecraft:quartz_pillar" : "minecraft:purpur_pillar";
            }
            out.remove("axis");
        }
        // Bedrock keeps ceiling and wall hanging signs in one block; the hanging bit splits them.
        if (bedrockName.endsWith("_hanging_sign")) {
            if (states.getByte("hanging") != 0) {
                // For a ceiling sign facing_direction only describes the attachment, not the sign.
                out.remove("facing");
                return javaName;
            }
            out.remove("rotation");
            out.remove("attached");
            return javaName.substring(0, javaName.length() - "_hanging_sign".length()) + "_wall_hanging_sign";
        }
        // Bedrock keeps the attached stem as a facing on the stem block; Java has a separate block
        // with no age property, and facing 0 (unattached) is not a Java facing at all.
        if ("minecraft:melon_stem".equals(bedrockName) || "minecraft:pumpkin_stem".equals(bedrockName)) {
            if (states.getInt("facing_direction") == 0) {
                out.remove("facing");
                return javaName;
            }
            out.remove("age");
            return "minecraft:attached_" + bedrockName.substring("minecraft:".length());
        }
        return switch (bedrockName) {
            case "minecraft:lit_furnace", "minecraft:lit_smoker", "minecraft:lit_blast_furnace",
                 "minecraft:lit_redstone_ore", "minecraft:lit_deepslate_redstone_ore",
                 "minecraft:lit_redstone_lamp" -> {
                out.put("lit", "true");
                yield javaName;
            }
            case "minecraft:daylight_detector_inverted" -> {
                out.put("inverted", "true");
                yield "minecraft:daylight_detector";
            }
            case "minecraft:powered_repeater" -> {
                out.put("powered", "true");
                yield javaName;
            }
            case "minecraft:unpowered_repeater" -> {
                out.put("powered", "false");
                yield javaName;
            }
            case "minecraft:cave_vines", "minecraft:cave_vines_head_with_berries",
                 "minecraft:cave_vines_body_with_berries" -> {
                out.put("berries", "minecraft:cave_vines".equals(bedrockName) ? "false" : "true");
                yield "minecraft:cave_vines_body_with_berries".equals(bedrockName)
                        ? "minecraft:cave_vines_plant" : "minecraft:cave_vines";
            }
            case "minecraft:cauldron" -> cauldronJavaName(states, out);
            case "minecraft:kelp" -> {
                if (states.getInt("kelp_age") >= 25) {
                    out.remove("age");
                    yield "minecraft:kelp_plant";
                }
                yield javaName;
            }
            case "minecraft:seagrass" -> {
                String type = states.getString("sea_grass_type");
                yield "double_top".equals(type) || "double_bot".equals(type)
                        ? "minecraft:tall_seagrass" : javaName;
            }
            case "minecraft:big_dripleaf" -> {
                if (states.getByte("big_dripleaf_head") == 0) {
                    out.remove("tilt");
                    yield "minecraft:big_dripleaf_stem";
                }
                yield javaName;
            }
            case "minecraft:twisting_vines" -> {
                if (states.getInt("twisting_vines_age") >= 25) {
                    out.remove("age");
                    yield "minecraft:twisting_vines_plant";
                }
                yield javaName;
            }
            case "minecraft:weeping_vines" -> {
                if (states.getInt("weeping_vines_age") >= 25) {
                    out.remove("age");
                    yield "minecraft:weeping_vines_plant";
                }
                yield javaName;
            }
            case "minecraft:brown_mushroom_block", "minecraft:red_mushroom_block" -> {
                if (states.getInt("huge_mushroom_bits") == 15) {
                    // Bedrock's all-stem state is Java's separate mushroom_stem block, which has no faces.
                    out.keySet().removeAll(Arrays.asList(FACE_MASK));
                    yield "minecraft:mushroom_stem";
                }
                yield javaName;
            }
            case "minecraft:piston_arm_collision" -> {
                out.put("type", "normal");
                yield javaName;
            }
            case "minecraft:sticky_piston_arm_collision" -> {
                out.put("type", "sticky");
                yield javaName;
            }
            default -> javaName;
        };
    }

    private static String cauldronJavaName(CompoundTag states, Map<String, String> out) {
        int fill = states.getInt("fill_level");
        if (fill <= 0) {
            return "minecraft:cauldron";
        }
        // Bedrock stores 0..6; Java water/powder snow cauldrons only have level 1..3 and lava has none.
        String level = Integer.toString(Math.min(fill, 3));
        return switch (states.getString("cauldron_liquid")) {
            case "water" -> {
                out.put("level", level);
                yield "minecraft:water_cauldron";
            }
            case "powder_snow" -> {
                out.put("level", level);
                yield "minecraft:powder_snow_cauldron";
            }
            case "lava" -> "minecraft:lava_cauldron";
            default -> "minecraft:cauldron";
        };
    }

    /**
     * Bedrock 1.21 gives every double slab its own block; Java keeps one slab with {@code type=double}.
     * Returns the Java slab name, or null when the name is not a double slab.
     * <p>
     * Bedrock 1.21 把每种双台阶拆成独立方块，Java 则用 {@code type=double} 表示。
     */
    private static String doubleSlabBaseName(String javaName) {
        if (!javaName.startsWith("minecraft:") || !javaName.endsWith("_slab")) {
            return null;
        }
        String path = javaName.substring("minecraft:".length());
        String base;
        if (path.startsWith("double_")) {
            base = path.substring("double_".length());
        } else if (path.contains("_double_")) {
            base = path.replace("_double_", "_");
        } else {
            return null;
        }
        // The Bedrock-derived base may still need renaming (normal_stone_slab -> stone_slab).
        return renameToJava("minecraft:" + base);
    }

    /** Bedrock "short" is Java "low" for wall and pale moss carpet connections. */
    private static String wallToJava(Tag tag) {
        String value = tag instanceof StringTag stringTag ? stringTag.data : "none";
        return switch (value) {
            case "short" -> "low";
            case "tall" -> "tall";
            default -> "none";
        };
    }

    private static String wallToBedrock(String value) {
        return switch (value) {
            case "low" -> "short";
            case "tall" -> "tall";
            default -> "none";
        };
    }

    private static void applyForward(Rule rule, Tag tag, Map<String, String> out) {
        int value = number(tag);
        switch (rule.kind) {
            case FLAG -> out.put(rule.javaKey, value != 0 ? "true" : "false");
            case SAME, INT_SAME -> out.put(rule.javaKey, Integer.toString(value));
            case ORDINAL, INT_ORDINAL -> {
                if (tag instanceof StringTag stringTag) {
                    // 1.21+ moved these states to string values; only spellings Java also uses pass through.
                    for (String candidate : rule.values) {
                        if (candidate != null && candidate.equals(stringTag.data)) {
                            out.put(rule.javaKey, candidate);
                            break;
                        }
                    }
                } else if (value >= 0 && value < rule.values.length && rule.values[value] != null) {
                    out.put(rule.javaKey, rule.values[value]);
                }
            }
            case STRING -> {
                if (tag instanceof StringTag stringTag) {
                    out.put(rule.javaKey, stringTag.data);
                }
            }
            case STRING_MAP -> {
                String raw = tag instanceof StringTag stringTag ? stringTag.data : null;
                if (raw == null) {
                    return;
                }
                for (int i = 0; i + 1 < rule.values.length; i += 2) {
                    if (rule.values[i].equals(raw)) {
                        out.put(rule.javaKey, rule.values[i + 1]);
                        return;
                    }
                }
                out.put(rule.javaKey, raw);
            }
        }
    }

    /**
     * Reverse direction. Several Java keys map to more than one Bedrock key (facing/axis/level/
     * sides), so the block name decides which one is written back.
     *
     * @param bedrockStates target compound that receives Bedrock-typed values
     */
    static void toBedrock(String javaBlock, Map<String, String> javaProperties, CompoundTag bedrockStates) {
        if (isHeadBlock(javaBlock)) {
            putHeadToBedrock(javaBlock, javaProperties, bedrockStates);
            return;
        }
        if ("minecraft:chiseled_bookshelf".equals(javaBlock)) {
            // Bedrock keeps the six slots in one int bitmask and the facing in an int direction.
            // Bedrock 用一个 int 位掩码保存六个槽位，朝向用 int direction。
            int mask = 0;
            for (int slot = 0; slot < 6; slot++) {
                if (Boolean.parseBoolean(javaProperties.get("slot_" + slot + "_occupied"))) {
                    mask |= 1 << slot;
                }
            }
            bedrockStates.putInt("books_stored", mask);
            String facing = javaProperties.get("facing");
            if (facing != null) {
                ordinalBackInt("direction", DOOR_FACING, facing, bedrockStates);
            }
            return;
        }
        for (Map.Entry<String, String> entry : javaProperties.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (applyBlockKeyToBedrock(javaBlock, key, value, bedrockStates)) {
                continue;
            }
            switch (key) {
                case "facing" -> {
                    if (!isWallMounted(javaBlock)) {
                        reverseFacing(javaBlock, value, bedrockStates);
                    }
                }
                case "axis" -> reverseAxis(javaBlock, value, bedrockStates);
                case "half" -> reverseHalf(javaBlock, value, bedrockStates);
                case "shape" -> reverseShape(javaBlock, value, bedrockStates);
                case "type" -> reverseSlabType(javaBlock, value, bedrockStates);
                case WATERLOGGED -> {
                    // Bedrock has no such property: water lives in the second block layer, which the
                    // section codec handles separately.
                }
                case "level" -> reverseLevel(javaBlock, value, bedrockStates);
                case "east", "north", "south", "west", "up", "down" -> {
                    // Handled as a group below; single-face keys are not individual Bedrock props.
                }
                default -> {
                    Rule rule = BY_JAVA_KEY.get(key);
                    if (rule != null) {
                        applyBackward(rule, value, bedrockStates);
                    }
                }
            }
        }
        reverseSides(javaBlock, javaProperties, bedrockStates);
        reverseConnections(javaBlock, javaProperties, bedrockStates);
        reversePaleMoss(javaBlock, javaProperties, bedrockStates);
        reverseFaceMask(javaBlock, javaProperties, bedrockStates);
        if ("minecraft:scaffolding".equals(javaBlock)) {
            // 1.26.70 added the dedicated bottom bit; stability_check is the legacy duplicate and is
            // false in new states.
            // 1.26.70 新增独立 bottom 位；stability_check 是旧版别名，新状态里恒为 false。
            bedrockStates.putByte("stability_check", 0);
        }
        if (javaBlock.endsWith("_wall_hanging_sign")) {
            bedrockStates.putByte("hanging", 0);
            bedrockStates.putByte("attached_bit", 0);
            bedrockStates.putInt("ground_sign_direction", 0);
        } else if (javaBlock.endsWith("_hanging_sign")) {
            // A ceiling hanging sign has no Java facing; Bedrock still requires the state, and its
            // rotation lives in ground_sign_direction.
            bedrockStates.putByte("hanging", 1);
            bedrockStates.putInt("facing_direction", 0);
            bedrockStates.putInt("ground_sign_direction",
                    clamp(parseInt(javaProperties.get("rotation"), 8), 0, 15));
        }
        if ("minecraft:big_dripleaf_stem".equals(javaBlock)) {
            bedrockStates.putByte("big_dripleaf_head", 0);
            bedrockStates.putString("big_dripleaf_tilt", "none");
        } else if ("minecraft:big_dripleaf".equals(javaBlock)) {
            bedrockStates.putByte("big_dripleaf_head", 1);
            if (!bedrockStates.contains("big_dripleaf_tilt")) {
                bedrockStates.putString("big_dripleaf_tilt", "none");
            }
        }
        if ("minecraft:seagrass".equals(javaBlock)) {
            bedrockStates.putString("sea_grass_type", "default");
        }
        if ("minecraft:kelp_plant".equals(javaBlock)) {
            // Java's body has no age; Bedrock uses age 25 for the body, 0-24 for the growing tip.
            bedrockStates.putInt("kelp_age", 25);
        }
        if ("minecraft:twisting_vines_plant".equals(javaBlock)) {
            bedrockStates.putInt("twisting_vines_age", 25);
        }
        if ("minecraft:weeping_vines_plant".equals(javaBlock)) {
            bedrockStates.putInt("weeping_vines_age", 25);
        }
        putTorchToBedrock(javaBlock, javaProperties, bedrockStates);
        if ("minecraft:attached_melon_stem".equals(javaBlock)
                || "minecraft:attached_pumpkin_stem".equals(javaBlock)) {
            // The attached stem shares the Bedrock block with the growing stem; it is always grown.
            bedrockStates.putInt("growth", 7);
        }
        putCauldronToBedrock(javaBlock, javaProperties, bedrockStates);
        if ("minecraft:cave_vines_plant".equals(javaBlock)) {
            // Java's body has no age; Bedrock stores the distance from the head to tell body from head.
            bedrockStates.putInt("growing_plant_age", 25);
        }
        if (isWallMounted(javaBlock)) {
            putWallMountedToBedrock(javaBlock, javaProperties, bedrockStates);
        }
    }

    /**
     * Whether the block is one of the head/skull families Bedrock keeps as a single block per type;
     * {@code piston_head} also ends in "_head" but is a different block with its own states.
     * <p>
     * 是否属于 Bedrock 每种只保留一个方块的“头/头颅”家族；{@code piston_head} 同样以 "_head"
     * 结尾，但它是另一类方块，状态也不同。
     */
    private static boolean isHeadBlock(String javaBlock) {
        return (javaBlock.endsWith("_head") || javaBlock.endsWith("_skull"))
                && !"minecraft:piston_head".equals(javaBlock);
    }

    /**
     * Head/skull state on the Bedrock side: a wall head is the horizontal facing_direction 2..5,
     * a floor head is 1 (up). The value must be written as an int tag because the palette stores
     * {@code facing_direction} as TAG_Int and {@code Hash.hashBlock} includes the tag type, so a
     * byte would miss the exact palette entry.
     * <p>
     * Bedrock 侧的头/头颅状态：墙挂头用水平 facing_direction 2..5，地板头用 1(up)。该值必须写成
     * IntTag——调色板里 {@code facing_direction} 是 TAG_Int，而 {@code Hash.hashBlock} 把 tag
     * 类型计入哈希，写成 ByteTag 会匹配不到精确条目。
     */
    private static void putHeadToBedrock(String javaBlock, Map<String, String> in, CompoundTag out) {
        if (javaBlock.endsWith("_wall_head") || javaBlock.endsWith("_wall_skull")) {
            out.putInt("facing_direction", wallFacing(in.get("facing")));
        } else {
            out.putInt("facing_direction", 1);
        }
    }

    /**
     * Bedrock's horizontal facing_direction (2..5) for a Java facing; unknown values stay north.
     * <p>
     * Java {@code facing} 对应的 Bedrock 水平 {@code facing_direction}（2..5）；未知值回退到北。
     */
    private static int wallFacing(String facing) {
        for (int i = 2; i < FACING_6.length; i++) {
            if (FACING_6[i].equals(facing)) {
                return i;
            }
        }
        return 2;
    }

    /**
     * Java's wall-mounted head/skull name for a base head family block.
     * <p>
     * 由基础头/头颅名得到 Java 的墙挂形态名。
     */
    private static String wallHeadName(String javaName) {
        if (javaName.endsWith("_head")) {
            return javaName.substring(0, javaName.length() - "_head".length()) + "_wall_head";
        }
        return javaName.substring(0, javaName.length() - "_skull".length()) + "_wall_skull";
    }

    /**
     * Java state keys whose Bedrock key and/or value depends on the block. A {@code true} return
     * means the key was consumed and the generic rule table must not see it.
     * <p>
     * 反向语义随方块而变的 Java 状态键；返回 true 表示已处理，通用规则表不得再看到该键。
     */
    private static boolean applyBlockKeyToBedrock(String block, String key, String value, CompoundTag out) {
        switch (key) {
            case "lit" -> {
                if (isCampfire(block)) {
                    out.putByte("extinguished", isTrue(value, true) ? 0 : 1);
                    return true;
                }
                // lit/unlit counterparts are separate Bedrock blocks; the name already chose one.
                return isLitVariantBlock(block);
            }
            case "mode" -> {
                if (!"minecraft:comparator".equals(block)) {
                    return false;
                }
                out.putByte("output_subtract_bit", "subtract".equals(value) ? 1 : 0);
                return true;
            }
            case "powered" -> {
                if ("minecraft:comparator".equals(block)) {
                    out.putByte("output_lit_bit", isTrue(value, false) ? 1 : 0);
                    return true;
                }
                if ("minecraft:repeater".equals(block)) {
                    return true; // The Bedrock name (powered_repeater/unpowered_repeater) carries it.
                }
                if ("minecraft:lever".equals(block)) {
                    out.putByte("open_bit", isTrue(value, false) ? 1 : 0);
                    return true;
                }
                if (block.endsWith("_pressure_plate")) {
                    out.putInt("redstone_signal", isTrue(value, false) ? 15 : 0);
                    return true;
                }
                if (block.endsWith("_button")) {
                    out.putByte("button_pressed_bit", isTrue(value, false) ? 1 : 0);
                    return true;
                }
                if (isRail(block)) {
                    out.putByte("rail_data_bit", isTrue(value, false) ? 1 : 0);
                    return true;
                }
                if (block.endsWith("_door") || block.endsWith("_fence_gate") || block.endsWith("_trapdoor")) {
                    // Bedrock derives the redstone state of doors, gates and trapdoors; no state to write.
                    return true;
                }
                return false;
            }
            case "power" -> {
                if (!block.endsWith("_pressure_plate")) {
                    return false;
                }
                out.putInt("redstone_signal", clamp(parseInt(value, 0), 0, 15));
                return true;
            }
            case "layers" -> {
                if (!"minecraft:snow".equals(block)) {
                    return false;
                }
                out.putInt("height", clamp(parseInt(value, 1) - 1, 0, 15));
                return true;
            }
            case "up" -> {
                if (!block.endsWith("_wall")) {
                    return false;
                }
                out.putByte("wall_post_bit", isTrue(value, true) ? 1 : 0);
                return true;
            }
            case "facing" -> {
                if (!"minecraft:attached_melon_stem".equals(block)
                        && !"minecraft:attached_pumpkin_stem".equals(block)) {
                    return false;
                }
                ordinalBackInt("facing_direction", FACING_6, value, out);
                return true;
            }
            case "sculk_sensor_phase" -> {
                out.putInt("sculk_sensor_phase", switch (value) {
                    case "active" -> 1;
                    case "cooldown" -> 2;
                    default -> 0;
                });
                return true;
            }
            case "delay" -> {
                if (!"minecraft:repeater".equals(block)) {
                    return false;
                }
                out.putInt("repeater_delay", clamp(parseInt(value, 1) - 1, 0, 3));
                return true;
            }
            case "enabled" -> {
                if (!"minecraft:hopper".equals(block)) {
                    return false;
                }
                out.putByte("toggle_bit", isTrue(value, true) ? 0 : 1);
                return true;
            }
            case "candles" -> {
                if (!isCandle(block)) {
                    return false;
                }
                out.putInt("candles", clamp(parseInt(value, 1) - 1, 0, 3));
                return true;
            }
            case "pickles" -> {
                if (!"minecraft:sea_pickle".equals(block)) {
                    return false;
                }
                out.putInt("cluster_count", clamp(parseInt(value, 1) - 1, 0, 3));
                return true;
            }
            case "charges" -> {
                if (!"minecraft:respawn_anchor".equals(block)) {
                    return false;
                }
                out.putInt("respawn_anchor_charge", clamp(parseInt(value, 0), 0, 4));
                return true;
            }
            case "leaves" -> {
                if (!"minecraft:bamboo".equals(block)) {
                    return false;
                }
                out.putString("bamboo_leaf_size", switch (value) {
                    case "small" -> "small_leaves";
                    case "large" -> "large_leaves";
                    default -> "no_leaves";
                });
                return true;
            }
            case "age" -> {
                if ("minecraft:sweet_berry_bush".equals(block)) {
                    out.putInt("growth", clamp(parseInt(value, 0), 0, 3));
                    return true;
                }
                if ("minecraft:mangrove_propagule".equals(block)) {
                    out.putInt("propagule_stage", clamp(parseInt(value, 0), 0, 4));
                    return true;
                }
                if ("minecraft:bamboo".equals(block)) {
                    out.putString("bamboo_stalk_thickness", "1".equals(value) ? "thick" : "thin");
                    return true;
                }
                if ("minecraft:beetroots".equals(block)) {
                    out.putInt("growth", clamp(parseInt(value, 0) * 2, 0, 7));
                    return true;
                }
                if ("minecraft:pitcher_crop".equals(block)) {
                    out.putInt("growth", clamp(parseInt(value, 0), 0, 7));
                    return true;
                }
                if ("minecraft:torchflower_crop".equals(block)) {
                    out.putInt("growth", clamp(parseInt(value, 0), 0, 7));
                    return true;
                }
                if ("minecraft:cave_vines".equals(block)) {
                    out.putInt("growing_plant_age", clamp(parseInt(value, 0), 0, 25));
                    return true;
                }
                if ("minecraft:kelp".equals(block)) {
                    out.putInt("kelp_age", clamp(parseInt(value, 0), 0, 25));
                    return true;
                }
                if ("minecraft:twisting_vines".equals(block)) {
                    out.putInt("twisting_vines_age", clamp(parseInt(value, 0), 0, 25));
                    return true;
                }
                if ("minecraft:weeping_vines".equals(block)) {
                    out.putInt("weeping_vines_age", clamp(parseInt(value, 0), 0, 25));
                    return true;
                }
                return false;
            }
            case "hanging" -> {
                if (!"minecraft:mangrove_propagule".equals(block)) {
                    return false;
                }
                out.putByte("hanging", isTrue(value, false) ? 1 : 0);
                return true;
            }
            case "stage" -> {
                // Mangrove propagule has a Java-only visual stage; Bedrock stores no equivalent.
                // 红树林胎生苗的 stage 只是 Java 的视觉阶段，Bedrock 没有对应状态。
                return "minecraft:mangrove_propagule".equals(block);
            }
            case "segment_amount" -> {
                if (!"minecraft:leaf_litter".equals(block)) {
                    return false;
                }
                out.putInt("growth", clamp(parseInt(value, 1) - 1, 0, 3));
                return true;
            }
            case "flower_amount" -> {
                if (!"minecraft:pink_petals".equals(block) && !"minecraft:wildflowers".equals(block)) {
                    return false;
                }
                out.putInt("growth", clamp(parseInt(value, 1) - 1, 0, 3));
                return true;
            }
            case "half" -> {
                if (!"minecraft:tall_seagrass".equals(block)) {
                    return false;
                }
                out.putString("sea_grass_type", "upper".equals(value) ? "double_top" : "double_bot");
                return true;
            }
            case "tilt" -> {
                if (!"minecraft:big_dripleaf".equals(block)) {
                    return false;
                }
                out.putString("big_dripleaf_tilt", switch (value) {
                    case "partial" -> "partial_tilt";
                    case "full" -> "full_tilt";
                    case "unstable" -> "unstable";
                    default -> "none";
                });
                return true;
            }
            case "hatch" -> {
                if (!"minecraft:turtle_egg".equals(block)) {
                    return false;
                }
                out.putString("cracked_state", switch (parseInt(value, 0)) {
                    case 1 -> "cracked";
                    case 2 -> "max_cracked";
                    default -> "no_cracks";
                });
                return true;
            }
            case "eggs" -> {
                if (!"minecraft:turtle_egg".equals(block)) {
                    return false;
                }
                out.putString("turtle_egg_count", switch (clamp(parseInt(value, 1), 1, 4)) {
                    case 1 -> "one_egg";
                    case 2 -> "two_egg";
                    case 3 -> "three_egg";
                    default -> "four_egg";
                });
                return true;
            }
            case "thickness" -> {
                if (!isSpeleothem(block)) {
                    return false;
                }
                out.putString("dripstone_thickness", "tip_merge".equals(value) ? "merge" : value);
                return true;
            }
            case "vertical_direction" -> {
                if (!isSpeleothem(block)) {
                    return false;
                }
                out.putByte("hanging", "down".equals(value) ? 1 : 0);
                return true;
            }
            case "bottom" -> {
                if (!"minecraft:pale_moss_carpet".equals(block)) {
                    return false;
                }
                out.putByte("upper_block_bit", isTrue(value, true) ? 0 : 1);
                return true;
            }
            case "level" -> {
                // Light's level lives in the Bedrock block name; cauldron levels are written below.
                return "minecraft:light".equals(block) || isCauldron(block);
            }
            case "berries" -> {
                return isCaveVines(block);
            }
            case "rotation" -> {
                // Bedrock stores sign/banner rotation as an int; the generic SAME rule writes a byte,
                // which would miss the exact palette hash.
                out.putInt("ground_sign_direction", clamp(parseInt(value, 0), 0, 15));
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    private static boolean isLitVariantBlock(String block) {
        return switch (block) {
            case "minecraft:furnace", "minecraft:smoker", "minecraft:blast_furnace",
                 "minecraft:redstone_ore", "minecraft:deepslate_redstone_ore", "minecraft:redstone_lamp",
                 "minecraft:redstone_torch", "minecraft:redstone_wall_torch" -> true;
            default -> false;
        };
    }

    private static boolean isCauldron(String block) {
        return "minecraft:cauldron".equals(block) || "minecraft:water_cauldron".equals(block)
                || "minecraft:lava_cauldron".equals(block) || "minecraft:powder_snow_cauldron".equals(block);
    }

    /** Torches keep their direction as a Bedrock string; Java floor torches have none ("unknown"). */
    private static void putTorchToBedrock(String block, Map<String, String> in, CompoundTag out) {
        boolean wall = switch (block) {
            case "minecraft:wall_torch", "minecraft:soul_wall_torch",
                 "minecraft:redstone_wall_torch", "minecraft:copper_wall_torch" -> true;
            default -> false;
        };
        boolean floor = switch (block) {
            case "minecraft:torch", "minecraft:soul_torch", "minecraft:redstone_torch",
                 "minecraft:copper_torch" -> true;
            default -> false;
        };
        if (wall) {
            // The Bedrock state is the attached face, the opposite of Java's pointing direction.
            out.putString("torch_facing_direction", switch (in.getOrDefault("facing", "north")) {
                case "east" -> "west";
                case "west" -> "east";
                case "south" -> "north";
                default -> "south";
            });
        } else if (floor) {
            out.putString("torch_facing_direction", "unknown");
        }
    }

    private static void putCauldronToBedrock(String block, Map<String, String> in, CompoundTag out) {
        switch (block) {
            case "minecraft:cauldron" -> {
                // Pre-1.17 worlds store the water level on the cauldron block itself. Modern Java
                // has no level on an empty cauldron, so a present level means it is a water cauldron
                // and can be upgraded the same way the vanilla datafixer does.
                // 1.17 以前把水位存在 cauldron 方块本身；现代 Java 的空炼药锅没有 level，因此带 level
                // 的旧状态就是含水炼药锅，按原版 datafixer 的做法升级。
                out.putString("cauldron_liquid", "water");
                out.putInt("fill_level", clamp(parseInt(in.get("level"), 0), 0, 3));
            }
            case "minecraft:water_cauldron" -> {
                out.putString("cauldron_liquid", "water");
                out.putInt("fill_level", clamp(parseInt(in.get("level"), 1), 1, 3));
            }
            case "minecraft:powder_snow_cauldron" -> {
                out.putString("cauldron_liquid", "powder_snow");
                out.putInt("fill_level", clamp(parseInt(in.get("level"), 1), 1, 3));
            }
            case "minecraft:lava_cauldron" -> {
                out.putString("cauldron_liquid", "lava");
                out.putInt("fill_level", 6);
            }
            default -> {
            }
        }
    }

    /** Bedrock keys that can carry Java's {@code facing}, in the order variants are tried. */
    private static final String[] FACING_KEYS = {
            "facing_direction", "minecraft:cardinal_direction", "minecraft:facing_direction",
            "minecraft:block_face", "direction", "weirdo_direction", "torch_facing_direction"
    };

    /**
     * Every Bedrock state worth trying for one Java state.
     * <p>
     * Bedrock keeps moving states around (1.21 turned {@code direction} into
     * {@code minecraft:cardinal_direction}, added {@code minecraft:corner}, dropped
     * {@code top_slot_bit} on slabs) and a world may hold states from any of those eras, so instead of
     * guessing the version we hand the caller a short list: the primary representation plus variants
     * with the same information under the older keys. The palette picks the first exact hit.
     * <p>
     * Bedrock 各版本把状态键挪过几次（1.21 把 {@code direction} 改成
     * {@code minecraft:cardinal_direction}、新增 {@code minecraft:corner}、板去掉
     * {@code top_slot_bit}）。这里给出"主表示 + 旧键变体"，由调色板取第一个精确命中的。
     */
    static List<CompoundTag> toBedrockVariants(String javaBlock, Map<String, String> javaProperties) {
        CompoundTag primary = new CompoundTag();
        toBedrock(javaBlock, javaProperties, primary);

        List<CompoundTag> variants = new ArrayList<>();
        variants.add(primary);

        String facing = javaProperties.get("facing");
        if (facing != null) {
            for (String key : FACING_KEYS) {
                if (primary.contains(key)) {
                    continue;
                }
                CompoundTag copy = without(primary, FACING_KEYS);
                switch (key) {
                    case "minecraft:cardinal_direction" ->
                            copy.putString(key, doorCardinal(javaBlock, facing));
                    case "minecraft:facing_direction", "minecraft:block_face" -> copy.putString(key, facing);
                    case "direction" -> ordinalBackInt(key,
                            javaBlock.endsWith("_door") ? DOOR_DIRECTION : DOOR_FACING, facing, copy);
                    case "weirdo_direction" -> putOrdinal(copy, key, STAIR_FACING, facing);
                    case "torch_facing_direction" -> putOrdinal(copy, key, TORCH_FACING, facing);
                    default -> putOrdinal(copy, key, FACING_6, facing);
                }
                variants.add(copy);
            }
        }
        if (primary.contains("minecraft:corner")) {
            // Bedrock before 1.21 derives the corner itself and stores no such state.
            variants.add(without(primary, "minecraft:corner"));
        }
        if (primary.contains("minecraft:vertical_half") && javaProperties.containsKey("type")) {
            CompoundTag legacy = without(primary, "minecraft:vertical_half");
            legacy.putByte("top_slot_bit", "top".equals(javaProperties.get("type")) ? 1 : 0);
            variants.add(legacy);
        }
        return variants;
    }

    private static CompoundTag without(CompoundTag source, String... keys) {
        CompoundTag copy = source.copy();
        for (String key : keys) {
            copy.remove(key);
        }
        return copy;
    }

    private static void putOrdinal(CompoundTag target, String key, String[] values, String javaValue) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(javaValue)) {
                target.putByte(key, i);
                return;
            }
        }
    }

    private static final String[] FACING_6 = {"down", "up", "north", "south", "west", "east"};
    private static final String[] STAIR_FACING = {"east", "west", "south", "north"};
    private static final String[] DOOR_FACING = {"south", "west", "north", "east"};
    /** Bedrock door direction order before 1.21.60 (beds and fence gates keep DOOR_FACING). */
    private static final String[] DOOR_DIRECTION = {"east", "south", "west", "north"};
    /** Bedrock 1.21.60+ door cardinal names to Java facing: "south" is Java east. */
    private static final Map<String, String> DOOR_CARDINAL_TO_JAVA = Map.of(
            "south", "east", "west", "south", "north", "west", "east", "north");
    /** Inverse of {@link #DOOR_CARDINAL_TO_JAVA}, used when writing a door state. */
    private static final Map<String, String> JAVA_TO_DOOR_CARDINAL = Map.of(
            "east", "south", "south", "west", "west", "north", "north", "east");
    private static final String[] TORCH_FACING = {"north", "east", "west", "south", "north", "up"};

    private static void reverseFacing(String block, String facing, CompoundTag out) {
        if (isJavaTorch(block)) {
            return; // putTorchToBedrock writes it as a Bedrock string
        }
        if (block.endsWith("_stairs")) {
            ordinalBackInt("weirdo_direction", STAIR_FACING, facing, out);
        } else if (block.endsWith("_trapdoor")) {
            // Bedrock trapdoors use the four horizontal values, not the six-faced facing_direction.
            ordinalBackInt("direction", STAIR_FACING, facing, out);
        } else if (block.endsWith("_door")) {
            // Doors use a different order from beds and fence gates.
            ordinalBackInt("direction", DOOR_DIRECTION, facing, out);
        } else if (block.endsWith("_bed") || block.equals("minecraft:bed")) {
            ordinalBackInt("direction", DOOR_FACING, facing, out);
        } else if (block.endsWith("_wall_banner") || block.endsWith("_wall_hanging_sign")) {
            ordinalBackInt("facing_direction", FACING_6, facing, out);
        } else if (block.endsWith("_item_frame")) {
            ordinalBackInt("facing_direction", FACING_6, facing, out);
        } else {
            ordinalBack("facing_direction", FACING_6, facing, out);
        }
    }

    private static boolean isJavaTorch(String block) {
        return switch (block) {
            case "minecraft:torch", "minecraft:wall_torch", "minecraft:soul_torch",
                 "minecraft:soul_wall_torch", "minecraft:redstone_torch", "minecraft:redstone_wall_torch",
                 "minecraft:copper_torch", "minecraft:copper_wall_torch" -> true;
            default -> false;
        };
    }

    private static void reverseHalf(String block, String half, CompoundTag out) {
        boolean doorLike = block.endsWith("_door") || block.equals("minecraft:tall_grass")
                || block.equals("minecraft:large_fern") || block.equals("minecraft:sunflower")
                || block.equals("minecraft:lilac") || block.equals("minecraft:rose_bush")
                || block.equals("minecraft:peony") || block.equals("minecraft:pitcher_crop")
                || block.equals("minecraft:small_dripleaf");
        if (doorLike) {
            ordinalBack("upper_block_bit", new String[]{"lower", "upper"}, half, out);
        } else {
            ordinalBack("upside_down_bit", new String[]{"bottom", "top"}, half, out);
        }
    }

    /**
     * Stair {@code shape} back to Bedrock's {@code minecraft:corner}; {@code straight} is "none".
     * Worlds written before 1.21 have no corner state, and the caller retries without it.
     */
    private static void reverseShape(String block, String shape, CompoundTag out) {
        if (isRail(block)) {
            ordinalBackInt("rail_direction", RAIL_SHAPES, shape, out);
            return;
        }
        if (!block.endsWith("_stairs")) {
            return;
        }
        out.putString("minecraft:corner", "straight".equals(shape) ? "none" : shape);
    }

    /** Slab {@code type} back to Bedrock's {@code minecraft:vertical_half}. */
    private static void reverseSlabType(String block, String type, CompoundTag out) {
        if (!block.endsWith("_slab")) {
            return;
        }
        if ("double".equals(type)) {
            // A double slab is a separate Bedrock block; the name mapping handles the swap.
            out.putString("minecraft:vertical_half", "bottom");
            return;
        }
        out.putString("minecraft:vertical_half", type);
    }

    private static boolean isConnectionBlock(String block) {
        return block.endsWith("_fence") || block.endsWith("_pane") || block.endsWith("_bars")
                || block.equals("minecraft:chorus_plant") || block.equals("minecraft:iron_bars");
    }

    /** Fences, panes and bars keep their connection bits under namespaced keys in Bedrock 1.21+. */
    private static void reverseConnections(String block, Map<String, String> in, CompoundTag out) {
        if (!isConnectionBlock(block)) {
            return;
        }
        for (String side : new String[]{"north", "east", "south", "west"}) {
            String value = in.get(side);
            if (value != null) {
                out.putByte("minecraft:connection_" + side, Boolean.parseBoolean(value) ? 1 : 0);
            }
        }
        String up = in.get("up");
        if (up != null && (block.equals("minecraft:chorus_plant") || block.equals("minecraft:fire"))) {
            out.putByte("minecraft:connection_up", Boolean.parseBoolean(up) ? 1 : 0);
        }
        String down = in.get("down");
        if (down != null && block.equals("minecraft:chorus_plant")) {
            out.putByte("minecraft:connection_down", Boolean.parseBoolean(down) ? 1 : 0);
        }
    }

    private static void reverseAxis(String block, String axis, CompoundTag out) {
        // 1.21+ Bedrock stores axes as strings, not ordinals.
        if (block.endsWith("_portal")) {
            out.putString("portal_axis", axis);
        } else {
            out.putString("pillar_axis", axis);
        }
    }

    private static void reverseLevel(String block, String level, CompoundTag out) {
        String key;
        if (block.contains("water") || block.equals("minecraft:lava")) {
            key = "liquid_depth";
        } else if (block.endsWith("composter")) {
            key = "composter_fill_level";
        } else {
            key = "fill_level";
        }
        try {
            out.putByte(key, Integer.parseInt(level));
        } catch (NumberFormatException ignored) {
        }
    }

    private static void reverseSides(String block, Map<String, String> in, CompoundTag out) {
        boolean wall = block.endsWith("_wall");
        boolean wire = block.equals("minecraft:redstone_wire");
        if (!wall && !wire) {
            return;
        }
        String[] sides = {"north", "east", "south", "west"};
        for (String side : sides) {
            String value = in.get(side);
            if (value == null) {
                continue;
            }
            String key = wall ? "wall_connection_type_" + side : "redstone_" + side;
            if (wall) {
                out.putString(key, wallToBedrock(value));
            } else {
                out.putString(key, value);
            }
        }
    }

    private static void reversePaleMoss(String block, Map<String, String> in, CompoundTag out) {
        if (!block.equals("minecraft:pale_moss_carpet")) {
            return;
        }
        for (String side : new String[]{"north", "east", "south", "west"}) {
            String value = in.get(side);
            if (value != null) {
                out.putString("pale_moss_carpet_side_" + side, wallToBedrock(value));
            }
        }
    }

    private static void reverseFaceMask(String block, Map<String, String> in, CompoundTag out) {
        switch (block) {
            case "minecraft:glow_lichen", "minecraft:sculk_vein" ->
                    out.putByte("multi_face_direction_bits", maskToBedrock(MULTI_FACE_MASK, in));
            case "minecraft:vine" ->
                    out.putByte("vine_direction_bits", maskToBedrock(VINE_MASK, in));
            case "minecraft:brown_mushroom_block", "minecraft:red_mushroom_block" ->
                    out.putByte("huge_mushroom_bits", maskToBedrock(FACE_MASK, in));
            case "minecraft:mushroom_stem" -> out.putByte("huge_mushroom_bits", 15);
            default -> {
            }
        }
    }

    private static void ordinalBack(String key, String[] values, String javaValue, CompoundTag out) {
        for (int i = 0; i < values.length; i++) {
            if (javaValue.equals(values[i])) {
                out.putByte(key, i);
                return;
            }
        }
        out.putByte(key, 0);
    }

    /** Same as {@link #ordinalBack} for Bedrock states stored as an int (direction, rail_direction). */
    private static void ordinalBackInt(String key, String[] values, String javaValue, CompoundTag out) {
        for (int i = 0; i < values.length; i++) {
            if (javaValue.equals(values[i])) {
                out.putInt(key, i);
                return;
            }
        }
        out.putInt(key, 0);
    }

    /** Bedrock 1.21.60+ door cardinal name for a Java facing; other blocks use the compass name. */
    private static String doorCardinal(String block, String facing) {
        return block.endsWith("_door") ? JAVA_TO_DOOR_CARDINAL.getOrDefault(facing, facing) : facing;
    }

    private static void applyBackward(Rule rule, String javaValue, CompoundTag out) {
        switch (rule.kind) {
            case FLAG -> out.putByte(rule.bedrockKey, Boolean.parseBoolean(javaValue) ? 1 : 0);
            case SAME -> {
                try {
                    out.putByte(rule.bedrockKey, Integer.parseInt(javaValue));
                } catch (NumberFormatException ignored) {
                }
            }
            case INT_SAME -> {
                try {
                    out.putInt(rule.bedrockKey, Integer.parseInt(javaValue));
                } catch (NumberFormatException ignored) {
                }
            }
            case ORDINAL -> ordinalBack(rule.bedrockKey, rule.values, javaValue, out);
            case INT_ORDINAL -> ordinalBackInt(rule.bedrockKey, rule.values, javaValue, out);
            case STRING -> out.putString(rule.bedrockKey, javaValue);
            case STRING_MAP -> {
                for (int i = 0; i + 1 < rule.values.length; i += 2) {
                    if (rule.values[i + 1].equals(javaValue)) {
                        out.putString(rule.bedrockKey, rule.values[i]);
                        return;
                    }
                }
                out.putString(rule.bedrockKey, javaValue);
            }
        }
    }

    private static void putLeverToJava(Tag tag, Map<String, String> out) {
        if (tag instanceof StringTag stringTag) {
            switch (stringTag.data) {
                case "down_east_west" -> {
                    out.put("face", "ceiling");
                    out.put("facing", "east");
                }
                case "down_north_south" -> {
                    out.put("face", "ceiling");
                    out.put("facing", "north");
                }
                case "up_east_west" -> {
                    out.put("face", "floor");
                    out.put("facing", "east");
                }
                case "up_north_south" -> {
                    out.put("face", "floor");
                    out.put("facing", "north");
                }
                case "east" -> {
                    out.put("face", "wall");
                    out.put("facing", "east");
                }
                case "west" -> {
                    out.put("face", "wall");
                    out.put("facing", "west");
                }
                case "south" -> {
                    out.put("face", "wall");
                    out.put("facing", "south");
                }
                case "north" -> {
                    out.put("face", "wall");
                    out.put("facing", "north");
                }
                default -> putLeverOrdinalToJava(0, out);
            }
            return;
        }
        putLeverOrdinalToJava(number(tag), out);
    }

    private static void putLeverOrdinalToJava(int dir, Map<String, String> out) {
        switch (dir) {
            case 1 -> {
                out.put("face", "wall");
                out.put("facing", "east");
            }
            case 2 -> {
                out.put("face", "wall");
                out.put("facing", "west");
            }
            case 3 -> {
                out.put("face", "wall");
                out.put("facing", "south");
            }
            case 4 -> {
                out.put("face", "wall");
                out.put("facing", "north");
            }
            case 5 -> {
                out.put("face", "floor");
                out.put("facing", "north");
            }
            case 6 -> {
                out.put("face", "floor");
                out.put("facing", "east");
            }
            case 7 -> {
                out.put("face", "ceiling");
                out.put("facing", "north");
            }
            default -> {
                out.put("face", "ceiling");
                out.put("facing", "east");
            }
        }
    }

    private static void putWallMountedToBedrock(String block, Map<String, String> in, CompoundTag out) {
        String face = in.getOrDefault("face", "wall");
        String facing = in.getOrDefault("facing", "north");
        int dir;
        if ("floor".equals(face)) {
            dir = 1; // UP
        } else if ("ceiling".equals(face)) {
            dir = 0; // DOWN
        } else {
            dir = switch (facing) {
                case "south" -> 3;
                case "west" -> 4;
                case "east" -> 5;
                default -> 2;
            };
        }
        if ("minecraft:lever".equals(block)) {
            // 1.21+ Bedrock spells the lever's attachment/pointing as a string enum. "up_*" is
            // attached to the floor, "down_*" to the ceiling.
            out.putString("lever_direction", switch (face) {
                case "floor" -> isNorthSouth(facing) ? "up_north_south" : "up_east_west";
                case "ceiling" -> isNorthSouth(facing) ? "down_north_south" : "down_east_west";
                default -> switch (facing) {
                    case "south", "west", "east" -> facing;
                    default -> "north";
                };
            });
        } else {
            out.putInt("facing_direction", dir);
        }
    }

    private static boolean isNorthSouth(String facing) {
        return "north".equals(facing) || "south".equals(facing);
    }

    private static int number(Tag tag) {
        if (tag instanceof NumberTag<?> numberTag) {
            return numberTag.getData().intValue();
        }
        if (tag instanceof StringTag stringTag) {
            try {
                return Integer.parseInt(stringTag.data);
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        return 0;
    }
}
