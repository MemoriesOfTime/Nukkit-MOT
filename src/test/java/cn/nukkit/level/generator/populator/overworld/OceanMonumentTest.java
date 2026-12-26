package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.MockServer;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.Biome;
import cn.nukkit.level.biome.BiomeSelector;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.*;
import cn.nukkit.level.generator.math.BoundingBox;
import cn.nukkit.level.generator.structure.OceanMonumentPieces;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.AsyncTask;
import cn.nukkit.scheduler.ServerScheduler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 海底神殿：包围盒、候选分布、群系闸门、远古守卫者高度与 populator 接线。
 * <p>
 * Ocean monument: bounding box, candidate spread, biome gate, elder guardian heights and populator wiring.
 */
class OceanMonumentTest {

    private static final long SEED = 123456789L;
    private static final int SPACING = 32;
    private static final int RANGE = 27;
    /** 双层柏林噪声下的深海候选点。<p>Deep ocean candidate under double Perlin noise. */
    private static final long WIRING_SEED = 1L;
    private static final int CANDIDATE_X = 74;
    private static final int CANDIDATE_Z = 73;
    /** 同样是候选区块，但群系闸门不通过 / also a candidate chunk, rejected by the biome gate. */
    private static final int REJECTED_X = -17;
    private static final int REJECTED_Z = 13;
    private static final int CHUNK_SLACK = 2;

    private LevelProvider provider;
    private ServerScheduler scheduler;
    private final List<AsyncTask> scheduled = new ArrayList<>();
    private final Map<Long, BaseFullChunk> chunks = new HashMap<>();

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
        Level level = mock(Level.class);
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        when(level.getMinBlockY()).thenReturn(-64);
        when(level.getMaxBlockY()).thenReturn(319);
        when(this.provider.getLevel()).thenReturn(level);
        when(this.provider.getMinBlockY()).thenReturn(-64);
        when(this.provider.getMaxBlockY()).thenReturn(319);
        when(this.provider.getChunk(anyInt(), anyInt(), eq(true))).thenAnswer(invocation ->
                chunk(invocation.getArgument(0), invocation.getArgument(1)));

