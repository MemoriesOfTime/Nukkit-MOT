package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.blockentity.BlockEntityHopper;
import cn.nukkit.event.block.ComposterEmptyEvent;
import cn.nukkit.event.block.ComposterFillEvent;
import cn.nukkit.inventory.HopperInventory;
import cn.nukkit.inventory.Inventory;
import cn.nukkit.item.*;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.level.Sound;
import cn.nukkit.level.particle.BoneMealParticle;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.utils.DyeColor;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

public class BlockComposter extends BlockSolidMeta implements ItemID {

    private static final Int2IntOpenHashMap ITEMS = new Int2IntOpenHashMap();

    static {
        registerItems(30, BEETROOT_SEEDS, DRIED_KELP, GLOW_BERRIES, KELP, MELON_SEEDS, PUMPKIN_SEEDS, SWEET_BERRIES, WHEAT_SEEDS);
        registerItems(50, MELON_SLICE, NETHER_SPROUTS, SUGAR_CANE);
        registerItems(65, APPLE, BEETROOT, CARROT, COCOA, POTATO, NETHER_WART, WHEAT);
        registerItems(85, BAKED_POTATOES, BREAD, COOKIE);
        registerItems(100, CAKE, PUMPKIN_PIE);
        registerBlocks(30, GRASS, LEAVES, LEAVES2, SAPLINGS, SEAGRASS, SMALL_DRIPLEAF, MANGROVE_PROPAGULE, MANGROVE_ROOTS);
        registerBlocks(50, CACTUS, DRIED_KELP_BLOCK, AZALEA_LEAVES_FLOWERED, GLOW_LICHEN, TWISTING_VINES, VINES, WEEPING_VINES);
        registerBlocks(65, AZALEA, BIG_DRIPLEAF, DOUBLE_PLANT, DANDELION, RED_FLOWER, WITHER_ROSE, CRIMSON_FUNGUS, WARPED_FUNGUS, LILY_PAD, MELON_BLOCK, MOSS_BLOCK, BROWN_MUSHROOM, RED_MUSHROOM, PUMPKIN, CARVED_PUMPKIN, CRIMSON_ROOTS, WARPED_ROOTS, SEA_PICKLE, SHROOMLIGHT);
        registerBlocks(85, FLOWERING_AZALEA, HAY_BALE, BROWN_MUSHROOM_BLOCK, RED_MUSHROOM_BLOCK, BLOCK_NETHER_WART_BLOCK, PITCHER_PLANT, TORCHFLOWER, WARPED_WART_BLOCK);
        // 菌柄与蘑菇方块共用 id，全菌柄态(15)单独按 65% 登记；否则会落到上面的 85% 兜底。
        // The stem shares the huge-mushroom block id; register its all-stem state (15) at 65%,
        // otherwise the 85% fallback above would apply.
        registerBlock(65, BROWN_MUSHROOM_BLOCK, 15);
        registerBlock(50, TALL_GRASS, 0);
        registerBlock(50, TALL_GRASS, 1);
        registerBlock(65, TALL_GRASS, 2);
        registerBlock(65, TALL_GRASS, 3);
    }

    public BlockComposter() {
        this(0);
    }

    public BlockComposter(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return COMPOSTER;
    }

    public double getInteriorFloorHeight() {
        return Math.max(2, 2 * Math.min(getDamage(), 7) + 1) / 16d;
    }

    private AxisAlignedBB[] collisionBoxes() {
        double floor = getInteriorFloorHeight();
        return new AxisAlignedBB[]{
                new SimpleAxisAlignedBB(x, y, z, x + 1, y + floor, z + 1),
                new SimpleAxisAlignedBB(x, y, z, x + 0.125, y + 1, z + 1),
                new SimpleAxisAlignedBB(x + 0.875, y, z, x + 1, y + 1, z + 1),
                new SimpleAxisAlignedBB(x, y, z, x + 1, y + 1, z + 0.125),
                new SimpleAxisAlignedBB(x, y, z + 0.875, x + 1, y + 1, z + 1)
        };
    }

    @Override
    public boolean collidesWithBB(AxisAlignedBB bb) {
        return CrossCollisionShape.collides(collisionBoxes(), bb);
    }

    @Override
    public boolean collidesWithBB(AxisAlignedBB bb, boolean collisionBB) {
        return collisionBB ? collidesWithBB(bb) : super.collidesWithBB(bb, false);
    }

    @Override
    public void addCollisionBoxesToList(AxisAlignedBB bb, List<AxisAlignedBB> collidingBoxes) {
        CrossCollisionShape.addColliding(collisionBoxes(), bb, collidingBoxes);
    }

    @Override
    public String getName() {
        return "Composter";
    }

    @Override
    public double getHardness() {
        return 0.6;
    }

    @Override
    public double getResistance() {
        return 0.6;
    }

