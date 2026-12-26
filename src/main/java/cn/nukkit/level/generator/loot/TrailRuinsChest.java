package cn.nukkit.level.generator.loot;

import cn.nukkit.blockentity.BlockEntityBrushableBlock;
import cn.nukkit.item.Item;
import cn.nukkit.math.NukkitRandom;

/**
 * 古迹废墟刷子方块（可疑沙砾）的战利品表：普通与稀有各一张加权表，每次刷出一件物品。
 * <p>
 * Trail-ruins brushable-block (suspicious gravel) loot: one common and one rare weighted table,
 * each yielding a single item per brush.
 * <p>
 * 权重取自原版 {@code trail_ruins_brushable_block_common/rare} 表，与 PowerNukkitX
 * (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>) TrailRuinsStructure 一致。
 * 类名沿用生成器战利品包的命名，内容并非箱子战利品。
 * <p>
 * Weights follow vanilla's {@code trail_ruins_brushable_block_common/rare} tables and match
 * PowerNukkitX TrailRuinsStructure; the class name follows the generator loot package, it does not
 * hold chest loot.
 */
public final class TrailRuinsChest {

    private static final Entry[] COMMON = {
            entry("minecraft:blue_dye", 2),
            entry("minecraft:brick", 2),
            entry("minecraft:brown_candle", 2),
            entry("minecraft:clay_ball", 2),
            entry("minecraft:emerald", 2),
            entry("minecraft:green_candle", 2),
            entry("minecraft:light_blue_dye", 2),
            entry("minecraft:orange_dye", 2),
            entry("minecraft:purple_candle", 2),
            entry("minecraft:red_candle", 2),
            entry("minecraft:wheat", 2),
            entry("minecraft:white_dye", 2),
            entry("minecraft:wooden_hoe", 2),
            entry("minecraft:yellow_dye", 2),
            entry("minecraft:beetroot_seeds", 1),
            entry("minecraft:blue_stained_glass_pane", 1),
            entry("minecraft:coal", 1),
            entry("minecraft:dead_bush", 1),
            entry("minecraft:flower_pot", 1),
            entry("minecraft:lead", 1),
            entry("minecraft:light_blue_stained_glass_pane", 1),
            entry("minecraft:magenta_stained_glass_pane", 1),
            entry("minecraft:oak_hanging_sign", 1),
            entry("minecraft:pink_stained_glass_pane", 1),
            entry("minecraft:purple_stained_glass_pane", 1),
            entry("minecraft:red_stained_glass_pane", 1),
            entry("minecraft:spruce_hanging_sign", 1),
            entry("minecraft:string", 1),
            entry("minecraft:wheat_seeds", 1),
            entry("minecraft:yellow_stained_glass_pane", 1),
            entry("minecraft:gold_nugget", 1)
    };

    private static final Entry[] RARE = {
            entry("minecraft:burn_pottery_sherd", 1),
            entry("minecraft:danger_pottery_sherd", 1),
            entry("minecraft:music_disc_relic", 1),
            entry("minecraft:friend_pottery_sherd", 1),
            entry("minecraft:heart_pottery_sherd", 1),
            entry("minecraft:heartbreak_pottery_sherd", 1),
            entry("minecraft:host_armor_trim_smithing_template", 1),
            entry("minecraft:howl_pottery_sherd", 1),
            entry("minecraft:raiser_armor_trim_smithing_template", 1),
            entry("minecraft:shaper_armor_trim_smithing_template", 1),
            entry("minecraft:sheaf_pottery_sherd", 1),
            entry("minecraft:wayfinder_armor_trim_smithing_template", 1)
    };

    private TrailRuinsChest() {
    }

    /**
     * 普通战利品：按权重抽一件。
     * <p>
     * One weighted common item.
     */
    public static Item common(NukkitRandom random) {
        return roll(COMMON, random);
    }

    /**
     * 稀有战利品：陶片、盔甲纹饰模板或遗物唱片，按权重抽一件。
     * <p>
     * One weighted rare item: pottery sherd, armor-trim template or the relic disc.
     */
    public static Item rare(NukkitRandom random) {
        return roll(RARE, random);
    }

    /**
     * 刷子方块要写入的战利品表路径。
     * <p>
     * Loot-table path to store on the brushable block.
     */
    public static String lootTable(boolean rare) {
        return rare
                ? BlockEntityBrushableBlock.RARE_LOOT_TABLE
                : BlockEntityBrushableBlock.COMMON_LOOT_TABLE;
    }

    private static Item roll(Entry[] entries, NukkitRandom random) {
        int total = 0;
        for (Entry entry : entries) {
            total += entry.weight();
        }
        int remaining = random.nextBoundedInt(total);
        for (Entry entry : entries) {
            remaining -= entry.weight();
            if (remaining < 0) {
                return Item.fromString(entry.id());
            }
        }
        return Item.fromString(entries[entries.length - 1].id());
    }

    private static Entry entry(String id, int weight) {
        return new Entry(id, weight);
    }

    private record Entry(String id, int weight) {
    }
}
