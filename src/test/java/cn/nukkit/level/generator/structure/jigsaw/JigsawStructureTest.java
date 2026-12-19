package cn.nukkit.level.generator.structure.jigsaw;

import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.level.generator.math.BoundingBox;
import cn.nukkit.level.generator.structure.data.JigsawTemplate;
import cn.nukkit.math.NukkitRandom;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Jigsaw 拼装：权重、连接器匹配、旋转/锚点、深度/距离限制与写块。
 * <p>
 * Jigsaw assembly: weights, connector matching, rotation/anchor, depth/distance limits and writes.
 */
class JigsawStructureTest {

    private static final String ROAD = "trail_ruins/roads/road_section_1";
    private static final String ROAD_SPACER = "trail_ruins/roads/road_spacer_1";
    private static final String WALL = "ancient_city/walls/intact_horizontal_wall_1";
    private static final String ONE_ROOM = "trail_ruins/tower/one_room_1";

    @BeforeAll
    static void initializeServer() {
        MockServer.init();
    }

    @Test
    void assemblesNonOverlappingPieces() {
        JigsawStructure structure = roadChain().maxDepth(3).build();
        JigsawLayout layout = structure.layout(new RecordingLevel(), 0, 60, 0, new NukkitRandom(42));

        assertTrue(layout.pieces().size() > 1, "a self-referencing road pool must attach more than the start piece");
        assertFalse(layout.truncated());
        assertSame(layout.pieces().get(0), layout.startPiece());
        for (int i = 0; i < layout.pieces().size(); i++) {
            assertEquals(i == 0, layout.pieces().get(i).depth() == 0);
            for (int j = i + 1; j < layout.pieces().size(); j++) {
                assertFalse(strictlyIntersects(layout.pieces().get(i).bounds(), layout.pieces().get(j).bounds()),
                        "pieces " + i + " and " + j + " overlap");
            }
        }
        BoundingBox union = union(layout.pieces());
        assertEquals(union.x0, layout.bounds().getMin().getX());
        assertEquals(union.y1, layout.bounds().getMax().getY());
        assertEquals(union.z1, layout.bounds().getMax().getZ());
    }

    @Test
    void closedBoxesIntersectOnlyWhenSharingACell() {
        BoundingBox first = new BoundingBox(0, 0, 0, 2, 2, 2);

        assertTrue(first.intersects(new BoundingBox(2, 0, 0, 4, 2, 2)),
                "a single shared cell is a real overlap");
        assertTrue(new BoundingBox(2, 0, 0, 4, 2, 2).intersects(first),
                "sharing one cell must be detected in both argument orders");
        assertFalse(first.intersects(new BoundingBox(3, 0, 0, 5, 2, 2)),
                "boxes abutting on a face plane do not overlap");
        assertTrue(first.intersects(new BoundingBox(0, 0, 0, 1, 1, 1)),
                "a fully contained box still overlaps");
    }

    @Test
    void sameSeedProducesSameLayout() {
        JigsawStructure structure = roadChain().maxDepth(3).build();
        JigsawLayout first = structure.layout(new RecordingLevel(), 0, 60, 0, new NukkitRandom(7));
        JigsawLayout second = structure.layout(new RecordingLevel(), 0, 60, 0, new NukkitRandom(7));

        assertEquals(first.pieces().size(), second.pieces().size());
        for (int i = 0; i < first.pieces().size(); i++) {
            JigsawPiece a = first.pieces().get(i);
            JigsawPiece b = second.pieces().get(i);
            assertEquals(a.templateName(), b.templateName());
            assertEquals(a.x(), b.x());
            assertEquals(a.y(), b.y());
            assertEquals(a.z(), b.z());
            assertEquals(a.rotation(), b.rotation());
        }
    }

    @Test
    void maxDepthZeroPlacesOnlyTheStartPiece() {
        JigsawLayout layout = roadChain().maxDepth(0).build()
                .layout(new RecordingLevel(), 0, 60, 0, new NukkitRandom(1));

        assertEquals(1, layout.pieces().size());
        assertEquals(0, layout.startPiece().depth());
    }

    @Test
    void startConnectorMovesTheAnchorToTheRequestedPosition() {
        JigsawStructure structure = JigsawStructure.builder("anchor", roadPools(ROAD_SPACER), "trail_ruins/roads")
                .maxDepth(0)
                .startRotation(0)
                .startConnector(connector -> connector.index() == 4)
                .build();
        JigsawLayout layout = structure.layout(new RecordingLevel(), 100, 70, 100, new NukkitRandom(1));

        assertEquals(1, layout.pieces().size());
        JigsawConnector anchor = layout.startPiece().connectors().get(4);
        assertEquals(100, anchor.worldX());
        assertEquals(70, anchor.worldY());
        assertEquals(100, anchor.worldZ());
    }

