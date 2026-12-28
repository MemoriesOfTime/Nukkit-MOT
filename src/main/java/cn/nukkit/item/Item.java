package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.block.custom.CustomBlockManager;
import cn.nukkit.entity.Entity;
import cn.nukkit.inventory.Fuel;
import cn.nukkit.inventory.ItemTag;
import cn.nukkit.item.RuntimeItemMapping.RuntimeEntry;
import cn.nukkit.item.customitem.CustomItem;
import cn.nukkit.item.customitem.CustomItemDefinition;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.level.Level;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.*;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.protocol.types.inventory.creative.CreativeItemCategory;
import cn.nukkit.network.protocol.types.inventory.creative.CreativeItemData;
import cn.nukkit.network.protocol.types.inventory.creative.CreativeItemGroup;
import cn.nukkit.utils.Binary;
import cn.nukkit.utils.OK;
import cn.nukkit.utils.Utils;
import com.google.common.base.Preconditions;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.SneakyThrows;
import lombok.extern.log4j.Log4j2;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
@Log4j2
public class Item implements Cloneable, BlockID, ItemID, ItemNamespaceId, ProtocolInfo {

    public static final Item AIR_ITEM = new ItemBlock(Block.get(BlockID.AIR), null, 0);

    public static final Item[] EMPTY_ARRAY = new Item[0];

    /**
     * Groups:
     * <ol>
     *     <li>namespace (optional)</li>
     *     <li>item name (choice)</li>
     *     <li>damage (optional, for item name)</li>
     *     <li>numeric id (choice)</li>
     *     <li>damage (optional, for numeric id)</li>
     * </ol>
     */
    private static final Pattern ITEM_STRING_PATTERN = Pattern.compile(
            //       1:namespace    2:name           3:damage   4:num-id    5:damage
            "^(?:(?:([a-z_]\\w*):)?([a-z._]\\w*)(?::(-?\\d+))?|(-?\\d+)(?::(-?\\d+))?)$");

    public static final String UNKNOWN_STR = "Unknown";
    public static Class<?>[] list = null;
    public static final Map<String, Supplier<Item>> NAMESPACED_ID_ITEM = new HashMap<>();
    private static final Set<String> REGISTERED_STRING_ITEM_IDENTIFIERS = ConcurrentHashMap.newKeySet();
    private static final Set<String> REGISTERED_NON_STRING_ITEM_IDENTIFIERS = ConcurrentHashMap.newKeySet();

    private static final HashMap<String, Supplier<Item>> CUSTOM_ITEMS = new HashMap<>();
    private static final HashMap<String, CustomItemDefinition> CUSTOM_ITEM_DEFINITIONS = new HashMap<>();
    /**
     * 存储需要在 initCreativeItems 后重新添加的创造物品
     * Stores creative items that need to be re-added after initCreativeItems
     */
    private static final LinkedHashMap<String, PendingCreativeItem> PENDING_CREATIVE_ITEMS = new LinkedHashMap<>();
    private static volatile boolean creativeItemsInitialized = false;
    private static volatile boolean isInitializingCreativeItems = false;

    protected Block block = null;
    protected final int id;
    protected int meta;
    protected boolean hasMeta = true;
    private byte[] tags = new byte[0];
    private CompoundTag cachedNBT = null;
    public int count;
    protected String name;
    /**
     * Stack network id used by Server Authoritative Inventory (ItemStackRequest) to
     * track a specific item instance across client-server round trips. Named
     * {@code stackNetId} to avoid confusion with block/item runtime ids. 0 means the
     * stack is not being tracked.
     */
    protected int stackNetId = 0;

    /**
     * 直构的裸 Item 不携带类型化行为（堆叠上限、名称、食用/工具/盔甲等），
     * 已注册 id 必须经 {@link #get(int, Integer, int)} 或 {@link #fromString(String)} 获取。
     * <p>
     * A directly constructed bare {@code Item} carries no typed behavior (stack limit,
     * name, food/tool/armor overrides); registered ids must be obtained via
     * {@link #get(int, Integer, int)} or {@link #fromString(String)}.
     */
    @ApiStatus.Internal
    public Item(int id) {
        this(id, 0, 1, UNKNOWN_STR);
    }

    @ApiStatus.Internal
    public Item(int id, Integer meta) {
        this(id, meta, 1, UNKNOWN_STR);
    }

    @ApiStatus.Internal
    public Item(int id, Integer meta, int count) {
        this(id, meta, count, UNKNOWN_STR);
    }

    /**
     * 直构的裸 Item 不携带类型化行为（堆叠上限、名称、食用/工具/盔甲等），
     * 已注册 id 必须经 {@link #get(int, Integer, int)} 或 {@link #fromString(String)} 获取。
     * <p>
     * A directly constructed bare {@code Item} carries no typed behavior (stack limit,
     * name, food/tool/armor overrides); registered ids must be obtained via
     * {@link #get(int, Integer, int)} or {@link #fromString(String)}.
     */
    @ApiStatus.Internal
    public Item(int id, Integer meta, int count, String name) {
        //this.id = id & 0xffff;
        this.id = id;
        if (meta != null && meta >= 0) {
            this.meta = meta & 0xffff;
        } else {
            this.hasMeta = false;
        }
        this.count = count;
        this.name = name;
    }

    public boolean hasMeta() {
        return hasMeta;
    }

    public boolean canBeActivated() {
        return false;
    }

    /**
     * 使用该物品是否会放置方块（水桶、打火石、火焰弹），用于允许/拒绝方块保护检查。
     * <p>
     * Whether using this item places a block (bucket, flint and steel, fire charge); used by
     * the allow/deny block protection check.
     */
    public boolean placesBlockOnActivate() {
        return false;
    }

