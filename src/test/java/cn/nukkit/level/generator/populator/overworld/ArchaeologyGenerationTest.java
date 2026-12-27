package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockBrushable;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityBrushableBlock;
import cn.nukkit.item.Item;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.anvil.Anvil;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.LevelDBProvider;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.format.modernanvil.ModernAnvil;
import cn.nukkit.level.generator.Flat;
import cn.nukkit.level.generator.Generator;
import cn.nukkit.level.generator.PopChunkManager;
import cn.nukkit.level.generator.loot.ArchaeologyLoot;
import cn.nukkit.level.generator.structure.DesertPyramid;
import cn.nukkit.level.generator.task.BlockActorSpawnTask;
import cn.nukkit.level.generator.template.ReadableStructureTemplate;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.ServerScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ArchaeologyGenerationTest {
    private final PopChunkManager world = new PopChunkManager(42, DimensionEnum.OVERWORLD::getDimensionData);
    private LevelProvider provider;
    private Level level;
    private ServerScheduler scheduler;

    @BeforeAll
    static void init() {
        MockServer.init();
        BlockEntity.registerBlockEntity(BlockEntity.BRUSHABLE_BLOCK, BlockEntityBrushableBlock.class);
    }

    @BeforeEach
    void setup() {
        level = mock(Level.class);
        provider = mock(LevelProvider.class);
        scheduler = mock(ServerScheduler.class);
        when(MockServer.get().isPrimaryThread()).thenReturn(true);
        when(MockServer.get().getScheduler()).thenReturn(scheduler);
        when(provider.getLevel()).thenReturn(level);
        when(level.getProvider()).thenReturn(provider);
        when(provider.getMinBlockY()).thenReturn(-64);
        when(provider.getMaxBlockY()).thenReturn(319);
        when(level.getServer()).thenReturn(MockServer.get());
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        when(level.getMinBlockY()).thenReturn(-64);
        when(level.getMaxBlockY()).thenReturn(319);
        when(level.getChunk(anyInt(), anyInt())).thenAnswer(call -> world.getChunk(call.getArgument(0), call.getArgument(1)));
        when(level.getChunkIfLoaded(anyInt(), anyInt())).thenAnswer(call -> world.getChunk(call.getArgument(0), call.getArgument(1)));
        when(level.getBlock(any(Vector3.class))).thenAnswer(call -> {
            BlockVector3 pos = call.<Vector3>getArgument(0).asBlockVector3();
            return Block.get(world.getBlockIdAt(pos.x, pos.y, pos.z), world.getBlockDataAt(pos.x, pos.y, pos.z),
                    level, pos.x, pos.y, pos.z);
        });
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                freshChunk(x, z);
            }
        }
    }

    @AfterEach
    void resetServer() {
        MockServer.reset();
    }

    private BaseFullChunk freshChunk(int x, int z) {
        BaseFullChunk chunk = LevelDBChunk.getEmptyChunk(x, z, provider);
        chunk.setGenerated();
        world.setChunk(x, z, chunk);
        for (int i = 0; i < 256; i++) {
            chunk.setBlock(i >> 4, 55, i & 15, BlockID.STONE);
        }
        return chunk;
    }

    @Test
    void wellPlacesOneBlockInEachLayerAcrossChunkBoundaries() {
        var center = world.getChunk(0, 0);
        center.setBiomeId(7, 7, EnumBiome.DESERT.id);
        center.setBlock(0, 56, 0, BlockID.SAND);
        var random = mock(NukkitRandom.class);
        when(random.nextRange(0, 4)).thenReturn(1, 4);
        new PopulatorDesertWell().populate(world, 0, 0, random, center);

        assertEquals(BlockID.WATER, world.getBlockIdAt(0, 56, 0));
        assertEquals(BlockID.SAND, world.getBlockIdAt(0, 55, 0));
        assertEquals(BlockID.SANDSTONE, world.getBlockIdAt(0, 54, 0));
        assertEquals(BlockID.SAND, world.getBlockIdAt(0, 55, -1));
        assertEquals(1, brushables(world.getChunk(-1, 0), "desert_well", BlockID.SUSPICIOUS_SAND).size());
        assertEquals(1, brushables(world.getChunk(0, -1), "desert_well", BlockID.SUSPICIOUS_SAND).size());
        assertEquals(BlockID.SUSPICIOUS_SAND, world.getBlockIdAt(-1, 55, 0));
        assertEquals(BlockID.SUSPICIOUS_SAND, world.getBlockIdAt(0, 54, -1));
        assertTrue(center.getBlockEntities().isEmpty());
    }

    @Test
    void brushingTheGeneratedWellPaysItsStoredItemOnce() {
        var chunk = world.getChunk(0, 0);
        chunk.setBiomeId(7, 7, EnumBiome.DESERT.id);
        chunk.setBlock(0, 56, 0, BlockID.SAND);
        new PopulatorDesertWell().populate(world, 0, 0, mock(NukkitRandom.class), chunk);
        var tile = assertInstanceOf(BlockEntityBrushableBlock.class, chunk.getTile(0, 55, 0));
        Item expected = NBTIO.getItemHelper(tile.namedTag.getCompound("item"));
        enableBrushing(chunk);
        for (int i = 0; i < 10; i++) {
            when(level.getCurrentTick()).thenReturn(10L * i);
            assertEquals(i == 9, tile.brush(BlockFace.UP));
        }
        assertFalse(tile.brush(BlockFace.UP));
        assertEquals(BlockID.SAND, chunk.getBlockId(0, 55, 0));
        assertNull(chunk.getTile(0, 55, 0));
        assertInstanceOf(BlockEntityBrushableBlock.class, chunk.getTile(0, 54, 0));
        verify(level).dropItem(eq(new Vector3(0.5, 56.5, 0.5)), argThat(expected::equalsExact), eq(new Vector3()));
    }

    @Test
    void pyramidHasASeparateBuriedCellarAndAnIntactTrap() {
        Map<BlockVector3, CompoundTag> loot = pyramid(42);
        assertTrue(loot.size() >= 6 && loot.size() <= 8);
        assertEquals(1, loot.keySet().stream().filter(pos -> pos.y == 64).count());
        for (BlockVector3 pos : loot.keySet()) {
            assertTrue(pos.y >= 61 && pos.y <= 64);
            assertTrue(pos.x >= 13 && pos.x <= 19 && pos.z >= 10 && pos.z <= 16);
        }
        assertEquals(BlockID.STAINED_HARDENED_CLAY, world.getBlockIdAt(16, 60, 13));
        assertEquals(11, world.getBlockDataAt(16, 60, 13));
        assertEquals(BlockID.SANDSTONE_STAIRS, world.getBlockIdAt(13, 63, 17));
        assertEquals(BlockID.STONE_PRESSURE_PLATE, world.getBlockIdAt(10, 49, 10));
        for (BlockFace face : BlockFace.Plane.HORIZONTAL) {
            BlockVector3 pos = new BlockVector3(10, 49, 10).getSide(face, 2);
            assertEquals(BlockID.CHEST, world.getBlockIdAt(pos.x, pos.y, pos.z));
        }
        for (int x = 9; x <= 11; x++) {
            for (int z = 9; z <= 11; z++) {
                assertEquals(BlockID.TNT, world.getBlockIdAt(x, 47, z));
            }
        }
        assertEquals(loot, pyramid(42));
        assertNotEquals(loot.keySet(), pyramid(43).keySet());
    }

    private Map<BlockVector3, CompoundTag> pyramid(int seed) {
        for (int i = 0; i < 4; i++) {
            freshChunk(i >> 1, i & 1);
        }
        new DesertPyramid(new BlockVector3(0, 64, 0)).generate(world, NukkitRandom.seeded(seed));
        var result = brushables(world.getChunk(0, 0), "desert_pyramid", BlockID.SUSPICIOUS_SAND);
        for (int i = 1; i < 4; i++) {
            result.putAll(brushables(world.getChunk(i >> 1, i & 1), "desert_pyramid", BlockID.SUSPICIOUS_SAND));
        }
        return result;
    }

    @ParameterizedTest
    @CsvSource({"LUKEWARM_OCEAN,warm_ocean_ruins", "DEEP_COLD_OCEAN,cold_ocean_ruins"})
    void satelliteRuinsUseTheParentTableWithIndependentCaps(EnumBiome biome, String site) {
        var chunk = world.getChunk(0, 0);
        chunk.setBiomeId(7, 7, biome.id);
        var random = mock(NukkitRandom.class);
        when(random.nextRange(4, 8)).thenReturn(4);
        when(random.nextInt()).thenReturn(23, 24, 25, 26, 27);
        new PopulatorOceanRuin().populate(world, 0, 0, random, chunk);
        int id = biome == EnumBiome.LUKEWARM_OCEAN ? BlockID.SUSPICIOUS_SAND : BlockID.SUSPICIOUS_GRAVEL;
        assertEquals(5, brushables(chunk, site, id).size());
        for (int i = 0; i < 4; i++) {
            var offset = PopulatorOceanRuin.ADJACENT_CHUNKS.get(i);
            assertEquals(5, brushables(world.getChunk(offset.x(), offset.z()), site, id).size());
        }
    }

    @Test
    void naturalSandDoesNotChangeWarmRuinPositionsOrLoot() {
        var generator = new PopulatorOceanRuin();
        var template = PopulatorOceanRuin.WARM_RUINS[0];
        generator.placeRuin(template, world.getChunk(0, 0), 23, false, -1);
        var first = brushables(world.getChunk(0, 0), "warm_ocean_ruins", BlockID.SUSPICIOUS_SAND);
        var chunk = freshChunk(0, 0);
        for (int i = 0; i < 256; i++) {
            chunk.setBlock(i >> 4, 55, i & 15, BlockID.SAND);
        }
        generator.placeRuin(template, chunk, 23, false, -1);
        assertEquals(first, brushables(chunk, "warm_ocean_ruins", BlockID.SUSPICIOUS_SAND));
    }

    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void eachOceanTemplateSharesOneCapAcrossOverlays(boolean warm, boolean large) {
        ReadableStructureTemplate[] templates = warm
                ? (large ? PopulatorOceanRuin.BIG_WARM_RUINS : PopulatorOceanRuin.WARM_RUINS)
                : (large ? PopulatorOceanRuin.BIG_RUINS_BRICK : PopulatorOceanRuin.RUINS_BRICK);
        String site = warm ? "warm_ocean_ruins" : "cold_ocean_ruins";
        int id = warm ? BlockID.SUSPICIOUS_SAND : BlockID.SUSPICIOUS_GRAVEL;
        for (int i = 0; i < templates.length; i++) {
            var chunk = freshChunk(-1, 1);
            new PopulatorOceanRuin().placeRuin(templates[i], chunk, 23, large, warm ? -1 : i);
            var loot = brushables(chunk, site, id);
            assertEquals(5, loot.size(), "template " + i);
            assertTrue(loot.keySet().stream().allMatch(pos -> pos.x >> 4 == -1 && pos.z >> 4 == 1));
            assertEquals(1, countBlocks(chunk, BlockID.CHEST));
        }
    }

    private Map<BlockVector3, CompoundTag> brushables(BaseFullChunk chunk, String site, int id) {
        Map<BlockVector3, CompoundTag> result = new HashMap<>();
        for (BlockEntity entity : chunk.getBlockEntities().values()) {
            var tile = assertInstanceOf(BlockEntityBrushableBlock.class, entity);
            assertEquals("loot_tables/entities/" + site + "_brushable_block.json", tile.getLootTablePath());
            assertEquals(id, tile.getBlock().getId());
            assertEquals(0, tile.getBlock().getDamage());
            assertEquals(0, tile.getBrushCount());
            assertFalse(tile.getSpawnCompound().contains("item"));
            CompoundTag tag = tile.namedTag;
            assertTrue(tag.contains("LootTableSeed"));
            Item loot = NBTIO.getItemHelper(tag.getCompound("item"));
            assertFalse(loot.isNull());
            var table = ArchaeologyLoot.byPath(tile.getLootTablePath());
            assertTrue(loot.equalsExact(table.roll(NukkitRandom.seeded(tag.getInt("LootTableSeed")))));
            assertNull(result.put(tile.asBlockVector3(), tag.copy()));
        }
        assertEquals(countBlocks(chunk, id), result.size());
        return result;
    }

    private static int countBlocks(BaseFullChunk chunk, int id) {
        int count = 0;
        for (int i = 0; i < 256; i++) {
            for (int y = 46; y <= 74; y++) {
                if (chunk.getBlockId(i >> 4, y, i & 15) == id) {
                    count++;
                }
            }
        }
        return count;
    }

    private void enableBrushing(BaseFullChunk chunk) {
        when(level.getGameRules()).thenReturn(GameRules.getDefault());
        when(level.getBlockEntity(any(Vector3.class))).thenAnswer(call -> {
            Vector3 pos = call.getArgument(0);
            return chunk.getTile(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ());
        });
        when(level.setBlock(any(Vector3.class), any(Block.class), eq(true), anyBoolean())).thenAnswer(call -> {
            Vector3 pos = call.getArgument(0);
            Block block = call.getArgument(1);
            return chunk.setBlock(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ(), block.getId(), block.getDamage());
        });
    }

    @Test
    void brushingBeforeTheSpawnTaskStillRevealsAndPaysTheOriginalLootOnce() {
        var chunk = world.getChunk(0, 0);
        enableBrushing(chunk);
        var pos = new BlockVector3(4, 55, 3);
        when(MockServer.get().isPrimaryThread()).thenReturn(false);
        ArchaeologyLoot.DESERT_WELL.place(chunk, pos, NukkitRandom.seeded(2718));
        var task = ArgumentCaptor.forClass(BlockActorSpawnTask.class);
        verify(scheduler).scheduleTask(eq(InternalPlugin.INSTANCE), task.capture());
        var pending = task.getValue();
        Item expected = NBTIO.getItemHelper(pending.getNbt().getCompound("item"));
        when(MockServer.get().isPrimaryThread()).thenReturn(true);
        var block = assertInstanceOf(BlockBrushable.class, level.getBlock(pos.asVector3()));
        var tile = block.getOrCreateBlockEntity();
        assertFalse(tile.brush(BlockFace.NORTH));
        pending.onRun(1);

        assertSame(tile, chunk.getTile(4, 55, 3));
        assertEquals(1, tile.getBrushCount());
        assertEquals(BlockFace.NORTH, tile.getBrushDirection());
        assertEquals(pending.getNbt().getString("LootTable"), tile.getLootTablePath());
        assertEquals(pending.getNbt().getInt("LootTableSeed"), tile.namedTag.getInt("LootTableSeed"));
        assertTrue(expected.equalsExact(NBTIO.getItemHelper(tile.getSpawnCompound().getCompound("item"))));
        for (int i = 1; i < 10; i++) {
            when(level.getCurrentTick()).thenReturn(10L * i);
            assertEquals(i == 9, tile.brush(BlockFace.UP));
        }
        assertEquals(BlockID.SAND, chunk.getBlockId(4, 55, 3));
        verify(level).dropItem(eq(new Vector3(4.5, 55.5, 2.5)), argThat(expected::equalsExact), eq(new Vector3()));
    }

    @ParameterizedTest
    @ValueSource(ints = {BlockID.STONE, BlockID.SUSPICIOUS_GRAVEL})
    void delayedTaskDoesNotResurrectLootAfterReplacement(int replacement) {
        when(MockServer.get().isPrimaryThread()).thenReturn(false);
        var chunk = world.getChunk(0, 0);
        ArchaeologyLoot.DESERT_WELL.place(chunk, new BlockVector3(4, 55, 3), NukkitRandom.seeded(1));
        var task = ArgumentCaptor.forClass(BlockActorSpawnTask.class);
        verify(scheduler).scheduleTask(eq(InternalPlugin.INSTANCE), task.capture());
        chunk.setBlock(4, 55, 3, replacement);
        task.getValue().onRun(1);
        assertNull(chunk.getTile(4, 55, 3));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void replacingAndRestoringTheSameMaterialInvalidatesPendingLoot(boolean brushReplacement) {
        var chunk = world.getChunk(0, 0);
        enableBrushing(chunk);
        var pos = new BlockVector3(4, 55, 3);
        when(MockServer.get().isPrimaryThread()).thenReturn(false);
        ArchaeologyLoot.DESERT_WELL.place(chunk, pos, NukkitRandom.seeded(2718));
        var task = ArgumentCaptor.forClass(BlockActorSpawnTask.class);
        verify(scheduler).scheduleTask(eq(InternalPlugin.INSTANCE), task.capture());
        when(MockServer.get().isPrimaryThread()).thenReturn(true);
        assertTrue(chunk.setBlock(4, 55, 3, BlockID.STONE));
        assertTrue(chunk.setBlock(4, 55, 3, BlockID.SUSPICIOUS_SAND));
        if (!brushReplacement) {
            task.getValue().onRun(1);
            assertNull(chunk.getTile(4, 55, 3));
            return;
        }
        var block = assertInstanceOf(BlockBrushable.class, level.getBlock(pos.asVector3()));
        var replacement = block.getOrCreateBlockEntity();
        assertFalse(replacement.brush(BlockFace.WEST));
        task.getValue().onRun(1);
        assertSame(replacement, chunk.getTile(4, 55, 3));
        assertEquals(1, replacement.getBrushCount());
        assertEquals(BlockFace.WEST, replacement.getBrushDirection());
        assertTrue(replacement.getLootTablePath().isEmpty());
        assertFalse(replacement.namedTag.contains("item"));
        for (int i = 1; i < 10; i++) {
            when(level.getCurrentTick()).thenReturn(10L * i);
            assertEquals(i == 9, replacement.brush(BlockFace.UP));
        }
        verify(level, never()).dropItem(any(Vector3.class), any(Item.class), any(Vector3.class));
    }

    @Test
    void olderTaskCannotConsumeAnIdenticalReplacementOrInvalidateItsNeighbor() {
        var chunk = world.getChunk(0, 0);
        var pos = new BlockVector3(4, 55, 3);
        var neighbor = new BlockVector3(5, 55, 3);
        when(MockServer.get().isPrimaryThread()).thenReturn(false);
        ArchaeologyLoot.DESERT_WELL.place(chunk, pos, NukkitRandom.seeded(123));
        ArchaeologyLoot.DESERT_WELL.place(chunk, neighbor, NukkitRandom.seeded(321));
        chunk.setBlock(4, 55, 3, BlockID.SUSPICIOUS_GRAVEL);
        ArchaeologyLoot.DESERT_WELL.place(chunk, pos, NukkitRandom.seeded(123));
        var calls = ArgumentCaptor.forClass(BlockActorSpawnTask.class);
        verify(scheduler, times(3)).scheduleTask(eq(InternalPlugin.INSTANCE), calls.capture());
        var tasks = calls.getAllValues();
        assertEquals(tasks.get(0).getNbt(), tasks.get(2).getNbt());
        when(MockServer.get().isPrimaryThread()).thenReturn(true);
        tasks.get(0).onRun(1);
        assertNull(chunk.getTile(4, 55, 3));
        tasks.get(1).onRun(1);
        tasks.get(2).onRun(1);
        var first = assertInstanceOf(BlockEntityBrushableBlock.class, chunk.getTile(4, 55, 3));
        var other = assertInstanceOf(BlockEntityBrushableBlock.class, chunk.getTile(5, 55, 3));
        assertEquals(tasks.get(2).getNbt().getInt("LootTableSeed"), first.namedTag.getInt("LootTableSeed"));
        assertEquals(tasks.get(1).getNbt().getInt("LootTableSeed"), other.namedTag.getInt("LootTableSeed"));
    }

    @Test
    void aDelayedBrushableTaskDoesNotReloadAnUnloadedChunk() {
        var chunk = world.getChunk(0, 0);
        when(MockServer.get().isPrimaryThread()).thenReturn(false);
        ArchaeologyLoot.DESERT_WELL.place(chunk, new BlockVector3(4, 55, 3), NukkitRandom.seeded(123));
        var task = ArgumentCaptor.forClass(BlockActorSpawnTask.class);
        verify(scheduler).scheduleTask(eq(InternalPlugin.INSTANCE), task.capture());
        when(MockServer.get().isPrimaryThread()).thenReturn(true);
        when(level.getChunkIfLoaded(0, 0)).thenReturn(null);
        clearInvocations(level);
        task.getValue().onRun(1);
        verify(level, never()).getChunk(0, 0);
        assertNull(chunk.getTile(4, 55, 3));
    }

    @Test
    void precreatedUnbrushedTileReceivesItsScheduledLoot() {
        var chunk = world.getChunk(0, 0);
        enableBrushing(chunk);
        var pos = new BlockVector3(4, 55, 3);
        when(MockServer.get().isPrimaryThread()).thenReturn(false);
        ArchaeologyLoot.DESERT_WELL.place(chunk, pos, NukkitRandom.seeded(2718));
        var task = ArgumentCaptor.forClass(BlockActorSpawnTask.class);
        verify(scheduler).scheduleTask(eq(InternalPlugin.INSTANCE), task.capture());
        when(MockServer.get().isPrimaryThread()).thenReturn(true);
        var block = assertInstanceOf(BlockBrushable.class, level.getBlock(pos.asVector3()));
        var tile = block.getOrCreateBlockEntity();
        CompoundTag expected = task.getValue().getNbt();

        task.getValue().onRun(1);

        assertSame(tile, chunk.getTile(4, 55, 3));
        assertEquals(0, tile.getBrushCount());
        assertEquals(expected.getString("LootTable"), tile.getLootTablePath());
        assertEquals(expected.getInt("LootTableSeed"), tile.namedTag.getInt("LootTableSeed"));
        assertFalse(tile.getSpawnCompound().contains("item"));
        assertFalse(tile.brush(BlockFace.NORTH));
        assertEquals(expected.getCompound("item"), tile.getSpawnCompound().getCompound("item"));
    }

    @ParameterizedTest
    @CsvSource({"leveldb,missing", "leveldb,empty", "leveldb,started", "anvil,missing", "anvil,empty",
            "anvil,started", "modern,missing", "modern,empty", "modern,started"})
    void pendingLootSurvivesSaveAndUnload(String format, String state, @TempDir Path directory) throws IOException {
        var server = MockServer.get();
        when(server.getLevels()).thenReturn(new HashMap<>());
        when(server.getLanguage()).thenReturn(new BaseLang("eng"));
        when(server.getPropertyString("generator-settings", "")).thenReturn("");
        Generator.addGenerator(Flat.class, "flat", Generator.TYPE_FLAT);
        String path = directory + "/";
        Class<? extends LevelProvider> type;
        if (format.equals("leveldb")) {
            LevelDBProvider.generate(path, "dig", 42, Flat.class);
            type = LevelDBProvider.class;
        } else if (format.equals("modern")) {
            ModernAnvil.generate(path, "dig", 42, Flat.class);
            type = ModernAnvil.class;
        } else {
            Anvil.generate(path, "dig", 42, Flat.class);
            type = Anvil.class;
        }
        var disk = new Level(server, "dig", path, type);
        try {
            disk.initLevel();
            var chunk = disk.getChunk(0, 0, true);
            chunk.setGenerated();
            chunk.setPopulated();
            var pos = new BlockVector3(4, 55, 3);
            when(server.isPrimaryThread()).thenReturn(false);
            ArchaeologyLoot.DESERT_WELL.place(chunk, pos, NukkitRandom.seeded(2718));
            var task = ArgumentCaptor.forClass(BlockActorSpawnTask.class);
            verify(scheduler).scheduleTask(eq(InternalPlugin.INSTANCE), task.capture());
            CompoundTag expected = task.getValue().getNbt().copy();
            when(server.isPrimaryThread()).thenReturn(true);
            boolean started = state.equals("started");
            if (!state.equals("missing")) {
                var block = assertInstanceOf(BlockBrushable.class, disk.getBlock(pos.asVector3()));
                var existing = block.getOrCreateBlockEntity();
                if (started) {
                    assertFalse(existing.brush(BlockFace.NORTH));
                }
            }

            assertTrue(disk.save(true));
            assertTrue(disk.unloadChunk(0, 0, false));
            task.getValue().onRun(1);
            assertNull(disk.getChunkIfLoaded(0, 0));
            var loaded = disk.getChunk(0, 0, true);
            assertNotSame(chunk, loaded);
            var tile = assertInstanceOf(BlockEntityBrushableBlock.class, loaded.getTile(4, 55, 3));
            assertEquals(1, loaded.getBlockEntities().size());
            assertEquals(expected.getString("LootTable"), tile.getLootTablePath());
            assertEquals(expected.getInt("LootTableSeed"), tile.namedTag.getInt("LootTableSeed"));
            assertEquals(expected.getCompound("item"), tile.namedTag.getCompound("item"));
            assertEquals(started ? 1 : 0, tile.getBrushCount());
            assertEquals(started ? BlockFace.NORTH : BlockFace.DOWN, tile.getBrushDirection());
            assertEquals(started ? BlockFace.NORTH.getIndex() : 6, tile.getSpawnCompound().getByte("brush_direction"));
        } finally {
            disk.close();
        }
    }

    @Test
    void delayedTaskCannotOverwriteAnAlreadyPopulatedTile() {
        var chunk = world.getChunk(0, 0);
        enableBrushing(chunk);
        var pos = new BlockVector3(4, 55, 3);
        when(MockServer.get().isPrimaryThread()).thenReturn(false);
        ArchaeologyLoot.DESERT_WELL.place(chunk, pos, NukkitRandom.seeded(2718));
        var task = ArgumentCaptor.forClass(BlockActorSpawnTask.class);
        verify(scheduler).scheduleTask(eq(InternalPlugin.INSTANCE), task.capture());
        when(MockServer.get().isPrimaryThread()).thenReturn(true);
        var block = assertInstanceOf(BlockBrushable.class, level.getBlock(pos.asVector3()));
        Item diamond = Item.get(Item.DIAMOND);
        var existing = block.createBlockEntity(new CompoundTag().putCompound("item", NBTIO.putItemHelper(diamond)));
        assertFalse(existing.brush(BlockFace.NORTH));
        task.getValue().onRun(1);
        assertSame(existing, chunk.getTile(4, 55, 3));
        assertTrue(existing.getLootTablePath().isEmpty());
        assertTrue(diamond.equalsExact(NBTIO.getItemHelper(existing.getSpawnCompound().getCompound("item"))));
    }

    @Test
    void swappingSuspiciousMaterialsDiscardsTheOldTypeAndLoot() {
        var chunk = world.getChunk(0, 0);
        enableBrushing(chunk);
        var pos = new BlockVector3(4, 55, 3);
        ArchaeologyLoot.DESERT_WELL.place(chunk, pos, NukkitRandom.seeded(2718));
        var sand = assertInstanceOf(BlockEntityBrushableBlock.class, chunk.getTile(4, 55, 3));
        assertFalse(sand.brush(BlockFace.UP));
        assertSame(sand, chunk.getTile(4, 55, 3));

        chunk.setBlock(4, 55, 3, BlockID.SUSPICIOUS_GRAVEL);
        assertNull(chunk.getTile(4, 55, 3));
        var block = assertInstanceOf(BlockBrushable.class, level.getBlock(pos.asVector3()));
        var gravel = block.getOrCreateBlockEntity();
        assertEquals("minecraft:suspicious_gravel", gravel.getSpawnCompound().getString("type"));
        assertEquals(0, gravel.getBrushCount());
        assertTrue(gravel.getLootTablePath().isEmpty());
        assertFalse(gravel.namedTag.contains("item"));
    }
}
