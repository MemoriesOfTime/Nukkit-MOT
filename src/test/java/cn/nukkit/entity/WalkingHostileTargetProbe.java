package cn.nukkit.entity;

import cn.nukkit.MockServer;
import cn.nukkit.entity.mob.EntityZombie;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.anvil.Anvil;
import cn.nukkit.level.format.anvil.Chunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.Flat;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import com.sun.management.ThreadMXBean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.Locale;

import static org.mockito.Mockito.when;

/**
 * Opt-in comparison: copy this file alone to the baseline, then run
 * mvn -Dtest=WalkingHostileTargetProbe test on both revisions.
 * Each pass checks every zombie once in one occupied chunk with no players.
 */
class WalkingHostileTargetProbe {
    private enum State { WARM, DIRTY, DIRTY_WITH_WRITE }

    static Level world(Path directory) throws Exception {
        MockServer.init();
        String path = directory.toAbsolutePath() + "/";
        Anvil.generate(path, "walkers", 0, Flat.class);
        BaseLang previous = MockServer.get().getLanguage();
        Level level;
        try {
            when(MockServer.get().getLanguage()).thenReturn(new BaseLang("eng"));
            level = new Level(MockServer.get(), "walkers", path, Anvil.class);
        } finally {
            when(MockServer.get().getLanguage()).thenReturn(previous);
        }
        level.setDimensionData(DimensionEnum.OVERWORLD.getDimensionData());
        level.isBeingConverted = true;
        return level;
    }

    private static final class CountingBox extends SimpleAxisAlignedBB {
        long checks;

        CountingBox() {
            super(7.2, 64, 7.2, 7.8, 65.8, 7.8);
        }

        @Override
        public boolean intersectsWith(AxisAlignedBB box) {
            checks++;
            return super.intersectsWith(box);
        }
    }

    @Test
    void probe(@TempDir Path directory) throws Exception {
        Level level = world(directory);
        int interval = MockServer.get().entityTargetSearchInterval;
        try {
            MockServer.get().entityTargetSearchInterval = 1;
            BaseFullChunk chunk = Chunk.getEmptyChunk(0, 0);
            level.getProvider().setChunk(0, 0, chunk);
            EntityWalking[] mobs = new EntityWalking[500];
            for (int n : new int[]{40, 100, 300, 500}) {
                for (int i = 0; i < n; i++) {
                    if (mobs[i] == null) {
                        mobs[i] = new EntityZombie(chunk, Entity.getDefaultNBT(new Vector3(7.5, 64, 7.5)));
                    }
                }
                if (chunk.getEntities().size() != n) throw new AssertionError("Missing residents");
                for (State state : State.values()) {
                    countChecks(mobs, n, state, chunk);
                    measure(mobs, n, state, chunk);
                }
            }
        } finally {
            MockServer.get().entityTargetSearchInterval = interval;
            level.getProvider().close();
        }
    }

    private static void countChecks(EntityWalking[] mobs, int n, State state, BaseFullChunk chunk) {
        AxisAlignedBB[] original = new AxisAlignedBB[n];
        CountingBox counter = new CountingBox();
        for (int i = 0; i < n; i++) {
            scan(mobs[i], State.DIRTY, chunk);
            original[i] = mobs[i].boundingBox;
            mobs[i].boundingBox = counter;
        }
        counter.checks = 0;
        for (int i = 0; i < n; i++) {
            mobs[i].boundingBox = original[i];
            scan(mobs[i], state, chunk);
            mobs[i].boundingBox = counter;
        }
        for (int i = 0; i < n; i++) mobs[i].boundingBox = original[i];
        System.out.printf(Locale.ROOT, "target-checks n=%d state=%s nonPlayerAABBs=%d%n", n, state, counter.checks);
    }

    private static void measure(EntityWalking[] mobs, int n, State state, BaseFullChunk chunk) {
        if (!(ManagementFactory.getThreadMXBean() instanceof ThreadMXBean bean)) return;
        if (!bean.isThreadAllocatedMemorySupported()) return;
        bean.setThreadAllocatedMemoryEnabled(true);
        int iterations = 10_000;
        for (int i = 0; i < iterations; i++) scan(mobs[i % n], state, chunk);
        for (int sample = 0; sample < 5; sample++) {
            long startBytes = bean.getCurrentThreadAllocatedBytes();
            long start = System.nanoTime();
            for (int i = 0; i < iterations; i++) scan(mobs[i % n], state, chunk);
            long elapsed = System.nanoTime() - start;
            long bytes = bean.getCurrentThreadAllocatedBytes() - startBytes;
            System.out.printf(Locale.ROOT, "target-scan n=%d state=%s sample=%d ns/op=%.2f B/op=%.2f%n",
                    n, state, sample, (double) elapsed / iterations, (double) bytes / iterations);
        }
    }

    private static void scan(EntityWalking mob, State state, BaseFullChunk chunk) {
        if (state == State.DIRTY_WITH_WRITE) chunk.getEntities().put(mob.getId(), mob);
        if (state != State.WARM) mob.level.setDirtyNearby(mob);
        mob.stayTime = 999;
        mob.checkTarget();
        if (mob.followTarget != null || mob.target != null) throw new AssertionError("Unexpected target");
    }
}
