package cn.nukkit.level.generator;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.math.BoundingBox;
import cn.nukkit.level.generator.populator.overworld.PopulatorDesertWell;
import cn.nukkit.level.generator.populator.overworld.PopulatorScatteredStructure;
import cn.nukkit.level.generator.populator.overworld.PopulatorVillage;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.level.generator.structure.ScatteredStructurePiece;
import cn.nukkit.level.generator.structure.VillagePieces;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.plugin.Plugin;
import cn.nukkit.scheduler.AsyncTask;
import cn.nukkit.scheduler.ServerScheduler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 结构生成管线：population 阶段执行结构 populator、无界区块访问，以及散布结构的依赖等待与清理。
 * <p>
 * Structure generation pipeline: structure populators run during population with unbounded chunk access,
 * and scattered structures wait for dependencies before generating.
 */
class StructureGenerationTest {

    private static final long SEED = 123456789L;

    private LevelProvider provider;
    private Level level;
    private ServerScheduler scheduler;
    private final List<AsyncTask> scheduled = new ArrayList<>();
    private final Map<Long, BaseFullChunk> chunks = new HashMap<>();
    private BaseFullChunk center;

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
        this.provider = mock(LevelProvider.class);
        this.level = mock(Level.class);
        when(this.level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        when(this.level.getMinBlockY()).thenReturn(-64);
        when(this.level.getMaxBlockY()).thenReturn(319);
        when(this.provider.getLevel()).thenReturn(this.level);
        when(this.provider.getMinBlockY()).thenReturn(-64);
        when(this.provider.getMaxBlockY()).thenReturn(319);
        when(this.provider.getLoadedChunk(anyInt(), anyInt())).thenAnswer(invocation ->
                this.chunks.get(Level.chunkHash(invocation.getArgument(0), invocation.getArgument(1))));
        when(this.provider.getChunk(anyInt(), anyInt(), eq(true))).thenAnswer(invocation ->
                chunk(invocation.getArgument(0), invocation.getArgument(1)));

        this.scheduler = mock(ServerScheduler.class);
        when(MockServer.get().getScheduler()).thenReturn(this.scheduler);
        lenient().doAnswer(invocation -> {
            this.scheduled.add(invocation.getArgument(1));
            return null;
        }).when(this.scheduler).scheduleAsyncTask(eq(InternalPlugin.INSTANCE), any(AsyncTask.class));

        this.center = chunk(0, 0);
        this.center.setBiomeId(7, 7, EnumBiome.HELL.id);
    }

    @Test
    void populateChunkRunsStructurePopulatorsInEveryGenerator() {
        for (Generator generator : List.of(new Normal(), new OldNormal(), new Nether())) {
            Generator recording = spy(generator);
            doNothing().when(recording).populateStructure(anyInt(), anyInt());

            recording.init(manager(), new NukkitRandom(SEED));
            recording.populateChunk(0, 0);

            verify(recording).populateStructure(0, 0);
        }
    }

    @Test
    void runStructurePopulatorsUsesUnboundedChunkManager() {
        Normal normal = new Normal();
        PopChunkManager manager = manager();
        normal.init(manager, new NukkitRandom(SEED));

        RecordingPopulator recording = new RecordingPopulator();
        normal.runStructurePopulators(manager, List.of(recording), 0, 0);

        assertEquals(1, recording.calls);
        assertSame(this.center, recording.chunk);
        assertInstanceOf(StructureChunkManager.class, recording.manager);
        assertNotNull(recording.manager.getChunk(2, 0), "structure manager must resolve outside the 3x3 window");
        assertEquals(BlockID.STONE, chunk(0, 0).getBlockId(3, 70, 5));
        assertEquals(BlockID.STONE, chunk(2, 0).getBlockId(3, 70, 5));
    }

