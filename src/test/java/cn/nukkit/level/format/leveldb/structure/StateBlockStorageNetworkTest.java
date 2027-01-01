package cn.nukkit.level.format.leveldb.structure;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import cn.nukkit.level.BlockPalette;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.leveldb.BlockStateMapping;
import cn.nukkit.level.format.leveldb.LevelDBConstants;
import cn.nukkit.level.util.BitArray;
import cn.nukkit.level.util.BitArrayVersion;
import cn.nukkit.level.util.PalettedBlockStorage;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.Hash;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.cloudburstmc.nbt.NbtMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class StateBlockStorageNetworkTest {
    private boolean originalHashedIds;

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @BeforeEach
    void saveNetworkIdSetting() {
        originalHashedIds = GlobalBlockPalette.useHashedBlockNetworkIds();
    }

    @AfterEach
    void restoreNetworkIdSetting() {
        GlobalBlockPalette.setUseHashedBlockNetworkIds(originalHashedIds);
    }

    static Stream<GameVersion> protocols() {
        return Stream.of(GameVersion.V1_12_0, GameVersion.V1_16_0, GameVersion.V1_16_100,
                GameVersion.V1_19_80, GameVersion.V1_21_50_NETEASE, GameVersion.getLastVersion());
    }

    static Stream<GameVersion> compactProtocols() {
        return Stream.concat(Stream.of(GameVersion.V1_18_0, GameVersion.V1_18_30,
                        GameVersion.V1_19_80, GameVersion.getLastVersion()),
                Stream.of(GameVersion.getValues()).filter(GameVersion::isNetEase));
    }

    @ParameterizedTest
    @MethodSource("compactProtocols")
    void compactSectionOmitsOnlyTheAirOverlayAndKeepsStorageIntact(GameVersion version) {
        LevelDBChunkSection section = new LevelDBChunkSection(-4);
        StateBlockStorage overlay = section.getStorages()[1];
        BinaryStream output = new BinaryStream();
        section.writeTo(version, output, false);
        BinaryStream input = new BinaryStream(output.getBuffer());
        boolean hasY = version.getProtocol() >= ProtocolInfo.v1_19_80;
        assertEquals(hasY ? 9 : 8, input.getByte());
        assertEquals(1, input.getByte());
        if (hasY) {
            assertEquals(-4, (byte) input.getByte());
        }
        assertEquals(1, input.getByte());
        assertEquals(GlobalBlockPalette.getOrCreateRuntimeId(version, Block.AIR, 0), input.getVarInt());
        assertTrue(input.feof());
        assertSame(overlay, section.getStorages()[1]);
    }

    @Test
    void packedLayerWithUnusedAirEntryStopsUsingV0AfterOneEdit() {
        GameVersion version = GameVersion.getLastVersion();
        StateBlockStorage stone = filledWith(BlockStateMapping.get().getState(Block.STONE, 0));
        LevelDBChunkSection section = new LevelDBChunkSection(0, new StateBlockStorage[]{stone}, false);
        var snapshot = section.copy();
        stone.set(4095, BlockStateMapping.get().getState(Block.DIRT, 0));

        BinaryStream output = new BinaryStream();
        snapshot.writeTo(version, output, false);
        BinaryStream input = new BinaryStream(output.getBuffer());
        assertArrayEquals(new byte[]{9, 1, 0, 1}, input.get(4));
        assertEquals(GlobalBlockPalette.getOrCreateRuntimeId(version, Block.STONE, 0), input.getVarInt());
        assertTrue(input.feof());

        BinaryStream expected = new BinaryStream();
        expected.put(new byte[]{9, 1, 0});
        stone.writeTo(version, expected, false);
        section.writeTo(version, output.reset(), false);
        assertArrayEquals(expected.getBuffer(), output.getBuffer());
    }

    @Test
    void repeatedMixedWordsNeverCollapseToOneState() {
        GameVersion version = GameVersion.getLastVersion();
        for (BitArrayVersion width : BitArrayVersion.values()) {
            if (width == BitArrayVersion.V0) {
                continue;
            }
            StateBlockStorage storage = new StateBlockStorage(width);
            BlockStateSnapshot stone = BlockStateMapping.get().getState(Block.STONE, 0);
            for (int i = 1; i < 4096; i += 2) {
                storage.set(i, stone);
            }
            LevelDBChunkSection section = new LevelDBChunkSection(0, new StateBlockStorage[]{storage}, false);
            BinaryStream actual = new BinaryStream();
            section.writeTo(version, actual, false);
            BinaryStream expected = new BinaryStream();
            expected.put(new byte[]{9, 1, 0});
            storage.writeTo(version, expected, false);
            assertArrayEquals(expected.getBuffer(), actual.getBuffer(), width.name());
        }
    }

    @ParameterizedTest
    @MethodSource("compactProtocols")
    void uniformNonAirLayersUseTheirActualIndexAndNetworkIds(GameVersion version) {
        BitArray cells = BitArrayVersion.V0.createPalette(4096);
        cells.set(0, 1);
        BlockStateMapping mapping = BlockStateMapping.get();
        StateBlockStorage ore = new StateBlockStorage(cells, List.of(mapping.getState(Block.AIR, 0),
                mapping.getState(Block.DIAMOND_ORE, 0)), null, null);
        StateBlockStorage water = new StateBlockStorage(BitArrayVersion.V0.createPalette(4096),
                List.of(mapping.getState(Block.WATER, 0)), null, null);
        LevelDBChunkSection section = new LevelDBChunkSection(2, new StateBlockStorage[]{ore, water}, false);
        assertFalse(section.isEmpty());
        for (boolean hashed : new boolean[]{false, true}) {
            GlobalBlockPalette.setUseHashedBlockNetworkIds(hashed);
            for (boolean antiXray : new boolean[]{false, true}) {
                BinaryStream output = new BinaryStream();
                section.writeTo(version, output, antiXray);
                BinaryStream input = new BinaryStream(output.getBuffer());
                if (version.getProtocol() >= ProtocolInfo.v1_19_80) {
                    assertArrayEquals(new byte[]{9, 2, 2, 1}, input.get(4));
                } else {
                    assertArrayEquals(new byte[]{8, 2, 1}, input.get(3));
                }
                int id = antiXray ? Block.STONE : Block.DIAMOND_ORE;
                assertEquals(GlobalBlockPalette.getOrCreateRuntimeId(version, id, 0), input.getVarInt());
                assertEquals(1, input.getByte());
                assertEquals(GlobalBlockPalette.getOrCreateRuntimeId(version, Block.WATER, 0), input.getVarInt());
                assertTrue(input.feof());
            }
        }
        section.compress();
        assertTrue(section.hasLayer(1));
        assertFalse(section.isEmpty());
    }

    @Test
    void legacySectionBytesKeepTheBlockIdAndDataOfASingletonPalette() {
        BlockStateSnapshot granite = BlockStateMapping.get().getState(Block.STONE, 1);
        LevelDBChunkSection expected = new LevelDBChunkSection(0, new StateBlockStorage[]{filledWith(granite)}, false);
        LevelDBChunkSection filled = new LevelDBChunkSection(0);
        filled.getStorages()[0].fill(granite);

        for (GameVersion version : GameVersion.getValues()) {
            if (version.getProtocol() >= ProtocolInfo.v1_2_13) continue;
            assertArrayEquals(expected.getBytes(version), filled.getBytes(version), version.toString());
        }
    }

    @Test
    void legacySectionsKeepBothOriginalLayers() {
        LevelDBChunkSection section = new LevelDBChunkSection(3);
        for (GameVersion version : List.of(GameVersion.V1_16_100, GameVersion.V1_17_40)) {
            BinaryStream expected = new BinaryStream();
            expected.put(new byte[]{8, 2});
            for (StateBlockStorage storage : section.getStorages()) {
                storage.writeTo(version, expected, false);
            }
            BinaryStream actual = new BinaryStream();
            section.writeTo(version, actual, false);
            assertArrayEquals(expected.getBuffer(), actual.getBuffer());
        }
    }

    @Test
    void sectionHonorsPluginStorageWritersEvenForEmptyLayers() {
        StateBlockStorage pluginStorage = new StateBlockStorage() {
            @Override
            public void writeTo(GameVersion version, BinaryStream stream, boolean antiXray) {
                stream.putByte((byte) 42);
            }
        };
        StateBlockStorage[] layers = {pluginStorage, pluginStorage};
        BinaryStream output = new BinaryStream();
        new LevelDBChunkSection(1, layers, false).writeTo(GameVersion.getLastVersion(), output, false);
        assertArrayEquals(new byte[]{9, 2, 1, 42, 42}, output.getBuffer());
    }

    @ParameterizedTest
    @MethodSource("protocols")
    void bytesMatchPerBlockLookupWithAndWithoutAntiXrayAndHashedIds(GameVersion protocol) {
        StateBlockStorage storage = new StateBlockStorage();
        int[][] blocks = {{Block.AIR, 0}, {Block.STONE, 0}, {Block.PLANKS, 2},
                {Block.WOOL, 14}, {Block.DIAMOND_ORE, 0}, {Block.LOG, 8}};
        for (int i = 0; i < 4096; i++) {
            int[] block = blocks[i % blocks.length];
            storage.set(i, BlockStateMapping.get().getState(block[0], block[1]));
        }

        for (boolean hashed : new boolean[]{false, true}) {
            GlobalBlockPalette.setUseHashedBlockNetworkIds(hashed);
            for (boolean antiXray : new boolean[]{false, true}) {
                BinaryStream actual = new BinaryStream();
                storage.writeTo(protocol, actual, antiXray);
                assertArrayEquals(serializeUsingPerBlockLookup(storage, protocol, antiXray), actual.getBuffer(),
                        protocol + ", hashed=" + hashed + ", antiXray=" + antiXray);
            }
        }
    }

    @Test
    void latestProtocolPreservesFullPersistentStateRuntimeIds() {
        GlobalBlockPalette.setUseHashedBlockNetworkIds(false);
        List<NbtMap> states = List.of(
                persistentState("minecraft:fire", NbtMap.builder()
                        .putInt("age", 5)
                        .putByte("minecraft:connection_up", (byte) 1)
                        .putByte("minecraft:connection_north", (byte) 1)
                        .putByte("minecraft:connection_east", (byte) 0)
                        .putByte("minecraft:connection_south", (byte) 1)
                        .putByte("minecraft:connection_west", (byte) 0).build()),
                persistentState("minecraft:redstone_wire", NbtMap.builder()
                        .putInt("redstone_signal", 7)
                        .putString("redstone_north", "side")
                        .putString("redstone_east", "none")
                        .putString("redstone_south", "side")
                        .putString("redstone_west", "up").build()),
                persistentState("minecraft:chorus_plant", NbtMap.builder()
                        .putByte("minecraft:connection_up", (byte) 1)
                        .putByte("minecraft:connection_down", (byte) 0)
                        .putByte("minecraft:connection_north", (byte) 1)
                        .putByte("minecraft:connection_east", (byte) 0)
                        .putByte("minecraft:connection_south", (byte) 1)
                        .putByte("minecraft:connection_west", (byte) 0).build()),
                persistentState("minecraft:soul_fire", NbtMap.builder().putInt("age", 5).build()));

        for (NbtMap state : states) {
            BlockStateSnapshot snapshot = BlockStateMapping.get().getUpdatedOrCustom(state);
            assertFalse(snapshot.isCustom(), state.getString("name"));
            StateBlockStorage storage = filledWith(snapshot);
            BinaryStream actual = new BinaryStream();
            storage.writeTo(GameVersion.V1_26_70, actual, false);
            assertArrayEquals(singleStateNetworkBytes(snapshot.getRuntimeId()), actual.getBuffer(), state.getString("name"));
        }
    }

    @Test
    void affectedProtocolsHashTheFullPersistentState() {
        GlobalBlockPalette.setUseHashedBlockNetworkIds(true);
        NbtMap state = persistentState("minecraft:redstone_wire", NbtMap.builder()
                .putInt("redstone_signal", 7)
                .putString("redstone_north", "side")
                .putString("redstone_east", "none")
                .putString("redstone_south", "side")
                .putString("redstone_west", "up").build());
        BlockStateSnapshot snapshot = BlockStateMapping.get().getUpdatedOrCustom(state);
        CompoundTag expectedState = new CompoundTag()
                .putString("name", "minecraft:redstone_wire")
                .putCompound("states", new CompoundTag()
                        .putInt("redstone_signal", 7)
                        .putString("redstone_north", "side")
                        .putString("redstone_east", "none")
                        .putString("redstone_south", "side")
                        .putString("redstone_west", "up"));

        for (GameVersion version : new GameVersion[]{GameVersion.V1_26_60, GameVersion.V1_26_70}) {
            BinaryStream actual = new BinaryStream();
            filledWith(snapshot).writeTo(version, actual, false);
            assertArrayEquals(singleStateNetworkBytes(version, Hash.hashBlock(expectedState)), actual.getBuffer(), version.toString());
        }
    }

    @Test
    void hashedConnectionBytesKeepTheirNbtTagType() {
        GlobalBlockPalette.setUseHashedBlockNetworkIds(true);
        NbtMap state = persistentState("minecraft:fire", NbtMap.builder()
                .putInt("age", 5)
                .putByte("minecraft:connection_up", (byte) 1)
                .putByte("minecraft:connection_north", (byte) 1)
                .putByte("minecraft:connection_east", (byte) 0)
                .putByte("minecraft:connection_south", (byte) 1)
                .putByte("minecraft:connection_west", (byte) 0).build());
        BlockStateSnapshot snapshot = BlockStateMapping.get().getUpdatedOrCustom(state);
        CompoundTag expectedState = new CompoundTag()
                .putString("name", "minecraft:fire")
                .putCompound("states", new CompoundTag()
                        .putInt("age", 5)
                        .putByte("minecraft:connection_up", (byte) 1)
                        .putByte("minecraft:connection_north", (byte) 1)
                        .putByte("minecraft:connection_east", (byte) 0)
                        .putByte("minecraft:connection_south", (byte) 1)
                        .putByte("minecraft:connection_west", (byte) 0));

        BinaryStream actual = new BinaryStream();
        filledWith(snapshot).writeTo(GameVersion.V1_26_70, actual, false);
        assertArrayEquals(singleStateNetworkBytes(Hash.hashBlock(expectedState)), actual.getBuffer());
    }

    @Test
    void firstAffectedProtocolUsesItsOwnOfficialRuntimeId() {
        GlobalBlockPalette.setUseHashedBlockNetworkIds(false);
        NbtMap state = persistentState("minecraft:redstone_wire", NbtMap.builder()
                .putInt("redstone_signal", 7)
                .putString("redstone_north", "side")
                .putString("redstone_east", "none")
                .putString("redstone_south", "side")
                .putString("redstone_west", "up").build());
        BlockStateSnapshot snapshot = BlockStateMapping.get().getUpdatedOrCustom(state);

        BinaryStream actual = new BinaryStream();
        filledWith(snapshot).writeTo(GameVersion.V1_26_60, actual, false);
        assertArrayEquals(singleStateNetworkBytes(GameVersion.V1_26_60, 8504), actual.getBuffer());
    }

    @Test
    void previousProtocolKeepsTheLegacyFallback() {
        GlobalBlockPalette.setUseHashedBlockNetworkIds(false);
        NbtMap state = persistentState("minecraft:redstone_wire", NbtMap.builder()
                .putInt("redstone_signal", 7)
                .putString("redstone_north", "side")
                .putString("redstone_east", "none")
                .putString("redstone_south", "side")
                .putString("redstone_west", "up").build());
        BlockStateSnapshot snapshot = BlockStateMapping.get().getUpdatedOrCustom(state);
        int legacyRuntimeId = GlobalBlockPalette.getPaletteByProtocol(GameVersion.V1_26_50)
                .getRuntimeId(Block.REDSTONE_WIRE, 7);

        BinaryStream actual = new BinaryStream();
        filledWith(snapshot).writeTo(GameVersion.V1_26_50, actual, false);
        assertArrayEquals(singleStateNetworkBytes(GameVersion.V1_26_50, legacyRuntimeId), actual.getBuffer());
    }

    private static NbtMap persistentState(String name, NbtMap states) {
        return NbtMap.builder().putString("name", name).putCompound("states", states)
                .putInt("version", LevelDBConstants.STATE_VERSION).build();
    }

    private static StateBlockStorage filledWith(BlockStateSnapshot snapshot) {
        StateBlockStorage storage = new StateBlockStorage();
        for (int i = 0; i < 4096; i++) {
            storage.set(i, snapshot);
        }
        return storage;
    }

    private static byte[] singleStateNetworkBytes(int networkId) {
        return singleStateNetworkBytes(GameVersion.V1_26_70, networkId);
    }

    private static byte[] singleStateNetworkBytes(GameVersion version, int networkId) {
        PalettedBlockStorage expected = PalettedBlockStorage.createFromBlockPalette(version);
        for (int i = 0; i < 4096; i++) {
            expected.setBlock(i, networkId);
        }
        BinaryStream stream = new BinaryStream();
        expected.writeTo(stream);
        return stream.getBuffer();
    }

    /** The previous wire-format algorithm is an independent reference for both palette paths. */
    private byte[] serializeUsingPerBlockLookup(StateBlockStorage storage, GameVersion protocol, boolean antiXray) {
        PalettedBlockStorage output = PalettedBlockStorage.createFromBlockPalette(protocol);
        for (int i = 0; i < 4096; i++) {
            int fullId = storage.get(i);
            int id = fullId >> Block.DATA_BITS;
            int meta = fullId & Block.DATA_MASK;
            if (antiXray && id < Block.MAX_BLOCK_ID && Level.xrayableBlocks[id]) {
                id = Block.STONE;
                meta = 0;
            }
            output.setBlock(i, GlobalBlockPalette.getOrCreateRuntimeId(protocol, id, meta));
        }
        BinaryStream expected = new BinaryStream();
        output.writeTo(expected);
        return expected.getBuffer();
    }

    // The upstream master writer, kept independent of the candidate's palette sizing.
    private static byte[] reference(StateBlockStorage storage, List<BlockStateSnapshot> palette,
                                    BitArray cells, GameVersion version, boolean antiXray) {
        PalettedBlockStorage output = PalettedBlockStorage.createFromBlockPalette(version);
        if (version.getProtocol() >= ProtocolInfo.v1_16_100) {
            BlockPalette protocolPalette = GlobalBlockPalette.getPaletteByProtocol(version);
            boolean useHash = GlobalBlockPalette.shouldUseHashedBlockNetworkIds(version);
            for (int i = 0; i < 4096; i++) {
                int fullId = storage.get(i);
                int id = fullId >> Block.DATA_BITS;
                int meta = fullId & Block.DATA_MASK;
                if (antiXray && id < Block.MAX_BLOCK_ID && Level.xrayableBlocks[id]) {
                    id = Block.STONE;
                    meta = 0;
                }
                output.setBlock(i, useHash ? protocolPalette.getHashId(id, meta)
                        : protocolPalette.getRuntimeId(id, meta));
            }
        } else {
            for (int i = 0; i < 4096; i++) {
                int fullId = storage.get(i);
                int id = fullId >> Block.DATA_BITS;
                int meta = fullId & Block.DATA_MASK;
                if (antiXray && id < Block.MAX_BLOCK_ID && Level.xrayableBlocks[id]) {
                    id = Block.STONE;
                    meta = 0;
                }
                output.setBlock(i, GlobalBlockPalette.getOrCreateRuntimeId(version, id, meta));
            }
        }
        BinaryStream stream = new BinaryStream();
        output.writeTo(stream);
        return stream.getBuffer();
    }

    private static List<BlockStateSnapshot> uniqueStates() {
        BlockPalette protocolPalette = GlobalBlockPalette.getPaletteByProtocol(GameVersion.getLastVersion());
        HashSet<Integer> seen = new HashSet<>();
        List<BlockStateSnapshot> states = new ArrayList<>();
        for (int id = 0; id < Block.list.length && states.size() < 300; id++) {
            if (Block.list[id] == null) continue;
            for (int meta = 0; meta < 16 && states.size() < 300; meta++) {
                BlockStateSnapshot state = BlockStateMapping.get().getState(id, meta);
                if (state != null && seen.add(protocolPalette.getRuntimeId(state.getLegacyId(), state.getLegacyData()))) {
                    states.add(state);
                }
            }
        }
        assertEquals(300, states.size());
        return states;
    }

    @Test
    void allWidthsKeepExactBytesAndDoNotMutateSourceAcrossTheClientWindow() {
        List<BlockStateSnapshot> states = uniqueStates();
        int[] widths = {1, 2, 3, 4, 5, 8, 9, 16, 17, 32, 33, 64, 65, 256, 257};
        // 版本维度只取编码分支代表集；宽度已全量覆盖，两个维度正交。
        // Versions are a branch-representative set while every width is still covered; the axes are orthogonal.
        List<GameVersion> versions = protocols().toList();
        boolean originalHash = GlobalBlockPalette.useHashedBlockNetworkIds();
        int comparisons = 0;
        try {
            for (int distinct : widths) {
                // Reverse first-use order; keep two duplicate aliases and unused entries at the end.
                List<BlockStateSnapshot> palette = new ObjectArrayList<>(states.subList(0, distinct));
                palette.add(states.get(1));
                palette.add(states.get(1));
                palette.add(states.get(299));
                BitArrayVersion bitsVersion = BitArrayVersion.V2;
                while (bitsVersion.getMaxEntryValue() < palette.size() - 1) bitsVersion = bitsVersion.next();
                BitArray cells = bitsVersion.createPalette(4096);
                for (int i = 0; i < 4096; i++) cells.set(i, distinct - 1 - i % distinct);
                cells.set(4000, distinct); // A second local entry resolves to an already-used runtime ID.
                StateBlockStorage storage = new StateBlockStorage(cells, palette, null, null);
                int[] beforeWords = cells.getWords().clone();
                List<BlockStateSnapshot> beforePalette = new ArrayList<>(palette);
                for (GameVersion version : versions) {
                    for (boolean hash : new boolean[]{false, true}) {
                        GlobalBlockPalette.setUseHashedBlockNetworkIds(hash);
                        for (boolean antiXray : new boolean[]{false, true}) {
                            BinaryStream result = new BinaryStream();
                            storage.writeTo(version, result, antiXray);
                            assertArrayEquals(reference(storage, palette, cells, version, antiXray), result.getBuffer(),
                                    version + "/" + distinct + "/hash=" + hash + "/xray=" + antiXray);
                            comparisons++;
                        }
                    }
                }
                assertArrayEquals(beforeWords, cells.getWords());
                assertEquals(beforePalette, palette);
            }
        } finally {
            GlobalBlockPalette.setUseHashedBlockNetworkIds(originalHash);
        }
        assertEquals(widths.length * versions.size() * 4, comparisons);
        System.out.println("Sized network palette byte comparisons=" + comparisons);
    }

    @Test
    void stalePaletteDoesNotSelectTheWordWidthOrExposeUnusedStates() {
        List<BlockStateSnapshot> palette = uniqueStates();
        BitArray cells = BitArrayVersion.V16.createPalette(4096);
        for (int i = 0; i < 4096; i++) cells.set(i, 299);
        StateBlockStorage storage = new StateBlockStorage(cells, palette, null, null);
        BinaryStream result = new BinaryStream();
        storage.writeTo(GameVersion.getLastVersion(), result, true);
        assertArrayEquals(reference(storage, palette, cells, GameVersion.getLastVersion(), true), result.getBuffer());
        assertEquals(5, result.getBuffer()[0]); // V2 even when local storage uses V16.
    }

    @Test
    void corruptCellAfterAllPaletteEntriesWereDiscoveredKeepsTheOriginalException() {
        List<BlockStateSnapshot> palette = uniqueStates().subList(0, 5);
        BitArray cells = BitArrayVersion.V4.createPalette(4096);
        for (int i = 0; i < 5; i++) cells.set(i, i);
        cells.set(4000, 9);
        StateBlockStorage storage = new StateBlockStorage(cells, palette, null, null);
        RuntimeException before = assertThrows(RuntimeException.class,
                () -> reference(storage, palette, cells, GameVersion.getLastVersion(), false));
        RuntimeException after = assertThrows(RuntimeException.class,
                () -> storage.writeTo(GameVersion.getLastVersion(), new BinaryStream(), false));
        assertEquals(before.getClass(), after.getClass());
    }

    @Test
    void corruptWidePaletteKeepsTheOriginalException() {
        List<BlockStateSnapshot> palette = uniqueStates().subList(0, 5);
        BitArray cells = BitArrayVersion.V4.createPalette(4096);
        cells.set(12, 9);
        StateBlockStorage storage = new StateBlockStorage(cells, palette, null, null);
        RuntimeException before = assertThrows(RuntimeException.class,
                () -> reference(storage, palette, cells, GameVersion.getLastVersion(), false));
        RuntimeException after = assertThrows(RuntimeException.class,
                () -> storage.writeTo(GameVersion.getLastVersion(), new BinaryStream(), false));
        assertEquals(before.getClass(), after.getClass());
    }
}
