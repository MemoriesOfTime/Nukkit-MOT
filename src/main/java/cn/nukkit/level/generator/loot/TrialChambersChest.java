package cn.nukkit.level.generator.loot;

import cn.nukkit.blockentity.reward.TrialChamberLoot;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemArrow;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.potion.Potion;

import java.util.List;
import java.util.Random;

/**
 * 试炼密室的箱子 / 木桶 / 发射器 / 饰纹陶罐战利品表，权重与数量照抄原版 {@code trial_chambers/*.json}。
 * <p>
 * Trial-chamber chest, barrel, dispenser and decorated-pot loot mirroring vanilla's
 * {@code trial_chambers/*.json} weights and counts. Tables are picked by template path keyword,
 * like the reference implementation, because the templates carry no loot-table NBT.
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>)
 * {@code TrialChambersStructure} loot populators.
 */
public final class TrialChambersChest {

    private static final String AIR = "minecraft:air";
    private static final String TRIAL_KEY = "minecraft:trial_key";
    private static final String SPLASH_POTION = "minecraft:splash_potion";
    private static final String LINGERING_POTION = "minecraft:lingering_potion";

    private static final Table CORRIDOR = new Table(1, 3,
            damagedEnchanted("minecraft:iron_axe", 1, 40, 90),
            entry("minecraft:honeycomb", 1, 2, 8),
            damaged("minecraft:stone_axe", 2, 15, 80),
            damaged("minecraft:stone_pickaxe", 2, 15, 80),
            entry("minecraft:ender_pearl", 2, 1, 2),
            entry("minecraft:bamboo_hanging_sign", 2, 1, 4),
            entry("minecraft:bamboo_planks", 2, 3, 6),
            entry("minecraft:scaffolding", 2, 2, 10),
            entry("minecraft:torch", 2, 3, 6),
            entry("minecraft:tuff", 3, 8, 20));

    private static final Table ENTRANCE = new Table(2, 3,
            entry(TRIAL_KEY, 1),
            entry("minecraft:stick", 5, 2, 5),
            entry("minecraft:wooden_axe", 10),
            entry("minecraft:honeycomb", 10, 2, 8),
            entry("minecraft:arrow", 10, 5, 10));

    private static final Table INTERSECTION = new Table(1, 3,
            entry("minecraft:diamond_block", 1),
            entry("minecraft:emerald_block", 5, 1, 3),
            damaged("minecraft:diamond_axe", 5, 10, 50),
            damaged("minecraft:diamond_pickaxe", 5, 10, 50),
            entry("minecraft:diamond", 10, 1, 2),
            entry("minecraft:cake", 20, 1, 4),
            entry("minecraft:amethyst_shard", 20, 8, 20),
            entry("minecraft:iron_block", 20, 1, 2));

    private static final Table SUPPLY = new Table(3, 5,
            entry("minecraft:arrow", 2, 4, 14),
            // 原版这两条是 tipped_arrow 加 set_potion，伤害值编码为 potionId + 1
            // Vanilla has tipped_arrow with set_potion here; the damage value encodes potionId + 1
            potion("minecraft:arrow", ItemArrow.TIPPED_ARROW + Potion.POISON, 1, 4, 8),
            potion("minecraft:arrow", ItemArrow.TIPPED_ARROW + Potion.SLOWNESS, 1, 4, 8),
            entry("minecraft:baked_potato", 2, 2, 4),
            entry("minecraft:glow_berries", 2, 2, 10),
            entry("minecraft:acacia_planks", 1, 3, 6),
            entry("minecraft:moss_block", 1, 2, 5),
            entry("minecraft:bone_meal", 1, 2, 5),
            entry("minecraft:tuff", 1, 5, 10),
            entry("minecraft:torch", 1, 3, 6),
            potion("minecraft:potion", Potion.REGENERATION, 1, 2, 2),
            potion("minecraft:potion", Potion.STRENGTH, 1, 2, 2),
            damaged("minecraft:stone_pickaxe", 2, 15, 80),
            entry("minecraft:milk_bucket", 1));

