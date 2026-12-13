package cn.nukkit.inventory.transaction.action;

public final class CreativeInventoryActionTestHelper {
    private CreativeInventoryActionTestHelper() {}

    public static void setActionType(CreativeInventoryAction action, int actionType) {
        action.actionType = actionType;
    }
}
