package cn.nukkit.inventory;

/**
 * @author CreeperFace
 */
public class BigCraftingGrid extends CraftingGrid {

    public static final int UI_OFFSET = 32;

    BigCraftingGrid(PlayerUIInventory playerUI) {
        super(playerUI, UI_OFFSET, 9);
    }
}
