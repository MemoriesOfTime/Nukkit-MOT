package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.item.Item;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.Normal;
import cn.nukkit.level.generator.PopChunkManager;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.level.generator.loot.AncientCityChest;
import cn.nukkit.level.generator.structure.AncientCityStructure;
import cn.nukkit.level.generator.structure.StructureBoundingBox;
import cn.nukkit.level.generator.structure.data.JigsawTemplate;
import cn.nukkit.level.generator.structure.jigsaw.JigsawConnector;
import cn.nukkit.level.generator.structure.jigsaw.JigsawLayout;
import cn.nukkit.level.generator.structure.jigsaw.JigsawPiece;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.ServerScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 远古城市：拼图布局契约、放置/后处理、战利品表与区域散布。
 * <p>
 * Ancient city: jigsaw layout contract, placement/post-processing, loot tables and regional spread.
 */
class AncientCityTest {

    private static final long SEED = 123456789L;

    private LevelProvider provider;
    private Level level;
    private ServerScheduler scheduler;

    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    @BeforeEach
    void setUp() {
        this.provider = mock(LevelProvider.class);
        this.level = mock(Level.class);
        when(this.level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        when(this.level.getMinBlockY()).thenReturn(-64);
        when(this.level.getMaxBlockY()).thenReturn(319);
        when(this.provider.getLevel()).thenReturn(this.level);
        when(this.provider.getMinBlockY()).thenReturn(-64);
        when(this.provider.getMaxBlockY()).thenReturn(319);
        this.scheduler = mock(ServerScheduler.class);
        when(MockServer.get().getScheduler()).thenReturn(this.scheduler);
    }

    @AfterEach
    void tearDown() {
        // 恢复 scheduler 桩，避免影响其它测试类。/ Restore the scheduler stub for other test classes.
        when(MockServer.get().getScheduler()).thenReturn((ServerScheduler) null);
    }

    @Test
    void layoutAnchorsCityCenterAtStartHeight() {
        TestChunkManager manager = new TestChunkManager(SEED);

        JigsawLayout layout = AncientCityStructure.layout(manager, 0, AncientCityStructure.START_Y, 0,
                new NukkitRandom(SEED));

        assertFalse(layout.isEmpty(), "ancient city must assemble at least the start piece");
        JigsawPiece start = layout.startPiece();
        assertNotNull(start);
        assertTrue(start.templateName().startsWith("ancient_city/city_center/city_center_"));
        assertTrue(start.contains(0, AncientCityStructure.START_Y, 0),
                "the start anchor must land on the requested position");
        assertEquals(AncientCityStructure.START_Y - 24, start.y(),
                "city_center is 24 blocks tall above the anchor, so the piece origin is -51");
        assertTrue(start.connectors().stream().anyMatch(connector -> "city_anchor".equals(connector.name())
                        && connector.worldX() == 0 && connector.worldY() == AncientCityStructure.START_Y
                        && connector.worldZ() == 0),
                "the anchor connector must be consumed and positioned at the layout origin");
        assertTrue(layout.pieces().size() > 1, "city center must expand into walls");

        Set<String> templates = new HashSet<>();
        for (JigsawPiece piece : layout.pieces()) {
            templates.add(piece.templateName());
        }
        assertTrue(templates.stream().anyMatch(name -> name.startsWith("ancient_city/city_center/walls/")),
                "the city anchor ring must expand");
        assertTrue(templates.stream().anyMatch(name -> name.startsWith("ancient_city/walls/")),
                "the outer wall ring must expand");
        assertTrue(templates.stream().anyMatch(name -> name.startsWith("ancient_city/structures/")),
                "walls must spawn structures");
        assertTrue(templates.stream().anyMatch(name -> name.startsWith("ancient_city/city/entrance/")),
                "the bottom wall must spawn the entrance path");

        StructureBoundingBox bounds = layout.bounds();
        assertNotNull(bounds);
        assertTrue(bounds.getMax().x - bounds.getMin().x <= 2 * AncientCityStructure.MAX_DISTANCE + 1);
        assertTrue(bounds.getMax().z - bounds.getMin().z <= 2 * AncientCityStructure.MAX_DISTANCE + 1);
        assertTrue(bounds.getMin().y >= -64 && bounds.getMax().y <= 319, "pieces stay inside the world height");
    }

    @Test
    void layoutIsReproducibleForTheSameSeed() {
        JigsawLayout first = AncientCityStructure.layout(new TestChunkManager(SEED), 0,
                AncientCityStructure.START_Y, 0, new NukkitRandom(SEED));
        JigsawLayout second = AncientCityStructure.layout(new TestChunkManager(SEED), 0,
                AncientCityStructure.START_Y, 0, new NukkitRandom(SEED));

        assertEquals(first.pieces().size(), second.pieces().size());
        assertEquals(first.bounds().getMin(), second.bounds().getMin());
        assertEquals(first.bounds().getMax(), second.bounds().getMax());
        assertEquals(first.startPiece().templateName(), second.startPiece().templateName());
    }

    @Test
    void placeReplacesEveryConnectorWithItsFinalState() {
        TestChunkManager manager = new TestChunkManager(SEED);
        JigsawLayout layout = AncientCityStructure.layout(manager, 0, AncientCityStructure.START_Y, 0,
                new NukkitRandom(SEED));

        layout.place(manager);
        assertTrue(manager.writes > 0, "placement must write blocks");

        int connectors = 0;
        int reinforcedAnchors = 0;
        for (JigsawPiece piece : layout.pieces()) {
            for (JigsawConnector connector : piece.connectors()) {
                connectors++;
                int id = manager.getBlockIdAt(connector.worldX(), connector.worldY(), connector.worldZ());
                assertNotEquals(BlockID.JIGSAW, id, "jigsaw markers must be replaced by final_state");
                if ("city_anchor".equals(connector.name())) {
                    reinforcedAnchors++;
                    assertEquals(BlockID.REINFORCED_DEEPSLATE, id,
                            "the city anchor keeps its reinforced deepslate final_state");
                }
            }
        }
        assertTrue(connectors > 0, "the layout has connectors");
        assertEquals(1, reinforcedAnchors, "exactly one city anchor");

        AncientCityStructure.postProcess(this.level, manager, layout, new NukkitRandom(SEED));
        for (JigsawPiece piece : layout.pieces()) {
            for (JigsawConnector connector : piece.connectors()) {
                assertNotEquals(BlockID.SCULK_SHRIEKER,
                        manager.getBlockIdAt(connector.worldX(), connector.worldY(), connector.worldZ()),
                        "final_state replacement must not invent shriekers");
            }
        }
    }

    @Test
    void terrainBeardFillsBelowAndCarvesAboveTheCity() {
        TestChunkManager manager = new TestChunkManager(SEED);
        JigsawLayout layout = AncientCityStructure.layout(manager, 0, AncientCityStructure.START_Y, 0,
                new NukkitRandom(SEED));
        JigsawPiece start = layout.startPiece();
        int floorY = start.y();
        int centerX = (start.bounds().x0 + start.bounds().x1) / 2;
        int centerZ = (start.bounds().z0 + start.bounds().z1) / 2;
        int aboveY = start.bounds().y1 + 4;

        // 屋顶上方先放石头观察挖空，地板下方保持空气观察填充。
        // Put stone above the roof to observe carving; leave air below the floor to observe filling.
        manager.getChunk(centerX >> 4, centerZ >> 4).setBlock(centerX & 0xf, aboveY, centerZ & 0xf, BlockID.STONE);

        assertTrue(AncientCityStructure.applyTerrainAdaptation(manager, layout) > 0);
        assertEquals(BlockID.DEEPSLATE, manager.getBlockIdAt(centerX, floorY - 1, centerZ));
        assertEquals(BlockID.AIR, manager.getBlockIdAt(centerX, aboveY, centerZ));
    }

    @Test
    void postProcessSchedulesLootForEveryChest() {
        TestChunkManager manager = new TestChunkManager(SEED);
        JigsawLayout layout = AncientCityStructure.layout(manager, 0, AncientCityStructure.START_Y, 0,
                new NukkitRandom(SEED));
        layout.place(manager);

        int chests = countChestBlocks(manager, layout);
        assertTrue(chests > 0, "the city must contain at least the start piece's chest");

        AncientCityStructure.postProcess(this.level, manager, layout, new NukkitRandom(SEED));

        verify(this.scheduler, times(chests)).scheduleDelayedTask(eq(InternalPlugin.INSTANCE),
                any(Runnable.class), eq(2));
    }

    @Test
    void chestTablesFillChestSlotsWithoutCollisions() {
        for (long seed = 1; seed <= 5; seed++) {
            ListTag<CompoundTag> items = new ListTag<>("Items");
            AncientCityChest.create(items, new NukkitRandom(seed));
            assertChestSlots(items, 5, 11);
        }
        for (long seed = 1; seed <= 5; seed++) {
            ListTag<CompoundTag> items = new ListTag<>("Items");
            AncientCityChest.createIceBox(items, new NukkitRandom(seed));
            assertChestSlots(items, 4, 10);
        }
    }

    /**
     * 冰窖迷之炖菜只取单效果近似（夜视 0 / 失明 3），不可堆叠数量钳到 1。
     * <p>
     * Ice-box suspicious stew uses the single-effect approximation (night vision 0 / blindness 3) and
     * the unstackable count is clamped to one.
     */
    @Test
    void iceBoxStewUsesOneEffectAndOneItem() {
        int stews = 0;
        for (long seed = 0; seed < 64; seed++) {
            ListTag<CompoundTag> items = new ListTag<>("Items");
            AncientCityChest.createIceBox(items, new NukkitRandom(seed));
            for (CompoundTag item : items.getAll()) {
                if ((item.getShort("id") & 0xffff) != Item.SUSPICIOUS_STEW) {
                    continue;
                }
                stews++;
                assertEquals(1, item.getByte("Count") & 0xff, "seed " + seed + ": stew count");
                int effect = item.getShort("Damage");
                assertTrue(effect == 0 || effect == 3, "seed " + seed + ": effect " + effect);
            }
        }
        assertTrue(stews > 0, "ice boxes must be able to roll the stew");
    }

    @Test
    void startChunkIsUniquePerRegion() {
        for (int region = -1; region <= 1; region++) {
            int found = 0;
            for (int chunkX = region * PopulatorAncientCity.MAX_DISTANCE;
                 chunkX < (region + 1) * PopulatorAncientCity.MAX_DISTANCE; chunkX++) {
                for (int chunkZ = region * PopulatorAncientCity.MAX_DISTANCE;
                     chunkZ < (region + 1) * PopulatorAncientCity.MAX_DISTANCE; chunkZ++) {
                    if (PopulatorAncientCity.isStartChunk(SEED, chunkX, chunkZ)) {
                        found++;
                    }
                }
            }
            assertEquals(1, found, "region " + region + " must hold exactly one candidate chunk");
        }
        assertEquals(-1, PopulatorAncientCity.regionCoordinate(-1));
        assertEquals(0, PopulatorAncientCity.regionCoordinate(23));
        assertEquals(1, PopulatorAncientCity.regionCoordinate(24));
    }

    @Test
    void populatorPlacesTheCityOnlyInItsStartChunk() {
        int startX = Integer.MIN_VALUE;
        int startZ = Integer.MIN_VALUE;
        int idleX = Integer.MIN_VALUE;
        int idleZ = Integer.MIN_VALUE;
        for (int chunkX = 0; chunkX < PopulatorAncientCity.MAX_DISTANCE; chunkX++) {
            for (int chunkZ = 0; chunkZ < PopulatorAncientCity.MAX_DISTANCE; chunkZ++) {
                if (PopulatorAncientCity.isStartChunk(SEED, chunkX, chunkZ)) {
                    startX = chunkX;
                    startZ = chunkZ;
                } else if (idleX == Integer.MIN_VALUE) {
                    idleX = chunkX;
                    idleZ = chunkZ;
                }
            }
        }
        assertNotEquals(Integer.MIN_VALUE, startX, "seed must yield a start chunk in the first region");

        TestChunkManager started = new TestChunkManager(SEED);
        started.getChunk(startX, startZ).setBiomeId(7, AncientCityStructure.START_Y, 7, 190);
        new PopulatorAncientCity().populate(started, startX, startZ, new NukkitRandom(SEED), started.getChunk(startX, startZ));
        assertTrue(started.writes > 0, "candidate chunk must write a city");

        TestChunkManager idle = new TestChunkManager(SEED);
        idle.getChunk(idleX, idleZ).setBiomeId(7, AncientCityStructure.START_Y, 7, 190);
        new PopulatorAncientCity().populate(idle, idleX, idleZ, new NukkitRandom(SEED), idle.getChunk(idleX, idleZ));
        assertEquals(0, idle.writes, "non-candidate chunks must not write");
    }

    @Test
    void generatedDeepDarkBelowPeaksQualifiesAtTheCityAnchor() {
        int x = -23, z = 440;
        PopChunkManager manager = new PopChunkManager(0L, DimensionEnum.OVERWORLD::getDimensionData);
        Normal generator = new Normal();
        generator.init(manager, NukkitRandom.seeded(0L));
        LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(x, z, provider);
        manager.setChunk(x, z, chunk);
        generator.generateChunk(x, z);

        assertTrue(PopulatorAncientCity.isStartChunk(manager.getSeed(), x, z));
        assertEquals(EnumBiome.FROZEN_PEAKS.id, chunk.getBiomeId(7, 7));
        assertTrue(chunk.getHighestBlockAt(7, 7, false) > 128);
        assertEquals(EnumBiome.DEEP_DARK.id, chunk.getBiomeId(7, AncientCityStructure.START_Y, 7));
        assertTrue(PopulatorAncientCity.isDeepDarkStart(chunk, AncientCityStructure.START_Y));

        manager.cleanChunks(0L);
        var river = LevelDBChunk.getEmptyChunk(-233, -159, provider);
        manager.setChunk(-233, -159, river);
        generator.generateChunk(-233, -159);
        assertTrue(PopulatorAncientCity.isStartChunk(manager.getSeed(), -233, -159));
        assertEquals(EnumBiome.RIVER.id, river.getBiomeId(7, 7));
        assertFalse(PopulatorAncientCity.isDeepDarkStart(river, AncientCityStructure.START_Y));
    }

    @Test
    void cityRequiresDeepDarkAtTheStartEvenWhenNearbyColumnsQualify() {
        TestChunkManager world = new TestChunkManager(1234L);
        BaseFullChunk chunk = world.getChunk(9, 4);
        assertTrue(PopulatorAncientCity.isStartChunk(world.getSeed(), 9, 4));
        chunk.setBiomeId(7, 64, 7, EnumBiome.EXTREME_HILLS.id);
        chunk.setBiomeId(7, AncientCityStructure.START_Y, 7, EnumBiome.PLAINS.id);
        chunk.setBiomeId(8, AncientCityStructure.START_Y, 7, 190);
        new PopulatorAncientCity().populate(world, 9, 4, NukkitRandom.seeded(1234L), chunk);
        assertEquals(0, world.writes);
    }

    @Test
    void onlyLegacyTwoDimensionalChunksUseTheHighlandFallback() {
        TestChunkManager world = new TestChunkManager(1234L);
        BaseFullChunk chunk = world.getChunk(9, 4);
        PopulatorAncientCity city = new PopulatorAncientCity();
        byte[] columns = new byte[256];
        columns[(7 << 4) | 7] = (byte) EnumBiome.PLAINS.id;
        chunk.setBiomeIdArray(columns);
        city.populate(world, 9, 4, NukkitRandom.seeded(1234L), chunk);
        assertEquals(0, world.writes);
        columns[(7 << 4) | 7] = (byte) EnumBiome.EXTREME_HILLS.id;
        chunk.setBiomeIdArray(columns);
        assertFalse(chunk.has3dBiomes());
        city.populate(world, 9, 4, NukkitRandom.seeded(1234L), chunk);
        assertTrue(world.writes > 0);
        chunk.setBiomeId(7, 7, EnumBiome.EXTREME_HILLS.id);
        assertTrue(chunk.has3dBiomes());
        assertFalse(PopulatorAncientCity.isDeepDarkStart(chunk, AncientCityStructure.START_Y));
    }

    private static int countChestBlocks(TestChunkManager manager, JigsawLayout layout) {
        int chests = 0;
        for (JigsawPiece piece : layout.pieces()) {
            JigsawTemplate template = piece.template();
            for (int x = 0; x < template.getSizeX(); x++) {
                for (int y = 0; y < template.getSizeY(); y++) {
                    for (int z = 0; z < template.getSizeZ(); z++) {
                        int paletteIndex = template.getBlockIndex(0, template.index(x, y, z));
                        if (paletteIndex < 0 || !"minecraft:chest".equals(
                                template.getPalette().get(paletteIndex).getString("name"))) {
                            continue;
                        }
                        BlockVector3 pos = piece.worldPosition(x, y, z);
                        if (manager.getBlockIdAt(pos.getX(), pos.getY(), pos.getZ()) == BlockID.CHEST) {
                            chests++;
                        }
                    }
                }
            }
        }
        return chests;
    }

    private static void assertChestSlots(ListTag<CompoundTag> items, int minFilled, int maxFilled) {
        assertEquals(27, items.size(), "a chest always emits all 27 slots");
        Set<Integer> slots = new HashSet<>();
        int filled = 0;
        for (CompoundTag item : items.getAll()) {
            int slot = item.getByte("Slot") & 0xff;
            assertTrue(slots.add(slot), "slot " + slot + " must not repeat");
            if (item.contains("Name")) {
                if (!"minecraft:air".equals(item.getString("Name"))) {
                    filled++;
                }
            } else if (item.getShort("id") != 0) {
                filled++;
            }
        }
        assertEquals(27, slots.size());
        assertTrue(filled >= minFilled && filled <= maxFilled,
                "filled slots " + filled + " outside [" + minFilled + ", " + maxFilled + "]");
    }

    /**
     * 测试用区块访问器：按坐标懒创建空区块，并统计写入次数。
     * <p>
     * Test chunk accessor: lazily creates empty chunks per coordinate and counts writes.
     */
    private final class TestChunkManager extends SimpleChunkManager {

        private final Map<Long, BaseFullChunk> chunks = new HashMap<>();
        private int writes;

        private TestChunkManager(long seed) {
            super(seed);
        }

        @Override
        public BaseFullChunk getChunk(int chunkX, int chunkZ) {
            return this.chunks.computeIfAbsent(Level.chunkHash(chunkX, chunkZ),
                    ignored -> LevelDBChunk.getEmptyChunk(chunkX, chunkZ, AncientCityTest.this.provider));
        }

        @Override
        public void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk) {
            this.chunks.put(Level.chunkHash(chunkX, chunkZ), chunk);
        }

        @Override
        public void setBlockAt(int x, int y, int z, int id, int data) {
            this.writes++;
            super.setBlockAt(x, y, z, id, data);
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
