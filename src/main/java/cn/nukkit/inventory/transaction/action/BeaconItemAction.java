package cn.nukkit.inventory.transaction.action;

import cn.nukkit.Player;
import cn.nukkit.inventory.BeaconInventory;
import cn.nukkit.item.Item;

/**
 * 旧版信标付款提示，实际付款由信标方块实体在确认效果时结算。
 * <p>
 * Legacy beacon payment notification. The block entity settles payment when effects are confirmed.
 * <p>
 * Adapted from CloudburstMC/Nukkit (<a href="https://github.com/CloudburstMC/Nukkit">CloudburstMC/Nukkit</a>)
 */
public class BeaconItemAction extends InventoryAction {

    public BeaconItemAction() {
        super(Item.AIR_ITEM, Item.AIR_ITEM);
    }

    @Override
    public boolean isValid(Player source) {
        return source.getWindowById(Player.BEACON_WINDOW_ID) instanceof BeaconInventory;
    }

    @Override
    public boolean execute(Player source) {
        return true;
    }

    @Override
    public void onExecuteSuccess(Player source) {
    }

    @Override
    public void onExecuteFail(Player source) {
    }
}