    @Test
    void realStructurePopulatorPlacesBlocks() {
        long worldSeed = 0;
        while (!wellFitsInCenter(worldSeed)) {
            worldSeed++;
        }

        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                this.center.setBlock(x, 62, z, BlockID.STONE);
                this.center.setBlock(x, 63, z, BlockID.SANDSTONE);
                this.center.setBlock(x, 64, z, BlockID.SAND);
            }
        }
        this.center.setBiomeId(7, 7, EnumBiome.DESERT.id);

        PopChunkManager manager = new PopChunkManager(worldSeed, () -> DimensionEnum.OVERWORLD.getDimensionData());
        manager.setChunk(0, 0, this.center);
        Normal normal = new Normal();
        normal.init(manager, new NukkitRandom(worldSeed));

        normal.runStructurePopulators(manager, List.of(new PopulatorDesertWell()), 0, 0);

        boolean waterPlaced = false;
        for (int x = 0; x < 16 && !waterPlaced; x++) {
            for (int z = 0; z < 16; z++) {
                if (this.center.getBlockId(x, 64, z) == BlockID.WATER) {
                    waterPlaced = true;
                    break;
                }
            }
        }
        assertTrue(waterPlaced, "desert well populator should place water through the structure manager");
    }

    @ParameterizedTest
    @CsvSource({"NORTH, 8, 15", "SOUTH, 8, 0", "WEST, 15, 8", "EAST, 0, 8"})
    void villageLightPostPlacesRoadsideTorchInAdjacentChunk(BlockFace orientation, int x, int z) {
        StructureChunkManager world = new StructureChunkManager(this.provider, SEED);
        NukkitRandom random = new NukkitRandom(SEED);
        PopulatorVillage.VillageStart village = new PopulatorVillage.VillageStart(world, 0, 0, EnumBiome.PLAINS.id);
        int startX = orientation.getAxis() == BlockFace.Axis.Z ? x - 1 : x;
        int startZ = orientation.getAxis() == BlockFace.Axis.X ? z - 1 : z;
        BoundingBox box = VillagePieces.LightPost.findPieceBox(null, village.getPieces(), random, startX, 74, startZ, orientation);
        village.getPieces().add(new VillagePieces.LightPost(null, 1, random, box, orientation));
        this.center.setBlock(x, 70, z, BlockID.GRASS);
        BlockVector3 road = new BlockVector3(x, 70, z).getSide(orientation.getOpposite());
        world.setBlockAt(road.x, road.y, road.z, BlockID.GRASS_PATH);

        village.postProcess(world, random, new BoundingBox(0, 0, 15, 15), 0, 0);
        assertEquals(BlockID.WOOL, world.getBlockIdAt(x, 73, z));
        assertEquals(BlockID.AIR, world.getBlockIdAt(road.x, 73, road.z));

        int minX = road.x & ~15;
        int minZ = road.z & ~15;
        village.postProcess(world, random, new BoundingBox(minX, minZ, minX + 15, minZ + 15), road.x >> 4, road.z >> 4);
        assertEquals(BlockID.GRASS_PATH, world.getBlockIdAt(road.x, road.y, road.z));
        for (BlockFace side : BlockFace.Plane.HORIZONTAL) {
            assertEquals(BlockID.TORCH, world.getBlockIdAt(x + side.getXOffset(), 73, z + side.getZOffset()), side.name());
        }
    }

    @Test
    void crossChunkPieceWaitsForEveryDependencyThenGeneratesOnce() {
        BaseFullChunk accessorCenter = chunk(0, 0);
        chunk(1, 0, false);
        chunk(0, 1, false);
        chunk(1, 1, false);
        ChunkMapManager accessor = new ChunkMapManager(SEED, this.chunks);
        SquarePiece piece = new SquarePiece(32, 32);
        TestPopulator populator = new TestPopulator(piece);

        populator.populate(accessor, 0, 0, new NukkitRandom(SEED), accessorCenter);

        verify(this.level, never()).getChunk(anyInt(), anyInt(), eq(true));
        assertEquals(0, populator.generateCalls);
        assertEquals(3, this.scheduled.size());
        assertTrue(populator.hasWaiting(0, 0));

        populator.generateChunkCallback(accessor, 0, 0, piece, 1, 0);
        assertEquals(0, populator.generateCalls);
        populator.generateChunkCallback(accessor, 0, 0, piece, 0, 1);
        assertEquals(0, populator.generateCalls);
        populator.generateChunkCallback(accessor, 0, 0, piece, 1, 1);
        assertEquals(1, populator.generateCalls);
        assertEquals(1, piece.generateCalls);
        assertFalse(populator.hasWaiting(0, 0));

        populator.generateChunkCallback(accessor, 0, 0, piece, 1, 1); // 重复回调 / duplicate callback
        assertEquals(1, populator.generateCalls);
    }

    @Test
    void unresolvableChunkSkipsGenerationWithoutNpe() {
        PopChunkManager manager = new PopChunkManager(SEED, () -> DimensionEnum.OVERWORLD.getDimensionData());
        fillPopulationWindow(manager);
        BaseFullChunk populationCenter = manager.getChunk(0, 0);
        // 4×1 区块：cX = 3 超出 PopChunkManager 的 3×3 窗口，getChunk 返回 null
        // 4x1 chunks: cX = 3 is outside the 3x3 window, so getChunk returns null
        TestPopulator populator = new TestPopulator(new SquarePiece(64, 16));

        assertDoesNotThrow(() -> populator.populate(manager, 0, 0, new NukkitRandom(SEED), populationCenter));

        assertEquals(0, populator.generateCalls);
        assertFalse(populator.hasWaiting(0, 0));
        assertTrue(this.scheduled.isEmpty());
    }

    @Test
    void callbackForUnregisteredStartChunkIsIgnored() {
        ChunkMapManager accessor = new ChunkMapManager(SEED, this.chunks);
        SquarePiece piece = new SquarePiece(32, 32);
        TestPopulator populator = new TestPopulator(piece);

        assertDoesNotThrow(() -> populator.generateChunkCallback(accessor, 4, 4, piece, 4, 4));
        assertEquals(0, populator.generateCalls);

        populator.registerWaiting(0, 0, Level.chunkHash(1, 0));
        populator.generateChunkCallback(accessor, 0, 0, piece, 1, 0);
        assertEquals(1, populator.generateCalls);

        assertDoesNotThrow(() -> populator.generateChunkCallback(accessor, 0, 0, piece, 1, 0));
        assertEquals(1, populator.generateCalls);
    }

    @Test
    void generateClearsWaitingEntryOnBothPaths() {
        ChunkMapManager accessor = new ChunkMapManager(SEED, this.chunks);

        SquarePiece piece = new SquarePiece(32, 32);
        TestPopulator populator = new TestPopulator(piece);
        populator.registerWaiting(0, 0, Level.chunkHash(1, 0));
        populator.runGenerate(accessor, 0, 0, piece);
        assertEquals(1, populator.generateCalls);
        assertFalse(populator.hasWaiting(0, 0));

        SquarePiece failing = new SquarePiece(32, 32, true);
        TestPopulator failingPopulator = new TestPopulator(failing);
        failingPopulator.registerWaiting(0, 0, Level.chunkHash(1, 0));
        assertThrows(RuntimeException.class, () -> failingPopulator.runGenerate(accessor, 0, 0, failing));
        assertEquals(1, failingPopulator.generateCalls);
        assertFalse(failingPopulator.hasWaiting(0, 0));
    }

    @Test
    void schedulingFailureAbandonsWaitingEntry() {
        BaseFullChunk accessorCenter = chunk(0, 0);
        chunk(1, 0, false);
        chunk(0, 1, false);
        chunk(1, 1, false);
        ChunkMapManager accessor = new ChunkMapManager(SEED, this.chunks);
        TestPopulator populator = new TestPopulator(new SquarePiece(32, 32));
        doThrow(new IllegalStateException("scheduler down"))
                .when(this.scheduler).scheduleAsyncTask(eq(InternalPlugin.INSTANCE), any(AsyncTask.class));

        assertDoesNotThrow(() -> populator.populate(accessor, 0, 0, new NukkitRandom(SEED), accessorCenter));

        assertEquals(0, populator.generateCalls);
        assertFalse(populator.hasWaiting(0, 0));
        assertTrue(this.scheduled.isEmpty());
    }

    @Test
    void allDependenciesGeneratedGeneratesSynchronously() {
        BaseFullChunk accessorCenter = chunk(0, 0);
        chunk(1, 0);
        chunk(0, 1);
        chunk(1, 1);
        ChunkMapManager accessor = new ChunkMapManager(SEED, this.chunks);
        SquarePiece piece = new SquarePiece(32, 32);
        TestPopulator populator = new TestPopulator(piece);

        populator.populate(accessor, 0, 0, new NukkitRandom(SEED), accessorCenter);

        assertEquals(1, populator.generateCalls);
        assertEquals(1, piece.generateCalls);
        assertFalse(populator.hasWaiting(0, 0));
        verify(this.scheduler, never()).scheduleAsyncTask(any(Plugin.class), any(AsyncTask.class));
    }

    private static boolean wellFitsInCenter(long worldSeed) {
        NukkitRandom random = new NukkitRandom(0xdeadbeef ^ worldSeed);
        if (random.nextBoundedInt(500) != 0) {
            return false;
        }
        int x = random.nextBoundedInt(16);
        int z = random.nextBoundedInt(16);
        return x >= 2 && x <= 13 && z >= 2 && z <= 13;
    }

    private void fillPopulationWindow(PopChunkManager manager) {
        for (int chunkX = 0; chunkX <= 2; chunkX++) {
            for (int chunkZ = 0; chunkZ <= 2; chunkZ++) {
                manager.setChunk(chunkX, chunkZ, chunk(chunkX, chunkZ));
            }
        }
    }

    private PopChunkManager manager() {
        PopChunkManager manager = new PopChunkManager(SEED, () -> DimensionEnum.OVERWORLD.getDimensionData());
        manager.setChunk(0, 0, this.center);
        return manager;
    }

    private BaseFullChunk chunk(int chunkX, int chunkZ) {
        return chunk(chunkX, chunkZ, true);
    }

    private BaseFullChunk chunk(int chunkX, int chunkZ, boolean generated) {
        return this.chunks.computeIfAbsent(Level.chunkHash(chunkX, chunkZ), ignored -> {
            LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(chunkX, chunkZ, this.provider);
            if (generated) {
                chunk.setGenerated();
            }
            return chunk;
        });
    }

    private static final class RecordingPopulator extends Populator {
        int calls;
        ChunkManager manager;
        FullChunk chunk;

        @Override
        public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
            this.calls++;
            this.manager = level;
            this.chunk = chunk;
            level.setBlockAt(3, 70, 5, BlockID.STONE);
            level.setBlockAt((2 << 4) + 3, 70, 5, BlockID.STONE);
        }
    }

    private static final class ChunkMapManager extends SimpleChunkManager {

        private final Map<Long, BaseFullChunk> chunks;

        ChunkMapManager(long seed, Map<Long, BaseFullChunk> chunks) {
            super(seed);
            this.chunks = chunks;
        }

        @Override
        public BaseFullChunk getChunk(int chunkX, int chunkZ) {
            return this.chunks.get(Level.chunkHash(chunkX, chunkZ));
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

    private static final class SquarePiece extends ScatteredStructurePiece {

        private final boolean failOnGenerate;
        int generateCalls;

        SquarePiece(int sizeX, int sizeZ) {
            this(sizeX, sizeZ, false);
        }

        SquarePiece(int sizeX, int sizeZ, boolean failOnGenerate) {
            super(new BlockVector3(0, 64, 0), new BlockVector3(sizeX, 8, sizeZ));
            this.failOnGenerate = failOnGenerate;
        }

        @Override
        public void generate(ChunkManager world, NukkitRandom random) {
            this.generateCalls++;
            if (this.failOnGenerate) {
                throw new IllegalStateException("generate failure");
            }
        }
    }

    private static final class TestPopulator extends PopulatorScatteredStructure {

        private final ScatteredStructurePiece piece;
        int generateCalls;

        TestPopulator(ScatteredStructurePiece piece) {
            this.piece = piece;
        }

        @Override
        protected ScatteredStructurePiece getPiece(int chunkX, int chunkZ) {
            return this.piece;
        }

        @Override
        protected boolean canGenerate(int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
            return true;
        }

        @Override
        protected void generate(ChunkManager level, int chunkX, int chunkZ, ScatteredStructurePiece piece) {
            this.generateCalls++;
            super.generate(level, chunkX, chunkZ, piece);
        }

        void registerWaiting(int chunkX, int chunkZ, long index) {
            Set<Long> indexes = new HashSet<>();
            indexes.add(index);
            this.waitingChunks.put(Level.chunkHash(chunkX, chunkZ), indexes);
        }

        boolean hasWaiting(int chunkX, int chunkZ) {
            return this.waitingChunks.containsKey(Level.chunkHash(chunkX, chunkZ));
        }

        void runGenerate(ChunkManager level, int chunkX, int chunkZ, ScatteredStructurePiece piece) {
            generate(level, chunkX, chunkZ, piece);
        }
    }
}
