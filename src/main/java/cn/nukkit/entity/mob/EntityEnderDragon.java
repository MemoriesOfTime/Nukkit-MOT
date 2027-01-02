package cn.nukkit.entity.mob;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.blockentity.BlockEntityShulkerBox;
import cn.nukkit.blockentity.trialspawner.RewardPlayerDetector;
import cn.nukkit.entity.Attribute;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityBoss;
import cn.nukkit.entity.EntityLiving;
import cn.nukkit.entity.item.EntityAreaEffectCloud;
import cn.nukkit.entity.item.EntityEndCrystal;
import cn.nukkit.entity.mob.enderdragon.DragonBossBars;
import cn.nukkit.entity.mob.enderdragon.DragonFlight;
import cn.nukkit.entity.mob.enderdragon.DragonPhase;
import cn.nukkit.entity.mob.enderdragon.EnderDragonFight;
import cn.nukkit.entity.projectile.EntityEnderCharge;
import cn.nukkit.event.entity.EntityDamageByChildEntityEvent;
import cn.nukkit.event.entity.EntityDamageByEntityEvent;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.event.entity.ProjectileLaunchEvent;
import cn.nukkit.item.Item;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.Location;
import cn.nukkit.level.Sound;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.particle.DestroyBlockParticle;
import cn.nukkit.level.particle.GenericParticle;
import cn.nukkit.level.particle.Particle;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.AddEntityPacket;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.EntityEventPacket;
import cn.nukkit.utils.Utils;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Predicate;

public class EntityEnderDragon extends EntityFlyingMob implements EntityBoss {

    public static final int NETWORK_ID = 53;
    public static final float WIDTH = 16f;
    // 基岩版龙模型的根骨骼旋转了 180°，仅在发包时补偿，保留龙头判定方向。
    // Bedrock rotates the dragon's root bone by 180°. Compensate only on the wire to preserve head hits.
    public static final int MODEL_YAW_OFFSET = 180;

    private final DragonFlight flight = new DragonFlight();
    private final Map<Entity, Integer> contactCooldowns = new IdentityHashMap<>();
    private DragonPhase phase;
    private EnderDragonFight fight;
    private DragonBossBars standaloneBars;
    private int phaseTicks;
    private int dragonDeathTime;
    private boolean finishingDeath;
    private EntityEndCrystal nearestCrystal;
    private int fireballCharge;
    private int healTick;
    private float sittingDamageReceived;
    private int flameCount;
    private int growlDelay = Utils.rand(200, 399);
    private float flapProgress;
    private boolean inWall;
    private Vector3 flightTarget;
    private EntityAreaEffectCloud breath;
    private Deque<Vector3> route;

    public EntityEnderDragon(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
        if (this.closed) {
            return;
        }
        super.setHealth(this.namedTag.getFloat("Health"));
        // 实体先于战斗管理器更新，读档时须在死亡倒计时继续前恢复绑定。
        // Entities tick before the fight, so restore the binding before resuming the death timer.
        EnderDragonFight levelFight = this.level.getEnderDragonFight();
        if (levelFight != null) {
            levelFight.onDragonLoaded(this);
        }
    }

    @Override
    public String getName() {
        return this.hasCustomName() ? this.getNameTag() : "Ender Dragon";
    }

    @Override
    public int getNetworkId() {
        return NETWORK_ID;
    }

    @Override
    public float getWidth() {
        return WIDTH;
    }

    @Override
    public float getHeight() {
        return 8f;
    }

    @Override
    public double getSpeed() {
        return 3;
    }

    @Override
    public void initEntity() {
        this.setMaxHealth(200);
        super.initEntity();
        // 生成事件会在父类构造期间触发，监听器此时就可能保存实体。
        // Spawn listeners can save the entity before the superclass constructor returns.
        this.route = new ArrayDeque<>();
        this.setPhase(DragonPhase.fromId(this.namedTag.getInt("DragonPhase")));
        this.phaseTicks = Math.max(0, this.namedTag.getInt("DragonPhaseTicks"));
        this.dragonDeathTime = Math.max(0, this.namedTag.getInt("DragonDeathTime"));
        this.sittingDamageReceived = Math.max(0, this.namedTag.getFloat("SittingDamageReceived"));
        this.flameCount = this.namedTag.getInt("DragonFlames");
        if (!this.isAlive()) {
            this.close();
            return;
        }
        this.fireProof = true;
        this.setDataFlag(DATA_FLAGS, DATA_FLAG_FIRE_IMMUNE, true);
    }

