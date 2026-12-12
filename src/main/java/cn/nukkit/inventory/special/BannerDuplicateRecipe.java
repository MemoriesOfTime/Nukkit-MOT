package cn.nukkit.inventory.special;

import cn.nukkit.Player;
import cn.nukkit.inventory.MultiRecipe;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBanner;
import cn.nukkit.item.ItemID;

import java.util.List;
import java.util.UUID;

public class BannerDuplicateRecipe extends MultiRecipe {

    private static final int MAX_PATTERNS = 6;

    public BannerDuplicateRecipe(){
        super(UUID.fromString(TYPE_BANNER_DUPLICATE));
    }

    @Override
    public boolean canExecute(Player player, Item outputItem, List<Item> inputs) {
        if (!(outputItem instanceof ItemBanner)
                || outputItem.getId() != ItemID.BANNER
                || outputItem.getCount() < 1
                || outputItem.getCount() > 2
                || inputs == null
                || inputs.size() != 2) {
            return false;
        }
        if (!(inputs.get(0) instanceof ItemBanner first) || !(inputs.get(1) instanceof ItemBanner second)) {
            return false;
        }
        if (first.getId() != ItemID.BANNER || second.getId() != ItemID.BANNER) {
            return false;
        }
        if (first.getDamage() != second.getDamage() || isOminous(first) || isOminous(second)) {
            return false;
        }
        ItemBanner patterned;
        int firstPatterns = first.getPatternsSize();
        int secondPatterns = second.getPatternsSize();
        if (firstPatterns > 0 && secondPatterns == 0) {
            patterned = first;
        } else if (secondPatterns > 0 && firstPatterns == 0) {
            patterned = second;
        } else {
            return false;
        }
        if (patterned.getPatternsSize() > MAX_PATTERNS) {
            return false;
        }
        return outputItem.equals(patterned, true, true);
    }

    private static boolean isOminous(ItemBanner banner) {
        return banner.hasCompoundTag()
                && banner.getNamedTag() != null
                && banner.getNamedTag().getInt("Type") != 0;
    }
}
