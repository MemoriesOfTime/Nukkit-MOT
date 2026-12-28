package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.blockentity.BlockEntityDispenser;
import cn.nukkit.dispenser.DispenseBehaviorRegister;
import cn.nukkit.dispenser.DyeDispenseBehavior;
import cn.nukkit.event.level.StructureGrowEvent;
import cn.nukkit.inventory.DispenserInventory;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemDye;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.object.mushroom.HugeFungus;
import cn.nukkit.level.particle.BoneMealParticle;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.Vector3;
import cn.nukkit.plugin.PluginManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

import static cn.nukkit.block.BlockID.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BlockFungusTest {

    private final Level level = mock(Level.class);
    private final PluginManager plugins = mock(PluginManager.class);
    private final ItemDye meal = new ItemDye(ItemDye.BONE_MEAL, 2);
    private final Map<BlockVector3, Block> blocks = new HashMap<>();
    private final BlockVector3 origin = new BlockVector3(-1, 64, 0);

    @BeforeEach
    void setUp() {
        when(Server.getInstance().getPluginManager()).thenReturn(plugins);
        BaseFullChunk chunk = mock(BaseFullChunk.class);
        when(chunk.isGenerated()).thenReturn(true);
        when(level.getChunkIfLoaded(anyInt(), anyInt())).thenReturn(chunk);
        when(level.getMinBlockY()).thenReturn(-64);
        when(level.getMaxBlockY()).thenReturn(319);
        when(level.getBlock(anyInt(), anyInt(), anyInt(), eq(0))).thenAnswer(call ->
                at(new BlockVector3(call.getArgument(0), call.getArgument(1), call.getArgument(2))));
        when(level.getBlock(any(Vector3.class))).thenAnswer(call -> at(call.getArgument(0, Vector3.class).asBlockVector3()));
        when(level.setBlock(any(Vector3.class), any(Block.class))).thenAnswer(call -> {
            BlockVector3 pos = call.getArgument(0, Vector3.class).asBlockVector3();
            assertTrue(pos.y >= level.getMinBlockY() && pos.y <= level.getMaxBlockY());
            blocks.put(pos, call.getArgument(1));
            return true;
        });
    }

    private Block at(BlockVector3 pos) {
        Block block = blocks.get(pos);
        return block != null ? block : Block.get(AIR, 0, level, pos.x, pos.y, pos.z);
    }

    private BlockFungus plant(int fungus, int support) {
        blocks.put(origin.down(), Block.get(support, 0, level, origin.x, origin.y - 1, origin.z));
        BlockFungus source = (BlockFungus) Block.get(fungus, 0, level, origin.x, origin.y, origin.z);
        blocks.put(origin, source);
        return source;
    }

    @ParameterizedTest
    @ValueSource(ints = {Player.SURVIVAL, Player.ADVENTURE})
    void nonCreativePlayersSpendOneMealOnBothMissAndSuccess(int mode) {
        Player player = mock(Player.class, CALLS_REAL_METHODS);
        player.gamemode = mode;
        BlockFungus fungus = plant(CRIMSON_FUNGUS, CRIMSON_NYLIUM);
        ThreadLocalRandom random = mock(ThreadLocalRandom.class);
        when(random.nextFloat()).thenReturn(0.4f, Math.nextDown(0.4f), 0.5f);
        when(random.nextInt(4, 14)).thenReturn(8);
        when(random.nextInt(12)).thenReturn(1);
        try (var scope = mockStatic(ThreadLocalRandom.class)) {
            scope.when(ThreadLocalRandom::current).thenReturn(random);
            assertTrue(fungus.onActivate(meal, player));
            assertEquals(1, meal.count);
            assertSame(fungus, at(origin));
            assertTrue(fungus.onActivate(meal, player));
        }
        assertEquals(0, meal.count);
        assertEquals(CRIMSON_STEM, at(origin).getId());
        verify(level, times(2)).addParticle(any(BoneMealParticle.class));
        verify(plugins).callEvent(any(StructureGrowEvent.class));
    }

    @Test
    void cancelledGrowthLeavesFungusAndSurroundingPlantsUntouched() {
        BlockFungus fungus = plant(WARPED_FUNGUS, WARPED_NYLIUM);
        blocks.put(origin.up(), Block.get(TWISTING_VINES, 0, at(origin.up())));
        doAnswer(call -> {
            StructureGrowEvent event = call.getArgument(0);
            assertSame(fungus, event.getBlock());
            assertTrue(event.getBlockList().size() >= 4);
            event.setCancelled();
            return null;
        }).when(plugins).callEvent(any(StructureGrowEvent.class));

        assertFalse(fungus.grow(null));
        verify(plugins).callEvent(any(StructureGrowEvent.class));
        verify(level, never()).useBreakOn(any());
        verify(level, never()).setBlock(any(Vector3.class), any(Block.class));
        assertSame(fungus, at(origin));
    }

    @Test
    void playerCannotSpendBoneMealOnAnUnavailableOrUnsupportedFungus() {
        Player player = mock(Player.class);
        BlockFungus fungus = plant(CRIMSON_FUNGUS, STONE);
        assertFalse(fungus.onActivate(meal, player));

        fungus = plant(CRIMSON_FUNGUS, CRIMSON_NYLIUM);
        when(level.getChunkIfLoaded(origin.x >> 4, origin.z >> 4)).thenReturn(null, mock(BaseFullChunk.class));
        assertFalse(fungus.onActivate(meal, player));
        assertFalse(fungus.onActivate(meal, player));
        assertEquals(2, meal.count);
        verify(level, never()).addParticle(any(BoneMealParticle.class));
        verify(plugins, never()).callEvent(any(StructureGrowEvent.class));
    }

    @Test
    void growthSkipsMissingAndUngeneratedChunks() {
        BlockFungus fungus = plant(CRIMSON_FUNGUS, CRIMSON_NYLIUM);
        when(level.getChunkIfLoaded(eq(0), anyInt())).thenReturn(null);
        when(level.getChunkIfLoaded(-1, -1)).thenReturn(mock(BaseFullChunk.class));

        assertTrue(fungus.grow(null));
        verify(level, never()).getBlock(intThat(x -> x >= 0), anyInt(), anyInt(), eq(0));
        verify(level, never()).getBlock(anyInt(), anyInt(), intThat(z -> z < 0), eq(0));
        assertTrue(blocks.keySet().stream().allMatch(pos -> pos.x < 0 && pos.z >= 0));
    }

    @Test
    void appliesEditedGrowthListAndDoesNotRegrowFromStaleSource() {
        BlockFungus fungus = plant(WARPED_FUNGUS, WARPED_NYLIUM);
        doAnswer(call -> {
            StructureGrowEvent event = call.getArgument(0);
            event.getBlockList().removeIf(block -> !block.equals(fungus));
            return null;
        }).when(plugins).callEvent(any(StructureGrowEvent.class));

        assertTrue(fungus.grow(null));
        assertEquals(WARPED_STEM, at(origin).getId());
        assertEquals(2, blocks.size());
        assertFalse(fungus.grow(null));
        assertFalse(fungus.onActivate(meal, mock(Player.class)));
        assertEquals(2, meal.count);
        verify(level, never()).addParticle(any(BoneMealParticle.class));
        verify(plugins).callEvent(any(StructureGrowEvent.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {SAPLING, CHERRY_SAPLING, PALE_OAK_SAPLING, POPLAR_SAPLING, MANGROVE_PROPAGULE,
            BAMBOO_SAPLING, AZALEA, FLOWERING_AZALEA, DANDELION, BROWN_MUSHROOM, RED_MUSHROOM, WHEAT_BLOCK, MOSS_CARPET,
            STONE, GLASS_PANE, PISTON, WOODEN_SLAB, TORCH, REDSTONE_WIRE})
    void stemSkipsProtectedBlocksAndContinuesAbove(int id) {
        BlockFungus fungus = plant(WARPED_FUNGUS, WARPED_NYLIUM);
        Block obstacle = Block.get(id, 0, at(origin.up(2)));
        blocks.put(origin.up(), Block.get(STONE));
        blocks.put(origin.up(2), obstacle);

        assertTrue(fungus.grow(null));
        assertSame(obstacle, at(origin.up(2)));
        assertEquals(WARPED_STEM, at(origin.up(3)).getId());
        verify(level, never()).useBreakOn(any());
    }

    @ParameterizedTest
    @ValueSource(ints = {TALL_GRASS, CRIMSON_ROOTS, CRIMSON_FUNGUS})
    void stemReplacesSupportedPlantsWithDropsButNeverDropsTheSource(int id) {
        BlockFungus fungus = plant(WARPED_FUNGUS, WARPED_NYLIUM);
        Block plant = Block.get(id, 0, at(origin.up(2)));
        blocks.put(origin.up(), Block.get(STONE));
        blocks.put(origin.up(2), plant);
        blocks.put(origin.up(3), Block.get(TORCH));

        assertTrue(fungus.grow(null));
        assertEquals(WARPED_STEM, at(origin.up(2)).getId());
        assertEquals(TORCH, at(origin.up(3)).getId());
        verify(level).useBreakOn(plant);
        verify(level, never()).useBreakOn(fungus);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void bothStemsPreserveAllSaplingSpeciesAtEitherStage(boolean aged) {
        for (int type = BlockSapling.OAK; type <= BlockSapling.DARK_OAK; type++) {
            Block sapling = Block.get(SAPLING, aged ? type | BlockSapling.AGED_BIT : type);
            assertFalse(HugeFungus.canReplace(sapling, CRIMSON_STEM), sapling::getName);
            assertFalse(HugeFungus.canReplace(sapling, WARPED_STEM), sapling::getName);
        }
        for (int id : new int[]{CHERRY_SAPLING, PALE_OAK_SAPLING, POPLAR_SAPLING}) {
            BlockSapling sapling = (BlockSapling) Block.get(id);
            sapling.setAged(aged);
            assertEquals(aged, sapling.isAged());
            assertFalse(HugeFungus.canReplace(sapling, CRIMSON_STEM), sapling::getName);
            assertFalse(HugeFungus.canReplace(sapling, WARPED_STEM), sapling::getName);
        }
    }

    @Test
    void shortCapLeavesSupportedRootsAndOtherFungiInGaps() {
        BlockFungus fungus = plant(WARPED_FUNGUS, WARPED_NYLIUM);
        BlockVector3 roots = origin.add(1, 0, 0);
        BlockVector3 other = origin.add(-1, 0, 0);
        blocks.put(roots.down(), Block.get(WARPED_NYLIUM));
        blocks.put(other.down(), Block.get(WARPED_NYLIUM));
        blocks.put(roots, Block.get(WARPED_ROOTS, 0, at(roots)));
        blocks.put(other, Block.get(CRIMSON_FUNGUS, 0, at(other)));

        var plan = HugeFungus.generate(fungus, new Random(0));
        assertEquals(4, plan.stream().filter(b -> b.getId() == WARPED_STEM).count());
        assertTrue(plan.stream().noneMatch(b -> b.asBlockVector3().equals(roots)));
        assertTrue(plan.stream().noneMatch(b -> b.asBlockVector3().equals(other)));
    }

    @Test
    void whiteDyeIsDispensedNormallyAndCannotFertilizeFungus() {
        BlockDispenser dispenser = (BlockDispenser) Block.get(DISPENSER, 0, level, origin.x - 1, origin.y, origin.z);
        BlockFungus fungus = plant(WARPED_FUNGUS, WARPED_NYLIUM);
        ItemDye dye = new ItemDye(ItemDye.WHITE_NEW);
        assertFalse(fungus.onActivate(dye, mock(Player.class)));
        assertNull(new DyeDispenseBehavior().dispense(dispenser, BlockFace.EAST, dye));
        verify(level).dropItem(any(), eq(dye), any());
        verify(level, never()).addParticle(any(BoneMealParticle.class));
        assertSame(fungus, at(origin));
    }

    @ParameterizedTest
    @ValueSource(ints = {CRIMSON_NYLIUM, WARPED_NYLIUM, SOUL_SOIL, DIRT, MOSS_BLOCK})
    void dispenserConsumesOneMealOnFungusWithWrongSupport(int support) {
        BlockFungus fungus = plant(support == CRIMSON_NYLIUM ? WARPED_FUNGUS : CRIMSON_FUNGUS, support);
        BlockDispenser dispenser = (BlockDispenser) Block.get(DISPENSER, BlockFace.EAST.getIndex(), at(origin.west()));
        BlockEntityDispenser entity = mock(BlockEntityDispenser.class);
        DispenserInventory inventory = new DispenserInventory(entity);
        inventory.setItem(0, meal);
        when(entity.getInventory()).thenReturn(inventory);
        when(level.getBlockEntity(dispenser)).thenReturn(entity);
        when(level.getServer()).thenReturn(Server.getInstance());
        try (var registry = mockStatic(DispenseBehaviorRegister.class)) {
            registry.when(() -> DispenseBehaviorRegister.getBehavior(any(Item.class))).thenReturn(new DyeDispenseBehavior());
            dispenser.dispense();
        }
        assertEquals(1, inventory.getItem(0).count);
        assertSame(fungus, at(origin));
        verify(level, never()).addParticle(any(BoneMealParticle.class));
        verify(plugins, never()).callEvent(any(StructureGrowEvent.class));
    }

    @Test
    void dispenserAcceptsMatchingFungusEvenAtCeilingAndReturnsMealForNonTargets() {
        BlockDispenser dispenser = (BlockDispenser) Block.get(DISPENSER, 0, level, origin.x - 1, origin.y, origin.z);
        DyeDispenseBehavior behavior = new DyeDispenseBehavior();
        BlockFungus fungus = plant(WARPED_FUNGUS, WARPED_NYLIUM);
        when(level.getMaxBlockY()).thenReturn(origin.y);
        assertNull(behavior.dispense(dispenser, BlockFace.EAST, meal));
        assertSame(fungus, at(origin));
        verify(level, never()).addParticle(any(BoneMealParticle.class));

        when(level.getMaxBlockY()).thenReturn(319);
        assertNull(behavior.dispense(dispenser, BlockFace.EAST, meal));
        verify(level).addParticle(any(BoneMealParticle.class));
        assertEquals(2, meal.count, "the dispenser decrements its own stack");

        for (int id : new int[]{AIR, STONE, WARPED_STEM, CRIMSON_STEM}) {
            blocks.put(origin, Block.get(id, 0, at(origin)));
            assertSame(meal, behavior.dispense(dispenser, BlockFace.EAST, meal));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {CRIMSON_NYLIUM, WARPED_NYLIUM, SOUL_SOIL, DIRT, MOSS_BLOCK, GRASS, MYCELIUM, PODZOL,
            FARMLAND, ROOTED_DIRT, MUD, MUDDY_MANGROVE_ROOTS, PALE_MOSS_BLOCK})
    void playersCanFertilizeFungusOnNonMatchingSupportWithoutGrowth(int support) {
        BlockFungus fungus = plant(support == CRIMSON_NYLIUM ? WARPED_FUNGUS : CRIMSON_FUNGUS, support);
        assertEquals(0, fungus.onUpdate(Level.BLOCK_UPDATE_NORMAL));
        Player creative = mock(Player.class);
        when(creative.isCreative()).thenReturn(true);
        meal.count = 1;
        assertTrue(fungus.onActivate(meal, creative));
        assertEquals(1, meal.count);
        assertTrue(fungus.onActivate(meal, mock(Player.class)));
        assertEquals(0, meal.count);
        verify(level, times(2)).addParticle(any(BoneMealParticle.class));
        verify(plugins, never()).callEvent(any(StructureGrowEvent.class));
        verify(level, never()).useBreakOn(any());
        assertFalse(fungus.grow(null));
        assertSame(fungus, at(origin));
    }

    @ParameterizedTest
    @ValueSource(ints = {Player.SURVIVAL, Player.ADVENTURE, Player.CREATIVE})
    void ceilingAllowsPlayerBoneMealButPreventsGrowth(int mode) {
        Player player = mock(Player.class, CALLS_REAL_METHODS);
        player.gamemode = mode;
        BlockFungus fungus = plant(CRIMSON_FUNGUS, CRIMSON_NYLIUM);
        when(level.getMaxBlockY()).thenReturn(origin.y);
        assertTrue(fungus.onActivate(meal, player));
        assertEquals(mode == Player.CREATIVE ? 2 : 1, meal.count);
        verify(level).addParticle(any(BoneMealParticle.class));
        verify(level, never()).useBreakOn(any());
        assertFalse(fungus.grow(null));
        assertSame(fungus, at(origin));

        when(level.getMaxBlockY()).thenReturn(origin.y + 1);
        assertTrue(fungus.onActivate(meal, player));
        assertEquals(mode == Player.CREATIVE ? 2 : 0, meal.count);
        verify(level, times(2)).addParticle(any(BoneMealParticle.class));
        assertFalse(fungus.grow(null));
        assertSame(fungus, at(origin));
        assertTrue(at(origin.up()).isAir());
        verify(plugins, never()).callEvent(any(StructureGrowEvent.class));
        verify(level, never()).setBlock(any(Vector3.class), any(Block.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void creativeAlwaysAttemptsGrowthButStillNeedsTheRolledHeight(boolean crimson) {
        BlockFungus fungus = crimson ? plant(CRIMSON_FUNGUS, CRIMSON_NYLIUM) : plant(WARPED_FUNGUS, WARPED_NYLIUM);
        Player player = mock(Player.class);
        when(player.isCreative()).thenReturn(true);
        ThreadLocalRandom random = mock(ThreadLocalRandom.class);
        when(random.nextFloat()).thenReturn(0.99f);
        when(random.nextInt(4, 14)).thenReturn(5, 4);
        when(random.nextInt(12)).thenReturn(1);
        when(level.getMaxBlockY()).thenReturn(origin.y + 5);
        try (var scope = mockStatic(ThreadLocalRandom.class)) {
            scope.when(ThreadLocalRandom::current).thenReturn(random);
            assertTrue(fungus.onActivate(meal, player));
            assertSame(fungus, at(origin));
            verify(plugins, never()).callEvent(any(StructureGrowEvent.class));
            assertTrue(fungus.onActivate(meal, player));
        }
        assertEquals(crimson ? CRIMSON_STEM : WARPED_STEM, at(origin).getId());
        assertEquals(2, meal.count);
        verify(level, times(2)).addParticle(any(BoneMealParticle.class));
        verify(plugins).callEvent(any(StructureGrowEvent.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {4, 5, 13, 26})
    void fullHeightRequiresOneBlockAboveTheCap(int height) {
        BlockFungus fungus = plant(WARPED_FUNGUS, WARPED_NYLIUM);
        ThreadLocalRandom random = mock(ThreadLocalRandom.class);
        when(random.nextInt(4, 14)).thenReturn(height == 26 ? 13 : height);
        when(random.nextInt(12)).thenReturn(height == 26 ? 0 : 1);
        when(random.nextFloat()).thenReturn(0.5f);
        try (var scope = mockStatic(ThreadLocalRandom.class)) {
            scope.when(ThreadLocalRandom::current).thenReturn(random);
            when(level.getMaxBlockY()).thenReturn(origin.y + height);
            assertFalse(fungus.grow(null));
            assertSame(fungus, at(origin));
            verify(plugins, never()).callEvent(any(StructureGrowEvent.class));
            verify(level, never()).setBlock(any(Vector3.class), any(Block.class));

            when(level.getMaxBlockY()).thenReturn(origin.y + height + 1);
            assertTrue(fungus.grow(null));
        }
        assertEquals(WARPED_STEM, at(origin.up(height - 1)).getId());
        assertEquals(WARPED_WART_BLOCK, at(origin.up(height)).getId());
        verify(plugins).callEvent(any(StructureGrowEvent.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void growsSingleStemAndMatchingCapWithoutReplacingObstacles(boolean crimson) {
        int support = crimson ? CRIMSON_NYLIUM : WARPED_NYLIUM;
        int stem = crimson ? CRIMSON_STEM : WARPED_STEM;
        int wart = crimson ? BLOCK_NETHER_WART_BLOCK : WARPED_WART_BLOCK;
        BlockFungus fungus = plant(crimson ? CRIMSON_FUNGUS : WARPED_FUNGUS, support);
        blocks.put(origin.up(), Block.get(STONE));

        ThreadLocalRandom random = mock(ThreadLocalRandom.class);
        when(random.nextInt(4, 14)).thenReturn(4);
        when(random.nextInt(12)).thenReturn(1);
        when(random.nextFloat()).thenReturn(0.5f);
        try (var scope = mockStatic(ThreadLocalRandom.class)) {
            scope.when(ThreadLocalRandom::current).thenReturn(random);
            assertTrue(fungus.grow(null));
        }
        assertEquals(support, at(origin.down()).getId());
        assertEquals(stem, at(origin).getId());
        assertEquals(STONE, at(origin.up()).getId());
        assertEquals(stem, at(origin.up(2)).getId());
        assertEquals(stem, at(origin.up(3)).getId());
        assertTrue(blocks.values().stream().anyMatch(b -> b.getId() == wart));
        assertTrue(blocks.values().stream().noneMatch(b -> b.getId() == stem &&
                (b.x != origin.x || b.z != origin.z || b.y >= origin.y + 26)));
        if (!crimson) assertTrue(blocks.values().stream().noneMatch(b -> b.getId() == WEEPING_VINES));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void thickStemFormsACrossAndSkipsObstaclesInSideColumns(boolean crimson) {
        BlockFungus fungus = crimson ? plant(CRIMSON_FUNGUS, CRIMSON_NYLIUM) : plant(WARPED_FUNGUS, WARPED_NYLIUM);
        int stem = crimson ? CRIMSON_STEM : WARPED_STEM;
        BlockVector3 obstacle = origin.east().up(2);
        blocks.put(obstacle, Block.get(STONE, 0, at(obstacle)));
        RandomGenerator random = mock(RandomGenerator.class);
        when(random.nextInt(4, 14)).thenReturn(8);
        when(random.nextInt(12)).thenReturn(1);
        when(random.nextFloat()).thenReturn(0f, 0.5f);

        var plan = HugeFungus.generate(fungus, random);
        assertEquals(5 * 8 - 1, plan.stream().filter(b -> b.getId() == stem).count());
        for (Block block : plan) blocks.put(block.asBlockVector3(), block);
        for (int dy = 0; dy < 8; dy++) {
            assertEquals(stem, at(origin.up(dy)).getId());
            for (BlockFace face : BlockFace.Plane.HORIZONTAL) {
                BlockVector3 pos = origin.getSide(face).up(dy);
                assertEquals(pos.equals(obstacle) ? STONE : stem, at(pos).getId());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void thickStemRollsEachCornerAtEachHeightAndPreservesObstacles(boolean crimson) {
        BlockFungus fungus = crimson ? plant(CRIMSON_FUNGUS, CRIMSON_NYLIUM) : plant(WARPED_FUNGUS, WARPED_NYLIUM);
        int stem = crimson ? CRIMSON_STEM : WARPED_STEM;
        BlockVector3 obstacle = origin.south().east().up();
        blocks.put(obstacle, Block.get(RED_MUSHROOM, 0, at(obstacle)));
        RandomGenerator random = mock(RandomGenerator.class);
        when(random.nextInt(4, 14)).thenReturn(4);
        when(random.nextInt(12)).thenReturn(1);
        when(random.nextInt(11)).thenReturn(1);
        float chance = 214f / 1812;
        // Force a thick stem, miss the first corner exactly at the threshold, then hit the rest.
        when(random.nextFloat()).thenReturn(0f, chance, Math.nextDown(chance));

        var plan = HugeFungus.generate(fungus, random);
        assertEquals(8, plan.stream().filter(b -> b.getId() == stem && b.y == origin.y).count());
        assertEquals(4 * 9 - 2, plan.stream().filter(b -> b.getId() == stem).count());
        for (Block block : plan) blocks.put(block.asBlockVector3(), block);
        assertEquals(RED_MUSHROOM, at(obstacle).getId());
        assertEquals(stem, at(obstacle.up()).getId());
        assertEquals(stem, at(origin.north().east().up(3)).getId());
        assertEquals(stem, at(origin.north().west().up(3)).getId());
        assertEquals(stem, at(origin.south().east().up(3)).getId());
        assertEquals(stem, at(origin.south().west().up(3)).getId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void doubledHeightHasShroomlightsAndOnlyCrimsonGrowsHangingVines(boolean crimson) {
        BlockFungus fungus = crimson ? plant(CRIMSON_FUNGUS, CRIMSON_NYLIUM) : plant(WARPED_FUNGUS, WARPED_NYLIUM);
        // Seed 334 rolls a 13-block stem and the 1-in-12 doubling.
        var plan = HugeFungus.generate(fungus, new Random(334));
        int stem = crimson ? CRIMSON_STEM : WARPED_STEM;
        int wart = crimson ? BLOCK_NETHER_WART_BLOCK : WARPED_WART_BLOCK;
        assertEquals(26, plan.stream().filter(b -> b.getId() == stem).count());
        assertTrue(plan.stream().anyMatch(b -> b.getId() == wart && b.y == origin.y + 26));
        assertTrue(plan.stream().anyMatch(b -> b.getId() == SHROOMLIGHT));
        assertTrue(plan.stream().anyMatch(b -> Math.abs(b.x - origin.x) == 3));
        assertEquals(crimson, plan.stream().anyMatch(b -> b.getId() == WEEPING_VINES));
        for (Block block : plan) blocks.put(block.asBlockVector3(), block);
        Set<Integer> bodyAges = new HashSet<>();
        Set<Integer> tipAges = new HashSet<>();
        for (Block vine : plan) {
            if (vine.getId() != WEEPING_VINES) continue;
            int above = vine.up().getId();
            assertTrue(above == wart || above == WEEPING_VINES);
            if (vine.down().getId() == WEEPING_VINES) {
                bodyAges.add(vine.getDamage());
            } else {
                tipAges.add(vine.getDamage());
            }
        }
        if (crimson) {
            assertEquals(Set.of(23, 24), bodyAges);
            assertEquals(Set.of(23, 24), tipAges);
        }
    }
}
