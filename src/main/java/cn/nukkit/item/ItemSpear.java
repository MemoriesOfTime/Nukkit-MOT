package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityLiving;
import cn.nukkit.event.entity.EntityDamageByEntityEvent;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.event.player.PlayerSpearLungeEvent;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.Level;
import cn.nukkit.level.Sound;
import cn.nukkit.level.particle.ItemBreakParticle;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.utils.Utils;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import org.jetbrains.annotations.ApiStatus;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Base implementation for the 1.21.130 spear family.
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>).
 */
public abstract class ItemSpear extends StringItemToolBase {

    private static final double STAB_DISTANCE = 5.0;
    private static final double MINIMUM_TARGET_DOT = 0.82;
    private static final int MINIMUM_LUNGE_FOOD = 6;
    private static final int BASE_LUNGE_EXHAUSTION = 4;
    private static final float LUNGE_JAB_DAMAGE_PER_LEVEL = 1.5f;
    /**
     * Vanilla {@code kinetic_weapon.damage_conditions.min_relative_speed}, the same for every
     * spear: how fast, in blocks per second, the spear has to close in on its target to hurt it.
     */
    private static final double CHARGE_MIN_RELATIVE_SPEED = 4.6;
    private static final int CHARGE_CONTACT_COOLDOWN_TICKS = 10;

    protected ItemSpear(String namespaceId, String name) {
        super(namespaceId, name);
    }

    @Override
    public boolean isSpear() {
        return true;
    }

    @Override
    public boolean onClickAir(Player player, Vector3 directionVector) {
        int sound = this.getUseSound();
        if (sound > 0) {
            player.getLevel().addLevelSoundEvent(player, sound);
        }
        return true;
    }

    @Override
    public boolean canRelease() {
        return true;
    }

    @Override
    public boolean onUse(Player player, int ticksUsed) {
        return this.onRelease(player, ticksUsed);
    }

    @Override
    public boolean onRelease(Player player, int ticksUsed) {
        return true;
    }

    @ApiStatus.Internal
    public enum ChargeTickResult {
        NO_HIT, HIT, DURABILITY_UPDATED
    }

    @ApiStatus.Internal
    public ChargeTickResult onChargeTick(Player player, int ticksUsed, Long2IntMap lastContactTicks) {
        if (this.getDamage() >= this.getMaxDurability()
                || !isChargeInWindow(ticksUsed, this.getChargeDelayTicks(), this.getChargeDamageTicks())) {
            return ChargeTickResult.NO_HIT;
        }
        PlayerInventory inventory = player.getInventory();
        long revision = inventory.getHeldItemRevision();
        int startTick = player.getStartActionTick();
        Level level = player.getLevel();
        if (!this.chargeStab(player, ticksUsed, lastContactTicks)) {
            return ChargeTickResult.NO_HIT;
        }

        if (player.isUsingItem() && player.getStartActionTick() == startTick && player.getLevel() == level
                && player.getInventory() == inventory && inventory.getHeldItemRevision() == revision) {
            level.addLevelSoundEvent(player, this.getHitSound());
            if (this.damageSpear(player, revision)) {
                return ChargeTickResult.DURABILITY_UPDATED;
            }
        }
        return ChargeTickResult.HIT;
    }

    /**
     * 攻击键戳刺（{@code USE_ITEM_ACTION_USE_AS_ATTACK}，1.21.110+ 客户端）；Lunge 附魔只随戳刺突进。
     * <p>
     * Jab through the attack button; vanilla Lunge ({@code minecraft:post_piercing_attack})
     * rides every jab, hit or miss. A jab that hits wears the spear down like any melee hit.
     *
     * @return whether the jab hit a target
     */
    public boolean onJab(Player player) {
        if (this.getDamage() >= this.getMaxDurability()) {
            return false;
        }
        boolean hit = this.stab(player);
        this.applyLunge(player);
        if (!hit) {
            return false;
        }
        this.damageSpear(player);
        return true;
    }

