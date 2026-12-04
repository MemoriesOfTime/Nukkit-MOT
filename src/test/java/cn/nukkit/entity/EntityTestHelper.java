package cn.nukkit.entity;

import cn.nukkit.Server;
import cn.nukkit.entity.data.EntityMetadata;
import cn.nukkit.inventory.PlayerEnderChestInventory;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.inventory.PlayerOffhandInventory;

public final class EntityTestHelper {
    private EntityTestHelper() {}

    public static void setServer(Entity entity, Server server) {
        entity.server = server;
    }

    public static EntityMetadata dataProperties(Entity entity) {
        return entity.dataProperties;
    }

    public static void setInventory(EntityHumanType entity, PlayerInventory inventory) {
        entity.inventory = inventory;
    }

    public static void setOffhandInventory(EntityHumanType entity, PlayerOffhandInventory inventory) {
        entity.offhandInventory = inventory;
    }

    public static void setEnderChestInventory(EntityHumanType entity, PlayerEnderChestInventory inventory) {
        entity.enderChestInventory = inventory;
    }
}
