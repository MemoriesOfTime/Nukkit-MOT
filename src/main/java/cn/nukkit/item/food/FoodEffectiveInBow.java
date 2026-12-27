package cn.nukkit.item.food;

import cn.nukkit.Player;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBowl;
import org.jetbrains.annotations.ApiStatus;

public class FoodEffectiveInBow extends FoodEffective {

    public FoodEffectiveInBow(int restoreFood, float restoreSaturation) {
        super(restoreFood, restoreSaturation);
    }

    @ApiStatus.Internal
    public boolean eatFromHand(Player player, Item stew, long revision) {
        var inventory = player.getInventory();
        Food food = this.requestEating(player);
        if (food == null) return false;

        Item bowl = player.isCreative() ? null : new ItemBowl();
        if (!inventory.exchangeItemInHand(stew, bowl, () -> inventory.getHeldItemRevision() == revision)) {
            return false;
        }
        return food instanceof FoodEffectiveInBow selected
                ? selected.onEatenBy(player, false) : food.onEatenBy(player);
    }

    @Override
    protected boolean onEatenBy(Player player) {
        // Direct Food.eatenBy calls do not exchange a held item.
        return this.onEatenBy(player, true);
    }

    private boolean onEatenBy(Player player, boolean returnBowl) {
        if (!super.onEatenBy(player)) return false;
        if (returnBowl) player.getInventory().addItem(new ItemBowl());
        return true;
    }
}
