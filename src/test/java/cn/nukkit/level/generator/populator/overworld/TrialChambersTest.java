package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.block.BlockTrialSpawner;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityTrialSpawner;
import cn.nukkit.blockentity.BlockEntityVault;
import cn.nukkit.blockentity.trialspawner.TrialSpawnerState;
import cn.nukkit.item.Item;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.Generator;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.level.generator.loot.AncientCityChest;
import cn.nukkit.level.generator.loot.TrialChambersChest;
import cn.nukkit.level.generator.populator.type.PopulatorJigsawStructure;
import cn.nukkit.level.generator.structure.TrialChambersStructure;
import cn.nukkit.level.generator.structure.data.JigsawTemplate;
import cn.nukkit.level.generator.structure.data.JigsawTemplates;
import cn.nukkit.level.generator.structure.jigsaw.*;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.ServerScheduler;
import cn.nukkit.scheduler.Task;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 试炼密室：池表与模板一致、34×34 候选唯一、拼装能越过起始件、写入无拼图方块残留、战利品表槽位完整。
 * <p>
 * Trial chambers: pool/template consistency, one candidate per 34x34 region, assembly beyond the start
 * piece, no leftover jigsaw blocks, and complete loot-table slots.
 */
class TrialChambersTest {

    private static final String PREFIX = "trial_chambers/";

    @BeforeAll
    static void initializeServer() {
        MockServer.init();
        BlockEntity.registerBlockEntity(BlockEntity.TRIAL_SPAWNER, BlockEntityTrialSpawner.class);
    }

    @AfterAll
    static void restoreScheduler() {
        when(MockServer.get().getScheduler()).thenReturn((ServerScheduler) null);
    }

    @Test
    void poolsReferenceExistingTemplatesOrPools() {
        StructurePools pools = TrialChambersStructure.pools();

        assertTrue(pools.contains(PREFIX + "chamber/end"));
        assertTrue(pools.contains(PREFIX + "hallway"));
        assertTrue(pools.contains(PREFIX + "chamber/addon"));
        assertTrue(pools.contains(PREFIX + "chambers/end"));
        assertTrue(pools.contains(PREFIX + "decor"));
        for (String name : pools.names()) {
            StructurePool pool = pools.get(name);
            // 容器缺少 chamber/assembly、eruption、pedestal、slanted 的子模板，这四个池只能终止
            // The container lacks the sub-templates of chamber/assembly, eruption, pedestal and
            // slanted, so those four pools are terminal
            for (PoolElement element : pool.elements()) {
                String target = element.templateName();
                assertTrue(JigsawTemplates.contains(target),
                        name + " references missing template " + target);
            }
            if (!pool.fallback().isEmpty()) {
                assertTrue(pools.contains(pool.fallback()), name + " fallback " + pool.fallback());
            }
            if (!pool.defaultNextPool().isEmpty()) {
                assertTrue(pools.contains(pool.defaultNextPool()), name + " default next " + pool.defaultNextPool());
            }
        }
    }

    @Test
    void startsFromTheEndPieces() {
        StructurePool start = TrialChambersStructure.pools().get(PREFIX + "chamber/end");
        Set<String> templates = start.elements().stream()
                .map(PoolElement::templateName)
                .collect(Collectors.toSet());

        assertEquals(Set.of(PREFIX + "corridor/end_1", PREFIX + "corridor/end_2"), templates);
    }

    /**
     * 容器里 674 个试炼密室连接点的 facing_direction 全是 0；精确朝向必须来自 JE 模板数据，
     * 缺失一个就会回退到几何推导（其中 419 个会猜错）。
     * <p>
     * All 674 trial-chamber connectors in the container carry {@code facing_direction=0}; their exact
     * orientation must come from the JE template data, and a missing entry falls back to geometry
     * inference (wrong for 419 of them).
     */
    @Test
    void restoresEveryTrialChamberConnectorOrientation() {
        int connectors = 0;
        for (String name : JigsawTemplates.names()) {
            if (!name.startsWith(PREFIX)) {
                continue;
            }
            JigsawTemplate template = JigsawTemplates.get(name);
            for (int i = 0; i < template.getJigsaws().size(); i++) {
                assertNotNull(template.getConnectorOrientation(i), name + " connector " + i);
                connectors++;
            }
        }
        assertEquals(674, connectors, "trial chambers connectors in the container");
        assertEquals("e6e3992c1fb535f4679a5d19948e332fb12c18640aa00c62897b74c5b666d7b7",
                orientationChecksum(), "sidecar data must cover every connector with the JE orientation");

        // JE 26.4 模板：corridor/straight_1 (5,3,1)=north_up、(3,3,1)=west_up、(9,0,2)=down_north，
        // spawner/connectors/melee (1,0,2)=north_up 且 rollable，hallway/rubble_chamber (2,3,0) 同
        assertJigsawOrientation(PREFIX + "corridor/straight_1", 5, 3, 1,
                BlockFace.NORTH, BlockFace.UP, false);
        assertJigsawOrientation(PREFIX + "corridor/straight_1", 3, 3, 1,
                BlockFace.WEST, BlockFace.UP, false);
        assertJigsawOrientation(PREFIX + "corridor/straight_1", 9, 0, 2,
                BlockFace.DOWN, BlockFace.NORTH, false);
        assertJigsawOrientation(PREFIX + "spawner/connectors/melee", 1, 0, 2,
                BlockFace.NORTH, BlockFace.UP, true);
        assertJigsawOrientation(PREFIX + "hallway/rubble_chamber", 2, 3, 0,
                BlockFace.NORTH, BlockFace.UP, true);
    }

