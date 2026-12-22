package cn.nukkit;

import cn.nukkit.entity.Attribute;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.event.entity.EntityDamageEvent.DamageCause;
import cn.nukkit.event.entity.EntityRegainHealthEvent;
import cn.nukkit.event.player.PlayerFoodLevelChangeEvent;
import cn.nukkit.item.food.Food;
import cn.nukkit.level.GameRule;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.potion.Effect;
import org.jetbrains.annotations.ApiStatus;

/**
 * This class handles player's food.
 *
 * Created by funcraft on 2015/11/11.
 */
public class PlayerFood {

    private static final float DEFAULT_SATURATION = 5;
    private static final float MAX_EXHAUSTION = 20;
    private static final String EXHAUSTION_TAG = "foodExhaustionLevel";

    private int foodLevel;
    private float foodSaturationLevel;
    private short foodTickTimer = 0;
    private double foodExpLevel;
    private boolean applyingBedrockExhaustion;

    private final Player player;

    public PlayerFood(Player player, int foodLevel, float foodSaturationLevel) {
        this.player = player;
        this.foodLevel = foodLevel;
        this.foodSaturationLevel = foodSaturationLevel;
        // 代理插件可能自行处理登录，之后创建的临时对象不能重复读取存档。
        // Proxies may handle login themselves. Later, standalone instances must start fresh.
        if (player != null && !player.loggedIn && player.foodData == null && player.namedTag != null) {
            this.foodExpLevel = readExhaustion(player.namedTag);
        }
    }

    PlayerFood(Player player, CompoundTag data) {
        this.player = player;
        data.putIntIfAbsent("foodLevel", 20);
        data.putFloatIfAbsent("foodSaturationLevel", DEFAULT_SATURATION);
        this.foodLevel = data.getInt("foodLevel");
        this.foodSaturationLevel = data.getFloat("foodSaturationLevel");
        this.foodExpLevel = readExhaustion(data);
    }

    private static float readExhaustion(CompoundTag data) {
        if (!data.containsNumber(EXHAUSTION_TAG)) return 0;
        float exhaustion = data.getFloat(EXHAUSTION_TAG);
        return Float.isFinite(exhaustion) ? Math.max(0, Math.min(MAX_EXHAUSTION, exhaustion)) : 0;
    }