    public static void init() {
        if (list == null) {
            list = new Class[65535];
            list[LADDER] = ItemLadder.class; //65
            list[RAIL] = ItemRail.class; //66
            list[CACTUS] = ItemCactus.class; //81
            list[IRON_SHOVEL] = ItemShovelIron.class; //256
            list[IRON_PICKAXE] = ItemPickaxeIron.class; //257
            list[IRON_AXE] = ItemAxeIron.class; //258
            list[FLINT_AND_STEEL] = ItemFlintSteel.class; //259
            list[APPLE] = ItemApple.class; //260
            list[BOW] = ItemBow.class; //261
            list[ARROW] = ItemArrow.class; //262
            list[COAL] = ItemCoal.class; //263
            list[DIAMOND] = ItemDiamond.class; //264
            list[IRON_INGOT] = ItemIngotIron.class; //265
            list[GOLD_INGOT] = ItemIngotGold.class; //266
            list[IRON_SWORD] = ItemSwordIron.class; //267
            list[WOODEN_SWORD] = ItemSwordWood.class; //268
            list[WOODEN_SHOVEL] = ItemShovelWood.class; //269
            list[WOODEN_PICKAXE] = ItemPickaxeWood.class; //270
            list[WOODEN_AXE] = ItemAxeWood.class; //271
            list[STONE_SWORD] = ItemSwordStone.class; //272
            list[STONE_SHOVEL] = ItemShovelStone.class; //273
            list[STONE_PICKAXE] = ItemPickaxeStone.class; //274
            list[STONE_AXE] = ItemAxeStone.class; //275
            list[DIAMOND_SWORD] = ItemSwordDiamond.class; //276
            list[DIAMOND_SHOVEL] = ItemShovelDiamond.class; //277
            list[DIAMOND_PICKAXE] = ItemPickaxeDiamond.class; //278
            list[DIAMOND_AXE] = ItemAxeDiamond.class; //279
            list[STICK] = ItemStick.class; //280
            list[BOWL] = ItemBowl.class; //281
            list[MUSHROOM_STEW] = ItemMushroomStew.class; //282
            list[GOLD_SWORD] = ItemSwordGold.class; //283
            list[GOLD_SHOVEL] = ItemShovelGold.class; //284
            list[GOLD_PICKAXE] = ItemPickaxeGold.class; //285
            list[GOLD_AXE] = ItemAxeGold.class; //286
            list[STRING] = ItemString.class; //287
            list[FEATHER] = ItemFeather.class; //288
            list[GUNPOWDER] = ItemGunpowder.class; //289
            list[WOODEN_HOE] = ItemHoeWood.class; //290
            list[STONE_HOE] = ItemHoeStone.class; //291
            list[IRON_HOE] = ItemHoeIron.class; //292
            list[DIAMOND_HOE] = ItemHoeDiamond.class; //293
            list[GOLD_HOE] = ItemHoeGold.class; //294
            list[WHEAT_SEEDS] = ItemSeedsWheat.class; //295
            list[WHEAT] = ItemWheat.class; //296
            list[BREAD] = ItemBread.class; //297
            list[LEATHER_CAP] = ItemHelmetLeather.class; //298
            list[LEATHER_TUNIC] = ItemChestplateLeather.class; //299
            list[LEATHER_PANTS] = ItemLeggingsLeather.class; //300
            list[LEATHER_BOOTS] = ItemBootsLeather.class; //301
            list[CHAIN_HELMET] = ItemHelmetChain.class; //302
            list[CHAIN_CHESTPLATE] = ItemChestplateChain.class; //303
            list[CHAIN_LEGGINGS] = ItemLeggingsChain.class; //304
            list[CHAIN_BOOTS] = ItemBootsChain.class; //305
            list[IRON_HELMET] = ItemHelmetIron.class; //306
            list[IRON_CHESTPLATE] = ItemChestplateIron.class; //307
            list[IRON_LEGGINGS] = ItemLeggingsIron.class; //308
            list[IRON_BOOTS] = ItemBootsIron.class; //309
            list[DIAMOND_HELMET] = ItemHelmetDiamond.class; //310
            list[DIAMOND_CHESTPLATE] = ItemChestplateDiamond.class; //311
            list[DIAMOND_LEGGINGS] = ItemLeggingsDiamond.class; //312
            list[DIAMOND_BOOTS] = ItemBootsDiamond.class; //313
            list[GOLD_HELMET] = ItemHelmetGold.class; //314
            list[GOLD_CHESTPLATE] = ItemChestplateGold.class; //315
            list[GOLD_LEGGINGS] = ItemLeggingsGold.class; //316
            list[GOLD_BOOTS] = ItemBootsGold.class; //317
            list[FLINT] = ItemFlint.class; //318
            list[RAW_PORKCHOP] = ItemPorkchopRaw.class; //319
            list[COOKED_PORKCHOP] = ItemPorkchopCooked.class; //320
            list[PAINTING] = ItemPainting.class; //321
            list[GOLDEN_APPLE] = ItemAppleGold.class; //322
            list[SIGN] = ItemSign.class; //323
            list[WOODEN_DOOR] = ItemDoorWood.class; //324
            list[BUCKET] = ItemBucket.class; //325
            list[MINECART] = ItemMinecart.class; //328
            list[SADDLE] = ItemSaddle.class; //329
            list[IRON_DOOR] = ItemDoorIron.class; //330
            list[REDSTONE] = ItemRedstone.class; //331
            list[SNOWBALL] = ItemSnowball.class; //332
            list[BOAT] = ItemBoat.class; //333
            list[LEATHER] = ItemLeather.class; //334
            list[KELP] = ItemKelp.class; //335
            list[BRICK] = ItemBrick.class; //336
            list[CLAY] = ItemClay.class; //337
            list[SUGARCANE] = ItemSugarcane.class; //338
            list[PAPER] = ItemPaper.class; //339
            list[BOOK] = ItemBook.class; //340
            list[SLIMEBALL] = ItemSlimeball.class; //341
            list[MINECART_WITH_CHEST] = ItemMinecartChest.class; //342
            list[EGG] = ItemEgg.class; //344
            list[COMPASS] = ItemCompass.class; //345
            list[FISHING_ROD] = ItemFishingRod.class; //346
            list[CLOCK] = ItemClock.class; //347
            list[GLOWSTONE_DUST] = ItemGlowstoneDust.class; //348
            list[RAW_FISH] = ItemFish.class; //349
            list[COOKED_FISH] = ItemFishCooked.class; //350
            list[DYE] = ItemDye.class; //351
            list[BONE] = ItemBone.class; //352
            list[SUGAR] = ItemSugar.class; //353
            list[CAKE] = ItemCake.class; //354
            list[BED] = ItemBed.class; //355
            list[REPEATER] = ItemRedstoneRepeater.class; //356
            list[COOKIE] = ItemCookie.class; //357
            list[MAP] = ItemMap.class; //358
            list[SHEARS] = ItemShears.class; //359
            list[MELON] = ItemMelon.class; //360
            list[PUMPKIN_SEEDS] = ItemSeedsPumpkin.class; //361
            list[MELON_SEEDS] = ItemSeedsMelon.class; //362
            list[RAW_BEEF] = ItemBeefRaw.class; //363
            list[STEAK] = ItemSteak.class; //364
            list[RAW_CHICKEN] = ItemChickenRaw.class; //365
            list[COOKED_CHICKEN] = ItemChickenCooked.class; //366
            list[ROTTEN_FLESH] = ItemRottenFlesh.class; //367
            list[ENDER_PEARL] = ItemEnderPearl.class; //368
            list[BLAZE_ROD] = ItemBlazeRod.class; //369
            list[GHAST_TEAR] = ItemGhastTear.class; //370
            list[GOLD_NUGGET] = ItemNuggetGold.class; //371
            list[NETHER_WART] = ItemNetherWart.class; //372
            list[POTION] = ItemPotion.class; //373
            list[GLASS_BOTTLE] = ItemGlassBottle.class; //374
            list[SPIDER_EYE] = ItemSpiderEye.class; //375
            list[FERMENTED_SPIDER_EYE] = ItemSpiderEyeFermented.class; //376
            list[BLAZE_POWDER] = ItemBlazePowder.class; //377
            list[MAGMA_CREAM] = ItemMagmaCream.class; //378
            list[BREWING_STAND] = ItemBrewingStand.class; //379
            list[CAULDRON] = ItemCauldron.class; //380
            list[ENDER_EYE] = ItemEnderEye.class; //381
            list[GLISTERING_MELON] = ItemMelonGlistering.class; //382
            list[SPAWN_EGG] = ItemSpawnEgg.class; //383
            list[EXPERIENCE_BOTTLE] = ItemExpBottle.class; //384
            list[FIRE_CHARGE] = ItemFireCharge.class; //385
            list[BOOK_AND_QUILL] = ItemBookAndQuill.class; //386
            list[WRITTEN_BOOK] = ItemBookWritten.class; //387
            list[EMERALD] = ItemEmerald.class; //388
            list[ITEM_FRAME] = ItemItemFrame.class; //389
            list[FLOWER_POT] = ItemFlowerPot.class; //390
            list[CARROT] = ItemCarrot.class; //391
            list[POTATO] = ItemPotato.class; //392
            list[BAKED_POTATO] = ItemPotatoBaked.class; //393
            list[POISONOUS_POTATO] = ItemPotatoPoisonous.class; //394
            list[EMPTY_MAP] = ItemEmptyMap.class; //395
            list[GOLDEN_CARROT] = ItemCarrotGolden.class; //396
            list[SKULL] = ItemSkull.class; //397
            list[CARROT_ON_A_STICK] = ItemCarrotOnAStick.class; //398
            list[NETHER_STAR] = ItemNetherStar.class; //399
            list[PUMPKIN_PIE] = ItemPumpkinPie.class; //400
            list[FIREWORKS] = ItemFirework.class; //401
            list[FIREWORKSCHARGE] = ItemFireworkStar.class; //402
            list[ENCHANTED_BOOK] = ItemBookEnchanted.class; //403
            list[COMPARATOR] = ItemRedstoneComparator.class; //404
            list[NETHER_BRICK] = ItemNetherBrick.class; //405
            list[QUARTZ] = ItemQuartz.class; //406
            list[MINECART_WITH_TNT] = ItemMinecartTNT.class; //407
            list[MINECART_WITH_HOPPER] = ItemMinecartHopper.class; //408
            list[COMMAND_BLOCK_MINECART] = ItemMinecartCommandBlock.class; //443
            list[PRISMARINE_SHARD] = ItemPrismarineShard.class; //409
            list[HOPPER] = ItemHopper.class;
            list[RAW_RABBIT] = ItemRabbitRaw.class; //411
            list[COOKED_RABBIT] = ItemRabbitCooked.class; //412
            list[RABBIT_STEW] = ItemRabbitStew.class; //413
            list[RABBIT_FOOT] = ItemRabbitFoot.class; //414
            list[RABBIT_HIDE] = ItemRabbitHide.class; //415
            list[LEATHER_HORSE_ARMOR] = ItemHorseArmorLeather.class; //416
            list[IRON_HORSE_ARMOR] = ItemHorseArmorIron.class; //417
            list[GOLD_HORSE_ARMOR] = ItemHorseArmorGold.class; //418
            list[DIAMOND_HORSE_ARMOR] = ItemHorseArmorDiamond.class; //419
            list[LEAD] = ItemLead.class; //420
            list[NAME_TAG] = ItemNameTag.class; //421
            list[PRISMARINE_CRYSTALS] = ItemPrismarineCrystals.class; //422
            list[RAW_MUTTON] = ItemMuttonRaw.class; //423
            list[COOKED_MUTTON] = ItemMuttonCooked.class; //424
            list[ARMOR_STAND] = ItemArmorStand.class; //425
            list[END_CRYSTAL] = ItemEndCrystal.class; //426
            list[SPRUCE_DOOR] = ItemDoorSpruce.class; //427
            list[BIRCH_DOOR] = ItemDoorBirch.class; //428
            list[JUNGLE_DOOR] = ItemDoorJungle.class; //429
            list[ACACIA_DOOR] = ItemDoorAcacia.class; //430
            list[DARK_OAK_DOOR] = ItemDoorDarkOak.class; //431
            list[CHORUS_FRUIT] = ItemChorusFruit.class; //432
            list[POPPED_CHORUS_FRUIT] = ItemChorusFruitPopped.class; //433
            list[BANNER_PATTERN] = ItemBannerPattern.class; //434
            list[DRAGON_BREATH] = ItemDragonBreath.class; //437
            list[SPLASH_POTION] = ItemPotionSplash.class; //438
            list[LINGERING_POTION] = ItemPotionLingering.class; //441
            list[ELYTRA] = ItemElytra.class; //444
            list[SHULKER_SHELL] = ItemShulkerShell.class; //445
            list[BANNER] = ItemBanner.class; //446
            list[TOTEM] = ItemTotem.class; //450
            list[IRON_NUGGET] = ItemNuggetIron.class; //452
            list[TRIDENT] = ItemTrident.class; //455
            list[BEETROOT] = ItemBeetroot.class; //457
            list[BEETROOT_SEEDS] = ItemSeedsBeetroot.class; //458
            list[BEETROOT_SOUP] = ItemBeetrootSoup.class; //459
            list[RAW_SALMON] = ItemSalmon.class; //460
            list[CLOWNFISH] = ItemClownfish.class; //461
            list[PUFFERFISH] = ItemPufferfish.class; //462
            list[COOKED_SALMON] = ItemSalmonCooked.class; //463
            list[DRIED_KELP] = ItemDriedKelp.class; //464
            list[NAUTILUS_SHELL] = ItemNautilusShell.class; //465
            list[GOLDEN_APPLE_ENCHANTED] = ItemAppleGoldEnchanted.class; //466
            list[HEART_OF_THE_SEA] = ItemHeartOfTheSea.class; //467
            list[SCUTE] = ItemScute.class; //468
            list[TURTLE_SHELL] = ItemTurtleShell.class; //469
            list[PHANTOM_MEMBRANE] = ItemPhantomMembrane.class; //470
            list[CROSSBOW] = ItemCrossbow.class; //471
            list[SPRUCE_SIGN] = ItemSpruceSign.class; //472
            list[BIRCH_SIGN] = ItemBirchSign.class; //473
            list[JUNGLE_SIGN] = ItemJungleSign.class; //474
            list[ACACIA_SIGN] = ItemAcaciaSign.class; //475
            list[DARKOAK_SIGN] = ItemDarkOakSign.class; //476
            list[SWEET_BERRIES] = ItemSweetBerries.class; //477
            list[RECORD_11] = ItemRecord11.class; //510
            list[RECORD_CAT] = ItemRecordCat.class; //501
            list[RECORD_13] = ItemRecord13.class; //500
            list[RECORD_BLOCKS] = ItemRecordBlocks.class; //502
            list[RECORD_CHIRP] = ItemRecordChirp.class; //503
            list[RECORD_FAR] = ItemRecordFar.class; //504
            list[RECORD_WARD] = ItemRecordWard.class; //509
            list[RECORD_MALL] = ItemRecordMall.class; //505
            list[RECORD_MELLOHI] = ItemRecordMellohi.class; //506
            list[RECORD_STAL] = ItemRecordStal.class; //507
            list[RECORD_STRAD] = ItemRecordStrad.class; //508
            list[RECORD_WAIT] = ItemRecordWait.class; //511
            list[SHIELD] = ItemShield.class; //513
            list[RECORD_5] = ItemRecord5.class; //636
            list[DISC_FRAGMENT_5] = ItemDiscFragment5.class; //637
            list[OAK_CHEST_BOAT] = ItemChestBoatOak.class; //638
            list[BIRCH_CHEST_BOAT] = ItemChestBoatBirch.class; //639
            list[JUNGLE_CHEST_BOAT] = ItemChestBoatJungle.class; //640
            list[SPRUCE_CHEST_BOAT] = ItemChestBoatSpruce.class; //641
            list[ACACIA_CHEST_BOAT] = ItemChestBoatAcacia.class; //642
            list[DARK_OAK_CHEST_BOAT] = ItemChestBoatDarkOak.class; //643
            list[MANGROVE_CHEST_BOAT] = ItemChestBoatMangrove.class; //644

            list[BAMBOO_CHEST_RAFT] = ItemChestRaftBamboo.class; //648
            list[CHERRY_CHEST_BOAT] = ItemChestBoatCherry.class; //649
            list[PALE_OAK_CHEST_BOAT] = ItemChestBoatPaleOak.class; //650
            list[POPLAR_CHEST_BOAT] = ItemChestBoatPoplar.class; //651

            list[GLOW_BERRIES] = ItemGlowBerries.class; //654
            list[RECORD_RELIC] = ItemRecordRelic.class; //701
            list[CAMPFIRE] = ItemCampfire.class; //720
            list[SUSPICIOUS_STEW] = ItemSuspiciousStew.class; //734
            list[HONEYCOMB] = ItemHoneycomb.class; //736
            list[HONEY_BOTTLE] = ItemHoneyBottle.class; //737
            list[LODESTONE_COMPASS] = ItemLodestoneCompass.class; //741
            list[NETHERITE_INGOT] = ItemIngotNetherite.class; //742
            list[NETHERITE_SWORD] = ItemSwordNetherite.class; //743
            list[NETHERITE_SHOVEL] = ItemShovelNetherite.class; //744
            list[NETHERITE_PICKAXE] = ItemPickaxeNetherite.class; //745
            list[NETHERITE_AXE] = ItemAxeNetherite.class; //746
            list[NETHERITE_HOE] = ItemHoeNetherite.class; //747
            list[NETHERITE_HELMET] = ItemHelmetNetherite.class; //748
            list[NETHERITE_CHESTPLATE] = ItemChestplateNetherite.class; //749
            list[NETHERITE_LEGGINGS] = ItemLeggingsNetherite.class; //750
            list[NETHERITE_BOOTS] = ItemBootsNetherite.class; //751
            list[NETHERITE_SCRAP] = ItemScrapNetherite.class; //752
            list[CRIMSON_SIGN] = ItemCrimsonSign.class; //753
            list[WARPED_SIGN] = ItemWarpedSign.class; //754
            list[CRIMSON_DOOR] = ItemDoorCrimson.class; //755
            list[WARPED_DOOR] = ItemDoorWarped.class; //756
            list[WARPED_FUNGUS_ON_A_STICK] = ItemWarpedFungusOnAStick.class; //757
            list[CHAIN] = ItemChain.class; //758
            list[RECORD_PIGSTEP] = ItemRecordPigstep.class; //759
            list[NETHER_SPROUTS] = ItemNetherSprouts.class; //760

            list[AMETHYST_SHARD] = ItemAmethystShard.class; //771
            list[SPYGLASS] = ItemSpyglass.class; //772
            list[RECORD_OTHERSIDE] = ItemRecordOtherside.class; //773

            list[SOUL_CAMPFIRE] = ItemCampfireSoul.class; //801

            list[GLOW_ITEM_FRAME] = ItemItemFrameGlow.class; //850

            list[MANGROVE_SIGN] = ItemMangroveSign.class; //1005
            list[BAMBOO_SIGN] = ItemBambooSign.class; //1006
            list[CHERRY_SIGN] = ItemCherrySign.class; //1007 //TODO rename to ItemSignCherry
            list[PALE_OAK_SIGN] = ItemSignPaleOak.class; //1008
            list[POPLAR_SIGN] = ItemSignPoplar.class; //1009

            for (int i = 0; i < 256; ++i) {
                if (Block.list[i] != null) {
                    list[i] = Block.list[i];
                }
            }

            registerNamespacedIdItem(ItemIngotCopper.class);
            registerNamespacedIdItem(ItemRawIron.class);
            registerNamespacedIdItem(ItemRawGold.class);
            registerNamespacedIdItem(ItemRawCopper.class);
            registerNamespacedIdItem(ItemCopperIngot.class);
            registerNamespacedIdItem(ItemEchoShard.class);
            registerNamespacedIdItem(ItemRecoveryCompass.class);
            registerNamespacedIdItem(ItemDoorMangrove.class);
            registerNamespacedIdItem(ItemDoorBamboo.class);
            registerNamespacedIdItem(ItemDoorCherry.class);
            registerNamespacedIdItem(ItemDoorPoplar.class);
            registerNamespacedIdItem(ItemChiseledBookshelf.class);
            registerNamespacedIdItem(ItemCrafter.class);
            //TODO 修改类名格式为ItemSmithingTemplateXXX
            registerNamespacedIdItem(ItemNetheriteUpgradeSmithingTemplate.class);
            registerNamespacedIdItem(ItemSentryArmorTrimSmithingTemplate.class);
            registerNamespacedIdItem(ItemDuneArmorTrimSmithingTemplate.class);
            registerNamespacedIdItem(ItemCoastArmorTrimSmithingTemplate.class);
            registerNamespacedIdItem(ItemWildArmorTrimSmithingTemplate.class);
            registerNamespacedIdItem(ItemWardArmorTrimSmithingTemplate.class);
            registerNamespacedIdItem(ItemEyeArmorTrimSmithingTemplate.class);
            registerNamespacedIdItem(ItemVexArmorTrimSmithingTemplate.class);
            registerNamespacedIdItem(ItemTideArmorTrimSmithingTemplate.class);
            registerNamespacedIdItem(ItemSnoutArmorTrimSmithingTemplate.class);
            registerNamespacedIdItem(ItemRibArmorTrimSmithingTemplate.class);
            registerNamespacedIdItem(ItemSpireArmorTrimSmithingTemplate.class);
            registerNamespacedIdItem(ItemSilenceArmorTrimSmithingTemplate.class);
            registerNamespacedIdItem(ItemWayfinderArmorTrimSmithingTemplate.class);
            registerNamespacedIdItem(ItemRaiserArmorTrimSmithingTemplate.class);
            registerNamespacedIdItem(ItemShaperArmorTrimSmithingTemplate.class);
            registerNamespacedIdItem(ItemHostArmorTrimSmithingTemplate.class);
            registerNamespacedIdItem(ItemAnglerPotterySherd.class);
            registerNamespacedIdItem(ItemArcherPotterySherd.class);
            registerNamespacedIdItem(ItemArmsUpPotterySherd.class);
            registerNamespacedIdItem(ItemBladePotterySherd.class);
            registerNamespacedIdItem(ItemBrewerPotterySherd.class);
            registerNamespacedIdItem(ItemBurnPotterySherd.class);
            registerNamespacedIdItem(ItemDangerPotterySherd.class);
            registerNamespacedIdItem(ItemExplorerPotterySherd.class);
            registerNamespacedIdItem(ItemFriendPotterySherd.class);
            registerNamespacedIdItem(ItemHeartPotterySherd.class);
            registerNamespacedIdItem(ItemHeartbreakPotterySherd.class);
            registerNamespacedIdItem(ItemHowlPotterySherd.class);
            registerNamespacedIdItem(ItemMinerPotterySherd.class);
            registerNamespacedIdItem(ItemMournerPotterySherd.class);
            registerNamespacedIdItem(ItemPlentyPotterySherd.class);
            registerNamespacedIdItem(ItemPrizePotterySherd.class);
            registerNamespacedIdItem(ItemSheafPotterySherd.class);
            registerNamespacedIdItem(ItemShelterPotterySherd.class);
            registerNamespacedIdItem(ItemSkullPotterySherd.class);
            registerNamespacedIdItem(ItemSnortPotterySherd.class);
            registerNamespacedIdItem(ItemBrush.class);
            registerNamespacedIdItem(ItemGoatHorn.class);
            registerNamespacedIdItem(ItemTrialKey.class);
            registerNamespacedIdItem(ItemTrialKeyOminous.class);
            registerNamespacedIdItem(ItemBreezeRod.class);
            registerNamespacedIdItem(ItemWindCharge.class);
            registerNamespacedIdItem(ItemMace.class);
            registerNamespacedIdItem(ItemSmithingTemplateArmorTrimFlow.class);
            registerNamespacedIdItem(ItemSmithingTemplateArmorTrimBolt.class);
            registerNamespacedIdItem(ItemRecordCreator.class);
            registerNamespacedIdItem(ItemRecordCreatorMusicBox.class);
            registerNamespacedIdItem(ItemRecordPrecipice.class);
            registerNamespacedIdItem(ItemFlowPotterySherd.class);
            registerNamespacedIdItem(ItemGusterPotterySherd.class);
            registerNamespacedIdItem(ItemScrapePotterySherd.class);
            registerNamespacedIdItem(ItemBannerPatternFlow.class);
            registerNamespacedIdItem(ItemBannerPatternGuster.class);
            registerNamespacedIdItem(ItemOminousBottle.class);
            registerNamespacedIdItem(ItemBlueEgg.class);
            registerNamespacedIdItem(ItemBrownEgg.class);

            registerNamespacedIdItem(ItemTorchflowerSeeds.class);
            registerNamespacedIdItem(ItemPitcherPod.class);
            registerNamespacedIdItem(ItemArmadilloScute.class);
            registerNamespacedIdItem(ItemWolfArmor.class);
            registerNamespacedIdItem(ItemResinBrick.class);
            registerNamespacedIdItem(ItemHorseArmorCopper.class);
            registerNamespacedIdItem(ItemHorseArmorNetherite.class);
            registerNamespacedIdItem(ItemRecordTears.class);
            registerNamespacedIdItem(ItemRecordLavaChicken.class);
            registerNamespacedIdItem(ItemRecordBounce.class);
            registerNamespacedIdItem(ItemRecordFlurry.class);
            registerNamespacedIdItem(ItemSpearWood.class);
            registerNamespacedIdItem(ItemSpearStone.class);
            registerNamespacedIdItem(ItemSpearIron.class);
            registerNamespacedIdItem(ItemSpearGold.class);
            registerNamespacedIdItem(ItemSpearDiamond.class);
            registerNamespacedIdItem(ItemSpearCopper.class);
            registerNamespacedIdItem(ItemSpearNetherite.class);
            registerNamespacedIdItem(ItemNautilusArmorCopper.class);
            registerNamespacedIdItem(ItemNautilusArmorIron.class);
            registerNamespacedIdItem(ItemNautilusArmorGold.class);
            registerNamespacedIdItem(ItemNautilusArmorDiamond.class);
            registerNamespacedIdItem(ItemNautilusArmorNetherite.class);
            registerNamespacedIdItem(ItemSulfurCubeBucket.class);
            registerNamespacedIdItem(ItemCushionWhite.class);
            registerNamespacedIdItem(ItemCushionLightGray.class);
            registerNamespacedIdItem(ItemCushionGray.class);
            registerNamespacedIdItem(ItemCushionBlack.class);
            registerNamespacedIdItem(ItemCushionBrown.class);
            registerNamespacedIdItem(ItemCushionRed.class);
            registerNamespacedIdItem(ItemCushionOrange.class);
            registerNamespacedIdItem(ItemCushionYellow.class);
            registerNamespacedIdItem(ItemCushionLime.class);
            registerNamespacedIdItem(ItemCushionGreen.class);
            registerNamespacedIdItem(ItemCushionCyan.class);
            registerNamespacedIdItem(ItemCushionLightBlue.class);
            registerNamespacedIdItem(ItemCushionBlue.class);
            registerNamespacedIdItem(ItemCushionPurple.class);
            registerNamespacedIdItem(ItemCushionMagenta.class);
            registerNamespacedIdItem(ItemCushionPink.class);

            registerNamespacedIdItem(ItemSwordCopper.class);
            registerNamespacedIdItem(ItemAxeCopper.class);
            registerNamespacedIdItem(ItemPickaxeCopper.class);
            registerNamespacedIdItem(ItemHoeCopper.class);
            registerNamespacedIdItem(ItemShovelCopper.class);
            registerNamespacedIdItem(ItemHelmetCopper.class);
            registerNamespacedIdItem(ItemChestplateCopper.class);
            registerNamespacedIdItem(ItemLeggingsCopper.class);
            registerNamespacedIdItem(ItemBootsCopper.class);
            registerNamespacedIdItem(ItemNuggetCopper.class);

            registerNamespacedIdItem(ItemHarnessWhite.class);
            registerNamespacedIdItem(ItemHarnessLightGray.class);
            registerNamespacedIdItem(ItemHarnessGray.class);
            registerNamespacedIdItem(ItemHarnessBlack.class);
            registerNamespacedIdItem(ItemHarnessBrown.class);
            registerNamespacedIdItem(ItemHarnessRed.class);
            registerNamespacedIdItem(ItemHarnessOrange.class);
            registerNamespacedIdItem(ItemHarnessYellow.class);
            registerNamespacedIdItem(ItemHarnessLime.class);
            registerNamespacedIdItem(ItemHarnessGreen.class);
            registerNamespacedIdItem(ItemHarnessCyan.class);
            registerNamespacedIdItem(ItemHarnessLightBlue.class);
            registerNamespacedIdItem(ItemHarnessBlue.class);
            registerNamespacedIdItem(ItemHarnessPurple.class);
            registerNamespacedIdItem(ItemHarnessMagenta.class);
            registerNamespacedIdItem(ItemHarnessPink.class);

            registerNamespacedIdItem(ItemBundle.class);
            registerNamespacedIdItem(ItemBundleWhite.class);
            registerNamespacedIdItem(ItemBundleLightGray.class);
            registerNamespacedIdItem(ItemBundleGray.class);
            registerNamespacedIdItem(ItemBundleBlack.class);
            registerNamespacedIdItem(ItemBundleBrown.class);
            registerNamespacedIdItem(ItemBundleRed.class);
            registerNamespacedIdItem(ItemBundleOrange.class);
            registerNamespacedIdItem(ItemBundleYellow.class);
            registerNamespacedIdItem(ItemBundleLime.class);
            registerNamespacedIdItem(ItemBundleGreen.class);
            registerNamespacedIdItem(ItemBundleCyan.class);
            registerNamespacedIdItem(ItemBundleLightBlue.class);
            registerNamespacedIdItem(ItemBundleBlue.class);
            registerNamespacedIdItem(ItemBundlePurple.class);
            registerNamespacedIdItem(ItemBundleMagenta.class);
            registerNamespacedIdItem(ItemBundlePink.class);

            registerNamespacedIdItem(ItemIceBall.class);

            // 添加原版物品到NAMESPACED_ID_ITEM
            // Add vanilla items to NAMESPACED_ID_ITEM
            RuntimeItemMapping mapping = RuntimeItems.getMapping(GameVersion.getLastVersion());
            for (Object2IntMap.Entry<String> entity : mapping.getName2RuntimeId().object2IntEntrySet()) {
                try {
                    RuntimeItemMapping.LegacyEntry legacyEntry = mapping.fromRuntime(entity.getIntValue());
                    int id = legacyEntry.getLegacyId();
                    int damage = 0;
                    if (legacyEntry.isHasDamage()) {
                        damage = legacyEntry.getDamage();
                    }
                    Item item = Item.get(id, damage);
                    if (item.getId() != 0 && !NAMESPACED_ID_ITEM.containsKey(entity.getKey())) {
                        NAMESPACED_ID_ITEM.put(entity.getKey(), () -> item);
                        markRegisteredStringItemIdentifier(entity.getKey(), false);
                    }
                } catch (Exception ignored) {

                }
            }
        }

        clearCreativeItems();
    }