    /**
     * 固定种子的布局必须用真实朝向，规模足够展开到多层，且只有祖先链可以包住子件：
     * 刷怪笼/补给内容仍嵌在房间里，无关结构件不得因“完全包含”被放过。
     * <p>
     * Fixed-seed layouts must use the true facings, grow deep enough, and only ancestor chains may
     * contain a child: spawner/supply content stays nested in its chamber while unrelated pieces can
     * no longer be admitted through a mere containment check.
     */
    @Test
    void fixedSeedsUseVanillaFacingAndKeepOnlyAncestorNesting() {
        long[] seeds = {0, 2, 7, 12, 18, 19};
        int contentPieces = 0;
        for (long seed : seeds) {
            JigsawLayout layout = TrialChambersStructure.builder().build()
                    .layout(new TestWorld(), 0, -32, 0, TrialChambersStructure.structureRandom(seed, 0, 0));

            assertTrue(layout.pieces().size() >= 90,
                    "seed " + seed + " assembled only " + layout.pieces().size() + " pieces");
            assertTrue(maxDepth(layout) >= 6, "seed " + seed + " depth " + maxDepth(layout));
            int width = layout.bounds().getMax().getX() - layout.bounds().getMin().getX() + 1;
            int depth = layout.bounds().getMax().getZ() - layout.bounds().getMin().getZ() + 1;
            // vanilla 池图允许长条布局，只要求至少一轴充分展开
            // The vanilla pool graph allows elongated layouts, so at least one axis must expand fully
            assertTrue(Math.max(width, depth) > 80, "seed " + seed + " footprint " + width + "x" + depth);
            if (seed == 12) {
                // 该种子能在结构件上限内完整收敛，用来证明大规模断言不是在截断布局上通过
                // This seed converges below the piece cap, so the large-layout assertions are not only
                // passing on a truncated layout
                assertFalse(layout.truncated(), "seed 12 must finish below the piece cap");
                assertTrue(layout.pieces().size() < 256, "seed 12 pieces " + layout.pieces().size());
            }

            contentPieces += assertExactFacingAndNoUnrelatedOverlap(layout, seed);
        }
        assertTrue(contentPieces > 0, "no spawner/supply/reward content piece was assembled");
    }

    private static int assertExactFacingAndNoUnrelatedOverlap(JigsawLayout layout, long seed) {
        int content = 0;
        List<JigsawPiece> pieces = layout.pieces();
        for (JigsawPiece piece : pieces) {
            JigsawTemplate template = piece.template();
            for (int i = 0; i < piece.connectors().size(); i++) {
                JigsawTemplate.JigsawOrientation orientation = template.getConnectorOrientation(i);
                assertNotNull(orientation, template.getName() + " connector " + i);
                JigsawConnector connector = piece.connectors().get(i);
                BlockFace facing = rotateFace(orientation.facing(), piece.rotation());
                assertEquals(List.of(facing), connector.facings(), template.getName() + " connector " + i
                        + " rotation " + piece.rotation());
                assertEquals(rotateFace(orientation.top(), piece.rotation()),
                        connector.topFor(facing), template.getName() + " top at connector " + i);
                assertEquals(orientation.rollable() ? JigsawJoint.ROLLABLE : JigsawJoint.ALIGNED,
                        connector.jointFor(facing), template.getName() + " joint at connector " + i);
            }
            if (isContentPiece(piece.templateName())) {
                content++;
                boolean nested = false;
                for (JigsawPiece ancestor = piece.parent(); ancestor != null; ancestor = ancestor.parent()) {
                    if (ancestor.bounds().contains(piece.bounds())) {
                        nested = true;
                        break;
                    }
                }
                assertTrue(nested, piece.templateName() + " at seed " + seed + " must stay inside an ancestor");
            }
        }

        for (int i = 0; i < pieces.size(); i++) {
            for (int j = i + 1; j < pieces.size(); j++) {
                JigsawPiece first = pieces.get(i);
                JigsawPiece second = pieces.get(j);
                if (!first.bounds().intersects(second.bounds())) {
                    continue;
                }
                JigsawPiece ancestor = isAncestor(first, second) ? first : second;
                JigsawPiece descendant = ancestor == first ? second : first;
                assertTrue(isAncestor(first, second) || isAncestor(second, first),
                        "seed " + seed + ": unrelated " + first.templateName() + " and "
                                + second.templateName() + " overlap");
                // 祖先包住后代时，后代的父件也必须在该祖先盒内：向外内容只能复用父件所在的
                // free-scope，不能借助已被扣除的外层祖先格子
                // When an ancestor contains a descendant, the descendant's parent must be inside that
                // ancestor as well: outward content may only reuse the parent's free scope, not a cell
                // that an outer ancestor already subtracted
                assertTrue(ancestor.bounds().contains(descendant.bounds()),
                        "seed " + seed + ": ancestor " + ancestor.templateName()
                                + " must contain " + descendant.templateName());
                assertNotNull(descendant.parent(), "non-start piece " + descendant.templateName());
                assertTrue(ancestor.bounds().contains(descendant.parent().bounds()),
                        "seed " + seed + ": " + descendant.templateName() + " inside "
                                + ancestor.templateName() + " but its parent " + descendant.parent().templateName()
                                + " is outside the same free scope");
            }
        }
        return content;
    }

    /**
     * 测试侧独立的顺时针旋转表，避免用生产 {@code StructureRotation.rotateFace} 生成期望值。
     * <p>
     * Test-local clockwise rotation table so expectations are not generated by the production
     * {@code StructureRotation.rotateFace}.
     */
    private static BlockFace rotateFace(BlockFace face, int rotation) {
        if (face.getAxis() == BlockFace.Axis.Y) {
            return face;
        }
        return switch (rotation & 3) {
            case 1 -> switch (face) {
                case NORTH -> BlockFace.EAST;
                case EAST -> BlockFace.SOUTH;
                case SOUTH -> BlockFace.WEST;
                case WEST -> BlockFace.NORTH;
                default -> face;
            };
            case 2 -> face.getOpposite();
            case 3 -> switch (face) {
                case NORTH -> BlockFace.WEST;
                case WEST -> BlockFace.SOUTH;
                case SOUTH -> BlockFace.EAST;
                case EAST -> BlockFace.NORTH;
                default -> face;
            };
            default -> face;
        };
    }

