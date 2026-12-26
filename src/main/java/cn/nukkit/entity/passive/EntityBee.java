package cn.nukkit.entity.passive;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntityBeehive;
import cn.nukkit.entity.BaseEntity;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityArthropod;
import cn.nukkit.entity.EntityCreature;
import cn.nukkit.entity.data.IntEntityData;
import cn.nukkit.entity.mob.EntityFlyingMob;
import cn.nukkit.entity.passive.bee.BeeNavigation;
import cn.nukkit.entity.passive.bee.BeePollination;
import cn.nukkit.entity.route.FlightNavigation;
import cn.nukkit.entity.route.FlightPath;
import cn.nukkit.event.entity.EntityDamageByEntityEvent;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.event.entity.EntityPotionEffectEvent;
import cn.nukkit.item.Item;
import cn.nukkit.level.Level;
import cn.nukkit.level.Sound;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.particle.ItemBreakParticle;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.potion.Effect;
import cn.nukkit.utils.Utils;

import java.util.Arrays;
import java.util.UUID;

public class EntityBee extends EntityFlyingMob implements EntityArthropod, EntityAnimal {

    public static final int NETWORK_ID = 122;
    private static final String NECTAR_PROPERTY = "minecraft:has_nectar";
    private static final int POLLINATION_TICKS = 400;
    private static final int FORAGING_TIMEOUT = 3600;

    private int angerTicks;
    private UUID angryAt;
    private boolean ageLocked;
    private int stingDeathTicks;
    private int panicTicks;
    private int cropsGrown;
    private int foragingTicks;
    private int pollinationTicks;
    private int flowerSearchDelay;
    private int hiveSearchDelay;
    private FlightPath flowerFlight;
    private FlightPath hiveFlight;
    private Vector3 home;

    public EntityBee(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
        // BaseEntity 在 initEntity 后回满血，出巢时要保留进巢前的生命值。
        // BaseEntity restores full health after initEntity, including on hive exit.
        setHealth(nbt.getFloat("Health"));
    }

    @Override
    public int getKillExperience() {
        return isBaby() ? 0 : Utils.rand(1, 3);
    }

    @Override
    public int getNetworkId() {
        return NETWORK_ID;
    }

    @Override
    public float getWidth() {
        return isBaby() ? 0.275f : 0.55f;
    }

    @Override
    public float getHeight() {
        return isBaby() ? 0.25f : 0.5f;
    }

    @Override
    public void initEntity() {
        setMaxHealth(10);
        super.initEntity();
        setDamage(new int[]{0, 2, 2, 2});
        setPersistent(true);
        setDataFlag(DATA_FLAGS, DATA_FLAG_CAN_FLY, true);
        if (isBaby() && namedTag.getShort("Age") < 0) {
            age = namedTag.getShort("Age");
        }
        ageLocked = isBaby() && namedTag.getBoolean("AgeLocked");
        setHasNectar(namedTag.getBoolean("HasNectar"));
        cropsGrown = namedTag.getInt("CropsGrownSincePollination");
        foragingTicks = namedTag.getInt("TicksSincePollination");
        panicTicks = namedTag.getInt("PanicTicks");
        stingDeathTicks = namedTag.getInt("StingDeathTicks");
        if (hasStung()) {
            setDataProperty(new IntEntityData(DATA_MARK_VARIANT, 1));
        }
        if (!hasStung() && namedTag.getInt("AngerTime") > 0) {
            angerTicks = namedTag.getInt("AngerTime");
            setDataFlag(DATA_FLAGS, DATA_FLAG_ANGRY, true);
            if (namedTag.contains("AngryAt")) {
                angryAt = UUID.fromString(namedTag.getString("AngryAt"));
            }
        }
        int[] pos = namedTag.getIntArray("HivePos");
        if (pos.length == 3) {
            home = new Vector3(pos[0], pos[1], pos[2]);
        }
    }

