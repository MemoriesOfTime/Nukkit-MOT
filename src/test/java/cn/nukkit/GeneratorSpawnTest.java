package cn.nukkit;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockLiquid;
import cn.nukkit.event.level.LevelEvent;
import cn.nukkit.event.level.LevelInitEvent;
import cn.nukkit.event.level.LevelLoadEvent;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.anvil.Anvil;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.LevelDBProvider;
import cn.nukkit.level.format.modernanvil.ModernAnvil;
import cn.nukkit.level.generator.*;
import cn.nukkit.level.generator.task.PopulationTask;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.Vector3;
import cn.nukkit.plugin.PluginManager;
import cn.nukkit.scheduler.ServerScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GeneratorSpawnTest {
    private static final long DRY_SEED = 123456789L;
    private static final long WET_SEED = 5L;

    @TempDir
    Path directory;

    private Server server;
    private ServerScheduler scheduler;
    private HashMap<Integer, Level> levels;

    @BeforeEach
    void prepareServer() throws Exception {
        Server singleton = MockServer.get();
        server = mock(Server.class);
        levels = new HashMap<>();
        Generator.addGenerator(Normal.class, "normal", Generator.TYPE_INFINITE);
        Generator.addGenerator(OldNormal.class, "oldnormal", Generator.TYPE_INFINITE);
        Generator.addGenerator(Flat.class, "flat", Generator.TYPE_FLAT);
        Generator.addGenerator(Nether.class, "nether", Generator.TYPE_NETHER);
        when(server.getAutoSave()).thenReturn(false);
        when(server.getLanguage()).thenReturn(new BaseLang("eng"));
        var logger = singleton.getLogger();
        var config = singleton.getServerConfig();
        when(server.getLogger()).thenReturn(logger);
        when(server.getServerConfig()).thenReturn(config);
        when(server.getLevels()).thenReturn(levels);
        when(server.getPropertyString("generator-settings", "")).thenReturn("");
        when(server.isPrimaryThread()).thenReturn(true);
        scheduler = mock(ServerScheduler.class);
        when(server.getScheduler()).thenReturn(scheduler);
        PluginManager plugins = mock(PluginManager.class);
        when(server.getPluginManager()).thenReturn(plugins);
    }

    @AfterEach
    void closeWorlds() {
        for (Level level : server.getLevels().values()) {
            level.close();
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {DRY_SEED, WET_SEED, 1L})
    void bootstrappingWorldHasADrySpawnBeforeWorldEvents(long seed) throws Exception {
        PluginManager plugins = server.getPluginManager();
        List<Class<?>> events = new ArrayList<>();
        doAnswer(invocation -> {
            LevelEvent event = invocation.getArgument(0);
            if (event instanceof LevelInitEvent || event instanceof LevelLoadEvent) {
                assertDrySpawn(event.getLevel());
                events.add(event.getClass());
            }
            return null;
        }).when(plugins).callEvent(any());

        Level level = generateWorld(seed, Normal.class, LevelDBProvider.class);
        Position spawn = level.getSpawnLocation();
        Vector3 candidate = level.getGenerator().getSpawn();
        assertEquals(List.of(LevelInitEvent.class, LevelLoadEvent.class), events);
        if (seed == WET_SEED) {
            assertNotEquals(new Vector3(candidate.x, spawn.y, candidate.z), spawn);
        } else {
            assertEquals(candidate.x, spawn.x);
            assertEquals(candidate.z, spawn.z);
        }
        assertDrySpawn(level);
        verifyNoInteractions(scheduler);
    }

    @Test
    void runtimeWorldKeepsADrySpawnAfterPopulation() throws Exception {
        when(server.getDefaultLevel()).thenReturn(mock(Level.class));
        Level level = generateWorld(WET_SEED, Normal.class, LevelDBProvider.class);
        Position spawn = level.getSpawnLocation();
        assertDrySpawn(level);

        ArgumentCaptor<PopulationTask> task = ArgumentCaptor.forClass(PopulationTask.class);
        verify(scheduler).scheduleAsyncTask(any(), task.capture());
        task.getValue().onRun();
        task.getValue().onCompletion(server);

        assertTrue(level.isChunkPopulated(spawn.getChunkX(), spawn.getChunkZ()));
        assertDrySpawn(level);
    }

    @ParameterizedTest
    @ValueSource(classes = {LevelDBProvider.class, ModernAnvil.class})
    void spawnAndTerrainSurviveReopeningWithAutosaveDisabled(Class<? extends LevelProvider> provider) throws Exception {
        Level level = generateWorld(WET_SEED, Normal.class, provider);
        Position expected = level.getSafeSpawn();
        assertFalse(level.getAutoSave());
        level.close();

        Level reopened = new Level(server, "Normal", directory.resolve("Normal") + "/", provider);
        try {
            reopened.initLevel();
            assertEquals(expected, reopened.getSafeSpawn());
            assertDrySpawn(reopened);
        } finally {
            reopened.close();
        }
    }

    @Test
    void legacyAnvilCanGenerateChunksWithAnUnknownGeneratorName() throws Exception {
        String path = directory.resolve("legacy") + "/";
        // 未注册的生成器会把名称写为 unknown。Unregistered generators are saved as "unknown".
        Anvil.generate(path, "legacy", DRY_SEED, Generator.class);
        Level level = new Level(server, "legacy", path, Anvil.class);
        levels.put(level.getId(), level);
        level.initLevel();

        Generator generator = level.getGenerator();
        generator.getChunkManager().setChunk(0, 0, level.requireProvider().getEmptyChunk(0, 0));
        generator.generateChunk(0, 0);
        assertInstanceOf(OldNormal.class, generator);
    }

    @ParameterizedTest
    @ValueSource(longs = {52, -1, 6, 129, 392})
    void netherSpawnUsesPopulatedTerrainOnFirstEntryAndReturn(long seed) throws Exception {
        Level level = generateWorld(seed, Nether.class, LevelDBProvider.class);
        Position spawn = level.getSafeSpawn();
        assertSafeNetherSpawn(spawn);
        assertEquals(spawn, level.getSafeSpawn(level.getSpawnLocation()));
        assertTrue(level.isChunkPopulated(spawn.getChunkX(), spawn.getChunkZ()));
        assertFalse(level.isChunkPopulationBusy(spawn.getChunkX(), spawn.getChunkZ()));
        var chunk = level.getChunk(spawn.getChunkX(), spawn.getChunkZ(), false);
        int x = spawn.getFloorX() & 15, y = spawn.getFloorY() - 1, z = spawn.getFloorZ() & 15;
        chunk.setBlockId(x, y, z, Block.MAGMA);
        assertSafeNetherSpawn(level.getSafeSpawn());
        assertEquals(Block.MAGMA, chunk.getBlockId(x, y, z));
    }

    private static void assertSafeNetherSpawn(Position spawn) {
        Level level = spawn.getLevel();
        BaseFullChunk chunk = level.getChunk(spawn.getChunkX(), spawn.getChunkZ(), false);
        assertNotNull(chunk);
        assertTrue(chunk.isGenerated());
        int x = spawn.getFloorX() & 15, z = spawn.getFloorZ() & 15, y = spawn.getFloorY();
        assertTrue(y > 0 && y + 1 < 127, spawn.toString());
        Block floor = Block.get(chunk.getBlockId(x, y - 1, z));
        assertTrue(floor.isSolid() && floor.getId() != Block.MAGMA, floor.getName());
        assertEquals(Block.AIR, chunk.getBlockId(x, y, z));
        assertEquals(Block.AIR, chunk.getBlockId(x, y + 1, z));
        for (BlockFace face : BlockFace.Plane.HORIZONTAL) {
            int nx = x + face.getXOffset(), nz = z + face.getZOffset();
            if (nx < 0 || nx > 15 || nz < 0 || nz > 15) continue;
            Block step = Block.get(chunk.getBlockId(nx, y - 1, nz));
            if (step.isSolid() && step.getId() != Block.MAGMA && chunk.getBlockId(nx, y, nz) == Block.AIR
                    && chunk.getBlockId(nx, y + 1, nz) == Block.AIR) return;
        }
        fail("No safe step from " + spawn);
    }

    @Test
    void flatAndOldNormalKeepTheProviderSpawn() throws Exception {
        when(server.getDefaultLevel()).thenReturn(mock(Level.class));
        for (Class<? extends Generator> type : List.of(Flat.class, OldNormal.class)) {
            Level level = generateWorld(DRY_SEED, type, LevelDBProvider.class);
            Position spawn = level.getSpawnLocation();
            assertEquals(128, spawn.getFloorX());
            assertEquals(128, spawn.getFloorZ());
            assertFalse(level.isChunkGenerated(spawn.getChunkX(), spawn.getChunkZ()));
            level.close();
        }
        verifyNoInteractions(scheduler);
    }

    private Level generateWorld(long seed, Class<? extends Generator> type, Class<? extends LevelProvider> provider) throws Exception {
        Path path = directory.resolve(type.getSimpleName());
        String folderName = path.getFileName().toString();
        if (provider == LevelDBProvider.class) {
            LevelDBProvider.generate(path.toString() + "/", folderName, seed, type, new HashMap<>());
        } else if (provider == ModernAnvil.class) {
            ModernAnvil.generate(path.toString() + "/", folderName, seed, type, new HashMap<>());
        } else {
            fail("Unsupported test provider: " + provider.getName());
        }

        Level level = new Level(server, folderName, path + "/", provider);
        levels.put(level.getId(), level);
        level.initLevel();
        if (level.getGenerator() instanceof Normal normal && normal.getClass() == Normal.class) {
            OverworldSpawn.initialize(normal, level.requireProvider());
        }
        PluginManager plugins = server.getPluginManager();
        plugins.callEvent(new LevelInitEvent(level));
        plugins.callEvent(new LevelLoadEvent(level));
        if (server.getDefaultLevel() != null && level.getGenerator() instanceof Normal normal
                && normal.getClass() == Normal.class) {
            Position spawn = level.getSpawnLocation();
            level.populateChunk(spawn.getChunkX(), spawn.getChunkZ(), true);
        }
        return level;
    }

    private static void assertDrySpawn(Level level) {
        Position stored = level.getSpawnLocation();
        Position safe = level.getSafeSpawn();
        int x = safe.getFloorX() & 15;
        int z = safe.getFloorZ() & 15;
        int y = safe.getFloorY();
        assertEquals(stored.getFloorY(), y);
        assertTrue(y > Normal.seaHeight);
        BaseFullChunk chunk = level.getChunk(safe.getChunkX(), safe.getChunkZ(), false);
        assertNotNull(chunk);
        assertTrue(chunk.isGenerated());
        int[] ground = chunk.getBlockState(x, y - 1, z);
        assertTrue(level.isFullBlock(Block.get(ground[0], ground[1])));
        for (int offset = 0; offset < 2; offset++) {
            // 草木可以长在出生点上，水不行。Plants may grow on the spawn block, water may not.
            Block space = Block.get(chunk.getBlockId(x, y + offset, z));
            assertTrue(space.canPassThrough() && !(space instanceof BlockLiquid), space.getName());
        }
    }

}
