package cn.nukkit.inventory.transaction.action;

import cn.nukkit.Player;
import cn.nukkit.inventory.SmithingInventory;
import cn.nukkit.item.Item;

/**
 * @author CreeperFace
 */
public class CreativeInventoryAction extends InventoryAction {
    /**
     * Player put an item into the creative window to destroy it.
     */
    public static final int TYPE_DELETE_ITEM = 0;
    /**
     * Player took an item from the creative window.
     */
    public static final int TYPE_CREATE_ITEM = 1;

    protected int actionType;

    public CreativeInventoryAction(Item source, Item target, int action) {
        super(source, target);
        this.actionType = action;
    }

    /**
     * 校验动作方向；create 的物品必须来自创造目录或当前锻造结果。
     * <p>
     * Checks the action direction; a created item must come from the creative
     * catalog or the current smithing result.
     *
     * @param source player
     * @return valid
     */
    @Override
    public boolean isValid(Player source) {
        if (!source.isCreative() || this.sourceItem == null || this.targetItem == null) {
            return false;
        }
        return switch (this.actionType) {
            case TYPE_CREATE_ITEM -> this.sourceItem.getId() != Item.AIR
                    && this.sourceItem.getCount() > 0
                    && this.sourceItem.getCount() <= this.sourceItem.getMaxStackSize()
                    && this.targetItem.getId() == Item.AIR
                    && isAllowedCreativeSource(source);
            case TYPE_DELETE_ITEM -> this.sourceItem.getId() == Item.AIR
                    && (this.targetItem.getId() == Item.AIR || this.targetItem.getCount() > 0);
            default -> false;
        };
    }

    private boolean isAllowedCreativeSource(Player source) {
        var version = source.getGameVersion();
        if (version == null) {
            return false;
        }
        if (Item.isCreativeItem(version, this.sourceItem)) {
            return true;
        }
        return isCurrentSmithingResult(source);
    }

    /**
     * 锻造产物由服务端计算，可能带附魔/纹饰 NBT，静态创造目录无法匹配。
     * <p>
     * Smithing results are server-computed and may carry enchantment/trim NBT,
     * so the static creative catalog cannot match them. {@code SmithingTransaction}
     * verifies the result against the live smithing inventory.
     */
    private boolean isCurrentSmithingResult(Player source) {
        if (!(source.getWindowById(Player.SMITHING_WINDOW_ID) instanceof SmithingInventory smithingInventory)) {
            return false;
        }
        Item result = smithingInventory.getResult();
        return result != null && !result.isNull() && this.sourceItem.equals(result, true, true);
    }

    @Override
    public boolean onPreExecute(Player source) {
        // Plugins may change the mode, catalog or action items after initial validation.
        return this.isValid(source);
    }

    /**
     * Returns the type of the action.
     *
     * @return action type
     */
    public int getActionType() {
        return actionType;
    }

    /**
     * No need to do anything extra here: this type just provides a place for items to disappear or appear from.
     *
     * @param source playere
     * @return successfully executed
     */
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