    @Override
    public int getToolType() {
        return ItemTool.TYPE_AXE;
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public WaterloggingType getWaterloggingType() {
        return WaterloggingType.WHEN_PLACED_IN_WATER;
    }

    @Override
    public Item toItem() {
        return new ItemBlock(this, 0);
    }

    @Override
    public boolean hasComparatorInputOverride() {
        return true;
    }

    @Override
    public int getComparatorInputOverride() {
        return this.getDamage();
    }

    public boolean incrementLevel() {
        return getDamage() < 8 && changeLevel(getDamage() + 1) && isFull();
    }

    @Override
    public int onUpdate(int type) {
        if (getDamage() != 7) {
            return 0;
        }
        if (type == Level.BLOCK_UPDATE_NORMAL) {
            scheduleMaturation();
            return type;
        }
        if (type == Level.BLOCK_UPDATE_SCHEDULED && incrementLevel()) {
            level.addSound(add(0.5, 0.5, 0.5), Sound.BLOCK_COMPOSTER_READY);
            return type;
        }
        return 0;
    }

    void scheduleMaturation() {
        // 旧存档里的第七层可能没有计划刻，Level 会保留已安排的到期时间。
        // Older worlds may lack a tick at level seven. Level keeps the original deadline if one exists.
        if (getDamage() == 7) {
            level.scheduleUpdate(this, 20);
        }
    }

    public boolean isFull() {
        return this.getDamage() == 8;
    }

    public boolean isEmpty() {
        return this.getDamage() == 0;
    }

    @Override
    public boolean onActivate(@Nonnull Item item, Player player) {
        if (isFull()) {
            empty(item, player);
            return true;
        }
        int chance = getChance(item);
        if (item.isNull() || chance <= 0) {
            return false;
        }
        if (getDamage() == 7) {
            scheduleMaturation();
            return true;
        }
        return addItem(item, player, chance);
    }

    private ComposterFillEvent prepareFill(Item item, Player player, int chance) {
        boolean success = isEmpty() || ThreadLocalRandom.current().nextInt(100) < chance;
        ComposterFillEvent event = new ComposterFillEvent(clone(), player, item, chance, success);
        level.getServer().getPluginManager().callEvent(event);
        return event;
    }

    public boolean addItem(@NotNull Item item, Player player, int chance) {
        if (getDamage() >= 7 || chance <= 0 || item.isNull()) {
            return false;
        }
        int previous = getDamage();
        var inventory = player == null ? null : player.getInventory();
        long revision = inventory == null ? 0 : inventory.getHeldItemRevision();
        ComposterFillEvent event = prepareFill(item.clone(), player, chance);
        if (event.isCancelled() || previous != getDamage() || !isCurrent()) {
            return false;
        }
        if (inventory != null && (inventory != player.getInventory() || revision != inventory.getHeldItemRevision())) {
            return false;
        }
        boolean success = event.isSuccess();
        if (success && !changeLevel(previous + 1)) {
            return false;
        }
        if (player != null && (player.isSurvival() || player.isAdventure())) {
            item.setCount(item.getCount() - 1);
        }
        playFillSound(success);
        return true;
    }

    @ApiStatus.Internal
    public boolean fillFromHopper(BlockEntityHopper hopper) {
        if (getDamage() >= 7) {
            scheduleMaturation();
            return false;
        }
        HopperInventory inventory = hopper.getInventory();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            Item stack = inventory.getItem(slot);
            int chance = getChance(stack);
            if (stack.isNull() || chance <= 0) {
                continue;
            }
            Item one = stack.clone();
            one.setCount(1);
            ComposterFillEvent event = prepareFill(one, null, chance);
            if (event.isCancelled()) {
                hopper.requestTransferRetry();
                continue;
            }
            boolean success = event.isSuccess();
            HopperSlot change = new HopperSlot(inventory, slot, stack.decrement(1));
            if (!canTransfer(hopper, inventory) || !stack.equalsExact(inventory.getItemFast(slot))
                    || !change.transfer(hopper, this, getDamage() + (success ? 1 : 0))) {
                hopper.requestTransferRetry();
                return false;
            }
            playFillSound(success);
            return true;
        }
        return false;
    }

    private void playFillSound(boolean success) {
        if (success) {
            level.addParticle(new BoneMealParticle(this));
        }
        level.addSound(add(0.5, 0.5, 0.5), success ? Sound.BLOCK_COMPOSTER_FILL_SUCCESS : Sound.BLOCK_COMPOSTER_FILL);
    }

    public Item empty() {
        return empty(null, null);
    }

    public Item empty(Player player) {
        return this.empty(null, player);
    }

    ComposterEmptyEvent prepareEmpty(Item item, Player player) {
        ComposterEmptyEvent event = new ComposterEmptyEvent(clone(), player, item, new ItemDye(DyeColor.WHITE), 0);
        this.level.getServer().getPluginManager().callEvent(event);
        return event;
    }

