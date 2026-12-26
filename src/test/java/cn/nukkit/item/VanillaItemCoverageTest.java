package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.block.BlockComposter;
import cn.nukkit.block.BlockID;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 1.26.70 物品表与创造栏里此前解析失败的原版条目必须可用。
 * <p>
 * Vanilla entries that previously failed to resolve in the 1.26.70 item table and creative list.
 */
class VanillaItemCoverageTest {

    @BeforeAll
    static void setup() {
        MockServer.init();
    }

    @Test
    void creativeInventoryFullyConstructible() {
        GameVersion version = GameVersion.V1_26_70;
        RuntimeItemMapping mapping = RuntimeItems.getMapping(version);
        JsonObject root = parseCreativeItems();

        Set<String> unresolved = new LinkedHashSet<>();
        for (JsonElement element : root.getAsJsonArray("items")) {
            JsonObject entry = element.getAsJsonObject();
            String identifier = entry.get("id").getAsString();
            if (mapping.parseCreativeItem(entry, true, version) == null) {
                unresolved.add(identifier);
            }
        }
        assertTrue(unresolved.isEmpty(), () -> "creative items without a runtime item: " + unresolved);
    }

    @Test
    void paleOakDoorResolvesAsItem() {
        Item item = Item.fromString("minecraft:pale_oak_door");
        assertEquals(-990, item.getId());
        assertEquals("minecraft:pale_oak_door", item.getNamespaceId());

        Item blockItem = Item.getBlockItem(BlockID.PALE_OAK_DOOR);
        assertEquals("minecraft:pale_oak_door", blockItem.getNamespaceId());
    }

    @Test
    void mushroomStemResolvesToTheHugeMushroomBlock() {
        // 与羊毛同理：物品名拆开了，方块类不拆，菌柄落在 brown_mushroom_block 的全菌柄态 meta 15。
        // Like wool: the item name is split but the block class is not, so the stem rides on
        // brown_mushroom_block's all-stem state (meta 15).
        Item stem = Item.fromString("minecraft:mushroom_stem");
        assertEquals(BlockID.BROWN_MUSHROOM_BLOCK, stem.getId());
        assertEquals(15, stem.getDamage());
        assertEquals(BlockID.BROWN_MUSHROOM_BLOCK, stem.getBlock().getId());
        assertEquals(15, stem.getBlock().getDamage());
        assertEquals("minecraft:mushroom_stem", stem.getNamespaceId());
    }

    @Test
    void mushroomStemCreativeItemKeepsItsStemState() {
        Item item = creativeItem("minecraft:mushroom_stem");
        assertNotNull(item);
        assertEquals(BlockID.BROWN_MUSHROOM_BLOCK, item.getId());
        assertEquals(15, item.getDamage());
        assertEquals(15, item.getBlock().getDamage());
        assertEquals("minecraft:mushroom_stem", item.getNamespaceId());
    }

    @Test
    void mushroomStemCompostsAtItsOwnChance() {
        // 菌柄与蘑菇方块共用物品 id；65% 必须按 meta 15 单独登记，不能落到方块的 85% 兜底。
        // The stem shares the huge-mushroom block item id; its 65% must be registered for meta 15
        // instead of inheriting the block's 85% fallback.
        Item stem = Item.fromString("minecraft:mushroom_stem");
        assertEquals(65, BlockComposter.getChance(stem));
        assertEquals(85, BlockComposter.getChance(Item.getBlockItem(BlockID.BROWN_MUSHROOM_BLOCK, 14)));
    }

    @Test
    void hugeMushroomCreativeItemsKeepTheirOwnStates() {
        // damage=14 兜底只能用于解析不出状态的条目，不得覆盖 block_state 或映射给出的真实状态。
        // The damage=14 fallback only applies when nothing resolved; it must not clobber a real
        // state from block_state or from the item mapping.
        assertHugeMushroomState("minecraft:brown_mushroom_block", 14);
        assertHugeMushroomState("minecraft:red_mushroom_block", 14);
        assertHugeMushroomState("minecraft:mushroom_stem", 15);
    }

    private static void assertHugeMushroomState(String identifier, int expectedDamage) {
        Item item = creativeItem(identifier);
        assertNotNull(item, identifier);
        assertEquals(expectedDamage, item.getDamage(), identifier);
        assertEquals(expectedDamage, item.getBlock().getDamage(), identifier);
    }

    private static Item creativeItem(String identifier) {
        GameVersion version = GameVersion.V1_26_70;
        for (JsonElement element : parseCreativeItems().getAsJsonArray("items")) {
            JsonObject entry = element.getAsJsonObject();
            if (entry.get("id").getAsString().equals(identifier)) {
                return RuntimeItems.getMapping(version).parseCreativeItem(entry, true, version);
            }
        }
        fail("Missing creative item " + identifier);
        return null;
    }

    private static JsonObject parseCreativeItems() {
        return JsonParser.parseReader(new InputStreamReader(
                Server.class.getClassLoader().getResourceAsStream("creative_items.json"))).getAsJsonObject();
    }
}
