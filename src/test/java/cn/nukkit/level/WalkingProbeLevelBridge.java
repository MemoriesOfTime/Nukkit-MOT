package cn.nukkit.level;

import cn.nukkit.entity.Entity;

public final class WalkingProbeLevelBridge {
    private WalkingProbeLevelBridge() {}

    public static void beginTick(PlayerRangeMap players) {
        players.beginTick();
    }

    public static void endTick(PlayerRangeMap players) {
        players.endTick();
    }

    public static void invalidateNearbyEntitiesCache(Level level, long entityId) {
        level.invalidateNearbyEntitiesCacheForTesting(entityId);
    }

    public static Entity[] getCachedNearbyEntities(Level level, long entityId) {
        return level.getCachedNearbyEntitiesForTesting(entityId);
    }
}
