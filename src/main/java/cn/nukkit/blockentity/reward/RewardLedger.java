package cn.nukkit.blockentity.reward;

import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.LongTag;

import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 按插入顺序记录的玩家 id 集合，超过容量时淘汰最早加入的一项（宝库的 rewarded_players 上限 128）。
 * <p>
 * An insertion-ordered player id set that evicts the oldest entry once full (Bedrock caps a vault's
 * rewarded_players at 128).
 */
public final class RewardLedger {

    public static final int MAX_ENTRIES = 128;

    private final Set<Long> entries = new LinkedHashSet<>();

    public boolean contains(long id) {
        return this.entries.contains(id);
    }

    public void add(long id) {
        if (!this.entries.add(id)) {
            return;
        }
        if (this.entries.size() > MAX_ENTRIES) {
            Iterator<Long> iterator = this.entries.iterator();
            iterator.next();
            iterator.remove();
        }
    }

    public int size() {
        return this.entries.size();
    }

    public void clear() {
        this.entries.clear();
    }

    public void readFrom(CompoundTag parent, String name) {
        this.entries.clear();
        for (LongTag tag : parent.getList(name, LongTag.class).getAll()) {
            // 走 add 以套用 128 上限，损坏/恶意存档不能撑出无界集合。
            // Go through add so the 128-entry cap applies; a corrupt world cannot grow it unbounded.
            this.add(tag.data);
        }
    }

    public void writeTo(CompoundTag parent, String name) {
        ListTag<LongTag> list = new ListTag<>(name);
        for (long id : this.entries) {
            list.add(new LongTag(id));
        }
        parent.putList(list);
    }
}
