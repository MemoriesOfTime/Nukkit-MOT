package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.Server;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.loot.BuriedTreasureChest;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.level.generator.structure.RandomSpreadPlacement;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.plugin.InternalPlugin;

/**
 * 埋藏的宝藏：每 4×4 区块区域取一个候选区块，海滩群系下从地表（含水面）往下找到砂岩/石头层上方，
 * 把箱子埋进沙层并用沙和岩层封住周围空腔。
 * <p>
 * Buried treasure: one candidate chunk per 4x4 region; on beach biomes it descends from the surface
 * (water included) to the block above the sandstone/stone layer, buries the chest there and seals the
 * surrounding pocket with sand or the base rock.
 * <p>
 * 布局参数取自 PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>)
 * BuriedTreasurePopulator（salt 16842397、间距 4/2、三角分布）；该参考实现只登记 AABB，
 * 箱子与封口逻辑按 Minecraft Java 版的 BuriedTreasurePieces#postProcess 重写。
 * <p>
 * Layout constants follow PowerNukkitX BuriedTreasurePopulator (salt 16842397, spacing 4/2, triangular
 * spread); that reference only registers an AABB, so the chest and pocket sealing are rewritten from
 * Minecraft Java's BuriedTreasurePieces#postProcess.
 */
public class PopulatorBuriedTreasure extends Populator {
    protected static final int SPACING = 4;
    protected static final int SEPARATION = 2;
    protected static final int SALT = 16842397;

    /** 箱子固定落在区块内 (9, 9)，包围盒与封口范围都不跨区块 / Chest sits at chunk-local (9, 9); box and sealing never cross a chunk. */
    private static final int CHUNK_CENTER = 9;
    private static final int BIOME_SAMPLE = 8;

    private static final boolean[] BEACH_BIOMES = new boolean[256];

    static {
        BEACH_BIOMES[EnumBiome.BEACH.id] = true;
        BEACH_BIOMES[EnumBiome.COLD_BEACH.id] = true;
        BEACH_BIOMES[EnumBiome.STONE_BEACH.id] = true;
        BEACH_BIOMES[EnumBiome.MUSHROOM_ISLAND_SHORE.id] = true;
    }

    @Override
    public void populate(final ChunkManager level, final int chunkX, final int chunkZ, final NukkitRandom random, final FullChunk chunk) {
        // 高石岸的海平面采样可能落在洞穴群系里。 / Sea level can lie in a cave below a high stony shore.
        final int biome = chunk.getBiomeId(BIOME_SAMPLE, BIOME_SAMPLE);
        if (biome < 0 || biome >= BEACH_BIOMES.length || !BEACH_BIOMES[biome]
            || !isCandidateChunk(level.getSeed(), chunkX, chunkZ)) {
            return;
        }

        final int x = (chunkX << 4) + CHUNK_CENTER;
        final int z = (chunkZ << 4) + CHUNK_CENTER;
        final int y = findChestY(level, chunk, x, z);
        if (y < level.getMinBlockY()) {
            return;
        }

        final BlockVector3 chest = new BlockVector3(x, y, z);
        sealPocket(level, chest);
        level.setBlockAt(chest.x, chest.y, chest.z, BlockID.CHEST, 2); // 原版默认朝北 / vanilla default faces north
        spawnLoot(chunk, random, chest);
    }

    /**
     * 从地表往下一格一格找“下方是砂岩/石头”的位置；找不到返回 minY 以下。
     * <p>
     * Descends from the surface until the block below is sandstone or stone, returning that y;
     * returns below minY when the column has no such base.
     */
    private static int findChestY(final ChunkManager level, final FullChunk chunk, final int x, final int z) {
        int y = chunk.getHighestBlockAt(x & 0xf, z & 0xf) + 1;
        final int minY = level.getMinBlockY();
        while (y > minY) {
            if (isBaseRock(level.getBlockIdAt(x, y - 1, z))) {
                return y;
            }
            --y;
        }
        return minY - 1;
    }

