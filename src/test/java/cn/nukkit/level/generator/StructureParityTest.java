package cn.nukkit.level.generator;

import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.populator.overworld.PopulatorDesertWell;
import cn.nukkit.level.generator.populator.overworld.PopulatorDungeon;
import cn.nukkit.level.generator.populator.overworld.PopulatorVillage;
import cn.nukkit.level.generator.structure.VillagePieces;
import cn.nukkit.level.generator.structure.data.JigsawTemplates;
import cn.nukkit.level.generator.template.ReadOnlyLegacyStructureTemplate;
import cn.nukkit.level.generator.template.ReadableStructureTemplate;
import cn.nukkit.level.generator.template.StructurePlaceSettings;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.IntTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.scheduler.ServerScheduler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/**
 * 结构参数对齐：模板坐标换算、地牢/沙漠井的 Y 范围、村庄雪原变体。
 * <p>
 * Structure parameter parity: template coordinates, dungeon/desert well Y range, snowy village variant.
 */
class StructureParityTest {

    private static final int MIN_Y = -64;
    private static final int MAX_Y = 319;
    private static final int Y_BOUND = MAX_Y - MIN_Y + 1;

    @BeforeAll
    static void initializeServer() {
        MockServer.init();
    }

    @Test
    void placeInChunkWithOffsetWrapsBlocksToChunkSpace() {
        ReadableStructureTemplate template = template(new int[]{0, 0, 0}, new int[]{17, 5, 18});
        FullChunk chunk = chunk();

        // (35, 70, 50) 属于区块 (2, 3)：(35 + 0) & 0xf = 3, (50 + 0) & 0xf = 2。
        // (35, 70, 50) belongs to chunk (2, 3): (35 + 0) & 0xf = 3, (50 + 0) & 0xf = 2.
        template.placeInChunk(chunk, new NukkitRandom(1), new BlockVector3(35, 70, 50), 100, null);

        verify(chunk).setBlock(3, 70, 2, BlockID.STONE, 0);
        verify(chunk).setBlock(4, 75, 4, BlockID.STONE, 0);
    }

    @Test
    void placeInChunkKeepsAlignedCallersInPlace() {
        ReadableStructureTemplate template = template(new int[]{0, 0, 0}, new int[]{3, 4, 5});
        FullChunk chunk = chunk();

        // 化石/沉船按区块对齐绝对坐标调用，落点不应偏移。
        // Fossil/shipwreck pass ChunkPos*16, so the landing position must stay unchanged.
        template.placeInChunk(chunk, new NukkitRandom(1), new BlockVector3(32, 64, 48), 100, null);

        verify(chunk).setBlock(0, 64, 0, BlockID.STONE, 0);
        verify(chunk).setBlock(3, 68, 5, BlockID.STONE, 0);
    }

    @Test
    void aggregateTemplateRetainsBlockEntityCallbacks() {
        Server server = MockServer.get();
        when(server.getScheduler()).thenReturn(mock(ServerScheduler.class));
        FullChunk chunk = chunk();
        ReadableStructureTemplate template = new ReadOnlyLegacyStructureTemplate()
                .load(JigsawTemplates.require("igloo/bottom"));
        List<CompoundTag> callbacks = new ArrayList<>();

        template.placeInChunk(chunk, new NukkitRandom(1), new BlockVector3(0, 64, 0),
                new StructurePlaceSettings().setBlockActorProcessor(callbacks::add));

        assertEquals(8, callbacks.size());
        assertEquals(3, callbacks.stream().filter(nbt -> "StructureBlock".equals(nbt.getString("id"))).count());
        verify(chunk, never()).setBlock(anyInt(), anyInt(), anyInt(), eq(BlockID.STRUCTURE_BLOCK), anyInt());
    }

    @Test
    void dungeonSamplesYFromProviderRangeAndKeepsEightAttempts() {
        FullChunk chunk = mock(FullChunk.class);

        TestChunkManager low = new TestChunkManager((x, y, z) -> BlockID.STONE);
        ScriptedRandom lowRandom = new ScriptedRandom(1, 0);
        new PopulatorDungeon().populate(low, 0, 0, lowRandom, chunk);

        assertEquals(8L, lowRandom.count(Y_BOUND), "dungeon attempts per chunk");
        assertEquals(16L, lowRandom.count(16), "x/z samples per attempt");
        assertEquals(MIN_Y - 1, low.minReadY(), "provider min Y must be sampled");

        TestChunkManager high = new TestChunkManager((x, y, z) -> BlockID.STONE);
        ScriptedRandom highRandom = new ScriptedRandom(1, Y_BOUND - 1);
        new PopulatorDungeon().populate(high, 0, 0, highRandom, chunk);

        assertEquals(MAX_Y + 4, high.maxReadY(), "provider max Y must be sampled");
        assertTrue(high.readYs().stream().allMatch(y -> y >= MIN_Y - 1 && y <= MAX_Y + 4));
    }

