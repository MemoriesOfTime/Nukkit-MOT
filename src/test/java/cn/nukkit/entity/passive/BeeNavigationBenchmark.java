package cn.nukkit.entity.passive;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityBeehive;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.passive.bee.BeeNavigation;
import cn.nukkit.entity.route.FlightPath;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.anvil.Anvil;
import cn.nukkit.level.format.anvil.Chunk;
import cn.nukkit.level.generator.Flat;
import cn.nukkit.level.generator.Generator;
import cn.nukkit.math.Vector3;
import com.sun.management.ThreadMXBean;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 单线程导航与同步起飞压测。参数为临时世界目录、蜂数、采样次数。
 * <p>
 * Single-thread planning and synchronized movement bursts. Use the subclass mock maker to avoid instrumenting Level.
 * Arguments are a scratch world path, swarm size and sample count.
 */
public final class BeeNavigationBenchmark {
    private enum Scene { FLOWERS, HOME, HIVES, WAYPOINT, DETOUR, BLOCKED }

    private final ThreadMXBean allocations = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
    private final Level world;
    private final Chunk chunk;
    private final EntityBee[] swarm;
    private final FlightPath[] flights;
    private int maxTakeoffTicks;
    private final Vector3 home = new Vector3(3, 64, 8);

    public static void main(String[] args) throws IOException {
        String path = Path.of(args[0]).toAbsolutePath() + "/";
        int count = Integer.parseInt(args[1]);
        int rounds = Integer.parseInt(args[2]);
        if (count <= 0 || rounds < 3) {
            throw new IllegalArgumentException("Expected a positive swarm size and at least 3 samples");
        }
        MockServer.init();
        when(MockServer.get().getLanguage()).thenReturn(new BaseLang("eng"));
        Generator.addGenerator(Flat.class, "flat", Generator.TYPE_FLAT);
        Anvil.generate(path, "bee-probe", 0, Flat.class);
        when(MockServer.get().getMobAiEnabled()).thenReturn(true);
        Level world = new Level(MockServer.get(), "bee-probe", path, Anvil.class);
        world.isBeingConverted = true;
        world.initLevel();
        try {
            BeeNavigationBenchmark benchmark = new BeeNavigationBenchmark(world, count);
            for (Scene scene : Scene.values()) {
                benchmark.measure(scene, rounds);
            }
            world.getPlayers().put(1L, mock(Player.class));
            benchmark.measureBursts(rounds);
        } finally {
            world.getProvider().close();
        }
    }

