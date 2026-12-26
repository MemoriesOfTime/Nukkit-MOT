package cn.nukkit.level.format.modernanvil.mapping;

import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.StringTag;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Representative Java/Bedrock property translations: wall torches, string axes and redstone states,
 * comparator/repeater, cauldrons, campfire, candles, legacy renames and crop ages.
 * <p>
 * 代表性的 Java/Bedrock 属性转换：墙火把、字符串轴向与红石连接、比较器/中继器、炼药锅、营火、
 * 蜡烛、旧版改名和作物年龄。
 */
class AnvilBlockMappingRegressionTest {

    @Test
    void wallTorchDirectionUsesTheBedrockStringState() {
        // Bedrock stores the face the torch is attached to; Java stores where it points.
        CompoundTag stringState = new CompoundTag().putString("torch_facing_direction", "east");
        assertEquals("west", JePropertyMapping.toJava("minecraft:torch", stringState).get("facing"));

        // Older worlds stored the direction as an ordinal: 1=east, 2=west, 3=south, 4=north.
        CompoundTag ordinalState = new CompoundTag().putByte("torch_facing_direction", 1);
        assertEquals("west", JePropertyMapping.toJava("minecraft:torch", ordinalState).get("facing"));

        JeBlockState wall = JePropertyMapping.toJavaState("minecraft:torch",
                new CompoundTag().putString("torch_facing_direction", "north"));
        assertEquals("minecraft:wall_torch", wall.getName());
        assertEquals("south", wall.getProperty("facing"));

        JeBlockState floor = JePropertyMapping.toJavaState("minecraft:torch",
                new CompoundTag().putString("torch_facing_direction", "unknown"));
        assertEquals("minecraft:torch", floor.getName());
        assertNull(floor.getProperty("facing"));

        assertEquals("minecraft:torch",
                JePropertyMapping.toBedrockName("minecraft:wall_torch", Map.of()));
        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:wall_torch", Map.of("facing", "west"), back);
        assertEquals("east", back.getString("torch_facing_direction"));
    }