    private static final Table BARREL = new Table(1, 3,
            damagedEnchanted("minecraft:diamond_axe", 1, 40, 90),
            damaged("minecraft:diamond_pickaxe", 1, 15, 80),
            entry("minecraft:diamond", 1, 1, 3),
            entry("minecraft:compass", 1),
            entry("minecraft:bucket", 1, 1, 2),
            damaged("minecraft:golden_axe", 4, 15, 80),
            damaged("minecraft:golden_pickaxe", 4, 15, 80),
            entry("minecraft:bamboo_planks", 10, 5, 15),
            entry("minecraft:baked_potato", 10, 6, 10));

    private static final Table ARROW_DISPENSER = new Table(1, 1,
            entry("minecraft:arrow", 1, 4, 8));

    private static final Table CHAMBER_DISPENSER = new Table(1, 1,
            entry("minecraft:water_bucket", 4),
            entry("minecraft:arrow", 4, 4, 8),
            entry("minecraft:snowball", 6, 4, 8),
            entry("minecraft:egg", 2, 4, 8),
            entry("minecraft:fire_charge", 6, 4, 8),
            potion(SPLASH_POTION, Potion.SLOWNESS, 1, 2, 5),
            potion(SPLASH_POTION, Potion.POISON, 1, 2, 5),
            potion(SPLASH_POTION, Potion.WEAKNESS, 1, 2, 5),
            potion(LINGERING_POTION, Potion.SLOWNESS, 1, 2, 5),
            potion(LINGERING_POTION, Potion.POISON, 1, 2, 5),
            potion(LINGERING_POTION, Potion.WEAKNESS, 1, 2, 5),
            potion(LINGERING_POTION, Potion.INSTANT_HEALTH, 1, 2, 5));

    private static final Table POT = new Table(1, 1,
            entry("minecraft:emerald", 125, 1, 3),
            entry("minecraft:arrow", 100, 2, 8),
            entry("minecraft:iron_ingot", 100, 1, 2),
            entry(TRIAL_KEY, 10),
            entry("minecraft:music_disc_creator_music_box", 5),
            entry("minecraft:diamond", 5, 1, 2),
            entry("minecraft:emerald_block", 5),
            entry("minecraft:diamond_block", 1));

    private static final String BRICK = "minecraft:brick";
    private static final String FLOW_SHERD = "minecraft:flow_pottery_sherd";
    private static final String GUSTER_SHERD = "minecraft:guster_pottery_sherd";
    private static final String SCRAPE_SHERD = "minecraft:scrape_pottery_sherd";

    private static final String[] SHERDS = {FLOW_SHERD, GUSTER_SHERD, SCRAPE_SHERD};

    private TrialChambersChest() {
    }

    public static ListTag<CompoundTag> reward(NukkitRandom random) {
        // 独有奖励按 25% 抽取，NukkitRandom.nextDouble() 的结果集中在 0 和 1 两端。
        // The unique roll needs a uniform draw. NukkitRandom.nextDouble() clusters near 0 and 1.
        List<Item> items = TrialChamberLoot.roll(TrialChamberLoot.REWARD, new Random(random.getSeed()));
        ListTag<CompoundTag> list = new ListTag<>("Items");
        for (int slot = 0; slot < 27; slot++) {
            Item item = slot < items.size() ? items.get(slot) : Item.get(Item.AIR);
            list.add(slot, NBTIO.putItemHelper(item, slot));
        }
        return list;
    }

    /**
     * 箱子战利品，按模板路径关键字选表（补给 / 入口 / 十字路口 end_2 / 走廊）。入口模板同时含
     * {@code corridor}，因此必须先判断更具体的 {@code entrance}。
     * <p>
     * Chest loot chosen by template-path keyword (supply / entrance / intersection end_2 / corridor).
     * Entrance templates also contain {@code corridor}, so the more specific {@code entrance}
     * keyword must win.
     */
    public static ListTag<CompoundTag> chest(String templateName, int size, NukkitRandom random) {
        if (templateName.contains("supply")) {
            return fill(SUPPLY, size, random);
        }
        if (templateName.contains("entrance")) {
            return fill(ENTRANCE, size, random);
        }
        // 原版十字路口箱子表绑定在 corridor/end_2，intersection 模板本身只有木桶和陶罐
        // Vanilla binds the intersection chest table to corridor/end_2; intersection templates only
        // carry barrels and pots
        if (templateName.contains("corridor/end_2")) {
            return fill(INTERSECTION, size, random);
        }
        return fill(CORRIDOR, size, random);
    }

