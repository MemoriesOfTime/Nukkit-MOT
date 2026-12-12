package cn.nukkit.level.format.leveldb;

import cn.nukkit.level.Level;

public final class LevelDBProviderTestHelper {
    private LevelDBProviderTestHelper() {}

    public static void bindLevel(LevelDBProvider provider, Level level) {
        provider.level = level;
    }
}
