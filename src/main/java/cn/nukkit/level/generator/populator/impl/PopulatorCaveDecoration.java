package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockGlowLichen;
import cn.nukkit.block.custom.properties.BlockProperties;
import cn.nukkit.block.properties.BlockPropertiesHelper;
import cn.nukkit.block.properties.enums.DripstoneThickness;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.noise.nukkit.f.SimplexF;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 装饰洞穴群系的地面与洞顶：繁茂洞穴的植被、溶洞的钟乳石、深暗之域的幽匿方块、硫磺洞的尖刺与水潭，以及冰窟的冰锥。
 * 须在洞穴与结构之后运行，只改动天然岩石。
 * <p>
 * Decorates the floors and ceilings of cave biomes: the plants of lush caves, speleothems of dripstone caves, sculk of
 * the deep dark, spikes and pools of sulfur caves, and icicles of ice caves. Runs after caves and structures and only
 * touches natural rock.
 */
public class PopulatorCaveDecoration extends Populator {
    private static final long NOISE_SALT = 0xCA7EDEC0L;
    private static final Set<Integer> ROCK = Set.of(STONE, DEEPSLATE, TUFF, DIRT, GRAVEL, CLAY_BLOCK, MOSS_BLOCK,
            DRIPSTONE_BLOCK, SCULK, SULFUR, CINNABAR, PACKED_ICE, CALCITE);
    private static final int CAN_SUMMON = 2;

    private SimplexF noise;
    private long noiseSeed;

    /** 一列中的一段空洞，两端都是方块。<p>An open stretch of a column with solid blocks at both ends. */
    private record Gap(int x, int z, int floor, int ceiling) {
        int height() {
            return ceiling - floor + 1;
        }
    }

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        CaveBiomes.Range range = CaveBiomes.find(level, chunk, PopulatorCaveDecoration::isCaveBiome);
        if (range == null) return;
        if (noise == null || noiseSeed != level.getSeed()) {
            noiseSeed = level.getSeed();
            noise = new SimplexF(NukkitRandom.seeded(noiseSeed ^ NOISE_SALT), 2, 0.5f, 1 / 9f);
        }
        List<Gap> gaps = findGaps(chunk, range);
        if (gaps.isEmpty()) return;

