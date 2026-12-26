package cn.nukkit.level.generator.populator.nether;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.entity.mob.EntityMagmaCube;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemNamespaceId;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.level.generator.loot.BastionChest;
import cn.nukkit.level.generator.loot.RandomizableContainer;
import cn.nukkit.level.generator.structure.BastionStructure;
import cn.nukkit.level.generator.structure.data.JigsawTemplates;
import cn.nukkit.level.generator.structure.jigsaw.JigsawLayout;
import cn.nukkit.level.generator.structure.jigsaw.JigsawPiece;
import cn.nukkit.level.generator.task.ActorSpawnTask;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.plugin.Plugin;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/**
 * 堡垒遗迹：区域放置、拼装写块、战利品表与后处理任务。
 * <p>
 * Bastion remnants: region placement, assembly writes, loot tables and post-processing tasks.
 */
class BastionTest {

    private static final long SEED = 860615203L;
    private static final int REGION = NetherComplexPlacement.REGION_SIZE_CHUNKS;
    private static final List<String> STARTS = List.of(
            "bastion/units/air_base",
            "bastion/hoglin_stable/air_base",
            "bastion/treasure/big_air_full",
            "bastion/bridge/starting_pieces/entrance_base");

    private final List<Runnable> scheduled = new ArrayList<>();
    private Level level;
    private LevelProvider provider;
    private World world;

    @BeforeAll
    static void initializeServer() {
        MockServer.init();
    }

    @AfterAll
    static void restoreScheduler() {
        when(MockServer.get().getScheduler()).thenReturn(null);
    }

    @BeforeEach
    void setUp() {
        MockServer.init();
        this.level = mock(Level.class);
        when(this.level.getSeed()).thenReturn(SEED);
        when(this.level.getDimensionData()).thenReturn(DimensionEnum.NETHER.getDimensionData());
        this.provider = mock(LevelProvider.class);
        when(this.provider.getLevel()).thenReturn(this.level);

        ServerScheduler scheduler = mock(ServerScheduler.class);
        lenient().when(scheduler.scheduleTask(any(Plugin.class), any(Runnable.class))).thenAnswer(invocation -> {
            this.scheduled.add(invocation.getArgument(1));
            return null;
        });
        lenient().when(scheduler.scheduleDelayedTask(any(Plugin.class), any(Runnable.class), anyInt())).thenAnswer(invocation -> {
            this.scheduled.add(invocation.getArgument(1));
            return null;
        });
        when(MockServer.get().getScheduler()).thenReturn(scheduler);
        this.world = new World(SEED, this.provider);
    }

    @Test
    void bastionTemplatesAreComplete() {
        long count = JigsawTemplates.names().stream().filter(name -> name.startsWith("bastion/")).count();
        assertEquals(167, count);
        for (String start : STARTS) {
            assertTrue(JigsawTemplates.contains(start), start);
            assertFalse(JigsawTemplates.getJigsaws(start).isEmpty(), start);
        }
    }

    @Test
    void everyRegionHasExactlyOneComplexStart() {
        for (int regionX = -2; regionX <= 2; regionX++) {
            for (int regionZ = -2; regionZ <= 2; regionZ++) {
                List<int[]> starts = complexStarts(SEED, regionX, regionZ);
                assertEquals(1, starts.size(), "region " + regionX + "," + regionZ);
                int offsetX = starts.get(0)[0] - regionX * REGION;
                int offsetZ = starts.get(0)[1] - regionZ * REGION;
                assertTrue(offsetX >= 0 && offsetX < REGION - NetherComplexPlacement.EDGE_EXCLUSION_CHUNKS);
                assertTrue(offsetZ >= 0 && offsetZ < REGION - NetherComplexPlacement.EDGE_EXCLUSION_CHUNKS);
            }
        }
    }

