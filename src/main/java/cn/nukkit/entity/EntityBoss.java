package cn.nukkit.entity;

import cn.nukkit.Player;
import cn.nukkit.network.protocol.BossEventPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.protocol.UpdateAttributesPacket;

public interface EntityBoss {

    static void sendBossBar(Player player, BossEventPacket event, int maxHealth) {
        if (player.protocol >= ProtocolInfo.v1_2_0) {
            player.dataPacket(event);
            return;
        }

        // 旧版 BossEvent 只携带实体 ID 和事件类型，血条进度取自实体生命值。
        // Legacy BossEvent carries only the actor ID and event type. The bar reads the actor's health.
        if (event.type == BossEventPacket.TYPE_SHOW || event.type == BossEventPacket.TYPE_HEALTH_PERCENT) {
            UpdateAttributesPacket attributes = new UpdateAttributesPacket();
            attributes.entityId = event.bossEid;
            attributes.entries = new Attribute[]{Attribute.getAttribute(Attribute.MAX_HEALTH)
                    .setMaxValue(Math.max(0, maxHealth)).setValue(event.healthPercent * maxHealth)};
            player.dataPacket(attributes);
        }
        if (event.type != BossEventPacket.TYPE_HEALTH_PERCENT) {
            player.dataPacket(event);
        }
    }
}
