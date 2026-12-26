package cn.nukkit.entity.route;

import cn.nukkit.entity.EntityWalking;
import cn.nukkit.level.Level;
import cn.nukkit.math.Vector3;

import java.util.ArrayList;
import java.util.Objects;

/**
 * @author zzz1999 @ MobPlugin
 */
public abstract class RouteFinder {

    protected final ArrayList<Node> nodes = new ArrayList<>();
    protected volatile boolean finished;
    protected volatile boolean searching;
    private volatile boolean queued;
    protected int current;
    protected final EntityWalking entity;
    protected Vector3 start;
    protected Vector3 destination;
    protected Level level;
    protected volatile boolean interrupt;
    protected volatile boolean reachable = true;

    RouteFinder(EntityWalking entity) {
        this.entity = Objects.requireNonNull(entity, "RouteFinder: entity can not be null");
        this.level = entity.getLevel();
    }

    synchronized boolean reserve() {
        if (isSearching()) {
            return false;
        }
        interrupt = false;
        queued = true;
        return true;
    }

    void release() {
        queued = false;
    }

    public synchronized void addNode(Node node) {
        nodes.add(node);
    }

    public synchronized void addNode(ArrayList<Node> node) {
        nodes.addAll(node);
    }

    public synchronized int getCurrent() {
        return current;
    }

    public synchronized Node getCurrentNode() {
        return hasCurrentNode() ? nodes.get(current) : null;
    }

    public Vector3 getDestination() {
        return destination;
    }

    public synchronized void setDestination(Vector3 destination) {
        if (isSearching()) {
            interrupt();
        }
        this.destination = destination;
    }

    public EntityWalking getEntity() {
        return entity;
    }

    public Level getLevel() {
        return level;
    }

    public synchronized void setLevel(Level level) {
        if (this.level != level) {
            resetNodes();
            this.level = level;
        }
    }

    public Vector3 getStart() {
        return start;
    }

    public synchronized void setStart(Vector3 start) {
        if (!isSearching()) {
            this.start = start;
        }
    }

    public synchronized boolean hasArrivedNode(Vector3 vec) {
        Node node = getCurrentNode();
        if (node == null || node.getVector3() == null || !hasNext()) {
            return false;
        }
        Vector3 point = node.getVector3();
        double dx = vec.x - point.x, dz = vec.z - point.z;
        return dx * dx + dz * dz < 1.0D;
    }

    public synchronized boolean hasCurrentNode() {
        return current < nodes.size();
    }

    public synchronized boolean hasNext() {
        return current + 1 < nodes.size() && nodes.get(current + 1) != null;
    }

    public void interrupt() {
        interrupt = true;
    }

    public boolean isFinished() {
        return finished;
    }

    public boolean isInterrupted() {
        return interrupt;
    }

    public boolean isReachable() {
        return reachable;
    }

    public boolean isSearching() {
        return queued || searching;
    }

    public synchronized Vector3 next() {
        return hasNext() ? nodes.get(++current).getVector3() : null;
    }

    public void research() {
        synchronized (this) {
            if (searching) {
                return;
            }
            nodes.clear();
            current = 0;
        }
        search();
    }

    public synchronized void resetNodes() {
        nodes.clear();
        current = 0;
        interrupt = isSearching();
        destination = null;
    }

    public abstract void search();
}
