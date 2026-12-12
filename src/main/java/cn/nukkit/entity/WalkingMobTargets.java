package cn.nukkit.entity;

import cn.nukkit.Player;
import cn.nukkit.entity.mob.*;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.EntityPresenceIndex;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.NukkitMath;
import cn.nukkit.math.SimpleAxisAlignedBB;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Ordered player candidates for stock hostiles whose canTarget rejects every non-player. */
final class WalkingMobTargets {
    // Exact classes only: a subclass may accept villagers, golems or other mobs.
    static final Set<Class<? extends EntityWalking>> PLAYER_ONLY = Set.of(
            EntityZombie.class, EntityHusk.class, EntityCreeper.class,
            EntitySpider.class, EntityCaveSpider.class, EntityWitch.class,
            EntitySkeleton.class, EntityStray.class, EntityVindicator.class);

    private WalkingMobTargets() {
    }

    static Entity[] nearby(EntityWalking mob) {
        Level level = mob.getLevel();
        if (PLAYER_ONLY.contains(mob.getClass()) && level.getClass() == Level.class
                && mob.boundingBox.getClass() == SimpleAxisAlignedBB.class && !mob.isInLove()) {
            Player[] players = residents(level, mob.boundingBox, EntityRanges.getTargetSearchRange(mob));
            if (players != null) return players;
        }
        return level.getNearbyEntities(EntityRanges.createTargetSearchBox(mob), mob, false, true);
    }

    // Cache membership only. Recheck live bounds on each scheduled search, and finish
    // collecting before targetOption callbacks can move players or change the world.
    private static Player[] residents(Level level, AxisAlignedBB box, int radius) {
        LevelProvider provider = level.getProvider();
        if (provider == null) return null;
        double x0 = box.getMinX() - radius, x1 = box.getMaxX() + radius;
        double y0 = box.getMinY() - radius, y1 = box.getMaxY() + radius;
        double z0 = box.getMinZ() - radius, z1 = box.getMaxZ() + radius;
        int minX = NukkitMath.floorDouble((x0 - 2) * 0.0625);
        int maxX = NukkitMath.floorDouble((x1 + 2) * 0.0625);
        int minZ = NukkitMath.floorDouble((z0 - 2) * 0.0625);
        int maxZ = NukkitMath.floorDouble((z1 + 2) * 0.0625);
        Player first = null;
        ArrayList<Player> found = null;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                // Same resident lookup as Level.getChunkEntities(x, z, false) on a native Level.
                FullChunk chunk = provider.getLoadedChunk(Level.chunkHash(x, z));
                if (chunk == null) continue;
                Map<Long, Entity> entities = chunk.getEntities();
                if (!(entities instanceof EntityPresenceIndex index)) {
                    if (entities.isEmpty()) continue;
                    return null;
                }
                List<Player> players = index.playersInIterationOrder();
                if (players == null) return null;
                for (int i = 0; i < players.size(); i++) {
                    Player player = players.get(i);
                    if (player.getClass() != Player.class || player.boundingBox.getClass() != SimpleAxisAlignedBB.class) {
                        return null;
                    }
                    if (!player.boundingBox.intersectsWith(x0, y0, z0, x1, y1, z1)) continue;
                    if (first == null) {
                        first = player;
                    } else {
                        if (found == null) {
                            found = new ArrayList<>(4);
                            found.add(first);
                        }
                        found.add(player);
                    }
                }
            }
        }
        if (first == null) return Player.EMPTY_ARRAY;
        return found == null ? new Player[]{first} : found.toArray(Player.EMPTY_ARRAY);
    }
}
