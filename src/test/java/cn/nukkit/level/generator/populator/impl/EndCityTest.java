package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.item.ItemSkull;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.level.generator.loot.EndCityChest;
import cn.nukkit.level.generator.structure.EndCityPieces;
import cn.nukkit.level.generator.structure.data.JigsawTemplate;
import cn.nukkit.level.generator.structure.data.JigsawTemplates;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.ServerScheduler;
import cn.nukkit.scheduler.Task;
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
 * 末地城：分段序列、模板放置、标记处理、战利品与候选区块。
 * <p>
 * End city: piece sequence, template placement, marker handling, loot and candidate chunks.
 */
class EndCityTest {

    private static final long SEED = 0L;
    /** 该随机种子下 rotation 1 会生成 tower_top，用于固定旗帜与潜影贝断言。 */
    private static final long PIECE_SEED = 1L;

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
        this.scheduler = mock(ServerScheduler.class);
        when(MockServer.get().getScheduler()).thenReturn(this.scheduler);
    }

    @Test
    void hasEveryVanillaTemplate() {
        List<String> templates = List.of("base_floor", "base_roof", "bridge_end", "bridge_gentle_stairs",
                "bridge_piece", "bridge_steep_stairs", "fat_tower_base", "fat_tower_middle", "fat_tower_top",
                "second_floor_1", "second_floor_2", "second_roof", "ship", "third_floor_1", "third_floor_2",
                "third_roof", "tower_base", "tower_floor", "tower_piece", "tower_top");
        assertEquals(20, templates.size());
        for (String template : templates) {
            assertTrue(JigsawTemplates.contains(EndCityPieces.TEMPLATE_PREFIX + template), template);
        }
    }

    @Test
    void generatesTheStartSequenceDeterministically() {
        List<EndCityPieces.Piece> pieces = EndCityPieces.generate(new BlockVector3(0, 64, 0), 1, new NukkitRandom(PIECE_SEED));
        assertEquals("base_floor", pieces.get(0).templateName());
        assertEquals("second_floor_1", pieces.get(1).templateName());
        assertEquals("third_floor_1", pieces.get(2).templateName());
        assertEquals("third_roof", pieces.get(3).templateName());
        assertTrue(pieces.size() > 4);

        for (EndCityPieces.Piece piece : pieces) {
            assertTrue(JigsawTemplates.contains(EndCityPieces.TEMPLATE_PREFIX + piece.templateName()),
                    piece.templateName());
            assertTrue(piece.rotation() >= 0 && piece.rotation() < 4);
            assertTrue(piece.boundingBox().x1 >= piece.boundingBox().x0);
            assertTrue(piece.boundingBox().y1 >= piece.boundingBox().y0);
            assertTrue(piece.boundingBox().z1 >= piece.boundingBox().z0);
        }

        List<EndCityPieces.Piece> again = EndCityPieces.generate(new BlockVector3(0, 64, 0), 1, new NukkitRandom(PIECE_SEED));
        assertEquals(pieces.size(), again.size());
        for (int i = 0; i < pieces.size(); i++) {
            assertEquals(pieces.get(i).templateName(), again.get(i).templateName());
            assertEquals(pieces.get(i).x(), again.get(i).x());
            assertEquals(pieces.get(i).y(), again.get(i).y());
            assertEquals(pieces.get(i).z(), again.get(i).z());
            assertEquals(pieces.get(i).rotation(), again.get(i).rotation());
        }
    }

    @Test
    void placesTheWholeStructureWithoutStructureBlocks() {
        TestWorld world = new TestWorld();
        EndCityPieces.Result result = EndCityPieces.place(world, EndCityPieces.generate(
                new BlockVector3(0, 64, 0), 1, new NukkitRandom(PIECE_SEED)));

        assertTrue(world.blocks.size() > 1000, "blocks=" + world.blocks.size());
        assertEquals(0, world.count(BlockID.STRUCTURE_BLOCK));
        assertEquals(result.chests().size(), world.count(BlockID.CHEST));
        assertEquals(8, result.banners().size());
        assertFalse(result.shulkerMarkers().isEmpty());
    }

    @Test
    void shipCarriesElytraChestsAndShulkers() {
        TestWorld world = new TestWorld();
        EndCityPieces.Piece ship = new EndCityPieces.Piece(
                new EndCityPieces.Section("ship", 0, true), new BlockVector3(0, 64, 0));
        EndCityPieces.Result result = EndCityPieces.place(world, List.of(ship));

        assertEquals(2, result.chests().size());
        assertEquals(1, result.itemFrames().size());
        assertEquals(1, result.brewingStands().size());
        assertEquals(3, result.shulkerMarkers().size());
        assertEquals(0, world.count(BlockID.STRUCTURE_BLOCK));
        assertEquals(BlockID.ITEM_FRAME_BLOCK, world.id(6, 69, 7));
        assertEquals(2, world.data(6, 69, 7));

        EndCityPieces.schedulePostProcess(mock(Level.class), result, new NukkitRandom(1));
        // 2 只箱子 + 1 个展示框 + 1 个酿造台 + 1 个龙头 + 1 个潜影贝批量任务
        verify(this.scheduler, times(6)).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), any(Task.class), eq(2));
    }

    @ParameterizedTest
    @CsvSource({"0, 6, 0", "1, 28, 6", "2, 6, 28", "3, 0, 6"})
    void dragonHeadFacesAwayFromShipBow(int rotation, int x, int z) {
        TestWorld world = new TestWorld();
        EndCityPieces.Piece ship = new EndCityPieces.Piece(
                new EndCityPieces.Section("ship", rotation, true), new BlockVector3(0, 64, 0));
        EndCityPieces.Result result = EndCityPieces.place(world, List.of(ship));

        assertEquals(BlockID.DRAGON_HEAD, world.id(x, 72, z));
        BlockFace facing = BlockFace.fromIndex(world.data(x, 72, z));
        assertEquals(BlockID.PURPUR_STAIRS, world.id(x - facing.getXOffset(), 72, z - facing.getZOffset()),
                "The bow must be behind the dragon head facing " + facing);

        EndCityPieces.schedulePostProcess(mock(Level.class), result, new NukkitRandom(1));
        verify(this.scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), argThat((Task task) -> {
            if (!(task instanceof BlockActorSpawnTask actor)) {
                return false;
            }
            CompoundTag tag = actor.getNbt();
            return BlockEntity.SKULL.equals(tag.getString("id")) && tag.getByte("SkullType") == ItemSkull.DRAGON_HEAD
                    && tag.getInt("x") == x && tag.getInt("y") == 72 && tag.getInt("z") == z;
        }), eq(2));
    }

    @Test
    void nonOverwritingPiecesKeepExistingBlocks() {
        JigsawTemplate roof = JigsawTemplates.require("end_city/base_roof");
        int[] air = firstAirCell(roof);

        TestWorld keep = new TestWorld();
        keep.setBlockAt(air[0], 64 + air[1], air[2], BlockID.STONE, 0);
        EndCityPieces.Piece keeping = new EndCityPieces.Piece(
                new EndCityPieces.Section("base_roof", 0, false), new BlockVector3(0, 64, 0));
        EndCityPieces.place(keep, List.of(keeping));
        assertEquals(BlockID.STONE, keep.id(air[0], 64 + air[1], air[2]));

        TestWorld carve = new TestWorld();
        carve.setBlockAt(air[0], 64 + air[1], air[2], BlockID.STONE, 0);
        EndCityPieces.Piece carving = new EndCityPieces.Piece(
                new EndCityPieces.Section("base_roof", 0, true), new BlockVector3(0, 64, 0));
        EndCityPieces.place(carve, List.of(carving));
        assertEquals(BlockID.AIR, carve.id(air[0], 64 + air[1], air[2]));
    }

    /**
     * 非覆盖段跳过 structure_block（STRUCTURE_AND_AIR），标记格不能被反向清成空气；
     * 标记本身仍是数据源，实体照常记录。
     * <p>
     * A non-overwriting section skips its structure_block (STRUCTURE_AND_AIR) and must not clear the
     * marker cell to air; the marker is still a data source, so its entity is reported.
     */
    @Test
    void nonOverwritingPiecesKeepMarkerCellsAndReportMarkers() {
        JigsawTemplate floor = JigsawTemplates.require("end_city/base_floor");
        int[] marker = firstBlockCell(floor, BlockID.STRUCTURE_BLOCK);
        assertNotNull(marker, "base_floor must carry a structure_block marker");

        TestWorld world = new TestWorld();
        world.setBlockAt(marker[0], 64 + marker[1], marker[2], BlockID.OBSIDIAN, 0);
        EndCityPieces.Piece piece = new EndCityPieces.Piece(
                new EndCityPieces.Section("base_floor", 0, false), new BlockVector3(0, 64, 0));
        EndCityPieces.Result result = EndCityPieces.place(world, List.of(piece));

        assertEquals(BlockID.OBSIDIAN, world.id(marker[0], 64 + marker[1], marker[2]),
                "the marker cell was never written and must keep the existing block");
        assertFalse(result.shulkerMarkers().isEmpty(), "data markers still spawn their entities");
        assertTrue(result.itemFrames().isEmpty(), "base_floor has no elytra marker");
    }

    @Test
    void lootFillsEverySlotOnce() {
        boolean spear = false;
        for (long seed = 0; seed < 64; seed++) {
            ListTag<CompoundTag> items = new ListTag<>("Items");
            EndCityChest.get().createTreasure(items, new NukkitRandom(seed));

            assertEquals(27, items.size());
            Set<Integer> slots = new HashSet<>();
            int nonAir = 0;
            int spires = 0;
            for (CompoundTag item : items.getAll()) {
                slots.add(item.getByte("Slot") & 0xff);
                if (item.getShort("id") != 0 || item.contains("Name")) {
                    nonAir++;
                    spear |= "minecraft:diamond_spear".equals(item.getString("Name"));
                    if ("minecraft:spire_armor_trim_smithing_template".equals(item.getString("Name"))) {
                        spires++;
                    }
                }
            }
            assertEquals(27, slots.size());
            // 物品池只抽 2..6 次，尖塔池最多再补 1 件；三次整表抽取会得到 >= 6 件
            // The item pool runs 2-6 rolls and the spire pool adds at most one item; three full-table
            // draws would always put at least 6 items in the chest
            assertTrue(nonAir >= 2 && nonAir <= 7, "seed " + seed + ": nonAir=" + nonAir);
            assertTrue(spires <= 1, "seed " + seed + ": spires=" + spires);
        }
        assertTrue(spear, "the Bedrock diamond spear must roll");
    }

    @Test
    void spreadsExactlyOneCandidatePerRegion() {
        for (int regionX = -2; regionX <= 2; regionX++) {
            for (int regionZ = -2; regionZ <= 2; regionZ++) {
                int candidates = 0;
                for (int x = regionX * PopulatorEndCity.SPACING; x < (regionX + 1) * PopulatorEndCity.SPACING; x++) {
                    for (int z = regionZ * PopulatorEndCity.SPACING; z < (regionZ + 1) * PopulatorEndCity.SPACING; z++) {
                        if (PopulatorEndCity.isCandidateChunk(SEED, x, z)) {
                            candidates++;
                        }
                    }
                }
                assertEquals(1, candidates, "region " + regionX + "," + regionZ);
            }
        }
    }

    @Test
    void lowestOfTheFiveByFiveSamplesWins() {
        FullChunk chunk = mock(FullChunk.class);
        when(chunk.getHighestBlockAt(anyInt(), anyInt(), anyBoolean())).thenReturn(70);
        when(chunk.getHighestBlockAt(8, 8, false)).thenReturn(55);
        assertEquals(55, PopulatorEndCity.lowestYIn5By5(chunk, 0));
        assertEquals(55, PopulatorEndCity.lowestYIn5By5(chunk, 1));
    }

    @Test
    void populatorPlacesOutsideTheCentralIsland() {
        int[] candidate = findCandidateOutsideIsland();

        TestWorld world = new TestWorld();
        FullChunk center = mock(FullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        Level level = mock(Level.class);
        when(center.getProvider()).thenReturn(provider);
        when(provider.getLevel()).thenReturn(level);
        when(center.getHighestBlockAt(anyInt(), anyInt(), anyBoolean())).thenReturn(70);

        new PopulatorEndCity().populate(world, candidate[0], candidate[1], new NukkitRandom(SEED), center);

        assertTrue(world.blocks.size() > 500, "blocks=" + world.blocks.size());
        assertEquals(0, world.count(BlockID.STRUCTURE_BLOCK));
        verify(this.scheduler, atLeastOnce()).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), any(Task.class), eq(2));
    }

    @Test
    void populatorSkipsTheCentralIsland() {
        TestWorld world = new TestWorld();
        FullChunk center = mock(FullChunk.class);
        new PopulatorEndCity().populate(world, 0, 0, new NukkitRandom(SEED), center);

        assertTrue(world.blocks.isEmpty());
        verifyNoInteractions(this.scheduler);
    }

    private static int[] findCandidateOutsideIsland() {
        for (int x = -400; x <= 400; x++) {
            for (int z = -400; z <= 400; z++) {
                if ((long) x * x + (long) z * z > 4096L && PopulatorEndCity.isCandidateChunk(SEED, x, z)) {
                    return new int[]{x, z};
                }
            }
        }
        throw new AssertionError("no candidate chunk outside the central island");
    }

    private static int[] firstBlockCell(JigsawTemplate template, int blockId) {
        for (int x = 0; x < template.getSizeX(); x++) {
            for (int y = 0; y < template.getSizeY(); y++) {
                for (int z = 0; z < template.getSizeZ(); z++) {
                    int paletteIndex = template.getBlockIndex(0, template.index(x, y, z));
                    if (paletteIndex >= 0 && (template.getLegacyId(paletteIndex) >> Block.DATA_BITS) == blockId) {
                        return new int[]{x, y, z};
                    }
                }
            }
        }
        return null;
    }

    private static int[] firstAirCell(JigsawTemplate template) {
        for (int x = 0; x < template.getSizeX(); x++) {
            for (int y = 0; y < template.getSizeY(); y++) {
                for (int z = 0; z < template.getSizeZ(); z++) {
                    int paletteIndex = template.getBlockIndex(0, template.index(x, y, z));
                    if (paletteIndex >= 0 && (template.getLegacyId(paletteIndex) >> 4) == BlockID.AIR) {
                        return new int[]{x, y, z};
                    }
                }
            }
        }
        throw new AssertionError("base_roof has no air cell");
    }

    /**
     * 记录写入结果的区块访问器；所有区块都返回同一个空区块，模拟无界结构访问。
     * <p>
     * Records written blocks; every chunk resolves to one empty stub, mimicking unbounded
     * structure access.
     */
    private static final class TestWorld extends SimpleChunkManager {

        private static final BaseFullChunk STUB = LevelDBChunk.getEmptyChunk(0, 0);

        private final Map<Long, int[]> blocks = new HashMap<>();

        private TestWorld() {
            super(SEED);
        }

        private static long key(int x, int y, int z) {
            return ((long) x << 42) ^ ((long) y << 21) ^ (z + 1_000_000L);
        }

        private int id(int x, int y, int z) {
            int[] value = this.blocks.get(key(x, y, z));
            return value == null ? BlockID.AIR : value[0];
        }

        private int data(int x, int y, int z) {
            int[] value = this.blocks.get(key(x, y, z));
            return value == null ? 0 : value[1];
        }

        private long count(int id) {
            return this.blocks.values().stream().filter(value -> value[0] == id).count();
        }

        @Override
        public boolean setBlockAtLayer(int x, int y, int z, int layer, int id, int data) {
            this.blocks.put(key(x, y, z), new int[]{id, data});
            return true;
        }

        @Override
        public BaseFullChunk getChunk(int chunkX, int chunkZ) {
            return STUB;
        }

        @Override
        public void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk) {
            throw new UnsupportedOperationException();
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
