package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemNamespaceId;
import cn.nukkit.item.ItemPotion;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.generator.PopChunkManager;
import cn.nukkit.level.generator.loot.BuriedTreasureChest;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.ServerScheduler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 埋藏的宝藏：候选区块分布、海滩群系闸门、箱子埋设与封口，以及战利品表。
 * <p>
 * Buried treasure: candidate spread, beach biome gate, chest burial and pocket sealing, plus the loot table.
 */
class BuriedTreasureTest {
    private static final long SEED = 123456789L;

    private final List<Runnable> scheduled = new ArrayList<>();
    private LevelProvider provider;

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

        this.provider = mock(LevelProvider.class);
        Level level = mock(Level.class);
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        when(level.getMinBlockY()).thenReturn(-64);
        when(level.getMaxBlockY()).thenReturn(319);
        when(this.provider.getLevel()).thenReturn(level);
        when(this.provider.getMinBlockY()).thenReturn(-64);
        when(this.provider.getMaxBlockY()).thenReturn(319);

        ServerScheduler scheduler = mock(ServerScheduler.class);
        when(MockServer.get().getScheduler()).thenReturn(scheduler);
        lenient().doAnswer(invocation -> {
            this.scheduled.add(invocation.getArgument(1));
            return null;
        }).when(scheduler).scheduleTask(eq(InternalPlugin.INSTANCE), any(Runnable.class));
    }

    @Test
    void candidateChunkIsUniquePerRegionAndStaysInsideMargin() {
        assertEquals(-1, PopulatorBuriedTreasure.regionCoordinate(-1));
        assertEquals(-1, PopulatorBuriedTreasure.regionCoordinate(-4));
        assertEquals(-2, PopulatorBuriedTreasure.regionCoordinate(-5));

        final int range = PopulatorBuriedTreasure.SPACING - PopulatorBuriedTreasure.SEPARATION;
        for (int regionX = -2; regionX <= 2; regionX++) {
            for (int regionZ = -2; regionZ <= 2; regionZ++) {
                int candidates = 0;
                for (int dx = 0; dx < PopulatorBuriedTreasure.SPACING; dx++) {
                    for (int dz = 0; dz < PopulatorBuriedTreasure.SPACING; dz++) {
                        final int chunkX = regionX * PopulatorBuriedTreasure.SPACING + dx;
                        final int chunkZ = regionZ * PopulatorBuriedTreasure.SPACING + dz;
                        if (!PopulatorBuriedTreasure.isCandidateChunk(SEED, chunkX, chunkZ)) {
                            continue;
                        }
                        candidates++;
                        assertTrue(dx < range && dz < range, "triangular offset must stay within spacing - separation");
                    }
                }
                assertEquals(1, candidates, "region " + regionX + "," + regionZ);
            }
        }
    }

    @Test
    void buriesChestAboveBaseRockAndSealsOpenNeighbours() {
        final int[] candidate = firstCandidate(0, 0);
        final BaseFullChunk chunk = chunk(candidate[0], candidate[1], EnumBiome.BEACH.id);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                chunk.setBlock(x, 50, z, BlockID.STONE);
                chunk.setBlock(x, 51, z, BlockID.SANDSTONE);
                chunk.setBlock(x, 52, z, BlockID.SAND);
                chunk.setBlock(x, 53, z, BlockID.SAND);
            }
        }
        chunk.setBlock(9, 53, 9, BlockID.STILL_WATER);
        chunk.setBlock(10, 52, 9, BlockID.STILL_WATER);
        chunk.setBlock(10, 51, 9, BlockID.STILL_WATER);

        run(candidate[0], candidate[1], chunk);

        assertEquals(BlockID.CHEST, chunk.getBlockId(9, 52, 9));
        assertEquals(2, chunk.getBlockData(9, 52, 9), "chest faces north like the vanilla default state");
        assertEquals(BlockID.SAND, chunk.getBlockId(9, 53, 9), "cell above the chest is capped with sand");
        assertEquals(BlockID.SANDSTONE, chunk.getBlockId(10, 52, 9), "open side pocket gets the base rock, not water");
        assertEquals(1, this.scheduled.size());
        assertInstanceOf(BlockActorSpawnTask.class, this.scheduled.get(0));
    }

    @Test
    void sealsOpenNeighboursWithTheBlockThatWasAtTheChestPosition() {
        final int[] candidate = firstCandidate(0, 0);
        final BaseFullChunk chunk = chunk(candidate[0], candidate[1], EnumBiome.BEACH.id);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                chunk.setBlock(x, 50, z, BlockID.STONE);
                chunk.setBlock(x, 51, z, BlockID.SANDSTONE);
                chunk.setBlock(x, 52, z, BlockID.GRAVEL);
            }
        }

        chunk.setBlock(10, 52, 9, BlockID.AIR);

        run(candidate[0], candidate[1], chunk);

        assertEquals(BlockID.CHEST, chunk.getBlockId(9, 52, 9));
        assertEquals(BlockID.GRAVEL, chunk.getBlockId(9, 53, 9),
            "open cells reuse the soft block that was at the chest position");
        assertEquals(BlockID.GRAVEL, chunk.getBlockId(10, 52, 9));
    }

    @Test
    void sealsOpenNeighboursWithSandWhenTheChestCellWasAir() {
        final int[] candidate = firstCandidate(0, 0);
        final BaseFullChunk chunk = chunk(candidate[0], candidate[1], EnumBiome.BEACH.id);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                chunk.setBlock(x, 50, z, BlockID.STONE);
                chunk.setBlock(x, 51, z, BlockID.SANDSTONE);
            }
        }

        run(candidate[0], candidate[1], chunk);

        assertEquals(BlockID.CHEST, chunk.getBlockId(9, 52, 9));
        assertEquals(BlockID.SAND, chunk.getBlockId(9, 53, 9),
            "air at the chest position falls back to sand");
        assertEquals(BlockID.SAND, chunk.getBlockId(10, 52, 9));
    }

    @Test
    void skipsColumnWithoutBaseRock() {
        final int[] candidate = firstCandidate(0, 0);
        final BaseFullChunk chunk = chunk(candidate[0], candidate[1], EnumBiome.BEACH.id);
        for (int y = 40; y <= 52; y++) {
            chunk.setBlock(9, y, 9, BlockID.SAND);
        }

        run(candidate[0], candidate[1], chunk);

        assertEquals(BlockID.SAND, chunk.getBlockId(9, 52, 9));
        assertTrue(this.scheduled.isEmpty(), "no chest means no block entity spawn");
    }

    @Test
    void shoreChecksUseSurfaceBiomeWithoutTruncatingPluginIds() {
        final int[] candidate = firstCandidate(0, 0);
        var custom = chunk(candidate[0], candidate[1], 256 + EnumBiome.BEACH.id);
        custom.setBlock(9, 90, 9, BlockID.STONE);
        run(candidate[0], candidate[1], custom);
        assertTrue(this.scheduled.isEmpty());

        var shore = chunk(candidate[0], candidate[1], EnumBiome.STONE_BEACH.id);
        shore.setBiomeId(8, 63, 8, EnumBiome.LUSH_CAVES.id);
        shore.setBlock(9, 90, 9, BlockID.STONE);
        run(candidate[0], candidate[1], shore);
        assertEquals(BlockID.CHEST, shore.getBlockId(9, 91, 9));
        assertEquals(1, this.scheduled.size());
    }

    @Test
    void skipsChunksOutsideBeachBiomes() {
        final int[] candidate = firstCandidate(0, 0);
        final BaseFullChunk chunk = chunk(candidate[0], candidate[1], EnumBiome.OCEAN.id);
        chunk.setBlock(9, 50, 9, BlockID.STONE);
        chunk.setBlock(9, 51, 9, BlockID.SANDSTONE);
        chunk.setBlock(9, 52, 9, BlockID.SAND);

        run(candidate[0], candidate[1], chunk);

        assertEquals(BlockID.SAND, chunk.getBlockId(9, 52, 9));
        assertTrue(this.scheduled.isEmpty());
    }

    @Test
    void skipsNonCandidateChunkInSameRegion() {
        final int[] candidate = firstCandidate(0, 0);
        final BaseFullChunk chunk = chunk(candidate[0] + 1, candidate[1], EnumBiome.BEACH.id);
        chunk.setBlock(9, 50, 9, BlockID.STONE);
        chunk.setBlock(9, 51, 9, BlockID.SANDSTONE);
        chunk.setBlock(9, 52, 9, BlockID.SAND);

        run(candidate[0] + 1, candidate[1], chunk);

        assertEquals(BlockID.SAND, chunk.getBlockId(9, 52, 9));
        assertTrue(this.scheduled.isEmpty());
    }

    @Test
    void lootTableFillsEverySlotAndRollsHeartAndArmor() {
        final Set<String> known = Set.of(
            Integer.toString(BlockID.AIR), Integer.toString(Item.HEART_OF_THE_SEA),
            Integer.toString(Item.IRON_INGOT), Integer.toString(Item.GOLD_INGOT),
            Integer.toString(Item.TNT), Integer.toString(Item.EMERALD), Integer.toString(Item.DIAMOND),
            Integer.toString(Item.PRISMARINE_CRYSTALS), Integer.toString(Item.COOKED_FISH),
            Integer.toString(Item.COOKED_SALMON), Integer.toString(Item.LEATHER_CHESTPLATE),
            Integer.toString(Item.IRON_SWORD), Integer.toString(Item.POTION), ItemNamespaceId.IRON_SPEAR,
            ItemNamespaceId.COPPER_NAUTILUS_ARMOR, ItemNamespaceId.IRON_NAUTILUS_ARMOR,
            ItemNamespaceId.GOLDEN_NAUTILUS_ARMOR, ItemNamespaceId.DIAMOND_NAUTILUS_ARMOR);
        boolean heart = false;
        boolean armor = false;
        boolean waterBreathing = false;
        int maxTnt = 0;
        int armorChests = 0;
        for (long seed = 0; seed < 1000; seed++) {
            final ListTag<CompoundTag> items = new ListTag<>("Items");
            BuriedTreasureChest.get().create(items, new NukkitRandom(seed));
            assertEquals(27, items.size(), "empty slots are filled with air, so every slot is written");
            int nautilus = 0;
            for (CompoundTag item : items.getAll()) {
                final String key = itemKey(item);
                assertTrue(known.contains(key), "unexpected loot " + key + " for seed " + seed);
                heart |= Integer.toString(Item.HEART_OF_THE_SEA).equals(key);
                armor |= Integer.toString(Item.LEATHER_CHESTPLATE).equals(key)
                        || Integer.toString(Item.IRON_SWORD).equals(key)
                        || ItemNamespaceId.IRON_SPEAR.equals(key);
                if (key.startsWith("minecraft:") && key.endsWith("_nautilus_armor")) {
                    nautilus++;
                }
                if (Integer.toString(Item.POTION).equals(key)) {
                    assertEquals(ItemPotion.WATER_BREATHING, item.getShort("Damage"),
                            "potion type for seed " + seed);
                    waterBreathing = true;
                    assertEquals(1, item.getByte("Count") & 0xff, "potion count for seed " + seed);
                }
                if (Integer.toString(Item.TNT).equals(key)) {
                    final int count = item.getByte("Count") & 0xff;
                    assertTrue(count >= 1 && count <= 5, "TNT count " + count + " for seed " + seed);
                    maxTnt = Math.max(maxTnt, count);
                }
            }
            // 海螺盔甲池带 random_chance=0.2，每箱最多 1 件
            // The nautilus pool has random_chance=0.2 and yields at most one piece per chest
            assertTrue(nautilus <= 1, "seed " + seed + ": nautilus=" + nautilus);
            if (nautilus == 1) {
                armorChests++;
            }
        }
        assertTrue(heart, "heart of the sea must be rollable");
        assertTrue(armor, "the 0-1 roll armor pool must be rollable");
        assertTrue(waterBreathing, "water-breathing potions must be rollable");
        assertTrue(maxTnt >= 3, "Bedrock TNT rolls above the Java 1-2 range");
        assertTrue(armorChests > 120 && armorChests < 280,
                "nautilus armor should appear in about 20% of chests, got " + armorChests);
    }

    private static String itemKey(CompoundTag item) {
        final String name = item.getString("Name");
        return name.isEmpty() ? Integer.toString(item.getShort("id") & 0xffff) : name;
    }

    private void run(int chunkX, int chunkZ, BaseFullChunk chunk) {
        final PopChunkManager manager = new PopChunkManager(SEED, () -> DimensionEnum.OVERWORLD.getDimensionData());
        manager.setChunk(chunkX, chunkZ, chunk);
        new PopulatorBuriedTreasure().populate(manager, chunkX, chunkZ, new NukkitRandom(SEED), chunk);
    }

    private BaseFullChunk chunk(int chunkX, int chunkZ, int biome) {
        final BaseFullChunk chunk = LevelDBChunk.getEmptyChunk(chunkX, chunkZ, this.provider);
        chunk.setGenerated();
        chunk.setBiomeId(8, 8, biome);
        return chunk;
    }

    private static int[] firstCandidate(int regionX, int regionZ) {
        for (int dx = 0; dx < PopulatorBuriedTreasure.SPACING; dx++) {
            for (int dz = 0; dz < PopulatorBuriedTreasure.SPACING; dz++) {
                final int chunkX = regionX * PopulatorBuriedTreasure.SPACING + dx;
                final int chunkZ = regionZ * PopulatorBuriedTreasure.SPACING + dz;
                if (PopulatorBuriedTreasure.isCandidateChunk(SEED, chunkX, chunkZ)) {
                    return new int[]{chunkX, chunkZ};
                }
            }
        }
        throw new AssertionError("region " + regionX + "," + regionZ + " has no candidate chunk");
    }
}
