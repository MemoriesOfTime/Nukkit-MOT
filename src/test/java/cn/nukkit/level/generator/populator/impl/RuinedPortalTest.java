package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.inventory.InventoryType;
import cn.nukkit.item.Item;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.level.generator.loot.RuinedPortalChest;
import cn.nukkit.level.generator.structure.data.JigsawTemplates;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.ChunkVector2;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.ServerScheduler;
import cn.nukkit.utils.MainLogger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.mockito.Mockito.same;

/**
 * 废弃传送门：候选区块散布、模板放置与后处理、战利品表。
 * <p>
 * Ruined portal: random-spread candidate chunks, template placement and post-processing, loot table.
 */
class RuinedPortalTest {

    private static final PopulatorRuinedPortal.RegionRule RULE = PopulatorRuinedPortal.OVERWORLD_RULE;
    private static final long SEED = 20240521L;
    private static final int SCAN_RADIUS = 6;

    private Level level;
    private LevelProvider provider;
    private ServerScheduler scheduler;

    @BeforeAll
    static void initializeServer() {
        MockServer.init();
    }

    @AfterAll
    static void restoreScheduler() {
        when(MockServer.get().getScheduler()).thenReturn((ServerScheduler) null);
    }

    @BeforeEach
    void setUp() {
        MockServer.init();
        this.level = mock(Level.class);
        when(this.level.getMinBlockY()).thenReturn(-64);
        when(this.level.getMaxBlockY()).thenReturn(319);
        when(this.level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        this.provider = mock(LevelProvider.class);
        when(this.provider.getLevel()).thenReturn(this.level);
        when(this.provider.getMinBlockY()).thenReturn(-64);
        when(this.provider.getMaxBlockY()).thenReturn(319);
        this.scheduler = mock(ServerScheduler.class);
        when(MockServer.get().getScheduler()).thenReturn(this.scheduler);
    }

    /**
     * 原始触发路径：跨入 +X/+Z 的邻块只 generated 时不得写入；该邻块随后 population 完成才落方块，
     * 并对覆盖区块请求补光。
     * <p>
     * The original trigger path: a +X/+Z neighbour that is only generated must not receive writes;
     * blocks land after that neighbour is populated, and the covered chunks are relit.
     */
    @Test
    void waitsForTheFootprintPopulationBeforePlacingAcrossChunks() {
        long seed = 0;
        ChunkVector2 chunk = null;
        for (; seed < 128 && chunk == null; seed++) {
            for (int i = 0; i < 13 * 13; i++) {
                ChunkVector2 candidate = new ChunkVector2(-SCAN_RADIUS + i % 13, -SCAN_RADIUS + i / 13);
                if (PopulatorRuinedPortal.isCandidateChunk(seed, candidate, RULE)) {
                    chunk = candidate;
                    break;
                }
            }
        }
        assertNotNull(chunk, "no candidate chunk in the scan window");

        final long worldSeed = seed - 1;
        final TestWorld world = new TestWorld(this.provider, worldSeed, Terrain.PLAINS);
        when(this.level.getProvider()).thenReturn(this.provider);
        doCallRealMethod().when(this.level).runGenerationCallbacks(any(Runnable.class));
        when(this.level.getGenerator()).thenReturn(mock(cn.nukkit.level.generator.Generator.class));
        when(this.level.getSeed()).thenReturn(worldSeed);
        doAnswer(invocation -> true).when(this.level).populateChunk(anyInt(), anyInt());
        when(this.level.getChunkIfLoaded(anyInt(), anyInt()))
                .thenAnswer(invocation -> world.chunks.get(Level.chunkHash(
                        invocation.getArgument(0), invocation.getArgument(1))));
        doAnswer(invocation -> {
            java.util.function.Consumer<Boolean> finished = invocation.getArgument(3);
            if (finished != null) {
                finished.accept(true);
            }
            return true;
        }).when(this.level).tryScheduleStructureRelight(anyInt(), anyInt(), any(), any());
        doAnswer(invocation -> world.getChunk(invocation.getArgument(0), invocation.getArgument(1)))
                .when(this.provider).getLoadedChunk(anyInt(), anyInt());
        doAnswer(invocation -> world.getChunk(invocation.getArgument(0), invocation.getArgument(1)))
                .when(this.provider).getChunk(anyInt(), anyInt(), eq(true));

        List<Runnable> populationRetries = new ArrayList<>();
        doAnswer(invocation -> {
            populationRetries.add(invocation.getArgument(1));
            return null;
        }).when(this.scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), any(Runnable.class), eq(5));
        List<Runnable> relights = new ArrayList<>();
        doAnswer(invocation -> {
            relights.add(invocation.getArgument(1));
            return null;
        }).when(this.scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), any(Runnable.class), eq(20));

