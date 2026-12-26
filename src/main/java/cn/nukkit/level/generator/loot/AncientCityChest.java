package cn.nukkit.level.generator.loot;

import cn.nukkit.block.BlockID;
import cn.nukkit.inventory.InventoryType;
import cn.nukkit.item.*;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 远古城市箱子战利品：普通箱 5–10 抽主池 + 1 抽饰纹池，冰窖箱 4–10 抽，对应
 * {@code loot_table/chests/ancient_city} 与 {@code ancient_city_ice_box}。
 * <p>
 * Ancient city chest loot: 5-10 rolls from the main pool plus one trim roll, or 4-10 rolls for the
 * ice box, mirroring the vanilla tables. This table needs string-id items (echo shard, armor trims),
 * potion metadata, swift-sneak books and damaged/enchanted gear, which numeric {@code ItemEntry}
 * ids cannot express; enchantment and durability amounts are approximated from the level ranges.
 * <p>
 * 冰窖的迷之炖菜在原版同时写夜视与失明两种效果，Bedrock 物品元数据只能带一种，因此这里按等概率
 * 取夜视（0）或失明（3），并把不可堆叠的数量钳到 1；不为多效果扩展物品模型。
 * <p>
 * The ice-box suspicious stew carries night vision and blindness in vanilla, while Bedrock item
 * metadata can only hold one effect, so this picks night vision (0) or blindness (3) with equal
 * probability and clamps the unstackable count to 1; the item model is not extended for multiple
 * effects.
 */
public final class AncientCityChest {

    private static final int SIZE = InventoryType.CHEST.getDefaultSize();

    private static final Entry[] CITY = {
            entry(1, 1, 2, random -> Item.get(Item.GOLDEN_APPLE_ENCHANTED)),
            entry(1, 1, 1, random -> Item.get(Item.RECORD_OTHERSIDE)),
            entry(2, 1, 1, random -> Item.get(Item.COMPASS)),
            entry(2, 1, 2, random -> Item.getBlockItem(BlockID.SCULK_CATALYST)),
            entry(2, 1, 1, random -> damaged(Item.get(Item.DIAMOND_HOE), random, 30, 50)),
            entry(2, 1, 1, random -> Item.get(Item.LEAD)),
            entry(2, 1, 1, random -> Item.get(Item.DIAMOND_HORSE_ARMOR)),
            entry(2, 1, 5, random -> Item.get(Item.LEATHER)),
            entry(2, 1, 1, random -> Item.get(Item.RECORD_13)),
            entry(2, 1, 1, random -> Item.get(Item.RECORD_CAT)),
            entry(2, 1, 1, random -> enchanted(Item.get(Item.DIAMOND_LEGGINGS), random, 30, 50)),
            entry(3, 1, 1, AncientCityChest::swiftSneakBook),
            entry(3, 4, 10, random -> Item.getBlockItem(BlockID.SCULK)),
            entry(3, 1, 3, random -> Item.getBlockItem(BlockID.SCULK_SENSOR)),
            entry(3, 1, 4, random -> Item.getBlockItem(BlockID.CANDLE)),
            entry(3, 1, 15, random -> Item.get(Item.AMETHYST_SHARD)),
            entry(3, 1, 3, random -> Item.get(Item.EXPERIENCE_BOTTLE)),
            entry(3, 1, 15, random -> Item.get(Item.GLOW_BERRIES)),
            entry(3, 1, 1, random -> enchanted(Item.get(Item.IRON_LEGGINGS), random, 20, 39)),
            entry(3, 1, 1, random -> Item.getBlockItem(BlockID.CHISELED_SOULSHALE)),
            entry(4, 1, 3, random -> new ItemEchoShard()),
            entry(4, 1, 3, random -> Item.get(Item.DISC_FRAGMENT_5)),
            entry(5, 1, 3, random -> new ItemPotion(ItemPotion.REGENERATION_II)),
            entry(5, 1, 1, AncientCityChest::randomEnchantedBook),
            entry(5, 3, 10, random -> Item.get(Item.BOOK)),
            entry(5, 1, 15, random -> Item.get(Item.BONE)),
            entry(5, 1, 15, random -> Item.getBlockItem(BlockID.SOUL_TORCH)),
            entry(7, 6, 15, random -> Item.get(Item.COAL)),
    };

    private static final Entry[] CITY_TRIM = {
            empty(75),
            entry(4, 1, 1, random -> new ItemWardArmorTrimSmithingTemplate()),
            entry(1, 1, 1, random -> new ItemSilenceArmorTrimSmithingTemplate()),
    };

    private static final Entry[] ICE_BOX = {
            entry(1, 2, 6, random -> Item.get(Item.SUSPICIOUS_STEW, random.nextBoolean() ? 0 : 3)),
            entry(1, 1, 10, random -> Item.get(Item.GOLDEN_CARROT)),
            entry(1, 1, 10, random -> Item.get(Item.BAKED_POTATO)),
            entry(2, 2, 6, random -> Item.getBlockItem(BlockID.PACKED_ICE)),
            entry(4, 2, 6, random -> Item.get(Item.SNOWBALL)),
    };

    private AncientCityChest() {
    }

    /**
     * 普通远古城市箱子：主池 5–10 抽，饰纹模板池 1 抽。
     * <p>
     * Regular ancient city chest: 5-10 main rolls and one armor-trim roll.
     */
    public static void create(ListTag<CompoundTag> items, NukkitRandom random) {
        CompoundTag[] slots = new CompoundTag[SIZE];
        roll(slots, random, CITY, 5, 10);
        roll(slots, random, CITY_TRIM, 1, 1);
        write(items, slots);
    }

