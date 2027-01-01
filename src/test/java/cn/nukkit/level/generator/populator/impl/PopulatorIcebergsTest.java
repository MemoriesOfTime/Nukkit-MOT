package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.Normal;
import cn.nukkit.level.generator.PopChunkManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PopulatorIcebergsTest {
    private static final int FLOOR = 30, SEA = Normal.seaHeight;
    private static LevelProvider provider;

    @BeforeAll
    static void init() {
        MockServer.init();
        Level level = mock(Level.class);
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        when(level.getMinBlockY()).thenReturn(-64);
        when(level.getMaxBlockY()).thenReturn(319);
        provider = mock(LevelProvider.class);
        when(provider.getLevel()).thenReturn(level);
    }

    @ParameterizedTest
    @CsvSource({"NEW_FROZEN_OCEAN, 0.4, 0.95", "DEEP_FROZEN_OCEAN, 0.02, 0.5", "COLD_OCEAN, 0, 0"})
    void frozenOceansHaveBergsFloesAndOpenWater(EnumBiome biome, double leastIce, double mostIce) {
        PopChunkManager world = new PopChunkManager(951897, DimensionEnum.OVERWORLD::getDimensionData);
        PopulatorIcebergs icebergs = new PopulatorIcebergs();
        WaterIcePopulator ice = new WaterIcePopulator();
        byte[] biomes = new byte[256];
        Arrays.fill(biomes, (byte) biome.id);
        int frozen = 0, bergs = 0, columns = 0, highest = 0;
        for (int i = 0; i < 400; i++) {
            LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(i / 20, i % 20, provider);
            for (int column = 0; column < 256; column++) {
                for (int y = FLOOR - 3; y <= SEA; y++) {
                    chunk.setBlockId(column >> 4, y, column & 15, y <= FLOOR ? BlockID.STONE : BlockID.STILL_WATER);
                }
            }
            chunk.initializeBiomeColumns(biomes);
            icebergs.populate(world, i / 20, i % 20, null, chunk);
            ice.populate(world, i / 20, i % 20, null, chunk);
            for (int column = 0; column < 256; column++) {
                int x = column >> 4, z = column & 15, top = chunk.getHighestBlockAt(x, z, false);
                columns++;
                if (chunk.getBlockId(x, top, z) == BlockID.ICE) frozen++;
                if (top > SEA) bergs++;
                highest = Math.max(highest, top);
                assertEquals(BlockID.STONE, chunk.getBlockId(x, FLOOR, z), "the sea bed stays as it is");
            }
        }
        double share = (double) frozen / columns;
        assertTrue(share >= leastIce && share <= mostIce, "ice covers " + share);
        if (biome == EnumBiome.COLD_OCEAN) {
            assertEquals(SEA, highest);
        } else {
            assertTrue(bergs > columns * 0.03 && bergs < columns * 0.4, bergs + " columns of icebergs");
            assertTrue(highest > SEA + 15);
        }
    }
}