        this.scheduler = mock(ServerScheduler.class);
        when(MockServer.get().getScheduler()).thenReturn(this.scheduler);
        lenient().doAnswer(invocation -> {
            this.scheduled.add(invocation.getArgument(1));
            return null;
        }).when(this.scheduler).scheduleAsyncTask(eq(InternalPlugin.INSTANCE), any(AsyncTask.class));
    }

    @Test
    void boundingBoxIs58By23AtBaseY39() {
        BoundingBox box = new OceanMonumentPieces.MonumentBuilding(new NukkitRandom(1L), 0, 0, BlockFace.NORTH).getBoundingBox();

        assertEquals(0, box.x0);
        assertEquals(OceanMonumentPieces.MONUMENT_MIN_Y, box.y0);
        assertEquals(0, box.z0);
        assertEquals(57, box.x1);
        assertEquals(OceanMonumentPieces.MONUMENT_MAX_Y, box.y1);
        assertEquals(57, box.z1);
        assertEquals(58, box.getXSpan());
        assertEquals(23, box.getYSpan());
        assertEquals(58, box.getZSpan());
    }

    @Test
    void monumentOriginCoversFiveByFiveChunks() {
        // OceanMonumentStart 以 (chunkX << 4) - 21 为原点
        BoundingBox box = new OceanMonumentPieces.MonumentBuilding(new NukkitRandom(2L), -21, -21, BlockFace.SOUTH).getBoundingBox();

        int coveredChunks = 0;
        for (int chunkX = box.x0 >> 4; chunkX <= box.x1 >> 4; chunkX++) {
            for (int chunkZ = box.z0 >> 4; chunkZ <= box.z1 >> 4; chunkZ++) {
                if (box.intersects(new BoundingBox(chunkX << 4, chunkZ << 4, (chunkX << 4) + 15, (chunkZ << 4) + 15))) {
                    coveredChunks++;
                }
            }
        }

        assertEquals(-2, box.x0 >> 4);
        assertEquals(2, box.x1 >> 4);
        assertEquals(-2, box.z0 >> 4);
        assertEquals(2, box.z1 >> 4);
        assertEquals(25, coveredChunks);
    }

    @Test
    void candidateSelectionIsOneTriangularDrawPerRegion() {
        // 参考 PNX StructureRandomSpreadPlacement（TRIANGULAR = 两次 nextBoundedInt(27) 取平均），salt 10387313
        int[][] expected = {
                {0, 0, 7, 11},
                {1, 0, 49, 14},
                {0, 1, 14, 47},
                {-1, -1, -22, -30},
                {3, -2, 112, -52}
        };

        int triangularOnly = 0;
        for (int regionX = -4; regionX <= 4; regionX++) {
            for (int regionZ = -4; regionZ <= 4; regionZ++) {
                assertEquals(regionX, PopulatorOceanMonument.regionCoordinate(regionX * SPACING), "negative-safe region index");
                assertEquals(regionZ, PopulatorOceanMonument.regionCoordinate(regionZ * SPACING), "negative-safe region index");

                int[] candidate = findCandidate(regionX, regionZ);
                int offsetX = candidate[0] - regionX * SPACING;
                int offsetZ = candidate[1] - regionZ * SPACING;
                assertTrue(offsetX >= 0 && offsetX < RANGE, "x offset outside 0..26 at region " + regionX + "," + regionZ);
                assertTrue(offsetZ >= 0 && offsetZ < RANGE, "z offset outside 0..26 at region " + regionX + "," + regionZ);

                NukkitRandom linear = PopulatorOceanMonument.randomWithSeed(
                        PopulatorOceanMonument.regionSeed(SEED, regionX, regionZ));
                if (offsetX != linear.nextBoundedInt(RANGE) || offsetZ != linear.nextBoundedInt(RANGE)) {
                    triangularOnly++;
                }
            }
        }

        assertTrue(triangularOnly > 0, "offsets must average two draws, not take a single draw");
        for (int[] region : expected) {
            int[] candidate = findCandidate(region[0], region[1]);
            assertEquals(region[2], candidate[0], "region " + region[0] + "," + region[1]);
            assertEquals(region[3], candidate[1], "region " + region[0] + "," + region[1]);
        }
    }

    @Test
    void biomeGateAcceptsOceanAndRejectsDesert() {
        assertTrue(new PopulatorOceanMonument(new OceanOrDesertSelector(null)).hasValidBiomes(0, 0));
        assertTrue(new PopulatorOceanMonument(new OceanOrDesertSelector(null)).hasValidBiomes(-37, 84));

        assertFalse(new PopulatorOceanMonument(new OceanOrDesertSelector(new int[]{0, 0})).hasValidBiomes(0, 0));
        assertFalse(new PopulatorOceanMonument(new OceanOrDesertSelector(new int[]{36, 8})).hasValidBiomes(0, 0),
                "a desert sample at the outer edge of radius 29 must reject the site");
    }

    @Test
    void shallowWaterIsAllowedOnlyOutsideTheDeepOceanCore() {
        for (int shallowX : new int[]{8, 24, 28}) {
            var selector = new BiomeSelector(NukkitRandom.seeded(SEED), SEED) {
                @Override
                public Biome pickBiome(int x, int z) {
                    return x == shallowX && z == 8 ? EnumBiome.OCEAN.biome : EnumBiome.DEEP_COLD_OCEAN.biome;
                }
            };
            assertEquals(shallowX > 24, new PopulatorOceanMonument(selector).hasValidBiomes(0, 0));
        }
    }

    @Test
    void elderGuardianHeightsFollowPieceBoundingBox() {
        // MonumentBuilding: 翼房 y0 = 39 + 1，顶层房间 y0 = 39 + 13
        BoundingBox wing = new BoundingBox(0, OceanMonumentPieces.MONUMENT_MIN_Y + 1, 0, 22, OceanMonumentPieces.MONUMENT_MIN_Y + 8, 20);
        BoundingBox penthouse = new BoundingBox(0, OceanMonumentPieces.MONUMENT_MIN_Y + 13, 0, 13, OceanMonumentPieces.MONUMENT_MIN_Y + 17, 13);

        assertEquals(53, OceanMonumentPieces.elderGuardianWorldY(penthouse, OceanMonumentPieces.ELDER_GUARDIAN_PIECE_POSITIONS[0]));
        assertEquals(42, OceanMonumentPieces.elderGuardianWorldY(wing, OceanMonumentPieces.ELDER_GUARDIAN_PIECE_POSITIONS[1]));
        assertEquals(45, OceanMonumentPieces.elderGuardianWorldY(wing, OceanMonumentPieces.ELDER_GUARDIAN_PIECE_POSITIONS[2]));

        for (int[] position : OceanMonumentPieces.ELDER_GUARDIAN_PIECE_POSITIONS) {
            int worldY = OceanMonumentPieces.elderGuardianWorldY(wing, position);
            assertTrue(worldY >= OceanMonumentPieces.MONUMENT_MIN_Y && worldY <= OceanMonumentPieces.MONUMENT_MAX_Y,
                    "elder guardian must sit inside the monument box");
        }
    }

    @Test
    void initRegistersExactlyOneMonumentPopulator() {
        assertTrue(PopulatorOceanMonument.isCandidateChunk(WIRING_SEED, CANDIDATE_X, CANDIDATE_Z));
        assertTrue(new PopulatorOceanMonument(new BiomeSelector(NukkitRandom.seeded(WIRING_SEED), WIRING_SEED))
                .hasValidBiomes(CANDIDATE_X, CANDIDATE_Z));
        for (Generator generator : List.of(new Normal(), new OldNormal())) {
            int x = generator instanceof OldNormal ? 14 : CANDIDATE_X;
            int z = generator instanceof OldNormal ? 2 : CANDIDATE_Z;
            PopChunkManager manager = manager(x, z);
            // Level.getGenerator() 在主线程 init 一次，随后用 PopChunkManager 再 init 一次
            // Level.getGenerator() calls init twice: once on the primary thread, once with a PopChunkManager
            generator.init(manager, new NukkitRandom(WIRING_SEED));
            generator.init(manager, new NukkitRandom(WIRING_SEED));

            generator.populateStructure(x, z);

            assertEquals(1, monumentTasks().size(), generator.getClass().getSimpleName()
                    + " must register exactly one PopulatorOceanMonument");
            this.scheduled.clear();
        }
    }

    @Test
    void candidateRejectedByBiomeGateSchedulesNoMonumentTask() {
        assertTrue(PopulatorOceanMonument.isCandidateChunk(WIRING_SEED, REJECTED_X, REJECTED_Z));
        Normal normal = new Normal();
        normal.init(manager(REJECTED_X, REJECTED_Z), new NukkitRandom(WIRING_SEED));

        normal.populateStructure(REJECTED_X, REJECTED_Z);

        assertTrue(monumentTasks().isEmpty(), "the biome gate must reject non-ocean candidates");
    }

    @Test
    @SuppressWarnings("deprecation")
    void oldOceanSiteUsesTheNewClimateButExplicitVersionStillReturnsOcean() {
        BiomeSelector selector = new BiomeSelector(NukkitRandom.seeded(WIRING_SEED), WIRING_SEED);
        assertTrue(PopulatorOceanMonument.isCandidateChunk(WIRING_SEED, 14, 2));
        assertEquals(EnumBiome.OCEAN.biome, selector.pickBiome(232, 40, 0));
        assertEquals(EnumBiome.DESERT.biome, selector.pickBiome(232, 40));
        assertFalse(new PopulatorOceanMonument(selector).hasValidBiomes(14, 2));
        assertTrue(PopulatorOceanMonument.isCandidateChunk(WIRING_SEED, -109, 134));
        assertEquals(EnumBiome.OCEAN.biome, selector.pickBiome(-1736, 2152, 0));
        assertEquals(EnumBiome.FOREST.biome, selector.pickBiome(-1736, 2152));
        assertFalse(new PopulatorOceanMonument(selector).hasValidBiomes(-109, 134));
    }

    @Test
    void generatedMonumentChunksArePostProcessedWithoutScheduling() {
        Map<Long, BaseFullChunk> generated = new HashMap<>();
        for (int chunkX = CANDIDATE_X - CHUNK_SLACK; chunkX <= CANDIDATE_X + CHUNK_SLACK; chunkX++) {
            for (int chunkZ = CANDIDATE_Z - CHUNK_SLACK; chunkZ <= CANDIDATE_Z + CHUNK_SLACK; chunkZ++) {
                BaseFullChunk chunk = emptyChunk(chunkX, chunkZ);
                chunk.setGenerated();
                generated.put(Level.chunkHash(chunkX, chunkZ), chunk);
            }
        }
        SimpleChunkManager manager = new ChunkMapManager(WIRING_SEED, generated);

        new PopulatorOceanMonument(new OceanOrDesertSelector(null)).populate(manager, CANDIDATE_X, CANDIDATE_Z,
                new NukkitRandom(WIRING_SEED), generated.get(Level.chunkHash(CANDIDATE_X, CANDIDATE_Z)));

        assertEquals(0, this.scheduled.size(), "fully generated footprint needs no async task");
        assertTrue(anyMonumentBlock(generated), "generated chunks must be post-processed in place");
    }

    /**
     * 扫描整个 32×32 区域，要求恰好一个候选区块。
     * <p>
     * Scans the whole 32x32 region and requires exactly one candidate chunk.
     */
    private static int[] findCandidate(int regionX, int regionZ) {
        int[] found = null;
        for (int offsetX = 0; offsetX < SPACING; offsetX++) {
            for (int offsetZ = 0; offsetZ < SPACING; offsetZ++) {
                int chunkX = regionX * SPACING + offsetX;
                int chunkZ = regionZ * SPACING + offsetZ;
                if (!PopulatorOceanMonument.isCandidateChunk(SEED, chunkX, chunkZ)) {
                    continue;
                }
                assertNull(found, "region " + regionX + "," + regionZ + " holds more than one candidate");
                found = new int[]{chunkX, chunkZ};
            }
        }
        assertNotNull(found, "region " + regionX + "," + regionZ + " holds no candidate");
        return found;
    }

    private List<AsyncTask> monumentTasks() {
        return this.scheduled.stream()
                .filter(task -> task.getClass().getEnclosingClass() == PopulatorOceanMonument.class)
                .toList();
    }

    private static boolean anyMonumentBlock(Map<Long, BaseFullChunk> chunks) {
        for (BaseFullChunk chunk : chunks.values()) {
            for (int y = OceanMonumentPieces.MONUMENT_MIN_Y; y <= OceanMonumentPieces.MONUMENT_MAX_Y; y++) {
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        if (chunk.getBlockId(x, y, z) != 0) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private PopChunkManager manager(int chunkX, int chunkZ) {
        PopChunkManager manager = new PopChunkManager(WIRING_SEED, () -> DimensionEnum.OVERWORLD.getDimensionData());
        manager.setChunk(chunkX, chunkZ, chunk(chunkX, chunkZ));
        return manager;
    }

    private BaseFullChunk chunk(int chunkX, int chunkZ) {
        return this.chunks.computeIfAbsent(Level.chunkHash(chunkX, chunkZ), ignored -> emptyChunk(chunkX, chunkZ));
    }

    private BaseFullChunk emptyChunk(int chunkX, int chunkZ) {
        return LevelDBChunk.getEmptyChunk(chunkX, chunkZ, this.provider);
    }

    /** 全海洋 selector，可选一个沙漠采样点。 / Ocean-only selector with an optional desert sample. */
    private static final class OceanOrDesertSelector extends BiomeSelector {
        private final int[] desert;

        OceanOrDesertSelector(int[] desert) {
            super(new NukkitRandom(SEED));
            this.desert = desert;
        }

        @Override
        public Biome pickBiome(int x, int z) {
            return this.desert != null && x == this.desert[0] && z == this.desert[1]
                    ? EnumBiome.DESERT.getBiome()
                    : EnumBiome.OCEAN.getBiome();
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
}
