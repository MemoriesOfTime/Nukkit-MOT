package cn.nukkit.item.food;

import cn.nukkit.Player;
import cn.nukkit.item.Item;
import org.jetbrains.annotations.ApiStatus;

public class FoodEffectiveInBow extends FoodEffective {

    public FoodEffectiveInBow(int restoreFood, float restoreSaturation) {
        super(restoreFood, restoreSaturation);
    }

    @ApiStatus.Internal
    public boolean eatFromHand(Player player, Item stew, long revision) {
        var inventory = player.getInventory();
        Food food = this.requestEating(player);
        return food != null && inventory.consumeStew(stew, revision, () -> food.onEatenBy(player));
    }
}
