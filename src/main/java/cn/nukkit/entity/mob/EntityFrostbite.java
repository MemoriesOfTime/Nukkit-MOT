package cn.nukkit.entity.mob;

import cn.nukkit.Player;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntitySmite;
import cn.nukkit.entity.projectile.EntityProjectile;
import cn.nukkit.event.entity.*;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemIceBall;
import cn.nukkit.level.Location;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.network.protocol.MobArmorEquipmentPacket;
import cn.nukkit.network.protocol.MobEquipmentPacket;
import cn.nukkit.potion.Effect;
import cn.nukkit.utils.Utils;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

/**
 * 霜冻生物，僵尸的细雪变种：近战附带冻结，持冰球时远程投掷。
 * <p>
 * The frostbite, a powder-snow zombie variant that freezes on melee hits and throws ice balls.
 */
public class EntityFrostbite extends EntityWalkingMob implements EntitySmite {

    public static final int NETWORK_ID = 155;

    private static final int MELEE_ATTACK_TICKS = 30;
    private static final int FREEZING_TICKS_ON_MELEE = 60;
    private static final double MAX_RANGED_ATTACK_DISTANCE = 16.0;
    private static final double RANGED_MODE_DISTANCE_SQR = 25.0;
    private static final double MELEE_MODE_DISTANCE_SQR = 9.0;
    private static final float RANGED_SHOOT_POWER = 1.6f;
    // Vanilla getTrajectoryCorrectionFactor() = gravity * 4.
    private static final double TRAJECTORY_CORRECTION = 0.12;
    private static final String RANGED_MODE_PROPERTY = "minecraft:is_ranged_mode";

    protected Item heldItem;

    private int rangedCooldown;
    private boolean rangedMode;
    // Only reset after a target was seen, so plugin attackEntity calls are not undone.
    private boolean hadTarget;