    @Override
    public void saveNBT() {
        super.saveNBT();
        this.namedTag.putInt("DragonPhase", this.phase.getId());
        this.namedTag.putInt("DragonPhaseTicks", this.phaseTicks);
        this.namedTag.putInt("DragonDeathTime", this.dragonDeathTime);
        this.namedTag.putFloat("SittingDamageReceived", this.sittingDamageReceived);
        this.namedTag.putInt("DragonFlames", this.flameCount);
    }

    @Override
    public int getKillExperience() {
        return 0;
    }

    @Override
    public double getKnockBackResistance() {
        return 1;
    }

    @Override
    public boolean attack(EntityDamageEvent source) {
        if (this.phase == DragonPhase.DYING || this.dragonDeathTime > 0) {
            return false;
        }
        EntityDamageEvent.DamageCause cause = source.getCause();
        if (cause == EntityDamageEvent.DamageCause.PROJECTILE && this.phase.isSitting()) {
            if (source instanceof EntityDamageByChildEntityEvent projectile) {
                projectile.getChild().setOnFire(1);
            }
            return false;
        }
        switch (cause) {
            case SUFFOCATION, DROWNING, VOID, FALL, CONTACT, FIRE, FIRE_TICK, LAVA, MAGMA, HOT_FLOOR, FREEZING -> {
                return false;
            }
        }
        if (cause != EntityDamageEvent.DamageCause.ENTITY_EXPLOSION && cause != EntityDamageEvent.DamageCause.BLOCK_EXPLOSION
                && !isPlayerAttack(source)) {
            return false;
        }
        if (source instanceof EntityDamageByEntityEvent hit) {
            if (hit.getDamager() == null) {
                return false;
            }
            if (this.isBodyHit(hit)) {
                float damage = source.getDamage();
                source.setDamage(damage / 4 + Math.min(damage, 1));
            }
        }
        float oldHealth = this.getHealth();
        if (!super.attack(source) || source.isCancelled() || (oldHealth <= this.getHealth() && this.phase != DragonPhase.DYING)) {
            return false;
        }
        this.level.addSound(this, Sound.MOB_ENDERDRAGON_HIT, 1, 1);
        if (this.phase.isSitting()) {
            this.sittingDamageReceived += oldHealth - this.getHealth();
            if (this.sittingDamageReceived > this.getMaxHealth() / 4) {
                this.sittingDamageReceived = 0;
                this.setPhase(DragonPhase.TAKEOFF);
            }
        }
        return true;
    }

    private AxisAlignedBB headBox(Vector3 direction) {
        return makeBox(this.add(direction.x * 6, 2, direction.z * 6), 2, 2);
    }

    private boolean isBodyHit(EntityDamageByEntityEvent hit) {
        Vector3 point = hit.getHitPosition();
        boolean melee = hit.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK;
        if (point == null) {
            return melee;
        }
        AxisAlignedBB head = this.headBox(this.getDirectionVector());
        if (hit.getCause() == EntityDamageEvent.DamageCause.PROJECTILE && hit instanceof EntityDamageByChildEntityEvent projectile) {
            // 头部在整体碰撞箱内，只沿弹道检查近侧，避免从背后穿透龙身命中头部。
            // The head is inside the outer hitbox. Trace only the near half to avoid headshots through the body.
            Vector3 travel = projectile.getChild().getMotion().normalize().multiply(this.getWidth() / 2);
            return !head.isVectorInside(point) && head.calculateIntercept(point, point.add(travel)) == null;
        }
        AxisAlignedBB bounds = this.boundingBox.grow(0.001, 0.001, 0.001);
        if (melee && hit.getDamager() instanceof Player player) {
            Vector3 eyes = player.getEyePosition();
            Vector3 end = eyes.add(player.getDirectionVector().multiply(player.isCreative() ? 8 : 5));
            if (!head.isVectorInside(eyes) && head.calculateIntercept(eyes, end) == null) {
                return true;
            }
            // 基岩版可能只上报零向量或整条龙的选取框交点，须先确认挥击能触及龙头。
            // Bedrock may report zero or the outer pick box instead of a part. Require a reachable head first.
            if (point.lengthSquared() == 0) {
                return false;
            }
            if (!bounds.isVectorInside(point)) {
                var pick = this.boundingBox.grow(0.1, 0.1, 0.1).calculateIntercept(eyes, end);
                if (pick != null && pick.hitVector.distanceSquared(point) <= 0.01) {
                    return false;
                }
            }
        }
        // 保留有效的世界坐标，兼容相对实体的命中点。 / Accept entity-relative hits while preserving valid world coordinates.
        if (!bounds.isVectorInside(point)) {
            point = this.add(point);
            if (!bounds.isVectorInside(point)) {
                return melee;
            }
        }
        return !head.isVectorInside(point);
    }

