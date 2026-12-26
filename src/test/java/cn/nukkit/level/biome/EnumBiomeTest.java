package cn.nukkit.level.biome;

import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.entity.EntityClimateVariant;
import cn.nukkit.level.biome.impl.caves.*;
import cn.nukkit.level.biome.impl.cherry.CherryGroveBiome;
import cn.nukkit.level.biome.impl.extremehills.ExtremeHillsBiome;
import cn.nukkit.level.biome.impl.extremehills.StonyPeaksBiome;
import cn.nukkit.level.biome.impl.forest.DappledForestBiome;
import cn.nukkit.level.biome.impl.roofedforest.PaleGardenBiome;
import cn.nukkit.level.biome.impl.swamp.MangroveSwampBiome;
import cn.nukkit.level.biome.type.CoveredBiome;
import cn.nukkit.level.generator.populator.impl.PopulatorLilyPad;
import cn.nukkit.level.generator.populator.impl.WaterIcePopulator;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.network.protocol.ProtocolInfo;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 187–196 新群系的注册、属性、资源映射与定义回退。
 * <p>
 * Registration, properties, resource maps and definition fallback of the 187-196 biomes.
 */
class EnumBiomeTest {

    private static final List<EnumBiome> NEW_BIOMES = List.of(
            EnumBiome.LUSH_CAVES, EnumBiome.DRIPSTONE_CAVES, EnumBiome.STONY_PEAKS,
            EnumBiome.DEEP_DARK, EnumBiome.MANGROVE_SWAMP, EnumBiome.CHERRY_GROVE,
            EnumBiome.PALE_GARDEN, EnumBiome.SULFUR_CAVES, EnumBiome.DAPPLED_FOREST,
            EnumBiome.ICE_CAVES
    );
    private static final List<String> NEW_IDENTIFIERS = List.of(
            "lush_caves", "dripstone_caves", "stony_peaks", "deep_dark", "mangrove_swamp",
            "cherry_grove", "pale_garden", "sulfur_caves", "dappled_forest", "ice_caves"
    );

    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    @Test
    void newBiomeConstantsUseUniqueIdsAndRegisterInOrder() {
        Set<Integer> ids = new HashSet<>();
        for (int i = 0; i < NEW_BIOMES.size(); i++) {
            EnumBiome biome = NEW_BIOMES.get(i);
            assertEquals(187 + i, biome.id);
            assertTrue(biome.id >= 0 && biome.id < Biome.MAX_BIOMES);
            assertTrue(ids.add(biome.id), "duplicate new biome id " + biome.id);
            assertSame(biome.biome, Biome.biomes[biome.id]);
            assertNotSame(EnumBiome.OCEAN.biome, Biome.getBiome(biome.id));
        }
        assertEquals(10, ids.size());
    }

    @Test
    void legacyDuplicateBambooAliasKeepsTheLastRegisteredBiome() {
        assertEquals(48, EnumBiome.JUNGLE_BAMBOO.id);
        assertEquals(48, EnumBiome.BAMBOO_JUNGLE.id);
        assertSame(EnumBiome.BAMBOO_JUNGLE.biome, Biome.biomes[48]);
    }

    @Test
    void newBiomesHaveExpectedTypesAndNames() {
        assertBiome(EnumBiome.LUSH_CAVES, LushCavesBiome.class, "Lush Caves");
        assertBiome(EnumBiome.DRIPSTONE_CAVES, DripstoneCavesBiome.class, "Dripstone Caves");
        assertBiome(EnumBiome.STONY_PEAKS, StonyPeaksBiome.class, "Stony Peaks");
        assertBiome(EnumBiome.DEEP_DARK, DeepDarkBiome.class, "Deep Dark");
        assertBiome(EnumBiome.MANGROVE_SWAMP, MangroveSwampBiome.class, "Mangrove Swamp");
        assertBiome(EnumBiome.CHERRY_GROVE, CherryGroveBiome.class, "Cherry Grove");
        assertBiome(EnumBiome.PALE_GARDEN, PaleGardenBiome.class, "Pale Garden");
        assertBiome(EnumBiome.SULFUR_CAVES, SulfurCavesBiome.class, "Sulfur Caves");
        assertBiome(EnumBiome.DAPPLED_FOREST, DappledForestBiome.class, "Dappled Forest");
        assertBiome(EnumBiome.ICE_CAVES, IceCavesBiome.class, "Ice Caves");
    }

