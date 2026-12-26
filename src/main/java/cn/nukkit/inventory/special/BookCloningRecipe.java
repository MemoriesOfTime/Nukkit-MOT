package cn.nukkit.inventory.special;

import cn.nukkit.Player;
import cn.nukkit.inventory.MultiRecipe;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBookWritten;

import java.util.List;
import java.util.UUID;

public class BookCloningRecipe extends MultiRecipe {

    public BookCloningRecipe(){
        super(UUID.fromString(TYPE_BOOK_CLONING));
    }

    @Override
    public boolean canExecute(Player player, Item outputItem, List<Item> inputs) {
        if (inputs.size() != 2 || outputItem.getId() != Item.WRITTEN_BOOK || outputItem.getCount() != 1) {
            return false;
        }
        int index = inputs.get(0) instanceof ItemBookWritten ? 0 : 1;
        Item blank = inputs.get(1 - index);
        if (!(inputs.get(index) instanceof ItemBookWritten original) || original.getCount() != 1
                || blank.getId() != Item.BOOK_AND_QUILL || blank.getCount() != 1) {
            return false;
        }
        int generation = original.getGeneration();
        if (generation < ItemBookWritten.GENERATION_ORIGINAL || generation >= ItemBookWritten.GENERATION_COPY_OF_COPY) {
            return false;
        }
        ItemBookWritten copy = (ItemBookWritten) original.clone();
        copy.setGeneration(generation + 1);
        return copy.equalsExact(outputItem);
    }
}
