package cn.nukkit.level.generator;

import cn.nukkit.block.Block;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.Vector3;

/**
 * 在气候候选点附近的基础地形上选择出生点。
 * <p>
 * Chooses the world spawn on base terrain near the climate candidate.
 */
public final class OverworldSpawn {
    private static final int SEARCH_CHUNK_RADIUS = 5;

    private final Normal generator;
    private final LevelProvider provider;
    private final Vector3 candidate;

    private OverworldSpawn(Normal generator, LevelProvider provider) {
        this.generator = generator;
        this.provider = provider;
        this.candidate = generator.getSpawn();
    }

    public static void initialize(Normal generator, LevelProvider provider) {
        Site site = new OverworldSpawn(generator, provider).find();
        BaseFullChunk chunk = site.chunk();
        chunk.recalculateHeightMap();
        // 仅保存选中的区块，首次读取时仍走正常的区块加载流程。
        // Save only the selected chunk so its first read still follows the normal chunk load path.
        provider.saveChunk(chunk.getX(), chunk.getZ(), chunk);
        provider.setSpawn(site.position());
        provider.saveLevelData();
    }

    private Site find() {
        BaseFullChunk center = generate(candidate.getChunkX(), candidate.getChunkZ());
        Vector3 position = findDryLand(center);
        if (position != null) {
            return new Site(center, position);
        }
        for (int radius = 1; radius <= SEARCH_CHUNK_RADIUS; radius++) {
            Site site = findInRing(radius);
            if (site != null) {
                return site;
            }
        }
        int surface = center.getHighestBlockAt(candidate.getFloorX() & 15, candidate.getFloorZ() & 15, false);
        return new Site(center, new Vector3(candidate.x, surface + 1, candidate.z));
    }

    private Site findInRing(int radius) {
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                    continue;
                }
                BaseFullChunk chunk = generate(candidate.getChunkX() + dx, candidate.getChunkZ() + dz);
                Vector3 position = findDryLand(chunk);
                if (position != null) {
                    return new Site(chunk, position);
                }
            }
        }
        return null;
    }

    private BaseFullChunk generate(int chunkX, int chunkZ) {
        SimpleChunkManager manager = (SimpleChunkManager) generator.getChunkManager();
        BaseFullChunk chunk = provider.getEmptyChunk(chunkX, chunkZ);
        manager.setChunk(chunkX, chunkZ, chunk);
        try {
            generator.generateChunk(chunkX, chunkZ);
            BaseFullChunk generated = manager.getChunk(chunkX, chunkZ);
            generated.setGenerated();
            return generated;
        } finally {
            manager.cleanChunks(provider.getSeed());
        }
    }

    private Vector3 findDryLand(BaseFullChunk chunk) {
        int minX = chunk.getX() << 4;
        int minZ = chunk.getZ() << 4;
        int targetX = candidate.getFloorX() - minX;
        int targetZ = candidate.getFloorZ() - minZ;
        int bestDistance = Integer.MAX_VALUE;
        Vector3 best = null;
        for (int column = 0; column < 256; column++) {
            int x = column >> 4;
            int z = column & 15;
            int dx = x - targetX;
            int dz = z - targetZ;
            int distance = dx * dx + dz * dz;
            if (distance >= bestDistance) {
                continue;
            }
            int y = dryGroundY(chunk, x, z);
            if (y < provider.getMinBlockY()) {
                continue;
            }
            best = new Vector3(minX + x + 0.5, y + 1, minZ + z + 0.5);
            if (distance == 0) {
                return best;
            }
            bestDistance = distance;
        }
        return best;
    }

    private int dryGroundY(BaseFullChunk chunk, int x, int z) {
        int y = chunk.getHighestBlockAt(x, z, false);
        int[] state = chunk.getBlockState(x, y, z);
        Block ground = Block.get(state[0], state[1]);
        if (ground.canPassThrough() || !provider.getLevel().isFullBlock(ground)) {
            return provider.getMinBlockY() - 1;
        }
        return y;
    }

    private record Site(BaseFullChunk chunk, Vector3 position) {
    }
}