    public EntityFrostbite(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    @Override
    public int getNetworkId() {
        return NETWORK_ID;
    }

    @Override
    public float getWidth() {
        return 0.6f;
    }

    @Override
    public float getHeight() {
        return 1.95f;
    }

    @Override
    public String getName() {
        return this.hasCustomName() ? this.getNameTag() : "Frostbite";
    }

    @Override
    public boolean canFreeze() {
        return false;
    }

    @Override
    public int getKillExperience() {
        return this.isBaby() ? 12 : 5;
    }

    @Override
    protected void initEntity() {
        this.setMaxHealth(24);

        super.initEntity();

        this.setDamage(new int[]{0, 2, 3, 4});
        this.loadArmor();

        if (this.namedTag.contains("Item")) {
            this.heldItem = NBTIO.getItemHelper(this.namedTag.getCompound("Item"));
        } else if (!this.namedTag.getBoolean("HandItemSet")) {
            // Vanilla: 25% of new spawns hold an ice ball; converted ones never do.
            this.heldItem = Utils.rand(1, 4) == 1 ? new ItemIceBall() : null;
        }
    }

    @Override
    public boolean entityBaseTick(int tickDiff) {
        boolean hasUpdate = super.entityBaseTick(tickDiff);

        if (this.rangedCooldown > 0) {
            this.rangedCooldown = Math.max(0, this.rangedCooldown - tickDiff);
        }

        // Refresh every tick: attackEntity no longer runs once the target is lost.
        Entity target = this.getTarget();
        if (target != null) {
            this.hadTarget = true;
            this.updateRangedMode(target);
        } else if (this.hadTarget) {
            this.hadTarget = false;
            this.updateRangedMode(null);
        }

        return hasUpdate;
    }

    @Override
    public void attackEntity(Entity target) {
        // A same-tick drowning conversion may close this entity.
        if (this.closed) {
            return;
        }

        double distanceSquared = target.distanceSquared(this);
        this.updateRangedMode(target);

        if (this.rangedMode) {
            if (this.rangedCooldown <= 0) {
                this.shoot(target);
                this.rangedCooldown = rangedDelay(distanceSquared, this.getServer().getDifficulty());
            }
            return;
        }

        if (this.attackDelay < MELEE_ATTACK_TICKS || distanceSquared > 1) {
            return;
        }

        this.attackDelay = 0;
        EnumMap<EntityDamageEvent.DamageModifier, Float> damage = new EnumMap<>(EntityDamageEvent.DamageModifier.class);
        damage.put(EntityDamageEvent.DamageModifier.BASE, (float) this.getDamage());

        if (target instanceof Player) {
            float points = 0;
            for (Item i : ((Player) target).getInventory().getArmorContents()) {
                points += this.getArmorPoints(i.getId());
            }

            damage.put(EntityDamageEvent.DamageModifier.ARMOR,
                    (float) (damage.getOrDefault(EntityDamageEvent.DamageModifier.ARMOR, 0f) - Math.floor(damage.getOrDefault(EntityDamageEvent.DamageModifier.BASE, 1f) * points * 0.04)));
        }

        if (target.attack(new EntityDamageByEntityEvent(this, target, EntityDamageEvent.DamageCause.ENTITY_ATTACK, damage))) {
            target.addEffect(Effect.getEffect(Effect.FREEZING).setDuration(FREEZING_TICKS_ON_MELEE),
                    EntityPotionEffectEvent.Cause.ATTACK);
        }
        this.playAttack();
    }

    /**
     * 25/9 平方距离滞回的远近战切换，仅持冰球可远程。
     * <p>
     * 25/9 squared-distance hysteresis; ranged mode needs an ice ball in hand.
     */
    private void updateRangedMode(Entity target) {
        double distanceSquared = target == null ? Double.MAX_VALUE : target.distanceSquared(this);

        boolean ranged;
        if (distanceSquared > MAX_RANGED_ATTACK_DISTANCE * MAX_RANGED_ATTACK_DISTANCE) {
            ranged = false;
        } else if (this.rangedMode) {
            ranged = distanceSquared >= MELEE_MODE_DISTANCE_SQR && this.heldItem instanceof ItemIceBall;
        } else {
            ranged = distanceSquared >= RANGED_MODE_DISTANCE_SQR && this.heldItem instanceof ItemIceBall;
        }

        if (ranged == this.rangedMode) {
            return;
        }

        this.rangedMode = ranged;
        this.setBooleanEntityProperty(RANGED_MODE_PROPERTY, ranged);
        // Property changes stay server-side; sync explicitly for client animations.
        this.sendData(this.getViewers().values().toArray(Player[]::new));
        if (ranged) {
            this.rangedCooldown = rangedDelay(distanceSquared, this.getServer().getDifficulty());
        }
    }

    private void shoot(Entity target) {
        double yawR = Math.toRadians(this.yaw);
        double pitchR = Math.toRadians(this.pitch);
        Location spawn = new Location(this.x - Math.sin(yawR) * Math.cos(pitchR) * 0.5,
                this.y + this.getHeight() * this.getScale() - 0.18,
                this.z + Math.cos(yawR) * Math.cos(pitchR) * 0.5, this.yaw, this.pitch, this.level);

        // Vanilla aims at a third of the target's height and compensates the drop.
        double dx = target.x - spawn.x;
        double dz = target.z - spawn.z;
        double dy = target.y + target.getHeight() / 3.0 - spawn.y;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        double shotYaw = -Math.atan2(dx, dz);
        double shotPitch = -Math.toDegrees(Math.atan2(dy + horizontal * TRAJECTORY_CORRECTION, horizontal));

        Entity entity = Entity.createEntity("IceBall", spawn, this);
        if (!(entity instanceof EntityProjectile projectile)) {
            return;
        }

        setProjectileMotion(projectile, shotPitch, shotYaw, Math.toRadians(shotPitch), RANGED_SHOOT_POWER);

        EntityShootBowEvent shootEvent = new EntityShootBowEvent(this, new ItemIceBall(), projectile, RANGED_SHOOT_POWER);
        this.server.getPluginManager().callEvent(shootEvent);

        // Plugins may swap the projectile; use the event's one or the shot is lost.
        EntityProjectile shot = shootEvent.getProjectile();
        if (shot == null) {
            projectile.close();
            return;
        }
        if (shootEvent.isCancelled()) {
            shot.close();
            return;
        }
        if (shot == projectile && shootEvent.getForce() != RANGED_SHOOT_POWER) {
            setProjectileMotion(shot, shotPitch, shotYaw, Math.toRadians(shotPitch), shootEvent.getForce());
        }

        ProjectileLaunchEvent launchEvent = new ProjectileLaunchEvent(shot);
        this.server.getPluginManager().callEvent(launchEvent);
        if (launchEvent.isCancelled()) {
            shot.close();
            return;
        }

        shot.spawnToAll();
        this.level.addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_ICE_BALL_THROW);
    }

    /**
     * 原版远程间隔按难度取 (min,max) 并随距离线性插值。
     * <p>
     * Vanilla ranged interval takes a per-difficulty (min,max) pair and lerps it by distance.
     */
    static int rangedDelay(double distanceSquared, int difficulty) {
        int min;
        int max;
        switch (difficulty) {
            case 1 -> {
                min = 60;
                max = 60;
            }
            case 3 -> {
                min = 15;
                max = 30;
            }
            default -> {
                min = 20;
                max = 40;
            }
        }
        double ratio = Math.min(1.0, Math.sqrt(distanceSquared) / MAX_RANGED_ATTACK_DISTANCE);
        return (int) Math.floor(min + ratio * (max - min));
    }

