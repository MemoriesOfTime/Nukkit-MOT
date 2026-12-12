package cn.nukkit.item;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemFromStringOverflowTest {

    @Test
    void oversizedNumericIdOrMetaReturnsAirInsteadOfThrowing() {
        assertTrue(Item.fromString("9999999999").isNull());
        assertTrue(Item.fromString("-9999999999").isNull());
        assertTrue(Item.fromString("1:9999999999").isNull());
        assertTrue(Item.fromString("minecraft:stone:9999999999").isNull());
        assertTrue(Item.fromString(null).isNull());
    }

    @Test
    void validNumericItemStillParses() {
        Item stone = Item.fromString("1:3");
        assertEquals(1, stone.getId());
        assertEquals(3, stone.getDamage());
    }
}
