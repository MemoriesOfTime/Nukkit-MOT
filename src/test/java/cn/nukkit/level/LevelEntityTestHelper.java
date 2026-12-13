package cn.nukkit.level;

import cn.nukkit.Server;
import cn.nukkit.entity.Entity;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.utils.collection.nb.Long2ObjectNonBlockingMap;
import org.mockito.stubbing.Answer;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

public final class LevelEntityTestHelper {
    private LevelEntityTestHelper() {}

    public static Level createMockLevel(Server server, LevelProvider provider) {
        Level level = mock(Level.class, withSettings().useConstructor(server, provider, true));
        doCallRealMethod().when(level).addCallbackBlockSet(any(java.util.function.BiConsumer.class));
        return level;
    }

    public static <T extends Level> T createMockLevel(Class<T> type, Server server, LevelProvider provider,
                                                      Answer<?> defaultAnswer, Object... extraCtorArgs) {
        Object[] args = type == Level.class ? new Object[]{server, provider, true} : extraCtorArgs;
        T level = mock(type, withSettings().useConstructor(args).defaultAnswer(defaultAnswer));
        doCallRealMethod().when(level).addCallbackBlockSet(any(java.util.function.BiConsumer.class));
        return level;
    }

    public static Long2ObjectNonBlockingMap<Entity> entities(Level level) {
        return Level.entityRegistryForTest(level);
    }
}