    /**
     * 按原版规则封口：邻居是空气/液体时，其下方也通透且不是正上方则填基岩层，否则填当前方块（空气/液体则用沙）。
     * <p>
     * Vanilla sealing: an open neighbour is filled with the base rock when the block below it is also
     * open and it is not the cell above the chest; every other open neighbour gets the current block,
     * or sand when the chest cell held air or a liquid.
     */
    private static void sealPocket(final ChunkManager level, final BlockVector3 chest) {
        final int softId = level.getBlockIdAt(chest.x, chest.y, chest.z);
        final int softMeta = level.getBlockDataAt(chest.x, chest.y, chest.z);
        final boolean softSolid = softId != BlockID.AIR && !isLiquid(softId);
        final int rockId = level.getBlockIdAt(chest.x, chest.y - 1, chest.z);
        final int rockMeta = level.getBlockDataAt(chest.x, chest.y - 1, chest.z);

        for (final BlockFace face : BlockFace.values()) {
            final int nx = chest.x + face.getXOffset();
            final int ny = chest.y + face.getYOffset();
            final int nz = chest.z + face.getZOffset();
            if (!isOpen(level, nx, ny, nz)) {
                continue;
            }
            if (face != BlockFace.UP && isOpen(level, nx, ny - 1, nz)) {
                level.setBlockAt(nx, ny, nz, rockId, rockMeta);
            } else if (softSolid) {
                level.setBlockAt(nx, ny, nz, softId, softMeta);
            } else {
                level.setBlockAt(nx, ny, nz, BlockID.SAND);
            }
        }
    }

    /** 箱子始终在本区块内，直接用 population 区块生成方块实体 / The chest is always in this chunk, so spawn its block entity from the population chunk. */
    private static void spawnLoot(final FullChunk chunk, final NukkitRandom random, final BlockVector3 chest) {
        final ListTag<CompoundTag> items = new ListTag<>("Items");
        BuriedTreasureChest.get().create(items, random);
        final CompoundTag nbt = BlockEntity.getDefaultCompound(chest.asVector3(), BlockEntity.CHEST).putList(items);
        Server.getInstance().getScheduler().scheduleTask(InternalPlugin.INSTANCE,
            new BlockActorSpawnTask(chunk.getProvider().getLevel(), nbt));
    }

    /** 原版 base rock 判定；花岗岩/闪长岩/安山岩在 MOT 中是 STONE 的 meta。 */
    private static boolean isBaseRock(final int id) {
        return id == BlockID.SANDSTONE || id == BlockID.STONE;
    }

    private static boolean isOpen(final ChunkManager level, final int x, final int y, final int z) {
        final int id = level.getBlockIdAt(x, y, z);
        return id == BlockID.AIR || isLiquid(id);
    }

    private static boolean isLiquid(final int id) {
        return id == BlockID.WATER || id == BlockID.STILL_WATER || id == BlockID.LAVA || id == BlockID.STILL_LAVA;
    }

    /**
     * 该区块是否为所在 4×4 区域唯一的候选：regionSeed 后用三角形分布取偏移（两次抽样取平均）。
     * <p>
     * Whether the chunk is the region's single candidate; offsets use a triangular distribution
     * (two samples averaged) drawn from the region seed.
     */
    static boolean isCandidateChunk(final long seed, final int chunkX, final int chunkZ) {
        return RandomSpreadPlacement.isCandidate(seed, chunkX, chunkZ, SPACING, SEPARATION, SALT,
                RandomSpreadPlacement.Spread.TRIANGULAR);
    }

    /** 负数安全整除（等价于 floor(chunk / SPACING)）/ Negative-safe region index (equals floor(chunk / SPACING)). */
    static int regionCoordinate(final int chunk) {
        return (chunk < 0 ? chunk - (SPACING - 1) : chunk) / SPACING;
    }
}