    private boolean isPlayerAttack(EntityDamageEvent source) {
        if (!(source instanceof EntityDamageByEntityEvent byEntity)) {
            return false;
        }
        if (source.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK
                && source.getCause() != EntityDamageEvent.DamageCause.PROJECTILE) {
            return false;
        }
        return byEntity.getDamager() instanceof Player;
    }

    @Override
    public void setHealth(float health) {
        if (health < 1 && this.getHealth() >= 1 && this.dragonDeathTime == 0) {
            super.setHealth(1);
            if (this.fight == null || this.phase.isSitting()) {
                this.beginDragonDeath();
            } else {
                this.setPhase(DragonPhase.DYING);
            }
        } else if (health >= 1 && this.dragonDeathTime == 0 && this.phase != DragonPhase.DYING) {
            super.setHealth(health);
        }
        if (this.fight != null) {
            this.fight.updateDragon(this);
        } else if (this.standaloneBars != null) {
            this.standaloneBars.updateHealth(this);
        }
    }

    @Override
    public void kill() {
        this.finishDragonDeath();
    }

    public boolean isFinishingDeath() {
        return this.finishingDeath;
    }

    private void beginDragonDeath() {
        if (this.dragonDeathTime > 0) {
            return;
        }
        this.dragonDeathTime = 1;
        this.setPhase(DragonPhase.DYING);
        this.scheduleUpdate();
    }

    private void finishDragonDeath() {
        if (this.closed || this.finishingDeath) {
            return;
        }
        EnderDragonFight currentFight = this.fight;
        this.finishingDeath = true;
        this.setCanBeSavedWithChunk(false);
        this.dragonDeathTime = 200;
        try {
            super.kill();
            if (currentFight != null) {
                currentFight.onDragonKilled(this);
            }
        } finally {
            this.finishingDeath = false;
            this.close();
        }
    }

    @Override
    public boolean onUpdate(int currentTick) {
        if (this.closed || this.finishingDeath) {
            return false;
        }
        if (this.fight != null && !this.fight.isArenaReady()) {
            this.lastUpdate = currentTick;
            return true;
        }
        if (this.dragonDeathTime > 0) {
            return this.tickDragonDeath();
        }
        if (!this.isAlive()) {
            this.beginDragonDeath();
            return true;
        }
        int tickDiff = Math.max(1, currentTick - this.lastUpdate);
        this.lastUpdate = currentTick;
        this.entityBaseTick(tickDiff);
        this.tickHealing(tickDiff);
        if (this.fight == null) {
            Entity target = this.getAttackTarget(this.updateMove(tickDiff));
            if (target != null && this.attackDelay > 60) {
                this.attackEntity(target);
            }
            return !this.closed;
        }
        return this.tickFight(tickDiff);
    }

    private boolean canRunFightAi() {
        return this.server.getMobAiEnabled() && this.isMovement() && !this.isImmobile();
    }

    private boolean tickFight(int tickDiff) {
        if (!this.canRunFightAi()) {
            this.motionX = this.motionY = this.motionZ = 0;
            this.updateMovement();
            if (this.phase == DragonPhase.DYING) {
                this.beginDragonDeath();
                return this.tickDragonDeath();
            }
            return true;
        }
        this.tickPhase(tickDiff);
        if (this.dragonDeathTime > 0) {
            return this.tickDragonDeath();
        }
        this.updateMove(tickDiff);
        this.tickContactDamage();
        this.tickSounds();
        this.updateMovement();
        if (this.fight != null) {
            this.fight.updateDragon(this);
        }
        return true;
    }

    private void tickHealing(int tickDiff) {
        if (this.phase == DragonPhase.DYING) {
            return;
        }
        if ((this.healTick += tickDiff) >= 10) {
            this.healTick = 0;
            EntityEndCrystal nearest = this.findHealingCrystal();
            if (nearest != this.nearestCrystal) {
                this.clearHealingCrystal();
                this.nearestCrystal = nearest;
            }
            if (nearest != null && this.getHealth() < this.getMaxHealth()) {
                this.heal(1);
            }
        }
        if (this.fight != null && this.nearestCrystal != null && !this.nearestCrystal.isClosed()) {
            this.nearestCrystal.setBeamTarget(this.asBlockVector3().up(2));
        }
    }

    private EntityEndCrystal findHealingCrystal() {
        EntityEndCrystal nearest = null;
        double closest = 32 * 32;
        for (Entity entity : this.level.getNearbyEntities(this.boundingBox.grow(32, 32, 32), this)) {
            if (entity instanceof EntityEndCrystal crystal && crystal.isAlive() && !crystal.isClosed()) {
                double distance = this.distanceSquared(crystal);
                if (distance <= closest) {
                    nearest = crystal;
                    closest = distance;
                }
            }
        }
        return nearest;
    }

