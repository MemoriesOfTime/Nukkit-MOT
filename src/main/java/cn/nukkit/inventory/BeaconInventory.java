package cn.nukkit.inventory;

import cn.nukkit.Player;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemID;
import cn.nukkit.level.Position;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;

/**
 * @author Rover656
 */
public class BeaconInventory extends FakeBlockUIComponent {

    public static final int PAYMENT_UI_SLOT = 27;

    /**
     * 可以放入信标付款槽的物品。
     * <p>
     * Items accepted by the beacon payment slot.
     */
    public static final IntSet PAYMENT_ITEMS = new IntOpenHashSet(new int[]{
            ItemID.NETHERITE_INGOT, ItemID.EMERALD, ItemID.DIAMOND, ItemID.GOLD_INGOT, ItemID.IRON_INGOT
    });

    public BeaconInventory(PlayerUIInventory playerUI, Position position) {
        super(playerUI, InventoryType.BEACON, PAYMENT_UI_SLOT, position);
    }

    @Override
    public void onOpen(Player who) {
        super.onOpen(who);
        who.craftingType = Player.BEACON_WINDOW_ID;
    }

    public boolean consumePayment() {
        return PAYMENT_ITEMS.contains(this.getItemFast(0).getId()) && !this.playerUI.takeBeaconPayment(1).isNull();
    }

    @Override
    public void onClose(Player who) {
        super.onClose(who);

        boolean creative = who.isCreative();
        Item payment = this.playerUI.takeBeaconPayment(Integer.MAX_VALUE);
        if (payment.isNull() || creative) {
            return;
        }

        if (!who.isConnected()) {
            this.getHolder().getLevel().dropItem(this.getHolder().add(0.5, 0.5, 0.5), payment);
            return;
        }

        who.giveItem(payment);
    }

    @Override
    public boolean allowedToAdd(Item item) {
        return item == null || item.isNull() || PAYMENT_ITEMS.contains(item.getId());
    }
}
