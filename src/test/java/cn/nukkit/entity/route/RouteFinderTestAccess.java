package cn.nukkit.entity.route;

import java.util.concurrent.locks.ReentrantReadWriteLock;

/** Package-local test access for route finder lifecycle tests without private reflection. */
public final class RouteFinderTestAccess {
    private RouteFinderTestAccess() {}

    public static boolean tryQueue(RouteFinderSearchTask task) {
        return task.tryQueue();
    }

    public static void discardQueued(RouteFinderSearchTask task) {
        task.discardQueued();
    }

    public static void setLock(RouteFinder route, ReentrantReadWriteLock lock) {
        route.lock = lock;
    }

    public static void setSearching(RouteFinder route, boolean searching) {
        route.searching = searching;
    }

    public static void setFinished(RouteFinder route, boolean finished) {
        route.finished = finished;
    }
}
