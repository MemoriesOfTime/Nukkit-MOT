package cn.nukkit;

import cn.nukkit.inventory.PlayerUIInventory;

public final class PlayerTestHelper {
    private PlayerTestHelper() {}

    public static void setPlayerUIInventory(Player player, PlayerUIInventory inventory) {
        player.playerUIInventory = inventory;
    }
}
