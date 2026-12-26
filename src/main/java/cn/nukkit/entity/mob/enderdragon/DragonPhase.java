package cn.nukkit.entity.mob.enderdragon;

/**
 * 末影龙战斗阶段。
 * <p>
 * Ender Dragon fight phases.
 */
public enum DragonPhase {
    HOLDING_PATTERN(0, 0.6f, false),
    STRAFE_PLAYER(1, 1.0f, false),
    LANDING_APPROACH(2, 1.0f, false),
    LANDING(3, 1.5f, false),
    TAKEOFF(4, 1.0f, false),
    SITTING_FLAMING(5, 0.6f, true),
    SITTING_SCANNING(6, 0.6f, true),
    SITTING_ATTACKING(7, 0.6f, true),
    CHARGING_PLAYER(8, 3.0f, false),
    DYING(9, 3.0f, false),
    HOVER(10, 0.6f, false);

    private final int id;
    private final float flySpeed;
    private final boolean sitting;

    DragonPhase(int id, float flySpeed, boolean sitting) {
        this.id = id;
        this.flySpeed = flySpeed;
        this.sitting = sitting;
    }

    public int getId() {
        return id;
    }

    public float getFlySpeed() {
        return flySpeed;
    }

    public boolean isSitting() {
        return sitting;
    }

    public static DragonPhase fromId(int id) {
        for (DragonPhase phase : values()) {
            if (phase.id == id) {
                return phase;
            }
        }
        return HOLDING_PATTERN;
    }
}
