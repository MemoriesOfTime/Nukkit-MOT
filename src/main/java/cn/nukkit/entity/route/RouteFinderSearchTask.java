package cn.nukkit.entity.route;

/**
 * @author zzz1999 @ MobPlugin
 */
public class RouteFinderSearchTask implements Runnable {
    private final RouteFinder route;
    private final WalkingSearch work;
    private boolean reserved;

    public RouteFinderSearchTask(RouteFinder route) {
        this(route, null);
    }

    RouteFinderSearchTask(RouteFinder route, WalkingSearch work) {
        this.route = route;
        this.work = work;
    }

    boolean reserve() {
        if (route == null || !route.reserve()) {
            return false;
        }
        reserved = true;
        return true;
    }

    void release() {
        reserved = false;
        route.release();
    }

    @Override
    public void run() {
        if (!reserved && !reserve()) {
            return;
        }
        try {
            if (route.isInterrupted()) {
                return;
            }
            if (work == null) {
                route.research();
            } else {
                work.run();
            }
        } finally {
            release();
        }
    }
}