    @Test
    void maxDistanceRejectsEveryChild() {
        JigsawLayout layout = roadChain()
                .maxDepth(3)
                .maxDistance(0, 0)
                .build()
                .layout(new RecordingLevel(), 0, 60, 0, new NukkitRandom(3));

        assertEquals(1, layout.pieces().size());
    }

    @Test
    void weightZeroIsNeverSelected() {
        StructurePool pool = StructurePool.builder("weight/probe")
                .element(ROAD, 0)
                .element(ROAD_SPACER, 5)
                .build();
        for (int seed = 0; seed < 20; seed++) {
            List<PoolElement> shuffled = pool.shuffledElements(new NukkitRandom(seed));
            assertEquals(5, shuffled.size());
            assertTrue(shuffled.stream().allMatch(element -> element.templateName().equals(ROAD_SPACER)));
        }
    }

    @Test
    void fallbackPoolIsUsedWhenPrimaryElementsAreExhausted() {
        StructurePools pools = StructurePools.of(
                StructurePool.builder("start")
                        .element(PoolElement.builder(ROAD, 1)
                                .connector(0, ConnectorRule.builder().target("fallback_probe").pool("primary").build())
                                .build())
                        .build(),
                StructurePool.builder("primary")
                        .fallback("fallback")
                        .element(PoolElement.builder(ROAD_SPACER, 0)
                                .connector(1, ConnectorRule.builder().name("fallback_probe").build())
                                .build())
                        .build(),
                StructurePool.builder("fallback")
                        .element(PoolElement.builder(ROAD_SPACER, 1)
                                .connector(1, ConnectorRule.builder().name("fallback_probe").build())
                                .build())
                        .build());
        JigsawLayout layout = JigsawStructure.builder("fallback", pools, "start")
                .maxDepth(1)
                .build()
                .layout(new RecordingLevel(), 0, 60, 0, new NukkitRandom(5));

        assertTrue(layout.pieces().size() > 1);
        assertTrue(layout.pieces().stream().skip(1).allMatch(piece -> piece.templateName().equals(ROAD_SPACER)));
    }

    @Test
    void writesBlocksAndReplacesJigsawCellsWithFinalStates() {
        RecordingLevel level = new RecordingLevel();
        JigsawLayout layout = roadChain().maxDepth(2).build().generate(level, 0, 60, 0, new NukkitRandom(11));

        assertTrue(layout.blockCount() > 0);
        assertFalse(level.writes.isEmpty());
        for (Map.Entry<Long, Integer> write : level.writes.entrySet()) {
            assertNotEquals(BlockID.JIGSAW, write.getValue(), "jigsaw blocks must be removed");
        }
        for (JigsawPiece piece : layout.pieces()) {
            Map<Integer, Integer> finalStates = piece.finalStates();
            for (JigsawConnector connector : piece.connectors()) {
                int index = piece.template().index(connector.localX(), connector.localY(), connector.localZ());
                Integer finalState = finalStates.get(index);
                if (finalState == null || finalState == JigsawTemplate.FINAL_STATE_SKIP) {
                    continue;
                }
                // 每格写入各自连接的 final_state，而不是一律清成空气
                // Each connector cell is written with its own final_state, not blanket air
                Integer id = level.blockAt(connector.worldX(), connector.worldY(), connector.worldZ());
                assertNotNull(id, "connector cells must be written with their final_state");
                assertEquals(finalState >> Block.DATA_BITS, id.intValue(),
                        "connector cell id must match its final_state");
            }
        }
    }

    @Test
    void integrityReducesWrittenBlocks() {
        RecordingLevel full = new RecordingLevel();
        JigsawStructure complete = JigsawStructure.builder("full", roadPools(ROAD_SPACER), "trail_ruins/roads")
                .maxDepth(0).startRotation(0).build();
        complete.generate(full, 0, 60, 0, new NukkitRandom(0));

        StructurePools half = StructurePools.of(
                StructurePool.builder("trail_ruins/roads")
                        .element(PoolElement.builder(ROAD, 1).integrity(50f).build())
                        .build());
        RecordingLevel partial = new RecordingLevel();
        JigsawStructure.builder("half", half, "trail_ruins/roads")
                .maxDepth(0).startRotation(0).build()
                .generate(partial, 0, 60, 0, new NukkitRandom(0));

        assertTrue(partial.writes.size() < full.writes.size());
    }

