package cn.nukkit.entity.route;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.mob.EntityShulker;
import cn.nukkit.entity.mob.EntityZombie;
import cn.nukkit.entity.passive.EntityAllay;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.anvil.Anvil;
import cn.nukkit.level.format.anvil.Chunk;
import cn.nukkit.level.generator.Flat;
import cn.nukkit.level.generator.Generator;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.Vector3;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Timeout(60)
class DefaultNavigationTest {
    private Level level;
    private Chunk chunk;
    private EntityZombie zombie;
    private final Vector3 start = new Vector3(3.5, 64, 8.5);
    private final Vector3 end = new Vector3(12.5, 64, 8.5);

    @BeforeAll
    static void init() {
        MockServer.init();
        when(MockServer.get().getLanguage()).thenReturn(new BaseLang("eng"));
        when(MockServer.get().getMobAiEnabled()).thenReturn(true);
        Generator.addGenerator(Flat.class, "flat", Generator.TYPE_FLAT);
    }

    @BeforeEach
    void setup(@TempDir Path dir) throws IOException {
        String path = dir.toAbsolutePath() + "/";
        Anvil.generate(path, "routes", 0, Flat.class);
        level = new Level(MockServer.get(), "routes", path, Anvil.class);
        level.isBeingConverted = true;
        level.initLevel();
        level.getPlayers().put(1L, mock(Player.class));
        chunk = Chunk.getEmptyChunk(0, 0);
        chunk.setGenerated();
        level.getProvider().setChunk(0, 0, chunk);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                chunk.setBlock(x, 63, z, Block.STONE);
            }
        }
        zombie = new EntityZombie(chunk, Entity.getDefaultNBT(start));
    }

    @AfterEach
    void close() {
        level.getProvider().close();
    }

    @Test
    void cheaperStepSupersedesQueuedEntry() {
        GridSearch search = new GridSearch(cell -> 0);
        BlockVector3 a = start.asBlockVector3(), b = end.asBlockVector3();
        search.offer(a, null, 30);
        search.offer(b, null, 20);
        search.offer(a, null, 10);
        assertEquals(10, search.poll().cost());
        assertEquals(b, search.poll().cell());
        assertNull(search.poll());
    }

    @Test
    void noCuttingThroughCornersOrUnloadedTerrain() {
        chunk.setBlock(4, 65, 8, Block.STONE);
        chunk.setBlock(3, 65, 9, Block.STONE);
        var route = new WalkerRouteFinder(zombie, start, start.add(1, 0, 1));
        route.search();
        assertTrue(route.isReachable());
        assertNotEquals(route.getDestination(), route.next());
        route.setDestination(new Vector3(-0.1, 64, 8.5));
        route.search();
        assertFalse(route.isReachable());
        assertFalse(route.hasCurrentNode());
        assertNull(level.getChunkIfLoaded(-1, 0));
        route.setDestination(end);
        route.research();
        assertTrue(route.isReachable());
        assertEquals(start, route.getCurrentNode().getVector3());
    }

    @Test
    void stepsNeedHeadroomAndDropIsBounded() {
        var goal = start.add(1, 1, 0);
        var route = new WalkerRouteFinder(zombie, start, goal);
        chunk.setBlock(4, 64, 8, Block.STONE);
        route.search();
        assertEquals(goal, route.next());
        chunk.setBlock(3, 66, 8, Block.STONE);
        route.search();
        assertNotEquals(goal, route.next());
        chunk.setBlock(4, 64, 8, Block.AIR);
        chunk.setBlock(4, 63, 8, Block.AIR);
        chunk.setBlock(4, 59, 8, Block.STONE);
        route.setDestination(start.add(1, -4, 0));
        route.search();
        assertFalse(route.isReachable());
    }

    @Test
    void reservationCoversQueueAndCancellationIsIdempotent() {
        var route = zombie.getRoute();
        var first = new RouteFinderSearchTask(route);
        var duplicate = new RouteFinderSearchTask(route);
        assertTrue(first.reserve());
        assertTrue(route.isSearching());
        assertFalse(duplicate.reserve());
        route.interrupt();
        route.interrupt();
        first.run();
        assertFalse(route.isSearching());
        assertTrue(route.isInterrupted());
        assertTrue(duplicate.reserve());
        duplicate.release();
        assertFalse(route.isSearching());
    }

    @Test
    void tickAcceptsOnlyCurrentResultsAndReusesProgressingPath() throws InterruptedException {
        var route = (WalkerRouteFinder) zombie.getRoute();
        route.waypoint(end);
        zombie.age += 10;
        route.waypoint(end);
        awaitSearch(route);
        assertFalse(route.hasCurrentNode());
        Vector3 newGoal = start.add(0, 0, 6);
        assertEquals(newGoal, route.waypoint(newGoal));
        assertFalse(route.hasCurrentNode());
        zombie.age += 10;
        route.waypoint(newGoal);
        awaitSearch(route);
        route.waypoint(newGoal);
        var current = route.getCurrentNode();
        assertNotNull(current);
        for (int i = 0; i < 4; i++) {
            zombie.age += 10;
            zombie.z += 0.5;
            route.waypoint(newGoal);
            assertTrue(route.isFinished());
            assertSame(current, route.getCurrentNode());
        }
        zombie.isCollidedHorizontally = true;
        zombie.age += 10;
        route.waypoint(newGoal);
        awaitSearch(route);
        assertFalse(route.isFinished());
        route.waypoint(newGoal);
        assertNotSame(current, route.getCurrentNode());
    }

    @Test
    void terrainEditsInvalidateBothPendingAndFailedSearches() throws InterruptedException {
        var route = (WalkerRouteFinder) zombie.getRoute();
        route.waypoint(end);
        zombie.age += 10;
        route.waypoint(end);
        awaitSearch(route);
        for (int z = 0; z < 16; z++) {
            chunk.setBlock(7, 65, z, Block.STONE);
        }
        route.waypoint(end);
        assertFalse(route.hasCurrentNode());
        zombie.age += 10;
        route.waypoint(end);
        awaitSearch(route);
        assertNull(route.waypoint(end));
        assertFalse(route.isReachable());
        zombie.age += 10;
        assertNull(route.waypoint(end));
        assertTrue(route.isFinished());
        chunk.setBlock(7, 65, 8, Block.AIR);
        zombie.age += 10;
        route.waypoint(end);
        awaitSearch(route);
        assertEquals(end, route.waypoint(end));
        assertTrue(route.isReachable());
    }

    @Test
    void queueOverflowReleasesReservationAndAllowsRetry() throws InterruptedException {
        var started = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var blocker = new SimpleRouteFinder(zombie) {
            @Override
            public void search() {
                started.countDown();
                try {
                    resume.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        RouteFinderThreadPool.executeRouteFinderThread(new RouteFinderSearchTask(blocker));
        var route = new WalkerRouteFinder(zombie, start, end);
        var queued = new SimpleRouteFinder[256];
        try {
            started.await();
            for (int i = 0; i < queued.length; i++) {
                queued[i] = new SimpleRouteFinder(zombie);
                RouteFinderThreadPool.executeRouteFinderThread(new RouteFinderSearchTask(queued[i]));
                queued[i].interrupt();
            }
            RouteFinderThreadPool.executeRouteFinderThread(new RouteFinderSearchTask(route));
            assertFalse(route.isSearching());
            assertFalse(route.isFinished());
            assertTrue(route.isReachable());
        } finally {
            resume.countDown();
        }
        awaitSearch(queued[queued.length - 1]);
        RouteFinderThreadPool.executeRouteFinderThread(new RouteFinderSearchTask(route));
        awaitSearch(route);
        assertTrue(route.isFinished());
        assertEquals(end, route.next());
    }

    @Test
    void cachedFlightDoesNotExposeAnotherFlyersMutableCoordinates() {
        var flyer = new EntityAllay(chunk, Entity.getDefaultNBT(start));
        var goal = new FlightNavigation.Point(end.asBlockVector3());
        var first = level.getFlightNavigation().findRoute(flyer, goal).flight();
        assertNotNull(first);
        first.target().x = 0;
        first.waypoint(flyer).x = 0;
        var second = level.getFlightNavigation().findRoute(flyer, goal).flight();
        assertNotNull(second);
        assertEquals(end.floor(), second.target());
        assertEquals(start.x, second.waypoint(flyer).x);
    }

    @Test
    void wallMountedShulkerKeepsItsHeightAndCombatTarget() throws InterruptedException {
        Vector3 perch = start.add(0, 8, 0);
        chunk.setBlock(2, 72, 8, Block.PURPUR_BLOCK);
        var shulker = new EntityShulker(chunk, Entity.getDefaultNBT(perch));
        var goal = new EntityAllay(chunk, Entity.getDefaultNBT(end));
        shulker.setTarget(goal);
        shulker.setLookupForTarget(false);
        for (int i = 0; i < 40; i++) {
            shulker.age++;
            assertSame(goal, shulker.updateMove(1));
            awaitSearch(shulker.getRoute());
        }
        assertEquals(perch.y, shulker.y);
    }

    @Test
    void walkerFollowsRouteAroundWallAndKeepsCombatTarget() throws InterruptedException {
        wall();
        EntityAllay goal = new EntityAllay(chunk, Entity.getDefaultNBT(end));
        zombie.setTarget(goal);
        zombie.setLookupForTarget(false);
        zombie.onGround = true;
        for (int i = 0; i < 320 && zombie.distanceSquared(end) > 1; i++) {
            zombie.age++;
            assertSame(goal, zombie.updateMove(1));
            awaitSearch(zombie.getRoute());
        }
        assertTrue(zombie.distanceSquared(end) <= 1, zombie::toString);
    }

    @Test
    void defaultFlyerDetoursInOneBlockTunnel() {
        wall();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                chunk.setBlock(x, 65, z, Block.STONE);
            }
        }
        var flyer = new EntityAllay(chunk, Entity.getDefaultNBT(start.add(0, 0.2, 0)));
        var goal = new EntityAllay(chunk, Entity.getDefaultNBT(end.add(0, 0.2, 0)));
        flyer.setTarget(goal);
        for (int i = 0; i < 200 && flyer.distanceSquared(goal) > 1; i++) {
            level.getFlightNavigation().reset();
            flyer.age++;
            assertSame(goal, flyer.updateMove(1));
        }
        assertTrue(flyer.distanceSquared(goal) <= 1, flyer::toString);
    }

    private void wall() {
        for (int z = 6; z <= 10; z++) {
            chunk.setBlock(7, 64, z, Block.STONE);
            chunk.setBlock(7, 65, z, Block.STONE);
        }
    }

    private void awaitSearch(RouteFinder route) throws InterruptedException {
        while (route.isSearching()) {
            Thread.sleep(1);
        }
    }
}
