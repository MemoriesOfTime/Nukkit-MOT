package cn.nukkit.level.format.anvil;

import java.util.concurrent.locks.Lock;

public final class AnvilChunkSectionLockHelper {
    private AnvilChunkSectionLockHelper() {}

    public static Lock readLock(ChunkSection section) {
        return section.sectionLock.readLock();
    }
}