    @Test
    void rotationSwapsTheFootprint() {
        StructurePools pools = StructurePools.of(
                StructurePool.builder("ancient_city/walls").element(WALL, 1).build());
        JigsawStructure structure = JigsawStructure.builder("rotate", pools, "ancient_city/walls")
                .maxDepth(0).startRotation(1).build();
        JigsawPiece piece = structure.layout(new RecordingLevel(), 0, 60, 0, new NukkitRandom(0)).startPiece();

        assertEquals(21, piece.rotatedSizeX());
        assertEquals(18, piece.rotatedSizeZ());
        assertEquals(0, piece.bounds().x0);
        assertEquals(20, piece.bounds().x1);
        assertEquals(17, piece.bounds().z1);
    }

    @Test
    void connectorsUseRestoredVanillaFacings() {
        assertEquals(List.of(cn.nukkit.math.BlockFace.SOUTH),
                JigsawStructure.connectors(WALL).get(1).facings());

        // 连接点朝向来自侧车的原版数据：城市中心外侧只朝西，不再按几何推导出多个候选
        // Connector facings come from the sidecar's vanilla data: the city-centre outer connector
        // faces only west instead of several inferred candidates
        List<cn.nukkit.math.BlockFace> corner =
                JigsawStructure.connectors("ancient_city/city_center/city_center_1").get(0).facings();
        assertEquals(List.of(cn.nukkit.math.BlockFace.WEST), corner);

        // 试炼密室已改用原版朝向数据（straight_1 的连接点 0 实际朝西），几何推导用例改用未覆盖的模板
        // Trial chambers use the vanilla orientation data (straight_1 connector 0 faces west), so the
        // inference case uses a template without that data
        assertEquals(List.of(cn.nukkit.math.BlockFace.UP),
                JigsawStructure.connectors("ancient_city/structures/barracks").get(1).facings());
    }

    @Test
    void highSelectionPriorityWinsTheLastPieceSlot() {
        StructurePools pools = StructurePools.of(
                StructurePool.builder("start").element("trial_chambers/chamber/assembly", 1).build(),
                StructurePool.builder("trial_chambers/spawner/ranged")
                        .element("trial_chambers/spawner/connectors/ranged", 1).build(),
                StructurePool.builder("trial_chambers/reward/all")
                        .element("trial_chambers/reward/vault", 1).build());
        JigsawStructure structure = JigsawStructure.builder("priority", pools, "start").maxPieces(2).build();
        for (int seed = 0; seed < 8; seed++) {
            JigsawLayout layout = structure.layout(new RecordingLevel(), 0, 60, 0, NukkitRandom.seeded(seed));
            assertEquals("trial_chambers/spawner/connectors/ranged", layout.pieces().get(1).templateName());
        }
    }

    @Test
    void placementPriorityExpandsTheHigherPriorityBranchFirst() {
        PoolElement chamber = PoolElement.builder("trial_chambers/chamber/chamber_1", 1)
                .connector(22, ConnectorRule.builder().target("spawner_connector").pool("low").build())
                .connector(7, ConnectorRule.builder().target("spawner_connector").pool("high").build())
                .build();
        StructurePools pools = StructurePools.of(
                StructurePool.builder("start").element(chamber).build(),
                StructurePool.builder("low").element("trial_chambers/spawner/connectors/ranged", 1).build(),
                StructurePool.builder("high").element("trial_chambers/spawner/connectors/breeze", 1).build(),
                StructurePool.builder("trial_chambers/spawner/contents/ranged")
                        .element("trial_chambers/spawner/ranged/skeleton", 1).build(),
                StructurePool.builder("trial_chambers/spawner/contents/breeze")
                        .element("trial_chambers/spawner/breeze/breeze", 1).build());
        JigsawStructure structure = JigsawStructure.builder("priority", pools, "start").maxPieces(4).build();
        JigsawLayout layout = structure.layout(new RecordingLevel(), 0, 60, 0, NukkitRandom.seeded(0));
        assertEquals("low", layout.pieces().get(1).poolName());
        assertEquals("high", layout.pieces().get(3).parent().poolName());
    }

