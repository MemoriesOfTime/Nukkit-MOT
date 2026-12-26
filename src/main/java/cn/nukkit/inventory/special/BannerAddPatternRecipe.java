package cn.nukkit.inventory.special;

import cn.nukkit.Player;
import cn.nukkit.inventory.MultiRecipe;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBanner;
import cn.nukkit.item.ItemDye;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.utils.BannerPattern;
import cn.nukkit.utils.DyeColor;

import java.util.List;
import java.util.UUID;

public class BannerAddPatternRecipe extends MultiRecipe {

    public BannerAddPatternRecipe(){
        super(UUID.fromString(TYPE_BANNER_ADD_PATTERN));
    }

    @Override
    public boolean canExecute(Player player, Item outputItem, List<Item> inputs) {
        if (!(outputItem instanceof ItemBanner) || outputItem.getCount() != 1 || !outputItem.hasCompoundTag()
                || !(outputItem.getNamedTag().get("Patterns") instanceof ListTag<?> patterns)
                || patterns.size() < 1 || patterns.size() > 6
                || !(patterns.get(patterns.size() - 1) instanceof CompoundTag added)
                || !(added.get("Pattern") instanceof StringTag name)) {
            return false;
        }
        BannerPattern.Type pattern = BannerPattern.Type.getByName(name.data);
        ItemBanner banner = null;
        DyeColor color = null;
        int dyeCount = 0;
        for (Item input : inputs) {
            if (input instanceof ItemBanner source && banner == null && input.getCount() == 1) {
                banner = source;
            } else if (input instanceof ItemDye dye && (color == null || color == dye.getDyeColor())) {
                color = dye.getDyeColor();
                dyeCount += dye.getCount();
            } else {
                return false;
            }
        }
        if (banner == null || color == null || pattern == null || dyeCount != requiredDyes(pattern)
                || banner.getPatternsSize() + 1 != patterns.size()) {
            return false;
        }
        ItemBanner expected = (ItemBanner) banner.clone();
        expected.addPattern(new BannerPattern(pattern, color));
        return expected.equalsExact(outputItem);
    }

    private static int requiredDyes(BannerPattern.Type pattern) {
        return switch (pattern) {
            case PATTERN_BOTTOM_STRIPE, PATTERN_TOP_STRIPE, PATTERN_LEFT_STRIPE, PATTERN_RIGHT_STRIPE,
                 PATTERN_CENTER_STRIPE, PATTERN_MIDDLE_STRIPE, PATTERN_DOWN_RIGHT_STRIPE, PATTERN_DOWN_LEFT_STRIPE,
                 PATTERN_LEFT_OF_DIAGONAL, PATTERN_RIGHT_OF_DIAGONAL, PATTERN_LEFT_OF_UPSIDE_DOWN_DIAGONAL,
                 PATTERN_RIGHT_OF_UPSIDE_DOWN_DIAGONAL, PATTERN_BOTTOM_TRIANGLE, PATTERN_TOP_TRIANGLE,
                 PATTERN_BOTTOM_TRIANGLE_SAWTOOTH, PATTERN_TOP_TRIANGLE_SAWTOOTH -> 3;
            case PATTERN_MIDDLE_RHOMBUS, PATTERN_SMALL_STRIPES, PATTERN_GRADIENT, PATTERN_GRADIENT_UPSIDE_DOWN -> 4;
            case PATTERN_DIAGONAL_CROSS, PATTERN_SQUARE_CROSS -> 5;
            case PATTERN_HORIZONTAL_HALF_TOP, PATTERN_HORIZONTAL_HALF_BOTTOM,
                 PATTERN_VERTICAL_HALF_LEFT, PATTERN_VERTICAL_HALF_RIGHT -> 6;
            case PATTERN_BORDER -> 8;
            default -> 0;
        };
    }
}
