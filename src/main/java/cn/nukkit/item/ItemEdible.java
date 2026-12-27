package cn.nukkit.item;

import cn.nukkit.Player;
import cn.nukkit.event.player.PlayerItemConsumeEvent;
import cn.nukkit.item.food.Food;
import cn.nukkit.item.food.FoodEffectiveInBow;
import cn.nukkit.level.Sound;
import cn.nukkit.math.Vector3;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public abstract class ItemEdible extends Item {

    public ItemEdible(int id, Integer meta, int count, String name) {
        super(id, meta, count, name);
    }

    public ItemEdible(int id) {
        super(id);
    }

    public ItemEdible(int id, Integer meta) {
        super(id, meta);
    }

    public ItemEdible(int id, Integer meta, int count) {
        super(id, meta, count);
    }

    @Override
    public boolean onClickAir(Player player, Vector3 directionVector) {
        return player.canEat(true);
    }

    @Override
    public boolean onUse(Player player, int ticksUsed) {

        Food food = Food.getByRelative(this);
        if (food != null) {
            int eatingtick = food.getEatingTickSupplier() == null ? food.getEatingTick() : food.getEatingTickSupplier().getAsInt();
            if (ticksUsed < eatingtick) {
                return false;
            }
        } else {
            if (ticksUsed < 10) {
                return false;
            }
        }

        FoodEffectiveInBow stew = this instanceof ItemSuspiciousStew && food instanceof FoodEffectiveInBow bowl ? bowl : null;
        var inventory = player.getInventory();
        long revision = stew == null ? 0 : inventory.getHeldItemRevision();
        PlayerItemConsumeEvent consumeEvent = new PlayerItemConsumeEvent(player, this);

        player.getServer().getPluginManager().callEvent(consumeEvent);
        if (consumeEvent.isCancelled()) {
            return false; // Inventory#sendContents is called in Player
        }

        if (food != null) {
            if (stew != null) {
                if (player.getInventory() != inventory || !stew.eatFromHand(player, this, revision)) return false;
            } else if (!food.eatenBy(player)) {
                return false;
            }
            player.getLevel().addSoundToViewers(player, Sound.RANDOM_BURP);
            if (stew == null && !player.isCreative() && !player.isSpectator()) {
                --this.count;
                player.getInventory().setItemInHand(this);
            }
            player.getLevel().getVibrationManager().callVibrationEvent(new cn.nukkit.level.vibration.VibrationEvent(player, player.add(0, player.getEyeHeight()), cn.nukkit.level.vibration.VibrationType.EAT));
        }
        return true;
    }

    @Override
    public boolean canRelease() {
        return true;
    }

    @Override
    public int getUseDuration() {
        Food food = Food.getByRelative(this);
        if (food != null) {
            return food.getEatingTickSupplier() == null ? food.getEatingTick() : food.getEatingTickSupplier().getAsInt();
        }
        return 10;
    }
}