    private BeeNavigationBenchmark(Level world, int size) {
        this.world = world;
        chunk = Chunk.getEmptyChunk(0, 0);
        chunk.setGenerated();
        world.getProvider().setChunk(0, 0, chunk);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                chunk.setBlock(x, 63, z, Block.STONE);
                chunk.setBlock(x, 65, z, Block.STONE);
            }
        }
        for (int z = 5; z <= 10; z++) {
            chunk.setBlock(5, 64, z, Block.DANDELION);
            chunk.setBlock(3, 64, z, Block.BEEHIVE);
            var nbt = BlockEntity.getDefaultCompound(new Vector3(3, 64, z), BlockEntity.BEEHIVE);
            new BlockEntityBeehive(chunk, nbt);
        }
        swarm = new EntityBee[size];
        flights = new FlightPath[size];
        for (int i = 0; i < size; i++) {
            Vector3 pos = new Vector3(9.5 + i % 3, 64.25, 5.5 + i / 3 % 6);
            swarm[i] = new EntityBee(chunk, Entity.getDefaultNBT(pos));
        }
    }

    private void measure(Scene scene, int rounds) {
        if (scene == Scene.DETOUR || scene == Scene.BLOCKED) {
            int edge = scene == Scene.DETOUR ? 3 : 0;
            for (int z = edge; z < 16 - edge; z++) {
                chunk.setBlock(7, 64, z, Block.STONE);
            }
        }
        long[] nanos = new long[rounds];
        long[] bytes = new long[rounds];
        long[] cpu = new long[rounds];
        for (int i = -5; i < rounds; i++) {
            world.getFlightNavigation().reset();
            if (scene == Scene.WAYPOINT) {
                batch(Scene.FLOWERS);
            }
            long beforeCpu = allocations.getCurrentThreadCpuTime();
            long beforeBytes = allocations.getCurrentThreadAllocatedBytes();
            long before = System.nanoTime();
            batch(scene);
            long elapsed = System.nanoTime() - before;
            if (i >= 0) {
                cpu[i] = allocations.getCurrentThreadCpuTime() - beforeCpu;
                nanos[i] = elapsed;
                bytes[i] = allocations.getCurrentThreadAllocatedBytes() - beforeBytes;
            }
        }
        Arrays.sort(nanos);
        Arrays.sort(bytes);
        Arrays.sort(cpu);
        System.out.printf(Locale.ROOT, "%s n=%d rounds=%d median_ms=%.3f p95_ms=%.3f cpu_ms=%.3f bytes/bee=%d%n",
                scene, swarm.length, rounds, nanos[rounds / 2] / 1e6,
                nanos[(int) Math.ceil(rounds * 0.95) - 1] / 1e6, cpu[rounds / 2] / 1e6, bytes[rounds / 2] / swarm.length);
    }

    private void batch(Scene scene) {
        for (int i = 0; i < swarm.length; i++) {
            EntityBee bee = swarm[i];
            FlightPath flight = switch (scene) {
                case HOME -> world.getFlightNavigation().findRoute(bee, new BeeNavigation(home.asBlockVector3())).flight();
                case HIVES -> world.getFlightNavigation().findRoute(bee, BeeNavigation.HIVES).flight();
                case WAYPOINT -> flights[i];
                default -> world.getFlightNavigation().findRoute(bee, BeeNavigation.FLOWERS).flight();
            };
            if (flight != null && flight.target().getFloorX() != (scene == Scene.HOME || scene == Scene.HIVES ? 3 : 5)) {
                throw new AssertionError("Unexpected destination");
            }
            if (scene == Scene.WAYPOINT && flight.waypoint(bee) == null) {
                throw new AssertionError("Missing waypoint");
            }
            if ((flight == null) != (scene == Scene.BLOCKED)) {
                throw new AssertionError(scene + " failed for " + bee);
            }
            flights[i] = flight;
        }
    }

    private void measureBursts(int rounds) {
        for (int z = 0; z < 16; z++) {
            chunk.setBlock(7, 64, z, z < 3 || z >= 13 ? Block.AIR : Block.STONE);
        }
        Vector3[] starts = new Vector3[swarm.length];
        for (int i = 0; i < swarm.length; i++) {
            starts[i] = new Vector3(8.5 + i % 4, 64.25, 0.5 + i / 4 % 16);
        }
        long[] forage = new long[rounds];
        long[] homeward = new long[rounds];
        long[] forageCpu = new long[rounds];
        long[] homewardCpu = new long[rounds];
        for (int i = -5; i < rounds; i++) {
            Burst out = burst(starts, false);
            Burst back = burst(starts, true);
            if (i >= 0) {
                forage[i] = out.wall();
                homeward[i] = back.wall();
                forageCpu[i] = out.cpu();
                homewardCpu[i] = back.cpu();
            }
        }
        Arrays.sort(forage);
        Arrays.sort(homeward);
        Arrays.sort(forageCpu);
        Arrays.sort(homewardCpu);
        System.out.printf(Locale.ROOT, "BURST n=%d median_peak_ms forage=%.3f return=%.3f "
                        + "forage_cpu=%.3f return_cpu=%.3f max_ticks=%d%n",
                swarm.length, forage[rounds / 2] / 1e6, homeward[rounds / 2] / 1e6,
                forageCpu[rounds / 2] / 1e6, homewardCpu[rounds / 2] / 1e6, maxTakeoffTicks);
    }

    private record Burst(long wall, long cpu) {}

    private Burst burst(Vector3[] starts, boolean returning) {
        for (int i = 0; i < swarm.length; i++) {
            swarm[i].setPosition(starts[i]);
            swarm[i].setHasNectar(returning);
        }
        long peak = 0, peakCpu = 0;
        for (int tick = 1; tick <= 10; tick++) {
            long before = System.nanoTime();
            long cpu = allocations.getCurrentThreadCpuTime();
            world.getFlightNavigation().reset();
            for (EntityBee bee : swarm) {
                // 单测移动阶段时也推进附近目标搜索的轮次。
                // Advance the staggered target checks even though only movement is timed.
                bee.ticksLived++;
                Vector3 goal = bee.updateMove(1);
                if (goal == null || goal.y != 64.25) {
                    throw new AssertionError("No route through the tunnel");
                }
            }
            peakCpu = Math.max(peakCpu, allocations.getCurrentThreadCpuTime() - cpu);
            peak = Math.max(peak, System.nanoTime() - before);
            int moving = 0;
            for (int i = 0; i < swarm.length; i++) {
                if (swarm[i].distanceSquared(starts[i]) > 0) {
                    moving++;
                }
            }
            if (moving == swarm.length) {
                maxTakeoffTicks = Math.max(maxTakeoffTicks, tick);
                return new Burst(peak, peakCpu);
            }
        }
        throw new AssertionError("Swarm did not take off");
    }
}
