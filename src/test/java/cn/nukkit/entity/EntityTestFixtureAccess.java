package cn.nukkit.entity;

import cn.nukkit.Server;
import cn.nukkit.inventory.PlayerInventory;

/** Package-local test access to protected {@link Entity} and {@link EntityHumanType} fields. */
public final class EntityTestFixtureAccess {
    private EntityTestFixtureAccess() { }

    public static void setServer(Entity entity, Server server) {
        entity.server = server;
    }

    public static void setInventory(EntityHumanType entity, PlayerInventory inventory) {
        entity.inventory = inventory;
    }
}
