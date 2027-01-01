package cn.nukkit.block;

import cn.nukkit.item.Item;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.math.BlockFace;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BlockAmethystBudTest {

    @ParameterizedTest
    @ValueSource(ints = {Block.SMALL_AMETHYST_BUD, Block.MEDIUM_AMETHYST_BUD, Block.LARGE_AMETHYST_BUD})
    void onlySilkTouchPickaxesDropOneBudWithoutItsFacing(int id) {
        Block bud = Block.get(id, BlockFace.WEST.getIndex());
        assertEquals(0, bud.getDrops(null).length);
        Item pickaxe = Item.get(Item.DIAMOND_PICKAXE);
        assertEquals(0, bud.getDrops(pickaxe).length);
        Item axe = Item.get(Item.DIAMOND_AXE);
        axe.addEnchantment(Enchantment.getEnchantment(Enchantment.ID_SILK_TOUCH));
        assertEquals(0, bud.getDrops(axe).length);

        pickaxe.addEnchantment(Enchantment.getEnchantment(Enchantment.ID_SILK_TOUCH));
        Item[] drops = bud.getDrops(pickaxe);

        assertEquals(1, drops.length);
        assertEquals(bud.getItemId(), drops[0].getId());
        assertEquals(0, drops[0].getDamage());
        assertEquals(1, drops[0].getCount());
    }
}
