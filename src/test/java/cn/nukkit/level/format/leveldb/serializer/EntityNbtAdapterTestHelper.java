package cn.nukkit.level.format.leveldb.serializer;

import cn.nukkit.entity.Entity;

public final class EntityNbtAdapterTestHelper {
    private EntityNbtAdapterTestHelper() {}

    public static boolean isSavable(Entity entity) {
        return EntityNbtAdapter.isSavable(entity);
    }
}
