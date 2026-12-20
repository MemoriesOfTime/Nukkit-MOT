package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.BlockPalette;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.level.generator.loot.TrailRuinsChest;
import cn.nukkit.level.generator.structure.TrailRuinsStructure;
import cn.nukkit.level.generator.structure.data.JigsawTemplate;
import cn.nukkit.level.generator.structure.data.JigsawTemplates;
import cn.nukkit.level.generator.structure.jigsaw.JigsawPiece;
import cn.nukkit.level.generator.structure.jigsaw.PoolElement;
import cn.nukkit.level.generator.structure.jigsaw.StructurePool;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.BlockFace;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 古迹废墟：模板与连接点覆盖、候选分布、群系闸门、拼装布局、沙砾改写与 populator 接线。
 * <p>
 * Trail ruins: template/connector coverage, candidate spread, biome gate, assembled layout, gravel
 * rewriting and populator wiring.
 */
class TrailRuinsTest {

    private static final long SEED = 20260531L;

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
        Level level = mock(Level.class);
        when(level.getMinBlockY()).thenReturn(-64);
        when(level.getMaxBlockY()).thenReturn(319);
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        this.provider = mock(LevelProvider.class);
        when(this.provider.getLevel()).thenReturn(level);
        when(this.provider.getMinBlockY()).thenReturn(-64);
        when(this.provider.getMaxBlockY()).thenReturn(319);
        this.scheduler = mock(ServerScheduler.class);
        when(MockServer.get().getScheduler()).thenReturn(this.scheduler);
    }

    @Test
    void loadsAllTrailRuinsTemplatesAndCoversEveryConnector() {
        long count = JigsawTemplates.names().stream().filter(name -> name.startsWith("trail_ruins/")).count();
        assertEquals(84, count);

        Set<String> templates = new HashSet<>();
        for (String poolName : TrailRuinsStructure.jigsaw().pools().names()) {
            StructurePool pool = TrailRuinsStructure.jigsaw().pools().get(poolName);
            for (PoolElement element : pool.elements()) {
                templates.add(element.templateName());
                JigsawTemplate template = JigsawTemplates.require(element.templateName());
                for (JigsawTemplate.Jigsaw jigsaw : template.getJigsaws()) {
                    assertNotNull(jigsaw.orientation(), element.templateName() + " connector "
                            + jigsaw.x() + "," + jigsaw.y() + "," + jigsaw.z() + " has no orientation");
                    assertFalse(jigsaw.name().isEmpty(),
                            element.templateName() + " connector " + jigsaw.x() + "," + jigsaw.y() + ","
                                    + jigsaw.z() + " has no name");
                }
            }
        }
        assertEquals(84, templates.size(), "every template must appear in exactly one pool");
    }

    @Test
    void verticalTowerConnectorIsAlignedWithVanillaTopFace() {
        JigsawTemplate.Jigsaw vertical = JigsawTemplates.require("trail_ruins/tower/tower_1")
                .getJigsaws().get(4);

        assertNotNull(vertical.orientation());
        assertEquals(BlockFace.UP, vertical.orientation().facing());
        assertEquals(BlockFace.NORTH, vertical.orientation().top());
        assertFalse(vertical.orientation().rollable());
        assertEquals("trail_ruins/tower/tower_top", vertical.pool());
        assertEquals("tower_bottom_1", vertical.name());

        JigsawTemplate.Jigsaw towerTop = JigsawTemplates.require("trail_ruins/tower/tower_top_1")
                .getJigsaws().get(0);
        assertNotNull(towerTop.orientation());
        assertEquals(BlockFace.DOWN, towerTop.orientation().facing());
        assertEquals(BlockFace.NORTH, towerTop.orientation().top());
        assertFalse(towerTop.orientation().rollable());
    }

    @Test
    void candidateChunksAreLinearAndUniquePerRegion() {
        int candidates = 0;
        for (int chunkX = 0; chunkX < PopulatorTrailRuins.SPACING; chunkX++) {
            for (int chunkZ = 0; chunkZ < PopulatorTrailRuins.SPACING; chunkZ++) {
                if (PopulatorTrailRuins.isCandidateChunk(SEED, chunkX, chunkZ)) {
                    candidates++;
                    assertTrue(chunkX < PopulatorTrailRuins.SPACING && chunkZ < PopulatorTrailRuins.SPACING);
                }
            }
        }
        assertEquals(1, candidates);

        int[] candidate = candidateChunk(SEED);
        assertTrue(PopulatorTrailRuins.isCandidateChunk(SEED, candidate[0], candidate[1]));
        assertFalse(PopulatorTrailRuins.isCandidateChunk(SEED, candidate[0] + 1, candidate[1]));
    }

    @Test
    void biomeGateCoversTaigaJungleAndBirchFamilies() {
        assertTrue(PopulatorTrailRuins.isTrailRuinsBiome(EnumBiome.TAIGA.id));
        assertTrue(PopulatorTrailRuins.isTrailRuinsBiome(EnumBiome.COLD_TAIGA.id));
        assertTrue(PopulatorTrailRuins.isTrailRuinsBiome(EnumBiome.JUNGLE.id));
        assertTrue(PopulatorTrailRuins.isTrailRuinsBiome(EnumBiome.BIRCH_FOREST_M.id));
        assertTrue(PopulatorTrailRuins.isTrailRuinsBiome(EnumBiome.MEGA_SPRUCE_TAIGA.id));
        assertFalse(PopulatorTrailRuins.isTrailRuinsBiome(EnumBiome.BIRCH_FOREST.id));
        assertFalse(PopulatorTrailRuins.isTrailRuinsBiome(EnumBiome.JUNGLE_EDGE.id));
        assertFalse(PopulatorTrailRuins.isTrailRuinsBiome(EnumBiome.PLAINS.id));
        assertFalse(PopulatorTrailRuins.isTrailRuinsBiome(EnumBiome.DESERT.id));
        assertFalse(PopulatorTrailRuins.isTrailRuinsBiome(EnumBiome.OCEAN.id));
        assertFalse(PopulatorTrailRuins.isTrailRuinsBiome(256 + EnumBiome.TAIGA.id));
        assertFalse(PopulatorTrailRuins.isTrailRuinsBiome(EnumBiome.JUNGLE.id - 256));
    }

    @Test
    void assemblesTowersRoadsBuildingsAndDecorWithoutJigsawOrInfoUpdate() {
        Set<String> groups = new HashSet<>();
        for (long seed = 0; seed < 8; seed++) {
            Run run = generate(seed);

            assertFalse(run.placement.layout().isEmpty(), "seed " + seed + " produced an empty layout");
            assertTrue(run.placement.layout().pieces().size() > 1, "seed " + seed + " only has the start piece");
            assertFalse(run.placement.brushables().isEmpty(), "seed " + seed + " has no suspicious gravel");

            for (JigsawPiece piece : run.placement.layout().pieces()) {
                String name = piece.templateName();
                if (name.contains("/tower/tower_top_")) {
                    groups.add("tower_top");
                } else if (name.contains("/tower/")) {
                    groups.add("tower");
                }
                if (name.contains("/roads/")) {
                    groups.add("roads");
                }
                if (name.contains("/buildings/")) {
                    groups.add("buildings");
                }
                if (name.contains("/decor/")) {
                    groups.add("decor");
                }
            }
            for (int i = 0; i < run.placement.layout().pieces().size(); i++) {
                for (int j = i + 1; j < run.placement.layout().pieces().size(); j++) {
                    cn.nukkit.level.generator.math.BoundingBox first = run.placement.layout().pieces().get(i).bounds();
                    cn.nukkit.level.generator.math.BoundingBox second = run.placement.layout().pieces().get(j).bounds();
                    if (strictlyIntersects(first, second)) {
                        // 原版允许“子件完全落在父件内部”的贴合，其他相交都是布局错误
                        // Vanilla allows a child wholly inside its parent; every other overlap is a bug
                        assertTrue(contains(first, second) || contains(second, first),
                                "seed " + seed + " pieces " + i + " and " + j + " overlap without containment");
                    }
                }
            }
            assertFalse(run.hasBlock(BlockID.JIGSAW), "seed " + seed + " left a jigsaw block");
            assertFalse(run.hasBlock(BlockID.INFO_UPDATE), "seed " + seed + " left an info_update block");
        }
        assertTrue(groups.containsAll(Set.of("tower_top", "tower", "roads", "buildings", "decor")),
                "not every trail-ruins group was assembled: " + groups);
    }

    @Test
    void workstationsFaceTheSameWayAsTheirRotatedRooms() {
        RecordingLevel largeRoom = generate(4).level;
        assertEquals(BlockID.BLAST_FURNACE, largeRoom.getBlockIdAt(-9, 47, 23));
        int[] furnace = largeRoom.writes.stream()
                .filter(w -> w[0] == -9 && w[1] == 47 && w[2] == 23 && w[3] == BlockID.BLAST_FURNACE)
                .findFirst().orElseThrow();
        assertEquals(2, furnace[4]);
        // LevelDB 会把朝北的 2 规范化为 0，读回时按调色板检查实际朝向。
        // LevelDB canonicalizes north from 2 to 0. Check the stored direction through the palette.
        int stored = largeRoom.getChunk(-1, 1).getFullBlock(7, 47, 7);
        var state = new BlockPalette(GameVersion.V1_26_40).getBlockStateTag(stored);
        assertEquals("north", state.getCompound("states").getString("minecraft:cardinal_direction"));

        RecordingLevel smallRoom = generate(2).level;
        assertEquals(BlockID.GRINDSTONE, smallRoom.getBlockIdAt(10, 46, -19));
        assertEquals(3, smallRoom.getBlockDataAt(10, 46, -19));

        RecordingLevel tower = generate(7).level;
        assertEquals(BlockID.LOOM, tower.getBlockIdAt(-10, 48, 3));
        assertEquals(3, tower.getBlockDataAt(-10, 48, 3));
    }

    @Test
    void gravelIsRewrittenIntoDirtCoarseDirtAndBrushableLoot() {
        Run run = generate(SEED);
        List<TrailRuinsStructure.Brushable> brushables = run.placement.brushables();

        assertFalse(brushables.isEmpty());
        assertTrue(run.hasBlock(BlockID.DIRT, 0), "gravel must partly turn into dirt");
        assertTrue(run.hasBlock(BlockID.DIRT, 1), "gravel must partly turn into coarse dirt");
        assertTrue(brushables.stream().anyMatch(TrailRuinsStructure.Brushable::rare),
                "a full building piece must contain rare brush loot");

        for (TrailRuinsStructure.Brushable brushable : brushables) {
            BlockVector3 pos = brushable.position();
            assertEquals(BlockID.SUSPICIOUS_GRAVEL, run.blockAt(pos.getX(), pos.getY(), pos.getZ()));
            assertFalse(brushable.item().isNull(), "brush loot must not be air");
        }
        assertEquals(brushables.size(), run.countBlock(BlockID.SUSPICIOUS_GRAVEL),
                "every suspicious gravel cell needs exactly one block entity");
    }

    @Test
    void everyLootRollResolvesToAnItem() {
        NukkitRandom random = new NukkitRandom(0L);
        random.setSeed(SEED);
        for (int i = 0; i < 1000; i++) {
            assertFalse(TrailRuinsChest.common(random).isNull(), "common loot roll " + i + " is air");
            assertFalse(TrailRuinsChest.rare(random).isNull(), "rare loot roll " + i + " is air");
        }
        assertFalse(TrailRuinsChest.lootTable(false).isEmpty());
        assertFalse(TrailRuinsChest.lootTable(true).isEmpty());
        assertNotEquals(TrailRuinsChest.lootTable(false), TrailRuinsChest.lootTable(true));
    }

    @Test
    void sameSeedProducesSameLayoutAndLoot() {
        Run first = generate(SEED);
        Run second = generate(SEED);

        assertEquals(first.signature(), second.signature());
        assertEquals(first.placement.brushables().size(), second.placement.brushables().size());
        for (int i = 0; i < first.placement.brushables().size(); i++) {
            TrailRuinsStructure.Brushable a = first.placement.brushables().get(i);
            TrailRuinsStructure.Brushable b = second.placement.brushables().get(i);
            assertEquals(a.position(), b.position());
            assertEquals(a.rare(), b.rare());
            assertEquals(a.item().getId(), b.item().getId());
            assertEquals(a.item().getDamage(), b.item().getDamage());
        }
    }

    @Test
    void populatorWritesRuinsAndSchedulesBrushableBlockEntities() {
        int[] candidate = candidateChunk(SEED);
        TestWorld world = new TestWorld(this.provider, SEED, EnumBiome.TAIGA.id);
        FullChunk chunk = world.getChunk(candidate[0], candidate[1]);

        new PopulatorTrailRuins().populate(world, candidate[0], candidate[1], new NukkitRandom(SEED), chunk);

        assertTrue(world.hasBlock(BlockID.SUSPICIOUS_GRAVEL));
        verify(this.scheduler, atLeastOnce()).scheduleDelayedTask(
                eq(InternalPlugin.INSTANCE), any(BlockActorSpawnTask.class), eq(2));
    }

    @Test
    void populatorSkipsWrongBiomeAndNonCandidateChunks() {
        int[] candidate = candidateChunk(SEED);
        TestWorld plains = new TestWorld(this.provider, SEED, EnumBiome.PLAINS.id);
        new PopulatorTrailRuins().populate(plains, candidate[0], candidate[1], new NukkitRandom(SEED),
                plains.getChunk(candidate[0], candidate[1]));
        assertTrue(plains.writes.isEmpty(), "plains must not generate trail ruins");

        int[] other = nonCandidateChunk(SEED);
        TestWorld taiga = new TestWorld(this.provider, SEED, EnumBiome.TAIGA.id);
        new PopulatorTrailRuins().populate(taiga, other[0], other[1], new NukkitRandom(SEED),
                taiga.getChunk(other[0], other[1]));
        assertTrue(taiga.writes.isEmpty(), "a non-candidate chunk must not generate trail ruins");
    }

    private static int[] candidateChunk(long seed) {
        for (int chunkX = 0; chunkX < PopulatorTrailRuins.SPACING; chunkX++) {
            for (int chunkZ = 0; chunkZ < PopulatorTrailRuins.SPACING; chunkZ++) {
                if (PopulatorTrailRuins.isCandidateChunk(seed, chunkX, chunkZ)) {
                    return new int[]{chunkX, chunkZ};
                }
            }
        }
        throw new AssertionError("no candidate chunk in region 0");
    }

    private static int[] nonCandidateChunk(long seed) {
        for (int chunkX = 0; chunkX < PopulatorTrailRuins.SPACING; chunkX++) {
            for (int chunkZ = 0; chunkZ < PopulatorTrailRuins.SPACING; chunkZ++) {
                if (!PopulatorTrailRuins.isCandidateChunk(seed, chunkX, chunkZ)) {
                    return new int[]{chunkX, chunkZ};
                }
            }
        }
        throw new AssertionError("every chunk is a candidate?");
    }

    private static Run generate(long seed) {
        RecordingLevel level = new RecordingLevel(seed);
        NukkitRandom random = new NukkitRandom(0L);
        random.setSeed(seed);
        TrailRuinsStructure.Placement placement = TrailRuinsStructure.generate(level, 0, 48, 0, random);
        return new Run(level, placement);
    }

    private static boolean strictlyIntersects(cn.nukkit.level.generator.math.BoundingBox first,
                                              cn.nukkit.level.generator.math.BoundingBox second) {
        return first.x0 < second.x1 && first.x1 > second.x0
                && first.y0 < second.y1 && first.y1 > second.y0
                && first.z0 < second.z1 && first.z1 > second.z0;
    }

    private static boolean contains(cn.nukkit.level.generator.math.BoundingBox outer,
                                    cn.nukkit.level.generator.math.BoundingBox inner) {
        return outer.x0 <= inner.x0 && outer.y0 <= inner.y0 && outer.z0 <= inner.z0
                && outer.x1 >= inner.x1 && outer.y1 >= inner.y1 && outer.z1 >= inner.z1;
    }

    /**
     * 记录方块写入的区块访问器；区块按需创建，读取写回区块。
     * <p>
     * Chunk accessor that records block writes; chunks are created on demand and reads go to the chunk.
     */
    private static class RecordingLevel extends SimpleChunkManager {

        private final Map<Long, BaseFullChunk> chunks = new HashMap<>();
        private final List<int[]> writes = new ArrayList<>();

        private RecordingLevel(long seed) {
            super(seed);
        }

        @Override
        public BaseFullChunk getChunk(int chunkX, int chunkZ) {
            return this.chunks.computeIfAbsent(key(chunkX, chunkZ), ignored -> LevelDBChunk.getEmptyChunk(chunkX, chunkZ));
        }

        @Override
        public void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk) {
            this.chunks.put(key(chunkX, chunkZ), chunk);
        }

        @Override
        public boolean setBlockAtLayer(int x, int y, int z, int layer, int id, int data) {
            this.writes.add(new int[]{x, y, z, id, data});
            return super.setBlockAtLayer(x, y, z, layer, id, data);
        }

        @Override
        public int getMinBlockY() {
            return -64;
        }

        @Override
        public int getMaxBlockY() {
            return 319;
        }

        private boolean hasBlock(int id) {
            return hasBlock(id, Integer.MIN_VALUE);
        }

        private boolean hasBlock(int id, int meta) {
            for (int[] write : this.writes) {
                if (write[3] == id && (meta == Integer.MIN_VALUE || write[4] == meta)) {
                    return true;
                }
            }
            return false;
        }

        private int countBlock(int id) {
            int count = 0;
            for (int[] write : this.writes) {
                if (write[3] == id) {
                    count++;
                }
            }
            return count;
        }

        private int blockAt(int x, int y, int z) {
            return getBlockIdAt(x, y, z);
        }

        private static long key(int chunkX, int chunkZ) {
            return ((long) chunkX << 32) ^ (chunkZ & 0xffffffffL);
        }
    }

    private static final class Run {

        private final RecordingLevel level;
        private final TrailRuinsStructure.Placement placement;

        private Run(RecordingLevel level, TrailRuinsStructure.Placement placement) {
            this.level = level;
            this.placement = placement;
        }

        private boolean hasBlock(int id) {
            return this.level.hasBlock(id);
        }

        private boolean hasBlock(int id, int meta) {
            return this.level.hasBlock(id, meta);
        }

        private int countBlock(int id) {
            return this.level.countBlock(id);
        }

        private int blockAt(int x, int y, int z) {
            return this.level.blockAt(x, y, z);
        }

        private List<String> signature() {
            List<String> result = new ArrayList<>(this.level.writes.size());
            for (int[] write : this.level.writes) {
                result.add(write[0] + "," + write[1] + "," + write[2] + "," + write[3] + "," + write[4]);
            }
            return result;
        }
    }

    /**
     * populator 用的区块访问器：区块带 provider 并铺一层石头地面。
     * <p>
     * Chunk accessor for the populator: chunks carry a provider and a stone floor.
     */
    private static final class TestWorld extends SimpleChunkManager {

        private final LevelProvider provider;
        private final int biome;
        private final Map<Long, BaseFullChunk> chunks = new HashMap<>();
        private final List<int[]> writes = new ArrayList<>();

        private TestWorld(LevelProvider provider, long seed, int biome) {
            super(seed);
            this.provider = provider;
            this.biome = biome;
        }

        @Override
        public BaseFullChunk getChunk(int chunkX, int chunkZ) {
            return this.chunks.computeIfAbsent(key(chunkX, chunkZ), ignored -> createChunk(chunkX, chunkZ));
        }

        private BaseFullChunk createChunk(int chunkX, int chunkZ) {
            BaseFullChunk chunk = LevelDBChunk.getEmptyChunk(chunkX, chunkZ, this.provider);
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    chunk.setBlock(x, 63, z, BlockID.STONE);
                }
            }
            chunk.setBiomeId(7, 7, this.biome);
            chunk.setGenerated();
            return chunk;
        }

        @Override
        public void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk) {
            this.chunks.put(key(chunkX, chunkZ), chunk);
        }

        @Override
        public boolean setBlockAtLayer(int x, int y, int z, int layer, int id, int data) {
            this.writes.add(new int[]{x, y, z, id, data});
            return super.setBlockAtLayer(x, y, z, layer, id, data);
        }

        @Override
        public int getMinBlockY() {
            return -64;
        }

        @Override
        public int getMaxBlockY() {
            return 319;
        }

        private boolean hasBlock(int id) {
            for (int[] write : this.writes) {
                if (write[3] == id) {
                    return true;
                }
            }
            return false;
        }

        private static long key(int chunkX, int chunkZ) {
            return ((long) chunkX << 32) ^ (chunkZ & 0xffffffffL);
        }
    }
}
