

package cn.nukkit.inventory.special;

import cn.nukkit.Player;
import cn.nukkit.inventory.MultiRecipe;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemID;

import java.util.List;
import java.util.UUID;

public class MapUpgradingRecipe extends MultiRecipe {

    public MapUpgradingRecipe(){
        super(UUID.fromString(TYPE_MAP_UPGRADING));
    }

    @Override
    public boolean canExecute(Player player, Item outputItem, List<Item> inputs) {
        if (outputItem == null || outputItem.getId() != ItemID.MAP || outputItem.getCount() != 1 || inputs == null) {
            return false;
        }
        int filledMap = 0;
        int paper = 0;
        for (Item input : inputs) {
            if (input == null || input.isNull()) {
                return false;
            }
            if (input.getId() == ItemID.MAP) {
                filledMap += 1;
            } else if (input.getId() == ItemID.PAPER) {
                paper += 1;
            } else {
                return false;
            }
        }
        return filledMap == 1 && paper == 8;
    }
}