        for (int i = gaps.size() / 110 + random.nextBoundedInt(2); i > 0; i--) {
            growPillar(chunk, gaps.get(random.nextBoundedInt(gaps.size())), random);
        }
        for (int i = gaps.size() / 45 + random.nextBoundedInt(2); i > 0; i--) {
            fillPool(chunk, gaps.get(random.nextBoundedInt(gaps.size())), random);
        }
        for (Gap gap : gaps) {
            // 石柱可能已经占满这一段。A pillar may have filled this stretch.
            if (chunk.getBlockId(gap.x, gap.floor, gap.z) != AIR || chunk.getBlockId(gap.x, gap.ceiling, gap.z) != AIR) continue;
            int biome = chunk.getBiomeId(gap.x, gap.floor, gap.z);
            if (biome == EnumBiome.LUSH_CAVES.id) decorateLush(chunk, gap, random);
            else if (biome == EnumBiome.DRIPSTONE_CAVES.id) decorateDripstone(chunk, gap, random);
            else if (biome == EnumBiome.DEEP_DARK.id) decorateDeepDark(chunk, gap, random);
            else if (biome == EnumBiome.SULFUR_CAVES.id) decorateSulfur(chunk, gap, random);
            else if (biome == EnumBiome.ICE_CAVES.id) decorateIce(chunk, gap, random);
        }
    }

    private static boolean isCaveBiome(int biome) {
        return biome == EnumBiome.LUSH_CAVES.id || biome == EnumBiome.DRIPSTONE_CAVES.id
                || biome == EnumBiome.DEEP_DARK.id || biome == EnumBiome.SULFUR_CAVES.id
                || biome == EnumBiome.ICE_CAVES.id;
    }

    private static List<Gap> findGaps(FullChunk chunk, CaveBiomes.Range range) {
        List<Gap> gaps = new ArrayList<>();
        for (int i = 0; i < 256; i++) {
            int x = i >> 4, z = i & 15;
            int ceiling = Integer.MIN_VALUE;
            boolean open = chunk.getBlockId(x, range.maxY(), z) == AIR;
            for (int y = range.maxY() - 1; y >= range.minY(); y--) {
                boolean air = chunk.getBlockId(x, y, z) == AIR;
                if (air && !open) {
                    ceiling = y;
                } else if (!air && open && ceiling != Integer.MIN_VALUE) {
                    if (isCaveBiome(chunk.getBiomeId(x, y + 1, z))) gaps.add(new Gap(x, z, y + 1, ceiling));
                }
                open = air;
            }
        }
        return gaps;
    }

    private void decorateLush(FullChunk chunk, Gap gap, NukkitRandom random) {
        int x = gap.x, z = gap.z;
        if (coverRock(chunk, x, gap.ceiling + 1, z, MOSS_BLOCK, patch(chunk, x, gap.ceiling, z) > -0.35f)) {
            int roll = random.nextBoundedInt(100);
            if (roll < 15 && gap.height() > 2) {
                int length = 1 + random.nextBoundedInt(random.nextBoundedInt(4) == 0 ? 11 : 4);
                hangVines(chunk, gap, Math.min(length, gap.height() - 2), random);
            } else if (roll < 17) {
                chunk.setBlockId(x, gap.ceiling, z, SPORE_BLOSSOM);
            } else if (roll < 21) {
                attach(chunk, GLOW_LICHEN, x, gap.ceiling, z);
            }
        }
        if (!coverRock(chunk, x, gap.floor - 1, z, MOSS_BLOCK, true)) return;
        int roll = random.nextBoundedInt(100);
        if (roll < 24) {
            chunk.setFullBlockId(x, gap.floor, z, TALL_GRASS << Block.DATA_BITS | 1);
        } else if (roll < 36) {
            chunk.setBlockId(x, gap.floor, z, MOSS_CARPET);
        } else if (roll < 42) {
            chunk.setBlockId(x, gap.floor, z, roll < 40 ? AZALEA : FLOWERING_AZALEA);
        } else if (roll < 44) {
            growDripleaf(chunk, gap, random);
        }
    }

    private static void hangVines(FullChunk chunk, Gap gap, int length, NukkitRandom random) {
        for (int i = 0; i < length; i++) {
            boolean tip = i == length - 1;
            int id = random.nextBoundedInt(5) != 0 ? CAVE_VINES : tip ? CAVE_VINES_HEAD_WITH_BERRIES : CAVE_VINES_BODY_WITH_BERRIES;
            // 接近最大生长阶段，藤蔓不会很快垂到地面。Close to the oldest age, so the vines do not soon reach the floor.
            chunk.setFullBlockId(gap.x, gap.ceiling - i, gap.z, id << Block.DATA_BITS | 20 + random.nextBoundedInt(6));
        }
    }

    private static void growDripleaf(FullChunk chunk, Gap gap, NukkitRandom random) {
        int facing = random.nextBoundedInt(4);
        int stem = Math.min(random.nextBoundedInt(3), gap.height() - 2);
        for (int i = 0; i <= stem; i++) {
            chunk.setFullBlockId(gap.x, gap.floor + i, gap.z, i == stem ? States.DRIPLEAF_HEAD | facing << States.DRIPLEAF_FACING
                    : States.DRIPLEAF_STEM | facing << States.DRIPLEAF_FACING);
        }
    }

    private void decorateDripstone(FullChunk chunk, Gap gap, NukkitRandom random) {
        int x = gap.x, z = gap.z;
        // 钟乳石成簇出现，簇内的岩石换成滴水石块。Speleothems grow in clusters, where the rock turns into dripstone.
        boolean cluster = patch(chunk, x, gap.floor, z) > -0.1f;
        boolean ceiling = coverRock(chunk, x, gap.ceiling + 1, z, DRIPSTONE_BLOCK, cluster);
        boolean floor = coverRock(chunk, x, gap.floor - 1, z, DRIPSTONE_BLOCK, true);
        int hanging = ceiling && cluster && random.nextBoundedInt(100) < 22
                ? 1 + random.nextBoundedInt(random.nextBoundedInt(4) == 0 ? 6 : 3) : 0;
        int standing = floor && cluster && random.nextBoundedInt(100) < 16 ? 1 + random.nextBoundedInt(3) : 0;
        growSpeleothems(chunk, gap, POINTED_DRIPSTONE, hanging, standing);
        if (hanging == 0 && ceiling && random.nextBoundedInt(100) < 3) attach(chunk, GLOW_LICHEN, x, gap.ceiling, z);
    }

    private void decorateSulfur(FullChunk chunk, Gap gap, NukkitRandom random) {
        boolean cluster = patch(chunk, gap.x, gap.floor, gap.z) > 0;
        boolean ceiling = coverRock(chunk, gap.x, gap.ceiling + 1, gap.z, SULFUR, cluster);
        boolean floor = coverRock(chunk, gap.x, gap.floor - 1, gap.z, SULFUR, cluster);
        int hanging = ceiling && cluster && random.nextBoundedInt(100) < 30 ? 1 + random.nextBoundedInt(3) : 0;
        int standing = floor && cluster && random.nextBoundedInt(100) < 24 ? 1 + random.nextBoundedInt(3) : 0;
        growSpeleothems(chunk, gap, SULFUR_SPIKE, hanging, standing);
    }

    private void decorateIce(FullChunk chunk, Gap gap, NukkitRandom random) {
        int x = gap.x, z = gap.z;
        float patch = patch(chunk, x, gap.floor, z);
        if (coverRock(chunk, x, gap.ceiling + 1, z, PACKED_ICE, patch > -0.2f) && random.nextBoundedInt(100) < 24) {
            growSpeleothems(chunk, gap, ICICLE, 1 + random.nextBoundedInt(4), 0);
        }
        if (chunk.getBlockId(x, gap.floor, z) != AIR) return;
        if (random.nextBoundedInt(100) < 3) {
            if (coverRock(chunk, x, gap.floor - 1, z, PACKED_ICE, true)) {
                chunk.setFullBlockId(x, gap.floor, z, ICE_CRYSTAL << Block.DATA_BITS | BlockFace.UP.getIndex());
            }
        } else if (patch > 0.3f && isRock(chunk, x, gap.floor - 1, z)) {
            chunk.setFullBlockId(x, gap.floor, z, SNOW_LAYER << Block.DATA_BITS | random.nextBoundedInt(patch > 0.5f ? 3 : 1));
        }
    }

    private void decorateDeepDark(FullChunk chunk, Gap gap, NukkitRandom random) {
        int x = gap.x, z = gap.z;
        if (isRock(chunk, x, gap.ceiling + 1, z) && patch(chunk, x, gap.ceiling, z) > 0.15f) {
            if (random.nextBoundedInt(3) == 0) chunk.setBlockId(x, gap.ceiling + 1, z, SCULK);
            else if (gap.height() > 1) attach(chunk, SCULK_VEIN, x, gap.ceiling, z);
        }
        if (chunk.getBlockId(x, gap.floor - 1, z) != SCULK) return;
        int roll = random.nextBoundedInt(1000);
        if (roll < 14) {
            placeActive(chunk, x, gap.floor, z, SCULK_SENSOR << Block.DATA_BITS, BlockEntity.SCULK_SENSOR);
        } else if (roll < 18) {
            placeActive(chunk, x, gap.floor, z, SCULK_SHRIEKER << Block.DATA_BITS | CAN_SUMMON, BlockEntity.SCULK_SHRIEKER);
        } else if (roll < 22) {
            chunk.setBlockId(x, gap.floor - 1, z, SCULK_CATALYST);
        }
    }

    /** 上下两根相遇时在尖端合并。<p>The two tips merge when the columns meet. */
    private static void growSpeleothems(FullChunk chunk, Gap gap, int id, int hanging, int standing) {
        int height = gap.height();
        hanging = Math.min(hanging, standing > 0 ? height - 1 : height);
        boolean merged = hanging > 0 && standing > 0 && hanging + standing >= height;
        if (merged) standing = height - hanging;
        else standing = Math.min(standing, height);
        for (int i = 0; i < hanging; i++) {
            chunk.setFullBlockId(gap.x, gap.ceiling - i, gap.z, States.speleothem(id, true, i, hanging, merged));
        }
        for (int i = 0; i < standing; i++) {
            chunk.setFullBlockId(gap.x, gap.floor + i, gap.z, States.speleothem(id, false, i, standing, merged));
        }
    }

    /** 连接地面与洞顶、中间收细的岩柱。<p>A rock pillar between floor and ceiling that narrows towards the middle. */
    private static void growPillar(FullChunk chunk, Gap gap, NukkitRandom random) {
        int biome = chunk.getBiomeId(gap.x, gap.floor, gap.z);
        int material = biome == EnumBiome.DRIPSTONE_CAVES.id ? DRIPSTONE_BLOCK
                : biome == EnumBiome.ICE_CAVES.id ? PACKED_ICE : biome == EnumBiome.SULFUR_CAVES.id ? SULFUR : AIR;
        int height = gap.height();
        if (material == AIR || height < 5 || gap.x < 3 || gap.x > 12 || gap.z < 3 || gap.z > 12) return;
        if (!isRock(chunk, gap.x, gap.floor - 1, gap.z) || !isRock(chunk, gap.x, gap.ceiling + 1, gap.z)) return;
        double base = Math.min(3, 1.3 + height * (0.12 + random.nextBoundedInt(8) * 0.01));
        for (int y = gap.floor - 2; y <= gap.ceiling + 2; y++) {
            double along = Math.min(1, Math.abs(2.0 * (y - gap.floor + 1) / (height + 1) - 1));
            double radius = 0.7 + (base - 0.7) * along * along * along;
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    if (dx * dx + dz * dz <= radius * radius && chunk.getBlockId(gap.x + dx, y, gap.z + dz) == AIR) {
                        chunk.setBlockId(gap.x + dx, y, gap.z + dz, material);
                    }
                }
            }
        }
    }

    /** 在平坦处挖一格深的水潭，四周必须有方块围住。<p>Digs a pool one block deep into level ground that is closed on every side. */
    private static void fillPool(FullChunk chunk, Gap gap, NukkitRandom random) {
        int biome = chunk.getBiomeId(gap.x, gap.floor, gap.z);
        int bed = biome == EnumBiome.LUSH_CAVES.id ? CLAY_BLOCK : biome == EnumBiome.DRIPSTONE_CAVES.id ? DRIPSTONE_BLOCK
                : biome == EnumBiome.SULFUR_CAVES.id ? POTENT_SULFUR : AIR;
        int radius = 1 + random.nextBoundedInt(3);
        if (bed == AIR || Math.min(gap.x, gap.z) <= radius || Math.max(gap.x, gap.z) >= 15 - radius) return;
        int surface = gap.floor - 1, limit = radius * radius + 1;
        for (int dx = -radius - 1; dx <= radius + 1; dx++) {
            for (int dz = -radius - 1; dz <= radius + 1; dz++) {
                int x = gap.x + dx, z = gap.z + dz;
                boolean inside = dx * dx + dz * dz <= limit;
                if (Block.solidState(chunk.getBlockId(x, surface, z)) != 1) return;
                if (inside && (chunk.getBlockId(x, gap.floor, z) != AIR || !isRock(chunk, x, surface, z)
                        || !isRock(chunk, x, surface - 1, z))) return;
            }
        }
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > limit) continue;
                int x = gap.x + dx, z = gap.z + dz;
                chunk.setBlockId(x, surface, z, STILL_WATER);
                if (bed != POTENT_SULFUR) chunk.setBlockId(x, surface - 1, z, bed);
                else if (random.nextBoundedInt(3) == 0) placeActive(chunk, x, surface - 1, z, bed << Block.DATA_BITS, BlockEntity.POTENT_SULFUR);
            }
        }
    }

    private float patch(FullChunk chunk, int x, int y, int z) {
        return noise.noise3D(chunk.getX() << 4 | x, y, chunk.getZ() << 4 | z, true);
    }

    private static boolean isRock(FullChunk chunk, int x, int y, int z) {
        return ROCK.contains(chunk.getBlockId(x, y, z));
    }

    /** 替换天然岩石，返回该处最终是否为指定方块。<p>Replaces natural rock and returns whether the block now is the given one. */
    private static boolean coverRock(FullChunk chunk, int x, int y, int z, int cover, boolean replace) {
        if (replace && isRock(chunk, x, y, z)) chunk.setBlockId(x, y, z, cover);
        return chunk.getBlockId(x, y, z) == cover;
    }

    private static void attach(FullChunk chunk, int id, int x, int y, int z) {
        chunk.setFullBlockId(x, y, z, id << Block.DATA_BITS | BlockGlowLichen.UP_BIT);
    }

    private static void placeActive(FullChunk chunk, int x, int y, int z, int state, String blockEntity) {
        chunk.setFullBlockId(x, y, z, state);
        if (chunk.getProvider() == null || chunk.getProvider().getLevel() == null) return;
        Vector3 position = new Vector3(chunk.getX() << 4 | x, y, chunk.getZ() << 4 | z);
        BlockActorSpawnTask.place(chunk.getProvider().getLevel(), BlockEntity.getDefaultCompound(position, blockEntity), 2);
    }

    /** 首次装饰时才查询，方块注册表此时已经就绪。<p>Looked up on first use, once the block registry is ready. */
    private static final class States {
        static final int DRIPLEAF_STEM = BIG_DRIPLEAF << Block.DATA_BITS;
        static final int DRIPLEAF_HEAD = with(BIG_DRIPLEAF, 0, "big_dripleaf_head", true);
        static final int DRIPLEAF_FACING = 3;

        static int speleothem(int id, boolean hanging, int index, int length, boolean merged) {
            DripstoneThickness thickness = index == length - 1 ? merged ? DripstoneThickness.MERGE : DripstoneThickness.TIP
                    : index == length - 2 ? DripstoneThickness.FRUSTUM
                    : index == 0 ? DripstoneThickness.BASE : DripstoneThickness.MIDDLE;
            int state = with(id, with(id, 0, "hanging", hanging), "dripstone_thickness", thickness);
            return id == ICICLE ? with(id, state, "attached_bit", index == 0) : state;
        }

        private static int with(int id, int state, String property, java.io.Serializable value) {
            BlockProperties properties = ((BlockPropertiesHelper) Block.get(id)).getBlockProperties();
            return id << Block.DATA_BITS | properties.setValue(state & Block.DATA_MASK, property, value);
        }
    }
}
