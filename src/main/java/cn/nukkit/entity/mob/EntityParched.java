package cn.nukkit.entity.mob;

import cn.nukkit.Player;
import cn.nukkit.entity.EntitySmite;
import cn.nukkit.event.entity.EntityDamageByEntityEvent;
import cn.nukkit.item.Item;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.FloatTag;
import cn.nukkit.utils.Utils;

import java.util.ArrayList;
import java.util.List;

/**
 * 干尸骷髅，骷髅的沙漠变种，使用弓攻击并掉落弱化之箭。
 * <p>
 * The Parched, a desert skeleton variant that shoots bows and drops arrows of weakness.
 * <p>
 * 改编自 PowerNukkitX（<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>）。
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>).
 */
public class EntityParched extends EntitySkeleton implements EntitySmite {

    public static final int NETWORK_ID = 151;

    // 存档生命值，0 表示新实体；BaseEntity 构造器会在 initEntity 后补满生命。
    // Saved health, zero for a new entity; BaseEntity's constructor heals to full after initEntity.
    private float savedHealth;

    public EntityParched(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);

        if (this.savedHealth >= 1) {
            this.setHealth(this.savedHealth);
        }
    }

    @Override
    public int getNetworkId() {
        return NETWORK_ID;
    }

    @Override
    public void initEntity() {
        // EntityLiving 会为新实体补写父类的最大生命值，需在 super 之前判断是否已有存档生命。
        // EntityLiving fills in the superclass maximum for new entities, so check for a saved value first.
        boolean hasSavedHealth = this.namedTag.get("Health") instanceof FloatTag || this.namedTag.contains("HealF");

        super.initEntity();
        this.setMaxHealth(16);

        if (hasSavedHealth) {
            this.savedHealth = this.getHealth();
        } else {
            this.setHealth(16);
        }
    }

    @Override
    public String getName() {
        return this.hasCustomName() ? this.getNameTag() : "Parched";
    }

    @Override
    public Item[] getDrops() {
        List<Item> drops = new ArrayList<>();

        int bones = Utils.rand(0, 2);
        if (bones > 0) {
            drops.add(Item.get(Item.BONE, 0, bones));
        }

        int arrows = Utils.rand(0, 2);
        if (arrows > 0) {
            drops.add(Item.get(Item.ARROW, 0, arrows));
        }

        if (this.lastDamageCause instanceof EntityDamageByEntityEvent event && event.getDamager() instanceof Player) {
            int weaknessArrows = Utils.rand(0, 2);
            if (weaknessArrows > 0) {
                drops.add(Item.get(Item.ARROW, 35, weaknessArrows));
            }
        }

        if (Utils.rand(0, 99) < 25) {
            Item bow = Item.get(Item.BOW);
            int maxDurability = bow.getMaxDurability();
            bow.setDamage(Utils.rand((int) (maxDurability * 0.2), (int) (maxDurability * 0.6)));
            drops.add(bow);
        }

        return drops.toArray(Item.EMPTY_ARRAY);
    }
}
