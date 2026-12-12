package cn.nukkit.command.defaults;

import cn.nukkit.command.CommandSender;
import cn.nukkit.command.data.CommandEnum;
import cn.nukkit.command.data.CommandParamType;
import cn.nukkit.command.data.CommandParameter;
import cn.nukkit.command.selector.args.impl.Type;
import cn.nukkit.command.tree.ParamList;
import cn.nukkit.command.utils.CommandLogger;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityRideable;
import cn.nukkit.entity.item.EntityBoat;
import cn.nukkit.entity.item.EntityMinecartAbstract;
import cn.nukkit.entity.passive.EntityHappyGhast;
import cn.nukkit.level.Position;
import cn.nukkit.utils.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 原版 /ride：让骑手上/下坐骑，或为坐骑召唤骑手、为骑手召唤坐骑。
 * <p>
 * Vanilla /ride: mounts or dismounts riders, summons riders for rides and rides for riders.
 * <p>
 * 座位上限是对原版 minecraft:rideable 组件的近似：MOT 只在少数实体类里硬编码了座位数，其余可骑实体按单座处理。
 * <p>
 * Seat limits approximate the vanilla minecraft:rideable component: MOT hardcodes seat counts for only a
 * few entity classes, so every other rideable is treated as single-seat.
 */
public class RideCommand extends VanillaCommand {

    private static final String PLAYER_IDENTIFIER = Identifier.DEFAULT_NAMESPACE + ":player";
    private static final String TELEPORT_RIDER = "teleport_rider";
    private static final String TELEPORT_RIDE = "teleport_ride";
    private static final String FILL_UNTIL_FULL = "until_full";
    private static final String FILL_IF_GROUP_FITS = "if_group_fits";
    private static final String RULES_NO_RIDE_CHANGE = "no_ride_change";
    private static final String RULES_REASSIGN_RIDES = "reassign_rides";
    private static final String RULES_SKIP_RIDERS = "skip_riders";
    private static final Set<String> RIDE_RULES = Set.of(RULES_NO_RIDE_CHANGE, RULES_REASSIGN_RIDES, RULES_SKIP_RIDERS);

