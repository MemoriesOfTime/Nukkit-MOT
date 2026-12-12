package cn.nukkit.block;

import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.Vector3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class NetherPortalThreadOwnershipTest {

    @BeforeAll
    static void initBlocks() {
        MockServer.init();
    }

    @ParameterizedTest
    @CsvSource({"0,0", "-17,-33", "128,129"})
    void workerNeverReadsOrMountsColdChunks(int x, int z) throws Exception {
        Level level = world(false);
        AtomicReference<Position> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                result.set(BlockNetherPortal.findNearestPortal(new Position(x, 64, z, level)));
            } catch (Throwable thrown) {
                failure.set(thrown);
            }
        });
        worker.start();
        worker.join(5000);
        assertFalse(worker.isAlive());
        assertNull(failure.get());
        assertNull(result.get());
        verify(level, times(361)).getChunkIfLoaded(anyInt(), anyInt());
        assertNoDiskOrMutation(level);
    }

    @Test
    void workerFindsFarLoadedPortalWithoutWorldAccess() {
        Level level = world(false);
        BaseFullChunk chunk = frame(3, 1, 5);
        when(level.getChunkIfLoaded(-7, -2)).thenReturn(chunk);
        Position found = BlockNetherPortal.findNearestPortal(new Position(-1, 1, -17, level));
        assertNotNull(found);
        assertEquals((-7 << 4) + 3, found.getFloorX());
        assertEquals((-2 << 4) + 5, found.getFloorZ());
        assertEquals(1, found.getFloorY());
        assertNoDiskOrMutation(level);
    }

    @Test
    void searchIgnoresPortalBeyond128BlockWindowAndPicksClosestInSameChunk() {
        Level level = world(false);
        when(level.getMaxBlockY()).thenReturn(128);
        // Chunk +8 spans world X [128..143]; block at local X=5 is X=133 (> 128 from origin X=0).
        BaseFullChunk edgeChunk = mock(BaseFullChunk.class);
        when(edgeChunk.isGenerated()).thenReturn(true);
        when(edgeChunk.getBlockId(5, 64, 0)).thenReturn(BlockID.NETHER_PORTAL);
        when(level.getChunkIfLoaded(8, 0)).thenReturn(edgeChunk);
        assertNull(BlockNetherPortal.findNearestPortal(new Position(0, 64, 0, level)));

        // Two portals in the origin chunk at different Y; closer Y to origin (Y=70) must win.
        BaseFullChunk originChunk = mock(BaseFullChunk.class);
        when(originChunk.isGenerated()).thenReturn(true);
        when(originChunk.getBlockId(2, 20, 2)).thenReturn(BlockID.NETHER_PORTAL);
        when(originChunk.getBlockId(2, 68, 2)).thenReturn(BlockID.NETHER_PORTAL);
        when(level.getChunkIfLoaded(0, 0)).thenReturn(originChunk);

        Position found = BlockNetherPortal.findNearestPortal(new Position(2, 70, 2, level));
        assertNotNull(found);
        assertEquals(68, found.getFloorY());
        assertNoDiskOrMutation(level);
    }

    @Test
    void serverOnlyLoadsNearbyNineChunks() {
        Level level = world(true);
        assertNull(BlockNetherPortal.findNearestPortal(new Position(-1, 1, -17, level)));
        verify(level, times(9)).loadChunk(anyInt(), anyInt(), eq(false));
        verify(level, never()).getChunk(anyInt(), anyInt(), anyBoolean());
    }

    @Test
    void revalidationRejectsUnloadedAndBrokenFramesWithoutDiskRead() {
        Level level = world(true);
        Position portal = new Position(-13, 1, -27, level);
        assertFalse(BlockNetherPortal.isPortalLoaded(portal));
        BaseFullChunk chunk = frame(3, 1, 5);
        when(level.getChunkIfLoaded(-1, -2)).thenReturn(chunk);
        assertTrue(BlockNetherPortal.isPortalLoaded(portal));
        when(chunk.getBlockId(3, 1, 5)).thenReturn(BlockID.AIR);
        assertFalse(BlockNetherPortal.isPortalLoaded(portal));
        assertNoDiskOrMutation(level);
    }

    @Test
    void exitIsClearedOnlyDuringServerThreadConsumption() {
        Level level = world(true);
        Position portal = new Position(3, 1, 5, level);
        when(level.getBlockIdAt(3, 2, 5)).thenReturn(BlockID.STONE);
        Position safe = BlockNetherPortal.getSafePortal(portal);
        assertEquals(1, safe.getFloorY());
        verify(level).setBlockAt(3, 2, 5, BlockID.AIR);
        verify(level, times(1)).setBlockAt(anyInt(), anyInt(), anyInt(), eq(BlockID.AIR));
    }

    @Test
    void workerCannotClearExit() {
        Level level = world(false);
        assertThrows(IllegalStateException.class,
                () -> BlockNetherPortal.getSafePortal(new Position(3, 1, 5, level)));
        assertNoDiskOrMutation(level);
    }

    @Test
    void ungeneratedChunkNeverSuppliesPortalOrAllowsFrame() {
        Level level = world(false);
        BaseFullChunk chunk = frame(3, 1, 5);
        when(chunk.isGenerated()).thenReturn(false);
        when(level.getChunkIfLoaded(anyInt(), anyInt())).thenReturn(chunk);
        Position origin = new Position(3, 1, 5, level);
        assertNull(BlockNetherPortal.findNearestPortal(origin));
        assertFalse(BlockNetherPortal.isPortalLoaded(origin));
        assertFalse(BlockNetherPortal.isPortalDestinationReady(origin));
        assertNoDiskOrMutation(level);
    }

    @Test
    void generatedChunkReadinessRejectsUngeneratedReplacement() {
        Level level = world(true);
        BaseFullChunk chunk = frame(3, 1, 5);
        when(level.getChunkIfLoaded(anyInt(), anyInt())).thenReturn(chunk);
        Position origin = new Position(3, 1, 5, level);
        assertTrue(BlockNetherPortal.isPortalDestinationReady(origin));
        when(chunk.isGenerated()).thenReturn(false);
        assertFalse(BlockNetherPortal.isPortalDestinationReady(origin));
        assertFalse(BlockNetherPortal.isPortalLoaded(origin));
    }

    @Test
    void spawnPortalPreservesVoidBinarySignatureAndBuildsSameFrameAsPositionVariant() {
        // Assigning to Consumer<Position> guarantees the public void spawnPortal(Position) descriptor.
        Consumer<Position> legacyVoidApi = BlockNetherPortal::spawnPortal;
        Map<String, Integer> blocks = new HashMap<>();
        Level level = writableWorld(Level.DIMENSION_OVERWORLD, 0, 256, blocks);
        blocks.put("1,63,1", BlockID.STONE);

        legacyVoidApi.accept(new Position(0, 70, 0, level));

        assertEquals(BlockID.OBSIDIAN, blocks.get("1,64,1"));
        assertEquals(BlockID.NETHER_PORTAL, blocks.get("1,65,1"));
        assertEquals(BlockID.OBSIDIAN, blocks.get("1,68,1"));
    }

    @Test
    void netherFrameHeightStaysBelowBedrockRoofAtY127() {
        Map<String, Integer> blocks = new HashMap<>();
        Level nether = writableWorld(Level.DIMENSION_NETHER, 0, 128, blocks);
        // Solid footing at Y=122 would place floor at Y=123 and top obsidian cap at Y=127 (bedrock roof).
        blocks.put("1,122,1", BlockID.NETHERRACK);
        blocks.put("1,127,1", BlockID.BEDROCK);
        blocks.put("2,127,1", BlockID.BEDROCK);

        Position spawned = BlockNetherPortal.spawnPortalAndGetPosition(new Position(0, 122, 0, nether));

        assertNotNull(spawned);
        assertTrue(spawned.getFloorY() <= 122, "portal floor must not exceed Y=122 in the Nether");
        assertEquals(BlockID.BEDROCK, blocks.get("1,127,1"), "Nether bedrock roof at Y=127 must remain intact");
        assertEquals(BlockID.BEDROCK, blocks.get("2,127,1"), "Nether bedrock roof at Y=127 must remain intact");
    }

    @Test
    void spawnPortalSealsLavaAndFindsSolidFooting() {
        Map<String, Integer> blocks = new HashMap<>();
        Level nether = writableWorld(Level.DIMENSION_NETHER, 0, 128, blocks);
        // Solid ledge at Y=40, with lava surrounding the arrival box on the shell and inside.
        blocks.put("1,40,1", BlockID.NETHERRACK);
        blocks.put("-2,42,1", BlockID.STILL_LAVA);
        blocks.put("0,42,0", BlockID.STILL_LAVA);

        Position spawned = BlockNetherPortal.spawnPortalAndGetPosition(new Position(0, 70, 0, nether));

        assertEquals(41, spawned.getFloorY(), "frame should drop onto solid footing at Y=40 -> floor Y=41");
        assertEquals(BlockID.NETHERRACK, blocks.get("-2,42,1"), "outer shell lava must be sealed with netherrack");
        assertEquals(BlockID.AIR, blocks.get("0,42,0"), "interior lava must be cleared to air");
        assertEquals(BlockID.OBSIDIAN, blocks.get("-1,41,-1"), "arrival platform must be paved with obsidian");
    }

    @Test
    void calculatePortalMirrorSupportsNegativeCoordinatesMultiNetherAndCustomHeight() {
        MockServer.reset();
        Level overworld = mock(Level.class);
        Level customOverworld = mock(Level.class);
        Level defaultNether = mock(Level.class);
        Level customNether = mock(Level.class);

        when(overworld.getName()).thenReturn("world");
        when(overworld.getDimension()).thenReturn(Level.DIMENSION_OVERWORLD);
        when(overworld.getMinBlockY()).thenReturn(-64);
        when(overworld.getMaxBlockY()).thenReturn(320);

        when(customOverworld.getName()).thenReturn("foo");
        when(customOverworld.getDimension()).thenReturn(Level.DIMENSION_OVERWORLD);
        when(customOverworld.getMinBlockY()).thenReturn(0);
        when(customOverworld.getMaxBlockY()).thenReturn(64);

        when(defaultNether.getName()).thenReturn("nether");
        when(defaultNether.getDimension()).thenReturn(Level.DIMENSION_NETHER);
        when(defaultNether.getMinBlockY()).thenReturn(0);
        when(defaultNether.getMaxBlockY()).thenReturn(128);

        when(customNether.getName()).thenReturn("foo-nether");
        when(customNether.getDimension()).thenReturn(Level.DIMENSION_NETHER);
        when(customNether.getMinBlockY()).thenReturn(0);
        when(customNether.getMaxBlockY()).thenReturn(128);

        when(MockServer.get().getDefaultLevel()).thenReturn(overworld);
        when(MockServer.get().getNetherWorld("world")).thenReturn(defaultNether);
        when(MockServer.get().getNetherWorld("foo")).thenReturn(customNether);
        // Simulate default-nether resolution when called from a secondary nether world.
        when(MockServer.get().getNetherWorld("foo-nether")).thenReturn(defaultNether);

        when(customOverworld.calculatePortalMirror(any(Vector3.class), any())).thenCallRealMethod();
        when(customNether.calculatePortalMirror(any(Vector3.class), any())).thenCallRealMethod();

        Position toNether = customOverworld.calculatePortalMirror(new Vector3(-16, 80, -32), null);
        assertNotNull(toNether);
        assertSame(customNether, toNether.level);
        assertEquals(-2, toNether.getFloorX());
        assertEquals(80, toNether.getFloorY());
        assertEquals(-4, toNether.getFloorZ());

        Position backToCustom = customNether.calculatePortalMirror(new Vector3(-2, 80, -4), customOverworld);
        assertNotNull(backToCustom);
        assertSame(customOverworld, backToCustom.level, "multi-nether return must honor remembered overworld");
        assertEquals(-16, backToCustom.getFloorX());
        assertEquals(-32, backToCustom.getFloorZ());
        assertEquals(54, backToCustom.getFloorY(), "custom-height overworld (maxY=64) must clamp Y safely");
    }

    private Level world(boolean primary) {
        Server server = mock(Server.class);
        when(server.isPrimaryThread()).thenReturn(primary);
        Level level = mock(Level.class);
        when(level.getServer()).thenReturn(server);
        when(level.getMaxBlockY()).thenReturn(4);
        return level;
    }

    private Level writableWorld(int dimension, int minY, int maxY, Map<String, Integer> blocks) {
        Level level = mock(Level.class);
        when(level.getDimension()).thenReturn(dimension);
        when(level.getMinBlockY()).thenReturn(minY);
        when(level.getMaxBlockY()).thenReturn(maxY);
        when(level.getBlockIdAt(anyInt(), anyInt(), anyInt())).thenAnswer(inv -> {
            String key = inv.getArgument(0) + "," + inv.getArgument(1) + "," + inv.getArgument(2);
            return blocks.getOrDefault(key, BlockID.AIR);
        });
        doAnswer(inv -> {
            String key = inv.getArgument(0) + "," + inv.getArgument(1) + "," + inv.getArgument(2);
            blocks.put(key, inv.getArgument(3));
            return null;
        }).when(level).setBlockAt(anyInt(), anyInt(), anyInt(), anyInt());
        return level;
    }

    private BaseFullChunk frame(int localX, int y, int localZ) {
        BaseFullChunk chunk = mock(BaseFullChunk.class);
        when(chunk.isGenerated()).thenReturn(true);
        when(chunk.getBlockId(localX, y, localZ)).thenReturn(BlockID.NETHER_PORTAL);
        return chunk;
    }

    private void assertNoDiskOrMutation(Level level) {
        verify(level, never()).getChunk(anyInt(), anyInt(), anyBoolean());
        verify(level, never()).loadChunk(anyInt(), anyInt(), anyBoolean());
        verify(level, never()).getBlockIdAt(anyInt(), anyInt(), anyInt());
        verify(level, never()).setBlockAt(anyInt(), anyInt(), anyInt(), anyInt());
    }
}
