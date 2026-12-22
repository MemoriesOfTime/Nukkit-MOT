package cn.nukkit.entity;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.block.*;
import cn.nukkit.entity.data.EntityMovementSpeedModifier;
import cn.nukkit.entity.mob.EntityDrowned;
import cn.nukkit.entity.mob.EntityWolf;
import cn.nukkit.entity.passive.EntityIronGolem;
import cn.nukkit.entity.passive.EntitySkeletonHorse;
import cn.nukkit.entity.projectile.EntityProjectile;
import cn.nukkit.entity.weather.EntityWeather;
import cn.nukkit.event.entity.*;
import cn.nukkit.event.entity.EntityDamageEvent.DamageCause;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemTurtleShell;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.lang.TranslationContainer;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.Level;
import cn.nukkit.level.Sound;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.anvil.Chunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.NukkitMath;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.FloatTag;
import cn.nukkit.network.protocol.EntityEventPacket;
import cn.nukkit.network.protocol.TextPacket;
import cn.nukkit.potion.Effect;
import cn.nukkit.utils.BlockIterator;

import java.util.*;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public abstract class EntityLiving extends Entity implements EntityDamageable {

    // 保留插件的气泡柱、眼高和药效回调顺序。
    // Keep the order of bubble, eye height and effect callbacks for plugins.
    private static final ClassValue<Boolean> PRESERVE_BUBBLE_PROBE_ORDER = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                return type.getClassLoader() != Entity.class.getClassLoader()
                        || type.getMethod("isInsideBubbleColumn").getDeclaringClass() != Entity.class
                        || type.getMethod("hasEffect", int.class).getDeclaringClass() != Entity.class;
            } catch (NoSuchMethodException | SecurityException | LinkageError unavailable) {
                return true;
            }
        }
    };

    private SimpleAxisAlignedBB rideableScanBox;

    public EntityLiving(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
        // Players defer initEntity until login; mobs have already loaded their effects in super.
        this.initializeMovementState();
    }

    @Override
    public float getGravity() {
        return 0.08f;
    }

    @Override
    protected float getDrag() {
        return 0.02f;
    }

    protected int attackTime = 0;
    protected int knockBackTime = 0;

    protected float movementSpeed;

    protected int turtleTicks = 0;

    private boolean inPowderSnow;

    private boolean blocking = false;

    protected final boolean isDrowned = this instanceof EntityDrowned;

    private Map<String, EntityMovementSpeedModifier> movementSpeedModifiers;

    private void initializeMovementState() {
        if (this.movementSpeedModifiers == null) {
            this.movementSpeedModifiers = new HashMap<>();
            this.movementSpeed = 0.1f;
        }
    }

    @Override
    protected void initEntity() {
        // Entity's constructor loads ActiveEffects through this virtual method, before field
        // initializers would run. Initialize both values here and never overwrite the loaded speed.
        this.initializeMovementState();
        super.initEntity();

        if (this.namedTag.contains("HealF")) {
            this.namedTag.putFloat("Health", this.namedTag.getShort("HealF"));
            this.namedTag.remove("HealF");
        }

        if (!(this.namedTag.get("Health") instanceof FloatTag)) {
            this.namedTag.putFloat("Health", this.getMaxHealth());
        }

        this.health = this.namedTag.getFloat("Health");
    }

    @Override
    public void setHealth(float health) {
        boolean wasAlive = this.isAlive();
        super.setHealth(health);
        if (this.isAlive() && !wasAlive) {
            EntityEventPacket pk = new EntityEventPacket();
            pk.eid = this.getId();
            pk.event = EntityEventPacket.RESPAWN;
            Server.broadcastPacket(this.hasSpawned.values(), pk);
        }
    }

    @Override
    public void saveNBT() {
        super.saveNBT();

        this.namedTag.putFloat("Health", this.getHealth());
    }

    public boolean hasLineOfSight(Entity entity) {
        return true;
    }

    public void collidingWith(Entity ent) {
        ent.applyEntityCollision(this);
    }

    @Override
    public boolean canBeAffected(int effectId) {
        return !(this instanceof EntitySmite)
                || effectId != Effect.REGENERATION && effectId != Effect.POISON && effectId != Effect.FREEZING;
    }

    /** Prepare the hurt-window difference before armor, resistance and absorption. */
    protected static boolean applyAttackCooldown(EntityLiving target, EntityDamageEvent source) {
        if (target.noDamageTicks > 0) {
            return false;
        }
        EntityDamageEvent previous = target.getLastDamageCause();
        if (target.attackTime > 0 && previous != null) {
            // Keep the raw BASE ceiling: plugin balance must not make equal hits stronger.
            if (previous.getDamage() >= source.getDamage()) {
                return false;
            }
            // HumanType and Living both call this; never reduce a prepared event twice.
            // The ceiling check above also rejects replay of an already accepted event.
            if (!source.isApplicable(EntityDamageEvent.DamageModifier.PREVIOUS_DAMAGE_COOLDOWN)) {
                source.setDamage(-previous.getDamage(), EntityDamageEvent.DamageModifier.PREVIOUS_DAMAGE_COOLDOWN);
                if (source.getDamage() > 0) {
                    float ratio = (source.getDamage() - previous.getDamage()) / source.getDamage();
                    // Attacker potion budgets were computed from the full BASE in the
                    // constructor. Pay their share of this difference, not the full budget.
                    if (source.isApplicable(EntityDamageEvent.DamageModifier.STRENGTH)) {
                        source.setDamage(source.getDamage(EntityDamageEvent.DamageModifier.STRENGTH) * ratio,
                                EntityDamageEvent.DamageModifier.STRENGTH);
                    }
                    if (source.isApplicable(EntityDamageEvent.DamageModifier.WEAKNESS)) {
                        source.setDamage(source.getDamage(EntityDamageEvent.DamageModifier.WEAKNESS) * ratio,
                                EntityDamageEvent.DamageModifier.WEAKNESS);
                    }
                    if (source.isApplicable(EntityDamageEvent.DamageModifier.RESISTANCE)
                            && !Server.getInstance().getServerConfig().gameFeatureSettings().vanillaArmorReduction()) {
                        // Legacy keeps the constructor's resistance budget. Scale it once;
                        // vanilla mode recalculates resistance after target armor instead.
                        source.setDamage(source.getDamage(EntityDamageEvent.DamageModifier.RESISTANCE) * ratio,
                                EntityDamageEvent.DamageModifier.RESISTANCE);
                    }
                }
            }
        }
        return true;
    }

    @Override
    public boolean attack(EntityDamageEvent source) {
        if (!applyAttackCooldown(this, source)) {
            return false;
        }
        boolean supplement = source.isApplicable(EntityDamageEvent.DamageModifier.PREVIOUS_DAMAGE_COOLDOWN);

        if (this.blockedByShield(source)) {
            return false;
        }

        this.applyCriticalHitModifier(source);

        if (super.attack(source)) {
            if (source instanceof EntityDamageByEntityEvent) {
                Entity damager = ((EntityDamageByEntityEvent) source).getDamager();
                if (source instanceof EntityDamageByChildEntityEvent) {
                    damager = ((EntityDamageByChildEntityEvent) source).getChild();
                }

                if (damager.isOnFire() && !(damager instanceof Player)) {
                    this.setOnFire(this.server.getDifficulty() << 1);
                }

                double deltaX = this.x - damager.x;
                double deltaZ = this.z - damager.z;
                if (!supplement) {
                    this.knockBack(damager, source.getDamage(), deltaX, deltaZ, ((EntityDamageByEntityEvent) source).getKnockBack());
                }
            }

            if (!supplement || this.getHealth() < 1) {
                EntityEventPacket pk = new EntityEventPacket();
                pk.eid = this.getId();
                pk.event = this.getHealth() < 1 ? EntityEventPacket.DEATH_ANIMATION : EntityEventPacket.HURT_ANIMATION;
                Server.broadcastPacket(this.hasSpawned.values(), pk);
            }

            if (!supplement) {
                this.attackTime = source.getAttackCooldown();
            }
            this.scheduleUpdate();
            return true;
        } else {
            return false;
        }
    }

    protected boolean blockedByShield(EntityDamageEvent source) {
        if (!this.isBlocking()) {
            return false;
        }

        Entity damager = source instanceof EntityDamageByChildEntityEvent ? ((EntityDamageByChildEntityEvent) source).getChild() : source instanceof EntityDamageByEntityEvent ? ((EntityDamageByEntityEvent) source).getDamager() : null;
        if (damager == null || damager instanceof EntityWeather) {
            return false;
        }

        Vector3 entityPos = damager.getPosition();
        Vector3 direction = this.getDirectionVector();
        Vector3 normalizedVector = this.getPosition().subtract(entityPos).normalize();
        boolean blocked = (normalizedVector.x * direction.x) + (normalizedVector.z * direction.z) < 0.0;
        boolean knockBack = !(damager instanceof EntityProjectile);
        EntityDamageBlockedEvent event = new EntityDamageBlockedEvent(this, damager, source, knockBack, true);
        if (!blocked || !source.canBeReducedByArmor() || damager instanceof EntityProjectile && ((EntityProjectile) damager).piercing > 0) {
            event.setCancelled();
        }

        getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return false;
        }

        if (event.getKnockBackAttacker() && damager instanceof EntityLiving) {
            double deltaX = damager.getX() - this.getX();
            double deltaZ = damager.getZ() - this.getZ();
            ((EntityLiving) damager).attackTime = source.getAttackCooldown();
            ((EntityLiving) damager).knockBack(this, 0, deltaX, deltaZ, 0.25);
        }

        onBlock(damager, source, event.getAnimation());
        return true;
    }

    protected void onBlock(Entity entity, EntityDamageEvent event, boolean animate) {
        if (animate) {
            this.getLevel().addSoundToViewers(this, Sound.ITEM_SHIELD_BLOCK);
        }
    }

    public void knockBack(Entity attacker, double damage, double x, double z) {
        this.knockBack(attacker, damage, x, z, 0.3);
    }

    /** Fraction of an incoming knockback impulse resisted, from zero to one. */
    public double getKnockBackResistance() {
        return 0;
    }

    public void knockBack(Entity attacker, double damage, double x, double z, double base) {
        double f = Math.sqrt(x * x + z * z);
        if (f <= 0) {
            return;
        }

        double kept = 1 - Math.max(0, Math.min(1, this.getKnockBackResistance()));
        if (kept <= 0) {
            return;
        }

        f = 1 / f;

        Vector3 motion = new Vector3(this.motionX, this.motionY, this.motionZ);

        motion.x /= 2d;
        motion.y /= 2d;
        motion.z /= 2d;
        motion.x += x * f * base * kept;
        motion.y += base * kept;
        motion.z += z * f * base * kept;

        if (motion.y > base) {
            motion.y = base;
        }

        this.resetFallDistance();

        this.setMotion(motion);

        this.knockBackTime = 10;
    }

    @Override
    public void kill() {
        if (!this.isAlive()) {
            return;
        }
        super.kill();
        EntityDeathEvent ev = new EntityDeathEvent(this, this.getDrops());
        this.server.getPluginManager().callEvent(ev);

        this.checkTameableEntityDeath();

        if (this.level.getGameRules().getBoolean(GameRule.DO_MOB_LOOT) && this.lastDamageCause != null && DamageCause.VOID != this.lastDamageCause.getCause()) {
            if (ev.getEntity() instanceof BaseEntity) {
                BaseEntity baseEntity = (BaseEntity) ev.getEntity();
                if (baseEntity.getLastDamageCause() instanceof EntityDamageByEntityEvent) {
                    if (((EntityDamageByEntityEvent) baseEntity.getLastDamageCause()).getDamager() instanceof Player) {
                        this.getLevel().dropExpOrb(this, baseEntity.getKillExperience());

                        if (!this.dropsOnNaturalDeath()) {
                            for (cn.nukkit.item.Item item : ev.getDrops()) {
                                this.getLevel().dropItem(this, item);
                            }
                        }
                    }
                }
            }

            if (this.dropsOnNaturalDeath()) {
                for (cn.nukkit.item.Item item : ev.getDrops()) {
                    this.getLevel().dropItem(this, item);
                }
            }
        }
    }

    /**
     * @return 本次更新末尾完全冻结的 tick 数，用于补偿伤害周期。
     *         Fully frozen ticks at the end of this update, for damage catch-up.
     */
    protected int tickFreezingState(int tickDiff) {
        this.inPowderSnow = this.getCollisionHelper().isInsideBlock(this.boundingBox, Block.POWDER_SNOW);

        if (this.inPowderSnow && this.fireTicks > 0) {
            this.meltPowderSnow();
            this.extinguish();
        }

        int elapsed = Math.max(1, tickDiff);
        int current = this.freezingTicks;
        int target = this.shouldFreeze()
                ? (int) Math.min(140L, (long) current + elapsed)
                : (int) Math.max(0L, current - 2L * elapsed);
        if (target != current) {
            this.setFreezingTicks(target);
        }
        return target == 140 ? elapsed - Math.max(0, 140 - current - 1) : 0;
    }

    /**
     * 冰冻药水与细雪同样累积冻结值；着火、火焰与岩浆会抵消药水的冰冻。
     * <p>
     * The Freezing effect accumulates like powder snow; being on fire, standing in fire or lava nullifies it.
     */
    private boolean shouldFreeze() {
        if (!this.canFreeze()) {
            return false;
        }
        if (this.inPowderSnow) {
            return true;
        }
        return this.hasEffect(Effect.FREEZING)
                && this.fireTicks <= 0
                && !this.isInsideOfFire()
                && !this.isInsideOfLava();
    }

    private void meltPowderSnow() {
        // BE：非玩家生物需要 mobGriefing，玩家始终可以融雪。
        // BE: non-player mobs need mobGriefing; players always melt the block.
        if (!(this instanceof Player) && !this.level.getGameRules().getBoolean(GameRule.MOB_GRIEFING)) {
            return;
        }
        for (Block block : this.getCollisionHelper().getCollisionBlocks()) {
            if (block.getId() == Block.POWDER_SNOW) {
                this.level.setBlock(block, Block.get(BlockID.AIR), true, true);
            }
        }
    }

    protected void applyFreezingDamage(int fullyFrozenTicks) {
        if (fullyFrozenTicks <= 0 || !this.isAlive() || this.freezingTicks < 140 || !this.canFreeze()) {
            return;
        }
        // BE 的 freezeDamage 只保护玩家；生物即使规则关闭也吃冰霜伤害。
        // BE's freezeDamage rule only protects players; mobs still take freezing damage.
        if (this instanceof Player && !this.level.getGameRules().getBoolean(GameRule.FREEZE_DAMAGE)) {
            return;
        }
        // 只检查满冻结后的区间，每次补偿更新最多造成一次伤害。
        // Only the fully frozen part of a caught-up update is eligible, with at most one hit per update.
        if (!hitsResidue((long) this.getServer().getTick() - fullyFrozenTicks + 1, fullyFrozenTicks, 40, 0)) {
            return;
        }

        int damage = this.getFrostbiteInjury();
        if (damage <= 0) {
            return;
        }

        Block feet = this.getLevelBlock();
        if (feet != null && feet.getId() == Block.POWDER_SNOW) {
            this.attack(new EntityDamageByBlockEvent(feet, this, DamageCause.FREEZING, damage));
        } else {
            this.attack(new EntityDamageEvent(this, DamageCause.FREEZING, damage));
        }
    }

    public boolean canFreeze() {
        return true;
    }

    protected static boolean hasFreezeImmuneArmor(Item[] armor) {
        if (armor == null) {
            return false;
        }
        for (Item item : armor) {
            if (item == null || item.isNull()) {
                continue;
            }
            int id = item.getId();
            if (id == Item.LEATHER_HELMET || id == Item.LEATHER_CHESTPLATE
                    || id == Item.LEATHER_LEGGINGS || id == Item.LEATHER_BOOTS) {
                return true;
            }
        }
        return false;
    }

    /** 冻结状态及方块碰撞已更新，冻结伤害尚未结算。 After collisions, before freezing damage. */
    protected void onFreezingStateUpdated(int previousFreezingTicks) {
    }

    public boolean isInPowderSnow() {
        return this.inPowderSnow;
    }

    @Override
    public boolean entityBaseTick(int tickDiff) {
        boolean inWater = this.isSubmerged();
        int respirationTick = 1;

        if (this instanceof Player && !this.closed) {
            Player p = (Player) this;
            boolean isBreathing = !inWater;

            PlayerInventory inv = p.getInventory();
            Item helmet = inv == null ? null : inv.getHelmetFast();

            if (helmet != null && helmet.isHelmet()) {
                respirationTick = helmet.getEnchantmentLevel(Enchantment.ID_WATER_BREATHING) + 1;
            }

            if (isBreathing && helmet instanceof ItemTurtleShell) {
                turtleTicks = 200;
            } else if (turtleTicks > 0) {
                isBreathing = true;
                turtleTicks--;
            }

            if (p.isCreative() || p.isSpectator()) {
                isBreathing = true;
            }

            this.setDataFlagSelfOnly(DATA_FLAGS, DATA_FLAG_BREATHING, isBreathing);
        }

        int previousFreezingTicks = this.freezingTicks;
        int fullyFrozenTicks = this.isAlive() ? this.tickFreezingState(tickDiff) : 0;

        boolean hasUpdate = super.entityBaseTick(tickDiff);
        this.onFreezingStateUpdated(previousFreezingTicks);

        if (this.isAlive()) {
            if (this.freezingTicks > 0) {
                // 冻结或解冻尚未结束时，静止实体也必须保留在世界更新列表中。
                // Stationary entities must keep ticking while freezing or thawing.
                hasUpdate = true;
            }
            if (this.isInsideOfSolid()) {
                hasUpdate = true;
                this.attack(new EntityDamageEvent(this, DamageCause.SUFFOCATION, 1));
            }

            if (this.isOnLadder() || this.hasEffect(Effect.LEVITATION) || this.hasEffect(Effect.SLOW_FALLING)) {
                this.resetFallDistance();
            }

            if (this.level.getGameRules().getBoolean(GameRule.FIRE_DAMAGE) && !this.hasEffect(Effect.FIRE_RESISTANCE)) {
                this.tickFireDamage();
            }

            hasUpdate |= this.tickAirSupply(inWater, respirationTick, tickDiff);
            if ((this instanceof Player || this instanceof BaseEntity) && this.riding == null) {
                this.checkFloorCollision(tickDiff);
            }

            if (this.attackTime > 0) {
                this.attackTime -= tickDiff;
                hasUpdate = true;
            }

            if (this.knockBackTime > 0) {
                this.knockBackTime -= tickDiff;
            }

            if (this.riding == null && this.age % 2 == 1 && !this.closed && this.isAlive()
                    && (level.getClass() != Level.class || level.hasRideableEntities())) {
                for (Entity entity : this.findNearbyRideables()) {
                    this.collidingWith(entity);
                }
            }

            this.applyFreezingDamage(fullyFrozenTicks);
        }

        return hasUpdate;
    }

    private void tickFireDamage() {
        if (this.isInsideOfLava()) {
            this.inLavaTicks++;
            if ((this.inLavaTicks % 10) == 0) {
                Block lavaBlock = level.getBlock(this.getFloorX(), this.getFloorY(), this.getFloorZ());
                if (!(lavaBlock instanceof BlockLava)) {
                    lavaBlock = lavaBlock.getLevelBlock(BlockLayer.WATERLOGGED);
                }
                this.attack(new EntityDamageByBlockEvent(lavaBlock, this, DamageCause.LAVA, 4));
                this.inLavaTicks = 0;
            }
        }

        if (this.isInsideOfFire()) {
            this.inFireTicks++;
            if ((this.inFireTicks % 10) == 0) {
                Block fireBlock = level.getBlock(this.getFloorX(), this.getFloorY(), this.getFloorZ());
                int fireDamage = 1;
                if (fireBlock instanceof BlockSoulFire) {
                    fireDamage = 2;
                }
                this.attack(new EntityDamageByBlockEvent(fireBlock, this, DamageCause.FIRE, fireDamage));
                this.inFireTicks = 0;
            }
        }
    }

    private boolean isUnderwaterWithoutAir(boolean inWater) {
        boolean nativeChunk = this.chunk != null
                && (this.chunk.getClass() == LevelDBChunk.class || this.chunk.getClass() == Chunk.class);
        boolean probeFirst = !nativeChunk || this.level.getClass() != Level.class || PRESERVE_BUBBLE_PROBE_ORDER.get(getClass());
        if (probeFirst && this.isInsideBubbleColumn()) {
            return false;
        }
        if (!inWater || this.hasEffect(Effect.WATER_BREATHING) || this.hasEffect(Effect.CONDUIT_POWER)) {
            return false;
        }
        return probeFirst || !this.isInsideBubbleColumn();
    }

    private boolean tickAirSupply(boolean inWater, int respirationTick, int tickDiff) {
        if (this.isUnderwaterWithoutAir(inWater)) {
            if (this instanceof EntitySwimming || this.isDrowned || this instanceof EntitySkeletonHorse
                    || this instanceof EntityIronGolem || this instanceof Player player && (player.isCreative() || player.isSpectator())) {
                this.setAirTicks(400);
                return false;
            }
            if (turtleTicks > 0 || level.getCurrentTick() % respirationTick != 0) {
                return false;
            }
        } else if (!(this instanceof EntitySwimming)) {
            int airTicks = this.getAirTicks();
            if (airTicks < 400) {
                this.setAirTicks(Math.min(400, airTicks + tickDiff * 5));
            }
            return false;
        }

        int airTicks = this.getAirTicks() - tickDiff;
        if (airTicks <= -20) {
            airTicks = 0;
            if (!(this instanceof Player) || level.getGameRules().getBoolean(GameRule.DROWNING_DAMAGE)) {
                DamageCause cause = this instanceof EntitySwimming ? DamageCause.SUFFOCATION : DamageCause.DROWNING;
                this.attack(new EntityDamageEvent(this, cause, 2));
            }
        }
        this.setAirTicks(airTicks);
        return true;
    }

    private void checkFloorCollision(int tickDiff) {
        int period = this instanceof Player ? 2 : 10;
        // A caught-up mob tick covers the ages [age - tickDiff + 1, age] (age was already advanced).
        boolean due = tickDiff <= 1 || this instanceof Player
                ? this.age % period == 0
                : hitsResidue((long) this.age - tickDiff + 1, tickDiff, period, 0);
        if (!due) {
            return;
        }

        int floorY = NukkitMath.floorDouble(this.y - 0.25);
        if (floorY == getFloorY()) {
            return;
        }
        int x = getFloorX();
        int z = getFloorZ();
        int id = this.getBuiltinBlockIdAt(x, floorY, z, BlockLayer.NORMAL);
        if (id >= 0 && id != Block.CACTUS && id != Block.MAGMA) {
            return;
        }
        Block block = this.level.getBlock(this.chunk, x, floorY, z, false);
        if (block instanceof BlockCactus || block instanceof BlockMagma) {
            block.onEntityCollide(this);
        }
    }

    private Entity[] findNearbyRideables() {
        final double margin = 0.2F;
        AxisAlignedBB bounds = this.boundingBox;
        if (level.getClass() != Level.class || bounds.getClass() != SimpleAxisAlignedBB.class) {
            return level.getNearbyRideables(bounds.grow(margin, 0, margin), this);
        }

        // 载具回调可能重入同一实体的 tick，外层扫描结束前不能复用这个碰撞箱。
        SimpleAxisAlignedBB box = this.rideableScanBox;
        this.rideableScanBox = null;
        if (box == null) box = new SimpleAxisAlignedBB(0, 0, 0, 0, 0, 0);
        try {
            box.setBB(bounds).expand(margin, 0, margin);
            return level.getNearbyRideables(box, this);
        } finally {
            this.rideableScanBox = box;
        }
    }

    public Item[] getDrops() {
        return Item.EMPTY_ARRAY;
    }

    public Block[] getLineOfSight(int maxDistance) {
        return this.getLineOfSight(maxDistance, 0);
    }

    public Block[] getLineOfSight(int maxDistance, int maxLength) {
        return this.getLineOfSight(maxDistance, maxLength, (Set<Integer>) null);
    }

    public Block[] getLineOfSight(int maxDistance, int maxLength, Map<Integer, Object> transparent) {
        return this.getLineOfSight(maxDistance, maxLength, transparent.keySet());
    }

    public Block[] getLineOfSight(int maxDistance, int maxLength, Integer[] transparent) {
        return this.getLineOfSight(maxDistance, maxLength, new HashSet<>(Arrays.asList(transparent)));
    }

    /**
     * 获取实体视线范围内的方块数组。
     * Get an array of blocks within the entity's line of sight.
     *
     * @param maxDistance 视线的最大距离，超过 120 会被限制为 120 / The maximum distance of the line of sight. If it exceeds 120, it will be limited to 120.
     * @param maxLength  返回的方块列表的最大长度，若不为 0，列表长度超过该值时会移除最早添加的方块 / The maximum length of the returned block list. If it is not 0, the earliest added block will be removed when the list length exceeds this value.
     * @param transparent 透明方块 ID 的集合，若方块 ID 在该集合中，会停止遍历 / A set of transparent block IDs. If a block ID is in this set, the traversal will stop.
     * @return 视线范围内的方块数组 / An array of blocks within the line of sight.
     */
    public Block[] getLineOfSight(int maxDistance, int maxLength, Set<Integer> transparent) {
        if (maxDistance > 120) {
            maxDistance = 120;
        }

        boolean useTransparent = transparent != null && !transparent.isEmpty();

        LinkedList<Block> blocks = new LinkedList<>();

        BlockIterator itr = new BlockIterator(this.level, this.getPosition(), this.getDirectionVector(), this.getEyeHeight(), maxDistance);

        while (itr.hasNext()) {
            Block block = itr.next();
            blocks.add(block);

            if (maxLength != 0 && blocks.size() > maxLength) {
                blocks.pollFirst();
            }

            int id = block.getId();

            if (useTransparent ? !transparent.contains(id) : (id != 0)) {
                break;
            }
        }

        return blocks.toArray(Block.EMPTY_ARRAY);
    }

    public Block getTargetBlock(int maxDistance) {
        return getTargetBlock(maxDistance, new Integer[0]);
    }

    public Block getTargetBlock(int maxDistance, Map<Integer, Object> transparent) {
        return getTargetBlock(maxDistance, transparent.keySet().toArray(new Integer[0]));
    }

    public Block getTargetBlock(int maxDistance, Integer[] transparent) {
        return getTargetBlock(maxDistance, new HashSet<>(Arrays.asList(transparent)));
    }

    /**
     * 获取实体视线范围内的第一个非透明方块。
     * Get the first non-transparent block within the entity's line of sight.
     *
     * @param maxDistance 视线的最大距离，超过 120 会被限制为 120 / The maximum distance of the line of sight. If it exceeds 120, it will be limited to 120.
     * @param transparent 透明方块 ID 的集合，若方块 ID 在该集合中，会停止遍历 / A set of transparent block IDs. If a block ID is in this set, the traversal will stop.
     */
    public Block getTargetBlock(int maxDistance, Set<Integer> transparent) {
        try {
            Block[] blocks = this.getLineOfSight(maxDistance, 1, transparent);
            Block block = blocks[0];
            if (block != null) {
                if (transparent != null && !transparent.isEmpty()) {
                    if (transparent.contains(block.getId())) {
                        return block;
                    }
                } else {
                    return block;
                }
            }
        } catch (Exception ignored) {}

        return null;
    }

    public void setMovementSpeed(float speed) {
        this.movementSpeed = speed;
    }

    public float getMovementSpeed() {
        return this.movementSpeed;
    }

    public int getAirTicks() {
        return this.airTicks;
    }

    public void setAirTicks(int ticks) {
        this.airTicks = ticks;
    }

    public boolean isBlocking() {
        return this.blocking;
    }

    public void setBlocking(boolean value) {
        this.blocking = value;
        this.setDataFlag(DATA_FLAGS_EXTENDED, DATA_FLAG_BLOCKING, value);
    }

    public boolean dropsOnNaturalDeath() {
        return true;
    }

    public boolean isSpinAttack() {
        return this.getDataFlag(DATA_FLAGS, DATA_FLAG_SPIN_ATTACK);
    }

    public void setSpinAttack(boolean value) {
        this.setDataFlag(DATA_FLAGS, DATA_FLAG_SPIN_ATTACK, value);
    }

    private void checkTameableEntityDeath() {
        if (this instanceof EntityTameable) {
            if (!((EntityTameable) this).hasOwner()) {
                return;
            }

            if (((EntityTameable) this).getOwner() == null) {
                return;
            }

            // TODO: More detailed death messages
            String killedEntity;
            if (this instanceof EntityWolf) {
                killedEntity = "%entity.wolf.name";
            } else {
                killedEntity = this.getName();
            }

            TranslationContainer deathMessage = new TranslationContainer("death.attack.generic", killedEntity);
            if (this.getLastDamageCause() instanceof EntityDamageByEntityEvent) {
                Entity damageEntity = ((EntityDamageByEntityEvent) this.getLastDamageCause()).getDamager();
                if (damageEntity instanceof Player) {
                    deathMessage = new TranslationContainer("death.attack.player", killedEntity, damageEntity.getName());
                } else {
                    if (damageEntity instanceof EntityWolf) {
                        ((EntityWolf) damageEntity).setAngry(false);
                    }
                    deathMessage = new TranslationContainer("death.attack.mob", killedEntity, damageEntity.getName());
                }
            }

            TextPacket tameDeathMessage = new TextPacket();
            tameDeathMessage.type = TextPacket.TYPE_TRANSLATION;
            tameDeathMessage.message = deathMessage.getText();
            tameDeathMessage.parameters = deathMessage.getParameters();
            tameDeathMessage.isLocalized = true;
            ((EntityTameable) this).getOwner().dataPacket(tameDeathMessage);
        }
    }

    public void lookAt(Vector3 target) {
        double dx = this.x - target.x;
        double dy = this.y - target.y;
        double dz = this.z - target.z;
        double yaw = Math.asin(dx / Math.sqrt(dx * dx + dz * dz)) / Math.PI * 180.0d;
        double asin = Math.asin(dy / Math.sqrt(dx * dx + dz * dz + dy * dy)) / Math.PI * 180.0d;
        long pitch = Math.round(asin);
        if (dz > 0.0d) {
            yaw = -yaw + 180.0d;
        }
        this.setRotation(yaw, pitch);
    }

    public EntityHuman getNearbyHuman() {
        return this.getNearbyHuman(2.5);
    }

    public EntityHuman getNearbyHuman(double distance) {
        AxisAlignedBB bb = this.boundingBox.clone().expand(distance, distance, distance);
        EntityHuman human = null;
        for (Entity collidingEntity : this.level.getCollidingEntities(bb)) {
            if (collidingEntity instanceof EntityHuman) {
                human = (EntityHuman) collidingEntity;
                break;
            }
        }
        return human;
    }

    public Map<String, EntityMovementSpeedModifier> getMovementSpeedModifiers() {
        return movementSpeedModifiers;
    }

    public void addMovementSpeedModifier(EntityMovementSpeedModifier modifier) {
        this.movementSpeedModifiers.put(modifier.getIdentifier(), modifier);
        this.recalculateMovementSpeed();
    }

    public void removeMovementSpeedModifier(EntityMovementSpeedModifier modifier) {
        this.removeMovementSpeedModifier(modifier.getIdentifier());
    }

    public boolean removeMovementSpeedModifier(String identifier) {
        Object result = this.movementSpeedModifiers.remove(identifier);

        if (result != null) {
            this.recalculateMovementSpeed();
            return true;
        }

        return false;
    }

    public void recalculateMovementSpeed() {
        float newMovementSpeed = Player.DEFAULT_SPEED;
        for (EntityMovementSpeedModifier modifier : this.movementSpeedModifiers.values()) {
            float value = modifier.getValue();
            if (modifier.isSend()) {
                if (modifier.getOperation() == EntityMovementSpeedModifier.Operation.MULTIPLY) {
                    if (value != 0) {
                        newMovementSpeed *= value;
                    }
                } else {
                    newMovementSpeed += value;
                }
            }
        }
        this.setMovementSpeed(newMovementSpeed);
    }
}
