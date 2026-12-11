package cn.nukkit.entity.passive;

import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.FloatTag;

/**
 * 流浪商人的羊驼，与普通羊驼共用模型但拥有独立网络 ID。
 * <p>
 * The wandering trader's llama; shares the llama model but has its own network id.
 */
public class EntityTraderLlama extends EntityLlama {

    public static final int NETWORK_ID = 157;

    // 存档生命值，0 表示新实体；BaseEntity 构造器会在 initEntity 后补满生命。
    // Saved health, zero for a new entity; BaseEntity's constructor heals to full after initEntity.
    private float savedHealth;

    public EntityTraderLlama(FullChunk chunk, CompoundTag nbt) {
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
        this.setMaxHealth(20);

        if (hasSavedHealth) {
            this.savedHealth = this.getHealth();
        } else {
            this.setHealth(20);
        }
    }

    @Override
    public String getName() {
        return this.hasCustomName() ? this.getNameTag() : "Trader Llama";
    }
}
