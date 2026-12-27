package cn.nukkit.inventory.special;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.inventory.CraftingGrid;
import cn.nukkit.inventory.MultiRecipe;
import cn.nukkit.inventory.Recipe;
import cn.nukkit.inventory.ShapedRecipe;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemPotterySherd;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.network.protocol.ProtocolInfo;

import java.util.*;

public class DecoratedPotRecipe extends MultiRecipe {

    public DecoratedPotRecipe(){
        super(UUID.fromString(TYPE_DECORATED_POT_RECIPE));
    }

    @Override
    public boolean canExecute(Player player, Item outputItem, List<Item> inputs) {
        int count = outputItem.getCount();
        if (outputItem.getBlockId() != Block.DECORATED_POT || outputItem.getDamage() != 0
                || count < 1 || count > outputItem.getMaxStackSize() || inputs.size() > 9) {
            return false;
        }
        Map<String, Integer> materials = new HashMap<>();
        for (Item input : inputs) {
            if (input.getId() != Item.BRICK && !(input instanceof ItemPotterySherd)
                    || input.getCount() < 1 || input.getCount() > 4 * count) {
                return false;
            }
            materials.merge(input.getNamespaceId(), input.getCount(), Integer::sum);
        }
        List<String> sides = readSides(outputItem);
        if (sides.isEmpty()) {
            return false;
        }
        for (String side : sides) {
            materials.merge(side, -count, Integer::sum);
        }
        return materials.values().stream().allMatch(remaining -> remaining == 0);
    }

    public static boolean isBaseRecipe(Recipe recipe) {
        return recipe instanceof ShapedRecipe shaped && "decorated_pot_base_recipeId".equals(shaped.getRecipeId());
    }

    // 扣料请求可以乱序，四面图案只取决于工作台的上、左、右、下四格。
    public static boolean matchesGrid(CraftingGrid grid, Item output) {
        List<String> sides = readSides(output);
        if (grid.getSize() != 9 || sides.isEmpty()) {
            return false;
        }
        for (int slot = 0; slot < 9; slot++) {
            Item input = grid.getUnclonedItem(slot);
            boolean empty = input == null || input.isNull();
            if (empty != (slot % 2 == 0)) {
                return false;
            }
            if (!empty && !sides.get(slot / 2).equals(input.getNamespaceId())) {
                return false;
            }
        }
        return true;
    }

    private static List<String> readSides(Item output) {
        if (!output.hasCompoundTag()) {
            return Collections.nCopies(4, "minecraft:brick");
        }
        CompoundTag tag = output.getNamedTag();
        if (tag.getTags().size() != 1 || !(tag.get("sherds") instanceof ListTag<?> sherds) || sherds.size() != 4) {
            return List.of();
        }
        List<String> sides = new ArrayList<>(4);
        for (var side : sherds.getAll()) {
            if (!(side instanceof StringTag name)) {
                return List.of();
            }
            sides.add(name.data);
        }
        return sides;
    }

    @Override
    public boolean isSupportedOn(GameVersion gameVersion) {
        return gameVersion.getProtocol() >= ProtocolInfo.v1_20_0;
    }
}