    private static String orientationChecksum() {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            List<String> names = new ArrayList<>(JigsawTemplates.names());
            Collections.sort(names);
            for (String name : names) {
                if (!name.startsWith(PREFIX)) {
                    continue;
                }
                JigsawTemplate template = JigsawTemplates.get(name);
                for (int i = 0; i < template.getJigsaws().size(); i++) {
                    JigsawTemplate.Jigsaw jigsaw = template.getJigsaws().get(i);
                    JigsawTemplate.JigsawOrientation orientation = template.getConnectorOrientation(i);
                    assertNotNull(orientation, name + " connector " + i);
                    String line = name + "|" + i + "|" + jigsaw.x() + "," + jigsaw.y() + "," + jigsaw.z()
                            + "|" + orientation.facing() + "|" + orientation.top() + "|"
                            + orientation.rollable() + "\n";
                    digest.update(line.getBytes(StandardCharsets.UTF_8));
                }
            }
            StringBuilder result = new StringBuilder();
            for (byte value : digest.digest()) {
                result.append(String.format("%02x", value));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static boolean isContentPiece(String name) {
        return name.equals(PREFIX + "chests/supply") || name.startsWith(PREFIX + "reward/")
                || (name.startsWith(PREFIX + "spawner/") && !name.startsWith(PREFIX + "spawner/connectors/"));
    }

    private static boolean isAncestor(JigsawPiece candidate, JigsawPiece piece) {
        for (JigsawPiece current = piece; current != null; current = current.parent()) {
            if (current == candidate) {
                return true;
            }
        }
        return false;
    }

    private static int maxDepth(JigsawLayout layout) {
        int depth = 0;
        for (JigsawPiece piece : layout.pieces()) {
            depth = Math.max(depth, piece.depth());
        }
        return depth;
    }

    private static void assertJigsawOrientation(String templateName, int x, int y, int z,
                                                BlockFace facing, BlockFace top, boolean rollable) {
        JigsawTemplate template = JigsawTemplates.require(templateName);
        List<JigsawTemplate.Jigsaw> jigsaws = template.getJigsaws();
        for (int i = 0; i < jigsaws.size(); i++) {
            JigsawTemplate.Jigsaw jigsaw = jigsaws.get(i);
            if (jigsaw.x() != x || jigsaw.y() != y || jigsaw.z() != z) {
                continue;
            }
            JigsawTemplate.JigsawOrientation orientation = template.getConnectorOrientation(i);
            assertNotNull(orientation, templateName + " connector " + i);
            assertEquals(facing, orientation.facing(), templateName + " facing");
            assertEquals(top, orientation.top(), templateName + " top");
            assertEquals(rollable, orientation.rollable(), templateName + " joint");
            return;
        }
        fail(templateName + " has no connector at " + x + "," + y + "," + z);
    }

    @Test
    void candidateIsUniquePerRegionAndStartYIsDeep() {
        long seed = 123456789L;
        for (int regionX = -2; regionX <= 2; regionX++) {
            for (int regionZ = -2; regionZ <= 2; regionZ++) {
                int candidates = 0;
                for (int dx = 0; dx < TrialChambersStructure.SPACING; dx++) {
                    for (int dz = 0; dz < TrialChambersStructure.SPACING; dz++) {
                        if (TrialChambersStructure.isCandidateChunk(seed,
                                regionX * TrialChambersStructure.SPACING + dx,
                                regionZ * TrialChambersStructure.SPACING + dz)) {
                            candidates++;
                        }
                    }
                }
                assertEquals(1, candidates, "region " + regionX + "," + regionZ);
            }
        }

        for (int seedOffset = 0; seedOffset < 32; seedOffset++) {
            int y = TrialChambersStructure.startY(new NukkitRandom(seedOffset));
            assertTrue(y >= TrialChambersStructure.MIN_START_Y && y < TrialChambersStructure.MAX_START_Y,
                    "start Y out of range: " + y);
        }
    }

    @Test
    void assemblesBeyondTheStartPiece() {
        JigsawStructure shallow = TrialChambersStructure.builder().maxDepth(2).maxPieces(24).build();
        boolean expanded = false;
        for (int seed = 0; seed < 16 && !expanded; seed++) {
            expanded = shallow.layout(new TestWorld(), 0, -32, 0, new NukkitRandom(seed)).pieces().size() > 1;
        }
        assertTrue(expanded, "trial chambers must attach at least one child piece");
    }

    @Test
    void writesBlocksWithoutLeftoverJigsaw() {
        TestWorld world = new TestWorld();
        JigsawLayout layout = TrialChambersStructure.builder().maxDepth(1).maxPieces(12).build()
                .generate(world, 0, -32, 0, new NukkitRandom(4));

        assertFalse(layout.isEmpty());
        assertTrue(layout.blockCount() > 0);
        assertFalse(world.writes.isEmpty());
        for (int id : world.writes.values()) {
            assertNotEquals(BlockID.JIGSAW, id, "jigsaw blocks must be cleared");
        }
    }

    @Test
    void populatorSkipsNonCandidateChunks() {
        TestWorld world = new TestWorld();
        int chunkX = 0;
        while (TrialChambersStructure.isCandidateChunk(1L, chunkX, 0)) {
            chunkX++;
        }

        new PopulatorTrialChambers().populate(world, chunkX, 0, new NukkitRandom(0),
                LevelDBChunk.getEmptyChunk(chunkX, 0));

        assertTrue(world.writes.isEmpty(), "non-candidate chunks must not generate the structure");
    }

    /**
     * 结构覆盖的区块还没 populate 时，populator 只能排队等待，不能立刻写方块（否则会被洞穴/地牢的
     * population 挖穿）；已生成但未 populate 的区块同样要等。
     * <p>
     * When a covered chunk is not populated yet, the populator must queue and wait instead of writing
     * blocks that the cave/dungeon population would carve away; a generated but unpopulated chunk must
     * wait as well.
     */
    @Test
    void populatorWaitsForPopulatedChunks() {
        LevelProvider provider = newProvider();
        when(provider.getLevel().getGenerator()).thenReturn(mock(Generator.class));

        ServerScheduler scheduler = mock(ServerScheduler.class);
        when(MockServer.get().getScheduler()).thenReturn(scheduler);
        List<Runnable> tasks = new ArrayList<>();
        doAnswer(invocation -> {
            tasks.add(invocation.getArgument(1));
            return null;
        }).when(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), any(Runnable.class), anyInt());

        for (boolean generated : new boolean[]{false, true}) {
            tasks.clear();
            ProviderWorld world = new ProviderWorld(provider, generated);
            int chunkX = 0;
            while (!TrialChambersStructure.isCandidateChunk(world.getSeed(), chunkX, 0)) {
                chunkX++;
            }

            new PopulatorTrialChambers().populate(world, chunkX, 0, new NukkitRandom(0), world.getChunk(chunkX, 0));

            assertFalse(tasks.isEmpty(), "generated=" + generated + ": covered chunks must be queued for population");
            assertEquals(0, world.writes, "generated=" + generated + ": no block may be written before population");
            PopulatorJigsawStructure.onLevelClosed(provider.getLevel());
        }
    }

    /**
     * 同一次抽取里的多次 roll 必须落在不同槽位；随机源总挑同一槽位时旧实现会让后一次覆盖前一次。
     * <p>
     * Repeated rolls in one draw must use distinct slots; with the random always picking the same slot,
     * the old implementation overwrote earlier loot.
     */
    @Test
    void repeatedRollsNeverShareASlot() {
        String template = PREFIX + "corridor/straight_1";
        for (long seed = 0; seed < 32; seed++) {
            // 走廊表 roll 次数为 1..3，与 fill 的第一次抽样一致
            // The corridor table rolls 1..3, matching fill's first draw
            int rolls = 1 + new NukkitRandom(seed).nextBoundedInt(3);
            NukkitRandom stuck = new NukkitRandom(seed) {
                @Override
                public int nextBoundedInt(int bound) {
                    // 槽位抽取的 bound 是 27；roll 次数、权重与数量保持原样
                    // Slot draws use bound 27; roll count, weights and counts stay untouched
                    return bound == 27 ? 4 : super.nextBoundedInt(bound);
                }
            };
            ListTag<CompoundTag> items = TrialChambersChest.chest(template, 27, stuck);
            assertEquals(rolls, nonAirSlots(items), "seed " + seed + " lost a roll");
        }
    }

    @Test
    void deepDarkOnlyBlocksTheStartOfAChamber() {
        TestWorld world = new TestWorld();
        int y = TrialChambersStructure.startY(TrialChambersStructure.structureRandom(1234L, 10, 1));
        PopulatorTrialChambers chambers = new PopulatorTrialChambers();
        world.chunk.setBiomeId(7, y, 7, 190);
        chambers.populate(world, 10, 1, NukkitRandom.seeded(1234L), world.chunk);
        assertTrue(world.writes.isEmpty());
        world.chunk.setBiomeId(7, y, 7, 1);
        world.chunk.setBiomeId(8, y, 7, 190);
        chambers.populate(world, 10, 1, NukkitRandom.seeded(1234L), world.chunk);
        assertFalse(world.writes.isEmpty());
    }

    @Test
    void chamberWithoutABreezeStillPlacesTrialSpawners() {
        NukkitRandom random = TrialChambersStructure.structureRandom(1234L, 14, 38);
        JigsawLayout layout = TrialChambersStructure.layout(new TestWorld(), 14 << 4,
                TrialChambersStructure.startY(random), 38 << 4, random);
        assertTrue(layout.pieces().stream().map(JigsawPiece::templateName)
                .anyMatch(name -> name.startsWith(PREFIX + "spawner/slow_ranged/")));
    }

    @Test
    void spawnerFamiliesAreChosenPerChamberAndShareTheRangedMob() {
        Set<String> families = new java.util.HashSet<>();
        for (int seed = 0; seed < 16; seed++) {
            NukkitRandom random = TrialChambersStructure.structureRandom(seed, 0, 0);
            JigsawLayout layout = TrialChambersStructure.layout(new TestWorld(), 0, -32, 0, random);
            Map<String, String> mobs = new HashMap<>();
            for (JigsawPiece piece : layout.pieces()) {
                String[] path = piece.templateName().split("/");
                if (path.length != 4 || !"spawner".equals(path[1]) || "connectors".equals(path[2])) continue;
                families.add(path[2]);
                String family = "slow_ranged".equals(path[2]) ? "ranged" : path[2];
                assertEquals(path[3], mobs.computeIfAbsent(family, ignored -> path[3]));
            }
        }
        assertTrue(families.containsAll(Set.of("ranged", "slow_ranged", "melee", "small_melee")), families.toString());
    }

    @Test
    void mainThreadPlacementCreatesTheVaultBeforeASaveCanIntervene() {
        LevelProvider provider = newProvider();
        Level world = provider.getLevel();
        BaseFullChunk chunk = LevelDBChunk.getEmptyChunk(1, -1, provider);
        when(world.getChunk(1, -1)).thenReturn(chunk);
        CompoundTag nbt = new CompoundTag().putString("id", BlockEntity.VAULT)
                .putInt("x", 17).putInt("y", -30).putInt("z", -4);
        boolean primary = MockServer.get().isPrimaryThread();
        when(MockServer.get().isPrimaryThread()).thenReturn(true);
        try (var entities = mockStatic(BlockEntity.class)) {
            BlockActorSpawnTask.place(world, nbt, 2);
            entities.verify(() -> BlockEntity.createBlockEntity(BlockEntity.VAULT, chunk, nbt));
        } finally {
            when(MockServer.get().isPrimaryThread()).thenReturn(primary);
        }
    }

    @Test
    void furnishesContainersWithLoot() {
        List<CompoundTag> entities = generatedBlockEntities(12345L);

        assertFalse(entities.isEmpty(), "the start pieces must furnish at least one container");
        boolean chestWithItems = false;
        for (CompoundTag nbt : entities) {
            String id = nbt.getString("id");
            assertTrue(Set.of("Chest", "Barrel", "Dispenser", "DecoratedPot", "TrialSpawner", "Vault").contains(id),
                    "unexpected block entity " + id);
            if ("Chest".equals(id)) {
                chestWithItems |= nbt.getList("Items", CompoundTag.class).size() == 27;
            }
        }
        assertTrue(chestWithItems, "chests must carry a full item list");
    }

    @Test
    void generatedSpawnersCanSelectTheSameMobAfterCooldownAndReload() {
        List<CompoundTag> spawners = generatedBlockEntities(12345L).stream()
                .filter(tag -> BlockEntity.TRIAL_SPAWNER.equals(tag.getString("id"))).toList();
        assertFalse(spawners.isEmpty());
        for (CompoundTag tag : spawners) {
            checkNextTrial(tag.copy(), false);
            checkNextTrial(tag.copy(), true);
        }
    }

    private static void checkNextTrial(CompoundTag tag, boolean ominous) {
        LevelProvider provider = newProvider();
        Level level = provider.getLevel();
        BlockTrialSpawner block = new BlockTrialSpawner();
        when(level.getServer()).thenReturn(MockServer.get());
        when(level.getGameRules()).thenReturn(GameRules.getDefault());
        when(level.getCurrentTick()).thenReturn(40001L);
        when(level.getBlock(any(Vector3.class))).thenReturn(block);
        var chunk = LevelDBChunk.getEmptyChunk(tag.getInt("x") >> 4, tag.getInt("z") >> 4, provider);
        var spawner = new BlockEntityTrialSpawner(chunk, tag);
        String mob = spawner.getSpawnCompound().getCompound("spawn_data").getString("TypeId");
        assertFalse(mob.isBlank());

        block.setTrialSpawnerState(TrialSpawnerState.COOLDOWN.ordinal());
        block.setOminous(ominous);
        assertTrue(spawner.onUpdate());
        assertEquals(TrialSpawnerState.WAITING_FOR_PLAYERS.ordinal(), block.getTrialSpawnerState());
        spawner.saveNBT();
        spawner.close();

        var reloaded = new BlockEntityTrialSpawner(chunk, tag.copy());
        block.setOminous(ominous);
        assertTrue(reloaded.onUpdate());
        assertEquals(TrialSpawnerState.WAITING_FOR_PLAYERS.ordinal(), block.getTrialSpawnerState());
        assertEquals(mob, reloaded.getSpawnCompound().getCompound("spawn_data").getString("TypeId"));
        reloaded.close();
    }

    /**
     * 不祥宝库必须带 {@code reward_ominous} 表和 {@code ominous_trial_key}；扫描种子直到拼出一座。
     * <p>
     * An ominous vault must carry the {@code reward_ominous} table and {@code ominous_trial_key};
     * seeds are scanned until the assembler produces one.
     */
    @Test
    void ominousVaultUsesOminousRewardTableAndKey() {
        for (long seed = 0; seed < 16; seed++) {
            for (CompoundTag nbt : generatedBlockEntities(seed)) {
                if (!BlockEntity.VAULT.equals(nbt.getString("id"))) {
                    continue;
                }
                CompoundTag config = nbt.getCompound(BlockEntityVault.TAG_CONFIG);
                if (!config.getString(BlockEntityVault.TAG_LOOT_TABLE).contains("reward_ominous")) {
                    continue;
                }
                assertEquals("loot_tables/chests/trial_chambers/reward_ominous.json",
                        config.getString(BlockEntityVault.TAG_LOOT_TABLE));
                assertEquals("minecraft:ominous_trial_key",
                        config.getCompound(BlockEntityVault.TAG_KEY_ITEM).getString("Name"));
                return;
            }
        }
        fail("no ominous vault in 16 seeds");
    }

    /**
     * 稀有陶片替换四个面之一，列表长度必须保持 4；旧的插入后删末位实现会把列表缩到 3。
     * <p>
     * A rare sherd replaces one of the four faces and the list must keep four entries; the old
     * insert-then-remove-last implementation shrank it to three for three of the four faces.
     */
    @Test
    void potSherdsAlwaysKeepFourFaces() {
        Set<String> rare = Set.of(
                "minecraft:flow_pottery_sherd",
                "minecraft:guster_pottery_sherd",
                "minecraft:scrape_pottery_sherd");
        boolean sawRare = false;
        for (long seed = 0; seed < 256; seed++) {
            ListTag<StringTag> sherds = TrialChambersChest.potSherds(new NukkitRandom(seed));
            assertEquals(4, sherds.size(), "seed " + seed);
            int rareFaces = 0;
            for (int face = 0; face < 4; face++) {
                String value = sherds.get(face).data;
                if (rare.contains(value)) {
                    rareFaces++;
                } else {
                    assertEquals("minecraft:brick", value, "seed " + seed + " face " + face);
                }
            }
            assertTrue(rareFaces <= 1, "seed " + seed + " has " + rareFaces + " rare sherds");
            sawRare |= rareFaces == 1;
        }
        assertTrue(sawRare, "no rare sherd in 256 seeds");
    }

    /**
     * 入口模板名同时含 {@code corridor}，必须先命中入口表；走廊模板不得产出入口专属物品。
     * <p>
     * Entrance template names also contain {@code corridor}, so the entrance table must win; corridor
     * pieces must never roll entrance-only items.
     */
    @Test
    void entranceChestsUseTheEntranceTable() {
        Item trialKey = Item.fromString("minecraft:trial_key");
        Item stick = Item.fromString("minecraft:stick");
        Item woodenAxe = Item.fromString("minecraft:wooden_axe");
        Item arrow = Item.fromString("minecraft:arrow");
        boolean sawTrialKey = false;
        for (long seed = 0; seed < 256; seed++) {
            ListTag<CompoundTag> entrance = TrialChambersChest.chest(
                    PREFIX + "corridor/entrance_1", 27, new NukkitRandom(seed));
            sawTrialKey |= containsItem(entrance, trialKey);

            ListTag<CompoundTag> straight = TrialChambersChest.chest(
                    PREFIX + "corridor/straight_1", 27, new NukkitRandom(seed));
            assertFalse(containsItem(straight, trialKey), "seed " + seed + ": corridor rolled a trial key");
            assertFalse(containsItem(straight, stick), "seed " + seed + ": corridor rolled a stick");
            assertFalse(containsItem(straight, woodenAxe), "seed " + seed + ": corridor rolled a wooden axe");
            assertFalse(containsItem(straight, arrow), "seed " + seed + ": corridor rolled an arrow");
        }
        assertTrue(sawTrialKey, "entrance chests must be able to roll the trial key");
    }

    /**
     * 十字路口木桶用 intersection_barrel，装饰木桶用 corridor；corridor/end_2 的箱子用 intersection 箱子表。
     * <p>
     * Intersection barrels roll {@code intersection_barrel}, decorative barrels roll {@code corridor},
     * and the chest in {@code corridor/end_2} rolls the {@code intersection} chest table.
     */
    @Test
    void intersectionContainersUseTheCorrectTables() {
        Item[] barrelOnly = {
                Item.fromString("minecraft:diamond_axe"),
                Item.fromString("minecraft:diamond_pickaxe"),
                Item.fromString("minecraft:compass"),
                Item.fromString("minecraft:bucket"),
                Item.fromString("minecraft:golden_axe"),
                Item.fromString("minecraft:golden_pickaxe"),
                Item.fromString("minecraft:baked_potato"),
        };
        Item[] corridorOnly = {
                Item.fromString("minecraft:iron_axe"),
                Item.fromString("minecraft:honeycomb"),
                Item.fromString("minecraft:stone_axe"),
                Item.fromString("minecraft:stone_pickaxe"),
                Item.fromString("minecraft:ender_pearl"),
                Item.fromString("minecraft:scaffolding"),
                Item.fromString("minecraft:torch"),
                Item.fromString("minecraft:tuff"),
        };
        Item[] intersectionChestOnly = {
                Item.fromString("minecraft:emerald_block"),
                Item.fromString("minecraft:diamond_block"),
                Item.fromString("minecraft:cake"),
                Item.fromString("minecraft:amethyst_shard"),
                Item.fromString("minecraft:iron_block"),
        };
        boolean sawBarrel = false;
        boolean sawCorridor = false;
        boolean sawIntersection = false;
        for (long seed = 0; seed < 128; seed++) {
            ListTag<CompoundTag> intersectionBarrel = TrialChambersChest.barrel(
                    PREFIX + "intersection/intersection_1", 27, new NukkitRandom(seed));
            ListTag<CompoundTag> decorativeBarrel = TrialChambersChest.barrel(
                    PREFIX + "decor/barrel", 27, new NukkitRandom(seed));
            ListTag<CompoundTag> intersectionChest = TrialChambersChest.chest(
                    PREFIX + "corridor/end_2", 27, new NukkitRandom(seed));
            for (Item item : barrelOnly) {
                sawBarrel |= containsItem(intersectionBarrel, item);
                assertFalse(containsItem(decorativeBarrel, item),
                        "seed " + seed + ": decorative barrel rolled intersection_barrel");
            }
            for (Item item : corridorOnly) {
                sawCorridor |= containsItem(decorativeBarrel, item);
                assertFalse(containsItem(intersectionBarrel, item),
                        "seed " + seed + ": intersection barrel rolled the corridor table");
            }
            for (Item item : intersectionChestOnly) {
                sawIntersection |= containsItem(intersectionChest, item);
                assertFalse(containsItem(intersectionBarrel, item),
                        "seed " + seed + ": intersection barrel rolled the intersection chest table");
            }
        }
        assertTrue(sawBarrel, "intersection barrels must roll intersection_barrel");
        assertTrue(sawCorridor, "decorative barrels must roll the corridor table");
        assertTrue(sawIntersection, "corridor/end_2 chests must roll the intersection chest table");
    }

    /**
     * hallway/encounter_4 的发射器在原版挂 corridor 表；模板名不含 corridor，旧实现会错用房间混合表。
     * <p>
     * The dispenser in hallway/encounter_4 uses the corridor table in vanilla; the old check missed it
     * because the template name lacks {@code corridor} and fell back to the chamber mixture.
     */
    @Test
    void hallwayEncounterFourDispenserUsesTheCorridorTable() {
        for (long seed = 0; seed < 64; seed++) {
            ListTag<CompoundTag> items = TrialChambersChest.dispenser(
                    PREFIX + "hallway/encounter_4", 9, new NukkitRandom(seed));
            for (CompoundTag item : items.getAll()) {
                String key = itemKey(item);
                if (key.isEmpty() || "0".equals(key) || "minecraft:air".equals(key)) {
                    continue;
                }
                assertEquals(Integer.toString(Item.ARROW), key, "seed " + seed + ": encounter_4 rolled the chamber table");
                int count = item.getByte("Count") & 0xff;
                assertTrue(count >= 4 && count <= 8, "seed " + seed + ": arrow count " + count);
            }
        }
    }

    /**
     * 原版 corridor/intersection/barrel/supply 的工具带 set_damage 与 enchant_randomly。
     * <p>
     * Vanilla corridor/intersection/barrel/supply tools carry {@code set_damage} and
     * {@code enchant_randomly}.
     */
    @Test
    void toolsKeepBedrockDamageAndEnchantment() {
        boolean damagedStoneAxe = false;
        boolean enchantedIronAxe = false;
        for (long seed = 0; seed < 256; seed++) {
            for (CompoundTag item : TrialChambersChest.chest(
                    PREFIX + "corridor/straight_1", 27, new NukkitRandom(seed)).getAll()) {
                String key = itemKey(item);
                if (Integer.toString(Item.STONE_AXE).equals(key)) {
                    damagedStoneAxe |= item.getShort("Damage") > 0;
                } else if (Integer.toString(Item.IRON_AXE).equals(key)) {
                    enchantedIronAxe |= hasEnchantment(item);
                }
            }
        }
        assertTrue(damagedStoneAxe, "stone axe must keep 15-80% remaining durability");
        assertTrue(enchantedIronAxe, "iron axe must keep its random enchantment");
    }

    private static boolean hasEnchantment(CompoundTag item) {
        if (!item.contains("tag")) {
            return false;
        }
        CompoundTag tag = item.getCompound("tag");
        return tag.contains("ench") && !tag.getList("ench", CompoundTag.class).getAll().isEmpty();
    }

    @Test
    void ordinaryRewardChestsRollUniqueLootOneQuarterOfTheTime() {
        Set<String> unique = Set.of("minecraft:golden_apple", "minecraft:bolt_armor_trim_smithing_template",
                "minecraft:guster_banner_pattern", "minecraft:music_disc_precipice", "minecraft:trident");
        int hits = 0;
        for (int seed = 0; seed < 1000; seed++) {
            var items = TrialChambersChest.reward(NukkitRandom.seeded(seed));
            if (items.getAll().stream().map(NBTIO::getItemHelper).anyMatch(item -> unique.contains(item.getNamespaceId()))) {
                hits++;
            }
        }
        assertEquals(0.25, hits / 1000.0, 0.05);
        assertEquals(TrialChambersChest.reward(NukkitRandom.seeded(123)),
                TrialChambersChest.reward(NukkitRandom.seeded(123)));
    }

    /**
     * reward 箱子按原版模板坐标识别：entrance_1 的 (6,3,7) 与 hallway/rubble*。
     * <p>
     * Reward chests are identified by vanilla template coordinates: (6,3,7) in entrance_1 and all
     * hallway/rubble* chests.
     */
    @Test
    void rewardChestsFollowVanillaCoordinates() {
        assertTrue(TrialChambersStructure.isRewardChest(PREFIX + "corridor/entrance_1",
                new BlockVector3(6, 3, 7)));
        assertFalse(TrialChambersStructure.isRewardChest(PREFIX + "corridor/entrance_1",
                new BlockVector3(4, 9, 14)));
        assertTrue(TrialChambersStructure.isRewardChest(PREFIX + "hallway/rubble",
                new BlockVector3(2, 2, 0)));
        assertTrue(TrialChambersStructure.isRewardChest(PREFIX + "hallway/rubble_chamber",
                new BlockVector3(2, 2, 0)));
        assertFalse(TrialChambersStructure.isRewardChest(PREFIX + "corridor/entrance_2",
                new BlockVector3(2, 2, 0)));
    }

    /**
     * 主题罐背面为对应陶片，其余三面红砖；undecorated 罐四面为红砖。
     * <p>
     * Themed pots carry their sherd on the back face and bricks elsewhere; undecorated pots are all
     * brick.
     */
    @Test
    void decoratedPotSherdsFollowTheTemplateTheme() {
        assertPotFaces(PREFIX + "decor/flow_pot", "minecraft:flow_pottery_sherd");
        assertPotFaces(PREFIX + "decor/guster_pot", "minecraft:guster_pottery_sherd");
        assertPotFaces(PREFIX + "decor/scrape_pot", "minecraft:scrape_pottery_sherd");
        assertPotFaces(PREFIX + "decor/undecorated_pot", "minecraft:brick");
    }

    /**
     * 药水与可疑炖菜不可堆叠，写进 NBT 的 Count 必须钳到 1，否则读档时会被静默改数量。
     * <p>
     * Potions and suspicious stew are unstackable; their NBT Count must be clamped to 1 or a reload
     * silently changes the stack size.
     */
    @Test
    void unstackableLootIsClampedToOne() {
        int seen = 0;
        for (long seed = 0; seed < 64; seed++) {
            seen += assertUnstackableCounts(TrialChambersChest.chest(
                    PREFIX + "chests/supply", 27, new NukkitRandom(seed)), seed);
            seen += assertUnstackableCounts(TrialChambersChest.dispenser(
                    PREFIX + "dispensers/chamber", 9, new NukkitRandom(seed)), seed);

            ListTag<CompoundTag> iceBox = new ListTag<>("Items");
            AncientCityChest.createIceBox(iceBox, new NukkitRandom(seed));
            seen += assertUnstackableCounts(iceBox, seed);
        }
        assertTrue(seen > 0, "no potion or stew was rolled; the clamp is untested");
    }

    private static void assertPotFaces(String template, String expectedSherd) {
        ListTag<StringTag> sherds = TrialChambersChest.potSherds(template, new NukkitRandom(0));
        assertEquals(4, sherds.size(), template);
        assertEquals(expectedSherd, sherds.get(0).data, template + " back face");
        for (int face = 1; face < 4; face++) {
            assertEquals("minecraft:brick", sherds.get(face).data, template + " face " + face);
        }
    }

    private static int assertUnstackableCounts(ListTag<CompoundTag> items, long seed) {
        int seen = 0;
        for (CompoundTag item : items.getAll()) {
            int id = item.getShort("id") & 0xffff;
            if (id == Item.POTION || id == Item.SPLASH_POTION || id == Item.LINGERING_POTION
                    || id == Item.SUSPICIOUS_STEW) {
                seen++;
                assertEquals(1, item.getByte("Count"), "seed " + seed + ": unstackable item count");
            }
        }
        return seen;
    }

    /**
     * 用与 NBTIO 相同的序列化形式比较物品，数字 ID 与字符串 ID 都按写入形态对齐。
     * <p>
     * Compares items through the same NBT form NBTIO writes, covering both numeric and string ids.
     */
    private static boolean containsItem(ListTag<CompoundTag> items, Item expected) {
        String key = itemKey(expected);
        for (CompoundTag item : items.getAll()) {
            if (key.equals(itemKey(item))) {
                return true;
            }
        }
        return false;
    }

    private static String itemKey(Item item) {
        return itemKey(NBTIO.putItemHelper(item));
    }

    private static String itemKey(CompoundTag item) {
        String name = item.getString("Name");
        return name.isEmpty() ? Integer.toString(item.getShort("id") & 0xffff) : name;
    }

    private static List<CompoundTag> generatedBlockEntities(long seed) {
        LevelProvider provider = newProvider();
        when(provider.getLevel().getSeed()).thenReturn(seed);

        ServerScheduler scheduler = mock(ServerScheduler.class);
        when(MockServer.get().getScheduler()).thenReturn(scheduler);
        List<Task> tasks = new ArrayList<>();
        doAnswer(invocation -> {
            tasks.add(invocation.getArgument(1));
            return null;
        }).when(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), any(Task.class), anyInt());

        TrialChambersStructure.generate(new ProviderWorld(provider), 0, -32, 0,
                TrialChambersStructure.structureRandom(seed, 0, 0));

        List<CompoundTag> result = new ArrayList<>(tasks.size());
        for (Task task : tasks) {
            result.add(((BlockActorSpawnTask) task).getNbt());
        }
        return result;
    }

