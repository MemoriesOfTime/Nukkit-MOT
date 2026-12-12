package cn.nukkit.entity.passive;

import cn.nukkit.Player;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityControllable;
import cn.nukkit.entity.EntityRideable;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBucket;
import cn.nukkit.item.ItemNautilusArmor;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.Vector3;
import cn.nukkit.math.Vector3f;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.network.protocol.MobArmorEquipmentPacket;
import cn.nukkit.utils.Utils;

import java.util.ArrayList;
import java.util.Objects;

import static cn.nukkit.network.protocol.SetEntityLinkPacket.TYPE_RIDE;

/**
 * 鹦鹉螺，可驯服的水生坐骑：喂食河豚驯服，装备鞍和鹦鹉螺盔甲后骑乘。
 * <p>
 * The Nautilus, a tameable aquatic mount: tamed with pufferfish, ridden once
 * equipped with a saddle and nautilus armor.
 */
public class EntityNautilus extends EntityWaterAnimal implements EntityRideable, EntityControllable {

    public static final int NETWORK_ID = 149;

    private static final String NBT_TAMED = "Tamed";
    private static final String NBT_SADDLED = "Saddle";
    private static final String NBT_ARMOR = "ArmorItem";

    /**
     * 原版 nautilus 的座位高度（seats.position[1]）。
     * <p>
     * The vanilla nautilus seat height (seats.position[1]).
     */
    private static final float SEAT_OFFSET = 0.925f;

    /**
     * 客户端把 SeatOffset 当原生原点直接使用，玩家乘客还要加上骑乘高度：玩家原生原点 1.62001 减坐姿下沉 0.4，
     * 与 EntityBoat 的 1.02001 是同一约定。
     * <p>
     * The client consumes the streamed SeatOffset as a native origin, so player passengers also carry
     * the riding height: the player native origin 1.62001 minus the 0.4 sitting drop, the same
     * convention as EntityBoat's 1.02001.
     */
    private static final float PLAYER_SEAT_OFFSET = SEAT_OFFSET + 1.22001f;

    private boolean tamed;
    private boolean saddled;
    private Item armor = Item.AIR_ITEM;
    private int inputTicks;

    public EntityNautilus(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    @Override
    public int getNetworkId() {
        return NETWORK_ID;
    }

    @Override
    public float getWidth() {
        return 0.875f;
    }

    @Override
    public float getHeight() {
        return 0.95f;
    }

    @Override
    protected void initEntity() {
        this.setMaxHealth(15);

        super.initEntity();

        this.tamed = this.namedTag.getBoolean(NBT_TAMED);
        this.saddled = this.namedTag.getBoolean(NBT_SADDLED);
        this.setDataFlag(DATA_FLAGS, DATA_FLAG_TAMED, this.tamed);
        this.setDataFlag(DATA_FLAGS, DATA_FLAG_SADDLED, this.saddled);

        if (this.namedTag.containsCompound(NBT_ARMOR)) {
            this.armor = NBTIO.getItemHelper(this.namedTag.getCompound(NBT_ARMOR));
        }
    }

    @Override
    public void saveNBT() {
        super.saveNBT();

        this.namedTag.putBoolean(NBT_TAMED, this.tamed);
        this.namedTag.putBoolean(NBT_SADDLED, this.saddled);
        if (this.armor != null && !this.armor.isNull()) {
            this.namedTag.putCompound(NBT_ARMOR, NBTIO.putItemHelper(this.armor));
        } else {
            this.namedTag.remove(NBT_ARMOR);
        }
    }

    @Override
    public boolean onInteract(Player player, Item item, Vector3 clickedPos) {
        if (!item.isNull() && this.handleEquipment(player, item)) {
            return true;
        }

        if (this.tamed && this.saddled && this.passengers.isEmpty() && !player.isSneaking()
                && player.riding == null && !this.isBaby()) {
            this.mountEntity(player);
        }

        return super.onInteract(player, item, clickedPos);
    }

    /**
     * @return true when the interaction was consumed by taming/equipment handling
     */
    private boolean handleEquipment(Player player, Item item) {
        boolean pufferfish = item.getId() == Item.PUFFERFISH
                || (item.getId() == Item.BUCKET && item.getDamage() == ItemBucket.PUFFERFISH_BUCKET);
        if (pufferfish && !this.tamed) {
            if (item.getId() == Item.BUCKET && !player.isCreative()) {
                for (Item leftover : player.getInventory().addItem(Item.get(Item.BUCKET))) {
                    player.dropItem(leftover);
                }
            }
            this.level.addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_EAT);
            if (Utils.rand(1, 3) == 1) {
                this.setTamed(true);
                this.level.addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_AMBIENT_TAME);
            }
            return true;
        }