    @Test
    void startSelectorSplitsBastionsAndFortresses() {
        boolean bastion = false;
        boolean fortress = false;
        for (int regionX = -8; regionX <= 8; regionX++) {
            int[] start = complexStarts(SEED, regionX, 0).get(0);
            boolean selected = NetherComplexPlacement.shouldGenerateBastion(SEED, start[0], start[1]);
            assertEquals(selected, NetherComplexPlacement.shouldGenerateBastion(SEED, start[0], start[1]));
            bastion |= selected;
            fortress |= !selected;
        }
        assertTrue(bastion, "some starts must be bastions");
        assertTrue(fortress, "some starts must be left to the fortress populator");
    }

    @Test
    void populatorBuildsABastionOnlyOnItsStartChunk() {
        int[] start = bastionStart(SEED, 0);
        populate(start[0], start[1], EnumBiome.HELL.id);

        assertTrue(this.world.writes > 1000, "writes=" + this.world.writes);
        assertTrue(this.world.chunks.size() > 4, "chunks=" + this.world.chunks.size());
        assertTrue(this.world.chests > 0, "chests=" + this.world.chests);
        assertTrue(this.scheduled.stream().anyMatch(task -> task instanceof BlockActorSpawnTask));
        assertTrue(this.scheduled.stream().anyMatch(task -> task instanceof ActorSpawnTask));

        World untouched = new World(SEED, this.provider);
        this.world = untouched;
        populate(start[0] + 1, start[1], EnumBiome.HELL.id);
        assertEquals(0, untouched.writes);
    }

    @Test
    void basaltDeltasAreSkipped() {
        int[] start = bastionStart(SEED, 0);
        populate(start[0], start[1], EnumBiome.BASALT_DELTAS.id);
        assertEquals(0, this.world.writes);
        assertTrue(this.scheduled.isEmpty());
    }

    @Test
    void magmaCubeSpawnersGetTheirEntityId() {
        int[] start = null;
        for (int attempt = 0; attempt < 40 && this.world.spawners == 0; attempt++) {
            start = bastionStart(SEED + attempt, 0);
            this.scheduled.clear();
            this.world = new World(SEED + attempt, this.provider);
            populate(start[0], start[1], EnumBiome.HELL.id);
        }
        assertNotNull(start);
        assertTrue(this.world.spawners > 0, "lava basin must be placed");
        List<CompoundTag> spawnerTasks = new ArrayList<>();
        for (Runnable task : this.scheduled) {
            if (task instanceof BlockActorSpawnTask blockActorTask) {
                spawnerTasks.add(nbtOf(blockActorTask));
            }
        }
        assertTrue(spawnerTasks.stream().anyMatch(nbt -> BlockEntity.MOB_SPAWNER.equals(nbt.getString("id"))
                        && nbt.getInt("EntityId") == EntityMagmaCube.NETWORK_ID),
                "magma cube spawner must be configured");
    }

    @Test
    void lootTablesCoverAllFamilies() {
        Map<String, RandomizableContainer> families = new HashMap<>();
        families.put("bastion/units/center_pieces/center_0", BastionChest.forTemplate("bastion/units/center_pieces/center_0"));
        families.put("bastion/bridge/ramparts/rampart_0", BastionChest.forTemplate("bastion/bridge/ramparts/rampart_0"));
        families.put("bastion/hoglin_stable/walls/wall_base", BastionChest.forTemplate("bastion/hoglin_stable/walls/wall_base"));
        families.put("bastion/treasure/ramparts/mid_wall_main", BastionChest.forTemplate("bastion/treasure/ramparts/mid_wall_main"));
        for (Map.Entry<String, RandomizableContainer> entry : families.entrySet()) {
            assertNotNull(entry.getValue(), entry.getKey());
            ListTag<CompoundTag> items = new ListTag<>();
            entry.getValue().create(items, new NukkitRandom(42));
            assertEquals(27, items.size());
            assertTrue(items.getAll().stream().anyMatch(tag -> tag.getShort("id") != 0), entry.getKey());
        }
        assertNull(BastionChest.forTemplate("bastion/mobs/hoglin"));
        assertNull(BastionChest.forTemplate("bastion/blocks/gold"));

        // 原版只有 bases/centers 是 treasure，ramparts/walls 的箱子都归 bastion_other
        // Vanilla only bases/centers are treasure; ramparts/walls chests are bastion_other
        RandomizableContainer other = BastionChest.forTemplate("bastion/units/center_pieces/center_0");
        assertSame(other, BastionChest.forTemplate("bastion/bridge/ramparts/rampart_0"));
        assertSame(other, BastionChest.forTemplate("bastion/hoglin_stable/walls/wall_base"));
        assertSame(other, BastionChest.forTemplate("bastion/treasure/ramparts/mid_wall_main"));
        assertNotSame(other, BastionChest.forTemplate("bastion/bridge/starting_pieces/entrance"));
        assertNotSame(other, BastionChest.forTemplate("bastion/hoglin_stable/large_stables/inner_3"));
        assertNotSame(other, BastionChest.forTemplate("bastion/treasure/bases/centers/center_0"));
    }

