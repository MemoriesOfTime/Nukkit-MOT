package cn.nukkit.inventory.special;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.inventory.MultiRecipe;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemPotterySherd;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.network.protocol.ProtocolInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class DecoratedPotRecipe extends MultiRecipe {

    public DecoratedPotRecipe(){
        super(UUID.fromString(TYPE_DECORATED_POT_RECIPE));
    }

    @Override
    public boolean canExecute(Player player, Item outputItem, List<Item> inputs) {
        if (outputItem.getBlockId() != Block.DECORATED_POT || outputItem.getDamage() != 0 || outputItem.getCount() != 1) {
            return false;
        }
        List<String> sides = new ArrayList<>(4);
        for (Item input : inputs) {
            if (input.getId() != Item.BRICK && !(input instanceof ItemPotterySherd)
                    || input.getCount() > 4 - sides.size()) {
                return false;
            }
            for (int i = 0; i < input.getCount(); i++) {
                sides.add(input.getNamespaceId());
            }
        }
        if (sides.size() != 4) {
            return false;
        }
        if (!outputItem.hasCompoundTag()) {
            return sides.stream().allMatch("minecraft:brick"::equals);
        }
        // 方块放置会直接复制物品的根标签，只允许与所耗材料一致的四面装饰。
        // Placement copies the entire item tag into the block entity. Only the four paid sides are valid.
        CompoundTag tag = outputItem.getNamedTag();
        if (tag.getTags().size() != 1 || !(tag.get("sherds") instanceof ListTag<?> sherds) || sherds.size() != 4) {
            return false;
        }
        for (var side : sherds.getAll()) {
            if (!(side instanceof StringTag name) || !sides.remove(name.data)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean isSupportedOn(GameVersion gameVersion) {
        return gameVersion.getProtocol() >= ProtocolInfo.v1_20_0;
    }
}
