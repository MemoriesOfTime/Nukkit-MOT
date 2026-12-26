package cn.nukkit.level.generator.loot;

import cn.nukkit.block.BlockID;
import cn.nukkit.inventory.InventoryType;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemNamespaceId;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.math.NukkitRandom;

import java.util.LinkedHashMap;

/**
 * 堡垒遗迹的四个战利品表：桥、疣猪兽棚、宝库和普通房间，按结构模板名选择。
 * <p>
 * The four bastion loot tables (bridge, hoglin stable, treasure and other rooms), selected by
 * structure template name.
 * <p>
 * 权重与条目取自原版战利品表（参考 PowerNukkitX 的 BastionStructure 实现）；宝库按目标 Bedrock
 * 表修正权重、两条钻石矛与装备耐久/附魔。原版模板的 {@code LootTable} 方块实体在打包容器里被
 * 剥离，因此只能按模板路径近似选表：宝库只给 {@code bases/centers}，其余 treasure/bridge/hoglin
 * 的 ramparts/walls 都归 {@code bastion_other}。
 * <p>
 * Weights and entries mirror the vanilla loot tables (via PowerNukkitX's BastionStructure); the
 * treasure table follows the target Bedrock data for weights, both diamond spears, and gear
 * durability/enchantments. The per-chest {@code LootTable} block entities are stripped from the
 * bundled container, so the table is approximated by template path: only {@code bases/centers} are
 * treasure, while the ramparts/walls chests of bridge/hoglin/treasure all use {@code bastion_other}.
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>).
 */
public final class BastionChest {

    private static final int SIZE = InventoryType.CHEST.getDefaultSize();

    private static final RandomizableContainer BRIDGE = new Bridge();
    private static final RandomizableContainer HOGLIN_STABLE = new HoglinStable();
    private static final RandomizableContainer OTHER = new Other();
    private static final RandomizableContainer TREASURE = new Treasure();

    /**
     * 追加原版第四/第五池：空条目按权重与锻造模板二选一；宝库的 netherite 池没有空条目。
     * <p>
     * Adds the vanilla fourth/fifth pools: an empty entry competes with the smithing template by
     * weight; the treasure netherite pool has no empty entry.
     */
    private static void addSmithingPools(RandomizableContainer container, boolean guaranteedNetherite) {
        RandomizableContainer.PoolBuilder snout = new RandomizableContainer.PoolBuilder()
                .register(new RandomizableContainer.ItemEntry(BlockID.AIR, 11))
                .register(new RandomizableContainer.ItemEntry(
                        ItemNamespaceId.SNOUT_ARMOR_TRIM_SMITHING_TEMPLATE, 1));
        container.pools.put(snout.build(), new RandomizableContainer.RollEntry(1, snout.getTotalWeight()));

        RandomizableContainer.PoolBuilder netherite = new RandomizableContainer.PoolBuilder();
        if (!guaranteedNetherite) {
            netherite.register(new RandomizableContainer.ItemEntry(BlockID.AIR, 9));
        }
        netherite.register(new RandomizableContainer.ItemEntry(
                ItemNamespaceId.NETHERITE_UPGRADE_SMITHING_TEMPLATE, 1));
        container.pools.put(netherite.build(), new RandomizableContainer.RollEntry(1, netherite.getTotalWeight()));
    }

    private BastionChest() {
    }

    /**
     * 原版宝库的钻石装备：0.8–1.0 剩余耐久 + 随机附魔；钻石矛没有数字 ID，单独走命名空间构造。
     * <p>
     * Vanilla treasure diamond gear: 0.8-1.0 remaining durability plus a random enchantment; the
     * diamond spear has no numeric id, so it uses the namespaced constructor.
     */
    private static final class DamagedGearEntry extends RandomizableContainer.ItemEntry {

        private final int minRemaining;
        private final int maxRemaining;

        private DamagedGearEntry(int id, int weight, int minRemaining, int maxRemaining) {
            super(id, 0, 1, 1, weight, true);
            this.minRemaining = minRemaining;
            this.maxRemaining = maxRemaining;
        }

        private DamagedGearEntry(String namespaceId, int weight, int minRemaining, int maxRemaining) {
            super(namespaceId, weight, true);
            this.minRemaining = minRemaining;
            this.maxRemaining = maxRemaining;
        }

        @Override
        Item create(NukkitRandom random) {
            Item item = super.create(random);
            int maxDurability = item.getMaxDurability();
            if (maxDurability > 0) {
                // 原版 set_damage 是损失比例；这里按剩余耐久百分比取反
                // Vanilla set_damage is the lost fraction; store the remaining percentage instead
                int remaining = maxDurability * random.nextRange(this.minRemaining, this.maxRemaining) / 100;
                item.setDamage(maxDurability - remaining);
            }
            return item;
        }
    }

