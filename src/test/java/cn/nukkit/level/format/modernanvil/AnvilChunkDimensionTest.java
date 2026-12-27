package cn.nukkit.level.format.modernanvil;

import cn.nukkit.Server;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.modernanvil.mapping.JeBlockMapper;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.ByteOrder;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.*;

/**
 * End-to-end section Y mapping with the real overworld height (-64..319), not the legacy fallback
 * dimension the provider-less constructors use.
 * <p>
 * 使用真实主世界高度（-64..319）端到端验证 section Y 映射，而不是无 provider 构造器的旧维度回退。
 */
class AnvilChunkDimensionTest {

    @Test
    void savingBorderShapesDoesNotLookUpNeighbourChunks() {
        LevelProvider provider = mock(LevelProvider.class);
        Level level = mock(Level.class);
        Server server = mock(Server.class);
        when(provider.getLevel()).thenReturn(level);
        when(level.getServer()).thenReturn(server);
        when(server.isPrimaryThread()).thenReturn(true);
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        Chunk neighbour = mock(Chunk.class);
        when(level.getChunkIfLoaded(1, 0)).thenReturn(neighbour);
        Chunk chunk = new Chunk(provider);
        chunk.setGenerated();
        ChunkSection border = new ChunkSection(0, true);
        border.setBlock(15, 5, 3, BlockID.FENCE);
        chunk.setSection(0, border);
        chunk.toFastBinary();
        verify(level, never()).getChunkIfLoaded(1, 0);
        verify(neighbour, never()).getFullBlock(0, 5, 3, 0);
    }

    @Test
    void negativeSectionYRoundTrips() throws Exception {
        LevelProvider provider = mock(LevelProvider.class);
        Level level = mock(Level.class);
        when(provider.getLevel()).thenReturn(level);
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());

        ChunkSection bottom = new ChunkSection(-4, true);
        bottom.setBlock(0, 0, 0, BlockID.STONE, 0);
        ChunkSection top = new ChunkSection(19, true);
        top.setBlock(0, 15, 0, BlockID.DIRT, 0);

        int[] biomes = new int[ChunkSection.BIOME_CELLS];
        Arrays.fill(biomes, 1);
        ListTag<CompoundTag> sections = new ListTag<>("sections");
        sections.add(bottom.toNbt(JeBlockMapper.get(), biomes));
        sections.add(top.toNbt(JeBlockMapper.get(), biomes));
        CompoundTag root = new CompoundTag()
                .putInt("DataVersion", Chunk.DATA_VERSION)
                .putInt("xPos", 0).putInt("zPos", 0)
                .putInt("yPos", -4)
                .putString("status", "minecraft:full")
                .putList(sections);

        Chunk chunk = new Chunk(provider, root);
        assertEquals(BlockID.STONE, chunk.getBlockId(0, -64, 0));
        assertEquals(BlockID.DIRT, chunk.getBlockId(0, 319, 0));

        byte[] saved = chunk.toFastBinary();
        CompoundTag reread = NBTIO.read(new ByteArrayInputStream(saved), ByteOrder.BIG_ENDIAN);
        assertEquals(-4, reread.getInt("yPos"));
        ListTag<CompoundTag> savedSections = reread.getList("sections", CompoundTag.class);
        assertEquals(2, savedSections.size());
        assertEquals(-4, savedSections.get(0).getByte("Y"));
        assertEquals(19, savedSections.get(1).getByte("Y"));