    private static final CreativeItems CREATIVE_ITEMS = new CreativeItems();

    public static void initCreativeItems() {
        Server.getInstance().getLogger().debug("Loading creative items...");
        isInitializingCreativeItems = true;
        clearCreativeItems();

        // Only load the latest version; runtime filtering via isSupportedOn per protocol
        registerCreativeItemsNew(GameVersion.V1_26_70, GameVersion.V1_26_70, CREATIVE_ITEMS);

        isInitializingCreativeItems = false;
        creativeItemsInitialized = true;
    }

    private static void registerCreativeItemsNew(GameVersion gameVersion, GameVersion blockPaletteVersion, CreativeItems creativeItems) {
        int protocol = gameVersion.getProtocol();
        JsonObject root;
        JsonArray itemsArray;
        try (InputStream stream = Server.class.getClassLoader().getResourceAsStream("creative_items.json")) {
            root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            itemsArray = root.getAsJsonArray("items");
            if (itemsArray.isEmpty()) {
                throw new IllegalStateException("Empty items");
            }
        } catch (Exception e) {
            throw new AssertionError("Error while loading creative items for protocol " + protocol, e);
        }

        RuntimeItemMapping mapping = RuntimeItems.getMapping(gameVersion);
        if (protocol >= ProtocolInfo.v1_21_60) {
            JsonArray groupsArray = root.getAsJsonArray("groups");
            if (groupsArray.isEmpty()) {
                throw new IllegalStateException("Empty groups");
            }

            int creativeGroupId = 0;

            for (JsonElement obj : groupsArray.asList()) {
                JsonObject groupRoot = obj.getAsJsonObject();

                Item icon = mapping.parseCreativeItem(groupRoot.get("icon").getAsJsonObject(), true, blockPaletteVersion);
                if (icon == null) {
                    icon = Item.get(AIR);
                }

                CreativeItemGroup creativeGroup = new CreativeItemGroup(creativeGroupId++,
                        CreativeItemCategory.valueOf(groupRoot.get("category").getAsString().toUpperCase(Locale.ROOT)),
                        groupRoot.get("name").getAsString(),
                        icon);

                creativeItems.addGroup(creativeGroup);
            }
        }

        for (JsonElement element : itemsArray) {
            JsonObject creativeItem = element.getAsJsonObject();
            Item item = mapping.parseCreativeItem(creativeItem, true, blockPaletteVersion);
            if (item != null && !item.getName().equals(UNKNOWN_STR)) {
                // Add only implemented items
                CreativeItemGroup creativeGroup = null;
                if (protocol >= ProtocolInfo.v1_21_60) {
                    creativeGroup = creativeItems.getGroups().get(creativeItem.get("groupId").getAsInt());
                }
                creativeItems.add(item, creativeGroup);
            }
        }

        ArrayList<String> mappingCustomItems = mapping.getCustomItems();
        for (Map.Entry<String, PendingCreativeItem> entry : PENDING_CREATIVE_ITEMS.entrySet()) {
            String identifier = entry.getKey();
            if (identifier.contains(":") && !mappingCustomItems.contains(identifier)) {
                continue;
            }
            PendingCreativeItem pending = entry.getValue();
            creativeItems.add(pending.item().clone(), pending.category(), pending.group());
        }
    }

