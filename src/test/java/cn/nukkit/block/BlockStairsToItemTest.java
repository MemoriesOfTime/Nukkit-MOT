package cn.nukkit.block;

import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

class BlockStairsToItemTest {

    @BeforeAll
    static void initBlocks() {
        Block.init();
    }

    @Test
    void stairDropsUseCanonicalMetaZeroWithoutMutatingWorldBlock() {
        int[] stairIds = {
                BlockID.OAK_WOOD_STAIRS,
                BlockID.CRIMSON_STAIRS,
                BlockID.WARPED_STAIRS,
                BlockID.PALE_OAK_STAIRS,
                BlockID.POPLAR_STAIRS,
                BlockID.RED_SANDSTONE_STAIRS,
                BlockID.COBBLESTONE_STAIRS
        };
        int[] metas = {0, 5, 39, 40, 63};

        for (int id : stairIds) {
            for (int meta : metas) {
                Block stair = Block.get(id, meta);
                Item item = stair.toItem();
                assertInstanceOf(ItemBlock.class, item, "stair " + id + ":" + meta);
                assertEquals(0, item.getDamage(), "item damage for " + id + ":" + meta);
                assertEquals(id, item.getBlockUnsafe().getId(), "block id for " + id + ":" + meta);
                assertEquals(0, item.getBlockUnsafe().getDamage(), "unsafe block meta for " + id + ":" + meta);
                assertNull(item.getBlockUnsafe().level, "detached block level for " + id + ":" + meta);
                assertEquals(meta, stair.getDamage(), "toItem() must not mutate source stair " + id + ":" + meta);
            }
        }
    }
}
