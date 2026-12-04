package cn.nukkit.entity;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.ServerTestBridge;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockAir;
import cn.nukkit.block.BlockStone;
import cn.nukkit.entity.passive.EntityCow;
import cn.nukkit.entity.passive.EntityWalkingAnimal;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.PlayerRangeMap;
import cn.nukkit.level.WalkingProbeLevelBridge;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.anvil.Chunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import com.sun.management.ThreadMXBean;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import org.objenesis.ObjenesisStd;

import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Exact EntityCow.onUpdate, including native entityBaseTick, target search,
 * movement and lookAt/scheduleUpdate. No entity or nearby-query overrides.
 * Repeated ordinary age1->2 episodes; excludes periodic love particles/breeding,
 * effects, damage, pathfinding and actual clients.
 * Overlay with a non-LevelDB test provider uses CollisionHelper's fallback, not the LevelDB fast path.
 * Reset and cold-cache invalidation are outside each per-call allocation counter.
 * Caffeine background maintenance allocations are outside this thread's metric.
 */
public final class NativeWalkingFullAiAllocationProbe {
    private static volatile double stateSink;
    private static volatile boolean resultSink;
    private static final double X = 5.5, Y = 64, Z = 5.5;
    private static final ObjenesisStd OBJENESIS = new ObjenesisStd();

    public static final class ProbeLevelProvider implements LevelProvider {
        private final Level level;
        private final Map<Long, BaseFullChunk> chunks = new HashMap<>();
        private String name = "full-ai-probe";
        private GameRules gameRules = GameRules.getDefault();
        private Vector3 spawn = new Vector3(0, 64, 0);
        private boolean raining;
        private int rainTime = 12000;
        private boolean thundering;
        private int thunderTime = 12000;
        private long currentTick;
        private long time;
        private long seed;

        public ProbeLevelProvider(Level level, String path) {
            this.level = level;
        }

        public static boolean usesChunkSection() {
            return true;
        }

        public static cn.nukkit.level.format.anvil.ChunkSection createChunkSection(int y) {
            return cn.nukkit.level.format.anvil.Anvil.createChunkSection(y);
        }

        @Override public void requestChunkTask(ObjectSet<GameVersion> protocols, int chunkX, int chunkZ) {}
        @Override public String getPath() { return ""; }
        @Override public String getGenerator() { return "flat"; }
        @Override public Map<String, Object> getGeneratorOptions() { return Collections.emptyMap(); }
        @Override public BaseFullChunk getLoadedChunk(int x, int z) { return chunks.get(Level.chunkHash(x, z)); }
        @Override public BaseFullChunk getLoadedChunk(long hash) { return chunks.get(hash); }
        @Override public BaseFullChunk getChunk(int x, int z) { return chunks.get(Level.chunkHash(x, z)); }
        @Override public BaseFullChunk getChunk(int x, int z, boolean create) { return chunks.get(Level.chunkHash(x, z)); }
        @Override public BaseFullChunk getEmptyChunk(int x, int z) { return Chunk.getEmptyChunk(x, z, this); }
        @Override public void saveChunks() {}
        @Override public void saveChunk(int x, int z) {}
        @Override public void saveChunk(int x, int z, FullChunk chunk) {}
        @Override public void unloadChunks() {}
        @Override public boolean loadChunk(int x, int z) { return isChunkLoaded(x, z); }
        @Override public boolean loadChunk(int x, int z, boolean create) { return isChunkLoaded(x, z); }
        @Override public boolean unloadChunk(int x, int z) { return false; }
        @Override public boolean unloadChunk(int x, int z, boolean safe) { return false; }
        @Override public boolean isChunkGenerated(int x, int z) { return isChunkLoaded(x, z); }
        @Override public boolean isChunkPopulated(int x, int z) { return isChunkLoaded(x, z); }
        @Override public boolean isChunkLoaded(int x, int z) { return chunks.containsKey(Level.chunkHash(x, z)); }
        @Override public boolean isChunkLoaded(long hash) { return chunks.containsKey(hash); }
        @Override public void setChunk(int chunkX, int chunkZ, FullChunk chunk) {
            if (chunk instanceof BaseFullChunk base) {
                chunks.put(Level.chunkHash(chunkX, chunkZ), base);
            }
        }
        @Override public String getName() { return name; }
        @Override public boolean isRaining() { return raining; }
        @Override public void setRaining(boolean raining) { this.raining = raining; }
        @Override public int getRainTime() { return rainTime; }
        @Override public void setRainTime(int rainTime) { this.rainTime = rainTime; }
        @Override public boolean isThundering() { return thundering; }
        @Override public void setThundering(boolean thundering) { this.thundering = thundering; }
        @Override public int getThunderTime() { return thunderTime; }
        @Override public void setThunderTime(int thunderTime) { this.thunderTime = thunderTime; }
        @Override public long getCurrentTick() { return currentTick; }
        @Override public void setCurrentTick(long currentTick) { this.currentTick = currentTick; }
        @Override public long getTime() { return time; }
        @Override public void setTime(long value) { this.time = value; }
        @Override public long getSeed() { return seed; }
        @Override public void setSeed(long value) { this.seed = value; }
        @Override public Vector3 getSpawn() { return spawn; }
        @Override public void setSpawn(Vector3 pos) { this.spawn = pos; }
        @Override public Map<Long, ? extends FullChunk> getLoadedChunks() { return chunks; }
        @Override public void doGarbageCollection() {}
        @Override public Level getLevel() { return level; }
        @Override public void close() {}
        @Override public void saveLevelData() {}
        @Override public void updateLevelName(String name) { this.name = name; }
        @Override public GameRules getGamerules() { return gameRules; }
        @Override public void setGameRules(GameRules rules) { this.gameRules = rules; }
    }

