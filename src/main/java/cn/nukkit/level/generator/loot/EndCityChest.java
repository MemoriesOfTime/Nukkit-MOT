package cn.nukkit.level.generator.loot;

import cn.nukkit.block.BlockID;
import cn.nukkit.inventory.InventoryType;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemNamespaceId;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;

import java.util.LinkedHashMap;

/**
 * 末地城战利品箱：原版 {@code end_city_treasure} 表。物品池抽 2–6 次，另有一次 1/15 的尖塔纹饰判定。
 * <p>
 * End city treasure chest: the vanilla {@code end_city_treasure} table. The item pool is drawn 2-6
 * times, followed by a single 1/15 spire-trim roll.
 * <p>
 * Adapted from PowerNukkitX
 * (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>) EndCityPieces loot table.
 */
public final class EndCityChest extends RandomizableContainer {

    private static final EndCityChest INSTANCE = new EndCityChest();

    private EndCityChest() {
        super(new LinkedHashMap<>(), InventoryType.CHEST.getDefaultSize());

        PoolBuilder items = new PoolBuilder()
                .register(new ItemEntry(Item.DIAMOND, 0, 7, 2, 5))
                .register(new ItemEntry(Item.IRON_INGOT, 0, 8, 4, 10))
                .register(new ItemEntry(Item.GOLD_INGOT, 0, 7, 2, 15))
                .register(new ItemEntry(Item.EMERALD, 0, 6, 2, 2))
                .register(new ItemEntry(Item.BEETROOT_SEEDS, 0, 10, 1, 5))
                .register(new ItemEntry(Item.SADDLE, 3))
                .register(new ItemEntry(Item.IRON_HORSE_ARMOR, 1))
                .register(new ItemEntry(ItemNamespaceId.COPPER_HORSE_ARMOR, 1))
                .register(new ItemEntry(Item.GOLDEN_HORSE_ARMOR, 1))
                .register(new ItemEntry(Item.DIAMOND_HORSE_ARMOR, 1))
                .register(new ItemEntry(Item.DIAMOND_SWORD, 0, 1, 1, 3, true))
                .register(new ItemEntry(ItemNamespaceId.DIAMOND_SPEAR, 3, true))
                .register(new ItemEntry(Item.DIAMOND_BOOTS, 0, 1, 1, 3, true))
                .register(new ItemEntry(Item.DIAMOND_CHESTPLATE, 0, 1, 1, 3, true))
                .register(new ItemEntry(Item.DIAMOND_LEGGINGS, 0, 1, 1, 3, true))
                .register(new ItemEntry(Item.DIAMOND_HELMET, 0, 1, 1, 3, true))
                .register(new ItemEntry(Item.DIAMOND_PICKAXE, 0, 1, 1, 3, true))
                .register(new ItemEntry(Item.DIAMOND_SHOVEL, 0, 1, 1, 3, true))
                .register(new ItemEntry(Item.IRON_SWORD, 0, 1, 1, 3, true))
                .register(new ItemEntry(Item.IRON_BOOTS, 0, 1, 1, 3, true))
                .register(new ItemEntry(Item.IRON_CHESTPLATE, 0, 1, 1, 3, true))
                .register(new ItemEntry(Item.IRON_LEGGINGS, 0, 1, 1, 3, true))
                .register(new ItemEntry(Item.IRON_HELMET, 0, 1, 1, 3, true))
                .register(new ItemEntry(Item.IRON_PICKAXE, 0, 1, 1, 3, true))
                .register(new ItemEntry(Item.IRON_SHOVEL, 0, 1, 1, 3, true));
        this.pools.put(items.build(), new RollEntry(6, 2, items.getTotalWeight()));

        PoolBuilder spire = new PoolBuilder()
                .register(new ItemEntry(BlockID.AIR, 14))
                .register(new ItemEntry(ItemNamespaceId.SPIRE_ARMOR_TRIM_SMITHING_TEMPLATE, 1));
        this.pools.put(spire.build(), new RollEntry(1, spire.getTotalWeight()));
    }

    public static EndCityChest get() {
        return INSTANCE;
    }

    /**
     * 写入末地城战利品；输出 27 格，空格为空气占位。
     * <p>
     * Writes end city treasure, padding all 27 slots with air.
     */
    public void createTreasure(ListTag<CompoundTag> list, NukkitRandom random) {
        create(list, random);
    }
}
