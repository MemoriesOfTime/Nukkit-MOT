package cn.nukkit.inventory.special;

import cn.nukkit.Player;
import cn.nukkit.inventory.MultiRecipe;
import cn.nukkit.item.Item;

import java.util.List;
import java.util.UUID;

public class MapCloningRecipe extends MultiRecipe {

    public MapCloningRecipe(){
        super(UUID.fromString(TYPE_MAP_CLONING));
    }

    @Override
    public boolean canExecute(Player player, Item output, List<Item> inputs) {
        if (output.getId() != Item.MAP) {
            return false;
        }
        int maps = 0;
        int emptyMaps = 0;
        for (Item input : inputs) {
            if (input.getId() == Item.EMPTY_MAP) {
                emptyMaps += input.getCount();
            } else if (input.equals(output, true, true)) {
                maps += input.getCount();
            } else {
                return false;
            }
        }
        return maps == 1 && emptyMaps >= 1 && emptyMaps <= 8 && output.getCount() == emptyMaps + 1;
    }
}