    @Test
    void dungeonCarvesUnsupportedCellsBelowZero() {
        FullChunk chunk = chunk();
        Server server = MockServer.get();
        when(server.getScheduler()).thenReturn(mock(ServerScheduler.class));

        // 地牢中心 (8, -64, 8)，外框 7×7；24 个边缘列中只留 3 列上方通风，使 t=3 通过筛选。
        // Dungeon centre (8, -64, 8) with a 7x7 shell; only 3 of the 24 edge columns have air above, so t=3 passes.
        long[] openRoof = {key(5, -63, 8), key(11, -63, 8), key(8, -63, 5)};
        TestChunkManager level = new TestChunkManager((x, y, z) -> {
            if (y <= -66) {
                return BlockID.AIR;
            }
            for (long open : openRoof) {
                if (open == key(x, y, z)) {
                    return BlockID.AIR;
                }
            }
            return BlockID.STONE;
        });

        new PopulatorDungeon().populate(level, 0, 0, new ScriptedRandom(1, 0), chunk);

        assertTrue(level.wrote(-65, BlockID.AIR), "cells without support below must be carved out below Y=0");
    }

    @Test
    void desertWellNoLongerSkipsHighTerrain() {
        FullChunk chunk = mock(FullChunk.class);
        when(chunk.getBiomeId(7, 7)).thenReturn(EnumBiome.DESERT.id);
        when(chunk.getHighestBlockAt(5, 5)).thenReturn(150);

        TestChunkManager level = new TestChunkManager((x, y, z) ->
            y == 150 && x == 5 && z == 5 ? BlockID.SAND : y <= 149 ? BlockID.STONE : BlockID.AIR);
        NukkitRandom random = new NukkitRandom(1) {
            @Override
            public int nextBoundedInt(int bound) {
                return bound == 500 ? 0 : 5;
            }
        };

        new PopulatorDesertWell().populate(level, 0, 0, random, chunk);

        assertEquals(BlockID.WATER, level.getBlockIdAt(5, 150, 5), "desert well must not skip terrain above Y=128");
    }

    @Test
    void villageVariantFollowsEntryBiome() {
        ChunkManager level = mock(ChunkManager.class);
        BaseFullChunk centre = mock(BaseFullChunk.class);
        when(level.getChunk(0, 0)).thenReturn(centre);
        when(centre.getBiomeId(2, 2)).thenReturn(EnumBiome.PLAINS.id);

        assertVillageType(level, EnumBiome.ICE_PLAINS.id, PopulatorVillage.Type.COLD);
        assertVillageType(level, EnumBiome.COLD_TAIGA.id, PopulatorVillage.Type.COLD);
        assertVillageType(level, EnumBiome.DESERT.id, PopulatorVillage.Type.DESERT);
        assertVillageType(level, EnumBiome.SAVANNA.id, PopulatorVillage.Type.SAVANNA);
        assertVillageType(level, EnumBiome.TAIGA.id, PopulatorVillage.Type.TAIGA);
        assertVillageType(level, EnumBiome.PLAINS.id, PopulatorVillage.Type.PLAINS);
        assertVillageType(level, EnumBiome.MEADOW.id, PopulatorVillage.Type.PLAINS);
        assertVillageType(level, EnumBiome.SUNFLOWER_PLAINS.id, PopulatorVillage.Type.PLAINS);

        verify(centre, never()).getBiomeId(anyInt(), anyInt());
    }

    private static void assertVillageType(ChunkManager level, int biome, PopulatorVillage.Type expected) {
        NukkitRandom random = new NukkitRandom(1);
        VillagePieces.StartPiece piece = new VillagePieces.StartPiece(level, 0, random, 2, 2, biome,
            VillagePieces.getStructureVillageWeightedPieceList(random, 0), 0);

        assertEquals(expected, piece.getVillageType(), "biome " + biome);
    }

