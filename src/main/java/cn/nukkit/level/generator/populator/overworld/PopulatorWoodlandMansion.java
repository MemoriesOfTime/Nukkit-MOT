package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.Server;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.mob.EntitySpider;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.block.BlockTypes;
import cn.nukkit.level.generator.loot.WoodlandMansionChest;
import cn.nukkit.level.generator.math.BoundingBox;
import cn.nukkit.level.generator.populator.type.PopulatorJigsawStructure;
import cn.nukkit.level.generator.structure.*;
import cn.nukkit.level.generator.structure.WoodlandMansionPieces.MansionPiece;
import cn.nukkit.level.generator.structure.WoodlandMansionPieces.MobSpawn;
import cn.nukkit.level.generator.structure.WoodlandMansionPieces.SpecialCell;
import cn.nukkit.level.generator.task.ActorSpawnTask;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.plugin.InternalPlugin;

import java.util.ArrayList;
import java.util.List;

/**
 * 林地府邸：每 80×80 区块区域三角分布取一个候选区块，仅黑森林/苍白花园群系，按 5×5 高度采样确定基点后
 * 逐区块生成 6×6 区块的府邸，并补箱子战利品、蜘蛛刷怪笼、卫道士/唤魔者/悦灵与地基。
 * <p>
 * Woodland mansion: one triangular-distributed candidate per 80x80 chunk region, dark forest / pale
 * garden only, anchored by a 5x5 height sample, then post-processed over its ~6x6 chunk footprint with chest loot,
 * a spider spawner, illagers/allays and a cobblestone foundation.
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>)
 * WoodlandMansionPopulator.
 */
public class PopulatorWoodlandMansion extends PopulatorJigsawStructure {
    protected static final int SPACING = 80;
    protected static final int SEPARATION = 20;
    protected static final int SALT = 10387319;

    /**
     * 5×5 高度采样与参考实现一致地夹到 64，避免府邸随水面下沉。
     * <p>
     * The 5x5 height sample is clamped to 64 like the reference, so the mansion never sinks below water level.
     */
    protected static final int MIN_HEIGHT = 64;

    /**
     * 与参考实现一致，府邸整体不旋转；模板旋转只覆盖部分方块状态，镜像状态也未处理。
     * <p>
     * The mansion is never rotated as a whole, matching the reference; template rotation only covers
     * part of the block states and mirrored states are not handled.
     */
    protected static final int ROTATION = 0;

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        if (!isRoofedForest(chunk) || !isCandidateChunk(level.getSeed(), chunkX, chunkZ)) {
            return;
        }

        final MansionStart start = new MansionStart(level, chunkX, chunkZ,
                new BlockVector3((chunkX << 4) + 8, startHeight(chunk), (chunkZ << 4) + 8));
        start.generatePieces(level, chunkX, chunkZ);
        if (!start.isValid()) {
            return;
        }

        final long seed = level.getSeed();
        random.setSeed(seed);
        final int r1 = random.nextInt();
        final int r2 = random.nextInt();

