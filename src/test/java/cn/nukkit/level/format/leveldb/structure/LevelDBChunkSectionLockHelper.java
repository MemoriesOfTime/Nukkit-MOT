package cn.nukkit.level.format.leveldb.structure;

import java.util.concurrent.locks.Lock;

public final class LevelDBChunkSectionLockHelper {
    private LevelDBChunkSectionLockHelper() {}

    public static Lock readLock(LevelDBChunkSection section) {
        return section.readLock;
    }
}