    /**
     * 冰窖箱：食物与浮冰 4–10 抽，不掷饰纹池。
     * <p>
     * Ice box chest: 4-10 food/packed-ice rolls, no trim roll.
     */
    public static void createIceBox(ListTag<CompoundTag> items, NukkitRandom random) {
        CompoundTag[] slots = new CompoundTag[SIZE];
        roll(slots, random, ICE_BOX, 4, 10);
        write(items, slots);
    }

    private static void roll(CompoundTag[] slots, NukkitRandom random, Entry[] table, int minRolls, int maxRolls) {
        int rolls = minRolls + random.nextBoundedInt(maxRolls - minRolls + 1);
        for (int i = 0; i < rolls; i++) {
            Item item = pick(table, random).create(random);
            if (item == null || item.isNull()) {
                continue;
            }
            RandomizableContainer.clampCount(item);
            // 钳制后可能变成空堆（上限为 0 的物品），不能再占槽位
            // Clamping may leave an empty stack (max stack 0); it must not take a slot
            if (item.isNull()) {
                continue;
            }
            int slot = RandomizableContainer.findEmptySlot(slots, random);
            if (slot < 0) {
                return;
            }
            slots[slot] = NBTIO.putItemHelper(item, slot);
        }
    }

    private static Entry pick(Entry[] table, NukkitRandom random) {
        int total = 0;
        for (Entry entry : table) {
            total += entry.weight();
        }
        int roll = random.nextBoundedInt(total);
        for (Entry entry : table) {
            roll -= entry.weight();
            if (roll < 0) {
                return entry;
            }
        }
        return table[table.length - 1];
    }

    private static void write(ListTag<CompoundTag> items, CompoundTag[] slots) {
        for (int slot = 0; slot < slots.length; slot++) {
            items.add(slots[slot] == null ? NBTIO.putItemHelper(Item.get(BlockID.AIR), slot) : slots[slot]);
        }
    }

    private static Entry entry(int weight, int minCount, int maxCount, Function<NukkitRandom, Item> factory) {
        return new Entry(weight, minCount, maxCount, factory);
    }

    private static Entry empty(int weight) {
        return new Entry(weight, 0, 0, random -> null);
    }

    /**
     * 工具按原版 {@code set_damage 0.8–1.0} 与 {@code enchant_with_levels} 处理；等级按 /15 折算成
     * 附魔等级，原版精确的附魔费用曲线不在这里复刻。
     * <p>
     * Tools get the vanilla {@code set_damage 0.8-1.0} plus {@code enchant_with_levels}; levels are
     * converted to enchantment levels by /15 because the exact vanilla cost curve is not reproduced.
     */
    private static Item damaged(Item item, NukkitRandom random, int minLevel, int maxLevel) {
        int durability = item.getMaxDurability();
        if (durability > 0) {
            // set_damage 0.8-1.0 表示剩余耐久比例，而不是损失比例
            // set_damage 0.8-1.0 is the remaining durability fraction, not the lost fraction
            int remaining = durability * (80 + random.nextBoundedInt(21)) / 100;
            item.setDamage(Math.max(0, durability - remaining));
        }
        return enchanted(item, random, minLevel, maxLevel);
    }

    private static Item enchanted(Item item, NukkitRandom random, int minLevel, int maxLevel) {
        Enchantment template = randomEnchantment(item, random);
        if (template == null) {
            return item;
        }
        Enchantment enchantment = Enchantment.getEnchantment(template.getId());
        int level = minLevel + random.nextBoundedInt(maxLevel - minLevel + 1);
        enchantment.setLevel(Math.max(1, Math.min(enchantment.getMaxLevel(), level / 15)));
        item.addEnchantment(enchantment);
        return item;
    }

    private static Enchantment randomEnchantment(Item item, NukkitRandom random) {
        List<Enchantment> candidates = new ArrayList<>();
        for (Enchantment enchantment : Enchantment.getEnchantments()) {
            if (enchantment != null && enchantment.getId() != Enchantment.CUSTOM_ENCHANTMENT_ID
                    && enchantment.canEnchant(item)) {
                candidates.add(enchantment);
            }
        }
        return candidates.isEmpty() ? null : candidates.get(random.nextBoundedInt(candidates.size()));
    }

    private static Item swiftSneakBook(NukkitRandom random) {
        Item book = Item.get(Item.ENCHANTED_BOOK);
        Enchantment enchantment = Enchantment.getEnchantment(Enchantment.ID_SWIFT_SNEAK);
        enchantment.setLevel(1 + random.nextBoundedInt(3));
        book.addEnchantment(enchantment);
        return book;
    }

    private static Item randomEnchantedBook(NukkitRandom random) {
        Item book = Item.get(Item.ENCHANTED_BOOK);
        Enchantment template = randomEnchantment(book, random);
        if (template == null) {
            return book;
        }
        Enchantment enchantment = Enchantment.getEnchantment(template.getId());
        enchantment.setLevel(1 + random.nextBoundedInt(enchantment.getMaxLevel()));
        book.addEnchantment(enchantment);
        return book;
    }

    private record Entry(int weight, int minCount, int maxCount, Function<NukkitRandom, Item> factory) {

        Item create(NukkitRandom random) {
            Item item = this.factory.apply(random);
            if (item == null) {
                return null;
            }
            item.setCount(this.minCount == this.maxCount
                    ? this.minCount
                    : this.minCount + random.nextBoundedInt(this.maxCount - this.minCount + 1));
            return item;
        }
    }
}
