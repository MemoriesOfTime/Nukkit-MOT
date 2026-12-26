package cn.nukkit.level.format.modernanvil;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockEntityHolder;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;

import java.util.Map;

/**
 * First-phase Java block entity conversion: containers whose Nukkit block entity reads the standard
 * {@code Items} list. Other Java types stay in the raw {@code block_entities} list and keep their
 * original data; they are simply not live Nukkit objects yet.
 * <p>
 * 第一阶段 Java 方块实体转换：只处理 Nukkit 用标准 {@code Items} 列表的容器。其他类型继续保留在原始
 * {@code block_entities} 中（数据不丢），只是尚未成为 Nukkit 活动对象。
 */
final class JeBlockEntityMapping {

    private static final Map<String, String> CONTAINER_SAVE_IDS = Map.ofEntries(
            Map.entry("minecraft:chest", "Chest"),
            Map.entry("minecraft:barrel", "Barrel"),
            Map.entry("minecraft:furnace", "Furnace"),
            Map.entry("minecraft:blast_furnace", "BlastFurnace"),
            Map.entry("minecraft:smoker", "Smoker"),
            Map.entry("minecraft:dispenser", "Dispenser"),
            Map.entry("minecraft:dropper", "Dropper"),
            Map.entry("minecraft:hopper", "Hopper"),
            Map.entry("minecraft:brewing_stand", "BrewingStand"),
            Map.entry("minecraft:shulker_box", "ShulkerBox")
    );

    private JeBlockEntityMapping() {
    }

    static boolean matchesBlock(CompoundTag tile, int blockId) {
        String id = tile.getString("id");
        // Smokers inherit the furnace holder type but instantiate a Smoker tile.
        if (blockId == BlockID.SMOKER || blockId == BlockID.LIT_SMOKER) {
            return BlockEntity.SMOKER.equals(id);
        }
        return Block.get(blockId) instanceof BlockEntityHolder<?> holder && id.equals(holder.getBlockEntityType());
    }

    static boolean matchesContainer(CompoundTag raw, BlockEntity tile) {
        String id = CONTAINER_SAVE_IDS.get(raw.getString("id"));
        return id != null && raw.containsInt("x") && raw.containsInt("y") && raw.containsInt("z")
                && raw.getInt("x") == tile.getFloorX() && raw.getInt("y") == tile.getFloorY()
                && raw.getInt("z") == tile.getFloorZ() && id.equals(tile.getSaveId());
    }

    /**
     * Converts one raw container entry, or returns {@code null} when the type is not covered, the
     * chest only carries a loot table, or no item survived conversion.
     * <p>
     * 转换一个原始容器条目；类型未覆盖、箱子只有战利品表或物品全部转换失败时返回 {@code null}。
     */
    static CompoundTag toNukkitContainer(CompoundTag raw) {
        String saveId = CONTAINER_SAVE_IDS.get(raw.getString("id"));
        if (saveId == null
                || !raw.containsInt("x") || !raw.containsInt("y") || !raw.containsInt("z")
                || !(raw.get("Items") instanceof ListTag<?> items)) {
            return null;
        }

        ListTag<CompoundTag> converted = JeItemMapping.toBedrockList(items);
        if (converted.isEmpty()) {
            return null;
        }
        return raw.copy()
                .putString("id", saveId)
                .putList(converted);
    }
}
