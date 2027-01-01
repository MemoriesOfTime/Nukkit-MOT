package cn.nukkit.level.biome;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.biome.OverworldClimate.Column;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.Normal;
import cn.nukkit.level.generator.noise.nukkit.f.SimplexF;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;

import java.util.Set;

/**
 * @author DaPorkchop_
 * Nukkit Project
 */
public class BiomeSelector {
    private static final Set<Integer> SNOWY_GROUND = Set.of(BlockID.GRASS, BlockID.DIRT, BlockID.PODZOL, BlockID.STONE,
            BlockID.GRAVEL, BlockID.SAND, BlockID.MYCELIUM);

    private final OverworldClimate climate;
    private final SimplexF temperature;
    private final SimplexF rainfall;
    private final SimplexF river;
    private final SimplexF ocean;
    private final SimplexF hills;
    private final SimplexF cave;

    /**
     * OldNormal 和已有插件依赖单参数构造器的版本 0 二维分布。
     * <p>
     * OldNormal and existing plugins rely on version 0 column biomes from this constructor.
     */
    public BiomeSelector(NukkitRandom random) {
        this(random, null);
    }

    /**
     * 用已按世界种子初始化的随机数和完整种子复现主世界气候。
     * <p>
     * Pass the generator's seeded RNG and the full world seed to reproduce the Overworld climate.
     */
    public BiomeSelector(NukkitRandom random, long worldSeed) {
        // NukkitRandom 只保留种子低 32 位。额外混入高位，保留旧选择器对地形随机流的消耗顺序。
        // NukkitRandom only seeds from 32 bits. Mix in the high bits without advancing the terrain RNG.
        this(random, new OverworldClimate(random.getSeed() ^ (worldSeed ^ (int) worldSeed)));
    }

    private BiomeSelector(NukkitRandom random, OverworldClimate climate) {
        this.climate = climate;
        this.temperature = new SimplexF(random, 2F, 1F / 8F, 1F / 2048f);
        this.rainfall = new SimplexF(random, 2F, 1F / 8F, 1F / 2048f);
        this.river = new SimplexF(random, 6f, 2 / 4f, 1 / 1024f);
        this.ocean = new SimplexF(random, 6f, 2 / 4f, 1 / 2048f);
        this.hills = new SimplexF(random, 2f, 2 / 4f, 1 / 2048f);
        // 独立随机流，避免消耗调用方共享随机数而改变下游地形噪声。
        // Independent random stream so the caller's shared RNG and downstream terrain noise stay unchanged.
        this.cave = new SimplexF(NukkitRandom.seeded(random.getSeed() ^ 0x9E3779B97F4A7C15L),
                2f, 2 / 4f, 1 / 1024f);
    }

    public boolean usesLegacyBiomes() {
        return climate == null;
    }

    /** 按方块坐标预测地表群系。<p>Predicts the surface biome at block coordinates. */
    public Biome pickBiome(int x, int z) {
        // 旧插件可只覆写带版本的重载。/ Legacy subclasses may override only the versioned overload.
        if (usesLegacyBiomes()) return pickBiome(x, z, 0);
        return this.climate.columnAt(x, z).surface.biome;
    }

    public record Terrain(float baseHeight, float variation) {
        public Terrain(Biome biome) {
            this(biome.getBaseHeight(), biome.getHeightVariation());
        }
    }

    /**
     * 主世界密度采样参数。插件设置过的起伏优先于气候默认值。
     * <p>
     * Overworld density inputs. Plugin changes to variation take precedence over climate defaults.
     */
    public Terrain sampleTerrain(int x, int z) {
        if (usesLegacyBiomes()) return new Terrain(pickBiome(x, z));
        Column column = climate.sample(x, z);
        float variation = column.surface.biome.getHeightVariation();
        float elevation = (float) (column.terrainY() - Normal.seaHeight);
        if (variation == column.surface.initialHeightVariation) {
            variation = 0.12f + 0.24f * Math.max(0, Math.min(1, (elevation - 10) / 70));
        }
        return new Terrain(elevation / OverworldClimate.HEIGHT_SCALE, variation);
    }