    public static void clearCreativeItems() {
        CREATIVE_ITEMS.clear();
    }

    public static ArrayList<Item> getCreativeItems() {
        return new ArrayList<>(getCreativeItemsAndGroups().getItems());
    }

    /**
     * @deprecated Use {@link #getCreativeItems()} instead
     */
    @Deprecated
    public static ArrayList<Item> getCreativeItems(int protocol) {
        return getCreativeItems(GameVersion.byProtocol(protocol, Server.getInstance().onlyNetEaseMode));
    }

    public static ArrayList<Item> getCreativeItems(GameVersion gameVersion) {
        return new ArrayList<>(getCreativeItemsAndGroups().getItems(gameVersion));
    }

    public static CreativeItems getCreativeItemsAndGroups() {
        return CREATIVE_ITEMS;
    }

    /**
     * @deprecated Use {@link #getCreativeItemsAndGroups()} instead, version parameter is no longer used
     */
    @Deprecated
    public static CreativeItems getCreativeItemsAndGroups(int protocol) {
        return getCreativeItemsAndGroups();
    }

    /**
     * @deprecated Use {@link #getCreativeItemsAndGroups()} instead, version parameter is no longer used
     */
    @Deprecated
    public static CreativeItems getCreativeItemsAndGroups(GameVersion protocol) {
        return getCreativeItemsAndGroups();
    }

    public static void addCreativeItem(Item item) {
        addCreativeItem(item, CreativeItemCategory.ITEMS, "");
    }

    public static void addCreativeItem(Item item, CreativeItemCategory category, String group) {
        if (!isInitializingCreativeItems && !creativeItemsInitialized) {
            PENDING_CREATIVE_ITEMS.put(item.getId() + "_" + item.getDamage(),
                    new PendingCreativeItem(item.clone(), category, group));
        }
        CREATIVE_ITEMS.add(item.clone(), category, group);
    }

    /**
     * @deprecated Use {@link #addCreativeItem(Item)} instead, version parameter is no longer used
     */
    @Deprecated
    public static void addCreativeItem(int protocol, Item item) {
        addCreativeItem(item);
    }

    /**
     * @deprecated Use {@link #addCreativeItem(Item, CreativeItemCategory, String)} instead, version parameter is no longer used
     */
    @Deprecated
    public static void addCreativeItem(int protocol, Item item, CreativeItemCategory category, String group) {
        addCreativeItem(item, category, group);
    }

    /**
     * @deprecated Use {@link #addCreativeItem(Item)} instead, version parameter is no longer used
     */
    @Deprecated
    public static void addCreativeItem(GameVersion protocol, Item item) {
        addCreativeItem(item);
    }

    /**
     * @deprecated Use {@link #addCreativeItem(Item, CreativeItemCategory, String)} instead, version parameter is no longer used
     */
    @Deprecated
    public static void addCreativeItem(GameVersion protocol, Item item, CreativeItemCategory category, String group) {
        addCreativeItem(item, category, group);
    }

    public static void removeCreativeItem(Item item) {
        // Item 未重写 hashCode，Map.remove 按身份哈希定位，传入新构造的实例永远匹配失败，
        // 必须按 equals 语义迭代删除
        // Item does not override hashCode, so Map.remove locates by identity hash and never
        // matches a freshly constructed instance; iterate with equals semantics instead
        var contents = CREATIVE_ITEMS.getContents();
        boolean checkDamage = !item.isTool();
        contents.keySet().removeIf(existing -> item.equals(existing, checkDamage));

        Set<CreativeItemGroup> referenced = new HashSet<>();
        for (CreativeItemGroup group : contents.values()) {
            if (group != null) {
                referenced.add(group);
            }
        }
        CREATIVE_ITEMS.getGroups().removeIf(group -> !referenced.contains(group));
    }

    /**
     * @deprecated Use {@link #removeCreativeItem(Item)} instead, version parameter is no longer used
     */
    @Deprecated
    public static void removeCreativeItem(int protocol, Item item) {
        removeCreativeItem(item);
    }

    /**
     * @deprecated Use {@link #removeCreativeItem(Item)} instead, version parameter is no longer used
     */
    @Deprecated
    public static void removeCreativeItem(GameVersion protocol, Item item) {
        removeCreativeItem(item);
    }

    public static boolean isCreativeItem(Item item) {
        for (Item aCreative : Item.getCreativeItemsAndGroups().getItems()) {
            if (item.equals(aCreative, !item.isTool())) {
                return true;
            }
        }
        return false;
    }

    public static boolean isCreativeItem(GameVersion gameVersion, Item item) {
        for (Item aCreative : Item.getCreativeItemsAndGroups().getItems(gameVersion)) {
            if (item.equals(aCreative, !item.isTool())) {
                return true;
            }
        }
        return false;
    }

    /**
     * @deprecated Use {@link #isCreativeItem(Item)} instead, version parameter is no longer used
     */
    @Deprecated
    public static boolean isCreativeItem(int protocol, Item item) {
        return isCreativeItem(GameVersion.byProtocol(protocol, Server.getInstance().onlyNetEaseMode), item);
    }

    public static Item getCreativeItem(int index) {
        return getCreativeItem(Item.getCreativeItems(), index);
    }

    /**
     * @deprecated Use {@link #getCreativeItem(int)} instead, version parameter is no longer used
     */
    @Deprecated
    public static Item getCreativeItem(int protocol, int index) {
        return getCreativeItem(GameVersion.byProtocol(protocol, Server.getInstance().onlyNetEaseMode), index);
    }

    /**
     * @deprecated Use {@link #getCreativeItem(int)} instead, version parameter is no longer used
     */
    @Deprecated
    public static Item getCreativeItem(GameVersion gameVersion, int index) {
        return getCreativeItem(Item.getCreativeItems(gameVersion), index);
    }

    public static int getCreativeItemIndex(Item item) {
        return getCreativeItemIndex(Item.getCreativeItems(), item);
    }

    public static int getCreativeItemIndex(GameVersion gameVersion, Item item) {
        return getCreativeItemIndex(Item.getCreativeItems(gameVersion), item);
    }

    /**
     * @deprecated Use {@link #getCreativeItemIndex(Item)} instead, version parameter is no longer used
     */
    @Deprecated
    public static int getCreativeItemIndex(int protocol, Item item) {
        return getCreativeItemIndex(GameVersion.byProtocol(protocol, Server.getInstance().onlyNetEaseMode), item);
    }

    private static Item getCreativeItem(ArrayList<Item> items, int index) {
        return (index >= 0 && index < items.size()) ? items.get(index) : null;
    }

    private static int getCreativeItemIndex(ArrayList<Item> items, Item item) {
        for (int i = 0; i < items.size(); i++) {
            if (item.equals(items.get(i), !item.isTool())) {
                return i;
            }
        }
        return -1;
    }

    @SneakyThrows
    public static void registerNamespacedIdItem(@NotNull Class<? extends StringItem> item) {
        Constructor<? extends StringItem> declaredConstructor = item.getDeclaredConstructor();
        var Item = declaredConstructor.newInstance();
        registerNamespacedIdItem(Item.getNamespaceId(), stringItemSupplier(declaredConstructor));
        markRegisteredStringItemIdentifier(Item.getNamespaceId(), true);
    }

    public static void registerNamespacedIdItem(@NotNull String namespacedId, @NotNull Constructor<? extends Item> constructor) {
        Preconditions.checkNotNull(namespacedId, "namespacedId is null");
        Preconditions.checkNotNull(constructor, "constructor is null");
        NAMESPACED_ID_ITEM.put(namespacedId.toLowerCase(Locale.ROOT), itemSupplier(constructor));
        markRegisteredStringItemIdentifier(namespacedId, StringItem.class.isAssignableFrom(constructor.getDeclaringClass()));
    }

