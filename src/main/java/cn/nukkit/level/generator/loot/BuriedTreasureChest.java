package cn.nukkit.level.generator.loot;

import cn.nukkit.inventory.InventoryType;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemNamespaceId;
import cn.nukkit.item.ItemPotion;
import com.google.common.collect.Maps;

// chests/buried_treasure：心、铁/金/TNT、绿宝石/钻石/海晶、0-1 次皮革胸甲/铁剑/铁矛、鱼、水肺药水、海螺盔甲
// chests/buried_treasure: heart, iron/gold/tnt, emerald/diamond/crystals, 0-1 leather chestplate/iron sword/iron spear,
// fish, water-breathing potions, nautilus armor
public class BuriedTreasureChest extends RandomizableContainer {
    private static final BuriedTreasureChest INSTANCE = new BuriedTreasureChest();

    private BuriedTreasureChest() {
        super(Maps.newLinkedHashMap(), InventoryType.CHEST.getDefaultSize());

        final PoolBuilder pool1 = new PoolBuilder()
            .register(new ItemEntry(Item.HEART_OF_THE_SEA, 1));
        pools.put(pool1.build(), new RollEntry(1, pool1.getTotalWeight()));

        // TNT 数量按目标 Bedrock 表取 1-5（Java 版为 1-2，Bedrock 服务端以 BE 数据为准）
        // TNT count follows the target Bedrock table (1-5); Java uses 1-2, and a Bedrock server follows BE data
        final PoolBuilder pool2 = new PoolBuilder()
            .register(new ItemEntry(Item.IRON_INGOT, 0, 4, 20))
            .register(new ItemEntry(Item.GOLD_INGOT, 0, 4, 10))
            .register(new ItemEntry(Item.TNT, 0, 5, 1, 5));
        pools.put(pool2.build(), new RollEntry(8, 5, pool2.getTotalWeight()));

        final PoolBuilder pool3 = new PoolBuilder()
            .register(new ItemEntry(Item.EMERALD, 0, 8, 4, 5))
            .register(new ItemEntry(Item.DIAMOND, 0, 2, 5))
            .register(new ItemEntry(Item.PRISMARINE_CRYSTALS, 0, 5, 5));
        pools.put(pool3.build(), new RollEntry(3, 1, pool3.getTotalWeight()));

        final PoolBuilder pool4 = new PoolBuilder()
            .register(new ItemEntry(Item.LEATHER_CHESTPLATE, 1))
            .register(new ItemEntry(Item.IRON_SWORD, 1))
            .register(new ItemEntry(ItemNamespaceId.IRON_SPEAR, 1));
        pools.put(pool4.build(), new RollEntry(1, 0, pool4.getTotalWeight()));

        final PoolBuilder pool5 = new PoolBuilder()
            .register(new ItemEntry(Item.COOKED_FISH, 0, 4, 2, 1))
            .register(new ItemEntry(Item.COOKED_SALMON, 0, 4, 2, 1));
        pools.put(pool5.build(), new RollEntry(2, pool5.getTotalWeight()));

        // 0-2 瓶水肺药水；药水类型写在 Damage（ItemPotion.WATER_BREATHING）
        // 0-2 water-breathing potions; the potion type is written to Damage
        final PoolBuilder potion = new PoolBuilder()
            .register(new ItemEntry(Item.POTION, ItemPotion.WATER_BREATHING, 1, 1, 15));
        pools.put(potion.build(), new RollEntry(2, 0, potion.getTotalWeight()));

        // Bedrock 1.21.130 的海螺盔甲池带池级 random_chance=0.2：整池只有 20% 概率抽取，命中后按权重出 1 件
        // Bedrock 1.21.130's nautilus armor pool has a pool-level random_chance=0.2: the whole pool
        // rolls only 20% of the time and then yields one weighted piece
        final PoolBuilder nautilus = new PoolBuilder()
            .register(new ItemEntry(ItemNamespaceId.COPPER_NAUTILUS_ARMOR, 100))
            .register(new ItemEntry(ItemNamespaceId.IRON_NAUTILUS_ARMOR, 50))
            .register(new ItemEntry(ItemNamespaceId.GOLDEN_NAUTILUS_ARMOR, 25))
            .register(new ItemEntry(ItemNamespaceId.DIAMOND_NAUTILUS_ARMOR, 10));
        pools.put(nautilus.build(), new RollEntry(1, nautilus.getTotalWeight(), 0.2f));
    }

    public static BuriedTreasureChest get() {
        return INSTANCE;
    }
}