    /**
     * 带主世界维度与 Level 的 provider；区块按 -64..319 建 section，避免越界读取。
     * <p>
     * Provider with the overworld dimension and a Level, so chunks build -64..319 sections and never
     * read out of bounds.
     */
    private static LevelProvider newProvider() {
        LevelProvider provider = mock(LevelProvider.class);
        Level level = mock(Level.class);
        when(level.getMinBlockY()).thenReturn(-64);
        when(level.getMaxBlockY()).thenReturn(319);
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        when(provider.getLevel()).thenReturn(level);
        when(provider.getMinBlockY()).thenReturn(-64);
        when(provider.getMaxBlockY()).thenReturn(319);
        return provider;
    }

    @Test
    void lootTablesFillTheirSlots() {
        NukkitRandom random = new NukkitRandom(9);

        ListTag<CompoundTag> chest = TrialChambersChest.chest(PREFIX + "corridor/straight_1", 27, random);
        assertEquals(27, chest.size());
        assertTrue(hasItem(chest), "corridor chest must contain at least one item");

        ListTag<CompoundTag> entrance = TrialChambersChest.chest(PREFIX + "corridor/entrance_1", 27, random);
        assertEquals(27, entrance.size());
        assertTrue(hasItem(entrance), "entrance chest must contain at least one item");

        assertEquals(27, TrialChambersChest.barrel(PREFIX + "decor/barrel", 27, random).size());
        assertEquals(9, TrialChambersChest.dispenser(PREFIX + "dispensers/chamber", 9, random).size());
        assertEquals(9, TrialChambersChest.dispenser(PREFIX + "corridor/addon/arrow_dispenser", 9, random).size());
        assertFalse(TrialChambersChest.potItem(random).isNull());
        ListTag<StringTag> sherds = TrialChambersChest.potSherds(random);
        assertEquals(4, sherds.size());
        assertEquals("sherds", sherds.getName(), "the pot NBT key comes from the list name");
    }

