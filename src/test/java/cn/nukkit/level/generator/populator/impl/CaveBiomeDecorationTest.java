package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.block.BlockPointedDripstone;
import cn.nukkit.block.properties.enums.DripstoneThickness;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.ChunkRandom;
import cn.nukkit.level.generator.PopChunkManager;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.scheduler.ServerScheduler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/**
 * 洞穴群系的岩体与装饰。每个用例都从实心岩石开始，中间挖出一个大厅。
 * <p>
 * Rock and decoration of cave biomes. Each case starts from solid rock with a hall dug through the middle.
 */
class CaveBiomeDecorationTest {
    private static final int FLOOR = 11, CEILING = 18, CHUNKS = 24;
    private static final Set<Integer> HANGING = Set.of(BlockID.CAVE_VINES, BlockID.CAVE_VINES_BODY_WITH_BERRIES,
            BlockID.CAVE_VINES_HEAD_WITH_BERRIES, BlockID.SPORE_BLOSSOM, BlockID.GLOW_LICHEN, BlockID.SCULK_VEIN);
    private static final Set<Integer> STANDING = Set.of(BlockID.TALL_GRASS, BlockID.MOSS_CARPET, BlockID.AZALEA,
            BlockID.FLOWERING_AZALEA, BlockID.BIG_DRIPLEAF, BlockID.SCULK_SENSOR, BlockID.SCULK_SHRIEKER,
            BlockID.ICE_CRYSTAL, BlockID.SNOW_LAYER);

    private static LevelProvider provider;
    private static ServerScheduler scheduler;

    @BeforeAll
    static void init() {
        MockServer.init();
        scheduler = mock(ServerScheduler.class);
        when(Server.getInstance().getScheduler()).thenReturn(scheduler);
        Level level = mock(Level.class);
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        when(level.getMinBlockY()).thenReturn(-64);
        when(level.getMaxBlockY()).thenReturn(319);
        provider = mock(LevelProvider.class);
        when(provider.getLevel()).thenReturn(level);
        when(provider.getMinBlockY()).thenReturn(-64);
        when(provider.getMaxBlockY()).thenReturn(319);
    }

    @AfterAll
    static void resetScheduler() {
        when(Server.getInstance().getScheduler()).thenReturn(null);
    }

    private static FullChunk hall(int chunkX, EnumBiome biome) {
        FullChunk chunk = LevelDBChunk.getEmptyChunk(chunkX, 0, provider);
        for (int i = 0; i < 256; i++) {
            for (int y = -64; y < 60; y++) {
                chunk.setBlockId(i >> 4, y, i & 15, y < 0 ? BlockID.DEEPSLATE : BlockID.STONE);
                chunk.setBiomeId(i >> 4, y, i & 15, biome.id);
            }
            for (int y = FLOOR; y <= CEILING; y++) chunk.setBlockId(i >> 4, y, i & 15, BlockID.AIR);
            if (biome == EnumBiome.DEEP_DARK) chunk.setBlockId(i >> 4, FLOOR - 1, i & 15, BlockID.SCULK);
        }
        return chunk;
    }

    private static PopChunkManager world() {
        return new PopChunkManager(7, DimensionEnum.OVERWORLD::getDimensionData);
    }

    private static Map<Integer, Integer> decorate(EnumBiome biome) {
        Map<Integer, Integer> blocks = new HashMap<>();
        PopulatorCaveDecoration decoration = new PopulatorCaveDecoration();
        for (int chunkX = 0; chunkX < CHUNKS; chunkX++) {
            FullChunk chunk = hall(chunkX, biome);
            decoration.populate(world(), chunkX, 0, new ChunkRandom(7, chunkX, 0), chunk);
            for (int i = 0; i < 256; i++) {
                for (int y = FLOOR - 4; y <= CEILING + 3; y++) {
                    int block = chunk.getBlockId(i >> 4, y, i & 15);
                    blocks.merge(block, 1, Integer::sum);
                    checkSupport(chunk, i >> 4, y, i & 15, block);
                }
            }
        }
        return blocks;
    }