    public RideCommand(String name) {
        super(name, "commands.ride.description", "commands.ride.usage");
        this.setPermission("nukkit.command.ride");
        this.commandParameters.clear();

        List<String> entityTypes = new ArrayList<>();
        for (String identifier : Type.ENTITY_ID2TYPE.values()) {
            if (PLAYER_IDENTIFIER.equals(identifier)) {
                // 玩家不可召唤，原版 ride 的 entityType 枚举也不含 player
                // Players are not summonable and the vanilla ride entityType enum excludes them
                continue;
            }
            entityTypes.add(identifier);
            entityTypes.add(identifier.substring(Identifier.DEFAULT_NAMESPACE.length() + 1));
        }
        String[] entityTypeValues = entityTypes.toArray(new String[0]);

        this.commandParameters.put("start-riding", new CommandParameter[]{
                CommandParameter.newType("riders", CommandParamType.TARGET),
                CommandParameter.newEnum("start_riding", new CommandEnum("RideStartRiding", List.of("start_riding"))),
                CommandParameter.newType("ride", CommandParamType.TARGET),
                CommandParameter.newEnum("teleportRules", true, new CommandEnum("RideTeleportRules", List.of(TELEPORT_RIDER, TELEPORT_RIDE))),
                CommandParameter.newEnum("howToFill", true, new CommandEnum("RideFillType", List.of(FILL_UNTIL_FULL, FILL_IF_GROUP_FITS)))
        });
        this.commandParameters.put("stop-riding", new CommandParameter[]{
                CommandParameter.newType("riders", CommandParamType.TARGET),
                CommandParameter.newEnum("stop_riding", new CommandEnum("RideStopRiding", List.of("stop_riding")))
        });
        this.commandParameters.put("evict-riders", new CommandParameter[]{
                CommandParameter.newType("rides", CommandParamType.TARGET),
                CommandParameter.newEnum("evict_riders", new CommandEnum("RideEvictRiders", List.of("evict_riders")))
        });
        this.commandParameters.put("summon-rider", new CommandParameter[]{
                CommandParameter.newType("rides", CommandParamType.TARGET),
                CommandParameter.newEnum("summon_rider", new CommandEnum("RideSummonRider", List.of("summon_rider"))),
                CommandParameter.newEnum("entityType", false, entityTypeValues, true),
                CommandParameter.newType("spawnEvent", true, CommandParamType.STRING),
                CommandParameter.newType("nameTag", true, CommandParamType.STRING)
        });
        this.commandParameters.put("summon-ride", new CommandParameter[]{
                CommandParameter.newType("riders", CommandParamType.TARGET),
                CommandParameter.newEnum("summon_ride", new CommandEnum("RideSummonRide", List.of("summon_ride"))),
                CommandParameter.newEnum("entityType", false, entityTypeValues, true),
                CommandParameter.newEnum("rideRules", true, new CommandEnum("RideRules", List.of(RULES_NO_RIDE_CHANGE, RULES_REASSIGN_RIDES, RULES_SKIP_RIDERS))),
                CommandParameter.newType("spawnEvent", true, CommandParamType.STRING),
                CommandParameter.newType("nameTag", true, CommandParamType.STRING)
        });
        // ParamTree 不回溯：spawnEvent 之后还有 nameTag 时必须单独成组，否则 spawnEvent 会被当作 rideRules
        // 导致整组解析失败。
        // ParamTree never backtracks, so a spawnEvent followed by a nameTag needs its own group; otherwise the
        // spawnEvent is consumed as rideRules and the whole overload fails to parse.
        this.commandParameters.put("summon-ride-event", new CommandParameter[]{
                CommandParameter.newType("riders", CommandParamType.TARGET),
                CommandParameter.newEnum("summon_ride", new CommandEnum("RideSummonRide", List.of("summon_ride"))),
                CommandParameter.newEnum("entityType", false, entityTypeValues, true),
                CommandParameter.newType("spawnEvent", false, CommandParamType.STRING),
                CommandParameter.newType("nameTag", true, CommandParamType.STRING)
        });
        this.enableParamTree();
    }

    @Override
    public int execute(CommandSender sender, String commandLabel, Map.Entry<String, ParamList> result, CommandLogger log) {
        ParamList list = result.getValue();
        List<Entity> targets = aliveEntities(list.getResult(0));
        if (targets.isEmpty()) {
            log.addNoTargetMatch().output();
            return 0;
        }
        return switch (result.getKey()) {
            case "start-riding" -> startRiding(targets, list, log);
            case "stop-riding" -> stopRiding(targets, log);
            case "evict-riders" -> evictRiders(targets, log);
            case "summon-rider" -> summonRider(targets, list, log);
            case "summon-ride", "summon-ride-event" -> summonRide(targets, list, result.getKey(), log);
            default -> 0;
        };
    }

    private int startRiding(List<Entity> riders, ParamList list, CommandLogger log) {
        List<Entity> rides = aliveEntities(list.getResult(2));
        if (rides.isEmpty()) {
            log.addNoTargetMatch().output();
            return 0;
        }
        if (rides.size() > 1) {
            log.addError("commands.ride.startRiding.tooManyRides").output();
            return 0;
        }
        Entity ride = rides.get(0);
        String teleportRules = list.getResult(3, TELEPORT_RIDER);
        if (TELEPORT_RIDE.equals(teleportRules) && riders.size() > 1) {
            log.addError("commands.ride.startRiding.tooManyRiders").output();
            return 0;
        }
        if (!isRideable(ride)) {
            log.addError("commands.ride.startRiding.notRideable").output();
            return 0;
        }
        int free = freeSeats(ride);
        if (free <= 0) {
            log.addError("commands.ride.startRiding.rideFull").output();
            return 0;
        }
        if (FILL_IF_GROUP_FITS.equals(list.getResult(4, FILL_UNTIL_FULL)) && riders.size() > free) {
            log.addError("commands.ride.startRiding.groupDoesntFit").output();
            return 0;
        }
        if (TELEPORT_RIDE.equals(teleportRules)) {
            ride.teleport(riders.get(0).getLocation());
        }
        return mountAll(ride, riders, teleportRules, log);
    }