    /**
     * 灵魂疾行书：原版是普通书加 specific_enchants，这里直接产出带灵魂疾行 I–III 的附魔书。
     * <p>
     * Soul speed book: vanilla uses a plain book with {@code specific_enchants}; this produces an
     * enchanted book with soul speed I-III directly.
     */
    private static final class SoulSpeedBookEntry extends RandomizableContainer.ItemEntry {

        private SoulSpeedBookEntry(int weight) {
            super(Item.ENCHANT_BOOK, weight);
        }

        @Override
        Item create(NukkitRandom random) {
            Item book = Item.get(Item.ENCHANT_BOOK);
            Enchantment enchantment = Enchantment.getEnchantment(Enchantment.ID_SOUL_SPEED);
            enchantment.setLevel(1 + random.nextBoundedInt(3));
            book.addEnchantment(enchantment);
            return book;
        }
    }

    /**
     * bastion_other 装备池里其中一条金靴带灵魂疾行 I–III。
     * <p>
     * One of the golden-boots entries in bastion_other carries soul speed I-III.
     */
    private static final class SoulSpeedBootsEntry extends RandomizableContainer.ItemEntry {

        private SoulSpeedBootsEntry(int weight) {
            super(Item.GOLDEN_BOOTS, weight);
        }

        @Override
        Item create(NukkitRandom random) {
            Item boots = Item.get(Item.GOLDEN_BOOTS);
            Enchantment enchantment = Enchantment.getEnchantment(Enchantment.ID_SOUL_SPEED);
            enchantment.setLevel(1 + random.nextBoundedInt(3));
            boots.addEnchantment(enchantment);
            return boots;
        }
    }

    /**
     * 按模板路径选战利品表；没有箱子的模板（怪物标记、金块）返回 {@code null}。
     * <p>
     * Loot table for a template path, or {@code null} for templates without chests (mob markers,
     * gold blocks).
     */
    public static RandomizableContainer forTemplate(String templateName) {
        // 原版逐箱表：宝库中心是 bastion_treasure，其余 treasure/bridge/hoglin 的 ramparts/walls 都是
        // bastion_other；桥入口是 bastion_bridge，棚屋只在 large/small_stables 里
        // Vanilla per-chest tables: treasure bases/centers are bastion_treasure, the ramparts/walls of
        // treasure/bridge/hoglin are bastion_other; only the bridge entrance is bastion_bridge and only
        // large/small stables are bastion_hoglin_stable
        if (templateName.contains("/treasure/bases/centers/")) {
            return TREASURE;
        }
        if (templateName.contains("/treasure/")) {
            return OTHER;
        }
        if (templateName.contains("/bridge/starting_pieces/entrance")) {
            return BRIDGE;
        }
        if (templateName.contains("/bridge/")) {
            return OTHER;
        }
        if (templateName.contains("/hoglin_stable/large_stables/")
                || templateName.contains("/hoglin_stable/small_stables/")) {
            return HOGLIN_STABLE;
        }
        if (templateName.contains("/hoglin_stable/") || templateName.contains("/units/")) {
            return OTHER;
        }
        return null;
    }

    private static final class Bridge extends RandomizableContainer {

