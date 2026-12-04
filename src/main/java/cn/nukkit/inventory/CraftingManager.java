package cn.nukkit.inventory;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.inventory.special.*;
import cn.nukkit.item.*;
import cn.nukkit.network.protocol.BatchPacket;
import cn.nukkit.network.protocol.CraftingDataPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.utils.*;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import io.netty.util.collection.CharObjectHashMap;
import it.unimi.dsi.fastutil.objects.Object2DoubleOpenHashMap;
import lombok.extern.log4j.Log4j2;

import javax.annotation.Nullable;
import java.io.*;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.Deflater;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
@Log4j2
public class CraftingManager {

    // Keep the number types produced by the previous YAML loader: recipe consumers cast to Integer.
    private static final Gson RECIPE_JSON = new GsonBuilder().setObjectToNumberStrategy(reader -> {
        String value = reader.nextString();
        if (value.indexOf('.') >= 0 || value.indexOf('e') >= 0 || value.indexOf('E') >= 0) {
            return Double.valueOf(value);
        }
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException ignored) {
            try {
                return Long.valueOf(value);
            } catch (NumberFormatException alsoIgnored) {
                return new BigInteger(value);
            }
        }
    }).create();

    static Config readRecipeJson(Reader reader) {
        LinkedHashMap<String, Object> root = RECIPE_JSON.fromJson(reader, new TypeToken<LinkedHashMap<String, Object>>() {});
        Config config = new Config(Config.JSON);
        config.setAll(root);
        return config;
    }

    private static Config loadRecipeJson(String resource) {
        InputStream stream = Server.class.getClassLoader().getResourceAsStream(resource);
        if (stream == null) {
            throw new IllegalStateException("Missing recipe resource: " + resource);
        }
        try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return readRecipeJson(reader);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read recipe resource: " + resource, e);
        }
    }

    // getRecipes() 交出活引用（master 语义）：CLD 弱一致迭代在并发 register/unregister 下安全（ArrayDeque 会 CME/损坏）；
    // 写侧 synchronized 串化"登记+索引+rebuildPacket"复合序
    // Live reference out (master semantics): the CLD iterates safely under concurrent mutation where an ArrayDeque
    // would CME; the write-side synchronized serializes the register+index+rebuild compound
    public final Collection<Recipe> recipes = new ConcurrentLinkedDeque<>();

    private static volatile BatchPacket packet113;
    private static volatile BatchPacket packet313;
    private static volatile BatchPacket packet340;
    private static volatile BatchPacket packet361;
    private static volatile BatchPacket packet354;
    private static volatile BatchPacket packet388;
    private static volatile BatchPacket packet407;
    private static volatile BatchPacket packet419;
    private static volatile BatchPacket packet431;
    private static volatile BatchPacket packet440;
    private static volatile BatchPacket packet448;
    private static volatile BatchPacket packet465;
    private static volatile BatchPacket packet471;
    private static volatile BatchPacket packet486;
    private static volatile BatchPacket packet503;
    private static volatile BatchPacket packet527;
    private static volatile BatchPacket packet544;
    private static volatile BatchPacket packet554;
    private static volatile BatchPacket packet560;
    private static volatile BatchPacket packet567;
    private static volatile BatchPacket packet575;
    private static volatile BatchPacket packet582;
    private static volatile BatchPacket packet589;
    private static volatile BatchPacket packet594;
    private static volatile BatchPacket packet618;
    private static volatile BatchPacket packet622;
    private static volatile BatchPacket packet630;
    private static volatile BatchPacket packet649;
    private static volatile BatchPacket packet662;
    private static volatile BatchPacket packet671;
    private static volatile BatchPacket packet685;
    private static volatile BatchPacket packet712;
    private static volatile BatchPacket packet729;
    private static volatile BatchPacket packet748;
    private static volatile BatchPacket packet766;
    private static volatile BatchPacket packet776;
    private static volatile BatchPacket packet800;
    private static volatile BatchPacket packet818;
    private static volatile BatchPacket packet827;
    private static volatile BatchPacket packet844;
    private static volatile BatchPacket packet859;
    private static volatile BatchPacket packet898;
    private static volatile BatchPacket packet924;
    private static volatile BatchPacket packet944;
    private static volatile BatchPacket packet975;
    private static volatile BatchPacket packet1001;
    private static volatile BatchPacket packet2168;
    private static volatile BatchPacket packet2193;
    private static volatile BatchPacket packet2225;

    private static volatile BatchPacket packet_netease_630;
    private static volatile BatchPacket packet_netease_686;
    private static volatile BatchPacket packet_netease_766;
    private static volatile BatchPacket packet_netease_819;
    private static volatile BatchPacket packet_netease_860;
    private static volatile BatchPacket packet_netease_898;

    // 索引容器换并发实现：世界线程每 tick 读与插件运行时 register/unregister 写并发，fastutil/bare 集合 rehash 期会错配/死循环；
    // recipeXpMap 保留 fastutil 类型（公开 getter 签名），访问改持自身监视器
    // Concurrent containers: per-tick reads race runtime plugin writes, which corrupt bare fastutil maps;
    // recipeXpMap keeps its fastutil type (public getter) under synchronized access
    private final Map<Integer, Map<UUID, ShapedRecipe>> shapedRecipes = new ConcurrentHashMap<>();

    private final Map<Integer, Map<UUID, ShapelessRecipe>> shapelessRecipes = new ConcurrentHashMap<>();

    public final Map<UUID, MultiRecipe> multiRecipes = new ConcurrentHashMap<>();

    public final Map<Integer, FurnaceRecipe> furnaceRecipes = new ConcurrentHashMap<>();
    private final Map<Integer, BlastFurnaceRecipe> blastFurnaceRecipes = new ConcurrentHashMap<>();
    private final Map<Integer, SmokerRecipe> smokerRecipes = new ConcurrentHashMap<>();
    public final Map<Integer, BrewingRecipe> brewingRecipes = new ConcurrentHashMap<>();
    public final Map<Integer, ContainerRecipe> containerRecipes = new ConcurrentHashMap<>();
    public final Map<Integer, CampfireRecipe> campfireRecipes = new ConcurrentHashMap<>();
    private final Map<UUID, SmithingRecipe> smithingRecipes = new ConcurrentHashMap<>();
    private final List<StonecutterRecipe> stonecutterRecipes = new CopyOnWriteArrayList<>();

    /**
     * Lookup table for recipes by their assigned network ID. Populated for recipes
     * that carry a networkId (Shaped/Shapeless/Stonecutter/Multi/Smithing). Used by
     * the Server Authoritative ItemStackRequest flow to resolve a CraftRecipeAction
     * back to its Recipe instance without iterating the full recipe catalog.
     */
    private final Map<Integer, Recipe> networkIdRecipes = new ConcurrentHashMap<>();

    private final Object2DoubleOpenHashMap<Recipe> recipeXpMap = new Object2DoubleOpenHashMap<>();

    private static final AtomicInteger RECIPE_COUNT = new AtomicInteger();
    // 并发注册下自增必须原子：撞号会让 SAI networkId 反查到错配方
    // Atomic increment: duplicate ids would make SAI lookups resolve to the wrong recipe
    static final AtomicInteger NEXT_NETWORK_ID = new AtomicInteger(1); // Reserve 1 for smithing_armor_trim

    public static final Comparator<Item> recipeComparator = (i1, i2) -> {
        if (i1.getId() > i2.getId()) {
            return 1;
        } else if (i1.getId() < i2.getId()) {
            return -1;
        } else {
            if (!i1.isNull() && !i2.isNull()) {
                int i = MinecraftNamespaceComparator.compareFNV(i1.getNamespaceId(GameVersion.getLastVersion()), i2.getNamespaceId(GameVersion.getLastVersion()));
                if (i != 0) {
                    return i;
                }
            }
            if (i1.getDamage() > i2.getDamage()) {
                return 1;
            } else if (i1.getDamage() < i2.getDamage()) {
                return -1;
            } else return Integer.compare(i1.getCount(), i2.getCount());
        }
    };

    @SuppressWarnings("unchecked")
    public CraftingManager() {
        MainLogger.getLogger().debug("Loading recipes...");
        this.registerMultiRecipe(new RepairItemRecipe());
        this.registerMultiRecipe(new BookCloningRecipe());
        this.registerMultiRecipe(new MapCloningRecipe());
        this.registerMultiRecipe(new MapUpgradingRecipe());
        this.registerMultiRecipe(new MapExtendingRecipe());
        this.registerMultiRecipe(new BannerAddPatternRecipe());
        this.registerMultiRecipe(new BannerDuplicateRecipe());
        this.registerMultiRecipe(new FireworkRecipe());
        this.registerMultiRecipe(new DecoratedPotRecipe());

        Map<String, Object> root = loadRecipeJson("recipes.json").getRootSection();
        RuntimeItemMapping itemMapping = selectRecipeItemMapping(root);
        Config furnaceXpConfig = loadRecipeJson("recipes/furnace_xp.json");

        for (Map recipe : (List<Map>) root.get("recipes")) {
            try {
                switch (Utils.toInt(recipe.get("type"))) {
                    case 0: // shapeless
                        if ("stonecutter".equals(recipe.get("block"))) {
                            loadStonecutterRecipe(itemMapping, recipe);
                        } else {
                            loadShapelessRecipe(itemMapping, recipe);
                        }
                        break;
                    case 1: // shaped
                        loadShapedRecipe(itemMapping, recipe);
                        break;
                    case 3: // smelting
                        loadSmeltingRecipe(itemMapping, recipe, furnaceXpConfig);
                        break;
                    case 4: // multi (hardcoded)
                        break;
                    case 5: // shulker_box (UserDataShapelessRecipe): shapeless 结构，但需保留输入 NBT
                        loadUserDataShapelessRecipe(itemMapping, recipe);
                        break;
                }
            } catch (Exception e) {
                log.debug("Error while loading recipe: {}", recipe, e);
            }
        }

        // Potion mixes
        for (Map potionMix : (List<Map>) root.get("potionMixes")) {
            RuntimeItemMapping.LegacyEntry legacyEntry;

            legacyEntry = itemMapping.fromIdentifier((String) potionMix.get("inputId"));
            if (legacyEntry == null) {
                log.trace("Unknown potion inputId: {}", potionMix);
                continue;
            }
            int fromPotionId = legacyEntry.getLegacyId();
            int fromPotionMeta = ((Integer) potionMix.get("inputMeta"));
            legacyEntry = itemMapping.fromIdentifier((String) potionMix.get("reagentId"));
            if (legacyEntry == null) {
                log.trace("Unknown potion reagentId: {}", potionMix);
                continue;
            }
            int ingredient = legacyEntry.getLegacyId();
            int ingredientMeta = ((Integer) potionMix.get("reagentMeta"));
            legacyEntry = itemMapping.fromIdentifier((String) potionMix.get("outputId"));
            if (legacyEntry == null) {
                log.trace("Unknown potion outputId: {}", potionMix);
                continue;
            }
            int toPotionId = legacyEntry.getLegacyId();
            int toPotionMeta = ((Integer) potionMix.get("outputMeta"));
            if (fromPotionId == 0 || ingredient == 0 || toPotionId == 0) {
                log.trace("Unknown potion mix: {}", potionMix);
                continue;
            }

            registerBrewingRecipe(new BrewingRecipe(Item.get(fromPotionId, fromPotionMeta), Item.get(ingredient, ingredientMeta), Item.get(toPotionId, toPotionMeta)));
        }

        // Container mixes
        for (Map containerMix : (List<Map>) root.get("containerMixes")) {
            RuntimeItemMapping.LegacyEntry legacyEntry;

            legacyEntry = itemMapping.fromIdentifier((String) containerMix.get("inputId"));
            if (legacyEntry == null) {
                log.trace("Unknown container inputId: {}", containerMix);
                continue;
            }
            int fromItemId = legacyEntry.getLegacyId();
            legacyEntry = itemMapping.fromIdentifier((String) containerMix.get("reagentId"));
            if (legacyEntry == null) {
                log.trace("Unknown container reagentId: {}", containerMix);
                continue;
            }
            int ingredientId = legacyEntry.getLegacyId();
            legacyEntry = itemMapping.fromIdentifier((String) containerMix.get("outputId"));
            if (legacyEntry == null) {
                log.trace("Unknown container outputId: {}", containerMix);
                continue;
            }
            int toItemId = legacyEntry.getLegacyId();
            if (fromItemId == 0 || ingredientId == 0 || toItemId == 0) {
                log.trace("Unknown container mix: {}", containerMix);
                continue;
            }

            registerContainerRecipe(new ContainerRecipe(Item.get(fromItemId), Item.get(ingredientId), Item.get(toItemId)));
        }

        // Smithing recipes
        ConfigSection smithing = loadRecipeJson("smithing.json").getRootSection();
        top:
        for (Map<String, Object> recipe : (List<Map<String, Object>>) smithing.get((Object) "smithing")) {
            String recipeId = (String) recipe.get("id");
            Map<String, Object> first = ((List<Map<String, Object>>) recipe.get("output")).get(0);
            Item item = Item.fromString((String) first.get("id"));
            if (item.isNull()) {
                log.trace("Unknown smithing output: {}", recipe);
                continue;
            }

            List<Item> ingredients = new ArrayList<>();
            for (Map<String, Object> ingredient : ((List<Map<String, Object>>) recipe.get("input"))) {
                Item ingredientItem = Item.fromString((String) ingredient.get("id"));
                if (ingredientItem.isNull()) {
                    log.trace("Unknown smithing input: {}", recipe);
                    continue top;
                }
                ingredients.add(ingredientItem);
            }

            this.registerSmithingRecipe(new SmithingTransformRecipe(recipeId, 0, ingredients, item));
        }

        this.rebuildPacket();
        MainLogger.getLogger().debug("Loaded " + this.recipes.size() + " recipes, " + this.stonecutterRecipes.size() + " stonecutter recipes");
    }

    /**
     * 根据 recipes.json 的 version 字段（dump 时的协议号）选择调色板映射
     * Picks the runtime item mapping from the protocol version recorded in recipes.json
     *
     * @param root recipes.json 根节点 / recipes.json root section
     * @return 匹配的映射 / the matched mapping
     */
    private static RuntimeItemMapping selectRecipeItemMapping(Map<String, Object> root) {
        if (root.get("version") instanceof Number version && version.intValue() >= 0) {
            return RuntimeItems.getMapping(GameVersion.byProtocol(version.intValue(), false));
        }
        return RuntimeItems.getMapping(GameVersion.getLastVersion());
    }

    @SuppressWarnings("unchecked")
    private void loadShapelessRecipe(RuntimeItemMapping itemMapping, Map recipe) {
        if (!"crafting_table".equals(recipe.get("block"))) {
            return;
        }

        Map shapelessOutput = (Map) ((List) recipe.get("output")).get(0);
        top:
        {
            Item outputItem = loadRecipeOutputItem(itemMapping, shapelessOutput);
            if (outputItem == null || outputItem.isNull()) {
                log.trace("Unknown shapeless output: {}", recipe);
                break top;
            }
            List<Map> input = (List<Map>) recipe.get("input");
            List<Item> sorted = new ArrayList<>();

            for (Map<String, Object> ingredient : input) {
                String type = (String) ingredient.get("type");
                if (!"default".equals(type)) {
                    if ("item_tag".equals(type)) {
                        int priority = (int) recipe.getOrDefault("priority", 0);
                        buildShapelessRecipeItemTagOverrides(itemMapping, input, outputItem,
                                (String) recipe.get("id"), priority, (String) ingredient.get("itemTag"), null, null);
                    } else {
                        log.trace("Unknown shapeless ingredient type: {}", recipe);
                    }
                    break top;
                }
                Item inputItem = loadRecipeIngredientItem(itemMapping, ingredient);
                if (inputItem == null || inputItem.isNull()) {
                    log.trace("Unknown shapeless input: {}", recipe);
                    break top;
                }
                sorted.add(inputItem);
            }

            sorted.sort(recipeComparator);

            int priority = (int) recipe.getOrDefault("priority", 0);
            this.registerRecipe(new ShapelessRecipe((String) recipe.get("id"), priority, outputItem, sorted));

            // Inject recipes for flight duration 2 and 3 fireworks
            if (outputItem.getId() == Item.FIREWORKS && outputItem.getCount() == 3) {
                sorted.add(Item.get(Item.GUNPOWDER, 0, 1));
                sorted.sort(recipeComparator);
                ((ItemFirework) outputItem).setFlight(2);
                this.registerRecipe(new ShapelessRecipe(null, 0, outputItem, sorted));

                sorted.add(Item.get(Item.GUNPOWDER, 0, 1));
                sorted.sort(recipeComparator);
                ((ItemFirework) outputItem).setFlight(3);
                this.registerRecipe(new ShapelessRecipe(null, 0, outputItem, sorted));
            }
        }
    }

    /**
     * Loads "shulker_box" (type 5) recipes, wrapped in {@link UserDataShapelessRecipe} to preserve input NBT.
     */
    @SuppressWarnings("unchecked")
    private void loadUserDataShapelessRecipe(RuntimeItemMapping itemMapping, Map recipe) {
        if (!"crafting_table".equals(recipe.get("block"))) {
            return;
        }

        Map outputMap = (Map) ((List) recipe.get("output")).get(0);
        Item outputItem = loadRecipeOutputItem(itemMapping, outputMap);
        if (outputItem == null || outputItem.isNull()) {
            log.trace("Unknown shulker_box recipe output: {}", recipe);
            return;
        }

        List<Map> input = (List<Map>) recipe.get("input");
        List<Item> sorted = new ArrayList<>();
        for (Map<String, Object> ingredient : input) {
            if (!"default".equals(ingredient.get("type"))) {
                log.trace("Unsupported shulker_box ingredient type: {}", recipe);
                return;
            }
            Item inputItem = loadRecipeIngredientItem(itemMapping, ingredient);
            if (inputItem == null || inputItem.isNull()) {
                log.trace("Unknown shulker_box input: {}", recipe);
                return;
            }
            sorted.add(inputItem);
        }
        sorted.sort(recipeComparator);

        int priority = (int) recipe.getOrDefault("priority", 0);
        this.registerRecipe(new UserDataShapelessRecipe((String) recipe.get("id"), priority, outputItem, sorted));
    }

    @SuppressWarnings("unchecked")
    private void loadStonecutterRecipe(RuntimeItemMapping itemMapping, Map recipe) {
        Map outputMap = (Map) ((List) recipe.get("output")).get(0);
        Item outputItem = loadRecipeOutputItem(itemMapping, outputMap);
        if (outputItem == null || outputItem.isNull()) {
            log.trace("Unknown stonecutter output: {}", recipe);
            return;
        }

        List<Map> input = (List<Map>) recipe.get("input");
        if (input.isEmpty()) {
            return;
        }
        Map<String, Object> ingredientMap = input.get(0);
        if (!"default".equals(ingredientMap.get("type"))) {
            log.trace("Unknown stonecutter ingredient type: {}", recipe);
            return;
        }
        Item inputItem = loadRecipeIngredientItem(itemMapping, ingredientMap, true);
        if (inputItem == null || inputItem.isNull()) {
            log.trace("Unknown stonecutter input: {}", recipe);
            return;
        }

        String recipeId = (String) recipe.get("id");
        int priority = (int) recipe.getOrDefault("priority", 0);
        this.registerStonecutterRecipe(new StonecutterRecipe(recipeId, priority, outputItem, inputItem));
    }

    @SuppressWarnings("unchecked")
    private void loadShapedRecipe(RuntimeItemMapping itemMapping, Map recipe) {
        if (!"crafting_table".equals(recipe.get("block"))) {
            return;
        }

        List<Map> outputList = (List<Map>) recipe.get("output");
        Map shapedOutput = outputList.get(0);
        top:
        {
            Item outputItem = loadRecipeOutputItem(itemMapping, shapedOutput);
            if (outputItem == null || outputItem.isNull()) {
                log.trace("Unknown shaped output: {}", recipe);
                break top;
            }

            List<Item> extraOutputs = new ArrayList<>();
            for (int i = 1; i < outputList.size(); i++) {
                Map extraOutput = outputList.get(i);
                Item extraItem = loadRecipeOutputItem(itemMapping, extraOutput);
                if (extraItem != null && !extraItem.isNull()) {
                    extraOutputs.add(extraItem);
                }
            }
            String[] shape = ((List<String>) recipe.get("shape")).toArray(new String[0]);
            Map<Character, Item> ingredients = new CharObjectHashMap<>();
            Map<String, Map<String, Object>> input = (Map) recipe.get("input");

            for (Map.Entry<String, Map<String, Object>> ingredientEntry : input.entrySet()) {
                Item inputItem = null;
                String type = (String) ingredientEntry.getValue().get("type");
                if (!"default".equals(type)) {
                    if ("item_tag".equals(type)) {
                        int priority = (int) recipe.getOrDefault("priority", 0);
                        buildShapedRecipeItemTagOverrides(itemMapping, input, shape, outputItem, extraOutputs,
                                (String) recipe.get("id"), priority, (String) ingredientEntry.getValue().get("itemTag"), null, null);
                    } else if ("complex_alias".equals(type)) {
                        switch ((String) recipe.get("id")) {
                            case "minecraft:painting":
                                inputItem = Item.get(BlockID.WOOL, 0, 1);
                                break;
                            case "minecraft:purpur_stairs":
                                inputItem = Item.get(BlockID.PURPUR_BLOCK, 0, 1);
                                break;
                            case "minecraft:stonecutter":
                                inputItem = Item.get(BlockID.STONE, 0, 1);
                                break;
                            case "minecraft:tnt":
                                inputItem = Item.get(BlockID.SAND, 0, 1);
                                break;
                            // TODO: bedrock allows alternative materials for some trim duplication
                            case "minecraft:dune_armor_trim_smithing_template_duplicate":
                                inputItem = Item.get(BlockID.SANDSTONE, 0, 1);
                                break;
                            case "minecraft:spire_armor_trim_smithing_template_duplicate":
                                inputItem = Item.get(BlockID.PURPUR_BLOCK, 0, 1);
                                break;
                            case "minecraft:tide_armor_trim_smithing_template_duplicate":
                                inputItem = Item.get(BlockID.PRISMARINE, 0, 1);
                                break;
                        }
                        if (inputItem == null) {
                            log.trace("Missing shaped ingredient complex_alias: {}", recipe);
                        }
                    } else {
                        log.trace("Unknown shaped ingredient type: {}", recipe);
                    }
                    if (inputItem == null) {
                        break top;
                    }
                }
                if (inputItem == null) {
                    inputItem = loadRecipeIngredientItem(itemMapping, ingredientEntry.getValue());
                    if (inputItem == null || inputItem.isNull()) {
                        log.trace("Unknown shaped input: {}", recipe);
                        break top;
                    }
                }
                ingredients.put(ingredientEntry.getKey().charAt(0), inputItem);
            }

            int priority = (int) recipe.getOrDefault("priority", 0);
            this.registerRecipe(new ShapedRecipe((String) recipe.get("id"), priority, outputItem, shape, ingredients, extraOutputs));
        }
    }

    private Item loadRecipeOutputItem(RuntimeItemMapping itemMapping, Map<String, Object> itemData) {
        int count = (Integer) itemData.getOrDefault("count", 1);
        String nbt = (String) itemData.get("nbt_b64");
        byte[] nbtBytes = nbt != null ? Base64.getDecoder().decode(nbt) : new byte[0];
        int damage = (int) itemData.getOrDefault("damage", 0);

        Item stringItem = loadStringRecipeItem(itemMapping, itemData, "legacyId", damage, itemData.containsKey("damage"), count, nbtBytes);
        if (stringItem != null) {
            return stringItem;
        }

        RuntimeItemMapping.LegacyEntry legacyEntry = getLegacyEntry(itemMapping, itemData, "legacyId");
        if (legacyEntry == null || legacyEntry.getLegacyId() == 0) {
            return null;
        }
        if (damage == 0) {
            damage = legacyEntry.getDamage();
        }
        return Item.get(legacyEntry.getLegacyId(), damage, count, nbtBytes);
    }

    private Item loadRecipeIngredientItem(RuntimeItemMapping itemMapping, Map<String, Object> itemData) {
        return loadRecipeIngredientItem(itemMapping, itemData, false);
    }

    private Item loadRecipeIngredientItem(RuntimeItemMapping itemMapping, Map<String, Object> itemData, boolean wildcardMetaAsNull) {
        int count = (Integer) itemData.getOrDefault("count", 1);
        int aux = (int) itemData.getOrDefault("auxValue", 0);

        Item stringItem = loadStringRecipeItem(itemMapping, itemData, "itemId", aux, aux != 32767, count, null);
        if (stringItem != null) {
            if (aux == 32767 && stringItem.getId() == Item.STRING_IDENTIFIED_ITEM) {
                stringItem.setDamage(null);
            }
            return stringItem;
        }

        RuntimeItemMapping.LegacyEntry legacyEntry = getLegacyEntry(itemMapping, itemData, "itemId");
        if (legacyEntry == null || legacyEntry.getLegacyId() == 0) {
            return null;
        }
        if (aux == 32767) {
            if (legacyEntry.isHasDamage()) {
                aux = legacyEntry.getDamage();
            } else if (wildcardMetaAsNull) {
                return Item.get(legacyEntry.getLegacyId(), null, count);
            } else {
                aux = -1;
            }
        } else if (aux == 0) {
            aux = legacyEntry.getDamage();
        }
        return Item.get(legacyEntry.getLegacyId(), aux, count);
    }

    private Item loadStringRecipeItem(RuntimeItemMapping itemMapping, Map<String, Object> itemData, String runtimeIdKey, int damage, boolean hasExplicitDamage, int count, byte[] nbtBytes) {
        String identifier = (String) itemData.get("id");
        boolean explicitIdentifier = identifier != null;
        if (identifier == null && itemData.get(runtimeIdKey) instanceof Number runtimeId) {
            identifier = itemMapping.getNamespacedIdByNetworkId(runtimeId.intValue());
        }
        if (identifier == null) {
            return null;
        }

        Item item = Item.fromString(identifier);
        if (item.getId() != Item.STRING_IDENTIFIED_ITEM && (!explicitIdentifier || item.isNull())) {
            return null;
        }
        if (hasExplicitDamage) {
            item.setDamage(damage);
        }
        item.setCount(count);
        if (nbtBytes != null) {
            item.setCompoundTag(nbtBytes);
        }
        return item;
    }

    private RuntimeItemMapping.LegacyEntry getLegacyEntry(RuntimeItemMapping itemMapping, Map<String, Object> itemData, String runtimeIdKey) {
        try {
            return itemMapping.fromRuntime((int) itemData.get(runtimeIdKey));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private Item loadRecipeTagItem(RuntimeItemMapping itemMapping, String identifier, int count) {
        Item stringItem = Item.fromString(identifier);
        if (stringItem.getId() == Item.STRING_IDENTIFIED_ITEM) {
            stringItem.setCount(count);
            return stringItem;
        }

        RuntimeItemMapping.LegacyEntry legacyEntry = itemMapping.fromIdentifier(identifier);
        if (legacyEntry == null || legacyEntry.getLegacyId() == 0) {
            return null;
        }
        return Item.get(legacyEntry.getLegacyId(), legacyEntry.getDamage(), count);
    }

    private static int getExpandableLegacyId(Item item) {
        int id = item.getId();
        return needExpandLegacy(id) ? id : 0;
    }

    @SuppressWarnings("unchecked")
    private void loadSmeltingRecipe(RuntimeItemMapping itemMapping, Map recipe, Config furnaceXpConfig) {
        String smeltingBlock = (String) recipe.get("block");
        if (!"furnace".equals(smeltingBlock) && !"blast_furnace".equals(smeltingBlock) && !"smoker".equals(smeltingBlock) && !"campfire".equals(smeltingBlock)) {
            return;
        }

        Map input = (Map) recipe.get("input");
        Map output = (Map) recipe.get("output");

        Item inputItem = Item.fromString((String) input.get("id"));
        Item outputItem = Item.fromString((String) output.get("id"));

        if (inputItem.isNull() || outputItem.isNull()) {
            log.trace("Unknown smelting recipe: {}", recipe);
            return;
        }

        if (input.containsKey("damage")) {
            // 通配标记 -1/32767 沿用标识符解析出的变体，不覆盖成 0。
            // A wildcard marker -1/32767 keeps the variant resolved from the identifier instead of collapsing to 0.
            int inputDamage = ((Number) input.get("damage")).intValue();
            if (inputDamage != 32767 && inputDamage != -1) {
                inputItem.setDamage(inputDamage);
            }
        }

        if (output.containsKey("damage")) {
            int outputDamage = ((Number) output.get("damage")).intValue();
            if (outputDamage != 32767 && outputDamage != -1) {
                outputItem.setDamage(outputDamage);
            }
        }

        inputItem.setCount((Integer) input.getOrDefault("count", 1));
        outputItem.setCount((Integer) output.getOrDefault("count", 1));

        switch (smeltingBlock) {
            case "furnace": {
                FurnaceRecipe furnaceRecipe = new FurnaceRecipe(outputItem, inputItem);
                double xp = furnaceXpConfig.getDouble(inputItem.getNamespaceId() + ":" + inputItem.getDamage(), 0d);
                if (xp != 0) {
                    this.setRecipeXp(furnaceRecipe, xp);
                }
                this.registerRecipe(furnaceRecipe);
                break;
            }
            case "blast_furnace": {
                BlastFurnaceRecipe furnaceRecipe = new BlastFurnaceRecipe(outputItem, inputItem);
                double xp = furnaceXpConfig.getDouble(inputItem.getNamespaceId() + ":" + inputItem.getDamage(), 0d);
                if (xp != 0) {
                    this.setRecipeXp(furnaceRecipe, xp);
                }
                this.registerRecipe(furnaceRecipe);
                break;
            }
            case "smoker": {
                SmokerRecipe furnaceRecipe = new SmokerRecipe(outputItem, inputItem);
                double xp = furnaceXpConfig.getDouble(inputItem.getNamespaceId() + ":" + inputItem.getDamage(), 0d);
                if (xp != 0) {
                    this.setRecipeXp(furnaceRecipe, xp);
                }
                this.registerRecipe(furnaceRecipe);
                break;
            }
            case "campfire":
                this.registerRecipe(new CampfireRecipe(outputItem, inputItem));
                break;
        }
    }

    private static boolean needExpandLegacy(int id) {
        return id == BlockID.WOOL || id == BlockID.STONE || id == BlockID.PLANKS || id == BlockID.WOODEN_SLAB || id == ItemID.COAL;
    }

    @SuppressWarnings("unchecked")
    private void buildShapelessRecipeItemTagOverrides(RuntimeItemMapping itemMapping, List<Map> input, Item outputItem,
                                                      String recipeId, int priority, String toReplaceTag,
                                                      String replaceOtherTagKey, String replaceOtherTagValue) {
        Set<String> tags = ItemTag.getItemSet(toReplaceTag);
        if (tags.isEmpty()) {
            log.trace("Unknown item tag: {}", toReplaceTag);
            return;
        }

        top:
        for (String material : tags) {
            List<Item> sorted = new ArrayList<>();
            int expandLegacy = 0;

            for (Map<String, Object> ingredient : input) {
                Item inputItem;
                String type = (String) ingredient.get("type");

                if (!"default".equals(type)) {
                    if ("item_tag".equals(type)) {
                        String itemTag = (String) ingredient.get("itemTag");
                        if (!itemTag.equals(toReplaceTag)) {
                            if (itemTag.equals(replaceOtherTagKey)) {
                                inputItem = loadRecipeTagItem(itemMapping, replaceOtherTagValue, (Integer) ingredient.getOrDefault("count", 1));
                                if (inputItem == null || inputItem.isNull()) {
                                    log.trace("Unknown multi item tag input: {}", replaceOtherTagValue);
                                    continue top;
                                }
                                int expandableLegacyId = getExpandableLegacyId(inputItem);
                                if (expandableLegacyId != 0) {
                                    expandLegacy = expandableLegacyId;
                                }
                            } else {
                                buildShapelessRecipeItemTagOverrides(itemMapping, input, outputItem, recipeId, priority,
                                        itemTag, toReplaceTag, material);
                                continue top;
                            }
                        } else {
                            inputItem = loadRecipeTagItem(itemMapping, material, (Integer) ingredient.getOrDefault("count", 1));
                            if (inputItem == null || inputItem.isNull()) {
                                log.trace("Unknown item tag input: {}", material);
                                continue top;
                            }
                            int expandableLegacyId = getExpandableLegacyId(inputItem);
                            if (expandableLegacyId != 0) {
                                expandLegacy = expandableLegacyId;
                            }
                        }
                    } else {
                        log.trace("Unsupported shapeless ingredient type: {}", type);
                        continue top;
                    }
                } else {
                    inputItem = loadRecipeIngredientItem(itemMapping, ingredient);
                    if (inputItem == null || inputItem.isNull()) {
                        log.trace("Unknown shapeless input: {}", input);
                        continue top;
                    }
                }

                sorted.add(inputItem);
            }

            sorted.sort(recipeComparator);

            if (expandLegacy != 0) {
                int lastMeta = expandLegacy == ItemID.COAL ? 1 : expandLegacy == BlockID.PLANKS || expandLegacy == BlockID.WOODEN_SLAB ? 5 : expandLegacy == BlockID.STONE ? 6 : 15;
                for (int meta = 0; meta <= lastMeta; meta++) {
                    for (Item item : sorted) {
                        if (item.getId() == expandLegacy) {
                            item.setDamage(meta);
                        }
                    }
                    this.registerRecipe(new ShapelessRecipe(recipeIdForTagExpansion(recipeId, sorted), priority,
                            outputItem, sorted));
                }
            } else {
                this.registerRecipe(new ShapelessRecipe(recipeIdForTagExpansion(recipeId, sorted), priority,
                        outputItem, sorted));
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void buildShapedRecipeItemTagOverrides(RuntimeItemMapping itemMapping, Map<String, Map<String, Object>> input,
                                                   String[] shape, Item outputItem, List<Item> extraOutputs,
                                                   String recipeId, int priority, String toReplaceTag,
                                                   String replaceOtherTagKey, String replaceOtherTagValue) {
        Set<String> tags = ItemTag.getItemSet(toReplaceTag);
        if (tags.isEmpty()) {
            log.trace("Unknown item tag: {}", toReplaceTag);
            return;
        }

        top:
        for (String material : tags) {
            Map<Character, Item> ingredients = new CharObjectHashMap<>();
            int expandLegacy = 0;

            for (Map.Entry<String, Map<String, Object>> ingredientEntry : input.entrySet()) {
                Item inputItem;
                String type = (String) ingredientEntry.getValue().get("type");

                if (!"default".equals(type)) {
                    if ("item_tag".equals(type)) {
                        String itemTag = (String) ingredientEntry.getValue().get("itemTag");
                        if (!itemTag.equals(toReplaceTag)) {
                            if (itemTag.equals(replaceOtherTagKey)) {
                                inputItem = loadRecipeTagItem(itemMapping, replaceOtherTagValue, (Integer) ingredientEntry.getValue().getOrDefault("count", 1));
                                if (inputItem == null || inputItem.isNull()) {
                                    log.trace("Unknown multi item tag input: {}", replaceOtherTagValue);
                                    continue top;
                                }
                                int expandableLegacyId = getExpandableLegacyId(inputItem);
                                if (expandableLegacyId != 0) {
                                    expandLegacy = expandableLegacyId;
                                }
                            } else {
                                buildShapedRecipeItemTagOverrides(itemMapping, input, shape, outputItem, extraOutputs,
                                        recipeId, priority, itemTag, toReplaceTag, material);
                                continue top;
                            }
                        } else {
                            inputItem = loadRecipeTagItem(itemMapping, material, (Integer) ingredientEntry.getValue().getOrDefault("count", 1));
                            if (inputItem == null || inputItem.isNull()) {
                                log.trace("Unknown item tag input: {}", material);
                                continue top;
                            }
                            int expandableLegacyId = getExpandableLegacyId(inputItem);
                            if (expandableLegacyId != 0) {
                                expandLegacy = expandableLegacyId;
                            }
                        }
                    } else {
                        log.trace("Unsupported shaped ingredient type: {}", type);
                        continue top;
                    }
                } else {
                    inputItem = loadRecipeIngredientItem(itemMapping, ingredientEntry.getValue());
                    if (inputItem == null || inputItem.isNull()) {
                        log.trace("Unknown shaped input: {}", input);
                        continue top;
                    }
                }

                ingredients.put(ingredientEntry.getKey().charAt(0), inputItem);
            }

            if (expandLegacy != 0) {
                int lastMeta = expandLegacy == ItemID.COAL ? 1 : expandLegacy == BlockID.PLANKS || expandLegacy == BlockID.WOODEN_SLAB ? 5 : expandLegacy == BlockID.STONE ? 6 : 15;
                for (int meta = 0; meta <= lastMeta; meta++) {
                    for (Item item : ingredients.values()) {
                        if (item.getId() == expandLegacy) {
                            item.setDamage(meta);
                        }
                    }
                    this.registerRecipe(new ShapedRecipe(recipeIdForTagExpansion(recipeId, ingredients.values()),
                            priority, outputItem, shape, ingredients, extraOutputs));
                }
            } else {
                this.registerRecipe(new ShapedRecipe(recipeIdForTagExpansion(recipeId, ingredients.values()),
                        priority, outputItem, shape, ingredients, extraOutputs));
            }
        }
    }

    private static String recipeIdForTagExpansion(String recipeId, Collection<Item> ingredients) {
        if (recipeId == null) {
            return null;
        }
        StringJoiner suffix = new StringJoiner("_", recipeId + "_from_", "");
        ingredients.stream()
                .map(CraftingManager::recipeIdIngredientName)
                .distinct()
                .sorted()
                .forEach(suffix::add);
        return suffix.toString();
    }

    private static String recipeIdIngredientName(Item item) {
        String namespaceId = item.getNamespaceId(GameVersion.getLastVersion());
        int colon = namespaceId.indexOf(':');
        String name = colon >= 0 ? namespaceId.substring(colon + 1) : namespaceId;
        int meta = item.getDamage();
        return meta == 0 ? name : name + "_" + meta;
    }

    private BatchPacket packetFor(GameVersion gameVersion) {
        int protocol = gameVersion.getProtocol();
        CraftingDataPacket pk = new CraftingDataPacket();
        pk.protocol = protocol;
        pk.gameVersion = gameVersion;
        // 快照一次：多趟下发须基于同一配方集合，且与插件并发 register/unregister 隔离
        // Single snapshot: multi-pass emission must see one recipe set, isolated from concurrent register/unregister
        java.util.List<Recipe> snapshot;
        synchronized (this.recipes) {
            snapshot = new java.util.ArrayList<>(this.recipes);
        }
        // 1.1.x：熔炉条目前置，合成按 有序变体 → 有序基础 → 无序变体 → 无序基础 下发；
        // 交错或熔炉靠后会崩背包。现代协议保持原顺序。
        // 1.1.x sends furnace first, then shaped/shapeless variants before basics; interleaving or
        // trailing furnace entries crashes the inventory. Modern protocols keep the original order.
        boolean legacyVariantOrder = protocol < ProtocolInfo.v1_2_0;
        if (legacyVariantOrder) {
            this.addFurnaceRecipes(pk, gameVersion);
        }
        int recipesPasses = legacyVariantOrder ? 4 : 1;
        for (int pass = 0; pass < recipesPasses; pass++) {
            boolean shapedPass = !legacyVariantOrder || pass < 2;
            boolean variantPass = !legacyVariantOrder || pass % 2 == 0;
            for (Recipe recipe : snapshot) {
                if (legacyVariantOrder) {
                    if ((recipe instanceof ShapedRecipe) != shapedPass) {
                        continue;
                    }
                    if (isLegacy113VariantRecipe(recipe) != variantPass) {
                        continue;
                    }
                }
                if (recipe instanceof ShapedRecipe shapedRecipe) {
                    boolean isSupported = true;
                    for (Item item : shapedRecipe.getAllResults()) {
                        if (!item.isSupportedOn(gameVersion)) {
                            isSupported = false;
                            break;
                        }
                    }
                    if (isSupported) {
                        for (Item ingredient : shapedRecipe.getIngredientList()) {
                            if (!ingredient.isSupportedOn(gameVersion)) {
                                isSupported = false;
                                break;
                            }
                        }
                    }
                    if (isSupported && !legacy113FireworkRecipe(gameVersion, shapedRecipe.getAllResults())
                            && !legacy113TippedArrowRecipe(gameVersion, shapedRecipe.getAllResults())) {
                        pk.addShapedRecipe(shapedRecipe);
                    }
                } else if (recipe instanceof ShapelessRecipe shapelessRecipe) {
                    boolean isSupported = true;
                    if (!shapelessRecipe.getResult().isSupportedOn(gameVersion)) {
                        isSupported = false;
                    }
                    if (isSupported) {
                        for (Item ingredient : shapelessRecipe.getIngredientList()) {
                            if (!ingredient.isSupportedOn(gameVersion)) {
                                isSupported = false;
                                break;
                            }
                        }
                    }
                    if (isSupported && !legacy113FireworkRecipe(gameVersion, java.util.Collections.singletonList(shapelessRecipe.getResult()))
                            && !legacy113TippedArrowRecipe(gameVersion, java.util.Collections.singletonList(shapelessRecipe.getResult()))) {
                        pk.addShapelessRecipe(shapelessRecipe);
                    }
                }
            }
        }
        if (protocol >= ProtocolInfo.v1_20_0_23) {
            for (SmithingRecipe recipe : this.getSmithingRecipes().values()) {
                if (recipe.getIngredient().isSupportedOn(gameVersion)
                        && recipe.getEquipment().isSupportedOn(gameVersion)
                        && recipe.getTemplate().isSupportedOn(gameVersion)
                        && recipe.getResult().isSupportedOn(gameVersion)) {
                    pk.addShapelessRecipe(recipe);
                }
            }
        }
        for (StonecutterRecipe recipe : this.getStonecutterRecipes()) {
            if (recipe.getIngredient().isSupportedOn(gameVersion) && recipe.getResult().isSupportedOn(gameVersion)) {
                pk.addStonecutterRecipe(recipe);
            }
        }
        //TODO Fix 1.10.0 - 1.14.0 client crash
        if (!legacyVariantOrder && (protocol < ProtocolInfo.v1_10_0 || protocol > ProtocolInfo.v1_13_0)) {
            this.addFurnaceRecipes(pk, gameVersion);
        }
        if (protocol >= ProtocolInfo.v1_13_0) {
            for (BrewingRecipe recipe : this.getBrewingRecipes().values()) {
                if (recipe.getIngredient().isSupportedOn(gameVersion)
                        && recipe.getInput().isSupportedOn(gameVersion)
                        && recipe.getResult().isSupportedOn(gameVersion)) {
                    pk.addBrewingRecipe(recipe);
                }
            }
            for (ContainerRecipe recipe : this.getContainerRecipes().values()) {
                if (recipe.getIngredient().isSupportedOn(gameVersion)
                        && recipe.getInput().isSupportedOn(gameVersion)
                        && recipe.getResult().isSupportedOn(gameVersion)) {
                    pk.addContainerRecipe(recipe);
                }
            }
            if (protocol >= ProtocolInfo.v1_16_0) {
                for (MultiRecipe recipe : this.getMultiRecipes().values()) {
                    if (recipe.isSupportedOn(gameVersion)) {
                        pk.addMultiRecipe(recipe);
                    }
                }
            }
        }
        // 1.1.x 参考实现首次下发用 false，保留客户端内置配方。
        // 1.1.x reference implementations send false to keep the client's built-in recipes.
        pk.cleanRecipes = protocol >= ProtocolInfo.v1_2_0;
        pk.tryEncode();
        return pk.compress(Deflater.BEST_COMPRESSION);
    }

    /**
     * 1.1.5 渲染烟花结果时读取 Fireworks NBT，配方结果没有 NBT 会崩，旧协议不下发。
     * 1.1.5 reads Fireworks NBT when rendering results, which recipe results lack; skip on legacy.
     */
    private static boolean legacy113FireworkRecipe(GameVersion gameVersion, Collection<Item> results) {
        if (gameVersion.getProtocol() >= ProtocolInfo.v1_2_0) {
            return false;
        }
        for (Item item : results) {
            if (item != null && (item.getId() == Item.FIREWORKS || item.getId() == Item.FIREWORKSCHARGE)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 材料或产物带非 0、非通配 damage 的配方；1.1.x 必须先发这类再发基础配方。
     * Recipes whose ingredients or results carry a real damage value; legacy must send these first.
     */
    private static boolean isLegacy113VariantRecipe(Recipe recipe) {
        if (recipe instanceof ShapedRecipe shapedRecipe) {
            return hasLegacy113AuxVariant(shapedRecipe.getAllResults())
                    || hasLegacy113AuxVariant(shapedRecipe.getIngredientList());
        }
        if (recipe instanceof ShapelessRecipe shapelessRecipe) {
            return hasLegacy113AuxVariant(java.util.Collections.singletonList(shapelessRecipe.getResult()))
                    || hasLegacy113AuxVariant(shapelessRecipe.getIngredientList());
        }
        return false;
    }

    private static boolean hasLegacy113AuxVariant(Collection<Item> items) {
        for (Item item : items) {
            if (item == null) {
                continue;
            }
            int damage = item.getDamage();
            if (damage > 0 && damage != 0x7fff) {
                return true;
            }
        }
        return false;
    }

    /**
     * 1.1.5 用结果 damage 查药水表，查不到会空指针，旧协议不下发带 damage 的箭配方。
     * 1.1.5 resolves arrow icons through its potion table and null-dereferences on unknown potions.
     */
    private static boolean legacy113TippedArrowRecipe(GameVersion gameVersion, Collection<Item> results) {
        if (gameVersion.getProtocol() >= ProtocolInfo.v1_2_0) {
            return false;
        }
        for (Item item : results) {
            if (item != null && item.getId() == Item.ARROW && item.getDamage() > 0) {
                return true;
            }
        }
        return false;
    }

    private void addFurnaceRecipes(CraftingDataPacket pk, GameVersion gameVersion) {
        for (FurnaceRecipe recipe : this.getFurnaceRecipes().values()) {
            if (recipe.getInput().isSupportedOn(gameVersion) && recipe.getResult().isSupportedOn(gameVersion)) {
                pk.addFurnaceRecipe(recipe);
            }
        }
        for (BlastFurnaceRecipe recipe : this.getBlastFurnaceRecipes().values()) {
            if (recipe.getInput().isSupportedOn(gameVersion) && recipe.getResult().isSupportedOn(gameVersion)) {
                pk.addFurnaceRecipe(recipe);
            }
        }
        for (SmokerRecipe recipe : this.getSmokerRecipes().values()) {
            if (recipe.getInput().isSupportedOn(gameVersion) && recipe.getResult().isSupportedOn(gameVersion)) {
                pk.addFurnaceRecipe(recipe);
            }
        }
    }

    public void rebuildPacket() {
        //TODO Multiversion 添加新版本支持时修改这里
        packet2225 = null;
        packet2193 = null;
        packet2168 = null;
        packet1001 = null;
        packet975 = null;
        packet944 = null;
        packet924 = null;
        packet898 = null;
        packet859 = null;
        packet844 = null;
        packet827 = null;
        packet818 = null;
        packet800 = null;
        packet776 = null;
        packet766 = null;
        packet748 = null;
        packet729 = null;
        packet712 = null;
        packet685 = null;
        packet671 = null;
        packet662 = null;
        packet649 = null;
        packet630 = null;
        packet622 = null;
        packet618 = null;
        packet594 = null;
        packet589 = null;
        packet582 = null;
        packet575 = null;
        packet567 = null;
        packet560 = null;
        packet554 = null;
        packet544 = null;
        packet527 = null;
        packet503 = null;
        packet486 = null;
        packet471 = null;
        packet465 = null;
        packet448 = null;
        packet440 = null;
        packet431 = null;
        packet419 = null;
        packet407 = null;
        packet388 = null;
        packet361 = null;
        packet354 = null;
        packet340 = null;
        packet313 = null;
        packet113 = null;

        packet_netease_630 = null;
        packet_netease_686 = null;
        packet_netease_766 = null;
        packet_netease_819 = null;
        packet_netease_860 = null;
        packet_netease_898 = null;

        this.getCachedPacket(GameVersion.getLastVersion()); // 缓存当前协议版本的数据包
        this.getCachedPacket(GameVersion.getLastNetEaseVersion());
    }

    @Deprecated
    public BatchPacket getCachedPacket(int protocol) {
        return getCachedPacket(GameVersion.byProtocol(protocol, Server.getInstance().onlyNetEaseMode));
    }

    /**
     * 获取缓存的数据包，根据不同的协议版本返回对应的数据包实例。<br/>
     * 该方法通过检查协议版本号，选择合适的缓存数据包。如果缓存中没有对应的数据包，则创建一个新的并缓存起来。<br/>
     * Get cached data packet based on the protocol version.<br/>
     * Choose the appropriate cached data packet based on the protocol version. If no cached data packet is found, create a new one and cache it.
     *
     * @param gameVersion 协议版本号，用于确定使用哪个缓存的数据包 <br/>
     *                 Protocol version used to determine which cached data packet to use
     * @return 返回对应协议版本的缓存数据包，如果没有找到对应的缓存，则返回null <br/>
     * Return the cached data packet for the specified protocol version, or null if no cached data packet is found
     */
    public BatchPacket getCachedPacket(GameVersion gameVersion) {
        //TODO Multiversion 添加新版本支持时修改这里
        int protocol = gameVersion.getProtocol();

        if (gameVersion.isNetEase()) {
            if (protocol >= GameVersion.V1_21_130_NETEASE.getProtocol()) {
                if (packet_netease_898 == null) {
                    packet_netease_898 = this.packetFor(GameVersion.V1_21_130_NETEASE);
                }
                return packet_netease_898;
            } else if (protocol >= GameVersion.V1_21_124_NETEASE.getProtocol()) {
                if (packet_netease_860 == null) {
                    packet_netease_860 = this.packetFor(GameVersion.V1_21_124_NETEASE);
                }
                return packet_netease_860;
            } else if (protocol >= GameVersion.V1_21_93_NETEASE.getProtocol()) {
                if (packet_netease_819 == null) {
                    packet_netease_819 = this.packetFor(GameVersion.V1_21_93_NETEASE);
                }
                return packet_netease_819;
            } else if (protocol >= GameVersion.V1_21_50_NETEASE.getProtocol()) {
                if (packet_netease_766 == null) {
                    packet_netease_766 = this.packetFor(GameVersion.V1_21_50_NETEASE);
                }
                return packet_netease_766;
            } else if (protocol >= GameVersion.V1_21_2_NETEASE.getProtocol()) {
                if (packet_netease_686 == null) {
                    packet_netease_686 = this.packetFor(GameVersion.V1_21_2_NETEASE);
                }
                return packet_netease_686;
            } else if (protocol >= GameVersion.V1_20_50_NETEASE.getProtocol()) {
                if (packet_netease_630 == null) {
                    packet_netease_630 = this.packetFor(GameVersion.V1_20_50_NETEASE);
                }
                return packet_netease_630;
            }
        }

        if (protocol >= GameVersion.V1_26_60.getProtocol()) {
            if (packet2225 == null) {
                packet2225 = packetFor(GameVersion.V1_26_60);
            }
            return packet2225;
        } else if (protocol >= GameVersion.V1_26_50_27.getProtocol()) {
            if (packet2193 == null) {
                packet2193 = packetFor(GameVersion.V1_26_50);
            }
            return packet2193;
        } else if (protocol >= GameVersion.V1_26_40.getProtocol()) {
            if (packet2168 == null) {
                packet2168 = packetFor(GameVersion.V1_26_40);
            }
            return packet2168;
        } else if (protocol >= GameVersion.V1_26_30.getProtocol()) {
            if (packet1001 == null) {
                packet1001 = packetFor(GameVersion.V1_26_30);
            }
            return packet1001;
        } else if (protocol >= GameVersion.V1_26_20_26.getProtocol()) {
            if (packet975 == null) {
                packet975 = packetFor(GameVersion.V1_26_20);
            }
            return packet975;
        } else if (protocol >= GameVersion.V1_26_10.getProtocol()) {
            if (packet944 == null) {
                packet944 = packetFor(GameVersion.V1_26_10);
            }
            return packet944;
        } else if (protocol >= GameVersion.V1_26_0.getProtocol()) {
            if (packet924 == null) {
                packet924 = packetFor(GameVersion.V1_26_0);
            }
            return packet924;
        } else if (protocol >= GameVersion.V1_21_130_28.getProtocol()) {
            if (packet898 == null) {
                packet898 = packetFor(GameVersion.V1_21_130);
            }
            return packet898;
        } else if (protocol >= GameVersion.V1_21_120.getProtocol()) {
            if (packet859 == null) {
                packet859 = packetFor(GameVersion.V1_21_120);
            }
            return packet859;
        } else if (protocol >= GameVersion.V1_21_110_26.getProtocol()) {
            if (packet844 == null) {
                packet844 = packetFor(GameVersion.V1_21_111);
            }
            return packet844;
        } else if (protocol >= GameVersion.V1_21_100.getProtocol()) {
            if (packet827 == null) {
                packet827 = packetFor(GameVersion.V1_21_100);
            }
            return packet827;
        } else if (protocol >= ProtocolInfo.v1_21_90) {
            if (packet818 == null) {
                packet818 = packetFor(GameVersion.V1_21_90);
            }
            return packet818;
        } else if (protocol >= ProtocolInfo.v1_21_80) {
            if (packet800 == null) {
                packet800 = packetFor(GameVersion.V1_21_80);
            }
            return packet800;
        } else if (protocol >= ProtocolInfo.v1_21_60) {
            if (packet776 == null) {
                packet776 = packetFor(GameVersion.V1_21_60);
            }
            return packet776;
        } else if (protocol >= ProtocolInfo.v1_21_50_26) {
            if (packet766 == null) {
                packet766 = packetFor(GameVersion.V1_21_50);
            }
            return packet766;
        } else if (protocol >= ProtocolInfo.v1_21_40) {
            if (packet748 == null) {
                packet748 = packetFor(GameVersion.V1_21_40);
            }
            return packet748;
        } else if (protocol >= ProtocolInfo.v1_21_30) {
            if (packet729 == null) {
                packet729 = packetFor(GameVersion.V1_21_30);
            }
            return packet729;
        } else if (protocol >= ProtocolInfo.v1_21_20) {
            if (packet712 == null) {
                packet712 = packetFor(GameVersion.V1_21_20);
            }
            return packet712;
        } else if (protocol >= ProtocolInfo.v1_21_0) {
            if (packet685 == null) {
                packet685 = packetFor(GameVersion.V1_21_0);
            }
            return packet685;
        } else if (protocol >= ProtocolInfo.v1_20_80) {
            if (packet671 == null) {
                packet671 = packetFor(GameVersion.V1_20_80);
            }
            return packet671;
        } else if (protocol >= ProtocolInfo.v1_20_70) {
            if (packet662 == null) {
                packet662 = packetFor(GameVersion.V1_20_70);
            }
            return packet662;
        } else if (protocol >= ProtocolInfo.v1_20_60) {
            if (packet649 == null) {
                packet649 = packetFor(GameVersion.V1_20_60);
            }
            return packet649;
        } else if (protocol >= ProtocolInfo.v1_20_50) {
            if (packet630 == null) {
                packet630 = packetFor(GameVersion.V1_20_50);
            }
            return packet630;
        } else if (protocol >= ProtocolInfo.v1_20_40) {
            if (packet622 == null) {
                packet622 = packetFor(GameVersion.V1_20_40);
            }
            return packet622;
        } else if (protocol >= ProtocolInfo.v1_20_30_24) {
            if (packet618 == null) {
                packet618 = packetFor(GameVersion.V1_20_30);
            }
            return packet618;
        } else if (protocol >= ProtocolInfo.v1_20_10_21) {
            if (packet594 == null) {
                packet594 = packetFor(GameVersion.V1_20_10);
            }
            return packet594;
        } else if (protocol >= ProtocolInfo.v1_20_0_23) {
            if (packet589 == null) {
                packet589 = packetFor(GameVersion.V1_20_0);
            }
            return packet589;
        } else if (protocol >= ProtocolInfo.v1_19_80) {
            if (packet582 == null) {
                packet582 = packetFor(GameVersion.V1_19_80);
            }
            return packet582;
        } else if (protocol >= ProtocolInfo.v1_19_70_24) {
            if (packet575 == null) {
                packet575 = packetFor(GameVersion.V1_19_70);
            }
            return packet575;
        } else if (protocol >= ProtocolInfo.v1_19_60) {
            if (packet567 == null) {
                packet567 = packetFor(GameVersion.V1_19_60);
            }
            return packet567;
        } else if (protocol >= ProtocolInfo.v1_19_50_20) {
            if (packet560 == null) {
                packet560 = packetFor(GameVersion.V1_19_50);
            }
            return packet560;
        } else if (protocol >= ProtocolInfo.v1_19_30_23) {
            if (packet554 == null) {
                packet554 = packetFor(GameVersion.V1_19_30);
            }
            return packet554;
        } else if (protocol >= ProtocolInfo.v1_19_20) {
            if (packet544 == null) {
                packet544 = packetFor(GameVersion.V1_19_20);
            }
            return packet544;
        } else if (protocol >= ProtocolInfo.v1_19_0_29) {
            if (packet527 == null) {
                packet527 = packetFor(GameVersion.V1_19_0);
            }
            return packet527;
        } else if (protocol >= ProtocolInfo.v1_18_30) {
            if (packet503 == null) {
                packet503 = packetFor(GameVersion.V1_18_30);
            }
            return packet503;
        } else if (protocol >= ProtocolInfo.v1_18_10_26) {
            if (packet486 == null) {
                packet486 = packetFor(GameVersion.V1_18_10);
            }
            return packet486;
        } else if (protocol >= ProtocolInfo.v1_17_40) {
            if (packet471 == null) {
                packet471 = packetFor(GameVersion.V1_17_40);
            }
            return packet471;
        } else if (protocol >= ProtocolInfo.v1_17_30) {
            if (packet465 == null) {
                packet465 = packetFor(GameVersion.V1_17_30);
            }
            return packet465;
        } else if (protocol >= ProtocolInfo.v1_17_10) {
            if (packet448 == null) {
                packet448 = packetFor(GameVersion.V1_17_10);
            }
            return packet448;
        } else if (protocol >= ProtocolInfo.v1_17_0) {
            if (packet440 == null) {
                packet440 = packetFor(GameVersion.V1_17_0);
            }
            return packet440;
        } else if (protocol >= ProtocolInfo.v1_16_220) {
            if (packet431 == null) {
                packet431 = packetFor(GameVersion.V1_16_220);
            }
            return packet431;
        } else if (protocol >= ProtocolInfo.v1_16_100) {
            if (packet419 == null) {
                packet419 = packetFor(GameVersion.V1_16_100);
            }
            return packet419;
        } else if (protocol >= ProtocolInfo.v1_16_0) {
            if (packet407 == null) {
                packet407 = packetFor(GameVersion.V1_16_0);
            }
            return packet407;
        } else if (protocol >= ProtocolInfo.v1_13_0) {
            if (packet388 == null) {
                packet388 = packetFor(GameVersion.V1_13_0);
            }
            return packet388;
        } else if (protocol == ProtocolInfo.v1_12_0) {
            if (packet361 == null) {
                packet361 = packetFor(GameVersion.V1_12_0);
            }
            return packet361;
        } else if (protocol == ProtocolInfo.v1_11_0) {
            if (packet354 == null) {
                packet354 = packetFor(GameVersion.V1_11_0);
            }
            return packet354;
        } else if (protocol == ProtocolInfo.v1_10_0) {
            if (packet340 == null) {
                packet340 = packetFor(GameVersion.V1_10_0);
            }
            return packet340;
        } else if (protocol == ProtocolInfo.v1_9_0 || protocol == ProtocolInfo.v1_8_0 || protocol == ProtocolInfo.v1_7_0) { // these should work just fine
            if (packet313 == null) {
                packet313 = packetFor(GameVersion.V1_8_0);
            }
            return packet313;
        } else if (protocol == ProtocolInfo.v1_1_0) {
            if (packet113 == null) {
                packet113 = packetFor(GameVersion.V1_1_0);
            }
            return packet113;
        }
        return null;
    }

    public Map<UUID, SmithingRecipe> getSmithingRecipes() {
        return smithingRecipes;
    }

    public List<StonecutterRecipe> getStonecutterRecipes() {
        return stonecutterRecipes;
    }

    @Deprecated
    public Map<UUID, SmithingRecipe> getSmithingRecipes(int protocol) {
        return this.getSmithingRecipes();
    }

    /**
     * 返回内部配方表的活引用（master 语义）。集合为 CLD，无锁迭代弱一致安全；
     * 需要跨多次操作的一致快照时仍建议持 {@code synchronized (recipes)}。
     * <p>
     * Returns the live recipe collection (master semantics). It is a CLD whose
     * lock-free iteration is weakly consistent; hold {@code synchronized (recipes)}
     * only when a consistent snapshot across several operations is required.
     */
    public Collection<Recipe> getRecipes() {
        return this.recipes;
    }

    @Deprecated
    public Collection<Recipe> getRecipes(int protocol) {
        return this.recipes;
    }

    public Map<Integer, FurnaceRecipe> getFurnaceRecipes() {
        return this.furnaceRecipes;
    }

    @Deprecated
    public Map<Integer, FurnaceRecipe> getFurnaceRecipes(int protocol) {
        return this.furnaceRecipes;
    }

    public Map<Integer, BlastFurnaceRecipe> getBlastFurnaceRecipes() {
        return this.blastFurnaceRecipes;
    }

    public Map<Integer, SmokerRecipe> getSmokerRecipes() {
        return this.smokerRecipes;
    }

    public Map<Integer, ContainerRecipe> getContainerRecipes() {
        return this.containerRecipes;
    }

    @Deprecated
    public Map<Integer, ContainerRecipe> getContainerRecipes(int protocol) {
        return this.containerRecipes;
    }

    public Map<Integer, BrewingRecipe> getBrewingRecipes() {
        return this.brewingRecipes;
    }

    @Deprecated
    public Map<Integer, BrewingRecipe> getBrewingRecipes(int protocol) {
        return this.brewingRecipes;
    }

    @Deprecated
    public Map<UUID, MultiRecipe> getMultiRecipes(int protocol) {
        if (protocol >= ProtocolInfo.v1_16_0) {
            return this.multiRecipes;
        }
        throw new IllegalArgumentException("Multi recipes are not supported for protocol " + protocol + " (< 407)");
    }

    public Map<UUID, MultiRecipe> getMultiRecipes() {
        return this.multiRecipes;
    }

    public MultiRecipe getMultiRecipe(Player player, Item outputItem, List<Item> inputs) {
        return this.multiRecipes.values().stream().filter(multiRecipe -> multiRecipe.canExecute(player, outputItem, inputs)).findFirst().orElse(null);
    }

    public FurnaceRecipe matchFurnaceRecipe(Item input) {
        FurnaceRecipe recipe = this.furnaceRecipes.get(getItemHash(input));
        if (recipe == null) recipe = this.furnaceRecipes.get(getItemHash(input, 0));
        return recipe;
    }

    @Deprecated
    public FurnaceRecipe matchFurnaceRecipe(int protocol, Item input) {
        return matchFurnaceRecipe(input);
    }

    public FurnaceRecipe matchBlastFurnaceRecipe(Item input) {
        Map<Integer, BlastFurnaceRecipe> recipes = this.getBlastFurnaceRecipes();
        if (recipes == null) {
            return null;
        }
        FurnaceRecipe recipe = recipes.get(getItemHash(input));
        if (recipe == null) recipe = recipes.get(getItemHash(input, 0));
        return recipe;
    }

    public FurnaceRecipe matchSmokerRecipe(Item input) {
        Map<Integer, SmokerRecipe> recipes = this.getSmokerRecipes();
        if (recipes == null) {
            return null;
        }
        FurnaceRecipe recipe = recipes.get(getItemHash(input));
        if (recipe == null) recipe = recipes.get(getItemHash(input, 0));
        return recipe;
    }

    public static UUID getMultiItemHash(Collection<Item> items) {
        BinaryStream stream = new BinaryStream(items.size() * 5);
        for (Item item : items) {
            stream.putVarInt(getFullItemHash(item)); //putVarInt 5 byte
        }
        return UUID.nameUUIDFromBytes(stream.getBuffer());
    }

    private static int getFullItemHash(Item item) {
        //return 31 * getItemHash(item) + item.getCount();
        return (getItemHash(item) << 6) | (item.getCount() & 0x3f);
    }

    public void registerFurnaceRecipe(FurnaceRecipe recipe) {
        if (recipe instanceof BlastFurnaceRecipe) {
            this.registerBlastFurnaceRecipe((BlastFurnaceRecipe) recipe);
            return;
        }
        if (recipe instanceof SmokerRecipe) {
            this.registerSmokerRecipe((SmokerRecipe) recipe);
            return;
        }
        recipe.setId(UUID.randomUUID());
        this.furnaceRecipes.put(getItemHash(recipe.getInput()), recipe);
    }

    @Deprecated
    public void registerFurnaceRecipe(int protocol, FurnaceRecipe recipe) {
        this.registerFurnaceRecipe(recipe);
    }

    public void registerBlastFurnaceRecipe(BlastFurnaceRecipe recipe) {
        recipe.setId(UUID.randomUUID());
        this.blastFurnaceRecipes.put(getItemHash(recipe.getInput()), recipe);
    }

    public void registerSmokerRecipe(SmokerRecipe recipe) {
        recipe.setId(UUID.randomUUID());
        this.smokerRecipes.put(getItemHash(recipe.getInput()), recipe);
    }

    public void registerCampfireRecipe(CampfireRecipe recipe) {
        Item input = recipe.getInput();
        this.campfireRecipes.put(getItemHash(input), recipe);
    }

    private static int getItemHash(Item item) {
        return getItemHash(item, item.getDamage());
    }

    private static int getItemHash(Item item, int meta) {
        int id = item.getId() == Item.STRING_IDENTIFIED_ITEM ? item.getNetworkId(GameVersion.getLastVersion()) : item.getId();
        return (id << Block.DATA_BITS) | (meta & Block.DATA_MASK);
    }

    @Deprecated
    private static int getItemHash(int id, int meta) {
        return (id << Block.DATA_BITS) | (meta & Block.DATA_MASK);
    }

    public Map<Integer, Map<UUID, ShapedRecipe>> getShapedRecipes() {
        return this.shapedRecipes;
    }

    @Deprecated
    public Map<Integer, Map<UUID, ShapedRecipe>> getShapedRecipes(int protocol) {
        return this.shapedRecipes;
    }

    public void registerShapedRecipe(ShapedRecipe recipe) {
        int resultHash = getItemHash(recipe.getResult());
        Map<UUID, ShapedRecipe> map = this.shapedRecipes.computeIfAbsent(resultHash, k -> new ConcurrentHashMap<>());
        map.put(getMultiItemHash(new LinkedList<>(recipe.getIngredientsAggregate())), recipe);
        this.networkIdRecipes.put(recipe.getNetworkId(), recipe);
    }

    @Deprecated
    public void registerShapedRecipe(int protocol, ShapedRecipe recipe) {
        this.registerShapedRecipe(recipe);
    }

    public void registerRecipe(Recipe recipe) {
        if (recipe instanceof FurnaceRecipe furnaceRecipe) {
            this.registerFurnaceRecipe(furnaceRecipe);
        } else if (recipe instanceof SmithingRecipe smithingRecipe) {
            this.registerSmithingRecipe(smithingRecipe);
        } else if (recipe instanceof CraftingRecipe) {
            UUID id = Utils.dataToUUID(String.valueOf(RECIPE_COUNT.incrementAndGet()), String.valueOf(recipe.getResult().getId()), String.valueOf(recipe.getResult().getDamage()), String.valueOf(recipe.getResult().getCount()), Arrays.toString(recipe.getResult().getCompoundTag()));
            ((CraftingRecipe) recipe).setId(id);
            synchronized (this.recipes) {
                this.recipes.add(recipe);
            }
            if (recipe instanceof ShapedRecipe) {
                this.registerShapedRecipe((ShapedRecipe) recipe);
            } else if (recipe instanceof ShapelessRecipe) {
                this.registerShapelessRecipe((ShapelessRecipe) recipe);
            }
        } else {
            recipe.registerToCraftingManager(this);
        }
    }

    @Deprecated
    public void registerRecipe(int protocol, Recipe recipe) {
        this.registerRecipe(recipe);
    }

    public Map<Integer, Map<UUID, ShapelessRecipe>> getShapelessRecipes() {
        return this.shapelessRecipes;
    }

    @Deprecated
    public Map<Integer, Map<UUID, ShapelessRecipe>> getShapelessRecipes(int protocol) {
        return this.shapelessRecipes;
    }

    public void registerShapelessRecipe(ShapelessRecipe recipe) {
        List<Item> list = recipe.getIngredientsAggregate();
        UUID hash = getMultiItemHash(list);
        int resultHash = getItemHash(recipe.getResult());
        Map<UUID, ShapelessRecipe> map = this.shapelessRecipes.computeIfAbsent(resultHash, k -> new ConcurrentHashMap<>());
        map.put(hash, recipe);
        this.networkIdRecipes.put(recipe.getNetworkId(), recipe);
    }

    @Deprecated
    public void registerShapelessRecipe(int protocol, ShapelessRecipe recipe) {
        this.registerShapelessRecipe(recipe);
    }

    /**
     * 注销一个配方：从内部索引与网络 ID 映射中移除，并使合成数据包缓存失效。
     * 仅使缓存失效，不会向在线玩家重发配方列表，需要刷新时请自行调用 {@code Server#sendRecipeList(Player)}。
     * <p>
     * Unregisters a recipe: removes it from the internal indexes and the network id map, and invalidates
     * the cached crafting packets. Connected players are not re-sent the recipe list automatically; call
     * {@code Server#sendRecipeList(Player)} yourself to refresh them.
     *
     * @param recipe the recipe to unregister
     * @return {@code true} if the recipe was removed
     */
    public boolean unregisterRecipe(Recipe recipe) {
        if (recipe == null) {
            return false;
        }
        boolean removed = false;
        if (recipe instanceof ShapedRecipe shapedRecipe) {
            synchronized (this.recipes) {
                removed |= this.recipes.remove(recipe);
            }
            int resultHash = getItemHash(shapedRecipe.getResult());
            Map<UUID, ShapedRecipe> resultRecipes = this.shapedRecipes.get(resultHash);
            if (resultRecipes != null) {
                UUID hash = getMultiItemHash(new LinkedList<>(shapedRecipe.getIngredientsAggregate()));
                removed |= resultRecipes.remove(hash, shapedRecipe);
                if (resultRecipes.isEmpty()) {
                    this.shapedRecipes.remove(resultHash);
                }
            }
            this.networkIdRecipes.remove(shapedRecipe.getNetworkId(), recipe);
        } else if (recipe instanceof SmithingRecipe smithingRecipe) {
            // SmithingRecipe extends ShapelessRecipe, so it must be checked before ShapelessRecipe
            UUID hash = getMultiItemHash(smithingRecipe.getIngredientsAggregate());
            removed |= this.smithingRecipes.remove(hash, smithingRecipe);
            this.networkIdRecipes.remove(smithingRecipe.getNetworkId(), recipe);
        } else if (recipe instanceof ShapelessRecipe shapelessRecipe) {
            synchronized (this.recipes) {
                removed |= this.recipes.remove(recipe);
            }
            int resultHash = getItemHash(shapelessRecipe.getResult());
            Map<UUID, ShapelessRecipe> resultRecipes = this.shapelessRecipes.get(resultHash);
            if (resultRecipes != null) {
                UUID hash = getMultiItemHash(shapelessRecipe.getIngredientsAggregate());
                removed |= resultRecipes.remove(hash, shapelessRecipe);
                if (resultRecipes.isEmpty()) {
                    this.shapelessRecipes.remove(resultHash);
                }
            }
            this.networkIdRecipes.remove(shapelessRecipe.getNetworkId(), recipe);
        } else if (recipe instanceof BlastFurnaceRecipe blastFurnaceRecipe) {
            removed |= this.blastFurnaceRecipes.remove(getItemHash(blastFurnaceRecipe.getInput()), blastFurnaceRecipe);
        } else if (recipe instanceof SmokerRecipe smokerRecipe) {
            removed |= this.smokerRecipes.remove(getItemHash(smokerRecipe.getInput()), smokerRecipe);
        } else if (recipe instanceof FurnaceRecipe furnaceRecipe) {
            removed |= this.furnaceRecipes.remove(getItemHash(furnaceRecipe.getInput()), furnaceRecipe);
        } else if (recipe instanceof StonecutterRecipe stonecutterRecipe) {
            removed |= this.stonecutterRecipes.remove(stonecutterRecipe);
            this.networkIdRecipes.remove(stonecutterRecipe.getNetworkId(), recipe);
        } else if (recipe instanceof CampfireRecipe campfireRecipe) {
            removed |= this.campfireRecipes.remove(getItemHash(campfireRecipe.getInput()), campfireRecipe);
        } else if (recipe instanceof MultiRecipe multiRecipe) {
            removed |= this.multiRecipes.remove(multiRecipe.getId(), multiRecipe);
            this.networkIdRecipes.remove(multiRecipe.getNetworkId(), recipe);
        } else if (recipe instanceof BrewingRecipe brewingRecipe) {
            removed |= this.brewingRecipes.remove(getPotionHash(brewingRecipe.getIngredient(), brewingRecipe.getInput()), brewingRecipe);
        } else if (recipe instanceof ContainerRecipe containerRecipe) {
            removed |= this.containerRecipes.remove(getContainerHash(containerRecipe.getIngredient().getId(), containerRecipe.getInput().getId()), containerRecipe);
        }

        if (removed) {
            synchronized (recipeXpMap) {
                this.recipeXpMap.removeDouble(recipe);
            }
            this.rebuildPacket();
        }

        return removed;
    }

    private static int getPotionHash(Item ingredient, Item potion) {
        int ingredientHash = ((ingredient.getId() & 0x3FF) << 6) | (ingredient.getDamage() & 0x3F);
        int potionHash = ((potion.getId() & 0x3FF) << 6) | (potion.getDamage() & 0x3F);
        return ingredientHash << 16 | potionHash;
    }

    private static int getContainerHash(int ingredientId, int containerId) {
        //return (ingredientId << 9) | containerId;
        return (ingredientId << 15) | containerId;
    }

    public void registerSmithingRecipe(SmithingRecipe recipe) {
        UUID multiItemHash = getMultiItemHash(recipe.getIngredientsAggregate());
        this.smithingRecipes.put(multiItemHash, recipe);
        this.networkIdRecipes.put(recipe.getNetworkId(), recipe);
    }

    public void registerStonecutterRecipe(StonecutterRecipe recipe) {
        recipe.setId(UUID.randomUUID());
        this.stonecutterRecipes.add(recipe);
        this.networkIdRecipes.put(recipe.getNetworkId(), recipe);
    }

    @Deprecated
    public void registerSmithingRecipe(int protocol, SmithingRecipe recipe) {
        this.registerSmithingRecipe(recipe);
    }

    public void registerBrewingRecipe(BrewingRecipe recipe) {
        Item input = recipe.getIngredient();
        Item potion = recipe.getInput();
        int potionHash = getPotionHash(input, potion);
        this.brewingRecipes.put(potionHash, recipe);
    }

    public void registerContainerRecipe(ContainerRecipe recipe) {
        Item input = recipe.getIngredient();
        Item potion = recipe.getInput();
        this.containerRecipes.put(getContainerHash(input.getId(), potion.getId()), recipe);
    }

    public BrewingRecipe matchBrewingRecipe(Item input, Item potion) {
        return this.brewingRecipes.get(getPotionHash(input, potion));
    }

    public CampfireRecipe matchCampfireRecipe(Item input) {
        CampfireRecipe recipe = this.campfireRecipes.get(getItemHash(input));
        if (recipe == null) recipe = this.campfireRecipes.get(getItemHash(input, 0));
        return recipe;
    }

    public ContainerRecipe matchContainerRecipe(Item input, Item potion) {
        return this.containerRecipes.get(getContainerHash(input.getId(), potion.getId()));
    }

    public CraftingRecipe matchRecipe(List<Item> inputList, Item primaryOutput, List<Item> extraOutputList) {
        int outputHash = getItemHash(primaryOutput);

        Map<UUID, ShapedRecipe> shapedRecipeMap = this.shapedRecipes.get(outputHash);
        if (shapedRecipeMap != null) {
            inputList.sort(recipeComparator);
            UUID inputHash = getMultiItemHash(inputList);
            ShapedRecipe recipe = shapedRecipeMap.get(inputHash);
            if (recipe != null && (recipe.matchItems(inputList, extraOutputList) || matchItemsAccumulation(recipe, inputList, primaryOutput, extraOutputList))) {
                return recipe;
            }
            for (ShapedRecipe shapedRecipe : shapedRecipeMap.values()) {
                if (shapedRecipe.matchItems(inputList, extraOutputList) || matchItemsAccumulation(shapedRecipe, inputList, primaryOutput, extraOutputList)) {
                    return shapedRecipe;
                }
            }
        }

        Map<UUID, ShapelessRecipe> shapelessRecipeMap = this.shapelessRecipes.get(outputHash);
        if (shapelessRecipeMap != null) {
            inputList.sort(recipeComparator);
            UUID inputHash = getMultiItemHash(inputList);
            ShapelessRecipe recipe = shapelessRecipeMap.get(inputHash);
            if (recipe != null && (recipe.matchItems(inputList, extraOutputList) || matchItemsAccumulation(recipe, inputList, primaryOutput, extraOutputList))) {
                return recipe;
            }
            for (ShapelessRecipe shapelessRecipe : shapelessRecipeMap.values()) {
                if (shapelessRecipe.matchItems(inputList, extraOutputList) || matchItemsAccumulation(shapelessRecipe, inputList, primaryOutput, extraOutputList)) {
                    return shapelessRecipe;
                }
            }
        }

        return null;
    }

    @Deprecated
    public CraftingRecipe matchRecipe(int protocol, List<Item> inputList, Item primaryOutput, List<Item> extraOutputList) {
        return matchRecipe(inputList, primaryOutput, extraOutputList);
    }

    private static boolean matchItemsAccumulation(CraftingRecipe recipe, List<Item> inputList, Item primaryOutput, List<Item> extraOutputList) {
        Item recipeResult = recipe.getResult();
        if (primaryOutput.equals(recipeResult, recipeResult.hasMeta(), recipeResult.hasCompoundTag()) && primaryOutput.getCount() % recipeResult.getCount() == 0) {
            int multiplier = primaryOutput.getCount() / recipeResult.getCount();
            return recipe.matchItems(inputList, extraOutputList, multiplier);
        }
        return false;
    }

    public void registerMultiRecipe(MultiRecipe recipe) {
        this.multiRecipes.put(recipe.getId(), recipe);
        this.networkIdRecipes.put(recipe.getNetworkId(), recipe);
    }

    /**
     * Lookup a Recipe by the network ID emitted to the client in CraftingDataPacket.
     * Returns null if no matching recipe is registered.
     */
    public Recipe getRecipeByNetworkId(int networkId) {
        return this.networkIdRecipes.get(networkId);
    }

    @Deprecated
    public SmithingRecipe matchSmithingRecipe(Item equipment, Item ingredient) {
        return matchSmithingRecipe(Arrays.asList(equipment, ingredient));
    }

    @Deprecated
    @Nullable
    public SmithingRecipe matchSmithingRecipe(int protocol, List<Item> inputList) {
        return matchSmithingRecipe(inputList);
    }

    @Nullable
    public SmithingRecipe matchSmithingRecipe(List<Item> inputList) {
        inputList.sort(recipeComparator);

        SmithingRecipe recipe = this.getSmithingRecipes().get(getMultiItemHash(inputList));
        if (recipe != null && recipe.matchItems(inputList)) {
            return recipe;
        }

        ArrayList<Item> list = new ArrayList<>(inputList.size());
        for (Item item : inputList) {
            Item clone = item.clone();
            clone.setCount(1);
            if (item instanceof ItemDurable && item.getDamage() > 0) {
                clone.setDamage(0);
            }
            list.add(clone);
        }

        for (SmithingRecipe smithingRecipe : this.getSmithingRecipes().values()) {
            if (smithingRecipe.matchItems(list)) {
                return smithingRecipe;
            }
        }

        return null;
    }

    @Nullable
    public StonecutterRecipe matchStonecutterRecipe(Item input, Item output) {
        if (input == null || output == null) return null;
        for (StonecutterRecipe recipe : this.stonecutterRecipes) {
            boolean ingredientMatch = recipe.getIngredient().equals(input, recipe.getIngredient().hasMeta(), false);
            boolean resultMatch = recipe.getResult().equals(output, recipe.getResult().hasMeta(), false);
            if (ingredientMatch && resultMatch) {
                return recipe;
            }
            // 仅输入匹配但输出不匹配时，打印第一个供调试
            if (ingredientMatch && !resultMatch) {
                log.debug("Stonecutter ingredient matched but result mismatched: recipe.result={}, output={}", recipe.getResult(), output);
            }
        }
        return null;
    }

    public static class Entry {
        final int resultItemId;
        final int resultMeta;
        final int ingredientItemId;
        final int ingredientMeta;
        final String recipeShape;
        final int resultAmount;

        public Entry(int resultItemId, int resultMeta, int ingredientItemId, int ingredientMeta, String recipeShape, int resultAmount) {
            this.resultItemId = resultItemId;
            this.resultMeta = resultMeta;
            this.ingredientItemId = ingredientItemId;
            this.ingredientMeta = ingredientMeta;
            this.recipeShape = recipeShape;
            this.resultAmount = resultAmount;
        }
    }

    public double getRecipeXp(Recipe recipe) {
        synchronized (recipeXpMap) {
            return recipeXpMap.getOrDefault(recipe, 0.0);
        }
    }

    public Object2DoubleOpenHashMap<Recipe> getRecipeXpMap() {
        return recipeXpMap;
    }

    public void setRecipeXp(Recipe recipe, double xp) {
        synchronized (recipeXpMap) {
            recipeXpMap.put(recipe, xp);
        }
    }
}