    public static void registerNamespacedIdItem(@NotNull String namespacedId, @NotNull Supplier<Item> constructor) {
        Preconditions.checkNotNull(namespacedId, "namespacedId is null");
        Preconditions.checkNotNull(constructor, "constructor is null");
        String normalizedNamespacedId = normalizeNamespacedItemIdentifier(namespacedId);
        NAMESPACED_ID_ITEM.put(normalizedNamespacedId, constructor);
        clearRegisteredStringItemIdentifierCache(normalizedNamespacedId);
    }

    public static boolean isRegisteredStringItemIdentifier(@NotNull String namespacedId) {
        Preconditions.checkNotNull(namespacedId, "namespacedId is null");
        String normalizedNamespacedId = normalizeNamespacedItemIdentifier(namespacedId);
        if (REGISTERED_STRING_ITEM_IDENTIFIERS.contains(normalizedNamespacedId)) {
            return true;
        }
        if (REGISTERED_NON_STRING_ITEM_IDENTIFIERS.contains(normalizedNamespacedId)) {
            return false;
        }

        Supplier<Item> constructor = NAMESPACED_ID_ITEM.get(normalizedNamespacedId);
        if (constructor == null) {
            return false;
        }

        try {
            boolean isStringItem = constructor.get() instanceof StringItem;
            markRegisteredStringItemIdentifier(normalizedNamespacedId, isStringItem);
            return isStringItem;
        } catch (Exception e) {
            log.warn("Could not determine whether {} is a StringItem", normalizedNamespacedId, e);
            markRegisteredStringItemIdentifier(normalizedNamespacedId, false);
            return false;
        }
    }

    private static String normalizeNamespacedItemIdentifier(@NotNull String namespacedId) {
        return namespacedId.toLowerCase(Locale.ROOT);
    }

    private static void markRegisteredStringItemIdentifier(@NotNull String namespacedId, boolean stringItem) {
        String normalizedNamespacedId = normalizeNamespacedItemIdentifier(namespacedId);
        if (stringItem) {
            REGISTERED_NON_STRING_ITEM_IDENTIFIERS.remove(normalizedNamespacedId);
            REGISTERED_STRING_ITEM_IDENTIFIERS.add(normalizedNamespacedId);
        } else {
            REGISTERED_STRING_ITEM_IDENTIFIERS.remove(normalizedNamespacedId);
            REGISTERED_NON_STRING_ITEM_IDENTIFIERS.add(normalizedNamespacedId);
        }
    }

    private static void clearRegisteredStringItemIdentifierCache(@NotNull String namespacedId) {
        String normalizedNamespacedId = normalizeNamespacedItemIdentifier(namespacedId);
        REGISTERED_STRING_ITEM_IDENTIFIERS.remove(normalizedNamespacedId);
        REGISTERED_NON_STRING_ITEM_IDENTIFIERS.remove(normalizedNamespacedId);
    }

    @NotNull
    private static Supplier<Item> itemSupplier(@NotNull Constructor<? extends Item> constructor) {
        return () -> {
            try {
                return constructor.newInstance();
            } catch (ReflectiveOperationException e) {
                throw new UnsupportedOperationException(e);
            }
        };
    }

    @NotNull
    private static Supplier<Item> stringItemSupplier(@NotNull Constructor<? extends StringItem> constructor) {
        return () -> {
            try {
                return (Item) constructor.newInstance();
            } catch (ReflectiveOperationException e) {
                throw new UnsupportedOperationException(e);
            }
        };
    }

    public static OK<?> registerCustomItem(@NotNull List<Class<? extends CustomItem>> itemClassList) {
        for (Class<? extends CustomItem> itemClass : itemClassList) {
            OK<?> result = registerCustomItem(itemClass);
            if (!result.ok()) {
                return result;
            }
        }
        return new OK<>(true);
    }

    public static OK<?> registerCustomItem(@NotNull Class<? extends CustomItem> clazz) {
        return registerCustomItem(clazz, true);
    }

    public static OK<?> registerCustomItem(@NotNull Class<? extends CustomItem> clazz, boolean addCreativeItem) {
        CustomItem customItem;
        Supplier<Item> supplier;

        try {
            var method = clazz.getDeclaredConstructor();
            method.setAccessible(true);
            customItem = method.newInstance();
            supplier = () -> {
                try {
                    return (Item) method.newInstance();
                } catch (ReflectiveOperationException e) {
                    throw new UnsupportedOperationException(e);
                }
            };
        } catch (InstantiationException | IllegalAccessException | InvocationTargetException |
                 NoSuchMethodException e) {
            return new OK<>(false, e);
        }

        if (CUSTOM_ITEMS.containsKey(customItem.getNamespaceId())) {
            return new OK<>(false, "The custom item with the namespace ID \"" + customItem.getNamespaceId() + "\" is already registered!");
        }
        CUSTOM_ITEMS.put(customItem.getNamespaceId(), supplier);
        CustomItemDefinition customDef = customItem.getDefinition();
        CUSTOM_ITEM_DEFINITIONS.put(customItem.getNamespaceId(), customDef);
        registerNamespacedIdItem(customItem.getNamespaceId(), supplier);
        markRegisteredStringItemIdentifier(customItem.getNamespaceId(), true);

        // 在服务端注册自定义物品的tag
        if (customDef.getNbt(ProtocolInfo.CURRENT_PROTOCOL).get("components") instanceof CompoundTag componentTag) {
            var tagList = componentTag.getList("item_tags", StringTag.class);
            if (!tagList.isEmpty()) {
                ItemTag.registerItemTag(customItem.getNamespaceId(), tagList.getAll().stream().map(tag -> tag.data).collect(Collectors.toSet()));
            }
        }

        // Register custom item in all RuntimeItemMappings
        for (RuntimeItemMapping mapping : RuntimeItems.values()) {
            mapping.registerCustomItem(customItem);
        }

        // Only add creative item once; runtime filtering via isSupportedOn per protocol
        if (addCreativeItem) {
            CustomItemDefinition definition = customItem.getDefinition();
            CREATIVE_ITEMS.add(((Item) customItem).clone(), definition.getCreativeCategory(), definition.getCreativeGroup());
            PENDING_CREATIVE_ITEMS.put(customItem.getNamespaceId(),
                    new PendingCreativeItem((Item) customItem, definition.getCreativeCategory(), definition.getCreativeGroup()));
        }

        return new OK<Void>(true);
    }


    public static void deleteCustomItem(String namespaceId) {
        if (CUSTOM_ITEMS.containsKey(namespaceId)) {
            Item customItem = fromString(namespaceId);
            CUSTOM_ITEMS.remove(namespaceId);
            CUSTOM_ITEM_DEFINITIONS.remove(namespaceId);
            PENDING_CREATIVE_ITEMS.remove(namespaceId);

            // Remove from all RuntimeItemMappings
            for (RuntimeItemMapping mapping : RuntimeItems.values()) {
                mapping.deleteCustomItem((CustomItem) customItem);
            }

            ItemTag.removeItemTag(namespaceId);
            NAMESPACED_ID_ITEM.remove(normalizeNamespacedItemIdentifier(namespaceId));
            clearRegisteredStringItemIdentifierCache(namespaceId);

            // Remove from creative items
            removeCreativeItem(customItem);
        }
    }


    public static HashMap<String, Supplier<? extends Item>> getCustomItems() {
        return new HashMap<>(CUSTOM_ITEMS);
    }

    public static HashMap<String, CustomItemDefinition> getCustomItemDefinition() {
        return new HashMap<>(CUSTOM_ITEM_DEFINITIONS);
    }

    /** Direct lookup without cloning; for hot paths instead of {@link #getCustomItemDefinition()}{@code .get(id)}. */
    public static CustomItemDefinition getCustomItemDefinition(String namespaceId) {
        return CUSTOM_ITEM_DEFINITIONS.get(namespaceId);
    }

    static Map<String, CustomItemDefinition> customItemDefinitions() {
        return CUSTOM_ITEM_DEFINITIONS;
    }

    public static Item get(int id) {
        return get(id, 0);
    }

    public static Item get(int id, Integer meta) {
        return get(id, meta, 1);
    }

    public static Item get(int id, Integer meta, int count) {
        return get(id, meta, count, new byte[0]);
    }

    /**
     * Creates the item form of a block ID.
     * <p>
     * Block IDs above 255 use the negative legacy alias in the item registry;
     * keeping this conversion explicit avoids confusing overlapping item and
     * block ID spaces in {@link #get(int, Integer, int)}.
     *
     * @param blockId the block ID
     * @return the item form of the block
     */
    public static Item getBlockItem(int blockId) {
        return getBlockItem(blockId, 0, 1);
    }

    /**
     * Creates the item form of a block ID with metadata.
     *
     * @param blockId the block ID
     * @param meta block metadata
     * @return the item form of the block
     */
    public static Item getBlockItem(int blockId, Integer meta) {
        return getBlockItem(blockId, meta, 1);
    }

    /**
     * 方块 ID 对应的物品 ID：高于 255 的方块在物品注册表里用负的旧版别名。
     * <p>
     * Item id of a block: block ids above 255 use the negative legacy alias in the item registry.
     */
    public static int getBlockItemId(int blockId) {
        return blockId > 255 ? 255 - blockId : blockId;
    }

    /**
     * Creates the item form of a block ID with metadata and count.
     *
     * @param blockId the block ID
     * @param meta block metadata
     * @param count item count
     * @return the item form of the block
     */
    public static Item getBlockItem(int blockId, Integer meta, int count) {
        return get(getBlockItemId(blockId), meta, count);
    }

    public static Item get(int id, Integer meta, int count, byte[] tags) {
        try {
            Class<?> c;
            if (id < 0) {
                int blockId = 255 - id;
                if (blockId >= CustomBlockManager.LOWEST_CUSTOM_BLOCK_ID) {
                    c = CustomBlockManager.get().getClassType(blockId);
                } else {
                    c = Block.list[blockId];
                }
            } else {
                c = list[id];
            }
            Item item;

            if (c == null) {
                item = createFallbackItem(id, meta, count);
            } else if (id < 256 && id != 166) {
                if (meta >= 0) {
                    item = new ItemBlock(Block.get(id, meta), meta, count);
                } else {
                    item = new ItemBlock(Block.get(id), meta, count);
                }
            } else {
                item = ((Item) c.getConstructor(Integer.class, int.class).newInstance(meta, count));
            }

            if (tags.length != 0) {
                item.setCompoundTag(tags);
            }

            return item;
        } catch (Exception e) {
            return createFallbackItem(id, meta, count).setCompoundTag(tags);
        }
    }

    /**
     * 已在告警过的未知物品 id，避免网络/NBT 路径重复刷日志。
     * <p>
     * Unknown item ids already warned about, so network/NBT paths do not spam.
     */
    private static final Set<Integer> warnedUnknownIds = Collections.newSetFromMap(new ConcurrentHashMap<>());

    /**
     * 无注册类的数字 id 回退：先按映射表反查标识符归一到类型化物品（如 519 -> ItemCopperIngot，
     * 消灭同一物品的双 id 表示）；有名字但无类的（教育版物品等）至少带上正确名称；
     * 完全未知的 id 才落回裸 Item 并每个 id 告警一次。
     * <p>
     * Fallback for numeric ids without a registered class: resolve the identifier
     * from the legacy mapping first and normalize to the typed item (e.g. 519 ->
     * ItemCopperIngot, removing the dual-id representation of one item); ids that
     * have a name but no class (education items etc.) at least carry the proper
     * name; only truly unknown ids fall back to a bare Item, warned once per id.
     */
    private static Item createFallbackItem(int id, Integer meta, int count) {
        String identifier = RuntimeItems.getLegacyStringFromLegacyId(id);
        if (identifier != null) {
            Supplier<Item> supplier = NAMESPACED_ID_ITEM.get(identifier);
            if (supplier != null) {
                try {
                    Item item = supplier.get();
                    if (item != null) {
                        // 无类型类的标识符注册的是共享原型 supplier（() -> item），克隆后才能改状态
                        item = item.clone();
                    }
                    if (item != null) {
                        item.setCount(count);
                        if (meta != null && meta >= 0) {
                            item.setDamage(meta);
                        }
                        return item;
                    }
                } catch (Exception ignored) {
                }
            }
            String fallbackName = identifier.indexOf(':') >= 0 ? StringItem.createItemName(identifier) : identifier;
            return new Item(id, meta, count, fallbackName);
        }
        if (warnedUnknownIds.add(id)) {
            log.warn("Unknown item id {}, falling back to a bare Item", id);
        }
        return new Item(id, meta, count);
    }