    /**
     * Swing cool down of the jab in ticks, from the vanilla {@code minecraft:cooldown} of each
     * spear (0.65 s wooden … 1.15 s netherite, Mojang/bedrock-samples).
     */
    public int getJabCooldownTicks() {
        return switch (this.getTier()) {
            case TIER_WOODEN -> 13;
            case TIER_STONE -> 15;
            case TIER_COPPER -> 17;
            case TIER_DIAMOND -> 21;
            case TIER_NETHERITE -> 23;
            default -> 19;
        };
    }

    /**
     * Warm-up of the charge in ticks: vanilla {@code kinetic_weapon.delay} of each spear
     * (15 wooden … 8 netherite, Mojang/bedrock-samples).
     */
    public int getChargeDelayTicks() {
        return switch (this.getTier()) {
            case TIER_WOODEN -> 15;
            case TIER_STONE, TIER_GOLD -> 14;
            case TIER_COPPER -> 13;
            case TIER_DIAMOND -> 10;
            case TIER_NETHERITE -> 8;
            default -> 12;
        };
    }

    /**
     * How long after the warm-up the charge still hurts, in ticks: vanilla
     * {@code kinetic_weapon.damage_conditions.max_duration} (300 wooden … 175 netherite).
     */
    public int getChargeDamageTicks() {
        return switch (this.getTier()) {
            case TIER_WOODEN -> 300;
            case TIER_STONE, TIER_GOLD -> 275;
            case TIER_COPPER -> 250;
            case TIER_DIAMOND -> 200;
            case TIER_NETHERITE -> 175;
            default -> 225;
        };
    }

    static boolean isChargeInWindow(int ticksUsed, int delayTicks, int damageTicks) {
        return ticksUsed >= delayTicks && ticksUsed <= delayTicks + damageTicks;
    }

    /**
     * Closing speed in blocks per second along the attacker's look: the attacker's own speed
     * towards where he looks minus the target's speed in the same direction (vanilla
     * {@code min_relative_speed} compares this value).
     */
    static double relativeChargeSpeed(Vector3 attackerVelocity, Vector3 targetVelocity, Vector3 look) {
        return (attackerVelocity.dot(look) - targetVelocity.dot(look)) * 20.0;
    }

    static boolean isChargeFastEnough(double relativeSpeed) {
        return relativeSpeed >= CHARGE_MIN_RELATIVE_SPEED;
    }

    /** {@code minecraft:kinetic_weapon.damage_multiplier} from Mojang's Bedrock item definitions. */
    private double getChargeDamageMultiplier() {
        return switch (this.getTier()) {
            case TIER_WOODEN, TIER_GOLD -> 0.7;
            case TIER_STONE, TIER_COPPER -> 0.82;
            case TIER_DIAMOND -> 1.075;
            case TIER_NETHERITE -> 1.2;
            default -> 0.95;
        };
    }

    @Override
    public boolean useOn(Entity entity) {
        if (this.isUnbreakable() || this.noDamageOnAttack() || this.isDurabilitySavedByUnbreaking()) {
            return true;
        }

        this.meta++;
        return true;
    }

    boolean stab(Player player) {
        EntityLiving target = this.findStabTarget(player, living -> true);
        return target != null && this.strike(player, target, this.getAttackDamage(), false);
    }

    /**
     * The charge strike: the same target search and damage event as the jab, but only against a
     * target the spear closes in on at least {@value #CHARGE_MIN_RELATIVE_SPEED} blocks per second.
     */
    boolean chargeStab(Player player, int ticksUsed, Long2IntMap lastContactTicks) {
        Vector3 velocity = player.getRecentVelocity();
        Vector3 look = player.getDirectionVector().normalize();
        EntityLiving target = this.findStabTarget(player, living -> {
            int lastContactTick = lastContactTicks.getOrDefault(living.getId(), -CHARGE_CONTACT_COOLDOWN_TICKS);
            if (ticksUsed - lastContactTick < CHARGE_CONTACT_COOLDOWN_TICKS) {
                return false;
            }
            return isChargeFastEnough(relativeChargeSpeed(velocity, living, look));
        });
        if (target == null) {
            return false;
        }
        lastContactTicks.put(target.getId(), ticksUsed);
        double closingSpeed = relativeChargeSpeed(velocity, target, look);
        float damage = (float) Math.ceil(closingSpeed * this.getChargeDamageMultiplier());
        return this.strike(player, target, damage, true);
    }