    private void clearHealingCrystal() {
        if (this.fight != null && this.nearestCrystal != null && !this.nearestCrystal.isClosed()) {
            this.nearestCrystal.setBeamTarget(null);
        }
        this.nearestCrystal = null;
    }

    public void onCrystalDestroyed(EntityEndCrystal crystal, EntityDamageEvent source) {
        Player attacker = source instanceof EntityDamageByEntityEvent event && event.getDamager() instanceof Player player
                ? player : this.findTarget(crystal, 64, this::isFightTarget);
        if (this.nearestCrystal == crystal) {
            this.nearestCrystal = null;
            EntityDamageEvent.DamageCause cause = EntityDamageEvent.DamageCause.ENTITY_EXPLOSION;
            this.attack(attacker == null ? new EntityDamageEvent(this, cause, 10)
                    : new EntityDamageByEntityEvent(attacker, this, cause, 10));
        }
        if (this.phase == DragonPhase.HOLDING_PATTERN && this.canRunFightAi() && attacker != null && this.isFightTarget(attacker)) {
            this.setPhase(DragonPhase.STRAFE_PLAYER);
            this.followTarget = attacker;
        }
    }

    private boolean tickDragonDeath() {
        int deathTick = this.dragonDeathTime++;
        if (deathTick == 1) {
            EntityEventPacket packet = new EntityEventPacket();
            packet.eid = this.getId();
            packet.event = EntityEventPacket.ENDER_DRAGON_DEATH;
            this.level.addChunkPacket(this.chunk.getX(), this.chunk.getZ(), packet);
            this.level.addSound(this, Sound.MOB_ENDERDRAGON_DEATH, 1, 1);
        }
        if (deathTick >= 180) {
            this.level.addParticle(new GenericParticle(this, Particle.TYPE_LARGE_EXPLOSION));
        }
        this.setPosition(this.add(0, 0.1, 0));
        if (deathTick > 150 && deathTick % 5 == 0 && this.level.getGameRules().getBoolean(GameRule.DO_MOB_LOOT)) {
            int experience = this.fight != null && !this.fight.isPreviouslyKilled() ? 12000 : 500;
            this.level.dropExpOrb(this, (int) Math.floor(experience * 0.08));
            if (deathTick == 200) {
                this.level.dropExpOrb(this, (int) Math.floor(experience * 0.2));
            }
        }
        if (deathTick >= 200) {
            this.finishDragonDeath();
            return false;
        }
        this.updateMovement();
        return true;
    }

    private void tickPhase(int tickDiff) {
        this.phaseTicks += tickDiff;
        switch (this.phase) {
            case HOLDING_PATTERN -> this.tickHoldingPattern();
            case STRAFE_PLAYER -> this.tickStrafe(this.followTarget instanceof Player player && this.isFightTarget(player)
                    ? player : this.findTarget(this, 150, this::isFightTarget));
            case LANDING_APPROACH -> this.tickLandingApproach();
            case LANDING -> {
                if (this.distanceSquared(this.getPortalTarget()) < 1) {
                    this.flameCount = 0;
                    this.setPhase(DragonPhase.SITTING_SCANNING);
                }
            }
            case SITTING_SCANNING -> this.tickScanning();
            case SITTING_ATTACKING -> {
                Player target = this.findTarget(this, 20, this::isPerchTarget);
                if (target != null) {
                    this.setBothYaw(yawTo(target.x - this.x, target.z - this.z));
                }
                if (this.phaseTicks <= tickDiff) {
                    this.level.addSound(this, Sound.MOB_ENDERDRAGON_GROWL, 1, 1);
                }
                if (this.phaseTicks >= 40) {
                    this.setPhase(DragonPhase.SITTING_FLAMING);
                }
            }
            case SITTING_FLAMING -> this.tickFlaming(tickDiff);
            case TAKEOFF -> this.tickTakeoff();
            case CHARGING_PLAYER -> this.tickCharging();
            case DYING -> this.tickDying();
            case HOVER -> { }
        }
    }