    /** 预测的地面高出海面的格数，不含地形噪声。<p>How far the ground is expected to lie above the sea, without terrain noise. */
    public float predictElevation(int x, int z) {
        return sampleTerrain(x, z).baseHeight() * OverworldClimate.HEIGHT_SCALE;
    }

    /**
     * 预测指定方块的气候群系。已生成区块应通过 Level 查询，以包含实际地表裁剪和插件修改。
     * <p>
     * Predicts the climate biome. Query Level for generated terrain and plugin edits.
     */
    public Biome pickBiomeAt(int x, int y, int z) {
        if (usesLegacyBiomes()) return pickBiome(x, z);
        Column column = this.climate.columnAt(x, z);
        EnumBiome cave = column.caveAt(y);
        return (cave == null ? column.surface : cave).biome;
    }

    /** 无独立洞穴群系时返回 null。<p>Returns null where the surface biome wins. */
    public Biome pickUndergroundBiome(int x, int y, int z) {
        if (usesLegacyBiomes()) return null;
        EnumBiome cave = this.climate.columnAt(x, z).caveAt(y);
        return cave == null ? null : cave.biome;
    }

    /**
     * 原版 spawn target 搜索得到的出生方块，y 为 0；旧版二维群系没有气候，返回 null。
     * <p>
     * Spawn block (y = 0) found by the vanilla spawn-target search; null with legacy 2D biomes.
     */
    public Vector3 findSpawn() {
        return usesLegacyBiomes() ? null : SpawnTargetSearch.find(climate::spawnFitness);
    }

    /**
     * 在基础地形生成后初始化群系，会覆盖区块已有的群系数据。
     * <p>
     * Run after base terrain generation. Replaces all existing biome data in the chunk.
     */
    public void fillBiomes(FullChunk chunk, int minY) {
        fillBiomes(chunk, minY, (column, biome, ground) -> biome);
    }

    /** 决定一列最终的地表群系，列号为 x << 4 | z。<p>Decides the final surface biome of a column, numbered x << 4 | z. */
    @FunctionalInterface
    public interface SurfaceBiome {
        int of(int column, int biome, int ground);
    }

    /** {@link #fillBiomes(FullChunk, int)}，可逐列替换地表群系。<p>{@link #fillBiomes(FullChunk, int)} with surface biomes that can be replaced per column. */
    public void fillBiomes(FullChunk chunk, int minY, SurfaceBiome override) {
        byte[] surface = new byte[256];
        int[] ground = new int[256];
        Column[] columns = usesLegacyBiomes() ? null : this.climate.columnsOf(chunk.getX(), chunk.getZ());
        for (int i = 0; i < surface.length; i++) {
            int x = i >> 4, z = i & 15;
            // 水面下的海床也要保留地表群系。
            // Preserve the seabed as well as the water column.
            ground[i] = chunk.getHighestBlockAt(x, z, false);
            while (ground[i] > minY) {
                int block = chunk.getBlockId(x, ground[i], z);
                if (block != BlockID.STILL_WATER && block != BlockID.WATER) break;
                ground[i]--;
            }
            int biome = columns == null ? pickBiome(chunk.getX() << 4 | x, chunk.getZ() << 4 | z).getId() : columns[i].surface.id;
            surface[i] = (byte) override.of(i, biome, ground[i]);
        }
        chunk.initializeBiomeColumns(surface);
        if (columns == null || !chunk.has3dBiomes()) return;

        for (int i = 0; i < columns.length; i++) {
            for (int y = minY; y <= ground[i] - 4; y++) {
                EnumBiome cave = columns[i].caveAt(y);
                if (cave != null) {
                    chunk.setBiomeId(i >> 4, y, i & 15, cave.id);
                }
            }
        }
    }

