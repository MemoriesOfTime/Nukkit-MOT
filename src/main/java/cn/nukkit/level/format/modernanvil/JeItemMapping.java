package cn.nukkit.level.format.modernanvil;

import cn.nukkit.item.Item;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.Tag;

/**
 * Converts one Java Edition item stack (1.13–1.20.4 {@code {id,Count,tag}} or 1.20.5+
 * {@code {id,count,components}}) into the Bedrock stack shape read by {@code NBTIO.getItemHelper}.
 * <p>
 * 把单个 Java 版物品栈（1.13–1.20.4 的 {@code {id,Count,tag}} 或 1.20.5+ 的
 * {@code {id,count,components}}）转成 {@code NBTIO.getItemHelper} 可读的 Bedrock 物品栈。
 * <p>
 * Only id, count and durability are carried over; components/enchantments have no Bedrock
 * translation here. The original Java stack stays untouched in the world files.
 * <p>
 * 只保留 id、数量和耐久；组件/附魔暂无 Bedrock 映射。Java 原始物品栈仍保留在世界文件中。
 */
final class JeItemMapping {

    private JeItemMapping() {
    }

    static CompoundTag toBedrock(CompoundTag source) {
        if (source == null) {
            return null;
        }
        String id = source.getString("id");
        if (id.isEmpty()) {
            return null;
        }
        if (Item.fromString(id).getId() == 0) {
            return null;
        }

        int count = source.contains("Count") ? source.getByte("Count") : source.getInt("count");
        if (count <= 0) {
            return null;
        }
        CompoundTag item = new CompoundTag()
                .putString("Name", id)
                .putByte("Count", (byte) Math.min(count, 127));

        int damage = 0;
        if (source.get("components") instanceof CompoundTag components) {
            damage = components.getInt("minecraft:damage");
        } else if (source.get("tag") instanceof CompoundTag jeTag) {
            damage = jeTag.getInt("Damage");
        }
        if (damage > 0) {
            item.putShort("Damage", (short) Math.min(damage, Short.MAX_VALUE));
        }
        return item;
    }

    /** Converts a Java {@code Items} list, preserving each entry's {@code Slot} byte. */
    static ListTag<CompoundTag> toBedrockList(ListTag<? extends Tag> source) {
        ListTag<CompoundTag> items = new ListTag<>("Items");
        int fallbackSlot = 0;
        for (Tag entry : source.getAll()) {
            if (!(entry instanceof CompoundTag jeItem)) {
                continue;
            }
            CompoundTag item = toBedrock(jeItem);
            if (item == null) {
                continue;
            }
            int slot = jeItem.contains("Slot") ? jeItem.getByte("Slot") : fallbackSlot;
            item.putByte("Slot", (byte) slot);
            items.add(item);
            fallbackSlot++;
        }
        return items;
    }
}
