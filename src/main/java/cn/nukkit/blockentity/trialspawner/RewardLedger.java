package cn.nukkit.blockentity.trialspawner;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 参与过本轮的玩家集合。超出容量时淘汰最早加入的条目，与宝库 rewarded_players 的上限语义一致。
 * <p>
 * Players taking part in the current round. When full, the oldest entry is evicted, matching the
 * rewarded_players cap used by vaults.
 */
public final class RewardLedger {

    private static final int MAX_PLAYERS = 128;

    private final Set<Long> players = new LinkedHashSet<>();

    public boolean add(long playerId) {
        if (!this.players.add(playerId)) {
            return false;
        }
        while (this.players.size() > MAX_PLAYERS) {
            this.removeOldest();
        }
        return true;
    }

    public boolean removeOldest() {
        var iterator = this.players.iterator();
        if (!iterator.hasNext()) {
            return false;
        }
        iterator.next();
        iterator.remove();
        return true;
    }

    public boolean isEmpty() {
        return this.players.isEmpty();
    }

    public int size() {
        return this.players.size();
    }

    public void clear() {
        this.players.clear();
    }

    public Set<Long> ids() {
        return Collections.unmodifiableSet(this.players);
    }
}
