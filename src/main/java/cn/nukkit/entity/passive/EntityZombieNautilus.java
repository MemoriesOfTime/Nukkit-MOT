package cn.nukkit.entity.passive;

import cn.nukkit.Player;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityCreature;
import cn.nukkit.entity.EntitySmite;
import cn.nukkit.entity.mob.EntitySwimmingMob;
import cn.nukkit.event.entity.EntityDamageByEntityEvent;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.item.Item;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.Utils;

/**
 * 僵尸鹦鹉螺，鹦鹉螺的亡灵敌对变种，会主动攻击水中的玩家。
 * <p>
 * The Zombie Nautilus, an undead hostile Nautilus variant that hunts players in water.
 */
public class EntityZombieNautilus extends EntitySwimmingMob implements EntitySmite {

    public static final int NETWORK_ID = 150;

    private int attackTicks;

    public EntityZombieNautilus(FullChunk chunk, CompoundTag nbt) {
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
    public void initEntity() {
        this.setMaxHealth(20);

        super.initEntity();

        this.setDamage(new int[]{0, 3, 4, 5});
    }

    @Override
    public boolean targetOption(EntityCreature creature, double distance) {
        if (creature instanceof Player player) {
            return !player.closed && player.spawned && player.isAlive()
                    && (player.isSurvival() || player.isAdventure()) && distance <= 100;
        }
        return false;
    }

    @Override
    public boolean isFriendly() {
        return false;
    }

    @Override
    public void attackEntity(Entity entity) {
        if (++this.attackTicks < 20) {
            return;
        }
        this.attackTicks = 0;

        if (this.distanceSquared(entity) > 4) {
            return;
        }

        entity.attack(new EntityDamageByEntityEvent(this, entity,
                EntityDamageEvent.DamageCause.ENTITY_ATTACK, this.getDamage()));
    }

    @Override
    public Item[] getDrops() {
        int rottenFlesh = Utils.rand(0, 3);
        if (rottenFlesh > 0) {
            return new Item[]{Item.get(Item.ROTTEN_FLESH, 0, rottenFlesh)};
        }
        return Item.EMPTY_ARRAY;
    }

    @Override
    public int getKillExperience() {
        return Utils.rand(1, 3);
    }

    @Override
    public String getName() {
        return this.hasCustomName() ? this.getNameTag() : "Zombie Nautilus";
    }
}
