package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.Server;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.block.BlockTypes;
import cn.nukkit.level.generator.loot.ArchaeologyLoot;
import cn.nukkit.level.generator.loot.RuinBigChest;
import cn.nukkit.level.generator.loot.RuinSmallChest;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.level.generator.structure.data.JigsawTemplates;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.level.generator.task.CallbackableChunkGenerationTask;
import cn.nukkit.level.generator.template.ReadOnlyLegacyStructureTemplate;
import cn.nukkit.level.generator.template.ReadableStructureTemplate;
import cn.nukkit.level.generator.template.StructurePlaceSettings;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.plugin.InternalPlugin;
import com.google.common.collect.Lists;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Consumer;

public class PopulatorOceanRuin extends Populator {
    protected static final List<ChunkPosition> ADJACENT_CHUNKS = Lists.newArrayList(
        new ChunkPosition(-1, -1),
        new ChunkPosition(-1, 0),
        new ChunkPosition(-1, 1),
        new ChunkPosition(0, -1),
        new ChunkPosition(0, 1),
        new ChunkPosition(1, -1),
        new ChunkPosition(1, 0),
        new ChunkPosition(1, 1)
    );

    protected static final int SPACING = 20;
    protected static final int SEPARATION = 8;
    protected static final ReadableStructureTemplate[] WARM_RUINS = {
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/warm_1")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/warm_2")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/warm_3")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/warm_4")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/warm_5")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/warm_6")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/warm_7")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/warm_8"))
    };
    protected static final ReadableStructureTemplate[] RUINS_BRICK = {
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/brick_1")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/brick_2")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/brick_3")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/brick_4")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/brick_5")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/brick_6")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/brick_7")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/brick_8"))
    };
    protected static final ReadableStructureTemplate[] RUINS_CRACKED = { //70
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/cracked_1")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/cracked_2")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/cracked_3")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/cracked_4")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/cracked_5")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/cracked_6")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/cracked_7")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/cracked_8"))
    };
    protected static final ReadableStructureTemplate[] RUINS_MOSSY = { //50
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/mossy_1")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/mossy_2")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/mossy_3")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/mossy_4")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/mossy_5")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/mossy_6")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/mossy_7")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/mossy_8"))
    };
    protected static final ReadableStructureTemplate[] BIG_WARM_RUINS = {
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/big_warm_4")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/big_warm_5")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/big_warm_6")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/big_warm_7"))
    };
    protected static final ReadableStructureTemplate[] BIG_RUINS_BRICK = {
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/big_brick_1")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/big_brick_2")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/big_brick_3")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/big_brick_8"))
    };
    protected static final ReadableStructureTemplate[] BIG_RUINS_MOSSY = {
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/big_mossy_1")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/big_mossy_2")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/big_mossy_3")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/big_mossy_8"))
    };
    protected static final ReadableStructureTemplate[] BIG_RUINS_CRACKED = {
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/big_cracked_1")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/big_cracked_2")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/big_cracked_3")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("underwater_ruin/big_cracked_8"))
    };

    protected static Consumer<CompoundTag> getSmallRuinProcessor(final FullChunk chunk, final NukkitRandom random) {
        return nbt -> {
            if (nbt.getString("id").equals("StructureBlock") && "chest".equals(nbt.getString("metadata"))) {
                final BlockVector3 pos = new BlockVector3(nbt.getInt("x"), nbt.getInt("y"), nbt.getInt("z"));
                final CompoundTag tag = BlockEntity.getDefaultCompound(pos.asVector3(), BlockEntity.CHEST);

                final ListTag<CompoundTag> items = new ListTag<>("Items");
                RuinSmallChest.get().create(items, random);
                tag.putList(items);

                chunk.setBlock(pos.x & 0xf, pos.y, pos.z & 0xf, BlockID.CHEST, 2);
                Server.getInstance().getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE, new BlockActorSpawnTask(chunk.getProvider().getLevel(), tag), 2);
            }
        };
    }

    protected static Consumer<CompoundTag> getBigRuinProcessor(final FullChunk chunk, final NukkitRandom random) {
        return nbt -> {
            if (nbt.getString("id").equals("StructureBlock") && "chest".equals(nbt.getString("metadata"))) {
                final BlockVector3 pos = new BlockVector3(nbt.getInt("x"), nbt.getInt("y"), nbt.getInt("z"));
                final CompoundTag tag = BlockEntity.getDefaultCompound(pos.asVector3(), BlockEntity.CHEST);

                final ListTag<CompoundTag> items = new ListTag<>("Items");
                RuinBigChest.get().create(items, random);
                tag.putList(items);

                chunk.setBlock(pos.x & 0xf, pos.y, pos.z & 0xf, BlockID.CHEST, 2);
                Server.getInstance().getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE, new BlockActorSpawnTask(chunk.getProvider().getLevel(), tag), 2);
            }
        };
    }

    @Override
    public void populate(final ChunkManager level, final int chunkX, final int chunkZ, final NukkitRandom random, final FullChunk chunk) {
        final int biome = chunk.getBiomeId(7, 7);
        if (EnumBiome.isOcean(biome)
            && chunkX == (chunkX < 0 ? chunkX - SPACING + 1 : chunkX) / SPACING * SPACING + random.nextBoundedInt(SPACING - SEPARATION)
            && chunkZ == (chunkZ < 0 ? chunkZ - SPACING + 1 : chunkZ) / SPACING * SPACING + random.nextBoundedInt(SPACING - SEPARATION)) {
            final boolean isWarm = biome == EnumBiome.WARM_OCEAN.id || biome == EnumBiome.DEEP_WARM_OCEAN.id
                    || biome == EnumBiome.LUKEWARM_OCEAN.id || biome == EnumBiome.DEEP_LUKEWARM_OCEAN.id;
            final boolean isLarge = random.nextBoundedInt(100) <= 30;

            final ReadableStructureTemplate template;
            final int index;

            if (isWarm) {
                index = -1;
                if (isLarge) {
                    template = BIG_WARM_RUINS[random.nextBoundedInt(BIG_WARM_RUINS.length)];
                } else {
                    template = WARM_RUINS[random.nextBoundedInt(WARM_RUINS.length)];
                }
            } else if (isLarge) {
                index = random.nextBoundedInt(BIG_RUINS_BRICK.length);
                template = BIG_RUINS_BRICK[index];
            } else {
                index = random.nextBoundedInt(RUINS_BRICK.length);
                template = RUINS_BRICK[index];
            }

            placeRuin(template, chunk, random.nextInt(), isLarge, index);

            if (isLarge && random.nextBoundedInt(100) <= 90) {
                final List<ChunkPosition> adjacentChunks = Lists.newArrayList(ADJACENT_CHUNKS);
                for (int i = 0; i < random.nextRange(4, 8); i++) {
                    final ChunkPosition chunkPos = adjacentChunks.remove(random.nextBoundedInt(adjacentChunks.size()));
                    placeAdjacentRuin(level.getChunk(chunkX + chunkPos.x, chunkZ + chunkPos.z), random, isWarm);
                }
            }
        }
    }

    protected void placeAdjacentRuin(final BaseFullChunk chunk, final NukkitRandom random, final boolean isWarm) {
        final ReadableStructureTemplate template;
        final int index;

        if (isWarm) {
            template = WARM_RUINS[random.nextBoundedInt(WARM_RUINS.length)];
            index = -1;
        } else {
            index = random.nextBoundedInt(RUINS_BRICK.length);
            template = RUINS_BRICK[index];
        }

        final int seed = random.nextInt();

        if (!chunk.isGenerated()) {
            Server.getInstance().getScheduler().scheduleAsyncTask(InternalPlugin.INSTANCE, new CallbackableChunkGenerationTask<>(
                chunk.getProvider().getLevel(), chunk, this,
                populator -> populator.placeRuin(template, chunk, seed, false, index)));
        } else {
            placeRuin(template, chunk, seed, false, index);
        }
    }

    protected void placeRuin(final ReadableStructureTemplate template, final FullChunk chunk, final int seed, final boolean isLarge, final int index) {
        final NukkitRandom random = NukkitRandom.seeded(seed);

        final BlockVector3 size = template.getSize();
        final int x = random.nextBoundedInt(16 - size.x);
        final int z = random.nextBoundedInt(16 - size.z);
        int y = 256;

        for (int cx = x; cx < x + size.x; cx++) {
            for (int cz = z; cz < z + size.z; cz++) {
                int h = chunk.getHighestBlockAt(cx, cz);

                int id = chunk.getBlockId(cx, h, cz);
                while (BlockTypes.isPlantOrFluid[id] && h > 1) {
                    id = chunk.getBlockId(cx, --h, cz);
                }

                y = Math.min(h, y);
            }
        }

        final BlockVector3 vec = new BlockVector3((chunk.getX() << 4) + x, y, (chunk.getZ() << 4) + z);
        boolean warm = index == -1;
        int sediment = warm ? BlockID.SAND : BlockID.GRAVEL;
        var candidates = new LinkedHashSet<BlockVector3>();
        var settings = new StructurePlaceSettings().setIgnoreAir(true)
                .collectBlocks(sediment, candidates)
                .setBlockActorProcessor(isLarge ? getBigRuinProcessor(chunk, random) : getSmallRuinProcessor(chunk, random));
        template.placeInChunk(chunk, random, vec, settings.setIntegrity(isLarge ? 90 : 80));

        if (!warm) {
            final ReadableStructureTemplate mossy;
            final ReadableStructureTemplate cracked;

            if (isLarge) {
                mossy = BIG_RUINS_MOSSY[index];
                cracked = BIG_RUINS_CRACKED[index];
            } else {
                mossy = RUINS_MOSSY[index];
                cracked = RUINS_CRACKED[index];
            }

            mossy.placeInChunk(chunk, random, vec, settings.setIntegrity(70));
            cracked.placeInChunk(chunk, random, vec, settings.setIntegrity(50));
        }

        // 三层冷水模板共用五个名额，后铺的墙体、箱子不能再被替换。
        candidates.removeIf(pos -> chunk.getBlockId(pos.x & 15, pos.y, pos.z & 15) != sediment);
        var positions = new ArrayList<>(candidates);
        random.shuffle(positions);
        ArchaeologyLoot loot = warm ? ArchaeologyLoot.WARM_OCEAN_RUINS : ArchaeologyLoot.COLD_OCEAN_RUINS;
        for (int i = 0; i < Math.min(5, positions.size()); i++) {
            loot.place(chunk, positions.get(i), random);
        }
    }

    public record ChunkPosition(int x, int z) {
    }
}
