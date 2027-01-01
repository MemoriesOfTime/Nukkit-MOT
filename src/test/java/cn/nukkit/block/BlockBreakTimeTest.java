package cn.nukkit.block;

import cn.nukkit.MockServer;
import cn.nukkit.item.Item;
import cn.nukkit.item.enchantment.Enchantment;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 服务端要求的时间若长于客户端，合法挖掘会被当作快速破坏拒绝，方块随即复原。
 * <p>
 * Where the server asks for more time than the client takes, legal mining is refused as fast breaking and the block
 * comes back.
 */
class BlockBreakTimeTest {
    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @ParameterizedTest
    @CsvSource({
            // 硬度 Hardness
            "SNOW_BLOCK, wooden_shovel, 0.15", "SNOW_LAYER, wooden_shovel, 0.075", "SOUL_SOIL, air, 0.75", "SCAFFOLDING, air, 0",
            "OBSERVER, air, 15", "OBSERVER, iron_pickaxe, 0.75", "PRISMARINE_STAIRS, air, 7.5", "PRISMARINE_STAIRS, stone_pickaxe, 0.5625",
            // 工具 Tools
            "STONE, copper_pickaxe, 0.45", "IRON_ORE, copper_pickaxe, 0.9", "LOG, copper_axe, 0.6", "DIRT, copper_shovel, 0.15",
            "AMETHYST_BLOCK, wooden_pickaxe, 1.125", "LEAVES, stone_hoe, 0.075", "LEAVES, diamond_hoe, 0.0375", "CHERRY_LEAVES, iron_hoe, 0.05",
            "WHITE_WOOL_STAIRS, shears, 0.24", "RED_WOOL_SLAB, shears, 0.24", "MELON_BLOCK, iron_sword, 1", "PUMPKIN, stone_sword, 1", "STONE, iron_sword, 7.5",
            // 徒手也能取得，因此更快 Drop without a tool, so mining by hand is faster
            "LANTERN, air, 5.25", "BELL, air, 1.5", "IRON_DOOR_BLOCK, air, 7.5", "COPPER_DOOR, air, 4.5", "ENDER_CHEST, air, 33.75",
            "BREWING_STAND_BLOCK, air, 0.75", "STONE_BUTTON, air, 0.75", "STONE_PRESSURE_PLATE, air, 0.75", "CRAFTER, air, 2.25",
    })
    void serverIsNotStricterThanTheClient(String block, String tool, double seconds) throws Exception {
        Item item = Item.fromString("minecraft:" + tool);
        assertEquals(seconds, block(block).calculateFastestLegitBreakTime(item, null), 1e-9);
    }

    @ParameterizedTest
    @ValueSource(strings = {"LANTERN", "BELL", "IRON_DOOR_BLOCK", "COPPER_DOOR", "BREWING_STAND_BLOCK", "STONE_BUTTON", "STONE_PRESSURE_PLATE",
            "LIGHT_WEIGHTED_PRESSURE_PLATE", "HEAVY_WEIGHTED_PRESSURE_PLATE", "POLISHED_BLACKSTONE_BUTTON", "CRAFTER"})
    void dropsWithoutATool(String block) throws Exception {
        assertEquals(1, block(block).getDrops(Item.AIR_ITEM).length);
    }

    @Test
    void enderChestDropsObsidianWithoutATool() throws Exception {
        Item[] drops = block("ENDER_CHEST").getDrops(Item.AIR_ITEM);
        assertEquals(Item.OBSIDIAN, drops[0].getId());
        assertEquals(8, drops[0].getCount());
        Item silkTouch = Item.get(Item.IRON_PICKAXE);
        silkTouch.addEnchantment(Enchantment.getEnchantment(Enchantment.ID_SILK_TOUCH));
        assertEquals(block("ENDER_CHEST").toItem(), block("ENDER_CHEST").getDrops(silkTouch)[0]);
    }

    private static Block block(String id) throws ReflectiveOperationException {
        return Block.get(BlockID.class.getField(id).getInt(null));
    }
}