    /**
     * 在寒冷边界两侧交错积雪与裸地，让雪原逐渐过渡，而不是骤然中断。须在铺好地表之后调用。
     * <p>
     * Mixes snow and bare ground on both sides of the cold border, so snowy land fades out instead of ending abruptly.
     * Call once the ground cover is in place.
     *
     * @param maxY 世界的最高方块。<p>The highest block of the world.
     */
    public void blendSnow(FullChunk chunk, int maxY) {
        if (usesLegacyBiomes() || !climate.isNearFrostLine(chunk.getX(), chunk.getZ())) return;
        Column[] columns = climate.columnsOf(chunk.getX(), chunk.getZ());
        for (int i = 0; i < columns.length; i++) {
            int x = i >> 4, z = i & 15;
            // 与旧区块衔接处可能沿用其他群系。Land next to older chunks may keep another biome.
            if (!columns[i].isFrostLine() || chunk.getBiomeId(x, z) != columns[i].surface.id) continue;
            boolean snow = climate.hasSnow(columns[i], chunk.getX() << 4 | x, chunk.getZ() << 4 | z);
            int y = chunk.getHighestBlockAt(x, z, false);
            int block = chunk.getBlockId(x, y, z);
            if (!snow && block == BlockID.SNOW_LAYER) {
                chunk.setBlockId(x, y, z, BlockID.AIR);
            } else if (snow && y > Normal.seaHeight && y < maxY && SNOWY_GROUND.contains(block)) {
                chunk.setBlockId(x, y + 1, z, BlockID.SNOW_LAYER);
            }
        }
    }