    private static void checkSupport(FullChunk chunk, int x, int y, int z, int block) {
        int above = chunk.getBlockId(x, y + 1, z), below = chunk.getBlockId(x, y - 1, z);
        String at = Block.get(block).getName() + " at " + x + ", " + y + ", " + z;
        if (HANGING.contains(block)) {
            assertTrue(Block.solidState(above) == 1 || above == BlockID.CAVE_VINES
                    || above == BlockID.CAVE_VINES_BODY_WITH_BERRIES, at);
        } else if (STANDING.contains(block)) {
            assertTrue(Block.solidState(below) == 1 || below == BlockID.BIG_DRIPLEAF, at);
        } else if (block == BlockID.STILL_WATER) {
            assertEquals(BlockID.AIR, above, at);
            assertEquals(1, Block.solidState(below), at);
            for (int[] side : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int next = chunk.getBlockId(x + side[0], y, z + side[1]);
                assertTrue(next == BlockID.STILL_WATER || Block.solidState(next) == 1, at + " leaks");
            }
        }
    }

    @Test
    void lushCavesGrowPlantsOnMossAndHoldClosedPools() {
        var blocks = decorate(EnumBiome.LUSH_CAVES);
        assertContains(blocks, BlockID.MOSS_BLOCK, BlockID.MOSS_CARPET, BlockID.TALL_GRASS, BlockID.AZALEA,
                BlockID.FLOWERING_AZALEA, BlockID.BIG_DRIPLEAF, BlockID.CAVE_VINES, BlockID.CAVE_VINES_HEAD_WITH_BERRIES,
                BlockID.SPORE_BLOSSOM, BlockID.STILL_WATER, BlockID.CLAY_BLOCK);
    }

    @Test
    void theDeepDarkHoldsSculkThatListensAndCalls() {
        clearInvocations(scheduler);
        var blocks = decorate(EnumBiome.DEEP_DARK);
        assertContains(blocks, BlockID.SCULK, BlockID.SCULK_VEIN, BlockID.SCULK_SENSOR, BlockID.SCULK_SHRIEKER,
                BlockID.SCULK_CATALYST);
        // 感测体与尖啸体没有方块实体就不会响应振动。Without their block entities these two never react to vibrations.
        verify(scheduler, times(blocks.get(BlockID.SCULK_SENSOR) + blocks.get(BlockID.SCULK_SHRIEKER)))
                .scheduleDelayedTask(any(), any(BlockActorSpawnTask.class), anyInt());
    }

    @Test
    void sulfurAndIceCavesGrowTheirOwnSpikes() {
        assertContains(decorate(EnumBiome.SULFUR_CAVES), BlockID.SULFUR_SPIKE, BlockID.POTENT_SULFUR, BlockID.STILL_WATER);
        assertContains(decorate(EnumBiome.ICE_CAVES), BlockID.ICICLE, BlockID.ICE_CRYSTAL, BlockID.SNOW_LAYER, BlockID.PACKED_ICE);
    }

    @Test
    void speleothemsTaperFromTheirBaseToATip() {
        FullChunk chunk = hall(0, EnumBiome.DRIPSTONE_CAVES);
        new PopulatorCaveDecoration().populate(world(), 0, 0, new ChunkRandom(7, 0, 0), chunk);
        int columns = 0;
        for (int i = 0; i < 256; i++) {
            int x = i >> 4, z = i & 15;
            if (chunk.getBlockId(x, CEILING, z) != BlockID.POINTED_DRIPSTONE) continue;
            columns++;
            assertEquals(BlockID.DRIPSTONE_BLOCK, chunk.getBlockId(x, CEILING + 1, z));
            int y = CEILING;
            DripstoneThickness last = null;
            while (y >= FLOOR && chunk.getBlockId(x, y, z) == BlockID.POINTED_DRIPSTONE) {
                var segment = (BlockPointedDripstone) Block.get(BlockID.POINTED_DRIPSTONE, chunk.getBlockData(x, y, z));
                if (!segment.isHanging()) break;
                DripstoneThickness thickness = segment.getThickness();
                if (last == DripstoneThickness.FRUSTUM) {
                    assertTrue(thickness == DripstoneThickness.TIP || thickness == DripstoneThickness.MERGE);
                } else {
                    assertTrue(last == null || last == DripstoneThickness.BASE || last == DripstoneThickness.MIDDLE, "after " + last);
                }
                last = thickness;
                y--;
            }
            assertTrue(last == DripstoneThickness.TIP || last == DripstoneThickness.MERGE, "blunt end: " + last);
        }
        assertTrue(columns > 5, "stalactites: " + columns);
    }

