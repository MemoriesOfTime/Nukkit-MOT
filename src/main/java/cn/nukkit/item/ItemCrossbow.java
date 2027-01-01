package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.projectile.EntityArrow;
import cn.nukkit.entity.projectile.EntityProjectile;
import cn.nukkit.event.entity.EntityShootBowEvent;
import cn.nukkit.event.entity.ProjectileLaunchEvent;
import cn.nukkit.inventory.BaseInventory;
import cn.nukkit.inventory.Inventory;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.math.NukkitMath;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.Tag;
import cn.nukkit.network.protocol.EntityEventPacket;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.potion.Potion;
import cn.nukkit.utils.Utils;

import java.util.concurrent.ThreadLocalRandom;

public class ItemCrossbow extends ItemBow {

    /**
     * Launch speed of a crossbow arrow in blocks per tick, vanilla {@code minecraft:player_crossbow_arrow}
     * ({@code power 3.15}). It is the only multiplier of the unit direction: applied twice, it
     * launched arrows at 11 blocks per tick and tripled their damage.
     */
    static final double ARROW_POWER = 3.15;
    private static final float MULTISHOT_ANGLE_DELTA = 10;

    private int loadTick = -1;

    public ItemCrossbow() {
        this(0, 1);
    }

    public ItemCrossbow(Integer meta) {
        this(meta, 1);
    }

    public ItemCrossbow(Integer meta, int count) {
        super(CROSSBOW, meta, count, "Crossbow");
    }

    @Override
    public int getMaxDurability() {
        return ItemTool.DURABILITY_CROSSBOW;
    }

    @Override
    public boolean noDamageOnAttack() {
        return true;
    }

    @Override
    public boolean noDamageOnBreak() {
        return true;
    }

    @Override
    public boolean onUse(Player player, int ticksUsed) {
        this.tryCharge(player, ticksUsed);
        return true;
    }

    public enum ChargeResult {
        CHARGED, ALREADY_CHARGED, TOO_EARLY, NO_AMMO, INVALIDATED, CANCELLED
    }

    public ChargeResult tryCharge(Player player, int ticksUsed) {
        var heldInventory = player.getInventory();
        long revision = heldInventory.getHeldItemRevision();
        if (!this.equalsExact(heldInventory.getItemInHand())) {
            return ChargeResult.INVALIDATED;
        }
        if (this.isLoaded()) {
            return ChargeResult.ALREADY_CHARGED;
        }
        if (ticksUsed < this.getChargeDuration()) {
            return ChargeResult.TOO_EARLY;
        }

        Item chargedItem;
        BaseInventory inventory = player.getOffhandInventory();
        if ((chargedItem = this.getFireworksOrArrow(inventory)) == null &&
                (chargedItem = this.getArrow(inventory = heldInventory)) == null) {
            if (player.isCreative()) {
                chargedItem = Item.get(Item.ARROW, 0, 1);
            } else {
                player.getOffhandInventory().sendContents(player);
                inventory.sendContents(player);
                return ChargeResult.NO_AMMO;
            }
        }
        int ammunitionSlot = -1;
        if (!player.isCreative()) {
            for (var entry : inventory.getContents().entrySet()) {
                if (entry.getValue().getCount() > 0 && entry.getValue().equals(chargedItem)) {
                    ammunitionSlot = entry.getKey();
                    break;
                }
            }
            if (ammunitionSlot < 0) {
                return ChargeResult.NO_AMMO;
            }
        }

        ItemCrossbow charged = (ItemCrossbow) this.clone();
        if (!player.isCreative() && !this.isUnbreakable()) {
            Enchantment durability = this.getEnchantment(Enchantment.ID_DURABILITY);
            if (!(durability != null && durability.getLevel() > 0
                    && (100 / (durability.getLevel() + 1)) <= Utils.random.nextInt(100))) {
                charged.setDamage(charged.getDamage() + (chargedItem.getId() == ItemID.FIREWORKS ? 3 : 1));
                if (charged.getDamage() >= DURABILITY_CROSSBOW) charged.count--;
            }
        }
        int launchCount = getEnchantmentLevel(Enchantment.ID_CROSSBOW_MULTISHOT) > 0 ? 3 : 1;
        charged.createNamedTag(chargedItem, launchCount);
        // 完整蓄力后可立即发射，提前确认的装填仍需过滤尾包。
        // A full draw can fire immediately. Early completion still needs the tail-packet guard.
        charged.loadTick = ticksUsed >= getFullChargeDuration() ? -1 : player.getServer().getTick();
        if (!heldInventory.commitCrossbowChange(revision, this, charged,
                player.isCreative() ? null : inventory, ammunitionSlot)) {
            heldInventory.sendContents(player);
            player.getOffhandInventory().sendContents(player);
            return revision != heldInventory.getHeldItemRevision()
                    ? ChargeResult.INVALIDATED : ChargeResult.CANCELLED;
        }

        this.setDamage(charged.getDamage());
        this.setCount(charged.getCount());
        this.setCompoundTag(charged.getCompoundTag());
        this.loadTick = charged.loadTick;
        if (this.count <= 0) {
            player.getLevel().addLevelSoundEvent(player, LevelSoundEventPacket.SOUND_BREAK);
        }
        player.getLevel().addLevelSoundEvent(player, LevelSoundEventPacket.SOUND_CROSSBOW_LOADING_END);
        EntityEventPacket packet = new EntityEventPacket();
        packet.event = EntityEventPacket.CHARGED_CROSSBOW;
        packet.eid = player.getId();
        player.dataPacket(packet);
        return ChargeResult.CHARGED;
    }