    @Test
    void newBiomesExposeExpectedClimateHeightsAndCover() {
        Biome lush = EnumBiome.LUSH_CAVES.biome;
        assertShape(lush, 0.1F, 0.2F);
        assertClimate(lush, false, false);
        assertFalse(lush instanceof CoveredBiome);

        Biome dripstone = EnumBiome.DRIPSTONE_CAVES.biome;
        assertShape(dripstone, 0.1F, 0.2F);
        assertClimate(dripstone, false, false);
        assertFalse(dripstone instanceof CoveredBiome);

        Biome stony = EnumBiome.STONY_PEAKS.biome;
        assertInstanceOf(ExtremeHillsBiome.class, stony);
        assertShape(stony, 1.5F, 0.5F);
        assertClimate(stony, true, false);

        Biome deepDark = EnumBiome.DEEP_DARK.biome;
        assertShape(deepDark, 0.1F, 0.2F);
        assertClimate(deepDark, true, false);
        assertFalse(deepDark instanceof CoveredBiome);

        MangroveSwampBiome mangrove = (MangroveSwampBiome) EnumBiome.MANGROVE_SWAMP.biome;
        assertShape(mangrove, -0.2F, 0.1F);
        assertClimate(mangrove, true, false);
        assertEquals(BlockID.MUD << Block.DATA_BITS, mangrove.getSurfaceId(1, 64, 1));
        assertEquals(BlockID.MUD << Block.DATA_BITS, mangrove.getGroundId(1, 64, 1));
        assertTrue(mangrove.getPopulators().stream().anyMatch(PopulatorLilyPad.class::isInstance));

        Biome cherry = EnumBiome.CHERRY_GROVE.biome;
        assertShape(cherry, 1.0F, 0.3F);
        assertClimate(cherry, true, false);

        Biome pale = EnumBiome.PALE_GARDEN.biome;
        assertShape(pale, 0.1F, 0.2F);
        assertClimate(pale, true, false);

        Biome sulfur = EnumBiome.SULFUR_CAVES.biome;
        assertShape(sulfur, 0.1F, 0.2F);
        assertClimate(sulfur, true, false);
        assertFalse(sulfur instanceof CoveredBiome);

        DappledForestBiome dappled = (DappledForestBiome) EnumBiome.DAPPLED_FOREST.biome;
        assertShape(dappled, 0.1F, 0.2F);
        assertClimate(dappled, true, false);
        assertEquals(BlockID.GRASS << Block.DATA_BITS, dappled.getSurfaceId(1, 64, 1));
        assertEquals(BlockID.DIRT << Block.DATA_BITS, dappled.getGroundId(1, 64, 1));

        Biome ice = EnumBiome.ICE_CAVES.biome;
        assertShape(ice, 0.1F, 0.2F);
        assertClimate(ice, false, true);
        assertFalse(ice instanceof CoveredBiome);
        assertTrue(ice.getPopulators().stream().anyMatch(WaterIcePopulator.class::isInstance));
    }

