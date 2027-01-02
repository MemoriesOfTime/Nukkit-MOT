package cn.nukkit.level.format.leveldb;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.level.format.generic.serializer.NetworkChunkSerializer;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.Flat;
import cn.nukkit.level.generator.PopChunkManager;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import com.google.gson.JsonParser;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FlatWorldLayersTest {
    @TempDir
    Path dir;
    private LevelDBProvider provider;

    @BeforeAll
    static void initServer() {
        MockServer.init();
        Server.getInstance().levelDbCache = 8;
        Server.getInstance().useNativeLevelDB = false;
    }

    @AfterEach
    void close() {
        if (provider != null) {
            provider.close();
        }
    }

    private CompoundTag create(Map<String, String> options) throws Exception {
        LevelDBProvider.generate(dir.toString(), "flat", 1L, Flat.class, options);
        Level level = mock(Level.class);
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        provider = new LevelDBProvider(level, dir.toString());
        return provider.getLevelData();
    }

    private LevelDBChunk generate(int spawnY) {
        Flat flat = new Flat(provider.getGeneratorOptions());
        PopChunkManager manager = new PopChunkManager(1L, provider.getLevel()::getDimensionData);
        int x = provider.getSpawn().getFloorX() >> 4;
        int z = provider.getSpawn().getFloorZ() >> 4;
        LevelDBChunk chunk = provider.getEmptyChunk(x, z);
        manager.setChunk(x, z, chunk);
        flat.init(manager, new NukkitRandom(1L));
        flat.generateChunk(x, z);
        assertTrue(chunk.isGenerated());
        assertEquals(spawnY, flat.getSpawn().getFloorY());
        return chunk;
    }

    private void reload() {
        Level level = provider.getLevel();
        provider.saveLevelData();
        provider.close();
        provider = new LevelDBProvider(level, dir.toString());
    }

    @Test
    void newMotWorldEncodesTheGapBelowZero() throws Exception {
        create(Map.of());
        CompoundTag saved = LevelDBProvider.readLevelData(dir);
        assertEquals(2, saved.getInt("Generator"));
        assertEquals("flat", provider.getGenerator());
        var layers = JsonParser.parseString(saved.getString("FlatWorldLayers")).getAsJsonObject()
                .getAsJsonArray("block_layers");
        assertEquals("minecraft:air", layers.get(0).getAsJsonObject().get("block_name").getAsString());
        assertEquals(64, layers.get(0).getAsJsonObject().get("count").getAsInt());
        LevelDBChunk chunk = generate(4);
        assertEquals(Block.AIR, chunk.getBlockId(0, -1, 0));
        assertEquals(Block.BEDROCK, chunk.getBlockId(0, 0, 0));
        assertEquals(Block.GRASS, chunk.getBlockId(15, 3, 15));
    }

    @Test
    void defaultMotPresetKeepsItsOriginWhenTheDimensionFloorChanges() throws Exception {
        create(Map.of());
        assertEquals("2;7,2x3,2;1;", LevelDBProvider.readLevelData(dir).getString("generatorOptions"));
        assertEquals(Block.BEDROCK, generate(4).getBlockId(0, 0, 0));
        when(provider.getLevel().getDimensionData()).thenReturn(new DimensionData(Level.DIMENSION_OVERWORLD, -128, 319));
        reload();
        LevelDBChunk chunk = generate(4);
        assertEquals(Block.AIR, chunk.getBlockId(0, -64, 0));
        assertEquals(Block.BEDROCK, chunk.getBlockId(0, 0, 0));
        assertEquals(Block.GRASS, chunk.getBlockId(0, 3, 0));
    }

    @Test
    void vanillaWorldUsesNumericGeneratorAndOldGrassName() throws Exception {
        CompoundTag data = create(Map.of());
        data.remove("generatorName").remove("generatorOptions").putInt("Generator", 2)
                .putString("FlatWorldLayers", LevelDBConstants.DEFAULT_FLAT_WORLD_LAYERS + "\n");
        reload();
        assertEquals("flat", provider.getGenerator());
        LevelDBChunk chunk = generate(-60);
        assertEquals(Block.BEDROCK, chunk.getBlockId(15, -64, 15));
        assertEquals(Block.DIRT, chunk.getBlockId(0, -63, 0));
        assertEquals(Block.DIRT, chunk.getBlockId(0, -62, 0));
        assertEquals(Block.GRASS, chunk.getBlockId(0, -61, 0));
        assertEquals(Block.AIR, chunk.getBlockId(0, -60, 0));

        provider.getLevelData().putInt("Generator", 1);
        assertNotEquals("flat", provider.getGenerator());
        assertFalse(provider.getGeneratorOptions().containsKey("FlatWorldLayers"));
    }

    @Test
    void explicitVanillaLayersAreNotAnOldMotPlaceholder() throws Exception {
        create(Map.of("FlatWorldLayers", LevelDBConstants.DEFAULT_FLAT_WORLD_LAYERS));
        reload();
        assertEquals("flat", provider.getGenerator());
        assertEquals(-60, provider.getSpawn().getFloorY());
        assertEquals(Block.BEDROCK, generate(-60).getBlockId(0, -64, 0));
    }

    @Test
    void vanillaAutomaticSpawnUsesTheLayersBeforeChunksLoad() throws Exception {
        create(Map.of("FlatWorldLayers", LevelDBConstants.DEFAULT_FLAT_WORLD_LAYERS))
                .putInt("SpawnX", 277).putInt("SpawnY", Short.MAX_VALUE).putInt("SpawnZ", -178);
        reload();
        assertEquals(new Vector3(277, -60, -178), provider.getSpawn());
        reload();
        assertEquals(Short.MAX_VALUE, provider.getLevelData().getInt("SpawnY"));
        provider.setSpawn(new Vector3(277, 0, -178));
        reload();
        assertEquals(0, provider.getSpawn().getFloorY());
    }

    @Test
    void negativeSpawnAndEditedTerrainSurviveLevelDbReload() throws Exception {
        create(Map.of("FlatWorldLayers", LevelDBConstants.DEFAULT_FLAT_WORLD_LAYERS));
        LevelDBChunk chunk = generate(-60);
        chunk.setBlock(1, -61, 1, Block.GOLD_BLOCK);
        chunk.setPopulated();
        provider.saveChunkSync(8, 8, chunk);
        provider.setSpawn(new Vector3(-0.5, -59.49, -16.5));
        reload();

        assertEquals(new Vector3(-1, -60, -17), provider.getSpawn());
        var restored = provider.getChunk(8, 8, false);
        assertNotNull(restored);
        assertTrue(restored.isGenerated());
        assertEquals(Block.GOLD_BLOCK, restored.getBlockId(1, -61, 1));
        assertEquals(Block.GRASS, restored.getBlockId(15, -61, 15));
        assertEquals(Block.GRASS, generate(-60).getBlockId(0, -61, 0));
    }

    @Test
    void legacyClientsReceiveFlatBiomesBeforeAndAfterReload() throws Exception {
        create(Map.of("preset", "2;7,2x3,2;2;"));
        LevelDBChunk chunk = generate(4);
        chunk.setBiomeId(3, 5, 12);
        chunk.setPopulated();
        assertLegacyBiomes(chunk);
        provider.saveChunkSync(8, 8, chunk);
        reload();
        assertLegacyBiomes((LevelDBChunk) provider.getChunk(8, 8, false));
    }

    private void assertLegacyBiomes(LevelDBChunk chunk) {
        assertTrue(chunk.has3dBiomes());
        byte[] expected = new byte[257];
        Arrays.fill(expected, 0, 256, (byte) 2);
        expected[5 * 16 + 3] = 12;
        var versions = new ObjectOpenHashSet<>(List.of(GameVersion.V1_16_100, GameVersion.V1_17_40));
        NetworkChunkSerializer.serialize(versions, chunk, result -> {
            assertEquals(1, result.getSubchunks());
            byte[] column = result.getStream().getBuffer();
            // 末尾是 256 个群系字节和空边界方块列表。
            // The column ends with 256 biome bytes and an empty border block list.
            assertArrayEquals(expected, Arrays.copyOfRange(column, column.length - 257, column.length));
        }, false, provider.getLevel().getDimensionData());
    }

    @Test
    void theVoidWithoutBlockLayersKeepsStoredSpawnAndGeneratesAir() throws Exception {
        String layers = """
                {"biome_id":1,"encoding_version":6,"preset_id":"TheVoid","world_version":"version.post_1_18"}
                """;
        create(Map.of("FlatWorldLayers", LevelDBConstants.DEFAULT_FLAT_WORLD_LAYERS))
                .putString("FlatWorldLayers", layers)
                .putInt("SpawnX", -10).putInt("SpawnY", 65).putInt("SpawnZ", -13);
        reload();

        assertEquals(new Vector3(-10, 65, -13), provider.getSpawn());
        assertEquals(layers, provider.getLevelData().getString("FlatWorldLayers"));
        LevelDBChunk chunk = generate(-64);
        assertEquals(1, chunk.getBiomeId(0, 0));
        for (int y = -64; y <= 319; y++) {
            assertEquals(Block.AIR, chunk.getBlockId(0, y, 0));
        }
    }

    @Test
    void waterWorldSpawnsAtTheSurfaceInsteadOfTheSeabed() throws Exception {
        String layers = """
                {"biome_id":0,"encoding_version":6,"preset_id":"WaterWorld","world_version":"version.post_1_18",
                "block_layers":[{"block_name":"minecraft:bedrock","count":1},
                {"block_name":"minecraft:deepslate","count":64},{"block_name":"minecraft:stone","count":5},
                {"block_name":"minecraft:dirt","count":5},{"block_name":"minecraft:gravel","count":5},
                {"block_name":"minecraft:water","count":90}]}
                """;
        create(Map.of("FlatWorldLayers", layers));
        reload();
        assertEquals(layers, provider.getLevelData().getString("FlatWorldLayers"));
        LevelDBChunk chunk = generate(106);
        assertEquals(Block.GRAVEL, chunk.getBlockId(0, 15, 0));
        assertEquals(Block.STILL_WATER, chunk.getBlockId(0, 105, 0));
        assertEquals(Block.AIR, chunk.getBlockId(0, 106, 0));
        assertEquals(106, safeSpawnY(chunk));
    }

    private int safeSpawnY(LevelDBChunk chunk) {
        Level level = provider.getLevel();
        when(level.getGenerator()).thenReturn(new Flat(provider.getGeneratorOptions()));
        when(level.getMinBlockY()).thenReturn(-64);
        when(level.getMaxBlockY()).thenReturn(319);
        when(level.getChunk(8, 8, false)).thenReturn(chunk);
        when(level.getSpawnLocation()).thenReturn(Position.fromObject(provider.getSpawn(), level));
        when(level.isFullBlock(any())).thenCallRealMethod();
        when(level.getSafeSpawn(any())).thenCallRealMethod();
        when(level.getSafeSpawn()).thenCallRealMethod();
        return level.getSafeSpawn().getFloorY();
    }

    @Test
    void newFlatWorldSpawnsAboveStoneAndKeepsCustomSpawnOnReload() throws Exception {
        create(Map.of("preset", """
                {"world_version":"version.post_1_18","encoding_version":6,"block_layers":[
                {"block_name":"minecraft:air","count":64},{"block_name":"minecraft:stone","count":128}]}
                """));
        LevelDBChunk chunk = generate(128);
        int y = safeSpawnY(chunk);
        assertEquals(128, y);
        assertEquals(Block.STONE, chunk.getBlockId(0, y - 1, 0));
        assertEquals(Block.AIR, chunk.getBlockId(0, y, 0));
        assertEquals(Block.AIR, chunk.getBlockId(0, y + 1, 0));

        Vector3 custom = new Vector3(16, 150, 32);
        provider.setSpawn(custom);
        reload();
        assertEquals(custom, provider.getSpawn());
    }

    @Test
    void upgradedWorldCountsAirOnceAndUsesConfiguredBiome() throws Exception {
        String layers = """
                {"biome_id":2,"encoding_version":6,"world_version":"version.pre_1_18","block_layers":[
                {"block_name":"minecraft:air","count":64},{"block_name":"minecraft:sandstone","count":2},
                {"block_name":"minecraft:grass_block","count":1}]}
                """;
        CompoundTag data = create(Map.of("FlatWorldLayers", layers));
        data.putInt("WorldVersion", 0);
        reload();
        assertEquals(0, provider.getLevelData().getInt("WorldVersion"));
        assertEquals(layers, provider.getLevelData().getString("FlatWorldLayers"));
        LevelDBChunk chunk = generate(3);
        assertEquals(Block.AIR, chunk.getBlockId(0, -64, 0));
        assertEquals(Block.SANDSTONE, chunk.getBlockId(0, 0, 0));
        assertEquals(Block.SANDSTONE, chunk.getBlockId(0, 1, 0));
        assertEquals(Block.GRASS, chunk.getBlockId(0, 2, 0));
        assertEquals(2, chunk.getBiomeId(15, -64, 15));
    }

    @Test
    void invalidStoredLayersFailWhenOpeningTheWorld() throws Exception {
        CompoundTag data = create(Map.of("FlatWorldLayers", LevelDBConstants.DEFAULT_FLAT_WORLD_LAYERS));
        data.putString("FlatWorldLayers", """
                {"block_layers":[{"block_name":"minecraft:missing_block","count":1}]}
                """);
        Level level = provider.getLevel();
        provider.saveLevelData();
        provider.close();
        provider = null;
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> provider = new LevelDBProvider(level, dir.toString()));
        assertTrue(error.getMessage().contains("minecraft:missing_block"));
    }

    @ParameterizedTest
    @ValueSource(ints = {-128, 0})
    void upgradedPaddingKeepsItsOriginalHeightAcrossDimensionChanges(int minY) throws Exception {
        create(Map.of("FlatWorldLayers", """
                {"encoding_version":6,"world_version":"version.pre_1_18","block_layers":[
                {"block_name":"minecraft:air","count":64},{"block_name":"minecraft:bedrock","count":1}]}
                """));
        when(provider.getLevel().getDimensionData()).thenReturn(new DimensionData(Level.DIMENSION_OVERWORLD, minY, 319));
        reload();
        assertEquals(Block.BEDROCK, generate(1).getBlockId(0, 0, 0));
    }

    @Test
    void pre118WithoutAirBufferStartsAtZero() throws Exception {
        create(Map.of("FlatWorldLayers", """
                {"encoding_version":6,"world_version":"version.pre_1_18","block_layers":[
                {"block_name":"minecraft:bedrock","count":1},{"block_name":"minecraft:dirt","count":3}]}
                """));
        reload();
        LevelDBChunk chunk = generate(4);
        assertEquals(Block.AIR, chunk.getBlockId(0, -64, 0));
        assertEquals(Block.BEDROCK, chunk.getBlockId(0, 0, 0));
        assertEquals(Block.DIRT, chunk.getBlockId(0, 3, 0));
    }

    @Test
    void oldEncodingSupportsNumericIdsAndLegacyNames() throws Exception {
        create(Map.of("FlatWorldLayers", """
                {"encoding_version":4,"block_layers":[{"block_id":7,"count":1},
                {"block_id":35,"block_data":14,"count":1},
                {"block_name":"minecraft:wool","block_data":5,"count":1}]}
                """));
        LevelDBChunk chunk = generate(3);
        assertEquals(Block.BEDROCK, chunk.getBlockId(0, 0, 0));
        assertEquals(Block.WOOL, chunk.getBlockId(0, 1, 0));
        assertEquals(14, chunk.getBlockData(0, 1, 0));
        assertEquals(Block.WOOL, chunk.getBlockId(0, 2, 0));
        assertEquals(5, chunk.getBlockData(0, 2, 0));
    }

    @Test
    void legacyBlockNamesKeepBlockIdsAndData() throws Exception {
        create(Map.of("FlatWorldLayers", """
                {"encoding_version":5,"block_layers":[
                {"block_name":"minecraft:double_stone_slab","count":1},
                {"block_name":"minecraft:stone_slab","block_data":3,"count":1},
                {"block_name":"minecraft:wood","block_data":2,"count":1},
                {"block_name":"minecraft:light_block","block_data":12,"count":1}]}
                """));
        reload();
        LevelDBChunk chunk = generate(4);
        assertEquals(Block.DOUBLE_STONE_SLAB, chunk.getBlockId(0, 0, 0));
        assertEquals(Block.STONE_SLAB, chunk.getBlockId(0, 1, 0));
        assertEquals(3, chunk.getBlockData(0, 1, 0));
        assertEquals(Block.WOOD_BARK, chunk.getBlockId(0, 2, 0));
        assertEquals(2, chunk.getBlockData(0, 2, 0));
        assertEquals(Block.LIGHT_BLOCK, chunk.getBlockId(0, 3, 0));
        assertEquals(12, chunk.getBlockData(0, 3, 0));
    }

    @Test
    void renamedSlabsKeepSingleAndDoubleBlocksDistinct() throws Exception {
        create(Map.of("FlatWorldLayers", """
                {"encoding_version":6,"block_layers":[
                {"block_name":"minecraft:stone_block_slab","count":1},
                {"block_name":"minecraft:double_stone_block_slab","count":1}]}
                """));
        LevelDBChunk chunk = generate(-62);
        assertEquals(Block.STONE_SLAB, chunk.getBlockId(0, -64, 0));
        assertEquals(Block.DOUBLE_STONE_SLAB, chunk.getBlockId(0, -63, 0));
    }

    @ParameterizedTest
    @ValueSource(ints = {63, 64, 65})
    void legacyAirLayersCountFromZero(int air) throws Exception {
        create(Map.of("FlatWorldLayers", """
                {"encoding_version":4,"block_layers":[
                {"block_id":0,"count":%d},{"block_id":7,"count":1}]}
                """.formatted(air)));
        reload();
        assertEquals(air + 1, provider.getSpawn().getFloorY());
        LevelDBChunk chunk = generate(air + 1);
        assertEquals(Block.AIR, chunk.getBlockId(0, 0, 0));
        assertEquals(Block.BEDROCK, chunk.getBlockId(0, air, 0));
    }

    @Test
    void unversionedNumericLayerKeepsTheLegacyOrigin() throws Exception {
        create(Map.of("FlatWorldLayers", """
                {"block_layers":[{"block_id":7,"count":1}]}
                """));
        assertEquals(Block.BEDROCK, generate(1).getBlockId(0, 0, 0));
    }

    @Test
    void invalidNumericIdsAndDataCannotOverflowIntoAnotherBlock() throws Exception {
        CompoundTag data = create(Map.of()).remove("generatorOptions");
        int overflowingId = (1 << (Integer.SIZE - Block.DATA_BITS)) + Block.BEDROCK;
        for (String entry : new String[]{"\"block_id\":" + overflowingId, "\"block_id\":7,\"block_data\":" + Block.DATA_SIZE,
                "\"block_name\":\"minecraft:snow_layer\",\"block_data\":-1"}) {
            data.putString("FlatWorldLayers", "{\"encoding_version\":4,\"block_layers\":[{" + entry + ",\"count\":1}]}");
            assertThrows(IllegalArgumentException.class, () -> generate(1), entry);
        }
    }

    @Test
    void numericBarkLogsKeepAllSixWoodTypes() throws Exception {
        create(Map.of("FlatWorldLayers", """
                {"encoding_version":4,"block_layers":[
                {"block_id":17,"block_data":12,"count":1},{"block_id":17,"block_data":13,"count":1},
                {"block_id":17,"block_data":14,"count":1},{"block_id":17,"block_data":15,"count":1},
                {"block_id":162,"block_data":12,"count":1},{"block_id":162,"block_data":13,"count":1}]}
                """));
        assertBarkLayers(generate(6));
    }

    @Test
    void barkLogPresetSurvivesJsonOnlyReload() throws Exception {
        CompoundTag data = create(Map.of("preset", "2;17:12,17:13,17:14,17:15,162:12,162:13;1;"));
        assertBarkLayers(generate(6));
        data.remove("generatorOptions");
        reload();
        assertBarkLayers(generate(6));
    }

    private static void assertBarkLayers(LevelDBChunk chunk) {
        for (int y = 0; y < 6; y++) {
            assertEquals(Block.WOOD_BARK, chunk.getBlockId(0, y, 0));
            assertEquals(y, chunk.getBlockData(0, y, 0));
        }
    }

    @Test
    void lightBlockAliasKeepsBrightnessOnJsonOnlyReload() throws Exception {
        CompoundTag data = create(Map.of("preset", "2;7,208:6;1;"));
        LevelDBChunk original = generate(2);
        assertEquals(Block.LIGHT_BLOCK, original.getBlockId(0, 1, 0));
        assertEquals(14, original.getBlockData(0, 1, 0));
        data.remove("generatorOptions");
        reload();
        LevelDBChunk restored = generate(2);
        assertEquals(Block.LIGHT_BLOCK, restored.getBlockId(0, 1, 0));
        assertEquals(14, restored.getBlockData(0, 1, 0));
    }

    @Test
    void snowThicknessSurvivesJsonOnlyReload() throws Exception {
        CompoundTag data = create(Map.of("preset", "2;7,78:7;1;"));
        var snow = JsonParser.parseString(data.getString("FlatWorldLayers")).getAsJsonObject()
                .getAsJsonArray("block_layers").get(2).getAsJsonObject();
        assertEquals("minecraft:snow_layer", snow.get("block_name").getAsString());
        assertTrue(snow.has("block_data"));
        assertEquals(7, snow.get("block_data").getAsInt());
        data.remove("generatorOptions");
        reload();
        LevelDBChunk chunk = generate(2);
        assertEquals(Block.SNOW_LAYER, chunk.getBlockId(0, 1, 0));
        assertEquals(7, chunk.getBlockData(0, 1, 0));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void oldMotPresetKeepsOriginalRepeatSyntaxAndHeightCap(int generator) throws Exception {
        CompoundTag data = create(Map.of());
        data.putInt("Generator", generator).putString("FlatWorldLayers", LevelDBConstants.DEFAULT_FLAT_WORLD_LAYERS)
                .putString("generatorOptions", "2;7,2x12,2x3:1,2;1;");
        reload();
        assertEquals(Block.GRASS, generate(2).getBlockId(0, 1, 0));
        provider.getLevelData().putString("generatorOptions", "2;7,256x1;1;");
        LevelDBChunk chunk = generate(255);
        assertEquals(Block.STONE, chunk.getBlockId(0, 254, 0));
        assertEquals(Block.AIR, chunk.getBlockId(0, 255, 0));
    }

    @Test
    void newMotPresetSupportsExtendedRepeatsAndHeight() throws Exception {
        create(Map.of("preset", "2;7,256x1,2x12,2x35:14;1;"));
        reload();
        assertEquals(261, provider.getSpawn().getFloorY());
        LevelDBChunk chunk = generate(261);
        assertEquals(Block.STONE, chunk.getBlockId(0, 256, 0));
        assertEquals(Block.SAND, chunk.getBlockId(0, 257, 0));
        assertEquals(Block.WOOL, chunk.getBlockId(0, 260, 0));
        assertEquals(14, chunk.getBlockData(0, 260, 0));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void legacyMotPlaceholderAndLegacyPresetKeepTheirElevation(int generator) throws Exception {
        CompoundTag data = create(Map.of()).putString("generatorOptions", "");
        data.putString("generatorName", "flat").putInt("Generator", generator)
                .putString("FlatWorldLayers", LevelDBConstants.DEFAULT_FLAT_WORLD_LAYERS);
        reload();
        assertEquals(Block.BEDROCK, generate(4).getBlockId(0, 0, 0));
        provider.getLevelData().putString("generatorOptions", "2;7,2x3,35:14;2;");
        LevelDBChunk chunk = generate(4);
        assertEquals(Block.WOOL, chunk.getBlockId(0, 3, 0));
        assertEquals(14, chunk.getBlockData(0, 3, 0));
        assertEquals(2, chunk.getBiomeId(0, 0));
    }

    @Test
    void legacyPresetAlsoWritesBedrockBlockNames() throws Exception {
        CompoundTag data = create(Map.of("preset", "2;7,2x3,35:14;2;"));
        var json = JsonParser.parseString(data.getString("FlatWorldLayers")).getAsJsonObject();
        assertEquals(2, json.get("biome_id").getAsInt());
        assertEquals("minecraft:red_wool", json.getAsJsonArray("block_layers")
                .get(3).getAsJsonObject().get("block_name").getAsString());
        reload();
        assertEquals(14, generate(4).getBlockData(0, 3, 0));
    }

    @Test
    void pre118NullAndMissingLayersStayAtZeroAfterSave() throws Exception {
        CompoundTag data = create(Map.of());
        data.remove("generatorName").remove("generatorOptions").putString("FlatWorldLayers", "null\n");
        assertEquals(Block.BEDROCK, generate(4).getBlockId(0, 0, 0));
        data.remove("FlatWorldLayers");
        reload();
        assertEquals(Block.BEDROCK, generate(4).getBlockId(0, 0, 0));
    }

    @Test
    void unknownBlocksAreReportedInsteadOfShiftingHigherLayers() throws Exception {
        create(Map.of()).remove("generatorOptions").putString("FlatWorldLayers", """
                {"block_layers":[{"block_name":"minecraft:missing_block","count":3}]}
                """);
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> generate(3));
        assertTrue(error.getMessage().contains("minecraft:missing_block"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{", "{}", "{block_layers:[]}",
            "{\"preset_id\":\"WaterWorld\"}", "{\"preset_id\":\"TheVoid\",\"block_layers\":null}",
            "{\"block_layers\":[{\"block_name\":\"minecraft:missing_block\",\"count\":3}]}"})
    void invalidLayersFailBeforeCreatingWorldFiles(String json) {
        for (String key : new String[]{"preset", "FlatWorldLayers"}) {
            assertThrows(IllegalArgumentException.class, () ->
                    LevelDBProvider.generate(dir.toString(), "flat", 1L, Flat.class, Map.of(key, json)));
            assertFalse(Files.exists(dir.resolve("level.dat")));
            assertFalse(Files.exists(dir.resolve("db")));
        }
    }

    @Test
    void presetOptionsAcceptRepeatedSpacesAndRejectMissingValues() throws Exception {
        create(Map.of("preset", "2;7,2x3,2;1;village( size=1  distance=2 )"));
        Flat flat = new Flat(provider.getGeneratorOptions());
        assertEquals(4, flat.getSpawn().getFloorY());
        assertEquals(Map.of("size", 1f, "distance", 2f), flat.getSettings().get("village"));
        assertThrows(IllegalArgumentException.class, () -> Flat.toFlatWorldLayers("2;7;1;village(size=)"));
        assertThrows(IllegalArgumentException.class, () -> Flat.toFlatWorldLayers("2;7;1;village(size)"));
    }

    @Test
    void decorationPopulatesStoneOnceEvenAfterReinitialization() throws Exception {
        create(Map.of("preset", "2;7,128x1;1;decoration"));
        reload();
        Flat flat = new Flat(provider.getGeneratorOptions());
        int first = populateAndCountCoal(flat);
        assertTrue(first > 0);
        assertEquals(first, populateAndCountCoal(flat));
    }

    @Test
    void stoneStaysUndecoratedWithoutTheOption() throws Exception {
        create(Map.of("preset", "2;7,128x1;1;"));
        assertEquals(0, populateAndCountCoal(new Flat(provider.getGeneratorOptions())));
    }

    private int populateAndCountCoal(Flat flat) {
        // Population may run on a different worker than terrain generation.
        LevelDBChunk chunk = generate(129);
        PopChunkManager manager = new PopChunkManager(1L, provider.getLevel()::getDimensionData);
        manager.setChunk(8, 8, chunk);
        flat.init(manager, new NukkitRandom(1L));
        flat.populateChunk(8, 8);
        int count = 0;
        for (int column = 0; column < 256; column++) {
            for (int y = 1; y <= 128; y++) {
                if (chunk.getBlockId(column & 15, y, column >> 4) == Block.COAL_ORE) {
                    count++;
                }
            }
        }
        return count;
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "256", "1.75", "4294967297"})
    void invalidBiomesFailBeforeWorldCreation(String biome) {
        String json = """
                {"biome_id":%s,"block_layers":[{"block_name":"minecraft:bedrock","count":1}]}
                """.formatted(biome);
        assertThrows(IllegalArgumentException.class, () -> create(Map.of("FlatWorldLayers", json)));
        assertThrows(IllegalArgumentException.class, () -> create(Map.of("preset", "2;7;" + biome + ";")));
        assertFalse(Files.exists(dir.resolve("level.dat")));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 255})
    void biomeLimitsSurviveJsonReload(int biome) throws Exception {
        create(Map.of("preset", "2;7;" + biome + ";")).remove("generatorOptions");
        reload();
        assertEquals(biome, generate(1).getBiomeId(0, 0));
    }

    @Test
    void tallPresetStopsAtTheDimensionCeiling() throws Exception {
        create(Map.of("preset", """
                {"biome_id":1,"block_layers":[{"block_name":"minecraft:bedrock","count":1},
                {"block_name":"minecraft:stone","count":2147483647}]}
                """));
        LevelDBChunk chunk = generate(320);
        assertEquals(Block.BEDROCK, chunk.getBlockId(0, -64, 0));
        assertEquals(Block.STONE, chunk.getBlockId(15, 319, 15));
        assertEquals(320, safeSpawnY(chunk));
        assertEquals(320, provider.getLevel().getSafeSpawn(new Vector3(128, 70, 128)).getFloorY());
    }
}
