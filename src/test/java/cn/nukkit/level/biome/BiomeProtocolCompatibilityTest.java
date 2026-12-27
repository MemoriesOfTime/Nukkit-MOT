package cn.nukkit.level.biome;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.ChunkSection;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.serializer.NetworkChunkSerializer;
import cn.nukkit.level.format.leveldb.structure.ChunkState;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.util.BitArray;
import cn.nukkit.level.util.BitArrayVersion;
import cn.nukkit.level.util.PalettedBlockStorage;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.utils.BinaryStream;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 182–196 群系在不同协议下的纠正矩阵与区块序列化降级。
 * <p>
 * Protocol correction matrix and chunk serialization downgrade for the 182-196 biomes.
 */
class BiomeProtocolCompatibilityTest {

    private static final int OCEAN = EnumBiome.OCEAN.id;
    private static final DimensionData DIMENSION = DimensionEnum.OVERWORLD.getDimensionData();

    private LevelProvider provider;

    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    @BeforeEach
    void setUpProvider() {
        Level level = mock(Level.class);
        when(level.getDimensionData()).thenReturn(DIMENSION);
        this.provider = mock(LevelProvider.class);
        when(this.provider.getLevel()).thenReturn(level);
    }

    @Test
    void pluginsWithoutAProtocolKeepTheLatestBiomeMapping() {
        assertEquals(EnumBiome.LUSH_CAVES.id, Biome.getBiomeIdOrCorrect(null, EnumBiome.LUSH_CAVES.id));
        assertEquals(EnumBiome.ICE_CAVES.id, Biome.getBiomeIdOrCorrect(null, EnumBiome.ICE_CAVES.id));
        assertEquals(OCEAN, Biome.getBiomeIdOrCorrect(null, 999));
    }

    @Test
    void biomeCorrectionMatchesIntroductionVersions() {
        for (int id = 182; id <= 189; id++) {
            assertBiomeSupport(id, GameVersion.V1_17_40, GameVersion.V1_18_0);
        }
        for (int id = 190; id <= 191; id++) {
            assertBiomeSupport(id, GameVersion.V1_18_30, GameVersion.V1_19_0);
        }
        assertBiomeSupport(192, GameVersion.V1_19_80, GameVersion.V1_20_0);
        assertBiomeSupport(193, GameVersion.V1_21_40, GameVersion.V1_21_50);
        assertBiomeSupport(194, GameVersion.V1_26_10, GameVersion.V1_26_20);
        assertBiomeSupport(195, GameVersion.V1_26_30, GameVersion.V1_26_40);
        assertBiomeSupport(196, GameVersion.V1_26_60, GameVersion.V1_26_70);

        assertEquals(192, Biome.getBiomeIdOrCorrect(GameVersion.V1_21_50_NETEASE, 192));
        assertEquals(193, Biome.getBiomeIdOrCorrect(GameVersion.V1_21_50_NETEASE, 193));
        for (int id = 194; id <= 196; id++) {
            assertEquals(OCEAN, Biome.getBiomeIdOrCorrect(GameVersion.V1_21_130_NETEASE, id));
        }
        assertEquals(OCEAN, Biome.getBiomeIdOrCorrect(GameVersion.V1_26_70, 999));
    }

    private static void assertBiomeSupport(int id, GameVersion before, GameVersion introduced) {
        assertEquals(OCEAN, Biome.getBiomeIdOrCorrect(before, id), before + " id " + id);
        assertEquals(id, Biome.getBiomeIdOrCorrect(introduced, id), introduced + " id " + id);
        assertEquals(id, Biome.getBiomeIdOrCorrect(id), "latest protocol keeps " + id);
    }

    @Test
    void previewPullPayloadMatchesTheSharedReleaseChunkPalette() {
        var sharedVersions = Map.of(
                GameVersion.V1_19_0_29, GameVersion.V1_19_0,
                GameVersion.V1_19_0_31, GameVersion.V1_19_0,
                GameVersion.V1_20_0_23, GameVersion.V1_20_0,
                GameVersion.V1_21_50_26, GameVersion.V1_21_50,
                GameVersion.V1_26_20_26, GameVersion.V1_26_20);
        LevelDBChunk chunk = new LevelDBChunk(provider, 0, 0);
        for (int id = 190; id <= 196; id++) {
            chunk.setBiomeId(id - 190, 11, id);
        }
        for (var entry : sharedVersions.entrySet()) {
            byte[] cached = serialize(chunk, entry.getValue()).getBiomes();
            assertArrayEquals(Arrays.copyOf(cached, cached.length + 1),
                    NetworkChunkSerializer.serializePullPayload(chunk, entry.getKey(), 24), entry.getKey().name());
        }
    }

