package cn.nukkit.block.properties.enums;

/**
 * 宝库的四个状态，序数即 Bedrock 的 vault_state 值（inactive=0、active=1、unlocking=2、ejecting=3）。
 * <p>
 * The four vault states; the ordinal is the Bedrock vault_state value
 * (inactive=0, active=1, unlocking=2, ejecting=3).
 */
public enum VaultState {

    INACTIVE(6),
    ACTIVE(12),
    UNLOCKING(12),
    EJECTING(12);

    private final int lightLevel;

    VaultState(int lightLevel) {
        this.lightLevel = lightLevel;
    }

    public int getLightLevel() {
        return this.lightLevel;
    }
}