    /**
     * 木桶战利品：十字路口木桶用 intersection_barrel，其余（如 decor/barrel）用走廊表。
     * <p>
     * Barrel loot: intersection barrels use {@code intersection_barrel}; all others (e.g.
     * {@code decor/barrel}) use the corridor table.
     */
    public static ListTag<CompoundTag> barrel(String templateName, int size, NukkitRandom random) {
        return fill(templateName.contains("intersection") ? BARREL : CORRIDOR, size, random);
    }

    /**
     * 发射器战利品：走廊箭矢发射器与房间混合发射器。hallway/encounter_4 的发射器在原版里也挂
     * {@code dispensers/corridor} 表，模板名不含 corridor，需要单独判定。
     * <p>
     * Dispenser loot: corridor arrow dispensers and the chamber mixture. The dispenser in
     * {@code hallway/encounter_4} also uses {@code dispensers/corridor} in vanilla, but its template
     * name does not contain {@code corridor}, so it needs an explicit check.
     */
    public static ListTag<CompoundTag> dispenser(String templateName, int size, NukkitRandom random) {
        return fill(templateName.contains("corridor") || templateName.contains("hallway/encounter_4")
                ? ARROW_DISPENSER : CHAMBER_DISPENSER, size, random);
    }

    /**
     * 饰纹陶罐里的单件战利品。
     * <p>
     * The single item stored in a decorated pot.
     */
    public static Item potItem(NukkitRandom random) {
        return roll(POT.entries, random);
    }

    /**
     * 陶罐四面的陶片：默认四块红砖，10% 概率把其中一面换成稀有陶片。
     * <p>
     * The pot's four faces: bricks by default, with a 10% chance of swapping one face for a rare sherd.
     */
    public static ListTag<StringTag> potSherds(NukkitRandom random) {
        ListTag<StringTag> sherds = fourFaces(BRICK);
        if (random.nextBoundedInt(10) == 0) {
            int face = random.nextBoundedInt(4);
            sherds.getAllUnsafe().set(face, new StringTag("", SHERDS[random.nextBoundedInt(SHERDS.length)]));
        }
        return sherds;
    }

    /**
     * 按模板主题生成陶片：flow / guster / scrape 罐的背面为主题陶片，其余三面红砖；
     * undecorated 罐四面为红砖；其余模板沿用随机陶片。
     * <p>
     * Themed sherds: flow/guster/scrape pots carry their own sherd on the back face and bricks on the
     * other three; undecorated pots are all brick, and other templates keep the random sherds.
     */
    public static ListTag<StringTag> potSherds(String templateName, NukkitRandom random) {
        String sherd = themedSherd(templateName);
        if (sherd == null) {
            return potSherds(random);
        }
        ListTag<StringTag> sherds = fourFaces(BRICK);
        // DecoratedFace 顺序为 BACK/RIGHT/LEFT/FRONT，主题陶片固定在背面
        // DecoratedFace order is BACK/RIGHT/LEFT/FRONT; the themed sherd sits on the back face
        if (!BRICK.equals(sherd)) {
            sherds.getAllUnsafe().set(0, new StringTag("", sherd));
        }
        return sherds;
    }

    private static String themedSherd(String templateName) {
        if (templateName.contains("flow_pot")) {
            return FLOW_SHERD;
        }
        if (templateName.contains("guster_pot")) {
            return GUSTER_SHERD;
        }
        if (templateName.contains("scrape_pot")) {
            return SCRAPE_SHERD;
        }
        if (templateName.contains("undecorated_pot")) {
            return BRICK;
        }
        return null;
    }

    private static ListTag<StringTag> fourFaces(String sherd) {
        ListTag<StringTag> sherds = new ListTag<>("sherds");
        for (int i = 0; i < 4; i++) {
            sherds.add(new StringTag("", sherd));
        }
        return sherds;
    }

