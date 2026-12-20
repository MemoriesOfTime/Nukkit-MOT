package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.Server;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.math.BoundingBox;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.level.generator.structure.StructurePiece;
import cn.nukkit.level.generator.structure.StructureStart;
import cn.nukkit.level.generator.structure.VillagePieces;
import cn.nukkit.level.generator.task.CallbackableChunkGenerationTask;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.plugin.InternalPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public class PopulatorVillage extends Populator {
    protected static final int SIZE = 0;
    protected static final int SPACING = 32;
    protected static final int SEPARATION = 8;

    public PopulatorVillage() {
    }

    static boolean isValidBiome(int biome) {
        return biome == EnumBiome.PLAINS.id || biome == EnumBiome.SUNFLOWER_PLAINS.id
                || biome == EnumBiome.MEADOW.id || biome == EnumBiome.DESERT.id
                || biome == EnumBiome.SAVANNA.id || biome == EnumBiome.TAIGA.id
                || biome == EnumBiome.COLD_TAIGA.id || biome == EnumBiome.ICE_PLAINS.id;
    }

    @Override
    public void populate(final ChunkManager level, final int chunkX, final int chunkZ, final NukkitRandom random, final FullChunk chunk) {
        final int biome = chunk.getBiomeId(7, 7);
        if (!isValidBiome(biome)) return;

        final long seed = level.getSeed();
        final int cX = Math.floorDiv(chunkX, SPACING);
        final int cZ = Math.floorDiv(chunkZ, SPACING);
        random.setSeed(cX * 0x4f9939f508L + cZ * 0x1ef1565bd5L + seed + 0x9e7f70);
        if (chunkX != cX * SPACING + random.nextBoundedInt(SPACING - SEPARATION)
                || chunkZ != cZ * SPACING + random.nextBoundedInt(SPACING - SEPARATION)) return;

        final VillageStart start = new VillageStart(level, chunkX, chunkZ, biome);
        start.generatePieces(level, chunkX, chunkZ);
        if (!start.isValid()) return;

        random.setSeed(seed);
        final int r1 = random.nextInt();
        final int r2 = random.nextInt();

        final BoundingBox boundingBox = start.getBoundingBox();
        final List<BaseFullChunk> pending = new ArrayList<>();
        for (int cx = boundingBox.x0 >> 4; cx <= boundingBox.x1 >> 4; cx++) {
            for (int cz = boundingBox.z0 >> 4; cz <= boundingBox.z1 >> 4; cz++) {
                BaseFullChunk ck = level.getChunk(cx, cz);
                if (ck == null) {
                    ck = chunk.getProvider().getChunk(cx, cz, true);
                }
                if (!ck.isGenerated()) {
                    pending.add(ck);
                }
            }
        }

        // 等全部村庄区块生成后再统一写入，避免早处理区块漏掉延迟落位的部件。
        // Wait for every village chunk before placing, so chunks processed early never miss deferred pieces.
        if (pending.isEmpty()) {
            postProcessAllChunks(level, start, boundingBox, r1, r2, seed);
            return;
        }

        final AtomicInteger remaining = new AtomicInteger(pending.size());
        final Level world = chunk.getProvider().getLevel();
        for (final BaseFullChunk ck : pending) {
            Server.getInstance().getScheduler().scheduleAsyncTask(InternalPlugin.INSTANCE,
                    new CallbackableChunkGenerationTask<>(world, ck, start, structure -> {
                        if (remaining.decrementAndGet() == 0) {
                            postProcessAllChunks(level, structure, boundingBox, r1, r2, seed);
                        }
                    }));
        }
    }

    private static void postProcessAllChunks(final ChunkManager level, final StructureStart start,
                                             final BoundingBox boundingBox, final int r1, final int r2, final long seed) {
        for (int cx = boundingBox.x0 >> 4; cx <= boundingBox.x1 >> 4; cx++) {
            for (int cz = boundingBox.z0 >> 4; cz <= boundingBox.z1 >> 4; cz++) {
                final NukkitRandom rand = new NukkitRandom((long) cx * r1 ^ (long) cz * r2 ^ seed);
                final int x = cx << 4;
                final int z = cz << 4;
                start.postProcess(level, rand, new BoundingBox(x, z, x + 15, z + 15), cx, cz);
            }
        }
    }

    public enum Type {
        PLAINS, DESERT, SAVANNA, TAIGA, COLD; //BE

        public static Type byId(final int id) {
            final Type[] values = values();
            if (id < 0 || id >= values.length) {
                return Type.PLAINS;
            }
            return values[id];
        }
    }

    public static class VillageStart extends StructureStart {
        private final int biome;
        private boolean valid;

        public VillageStart(final ChunkManager level, final int chunkX, final int chunkZ, final int biome) {
            super(level, chunkX, chunkZ);
            this.biome = biome;
        }

        @Override
        public void generatePieces(final ChunkManager level, final int chunkX, final int chunkZ) {
            final VillagePieces.StartPiece start = new VillagePieces.StartPiece(level, 0, random, (chunkX << 4) + 2, (chunkZ << 4) + 2, biome, VillagePieces.getStructureVillageWeightedPieceList(random, SIZE), SIZE);
            pieces.add(start);
            start.addChildren(start, pieces, random);

            final List<StructurePiece> pendingRoads = start.pendingRoads;
            final List<StructurePiece> pendingHouses = start.pendingHouses;
            while (!pendingRoads.isEmpty() || !pendingHouses.isEmpty()) {
                if (pendingRoads.isEmpty()) {
                    pendingHouses.remove(random.nextBoundedInt(pendingHouses.size())).addChildren(start, pieces, random);
                } else {
                    pendingRoads.remove(random.nextBoundedInt(pendingRoads.size())).addChildren(start, pieces, random);
                }
            }

            calculateBoundingBox();

            int houseCount = 0;
            for (final StructurePiece piece : pieces) {
                if (!(piece instanceof VillagePieces.Road)) {
                    ++houseCount;
                }
            }
            valid = houseCount > 2;
        }

        @Override
        public boolean isValid() {
            return valid;
        }

        @Override
        public String getType() {
            return "Village";
        }
    }
}
