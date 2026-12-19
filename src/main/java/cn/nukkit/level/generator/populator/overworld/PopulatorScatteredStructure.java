package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.Server;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.level.generator.structure.ScatteredStructurePiece;
import cn.nukkit.level.generator.structure.StructureBoundingBox;
import cn.nukkit.level.generator.task.CallbackableScatteredGenerationTask;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.plugin.InternalPlugin;
import com.google.common.collect.Maps;
import com.google.common.collect.Sets;

import java.util.Map;
import java.util.Set;

public abstract class PopulatorScatteredStructure extends Populator {
    protected static final int MIN_DISTANCE = 8;
    protected static final int MAX_DISTANCE = 32;

    protected final Map<Long, Set<Long>> waitingChunks = Maps.newConcurrentMap();

    /**
     * 跨区块结构按坐标从传入的 {@link ChunkManager} 解析依赖区块，该 accessor 必须覆盖 3×3 窗口之外；
     * 区块解析不到时跳过生成且不登记等待。
     * <p>
     * Cross-chunk dependencies resolve by coordinate from the supplied {@link ChunkManager}, which must reach
     * beyond the 3x3 window; unresolvable chunks skip generation without registering waiters.
     */
    @Override
    public void populate(final ChunkManager level, final int chunkX, final int chunkZ, final NukkitRandom random, final FullChunk chunk) {
        if (!canGenerate(chunkX, chunkZ, random, chunk)) {
            return;
        }

        final ScatteredStructurePiece piece = getPiece(chunkX, chunkZ);
        final StructureBoundingBox boundingBox = piece.getBoundingBox();

        if (boundingBox.getMinChunkX() != boundingBox.getMaxChunkX() || boundingBox.getMinChunkZ() != boundingBox.getMaxChunkZ()) { // cross-chunk
            final Level world = chunk.getProvider().getLevel();
            final Set<BaseFullChunk> chunks = Sets.newHashSet();
            final Set<Long> indexes = Sets.newConcurrentHashSet();

            for (int cX = boundingBox.getMinChunkX(); cX <= boundingBox.getMaxChunkX(); cX++) {
                for (int cZ = boundingBox.getMinChunkZ(); cZ <= boundingBox.getMaxChunkZ(); cZ++) {
                    final BaseFullChunk ck = level.getChunk(cX, cZ);
                    if (ck == null) {
                        return;
                    }
                    if (!ck.isGenerated()) {
                        chunks.add(ck);
                        indexes.add(Level.chunkHash(cX, cZ));
                    }
                }
            }

            if (!chunks.isEmpty()) {
                try {
                    waitingChunks.put(Level.chunkHash(chunkX, chunkZ), indexes);
                    chunks.forEach(ck -> Server.getInstance().getScheduler().scheduleAsyncTask(InternalPlugin.INSTANCE, new CallbackableScatteredGenerationTask(world, ck, this, piece, level, chunkX, chunkZ)));
                } catch (RuntimeException | Error failure) {
                    abandon(chunkX, chunkZ);
                    Server server = Server.getInstance();
                    if (server != null) {
                        server.getLogger().error("Failed to schedule structure generation for chunk " + chunkX + ", " + chunkZ, failure);
                    }
                }
                return;
            }
        }

        generate(level, chunkX, chunkZ, piece);
    }

    protected void generate(final ChunkManager level, final int chunkX, final int chunkZ, final ScatteredStructurePiece piece) {
        try {
            piece.generate(level, new NukkitRandom(0xdeadbeef ^ (long) chunkX << 8 ^ chunkZ ^ level.getSeed()));
        } finally {
            waitingChunks.remove(Level.chunkHash(chunkX, chunkZ));
        }
    }

    public void generateChunkCallback(final ChunkManager level, final int startChunkX, final int startChunkZ, final ScatteredStructurePiece piece, final int chunkX, final int chunkZ) {
        final Set<Long> indexes = waitingChunks.get(Level.chunkHash(startChunkX, startChunkZ));
        if (indexes == null) {
            return;
        }
        if (!indexes.remove(Level.chunkHash(chunkX, chunkZ))) {
            return;
        }
        if (indexes.isEmpty() && waitingChunks.remove(Level.chunkHash(startChunkX, startChunkZ), indexes)) {
            generate(level, startChunkX, startChunkZ, piece);
        }
    }

    private void abandon(final int chunkX, final int chunkZ) {
        waitingChunks.remove(Level.chunkHash(chunkX, chunkZ));
    }

    protected boolean canGenerate(final int chunkX, final int chunkZ, final NukkitRandom random, final FullChunk chunk) {
        return (chunkX < 0 ? (chunkX - MAX_DISTANCE - 1) / MAX_DISTANCE : chunkX / MAX_DISTANCE) * MAX_DISTANCE + random.nextBoundedInt(MAX_DISTANCE - MIN_DISTANCE) == chunkX && (chunkZ < 0 ? (chunkZ - MAX_DISTANCE - 1) / MAX_DISTANCE : chunkZ / MAX_DISTANCE) * MAX_DISTANCE + random.nextBoundedInt(MAX_DISTANCE - MIN_DISTANCE) == chunkZ;
    }

    protected BlockVector3 getStart(final int chunkX, final int chunkZ) {
        return new BlockVector3(chunkX << 4, 64, chunkZ << 4);
    }

    protected abstract ScatteredStructurePiece getPiece(int chunkX, int chunkZ);
}