    /**
     * 按 {@code size} 个槽位生成完整物品列表，未命中的槽位放空气；落槽复用
     * {@link RandomizableContainer#findEmptySlot}，多次抽取不会互相覆盖。
     * <p>
     * Builds a full item list of {@code size} slots, padding unhit slots with air. Slot allocation reuses
     * {@link RandomizableContainer#findEmptySlot}, so repeated rolls never overwrite each other.
     */
    private static ListTag<CompoundTag> fill(Table table, int size, NukkitRandom random) {
        CompoundTag[] slots = new CompoundTag[size];
        int rolls = table.minRolls + random.nextBoundedInt(table.maxRolls - table.minRolls + 1);
        for (int i = 0; i < rolls; i++) {
            int index = RandomizableContainer.findEmptySlot(slots, random);
            if (index < 0) {
                break;
            }
            Item item = roll(table.entries, random);
            RandomizableContainer.clampCount(item);
            slots[index] = NBTIO.putItemHelper(item, index);
        }

        ListTag<CompoundTag> items = new ListTag<>("Items");
        for (int slot = 0; slot < size; slot++) {
            items.add(slot, slots[slot] != null ? slots[slot] : NBTIO.putItemHelper(Item.fromString(AIR), slot));
        }
        return items;
    }

    private static Item roll(Entry[] entries, NukkitRandom random) {
        int total = 0;
        for (Entry entry : entries) {
            total += entry.weight;
        }
        int remaining = random.nextBoundedInt(total);
        for (Entry entry : entries) {
            remaining -= entry.weight;
            if (remaining < 0) {
                return create(entry, random);
            }
        }
        return Item.fromString(AIR);
    }

    private static Item create(Entry entry, NukkitRandom random) {
        Item item = Item.fromString(entry.id);
        item.setCount(entry.min + random.nextBoundedInt(entry.max - entry.min + 1));
        if (entry.meta >= 0) {
            item.setDamage(entry.meta);
        }
        // 原版 set_damage 用剩余耐久比例；没有耐久的物品（指南针）保持原样
        // Vanilla set_damage is a remaining-durability fraction; items without durability (compass)
        // keep their default damage
        if (entry.maxDurability > 0) {
            int maxDurability = item.getMaxDurability();
            if (maxDurability > 0) {
                int remaining = maxDurability * random.nextRange(entry.minDurability, entry.maxDurability) / 100;
                item.setDamage(maxDurability - remaining);
            }
        }
        if (entry.enchanted) {
            RandomizableContainer.applyRandomEnchantment(item, random);
        }
        return item;
    }

    private static Entry entry(String id, int weight) {
        return new Entry(id, -1, weight, 1, 1, 0, 0, false);
    }

    private static Entry entry(String id, int weight, int min, int max) {
        return new Entry(id, -1, weight, min, max, 0, 0, false);
    }

    private static Entry potion(String id, int potionId, int weight, int min, int max) {
        return new Entry(id, potionId, weight, min, max, 0, 0, false);
    }

    private static Entry damaged(String id, int weight, int minDurability, int maxDurability) {
        return new Entry(id, -1, weight, 1, 1, minDurability, maxDurability, false);
    }

    private static Entry damagedEnchanted(String id, int weight, int minDurability, int maxDurability) {
        return new Entry(id, -1, weight, 1, 1, minDurability, maxDurability, true);
    }

    /**
     * 一个加权条目；{@code meta} 为负数表示使用物品默认元数据，否则写到 {@code Damage}（药水类型，箭矢为 potionId + 1）。
     * {@code maxDurability} 为 0 表示不做耐久处理，否则按剩余耐久百分比 0–100 抽取。
     * <p>
     * One weighted entry; a negative {@code meta} keeps the item's default metadata, otherwise it is
     * written as {@code Damage} (a potion type, or potionId + 1 for tipped arrows). A zero
     * {@code maxDurability} disables damage handling; otherwise a 0-100 remaining-durability
     * percentage is drawn.
     */
    private record Entry(String id, int meta, int weight, int min, int max,
                         int minDurability, int maxDurability, boolean enchanted) {
    }

    private record Table(int minRolls, int maxRolls, Entry... entries) {
    }
}