    @Test
    void threeDimensionalPaletteDowngradesUnsupportedNewBiomes() {
        PalettedBlockStorage section = PalettedBlockStorage.createWithDefaultState(192);
        section.setBlock(1, 0, 0, 196);
        PalettedBlockStorage[] storages = new PalettedBlockStorage[24];
        Arrays.fill(storages, section);
        LevelDBChunk chunk = new LevelDBChunk(this.provider, 0, 0, new ChunkSection[0],
                null, null, storages, null, null, ChunkState.GENERATED);

        byte[] oldBiomes = serialize(chunk, GameVersion.V1_21_70_24).getBiomes();
        assertNotNull(oldBiomes);
        assertEquals(192, readCell(oldBiomes, new BlockVector3(0, 0, 0)));
        assertEquals(0, readCell(oldBiomes, new BlockVector3(1, 0, 0)));

        byte[] newBiomes = serialize(chunk, GameVersion.V1_26_70).getBiomes();
        assertNotNull(newBiomes);
        assertEquals(192, readCell(newBiomes, new BlockVector3(0, 0, 0)));
        assertEquals(196, readCell(newBiomes, new BlockVector3(1, 0, 0)));
    }

    @Test
    void uniformGeneratedColumnsUseOneEntryPerSectionAndIsolateEdits() {
        LevelDBChunk chunk = new LevelDBChunk(provider, 0, 0);
        byte[] columns = new byte[256];
        Arrays.fill(columns, (byte) EnumBiome.PLAINS.id);
        chunk.initializeBiomeColumns(columns);
        byte[] expected = new byte[24 * 2];
        for (int i = 0; i < expected.length; i += 2) {
            expected[i] = 1;
            expected[i + 1] = (byte) (EnumBiome.PLAINS.id << 1);
        }
        assertArrayEquals(expected, serialize(chunk, GameVersion.V1_26_70).getBiomes());

        chunk.setBiomeId(2, -1, 11, EnumBiome.LUSH_CAVES.id);
        assertEquals(EnumBiome.LUSH_CAVES.id, chunk.getBiomeId(2, -1, 11));
        assertEquals(EnumBiome.PLAINS.id, chunk.getBiomeId(2, -17, 11));
        assertEquals(EnumBiome.PLAINS.id, chunk.getBiomeId(2, 15, 11));
    }

    @Test
    void partialAndSharedPluginPalettesRemainIndependentAcrossHeights() {
        var plains = PalettedBlockStorage.createWithDefaultState(BitArrayVersion.V0, EnumBiome.PLAINS.id);
        LevelDBChunk chunk = new LevelDBChunk(provider, 0, 0, new ChunkSection[0], new int[256], null,
                new PalettedBlockStorage[]{plains}, null, null, ChunkState.GENERATED);
        chunk.setBiomeId(3, 0, 7, EnumBiome.LUSH_CAVES.id);
        assertEquals(EnumBiome.LUSH_CAVES.id, chunk.getBiomeId(3, 0, 7));
        assertEquals(EnumBiome.PLAINS.id, chunk.getBiomeId(3, -64, 7));
        assertEquals(EnumBiome.PLAINS.id, chunk.getBiomeId(3, 16, 7));

        chunk.setBiomes3d(new PalettedBlockStorage[]{plains, null, plains});
        chunk.setBiomeId(3, -64, 7, EnumBiome.DEEP_DARK.id);
        assertEquals(EnumBiome.PLAINS.id, chunk.getBiomeId(3, -48, 7));
        assertEquals(EnumBiome.PLAINS.id, chunk.getBiomeId(3, -32, 7));
        assertEquals(EnumBiome.PLAINS.id, chunk.getBiomeId(3, 0, 7));
    }