    @Test
    void pillarAxisIsReadAndWrittenAsAString() {
        CompoundTag axis = new CompoundTag().putString("pillar_axis", "x");
        assertEquals("x", JePropertyMapping.toJava("minecraft:oak_log", axis).get("axis"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:oak_log", Map.of("axis", "z"), back);
        assertTrue(back.get("pillar_axis") instanceof StringTag,
                "1.21+ Bedrock stores pillar_axis as a string, not an ordinal");
        assertEquals("z", back.getString("pillar_axis"));
    }

    @Test
    void redstoneWireConnectionsKeepTheirStringValues() {
        CompoundTag states = new CompoundTag()
                .putString("redstone_east", "side")
                .putString("redstone_north", "up")
                .putString("redstone_south", "none")
                .putString("redstone_west", "side");
        Map<String, String> java = JePropertyMapping.toJava("minecraft:redstone_wire", states);
        assertEquals("side", java.get("east"));
        assertEquals("up", java.get("north"));
        assertEquals("none", java.get("south"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:redstone_wire",
                Map.of("east", "side", "north", "up", "south", "none", "west", "side"), back);
        assertEquals("side", back.getString("redstone_east"));
        assertEquals("up", back.getString("redstone_north"));
        assertEquals("none", back.getString("redstone_south"));
    }

    @Test
    void comparatorMapsPowerAndMode() {
        CompoundTag states = new CompoundTag()
                .putByte("output_subtract_bit", 1)
                .putByte("output_lit_bit", 1)
                .putString("minecraft:cardinal_direction", "north");
        JeBlockState comparator = JePropertyMapping.toJavaState("minecraft:powered_comparator", states);

        assertEquals("minecraft:comparator", comparator.getName());
        assertEquals("subtract", comparator.getProperty("mode"));
        assertEquals("true", comparator.getProperty("powered"));
        assertEquals("north", comparator.getProperty("facing"));

        assertEquals("minecraft:powered_comparator",
                JePropertyMapping.toBedrockName("minecraft:comparator", Map.of("powered", "true")));
        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:comparator",
                Map.of("mode", "subtract", "powered", "true", "facing", "north"), back);
        assertEquals(1, back.getByte("output_subtract_bit"));
        assertEquals(1, back.getByte("output_lit_bit"));
    }

    @Test
    void repeaterMapsPowerAndDelay() {
        JeBlockState repeater = JePropertyMapping.toJavaState("minecraft:unpowered_repeater",
                new CompoundTag().putByte("repeater_delay", 2));

        assertEquals("minecraft:repeater", repeater.getName());
        assertEquals("false", repeater.getProperty("powered"));
        assertEquals("3", repeater.getProperty("delay"), "Bedrock stores delay 1..4, Java 0..3");

        assertEquals("minecraft:powered_repeater",
                JePropertyMapping.toBedrockName("minecraft:repeater", Map.of("powered", "true")));
        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:repeater", Map.of("delay", "3", "powered", "false"), back);
        assertEquals(2, back.getByte("repeater_delay"));

        // 1.21+ palettes use the namespaced cardinal direction; the older ordinal key is a fallback.
        // 1.21+ 调色板使用命名空间的方向键，旧的序数键只作回退。
        CompoundTag cardinal = null;
        for (CompoundTag variant : JePropertyMapping.toBedrockVariants("minecraft:repeater",
                Map.of("delay", "3", "facing", "north"))) {
            if ("north".equals(variant.getString("minecraft:cardinal_direction"))) {
                cardinal = variant;
                break;
            }
        }
        assertNotNull(cardinal, "repeater must offer a cardinal_direction variant");
        assertEquals(2, cardinal.getByte("repeater_delay"));
    }

    @Test
    void cauldronLiquidAndFillLevelBecomeTheJavaVariant() {
        JeBlockState water = JePropertyMapping.toJavaState("minecraft:cauldron",
                new CompoundTag().putString("cauldron_liquid", "water").putInt("fill_level", 5));
        assertEquals("minecraft:water_cauldron", water.getName());
        assertEquals("3", water.getProperty("level"), "Java water cauldrons clamp to level 3");
        assertNull(water.getProperty("fill_level"), "fill_level must not leak as a generic property");

        JeBlockState empty = JePropertyMapping.toJavaState("minecraft:cauldron",
                new CompoundTag().putString("cauldron_liquid", "water").putInt("fill_level", 0));
        assertEquals("minecraft:cauldron", empty.getName());
        assertNull(empty.getProperty("level"));

        JeBlockState lava = JePropertyMapping.toJavaState("minecraft:cauldron",
                new CompoundTag().putString("cauldron_liquid", "lava").putInt("fill_level", 6));
        assertEquals("minecraft:lava_cauldron", lava.getName());
        assertNull(lava.getProperty("level"), "Java lava cauldrons have no level property");

        JeBlockState snow = JePropertyMapping.toJavaState("minecraft:cauldron",
                new CompoundTag().putString("cauldron_liquid", "powder_snow").putInt("fill_level", 2));
        assertEquals("minecraft:powder_snow_cauldron", snow.getName());
        assertEquals("2", snow.getProperty("level"));

        assertEquals("minecraft:cauldron",
                JePropertyMapping.toBedrockName("minecraft:water_cauldron", Map.of()));
        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:water_cauldron", Map.of("level", "2"), back);
        assertEquals("water", back.getString("cauldron_liquid"));
        assertEquals(2, back.getInt("fill_level"));
    }

    @Test
    void campfireExtinguishedBitBecomesLit() {
        JeBlockState campfire = JePropertyMapping.toJavaState("minecraft:campfire",
                new CompoundTag().putByte("extinguished", 1)
                        .putString("minecraft:cardinal_direction", "north"));
        assertEquals("minecraft:campfire", campfire.getName());
        assertEquals("false", campfire.getProperty("lit"));
        assertEquals("north", campfire.getProperty("facing"));

        JeBlockState soul = JePropertyMapping.toJavaState("minecraft:soul_campfire",
                new CompoundTag().putByte("extinguished", 0));
        assertEquals("minecraft:soul_campfire", soul.getName());
        assertEquals("true", soul.getProperty("lit"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:campfire", Map.of("lit", "false"), back);
        assertEquals(1, back.getByte("extinguished"));
        assertFalse(back.getTags().containsKey("lit"), "campfire keeps lit in extinguished, not a lit bit");
    }

    @Test
    void candleCountIsOneBasedInBedrock() {
        JeBlockState candle = JePropertyMapping.toJavaState("minecraft:candle",
                new CompoundTag().putByte("candles", 2).putByte("lit", 1));
        assertEquals("minecraft:candle", candle.getName());
        assertEquals("3", candle.getProperty("candles"));
        assertEquals("true", candle.getProperty("lit"));

        JeBlockState blue = JePropertyMapping.toJavaState("minecraft:blue_candle",
                new CompoundTag().putByte("candles", 0));
        assertEquals("minecraft:blue_candle", blue.getName());
        assertEquals("1", blue.getProperty("candles"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:candle", Map.of("candles", "4", "lit", "true"), back);
        assertEquals(3, back.getInt("candles"));
        assertEquals(1, back.getByte("lit"));
    }

    @Test
    void bedrockOnlyBlocksDoNotLeakIntoJavaPalettes() {
        assertEquals("minecraft:barrier",
                JePropertyMapping.toJavaState("minecraft:border_block", new CompoundTag()).getName());
        assertEquals("minecraft:red_stained_glass_pane",
                JePropertyMapping.toJavaState("minecraft:hard_red_stained_glass_pane", new CompoundTag()).getName());
        assertEquals("minecraft:glass",
                JePropertyMapping.toJavaState("minecraft:hard_glass", new CompoundTag()).getName());
        assertEquals("minecraft:tnt",
                JePropertyMapping.toJavaState("minecraft:underwater_tnt", new CompoundTag()).getName());
        assertEquals("minecraft:torch",
                JePropertyMapping.toJavaState("minecraft:colored_torch_red", new CompoundTag()).getName());
        assertEquals("minecraft:bedrock",
                JePropertyMapping.toJavaState("minecraft:invisible_bedrock", new CompoundTag()).getName());
        assertEquals("minecraft:obsidian",
                JePropertyMapping.toJavaState("minecraft:glowingobsidian", new CompoundTag()).getName());

        // No Java block exists for these; they must become air instead of an invalid palette id.
        assertTrue(JePropertyMapping.toJavaState("minecraft:item_frame", new CompoundTag()).isAir());
        assertTrue(JePropertyMapping.toJavaState("minecraft:camera", new CompoundTag()).isAir());
        assertTrue(JePropertyMapping.toJavaState("minecraft:element_1", new CompoundTag()).isAir());
    }

    @Test
    void twentySixFourBlockNamesAreAccepted() {
        assertEquals("minecraft:iron_chain",
                JePropertyMapping.toJavaState("minecraft:iron_chain",
                        new CompoundTag().putString("axis", "y")).getName());
        assertEquals("minecraft:oak_stairs",
                JePropertyMapping.toJavaState("minecraft:oak_stairs", new CompoundTag()).getName());
    }

    @Test
    void legacySimpleRenamesRoundTrip() {
        assertEquals("minecraft:beetroots", JePropertyMapping.renameToJava("minecraft:beetroot"));
        assertEquals("minecraft:beetroot", JePropertyMapping.renameToBedrock("minecraft:beetroots"));
        assertEquals("minecraft:dead_bush", JePropertyMapping.renameToJava("minecraft:deadbush"));
        assertEquals("minecraft:deadbush", JePropertyMapping.renameToBedrock("minecraft:dead_bush"));
        assertEquals("minecraft:rooted_dirt", JePropertyMapping.renameToJava("minecraft:dirt_with_roots"));
        assertEquals("minecraft:cobweb", JePropertyMapping.renameToJava("minecraft:web"));

        JeBlockState beetroots = JePropertyMapping.toJavaState("minecraft:beetroot",
                new CompoundTag().putByte("growth", 4));
        assertEquals("minecraft:beetroots", beetroots.getName());
        assertEquals("2", beetroots.getProperty("age"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:beetroots", Map.of("age", "2"), back);
        assertEquals(4, back.getByte("growth"));
    }

    @Test
    void doorDirectionUsesTheDoorSpecificOrder() {
        // Bedrock door direction is east, south, west, north; beds and gates are south, west, north, east.
        JeBlockState legacy = JePropertyMapping.toJavaState("minecraft:wooden_door",
                new CompoundTag().putInt("direction", 1).putByte("upper_block_bit", 0)
                        .putByte("door_hinge_bit", 0).putByte("open_bit", 0));
        assertEquals("minecraft:oak_door", legacy.getName());
        assertEquals("south", legacy.getProperty("facing"));

        // 1.21.60+ cardinal names are rotated 90°: Bedrock "west" is Java south.
        JeBlockState cardinal = JePropertyMapping.toJavaState("minecraft:wooden_door",
                new CompoundTag().putString("minecraft:cardinal_direction", "west"));
        assertEquals("south", cardinal.getProperty("facing"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:oak_door", Map.of("facing", "north", "half", "lower",
                "hinge", "left", "open", "false", "powered", "false"), back);
        assertEquals(3, back.getInt("direction"));

        CompoundTag cardinalBack = null;
        for (CompoundTag variant : JePropertyMapping.toBedrockVariants("minecraft:oak_door",
                Map.of("facing", "north"))) {
            if (variant.containsString("minecraft:cardinal_direction")) {
                cardinalBack = variant;
                break;
            }
        }
        assertNotNull(cardinalBack, "door must offer a cardinal_direction variant");
        assertEquals("east", cardinalBack.getString("minecraft:cardinal_direction"));
    }

    @Test
    void leverFloorAndCeilingUseTheCorrectBedrockNames() {
        JeBlockState floor = JePropertyMapping.toJavaState("minecraft:lever",
                new CompoundTag().putString("lever_direction", "up_north_south").putByte("open_bit", 0));
        assertEquals("floor", floor.getProperty("face"));
        assertEquals("north", floor.getProperty("facing"));

        JeBlockState ceiling = JePropertyMapping.toJavaState("minecraft:lever",
                new CompoundTag().putString("lever_direction", "down_east_west").putByte("open_bit", 0));
        assertEquals("ceiling", ceiling.getProperty("face"));
        assertEquals("east", ceiling.getProperty("facing"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:lever",
                Map.of("face", "floor", "facing", "north", "powered", "false"), back);
        assertEquals("up_north_south", back.getString("lever_direction"));
    }

    @Test
    void buttonPressedBitIsWrittenAndRead() {
        CompoundTag states = new CompoundTag().putByte("button_pressed_bit", 1).putInt("facing_direction", 2);
        JeBlockState button = JePropertyMapping.toJavaState("minecraft:stone_button", states);
        assertEquals("true", button.getProperty("powered"));
        assertEquals("wall", button.getProperty("face"));
        assertEquals("north", button.getProperty("facing"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:stone_button",
                Map.of("powered", "true", "face", "wall", "facing", "north"), back);
        assertEquals(1, back.getByte("button_pressed_bit"));
        assertEquals(2, back.getInt("facing_direction"));
    }

    @Test
    void sculkSensorPhaseUsesJavaEnumNames() {
        JeBlockState active = JePropertyMapping.toJavaState("minecraft:sculk_sensor",
                new CompoundTag().putInt("sculk_sensor_phase", 1));
        assertEquals("active", active.getProperty("sculk_sensor_phase"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:sculk_sensor",
                Map.of("sculk_sensor_phase", "cooldown"), back);
        assertEquals(2, back.getInt("sculk_sensor_phase"));
    }

    @Test
    void pitcherAndTorchflowerKeepAllEightAges() {
        for (int growth = 0; growth <= 7; growth++) {
            JeBlockState pitcher = JePropertyMapping.toJavaState("minecraft:pitcher_crop",
                    new CompoundTag().putInt("growth", growth).putByte("upper_block_bit", 0));
            assertEquals(Integer.toString(growth), pitcher.getProperty("age"));

            CompoundTag back = new CompoundTag();
            JePropertyMapping.toBedrock("minecraft:pitcher_crop",
                    Map.of("age", Integer.toString(growth), "half", "lower"), back);
            assertEquals(growth, back.getInt("growth"));
        }
    }

    @Test
    void smallDripleafUpperHalfUsesUpperBlockBit() {
        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:small_dripleaf",
                Map.of("half", "upper", "facing", "north"), back);
        assertEquals(1, back.getByte("upper_block_bit"));
    }

    @Test
    void preOneSeventeenCauldronLevelUpgradesToAWaterCauldron() {
        // Before 1.17 the water level lived on the cauldron block; the modern block has no level, so
        // a present level identifies the old form and maps onto a water cauldron.
        // 1.17 以前水位存在 cauldron 方块上；现代方块没有 level，因此带 level 的旧状态应升级为含水炼药锅。
        CompoundTag bedrock = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:cauldron", Map.of("level", "2"), bedrock);
        assertEquals("water", bedrock.getString("cauldron_liquid"));
        assertEquals(2, bedrock.getInt("fill_level"));

        JeBlockState java = JePropertyMapping.toJavaState("minecraft:cauldron",
                new CompoundTag().putString("cauldron_liquid", "water").putInt("fill_level", 2));
        assertEquals("minecraft:water_cauldron", java.getName());
        assertEquals("2", java.getProperty("level"));
    }
}