        private Bridge() {
            super(new LinkedHashMap<>(), SIZE);

            PoolBuilder fixed = new PoolBuilder()
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.LODESTONE), 1));
            this.pools.put(fixed.build(), new RollEntry(1, fixed.getTotalWeight()));

            PoolBuilder rare = new PoolBuilder()
                    .register(new DamagedGearEntry(Item.CROSSBOW, 1, 50, 90))
                    .register(new ItemEntry(Item.ARROW, 0, 28, 10, 1))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.GILDED_BLACKSTONE), 0, 12, 8, 1))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.CRYING_OBSIDIAN), 0, 8, 3, 1))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.GOLD_BLOCK), 1))
                    .register(new ItemEntry(Item.GOLD_INGOT, 0, 9, 4, 1))
                    .register(new ItemEntry(Item.IRON_INGOT, 0, 9, 4, 1))
                    .register(new ItemEntry(Item.GOLDEN_SWORD, 1))
                    .register(new ItemEntry(Item.GOLDEN_CHESTPLATE, 0, 1, 1, 1, true))
                    .register(new ItemEntry(Item.GOLDEN_HELMET, 0, 1, 1, 1, true))
                    .register(new ItemEntry(Item.GOLDEN_LEGGINGS, 0, 1, 1, 1, true))
                    .register(new ItemEntry(Item.GOLDEN_BOOTS, 0, 1, 1, 1, true))
                    .register(new ItemEntry(Item.GOLDEN_AXE, 0, 1, 1, 1, true));
            this.pools.put(rare.build(), new RollEntry(2, 1, rare.getTotalWeight()));

            PoolBuilder common = new PoolBuilder()
                    .register(new ItemEntry(Item.STRING, 0, 6, 1, 1))
                    .register(new ItemEntry(Item.LEATHER, 0, 3, 1, 1))
                    .register(new ItemEntry(Item.ARROW, 0, 17, 5, 1))
                    .register(new ItemEntry(Item.IRON_NUGGET, 0, 6, 2, 1))
                    .register(new ItemEntry(Item.GOLD_NUGGET, 0, 6, 2, 1));
            this.pools.put(common.build(), new RollEntry(4, 2, common.getTotalWeight()));
            addSmithingPools(this, false);
        }
    }

    private static final class HoglinStable extends RandomizableContainer {

        private HoglinStable() {
            super(new LinkedHashMap<>(), SIZE);

            PoolBuilder primary = new PoolBuilder()
                    .register(new DamagedGearEntry(Item.DIAMOND_SHOVEL, 15, 20, 85))
                    .register(new DamagedGearEntry(Item.DIAMOND_PICKAXE, 12, 5, 85))
                    .register(new ItemEntry(Item.NETHERITE_SCRAP, 8))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.ANCIENT_DEBRIS), 12))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.ANCIENT_DEBRIS), 0, 2, 2, 5))
                    .register(new ItemEntry(Item.SADDLE, 12))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.GOLD_BLOCK), 0, 4, 2, 16))
                    .register(new ItemEntry(Item.GOLDEN_CARROT, 0, 17, 8, 10))
                    .register(new ItemEntry(Item.GOLDEN_APPLE, 10));
            this.pools.put(primary.build(), new RollEntry(1, primary.getTotalWeight()));

            PoolBuilder secondary = new PoolBuilder()
                    .register(new ItemEntry(Item.GOLDEN_AXE, 0, 1, 1, 1, true))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.CRYING_OBSIDIAN), 0, 5, 1, 1))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.GLOWSTONE), 0, 6, 3, 1))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.GILDED_BLACKSTONE), 0, 5, 2, 1))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.SOUL_SAND), 0, 7, 2, 1))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.CRIMSON_NYLIUM), 0, 7, 2, 1))
                    .register(new ItemEntry(Item.GOLD_NUGGET, 0, 8, 2, 1))
                    .register(new ItemEntry(Item.LEATHER, 0, 3, 1, 1))
                    .register(new ItemEntry(Item.ARROW, 0, 17, 5, 1))
                    .register(new ItemEntry(Item.STRING, 0, 8, 3, 1))
                    .register(new ItemEntry(Item.RAW_PORKCHOP, 0, 5, 2, 1))
                    .register(new ItemEntry(Item.COOKED_PORKCHOP, 0, 5, 2, 1))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.CRIMSON_FUNGUS), 0, 7, 2, 1))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.CRIMSON_ROOTS), 0, 7, 2, 1));
            this.pools.put(secondary.build(), new RollEntry(4, 3, secondary.getTotalWeight()));
            addSmithingPools(this, false);
        }
    }

    private static final class Other extends RandomizableContainer {

        private Other() {
            super(new LinkedHashMap<>(), SIZE);

            PoolBuilder primary = new PoolBuilder()
                    .register(new ItemEntry(Item.DIAMOND_PICKAXE, 0, 1, 1, 6, true))
                    .register(new ItemEntry(Item.DIAMOND_SHOVEL, 6))
                    .register(new DamagedGearEntry(Item.CROSSBOW, 6, 10, 90))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.ANCIENT_DEBRIS), 12))
                    .register(new ItemEntry(Item.NETHERITE_SCRAP, 4))
                    .register(new ItemEntry(Item.ARROW, 0, 22, 10, 10))
                    // 6 是原版猪灵旗帜图案的 meta / 6 is the vanilla piglin banner pattern meta
                    .register(new ItemEntry(Item.BANNER_PATTERN, 6, 1, 1, 9))
                    .register(new ItemEntry(Item.RECORD_PIGSTEP, 5))
                    .register(new ItemEntry(Item.GOLDEN_CARROT, 0, 17, 6, 12))
                    .register(new ItemEntry(Item.GOLDEN_APPLE, 9))
                    .register(new SoulSpeedBookEntry(10));
            this.pools.put(primary.build(), new RollEntry(1, primary.getTotalWeight()));

            PoolBuilder equipment = new PoolBuilder()
                    .register(new DamagedGearEntry(Item.IRON_SWORD, 2, 10, 90))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.IRON_BLOCK), 2))
                    .register(new SoulSpeedBootsEntry(1))
                    .register(new ItemEntry(Item.GOLDEN_AXE, 0, 1, 1, 1, true))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.GOLD_BLOCK), 2))
                    .register(new ItemEntry(Item.CROSSBOW, 1))
                    .register(new ItemEntry(Item.GOLD_INGOT, 0, 6, 1, 2))
                    .register(new ItemEntry(Item.IRON_INGOT, 0, 6, 1, 2))
                    .register(new ItemEntry(Item.GOLDEN_SWORD, 1))
                    .register(new ItemEntry(Item.GOLDEN_CHESTPLATE, 1))
                    .register(new ItemEntry(Item.GOLDEN_HELMET, 1))
                    .register(new ItemEntry(Item.GOLDEN_LEGGINGS, 1))
                    .register(new ItemEntry(Item.GOLDEN_BOOTS, 1))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.CRYING_OBSIDIAN), 0, 5, 1, 2));
            this.pools.put(equipment.build(), new RollEntry(2, equipment.getTotalWeight()));

            PoolBuilder materials = new PoolBuilder()
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.GILDED_BLACKSTONE), 0, 5, 1, 2))
                    .register(new ItemEntry(Item.CHAIN, 0, 10, 2, 1))
                    .register(new ItemEntry(Item.MAGMA_CREAM, 0, 6, 2, 2))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.BONE_BLOCK), 0, 6, 3, 1))
                    .register(new ItemEntry(Item.IRON_NUGGET, 0, 8, 2, 1))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.OBSIDIAN), 0, 6, 4, 1))
                    .register(new ItemEntry(Item.GOLD_NUGGET, 0, 8, 2, 1))
                    .register(new ItemEntry(Item.STRING, 0, 6, 4, 1))
                    .register(new ItemEntry(Item.ARROW, 0, 17, 5, 2))
                    .register(new ItemEntry(Item.COOKED_PORKCHOP, 1));
            this.pools.put(materials.build(), new RollEntry(4, 3, materials.getTotalWeight()));
            addSmithingPools(this, false);
        }
    }

    private static final class Treasure extends RandomizableContainer {

        private Treasure() {
            super(new LinkedHashMap<>(), SIZE);

            PoolBuilder primary = new PoolBuilder()
                    .register(new ItemEntry(Item.NETHERITE_INGOT, 15))
                    .register(new ItemEntry(Item.ENCHANTED_GOLDEN_APPLE, 2))
                    .register(new ItemEntry(Item.NETHERITE_SCRAP, 8))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.ANCIENT_DEBRIS), 0, 2, 2, 4))
                    .register(new DamagedGearEntry(Item.DIAMOND_SWORD, 6, 80, 100))
                    .register(new DamagedGearEntry(ItemNamespaceId.DIAMOND_SPEAR, 6, 80, 100))
                    .register(new DamagedGearEntry(Item.DIAMOND_CHESTPLATE, 6, 80, 100))
                    .register(new DamagedGearEntry(Item.DIAMOND_HELMET, 6, 80, 100))
                    .register(new DamagedGearEntry(Item.DIAMOND_LEGGINGS, 6, 80, 100))
                    .register(new DamagedGearEntry(Item.DIAMOND_BOOTS, 6, 80, 100))
                    .register(new ItemEntry(Item.DIAMOND_SWORD, 6))
                    .register(new ItemEntry(ItemNamespaceId.DIAMOND_SPEAR, 6))
                    .register(new ItemEntry(Item.DIAMOND_CHESTPLATE, 5))
                    .register(new ItemEntry(Item.DIAMOND_HELMET, 5))
                    .register(new ItemEntry(Item.DIAMOND_BOOTS, 5))
                    .register(new ItemEntry(Item.DIAMOND_LEGGINGS, 5))
                    .register(new ItemEntry(Item.DIAMOND, 0, 6, 2, 5));
            this.pools.put(primary.build(), new RollEntry(3, primary.getTotalWeight()));

            PoolBuilder secondary = new PoolBuilder()
                    .register(new ItemEntry(Item.ARROW, 0, 25, 12, 1))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.GOLD_BLOCK), 0, 5, 2, 1))
                    .register(new ItemEntry(Item.GOLD_INGOT, 0, 9, 3, 1))
                    .register(new ItemEntry(Item.IRON_INGOT, 0, 9, 3, 1))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.CRYING_OBSIDIAN), 0, 5, 3, 1))
                    .register(new ItemEntry(Item.QUARTZ, 0, 23, 8, 1))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.GILDED_BLACKSTONE), 0, 15, 5, 1))
                    .register(new ItemEntry(Item.MAGMA_CREAM, 0, 8, 3, 1))
                    .register(new ItemEntry(Item.getBlockItemId(BlockID.IRON_BLOCK), 0, 5, 2, 1));
            this.pools.put(secondary.build(), new RollEntry(4, 3, secondary.getTotalWeight()));
            addSmithingPools(this, true);
        }
    }
}
