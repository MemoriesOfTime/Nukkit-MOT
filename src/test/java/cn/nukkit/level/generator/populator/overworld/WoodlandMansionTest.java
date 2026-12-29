package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityChest;
import cn.nukkit.blockentity.BlockEntitySpawner;
import cn.nukkit.entity.mob.EntityEvoker;
import cn.nukkit.entity.mob.EntitySpider;
import cn.nukkit.entity.mob.EntityVindicator;
import cn.nukkit.entity.passive.EntityAllay;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.level.generator.math.BoundingBox;
import cn.nukkit.level.generator.math.Rotation;
import cn.nukkit.level.generator.structure.WoodlandMansionPieces;
import cn.nukkit.level.generator.structure.WoodlandMansionPieces.MansionPiece;
import cn.nukkit.level.generator.structure.WoodlandMansionPieces.MobSpawn;
import cn.nukkit.level.generator.structure.data.JigsawTemplate;
import cn.nukkit.level.generator.structure.data.JigsawTemplates;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.ServerScheduler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.mockito.Mockito.same;

/**
 * 林地府邸：模板覆盖、房间网格布局、逐区块放置（旋转/裁剪）、箱子与刷怪笼后处理、候选区块与群系闸门。
 * <p>
 * Woodland mansion: template coverage, room-grid layout, per-chunk placement (rotation/clipping),
 * chest and spawner post-processing, candidate spread and the biome gate.
 */
class WoodlandMansionTest {

    private static final long SEED = 12345L;
    private static final String PREFIX = "woodland_mansion/";

    private LevelProvider provider;
    private Level level;
    private ServerScheduler scheduler;

    @BeforeAll
    static void initializeServer() {
        MockServer.init();
        BlockEntity.registerBlockEntity(BlockEntity.CHEST, BlockEntityChest.class);
        BlockEntity.registerBlockEntity(BlockEntity.MOB_SPAWNER, BlockEntitySpawner.class);
    }

    @AfterAll
    static void restoreScheduler() {
        when(MockServer.get().getScheduler()).thenReturn(null);
    }

