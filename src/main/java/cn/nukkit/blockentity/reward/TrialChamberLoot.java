package cn.nukkit.blockentity.reward;

import cn.nukkit.item.Item;
import cn.nukkit.item.ItemArrow;
import cn.nukkit.item.ItemPotion;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.potion.Potion;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 试炼密室战利品表硬编码，内容照抄原版 trial_chambers/*.json；MOT 没有 JSON 战利品表引擎。
 * <p>
 * Hardcoded trial-chamber loot mirroring vanilla's trial_chambers/*.json because MOT has no
 * JSON loot-table engine; weights and roll counts match JE.
 */
public final class TrialChamberLoot {

    public static final String REWARD = "chests/trial_chambers/reward";
    public static final String REWARD_COMMON = "chests/trial_chambers/reward_common";
    public static final String REWARD_RARE = "chests/trial_chambers/reward_rare";
    public static final String REWARD_UNIQUE = "chests/trial_chambers/reward_unique";
    public static final String REWARD_OMINOUS = "chests/trial_chambers/reward_ominous";
    public static final String REWARD_OMINOUS_COMMON = "chests/trial_chambers/reward_ominous_common";
    public static final String REWARD_OMINOUS_RARE = "chests/trial_chambers/reward_ominous_rare";
    public static final String REWARD_OMINOUS_UNIQUE = "chests/trial_chambers/reward_ominous_unique";

    private static final int[] BOOK_RARE_A = {
            Enchantment.ID_DAMAGE_ALL,
            Enchantment.ID_DAMAGE_ARTHROPODS,
            Enchantment.ID_EFFICIENCY,
            Enchantment.ID_FORTUNE_DIGGING,
            Enchantment.ID_SILK_TOUCH,
            Enchantment.ID_PROTECTION_FALL
    };
    private static final int[] BOOK_RARE_B = {
            Enchantment.ID_TRIDENT_RIPTIDE,
            Enchantment.ID_TRIDENT_LOYALTY,
            Enchantment.ID_TRIDENT_CHANNELING,
            Enchantment.ID_TRIDENT_IMPALING,
            Enchantment.ID_MENDING
    };
    private static final int[] BOOK_OMINOUS_A = {
            Enchantment.ID_KNOCKBACK,
            Enchantment.ID_BOW_KNOCKBACK,
            Enchantment.ID_DAMAGE_SMITE,
            Enchantment.ID_LOOTING,
            Enchantment.ID_CROSSBOW_MULTISHOT
    };
    private static final int[] BOOK_OMINOUS_B = {
            Enchantment.ID_BREACH,
            Enchantment.ID_DENSITY
    };

    private static final Weighted[] COMMON = {
            new Weighted(4, random -> item("minecraft:arrow", between(random, 2, 8))),
            new Weighted(4, random -> tippedArrow(ItemPotion.POISON, between(random, 2, 8))),
            new Weighted(4, random -> item("minecraft:emerald", between(random, 2, 4))),
            new Weighted(3, random -> item("minecraft:wind_charge", between(random, 1, 3))),
            new Weighted(3, random -> item("minecraft:iron_ingot", between(random, 1, 4))),
            new Weighted(3, random -> item("minecraft:honey_bottle", between(random, 1, 2))),
            new Weighted(2, random -> ominousBottle(between(random, 0, 1))),
            new Weighted(1, random -> item("minecraft:wind_charge", between(random, 4, 12))),
            new Weighted(1, random -> item("minecraft:diamond", between(random, 1, 2)))
    };

    private static final Weighted[] RARE = {
            new Weighted(3, random -> item("minecraft:emerald", between(random, 2, 4))),
            new Weighted(3, TrialChamberLoot::damagedShield),
            new Weighted(3, random -> enchantWithLevels(item("minecraft:bow", 1), 5, 15, random)),
            new Weighted(2, random -> enchantWithLevels(item("minecraft:crossbow", 1), 5, 20, random)),
            new Weighted(2, random -> enchantWithLevels(item("minecraft:iron_axe", 1), 0, 10, random)),
            new Weighted(2, random -> enchantWithLevels(item("minecraft:iron_chestplate", 1), 0, 10, random)),
            new Weighted(2, random -> item("minecraft:golden_carrot", between(random, 1, 2))),
            new Weighted(2, random -> enchantedBook(random, BOOK_RARE_A)),
            new Weighted(2, random -> enchantedBook(random, BOOK_RARE_B)),
            new Weighted(1, random -> enchantWithLevels(item("minecraft:diamond_chestplate", 1), 5, 15, random)),
            new Weighted(1, random -> enchantWithLevels(item("minecraft:diamond_axe", 1), 5, 15, random))
    };