    /**
     * 旧版二维算法，第三个参数始终是版本。三维请使用 {@link #pickBiomeAt}。
     * <p>Legacy 2D algorithm. The third argument is a version. Use {@link #pickBiomeAt} for XYZ.
     */
    public Biome pickBiome(int x, int z, int version) {
        float noiseOcean = ocean.noise2D(x, z, true);
        float noiseRiver = river.noise2D(x, z, true);
        float temperature = this.temperature.noise2D(x, z, true);
        float rainfall = this.rainfall.noise2D(x, z, true);

        EnumBiome biome;

        if (version < 2) {
            if (noiseOcean < -0.15f) {
                if (noiseOcean < -0.65f) {
                    biome = EnumBiome.MUSHROOM_ISLAND_SHORE;
                } else {
                    if (rainfall < 0f) {
                        if (temperature < -0.4f) {
                            biome = EnumBiome.FROZEN_OCEAN;
                        } else if (temperature < 0.5f) {
                            biome = EnumBiome.OCEAN;
                        } else {
                            biome = EnumBiome.WARM_OCEAN;
                        }
                    } else {
                        biome = EnumBiome.DEEP_OCEAN;
                    }
                }
            } else if (Math.abs(noiseRiver) < 0.04f) {
                if (temperature < -0.4f) {
                    biome = EnumBiome.FROZEN_RIVER;
                } else {
                    biome = EnumBiome.RIVER;
                }
            } else {
                float hills = this.hills.noise2D(x, z, true);
                if (temperature < -0.379f) {
                    // freezing
                    if (noiseOcean < -0.12f) {
                        biome = EnumBiome.COLD_BEACH;
                    } else if (rainfall < 0f) {
                        if (hills < -0.1f) {
                            biome = EnumBiome.COLD_TAIGA;
                        } else if (hills < 0.5f) {
                            biome = EnumBiome.COLD_TAIGA_HILLS;
                        } else {
                            biome = EnumBiome.COLD_TAIGA_M;
                        }
                    } else {
                        if (hills < 0.7f) {
                            biome = EnumBiome.ICE_PLAINS;
                        } else {
                            biome = EnumBiome.ICE_PLAINS_SPIKES;
                        }
                    }
                } else if (noiseOcean < -0.12f) {
                    biome = EnumBiome.BEACH;
                } else if (temperature < 0f) {
                    // cold
                    if (hills < 0.2f) {
                        if (rainfall < -0.5f) {
                            biome = EnumBiome.EXTREME_HILLS_M;
                        } else if (rainfall > 0.5f) {
                            biome = EnumBiome.EXTREME_HILLS_PLUS_M;
                        } else if (rainfall < 0f) {
                            biome = EnumBiome.EXTREME_HILLS;
                        } else {
                            biome = EnumBiome.EXTREME_HILLS_PLUS;
                        }
                    } else {
                        if (rainfall < -0.6) {
                            biome = EnumBiome.MEGA_TAIGA;
                        } else if (rainfall > 0.6) {
                            biome = EnumBiome.MEGA_SPRUCE_TAIGA;
                        } else if (rainfall < 0.2f) {
                            biome = EnumBiome.TAIGA;
                        } else {
                            biome = EnumBiome.TAIGA_M;
                        }
                    }
                } else if (temperature < 0.5f) {
                    // normal
                    if (temperature < 0.25f) {
                        if (rainfall < 0f) {
                            if (noiseOcean < 0f) {
                                biome = EnumBiome.SUNFLOWER_PLAINS;
                            } else {
                                biome = EnumBiome.PLAINS;
                            }
                        } else if (rainfall < 0.25f) {
                            if (noiseOcean < 0f) {
                                biome = EnumBiome.FLOWER_FOREST;
                            } else {
                                biome = EnumBiome.FOREST;
                            }
                        } else {
                            if (noiseOcean < 0f) {
                                biome = EnumBiome.BIRCH_FOREST_M;
                            } else {
                                biome = EnumBiome.BIRCH_FOREST;
                            }
                        }
                    } else {
                        if (rainfall < -0.2f) {
                            if (noiseOcean < 0f) {
                                biome = EnumBiome.SWAMPLAND_M;
                            } else {
                                biome = EnumBiome.SWAMP;
                            }
                        } else if (rainfall > 0.1f) {
                            if (noiseOcean < 0.155f) {
                                biome = EnumBiome.JUNGLE_M;
                            } else {
                                biome = EnumBiome.JUNGLE;
                            }
                        } else {
                            if (noiseOcean < 0f) {
                                biome = EnumBiome.ROOFED_FOREST_M;
                            } else {
                                biome = EnumBiome.ROOFED_FOREST;
                            }
                        }
                    }
                } else {
                    // hot
                    if (rainfall < 0f) {
                        if (noiseOcean < 0f) {
                            biome = EnumBiome.DESERT_M;
                        } else if (hills < 0f) {
                            biome = EnumBiome.DESERT_HILLS;
                        } else {
                            biome = EnumBiome.DESERT;
                        }
                    } else if (rainfall > 0.4f) {
                        if (noiseOcean < 0.155f) {
                            if (hills < 0f) {
                                biome = EnumBiome.SAVANNA_PLATEAU_M;
                            } else {
                                biome = EnumBiome.SAVANNA_M;
                            }
                        } else {
                            if (hills < 0f) {
                                biome = EnumBiome.SAVANNA_PLATEAU;
                            } else {
                                biome = EnumBiome.SAVANNA;
                            }
                        }
                    } else {
                        if (noiseOcean < 0f) {
                            if (hills < 0f) {
                                biome = EnumBiome.MESA_PLATEAU_F;
                            } else {
                                biome = EnumBiome.MESA_PLATEAU_F_M;
                            }
                        } else if (hills < 0f) {
                            if (noiseOcean < 0.2f) {
                                biome = EnumBiome.MESA_PLATEAU_M;
                            } else {
                                biome = EnumBiome.MESA_PLATEAU;
                            }
                        } else {
                            if (noiseOcean < 0.1f) {
                                biome = EnumBiome.MESA_BRYCE;
                            } else {
                                biome = EnumBiome.MESA;
                            }
                        }
                    }
                }
            }
        } else {
            if (noiseOcean < -0.15f) {
                if (noiseOcean < -0.65f) {
                    biome = EnumBiome.MUSHROOM_ISLAND_SHORE;
                } else {
                    if (rainfall < 0f) {
                        if (temperature < -0.45f) {
                            biome = EnumBiome.FROZEN_OCEAN;
                        } else if (temperature < -0.15f) {
                            biome = EnumBiome.COLD_OCEAN;
                        } else if (temperature < 0.2f) {
                            biome = EnumBiome.OCEAN;
                        } else if (temperature < 0.55f) {
                            biome = EnumBiome.LUKEWARM_OCEAN;
                        } else {
                            biome = EnumBiome.WARM_OCEAN;
                        }
                    } else {
                        if (temperature < -0.45f) {
                            biome = EnumBiome.DEEP_FROZEN_OCEAN;
                        } else if (temperature < -0.15f) {
                            biome = EnumBiome.DEEP_COLD_OCEAN;
                        } else if (temperature < 0.2f) {
                            biome = EnumBiome.DEEP_OCEAN;
                        } else if (temperature < 0.55f) {
                            biome = EnumBiome.DEEP_LUKEWARM_OCEAN;
                        } else {
                            biome = EnumBiome.WARM_OCEAN;
                        }
                    }
                }
            } else if (Math.abs(noiseRiver) < 0.04f) {
                if (temperature < -0.379f) {
                    biome = EnumBiome.FROZEN_RIVER;
                } else {
                    biome = EnumBiome.RIVER;
                }
            } else {
                float hills = this.hills.noise2D(x, z, true);
                if (temperature < -0.379f) {
                    //freezing
                    if (noiseOcean < -0.12f) {
                        biome = EnumBiome.COLD_BEACH;
                    } else if (rainfall < 0f) {
                        if (hills < -0.1f) {
                            biome = EnumBiome.COLD_TAIGA;
                        } else if (hills < 0.5f) {
                            biome = EnumBiome.COLD_TAIGA_HILLS;
                        } else {
                            biome = EnumBiome.COLD_TAIGA_M;
                        }
                    } else {
                        if (hills < 0) {
                            biome = EnumBiome.ICE_MOUNTAINS;
                        } else if (hills < 0.7f) {
                            biome = EnumBiome.ICE_PLAINS;
                        } else {
                            biome = EnumBiome.ICE_PLAINS_SPIKES;
                        }
                    }
                } else if (noiseOcean < -0.12f) {
                    //if (hills < -0.2225f) {
                    //    biome = EnumBiome.STONE_BEACH;
                    //} else {
                    biome = EnumBiome.BEACH;
                    //}
                } else if (temperature < 0f) {
                    //cold
                    if (hills < 0.2f) {
                        if (rainfall < -0.5f) {
                            biome = EnumBiome.EXTREME_HILLS_M;
                        } else if (rainfall > 0.5f) {
                            biome = EnumBiome.EXTREME_HILLS_PLUS_M;
                        } else if (rainfall < 0f) {
                            biome = EnumBiome.EXTREME_HILLS;
                        } else {
                            biome = EnumBiome.EXTREME_HILLS_PLUS;
                        }
                    } else {
                        if (rainfall < -0.6f) {
                            if (hills < 0.6f) {
                                biome = EnumBiome.MEGA_TAIGA_HILLS;
                            } else {
                                biome = EnumBiome.MEGA_TAIGA;
                            }
                        } else if (rainfall > 0.6f) {
                            if (hills < 0.6f) {
                                biome = EnumBiome.MEGA_SPRUCE_TAIGA_HILLS;
                            } else {
                                biome = EnumBiome.MEGA_SPRUCE_TAIGA;
                            }
                        } else if (rainfall < 0.2f) {
                            if (hills < 0.6f) {
                                biome = EnumBiome.TAIGA_HILLS;
                            } else {
                                biome = EnumBiome.TAIGA;
                            }
                        } else {
                            biome = EnumBiome.TAIGA_M;
                        }
                    }
                } else if (temperature < 0.5f) {
                    //normal
                    if (temperature < 0.25f) {
                        if (rainfall < 0f) {
                            if (noiseOcean < 0f) {
                                biome = EnumBiome.SUNFLOWER_PLAINS;
                            } else {
                                biome = EnumBiome.PLAINS;
                            }
                        } else if (rainfall < 0.25f) {
                            if (noiseOcean < 0f) {
                                biome = EnumBiome.FLOWER_FOREST;
                            } else {
                                if (hills < 0) {
                                    biome = EnumBiome.FOREST_HILLS;
                                } else {
                                    biome = EnumBiome.FOREST;
                                }
                            }
                        } else {
                            if (noiseOcean < 0f) {
                                if (hills < 0) {
                                    biome = EnumBiome.BIRCH_FOREST_HILLS_M;
                                } else {
                                    biome = EnumBiome.BIRCH_FOREST_M;
                                }
                            } else {
                                if (hills < 0) {
                                    biome = EnumBiome.BIRCH_FOREST_HILLS;
                                } else {
                                    biome = EnumBiome.BIRCH_FOREST;
                                }
                            }
                        }
                    } else {
                        if (rainfall < -0.2f) {
                            if (noiseOcean < 0f) {
                                biome = EnumBiome.SWAMPLAND_M;
                            } else {
                                biome = EnumBiome.SWAMP;
                            }
                        } else if (rainfall > 0.1f) {
                            if (noiseOcean < 0.155f) {
                                biome = EnumBiome.JUNGLE_M;
                            } else {
                                if (hills < 0) {
                                    if (rainfall < 0.2f) {
                                        biome = EnumBiome.BAMBOO_JUNGLE_HILLS;
                                    } else {
                                        biome = EnumBiome.JUNGLE_HILLS;
                                    }
                                } else {
                                    if (rainfall < 0.2f) {
                                        biome = EnumBiome.BAMBOO_JUNGLE;
                                    } else {
                                        biome = EnumBiome.JUNGLE;
                                    }
                                }
                            }
                        } else {
                            if (noiseOcean < 0f) {
                                biome = EnumBiome.ROOFED_FOREST_M;
                            } else {
                                biome = EnumBiome.ROOFED_FOREST;
                            }
                        }
                    }
                } else {
                    //hot
                    if (rainfall < 0f) {
                        if (noiseOcean < 0f) {
                            biome = EnumBiome.DESERT_M;
                        } else if (hills < 0f) {
                            biome = EnumBiome.DESERT_HILLS;
                        } else {
                            biome = EnumBiome.DESERT;
                        }
                    } else if (rainfall > 0.4f) {
                        if (noiseOcean < 0.155f) {
                            if (hills < 0f) {
                                biome = EnumBiome.SAVANNA_PLATEAU_M;
                            } else {
                                biome = EnumBiome.SAVANNA_M;
                            }
                        } else {
                            if (hills < 0f) {
                                biome = EnumBiome.SAVANNA_PLATEAU;
                            } else {
                                biome = EnumBiome.SAVANNA;
                            }
                        }
                    } else {
                        if (noiseOcean < 0f) {
                            if (hills < 0f) {
                                biome = EnumBiome.MESA_PLATEAU_F;
                            } else {
                                biome = EnumBiome.MESA_PLATEAU_F_M;
                            }
                        } else if (hills < 0f) {
                            if (noiseOcean < 0.2f) {
                                biome = EnumBiome.MESA_PLATEAU_M;
                            } else {
                                biome = EnumBiome.MESA_PLATEAU;
                            }
                        } else {
                            if (noiseOcean < 0.1f) {
                                biome = EnumBiome.MESA_BRYCE;
                            } else {
                                biome = EnumBiome.MESA;
                            }
                        }
                    }
                }
            }
        }

        return biome.biome;
    }

    /**
     * @deprecated 仅供复现旧版整列结果。请使用 {@link #pickUndergroundBiome(int, int, int)}。
     * <p>Legacy column approximation. Use {@link #pickUndergroundBiome(int, int, int)}.
     */
    @Deprecated
    public Biome pickUndergroundBiome(int x, int z) {
        if (this.cave.noise2D(x, z, true) <= 0.55f) {
            return null;
        }
        float temperature = this.temperature.noise2D(x, z, true);
        if (temperature < -0.2f) {
            return EnumBiome.ICE_CAVES.biome;
        }
        if (temperature < 0f) {
            return EnumBiome.DEEP_DARK.biome;
        }
        if (temperature < 0.2f) {
            return EnumBiome.DRIPSTONE_CAVES.biome;
        }
        if (temperature < 0.4f) {
            return EnumBiome.LUSH_CAVES.biome;
        }
        return EnumBiome.SULFUR_CAVES.biome;
    }
}