    private int mountAll(Entity ride, List<Entity> riders, String teleportRules, CommandLogger log) {
        List<String> mounted = new ArrayList<>();
        List<String> rideFullLeft = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        // 骑手可能已在目标坐骑上：tryMount 会先下车再重挂，乘客数不增加，因此空位按当前乘客数重算。
        // A rider may already be aboard, and tryMount re-mounts without adding a passenger, so free seats are
        // recomputed from the live passenger count instead of being decremented once up front.
        for (Entity rider : riders) {
            if (rider == ride) {
                failed.add(rider.getName());
            } else if (!ride.isPassenger(rider) && freeSeats(ride) <= 0) {
                rideFullLeft.add(rider.getName());
            } else if (tryMount(ride, rider, teleportRules)) {
                mounted.add(rider.getName());
            } else {
                failed.add(rider.getName());
            }
        }
        if (mounted.isEmpty()) {
            log.addError("commands.ride.startRiding.failure", String.join(", ", failed)).output();
            return 0;
        }
        log.addSuccess("commands.ride.startRiding.success", String.join(", ", mounted));
        if (!rideFullLeft.isEmpty()) {
            log.addError("commands.ride.startRiding.rideFullRidersLeft");
        }
        if (!failed.isEmpty()) {
            log.addError("commands.ride.startRiding.failure", String.join(", ", failed));
        }
        log.successCount(mounted.size()).output();
        return 1;
    }

    private boolean tryMount(Entity ride, Entity rider, String teleportRules) {
        // 跨维度必须先把骑手送过去：mountEntity 只用 Vector3 摆放乘客，不会切换乘客所在的世界。
        // A cross-level rider must be teleported first: mountEntity repositions passengers with a Vector3
        // and never switches their level.
        if (rider.level != ride.level
                && (!TELEPORT_RIDER.equals(teleportRules) || !rider.teleport(ride.getLocation()))) {
            return false;
        }
        // 骑手已在骑乘他物时，猪/马/炽足兽/鹦鹉螺的 mountEntity 只会在自身下车后返回 true，不会真正换乘；
        // 先显式下车并检查结果（如 EntityVehicleExitEvent 被取消），再用 isPassenger 判定是否挂上。
        // Pig/horse/strider/nautilus return true after only dismounting themselves when the rider is already
        // riding, so dismount explicitly and confirm with isPassenger instead of trusting the return value.
        Entity oldRide = rider.getRiding();
        if (oldRide != null && !oldRide.dismountEntity(rider)) {
            return false;
        }
        return mountOnto(ride, rider);
    }

    /**
     * mountEntity 的返回值不足以证明骑手已经挂上，实际挂载结果以 passengers 是否包含骑手为准。
     * <p>
     * mountEntity's return value does not prove the rider is attached; check the passenger list instead.
     */
    private static boolean mountOnto(Entity ride, Entity rider) {
        return ((EntityRideable) ride).mountEntity(rider) && ride.isPassenger(rider);
    }

    private int stopRiding(List<Entity> riders, CommandLogger log) {
        List<String> stopped = new ArrayList<>();
        for (Entity rider : riders) {
            Entity ride = rider.getRiding();
            if (ride != null && ride.dismountEntity(rider)) {
                stopped.add(rider.getName());
            }
        }
        // 原版 stop_riding 只有成功键，没有骑手在骑乘时静默失败。
        // Vanilla stop_riding only localizes a success message; it fails silently when no rider is riding.
        if (stopped.isEmpty()) {
            return 0;
        }
        log.addSuccess("commands.ride.stopRiding.success", String.join(", ", stopped))
                .successCount(stopped.size()).output();
        return 1;
    }

