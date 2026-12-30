package cn.nukkit.level.generator;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.noise.ClimateNoise;

import java.util.Arrays;
import java.util.SplittableRandom;

/**
 * 下界的地表。各群系的材质只覆盖地面与洞顶的几格，里面仍是下界岩，因此群系之间不会出现直落到底的墙面。
 * <p>
 * Surface of the Nether. Materials of a biome only cover a few blocks of floors and ceilings, with netherrack behind
 * them, so no wall runs from top to bottom between two biomes.
 * <p>
 * Modelled after SurfaceRuleData of <a href="https://www.minecraft.net/">Minecraft</a> Java Edition.
 */
final class NetherSurface implements BlockID {
    private static final int LAVA_LEVEL = 32;
    private static final int TOP = NetherTerrain.HEIGHT - 2;

    private final ClimateNoise depth;
    private final ClimateNoise selector;
    private final ClimateNoise patches;
    private final ClimateNoise soulSand;
    private final ClimateNoise gravel;
    private final ClimateNoise bare;
    private final ClimateNoise wart;

    NetherSurface(long seed) {
        SplittableRandom random = new SplittableRandom(seed ^ 0x5F4CEL);
        depth = new ClimateNoise(random, -6, 1, 1, 1);
        selector = new ClimateNoise(random, -4, 1);
        patches = new ClimateNoise(random, -5, 1, 0, 0, 0, 0, 0.013333);
        soulSand = new ClimateNoise(random, -8, 1, 1, 1, 1, 0, 0, 0, 0, 0.013333);
        gravel = new ClimateNoise(random, -8, 1, 1, 1, 1, 0, 0, 0, 0, 0.013333);
        bare = new ClimateNoise(random, -3, 1, 0, 0, 0.35);
        wart = new ClimateNoise(random, -3, 1, 0, 0, 0.9);
    }

    /** 先将全为岩石的区段整体填充，返回各区段是否已填充。<p>Fills sections of nothing but rock at once and tells which ones are done. */
    boolean[] fillSolid(FullChunk chunk, boolean[] rock) {
        boolean[] solid = new boolean[NetherTerrain.HEIGHT >> 4];
        Arrays.fill(solid, true);
        for (int i = 0; i < rock.length; i++) solid[i % NetherTerrain.HEIGHT >> 4] &= rock[i];
        for (int section = 0; section < solid.length; section++) {
            if (solid[section]) chunk.fillSection(section, NETHERRACK);
        }
        return solid;
    }

    /** 填充一列的岩石、地表与熔岩。<p>Fills one column with rock, surface and lava. */
    void fill(FullChunk chunk, boolean[] rock, boolean[] solid, int column, int biome) {
        int x = column >> 4, z = column & 15, worldX = chunk.getX() << 4 | x, worldZ = chunk.getZ() << 4 | z;
        int first = column * NetherTerrain.HEIGHT, thickness = (int) (depth.sample(worldX, worldZ) * 2.75 + 3);
        Materials materials = materialsAt(biome, worldX, worldZ);
        for (int y = TOP; y > 0; y--) {
            if (!rock[first + y]) {
                if (y <= LAVA_LEVEL) chunk.setBlockId(x, y, z, LAVA);
                continue;
            }
            int top = y, bottom = y;
            while (bottom > 1 && rock[first + bottom - 1]) bottom--;
            for (; y >= bottom; y--) {
                int block = NETHERRACK;
                if (y < TOP - 3) {
                    if (bottom > 1 && y - bottom <= thickness && materials.ceiling != 0) block = materials.ceiling;
                    else if (top < TOP && top - y <= thickness) block = floorAt(materials, top, top - y);
                }
                if (block != NETHERRACK || !solid[y >> 4]) chunk.setBlockId(x, y, z, block);
            }
            y = bottom;
        }
    }

    // 熔岩海岸的高度。The height of the shores of the lava sea.
    private static boolean isShore(int top) {
        return top >= LAVA_LEVEL - 3 && top <= LAVA_LEVEL + 2;
    }

    private static int floorAt(Materials materials, int top, int below) {
        if (materials.shore != 0 && isShore(top)) return materials.shore;
        if (materials.cover != 0) return below == 0 && top >= LAVA_LEVEL ? materials.cover : NETHERRACK;
        return materials.floor;
    }

    /** 某处的材质，0 表示不替换。{@code cover} 只有一格厚。<p>Materials of a place, 0 leaves the rock as it is. {@code cover} is one block thick. */
    private record Materials(int ceiling, int floor, int cover, int shore) {
    }

    private Materials materialsAt(int biome, int x, int z) {
        if (biome == EnumBiome.BASALT_DELTAS.id) {
            return new Materials(BASALT, selector.sample(x, z) >= 0 ? BASALT : BLACKSTONE, 0, shoreGravel(x, z));
        }
        if (biome == EnumBiome.SOUL_SAND_VALLEY.id) {
            int soul = selector.sample(x, z) >= 0 ? SOUL_SAND : SOUL_SOIL;
            return new Materials(soul, soul, 0, shoreGravel(x, z));
        }
        if (biome == EnumBiome.CRIMSON_FOREST.id) return new Materials(0, 0, forestFloor(x, z, CRIMSON_NYLIUM, BLOCK_NETHER_WART_BLOCK), 0);
        if (biome == EnumBiome.WARPED_FOREST.id) return new Materials(0, 0, forestFloor(x, z, WARPED_NYLIUM, WARPED_WART_BLOCK), 0);
        int shore = soulSand.sample(x, z) >= -0.012 ? SOUL_SAND : gravel.sample(x, z) >= -0.012 ? GRAVEL : 0;
        return new Materials(0, NETHERRACK, 0, shore);
    }

    private int shoreGravel(int x, int z) {
        return patches.sample(x, z) >= -0.012 ? GRAVEL : 0;
    }

    private int forestFloor(int x, int z, int nylium, int wartBlock) {
        if (bare.sample(x, z) >= 0.54) return NETHERRACK;
        return wart.sample(x, z) >= 1.17 ? wartBlock : nylium;
    }
}
