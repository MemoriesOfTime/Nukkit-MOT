package cn.nukkit.level.generator.loot;

import cn.nukkit.MockServer;
import cn.nukkit.item.Item;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.item.enchantment.EnchantmentType;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.utils.Identifier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

/**
 * 战利品池顺序与同种子可复现性。
 * <p>
 * Loot pool ordering and same-seed reproducibility.
 */
class RandomizableContainerTest {

    @BeforeAll
    static void initializeServer() {
        MockServer.init();
    }

    @Test
    void poolsKeepRegistrationOrder() {
        Table table = new Table();

        assertInstanceOf(LinkedHashMap.class, table.pools);
        assertEquals(List.of(table.first, table.second, table.third),
                new ArrayList<>(table.pools.keySet()));
    }

    @Test
    void independentTablesProduceTheSameChestForOneSeed() {
        List<String> first = roll(new Table(), 42L);
        List<String> second = roll(new Table(), 42L);

        assertEquals(first, second);
    }

    private static List<String> roll(RandomizableContainer table, long seed) {
        ListTag<CompoundTag> items = new ListTag<>("Items");
        table.create(items, new NukkitRandom(seed));
        List<String> tags = new ArrayList<>(items.size());
        for (CompoundTag item : items.getAll()) {
            tags.add(item.toString());
        }
        return tags;
    }

    @Test
    void poolChanceCanSkipTheWholePool() {
        assertEquals(0, nonAir(new ChanceTable(0.0f), 1L));
        assertEquals(1, nonAir(new ChanceTable(1.0f), 1L));
    }

    @Test
    void pluginEnchantmentsCannotBecomeUnknownNumericLoot() {
        Enchantment plugin = new Enchantment(new Identifier("test", "demo"), "demo",
                Enchantment.Rarity.COMMON, EnchantmentType.ALL) {};
        Item sword = Item.get(Item.DIAMOND_SWORD);
        try (var registry = mockStatic(Enchantment.class, CALLS_REAL_METHODS)) {
            registry.when(Enchantment::getEnchantments).thenReturn(new Enchantment[]{plugin});
            RandomizableContainer.applyRandomEnchantment(sword, NukkitRandom.seeded(2));
            assertFalse(sword.hasEnchantments());
        }
    }

    private static int nonAir(RandomizableContainer table, long seed) {
        ListTag<CompoundTag> items = new ListTag<>("Items");
        table.create(items, new NukkitRandom(seed));
        int count = 0;
        for (CompoundTag item : items.getAll()) {
            if (item.getShort("id") != 0 || item.contains("Name")) {
                count++;
            }
        }
        return count;
    }

    @Test
    void clampCountCapsUnstackableItems() {
        Item stew = Item.get(Item.SUSPICIOUS_STEW, 0, 6);
        RandomizableContainer.clampCount(stew);
        assertEquals(1, stew.getCount());

        Item sword = Item.get(Item.DIAMOND_SWORD, 0, 4);
        RandomizableContainer.clampCount(sword);
        assertEquals(1, sword.getCount());

        Item diamond = Item.get(Item.DIAMOND, 0, 10);
        RandomizableContainer.clampCount(diamond);
        assertEquals(10, diamond.getCount());
    }

    /**
     * 三个池的权重和数量都不同，便于从输出判断池的消费顺序。
     * <p>
     * Three pools with distinct weights and counts, so the output exposes the pool consumption order.
     */
    private static final class Table extends RandomizableContainer {
        private final List<ItemEntry> first;
        private final List<ItemEntry> second;
        private final List<ItemEntry> third;

        private Table() {
            super(new HashMap<>(), 27);

            PoolBuilder first = new PoolBuilder().register(new ItemEntry(Item.DIAMOND, 1));
            this.first = first.build();
            this.pools.put(this.first, new RollEntry(1, first.getTotalWeight()));

            PoolBuilder second = new PoolBuilder().register(new ItemEntry(Item.GOLD_INGOT, 0, 5, 2, 2));
            this.second = second.build();
            this.pools.put(this.second, new RollEntry(2, second.getTotalWeight()));

            PoolBuilder third = new PoolBuilder().register(new ItemEntry(Item.EMERALD, 0, 4, 1, 3));
            this.third = third.build();
            this.pools.put(this.third, new RollEntry(3, third.getTotalWeight()));
        }
    }

    /**
     * 单池、可配置池级概率。
     * <p>
     * One pool with a configurable pool-level chance.
     */
    private static final class ChanceTable extends RandomizableContainer {

        private ChanceTable(float chance) {
            super(new HashMap<>(), 27);
            PoolBuilder pool = new PoolBuilder().register(new ItemEntry(Item.DIAMOND, 1));
            this.pools.put(pool.build(), new RollEntry(1, pool.getTotalWeight(), chance));
        }
    }
}
