package cn.nukkit.level.generator.structure.data;

import cn.nukkit.GameVersion;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.block.BlockSlab;
import cn.nukkit.block.BlockTypes;
import cn.nukkit.level.BlockPalette;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.level.generator.structure.StructureRotation;
import cn.nukkit.level.structure.Structure;
import cn.nukkit.level.structure.StructureIO;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.nbt.tag.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * structures.nbt 模板容器：解析、调色板换算、jigsaw 查询与放置。
 * <p>
 * structures.nbt template container: parsing, palette conversion, jigsaw queries and placement.
 * The container is pinned in resources, so the counts below are data-regression guards.
 */
class JigsawTemplatesTest {

    private static final String MANSION_ENTRANCE = "woodland_mansion/entrance";

    @Test
    void loadsEveryTemplateInTheContainer() {
        Set<String> names = JigsawTemplates.names();
        assertEquals(1149, names.size());
        assertTrue(names.contains("empty"));
        assertTrue(names.contains("trail_ruins/roads/road_spacer_1"));
        assertTrue(names.contains("ancient_city/city_center/city_center_1"));
        assertTrue(names.contains("igloo/top_trapdoor"));
        assertTrue(names.contains("igloo/top_no_trapdoor"));
        assertFalse(names.contains("igloo/top"));

        JigsawTemplate entrance = JigsawTemplates.require(MANSION_ENTRANCE);
        assertEquals(21, entrance.getSizeX());
        assertEquals(19, entrance.getSizeY());
        assertEquals(16, entrance.getSizeZ());
        assertEquals(16, entrance.getRotatedSizeX(1));
        assertEquals(21, entrance.getRotatedSizeZ(1));
        assertEquals(21, entrance.getRotatedSizeX(2));
        assertNull(JigsawTemplates.get(MANSION_ENTRANCE + "/missing"));
        assertThrows(IllegalArgumentException.class, () -> JigsawTemplates.require("nope"));
    }

    @Test
    void resolvesPaletteToLegacyIds() {
        int infoUpdateCells = 0;
        int chainCells = 0;
        int cells = 0;
        for (String name : JigsawTemplates.names()) {
            JigsawTemplate template = JigsawTemplates.get(name);
            for (int x = 0; x < template.getSizeX(); x++) {
                for (int y = 0; y < template.getSizeY(); y++) {
                    for (int z = 0; z < template.getSizeZ(); z++) {
                        int paletteIndex = template.getBlockIndex(0, template.index(x, y, z));
                        if (paletteIndex < 0) {
                            continue;
                        }
                        cells++;
                        int legacyId = template.getLegacyId(paletteIndex);
                        int id = legacyId >> Block.DATA_BITS;
                        if (id == BlockID.INFO_UPDATE) {
                            infoUpdateCells++;
                        }
                        if (id == BlockID.CHAIN_BLOCK) {
                            chainCells++;
                            assertEquals("minecraft:iron_chain",
                                    template.getPalette().get(paletteIndex).getString("name"));
                            assertEquals(0, legacyId & Block.DATA_MASK, "chain pillar_axis=y");
                        }
                    }
                }
            }
        }
        assertEquals(1030221, cells);
        // 源容器 30 个 -2 状态（共 93 格）本应是 minecraft:iron_chain[pillar_axis=y]，已按该状态哈希修复
        // The 30 -2 states (93 cells) are minecraft:iron_chain[pillar_axis=y] and now carry that state's hash
        assertEquals(0, infoUpdateCells);
        assertEquals(93, chainCells);
    }

    @Test
    void preservesMigratedLegacyTemplateData() {
        JigsawTemplate cage = JigsawTemplates.require("pillager_outpost/feature_cage1");
        assertEquals(6, cage.getSizeX());
        assertEquals(5, cage.getSizeY());
        assertEquals(6, cage.getSizeZ());

        JigsawTemplate wreck = JigsawTemplates.require("shipwreck/sideways_backhalf");
        assertEquals(BlockID.CHEST << Block.DATA_BITS, wreck.getLegacyId(3));

        JigsawTemplate bottom = JigsawTemplates.require("igloo/bottom");
        assertEquals(8, bottom.getStructure().getBlockEntities().size());
        List<String> markers = bottom.getStructure().getBlockEntities().values().stream()
                .map(tag -> tag.getCompound("block_entity_data"))
                .filter(tag -> "StructureBlock".equals(tag.getString("id")))
                .map(tag -> tag.getString("metadata"))
                .toList();
        assertEquals(3, markers.size());
        assertTrue(markers.containsAll(List.of("chest", "Villager", "Zombie Villager")));

        assertEquals(1, countBlock(JigsawTemplates.require("igloo/top_trapdoor"), BlockID.TRAPDOOR));
        assertEquals(0, countBlock(JigsawTemplates.require("igloo/top_no_trapdoor"), BlockID.TRAPDOOR));
        assertEquals(42, JigsawTemplates.require("fossil/skull_1").getLegacyOrder()[0]);
        assertEquals(0, JigsawTemplates.require(MANSION_ENTRANCE).getLegacyOrder().length);
    }

