package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.utils.DyeColor;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 新实体对应物品（垫子、硫磺立方桶、刷怪蛋）能从命名空间 id 解析。
 * <p>
 * Items backing the new entities (cushions, sulfur bucket, spawn eggs) resolve from namespace ids.
 */
class NewEntityItemsTest {

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @BeforeEach
    void resetServer() {
        MockServer.reset();
    }

    @Test
    void cushionResolvesToTypedItemWithColor() {
        Item item = Item.fromString("minecraft:white_cushion");

        ItemCushion cushion = assertInstanceOf(ItemCushion.class, item);
        assertEquals(DyeColor.WHITE, cushion.getColor());
        assertEquals(16, cushion.getMaxStackSize());

        Item lightGray = Item.fromString("minecraft:light_gray_cushion");
        assertEquals(DyeColor.LIGHT_GRAY, assertInstanceOf(ItemCushion.class, lightGray).getColor());
    }

    @Test
    void sulfurCubeBucketResolvesToTypedItem() {
        Item item = Item.fromString("minecraft:sulfur_cube_bucket");

        ItemSulfurCubeBucket bucket = assertInstanceOf(ItemSulfurCubeBucket.class, item);
        assertEquals("minecraft:sulfur_cube_bucket", bucket.getNamespaceId());
        assertEquals(1, bucket.getMaxStackSize());
    }

    @Test
    void newSpawnEggsResolveToNetworkIdDamage() {
        assertSpawnEgg("minecraft:nautilus_spawn_egg", 149);
        assertSpawnEgg("minecraft:zombie_nautilus_spawn_egg", 150);
        assertSpawnEgg("minecraft:parched_spawn_egg", 151);
        assertSpawnEgg("minecraft:camel_husk_spawn_egg", 152);
        assertSpawnEgg("minecraft:sulfur_cube_spawn_egg", 153);
        assertSpawnEgg("minecraft:trader_llama_spawn_egg", 157);
    }

    private static void assertSpawnEgg(String identifier, int networkId) {
        Item item = Item.fromString(identifier);
        assertNotNull(item);
        assertInstanceOf(ItemSpawnEgg.class, item, identifier);
        assertEquals(ItemID.SPAWN_EGG, item.getId(), identifier);
        assertEquals(networkId, item.getDamage(), identifier);
    }

    @Test
    void creativeItemsParseToTypedItems() {
        RuntimeItemMapping mapping = RuntimeItems.getMapping(GameVersion.V1_26_70);
        JsonArray items = loadCreativeItems().getAsJsonArray("items");

        Item cushion = parseCreativeItem(mapping, items, "minecraft:white_cushion");
        assertEquals(DyeColor.WHITE, assertInstanceOf(ItemCushion.class, cushion).getColor());

        assertInstanceOf(ItemSulfurCubeBucket.class,
                parseCreativeItem(mapping, items, "minecraft:sulfur_cube_bucket"));

        Item egg = parseCreativeItem(mapping, items, "minecraft:nautilus_spawn_egg");
        assertInstanceOf(ItemSpawnEgg.class, egg);
        assertEquals(149, egg.getDamage());
    }

    private static Item parseCreativeItem(RuntimeItemMapping mapping, JsonArray items, String identifier) {
        for (JsonElement element : items) {
            JsonObject item = element.getAsJsonObject();
            if (identifier.equals(item.get("id").getAsString())) {
                Item parsed = mapping.parseCreativeItem(item, false, GameVersion.V1_26_70);
                assertNotNull(parsed, identifier);
                return parsed;
            }
        }
        fail(identifier + " not found in creative_items.json");
        return null;
    }

    private static JsonObject loadCreativeItems() {
        try (InputStream stream = NewEntityItemsTest.class.getClassLoader().getResourceAsStream("creative_items.json")) {
            assertNotNull(stream);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
