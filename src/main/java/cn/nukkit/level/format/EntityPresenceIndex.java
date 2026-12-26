package cn.nukkit.level.format;

import cn.nukkit.Player;

import java.util.List;

/**
 * 区块实体索引。旧实现或写入期间保守返回 true，避免漏查实体。
 * <p>
 * Chunk entity index. Legacy implementations and ongoing writes conservatively
 * report true so callers never skip a potential match.
 */
public interface EntityPresenceIndex {

    default boolean hasAnyEntities() {
        return true;
    }

    default boolean hasPickupEntities(boolean itemsOnly) {
        return true;
    }

    default boolean hasRideableEntities() {
        return true;
    }

    /**
     * Immutable player snapshot in the complete entity map's iteration order.
     * Returns null when concurrent membership mutation prevents a stable snapshot.
     * Implementations without this index retain the complete entity traversal.
     */
    default List<Player> playersInIterationOrder() {
        return null;
    }
}
