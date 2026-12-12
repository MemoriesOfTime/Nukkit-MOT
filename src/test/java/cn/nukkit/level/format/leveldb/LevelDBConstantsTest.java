package cn.nukkit.level.format.leveldb;

import cn.nukkit.MockServer;
import cn.nukkit.level.format.leveldb.structure.BlockStateSnapshot;
import cn.nukkit.level.format.leveldb.structure.ChunkState;
import cn.nukkit.nbt.tag.IntTag;
import cn.nukkit.utils.Binary;
import org.cloudburstmc.nbt.NbtMap;
import org.iq80.leveldb.DB;
import org.iq80.leveldb.DBIterator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.AbstractMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map.Entry;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * @author LT_Name
 */
public class LevelDBConstantsTest {

    @BeforeAll
    static void initServer() {
        MockServer.init();
        MockServer.get().levelDbCache = 64;
        MockServer.get().useNativeLevelDB = false;
    }

    @Test
    public void testStateVersion() {
        List<NbtMap> list = NukkitLegacyMapper.loadBlockPalette();
        int version = 0;
        for (int i = 0; i < list.size(); ++i) {
            NbtMap nbtMap = list.get(i);
            version = nbtMap.getInt("version");
            break;
        }
        assertEquals(version, LevelDBConstants.STATE_VERSION, "LevelDBConstants.STATE_VERSION mismatch");
    }

    @Test
    public void testWriteBufferSizeTiers() {
        // 1GB / 2GB / 6GB 三道档线。/ The 1GB, 2GB and 6GB tier boundaries.
        assertEquals(2, LevelDBProvider.writeBufferSizeMb(512L * 1024 * 1024), "below 1GB");
        assertEquals(4, LevelDBProvider.writeBufferSizeMb(1024L * 1024 * 1024), "at the 1GB boundary");
        assertEquals(4, LevelDBProvider.writeBufferSizeMb(2L * 1024 * 1024 * 1024), "at the 2GB boundary");
        assertEquals(8, LevelDBProvider.writeBufferSizeMb(2L * 1024 * 1024 * 1024 + 1), "just above 2GB");
        assertEquals(8, LevelDBProvider.writeBufferSizeMb(6L * 1024 * 1024 * 1024), "at the 6GB boundary");
        assertEquals(16, LevelDBProvider.writeBufferSizeMb(6L * 1024 * 1024 * 1024 + 1), "just above 6GB");
        assertEquals(16, LevelDBProvider.writeBufferSizeMb(64L * 1024 * 1024 * 1024), "large machine");
    }

    @Test
    public void testUpdaterOutputVersionMatchesPalette() {
        int version1_21_0 = (0 << 8) | (21 << 16) | (1 << 24);

        NbtMap oldSandRed = NbtMap.builder()
                .putString("name", "minecraft:sand")
                .putCompound("states", NbtMap.builder()
                        .putString("sand_type", "red")
                        .build())
                .putInt("version", version1_21_0)
                .build();

        NbtMap updated = BlockStateMapping.get().updateVanillaState(oldSandRed);

        assertEquals(LevelDBConstants.STATE_VERSION, updated.getInt("version"),
                "Updater output version must match palette STATE_VERSION");
        assertEquals("minecraft:red_sand", updated.getString("name"));
        assertFalse(updated.containsKey("sand_type") || updated.getCompound("states").containsKey("sand_type"));
    }

    @Test
    public void testUpdaterChainTailMatchesPaletteVersion() throws Exception {
        java.lang.reflect.Field field = BlockStateMapping.class.getDeclaredField("LATEST_UPDATER_VERSION");
        field.setAccessible(true);
        assertEquals(LevelDBConstants.STATE_VERSION, field.getInt(null),
                "Chain-tail rev drift would be silently masked by the exit normalization; assert it here so drift fails loudly");
    }

