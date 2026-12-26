package cn.nukkit.level.generator.populator.nether;

import cn.nukkit.math.NukkitRandom;

/**
 * 下界复杂结构（要塞/堡垒）共享的区域选择：每个 30×30 区域一个起点，起点再在两者之间二选一。
 * <p>
 * Shared region selection for the nether complex (fortress/bastion): one start per 30x30-chunk
 * region, then a selector picks fortress or bastion.
 * <p>
 * 独立成类是为了避免要塞 populator 反向依赖堡垒 populator；两者只依赖这里的区域与选择逻辑。
 * <p>
 * Kept separate so the fortress populator does not depend on the bastion populator; both only rely
 * on the region and selector logic here.
 */
final class NetherComplexPlacement {

    static final int REGION_SIZE_CHUNKS = 30;
    static final int EDGE_EXCLUSION_CHUNKS = 4;
    static final int PLACEMENT_SALT = 0x01CB0C88;

    private static final int CANDIDATE_OFFSET_BOUND = REGION_SIZE_CHUNKS - EDGE_EXCLUSION_CHUNKS;
    private static final int SELECTOR_BOUND = 6;
    private static final int FORTRESS_SELECTOR_COUNT = 2;
    private static final int REGION_X_MULTIPLIER = 0x9939F508;
    private static final int REGION_Z_MULTIPLIER = 0xF1565BD5;

    private NetherComplexPlacement() {
    }

    /**
     * 该区块是否是所在区域唯一的复杂结构起始区块（每个区域 1 个）。
     * <p>
     * Whether the chunk is the single complex start of its region.
     */
    static boolean isStart(long levelSeed, int chunkX, int chunkZ) {
        int regionX = Math.floorDiv(chunkX, REGION_SIZE_CHUNKS);
        int regionZ = Math.floorDiv(chunkZ, REGION_SIZE_CHUNKS);
        NukkitRandom random = NukkitRandom.seeded(regionSeed(levelSeed, regionX, regionZ));
        int candidateX = regionX * REGION_SIZE_CHUNKS + random.nextBoundedInt(CANDIDATE_OFFSET_BOUND);
        int candidateZ = regionZ * REGION_SIZE_CHUNKS + random.nextBoundedInt(CANDIDATE_OFFSET_BOUND);
        return candidateX == chunkX && candidateZ == chunkZ;
    }

    /**
     * 起始区块在堡垒/要塞之间二选一；后者留给要塞 populator。
     * <p>
     * The start picks bastion or fortress; the fortress branch is left to the fortress populator.
     */
    static boolean shouldGenerateBastion(long levelSeed, int chunkX, int chunkZ) {
        return isBastion(postSpreadRandom(levelSeed, chunkX, chunkZ));
    }

    /**
     * 在已消费两个候选偏移的随机源上抽取类型，调用方继续用它拼装。
     * <p>
     * Draws the type from a random that already consumed the two candidate offsets; the caller
     * continues to use it for assembly.
     */
    static boolean isBastion(NukkitRandom postSpreadRandom) {
        return postSpreadRandom.nextBoundedInt(SELECTOR_BOUND) >= FORTRESS_SELECTOR_COUNT;
    }

    /**
     * 与区域选择同源的随机数：先消费两个候选偏移，再交给调用方决定类型和拼装。
     * <p>
     * Region-derived random: consumes the two candidate offsets, then the caller decides the type and
     * drives assembly.
     */
    static NukkitRandom postSpreadRandom(long levelSeed, int chunkX, int chunkZ) {
        int regionX = Math.floorDiv(chunkX, REGION_SIZE_CHUNKS);
        int regionZ = Math.floorDiv(chunkZ, REGION_SIZE_CHUNKS);
        NukkitRandom random = NukkitRandom.seeded(regionSeed(levelSeed, regionX, regionZ));
        random.nextBoundedInt(CANDIDATE_OFFSET_BOUND);
        random.nextBoundedInt(CANDIDATE_OFFSET_BOUND);
        return random;
    }

    private static int regionSeed(long levelSeed, int regionX, int regionZ) {
        return regionX * REGION_X_MULTIPLIER + regionZ * REGION_Z_MULTIPLIER + (int) levelSeed + PLACEMENT_SALT;
    }
}
