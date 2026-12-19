package cn.nukkit.level.generator.loot;

import cn.nukkit.block.BlockID;
import cn.nukkit.inventory.InventoryType;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemNamespaceId;
import cn.nukkit.item.ItemPotion;

import java.util.LinkedHashMap;

/**
 * 废弃营地的箱子与木桶战利品表。
 * <p>
 * Abandoned camp chest and barrel loot tables.
 * <p>
 * 表内容照抄原版 {@code chests/abandoned_camp_*} / {@code barrels/abandoned_camp_barrel}；
 * 探索地图没有 MOT 对应的结构定位实现，仍用空地图占位，但保留独立的抽取池与权重。
 * <p>
 * Tables mirror vanilla {@code chests/abandoned_camp_*} / {@code barrels/abandoned_camp_barrel};
 * exploration maps have no MOT structure-locating implementation and stay empty-map placeholders, but
 * their separate pools and weights are preserved.
 */
public final class AbandonedCampChest {

    private static final CampCommonChest COMMON = new CampCommonChest();
    private static final CampSecretChest SECRET = new CampSecretChest();
    private static final CampBarrel BARREL = new CampBarrel();

    private AbandonedCampChest() {
    }

    public static RandomizableContainer common() {
        return COMMON;
    }

    public static RandomizableContainer secret() {
        return SECRET;
    }

    public static RandomizableContainer barrel() {
        return BARREL;
    }

    /**
     * 营地战利品表基类：暴露 {@link PoolBuilder} 的受保护构造，供三个表复用。
     * <p>
     * Base for the camp loot tables: exposes the protected {@link PoolBuilder} to the three tables.
     */
    private abstract static class CampLoot extends RandomizableContainer {

        CampLoot() {
            super(new LinkedHashMap<>(), InventoryType.CHEST.getDefaultSize());
        }

        final void addPool(Pool pool, int max, int min) {
            this.pools.put(pool.build(), new RollEntry(max, min, pool.getTotalWeight()));
        }

        final void addPool(Pool pool, int rolls) {
            addPool(pool, rolls, rolls);
        }

        static final class Pool extends PoolBuilder {
            Pool item(int id, int weight) {
                register(new ItemEntry(id, weight));
                return this;
            }

            Pool item(int id, int meta, int max, int weight) {
                register(new ItemEntry(id, meta, max, weight));
                return this;
            }

            Pool item(int id, int meta, int max, int min, int weight) {
                register(new ItemEntry(id, meta, max, min, weight));
                return this;
            }

            /**
             * 没有数字 ID 的新物品（铜装等）用命名空间 ID 登记。
             * <p>
             * Items without a numeric id (copper gear, ...) are registered by namespaced id.
             */
            Pool item(String namespaceId, int weight) {
                register(new ItemEntry(namespaceId, weight));
                return this;
            }

            Pool item(String namespaceId, int max, int min, int weight) {
                register(new ItemEntry(namespaceId, max, min, weight));
                return this;
            }
        }
    }

    /**
     * 普通营地箱子：对应 {@code chests/abandoned_camp_common_chest} 的简化表（地图以空地图占位）。
     * <p>
     * Common camp chest: simplified {@code chests/abandoned_camp_common_chest} (camp map becomes an empty map).
     */
    private static final class CampCommonChest extends CampLoot {

        private CampCommonChest() {
            final Pool pool1 = new Pool()
                    .item(Item.ARROW, 0, 4, 4, 1)
                    .item(Item.EMPTY_MAP, 1)
                    .item(Item.BONE, 0, 4, 2, 1)
                    .item(BlockID.COBWEB, 1)
                    .item(Item.COMPASS, 1)
                    .item(Item.EMPTY_MAP, 0, 2, 1, 1)
                    .item(Item.GUNPOWDER, 0, 4, 2, 1)
                    .item(Item.FISHING_ROD, 1)
                    .item(Item.FLINT_AND_STEEL, 1)
                    .item(Item.GLASS_BOTTLE, 0, 4, 1, 1)
                    .item(Item.LEAD, 0, 3, 1, 1)
                    .item(Item.LEATHER, 0, 4, 1, 1)
                    .item(ItemNamespaceId.BUNDLE, 1)
                    .item(Item.RABBIT_HIDE, 0, 4, 1, 1)
                    .item(Item.SADDLE, 1)
                    .item(Item.getBlockItemId(BlockID.WHITE_CANDLE), 0, 3, 1, 1);
            addPool(pool1, 6, 4);

            final Pool pool2 = new Pool()
                    .item(Item.BOW, 1)
                    .item(Item.BUCKET, 1)
                    .item(ItemNamespaceId.COPPER_AXE, 1)
                    .item(ItemNamespaceId.COPPER_BOOTS, 1)
                    .item(ItemNamespaceId.COPPER_CHESTPLATE, 1)
                    .item(ItemNamespaceId.COPPER_LEGGINGS, 1)
                    .item(ItemNamespaceId.COPPER_SPEAR, 1)
                    .item(ItemNamespaceId.COPPER_SWORD, 1)
                    .item(Item.SPYGLASS, 1)
                    .item(Item.SHEARS, 1);
            addPool(pool2, 2);

            // 8 个原版营地地图条目共 8 点权重，抽取 1 次；MOT 以空地图占位
            // Eight vanilla camp-map entries weigh 8 in total and roll once; MOT placeholds them
            addPool(new Pool().item(Item.EMPTY_MAP, 8), 1);
        }
    }

