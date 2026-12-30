package cn.nukkit.level.generator;

import cn.nukkit.math.NukkitRandom;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** 装饰随机流不能陷入短循环，否则草木会整块堆积。 / A decoration stream that loops piles plants up chunk by chunk. */
class ChunkRandomTest {

    /** 主世界一个区块的矿脉大约抽取的次数。 / Roughly what the ore veins of one overworld chunk draw. */
    private static final int ORE_DRAWS = 4300;
    private static final int PLANTS = 30;

    @Test
    void plantsStaySpreadOutAfterTheOreVeins() {
        int spots = 0;
        int chunks = 0;
        for (int x = -10; x < 10; x++) {
            for (int z = -10; z < 10; z++) {
                int distinct = plantSpots(new ChunkRandom(951897, x, z));
                assertTrue(distinct >= 20, "chunk " + x + ", " + z + " has only " + distinct + " plant spots");
                spots += distinct;
                chunks++;
            }
        }
        // 30 次投入 256 格的期望值为 28.4。30 throws into 256 cells hit 28.4 of them on average.
        assertEquals(28.4, (double) spots / chunks, 0.5);
    }

    private static int plantSpots(NukkitRandom random) {
        for (int i = 0; i < ORE_DRAWS; i++) random.nextInt();
        Set<Integer> spots = new HashSet<>();
        for (int i = 0; i < PLANTS; i++) spots.add(random.nextBoundedInt(16) << 4 | random.nextBoundedInt(16));
        return spots.size();
    }

    @Test
    void streamDoesNotLoop() {
        ChunkRandom random = new ChunkRandom(0, 0, 0);
        Set<Long> pairs = new HashSet<>();
        for (int i = 0; i < 100_000; i++) pairs.add((long) random.nextSignedInt() << 32 | random.nextInt());
        assertEquals(100_000, pairs.size());
    }

    @Test
    void decorationDependsOnlyOnTheSeedAndThePosition() {
        assertArrayEquals(draws(951897, 3, -5), draws(951897, 3, -5));
        assertFalse(Arrays.equals(draws(951897, 3, -5), draws(951897, -5, 3)));
        assertFalse(Arrays.equals(draws(951897, 1, 0), draws(951897, 0, 256)));
        assertFalse(Arrays.equals(draws(1, 0, 0), draws(1L << 32 | 1, 0, 0)), "all 64 seed bits count");
    }

    private static int[] draws(long seed, int chunkX, int chunkZ) {
        ChunkRandom random = new ChunkRandom(seed, chunkX, chunkZ);
        return IntStream.generate(random::nextInt).limit(16).toArray();
    }

    @Test
    void reseedingRestartsTheStream() {
        ChunkRandom random = new ChunkRandom(7, 1, 1);
        random.setSeed(42);
        int first = random.nextInt();
        random.nextInt();
        random.setSeed(42);
        assertEquals(first, random.nextInt());
    }
}
