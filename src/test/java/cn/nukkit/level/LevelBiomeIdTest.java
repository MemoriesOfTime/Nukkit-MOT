package cn.nukkit.level;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.math.Vector3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Level 公共群系写入接口必须保留完整 8 位群系 ID，不能截断为低 4 位。
 * <p>
 * The public Level biome setter must keep the full 8-bit biome id instead of truncating to 4 bits.
 */
class LevelBiomeIdTest {

    private static final int[] NEW_BIOMES = {
            EnumBiome.LUSH_CAVES.id, EnumBiome.DRIPSTONE_CAVES.id, EnumBiome.STONY_PEAKS.id,
            EnumBiome.DEEP_DARK.id, EnumBiome.MANGROVE_SWAMP.id, EnumBiome.CHERRY_GROVE.id,
            EnumBiome.PALE_GARDEN.id, EnumBiome.SULFUR_CAVES.id, EnumBiome.DAPPLED_FOREST.id,
            EnumBiome.ICE_CAVES.id
    };

    @BeforeAll
    static void initServer() {
        cn.nukkit.MockServer.init();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void legacyProvidersStillReceiveTheOriginalSetterOverloads(boolean hasPalettes) {
        FullChunk chunk = mock(FullChunk.class, CALLS_REAL_METHODS);
        when(chunk.has3dBiomes()).thenReturn(hasPalettes);
        chunk.setBiomeId(2, 64, 11, (byte) 193);
        verify(chunk).setBiomeId(2, 11, (byte) 193);
        verify(chunk, never()).setBiomeId(2, 64, 11, 193);
        chunk.setBiome(2, 64, 11, EnumBiome.CHERRY_GROVE.biome);
        verify(chunk).setBiomeId(2, 11, EnumBiome.CHERRY_GROVE.id);
        verify(chunk, never()).setBiomeId(2, 64, 11, EnumBiome.CHERRY_GROVE.id);
    }

    @Test
    void columnWritesStillHonorPluginOverridesOfLevelDbCells() {
        LevelDBChunk chunk = new LevelDBChunk(null, 0, 0) {
            @Override
            public void setBiomeId(int x, int y, int z, int biomeId) {
                super.setBiomeId(x, y, z, y == 32 ? EnumBiome.DEEP_DARK.id : biomeId);
            }
        };
        chunk.setBiomeId(2, 11, EnumBiome.CHERRY_GROVE.id);
        assertEquals(EnumBiome.DEEP_DARK.id, chunk.getBiomeId(2, 32, 11));
        assertEquals(EnumBiome.CHERRY_GROVE.id, chunk.getBiomeId(2, 33, 11));
        chunk.initializeBiomeColumns(new byte[256]);
        assertEquals(EnumBiome.DEEP_DARK.id, chunk.getBiomeId(2, 32, 11));
        assertEquals(EnumBiome.OCEAN.id, chunk.getBiomeId(2, 33, 11));
    }

    @Test
    void intAndByteOverloadsPreserveHighBiomeIds() {
        BaseFullChunk chunk = LevelDBChunk.getEmptyChunk(0, 0);
        Level level = mock(Level.class);
        when(level.getChunk(anyInt(), anyInt(), eq(true))).thenReturn(chunk);
        doCallRealMethod().when(level).setBiomeId(anyInt(), anyInt(), anyInt());
        doCallRealMethod().when(level).setBiomeId(anyInt(), anyInt(), org.mockito.ArgumentMatchers.any(byte.class));
        doCallRealMethod().when(level).getBiomeId(anyInt(), anyInt());

        for (int i = 0; i < NEW_BIOMES.length; i++) {
            int id = NEW_BIOMES[i];
            level.setBiomeId(1 + i, 2, id);
            assertEquals(id, level.getBiomeId(1 + i, 2), "int overload id " + id);

            level.setBiomeId(3 + i, 4, (byte) id);
            assertEquals(id, level.getBiomeId(3 + i, 4), "byte overload id " + id);
        }
        level.setBiomeId(5, 6, BlockID.STONE);
        assertEquals(BlockID.STONE, level.getBiomeId(5, 6));
    }

    @Test
    void coordinatesAndNegativePositionsUseOneCellWhileLegacyWritesReplaceTheColumn() {
        Level level = mock(Level.class);
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        LevelProvider provider = mock(LevelProvider.class);
        when(provider.getLevel()).thenReturn(level);
        LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(-2, -1, provider);
        when(level.getChunk(-2, -1, true)).thenReturn(chunk);
        doCallRealMethod().when(level).setBiomeId(anyInt(), anyInt(), anyInt(), anyInt());
        doCallRealMethod().when(level).setBiomeId(anyInt(), anyInt(), anyInt());
        doCallRealMethod().when(level).getBiomeId(anyInt(), anyInt());
        doCallRealMethod().when(level).getBiomeId(anyInt(), anyInt(), anyInt());
        Vector3 pos = new Vector3(-16.2, -0.1, -2.5);
        doCallRealMethod().when(level).getBiomeId(pos);

        level.setBiomeId(-17, -3, EnumBiome.CHERRY_GROVE.id);
        level.setBiomeId(-17, -1, -3, (byte) EnumBiome.DEEP_DARK.id);
        level.setBiomeId(-17, 0, -3, EnumBiome.ICE_CAVES.id);
        assertEquals(EnumBiome.DEEP_DARK.id, level.getBiomeId(pos));
        assertEquals(EnumBiome.ICE_CAVES.id, chunk.getBiomeId(15, 0, 13));
        assertEquals(EnumBiome.CHERRY_GROVE.id, level.getBiomeId(-17, -3));
        assertEquals(EnumBiome.CHERRY_GROVE.id, level.getBiomeId(-17, 1, -3));
        level.setBiomeId(-17, -3, EnumBiome.PALE_GARDEN.id);
        for (int y : new int[]{-64, -1, 0, 1, 319}) {
            assertEquals(EnumBiome.PALE_GARDEN.id, level.getBiomeId(-17, y, -3));
        }
    }
}
