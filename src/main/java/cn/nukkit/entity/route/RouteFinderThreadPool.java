package cn.nukkit.entity.route;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * @author zzz1999 @ MobPlugin
 */
public class RouteFinderThreadPool {

    private static final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            1, 1, 1, TimeUnit.SECONDS, new ArrayBlockingQueue<>(256),
            (task, pool) -> ((RouteFinderSearchTask) task).release());

    static {
        executor.allowCoreThreadTimeOut(true);
    }

    public static void executeRouteFinderThread(RouteFinderSearchTask task) {
        if (task.reserve()) {
            executor.execute(task);
        }
    }

    public static void shutdown() {
        for (Runnable task : executor.shutdownNow()) {
            ((RouteFinderSearchTask) task).release();
        }
    }
}