    private static final Weighted[] UNIQUE = {
            new Weighted(4, random -> item("minecraft:golden_apple", 1)),
            new Weighted(3, random -> item("minecraft:bolt_armor_trim_smithing_template", 1)),
            new Weighted(2, random -> item("minecraft:guster_banner_pattern", 1)),
            new Weighted(2, random -> item("minecraft:music_disc_precipice", 1)),
            new Weighted(1, random -> item("minecraft:trident", 1))
    };

    private static final Weighted[] OMINOUS_COMMON = {
            new Weighted(5, random -> item("minecraft:emerald", between(random, 4, 10))),
            new Weighted(4, random -> item("minecraft:wind_charge", between(random, 8, 12))),
            new Weighted(3, random -> tippedArrow(Potion.SLOWNESS_IV, between(random, 4, 12))),
            new Weighted(2, random -> item("minecraft:diamond", between(random, 2, 3))),
            new Weighted(1, random -> ominousBottle(between(random, 2, 4)))
    };

    private static final Weighted[] OMINOUS_RARE = {
            new Weighted(5, random -> item("minecraft:emerald_block", 1)),
            new Weighted(4, random -> item("minecraft:iron_block", 1)),
            new Weighted(4, random -> enchantWithLevels(item("minecraft:crossbow", 1), 5, 20, random)),
            new Weighted(3, random -> item("minecraft:golden_apple", 1)),
            new Weighted(3, random -> enchantWithLevels(item("minecraft:diamond_axe", 1), 10, 20, random)),
            new Weighted(3, random -> enchantWithLevels(item("minecraft:diamond_chestplate", 1), 10, 20, random)),
            new Weighted(2, random -> enchantedBook(random, BOOK_OMINOUS_A)),
            new Weighted(2, random -> enchantedBook(random, BOOK_OMINOUS_B)),
            new Weighted(2, random -> enchantedBook(random, new int[]{Enchantment.ID_WIND_BURST}, 1)),
            new Weighted(1, random -> item("minecraft:diamond_block", 1))
    };

    private static final Weighted[] OMINOUS_UNIQUE = {
            new Weighted(3, random -> item("minecraft:enchanted_golden_apple", 1)),
            new Weighted(3, random -> item("minecraft:flow_armor_trim_smithing_template", 1)),
            new Weighted(2, random -> item("minecraft:flow_banner_pattern", 1)),
            new Weighted(1, random -> item("minecraft:music_disc_creator", 1)),
            new Weighted(1, random -> item("minecraft:heavy_core", 1))
    };

    private TrialChamberLoot() {
    }

    /**
     * @param lootTable NBT 里的表名，可以是 {@code loot_tables/chests/.../reward.json} 或
     *                  {@code minecraft:chests/.../reward} 两种写法
     *                  <p>
     *                  The table name from NBT, either {@code loot_tables/chests/.../reward.json} or
     *                  {@code minecraft:chests/.../reward}
     */
    public static List<Item> roll(String lootTable, Random random) {
        String table = normalize(lootTable);
        if (table == null) {
            return List.of();
        }
        List<Item> items = switch (table) {
            case REWARD -> rollReward(random, false);
            case REWARD_OMINOUS -> rollReward(random, true);
            case REWARD_COMMON -> single(COMMON, random);
            case REWARD_RARE -> single(RARE, random);
            case REWARD_UNIQUE -> single(UNIQUE, random);
            case REWARD_OMINOUS_COMMON -> single(OMINOUS_COMMON, random);
            case REWARD_OMINOUS_RARE -> single(OMINOUS_RARE, random);
            case REWARD_OMINOUS_UNIQUE -> single(OMINOUS_UNIQUE, random);
            default -> new ArrayList<>();
        };
        // 物品 id 在 legacy 映射里找不到时会退化成空气，弹出空气不可见也不可拾取，直接丢弃。
        // Unknown item ids degrade to air, which would eject an invisible, unpickupable stack.
        items.removeIf(Item::isNull);
        return items;
    }

    private static List<Item> rollReward(Random random, boolean ominous) {
        Weighted[] common = ominous ? OMINOUS_COMMON : COMMON;
        Weighted[] rare = ominous ? OMINOUS_RARE : RARE;
        Weighted[] unique = ominous ? OMINOUS_UNIQUE : UNIQUE;

        List<Item> items = new ArrayList<>();
        // 池1：稀有 w8 / 普通 w2；池2：普通 1-3 次；池3：预兆 75%、普通 25% 的独有表。
        // Pool 1: rare w8 / common w2; pool 2: common 1-3 times; pool 3: unique at 75% (ominous) / 25%.
        items.add(pick(random, rare, 8, common, 2));
        int commonRolls = between(random, 1, 3);
        for (int i = 0; i < commonRolls; i++) {
            items.add(roll(common, random));
        }
        if (random.nextDouble() < (ominous ? 0.75 : 0.25)) {
            items.add(roll(unique, random));
        }
        return items;
    }

