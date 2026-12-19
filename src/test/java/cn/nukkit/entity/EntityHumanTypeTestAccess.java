package cn.nukkit.entity;

import cn.nukkit.Server;
import cn.nukkit.inventory.PlayerInventory;

/** Package-local access to protected {@link EntityHumanType} fields for tests. */
public final class EntityHumanTypeTestAccess {
    private EntityHumanTypeTestAccess() {}

    public static void attach(EntityHumanType human, Server server, PlayerInventory inventory) {
        human.server = server;
        human.inventory = inventory;
    }
}
