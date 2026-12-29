package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.inventory.InventoryType;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemNamespaceId;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.level.generator.loot.AbandonedCampChest;
import cn.nukkit.level.generator.loot.RandomizableContainer;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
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
 * 废弃营地：候选分布、群系闸门、帐篷/营地搭建、跨区块写入与三张战利品表。
 * <p>
 * Abandoned camp: candidate spread, biome gate, tent/campsite build, cross-chunk writes and the
 * three loot tables.
 */
class AbandonedCampTest {

    private static final long SEED = 20261212L;
    private static final int BASE_Y = 64;
    private static final int MIN_WRITE_Y = BASE_Y - PopulatorAbandonedCamp.MAX_HEIGHT_VARIATION;
    private static final int MAX_WRITE_Y = BASE_Y + 7;

    private LevelProvider provider;
    private Level level;
    private ServerScheduler scheduler;
    private final List<Runnable> scheduled = new ArrayList<>();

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
        this.scheduled.clear();

        final Level level = mock(Level.class);
        this.level = level;
        when(level.getMinBlockY()).thenReturn(-64);
        when(level.getMaxBlockY()).thenReturn(319);
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());

        this.provider = mock(LevelProvider.class);
        when(this.provider.getLevel()).thenReturn(level);
        when(this.provider.getMinBlockY()).thenReturn(-64);
        when(this.provider.getMaxBlockY()).thenReturn(319);

        this.scheduler = mock(ServerScheduler.class);
        when(MockServer.get().getScheduler()).thenReturn(this.scheduler);
        lenient().doAnswer(invocation -> {
            this.scheduled.add(invocation.getArgument(1));
            return null;
        }).when(this.scheduler).scheduleTask(eq(InternalPlugin.INSTANCE), any(Runnable.class));
    }

    @Test
    void everyRegionHasExactlyOneCandidateInsideTheMargin() {
        final int range = PopulatorAbandonedCamp.SPACING - PopulatorAbandonedCamp.SEPARATION;
        for (int regionX = -1; regionX <= 1; regionX++) {
            for (int regionZ = -1; regionZ <= 1; regionZ++) {
                int candidates = 0;
                for (int dx = 0; dx < PopulatorAbandonedCamp.SPACING; dx++) {
                    for (int dz = 0; dz < PopulatorAbandonedCamp.SPACING; dz++) {
                        final int chunkX = regionX * PopulatorAbandonedCamp.SPACING + dx;
                        final int chunkZ = regionZ * PopulatorAbandonedCamp.SPACING + dz;
                        if (!PopulatorAbandonedCamp.isCandidateChunk(SEED, chunkX, chunkZ)) {
                            continue;
                        }
                        candidates++;
                        assertTrue(dx < range && dz < range, "offset must stay inside spacing - separation");
                    }
                }
                assertEquals(1, candidates, "region " + regionX + "," + regionZ);
            }
        }
    }

    @Test
    void nonForestBiomeWritesNothing() {
        final int[] candidate = firstCandidate(SEED);
        final Run run = run(new TestWorld(provider, SEED, EnumBiome.OCEAN.id), candidate[0], candidate[1]);
        assertTrue(run.writes.isEmpty(), "an ocean candidate must not be built");
        var custom = new TestWorld(provider, SEED, 256 + EnumBiome.FOREST.id);
        assertTrue(run(custom, candidate[0], candidate[1]).writes.isEmpty(), "a plugin ID must not alias forest");
    }

    @Test
    void nonCandidateChunkWritesNothing() {
        final int[] candidate = firstCandidate(SEED);
        int chunkX = 0;
        int chunkZ = 0;
        while (PopulatorAbandonedCamp.isCandidateChunk(SEED, chunkX, chunkZ)
                || (chunkX == candidate[0] && chunkZ == candidate[1])) {
            if (++chunkX >= PopulatorAbandonedCamp.SPACING) {
                chunkX = 0;
                chunkZ++;
            }
        }

        final Run run = run(new TestWorld(provider, SEED, EnumBiome.FOREST.id), chunkX, chunkZ);
        assertTrue(run.writes.isEmpty(), "a non-candidate chunk must not be modified");
    }

    /**
     * 原始触发路径：营地必然跨区块，邻块只 generated 时不得搭建或清空，也不得提前调度方块实体；
     * 邻块 population 完成后才 build，并请求覆盖区块补光。
     * <p>
     * The original trigger path: a camp always crosses a chunk border; a generated-only neighbour must
     * not be built into or cleared, and block entities must not be scheduled early. The build runs after
     * the neighbour is populated and requests the covered chunks' relight.
     */
    @Test
    void waitsForTheFootprintPopulationBeforeBuildingAndSpawningBlockEntities() {
        final int[] candidate = firstCandidate(SEED);
        final TestWorld world = new TestWorld(this.provider, SEED, EnumBiome.FOREST.id);
        when(this.level.getProvider()).thenReturn(this.provider);
        doCallRealMethod().when(this.level).runGenerationCallbacks(any(Runnable.class));
        when(this.level.getGenerator()).thenReturn(mock(cn.nukkit.level.generator.Generator.class));
        when(this.level.getSeed()).thenReturn(SEED);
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

        final List<Runnable> populationRetries = new ArrayList<>();
        doAnswer(invocation -> {
            populationRetries.add(invocation.getArgument(1));
            return null;
        }).when(this.scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), any(Runnable.class), eq(5));
        final List<Runnable> relights = new ArrayList<>();
        doAnswer(invocation -> {
            relights.add(invocation.getArgument(1));
            return null;
        }).when(this.scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), any(Runnable.class), eq(20));

        final BaseFullChunk center = world.getChunk(candidate[0], candidate[1]);
        new PopulatorAbandonedCamp().populate(world, candidate[0], candidate[1], new NukkitRandom(SEED), center);

        assertEquals(0, world.countInChunks(BlockID.WOOL), "a generated-only neighbour must not receive the camp");
        assertTrue(this.scheduled.isEmpty(), "block entities may only be scheduled after the gated build");
        assertEquals(1, populationRetries.size(), "the gate must wait for the footprint's population");

        for (final BaseFullChunk footprintChunk : world.chunks.values()) {
            footprintChunk.setPopulated();
        }
        // 等待期间区块被卸载并重载：捕获的 population 区块失去 provider，写入访问器解析到新对象
        // The chunk unloads and reloads while the gate waits: the captured population chunk loses its
        // provider while the write accessor resolves the reloaded object
        final BaseFullChunk reloaded = world.createChunk(candidate[0], candidate[1]);
        reloaded.setPopulated();
        world.setChunk(candidate[0], candidate[1], reloaded);
        center.setProvider(null);
        populationRetries.get(0).run();

        assertTrue(world.countInChunks(BlockID.WOOL) > 0, "the deferred build must place the camp");
        assertEquals(4, this.scheduled.size(), "two chests, one barrel and one campfire after the write");
        assertEquals(1, relights.size(), "the deferred write must schedule the footprint relight");
        relights.get(0).run();

        for (final BaseFullChunk footprintChunk : world.chunks.values()) {
            verify(this.level).tryScheduleStructureRelight(
                    eq(footprintChunk.getX()), eq(footprintChunk.getZ()), same(footprintChunk), any());
        }
    }

    @Test
    void buildsTentCampsiteCampfireAndLoot() {
        final Run run = firstRun(EnumBiome.FOREST.id, false);
        assertNotNull(run, "no candidate chunk produced a camp");

        assertTrue(run.has(BlockID.WOOL), "tent walls");
        assertTrue(run.has(BlockID.WHITE_WOOL_STAIRS), "tent roof");
        assertTrue(run.has(BlockID.STRAW_BED), "straw bed");
        assertTrue(run.has(BlockID.CAMPFIRE_BLOCK), "campfire");
        assertTrue(run.count(BlockID.CHEST) >= 2, "tent and campsite chests");
        assertTrue(run.has(BlockID.BARREL), "barrel");
        assertTrue(run.has(BlockID.LOG), "log seats and woodpile");
        assertTrue(run.has(BlockID.GRASS_PATH), "campsite paving");
        assertTrue(run.has(BlockID.LANTERN), "tent lantern");
        assertTrue(run.has(BlockID.LEAVES) || run.has(BlockID.LEAVES2), "camp tree");
        assertFalse(run.has(BlockID.JIGSAW), "no jigsaw placeholders");
        assertFalse(run.has(BlockID.STRUCTURE_VOID), "no structure void");

        assertTrue(run.writes.stream().allMatch(block -> block[1] >= MIN_WRITE_Y && block[1] <= MAX_WRITE_Y),
                "camp must stay within the expected height band");
        assertTrue(run.crossesChunkBorder(), "an 18 block wide camp must reach the neighbour chunk");
        assertTrue(run.isWithinTwoByTwo(), "the camp must stay inside a 2x2 chunk footprint");
    }

    @Test
    void schedulesFourBlockEntities() {
        final Run run = firstRun(EnumBiome.FOREST.id, false);
        assertNotNull(run, "no candidate chunk produced a camp");

        assertEquals(4, this.scheduled.size(), "two chests, one barrel and one campfire");
        for (final Runnable task : this.scheduled) {
            assertInstanceOf(BlockActorSpawnTask.class, task);
        }
    }

    @Test
    void sameSeedAndChunkProduceSameWrites() {
        final Run first = firstRun(EnumBiome.FOREST.id, false);
        assertNotNull(first, "no candidate chunk produced a camp");
        final Run second = run(new TestWorld(provider, first.seed, EnumBiome.FOREST.id), first.chunkX, first.chunkZ);

        assertEquals(first.signature(), second.signature());
    }

    @Test
    void newBiomesBuildCampWithMatchingTreeSpecies() {
        Run cherry = firstRun(EnumBiome.CHERRY_GROVE.id, false);
        assertNotNull(cherry, "cherry grove candidate must build a camp");
        assertTrue(cherry.has(BlockID.CHERRY_LOG), "cherry grove tree trunk");
        assertTrue(cherry.has(BlockID.CHERRY_LEAVES), "cherry grove tree leaves");

        Run pale = firstRun(EnumBiome.PALE_GARDEN.id, false);
        assertNotNull(pale, "pale garden candidate must build a camp");
        assertTrue(pale.has(BlockID.PALE_OAK_LOG), "pale garden tree trunk");
        assertTrue(pale.has(BlockID.PALE_OAK_LEAVES), "pale garden tree leaves");

        Run dappled = firstRun(EnumBiome.DAPPLED_FOREST.id, false);
        assertNotNull(dappled, "dappled forest candidate must build a camp");
        assertTrue(dappled.has(BlockID.POPLAR_LOG), "dappled forest tree trunk");
        assertTrue(dappled.has(BlockID.ORANGE_POPLAR_LEAVES), "dappled forest tree leaves");
    }

    /**
     * 树冠边缘的树叶下方常是空气；采样地表时必须穿过空气落到地面，随后由 clearArea 清空树冠。
     * <p>
     * Canopy edges often have air under the leaves; surface sampling must descend through air to the
     * ground, and clearArea must then clear the canopy.
     */
    @Test
    void canopyWithAirGapsStillFindsTheGroundAndIsCleared() {
        for (EnumBiome biome : List.of(EnumBiome.CHERRY_GROVE, EnumBiome.PALE_GARDEN, EnumBiome.DAPPLED_FOREST)) {
            Run run = firstRun(biome.id, true);
            assertNotNull(run, biome + " candidate with canopy terrain must still build a camp");
            assertFalse(run.canopyPositions.isEmpty(), "test terrain must place canopy blocks");
            assertTrue(run.writes.stream().allMatch(block -> block[1] >= MIN_WRITE_Y && block[1] <= MAX_WRITE_Y),
                    "canopy must not shift the sampled camp height band");
            for (int[] canopy : run.canopyPositions) {
                assertTrue(run.writes.stream().anyMatch(block -> block[0] == canopy[0] && block[1] == canopy[1]
                                && block[2] == canopy[2] && block[3] == 0 && block[4] == BlockID.AIR),
                        "canopy at " + Arrays.toString(canopy) + " must be cleared for " + biome);
            }
        }
    }

    @Test
    void vegetationWhitelistCoversNewTreeBlocks() {
        int[] newVegetation = {
                BlockID.MANGROVE_LOG, BlockID.MANGROVE_LEAVES, BlockID.MANGROVE_PROPAGULE,
                BlockID.CHERRY_LOG, BlockID.CHERRY_LEAVES, BlockID.CHERRY_SAPLING,
                BlockID.PALE_OAK_LOG, BlockID.PALE_OAK_LEAVES, BlockID.PALE_OAK_SAPLING,
                BlockID.POPLAR_LOG, BlockID.ORANGE_POPLAR_LEAVES, BlockID.RED_POPLAR_LEAVES,
                BlockID.YELLOW_POPLAR_LEAVES, BlockID.POPLAR_SAPLING
        };
        for (int id : newVegetation) {
            assertTrue(PopulatorAbandonedCamp.isVegetation(id), "vegetation id " + id);
        }
        assertFalse(PopulatorAbandonedCamp.isVegetation(BlockID.AIR));
        assertFalse(PopulatorAbandonedCamp.isVegetation(BlockID.STONE));
        assertFalse(PopulatorAbandonedCamp.isVegetation(BlockID.GRASS_BLOCK));
    }

    @Test
    void lootTablesFillEverySlotWithKnownItems() {
        final Set<String> common = Set.of(
                Integer.toString(BlockID.AIR), Integer.toString(Item.ARROW), Integer.toString(Item.EMPTY_MAP),
                Integer.toString(Item.BONE), Integer.toString(BlockID.COBWEB), Integer.toString(Item.COMPASS),
                Integer.toString(Item.GUNPOWDER), Integer.toString(Item.FISHING_ROD),
                Integer.toString(Item.FLINT_AND_STEEL), Integer.toString(Item.GLASS_BOTTLE),
                Integer.toString(Item.LEAD), Integer.toString(Item.LEATHER), Integer.toString(Item.RABBIT_HIDE),
                Integer.toString(Item.SADDLE), Integer.toString(Item.BOW), Integer.toString(Item.BUCKET),
                Integer.toString(Item.SPYGLASS), Integer.toString(Item.SHEARS),
                blockItemKey(BlockID.WHITE_CANDLE), ItemNamespaceId.BUNDLE,
                ItemNamespaceId.COPPER_AXE, ItemNamespaceId.COPPER_BOOTS, ItemNamespaceId.COPPER_CHESTPLATE,
                ItemNamespaceId.COPPER_LEGGINGS, ItemNamespaceId.COPPER_SPEAR, ItemNamespaceId.COPPER_SWORD);
        final Set<String> secret = Set.of(
                Integer.toString(BlockID.AIR), Integer.toString(Item.DIAMOND),
                Integer.toString(Item.IRON_AXE), Integer.toString(Item.IRON_BOOTS),
                Integer.toString(Item.IRON_LEGGINGS), Integer.toString(Item.EMPTY_MAP),
                Integer.toString(Item.GOLD_INGOT), Integer.toString(Item.IRON_INGOT),
                Integer.toString(Item.POTION), ItemNamespaceId.IRON_SPEAR, ItemNamespaceId.COPPER_INGOT);
        final Set<String> barrel = Set.of(
                Integer.toString(BlockID.AIR), Integer.toString(Item.ARROW), Integer.toString(Item.BONE),
                Integer.toString(Item.BOWL), Integer.toString(Item.BREAD), Integer.toString(Item.COAL),
                Integer.toString(BlockID.COBWEB), Integer.toString(Item.GLASS_BOTTLE),
                Integer.toString(Item.LEATHER), Integer.toString(Item.RABBIT_HIDE),
                Integer.toString(Item.STRING), Integer.toString(Item.WHEAT),
                blockItemKey(BlockID.WHITE_CANDLE), Integer.toString(Item.WOODEN_AXE),
                Integer.toString(Item.FISHING_ROD), ItemNamespaceId.BUNDLE,
                ItemNamespaceId.WHITE_CUSHION, blockItemKey(BlockID.STRAW_BED));

        assertLoot(AbandonedCampChest.common(), common, "common chest");
        assertLoot(AbandonedCampChest.secret(), secret, "secret chest");
        assertLoot(AbandonedCampChest.barrel(), barrel, "barrel");
    }

    /**
     * 营地表与原版 26.4 一致：common 用火药而不是烟花，secret 的铜/金/铁数量正确，
     * barrel 主池 4-8 次并另有一次工具池，包含白坐垫与稻草床。
     * <p>
     * Camp tables match vanilla 26.4: the common chest rolls gunpowder (not fireworks), the secret
     * chest's copper/gold/iron counts are correct, and the barrel rolls its 4-8 main pool plus one
     * separate tool roll, including the white cushion and straw bed.
     */
    @Test
    void lootTablesMatchVanillaAbandonedCampTables() {
        Set<String> common = new HashSet<>();
        Set<String> secret = new HashSet<>();
        Set<String> barrel = new HashSet<>();
        Map<String, Integer> maxCounts = new HashMap<>();
        for (long seed = 0; seed < 64; seed++) {
            collect(AbandonedCampChest.common(), seed, common, null);
            collect(AbandonedCampChest.secret(), seed, secret, maxCounts);
            collect(AbandonedCampChest.barrel(), seed, barrel, null);
        }
        assertTrue(common.contains(ItemNamespaceId.BUNDLE), "common chest must roll a bundle");
        assertTrue(common.contains(blockItemKey(BlockID.WHITE_CANDLE)), "common chest must roll a candle");
        assertTrue(common.contains(Integer.toString(Item.GUNPOWDER)), "common chest must roll gunpowder");
        assertFalse(common.contains(Integer.toString(Item.FIREWORKS)),
                "vanilla common chest uses gunpowder, not firework rockets");
        assertTrue(secret.contains(ItemNamespaceId.IRON_SPEAR), "secret chest must roll an iron spear");
        assertTrue(secret.contains(ItemNamespaceId.COPPER_INGOT), "secret chest must roll copper");
        assertTrue(maxCounts.getOrDefault(ItemNamespaceId.COPPER_INGOT, 0) >= 2,
                "secret chest copper count range is 1-2");
        assertTrue(barrel.contains(ItemNamespaceId.BUNDLE), "barrel tool pool must roll a bundle");
        assertTrue(barrel.contains(blockItemKey(BlockID.WHITE_CANDLE)), "barrel must roll a candle");
        assertTrue(barrel.contains(Integer.toString(Item.FISHING_ROD)), "barrel tool pool must roll a fishing rod");
        assertTrue(barrel.contains(Integer.toString(Item.WOODEN_AXE)), "barrel tool pool must roll a wooden axe");
        assertFalse(barrel.contains(Integer.toString(Item.BUCKET)), "barrel must not roll a bucket");
        assertTrue(barrel.contains(ItemNamespaceId.WHITE_CUSHION), "vanilla barrel rolls a white cushion");
        assertTrue(barrel.contains(blockItemKey(BlockID.STRAW_BED)), "vanilla barrel rolls a straw bed");
    }

    private static void collect(RandomizableContainer table, long seed, Set<String> keys,
                                Map<String, Integer> maxCounts) {
        final ListTag<CompoundTag> items = new ListTag<>("Items");
        table.create(items, new NukkitRandom(seed));
        for (CompoundTag item : items.getAll()) {
            String key = itemKey(item);
            keys.add(key);
            if (maxCounts != null) {
                maxCounts.merge(key, item.getByte("Count") & 0xff, Math::max);
            }
        }
    }

    private static String itemKey(CompoundTag item) {
        String name = item.getString("Name");
        return name.isEmpty() ? Integer.toString(item.getShort("id") & 0xffff) : name;
    }

    /**
     * 高方块 ID 经 {@link Item#getBlockItemId(int)} 变成负的旧版物品别名，NBT 中按 16 位写出。
     * <p>
     * High block ids become negative legacy item aliases via {@link Item#getBlockItemId(int)} and
     * are written as 16-bit values in NBT.
     */
    private static String blockItemKey(int blockId) {
        return Integer.toString(Item.getBlockItemId(blockId) & 0xffff);
    }

    private static void assertLoot(RandomizableContainer table, Set<String> known, String name) {
        boolean nonEmpty = false;
        for (long seed = 0; seed < 10; seed++) {
            final ListTag<CompoundTag> items = new ListTag<>("Items");
            table.create(items, new NukkitRandom(seed));
            assertEquals(InventoryType.CHEST.getDefaultSize(), items.size(), name + " fills every slot");
            for (int slot = 0; slot < items.size(); slot++) {
                final String key = itemKey(items.get(slot));
                assertTrue(known.contains(key), name + " rolled unknown item " + key);
                nonEmpty |= !Integer.toString(BlockID.AIR).equals(key);
            }
        }
        assertTrue(nonEmpty, name + " must roll at least one item");
    }

    private Run firstRun(int biome, boolean canopy) {
        for (long seed = SEED; seed < SEED + 64; seed++) {
            final int[] candidate = firstCandidate(seed);
            TestWorld world = new TestWorld(provider, seed, biome);
            if (canopy) world.placeCanopy(world.getChunk(candidate[0], candidate[1]));
            Run run = run(world, candidate[0], candidate[1]);
            if (!run.writes.isEmpty()) return run;
        }
        return null;
    }

    private Run run(TestWorld world, int chunkX, int chunkZ) {
        BaseFullChunk chunk = world.getChunk(chunkX, chunkZ);
        new PopulatorAbandonedCamp().populate(world, chunkX, chunkZ, new NukkitRandom(world.getSeed()), chunk);
        return new Run(world, chunk);
    }

    private static int[] firstCandidate(long seed) {
        for (int dx = 0; dx < PopulatorAbandonedCamp.SPACING; dx++) {
            for (int dz = 0; dz < PopulatorAbandonedCamp.SPACING; dz++) {
                if (PopulatorAbandonedCamp.isCandidateChunk(seed, dx, dz)) {
                    return new int[]{dx, dz};
                }
            }
        }
        throw new AssertionError("region 0,0 has no candidate chunk for seed " + seed);
    }

    /**
     * 记录 populator 写入的区块访问器；区块按需创建并铺好平地草原。
     * <p>
     * Chunk accessor recording every write; chunks are created on demand with flat grass terrain.
     */
    private static final class TestWorld extends SimpleChunkManager {

        private final LevelProvider provider;
        private final int biome;
        private final Map<Long, BaseFullChunk> chunks = new HashMap<>();
        private final List<int[]> writes = new ArrayList<>();
        private final List<int[]> canopyPositions = new ArrayList<>();

        private TestWorld(LevelProvider provider, long seed, int biome) {
            super(seed);
            this.provider = provider;
            this.biome = biome;
        }

        @Override
        public BaseFullChunk getChunk(int chunkX, int chunkZ) {
            return this.chunks.computeIfAbsent(Level.chunkHash(chunkX, chunkZ), key -> createChunk(chunkX, chunkZ));
        }

        private BaseFullChunk createChunk(int chunkX, int chunkZ) {
            final LevelDBChunk chunk = LevelDBChunk.getEmptyChunk(chunkX, chunkZ, this.provider);
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    chunk.setBlock(x, BASE_Y - 1, z, BlockID.STONE);
                    chunk.setBlock(x, BASE_Y, z, BlockID.GRASS_BLOCK);
                }
            }
            chunk.setBiomeId(7, 7, this.biome);
            chunk.setGenerated();
            return chunk;
        }

        private record TreeBlocks(int log, int leaves, int sapling) {}

        private void placeCanopy(BaseFullChunk chunk) {
            placeTree(chunk, new BlockVector3(8, BASE_Y, 8),
                    new TreeBlocks(BlockID.CHERRY_LOG, BlockID.CHERRY_LEAVES, BlockID.CHERRY_SAPLING));
            placeTree(chunk, new BlockVector3(7, BASE_Y, 9),
                    new TreeBlocks(BlockID.PALE_OAK_LOG, BlockID.PALE_OAK_LEAVES, BlockID.PALE_OAK_SAPLING));
            placeTree(chunk, new BlockVector3(9, BASE_Y, 7),
                    new TreeBlocks(BlockID.POPLAR_LOG, BlockID.ORANGE_POPLAR_LEAVES, BlockID.POPLAR_SAPLING));
        }

        private void placeTree(BaseFullChunk chunk, BlockVector3 base, TreeBlocks tree) {
            for (int y = 1; y <= 5; y++) {
                placeCanopyBlock(chunk, base.up(y), tree.log);
            }
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    placeCanopyBlock(chunk, base.add(dx, 6, dz), tree.leaves);
                }
            }
            placeCanopyBlock(chunk, base.add(-1, 5, 0), tree.leaves);
            placeCanopyBlock(chunk, base.add(1, 5, 0), tree.leaves);
            placeCanopyBlock(chunk, base.add(0, 1, 1), tree.sapling);
        }

        private void placeCanopyBlock(BaseFullChunk chunk, BlockVector3 pos, int id) {
            if (chunk.getBlockId(pos.x, pos.y, pos.z) != BlockID.AIR) return;
            chunk.setBlock(pos.x, pos.y, pos.z, id);
            this.canopyPositions.add(new int[]{(chunk.getX() << 4) + pos.x, pos.y, (chunk.getZ() << 4) + pos.z, id});
        }

        @Override
        public boolean setBlockAtLayer(int x, int y, int z, int layer, int id, int data) {
            this.writes.add(new int[]{x, y, z, layer, id, data});
            return super.setBlockAtLayer(x, y, z, layer, id, data);
        }

        private int countInChunks(int blockId) {
            int count = 0;
            for (final BaseFullChunk chunk : this.chunks.values()) {
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        for (int y = -64; y <= 319; y++) {
                            if (chunk.getBlockId(x, y, z) == blockId) {
                                count++;
                            }
                        }
                    }
                }
            }
            return count;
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

    private static final class Run {

        private final long seed;
        private final int chunkX;
        private final int chunkZ;
        private final List<int[]> writes;
        private final List<int[]> canopyPositions;

        private Run(TestWorld world, BaseFullChunk chunk) {
            this.seed = world.getSeed();
            this.chunkX = chunk.getX();
            this.chunkZ = chunk.getZ();
            this.writes = world.writes;
            this.canopyPositions = world.canopyPositions;
        }

        private boolean has(int id) {
            return this.writes.stream().anyMatch(block -> block[3] == 0 && block[4] == id);
        }

        private int count(int id) {
            return (int) this.writes.stream().filter(block -> block[3] == 0 && block[4] == id).count();
        }

        private boolean crossesChunkBorder() {
            return this.writes.stream().anyMatch(block -> block[0] >> 4 != this.chunkX || block[2] >> 4 != this.chunkZ);
        }

        private boolean isWithinTwoByTwo() {
            return this.writes.stream().allMatch(block -> Math.abs((block[0] >> 4) - this.chunkX) <= 1
                    && Math.abs((block[2] >> 4) - this.chunkZ) <= 1);
        }

        private List<String> signature() {
            final List<String> result = new ArrayList<>(this.writes.size());
            for (final int[] block : this.writes) {
                result.add(block[0] + "," + block[1] + "," + block[2] + ","
                        + block[3] + "," + block[4] + "," + block[5]);
            }
            return result;
        }
    }
}