    private static FullChunk chunk() {
        FullChunk chunk = mock(FullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        when(chunk.getProvider()).thenReturn(provider);
        when(provider.getLevel()).thenReturn(mock(Level.class));
        return chunk;
    }

    private static ReadableStructureTemplate template(int[]... blocks) {
        ListTag<CompoundTag> palette = new ListTag<>("palette");
        palette.add(new CompoundTag().putInt("id", BlockID.STONE).putInt("meta", 0));

        ListTag<CompoundTag> entries = new ListTag<>("blocks");
        int maxX = 1;
        int maxY = 1;
        int maxZ = 1;
        for (int[] block : blocks) {
            ListTag<IntTag> pos = new ListTag<>("pos");
            pos.add(new IntTag("", block[0])).add(new IntTag("", block[1])).add(new IntTag("", block[2]));
            entries.add(new CompoundTag().putList(pos).putInt("state", 0));
            maxX = Math.max(maxX, block[0] + 1);
            maxY = Math.max(maxY, block[1] + 1);
            maxZ = Math.max(maxZ, block[2] + 1);
        }

        ListTag<IntTag> size = new ListTag<>("size");
        size.add(new IntTag("", maxX)).add(new IntTag("", maxY)).add(new IntTag("", maxZ));

        CompoundTag root = new CompoundTag();
        root.putList(size);
        root.putList(palette);
        root.putList(entries);
        return new ReadOnlyLegacyStructureTemplate().load(root);
    }

    private static long key(int x, int y, int z) {
        return ((long) x & 0xfffff) << 40 | ((long) y & 0xfffff) << 20 | ((long) z & 0xfffff);
    }

    @FunctionalInterface
    private interface BlockSource {
        int idAt(int x, int y, int z);
    }

    /**
     * 记录读写的最小 ChunkManager：Y 不在 -64..319 之外被截断，便于观察负 Y。
     * <p>
     * Minimal recording ChunkManager that keeps out-of-range Y instead of clamping, so negative Y stays observable.
     */
    private static final class TestChunkManager extends SimpleChunkManager {
        private final BlockSource source;
        private final Map<Long, Integer> overrides = new HashMap<>();
        private final List<Integer> readYs = new ArrayList<>();
        private final List<int[]> writes = new ArrayList<>();

        TestChunkManager(BlockSource source) {
            super(0);
            this.source = source;
        }

        @Override
        public int getBlockIdAt(int x, int y, int z, int layer) {
            this.readYs.add(y);
            Integer overridden = this.overrides.get(key(x, y, z));
            return overridden == null ? this.source.idAt(x, y, z) : overridden;
        }

        @Override
        public boolean setBlockAtLayer(int x, int y, int z, int layer, int id, int data) {
            this.writes.add(new int[]{x, y, z, id});
            this.overrides.put(key(x, y, z), id);
            return true;
        }

        @Override
        public BaseFullChunk getChunk(int chunkX, int chunkZ) {
            return null;
        }

        @Override
        public void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk) {
            throw new UnsupportedOperationException("test chunk manager has no chunk storage");
        }

        @Override
        public int getMinBlockY() {
            return MIN_Y;
        }

        @Override
        public int getMaxBlockY() {
            return MAX_Y;
        }

        int minReadY() {
            return this.readYs.stream().mapToInt(Integer::intValue).min().orElseThrow();
        }

        int maxReadY() {
            return this.readYs.stream().mapToInt(Integer::intValue).max().orElseThrow();
        }

        List<Integer> readYs() {
            return this.readYs;
        }

        boolean wrote(int y, int id) {
            return this.writes.stream().anyMatch(write -> write[1] == y && write[3] == id);
        }
    }

    /**
     * Y 采样固定为 min + offset（bound 为 384 时），其余取值固定 0 以保证可重复。
     * <p>
     * Y sampling is pinned to min + offset for bound 384; every other bound returns 0 so runs repeat.
     */
    private static final class ScriptedRandom extends NukkitRandom {
        private final int yOffset;
        private final List<Integer> bounds = new ArrayList<>();

        ScriptedRandom(long seed, int yOffset) {
            super(seed);
            this.yOffset = yOffset;
        }

        @Override
        public int nextBoundedInt(int bound) {
            this.bounds.add(bound);
            return bound == Y_BOUND ? this.yOffset : 0;
        }

        long count(int bound) {
            return this.bounds.stream().filter(candidate -> candidate == bound).count();
        }
    }
}