    private static double relativeChargeSpeed(Vector3 attackerVelocity, EntityLiving target, Vector3 look) {
        Vector3 targetVelocity = target instanceof Player player
                ? player.getRecentVelocity()
                : new Vector3(target.motionX, target.motionY, target.motionZ);
        return relativeChargeSpeed(attackerVelocity, targetVelocity, look);
    }

    private boolean strike(Player player, EntityLiving target, float baseDamage, boolean charge) {
        Enchantment[] enchantments = this.getEnchantments();
        double enchantmentDamage = 0;
        for (Enchantment enchantment : enchantments) {
            enchantmentDamage += enchantment.getDamageBonus(target, player);
        }
        float damage = baseDamage + (float) Math.floor(enchantmentDamage);
        if (!charge) {
            damage += this.getEnchantmentLevel(Enchantment.ID_LUNGE) * LUNGE_JAB_DAMAGE_PER_LEVEL;
        }
        Map<EntityDamageEvent.DamageModifier, Float> modifiers = new EnumMap<>(EntityDamageEvent.DamageModifier.class);
        modifiers.put(EntityDamageEvent.DamageModifier.BASE, damage);

        float knockBack = 0.3f;
        Enchantment knockBackEnchantment = this.getEnchantment(Enchantment.ID_KNOCKBACK);
        if (knockBackEnchantment != null) {
            knockBack += knockBackEnchantment.getLevel() * 0.1f;
        }

        EntityDamageByEntityEvent event = new EntityDamageByEntityEvent(player, target,
                EntityDamageEvent.DamageCause.ENTITY_ATTACK, modifiers, knockBack, enchantments, !charge);
        event.setAutomaticCriticalHitAllowed(false);
        if (!this.prepareStabAttack(player, target, event)) {
            return false;
        }
        if (!target.attack(event)) {
            return false;
        }

        for (Enchantment enchantment : enchantments) {
            enchantment.doPostAttack(player, target);
        }
        return true;
    }

    boolean prepareStabAttack(Player player, EntityLiving target, EntityDamageByEntityEvent event) {
        if (target instanceof Player targetPlayer) {
            if ((targetPlayer.gamemode & 0x01) > 0) {
                return false;
            }
            if (!player.getServer().pvpEnabled) {
                return false;
            }
        }

        if (player.isSpectator()) {
            event.setCancelled();
        }
        if (target instanceof Player && !player.getLevel().getGameRules().getBoolean(GameRule.PVP)) {
            event.setCancelled();
        }
        return true;
    }

    private EntityLiving findStabTarget(Player player, Predicate<EntityLiving> eligible) {
        Vector3 eye = player.add(0, player.getEyeHeight(), 0);
        Vector3 direction = player.getDirectionVector().normalize();
        AxisAlignedBB searchBox = player.getBoundingBox().grow(STAB_DISTANCE, 2.0, STAB_DISTANCE);

        EntityLiving bestTarget = null;
        double bestScore = Double.NEGATIVE_INFINITY;

        for (Entity entity : player.getLevel().getNearbyEntities(searchBox, player)) {
            if (!(entity instanceof EntityLiving living) || !living.isAlive() || !eligible.test(living)) {
                continue;
            }

            Vector3 targetPos = living.add(0, living.getHeight() * 0.5, 0);
            double distance = eye.distance(targetPos);
            if (distance > STAB_DISTANCE) {
                continue;
            }

            Vector3 toTarget = targetPos.subtract(eye).normalize();
            double dot = direction.dot(toTarget);
            if (dot < MINIMUM_TARGET_DOT) {
                continue;
            }
            if (!this.hasClearStabLine(player, eye, targetPos, distance)) {
                continue;
            }

            double score = dot - distance / STAB_DISTANCE * 0.1;
            if (score > bestScore) {
                bestScore = score;
                bestTarget = living;
            }
        }

        return bestTarget;
    }