    public static Item fromString(String str) {
        if (str == null) {
            return AIR_ITEM.clone();
        }
        String normalized = str.trim().replace(' ', '_').toLowerCase(Locale.ROOT);
        Matcher matcher = ITEM_STRING_PATTERN.matcher(normalized);
        if (!matcher.matches()) {
            return AIR_ITEM.clone();
        }

        String name = matcher.group(2);
        OptionalInt meta = OptionalInt.empty();
        String metaGroup;
        if (name != null) {
            metaGroup = matcher.group(3);
        } else {
            metaGroup = matcher.group(5);
        }
        if (metaGroup != null) {
            try {
                meta = OptionalInt.of(Short.parseShort(metaGroup));
            } catch (NumberFormatException ignored) {
                return AIR_ITEM.clone();
            }
        }

        String numericIdGroup = matcher.group(4);
        boolean explicitNamespace = name != null && matcher.group(1) != null;
        if (name != null) {
            String namespaceGroup = matcher.group(1);
            String namespacedId;
            if (namespaceGroup != null) {
                namespacedId = namespaceGroup + ":" + name;
            } else {
                namespacedId = "minecraft:" + name;
            }
            if ("minecraft:air".equals(namespacedId)) {
                return Item.AIR_ITEM.clone();
            }

            Supplier<Item> constructor = NAMESPACED_ID_ITEM.get(namespacedId);
            if (constructor != null) {
                try {
                    Item item = constructor.get();
                    if (meta.isPresent()) {
                        int metaValue = meta.getAsInt();
                        if (metaValue != 0) {
                            item.setDamage(metaValue);
                        }
                    }
                    // Avoid the upcoming changes to the original item object
                    return item.clone();
                } catch (Exception e) {
                    log.warn("Could not create a new instance of {} using the namespaced id {}", constructor, namespacedId, e);
                }
            }

            //common item
            int id = RuntimeItems.getLegacyIdFromLegacyString(namespacedId);
            if (id != -1) { // id == -1 means not found
                return get(id, meta.orElse(0));
            }

            // Flattened identifier lookup (e.g., minecraft:oak_log -> minecraft:log + damage 0)
            int[] flattenedEntry = RuntimeItems.getLegacyFromFlattenedId(namespacedId);
            if (flattenedEntry != null) {
                return get(flattenedEntry[0], meta.orElse(flattenedEntry[1]));
            }

            if (namespaceGroup != null && !namespaceGroup.equals("minecraft")) {
                return Item.AIR_ITEM.clone();
            }
        } else if (numericIdGroup != null) {
            final int id;
            try {
                id = Integer.parseInt(numericIdGroup);
            } catch (NumberFormatException ignored) {
                return AIR_ITEM.clone();
            }
            return get(id, meta.orElse(0));
        }

        if (name == null) {
            return Item.AIR_ITEM.clone();
        }

        int id = 0;
        try {
            id = BlockID.class.getField(name.toUpperCase(Locale.ROOT)).getInt(null);
            if (id > 255) {
                id = 255 - id;
            }
        } catch (Exception ignore) {
            try {
                id = ItemID.class.getField(name.toUpperCase(Locale.ROOT)).getInt(null);
            } catch (Exception ignore1) {
            }
        }
        // An explicit "minecraft:" name reaches this legacy constant fallback only after every
        // registry missed it. Keep it only when the result has a runtime item mapping; otherwise a
        // block-only constant (e.g. PALE_OAK_DOOR -> -990) would become an item no client can see.
        if (explicitNamespace && id != 0 && !isRegisteredLegacyItem(id, meta.orElse(0))) {
            return Item.AIR_ITEM.clone();
        }
        return get(id, meta.orElse(0));
    }

    private static boolean isRegisteredLegacyItem(int id, int meta) {
        try {
            return RuntimeItems.getMapping(GameVersion.getLastVersion()).isRegistered(id, meta);
        } catch (IllegalStateException notInitialized) {
            // Before the runtime item tables are loaded keep the historical lookup result.
            return true;
        }
    }

    public static Item fromJson(Map<String, Object> data) {
        return fromJson(data, false);
    }

    public static Item fromJson(Map<String, Object> data, boolean ignoreUnsupported) {
        String nbt = (String) data.get("nbt_b64");
        byte[] nbtBytes;
        if (nbt != null) {
            nbtBytes = Base64.getDecoder().decode(nbt);
        } else { // Support old format for backwards compatibility
            nbt = (String) data.getOrDefault("nbt_hex", null);
            if (nbt == null) {
                nbtBytes = new byte[0];
            } else {
                nbtBytes = Utils.parseHexBinary(nbt);
            }
        }

        Object id1 = data.get("id");
        if (ignoreUnsupported && !Utils.hasItemOrBlock(id1)) {
            return null;
        }
        Item item = fromString(id1 + ":" + data.getOrDefault("damage", 0));
        item.setCount(Utils.toInt(data.getOrDefault("count", 1)));
        item.setCompoundTag(nbtBytes);
        return item;
    }

    public static Item fromJsonOld(Map<String, Object> data) {
        String nbt = (String) data.getOrDefault("nbt_hex", "");
        return get(Utils.toInt(data.get("id")), Utils.toInt(data.getOrDefault("damage", 0)), Utils.toInt(data.getOrDefault("count", 1)), nbt.isEmpty() ? new byte[0] : Utils.parseHexBinary(nbt));
    }

    public static Item[] fromStringMultiple(String str) {
        String[] b = str.split(",");
        Item[] items = new Item[b.length - 1];
        for (int i = 0; i < b.length; i++) {
            items[i] = fromString(b[i]);
        }
        return items;
    }

    public Item setCompoundTag(CompoundTag tag) {
        this.setNamedTag(tag);
        return this;
    }

    public Item setCompoundTag(byte[] tags) {
        this.tags = tags == null ? new byte[0] : tags;
        this.cachedNBT = null;
        return this;
    }

    public byte[] getCompoundTag() {
        return tags;
    }

    public boolean hasCompoundTag() {
        return this.tags != null && this.tags.length > 0;
    }

    public boolean hasCustomBlockData() {
        if (!this.hasCompoundTag()) {
            return false;
        }

        CompoundTag tag = this.getNamedTag();
        return tag.get("BlockEntityTag") instanceof CompoundTag;

    }

    public Item clearCustomBlockData() {
        if (!this.hasCompoundTag()) {
            return this;
        }
        CompoundTag tag = this.getNamedTag();

        if (tag.get("BlockEntityTag") instanceof CompoundTag) {
            tag.remove("BlockEntityTag");
            this.setNamedTag(tag);
        }

        return this;
    }

    public Item setCustomBlockData(CompoundTag compoundTag) {
        CompoundTag tags = compoundTag.copy();
        tags.setName("BlockEntityTag");

        CompoundTag tag;
        if (!this.hasCompoundTag()) {
            tag = new CompoundTag();
        } else {
            tag = this.getNamedTag();
        }

        tag.putCompound("BlockEntityTag", tags);
        this.setNamedTag(tag);

        return this;
    }

    public CompoundTag getCustomBlockData() {
        if (!this.hasCompoundTag()) {
            return null;
        }

        CompoundTag tag = this.getNamedTag();

        if (tag.contains("BlockEntityTag")) {
            Tag bet = tag.get("BlockEntityTag");
            if (bet instanceof CompoundTag) {
                return (CompoundTag) bet;
            }
        }

        return null;
    }

    public boolean hasEnchantments() {
        if (!this.hasCompoundTag()) {
            return false;
        }

        CompoundTag tag = this.getNamedTag();

        if (tag.contains("ench")) {
            Tag enchTag = tag.get("ench");
            return enchTag instanceof ListTag;
        }

        return false;
    }

    /**
     * 通过附魔id来查找对应附魔的等级
     * <p>
     * Find the enchantment level by the enchantment id.
     *
     * @param id The enchantment ID from {@link Enchantment} constants.
     * @return {@code 0} if the item don't have that enchantment or the current level of the given enchantment.
     */
    public int getEnchantmentLevel(int id) {
        Enchantment enchantment = this.getEnchantment(id);
        return enchantment == null ? 0 : enchantment.getLevel();
    }

    public Enchantment getEnchantment(int id) {
        return getEnchantment((short) (id & 0xffff));
    }

    public Enchantment getEnchantment(short id) {
        if (!this.hasEnchantments()) {
            return null;
        }

        ListTag<CompoundTag> enchantments = this.getNamedTag().getList("ench", CompoundTag.class);
        CompoundTag singleEntry = singleEnchantmentEntry(enchantments);
        if (singleEntry != null) {
            return findEnchantment(singleEntry, id);
        }

        for (CompoundTag entry : enchantments.getAll()) {
            if (entry.getShort("id") == id) {
                Enchantment e = Enchantment.getEnchantment(entry.getShort("id"));
                if (e != null) {
                    e.setLevel(entry.getShort("lvl"), Server.getInstance().forcedSafetyEnchant);
                    return e;
                }
            }
        }

        return null;
    }

    private static CompoundTag singleEnchantmentEntry(ListTag<CompoundTag> enchantments) {
        if (enchantments.getClass() == ListTag.class) {
            List<CompoundTag> entries = enchantments.getAllUnsafe();
            if (entries.getClass() == ArrayList.class && entries.size() == 1) {
                // The sole reference is the whole snapshot, even if a custom tag mutates the list during lookup.
                try {
                    return entries.get(0);
                } catch (IndexOutOfBoundsException ignored) {
                    // A retained list may have been cleared. Re-read through the normal snapshot path.
                }
            }
        }
        return null;
    }

    private static Enchantment findEnchantment(CompoundTag entry, short id) {
        if (entry.getShort("id") != id) {
            return null;
        }
        Enchantment enchantment = Enchantment.getEnchantment(entry.getShort("id"));
        if (enchantment != null) {
            enchantment.setLevel(entry.getShort("lvl"), Server.getInstance().forcedSafetyEnchant);
        }
        return enchantment;
    }

    public void addEnchantment(Enchantment... enchantments) {
        CompoundTag tag;
        if (!this.hasCompoundTag()) {
            tag = new CompoundTag();
        } else {
            tag = this.getNamedTag();
        }

        ListTag<CompoundTag> ench;
        if (!tag.contains("ench")) {
            ench = new ListTag<>("ench");
            tag.putList(ench);
        } else {
            ench = tag.getList("ench", CompoundTag.class);
        }

        for (Enchantment enchantment : enchantments) {
            boolean found = false;

            for (int k = 0; k < ench.size(); k++) {
                CompoundTag entry = ench.get(k);
                if (entry.getShort("id") == enchantment.getId()) {
                    ench.add(k, new CompoundTag()
                            .putShort("id", enchantment.getId())
                            .putShort("lvl", enchantment.getLevel())
                    );
                    found = true;
                    break;
                }
            }

            if (!found) {
                ench.add(new CompoundTag()
                        .putShort("id", enchantment.getId())
                        .putShort("lvl", enchantment.getLevel())
                );
            }
        }

        this.setNamedTag(tag);
    }

    public Enchantment[] getEnchantments() {
        if (!this.hasEnchantments()) {
            return Enchantment.EMPTY_ARRAY;
        }

        List<Enchantment> enchantments = new ArrayList<>();

        ListTag<CompoundTag> ench = this.getNamedTag().getList("ench", CompoundTag.class);
        for (CompoundTag entry : ench.getAll()) {
            Enchantment e = Enchantment.getEnchantment(entry.getShort("id"));
            if (e != null) {
                e.setLevel(entry.getShort("lvl"), Server.getInstance().forcedSafetyEnchant);
                enchantments.add(e);
            }
        }

        return enchantments.toArray(Enchantment.EMPTY_ARRAY);
    }

