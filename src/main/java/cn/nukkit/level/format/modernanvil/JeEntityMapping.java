package cn.nukkit.level.format.modernanvil;

import cn.nukkit.level.format.leveldb.serializer.EntityNbtAdapter;
import cn.nukkit.level.format.leveldb.serializer.EntityNbtLoadStatus;
import cn.nukkit.nbt.tag.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Converts Java Edition entity NBT (1.18+) into the subset Nukkit's entity loader understands.
 * <p>
 * Java 版实体 NBT（1.18+）转成 Nukkit 实体加载器可理解的子集。
 * <p>
 * Unknown or untranslatable entities are skipped; the original {@code entities/*.mca} file stays
 * untouched and remains authoritative for Java Edition. Live Nukkit state is later written to the
 * chunk's {@code NukkitData} sidecar, so the two sides do not overwrite each other.
 * <p>
 * 未知或无法转换的实体会跳过；原始 {@code entities/*.mca} 不变、继续由 Java 版维护。Nukkit 的运行
 * 状态随后写入区块的 {@code NukkitData} 侧车，两边互不覆盖。
 */
final class JeEntityMapping {

    private static final List<String> ARMOR_SLOTS = List.of("head", "chest", "legs", "feet");

    private static final Map<String, String> IDENTIFIER_ALIASES = Map.ofEntries(
            Map.entry("minecraft:experience_orb", "minecraft:xp_orb"),
            Map.entry("minecraft:experience_bottle", "minecraft:xp_bottle"),
            Map.entry("minecraft:zombified_piglin", "minecraft:zombie_pigman"),
            Map.entry("minecraft:tropical_fish", "minecraft:tropicalfish"),
            Map.entry("minecraft:end_crystal", "minecraft:ender_crystal"),
            Map.entry("minecraft:firework_rocket", "minecraft:fireworks_rocket"),
            Map.entry("minecraft:trident", "minecraft:thrown_trident"),
            Map.entry("minecraft:eye_of_ender", "minecraft:eye_of_ender_signal"),
            Map.entry("minecraft:fishing_bobber", "minecraft:fishing_hook"),
            Map.entry("minecraft:oak_boat", "minecraft:boat"),
            Map.entry("minecraft:spruce_boat", "minecraft:boat"),
            Map.entry("minecraft:birch_boat", "minecraft:boat"),
            Map.entry("minecraft:jungle_boat", "minecraft:boat"),
            Map.entry("minecraft:acacia_boat", "minecraft:boat"),
            Map.entry("minecraft:dark_oak_boat", "minecraft:boat"),
            Map.entry("minecraft:mangrove_boat", "minecraft:boat"),
            Map.entry("minecraft:cherry_boat", "minecraft:boat"),
            Map.entry("minecraft:pale_oak_boat", "minecraft:boat"),
            Map.entry("minecraft:bamboo_raft", "minecraft:boat"),
            Map.entry("minecraft:oak_chest_boat", "minecraft:chest_boat"),
            Map.entry("minecraft:spruce_chest_boat", "minecraft:chest_boat"),
            Map.entry("minecraft:birch_chest_boat", "minecraft:chest_boat"),
            Map.entry("minecraft:jungle_chest_boat", "minecraft:chest_boat"),
            Map.entry("minecraft:acacia_chest_boat", "minecraft:chest_boat"),
            Map.entry("minecraft:dark_oak_chest_boat", "minecraft:chest_boat"),
            Map.entry("minecraft:mangrove_chest_boat", "minecraft:chest_boat"),
            Map.entry("minecraft:cherry_chest_boat", "minecraft:chest_boat"),
            Map.entry("minecraft:pale_oak_chest_boat", "minecraft:chest_boat"),
            Map.entry("minecraft:bamboo_chest_raft", "minecraft:chest_boat")
    );

    private JeEntityMapping() {
    }

    static List<CompoundTag> toNukkit(List<CompoundTag> source) {
        List<CompoundTag> result = new ArrayList<>(source.size());
        for (CompoundTag raw : source) {
            CompoundTag tag = convert(raw);
            if (tag != null && EntityNbtAdapter.normalizeForNukkitLoad(tag) == EntityNbtLoadStatus.LOADABLE) {
                result.add(tag);
            }
        }
        return result;
    }

    /** Converts the fields Nukkit needs; returns {@code null} when the entity has no safe mapping.
     * <p>
     * 转换 Nukkit 需要的字段；没有安全映射时返回 {@code null}。 */
    static CompoundTag convert(CompoundTag raw) {
        CompoundTag tag = raw.copy();
        String id = tag.getString("id");
        if (id.isEmpty() || !id.contains(":")) {
            return null;
        }
        // A falling block carries a Java block state; Nukkit cannot rebuild the legacy id/data
        // pair without its own palette snapshot, so leave it in the Java file.
        if ("minecraft:falling_block".equals(id)) {
            return null;
        }

        String identifier = IDENTIFIER_ALIASES.getOrDefault(id, id);
        tag.remove("id").putString("identifier", identifier);
        // JE 1.21.5+ writes climate variants as minecraft:temperate/warm/cold; Nukkit expects the
        // bare Bedrock value.
        if (tag.get("variant") instanceof StringTag variant
                && variant.data.startsWith("minecraft:")) {
            tag.putString("variant", variant.data.substring("minecraft:".length()));
        }
        convertUuid(tag);
        if (tag.get("equipment") instanceof CompoundTag equipment) {
            convertEquipment(tag, equipment);
        } else {
            convertArmor(tag);
            convertHandItems(tag);
        }
        convertMinecartItems(tag);

        if ("minecraft:item".equals(identifier)) {
            CompoundTag item = JeItemMapping.toBedrock(tag.getCompound("Item"));
            if (item == null) {
                return null;
            }
            tag.putCompound("Item", item);
        }
        return tag;
    }

    private static void convertUuid(CompoundTag tag) {
        if (tag.containsString("uuid")
                || !(tag.get("UUID") instanceof IntArrayTag uuidTag)
                || uuidTag.data.length != 4) {
            return;
        }
        int[] uuid = uuidTag.data;
        long most = ((long) uuid[0] << 32) | (uuid[1] & 0xFFFFFFFFL);
        long least = ((long) uuid[2] << 32) | (uuid[3] & 0xFFFFFFFFL);
        tag.putString("uuid", new UUID(most, least).toString());
    }

    private static void convertEquipment(CompoundTag tag, CompoundTag equipment) {
        ListTag<CompoundTag> armor = new ListTag<>("Armor");
        for (int slot = 0; slot < ARMOR_SLOTS.size(); slot++) {
            addArmor(armor, equipment.get(ARMOR_SLOTS.get(slot)), slot);
        }
        tag.putList(armor);
        convertMainHand(tag, equipment.get("mainhand"));
    }

    private static void convertArmor(CompoundTag tag) {
        if (!(tag.get("ArmorItems") instanceof ListTag<?> items)) {
            return;
        }
        ListTag<CompoundTag> armor = new ListTag<>("Armor");
        // Java lists boots first. Nukkit uses slot zero for the helmet.
        for (int i = 0; i < 4 && i < items.size(); i++) {
            addArmor(armor, items.get(i), 3 - i);
        }
        tag.putList(armor).remove("ArmorItems");
    }

    private static void addArmor(ListTag<CompoundTag> armor, Tag source, int slot) {
        if (source instanceof CompoundTag item) {
            CompoundTag converted = JeItemMapping.toBedrock(item);
            if (converted != null) {
                armor.add(converted.putByte("Slot", slot));
            }
        }
    }

    private static void convertHandItems(CompoundTag tag) {
        if (tag.get("HandItems") instanceof ListTag<?> items && !items.isEmpty()) {
            convertMainHand(tag, items.get(0));
            tag.remove("HandItems");
        }
    }

    private static void convertMainHand(CompoundTag tag, Tag source) {
        if (source instanceof CompoundTag item) {
            CompoundTag converted = JeItemMapping.toBedrock(item);
            if (converted != null) {
                tag.putCompound("Item", converted);
            }
        }
    }

    private static void convertMinecartItems(CompoundTag tag) {
        if (!(tag.get("Items") instanceof ListTag<?> jeItems)) {
            return;
        }
        ListTag<CompoundTag> items = new ListTag<>("Items");
        int fallbackSlot = 0;
        for (Tag entry : jeItems.getAll()) {
            if (!(entry instanceof CompoundTag jeItem)) {
                continue;
            }
            CompoundTag bedrock = JeItemMapping.toBedrock(jeItem);
            if (bedrock == null) {
                continue;
            }
            int slot = jeItem.contains("Slot") ? jeItem.getByte("Slot") : fallbackSlot;
            bedrock.putByte("Slot", (byte) slot);
            items.add(bedrock);
            fallbackSlot++;
        }
        tag.putList(items);
    }

}