    private static boolean hasItem(ListTag<CompoundTag> items) {
        for (CompoundTag item : items.getAll()) {
            if (item.getShort("id") != 0 || !item.getString("Name").isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static long nonAirSlots(ListTag<CompoundTag> items) {
        long count = 0;
        for (CompoundTag item : items.getAll()) {
            boolean air = item.getShort("id") == 0
                    && (item.getString("Name").isEmpty() || "minecraft:air".equals(item.getString("Name")));
            if (!air) {
                count++;
            }
        }
        return count;
    }

    /**
     * 记录写入的区块访问器；区块带 provider，拼图清除读取方块时按主世界高度建 section。
     * <p>
     * Block-recording chunk accessor; chunks carry a provider so the jigsaw cleanup reads blocks from
     * overworld-height sections.
     */
    private static final class TestWorld extends SimpleChunkManager {

        private final Map<Long, Integer> writes = new HashMap<>();
        private final BaseFullChunk chunk = LevelDBChunk.getEmptyChunk(0, 0, newProvider());

        private TestWorld() {
            super(1234L);
        }

        @Override
        public boolean setBlockAtLayer(int x, int y, int z, int layer, int id, int data) {
            this.writes.put(key(x, y, z), id);
            return true;
        }

        @Override
        public BaseFullChunk getChunk(int chunkX, int chunkZ) {
            return this.chunk;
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

        private static long key(int x, int y, int z) {
            return ((long) x & 0xffffffL) << 40 | ((long) y & 0xfffL) << 28 | ((long) z & 0xffffffL);
        }
    }

    /**
     * 带 provider 的区块访问器：结构块写入后，容器方块实体任务会被登记到 mock 调度器。
     * <p>
     * Provider-backed chunk accessor: container block-entity tasks are handed to the mock scheduler
     * after the structure blocks are written.
     */
    private static final class ProviderWorld extends SimpleChunkManager {

        private final LevelProvider provider;
        private final boolean generated;
        private final Map<Long, BaseFullChunk> chunks = new HashMap<>();
        private int writes;

        private ProviderWorld(LevelProvider provider) {
            this(provider, false);
        }

        private ProviderWorld(LevelProvider provider, boolean generated) {
            super(12345L);
            this.provider = provider;
            this.generated = generated;
        }

        @Override
        public boolean setBlockAtLayer(int x, int y, int z, int layer, int id, int data) {
            // 写入区块，furnisher 的 getBlockIdAt 校验才能看到已放置的容器方块。
            // Write into the chunk so the furnisher's getBlockIdAt check sees the placed containers.
            this.writes++;
            return super.setBlockAtLayer(x, y, z, layer, id, data);
        }

        @Override
        public BaseFullChunk getChunk(int chunkX, int chunkZ) {
            return this.chunks.computeIfAbsent(((long) chunkX << 32) ^ chunkZ, ignored -> {
                BaseFullChunk chunk = LevelDBChunk.getEmptyChunk(chunkX, chunkZ, this.provider);
                if (this.generated) {
                    chunk.setGenerated();
                }
                return chunk;
            });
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
