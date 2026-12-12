package cn.nukkit.entity.passive;

import cn.nukkit.Player;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityControllable;
import cn.nukkit.entity.EntityCreature;
import cn.nukkit.entity.EntityRideable;
import cn.nukkit.entity.data.Vector3fEntityData;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.inventory.HorseInventory;
import cn.nukkit.inventory.InventoryHolder;
import cn.nukkit.item.Item;
import cn.nukkit.level.Sound;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.particle.ItemBreakParticle;
import cn.nukkit.math.Vector3;
import cn.nukkit.math.Vector3f;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.network.protocol.MobArmorEquipmentPacket;
import cn.nukkit.utils.Utils;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.Objects;

import static cn.nukkit.network.protocol.SetEntityLinkPacket.TYPE_RIDE;

/**
 * @author PetteriM1
 */
public class EntityHorseBase extends EntityWalkingAnimal implements EntityRideable, EntityControllable, InventoryHolder {

    private static final String TAG_CHEST_ITEMS = "ChestItems";

    private static final String NBT_KEY_ARMOR_ITEM = "ArmorItem";

    private boolean saddled;
    private HorseInventory horseInventory;

    public EntityHorseBase(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    @Override
    public int getNetworkId() {
        return -1;
    }

    @Override
    public int getKillExperience() {
        return this.isBaby() ? 0 : Utils.rand(1, 3);
    }

    @Override
    protected void initEntity() {
        super.initEntity();

        this.horseInventory = new HorseInventory(this, this.getChestSize());
        if (this.namedTag.containsList(TAG_CHEST_ITEMS)) {
            this.horseInventory.loadFromNBT(this.namedTag.getList(TAG_CHEST_ITEMS, CompoundTag.class));
        }

        boolean hasSaddleItem = !this.horseInventory.getItem(HorseInventory.SLOT_SADDLE).isNull();
        boolean legacySaddle = this.namedTag.contains("Saddle") && this.namedTag.getBoolean("Saddle");
        if (hasSaddleItem || legacySaddle) {
            this.setSaddled(true);
            if (!hasSaddleItem) {
                this.horseInventory.applySaddleWithoutSync(Item.get(Item.SADDLE));
            }
        }

        if (this.namedTag.containsCompound(NBT_KEY_ARMOR_ITEM)) {
            this.setHorseArmor(NBTIO.getItemHelper(this.namedTag.getCompound(NBT_KEY_ARMOR_ITEM)), false);
        }
    }

    @Override
    public void saveNBT() {
        super.saveNBT();
        this.namedTag.putBoolean("Saddle", this.isSaddled());
        if (this.horseInventory != null) {
            this.namedTag.putList(TAG_CHEST_ITEMS, this.horseInventory.saveToNBT());
        }
        Item armor = this.getHorseArmor();
        if (!armor.isNull()) {
            this.namedTag.putCompound(NBT_KEY_ARMOR_ITEM, NBTIO.putItemHelper(armor));
        } else {
            this.namedTag.remove(NBT_KEY_ARMOR_ITEM);
        }
    }

    @Override
    public HorseInventory getInventory() {
        return this.horseInventory;
    }

    protected void syncHorseInventoryChestSize() {
        if (this.horseInventory != null) {
            this.horseInventory.setChestSize(this.getChestSize());
        }
    }

    /**
     * Number of additional storage slots beyond saddle (0) and armor (1).
     * Defaults to 0; chested horses (donkey/mule/llama) override.
     */
    protected int getChestSize() {
        return 0;
    }

    @Override
    public boolean mountEntity(Entity entity, byte mode) {
        Objects.requireNonNull(entity, "The target of the mounting entity can't be null");

        if (entity.riding != null) {
            this.dismountEntity(entity);
            this.motionX = 0;
            this.motionZ = 0;
            this.stayTime = 20;
        } else {
            if (entity instanceof Player && ((Player) entity).isSleeping()) {
                return false;
            }

            if (this.isPassenger(entity)) {
                return false;
            }

            this.broadcastLinkPacket(entity, TYPE_RIDE);

            entity.riding = this;
            entity.setDataFlag(DATA_FLAGS, DATA_FLAG_RIDING, true);
            entity.setDataProperty(new Vector3fEntityData(DATA_RIDER_SEAT_POSITION, new Vector3f(0, this instanceof EntityDonkey ? 2.1f : 2.3f, 0)));
            this.passengers.add(entity);
        }

        return true;
    }

    @Override
    public boolean onInteract(Player player, Item item, Vector3 clickedPos) {
        if (player.isSneaking() && !this.isBaby() && this.horseInventory != null
                && !this.isItemHandledByHorse(item)) {
            player.addWindow(this.horseInventory);
            return false;
        }
        if (this.isBreedingItem(item) && !this.isInLoveCooldown()) {
            this.level.addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_EAT);
            this.level.addParticle(new ItemBreakParticle(this.add(0, this.getMountedYOffset(), 0), Item.get(item.getId(), 0, 1)));
            this.setInLove();
            return true;
        } else if (this.canBeSaddled() && !this.isSaddled() && item.getId() == Item.SADDLE) {
            player.getInventory().decreaseCount(player.getInventory().getHeldItemIndex());
            this.level.addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_SADDLE);
            this.setSaddled(true);
        } else if (this.canWearHorseArmor() && !this.hasHorseArmor() && item.isHorseArmor()) {
            Item armor = item.clone();
            armor.setCount(1);
            this.setHorseArmor(armor);
            if (this.hasHorseArmor() && !player.isCreative()) {
                player.getInventory().decreaseCount(player.getInventory().getHeldItemIndex());
            }
        } else if (this.passengers.isEmpty() && !this.isBaby() && !player.isSneaking() && (!this.canBeSaddled() || this.isSaddled())) {
            if (player.riding == null) {
                this.mountEntity(player);
            }
        }

