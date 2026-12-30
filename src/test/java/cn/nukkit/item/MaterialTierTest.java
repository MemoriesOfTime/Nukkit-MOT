package cn.nukkit.item;

import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

/** 各材料的挖掘速度与附魔能力。<p>Mining speed and enchantability of each material. */
class MaterialTierTest {
    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @ParameterizedTest
    @CsvSource({"wooden, 2, 15", "stone, 4, 5", "copper, 5, 13", "iron, 6, 14", "diamond, 8, 10", "netherite, 9, 15", "golden, 12, 22"})
    void tools(String material, double speed, int enchantability) {
        Item pickaxe = item(material, "pickaxe");
        assertEquals(enchantability, pickaxe.getEnchantAbility());
        // 石头硬度 1.5，可采集时基准时间为硬度的 1.5 倍。Stone has hardness 1.5 and takes 1.5 times that when it can be harvested.
        assertEquals(1.5 * 1.5 / speed, Block.get(Block.STONE).calculateBreakTime(pickaxe), 1e-9);
        for (String tool : new String[]{"sword", "axe", "shovel", "hoe", "spear"}) {
            assertEquals(enchantability, item(material, tool).getEnchantAbility(), tool);
        }
    }

    @ParameterizedTest
    @CsvSource({"leather, 15", "chainmail, 12", "copper, 8", "iron, 9", "golden, 25", "diamond, 10", "netherite, 15"})
    void armor(String material, int enchantability) {
        for (String piece : new String[]{"helmet", "chestplate", "leggings", "boots"}) {
            assertEquals(enchantability, item(material, piece).getEnchantAbility(), piece);
        }
    }

    @ParameterizedTest
    @CsvSource({"minecraft:turtle_helmet, 9", "minecraft:mace, 15"})
    void itemsWithoutATier(String name, int enchantability) {
        assertEquals(enchantability, Item.fromString(name).getEnchantAbility());
    }

    private static Item item(String material, String kind) {
        Item item = Item.fromString("minecraft:" + material + "_" + kind);
        assertFalse(item.isNull(), material + " " + kind);
        return item;
    }
}
