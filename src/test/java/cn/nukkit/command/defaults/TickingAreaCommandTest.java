package cn.nukkit.command.defaults;

import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import cn.nukkit.command.Command;
import cn.nukkit.command.CommandSender;
import cn.nukkit.command.SimpleCommandMap;
import cn.nukkit.command.utils.CommandLogger;
import cn.nukkit.entity.Entity;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.lang.CommandOutputContainer;
import cn.nukkit.level.Level;
import cn.nukkit.level.Location;
import cn.nukkit.level.format.Chunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.anvil.Anvil;
import cn.nukkit.level.generator.Flat;
import cn.nukkit.level.generator.Generator;
import cn.nukkit.level.generator.task.PopulationTask;
import cn.nukkit.level.structure.StructureAPI;
import cn.nukkit.level.tickingarea.TickingArea;
import cn.nukkit.level.tickingarea.manager.SimpleTickingAreaManager;
import cn.nukkit.level.tickingarea.storage.JSONTickingAreaStorage;
import cn.nukkit.level.tickingarea.storage.TickingAreaStorage;
import cn.nukkit.scheduler.ServerScheduler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TickingAreaCommandTest {
    @TempDir
    Path worlds;
    private final CommandSender sender = mock(CommandSender.class);
    private final CommandLogger log = mock(CommandLogger.class, RETURNS_SELF);
    private final Level level = mock(Level.class);
    private SimpleTickingAreaManager manager;
    private TickingAreaCommand command;

    @BeforeEach
    void setUp() throws IOException {
        var server = MockServer.get();
        Files.createDirectory(worlds.resolve("world"));
        manager = new SimpleTickingAreaManager(new JSONTickingAreaStorage(worlds.toString()));
        when(server.getTickingAreaManager()).thenReturn(manager);
        when(server.getLevels()).thenReturn(Map.of());
        when(level.getName()).thenReturn("world");
        var provider = mock(LevelProvider.class);
        when(level.getProvider()).thenReturn(provider);
        when(provider.getPath()).thenAnswer(call -> worlds.resolve(level.getName()).toString());
        var origin = new Location(0, 64, 0, level);
        when(sender.getLocation()).thenReturn(origin);
        when(sender.getPosition()).thenReturn(origin);
        command = new TickingAreaCommand("tickingarea");
    }

    private int execute(Command target, String line) {
        var args = SimpleCommandMap.parseArguments(line).toArray(String[]::new);
        var result = target.getParamTree().matchAndParse(sender, target.getName(), args);
        assertNotNull(result, line);
        return target.execute(sender, target.getName(), result, log);
    }

    private Level createFlatWorld() throws IOException {
        var server = MockServer.get();
        when(server.getLanguage()).thenReturn(new BaseLang("eng"));
        when(server.getDataPath()).thenReturn(worlds.toString());
        when(server.getScheduler()).thenReturn(mock(ServerScheduler.class));
        when(server.isPrimaryThread()).thenReturn(true);
        Generator.addGenerator(Flat.class, "flat", Generator.TYPE_FLAT);
        String path = worlds.resolve("world") + "/";
        Anvil.generate(path, "world", 0L, Flat.class);
        Level world = new Level(server, "world", path, Anvil.class);
        when(server.getLevels()).thenReturn(new HashMap<>(Map.of(world.getId(), world)));
        world.initLevel();
        var origin = new Location(0, 64, 0, world);
        when(sender.getLocation()).thenReturn(origin);
        when(sender.getPosition()).thenReturn(origin);
        return world;
    }

    private static PopulationTask runPopulation(Level world) {
        world.doTick(1);
        var task = ArgumentCaptor.forClass(PopulationTask.class);
        verify(world.getServer().getScheduler()).scheduleAsyncTask(any(), task.capture());
        task.getValue().onRun();
        return task.getValue();
    }

    @Test
    void areaTicksWaitForNeighbourPopulationToReleaseTheChunk() throws Exception {
        Level world = createFlatWorld();
        try {
            assertEquals(1, execute(command, "add circle 680 1 680 0 point"));
            Chunk chunk = (Chunk) world.getChunkIfLoaded(42, 42);
            chunk.setPopulated();
            chunk.setBlock(0, 1, 0, Block.STONE);
            var section = spy(chunk.getSection(0));
            chunk.setSection(0, section);
            Entity entity = mock(Entity.class);
            when(entity.getId()).thenReturn(1L);
            chunk.addEntity(entity);

            assertFalse(world.populateChunk(43, 42));
            assertTrue(world.isChunkPopulationBusy(42, 42));
            world.doTick(1);
            verify(entity, never()).scheduleUpdate();
            verify(section, never()).getFullBlock(anyInt(), anyInt(), anyInt());

            world.abandonChunkPopulation(43, 42);
            assertFalse(world.isChunkPopulationBusy(42, 42));
            world.doTick(2);
            verify(entity).scheduleUpdate();
            verify(section, atLeastOnce()).getFullBlock(anyInt(), anyInt(), anyInt());
        } finally {
            world.close();
        }
    }

    @Test
    void blockEditsWaitForPopulationToFinish() throws Exception {
        Level world = createFlatWorld();
        try {
            assertEquals(1, execute(command, "add circle 680 1 680 0 point"));
            assertFalse(world.getChunkIfLoaded(42, 42).isGenerated());
            var fill = new FillCommand("fill");
            String edit = "680 1 680 680 1 680 stone";
            assertEquals(0, execute(fill, edit));
            assertEquals(0, execute(new SetBlockCommand("setblock"), "680 1 680 stone"));
            assertEquals(Block.AIR, world.getBlockIdAt(680, 1, 680));

            var task = runPopulation(world);
            assertTrue(world.getChunkIfLoaded(42, 42).isPopulated());
            assertEquals(0, execute(fill, edit));
            task.onCompletion(world.getServer());
            assertEquals(Block.DIRT, world.getBlockIdAt(680, 1, 680));
            assertEquals(1, execute(fill, edit));
            world.doTick(2);
            assertEquals(Block.STONE, world.getBlockIdAt(680, 1, 680));
            assertEquals(1, execute(new SetBlockCommand("setblock"), "680 1 680 dirt"));
            assertEquals(Block.DIRT, world.getBlockIdAt(680, 1, 680));
        } finally {
            world.close();
        }
    }

    @Test
    void unfinishedCaptureCannotOverwriteAnExistingDiskStructure() throws Exception {
        Level world = createFlatWorld();
        var structure = new StructureCommand("structure");
        try {
            assertEquals(1, execute(command, "add circle 0 1 0 0 source"));
            world.getChunkIfLoaded(0, 0).setPopulated();
            assertEquals(1, execute(new SetBlockCommand("setblock"), "0 1 0 stone"));
            assertEquals(1, execute(structure, "save mot:existing 0 1 0 0 1 0 disk"));
            Path file = worlds.resolve("structures/mot/existing.mcstructure");
            byte[] original = Files.readAllBytes(file);
            assertEquals(1, execute(command, "add circle 680 1 680 0 point"));
            String save = "save mot:existing 680 1 680 680 1 680 disk";
            assertEquals(0, execute(structure, save));
            assertArrayEquals(original, Files.readAllBytes(file));

            var task = runPopulation(world);
            assertTrue(world.getChunkIfLoaded(42, 42).isPopulated());
            assertEquals(0, execute(structure, save));
            assertArrayEquals(original, Files.readAllBytes(file));
            task.onCompletion(world.getServer());
            assertEquals(1, execute(structure, save));
            assertEquals(1, execute(structure, "load mot:existing 0 1 0"));
            assertEquals(Block.DIRT, world.getBlockIdAt(0, 1, 0));
        } finally {
            StructureAPI.delete("mot:existing");
            world.close();
        }
    }

    @Test
    void blockQueriesRequireReadyChunksEvenForNegativeConditionsAndUnalignedDestinations() throws Exception {
        Level world = createFlatWorld();
        var single = new TestForBlockCommand("testforblock");
        var range = new TestForBlocksCommand("testforblocks");
        var conditional = new ExecuteCommand("execute");
        try {
            assertEquals(1, execute(command, "add 0 1 0 16 1 0 point"));
            world.getChunkIfLoaded(0, 0).setPopulated();
            String compare = "1 1 0 2 1 0 15 1 0 all";
            assertEquals(0, execute(single, "16 1 0 air"));
            assertEquals(0, execute(conditional, "if block 16 1 0 air"));
            assertEquals(0, execute(conditional, "unless block 16 1 0 stone 0"));
            world.getChunkIfLoaded(1, 0).setGenerated();
            assertEquals(0, execute(range, compare));
            assertEquals(0, execute(conditional, "if blocks " + compare));
            assertEquals(0, execute(range, "15 1 0 16 1 0 1 1 0 all"));

            world.getChunkIfLoaded(1, 0).setPopulated();
            assertEquals(1, execute(single, "16 1 0 air"));
            assertEquals(1, execute(conditional, "if block 16 1 0 air"));
            assertEquals(1, execute(conditional, "unless block 16 1 0 stone 0"));
            assertEquals(1, execute(range, compare));
            assertEquals(2, execute(conditional, "if blocks " + compare));
        } finally {
            world.close();
        }
    }

    @Test
    void areaStillPopulatesWhenChunkTickingIsDisabled() throws Exception {
        var settings = MockServer.get().getServerConfig().chunkSettings();
        int original = settings.tickingPerTick();
        Level world;
        try {
            settings.tickingPerTick(0);
            world = createFlatWorld();
        } finally {
            settings.tickingPerTick(original);
        }
        try {
            assertEquals(1, execute(command, "add circle 680 1 680 0 point"));
            runPopulation(world).onCompletion(world.getServer());
            assertTrue(world.getChunkIfLoaded(42, 42).isPopulated());
            assertEquals(1, execute(new FillCommand("fill"), "680 1 680 680 1 680 stone"));
            world.doTick(2);
            assertEquals(Block.STONE, world.getBlockIdAt(680, 1, 680));
        } finally {
            world.close();
        }
    }

    @Test
    void editsCheckTheEntireDestinationBeforeChangingAnyBlocks() throws Exception {
        Level world = createFlatWorld();
        var structure = new StructureCommand("structure");
        var clone = new CloneCommand("clone");
        try {
            assertEquals(1, execute(command, "add 0 1 0 16 1 0 point"));
            world.getChunkIfLoaded(0, 0).setPopulated();
            world.getChunkIfLoaded(1, 0).setGenerated();
            assertEquals(1, execute(new FillCommand("fill"), "1 1 0 2 1 0 stone"));
            assertEquals(1, execute(structure, "save mot:edit_test 1 1 0 2 1 0 memory"));
            assertEquals(0, execute(new FillCommand("fill"), "15 1 0 16 1 0 stone"));
            assertEquals(0, execute(clone, "1 1 0 2 1 0 15 1 0 replace move"));
            assertEquals(0, execute(structure, "load mot:edit_test 15 1 0"));
            assertEquals(Block.STONE, world.getBlockIdAt(1, 1, 0));
            assertEquals(Block.AIR, world.getBlockIdAt(15, 1, 0));
            assertEquals(Block.AIR, world.getBlockIdAt(16, 1, 0));

            world.getChunkIfLoaded(1, 0).setPopulated();
            assertEquals(1, execute(clone, "1 1 0 2 1 0 15 1 0 replace move"));
            assertEquals(Block.STONE, world.getBlockIdAt(16, 1, 0));
            assertEquals(1, execute(structure, "load mot:edit_test 15 2 0"));
            assertEquals(Block.STONE, world.getBlockIdAt(16, 2, 0));
        } finally {
            StructureAPI.delete("mot:edit_test");
            world.close();
        }
    }

    @Test
    void structureLoadsWithoutBlockWritesStillPrepareNewChunks() throws Exception {
        Level world = createFlatWorld();
        var structure = new StructureCommand("structure");
        try {
            assertEquals(1, execute(command, "add circle 0 1 0 0 point"));
            world.getChunkIfLoaded(0, 0).setPopulated();
            assertEquals(1, execute(new SetBlockCommand("setblock"), "0 1 0 stone"));
            assertEquals(1, execute(structure, "save mot:entities 0 1 0 0 1 0 true memory false"));
            assertNull(world.getChunkIfLoaded(42, 42));
            assertEquals(1, execute(structure, "load mot:entities 680 1 680"));
            assertNotNull(world.getChunkIfLoaded(42, 42));
            assertEquals(Block.AIR, world.getBlockIdAt(680, 1, 680));
        } finally {
            StructureAPI.delete("mot:entities");
            world.close();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void skippedLegacyAreaDoesNotDisplaceANewAreaAfterRestart(boolean reread) throws IOException {
        var storage = new JSONTickingAreaStorage(worlds.toString());
        for (int i = 10; i <= 20; i++) {
            storage.addTickingArea(new TickingArea("a" + i, "world", new TickingArea.ChunkPos(i, 0)));
        }
        manager = new SimpleTickingAreaManager(storage);
        when(MockServer.get().getTickingAreaManager()).thenReturn(manager);
        assertFalse(manager.containTickingArea("a20"));
        if (reread) assertTrue(manager.getStorage().readTickingArea().containsKey("a20"));
        assertEquals(1, execute(command, "remove a10"));
        assertEquals(1, execute(command, "add ~~~~~~ z"));

        var restarted = new SimpleTickingAreaManager(new JSONTickingAreaStorage(worlds.toString()));
        assertTrue(restarted.containTickingArea("z"));
        assertFalse(restarted.containTickingArea("a20"));
        assertEquals(10, restarted.getAllTickingArea().size());
        assertTrue(new JSONTickingAreaStorage(worlds.toString()).readTickingArea().containsKey("a20"));
        Files.createDirectory(worlds.resolve("other"));
        var duplicate = new TickingArea("a20", "other", new TickingArea.ChunkPos(0, 0));
        assertThrows(IllegalArgumentException.class, () -> restarted.addTickingArea(duplicate));
        when(MockServer.get().getTickingAreaManager()).thenReturn(restarted);
        when(level.getName()).thenReturn("other");
        assertEquals(0, execute(command, "add circle ~~~ 0 a20"));
        assertEquals(0, execute(command, "add ~~~~~~ a20"));
        verify(log, times(2)).addError("commands.tickingarea-add.conflictingname", "a20");
        assertEquals(1, execute(command, "remove a20"));
        assertEquals(1, execute(command, "add ~~~~~~ a20"));
        assertEquals("other", restarted.getTickingArea("a20").getLevelName());
    }

    @Test
    void pluginCannotReplaceADisabledAreaUntilItIsExplicitlyRemoved() throws IOException {
        var old = new TickingArea("farm", "world");
        for (int x = 0; x <= 100; x++) old.addChunk(new TickingArea.ChunkPos(x, 0));
        var storage = manager.getStorage();
        storage.addTickingArea(old);
        var restored = new SimpleTickingAreaManager(storage);
        Path file = worlds.resolve("world/tickingarea.json");
        byte[] original = Files.readAllBytes(file);
        var replacement = new TickingArea("farm", "world", new TickingArea.ChunkPos(3, 4));

        assertThrows(IllegalArgumentException.class, () -> restored.addTickingArea(replacement));
        assertThrows(IllegalArgumentException.class, () -> storage.addTickingArea(replacement));
        assertFalse(restored.containTickingArea("farm"));
        assertArrayEquals(original, Files.readAllBytes(file));

        restored.removeTickingArea("farm");
        restored.addTickingArea(replacement);
        assertEquals(replacement.getChunks(), storage.readTickingArea().get("farm").getChunks());
    }

    @Test
    void removeAllClearsInactiveNamesEvenWithoutActiveAreas() {
        var old = new TickingArea("old", "world");
        for (int x = 0; x <= 100; x++) old.addChunk(new TickingArea.ChunkPos(x, 0));
        var storage = manager.getStorage();
        storage.addTickingArea(old);
        manager = new SimpleTickingAreaManager(storage);
        when(MockServer.get().getTickingAreaManager()).thenReturn(manager);
        assertTrue(manager.getAllTickingArea().isEmpty());
        assertTrue(manager.isNameInUse("old"));

        assertEquals(1, execute(command, "remove-all"));
        assertFalse(manager.isNameInUse("old"));
        assertFalse(Files.exists(worlds.resolve("world/tickingarea.json")));
        assertEquals(0, execute(command, "remove-all"));
        assertEquals(1, execute(command, "add circle ~~~ 0 old"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"other", "world"})
    void failedRemoveAllKeepsOnlyTheFailedWorldAndCanBeRetried(String failed) throws Exception {
        Files.createDirectory(worlds.resolve("other"));
        Level world = createFlatWorld();
        try {
            var pos = new TickingArea.ChunkPos(42, 42);
            manager.addTickingArea(new TickingArea("a", "world", pos));
            manager.addTickingArea(new TickingArea("b", "other", pos));
            assertTrue(world.isChunkInUse(42, 42));
            // 非空目录可稳定触发删除失败，不依赖文件权限或运行用户。
            // A non-empty directory fails deletion regardless of the test user's permissions.
            Path file = worlds.resolve(failed).resolve("tickingarea.json");
            Path backup = Files.move(file, file.resolveSibling("saved.json"));
            Path child = Files.createFile(Files.createDirectory(file).resolve("keep"));
            if (failed.equals("world")) {
                assertThrows(UncheckedIOException.class, manager::removeAllTickingArea);
            } else {
                assertEquals(0, execute(command, "remove-all"));
                verify(log).addError("commands.tickingarea-remove_all.incomplete");
            }
            Files.delete(child);
            Files.delete(file);
            Files.move(backup, file);

            String remaining = failed.equals("world") ? "a" : "b";
            assertEquals(1, manager.getAllTickingArea().size());
            assertTrue(manager.containTickingArea(remaining));
            assertEquals(failed.equals("world"), world.isChunkInUse(42, 42));
            var disk = new JSONTickingAreaStorage(worlds.toString()).readTickingArea();
            assertEquals(Set.of(remaining), disk.keySet());
            assertEquals(1, execute(command, "remove-all"));
            assertFalse(world.isChunkInUse(42, 42));
            assertTrue(new JSONTickingAreaStorage(worlds.toString()).readTickingArea().isEmpty());
        } finally {
            world.close();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"remove missing", "remove 0 64 0", "remove-all"})
    void failedRemovalsReportZeroSuccesses(String line) {
        when(MockServer.get().getLanguage()).thenReturn(new BaseLang("eng"));
        var args = SimpleCommandMap.parseArguments(line).toArray(String[]::new);
        var result = command.getParamTree().matchAndParse(sender, "tickingarea", args);
        assertNotNull(result);
        doAnswer(call -> {
            CommandOutputContainer output = call.getArgument(0);
            assertFalse(output.getMessages().isEmpty());
            assertEquals(0, output.getSuccessCount());
            return null;
        }).when(sender).sendCommandOutput(any());
        var logger = new CommandLogger(command, sender, "tickingarea", args);
        assertEquals(0, command.execute(sender, "tickingarea", result, logger));
        verify(sender).sendCommandOutput(any());
    }

    @Test
    void externalWorldWithSameFolderNameCannotUseLocalAreas(@TempDir Path external) throws IOException {
        Level local = createFlatWorld();
        String path = external.resolve("world") + "/";
        Anvil.generate(path, "world", 1L, Flat.class);
        Level other = new Level(MockServer.get(), "world", path, Anvil.class);
        try {
            other.initLevel();
            MockServer.get().getLevels().put(other.getId(), other);
            assertEquals(1, execute(command, "add circle 680 1 680 0 local"));
            assertTrue(local.isChunkInUse(42, 42));
            assertFalse(other.isChunkLoaded(42, 42));
            manager.loadAllTickingArea();
            assertFalse(other.isChunkInUse(42, 42));
            when(MockServer.get().loadLevel("world")).thenReturn(true);
            when(MockServer.get().getLevelByName("world")).thenReturn(other);
            assertFalse(manager.getTickingArea("local").loadAllChunk());
            assertFalse(other.isChunkLoaded(42, 42));

            var origin = new Location(680, 1, 680, other);
            when(sender.getLocation()).thenReturn(origin);
            when(sender.getPosition()).thenReturn(origin);
            assertNull(manager.getTickingAreaByPos(origin));
            assertEquals(0, execute(command, "remove 680 1 680"));
            assertEquals(0, execute(command, "add circle ~~~ 0 external"));
            assertEquals(0, execute(command, "list"));
            verify(log, times(3)).addError("commands.tickingarea.unsupportedWorld");
            assertTrue(local.isChunkInUse(42, 42));
            assertEquals(Set.of("local"), manager.getStorage().readTickingArea().keySet());
            assertFalse(Files.exists(external.resolve("world/tickingarea.json")));
        } finally {
            other.close();
            local.close();
        }
    }

    @Test
    void copiedAreasStayOnDiskUntilTheNameConflictIsResolved() throws IOException {
        assertEquals(1, execute(command, "add circle ~~~ 0 farm"));
        Path original = worlds.resolve("world/tickingarea.json");
        Path copy = Files.createDirectory(worlds.resolve("copy")).resolve("tickingarea.json");
        Files.copy(original, copy);
        byte[] saved = Files.readAllBytes(original);
        manager = new SimpleTickingAreaManager(new JSONTickingAreaStorage(worlds.toString()));
        when(MockServer.get().getTickingAreaManager()).thenReturn(manager);

        assertEquals(0, execute(command, "remove farm"));
        verify(log).addError("commands.tickingarea-remove.ambiguous", "farm");
        assertThrows(TickingAreaStorage.AmbiguousNameException.class, () -> manager.removeTickingArea("farm"));
        assertTrue(manager.isNameInUse("farm"));
        assertFalse(manager.containTickingArea("farm"));
        assertArrayEquals(saved, Files.readAllBytes(original));
        assertArrayEquals(saved, Files.readAllBytes(copy));

        Files.delete(copy);
        var restarted = new SimpleTickingAreaManager(new JSONTickingAreaStorage(worlds.toString()));
        assertEquals("world", restarted.getTickingArea("farm").getLevelName());
        restarted.removeTickingArea("farm");
        assertFalse(Files.exists(original));
    }

    @Test
    void crossWorldReplacementDoesNotLeaveConflictingFiles() throws IOException {
        Path other = Files.createDirectory(worlds.resolve("other"));
        var original = new TickingArea("test", "world", new TickingArea.ChunkPos(1, 1));
        manager.addTickingArea(original);
        var replacement = new TickingArea("test", "other", new TickingArea.ChunkPos(2, 2));
        assertThrows(IllegalArgumentException.class, () -> manager.addTickingArea(replacement));
        assertSame(original, manager.getTickingArea("test"));
        assertFalse(Files.exists(other.resolve("tickingarea.json")));
        var restarted = new SimpleTickingAreaManager(new JSONTickingAreaStorage(worlds.toString()));
        assertEquals("world", restarted.getTickingArea("test").getLevelName());
        assertEquals(original.getChunks(), restarted.getTickingArea("test").getChunks());
    }

    @Test
    void storageRejectsCrossWorldConflictsBeforeWritingAnyPartOfABatch() throws IOException {
        Path other = Files.createDirectory(worlds.resolve("other"));
        var original = new TickingArea("test", "world", new TickingArea.ChunkPos(1, 1));
        var duplicate = new TickingArea("test", "other", new TickingArea.ChunkPos(2, 2));
        var storage = manager.getStorage();
        assertThrows(IllegalArgumentException.class, () -> storage.addTickingArea(original, duplicate));
        assertFalse(storage.containTickingArea("test"));
        assertFalse(Files.exists(worlds.resolve("world/tickingarea.json")));
        assertFalse(Files.exists(other.resolve("tickingarea.json")));
    }

    @Test
    void managerRejectsOversizedPluginAreasBeforeSavingAndAllowsReplacementAtCapacity() {
        var oversized = new TickingArea("huge", "world");
        for (int x = 0; x <= 100; x++) oversized.addChunk(new TickingArea.ChunkPos(x, 0));
        assertThrows(IllegalArgumentException.class, () -> manager.addTickingArea(oversized));
        assertFalse(manager.containTickingArea("huge"));
        assertFalse(Files.exists(worlds.resolve("world/tickingarea.json")));

        var pos = new TickingArea.ChunkPos(1, 1);
        for (int i = 0; i < 10; i++) manager.addTickingArea(new TickingArea("area" + i, "world", pos));
        var extra = new TickingArea("extra", "world", pos);
        assertThrows(IllegalStateException.class, () -> manager.addTickingArea(extra));
        var moved = new TickingArea.ChunkPos(2, 2);
        manager.addTickingArea(new TickingArea("area1", "world", moved));
        var saved = new JSONTickingAreaStorage(worlds.toString()).readTickingArea();
        assertEquals(10, saved.size());
        assertFalse(saved.containsKey("extra"));
        assertTrue(saved.get("area1").getChunks().contains(moved));
    }

    @Test
    void areaLimitAppliesPerWorldAndRemovingOneFreesASlot() throws IOException {
        for (int i = 0; i < 10; i++) {
            assertEquals(1, execute(command, "add ~~~~~~ area" + i));
        }
        assertEquals(0, execute(command, "add circle ~~~ 1 extra"));
        assertEquals(0, execute(command, "add ~~~~~~ extra"));
        verify(log, times(2)).addError("commands.tickingarea-add.failure", "10");
        assertFalse(new JSONTickingAreaStorage(worlds.toString()).readTickingArea().containsKey("extra"));
        assertEquals(1, execute(command, "list"));
        verify(log).addSuccess("commands.tickingarea.inuse", "10", "10");

        assertEquals(1, execute(command, "remove area0"));
        assertEquals(1, execute(command, "add circle ~~~ 1 extra"));
        Files.createDirectory(worlds.resolve("other"));
        when(level.getName()).thenReturn("other");
        assertEquals(1, execute(command, "add ~~~~~~ foreign"));
        assertEquals("other", manager.getTickingArea("foreign").getLevelName());
    }

    @Test
    void circleRejectsInvalidRadiiAndIncludesBothLimits() {
        assertEquals(0, execute(command, "add circle ~~~ 5 large"));
        verify(log).addError("commands.tickingarea-add.radiusfailure", "4");
        assertEquals(0, execute(command, "add circle ~~~ -1 negative"));
        verify(log).addError("commands.generic.num.tooSmall", "-1", "0");
        assertTrue(manager.getAllTickingArea().isEmpty());
        assertFalse(Files.exists(worlds.resolve("world/tickingarea.json")));

        assertEquals(1, execute(command, "add circle ~~~ 0 point"));
        assertEquals(1, manager.getTickingArea("point").getChunks().size());
        assertEquals(1, execute(command, "add circle ~~~ 4 boundary"));
        assertEquals(49, manager.getTickingArea("boundary").getChunks().size());
    }

    @Test
    void rectangleCountsInclusiveChunksEvenForReversedNegativeCorners() {
        assertEquals(0, execute(command, "add 0 0 0 160 0 160 large"));
        verify(log).addError("commands.tickingarea-add.chunkfailure", "100");
        assertTrue(manager.getAllTickingArea().isEmpty());
        assertFalse(Files.exists(worlds.resolve("world/tickingarea.json")));

        assertEquals(1, execute(command, "add 143 0 143 -1 0 -1 boundary"));
        assertEquals(100, manager.getTickingArea("boundary").getChunks().size());
    }
}