    @Test
    void stonyPeaksSurfaceProducesDeterministicCalciteAndStonePatches() {
        StonyPeaksBiome biome = (StonyPeaksBiome) EnumBiome.STONY_PEAKS.biome;
        int calcite = BlockID.CALCITE << Block.DATA_BITS;
        int stone = BlockID.STONE << Block.DATA_BITS;
        boolean sawCalcite = false;
        boolean sawStone = false;
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                int surface = biome.getSurfaceId(x, 64, z);
                assertEquals(surface, biome.getSurfaceId(x, 64, z));
                assertTrue(surface == calcite || surface == stone);
                sawCalcite |= surface == calcite;
                sawStone |= surface == stone;
                assertEquals(stone, biome.getGroundId(x, 64, z));
            }
        }
        assertTrue(sawCalcite, "noise grid must include calcite patches");
        assertTrue(sawStone, "noise grid must include stone outside calcite patches");
    }

    @Test
    void bothIdMapsMatchThe2259DefinitionsAndNewIds() throws Exception {
        Set<String> expected = readJson("biome/stripped_biome_definitions_2259.json").keySet().stream()
                .map(key -> key.startsWith("minecraft:") ? key.substring("minecraft:".length()) : key)
                .collect(Collectors.toSet());
        assertEquals(90, expected.size());
        assertIdMap("biome_id_map.json", expected);
        assertIdMap("biome_id_map_netease.json", expected);
    }

    @Test
    void unknownPaletteIdsDoNotWrapToRegisteredBiomes() {
        for (int id : new int[]{-1, Biome.MAX_BIOMES + EnumBiome.ICE_CAVES.id}) {
            assertSame(EnumBiome.OCEAN.biome, EnumBiome.getBiome(id));
            assertEquals(EnumBiome.OCEAN.id, Biome.getBiomeIdOrCorrect(id));
        }
    }

    @Test
    void definitionsKeepTheLegacyFieldNamesAndNetworkFloatEncoding() {
        assertEquals(0.8f, Biome.getBiomeDefinitions("plains").getFloat("temperature"));
        assertEquals(0.9f, Biome.getBiomeDefinitions(187).getFloat("temperature"));
        assertEquals(-0.2f, Biome.getBiomeDefinitions(191).getFloat("depth"));
        assertEquals(0.3f, Biome.getBiomeDefinitions(192).getFloat("temperature"));
        assertEquals(0.7f, Biome.getBiomeDefinitions(193).getFloat("temperature"));
        for (int id = 194; id <= 196; id++) {
            CompoundTag definition = Biome.getBiomeDefinitions(id);
            assertEquals(Biome.getBiomeNameFromId(ProtocolInfo.CURRENT_PROTOCOL, id), definition.getName());
            assertEquals(0.2f, definition.getFloat("height"));
        }
    }

    @Test
    void definitionsFallbackCovers194To196AndPreservesUnknownContract() {
        CompoundTag sulfur = Biome.getBiomeDefinitions(194);
        assertNotNull(sulfur);
        assertTrue(sulfur.getBoolean("rain"));
        assertTrue(hasTag(sulfur, "caves"));
        assertFalse(hasTag(sulfur, "spawns_cold_variant_farm_animals"));
        assertHasScalar(sulfur, "temperature");
        assertHasScalar(sulfur, "downfall");
        assertHasScalar(sulfur, "depth");
        assertHasScalar(sulfur, "scale");

        CompoundTag dappled = Biome.getBiomeDefinitions(195);
        assertNotNull(dappled);
        assertTrue(dappled.getBoolean("rain"));
        assertTrue(hasTag(dappled, "spawns_cold_variant_farm_animals"));

        CompoundTag ice = Biome.getBiomeDefinitions(196);
        assertNotNull(ice);
        assertFalse(ice.getBoolean("rain"));
        assertTrue(hasTag(ice, "spawns_cold_variant_farm_animals"));

        for (CompoundTag unknown : List.of(Biome.getBiomeDefinitions(999),
                Biome.getBiomeDefinitions("no_such_biome"),
                Biome.getBiomeDefinitions((String) null))) {
            assertNotNull(unknown);
            assertTrue(unknown.isEmpty());
        }
    }

    @Test
    void climateVariantUsesFallbackDefinitions() {
        EntityClimateVariant climate = new EntityClimateVariant() {
        };
        assertEquals(EntityClimateVariant.Variant.TEMPERATE, climate.getBiomeVariant(194));
        assertEquals(EntityClimateVariant.Variant.COLD, climate.getBiomeVariant(195));
        assertEquals(EntityClimateVariant.Variant.COLD, climate.getBiomeVariant(196));
    }

    private static void assertBiome(EnumBiome entry, Class<? extends Biome> type, String name) {
        assertInstanceOf(type, entry.biome);
        assertEquals(name, entry.biome.getName());
        assertSame(entry.biome, Biome.getBiome(entry.id));
        assertSame(entry.biome, Biome.getBiome(name));
        assertSame(entry.biome, Biome.getBiome(name.toLowerCase(java.util.Locale.ROOT).replace(' ', '_')));
    }

    private static void assertShape(Biome biome, float baseHeight, float variation) {
        assertEquals(baseHeight, biome.getBaseHeight(), 0.0001F);
        assertEquals(variation, biome.getHeightVariation(), 0.0001F);
    }

    private static void assertClimate(Biome biome, boolean canRain, boolean freezing) {
        assertEquals(canRain, biome.canRain());
        assertEquals(freezing, biome.isFreezing());
    }

    private static void assertIdMap(String resourceName, Set<String> expected) throws Exception {
        JsonObject map = readJson(resourceName);
        assertEquals(90, map.size(), resourceName);
        Set<Integer> ids = new HashSet<>();
        for (String name : map.keySet()) {
            assertTrue(ids.add(map.get(name).getAsInt()), resourceName + " duplicate id for " + name);
        }
        assertEquals(expected, map.keySet());
        for (int i = 0; i < NEW_BIOMES.size(); i++) {
            EnumBiome biome = NEW_BIOMES.get(i);
            String expectedIdentifier = NEW_IDENTIFIERS.get(i);
            assertEquals(expectedIdentifier,
                    Biome.getBiomeNameFromId(ProtocolInfo.CURRENT_PROTOCOL, biome.id));
            assertEquals(187 + i, map.get(expectedIdentifier).getAsInt(),
                    resourceName + " " + expectedIdentifier);
        }
    }

    private static boolean hasTag(CompoundTag definitions, String tag) {
        return definitions.getList("tags", StringTag.class).getAll().stream()
                .anyMatch(entry -> tag.equals(entry.data));
    }

    private static void assertHasScalar(CompoundTag definitions, String field) {
        assertTrue(definitions.contains(field), "missing scalar " + field);
    }

    private static JsonObject readJson(String resourceName) throws Exception {
        try (InputStream stream = EnumBiomeTest.class.getClassLoader().getResourceAsStream(resourceName)) {
            assertNotNull(stream, resourceName);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