    private void tickHoldingPattern() {
        if (this.flightTarget == null || this.distanceSquared(this.flightTarget) < 100 || this.phaseTicks > 250) {
            int crystals = this.fight.aliveCrystals();
            Player target = this.findTarget(this.getPortalTarget(), 150, this::isFightTarget);
            if (!this.route.isEmpty()) {
                this.flightTarget = this.nextWaypoint();
            } else if (this.flightTarget != null && Utils.rand(1, crystals + 3) == 1) {
                this.setPhase(DragonPhase.LANDING_APPROACH);
            } else if (this.flightTarget != null && target != null && (Utils.rand(1, crystals + 2) == 1
                    || Utils.rand(1, (int) (target.distanceSquared(this.getPortalTarget()) / 512) + 2) == 1)) {
                this.setPhase(DragonPhase.STRAFE_PLAYER);
                this.followTarget = target;
            } else {
                this.route = this.flight.patrol(this, crystals);
                this.flightTarget = this.nextWaypoint();
            }
        }
    }

    private void tickLandingApproach() {
        if (this.flightTarget == null) {
            Player target = this.findTarget(this.getPortalTarget(), 150, this::isFightTarget);
            this.route = this.flight.approach(this, target, this.fight.aliveCrystals());
            this.flightTarget = this.nextWaypoint();
        }
        if (this.distanceSquared(this.flightTarget) < 100 || this.phaseTicks > 200) {
            if (this.route.isEmpty()) {
                this.setPhase(DragonPhase.LANDING);
            } else {
                this.flightTarget = this.nextWaypoint();
            }
        }
    }

    private void tickScanning() {
        Player target = this.findTarget(this, 20, this::isPerchTarget);
        if (target != null) {
            this.setBothYaw(yawTo(target.x - this.x, target.z - this.z));
            if (this.phaseTicks > 25) {
                this.setPhase(DragonPhase.SITTING_ATTACKING);
            }
        } else if (this.phaseTicks >= 100) {
            target = this.findTarget(this, 150, player -> this.isFightTarget(player) && this.hasLineOfSight(player));
            this.setPhase(target == null ? DragonPhase.TAKEOFF : DragonPhase.CHARGING_PLAYER);
            if (target != null) {
                this.flightTarget = target.getEyePosition();
            }
        }
    }

    private void tickFlaming(int tickDiff) {
        if (this.phaseTicks <= tickDiff) {
            EntityEventPacket packet = new EntityEventPacket();
            packet.eid = this.getId();
            packet.event = EntityEventPacket.DRAGON_PUKE;
            this.level.addChunkPacket(this.chunk.getX(), this.chunk.getZ(), packet);
        }
        if (this.phaseTicks >= 10 && this.phaseTicks - tickDiff < 10) {
            this.flameCount++;
            Location center = this.add(this.getDirectionVector().multiply(8)).floor();
            while (center.y > this.level.getMinBlockY() && this.level.getBlockIdAt(center.getFloorX(), center.getFloorY(), center.getFloorZ()) == Block.AIR) {
                center.y--;
            }
            this.breath = EntityAreaEffectCloud.spawnDragonBreath(center.add(0.5, 1, 0.5), this, false);
        }
        if (this.phaseTicks >= 200) {
            this.setPhase(this.flameCount >= 4 ? DragonPhase.TAKEOFF : DragonPhase.SITTING_SCANNING);
        }
    }

    private void tickTakeoff() {
        if (this.flightTarget == null) {
            this.route = this.flight.patrol(this, this.fight.aliveCrystals());
            this.flightTarget = this.nextWaypoint();
        }
        if (this.distanceSquared(this.getPortalTarget()) > 100) {
            this.setPhase(DragonPhase.HOLDING_PATTERN);
        }
    }

    private void tickCharging() {
        if (this.flightTarget == null || this.distanceSquared(this.flightTarget) < 10 || this.phaseTicks >= 150) {
            this.setPhase(DragonPhase.HOLDING_PATTERN);
        }
    }

    private void tickDying() {
        double distance = this.distanceSquared(this.getPortalTarget());
        if (distance < 100 || distance > 150 * 150 || this.inWall || this.phaseTicks > 300) {
            this.beginDragonDeath();
        }
    }

    private void tickStrafe(Player target) {
        if (target == null || this.phaseTicks > 200) {
            this.setPhase(DragonPhase.HOLDING_PATTERN);
            return;
        }
        double distanceSquared = this.distanceSquared(target);
        this.flightTarget = target.add(0, Math.min(Math.sqrt(distanceSquared) / 80 - 0.6, 10), 0);
        boolean visible = distanceSquared < 4096 && this.hasLineOfSight(target);
        if (visible) {
            this.fireballCharge++;
        } else if (this.fireballCharge > 0) {
            this.fireballCharge--;
        }
        double targetYaw = yawTo(target.x - this.x, target.z - this.z);
        if (visible && this.fireballCharge >= 5 && Math.abs(DragonFlight.wrapDegrees(targetYaw - this.yaw)) + 0.5 < 10) {
            this.attackEntity(target);
            this.fireballCharge = 0;
            this.setPhase(DragonPhase.HOLDING_PATTERN);
        }
    }

