package cn.nukkit;

import cn.nukkit.entity.Attribute;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.event.entity.EntityDamageEvent.DamageCause;
import cn.nukkit.event.entity.EntityRegainHealthEvent;
import cn.nukkit.event.player.PlayerFoodLevelChangeEvent;
import cn.nukkit.item.food.Food;
import cn.nukkit.level.GameRule;
import cn.nukkit.potion.Effect;

/**
 * This class handles player's food.
 *
 * Created by funcraft on 2015/11/11.
 */
public class PlayerFood {

    private int foodLevel;
    private float foodSaturationLevel;
    private short foodTickTimer = 0;
    private double foodExpLevel = 0;

    private final Player player;

    public PlayerFood(Player player, int foodLevel, float foodSaturationLevel) {
        this.player = player;
        this.foodLevel = foodLevel;
        this.foodSaturationLevel = foodSaturationLevel;
    }

    public Player getPlayer() {
        return this.player;
    }

    public int getLevel() {
        return this.foodLevel;
    }

    public int getMaxLevel() {
        return 20;
    }

    public void setLevel(int foodLevel) {
        this.setLevel(foodLevel, -1);
    }

    public void setLevel(int foodLevel, float saturationLevel) {
        if (foodLevel > 20) {
            foodLevel = 20;
        }

        if (foodLevel < 0) {
            foodLevel = 0;
        }

        PlayerFoodLevelChangeEvent ev = new PlayerFoodLevelChangeEvent(this.player, foodLevel, saturationLevel);
        this.player.getServer().getPluginManager().callEvent(ev);
        if (ev.isCancelled()) {
            this.sendFoodLevel(this.foodLevel);
            return;
        }
        int foodLevel0 = ev.getFoodLevel();
        float fsl = ev.getFoodSaturationLevel();
        if (fsl != -1) {
            if (fsl > foodLevel0) fsl = foodLevel0;
            this.foodSaturationLevel = fsl;
        }
        int previousFoodLevel = this.foodLevel;
        this.foodLevel = foodLevel0;
        if (this.player.isFoodEnabled() && previousFoodLevel > 6 && this.foodLevel <= 6 && this.player.isSprinting()) {
            this.player.setSprinting(false);
        }
        this.sendFoodLevel();
    }

    public float getFoodSaturationLevel() {
        return this.foodSaturationLevel;
    }

    public void setFoodSaturationLevel(float fsl) {
        if (fsl > this.foodLevel) fsl = this.foodLevel;
        if (fsl < 0) fsl = 0;
        PlayerFoodLevelChangeEvent ev = new PlayerFoodLevelChangeEvent(this.player, this.foodLevel, fsl);
        this.player.getServer().getPluginManager().callEvent(ev);
        if (ev.isCancelled()) {
            return;
        }
        fsl = ev.getFoodSaturationLevel();
        this.foodSaturationLevel = fsl;
    }

    public void useHunger() {
        this.useHunger(1);
    }

    public void useHunger(int amount) {
        float sfl = this.foodSaturationLevel;
        int foodLevel = this.foodLevel;
        if (sfl > 0) {
            float newSfl = sfl - amount;
            if (newSfl < 0) newSfl = 0;
            this.setFoodSaturationLevel(newSfl);
        } else {
            this.setLevel(foodLevel - amount);
        }
    }

    public void addFoodLevel(Food food) {
        this.addFoodLevel(food.getRestoreFood(), food.getRestoreSaturation());
    }

    public void addFoodLevel(int foodLevel, float fsl) {
        this.setLevel(this.foodLevel + foodLevel, this.foodSaturationLevel + fsl);
    }

    public void sendFoodLevel() {
        this.sendFoodLevel(this.foodLevel);
    }

    public void reset() {
        this.foodLevel = 20;
        this.foodSaturationLevel = 20;
        this.foodExpLevel = 0;
        this.foodTickTimer = 0;
        this.sendFoodLevel();
    }

    public void sendFoodLevel(int foodLevel) {
        if (this.player.spawned) {
            this.player.setAttribute(Attribute.getAttribute(Attribute.MAX_HUNGER).setValue(foodLevel).setDefaultValue(getMaxLevel()));
        }
    }

    public void update(int tickDiff) {
        if (!this.player.isFoodEnabled()) return;
        if (this.player.isAlive()) {
            int diff = Server.getInstance().getDifficulty();
            // Peaceful mode healing is handled in Player.java
            if (diff == 0) return;

            if (this.foodLevel > 17) {
                this.foodTickTimer += tickDiff;
                if (this.foodTickTimer >= 80) {
                    if (this.player.getLevel().getGameRules().getBoolean(GameRule.NATURAL_REGENERATION)
                            && this.player.getHealth() < this.player.getMaxHealth()) {
                        EntityRegainHealthEvent ev = new EntityRegainHealthEvent(this.player, 1, EntityRegainHealthEvent.CAUSE_EATING);
                        this.player.heal(ev);
                        if (!ev.isCancelled()) {
                            this.updateFoodExpLevel(6);
                        }
                    }
                    this.foodTickTimer = 0;
                }
            } else if (this.foodLevel <= 0) {
                this.foodTickTimer += tickDiff;
                if (this.foodTickTimer >= 80) {
                    EntityDamageEvent ev = new EntityDamageEvent(this.player, DamageCause.HUNGER, 1);
                    float now = this.player.getHealth();
                    if (diff == 1) {
                        if (now > 10) this.player.attack(ev);
                    } else if (diff == 2) {
                        if (now > 1) this.player.attack(ev);
                    } else {
                        this.player.attack(ev);
                    }

                    this.foodTickTimer = 0;
                }
            } else {
                this.foodTickTimer = 0;
            }

            if (this.player.hasEffect(Effect.HUNGER)) {
                this.updateFoodExpLevel(0.005 * (this.getPlayer().getEffect(Effect.HUNGER).getAmplifier() + 1) * tickDiff);
            }
        }
    }

    public void updateFoodExpLevel(double use) {
        if (!this.player.isFoodEnabled()) return;
        if (Server.getInstance().getDifficulty() == 0) return;
        if (this.player.hasEffect(Effect.SATURATION)) return;
        this.foodExpLevel += use;
        // Wiki: exhaustion resets when it "reaches" 4.0, and overflow carries over
        while (this.foodExpLevel >= 4) {
            this.useHunger(1);
            this.foodExpLevel -= 4;
        }
    }

    public void setFoodLevel(int foodLevel) {
        setLevel(foodLevel);
    }

    public void setFoodLevel(int foodLevel, float saturationLevel) {
        setLevel(foodLevel, saturationLevel);
    }
}