    /**
     * 秘密营地箱子：对应 {@code chests/abandoned_camp_secret_chest}，藏宝图在 MOT 中用空地图占位。
     * <p>
     * Secret camp chest: {@code chests/abandoned_camp_secret_chest}; exploration maps are
     * placeheld with empty maps in MOT.
     */
    private static final class CampSecretChest extends CampLoot {

        private CampSecretChest() {
            final Pool pool1 = new Pool()
                    .item(Item.DIAMOND, 1)
                    .item(Item.POTION, ItemPotion.INSTANT_HEALTH, 1, 1)
                    .item(Item.POTION, ItemPotion.LEAPING, 1, 1)
                    .item(Item.POTION, ItemPotion.NIGHT_VISION, 1, 1)
                    .item(Item.POTION, ItemPotion.SPEED, 1, 1);
            addPool(pool1, 2);

            final Pool pool2 = new Pool()
                    .item(Item.EMPTY_MAP, 1)
                    .item(ItemNamespaceId.COPPER_INGOT, 2, 1, 1)
                    .item(Item.GOLD_INGOT, 0, 2, 1, 1)
                    .item(Item.IRON_INGOT, 1);
            addPool(pool2, 6, 4);

            final Pool pool3 = new Pool()
                    .item(Item.IRON_AXE, 1)
                    .item(Item.IRON_BOOTS, 1)
                    .item(Item.IRON_LEGGINGS, 1)
                    .item(ItemNamespaceId.IRON_SPEAR, 1);
            addPool(pool3, 1, 0);

            // 7 个原版结构地图条目共 7 点权重，抽取 1 次；MOT 以空地图占位
            // Seven vanilla structure-map entries weigh 7 in total and roll once; MOT placeholds them
            addPool(new Pool().item(Item.EMPTY_MAP, 7), 1);
        }
    }

    /**
     * 营地木桶：对应 {@code barrels/abandoned_camp_barrel}。
     * <p>
     * Camp barrel: {@code barrels/abandoned_camp_barrel}.
     */
    private static final class CampBarrel extends CampLoot {

        private CampBarrel() {
            // 主池 4-8 次抽取，工具池单独 1 次
            // The main pool rolls 4-8 times; the tool pool rolls once separately
            final Pool pool1 = new Pool()
                    .item(Item.ARROW, 0, 3, 1, 1)
                    .item(Item.BONE, 0, 4, 2, 1)
                    .item(Item.BOWL, 0, 2, 1, 1)
                    .item(Item.BREAD, 0, 3, 1, 1)
                    .item(Item.COAL, 0, 4, 2, 1)
                    .item(BlockID.COBWEB, 1)
                    .item(Item.GLASS_BOTTLE, 0, 3, 1, 1)
                    .item(Item.LEATHER, 0, 3, 1, 1)
                    .item(Item.RABBIT_HIDE, 0, 4, 1, 1)
                    .item(Item.STRING, 0, 2, 1, 1)
                    .item(Item.WHEAT, 0, 4, 1, 1)
                    .item(Item.getBlockItemId(BlockID.WHITE_CANDLE), 0, 3, 1, 1)
                    .item(ItemNamespaceId.WHITE_CUSHION, 2, 1, 1)
                    .item(Item.getBlockItemId(BlockID.STRAW_BED), 0, 4, 2, 1);
            addPool(pool1, 8, 4);

            final Pool pool2 = new Pool()
                    .item(ItemNamespaceId.BUNDLE, 1)
                    .item(Item.WOODEN_AXE, 1)
                    .item(Item.FISHING_ROD, 1);
            addPool(pool2, 1);
        }
    }
}
