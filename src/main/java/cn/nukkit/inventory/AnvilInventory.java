package cn.nukkit.inventory;

import cn.nukkit.Player;
import cn.nukkit.item.Item;
import cn.nukkit.level.Position;
import cn.nukkit.utils.Identifier;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public class AnvilInventory extends FakeBlockUIComponent {

    public static final int ANVIL_INPUT_UI_SLOT = 1;
    public static final int ANVIL_MATERIAL_UI_SLOT = 2;
    public static final int ANVIL_OUTPUT_UI_SLOT = CREATED_ITEM_OUTPUT_UI_SLOT;

    public static final int TARGET = 0;
    public static final int SACRIFICE = 1;
    public static final int RESULT = ANVIL_OUTPUT_UI_SLOT - 1; //1: offset

    private int cost;

    public AnvilInventory(PlayerUIInventory playerUI, Position position) {
        super(playerUI, InventoryType.ANVIL, 1, position);
    }

    @Override
    public void onClose(Player who) {
        super.onClose(who);
        who.craftingType = Player.CRAFTING_SMALL;
        who.resetCraftingGridType();

        // Like every other station: back into the backpack, only the overflow on the ground,
        // and nothing at all in creative, where the inputs are free items.
        who.returnUiItems(this.getItem(TARGET), this.getItem(SACRIFICE));
        this.clear(TARGET);
        this.clear(SACRIFICE);
    }

    @Override
    public void onOpen(Player who) {
        super.onOpen(who);
        who.craftingType = Player.ANVIL_WINDOW_ID;
    }

    public Item getInputSlot() {
        return this.getItem(TARGET);
    }

    public Item getMaterialSlot() {
        return this.getItem(SACRIFICE);
    }

    public Item getOutputSlot() {
        return this.getItem(RESULT);
    }

    public int getCost() {
        return this.cost;
    }

    public void setCost(int cost) {
        this.cost = cost;
    }

    /**
     * 该材料能否在铁砧上恢复目标物品的耐久。
     * <p>
     * Whether the material restores durability of the target in an anvil.
     */
    public static boolean isRepairMaterial(Item target, Item material) {
        if (target.getId() == Item.STRING_IDENTIFIED_ITEM) {
            return switch (target.getNamespaceId()) {
                case Item.COPPER_SWORD, Item.COPPER_PICKAXE, Item.COPPER_SHOVEL, Item.COPPER_AXE, Item.COPPER_HOE,
                     Item.COPPER_HELMET, Item.COPPER_CHESTPLATE, Item.COPPER_LEGGINGS, Item.COPPER_BOOTS, Item.COPPER_SPEAR ->
                        material.getNamespaceId().equals(Item.COPPER_INGOT);
                case Item.WOODEN_SPEAR -> isPlanks(material);
                case Item.STONE_SPEAR -> hasTag(material, ItemTag.STONE_TOOL_MATERIALS);
                case Item.IRON_SPEAR -> material.getId() == Item.IRON_INGOT;
                case Item.GOLDEN_SPEAR -> material.getId() == Item.GOLD_INGOT;
                case Item.DIAMOND_SPEAR -> material.getId() == Item.DIAMOND;
                case Item.NETHERITE_SPEAR -> material.getId() == Item.NETHERITE_INGOT;
                case "minecraft:mace" -> material.getNamespaceId().equals(Item.BREEZE_ROD);
                case Item.WOLF_ARMOR -> material.getNamespaceId().equals(Item.ARMADILLO_SCUTE);
                default -> false;
            };
        }
        return switch (target.getId()) {
            case Item.WOODEN_SWORD, Item.WOODEN_PICKAXE, Item.WOODEN_SHOVEL, Item.WOODEN_AXE, Item.WOODEN_HOE, Item.SHIELD ->
                    isPlanks(material);
            case Item.STONE_SWORD, Item.STONE_PICKAXE, Item.STONE_SHOVEL, Item.STONE_AXE, Item.STONE_HOE ->
                    hasTag(material, ItemTag.STONE_TOOL_MATERIALS);
            case Item.IRON_SWORD, Item.IRON_PICKAXE, Item.IRON_SHOVEL, Item.IRON_AXE, Item.IRON_HOE,
                 Item.IRON_HELMET, Item.IRON_CHESTPLATE, Item.IRON_LEGGINGS, Item.IRON_BOOTS,
                 Item.CHAIN_HELMET, Item.CHAIN_CHESTPLATE, Item.CHAIN_LEGGINGS, Item.CHAIN_BOOTS ->
                    material.getId() == Item.IRON_INGOT;
            case Item.GOLD_SWORD, Item.GOLD_PICKAXE, Item.GOLD_SHOVEL, Item.GOLD_AXE, Item.GOLD_HOE,
                 Item.GOLD_HELMET, Item.GOLD_CHESTPLATE, Item.GOLD_LEGGINGS, Item.GOLD_BOOTS ->
                    material.getId() == Item.GOLD_INGOT;
            case Item.DIAMOND_SWORD, Item.DIAMOND_PICKAXE, Item.DIAMOND_SHOVEL, Item.DIAMOND_AXE, Item.DIAMOND_HOE,
                 Item.DIAMOND_HELMET, Item.DIAMOND_CHESTPLATE, Item.DIAMOND_LEGGINGS, Item.DIAMOND_BOOTS ->
                    material.getId() == Item.DIAMOND;
            case Item.NETHERITE_SWORD, Item.NETHERITE_PICKAXE, Item.NETHERITE_SHOVEL, Item.NETHERITE_AXE, Item.NETHERITE_HOE,
                 Item.NETHERITE_HELMET, Item.NETHERITE_CHESTPLATE, Item.NETHERITE_LEGGINGS, Item.NETHERITE_BOOTS ->
                    material.getId() == Item.NETHERITE_INGOT;
            case Item.LEATHER_CAP, Item.LEATHER_TUNIC, Item.LEATHER_PANTS, Item.LEATHER_BOOTS -> material.getId() == Item.LEATHER;
            case Item.ELYTRA -> material.getId() == Item.PHANTOM_MEMBRANE;
            case Item.TURTLE_SHELL -> material.getId() == Item.SCUTE;
            default -> false;
        };
    }

    private static boolean isPlanks(Item item) {
        // 各色木板共用数字 ID，其命名空间 ID 不在标签中。The numeric id covers colours whose namespaced id the tag does not list.
        return item.getId() == Item.PLANKS || hasTag(item, ItemTag.PLANKS);
    }

    private static boolean hasTag(Item item, Identifier tag) {
        return ItemTag.getTagSet(item.getNamespaceId()).contains(tag.toString());
    }
}