    private static final class Overlay extends Level {
        final PlayerRangeMap players = new PlayerRangeMap();
        final Chunk stored;
        final Block[] blocks = new Block[8192];
        long playerReads, blockReads, idReads, chunkReads, missingChunkReads;

        private Overlay(Server server) {
            super(server, "full-ai-probe", "full-ai-probe", ProbeLevelProvider.class);
            this.gameRules = GameRules.getDefault();
            this.stored = Chunk.getEmptyChunk(0, 0, getProvider());
            getProvider().setChunk(0, 0, this.stored);
            for (int layer = 0; layer < 2; layer++) {
                for (int y = 60; y < 76; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            boolean solid = layer == 0 && y == 63;
                            Block b = solid ? new BlockStone() : new BlockAir();
                            b.x = x; b.y = y; b.z = z; b.level = this; b.layer = layer;
                            this.blocks[index(x, y, z, layer)] = b;
                            if (solid) this.stored.setBlockId(x, y, z, Block.STONE);
                        }
                    }
                }
            }
        }

        static int index(int x, int y, int z, int layer) {
            if (x < 0 || x >= 16 || z < 0 || z >= 16 || y < 60 || y >= 76 || layer < 0 || layer > 1)
                throw new AssertionError("world boundary");
            return layer * 4096 + ((y - 60) * 16 + z) * 16 + x;
        }

        @Override public Map<Long, Player> getPlayers() { playerReads++; return players; }
        @Override public Block getBlock(FullChunk hint, int x, int y, int z, int layer, boolean load) {
            blockReads++;
            if (hint != null && hint != stored) throw new AssertionError("block hint");
            Block b = blocks[index(x, y, z, layer)];
            if (b.getId() != stored.getBlockId(x, y, z, layer)) throw new AssertionError("storage mismatch");
            return b;
        }
        @Override public int getBlockIdAt(FullChunk hint, int x, int y, int z, int layer) {
            idReads++;
            if (hint != null && hint != stored) throw new AssertionError("id hint");
            index(x, y, z, layer);
            return stored.getBlockId(x, y, z, layer);
        }
        @Override public BaseFullChunk getChunkIfLoaded(int x, int z) {
            chunkReads++;
            if (x != 0 || z != 0) { missingChunkReads++; return null; }
            return stored;
        }
        @Override public BaseFullChunk getChunk(int x, int z, boolean create) {
            if (x != 0 || z != 0) throw new AssertionError("unexpected loading request");
            return getChunkIfLoaded(x, z);
        }
        @Override public DimensionData getDimensionData() { return DimensionData.LEGACY_DIMENSION; }
        @Override public int getMinBlockY() { return 0; }
        @Override public int getMaxBlockY() { return 255; }
    }

    private static final class Fixture {
        final String name;
        final boolean acquire;
        final int candidates;
        final Overlay world;
        final EntityCow mob, mate;
        final SimpleAxisAlignedBB inputBox;
        final double radius, height, friction, expectedX, expectedZ, expectedYaw;
        long calls, selected, correctSteps, expectedMissingReads, expectedChunkReads;

        Fixture(Server server, boolean acquire, int candidates) throws Exception {
            this.acquire = acquire;
            this.candidates = candidates;
            name = (acquire ? "full-tick-acquire-cold-" : "full-tick-retained-") + candidates;
            world = new Overlay(server);
            Player observer = OBJENESIS.newInstance(Player.class);
            observer.x = 8; observer.y = 64; observer.z = 8;
            world.players.put(1000L, observer);
            WalkingProbeLevelBridge.beginTick(world.players);
            check(world.players.tickSnapshot().length == 1, "active-range player snapshot");
            mob = cow(X, Z, true);
            mate = cow(9.5, 7.5, true);
            for (int i = 1; i < candidates; i++) cow(9.5, 7.5, false);
            check(world.stored.getEntities().size() == candidates + 1, "candidate population");
            mob.setLookupForTarget(true);
            radius = mob.getWidth() / 2d;
            height = mob.getHeight();
            inputBox = (SimpleAxisAlignedBB) mob.boundingBox;
            friction = (1 - mob.getDrag()) * new BlockStone().getFrictionFactor();
            expectedX = X + 0.15 * (4d / 6d) * friction;
            expectedZ = Z + 0.15 * (2d / 6d) * friction;
            double lookX = expectedX - mate.x, lookZ = expectedZ - mate.z;
            expectedYaw = Math.asin(lookX / Math.sqrt(lookX * lookX + lookZ * lookZ)) / Math.PI * 180d;
            check(mob.getClass() == EntityCow.class, "exact native entity");
            check(mob.getClass().getMethod("onUpdate", int.class).getDeclaringClass() == EntityWalkingAnimal.class,
                    "native full onUpdate");
            check(mob.getClass().getMethod("entityBaseTick", int.class).getDeclaringClass() == BaseEntity.class,
                    "native base tick chain");
            check(world.getClass().getMethod("getNearbyEntities", cn.nukkit.math.AxisAlignedBB.class,
                    Entity.class, boolean.class, boolean.class).getDeclaringClass() == Level.class,
                    "native target spatial query");
            world.updateEntities.put(mob.getId(), mob);
            reset();
        }

        EntityCow cow(double x, double z, boolean love) {
            CompoundTag nbt = Entity.getDefaultNBT(new Vector3(x, Y, z));
            nbt.putShort("Air", 400);
            nbt.putShort("Age", 1);
            nbt.putShort("InLoveTicks", love ? 100 : 0);
            nbt.putString("variant", "temperate");
            EntityCow cow = new EntityCow(world.stored, nbt);
            cow.justCreated = false;
            cow.setAirTicks(400);
            ((BaseEntity) cow).setInLoveTicksForTesting((short) (love ? 100 : 0));
            return cow;
        }

        void reset() {
            mob.x = mob.lastX = X; mob.y = mob.lastY = Y; mob.z = mob.lastZ = Z;
            mob.yaw = mob.lastYaw = -90; mob.headYaw = mob.lastHeadYaw = -90;
            mob.pitch = mob.lastPitch = 0;
            mob.motionX = mob.lastMotionX = 0.4;
            mob.motionY = mob.lastMotionY = -mob.getGravity();
            mob.motionZ = mob.lastMotionZ = 0.2;
            mob.age = 1; mob.ticksLived = 1; mob.lastUpdate = 1;
            mob.onGround = true;
            mob.isCollided = mob.isCollidedHorizontally = mob.isCollidedVertically = false;
            mob.positionChanged = false; mob.moveTime = 37; mob.stayTime = 0;
            mob.moveMultiplier = 1; mob.highestPosition = Y; mob.fallDistance = 0;
            mob.blocksAround = null; mob.collisionBlocks = null;
            mob.followTarget = acquire ? null : mate;
            mob.target = acquire ? null : mate;
            ((BaseEntity) mob).setInLoveTicksForTesting((short) 100);
            inputBox.setBounds(X - radius, Y, Z - radius, X + radius, Y + height, Z + radius);
            WalkingProbeLevelBridge.invalidateNearbyEntitiesCache(world, mob.getId());
        }

        void verify() {
            check(calls == selected && calls == correctSteps, "every episode selected target and preserved tick state");
            check(mob.followTarget == mate && mob.target == mate, "selected actual mate");
            check(((BaseEntity) mob).getInLoveTicksForTesting() == 99 && mob.age == 2 && mob.ticksLived == 2 && mob.lastUpdate == 2,
                    "full native base tick advanced");
            check(world.updateEntities.get(mob.getId()) == mob, "native update scheduling remains registered");
            check(world.missingChunkReads == calls * expectedMissingReads
                    && world.chunkReads == calls * expectedChunkReads, "native query counts stable");
            check(acquire ? expectedMissingReads > 0 : expectedMissingReads == 0, "cold spatial traversal witness");
            if (acquire) {
                Entity[] actual = WalkingProbeLevelBridge.getCachedNearbyEntities(world, mob.getId());
                check(actual != null && actual.length == candidates, "native nearby result size");
            }
        }

        void close() {
            WalkingProbeLevelBridge.endTick(world.players);
        }
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static long run(Fixture f, int iterations, boolean counterOnly, ThreadMXBean mx) {
        long bytes = 0;
        for (int i = 0; i < iterations; i++) {
            f.reset();
            long start = mx.getCurrentThreadAllocatedBytes();
            boolean updated = counterOnly ? f.mob.isAlive() : f.mob.onUpdate(2);
            bytes += mx.getCurrentThreadAllocatedBytes() - start;
            resultSink = updated;
            if (!counterOnly) {
                f.calls++;
                if (f.mob.followTarget == f.mate && f.mob.target == f.mate) f.selected++;
                if (updated && f.mob.x == f.expectedX && f.mob.y == Y && f.mob.z == f.expectedZ
                        && f.mob.age == 2 && f.mob.ticksLived == 2 && f.mob.lastUpdate == 2
                        && ((BaseEntity) f.mob).getInLoveTicksForTesting() == 99 && f.mob.health == 10 && !f.mob.closed
                        && f.mob.onGround && f.mob.isCollidedVertically && !f.mob.isCollidedHorizontally
                        && f.mob.boundingBox == f.inputBox && f.mob.motionY == 0
                        && f.mob.yaw == f.expectedYaw && f.mob.headYaw == f.expectedYaw
                        && f.mob.pitch == 0 && f.mob.lastYaw != f.mob.yaw
                        && f.mob.moveTime == (f.acquire ? 0 : 36)) f.correctSteps++;
            }
            stateSink = f.mob.x + f.mob.z + f.mob.yaw + f.mob.headYaw;
        }
        return bytes;
    }

    public static void main(String[] args) throws Exception {
        String label = args.length > 0 ? args[0] : "baseline";
        int warmup = args.length > 1 ? Integer.parseInt(args[1]) : 50000;
        int iterations = args.length > 2 ? Integer.parseInt(args[2]) : 20000;
        int rounds = args.length > 3 ? Integer.parseInt(args[3]) : 7;
        double retainedBudget = args.length > 4 ? Double.parseDouble(args[4]) : Double.POSITIVE_INFINITY;
        check(warmup > 0 && iterations > 0 && rounds > 0 && rounds % 2 == 1, "counts");
        check(retainedBudget >= 0, "retained allocation budget");
        ThreadMXBean mx = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        check(mx.isThreadAllocatedMemorySupported(), "allocation accounting");
        mx.setThreadAllocatedMemoryEnabled(true);
        Server server = ServerTestBridge.createProbeServer();
        Server previousServer = ServerTestBridge.setInstance(server);
        Fixture[] fixtures = new Fixture[0];
        try {
            fixtures = new Fixture[]{
                    new Fixture(server, false, 1),
                    new Fixture(server, true, 1),
                    new Fixture(server, true, 32),
                    new Fixture(server, true, 128)
            };
            System.out.printf(Locale.ROOT, "runtime,%s,%s,%s%n", System.getProperty("java.version"),
                    System.getProperty("os.arch"), EntityWalking.class.getProtectionDomain().getCodeSource().getLocation());
            System.out.printf(Locale.ROOT, "animal-class,%s%n",
                    EntityWalkingAnimal.class.getProtectionDomain().getCodeSource().getLocation());
            for (Fixture f : fixtures) {
                // Independent scheduleUpdate witness, only during initial smoke.
                // Measured episodes keep the usual already-registered entity.
                f.world.updateEntities.remove(f.mob.getId());
                run(f, 1, false, mx);
                f.expectedMissingReads = f.world.missingChunkReads;
                f.expectedChunkReads = f.world.chunkReads;
                f.verify();
                System.out.printf(Locale.ROOT, "smoke,%s,x=%.17g,z=%.17g,age=%d,love=%d,chunkReads=%d,missingReads=%d%n",
                        f.name, f.mob.x, f.mob.z, f.mob.age, ((BaseEntity) f.mob).getInLoveTicksForTesting(), f.expectedChunkReads, f.expectedMissingReads);
                for (boolean counterOnly : new boolean[]{true, false}) {
                    run(f, warmup, counterOnly, mx); run(f, warmup, counterOnly, mx);
                    double[] bytes = new double[rounds];
                    for (int round = 0; round < rounds; round++) {
                        bytes[round] = run(f, iterations, counterOnly, mx) / (double) iterations;
                        if (!counterOnly) f.verify();
                        System.out.printf(Locale.ROOT, "%s,%s%s,%d,%.6f%n", label, f.name,
                                counterOnly ? "-counter-only" : "", round, bytes[round]);
                    }
                    double[] sorted = bytes.clone(); Arrays.sort(sorted);
                    System.out.printf(Locale.ROOT, "summary,%s%s,median=%.6f,calls=%d,selected=%d,valid=%d%n",
                            f.name, counterOnly ? "-counter-only" : "", sorted[rounds / 2], f.calls, f.selected, f.correctSteps);
                    if (!counterOnly && !f.acquire) {
                        check(sorted[rounds / 2] <= retainedBudget,
                                "retained native allocation " + sorted[rounds / 2] + " exceeds " + retainedBudget);
                    }
                }
            }
        } finally {
            for (Fixture f : fixtures) f.close();
            ServerTestBridge.setInstance(previousServer);
        }
    }
}