        Chunk decoded = Chunk.fromFastBinary(saved, provider);
        assertNotNull(decoded);
        assertEquals(BlockID.STONE, decoded.getBlockId(0, -64, 0));
        assertEquals(BlockID.DIRT, decoded.getBlockId(0, 319, 0));
    }

    @Test
    void negativeBiomeEditsSurviveWithoutAnyBlockSections() throws Exception {
        LevelProvider provider = mock(LevelProvider.class);
        Level level = mock(Level.class);
        when(provider.getLevel()).thenReturn(level);
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        Chunk chunk = new Chunk(provider);
        chunk.setBiomeId(2, 6, EnumBiome.PLAINS.id);
        chunk.setBiome(2, -64, 6, EnumBiome.DEEP_DARK.biome);
        chunk.setBiomeId(2, -14, 6, (byte) EnumBiome.ICE_CAVES.id);
        chunk.setBiomeId(2, 0, 6, EnumBiome.LUSH_CAVES.id);
        chunk.setBiomeId(2, 319, 6, EnumBiome.GROVE.id);
        Chunk snapshot = chunk.cloneForChunkSending();
        snapshot.setProvider(null);
        assertEquals(EnumBiome.DEEP_DARK.id, snapshot.getBiomeId(2, -64, 6));
        assertEquals(EnumBiome.GROVE.id, snapshot.getBiomeId(2, 319, 6));
        Chunk decoded = Chunk.fromFastBinary(chunk.toFastBinary(), provider);
        assertNotNull(decoded);
        assertEquals(EnumBiome.PLAINS.id, decoded.getBiomeId(2, 6));
        assertEquals(EnumBiome.DEEP_DARK.id, decoded.getBiomeId(2, -64, 6));
        assertEquals(EnumBiome.ICE_CAVES.id, decoded.getBiomeId(2, -14, 6));
        assertEquals(EnumBiome.PLAINS.id, decoded.getBiomeId(2, -13, 6));
        assertEquals(EnumBiome.LUSH_CAVES.id, decoded.getBiomeId(2, 0, 6));
        assertEquals(EnumBiome.GROVE.id, decoded.getBiomeId(2, 319, 6));
    }

    @Test
    void surfaceBiomeSamplingUsesTheColumnHeightNotItsTranspose() throws Exception {
        LevelProvider provider = mock(LevelProvider.class);
        Level level = mock(Level.class);
        when(provider.getLevel()).thenReturn(level);
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());

        // Two sections with distinct biomes: Y=-4 (world y -64..-47) is plains, Y=4 (y 64..79) is desert.
        int[] bottomBiomes = new int[ChunkSection.BIOME_CELLS];
        Arrays.fill(bottomBiomes, EnumBiome.PLAINS.getId());
        int[] surfaceBiomes = new int[ChunkSection.BIOME_CELLS];
        Arrays.fill(surfaceBiomes, EnumBiome.DESERT.getId());
        ListTag<CompoundTag> sections = new ListTag<>("sections");
        sections.add(new ChunkSection(-4, true).toNbt(JeBlockMapper.get(), bottomBiomes));
        sections.add(new ChunkSection(4, true).toNbt(JeBlockMapper.get(), surfaceBiomes));

        // Nukkit's heightMap is indexed (z << 4) | x and stores y + 1 - minY. Column (0,1) reaches the
        // desert section (129 >> 4 == 8 -> Y 4), column (1,0) stays on the bottom section.
        // Nukkit 的 heightMap 以 (z << 4) | x 索引、存 y + 1 - minY。列 (0,1) 落在沙漠段
        // （129 >> 4 == 8，即 Y=4），列 (1,0) 仍在最底层。
        short[] heights = new short[256];
        heights[(1 << 4) | 0] = 129;
        heights[(0 << 4) | 1] = 1;
        CompoundTag root = new CompoundTag()
                .putInt("DataVersion", Chunk.DATA_VERSION)
                .putInt("xPos", 0).putInt("zPos", 0)
                .putInt("yPos", -4)
                .putString("status", "minecraft:full")
                .putList(sections)
                .putCompound("Heightmaps", new CompoundTag()
                        .putLongArray("MOTION_BLOCKING", Chunk.writeHeightmap(heights)));

        Chunk chunk = new Chunk(provider, root);
        assertEquals(EnumBiome.DESERT.getId(), chunk.getBiomeId(0, 1));
        assertEquals(EnumBiome.PLAINS.getId(), chunk.getBiomeId(1, 0));
    }
}
