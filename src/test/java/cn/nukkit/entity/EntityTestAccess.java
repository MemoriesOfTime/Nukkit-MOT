package cn.nukkit.entity;

import cn.nukkit.Server;

/** Package-local test access to protected {@link Entity} and {@link BaseEntity} fields. */
public final class EntityTestAccess {
    private EntityTestAccess() {}

    public static void setServer(Entity entity, Server server) {
        entity.server = server;
    }

    public static void setAttackDelay(BaseEntity entity, int attackDelay) {
        entity.attackDelay = attackDelay;
    }
}