        FullChunk center = world.getChunk(chunk.getX(), chunk.getZ());
        new PopulatorRuinedPortal().populate(world, chunk.getX(), chunk.getZ(), new NukkitRandom(worldSeed), center);

        assertEquals(0, world.countInChunks(BlockID.NETHERRACK), "generated-only footprint chunks must stay untouched");
        assertEquals(0, world.countInChunks(BlockID.CHEST), "no chest may be created before the gate opens");
        assertEquals(1, populationRetries.size(), "the gate must wait for the footprint's population");

        // 等待期间区块被卸载：旧实现回调用捕获的 FullChunk.getProvider() 会 NPE
        // The chunk unloads while the gate waits: the old callback would NPE on the captured FullChunk.getProvider()
        center.setProvider(null);
        for (BaseFullChunk footprintChunk : world.chunks.values()) {
            footprintChunk.setPopulated();
        }
        populationRetries.get(0).run();

        assertTrue(world.countInChunks(BlockID.NETHERRACK) > 0, "the deferred write must place the portal");
        verify(this.scheduler, atLeastOnce()).scheduleDelayedTask(
                eq(InternalPlugin.INSTANCE), any(BlockActorSpawnTask.class), eq(2));
        assertEquals(1, relights.size(), "the deferred write must schedule the footprint relight");
        relights.get(0).run();