    void save(CompoundTag data) {
        data.putInt("foodLevel", this.getLevel());
        data.putFloat("foodSaturationLevel", this.getFoodSaturationLevel());
        if (!data.contains(EXHAUSTION_TAG) || data.containsNumber(EXHAUSTION_TAG)) {
            data.putFloat(EXHAUSTION_TAG, this.getExhaustion());
        }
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

    float getExhaustion() {
        return (float) this.foodExpLevel;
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

    /**
     * 插件可以在食物事件中调用，重置时不再派发事件。
     * <p>
     * Plugins may call this inside a food listener, so a reset must not fire another event.
     */
    public void reset() {
        this.foodLevel = 20;
        this.foodSaturationLevel = 20;
        this.foodExpLevel = 0;
        this.foodTickTimer = 0;
        this.sendFoodLevel();
    }

    void resetOnRespawn() {
        this.foodExpLevel = 0;
        this.foodTickTimer = 0;
        this.setLevel(getMaxLevel(), DEFAULT_SATURATION);
    }

    public void sendFoodLevel(int foodLevel) {
        if (this.player.spawned) {
            this.player.setAttribute(Attribute.getAttribute(Attribute.MAX_HUNGER).setValue(foodLevel).setDefaultValue(getMaxLevel()));
        }
    }

    public void update(int tickDiff) {
        if (!this.player.isFoodEnabled() || !this.player.isAlive()) return;
        int difficulty = this.player.getServer().getDifficulty();

        Effect saturation = this.player.getEffect(Effect.SATURATION);
        if (saturation != null && this.foodLevel < getMaxLevel()) {
            int ticks = Math.min(tickDiff, saturation.getDuration());
            this.addFoodLevel((saturation.getAmplifier() + 1) * ticks, 0);
        }
        Effect hunger = this.player.getEffect(Effect.HUNGER);
        if (hunger != null) {
            int ticks = Math.min(tickDiff, hunger.getDuration());
            this.addBedrockExhaustion(0.005 * (hunger.getAmplifier() + 1) * ticks);
        }

        if (difficulty == 0) {
            this.foodTickTimer = 0;
            if (this.foodLevel < getMaxLevel() && this.player.age % 10 == 0) {
                this.addFoodLevel(1, 0);
            }
        } else {
            this.updateHealth(tickDiff, difficulty);
        }
        // 基岩版每刻最多扣一点，超过阈值的消耗留到下一刻。
        // Bedrock consumes at most one point per tick, carrying excess exhaustion forward.
        if (this.foodExpLevel >= 4) {
            this.foodExpLevel -= 4;
            if (this.foodSaturationLevel > 0 || difficulty != 0) {
                this.useHunger(1);
            }
        }
    }

    private void updateHealth(int tickDiff, int difficulty) {
        boolean regenerate = this.foodLevel >= 18 && this.player.getHealth() < this.player.getMaxHealth()
                && this.player.getLevel().getGameRules().getBoolean(GameRule.NATURAL_REGENERATION);
        if (!regenerate && this.foodLevel > 0) {
            this.foodTickTimer = 0;
            return;
        }
        this.foodTickTimer += tickDiff;
        if (this.foodTickTimer < 80) return;
        this.foodTickTimer = 0;

        if (regenerate) {
            EntityRegainHealthEvent event = new EntityRegainHealthEvent(this.player, 1, EntityRegainHealthEvent.CAUSE_EATING);
            this.player.heal(event);
            if (!event.isCancelled()) {
                this.addBedrockExhaustion(6);
            }
        } else {
            int minimumHealth = difficulty == 1 ? 10 : difficulty == 2 ? 1 : 0;
            if (this.player.getHealth() > minimumHealth) {
                this.player.attack(new EntityDamageEvent(this.player, DamageCause.HUNGER, 1));
            }
        }
    }

    /**
     * 插件调用时立即结算新增的消耗，保留游戏内已排队的整点消耗。
     * <p>
     * Settle plugin charges immediately, leaving whole points queued by gameplay for their ticks.
     */
    public void updateFoodExpLevel(double use) {
        if (!this.player.isFoodEnabled() || !Double.isFinite(use)) return;
        if (this.applyingBedrockExhaustion) {
            // 基岩版逐次按单精度累加，否则饥饿 I 第 800 刻的扣减会延后一刻。
            // Float accumulation keeps the Hunger I deduction on tick 800.
            this.foodExpLevel = Math.max(0, Math.min(MAX_EXHAUSTION, (float) this.foodExpLevel + (float) use));
            return;
        }
        if (this.player.getServer().getDifficulty() == 0 || this.player.hasEffect(Effect.SATURATION)) return;

        double queued = Math.max(0, this.foodExpLevel - this.foodExpLevel % 4);
        this.foodExpLevel += use;
        // 极大值减 4 可能不变，最多结算两条满值储备，并保留余量。
        // Subtracting 4 may not change a huge double. Bound the work to full food and saturation bars.
        int remaining = 2 * this.getMaxLevel();
        while (this.foodExpLevel >= queued + 4) {
            if (remaining-- <= 0) {
                this.foodExpLevel = queued + this.foodExpLevel % 4;
                break;
            }
            this.foodExpLevel -= 4;
            this.useHunger(1);
        }
    }

    /**
     * 游戏内消耗仍经过插件覆写的入口，结算延迟到下一刻。
     * <p>
     * Route gameplay costs through plugin overrides while deferring settlement to the food tick.
     */
    @ApiStatus.Internal
    public void addBedrockExhaustion(double use) {
        boolean previous = this.applyingBedrockExhaustion;
        this.applyingBedrockExhaustion = true;
        try {
            this.updateFoodExpLevel(use);
        } finally {
            this.applyingBedrockExhaustion = previous;
        }
    }

    public void setFoodLevel(int foodLevel) {
        setLevel(foodLevel);
    }

    public void setFoodLevel(int foodLevel, float saturationLevel) {
        setLevel(foodLevel, saturationLevel);
    }
}
