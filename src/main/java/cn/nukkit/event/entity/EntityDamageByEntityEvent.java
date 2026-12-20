package cn.nukkit.event.entity;

import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityLiving;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.math.Vector3;
import cn.nukkit.potion.Effect;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public class EntityDamageByEntityEvent extends EntityDamageEvent {

    private final Entity damager;
    private Vector3 hitPosition;

    /** 投射物的世界坐标或客户端报告的近战命中点，可能缺失。<p>Optional world-space projectile impact or client-reported melee hit. */
    @Nullable
    public Vector3 getHitPosition() {
        return hitPosition;
    }

    public void setHitPosition(@Nullable Vector3 hitPosition) {
        this.hitPosition = hitPosition;
    }

    private float knockBack;

    private Enchantment[] enchantments;
    private boolean automaticCriticalHitAllowed = true;

    public EntityDamageByEntityEvent(Entity damager, Entity entity, DamageCause cause, float damage) {
        this(damager, entity, cause, damage, (float) EntityLiving.DEFAULT_KNOCKBACK);
    }

    public EntityDamageByEntityEvent(Entity damager, Entity entity, DamageCause cause, Map<DamageModifier, Float> modifiers) {
        this(damager, entity, cause, modifiers, (float) EntityLiving.DEFAULT_KNOCKBACK);
    }

    public EntityDamageByEntityEvent(Entity damager, Entity entity, DamageCause cause, float damage, float knockBack) {
        super(entity, cause, damage);
        this.damager = damager;
        this.knockBack = knockBack;

        if (cause == DamageCause.ENTITY_ATTACK) {
            this.addAttackerModifiers(damager);
        }
    }

    public EntityDamageByEntityEvent(Entity damager, Entity entity, DamageCause cause, Map<DamageModifier, Float> modifiers, float knockBack) {
        this(damager, entity, cause, modifiers, knockBack, Enchantment.EMPTY_ARRAY);
    }

    public EntityDamageByEntityEvent(Entity damager, Entity entity, DamageCause cause, Map<DamageModifier, Float> modifiers, float knockBack, Enchantment[] enchantments) {
        this(damager, entity, cause, modifiers, knockBack, enchantments, true);
    }

    @ApiStatus.Internal
    public EntityDamageByEntityEvent(Entity damager, Entity entity, DamageCause cause, Map<DamageModifier, Float> modifiers,
                                     float knockBack, Enchantment[] enchantments, boolean applyAttackerModifiers) {
        super(entity, cause, modifiers);
        this.damager = damager;
        this.knockBack = knockBack;
        this.enchantments = enchantments;

        if (applyAttackerModifiers && cause == DamageCause.ENTITY_ATTACK) {
            this.addAttackerModifiers(damager);
        }
    }

    protected void addAttackerModifiers(Entity damager) {
        if (damager.hasEffect(Effect.STRENGTH)) {
            this.setDamage((float) (this.getDamage(DamageModifier.BASE) * 0.3 * (damager.getEffect(Effect.STRENGTH).getAmplifier() + 1)), DamageModifier.STRENGTH);
        }

        if (damager.hasEffect(Effect.WEAKNESS)) {
            this.setDamage(-(float) (this.getDamage(DamageModifier.BASE) * 0.2 * (damager.getEffect(Effect.WEAKNESS).getAmplifier() + 1)), DamageModifier.WEAKNESS);
        }
    }

    public Entity getDamager() {
        return damager;
    }

    public float getKnockBack() {
        return knockBack;
    }

    public void setKnockBack(float knockBack) {
        this.knockBack = knockBack;
    }

    @ApiStatus.Internal
    public boolean isAutomaticCriticalHitAllowed() {
        return this.automaticCriticalHitAllowed;
    }

    @ApiStatus.Internal
    public void setAutomaticCriticalHitAllowed(boolean allowed) {
        this.automaticCriticalHitAllowed = allowed;
    }

    public Enchantment[] getWeaponEnchantments() {
        return enchantments;
    }
}