    public int getChargeDuration() {
        return Math.max(0, getFullChargeDuration() - 5);
    }

    public int getFullChargeDuration() {
        return Math.max(0, 25 - this.getEnchantmentLevel(Enchantment.ID_CROSSBOW_QUICK_CHARGE) * 5);
    }

    @Override
    public boolean onClickAir(Player player, Vector3 directionVector) {
        return !this.launchArrow(player);
    }

    @Override
    public boolean onRelease(Player player, int ticksUsed) {
        return true;
    }

    public void loadArrow(Player player, Item arrow) {
        this.loadArrow(player, arrow, 1);
    }

    public void loadArrow(Player player, Item arrow, int launchCount) {
        if (arrow == null) {
            return;
        }
        this.createNamedTag(arrow, launchCount);
        this.loadTick = Server.getInstance().getTick();
        player.getInventory().setItemInHand(this);
    }

    public void useArrow(Player player) {
        this.setCompoundTag(this.getNamedTag().putBoolean("Charged", false).remove("chargedItem"));
        player.getInventory().setItemInHand(this);
    }

    public boolean isLoaded() {
        return !this.getChargedItem().isNull();
    }

    public boolean launchArrow(Player player) {
        Vector3 pos = player.getEyePosition();
        Item chargedItem = getChargedItem();

        if (!chargedItem.isNull() && (this.loadTick < 0 || Server.getInstance().getTick() - this.loadTick > 10)) {
            var inventory = player.getInventory();
            ItemCrossbow unloaded = (ItemCrossbow) this.clone();
            unloaded.clearChargedItem();
            // 先卸弹再调用射弹事件，取消库存写入或重入不能复制射弹。
            // Unload before projectile callbacks so cancelled writes and reentry cannot duplicate shots.
            if (!inventory.commitCrossbowChange(inventory.getHeldItemRevision(), this, unloaded, null, -1)) {
                inventory.sendContents(player);
                return false;
            }
            int penetrationLevel = getEnchantmentLevel(Enchantment.ID_CROSSBOW_PIERCING);
            Vector3 aimDir = Vector3.directionFromRotation(player.pitch, player.yaw);
            ThreadLocalRandom random = ThreadLocalRandom.current();

            int launchCount = this.getNamedTag().getInt("launchCount");

            if (chargedItem.getId() == ARROW) {
                CompoundTag itemTag = (CompoundTag) this.getNamedTagEntry("chargedItem");
                for (int i = 0; i < launchCount; i++) {
                    float angleOffset = launchCount == 1 ? 0 : i * MULTISHOT_ANGLE_DELTA - MULTISHOT_ANGLE_DELTA;
                    Vector3 dir = aimDir.yRot(angleOffset * NukkitMath.DEG_TO_RAD)
                            .add(0.0075 * random.nextGaussian(), 0.0075 * random.nextGaussian(), 0.0075 * random.nextGaussian());
                    boolean returnAmmo = !player.isCreative() && (launchCount == 1 || i == 1);
                    CompoundTag nbt = Entity.getDefaultNBT(pos, dir, (float) dir.yRotFromDirection(), (float) dir.xRotFromDirection())
                            .putByte("pickup", returnAmmo ? EntityArrow.PICKUP_ANY : EntityArrow.PICKUP_NO_ITEM)
                            .putByte("PierceLevel", penetrationLevel)
                            .putByte("auxValue", chargedItem.getDamage())
                            .putCompound("item", itemTag);

                    // Crossbow arrows are always critical, as in vanilla (Java CrossbowItem) and on
                    // EaseCation, PowerNukkitX and Allay.
                    EntityArrow arrow = new EntityArrow(player.chunk, nbt, player, true);
                    arrow.piercing = penetrationLevel;
                    if (chargedItem.getDamage() != ItemArrow.NORMAL_ARROW) {
                        Potion potion = Potion.getPotion(chargedItem.getDamage() - ItemArrow.TIPPED_ARROW);
                        if (potion != null && potion.getEffect() != null) {
                            ListTag<CompoundTag> mobEffects = new ListTag<>("mobEffects");
                            mobEffects.add(potion.getEffect().save());
                            nbt.putList(mobEffects);
                        }
                    }

                    EntityShootBowEvent entityShootBowEvent = new EntityShootBowEvent(player, this, arrow, ARROW_POWER);
                    Server.getInstance().getPluginManager().callEvent(entityShootBowEvent);
                    if (entityShootBowEvent.isCancelled()) {
                        entityShootBowEvent.getProjectile().close();
                        player.getInventory().sendContents(player);
                    } else {
                        entityShootBowEvent.getProjectile().setMotion(entityShootBowEvent.getProjectile().getMotion().multiply(entityShootBowEvent.getForce()));
                        if (entityShootBowEvent.getProjectile() != null) {
                            EntityProjectile proj = entityShootBowEvent.getProjectile();
                            ProjectileLaunchEvent projectev = new ProjectileLaunchEvent(proj);
                            Server.getInstance().getPluginManager().callEvent(projectev);
                            if (projectev.isCancelled()) {
                                proj.close();
                            } else {
                                proj.spawnToAll();
                            }
                        }
                    }
                }
                player.getLevel().addLevelSoundEvent(player, LevelSoundEventPacket.SOUND_CROSSBOW_SHOOT);
            } else {
                for (int i = 0; i < launchCount; i++) {
                    float angleOffset = launchCount == 1 ? 0 : i * MULTISHOT_ANGLE_DELTA - MULTISHOT_ANGLE_DELTA;
                    Vector3 dir = aimDir.yRot(angleOffset * NukkitMath.DEG_TO_RAD);
                    ((ItemFirework) chargedItem).spawnFirework(player.level, pos, dir, player);
                }
                player.getLevel().addLevelSoundEvent(player, LevelSoundEventPacket.SOUND_CROSSBOW_SHOOT);
            }
            this.clearChargedItem();
            return true;
        }
        return false;
    }

