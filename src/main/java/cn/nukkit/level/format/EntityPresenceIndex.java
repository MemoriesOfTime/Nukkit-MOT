package cn.nukkit.level.format;

import cn.nukkit.Player;

import java.util.List;

/**
 * Revision-cached entity presence query exposed by a chunk's live entity map.
 * Concurrent mutations report {@code true} conservatively so callers never skip
 * a chunk while an insertion is in flight.
 */
public interface EntityPresenceIndex {

    boolean hasAnyEntities();

    boolean hasPickupEntities(boolean itemsOnly);

    boolean hasRideableEntities();

    /**
     * Immutable player snapshot in the complete entity map's iteration order.
     * Returns null when concurrent membership mutation prevents a stable snapshot.
     * Implementations without this index retain the complete entity traversal.
     */
    default List<Player> playersInIterationOrder() {
        return null;
    }
}