    @Test
    void treasureMatchesBedrockTableAndSoulSpeedGearRolls() {
        RandomizableContainer treasure = BastionChest.forTemplate("bastion/treasure/bases/centers/center_0");
        RandomizableContainer other = BastionChest.forTemplate("bastion/units/center_pieces/center_0");
        boolean plainSpear = false;
        boolean enchantedSpear = false;
        boolean damagedGear = false;
        boolean soulSpeedBook = false;
        boolean soulSpeedBoots = false;
        for (long seed = 0; seed < 128; seed++) {
            for (CompoundTag item : roll(treasure, seed)) {
                String key = itemKey(item);
                if (ItemNamespaceId.DIAMOND_SPEAR.equals(key)) {
                    plainSpear = true;
                    enchantedSpear |= hasEnchantments(item);
                    damagedGear |= item.getShort("Damage") > 0;
                }
                if (Integer.toString(Item.getBlockItemId(BlockID.ANCIENT_DEBRIS) & 0xffff).equals(key)) {
                    // Bedrock 只有 2 个一组的 ancient_debris；旧表的单件权重 10 不属于 BE
                    // Bedrock only has ancient_debris in counts of 2; the old single-item weight 10 is not BE data
                    assertEquals(2, item.getByte("Count") & 0xff, "seed " + seed);
                }
            }
            for (CompoundTag item : roll(other, seed)) {
                if (hasEnchantment(item, Enchantment.ID_SOUL_SPEED)) {
                    soulSpeedBook |= Integer.toString(Item.ENCHANT_BOOK).equals(itemKey(item));
                    soulSpeedBoots |= Integer.toString(Item.GOLDEN_BOOTS).equals(itemKey(item));
                }
            }
        }
        assertTrue(plainSpear, "diamond spear must roll");
        assertTrue(enchantedSpear, "the weight-6 diamond spear must be enchanted");
        assertTrue(damagedGear, "enchanted diamond gear keeps the 0.8-1.0 durability range");
        assertTrue(soulSpeedBook, "bastion_other must roll a soul speed book");
        assertTrue(soulSpeedBoots, "bastion_other must roll soul speed golden boots");
    }

    private static List<CompoundTag> roll(RandomizableContainer container, long seed) {
        ListTag<CompoundTag> items = new ListTag<>();
        container.create(items, new NukkitRandom(seed));
        return items.getAll();
    }

    private static String itemKey(CompoundTag item) {
        String name = item.getString("Name");
        return name.isEmpty() ? Integer.toString(item.getShort("id") & 0xffff) : name;
    }

    private static boolean hasEnchantments(CompoundTag item) {
        if (!item.contains("tag")) {
            return false;
        }
        CompoundTag tag = item.getCompound("tag");
        return tag.contains("ench") && !tag.getList("ench", CompoundTag.class).getAll().isEmpty();
    }

    private static boolean hasEnchantment(CompoundTag item, int enchantmentId) {
        if (!hasEnchantments(item)) {
            return false;
        }
        for (CompoundTag enchantment : item.getCompound("tag").getList("ench", CompoundTag.class).getAll()) {
            if (enchantment.getShort("id") == enchantmentId) {
                return true;
            }
        }
        return false;
    }

