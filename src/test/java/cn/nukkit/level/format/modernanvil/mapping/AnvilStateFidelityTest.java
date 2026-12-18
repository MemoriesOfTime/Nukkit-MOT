package cn.nukkit.level.format.modernanvil.mapping;

import cn.nukkit.nbt.tag.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Bedrock 26.4 states that Java stores under a different key, value set or tag type.
 * <p>
 * Bedrock 26.4 中 Java 用不同键、取值集合或 tag 类型保存的状态。
 */
class AnvilStateFidelityTest {

    @Test
    void scaffoldingMapsStabilityAndBottom() {
        JeBlockState state = JePropertyMapping.toJavaState("minecraft:scaffolding",
                new CompoundTag().putInt("stability", 3).putByte("bottom", 1));
        assertEquals("minecraft:scaffolding", state.getName());
        assertEquals("3", state.getProperty("distance"));
        assertEquals("true", state.getProperty("bottom"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:scaffolding",
                Map.of("distance", "3", "bottom", "true", "waterlogged", "false"), back);
        assertEquals(3, back.getInt("stability"), "stability is an int tag in the Bedrock palette");
        assertEquals(1, back.getByte("bottom"));
        assertEquals(0, back.getByte("stability_check"));
    }

    @Test
    void suspiciousBlocksMapBrushedProgressToDusted() {
        for (String block : new String[]{"minecraft:suspicious_sand", "minecraft:suspicious_gravel"}) {
            JeBlockState state = JePropertyMapping.toJavaState(block,
                    new CompoundTag().putInt("brushed_progress", 2));
            assertEquals("2", state.getProperty("dusted"), block);

            CompoundTag back = new CompoundTag();
            JePropertyMapping.toBedrock(block, Map.of("dusted", "2"), back);
            assertEquals(2, back.getInt("brushed_progress"), block);
        }
    }

    @Test
    void mangrovePropaguleMapsStageToAgeAndHanging() {
        JeBlockState state = JePropertyMapping.toJavaState("minecraft:mangrove_propagule",
                new CompoundTag().putInt("propagule_stage", 3).putByte("hanging", 1));
        assertEquals("3", state.getProperty("age"));
        assertEquals("true", state.getProperty("hanging"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:mangrove_propagule",
                Map.of("age", "3", "hanging", "true"), back);
        assertEquals(3, back.getInt("propagule_stage"));
        assertEquals(1, back.getByte("hanging"));
    }

    @Test
    void bubbleColumnAndPaleHangingMossFlags() {
        assertEquals("true", JePropertyMapping.toJavaState("minecraft:bubble_column",
                new CompoundTag().putByte("drag_down", 1)).getProperty("drag"));
        assertEquals("false", JePropertyMapping.toJavaState("minecraft:pale_hanging_moss",
                new CompoundTag().putByte("tip", 0)).getProperty("tip"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:bubble_column", Map.of("drag", "true"), back);
        assertEquals(1, back.getByte("drag_down"));
    }

    @Test
    void structureBlockModeMapsEditorStatesToData() {
        for (String[] pair : new String[][]{
                {"save", "save"}, {"load", "load"}, {"corner", "corner"}, {"data", "data"},
                {"invalid", "data"}, {"export", "data"}}) {
            JeBlockState state = JePropertyMapping.toJavaState("minecraft:structure_block",
                    new CompoundTag().putString("structure_block_type", pair[0]));
            assertEquals(pair[1], state.getProperty("mode"), pair[0]);
        }

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:structure_block", Map.of("mode", "corner"), back);
        assertEquals("corner", back.getString("structure_block_type"));
    }

    @Test
    void trialSpawnerAndVaultStatesUseIntsAndStrings() {
        JeBlockState spawner = JePropertyMapping.toJavaState("minecraft:trial_spawner",
                new CompoundTag().putInt("trial_spawner_state", 5).putByte("ominous", 1));
        assertEquals("cooldown", spawner.getProperty("trial_spawner_state"));
        assertEquals("true", spawner.getProperty("ominous"));

        CompoundTag spawnerBack = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:trial_spawner",
                Map.of("trial_spawner_state", "cooldown", "ominous", "true"), spawnerBack);
        assertEquals(5, spawnerBack.getInt("trial_spawner_state"));
        assertEquals(1, spawnerBack.getByte("ominous"));

        JeBlockState vault = JePropertyMapping.toJavaState("minecraft:vault",
                new CompoundTag().putString("vault_state", "unlocking")
                        .putString("minecraft:cardinal_direction", "east").putByte("ominous", 1));
        assertEquals("unlocking", vault.getProperty("vault_state"));
        assertEquals("east", vault.getProperty("facing"));
        assertEquals("true", vault.getProperty("ominous"));

        CompoundTag vaultBack = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:vault",
                Map.of("vault_state", "unlocking", "facing", "east", "ominous", "true"), vaultBack);
        assertEquals("unlocking", vaultBack.getString("vault_state"));
        assertEquals(1, vaultBack.getByte("ominous"));
    }

    @Test
    void crafterOrientationKeepsItsStringName() {
        JeBlockState crafter = JePropertyMapping.toJavaState("minecraft:crafter",
                new CompoundTag().putString("orientation", "north_up").putByte("crafting", 1));
        assertEquals("north_up", crafter.getProperty("orientation"));
        assertEquals("true", crafter.getProperty("crafting"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:crafter",
                Map.of("orientation", "north_up", "crafting", "true"), back);
        assertEquals("north_up", back.getString("orientation"));
        assertEquals(1, back.getByte("crafting"));
    }

    @Test
    void shelfSideChainUsesTheOrdinalTable() {
        JeBlockState shelf = JePropertyMapping.toJavaState("minecraft:oak_shelf",
                new CompoundTag().putInt("powered_shelf_type", 2).putByte("powered_bit", 1)
                        .putString("minecraft:cardinal_direction", "east"));
        assertEquals("center", shelf.getProperty("side_chain"));
        assertEquals("true", shelf.getProperty("powered"));
        assertEquals("east", shelf.getProperty("facing"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:oak_shelf", Map.of("side_chain", "center"), back);
        assertEquals(2, back.getInt("powered_shelf_type"));
    }

    @Test
    void chiseledBookshelfSlotsUseAIntBitmask() {
        JeBlockState shelf = JePropertyMapping.toJavaState("minecraft:chiseled_bookshelf",
                new CompoundTag().putInt("books_stored", 0b100101).putInt("direction", 2));
        assertEquals("north", shelf.getProperty("facing"));
        assertEquals("true", shelf.getProperty("slot_0_occupied"));
        assertEquals("false", shelf.getProperty("slot_1_occupied"));
        assertEquals("true", shelf.getProperty("slot_2_occupied"));
        assertEquals("false", shelf.getProperty("slot_3_occupied"));
        assertEquals("false", shelf.getProperty("slot_4_occupied"));
        assertEquals("true", shelf.getProperty("slot_5_occupied"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:chiseled_bookshelf",
                Map.of("facing", "north",
                        "slot_0_occupied", "true", "slot_1_occupied", "false",
                        "slot_2_occupied", "true", "slot_3_occupied", "false",
                        "slot_4_occupied", "false", "slot_5_occupied", "true"), back);
        assertEquals(0b100101, back.getInt("books_stored"));
        assertEquals(2, back.getInt("direction"), "north is index 2 in south/west/north/east");
    }

    @Test
    void groundCoverAmountsAndBerryGrowthUseTheirJavaNames() {
        JeBlockState litter = JePropertyMapping.toJavaState("minecraft:leaf_litter",
                new CompoundTag().putInt("growth", 3));
        assertEquals("4", litter.getProperty("segment_amount"));

        JeBlockState petals = JePropertyMapping.toJavaState("minecraft:pink_petals",
                new CompoundTag().putInt("growth", 2));
        assertEquals("3", petals.getProperty("flower_amount"));

        JeBlockState wildflowers = JePropertyMapping.toJavaState("minecraft:wildflowers",
                new CompoundTag().putInt("growth", 5));
        assertEquals("4", wildflowers.getProperty("flower_amount"));

        JeBlockState berries = JePropertyMapping.toJavaState("minecraft:sweet_berry_bush",
                new CompoundTag().putInt("growth", 5));
        assertEquals("3", berries.getProperty("age"));

        CompoundTag litterBack = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:leaf_litter", Map.of("segment_amount", "4"), litterBack);
        assertEquals(3, litterBack.getInt("growth"));

        CompoundTag petalsBack = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:pink_petals", Map.of("flower_amount", "3"), petalsBack);
        assertEquals(2, petalsBack.getInt("growth"));

        CompoundTag berriesBack = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:sweet_berry_bush", Map.of("age", "3"), berriesBack);
        assertEquals(3, berriesBack.getInt("growth"));
    }

    @Test
    void quartzAndPurpurHorizontalAxesBecomePillars() {
        JeBlockState quartz = JePropertyMapping.toJavaState("minecraft:quartz_block",
                new CompoundTag().putString("pillar_axis", "x"));
        assertEquals("minecraft:quartz_pillar", quartz.getName());
        assertEquals("x", quartz.getProperty("axis"));

        JeBlockState quartzFlat = JePropertyMapping.toJavaState("minecraft:quartz_block",
                new CompoundTag().putString("pillar_axis", "y"));
        assertEquals("minecraft:quartz_block", quartzFlat.getName());
        assertNull(quartzFlat.getProperty("axis"));

        JeBlockState purpur = JePropertyMapping.toJavaState("minecraft:purpur_block",
                new CompoundTag().putString("pillar_axis", "z"));
        assertEquals("minecraft:purpur_pillar", purpur.getName());
        assertEquals("z", purpur.getProperty("axis"));
    }
}
