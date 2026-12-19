package cn.nukkit.inventory.special;

import cn.nukkit.Player;
import cn.nukkit.inventory.MultiRecipe;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBanner;

import java.util.List;
import java.util.UUID;

public class BannerDuplicateRecipe extends MultiRecipe {

    public BannerDuplicateRecipe(){
        super(UUID.fromString(TYPE_BANNER_DUPLICATE));
    }

    @Override
    public boolean canExecute(Player player, Item outputItem, List<Item> inputs) {
        if (inputs.size() != 2 || outputItem.getCount() != 2
                || !(inputs.get(0) instanceof ItemBanner first) || !(inputs.get(1) instanceof ItemBanner second)
                || first.getCount() != 1 || second.getCount() != 1 || first.getDamage() != second.getDamage()) {
            return false;
        }
        ItemBanner patterned = first.getPatternsSize() == 0 ? second : first;
        ItemBanner blank = patterned == first ? second : first;
        return blank.getPatternsSize() == 0 && patterned.getPatternsSize() > 0
                && patterned.getPatternsSize() <= 6 && patterned.equals(outputItem, true, true);
    }
}