    private static List<Item> single(Weighted[] table, Random random) {
        List<Item> items = new ArrayList<>(1);
        items.add(roll(table, random));
        return items;
    }

    private static Item pick(Random random, Weighted[] first, int firstWeight, Weighted[] second, int secondWeight) {
        return random.nextInt(firstWeight + secondWeight) < firstWeight
                ? roll(first, random)
                : roll(second, random);
    }

    private static Item roll(Weighted[] table, Random random) {
        int total = 0;
        for (Weighted entry : table) {
            total += entry.weight();
        }
        int remaining = random.nextInt(total);
        for (Weighted entry : table) {
            remaining -= entry.weight();
            if (remaining < 0) {
                return entry.roll().apply(random);
            }
        }
        return Item.get(0);
    }

    private static Item item(String namespaceId, int count) {
        Item item = Item.fromString(namespaceId);
        item.setCount(count);
        return item;
    }

    private static Item tippedArrow(int potionId, int count) {
        return new ItemArrow(ItemArrow.TIPPED_ARROW + potionId, count);
    }

    private static Item ominousBottle(int amplifier) {
        Item item = item("minecraft:ominous_bottle", 1);
        item.setDamage(amplifier);
        return item;
    }

    private static Item damagedShield(Random random) {
        Item shield = item("minecraft:shield", 1);
        shield.setDamage((int) (shield.getMaxDurability() * (0.5 + random.nextDouble() * 0.5)));
        return shield;
    }

    private static Item enchantedBook(Random random, int[] enchantmentIds) {
        return enchantedBook(random, enchantmentIds, 0);
    }

    /**
     * @param fixedLevel 0 表示随机 1..最大等级，正数表示固定等级
     *                   <p>
     *                   0 means a random level from 1 to the maximum, a positive value is a fixed level
     */
    private static Item enchantedBook(Random random, int[] enchantmentIds, int fixedLevel) {
        Item book = item("minecraft:enchanted_book", 1);
        Enchantment enchantment = Enchantment.getEnchantment(enchantmentIds[random.nextInt(enchantmentIds.length)]);
        int level = fixedLevel > 0 ? fixedLevel : between(random, 1, Math.max(1, enchantment.getMaxLevel()));
        book.addEnchantment(enchantment.setLevel(level));
        return book;
    }

    /**
     * 原版按附魔等级走附魔表；MOT 没有该表，这里按等级区间的 1/5 折算成一条随机可附魔词条的等级。
     * <p>
     * Vanilla rolls the enchanting table; MOT converts the range to about 1/5 of a random applicable
     * enchantment's level.
     */
    private static Item enchantWithLevels(Item item, int minLevel, int maxLevel, Random random) {
        List<Integer> applicable = new ArrayList<>();
        for (Enchantment enchantment : Enchantment.getRegisteredEnchantments()) {
            if (enchantment.canEnchant(item)) {
                applicable.add(enchantment.getId());
            }
        }
        if (applicable.isEmpty()) {
            return item;
        }
        Enchantment enchantment = Enchantment.getEnchantment(applicable.get(random.nextInt(applicable.size())));
        int level = Math.max(1, between(random, minLevel, maxLevel) / 5);
        item.addEnchantment(enchantment.setLevel(Math.min(level, enchantment.getMaxLevel())));
        return item;
    }

    private static int between(Random random, int min, int max) {
        return max <= min ? min : min + random.nextInt(max - min + 1);
    }

    private static String normalize(String lootTable) {
        if (lootTable == null || lootTable.isBlank()) {
            return null;
        }
        String normalized = lootTable.trim();
        int namespaceSeparator = normalized.indexOf(':');
        if (namespaceSeparator >= 0) {
            normalized = normalized.substring(namespaceSeparator + 1);
        }
        if (normalized.startsWith("loot_tables/")) {
            normalized = normalized.substring("loot_tables/".length());
        }
        if (normalized.endsWith(".json")) {
            normalized = normalized.substring(0, normalized.length() - ".json".length());
        }
        return normalized;
    }

    @FunctionalInterface
    private interface Roll {

        Item apply(Random random);
    }

    private record Weighted(int weight, Roll roll) {
    }
}
