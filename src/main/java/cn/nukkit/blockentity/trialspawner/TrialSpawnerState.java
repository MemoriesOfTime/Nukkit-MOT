package cn.nukkit.blockentity.trialspawner;

/**
 * 试炼刷怪笼的运行阶段，序号即方块状态 trial_spawner_state 的取值。
 * <p>
 * Trial spawner phase; the ordinal is the value of the block's trial_spawner_state property.
 */
public enum TrialSpawnerState {
    INACTIVE,
    WAITING_FOR_PLAYERS,
    ACTIVE,
    WAITING_FOR_REWARD_EJECTION,
    EJECTING_REWARD,
    COOLDOWN;

    private static final TrialSpawnerState[] VALUES = values();

    public static TrialSpawnerState byOrdinal(int ordinal) {
        return ordinal >= 0 && ordinal < VALUES.length ? VALUES[ordinal] : INACTIVE;
    }

    /**
     * 只有这两个阶段会播放环境音并向外展示旋转生物。
     * <p>
     * Only these two phases play the ambient sound and display a spinning mob.
     */
    public boolean isCapableOfSpawning() {
        return this == WAITING_FOR_PLAYERS || this == ACTIVE;
    }

    /**
     * 方块光照：等待 4，激活与发奖 8，其余 0，与原版 {@code TrialSpawnerState#lightLevel} 一致。
     * <p>
     * Block light: 4 while waiting, 8 while active or ejecting, 0 otherwise, matching vanilla
     * {@code TrialSpawnerState#lightLevel}.
     */
    public int getLightLevel() {
        return switch (this) {
            case WAITING_FOR_PLAYERS -> 4;
            case ACTIVE, WAITING_FOR_REWARD_EJECTION, EJECTING_REWARD -> 8;
            case INACTIVE, COOLDOWN -> 0;
        };
    }
}
