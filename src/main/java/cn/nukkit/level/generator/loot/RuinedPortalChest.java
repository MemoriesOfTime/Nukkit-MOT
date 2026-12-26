package cn.nukkit.level.generator.loot;

import cn.nukkit.block.BlockID;
import cn.nukkit.inventory.InventoryType;
import cn.nukkit.item.Item;
import com.google.common.collect.Maps;

//\\ ./data/behavior_packs/vanilla/loot_tables/chests/ruined_portal.json
public class RuinedPortalChest extends RandomizableContainer {
    private static final RuinedPortalChest INSTANCE = new RuinedPortalChest();

    private RuinedPortalChest() {
        super(Maps.newLinkedHashMap(), InventoryType.CHEST.getDefaultSize());

        final PoolBuilder pool1 = new PoolBuilder()
            .register(new ItemEntry(BlockID.OBSIDIAN, 0, 2, 40))
            .register(new ItemEntry(Item.FLINT, 0, 4, 40))
            .register(new ItemEntry(Item.IRON_NUGGET, 0, 18, 9, 40))
            .register(new ItemEntry(Item.FLINT_AND_STEEL, 40))
            .register(new ItemEntry(Item.FIRE_CHARGE, 40))
            .register(new ItemEntry(Item.GOLDEN_APPLE, 15))
            .register(new ItemEntry(Item.GOLD_NUGGET, 0, 24, 4, 15))
            .register(new ItemEntry(Item.GOLD_SWORD, 15, true))
            .register(new ItemEntry(Item.GOLD_AXE, 15, true))
            .register(new ItemEntry(Item.GOLD_HOE, 15, true))
            .register(new ItemEntry(Item.GOLD_SHOVEL, 15, true))
            .register(new ItemEntry(Item.GOLD_PICKAXE, 15, true))
            .register(new ItemEntry(Item.GOLD_BOOTS, 15, true))
            .register(new ItemEntry(Item.GOLD_CHESTPLATE, 15, true))
            .register(new ItemEntry(Item.GOLD_HELMET, 15, true))
            .register(new ItemEntry(Item.GOLD_LEGGINGS, 15, true))
            .register(new ItemEntry(Item.GLISTERING_MELON, 0, 12, 4, 5))
            .register(new ItemEntry(Item.GOLD_HORSE_ARMOR, 5))
            .register(new ItemEntry(BlockID.LIGHT_WEIGHTED_PRESSURE_PLATE, 5))
            .register(new ItemEntry(Item.GOLDEN_CARROT, 0, 12, 4, 5))
            .register(new ItemEntry(Item.CLOCK, 5))
            .register(new ItemEntry(Item.GOLD_INGOT, 0, 8, 2, 5))
            // ItemEntry 收的是物品 id；高于 255 的方块 id 在物品表里是无关物品，须先换成物品形态
            // ItemEntry takes an item id; above 255 the block id is an unrelated item id in the item table
            .register(new ItemEntry(Item.getBlockItem(BlockID.BELL).getId(), 1))
            .register(new ItemEntry(Item.GOLDEN_APPLE_ENCHANTED, 1))
            .register(new ItemEntry(BlockID.GOLD_BLOCK, 0, 2, 1, 1));
        pools.put(pool1.build(), new RollEntry(8, 4, pool1.getTotalWeight()));

        final PoolBuilder pool2 = new PoolBuilder()
            .register(new ItemEntry(BlockID.AIR, 1))
            .register(new ItemEntry(Item.getBlockItem(BlockID.LODESTONE).getId(), 0, 2, 1, 2));
        pools.put(pool2.build(), new RollEntry(1, pool2.getTotalWeight()));
    }

    public static RuinedPortalChest get() {
        return INSTANCE;
    }
}
