package cn.nukkit.level.generator.populator.impl.tree;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.block.BlockLayer;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.PopChunkManager;
import cn.nukkit.math.NukkitRandom;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 樱花、红树林、苍白橡树与斑驳森林群系必须接入对应树木播撒器并真实生成对应方块。
 * <p>
 * Cherry, mangrove, pale oak and dappled forest biomes must wire their tree populators and produce
 * the matching blocks.
 */
class NewBiomeTreePopulatorTest {

    private static final int GROUND_Y = 64;

    @BeforeAll
    static void initialize() {
        MockServer.init();
    }

    @Test
    void mangroveRootsKeepShallowWaterAndDoNotPlaceSubmergedTrunks() {
        for (int depth : new int[]{2, 4}) {
            PopChunkManager manager = new PopChunkManager(0, () -> DimensionData.LEGACY_DIMENSION);
            LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(0, 0);
            manager.setChunk(0, 0, chunk);
            for (int i = 0; i < 256; i++) {
                chunk.setBiomeId(i >> 4, i & 15, EnumBiome.MANGROVE_SWAMP.id);
                chunk.setBlock(i >> 4, GROUND_Y, i & 15, BlockID.MUD);
                for (int y = 1; y <= depth; y++) {
                    chunk.setBlock(i >> 4, GROUND_Y + y, i & 15, BlockID.STILL_WATER);
                }
            }
            EnumBiome.MANGROVE_SWAMP.biome.getPopulators().stream()
                    .filter(PopulatorTreeFeature.class::isInstance)
                    .forEach(tree -> tree.populate(manager, 0, 0, NukkitRandom.seeded(0), chunk));
            int roots = 0;
            for (int i = 0; i < 256; i++) {
                if (chunk.getBlockId(i >> 4, GROUND_Y + 1, i & 15) != BlockID.MANGROVE_ROOTS) continue;
                assertEquals(BlockID.STILL_WATER, chunk.getBlockId(i >> 4, GROUND_Y + 1, i & 15, BlockLayer.WATERLOGGED));
                roots++;
            }
            assertEquals(depth == 2, roots > 0);
        }
    }

    @Test
    void biomePopulatorsProduceMatchingTreeSpecies() {
        assertTree(EnumBiome.CHERRY_GROVE, BlockID.CHERRY_LOG, Set.of(BlockID.CHERRY_LEAVES));
        assertTree(EnumBiome.PALE_GARDEN, BlockID.PALE_OAK_LOG, Set.of(BlockID.PALE_OAK_LEAVES));
        assertTree(EnumBiome.MANGROVE_SWAMP, BlockID.MANGROVE_LOG, Set.of(BlockID.MANGROVE_LEAVES));
        assertTree(EnumBiome.DAPPLED_FOREST, BlockID.POPLAR_LOG, Set.of(
                BlockID.ORANGE_POPLAR_LEAVES, BlockID.RED_POPLAR_LEAVES, BlockID.YELLOW_POPLAR_LEAVES));
    }

    private static void assertTree(EnumBiome biome, int logId, Set<Integer> leafIds) {
        PopulatorTreeFeature populator = biome.biome.getPopulators().stream()
                .filter(PopulatorTreeFeature.class::isInstance)
                .map(PopulatorTreeFeature.class::cast)
                .findFirst()
                .orElse(null);
        assertNotNull(populator, biome + " must wire PopulatorTreeFeature");

        FullChunk chunk = mock(FullChunk.class);
        when(chunk.getBiomeId(anyInt(), anyInt())).thenReturn(biome.id);
        boolean foundLog = false;
        boolean foundLeaf = false;
        for (long seed = 0; seed < 16 && !(foundLog && foundLeaf); seed++) {
            World world = new World();
            populator.populate(world.manager, 0, 0, new NukkitRandom(seed), chunk);
            foundLog |= world.ids.containsValue(logId);
            foundLeaf |= world.ids.values().stream().anyMatch(leafIds::contains);
        }
        assertTrue(foundLog, biome + " must place log " + logId);
        assertTrue(foundLeaf, biome + " must place matching leaves");
        assertFalse(biome.biome.getPopulators().isEmpty());
    }

    /** 最小平坦草地世界，记录树生成写入的方块。 */
    private static final class World {
        private final Map<Cell, Integer> ids = new HashMap<>();
        private final ChunkManager manager = mock(ChunkManager.class);

        private World() {
            when(manager.getBlockIdAt(anyInt(), anyInt(), anyInt())).thenAnswer(invocation -> {
                Cell cell = cell(invocation);
                if (this.ids.containsKey(cell)) {
                    return this.ids.get(cell);
                }
                return cell.y() == GROUND_Y ? BlockID.GRASS : BlockID.AIR;
            });
            when(manager.getBlockDataAt(anyInt(), anyInt(), anyInt())).thenReturn(0);
            when(manager.getMinBlockY()).thenReturn(0);
            when(manager.getMaxBlockY()).thenReturn(255);
            org.mockito.Mockito.doAnswer(invocation -> {
                this.ids.put(cell(invocation), invocation.getArgument(3));
                return null;
            }).when(manager).setBlockAt(anyInt(), anyInt(), anyInt(), anyInt(), anyInt());
            org.mockito.Mockito.doAnswer(invocation -> {
                this.ids.put(cell(invocation), invocation.getArgument(3));
                return null;
            }).when(manager).setBlockIdAt(anyInt(), anyInt(), anyInt(), anyInt());
        }

        private static Cell cell(org.mockito.invocation.InvocationOnMock invocation) {
            return new Cell(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2));
        }
    }

    private record Cell(int x, int y, int z) {
    }
}
