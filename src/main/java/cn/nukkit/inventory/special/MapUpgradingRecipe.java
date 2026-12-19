

package cn.nukkit.inventory.special;

import cn.nukkit.GameVersion;
import cn.nukkit.inventory.MultiRecipe;

import java.util.UUID;

public class MapUpgradingRecipe extends MultiRecipe {

    public MapUpgradingRecipe(){
        super(UUID.fromString(TYPE_MAP_UPGRADING));
    }

    // 服务端尚未实现定位地图的玩家追踪。
    // Server-side player tracking for locator maps is not implemented.
    @Override
    public boolean isSupportedOn(GameVersion gameVersion) {
        return false;
    }
}