    @BeforeEach
    void setUp() {
        MockServer.init();
        this.provider = mock(LevelProvider.class);
        this.level = mock(Level.class);
        when(this.provider.getLevel()).thenReturn(this.level);
        when(this.provider.getMinBlockY()).thenReturn(-64);
        when(this.provider.getMaxBlockY()).thenReturn(319);
        when(this.level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        when(this.level.getMinBlockY()).thenReturn(-64);
        when(this.level.getMaxBlockY()).thenReturn(319);
        this.scheduler = mock(ServerScheduler.class);
        when(MockServer.get().getScheduler()).thenReturn(this.scheduler);
    }

    /**
     * 原始触发路径：footprint 内的区块只 generated、未 populated 时不得写入；全部 populated 后
     * 才在一次主线程回调中逐区块 postProcess，并为覆盖区块请求补光。
     * <p>
     * The original trigger path: chunks inside the footprint that are only generated must not receive
     * writes; once every one is populated the deferred main-thread pass post-processes each chunk and
     * requests the covered chunks' relight.
     */
    @Test
    void waitsForTheWholeFootprintPopulationBeforeWriting() {
        long seed = 0x5eedL;
        int[] candidate = null;
        for (int x = -80; x < 80 && candidate == null; x++) {
            for (int z = -80; z < 80; z++) {
                if (PopulatorWoodlandMansion.isCandidateChunk(seed, x, z)) {
                    candidate = new int[]{x, z};
                    break;
                }
            }
        }
        assertNotNull(candidate, "no mansion candidate in the scan window");

        final TestWorld world = new TestWorld(seed, this.provider);
        when(this.level.getProvider()).thenReturn(this.provider);
        doCallRealMethod().when(this.level).runGenerationCallbacks(any(Runnable.class));
        when(this.level.getGenerator()).thenReturn(mock(cn.nukkit.level.generator.Generator.class));
        when(this.level.getSeed()).thenReturn(seed);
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

        BaseFullChunk center = world.getChunk(candidate[0], candidate[1]);
        center.setBiomeId(7, 7, EnumBiome.ROOFED_FOREST.id);
        new PopulatorWoodlandMansion().populate(world, candidate[0], candidate[1], new NukkitRandom(seed), center);

        assertEquals(0, world.nonAirBlocks(), "a generated-only footprint must stay untouched");
        assertEquals(1, populationRetries.size(), "the gate must wait for the footprint's population");
        verify(this.scheduler, never()).scheduleAsyncTask(any(), any(cn.nukkit.scheduler.AsyncTask.class));

        for (BaseFullChunk chunk : world.chunks.values()) {
            chunk.setPopulated();
        }
        populationRetries.get(0).run();

        assertTrue(world.nonAirBlocks() > 0, "the deferred write must place the mansion");
        assertEquals(1, relights.size(), "the deferred write must schedule the covered chunks' relight");
        relights.get(0).run();

        for (BaseFullChunk chunk : world.chunks.values()) {
            verify(this.level).tryScheduleStructureRelight(eq(chunk.getX()), eq(chunk.getZ()), same(chunk), any());
        }
    }

    @Test
    void exposesTheSeventyThreeMansionTemplates() {
        long mansionTemplates = JigsawTemplates.names().stream()
                .filter(name -> name.startsWith(PREFIX))
                .count();
        assertEquals(73, mansionTemplates);

        JigsawTemplate entrance = JigsawTemplates.require(PREFIX + "entrance");
        assertEquals(21, entrance.getSizeX());
        assertEquals(19, entrance.getSizeY());
        assertEquals(16, entrance.getSizeZ());
    }

    /**
     * 布局的包围盒与入口位置由原版算法决定：入口模板在原点西侧 9 格，整座府邸下沉 0 格。
     * <p>
     * The layout box and entrance placement are fixed by the vanilla algorithm: the entrance template
     * sits nine blocks west of the origin and every piece stays inside the union box.
     */
    @Test
    void laysOutRoomsAroundTheChunkCentre() {
        List<MansionPiece> pieces = WoodlandMansionPieces.generate(new BlockVector3(8, 64, 8), 0, new NukkitRandom(SEED));

        assertTrue(pieces.size() > 400, "pieces: " + pieces.size());
        BoundingBox union = unionOf(pieces);
        assertEquals(64, union.y0);
        assertTrue(union.getXSpan() >= 65 && union.getXSpan() <= 96, "x span: " + union.getXSpan());
        assertTrue(union.getZSpan() >= 55 && union.getZSpan() <= 96, "z span: " + union.getZSpan());

        Set<String> templateNames = new HashSet<>();
        MansionPiece entrance = null;
        for (MansionPiece piece : pieces) {
            BoundingBox box = piece.getBoundingBox();
            templateNames.add(piece.getTemplateName());
            assertTrue(box.x0 >= union.x0 && box.x1 <= union.x1 && box.z0 >= union.z0 && box.z1 <= union.z1,
                    piece.getTemplateName() + " escapes the layout box");
            assertTrue(box.x1 >= box.x0 && box.y1 >= box.y0 && box.z1 >= box.z0, "empty box");
            if ("entrance".equals(piece.getTemplateName())) {
                entrance = piece;
            }
        }

        assertNotNull(entrance);
        assertEquals(8 - 9, entrance.getBoundingBox().x0);
        assertEquals(64, entrance.getBoundingBox().y0);
        assertTrue(templateNames.size() > 20, "distinct templates: " + templateNames.size());
    }

    /**
     * 模板件的旋转必须同时作用于坐标与旧版 meta；只旋转坐标会让楼梯方向错乱。
     * <p>
     * Rotating a piece must rotate both coordinates and legacy metadata; rotating coordinates alone
     * leaves stairs facing the wrong way.
     */
    @Test
    void rotatesBlockStatesWithThePiece() {
        JigsawTemplate template = JigsawTemplates.require(PREFIX + "1x2_c_stairs");
        MansionPiece piece = new MansionPiece("1x2_c_stairs", new BlockVector3(20, 64, 20), 1);
        BoundingBox origin = piece.getBoundingBox();
        TestWorld world = new TestWorld(this.provider);
        place(piece, world);

        int checked = 0;
        for (int x = 0; x < template.getSizeX(); x++) {
            for (int y = 0; y < template.getSizeY(); y++) {
                for (int z = 0; z < template.getSizeZ(); z++) {
                    int paletteIndex = template.getBlockIndex(0, template.index(x, y, z));
                    if (paletteIndex < 0) {
                        continue;
                    }
                    int legacyId = template.getLegacyId(paletteIndex);
                    int id = legacyId >> Block.DATA_BITS;
                    if (id != BlockID.DARK_OAK_WOODEN_STAIRS && id != BlockID.BIRCH_WOOD_STAIRS) {
                        continue;
                    }
                    int targetX = origin.x0 + template.getSizeZ() - 1 - z;
                    int targetZ = origin.z0 + x;
                    assertEquals(id, world.id(targetX, 64 + y, targetZ), "stair id at " + targetX + "," + targetZ);
                    assertEquals(Rotation.clockwise90(id, legacyId & Block.DATA_MASK),
                            world.data(targetX, 64 + y, targetZ), "stair meta at " + targetX + "," + targetZ);
                    checked++;
                }
            }
        }
        assertTrue(checked > 10, "stair cells: " + checked);
    }

    /**
     * 模板可能横跨多区块：单区块的 postProcess 只允许写该区块，否则会踩到正在并发生成的邻块。
     * <p>
     * Templates can span chunks: a single-chunk postProcess may only write that chunk, otherwise it
     * touches neighbouring chunks that other tasks may be generating concurrently.
     */
    @Test
    void clipsWritesToTheCurrentChunkBox() {
        MansionPiece piece = new MansionPiece("entrance", new BlockVector3(0, 64, 0), 0);
        BoundingBox box = piece.getBoundingBox();
        assertTrue(box.x1 >= 16, "entrance must span more than one chunk");

        TestWorld world = new TestWorld(this.provider);
        piece.postProcess(world, new NukkitRandom(1), new BoundingBox(0, 0, 0, 15, 319, 15), 0, 0);

        int inside = 0;
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int y = 64; y < 64 + 19; y++) {
                    if (world.id(x, y, z) != BlockID.AIR) {
                        inside++;
                    }
                }
            }
        }
        assertTrue(inside > 0, "the current chunk must still receive its part of the template");

        for (BaseFullChunk chunk : world.chunks.values()) {
            if (chunk.getX() == 0 && chunk.getZ() == 0) {
                continue;
            }
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    for (int y = 64; y < 64 + 19; y++) {
                        assertEquals(BlockID.AIR, chunk.getBlockId(x, y, z),
                                "wrote outside the current chunk at " + chunk.getX() + "," + chunk.getZ());
                    }
                }
            }
        }
    }

    /**
     * 整座府邸的逐区块后处理：结构方块标记清空、箱子补战利品、蜘蛛刷怪笼写入 EntityId。
     * <p>
     * Per-chunk post-processing of a whole mansion: data markers cleared, chests filled with loot,
     * spider spawner tagged with the spider network id.
     */
    @Test
    void postProcessesChestsSpawnerAndDataMarkers() {
        TestWorld world = new TestWorld(777L, this.provider);
        // 方块实体由调度任务创建，调度器桩要真正执行入队任务，且任务按区块坐标取到本测试的区块
        // Block entities are created by scheduled tasks: run queued tasks and resolve the test chunks
        when(this.level.getChunk(anyInt(), anyInt())).thenAnswer(invocation ->
                world.getChunk((int) invocation.getArgument(0), (int) invocation.getArgument(1)));
        doAnswer(invocation -> {
            Runnable task = invocation.getArgument(1);
            if (task instanceof BlockActorSpawnTask blockActorTask) {
                blockActorTask.onRun(0);
            }
            return null;
        }).when(this.scheduler).scheduleTask(eq(InternalPlugin.INSTANCE), any(Runnable.class));

        BlockVector3 origin = new BlockVector3(8, 64, 8);
        PopulatorWoodlandMansion.MansionStart start = new PopulatorWoodlandMansion.MansionStart(world, 0, 0, origin);
        start.generatePieces(world, 0, 0);
        assertTrue(start.isValid());

        BoundingBox box = start.getBoundingBox();
        NukkitRandom random = new NukkitRandom(7);
        for (int chunkX = box.x0 >> 4; chunkX <= box.x1 >> 4; chunkX++) {
            for (int chunkZ = box.z0 >> 4; chunkZ <= box.z1 >> 4; chunkZ++) {
                start.postProcess(world, random,
                        new BoundingBox(chunkX << 4, chunkZ << 4, (chunkX << 4) + 15, (chunkZ << 4) + 15), chunkX, chunkZ);
            }
        }

        assertEquals(0, world.count(BlockID.STRUCTURE_BLOCK), "data markers must be cleared to air");
        assertEquals(0, world.count(BlockID.STRUCTURE_VOID), "structure void cells must never be written");
        int chests = world.count(BlockID.CHEST);
        assertTrue(chests > 0, "chests: " + chests);
        assertEquals(chests, world.countChestBlockEntities(), "every chest keeps its loot block entity");
        for (BlockEntity blockEntity : world.blockEntities()) {
            if (blockEntity instanceof BlockEntityChest chest) {
                assertTrue(chest.getInventory().getContents().values().stream()
                                .anyMatch(item -> item.getId() != BlockID.AIR),
                        "empty chest at " + blockEntity.getX() + "," + blockEntity.getY() + "," + blockEntity.getZ());
            }
        }

        assertEquals(1, world.count(BlockID.MONSTER_SPAWNER), "this seed has exactly one spider spawner");
        BlockEntity spawner = world.firstBlockEntity(BlockEntitySpawner.class);
        assertNotNull(spawner);
        assertEquals(EntitySpider.NETWORK_ID, ((BlockEntitySpawner) spawner).getSpawnEntityType());
    }

    /**
     * 刷怪点直接来自数据标记类别：Mage→卫道士、Warrior→掠夺者、Group of Allays→1–3 只悦灵。
     * <p>
     * Spawn points come directly from the data marker kind: Mage → evoker, Warrior → vindicator and
     * Group of Allays → 1-3 allays.
     */
    @Test
    void plansMobsFromDataMarkers() {
        List<MobSpawn> marked = new MansionPiece("2x2_b1", new BlockVector3(0, 64, 0), 0)
                .planMobSpawns(new NukkitRandom(SEED));
        assertEquals(1, marked.stream().filter(spawn -> spawn.networkId() == EntityEvoker.NETWORK_ID).count());
        assertEquals(2, marked.stream().filter(spawn -> spawn.networkId() == EntityVindicator.NETWORK_ID).count());

        // 该模板只有 Warrior 标记，没有 Mage
        // This template only carries Warrior markers, no Mage
        List<MobSpawn> warriors = new MansionPiece("1x2_c3", new BlockVector3(0, 64, 0), 0)
                .planMobSpawns(new NukkitRandom(SEED));
        assertEquals(3, warriors.size());
        assertTrue(warriors.stream().allMatch(spawn -> spawn.networkId() == EntityVindicator.NETWORK_ID));

        // 旧实现按模板名伪造了 1x2_a2 的刷怪；原版没有标记就不刷怪
        // The old implementation invented spawns for 1x2_a2; vanilla spawns nothing without markers
        assertTrue(new MansionPiece("1x2_a2", new BlockVector3(0, 64, 0), 0)
                .planMobSpawns(new NukkitRandom(SEED)).isEmpty());

        List<MobSpawn> allays = new MansionPiece("2x2_a1", new BlockVector3(0, 64, 0), 0)
                .planMobSpawns(new NukkitRandom(SEED));
        assertEquals(1, allays.stream().filter(spawn -> spawn.networkId() == EntityVindicator.NETWORK_ID).count());
        long allayCount = allays.stream().filter(spawn -> spawn.networkId() == EntityAllay.NETWORK_ID).count();
        assertTrue(allayCount >= 4 && allayCount <= 12, "four groups spawn 1-3 allays each: " + allayCount);

        assertTrue(new MansionPiece("corridor_floor", new BlockVector3(0, 64, 0), 0)
                .planMobSpawns(new NukkitRandom(SEED)).isEmpty());
    }

    @Test
    void evaluatesCandidateChunksAndBiomes() {
        long seed = 0x5eedL;
        for (int regionX = -1; regionX <= 1; regionX++) {
            for (int regionZ = -1; regionZ <= 1; regionZ++) {
                int candidates = 0;
                for (int chunkX = regionX * 80; chunkX < (regionX + 1) * 80; chunkX++) {
                    for (int chunkZ = regionZ * 80; chunkZ < (regionZ + 1) * 80; chunkZ++) {
                        if (PopulatorWoodlandMansion.isCandidateChunk(seed, chunkX, chunkZ)) {
                            candidates++;
                            assertTrue(chunkX >= regionX * 80 && chunkX <= regionX * 80 + 59);
                            assertTrue(chunkZ >= regionZ * 80 && chunkZ <= regionZ * 80 + 59);
                        }
                    }
                }
                assertEquals(1, candidates, "region " + regionX + "," + regionZ);
            }
        }

        BaseFullChunk chunk = LevelDBChunk.getEmptyChunk(0, 0, this.provider);
        chunk.setBiomeId(7, 7, EnumBiome.ROOFED_FOREST.id);
        assertTrue(PopulatorWoodlandMansion.isRoofedForest(chunk));
        chunk.setBiomeId(7, 7, EnumBiome.ROOFED_FOREST_M.id);
        assertTrue(PopulatorWoodlandMansion.isRoofedForest(chunk));
        chunk.setBiomeId(7, 7, EnumBiome.JUNGLE.id);
        assertFalse(PopulatorWoodlandMansion.isRoofedForest(chunk));
    }

    @Test
    void includesPaleGardensButNotCherryGroves() {
        BaseFullChunk chunk = LevelDBChunk.getEmptyChunk(0, 0, this.provider);
        chunk.setBiomeId(7, 7, EnumBiome.PALE_GARDEN.id);
        assertTrue(PopulatorWoodlandMansion.isRoofedForest(chunk));
        chunk.setBiomeId(7, 7, EnumBiome.CHERRY_GROVE.id);
        assertFalse(PopulatorWoodlandMansion.isRoofedForest(chunk));
    }

    @Test
    void clampsStartHeightToSixtyFour() {
        BaseFullChunk chunk = LevelDBChunk.getEmptyChunk(0, 0, this.provider);
        fillHeightMap(chunk, 40);
        assertEquals(64, PopulatorWoodlandMansion.startHeight(chunk));
        // 高度图只是缓存：对应高度上必须有真实方块，否则 getHighestBlockAt 会重算并返回地表
        // The height map is only a cache: the cell at that height must hold a real block, otherwise
        // getHighestBlockAt recomputes and returns the actual surface
        fillHeightMap(chunk, 101);
        for (int x = 7; x < 12; x++) {
            for (int z = 7; z < 12; z++) {
                chunk.setBlock(x, 100, z, BlockID.STONE);
            }
        }
        assertEquals(100, PopulatorWoodlandMansion.startHeight(chunk));
    }

    /**
     * 高度图仍是区块默认值（顶端 y+1）时，必须按真实方块重算；旧实现直接减一会返回 254。
     * <p>
     * With the chunk's default height map (top y+1) the real blocks must win; the old
     * subtract-one implementation returned 254.
     */
    @Test
    void startHeightIgnoresTheDefaultHeightMap() {
        when(this.provider.getMinBlockY()).thenReturn(-64);
        BaseFullChunk chunk = LevelDBChunk.getEmptyChunk(0, 0, this.provider);
        // 255 是未写入高度图数据时的区块顶端（y+1）；高度图没重算时旧实现直接减一会返回 254。
        // 255 is the chunk top (y+1) when no height-map data was written; the old subtract-one
        // implementation returned 254 while the height map was stale.
        fillHeightMap(chunk, 255);
        for (int x = 7; x < 12; x++) {
            for (int z = 7; z < 12; z++) {
                chunk.setBlock(x, 70, z, BlockID.STONE);
            }
        }

        assertEquals(70, PopulatorWoodlandMansion.startHeight(chunk));
    }

    private static void fillHeightMap(BaseFullChunk chunk, int heightMap) {
        for (int x = 7; x < 12; x++) {
            for (int z = 7; z < 12; z++) {
                chunk.setHeightMap(x, z, heightMap);
            }
        }
    }

    private static BoundingBox unionOf(List<MansionPiece> pieces) {
        BoundingBox union = BoundingBox.getUnknownBox();
        for (MansionPiece piece : pieces) {
            union.expand(piece.getBoundingBox());
        }
        return union;
    }

    private static void place(MansionPiece piece, ChunkManager world) {
        BoundingBox box = piece.getBoundingBox();
        piece.postProcess(world, new NukkitRandom(1),
                new BoundingBox(box.x0 - 8, 0, box.z0 - 8, box.x1 + 8, 319, box.z1 + 8),
                box.x0 >> 4, box.z0 >> 4);
    }

    /**
     * 记录方块的区块访问器；每个坐标按需创建 {@link LevelDBChunk}。
     * <p>
     * Chunk accessor that records blocks, creating a {@link LevelDBChunk} per coordinate on demand.
     */
    private static final class TestWorld extends SimpleChunkManager {

        private final Map<Long, BaseFullChunk> chunks = new HashMap<>();
        private final LevelProvider provider;

        private TestWorld(LevelProvider provider) {
            this(0L, provider);
        }

        private TestWorld(long seed, LevelProvider provider) {
            super(seed);
            this.provider = provider;
        }

        private static long key(int chunkX, int chunkZ) {
            return ((long) chunkX << 32) | (chunkZ & 0xffffffffL);
        }

        private BaseFullChunk chunk(int x, int z) {
            return this.chunks.computeIfAbsent(key(x >> 4, z >> 4),
                    ignored -> LevelDBChunk.getEmptyChunk(x >> 4, z >> 4, this.provider));
        }

        private int id(int x, int y, int z) {
            return this.chunk(x, z).getBlockId(x & 15, y, z & 15);
        }

        private int data(int x, int y, int z) {
            return this.chunk(x, z).getBlockData(x & 15, y, z & 15);
        }

        private int count(int blockId) {
            int count = 0;
            for (BaseFullChunk chunk : this.chunks.values()) {
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        for (int y = this.getMinBlockY(); y <= this.getMaxBlockY(); y++) {
                            if (chunk.getBlockId(x, y, z) == blockId) {
                                count++;
                            }
                        }
                    }
                }
            }
            return count;
        }

        private int nonAirBlocks() {
            int count = 0;
            for (BaseFullChunk chunk : this.chunks.values()) {
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        for (int y = 60; y <= 120; y++) {
                            if (chunk.getBlockId(x, y, z) != BlockID.AIR) {
                                count++;
                            }
                        }
                    }
                }
            }
            return count;
        }

        private List<BlockEntity> blockEntities() {
            return this.chunks.values().stream()
                    .flatMap(chunk -> chunk.getBlockEntities().values().stream())
                    .toList();
        }

        private long countChestBlockEntities() {
            return this.blockEntities().stream().filter(BlockEntityChest.class::isInstance).count();
        }

        private BlockEntity firstBlockEntity(Class<? extends BlockEntity> type) {
            return this.blockEntities().stream().filter(type::isInstance).findFirst().orElse(null);
        }

        @Override
        public BaseFullChunk getChunk(int chunkX, int chunkZ) {
            return this.chunks.computeIfAbsent(key(chunkX, chunkZ),
                    ignored -> LevelDBChunk.getEmptyChunk(chunkX, chunkZ, this.provider));
        }

        @Override
        public void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk) {
            this.chunks.put(key(chunkX, chunkZ), chunk);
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
}