        final BoundingBox bounds = start.getBoundingBox();
        this.whenChunksPopulated(new Start(chunk, 0),
                new StructureBoundingBox(new BlockVector3(bounds.x0, bounds.y0, bounds.z0),
                        new BlockVector3(bounds.x1, bounds.y1, bounds.z1)),
                world -> {
                    // 延迟写入：此时覆盖区块的 population 已完成，provider 访问器不会命中已被 cleanChunks 的窗口
                    // Deferred write: every covered chunk is populated and the provider accessor no longer
                    // resolves through the population window that PopulationTask has already cleaned
                    final ChunkManager writeLevel = this.writeManager(world, level);
                    for (int cx = bounds.x0 >> 4; cx <= bounds.x1 >> 4; cx++) {
                        for (int cz = bounds.z0 >> 4; cz <= bounds.z1 >> 4; cz++) {
                            final NukkitRandom chunkRandom = randomWithSeed((long) cx * r1 ^ (long) cz * r2 ^ seed);
                            final int x = cx << 4;
                            final int z = cz << 4;
                            start.postProcess(writeLevel, chunkRandom,
                                    new BoundingBox(x, z, x + 15, z + 15), cx, cz);
                        }
                    }
                });
    }

    /**
     * 取区块中心 5×5 各列的最高方块 Y，夹到 {@link #MIN_HEIGHT} 后取最小值。经
     * {@link FullChunk#getHighestBlockAt(int, int)} 读取，population 期间高度图尚未重算时由它重建。
     * <p>
     * Highest block Y of each column in the chunk's centre 5x5, clamped to {@link #MIN_HEIGHT} and
     * reduced to the minimum. Read through {@link FullChunk#getHighestBlockAt(int, int)}, which rebuilds
     * the height cache that population has not recomputed yet.
     */
    static int startHeight(FullChunk chunk) {
        int minY = Integer.MAX_VALUE;
        for (int dx = 0; dx < 5; dx++) {
            for (int dz = 0; dz < 5; dz++) {
                minY = Math.min(minY, Math.max(chunk.getHighestBlockAt(dx + 7, dz + 7), MIN_HEIGHT));
            }
        }
        return minY;
    }

    static boolean isRoofedForest(FullChunk chunk) {
        final int biome = chunk.getBiomeId(7, 7);
        return biome == EnumBiome.ROOFED_FOREST.id || biome == EnumBiome.ROOFED_FOREST_M.id
                || biome == EnumBiome.PALE_GARDEN.id;
    }

    /**
     * 该区块是否为所在 80×80 区域唯一的候选：区域种子后按三角分布取两次偏移的平均值。
     * <p>
     * Whether the chunk is the region's single candidate; offsets use a triangular distribution
     * (two samples averaged) drawn from the region seed.
     */
    static boolean isCandidateChunk(long seed, int chunkX, int chunkZ) {
        return RandomSpreadPlacement.isCandidate(seed, chunkX, chunkZ, SPACING, SEPARATION, SALT,
                RandomSpreadPlacement.Spread.TRIANGULAR);
    }

    /**
     * {@code NukkitRandom(long)} 把 -1 当成「取当前时间」，种子恰为 -1 时必须用 {@code setSeed}。
     * <p>
     * {@code NukkitRandom(long)} treats -1 as "use current time", so seed via {@code setSeed} instead.
     */
    static NukkitRandom randomWithSeed(long seed) {
        return NukkitRandom.seeded(seed);
    }

    public static class MansionStart extends StructureStart {

        private final BlockVector3 origin;
        private List<MobSpawn> mobSpawns = List.of();

        public MansionStart(ChunkManager level, int chunkX, int chunkZ, BlockVector3 origin) {
            super(level, chunkX, chunkZ);
            this.origin = origin;
        }

        @Override
        public void generatePieces(ChunkManager level, int chunkX, int chunkZ) {
            final List<MansionPiece> generated = WoodlandMansionPieces.generate(this.origin, ROTATION, this.random);
            this.pieces.addAll(generated);

            final List<MobSpawn> spawns = new ArrayList<>();
            for (final MansionPiece piece : generated) {
                spawns.addAll(piece.planMobSpawns(this.random));
            }
            this.mobSpawns = List.copyOf(spawns);
            this.calculateBoundingBox();
        }

        /**
         * 先按区块写入结构件，再处理该区块内的箱子/刷怪笼/数据标记、刷怪与地基；每个特殊格子只会
         * 落在唯一一个区块里，所以不会被重复处理。
         * <p>
         * Places the pieces for this chunk, then handles its chests, spawner, data markers, mob spawns
         * and foundation. Every special cell belongs to exactly one chunk, so nothing is processed twice.
         */
        @Override
        public void postProcess(ChunkManager level, NukkitRandom random, BoundingBox boundingBox, int chunkX, int chunkZ) {
            super.postProcess(level, random, boundingBox, chunkX, chunkZ);
            this.processSpecialCells(level, random, boundingBox);
            this.spawnMobs(level, boundingBox, chunkX, chunkZ);
            this.fillFoundation(level, boundingBox);
        }

        @Override
        public String getType() {
            return "WoodlandMansion";
        }

        private void processSpecialCells(ChunkManager level, NukkitRandom random, BoundingBox chunkBox) {
            for (final StructurePiece piece : this.pieces) {
                if (!(piece instanceof MansionPiece mansion) || !piece.getBoundingBox().intersects(chunkBox)) {
                    continue;
                }
                for (final SpecialCell cell : mansion.getSpecialCells()) {
                    final BlockVector3 position = cell.position();
                    if (!chunkBox.isInside(position)) {
                        continue;
                    }
                    switch (cell.kind()) {
                        // 结构方块标记从不写入（放置路径跳过），这里无需清空气
                        // Structure-block markers are never written (placement skips them), so there
                        // is nothing to clear here
                        case MARKER -> {
                        }
                        case CHEST -> this.createChest(level, cell, random);
                        case SPAWNER -> this.createSpawner(level, position);
                    }
                }
            }
        }

        /**
         * 方块实体必须在主线程创建，postProcess 跑在 population 线程，因此交给 {@link BlockActorSpawnTask}。
         * <p>
         * Block entities belong on the main thread while postProcess runs on a population thread, so
         * hand the creation to {@link BlockActorSpawnTask}.
         */
        private void createChest(ChunkManager level, SpecialCell cell, NukkitRandom random) {
            final BlockVector3 position = cell.position();
            if (cell.metadata() != null) {
                // 数据标记本身就是箱子位置；模板里的结构方块已被跳过，这里补上箱子方块
                // A data marker is the chest position itself; the template's structure block was
                // skipped, so place the chest block here
                level.setBlockAt(position.x, position.y, position.z, BlockID.CHEST, cell.meta());
            } else {
                final int id = level.getBlockIdAt(position.x, position.y, position.z);
                if (id != BlockID.CHEST && id != BlockID.TRAPPED_CHEST) {
                    return;
                }
            }
            final BaseFullChunk chunk = level.getChunk(position.x >> 4, position.z >> 4);
            if (chunk == null || chunk.getProvider() == null) {
                return;
            }
            final ListTag<CompoundTag> items = new ListTag<>("Items");
            WoodlandMansionChest.get().create(items, random);
            final CompoundTag nbt = BlockEntity.getDefaultCompound(position.asVector3(), BlockEntity.CHEST)
                    .putList(items);
            BlockActorSpawnTask.place(chunk.getProvider().getLevel(), nbt, 0);
        }

        private void createSpawner(ChunkManager level, BlockVector3 position) {
            if (level.getBlockIdAt(position.x, position.y, position.z) != BlockID.MONSTER_SPAWNER) {
                return;
            }
            final BaseFullChunk chunk = level.getChunk(position.x >> 4, position.z >> 4);
            if (chunk == null || chunk.getProvider() == null) {
                return;
            }
            final CompoundTag nbt = BlockEntity.getDefaultCompound(position.asVector3(), BlockEntity.MOB_SPAWNER)
                    .putInt("EntityId", EntitySpider.NETWORK_ID);
            BlockActorSpawnTask.place(chunk.getProvider().getLevel(), nbt, 0);
        }

        /**
         * 实体必须在主线程创建，postProcess 跑在 population 线程，因此交给 {@link ActorSpawnTask}。
         * <p>
         * Entity creation belongs on the main thread while postProcess runs on a population thread, so
         * hand the spawn to {@link ActorSpawnTask}.
         */
        private void spawnMobs(ChunkManager level, BoundingBox chunkBox, int chunkX, int chunkZ) {
            if (this.mobSpawns.isEmpty()) {
                return;
            }
            final BaseFullChunk chunk = level.getChunk(chunkX, chunkZ);
            if (chunk == null || chunk.getProvider() == null) {
                return;
            }
            final Level world = chunk.getProvider().getLevel();
            for (final MobSpawn spawn : this.mobSpawns) {
                final BlockVector3 position = spawn.position();
                if (!chunkBox.isInside(position)) {
                    continue;
                }
                final CompoundTag nbt = Entity.getDefaultNBT(new Vector3(position.x + 0.5, position.y, position.z + 0.5))
                        .putString("id", String.valueOf(spawn.networkId()))
                        .putBoolean("Persistent", true);
                Server.getInstance().getScheduler().scheduleTask(InternalPlugin.INSTANCE, new ActorSpawnTask(world, nbt));
            }
        }

        /**
         * 原版 afterPlace：府邸下方有方块且该列属于任一结构件的，用圆石填到固体地面。
         * <p>
         * Vanilla afterPlace: columns inside any piece with a solid block at the start Y get cobblestone
         * down to the first solid ground.
         */
        private void fillFoundation(ChunkManager level, BoundingBox chunkBox) {
            final BoundingBox bounds = this.getBoundingBox();
            final int yStart = bounds.y0;
            final int minY = level.getMinBlockY();
            final int x0 = Math.max(chunkBox.x0, bounds.x0);
            final int x1 = Math.min(chunkBox.x1, bounds.x1);
            final int z0 = Math.max(chunkBox.z0, bounds.z0);
            final int z1 = Math.min(chunkBox.z1, bounds.z1);
            for (int x = x0; x <= x1; x++) {
                for (int z = z0; z <= z1; z++) {
                    if (level.getBlockIdAt(x, yStart, z) == BlockID.AIR || !this.isInsidePiece(x, yStart, z)) {
                        continue;
                    }
                    for (int y = yStart - 1; y > minY; y--) {
                        final int id = level.getBlockIdAt(x, y, z);
                        if (id != BlockID.AIR && !BlockTypes.isLiquid(id)) {
                            break;
                        }
                        level.setBlockAt(x, y, z, BlockID.COBBLESTONE, 0);
                    }
                }
            }
        }

        private boolean isInsidePiece(int x, int y, int z) {
            for (final StructurePiece piece : this.pieces) {
                final BoundingBox box = piece.getBoundingBox();
                if (x >= box.x0 && x <= box.x1 && y >= box.y0 && y <= box.y1 && z >= box.z0 && z <= box.z1) {
                    return true;
                }
            }
            return false;
        }
    }
}
