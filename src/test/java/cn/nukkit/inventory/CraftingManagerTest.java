package cn.nukkit.inventory;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBucket;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class CraftingManagerTest {

    private static CraftingManager sharedManager;
    private CraftingManager manager;

    @BeforeAll
    static void init() {
        MockServer.init();
        sharedManager = new CraftingManager();
    }

    @BeforeEach
    void setUp() {
        manager = sharedManager;
    }

    /**
     * 注销用例会改配方表，必须从独立实例开始。
     * <p>
     * Unregister tests mutate the recipe tables, so they start from a fresh instance.
     */
    private void useFreshManager() {
        manager = new CraftingManager();
    }

    @Test
    void matchesCopperTorchRecipeWithStringItemDefaultIngredientAndItemTag() {
        Item copperNugget = Item.fromString("minecraft:copper_nugget");
        assertEquals(Item.STRING_IDENTIFIED_ITEM, copperNugget.getId());

        CraftingRecipe recipe = manager.matchRecipe(
                new ArrayList<>(List.of(copperNugget, Item.get(Item.COAL), Item.get(Item.STICK))),
                Item.get(255 - BlockID.COPPER_TORCH, 0, 4),
                Collections.emptyList()
        );

        assertNotNull(recipe);
    }

    @Test
    void tagExpandedFurnaceRecipeKeepsStableClientRecipeMetadata() {
        List<Item> cobblestoneRing = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            cobblestoneRing.add(Item.get(BlockID.COBBLESTONE));
        }

        CraftingRecipe recipe = manager.matchRecipe(cobblestoneRing, Item.get(BlockID.FURNACE), Collections.emptyList());

        assertNotNull(recipe);
        assertEquals("minecraft:furnace_from_cobblestone", recipe.getRecipeId(),
                "expanded furnace recipes need stable recipe ids for client recipe book visibility");
        assertEquals(-1, recipe.getPriority());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "oak_log", "stripped_oak_log", "oak_wood", "stripped_oak_wood",
            "spruce_log", "stripped_spruce_log", "spruce_wood", "stripped_spruce_wood",
            "birch_log", "stripped_birch_log", "birch_wood", "stripped_birch_wood",
            "jungle_log", "stripped_jungle_log", "jungle_wood", "stripped_jungle_wood",
            "acacia_log", "stripped_acacia_log", "acacia_wood", "stripped_acacia_wood",
            "dark_oak_log", "stripped_dark_oak_log", "dark_oak_wood", "stripped_dark_oak_wood",
            "mangrove_log", "stripped_mangrove_log", "mangrove_wood", "stripped_mangrove_wood",
            "cherry_log", "stripped_cherry_log", "cherry_wood", "stripped_cherry_wood",
            "pale_oak_log", "stripped_pale_oak_log", "pale_oak_wood", "stripped_pale_oak_wood",
            "poplar_log", "stripped_poplar_log", "poplar_wood", "stripped_poplar_wood"
    })
    void smeltingLogsAndWoodYieldsOneCharcoalAndExperience(String name) {
        Item input = Item.fromString("minecraft:" + name);
        assertFalse(input.isNull());
        FurnaceRecipe recipe = manager.matchFurnaceRecipe(input);
        assertNotNull(recipe);
        assertTrue(recipe.getInput().equalsExact(input));
        assertTrue(recipe.getResult().equalsExact(Item.get(Item.COAL, 1, 1)));
        assertEquals(0.15, manager.getRecipeXp(recipe), 1e-6);
    }

    @Test
    void cakeRecipeDoesNotMatchWhenEmptyBucketsAreMissing() {
        CraftingRecipe recipe = manager.matchRecipe(
                new ArrayList<>(cakeInputs()),
                Item.get(Item.CAKE),
                Collections.emptyList()
        );

        assertNull(recipe);
    }

    @Test
    void bucketNamespacedIdResolvesToEmptyBucket() {
        Item bucket = Item.fromString("minecraft:bucket");

        assertEquals(Item.BUCKET, bucket.getId());
        assertEquals(ItemBucket.EMPTY_BUCKET, bucket.getDamage());
    }

    @Test
    void loadedCakeRecipeContainsThreeEmptyBuckets() {
        CraftingRecipe recipe = findCakeRecipe();

        assertNotNull(recipe);
        assertEquals(1, recipe.getExtraResults().size());
        Item bucket = recipe.getExtraResults().get(0);
        assertEquals(Item.BUCKET, bucket.getId());
        assertEquals(ItemBucket.EMPTY_BUCKET, bucket.getDamage());
        assertEquals(3, bucket.getCount());
    }

    @Test
    void cakeRecipeReturnsThreeEmptyBuckets() {
        CraftingRecipe recipe = manager.matchRecipe(
                new ArrayList<>(cakeInputs()),
                Item.get(Item.CAKE),
                List.of(Item.get(Item.BUCKET, ItemBucket.EMPTY_BUCKET, 3))
        );

        assertNotNull(recipe);
        assertEquals(1, recipe.getExtraResults().size());
        Item bucket = recipe.getExtraResults().get(0);
        assertEquals(Item.BUCKET, bucket.getId());
        assertEquals(ItemBucket.EMPTY_BUCKET, bucket.getDamage());
        assertEquals(3, bucket.getCount());
    }

    @Test
    void matchesRawIronBlockUnpackingRecipe() {
        assertMatches(
                List.of(Item.get(255 - BlockID.RAW_IRON_BLOCK)),
                rawIron(9)
        );
    }

    @Test
    void matchesRawIronPackingRecipe() {
        assertMatches(
                List.of(rawIron(9)),
                Item.get(255 - BlockID.RAW_IRON_BLOCK)
        );
    }

    @Test
    void matchesRawGoldBlockUnpackingRecipe() {
        assertMatches(
                List.of(Item.get(255 - BlockID.RAW_GOLD_BLOCK)),
                rawGold(9)
        );
    }

    @Test
    void matchesRawGoldPackingRecipe() {
        assertMatches(
                List.of(rawGold(9)),
                Item.get(255 - BlockID.RAW_GOLD_BLOCK)
        );
    }

    @Test
    void keepsRawCopperUnpackingRecipeAsControl() {
        assertMatches(
                List.of(Item.get(255 - BlockID.RAW_COPPER_BLOCK)),
                rawCopper(9)
        );
    }

    @Test
    void keepsRawCopperPackingRecipeAsControl() {
        assertMatches(
                List.of(rawCopper(9)),
                Item.get(255 - BlockID.RAW_COPPER_BLOCK)
        );
    }

    @Test
    void matchesRawCopperPackingRecipeWithWildcardStringItemDamage() {
        Item damagedRawCopper = rawCopper(9);
        damagedRawCopper.setDamage(7);

        assertMatches(
                List.of(damagedRawCopper),
                Item.get(255 - BlockID.RAW_COPPER_BLOCK)
        );
    }

    @Test
    void rawMaterialsUseStringIdentifiedItems() {
        assertEquals(Item.STRING_IDENTIFIED_ITEM, rawIron(1).getId());
        assertEquals(Item.STRING_IDENTIFIED_ITEM, rawGold(1).getId());
        assertEquals(Item.STRING_IDENTIFIED_ITEM, rawCopper(1).getId());
    }

    /**
     * {@link CraftingManager#unregisterRecipe(Recipe)} 的注册-注销往返测试，
     * 覆盖各配方分支与 networkId / XP 映射的清理。
     * <p>
     * Round-trip tests for {@link CraftingManager#unregisterRecipe(Recipe)}, covering every
     * recipe branch plus the network id and XP map cleanup.
     */
    @Test
    void unregisterVanillaShapelessRecipe() {
        useFreshManager();
        List<Recipe> recipesToRemove = new ArrayList<>();
        for (Recipe recipe : manager.getRecipes()) {
            if (recipe instanceof CraftingRecipe craftingRecipe && "minecraft:bundle".equals(craftingRecipe.getResult().getNamespaceId())) {
                recipesToRemove.add(recipe);
            }
        }
        assertFalse(recipesToRemove.isEmpty(), "expected bundle's recipe to exist");
        for (Recipe recipe : recipesToRemove) {
            assertTrue(manager.unregisterRecipe(recipe), "bundle recipe should have been unregistered");
        }
        boolean bundleRecipeExists = manager.getRecipes().stream().filter(CraftingRecipe.class::isInstance).map(CraftingRecipe.class::cast)
                                            .anyMatch(recipe -> "minecraft:bundle".equals(recipe.getResult().getNamespaceId()));
        assertFalse(bundleRecipeExists, "bundle's recipe should have been removed");
        assertFalse(manager.getShapelessRecipes().values().stream().flatMap(map -> map.values().stream()).anyMatch(recipe -> "minecraft:bundle".equals(recipe.getResult().getNamespaceId())));
    }

    @Test
    void unregisterShapedRecipe() {
        useFreshManager();
        ShapedRecipe recipe = new ShapedRecipe(
                Item.get(Item.GOLD_INGOT),
                new String[]{"A"},
                Map.of('A', Item.get(Item.IRON_INGOT)),
                new ArrayList<>()
        );
        manager.registerRecipe(recipe);

        assertTrue(manager.unregisterRecipe(recipe), "shaped recipe should have been unregistered");
        assertFalse(manager.getRecipes().contains(recipe), "shaped recipe should have been removed from recipes");
        assertTrue(manager.getShapedRecipes().values().stream().noneMatch(map -> map.containsValue(recipe)), "shaped recipe should have been removed from shapedRecipes");
        assertNull(manager.getRecipeByNetworkId(recipe.getNetworkId()), "network id mapping should have been removed");
    }

    /**
     * SmithingRecipe extends ShapelessRecipe, so the instanceof dispatch in
     * unregisterRecipe must check SmithingRecipe first; this test guards that order.
     */
    @Test
    void unregisterSmithingRecipe() {
        useFreshManager();
        SmithingRecipe recipe = new SmithingRecipe(
                "test_smithing",
                1,
                Arrays.asList(Item.get(Item.IRON_INGOT), Item.get(Item.DIAMOND_SWORD)),
                Item.get(Item.DIAMOND_SWORD)
        );
        manager.registerSmithingRecipe(recipe);
        assertTrue(manager.getSmithingRecipes().containsValue(recipe), "smithing recipe should be registered");

        assertTrue(manager.unregisterRecipe(recipe), "smithing recipe should have been unregistered");
        assertFalse(manager.getSmithingRecipes().containsValue(recipe), "smithing recipe should have been removed from smithingRecipes");
        assertNull(manager.getRecipeByNetworkId(recipe.getNetworkId()), "network id mapping should have been removed");

        assertFalse(manager.unregisterRecipe(recipe), "unregistering twice should return false");
    }

    @Test
    void unregisterFurnaceRecipe() {
        useFreshManager();
        FurnaceRecipe recipe = new FurnaceRecipe(Item.get(Item.DIAMOND), Item.get(Item.BEDROCK));
        manager.registerFurnaceRecipe(recipe);
        assertTrue(manager.matchFurnaceRecipe(Item.get(Item.BEDROCK)) == recipe, "furnace recipe should be registered");

        assertTrue(manager.unregisterRecipe(recipe), "furnace recipe should have been unregistered");
        assertNull(manager.matchFurnaceRecipe(Item.get(Item.BEDROCK)), "furnace recipe should no longer match");
    }

    @Test
    void unregisterMultiBrewingAndContainerRecipes() {
        useFreshManager();
        MultiRecipe multi = new MultiRecipe(UUID.nameUUIDFromBytes("test_multi".getBytes()));
        manager.registerMultiRecipe(multi);
        assertTrue(manager.unregisterRecipe(multi), "multi recipe should have been unregistered");
        assertFalse(manager.multiRecipes.containsValue(multi));
        assertNull(manager.getRecipeByNetworkId(multi.getNetworkId()));

        BrewingRecipe brewing = new BrewingRecipe(Item.get(Item.POTION), Item.get(Item.DIAMOND), Item.get(Item.POTION));
        manager.registerBrewingRecipe(brewing);
        assertTrue(manager.unregisterRecipe(brewing), "brewing recipe should have been unregistered");
        assertFalse(manager.brewingRecipes.containsValue(brewing));

        ContainerRecipe container = new ContainerRecipe(Item.get(Item.GLASS_BOTTLE), Item.get(Item.SPIDER_EYE), Item.get(Item.POTION));
        manager.registerContainerRecipe(container);
        assertTrue(manager.unregisterRecipe(container), "container recipe should have been unregistered");
        assertFalse(manager.containerRecipes.containsValue(container));
    }

    @Test
    void unregisterRemovesRecipeXp() {
        useFreshManager();
        ShapedRecipe recipe = new ShapedRecipe(
                Item.get(Item.GOLD_INGOT),
                new String[]{"A"},
                Map.of('A', Item.get(Item.IRON_INGOT)),
                new ArrayList<>()
        );
        manager.registerRecipe(recipe);
        manager.setRecipeXp(recipe, 1.5);

        assertTrue(manager.unregisterRecipe(recipe));
        assertTrue(manager.getRecipeXp(recipe) == 0.0, "recipe xp entry should have been removed");
    }

    @Test
    void rebuildingPacketsUsesTheOverriddenRecipeViewForBothEditions() {
        class Filtered extends CraftingManager {
            int reads;

            @Override
            public Collection<Recipe> getRecipes() {
                reads++;
                return List.of();
            }
        }
        Filtered filtered = new Filtered();
        filtered.reads = 0;
        filtered.rebuildPacket();
        assertEquals(2, filtered.reads);
    }

    @Test
    void stonecutterRecipeIteratorCanRemoveAndRestoreALiveEntry() {
        useFreshManager();
        List<StonecutterRecipe> recipes = manager.getStonecutterRecipes();
        int size = recipes.size();
        Iterator<StonecutterRecipe> iterator = recipes.iterator();
        StonecutterRecipe first = iterator.next();
        iterator.remove();
        assertEquals(size - 1, manager.getStonecutterRecipes().size());
        assertFalse(manager.getStonecutterRecipes().contains(first));
        recipes.add(0, first);
        assertSame(first, manager.getStonecutterRecipes().get(0));
    }

    @Test
    void stonecutterMatchingUsesASnapshotOutsideTheListLock() {
        useFreshManager();
        List<StonecutterRecipe> recipes = manager.getStonecutterRecipes();
        recipes.clear();
        var match = new StonecutterRecipe("match", 0, Item.get(Item.DIRT), Item.get(Item.STONE));
        recipes.add(new StonecutterRecipe("other", 0, Item.get(Item.GRASS), Item.get(Item.DIRT)) {
            @Override
            public Item getIngredient() {
                assertFalse(Thread.holdsLock(recipes));
                recipes.remove(match);
                return super.getIngredient();
            }
        });
        recipes.add(match);
        assertSame(match, manager.matchStonecutterRecipe(Item.get(Item.STONE), Item.get(Item.DIRT)));
        assertNull(manager.matchStonecutterRecipe(Item.get(Item.STONE), Item.get(Item.DIRT)));
    }

    @Test
    void concurrentIterationWhileRegisteringAndUnregisteringIsSafe() throws Exception {
        // 注销会重建并压缩全量配方包，不能占用下一次注册的交接时间。
        // Removal rebuilds and compresses the full recipe packet. Time it separately from the next registration.
        useFreshManager();
        ExecutorService mutator = Executors.newSingleThreadExecutor(task -> {
            Thread worker = new Thread(task, "CraftingManagerConcurrentMutationTest");
            worker.setDaemon(true);
            return worker;
        });
        try {
            for (int i = 0; i < 500; i++) {
                ShapedRecipe recipe = new ShapedRecipe(
                        Item.get(Item.GOLD_INGOT),
                        new String[]{"A"},
                        Map.of('A', Item.get(Item.IRON_INGOT)),
                        new ArrayList<>()
                );
                Iterator<Recipe> beforeAdd = manager.getRecipes().iterator();
                mutator.submit(() -> manager.registerRecipe(recipe)).get(5, TimeUnit.SECONDS);
                beforeAdd.forEachRemaining(entry -> assertNotNull(entry));
                assertTrue(manager.getRecipes().contains(recipe));

                Iterator<Recipe> beforeRemove = manager.getRecipes().iterator();
                assertTrue(beforeRemove.hasNext());
                Future<Boolean> removed = mutator.submit(() -> manager.unregisterRecipe(recipe));
                beforeRemove.forEachRemaining(entry -> assertNotNull(entry));
                assertTrue(removed.get(30, TimeUnit.SECONDS));
                assertFalse(manager.getRecipes().contains(recipe));
            }
        } finally {
            mutator.shutdownNow();
            assertTrue(mutator.awaitTermination(5, TimeUnit.SECONDS), "mutator thread should finish");
        }
    }

    private static List<Item> cakeInputs() {
        return List.of(
                Item.get(Item.BUCKET, ItemBucket.MILK_BUCKET, 3),
                Item.get(Item.SUGAR, 0, 2),
                Item.get(Item.EGG),
                Item.get(Item.WHEAT, 0, 3)
        );
    }

    private CraftingRecipe findCakeRecipe() {
        for (Recipe recipe : manager.getRecipes()) {
            if (recipe instanceof CraftingRecipe craftingRecipe
                    && Item.CAKE == craftingRecipe.getResult().getId()) {
                return craftingRecipe;
            }
        }
        return null;
    }

    private static Item rawIron(int count) {
        Item item = Item.fromString("minecraft:raw_iron");
        item.setCount(count);
        return item;
    }

    private static Item rawGold(int count) {
        Item item = Item.fromString("minecraft:raw_gold");
        item.setCount(count);
        return item;
    }

    private static Item rawCopper(int count) {
        Item item = Item.fromString("minecraft:raw_copper");
        item.setCount(count);
        return item;
    }

    private void assertMatches(List<Item> inputs, Item output) {
        CraftingRecipe recipe = manager.matchRecipe(new ArrayList<>(inputs), output, Collections.emptyList());
        assertNotNull(recipe);
    }
}