    @Test
    void threeDimensionalPayloadStartsAtTheMinimumSectionAndPadsWithTheTop() {
        PalettedBlockStorage[] palettes = new PalettedBlockStorage[24];
        for (int i = 0; i < palettes.length; i++) {
            palettes[i] = PalettedBlockStorage.createWithDefaultState(BitArrayVersion.V0, i + 1);
        }
        LevelDBChunk chunk = new LevelDBChunk(provider, -5, 3, new ChunkSection[0],
                null, null, palettes, null, null, ChunkState.GENERATED);
        for (GameVersion version : List.of(GameVersion.V1_18_0, GameVersion.V1_18_30,
                GameVersion.V1_21_130_NETEASE, GameVersion.V1_26_70)) {
            int count = version == GameVersion.V1_18_0 ? 25 : 24;
            byte[] expected = new byte[2 * count];
            for (int i = 0; i < count; i++) {
                expected[2 * i] = 1;
                expected[2 * i + 1] = (byte) (Math.min(i + 1, 24) << 1);
            }
            assertArrayEquals(expected, serialize(chunk, version).getBiomes(), version.toString());
            assertArrayEquals(Arrays.copyOf(expected, expected.length + 1),
                    NetworkChunkSerializer.serializePullPayload(chunk, version, count));
        }
    }

    @Test
    void detachedSnapshotsStillSendTheTopFourOverworldSections() {
        LevelDBChunk chunk = new LevelDBChunk(provider, 0, 0);
        chunk.setBiomeId(2, 319, 11, EnumBiome.PALE_GARDEN.id);
        GameVersion version = GameVersion.V1_26_70;
        byte[] attached = NetworkChunkSerializer.serializePullPayload(chunk, version, 24);
        LevelDBChunk snapshot = chunk.cloneForChunkSending();
        snapshot.setProvider(null);
        assertArrayEquals(attached, NetworkChunkSerializer.serializePullPayload(snapshot, version, 24));
    }

    @Test
    void paddedLegacyStorageKeepsWorldSectionZeroAboveFourAirSections() {
        when(provider.getLevel().getDimensionData()).thenReturn(DimensionData.LEGACY_DIMENSION);
        PalettedBlockStorage[] palettes = new PalettedBlockStorage[16];
        for (int i = 0; i < palettes.length; i++) {
            palettes[i] = PalettedBlockStorage.createWithDefaultState(BitArrayVersion.V0, i + 1);
        }
        LevelDBChunk chunk = new LevelDBChunk(provider, 0, 0, new ChunkSection[0],
                null, null, palettes, null, null, ChunkState.GENERATED);
        byte[] expected = new byte[48];
        for (int i = 0; i < 24; i++) {
            expected[i * 2] = 1;
            expected[i * 2 + 1] = (byte) (Math.max(1, Math.min(i - 3, 16)) << 1);
        }
        GameVersion version = GameVersion.V1_26_70;
        assertArrayEquals(expected, serialize(chunk, version).getBiomes());
        assertArrayEquals(Arrays.copyOf(expected, 49), NetworkChunkSerializer.serializePullPayload(chunk, version, 24));
    }

    @Test
    void legacyClientsReceiveTheSurfaceEvenWhenZeroIsUnderground() {
        LevelDBChunk chunk = new LevelDBChunk(provider, 0, 0);
        chunk.setBiomeId(2, 11, EnumBiome.DESERT.id);
        chunk.setBiomeId(2, 0, 11, EnumBiome.LUSH_CAVES.id);
        byte[] payload = serialize(chunk, GameVersion.V1_17_40).getStream().getBuffer();
        int start = payload.length - 257;
        assertEquals(EnumBiome.DESERT.id, payload[start + (11 << 4) + 2] & 255);
        assertEquals(EnumBiome.OCEAN.id, payload[start + (2 << 4) + 11] & 255);
        LevelDBChunk flat = new LevelDBChunk(provider, 0, 0);
        flat.setBiomeIdArray(chunk.getBiomeIdArray().clone());
        assertFalse(flat.has3dBiomes());
        assertArrayEquals(payload, serialize(flat, GameVersion.V1_17_40).getStream().getBuffer());
    }