    private static int countBlock(JigsawTemplate template, int blockId) {
        int count = 0;
        for (int index = 0; index < template.getStructure().getVolume(); index++) {
            int paletteIndex = template.getBlockIndex(0, index);
            if (paletteIndex >= 0 && template.getLegacyId(paletteIndex) >> Block.DATA_BITS == blockId) {
                count++;
            }
        }
        return count;
    }

    /**
     * 每个连接点按自己的 final_state 替换；结构空位保留原地形，不能一律清成空气。
     * <p>
     * Every connector is replaced by its own final_state; structure void keeps the terrain instead of
     * blanket-clearing to air.
     */
    @Test
    void connectorCellsUseTheirOwnFinalState() {
        for (String name : List.of("ancient_city/city_center/city_center_1",
                "ancient_city/walls/intact_horizontal_wall_1")) {
            JigsawTemplate template = JigsawTemplates.require(name);
            TestWorld world = new TestWorld();
            JigsawTemplatePlacement.place(template, world,
                    new JigsawTemplatePlacement.Placement(0, 64, 0, 0, 0, 100f, null));

            for (JigsawTemplate.Jigsaw jigsaw : template.getJigsaws()) {
                int x = jigsaw.x();
                int y = 64 + jigsaw.y();
                int z = jigsaw.z();
                int finalState = jigsaw.finalState();
                if (finalState == JigsawTemplate.FINAL_STATE_SKIP) {
                    assertFalse(world.written(x, y, z),
                            name + " structure_void connector at " + x + "," + y + "," + z + " must keep terrain");
                } else {
                    assertTrue(world.written(x, y, z),
                            name + " connector at " + x + "," + y + "," + z + " must be replaced");
                    assertEquals(finalState >> Block.DATA_BITS, world.id(x, y, z), "final block at " + x + "," + z);
                    assertEquals(finalState & Block.DATA_MASK, world.data(x, y, z), "final meta at " + x + "," + z);
                }
            }
        }
    }

    /**
     * final_state 方括号里的 JE 属性必须落到旧版 meta，不能被静默丢弃成调色板的任意默认状态。
     * <p>
     * JE properties inside {@code final_state[...]} must reach the legacy metadata instead of being
     * dropped in favour of an arbitrary palette default.
     */
    @Test
    void finalStatePropertiesMapToLegacyMetadata() {
        assertFinalState("village/plains/houses/plains_small_house_1", 0, 0, 3,
                BlockID.WOOD_STAIRS, 0, 0x3F);
        assertFinalState("bastion/treasure/stairs/lower_stairs", 0, 0, 4,
                BlockID.POLISHED_BLACKSTONE_BRICK_STAIRS, 3, 0x3F);
        assertFinalState("village/plains/houses/plains_animal_pen_1", 0, 1, 2,
                BlockID.FENCE_GATE_OAK, 3, 0x0F);
        assertFinalState("village/savanna/houses/savanna_animal_pen_3", 4, 1, 8,
                BlockID.FENCE, 0xA0, 0xF0);
        assertFinalState("village/savanna/houses/savanna_weaponsmith_2", 0, 1, 6,
                BlockID.STONE_SLAB, 0, BlockSlab.SLAB_TOP_BIT);
        assertFinalState("village/taiga/taiga_decoration_5", 0, 0, 0,
                BlockID.CAMPFIRE_BLOCK, 2, 0x07);
    }

    /**
     * 府邸模板里的每个结构方块都必须有标记数据，否则箱子/刷怪点会静默消失。
     * <p>
     * Every structure block cell in a mansion template must have marker data, or chests and spawn
     * anchors silently disappear.
     */
    @Test
    void everyMansionStructureBlockHasAMarker() {
        for (String name : JigsawTemplates.names()) {
            if (!name.startsWith("woodland_mansion/")) {
                continue;
            }
            JigsawTemplate template = JigsawTemplates.require(name);
            Map<BlockVector3, String> markers = new HashMap<>();
            for (MansionMarkers.Marker marker : MansionMarkers.get(name)) {
                markers.put(new BlockVector3(marker.x(), marker.y(), marker.z()), marker.metadata());
            }
            for (int x = 0; x < template.getSizeX(); x++) {
                for (int y = 0; y < template.getSizeY(); y++) {
                    for (int z = 0; z < template.getSizeZ(); z++) {
                        int paletteIndex = template.getBlockIndex(0, template.index(x, y, z));
                        if (paletteIndex < 0) {
                            continue;
                        }
                        if (!"minecraft:structure_block".equals(
                                template.getPalette().get(paletteIndex).getString("name"))) {
                            continue;
                        }
                        assertTrue(markers.containsKey(new BlockVector3(x, y, z)),
                                name + " structure block at " + x + "," + y + "," + z + " has no marker");
                    }
                }
            }
        }
    }