        if (item.getId() == Item.SADDLE && this.tamed && !this.saddled) {
            this.level.addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_SADDLE);
            this.setSaddled(true);
            return true;
        }

        if (item instanceof ItemNautilusArmor && this.tamed && this.armor.isNull()) {
            Item worn = item.clone();
            worn.setCount(1);
            this.setArmor(worn);
            return true;
        }

        if (item.getId() == Item.SHEARS && (!this.armor.isNull() || this.saddled)) {
            this.dropEquipment(player, this.armor);
            this.setArmor(Item.AIR_ITEM);
            if (this.saddled) {
                this.dropEquipment(player, Item.get(Item.SADDLE, 0, 1));
                this.setSaddled(false);
            }
            return false;
        }

        return false;
    }

    private void dropEquipment(Player player, Item equipment) {
        if (equipment == null || equipment.isNull()) {
            return;
        }
        Item drop = equipment.clone();
        if (player.getInventory().canAddItem(drop)) {
            player.getInventory().addItem(drop);
        } else {
            this.level.dropItem(this, drop);
        }
    }

    public boolean isTamed() {
        return this.tamed;
    }

    public void setTamed(boolean tamed) {
        this.tamed = tamed;
        this.setDataFlag(DATA_FLAGS, DATA_FLAG_TAMED, tamed);
    }

    public boolean isSaddled() {
        return this.saddled;
    }

    public void setSaddled(boolean saddled) {
        this.saddled = saddled;
        this.setDataFlag(DATA_FLAGS, DATA_FLAG_SADDLED, saddled);
    }

    public Item getArmor() {
        return this.armor;
    }

    public void setArmor(Item armor) {
        this.armor = armor == null ? Item.AIR_ITEM : armor;
        this.sendArmor();
    }

    private void sendArmor(Player... players) {
        MobArmorEquipmentPacket packet = new MobArmorEquipmentPacket();
        packet.eid = this.getId();
        packet.slots = new Item[]{Item.AIR_ITEM, this.armor, Item.AIR_ITEM, Item.AIR_ITEM};
        packet.body = this.armor;

        if (players.length == 0) {
            this.getViewers().values().forEach(player -> player.dataPacket(packet));
        } else {
            for (Player player : players) {
                player.dataPacket(packet);
            }
        }
    }

    @Override
    public void spawnTo(Player player) {
        super.spawnTo(player);
        this.sendArmor(player);
    }

    @Override
    public boolean mountEntity(Entity entity, byte mode) {
        Objects.requireNonNull(entity, "The target of the mounting entity can't be null");

        if (entity.riding != null) {
            this.dismountEntity(entity);
            this.motionX = 0;
            this.motionZ = 0;
            return true;
        }

        if (entity instanceof Player player && player.isSleeping()) {
            return false;
        }

        if (this.isPassenger(entity)) {
            return false;
        }

        this.broadcastLinkPacket(entity, TYPE_RIDE);

        entity.riding = this;
        entity.setDataFlag(DATA_FLAGS, DATA_FLAG_RIDING, true);
        entity.setSeatPosition(this.getMountedOffset(entity));
        this.passengers.add(entity);
        return true;
    }

    @Override
    public Vector3f getMountedOffset(Entity entity) {
        return new Vector3f(0, entity instanceof Player ? PLAYER_SEAT_OFFSET : SEAT_OFFSET, 0);
    }

    @Override
    public void updatePassengers() {
        if (this.passengers.isEmpty()) {
            return;
        }

        for (Entity passenger : new ArrayList<>(this.passengers)) {
            if (!passenger.isAlive()) {
                this.dismountEntity(passenger);
                continue;
            }
            this.updatePassengerPosition(passenger);
        }
    }

    public boolean isControllable() {
        return this.tamed && this.saddled && !this.passengers.isEmpty()
                && this.passengers.get(0) instanceof Player;
    }

    @Override
    public boolean onUpdate(int currentTick) {
        if (this.closed) {
            return false;
        }

        if (!this.isAlive()) {
            if (++this.deadTicks >= 23) {
                this.close();
                return false;
            }
            return true;
        }

        int tickDiff = currentTick - this.lastUpdate;
        this.lastUpdate = currentTick;
        this.entityBaseTick(tickDiff);

        if (this.isControllable()) {
            if (this.inputTicks > 0) {
                this.inputTicks--;
            } else {
                // 玩家松开按键后不会再收到输入，按水阻衰减；否则坐骑会保持最后一次的动量一直前进。
                // After the keys are released no input arrives, so decay like water drag; otherwise the mount keeps its last motion forever.
                this.motionX *= 0.8;
                this.motionY *= 0.8;
                this.motionZ *= 0.8;
                if (Math.abs(this.motionX) < 0.001) this.motionX = 0;
                if (Math.abs(this.motionY) < 0.001) this.motionY = 0;
                if (Math.abs(this.motionZ) < 0.001) this.motionZ = 0;
            }
            this.move(this.motionX, this.motionY, this.motionZ);
            this.updateMovement();
        } else {
            this.updateMove(tickDiff);
        }
        return true;
    }

    @Override
    public void onPlayerInput(Player player, double strafe, double forward) {
        if (!this.isControllable() || this.passengers.get(0) != player) {
            return;
        }

        this.inputTicks = 2;
        this.stayTime = 0;
        this.moveTime = 10;
        this.target = null;
        this.followTarget = null;

        double yawDiff = player.yaw - this.yaw;
        while (yawDiff > 180) yawDiff -= 360;
        while (yawDiff < -180) yawDiff += 360;
        this.yaw += yawDiff * 0.08;
        this.headYaw = this.yaw;

        double pitchRad = player.pitch * (Math.PI / 180.0);
        double up = -Math.sin(pitchRad) * forward;
        forward = Math.cos(pitchRad) * forward;

        strafe *= 0.4;
        double f = strafe * strafe + forward * forward;
        double speed = 0.12;

        if (f >= 1.0E-4 || Math.abs(up) >= 1.0E-4) {
            if (f >= 1.0E-4) {
                f = Math.sqrt(f);
                if (f < 1) {
                    f = 1;
                }
                f = speed / f;
                strafe *= f;
                forward *= f;
            } else {
                strafe = 0;
                forward = 0;
            }

            double yawRad = Math.toRadians(this.yaw);
            double sin = Math.sin(yawRad);
            double cos = Math.cos(yawRad);
            this.motionX = strafe * cos - forward * sin;
            this.motionZ = forward * cos + strafe * sin;
        } else {
            this.motionX = 0;
            this.motionZ = 0;
        }

        this.motionY = up * speed;
    }

    @Override
    public Item[] getDrops() {
        ArrayList<Item> drops = new ArrayList<>();
        if (Utils.rand(0, 99) < 5) {
            drops.add(Item.get(Item.NAUTILUS_SHELL, 0, 1));
        }
        if (!this.armor.isNull()) {
            drops.add(this.armor.clone());
        }
        if (this.saddled) {
            drops.add(Item.get(Item.SADDLE, 0, 1));
        }
        return drops.toArray(Item.EMPTY_ARRAY);
    }

    @Override
    public int getKillExperience() {
        return Utils.rand(1, 3);
    }

    @Override
    public boolean canDespawn() {
        if (this.tamed || this.saddled || !this.armor.isNull()) {
            return false;
        }
        return super.canDespawn();
    }

    @Override
    public String getName() {
        return this.hasCustomName() ? this.getNameTag() : "Nautilus";
    }
}
