package cn.nukkit.inventory.special;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.inventory.MultiRecipe;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemID;
import cn.nukkit.item.ItemPotterySherd;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.nbt.tag.Tag;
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
        if (outputItem == null || outputItem.getBlockId() != Block.DECORATED_POT || outputItem.getCount() != 1) {
            return false;
        }
        if (inputs == null || inputs.size() != 4) {
            return false;
        }
        List<String> expectedIngredients = new ArrayList<>(4);
        int brickCount = 0;
        for (Item input : inputs) {
            if (input == null || input.isNull()) {
                return false;
            }
            if (input.getId() == ItemID.BRICK) {
                brickCount++;
                expectedIngredients.add("minecraft:brick");
            } else if (input instanceof ItemPotterySherd) {
                expectedIngredients.add(input.getNamespaceId());
            } else {
                return false;
            }
        }
        if (!outputItem.hasCompoundTag()) {
            return brickCount == 4;
        }
        CompoundTag nbt = outputItem.getNamedTag();
        if (nbt == null || nbt.getTags().size() != 1 || !nbt.contains("sherds")) {
            return false;
        }
        Tag sherdsTag = nbt.get("sherds");
        if (!(sherdsTag instanceof ListTag<?> list) || list.type != Tag.TAG_String || list.size() != 4) {
            return false;
        }
        for (int i = 0; i < 4; i++) {
            String sherdName = ((StringTag) list.get(i)).data;
            String normalized = (sherdName == null || sherdName.isEmpty()) ? "minecraft:brick" : sherdName;
            if (!expectedIngredients.remove(normalized)) {
                return false;
            }
        }
        return expectedIngredients.isEmpty();
    }

    @Override
    public boolean isSupportedOn(GameVersion gameVersion) {
        return gameVersion.getProtocol() >= ProtocolInfo.v1_20_0;
    }
}
