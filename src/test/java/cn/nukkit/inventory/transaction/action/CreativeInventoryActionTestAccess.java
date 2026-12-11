package cn.nukkit.inventory.transaction.action;

/** Package-local test access to protected {@link CreativeInventoryAction} fields. */
public final class CreativeInventoryActionTestAccess {
    private CreativeInventoryActionTestAccess() { }

    public static void setActionType(CreativeInventoryAction action, int actionType) {
        action.actionType = actionType;
    }
}
