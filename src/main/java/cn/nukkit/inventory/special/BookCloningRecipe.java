package cn.nukkit.inventory.special;

import cn.nukkit.Player;
import cn.nukkit.inventory.MultiRecipe;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBookWritten;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.Tag;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public class BookCloningRecipe extends MultiRecipe {

    public BookCloningRecipe(){
        super(UUID.fromString(TYPE_BOOK_CLONING));
    }

    @Override
    public boolean canExecute(Player player, Item outputItem, List<Item> inputs) {
        if (!(outputItem instanceof ItemBookWritten outBook)
                || outputItem.getId() != Item.WRITTEN_BOOK
                || inputs == null
                || inputs.size() < 2
                || inputs.size() > 9) {
            return false;
        }
        ItemBookWritten original = null;
        int blanks = 0;
        for (Item input : inputs) {
            if (input == null || input.isNull()) {
                return false;
            }
            if (input instanceof ItemBookWritten book && input.getId() == Item.WRITTEN_BOOK) {
                if (original != null) {
                    return false;
                }
                original = book;
            } else if (input.getId() == Item.BOOK_AND_QUILL) {
                blanks++;
            } else {
                return false;
            }
        }
        if (original == null || blanks < 1 || blanks > 8) {
            return false;
        }
        int originalGeneration = original.getGeneration();
        if (originalGeneration < ItemBookWritten.GENERATION_ORIGINAL
                || originalGeneration >= ItemBookWritten.GENERATION_COPY_OF_COPY) {
            return false;
        }
        if (outBook.getCount() != blanks || outBook.getDamage() != original.getDamage()) {
            return false;
        }
        if (!original.hasCompoundTag() || !outBook.hasCompoundTag()) {
            return false;
        }
        if (outBook.getGeneration() != originalGeneration + 1) {
            return false;
        }
        if (!Objects.equals(outBook.getTitle(), original.getTitle())
                || !Objects.equals(outBook.getAuthor(), original.getAuthor())) {
            return false;
        }
        CompoundTag origTag = original.getNamedTag();
        CompoundTag outTag = outBook.getNamedTag();
        if (origTag == null || outTag == null) {
            return false;
        }
        if (!Objects.equals(origTag.getList("pages"), outTag.getList("pages"))) {
            return false;
        }
        for (Map.Entry<String, Tag> entry : outTag.getTags().entrySet()) {
            String key = entry.getKey();
            if ("generation".equals(key)) {
                continue;
            }
            if (!origTag.contains(key)) {
                if ("xuid".equals(key) && outBook.getXUID().isEmpty()) {
                    continue;
                }
                return false;
            }
            if (!Objects.equals(entry.getValue(), origTag.get(key))) {
                return false;
            }
        }
        for (Map.Entry<String, Tag> entry : origTag.getTags().entrySet()) {
            String key = entry.getKey();
            if ("generation".equals(key)) {
                continue;
            }
            if (!outTag.contains(key)) {
                return false;
            }
        }
        return true;
    }
}