    @Override
    public void saveNBT() {
        super.saveNBT();
        namedTag.putBoolean("HasNectar", getHasNectar())
                .putInt("CropsGrownSincePollination", cropsGrown)
                .putInt("TicksSincePollination", foragingTicks)
                .putInt("AngerTime", angerTicks)
                .putBoolean("AgeLocked", ageLocked)
                .putInt("PanicTicks", panicTicks)
                .putInt("StingDeathTicks", stingDeathTicks);
        if (angryAt != null) {
            namedTag.putString("AngryAt", angryAt.toString());
        } else {
            namedTag.remove("AngryAt");
        }
        if (home == null) {
            namedTag.remove("HivePos");
        } else {
            namedTag.putIntArray("HivePos", new int[]{home.getFloorX(), home.getFloorY(), home.getFloorZ()});
        }
    }

    @Override
    public void setBaby(boolean baby) {
        super.setBaby(baby);
        ageLocked = false;
        if (baby) {
            age = -24000;
        }
    }

    @Override
    public double getSpeed() {
        return 1.2;
    }

    @Override
    public boolean isBreedingItem(Item item) {
        return item.getBlockId() != BlockID.OPEN_EYEBLOSSOM && BeePollination.isFlower(item.getBlockId(), item.getDamage());
    }

    @Override
    public boolean onInteract(Player player, Item item, Vector3 clickedPos) {
        if (item.getId() == Item.LEAD && !isLeashed()) {
            leash(player);
            return true;
        }
        if (isBaby() && item.getBlockId() == BlockID.GOLDEN_DANDELION) {
            ageLocked = !ageLocked;
            return true;
        }
        if (item.getBlockId() == BlockID.OPEN_EYEBLOSSOM) {
            addEffect(Effect.getEffect(Effect.POISON).setDuration(500), EntityPotionEffectEvent.Cause.FOOD);
            return true;
        }
        if (isBreedingItem(item) && !isAngry() && !hasStung()) {
            if (item.getBlockId() == BlockID.WITHER_ROSE) {
                addEffect(Effect.getEffect(Effect.WITHER).setDuration(800), EntityPotionEffectEvent.Cause.FOOD);
            }
            if (isBaby() && !ageLocked) {
                age += Math.max(1, -age / 10);
            } else if (!isBaby() && !isInLove() && !isInLoveCooldown()) {
                setInLove();
                lastInteract = player;
            } else {
                return item.getBlockId() == BlockID.WITHER_ROSE;
            }
            level.addParticle(new ItemBreakParticle(this, item));
            return true;
        }
        if (isLeashed()) {
            unleash();
            return false;
        }
        return super.onInteract(player, item, clickedPos);
    }

    @Override
    public boolean isFriendly() {
        return !isAngry();
    }

    @Override
    public boolean attack(EntityDamageEvent event) {
        if (!super.attack(event) || event.isCancelled() || getLastDamageCause() != event) {
            return false;
        }
        pollinationTicks = 0;
        if (!isAlive() || !(event instanceof EntityDamageByEntityEvent hit)
                || !(hit.getDamager() instanceof EntityCreature attacker) || attacker instanceof EntityBee) {
            return true;
        }
        angerAt(attacker);
        if (followTarget != attacker) {
            return true;
        }
        for (Entity other : level.getNearbyEntities(boundingBox.grow(20, 20, 20), this)) {
            if (other instanceof EntityBee bee && distanceSquared(bee) <= 400) {
                bee.angerAt(attacker);
            }
        }
        return true;
    }

    public void angerAt(EntityCreature attacker) {
        if (attacker != null && !hasStung() && server.getDifficulty() > 0 && canSting(attacker)) {
            setAngry(true);
            setTarget(attacker);
            angryAt = attacker.getUniqueId();
        }
    }

    private boolean canSting(EntityCreature creature) {
        return creature != this && creature.level == level && !creature.closed && creature.isAlive()
                && (!(creature instanceof Player player) || player.isSurvival() || player.isAdventure());
    }

    public boolean isAngry() {
        return angerTicks > 0;
    }