    @Test
    public void testPre12650StairsUpgradesToCornerState() {
        int version1_26_10 = (10 << 8) | (26 << 16) | (1 << 24);

        NbtMap oldStairs = NbtMap.builder()
                .putString("name", "minecraft:oak_stairs")
                .putCompound("states", NbtMap.builder()
                        .putInt("weirdo_direction", 2)
                        .putBoolean("upside_down_bit", false)
                        .build())
                .putInt("version", version1_26_10)
                .build();

        NbtMap updated = BlockStateMapping.get().updateVanillaState(oldStairs);
        assertEquals("none", updated.getCompound("states").getString("minecraft:corner"),
                "1.26.50 updater must backfill minecraft:corner for pre-1.26.50 stairs");
        assertEquals(LevelDBConstants.STATE_VERSION, updated.getInt("version"));

        BlockStateSnapshot snapshot = BlockStateMapping.get().getStateUnsafe(updated);
        assertNotNull(snapshot, "Upgraded stairs state must exist in the storage palette");
        assertFalse(snapshot.isCustom());
    }

    @Test
    public void testOldFormatBlockStateMappedCorrectly() {
        int version1_21_0 = (0 << 8) | (21 << 16) | (1 << 24);

        NbtMap oldDirtCoarse = NbtMap.builder()
                .putString("name", "minecraft:dirt")
                .putCompound("states", NbtMap.builder()
                        .putString("dirt_type", "coarse")
                        .build())
                .putInt("version", version1_21_0)
                .build();

        NbtMap updated = BlockStateMapping.get().updateVanillaState(oldDirtCoarse);
        BlockStateSnapshot snapshot = BlockStateMapping.get().getStateUnsafe(updated);

        assertNotNull(snapshot, "Updated coarse_dirt state must exist in palette");
        assertFalse(snapshot.isCustom(), "Updated coarse_dirt state must not be custom/INFO_UPDATE");
        assertEquals("minecraft:coarse_dirt", updated.getString("name"));
    }

    @Test
    public void testKnownStatePassthroughUnchanged() {
        NbtMap stone = NbtMap.builder()
                .putString("name", "minecraft:stone")
                .putCompound("states", NbtMap.builder().build())
                .putInt("version", LevelDBConstants.STATE_VERSION)
                .build();

        BlockStateSnapshot direct = BlockStateMapping.get().getStateUnsafe(stone);
        assertNotNull(direct, "minecraft:stone must be in palette");
        assertFalse(direct.isCustom());
    }

    @Test
    public void testCurrentStorageMetadataVersions() {
        assertEquals(10, LevelDBConstants.CURRENT_STORAGE_VERSION);
        assertEquals(42, LevelDBConstants.CURRENT_LEVEL_CHUNK_VERSION);
        assertEquals(9, LevelDBConstants.CURRENT_LEVEL_SUBCHUNK_VERSION);
        assertEquals(List.of(1, 26, 70, 0, 0), LevelDBConstants.CURRENT_LEVEL_VERSION.stream().map(IntTag::getData).toList());
        assertArrayEquals(new byte[]{7}, LevelDBConstants.LEGACY_CHUNK_VERSION_SAVE_DATA);
        assertArrayEquals(new byte[]{0}, LevelDBConstants.GENERATED_PRE_CAVES_AND_CLIFFS_BLENDING_SAVE_DATA);
        assertArrayEquals(new byte[]{0, 12}, LevelDBConstants.BLENDING_DATA_SAVE_DATA);
    }

    @Test
    public void testChunkerStyleSubChunkKeyLayout() {
        byte[] overworldKey = LevelDBKey.SUB_CHUNK_PREFIX.getKey(1, -2, -4, 0);
        assertArrayEquals(new byte[]{
                1, 0, 0, 0,
                (byte) 0xfe, (byte) 0xff, (byte) 0xff, (byte) 0xff,
                '/',
                (byte) 0xfc
        }, overworldKey);

        byte[] netherKey = LevelDBKey.SUB_CHUNK_PREFIX.getKey(1, -2, -1, 1);
        assertArrayEquals(new byte[]{
                1, 0, 0, 0,
                (byte) 0xfe, (byte) 0xff, (byte) 0xff, (byte) 0xff,
                1, 0, 0, 0,
                '/',
                (byte) 0xff
        }, netherKey);
    }

