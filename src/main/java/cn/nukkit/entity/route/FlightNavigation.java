package cn.nukkit.entity.route;

import cn.nukkit.entity.EntityFlying;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.BlockVector3;
import it.unimi.dsi.fastutil.ints.Int2ByteOpenHashMap;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * 世界主线程在同一刻内共享寻路结果，飞行实体仍独立检查下一段航线和目标。
 * <p>
 * Shares searches on the level tick thread. Each flyer still validates its next segment and target.
 */
public final class FlightNavigation {
    private static final int MAX_SEARCHES = 48;
    private final Map<BaseFullChunk, Terrain> terrain = new IdentityHashMap<>();
    private int searches;

    /**
     * 目标按值作为同一刻的缓存键，搜索只依赖世界、起点格和目标。
     * <p>
     * Goals are tick-local cache keys. Search only by level, start cell and goal.
     */
    public interface Goal {
        FlightPath find(EntityFlying flyer);
    }

    public record Point(BlockVector3 cell) implements Goal {
        @Override
        public FlightPath find(EntityFlying flyer) {
            return FlightPath.plan(flyer, Map.of(cell, cell.asVector3()));
        }
    }

    private record Request(BlockVector3 start, Goal goal, double offset) {}

    public record Result(FlightPath flight, boolean deferred) {
        private static final Result UNREACHABLE = new Result(null, false);
        private static final Result DEFERRED = new Result(null, true);
    }

    public void reset() {
        searches = 0;
        terrain.clear();
    }

    public boolean busy() {
        return searches >= MAX_SEARCHES;
    }

    public Result findRoute(EntityFlying flyer, Goal goal) {
        BaseFullChunk origin = flyer.level.getChunkIfLoaded(flyer.getChunkX(), flyer.getChunkZ());
        // 同一格内不同位置的飞行实体可能只有一只碰到水，不能共享这种失败。
        // A flyer touching water must not invalidate a clear start in the same cell.
        if (origin == null || !origin.isGenerated() || !FlightPath.fitsCell(flyer) || !FlightPath.clear(flyer, flyer)) {
            return Result.UNREACHABLE;
        }
        Map<Request, FlightPath> routes = terrain(origin).routes;
        Request request = new Request(flyer.asBlockVector3(), goal, FlightPath.offset(flyer));
        if (routes.containsKey(request)) {
            FlightPath cached = routes.get(request);
            return cached == null ? Result.UNREACHABLE : new Result(new FlightPath(cached), false);
        }
        if (busy()) {
            return Result.DEFERRED;
        }
        searches++;
        FlightPath flight = goal.find(flyer);
        routes.put(request, flight);
        return flight == null ? Result.UNREACHABLE : new Result(new FlightPath(flight), false);
    }

    Terrain terrain(BaseFullChunk chunk) {
        Terrain cached = terrain.get(chunk);
        if (cached == null || cached.version != chunk.getModificationVersion()) {
            cached = new Terrain(chunk.getModificationVersion());
            terrain.put(chunk, cached);
        }
        return cached;
    }

    static final class Terrain {
        final long version;
        final Map<Request, FlightPath> routes = new HashMap<>();
        final Int2ByteOpenHashMap clearance = new Int2ByteOpenHashMap();

        Terrain(long version) {
            this.version = version;
        }
    }
}
