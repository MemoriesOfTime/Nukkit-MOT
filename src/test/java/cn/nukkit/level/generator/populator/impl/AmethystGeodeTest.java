package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.ChunkRandom;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.level.generator.populator.type.PopulatorJigsawStructure;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.ServerScheduler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.mockito.Mockito.same;

/**
 * 紫水晶洞：分层半径、洞心 Y 范围、芽床比例、裂纹、紫水晶簇朝向，以及跨区块但不越出 3×3 窗口。
 * <p>
 * Amethyst geode: layer radii, centre-Y range, budding share, crack, cluster facing, and the
 * cross-chunk footprint that must stay inside the 3x3 population window.
 */
class AmethystGeodeTest {

    private static final long WORLD_SEED = 20261212L;
    /** 与 populator 一致的 rarity（1/24）。 / Rarity shared with the populator (1 in 24). */
    private static final int RARITY = 24;
    private static final int MIN_RADIUS = 4;
    private static final int RADIUS_RANGE = 5;
    private static final int MIN_BLOCK_Y = -64;
    private static final int MAX_BLOCK_Y = 319;
    private static final int MIN_CENTER_Y = -58;
    private static final int MAX_CENTER_Y = 30;
    private static final double OUTER_LAYER_WIDTH = 0.5;
    private static final double CALCITE_LIMIT = 1.5;
    private static final double AMETHYST_LIMIT = 2.5;
    /** 参与断言的洞数量；1/24 抽签下需要扫描的区块数远多于此。 / Geodes asserted on, many more chunks are scanned. */
    private static final int SAMPLES = 6;
    private static final int SEARCH_WIDTH = 40;
    private static final int SEARCH_LIMIT = 4000;

    private LevelProvider provider;
    private Level level;

    @BeforeAll
    static void initializeServer() {
        MockServer.init();
    }

