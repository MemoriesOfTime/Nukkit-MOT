package cn.nukkit.event.inventory;

import cn.nukkit.entity.item.EntityXPOrb;
import cn.nukkit.event.Cancellable;
import cn.nukkit.event.HandlerList;
import cn.nukkit.inventory.Inventory;

/**
 * Fired when a player's inventory is about to pick up an {@link EntityXPOrb},
 * immediately before the orb is closed and before Mending repair or player XP
 * is applied.
 * <p>
 * Cancelling this event prevents the orb from being consumed and guarantees that
 * neither Mending durability changes nor player experience changes occur for this
 * pickup attempt.
 */
public class InventoryPickupExperienceEvent extends InventoryEvent implements Cancellable {
    private static final HandlerList handlers = new HandlerList();
    private final EntityXPOrb experienceOrb;

    public static HandlerList getHandlers() {
        return handlers;
    }

    public InventoryPickupExperienceEvent(Inventory inventory, EntityXPOrb experienceOrb) {
        super(inventory);
        this.experienceOrb = experienceOrb;
    }

    public EntityXPOrb getExperienceOrb() {
        return experienceOrb;
    }
}
