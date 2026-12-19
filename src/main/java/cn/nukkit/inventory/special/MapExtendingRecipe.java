
package cn.nukkit.inventory.special;

import cn.nukkit.GameVersion;
import cn.nukkit.inventory.MultiRecipe;

import java.util.UUID;

public class MapExtendingRecipe extends MultiRecipe {

    public MapExtendingRecipe(){
        super(UUID.fromString(TYPE_MAP_EXTENDING));
    }

    // ItemMap 仅保存图像，缺少扩大比例尺所需的地图数据。
    // ItemMap stores an image without the world data needed to rescale it.
    @Override
    public boolean isSupportedOn(GameVersion gameVersion) {
        return false;
    }
}
