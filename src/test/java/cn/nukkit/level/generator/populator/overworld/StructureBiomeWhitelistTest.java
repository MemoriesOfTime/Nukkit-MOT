package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.MockServer;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.PopChunkManager;
import cn.nukkit.math.NukkitRandom;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * 结构群系白名单必须覆盖本轮新增 187–196 群系对应的原版结构标签。
 * <p>
 * Structure biome whitelists must cover the new 187-196 biomes required by the vanilla structure tags.
 */
class StructureBiomeWhitelistTest {

    private static final List<EnumBiome> ALL_NEW = List.of(
            EnumBiome.LUSH_CAVES, EnumBiome.DRIPSTONE_CAVES, EnumBiome.STONY_PEAKS,
            EnumBiome.DEEP_DARK, EnumBiome.MANGROVE_SWAMP, EnumBiome.CHERRY_GROVE,
            EnumBiome.PALE_GARDEN, EnumBiome.SULFUR_CAVES, EnumBiome.DAPPLED_FOREST,
            EnumBiome.ICE_CAVES
    );

    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    @Test
    void strongholdCoversAllNewOverworldBiomes() {
        for (EnumBiome biome : ALL_NEW) {
            assertTrue(PopulatorStronghold.VALID_BIOMES[biome.id], biome + " stronghold");
        }
        for (EnumBiome biome : List.of(EnumBiome.JAGGED_PEAKS, EnumBiome.FROZEN_PEAKS,
                EnumBiome.SNOWY_SLOPES, EnumBiome.GROVE, EnumBiome.MEADOW)) {
            assertTrue(PopulatorStronghold.VALID_BIOMES[biome.id], biome + " stronghold");
        }
    }

    @Test
    void strongholdsIgnoreOutOfRangePaletteIds() {
        PopChunkManager manager = new PopChunkManager(42L, DimensionEnum.OVERWORLD::getDimensionData);
        LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(0, 0);
        chunk.setBiomeId(7, 255, 7, -1);
        var stronghold = new PopulatorStronghold();
        assertDoesNotThrow(() -> stronghold.populate(manager, 0, 0, NukkitRandom.seeded(42L), chunk));
    }

    @Test
    void mineshaftCoversNewBiomesExceptDeepDark() {
        assertFalse(PopulatorMineshaft.VALID_BIOMES[EnumBiome.DEEP_DARK.id],
                "deep dark is excluded from the vanilla mineshaft tag");
        for (EnumBiome biome : ALL_NEW) {
            if (biome == EnumBiome.DEEP_DARK) {
                continue;
            }
            assertTrue(PopulatorMineshaft.VALID_BIOMES[biome.id], biome + " mineshaft");
        }
        for (EnumBiome biome : List.of(EnumBiome.JAGGED_PEAKS, EnumBiome.FROZEN_PEAKS,
                EnumBiome.SNOWY_SLOPES, EnumBiome.GROVE, EnumBiome.MEADOW)) {
            assertTrue(PopulatorMineshaft.VALID_BIOMES[biome.id], biome + " mineshaft");
        }
    }

    @Test
    void mineshaftUsesTheRelocatedRoomHeightForItsBiomeGate() {
        PopChunkManager manager = new PopChunkManager(42L, DimensionEnum.OVERWORLD::getDimensionData);
        LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(0, 0);
        manager.setChunk(0, 0, chunk);
        chunk.setBiome(7, 7, EnumBiome.PLAINS.biome);
        var start = new PopulatorMineshaft.MineshaftStart(manager, 0, 0);
        start.generatePieces(manager, 0, 0);
        assertTrue(start.canGenerateIn(chunk));
        int floor = start.getPieces().get(0).getBoundingBox().y0;
        chunk.setBiome(7, floor, 7, EnumBiome.DEEP_DARK.biome);
        assertFalse(start.canGenerateIn(chunk));
        chunk.setBiome(7, floor, 7, EnumBiome.DRIPSTONE_CAVES.biome);
        assertTrue(start.canGenerateIn(chunk));
        chunk.setBiomeId(7, floor, 7, 256 + EnumBiome.DRIPSTONE_CAVES.id);
        assertFalse(start.canGenerateIn(chunk));
    }

    @Test
    void jungleTemplesSkipTheSparseTransitionAndBedrockBambooJungles() {
        var temple = new PopulatorJungleTemple();
        var random = mock(NukkitRandom.class);
        var chunk = LevelDBChunk.getEmptyChunk(0, 0);
        chunk.setBiome(7, 7, EnumBiome.JUNGLE.biome);
        assertTrue(temple.canGenerate(0, 0, random, chunk));
        for (var biome : List.of(EnumBiome.JUNGLE_EDGE, EnumBiome.JUNGLE_EDGE_M, EnumBiome.BAMBOO_JUNGLE)) {
            chunk.setBiome(7, 7, biome.biome);
            assertFalse(temple.canGenerate(0, 0, random, chunk), biome.name());
        }
    }

    @Test
    void villagesReachMeadowsAndSunflowerPlainsButNotNearbyPeaks() {
        for (var biome : List.of(EnumBiome.MEADOW, EnumBiome.SUNFLOWER_PLAINS, EnumBiome.COLD_TAIGA)) {
            assertTrue(PopulatorVillage.isValidBiome(biome.id), biome.name());
        }
        for (var biome : List.of(EnumBiome.CHERRY_GROVE, EnumBiome.GROVE, EnumBiome.JAGGED_PEAKS)) {
            assertFalse(PopulatorVillage.isValidBiome(biome.id), biome.name());
        }
    }

    @Test
    void pillagerOutpostCoversMountainAndGroveBiomes() {
        for (EnumBiome biome : List.of(EnumBiome.JAGGED_PEAKS, EnumBiome.FROZEN_PEAKS,
                EnumBiome.SNOWY_SLOPES, EnumBiome.GROVE, EnumBiome.MEADOW,
                EnumBiome.STONY_PEAKS, EnumBiome.CHERRY_GROVE, EnumBiome.SUNFLOWER_PLAINS,
                EnumBiome.COLD_TAIGA, EnumBiome.TAIGA_HILLS, EnumBiome.COLD_TAIGA_HILLS)) {
            assertTrue(PopulatorPillagerOutpost.isValidBiome(biome.id), biome + " outpost");
        }
        for (EnumBiome biome : List.of(EnumBiome.DEEP_DARK, EnumBiome.LUSH_CAVES,
                EnumBiome.DRIPSTONE_CAVES, EnumBiome.OCEAN, EnumBiome.JUNGLE)) {
            assertFalse(PopulatorPillagerOutpost.isValidBiome(biome.id), biome + " outpost");
        }
    }
}
