package cn.nukkit.inventory.special;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import cn.nukkit.inventory.MultiRecipe;
import cn.nukkit.item.*;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.utils.BannerPattern;
import cn.nukkit.utils.DyeColor;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MultiRecipeOutputTest {

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @Test
    void bookCopyKeepsAuthorAndContentsAndAdvancesGeneration() {
        BookCloningRecipe recipe = new BookCloningRecipe();
        ItemBookWritten original = new ItemBookWritten();
        original.writeBook("author", "title", new String[]{"page"});
        Item blank = Item.get(Item.BOOK_AND_QUILL);
        ItemBookWritten copy = (ItemBookWritten) original.clone();
        copy.setGeneration(ItemBookWritten.GENERATION_COPY);
        assertOnlyExpectedOutput(recipe, List.of(blank, original), copy);
        assertFalse(recipe.canExecute(null, original, List.of(original, blank)));
        assertEquals(ItemBookWritten.GENERATION_ORIGINAL, original.getGeneration());
        original.setGeneration(ItemBookWritten.GENERATION_COPY_OF_COPY);
        assertFalse(recipe.canExecute(null, copy, List.of(original, blank)));
    }

    @Test
    void onlyCloningCanReturnAnUnchangedMap() {
        Item map = new ItemMap();
        Item copies = map.clone();
        copies.setCount(2);
        assertOnlyExpectedOutput(new MapCloningRecipe(), List.of(map, Item.get(Item.EMPTY_MAP)), copies);
        for (MultiRecipe recipe : List.of(new MapExtendingRecipe(), new MapUpgradingRecipe())) {
            List<Item> inputs = new ArrayList<>();
            inputs.add(map);
            for (int i = 0; i < 8; i++) {
                inputs.add(Item.get(Item.PAPER));
            }
            assertFalse(recipe.canExecute(null, map, inputs));
            assertFalse(recipe.canExecute(null, Item.get(Item.DIAMOND), inputs));
            assertFalse(recipe.canExecute(null, map.clone().setCustomName("client"), inputs));
            assertFalse(recipe.canExecute(null, copies, inputs));
            assertFalse(recipe.canExecute(null, new ItemMap(), inputs));
            assertFalse(recipe.canExecute(null, map, inputs.subList(0, 8)));
            assertFalse(recipe.isSupportedOn(GameVersion.V1_26_20));
        }
    }

    @Test
    void bannerRecipesOnlyAllowThePaidPatternOrCopy() {
        ItemBanner blank = new ItemBanner();
        ItemBanner patterned = new ItemBanner();
        patterned.addPattern(new BannerPattern(BannerPattern.Type.PATTERN_TOP_STRIPE, DyeColor.RED));
        Item dye = new ItemDye(DyeColor.RED);
        BannerAddPatternRecipe add = new BannerAddPatternRecipe();
        assertOnlyExpectedOutput(add, List.of(blank, dye, dye, dye), patterned);
        assertFalse(add.canExecute(null, patterned, List.of(dye, dye, dye)));
        assertFalse(add.canExecute(null, patterned, List.of(blank, dye, dye, new ItemDye(DyeColor.BLUE))));
        assertFalse(add.canExecute(null, blank.clone().setNamedTag(new CompoundTag().putInt("Patterns", 1)),
                List.of(blank, dye, dye, dye)));
        Item pair = patterned.clone();
        pair.setCount(2);
        assertOnlyExpectedOutput(new BannerDuplicateRecipe(), List.of(blank, patterned), pair);
        assertEquals(0, blank.getPatternsSize());
    }

    @Test
    void decoratedPotOnlyContainsTheFourConsumedSides() {
        DecoratedPotRecipe recipe = new DecoratedPotRecipe();
        Item pot = Block.get(Block.DECORATED_POT).toItem();
        Item brick = Item.get(Item.BRICK);
        Item sherd = new ItemPrizePotterySherd();
        List<Item> inputs = List.of(brick, sherd, brick, brick);
        assertOnlyExpectedOutput(recipe, List.of(brick, brick, brick, brick), pot);
        ListTag<StringTag> sides = new ListTag<>("sherds");
        for (Item item : inputs) {
            sides.add(new StringTag("", item.getNamespaceId()));
        }
        pot.setNamedTag(new CompoundTag().putList(sides));
        assertOnlyExpectedOutput(recipe, inputs, pot);
        assertFalse(recipe.canExecute(null, pot, List.of(brick, brick, brick, brick)));
        pot.setNamedTag(pot.getNamedTag().putCompound("item", new CompoundTag()));
        assertFalse(recipe.canExecute(null, pot, inputs));
    }

    private static void assertOnlyExpectedOutput(MultiRecipe recipe, List<Item> inputs, Item expected) {
        assertTrue(recipe.canExecute(null, expected, inputs));
        assertFalse(recipe.canExecute(null, Item.get(Item.DIAMOND), inputs));
        assertFalse(recipe.canExecute(null, expected.clone().setCustomName("client"), inputs));
        Item extra = expected.clone();
        extra.setCount(expected.getCount() + 1);
        assertFalse(recipe.canExecute(null, extra, inputs));
    }
}
