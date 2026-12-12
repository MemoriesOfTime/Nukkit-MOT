package cn.nukkit.event.player;

import cn.nukkit.Player;
import cn.nukkit.event.Cancellable;
import cn.nukkit.event.HandlerList;
import cn.nukkit.item.ItemSpear;

/**
 * 长矛 Lunge 附魔的冲量：戳刺结算之后、位移/音效/消耗之前触发；取消只会吞掉冲量。
 * <p>
 * A spear's Lunge impulse, after the jab and before motion, sound and exhaustion.
 * Cancelling this event keeps the jab and its damage intact; a charge attack never lunges.
 */
public final class PlayerSpearLungeEvent extends PlayerEvent implements Cancellable {
    private static final HandlerList handlers = new HandlerList();

    public static HandlerList getHandlers() {
        return handlers;
    }

    private final ItemSpear spear;

    public PlayerSpearLungeEvent(Player player, ItemSpear spear) {
        this.player = player;
        this.spear = spear;
    }

    public ItemSpear getSpear() {
        return this.spear;
    }
}
