package cn.nukkit.level.format.generic;

import cn.nukkit.level.Level;

public final class BaseLevelProviderTestHelper {
    private BaseLevelProviderTestHelper() {}

    public static void bindLevel(BaseLevelProvider provider, Level level) {
        provider.level = level;
    }
}