    private int evictRiders(List<Entity> rides, CommandLogger log) {
        List<String> evicted = new ArrayList<>();
        for (Entity ride : rides) {
            if (ride.getPassengers().isEmpty()) {
                continue;
            }
            for (Entity passenger : List.copyOf(ride.getPassengers())) {
                ride.dismountEntity(passenger);
            }
            if (ride.getPassengers().isEmpty()) {
                evicted.add(ride.getName());
            }
        }
        if (evicted.isEmpty()) {
            return 0;
        }
        log.addSuccess("commands.ride.evictRiders.success", String.join(", ", evicted))
                .successCount(evicted.size()).output();
        return 1;
    }

    private int summonRider(List<Entity> rides, ParamList list, CommandLogger log) {
        String entityKey = entityKey(list.getResult(2));
        if (entityKey == null) {
            log.addError("commands.summon.failed").output();
            return 0;
        }
        String nameTag = list.getResult(4, null);
        List<String> summoned = new ArrayList<>();
        List<String> full = new ArrayList<>();
        List<String> notRideable = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        boolean spawnFailed = false;
        for (Entity ride : rides) {
            // 不可骑判定必须在生成实体之前，避免先刷出实体再报失败。
            // The rideability check must come before summoning so no orphan entity is spawned.
            if (!isRideable(ride)) {
                notRideable.add(ride.getName());
            } else if (freeSeats(ride) <= 0) {
                full.add(ride.getName());
            } else {
                Entity rider = summonEntity(entityKey, ride.getLocation(), nameTag);
                if (rider == null) {
                    spawnFailed = true;
                } else if (mountOnto(ride, rider)) {
                    summoned.add(rider.getName());
                } else {
                    failed.add(rider.getName());
                }
            }
        }
        if (spawnFailed) {
            log.addError("commands.summon.failed");
        }
        report(log, "commands.ride.summonRider.ridesWithNoRideableComp", notRideable);
        report(log, "commands.ride.summonRider.fullRides", full);
        report(log, "commands.ride.summonRider.failed", failed);
        if (summoned.isEmpty()) {
            log.output();
            return 0;
        }
        log.addSuccess("commands.ride.summonRider.success", String.join(", ", summoned))
                .successCount(summoned.size()).output();
        return 1;
    }

    private int summonRide(List<Entity> riders, ParamList list, String overloadKey, CommandLogger log) {
        String entityKey = entityKey(list.getResult(2));
        if (entityKey == null) {
            log.addError("commands.summon.failed").output();
            return 0;
        }
        String[] args = summonRideArguments(list, overloadKey);
        String rideRules = args[0];
        String nameTag = args[1];
        List<String> summoned = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        boolean summonedNotRideable = false;
        for (Entity rider : riders) {
            if (isSkipped(rider, rideRules)) {
                skipped.add(rider.getName());
                continue;
            }
            if (RULES_REASSIGN_RIDES.equals(rideRules) && rider.getRiding() != null) {
                // 下车失败（如 EntityVehicleExitEvent 被插件取消）时不该再为骑手召唤坐骑。
                // If the dismount fails (e.g. a plugin cancels EntityVehicleExitEvent), skip summoning a ride.
                if (!rider.getRiding().dismountEntity(rider)) {
                    failed.add(rider.getName());
                    continue;
                }
            }
            Entity ride = summonEntity(entityKey, rider.getLocation(), nameTag);
            if (ride == null) {
                failed.add(rider.getName());
            } else if (!isRideable(ride)) {
                summonedNotRideable = true;
            } else if (mountOnto(ride, rider)) {
                summoned.add(rider.getName());
            } else {
                failed.add(rider.getName());
            }
        }
        report(log, "commands.ride.summonRide.skipped", skipped);
        if (summonedNotRideable) {
            log.addError("commands.ride.summonRide.notRideable");
        }
        report(log, "commands.ride.summonRide.failed", failed);
        if (summoned.isEmpty()) {
            log.output();
            return 0;
        }
        log.addSuccess("commands.ride.summonRide.success", String.join(", ", summoned))
                .successCount(summoned.size()).output();
        return 1;
    }