    public void setAngry(boolean angry) {
        angerTicks = angry && !hasStung() ? 500 : 0;
        setDataFlag(DATA_FLAGS, DATA_FLAG_ANGRY, isAngry());
        pollinationTicks = 0;
        if (!isAngry()) {
            angryAt = null;
            setTarget(null);
        }
    }

    public boolean hasStung() {
        return stingDeathTicks > 0;
    }

    @Override
    public void attackEntity(Entity victim) {
        if (!isAngry() || !canAttack || attackDelay <= 23 || server.getDifficulty() == 0
                || !(victim instanceof EntityCreature creature) || !canSting(creature)
                || followTarget != null && followTarget != victim || distanceSquared(victim) > 2.25) {
            return;
        }
        attackDelay = 0;
        var event = new EntityDamageByEntityEvent(this, victim, EntityDamageEvent.DamageCause.ENTITY_ATTACK, getDamage());
        if (!victim.attack(event) || event.isCancelled()
                || victim instanceof BaseEntity && victim.getLastDamageCause() != event) {
            return;
        }
        stingDeathTicks = Utils.rand(200, 1200);
        setDataProperty(new IntEntityData(DATA_MARK_VARIANT, 1));
        setAngry(false);
        level.addSound(this, Sound.MOB_BEE_STING);
        int difficulty = server.getDifficulty();
        if (difficulty >= 2) {
            victim.addEffect(Effect.getEffect(Effect.POISON).setDuration(difficulty == 2 ? 200 : 360),
                    EntityPotionEffectEvent.Cause.ATTACK);
        }
    }

    public boolean getHasNectar() {
        return Boolean.TRUE.equals(getBooleanEntityProperty(NECTAR_PROPERTY));
    }

    public void setHasNectar(boolean hasNectar) {
        if (getHasNectar() == hasNectar) {
            return;
        }
        setBooleanEntityProperty(NECTAR_PROPERTY, hasNectar);
        cropsGrown = 0;
        pollinationTicks = 0;
        foragingTicks = 0;
        if (!getViewers().isEmpty()) {
            sendData(getViewers().values().toArray(Player[]::new));
        }
    }

    public void nectarDelivered(BlockEntityBeehive hive) {
        setHasNectar(false);
        leftBeehive(hive);
    }

    public void leftBeehive(BlockEntityBeehive hive) {
        home = hive.floor();
        hiveFlight = null;
        hiveSearchDelay = 40;
        foragingTicks = 0;
    }

    public void escapeFire() {
        home = null;
        hiveFlight = null;
        panicTicks = Utils.rand(400, 1000);
    }

    @Override
    public boolean entityBaseTick(int tickDiff) {
        if (ageLocked) {
            age -= tickDiff;
        }
        boolean updated = super.entityBaseTick(tickDiff);
        if (isAngry()) {
            angerTicks -= tickDiff;
            if (server.getDifficulty() == 0 || angerTicks <= 0) {
                setAngry(false);
            }
        }
        if (hasStung()) {
            stingDeathTicks -= tickDiff;
            if (stingDeathTicks <= 0) {
                kill();
                return true;
            }
        }
        panicTicks = Math.max(0, panicTicks - tickDiff);
        hiveSearchDelay = Math.max(0, hiveSearchDelay - tickDiff);
        flowerSearchDelay = Math.max(0, flowerSearchDelay - tickDiff);
        return updated;
    }

    @Override
    public boolean targetOption(EntityCreature creature, double distance) {
        if (isAngry()) {
            if (followTarget != null) {
                return creature == followTarget && canSting(creature);
            }
            return distance <= 100 && canSting(creature)
                    && (angryAt == null ? creature instanceof Player : angryAt.equals(creature.getUniqueId()));
        }
        if (distance > 64 || creature.closed || !creature.isAlive()) {
            return false;
        }
        if (creature instanceof Player player) {
            Item item = player.getInventory().getItemInHandFast();
            return !isInLove() && !player.isSpectator() && BeePollination.isFlower(item.getBlockId(), item.getDamage());
        }
        return creature instanceof EntityBee bee && !bee.isBaby() && !bee.isAngry() && !bee.hasStung()
                && (isBaby() && distance > 9 || isInLove() && bee.isInLove());
    }

