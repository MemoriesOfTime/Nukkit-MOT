package cn.nukkit.entity.mob.enderdragon;

import cn.nukkit.Player;
import cn.nukkit.entity.mob.EntityEnderDragon;
import cn.nukkit.network.protocol.BossEventPacket;
import cn.nukkit.utils.DummyBossBar;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 战斗龙和独立龙共用的血条，按玩家连接跟踪。
 * <p>
 * Both fight and standalone dragons track bars per player connection.
 */
public final class DragonBossBars {

    // 原生血条绑定龙本身，不需要额外实体。 / Native bars use the dragon itself and need no dummy.
    private final Map<Player, DummyBossBar> viewers = new IdentityHashMap<>();
    private float lastPercent = -1;

    void updateViewers(Set<Player> players, EntityEnderDragon dragon, boolean vanilla) {
        for (Player viewer : new ArrayList<>(this.viewers.keySet())) {
            if (!players.contains(viewer)) {
                this.hide(viewer, dragon.getId());
            }
        }
        for (Player player : players) {
            if (!this.hasBar(player, vanilla)) {
                this.show(player, dragon, vanilla);
            }
        }
    }

    private boolean hasBar(Player player, boolean vanilla) {
        return this.viewers.containsKey(player) && (this.viewers.get(player) == null) == vanilla;
    }

    public void show(Player player, EntityEnderDragon dragon, boolean vanilla) {
        if (!this.hasBar(player, vanilla)) {
            this.hide(player, dragon.getId());
        } else if (!vanilla) {
            return;
        }
        float percent = healthPercent(dragon);
        if (vanilla) {
            this.viewers.put(player, null);
            player.dataPacket(packet(dragon, BossEventPacket.TYPE_SHOW, percent));
        } else {
            DummyBossBar bar = new DummyBossBar.Builder(player).text(dragon.getName()).length(percent * 100).build();
            this.viewers.put(player, bar);
            player.createBossBar(bar);
        }
    }

    public void updateHealth(EntityEnderDragon dragon) {
        float percent = healthPercent(dragon);
        if (this.lastPercent == percent) {
            return;
        }
        this.lastPercent = percent;
        for (Player player : new ArrayList<>(this.viewers.keySet())) {
            if (!this.viewers.containsKey(player)) {
                continue;
            }
            DummyBossBar bar = this.viewers.get(player);
            if (bar == null) {
                player.dataPacket(packet(dragon, BossEventPacket.TYPE_HEALTH_PERCENT, percent));
            } else {
                bar.setLength(percent * 100);
            }
        }
    }

    public void hide(Player player, long dragonId) {
        if (!this.viewers.containsKey(player)) {
            return;
        }
        DummyBossBar bar = this.viewers.remove(player);
        if (bar != null) {
            player.removeBossBar(bar.getBossBarId());
        } else {
            BossEventPacket packet = new BossEventPacket();
            packet.bossEid = dragonId;
            packet.type = BossEventPacket.TYPE_HIDE;
            player.dataPacket(packet);
        }
    }

    public void hideAll(long dragonId) {
        if (this.viewers.isEmpty()) {
            return;
        }
        for (Player viewer : new ArrayList<>(this.viewers.keySet())) {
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
