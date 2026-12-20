package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.block.Block;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.loot.TrailRuinsChest;
import cn.nukkit.level.generator.populator.type.PopulatorJigsawStructure;
import cn.nukkit.level.generator.structure.RandomSpreadPlacement;
import cn.nukkit.level.generator.structure.TrailRuinsStructure;
import cn.nukkit.level.generator.structure.jigsaw.JigsawLayout;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;

/**
 * 古迹废墟：每 34×34 区块区域线性取一个候选区块，针叶林/丛林/白桦林群系下从地表下探 15 格，
 * 用 jigsaw 框架拼装，并为考古沙砾延后生成方块实体。
 * <p>
 * Trail ruins: one linear candidate per 34x34 chunk region; in taiga, jungle and birch-forest biomes
 * it descends 15 blocks below the surface, assembles the jigsaw layout and spawns brushable block
 * entities afterwards.
 * <p>
 * 布局参数取自 PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>)
 * TrailRuinsPopulator（salt 83469867、间距 34/间隔 8、线性分布）。
 * <p>
 * Placement constants follow PowerNukkitX TrailRuinsPopulator (salt 83469867, spacing 34, separation 8,
 * linear spread).
 */
public class PopulatorTrailRuins extends PopulatorJigsawStructure {
    public static final String NAME = "trail_ruins";

    static final int SPACING = 34;
    static final int SEPARATION = 8;
    static final int SALT = 83469867;

    /** 高度与群系都在区块中心列 (7, 7) 采样 / Height and biome are sampled at the chunk-centre column (7, 7). */
    private static final int CHUNK_CENTER = 7;
    /** 原版把废墟埋在地表下 15 格 / Vanilla buries the ruins 15 blocks below the surface. */
    private static final int BURIED_DEPTH = 15;

    private static final boolean[] TRAIL_RUINS_BIOMES = new boolean[256];

    static {
        // 原版 has_structure/trail_ruins 标签的 6 个群系
        // The six biomes of the vanilla has_structure/trail_ruins tag
        TRAIL_RUINS_BIOMES[EnumBiome.TAIGA.id] = true;
        TRAIL_RUINS_BIOMES[EnumBiome.COLD_TAIGA.id] = true;
        TRAIL_RUINS_BIOMES[EnumBiome.MEGA_TAIGA.id] = true;
        TRAIL_RUINS_BIOMES[EnumBiome.MEGA_SPRUCE_TAIGA.id] = true;
        TRAIL_RUINS_BIOMES[EnumBiome.BIRCH_FOREST_M.id] = true;
        TRAIL_RUINS_BIOMES[EnumBiome.JUNGLE.id] = true;
    }

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        if (!isTrailRuinsBiome(chunk.getBiomeId(CHUNK_CENTER, CHUNK_CENTER))
                || !isCandidateChunk(level.getSeed(), chunkX, chunkZ)) {
            return;
        }

        final int x = chunkX << 4;
        final int z = chunkZ << 4;
        long randomState = random.getSeed();
        final JigsawLayout layout = TrailRuinsStructure.layout(level, x, findGenerationY(level, chunk), z, random);
        if (layout.isEmpty()) {
            return;
        }
        this.whenChunksPopulated(new Start(chunk, randomState), layout.bounds(), world ->
                spawnBrushables(world, TrailRuinsStructure.place(level, layout)));
    }

    /**
     * 从区块中心最高格往下跳过可替换方块，再减 15 格；与参考实现一致。
     * <p>
     * Descends from the highest block in the chunk centre through replaceable blocks, then subtracts
     * 15, matching the reference implementation.
     */
    private static int findGenerationY(ChunkManager level, FullChunk chunk) {
        final int x = (chunk.getX() << 4) + CHUNK_CENTER;
        final int z = (chunk.getZ() << 4) + CHUNK_CENTER;
        int y = chunk.getHighestBlockAt(CHUNK_CENTER, CHUNK_CENTER);
        while (y > level.getMinBlockY()
                && Block.get(level.getBlockIdAt(x, y, z), level.getBlockDataAt(x, y, z)).canBeReplaced()) {
            y--;
        }
        return Math.max(level.getMinBlockY() + 1, y - BURIED_DEPTH);
    }

    private static void spawnBrushables(Level world, TrailRuinsStructure.Placement placement) {
        if (world == null || placement.brushables().isEmpty()) {
            return;
        }
        for (TrailRuinsStructure.Brushable brushable : placement.brushables()) {
            final BlockVector3 pos = brushable.position();
            final CompoundTag nbt = BlockEntity.getDefaultCompound(pos.asVector3(), BlockEntity.BRUSHABLE_BLOCK)
                    .putString("LootTable", TrailRuinsChest.lootTable(brushable.rare()))
                    .putCompound("item", NBTIO.putItemHelper(brushable.item()));
            BlockActorSpawnTask.place(world, nbt, 2);
        }
    }

    /**
     * 该区块是否为所在区域唯一的候选：区域种子后按线性分布取 X/Z 偏移。
     * <p>
     * Whether the chunk is its region's single candidate; X/Z offsets are drawn linearly from the
     * region seed.
     */
    static boolean isCandidateChunk(long seed, int chunkX, int chunkZ) {
        return RandomSpreadPlacement.isCandidate(seed, chunkX, chunkZ, SPACING, SEPARATION, SALT,
                RandomSpreadPlacement.Spread.LINEAR);
    }

    /**
     * 群系闸门：对应原版 {@code has_structure_trail_ruins} 的针叶林/丛林/白桦林家族。
     * <p>
     * Biome gate for the vanilla {@code has_structure_trail_ruins} taiga/jungle/birch families.
     */
    static boolean isTrailRuinsBiome(int biome) {
        return biome >= 0 && biome < TRAIL_RUINS_BIOMES.length && TRAIL_RUINS_BIOMES[biome];
    }
}