    @BeforeEach
    void setUp() {
        MockServer.init();
        this.provider = mock(LevelProvider.class);
        this.level = mock(Level.class);
        when(this.level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        when(this.level.getMinBlockY()).thenReturn(MIN_BLOCK_Y);
        when(this.level.getMaxBlockY()).thenReturn(MAX_BLOCK_Y);
        // LevelDBChunk 从 provider.getLevel() 取维度数据；空实现会退化成 0 起始的旧维度
        // LevelDBChunk reads the dimension from provider.getLevel(); a null level would fall back to the legacy 0-based dimension
        when(this.provider.getLevel()).thenReturn(this.level);
        when(this.provider.getMinBlockY()).thenReturn(MIN_BLOCK_Y);
        when(this.provider.getMaxBlockY()).thenReturn(MAX_BLOCK_Y);
    }

    @Test
    void raritySkipsChunksThatLoseTheDraw() {
        int[] chunk = chunkWithoutGeode();
        Sample sample = sample(chunk[0], chunk[1]);

        assertTrue(isEmpty(sample, chunk[0], chunk[1]), "chunks outside the 1/24 draw must stay untouched");
    }

    @Test
    void blocksMatchTheDistanceLayers() {
        int[] placed = new int[3];
        for (Sample sample : samples(SAMPLES)) {
            Plan plan = sample.plan();
            for (int x = plan.centerX() - plan.radius(); x <= plan.centerX() + plan.radius(); x++) {
                for (int z = plan.centerZ() - plan.radius(); z <= plan.centerZ() + plan.radius(); z++) {
                    for (int y = plan.centerY() - plan.radius(); y <= plan.centerY() + plan.radius(); y++) {
                        int blockId = sample.blockId(x, y, z);
                        double distFromShell = distanceFromShell(plan, x, y, z);
                        String position = " at " + x + "," + y + "," + z;
                        if (distFromShell < 0) {
                            assertEquals(BlockID.AIR, blockId, "nothing may be placed outside the shell" + position);
                        } else if (blockId == BlockID.AIR) {
                            continue;   // 空腔或被裂纹掏空 / cavity or crack
                        } else if (blockId == BlockID.AMETHYST_CLUSTER) {
                            assertTrue(distFromShell > AMETHYST_LIMIT, "clusters only sit on the cavity wall" + position);
                        } else if (distFromShell <= OUTER_LAYER_WIDTH) {
                            assertEquals(BlockID.SMOOTH_BASALT, blockId, "outer layer" + position);
                            placed[0]++;
                        } else if (distFromShell <= CALCITE_LIMIT) {
                            assertEquals(BlockID.CALCITE, blockId, "calcite layer" + position);
                            placed[1]++;
                        } else if (distFromShell <= AMETHYST_LIMIT) {
                            assertTrue(blockId == BlockID.AMETHYST_BLOCK || blockId == BlockID.BUDDING_AMETHYST,
                                    "amethyst layer" + position + " holds id " + blockId);
                            placed[2]++;
                        } else {
                            assertEquals(BlockID.AIR, blockId, "no shell may grow inside the cavity" + position);
                        }
                    }
                }
            }
        }
        assertTrue(placed[0] > 0, "the smooth basalt rim must be present");
        assertTrue(placed[1] > 0, "the calcite layer must be present");
        assertTrue(placed[2] > 0, "the amethyst layer must be present");
    }

    @Test
    void blocksStayInsideTheVerticalRange() {
        int placed = 0;
        for (Sample sample : samples(SAMPLES)) {
            Plan plan = sample.plan();
            for (int x = plan.centerX() - plan.radius(); x <= plan.centerX() + plan.radius(); x++) {
                for (int z = plan.centerZ() - plan.radius(); z <= plan.centerZ() + plan.radius(); z++) {
                    for (int y = plan.centerY() - plan.radius(); y <= plan.centerY() + plan.radius(); y++) {
                        if (sample.blockId(x, y, z) == BlockID.AIR) {
                            continue;
                        }
                        assertTrue(y >= MIN_CENTER_Y && y <= MAX_CENTER_Y,
                                "geode block at y=" + y + " leaves the " + MIN_CENTER_Y + ".." + MAX_CENTER_Y + " range");
                        placed++;
                    }
                }
            }
        }
        assertTrue(placed > 0);
    }

    @Test
    void clustersFaceTheAmethystShell() {
        int clusters = 0;
        for (Sample sample : samples(SAMPLES)) {
            Plan plan = sample.plan();
            for (int x = plan.centerX() - plan.radius(); x <= plan.centerX() + plan.radius(); x++) {
                for (int z = plan.centerZ() - plan.radius(); z <= plan.centerZ() + plan.radius(); z++) {
                    for (int y = plan.centerY() - plan.radius(); y <= plan.centerY() + plan.radius(); y++) {
                        if (sample.blockId(x, y, z) != BlockID.AMETHYST_CLUSTER) {
                            continue;
                        }
                        clusters++;
                        int meta = sample.blockData(x, y, z);
                        BlockFace face = BlockFace.fromIndex(meta);
                        assertEquals(meta, face.getIndex(), "cluster facing must be a valid block face");
                        BlockFace back = face.getOpposite();
                        int attached = sample.blockId(x + back.getXOffset(), y + back.getYOffset(), z + back.getZOffset());
                        assertTrue(attached == BlockID.AMETHYST_BLOCK || attached == BlockID.BUDDING_AMETHYST,
                                "cluster at " + x + "," + y + "," + z + " faces id " + attached);
                    }
                }
            }
        }
        assertTrue(clusters > 0, "geodes must grow amethyst clusters");
    }

    @Test
    void buddingAmethystIsAPartOfTheAmethystLayer() {
        long amethyst = 0;
        long budding = 0;
        for (Sample sample : samples(SAMPLES)) {
            Plan plan = sample.plan();
            for (int x = plan.centerX() - plan.radius(); x <= plan.centerX() + plan.radius(); x++) {
                for (int z = plan.centerZ() - plan.radius(); z <= plan.centerZ() + plan.radius(); z++) {
                    for (int y = plan.centerY() - plan.radius(); y <= plan.centerY() + plan.radius(); y++) {
                        int blockId = sample.blockId(x, y, z);
                        if (blockId == BlockID.AMETHYST_BLOCK) {
                            amethyst++;
                        } else if (blockId == BlockID.BUDDING_AMETHYST) {
                            budding++;
                        }
                    }
                }
            }
        }

        double share = (double) budding / (amethyst + budding);
        assertTrue(share > 0.03 && share < 0.20, "budding amethyst share " + share + " is far from the 8.3% reference");
    }

    @Test
    void crackedShellLeavesHolesInTheAmethystBand() {
        int cracked = 0;
        for (Sample sample : samples(SAMPLES)) {
            Plan plan = sample.plan();
            boolean hole = false;
            for (int x = plan.centerX() - plan.radius(); x <= plan.centerX() + plan.radius() && !hole; x++) {
                for (int z = plan.centerZ() - plan.radius(); z <= plan.centerZ() + plan.radius() && !hole; z++) {
                    for (int y = plan.centerY() - plan.radius(); y <= plan.centerY() + plan.radius(); y++) {
                        double distFromShell = distanceFromShell(plan, x, y, z);
                        if (distFromShell > OUTER_LAYER_WIDTH && distFromShell <= AMETHYST_LIMIT
                                && sample.blockId(x, y, z) == BlockID.AIR) {
                            hole = true;
                            break;
                        }
                    }
                }
            }
            if (hole) {
                cracked++;
            }
        }
        assertTrue(cracked > 0, "95% of geodes carry a crack, so a shell hole must show up");
    }

    @Test
    void geodeSpillsIntoNeighbourChunksButNotBeyondTheWindow() {
        boolean acrossChunks = false;
        for (Sample sample : samples(SAMPLES)) {
            Plan plan = sample.plan();
            int centerChunkX = plan.centerX() >> 4;
            int centerChunkZ = plan.centerZ() >> 4;
            int placed = 0;
            for (int chunkX = centerChunkX - 1; chunkX <= centerChunkX + 1; chunkX++) {
                for (int chunkZ = centerChunkZ - 1; chunkZ <= centerChunkZ + 1; chunkZ++) {
                    int occupied = occupiedInChunk(sample, plan, chunkX, chunkZ);
                    placed += occupied;
                    if (chunkX != centerChunkX || chunkZ != centerChunkZ) {
                        acrossChunks |= occupied > 0;
                    }
                }
            }
            assertTrue(placed > 0, "the geode must place blocks");
        }
        assertTrue(acrossChunks, "geodes are wider than one chunk, so blocks must spill into the neighbour chunks");
    }

    /**
     * 按 PopulationTask 的顺序：3×3 区块先生成地形，再做中心区块的 population；洞在邻块的部分必须
     * 已经落在已生成区块里，而不是等待随后的生成把它抹掉。
     * <p>
     * Following PopulationTask's order: the 3x3 chunks are generated first and the centre chunk is
     * populated afterwards, so the geode's neighbour part lands in chunks that already exist instead
     * of waiting for a later generation pass that would erase it.
     */
    @Test
    void geodeKeepsItsNeighbourPartWhenChunksWereGeneratedFirst() {
        boolean acrossChunks = false;
        for (int[] chunk : geodeChunks(SAMPLES)) {
            ChunkMapManager world = new ChunkMapManager(WORLD_SEED, MIN_BLOCK_Y, MAX_BLOCK_Y);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    BaseFullChunk generated = emptyChunk(chunk[0] + dx, chunk[1] + dz);
                    generated.setGenerated();
                    world.setChunk(chunk[0] + dx, chunk[1] + dz, generated);
                }
            }

            Sample sample = sampleIn(world, chunk[0], chunk[1]);
            Plan plan = sample.plan();
            for (int x = plan.centerX() - plan.radius(); x <= plan.centerX() + plan.radius(); x++) {
                for (int z = plan.centerZ() - plan.radius(); z <= plan.centerZ() + plan.radius(); z++) {
                    for (int y = plan.centerY() - plan.radius(); y <= plan.centerY() + plan.radius(); y++) {
                        if ((x >> 4) == chunk[0] && (z >> 4) == chunk[1]) {
                            continue;
                        }
                        acrossChunks |= sample.blockId(x, y, z) != BlockID.AIR;
                    }
                }
            }
        }
        assertTrue(acrossChunks, "the generated neighbour chunks must keep the geode's blocks");
    }

    @Test
    void geodeDrawnFromTheDecorationStreamIsReplayedFromItsSavedState() {
        when(MockServer.get().getScheduler()).thenReturn(mock(ServerScheduler.class));
        when(this.level.getProvider()).thenReturn(this.provider);
        when(this.level.getGenerator()).thenReturn(mock(cn.nukkit.level.generator.Generator.class));
        PopulatorAmethystGeode geode = new PopulatorAmethystGeode();
        ChunkMapManager world = new ChunkMapManager(WORLD_SEED, MIN_BLOCK_Y, MAX_BLOCK_Y);
        int geodes = 0;
        for (int x = 0; x < 20 * RARITY; x++) {
            BaseFullChunk chunk = emptyChunk(x, 0);
            geode.populate(world, x, 0, new ChunkRandom(WORLD_SEED, x, 0), chunk);
            Map<String, Long> saved = chunk.getPendingStructures();
            if (saved.isEmpty()) continue;
            geodes++;
            PopulatorJigsawStructure.onLevelClosed(this.level);

            BaseFullChunk restored = emptyChunk(x, 0);
            geode.populate(world, x, 0, NukkitRandom.fromState(saved.values().iterator().next()), restored);
            PopulatorJigsawStructure.onLevelClosed(this.level);

            assertEquals(saved, restored.getPendingStructures(), "the saved state must win the rarity draw again");
        }
        assertEquals(20, geodes, 12, "about one in " + RARITY + " chunks carries a geode");
    }

    /**
     * 原始触发路径：邻块只 generated 时洞体只记录不写入；等覆盖区块 populate 后一次 flush，结果与
     * 直接 carve 完全一致，并对覆盖区块请求补光。
     * <p>
     * The original trigger path: a generated-only neighbour receives no carve writes; the deferred flush
     * after population matches the direct carve and requests the covered chunks' relight.
     */
    @Test
    void deferredGeodeFlushesTheSameCarveAfterPopulation() {
        int[] chunk = geodeChunks(1).get(0);
        Sample expected = sample(chunk[0], chunk[1]);
        Plan plan = expected.plan();

        ServerScheduler scheduler = mock(ServerScheduler.class);
        when(MockServer.get().getScheduler()).thenReturn(scheduler);
        when(this.level.getProvider()).thenReturn(this.provider);
        doCallRealMethod().when(this.level).runGenerationCallbacks(any(Runnable.class));
        when(this.level.getGenerator()).thenReturn(mock(cn.nukkit.level.generator.Generator.class));
        when(this.level.getSeed()).thenReturn(WORLD_SEED);
        doAnswer(invocation -> true).when(this.level).populateChunk(anyInt(), anyInt());

        ChunkMapManager world = new ChunkMapManager(WORLD_SEED, MIN_BLOCK_Y, MAX_BLOCK_Y);
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                world.setChunk(chunk[0] + dx, chunk[1] + dz, emptyChunk(chunk[0] + dx, chunk[1] + dz));
            }
        }
        when(this.level.getChunkIfLoaded(anyInt(), anyInt()))
                .thenAnswer(invocation -> world.getChunk(invocation.getArgument(0), invocation.getArgument(1)));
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
        }).when(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), any(Runnable.class), eq(5));
        List<Runnable> relights = new ArrayList<>();
        doAnswer(invocation -> {
            relights.add(invocation.getArgument(1));
            return null;
        }).when(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), any(Runnable.class), eq(20));

        new PopulatorAmethystGeode().populate(world, chunk[0], chunk[1],
                new NukkitRandom(chunkSeed(chunk[0], chunk[1])), world.getChunk(chunk[0], chunk[1]));

        for (int x = plan.centerX() - plan.radius(); x <= plan.centerX() + plan.radius(); x++) {
            for (int z = plan.centerZ() - plan.radius(); z <= plan.centerZ() + plan.radius(); z++) {
                for (int y = plan.centerY() - plan.radius(); y <= plan.centerY() + plan.radius(); y++) {
                    assertEquals(BlockID.AIR, world.getBlockIdAt(x, y, z),
                            "a generated-only neighbour must not receive the carve at " + x + "," + y + "," + z);
                }
            }
        }
        assertEquals(1, populationRetries.size(), "the gate must wait for the footprint's population");

        for (BaseFullChunk footprintChunk : world.chunks.values()) {
            footprintChunk.setPopulated();
        }
        populationRetries.get(0).run();

        for (int x = plan.centerX() - plan.radius(); x <= plan.centerX() + plan.radius(); x++) {
            for (int z = plan.centerZ() - plan.radius(); z <= plan.centerZ() + plan.radius(); z++) {
                for (int y = plan.centerY() - plan.radius(); y <= plan.centerY() + plan.radius(); y++) {
                    assertEquals(expected.blockId(x, y, z), world.getBlockIdAt(x, y, z),
                            "the buffered carve must match the direct carve at " + x + "," + y + "," + z);
                    assertEquals(expected.blockData(x, y, z), world.getBlockDataAt(x, y, z),
                            "the buffered cluster facing must match the direct carve at " + x + "," + y + "," + z);
                }
            }
        }

        assertEquals(1, relights.size(), "the deferred flush must schedule the footprint relight");
        relights.get(0).run();
        int footprint = 0;
        for (int cx = (plan.centerX() - plan.radius()) >> 4; cx <= (plan.centerX() + plan.radius()) >> 4; cx++) {
            for (int cz = (plan.centerZ() - plan.radius()) >> 4; cz <= (plan.centerZ() + plan.radius()) >> 4; cz++) {
                verify(this.level).tryScheduleStructureRelight(eq(cx), eq(cz), same(world.getChunk(cx, cz)), any());
                footprint++;
            }
        }
        verify(this.level, times(footprint)).tryScheduleStructureRelight(anyInt(), anyInt(), any(), any());
    }

    @Test
    void geodeKeepsBlocksThatVanillaFeaturesCannotReplace() {
        int[] chunk = geodeChunks(1).get(0);
        Sample sample = sample(chunk[0], chunk[1]);
        Plan plan = sample.plan();
        int[] protectedIds = {BlockID.BEDROCK, BlockID.MONSTER_SPAWNER, BlockID.CHEST, BlockID.END_PORTAL_FRAME,
                BlockID.REINFORCED_DEEPSLATE, BlockID.TRIAL_SPAWNER, BlockID.VAULT};
        for (int i = 0; i < protectedIds.length; i++) {
            sample.world().setBlockAt(plan.centerX() + i - 3, plan.centerY(), plan.centerZ(), protectedIds[i]);
        }
        sample.world().setBlockAt(plan.centerX(), plan.centerY() - 1, plan.centerZ(), BlockID.STONE);

        sampleIn(sample.world(), chunk[0], chunk[1]);

        for (int i = 0; i < protectedIds.length; i++) {
            assertEquals(protectedIds[i], sample.blockId(plan.centerX() + i - 3, plan.centerY(), plan.centerZ()));
        }
        assertEquals(BlockID.AIR, sample.blockId(plan.centerX(), plan.centerY() - 1, plan.centerZ()));
    }

    @Test
    void sameChunkSeedProducesTheSameGeode() {
        int[] chunk = geodeChunks(1).get(0);
        Sample first = sample(chunk[0], chunk[1]);
        Sample second = sample(chunk[0], chunk[1]);
        Plan plan = first.plan();

        for (int x = plan.centerX() - plan.radius(); x <= plan.centerX() + plan.radius(); x++) {
            for (int z = plan.centerZ() - plan.radius(); z <= plan.centerZ() + plan.radius(); z++) {
                for (int y = plan.centerY() - plan.radius(); y <= plan.centerY() + plan.radius(); y++) {
                    assertEquals(first.blockId(x, y, z), second.blockId(x, y, z), "block at " + x + "," + y + "," + z);
                }
            }
        }
    }

    private List<Sample> samples(int count) {
        List<Sample> samples = new ArrayList<>();
        for (int[] chunk : geodeChunks(count)) {
            samples.add(sample(chunk[0], chunk[1]));
        }
        return samples;
    }

    /**
     * 在 5×5 区块的空白世界里运行一次 populator，并返回洞体参数与方块访问器。
     * <p>
     * Runs the populator once in an empty 5x5 chunk world and returns the geode parameters plus a
     * block accessor.
     */
    private Sample sample(int chunkX, int chunkZ) {
        ChunkMapManager world = new ChunkMapManager(WORLD_SEED, MIN_BLOCK_Y, MAX_BLOCK_Y);
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                world.setChunk(chunkX + dx, chunkZ + dz, emptyChunk(chunkX + dx, chunkZ + dz));
            }
        }
        return sampleIn(world, chunkX, chunkZ);
    }

    private static Sample sampleIn(ChunkMapManager world, int chunkX, int chunkZ) {
        new PopulatorAmethystGeode().populate(world, chunkX, chunkZ,
                new NukkitRandom(chunkSeed(chunkX, chunkZ)), world.getChunk(chunkX, chunkZ));
        return new Sample(plan(chunkX, chunkZ), world);
    }

    /**
     * 统计一个区块在洞体高度范围内的方块数，并断言它们都落在洞体包围盒里。
     * <p>
     * Counts the blocks of one chunk inside the geode's height range and asserts they all sit inside
     * the geode's bounding box.
     */
    private static int occupiedInChunk(Sample sample, Plan plan, int chunkX, int chunkZ) {
        int occupied = 0;
        for (int x = chunkX << 4; x <= (chunkX << 4) + 15; x++) {
            for (int z = chunkZ << 4; z <= (chunkZ << 4) + 15; z++) {
                for (int y = plan.centerY() - plan.radius(); y <= plan.centerY() + plan.radius(); y++) {
                    if (sample.blockId(x, y, z) == BlockID.AIR) {
                        continue;
                    }
                    assertTrue(Math.abs(x - plan.centerX()) <= plan.radius()
                                    && Math.abs(z - plan.centerZ()) <= plan.radius(),
                            "geode block at " + x + "," + y + "," + z + " leaves its bounding box");
                    occupied++;
                }
            }
        }
        return occupied;
    }

    private BaseFullChunk emptyChunk(int chunkX, int chunkZ) {
        return LevelDBChunk.getEmptyChunk(chunkX, chunkZ, this.provider);
    }

    private static boolean isEmpty(Sample sample, int chunkX, int chunkZ) {
        for (int y = MIN_BLOCK_Y; y <= MAX_CENTER_Y; y++) {
            for (int x = chunkX << 4; x <= (chunkX << 4) + 15; x++) {
                for (int z = chunkZ << 4; z <= (chunkZ << 4) + 15; z++) {
                    if (sample.blockId(x, y, z) != BlockID.AIR) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * 前 count 个通过 1/24 抽签的区块；种子与 Normal.populateChunk 一致。
     * <p>
     * The first chunks that pass the 1-in-24 draw, seeded the same way as Normal.populateChunk.
     */
    private static List<int[]> geodeChunks(int count) {
        List<int[]> found = new ArrayList<>();
        for (int index = 0; index < SEARCH_LIMIT && found.size() < count; index++) {
            int chunkX = index % SEARCH_WIDTH - 10;
            int chunkZ = index / SEARCH_WIDTH - 10;
            if (new NukkitRandom(chunkSeed(chunkX, chunkZ)).nextBoundedInt(RARITY) == 0) {
                found.add(new int[]{chunkX, chunkZ});
            }
        }
        assertEquals(count, found.size(), "not enough geode chunks inside the search window");
        return found;
    }

    private static int[] chunkWithoutGeode() {
        for (int index = 0; index < SEARCH_LIMIT; index++) {
            int chunkX = index % SEARCH_WIDTH - 10;
            int chunkZ = index / SEARCH_WIDTH - 10;
            if (new NukkitRandom(chunkSeed(chunkX, chunkZ)).nextBoundedInt(RARITY) != 0) {
                return new int[]{chunkX, chunkZ};
            }
        }
        throw new IllegalStateException("every scanned chunk passed the rarity draw");
    }

    /**
     * 复制 populator 的抽样顺序以还原洞心与半径；第一个抽签在挑选区块时已消费。
     * <p>
     * Mirrors the populator's draw order to recover the centre and radius; the rarity draw is
     * already consumed when the chunk is picked.
     */
    private static Plan plan(int chunkX, int chunkZ) {
        NukkitRandom random = new NukkitRandom(chunkSeed(chunkX, chunkZ));
        random.nextBoundedInt(RARITY);
        int centerX = (chunkX << 4) + random.nextBoundedInt(16);
        int centerZ = (chunkZ << 4) + random.nextBoundedInt(16);
        int radius = MIN_RADIUS + random.nextBoundedInt(RADIUS_RANGE);
        random.nextBoundedInt(100);   // 裂纹开关 / crack toggle
        random.nextBoundedInt(360);   // 裂纹方向 / crack angle
        int minCenterY = Math.max(MIN_BLOCK_Y, MIN_CENTER_Y) + radius;
        int maxCenterY = Math.min(MAX_BLOCK_Y - 1, MAX_CENTER_Y) - radius;
        int centerY = minCenterY + random.nextBoundedInt(maxCenterY - minCenterY + 1);
        return new Plan(centerX, centerY, centerZ, radius);
    }

    private static long chunkSeed(int chunkX, int chunkZ) {
        return 0xdeadbeef ^ (chunkX << 8) ^ chunkZ ^ WORLD_SEED;
    }

    private static double distanceFromShell(Plan plan, int x, int y, int z) {
        double dx = x - plan.centerX() + 0.5;
        double dy = y - plan.centerY() + 0.5;
        double dz = z - plan.centerZ() + 0.5;
        return plan.radius() - Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** 洞心与半径；与 populator 的 Plan 顺序一致。 / Centre and radius, in the populator's draw order. */
    private record Plan(int centerX, int centerY, int centerZ, int radius) {
    }

    private record Sample(Plan plan, ChunkMapManager world) {
        int blockId(int x, int y, int z) {
            return this.world.getBlockIdAt(x, y, z);
        }

        int blockData(int x, int y, int z) {
            return this.world.getBlockDataAt(x, y, z);
        }
    }

    /**
     * 无界区块访问器：为断言保留 5×5 区块，写入窗口外的方块不会被丢弃。
     * <p>
     * Unbounded chunk accessor that keeps a 5x5 world, so writes outside the population window survive.
     */
    private static final class ChunkMapManager extends SimpleChunkManager {

        private final Map<Long, BaseFullChunk> chunks = new HashMap<>();
        private final int minBlockY;
        private final int maxBlockY;

        ChunkMapManager(long seed, int minBlockY, int maxBlockY) {
            super(seed);
            this.minBlockY = minBlockY;
            this.maxBlockY = maxBlockY;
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
            return this.minBlockY;
        }

        @Override
        public int getMaxBlockY() {
            return this.maxBlockY;
        }
    }
}