    @ParameterizedTest
    @EnumSource(value = EnumBiome.class, names = {"ICE_CAVES", "SULFUR_CAVES"})
    void ownRockReplacesStoneButLeavesPocketsForOres(EnumBiome biome) {
        PopulatorCaveStone rock = new PopulatorCaveStone();
        Map<Integer, Integer> blocks = new HashMap<>();
        for (int chunkX = 0; chunkX < 4; chunkX++) {
            FullChunk chunk = hall(chunkX, biome);
            chunk.setBlockId(3, 30, 3, BlockID.COBBLESTONE);
            rock.populate(world(), chunkX, 0, new ChunkRandom(7, chunkX, 0), chunk);
            assertEquals(BlockID.COBBLESTONE, chunk.getBlockId(3, 30, 3));
            for (int i = 0; i < 256; i++) {
                for (int y = -40; y < 40; y++) blocks.merge(chunk.getBlockId(i >> 4, y, i & 15), 1, Integer::sum);
            }
        }
        int main = blocks.get(biome == EnumBiome.ICE_CAVES ? BlockID.PACKED_ICE : BlockID.SULFUR);
        int second = blocks.get(biome == EnumBiome.ICE_CAVES ? BlockID.CALCITE : BlockID.CINNABAR);
        int stone = blocks.getOrDefault(BlockID.STONE, 0) + blocks.getOrDefault(BlockID.DEEPSLATE, 0);
        assertTrue(main > second && second > stone && stone > 0, main + ", " + second + ", " + stone);
    }

    @Test
    void cavesHighUpInMountainsAreDecorated() {
        FullChunk chunk = LevelDBChunk.getEmptyChunk(0, 0, provider);
        for (int i = 0; i < 256; i++) {
            for (int y = -64; y < 200; y++) chunk.setBlockId(i >> 4, y, i & 15, y >= 150 && y <= 157 ? BlockID.AIR : BlockID.STONE);
            for (int y = 140; y < 170; y++) chunk.setBiomeId(i >> 4, y, i & 15, EnumBiome.LUSH_CAVES.id);
        }
        new PopulatorCaveDecoration().populate(world(), 0, 0, new ChunkRandom(7, 0, 0), chunk);
        int moss = 0;
        for (int i = 0; i < 256; i++) for (int y = 140; y < 160; y++) if (chunk.getBlockId(i >> 4, y, i & 15) == BlockID.MOSS_BLOCK) moss++;
        assertTrue(moss > 20, moss + " blocks of moss");
    }

    @Test
    void chunksWithoutCaveBiomesStayUntouched() {
        FullChunk chunk = hall(0, EnumBiome.PLAINS);
        new PopulatorCaveStone().populate(world(), 0, 0, new ChunkRandom(7, 0, 0), chunk);
        new PopulatorCaveDecoration().populate(world(), 0, 0, new ChunkRandom(7, 0, 0), chunk);
        for (int i = 0; i < 256; i++) {
            for (int y = -64; y < 60; y++) {
                int expected = y >= FLOOR && y <= CEILING ? BlockID.AIR : y < 0 ? BlockID.DEEPSLATE : BlockID.STONE;
                assertEquals(expected, chunk.getBlockId(i >> 4, y, i & 15));
            }
        }
    }

    private static void assertContains(Map<Integer, Integer> blocks, int... expected) {
        String missing = Arrays.stream(expected).filter(id -> !blocks.containsKey(id))
                .mapToObj(id -> Block.get(id).getName()).collect(Collectors.joining(", "));
        assertTrue(missing.isEmpty(), "missing: " + missing);
    }
}
