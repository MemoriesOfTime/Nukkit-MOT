package cn.nukkit.level.generator;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.format.modernanvil.Chunk;
import cn.nukkit.level.generator.object.end.ObjectChorusTree;
import cn.nukkit.level.util.PalettedBlockStorage;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.Hash;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class ChorusTreeGenerationTest {
    @BeforeAll
    static void init() {
        MockServer.init();
    }

    private static PopChunkManager generateTree() {
        var world = new PopChunkManager(42, DimensionEnum.END::getDimensionData);
        world.setChunk(0, 0, LevelDBChunk.getEmptyChunk(0, 0));
        world.setChunk(1, 0, LevelDBChunk.getEmptyChunk(1, 0));
        world.setBlockAt(15, 62, 8, BlockID.END_STONE);
        new ObjectChorusTree().generate(world, NukkitRandom.seeded(42), new Vector3(15, 63, 8));
        return world;
    }

    @ParameterizedTest
    @CsvSource({"V1_26_50, 12752", "V1_26_60, 14106", "V1_26_70, 14882"})
    void stemConnectsAcrossSectionsAndSurvivesSingleBlockUpdates(GameVersion version, int expected) {
        var world = generateTree();
        assertEquals(BlockID.CHORUS_PLANT, world.getBlockIdAt(15, 63, 8));
        assertEquals(BlockID.CHORUS_PLANT, world.getBlockIdAt(15, 64, 8));
        assertEquals(BlockID.CHORUS_FLOWER, world.getBlockIdAt(15, 77, 8));

        boolean previous = GlobalBlockPalette.useHashedBlockNetworkIds();
        try {
            GlobalBlockPalette.setUseHashedBlockNetworkIds(false);
            var chunk = (LevelDBChunk) world.getChunk(0, 0);
            assertEquals(expected, readSection(chunk, 3, version).getBlock(15, 15, 8));
            assertEquals(expected, readSection(chunk, 4, version).getBlock(15, 12, 8));
            assertEquals(expected, chunk.getBlockRuntimeId(version, 15, 63, 8));
            assertEquals(0, chunk.getBlockData(15, 63, 8));
        } finally {
            GlobalBlockPalette.setUseHashedBlockNetworkIds(previous);
        }
    }

    @Test
    void modernAnvilPreservesGeneratedConnectionsAfterReload() {
        var world = new PopChunkManager(42, DimensionEnum.END::getDimensionData);
        var chunk = Chunk.getEmptyChunk(0, 0);
        world.setChunk(0, 0, chunk);
        world.setBlockAt(8, 62, 8, BlockID.END_STONE);
        new ObjectChorusTree().generate(world, NukkitRandom.seeded(42), new Vector3(8, 63, 8));
        var version = GameVersion.V1_26_70;
        int expected = GlobalBlockPalette.shouldUseHashedBlockNetworkIds(version) ? plantHash("down", "up") : 14882;
        assertEquals(expected, chunk.getBlockRuntimeId(version, 8, 63, 8));

        var restored = Chunk.fromFastBinary(chunk.toFastBinary(), null);
        assertNotNull(restored);
        assertEquals(expected, restored.getBlockRuntimeId(version, 8, 63, 8));
        assertFalse(restored.isNeedsLegacyConnectionFix());
        chunk.setBlock(3, 63, 3, BlockID.CHORUS_PLANT);
        var legacy = Chunk.fromFastBinary(chunk.toFastBinary(), null);
        assertNotNull(legacy);
        assertTrue(legacy.isNeedsLegacyConnectionFix());
    }

    @Test
    void branchConnectsBothWaysAcrossChunkBorder() {
        var world = generateTree();
        boolean previous = GlobalBlockPalette.useHashedBlockNetworkIds();
        try {
            GlobalBlockPalette.setUseHashedBlockNetworkIds(true);
            var trunk = (LevelDBChunk) world.getChunk(0, 0);
            var east = (LevelDBChunk) world.getChunk(1, 0);
            for (var version : new GameVersion[]{GameVersion.V1_26_60, GameVersion.V1_26_70}) {
                assertEquals(plantHash("down", "south", "east"), readSection(trunk, 4, version).getBlock(15, 1, 8));
                assertEquals(plantHash("west", "up"), readSection(east, 4, version).getBlock(0, 1, 8));
                assertEquals(plantHash("west", "up"), east.getBlockRuntimeId(version, 0, 65, 8));
            }
        } finally {
            GlobalBlockPalette.setUseHashedBlockNetworkIds(previous);
        }
    }

    private static int plantHash(String... connections) {
        var states = new CompoundTag();
        for (String face : new String[]{"down", "up", "north", "south", "west", "east"}) {
            states.putByte("minecraft:connection_" + face, 0);
        }
        for (String face : connections) {
            states.putByte("minecraft:connection_" + face, 1);
        }
        return Hash.hashBlock(new CompoundTag().putString("name", "minecraft:chorus_plant").putCompound("states", states));
    }

    private static PalettedBlockStorage readSection(LevelDBChunk chunk, int sectionY, GameVersion version) {
        var stream = new BinaryStream();
        chunk.getSection(sectionY).writeTo(version, stream, false);
        assertEquals(9, stream.getByte());
        assertEquals(1, stream.getByte());
        assertEquals(sectionY, stream.getByte());
        return PalettedBlockStorage.readFromNetwork(stream);
    }
}