    @Override
    public boolean hasLineOfSight(Entity entity) {
        Vector3 direction = this.getDirectionVector();
        Vector3 head = this.add(direction.x * 6, 2, direction.z * 6);
        return RewardPlayerDetector.hasLineOfSight(this.level, head, entity.getEyePosition());
    }

    @Override
    public void attackEntity(Entity target) {
        Vector3 direction = this.getDirectionVector();
        EntityEnderCharge charge = (EntityEnderCharge) Entity.createEntity("EnderCharge",
                new Location(this.x + direction.x * 7, this.y + 2, this.z + direction.z * 7, this.level), this);
        if (charge == null) {
            return;
        }
        charge.setMotion(target.getEyePosition().subtract(charge).normalize().multiply(1.3));
        ProjectileLaunchEvent event = new ProjectileLaunchEvent(charge);
        this.server.getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            charge.close();
            return;
        }
        this.attackDelay = 0;
        charge.spawnToAll();
    }

    @Override
    protected void turnBodyTowards(double yaw) {
        // 非战斗龙的随机航点只触发一次转向，限速会让它整段航程都朝错方向。
        // A standalone dragon turns only once per wander waypoint, so clamping leaves it facing away.
        this.setBothYaw(yaw);
    }

    @Override
    public Vector3 updateMove(int tickDiff) {
        if (this.fight == null) {
            return super.updateMove(tickDiff);
        }
        Vector3 target = this.phase == DragonPhase.DYING || this.phase == DragonPhase.LANDING ? this.getPortalTarget() : this.flightTarget;
        if (target == null) {
            this.motionX = this.motionY = this.motionZ = 0;
            return null;
        }
        DragonFlight.Step step = this.flight.steer(this, target);
        this.setBothYaw(step.yaw());
        Vector3 motion = step.motion();
        this.motionX = motion.x;
        this.motionY = motion.y;
        this.motionZ = motion.z;
        Vector3 next = this.add(this.inWall ? motion.multiply(0.8) : motion);
        if (!EnderDragonFight.isInFlightArea(next) && EnderDragonFight.isInFlightArea(this)) {
            this.motionX = this.motionY = this.motionZ = 0;
            if (this.phase == DragonPhase.STRAFE_PLAYER || this.phase == DragonPhase.CHARGING_PLAYER) {
                this.setPhase(DragonPhase.HOLDING_PATTERN);
            }
            return null;
        }
        this.setPosition(next);
        return target;
    }

    private Vector3 getPortalTarget() {
        int y = this.fight != null && this.fight.hasExitPortal() ? this.fight.getExitPortalLocation().y : 64;
        return new Vector3(0.5, y + 4, 0.5);
    }

    private Vector3 nextWaypoint() {
        this.phaseTicks = 0;
        return this.route.removeFirst().add(0, Utils.rand(0, 19), 0);
    }

    private boolean isFightTarget(Player player) {
        return player.level == this.level && player.isAlive() && !player.isClosed()
                && (player.isSurvival() || player.isAdventure()) && EnderDragonFight.isInFlightArea(player);
    }

    private boolean isPerchTarget(Player player) {
        return this.isFightTarget(player) && Math.abs(player.y - this.y) <= 10;
    }

    private Player findTarget(Vector3 origin, double range, Predicate<Player> eligible) {
        Player nearest = null;
        double nearestDistance = range * range;
        for (Player player : this.level.getPlayers().values()) {
            double distance = origin.distanceSquared(player);
            if (distance <= nearestDistance && eligible.test(player)) {
                nearest = player;
                nearestDistance = distance;
            }
        }
        return nearest;
    }

    private void tickContactDamage() {
        this.contactCooldowns.replaceAll((entity, ticks) -> ticks - 1);
        this.contactCooldowns.entrySet().removeIf(entry -> entry.getValue() <= 0 || entry.getKey().isClosed());
        Vector3 direction = this.getDirectionVector();
        AxisAlignedBB head = this.headBox(direction);
        AxisAlignedBB neck = makeBox(this.add(direction.x * 3, 2, direction.z * 3), 3, 3);
        if (this.age % 2 == 0) {
            this.inWall = false;
            boolean grief = this.level.getGameRules().getBoolean(GameRule.MOB_GRIEFING);
            this.checkWalls(head, grief);
            this.checkWalls(neck, grief);
            this.checkWalls(makeBox(this.add(0, 2, 0), 5, 3), grief);
        }
        if (this.attackTime > 0) {
            return;
        }
        // 原版翼部判定从 Y - 2 到 Y + 4，makeBox 使用中心坐标。
        // Vanilla wing contact spans Y - 2 to Y + 4. makeBox takes the center.
        AxisAlignedBB leftWing = makeBox(this.add(-direction.z * 4.5, 1, direction.x * 4.5), 12, 6);
        AxisAlignedBB rightWing = makeBox(this.add(direction.z * 4.5, 1, -direction.x * 4.5), 12, 6);
        head = head.grow(1, 1, 1);
        neck = neck.grow(1, 1, 1);
        for (Entity entity : this.level.getNearbyEntities(this.boundingBox.grow(10, 4, 10), this)) {
            if (!(entity instanceof EntityLiving) || !entity.isAlive() || entity.isClosed() || entity == this || entity instanceof Player player && (player.isCreative() || player.isSpectator())) {
                continue;
            }
            AxisAlignedBB bounds = entity.getBoundingBox();
            boolean headOrNeck = head.intersectsWith(bounds) || neck.intersectsWith(bounds);
            if (headOrNeck || leftWing.intersectsWith(bounds) || rightWing.intersectsWith(bounds)) {
                this.onContact(entity, !headOrNeck);
            }
        }
    }

    private void checkWalls(AxisAlignedBB box, boolean grief) {
        boolean emittedParticle = false;
        BlockVector3 pos = new BlockVector3();
        int minY = Math.max(this.level.getMinBlockY(), (int) Math.floor(box.getMinY()));
        int maxY = Math.min(this.level.getMaxBlockY(), (int) Math.floor(box.getMaxY()));
        for (int x = (int) Math.floor(box.getMinX()); x <= box.getMaxX(); x++) {
            for (int z = (int) Math.floor(box.getMinZ()); z <= box.getMaxZ(); z++) {
                FullChunk chunk = this.level.getChunkIfLoaded(x >> 4, z >> 4);
                if (chunk == null || !chunk.isGenerated()) {
                    continue;
                }
                for (int y = minY; y <= maxY; y++) {
                    emittedParticle |= this.checkWallBlock(pos.setComponents(x, y, z), grief, !emittedParticle);
                }
            }
        }
    }

    private boolean checkWallBlock(BlockVector3 pos, boolean grief, boolean showParticle) {
        switch (this.level.getBlockIdAt(pos.x, pos.y, pos.z)) {
            case Block.AIR, Block.LIGHT_BLOCK, Block.FIRE, Block.SOUL_FIRE -> {
                return false;
            }
            case Block.BEDROCK, Block.OBSIDIAN, Block.CRYING_OBSIDIAN, Block.END_STONE, Block.END_PORTAL,
                    Block.END_PORTAL_FRAME, Block.END_GATEWAY, Block.IRON_BARS, Block.BARRIER, Block.JIGSAW,
                    Block.MOVING_BLOCK, Block.REINFORCED_DEEPSLATE,
                    Block.STRUCTURE_BLOCK, Block.RESPAWN_ANCHOR, Block.COMMAND_BLOCK,
                    Block.CHAIN_COMMAND_BLOCK, Block.REPEATING_COMMAND_BLOCK -> this.inWall = true;
            default -> {
                if (!grief) {
                    this.inWall = true;
                    return false;
                }
                Block block = showParticle ? this.level.getBlock(pos.x, pos.y, pos.z) : null;
                this.breakWallBlockEntity(pos);
                if (this.level.setBlock(pos.x, pos.y, pos.z, Block.get(Block.AIR), false, true) && block != null) {
                    this.level.addParticle(new DestroyBlockParticle(block, block));
                    return true;
                }
            }
        }
        return false;
    }

    private void breakWallBlockEntity(BlockVector3 pos) {
        var blockEntity = this.level.getBlockEntity(pos);
        if (blockEntity == null) {
            return;
        }
        // 潜影盒将内容保存在掉落物中，必须在移除方块实体前读取。
        // A shulker box stores its contents in the dropped item, which needs the live block entity.
        if (blockEntity instanceof BlockEntityShulkerBox box) {
            this.level.dropItem(box, box.getBlock().toItem());
            box.getInventory().clearAll();
        }
        blockEntity.onBreak();
        blockEntity.close();
        this.level.updateComparatorOutputLevel(blockEntity);
    }

    private void tickSounds() {
        if (this.phase.isSitting()) {
            return;
        }
        this.flapProgress += this.inWall ? 0.05f : 0.1f;
        if (this.flapProgress >= 1) {
            this.flapProgress--;
            this.level.addSound(this, Sound.MOB_ENDERDRAGON_FLAP, 1, 1);
        }
        if (--this.growlDelay <= 0) {
            this.growlDelay = Utils.rand(200, 399);
            this.level.addSound(this, Sound.MOB_ENDERDRAGON_GROWL, 1, 1);
        }
    }

    private void onContact(Entity entity, boolean wing) {
        if (wing && !(entity instanceof Player)) {
            entity.setMotion(this.wingMotion(entity));
        }
        if ((wing && this.phase.isSitting()) || this.contactCooldowns.containsKey(entity)) {
            return;
        }
        float damage = wing ? 5 : 10;
        if (entity instanceof Player player) {
            damage = switch (this.server.getDifficulty()) {
                case 0 -> 0;
                case 1 -> damage / 2 + 1;
                case 3 -> damage * 1.5f;
                default -> damage;
            };
            if (damage == 0) {
                return;
            }
            if (wing) {
                // 原版不单独向玩家本人同步翼部推力，由受伤击退一并下发。
                // Vanilla sends the wing impulse to the player only as part of damage knockback.
                player.setMotionLocally(this.wingMotion(player));
            }
        }
        EntityDamageByEntityEvent event = new EntityDamageByEntityEvent(this, entity, EntityDamageEvent.DamageCause.ENTITY_ATTACK, damage);
        entity.attack(event);
        this.contactCooldowns.put(entity, 10);
    }

    private Vector3 wingMotion(Entity entity) {
        double dx = entity.x - this.x;
        double dz = entity.z - this.z;
        double distanceSquared = Math.max(dx * dx + dz * dz, 0.1);
        return new Vector3(entity.motionX + dx / distanceSquared * 4, entity.motionY + 0.2, entity.motionZ + dz / distanceSquared * 4);
    }

    private static AxisAlignedBB makeBox(Vector3 center, double width, double height) {
        return new SimpleAxisAlignedBB(center.x - width / 2, center.y - height / 2, center.z - width / 2,
                center.x + width / 2, center.y + height / 2, center.z + width / 2);
    }

    private static double yawTo(double dx, double dz) {
        return -Math.toDegrees(Math.atan2(dx, dz));
    }

    public boolean isInFight() {
        return this.fight != null;
    }

    public void setFight(EnderDragonFight fight) {
        if (this.standaloneBars != null && fight != null) {
            this.standaloneBars.hideAll(this.getId());
            this.standaloneBars = null;
        }
        this.fight = fight;
        this.noClip = fight != null;
    }

    public DragonPhase getPhase() {
        return this.phase;
    }

    public void setPhase(DragonPhase phase) {
        if (this.phase == phase) {
            return;
        }
        this.phase = phase;
        if (phase == DragonPhase.DYING) {
            this.clearHealingCrystal();
        }
        this.route.clear();
        this.followTarget = null;
        this.flightTarget = null;
        this.fireballCharge = 0;
        if (this.breath != null) {
            this.breath.close();
            this.breath = null;
        }
        this.phaseTicks = 0;
        this.setDataFlag(DATA_FLAGS, DATA_FLAG_SITTING, phase.isSitting());
        this.setDataFlag(DATA_FLAGS, DATA_FLAG_CHARGE_ATTACK, phase == DragonPhase.CHARGING_PLAYER);
    }

    @Override
    protected void sendBossBarShow(Player player) {
        if (this.fight != null) {
            this.fight.onDragonSpawned(this, player);
            return;
        }
        if (this.standaloneBars == null) {
            this.standaloneBars = new DragonBossBars();
        }
        this.standaloneBars.show(player, this);
    }

    @Override
    protected void sendBossBarHide(Player player) {
        if (this.standaloneBars != null) {
            this.standaloneBars.hide(player, this.getId());
        }
    }

    @Override
    protected DataPacket createAddEntityPacket() {
        AddEntityPacket packet = (AddEntityPacket) super.createAddEntityPacket();
        packet.yaw = (float) (this.yaw + MODEL_YAW_OFFSET);
        packet.headYaw = packet.bodyYaw = packet.yaw;
        packet.attributes = new Attribute[]{Attribute.getAttribute(Attribute.MAX_HEALTH).setMaxValue(200).setValue(this.getHealth())};
        return packet;
    }

    @Override
    public void close() {
        this.clearHealingCrystal();
        if (this.fight != null) {
            this.fight.onDragonClosed(this);
        }
        super.close();
    }

    @Override
    protected boolean isInTickingRange() {
        return true;
    }

    @Override
    public boolean canBeAffected(int effectId) {
        return false;
    }

    @Override
    protected boolean applyNameTag(Player player, Item item) {
        return false;
    }

    @Override
    public boolean canFreeze() {
        return false;
    }
}