    public Item getChargedItem() {
        CompoundTag nbt = getNamedTag();
        if (nbt == null) {
            return Item.AIR_ITEM;
        }

        Tag chargedItem = nbt.get("chargedItem");
        if (!(chargedItem instanceof CompoundTag)) {
            return Item.AIR_ITEM;
        }

        return NBTIO.getItemHelper((CompoundTag) chargedItem);
    }

    @Deprecated
    public void setChargedItem(Item item) {
        this.createNamedTag(item, 1);
    }

    public void createNamedTag(Item item, int launchCount) {
        this.setNamedTag(this.getOrCreateNamedTag()
                .putBoolean("Charged", true)
                .putInt("launchCount", launchCount)
                .putCompound("chargedItem", NBTIO.putItemHelper(item))
        );
    }

    public void clearChargedItem() {
        CompoundTag nbt = getNamedTag();
        if (nbt == null) {
            return;
        }

        if (nbt.removeAndGet("chargedItem") == null) {
            return;
        }
        nbt.putBoolean("Charged", false);

        setNamedTag(nbt);
    }

    protected Item getFireworksOrArrow(Inventory inventory) {
        Item arrow = null;
        for (Item item : inventory.getContents().values()) {
            //忽略物品的特殊值和nbt数据
            if (item.getCount() <= 0) {
                continue;
            }
            if (item.getId() == ItemID.FIREWORKS) {
                Item clone = item.clone();
                clone.setCount(1);
                return clone;
            } else if (arrow == null && item.getId() == ItemID.ARROW) {
                Item clone = item.clone();
                clone.setCount(1);
                arrow = clone;
            }
        }
        return arrow;
    }

    @Override
    public boolean isSupportedOn(GameVersion protocolId) {
        return protocolId.getProtocol() >= ProtocolInfo.v1_8_0;
    }
}