    private EntityCreature nearbyTarget() {
        if (target instanceof EntityCreature creature && creature.level == level && targetOption(creature, distanceSquared(creature))) {
            return creature;
        }
        if (!lookupForTarget || (ticksLived + id) % 10 != 0) {
            return null;
        }
        EntityCreature closest = null;
        double best = Double.MAX_VALUE;
        var box = boundingBox.grow(10, 10, 10);
        boolean playersOnly = getClass() == EntityBee.class && level.getClass() == Level.class
                && !isBaby() && !isInLove() && !isAngry();
        var nearby = playersOnly ? level.getNearbyPlayerTargets(box, this) : null;
        var candidates = nearby == null ? Arrays.asList(level.getNearbyEntities(box, this)) : nearby.players();
        for (Entity entity : candidates) {
            if (!(entity instanceof EntityCreature creature) || creature.level != level || !entity.canBeFollowed()) {
                continue;
            }
            double distance = distanceSquared(entity);
            if (distance < best && targetOption(creature, distance)) {
                best = distance;
                closest = creature;
            }
        }
        if (closest != null || target instanceof Entity) {
            target = closest;
        }
        return closest;
    }

    @Override
    public Vector3 updateMove(int tickDiff) {
        if (closed || !isAlive() || isImmobile() || !isInTickingRange()) {
            return null;
        }
        if (isKnockback()) {
            move(motionX, motionY, motionZ);
            updateMovement();
            return null;
        }
        if (!server.getMobAiEnabled()) {
            return null;
        }
        Vector3 goal = chooseGoal(tickDiff);
        if (closed) {
            return null;
        }
        if (getHasNectar() && cropsGrown < 10 && Utils.rand(1, 100) <= 3 && BeePollination.growCrop(this)) {
            cropsGrown++;
        }
        flyTowards(goal);
        return goal;
    }

    private Vector3 chooseGoal(int tickDiff) {
        if (hasStung() || panicTicks > 0 || isOnFire()) {
            pollinationTicks = 0;
            return wander();
        }
        if (followTarget != null) {
            if (followTarget.isAlive() && !followTarget.closed && followTarget.level == level
                    && (!isAngry() || followTarget instanceof EntityCreature victim && canSting(victim))) {
                return followTarget;
            }
            setAngry(false);
        }
        if (isAngry()) {
            EntityCreature enemy = nearbyTarget();
            if (enemy == null) {
                return wander();
            }
            setTarget(enemy);
            return enemy;
        }

        boolean shelter = BlockEntityBeehive.isShelterTime(level);
        EntityCreature lure = nearbyTarget();
        if (lure != null && !(lure instanceof EntityBee && isBaby() && (shelter || getHasNectar()))) {
            pollinationTicks = 0;
            return lure;
        }
        if (getHasNectar() || shelter || foragingTicks >= FORAGING_TIMEOUT) {
            flowerFlight = null;
            pollinationTicks = 0;
            return returnHome();
        }
        hiveFlight = null;
        foragingTicks += tickDiff;
        return forage(tickDiff);
    }

    private Vector3 forage(int tickDiff) {
        if (flowerFlight == null) {
            if (flowerSearchDelay > 0) {
                return wander();
            }
            FlightNavigation.Result result = level.getFlightNavigation().findRoute(this, BeeNavigation.FLOWERS);
            if (result.deferred()) {
                return new Vector3(x, y, z);
            }
            flowerFlight = result.flight();
            if (flowerFlight == null) {
                flowerSearchDelay = Utils.rand(40, 80);
                return wander();
            }
        }
        Vector3 flower = flowerFlight.target();
        Vector3 next = flowerFlight.waypoint(this);
        Block plant = next == null ? null : level.getBlock(flower, false);
        if (plant == null || !BeePollination.isFlower(plant.getId(), plant.getDamage())
                || !level.getBlock(flower, 1, false).isAir()) {
            flowerFlight = null;
            pollinationTicks = 0;
            return new Vector3(x, y, z);
        }
        if (!flowerFlight.arrived(this)) {
            pollinationTicks = 0;
            return next;
        }
        if (pollinationTicks % 60 == 0) {
            level.addSound(this, Sound.MOB_BEE_POLLINATE);
        }
        pollinationTicks += tickDiff;
        if (pollinationTicks >= POLLINATION_TICKS) {
            setHasNectar(true);
            flowerFlight = null;
        }
        return next;
    }

