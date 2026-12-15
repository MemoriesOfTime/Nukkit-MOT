package cn.nukkit.level.generator.loot;

import cn.nukkit.block.BlockID;
import cn.nukkit.item.Item;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import com.google.common.collect.Lists;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class RandomizableContainer {
    protected final Map<List<ItemEntry>, RollEntry> pools;
    protected final int size;

    public RandomizableContainer(final Map<List<ItemEntry>, RollEntry> pools, final int size) {
        // 池顺序决定随机数消费顺序；按插入顺序保存，否则 HashMap 的键身份哈希会让同一种子
        // 在不同 JVM 里产出不同箱子
        // Pool order drives random consumption; keep insertion order, otherwise HashMap identity
        // hashes make one seed produce different chests across JVMs
        this.pools = new LinkedHashMap<>(pools);
        this.size = size;
    }

    public final void create(final ListTag<CompoundTag> list, final NukkitRandom random) {
        final CompoundTag[] tags = new CompoundTag[size];

        pools.forEach((pool, roll) -> {
            // 原版池级 random_chance 在抽取前判定；失败时不消费池内权重/数量随机数。
            // NukkitRandom.nextFloat 在该随机源上严重偏置（只落在 0/1 附近），这里用千分比整数抽样。
            // Vanilla pool-level random_chance is checked before rolling; a failure consumes no
            // in-pool weight/count randomness. NukkitRandom.nextFloat is heavily biased on this
            // source (it lands near 0 or 1), so sample an integer per-mille value instead.
            int chance = Math.round(roll.getChance() * 1000);
            if (chance < 1000 && random.nextBoundedInt(1000) >= chance) {
                return;
            }
            for (int i = roll.getMin() == -1 ? roll.getMax() : random.nextRange(roll.getMin(), roll.getMax()); i > 0; --i) {
                int result = random.nextBoundedInt(roll.getTotalWeight());
                for (final ItemEntry entry : pool) {
                    result -= entry.getWeight();
                    if (result < 0) {
                        final Item item = entry.create(random);
                        // 空气条目只参与权重，不产出物品，也不能顶掉已放入的战利品
                        // Air entries only weigh in the roll: they produce nothing and must not evict placed loot
                        if (item.isNull()) {
                            break;
                        }
                        // 不可堆叠物品（药水等）按上限压到 1，写入 NBT 时也是载入方钳制后的结果
                        // Unstackable items (potions, ...) clamp to 1, matching what the NBT loader would keep
                        clampCount(item);
                        if (item.getId() == Item.ENCHANT_BOOK && item.getEnchantments().length == 0) {
                            // 用传入的 random 而不是全局随机源，同一世界种子下结果可复现
                            // Use the supplied random instead of the global one so a seed reproduces the book
                            final Enchantment enchantment = Enchantment.getEnchantment(random.nextBoundedInt(36));
                            // nextFloat 在本随机源上偏置到约 0/1，千分比整数抽样才是真实的 30%
                            // nextFloat is biased toward 0/1 on this source; an integer per-mille
                            // draw gives the real 30%
                            if (random.nextBoundedInt(100) < 30) {
                                enchantment.setLevel(1 + random.nextBoundedInt(enchantment.getMaxLevel()));
                            }
                            item.addEnchantment(enchantment);
                        }
                        final int index = findEmptySlot(tags, random);
                        if (index < 0) {
                            break;
                        }
                        tags[index] = NBTIO.putItemHelper(item, index);
                        break;
                    }
                }
            }
        });

        for (int i = 0; i < tags.length; i++) {
            if (tags[i] == null) {
                list.add(i, NBTIO.putItemHelper(Item.get(BlockID.AIR), i));
            } else {
                list.add(i, tags[i]);
            }
        }
    }

    /**
     * 写入 NBT 前把数量压到物品的最大堆叠数；{@code NBTIO.getItemHelper} 读回时同样会钳制，
     * 不钳制会写出载入后立即改变的数量。
     * <p>
     * Clamps the count to the item's max stack size before the NBT write; the loader clamps the same
     * way, so writing an unclamped count would produce a value that changes as soon as it is read back.
     */
    static void clampCount(final Item item) {
        item.setCount(Math.min(item.getCount(), item.getMaxStackSize()));
    }

    /**
     * 从随机槽位起找第一个空槽，容器满时返回 -1；避免多次抽取落在同一槽位互相覆盖。
     * <p>
     * Returns the first empty slot at or after a random index, or -1 when the container is full, so
     * repeated rolls never overwrite each other. Also used by loot tables that build their slots
     * directly.
     */
    static int findEmptySlot(final CompoundTag[] tags, final NukkitRandom random) {
        int index = random.nextBoundedInt(tags.length);
        for (int i = 0; i < tags.length; i++) {
            if (tags[index] == null) {
                return index;
            }
            index = (index + 1) % tags.length;
        }
        return -1;
    }

    /**
     * 一个池的抽取参数：rolls 范围、总权重与池级概率；{@code chance < 1} 时先做一次千分比判定。
     * <p>
     * One pool's roll range, total weight and pool-level chance; a {@code chance < 1} pool is
     * gated by one per-mille draw first.
     */
    protected static class RollEntry {
        private final int max;
        private final int min;
        private final int totalWeight;
        private final float chance;

        public RollEntry(final int max, final int totalWeight) {
            this(max, -1, totalWeight, 1.0f);
        }

        public RollEntry(final int max, final int totalWeight, final float chance) {
            this(max, -1, totalWeight, chance);
        }

        public RollEntry(final int max, final int min, final int totalWeight) {
            this(max, min, totalWeight, 1.0f);
        }

        public RollEntry(final int max, final int min, final int totalWeight, final float chance) {
            this.max = max;
            this.min = min;
            this.totalWeight = totalWeight;
            this.chance = chance;
        }

        public final int getMax() {
            return max;
        }

        public final int getMin() {
            return min;
        }

        public final int getTotalWeight() {
            return totalWeight;
        }

        public final float getChance() {
            return chance;
        }
    }

    protected static class ItemEntry {
        private final int id;
        private final String namespaceId;
        private final int meta;
        private final int maxCount;
        private final int minCount;
        private final int weight;
        private final boolean enchanted;

        public ItemEntry(final int id, final int weight) {
            this(id, 0, 1, 1, weight, false);
        }

        public ItemEntry(final int id, final int weight, final boolean enchanted) {
            this(id, 0, 1, 1, weight, enchanted);
        }

        public ItemEntry(final int id, final int meta, final int weight) {
            this(id, meta, 1, 1, weight, false);
        }

        public ItemEntry(final int id, final int meta, final int maxCount, final int weight) {
            this(id, meta, maxCount, 1, weight, false);
        }

        public ItemEntry(final int id, final int meta, final int maxCount, final int minCount, final int weight) {
            this(id, meta, maxCount, minCount, weight, false);
        }

        public ItemEntry(final int id, final int meta, final int maxCount, final int minCount,
                         final int weight, final boolean enchanted) {
            this.id = id;
            this.namespaceId = null;
            this.meta = meta;
            this.maxCount = maxCount;
            this.minCount = minCount;
            this.weight = weight;
            this.enchanted = enchanted;
        }

        /**
         * 没有数字 ID 的新物品（矛、饰纹模板等）用命名空间 ID 登记。
         * <p>
         * Items without a numeric id (spears, armor trims, ...) are registered by namespaced id.
         */
        public ItemEntry(final String namespaceId, final int weight) {
            this(namespaceId, 1, 1, weight, false);
        }

        public ItemEntry(final String namespaceId, final int weight, final boolean enchanted) {
            this(namespaceId, 1, 1, weight, enchanted);
        }

        /**
         * 没有数字 ID、且带数量范围的新物品（海螺盔甲、铜锭等）用命名空间 ID 登记。
         * <p>
         * Namespaced new items without a numeric id that also need a count range (nautilus armor,
         * copper ingot, ...).
         */
        public ItemEntry(final String namespaceId, final int maxCount, final int minCount, final int weight) {
            this(namespaceId, maxCount, minCount, weight, false);
        }

        private ItemEntry(final String namespaceId, final int maxCount, final int minCount,
                          final int weight, final boolean enchanted) {
            this.id = -1;
            this.namespaceId = namespaceId;
            this.meta = 0;
            this.maxCount = maxCount;
            this.minCount = minCount;
            this.weight = weight;
            this.enchanted = enchanted;
        }

        public final int getId() {
            return id;
        }

        public final int getMeta() {
            return meta;
        }

        public final int getMaxCount() {
            return maxCount;
        }

        public final int getMinCount() {
            return minCount;
        }

        public final int getWeight() {
            return weight;
        }

        Item create(final NukkitRandom random) {
            final Item item = this.namespaceId != null
                    ? Item.fromString(this.namespaceId)
                    : Item.get(this.id, this.meta, 1);
            item.setCount(this.minCount == this.maxCount
                    ? this.minCount
                    : random.nextRange(this.minCount, this.maxCount));
            if (this.enchanted) {
                applyRandomEnchantment(item, random);
            }
            return item;
        }
    }

    /**
     * 随机附加一个该物品可用的附魔，等级 1..最大等级。
     * <p>
     * Adds one random compatible enchantment at level 1..max level.
     * <p>
     * 只允许原版 {@code on_random_loot} 集合：全部非宝藏附魔，加上绑定/消失诅咒、冰霜行者与经验修补；
     * 灵魂疾行、迅捷潜行和风爆仅属于宝藏，不应出现在普通随机装备上。
     * <p>
     * Only vanilla's {@code on_random_loot} set is allowed: every non-treasure enchantment plus the
     * binding/vanishing curses, frost walker and mending; soul speed, swift sneak and wind burst are
     * treasure-only and must not appear on ordinary random gear.
     */
    protected static void applyRandomEnchantment(final Item item, final NukkitRandom random) {
        final List<Enchantment> candidates = Lists.newArrayList();
        for (final Enchantment enchantment : Enchantment.getEnchantments()) {
            if (enchantment == null || enchantment.getId() == Enchantment.CUSTOM_ENCHANTMENT_ID
                    || !enchantment.canEnchant(item) || isTreasureOnly(enchantment)) {
                continue;
            }
            candidates.add(enchantment);
        }
        if (candidates.isEmpty()) {
            return;
        }
        final Enchantment template = candidates.get(random.nextBoundedInt(candidates.size()));
        final Enchantment enchantment = Enchantment.getEnchantment(template.getId());
        enchantment.setLevel(1 + random.nextBoundedInt(enchantment.getMaxLevel()));
        item.addEnchantment(enchantment);
    }

    private static boolean isTreasureOnly(final Enchantment enchantment) {
        int id = enchantment.getId();
        return id == Enchantment.ID_SOUL_SPEED || id == Enchantment.ID_SWIFT_SNEAK
                || id == Enchantment.ID_WIND_BURST;
    }

    protected static class PoolBuilder {
        private final List<ItemEntry> pool = Lists.newArrayList();
        private int totalWeight = 0;

        public final PoolBuilder register(final ItemEntry entry) {
            pool.add(entry);
            totalWeight += entry.getWeight();
            return this;
        }

        public final List<ItemEntry> build() {
            return pool;
        }

        public final int getTotalWeight() {
            return totalWeight;
        }
    }
}