    public boolean hasEnchantment(int id) {
        Enchantment e = this.getEnchantment(id);
        return e != null && e.getLevel() > 0;
    }

    public boolean hasEnchantment(short id) {
        return this.getEnchantment(id) != null;
    }

    public boolean hasCustomName() {
        if (!this.hasCompoundTag()) {
            return false;
        }

        CompoundTag tag = this.getNamedTag();
        if (tag.contains("display")) {
            Tag tag1 = tag.get("display");
            return tag1 instanceof CompoundTag && ((CompoundTag) tag1).get("Name") instanceof StringTag;
        }

        return false;
    }

    public String getCustomName() {
        if (!this.hasCompoundTag()) {
            return "";
        }

        CompoundTag tag = this.getNamedTag();
        if (tag.contains("display")) {
            Tag tag1 = tag.get("display");
            if (tag1 instanceof CompoundTag && ((CompoundTag) tag1).get("Name") instanceof StringTag) {
                return ((CompoundTag) tag1).getString("Name");
            }
        }

        return "";
    }

    public Item setCustomName(String name) {
        if (name == null || name.isEmpty()) {
            this.clearCustomName();
            return this;
        }

        if (name.length() > 100) {
            name = name.substring(0, 100);
        }

        CompoundTag tag;
        if (!this.hasCompoundTag()) {
            tag = new CompoundTag();
        } else {
            tag = this.getNamedTag();
        }
        if (tag.get("display") instanceof CompoundTag) {
            tag.getCompound("display").putString("Name", name);
        } else {
            tag.putCompound("display", new CompoundTag("display")
                    .putString("Name", name)
            );
        }
        this.setNamedTag(tag);
        return this;
    }

    public Item clearCustomName() {
        if (!this.hasCompoundTag()) {
            return this;
        }

        CompoundTag tag = this.getNamedTag();

        if (tag.get("display") instanceof CompoundTag) {
            tag.getCompound("display").remove("Name");
            if (tag.getCompound("display").isEmpty()) {
                tag.remove("display");
            }

            this.setNamedTag(tag);
        }

        return this;
    }

    public String[] getLore() {
        Tag tag = this.getNamedTagEntry("display");
        ArrayList<String> lines = new ArrayList<>();

        if (tag instanceof CompoundTag) {
            CompoundTag nbt = (CompoundTag) tag;
            ListTag<StringTag> lore = nbt.getList("Lore", StringTag.class);

            if (lore.size() > 0) {
                for (StringTag stringTag : lore.getAll()) {
                    lines.add(stringTag.data);
                }
            }
        }

        return lines.toArray(new String[0]);
    }

    public Item setLore(String... lines) {
        CompoundTag tag;
        if (!this.hasCompoundTag()) {
            tag = new CompoundTag();
        } else {
            tag = this.getNamedTag();
        }
        ListTag<StringTag> lore = new ListTag<>("Lore");

        for (String line : lines) {
            lore.add(new StringTag("", line));
        }

        if (!tag.contains("display")) {
            tag.putCompound("display", new CompoundTag("display").putList(lore));
        } else {
            tag.getCompound("display").putList(lore);
        }

        this.setNamedTag(tag);
        return this;
    }

    public Tag getNamedTagEntry(String name) {
        CompoundTag tag = this.getNamedTag();
        if (tag != null) {
            return tag.get(name);
        }

        return null;
    }

    public CompoundTag getNamedTag() {
        if (!this.hasCompoundTag()) {
            return null;
        }

        if (this.cachedNBT == null) {
            this.cachedNBT = parseCompoundTag(this.tags);
        }

        this.cachedNBT.setName("");

        return this.cachedNBT;
    }

    public CompoundTag getOrCreateNamedTag() {
        if (!this.hasCompoundTag()) {
            return new CompoundTag();
        }
        return this.getNamedTag();
    }

    public Item setNamedTag(CompoundTag tag) {
        if (tag.isEmpty()) {
            return this.clearNamedTag();
        }
        tag.setName(null);

        this.cachedNBT = tag;
        this.tags = writeCompoundTag(tag);

        return this;
    }

    public Item clearNamedTag() {
        return this.setCompoundTag(new byte[0]);
    }