        return super.onInteract(player, item, clickedPos);
    }

    protected boolean isItemHandledByHorse(Item item) {
        return (this.isBreedingItem(item) && !this.isInLoveCooldown())
                || (this.canBeSaddled() && !this.isSaddled() && item.getId() == Item.SADDLE)
                || (this.canWearHorseArmor() && !this.hasHorseArmor() && item.isHorseArmor());
    }

    public boolean canBeSaddled() {
        return !this.isBaby();
    }

    public boolean canWearHorseArmor() {
        return false;
    }

    public boolean isSaddled() {
        return this.saddled;
    }

    public void setSaddled(boolean saddled) {
        if (this.canBeSaddled()) {
            this.saddled = saddled;
            this.setDataFlag(DATA_FLAGS, DATA_FLAG_SADDLED, saddled);
            if (this.horseInventory != null) {
                Item current = this.horseInventory.getItem(HorseInventory.SLOT_SADDLE);
                boolean slotHasSaddle = !current.isNull();
                if (saddled != slotHasSaddle) {
                    Item target = saddled ? Item.get(Item.SADDLE) : Item.get(Item.AIR);
                    this.horseInventory.applySaddleWithoutSync(target);
                }
            }
        }
    }

    public boolean hasHorseArmor() {
        return !this.getHorseArmor().isNull();
    }

    public Item getHorseArmor() {
        if (this.horseInventory == null) {
            return Item.AIR_ITEM;
        }
        Item armor = this.horseInventory.getItem(HorseInventory.SLOT_ARMOR);
        return armor == null ? Item.AIR_ITEM : armor;
    }

    public void setHorseArmor(Item armor) {
        this.setHorseArmor(armor, true);
    }

    private void setHorseArmor(Item armor, boolean send) {
        if (this.horseInventory == null) {
            return;
        }

        Item target = Item.get(Item.AIR);
        if (this.canWearHorseArmor() && armor != null && armor.isHorseArmor()) {
            target = armor.clone();
            target.setCount(1);
        }

        if (!this.horseInventory.applyArmorWithoutVisual(target)) {
            return;
        }

        if (send) {
            Item current = this.getHorseArmor();
            if (!current.isNull() && this.level != null) {
                this.level.addSound(this, Sound.MOB_HORSE_ARMOR);
            }
            this.sendHorseArmor(this.getViewers().values().toArray(Player.EMPTY_ARRAY));
        }
    }

    @Override
    public boolean attack(EntityDamageEvent source) {
        Item armor = this.getHorseArmor();
        if (!armor.isNull() && source.canBeReducedByArmor()) {
            float reduction = source.getFinalDamage() * armor.getArmorPoints() * 0.04f;
            source.setDamage(-reduction, EntityDamageEvent.DamageModifier.ARMOR);
        }
        return super.attack(source);
    }

    @Override
    public boolean isFeedItem(Item item) {
        return item.getId() == Item.WHEAT ||
                item.getId() == Item.APPLE ||
                item.getId() == Item.HAY_BALE ||
                item.getId() == Item.GOLDEN_APPLE ||
                item.getId() == Item.SUGAR ||
                item.getId() == Item.BREAD ||
                item.getId() == Item.GOLDEN_CARROT;
    }

    // 马类的喂食与繁殖物品恒同，直接复用 isFeedItem
    @Override
    public boolean isBreedingItem(Item item) {
        return this.isFeedItem(item);
    }

    @Override
    public void close() {
        HorseInventory inventory = this.horseInventory;
        if (inventory != null) {
            var viewers = inventory.getViewers();
            if (viewers.size() == 1) {
                viewers.iterator().next().removeWindow(inventory);
            } else if (!viewers.isEmpty()) {
                for (Player viewer : new ArrayList<>(viewers)) {
                    viewer.removeWindow(inventory);
                }
            }
        }
        super.close();
    }

    @Override
    public boolean onUpdate(int currentTick) {
        Iterator<Entity> linkedIterator = this.passengers.iterator();

        while (linkedIterator.hasNext()) {
            cn.nukkit.entity.Entity linked = linkedIterator.next();

            if (!linked.isAlive()) {
                if (linked.riding == this) {
                    linked.riding = null;
                }

                linkedIterator.remove();
            }
        }

        return super.onUpdate(currentTick);
    }

    @Override
    public void onPlayerInput(Player player, double strafe, double forward) {
        this.stayTime = 0;
        this.moveTime = 10;
        this.target = null;
        this.setBothYaw(player.yaw);

        if (forward < 0) {
            forward = forward / 2;
        }

        strafe *= 0.4;

        double f = strafe * strafe + forward * forward;
        double friction = 0.6;

        if (f >= 1.0E-4) {
            f = Math.sqrt(f);

            if (f < 1) {
                f = 1;
            }

            f = friction / f;
            strafe = strafe * f;
            forward = forward * f;
            double f1 = Math.sin(this.yaw * 0.017453292);
            double f2 = Math.cos(this.yaw * 0.017453292);
            this.motionX = (strafe * f2 - forward * f1);
            this.motionZ = (forward * f2 + strafe * f1);
        } else {
            this.motionX = 0;
            this.motionZ = 0;
        }
    }

    @Override
    public boolean targetOption(EntityCreature creature, double distance) {
        return this.passengers.isEmpty();
    }

    @Override
    public boolean canDespawn() {
        if (this.isSaddled() || this.hasHorseArmor()) {
            return false;
        }

        return super.canDespawn();
    }

    @Override
    public void spawnTo(Player player) {
        super.spawnTo(player);
        this.sendHorseArmor(player);
    }

    private void sendHorseArmor(Player... players) {
        if (players.length == 0) {
            return;
        }

        Item armor = this.getHorseArmor();
        if (armor.isNull()) {
            armor = Item.AIR_ITEM;
        }
        MobArmorEquipmentPacket packet = new MobArmorEquipmentPacket();
        packet.eid = this.getId();
        packet.slots = new Item[]{Item.AIR_ITEM, armor, Item.AIR_ITEM, Item.AIR_ITEM};
        packet.body = armor;

        for (Player player : players) {
            player.dataPacket(packet);
        }
    }

    @Override
    public void updatePassengers() {
        if (this.passengers.isEmpty()) {
            return;
        }

        for (Entity passenger : new ArrayList<>(this.passengers)) {
            if (!passenger.isAlive() || (this.getNetworkId() != EntitySkeletonHorse.NETWORK_ID && this.isInsideOfWater())) {
                this.dismountEntity(passenger);
                continue;
            }
            this.updatePassengerPosition(passenger);
        }
    }
}