    @Test
    public void testPrefixedChunkKeyLayout() {
        byte[] key = LevelDBKey.getKey(LevelDBKey.DIGP_PREFIX, 1, -2, 0);
        assertArrayEquals(new byte[]{
                'd', 'i', 'g', 'p',
                1, 0, 0, 0,
                (byte) 0xfe, (byte) 0xff, (byte) 0xff, (byte) 0xff
        }, key);
    }

    @Test
    public void testPrefixedKeyHelpersMatchChunkerStyleApi() {
        byte[] key = LevelDBKey.getKey(LevelDBKey.MAP_PREFIX, "abc".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        assertEquals(true, LevelDBKey.startsWith(key, LevelDBKey.MAP_PREFIX));
        assertEquals("abc", LevelDBKey.extractSuffix(key, LevelDBKey.MAP_PREFIX));
    }

    @Test
    public void testChunkVersionKeyDimensionFilterTreatsDimensionlessKeysAsOverworldOnly() {
        byte[] overworldVersionKey = LevelDBKey.VERSION.getKey(1, -2, 0);
        byte[] netherVersionKey = LevelDBKey.VERSION.getKey(1, -2, 1);
        byte[] netherSubChunkKey = LevelDBKey.SUB_CHUNK_PREFIX.getKey(1, -2, -1, 1);

        assertTrue(LevelDBProvider.isChunkVersionKeyForDimension(overworldVersionKey, 0));
        assertFalse(LevelDBProvider.isChunkVersionKeyForDimension(overworldVersionKey, 1));
        assertFalse(LevelDBProvider.isChunkVersionKeyForDimension(overworldVersionKey, 2));

        assertTrue(LevelDBProvider.isChunkVersionKeyForDimension(netherVersionKey, 1));
        assertFalse(LevelDBProvider.isChunkVersionKeyForDimension(netherVersionKey, 0));
        assertFalse(LevelDBProvider.isChunkVersionKeyForDimension(netherSubChunkKey, 1));
    }

    @Test
    public void testFinalizedStateMappingUsesBedrockValues() {
        assertEquals(ChunkState.GENERATED, LevelDBConstants.deserializeFinalizationState(Binary.writeLInt(0)));
        assertEquals(ChunkState.POPULATED, LevelDBConstants.deserializeFinalizationState(Binary.writeLInt(1)));
        assertEquals(ChunkState.FINISHED, LevelDBConstants.deserializeFinalizationState(Binary.writeLInt(2)));
        assertEquals(ChunkState.FINISHED, LevelDBConstants.deserializeFinalizationState(new byte[]{2}));
        assertEquals(ChunkState.FINISHED, LevelDBConstants.deserializeFinalizationState(Binary.writeLInt(3)));

        assertArrayEquals(Binary.writeLInt(0), LevelDBConstants.serializeFinalizationState(ChunkState.GENERATED));
        assertArrayEquals(Binary.writeLInt(1), LevelDBConstants.serializeFinalizationState(ChunkState.POPULATED));
        assertArrayEquals(Binary.writeLInt(2), LevelDBConstants.serializeFinalizationState(ChunkState.FINISHED));
    }

    @Test
    public void testBedrockDoneIsNotTreatedAsLegacy() {
        DB bedrockDb = dbWithEntries(entry(LevelDBKey.STATE_FINALIZATION.getKey(0, 0, 0), Binary.writeLInt(2)));
        assertFalse(LevelDBProvider.hasLegacyNukkitFinalizationState(bedrockDb, "bedrock-test"));
    }

    @Test
    public void testLegacyFinalizationDetectionUsesFinishedOrdinalByDefault() {
        DB bedrockDb = dbWithEntries(entry(LevelDBKey.STATE_FINALIZATION.getKey(0, 0, 0), Binary.writeLInt(2)));
        DB legacyDb = dbWithEntries(entry(LevelDBKey.STATE_FINALIZATION.getKey(0, 0, 0), Binary.writeLInt(3)));

        assertFalse(LevelDBProvider.hasLegacyNukkitFinalizationState(bedrockDb, "bedrock-test"));
        assertTrue(LevelDBProvider.hasLegacyNukkitFinalizationState(legacyDb, "legacy-test"));
    }

    @Test
    public void testLegacyFinalizationDetectionUsesNukkitChunkMarkerForAmbiguousOrdinals() {
        Entry<byte[], byte[]> generatedEntry = entry(LevelDBKey.STATE_FINALIZATION.getKey(0, 0, 0), Binary.writeLInt(ChunkState.GENERATED.ordinal()));
        Entry<byte[], byte[]> populatedEntry = entry(LevelDBKey.STATE_FINALIZATION.getKey(0, 0, 0), Binary.writeLInt(ChunkState.POPULATED.ordinal()));
        Entry<byte[], byte[]> nukkitMarker = entry(LevelDBKey.NUKKIT_BLOCK_LIGHT.getKey(0, 0, 0, 0), new byte[]{1});
        Entry<byte[], byte[]> otherChunkNukkitMarker = entry(LevelDBKey.NUKKIT_BLOCK_LIGHT.getKey(1, 0, 0, 0), new byte[]{1});

        assertFalse(LevelDBProvider.hasLegacyNukkitFinalizationState(dbWithEntries(generatedEntry), "legacy-generated-test"));
        assertFalse(LevelDBProvider.hasLegacyNukkitFinalizationState(dbWithEntries(populatedEntry), "legacy-populated-test"));
        assertFalse(LevelDBProvider.hasLegacyNukkitFinalizationState(dbWithEntries(populatedEntry, otherChunkNukkitMarker), "legacy-populated-test"));
        assertTrue(LevelDBProvider.hasLegacyNukkitFinalizationState(dbWithEntries(generatedEntry, nukkitMarker), "legacy-generated-test"));
        assertTrue(LevelDBProvider.hasLegacyNukkitFinalizationState(dbWithEntries(populatedEntry, nukkitMarker), "legacy-populated-test"));
    }

    @Test
    public void testLegacyFinalizationDecisionKeepsUnmarkedBedrockDoneInMixedWorld() {
        byte[] markedFinalization = LevelDBKey.STATE_FINALIZATION.getKey(0, 0, 0);
        byte[] unmarkedFinalization = LevelDBKey.STATE_FINALIZATION.getKey(1, 0, 0);
        Set<ByteBuffer> nukkitChunks = Set.of(ByteBuffer.wrap(markedFinalization));

        assertTrue(LevelDBProvider.isLegacyNukkitFinalizationState(
                markedFinalization, ChunkState.POPULATED.ordinal(), nukkitChunks));
        assertFalse(LevelDBProvider.isLegacyNukkitFinalizationState(
                unmarkedFinalization, ChunkState.POPULATED.ordinal(), nukkitChunks));
    }

    @SafeVarargs
    private static DB dbWithEntries(Entry<byte[], byte[]>... entries) {
        DB db = mock(DB.class);
        when(db.iterator()).thenAnswer(invocation -> new TestDBIterator(List.of(entries).iterator()));
        return db;
    }

    private static Entry<byte[], byte[]> entry(byte[] key, byte[] value) {
        return new AbstractMap.SimpleImmutableEntry<>(key, value);
    }

    private static final class TestDBIterator implements DBIterator {
        private final Iterator<Entry<byte[], byte[]>> delegate;

        private TestDBIterator(Iterator<Entry<byte[], byte[]>> delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean hasNext() {
            return this.delegate.hasNext();
        }

        @Override
        public Entry<byte[], byte[]> next() {
            return this.delegate.next();
        }

        @Override
        public void close() {
        }

        @Override
        public void seek(byte[] key) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void seekToFirst() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Entry<byte[], byte[]> peekNext() {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean hasPrev() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Entry<byte[], byte[]> prev() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Entry<byte[], byte[]> peekPrev() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void seekToLast() {
            throw new UnsupportedOperationException();
        }
    }

}
