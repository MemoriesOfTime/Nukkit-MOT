package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityDecoratedPot;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.projectile.EntityProjectile;
import cn.nukkit.event.entity.EntityBlockChangeEvent;
import cn.nukkit.inventory.ContainerInventory;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.particle.GenericParticle;
import cn.nukkit.level.particle.Particle;
import cn.nukkit.level.vibration.VibrationEvent;
import cn.nukkit.level.vibration.VibrationType;
import cn.nukkit.math.BlockFace;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.utils.Faceable;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

public class BlockDecoratedPot extends BlockTransparentMeta implements Faceable, BlockEntityHolder<BlockEntityDecoratedPot> {

    public static final int DIRECTION_BIT = 0x3;

    public BlockDecoratedPot() {
        super();
    }

    public BlockDecoratedPot(int meta) {
        super(meta);
    }

    @NotNull
    @Override
    public Class<? extends BlockEntityDecoratedPot> getBlockEntityClass() {
        return BlockEntityDecoratedPot.class;
    }

    @NotNull
    @Override
    public String getBlockEntityType() {
        return BlockEntity.DECORATED_POT;
    }

    @Override
    public String getName() {
        return "Decorated Pot";
    }

    @Override
    public int getId() {
        return Block.DECORATED_POT;
    }

    @Override
    public double getHardness() {
        return 0;
    }

    @Override
    public double getResistance() {
        return 0;
    }

    @Override
    public double getMinX() {
        return x + 1 / 16d;
    }

    @Override
    public double getMaxX() {
        return x + 15 / 16d;
    }

    @Override
    public double getMinZ() {
        return z + 1 / 16d;
    }

    @Override
    public double getMaxZ() {
        return z + 15 / 16d;
    }

    @Override
    public WaterloggingType getWaterloggingType() {
        return WaterloggingType.WHEN_PLACED_IN_WATER;
    }

    @Override
    public boolean breaksWhenMoved() {
        return true;
    }

    @Override
    public boolean sticksToPiston() {
        return false;
    }

    // 插件标签可随陶罐往返，但容器内容、位置和临时状态不能从物品恢复。
    private static CompoundTag portableData(CompoundTag tag) {
        return tag.copy().remove("id").remove("x").remove("y").remove("z").remove("isMovable")
                .remove("item").remove("Items").remove("animation");
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face, double fx, double fy, double fz, @Nullable Player player) {
        CompoundTag nbt = portableData(item.getOrCreateNamedTag());
        if (item.hasCustomName()) {
            nbt.putString("CustomName", item.getCustomName());
        }
        setBlockFace(player == null ? BlockFace.SOUTH : player.getDirection().getOpposite());
        return BlockEntityHolder.setBlockAndCreateEntity(this, true, true, nbt) != null;
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public boolean onActivate(Item item, Player player) {
        if (player == null || player.isSpectator() || player.protocol < ProtocolInfo.v1_20_50) {
            return false;
        }
        BlockEntityDecoratedPot pot = getOrCreateBlockEntity();
        if (insertOne(pot, item, player)) {
            Item stored = pot.getInventory().getItemFast(0);
            pot.playInsertAnimation();
            level.addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_DECORATED_POT_INSERT,
                    700 + 500 * stored.getCount() / stored.getMaxStackSize());
            level.addParticle(new GenericParticle(add(0.5, 1.25, 0.5), Particle.TYPE_DUST_PLUME));
        } else {
            pot.playInsertFailAnimation();
            level.addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_DECORATED_POT_INSERT_FAILED);
        }
        level.getVibrationManager().callVibrationEvent(new VibrationEvent(player, add(0.5), VibrationType.BLOCK_CHANGE));
        return true;
    }

    private static boolean insertOne(BlockEntityDecoratedPot pot, Item item, Player player) {
        if (item.isNull() || item.getItemLockMode() != Item.ItemLockMode.NONE) {
            return false;
        }
        Item one = item.clone();
        one.setCount(1);
        one.setStackNetId(0);
        if (pot.getInventory().addItem(one).length != 0) {
            return false;
        }
        if (!player.isCreative()) {
            item.count--;
        }
        return true;
    }

    @Override
    public boolean hasComparatorInputOverride() {
        return true;
    }

    @Override
    public int getComparatorInputOverride() {
        BlockEntityDecoratedPot pot = level == null ? null : getBlockEntity();
        return pot == null ? 0 : ContainerInventory.calculateRedstone(pot.getInventory());
    }

    @Override
    public boolean hasEntityCollision() {
        return true;
    }

    @Override
    public void onEntityCollide(Entity entity) {
        if (!(entity instanceof EntityProjectile) || entity.closed
                || !level.getGameRules().getBoolean(GameRule.PROJECTILES_CAN_BREAK_BLOCKS)) {
            return;
        }
        EntityBlockChangeEvent event = new EntityBlockChangeEvent(entity, this, Block.get(AIR));
        level.getServer().getPluginManager().callEvent(event);
        if (!event.isCancelled() && level.getBlock(this).getId() == DECORATED_POT) {
            // useBreakOn 按工具选择掉落，空手会回收完整陶罐。
            level.useBreakOn(this, Item.get(Item.WOODEN_PICKAXE), null, true);
        }
    }

    @Override
    public Item toItem() {
        Item drop = new ItemBlock(Block.get(DECORATED_POT), 0);
        BlockEntityDecoratedPot pot = level == null ? null : getBlockEntity();
        if (pot == null) {
            return drop;
        }
        CompoundTag data = portableData(pot.namedTag).remove("CustomName");
        ListTag<StringTag> sides = data.getList("sherds", StringTag.class);
        if (sides.getAll().stream().allMatch(side -> "minecraft:brick".equals(side.data))) {
            data.remove("sherds");
        }
        drop.setNamedTag(data);
        if (pot.namedTag.containsString("CustomName")) {
            drop.setCustomName(pot.namedTag.getString("CustomName"));
        }
        return drop;
    }

    // 在此处理精准采集，Level 的通用精准采集分支会绕过创造模式的掉落检查。
    private static boolean shatters(Item item) {
        return item != null && !item.isNull() && !item.hasEnchantment(Enchantment.ID_SILK_TOUCH)
                && (item.isPickaxe() || item.isAxe() || item.isShovel() || item.isHoe() || item.isSword() || item.isMace());
    }

    @Override
    public Item[] getDrops(Item item) {
        if (!shatters(item)) {
            return new Item[]{toItem()};
        }
        BlockEntityDecoratedPot pot = level == null ? null : getBlockEntity();
        if (pot == null) {
            return new Item[]{Item.get(Item.BRICK, 0, 4)};
        }
        return pot.namedTag.getList("sherds", StringTag.class).getAll().stream()
                .map(side -> Item.fromString(side.data)).toArray(Item[]::new);
    }

    @Override
    public boolean onBreak(Item item) {
        if (!super.onBreak(item)) {
            return false;
        }
        level.addLevelSoundEvent(this, shatters(item) ? LevelSoundEventPacket.SOUND_SHATTER_DECORATED_POT
                : LevelSoundEventPacket.SOUND_BREAK_DECORATED_POD);
        return true;
    }

    @Override
    public void setBlockFace(BlockFace face) {
        this.setDamage(DIRECTION_BIT, Objects.requireNonNullElse(face, BlockFace.SOUTH).getHorizontalIndex() & 0x3);
    }

    @Override
    public BlockFace getBlockFace() {
        return BlockFace.fromHorizontalIndex(this.getDamage(DIRECTION_BIT));
    }
}