    private static void report(CommandLogger log, String key, List<String> names) {
        if (!names.isEmpty()) {
            log.addError(key, String.join(", ", names));
        }
    }

    /**
     * 两个 summon_ride 重载的可选参数含义随解析顺序变化，这里统一归一化。
     * <p>
     * The optional arguments differ between the two summon_ride overloads; normalize both here.
     *
     * @return {@code [rideRules, nameTag]}
     */
    private static String[] summonRideArguments(ParamList list, String overloadKey) {
        if ("summon-ride".equals(overloadKey)) {
            return new String[]{list.getResult(3, RULES_REASSIGN_RIDES), list.getResult(5, null)};
        }
        String first = list.getResult(3);
        if (RIDE_RULES.contains(first)) {
            return new String[]{first, list.getResult(5, null)};
        }
        return new String[]{RULES_REASSIGN_RIDES, list.getResult(4, null)};
    }

    private static boolean isSkipped(Entity rider, String rideRules) {
        if (RULES_SKIP_RIDERS.equals(rideRules)) {
            return rider.getRiding() != null;
        }
        if (RULES_NO_RIDE_CHANGE.equals(rideRules)) {
            return rider.getRiding() != null || !rider.getPassengers().isEmpty();
        }
        return false;
    }

    /**
     * 把实体类型名解析为 {@link Entity#createEntity(String, Position)} 可用的键；不可召唤时为 {@code null}。
     * <p>
     * Resolves an entity type name to a key accepted by {@link Entity#createEntity(String, Position)},
     * or null when the type cannot be summoned.
     */
    private static String entityKey(String entityType) {
        String namespaced = entityType.indexOf(':') < 0
                ? Identifier.DEFAULT_NAMESPACE + ":" + entityType
                : entityType;
        if (PLAYER_IDENTIFIER.equals(namespaced)) {
            return null;
        }
        Integer networkId = Type.ENTITY_TYPE2ID.get(namespaced);
        String key = networkId != null ? String.valueOf(networkId) : entityType;
        return Entity.canCreateEntity(key) ? key : null;
    }

    private static Entity summonEntity(String entityKey, Position pos, String nameTag) {
        Entity entity = Entity.createEntity(entityKey, pos);
        if (entity == null) {
            return null;
        }
        if (nameTag != null) {
            entity.setNameTag(nameTag);
        }
        entity.spawnToAll();
        return entity;
    }

    /**
     * 箱子/漏斗/TNT/命令方块矿车实现 EntityRideable 却拒绝所有乘客，需按 isRideable 排除。
     * <p>
     * Chest/hopper/TNT/command-block minecarts implement EntityRideable but reject all passengers.
     */
    private static boolean isRideable(Entity entity) {
        return entity instanceof EntityRideable
                && (!(entity instanceof EntityMinecartAbstract minecart) || minecart.isRideable());
    }

    private static int freeSeats(Entity ride) {
        return seatCapacity(ride) - ride.getPassengers().size();
    }

    private static int seatCapacity(Entity ride) {
        if (ride instanceof EntityHappyGhast) {
            return EntityHappyGhast.MAX_PASSENGERS;
        }
        if (ride instanceof EntityBoat) {
            // EntityBoat 只布置 0/1 号座位
            // EntityBoat lays out seats 0 and 1 only
            return 2;
        }
        return 1;
    }

    private static List<Entity> aliveEntities(List<Entity> entities) {
        List<Entity> alive = new ArrayList<>(entities.size());
        for (Entity entity : entities) {
            if (entity.isAlive() && !entity.isClosed()) {
                alive.add(entity);
            }
        }
        return alive;
    }
}