    private boolean hasClearStabLine(Player player, Vector3 eye, Vector3 targetPos, double distance) {
        Vector3 toTarget = targetPos.subtract(eye);
        if (toTarget.lengthSquared() <= 0) {
            return true;
        }

        Vector3 direction = toTarget.normalize();
        for (double travelled = 0; travelled <= distance; travelled += 0.25) {
            Vector3 checkPos = eye.add(direction.multiply(travelled));
            Block block = player.getLevel().getBlock(checkPos);
            if (!block.canPassThrough()) {
                return false;
            }
        }

        return true;
    }

    private void applyLunge(Player player) {
        int lungeLevel = this.getEnchantmentLevel(Enchantment.ID_LUNGE);
        if (lungeLevel <= 0 || player.isGliding() || player.isSwimming() || player.isInsideOfWater()) {
            return;
        }
        if ((player.isSurvival() || player.isAdventure()) && player.getFoodData().getLevel() < MINIMUM_LUNGE_FOOD) {
            return;
        }

        Vector3 direction = player.getDirectionVector();
        direction.y = 0;
        if (direction.lengthSquared() <= 0) {
            return;
        }

        direction = direction.normalize().multiply(0.5 + lungeLevel * 0.4);
        // The jab has already been resolved. Only the impulse is cancellable here; the jab
        // and its damage stay.
        PlayerSpearLungeEvent event = new PlayerSpearLungeEvent(player, this);
        player.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return;
        }
        player.setMotion(player.getMotion().add(direction));
        player.getLevel().addSound(player, Sound.ITEM_SPEAR_LUNGE);
        if (player.isSurvival() || player.isAdventure()) {
            player.getFoodData().addBedrockExhaustion(BASE_LUNGE_EXHAUSTION * lungeLevel);
        }
    }

    void damageSpear(Player player) {
        this.damageSpear(player, -1);
    }

    private boolean damageSpear(Player player, long heldRevision) {
        if (player.isCreative()) {
            return false;
        }

        int damageBefore = this.getDamage();
        this.useOn((Entity) null);
        if (damageBefore == this.getDamage()) {
            return false;
        }
        PlayerInventory inventory = player.getInventory();
        boolean broken = this.getDamage() >= this.getMaxDurability();
        if (!broken && !this.isSameHeldItem(inventory.getItemInHandFast())) {
            return false;
        }

        Item replacement = broken ? Item.get(Item.AIR) : this;
        boolean updated = heldRevision < 0 ? inventory.setItemInHand(replacement)
                : inventory.setItemInHandIfUnchanged(replacement, heldRevision);
        if (broken && updated) {
            player.getLevel().addSoundToViewers(player, Sound.RANDOM_BREAK);
            player.getLevel().addParticle(new ItemBreakParticle(player, this));
        }
        return updated;
    }

    private boolean isSameHeldItem(Item heldItem) {
        return heldItem instanceof StringItem stringItem && stringItem.getNamespaceId().equals(this.getNamespaceId());
    }

    private boolean isDurabilitySavedByUnbreaking() {
        if (!this.hasEnchantments()) {
            return false;
        }

        Enchantment durability = this.getEnchantment(Enchantment.ID_DURABILITY);
        return durability != null && durability.getLevel() > 0
                && (100 / (durability.getLevel() + 1)) <= Utils.random.nextInt(100);
    }

    private int getHitSound() {
        return this.getTier() == TIER_WOODEN
                ? LevelSoundEventPacket.SOUND_WOODEN_SPEAR_ATTACK_HIT
                : LevelSoundEventPacket.SOUND_SPEAR_ATTACK_HIT;
    }

    private int getUseSound() {
        return this.getTier() == TIER_WOODEN
                ? LevelSoundEventPacket.SOUND_WOODEN_SPEAR_USE
                : LevelSoundEventPacket.SOUND_SPEAR_USE;
    }

    @Override
    public boolean isSupportedOn(GameVersion protocolId) {
        return protocolId.getProtocol() >= ProtocolInfo.v1_21_130_28;
    }
}