    @Override
    public Item[] getDrops() {
        if (this.isBaby()) {
            return Item.EMPTY_ARRAY;
        }

        List<Item> drops = new ArrayList<>();

        int rottenFlesh = Utils.rand(0, 2);
        if (rottenFlesh > 0) {
            drops.add(Item.get(Item.ROTTEN_FLESH, 0, rottenFlesh));
        }

        int iceBalls = Utils.rand(0, 3);
        if (iceBalls > 0) {
            Item iceBall = new ItemIceBall();
            iceBall.setCount(iceBalls);
            drops.add(iceBall);
        }

        // Vanilla equipment drop chance is 8.5%.
        if (this.heldItem != null && Utils.rand(1, 1000) <= 85) {
            drops.add(this.heldItem);
        }

        return drops.toArray(Item.EMPTY_ARRAY);
    }

    @Override
    public void spawnTo(Player player) {
        super.spawnTo(player);

        if (this.hasArmor()) {
            MobArmorEquipmentPacket packet = new MobArmorEquipmentPacket();
            packet.eid = this.getId();
            packet.slots = this.armor;
            player.dataPacket(packet);
        }

        if (this.heldItem != null) {
            MobEquipmentPacket packet = new MobEquipmentPacket();
            packet.eid = this.getId();
            packet.hotbarSlot = 0;
            packet.item = this.heldItem;
            player.dataPacket(packet);
        }
    }

    @Override
    public void saveNBT() {
        super.saveNBT();

        this.namedTag.putBoolean("HandItemSet", true); // Can be air but don't roll a new item next time
        if (this.heldItem != null) {
            this.namedTag.put("Item", NBTIO.putItemHelper(this.heldItem));
        }

        if (this.hasArmor()) {
            ListTag<CompoundTag> listTag = new ListTag<>("Armor");
            for (int slot = 0; slot < this.armor.length; slot++) {
                listTag.add(NBTIO.putItemHelper(this.armor[slot], slot));
            }
            this.namedTag.putList(listTag);
        }
    }

    @Override
    public boolean attack(EntityDamageEvent ev) {
        // BaseEntity.attack swallows the return value; judge by the health change.
        float healthBefore = this.getHealth();
        float absorptionBefore = this.getAbsorption();
        boolean damaged = super.attack(ev)
                && !ev.isCancelled()
                && (this.getHealth() < healthBefore || this.getAbsorption() < absorptionBefore);

        // Convert only on landed, non-lethal drowning damage.
        if (damaged && this.getHealth() > 0 && ev.getCause() == EntityDamageEvent.DamageCause.DROWNING) {
            CreatureSpawnEvent cse = new CreatureSpawnEvent(EntityZombie.NETWORK_ID, this, CreatureSpawnEvent.SpawnReason.DROWNED, this);
            level.getServer().getPluginManager().callEvent(cse);

            if (!cse.isCancelled()) {
                CompoundTag nbt = Entity.getDefaultNBT(this);
                Entity ent = Entity.createEntity("Zombie", this.chunk, nbt);
                if (ent != null) {
                    ent.setHealth(this.getHealth());
                    this.close();
                    ent.spawnToAll();
                    this.level.addLevelSoundEvent(this, LevelSoundEventPacket.SOUND_CONVERT_TO_ZOMBIE);
                }
            }
        }

        return damaged;
    }

    private boolean hasArmor() {
        return this.armor != null && this.armor.length == 4;
    }

    private void loadArmor() {
        if (!(this.namedTag.get("Armor") instanceof ListTag)) {
            return;
        }

        Item[] loaded = new Item[4];
        ListTag<CompoundTag> listTag = this.namedTag.getList("Armor", CompoundTag.class);
        int index = 0;
        for (CompoundTag item : listTag.getAll()) {
            // Older worlds store armor in list order without a Slot tag.
            int slot = item.contains("Slot") ? item.getByte("Slot") : index;
            index++;
            if (slot >= 0 && slot < loaded.length && loaded[slot] == null) {
                loaded[slot] = NBTIO.getItemHelper(item);
            }
        }
        for (int i = 0; i < loaded.length; i++) {
            if (loaded[i] == null) {
                loaded[i] = Item.AIR_ITEM;
            }
        }
        this.armor = loaded;
    }
}