        for (BaseFullChunk footprintChunk : world.chunks.values()) {
            verify(this.level).tryScheduleStructureRelight(
                    eq(footprintChunk.getX()), eq(footprintChunk.getZ()), same(footprintChunk), any());
        }
    }

    @Test
    void ruinedPortalChestFillsAllChestSlots() {
        ListTag<CompoundTag> items = new ListTag<>("Items");
        RuinedPortalChest.get().create(items, new NukkitRandom(SEED));

        assertEquals(InventoryType.CHEST.getDefaultSize(), items.size());
        assertTrue(items.getAll().stream().anyMatch(tag -> tag.getShort("id") != BlockID.AIR),
                "the loot table must produce at least one non-empty slot");
    }

    /**
     * 取不到地表区块时必须放弃整座传送门并告警，不能继续按错误高度写一半再抛异常。
     * <p>
     * A missing surface chunk must abandon the whole portal with a warning instead of continuing at a
     * wrong Y and leaving a half-written structure.
     */
    @Test
    void missingSurfaceChunkSkipsTheWholePortal() {
        ChunkVector2 chunk = null;
        long seed = 0;
        for (; seed < 128 && chunk == null; seed++) {
            for (int i = 0; i < 13 * 13; i++) {
                ChunkVector2 candidate = new ChunkVector2(-SCAN_RADIUS + i % 13, -SCAN_RADIUS + i / 13);
                if (PopulatorRuinedPortal.isCandidateChunk(seed, candidate, RULE)) {
                    chunk = candidate;
                    break;
                }
            }
        }
        assertNotNull(chunk, "no candidate chunk in the scan window");
        final long worldSeed = seed - 1;

        MissingSurfaceWorld world = new MissingSurfaceWorld(this.provider, worldSeed);
        FullChunk center = LevelDBChunk.getEmptyChunk(chunk.getX(), chunk.getZ(), this.provider);
        MainLogger logger = (MainLogger) MockServer.get().getLogger();
        new PopulatorRuinedPortal().populate(world, chunk.getX(), chunk.getZ(), new NukkitRandom(worldSeed), center);

        assertTrue(world.writes.isEmpty(), "no block may be written without a surface height");
        verify(logger).warning(argThat(message -> message != null && message.contains("surface chunk is unavailable")));
    }

    /**
     * 高于 255 的方块 id 不能直接当物品 id 用：461/477 在物品表里分别是热带鱼和甜浆果。
     * <p>
     * Block ids above 255 are not item ids: 461 and 477 are clownfish and sweet berries in the
     * item table, so bell and lodestone must be written through their block-item form.
     */
    @Test
    void blockLootUsesRealItemIds() {
        // 内存里的 ShortTag 保存写盘时的无符号 16 位值（负的方块物品 id 会变成 65330/65314）
        // In-memory ShortTags keep the unsigned 16-bit value written to disk (negative block-item
        // ids become 65330/65314); 461/477 are the buggy raw block ids.
        int bell = Item.getBlockItem(BlockID.BELL).getId() & 0xFFFF;
        int lodestone = Item.getBlockItem(BlockID.LODESTONE).getId() & 0xFFFF;
        boolean sawBell = false;
        boolean sawLodestone = false;
        for (long seed = 0; seed < 1024; seed++) {
            ListTag<CompoundTag> items = new ListTag<>("Items");
            RuinedPortalChest.get().create(items, new NukkitRandom(seed));
            for (CompoundTag item : items.getAll()) {
                int id = item.getShort("id");
                assertNotEquals(BlockID.BELL, id, "bell became clownfish at seed " + seed);
                assertNotEquals(BlockID.LODESTONE, id, "lodestone became sweet berries at seed " + seed);
                sawBell |= id == bell;
                sawLodestone |= id == lodestone;
            }
        }
        assertTrue(sawBell, "no bell in 1024 seeds");
        assertTrue(sawLodestone, "no lodestone in 1024 seeds");
    }

    @Test
    void templateContainerExposesAllRuinedPortalPieces() {
        long pieces = JigsawTemplates.names().stream()
                .filter(name -> name.startsWith("ruined_portal/"))
                .count();
        assertEquals(13, pieces);
    }

    @Test
    void candidateChunkPlacesTemplateChestAndNoPlaceholders() {
        Run run = firstRun(candidate -> candidate.countLayer0(BlockID.CHEST) == 1);
        assertNotNull(run, "no candidate chunk in the scan window");

        assertEquals(1, run.countLayer0(BlockID.CHEST));
        assertFalse(run.hasLayer0(BlockID.JIGSAW), "jigsaw placeholders must be replaced");
        assertTrue(run.hasLayer0(BlockID.NETHERRACK));
        assertTrue(run.hasLayer0(BlockID.OBSIDIAN));
        assertTrue(run.isWithinTwoByTwo(), "templates may span at most 2x2 chunks");
        verify(this.scheduler, atLeastOnce()).scheduleDelayedTask(
                eq(InternalPlugin.INSTANCE), any(BlockActorSpawnTask.class), eq(2));
    }

    @Test
    void footprintCanSpanNeighbourChunks() {
        Run run = firstRun(Run::crossesChunkBorder);
        assertNotNull(run, "some template should reach into the +X/+Z neighbour chunk");
    }

    @Test
    void nonCandidateChunkWritesNothing() {
        int chunkX = 0;
        int chunkZ = 0;
        while (PopulatorRuinedPortal.isCandidateChunk(SEED, new ChunkVector2(chunkX, chunkZ), RULE)) {
            chunkX++;
        }

        Run run = run(SEED, new ChunkVector2(chunkX, chunkZ), Terrain.PLAINS);
        assertTrue(run.writes.isEmpty(), "a non-candidate chunk must not be modified");
    }

    @Test
    void everyRegionHasExactlyOneCandidate() {
        int candidates = 0;
        for (int chunkX = 0; chunkX < RULE.spacing(); chunkX++) {
            for (int chunkZ = 0; chunkZ < RULE.spacing(); chunkZ++) {
                if (PopulatorRuinedPortal.isCandidateChunk(SEED, new ChunkVector2(chunkX, chunkZ), RULE)) {
                    candidates++;
                }
            }
        }
        assertEquals(1, candidates);
    }

    @Test
    void oceanFloorPortalFloodsTemplateAirWithWater() {
        Run run = firstOceanRun();
        assertNotNull(run, "no ocean candidate chunk in the scan window");

        assertTrue(run.hasLayer0(BlockID.STILL_WATER), "template air below sea level becomes water");
        assertTrue(run.hasLayer1(BlockID.STILL_WATER), "solid template blocks keep their waterlogged layer");
    }

    @Test
    void oceanFloorPortalOnlyWaterlogsCompatibleBlocks() {
        TestWorld world = new TestWorld(this.provider, 16, Terrain.OCEAN);
        new PopulatorRuinedPortal().populate(world, 4, 2, NukkitRandom.seeded(16), world.getChunk(4, 2));

        int waterlogged = 0;
        for (int[] write : world.writes) {
            if (write[3] != 0 || world.getBlockIdAt(write[0], write[1], write[2], 1) != BlockID.STILL_WATER) {
                continue;
            }
            Block block = Block.get(write[4], write[5]);
            assertNotEquals(Block.WaterloggingType.NO_WATERLOGGING, block.getWaterloggingType(), block.getName());
            waterlogged++;
        }
        assertTrue(waterlogged > 0);
    }

    @Test
    void netherBiomeSwapsStoneBricksForPolishedBlackstone() {
        Run run = firstRun(Terrain.NETHER, candidate -> candidate.hasLayer0(BlockID.POLISHED_BLACKSTONE_BRICKS));
        assertNotNull(run, "no Nether candidate chunk in the scan window");

        assertFalse(run.hasLayer0(BlockID.STONE_BRICKS), "stone bricks must be swapped in the Nether");
    }

    @Test
    void netherPaletteKeepsShapesAndStripsTheMaterialBits() {
        assertEquals(packed(BlockID.POLISHED_BLACKSTONE_BRICKS, 0),
                PopulatorRuinedPortal.netherPalette(BlockID.STONE_BRICKS, 0));
        assertEquals(-1, PopulatorRuinedPortal.netherPalette(BlockID.STONE_BRICKS, 1));
        assertEquals(packed(BlockID.CRACKED_POLISHED_BLACKSTONE_BRICKS, 0),
                PopulatorRuinedPortal.netherPalette(BlockID.STONE_BRICKS, 2));
        assertEquals(packed(BlockID.CHISELED_POLISHED_BLACKSTONE, 0),
                PopulatorRuinedPortal.netherPalette(BlockID.STONE_BRICKS, 3));
        assertEquals(packed(BlockID.POLISHED_BLACKSTONE_BRICK_SLAB, 0),
                PopulatorRuinedPortal.netherPalette(BlockID.STONE_SLAB, 5));
        assertEquals(packed(BlockID.POLISHED_BLACKSTONE_BRICK_SLAB, 8),
                PopulatorRuinedPortal.netherPalette(BlockID.STONE_SLAB, 13));
        assertEquals(packed(BlockID.STONE_SLAB, 0),
                PopulatorRuinedPortal.netherPalette(BlockID.STONE_SLAB, 0));
        assertEquals(packed(BlockID.POLISHED_BLACKSTONE_BRICK_STAIRS, 5),
                PopulatorRuinedPortal.netherPalette(BlockID.STONE_BRICK_STAIRS, 5));
        // 柱位 + 北侧高墙 / post bit + north tall wall
        assertEquals(packed(BlockID.POLISHED_BLACKSTONE_WALL, 264),
                PopulatorRuinedPortal.netherPalette(BlockID.STONE_WALL, 4231));
        // 柱位 + 南侧矮墙 / post bit + south short wall
        assertEquals(packed(BlockID.POLISHED_BLACKSTONE_WALL, 272),
                PopulatorRuinedPortal.netherPalette(BlockID.STONE_WALL, 4359));
        assertEquals(packed(BlockID.OBSIDIAN, 0),
                PopulatorRuinedPortal.netherPalette(BlockID.OBSIDIAN, 0));
    }

    private static int packed(int id, int data) {
        return id << Block.DATA_BITS | data;
    }

    @Test
    void sameSeedAndChunkProduceSameWrites() {
        Run first = firstRun(candidate -> candidate.writes.size() > 100);
        assertNotNull(first, "no candidate chunk in the scan window");
        Run second = run(first.seed, first.chunk, Terrain.PLAINS);

        assertEquals(first.signature(), second.signature());
    }

    @Test
    void mangroveSwampOnlyUsesOceanFloorWhileLegacySwampStaysOnLandSurface() {
        assertTrue(PopulatorRuinedPortal.isMangroveSwamp(EnumBiome.MANGROVE_SWAMP.id));
        assertFalse(PopulatorRuinedPortal.isMangroveSwamp(EnumBiome.SWAMP.id));
        assertFalse(PopulatorRuinedPortal.isMangroveSwamp(EnumBiome.SWAMPLAND_M.id));
        assertEquals(PopulatorRuinedPortal.PortalHeight.ON_OCEAN_FLOOR,
                PopulatorRuinedPortal.fixedHeightMode(EnumBiome.MANGROVE_SWAMP.id));
        assertEquals(PopulatorRuinedPortal.PortalHeight.ON_LAND_SURFACE,
                PopulatorRuinedPortal.fixedHeightMode(EnumBiome.SWAMP.id));
        assertEquals(PopulatorRuinedPortal.PortalHeight.ON_LAND_SURFACE,
                PopulatorRuinedPortal.fixedHeightMode(EnumBiome.SWAMPLAND_M.id));
        assertEquals(PopulatorRuinedPortal.PortalHeight.PARTLY_BURIED,
                PopulatorRuinedPortal.fixedHeightMode(EnumBiome.DESERT.id));
        assertEquals(PopulatorRuinedPortal.PortalHeight.ON_OCEAN_FLOOR,
                PopulatorRuinedPortal.fixedHeightMode(EnumBiome.OCEAN.id));
        assertEquals(PopulatorRuinedPortal.PortalHeight.IN_NETHER,
                PopulatorRuinedPortal.fixedHeightMode(EnumBiome.HELL.id));
        assertNull(PopulatorRuinedPortal.fixedHeightMode(EnumBiome.PLAINS.id));
        for (EnumBiome mountain : List.of(EnumBiome.STONY_PEAKS, EnumBiome.CHERRY_GROVE)) {
            assertNull(PopulatorRuinedPortal.fixedHeightMode(mountain.id));
            assertTrue(PopulatorRuinedPortal.isMountainBiome(mountain.id));
        }
    }

    private Run firstRun(Predicate<Run> accept) {
        return firstRun(Terrain.PLAINS, accept);
    }

    private Run firstOceanRun() {
        return firstRun(Terrain.OCEAN, candidate -> candidate.hasLayer0(BlockID.STILL_WATER));
    }

    private Run firstRun(Terrain terrain, Predicate<Run> accept) {
        final PopulatorRuinedPortal.RegionRule rule = terrain == Terrain.NETHER
                ? PopulatorRuinedPortal.NETHER_RULE : PopulatorRuinedPortal.OVERWORLD_RULE;
        final int width = SCAN_RADIUS * 2 + 1;
        for (long seed = 0; seed < 128; seed++) {
            for (int i = 0; i < width * width; i++) {
                final ChunkVector2 chunk = new ChunkVector2(-SCAN_RADIUS + i % width, -SCAN_RADIUS + i / width);
                if (!PopulatorRuinedPortal.isCandidateChunk(seed, chunk, rule)) {
                    continue;
                }
                Run run = run(seed, chunk, terrain);
                if (accept.test(run)) {
                    return run;
                }
            }
        }
        return null;
    }

    private Run run(long seed, ChunkVector2 chunk, Terrain terrain) {
        TestWorld world = new TestWorld(this.provider, seed, terrain);
        FullChunk center = world.getChunk(chunk.getX(), chunk.getZ());
        new PopulatorRuinedPortal().populate(world, chunk.getX(), chunk.getZ(), new NukkitRandom(seed), center);
        return new Run(seed, chunk, world.writes);
    }

    private enum Terrain {
        PLAINS,
        OCEAN,
        NETHER
    }

    /**
     * 记录 populator 所有写入的区块访问器；区块按需创建并填好测试地形。
     * <p>
     * Chunk accessor recording every populator write; chunks are created on demand with test terrain.
     */
    private static final class TestWorld extends SimpleChunkManager {

        private final LevelProvider provider;
        private final Terrain terrain;
        private final Map<Long, BaseFullChunk> chunks = new HashMap<>();
        private final List<int[]> writes = new ArrayList<>();

        private TestWorld(LevelProvider provider, long seed, Terrain terrain) {
            super(seed);
            this.provider = provider;
            this.terrain = terrain;
        }

        @Override
        public BaseFullChunk getChunk(int chunkX, int chunkZ) {
            return this.chunks.computeIfAbsent(Level.chunkHash(chunkX, chunkZ),
                    key -> createChunk(chunkX, chunkZ));
        }

        private BaseFullChunk createChunk(int chunkX, int chunkZ) {
            LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(chunkX, chunkZ, this.provider);
            final int floor = this.terrain == Terrain.PLAINS ? 63 : 39;
            final int floorId = this.terrain == Terrain.NETHER ? BlockID.NETHERRACK : BlockID.STONE;
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    chunk.setBlock(x, floor, z, floorId);
                }
            }
            if (this.terrain == Terrain.OCEAN) {
                fillWater(chunk);
            }
            chunk.setBiomeId(7, 7, biome());
            chunk.setGenerated();
            return chunk;
        }

        private void fillWater(LevelDBChunk chunk) {
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    for (int y = 40; y <= 63; y++) {
                        chunk.setBlock(x, y, z, BlockID.STILL_WATER);
                    }
                }
            }
        }

        private int biome() {
            return switch (this.terrain) {
                case OCEAN -> EnumBiome.OCEAN.id;
                case NETHER -> EnumBiome.HELL.id;
                default -> EnumBiome.PLAINS.id;
            };
        }

        private int countInChunks(int blockId) {
            int count = 0;
            for (BaseFullChunk chunk : this.chunks.values()) {
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        for (int y = -64; y <= 319; y++) {
                            if (chunk.getBlockId(x, y, z) == blockId) {
                                count++;
                            }
                        }
                    }
                }
            }
            return count;
        }

        @Override
        public boolean setBlockAtLayer(int x, int y, int z, int layer, int id, int data) {
            this.writes.add(new int[]{x, y, z, layer, id, data});
            return super.setBlockAtLayer(x, y, z, layer, id, data);
        }

        @Override
        public void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk) {
            this.chunks.put(Level.chunkHash(chunkX, chunkZ), chunk);
        }

        @Override
        public int getMinBlockY() {
            return -64;
        }

        @Override
        public int getMaxBlockY() {
            return 319;
        }
    }

    private static final class Run {

        private final long seed;
        private final ChunkVector2 chunk;
        private final List<int[]> writes;

        private Run(long seed, ChunkVector2 chunk, List<int[]> writes) {
            this.seed = seed;
            this.chunk = chunk;
            this.writes = writes;
        }

        private boolean hasLayer0(int id) {
            return this.writes.stream().anyMatch(block -> block[3] == 0 && block[4] == id);
        }

        private boolean hasLayer1(int id) {
            return this.writes.stream().anyMatch(block -> block[3] == 1 && block[4] == id);
        }

        private int countLayer0(int id) {
            return (int) this.writes.stream().filter(block -> block[3] == 0 && block[4] == id).count();
        }

        private boolean crossesChunkBorder() {
            return this.writes.stream().anyMatch(block -> block[0] >> 4 != this.chunk.getX()
                    || block[2] >> 4 != this.chunk.getZ());
        }

        private boolean isWithinTwoByTwo() {
            return this.writes.stream().allMatch(block -> block[0] >> 4 >= this.chunk.getX()
                    && block[0] >> 4 <= this.chunk.getX() + 1
                    && block[2] >> 4 >= this.chunk.getZ()
                    && block[2] >> 4 <= this.chunk.getZ() + 1);
        }

        private List<String> signature() {
            List<String> result = new ArrayList<>(this.writes.size());
            for (int[] block : this.writes) {
                result.add(block[0] + "," + block[1] + "," + block[2] + "," + block[3] + "," + block[4] + "," + block[5]);
            }
            return result;
        }
    }

    /**
     * 所有区块都不可用的访问器：地表高度读取必须返回“不可用”而不是 NPE。
     * <p>
     * Accessor where no chunk resolves: reading the surface height must report "unavailable" instead of
     * throwing an NPE.
     */
    private static final class MissingSurfaceWorld extends SimpleChunkManager {

        private final LevelProvider provider;
        private final List<int[]> writes = new ArrayList<>();

        private MissingSurfaceWorld(LevelProvider provider, long seed) {
            super(seed);
            this.provider = provider;
        }

        @Override
        public BaseFullChunk getChunk(int chunkX, int chunkZ) {
            return null;
        }

        @Override
        public void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int getMinBlockY() {
            return this.provider.getMinBlockY();
        }

        @Override
        public int getMaxBlockY() {
            return this.provider.getMaxBlockY();
        }

        @Override
        public boolean setBlockAtLayer(int x, int y, int z, int layer, int id, int data) {
            this.writes.add(new int[]{x, y, z, layer, id, data});
            return true;
        }
    }
}