    public Item empty(Item item, Player player) {
        if (!isFull()) {
            return null;
        }
        ComposterEmptyEvent event = prepareEmpty(item, player);
        int next = event.getNewLevel();
        if (event.isCancelled() || !isFull() || !isCurrent() || next == 8 || !changeLevel(next)) {
            return null;
        }
        if (item != null) {
            level.dropItem(add(0.5, 1.01, 0.5), event.getDrop());
        }
        level.addSound(add(0.5, 0.5, 0.5), Sound.BLOCK_COMPOSTER_EMPTY);
        return event.getDrop();
    }

    boolean canTransfer(BlockHopper.IHopper hopper, Inventory inventory) {
        if (inventory.getHolder() != hopper || hopper.getInventory() != inventory || BlockHopper.isUnavailable(inventory)) {
            return false;
        }
        Position pos = hopper.getPosition();
        if (level == null || layer != 0 || pos.level != level || pos.getFloorX() != x || pos.getFloorZ() != z
                || pos.getFloorY() != y + (isFull() ? -1 : 1)) {
            return false;
        }
        if (hopper instanceof BlockEntityHopper tile && level.getChunkIfLoaded(getChunkX(), getChunkZ()) != tile.chunk) {
            return false;
        }
        return (isFull() || (level.getBlockDataAt(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ()) & 7) == 0)
                && isCurrent();
    }

    private boolean isCurrent() {
        return level.getBlock(this, false).getFullId() == getFullId();
    }

    record HopperSlot(Inventory inventory, int index, Item item) {
        boolean transfer(BlockHopper.IHopper actor, BlockComposter composter, int next) {
            // setItem 会把超量部分转移到其他槽位，无法只回滚本槽。
            if (!item.isNull() && item.getCount() > Math.min(item.getMaxStackSize(), inventory.getMaxStackSize())) {
                return false;
            }
            Item before = inventory.getItem(index);
            boolean written = false;
            boolean valid = false;
            try {
                written = inventory instanceof HopperInventory hopper
                        ? hopper.stageComposterItem(index, item.clone())
                        : inventory.setItem(index, item.clone(), false);
                valid = written && matchesItem() && composter.canTransfer(actor, inventory);
                return valid && (next == composter.getDamage() || composter.changeLevel(next));
            } finally {
                if (valid && composter.getDamage() == next) {
                    inventory.onSlotChange(index, before, true);
                } else if (written || matchesItem()) {
                    restore(before);
                }
            }
        }

        private void restore(Item before) {
            // 尚未通知观察者，setItemForce 也会触发比较器。
            if (inventory instanceof HopperInventory hopper) {
                if (before.isNull()) {
                    hopper.slots.remove(index);
                } else {
                    hopper.slots.put(index, before);
                }
            } else {
                inventory.setItemForce(index, before);
            }
        }

        private boolean matchesItem() {
            Item actual = inventory.getItemFast(index);
            return item.isNull() ? actual.isNull() : item.equalsExact(actual);
        }
    }

    private boolean changeLevel(int next) {
        BlockComposter changed = new BlockComposter(next);
        boolean accepted = false;
        try {
            accepted = level.setBlock(this, changed, true, true);
            return accepted;
        } finally {
            // Level 只在区块接受写入后才给新方块赋予世界，后续通知抛错也不能退回原料。
            // Level binds a fresh block after the chunk write. A later notification failure must not refund it.
            if (accepted || changed.level == level) {
                levelChanged(next);
            }
        }
    }

    private void levelChanged(int next) {
        boolean wasFull = isFull();
        setDamage(next);
        scheduleMaturation();
        if (isFull() || wasFull) {
            BlockFace face = isFull() ? BlockFace.DOWN : BlockFace.UP;
            if (level.getBlockEntityIfLoaded(getSideVec(face)) instanceof BlockEntityHopper hopper && !hopper.closed) {
                hopper.scheduleUpdate();
            }
        }
    }

    public static void registerItem(int chance, int itemId) {
        registerItem(chance, itemId, 0);
    }

    public static void registerItem(int chance, int itemId, int meta) {
        ITEMS.put(itemId << 6 | meta & 0x3F, chance);
    }

    public static void registerItems(int chance, int... itemIds) {
        for (int itemId : itemIds) {
            registerItem(chance, itemId, 0);
        }
    }

    public static void registerBlocks(int chance, int... blockIds) {
        for (int blockId : blockIds) {
            registerBlock(chance, blockId, 0);
        }
    }

    public static void registerBlock(int chance, int blockId) {
        registerBlock(chance, blockId, 0);
    }

    public static void registerBlock(int chance, int blockId, int meta) {
        if (blockId > 255) {
            blockId = 255 - blockId;
        }
        registerItem(chance, blockId, meta);
    }

    public static void register(int chance, Item item) {
        registerItem(chance, item.getId(), item.getDamage());
    }

    public static int getChance(Item item) {
        int chance = ITEMS.get(item.getId() << 6 | item.getDamage());
        if (chance == 0) {
            chance = ITEMS.get(item.getId() << 6);
        }
        return chance;
    }
}