    public static CompoundTag parseCompoundTag(byte[] tag) {
        try {
            return NBTIO.read(tag, ByteOrder.LITTLE_ENDIAN);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    public byte[] writeCompoundTag(CompoundTag tag) {
        try {
            tag.setName("");
            return NBTIO.write(tag, ByteOrder.LITTLE_ENDIAN);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    public int getCount() {
        return count;
    }

    public void setCount(int count) {
        this.count = count;
    }

    public boolean isNull() {
        return this.count <= 0 || this.id == AIR;
    }

    final public String getName() {
        return this.hasCustomName() ? this.getCustomName() : this.name;
    }

    @NotNull
    final public String getDisplayName() {
        return this.hasCustomName() ? this.getCustomName() : this.name == null ? StringItem.createItemName(getNamespaceId()) : name;
    }

    final public boolean canBePlaced() {
        return ((this.block != null) && this.block.canBePlaced());
    }

    @NotNull
    public Block getBlock() {
        if (this.block != null) {
            return this.block.clone();
        } else {
            return Block.get(BlockID.AIR);
        }
    }

    public Block getBlockUnsafe() {
        return this.block;
    }

    public int getBlockId() {
        return block == null ? 0 : block.getId();
    }

    public int getId() {
        return id;
    }

    public int getDamage() {
        return meta == 0xffff ? 0 : meta;
    }

    public void setDamage(Integer meta) {
        if (meta != null) {
            this.meta = meta & 0xffff;
        } else {
            this.hasMeta = false;
        }
    }

    public int getMaxStackSize() {
        return 64;
    }

    final public Short getFuelTime() {
        if (this instanceof StringItem stringItem) {
            return Fuel.getDuration(stringItem.getNamespaceId());
        }
        if (!Fuel.duration.containsKey(id)) {
            return null;
        }
        if (this.id != BUCKET || this.meta == ItemBucket.LAVA_BUCKET) {
            return Fuel.duration.get(this.id);
        }
        return null;
    }

    public boolean useOn(Entity entity) {
        return false;
    }

    public boolean useOn(Block block) {
        return false;
    }

    public boolean isTool() {
        return false;
    }

    public int getMaxDurability() {
        return -1;
    }

    public int getTier() {
        return 0;
    }

    public boolean isPickaxe() {
        return false;
    }

    public boolean isAxe() {
        return false;
    }

    public boolean isSword() {
        return false;
    }

    public boolean isShovel() {
        return false;
    }

    public boolean isHoe() {
        return false;
    }

    public boolean isShears() {
        return false;
    }

    public boolean isArmor() {
        return false;
    }

    public boolean isShield() {
        return false;
    }

    public boolean canBePutInOffhandSlot() {
        return this.isShield()
                || this.id == ARROW
                || this.id == TOTEM
                || this.id == MAP
                || this.id == EMPTY_MAP
                || this.id == FIREWORKS
                || this.id == NAUTILUS_SHELL
                || this.id == SPARKLER;
    }

    public boolean isHelmet() {
        return false;
    }

    public boolean canBePutInHelmetSlot() {
        return false;
    }

    public boolean isChestplate() {
        return false;
    }

    public boolean isLeggings() {
        return false;
    }

    public boolean isBoots() {
        return false;
    }

    public boolean isMace() {
        return false;
    }

    public boolean isSpear() {
        return false;
    }

    public boolean isHorseArmor() {
        return false;
    }

    public int getEnchantAbility() {
        return 0;
    }

    public int getAttackDamage(Entity entity) {
        return getAttackDamage();
    }

    public int getAttackDamage() {
        return 1;
    }

    public int getArmorPoints() {
        return 0;
    }

    public int getToughness() {
        return 0;
    }

    public double getKnockBackResistance() {
        return 0;
    }

    public boolean isUnbreakable() {
        if (!(this instanceof ItemDurable)) {
            return false;
        }

        Tag tag = this.getNamedTagEntry("Unbreakable");
        return tag instanceof ByteTag byteTag && byteTag.data > 0;
    }

    public Item setUnbreakable(boolean value) {
        if (!(this instanceof ItemDurable)) {
            return this;
        }

        CompoundTag tag = this.getOrCreateNamedTag();
        this.setNamedTag(tag.putByte("Unbreakable", value ? 1 : 0));
        return this;
    }

    public Item setUnbreakable() {
        return this.setUnbreakable(true);
    }

    public boolean canBreakShield() {
        return false;
    }

    public boolean onUse(Player player, int ticksUsed) {
        return false;
    }

    public boolean onRelease(Player player, int ticksUsed) {
        return false;
    }

    @Override
    final public String toString() {
        return "Item " + this.name + " (" + (this instanceof StringItem ? this.getNamespaceId() : this.id) + ':' + (!this.hasMeta ? "?" : this.meta) + ")x" + this.count + (this.hasCompoundTag() ? " tags:0x" + Binary.bytesToHexString(this.getCompoundTag()) : "");
    }

    public boolean onActivate(Level level, Player player, Block block, Block target, BlockFace face, double fx, double fy, double fz) {
        return false;
    }

    /**
     * Called when a player uses the item on air, for example throwing a projectile.
     * Returns whether the item was changed, for example count decrease or durability change.
     *
     * @param player player
     * @param directionVector direction
     * @return item changed
     */
    public boolean onClickAir(Player player, Vector3 directionVector) {
        return false;
    }

    public boolean canRelease() {
        return false;
    }

    /**
     * Returns the duration in ticks required to use/consume this item.
     * Used for server-side auto-completion of consumable items.
     * Override in subclasses for consumable items (food, potions, etc.).
     *
     * @return use duration in ticks, 0 means no auto-completion
     */
    public int getUseDuration() {
        return 0;
    }

    /**
     * Returns a new item instance with count decreased by amount or air if new count is less or equal to 0
     */
    public final Item decrement(int amount) {
        return increment(-amount);
    }

    /**
     * Returns a new item instance with count increased by amount or air if new count is less or equal to 0
     */
    public final Item increment(int amount) {
        if (count + amount <= 0) {
            return get(0);
        }
        Item cloned = clone();
        cloned.count += amount;
        return cloned;
    }

    @Override
    public final boolean equals(Object item) {
        return item instanceof Item && this.equals((Item) item, true);
    }

    public final boolean equals(Item item, boolean checkDamage) {
        return equals(item, checkDamage, true);
    }

    public final boolean equals(Item item, boolean checkDamage, boolean checkCompound) {
        if (this.id == STRING_IDENTIFIED_ITEM && item.id == STRING_IDENTIFIED_ITEM) {
            if (!this.getNamespaceId(ProtocolInfo.CURRENT_PROTOCOL).equals(item.getNamespaceId(ProtocolInfo.CURRENT_PROTOCOL))) {
                return false;
            }
        } else if (this.id != item.id) {
            return false;
        }
        if (!checkDamage || this.meta == item.meta) {
            if (checkCompound) {
                if (Arrays.equals(this.getCompoundTag(), item.getCompoundTag())) {
                    return true;
                } else if (this.hasCompoundTag() && item.hasCompoundTag()) {
                    return this.getNamedTag().equals(item.getNamedTag());
                }
            } else {
                return true;
            }
        }

        return false;
    }

    /**
     * Returns whether the specified item stack has the same ID, damage, NBT and count as this item stack.
     *
     * @param other item
     * @return equal
     */
    public final boolean equalsExact(Item other) {
        return this.equals(other, true, true) && this.count == other.count;
    }

    public final boolean equalsFast(Item other) {
        if (this.id == STRING_IDENTIFIED_ITEM && other.id == STRING_IDENTIFIED_ITEM) {
            if (!this.getNamespaceId().equals(other.getNamespaceId())) {
                return false;
            }
        }
        return other != null && other.id == this.id && other.meta == this.meta;
    }

    public final boolean deepEquals(Item item) {
        return equals(item, true);
    }

    public final boolean deepEquals(Item item, boolean checkDamage) {
        return equals(item, checkDamage, true);
    }

    public final boolean deepEquals(Item item, boolean checkDamage, boolean checkCompound) {
        return equals(item, checkDamage, checkCompound);
    }

    public int getRepairCost() {
        if (this.hasCompoundTag()) {
            CompoundTag tag = this.getNamedTag();
            if (tag.contains("RepairCost")) {
                Tag repairCost = tag.get("RepairCost");
                if (repairCost instanceof IntTag) {
                    return ((IntTag) repairCost).data;
                }
            }
        }
        return 0;
    }

    public Item setRepairCost(int cost) {
        if (cost <= 0 && this.hasCompoundTag()) {
            return this.setNamedTag(this.getNamedTag().remove("RepairCost"));
        }

        CompoundTag tag;
        if (!this.hasCompoundTag()) {
            tag = new CompoundTag();
        } else {
            tag = this.getNamedTag();
        }
        return this.setNamedTag(tag.putInt("RepairCost", cost));
    }

    @Override
    public Item clone() {
        try {
            Item item = (Item) super.clone();
            item.tags = this.tags.clone();
            item.cachedNBT = null;
            return item;
        } catch (CloneNotSupportedException e) {
            return null;
        }
    }

    /**
     * Returns the stack network id assigned to this item instance. Stack network
     * ids are allocated by Item's internal counter and used by the Server
     * Authoritative Inventory (ItemStackRequest) flow to identify a specific
     * stack across client-server round trips. Returns 0 when the stack is not
     * being tracked (for example, items produced by legacy
     * {@code InventoryTransactionPacket} paths).
     *
     * @return the stack network id, or 0 when unassigned
     */
    public int getStackNetId() {
        return this.stackNetId;
    }

    /**
     * Sets the stack network id for this item instance. Used by the
     * ItemStackRequest handler to echo the client-supplied id back in the
     * response, or by callers that want to reuse an existing id after cloning.
     * Pass 0 to mark the stack as untracked.
     *
     * @param stackNetId the stack network id to assign (0 to clear)
     * @return this item for chaining
     */
    public Item setStackNetId(int stackNetId) {
        this.stackNetId = stackNetId;
        return this;
    }

    /**
     * Indicates whether this item instance carries a valid stack network id.
     * Allocated ids are always positive; 0 means untracked.
     *
     * @return {@code true} when {@link #stackNetId} is greater than 0
     */
    public boolean isUsingStackNetId() {
        return this.stackNetId > 0;
    }

    /**
     * Allocates a fresh positive stack network id from ItemStackNetManager
     * and assigns it to this item. Call this whenever a new, distinct stack is
     * produced server-side (for example, the output of a crafting / enchanting
     * / grindstone operation) so the client can reference it in subsequent
     * {@code ItemStackRequest} actions.
     *
     * @return this item for chaining
     */
    public Item autoAssignStackNetworkId() {
        this.stackNetId = ItemStackNetManager.allocate();
        return this;
    }

    /**
     * @Deprecated Use {@link #getNetworkId} or {@link #getNamespaceId()} instead
     */
    @Deprecated
    public final RuntimeEntry getRuntimeEntry() {
        Server.mvw("Item#getRuntimeEntry()");
        return this.getRuntimeEntry(ProtocolInfo.CURRENT_PROTOCOL);
    }

    /**
     * @Deprecated Use {@link #getNetworkId} or {@link #getNamespaceId()} instead
     */
    @Deprecated
    public final RuntimeEntry getRuntimeEntry(int protocolId) {
        return RuntimeItems.getMapping(protocolId).toRuntime(this.getId(), this.getDamage());
    }

    @Deprecated
    public final int getNetworkId() {
        Server.mvw("Item#getNetworkId()");
        return this.getNetworkId(GameVersion.getLastVersion());
    }

    @Deprecated
    public final int getNetworkId(int protocolId) {
        return this.getNetworkId(GameVersion.byProtocol(protocolId, Server.getInstance().onlyNetEaseMode));
    }

    public final int getNetworkId(GameVersion version) {
        if (version.getProtocol() < ProtocolInfo.v1_16_100) {
            return getId();
        }
        return RuntimeItems.getMapping(version).getNetworkId(this);
    }

    public String getNamespaceId() {
        return this.getNamespaceId(GameVersion.getLastVersion());
    }

    @Deprecated
    public String getNamespaceId(int protocolId) {
        return this.getNamespaceId(GameVersion.byProtocol(protocolId, Server.getInstance().onlyNetEaseMode));
    }

    public String getNamespaceId(GameVersion gameVersion) {
        if (this.getId() == 0) {
            return "minecraft:air";
        }
        return RuntimeItems.getMapping(gameVersion)
                .getNamespacedIdByNetworkId(this.getNetworkId(gameVersion));
    }

    /**
     * 返回物品是否支持指定版本
     * <p>
     * Returns whether the item supports the specified version
     *
     * @param protocolId 协议版本 protocol version
     * @return 是否支持 whether supported
     */
    @Deprecated
    public boolean isSupportedOn(int protocolId) {
        return this.isSupportedOn(GameVersion.byProtocol(protocolId, Server.getInstance().onlyNetEaseMode));
    }

    /**
     * 返回物品是否支持指定版本
     * <p>
     * Returns whether the item supports the specified version
     *
     * @param version 协议版本 protocol version
     * @return 是否支持 whether supported
     */
    public boolean isSupportedOn(GameVersion version) {
        if (version.getProtocol() < ProtocolInfo.v1_2_13 && this.getId() < 0) {
            return false;
        }
        if (version.getProtocol() < ProtocolInfo.v1_2_0 && !isLegacy113ItemId(this.getId())) {
            return false;
        }
        return this.isSupportedOnMapping(version);
    }

    /**
     * 1.1.5 物品表的基础范围；带具体物品类的版本限制由对应类覆盖。
     * 这里只排除没有物品类可挂载的 1.1.5 空洞 id（包括 Education/中国版物品与未使用编号）。
     * <p>
     * Base ID range for the 1.1.5 item table; version gates for typed items live in their
     * own classes. Only class-less holes in the 1.1.5 table are excluded here.
     */
    private static boolean isLegacy113ItemId(int id) {
        if (id == AIR) {
            return true;
        }
        if (id <= 0 || id == STRING_IDENTIFIED_ITEM) {
            return false;
        }
        if (id == 466) {
            return true;
        }
        if (id > 463) {
            return false;
        }
        if (id == 435 || id == 436 || id == 439 || id == 440 || id == 442) {
            return false;
        }
        if (id >= 447 && id <= 453) {
            return id == 450 || id == 452;
        }
        return true;
    }

    private boolean isSupportedOnMapping(GameVersion protocolId) {
        int itemId = this.getId();
        if (itemId == AIR) {
            return true;
        }
        return RuntimeItems.getMapping(protocolId).isRegistered(itemId, this.getDamage());
    }

    public boolean isKeepOnDeath() {
        return getNamedTagEntry("minecraft:keep_on_death") instanceof ByteTag keep && keep.data != 0;
    }

    /**
     * 设置物品锁定在玩家的物品栏的模式
     * @param mode lock mode
     */
    public void setItemLockMode(ItemLockMode mode) {
        CompoundTag tag = getOrCreateNamedTag();
        if (mode == ItemLockMode.NONE) {
            tag.remove("minecraft:item_lock");
        } else {
            tag.putByte("minecraft:item_lock", mode.ordinal());
        }
        this.setCompoundTag(tag);
    }

    /**
     * 获取物品锁定在玩家的物品栏的模式
     * <p>
     * Get items locked mode in the player's item inventory
     *
     * @return lock mode
     */
    public ItemLockMode getItemLockMode() {
        CompoundTag tag = getOrCreateNamedTag();
        if (tag.contains("minecraft:item_lock")) {
            return ItemLockMode.values()[tag.getByte("minecraft:item_lock")];
        }
        return ItemLockMode.NONE;
    }

    public enum ItemLockMode {
        NONE,//only used in server
        LOCK_IN_SLOT,
        LOCK_IN_INVENTORY
    }

    public static class CreativeItems {

        private final List<CreativeItemGroup> groups = new ArrayList<>();
        private final Map<Item, CreativeItemGroup> contents = new LinkedHashMap<>();

        public void clear() {
            groups.clear();
            contents.clear();
        }

        public void add(Item item) {
            add(item, CreativeItemCategory.ITEMS, ""); // TODO: vanilla items back to correct categories & groups
        }

        public void add(Item item, CreativeItemGroup group) {
//            if (group == null) {
//                throw new IllegalArgumentException("group == null");
//            }

            contents.put(item, group);
        }

        public void add(Item item, CreativeItemCategory category, String group) {
            CreativeItemGroup creativeGroup = null;

            for (CreativeItemGroup existing : groups) {
                if (existing.category == category && existing.name.equals(group)) {
                    creativeGroup = existing;
                    break;
                }
            }

            if (creativeGroup == null) {
                creativeGroup = new CreativeItemGroup(groups.size(), category, group, item);
                groups.add(creativeGroup);
            }

            contents.put(item, creativeGroup);
        }

        public void addGroup(CreativeItemGroup creativeGroup) {
            groups.add(creativeGroup);
        }

        public Collection<Item> getItems() {
            return contents.keySet();
        }

        public List<CreativeItemGroup> getGroups() {
            return groups;
        }

        /**
         * Get creative groups referenced by items supported on the specified protocol version.
         */
        public List<CreativeItemGroup> getGroups(GameVersion protocol) {
            if (protocol == GameVersion.getLastVersion()) {
                return groups;
            }
            Set<CreativeItemGroup> referencedGroups = new HashSet<>();
            for (CreativeItemGroup group : getContents(protocol).values()) {
                if (group != null) {
                    referencedGroups.add(group);
                }
            }
            ArrayList<CreativeItemGroup> versionGroups = new ArrayList<>(referencedGroups.size());
            for (CreativeItemGroup group : groups) {
                if (referencedGroups.contains(group)) {
                    versionGroups.add(group);
                }
            }
            return versionGroups;
        }

        public Map<Item, CreativeItemGroup> getContents() {
            return contents;
        }

        public List<CreativeItemData> getCreativeItemDatas() {
            int creativeNetId = 1; // 0 is not indexed by client
            ObjectArrayList<CreativeItemData> list = new ObjectArrayList<>(this.getContents().size());
            for (Map.Entry<Item, CreativeItemGroup> entry : this.getContents().entrySet()) {
                list.add(new CreativeItemData(entry.getKey(), creativeNetId++, entry.getValue() != null ? entry.getValue().getGroupId() : 0));
            }
            return list;
        }

        /**
         * Get creative items supported by the specified protocol version
         */
        public Collection<Item> getItems(GameVersion protocol) {
            if (protocol == GameVersion.getLastVersion()) {
                return contents.keySet();
            }
            ArrayList<Item> list = new ArrayList<>();
            for (Item item : contents.keySet()) {
                if (item.isSupportedOn(protocol)) {
                    list.add(item);
                }
            }
            return list;
        }

        /**
         * Get item-to-group mapping supported by the specified protocol version
         */
        public Map<Item, CreativeItemGroup> getContents(GameVersion protocol) {
            if (protocol == GameVersion.getLastVersion()) {
                return contents;
            }
            Map<Item, CreativeItemGroup> map = new LinkedHashMap<>();
            for (Map.Entry<Item, CreativeItemGroup> entry : contents.entrySet()) {
                if (entry.getKey().isSupportedOn(protocol)) {
                    map.put(entry.getKey(), entry.getValue());
                }
            }
            return map;
        }
    }

    /**
     * 待添加的创造物品记录
     * Pending creative item record
     */
    public record PendingCreativeItem(Item item, CreativeItemCategory category, String group) {}
}
