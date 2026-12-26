package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.math.Vector3;
import cn.nukkit.network.protocol.ProtocolInfo;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public class ItemWindCharge extends StringItemProjectileBase {

    private static final int COOL_DOWN_TICKS = 10;
    private static final String COOL_DOWN_CATEGORY = "wind_charge";

    public ItemWindCharge() {
        super("minecraft:wind_charge", "Wind Charge");
    }

    @Override
    public boolean onClickAir(Player player, Vector3 directionVector) {
        if (!player.isItemCoolDownEnd(COOL_DOWN_CATEGORY)) {
            return false;
        }
        player.setItemCoolDown(COOL_DOWN_TICKS, COOL_DOWN_CATEGORY);
        return super.onClickAir(player, directionVector);
    }

    @Override
    public boolean isSupportedOn(GameVersion protocolId) {
        return protocolId.getProtocol() >= ProtocolInfo.v1_21_0;
    }

    @Override
    public String getProjectileEntityType() {
        return "WindCharge";
    }

    @Override
    public float getThrowForce() {
        return 1.5f;
    }
}
