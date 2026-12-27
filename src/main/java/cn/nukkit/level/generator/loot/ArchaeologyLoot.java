package cn.nukkit.level.generator.loot;

import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityBrushableBlock;
import cn.nukkit.item.Item;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import org.jetbrains.annotations.Nullable;

/**
 * 基岩版考古战利品。沙漠和海底遗迹列表的每一格代表一份权重。
 * <p>
 * Bedrock archaeology loot. Each slot in a desert or ocean table has unit weight.
 * <a href="https://github.com/Mojang/bedrock-samples/tree/v1.26.70.3/behavior_pack/loot_tables/entities">Bedrock tables</a>
 */
public enum ArchaeologyLoot {
    TRAIL_RUINS_COMMON(BlockEntityBrushableBlock.COMMON_LOOT_TABLE, BlockID.SUSPICIOUS_GRAVEL),
    TRAIL_RUINS_RARE(BlockEntityBrushableBlock.RARE_LOOT_TABLE, BlockID.SUSPICIOUS_GRAVEL),
    DESERT_PYRAMID("loot_tables/entities/desert_pyramid_brushable_block.json", BlockID.SUSPICIOUS_SAND,
            "archer_pottery_sherd", "miner_pottery_sherd", "prize_pottery_sherd", "skull_pottery_sherd",
            "gunpowder", "tnt", "diamond", "emerald"),
    DESERT_WELL("loot_tables/entities/desert_well_brushable_block.json", BlockID.SUSPICIOUS_SAND,
            "arms_up_pottery_sherd", "arms_up_pottery_sherd", "brewer_pottery_sherd", "brewer_pottery_sherd",
            "brick", "emerald", "stick", "suspicious_stew"),
    WARM_OCEAN_RUINS("loot_tables/entities/warm_ocean_ruins_brushable_block.json", BlockID.SUSPICIOUS_SAND,
            "snort_pottery_sherd", "angler_pottery_sherd", "shelter_pottery_sherd", "iron_axe",
            "emerald", "emerald", "wheat", "wheat", "wooden_hoe", "wooden_hoe", "coal", "coal",
            "gold_nugget", "gold_nugget", "sniffer_egg"),
    COLD_OCEAN_RUINS("loot_tables/entities/cold_ocean_ruins_brushable_block.json", BlockID.SUSPICIOUS_GRAVEL,
            "explorer_pottery_sherd", "mourner_pottery_sherd", "plenty_pottery_sherd", "blade_pottery_sherd",
            "iron_axe", "emerald", "emerald", "wheat", "wheat", "wooden_hoe", "wooden_hoe", "coal", "coal",
            "gold_nugget", "gold_nugget");

    private final String path;
    private final int blockId;
    private final String[] items;

    ArchaeologyLoot(String path, int blockId, String... items) {
        this.path = path;
        this.blockId = blockId;
        this.items = items;
    }

    @Nullable
    public static ArchaeologyLoot byPath(String path) {
        for (ArchaeologyLoot table : values()) {
            if (table.path.equals(path)) {
                return table;
            }
        }
        return null;
    }

    public int blockId() {
        return blockId;
    }

    public Item roll(NukkitRandom random) {
        if (this == TRAIL_RUINS_COMMON || this == TRAIL_RUINS_RARE) {
            return this == TRAIL_RUINS_RARE ? TrailRuinsChest.rare(random) : TrailRuinsChest.common(random);
        }
        String name = items[random.nextBoundedInt(items.length)];
        if ("suspicious_stew".equals(name)) {
            return Item.get(Item.SUSPICIOUS_STEW, random.nextBoundedInt(7));
        }
        return Item.fromString("minecraft:" + name);
    }

    public void place(FullChunk chunk, BlockVector3 pos, NukkitRandom random) {
        if (chunk == null || !chunk.isGenerated() || chunk.getProvider() == null) {
            return;
        }
        if (!chunk.setBlock(pos.x & 15, pos.y, pos.z & 15, blockId, 0)) {
            return;
        }
        // 战利品单独播种，避免炖菜的附加值改变后续遗迹布局。
        int seed = random.nextInt();
        Item item = roll(NukkitRandom.seeded(seed));
        CompoundTag tag = BlockEntity.getDefaultCompound(pos.asVector3(), BlockEntity.BRUSHABLE_BLOCK)
                .putString("LootTable", path)
                .putInt("LootTableSeed", seed)
                .putCompound("item", NBTIO.putItemHelper(item));
        BlockActorSpawnTask.placeBrushable(chunk, tag, 0);
    }
}