    @Test
    void explicitFacingAndPoolOverrideControlTheAttachment() {
        StructurePools pools = StructurePools.of(
                StructurePool.builder("roads")
                        .element(PoolElement.builder(ROAD, 1)
                                .connector(4, ConnectorRule.builder()
                                        // 空气方块连接点朝下，源连接点必须朝上与之相对；
                                        // 同时提供原版名字，否则侧车的 target/name 会拒绝连接
                                        // The air block's connector faces down, so the source must
                                        // face up; supply the vanilla name or the sidecar target/name
                                        // rejects the attachment
                                        .facing(cn.nukkit.math.BlockFace.UP)
                                        .target("block_connector")
                                        .pool("air")
                                        .build())
                                .build())
                        .build(),
                StructurePool.builder("air").element("bastion/blocks/air", 1).build());
        JigsawLayout layout = JigsawStructure.builder("override", pools, "roads")
                .maxDepth(1).maxPieces(2).startRotation(0).build()
                .layout(new RecordingLevel(), 0, 60, 0, new NukkitRandom(2));

        assertEquals(2, layout.pieces().size());
        JigsawPiece child = layout.pieces().get(1);
        assertEquals("bastion/blocks/air", child.templateName());
        assertEquals(4, child.x());
        assertEquals(62, child.y());
        assertEquals(2, child.z());
    }

    @Test
    void terrainMatchingUsesTheHeightProvider() {
        StructurePools pools = StructurePools.of(
                StructurePool.builder("roads")
                        .element(PoolElement.builder(ROAD, 1)
                                .connector(0, ConnectorRule.builder().pool("spacers").build())
                                .build())
                        .build(),
                StructurePool.builder("spacers")
                        .element(PoolElement.builder(ROAD_SPACER, 1)
                                .connector(1, ConnectorRule.builder().name("").build())
                                .projection(Projection.TERRAIN_MATCHING)
                                .build())
                        .build());
        JigsawLayout layout = JigsawStructure.builder("terrain", pools, "roads")
                .maxDepth(1).maxPieces(2).startRotation(0)
                .terrainHeight((x, z) -> 100)
                .build()
                .layout(new RecordingLevel(), 0, 60, 0, new NukkitRandom(4));

        assertEquals(2, layout.pieces().size());
        JigsawPiece child = layout.pieces().get(1);
        assertTrue(child.connectors().stream().anyMatch(connector -> connector.worldY() == 100),
                "the attached child connector must sit on the provided surface height");
    }

    @Test
    void emptyStartPoolProducesAnEmptyLayout() {
        StructurePools pools = StructurePools.of(
                StructurePool.builder("empty_start").element("empty", 1).build());
        JigsawLayout layout = JigsawStructure.builder("empty", pools, "empty_start")
                .build().layout(new RecordingLevel(), 0, 60, 0, new NukkitRandom(0));

        assertTrue(layout.isEmpty());
        assertNull(layout.bounds());
        assertEquals(0, layout.place(new RecordingLevel()));
    }

    private static JigsawStructure.Builder roadChain() {
        return JigsawStructure.builder("road", roadPools(ROAD_SPACER), "trail_ruins/roads");
    }

    private static StructurePools roadPools(String next) {
        return StructurePools.of(
                StructurePool.builder("trail_ruins/roads")
                        .defaultNextPool(next)
                        .element(ROAD, 1)
                        .build(),
                StructurePool.builder(next).element(ROAD_SPACER, 1).build());
    }

    private static boolean strictlyIntersects(BoundingBox first, BoundingBox second) {
        return first.x0 < second.x1 && first.x1 > second.x0
                && first.y0 < second.y1 && first.y1 > second.y0
                && first.z0 < second.z1 && first.z1 > second.z0;
    }

    private static BoundingBox union(List<JigsawPiece> pieces) {
        BoundingBox first = pieces.get(0).bounds();
        BoundingBox result = new BoundingBox(first.x0, first.y0, first.z0, first.x1, first.y1, first.z1);
        for (JigsawPiece piece : pieces) {
            result.expand(piece.bounds());
        }
        return result;
    }

    private static final class RecordingLevel extends SimpleChunkManager {

        private final Map<Long, BaseFullChunk> chunks = new HashMap<>();
        private final Map<Long, Integer> writes = new LinkedHashMap<>();

        private RecordingLevel() {
            super(0);
        }

        @Override
        public BaseFullChunk getChunk(int chunkX, int chunkZ) {
            return this.chunks.computeIfAbsent(key(chunkX, 0, chunkZ),
                    ignored -> LevelDBChunk.getEmptyChunk(chunkX, chunkZ));
        }

        @Override
        public void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean setBlockAtLayer(int x, int y, int z, int layer, int id, int data) {
            this.writes.put(key(x, y, z), id);
            return true;
        }

        private Integer blockAt(int x, int y, int z) {
            return this.writes.get(key(x, y, z));
        }

        @Override
        public int getMinBlockY() {
            return -64;
        }

        @Override
        public int getMaxBlockY() {
            return 319;
        }

        private static long key(int x, int y, int z) {
            return ((long) x & 0xffffffL) << 40 | ((long) y & 0xfffL) << 28 | ((long) z & 0xffffffL);
        }
    }
}
