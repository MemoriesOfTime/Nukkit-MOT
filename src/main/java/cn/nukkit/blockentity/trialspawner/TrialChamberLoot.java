package cn.nukkit.blockentity.trialspawner;

import cn.nukkit.item.Item;
import cn.nukkit.item.ItemPotion;

import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.function.Supplier;

/**
 * 试炼密室刷怪笼的硬编码战利品表（对应原版 loot_table/spawners/**，每个表单池单次抽取）。
 * <p>
 * Hard-coded trial chamber spawner loot tables (one pool, one roll each, mirroring loot_table/spawners/**).
 * Items that MOT cannot resolve, such as the trial keys before they are registered, are skipped instead of
 * being replaced by an unrelated item.
 */
public final class TrialChamberLoot {

    public static final String TRIAL_CHAMBER_KEY = "loot_tables/spawners/trial_chamber/key.json";
    public static final String TRIAL_CHAMBER_CONSUMABLES = "loot_tables/spawners/trial_chamber/consumables.json";
    public static final String OMINOUS_TRIAL_CHAMBER_KEY = "loot_tables/spawners/ominous/trial_chamber/key.json";
    public static final String OMINOUS_TRIAL_CHAMBER_CONSUMABLES = "loot_tables/spawners/ominous/trial_chamber/consumables.json";

    private static final Entry[] EMPTY = new Entry[0];

    private static final Entry[] KEY = {
            new Entry(1, 1, 1, () -> Item.fromString("minecraft:trial_key")),
    };

    private static final Entry[] OMINOUS_KEY = {
            new Entry(1, 1, 1, () -> Item.fromString("minecraft:ominous_trial_key")),
    };

    private static final Entry[] CONSUMABLES = {
            new Entry(3, 1, 1, () -> Item.fromString("minecraft:cooked_chicken")),
            new Entry(3, 1, 3, () -> Item.fromString("minecraft:bread")),
            new Entry(2, 1, 3, () -> Item.fromString("minecraft:baked_potato")),
            new Entry(1, 1, 1, () -> new ItemPotion(ItemPotion.REGENERATION)),
            new Entry(1, 1, 1, () -> new ItemPotion(ItemPotion.SPEED)),
    };

    private static final Entry[] OMINOUS_CONSUMABLES = {
            new Entry(3, 1, 2, () -> Item.fromString("minecraft:cooked_beef")),
            new Entry(3, 2, 4, () -> Item.fromString("minecraft:baked_potato")),
            new Entry(2, 1, 2, () -> Item.fromString("minecraft:golden_carrot")),
            new Entry(1, 1, 1, () -> new ItemPotion(ItemPotion.REGENERATION)),
            new Entry(1, 1, 1, () -> new ItemPotion(ItemPotion.STRENGTH)),
    };

    private TrialChamberLoot() {
    }

    public static List<Item> roll(String tableId, Random random) {
        Entry[] table = resolve(tableId);
        if (table.length == 0) {
            return List.of();
        }
        Entry entry = pick(table, random);
        Item item = entry == null ? null : entry.create(random);
        return item == null ? List.of() : List.of(item);
    }

    private static Entry[] resolve(String tableId) {
        return switch (normalize(tableId)) {
            case "spawners/trial_chamber/key" -> KEY;
            case "spawners/trial_chamber/consumables" -> CONSUMABLES;
            case "spawners/ominous/trial_chamber/key" -> OMINOUS_KEY;
            case "spawners/ominous/trial_chamber/consumables" -> OMINOUS_CONSUMABLES;
            default -> EMPTY;
        };
    }

    /**
     * 原版存档写的是 loot_tables/... 路径，JE 导出写的是 minecraft:... 名字，两种都归一到同一后缀。
     * <p>
     * Bedrock saves use loot_tables/... paths while JE exports use minecraft:... names; both normalise to
     * the same suffix.
     */
    private static String normalize(String tableId) {
        if (tableId == null) {
            return "";
        }
        String id = tableId.toLowerCase(Locale.ROOT);
        if (id.startsWith("minecraft:")) {
            id = id.substring("minecraft:".length());
        }
        if (id.startsWith("loot_tables/")) {
            id = id.substring("loot_tables/".length());
        }
        if (id.endsWith(".json")) {
            id = id.substring(0, id.length() - ".json".length());
        }
        return id;
    }

    private static Entry pick(Entry[] table, Random random) {
        int total = 0;
        for (Entry entry : table) {
            total += entry.weight();
        }
        int roll = random.nextInt(total);
        for (Entry entry : table) {
            roll -= entry.weight();
            if (roll < 0) {
                return entry;
            }
        }
        return null;
    }

    private record Entry(int weight, int minCount, int maxCount, Supplier<Item> factory) {

        Item create(Random random) {
            Item item = this.factory.get();
            if (item == null || item.isNull()) {
                return null;
            }
            item.setCount(this.minCount + random.nextInt(this.maxCount - this.minCount + 1));
            return item;
        }
    }
}
