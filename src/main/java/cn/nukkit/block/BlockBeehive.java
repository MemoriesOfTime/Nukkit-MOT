package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityBeehive;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemID;
import cn.nukkit.item.ItemTool;
import cn.nukkit.level.Level;
import cn.nukkit.level.Sound;
import cn.nukkit.math.BlockFace;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.utils.Faceable;
import org.jetbrains.annotations.NotNull;

import java.util.List;

public class BlockBeehive extends BlockSolidMeta implements Faceable, BlockEntityHolder<BlockEntityBeehive> {

    public static final int DIRECTION_BIT = 0x3;
    public static final int HONEY_LEVEL_BIT = 0x1c;

    public static final int HONEY_LEVEL_MIN = 0;
    public static final int HONEY_LEVEL_MAX = 5;

    public BlockBeehive() {
        this(0);
    }

    protected BlockBeehive(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return BEEHIVE;
    }

    @Override
    public String getName() {
        return "Beehive";
    }

    @NotNull
    @Override
    public String getBlockEntityType() {
        return BlockEntity.BEEHIVE;
    }

    @NotNull
    @Override
    public Class<? extends BlockEntityBeehive> getBlockEntityClass() {
        return BlockEntityBeehive.class;
    }

    @Override
    public int getToolType() {
        return ItemTool.TYPE_AXE;
    }

    @Override
    public int getBurnChance() {
        return 5;
    }

    @Override
    public int getBurnAbility() {
        return 20;
    }

    @Override
    public double getHardness() {
        return 0.6;
    }

    @Override
    public double getResistance() {
        return 3;
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face, double fx, double fy, double fz, Player player) {
        if (player == null) {
            setBlockFace(BlockFace.SOUTH);
        } else {
            setBlockFace(player.getDirection().getOpposite());
        }

        int honeyLevel = item.hasCustomBlockData() ? item.getCustomBlockData().getByte("HoneyLevel") : 0;
        setHoneyLevel(honeyLevel);
        BlockEntityBeehive beehive = BlockEntityHolder.setBlockAndCreateEntity(this, true, true, item.getCustomBlockData());
        if (beehive == null) {
            return false;
        }
        
        if (beehive.namedTag.getByte("ShouldSpawnBees") > 0) {
            List<BlockFace> validSpawnFaces = beehive.scanValidSpawnFaces(true);
            for (BlockEntityBeehive.Occupant occupant : beehive.getOccupants()) {
                beehive.spawnOccupant(occupant, validSpawnFaces);
            }
    
            beehive.namedTag.putByte("ShouldSpawnBees", 0);
        }
        return true;
    }

    @Override
    public int onUpdate(int type) {
        // /setblock 不经过 place()。延后一刻，避免覆盖物品带回的蜜蜂。
        // /setblock bypasses place(). Defer creation so item placement can restore its own occupants first.
        if (type == Level.BLOCK_UPDATE_NORMAL && getBlockEntity() == null) {
            level.scheduleUpdate(this, 1);
        } else if (type == Level.BLOCK_UPDATE_SCHEDULED) {
            getOrCreateBlockEntity();
        }
        return 0;
    }

    @Override
    public boolean onActivate(@NotNull Item item, Player player) {
        if (!isFull() || item.count <= 0) {
            return false;
        }
        if (item.getId() == ItemID.SHEARS) {
            honeyCollected(player);
            level.addSound(add(0.5, 0.5, 0.5), Sound.BLOCK_BEEHIVE_SHEAR);
            if (player == null || !player.isCreative()) {
                item.useOn(this);
            }
            level.dropItem(this, Item.get(ItemID.HONEYCOMB, 0, 3));
            return true;
        }
        if (item.getId() != ItemID.GLASS_BOTTLE || player == null) {
            return false;
        }

        Item honey = Item.get(ItemID.HONEY_BOTTLE);
        if (player.isCreative()) {
            player.giveItem(honey);
        } else {
            var inventory = player.getInventory();
            long revision = inventory.getHeldItemRevision();
            if (!item.equalsExact(inventory.getItemInHandFast())) {
                return false;
            }
            Item replacement = item.count == 1 ? honey : item.decrement(1);
            if (!inventory.setItemInHandIfUnchanged(replacement, revision)) {
                return false;
            }
            // 手持槽已经更新，修改入参会让交互处理器再次写回旧物品。
            // The hand is committed. Mutating the input would make the caller write the old stack again.
            if (item.count > 1) {
                player.giveItem(honey);
            }
        }
        honeyCollected(player);
        level.addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_BOTTLE_FILL);
        return true;
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    public void honeyCollected(Player player) {
        honeyCollected(player, player != null && !player.isCreative() && level.getServer().getDifficulty() > 0);
    }

    public void honeyCollected(Player player, boolean angerBees) {
        setHoneyLevel(0);
        level.setBlock(this, this, true, true);
        level.updateComparatorOutputLevelSelective(this, false);
        if (angerBees && !isSmoked()) {
            angerBees(player);
        }
    }

    private boolean isSmoked() {
        for (int i = 1; i <= 5; i++) {
            Block block = down(i);
            if (block instanceof BlockCampfire campfire) {
                return !campfire.isExtinguished();
            }
            if (!block.canPassThrough()) {
                return false;
            }
        }
        return false;
    }

    public void angerBees(Player player) {
        BlockEntityBeehive beehive = getBlockEntity();
        if (beehive != null) {
            beehive.angerBees(player);
        }
    }
    
    @Override
    public Item toItem() {
        Item item = Item.get(getItemId(), 0, 1);
        BlockEntityBeehive hive = level == null ? null : getBlockEntity();
        if (!isEmpty() || hive != null && !hive.isEmpty()) {
            CompoundTag data = new CompoundTag();
            if (hive != null) {
                hive.saveNBT();
                data = hive.namedTag.copy();
            }
            item.setCustomBlockData(data.putByte("HoneyLevel", getHoneyLevel()));
        }
        return item;
    }
    
    @Override
    public boolean canSilkTouch() {
        return true;
    }

    @Override
    public boolean canHarvestWithHand() {
        return true;
    }
    
    @Override
    public Item[] getDrops(Item item) {
        return new Item[]{ Item.getBlockItem(getId()) };
    }
    
    @Override
    public BlockFace getBlockFace() {
        return BlockFace.fromHorizontalIndex(this.getDamage(DIRECTION_BIT));
    }

    @Override
    public void setBlockFace(BlockFace face) {
        this.setDamage(DIRECTION_BIT, face.getHorizontalIndex());
    }

    public void setHoneyLevel(int honeyLevel) {
        this.setDamage(HONEY_LEVEL_BIT, Math.max(HONEY_LEVEL_MIN, Math.min(HONEY_LEVEL_MAX, honeyLevel)));
    }

    public int getHoneyLevel() {
        return getDamage(HONEY_LEVEL_BIT);
    }

    public boolean isEmpty() {
        return getHoneyLevel() == HONEY_LEVEL_MIN;
    }

    public boolean isFull() {
        return getHoneyLevel() == HONEY_LEVEL_MAX;
    }
    
    @Override
    public boolean hasComparatorInputOverride() {
        return true;
    }
    
    @Override
    public int getComparatorInputOverride() {
        return getHoneyLevel();
    }
}