    private Vector3 returnHome() {
        if (isLeashed() || riding != null || !passengers.isEmpty() || hiveSearchDelay > 0) {
            return wander();
        }
        if (hiveFlight == null) {
            FlightNavigation.Result result = level.getFlightNavigation().findRoute(this,
                    home == null ? BeeNavigation.HIVES : new BeeNavigation(home.asBlockVector3()));
            if (result.deferred()) {
                return new Vector3(x, y, z);
            }
            hiveFlight = result.flight();
            if (hiveFlight == null) {
                home = null;
                hiveSearchDelay = 100;
                if (!getHasNectar()) {
                    foragingTicks = 0;
                }
                return wander();
            }
            home = hiveFlight.target();
        }
        Vector3 next = hiveFlight.waypoint(this);
        if (next == null || !(level.getBlockEntityIfLoaded(home) instanceof BlockEntityBeehive hive)
                || hive.closed || hive.isFull() || !hive.isBlockEntityValid()) {
            hiveFlight = null;
            return new Vector3(x, y, z);
        }
        if (hiveFlight.arrived(this)) {
            if (hive.isNearFire()) {
                escapeFire();
            } else {
                hive.addOccupant(this);
            }
        }
        return next;
    }

    private Vector3 wander() {
        if (target == null || target instanceof Entity || moveTime <= 0 || distanceSquared(target) < 0.5) {
            moveTime = Utils.rand(40, 80);
            Vector3 origin = home != null && distanceSquared(home) > 144 ? home : this;
            target = origin.add(Utils.rand(-6, 6), 0, Utils.rand(-6, 6));
            FullChunk area = level.getChunkIfLoaded(target.getChunkX(), target.getChunkZ());
            if (area == null || !area.isGenerated()) {
                target = add(0, 0.5, 0);
                return target;
            }
            int depth = 0;
            while (depth < 5 && level.getBlock(target.down(depth), false).isAir()) {
                depth++;
            }
            target.y += Utils.rand(1, 4) - depth;
        }
        return target;
    }

    private void flyTowards(Vector3 goal) {
        double dx = goal.x - x;
        double dy = goal.y - y;
        double dz = goal.z - z;
        if (goal instanceof Entity entity) {
            dy += entity.getHeight() * 0.5;
        }
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double speed = getSpeed() * (isAngry() ? 0.175 : 0.125);
        double stop = goal instanceof Player && !isAngry() ? 1.5 : 0.1;
        double scale = length <= stop ? 0 : Math.min(1, speed / length);
        motionX = dx * scale;
        motionY = dy * scale;
        motionZ = dz * scale;
        if (isInsideOfWater() || goal instanceof Entity && isCollidedHorizontally && !isCollidedVertically) {
            motionY = speed;
        } else if (isCollided && goal == target && !(goal instanceof Entity)) {
            moveTime = 0;
        }
        int cx = (int) Math.floor(x + motionX) >> 4;
        int cz = (int) Math.floor(z + motionZ) >> 4;
        if (cx != getChunkX() || cz != getChunkZ()) {
            FullChunk next = level.getChunkIfLoaded(cx, cz);
            if (next == null || !next.isGenerated()) {
                moveTime = 0;
                motionX = motionZ = 0;
            }
        }
        if (dx * dx + dz * dz > 0.01) {
            turnBodyTowards(Math.toDegrees(-Math.atan2(dx, dz)));
        }
        move(motionX, motionY, motionZ);
        updateMovement();
    }

    @Override
    protected boolean canBeDamagedBySweetBerryBush() {
        return false;
    }
}