    @Test
    void layoutContainsMobMarkersAndChests() {
        int[] start = bastionStart(SEED, 0);
        JigsawLayout layout = BastionStructure.generate(this.world, start[0] << 4, 33, start[1] << 4,
                new NukkitRandom(SEED));
        assertFalse(layout.isEmpty());
        assertTrue(layout.pieces().stream().anyMatch(piece -> piece.templateName().contains("/mobs/")));
        assertTrue(layout.pieces().stream().anyMatch(piece -> hasBlock(piece, "minecraft:chest")));
    }

    private void populate(int chunkX, int chunkZ, int biome) {
        BaseFullChunk center = LevelDBChunk.getEmptyChunk(chunkX, chunkZ, this.provider);
        center.setBiomeId(7, 7, biome);
        new PopulatorBastion().populate(this.world, chunkX, chunkZ, new NukkitRandom(0), center);
    }

    private static boolean hasBlock(JigsawPiece piece, String name) {
        var template = piece.template();
        for (int x = 0; x < template.getSizeX(); x++) {
            for (int y = 0; y < template.getSizeY(); y++) {
                for (int z = 0; z < template.getSizeZ(); z++) {
                    int index = template.getBlockIndex(0, template.index(x, y, z));
                    if (index >= 0 && name.equals(template.getPalette().get(index).getString("name"))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static List<int[]> complexStarts(long seed, int regionX, int regionZ) {
        List<int[]> starts = new ArrayList<>();
        for (int chunkX = regionX * REGION; chunkX < regionX * REGION + REGION; chunkX++) {
            for (int chunkZ = regionZ * REGION; chunkZ < regionZ * REGION + REGION; chunkZ++) {
                if (NetherComplexPlacement.isStart(seed, chunkX, chunkZ)) {
                    starts.add(new int[]{chunkX, chunkZ});
                }
            }
        }
        return starts;
    }

    private static int[] bastionStart(long seed, int firstRegion) {
        for (int offset = 0; offset < 64; offset++) {
            int[] start = complexStarts(seed, firstRegion + offset, 0).get(0);
            if (NetherComplexPlacement.shouldGenerateBastion(seed, start[0], start[1])) {
                return start;
            }
        }
        fail("no bastion start found");
        return null;
    }

    private static CompoundTag nbtOf(BlockActorSpawnTask task) {
        return task.getNbt();
    }

    /**
     * 记录写入方块的区块访问器；区块带 provider，供后处理解析 Level。
     * <p>
     * Chunk accessor that counts written blocks; chunks carry a provider so post-processing can
     * resolve the Level.
     */
    private static final class World extends SimpleChunkManager {

        private final Map<Long, BaseFullChunk> chunks = new HashMap<>();
        private final LevelProvider provider;
        private int writes;
        private int chests;
        private int spawners;

        private World(long seed, LevelProvider provider) {
            super(seed);
            this.provider = provider;
        }

        @Override
        public BaseFullChunk getChunk(int chunkX, int chunkZ) {
            return this.chunks.computeIfAbsent(key(chunkX, chunkZ),
                    ignored -> LevelDBChunk.getEmptyChunk(chunkX, chunkZ, this.provider));
        }

        @Override
        public void setChunk(int chunkX, int chunkZ, BaseFullChunk chunk) {
            this.chunks.put(key(chunkX, chunkZ), chunk);
        }

        @Override
        public boolean setBlockAtLayer(int x, int y, int z, int layer, int id, int data) {
            if (!super.setBlockAtLayer(x, y, z, layer, id, data)) {
                return false;
            }
            this.writes++;
            if (id == BlockID.CHEST) {
                this.chests++;
            } else if (id == BlockID.MONSTER_SPAWNER) {
                this.spawners++;
            }
            return true;
        }

        @Override
        public int getMinBlockY() {
            return 0;
        }

        @Override
        public int getMaxBlockY() {
            return 127;
        }

        private static long key(int chunkX, int chunkZ) {
            return ((long) chunkX << 32) | (chunkZ & 0xffffffffL);
        }
    }
}