    @Test
    void convertedColumnsUsePluginBiomeOverridesForBothDeliveryPaths() {
        LevelDBChunk plugin = new LevelDBChunk(provider, 0, 0) {
            @Override
            public int getBiomeId(int x, int z) {
                return x == 3 && z == 11 ? EnumBiome.CHERRY_GROVE.id : EnumBiome.PLAINS.id;
            }
        };
        assertFalse(plugin.has3dBiomes());
        for (GameVersion version : List.of(GameVersion.V1_18_30, GameVersion.V1_26_70)) {
            int expected = version == GameVersion.V1_18_30 ? OCEAN : EnumBiome.CHERRY_GROVE.id;
            byte[] palettes = serialize(plugin, version).getBiomes();
            assertEquals(EnumBiome.PLAINS.id, readCell(palettes, new BlockVector3(11, 0, 3)));
            assertEquals(expected, readCell(palettes, new BlockVector3(3, 15, 11)));
            assertArrayEquals(Arrays.copyOf(palettes, palettes.length + 1),
                    NetworkChunkSerializer.serializePullPayload(plugin, version, 24));
        }
    }

    @Test
    void convertedTwoDimensionalBiomesDowngradeUnsupportedNewBiomes() {
        byte[] biomes = new byte[256];
        Arrays.fill(biomes, (byte) 192);
        biomes[(1 << 4) | 1] = (byte) 196;
        LevelDBChunk chunk = new LevelDBChunk(this.provider, 0, 0);
        chunk.setBiomeIdArray(biomes);

        byte[] oldBiomes = serialize(chunk, GameVersion.V1_21_70_24).getBiomes();
        assertNotNull(oldBiomes);
        assertEquals(192, readCell(oldBiomes, new BlockVector3(0, 0, 0)));
        assertEquals(0, readCell(oldBiomes, new BlockVector3(1, 0, 1)));

        byte[] newBiomes = serialize(chunk, GameVersion.V1_26_70).getBiomes();
        assertNotNull(newBiomes);
        assertEquals(192, readCell(newBiomes, new BlockVector3(0, 0, 0)));
        assertEquals(196, readCell(newBiomes, new BlockVector3(1, 0, 1)));
    }

    @Test
    void legacyTwoDimensionalColumnCorrectsUnsignedBytesAndDowngradesNewBiomes() {
        byte[] biomes = new byte[256];
        Arrays.fill(biomes, (byte) 187);
        biomes[(1 << 4) | 1] = (byte) 192;
        biomes[(2 << 4) | 2] = (byte) 196;
        LevelDBChunk chunk = new LevelDBChunk(this.provider, 0, 0);
        chunk.setBiomeIdArray(biomes);

        byte[] payload = serialize(chunk, GameVersion.V1_17_40).getStream().getBuffer();
        byte[] expected = new byte[257];
        assertArrayEquals(expected, Arrays.copyOfRange(payload, payload.length - 257, payload.length));
    }

    private static NetworkChunkSerializer.NetworkChunkSerializerCallback serialize(LevelDBChunk chunk,
                                                                                    GameVersion version) {
        ObjectOpenHashSet<GameVersion> versions = new ObjectOpenHashSet<>();
        versions.add(version);
        List<NetworkChunkSerializer.NetworkChunkSerializerCallback> output = new ArrayList<>();
        NetworkChunkSerializer.serialize(versions, chunk, output::add, false, chunk.getProvider().getLevel().getDimensionData(), true);
        assertEquals(1, output.size());
        return output.get(0);
    }

    private static int readCell(byte[] biomes, BlockVector3 cell) {
        BinaryStream stream = new BinaryStream(biomes);
        int header = stream.getByte();
        BitArrayVersion version = BitArrayVersion.get(header >> 1, true);
        BitArray bitArray = null;
        int paletteSize = 1;
        if (version != BitArrayVersion.V0) {
            int[] words = new int[version.getWordsForSize(4096)];
            for (int i = 0; i < words.length; i++) {
                words[i] = stream.getLInt();
            }
            bitArray = version.createPalette(4096, words);
            paletteSize = stream.getVarInt();
        }
        int[] palette = new int[paletteSize];
        for (int i = 0; i < paletteSize; i++) {
            palette[i] = stream.getVarInt();
        }
        int paletteIndex = bitArray == null ? 0 : bitArray.get((cell.x << 8) | (cell.z << 4) | cell.y);
        return palette[paletteIndex];
    }
}
