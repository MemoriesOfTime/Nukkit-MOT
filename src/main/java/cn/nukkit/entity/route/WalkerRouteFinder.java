package cn.nukkit.entity.route;

import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityWalking;
import cn.nukkit.math.Vector3;

import java.util.Objects;

/**
 * @author zzz1999 @ MobPlugin
 */
public class WalkerRouteFinder extends SimpleRouteFinder {
    private static final int CHECK_INTERVAL = 10;
    private static final int RETRY_DELAY = 40;
    private WalkingSearch pending;
    private Vector3 tracked;
    private WalkingSearch active;
    private int nextCheck;
    private int retryAfter;
    private int lastProgress;
    private double bestDistance;

    public WalkerRouteFinder(EntityWalking entity) {
        this(entity, null);
    }

    public WalkerRouteFinder(EntityWalking entity, Vector3 start) {
        this(entity, start, null);
    }

    public WalkerRouteFinder(EntityWalking entity, Vector3 start, Vector3 destination) {
        super(entity);
        this.start = start;
        this.destination = destination;
    }

    @Override
    public void search() {
        WalkingSearch work;
        synchronized (this) {
            if (searching || pending != null && isSearching()) {
                return;
            }
            pending = null;
            Vector3 goal = destination != null ? destination : entity.getTarget();
            if (goal == null) {
                resetNodes();
                finished = true;
                return;
            }
            work = new WalkingSearch(this, start != null ? start : entity, goal);
            searching = true;
            finished = false;
            interrupt = false;
        }
        try {
            work.run();
            synchronized (this) {
                if (!interrupt) {
                    publish(work);
                }
            }
        } finally {
            finished = true;
            searching = false;
        }
    }

    @Override
    public synchronized void resetNodes() {
        super.resetNodes();
        pending = null;
        tracked = null;
        active = null;
    }

    private void publish(WalkingSearch work) {
        nodes.clear();
        nodes.addAll(work.result);
        current = 0;
        reachable = !nodes.isEmpty();
        work.result = null;
        active = work;
        bestDistance = Double.POSITIVE_INFINITY;
    }

    /**
     * 只在实体更新时接收异步结果，换目标、传送或跨世界后丢弃旧路线。
     * <p>
     * Accept worker results on the entity tick only, discarding stale targets and teleports.
     */
    public synchronized Vector3 waypoint(Vector3 target) {
        if (level != entity.getLevel()) {
            setLevel(entity.getLevel());
        }
        Vector3 goal = destination != null ? destination : target;
        if (goal instanceof Entity other && (other.closed || !other.isAlive() || other.getLevel() != level)) {
            goal = null;
        }
        boolean changed = goal instanceof Entity || tracked instanceof Entity
                ? goal != tracked : !Objects.equals(goal, tracked);
        if (changed) {
            if (isSearching()) {
                interrupt();
            }
            pending = null;
            nodes.clear();
            current = 0;
            active = null;
            reachable = true;
            finished = false;
            tracked = goal;
            nextCheck = entity.age + Math.floorMod(entity.getId(), CHECK_INTERVAL);
        }
        if (goal == null) {
            return null;
        }
        if (pending != null && !isSearching()) {
            acceptResult(goal);
        }
        if (hasArrivedNode(entity)) {
            current++;
            bestDistance = Double.POSITIVE_INFINITY;
        }
        Vector3 point = hasNext() ? nodes.get(current).getVector3() : goal;
        double distance = point.distanceSquared(entity);
        if (distance < bestDistance) {
            bestDistance = distance;
            lastProgress = entity.age;
        }
        if (!isSearching() && entity.age >= nextCheck && goal.distanceSquared(entity) > 1) {
            requestIfNeeded(goal);
        }
        return reachable ? point : null;
    }

    private void acceptResult(Vector3 goal) {
        WalkingSearch work = pending;
        pending = null;
        finished = true;
        if (interrupt || work.result == null || work.level != level || work.goal.distanceSquared(goal) > 4
                || work.origin.distanceSquared(entity) >= 1 || work.terrainChanged()) {
            return;
        }
        publish(work);
        if (!reachable) {
            retryAfter = entity.age + RETRY_DELAY;
        }
    }

    private void requestIfNeeded(Vector3 goal) {
        nextCheck = entity.age + CHECK_INTERVAL;
        if (active != null && active.goal.distanceSquared(goal) < 1 && !active.terrainChanged()) {
            if (!reachable && entity.age < retryAfter) {
                return;
            }
            if (reachable && !entity.isCollidedHorizontally && entity.age - lastProgress < 2 * CHECK_INTERVAL) {
                return;
            }
        }
        pending = new WalkingSearch(this, start != null ? start : entity, goal);
        finished = false;
        RouteFinderThreadPool.executeRouteFinderThread(new RouteFinderSearchTask(this, pending));
    }
}
