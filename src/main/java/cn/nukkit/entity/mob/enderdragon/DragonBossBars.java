package cn.nukkit.entity.mob.enderdragon;

import cn.nukkit.Player;
import cn.nukkit.entity.EntityBoss;
import cn.nukkit.entity.mob.EntityEnderDragon;
import cn.nukkit.network.protocol.BossEventPacket;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * 战斗龙和独立龙共用的血条，按玩家连接跟踪。
 * <p>
 * Both fight and standalone dragons track bars per player connection.
 */
public final class DragonBossBars {

    // 原生血条绑定龙本身，不需要额外实体。 / Native bars use the dragon itself and need no dummy.
    private final Set<Player> viewers = Collections.newSetFromMap(new IdentityHashMap<>());
    private float lastPercent = -1;

    void updateViewers(Set<Player> players, EntityEnderDragon dragon) {
        for (Player viewer : new ArrayList<>(this.viewers)) {
            if (!players.contains(viewer)) {
                this.hide(viewer, dragon.getId());
            }
        }
        for (Player player : players) {
            if (!this.viewers.contains(player)) {
                this.show(player, dragon);
            }
        }
    }

    public void show(Player player, EntityEnderDragon dragon) {
        this.viewers.add(player);
        BossEventPacket show = packet(dragon, BossEventPacket.TYPE_SHOW, healthPercent(dragon));
        EntityBoss.sendBossBar(player, show, dragon.getMaxHealth());
    }

    public void updateHealth(EntityEnderDragon dragon) {
        float percent = healthPercent(dragon);
        if (this.lastPercent == percent) {
            return;
        }
        this.lastPercent = percent;
        BossEventPacket update = packet(dragon, BossEventPacket.TYPE_HEALTH_PERCENT, percent);
        int maxHealth = dragon.getMaxHealth();
        for (Player player : new ArrayList<>(this.viewers)) {
            if (this.viewers.contains(player)) {
                EntityBoss.sendBossBar(player, update, maxHealth);
            }
        }
    }

    public void hide(Player player, long dragonId) {
        if (!this.viewers.remove(player)) {
            return;
        }
        BossEventPacket packet = new BossEventPacket();
        packet.bossEid = dragonId;
        packet.type = BossEventPacket.TYPE_HIDE;
        player.dataPacket(packet);
    }

    public void hideAll(long dragonId) {
        if (this.viewers.isEmpty()) {
            return;
        }
        for (Player viewer : new ArrayList<>(this.viewers)) {
            this.hide(viewer, dragonId);
        }
        this.lastPercent = -1;
    }

    private static float healthPercent(EntityEnderDragon dragon) {
        return dragon.getMaxHealth() <= 0 ? 0 : dragon.getHealth() / dragon.getMaxHealth();
    }

    private static BossEventPacket packet(EntityEnderDragon dragon, int type, float percent) {
        BossEventPacket packet = new BossEventPacket();
        packet.bossEid = dragon.getId();
        packet.type = type;
        packet.title = dragon.getName();
        packet.filteredTitle = packet.title;
        packet.healthPercent = percent;
        return packet;
    }
}
