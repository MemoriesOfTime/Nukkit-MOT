package cn.nukkit.level.format.modernanvil.mapping;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Bedrock ↔ Java biome names and the 1.13–1.17 numeric ids.
 * <p>
 * Bedrock 与 Java 的群系名映射，以及 1.13–1.17 的数字群系 id。
 */
class JeBiomeMappingTest {

    @Test
    void taigaVariantsFollowTheJavaRenames() {
        // Java renamed giant_tree_taiga to pine and giant_spruce_taiga to spruce.
        assertEquals("old_growth_pine_taiga", JeBiomeMapping.toJava("mega_taiga"));
        assertEquals("old_growth_pine_taiga", JeBiomeMapping.toJava("mega_taiga_hills"));
        assertEquals("old_growth_spruce_taiga", JeBiomeMapping.toJava("redwood_taiga_mutated"));
        assertEquals("old_growth_spruce_taiga", JeBiomeMapping.toJava("redwood_taiga_hills_mutated"));
        assertEquals("mega_taiga", JeBiomeMapping.toBedrock("old_growth_pine_taiga"));
        assertEquals("redwood_taiga_mutated", JeBiomeMapping.toBedrock("old_growth_spruce_taiga"));
    }

    @Test
    void birchSavannaAndMesaVariantsMatchTheJavaRenames() {
        assertEquals("old_growth_birch_forest", JeBiomeMapping.toJava("birch_forest_mutated"));
        assertEquals("old_growth_birch_forest", JeBiomeMapping.toJava("birch_forest_hills_mutated"));
        assertEquals("windswept_savanna", JeBiomeMapping.toJava("savanna_plateau_mutated"));
        assertEquals("windswept_gravelly_hills", JeBiomeMapping.toJava("extreme_hills_plus_trees_mutated"));
        assertEquals("badlands", JeBiomeMapping.toJava("mesa_plateau"));
        assertEquals("badlands", JeBiomeMapping.toJava("mesa_plateau_mutated"));
        assertEquals("wooded_badlands", JeBiomeMapping.toJava("mesa_plateau_stone_mutated"));
        assertEquals("mesa_plateau_stone", JeBiomeMapping.toBedrock("wooded_badlands"));
    }

    @Test
    void modernBiomesMapBothWaysAndResolveToNukkitIds() {
        String[] names = {
                "lush_caves", "dripstone_caves", "stony_peaks", "deep_dark", "mangrove_swamp",
                "cherry_grove", "pale_garden", "sulfur_caves", "dappled_forest", "ice_caves"
        };
        for (int i = 0; i < names.length; i++) {
            String name = names[i];
            assertEquals(name, JeBiomeMapping.toJava(name));
            assertEquals(name, JeBiomeMapping.toBedrock(name));
            assertEquals(187 + i, JeBiomeMapping.toNukkitId(name));
        }
        assertEquals(-1, JeBiomeMapping.toNukkitId("unknown_biome"));
    }

    @Test
    void legacyNumericIdsUseTheBedrockRegistry() {
        // Java and Bedrock agree up to 39, then diverge (End/oceans/caves).
        assertEquals(1, JeBiomeMapping.fromLegacyId(1));
        assertEquals(46, JeBiomeMapping.fromLegacyId(10)); // Java frozen_ocean -> Bedrock 46
        assertEquals(9, JeBiomeMapping.fromLegacyId(40)); // Java small_end_islands -> the_end
        assertEquals(40, JeBiomeMapping.fromLegacyId(44)); // Java warm_ocean -> Bedrock 40
        assertEquals(41, JeBiomeMapping.fromLegacyId(47)); // Java deep_warm_ocean
        assertEquals(178, JeBiomeMapping.fromLegacyId(170)); // Java soul_sand_valley
        assertEquals(188, JeBiomeMapping.fromLegacyId(174)); // Java dripstone_caves
        assertEquals(1, JeBiomeMapping.fromLegacyId(127)); // the_void has no Bedrock biome
        assertEquals(-1, JeBiomeMapping.fromLegacyId(255));
    }
}
