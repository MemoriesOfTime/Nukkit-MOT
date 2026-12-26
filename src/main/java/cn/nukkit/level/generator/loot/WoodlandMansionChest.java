package cn.nukkit.level.generator.loot;

import cn.nukkit.block.BlockID;
import cn.nukkit.inventory.InventoryType;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemNamespaceId;

import java.util.LinkedHashMap;

/**
 * 林地府邸箱子战利品表，对应原版 {@code chests/woodland_mansion}。
 * <p>
 * Woodland mansion chest loot table, matching vanilla {@code chests/woodland_mansion}.
 */
public class WoodlandMansionChest extends RandomizableContainer {
    private static final WoodlandMansionChest INSTANCE = new WoodlandMansionChest();

    private WoodlandMansionChest() {
        super(new LinkedHashMap<>(), InventoryType.CHEST.getDefaultSize());

        final PoolBuilder pool1 = new PoolBuilder()
            .register(new ItemEntry(Item.LEAD, 20))
            .register(new ItemEntry(Item.GOLDEN_APPLE, 15))
            .register(new ItemEntry(Item.GOLDEN_APPLE_ENCHANTED, 2))
            .register(new ItemEntry(Item.RECORD_13, 15))
            .register(new ItemEntry(Item.RECORD_CAT, 15))
            .register(new ItemEntry(Item.CHAIN_CHESTPLATE, 10))
            .register(new ItemEntry(Item.DIAMOND_HOE, 15))
            .register(new ItemEntry(Item.DIAMOND_CHESTPLATE, 5))
            .register(new ItemEntry(Item.ENCHANT_BOOK, 0, 1, 1, 10));
        pools.put(pool1.build(), new RollEntry(3, 1, pool1.getTotalWeight()));

        final PoolBuilder pool2 = new PoolBuilder()
            .register(new ItemEntry(Item.IRON_INGOT, 0, 4, 1, 10))
            .register(new ItemEntry(Item.GOLD_INGOT, 0, 4, 1, 5))
            .register(new ItemEntry(Item.BREAD, 20))
            .register(new ItemEntry(Item.WHEAT, 0, 4, 1, 20))
            .register(new ItemEntry(Item.BUCKET, 10))
            .register(new ItemEntry(Item.REDSTONE, 0, 4, 1, 15))
            .register(new ItemEntry(Item.COAL, 0, 4, 1, 15))
            .register(new ItemEntry(Item.MELON_SEEDS, 0, 4, 2, 10))
            .register(new ItemEntry(Item.PUMPKIN_SEEDS, 0, 4, 2, 10))
            .register(new ItemEntry(Item.BEETROOT_SEEDS, 0, 4, 2, 10))
            .register(new ItemEntry("minecraft:resin_clump", 4, 2, 50));
        pools.put(pool2.build(), new RollEntry(4, 1, pool2.getTotalWeight()));

        final PoolBuilder pool3 = new PoolBuilder()
            .register(new ItemEntry(Item.BONE, 0, 8, 1, 10))
            .register(new ItemEntry(Item.GUNPOWDER, 0, 8, 1, 10))
            .register(new ItemEntry(Item.ROTTEN_FLESH, 0, 8, 1, 10))
            .register(new ItemEntry(Item.STRING, 0, 8, 1, 10));
        pools.put(pool3.build(), new RollEntry(3, pool3.getTotalWeight()));

        final PoolBuilder pool4 = new PoolBuilder()
            .register(new ItemEntry(BlockID.AIR, 1))
            .register(new ItemEntry(ItemNamespaceId.VEX_ARMOR_TRIM_SMITHING_TEMPLATE, 1));
        pools.put(pool4.build(), new RollEntry(1, pool4.getTotalWeight()));
    }

    public static WoodlandMansionChest get() {
        return INSTANCE;
    }
}
