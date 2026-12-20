package cn.nukkit.level;

import cn.nukkit.Server;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.item.EntityItem;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.LevelDBProvider;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.utils.collection.nb.Long2ObjectNonBlockingMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import org.objenesis.ObjenesisStd;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;

/** Standalone comparison of the public Level query on live native chunk maps. */
public final class NearbyLookupBenchmark {
    private static final int COUNT = 500;
    private static final ObjenesisStd ALLOC = new ObjenesisStd();
    private final Level level = ALLOC.newInstance(Level.class);
    private final Map<Long, Entity> origin;
    private final Entity[] actors = new Entity[COUNT];
    private final SimpleAxisAlignedBB[] queries = new SimpleAxisAlignedBB[COUNT];

    private static void set(Class<?> owner, Object target, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private NearbyLookupBenchmark(boolean sparse) throws Exception {
        LevelDBProvider provider = ALLOC.newInstance(LevelDBProvider.class);
        var chunks = Long2ObjectMaps.synchronize(new Long2ObjectOpenHashMap<BaseFullChunk>());
        set(Level.class, level, "server", Server.getInstance());
        set(Level.class, level, "provider", provider);
        set(LevelDBProvider.class, provider, "chunks", chunks);
        for (int i = 0; i < COUNT; i++) {
            int cx = sparse ? i / 20 % 5 - 2 : 0;
            int cz = sparse ? i / 100 - 2 : 0;
            long key = Level.chunkHash(cx, cz);
            BaseFullChunk chunk = chunks.get(key);
            if (chunk == null) {
                chunk = ALLOC.newInstance(LevelDBChunk.class);
                set(BaseFullChunk.class, chunk, "entities", new Long2ObjectNonBlockingMap<Entity>());
                chunks.put(key, chunk);
            }
            double x = sparse ? cx * 16 + 7 + i % 4 * .35 : 2 + i % 20 * .58;
            double z = sparse ? cz * 16 + 7 + i % 20 / 4 * .3 : 2 + i / 20 * .47;
            Entity e = actors[i] = ALLOC.newInstance(EntityItem.class);
            set(Entity.class, e, "id", (long) i);
            e.boundingBox = new SimpleAxisAlignedBB(x - .3, 64, z - .3, x + .3, 65.8, z + .3);
            queries[i] = new SimpleAxisAlignedBB(x - .75, 63.5, z - .75, x + .75, 65.5, z + .75);
            chunk.getEntities().put((long) i, e);
        }
        origin = level.getChunkEntities(0, 0, false);
    }

    private long run(boolean moving, boolean burst, boolean churn) {
        if (burst) actors[0].boundingBox.offset(1.25, 0, .25);
        long digest = 1;
        for (int i = 0; i < COUNT; i++) {
            var next = actors[(i + 1) % COUNT].boundingBox;
            if (moving) next.offset(1.25, 0, .25);
            if (churn) {
                origin.remove((long) i);
                origin.put((long) i, actors[i]);
            }
            for (Entity e : level.getNearbyEntities(queries[i], actors[i])) {
                digest = 31 * digest + e.getId();
            }
            digest = 31 * digest - 1;
            if (moving) next.offset(-1.25, 0, -.25);
        }
        if (burst) actors[0].boundingBox.offset(-1.25, 0, -.25);
        return digest;
    }

    public static void main(String[] args) throws Exception {
        Server server = ALLOC.newInstance(Server.class);
        set(Server.class, null, "instance", server);
        set(Server.class, server, "currentThread", Thread.currentThread());
        for (String scenario : new String[]{"dense", "burst", "moving", "spread", "churn"}) {
            var scene = new NearbyLookupBenchmark(scenario.equals("spread"));
            boolean moving = scenario.equals("moving");
            boolean burst = scenario.equals("burst");
            boolean churn = scenario.equals("churn");
            long digest = 0;
            for (int i = 0; i < 400; i++) digest += scene.run(moving, burst, churn);
            long[] times = new long[800];
            for (int i = 0; i < times.length; i++) {
                long start = System.nanoTime();
                digest += scene.run(moving, burst, churn);
                times[i] = System.nanoTime() - start;
            }
            Arrays.sort(times);
            System.out.printf(Locale.ROOT, "%s n=%d median_us=%.2f p95_us=%.2f p99_us=%.2f checksum=%016x%n",
                    scenario, times.length, (times[399] + times[400]) / 2000d, times[759] / 1000d,
                    times[791] / 1000d, digest);
        }
    }
}