    private static void assertFinalState(String templateName, int x, int y, int z,
                                         int expectedId, int expectedMeta, int mask) {
        JigsawTemplate.Jigsaw connector = JigsawTemplates.getJigsaws(templateName).stream()
                .filter(jigsaw -> jigsaw.x() == x && jigsaw.y() == y && jigsaw.z() == z)
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "No connector at " + x + "," + y + "," + z + " in " + templateName));
        int finalState = connector.finalState();
        assertEquals(expectedId, finalState >> Block.DATA_BITS, templateName + " final block");
        assertEquals(expectedMeta, finalState & Block.DATA_MASK & mask, templateName + " final meta bits");
    }

    @Test
    void directPlacementUsesStructureBlocksOnlyAsMarkers() {
        JigsawTemplate template = JigsawTemplates.require("underwater_ruin/brick_2");
        assertEquals(1, template.getStructure().getBlockEntities().size());
        TestWorld world = new TestWorld();
        List<CompoundTag> callbacks = new ArrayList<>();

        int markers = 0;
        for (int index = 0; index < template.getStructure().getVolume(); index++) {
            int paletteIndex = template.getBlockIndex(0, index);
            if (paletteIndex < 0 || template.getLegacyId(paletteIndex) >> Block.DATA_BITS != BlockID.STRUCTURE_BLOCK) {
                continue;
            }
            int x = index / (template.getSizeY() * template.getSizeZ());
            int y = index % (template.getSizeY() * template.getSizeZ()) / template.getSizeZ();
            int z = index % template.getSizeZ();
            // 标记格预先有方块：处理器跳过结构方块，不能把它挖成空气
            // Pre-fill the marker cell: the processor skips structure blocks instead of carving them to air
            world.setBlockAtLayer(x, 64 + y, z, 0, BlockID.STONE, 7);
            markers++;
        }

        JigsawTemplates.place(template.getName(), world, 0, 64, 0, 0, 0, 100f, callbacks::add);

        assertEquals(1, callbacks.size());
        assertEquals("chest", callbacks.get(0).getString("metadata"));
        for (int index = 0; index < template.getStructure().getVolume(); index++) {
            int paletteIndex = template.getBlockIndex(0, index);
            if (paletteIndex < 0 || template.getLegacyId(paletteIndex) >> Block.DATA_BITS != BlockID.STRUCTURE_BLOCK) {
                continue;
            }
            int x = index / (template.getSizeY() * template.getSizeZ());
            int y = index % (template.getSizeY() * template.getSizeZ()) / template.getSizeZ();
            int z = index % template.getSizeZ();
            assertEquals(BlockID.STONE, world.id(x, 64 + y, z), "structure_block marker must be skipped");
            assertEquals(7, world.data(x, 64 + y, z));
        }
        assertEquals(1, markers);
    }

    /**
     * 容器按 x 最快存放，MOT 按 z 最快；转置写错时火把会挂到错误的邻居上。
     * <p>
     * The container is x-fastest, MOT is z-fastest; a wrong transpose detaches torches from their walls.
     */
    @Test
    void transposesBlockOrder() {
        int attached = 0;
        int torches = 0;
        for (String name : JigsawTemplates.names()) {
            JigsawTemplate template = JigsawTemplates.get(name);
            for (int x = 0; x < template.getSizeX(); x++) {
                for (int y = 0; y < template.getSizeY(); y++) {
                    for (int z = 0; z < template.getSizeZ(); z++) {
                        int paletteIndex = template.getBlockIndex(0, template.index(x, y, z));
                        if (paletteIndex < 0) {
                            continue;
                        }
                        var state = template.getPalette().get(paletteIndex);
                        if (!state.getString("name").endsWith("torch")) {
                            continue;
                        }
                        String facing = state.getCompound("states").getString("torch_facing_direction");
                        int dx = 0;
                        int dz = 0;
                        switch (facing) {
                            case "west" -> dx = -1;
                            case "east" -> dx = 1;
                            case "north" -> dz = -1;
                            case "south" -> dz = 1;
                            default -> {
                            }
                        }
                        if (dx == 0 && dz == 0) {
                            continue;
                        }
                        int neighbourX = x + dx;
                        int neighbourZ = z + dz;
                        if (neighbourX < 0 || neighbourX >= template.getSizeX()
                                || neighbourZ < 0 || neighbourZ >= template.getSizeZ()) {
                            continue;
                        }
                        int neighbour = template.getBlockIndex(0, template.index(neighbourX, y, neighbourZ));
                        torches++;
                        if (neighbour >= 0) {
                            attached++;
                        }
                    }
                }
            }
        }
        assertEquals(605, torches);
        assertEquals(torches, attached);
    }

    @Test
    void exposesJigsawConnectors() {
        List<JigsawTemplate.Jigsaw> jigsaws =
                JigsawTemplates.getJigsaws("ancient_city/city_center/city_center_1");
        assertEquals(5, jigsaws.size());
        JigsawTemplate.Jigsaw first = jigsaws.get(0);
        assertEquals(0, first.x());
        assertEquals(1, first.y());
        assertEquals(0, first.z());
        assertEquals(0, first.facingDirection());
        assertEquals("empty", first.name());
        assertEquals("connect_bottom", first.target());
        assertEquals("ancient_city/city_center/walls", first.pool());
        assertTrue(first.finalState() >= 0, "final_state must resolve to a legacy block id");
        assertNotNull(first.orientation(), "sidecar orientation");
        assertTrue(JigsawTemplates.getJigsaws("empty").isEmpty());
        assertTrue(JigsawTemplates.getJigsaws("nope").isEmpty());
    }

    @Test
    void placesEveryNonVoidCell() {
        TestWorld world = new TestWorld();
        JigsawTemplate template = JigsawTemplates.require(MANSION_ENTRANCE);
        int placed = JigsawTemplates.place(MANSION_ENTRANCE, world, 0, 64, 0, 0, 0);

        assertEquals(nonVoidCells(template), placed);
        for (int x = 0; x < template.getSizeX(); x++) {
            for (int y = 0; y < template.getSizeY(); y++) {
                for (int z = 0; z < template.getSizeZ(); z++) {
                    int paletteIndex = template.getBlockIndex(0, template.index(x, y, z));
                    if (paletteIndex < 0) {
                        continue;
                    }
                    int legacyId = template.getLegacyId(paletteIndex);
                    assertEquals(legacyId >> Block.DATA_BITS, world.id(x, 64 + y, z));
                    assertEquals(legacyId & Block.DATA_MASK, world.data(x, 64 + y, z));
                }
            }
        }
    }

    /**
     * 真实未知状态模板曾被整格跳过；修复后它的铁链格必须在每个旋转下都真正写入。
     * <p>
     * A real formerly-unknown-state template used to skip those cells entirely; after the palette
     * repair its iron-chain cells must actually be written under every rotation.
     */
    @Test
    void placesFormerlyUnknownChainCellsOfARealTemplate() {
        String name = "trial_chambers/corridor/addon/reward_upper";
        JigsawTemplate template = JigsawTemplates.require(name);
        assertEquals(12, countBlock(template, BlockID.CHAIN_BLOCK));
        assertEquals(0, countBlock(template, BlockID.INFO_UPDATE));

        for (int rotation = 0; rotation < 4; rotation++) {
            TestWorld world = new TestWorld();
            JigsawTemplates.place(name, world, 0, 64, 0, rotation, 0);
            int checked = 0;
            for (int x = 0; x < template.getSizeX(); x++) {
                for (int y = 0; y < template.getSizeY(); y++) {
                    for (int z = 0; z < template.getSizeZ(); z++) {
                        int legacyId = legacyAt(template, x, y, z);
                        if (legacyId < 0 || legacyId >> Block.DATA_BITS != BlockID.CHAIN_BLOCK) {
                            continue;
                        }
                        long target = StructureRotation.transform(x, z, template.getSizeX(), template.getSizeZ(),
                                rotation, 0);
                        int targetX = (int) (target >> 32);
                        int targetZ = (int) target;
                        assertTrue(world.written(targetX, 64 + y, targetZ),
                                "chain cell not written at " + targetX + "," + (64 + y) + "," + targetZ
                                        + " rotation " + rotation);
                        assertEquals(BlockID.CHAIN_BLOCK, world.id(targetX, 64 + y, targetZ));
                        assertEquals(0, world.data(targetX, 64 + y, targetZ));
                        checked++;
                    }
                }
            }
            assertEquals(12, checked, "rotation " + rotation);
        }
    }

    /**
     * 用真实模板的几何重建原始的未知状态调色板：这些格必须按契约跳过并保留原地形。
     * <p>
     * Rebuilds the original unknown-state palette on a real template's geometry; those cells must be
     * skipped per contract and keep the existing terrain.
     */
    @Test
    void skipsInfoUpdateEntriesOfARealTemplateAndKeepsTheTerrain() {
        String name = "trial_chambers/corridor/addon/reward_upper";
        JigsawTemplate source = JigsawTemplates.require(name);
        JigsawTemplate template = withUnknownChainPalette(source);
        assertEquals(12, countBlock(template, BlockID.INFO_UPDATE));

        TestWorld world = new TestWorld();
        for (int x = 0; x < source.getSizeX(); x++) {
            for (int y = 0; y < source.getSizeY(); y++) {
                for (int z = 0; z < source.getSizeZ(); z++) {
                    if (legacyAt(source, x, y, z) >> Block.DATA_BITS == BlockID.CHAIN_BLOCK) {
                        world.setBlockAtLayer(x, 64 + y, z, 0, BlockID.STONE, 2);
                    }
                }
            }
        }

        int jigsawCells = 0;
        for (int index = 0; index < template.getStructure().getVolume(); index++) {
            int paletteIndex = template.getBlockIndex(0, index);
            if (paletteIndex >= 0 && template.getLegacyId(paletteIndex) >> Block.DATA_BITS == BlockID.JIGSAW) {
                jigsawCells++;
            }
        }

        int placed = JigsawTemplatePlacement.place(template, world,
                new JigsawTemplatePlacement.Placement(0, 64, 0, 0, 0, 100f, null));

        // 未知状态与 jigsaw 标记格都不写：前者保留地形，后者只在结构件内替换
        // Neither unknown states nor jigsaw marker cells are written: the former keeps terrain,
        // the latter are only replaced inside a jigsaw piece
        assertEquals(nonVoidCells(template) - 12 - jigsawCells, placed);
        for (int x = 0; x < source.getSizeX(); x++) {
            for (int y = 0; y < source.getSizeY(); y++) {
                for (int z = 0; z < source.getSizeZ(); z++) {
                    if (legacyAt(source, x, y, z) >> Block.DATA_BITS != BlockID.CHAIN_BLOCK) {
                        continue;
                    }
                    assertEquals(BlockID.STONE, world.id(x, 64 + y, z), "terrain at " + x + "," + y + "," + z);
                    assertEquals(2, world.data(x, 64 + y, z), "terrain data at " + x + "," + y + "," + z);
                }
            }
        }
    }

    private static JigsawTemplate withUnknownChainPalette(JigsawTemplate source) {
        List<CompoundTag> palette = new ArrayList<>(source.getPalette());
        int chainIndex = -1;
        for (int i = 0; i < palette.size(); i++) {
            if (source.getLegacyId(i) >> Block.DATA_BITS == BlockID.CHAIN_BLOCK) {
                chainIndex = i;
                break;
            }
        }
        assertTrue(chainIndex >= 0, "template has no iron-chain palette entry");

        palette.set(chainIndex, new CompoundTag().putString("name", "minecraft:unknown")
                .putCompound("states", new CompoundTag()));
        int[] legacyIds = new int[palette.size()];
        for (int i = 0; i < legacyIds.length; i++) {
            legacyIds[i] = source.getLegacyId(i);
        }
        legacyIds[chainIndex] = -1;

        int volume = source.getStructure().getVolume();
        int[] layer0 = new int[volume];
        int[] layer1 = new int[volume];
        for (int i = 0; i < volume; i++) {
            layer0[i] = source.getBlockIndex(0, i);
            layer1[i] = Structure.VOID;
        }
        Structure structure = new Structure(source.getSizeX(), source.getSizeY(), source.getSizeZ(),
                palette, legacyIds, layer0, layer1, Map.of(), List.of(), new BlockVector3(0, 0, 0));
        return new JigsawTemplate(source.getName() + "#unknown", structure, List.of(), new int[0]);
    }

    /**
     * 真实模板里的活板门在旋转后，meta 解码朝向必须与坐标变换一致（90°/270° 曾把顺逆时针表写反）。
     * <p>
     * Trapdoors in a real template must decode to the same face as the coordinate transform; the
     * 90°/270° tables used to be swapped.
     */
    @Test
    void rotatesTrapdoorFacingWithTheCoordinates() {
        String name = "trial_chambers/corridor/entrance_1";
        JigsawTemplate template = JigsawTemplates.require(name);

        for (int rotation : new int[]{1, 3}) {
            TestWorld world = new TestWorld();
            JigsawTemplates.place(name, world, 0, 64, 0, rotation, 0);
            int checked = 0;
            for (int x = 0; x < template.getSizeX(); x++) {
                for (int y = 0; y < template.getSizeY(); y++) {
                    for (int z = 0; z < template.getSizeZ(); z++) {
                        int legacyId = legacyAt(template, x, y, z);
                        if (legacyId < 0) {
                            continue;
                        }
                        int id = legacyId >> Block.DATA_BITS;
                        if (!BlockTypes.isTrapdoor(id)) {
                            continue;
                        }
                        int meta = legacyId & Block.DATA_MASK;
                        BlockFace expected = StructureRotation.rotateFace(
                                BlockFace.fromReversedHorizontalIndex(meta & 0x3), rotation);
                        long target = StructureRotation.transform(x, z, template.getSizeX(), template.getSizeZ(),
                                rotation, 0);
                        int targetX = (int) (target >> 32);
                        int targetZ = (int) target;
                        assertEquals(id, world.id(targetX, 64 + y, targetZ));
                        int placedMeta = world.data(targetX, 64 + y, targetZ);
                        assertEquals(expected, BlockFace.fromReversedHorizontalIndex(placedMeta & 0x3),
                                "trapdoor face at " + targetX + "," + (64 + y) + "," + targetZ
                                        + " rotation " + rotation);
                        assertEquals(meta & ~0x3, placedMeta & ~0x3, "open/top bits at " + targetX + "," + targetZ);
                        checked++;
                    }
                }
            }
            assertEquals(2, checked, "trapdoor cells at rotation " + rotation);
        }
    }

    @Test
    void clipsCellsOutsideTheWorldAndTheLoadedChunks() {
        JigsawTemplate template = JigsawTemplates.require(MANSION_ENTRANCE);
        int all = nonVoidCells(template);

        TestWorld high = new TestWorld();
        int placedHigh = JigsawTemplates.place(MANSION_ENTRANCE, high, 0, 310, 0, 0, 0);
        assertTrue(placedHigh > 0 && placedHigh < all, "Y clipping: " + placedHigh);

        TestWorld unloaded = new TestWorld();
        unloaded.unload(0, 0);
        int placedUnloaded = JigsawTemplates.place(MANSION_ENTRANCE, unloaded, 0, 64, 0, 0, 0);
        assertTrue(placedUnloaded > 0 && placedUnloaded < all, "chunk clipping: " + placedUnloaded);

        TestWorld voidWorld = new TestWorld();
        JigsawTemplates.place(MANSION_ENTRANCE, voidWorld, 0, 64, 0, 0, 0);
        for (int x = 0; x < template.getSizeX(); x++) {
            for (int y = 0; y < template.getSizeY(); y++) {
                for (int z = 0; z < template.getSizeZ(); z++) {
                    int paletteIndex = template.getBlockIndex(0, template.index(x, y, z));
                    if (paletteIndex < 0) {
                        assertFalse(voidWorld.written(x, 64 + y, z), "void cell written at " + x + "," + y + "," + z);
                    } else {
                        assertNotEquals(BlockID.STRUCTURE_VOID, voidWorld.id(x, 64 + y, z));
                    }
                }
            }
        }
    }

    @Test
    void mirrorsAndRotatesCells() {
        JigsawTemplate template = JigsawTemplates.require(MANSION_ENTRANCE);
        TestWorld plain = new TestWorld();
        JigsawTemplates.place(MANSION_ENTRANCE, plain, 0, 0, 0, 0, 0);

        TestWorld mirrored = new TestWorld();
        assertEquals(nonVoidCells(template), JigsawTemplates.place(MANSION_ENTRANCE, mirrored, 0, 0, 0, 0, 1));

        TestWorld rotated = new TestWorld();
        assertEquals(nonVoidCells(template), JigsawTemplates.place(MANSION_ENTRANCE, rotated, 0, 0, 0, 1, 0));

        for (int x = 0; x < template.getSizeX(); x++) {
            for (int y = 0; y < template.getSizeY(); y++) {
                for (int z = 0; z < template.getSizeZ(); z++) {
                    assertEquals(plain.id(x, y, z), mirrored.id(template.getSizeX() - 1 - x, y, z));
                    assertEquals(plain.id(x, y, z), rotated.id(template.getSizeZ() - 1 - z, y, x));
                }
            }
        }
    }

    /**
     * mirror=3 同时翻转两个水平轴，坐标等价于 180° 旋转。
     * <p>
     * Mirror 3 flips both horizontal axes, which equals a 180° rotation of the coordinates.
     */
    @Test
    void mirrorsBothAxes() {
        JigsawTemplate template = JigsawTemplates.require(MANSION_ENTRANCE);
        TestWorld plain = new TestWorld();
        JigsawTemplates.place(MANSION_ENTRANCE, plain, 0, 0, 0, 0, 0);

        TestWorld both = new TestWorld();
        assertEquals(nonVoidCells(template), JigsawTemplates.place(MANSION_ENTRANCE, both, 0, 0, 0, 0, 3));

        for (int x = 0; x < template.getSizeX(); x++) {
            for (int y = 0; y < template.getSizeY(); y++) {
                for (int z = 0; z < template.getSizeZ(); z++) {
                    assertEquals(plain.id(x, y, z),
                            both.id(template.getSizeX() - 1 - x, y, template.getSizeZ() - 1 - z));
                }
            }
        }
    }

    private static final int[] STAIRS_HALF_TURN = {1, 0, 3, 2, 5, 4, 7, 6};
    private static final int[] STAIRS_MIRROR_X = {1, 0, 2, 3, 5, 4, 6, 7};
    private static final int[] STAIRS_MIRROR_Z = {0, 1, 3, 2, 4, 5, 7, 6};

    /**
     * 旋转 180°：楼梯东西/南北朝向互换，倒置位保留。
     * <p>
     * Half turn: stair east/west and north/south facings swap while the upside-down bit is kept.
     */
    @Test
    void rotatesStairsByHalfTurn() {
        JigsawTemplate template = JigsawTemplates.require("woodland_mansion/1x2_c_stairs");
        TestWorld world = new TestWorld();
        assertTrue(JigsawTemplates.place(template.getName(), world, 0, 64, 0, 2, 0) > 0);

        int checked = 0;
        for (int x = 0; x < template.getSizeX(); x++) {
            for (int y = 0; y < template.getSizeY(); y++) {
                for (int z = 0; z < template.getSizeZ(); z++) {
                    int legacyId = legacyAt(template, x, y, z);
                    if (legacyId < 0) {
                        continue;
                    }
                    int id = legacyId >> Block.DATA_BITS;
                    if (id != BlockID.DARK_OAK_WOODEN_STAIRS && id != BlockID.BIRCH_WOOD_STAIRS) {
                        continue;
                    }
                    int meta = legacyId & Block.DATA_MASK;
                    int targetX = template.getSizeX() - 1 - x;
                    int targetZ = template.getSizeZ() - 1 - z;
                    assertEquals(id, world.id(targetX, 64 + y, targetZ), "stair id at " + targetX + "," + targetZ);
                    assertEquals(STAIRS_HALF_TURN[meta & 0x7] | (meta & ~0x7),
                            world.data(targetX, 64 + y, targetZ), "stair meta at " + targetX + "," + targetZ);
                    checked++;
                }
            }
        }
        assertTrue(checked > 10, "stair cells: " + checked);
    }

    /**
     * 沿 X 轴镜像互换楼梯东西朝向，沿 Z 轴镜像互换南北朝向。
     * <p>
     * An X mirror swaps stair east/west facings and a Z mirror swaps north/south facings.
     */
    @Test
    void mirrorsStairsFacing() {
        JigsawTemplate template = JigsawTemplates.require("woodland_mansion/1x2_c_stairs");
        TestWorld mirrorX = new TestWorld();
        TestWorld mirrorZ = new TestWorld();
        JigsawTemplates.place(template.getName(), mirrorX, 0, 64, 0, 0, 1);
        JigsawTemplates.place(template.getName(), mirrorZ, 0, 64, 0, 0, 2);

        int checked = 0;
        for (int x = 0; x < template.getSizeX(); x++) {
            for (int y = 0; y < template.getSizeY(); y++) {
                for (int z = 0; z < template.getSizeZ(); z++) {
                    int legacyId = legacyAt(template, x, y, z);
                    if (legacyId < 0) {
                        continue;
                    }
                    int id = legacyId >> Block.DATA_BITS;
                    if (id != BlockID.DARK_OAK_WOODEN_STAIRS && id != BlockID.BIRCH_WOOD_STAIRS) {
                        continue;
                    }
                    int meta = legacyId & Block.DATA_MASK;
                    int targetX = template.getSizeX() - 1 - x;
                    int targetZ = template.getSizeZ() - 1 - z;
                    assertEquals(STAIRS_MIRROR_X[meta & 0x7] | (meta & ~0x7),
                            mirrorX.data(targetX, 64 + y, z), "mirror X stair meta at " + targetX + "," + z);
                    assertEquals(STAIRS_MIRROR_Z[meta & 0x7] | (meta & ~0x7),
                            mirrorZ.data(x, 64 + y, targetZ), "mirror Z stair meta at " + x + "," + targetZ);
                    checked++;
                }
            }
        }
        assertTrue(checked > 10, "stair cells: " + checked);
    }

    /**
     * 箱子朝向：转 180° 南北/东西互换；沿 X 轴镜像互换东西，沿 Z 轴镜像互换南北。
     * <p>
     * Chest facing: a half turn swaps both axes, an X mirror swaps east/west and a Z mirror
     * swaps north/south.
     */
    @Test
    void rotatesAndMirrorsChestFacing() {
        JigsawTemplate template = firstTemplateWith(BlockID.CHEST);
        assertNotNull(template, "no template carries a chest");
        int sizeX = template.getSizeX();
        int sizeZ = template.getSizeZ();

        TestWorld halfTurn = new TestWorld();
        TestWorld mirrorX = new TestWorld();
        TestWorld mirrorZ = new TestWorld();
        JigsawTemplates.place(template.getName(), halfTurn, 0, 0, 0, 2, 0);
        JigsawTemplates.place(template.getName(), mirrorX, 0, 0, 0, 0, 1);
        JigsawTemplates.place(template.getName(), mirrorZ, 0, 0, 0, 0, 2);

        int checked = 0;
        for (int x = 0; x < sizeX; x++) {
            for (int y = 0; y < template.getSizeY(); y++) {
                for (int z = 0; z < sizeZ; z++) {
                    int legacyId = legacyAt(template, x, y, z);
                    if (legacyId < 0 || legacyId >> Block.DATA_BITS != BlockID.CHEST) {
                        continue;
                    }
                    int meta = legacyId & Block.DATA_MASK;
                    assertEquals(chestHalfTurn(meta), halfTurn.data(sizeX - 1 - x, y, sizeZ - 1 - z));
                    assertEquals(chestMirrorX(meta), mirrorX.data(sizeX - 1 - x, y, z));
                    assertEquals(chestMirrorZ(meta), mirrorZ.data(x, y, sizeZ - 1 - z));
                    checked++;
                }
            }
        }
        assertTrue(checked > 0, "chest cells: " + checked);
    }

    /**
     * mirror=3 时朝向方块按 180° 旋转 meta，而不是保持原值。
     * <p>
     * Mirror 3 rotates the meta of directional blocks by 180° instead of keeping it unchanged.
     */
    @Test
    void mirrorsBothAxesForDirectionalBlocks() {
        JigsawTemplate template = firstTemplateWith(BlockID.CHEST);
        assertNotNull(template, "no template carries a chest");
        int sizeX = template.getSizeX();
        int sizeZ = template.getSizeZ();

        TestWorld world = new TestWorld();
        JigsawTemplates.place(template.getName(), world, 0, 0, 0, 0, 3);

        int checked = 0;
        for (int x = 0; x < sizeX; x++) {
            for (int y = 0; y < template.getSizeY(); y++) {
                for (int z = 0; z < sizeZ; z++) {
                    int legacyId = legacyAt(template, x, y, z);
                    if (legacyId < 0 || legacyId >> Block.DATA_BITS != BlockID.CHEST) {
                        continue;
                    }
                    assertEquals(chestHalfTurn(legacyId & Block.DATA_MASK),
                            world.data(sizeX - 1 - x, y, sizeZ - 1 - z), "chest meta at " + x + "," + z);
                    checked++;
                }
            }
        }
        assertTrue(checked > 0, "chest cells: " + checked);
    }

    private static int legacyAt(JigsawTemplate template, int x, int y, int z) {
        int paletteIndex = template.getBlockIndex(0, template.index(x, y, z));
        return paletteIndex < 0 ? -1 : template.getLegacyId(paletteIndex);
    }

    private static JigsawTemplate firstTemplateWith(int blockId) {
        for (String name : JigsawTemplates.names()) {
            JigsawTemplate template = JigsawTemplates.get(name);
            for (int x = 0; x < template.getSizeX(); x++) {
                for (int y = 0; y < template.getSizeY(); y++) {
                    for (int z = 0; z < template.getSizeZ(); z++) {
                        int legacyId = legacyAt(template, x, y, z);
                        if (legacyId >= 0 && legacyId >> Block.DATA_BITS == blockId) {
                            return template;
                        }
                    }
                }
            }
        }
        return null;
    }

    private static int chestHalfTurn(int meta) {
        int extra = meta & ~0x7;
        return extra | switch (meta & 0x7) {
            case 2 -> 3;
            case 3 -> 2;
            case 4 -> 5;
            case 5 -> 4;
            default -> meta & 0x7;
        };
    }

    private static int chestMirrorX(int meta) {
        int extra = meta & ~0x7;
        return extra | switch (meta & 0x7) {
            case 4 -> 5;
            case 5 -> 4;
            default -> meta & 0x7;
        };
    }

    private static int chestMirrorZ(int meta) {
        int extra = meta & ~0x7;
        return extra | switch (meta & 0x7) {
            case 2 -> 3;
            case 3 -> 2;
            default -> meta & 0x7;
        };
    }

    @Test
    void filtersByIntegrity() {
        int all = nonVoidCells(JigsawTemplates.require(MANSION_ENTRANCE));
        assertEquals(0, JigsawTemplates.place(MANSION_ENTRANCE, new TestWorld(), 0, 64, 0, 0, 0, 0f, null));
        int half = JigsawTemplates.place(MANSION_ENTRANCE, new TestWorld(), 0, 64, 0, 0, 0, 50f, null);
        assertTrue(half > all / 3 && half < all * 2 / 3, "integrity 50 wrote " + half + " of " + all);
    }

    @Test
    void exportsAsMcstructure() {
        Structure structure = JigsawTemplates.require(MANSION_ENTRANCE).getStructure();
        Structure reloaded = StructureIO.fromNbt(StructureIO.toNbt(structure), new BlockPalette(GameVersion.V1_26_40));

        assertEquals(structure.getSizeX(), reloaded.getSizeX());
        assertEquals(structure.getSizeY(), reloaded.getSizeY());
        assertEquals(structure.getSizeZ(), reloaded.getSizeZ());
        for (int x = 0; x < structure.getSizeX(); x++) {
            for (int y = 0; y < structure.getSizeY(); y++) {
                for (int z = 0; z < structure.getSizeZ(); z++) {
                    int index = structure.index(x, y, z);
                    assertEquals(structure.getBlockIndex(0, index) < 0, reloaded.getBlockIndex(0, index) < 0);
                }
            }
        }
    }

    private static int nonVoidCells(JigsawTemplate template) {
        int cells = 0;
        for (int x = 0; x < template.getSizeX(); x++) {
            for (int y = 0; y < template.getSizeY(); y++) {
                for (int z = 0; z < template.getSizeZ(); z++) {
                    if (template.getBlockIndex(0, template.index(x, y, z)) >= 0) {
                        cells++;
                    }
                }
            }
        }
        return cells;
    }

    /**
     * 记录写入结果的区块访问器；未加载的区块返回 null，模拟 population 的 3×3 窗口。
     * <p>
     * Records written blocks; unloaded chunks return null, mimicking population's 3×3 window.
     */
    private static final class TestWorld extends SimpleChunkManager {

        private static final BaseFullChunk STUB = LevelDBChunk.getEmptyChunk(0, 0);

        private final Map<Long, int[]> blocks = new HashMap<>();
        private final Set<Long> unloaded = new HashSet<>();

        private TestWorld() {
            super(0L);
        }

        private static long key(int x, int y, int z) {
            return ((long) x << 42) ^ ((long) y << 21) ^ (z + 1_000_000L);
        }

        private static long column(int chunkX, int chunkZ) {
            return ((long) chunkX << 32) | (chunkZ & 0xffffffffL);
        }

        private void unload(int chunkX, int chunkZ) {
            this.unloaded.add(column(chunkX, chunkZ));
        }

        private boolean written(int x, int y, int z) {
            return this.blocks.containsKey(key(x, y, z));
        }

        private int id(int x, int y, int z) {
            int[] value = this.blocks.get(key(x, y, z));
            return value == null ? BlockID.AIR : value[0];
        }

        private int data(int x, int y, int z) {
            int[] value = this.blocks.get(key(x, y, z));
            return value == null ? 0 : value[1];
        }

        @Override
        public boolean setBlockAtLayer(int x, int y, int z, int layer, int id, int data) {
            this.blocks.put(key(x, y, z), new int[]{id, data});
            return true;
        }

        @Override
        public BaseFullChunk getChunk(int chunkX, int chunkZ) {
            return this.unloaded.contains(column(chunkX, chunkZ)) ? null : STUB;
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
